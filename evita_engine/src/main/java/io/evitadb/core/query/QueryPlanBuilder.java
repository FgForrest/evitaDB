/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.query.require.FetchRequirementCollector;
import io.evitadb.api.requestResponse.chunk.DefaultSlicer;
import io.evitadb.api.requestResponse.chunk.Slicer;
import io.evitadb.core.metric.event.query.FinishedEvent;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.prefetch.PrefetchFormulaVisitor;
import io.evitadb.core.query.extraResult.ExtraResultProducer;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrenceRegistry;
import io.evitadb.core.query.sort.fulltext.RankingPlanData;
import io.evitadb.index.Index;
import io.evitadb.index.IndexActivity;
import io.evitadb.index.usage.SchemaCapabilityUsage;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static java.util.Optional.ofNullable;

/**
 * This DTO represents the carrier object that combines the constructed filtering {@link #filterFormula} with the link to
 * {@link #targetIndexes} used for evaluation so that they can be reused for extra result computation and also
 * optional reference to {@link #prefetchFormulaVisitor} that is capable of prefetching entity bodies that could
 * be used for filtering/sorting instead of accessing the indexes.
 */
@RequiredArgsConstructor
public class QueryPlanBuilder implements FetchRequirementCollector {
	/**
	 * Reference to the query context that allows to access entity bodies, indexes, original request and much more.
	 */
	private final QueryPlanningContext queryContext;
	/**
	 * Filtering formula tree.
	 */
	@Nonnull
	@Getter private final Formula filterFormula;
	/**
	 * Reference to {@link FilterByVisitor} used for creating filterFormula.
	 */
	@Getter private final FilterByVisitor filterByVisitor;
	/**
	 * Indexes that were used for creating {@link #filterFormula}.
	 */
	@Nonnull
	@Getter private final TargetIndexes<?> targetIndexes;
	/**
	 * Collects information about entities that can be prefetched for filtering or sorting.
	 * A builder used only to check constraints has no prefetch visitor.
	 */
	@Nullable
	@Getter private final PrefetchFormulaVisitor prefetchFormulaVisitor;
	/**
	 * The sorters that is responsible for ordering the filtered results.
	 */
	@Nullable
	@Getter private Collection<Sorter> sorters;
	/** Relevance metadata recorded alongside the sorters, or null when inactive. */
	@Nullable private OrderingOccurrenceRegistry orderingOccurrenceRegistry;
	/**
	 * The `slicer` variable represents an instance of the Slicer interface used to determine the offset and limit
	 * for paginating query results. By default, it is set to the `DefaultSlicer` instance. The slicer can be customized
	 * to apply different pagination strategies by invoking the {@link #setSlicer} method.
	 */
	@Nullable
	private Slicer slicer = DefaultSlicer.INSTANCE;
	/**
	 * Collection of {@link ExtraResultProducer} that compute additional results requested in response.
	 */
	@Nonnull
	@Getter private Collection<ExtraResultProducer> extraResultProducers = Collections.emptyList();

	/**
	 * Returns empty query plan - the answer to a query the index selection proved to match nothing.
	 *
	 * Such a query uses no index, so no index counts it as queried, but it still counts the schema capabilities it
	 * requested ({@link SchemaCapabilityUsage}): its constraints were checked by
	 * {@link QueryPlanner#planOverEmptyIndexes} exactly as they are translated where the entities exist, and dropping
	 * any flag they needed would break the query.
	 * The drain counts them once per logical query, the same as {@link #build()} does - a query is answered either by
	 * this plan or by a built one, never by both, and what a plan of a nested query counted already is not counted
	 * again (see {@link QueryPlanningContext#drainRequestedCapabilitiesToCount()}).
	 * An empty plan of a nested query in the diagnostic planning tree that explains named entities counts nothing,
	 * because no context of that tree accumulates a capability.
	 *
	 * @param queryContext planning context of the query, holding the capabilities its check accumulated
	 * @param occurrences occurrence snapshot for this empty plan
	 * @return the plan producing no entity
	 */
	@Nonnull
	public static QueryPlan empty(
		@Nonnull QueryPlanningContext queryContext, @Nonnull TextMatchesOccurrences occurrences
	) {
		final List<SchemaCapabilityUsage> requestedCapabilities = queryContext.drainRequestedCapabilitiesToCount();
		if (!requestedCapabilities.isEmpty()) {
			final long now = System.currentTimeMillis();
			for (SchemaCapabilityUsage requestedCapability : requestedCapabilities) {
				requestedCapability.recordRequested(now);
			}
		}
		return new QueryPlan(
			queryContext,
			"None",
			EmptyFormula.INSTANCE,
			null,
			List.of(NoSorter.INSTANCE),
			DefaultSlicer.INSTANCE,
			Collections.emptyList(),
			occurrences,
			RankingPlanData.EMPTY
		);
	}

