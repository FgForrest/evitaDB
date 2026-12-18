/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026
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

import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.filter.And;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.FilterInScope;
import io.evitadb.api.query.filter.Not;
import io.evitadb.api.query.filter.Or;
import io.evitadb.api.query.filter.UserFilter;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExcludingConstraint;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExplainedEntity;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.LastOnPage;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenBy;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.OrderingRank;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextScore;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSource;
import io.evitadb.core.query.QueryPlanner.FutureNotFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.NotFormula;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FilterConstraintPath;
import io.evitadb.core.query.filter.translator.behavioral.FilterInScopeTranslator.InScopeFormulaPostProcessor;
import io.evitadb.core.query.filter.translator.fulltext.EntityTextFactory;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.core.query.sort.fulltext.NamedKeyRanking;
import io.evitadb.core.query.sort.fulltext.NamedKeySegmentOutcome;
import io.evitadb.core.query.sort.fulltext.OrderingInvocation;
import io.evitadb.core.query.sort.fulltext.RankingCollector;
import io.evitadb.dataType.Scope;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Plans and evaluates the filter over the full collection to explain named entities after execution. */
final class EntityExplanationFactory {

	/** Utility class with no instances. */
	private EntityExplanationFactory() {
	}

	/**
	 * Evaluates the diagnostic root and its captured nodes once, then checks each named key against their bitmaps.
	 *
	 * @param queryContext context of the executed query
	 * @param rootExecutionContext root execution reading stored text after the IO snapshot
	 * @param textMatchesOccurrences text searches and bindings from the executed plan
	 * @param executedResult membership reported by the executed filter
	 * @param page primary keys in the sorted page that was returned
	 * @param pageOffset zero-based offset of the returned page in the entire result
	 * @param primaryKeys sorted, distinct primary keys to explain
	 * @param rankingCollector ordering and segment evidence from execution, null when no capture was needed
	 * @param orderingCount number of planned relevance orderings
	 * @param segmentCount number of planned numbered segments
	 * @return complete explanations to attach to the telemetry root
	 */
	@Nonnull
	static EntityExplanation create(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull QueryExecutionContext rootExecutionContext,
		@Nonnull TextMatchesOccurrences textMatchesOccurrences,
		@Nonnull Bitmap executedResult,
		@Nonnull int[] page,
		int pageOffset,
		@Nonnull int[] primaryKeys,
		@Nullable RankingCollector rankingCollector,
		int orderingCount,
		int segmentCount
	) {
		Assert.isPremiseValid(primaryKeys.length > 0, "Explained entities require at least one primary key.");
		Assert.isPremiseValid(queryContext.isEntityTypeKnown(), "Explaining primary keys requires a collection.");
		Assert.isPremiseValid(
			rankingCollector != null || (orderingCount == 0 && segmentCount == 0),
			() -> "Explaining keys " + Arrays.toString(primaryKeys) + " requires capture for the " + orderingCount +
				" planned relevance orderings and " + segmentCount + " planned segments."
		);
		final QueryPlanningContext diagnosticContext = queryContext.createEntityDiagnosticContext();
		final Set<Scope> queriedScopes = diagnosticContext.getScopes();
		final Locale locale = diagnosticContext.getLocale();
		final List<GlobalEntityIndex> queriedIndexes = new ArrayList<>(queriedScopes.size());
		final Map<Scope, Bitmap> keysByScope = new EnumMap<>(Scope.class);
		final Map<Scope, Bitmap> localeKeysByScope = new EnumMap<>(Scope.class);
		for (final Scope scope : Scope.values()) {
			final GlobalEntityIndex index = diagnosticContext.getGlobalEntityIndexIfExists(scope).orElse(null);
			if (index != null) {
				keysByScope.put(scope, index.getAllPrimaryKeys());
				if (queriedScopes.contains(scope)) {
					queriedIndexes.add(index);
					if (locale != null) {
						localeKeysByScope.put(scope, index.getRecordsWithLanguageFormula(locale).compute());
					}
				}
			}
		}

		final FilterBy filterBy = diagnosticContext.getFilterBy();
		final CapturedFilterNode capturedRoot;
		final Bitmap diagnosticResult;
		final Map<Formula, Bitmap> membership = new IdentityHashMap<>();
		if (queriedIndexes.isEmpty()) {
			capturedRoot = null;
			diagnosticResult = EmptyBitmap.INSTANCE;
		} else {
			final TargetIndexes<GlobalEntityIndex> candidate =
				new TargetIndexes<>("Global indexes", GlobalEntityIndex.class, queriedIndexes);
			final Deque<CapturedFilterNode> translated = new ArrayDeque<>();
			final FilterByVisitor visitor = FilterByVisitor.createWithFormulaCapture(
				diagnosticContext, candidate,
				(path, constraint, formula) -> capture(translated, path, constraint, formula)
			);
			if (filterBy != null) {
				visitor.visit(filterBy);
			}
			capturedRoot = translated.poll();
			final Formula diagnosticFilter = visitor.getFormula();
			try (final QueryExecutionContext executionContext = diagnosticContext.createExecutionContext(false, null)) {
				diagnosticResult = compute(diagnosticFilter, executionContext);
				if (capturedRoot != null) {
					for (final CapturedFilterNode child : capturedRoot.children()) {
						evaluate(child, visitor, queriedScopes, executionContext, membership);
					}
				}
			}
		}
		final int[] pagePositions = pagePositions(primaryKeys, page, pageOffset);

		final List<ExplainedEntity> entities = new ArrayList<>(primaryKeys.length);
		for (int i = 0; i < primaryKeys.length; i++) {
			final int key = primaryKeys[i];
			final Scope scope = findScope(key, keysByScope);
			if (scope == null) {
				entities.add(withoutFilterOrSortDetails(key, EntityState.PRIMARY_KEY_ABSENT, null, List.of()));
				continue;
			} else if (!queriedScopes.contains(scope)) {
				entities.add(withoutFilterOrSortDetails(key, EntityState.NOT_IN_SCOPE, scope, List.of()));
				continue;
			} else if (locale != null && !executedResult.contains(key) && !diagnosticResult.contains(key) &&
				!localeKeysByScope.get(scope).contains(key)) {
				// only a key neither filter matched is blamed on the locale - the request locale may come from
				// under `or`, `not` or another scope's container, none of which requires the key to have it
				entities.add(withoutFilterOrSortDetails(key, EntityState.NO_VALUES_IN_LOCALE, scope, List.of()));
				continue;
			}
			final List<TextSource> textSources = EntityTextFactory.explain(
				textMatchesOccurrences, queryContext, rootExecutionContext, key, scope,
				locale == null || localeKeysByScope.get(scope).contains(key)
			);
			if (diagnosticResult.contains(key) != executedResult.contains(key)) {
				entities.add(withoutFilterOrSortDetails(key, EntityState.FILTER_RESULT_MISMATCH, scope, textSources));
			} else if (!diagnosticResult.contains(key)) {
				Assert.isPremiseValid(
					capturedRoot != null && filterBy != null, "A filter exclusion requires a filter."
				);
				final List<ExcludingConstraint> exclusions = new ArrayList<>();
				for (final CapturedFilterNode child : capturedRoot.children()) {
					collectExclusions(child, key, filterBy, membership, exclusions);
				}
				entities.add(new ExplainedEntity(
					key, EntityState.EXCLUDED_BY_FILTER, scope, null, exclusions, null, List.of(), List.of(),
					textSources
				));
			} else if (pagePositions[i] != 0) {
				entities.add(new ExplainedEntity(
					key, EntityState.ON_PAGE, scope, pagePositions[i], List.of(), null, List.of(), List.of(),
					textSources
				));
			} else {
				entities.add(explainOffPageKey(
					key, scope, page, pageOffset, rankingCollector, segmentCount, textSources
				));
			}
		}
		return new EntityExplanation(entities);
	}

