/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
 *
 *   Licensed under the Business Source License, Version 1.1 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *   https://github.com/FgForrest/evitaDB/blob/master/LICENSE
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */

package io.evitadb.core.query;

import io.evitadb.api.exception.UnexpectedResultException;
import io.evitadb.api.observability.trace.TracingContext.SpanAttribute;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.requestResponse.EvitaEntityReferenceResponse;
import io.evitadb.api.requestResponse.EvitaEntityResponse;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaRequest.ResultForm;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.EvitaResponseExtraResult;
import io.evitadb.api.requestResponse.chunk.OffsetAndLimit;
import io.evitadb.api.requestResponse.chunk.Slicer;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.core.metric.event.query.FinishedEvent;
import io.evitadb.core.metric.event.query.TextMatchClassifiedEvent;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.prefetch.PrefetchOrder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaPlanVisitor;
import io.evitadb.core.query.extraResult.ExtraResultProducer;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesIdRegistry;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchingExplanationFactory;
import io.evitadb.core.query.response.TransactionalDataRelatedStructure;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.Sorter.SortingContext;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrence;
import io.evitadb.core.query.sort.fulltext.RankingCollector;
import io.evitadb.core.query.sort.fulltext.RankingExplanationFactory;
import io.evitadb.core.query.sort.fulltext.RankingPlanData;
import io.evitadb.core.query.sort.fulltext.SegmentOccurrence;
import io.evitadb.core.query.sort.fulltext.SorterInvocation;
import io.evitadb.core.query.sort.fulltext.SorterOrigin;
import io.evitadb.dataType.DataChunk;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.dataType.StripList;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.RandomUtils;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Delegate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedList;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.EXTRA_RESULT_ITEM_FABRICATION;
import static java.util.Optional.ofNullable;

