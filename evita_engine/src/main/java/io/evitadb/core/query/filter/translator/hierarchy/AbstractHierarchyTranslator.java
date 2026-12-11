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

package io.evitadb.core.query.filter.translator.hierarchy;

import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.ConstraintContainer;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.HierarchyFilterConstraint;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.core.exception.ReferenceNotIndexedException;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.FormulaPostProcessor;
import io.evitadb.core.query.algebra.attribute.AttributeFormula;
import io.evitadb.core.query.algebra.hierarchy.HierarchyFormula;
import io.evitadb.core.query.algebra.locale.LocaleFormula;
import io.evitadb.core.query.algebra.price.termination.PriceWrappingFormula;
import io.evitadb.core.query.algebra.utils.visitor.FormulaCloner;
import io.evitadb.core.query.common.translator.SelfTraversingTranslator;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.SplitTargetPartitions;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.reference.HavingTranslatorHelper;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.dataType.Scope;
import io.evitadb.index.hierarchy.predicate.FilteringFormulaHierarchyEntityPredicate;
import io.evitadb.index.hierarchy.predicate.HierarchyFilteringPredicate;
import io.evitadb.index.usage.SchemaCapabilityUsage;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.*;

/**
 * Abstract super class for hierarchy query translators containing the shared logic.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public abstract class AbstractHierarchyTranslator<T extends FilterConstraint> implements FilteringConstraintTranslator<T>, SelfTraversingTranslator {

	/**
	 * Resolves the reference leading to the hierarchy. A schema-only translation takes over the reference index
	 * prerequisite normally checked by index selection, before it translates the hierarchy's node filters.
	 *
	 * @param constraint hierarchy constraint naming the reference, if any
	 * @param entitySchema schema of the entity that declares the reference
	 * @param checkOnly whether index selection is bypassed for the check
	 * @param scope scope in which the hierarchy is searched
	 * @return the reference schema, NULL for a hierarchy of the queried entity itself
	 * @throws ReferenceNotIndexedException when a managed hierarchy reference has no index in the checked scope
	 */
	@Nullable
	protected static ReferenceSchemaContract resolveHierarchyReferenceSchema(
		@Nonnull HierarchyFilterConstraint constraint,
		@Nonnull EntitySchemaContract entitySchema,
		boolean checkOnly,
		@Nonnull Scope scope
	) {
		final ReferenceSchemaContract referenceSchema = constraint.getReferenceName()
			.map(entitySchema::getReferenceOrThrowException)
			.orElse(null);
		if (checkOnly && referenceSchema != null && referenceSchema.isReferencedEntityTypeManaged() &&
			!referenceSchema.isIndexedInScope(scope)) {
			throw new ReferenceNotIndexedException(referenceSchema.getName(), entitySchema, scope);
		}
		return referenceSchema;
	}

	/**
	 * Encodes the processing scopes as an additional cache key of
	 * {@link QueryPlanningContext#computeOnlyOnce(java.util.List, FilterConstraint, Supplier, long...)}.
	 *
	 * The memoized computation registers the roots and the node visibility of the constraint for the processing
	 * scopes it runs in, and its result depends on them too, so a computation for one scope set must never be answered
	 * from the cache of another - it would leave its own scope set unregistered. Both hierarchy translators compute
	 * one scope at a time over that scope's global index, so the key carries a single scope: an occurrence in
	 * `inScope(LIVE, ...)` and the live part of a top-level occurrence over both scopes share one computation, which is
	 * correct, because they are the same one.
	 *
	 * @param scopes the processing scopes of the translated occurrence
	 * @return a positive key, one bit per scope
	 */
	protected static long scopesCacheKey(@Nonnull Set<Scope> scopes) {
		long key = 0L;
		for (final Scope scope : scopes) {
			key |= 1L << scope.ordinal();
		}
		return key;
	}

	/**
	 * Resolves the own locale opinion of a hierarchy level - of its parent filter, its specifications and the filters
	 * below them up to the next level boundary. The hierarchy constraint itself starts the level, so resolving it
	 * directly would stop at its own root; its children and additional children are resolved as one level instead.
	 *
	 * @param hierarchyConstraint the `hierarchyWithin` or `hierarchyWithinRoot` constraint
	 * @return the level's own locale, NULL when the level names none
	 */
	@Nullable
	protected static Locale resolveHierarchyLocale(@Nonnull ConstraintContainer<?> hierarchyConstraint) {
		return QueryUtils.resolveLocale(new FilterBy(
			Stream.concat(
				Arrays.stream(hierarchyConstraint.getChildren()),
				Arrays.stream(hierarchyConstraint.getAdditionalChildren())
			).map(FilterConstraint.class::cast).toArray(FilterConstraint[]::new)
		));
	}

	/**
	 * Creates a hierarchy exclusion predicate if the exclusion filter is defined and stores it to
	 * {@link QueryPlanningContext} for later use, under the constraint that declared it - the requirement phase
	 * asks for the visibility of the hierarchy it describes, never for whatever a sibling constraint declared.
	 * All parent and specification filters of the hierarchy level share its resolved locale. A schema check
	 * translates the node filters without publishing a predicate to subsequent data planners.
	 *
	 * @param hierarchyFilterConstraint constraint declaring the node filters
	 * @param parentPks keys of the parent nodes, NULL when checking the filters without a tree
	 * @param queryContext context carrying the hierarchy's capability requests
	 * @param requestedScopes scopes of the searched tree
	 * @param havingFilter conditions applied to nodes
	 * @param havingAnyFilter conditions that a node or its descendant must meet
	 * @param exclusionFilter conditions excluding nodes
	 * @param referenceSchema reference leading to the tree, NULL for the queried entity's own tree
	 * @return the node predicate, NULL when there are no node filters
	 */
	@Nullable
	protected static HierarchyFilteringPredicate createAndStoreHavingPredicate(
		@Nonnull HierarchyFilterConstraint hierarchyFilterConstraint,
		@Nullable int[] parentPks,
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull Set<Scope> requestedScopes,
		@Nonnull FilterConstraint[] havingFilter,
		@Nonnull FilterConstraint[] havingAnyFilter,
		@Nonnull FilterConstraint[] exclusionFilter,
		@Nullable ReferenceSchemaContract referenceSchema
	) {
		final boolean havingPresent = Arrays.stream(havingFilter).anyMatch(Constraint::isApplicable);
		final boolean havingAnyPresent = Arrays.stream(havingAnyFilter).anyMatch(Constraint::isApplicable);
		final boolean exclusionPresent = Arrays.stream(exclusionFilter).anyMatch(Constraint::isApplicable);

		if (!(exclusionPresent || havingPresent || havingAnyPresent)) {
			return null;
		} else {
			final FilterBy nodeFilter;
			if (havingPresent && exclusionPresent) {
				nodeFilter = filterBy(and(or(entityPrimaryKeyInSet(parentPks), and(havingFilter)), not(and(exclusionFilter))));
			} else if (havingPresent) {
				nodeFilter = filterBy(or(entityPrimaryKeyInSet(parentPks), and(havingFilter)));
			} else if (exclusionPresent) {
				nodeFilter = filterBy(not(and(exclusionFilter)));
			} else {
				nodeFilter = null;
			}

			final QueryPlanningContext hierarchyContext = queryContext.getContextInLocale(
				queryContext.getEntityType(), null,
				resolveHierarchyLocale((ConstraintContainer<?>) hierarchyFilterConstraint), requestedScopes,
				"resolve hierarchy locale"
			);
			final HierarchyFilteringPredicate predicate = new FilteringFormulaHierarchyEntityPredicate(
				parentPks,
				hierarchyContext,
				requestedScopes,
				nodeFilter,
				havingAnyPresent ? filterBy(havingAnyFilter) : null,
				referenceSchema
			);

			if (hierarchyContext != queryContext) {
				for (final SchemaCapabilityUsage capability : hierarchyContext.drainRequestedCapabilities()) {
					queryContext.registerRequestedCapability(capability);
				}
			}

			if (!queryContext.isConstraintCheckOnly()) {
				queryContext.setHierarchyHavingPredicate(hierarchyFilterConstraint, requestedScopes, predicate);
			}
			return predicate;
		}
	}

	/**
	 * Method creates a formula producing primary keys that are part of the requested `hierarchyWithinConstraint`.
	 * It favorites the already resolved target index set connected with the constraint, but if such is missing it
	 * computes the set using provided `hierarchyNodesFormulaSupplier`.
	 *
	 * The target index set is missing whenever the constraint was not visited by
	 * {@link io.evitadb.core.query.indexSelection.IndexSelectionVisitor} - it descends only through conjunctions, so
	 * a hierarchy constraint nested in `or` or `not` always lands on the computed branch. Both branches must produce
	 * the same formula, which is why the computed one resolves the reduced indexes exactly the way the index
	 * selection does: from the queried entity schema and the reference the constraint itself names, for every node
	 * the constraint selects in any processing scope's tree and in every processing scope.
	 *
	 * Both branches read the partitions of the nodes split by representation (see {@link SplitTargetPartitions}): the
	 * owners of the materialized partitions are OR'ed with one constant over the owners of all the registered
	 * single-owner partitions of the nodes, which the query reads out of the registry rather than resolving them.
	 *
	 * A schema-only check requires the reference's entity index component in each affected scope and skips
	 * partition resolution.
	 *
	 * @param hierarchyWithinConstraint hierarchy constraint selecting the nodes
	 * @param filterByVisitor visitor supplying the owner schema and processing scopes
	 * @param hierarchyNodesFormulaSupplier nodes selected over data, used when there is no index alternative
	 * @return the formula for the owners referencing selected nodes, empty in check mode
	 */
	@Nonnull
	protected static Formula createFormulaForReferencingEntities(
		@Nonnull HierarchyFilterConstraint hierarchyWithinConstraint,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull Supplier<Formula> hierarchyNodesFormulaSupplier
	) {
		final String referenceName = hierarchyWithinConstraint.getReferenceName().orElseThrow();
		// the constraint names its own reference, and the queried schema is the one that has to declare it - the
		// processing scope carries a reference schema only inside `referenceHaving`, which is neither this reference
		// nor a requirement of this constraint
		final EntitySchemaContract entitySchema = filterByVisitor.getSchema();
		final ReferenceSchemaContract referenceSchema = entitySchema.getReferenceOrThrowException(referenceName);
		if (filterByVisitor.isConstraintCheckOnly()) {
			final Set<Scope> scopes = filterByVisitor.getProcessingScope().getScopes();
			final Set<Scope> queryScopes = filterByVisitor.getQueryContext().getScopes();
			for (final Scope scope : scopes.isEmpty() ? EnumSet.of(Scope.DEFAULT_SCOPE) : scopes) {
				HavingTranslatorHelper.assertEntityComponentIndexed(entitySchema, referenceSchema, scope, queryScopes);
			}
			return EmptyFormula.INSTANCE;
		}
		final TargetIndexes<?> targetIndexes = filterByVisitor.findTargetIndexSet(hierarchyWithinConstraint);
		if (targetIndexes == null) {
			final Formula hierarchyNodesFormula = hierarchyNodesFormulaSupplier.get();
			// the nodes of every processing scope's tree, each paired with the owners of every processing scope
			return filterByVisitor
				.getReferencedEntityPartitions(entitySchema, referenceSchema, hierarchyNodesFormula.compute())
				.createOwnersFormula(null);
		} else {
			// only the hierarchy option of index selection represents a hierarchy constraint, and it always carries the
			// partitions of its nodes split by representation
			final SplitTargetPartitions splitTargetPartitions = targetIndexes.getSplitTargetPartitions();
			Assert.isPremiseValid(
				splitTargetPartitions != null,
				() -> "The target index set `" + targetIndexes + "` of `" + hierarchyWithinConstraint +
					"` carries no split partitions of its hierarchy nodes!"
			);
			// the exclusion was already evaluated when the partitions of the nodes were split
			return splitTargetPartitions.createOwnersFormula(null);
		}
	}

	/**
	 * This class postprocess the created {@link Formula} filtering tree and removes the {@link LocaleFormula} in case
	 * an {@link AttributeFormula} that uses the localized attribute index is indexed in the filtering conjunction tree.
	 * This will remove necessity to process AND conjunction with rather large index with all localized entity primary
	 * keys.
	 */
	protected static class HierarchyOptimizingPostProcessor extends FormulaCloner implements FormulaPostProcessor {
		/**
		 * Flag that signalizes {@link #visit(Formula)} happens in conjunctive scope.
		 */
		protected boolean conjunctiveScope = true;
		/**
		 * Reference to the original unchanged {@link Formula}.
		 */
		private Formula originalFormula;
		/**
		 * Flag that signalizes that formula targeting reduced index was found in conjunctive scope.
		 */
		private boolean formulaTargetingReducedIndex;

		public HierarchyOptimizingPostProcessor() {
			super(
				(formulaCloner, formula) -> {
					final HierarchyOptimizingPostProcessor clonerInstance = (HierarchyOptimizingPostProcessor) formulaCloner;
					if (clonerInstance.originalFormula == null) {
						clonerInstance.originalFormula = formula;
					}
					if (formula instanceof final AttributeFormula attributeFormula) {
						clonerInstance.formulaTargetingReducedIndex = clonerInstance.formulaTargetingReducedIndex ||
							(!attributeFormula.isTargetsGlobalAttribute() && clonerInstance.conjunctiveScope);
					} else if (formula instanceof PriceWrappingFormula) {
						clonerInstance.formulaTargetingReducedIndex = clonerInstance.formulaTargetingReducedIndex ||
							clonerInstance.conjunctiveScope;
					} else if (formula instanceof HierarchyFormula && clonerInstance.conjunctiveScope) {
						// skip this formula
						return null;
					}
					// include the formula
					return formula;
				}
			);
		}

		@Override
		public void visit(@Nonnull Formula formula) {
			final boolean formerConjunctiveScope = this.conjunctiveScope;
			try {
				if (!FilterByVisitor.isConjunctiveFormula(formula.getClass())) {
					this.conjunctiveScope = false;
				}
				super.visit(formula);
			} finally {
				this.conjunctiveScope = formerConjunctiveScope;
			}
		}

		@Nonnull
		@Override
		public Formula getPostProcessedFormula() {
			return this.formulaTargetingReducedIndex ?
				getResultClone() : this.originalFormula;
		}

	}

}