	/**
	 * Explains a matched key outside the page using retained sort and text evidence.
	 *
	 * @param key matched key outside the page
	 * @param scope scope whose global index holds the key
	 * @param page primary keys in the sorted page that was returned
	 * @param pageOffset zero-based offset of the returned page in the entire result
	 * @param rankingCollector evidence from the sort, null when the plan needed no capture
	 * @param segmentCount number of planned numbered segments
	 * @param textSources evidence from the executed text searches
	 * @return the off-page record with evidence from orderings, preceding segments and text searches
	 */
	@Nonnull
	private static ExplainedEntity explainOffPageKey(
		int key, @Nonnull Scope scope, @Nonnull int[] page, int pageOffset,
		@Nullable RankingCollector rankingCollector, int segmentCount, @Nonnull List<TextSource> textSources
	) {
		if (rankingCollector == null) {
			return withoutFilterOrSortDetails(key, EntityState.IN_RESULT_OFF_PAGE, scope, textSources);
		}
		final List<NamedKeyRanking> rankings = rankingCollector.getNamedKeyRankings(key);
		final List<NamedKeySegmentOutcome> outcomes = rankingCollector.getNamedKeySegmentOutcomes(key);
		if (rankings.isEmpty() && outcomes.isEmpty()) {
			return withoutFilterOrSortDetails(key, EntityState.IN_RESULT_OFF_PAGE, scope, textSources);
		}
		final List<OrderingRank> orderings = new ArrayList<>(rankings.size());
		for (final NamedKeyRanking ranking : rankings) {
			orderings.add(mapNamedOrdering(ranking, page, pageOffset));
		}
		final List<NotTakenBy> notTakenBy = new ArrayList<>(segmentCount);
		// Walk the plan ordinals alongside the ordered outcomes, which contain only segments that ran.
		for (int segment = 0, next = 0; segment < segmentCount; segment++) {
			final NamedKeySegmentOutcome outcome = next < outcomes.size() && outcomes.get(next).segment() == segment ?
				outcomes.get(next++) : null;
			if (outcome != null && outcome.taken()) {
				Assert.isPremiseValid(
					next == segment + 1,
					() -> "Key #" + outcome.primaryKey() + " lacks an outcome before taking segment " +
						outcome.segment() + "."
				);
				return new ExplainedEntity(
					key, EntityState.IN_RESULT_OFF_PAGE, scope, null, List.of(), segment, notTakenBy, orderings,
					textSources
				);
			}
			notTakenBy.add(new NotTakenBy(
				segment, readNotTakenReason(outcome), outcome == null ? null : outcome.sortable()
			));
		}
		return new ExplainedEntity(
			key, EntityState.IN_RESULT_OFF_PAGE, scope, null, List.of(), null, notTakenBy, orderings, textSources
		);
	}

