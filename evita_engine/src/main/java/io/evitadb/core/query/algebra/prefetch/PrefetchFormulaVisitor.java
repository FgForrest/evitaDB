/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2026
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

package io.evitadb.core.query.algebra.prefetch;

import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.filter.HierarchyFilterConstraint;
import io.evitadb.api.query.require.DefaultPrefetchRequirementCollector;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.query.require.EntityFetchRequire;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.FormulaPostProcessor;
import io.evitadb.core.query.algebra.FormulaVisitor;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FilterByVisitor.ReducedIndexCandidates;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.dataType.Scope;
import io.evitadb.index.AbstractReducedEntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.VirtualReferencePartitionIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.utils.Assert;
import io.evitadb.utils.NumberUtils;
import lombok.Getter;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static java.util.Optional.empty;
import static java.util.Optional.of;

/**
 * This formula visitor identifies the entity ids that are accessible within conjunction scope from the formula root
 * and detects possible {@link SelectionFormula} in the tree. It prepares:
 *
 * - {@link #getRequirements()} set that to fetch entity with
 * - {@link #getConjunctiveEntities()} entity primary keys to fetch
 * - {@link #getExpectedComputationalCosts()} costs that is estimated to be paid with regular execution
 */
public class PrefetchFormulaVisitor implements FormulaVisitor, FormulaPostProcessor, PrefetcherFactory {
	/**
	 * Threshold where we avoid prefetching entities whatsoever.
	 */
	private static final int BITMAP_SIZE_THRESHOLD = 1000;
	/**
	 * Contains set of requirements collected from all {@link SelectionFormula} in the tree.
	 */
	protected final DefaultPrefetchRequirementCollector requirements = new DefaultPrefetchRequirementCollector();
	/**
	 * Context of the query planning.
	 */
	private final QueryPlanningContext queryContext;
	/**
	 * Indexes that were used when visitor was created.
	 */
	@Nonnull
	@Getter private final TargetIndexes<?> targetIndexes;
	/**
	 * Contains all bitmaps of entity ids found in conjunctive scope of the formula.
	 */
	@Nonnull private final List<Bitmap> conjunctiveEntityIds = new ArrayList<>(16);
	/**
	 * Contains set of entity primary keys (masked by {@link QueryPlanningContext#translateEntityReference(EntityReferenceContract...)}
	 * that needs to be prefetched.
	 */
	@Nonnull private final Bitmap entityReferences = new BaseBitmap();
	/**
	 * Flag that signalizes {@link #visit(Formula)} happens in conjunctive scope.
	 */
	protected boolean conjunctiveScope = true;
	/**
	 * Result of {@link FormulaPostProcessor} interface - basically root of the formula. This implementation doesn't
	 * change the input formula tree - just analyzes it.
	 */
	@Nullable
	protected Formula outputFormula;
	/**
	 * Contains sum of all collected bitmap cardinalities. If sum is greater than {@link #BITMAP_SIZE_THRESHOLD}
	 * the prefetch will automatically signalize it has no sense.
	 */
	private int estimatedBitmapCardinality = -1;
	/**
	 * Contains aggregated costs that is estimated to be paid with regular execution of the {@link SelectionFormula}.
	 */
	private long expectedComputationalCosts = 0L;

	public PrefetchFormulaVisitor(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull TargetIndexes<?> targetIndexes
	) {
		this.queryContext = queryContext;
		this.targetIndexes = targetIndexes;
	}

	/**
	 * We don't alter the input formula - just analyze it.
	 */
	@Nonnull
	@Override
	public Formula getPostProcessedFormula() {
		final Formula result = this.outputFormula;
		this.outputFormula = null;
		return Objects.requireNonNull(result, "The visit method was not executed prior to calling `getPostProcessedFormula`!");
	}

	/**
	 * Method allows to add a requirement that will be used for prefetched entities to fetch wide enough scope of
	 * the entity so that all filtering/sorting logic would have all data present for its evaluation.
	 */
	public void addRequirement(@Nonnull EntityContentRequire... requirement) {
		this.requirements.addRequirementsToPrefetch(requirement);
	}