	@Override
	public void addRequirementsToPrefetch(@Nonnull EntityContentRequire... require) {
		this.queryContext.addRequirementToPrefetch(require);
	}

	@Nonnull
	@Override
	public EntityContentRequire[] getRequirementsToPrefetch() {
		return this.queryContext.getRequirementsToPrefetch();
	}

	/**
	 * Returns description of the variant of this builder (source index).
	 */
	@Nonnull
	public String getDescription() {
		return this.targetIndexes.getIndexDescription();
	}

	/**
	 * Returns description of the variant of this builder (source index).
	 */
	@Nonnull
	public String getDescriptionWithCosts() {
		return this.targetIndexes.toStringWithCosts(getEstimatedCost());
	}

	/**
	 * Returns estimated costs for computing filtered result.
	 *
	 * @see Formula#getEstimatedCost()
	 */
	public long getEstimatedCost() {
		return this.filterFormula.getEstimatedCost();
	}

	/**
	 * Method accepts a sorters that should be used for sorting the filtered results.
	 *
	 * @param sorters the list of sorters that defines the sorting logic to be applied to the query results
	 * @param orderingOccurrenceRegistry candidate ranking metadata, null when inactive
	 */
	public void setSorters(
		@Nonnull List<Sorter> sorters, @Nullable OrderingOccurrenceRegistry orderingOccurrenceRegistry
	) {
		this.sorters = sorters;
		this.orderingOccurrenceRegistry = orderingOccurrenceRegistry;
	}

	/**
	 * Sets the slicer that will be used to determine the offset and limit for query results.
	 *
	 * @param slicer the slicer responsible for calculating offset and limit
	 */
	public void setSlicer(@Nonnull Slicer slicer) {
		this.slicer = slicer;
	}

	/**
	 * Method accepts a collection of extra result producers that compute additional results requested in the response.
	 */
	public void setExtraResultProducers(@Nonnull Collection<ExtraResultProducer> extraResultProducers) {
		this.extraResultProducers = extraResultProducers;
	}