	/**
	 * Selects the first reason supported by a segment's execution.
	 *
	 * @param outcome evidence from a segment that did not take the key, null for a segment that never ran
	 * @return the reason the segment did not take the key
	 */
	@Nonnull
	private static NotTakenReason readNotTakenReason(@Nullable NamedKeySegmentOutcome outcome) {
		if (outcome == null) {
			return NotTakenReason.NOT_ASSESSED;
		}
		if (!outcome.inInput()) {
			return NotTakenReason.NOT_RECEIVED;
		}
		if (Boolean.FALSE.equals(outcome.passedFilter())) {
			return NotTakenReason.FILTER;
		}
		if (Boolean.FALSE.equals(outcome.sortable())) {
			return NotTakenReason.NOT_SORTABLE;
		}
		return outcome.limitReached() ? NotTakenReason.LIMIT : NotTakenReason.NOT_ASSESSED;
	}

	/**
	 * Converts an ordering's named-key evidence and checks that any assigned position precedes the page.
	 *
	 * @param ranking evidence of one planned ordering for the off-page key
	 * @param page primary keys in the sorted page that was returned
	 * @param pageOffset zero-based offset of the returned page in the entire result
	 * @return the public ordering row with its score and page comparison when available
	 */
	@Nonnull
	private static OrderingRank mapNamedOrdering(
		@Nonnull NamedKeyRanking ranking, @Nonnull int[] page, int pageOffset
	) {
		final Integer rank = ranking.localRank();
		Assert.isPremiseValid(
			(rank != null) == (ranking.composite() != 0),
			() -> "Key #" + ranking.primaryKey() + " in ordering " + ranking.ordering() +
				" must have a rank exactly when it has a nonzero composite."
		);
		final Integer position = ranking.position();
		Assert.isPremiseValid(
			position == null || position <= pageOffset,
			() -> "Off-page key #" + ranking.primaryKey() + " in ordering " + ranking.ordering() +
				" was placed at position " + position + " after the page offset " + pageOffset + "."
		);
		return new OrderingRank(
			ranking.ordering(), ranking.segment(), ranking.status(), ranking.inInput(), ranking.candidate(),
			ranking.handedOn(), rank, position, rank == null ? null : decodeNamedTextScore(ranking.composite()),
			ranking.takenBy(), rank != null && position == null ? findLastOnPage(ranking, page, pageOffset) : null
		);
	}