	/**
	 * Builds a prefetch order from explicit entity references and conjunctive entity keys. When the cost check
	 * admits prefetching from conjunctive keys, marks the bodies suitable for filtering and restricts the
	 * combined keys to the owners of the reduced indexes when the target is narrowed.
	 *
	 * @return the prefetch order, or empty when no prefetch is chosen
	 */
	@Nonnull
	@Override
	public Optional<PrefetchOrder> createPrefetcherIfNeededOrWorthwhile() {
		EntityFetchRequire requirements = null;
		Bitmap entitiesToPrefetch = null;
		boolean suitableForFiltering = false;
		// are we forced to prefetch entities from catalog index?
		if (!this.entityReferences.isEmpty()) {
			requirements = getRequirements();
			entitiesToPrefetch = this.entityReferences;
		}
		// do we know entity ids to prefetch?
		if (isPrefetchPossible()) {
			final Bitmap conjunctiveEntities = getConjunctiveEntities();
			requirements = requirements == null ? getRequirements() : requirements;
			// does the prefetch pay off?
			if (
				requirements != null
					&& getExpectedComputationalCosts()
					> this.queryContext.estimatePrefetchCost(conjunctiveEntities.size(), requirements)
			) {
				suitableForFiltering = true;
				if (entitiesToPrefetch == null) {
					entitiesToPrefetch = conjunctiveEntities;
				} else {
					final PersistentRoaringBitmap roaringBitmapA = RoaringBitmapBackedBitmap.getRoaringBitmap(entitiesToPrefetch);
					final PersistentRoaringBitmap roaringBitmapB = RoaringBitmapBackedBitmap.getRoaringBitmap(conjunctiveEntities);
					entitiesToPrefetch = new BaseBitmap(
						PersistentRoaringBitmap.or(roaringBitmapA, roaringBitmapB)
					);
				}
				if (!(this.targetIndexes.isGlobalIndex() || this.targetIndexes.isCatalogIndex())) {
					// when narrowed indexes were used we need to filter the prefetched primary keys to the ones that are
					// present in the index
					Assert.isPremiseValid(
						AbstractReducedEntityIndex.class.isAssignableFrom(this.targetIndexes.getIndexType()),
						"Only reduced entity indexes are supported"
					);
					final List<?> indexes = this.targetIndexes.getIndexes();
					final PersistentRoaringBitmap[] indexBitmaps = new PersistentRoaringBitmap[indexes.size()];
					final EntitySchemaContract entitySchema = this.queryContext.getSchema();
					final boolean hasPartitionDiscovery = this.targetIndexes.getReducedIndexCandidates() != null ||
						this.targetIndexes.getRepresentedConstraint() instanceof HierarchyFilterConstraint;
					// Reuse the schema and whole-registry fallback checks across consecutive partitions
					// of the same reference in the same scope.
					String lastCheckedReferenceName = null;
					Scope lastCheckedScope = null;
					for (int i = 0; i < indexes.size(); i++) {
						final AbstractReducedEntityIndex reducedIndex = (AbstractReducedEntityIndex) indexes.get(i);
						final String referenceName = reducedIndex.getRepresentativeReferenceKey().referenceName();
						final Scope scope = reducedIndex.getIndexKey().scope();
						if (!referenceName.equals(lastCheckedReferenceName) || scope != lastCheckedScope) {
							// a narrowed index set wins a plan only for a reference indexed for partitioning: a candidate
							// of any other reference carries `NOT_PARTITIONED_INDEX`, and `QueryPlanner` builds no plan -
							// and no prefetch visitor - for an ineligible candidate, debug alternatives included
							Assert.isPremiseValid(
								isIndexedForPartitioning(entitySchema, referenceName, scope),
								() -> "Prefetch narrowed to reduced index `" + reducedIndex.getIndexKey() + "` of a " +
									"reference that is not indexed for partitioning!"
							);
							// A matched registry row has no index object, so the intersection could drop its owner.
							// Check discovery once across all target scopes, or check the whole registry for each
							// represented reference and scope when discovery metadata is absent.
							if (i == 0 || !hasPartitionDiscovery) {
								Assert.isPremiseValid(
									this.hasNoVirtualPartition(referenceName, scope),
									() -> "Prefetch narrowed to reduced index `" + reducedIndex.getIndexKey() + "` " +
										(hasPartitionDiscovery
											? "whose discovery matched a virtual reference partition!"
											: "whose reference registry contains virtual partitions!")
								);
							}
							lastCheckedReferenceName = referenceName;
							lastCheckedScope = scope;
						}
						indexBitmaps[i] = RoaringBitmapBackedBitmap.getRoaringBitmap(reducedIndex.getAllPrimaryKeys());
					}
					entitiesToPrefetch = RoaringBitmapBackedBitmap.and(
						new PersistentRoaringBitmap[]{
							RoaringBitmapBackedBitmap.getRoaringBitmap(entitiesToPrefetch),
							PersistentRoaringBitmap.or(indexBitmaps)
						}
					);
				}
			}
		}

		if (entitiesToPrefetch != null && requirements != null) {
			return of(
				new PrefetchOrder(
					suitableForFiltering,
					entitiesToPrefetch,
					requirements
				)
			);
		} else {
			return empty();
		}
	}

