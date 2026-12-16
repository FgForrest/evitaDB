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

import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.OrderInScope;
import io.evitadb.api.query.order.RelevanceText;
import io.evitadb.api.query.order.Segments;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaRequest.ConditionalGap;
import io.evitadb.api.requestResponse.EvitaRequest.ResultForm;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.core.exception.InconsistentResultsException;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.base.NotFormula;
import io.evitadb.core.query.algebra.deferred.DeferredFormula;
import io.evitadb.core.query.algebra.deferred.FormulaWrapper;
import io.evitadb.core.query.algebra.prefetch.PrefetchFormulaVisitor;
import io.evitadb.core.query.algebra.prefetch.PrefetchOrder;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.algebra.utils.visitor.FormulaCloner;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.core.query.algebra.utils.visitor.FormulaPlanVisitor;
import io.evitadb.core.query.extraResult.ExtraResultPlanningVisitor;
import io.evitadb.core.query.extraResult.ExtraResultProducer;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FormulaOptimizer;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceBinder;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.indexSelection.IndexSelectionResult;
import io.evitadb.core.query.indexSelection.IndexSelectionVisitor;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.core.query.policy.BitmapFavouringNoCachePolicy;
import io.evitadb.core.query.policy.PlanningPolicy;
import io.evitadb.core.query.policy.PrefetchForcingPolicy;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.OrderByVisitor;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrenceRegistry;
import io.evitadb.core.query.sort.primaryKey.sorter.AscendingPrimaryKeySorter;
import io.evitadb.core.query.sort.primaryKey.sorter.TranslatedPrimaryKeySorter;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.Index;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.spi.store.catalog.chunk.ExpressionBasedSlicer;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.RandomUtils;
import io.evitadb.core.query.algebra.identity.FormulaKey;
import io.evitadb.core.query.algebra.identity.IdentityExempt;
import io.evitadb.core.query.algebra.identity.IdentityRecord;
import io.evitadb.core.query.algebra.identity.KeyAccumulator;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import static java.util.Optional.ofNullable;

