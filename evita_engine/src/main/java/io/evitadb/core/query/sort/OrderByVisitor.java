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

package io.evitadb.core.query.sort;

import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.ConstraintContainer;
import io.evitadb.api.query.ConstraintLeaf;
import io.evitadb.api.query.ConstraintVisitor;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.order.*;
import io.evitadb.api.query.order.Random;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.NamedSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.query.AttributeSchemaAccessor;
import io.evitadb.core.query.AttributeSchemaAccessor.AttributeTrait;
import io.evitadb.core.query.LocaleProvider;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.common.translator.SelfTraversingTranslator;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.core.query.sort.attribute.sorter.PreSortedRecordsSorter.MergeMode;
import io.evitadb.core.query.sort.attribute.translator.AttributeNaturalTranslator;
import io.evitadb.core.query.sort.attribute.translator.AttributeSetExactTranslator;
import io.evitadb.core.query.sort.attribute.translator.AttributeSetInFilterTranslator;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrenceRegistry;
import io.evitadb.core.query.sort.fulltext.translator.PlaceWeightTranslator;
import io.evitadb.core.query.sort.fulltext.translator.RelevanceTextTranslator;
import io.evitadb.core.query.sort.price.FilteredPricesSorter;
import io.evitadb.core.query.sort.price.PriceSortingSources;
import io.evitadb.core.query.sort.price.translator.PriceDiscountTranslator;
import io.evitadb.core.query.sort.price.translator.PriceNaturalTranslator;
import io.evitadb.core.query.sort.primaryKey.sorter.AscendingPrimaryKeySorter;
import io.evitadb.core.query.sort.primaryKey.translator.EntityPrimaryKeyExactTranslator;
import io.evitadb.core.query.sort.primaryKey.translator.EntityPrimaryKeyInFilterTranslator;
import io.evitadb.core.query.sort.primaryKey.translator.EntityPrimaryKeyNaturalTranslator;
import io.evitadb.core.query.sort.random.translator.RandomTranslator;
import io.evitadb.core.query.sort.reference.sorter.PickFirstReducedIndexResolver;
import io.evitadb.core.query.sort.reference.translator.ReferencePropertyTranslator;
import io.evitadb.core.query.sort.segment.translator.SegmentsTranslator;
import io.evitadb.core.query.sort.translator.OrderByTranslator;
import io.evitadb.core.query.sort.translator.OrderInScopeTranslator;
import io.evitadb.core.query.sort.translator.OrderingConstraintTranslator;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.analysis.AttributeNormalizationResolver;
import io.evitadb.index.attribute.SortIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.index.usage.SchemaCapabilityUsage;
import io.evitadb.utils.CollectionUtils;
import lombok.Getter;
import lombok.experimental.Delegate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static io.evitadb.utils.Assert.isPremiseValid;
import static java.util.Optional.ofNullable;