	@Override
	public void visit(@Nonnull Formula formula) {
		if (this.outputFormula == null) {
			this.outputFormula = formula;
		}
		if (formula instanceof final SelectionFormula selectionFormula) {
			this.expectedComputationalCosts += selectionFormula.getDelegate().getEstimatedCost();
		}
		if (formula instanceof final RequirementsDefiner requirementsDefiner) {
			final EntityFetchRequire entityRequire = requirementsDefiner.getEntityRequire();
			final EntityContentRequire[] requirements = entityRequire == null ? EntityContentRequire.EMPTY_ARRAY : entityRequire.getRequirements();
			for (EntityContentRequire requirement : requirements) {
				addRequirement(requirement);
			}
		}

		if (this.conjunctiveScope && formula instanceof ConstantFormula constantFormula) {
			final Bitmap bitmap = constantFormula.getDelegate();
			this.conjunctiveEntityIds.add(bitmap);
			final int bitmapSize = bitmap.size();
			this.estimatedBitmapCardinality = this.estimatedBitmapCardinality == -1 || bitmapSize < this.estimatedBitmapCardinality ?
				bitmapSize : this.estimatedBitmapCardinality;
		} else if (formula instanceof final MultipleEntityFormula multipleEntityFormula) {
			this.entityReferences.addAll(multipleEntityFormula.getDirectEntityReferences());
		}

		traverse(formula);
	}

	/**
	 * Returns set of requirements to fetch entities with.
	 */
	@Nullable
	protected EntityFetchRequire getRequirements() {
		return this.requirements.getEntityFetch();
	}

	/**
	 * Traverses the formula into its children. Enable recursive traversal through formula tree.
	 */
	protected void traverse(@Nonnull Formula formula) {
		final boolean formerConjunctiveScope = this.conjunctiveScope;
		try {
			if (!FilterByVisitor.isConjunctiveFormula(formula.getClass())) {
				this.conjunctiveScope = false;
			}
			for (Formula innerFormula : formula.getInnerFormulas()) {
				innerFormula.accept(this);
			}
		} finally {
			this.conjunctiveScope = formerConjunctiveScope;
		}
	}

	/**
	 * Returns entity primary keys to fetch.
	 */
	@Nonnull
	private Bitmap getConjunctiveEntities() {
		if (this.estimatedBitmapCardinality > BITMAP_SIZE_THRESHOLD || this.conjunctiveEntityIds.isEmpty()) {
			return EmptyBitmap.INSTANCE;
		}
		Bitmap result = this.conjunctiveEntityIds.getFirst();
		for (int i = 1; i < this.conjunctiveEntityIds.size(); i++) {
			final PersistentRoaringBitmap roaringBitmapA = RoaringBitmapBackedBitmap.getRoaringBitmap(result);
			final PersistentRoaringBitmap roaringBitmapB = RoaringBitmapBackedBitmap.getRoaringBitmap(
				this.conjunctiveEntityIds.get(i)
			);
			result = new BaseBitmap(PersistentRoaringBitmap.and(roaringBitmapA, roaringBitmapB));
		}
		return result;
	}

	/**
	 * Returns true if there is any entity id known in conjunction scope and at least single {@link SelectionFormula}
	 * is present in the formula tree.
	 */
	private boolean isPrefetchPossible() {
		return !this.conjunctiveEntityIds.isEmpty() && !this.requirements.isEmpty() && this.estimatedBitmapCardinality <= BITMAP_SIZE_THRESHOLD;
	}