/**
 * {@link QueryPlanner} translates {@link EvitaRequest} to a {@link QueryPlan}. It has two main functions:
 *
 * - to choose the best index(es) to be used in query execution
 * - to construct the {@link QueryPlan} body that consists of a tree of formulas
 *
 * The planner doesn't really compute the result - only prepares the recipe for computing it. Result is computed
 * after {@link QueryPlan#execute()} is called. Preparation of the {@link QueryPlan} should be really fast and can be
 * called anytime without big performance penalty.
 *
 * The planner uses <a href="https://en.wikipedia.org/wiki/Visitor_pattern">Visitor</a> pattern to translate tree
 * of {@link FilterConstraint} to a tree of {@link AbstractFormula}.
 *
 * Because "cheap" is the whole point, the planner routinely plans **several** alternatives - one per candidate
 * index set - and keeps the one with the lowest {@link Formula#getEstimatedCost()}. The expensive follow-up work
 * (sorting, extra results) is then done only for the winner, unless a {@link DebugMode} asks for all of them to be
 * built and cross-checked against each other.
 *
 * A query that index selection proves to match nothing is answered by an empty plan, but its constraints are still
 * checked against the schemas by a plan over empty stand-in indexes that is thrown away. That plan is translated in
 * constraint check mode, which reads no data, so that the empty answer stays as cheap as the principle above demands:
 * fast, and allocating almost nothing whatever the size of the collections. See
 * {@link QueryPlanningContext#runInConstraintCheckMode(Runnable)} for why the mode exists and what every translator
 * owes it.
 *
 * The class is a static utility - it holds no state of its own, everything lives in the passed
 * {@link QueryPlanningContext}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class QueryPlanner {
	/**
	 * Description of the index set {@link #planOverEmptyIndexes} plans over: the empty indexes standing in for the
	 * requested scopes of a query that matches nothing, planned only to check its constraints. It names that planning
	 * pass in the query telemetry, where it would otherwise read as a regular plan.
	 */
	public static final String CONSTRAINT_CHECK_INDEX_DESCRIPTION = "NONE (constraints checked over empty indexes)";

	/**
	 * Method evaluates the {@link QueryPlanningContext#getEvitaRequest()} and creates an "action plan" that allows
	 * to compute the appropriate response for it. This method is the heart of the query planner logic.
	 *
	 * Planning passes through these phases:
	 *
	 * 1. filtering formula construction for all possible indexes
	 *    and selecting the formula / index combination with the lowest estimated cost
	 * 2. creating sorter that will take care of ordering and slicing the result page
	 * 3. prefetching the entity bodies if the filtering requires it, or it would produce results faster
	 * 4. creating extra result computers, that will create and provide extra results for the request
	 *
	 * The expensive work normally executes when {@link QueryPlan#execute()} is called outside this method. A flagged
	 * top-level query first compares its preferred plan with an independently planned key-free baseline under one
	 * frozen random state; the caller then executes the preferred plan with its formula memos reused.
	 *
	 * Phases 2 - 4 are normally performed for the preferred plan only; the debug branch performs them for every
	 * alternative, because the consistency verification needs fully built plans to execute and compare - see
	 * {@link #verifyConsistentResultsInAllPlans}. A top-level query with alternative-index verification and the
	 * prefetch preference also compares independent key-free plans before the preferred plan's final build
	 * whenever the forced plan has a prefetch order.
	 *
	 * A query the index selection proves to match nothing is answered by an empty plan, but its phases 1, 2 and 4
	 * are still planned over empty indexes and thrown away - see {@link #planOverEmptyIndexes}.
	 *
	 * The occurrence formulas, text matching and ranking outputs all use the main filter's enumeration and bindings,
	 * and so does a named-key explanation whose main filter contains text.
	 * Ranking also makes the binder track scorer identities and gives the sorter an ordering occurrence registry.
	 * A named-key explanation needs that capture only for root relevance orderings or numbered segments.
	 *
	 * With no output requested, occurrence collection performs no per-request allocation, enumeration, binding or
	 * retention of query-specific occurrence data. A constant number of null checks, field loads and the existing
	 * constructor delegation are allowed. The two shared marker stores are constant-time.
	 * A root {@link QueryPlanningContext} created without explicit demand combines the request's `textMatching`
	 * and `textRanking` telemetry parts with occurrence formulas for a subscribed text-match metric.
	 * With no requested output, it uses {@link TextMatchesOccurrenceDemand#NONE} and each {@link QueryPlan}
	 * stores {@link TextMatchesOccurrences#EMPTY} through either construction path.
	 *
	 * @param context planning context of the query, also the collector of the planning telemetry
	 * @return plan ready to be executed, possibly an empty one when the filter cannot match anything
	 */
	@Nonnull
	public static QueryPlan planQuery(@Nonnull QueryPlanningContext context) {
		final QueryPlan preferredPlan = planQueryInternal(context);
		if (context.isFormulaSharingVerificationRequired()) {
			verifyKeyFreeBaseline(context, preferredPlan);
		}
		return preferredPlan;
	}

	/**
	 * Builds the preferred plan after alternative-index verification and the requested prefetch comparison
	 * if the forced plan has a prefetch order. The route comparison is part of planning time.
	 * An empty-index result skips the comparisons here. The formula-sharing baseline is checked by the caller.
	 *
	 * @param context the request, pinned indexes and telemetry used to construct and select candidate plans
	 * @return the preferred executable plan, or an empty plan when index selection proves there are no matches
	 */
	@Nonnull
	private static QueryPlan planQueryInternal(@Nonnull QueryPlanningContext context) {
		// structural rules the constraints cannot check themselves - they are verified on the final tree here, so
		// that a stored query of the refused shape stays readable and a copied container cannot slip past them
		final EvitaRequest evitaRequest = context.getEvitaRequest();
		QueryUtils.assertNoNestedScopeContainers(evitaRequest.getQuery());
		// before scope lookup, which reads through forbidden containers and fails on duplicate selections
		QueryUtils.assertScopePlacementValid(evitaRequest.getQuery());
		QueryUtils.assertFilterScopesApplicable(evitaRequest.getQuery(), evitaRequest.getRequestedScopes());
		context.pushStep(QueryPhase.PLANNING);
		try {
			// the facet relation settings are checked before anything else - a default relation that cannot take
			// effect, and every declared facet group filter, which is planned here - so that a setting the engine
			// cannot honour fails the query regardless of which parts of the query ask about it, and of an empty
			// index short-cut
			context.assertDefaultFacetRelationsEffective();
			context.assertFacetGroupFiltersEvaluable();
			validateFulltextOrderings(context);

			// determine the indexes that should be used for filtering
			final IndexSelectionResult<?> indexSelectionResult = selectIndexes(context);
			final TextMatchesOccurrenceDemand demand = context.getTextMatchesOccurrenceDemand();
			final boolean rankingRequested = demand != TextMatchesOccurrenceDemand.NONE &&
				(demand.contains(Output.RANKING) ||
					(demand.contains(Output.EXPLAINED_ENTITIES) && hasNamedKeyOrdering(context.getOrderBy())));
			final boolean textOccurrencesRequested = rankingRequested || demand.contains(Output.OCCURRENCE_FORMULAS) ||
				demand.contains(Output.TEXT_MATCHING);
			final List<TextMatchesOccurrence> enumeratedOccurrences = demand != TextMatchesOccurrenceDemand.NONE &&
				(textOccurrencesRequested || demand.contains(Output.EXPLAINED_ENTITIES)) ?
				context.getTextMatchesOccurrenceEnumeration() : null;
			// A request only explaining keys needs a binder only when its filter contains text.
			final List<TextMatchesOccurrence> occurrences = enumeratedOccurrences != null &&
				(textOccurrencesRequested || !enumeratedOccurrences.isEmpty()) ? enumeratedOccurrences : null;

			// if we found empty target index, we may quickly return empty result - one key condition is not fulfilled
			// - but only after the query was checked exactly as it is where the entities exist
			if (indexSelectionResult.isEmpty()) {
				planOverEmptyIndexes(context, true);
				return QueryPlanBuilder.empty(
					context, occurrences == null ? TextMatchesOccurrences.EMPTY :
						TextMatchesOccurrences.forEmptyIndexSelection(occurrences)
				);
			}

			// create filtering formula and pick the formula with the least estimated costs
			// this should be pretty fast - no computation is done yet
			final List<QueryPlanBuilder> queryPlanBuilders = createFilterFormula(
				context, indexSelectionResult.targetIndexes(), context.getFilterBy(),
				occurrences, rankingRequested, false
			);

			// verify there is at least one plan
			Assert.isPremiseValid(!queryPlanBuilders.isEmpty(), "Unexpectedly no query plan was created!");

			// select preferred plan
			final QueryPlanBuilder preferredPlan = queryPlanBuilders.getFirst();

			// verify results in alternative indexes if the debug option is on
			final List<? extends TargetIndexes<?>> targetIndexes = indexSelectionResult.targetIndexes();
			if (context.isAlternativeIndexVerificationRequired()) {
				// create sorter and computers for all plans
				createSorter(context, targetIndexes, queryPlanBuilders, rankingRequested);
				createExtraResultProducers(context, queryPlanBuilders);
				createSlicer(context, queryPlanBuilders);
				// and verify consistent results
				verifyConsistentResultsInAllPlans(context, queryPlanBuilders, preferredPlan);
				if (context.isPrefetchRouteVerificationRequired()) {
					verifyPrefetchRoute(context);
				}
			} else {
				// create sorter and computers only for preferred plan
				final List<QueryPlanBuilder> preferredPlanBuilderCollection = Collections.singletonList(preferredPlan);
				createSorter(context, targetIndexes, preferredPlanBuilderCollection, rankingRequested);
				createSlicer(context, queryPlanBuilders);
				createExtraResultProducers(context, preferredPlanBuilderCollection);
			}

			// return the preferred plan
			return preferredPlan.build();

		} finally {
			context.popStep();
		}
	}

	/**
	 * Finds a root ordering that can capture a relevance score or segment outcome for an explained key.
	 * Reference and other nested orderings have their own ordering domain.
	 *
	 * @param orderBy root ordering, or null when the query uses default ordering
	 * @return true when the ordering can supply named-key ranking or segment evidence
	 */
	private static boolean hasNamedKeyOrdering(@Nullable OrderConstraint orderBy) {
		return orderBy != null && !QueryUtils.findConstraints(
			orderBy, constraint -> constraint instanceof RelevanceText || constraint instanceof Segments,
			constraint -> !(constraint instanceof OrderBy || constraint instanceof OrderInScope)
		).isEmpty();
	}

	/**
	 * Method evaluates the {@link QueryPlanningContext#getEvitaRequest()} and creates an "action plan" that allows
	 * to compute the limited result of a nested query.
	 *
	 * Planning passes through these phases:
	 *
	 * 1. filtering formula construction for all possible indexes
	 *    and selecting the formula / index combination with the lowest estimated cost
	 * 2. creating sorter that will take care of ordering and slicing the result page
	 * 3. prefetching the entity bodies if the filtering requires it, or it would produce results faster
	 *
	 * What it deliberately does **not** do - and what distinguishes it from {@link #planQuery(QueryPlanningContext)} -
	 * is extra result fabrication and slicing: a nested query contributes primary keys (and sometimes a sorter) to
	 * the enclosing query, and nobody ever asks it for a facet summary or a page.
	 *
	 * A nested query the index selection proves to match nothing is answered by an empty plan, but its filter and
	 * ordering are still planned over empty indexes and thrown away - see {@link #planOverEmptyIndexes}.
	 *
	 * The expensive work will be executed when {@link QueryPlan#execute()} is called outside this method.
	 *
	 * @param context                planning context of the nested query
	 * @param nestedQueryDescription description of the nested query for the telemetry step, resolved only when
	 *                               telemetry is actually collected
	 * @return plan ready to be executed, possibly an empty one when the filter cannot match anything
	 */
	@Nonnull
	public static QueryPlan planNestedQuery(
		@Nonnull QueryPlanningContext context,
		@Nonnull Supplier<String> nestedQueryDescription
	) {
		return planNestedQuery(context, nestedQueryDescription, false);
	}

	/**
	 * Plans a nested filter and optionally records its local preparations for the enclosing mapped scorer.
	 *
	 * @param context planning context of the nested query
	 * @param nestedQueryDescription description recorded by query telemetry
	 * @param rankTarget whether the enclosing filter requires provenance for this target's mapped scorers
	 * @return executable nested plan with its optimized filter
	 */
	@Nonnull
	public static QueryPlan planNestedQuery(
		@Nonnull QueryPlanningContext context,
		@Nonnull Supplier<String> nestedQueryDescription,
		boolean rankTarget
	) {
		context.pushStep(QueryPhase.PLANNING_NESTED_QUERY, nestedQueryDescription);
		try {
			validateFulltextOrderings(context);

			// determine the indexes that should be used for filtering
			final IndexSelectionResult<?> indexSelectionResult = selectIndexes(context);

			// if we found empty target index, we may quickly return empty result - one key condition is not fulfilled
			// - but only after the query was checked exactly as it is where the entities exist
			if (indexSelectionResult.isEmpty()) {
				planOverEmptyIndexes(context, false);
				return QueryPlanBuilder.empty(context, TextMatchesOccurrences.EMPTY);
			}

			// create filtering formula and pick the formula with the least estimated costs
			// this should be pretty fast - no computation is done yet
			final FilterBy filterBy = context.getFilterBy();
			final List<QueryPlanBuilder> queryPlanBuilders = createFilterFormula(
				context, indexSelectionResult.targetIndexes(), filterBy,
				rankTarget ? TextMatchesOccurrence.enumerate(filterBy) : null, rankTarget, false
			);

			// verify there is at least one plan
			Assert.isPremiseValid(!queryPlanBuilders.isEmpty(), "Unexpectedly, no query plan was created!");

			// select preferred plan builder
			final QueryPlanBuilder preferredPlan = queryPlanBuilders.getFirst();

			// verify results in alternative indexes - except in the diagnostic planning tree, whose nested queries only
			// feed the explanation of named entities and never the response, so the debug mode does not apply to them
			final List<? extends TargetIndexes<?>> targetIndexes = indexSelectionResult.targetIndexes();
			if (context.isAlternativeIndexVerificationRequired()) {
				// create sorters for all possible plans
				createSorter(context, targetIndexes, queryPlanBuilders, false);
				verifyConsistentResultsInAllPlans(context, queryPlanBuilders, preferredPlan);
			} else {
				// create sorter only for preferred plan
				createSorter(context, targetIndexes, Collections.singletonList(preferredPlan), false);
			}

			// return the preferred plan
			return preferredPlan.build();

		} finally {
			context.popStep();
		}
	}

	/**
	 * Binds the text occurrences of a nested filter whose formula an earlier visit planned and memoized without
	 * bindings. Translating the filter again serves every text preparation from the shared formula memo, so the
	 * bindings name the very scorers the memoized formula holds. Only index selection and the translation of one
	 * candidate are repeated, because the nested query has been planned once already: it gets no planning step of its
	 * own, its formula is not analysed for the cache, no plan is built and no index records a query. The exception is
	 * a having inside the filter whose target has a scope without an index - its constraint check runs again, as on
	 * every translation of that having.
	 *
	 * @param context planning context of the nested query, discarded afterwards
	 * @return bindings of the nested filter's text occurrences, empty when index selection finds the query empty
	 */
	@Nonnull
	public static TextMatchesOccurrences bindNestedQuery(@Nonnull QueryPlanningContext context) {
		final FilterBy filterBy = context.getFilterBy();
		Assert.isPremiseValid(filterBy != null, "A nested query always carries a filter!");
		final IndexSelectionVisitor indexSelectionVisitor = new IndexSelectionVisitor(context);
		indexSelectionVisitor.visit(filterBy);
		//noinspection rawtypes,unchecked
		final IndexSelectionResult<?> indexSelectionResult =
			new IndexSelectionResult<>((List) indexSelectionVisitor.getTargetIndexes());
		if (indexSelectionResult.isEmpty()) {
			// the planner answers such a query with an empty plan, whose formula holds no scorer to bind
			return TextMatchesOccurrences.EMPTY;
		}
		return bindFirstEligibleCandidate(context, indexSelectionResult.targetIndexes(), filterBy);
	}

	/**
	 * Translates the filter over the first candidate eligible for a plan of its own, collecting only its text
	 * bindings. Text preparations are memoized per global index and constraint whichever candidate translates them,
	 * so the first eligible candidate binds the same scorers as the cheapest one the planner preferred.
	 *
	 * @param <T> index type of the candidate sets
	 * @param context planning context of the nested query
	 * @param targetIndexes candidate index sets found by index selection
	 * @param filterBy nested filter to translate
	 * @return bindings of the filter's text occurrences
	 */
	@Nonnull
	private static <T extends Index<?>> TextMatchesOccurrences bindFirstEligibleCandidate(
		@Nonnull QueryPlanningContext context,
		@Nonnull List<TargetIndexes<T>> targetIndexes,
		@Nonnull FilterBy filterBy
	) {
		for (final TargetIndexes<T> targetIndex : targetIndexes) {
			if (targetIndex.isEligibleForSeparateQueryPlan()) {
				final FilterByVisitor filterByVisitor = new FilterByVisitor(
					context, targetIndexes, targetIndex,
					new TextMatchesOccurrenceBinder(filterBy, TextMatchesOccurrence.enumerate(filterBy))
				);
				filterByVisitor.visit(filterBy);
				return filterByVisitor.getTextMatchesOccurrences();
			}
		}
		throw new GenericEvitaInternalError("Unexpectedly, no index set can answer the nested query!");
	}

	/**
	 * Validates each relevance ordering's weights and scoring reachability against schemas before index selection
	 * and empty-index shortcuts. Search preparation always uses schema defaults; sorters carry their own weights.
	 *
	 * @param context planning context holding the original query and collection schema
	 * @throws EvitaInvalidUsageException when weights lack a collection or violate schema or scoring requirements
	 */
	private static void validateFulltextOrderings(@Nonnull QueryPlanningContext context) {
		final boolean weights = FulltextWeightResolver.hasWeights(context.getEvitaRequest().getQuery());
		if (weights && !context.isEntityTypeKnown()) {
			throw new EvitaInvalidUsageException(
				"Fulltext place weights require the queried entity collection to be specified!");
		}
		if (context.isEntityTypeKnown() && (weights || FulltextWeightResolver.hasRelevance(
			context.getEvitaRequest().getQuery()) || !QueryUtils.findFilters(
			context.getEvitaRequest().getQuery(), TextMatches.class).isEmpty())) {
			context.validateFulltextOrderings();
		}
	}

	/**
	 * Plans the ordering requested by an active reference fetch. Unlike
	 * {@link #planNestedQuery(QueryPlanningContext, Supplier)} it takes the execution that requested the fetch,
	 * because whether the fetch serves plan verification is decided by that execution: for a verification dry run
	 * the nested planning runs with live telemetry suspended, otherwise the two overloads are identical.
	 *
	 * @param context planning context targeting the referenced collection
	 * @param nestedQueryDescription description of the nested ordering
	 * @param execution execution that requested the fetch
	 * @return the nested query plan
	 */
	@Nonnull
	public static QueryPlan planNestedQuery(
		@Nonnull QueryPlanningContext context,
		@Nonnull Supplier<String> nestedQueryDescription,
		@Nonnull QueryExecutionContext execution
	) {
		if (execution.isDryRun()) {
			try (final QueryPlanningContext.VerificationScope ignored = context.suppressVerificationTelemetry()) {
				return planNestedQuery(context, nestedQueryDescription);
			}
		}
		return planNestedQuery(context, nestedQueryDescription);
	}

	/**
	 * Plans the query of an entity type over an empty global index of every requested scope and throws the plan away.
	 * It is called when the index selection proves that the query matches nothing - the entity type holds no entity of
	 * the requested scopes, or a constraint the selection resolves matches no entity - and the query is about to be
	 * answered by an empty plan without translating its constraints. The translation checks the constraints against
	 * the schema. A schema-invalid query fails with or without matching rows. When several constraints violate the
	 * schema, which refusal is reported first can vary. Over data, it depends on index selection and the counterpart
	 * rewrite's cost gate, both of which depend on the data.
	 *
	 * The check-only filter visitor starts with an empty global index per requested scope. Sorting and extra-result
	 * translation use the same visitor. A query without an entity type has no schema to check. The check reads no index
	 * holding data, because it runs for every query proven empty and must not cost what planning over the data costs -
	 * see {@link QueryPlanningContext#runInConstraintCheckMode(Runnable)}. A refusal that depends on the stored state
	 * of a target rather than on its schema - a stale partition row awaiting a reindex, a histogram group selector
	 * matching no group or several - is not raised here.
	 * The one exception is the group a histogram selector picks, which is read when its refusal of a missing group
	 * component has to name that group.
	 *
	 * The plan is thrown away, but the schema capabilities its translation requested stay accumulated in the context,
	 * and {@link QueryPlanBuilder#empty(QueryPlanningContext, TextMatchesOccurrences)} counts them. A valid query that
	 * matches nothing asks the schema for the same flags as one that matches something.
	 *
	 * @param context          planning context of the query
	 * @param withExtraResults true when the extra results of the query are planned as well - false for a nested query,
	 *                         which plans none
	 */
	private static void planOverEmptyIndexes(@Nonnull QueryPlanningContext context, boolean withExtraResults) {
		final String entityType = context.getEvitaRequest().getEntityType();
		if (entityType != null) {
			final List<TargetIndexes<GlobalEntityIndex>> targetIndexes = emptyTargetIndexes(context, entityType);
			context.runInConstraintCheckMode(() -> {
				final List<QueryPlanBuilder> builders = createFilterFormula(
					context, targetIndexes, context.getFilterBy(), null, false, true
				);
				createSorter(context, targetIndexes, builders, false);
				if (withExtraResults) {
					createExtraResultProducers(context, builders);
				}
			});
		}
	}

	/**
	 * Provides a global index stand-in for every scope searched by a filter or order check.
	 *
	 * @param context context supplying the searched scopes
	 * @param entityType collection whose constraints are checked
	 * @return a single candidate set containing the stand-ins
	 */
	@Nonnull
	private static List<TargetIndexes<GlobalEntityIndex>> emptyTargetIndexes(
		@Nonnull QueryPlanningContext context, @Nonnull String entityType
	) {
		final Set<Scope> requestedScopes = context.getScopes();
		final List<GlobalEntityIndex> emptyIndexes = Arrays.stream(Scope.values())
			.filter(requestedScopes::contains)
			.map(scope -> GlobalEntityIndex.createEmptyIndex(entityType, scope))
			.toList();
		return List.of(new TargetIndexes<>(CONSTRAINT_CHECK_INDEX_DESCRIPTION, GlobalEntityIndex.class, emptyIndexes));
	}

	/**
	 * Checks the schema prerequisites of nested index candidates in the order they are selected over data.
	 *
	 * @param context planning context targeting the nested collection
	 */
	public static void checkNestedQueryIndexSelection(@Nonnull QueryPlanningContext context) {
		context.runInConstraintCheckMode(() -> {
			context.getLocale();
			final FilterBy filterBy = context.getFilterBy();
			if (filterBy != null) {
				new IndexSelectionVisitor(context).visit(filterBy);
			}
		});
	}

	/**
	 * Method analyzes the input query and picks multiple {@link EntityIndex} sets that can be interchangeably used to
	 * construct response to the query. Currently, the logic is quite stupid - it searches the filter for all constraints
	 * within AND relation and when relation or hierarchy query is encountered, it adds specific
	 * {@link EntityIndexType#REFERENCED_ENTITY} that contains limited subset of the entities related to that
	 * placement/relation.
	 *
	 * @param queryContext planning context of the query whose `filterBy` is analyzed
	 * @return interchangeable index sets, each of which can answer the query on its own
	 */
	private static IndexSelectionResult<?> selectIndexes(@Nonnull QueryPlanningContext queryContext) {
		// Validate the level even when a key-only query needs no localized attribute or entity body.
		queryContext.getLocale();
		return selectIndexes(queryContext, queryContext.getFilterBy());
	}

	/**
	 * Variant of {@link #selectIndexes(QueryPlanningContext)} that runs index selection against a caller-supplied
	 * `FilterBy` instead of the outer query's. Used by {@link #planNestedFilteringFormula} when planning a rewritten
	 * filter for hierarchy statistics.
	 *
	 * A NULL `filterBy` is legal and yields whatever index the visitor offers by default (typically the global one),
	 * because a query without a filter still has to read entities from somewhere.
	 *
	 * @param queryContext planning context of the query
	 * @param filterBy     filter to analyze, NULL when the query has none
	 * @return interchangeable index sets, each of which can answer the filter on its own
	 */
	@Nonnull
	private static IndexSelectionResult<?> selectIndexes(
		@Nonnull QueryPlanningContext queryContext,
		@Nullable FilterBy filterBy
	) {
		queryContext.pushStep(QueryPhase.PLANNING_INDEX_USAGE);
		try {
			final IndexSelectionVisitor indexSelectionVisitor = new IndexSelectionVisitor(queryContext);
			ofNullable(filterBy).ifPresent(indexSelectionVisitor::visit);
			//noinspection rawtypes,unchecked
			return new IndexSelectionResult<>((List) indexSelectionVisitor.getTargetIndexes());
		} finally {
			queryContext.popStep();
		}
	}

	/**
	 * Translates the supplied filter over the candidate index sets. An extra-result computation can supply its
	 * own rewritten filter through {@link #planNestedFilteringFormula}.
	 *
	 * Two details of the result are relied upon by the callers:
	 *
	 * - the list is kept **sorted by estimated cost** as it is built (the cheapest candidate is always pushed to
	 *   the front), so `get(0)` is the preferred plan without a separate sorting pass
	 * - unless {@link QueryPlanningContext#isAlternativeIndexVerificationRequired()} holds, only that first element is
	 *   returned; the remaining candidates are constructed but thrown away, since building them is cheap and comparing
	 *   their costs is the only way to know which one wins
	 *
	 * Candidates that are not eligible for a separate query plan produce no builder at all - they are only
	 * recorded in telemetry, so that a reader can see the index was considered and why it lost.
	 *
	 * @param <T>                 the index implementation shared by the candidate index sets
	 * @param queryContext        planning context of the query
	 * @param targetIndexes       candidate index sets to build a formula for
	 * @param filterBy            filter to translate into a formula tree, NULL when the query has none
	 * @param constraintCheckOnly whether to translate constraints for a discarded plan without formula optimization,
	 *                            prefetch analysis or cache analysis - its builders carry no prefetch visitor and
	 *                            cannot be built into a plan
	 * @param occurrences filter enumeration when tracking is active, null for an inactive visitor
	 * @param rankScorers whether to tag the formula-tree scorers and record reference registrations
	 * @return plan builders ordered cheapest first - a single element unless a debug mode asked for all of them
	 */
	@Nonnull
	private static <T extends Index<?>> List<QueryPlanBuilder> createFilterFormula(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull List<TargetIndexes<T>> targetIndexes,
		@Nullable FilterBy filterBy,
		@Nullable List<TextMatchesOccurrence> occurrences,
		boolean rankScorers,
		boolean constraintCheckOnly
	) {
		final LinkedList<QueryPlanBuilder> result = new LinkedList<>();
		queryContext.pushStep(QueryPhase.PLANNING_FILTER);
		try {
			for (TargetIndexes<T> targetIndex : targetIndexes) {
				queryContext.pushStep(QueryPhase.PLANNING_FILTER_ALTERNATIVE);
				if (targetIndex.isEligibleForSeparateQueryPlan()) {
					Formula adeptFormula = null;
					try {
						final TextMatchesOccurrenceBinder occurrenceBinder;
						if (occurrences == null) {
							occurrenceBinder = null;
						} else if (rankScorers) {
							occurrenceBinder = new TextMatchesOccurrenceBinder(filterBy, occurrences, true);
						} else {
							occurrenceBinder = new TextMatchesOccurrenceBinder(filterBy, occurrences);
						}
						final FilterByVisitor filterByVisitor = constraintCheckOnly ?
							new FilterByVisitor(queryContext, targetIndexes, targetIndex, true) :
							new FilterByVisitor(queryContext, targetIndexes, targetIndex, occurrenceBinder);

						ofNullable(filterBy).ifPresent(filterByVisitor::visit);
						final PrefetchFormulaVisitor prefetchFormulaVisitor = constraintCheckOnly ?
							null : new PrefetchFormulaVisitor(queryContext, targetIndex);
						adeptFormula = constraintCheckOnly ?
							filterByVisitor.getFormula() :
							queryContext.analyse(
								filterByVisitor.getFormula(new FormulaOptimizer(), prefetchFormulaVisitor)
							);

						final QueryPlanBuilder queryPlanBuilder = new QueryPlanBuilder(
							queryContext, adeptFormula, filterByVisitor, targetIndex, prefetchFormulaVisitor
						);
						if (result.isEmpty() || adeptFormula.getEstimatedCost() < result.getFirst().getEstimatedCost()) {
							result.addFirst(queryPlanBuilder);
						} else {
							result.addLast(queryPlanBuilder);
						}
					} finally {
						// the supplier has to capture an effectively final reference; it is resolved only when
						// telemetry is on, and `toStringWithCosts` allocates two to three strings per candidate index
						final Formula builtFormula = adeptFormula;
						// the candidate's structure is recorded on its own step, which is the only node that can
						// carry it: every alternative but the winner is discarded immediately after this loop and
						// would otherwise leave nothing behind but a cost embedded in English. Rendering computes
						// nothing - at this point not even the eventual winner has run, so the whole plan reports
						// "not computed", and that is the honest answer rather than a gap to be filled in
						if (!constraintCheckOnly && builtFormula != null && queryContext.isTelemetryPlanCollected()) {
							final QueryTelemetry alternativeStep = queryContext.getCurrentStep();
							if (alternativeStep != null) {
								alternativeStep.recordPlan(FormulaPlanVisitor.toPlan(builtFormula));
							}
						}
						queryContext.popStep(
							constraintCheckOnly || builtFormula == null ?
								targetIndex::toString :
								() -> targetIndex.toStringWithCosts(builtFormula.getEstimatedCost())
						);
					}
				} else {
					queryContext.popStep(targetIndex::toString);
				}
			}

			return queryContext.isAlternativeIndexVerificationRequired() ?
				result : result.subList(0, 1);
		} finally {
			if (result.isEmpty()) {
				queryContext.popStep(() -> "No index selected!");
			} else if (constraintCheckOnly) {
				queryContext.popStep(() -> CONSTRAINT_CHECK_INDEX_DESCRIPTION);
			} else {
				queryContext.popStep(() -> "Selected index: " + result.getFirst().getDescriptionWithCosts());
			}
		}
	}

	/**
	 * Plans a caller-supplied `FilterBy` against the same engine that plans the outer query, picks the cheapest
	 * candidate by estimated cost, and returns the chosen formula wrapped in {@link DeferredFormula} carrying the
	 * `EXECUTION_FILTER_NESTED_QUERY` telemetry step.
	 *
	 * Used by {@link ExtraResultPlanningVisitor#getFilteringFormulaForStatisticsBase} when the
	 * {@link FormulaCloner}-based shortcut over the already-planned filter is unsafe and the rewritten `FilterBy`
	 * must be re-translated. Mirrors the outer-query pipeline (`IndexSelectionVisitor` + per-candidate
	 * `FilterByVisitor` with `FormulaOptimizer` + `PrefetchFormulaVisitor`) — same primitives, same cost estimation,
	 * so prefetch remains a viable planning alternative when the rewritten filter narrows down to a small set of
	 * entities even if the outer filter alone wouldn't have justified it.
	 *
	 * The cheapest candidate's `PrefetchFormulaVisitor` populates a per-candidate {@link PrefetchOrder}, but only
	 * the OUTER query plan can fire prefetch (it's a one-shot pre-execution step). The chosen formula is therefore
	 * fed to `outerPrefetchFormulaVisitor` (when supplied) so the outer plan can fold the nested filter's prefetch
	 * demand into its single prefetch decision. The nested plan goes through a fresh {@link FilterByVisitor} pass,
	 * so any `SelectionFormula` instances it produces are new and contribute their full demand to the outer
	 * prefetcher without double-counting.
	 *
	 * Returns {@link EmptyFormula#INSTANCE} when `IndexSelectionVisitor` finds no eligible candidate (vanishingly
	 * rare — the GLOBAL fallback is always offered when the schema has a global index).
	 *
	 * A schema-only pass translates the rewritten filter over empty indexes and discards its result.
	 *
	 * @param queryContext                planning context inherited from the outer query
	 * @param filterBy                    rewritten `FilterBy` to plan
	 * @param outerPrefetchFormulaVisitor the outer query's `PrefetchFormulaVisitor` to fold nested prefetch
	 *                                    demand into; NULL skips the merge
	 * @param stepDescriptionSupplier     description used in `PLANNING_FILTER_NESTED_QUERY` /
	 *                                    `EXECUTION_FILTER_NESTED_QUERY` telemetry
	 * @return the cheapest planned formula, or an empty formula for a schema-only check
	 */
	@Nonnull
	public static Formula planNestedFilteringFormula(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull FilterBy filterBy,
		@Nullable PrefetchFormulaVisitor outerPrefetchFormulaVisitor,
		@Nonnull Supplier<String> stepDescriptionSupplier
	) {
		queryContext.pushStep(QueryPhase.PLANNING_FILTER_NESTED_QUERY, stepDescriptionSupplier);
		try {
			if (queryContext.isConstraintCheckOnly()) {
				createFilterFormula(
					queryContext, emptyTargetIndexes(queryContext, queryContext.getSchema().getName()),
					filterBy, null, false, true
				);
				return EmptyFormula.INSTANCE;
			}
			final IndexSelectionResult<?> indexSelectionResult = selectIndexes(queryContext, filterBy);
			if (indexSelectionResult.isEmpty()) {
				return EmptyFormula.INSTANCE;
			}
			//noinspection rawtypes,unchecked
			final List<QueryPlanBuilder> builders = createFilterFormula(
				queryContext, (List) indexSelectionResult.targetIndexes(), filterBy, null, false, false
			);
			if (builders.isEmpty()) {
				return EmptyFormula.INSTANCE;
			}
			final Formula nestedFormula = builders.getFirst().getFilterFormula();

			// fold the nested filter's prefetch demand into the outer plan so prefetch can fire when the rewrite
			// narrows down to a small set of entities even if the outer filter alone wouldn't have triggered it
			if (outerPrefetchFormulaVisitor != null) {
				nestedFormula.accept(outerPrefetchFormulaVisitor);
			}

			// preserve telemetry continuity with the legacy nested-planning path
			return new DeferredFormula(
				new FormulaWrapper(
					nestedFormula,
					stepDescriptionSupplier
				)
			);
		} finally {
			queryContext.popStep();
		}
	}

	/**
	 * Method creates instance of {@link Sorter} that sorts result of the filtering formula according to input query,
	 * and slices appropriate part of the result to respect limit/offset requirements from the query. No sorting/slicing
	 * is done in this method, only the instance of {@link Sorter} capable of doing it is created and set on
	 * the passed builders.
	 *
	 * Sorters are built per plan, not once for the query: a sorter may exploit the very index the plan filters on
	 * (a pre-sorted attribute index, for instance), so the same `orderBy` yields different sorters for different
	 * candidate plans. A `PLANNING_SORT_ALTERNATIVE` telemetry step is opened per builder only when there is more
	 * than one - with a single builder it would just duplicate its parent.
	 *
	 * @param queryContext  planning context of the query
	 * @param targetIndexes candidate index sets the sorters may take advantage of
	 * @param builders      plans to be equipped with sorters, mutated in place
	 * @param rankingRequested whether each candidate should register relevance ordering occurrences
	 */
	private static void createSorter(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull List<? extends TargetIndexes<?>> targetIndexes,
		@Nonnull List<QueryPlanBuilder> builders,
		boolean rankingRequested
	) {
		queryContext.pushStep(QueryPhase.PLANNING_SORT);
		try {
			final boolean multipleAlternatives = builders.size() > 1;
			for (QueryPlanBuilder builder : builders) {
				if (multipleAlternatives) {
					queryContext.pushStep(QueryPhase.PLANNING_SORT_ALTERNATIVE, builder::getDescription);
				}
				try {
					final OrderingOccurrenceRegistry registry = rankingRequested ?
						new OrderingOccurrenceRegistry(queryContext.getOrderingOccurrenceEnumeration()) : null;
					final OrderByVisitor orderByVisitor = new OrderByVisitor(
						queryContext, targetIndexes,
						builder.getFilterByVisitor(),
						builder.getFilterFormula(), registry
					);
					ofNullable(queryContext.getOrderBy()).ifPresent(orderByVisitor::visit);
					builder.setSorters(
						translateAscendingKeySorter(queryContext, orderByVisitor.getSorters()), registry
					);
				} finally {
					if (multipleAlternatives) {
						queryContext.popStep();
					}
				}
			}
		} finally {
			queryContext.popStep();
		}
	}

	/**
	 * Configures a slicer for each QueryPlanBuilder if the result form of the EvitaRequest is a paginated list
	 * and any conditional gaps are specified. Slicer is used to accurately calculate the offset of the record on
	 * particular page and its size based on the gap rules definition.
	 *
	 * When neither condition holds the builders are left without a slicer, which means plain pagination - the gap
	 * rules are the only reason a slicer is needed at all.
	 *
	 * **Must be called before the plans are verified against each other.**
	 * Each candidate must have its final pagination configured before its response is compared.
	 *
	 * @param queryContext  The context of the current query, containing the EvitaRequest.
	 * @param builders      A list of QueryPlanBuilder instances to configure the slicer.
	 */
	private static void createSlicer(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull List<QueryPlanBuilder> builders
	) {
		final EvitaRequest evitaRequest = queryContext.getEvitaRequest();
		final ResultForm resultForm = evitaRequest.getResultForm();
		if (resultForm == ResultForm.PAGINATED_LIST) {
			final ConditionalGap[] conditionalGaps = evitaRequest.getConditionalGaps();
			if (!ArrayUtils.isEmpty(conditionalGaps)) {
				final ExpressionBasedSlicer slicer = new ExpressionBasedSlicer(conditionalGaps);
				for (QueryPlanBuilder builder : builders) {
					builder.setSlicer(slicer);
				}
			}
		}
	}

	/**
	 * Replaces the first {@link NoSorter} or {@link AscendingPrimaryKeySorter}, and only that one, with
	 * {@link TranslatedPrimaryKeySorter} in a query without a known entity type. The original primary keys are
	 * translated to IDs for the query, so the sorter must compare the original keys to preserve their order.
	 *
	 * @param queryContext query context
	 * @param sorters       identified sorters
	 * @return sorters in input or new implementation that ensures proper sorting by primary keys in ascending order
	 */
	@Nonnull
	private static List<Sorter> translateAscendingKeySorter(
		@Nonnull QueryPlanningContext queryContext, @Nonnull List<Sorter> sorters
	) {
		if (!queryContext.isEntityTypeKnown()) {
			int index = -1;
			for (int i = 0; i < sorters.size(); i++) {
				final Sorter sorter = sorters.get(i);
				if (sorter instanceof NoSorter || sorter instanceof AscendingPrimaryKeySorter) {
					index = i;
					break;
				}
			}
			if (index > -1) {
				final List<Sorter> result = new ArrayList<>(sorters);
				result.set(index, TranslatedPrimaryKeySorter.INSTANCE);
				return result;
			} else {
				return sorters;
			}
		} else {
			return sorters;
		}
	}

	/**
	 * Method creates list of {@link ExtraResultProducer} implementations that fabricate requested extra data structures
	 * that are somehow connected with the processed query taking existing formula and their memoized results into
	 * account (which is a great advantage comparing to computation in multiple requests as needed in other database
	 * solutions).
	 *
	 * The whole phase - telemetry step included - is skipped when the query carries no `require` container, since
	 * there is nothing to fabricate.
	 *
	 * @param queryContext planning context of the query
	 * @param builders     plans to be equipped with extra result producers, mutated in place
	 */
	private static void createExtraResultProducers(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull List<QueryPlanBuilder> builders
	) {
		if (queryContext.getRequire() != null) {
			queryContext.pushStep(QueryPhase.PLANNING_EXTRA_RESULT_FABRICATION);
			try {
				final boolean multipleAlternatives = builders.size() > 1;
				for (QueryPlanBuilder builder : builders) {
					if (multipleAlternatives) {
						queryContext.pushStep(
							QueryPhase.PLANNING_EXTRA_RESULT_FABRICATION_ALTERNATIVE,
							builder::getDescription
						);
					}
					try {
						final ExtraResultPlanningVisitor extraResultPlanner = new ExtraResultPlanningVisitor(
							queryContext,
							builder.getTargetIndexes(),
							builder.getFilterFormula(),
							builder.getFilterByVisitor(),
							builder.getPrefetchFormulaVisitor()
						);
						extraResultPlanner.visit(queryContext.getRequire());
						builder.setExtraResultProducers(extraResultPlanner.getExtraResultProducers());
					} finally {
						if (multipleAlternatives) {
							queryContext.popStep();
						}
					}
				}
			} finally {
				queryContext.popStep();
			}
		}
	}

	/**
	 * Compares the independently planned key-free baseline with the preferred plan under one frozen random state.
	 * Both execute here as dry runs inside planning, so the session's traffic recording sees only the caller's later
	 * real execution of the preferred plan. A dry run records no telemetry and no finished event, and the plans it
	 * builds record no index activity; the sibling also records no capabilities and starts no further verification.
	 * The finished event starts when the plan is built, so verification dry runs contribute to its execution interval.
	 *
	 * @param context the preferred plan's context from which an independent verification sibling is created
	 * @param preferredPlan the chosen plan executed and compared with the independently planned baseline
	 * @throws InconsistentResultsException when sharing or cache analysis changes the full response
	 */
	private static void verifyKeyFreeBaseline(
		@Nonnull QueryPlanningContext context,
		@Nonnull QueryPlan preferredPlan
	) {
		final byte[] frozenRandom = RandomUtils.getFrozenRandom();
		final QueryPlan baseline = planQuery(context.createVerificationSibling());
		final EvitaResponse<EntityClassifier> baselineResponse = baseline.execute(frozenRandom);
		final EvitaResponse<EntityClassifier> preferredResponse = preferredPlan.execute(frozenRandom);
		if (!QueryResponseComparator.matches(baselineResponse, preferredResponse)) {
			throw new InconsistentResultsException(
				"key-free baseline", baselineResponse, "preferred plan", preferredResponse
			);
		}
	}

	/**
	 * Compares responses from two key-free plans whose policies force and deny eligible optional prefetch.
	 * Plans the denied arm and executes both arms only when the forced plan has a prefetch order.
	 * Both plannings and executions use one frozen random state. A successful comparison annotates the caller's
	 * planning step with both plan labels and chosen indexes, the forced arm's body count before filtering,
	 * and the body-side filter observation when telemetry is collected.
	 *
	 * @param context outer planning context supplying the request, indexes and current telemetry step
	 * @throws InconsistentResultsException when the two routes produce different full responses
	 */
	private static void verifyPrefetchRoute(@Nonnull QueryPlanningContext context) {
		final byte[] frozenRandom = RandomUtils.getFrozenRandom();
		final QueryPlan prefetchPlan = planPrefetchVerificationSibling(
			context, PrefetchForcingPolicy.INSTANCE, frozenRandom
		);
		if (!prefetchPlan.hasPrefetchOrder()) {
			return;
		}
		final QueryPlan indexPlan = planPrefetchVerificationSibling(
			context, BitmapFavouringNoCachePolicy.INSTANCE, frozenRandom
		);
		final QueryTelemetry planningStep = context.getCurrentStep();
		final StringBuilder prefetchObservation = planningStep == null ? null : new StringBuilder(160);
		final Collection<SelectionFormula> selections = planningStep == null ? List.of() :
			FormulaFinder.find(prefetchPlan.getFilter(), SelectionFormula.class, LookUp.DEEP);
		final List<SelectionFormula> selectionsWithUnmemoizedDelegates = new ArrayList<>(selections.size());
		for (final SelectionFormula selection : selections) {
			if (selection.getDelegate().getMemoizedResult() == null) {
				selectionsWithUnmemoizedDelegates.add(selection);
			}
		}
		final EvitaResponse<EntityClassifier> prefetchResponse = prefetchPlan.execute(
			frozenRandom,
			prefetchObservation == null ? null : count -> prefetchObservation
				.append("Prefetched ").append(count).append(count == 1 ? " body" : " bodies")
				.append(" before filtering.")
		);
		if (prefetchObservation != null) {
			prefetchObservation.append(' ').append(
				describeBodySideFilterEvaluation(!selections.isEmpty(), selectionsWithUnmemoizedDelegates)
			);
		}
		final EvitaResponse<EntityClassifier> indexResponse = indexPlan.execute(frozenRandom);
		if (!QueryResponseComparator.matches(prefetchResponse, indexResponse)) {
			throw new InconsistentResultsException(
				prefetchPlan.describePrefetchPlan(false), prefetchResponse,
				indexPlan.describePrefetchPlan(true), indexResponse
			);
		}
		if (planningStep != null) {
			final String forcedDescription = prefetchPlan.describePrefetchPlan(false);
			final String deniedDescription = indexPlan.describePrefetchPlan(true);
			planningStep.annotate("Compared " + forcedDescription + " against " + deniedDescription +
				". " + prefetchObservation);
		}
	}

	/**
	 * Reads the selection results before the denied arm can compute any shared delegates.
	 * A delegate memo that predates forced execution gives no evidence about the branch the selection used.
	 *
	 * @param hasSelections whether the forced filter tree contains any selections
	 * @param selectionsWithUnmemoizedDelegates selections whose delegates had no memo before forced execution
	 * @return the observation to include in the planning step after a successful comparison
	 */
	@Nonnull
	private static String describeBodySideFilterEvaluation(
		boolean hasSelections,
		@Nonnull List<SelectionFormula> selectionsWithUnmemoizedDelegates
	) {
		if (hasSelections && selectionsWithUnmemoizedDelegates.isEmpty()) {
			return "Body-side filter evaluation not determinable.";
		}
		for (final SelectionFormula selection : selectionsWithUnmemoizedDelegates) {
			if (selection.getMemoizedResult() != null && selection.getDelegate().getMemoizedResult() == null) {
				return "Body-side filter evaluation observed.";
			}
		}
		return "No body-side filter evaluation observed.";
	}

	/**
	 * Plans one isolated prefetch verification arm under the seed that will also be used to execute it.
	 *
	 * @param context caller context supplying the request and pinned indexes
	 * @param policy prefetch policy to install in the independent sibling
	 * @param frozenRandom serialized random state shared by both arms of the verification
	 * @return the sibling's preferred plan
	 */
	@Nonnull
	private static QueryPlan planPrefetchVerificationSibling(
		@Nonnull QueryPlanningContext context,
		@Nonnull PlanningPolicy policy,
		@Nonnull byte[] frozenRandom
	) {
		final QueryPlanningContext sibling = context.createVerificationSibling(policy);
		final byte[] previousRandom = sibling.exchangeVerificationRandom(frozenRandom);
		try {
			return planQueryInternal(sibling);
		} finally {
			sibling.exchangeVerificationRandom(previousRandom);
		}
	}

	/**
	 * Executes each alternative index plan and compares its response with the preferred plan.
	 * All verification executions share a frozen random seed so randomized ordering remains comparable.
	 * The finished event starts at plan construction; its execution interval includes these dry runs.
	 *
	 * @param context planning context whose telemetry is suppressed for the comparison
	 * @param queryPlanBuilders the candidate plans to execute with the same frozen random state
	 * @param mainBuilder the preferred candidate whose response is the comparison baseline; its identical reference
	 *     is skipped in the alternatives
	 * @throws InconsistentResultsException when an alternative produces a different response
	 */
	static void verifyConsistentResultsInAllPlans(
		@Nonnull QueryPlanningContext context,
		@Nonnull List<QueryPlanBuilder> queryPlanBuilders,
		@Nonnull QueryPlanBuilder mainBuilder
	) {
		try (final QueryPlanningContext.VerificationScope ignored = context.suppressVerificationTelemetry()) {
			final byte[] frozenRandom = RandomUtils.getFrozenRandom();
			final EvitaResponse<EntityClassifier> mainResponse = mainBuilder.build().execute(frozenRandom);
			for (final QueryPlanBuilder alternativeBuilder : queryPlanBuilders) {
				if (alternativeBuilder != mainBuilder) {
					final EvitaResponse<EntityClassifier> alternativeResponse =
						alternativeBuilder.build().execute(frozenRandom);
					Assert.isPremiseValid(
						QueryResponseComparator.matches(mainResponse, alternativeResponse),
						() -> new InconsistentResultsException(
							mainBuilder, mainResponse, alternativeBuilder, alternativeResponse
						)
					);
					if (log.isDebugEnabled()) {
						log.debug(
							"Results consistent for: {} and {}",
							mainBuilder.getDescription(), alternativeBuilder.getDescription()
						);
					}
				}
			}
		}
	}

	/*
		THIS CLASS IS ONLY CONTEMPORARY FAKE CLASS - IT SHOULD NEVER BE USED FOR REAL COMPUTATION!!!
	 */

	/**
	 * This special case of {@link AbstractFormula} is used for negative constraints. These query results need to be
	 * compared against certain superset which is the output of the computation on the same level or in the case
	 * of the root query the entire superset of the index.
	 *
	 * A negation cannot be resolved where it is encountered, because at that moment the set it subtracts from is
	 * not known yet - it is whatever its siblings on the same container level end up producing. The translator
	 * therefore emits this placeholder and {@link #postProcess(Formula[], EnclosingContainerRelation)} replaces it
	 * with a real {@link NotFormula} once the whole level has been collected.
	 *
	 * **The placeholder must never survive into an executable plan.** Everything that would be needed to run it
	 * either throws or answers with a neutral zero - see the individual methods.
	 */
	public static class FutureNotFormula extends AbstractFormula {
		/**
		 * Message of the exception thrown from every operation that would only make sense on a real formula -
		 * reaching any of them means the placeholder was not post-processed away.
		 */
		private static final String ERROR_TEMPORARY = "FutureNotFormula is only temporary placeholder!";
		/**
		 * Stable discriminator of this formula class within its formula key - it is what keeps two structurally
		 * identical trees of different formula types from comparing equal.
		 */
		private static final long CLASS_ID = 497139306778809341L;
		/**
		 * This formula represents the real formula to compute the negated set.
		 *
		 * @return the retained formula computing the set to negate when the placeholder is resolved
		 */
		@IdentityExempt(IdentityExempt.Reason.DECOMPOSED)
		@Getter private final Formula innerFormula;

		/**
		 * Composes the final formula out of the formulas collected on the current container level, when there is
		 * **no** superset to subtract the negations from.
		 *
		 * Use this overload where the enclosing level is guaranteed to provide the superset later. If the level
		 * turns out to consist of negations only, the result is another {@link FutureNotFormula} that the enclosing
		 * container has to post-process in turn - see
		 * {@link #postProcess(Formula[], EnclosingContainerRelation, Supplier)} for the full transformation table.
		 *
		 * @param collectedFormulas formulas gathered on the current level, negations included
		 * @param relation          how the container joins its children (AND / OR)
		 * @return the composed formula, possibly still a {@link FutureNotFormula}
		 */
		public static Formula postProcess(@Nonnull Formula[] collectedFormulas, @Nonnull EnclosingContainerRelation relation) {
			return postProcess(collectedFormulas, relation, null);
		}

		/**
		 * This method is used to compose the final formula that takes collection of formulas on the current level
		 * of the query and wraps them to the final "not" formula. This is where every {@link FutureNotFormula}
		 * placeholder produced on the level is resolved into a real {@link NotFormula}.
		 *
		 * Method produces these results from these example formulas (in case aggregator function produces `and`):
		 *
		 * - `[ANY, ANY]` -> `and(ANY, ANY)`
		 * - `[ANY, FUTURE_NOT]` -> `not(FUTURE_NOT, ANY)`
		 * - `[ANY, ANY, FUTURE_NOT, FUTURE_NOT]` ->
		 *   `not(or(FUTURE_NOT, FUTURE_NOT), and(ANY, ANY))`
		 * - `[FUTURE_NOT]` -> `not(FUTURE_NOT, superSetFormula)`, or a new placeholder when no superset
		 *   was supplied
		 * - `[FUTURE_NOT, FUTURE_NOT]` -> `not(or(FUTURE_NOT, FUTURE_NOT), superSetFormula)`, or a new
		 *   placeholder when no superset was supplied
		 *
		 * Two aggregators are in play, and mixing them up is the easy mistake here: the positive formulas are
		 * joined by the container's own relation, while the negative ones are joined by its **opposite**, because
		 * `NOT A AND NOT B` is `NOT(A OR B)`. For a disjunctive container the result additionally has to stay
		 * a placeholder: `P OR NOT N` cannot be expressed as a subtraction from `P`, so it is rewritten as
		 * `NOT(N \ P)` and handed one level up for the superset to be applied.
		 *
		 * @param collectedFormulas       formulas gathered on the current level, negations included
		 * @param relation                how the container joins its children (AND / OR)
		 * @param superSetFormulaSupplier supplier of the set the negations subtract from - typically the whole
		 *                                index. NULL means "not known at this level", which forces the result to
		 *                                remain a {@link FutureNotFormula}. It is a supplier because obtaining
		 *                                the superset is not free and most levels never need it
		 * @return the composed formula; {@link EmptyFormula#INSTANCE} when there was nothing to compose
		 */
		public static Formula postProcess(
			@Nonnull Formula[] collectedFormulas,
			@Nonnull EnclosingContainerRelation relation,
			@Nullable Supplier<Formula> superSetFormulaSupplier
		) {
			if (collectedFormulas.length == 0 || (collectedFormulas.length == 1 && collectedFormulas[0] instanceof EmptyFormula)) {
				return EmptyFormula.INSTANCE;
			}

			/* define aggregators */
			final Function<Formula[], Formula> aggregator = switch (relation) {
				case DISJUNCTION -> FormulaFactory::or;
				case CONJUNCTION -> FormulaFactory::and;
			};
			final Function<Formula[], Formula> oppositeAggregator = switch (relation) {
				case DISJUNCTION -> FormulaFactory::and; // Use AND inside NOT for OR container
				case CONJUNCTION -> FormulaFactory::or;  // Use OR inside NOT for AND container
			};

			/* collect all negative formulas */
			final Formula[] notFormulas = Arrays.stream(collectedFormulas)
				.filter(FutureNotFormula.class::isInstance)
				.map(FutureNotFormula.class::cast)
				.map(FutureNotFormula::getInnerFormula)
				.toArray(Formula[]::new);

			/* CASE 1: Only Positive Formulas exist */
			if (notFormulas.length == 0) {
				return aggregator.apply(collectedFormulas);
			}

			/* Prepare the combined negative term (N) */
			/* we need to always use oppositeAggregator for inner negative terms */
			/* e.g., NOT A AND NOT B -> NOT(A OR B) */
			Formula combinedNegatives = notFormulas.length == 1
				? notFormulas[0]
				: oppositeAggregator.apply(notFormulas);

			/* collect all positive formulas */
			final Formula[] otherFormulas = Arrays.stream(collectedFormulas)
				.filter(it -> !(it instanceof FutureNotFormula))
				.toArray(Formula[]::new);

			/* CASE 2: Only Negative Formulas exist */
			if (ArrayUtils.isEmpty(otherFormulas)) {
				if (superSetFormulaSupplier != null) {
					/* If we have a superset (Universe), we subtract negatives from it */
					/* Logic: Universe \ N */
					return new NotFormula(combinedNegatives, superSetFormulaSupplier.get());
				} else {
					/* Just wrap in NOT */
					/* Logic: NOT(N) */
					return new FutureNotFormula(combinedNegatives);
				}
			}
			/* CASE 3: Mixed Positive (P) and Negative (N) Formulas */
			else {
				Formula combinedPositives = otherFormulas.length == 1
					? otherFormulas[0]
					: aggregator.apply(otherFormulas);

				return switch (relation) {
					/* Logic: P AND NOT N  =>  P \ N */ /* Standard Set Difference */
					case CONJUNCTION -> new NotFormula(
						combinedNegatives, // Excluded
						combinedPositives  // Included
					);
					/* Logic: P OR NOT N */
					/* Transformation: NOT( N \ P ) */
					/* We swap arguments and negate the result */
					case DISJUNCTION -> new FutureNotFormula(
						new NotFormula(
							combinedPositives, // Excluded (Subtract P from N)
							combinedNegatives  // Included (Start with N)
						)
					);
				};
			}
		}

		/**
		 * Wraps the formula computing the set that is to be **subtracted**, not the result itself.
		 *
		 * @param innerFormula formula computing the set to be negated
		 */
		public FutureNotFormula(@Nonnull Formula innerFormula) {
			this.innerFormula = innerFormula;
			this.initFields();
		}

		/**
		 * Not supported - cloning implies the placeholder is being treated as part of an executable tree, which is
		 * precisely the situation post-processing exists to prevent.
		 *
		 * @throws UnsupportedOperationException always
		 */
		@Nonnull
		@Override
		public Formula getCloneWithInnerFormulas(@Nonnull Formula... innerFormulas) {
			throw new UnsupportedOperationException(ERROR_TEMPORARY);
		}

		/**
		 * Always zero - the placeholder never contributes to a cost estimate, because it is always replaced before
		 * candidate plans are compared. Reporting the inner formula's cardinality would be worse than useless: it
		 * describes the set being *removed*, not the one produced.
		 */
		@Override
		public int getEstimatedCardinality() {
			return 0;
		}

		/**
		 * Always zero - the placeholder performs no computation of its own, the {@link NotFormula} that replaces
		 * it carries the real cost.
		 */
		@Override
		public long getOperationCost() {
			return 0L;
		}

		/**
		 * @return the constant discriminating this formula type in its formula key
		 */
		@Override
		protected long getClassId() {
			return CLASS_ID;
		}

		/**
		 * Not supported - a placeholder reaching computation means post-processing failed to replace it, and
		 * a negation without its superset has no defined result. Failing loudly beats returning an arbitrary set.
		 *
		 * @throws UnsupportedOperationException always
		 */
		@Nonnull
		@Override
		protected Bitmap computeInternal() {
			throw new UnsupportedOperationException(ERROR_TEMPORARY);
		}

		/** Returns detached inputs without computing the bitmap. */
		@Nonnull
		@Override
		protected IdentityRecord identity() {
			return new Identity(this.innerFormula.getKey());
		}

		/**
		 * Detached computation inputs.
		 *
		 * @param innerFormula key of the formula whose result is negated once the superset is known
		 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
		 */
		public record Identity(@Nonnull FormulaKey innerFormula) implements IdentityRecord {
			/** Returns the declaring holder identifier. */
			@Override
			public long classId() {
				return CLASS_ID;
			}

			/** Includes every input in declaration order. */
			@Override
			public void describeTo(@Nonnull KeyAccumulator accumulator) {
				accumulator.add(this.innerFormula);
			}
		}

	}

	/**
	 * Enumeration representing the logical relationship between enclosing containers used in query planning.
	 * This enum is used in {@link QueryPlanner} to specify how different query components are logically combined.
	 */
	public enum EnclosingContainerRelation {
		/**
		 * Logical OR relation.
		 */
		DISJUNCTION,
		/**
		 * Logical AND relation.
		 */
		CONJUNCTION
	}

}
