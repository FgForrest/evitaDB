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

package io.evitadb.core.query.filter.translator.reference;

import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.filter.And;
import io.evitadb.api.query.filter.EntityHaving;
import io.evitadb.api.query.filter.EntityScope;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.FilterInScope;
import io.evitadb.api.query.filter.GroupHaving;
import io.evitadb.api.query.filter.HierarchyFilterConstraint;
import io.evitadb.api.query.filter.ReferenceHaving;
import io.evitadb.api.query.filter.SeparateEntityScopeContainer;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.exception.ReferenceComponentNotIndexedException;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.exception.ReferenceNotIndexedException;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.fulltext.ReferenceOwnerFulltextScoreAccessor;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.reference.IndexTaggedFormula;
import io.evitadb.core.query.algebra.reference.ReferencedEntityIndexPrimaryKeyTranslatingFormula;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FilterByVisitor.ProcessingScope;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceBinder;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.NestedBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScoringOccurrence;
import io.evitadb.core.query.filter.VirtualPartitionRows;
import io.evitadb.core.query.filter.NegationResolution;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.AbstractReducedEntityIndex;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.ReducedGroupEntityIndex;
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.roaringbitmap.RoaringBitmapWriter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PrimitiveIterator.OfInt;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Shared utility methods for {@link EntityHavingTranslator} and {@link GroupHavingTranslator}.
 * Both translators share identical nested query planning logic and a very similar formula
 * construction flow, differing only in:
 *
 * - the target entity type (referenced entity vs. referenced group entity),
 * - the managed-type check,
 * - the discovery of candidate partitions and evaluation of matching rows for the target type.
 *
 * This helper extracts the shared logic to avoid duplication.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class HavingTranslatorHelper {

	/**
	 * Represents a combination of a global entity index and a corresponding filter formula.
	 * This record is used within the context of query planning and execution to encapsulate
	 * the necessary components for filtering entities based on specific criteria.
	 *
	 * @param globalIndex The first target global index the nested plan covers, or NULL when no nested query is
	 *                    planned: the filter is only checked, or the target collection has no global index in any
	 *                    scope of the nested query.
	 * @param filter      The formula selecting targets across the scopes of the nested plan,
	 *                    {@link EmptyFormula#INSTANCE} when `globalIndex` is NULL.
	 */
	public record GlobalIndexAndFormula(
		@Nullable GlobalEntityIndex globalIndex,
		@Nonnull Formula filter
	) {
	}

	/**
	 * Plans and constructs a nested query for the provided target entity type and filter constraint.
	 * The formula is cached and computed only once to avoid redundant computation. When the target
	 * entity doesn't have a global index, an empty formula is returned (since no entities are present
	 * there). The filter is still checked against the target entity schema in every scope without a global index,
	 * so that a filter that cannot be evaluated fails the query whether the entities exist or not.
	 *
	 * A visitor that only checks the filter ({@link FilterByVisitor#isConstraintCheckOnly()}) plans no nested query at
	 * all: the filter is checked over an empty global index of every scope, and the empty formula is returned as when
	 * the target entity type holds no entity - its formula is thrown away, and nothing is evaluated for it.
	 *
	 * The requested scopes decide whether an `inScope` of the filter may name a scope at all: those of a `scope(...)`
	 * of the filter, otherwise those the enclosing context requests. The processing or checked scopes decide where it
	 * restricts anything: an `inScope` of a scope outside them restricts nothing in this pass.
	 *
	 * An explicit `scope(...)` selects the target indexes and produces one plan over all its named scopes, in the
	 * declared order. An inherited scope produces one plan per available target index in the enclosing processing
	 * scopes.
	 *
	 * A nested query planned over data counts the schema capabilities its filter requests when its plan is built -
	 * those the logical query it belongs to has not counted yet, see
	 * {@link QueryPlanningContext#drainRequestedCapabilitiesToCount()}. A check hands everything it requested, in every
	 * scope, to the context of the enclosing filter, which counts it with the logical query - whether or not a nested
	 * query evaluating the same filter over data is planned later, because whether one is depends on the data: the
	 * filter of the fetched references, which is checked while the query is planned, is evaluated only when a fetched
	 * entity holds a reference to filter. Nothing is counted twice: every nested query is planned in a context derived
	 * from that of the enclosing query - the fetch included, which plans in the context of the query it fetches for -
	 * and skips what the logical query counted already. A check of a filter nested in a checked filter hands its
	 * requests to the context of the enclosing check, which hands them on with its own.
	 *
	 * @param targetEntityType         the type of the target entity for which the nested query is being planned
	 * @param filter                   the filter constraint that applies the necessary filtering logic
	 * @param filterByVisitor          the visitor object used for traversing and processing filter constraints
	 * @param taskDescriptionSupplier  a supplier that provides a task description used in exception messages
	 *                                 and logging
	 * @return list of {@link GlobalIndexAndFormula} objects containing global entity indexes and
	 *         filter formulas resulting from planning the nested query
	 */
	@Nonnull
	public static List<GlobalIndexAndFormula> planNestedQuery(
		@Nonnull String targetEntityType,
		@Nonnull FilterConstraint filter,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull Supplier<String> taskDescriptionSupplier
	) {
		return planNestedQuery(targetEntityType, filter, filterByVisitor, taskDescriptionSupplier, false);
	}

	/**
	 * Plans the target filter, optionally preserving its local scorer positions for a mapped reference slot.
	 *
	 * @param targetEntityType collection whose primary keys the nested filter selects
	 * @param filter filter of the having expression
	 * @param filterByVisitor enclosing filter visitor
	 * @param taskDescriptionSupplier description of this nested plan
	 * @param rankTarget whether the enclosing visitor needs mapped scorer provenance
	 * @return optimized target formula for each processed index, or the empty fallback
	 */
	@Nonnull
	static List<GlobalIndexAndFormula> planNestedQuery(
		@Nonnull String targetEntityType,
		@Nonnull FilterConstraint filter,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull Supplier<String> taskDescriptionSupplier,
		boolean rankTarget
	) {
		final ProcessingScope<?> processingScope = filterByVisitor.getProcessingScope();
		final EntityCollection targetEntityCollection = filterByVisitor.getEntityCollectionOrThrowException(
			targetEntityType, taskDescriptionSupplier
		);
		final FilterBy nestedFilterBy = filter instanceof FilterBy filterBy ? filterBy : new FilterBy(filter);
		final EntityScope nestedScope = QueryUtils.findConstraint(
			nestedFilterBy, EntityScope.class, SeparateEntityScopeContainer.class
		);
		final Set<Scope> requestedScopes = nestedScope == null ?
			filterByVisitor.getRequestedScopes() : nestedScope.getScope();
		// `computeOnlyOnce` below reuses a plan of an equal filter, which a sibling may have admitted more widely
		QueryUtils.assertFilterScopesApplicable(nestedFilterBy, requestedScopes);
		final Set<Scope> nestedQueryScopes = getNestedQueryScopes(nestedScope, processingScope.getScopes());
		if (filterByVisitor.isConstraintCheckOnly()) {
			checkNestedFilter(
				targetEntityCollection, nestedFilterBy, requestedScopes, orderedScopes(nestedScope, nestedQueryScopes),
				filterByVisitor, taskDescriptionSupplier
			);
			return List.of(new GlobalIndexAndFormula(null, EmptyFormula.INSTANCE));
		}
		final List<EntityIndex> globalIndexes = nestedQueryScopes
			.stream()
			.map(
				scope -> targetEntityCollection.getIndexByKeyIfExists(
					new EntityIndexKey(EntityIndexType.GLOBAL, scope)
				)
			)
			.filter(Objects::nonNull)
			.toList();

		// Check the schema in the scopes no plan covers. Without `scope(...)`, each plan covers only its index's scope.
		// The one plan of an explicit `scope(...)` covers every scope it names, indexed or not, so those are checked
		// here only when none of them has an index.
		final Set<Scope> scopesToCheck;
		if (nestedScope == null) {
			scopesToCheck = EnumSet.copyOf(nestedQueryScopes);
			globalIndexes.forEach(it -> scopesToCheck.remove(it.getIndexKey().scope()));
		} else {
			scopesToCheck = globalIndexes.isEmpty() ? nestedQueryScopes : Set.of();
		}
		if (!scopesToCheck.isEmpty()) {
			// no nested query is planned in the checked scopes, so the check counts what it requested there
			checkNestedFilter(
				targetEntityCollection, nestedFilterBy, requestedScopes, orderedScopes(nestedScope, scopesToCheck),
				filterByVisitor, taskDescriptionSupplier
			);
		}

		if (globalIndexes.isEmpty()) {
			return List.of(new GlobalIndexAndFormula(null, EmptyFormula.INSTANCE));
		}

		if (nestedScope != null) {
			return List.of(planNestedFilter(
				targetEntityCollection, nestedFilterBy, orderedScopes(nestedScope, nestedQueryScopes),
				requestedScopes, globalIndexes,
				filterByVisitor, taskDescriptionSupplier, rankTarget
			));
		}
		return globalIndexes.stream()
			.map(globalIndex -> planNestedFilter(
				targetEntityCollection, nestedFilterBy, Set.of(globalIndex.getIndexKey().scope()), requestedScopes,
				List.of(globalIndex), filterByVisitor, taskDescriptionSupplier, rankTarget
			))
			.toList();
	}

	/**
	 * Gets the live filter from the ordinary nested formula memo and records, beside it in the query context, the
	 * target-local ids of the scorers surviving in it, for the registration of this target to read back. When this
	 * call creates the memo entry, the ids come from the plan it has just made; when an earlier visit without
	 * bindings created it, from binding the nested filter again with {@link QueryPlanner#bindNestedQuery}, which
	 * builds no plan. Either way only scorers found in the memoized target are credited.
	 *
	 * @param globalIndexes target global indexes used as the memo identity
	 * @param targetedScopes scopes of the nested query in lookup priority order
	 * @param requestedScopes scopes the nested query may explicitly reference
	 * @param nestedFilterBy nested filter constraint
	 * @param targetCollection collection selected by the nested filter
	 * @param visitor enclosing filter visitor
	 * @param description nested planning description
	 * @return the original nested memo entry paired with its index
	 */
	@Nonnull
	private static GlobalIndexAndFormula planRecordedIndexedTarget(
		@Nonnull List<EntityIndex> globalIndexes, @Nonnull Set<Scope> targetedScopes,
		@Nonnull Set<Scope> requestedScopes,
		@Nonnull FilterBy nestedFilterBy, @Nonnull EntityCollection targetCollection,
		@Nonnull FilterByVisitor visitor, @Nonnull Supplier<String> description
	) {
		final QueryPlan[] captured = new QueryPlan[1];
		final Formula target = visitor.computeOnlyOnce(
			globalIndexes, nestedFilterBy,
			() -> {
				final QueryPlan plan = QueryPlanner.planNestedQuery(
					createNestedQueryContext(
						targetCollection, nestedFilterBy, targetedScopes, requestedScopes, visitor
					),
					description, true
				);
				captured[0] = plan;
				return plan.getFilter();
			},
			ArrayUtils.EMPTY_LONG_ARRAY
		);
		if (target != EmptyFormula.INSTANCE) {
			// the registration of this target reads the ids back under the same key, see `getTargetScorerIds`
			visitor.getQueryContext().computeOncePerKey(new MappedTargetProvenance(target, nestedFilterBy), () -> {
				// a visit without bindings planned the memoized target - bind its text again, never plan it twice
				final TextMatchesOccurrences bindings = captured[0] == null ?
					QueryPlanner.bindNestedQuery(createNestedQueryContext(
						targetCollection, nestedFilterBy, targetedScopes, requestedScopes, visitor
					)) : captured[0].getTextMatchesOccurrences();
				final BitSet ids = new BitSet();
				for (final List<ScoringOccurrence> positions : bindings.findScoringOccurrences(target).values()) {
					Assert.isPremiseValid(!positions.isEmpty(),
						"A surviving mapped-target scorer must have an occurrence binding.");
					for (final ScoringOccurrence occurrence : positions) {
						ids.set(occurrence.id());
					}
				}
				return ids;
			});
		}
		return new GlobalIndexAndFormula((GlobalEntityIndex) globalIndexes.getFirst(), target);
	}

	/**
	 * Reads back the target-local ids of the scorers that survive in a nested target planned for ranking. They were
	 * recorded under the same key when {@link #planRecordedIndexedTarget} planned or bound that target, so a target
	 * without them has escaped the ranked planning path.
	 *
	 * @param queryContext context holding the recorded provenance
	 * @param target memoized target formula of the registration
	 * @param filter filter of the having expression the target was planned for
	 * @return ids of the target's text occurrences whose scorers survive in the target
	 */
	@Nonnull
	private static BitSet getTargetScorerIds(
		@Nonnull QueryPlanningContext queryContext, @Nonnull Formula target, @Nonnull FilterConstraint filter
	) {
		return queryContext.computeOncePerKey(
			new MappedTargetProvenance(target, filter instanceof FilterBy filterBy ? filterBy : new FilterBy(filter)),
			() -> {
				throw new GenericEvitaInternalError("A nested target planned for ranking has no scorer provenance!");
			}
		);
	}

	/**
	/**
	 * Names the metadata entry for an already memoized target formula. Different filters can optimize to the
	 * same prepared scorer, so they keep their separate occurrence enumerations when they share a target instance.
	 *
	 * @param filter exact target instance registered for mapping
	 * @param definition filter whose positions are being bound
	 */
	private record MappedTargetProvenance(@Nonnull Formula filter, @Nonnull FilterBy definition) {
		/**
		 * Compares the memoized filter by identity.
		 *
		 * @param other candidate key
		 * @return whether the keys point to the same live target and occurrence domain
		 */
		@Override
		public boolean equals(@Nullable Object other) {
			return other instanceof MappedTargetProvenance key && this.filter == key.filter &&
				this.definition.equals(key.definition);
		}

		/**
		 * Hashes the live target's identity and the occurrence domain.
		 *
		 * @return hash for the metadata cache
		 */
		@Override
		public int hashCode() {
			return 31 * System.identityHashCode(this.filter) + this.definition.hashCode();
		}
	}

	/**
	 * Records the combined membership of the whole having expression outside nested planning's memoization.
	 *
	 * @param binder collector for the owner filter
	 * @param origin original having container
	 * @param ownerScopes processing scopes of the owner filter
	 * @param targetEntityType referenced entity or group type
	 * @param nestedResults combined membership formulas returned by nested planning
	 */
	static void bindNestedTextOccurrences(
		@Nonnull TextMatchesOccurrenceBinder binder,
		@Nonnull FilterConstraint origin,
		@Nonnull Set<Scope> ownerScopes,
		@Nonnull String targetEntityType,
		@Nonnull List<GlobalIndexAndFormula> nestedResults
	) {
		final EntityScope nestedScope = QueryUtils.findConstraint(
			origin, EntityScope.class, SeparateEntityScopeContainer.class
		);
		for (final GlobalIndexAndFormula nestedResult : nestedResults) {
			final Set<Scope> targetScopes = nestedScope != null || nestedResult.globalIndex() == null ?
				getNestedQueryScopes(nestedScope, ownerScopes) :
				Set.of(nestedResult.globalIndex().getIndexKey().scope());
			for (final Scope ownerScope : ownerScopes) {
				binder.bindNested(
					origin, new NestedBinding(ownerScope, targetEntityType, targetScopes, nestedResult.filter())
				);
			}
		}
	}

	/**
	 * Plans the nested filter over the targeted scopes. The plan is memoized by the target index set, the filter and
	 * the locale, so every caller asking for the same combination shares one formula instance.
	 *
	 * @param targetEntityCollection  the collection the filter searches
	 * @param filterBy                the nested filter
	 * @param targetedScopes          the scopes searched by this plan, in lookup priority order
	 * @param requestedScopes         the scopes admitting `inScope` in the nested filter
	 * @param globalIndexes           the available target global indexes in the searched scopes, never empty; the
	 *                                first one is reported in the result, where it marks the plan as one over data
	 * @param filterByVisitor         the visitor translating the enclosing filter
	 * @param taskDescriptionSupplier the description of the nested query for telemetry
	 * @param rankTarget whether to record scorer provenance
	 * @return the planned nested filter with the first of `globalIndexes`
	 */
	@Nonnull
	private static GlobalIndexAndFormula planNestedFilter(
		@Nonnull EntityCollection targetEntityCollection,
		@Nonnull FilterBy filterBy,
		@Nonnull Set<Scope> targetedScopes,
		@Nonnull Set<Scope> requestedScopes,
		@Nonnull List<EntityIndex> globalIndexes,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull Supplier<String> taskDescriptionSupplier,
		boolean rankTarget
	) {
		if (rankTarget) {
			return planRecordedIndexedTarget(
				globalIndexes, targetedScopes, requestedScopes, filterBy, targetEntityCollection,
				filterByVisitor, taskDescriptionSupplier
			);
		}
		return new GlobalIndexAndFormula(
			(GlobalEntityIndex) globalIndexes.getFirst(),
			filterByVisitor.computeOnlyOnce(
				globalIndexes,
				filterBy,
				() -> QueryPlanner.planNestedQuery(
					createNestedQueryContext(
						targetEntityCollection, filterBy, targetedScopes, requestedScopes, filterByVisitor
					),
					taskDescriptionSupplier
				).getFilter()
			)
		);
	}

	/**
	 * Returns the scopes for target index discovery and constraint-only checks. An explicit `scope(...)` selects
	 * the scopes of the nested filter. A filter without its own scope inherits the enclosing processing scopes.
	 *
	 * @param nestedScope      the `scope(...)` of the nested filter, NULL when it has none
	 * @param processingScopes the scopes of the enclosing query being processed
	 * @return the scopes of the nested query
	 */
	@Nonnull
	private static Set<Scope> getNestedQueryScopes(
		@Nullable EntityScope nestedScope,
		@Nonnull Set<Scope> processingScopes
	) {
		return nestedScope == null ? processingScopes : nestedScope.getScope();
	}

	/**
	 * Preserves explicit scope priority for both nested selection and checks of that selection.
	 *
	 * @param nestedScope scopes named by the nested filter, NULL when inherited
	 * @param scopes scopes covered by this plan or check
	 * @return scopes in nested selection order
	 */
	@Nonnull
	private static Set<Scope> orderedScopes(@Nullable EntityScope nestedScope, @Nonnull Set<Scope> scopes) {
		if (nestedScope == null || scopes.size() < 2) {
			return scopes;
		}
		final Set<Scope> ordered = CollectionUtils.createLinkedHashSet(scopes.size());
		Collections.addAll(ordered, nestedScope.getScopesInRequestedOrder());
		return ordered;
	}

	/**
	 * Checks a nested filter whose caller determines the searched scopes, such as a facet's hierarchy node filter.
	 * The check translates once over the enclosing processing scopes and hands back its capability requests.
	 *
	 * @param targetEntityType         the collection whose schema the filter uses
	 * @param filterBy                 the filter to check
	 * @param filterByVisitor          the enclosing visitor supplying the searched and admitted scopes
	 * @param taskDescriptionSupplier the description of the check for telemetry and errors
	 */
	public static void checkNestedFilterInProcessingScopes(
		@Nonnull String targetEntityType,
		@Nonnull FilterBy filterBy,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull Supplier<String> taskDescriptionSupplier
	) {
		checkNestedFilterInScopes(
			filterByVisitor.getEntityCollectionOrThrowException(targetEntityType, taskDescriptionSupplier),
			filterBy, filterByVisitor.getRequestedScopes(), filterByVisitor.getProcessingScope().getScopes(),
			filterByVisitor, taskDescriptionSupplier, false
		);
	}

	/**
	 * Checks the nested filter against the target schema using the same scope partition as nested data plans, so that
	 * a query is accepted or refused the same way whether or not the target holds data in a scope. A schema refusal
	 * fails the query even when another disjunct returns data. A filter with its own `scope(...)` checks all the
	 * scopes it names in one pass. A filter inheriting its scope checks each scope in a separate pass. Every pass
	 * retains the full requested scopes for `inScope` admission.
	 *
	 * An enclosing constraint check validates nested index candidates in selection order before translating the filter.
	 * A data visitor checking a scope with no global index retains the hierarchy reference prerequisite without
	 * building candidate formulas for that scope.
	 *
	 * @param targetEntityCollection  the collection of the target entity type
	 * @param filterBy                the nested filter
	 * @param requestedScopes         the scopes admitting `inScope` in the nested context
	 * @param checkedScopes           the scopes to check against empty indexes, one pass per scope when the filter
	 *                                names no `scope(...)`
	 * @param filterByVisitor         the visitor translating the enclosing filter
	 * @param taskDescriptionSupplier a supplier of the description of the nested query for the telemetry
	 */
	private static void checkNestedFilter(
		@Nonnull EntityCollection targetEntityCollection,
		@Nonnull FilterBy filterBy,
		@Nonnull Set<Scope> requestedScopes,
		@Nonnull Set<Scope> checkedScopes,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull Supplier<String> taskDescriptionSupplier
	) {
		final boolean checkIndexSelection = filterByVisitor.isConstraintCheckOnly();
		final EntitySchemaContract targetSchema = targetEntityCollection.getInternalSchema();
		if (checkedScopes.size() > 1 &&
			QueryUtils.findConstraint(filterBy, EntityScope.class, SeparateEntityScopeContainer.class) == null) {
			for (final Scope scope : checkedScopes) {
				final Set<Scope> passScopes = Set.of(scope);
				if (!checkIndexSelection) {
					assertHierarchyReferencesIndexed(filterBy, targetSchema, passScopes, scope);
				}
				checkNestedFilterInScopes(
					targetEntityCollection, filterBy, requestedScopes, passScopes, filterByVisitor,
					taskDescriptionSupplier, checkIndexSelection
				);
			}
		} else {
			if (!checkIndexSelection) {
				assertHierarchyReferencesIndexed(filterBy, targetSchema, checkedScopes, null);
			}
			checkNestedFilterInScopes(
				targetEntityCollection, filterBy, requestedScopes, checkedScopes, filterByVisitor,
				taskDescriptionSupplier, checkIndexSelection
			);
		}
	}

	/**
	 * Checks the hierarchy reference prerequisite when a data visitor has no global index to plan against. It visits
	 * the conjunctions and direct reference bodies that can contribute index candidates. An `inScope` passes its scope
	 * directly to its children.
	 *
	 * @param constraint   the constraint to walk
	 * @param entitySchema schema of the entity the nested filter searches
	 * @param scopes       scopes the constraint is checked in
	 * @param narrowedScope single scope of the current branch, NULL when it checks all scopes
	 * @throws ReferenceNotIndexedException when a managed hierarchy reference has no index in one of the scopes
	 */
	private static void assertHierarchyReferencesIndexed(
		@Nonnull FilterConstraint constraint,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Set<Scope> scopes,
		@Nullable Scope narrowedScope
	) {
		if (constraint instanceof FilterBy filterBy) {
			for (final FilterConstraint child : filterBy.getChildren()) {
				assertHierarchyReferencesIndexed(child, entitySchema, scopes, narrowedScope);
			}
		} else if (constraint instanceof And and) {
			for (final FilterConstraint child : and.getChildren()) {
				assertHierarchyReferencesIndexed(child, entitySchema, scopes, narrowedScope);
			}
		} else if (constraint instanceof FilterInScope inScope) {
			final Scope scope = inScope.getScope();
			for (final FilterConstraint child : inScope.getChildren()) {
				assertHierarchyReferencesIndexed(child, entitySchema, scopes, scope);
			}
		} else if (constraint instanceof HierarchyFilterConstraint hierarchyConstraint) {
			final String referenceName = hierarchyConstraint.getReferenceName().orElse(null);
			if (referenceName != null) {
				final ReferenceSchemaContract referenceSchema =
					entitySchema.getReferenceOrThrowException(referenceName);
				if (referenceSchema.isReferencedEntityTypeManaged()) {
					if (narrowedScope == null) {
						for (final Scope scope : scopes) {
							assertHierarchyReferenceIndexed(entitySchema, referenceSchema, scope);
						}
					} else {
						assertHierarchyReferenceIndexed(entitySchema, referenceSchema, narrowedScope);
					}
				}
			}
		} else if (constraint instanceof ReferenceHaving referenceHaving) {
			for (final FilterConstraint child : referenceHaving.getChildren()) {
				if (!(child instanceof EntityHaving) && !(child instanceof GroupHaving)) {
					assertHierarchyReferencesIndexed(child, entitySchema, scopes, narrowedScope);
				}
			}
		}
	}

	/**
	 * Verifies that a hierarchy reference can be used in index selection in the given scope.
	 *
	 * @param entitySchema schema owning the reference
	 * @param referenceSchema hierarchy reference being selected
	 * @param scope scope in which selection needs the reference index
	 */
	private static void assertHierarchyReferenceIndexed(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope
	) {
		if (referenceSchema.getReferenceIndexType(scope) == ReferenceIndexType.NONE) {
			throw new ReferenceNotIndexedException(referenceSchema.getName(), entitySchema, scope);
		}
	}

	/**
	 * Translates one check pass over empty global indexes for its targeted scopes. The visitor recursively checks
	 * nested filters and discards the formula. Its requested schema capabilities are shared with subsequent
	 * checks of the same filter and handed to the enclosing context for counting with the logical query.
	 *
	 * @param targetEntityCollection  the collection of the target entity type
	 * @param filterBy                the nested filter
	 * @param requestedScopes         the scopes admitting `inScope` in the nested context
	 * @param checkedScopes           the scopes checked against empty indexes in this pass
	 * @param filterByVisitor         the visitor translating the enclosing filter
	 * @param taskDescriptionSupplier a supplier of the description of the nested query for the telemetry
	 * @param checkIndexSelection     whether this pass replaces the selection phase of a nested plan
	 */
	private static void checkNestedFilterInScopes(
		@Nonnull EntityCollection targetEntityCollection,
		@Nonnull FilterBy filterBy,
		@Nonnull Set<Scope> requestedScopes,
		@Nonnull Set<Scope> checkedScopes,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull Supplier<String> taskDescriptionSupplier,
		boolean checkIndexSelection
	) {
		final String targetEntityType = targetEntityCollection.getEntityType();
		filterByVisitor.getQueryContext().checkNestedFilterOnce(
			targetEntityType, filterBy, checkedScopes, requestedScopes, checkIndexSelection,
			() -> {
				final QueryPlanningContext nestedQueryContext = createNestedQueryContext(
					targetEntityCollection, filterBy, checkedScopes, requestedScopes, filterByVisitor
				);
				if (checkIndexSelection) {
					QueryPlanner.checkNestedQueryIndexSelection(nestedQueryContext);
				}
				FilterByVisitor.createFormulaForTheFilter(
					nestedQueryContext,
					GlobalEntityIndex.class,
					checkedScopes.stream()
						.map(scope -> GlobalEntityIndex.createEmptyIndex(targetEntityType, scope))
						.toList(),
					filterBy,
					null,
					nestedQueryContext.getSchema(),
					taskDescriptionSupplier,
					true
				);
				return nestedQueryContext.drainRequestedCapabilities();
			}
		);
	}

	/**
	 * Creates the planning context for a nested filter. The request searches the targeted scopes and admits
	 * `inScope` containers naming any of the requested scopes.
	 *
	 * The context belongs to the target because several translators resolve their constraint against the entity type
	 * of the context - a `hierarchyWithin` of a reference of the target, or of the target's own tree - and would
	 * resolve it against the entity type of the enclosing query in its context.
	 *
	 * @param targetEntityCollection the collection of the target entity type
	 * @param filterBy               the nested filter
	 * @param targetedScopes         the scopes searched or checked in this pass
	 * @param requestedScopes        the scopes admitting `inScope` in the nested filter
	 * @param filterByVisitor        the visitor translating the enclosing filter
	 * @return the planning context of the nested query
	 */
	@Nonnull
	private static QueryPlanningContext createNestedQueryContext(
		@Nonnull EntityCollection targetEntityCollection,
		@Nonnull FilterBy filterBy,
		@Nonnull Set<Scope> targetedScopes,
		@Nonnull Set<Scope> requestedScopes,
		@Nonnull FilterByVisitor filterByVisitor
	) {
		return targetEntityCollection.createQueryContext(
			filterByVisitor.getQueryContext(),
			filterByVisitor.getEvitaRequest().deriveCopyWith(
				targetEntityCollection.getEntityType(), filterBy, null, null, targetedScopes, requestedScopes
			),
			filterByVisitor.getEvitaSession()
		);
	}

	/**
	 * Verifies that the reference maintains its {@link ReferenceIndexedComponents#REFERENCED_ENTITY} index family in
	 * the passed scope, and refuses the lookup that is about to read it when it does not.
	 *
	 * Every query path over a reference - `referenceHaving` (including under `not`), `hierarchyWithin`,
	 * `hierarchyOfReference`, `referenceContent` with an ordering by a predecessor attribute,
	 * `referenceProperty` ordering, the histograms of `referenceSummaryOfReference` and `histogramHaving`, which is
	 * rewritten into a `referenceHaving` - reads the reduced entity indexes, and only the entity component builds them.
	 * A scope indexed for {@link ReferenceIndexedComponents#REFERENCED_GROUP_ENTITY} alone, or with no component at
	 * all, reports itself indexed while holding none of them, so every such path answers it with an empty result - and
	 * a `not` around it with the whole collection. Neither answer is distinguishable from a genuine one. The schema
	 * rule in `ReferenceSchema#validate` refuses the shape, but it runs only when a schema changes, never on load, so a
	 * catalog stored before the rule existed still carries it and reaches this guard.
	 *
	 * The guard is called where the entity index family is looked up - `FilterByVisitor#getReducedIndexPrimaryKeyFormula`,
	 * `QueryPlanningContext#resolvePartitionsOfTarget`, the chain-index lookup of `ReferenceOrderByVisitor` and the
	 * type-index lookup of `ReferenceHistogramAccumulator` - rather than once per constraint, so that no path reading
	 * the family can bypass it; `ReferencePropertyTranslator` checks every ordered scope up front, because it may be
	 * handed a reduced index set that index selection narrowed with `inScope(...)` and never look the family up at
	 * all. It judges **the schema only**: an indexed scope that holds no rows legitimately has no index and must keep
	 * answering with an empty result, so the absence of an index is never taken as evidence of the misconfiguration.
	 *
	 * A scope in which the reference is not indexed at all is not this guard's concern - the lookups handle it on
	 * their own, and the ones that refuse it do so with {@link ReferenceNotIndexedException},
	 * whose message names the real problem.
	 *
	 * @param entitySchema    schema of the entity owning the reference
	 * @param referenceSchema schema of the reference whose entity index family is about to be read
	 * @param scope           the scope the lookup reads
	 * @param queriedScopes   every scope the query asks for; the message offers narrowing the query as a workaround
	 *                        only when there is another scope to narrow it to
	 * @throws ReferenceComponentNotIndexedException when the reference is indexed in the scope without the entity
	 *                                               component
	 */
	public static void assertEntityComponentIndexed(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope,
		@Nonnull Set<Scope> queriedScopes
	) {
		if (
			referenceSchema.isIndexedInScope(scope) &&
				!referenceSchema.getIndexedComponents(scope).contains(ReferenceIndexedComponents.REFERENCED_ENTITY)
		) {
			throw new ReferenceComponentNotIndexedException(
				"Reference `" + referenceSchema.getName() + "` of entity `" + entitySchema.getName() +
					"` is indexed in scope `" + scope.name() + "` without the `REFERENCED_ENTITY` indexed component, " +
					"so it holds none of the reduced entity indexes that filtering, hierarchy, ordering and histogram " +
					"queries over it read, and it cannot answer them in that scope (facet summaries are not affected). " +
					entityComponentSchemaFix(referenceSchema, scope.name()) + storedDataNotReindexed() +
					narrowingRemedy(scope, queriedScopes)
			);
		}
	}

	/**
	 * Verifies that the reference maintains its {@link ReferenceIndexedComponents#REFERENCED_GROUP_ENTITY} index in
	 * every queried scope in which it is indexed, and rejects a `groupHaving` that reads it when it does not.
	 *
	 * Declaring a referenced group type does not by itself make the engine maintain group indexes -
	 * {@link ReferenceSchemaContract#getIndexedComponents(Scope)} decides that, per scope, and it defaults to
	 * {@link ReferenceIndexedComponents#REFERENCED_ENTITY} alone. Without the group component the reduced group
	 * indexes {@link GroupRowLookup#createIndexLocalGroupFormula(ReducedEntityIndex)} reads were never built, so
	 * every index contributes
	 * {@link EmptyBitmap#INSTANCE} and the constraint silently matches nothing - while a `not` around it matches
	 * *everything*, the complement of the empty set. Neither answer is distinguishable from a genuine result, which
	 * is what makes the silence dangerous: it is how a fixture in `ReferenceHavingRowSemanticsFunctionalTest` passed
	 * while proving nothing, and how a real defect came to be recorded as refuted.
	 *
	 * **One such scope among those queried is enough to refuse.** A union over several scopes that silently drops
	 * the rows of one of them is a partial answer that looks exactly like a complete one - an owner carrying the
	 * requested group in the scope without the component would simply be missing. The message therefore names the
	 * offending scopes and the ways out: indexing the component there, or - when the query spans other scopes that
	 * carry it - narrowing the query to them with `scope(...)`, or confining the constraint to them with `inScope(...)`.
	 *
	 * It stays silent when the reference is indexed in none of the queried scopes, leaving that case to the
	 * {@link ReferenceNotIndexedException} the throwing stub built by
	 * {@link ReferencedTypeEntityIndex#createThrowingStub} already raises. That message names the real problem -
	 * the reference is not indexed at all - and is strictly better than the one below. A queried scope that does not
	 * index the reference is skipped for the same reason.
	 *
	 * The entity-component counterpart is {@link #assertEntityComponentIndexed}, which guards the lookups of the
	 * reduced entity indexes rather than one constraint, because every query path over a reference reads them.
	 *
	 * @param groupHaving     the constraint being translated, quoted back in the error message
	 * @param entitySchema    schema of the entity being queried
	 * @param referenceSchema schema of the reference the constraint is nested in
	 * @param scopes          the scopes the query asked for
	 * @throws ReferenceComponentNotIndexedException when a queried scope indexes the reference without the group
	 *                                               component
	 */
	static void assertGroupComponentIndexed(
		@Nonnull GroupHaving groupHaving,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Set<Scope> scopes
	) {
		final Set<Scope> missingScopes = getScopesMissingGroupComponent(referenceSchema, scopes);
		if (missingScopes.isEmpty()) {
			return;
		}
		final String missingScopeNames = scopeNames(missingScopes);
		final String fix = referenceSchema instanceof ReflectedReferenceSchemaContract reflected &&
			reflected.isIndexedComponentsInherited() ?
			inheritedComponentsFix(reflected, "REFERENCED_GROUP_ENTITY", missingScopeNames) :
			"Add `REFERENCED_GROUP_ENTITY` to `indexedComponentsInScopes` of reference `" + referenceSchema.getName() +
				"` in scope(s) `" + missingScopeNames + "`.";
		throw new ReferenceComponentNotIndexedException(
			"Filtering constraint `" + groupHaving + "` targets reference `" + referenceSchema.getName() +
				"` of entity `" + entitySchema.getName() + "`, but that reference does not index its referenced " +
				"group entity in the queried scope(s) `" + missingScopeNames + "` it is indexed in. Declaring a group " +
				"type alone builds no group index, so the constraint could never match anything there. " + fix +
				storedDataNotReindexed() + narrowingRemedy(missingScopes, scopes)
		);
	}

	/**
	 * Identifies scopes in which an indexed reference cannot answer a group filter. Histogram checks use this
	 * schema prerequisite to decide whether the refusal needs the actual group key in its message.
	 *
	 * @param referenceSchema reference whose group component is required
	 * @param scopes scopes searched by the group filter
	 * @return indexed scopes lacking the group component, in declaration order
	 */
	@Nonnull
	public static Set<Scope> getScopesMissingGroupComponent(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Set<Scope> scopes
	) {
		final EnumSet<Scope> missingScopes = EnumSet.noneOf(Scope.class);
		for (final Scope scope : scopes) {
			if (
				referenceSchema.isIndexedInScope(scope) &&
					!referenceSchema.getIndexedComponents(scope)
						.contains(ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)
			) {
				missingScopes.add(scope);
			}
		}
		return missingScopes;
	}

	/**
	 * Describes the schema change that gives a reference the {@link ReferenceIndexedComponents#REFERENCED_ENTITY}
	 * component in a scope. A reflected reference inheriting its components takes them from the reference it
	 * reflects, so the component cannot be added to it directly - the message points at the inheritance instead.
	 *
	 * @param referenceSchema the reference lacking the component
	 * @param scopeNames      the scope or comma-separated scopes lacking it
	 * @return the sentence telling how to fix the schema
	 */
	@Nonnull
	private static String entityComponentSchemaFix(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String scopeNames
	) {
		if (referenceSchema instanceof ReflectedReferenceSchemaContract reflected && reflected.isIndexedComponentsInherited()) {
			return inheritedComponentsFix(reflected, "REFERENCED_ENTITY", scopeNames);
		} else {
			return "Fix the schema: add `REFERENCED_ENTITY` to `indexedComponentsInScopes` of reference `" +
				referenceSchema.getName() + "` in scope `" + scopeNames + "`.";
		}
	}

	/**
	 * Describes the schema change for a reflected reference that inherits its indexed components: it has none of its
	 * own to add the missing one to, so it has to declare them explicitly - or the reference it reflects has to carry
	 * the component in the scope.
	 *
	 * @param reflected  the reflected reference lacking the component
	 * @param component  name of the missing component
	 * @param scopeNames the scope or comma-separated scopes lacking it
	 * @return the sentence telling how to fix the schema
	 */
	@Nonnull
	private static String inheritedComponentsFix(
		@Nonnull ReflectedReferenceSchemaContract reflected,
		@Nonnull String component,
		@Nonnull String scopeNames
	) {
		return "Reference `" + reflected.getName() + "` inherits its indexed components from reference `" +
			reflected.getReflectedReferenceName() + "` of entity `" + reflected.getReferencedEntityType() +
			"`, which carries no `" + component + "` in scope `" + scopeNames + "`. Fix the schema: declare the " +
			"indexed components of reference `" + reflected.getName() + "` explicitly, with `" + component +
			"` in scope `" + scopeNames + "`, or index reference `" + reflected.getReflectedReferenceName() +
			"` in that scope with it.";
	}

	/**
	 * Completes an error message of the indexed-component guards with the workaround that avoids the scopes a
	 * reference cannot answer in: narrowing the whole query to the other queried scopes with `scope(...)`, or
	 * confining the constraint to them with `inScope(...)`. When the query asks for no other scope there is nothing to
	 * narrow it to, and only the schema fix is left.
	 *
	 * @param unanswerableScopes the scopes the query must avoid
	 * @param queriedScopes      every scope the query asks for
	 * @return the closing sentence of the message, or an empty string when no workaround exists
	 */
	@Nonnull
	private static String narrowingRemedy(@Nonnull Set<Scope> unanswerableScopes, @Nonnull Set<Scope> queriedScopes) {
		final EnumSet<Scope> answerableScopes = EnumSet.noneOf(Scope.class);
		for (final Scope scope : queriedScopes) {
			if (!unanswerableScopes.contains(scope)) {
				answerableScopes.add(scope);
			}
		}
		if (answerableScopes.isEmpty()) {
			return "";
		}
		return " As a workaround, query only the scope(s) that can answer: narrow the query with `scope(" +
			scopeNames(answerableScopes) + ")`, or wrap the constraint in `inScope(...)` naming only them.";
	}

	/**
	 * Single-scope form of {@link #narrowingRemedy(Set, Set)}.
	 *
	 * @param unanswerableScope the scope the query must avoid
	 * @param queriedScopes     every scope the query asks for
	 * @return the closing sentence of the message, or an empty string when no workaround exists
	 */
	@Nonnull
	private static String narrowingRemedy(@Nonnull Scope unanswerableScope, @Nonnull Set<Scope> queriedScopes) {
		return narrowingRemedy(EnumSet.of(unanswerableScope), queriedScopes);
	}

	/**
	 * Lists the scope names in {@link Scope} declaration order, separated by commas.
	 *
	 * @param scopes the scopes to list
	 * @return the comma-separated names
	 */
	@Nonnull
	private static String scopeNames(@Nonnull Set<Scope> scopes) {
		final StringBuilder names = new StringBuilder(32);
		for (final Scope scope : Scope.values()) {
			if (scopes.contains(scope)) {
				if (!names.isEmpty()) {
					names.append(", ");
				}
				names.append(scope.name());
			}
		}
		return names.toString();
	}

	/**
	 * Warns that adding a component to a collection which already holds data does not index what is already stored.
	 * The indexes a component builds are filled only as entities are written, so the schema fix alone leaves every
	 * entity stored before it invisible to the queries it enables - a partial answer that looks complete.
	 *
	 * @return the sentence, to be placed right after the schema fix it qualifies
	 */
	@Nonnull
	private static String storedDataNotReindexed() {
		return " On a collection that already holds data the schema change does not index the entities already " +
			"stored - they are indexed only as they are written - so data written before the change stays invisible " +
			"to these queries until it is written again.";
	}

	/**
	 * Returns the single filter the nested query of an `entityHaving` / `groupHaving` container evaluates. The
	 * container combines its children with logical AND, so several children become one {@link And} of them in
	 * their order, while a sole child is returned as it is. A container without children has no filter to
	 * evaluate - callers handle that case before asking for one.
	 *
	 * @param children the children of the container, at least one
	 * @return the sole child, or an {@link And} of all children
	 */
	@Nonnull
	public static FilterConstraint conjunctionOf(@Nonnull FilterConstraint[] children) {
		return children.length == 1 ? children[0] : new And(children);
	}

	/**
	 * Translates a having constraint (either {@link EntityHaving} or
	 * {@link GroupHaving}) into a formula that selects candidate partitions during discovery or computes
	 * owner entity primary keys for matching reference rows during row evaluation.
	 * During reduced entity index evaluation, the nested entity filter is computed when the first eligible index
	 * needs its result.
	 *
	 * In check mode the type index still validates that the reference is indexed. The discarded formula has no
	 * need for global primary-key bitmaps from the target collection.
	 *
	 * @param origin the original having container, compared by structural equality across per-index translations
	 * @param filterConstraint          the child filter constraint from the having container
	 * @param filterByVisitor           the visitor for traversing filter constraints
	 * @param entitySchema              the schema of the queried entity
	 * @param referenceSchema           the reference schema
	 * @param targetEntityType          the type of the target entity (referenced or group)
	 * @param isTargetManaged           whether the target entity type is managed by evitaDB
	 * @param typeLevelIndexType        identifies which type-level index this constraint is filtering
	 *                                  against: {@link EntityIndexType#REFERENCED_ENTITY_TYPE} when
	 *                                  invoked from {@code EntityHavingTranslator} (target PKs are
	 *                                  referenced entity PKs), or
	 *                                  {@link EntityIndexType#REFERENCED_GROUP_ENTITY_TYPE} when
	 *                                  invoked from {@code GroupHavingTranslator} (target PKs are
	 *                                  group entity PKs). The two index spaces are keyed by different
	 *                                  PK universes, so the discovery-phase branch below must skip
	 *                                  the referenced-entity PK translation when the target is the
	 *                                  group type.
	 * @param nestedQueryDescription    a supplier for the description of this nested query
	 * @return a formula computing candidate partition primary keys during index discovery, or owner entity
	 *         primary keys contributed by matching rows during row evaluation
	 * @throws GenericEvitaInternalError when the processing scope supports neither discovery nor row evaluation
	 */
	@Nonnull
	static Formula translateHavingConstraint(
		@Nonnull FilterConstraint origin,
		@Nonnull FilterConstraint filterConstraint,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String targetEntityType,
		boolean isTargetManaged,
		@Nonnull EntityIndexType typeLevelIndexType,
		@Nonnull Supplier<String> nestedQueryDescription
	) {
		@SuppressWarnings("unchecked")
		final ProcessingScope<EntityIndex> processingScope =
			(ProcessingScope<EntityIndex>) filterByVisitor.getProcessingScope();

		final TextMatchesOccurrenceBinder binder = filterByVisitor.getTextMatchesOccurrenceBinder();
		final List<GlobalIndexAndFormula> nestedResults = planNestedQuery(
			targetEntityType, filterConstraint, filterByVisitor, nestedQueryDescription,
			binder != null && binder.tracksRankingScorers()
		);
		if (binder != null) {
			bindNestedTextOccurrences(binder, origin, processingScope.getScopes(), targetEntityType, nestedResults);
		}
		return FormulaFactory.or(
			nestedResults.stream()
				.map(nestedResult -> {
					final boolean indexDiscovery =
						ReferencedTypeEntityIndex.class.isAssignableFrom(processingScope.getIndexType());
					if (!indexDiscovery || processingScope.getVirtualPartitionRows() != null) {
						// Virtual row evaluation also uses the type index, but answers owners rather than discovering
						// candidate indexes. Its target scores must reach the owner just like materialized rows.
						registerReferencedFulltextScores(
							filterByVisitor, entitySchema, referenceSchema, typeLevelIndexType,
							origin, filterConstraint, nestedResult
						);
					}
					if (indexDiscovery) {
						return switch (typeLevelIndexType) {
							// In the index-discovery phase (scope holds a ReferencedTypeEntityIndex) the type-level
							// index is keyed by referenced entity PKs, not group PKs, so it cannot be asked about
							// groups. When the caller re-evaluates every candidate row afterwards (candidate mode),
							// the reduced indexes of the targets the matching groups hold are a safe superset -
							// and a far smaller one than the whole family, which every later per-index step
							// multiplies. When the returned set IS the answer (strict mode), the unrestricted set
							// is kept, exactly as before.
							case REFERENCED_GROUP_ENTITY_TYPE -> processingScope.getVirtualPartitionRows() != null ?
								// rows of single-owner partitions answered exactly - each looked up among the reduced
								// group indexes of the matching groups, as its reduced entity index would be
								getGroupRowLookup(filterByVisitor, entitySchema, referenceSchema, nestedResult)
									.selectMatchingRows(processingScope.getVirtualPartitionRows()) :
								FormulaFactory.or(
									processingScope
										.getIndexStream()
										.filter(it -> processingScope.getScopes().contains(it.getIndexKey().scope()))
										.map(ReferencedTypeEntityIndex.class::cast)
										.map(
											it -> processingScope.getNegationResolution() ==
												NegationResolution.PER_ROW ?
												groupNarrowedReducedIndexPksFormula(
													it,
													getGroupRowLookup(
														filterByVisitor, entitySchema, referenceSchema, nestedResult
													)
												) :
												allReducedIndexPksFormula(it)
										)
										.toArray(Formula[]::new)
								);
							case REFERENCED_ENTITY_TYPE -> FormulaFactory.or(
								processingScope
									.getIndexStream()
									.filter(it -> processingScope.getScopes().contains(it.getIndexKey().scope()))
									.map(ReferencedTypeEntityIndex.class::cast)
									.map(
										it -> new ReferencedEntityIndexPrimaryKeyTranslatingFormula(
											referenceSchema,
											targetEntityType,
											isTargetManaged,
											filterByVisitor.isConstraintCheckOnly() ?
												(type, scope) -> Optional.empty() :
												filterByVisitor::getGlobalEntityIndexIfExists,
											it,
											nestedResult.filter(),
											processingScope.getReferencedEntityExpansionFunction()
										)
									)
									.toArray(Formula[]::new)
							);
							default -> throw new GenericEvitaInternalError(
								"Unsupported type-level index type for having constraint: " + typeLevelIndexType
							);
						};
					} else if (typeLevelIndexType == EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE) {
						// Resolving reduced indexes from the collection inside a reduced index would mean
						// answering "does this owner have any row whose group matches" instead of "does the row
						// held by THIS index have a matching group". The two differ for every owner holding several
						// rows of the same reference, which makes the group filter cross-row and lets it combine
						// wrongly with sibling constraints and with `not`. Evaluate per index instead.
						if (nestedResult.globalIndex() == null) {
							return EmptyFormula.INSTANCE;
						}
						final GroupRowLookup groupRowLookup = getGroupRowLookup(
							filterByVisitor, entitySchema, referenceSchema, nestedResult
						);
						// only a reduced ENTITY index holds rows keyed by a referenced entity; a group index in the
						// scope would have its group PK misread as a target, so it is filtered out explicitly
						return FormulaFactory.or(
							processingScope
								.getIndexStream()
								.filter(it -> processingScope.getScopes().contains(it.getIndexKey().scope()))
								.filter(ReducedEntityIndex.class::isInstance)
								.map(ReducedEntityIndex.class::cast)
								.map(groupRowLookup::createIndexLocalGroupFormula)
								.filter(it -> it != EmptyFormula.INSTANCE)
								.toArray(Formula[]::new)
						);
					} else if (processingScope.getReferenceSchema() != null &&
						AbstractReducedEntityIndex.class.isAssignableFrom(processingScope.getIndexType())) {
						// Resolving reduced indexes from the collection inside a reduced index would mean answering
						// "does this owner have any row whose target matches" instead of "does the row held by THIS
						// index have a matching target" - the same cross-row reading the group branch above exists to
						// avoid. A `not` around it then complements an owner-level set and answers "this owner
						// references nothing matching", dropping every owner holding a matching row AND a
						// non-matching one.
						// the guard names the ABSTRACT class deliberately: a scope declared with the superclass must
						// reach this branch too, and `ReducedEntityIndex.class.isAssignableFrom(...)` of the
						// superclass is FALSE. Dispatching on the actual indexes rather than on the declared class is
						// what `matchingTargetOwnersFormula` does.
						if (nestedResult.globalIndex() == null) {
							return EmptyFormula.INSTANCE;
						}
						return matchingTargetOwnersFormula(processingScope, nestedResult);
					} else {
						throw new GenericEvitaInternalError(
							"Unsupported processing scope for having constraint: index type `" +
								processingScope.getIndexType().getName() + "`, reference schema `" +
								referenceSchema.getName() + "`, constraint `" + filterConstraint + "`."
						);
					}
				})
				.toArray(Formula[]::new)
		);
	}

	/**
	 * Carries the fulltext scores of a nested query over to the owners, when its filter holds a score source: the
	 * nested formula never stays visible in the owner's filter tree, so the score source is registered on the owner's
	 * visitor instead - see {@link ReferenceOwnerFulltextScoreAccessor}.
	 *
	 * The owners of a target are the owners of its reference partitions for `entityHaving` - materialized or virtual,
	 * see {@link ReferencePartition} - and of its group indexes for `groupHaving`, in the scopes being processed now,
	 * captured here because the lookup runs only when the sorter asks for the scores, long after this processing scope
	 * is gone.
	 *
	 * The score is the best of the targets an owner references through any row; a row condition beside
	 * `entityHaving` in the same `referenceHaving` narrows which owners match, not which of their targets score.
	 *
	 * @param filterByVisitor    the visitor translating the owner's filter
	 * @param entitySchema       schema of the owner entity
	 * @param referenceSchema    the reference the owners reach the targets through
	 * @param typeLevelIndexType whether the targets are referenced entities or groups
	 * @param origin the originating nested filter constraint, shared across target scopes
	 * @param filter             the filter of the having expression the nested query was planned for
	 * @param nestedResult       the planned nested query over one target global index
	 */
	static void registerReferencedFulltextScores(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndexType typeLevelIndexType,
		@Nonnull FilterConstraint origin,
		@Nonnull FilterConstraint filter,
		@Nonnull GlobalIndexAndFormula nestedResult
	) {
		if (nestedResult.globalIndex() == null || filterByVisitor.isConstraintCheckOnly()) {
			return;
		}
		final QueryPlanningContext queryContext = filterByVisitor.getQueryContext();
		final Scope[] ownerScopes = filterByVisitor.getProcessingScope().getScopes().toArray(Scope[]::new);
		final boolean groups = typeLevelIndexType == EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE;
		final ReferenceOwnerFulltextScoreAccessor accessor = ReferenceOwnerFulltextScoreAccessor.create(
			nestedResult.filter(),
			targetPrimaryKey -> {
				final PersistentRoaringBitmap[] owners;
				if (!groups && ownerScopes.length == 1) {
					// Resolve directly in the common single-scope case. Duplicate references may span partitions.
					final ReferencePartition[] partitions = queryContext.resolvePartitionsOfTargetForRead(
						entitySchema, referenceSchema, ownerScopes[0], targetPrimaryKey
					);
					owners = new PersistentRoaringBitmap[partitions.length];
					for (int i = 0; i < partitions.length; i++) {
						owners[i] = RoaringBitmapBackedBitmap.getRoaringBitmap(partitions[i].getAllPrimaryKeys());
					}
				} else {
					owners = Arrays.stream(ownerScopes)
						.flatMap(
							scope -> groups ?
								queryContext.getReducedGroupEntityIndexes(
									scope, targetPrimaryKey, entitySchema, referenceSchema, (schema, key) -> null
								).map(EntityIndex::getAllPrimaryKeys) :
								Arrays.stream(
									queryContext.resolvePartitionsOfTargetForRead(
										entitySchema, referenceSchema, scope, targetPrimaryKey
									)
								).map(ReferencePartition::getAllPrimaryKeys)
						)
						.map(RoaringBitmapBackedBitmap::getRoaringBitmap)
						.toArray(PersistentRoaringBitmap[]::new);
				}
				final PersistentRoaringBitmap combined = owners.length == 1 ?
					owners[0] : PersistentRoaringBitmap.or(owners);
				return combined.isEmpty() ? EmptyBitmap.INSTANCE : new BaseBitmap(combined);
			}, queryContext::getFulltextScoringPolicy
		);
		if (accessor != null) {
			final TextMatchesOccurrenceBinder binder = filterByVisitor.getTextMatchesOccurrenceBinder();
			filterByVisitor.registerReferencedFulltextScores(
				referenceSchema.getName(), typeLevelIndexType, origin, accessor, ownerScopes,
				binder != null && binder.tracksRankingScorers() ?
					getTargetScorerIds(queryContext, nestedResult.filter(), filter) : null
			);
		}
	}

	/**
	 * Evaluates an `entityHaving` body in a reduced entity index scope, one index at a time.
	 *
	 * A reduced entity index is keyed by the one referenced entity it holds rows for, so the nested query's verdict
	 * is the same for every row in it: all of its owners, or none. The verdict is therefore settled here, once per
	 * index, against the nested result - rather than by a per-index formula that scans the whole nested result at
	 * execution to find its one target. That per-index formula also embedded the nested filter, so every one of them
	 * carried a copy of its transactional ids, which every enclosing `or` concatenated again: quadratic in time and
	 * in memory in the size of the index family.
	 *
	 * The nested result is computed when the first {@link ReducedEntityIndex} of a processed scope is met, so a scope
	 * holding none does not evaluate the nested filter here at all. The nested filter was initialised by
	 * `computeOnlyOnce` in `planNestedQuery` and memoizes its result, so every plan alternative and every per-index
	 * call shares one computation.
	 *
	 * The membership decision lives in the SHAPE of the tree (which indexes contribute), so a changed nested result
	 * yields a different formula and can never be served a stale cache hit; each contribution is a constant over the
	 * index's own transactional bitmap.
	 *
	 * @param processingScope the reduced entity index scope whose indexes are evaluated
	 * @param nestedResult    the planned nested query over the global index of the referenced entity type
	 * @return the disjunction of the tagged owner formulas of the matching indexes, or {@link EmptyFormula#INSTANCE}
	 *         when no index contributes an owner
	 */
	@Nonnull
	private static Formula matchingTargetOwnersFormula(
		@Nonnull ProcessingScope<EntityIndex> processingScope,
		@Nonnull GlobalIndexAndFormula nestedResult
	) {
		final Set<Scope> scopes = processingScope.getScopes();
		final List<EntityIndex> indexes = processingScope.getIndexes();
		List<Formula> contributions = null;
		Bitmap matchingTargets = null;
		for (EntityIndex index : indexes) {
			if (!scopes.contains(index.getIndexKey().scope()) ||
				!(index instanceof ReducedEntityIndex reducedIndex)) {
				continue;
			}
			if (matchingTargets == null) {
				matchingTargets = nestedResult.filter().compute();
				if (matchingTargets.isEmpty()) {
					return EmptyFormula.INSTANCE;
				}
				// one contributing index per matching target and processed scope (a reference allowing duplicates may
				// have more), so this estimates the contributions; an index family can be as large as the target
				// collection, and a list growing from its default capacity would copy itself repeatedly
				contributions = new ArrayList<>(
					(int) Math.min(indexes.size(), (long) matchingTargets.size() * scopes.size())
				);
			}
			// a non-matching index contributes nothing and is not tagged at all: the transposer reads an absent tag
			// exactly as an empty one - dropped under `or`, emptying the row under `and`, and the row's whole owner
			// set under a negation
			if (matchingTargets.contains(reducedIndex.getReferenceKey().primaryKey())) {
				final Formula contribution = createIndexLocalTargetFormula(reducedIndex);
				if (contribution != EmptyFormula.INSTANCE) {
					contributions.add(contribution);
				}
			}
		}
		return contributions == null ?
			EmptyFormula.INSTANCE : FormulaFactory.or(contributions.toArray(Formula[]::new));
	}

	/**
	 * Builds the row-exact owner formula contributed by one reduced entity index whose target matched the nested
	 * query of an `entityHaving` body.
	 *
	 * The verdict of the nested query is constant across the whole index - it is keyed by the one referenced entity
	 * it holds rows for - so the contribution of a matching index is simply all of its owners. The result carries an
	 * {@link IndexTaggedFormula}, because an untagged leaf is kept whole for every index by
	 * {@link ReferenceBodyTransposer} - which is precisely the owner-level reading the per-index evaluation exists
	 * to avoid.
	 *
	 * @param targetIndex the reduced entity index whose target matched
	 * @return the tagged owner formula, or {@link EmptyFormula#INSTANCE} when the index holds no owner
	 */
	@Nonnull
	private static Formula createIndexLocalTargetFormula(@Nonnull ReducedEntityIndex targetIndex) {
		final Formula owners = targetIndex.getAllPrimaryKeysFormula();
		return owners instanceof EmptyFormula ?
			EmptyFormula.INSTANCE : new IndexTaggedFormula(targetIndex.getPrimaryKey(), owners);
	}

	/**
	 * Returns the {@link GroupRowLookup} for the matching groups of one nested `groupHaving` query, building it on
	 * the first request and memoizing it in the planning context for the rest of the plan.
	 *
	 * The memo matters more than it looks: the index-discovery pass and the per-index pass of one `referenceHaving`
	 * both need the same lookup. Rebuilding it on every call would cost the matching groups' index resolution once per
	 * index - worse than the per-group scan it replaces.
	 *
	 * Callers cannot hand over the same constraint instance twice - `histogramHaving` rewrites itself anew on every
	 * translation - so the memo is keyed by value, see {@link GroupRowLookupKey}.
	 *
	 * @param filterByVisitor visitor providing the planning context and the processing scope
	 * @param entitySchema    schema of the entity owning the reference
	 * @param referenceSchema schema of the reference carrying the group
	 * @param nestedResult    the planned nested query over the target group scopes
	 * @return the lookup, empty when the nested result has no global index
	 */
	@Nonnull
	static GroupRowLookup getGroupRowLookup(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull GlobalIndexAndFormula nestedResult
	) {
		if (nestedResult.globalIndex() == null) {
			return GroupRowLookup.EMPTY;
		}
		return filterByVisitor.getQueryContext().computeOncePerKey(
			new GroupRowLookupKey(
				entitySchema.getName(),
				referenceSchema.getName(),
				Set.copyOf(filterByVisitor.getProcessingScope().getScopes()),
				nestedResult.filter()
			),
			() -> GroupRowLookup.build(
				filterByVisitor, entitySchema, referenceSchema, nestedResult.filter().compute()
			)
		);
	}

	/**
	 * Returns a formula carrying the reduced-index primary keys that can possibly hold a row of one of the groups the
	 * `groupHaving` matched - the candidate set used in the index-discovery phase when every candidate row is
	 * re-evaluated afterwards.
	 *
	 * The type-level index in scope is keyed by referenced entity PKs, so it cannot be asked about groups directly.
	 * The reduced group indexes of the matching groups can: each lists the referenced entities it holds rows for, and
	 * the reduced entity indexes of those targets - every representative variant of them - are a superset of the rows
	 * the group condition can accept. The superset is all this phase promises; the rows are re-examined per index.
	 * Narrowing here is what keeps every later per-index step proportional to the rows of the selected group rather
	 * than to the whole reference family, which a value condition shared by many groups (one attribute holding
	 * widths, heights and weights alike) would otherwise select almost entirely.
	 *
	 * Three rules keep the result identical to the unrestricted one wherever it has to be:
	 *
	 * - the type index is read **first and unconditionally**: a reference not indexed in the scope is represented by
	 *   a throwing stub, and that read is what raises its `ReferenceNotIndexedException`;
	 * - an empty set is {@link EmptyFormula#INSTANCE}, never a {@link ConstantFormula} over an empty bitmap, which that
	 *   class refuses.
	 *
	 * A broad group filter does not need a fallback to the unrestricted set: the union of its targets is built once
	 * per plan and scope ({@link GroupRowLookup#getTargetsInScope(Scope)}), so it costs one pass over the targets the
	 * matching groups hold, and translating it costs what translating the whole family would.
	 *
	 * @param scopeIndex     the {@link ReferencedTypeEntityIndex} currently in the processing scope
	 * @param groupRowLookup the matching groups' reduced group indexes
	 * @return formula yielding the candidate reduced-index PKs
	 */
	@Nonnull
	private static Formula groupNarrowedReducedIndexPksFormula(
		@Nonnull ReferencedTypeEntityIndex scopeIndex,
		@Nonnull GroupRowLookup groupRowLookup
	) {
		if (scopeIndex.getAllReferencedPrimaryKeys().isEmpty()) {
			return EmptyFormula.INSTANCE;
		}
		final PersistentRoaringBitmap targets = groupRowLookup.getTargetsInScope(scopeIndex.getIndexKey().scope());
		return targets.isEmpty() ? EmptyFormula.INSTANCE : reducedIndexPksFormula(scopeIndex, targets);
	}

	/**
	 * Returns a constant formula carrying *all* reduced-index primary keys tracked by the supplied
	 * REFERENCED_ENTITY_TYPE index. Used by {@link GroupHaving} during the reference index-discovery
	 * phase when the returned set is the answer itself (nothing re-examines the rows afterwards): the
	 * type-level index in scope is keyed by referenced entity PKs, so it cannot narrow reduced-index PKs
	 * by group entity PKs. By returning the full set we keep AND-composition with sibling constraints
	 * (EntityHaving, attribute filters) intact.
	 *
	 * @param scopeIndex the {@link ReferencedTypeEntityIndex} currently in the processing scope
	 * @return formula yielding the full bitmap of reduced-index PKs from the index
	 */
	@Nonnull
	private static Formula allReducedIndexPksFormula(@Nonnull ReferencedTypeEntityIndex scopeIndex) {
		final Bitmap allReferenced = scopeIndex.getAllReferencedPrimaryKeys();
		if (allReferenced.isEmpty()) {
			return EmptyFormula.INSTANCE;
		}
		return reducedIndexPksFormula(scopeIndex, RoaringBitmapBackedBitmap.getRoaringBitmap(allReferenced));
	}

	/**
	 * Translates referenced entity PKs into the primary keys of the reduced entity indexes holding their rows.
	 *
	 * @param scopeIndex the {@link ReferencedTypeEntityIndex} currently in the processing scope
	 * @param targets    referenced entity primary keys to translate
	 * @return constant formula over the reduced-index PKs, or {@link EmptyFormula#INSTANCE} when there are none
	 */
	@Nonnull
	private static Formula reducedIndexPksFormula(
		@Nonnull ReferencedTypeEntityIndex scopeIndex,
		@Nonnull PersistentRoaringBitmap targets
	) {
		final Bitmap indexPks = scopeIndex.getIndexPrimaryKeys(targets);
		return indexPks.isEmpty() ? EmptyFormula.INSTANCE : new ConstantFormula(indexPks);
	}

	/**
	 * Key of one {@link GroupRowLookup} in the planning context's value-keyed memo. It identifies everything the
	 * lookup is derived from, so a key rebuilt by a later call hits:
	 *
	 * - the entity type and the reference whose reduced group indexes the lookup holds,
	 * - the processing scopes the group indexes are resolved in,
	 * - the matching groups, by the instance of the nested query's formula - compared by identity, because
	 *   {@link FilterByVisitor#computeOnlyOnce} hands out one instance per set of group global indexes and value-equal
	 *   nested filter. The same instance therefore means the same groups.
	 *
	 * @param entityType     type of the entity owning the reference - the group indexes belong to it
	 * @param referenceName  name of the reference carrying the group
	 * @param scopes         processing scopes the group indexes are resolved in
	 * @param matchingGroups the nested group query planned over its group global indexes, compared by identity
	 */
	record GroupRowLookupKey(
		@Nonnull String entityType,
		@Nonnull String referenceName,
		@Nonnull Set<Scope> scopes,
		@Nonnull Formula matchingGroups
	) {

		@Override
		public boolean equals(Object o) {
			if (this == o) return true;
			if (!(o instanceof GroupRowLookupKey that)) return false;
			return this.matchingGroups == that.matchingGroups &&
				this.entityType.equals(that.entityType) &&
				this.referenceName.equals(that.referenceName) &&
				this.scopes.equals(that.scopes);
		}

		@Override
		public int hashCode() {
			return 31 * Objects.hash(this.entityType, this.referenceName, this.scopes) +
				System.identityHashCode(this.matchingGroups);
		}
	}

	/**
	 * Key of one bucket of reduced group indexes: the scope of the owners and the representative attribute values of
	 * the rows. A reduced entity index with the same scope and representative values holds the very rows the group
	 * indexes of the bucket describe. The values are held as a list so that the key compares them element-wise.
	 *
	 * @param scope                scope of the reduced group indexes in the bucket
	 * @param representativeValues representative attribute values of the rows, compared element-wise
	 */
	private record GroupBucketKey(
		@Nonnull Scope scope,
		@Nonnull List<Serializable> representativeValues
	) {

		/**
		 * Creates the key of the bucket describing the rows held by the passed reduced index.
		 *
		 * @param index a reduced entity or group index
		 * @return key of the bucket its rows belong to
		 */
		@Nonnull
		static GroupBucketKey of(@Nonnull AbstractReducedEntityIndex index) {
			return new GroupBucketKey(
				index.getIndexKey().scope(),
				Arrays.asList(index.getRepresentativeReferenceKey().representativeAttributeValues())
			);
		}
	}

	/**
	 * The reduced group indexes of the groups a `groupHaving` matched, bucketed so that one reduced entity index can
	 * find the group indexes describing its own rows with a single hash lookup.
	 *
	 * A reference row is the tuple `(owner, target, representativeValues, group)`, and a reduced entity index is keyed
	 * by `(referenceName, target, representativeValues)` - so one index holds at most one row per owner. The reduced
	 * **group** index keyed by the same representative values is therefore the one holding that very row, and asking
	 * it which owners reference this index's target answers "whose row *here* carries one of the matching groups"
	 * rather than "who references a matching group at all". That distinction is the whole point: the second question
	 * is cross-row and combines wrongly with sibling constraints and with `not`.
	 *
	 * Built once per plan, it replaces a per-index formula that re-resolved every matching group's indexes and
	 * scanned them at execution time: the cost per reduced entity index is now one lookup per group index in its
	 * bucket - one for the single group a `histogramHaving` selects.
	 */
	static final class GroupRowLookup {
		/**
		 * Lookup of a `groupHaving` whose group collection has no global index in the scope - it matches no group.
		 */
		static final GroupRowLookup EMPTY = new GroupRowLookup(Map.of(), Map.of());
		/**
		 * Reduced group indexes of the matching groups, keyed by the rows they describe.
		 */
		private final Map<GroupBucketKey, List<ReducedGroupEntityIndex>> buckets;
		/**
		 * The same reduced group indexes, keyed by their scope only.
		 */
		private final Map<Scope, List<ReducedGroupEntityIndex>> byScope;
		/**
		 * Union of the referenced entities the group indexes of one scope hold rows for, built on the first request.
		 */
		private final Map<Scope, PersistentRoaringBitmap> targetsByScope = new EnumMap<>(Scope.class);

		/**
		 * Resolves the reduced group indexes of every matching group in the processing scopes and buckets them.
		 *
		 * @param filterByVisitor visitor used to resolve the group indexes
		 * @param entitySchema    schema of the entity owning the reference
		 * @param referenceSchema schema of the reference carrying the group
		 * @param matchingGroups  primary keys of the groups the nested query matched
		 * @return the lookup
		 */
		@Nonnull
		static GroupRowLookup build(
			@Nonnull FilterByVisitor filterByVisitor,
			@Nonnull EntitySchemaContract entitySchema,
			@Nonnull ReferenceSchemaContract referenceSchema,
			@Nonnull Bitmap matchingGroups
		) {
			if (matchingGroups.isEmpty()) {
				return EMPTY;
			}
			final Map<GroupBucketKey, List<ReducedGroupEntityIndex>> buckets = new HashMap<>(16);
			final Map<Scope, List<ReducedGroupEntityIndex>> byScope = new EnumMap<>(Scope.class);
			final OfInt it = matchingGroups.iterator();
			while (it.hasNext()) {
				filterByVisitor
					.getReferencedGroupEntityIndexes(entitySchema, referenceSchema, it.nextInt())
					.filter(ReducedGroupEntityIndex.class::isInstance)
					.map(ReducedGroupEntityIndex.class::cast)
					.forEach(groupIndex -> {
						buckets.computeIfAbsent(GroupBucketKey.of(groupIndex), k -> new ArrayList<>(2))
							.add(groupIndex);
						byScope.computeIfAbsent(groupIndex.getIndexKey().scope(), k -> new ArrayList<>(16))
							.add(groupIndex);
					});
			}
			return new GroupRowLookup(buckets, byScope);
		}

		/**
		 * Creates the lookup over already bucketed group indexes; use {@link #build} or {@link #EMPTY}.
		 *
		 * @param buckets group indexes keyed by the rows they describe
		 * @param byScope the same group indexes keyed by the scope of their owners
		 */
		private GroupRowLookup(
			@Nonnull Map<GroupBucketKey, List<ReducedGroupEntityIndex>> buckets,
			@Nonnull Map<Scope, List<ReducedGroupEntityIndex>> byScope
		) {
			this.buckets = buckets;
			this.byScope = byScope;
		}

		/**
		 * Returns the referenced entities the matching groups hold rows for, among owners living in the passed scope.
		 * The union is built on the first request and kept for the rest of the plan; a scope without group indexes
		 * gets a fresh empty bitmap and nothing is stored, so {@link #EMPTY} is never modified.
		 *
		 * @param scope the scope of the owners
		 * @return referenced entity primary keys, possibly empty
		 */
		@Nonnull
		PersistentRoaringBitmap getTargetsInScope(@Nonnull Scope scope) {
			final List<ReducedGroupEntityIndex> groupIndexes = this.byScope.get(scope);
			if (groupIndexes == null) {
				return RoaringBitmapBackedBitmap.buildWriter().get();
			}
			return this.targetsByScope.computeIfAbsent(
				scope,
				s -> {
					final RoaringBitmapWriter<PersistentRoaringBitmap> writer = RoaringBitmapBackedBitmap.buildWriter();
					for (final ReducedGroupEntityIndex groupIndex : groupIndexes) {
						for (final Integer target : groupIndex.getReferencedEntityPrimaryKeys()) {
							writer.add(target);
						}
					}
					return writer.get();
				}
			);
		}

		/**
		 * Selects the rows of registered single-owner partitions that belong to one of the matching groups - the answer
		 * {@link #createIndexLocalGroupFormula(ReducedEntityIndex)} gives for the reduced entity index of each
		 * partition: the bucket of the row's scope and representative values is looked up, and the row matches when a
		 * group index there lists its only owner for its target.
		 *
		 * Costs one pass over the rows: a registry read of the representative values and a hash lookup each, plus one
		 * bitmap lookup per group index in the bucket - one for the single group a `histogramHaving` selects.
		 *
		 * @param rows the rows answered
		 * @return the constant over the partition primary keys of the matching rows, or {@link EmptyFormula#INSTANCE}
		 */
		@Nonnull
		Formula selectMatchingRows(@Nonnull VirtualPartitionRows rows) {
			if (this.buckets.isEmpty()) {
				return EmptyFormula.INSTANCE;
			}
			final Scope scope = rows.getScope();
			return rows.select(row -> matchesVirtualRow(
				scope, rows.getRepresentativeReferenceKey(row), rows.getOwnerPrimaryKey(row)
			));
		}

		/**
		 * Tells whether the row of a single-owner partition belongs to one of the matching groups.
		 *
		 * @param scope                      the scope of the row
		 * @param representativeReferenceKey the representative reference key of the row's partition
		 * @param ownerPrimaryKey            the only owner of the row
		 * @return TRUE when a group index of the row's bucket lists the owner for the row's target
		 */
		boolean matchesVirtualRow(
			@Nonnull Scope scope,
			@Nonnull RepresentativeReferenceKey representativeReferenceKey,
			int ownerPrimaryKey
		) {
			final List<ReducedGroupEntityIndex> bucket = this.buckets.get(
				new GroupBucketKey(scope, Arrays.asList(representativeReferenceKey.representativeAttributeValues()))
			);
			if (bucket == null) {
				return false;
			}
			final int targetPrimaryKey = representativeReferenceKey.primaryKey();
			for (final ReducedGroupEntityIndex groupIndex : bucket) {
				final Bitmap groupOwners = groupIndex.getOwnerPKsForReferencedEntity(targetPrimaryKey);
				if (groupOwners != null && groupOwners.contains(ownerPrimaryKey)) {
					return true;
				}
			}
			return false;
		}

		/**
		 * Builds the row-exact owner formula contributed by one reduced entity index for a `groupHaving` body: the
		 * owners whose row held by this index belongs to one of the matching groups.
		 *
		 * @param targetIndex the reduced entity index whose rows are being evaluated
		 * @return the tagged owner formula, or {@link EmptyFormula#INSTANCE} when no row of the index is in a matching
		 * group
		 */
		@Nonnull
		Formula createIndexLocalGroupFormula(@Nonnull ReducedEntityIndex targetIndex) {
			final List<ReducedGroupEntityIndex> bucket = this.buckets.get(GroupBucketKey.of(targetIndex));
			if (bucket == null) {
				return EmptyFormula.INSTANCE;
			}
			final int targetPrimaryKey = targetIndex.getReferenceKey().primaryKey();
			final List<Formula> owners = new ArrayList<>(bucket.size());
			for (final ReducedGroupEntityIndex groupIndex : bucket) {
				final Bitmap groupOwners = groupIndex.getOwnerPKsForReferencedEntity(targetPrimaryKey);
				if (groupOwners != null && !groupOwners.isEmpty()) {
					owners.add(new ConstantFormula(groupOwners));
				}
			}
			return switch (owners.size()) {
				case 0 -> EmptyFormula.INSTANCE;
				case 1 -> new IndexTaggedFormula(targetIndex.getPrimaryKey(), owners.getFirst());
				default -> new IndexTaggedFormula(
					targetIndex.getPrimaryKey(), FormulaFactory.or(owners.toArray(Formula[]::new))
				);
			};
		}
	}

	private HavingTranslatorHelper() {
		// utility class
	}

}
