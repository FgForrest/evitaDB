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

package io.evitadb.core.query.filter.translator.facet;

import com.carrotsearch.hppc.IntHashSet;
import com.carrotsearch.hppc.IntSet;
import io.evitadb.api.exception.EntityIsNotHierarchicalException;
import io.evitadb.api.exception.EntityNotManagedException;
import io.evitadb.api.query.ConstraintContainer;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.filter.*;
import io.evitadb.api.query.require.FacetRelationType;
import io.evitadb.api.query.visitor.ConstraintCloneVisitor;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.ElementKind;
import io.evitadb.core.exception.HierarchyNotIndexedException;
import io.evitadb.core.exception.ReferenceNotFacetedException;
import io.evitadb.core.query.QueryPlanner.EnclosingContainerRelation;
import io.evitadb.core.query.QueryPlanner.FutureNotFormula;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.base.NotFormula;
import io.evitadb.core.query.algebra.base.OrFormula;
import io.evitadb.core.query.algebra.facet.CombinedFacetFormula;
import io.evitadb.core.query.algebra.facet.FacetGroupAndFormula;
import io.evitadb.core.query.algebra.facet.FacetGroupFormula;
import io.evitadb.core.query.algebra.facet.FacetGroupFormulaFactory;
import io.evitadb.core.query.algebra.facet.FacetGroupOrFormula;
import io.evitadb.core.query.algebra.facet.FacetHavingFormula;
import io.evitadb.core.query.algebra.facet.FacetLocaleFormula;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.common.translator.SelfTraversingTranslator;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FilterByVisitor.ProcessingScope;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.hierarchy.HierarchyWithinTranslator;
import io.evitadb.core.query.filter.translator.reference.HavingTranslatorHelper;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.Index;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PrimitiveIterator.OfInt;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.FacetGroupRelationLevel.WITH_DIFFERENT_FACETS_IN_GROUP;
import static io.evitadb.api.query.require.FacetGroupRelationLevel.WITH_DIFFERENT_GROUPS;
import static io.evitadb.utils.Assert.isTrue;
import static java.util.Optional.ofNullable;