	/**
	 * Method returns the expected computational cost in case prefetch would not be executed. This number plays
	 * a key role in evaluating whether to execute optional prefetch or not. Only if our estimated price for
	 * prefetching would be less than result of this method, the prefetch would be executed.
	 */
	private long getExpectedComputationalCosts() {
		return this.expectedComputationalCosts;
	}

	/**
	 * Checks the original reference candidates or the resolved hierarchy nodes for rows that can survive a raise
	 * to partitioning. If the target carries no discovery metadata, checks the entire registry of the given
	 * reference and scope.
	 *
	 * @param referenceName the reference whose registry is checked for hierarchy and fallback targets
	 * @param scope         the scope whose registry is checked in the fallback
	 * @return true if no registry row matches discovery, or if the fallback registry is absent or empty
	 */
	private boolean hasNoVirtualPartition(@Nonnull String referenceName, @Nonnull Scope scope) {
		final ReducedIndexCandidates candidates = this.targetIndexes.getReducedIndexCandidates();
		if (candidates != null) {
			return candidates.splitter().apply(candidates.primaryKeys()).getVirtualCount() == 0;
		}
		if (this.targetIndexes.getRepresentedConstraint() instanceof HierarchyFilterConstraint hierarchy) {
			return this.hasNoVirtualHierarchyPartition(referenceName, hierarchy);
		}
		return this.queryContext
			.getIndexIfExists(
				new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, scope, referenceName),
				ReferencedTypeEntityIndex.class
			)
			.map(typeIndex -> typeIndex.getVirtualReferencePartitionIndex().isEmpty())
			.orElse(true);
	}

	/**
	 * Scans the owner rows of each target scope's registry for a referenced entity that matches a resolved hierarchy
	 * node in any target scope. Loads the memoized node bitmaps when the first row is available.
	 *
	 * @param referenceName the reference whose owner rows are scanned
	 * @param hierarchy     the constraint whose resolved nodes are checked
	 * @return true if none of the scanned rows references a resolved node
	 */
	private boolean hasNoVirtualHierarchyPartition(
		@Nonnull String referenceName, @Nonnull HierarchyFilterConstraint hierarchy
	) {
		final Set<Scope> scopes = this.targetIndexes.getScopes();
		Bitmap[] requestedNodes = null;
		for (final Scope scope : scopes) {
			final ReferencedTypeEntityIndex typeIndex = this.queryContext.getIndexIfExists(
				new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, scope, referenceName),
				ReferencedTypeEntityIndex.class
			).orElse(null);
			if (typeIndex == null) {
				continue;
			}
			final VirtualReferencePartitionIndex registry = typeIndex.getVirtualReferencePartitionIndex();
			if (registry.isEmpty()) {
				continue;
			}
			final VirtualReferencePartitionIndex.PartitionOwnerCursor cursor = registry.seekPartitionOwner(0);
			if (!cursor.next()) {
				continue;
			}
			if (requestedNodes == null) {
				// Each registry can match nodes selected in any of the target scopes.
				requestedNodes = new Bitmap[scopes.size()];
				final EntitySchemaContract entitySchema = this.queryContext.getSchema();
				int i = 0;
				for (final Scope nodeScope : scopes) {
					requestedNodes[i++] = this.queryContext.getResolvedHierarchyNodes(
						entitySchema, hierarchy, nodeScope
					);
				}
			}
			do {
				final int targetPrimaryKey = NumberUtils.unpackLow(cursor.ownerAndTarget());
				for (final Bitmap nodes : requestedNodes) {
					if (nodes.contains(targetPrimaryKey)) {
						return false;
					}
				}
			} while (cursor.next());
		}
		return true;
	}

	/**
	 * Tells whether the reference is indexed for partitioning in the given scope.
	 *
	 * @param entitySchema  the schema of the queried entity
	 * @param referenceName the name of the reference a reduced index of the winning index set belongs to
	 * @param scope         the scope of that reduced index
	 * @return true when the reference is indexed for partitioning in the scope
	 */
	private static boolean isIndexedForPartitioning(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull String referenceName,
		@Nonnull Scope scope
	) {
		final ReferenceSchemaContract referenceSchema = entitySchema.getReferenceOrThrowException(referenceName);
		return referenceSchema.getReferenceIndexType(scope) == ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING;
	}

}
