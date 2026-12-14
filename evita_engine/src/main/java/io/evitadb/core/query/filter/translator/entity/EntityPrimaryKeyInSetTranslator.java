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

package io.evitadb.core.query.filter.translator.entity;

import io.evitadb.api.query.filter.EntityPrimaryKeyInSet;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.FormulaPostProcessor;
import io.evitadb.core.query.algebra.attribute.AttributeFormula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.base.OrFormula;
import io.evitadb.core.query.algebra.facet.ScopeContainerFormula;
import io.evitadb.core.query.algebra.reference.IndexTaggedFormula;
import io.evitadb.core.query.algebra.price.termination.PriceWrappingFormula;
import io.evitadb.core.query.algebra.reference.ReferencedEntityIndexPrimaryKeyTranslatingFormula;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FilterByVisitor.ProcessingScope;
import io.evitadb.core.query.filter.VirtualPartitionRows;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.behavioral.FilterInScopeTranslator;
import io.evitadb.dataType.Scope;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.index.AbstractReducedEntityIndex;
import io.evitadb.index.Index;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * This implementation of {@link FilteringConstraintTranslator} converts {@link EntityPrimaryKeyInSet} to
 * {@link AbstractFormula}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class EntityPrimaryKeyInSetTranslator implements FilteringConstraintTranslator<EntityPrimaryKeyInSet> {

	/**
	 * In a check over a reference type index a managed target is resolved only as a collection, so an unknown one is
	 * refused alike, and its global index holding the primary-key superset is not read.
	 */
	@Nonnull
	@Override
	public Formula translate(
		@Nonnull EntityPrimaryKeyInSet entityPrimaryKeyInSet,
		@Nonnull FilterByVisitor filterByVisitor
	) {
		Assert.notNull(filterByVisitor.getSchema(), "Schema must be known!");
		final ProcessingScope<? extends Index<?>> processingScope = filterByVisitor.getProcessingScope();
		final Class<? extends Index<?>> indexType = processingScope.getIndexType();
		// the reference schema is what says we are inside a `referenceHaving` body. The index type alone does
		// not: when index selection picks the reduced-index option for the whole query, a TOP-LEVEL
		// `entityPrimaryKeyInSet` is translated in this very scope while still speaking about owners, and
		// reading it as a referenced-entity constraint there evicts every owner.
		// the guard names the ABSTRACT class deliberately: `ReducedEntityIndex.class.isAssignableFrom(
		// AbstractReducedEntityIndex.class)` is FALSE, so a scope declared with the superclass would be translated
		// as an owner one. Which indexes can actually answer it is decided by the runtime filter below, not by the
		// declared type.
		final boolean referencedEntityConstraint = AbstractReducedEntityIndex.class.isAssignableFrom(indexType) &&
			processingScope.getReferenceSchema() != null;
		final VirtualPartitionRows virtualPartitionRows = processingScope.getVirtualPartitionRows();
		if (virtualPartitionRows != null) {
			// rows of single-owner partitions answered exactly: the reduced entity index of such a partition compares
			// the target it stores, whether or not the managed target exists, so the rows are compared the same way -
			// the type-level answer below drops a missing target and would turn `not(...)` of it into a match
			return translateForVirtualPartitionRows(entityPrimaryKeyInSet.getPrimaryKeys(), virtualPartitionRows);
		}
		// inside that body the post processor would never run: `ReferenceHavingTranslator` rebuilds the body
		// from the formulas collected on its isolated level and never calls `getFormulaAndClear()`, so the map
		// this registers into is discarded together with the scope. Nor would it have anything to correct there -
		// the branch below emits owner sets read out of the indexes themselves, never the requested keys.
		if (!referencedEntityConstraint) {
			filterByVisitor.registerFormulaPostProcessorAfter(
				SuperSetMatchingPostProcessor.class,
				() -> new SuperSetMatchingPostProcessor(filterByVisitor),
				FilterInScopeTranslator.InScopeFormulaPostProcessor.class
			);
		}

		final int[] primaryKeys = entityPrimaryKeyInSet.getPrimaryKeys();
		if (ArrayUtils.isEmpty(primaryKeys)) {
			return EmptyFormula.INSTANCE;
		} else {
			final ConstantFormula standardResult = new ConstantFormula(
				new BaseBitmap(primaryKeys)
			);
			if (indexType == ReferencedTypeEntityIndex.class) {
				return FormulaFactory.or(
					processingScope
						.getIndexStream()
						.map(ReferencedTypeEntityIndex.class::cast)
						.map(it -> {
							final ReferenceSchemaContract refSchema = Objects.requireNonNull(
								processingScope.getReferenceSchema()
							);
							final boolean isGroupIndex =
								it.getIndexKey().type() == EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE;
							final String targetEntityType = isGroupIndex
								? Objects.requireNonNull(refSchema.getReferencedGroupType())
								: refSchema.getReferencedEntityType();
							final boolean isTargetManaged = isGroupIndex
								? refSchema.isReferencedGroupTypeManaged()
								: refSchema.isReferencedEntityTypeManaged();
							return new ReferencedEntityIndexPrimaryKeyTranslatingFormula(
								refSchema,
								targetEntityType,
								isTargetManaged,
								filterByVisitor.isConstraintCheckOnly() ?
									(type, scope) -> {
										filterByVisitor.getEntityCollectionOrThrowException(
											type, "access entity index"
										);
										return Optional.empty();
									} :
									filterByVisitor::getGlobalEntityIndexIfExists,
								it,
								standardResult,
								processingScope.getReferencedEntityExpansionFunction()
							);
						})
						.toArray(Formula[]::new)
				);
			} else if (referencedEntityConstraint) {
				// inside a `referenceHaving` body the constraint speaks about the REFERENCED entity, and each
				// reduced index carries exactly one referenced entity primary key - so the constraint is a constant
				// per index: either the whole index matches, or none of it does. Emitting the owner sets of the
				// matching indexes keeps the constraint row-scoped and lets `or` / `not` combine it correctly.
				final Set<Integer> requestedPrimaryKeys = Arrays.stream(primaryKeys)
					.boxed()
					.collect(Collectors.toSet());
				// no prefetch alternative is attached here, and none is needed. `isPrefetchPossible()` is
				// `scope.size() == 1`, and reaching this branch at all means a scope was pushed for the
				// `referenceHaving` body - so it is false by construction and an alternative guarded on it could
				// never be reached. Nor would it have anything to contribute: the reduced index family is
				// populated on every plan, so the formula above answers this constraint on the prefetch plan too.
				return FormulaFactory.or(
					processingScope
						.getIndexStream()
						// a group reduced index is keyed by the GROUP, so its reference key answers a different
						// question than the one asked here and it contributes nothing rather than a wrong match
						.filter(ReducedEntityIndex.class::isInstance)
						.map(ReducedEntityIndex.class::cast)
						.filter(it -> requestedPrimaryKeys.contains(it.getReferenceKey().primaryKey()))
						.map(it -> {
							final Formula allOwners = it.getAllPrimaryKeysFormula();
							// this leaf is assembled here rather than through `FilterByVisitor#applyOnIndexes`, so
							// nothing tags it on the way out and it has to tag itself. An untagged leaf under a
							// `not` is complemented against every index at once, which answers "this owner
							// references none of them" instead of "this owner holds a row referencing none of
							// them" - the per-owner reading rather than the row-scoped one.
							return allOwners instanceof EmptyFormula ?
								allOwners : new IndexTaggedFormula(it.getPrimaryKey(), allOwners);
						})
						.toArray(Formula[]::new)
				);
			} else {
				return standardResult;
			}
		}
	}

	/**
	 * Selects the rows of registered single-owner partitions whose target is one of the requested primary keys - the
	 * answer the reduced entity index of each partition gives, which compares the target it stores. Iterates the
	 * smaller side: the rows, each looked up in the requested keys, or the requested keys, each translated into the
	 * partitions of its target by the type index and intersected with the rows.
	 *
	 * @param requestedPrimaryKeys the requested target primary keys
	 * @param rows                 the rows answered
	 * @return the constant over the partition primary keys of the matching rows, or {@link EmptyFormula#INSTANCE}
	 */
	@Nonnull
	private static Formula translateForVirtualPartitionRows(
		@Nonnull int[] requestedPrimaryKeys,
		@Nonnull VirtualPartitionRows rows
	) {
		if (ArrayUtils.isEmpty(requestedPrimaryKeys)) {
			return EmptyFormula.INSTANCE;
		}
		final PersistentRoaringBitmap requested = PersistentRoaringBitmap.bitmapOf(requestedPrimaryKeys);
		if (requested.getCardinality() < rows.size()) {
			// few requested targets - their partitions come from the type index, which holds every partition of
			// a target
			final PersistentRoaringBitmap matching = PersistentRoaringBitmap.and(
				RoaringBitmapBackedBitmap.getRoaringBitmap(rows.getTypeIndex().getIndexPrimaryKeys(requested)),
				RoaringBitmapBackedBitmap.getRoaringBitmap(rows.getPartitionPrimaryKeys())
			);
			return matching.isEmpty() ? EmptyFormula.INSTANCE : new ConstantFormula(new BaseBitmap(matching));
		}
		return rows.select(row -> requested.contains(rows.getTargetPrimaryKey(row)));
	}

	/**
	 * This post processor will merge the result formula with super set formulas if the index is not queried by other
	 * constraints. If we don't do this, the formula may return primary keys that are not part of the index, just
	 * because they were part of the input filtering constraint. Consider query:
	 *
	 * filterBy: entityPrimaryKeyInSet(1, 2, 3)
	 *
	 * applied on index containing primary keys:
	 *
	 * [100, 200, 300]
	 *
	 * In this situation the result formula should be empty and not [1, 2, 3] as it would be without this post processor.
	 */
	@RequiredArgsConstructor
	public static class SuperSetMatchingPostProcessor implements FormulaPostProcessor {
		/**
		 * The filter by visitor that is used to process the formula.
		 */
		protected final FilterByVisitor filterByVisitor;
		/**
		 * Flag that signalizes {@link #visit(Formula)} happens in conjunctive scope.
		 */
		protected boolean conjunctiveScope = true;
		/**
		 * Flag that signalizes that the target index is queried by other formulas in the conjunctive scope.
		 */
		protected boolean targetIndexQueriedByOtherConstraints = false;
		/**
		 * Contains the root of the final formula.
		 */
		private Formula resultFormula;

		@Nonnull
		@Override
		public Formula getPostProcessedFormula() {
			// if the index is queried by other constraints, we don't need to merge the super set formulas
			// because it's already more constrained than the super set
			if (this.targetIndexQueriedByOtherConstraints) {
				return this.resultFormula;
			} else if (this.resultFormula instanceof ScopeContainerFormula scf) {
				// if the result formula is a scope container, we need to merge the super set formula with the inner formula
				return FormulaFactory.and(
					this.filterByVisitor.getSuperSetFormula(scf.getScope()),
					scf
				);
			} else if (this.resultFormula instanceof OrFormula of &&
				of.getInnerFormulas().length > 0 &&
				Arrays.stream(of.getInnerFormulas()).allMatch(ScopeContainerFormula.class::isInstance)
			) {
				// if the result formula is an OR formula containing only scope containers,
				// we need to merge their respective super set formulas with the inner formulas
				return FormulaFactory.or(
					Arrays.stream(of.getInnerFormulas())
						.map(ScopeContainerFormula.class::cast)
						.map(scf -> FormulaFactory.and(
							this.filterByVisitor.getSuperSetFormula(scf.getScope()),
							scf
						))
						.toArray(Formula[]::new)
				);
			} else {
				// if the index is not queried by other constraints, we need to merge the super set formulas
				final Set<Scope> scopesNotCovered = EnumSet.noneOf(Scope.class);
				scopesNotCovered.addAll(this.filterByVisitor.getQueryContext().getScopes());
				final Set<Scope> scopesCoveredByIndexes = this.filterByVisitor.getEntityIndexStream()
					.map(it -> it.getIndexKey().scope())
					.collect(Collectors.toCollection(() -> EnumSet.noneOf(Scope.class)));
				final Formula superSetFormula;
				scopesNotCovered.removeAll(scopesCoveredByIndexes);
				// if all scopes are covered by indexes, we can use the super set formula directly
				if (scopesNotCovered.isEmpty()) {
					superSetFormula = this.filterByVisitor.getSuperSetFormula();
				} else {
					// otherwise, we need to combine it with the super set formula that covers particular scope
					superSetFormula = FormulaFactory.or(
						Stream.concat(
							Stream.of(this.filterByVisitor.getSuperSetFormula()),
							scopesNotCovered.stream()
								.map(this.filterByVisitor::getSuperSetFormula)
						).toArray(Formula[]::new)
					);
				}
				return FormulaFactory.and(
					superSetFormula,
					this.resultFormula
				);
			}
		}

		@Override
		public void visit(@Nonnull Formula formula) {
			// if the result formula is not set yet, set it to the current formula and return
			if (this.resultFormula == null) {
				this.resultFormula = formula;
			}

			final boolean formerConjunctiveScope = this.conjunctiveScope;
			try {
				if (!FilterByVisitor.isConjunctiveFormula(formula.getClass())) {
					this.conjunctiveScope = false;
				}
				if (formula instanceof final AttributeFormula attributeFormula) {
					this.targetIndexQueriedByOtherConstraints = this.targetIndexQueriedByOtherConstraints ||
						(!attributeFormula.isTargetsGlobalAttribute() && this.conjunctiveScope);
				} else if (formula instanceof PriceWrappingFormula) {
					this.targetIndexQueriedByOtherConstraints = this.targetIndexQueriedByOtherConstraints ||
						this.conjunctiveScope;
				}
				for (Formula innerFormula : formula.getInnerFormulas()) {
					innerFormula.accept(this);
				}
			} finally {
				this.conjunctiveScope = formerConjunctiveScope;
			}
		}

	}
}