	/**
	 * Finds the last entity this invocation wrote and checks its placement against the actual page.
	 *
	 * @param ranking named evidence from an invocation that ranked the key beyond its window
	 * @param page primary keys in the sorted page that was returned
	 * @param pageOffset zero-based offset of the returned page in the entire result
	 * @return the invocation's last on-page entity, null if it wrote no entity
	 */
	@Nullable
	private static LastOnPage findLastOnPage(@Nonnull NamedKeyRanking ranking, @Nonnull int[] page, int pageOffset) {
		final Integer lastRank = ranking.lastWrittenRank();
		if (lastRank == null) {
			return null;
		}
		final OrderingInvocation invocation = ranking.invocation();
		final int key = invocation.keys()[lastRank - 1];
		final int position = invocation.incomingSkipped() + invocation.incomingPeak() + lastRank;
		final int pageIndex = position - pageOffset - 1;
		Assert.isPremiseValid(
			position > pageOffset && pageIndex < page.length && page[pageIndex] == key,
			() -> "Key #" + ranking.primaryKey() + " in ordering " + ranking.ordering() +
				" compares with key #" + key + " at position " + position + ", which does not match the returned page."
		);
		return new LastOnPage(key, lastRank, position, decodeNamedTextScore(invocation.composites()[lastRank - 1]));
	}

	/**
	 * Reads the quality and strength lanes stored by the scorer.
	 *
	 * @param composite nonzero combined score of a ranked key
	 * @return exact quality and strength, with strength converted from fixed-point units to points
	 */
	@Nonnull
	private static TextScore decodeNamedTextScore(long composite) {
		return new TextScore(
			FulltextScoringPolicy.decodeMatchedUnits(composite),
			FulltextScoringPolicy.decodeTypoPenalty(composite),
			FulltextScoringPolicy.decodeExactnessPenalty(composite),
			BigDecimal.valueOf(FulltextScoringPolicy.strength(composite))
				.divide(BigDecimal.valueOf(FulltextScoringPolicy.STRENGTH_SCALE))
		);
	}

	/**
	 * Attaches previously translated children to their parent. Translation completes each child before its parent.
	 *
	 * @param translated completed subtrees from the unfinished traversal, latest first
	 * @param path child slots from the filter root
	 * @param constraint constraint that produced the formula
	 * @param formula translated formula before post-processing
	 */
	private static void capture(
		@Nonnull Deque<CapturedFilterNode> translated,
		@Nonnull int[] path,
		@Nonnull FilterConstraint constraint,
		@Nonnull Formula formula
	) {
		final List<CapturedFilterNode> children = new ArrayList<>();
		boolean scopeRestricted = constraint instanceof FilterInScope;
		while (!translated.isEmpty() && translated.peek().path().length > path.length) {
			final CapturedFilterNode child = translated.pop();
			children.add(child);
			scopeRestricted |= child.scopeRestricted();
		}
		translated.push(new CapturedFilterNode(path, constraint, formula, children.reversed(), scopeRestricted));
	}

	/**
	 * Computes one captured formula and all of its captured children, including branches skipped by the root.
	 *
	 * @param node captured subtree to compute
	 * @param visitor provider of the global superset and per-scope supersets
	 * @param scopes scopes searched by the diagnostic filter
	 * @param executionContext index-only context for evaluation
	 * @param membership bitmaps already computed by formula identity
	 */
	private static void evaluate(
		@Nonnull CapturedFilterNode node,
		@Nonnull FilterByVisitor visitor,
		@Nonnull Set<Scope> scopes,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull Map<Formula, Bitmap> membership
	) {
		for (final CapturedFilterNode child : node.children()) {
			evaluate(child, visitor, scopes, executionContext, membership);
		}
		membership.computeIfAbsent(node.formula(), formula -> {
			final Formula executable = formula instanceof FutureNotFormula negation ?
				new NotFormula(negation.getInnerFormula(), visitor.getSuperSetFormula()) : formula;
			if (node.scopeRestricted()) {
				final InScopeFormulaPostProcessor scopeProcessor =
					new InScopeFormulaPostProcessor(scopes, visitor::getSuperSetFormula);
				scopeProcessor.visit(executable);
				return compute(scopeProcessor.getPostProcessedFormula(), executionContext);
			}
			return compute(executable, executionContext);
		});
	}