/**
 * Query plan contains the full recipe on how the query result is going to be computed. Final result can be acquired
 * by calling {@link #execute()} method.
 *
 * The plan is assembled by {@link QueryPlanBuilder} during planning. Verification may execute it in several dry
 * runs before the caller executes it once for the client, reusing formula memos. Each execution gets its own
 * {@link QueryExecutionContext}; executions are sequential because the plan publishes mutable result fields.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@RequiredArgsConstructor
public class QueryPlan {
	/**
	 * Converter placeholder used for result forms that cannot convert a {@link SealedEntity} into a client-requested
	 * custom type - i.e. entity references, where no {@link SealedEntity} can ever reach the
	 * converter. Reaching it therefore signals a planning error rather than an unsupported client request.
	 */
	public static final Function<SealedEntity, ?> CONVERSION_NOT_SUPPORTED = (sealedEntity) -> {
		throw new UnsupportedOperationException();
	};

	/**
	 * Reference to the query context that allows to access entity bodies, indexes, original request and much more.
	 */
	@Delegate(excludes = QueryPlanningContext.OccurrencePlanningMethods.class)
	private final QueryPlanningContext queryContext;
	/**
	 * Source index description of this query plan - the human-readable name of the index set the filtering formula
	 * was built against. It distinguishes the alternative plans the planner considered and is echoed in
	 * {@link #getDescription()}, so it must never contain client data.
	 */
	@Nonnull
	private final String description;
	/**
	 * Filtering formula tree.
	 */
	@Getter
	@Nonnull
	private final Formula filter;
	/**
	 * Optional prefetcher that can be used to load entities in advance to speed up the filtering process or to
	 * retrieve data, that cannot be located in the entity indexes.
	 */
	@Nullable
	private final PrefetchOrder prefetcher;
	/**
	 * Contains prepared sorter implementation that takes output of the filtering process and sorts the entity
	 * primary keys according to {@link OrderConstraint} in {@link EvitaRequest}.
	 *
	 * The sorters form a chain: each one fills as much of the requested slice as it can and hands the remainder to
	 * the next - see {@link #sortAndSliceResult(QueryExecutionContext, int, Formula, Collection, OffsetAndLimit)}.
	 * Never empty; a plan with no ordering carries a single {@link NoSorter#INSTANCE}.
	 */
	@Getter
	@Nonnull
	private final Collection<Sorter> sorters;
	/**
	 * Contains slicer implementation that calculates offset and limit for paginating the result. The slicer runs only
	 * once the total record count is known, because the requested page may lie beyond the end of the result set and
	 * the slicer is what clamps it.
	 */
	private final Slicer slicer;
	/**
	 * Contains collections of computational objects that produce {@link EvitaResponseExtraResult} DTOs in reaction
	 * to {@link RequireConstraint} that are part of the input {@link EvitaRequest}.
	 */
	private final Collection<ExtraResultProducer> extraResultProducers;
	/** Fulltext occurrences collected by the candidate that produced this plan. */
	@Nonnull private final TextMatchesOccurrences textMatchesOccurrences;
	/** Shared read-only ranking metadata, empty when capture is inactive. */
	@Nonnull private final RankingPlanData rankingPlanData;

	/**
	 * Contains the total count of entities found when the query plan was executed - i.e. the size of the filtering
	 * formula output before paging is applied. Stays `-1` until {@link #execute(byte[])} completes the filtering
	 * phase.
	 */
	@Getter
	private int totalRecordCount = -1;
	/**
	 * Contains the primary keys of the entities that were really returned when the query plan was executed - that is
	 * the requested page only, already sorted. Stays `null` until {@link #execute(byte[])} completes the sorting
	 * phase.
	 */
	@Getter
	private int[] primaryKeys;

	/**
	 * Creates slice of entity primary keys that respect filtering query, specified sorting and is sliced according
	 * to requested offset and limit.
	 *
	 * The `sorters` are consulted in order, each one appending to `result` and reporting through
	 * {@link SortingContext#peak()} how far the buffer is filled; the loop stops as soon as the page is complete.
	 * Sorters are allowed to leave records they cannot order (for instance entities missing the sorted attribute),
	 * so whatever remains unfilled is topped up by {@link NoSorter#INSTANCE} in the natural primary key order - this
	 * is why a partially applicable ordering still yields a full page rather than a short one.
	 *
	 * @param queryContext     the execution context handed to the sorters
	 * @param totalRecordCount total number of records matched by `filteringFormula`
	 * @param filteringFormula the already-computed (memoized) filtering formula whose output is being sorted
	 * @param sorters          the sorter chain to apply, in order
	 * @param offsetAndLimit   the resolved slice of the sorted result to materialize
	 * @return primary keys of the requested slice in sorted order, empty when the offset lies past the last record
	 */
	@Nonnull
	private static int[] sortAndSliceResult(
		@Nonnull QueryExecutionContext queryContext,
		int totalRecordCount,
		@Nonnull Formula filteringFormula,
		@Nonnull Collection<Sorter> sorters,
		@Nonnull OffsetAndLimit offsetAndLimit
	) {
		if (offsetAndLimit.offset() >= totalRecordCount) {
			return ArrayUtils.EMPTY_INT_ARRAY;
		} else {
			final int[] result = new int[Math.min(totalRecordCount - offsetAndLimit.offset(), offsetAndLimit.limit())];
			SortingContext sortingContext = new SortingContext(
				queryContext,
				filteringFormula.compute(),
				offsetAndLimit.offset(),
				offsetAndLimit.offset() + offsetAndLimit.limit(),
				0,
				0
			);
			final RankingCollector collector = queryContext.getRankingCollector();
			if (collector != null) {
				sortAndSliceRecorded(sortingContext, result, sorters, collector);
				return result;
			}
			for (Sorter sorter : sorters) {
				sortingContext = sorter.sortAndSlice(sortingContext, result, null);
				if (sortingContext.peak() == result.length) {
					break;
				}
			}
			// append the rest of the records if not all are sorted
			if (sortingContext.peak() < result.length) {
				NoSorter.INSTANCE.sortAndSlice(sortingContext, result, null);
			}
			return result;
		}
	}

	/**
	 * Sorts the page while recording the deltas from each top-level sorter that runs.
	 *
	 * @param context initial sorting context of the page
	 * @param result page array receiving the sorted keys
	 * @param sorters top-level sorters in execution order
	 * @param collector ranking capture of this execution
	 */
	private static void sortAndSliceRecorded(
		@Nonnull SortingContext context, @Nonnull int[] result, @Nonnull Collection<Sorter> sorters,
		@Nonnull RankingCollector collector
	) {
		collector.setRankingPageLength(result.length);
		SortingContext current = context;
		int index = 0;
		for (final Sorter sorter : sorters) {
			final SortingContext after = sorter.sortAndSlice(current, result, null);
			collector.record(SorterInvocation.between(index++, current, after));
			current = after;
			if (current.peak() == result.length) {
				break;
			}
		}
		if (current.peak() < result.length) {
			final SortingContext after = NoSorter.INSTANCE.sortAndSlice(current, result, null);
			collector.record(SorterInvocation.between(collector.getFallbackSorterIndex(), current, after));
		}
	}

	/**
	 * Returns the structurally immutable bindings captured by the candidate's planning-confined visitor.
	 * Their formula references are borrowed for this plan's query execution lifetime. Formula initialization and
	 * evaluation remain under the planner's and plan's sequential execution ownership. Concurrent consumers
	 * need execution-local state or an immutable computed result.
	 *
	 * @return the candidate's occurrence snapshot
	 */
	@Nonnull
	public TextMatchesOccurrences getTextMatchesOccurrences() {
		return this.textMatchesOccurrences;
	}

	/**
	 * Returns the plan's relevance orderings and their scorer slots.
	 *
	 * @return immutable list in query id order, empty when absent or capture is inactive
	 */
	@Nonnull
	public List<OrderingOccurrence> getOrderingOccurrences() {
		return this.rankingPlanData.orderings();
	}

	/**
	 * Returns the numbered segments of the plan.
	 *
	 * @return shared read-only list in ordinal order, empty when absent or capture is inactive
	 */
	@Nonnull
	public List<SegmentOccurrence> getSegmentOccurrences() {
		return this.rankingPlanData.segmentOccurrences();
	}

	/**
	 * Returns the origins aligned with the top-level sorter list and its implicit fallback.
	 *
	 * @return shared read-only origins with the fallback last, empty when capture is inactive or the plan is empty
	 */
	@Nonnull
	public List<SorterOrigin> getSorterOrigins() {
		return this.rankingPlanData.sorterOrigins();
	}

	/**
	 * Retrieves the source query associated with the current query context.
	 *
	 * @return the source {@link Query} used for the current Evita request
	 */
	@Nonnull
	public Query getSourceQuery() {
		return this.queryContext.getEvitaRequest().getQuery();
	}

	/**
	 * This method will {@link Formula#compute()} the filtered result, applies ordering and cuts out the requested page.
	 * The real execution is performed once per request.
	 *
	 * @param <S> the serializable record type requested for the response page
	 * @param <T> the response subtype selected by the request's result form
	 * @return the response of the form the {@link EvitaRequest} asked for
	 * @see #execute(byte[]) for the dry-run and real-execution contract
	 */
	@Nonnull
	public <S extends Serializable, T extends EvitaResponse<S>> T execute() {
		return execute(null);
	}

	/**
	 * This method will {@link Formula#compute()} the filtered result, applies ordering and cuts out the requested page.
	 * The real execution is performed once per request.
	 *
	 * Verification may call this method on independent siblings or on the plan that will execute for the caller.
	 * The prefetch comparison executes both siblings whenever the forced one has a prefetch order.
	 * Each call overwrites {@link #totalRecordCount} and {@link #primaryKeys}, and formula memos may be reused.
	 * Only the real execution records the finished event and drains the planning context's telemetry stack.
	 * A second real execution with requested telemetry is unsupported.
	 *
	 * Passing a non-null `frozenRandom` puts the execution context into "dry run" mode: results are computed for
	 * plan-comparison purposes only, and telemetry collection is suppressed - see
	 * {@link QueryExecutionContext#isDryRun()}.
	 * The execution context guards both pushes and pops so verification leaves the planning steps balanced.
	 *
	 * @param <S> the serializable record type requested for the response page
	 * @param <T> the response subtype selected by the request's result form
	 * @param frozenRandom verification seed, or null to inherit an enclosing verification or use ordinary randomness
	 * @return the response of the form the {@link EvitaRequest} asked for - entity references or full entity bodies -
	 *         carrying the requested page, the total record count and all requested extra results
	 * @see RandomUtils#getFrozenRandom()
	 */
	@Nonnull
	public <S extends Serializable, T extends EvitaResponse<S>> T execute(@Nullable byte[] frozenRandom) {
		return execute(frozenRandom, null);
	}

	/**
	 * Executes the plan with an optional observer of how many bodies prefetch made available before filtering.
	 *
	 * @param <S> the serializable record type requested for the response page
	 * @param <T> the response subtype selected by the request's result form
	 * @param frozenRandom verification seed, or null to inherit an enclosing verification or use ordinary randomness
	 * @param prefetchedBodyCount receives the count after the prefetch order runs, or null to omit the observation
	 * @return the materialized response, including the requested page, total record count and extra results
	 */
	@Nonnull
	<S extends Serializable, T extends EvitaResponse<S>> T execute(
		@Nullable byte[] frozenRandom,
		@Nullable IntConsumer prefetchedBodyCount
	) {
		final byte[] previousRandom = this.queryContext.exchangeVerificationRandom(
			frozenRandom == null ? this.queryContext.getVerificationRandom() : frozenRandom
		);
		final boolean prefetchedDataSuitableForFiltering = this.prefetcher != null && this.prefetcher.isPrefetchedEntitiesSuitableForFiltering();
		try (
			final QueryExecutionContext executionContext = this.queryContext.createExecutionContext(
				prefetchedDataSuitableForFiltering,
				frozenRandom
			)
		) {
			final TextMatchesOccurrenceDemand demand = this.queryContext.getTextMatchesOccurrenceDemand();
			final RankingCollector rankingCollector;
			if (demand != TextMatchesOccurrenceDemand.NONE && !executionContext.isDryRun() &&
				(demand.contains(Output.RANKING) ||
					(demand.contains(Output.EXPLAINED_ENTITIES) &&
						(!getOrderingOccurrences().isEmpty() || !getSegmentOccurrences().isEmpty())))) {
				rankingCollector = new RankingCollector(
					getOrderingOccurrences(), getSorterOrigins(), getSegmentOccurrences(),
					demand.getExplainedPrimaryKeys()
				);
				executionContext.setRankingCollector(rankingCollector);
			} else {
				rankingCollector = null;
			}
			// de-duplicate storage record reads for the whole execution - the catalog version is pinned here, so
			// a record read twice under the same key is guaranteed to be the same record
			executionContext.openStorageAccessScope();
			executionContext.pushStep(QueryPhase.EXECUTION);
			try {
				// prefetch the entities to allow using them in filtering / sorting in next step
				if (this.prefetcher != null) {
					try {
						executionContext.pushStep(QueryPhase.EXECUTION_PREFETCH);
						executionContext.prefetchEntities(this.prefetcher);
						if (prefetchedBodyCount != null) {
							final List<?> bodies = executionContext.getPrefetchedEntities();
							prefetchedBodyCount.accept(bodies == null ? 0 : bodies.size());
						}
					} finally {
						executionContext.popStep();
					}
				}

				executionContext.pushStep(QueryPhase.EXECUTION_FILTER);
				try {
					// this call triggers the filtering computation and cause memoization of results
					this.filter.initialize(executionContext);
					this.totalRecordCount = this.filter.compute().size();
				} finally {
					executionContext.popStep();
				}

				// sort and slice results
				executionContext.pushStep(QueryPhase.EXECUTION_SORT_AND_SLICE);
				final QueryTelemetry sortStep = rankingCollector == null ? null : this.queryContext.getCurrentStep();
				final EvitaRequest evitaRequest = this.queryContext.getEvitaRequest();
				final OffsetAndLimit offsetAndLimit;
				try {
					this.initSorter(executionContext);
					offsetAndLimit = this.slicer.calculateOffsetAndLimit(
						evitaRequest.getResultForm(), evitaRequest.getStart(), evitaRequest.getLimit(), this.totalRecordCount
					);
					this.primaryKeys = sortAndSliceResult(
						executionContext, this.totalRecordCount,
						this.filter, this.sorters,
						offsetAndLimit
					);
				} finally {
					executionContext.popStep();
				}

				// finally, fabricate extra results
				final EvitaResponseExtraResult[] extraResults = fabricateExtraResults(executionContext);

				// wrap data and return the result
				final T result;
				//noinspection rawtypes
				final Class expectedType = evitaRequest.getExpectedType();
				// if full entity bodies are requested
				if (evitaRequest.isRequiresEntity()) {
					executionContext.pushStep(QueryPhase.FETCHING);
					try {
						// transform PKs to rich SealedEntities
						//noinspection unchecked
						final DataChunk<SealedEntity> dataChunk = createDataChunk(
							expectedType,
							evitaRequest.getResultForm(),
							offsetAndLimit,
							this.totalRecordCount,
							executionContext.fetchEntities(this.primaryKeys),
							sealedEntity -> executionContext.convertToRequestedType(expectedType, sealedEntity)
						);

						// this may produce ClassCast exception if client assigns variable to different result than requests
						//noinspection unchecked
						result = (T) new EvitaEntityResponse<>(
							evitaRequest.getQuery(),
							dataChunk,
							this.primaryKeys,
							extraResults
						);
					} finally {
						executionContext.popStep();
					}
				} else {
					// this may produce ClassCast exception if client assigns variable to different result than requests
					//noinspection unchecked
					final DataChunk<EntityReference> dataChunk = createDataChunk(
						expectedType,
						evitaRequest.getResultForm(),
						offsetAndLimit,
						this.totalRecordCount,
						Arrays.stream(this.primaryKeys)
							// returns simple reference to the entity (i.e. primary key and type of the entity)
							// TOBEDONE JNO - we should return a reference including the actual entity version information
							// so that the client might implement its local cache
							.mapToObj(executionContext::translateToEntityReference)
							.collect(Collectors.toList()),
						CONVERSION_NOT_SUPPORTED
					);

					// this may produce ClassCast exception if client assigns variable to different result than requests
					//noinspection unchecked
					result = (T) new EvitaEntityReferenceResponse(
						evitaRequest.getQuery(),
						dataChunk,
						this.primaryKeys,
						extraResults
					);
				}

				// the statistics were accumulated where the reads happened - hand them to the response rather than
				// letting it reconstruct them by walking the entities it carries. This must precede
				// `recordQueryMetrics`, which reads them back off the response to fill its telemetry metrics.
				result.setIoFetchStatistics(
					executionContext.getIoFetchCount(),
					executionContext.getIoFetchedBytes()
				);

				final TextMatchesIdRegistry textMatchesIds =
					recordQueryMetrics(executionContext, result, prefetchedDataSuitableForFiltering);

				writeTelemetryExplanations(executionContext, textMatchesIds, offsetAndLimit, sortStep);
				executionContext.finalizeTelemetry();

				// runs before the finished event's finish-and-commit pair so that the pair stays one uninterrupted
				// unit; the finished event's duration therefore includes the classification
				commitTextMatchClassifiedEvent(executionContext);

				if (!executionContext.isDryRun()) {
					ofNullable(this.queryContext.getQueryFinishedEvent())
						.ifPresent(
							it -> it.finish(
								prefetchedDataSuitableForFiltering,
								this.filter.getEstimatedCardinality(),
								this.primaryKeys == null ? 0 : this.primaryKeys.length,
								this.totalRecordCount,
								result::getIoFetchCount,
								result::getIoFetchedSizeBytes,
								this.filter.getEstimatedCost(),
								this.filter.getCost()
							).commit()
						);
				}
				return result;
			} finally {
				executionContext.popStep();
			}
		} finally {
			this.queryContext.exchangeVerificationRandom(previousRandom);
		}
	}

	/**
	 * Publishes the classification of the logical query when the subscriber is still active. Planning creates
	 * the event only for opted-in root queries, and alternative-plan dry runs do not publish it.
	 * A failure of a bound text formula propagates before either query event is committed.
	 * @param executionContext execution that produced the complete result
	 */
	private void commitTextMatchClassifiedEvent(@Nonnull QueryExecutionContext executionContext) {
		final TextMatchClassifiedEvent event = this.queryContext.getTextMatchClassifiedEvent();
		if (event == null || executionContext.isDryRun() || !event.shouldCommit()) {
			return;
		}
		Assert.isPremiseValid(
			this.queryContext.getTextMatchesOccurrenceDemand().contains(Output.OCCURRENCE_FORMULAS),
			() -> "Text-match classification has no occurrence formula demand for " +
				this.queryContext.getEvitaRequest().getEntityType() + "."
		);
		event.classify(executionContext.getTextMatchesEvaluation(this).textMatch());
		event.commit();
	}

	/**
	 * Attaches the query level numbers the engine has just finished computing to the {@link QueryPhase#OVERALL} root
	 * of the telemetry tree.
	 *
	 * These are the very same values the `FinishedEvent` reports to JFR and Prometheus, and until now none of them
	 * reached the client debugging the one slow query it actually cares about. Attaching them costs nothing extra:
	 * every value here is either already computed or memoized by the time the query is answered.
	 *
	 * **This works only because the telemetry root travels into the response as a live reference.**
	 * {@link #fabricateExtraResults(QueryExecutionContext)} appends the still-open root to the extra results well
	 * before this point, so writing into it here is visible to the client - exactly the coupling the root's own
	 * `spentTime` already depends on. A well-meaning refactor that hands the response a defensive copy of the tree
	 * would silently drop both.
	 *
	 * The guard is telemetry's own rather than the `FinishedEvent`'s. The two are switched independently, so folding
	 * this into the event's presence check would make the metrics vanish whenever JFR recording happens to be off,
	 * for a client that explicitly asked for a profile.
	 *
	 * **`getTelemetryRoot()` really is the `OVERALL` root here, but only for a non-local reason.** It returns the
	 * *bottom* of its context's telemetry stack, and a nested query's context is seeded with the step that spawned
	 * it rather than with the tree root - see `EntityCollection#createQueryContext(QueryPlanningContext, ...)`. What
	 * keeps query level metrics on the real root is that nested queries are planned through
	 * {@link QueryPlanner#planNestedQuery} and never reach this method: the only contexts that get here come from
	 * the root-seeding `createQueryContext(EvitaRequest, EvitaSessionContract)` and the verification siblings.
	 * Dry runs for alternative indexes, the prefetch comparison and the key-free baseline leave these metrics to the
	 * caller's real execution. `QueryTelemetryRootFunctionalTest` exercises the boundary with a nested query.
	 *
	 * @param executionContext                  context that knows whether a telemetry tree is being built at all
	 * @param result                            the assembled response, which is where the I/O counters come from
	 * @param prefetchedDataSuitableForFiltering whether the planner filtered over prefetched bodies instead of indexes
	 * @return the text id registry used by the executed formula plan, null when no plan or occurrences were collected
	 */
	@Nullable
	private TextMatchesIdRegistry recordQueryMetrics(
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull EvitaResponse<?> result,
		boolean prefetchedDataSuitableForFiltering
	) {
		if (executionContext.isTelemetryCollected()) {
			final QueryTelemetry telemetryRoot = this.queryContext.getTelemetryRoot();
			telemetryRoot
				.recordMetric(StepMetric.ESTIMATED_CARDINALITY, this.filter.getEstimatedCardinality())
				.recordMetric(StepMetric.ACTUAL_CARDINALITY, this.totalRecordCount)
				.recordMetric(StepMetric.RECORDS_RETURNED, this.primaryKeys == null ? 0 : this.primaryKeys.length)
				.recordMetric(StepMetric.IO_FETCH_COUNT, result.getIoFetchCount())
				.recordMetric(StepMetric.IO_FETCHED_SIZE_BYTES, result.getIoFetchedSizeBytes())
				.recordMetric(StepMetric.PREFETCHED, prefetchedDataSuitableForFiltering);
			// both costs report Long.MAX_VALUE for "not known" rather than failing - the estimate when the
			// arithmetic overflowed, the real one when the formula was never computed - and that has to surface as
			// an unrecorded metric, not as a nine-quintillion cost on somebody's dashboard
			recordCostIfKnown(telemetryRoot, StepMetric.ESTIMATED_COST, this.filter.getEstimatedCost());
			recordCostIfKnown(telemetryRoot, StepMetric.ACTUAL_COST, this.filter.getCost());

			// the plan that actually ran, recorded here rather than during planning on purpose: by now the winning
			// formula has been computed, so its nodes can report the result counts and real costs the alternatives
			// recorded at planning time necessarily could not. Rendering computes nothing - a branch the formula
			// short-circuited past is legitimately unmemoized and is reported as such.
			//
			// Keeping this below the ACTUAL_COST line is no longer a *correctness* requirement - the renderer
			// reads Formula#getMemoizedCost(), which cannot fall through to a computing cost path - but it is
			// still what makes the plan's costs worth reading: the cost pass above is what prices the nodes, and
			// a node nobody has priced reports no cost at all. Render first and the plan is structurally identical
			// but numerically emptier
			if (executionContext.isTelemetryPlanCollected()) {
				final TextMatchesIdRegistry textMatchesIds =
					this.textMatchesOccurrences == TextMatchesOccurrences.EMPTY ?
						null : TextMatchesIdRegistry.of(this.textMatchesOccurrences);
				telemetryRoot.recordPlan(FormulaPlanVisitor.toPlan(this.filter, textMatchesIds));
				return textMatchesIds;
			}
		}
		return null;
	}

	/**
	 * Attaches every debug record of the executed plan here, after the metrics and formula plan have been recorded
	 * and while the response still holds the open telemetry root. Each record uses
	 * {@link QueryExecutionContext#isTelemetryOutputCollected(Output)} with its own output. Dry runs never write
	 * records. Both text records are timed within the open execution step, and reuse the formula plan's registry
	 * when it was built. A ranking record goes on the sort step that placed the final page.
	 *
	 * The explained-entities record plans the filter once more in an isolated diagnostic planning tree, after the
	 * execution and within the same step. For matched keys outside the page it also reads the executed sort's
	 * ordering and segment evidence when available. Text details come from the executed plan's search bindings.
	 * If diagnostic planning fails, the requested query fails.
	 *
	 * @param executionContext context that determines which requested records reach the response
	 * @param textMatchesIds registry from formula plan rendering, or null when the plan did not need one
	 * @param offsetAndLimit slice actually returned by the execution
	 * @param sortStep executed sort step, null when ranking or telemetry is not collected
	 */
	private void writeTelemetryExplanations(
		@Nonnull QueryExecutionContext executionContext,
		@Nullable TextMatchesIdRegistry textMatchesIds,
		@Nonnull OffsetAndLimit offsetAndLimit,
		@Nullable QueryTelemetry sortStep
	) {
		final boolean textMatching = executionContext.isTelemetryOutputCollected(Output.TEXT_MATCHING);
		final boolean textRanking = sortStep != null && executionContext.isTelemetryOutputCollected(Output.RANKING);
		final TextMatchesIdRegistry ids;
		if (textMatchesIds != null) {
			ids = textMatchesIds;
		} else if (textRanking || (textMatching && this.textMatchesOccurrences != TextMatchesOccurrences.EMPTY)) {
			ids = TextMatchesIdRegistry.of(this.textMatchesOccurrences);
		} else {
			// A request without either text record, or an empty matching-only request, needs no id table.
			ids = null;
		}
		if (textMatching) {
			final TextMatchingExplanation explanation;
			if (this.textMatchesOccurrences == TextMatchesOccurrences.EMPTY) {
				explanation = new TextMatchingExplanation(List.of());
			} else {
				explanation = TextMatchingExplanationFactory.create(
					ids, this.queryContext.getFilterBy(), this.queryContext.getLocale(),
					this.queryContext.getTextMatchesOccurrenceDemand().getExpandedTermsLimit()
				);
			}
			this.queryContext.getTelemetryRoot().recordTextMatching(explanation);
		}
		if (textRanking) {
			sortStep.recordRanking(RankingExplanationFactory.create(
				this.rankingPlanData, executionContext.getRankingCollector(), this.primaryKeys,
				this.queryContext.getOrderBy(), ids, executionContext::translateToEntityPrimaryKey,
				this.queryContext.isEntityTypeKnown() ? this.queryContext.getSchema() : null
			));
		}
		if (executionContext.isTelemetryOutputCollected(Output.EXPLAINED_ENTITIES)) {
			this.queryContext.getTelemetryRoot().recordExplainedEntities(
				EntityExplanationFactory.create(
					this.queryContext, executionContext, this.textMatchesOccurrences, this.filter.compute(),
					this.primaryKeys, offsetAndLimit.offset(),
					this.queryContext.getTextMatchesOccurrenceDemand().getExplainedPrimaryKeys(),
					executionContext.getRankingCollector(), getOrderingOccurrences().size(),
					getSegmentOccurrences().size()
				)
			);
		}
	}

	/**
	 * Records a formula cost on the telemetry root, unless the formula reported it as unknown.
	 *
	 * @param telemetryRoot telemetry root to record data to
	 * @param metric the cost metric being recorded
	 * @param cost   the value the formula reported, possibly the `Long.MAX_VALUE` "not known" sentinel
	 */
	private static void recordCostIfKnown(
		@Nonnull QueryTelemetry telemetryRoot,
		@Nonnull StepMetric metric,
		long cost
	) {
		if (cost != Long.MAX_VALUE) {
			telemetryRoot.recordMetric(metric, cost);
		}
	}

	/**
	 * This method will process all {@link #extraResultProducers} and asks each an every of them to create an extra
	 * result that was requested in the query. Result array is not cached and execution cost is paid for each method
	 * call. This method is expected to be called only once, though.
	 *
	 * When query telemetry was requested, its root node is appended to the returned array as just another extra
	 * result. Note that the node is appended here while it is still *open* - the telemetry tree is closed later, by
	 * the {@link QueryExecutionContext#finalizeTelemetry()} call in {@link #execute(byte[])}. This is safe only
	 * because what travels into the response is a reference to the very node that call finishes; do not defensively
	 * copy the telemetry tree at this point or the response would carry unfinished timings.
	 *
	 * @param executionContext the execution context to fabricate the extra results with
	 * @return the fabricated extra results, plus the telemetry root when telemetry was requested
	 */
	@Nonnull
	public EvitaResponseExtraResult[] fabricateExtraResults(@Nonnull QueryExecutionContext executionContext) {
		final LinkedList<EvitaResponseExtraResult> extraResults = new LinkedList<>();
		if (!this.extraResultProducers.isEmpty()) {
			executionContext.pushStep(QueryPhase.EXTRA_RESULTS_FABRICATION);
			try {
				for (ExtraResultProducer extraResultProducer : this.extraResultProducers) {
					// register sub-step for each fabricator so that we can track which were the costly ones
					executionContext.pushStep(
						EXTRA_RESULT_ITEM_FABRICATION,
						() -> extraResultProducer.getClass().getSimpleName()
					);
					try {
						final EvitaResponseExtraResult extraResult = extraResultProducer.fabricate(executionContext);
						if (extraResult != null) {
							extraResults.add(extraResult);
						}
					} finally {
						executionContext.popStep();
					}
				}
			} finally {
				executionContext.popStep();
			}
		}

		executionContext.getTelemetryRoot()
			.ifPresent(extraResults::add);

		return extraResults.toArray(EvitaResponseExtraResult[]::new);
	}

	/**
	 * Reports whether execution starts with a prefetch order.
	 *
	 * @return whether this plan has a prefetch order
	 */
	boolean hasPrefetchOrder() {
		return this.prefetcher != null;
	}

	/**
	 * Describes the verification arm, its prefetch order and its chosen index.
	 * Under the denied policy any prefetch order contains only required bodies.
	 *
	 * @param optionalPrefetchDenied whether the arm was planned with the policy that denies optional prefetch
	 * @return the plan label and the selected index description
	 */
	@Nonnull
	String describePrefetchPlan(boolean optionalPrefetchDenied) {
		final String arm = optionalPrefetchDenied ? "denied plan" : "forced plan";
		final String order;
		if (!hasPrefetchOrder()) {
			order = "no prefetch order";
		} else if (optionalPrefetchDenied) {
			order = "required-body prefetch order";
		} else {
			order = "prefetch order";
		}
		return arm + " (" + order + ") [" + this.description + "]";
	}

	/**
	 * Returns human-readable description of the plan which doesn't reveal any sensitive data. The description may be
	 * logged or inserted into traces.
	 *
	 * @return human-readable description of the plan
	 */
	@Nonnull
	public String getDescription() {
		final StringBuilder result = new StringBuilder(512);
		final EvitaRequest evitaRequest = this.queryContext.getEvitaRequest();
		final int offset = evitaRequest.getStart();
		final int limit = evitaRequest.getLimit();
		final String entityType = ofNullable(evitaRequest.getEntityType()).orElse("<ANY TYPE>");
		result.append("offset ")
			.append(offset)
			.append(" limit ")
			.append(limit)
			.append(" `")
			.append(entityType)
			.append("` entities using ")
			.append(this.description);
		for (ExtraResultProducer extraResultProducer : this.extraResultProducers) {
			result.append(" + ").append(extraResultProducer.getDescription());
		}
		return result.toString();
	}

	/**
	 * Returns the attributes describing this query, to be attached to the tracing span covering its execution.
	 *
	 * The attributes are read off the {@link FinishedEvent} the planning context collected, so this method is only
	 * meaningful **after** {@link #execute(byte[])} has finished - before that the counters would still be zero.
	 * When no {@link FinishedEvent} is being collected at all an empty array is returned rather than a set of blank
	 * attributes, which keeps spans free of misleading zeroes.
	 *
	 * Unlike {@link #getDescription()}, the returned attributes **do** carry the query's constraints verbatim and any
	 * client-supplied labels, so they are not suitable for a context where client data must not appear.
	 *
	 * @return attributes of the span covering this query, or an empty array when no metrics were collected
	 */
	@Nonnull
	public SpanAttribute[] getSpanAttributes() {
		final EvitaRequest evitaRequest = this.getEvitaRequest();
		final Query query = evitaRequest.getQuery();
		final FinishedEvent queryFinishedEvent = this.queryContext.getQueryFinishedEvent();
		if (queryFinishedEvent == null) {
			return SpanAttribute.EMPTY_ARRAY;
		} else {
			final SpanAttribute[] systemAttributes = {
				new SpanAttribute("collection", query.getCollection() == null ? "<NONE>" : query.getCollection().toString()),
				new SpanAttribute("filter", query.getFilterBy() == null ? "<NONE>" : query.getFilterBy().toString()),
				new SpanAttribute("order", query.getOrderBy() == null ? "<NONE>" : query.getOrderBy().toString()),
				new SpanAttribute("require", query.getRequire() == null ? "<NONE>" : query.getRequire().toString()),
				new SpanAttribute("prefetch", queryFinishedEvent.getPrefetched() == null ? "<NONE>" : queryFinishedEvent.getPrefetched()),
				new SpanAttribute("scannedRecords", queryFinishedEvent.getScanned()),
				new SpanAttribute("totalRecordCount", queryFinishedEvent.getFound()),
				new SpanAttribute("returnedRecordCount", queryFinishedEvent.getReturned()),
				new SpanAttribute("fetchedRecordCount", queryFinishedEvent.getFetched()),
				new SpanAttribute("fetchedRecordSizeBytes", queryFinishedEvent.getFetchedSizeBytes()),
				new SpanAttribute("estimatedComplexity", queryFinishedEvent.getEstimatedComplexity()),
				new SpanAttribute("complexity", queryFinishedEvent.getRealComplexity())
			};
			if (evitaRequest.getLabels().length > 0) {
				return ArrayUtils.mergeArrays(
					systemAttributes,
					Arrays.stream(evitaRequest.getLabels())
						.map(label -> new SpanAttribute(label.getLabelName(), label.getLabelValue()))
						.toArray(SpanAttribute[]::new)
				);
			} else {
				return systemAttributes;
			}
		}
	}

	/**
	 * Method creates requested implementation of {@link DataChunk} with results.
	 *
	 * When `data` does not already hold instances of `expectedType`, the elements are run through `converter` - which
	 * is how a client that asked for its own interface or POJO gets it. Only {@link SealedEntity} elements can be
	 * converted this way; anything else is a mismatch between what was planned and what was requested and raises
	 * {@link UnexpectedResultException}. The homogeneity of the list is assumed, so only its first element is probed.
	 *
	 * @param expectedType     the element type the client asked for
	 * @param resultForm       whether a page-based or an offset-based chunk is to be created
	 * @param offsetAndLimit   the resolved slice `data` was taken from
	 * @param totalRecordCount total number of records matched by the query, before paging
	 * @param data             the already-sliced results
	 * @param converter        converts a {@link SealedEntity} into `expectedType`; pass
	 *                         {@link #CONVERSION_NOT_SUPPORTED} for result forms where no conversion can occur
	 * @return the data chunk of the form dictated by `resultForm`
	 * @throws UnexpectedResultException when `data` holds elements that are neither `expectedType` nor convertible
	 */
	@Nonnull
	public <T extends Serializable> DataChunk<T> createDataChunk(
		@Nonnull Class<T> expectedType,
		@Nonnull ResultForm resultForm,
		@Nonnull OffsetAndLimit offsetAndLimit,
		int totalRecordCount,
		@Nonnull List<T> data,
		@Nonnull Function<SealedEntity, ?> converter
	) {
		if (!data.isEmpty()) {
			if (!expectedType.isInstance(data.getFirst())) {
				if (data.getFirst() instanceof SealedEntity) {
					//noinspection unchecked
					data = (List<T>) data.stream()
						.map(SealedEntity.class::cast)
						.map(converter)
						.toList();
				} else {
					throw new UnexpectedResultException(expectedType, data.getFirst().getClass());
				}
			}
		}

		final int limit = offsetAndLimit.limit();
		return switch (resultForm) {
			case PAGINATED_LIST -> new PaginatedList<>(
				limit == 0 ? 1 : offsetAndLimit.length() / limit,
				offsetAndLimit.lastPageNumber(),
				limit,
				totalRecordCount,
				data
			);
			case STRIP_LIST -> new StripList<>(
				offsetAndLimit.offset(),
				limit,
				totalRecordCount,
				data
			);
		};
	}

	/**
	 * Binds every sorter in the chain to the execution context before any of them is asked to sort. Sorters that do
	 * not participate in transactional data (they do not implement {@link TransactionalDataRelatedStructure}) need no
	 * binding and are skipped. Must run before
	 * {@link #sortAndSliceResult(QueryExecutionContext, int, Formula, Collection, OffsetAndLimit)}, since an
	 * uninitialized sorter has no access to the indexes it sorts by.
	 *
	 * @param executionContext the execution context to use
	 */
	private void initSorter(@Nonnull QueryExecutionContext executionContext) {
		for (Sorter theSorter : this.sorters) {
			if (theSorter instanceof TransactionalDataRelatedStructure tdrs) {
				tdrs.initialize(executionContext);
			}
		}
	}

}