/**
 * This {@link ConstraintVisitor} translates tree of {@link OrderConstraint} to a composition of {@link Sorter}
 * Visitor represents the "planning" phase for the ordering resolution. The planning should be as light-weight as
 * possible.
 *
 * In constraint check mode (see {@link QueryPlanningContext#isConstraintCheckOnly()}) the ordering is translated
 * only to raise the same schema refusals and register the same capabilities as over data, and the sorter is thrown
 * away. The visitor then reads no index that holds data: the global indexes are replaced by empty stand-ins, and an
 * ordering by a referenced entity reads no target tree or reference partition. The mode exists so that a query proven
 * to match nothing is checked cheaply: fast, and allocating almost nothing whatever the size of the collections. See
 * {@link QueryPlanningContext#runInConstraintCheckMode(Runnable)} for why the mode exists and what every sort
 * translator owes it.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class OrderByVisitor implements ConstraintVisitor, LocaleProvider {
	private static final Map<Class<? extends OrderConstraint>, OrderingConstraintTranslator<? extends OrderConstraint>> TRANSLATORS;
	/**
	 * The entity indexes of a reference ordering, whose sort data live in the partitions of the reference instead.
	 */
	private static final EntityIndex[] EMPTY_ENTITY_INDEXES = new EntityIndex[0];

	/* initialize list of all FilterableConstraint handlers once for a lifetime */
	static {
		TRANSLATORS = CollectionUtils.createHashMap(8);
		TRANSLATORS.put(OrderBy.class, new OrderByTranslator());
		TRANSLATORS.put(AttributeNatural.class, new AttributeNaturalTranslator());
		TRANSLATORS.put(ReferenceProperty.class, new ReferencePropertyTranslator());
		TRANSLATORS.put(Random.class, new RandomTranslator());
		TRANSLATORS.put(PriceNatural.class, new PriceNaturalTranslator());
		TRANSLATORS.put(PriceDiscount.class, new PriceDiscountTranslator());
		TRANSLATORS.put(EntityPrimaryKeyInFilter.class, new EntityPrimaryKeyInFilterTranslator());
		TRANSLATORS.put(EntityPrimaryKeyNatural.class, new EntityPrimaryKeyNaturalTranslator());
		TRANSLATORS.put(EntityPrimaryKeyExact.class, new EntityPrimaryKeyExactTranslator());
		TRANSLATORS.put(AttributeSetInFilter.class, new AttributeSetInFilterTranslator());
		TRANSLATORS.put(AttributeSetExact.class, new AttributeSetExactTranslator());
		TRANSLATORS.put(Segments.class, new SegmentsTranslator());
		TRANSLATORS.put(OrderInScope.class, new OrderInScopeTranslator());
		TRANSLATORS.put(RelevanceText.class, new RelevanceTextTranslator());
		final PlaceWeightTranslator placeWeightTranslator = new PlaceWeightTranslator();
		TRANSLATORS.put(AttributeWeight.class, placeWeightTranslator);
		TRANSLATORS.put(AssociatedDataWeight.class, placeWeightTranslator);
		TRANSLATORS.put(ReferenceWeight.class, placeWeightTranslator);
		TRANSLATORS.put(EntityWeight.class, placeWeightTranslator);
	}

	/**
	 * Reference to the query context that allows to access entity bodies, indexes, original request and much more.
	 */
	@Getter @Delegate(excludes = {LocaleProvider.class, QueryPlanningContext.OccurrencePlanningMethods.class})
	private final QueryPlanningContext queryContext;
	/**
	 * Collection contains all alternative {@link TargetIndexes} sets that might already contain precalculated information
	 * related to {@link EntityIndex} that can be used to partially resolve input filter although the target index set
	 * is not used to resolve entire query filter.
	 */
	@Getter @Nonnull
	private final List<? extends TargetIndexes<?>> targetIndexes;
	/**
	 * Filter by visitor used for creating filtering formula.
	 */
	private final FilterByVisitor filterByVisitor;
	/** Candidate-local ranking registration, set by the root planner when requested. */
	@Nullable private OrderingOccurrenceRegistry orderingOccurrenceRegistry;
	/**
	 * Contains filtering formula tree that was used to produce results so that computed sub-results can be used for
	 * sorting.
	 */
	private final Formula filteringFormula;
	/**
	 * Shared membership check for price ordering when a Boolean price branch can be bypassed.
	 */
	@Nullable private Predicate<EntityContract> prefetchedPriceRecordCheck;
	/**
	 * Whether {@link #prefetchedPriceRecordCheck} was already resolved, so that a `null` result is not recomputed.
	 */
	private boolean prefetchedPriceRecordCheckResolved;
	/**
	 * Contemporary stack for auxiliary data resolved for each level of the query.
	 */
	private final Deque<ProcessingScope> scope = new ArrayDeque<>(16);
	/**
	 * Set while the sorters of a segment ordering are being created - see {@link #isWithinSegment()}.
	 */
	private boolean withinSegment;
	/** Predicate visible only while constructing the ordering of its segment. */
	@Getter @Nullable private Formula segmentFilteringFormula;
	/**
	 * Whether an explicit `inScope` encloses the order being visited. This belongs to the traversal,
	 * so it remains active while a segment collects its sorters in an isolated processing scope.
	 */
	private boolean withinExplicitScope;
	/**
	 * Whether another order follows the constraint being visited, in its own container or after an enclosing one.
	 * Only {@link #visitChildren(OrderConstraint[])} sets it, for each child it dispatches, and restores the previous
	 * value afterwards. The chains of a segment and of a reference ordering inherit the value of their enclosing
	 * constraint although their sorters are collected separately, so there it can be true with nothing following.
	 */
	@Getter private boolean followedByAnotherOrder;

	/**
	 * Shares the prefetch membership check across all price orderings based on this filter tree.
	 *
	 * @param priceSources selling-price record sources of the price order
	 * @return the shared membership check, or `null` when no price filter can be bypassed by a disjunction or
	 *         negation, or when no prefetch price filter exists
	 */
	@Nullable
	public Predicate<EntityContract> getPrefetchedPriceRecordCheck(
		@Nonnull PriceSortingSources priceSources
	) {
		if (this.filterByVisitor == null || !this.filterByVisitor.isPrefetchedPriceFilterInBooleanBranch()) {
			return null;
		}
		if (!this.prefetchedPriceRecordCheckResolved) {
			this.prefetchedPriceRecordCheck =
				FilteredPricesSorter.getPrefetchedPriceRecordCheck(this.queryContext, priceSources);
			this.prefetchedPriceRecordCheckResolved = true;
		}
		return this.prefetchedPriceRecordCheck;
	}

	/**
	 * Method creates the {@link Sorter} implementation that could be used for sorting primary keys of entities
	 * in (referenced not queried) `entityCollection` in specified scopes. A scope the collection holds no entity of
	 * contributes no sorter, but the ordering is translated over an empty index of that scope as well, so that it is
	 * checked against the schema in every scope whether or not an entity happens to live there.
	 *
	 * The ordering is translated in a nested query context of `entityCollection`, which never builds a plan of its
	 * own, so the schema capabilities the ordering requests there are handed to the passed `queryContext` before the
	 * sorter is returned - the context the sorter was created for, which counts them with the logical query it belongs
	 * to (see {@link QueryPlanningContext#drainRequestedCapabilitiesToCount()}). The hand-over is what makes the
	 * ordering count at any depth: a sorter created while another sorter's ordering is translated - an ordering by a
	 * property of an entity the ordered entity references - hands its requests to the nested context of the enclosing
	 * sorter, which hands them on with its own.
	 *
	 * An enclosing schema check uses stand-ins for every scope and traverses the same ordering constraints.
	 *
	 * @param orderBy ordering to translate
	 * @param locale locale of the ordering, NULL when absent
	 * @param entityCollection collection of the ordered entities
	 * @param stepDescriptionSupplier description of the ordering for telemetry
	 * @param queryContext context that receives the capabilities requested during translation
	 * @param scopes scopes in which ordering applies
	 * @return a nested sorter; in a schema-only check it holds no sorter, the ordering having been translated only for
	 *         its refusals and capability requests
	 */
	@Nonnull
	public static NestedContextSorter createSorter(
		@Nonnull ConstraintContainer<OrderConstraint> orderBy,
		@Nullable Locale locale,
		@Nonnull EntityCollection entityCollection,
		@Nonnull Supplier<String> stepDescriptionSupplier,
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull Set<Scope> scopes
	) {
		final String entityType = entityCollection.getEntityType();
		try {
			queryContext.pushStep(
				QueryPhase.PLANNING_SORT,
				stepDescriptionSupplier
			);
			// we have to create and trap the nested query context here to carry it along with the sorter
			// otherwise the sorter will target and use the incorrectly originally queried (prefetched) entities
			final QueryPlanningContext nestedQueryContext = entityCollection.createQueryContext(
				queryContext,
				queryContext.getEvitaRequest().deriveCopyWith(
					entityType,
					null,
					new OrderBy(orderBy.getChildren()),
					locale,
					scopes
				),
				queryContext.getEvitaSession()
			);

			final boolean checkOnly = queryContext.isConstraintCheckOnly();
			final GlobalEntityIndex[] entityIndexes = checkOnly ? new GlobalEntityIndex[0] : scopes.stream()
				.map(scope -> entityCollection.getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL, scope)))
				.map(GlobalEntityIndex.class::cast)
				.filter(Objects::nonNull)
				.toArray(GlobalEntityIndex[]::new);
			// A check translates every scope over a stand-in. A data plan checks scopes with no index the same way.
			final GlobalEntityIndex[] emptyIndexes = scopes.stream()
				.filter(
					scope -> checkOnly || entityCollection.getIndexByKeyIfExists(
						new EntityIndexKey(EntityIndexType.GLOBAL, scope)
					) == null
				)
				.map(scope -> GlobalEntityIndex.createEmptyIndex(entityType, scope))
				.toArray(GlobalEntityIndex[]::new);
			if (emptyIndexes.length > 0) {
				translateNestedOrderBy(orderBy, locale, entityCollection, nestedQueryContext, emptyIndexes);
			}
			final List<Sorter> sorters = entityIndexes.length == 0 ?
				List.of() :
				translateNestedOrderBy(orderBy, locale, entityCollection, nestedQueryContext, entityIndexes);
			// the nested context is thrown away with its plan never built - what the ordering named is counted only
			// when the context the sorter is created for takes it over
			for (final SchemaCapabilityUsage requestedCapability : nestedQueryContext.drainRequestedCapabilities()) {
				queryContext.registerRequestedCapability(requestedCapability);
			}
			return new NestedContextSorter(
				nestedQueryContext.createExecutionContext(),
				stepDescriptionSupplier,
				sorters
			);
		} finally {
			queryContext.popStep();
		}
	}

	/**
	 * Translates the ordering of the entities of `entityCollection` over the passed indexes in the nested query
	 * context created by `createSorter`.
	 *
	 * The schema capabilities the ordering names are recorded in the nested query context, whose collection declares
	 * them. That context builds no plan, so `createSorter` hands them over to the context it creates the sorter for.
	 *
	 * @param orderBy            the ordering to translate
	 * @param locale             the locale of the ordering, NULL when there is none
	 * @param entityCollection   the collection of the entities to order
	 * @param nestedQueryContext the nested query context targeting `entityCollection`
	 * @param entityIndexes      the global indexes of the entities, one per scope
	 * @return the sorters of the ordering
	 */
	@Nonnull
	private static List<Sorter> translateNestedOrderBy(
		@Nonnull ConstraintContainer<OrderConstraint> orderBy,
		@Nullable Locale locale,
		@Nonnull EntityCollection entityCollection,
		@Nonnull QueryPlanningContext nestedQueryContext,
		@Nonnull GlobalEntityIndex[] entityIndexes
	) {
		// create a visitor
		final OrderByVisitor orderByVisitor = new OrderByVisitor(nestedQueryContext);
		// now analyze the filter by in a nested context with exchanged primary entity index
		return orderByVisitor.executeInContext(
			entityIndexes,
			entityCollection.getEntityType(),
			locale,
			new AttributeSchemaAccessor(
				nestedQueryContext.getCatalogSchema(), entityCollection.getSchema(), null, nestedQueryContext
			),
			() -> {
				orderByVisitor.visitChildren(orderBy.getChildren());
				// create a deferred sorter that will log the execution time to query telemetry
				return orderByVisitor.getSorters();
			}
		);
	}

	public OrderByVisitor(@Nonnull QueryPlanningContext queryContext) {
		this(
			queryContext, Collections.emptyList(), null, null,
			new AttributeSchemaAccessor(queryContext)
		);
	}

	/**
	 * Creates the sorter visitor for a main plan candidate and registers its root deque when capture is active.
	 *
	 * @param queryContext context of the planned query
	 * @param targetIndexes index selections available during sorter planning
	 * @param filterByVisitor visitor that planned the candidate's main filter
	 * @param filteringFormula candidate's optimized main filter
	 * @param orderingOccurrenceRegistry candidate ranking metadata, null when inactive
	 */
	public OrderByVisitor(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull List<? extends TargetIndexes<?>> targetIndexes,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull Formula filteringFormula,
		@Nullable OrderingOccurrenceRegistry orderingOccurrenceRegistry
	) {
		this(
			queryContext, targetIndexes, filterByVisitor, filteringFormula,
			new AttributeSchemaAccessor(queryContext)
		);
		this.orderingOccurrenceRegistry = orderingOccurrenceRegistry;
		if (orderingOccurrenceRegistry != null) {
			orderingOccurrenceRegistry.trackSorterDeque(getProcessingScope().sorters());
		}
	}

	/**
	 * Creates an ordering visitor and loads its initial entity indexes for data planning.
	 *
	 * @param queryContext context supplying the ordering scope and schema
	 * @param targetIndexes candidate indexes available to the query
	 * @param filterByVisitor visitor that translated the filter, NULL for an independent ordering
	 * @param filteringFormula planned filter, NULL for an independent ordering
	 * @param attributeSchemaAccessor resolves attributes named by the ordering
	 */
	public OrderByVisitor(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull List<? extends TargetIndexes<?>> targetIndexes,
		@Nullable FilterByVisitor filterByVisitor,
		@Nullable Formula filteringFormula,
		@Nonnull AttributeSchemaAccessor attributeSchemaAccessor
	) {
		this.queryContext = queryContext;
		this.targetIndexes = targetIndexes;
		this.filterByVisitor = filterByVisitor;
		this.filteringFormula = filteringFormula;
		final LinkedList<Set<Scope>> scopes = new LinkedList<>();
		final Set<Scope> requestedScopes = this.queryContext.getScopes();
		scopes.add(requestedScopes);
		this.scope.push(
			new ProcessingScope(
				scopes,
				queryContext.isConstraintCheckOnly() ? EMPTY_ENTITY_INDEXES :
					Arrays.stream(Scope.values())
						.filter(requestedScopes::contains)
						.map(this.queryContext::getGlobalEntityIndexIfExists)
						.filter(Optional::isPresent)
						.map(Optional::get)
						.toArray(EntityIndex[]::new),
				null,
				this.queryContext.isEntityTypeKnown() ?
					this.queryContext.getSchema().getName() : null,
				this.queryContext.isEntityTypeKnown() ? this.queryContext.getSchema().getName() : null,
				null,
				null,
				attributeSchemaAccessor,
				new ArrayDeque<>(16),
				null,
				null
			)
		);
	}

	/**
	 * Returns the registry available to relevance and segment translators.
	 *
	 * @return the current candidate's registry, null when inactive
	 */
	@Nullable
	public OrderingOccurrenceRegistry getOrderingOccurrenceRegistry() {
		return this.orderingOccurrenceRegistry;
	}

	/**
	 * Returns the created list of sorters from the ordering query source tree or default {@link NoSorter} instance.
	 */
	@Nonnull
	public List<Sorter> getSorters() {
		final ProcessingScope currentScope = getProcessingScope();
		final Deque<Sorter> currentSorters = currentScope.sorters();
		if (currentSorters.isEmpty()) {
			return List.of(NoSorter.INSTANCE);
		} else {
			final List<Sorter> sorters = new ArrayList<>(currentSorters.size() + 1);
			boolean ascendingKeySorterPresent = false;
			for (Sorter nextSorter : currentSorters) {
				if (nextSorter instanceof NoSorter || nextSorter instanceof AscendingPrimaryKeySorter) {
					ascendingKeySorterPresent = true;
				}
				sorters.add(nextSorter);
			}
			if (!ascendingKeySorterPresent) {
				// only an unscoped ascending key sorter accounts for every remaining record
				sorters.add(NoSorter.INSTANCE);
			}
			return sorters;
		}
	}

	/**
	 * Collects and isolates a new sorter within a new processing scope.
	 * It temporarily pushes a new {@link ProcessingScope} onto the current scope stack,
	 * assigns it the current context values, and subsequently pops it after the sorter is retrieved.
	 *
	 * @param lambda the lambda to execute within the isolated scope that creates and registers the sorter chain
	 * @return the created {@link Sorter} from the ordering query source tree or default {@link NoSorter} instance
	 */
	@Nonnull
	public final List<Sorter> collectIsolatedSorters(@Nonnull Runnable lambda) {
		return collectIsolatedSorters(lambda, true);
	}

	/**
	 * Collects the sorters of a segment ordering: the lambda registers them within an isolated processing scope
	 * exactly as in {@link #collectIsolatedSorters(Runnable)}, but the result lacks the default {@link NoSorter} that
	 * {@link #getSorters()} appends to every chain lacking one, and while the lambda runs {@link #isWithinSegment()}
	 * answers `true`. The result therefore holds only the sorters the ordering constraints produced themselves - it
	 * may be empty - and the records none of them can sort stay unsorted, so that they fall out of the segment.
	 *
	 * @param predicate memoized predicate and scoring carrier of this segment, NULL for an unfiltered segment
	 * @param lambda the lambda to execute within the isolated scope that creates and registers the sorter chain
	 * @return the sorters registered by the lambda in registration order, possibly an empty list
	 */
	@Nonnull
	public final List<Sorter> collectSegmentSorters(@Nullable Formula predicate, @Nonnull Runnable lambda) {
		final boolean previouslyWithinSegment = this.withinSegment;
		final Formula previousPredicate = this.segmentFilteringFormula;
		this.segmentFilteringFormula = predicate;
		this.withinSegment = true;
		try {
			return collectIsolatedSorters(lambda, false);
		} finally {
			this.withinSegment = previouslyWithinSegment;
			this.segmentFilteringFormula = previousPredicate;
		}
	}

	/**
	 * Returns `true` while the sorters of a segment ordering are being created (see
	 * {@link #collectSegmentSorters(Formula, Runnable)}). A segment takes only the entities its ordering can sort, so a
	 * translator must neither register a sorter that places entities lacking the sorted data, nor a prefetch
	 * comparator that sorts them - outside a segment, such a fallback keeps the entities in the ordering.
	 *
	 * @return `true` within a segment ordering
	 */
	public boolean isWithinSegment() {
		return this.withinSegment;
	}

	/**
	 * Runs the lambda within a new isolated {@link ProcessingScope} and returns the sorters it registered.
	 *
	 * @param lambda              the lambda that creates and registers the sorter chain
	 * @param appendDefaultSorter `true` to return {@link #getSorters()} - ending with the default {@link NoSorter}
	 *                            when the chain lacks one - `false` to return the registered sorters only
	 * @return the collected sorters
	 */
	@Nonnull
	private List<Sorter> collectIsolatedSorters(@Nonnull Runnable lambda, boolean appendDefaultSorter) {
		try {
			final ProcessingScope currentScope = getProcessingScope();
			final LinkedList<Set<Scope>> requestedScopes = new LinkedList<>();
			requestedScopes.push(currentScope.getScopes());
			this.scope.push(
				new ProcessingScope(
					// the requested scopes never change
					requestedScopes,
					currentScope.entityIndex(),
					currentScope.referencePartitions(),
					currentScope.entityType(),
					currentScope.attributeOwnerType(),
					currentScope.referenceSchema(),
					currentScope.locale(),
					currentScope.attributeSchemaAccessor(),
					new ArrayDeque<>(16),
					currentScope.mergeModeDefinition(),
					currentScope.pickFirstIndexResolver()
				)
			);
			lambda.run();
			return appendDefaultSorter ? getSorters() : new ArrayList<>(getProcessingScope().sorters());
		} finally {
			this.scope.pop();
		}
	}

	/**
	 * Sets different {@link EntityIndex} to be used in scope of lambda.
	 */
	public final <T> T executeInContext(
		@Nonnull EntityIndex[] entityIndex,
		@Nullable String entityType,
		@Nullable Locale locale,
		@Nonnull AttributeSchemaAccessor attributeSchemaAccessor,
		@Nonnull Supplier<T> lambda
	) {
		try {
			final ProcessingScope processingScope = getProcessingScope();
			final LinkedList<Set<Scope>> requestedScopes = new LinkedList<>();
			requestedScopes.push(processingScope.getScopes());
			this.scope.push(
				new ProcessingScope(
					requestedScopes,
					entityIndex,
					null,
					entityType,
					entityType,
					null,
					locale,
					attributeSchemaAccessor,
					processingScope.sorters(),
					null,
					null
				)
			);
			return lambda.get();
		} finally {
			this.scope.pop();
		}
	}

	/**
	 * Sets the partitions of a reference to be used in scope of lambda, which orders entities by the reference.
	 *
	 * @param referencePartitions     partitions of the reference, used by consumers that need them at planning time;
	 *                                ignored in favour of the resolver's planning partitions when a resolver is passed
	 * @param referenceSchema         the reference the entities are ordered by
	 * @param locale                  locale of the ordering or `null` for the locale of the query
	 * @param attributeSchemaAccessor accessor of the reference attribute schemas
	 * @param mergeMode               how the sorted values of multiple reduced indexes are combined
	 * @param pickFirstIndexResolver  resolver of the reduced indexes for a `pickFirst` ordering, `null` otherwise
	 * @param lambda                  the lambda creating the sorters
	 * @return the result of the lambda
	 */
	public final <T> T executeInContext(
		@Nonnull ReferencePartition[] referencePartitions,
		@Nonnull ReferenceSchema referenceSchema,
		@Nullable Locale locale,
		@Nonnull AttributeSchemaAccessor attributeSchemaAccessor,
		@Nullable MergeModeDefinition mergeMode,
		@Nullable PickFirstReducedIndexResolver pickFirstIndexResolver,
		@Nonnull Supplier<T> lambda
	) {
		try {
			final ProcessingScope processingScope = getProcessingScope();
			final LinkedList<Set<Scope>> requestedScopes = new LinkedList<>();
			requestedScopes.push(processingScope.getScopes());
			this.scope.push(
				new ProcessingScope(
					requestedScopes,
					EMPTY_ENTITY_INDEXES,
					referencePartitions,
					referenceSchema.getReferencedEntityType(),
					processingScope.attributeOwnerType(),
					referenceSchema,
					locale,
					attributeSchemaAccessor,
					processingScope.sorters(),
					mergeMode,
					pickFirstIndexResolver
				)
			);
			return lambda.get();
		} finally {
			this.scope.pop();
		}
	}

	/**
	 * Returns current processing scope.
	 */
	@Nonnull
	public ProcessingScope getProcessingScope() {
		if (this.scope.isEmpty()) {
			throw new GenericEvitaInternalError("Scope should never be empty");
		} else {
			return this.scope.peek();
		}
	}

	/**
	 * Resolves policy from the collection owning the current sort scope, including traversed entity scopes.
	 *
	 * @return resolver for the attribute-owning collection of the current scope
	 */
	@Nonnull
	public AttributeNormalizationResolver getAttributeNormalizationResolver() {
		return this.queryContext.getAttributeNormalizationResolver(
			getProcessingScope().attributeOwnerType(), "normalize sort keys"
		);
	}

	/**
	 * Reports whether the current ordering applies to a subset of the queried scopes.
	 *
	 * @return true when an ordering scope restricts the queried scopes
	 */
	public boolean isOrderingScopeNarrowed() {
		return !getProcessingScope().getScopes().containsAll(this.queryContext.getScopes());
	}

	/**
	 * Reports whether an explicit scope must restrict fetched-reference targets.
	 * The comparator can supply target keys from outside the scopes the nested plan searches.
	 *
	 * @return true within an explicit scope in a fetched-reference ordering plan
	 */
	public boolean isScopedFetchedReferenceOrdering() {
		return this.withinExplicitScope && this.queryContext.isFetchedReferenceOrdering();
	}

	/**
	 * Returns the primary keys of the records of the ordered scopes when an `inScope` container narrows them below the
	 * scopes of the query, and `null` when the ordering applies to every queried scope. An entity-level ordering whose
	 * sorter cannot tell the scopes apart (primary key and price orders) wraps it in a {@link ScopedSorter} with these
	 * records, so that it sorts only the entities of its scope. Nested reference orderings use the same restriction
	 * on their selected owners while retaining the enclosing traversal blocks. A query without a collection has no
	 * collection index telling which records a scope holds and gets `null`.
	 *
	 * @return the records of the ordered scopes, or `null` when the ordering is not narrowed
	 */
	@Nullable
	public Bitmap getRecordsOfNarrowedScopes() {
		return getRecordsOfNarrowedScopes(false);
	}

	/**
	 * Returns the primary keys of the records of the ordered scopes when a sorter needs its input restricted to them:
	 * when an `inScope` container narrows the queried scopes, and with `constrainNestedInput` also in a nested query
	 * whose ordering covers all of its scopes, because a nested sorter can receive reference keys selected outside
	 * its planning scopes. A schema-only check reads no scope records and restricts the input to an empty bitmap -
	 * its sorter is thrown away unused.
	 *
	 * @param constrainNestedInput whether a nested query restricts the input of its sorter to the ordered scopes
	 *                             even when they are not narrowed
	 * @return the ordered scope keys, an empty bitmap in a schema-only check, or `null` when no restriction applies or
	 *         the query has no collection
	 */
	@Nullable
	public Bitmap getRecordsOfNarrowedScopes(boolean constrainNestedInput) {
		final ProcessingScope processingScope = getProcessingScope();
		final Set<Scope> orderedScopes = processingScope.getScopes();
		if (
			!this.queryContext.isEntityTypeKnown() ||
				!isOrderingScopeNarrowed() && !(constrainNestedInput && this.queryContext.isNestedQuery())
		) {
			return null;
		}
		if (this.queryContext.isConstraintCheckOnly()) {
			return EmptyBitmap.INSTANCE;
		}
		final List<PersistentRoaringBitmap> scopeRecords = new ArrayList<>(orderedScopes.size());
		for (Scope scope : orderedScopes) {
			this.queryContext.getGlobalEntityIndexIfExists(scope)
				.ifPresent(
					index -> scopeRecords.add(RoaringBitmapBackedBitmap.getRoaringBitmap(index.getAllPrimaryKeys()))
				);
		}
		if (scopeRecords.isEmpty()) {
			return EmptyBitmap.INSTANCE;
		} else if (scopeRecords.size() == 1) {
			return new BaseBitmap(scopeRecords.get(0));
		} else {
			return new BaseBitmap(
				PersistentRoaringBitmap.or(scopeRecords.toArray(PersistentRoaringBitmap[]::new))
			);
		}
	}

	/**
	 * Restricts the sorter to the ordered scopes when they narrow the query or are explicit in a fetched-reference
	 * ordering. Entities in other scopes pass on to the next sorter.
	 *
	 * @param sorter the sorter that cannot tell the scopes of the entities apart
	 * @return the sorter restricted to the ordered scopes when a scope gate applies, otherwise the passed sorter
	 */
	@Nonnull
	public Sorter restrictToOrderedScopes(@Nonnull Sorter sorter) {
		final Bitmap recordsOfNarrowedScopes = getRecordsOfNarrowedScopes(isScopedFetchedReferenceOrdering());
		return recordsOfNarrowedScopes == null ? sorter : new ScopedSorter(recordsOfNarrowedScopes, sorter);
	}

	/**
	 * Returns the resolver of the reduced indexes of the enclosing `pickFirst` reference ordering, limited to the
	 * scopes the current ordering sorts - an `inScope` container nested in the reference ordering narrows them below
	 * the scopes the resolver was created for, and neither route may then sort the owners of the other scopes.
	 *
	 * @return the resolver limited to the ordered scopes, or `null` outside a `pickFirst` reference ordering
	 */
	@Nullable
	public PickFirstReducedIndexResolver getPickFirstIndexResolver() {
		final ProcessingScope processingScope = getProcessingScope();
		final PickFirstReducedIndexResolver resolver = processingScope.pickFirstIndexResolver();
		return resolver == null ? null : resolver.restrictTo(processingScope.getScopes());
	}

	/**
	 * Returns the indexes supplying the sort data of the ordered entities themselves, limited to the scopes the
	 * ordering applies to. Within a reference ordering the sort data live in the partitions of the reference - see
	 * {@link #getPartitionsForSort()}.
	 *
	 * @return the indexes of the ordered scopes
	 * @throws GenericEvitaInternalError when called within a reference ordering
	 */
	@Nonnull
	public EntityIndex[] getIndexesForSort() {
		final ProcessingScope theScope = this.scope.peek();
		isPremiseValid(theScope != null, "Scope is unexpectedly empty!");
		isPremiseValid(
			theScope.referenceSchema() == null,
			"Within a reference ordering the sort data must be read from the reference partitions!"
		);
		return retainOrderedScopes(theScope.entityIndex(), theScope.getScopes());
	}

	/**
	 * Returns the partitions of the reference the current reference ordering sorts by - materialized
	 * {@link io.evitadb.index.ReducedEntityIndex reduced entity indexes} and
	 * {@link io.evitadb.index.VirtualReferencePartition virtual partitions} of the registered single-owner partitions,
	 * which have no sort or chain index of their own and are answered from the registry row.
	 *
	 * Within a `pickFirst` reference ordering the partitions depend on the selection and are resolved at execution time
	 * by {@link ProcessingScope#pickFirstIndexResolver()}; a consumer asking for them at planning time gets
	 * {@link PickFirstReducedIndexResolver#getPlanningIndexes()}.
	 *
	 * @return the partitions of the ordered scopes in target order
	 * @throws GenericEvitaInternalError when called outside a reference ordering
	 */
	@Nonnull
	public ReferencePartition[] getPartitionsForSort() {
		final ProcessingScope theScope = this.scope.peek();
		isPremiseValid(theScope != null, "Scope is unexpectedly empty!");
		final PickFirstReducedIndexResolver resolver = getPickFirstIndexResolver();
		if (resolver != null) {
			return resolver.getPlanningIndexes();
		}
		final ReferencePartition[] partitions = theScope.referencePartitions();
		isPremiseValid(partitions != null, "Reference partitions are available only within a reference ordering!");
		final Set<Scope> orderedScopes = theScope.getScopes();
		return orderedScopes.containsAll(this.queryContext.getScopes()) ? partitions :
			Arrays.stream(partitions)
				.filter(partition -> orderedScopes.contains(partition.getIndexKey().scope()))
				.toArray(ReferencePartition[]::new);
	}

	/**
	 * Returns the indexes of the passed scopes. The array is returned as is when every index belongs to one of them -
	 * the common case without an `inScope` container - so that nothing is allocated.
	 *
	 * @param indexes       the indexes of the processing scope
	 * @param orderedScopes the scopes the ordering applies to
	 * @return the indexes of the ordered scopes
	 */
	@Nonnull
	private static EntityIndex[] retainOrderedScopes(
		@Nonnull EntityIndex[] indexes,
		@Nonnull Set<Scope> orderedScopes
	) {
		int retained = 0;
		for (EntityIndex index : indexes) {
			if (orderedScopes.contains(index.getIndexKey().scope())) {
				retained++;
			}
		}
		if (retained == indexes.length) {
			return indexes;
		}
		final EntityIndex[] result = new EntityIndex[retained];
		int position = 0;
		for (EntityIndex index : indexes) {
			if (orderedScopes.contains(index.getIndexKey().scope())) {
				result[position++] = index;
			}
		}
		return result;
	}

	/**
	 * Returns locale valid for this processing scope or the entire query context.
	 */
	@Override
	@Nullable
	public Locale getLocale() {
		return ofNullable(getProcessingScope().locale()).orElseGet(this.queryContext::getLocale);
	}

	/**
	 * Visits children in order, preserving the position of each child relative to its siblings and the constraints
	 * following its container in the same sorter chain.
	 *
	 * @param children the declared ordering constraints
	 */
	public void visitChildren(@Nonnull OrderConstraint[] children) {
		final boolean followedByOuterOrder = this.followedByAnotherOrder;
		try {
			for (int i = 0; i < children.length; i++) {
				this.followedByAnotherOrder = followedByOuterOrder || i < children.length - 1;
				children[i].accept(this);
			}
		} finally {
			this.followedByAnotherOrder = followedByOuterOrder;
		}
	}

	/**
	 * Visits an explicit scope container's orders under its scope and raises {@link #withinExplicitScope} for them.
	 * Both the enclosing scope and the previous flag value are restored afterwards, even when a child fails.
	 *
	 * @param scopeToUse the scope named by the container
	 * @param children the orders declared inside the container
	 */
	public void visitChildrenInScope(@Nonnull Scope scopeToUse, @Nonnull OrderConstraint[] children) {
		final Deque<Set<Scope>> requestedScopes = getProcessingScope().requiredScopes();
		final boolean previouslyWithinExplicitScope = this.withinExplicitScope;
		requestedScopes.push(EnumSet.of(scopeToUse));
		this.withinExplicitScope = true;
		try {
			visitChildren(children);
		} finally {
			this.withinExplicitScope = previouslyWithinExplicitScope;
			requestedScopes.pop();
		}
	}

	@Override
	public void visit(@Nonnull Constraint<?> constraint) {
		final OrderConstraint orderConstraint = (OrderConstraint) constraint;

		@SuppressWarnings("unchecked") final OrderingConstraintTranslator<OrderConstraint> translator =
			(OrderingConstraintTranslator<OrderConstraint>) TRANSLATORS.get(orderConstraint.getClass());
		isPremiseValid(
			translator != null,
			"No translator found for constraint `" + orderConstraint.getClass() + "`!"
		);

		// if query is a container query
		final Stream<Sorter> currentSorters;
		if (orderConstraint instanceof ConstraintContainer) {
			@SuppressWarnings("unchecked") final ConstraintContainer<OrderConstraint> container = (ConstraintContainer<OrderConstraint>) orderConstraint;
			// process children constraints
			if (!(translator instanceof SelfTraversingTranslator)) {
				visitChildren(container.getChildren());
			}
			// process the container query itself
			currentSorters = translator.createSorter(orderConstraint, this);
		} else if (orderConstraint instanceof ConstraintLeaf) {
			// process the leaf query
			currentSorters = translator.createSorter(orderConstraint, this);
		} else {
			// sanity check only
			throw new GenericEvitaInternalError("Should never happen");
		}
		// compose sorters one after another
		final ProcessingScope processingScope = getProcessingScope();
		final Deque<Sorter> sortersQueue = processingScope.sorters();
		if (processingScope.referenceSchema() == null) {
			if (this.orderingOccurrenceRegistry == null) {
				currentSorters.forEach(sortersQueue::add);
			} else {
				appendRecordedRootSorters(
					this.orderingOccurrenceRegistry, sortersQueue, currentSorters, orderConstraint
				);
			}
		} else {
			// restrict each child independently, preserving the block for its following child orderings
			final Bitmap scopeRecords = getRecordsOfNarrowedScopes();
			if (this.orderingOccurrenceRegistry == null) {
				currentSorters.forEach(
					sorter -> sortersQueue.add(scopeRecords == null ? sorter : new ScopedSorter(scopeRecords, sorter))
				);
			} else {
				appendRecordedReferenceSorters(this.orderingOccurrenceRegistry, sortersQueue, currentSorters,
					orderConstraint, processingScope.referenceSchema().getName(), scopeRecords);
			}
		}
	}

	/**
	 * Appends sorters emitted in a processing scope without a reference schema and records their origins, with no
	 * inline reference marker, as the translator emits them.
	 *
	 * @param registry recording state of the candidate
	 * @param queue destination deque of the current scope
	 * @param sorters sorters emitted by the translator
	 * @param origin constraint that emitted the sorters
	 */
	private static void appendRecordedRootSorters(
		@Nonnull OrderingOccurrenceRegistry registry, @Nonnull Deque<Sorter> queue,
		@Nonnull Stream<Sorter> sorters, @Nonnull OrderConstraint origin
	) {
		sorters.forEach(sorter -> {
			queue.add(sorter);
			registry.recordSorterOrigin(queue, sorter, origin, null);
		});
	}

	/**
	 * Appends each reference sorter with its scope restriction and records the actual deque element.
	 *
	 * @param registry recording state of the candidate
	 * @param queue destination deque, possibly shared with the enclosing ordering
	 * @param sorters sorters emitted by the translator
	 * @param origin constraint that emitted the sorters
	 * @param referenceName reference of the enclosing reference ordering, recorded as the inline marker when the
	 * queue is tracked
	 * @param scopeRecords owners in the narrowed scope, null for unrestricted input
	 */
	private static void appendRecordedReferenceSorters(
		@Nonnull OrderingOccurrenceRegistry registry, @Nonnull Deque<Sorter> queue,
		@Nonnull Stream<Sorter> sorters, @Nonnull OrderConstraint origin, @Nonnull String referenceName,
		@Nullable Bitmap scopeRecords
	) {
		sorters.forEach(sorter -> {
			final Sorter added = scopeRecords == null ? sorter : new ScopedSorter(scopeRecords, sorter);
			queue.add(added);
			registry.recordSorterOrigin(queue, added, origin, referenceName);
		});
	}

	/**
	 * Returns whether this visitor orders the entities of the main query, whose filtering formula and filter visitor
	 * are available through {@link #getFilteringFormula()} and {@link #getFilterByVisitor()}. A visitor created for a
	 * nested ordering of other entities has neither, and those methods throw there.
	 *
	 * @return true for the visitor of the main query
	 */
	public boolean isMainQueryContext() {
		return this.filteringFormula != null;
	}

	/**
	 * Returns the filtering formula that was used to produce results so that computed sub-results can be used for
	 * sorting. This formula could be looked up for additional information related to queried entity type.
	 * @return the filtering formula
	 */
	@Nonnull
	public Formula getFilteringFormula() {
		if (this.filteringFormula == null) {
			throw new EvitaInvalidUsageException(
				"Accessing this kind of information is available only from the main query context. " +
					"Current ordering context relates to `" + this.queryContext.getEntityType() + "`!"
			);
		} else {
			return this.filteringFormula;
		}
	}

	/**
	 * Returns the filter by visitor used for creating filtering formula.
	 * @return the filter by visitor
	 */
	@Nonnull
	public FilterByVisitor getFilterByVisitor() {
		if (this.filterByVisitor == null) {
			throw new EvitaInvalidUsageException(
				"Accessing this kind of information is available only from the main query context. " +
					"Current ordering context relates to `" + this.queryContext.getEntityType() + "`!"
			);
		} else {
			return this.filterByVisitor;
		}
	}

	/**
	 * Processing scope contains contextual information that could be overridden in {@link OrderingConstraintTranslator}
	 * implementations to exchange indexes that are being used, suppressing certain query evaluation or accessing
	 * attribute schema information.
	 *
	 * @param requiredScopes          contains set of scopes that are requested in input query
	 * @param entityIndex             contains index, that should be used for accessing {@link SortIndex} of the ordered
	 *                                entities, empty within a reference ordering
	 * @param referencePartitions     contains the partitions of the reference a reference ordering sorts by, `null`
	 *                                outside of such ordering
	 * @param entityType              contains entity type the context refers to
	 * @param attributeOwnerType      collection owning the attributes; reference attributes belong to the source collection
	 * @param referenceSchema         contains reference schema the scope relates to
	 * @param locale                  contains locale the context refers to
	 * @param attributeSchemaAccessor consumer verifies prerequisites in attribute schema via {@link AttributeSchemaContract}
	 * @param sorters                 contains the stack of sorters that are being composed on particular level of the query
	 * @param mergeModeDefinition     contains the mode of combining sorted values of multiple reduced indexes
	 * @param pickFirstIndexResolver  resolves the reduced indexes of a `pickFirst` reference ordering at execution time,
	 *                                `null` outside of such ordering
	 */
	public record ProcessingScope(
		@Nonnull Deque<Set<Scope>> requiredScopes,
		@Nonnull EntityIndex[] entityIndex,
		@Nullable ReferencePartition[] referencePartitions,
		@Nullable String entityType,
		@Nullable String attributeOwnerType,
		@Nullable ReferenceSchema referenceSchema,
		@Nullable Locale locale,
		@Nonnull AttributeSchemaAccessor attributeSchemaAccessor,
		@Nonnull Deque<Sorter> sorters,
		@Nullable MergeModeDefinition mergeModeDefinition,
		@Nullable PickFirstReducedIndexResolver pickFirstIndexResolver
	) {

		/**
		 * Returns attribute schema for attribute of passed name.
		 */
		@Nonnull
		public AttributeSchemaContract getAttributeSchema(@Nonnull String theAttributeName, @Nonnull AttributeTrait... attributeTraits) {
			return this.attributeSchemaAccessor.getAttributeSchema(theAttributeName, getScopes(), attributeTraits);
		}

		/**
		 * Returns sortable attribute compound or sortable attribute schema for attribute of passed name.
		 */
		@Nonnull
		public NamedSchemaContract getAttributeSchemaOrSortableAttributeCompound(@Nonnull String theAttributeName) {
			return this.attributeSchemaAccessor.getAttributeSchemaOrSortableAttributeCompound(theAttributeName, getScopes());
		}

		/**
		 * Returns new attribute schema accessor that delegates lookup for attribute schema to appropriate reference
		 * schema.
		 */
		@Nonnull
		public AttributeSchemaAccessor withReferenceSchemaAccessor(@Nonnull String referenceName) {
			return this.attributeSchemaAccessor.withReferenceSchemaAccessor(referenceName);
		}

		/**
		 * Retrieves the set of requested scopes from the processing context.
		 *
		 * @return A non-null set of {@link Scope} that are required for the current processing context.
		 */
		@Nonnull
		public Set<Scope> getScopes() {
			return Objects.requireNonNull(this.requiredScopes.peek());
		}

	}

	/**
	 * Enum {@link MergeMode} wrapped with information whether it was declared explicitly or inferred implicitly.
	 * @param mergeMode contains the merge mode
	 * @param implicit contains information whether the merge mode was inferred implicitly
	 */
	public record MergeModeDefinition(
		@Nonnull MergeMode mergeMode,
		boolean implicit
	) {

	}

}