	/**
	 * Reads an already evaluated formula or initializes it for diagnostic evaluation.
	 *
	 * @param formula executable index formula
	 * @param executionContext index-only context for the computation
	 * @return owner primary keys produced by the formula
	 */
	@Nonnull
	private static Bitmap compute(@Nonnull Formula formula, @Nonnull QueryExecutionContext executionContext) {
		final Bitmap memoized = formula.getMemoizedResult();
		if (memoized != null) {
			return memoized;
		}
		formula.initialize(executionContext);
		return formula.compute();
	}

	/**
	 * Finds the scope whose global index holds the key.
	 *
	 * @param primaryKey key to locate
	 * @param keysByScope complete key bitmap of each existing scope
	 * @return scope holding the key, or null when the entity is absent
	 */
	@Nullable
	private static Scope findScope(int primaryKey, @Nonnull Map<Scope, Bitmap> keysByScope) {
		for (final Map.Entry<Scope, Bitmap> entry : keysByScope.entrySet()) {
			if (entry.getValue().contains(primaryKey)) {
				return entry.getKey();
			}
		}
		return null;
	}

	/**
	 * Maps each explained key to its position in the entire result when the returned page holds it.
	 *
	 * @param primaryKeys sorted, distinct primary keys to explain
	 * @param page primary keys in the sorted page that was returned
	 * @param pageOffset zero-based offset of the returned page in the entire result
	 * @return one-based positions aligned with `primaryKeys`, zero for a key outside the returned page
	 */
	@Nonnull
	private static int[] pagePositions(@Nonnull int[] primaryKeys, @Nonnull int[] page, int pageOffset) {
		final int[] pagePositions = new int[primaryKeys.length];
		for (int i = 0; i < page.length; i++) {
			final int keyIndex = Arrays.binarySearch(primaryKeys, page[i]);
			if (keyIndex >= 0) {
				pagePositions[keyIndex] = pageOffset + i + 1;
			}
		}
		return pagePositions;
	}

	/**
	 * Creates the explanation of a state that carries neither a position nor excluding constraints.
	 *
	 * @param key primary key being explained
	 * @param state outcome of the diagnostic checks
	 * @param scope scope whose global index holds the key, null when the entity is absent
	 * @param textSources evidence from the executed text searches when the key was evaluated
	 * @return explanation without position, exclusions or sort evidence
	 */
	@Nonnull
	private static ExplainedEntity withoutFilterOrSortDetails(
		int key, @Nonnull EntityState state, @Nullable Scope scope, @Nonnull List<TextSource> textSources
	) {
		return new ExplainedEntity(key, state, scope, null, List.of(), null, List.of(), List.of(), textSources);
	}

	/**
	 * Walks failed Boolean branches in filter order. A failing negation names its matching argument as a unit.
	 *
	 * @param node constraint to check
	 * @param key owner primary key to explain
	 * @param root original filter used to render paths
	 * @param membership bitmap result of each captured formula
	 * @param exclusions destination for the failed leaves
	 */
	private static void collectExclusions(
		@Nonnull CapturedFilterNode node,
		int key,
		@Nonnull FilterBy root,
		@Nonnull Map<Formula, Bitmap> membership,
		@Nonnull List<ExcludingConstraint> exclusions
	) {
		if (membership.get(node.formula()).contains(key)) {
			return;
		}
		final FilterConstraint constraint = node.constraint();
		if (constraint instanceof And || constraint instanceof Or || constraint instanceof UserFilter) {
			for (final CapturedFilterNode child : node.children()) {
				collectExclusions(child, key, root, membership, exclusions);
			}
		} else {
			final CapturedFilterNode excluding = constraint instanceof Not ? node.children().getFirst() : node;
			exclusions.add(new ExcludingConstraint(
				FilterConstraintPath.describe(root, excluding.path()), excluding.constraint().toString()
			));
		}
	}

	/**
	 * Stores an owner-space filter node and its translated children.
	 *
	 * @param path child slots from the filter root
	 * @param constraint original constraint at those slots
	 * @param formula translated formula before post-processing
	 * @param children captured children in filter order
	 * @param scopeRestricted whether evaluation must expand scope-specific branches
	 */
	private record CapturedFilterNode(
		@Nonnull int[] path,
		@Nonnull FilterConstraint constraint,
		@Nonnull Formula formula,
		@Nonnull List<CapturedFilterNode> children,
		boolean scopeRestricted
	) {
	}
}