	/**
	 * Creates a final query plan instance.
	 *
	 * This is also where the winning index set is counted as **queried** ({@link IndexActivity}). The seam is here
	 * rather than on {@link QueryPlan} because this is the last point that still holds the index *instances*, which
	 * the plan itself does not - it carries only their description string. A query answered without any index at all
	 * goes through {@link #empty(QueryPlanningContext, TextMatchesOccurrences)} instead and correctly counts no index.
	 *
	 * **One increment means "the planner handed this plan back", not "this plan produced a response".** The set counted
	 * is the one that won the cost comparison, and a losing variant is normally never built - but two callers build a
	 * plan only to take a single piece off it: `ReferencedEntityFetcher` reads `getSorters()` when references are
	 * ordered by a referenced entity's property, and `HavingTranslatorHelper` reads `getFilter()`. Both count, and that
	 * is the intended reading - the sorter and the formula do run against those very indexes.
	 *
	 * **Under alternative-index verification one query counts an index repeatedly, and counts losing candidates
	 * too.** With {@link io.evitadb.api.query.require.DebugMode#VERIFY_ALTERNATIVE_INDEX_RESULTS} enabled,
	 * {@link QueryPlanner#verifyConsistentResultsInAllPlans} builds and executes the preferred plan and every
	 * alternative, after which the preferred plan is built once more to be returned. Those plans genuinely execute
	 * against the indexes they name, so the extra increments are work performed rather than a miscount, and are left
	 * standing; exact arithmetic on these readings simply requires a query without alternative-index verification.
	 *
	 * This is also where the schema capabilities the query asked for are counted as **requested**
	 * ({@link SchemaCapabilityUsage}), and the two readings deliberately behave differently under that debug mode.
	 * The capability side counts **once per logical query regardless**, because
	 * {@link QueryPlanningContext#drainRequestedCapabilitiesToCount()} hands the accumulator over and leaves the
	 * context holding nothing - every further build of that same query finds an empty list - and leaves out what
	 * another plan of the same logical query, a nested query planned with it or by its fetch, counted already. That
	 * difference is not an
	 * inconsistency: an index counts a physical read that genuinely happened again, while a capability counts a
	 * question the query asked, and asking it a second time to verify the answer does not make it a second question.
	 * The empty-plan short-circuit {@link #empty(QueryPlanningContext, TextMatchesOccurrences)} counts capabilities.
	 * It is taken when index selection comes back empty, and the constraints of such a query are translated only to be
	 * checked - over empty indexes, by {@link QueryPlanner#planOverEmptyIndexes} - in a pass whose plan is thrown away.
	 * What that translation accumulates is drained by the empty plan instead, because the query asked for it all the
	 * same: counting it nowhere would make a flag only such queries use look dead.
	 *
	 * A plan built in the diagnostic planning tree that explains named entities records neither reading: it counts
	 * no winning index, and the drain finds no capability, because no context of that tree accumulates one. The
	 * explanation re-plans a query that was already counted, and counting it again would inflate both readings.
	 * A key-free verification sibling ({@link QueryPlanningContext#createVerificationSibling()}) and any plan built
	 * during a verification execution count neither capabilities nor index activity and start no finished event.
	 * Key-free siblings supply the forced and denied prefetch plans and the independent baseline
	 * for formula-sharing verification. Their work belongs to the same logical query.
	 *
	 * The cost is `O(winning set)` volatile increments plus one per distinct capability the query named, both bounded
	 * from below by the reads the query is about to perform on those very indexes.
	 *
	 * @return a fresh execution plan retaining this builder's query context, filtering and result-processing inputs
	 */
	@Nonnull
	public QueryPlan build() {
		final PrefetchFormulaVisitor prefetch = Objects.requireNonNull(
			this.prefetchFormulaVisitor, "A builder checking constraints cannot build a query plan."
		);
		if (!this.queryContext.isDiagnosticPlanning() && !this.queryContext.isVerificationSibling() &&
			!this.queryContext.isVerificationExecutionActive()) {
			ofNullable(this.queryContext.getQueryFinishedEvent()).ifPresent(FinishedEvent::startExecuting);
			final List<? extends Index<?>> winningIndexes = this.targetIndexes.getIndexes();
			final List<SchemaCapabilityUsage> requestedCapabilities =
				this.queryContext.drainRequestedCapabilitiesToCount();
			if (!winningIndexes.isEmpty() || !requestedCapabilities.isEmpty()) {
				// one instant for both readings, so a single query cannot stamp them with two different moments
				final long now = System.currentTimeMillis();
				for (final Index<?> index : winningIndexes) {
					// No holder is allocated on a server that does not track usage statistics.
					final IndexActivity activity = index.getActivity();
					if (activity != null) {
						activity.recordQuery(now);
					}
				}
				// the holders were resolved while the schema was being looked up anyway, so this is an increment per
				// distinct capability the query named - no lookup, no hashing, no allocation
				for (SchemaCapabilityUsage requestedCapability : requestedCapabilities) {
					requestedCapability.recordRequested(now);
				}
			}
		}
		// propagate all collected requirements to the prefetch formula visitor
		prefetch.addRequirement(
			this.queryContext.getRequirementsToPrefetch()
		);
		final TextMatchesOccurrences occurrences = this.filterByVisitor.getTextMatchesOccurrences();
		final Collection<Sorter> plannedSorters =
			this.sorters == null || this.sorters.isEmpty() ? List.of(NoSorter.INSTANCE) : this.sorters;
		return new QueryPlan(
			this.queryContext,
			this.targetIndexes.getIndexDescription(),
			this.filterFormula,
			prefetch.createPrefetcherIfNeededOrWorthwhile().orElse(null),
			plannedSorters,
			this.slicer,
			this.extraResultProducers,
			occurrences,
			this.orderingOccurrenceRegistry == null ? RankingPlanData.EMPTY :
				this.orderingOccurrenceRegistry.freeze(this.filterFormula, occurrences, plannedSorters)
		);
	}
}