/**
 * This implementation of {@link FilteringConstraintTranslator} converts {@link FacetHaving} to {@link AbstractFormula}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class FacetHavingTranslator implements FilteringConstraintTranslator<FacetHaving>, SelfTraversingTranslator {

	/**
	 * Isolates and processes filtering constraints related to facet filtering for hierarchical and non-hierarchical references.
	 * The method identifies inclusion and exclusion constraints specific to hierarchical facet references and ensures that references
	 * are properly validated and managed within the given processing scope.
	 *
	 * In check mode it retains the node filter for schema validation without looking up hierarchy indexes.
	 *
	 * @param filterByVisitor an instance of {@link FilterByVisitor} used for schema and processing scope management
	 * @param children        an array of {@link FilterConstraint} objects representing the constraints to be processed
	 * @param referenceSchema a {@link ReferenceSchemaContract} representing the reference schema to validate
	 * @return a {@link FacetFiltering} object bundling the main filtering constraint, and optional hierarchy inclusion/exclusion constraints
	 */
	@Nonnull
	private static FacetFiltering isolateFilteringConstraints(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull FilterConstraint[] children,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Set<Scope> scopes
	) {
		if (children.length == 1 && children[0] instanceof And and) {
			// if the only child is AND, we can use it directly
			return isolateFilteringConstraints(filterByVisitor, and.getChildren(), referenceSchema, scopes);
		} else {
			HierarchyHaving hierarchyIncludeConstraint = null;
			HierarchyExcluding hierarchyExcludeConstraint = null;
			IntSet excludedIndexes = null;
			EntitySchemaContract targetSchema = null;
			boolean isHierarchical = false;
			for (int i = 0; i < children.length; i++) {
				FilterConstraint child = children[i];
				if (child instanceof FacetIncludingChildren fic) {
					hierarchyIncludeConstraint = having(fic.getChildren());
					if (excludedIndexes == null) {
						targetSchema = assertReferenceIsHierarchical(filterByVisitor, referenceSchema, scopes);
						excludedIndexes = new IntHashSet(2);
						isHierarchical = true;
					}
					excludedIndexes.add(i);
				} else if (child instanceof FacetIncludingChildrenExcept fic) {
					hierarchyExcludeConstraint = excluding(fic.getChildren());
					if (excludedIndexes == null) {
						targetSchema = assertReferenceIsHierarchical(filterByVisitor, referenceSchema, scopes);
						excludedIndexes = new IntHashSet(2);
						isHierarchical = true;
					}
					excludedIndexes.add(i);
				}
			}

			final FilterBy mainFiltering = excludedIndexes == null ?
				new FilterBy(children) : createCopyExcludingIndexes(children, excludedIndexes);

			Assert.isTrue(
				mainFiltering.getChildrenCount() > 0,
				() -> "FacetHaving must contain at least one filter constraint!"
			);

			if (filterByVisitor.isConstraintCheckOnly()) {
				final FilterBy hierarchyNodeFilter = filterBy(
					hierarchyIncludeConstraint == null ? null : and(hierarchyIncludeConstraint.getFiltering()),
					hierarchyExcludeConstraint == null ? null : not(and(hierarchyExcludeConstraint.getFiltering()))
				);
				return new FacetFiltering(mainFiltering, null, targetSchema, null, hierarchyNodeFilter);
			}

			final HierarchySpecificationFilterConstraint[] hierarchyConstraints = Stream.of(
					(HierarchySpecificationFilterConstraint) hierarchyIncludeConstraint,
					hierarchyExcludeConstraint
				)
				.filter(Objects::nonNull)
				.toArray(HierarchySpecificationFilterConstraint[]::new);
			return new FacetFiltering(
				mainFiltering,
				isHierarchical ?
					parentNodeIds -> hierarchyWithin(
						referenceSchema.getName(),
						entityPrimaryKeyInSet(parentNodeIds),
						hierarchyConstraints
					) : null,
				targetSchema,
				// the target indexes serve the children expansion only - looking them up for any other facet would
				// fail for a referenced entity type evitaDB does not manage, which has no collection to look into
				isHierarchical ?
					scopes.stream()
						.map(scope -> filterByVisitor.getGlobalEntityIndexIfExists(referenceSchema.getReferencedEntityType(), scope))
						.filter(Optional::isPresent)
						.map(Optional::get)
						.toArray(EntityIndex[]::new) :
					null,
				null
			);
		}
	}

	/**
	 * Ensures that the provided reference is hierarchical and properly indexed in the given processing scope.
	 * This method verifies that:
	 *
	 * 1. The reference is associated with an entity type that is managed.
	 * 2. The referenced entity schema supports hierarchy.
	 * 3. The hierarchy is indexed in each scope of the current processing scope.
	 *
	 * @param filterByVisitor an instance of {@link FilterByVisitor} used for retrieving schemas and processing scopes
	 * @param referenceSchema a {@link ReferenceSchemaContract} representing the reference to validate
	 * @throws EntityIsNotHierarchicalException if the referenced entity is not hierarchical or its type is not managed
	 * @throws HierarchyNotIndexedException     if the hierarchy is not indexed in the currently used scopes
	 */
	@Nonnull
	private static EntitySchemaContract assertReferenceIsHierarchical(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Set<Scope> scopes
	) {
		Assert.isTrue(
			referenceSchema.isReferencedEntityTypeManaged(),
			() -> new EntityIsNotHierarchicalException(referenceSchema.getName(), referenceSchema.getReferencedEntityType())
		);

		final EntitySchemaContract referencedEntitySchema = filterByVisitor.getSchema(referenceSchema.getReferencedEntityType());
		Assert.isTrue(
			referencedEntitySchema.isWithHierarchy(),
			() -> new EntityIsNotHierarchicalException(referenceSchema.getName(), referenceSchema.getReferencedEntityType())
		);

		// verify the hierarchy is indexed in currently used scopes
		scopes.forEach(
			scope -> Assert.isTrue(
				referencedEntitySchema.isHierarchyIndexedInScope(scope),
				() -> new HierarchyNotIndexedException(referencedEntitySchema, scope)
			)
		);

		return referencedEntitySchema;
	}

	/**
	 * Creates a new array of {@link FilterConstraint} objects, excluding the elements at specified indexes.
	 * The method iterates through the input array and omits elements whose indexes are contained in the provided set.
	 *
	 * @param children        an array of {@link FilterConstraint} objects to process
	 * @param excludedIndexes a set of indexes that should be excluded from the resulting array
	 * @return a new array of {@link FilterConstraint} objects, excluding the elements at the specified indexes
	 */
	@Nonnull
	private static FilterBy createCopyExcludingIndexes(@Nonnull FilterConstraint[] children, @Nonnull IntSet excludedIndexes) {
		final FilterConstraint[] result = new FilterConstraint[children.length - excludedIndexes.size()];
		int resultIndex = 0;
		for (int i = 0; i < children.length; i++) {
			if (!excludedIndexes.contains(i)) {
				result[resultIndex++] = children[i];
			}
		}
		return new FilterBy(result);
	}

	/**
	 * In a check the facet filter is translated over empty stand-ins and the hierarchy node filter of the facets is
	 * checked against the target schema, so the query is refused and asks for capabilities as it does over data, but
	 * {@link EmptyFormula} is returned without reading a facet index.
	 */
	@Nonnull
	@Override
	public Formula translate(@Nonnull FacetHaving facetHaving, @Nonnull FilterByVisitor filterByVisitor) {
		final ProcessingScope<? extends Index<?>> processingScope = filterByVisitor.getProcessingScope();
		final EntitySchemaContract entitySchema = processingScope.getEntitySchemaOrThrowException();
		final ReferenceSchemaContract referenceSchema = entitySchema.getReferenceOrThrowException(facetHaving.getReferenceName());
		final Set<Scope> scopes = processingScope.getScopes();
		isTrue(
			scopes.stream().anyMatch(referenceSchema::isFacetedInScope),
			() -> new ReferenceNotFacetedException(facetHaving.getReferenceName(), entitySchema)
		);
		// past the assertion, so the count means "a query depended on `faceted()` being on" - dropping the flag would
		// make this query invalid rather than merely slower, which is what the reading is for. Recorded per scope
		// rather than for the whole requested set, because the assertion above only demands *one* of the named scopes
		// declare the flag: filing the rest would mint rows in scopes where no facet index exists and no write can
		// ever file a matching maintenance count, which reads as "nothing maintains this" about a flag that is simply
		// not declared there
		for (final Scope scope : scopes) {
			if (referenceSchema.isFacetedInScope(scope)) {
				filterByVisitor.getQueryContext().recordRequestedCapability(
					entitySchema, null, ElementKind.REFERENCE, referenceSchema.getName(),
					Capability.FACETED, scope
				);
			}
		}

		// the facets of a referenced entity type evitaDB does not manage can be selected only by what the owning
		// entities store about them - the primary keys and the reference attributes; the data of the facet entities
		// themselves is not there to be asked about
		if (!referenceSchema.isReferencedEntityTypeManaged() &&
			!QueryUtils.findConstraints(
				facetHaving, EntityHaving.class, SeparateEntityScopeContainer.class
			).isEmpty()) {
			throw new EntityNotManagedException(referenceSchema.getReferencedEntityType());
		}

		// a facet is chosen by what its reference rows hold, never by searching their words - the walk stops at every
		// container that leaves the reference scope, so `entityHaving` / `groupHaving` still search the facet entity
		// or its group, and `includingChildren` / `includingChildrenExcept` the children of a hierarchical facet
		isTrue(
			QueryUtils.findConstraints(facetHaving, TextMatches.class, SeparateEntityScopeContainer.class).isEmpty(),
			() -> new EvitaInvalidUsageException(
				"Constraint `textMatches` cannot be used directly inside `facetHaving` of the reference `" +
					facetHaving.getReferenceName() + "` - search the reference attributes with `referenceHaving`, " +
					"or the facet entity or its group with `entityHaving` / `groupHaving`!"
			)
		);

		final List<EntityIndex> searchedIndexes = filterByVisitor.getEntityIndexStream().toList();
		// there is no index to search - no entity can match
		if (searchedIndexes.isEmpty()) {
			return EmptyFormula.INSTANCE;
		}

		// only a facet filter naming an owner locale is split into guarded branches - any other keeps the facet
		// evaluator below and pays nothing for the owner guard
		final Locale ownerLocale = QueryUtils.resolveLocale(new FilterBy(facetHaving.getChildren()));
		if (ownerLocale != null) {
			return translateOwnerLocale(facetHaving, ownerLocale, filterByVisitor, entitySchema, referenceSchema);
		}

		final FacetFiltering facetFiltering = isolateFilteringConstraints(
			filterByVisitor, facetHaving.getChildren(), referenceSchema, scopes
		);
		if (filterByVisitor.isConstraintCheckOnly()) {
			filterByVisitor.getReferencedRecordIdFormula(entitySchema, referenceSchema, facetFiltering.mainFiltering());
			final FilterBy hierarchyNodeFilter = facetFiltering.hierarchyNodeFilter();
			if (hierarchyNodeFilter != null) {
				HavingTranslatorHelper.checkNestedFilterInProcessingScopes(
					referenceSchema.getReferencedEntityType(), hierarchyNodeFilter, filterByVisitor,
					() -> "Checking hierarchy filters of facet reference `" + referenceSchema.getName() + "`"
				);
			}
			return EmptyFormula.INSTANCE;
		}
		final Bitmap finalFacetIds = processingScope.doWithReferencedEntityExpansionFunction(
			facetFiltering.includeChildren() ?
				mainFacetIdsBitmap -> {
					if (mainFacetIdsBitmap.isEmpty()) {
						return mainFacetIdsBitmap;
					} else {
						final int[] mainFacetIds = mainFacetIdsBitmap.getArray();
						final HierarchyWithin hierarchyWithin = Objects.requireNonNull(
								facetFiltering.hierarchyFiltering())
							.apply(mainFacetIds);
						final Formula resultFormula = FormulaFactory.or(
							Stream.concat(
								Stream.of(new ConstantFormula(mainFacetIdsBitmap)),
								Arrays.stream(Objects.requireNonNull(facetFiltering.targetIndex()))
									.map(targetIndex ->
										     HierarchyWithinTranslator.createFormulaFromHierarchyIndex(
											     hierarchyWithin,
											     Objects.requireNonNull(targetIndex),
											     mainFacetIds,
											     filterByVisitor.getQueryContext(),
											     scopes,
											     referenceSchema,
											     Objects.requireNonNull(facetFiltering.targetSchema())
										     )
									)
							).toArray(Formula[]::new)
						);
						resultFormula.initialize(filterByVisitor.getInternalExecutionContext());
						return resultFormula.compute();
					}
				} :
				UnaryOperator.identity(),
			() -> {
				final Formula finalFacetIdsFormula = filterByVisitor.getReferencedRecordIdFormula(
					entitySchema,
					referenceSchema,
					facetFiltering.mainFiltering()
				);

				// initialize the formula before compute is called
				finalFacetIdsFormula.initialize(filterByVisitor.getInternalExecutionContext());
				// calculate result
				return finalFacetIdsFormula.compute();
			}
		);

		final FacetGroupFormulaFactory groupFormulaFactory =
			(groupId, theFacetIds, recordIdBitmaps) -> {
				if (filterByVisitor.isFacetGroupConjunction(referenceSchema, groupId, WITH_DIFFERENT_FACETS_IN_GROUP)) {
					// AND relation is requested for facet of this group
					return new FacetGroupAndFormula(
						facetHaving.getReferenceName(), groupId, theFacetIds, recordIdBitmaps
					);
				} else {
					// default facet relation inside same group is or
					return new FacetGroupOrFormula(
						facetHaving.getReferenceName(), groupId, theFacetIds, recordIdBitmaps
					);
				}
			};
		// first collect all formulas
		final List<FacetGroupFormula> collectedFormulas = new ArrayList<>(16);
		for (final EntityIndex searchedIndex : searchedIndexes) {
			collectedFormulas.addAll(
				searchedIndex.getFacetReferencingEntityIdsFormula(
					facetHaving.getReferenceName(), groupFormulaFactory, finalFacetIds
				)
			);
		}
		collectedFormulas.addAll(
			getGroupsOfFacetsUnknownToReducedIndexes(
				filterByVisitor, entitySchema, facetHaving.getReferenceName(), searchedIndexes, groupFormulaFactory,
				finalFacetIds
			)
		);
		final FacetGroupFormula unreferencedFacetsTerm = getTermOfUnreferencedNamedFacets(
			facetFiltering, collectedFormulas, groupFormulaFactory
		);
		if (unreferencedFacetsTerm != null) {
			collectedFormulas.add(unreferencedFacetsTerm);
		}

		// no single entity references this particular facet - return empty result quickly
		if (collectedFormulas.isEmpty()) {
			return EmptyFormula.INSTANCE;
		}

		// now aggregate formulas by group id - there will always be disjunction
		final Collection<Optional<FacetGroupFormula>> formulasGroupedByGroupId = collectedFormulas
			.stream()
			.collect(
				Collectors.groupingBy(
					it -> new GroupKey(it.getFacetGroupId()),
					Collectors.reducing(FacetGroupFormula::mergeWith)
				)
			).values();

		// now aggregate formulas by their group relation type - the facets without a group and the groups of a type
		// evitaDB does not manage follow the relation settings like any other group, the reference summary resolves
		// the relation the same way, so the result must not deviate from it
		return composeFacetSelectionFormula(
			facetHaving.getReferenceName(),
			formulasGroupedByGroupId.stream()
				.filter(Optional::isPresent)
				.map(Optional::get)
				.toList(),
			it -> filterByVisitor.getFacetRelationType(referenceSchema, it.getFacetGroupId(), WITH_DIFFERENT_GROUPS)
		);
	}

	/**
	 * Splits the owner-level locale predicate into its true and false branches. Each branch selects facets using the
	 * unchanged facet evaluator, then restricts owners. This preserves `or` and `not` without making other reference
	 * predicates row-scoped. A tautological branch means any facet of the reference, independently of group relations,
	 * and so does a branch left with children-expansion specifications only (see {@link #isChildrenExpansionOnly}).
	 * The locale guard stays outside the facet-selection carrier so summary impact recomposition retains it.
	 * The any-facet universe exposes only ordinary bitmap unions, so it never marks a facet group as selected.
	 * In check mode both branches are resolved without querying for the facet universe.
	 */
	@Nonnull
	private Formula translateOwnerLocale(
		@Nonnull FacetHaving facetHaving,
		@Nonnull Locale locale,
		@Nonnull FilterByVisitor visitor,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		final Formula allFacetsFormula = visitor.getReferencedRecordIdFormula(
			entitySchema, referenceSchema, new FilterBy()
		);
		if (visitor.isConstraintCheckOnly()) {
			checkOwnerLocaleBranches(facetHaving, visitor, referenceSchema);
			return EmptyFormula.INSTANCE;
		}
		allFacetsFormula.initialize(visitor.getInternalExecutionContext());
		final Bitmap allFacets = allFacetsFormula.compute();
		if (allFacets.isEmpty()) {
			return EmptyFormula.INSTANCE;
		}
		// These sentinels also represent truth values in containers that are not boolean operators.
		final FilterConstraint truth = entityPrimaryKeyInSet(allFacets.getArray());
		final FilterConstraint falsity = not(truth);
		final Formula ownersWithLocale = visitor.applyOnIndexes(index -> index.getRecordsWithLanguageFormula(locale));
		final And facetFilter = new And(facetHaving.getChildren());
		final Formula[] branches = new Formula[2];
		for (int branch = 0; branch < branches.length; branch++) {
			final boolean matches = branch == 0;
			final FilterConstraint resolved = resolveOwnerLocaleFilter(facetFilter, matches, truth, falsity);
			if (resolved == falsity) {
				branches[branch] = EmptyFormula.INSTANCE;
			} else {
				final Formula selection = translateBranchSelection(
					facetHaving, visitor, referenceSchema, allFacets, resolved, truth
				);
				branches[branch] = new FacetLocaleFormula(
					facetHaving.getReferenceName(),
					matches ? ownersWithLocale : FormulaFactory.not(ownersWithLocale, visitor.getSuperSetFormula()),
					selection
				);
			}
		}
		return FormulaFactory.or(branches);
	}

	/**
	 * Checks the two locale branches using syntactic truth values. Each remaining branch goes through the same
	 * schema checks as a facet filter without an owner locale, including the handling of expansion specifications.
	 */
	private void checkOwnerLocaleBranches(
		@Nonnull FacetHaving facetHaving,
		@Nonnull FilterByVisitor visitor,
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		// The check discards its formula, so the truth sentinel can name an arbitrary primary key.
		final FilterConstraint truth = entityPrimaryKeyInSet(1);
		final FilterConstraint falsity = not(truth);
		final And facetFilter = new And(facetHaving.getChildren());
		for (int branch = 0; branch < 2; branch++) {
			final FilterConstraint resolved = resolveOwnerLocaleFilter(facetFilter, branch == 0, truth, falsity);
			if (resolved != truth && resolved != falsity) {
				if (isChildrenExpansionOnly(resolved)) {
					assertReferenceIsHierarchical(visitor, referenceSchema, visitor.getProcessingScope().getScopes());
				} else {
					translate(new FacetHaving(facetHaving.getReferenceName(), resolved), visitor);
				}
			}
		}
	}

	/**
	 * Translates the facet selection of one branch of the owner-locale split, settling a negation sentinel against
	 * the superset so that the selection can be intersected with the owner guard directly.
	 *
	 * @param facetHaving     the facet filter naming the owner locale
	 * @param visitor         the visitor translating the selection
	 * @param referenceSchema the schema of the faceted reference
	 * @param allFacets       every facet of the reference referenced in the searched indexes
	 * @param resolved        the facet filter of the branch, with the owner locale substituted
	 * @param truth           the sentinel substituted for a satisfied locale
	 * @return the facet selection of the branch
	 */
	@Nonnull
	private Formula translateBranchSelection(
		@Nonnull FacetHaving facetHaving,
		@Nonnull FilterByVisitor visitor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Bitmap allFacets,
		@Nonnull FilterConstraint resolved,
		@Nonnull FilterConstraint truth
	) {
		final Formula selection;
		if (resolved == truth || isChildrenExpansionOnly(resolved)) {
			if (resolved != truth) {
				// the bypassed facet evaluator would have refused the expansion of a reference that is not
				// hierarchical
				assertReferenceIsHierarchical(visitor, referenceSchema, visitor.getProcessingScope().getScopes());
			}
			selection = visitor.applyOnIndexes(
				index -> createAnyFacetOwnersFormula(index, facetHaving.getReferenceName(), allFacets)
			);
		} else {
			selection = translate(new FacetHaving(facetHaving.getReferenceName(), resolved), visitor);
		}
		return selection instanceof FutureNotFormula ?
			FutureNotFormula.postProcess(new Formula[]{selection}, EnclosingContainerRelation.CONJUNCTION,
				visitor::getSuperSetFormula) : selection;
	}

	/**
	 * Creates the owners in `index` referencing any of `allFacets` - the selection of a locale branch that accepts any
	 * facet of the reference. The summary generators read a facet group formula in the user filter as a selected facet
	 * group and enrich it with the summarized facet, so the universe stays a plain constant for the predicted impact to
	 * match the query with that facet selected. The owners of all facets fold into one constant, because impact
	 * recomposition walks the whole user filter once per summarized facet, and a single leaf keeps that walk
	 * independent of the number of facets of the reference.
	 *
	 * @param index         the searched index
	 * @param referenceName the name of the faceted reference
	 * @param allFacets     every facet of the reference referenced in the searched indexes
	 * @return the owners referencing any of the facets, or an empty formula when the index holds none
	 */
	@Nonnull
	private static Formula createAnyFacetOwnersFormula(
		@Nonnull EntityIndex index, @Nonnull String referenceName, @Nonnull Bitmap allFacets
	) {
		// the facet group formulas only carry the owner bitmaps out of the index - none of them enters the result
		final List<Bitmap> owners = new ArrayList<>();
		for (final FacetGroupFormula group : index.getFacetReferencingEntityIdsFormula(
			referenceName,
			(groupId, facetIds, groupOwners) -> new FacetGroupOrFormula(referenceName, groupId, facetIds, groupOwners),
			allFacets
		)) {
			for (final Bitmap facetOwners : group.getBitmaps()) {
				owners.add(facetOwners);
			}
		}
		if (owners.isEmpty()) {
			return EmptyFormula.INSTANCE;
		} else if (owners.size() == 1) {
			return new ConstantFormula(owners.getFirst());
		} else {
			final PersistentRoaringBitmap[] roaringBitmaps = new PersistentRoaringBitmap[owners.size()];
			for (int i = 0; i < roaringBitmaps.length; i++) {
				roaringBitmaps[i] = RoaringBitmapBackedBitmap.getRoaringBitmap(owners.get(i));
			}
			return new ConstantFormula(new BaseBitmap(PersistentRoaringBitmap.or(roaringBitmaps)));
		}
	}

	/**
	 * Returns true if the resolved branch filter holds nothing but children-expansion specifications - what remains
	 * of a conjunction whose locale folded into truth. Such a branch selects any facet: expanding the referenced
	 * facets to their children adds no owner that a reference to any facet does not select already. A locale inside a
	 * specification belongs to the subcategories' own level, so the substitution leaves it in place and it does not
	 * change the answer.
	 *
	 * @param resolved the branch filter with the owner locale substituted
	 * @return true if the branch filter consists of children-expansion specifications only
	 */
	private static boolean isChildrenExpansionOnly(@Nonnull FilterConstraint resolved) {
		final FilterConstraint[] constraints = resolved instanceof And and ?
			and.getChildren() : new FilterConstraint[]{resolved};
		for (final FilterConstraint constraint : constraints) {
			if (!(constraint instanceof HierarchyReferenceSpecificationFilterConstraint)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Substitutes the owner locale's truth value, folding boolean operators while respecting entity-level boundaries.
	 * Other containers retain their translation and receive the equivalent all-facets or no-facets predicate.
	 */
	@Nonnull
	private static FilterConstraint resolveOwnerLocaleFilter(
		@Nonnull FilterConstraint constraint, boolean matches,
		@Nonnull FilterConstraint truth, @Nonnull FilterConstraint falsity
	) {
		if (constraint instanceof EntityLocaleEquals) {
			return matches ? truth : falsity;
		} else if (constraint instanceof DifferentEntityFilterContainer) {
			return constraint;
		} else if (constraint instanceof Not not) {
			final FilterConstraint child = resolveOwnerLocaleFilter(not.getChildren()[0], matches, truth, falsity);
			if (child == truth) {
				return falsity;
			} else if (child == falsity) {
				return truth;
			}
			return new Not(child);
		} else if (constraint instanceof And || constraint instanceof Or || constraint instanceof FilterBy) {
			final boolean disjunction = constraint instanceof Or;
			final List<FilterConstraint> children = new ArrayList<>();
			for (final FilterConstraint child : ((ConstraintContainer<FilterConstraint>) constraint).getChildren()) {
				final FilterConstraint resolved = resolveOwnerLocaleFilter(child, matches, truth, falsity);
				if (resolved == (disjunction ? truth : falsity)) {
					return resolved;
				} else if (resolved != (disjunction ? falsity : truth)) {
					children.add(resolved);
				}
			}
			if (children.isEmpty()) {
				return disjunction ? falsity : truth;
			} else if (children.size() == 1) {
				return children.getFirst();
			}
			return disjunction ? new Or(children.toArray(FilterConstraint[]::new)) :
				new And(children.toArray(FilterConstraint[]::new));
		} else {
			return Objects.requireNonNull(ConstraintCloneVisitor.clone(constraint, (cloner, child) ->
				child instanceof EntityLocaleEquals && !cloner.isWithin(DifferentEntityFilterContainer.class) ?
					(matches ? truth : falsity) : child));
		}
	}

	/**
	 * Returns the term of the facets the facet filter names by primary key that no searched scope references. Such a
	 * facet has no reference to take a group from, so it is a facet without a group: its term joins the term of the
	 * facets without a group and follows their relations, and it holds no entity. A filter that is exactly
	 * {@link EntityPrimaryKeyInSet} selects every primary key it names, referenced or not - the way a client selects
	 * options. Any other filter selects among the facets the searched scopes reference only, because every other
	 * constraint reads data of a reference, which an unreferenced facet does not have; so does a filter expanding
	 * hierarchical facets to their children, whose named parents are commonly referenced by no entity at all.
	 *
	 * @param facetFiltering      the isolated constraints of the facet filter
	 * @param collectedFormulas   the terms of the selected facets collected from the searched indexes and the scopes
	 * @param groupFormulaFactory the {@link FacetGroupFormulaFactory} used to build one formula per group
	 * @return the term of the unreferenced named facets in the group of the facets without a group, or NULL when the
	 * filter names no such facet
	 */
	@Nullable
	private static FacetGroupFormula getTermOfUnreferencedNamedFacets(
		@Nonnull FacetFiltering facetFiltering,
		@Nonnull List<FacetGroupFormula> collectedFormulas,
		@Nonnull FacetGroupFormulaFactory groupFormulaFactory
	) {
		final FilterConstraint[] filterConstraints = facetFiltering.mainFiltering().getChildren();
		if (facetFiltering.includeChildren() ||
			filterConstraints.length != 1 ||
			!(filterConstraints[0] instanceof EntityPrimaryKeyInSet entityPrimaryKeyInSet)) {
			return null;
		}
		final IntSet referencedFacetIds = new IntHashSet(16);
		for (final FacetGroupFormula collectedFormula : collectedFormulas) {
			final OfInt facetIdIterator = collectedFormula.getFacetIds().iterator();
			while (facetIdIterator.hasNext()) {
				referencedFacetIds.add(facetIdIterator.nextInt());
			}
		}
		final int[] unreferencedFacetIds = Arrays.stream(entityPrimaryKeyInSet.getPrimaryKeys())
			.filter(it -> !referencedFacetIds.contains(it))
			.distinct()
			.sorted()
			.toArray();
		if (unreferencedFacetIds.length == 0) {
			return null;
		}
		final Bitmap[] noEntities = new Bitmap[unreferencedFacetIds.length];
		Arrays.fill(noEntities, EmptyBitmap.INSTANCE);
		return groupFormulaFactory.create(null, new BaseBitmap(unreferencedFacetIds), noEntities);
	}

	/**
	 * Returns the terms a plan over reduced indexes must add for the selected facets they do not know. A reduced index
	 * holds the entities of one referenced entity only, so a facet the scope references may be unknown to it - the
	 * facet is referenced by entities outside it. The groups of such a facet are still the groups the scope files its
	 * references under, and the plan over the global index composes the facet's term into each of them, so the plan
	 * over the reduced indexes must too: a term of a conjunctive group empties the group, a term of a negated group
	 * subtracts nothing. The terms are taken from the global index of the scope of each reduced index, with no entity
	 * in them, because none of the entities the reduced index holds references the facet. A term that a searched index
	 * holds as well merges with it into the same term.
	 *
	 * @param filterByVisitor     the visitor providing the global indexes
	 * @param entitySchema        the schema of the queried entity
	 * @param referenceName       the name of the faceted reference
	 * @param searchedIndexes     the indexes the selection is evaluated in
	 * @param groupFormulaFactory the {@link FacetGroupFormulaFactory} used to build one formula per group
	 * @param selectedFacetIds    the primary keys of the selected facets
	 * @return the terms of the selected facets in the groups the scopes of the reduced indexes give them, with no
	 * entities, or an empty list when every searched index is a global one
	 */
	@Nonnull
	private static List<FacetGroupFormula> getGroupsOfFacetsUnknownToReducedIndexes(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull String referenceName,
		@Nonnull List<EntityIndex> searchedIndexes,
		@Nonnull FacetGroupFormulaFactory groupFormulaFactory,
		@Nonnull Bitmap selectedFacetIds
	) {
		final Set<Scope> scopesOfReducedIndexes = searchedIndexes.stream()
			.filter(it -> !(it instanceof GlobalEntityIndex))
			.map(it -> it.getIndexKey().scope())
			.collect(Collectors.toCollection(() -> EnumSet.noneOf(Scope.class)));
		if (scopesOfReducedIndexes.isEmpty() || selectedFacetIds.isEmpty()) {
			return List.of();
		}
		final List<FacetGroupFormula> terms = new ArrayList<>(8);
		for (final Scope scope : scopesOfReducedIndexes) {
			filterByVisitor.getGlobalEntityIndexIfExists(entitySchema.getName(), scope)
				.ifPresent(
					globalIndex -> terms.addAll(
						globalIndex.getFacetReferencingEntityIdsFormula(
							referenceName,
							(groupId, theFacetIds, recordIdBitmaps) -> {
								final Bitmap[] noEntities = new Bitmap[recordIdBitmaps.length];
								Arrays.fill(noEntities, EmptyBitmap.INSTANCE);
								return groupFormulaFactory.create(groupId, theFacetIds, noEntities);
							},
							selectedFacetIds
						)
					)
				);
		}
		return terms;
	}

	/**
	 * Composes the facet-selection formula of one reference from the formulas of its selected facet groups - each
	 * group joins the container of its relation to the other groups and the containers are composed by
	 * {@link #composeFacetSelectionFormula(String, Formula, Formula, Formula)}. The reference summary composes its
	 * impact predictions through this method as well, so that the prediction for a group not selected yet has exactly
	 * the shape of the result selecting it.
	 *
	 * @param referenceName         the name of the reference the facets belong to
	 * @param facetGroupFormulas    the formulas of the selected facet groups, one for each group
	 * @param relationBetweenGroups resolves the relation of the group of the passed formula to the other groups
	 * @param <T>                   the type of the facet group formulas
	 * @return the composed facet-selection formula, either a {@link FacetHavingFormula} wrapping the compound or a
	 * {@link FutureNotFormula} sentinel when all the groups are negated
	 */
	@Nonnull
	public static <T extends Formula> Formula composeFacetSelectionFormula(
		@Nonnull String referenceName,
		@Nonnull Collection<T> facetGroupFormulas,
		@Nonnull Function<T, FacetRelationType> relationBetweenGroups
	) {
		final Map<Class<? extends FilterConstraint>, List<T>> formulasGroupedByAggregationType = facetGroupFormulas
			.stream()
			.collect(
				Collectors.groupingBy(
					it -> switch (relationBetweenGroups.apply(it)) {
						case DISJUNCTION -> Or.class;
						case NEGATION -> Not.class;
						// exclusivity changes only the reference summary, the result falls back to the system
						// default between groups, which is a conjunction
						case CONJUNCTION, EXCLUSIVITY -> And.class;
					}
				)
			);

		// wrap formulas to appropriate containers
		final Formula notFormula = ofNullable(formulasGroupedByAggregationType.get(Not.class))
			.map(it -> FormulaFactory.or(it.toArray(Formula[]::new)))
			.orElse(null);
		final Formula andFormula = ofNullable(formulasGroupedByAggregationType.get(And.class))
			.map(it -> FormulaFactory.and(it.toArray(Formula[]::new)))
			.orElse(null);
		final Formula orFormula = ofNullable(formulasGroupedByAggregationType.get(Or.class))
			.map(it -> FormulaFactory.or(it.toArray(Formula[]::new)))
			.orElse(null);

		return composeFacetSelectionFormula(referenceName, notFormula, andFormula, orFormula);
	}

	/**
	 * Composes the final facet-selection formula from the `(not, and, or)` triple produced by the `facetHaving`
	 * translation, then wraps it in {@link FacetHavingFormula} so the `FACET_IMPACT` baseline relaxer can strip
	 * exactly the carriers produced by this translator without touching facet-impact probes that reuse the same
	 * concrete `FacetGroup*` classes.
	 *
	 * When the triple contains **only** negation terms (i.e. `andFormula == null && orFormula == null`), the method
	 * returns a {@link FutureNotFormula} sentinel so the `UserFilterTranslator` / `FutureNotFormula.postProcess`
	 * pipeline can combine it with the superset at the enclosing level. The inner formula of that sentinel is still
	 * wrapped in {@link FacetHavingFormula} so that once the sentinel is post-processed into a regular
	 * {@link NotFormula}, the wrapper stays reachable by
	 * {@link io.evitadb.core.query.extraResult.translator.common.UserFilterRelaxer}. Without the inner wrap the
	 * facet-impact baseline relaxer would have no carrier to peel and the user's NOT-only facet pick would leak into
	 * every `what-if I add facet X` projection.
	 *
	 * @param notFormula the combined negation-relation facet group formula, or `null` when no group is negated
	 * @param andFormula the combined conjunction-relation facet group formula, or `null` when no group uses AND
	 * @param orFormula  the combined disjunction-relation facet group formula, or `null` when no group uses OR
	 * @return the composed facet-selection formula, either a {@link FacetHavingFormula} wrapping the compound or a
	 * {@link FutureNotFormula} sentinel for the NOT-only case
	 */
	@Nonnull
	static Formula composeFacetSelectionFormula(
		@Nonnull String referenceName,
		@Nullable Formula notFormula,
		@Nullable Formula andFormula,
		@Nullable Formula orFormula
	) {
		final Formula composed;
		if (notFormula == null) {
			if (andFormula == null && orFormula == null) {
				throw new GenericEvitaInternalError("This should be not possible!");
			} else if (andFormula == null) {
				composed = orFormula;
			} else if (orFormula == null) {
				composed = andFormula;
			} else if (!(orFormula instanceof OrFormula)) {
				// a single disjunctive group - the reference summary passes a formula standing in for a facet group
				// formula here, which cannot be cloned
				composed = new CombinedFacetFormula(andFormula, orFormula);
			} else {
				composed = orFormula.getCloneWithInnerFormulas(
					ArrayUtils.insertRecordIntoArrayOnIndex(andFormula, orFormula.getInnerFormulas(), orFormula.getInnerFormulas().length)
				);
			}
		} else {
			if (andFormula == null && orFormula == null) {
				// NOT-only branch: the sentinel `FutureNotFormula` itself MUST stay un-wrapped because upstream
				// `UserFilterTranslator` detects it via `instanceof FutureNotFormula`. The inner side, however,
				// is wrapped in `FacetHavingFormula` so that once `FutureNotFormula.postProcess` rewraps the
				// sentinel into a regular `NotFormula(inner, superset)` inside `UserFilterFormula`, the wrapper
				// stays reachable — otherwise `UserFilterRelaxer.FACET_IMPACT` has no carrier to peel and the
				// user's NOT-only facet pick leaks into every impact projection.
				return new FutureNotFormula(new FacetHavingFormula(referenceName, notFormula));
			} else if (andFormula == null) {
				composed = new NotFormula(notFormula, orFormula);
			} else if (orFormula == null) {
				composed = new NotFormula(notFormula, andFormula);
			} else {
				composed = new NotFormula(
					notFormula,
					new CombinedFacetFormula(andFormula, orFormula)
				);
			}
		}
		return new FacetHavingFormula(referenceName, composed);
	}

	/**
	 * Represents a unique key for grouping entities or facets based on their group ID.
	 * This class is a record that holds an optional group ID and provides custom implementations
	 * for equality and hash code computation.
	 *
	 * The GroupKey is typically used as an identifier for aggregating or organizing data
	 * in the context of group-based operations.
	 *
	 * @param groupId the ID of the group, which may be null
	 */
	public record GroupKey(@Nullable Integer groupId) {

		@Override
		public boolean equals(Object o) {
			if (this == o) return true;
			if (o == null || getClass() != o.getClass()) return false;
			GroupKey groupKey = (GroupKey) o;
			return Objects.equals(this.groupId, groupKey.groupId);
		}

		@Override
		public int hashCode() {
			return this.groupId == null ? 0 : this.groupId.hashCode();
		}

	}

	/**
	 * Facet filtering constraints bundle.
	 *
	 * @param mainFiltering      constraint to be used for general facet filtering
	 * @param hierarchyFiltering constraint to be used to match additional children of all matched hierarchy facets
	 * @param targetSchema       the schema of the target entity
	 * @param targetIndex        the global indexes of the target entity, present only when the hierarchical facets
	 *                           include their children
	 * @param hierarchyNodeFilter the hierarchy node predicate used for schema checking
	 */
	public record FacetFiltering(
		@Nonnull FilterBy mainFiltering,
		@Nullable Function<int[], HierarchyWithin> hierarchyFiltering,
		@Nullable EntitySchemaContract targetSchema,
		@Nullable EntityIndex[] targetIndex,
		@Nullable FilterBy hierarchyNodeFilter
	) {

		/**
		 * Verifies that hierarchy expansion has the target schema and indexes needed to evaluate it.
		 */
		public FacetFiltering {
			Assert.isPremiseValid(
				hierarchyFiltering == null || (targetSchema != null && targetIndex != null),
				() -> "Hierarchy filtering must be accompanied by target schema and index!"
			);
		}

		/**
		 * Returns true if the hierarchical facets should include all or certain children.
		 *
		 * @return true if the hierarchical facets should include all or certain children
		 */
		public boolean includeChildren() {
			return this.hierarchyFiltering != null;
		}
	}

}
