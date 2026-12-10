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

package io.evitadb.core.query.fetch;

import com.carrotsearch.hppc.IntHashSet;
import com.carrotsearch.hppc.IntObjectHashMap;
import com.carrotsearch.hppc.IntObjectMap;
import com.carrotsearch.hppc.IntSet;
import com.carrotsearch.hppc.cursors.IntObjectCursor;
import io.evitadb.annotation.Internal;
import io.evitadb.api.EntityCollectionContract;
import io.evitadb.api.exception.EntityNotManagedException;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.filter.DifferentEntityFilterContainer;
import io.evitadb.api.query.filter.EntityLocaleEquals;
import io.evitadb.api.query.filter.EntityScope;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.SeparateEntityScopeContainer;
import io.evitadb.api.query.order.EntityPrimaryKeyExact;
import io.evitadb.api.query.order.EntityPrimaryKeyInFilter;
import io.evitadb.api.query.order.EntityPrimaryKeyNatural;
import io.evitadb.api.query.order.EntityProperty;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.require.AttributeContent;
import io.evitadb.api.query.require.DefaultPrefetchRequirementCollector;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.query.require.HierarchyContent;
import io.evitadb.api.query.require.HierarchyParentsBehaviour;
import io.evitadb.api.query.require.ManagedReferencesBehaviour;
import io.evitadb.api.query.visitor.ConstraintCloneVisitor;
import io.evitadb.api.query.visitor.FinderVisitor;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaRequest.ReferenceContentKey;
import io.evitadb.api.requestResponse.EvitaRequest.RequirementContext;
import io.evitadb.api.requestResponse.chunk.ChunkTransformer;
import io.evitadb.api.requestResponse.chunk.NoTransformer;
import io.evitadb.api.requestResponse.data.EntityClassifierWithParent;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract.GroupEntityReference;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.Entity;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.data.structure.EntityReferenceWithParent;
import io.evitadb.api.requestResponse.data.structure.ParentChainEnd;
import io.evitadb.api.requestResponse.data.structure.ReferenceComparator;
import io.evitadb.api.requestResponse.data.structure.ReferenceFetcher;
import io.evitadb.api.requestResponse.data.structure.ReferenceSetFetcher;
import io.evitadb.api.requestResponse.data.structure.References.ChunkTransformerAccessor;
import io.evitadb.api.requestResponse.data.structure.predicate.HierarchySerializablePredicate;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceContractSerializablePredicate;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.extraResult.translator.hierarchyStatistics.AbstractHierarchyTranslator.TraversalDirection;
import io.evitadb.core.query.fetch.ReferenceRowFilterCompiler.CompileContext;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.core.query.sort.OrderByVisitor;
import io.evitadb.core.query.sort.ReferenceOrderByVisitor;
import io.evitadb.core.query.sort.ReferenceOrderByVisitor.OrderingDescriptor;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.entity.comparator.EntityNestedQueryComparator;
import io.evitadb.core.query.sort.entity.comparator.EntityNestedQueryComparator.EntityGroupPropertyWithScopes;
import io.evitadb.core.query.sort.entity.comparator.EntityNestedQueryComparator.EntityPropertyWithScopes;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.dataType.DataChunk;
import io.evitadb.dataType.ReferenceKeeper;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.array.CompositeIntArray;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.function.TriFunction;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.hierarchy.HierarchyIndexContract;
import io.evitadb.index.hierarchy.predicate.HierarchyTraversalPredicate;
import io.evitadb.index.hierarchy.predicate.HierarchyTraversalPredicate.SelfTraversingPredicate;
import io.evitadb.index.usage.SchemaCapabilityUsage;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.roaringbitmap.RoaringBitmapWriter;
import io.evitadb.spi.store.catalog.chunk.ServerChunkTransformerAccessor;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;
import java.util.AbstractMap.SimpleEntry;
import java.util.Map.Entry;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.and;
import static io.evitadb.api.query.QueryConstraints.entityLocaleEquals;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.orderBy;
import static io.evitadb.core.query.extraResult.translator.hierarchyStatistics.AbstractHierarchyTranslator.stopAtConstraintToPredicate;
import static java.util.Optional.ofNullable;

/**
 * The engine-side implementation of the {@link ReferenceFetcher} interface. It is the interface - not this class -
 * that has to live in the public API module, because {@link Entity} and {@link EntityDecorator} declared there refer
 * to it; this class is its only implementation that actually fetches anything (the other one being the no-op
 * {@link ReferenceFetcher#NO_IMPLEMENTATION}).
 *
 * The implementation fetches all required referenced entities in bulk in its container for all entity primary keys
 * that are required to be fetched from the persistent storage. The implementation is efficient in the way that it
 * eliminates multiple round-trips and fetches only entities of the filtered references accordingly to the requested
 * specs.
 *
 * Expected lifecycle - one of the `initReferenceIndex` methods must run first, prefetching the parents and the
 * referenced entity (and group) bodies into internal indexes. Only afterwards may the accessors
 * ({@link #getEntityFetcher(ReferenceSchemaContract)}, {@link #getEntityGroupFetcher(ReferenceSchemaContract)},
 * {@link #getEntityComparator(ReferenceSchemaContract)}, {@link #getEntityFilter(ReferenceSchemaContract)},
 * {@link #getEnvelopingEntityRequest()}) be called - they fail with {@link GenericEvitaInternalError} otherwise.
 * The instance carries mutable state produced by that init call and is not safe for concurrent use.
 *
 * The filter of a `referenceContent` is evaluated row by row over the references of the fetched owners
 * (see {@link #admitFetchedReferences}). Every reference row is judged by itself, by the scope and the locales of its
 * owner, with the {@link ReferenceRowFilterCompiler row predicate}, so the filter needs no filterable attribute and no
 * index of the reference, and the verdict of a row never depends on the other owners fetched along. The verdicts are
 * recorded per owner in the {@link ValidEntityToReferenceMapping}.
 *
 * Nested references are handled recursively - {@link #createSubReferenceFetcher} spawns another instance of this
 * class for the referenced collection, so a deep `referenceContent` requirement produces a chain of fetchers, each
 * of them still fetching its own level in bulk.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class ReferencedEntityFetcher implements ReferenceFetcher {
	/**
	 * Requirement for fetching the parents from hierarchical structure.
	 */
	@Nullable private final HierarchyContent hierarchyContent;
	/**
	 * Requirement aggregation exported from {@link EvitaRequest#getReferenceEntityFetch()}.
	 */
	@Nonnull private final Map<String, RequirementContext> referenceFetch;
	/**
	 * Requirement aggregation exported from {@link EvitaRequest#getNamedReferenceEntityFetch()}.
	 *
	 * This is NOT always the same map as the request's own. An enrichment is additive, so it fetches the named
	 * requirements of every request that contributed to the entity - the ones this request states, plus the ones
	 * earlier requests stated and this one did not repeat. The decorator therefore reads what to build from HERE
	 * rather than from the request: the request describes what the caller asked for now, this describes everything
	 * the entity must end up carrying.
	 */
	@Nonnull @Getter private final Map<ReferenceContentKey, RequirementContext> namedReferenceFetch;
	/**
	 * Default requirement context for the case when the requirement context is not specified for the reference.
	 */
	@Nullable private final RequirementContext defaultRequirementContext;
	/**
	 * The query context used for querying the entities.
	 */
	@Nonnull @Getter private final QueryExecutionContext executionContext;
	/**
	 * The function that provides access to already fetched entities present in the input data. This allows us to avoid
	 * duplicate fetches for the data that have been fetched in previous top entity fetch. This function takes its part
	 * when the same entity is gradually enriched.
	 */
	@Nonnull private final ExistingEntityProvider existingEntityRetriever;
	/**
	 * Function providing access to {@link ChunkTransformer} implementations for particular references. Accessor is
	 * simple wrapper over {@link EvitaRequest} method references.
	 */
	@Nonnull private final ChunkTransformerAccessor chunkTransformerAccessor;
	/**
	 * Fetcher over the entities prefetched by {@link #initReferenceIndex} via {@link #prefetchEntities}, quickly
	 * available when the entity is requested by the {@link EntityDecorator} constructor. It wraps per-reference
	 * {@link PrefetchedEntities} keyed by {@link ReferenceSchemaContract#getName()} - each of them holding the indexes
	 * of fetched entities and their groups, information about their ordering and the validity index.
	 *
	 * Stays `null` until one of the `initReferenceIndex` methods runs - all accessors therefore reach it through
	 * {@link #requireFetchedEntities()}, which turns premature access into a comprehensible error.
	 *
	 * @see PrefetchedEntities
	 */
	@Nullable private ReferenceSetFetcher fetchedEntities;
	/**
	 * Similar to {@link #fetchedEntities} but indexed by {@link ReferenceContentKey#instanceName()} for named references.
	 * The instance name must be unique among other named references within the same entity type.
	 *
	 * @see PrefetchedEntities
	 */
	@Nullable private Map<String, ReferenceSetFetcher> namedFetchedEntities;
	/**
	 * Index of prefetched parents assembled by {@link #initReferenceIndex} via {@link #prefetchParents} and quickly
	 * available when the entity is requested by the {@link EntityDecorator} constructor. The key is parent
	 * {@link EntityContract#getPrimaryKey()}, the value is the resolved chain that starts at that parent.
	 *
	 * When no body was requested every element of a chain is an {@link EntityReferenceWithParent}. When bodies were
	 * requested the shapes may be mixed within a single chain: under
	 * {@link HierarchyParentsBehaviour#COMPLETE} an ancestor whose body could not be materialized stays in the chain
	 * as an {@link EntityReferenceWithParent} pointer and the ancestors above it may again be full
	 * {@link SealedEntity} instances, so a body may sit above a pointer.
	 *
	 * **No value in this index is ever NULL.** A chain that reports nothing above its key - a root, a `stopAt` cut,
	 * or a cut below an unmaterializable ancestor - is stored as {@link ParentChainEnd#INSTANCE}; see
	 * {@link #terminateChain} for why NULL would mean the opposite to the decorator that reads it.
	 */
	@Nullable private IntObjectMap<EntityClassifierWithParent> parentEntities;
	/**
	 * This request is used to extend the original request on top-level entity. It solves the scenario, when the nested
	 * references are ordered by reference attribute. In that case we need to extend the original request with additional
	 * requirements to fetch the reference attribute for ordering comparator.
	 */
	private EvitaRequest envelopingEntityRequest;

	/**
	 * Converts an array of record IDs into a Formula object.
	 *
	 * @param recordIds an array of integers representing record IDs; may be null or empty.
	 * @return a Formula object representing the record IDs; returns an empty formula if the input array is null or empty.
	 */
	@Nonnull
	static Formula toFormula(@Nullable int[] recordIds) {
		return ArrayUtils.isEmpty(recordIds) ?
			EmptyFormula.INSTANCE :
			new ConstantFormula(
				new ArrayBitmap(recordIds)
			);
	}

	/**
	 * Converts a bitmap of record IDs into a Formula object.
	 *
	 * @param recordIds a bitmap of record IDs; may be null or empty
	 * @return a Formula object representing the record IDs; returns an empty formula if the input bitmap is null
	 * or empty
	 */
	@Nonnull
	static Formula toFormula(@Nullable Bitmap recordIds) {
		return recordIds == null || recordIds.isEmpty() || recordIds instanceof EmptyBitmap ?
			EmptyFormula.INSTANCE :
			new ConstantFormula(recordIds);
	}

	/**
	 * Utility function that fetches and returns filtered map of {@link SealedEntity} indexed by their primary key
	 * according to `referencedRecordIds` argument. The method is reused both for fetching the referenced entities and
	 * their groups - hence `entityType` is passed separately from `referenceSchema` (for groups it is the referenced
	 * group type, not the referenced entity type).
	 *
	 * @param executionContext        query context that will be used for fetching
	 * @param referenceSchema         the schema of the reference ({@link ReferenceSchemaContract#getName()})
	 * @param entityType              represents the entity type ({@link EntitySchemaContract#getName()}) that should be loaded
	 * @param existingEntityRetriever lambda allowing to reuse already fetched entities from previous decorator instance
	 * @param entityFilterBy          reference level `filterBy` - only the part of the level of the fetched bodies is
	 *                                propagated into the derived fetch request, see
	 *                                {@link #unwrapFilterBy(FilterBy, boolean)}
	 * @param group                   true when the group bodies are fetched, false for the referenced entities
	 * @param entityOrderBy           reference level `orderBy` - only its entity level part is propagated into
	 *                                the derived fetch request, see {@link #unwrapOrderBy(OrderBy)}
	 * @param entityFetch             contains the "richness" requirements for the fetched entities
	 * @param referencedRecordIds     contains array of filtered referenced record ids to fetch
	 * @return filtered map of {@link SealedEntity} indexed by their primary key according to `referencedRecordIds`
	 * argument; empty map when there is nothing to fetch
	 */
	@Nonnull
	private static Map<Integer, ServerEntityDecorator> fetchReferencedEntities(
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String entityType,
		@Nonnull IntFunction<Optional<SealedEntity>> existingEntityRetriever,
		@Nullable FilterBy entityFilterBy,
		boolean group,
		@Nullable OrderBy entityOrderBy,
		@Nonnull EntityFetch entityFetch,
		@Nonnull Bitmap referencedRecordIds
	) {
		// compute set of filtered referenced entity ids
		if (referencedRecordIds.isEmpty()) {
			return Collections.emptyMap();
		} else {
			// finally, create the fetch request, get the collection and fetch the referenced entity bodies
			final EvitaRequest ownerRequest = executionContext.getEvitaRequest();
			final QueryUtils.ReferenceBodyScopes bodyScopes = resolveBodyScopes(entityFilterBy, group, ownerRequest);
			final FilterBy bodyFilter = unwrapFilterBy(entityFilterBy, group);
			final OrderBy bodyOrder = unwrapOrderBy(entityOrderBy);
			final EvitaRequest fetchRequest = bodyScopes == null ?
				ownerRequest.deriveCopyWith(entityType, bodyFilter, bodyOrder, entityFetch) :
				ownerRequest.deriveCopyWithScopes(
					entityType, bodyFilter, bodyOrder, entityFetch, bodyScopes.scopes(), bodyScopes.requestedScopes()
				);
			final EntityCollection referencedCollection = executionContext.getEntityCollectionOrThrowException(
				entityType, "fetch references"
			);
			return fetchReferenceBodies(
				referenceSchema.getName(), referencedRecordIds, fetchRequest, executionContext,
				referencedCollection, existingEntityRetriever
			);
		}
	}

	/**
	 * Resolves the scopes the bodies of one level of a reference are fetched in, against the request fetching their
	 * owners. The fetch of the bodies and the existence check of the groups ({@link #getReferencedGroupIds}) share it,
	 * so that a group passes the check exactly when its body can be fetched.
	 *
	 * @param filterBy     the filter of the fetched references, NULL when there is none
	 * @param group        true for the group bodies, false for the referenced entities
	 * @param ownerRequest the request fetching the owners of the references
	 * @return the explicit searched and admitted scopes of the bodies, NULL when they inherit those of the owners
	 * @throws EvitaInvalidUsageException when one body container of the filter holds more than one `scope` constraint
	 */
	@Nullable
	private static QueryUtils.ReferenceBodyScopes resolveBodyScopes(
		@Nullable FilterBy filterBy, boolean group, @Nonnull EvitaRequest ownerRequest
	) {
		return QueryUtils.materializeReferenceBodyScopes(
			QueryUtils.resolveReferenceBodyScopes(filterBy, group),
			ownerRequest.getScopes(), ownerRequest.getRequestedScopes()
		);
	}

	/**
	 * Builds the filter of the request fetching the referenced entity (or group) bodies from the reference-level
	 * filter. It holds the criteria of the body level (see {@link QueryUtils#extractReferenceBodyFilter}) - the
	 * referenced entity level for the referenced entities, the group level for the groups - stripped of the
	 * `entityLocaleEquals` of that level, plus one `entityLocaleEquals` with the body's resolved locale: the own
	 * opinion of the body level, otherwise the opinion of the reference level. The reference and body levels are
	 * resolved separately, and the locale opinions of deeper entity levels stay where they are.
	 *
	 * Only and-reachable containers supply these criteria. The scopes of the body level are removed from this filter;
	 * {@link QueryUtils#resolveReferenceBodyScopes(FilterBy, boolean)} resolves every matching alternative into the
	 * searched and admitted sets passed to the derived request. A `referenceContent` of the bodies without a filter of
	 * its own keeps this filter in its request, whose copy constructor would otherwise look the scope of this level up
	 * a second time - and fail on two followed containers naming it. Scopes below a nested separate container stay.
	 * Price metadata follows and-reachable containers too, although deeper price criteria can still reach the derived
	 * constructor's metadata scans. Bodies are fetched by admitted IDs, rather than by re-evaluating this filter.
	 *
	 * @param entityFilterBy the reference-level filter, NULL when there is none
	 * @param group          true to take the group level, false for the referenced entity level
	 * @return NULL when there is no reference filter; otherwise always a container - also when no body criteria exist -
	 * carrying `entityLocaleEquals` whenever a locale was resolved
	 */
	@Nullable
	private static FilterBy unwrapFilterBy(@Nullable FilterBy entityFilterBy, boolean group) {
		if (entityFilterBy == null) {
			return null;
		}
		final FilterBy bodyFilter = QueryUtils.extractReferenceBodyFilter(entityFilterBy, group);
		final Locale ownLocale = QueryUtils.resolveLocale(bodyFilter);
		final Locale bodyLocale = ownLocale == null ? QueryUtils.resolveLocale(entityFilterBy) : ownLocale;
		final FilterConstraint withoutLocales = ConstraintCloneVisitor.clone(
			bodyFilter,
			(visitor, constraint) -> {
				if (constraint instanceof EntityLocaleEquals) {
					return visitor.isWithin(DifferentEntityFilterContainer.class) ? constraint : null;
				}
				if (constraint instanceof EntityScope) {
					return visitor.isWithin(SeparateEntityScopeContainer.class) ? constraint : null;
				}
				return constraint;
			}
		);
		return new FilterBy(withoutLocales, entityLocaleEquals(bodyLocale));
	}

	/**
	 * Unwraps the provided `OrderBy` object to extract entity-level ordering. It picks up the children of
	 * {@link EntityProperty} as well as standalone {@link EntityPrimaryKeyExact}, {@link EntityPrimaryKeyNatural}
	 * and {@link EntityPrimaryKeyInFilter} constraints, and does not descend into a nested {@link EntityProperty}
	 * container - its children already belong to the level being unwrapped. Everything else (typically ordering by
	 * reference attributes) is deliberately dropped here, because it is honoured by the reference comparator built
	 * from the very same `orderBy` in {@link #createPrefetchedEntities}.
	 *
	 * @param entityOrderBy the `OrderBy` object to be unwrapped; may be null
	 * @return a new `OrderBy` instance holding the extracted entity-level constraints; `null` is returned only when
	 * `entityOrderBy` itself is `null` - an ordering that contains no matching constraints still yields a container
	 */
	@Nullable
	private static OrderBy unwrapOrderBy(@Nullable OrderBy entityOrderBy) {
		final OrderBy unwrappedEntityOrderBy;
		if (entityOrderBy != null) {
			final List<OrderConstraint> entityConstraints = FinderVisitor.findConstraints(
				entityOrderBy,
				it -> it instanceof EntityProperty ||
					it instanceof EntityPrimaryKeyExact ||
					it instanceof EntityPrimaryKeyNatural ||
					it instanceof EntityPrimaryKeyInFilter,
				EntityProperty.class::isInstance
			);
			unwrappedEntityOrderBy = orderBy(
				entityConstraints
					.stream()
					.flatMap(it -> it instanceof EntityProperty eh ? Arrays.stream(eh.getChildren()) : Stream.of(it))
					.toArray(OrderConstraint[]::new)
			);
		} else {
			unwrappedEntityOrderBy = null;
		}
		return unwrappedEntityOrderBy;
	}

	/**
	 * Method fetches all `referencedRecordIds` from the `referencedCollection`.
	 *
	 * @param referenceName           just for logging purposes
	 * @param referencedRecordIds     the ids of referenced entities to fetch
	 * @param fetchRequest            request that describes the requested richness of the fetched entities
	 * @param executionContext        current query context
	 * @param referencedCollection    the reference collection that will be used for fetching the entities
	 * @param existingEntityRetriever lambda providing access to potentially already prefetched entities (when only
	 *                                enrichment occurs)
	 * @return fetched entities indexed by their {@link EntityContract#getPrimaryKey()}
	 */
	@Nonnull
	private static Map<Integer, ServerEntityDecorator> fetchReferenceBodies(
		@Nonnull String referenceName,
		@Nonnull Bitmap referencedRecordIds,
		@Nonnull EvitaRequest fetchRequest,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull EntityCollection referencedCollection,
		@Nonnull IntFunction<Optional<SealedEntity>> existingEntityRetriever
	) {
		return fetchEntityBodies(
			referenceName, referencedRecordIds, fetchRequest, executionContext,
			referencedCollection, existingEntityRetriever,
			fetchRequest.getHierarchyContent(), QueryPhase.FETCHING_REFERENCES
		);
	}

	/**
	 * Method fetches all `parentIds` from the `hierarchyCollection`.
	 *
	 * @param parentIds               the ids of parent entities to fetch
	 * @param fetchRequest            request that describes the requested richness of the fetched entities
	 * @param executionContext        current query context
	 * @param hierarchyCollection     the hierarchy collection that will be used for fetching the entities
	 * @param existingEntityRetriever lambda providing access to potentially already prefetched entities (when only
	 *                                enrichment occurs)
	 * @return fetched entities indexed by their {@link EntityContract#getPrimaryKey()}
	 */
	@Nonnull
	private static Map<Integer, ServerEntityDecorator> fetchParentBodies(
		@Nonnull Bitmap parentIds,
		@Nonnull EvitaRequest fetchRequest,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull EntityCollection hierarchyCollection,
		@Nonnull IntFunction<Optional<SealedEntity>> existingEntityRetriever
	) {
		return fetchEntityBodies(
			null, parentIds, fetchRequest, executionContext,
			hierarchyCollection, existingEntityRetriever,
			null, QueryPhase.FETCHING_PARENTS
		);
	}

	/**
	 * Shared implementation for fetching entity bodies by their IDs from a given collection. Used by both
	 * {@link #fetchReferenceBodies} and {@link #fetchParentBodies} which differ only in hierarchy content,
	 * query phase, and telemetry message.
	 *
	 * Telemetry - the `pushStep` and its matching `popStep` must both be issued on the `executionContext`, never on
	 * the `nestedQueryContext` created a few lines above. Both are in scope here, and popping the wrong one detaches
	 * the step from the enclosing {@link QueryPhase#FETCHING_REFERENCE_BODIES} subtree, which flattens the telemetry
	 * tree and skews every parent timing - a regression that already happened once. The `popStep` lives in a `finally`
	 * block so that a failed fetch cannot leave an unbalanced step behind either.
	 *
	 * The step label is handed over as a lazy supplier on purpose: this method runs once per reference name per page
	 * of results, so the label must never be assembled unless telemetry is actually being collected.
	 *
	 * @param referenceName           the reference name used to build the (lazily evaluated) telemetry label, or
	 *                                null when parents are fetched and no label is needed
	 * @param entityIds               the ids of entities to fetch
	 * @param fetchRequest            request that describes the requested richness of the fetched entities
	 * @param executionContext        current query context
	 * @param entityCollection        the collection from which entities will be fetched
	 * @param existingEntityRetriever lambda providing access to potentially already prefetched entities
	 * @param hierarchyContent        the hierarchy content for the sub-reference fetcher, or null for parents
	 * @param queryPhase              the telemetry query phase to record
	 * @return fetched entities indexed by their {@link EntityContract#getPrimaryKey()}
	 */
	@Nonnull
	private static Map<Integer, ServerEntityDecorator> fetchEntityBodies(
		@Nullable String referenceName,
		@Nonnull Bitmap entityIds,
		@Nonnull EvitaRequest fetchRequest,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull EntityCollection entityCollection,
		@Nonnull IntFunction<Optional<SealedEntity>> existingEntityRetriever,
		@Nullable HierarchyContent hierarchyContent,
		@Nonnull QueryPhase queryPhase
	) {
		final QueryPlanningContext queryContext = executionContext.getQueryContext();
		final QueryPlanningContext nestedQueryContext = entityCollection.createQueryContext(
			queryContext, fetchRequest, Objects.requireNonNull(queryContext.getEvitaSession())
		);
		final Map<String, RequirementContext> referenceEntityFetch = fetchRequest.getReferenceEntityFetch();
		final Map<ReferenceContentKey, RequirementContext> namedReferenceEntityFetch = fetchRequest.getNamedReferenceEntityFetch();
		try (
			final QueryExecutionContext nestedExecution = nestedQueryContext.createExecutionContext(executionContext)
		) {
			final ReferenceFetcher subReferenceFetcher = createSubReferenceFetcher(
				hierarchyContent,
				referenceEntityFetch,
				namedReferenceEntityFetch,
				fetchRequest.getDefaultReferenceRequirement(),
				nestedExecution,
				new ServerChunkTransformerAccessor(fetchRequest)
			);
			if (referenceName != null) {
				// this runs per reference name per page, so the label must never be built unless it is collected
				executionContext.pushStep(queryPhase, () -> "Reference name: `" + referenceName + "`");
			} else {
				executionContext.pushStep(queryPhase);
			}
			try {
				return fetchEntitiesByIdsIntoIndex(
					entityIds, fetchRequest, nestedQueryContext, entityCollection,
					subReferenceFetcher, existingEntityRetriever
				);
			} finally {
				executionContext.popStep();
			}
		}
	}

	/**
	 * Method unifies the procedure that allows to fetch entity bodies for all passed `entityPks` in the scope requested
	 * by `fetchRequest`. Entities are fetched from `entityCollection` and limited / enriched using `referenceFetcher`
	 * and `existingEntityRetriever`.
	 *
	 * The `existingEntityRetriever` is consulted first for every id - when the same entity is only being enriched, its
	 * body is already at hand and no storage read is issued. Whatever ends up in the index (freshly read or reused) is
	 * finally passed through {@link EntityCollection#limitAndFetchExistingEntities} so that every entity carries
	 * exactly the requested richness, no more and no less.
	 *
	 * @param entityPks               primary keys of the entities to fetch; repeated ids are fetched only once
	 * @param fetchRequest            request that describes the requested richness of the fetched entities
	 * @param queryContext            planning context of the collection the entities are fetched from
	 * @param entityCollection        the collection the entities are fetched from
	 * @param referenceFetcher        fetcher resolving the references of the fetched entities (i.e. one level deeper)
	 * @param existingEntityRetriever lambda providing access to potentially already prefetched entities (when only
	 *                                enrichment occurs)
	 * @return rich entity forms indexed by their {@link EntityContract#getPrimaryKey()}
	 */
	@Nonnull
	private static Map<Integer, ServerEntityDecorator> fetchEntitiesByIdsIntoIndex(
		@Nonnull Bitmap entityPks,
		@Nonnull EvitaRequest fetchRequest,
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EntityCollection entityCollection,
		@Nonnull ReferenceFetcher referenceFetcher,
		@Nonnull IntFunction<Optional<SealedEntity>> existingEntityRetriever
	) {
		final Map<Integer, ServerEntityDecorator> entityIndex;
		entityIndex = CollectionUtils.createHashMap(entityPks.size());

		for (int referencedRecordId : entityPks) {
			if (!entityIndex.containsKey(referencedRecordId)) {
				final Optional<SealedEntity> existingEntity = existingEntityRetriever.apply(referencedRecordId);
				if (existingEntity.isPresent()) {
					// first look up whether we already have the entity prefetched somewhere (in case enrichment occurs)
					final ServerEntityDecorator entity = (ServerEntityDecorator) existingEntity.get();
					entityIndex.put(entity.getPrimaryKey(), entity);
				} else {
					// if not, fetch the fresh entity from the collection
					entityCollection.fetchEntityDecorator(
							referencedRecordId, fetchRequest, Objects.requireNonNull(queryContext.getEvitaSession())
						)
						.ifPresent(entity -> entityIndex.put(entity.getPrimaryKey(), entity));
				}
			}
		}

		// enrich and limit entities appropriately
		if (!entityIndex.isEmpty()) {
			// we will replace all the entities with enriched and limited versions
			entityCollection.limitAndFetchExistingEntities(
				entityIndex.values(), fetchRequest, referenceFetcher
			).forEach(refEntity -> entityIndex.put(refEntity.getPrimaryKey(), (ServerEntityDecorator) refEntity));
		}
		return entityIndex;
	}

	/**
	 * Creates new instance of this class, that is loads the sub-references targeting different entity type
	 * (collection) and having different scope (request). The sub-fetcher will limit loading references to the set
	 * of `referencedRecordIds` in the input parameter.
	 *
	 * @param hierarchyContent          the hierarchy content requirement for the sub-fetcher, may be null if no
	 *                                  hierarchy is needed
	 * @param requirementContext        the requirements for fetching the references keyed by reference name
	 * @param namedRequirementContext   the requirements for fetching named references keyed by
	 *                                  {@link ReferenceContentKey}
	 * @param defaultRequirementContext the default requirement context applied to references without explicit
	 *                                  requirements, may be null
	 * @param nestedQueryContext        the query execution context to use for the sub-fetcher
	 * @param chunkTransformerAccessor  the accessor providing {@link ChunkTransformer} implementations for
	 *                                  particular references
	 * @return the new instance of reference loader prepared to provide the {@link SealedEntity} instances, or
	 * {@link ReferenceFetcher#NO_IMPLEMENTATION} if no references need to be fetched
	 */
	@Nonnull
	private static ReferenceFetcher createSubReferenceFetcher(
		@Nullable HierarchyContent hierarchyContent,
		@Nonnull Map<String, RequirementContext> requirementContext,
		@Nonnull Map<ReferenceContentKey, RequirementContext> namedRequirementContext,
		@Nullable RequirementContext defaultRequirementContext,
		@Nonnull QueryExecutionContext nestedQueryContext,
		@Nonnull ChunkTransformerAccessor chunkTransformerAccessor
	) {
		return requirementContext.isEmpty() && namedRequirementContext.isEmpty() && hierarchyContent == null ?
			ReferenceFetcher.NO_IMPLEMENTATION :
			new ReferencedEntityFetcher(
				hierarchyContent,
				requirementContext,
				namedRequirementContext,
				defaultRequirementContext,
				nestedQueryContext,
				chunkTransformerAccessor
			);
	}

	/**
	 * Admits the references a `referenceContent` fetches for the passed owners row by row: every existing reference
	 * row of every owner is judged by itself, and each admitted row is recorded in the validity mapping for its owner
	 * alone. A row is admitted when
	 *
	 * - it exists - a dropped row the raw entity still carries never is,
	 * - its referenced entity exists in a scope the references are looked up in (the scopes of the request and of
	 *   a root `scope(...)` of the filter), in the required locale, whenever the filter or
	 *   {@link ManagedReferencesBehaviour#EXISTING} asks for existing references and the referenced entity type is
	 *   managed by evitaDB,
	 * - the filter admits it ({@link ReferenceRowFilter}), judged by the scope and the locales of its owner.
	 *
	 * Nothing written for one owner is read for another, and no index of the reference is read, so the verdict of
	 * a row never depends on the other owners fetched along or on whether a scope indexes the reference.
	 *
	 * The filter is compiled before the method returns early for owners holding no row to test, so a filter refused
	 * whatever the data is refused also when there is nothing to test. The nested `entityHaving` and `groupHaving` queries of the filter are planned
	 * only when the first row reaches them, restricted to the referenced entities and the groups of the rows tested.
	 *
	 * @param ownerPrimaryKeys            the primary keys of the owners, indexed by the scope they live in
	 * @param ownerAccessor               returns the owner with the passed primary key, as the fetch got it
	 * @param executionContext            the context of the query fetching the references
	 * @param entitySchema                the schema of the owners
	 * @param referenceSchema             the schema of the fetched reference
	 * @param filterByVisitor             the keeper of the visitor the nested queries are planned with
	 * @param managedReferencesBehaviour  whether only references to existing entities are fetched
	 * @param filterBy                    the filter of the fetched references, NULL when there is none
	 * @param requiredLocale              the locale the referenced entity bodies are fetched in, resolved by
	 *                                    {@link #resolveRequiredLocale}; NULL when the existence check needs none
	 * @param validityMapping             the mapping the admitted rows are recorded in
	 * @param entityNestedQueryComparator the comparator ordering the references by the referenced entities, NULL when
	 *                                    there is none; it is initialized in the locale of the filter
	 * @return the referenced primary keys admitted for any of the owners
	 * @throws EvitaInvalidUsageException when the filter contains a constraint without a meaning on a row, or a leaf
	 *                                    that cannot be evaluated whatever the data
	 */
	@Nonnull
	private static Bitmap admitFetchedReferences(
		@Nonnull Map<Scope, int[]> ownerPrimaryKeys,
		@Nonnull IntFunction<SealedEntity> ownerAccessor,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKeeper<FilterByVisitor> filterByVisitor,
		@Nonnull ManagedReferencesBehaviour managedReferencesBehaviour,
		@Nullable FilterBy filterBy,
		@Nullable Locale requiredLocale,
		@Nonnull ValidEntityToReferenceMapping validityMapping,
		@Nullable EntityNestedQueryComparator entityNestedQueryComparator
	) {
		final String referenceName = referenceSchema.getName();
		final QueryPlanningContext queryContext = executionContext.getQueryContext();

		// the raw owners with the scopes they live in - an owner listed twice is evaluated once
		int listedOwnerCount = 0;
		for (int[] primaryKeys : ownerPrimaryKeys.values()) {
			listedOwnerCount += primaryKeys.length;
		}
		final Entity[] owners = new Entity[listedOwnerCount];
		final Scope[] ownerScopes = new Scope[listedOwnerCount];
		final IntSet seenOwners = new IntHashSet(listedOwnerCount);
		final BaseBitmap referencedPrimaryKeys = new BaseBitmap();
		int ownerCount = 0;
		for (Entry<Scope, int[]> entry : ownerPrimaryKeys.entrySet()) {
			for (int ownerPrimaryKey : entry.getValue()) {
				if (seenOwners.add(ownerPrimaryKey)) {
					final Entity owner = getOwnerCarryingEveryRow(ownerAccessor.apply(ownerPrimaryKey), referenceName);
					owners[ownerCount] = owner;
					ownerScopes[ownerCount++] = entry.getKey();
					for (ReferenceContract row : owner.getReferences(referenceName)) {
						if (row.exists()) {
							referencedPrimaryKeys.add(row.getReferencedPrimaryKey());
						}
					}
				}
			}
		}
		final int evaluatedOwnerCount = ownerCount;

		// a condition cannot be answered for a referenced entity that does not exist, and EXISTING asks for existing
		// ones explicitly - a referenced entity type evitaDB does not manage has no entity to check
		final boolean existenceChecked = (
			managedReferencesBehaviour == ManagedReferencesBehaviour.EXISTING || filterBy != null
		) && referenceSchema.isReferencedEntityTypeManaged();
		final Bitmap testedTargets = existenceChecked ?
			combineWithOr(
				limitToExistingEntities(
					referencedPrimaryKeys,
					queryContext.getEntityCollection(referenceSchema.getReferencedEntityType()).orElse(null),
					gatherSearchedScopes(filterBy, queryContext.getScopes()),
					requiredLocale
				).values()
			) :
			referencedPrimaryKeys;

		// compiled before the empty exit, so that a filter refused whatever the data is refused without data too
		final ReferenceRowFilter rowFilter = filterBy == null ?
			ReferenceRowFilter.ACCEPT_ALL :
			ReferenceRowFilterCompiler.compile(
				filterBy,
				new CompileContext(
					entitySchema,
					referenceSchema,
					getFilterByVisitor(queryContext, filterByVisitor),
					queryContext.getScopes(),
					// an owner archived, moved or enriched by a request reading another scope lives outside them
					ownerPrimaryKeys.keySet(),
					queryContext.getLocale(),
					() -> testedTargets,
					() -> getGroupsOfTestedRows(owners, evaluatedOwnerCount, referenceName, testedTargets)
				)
			);
		if (testedTargets.isEmpty()) {
			return EmptyBitmap.INSTANCE;
		}

		final BaseBitmap admittedPrimaryKeys = new BaseBitmap();
		for (int i = 0; i < evaluatedOwnerCount; i++) {
			final Entity owner = owners[i];
			final Scope ownerScope = ownerScopes[i];
			final int ownerPrimaryKey = owner.getPrimaryKeyOrThrowException();
			for (ReferenceContract row : owner.getReferences(referenceName)) {
				final int referencedPrimaryKey = row.getReferencedPrimaryKey();
				if (
					row.exists() &&
						(!existenceChecked || testedTargets.contains(referencedPrimaryKey)) &&
						rowFilter.test(ownerScope, owner, row)
				) {
					validityMapping.admit(ownerPrimaryKey, row);
					admittedPrimaryKeys.add(referencedPrimaryKey);
				}
			}
		}

		// the references are ordered in the locale of the filter, which the referenced entities are fetched in too
		if (entityNestedQueryComparator != null) {
			final Locale referenceFilterLocale = findReferenceFilterLocale(filterBy);
			if (referenceFilterLocale != null) {
				entityNestedQueryComparator.setLocale(referenceFilterLocale);
			}
		}
		initNestedQueryComparator(
			entityNestedQueryComparator, referenceSchema, executionContext,
			getGroupEntityLocale(filterBy, queryContext.getLocale())
		);
		return admittedPrimaryKeys.isEmpty() ? EmptyBitmap.INSTANCE : admittedPrimaryKeys;
	}

	/**
	 * Returns the raw entity of the owner, after checking that it carries every reference row the filter of the
	 * fetched references could admit, fully decoded. The rows are read off the raw entity, never off the decorator,
	 * which hides the reference names, the rows and the attributes the request did not ask for.
	 *
	 * The decode of an entity's references is narrowed only by the reference names its reference predicate covers and
	 * by the referenced keys bound in the root of the filter of every requirement naming the reference - a row outside
	 * the bound fails that very conjunct. So an owner whose predicate covers the name carries every row that matters.
	 *
	 * An owner whose predicate requires no references at all is accepted on call order alone, which the guard cannot
	 * check: such an owner carries every row only because both `initReferenceIndex` variants hand over the output of
	 * {@link EntityCollection#ensureReferencesFetched}, which re-reads it with every reference of every name and keeps
	 * the original predicate. Before that call its delegate holds no reference, and the guard would hand it over all
	 * the same - every row would silently disappear. A caller must therefore pass its owners through
	 * {@link EntityCollection#ensureReferencesFetched} first.
	 *
	 * @param owner         the owner as the fetch got it
	 * @param referenceName the name of the filtered reference
	 * @return the raw entity
	 * @throws GenericEvitaInternalError when the owner may lack a row of the reference
	 */
	@Nonnull
	static Entity getOwnerCarryingEveryRow(@Nonnull SealedEntity owner, @Nonnull String referenceName) {
		if (owner instanceof ServerEntityDecorator decorator) {
			final ReferenceContractSerializablePredicate referencePredicate = decorator.getReferencePredicate();
			if (!referencePredicate.isRequiresEntityReferences() || referencePredicate.wasFetched(referenceName)) {
				return decorator.getDelegate();
			}
		}
		throw new GenericEvitaInternalError(
			"The references `" + referenceName + "` of the entity `" + owner.getType() + "` with primary key `" +
				owner.getPrimaryKey() + "` cannot be filtered - the entity was not read with all of them!"
		);
	}

	/**
	 * Returns the groups of the reference rows the filter is tested on - the existing rows whose referenced entity
	 * passed the existence check - leaving out a dropped group, which is no group. The nested queries of `groupHaving`
	 * are restricted to them.
	 *
	 * @param owners        the raw owners, the first `ownerCount` of the array
	 * @param ownerCount    the number of owners in the array
	 * @param referenceName the name of the filtered reference
	 * @param testedTargets the referenced entities the rows are tested with
	 * @return the primary keys of the groups
	 */
	@Nonnull
	private static Bitmap getGroupsOfTestedRows(
		@Nonnull Entity[] owners,
		int ownerCount,
		@Nonnull String referenceName,
		@Nonnull Bitmap testedTargets
	) {
		final BaseBitmap groups = new BaseBitmap();
		for (int i = 0; i < ownerCount; i++) {
			for (ReferenceContract row : owners[i].getReferences(referenceName)) {
				if (row.exists() && testedTargets.contains(row.getReferencedPrimaryKey())) {
					final Optional<GroupEntityReference> group = row.getGroup();
					if (group.isPresent() && group.get().exists()) {
						groups.add(group.get().primaryKey());
					}
				}
			}
		}
		return groups;
	}

	/**
	 * Returns the groups of the references the slicer recorded for the owners - the groups whose bodies are fetched
	 * and which the ordering by a group property is prepared for. With {@link ManagedReferencesBehaviour#EXISTING} only
	 * the groups that exist in a scope their bodies are fetched in, in the required locale, are returned: the scopes
	 * the alternatives of the group level search ({@link #resolveBodyScopes}), or the scopes of the request fetching
	 * the owners when the group bodies inherit them - so that a group passes the check exactly when its body can be
	 * fetched.
	 *
	 * @param ownerPrimaryKeys           the primary keys of the owners, indexed by the scope they live in
	 * @param executionContext           the context of the query fetching the references
	 * @param referenceSchema            the schema of the fetched reference
	 * @param managedReferencesBehaviour whether only references to existing entities are fetched
	 * @param filterBy                   the filter of the fetched references, NULL when there is none
	 * @param requiredLocale             the locale the group bodies are fetched in, NULL when the existence check
	 *                                   needs none
	 * @param slicer                     the slicer that recorded the groups of the references it kept
	 * @return the primary keys of the groups
	 * @throws EvitaInvalidUsageException when one `groupHaving` of the filter holds more than one `scope` constraint
	 */
	@Nonnull
	private static Bitmap getReferencedGroupIds(
		@Nonnull Map<Scope, int[]> ownerPrimaryKeys,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ManagedReferencesBehaviour managedReferencesBehaviour,
		@Nullable FilterBy filterBy,
		@Nullable Locale requiredLocale,
		@Nonnull BitmapSlicer slicer
	) {
		final List<Bitmap> groupsOfOwners = new ArrayList<>();
		for (int[] primaryKeys : ownerPrimaryKeys.values()) {
			for (int ownerPrimaryKey : primaryKeys) {
				groupsOfOwners.add(slicer.getGroupIds(ownerPrimaryKey).compute());
			}
		}
		final Bitmap groups = combineWithOr(groupsOfOwners);
		if (
			managedReferencesBehaviour == ManagedReferencesBehaviour.EXISTING &&
				referenceSchema.isReferencedGroupTypeManaged() &&
				!groups.isEmpty()
		) {
			final QueryPlanningContext queryContext = executionContext.getQueryContext();
			final EvitaRequest ownerRequest = executionContext.getEvitaRequest();
			final QueryUtils.ReferenceBodyScopes groupScopes = resolveBodyScopes(filterBy, true, ownerRequest);
			return combineWithOr(
				limitToExistingEntities(
					groups,
					queryContext.getEntityCollection(
						Objects.requireNonNull(referenceSchema.getReferencedGroupType())
					).orElse(null),
					groupScopes == null ? ownerRequest.getScopes() : groupScopes.scopes(),
					requiredLocale
				).values()
			);
		}
		return groups;
	}

	/**
	 * Checks the filter and the ordering of the references `referenceContent` fetches against the schemas, while the
	 * query is planned. The fetch evaluates them only when it has something to filter or order - an owner entity
	 * holding a reference - so without this check a constraint the schemas refuse would fail the query or pass
	 * depending on the data it returns. The check builds what {@link #admitFetchedReferences} and
	 * {@link #createPrefetchedEntities} build, the same way, and throws the result away:
	 *
	 * - the filter, compiled by the very {@link ReferenceRowFilterCompiler} the fetch compiles it with, given a visitor
	 *   that only checks it ({@link FilterByVisitor#createConstraintCheckVisitor}): every leaf is validated against the
	 *   schemas, and the nested filter of every `entityHaving` and `groupHaving` is planned right away as the nested
	 *   query the fetch would plan - in the scopes the fetch plans it in - over the entities it targets,
	 * - the ordering by the attributes of the reference, and the ordering by the referenced entity or its group over
	 *   the global index of that entity type, or an empty one in a scope it holds no entity of.
	 *
	 * The cost is one compilation of the filter and one plan of each nested filter per query; nothing is evaluated.
	 *
	 * The filter is compiled in the locale the fetch compiles it in: the locale of the request the owners of the
	 * references are fetched with, which a nested `referenceContent` inherits from the filter of its enclosing one
	 * (see {@link #getReferencedEntityLocale}) - so what the check accepts the fetch evaluates, at every level. In the
	 * same way the owners of a nested `referenceContent` are checked in the scope their enclosing one fetches them in
	 * ({@link QueryUtils#resolveReferenceBodyScopes(FilterBy, boolean)}). The separately resolved admitted set bounds
	 * what an `inScope` of the filter may name.
	 *
	 * The schema capabilities the check requests of the entity owning the references are counted once per query: the
	 * check of a nested `referenceContent` runs in a context of the referenced collection, whose requests are handed to
	 * the context of the query, and the fetch compiles the constraints again only in contexts it never counts. The
	 * attribute leaves of the reference request nothing - the fetch reads the rows themselves, so neither the attribute
	 * nor the reference needs any index. The capabilities of the entities an `entityHaving` or a `groupHaving` reaches
	 * are counted by the check: the fetch plans its nested queries over those entities only when a fetched entity holds
	 * a reference to filter, so the check hands what it requested to the context of the query (see
	 * {@link io.evitadb.core.query.filter.translator.reference.HavingTranslatorHelper#planNestedQuery}), and the nested
	 * queries of the fetch, planned in contexts derived from it, skip what it counted. The ordering by the referenced
	 * entity or its group is counted by the check for the same reason: the comparators plan their queries over the
	 * referenced entities only when a fetched entity holds a reference, so the requests of the sorter the check creates
	 * are handed to the context of the query ({@link OrderByVisitor#createSorter} hands them to the context it creates
	 * the sorter for), and those queries, planned in contexts derived from it, skip what it counted.
	 *
	 * @param queryContext    planning context of the query fetching the references
	 * @param entitySchema    schema of the entity owning the references
	 * @param referenceSchema schema of the fetched reference
	 * @param filterBy        the filter of the fetched references, NULL when there is none
	 * @param orderBy         the ordering of the fetched references, NULL when there is none
	 * @param scopes          the scopes the references are fetched in
	 * @param requestedScopes the scopes an `inScope` of the filter may name - the scope the owners are fetched in when
	 *                        their level names one; NULL to admit the scopes the query requests and `scopes`
	 * @param ownerLocale     the locale of the request the owners of the references are fetched with - the locale of
	 *                        the query for its own entities, the one {@link #getReferencedEntityLocale} derives for the
	 *                        owners of a nested `referenceContent`; NULL when there is none
	 * @throws EvitaInvalidUsageException when the filter contains a constraint without a meaning on a reference, a leaf
	 *                                    that cannot be evaluated, or an invalid nested filter
	 */
	public static void verifyReferenceContentConstraints(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable FilterBy filterBy,
		@Nullable OrderBy orderBy,
		@Nonnull Set<Scope> scopes,
		@Nullable Set<Scope> requestedScopes,
		@Nullable Locale ownerLocale
	) {
		if (filterBy == null && orderBy == null) {
			return;
		}
		// the references of a nested `referenceContent` are owned by the referenced entity, whose schema the checks
		// resolve the reference and its attributes against, and which is fetched in the locale and the scope its
		// enclosing `referenceContent` derives - a nested filter of the check is planned in them, as in the fetch
		final boolean ownedByQueriedEntitiesInQueryContext =
			requestedScopes == null &&
				entitySchema.getName().equals(queryContext.getEntityType()) &&
				Objects.equals(ownerLocale, queryContext.getLocale());
		final QueryPlanningContext ownerQueryContext;
		if (ownedByQueriedEntitiesInQueryContext) {
			ownerQueryContext = queryContext;
		} else {
			final EvitaRequest ownerRequest = requestedScopes == null ?
				queryContext.getEvitaRequest().deriveCopyWith(
					entitySchema.getName(), null, null, ownerLocale, scopes
				) :
				queryContext.getEvitaRequest().deriveCopyWith(
					entitySchema.getName(), null, null, ownerLocale, scopes, requestedScopes
				);
			ownerQueryContext = queryContext
				.getEntityCollectionOrThrowException(entitySchema.getName(), "check fetched references")
				.createQueryContext(queryContext, ownerRequest, Objects.requireNonNull(queryContext.getEvitaSession()));
		}
		if (filterBy != null) {
			verifyReferenceFilter(ownerQueryContext, entitySchema, referenceSchema, filterBy);
		}
		if (orderBy != null) {
			verifyReferenceOrdering(ownerQueryContext, entitySchema, referenceSchema, filterBy, orderBy);
		}
		// the context of the referenced entity is thrown away and its plan is never built, so the capabilities its
		// check requested are handed to the query, which counts them once with its own - the fetch translates the
		// constraints again in a context it never counts, or in one derived from the query's, which skips what the
		// query counted, so nothing is counted twice
		if (ownerQueryContext != queryContext) {
			for (SchemaCapabilityUsage requestedCapability : ownerQueryContext.drainRequestedCapabilities()) {
				queryContext.registerRequestedCapability(requestedCapability);
			}
		}
	}

	/**
	 * Checks the filter of the fetched references - the part of {@link #verifyReferenceContentConstraints} that
	 * mirrors the compilation in {@link #admitFetchedReferences}. The filter is compiled with the inputs the fetch
	 * compiles it with - the scopes and the locale of the owner request - except that no row is known, so the nested
	 * queries are not restricted to any and no scope of an owner is added. The owners of a query live in its scopes,
	 * and a scope the fetch adds for an owner living elsewhere never refuses what the check admits (see
	 * {@link ReferenceRowFilterCompiler.CompileContext}). The compiled filter is thrown away: compiling it is the
	 * check.
	 *
	 * @param ownerQueryContext planning context of the entity owning the references, in the scopes and the locale of
	 *                          the request the owners are fetched with
	 * @param entitySchema      schema of the entity owning the references
	 * @param referenceSchema   schema of the fetched reference
	 * @param filterBy          the filter of the fetched references
	 */
	private static void verifyReferenceFilter(
		@Nonnull QueryPlanningContext ownerQueryContext,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull FilterBy filterBy
	) {
		ReferenceRowFilterCompiler.compile(
			filterBy,
			new CompileContext(
				entitySchema,
				referenceSchema,
				FilterByVisitor.createConstraintCheckVisitor(ownerQueryContext),
				ownerQueryContext.getScopes(),
				// no row is tested, and the owners of a query live in its scopes
				Set.of(),
				ownerQueryContext.getLocale(),
				null,
				null
			)
		);
	}

	/**
	 * Checks the ordering of the fetched references - the part of {@link #verifyReferenceContentConstraints} that
	 * mirrors the comparator {@link #createPrefetchedEntities} creates and its initialization in
	 * {@link #initNestedQueryComparator}.
	 *
	 * Referenced entities are ordered in their entity level's locale; groups are ordered in their group level's
	 * locale (see {@link #getGroupEntityLocale}). Each level first uses its own opinion, then the reference filter's
	 * opinion, then the owner's locale. The check resolves the same locales as the body fetch and its comparators;
	 * ordering by a localized attribute is refused only when its level resolves no locale.
	 *
	 * @param ownerQueryContext planning context of the entity owning the references
	 * @param entitySchema      schema of the entity owning the references
	 * @param referenceSchema   schema of the fetched reference
	 * @param filterBy          the filter of the fetched references, NULL when there is none
	 * @param orderBy           the ordering of the fetched references
	 */
	private static void verifyReferenceOrdering(
		@Nonnull QueryPlanningContext ownerQueryContext,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable FilterBy filterBy,
		@Nonnull OrderBy orderBy
	) {
		final EntitySchema internalEntitySchema = ownerQueryContext
			.getEntityCollectionOrThrowException(entitySchema.getName(), "check ordering of fetched references")
			.getInternalSchema();
		final OrderingDescriptor orderingDescriptor = ReferenceOrderByVisitor.getComparator(
			ownerQueryContext,
			new DefaultPrefetchRequirementCollector(),
			orderBy,
			internalEntitySchema,
			internalEntitySchema.getReferenceOrThrowException(referenceSchema.getName()),
			ownerQueryContext.getScopes()
		);
		final EntityNestedQueryComparator nestedQueryComparator = orderingDescriptor.nestedQueryComparator();
		if (nestedQueryComparator != null) {
			final Locale locale = getReferencedEntityLocale(filterBy, ownerQueryContext.getLocale());
			final EntityPropertyWithScopes entityOrderBy = nestedQueryComparator.getOrderBy();
			if (entityOrderBy != null) {
				final EntityCollection targetEntityCollection = ownerQueryContext.getEntityCollectionOrThrowException(
					referenceSchema.getReferencedEntityType(), "order references"
				);
				OrderByVisitor.createSorter(
					entityOrderBy.orderBy(),
					locale,
					targetEntityCollection,
					() -> "checking ordering of reference `" + referenceSchema.getName() + "` by entity `" +
						targetEntityCollection.getEntityType() + "`: " + entityOrderBy,
					ownerQueryContext,
					entityOrderBy.scopes()
				);
			}
			final EntityGroupPropertyWithScopes entityGroupOrderBy = nestedQueryComparator.getGroupOrderBy();
			if (entityGroupOrderBy != null) {
				final EntityCollection targetEntityGroupCollection = ofNullable(
						referenceSchema.getReferencedGroupType()
					)
					.filter(it -> referenceSchema.isReferencedGroupTypeManaged())
					.map(it -> ownerQueryContext.getEntityCollectionOrThrowException(it, "order references by group"))
					.orElse(null);
				Assert.isTrue(
					targetEntityGroupCollection != null,
					"The `entityGroupProperty` ordering is specified in the query but the reference `" +
						referenceSchema.getName() + "` does not have managed entity group collection!"
				);
				OrderByVisitor.createSorter(
					entityGroupOrderBy.orderBy(),
					getGroupEntityLocale(filterBy, ownerQueryContext.getLocale()),
					targetEntityGroupCollection,
					() -> "checking ordering of reference groups `" + referenceSchema.getName() +
						"` by entity group `" + targetEntityGroupCollection.getEntityType() + "`: " +
						entityGroupOrderBy,
					ownerQueryContext,
					entityGroupOrderBy.scopes()
				);
			}
		}
	}

	/**
	 * Combines multiple bitmaps using a logical OR operation into a single bitmap containing all primary keys
	 * present in any of the input bitmaps.
	 *
	 * @param values collection of bitmaps to combine
	 * @return a single bitmap representing the OR combination of all input bitmaps, or an empty bitmap if the result
	 * is empty
	 */
	@Nonnull
	private static Bitmap combineWithOr(@Nonnull Collection<Bitmap> values) {
		final PersistentRoaringBitmap[] bitmaps = new PersistentRoaringBitmap[values.size()];
		int i = 0;
		for (Bitmap value : values) {
			bitmaps[i++] = RoaringBitmapBackedBitmap.getRoaringBitmap(value);
		}
		final PersistentRoaringBitmap orResult = PersistentRoaringBitmap.or(bitmaps);
		return orResult.isEmpty() ? EmptyBitmap.INSTANCE : new BaseBitmap(orResult);
	}

	/**
	 * Limits the referenced entity ids to those that really exist in the passed entity collection, evaluated
	 * separately for each examined scope.
	 *
	 * @param allReferencedEntityIdsIncludingNonExisting all referenced entity ids, including ones that
	 *                                                  may point to entities that do not exist
	 * @param entityCollection                          collection whose global indexes decide what exists;
	 *                                                  when `null` the target collection is absent altogether
	 *                                                  and an empty map is returned - which excludes every
	 *                                                  referenced id, it does not pass them through
	 * @param examinedScopes                            scopes in which the existence is checked; a scope with
	 *                                                  no global index is left out of the result entirely
	 * @param requiredLocale                            when not `null` and the target schema is localized,
	 *                                                  entities that have no content in this particular locale
	 *                                                  are excluded as well - they would otherwise be returned
	 *                                                  without a body, which defeats the purpose of
	 *                                                  {@link ManagedReferencesBehaviour#EXISTING}. This mirrors
	 *                                                  the gate applied later by
	 *                                                  `EntityCollection#fetchEntityDecorator`, which exempts
	 *                                                  non-localized schemas from the check altogether
	 * @return ids of entities that exist, per examined scope; a scope in which nothing survives maps to an empty
	 * bitmap, a scope without a global index is missing from the map
	 */
	@Nonnull
	private static Map<Scope, Bitmap> limitToExistingEntities(
		@Nonnull Bitmap allReferencedEntityIdsIncludingNonExisting,
		@Nullable EntityCollection entityCollection,
		@Nonnull Set<Scope> examinedScopes,
		@Nullable Locale requiredLocale
	) {
		if (entityCollection != null) {
			final PersistentRoaringBitmap allPks = RoaringBitmapBackedBitmap.getRoaringBitmap(
				allReferencedEntityIdsIncludingNonExisting);
			// non-localized schemas are exempt from the locale check - exactly as the body fetch gate treats them
			final boolean localeCheckApplies = requiredLocale != null && entityCollection.getSchema().isLocalized();
			final Map<Scope, Bitmap> existingEntityIdsByScope = CollectionUtils.createHashMap(examinedScopes.size());
			for (Scope scope : examinedScopes) {
				final EntityIndex indexByKeyIfExists = entityCollection
					.getIndexByKeyIfExists(
						new EntityIndexKey(EntityIndexType.GLOBAL, scope)
					);
				if (indexByKeyIfExists != null) {
					PersistentRoaringBitmap andResult = PersistentRoaringBitmap.and(
						RoaringBitmapBackedBitmap.getRoaringBitmap(indexByKeyIfExists.getAllPrimaryKeys()),
						allPks
					);
					if (localeCheckApplies) {
						// the per-locale bitmap is stored in the index, so this is a plain intersection against
						// an already materialized bitmap - no formula evaluation takes place here
						andResult = PersistentRoaringBitmap.and(
							andResult,
							RoaringBitmapBackedBitmap.getRoaringBitmap(
								indexByKeyIfExists.getRecordsWithLanguageFormula(requiredLocale).compute()
							)
						);
					}
					existingEntityIdsByScope.put(
						scope,
						andResult.isEmpty() ? EmptyBitmap.INSTANCE : new BaseBitmap(andResult)
					);
				}
			}
			return existingEntityIdsByScope;
		} else {
			return Collections.emptyMap();
		}
	}

	/**
	 * Resolves the locale that the referenced entity (or group) bodies will be fetched with, so that the
	 * {@link ManagedReferencesBehaviour#EXISTING} pre-filtering (see {@link #limitToExistingEntities}) agrees with what
	 * actually happens later during the body fetch. It deliberately reproduces the chain the body fetch goes through:
	 * {@link #fetchReferencedEntities} derives the fetch request from {@link #unwrapFilterBy(FilterBy, boolean)}. Its
	 * locale is then resolved by {@link EvitaRequest}'s derived-request constructor and finally consulted by the entity
	 * collection through {@link EvitaRequest#getRequiredOrImplicitLocale()}.
	 *
	 * Repeated equal locale opinions coalesce within each entity level; conflicting opinions on one level are
	 * rejected. A nested entity opinion takes precedence over its reference level's opinion.
	 *
	 * @param referenceFilterBy the reference-level `filterBy` (may contain its own {@link EntityLocaleEquals})
	 * @param executionContext  the current query execution context
	 * @return the resolved locale, or `null` if none is required
	 */
	@Nullable
	private static Locale resolveRequiredLocale(
		@Nullable FilterBy referenceFilterBy,
		@Nonnull QueryExecutionContext executionContext
	) {
		return getReferencedEntityLocale(
			referenceFilterBy, executionContext.getEvitaRequest().getRequiredOrImplicitLocale()
		);
	}

	/**
	 * Returns the locale the referenced entities of a `referenceContent` are fetched in, which is also the
	 * locale the references of a `referenceContent` nested in their fetch are filtered and ordered in: the locale of
	 * the filter of the `referenceContent` ({@link #findReferenceFilterLocale}), or the locale of the request its
	 * owners are fetched with when the filter names none - as the request derived for the fetch of the bodies
	 * ({@link EvitaRequest#deriveCopyWith(String, FilterBy, OrderBy, io.evitadb.api.query.require.EntityFetchRequire)})
	 * resolves it. Applied level by level from the query down, it yields the locale of the owners of every nested
	 * `referenceContent`.
	 *
	 * @param referenceFilterBy the filter of the `referenceContent`, NULL when there is none
	 * @param ownerLocale       the locale of the request the owners of its references are fetched with, NULL when
	 *                          there is none
	 * @return the locale of the referenced entities, NULL when there is none
	 */
	@Nullable
	public static Locale getReferencedEntityLocale(@Nullable FilterBy referenceFilterBy, @Nullable Locale ownerLocale) {
		return QueryUtils.resolveReferenceBodyLocale(referenceFilterBy, false, ownerLocale);
	}

	/**
	 * Returns the locale of the {@link EntityLocaleEquals} the reference-level `filterBy` hands to the fetch of the
	 * referenced entity bodies - the one {@link #unwrapFilterBy(FilterBy, boolean)} propagates into the derived fetch
	 * request. The body fetch (see {@link #resolveRequiredLocale}), the planning check of the ordering of the
	 * references (see {@link #verifyReferenceOrdering}) use this result. Reference attribute leaves resolve the
	 * reference level itself, without descending into entity or group levels.
	 *
	 * Repeated equal locale opinions coalesce within each entity level; conflicting opinions on one level are
	 * rejected. A nested entity opinion takes precedence over its reference level's opinion.
	 *
	 * @param referenceFilterBy the reference-level `filterBy`, NULL when there is none
	 * @return the locale of the filter, or NULL when it names none
	 */
	@Nullable
	static Locale findReferenceFilterLocale(@Nullable FilterBy referenceFilterBy) {
		return QueryUtils.resolveReferenceBodyLocale(referenceFilterBy, false, null);
	}

	/**
	 * Resolves a group level's own opinion, falling back to the reference level and then its owner.
	 *
	 * @param referenceFilter the reference filter, NULL when absent
	 * @param ownerLocale the enclosing owner's locale
	 * @return the group body's locale
	 */
	@Nullable
	private static Locale getGroupEntityLocale(@Nullable FilterBy referenceFilter, @Nullable Locale ownerLocale) {
		return QueryUtils.resolveReferenceBodyLocale(referenceFilter, true, ownerLocale);
	}

	/**
	 * Gathers and returns the set of scopes that are to be examined based on the provided filter and initial scopes.
	 * The scopes of every `EntityScope` constraint of the filter, at any depth, are added to the provided scopes: the
	 * root of the filter, `entityHaving` and `groupHaving` may each name their own, and a reference may reach an entity
	 * of any of them.
	 *
	 * @param filterBy the filter criteria that may contain constraints influencing the scopes to search
	 * @param scopes   the initial set of scopes to be considered for examination
	 * @return a set of scopes that includes the initial scopes and any additional scopes derived from the filter criteria
	 */
	@Nonnull
	static Set<Scope> gatherSearchedScopes(@Nullable FilterBy filterBy, @Nonnull Set<Scope> scopes) {
		if (filterBy == null) {
			return scopes;
		}
		final List<EntityScope> localScopes = QueryUtils.findConstraints(filterBy, EntityScope.class);
		if (localScopes.isEmpty()) {
			return scopes;
		}
		final Set<Scope> examinedScopes = EnumSet.noneOf(Scope.class);
		examinedScopes.addAll(scopes);
		for (final EntityScope localScope : localScopes) {
			examinedScopes.addAll(localScope.getScope());
		}
		return examinedScopes;
	}

	/**
	 * Conditionally initializes the nested query comparator from the global index of the referenced entity collection.
	 * The initialization is performed only when the comparator is present and has not been initialized yet. The
	 * filter of the fetched references never initializes the ordering: it only assigns the locale of the filter to
	 * the comparator explicitly, and the sorters are set here, by {@link #initializeComparatorFromGlobalIndex}.
	 *
	 * @param entityNestedQueryComparator comparator to initialize, may be null if no ordering is requested
	 * @param referenceSchema             the schema of the reference whose entities are being ordered
	 * @param executionContext            the active execution requesting the reference ordering
	 * @param groupLocale                 the independently resolved locale of the group level
	 */
	private static void initNestedQueryComparator(
		@Nullable EntityNestedQueryComparator entityNestedQueryComparator,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull QueryExecutionContext executionContext,
		@Nullable Locale groupLocale
	) {
		// the filter only sets the locale of the comparator, so the ordering is always initialized here
		if (entityNestedQueryComparator != null && !entityNestedQueryComparator.isInitialized()) {
			final QueryPlanningContext queryContext = executionContext.getQueryContext();
			initializeComparatorFromGlobalIndex(
				referenceSchema,
				queryContext.getEntityCollectionOrThrowException(
					referenceSchema.getReferencedEntityType(),
					"order references"
				),
				ofNullable(referenceSchema.getReferencedGroupType())
					.filter(it -> referenceSchema.isReferencedGroupTypeManaged())
					.map(it -> queryContext.getEntityCollectionOrThrowException(it, "order references by group"))
					.orElse(null),
				entityNestedQueryComparator,
				executionContext,
				groupLocale
			);
		}
	}

	/**
	 * Initializes the {@link Sorter} implementation in the passed `entityNestedQueryComparator` from the global index
	 * of the passed `targetEntityCollection`.
	 *
	 * The queries ordering the referenced entities (and their groups) are planned in contexts derived from the context
	 * of the enclosing query - they are a part of the same logical query, and every comparator of a fetched reference
	 * plans one, so the schema capabilities their orderings name must be counted once with the rest of the query
	 * rather than once per comparator. The derived context also shares the planning policy of the query and never
	 * prefetches, which an ordering without a filter has nothing to prefetch for anyway.
	 *
	 * @param referenceSchema             the schema of the reference
	 * @param targetEntityCollection      collection of the referenced entity type
	 * @param targetEntityGroupCollection collection of the referenced entity type group
	 * @param entityNestedQueryComparator comparator that holds information about requested ordering; its sorters
	 *                                    are set from the global index of the referenced entity collection
	 * @param executionContext            the active execution of the enclosing query
	 * @param groupLocale                 the independently resolved group locale
	 */
	private static void initializeComparatorFromGlobalIndex(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityCollection targetEntityCollection,
		@Nullable EntityCollection targetEntityGroupCollection,
		@Nonnull EntityNestedQueryComparator entityNestedQueryComparator,
		@Nonnull QueryExecutionContext executionContext,
		@Nullable Locale groupLocale
	) {
		final QueryPlanningContext queryContext = executionContext.getQueryContext();
		final EvitaRequest evitaRequest = queryContext.getEvitaRequest();
		final EvitaSession evitaSession = Objects.requireNonNull(queryContext.getEvitaSession());
		final EntityPropertyWithScopes entityOrderBy = entityNestedQueryComparator.getOrderBy();
		if (entityOrderBy != null) {
			final OrderBy orderBy = entityOrderBy.createStandaloneOrderBy();
			final QueryPlanningContext nestedQueryContext = targetEntityCollection.createQueryContext(
				queryContext,
				evitaRequest.deriveCopyWith(
					targetEntityCollection.getEntityType(),
					null,
					orderBy,
					entityNestedQueryComparator.getLocale(),
					entityOrderBy.scopes()
				),
				evitaSession
			);
			nestedQueryContext.markFetchedReferenceOrdering();
			final QueryPlan queryPlan = QueryPlanner.planNestedQuery(
				nestedQueryContext,
				() -> "ordering reference `" + referenceSchema.getName() +
					"` by entity `" + targetEntityCollection.getEntityType() + "`: " + entityOrderBy,
				executionContext
			);
			entityNestedQueryComparator.setSorters(nestedQueryContext.createExecutionContext(), queryPlan.getSorters());
		}
		final EntityGroupPropertyWithScopes entityGroupOrderBy = entityNestedQueryComparator.getGroupOrderBy();
		if (entityGroupOrderBy != null) {
			Assert.isTrue(
				targetEntityGroupCollection != null,
				"The `entityGroupProperty` ordering is specified in the query but the reference `" + referenceSchema.getName() + "` does not have managed entity group collection!"
			);

			final OrderBy orderBy = entityGroupOrderBy.createStandaloneOrderBy();
			final QueryPlanningContext nestedQueryContext = targetEntityGroupCollection.createQueryContext(
				queryContext,
				evitaRequest.deriveCopyWith(
					targetEntityGroupCollection.getEntityType(),
					null,
					orderBy,
					groupLocale,
					entityGroupOrderBy.scopes()
				),
				evitaSession
			);

			nestedQueryContext.markFetchedReferenceOrdering();
			final QueryPlan queryPlan = QueryPlanner.planNestedQuery(
				nestedQueryContext,
				() -> "ordering reference groups `" + referenceSchema.getName() +
					"` by entity group `" + targetEntityGroupCollection.getEntityType() + "`: " + entityGroupOrderBy,
				executionContext
			);
			entityNestedQueryComparator.setGroupSorters(
				nestedQueryContext.createExecutionContext(), queryPlan.getSorters());
		}
	}

	/**
	 * Retrieves or creates a new instance of {@code FilterByVisitor}.
	 * If the provided {@link ReferenceKeeper} already contains a {@code FilterByVisitor}, returns it.
	 * Otherwise, creates a new {@code FilterByVisitor} using the {@code QueryPlanningContext},
	 * stores it in the keeper, and returns the new instance.
	 *
	 * @param queryContext    the context used to create a new {@code FilterByVisitor} if necessary
	 * @param filterByVisitor a keeper holding the {@code FilterByVisitor} instance
	 * @return the existing or newly created {@code FilterByVisitor} instance
	 */
	@Nonnull
	private static FilterByVisitor getFilterByVisitor(
		@Nonnull QueryPlanningContext queryContext, @Nonnull ReferenceKeeper<FilterByVisitor> filterByVisitor) {
		FilterByVisitor visitor = filterByVisitor.getReference();
		if (visitor == null) {
			visitor = createFilterVisitor(queryContext);
			filterByVisitor.setReference(visitor);
		}
		return visitor;
	}

	/**
	 * Creates and returns a new instance of FilterByVisitor configured with the provided query context.
	 *
	 * @param queryContext the query planning context used to configure the FilterByVisitor; must not be null
	 * @return a new instance of FilterByVisitor
	 */
	@Nonnull
	private static FilterByVisitor createFilterVisitor(@Nonnull QueryPlanningContext queryContext) {
		return new FilterByVisitor(
			queryContext,
			Collections.emptyList(),
			TargetIndexes.EMPTY
		);
	}

	/**
	 * Replaces a plain {@link EntityReferenceWithParent} chain with the bodies fetched for it, applying the requested
	 * {@link HierarchyParentsBehaviour} to every ancestor whose body is missing from {@code parentBodies}. The method
	 * is invoked recursively on each ancestor of the chain and builds the result from the root down.
	 *
	 * An ancestor whose requested body cannot be materialized - it holds no data in the query locale, it was deleted,
	 * or the primary key never belonged to an entity at all - is either the point where the chain is cut
	 * ({@link HierarchyParentsBehaviour#MATCHING}) or a bodyless pointer the walk continues above
	 * ({@link HierarchyParentsBehaviour#COMPLETE}), which is why a body may well be reported above a pointer.
	 *
	 * The returned value is NULL when the chain ends *below* the passed reference, i.e. when nothing of it is
	 * reported at all. The two consumers spell that outcome differently and translate it themselves: the parent slot
	 * of an {@link EntityDecorator} carries {@link ParentChainEnd#INSTANCE}, while
	 * {@link EntityReferenceWithParent#parentEntity()} is null-terminated.
	 *
	 * @param entityReference  the entity reference with parent chain to replace with the fetched bodies
	 * @param parentBodies     the map of already fetched parent entity bodies indexed by primary key
	 * @param parentsBehaviour what to do with an ancestor whose requested body could not be materialized
	 * @return the resolved chain starting at the passed reference, or NULL when the chain ends below it
	 */
	@Nullable
	private static EntityClassifierWithParent replaceWithSealedEntities(
		@Nonnull EntityReferenceWithParent entityReference,
		@Nonnull Map<Integer, ServerEntityDecorator> parentBodies,
		@Nonnull HierarchyParentsBehaviour parentsBehaviour
	) {
		final ServerEntityDecorator entityDecorator = parentBodies.get(entityReference.getPrimaryKey());
		if (entityDecorator == null) {
			return switch (parentsBehaviour) {
				// the chain is cut just below this ancestor - neither it nor anything above it is reported
				case MATCHING -> null;
				// the ancestor stays in the chain as a bodyless pointer and the walk continues above it
				case COMPLETE -> new EntityReferenceWithParent(
					entityReference.getType(),
					entityReference.getPrimaryKey(),
					resolveAncestors(entityReference, parentBodies, parentsBehaviour)
				);
			};
		}

		final EntityClassifierWithParent enrichedParentEntity = resolveAncestors(
			entityReference, parentBodies, parentsBehaviour
		);
		// this decorator performs no I/O of its own - it only re-attaches the resolved parent chain, whose reads
		// ServerEntityDecorator#getIoFetchCount reaches by walking the chain this decorator exposes, and whose own
		// reads it reaches through the decorator handed in as the deferred statistics source. Passing the wrapped
		// decorator's own total here instead would bill every body it attaches twice, once inlined and once walked.
		//
		// The walk stops dead at a bodyless pointer, though: an ancestor above one is reachable through no slot
		// this decorator exposes, so nothing else will ever count it. That tail alone is folded into the counters
		// here - exactly when the walk cannot reach it, and never when it can, which would count the ancestor
		// directly above twice.
		final ServerEntityDecorator unreachedAncestor = enrichedParentEntity instanceof ServerEntityDecorator ?
			null : findNearestDecoratedAncestor(enrichedParentEntity);
		return ServerEntityDecorator.decorate(
			entityDecorator,
			enrichedParentEntity == null ? ParentChainEnd.INSTANCE : enrichedParentEntity,
			entityDecorator.getLocalePredicate(),
			new HierarchySerializablePredicate(true),
			entityDecorator.getAttributePredicate(),
			entityDecorator.getAssociatedDataPredicate(),
			entityDecorator.getReferencePredicate(),
			entityDecorator.getPricePredicate(),
			entityDecorator.getAlignedNow(),
			unreachedAncestor == null ? 0 : unreachedAncestor.getIoFetchCount(),
			unreachedAncestor == null ? 0 : unreachedAncestor.getIoFetchedBytes(),
			entityDecorator, null
		);
	}

	/**
	 * Resolves the part of the chain that sits above the passed reference, i.e. applies
	 * {@link #replaceWithSealedEntities(EntityReferenceWithParent, Map, HierarchyParentsBehaviour)} to its parent.
	 *
	 * @param entityReference  the entity reference whose ancestors are to be resolved
	 * @param parentBodies     the map of already fetched parent entity bodies indexed by primary key
	 * @param parentsBehaviour what to do with an ancestor whose requested body could not be materialized
	 * @return the resolved chain above the passed reference, or NULL when nothing is reported above it
	 */
	@Nullable
	private static EntityClassifierWithParent resolveAncestors(
		@Nonnull EntityReferenceWithParent entityReference,
		@Nonnull Map<Integer, ServerEntityDecorator> parentBodies,
		@Nonnull HierarchyParentsBehaviour parentsBehaviour
	) {
		return entityReference.getParentEntity()
			.map(EntityReferenceWithParent.class::cast)
			.map(parentEntity -> replaceWithSealedEntities(parentEntity, parentBodies, parentsBehaviour))
			.orElse(null);
	}

	/**
	 * Walks up a resolved parent chain through any number of bodyless pointers and returns the first ancestor that
	 * carries a body. Used for propagating the IO statistics, which only a {@link ServerEntityDecorator} accumulates.
	 *
	 * @param parentEntity the resolved chain to walk, may be NULL when the chain ends
	 * @return the nearest ancestor carrying a body, or NULL when the chain holds none
	 */
	@Nullable
	private static ServerEntityDecorator findNearestDecoratedAncestor(
		@Nullable EntityClassifierWithParent parentEntity
	) {
		EntityClassifierWithParent examinedEntity = parentEntity;
		while (examinedEntity instanceof EntityReferenceWithParent pointer) {
			examinedEntity = pointer.parentEntity();
		}
		return examinedEntity instanceof ServerEntityDecorator decorator ? decorator : null;
	}

	/**
	 * Groups a list of entities by their scope and returns a map where each scope is associated with an array of
	 * primary keys of the entities belonging to that scope. Primary keys keep the order of the input list and
	 * duplicates are not removed.
	 *
	 * @param entities the list of entities to be processed
	 * @param <T>      the concrete {@link SealedEntity} implementation of the processed entities
	 * @return primary keys of the passed entities grouped by the scope they live in; a scope not present among the
	 * input entities is missing from the map
	 */
	@Nonnull
	private static <T extends SealedEntity> Map<Scope, int[]> getPrimaryKeysIndexedByScope(@Nonnull List<T> entities) {
		final EnumMap<Scope, CompositeIntArray> primaryKeysByScope = new EnumMap<>(Scope.class);
		for (T entity : entities) {
			final CompositeIntArray intArray = primaryKeysByScope.computeIfAbsent(
				entity.getScope(),
				scope -> new CompositeIntArray()
			);
			intArray.add(entity.getPrimaryKeyOrThrowException());
		}
		final EnumMap<Scope, int[]> result = new EnumMap<>(Scope.class);
		for (Entry<Scope, CompositeIntArray> entry : primaryKeysByScope.entrySet()) {
			result.put(entry.getKey(), entry.getValue().toArray());
		}
		return result;
	}

	/**
	 * Traverses the hierarchy structure for the given parent IDs and builds the parent chain
	 * ({@link EntityReferenceWithParent}) for each of them. The method walks from each parent towards the root,
	 * respecting the stop predicate defined in the {@code hierarchyContent}, and registers the full parent chain
	 * in {@code parentEntityReferences} so that shared ancestors are reused across entities.
	 *
	 * Duplicate parent IDs (after sorting) are skipped. When {@code allReferencedParents} is provided (i.e. bodies
	 * are requested), every parent primary key the index actually resolved is added to this writer for later bulk
	 * body fetching - a key the index cannot resolve is left out, because there is no entity behind it to fetch.
	 *
	 * The chain of an ancestor is republished under its own primary key so that entities sharing it are served from
	 * one traversal, but only when the requirement carries no `stopAt`: a bound is measured from the queried entity,
	 * so a sub-chain collected while serving a deeper entity is shorter than the one the ancestor is entitled to in
	 * its own right, and publishing it would hand the shallower entity a chain its own bound never cut.
	 *
	 * A parent primary key the hierarchy index cannot resolve - a deleted ancestor, or one that was never created -
	 * is not silently dropped. It is a key the entity genuinely carries, so it is placed on top of the chain as
	 * a bodyless pointer by {@link #appendUnresolvableParent}, offered to the stop predicate at its own distance with
	 * {@link HierarchyIndexContract#UNKNOWN_LEVEL} as its level, and therefore cut by a `stopAt` bound exactly like
	 * any resolvable ancestor. Because it resolves to nothing, it is the last link of the chain.
	 *
	 * @param entityType             the entity type name used to construct {@link EntityReferenceWithParent} instances
	 * @param scope                  the scope within which the hierarchy index is looked up
	 * @param hierarchyContent       the hierarchy content requirement containing the stop-at predicate specification
	 * @param queryPlanningContext   the query planning context providing access to global entity indexes
	 * @param queryExecutionContext  the query execution context used to initialize the stop predicate if needed
	 * @param entitySchema           the schema of the entity whose hierarchy is being traversed
	 * @param allReferencedParents   optional bitmap writer collecting all discovered parent primary keys for bulk
	 *                               body fetching; null when bodies are not requested
	 * @param parentEntityReferences output map where each parent primary key is associated with its
	 *                               {@link EntityReferenceWithParent} chain (including ancestors)
	 * @param parentIds              the array of parent primary keys to identify and traverse
	 */
	private static void identifyParents(
		@Nonnull String entityType,
		@Nonnull Scope scope,
		@Nonnull HierarchyContent hierarchyContent,
		@Nonnull QueryPlanningContext queryPlanningContext,
		@Nonnull QueryExecutionContext queryExecutionContext,
		@Nonnull EntitySchemaContract entitySchema,
		@Nullable RoaringBitmapWriter<PersistentRoaringBitmap> allReferencedParents,
		@Nonnull IntObjectHashMap<EntityClassifierWithParent> parentEntityReferences,
		int[] parentIds
	) {
		final Optional<GlobalEntityIndex> globalIndexRef = queryPlanningContext.getGlobalEntityIndexIfExists(
			entityType, scope);
		if (globalIndexRef.isPresent()) {
			final GlobalEntityIndex globalIndex = globalIndexRef.get();
			// scope predicate limits the parent traversal
			final HierarchyTraversalPredicate stopPredicate = hierarchyContent.getStopAt()
				.map(
					stopAt -> {
						final HierarchyTraversalPredicate predicate = stopAtConstraintToPredicate(
							TraversalDirection.BOTTOM_UP,
							stopAt,
							queryPlanningContext,
							globalIndex,
							entitySchema,
							null
						);
						if (predicate != null) {
							predicate.initializeIfNotAlreadyInitialized(queryExecutionContext);
						}
						return predicate;
					}
				)
				.orElse(HierarchyTraversalPredicate.NEVER_STOP_PREDICATE);

			// sort parents first
			Arrays.sort(parentIds);
			final ReferenceKeeper<EntityReferenceWithParent> theParent = new ReferenceKeeper<>(null);
			// distance of the node the upward walk offered last, -1 while it has offered none. The walk moves
			// *upwards*, handing the nodes of the reachable fragment over in strictly increasing distance from the
			// queried entity, so the last one offered is also the farthest; a node that finds this value unchanged
			// once its own traverser has run is therefore the top of the fragment
			final int[] farthestOfferedDistance = new int[1];
			// primary keys the current chain already holds - a ring hands the same node back and it must not be
			// mistaken for a key the index cannot resolve
			final IntSet chainMembers = new IntHashSet(8);
			// a sub-chain collected under a bound measured from a deeper entity is shorter than the one its own
			// entity is entitled to, so it must not be published for reuse
			final boolean shareSubChains = hierarchyContent.getStopAt().isEmpty();
			boolean hasPreviousParent = false;
			int previousParent = 0;
			// first, construct EntityReferenceWithParent for each requested parent id
			for (int parentId : parentIds) {
				if (hasPreviousParent && previousParent == parentId) {
					// skip duplicates
					continue;
				}
				hasPreviousParent = true;
				previousParent = parentId;
				theParent.setReference(null);
				farthestOfferedDistance[0] = -1;
				chainMembers.clear();
				globalIndex.traverseHierarchyToRoot(
					(node, level, distance, traverser) -> {
						farthestOfferedDistance[0] = distance;
						if (stopPredicate.test(node.entityPrimaryKey(), level, distance + 1)) {
							chainMembers.add(node.entityPrimaryKey());
							// the check has to ride inside the walk: the self-traversing branch below hands the
							// continuation over as a Runnable and documents it as *optionally* invoked, so it
							// cannot be hoisted out of the two branches
							final Runnable upwardWalk = () -> {
								traverser.run();
								// the walk offered nothing above this node, so it is the top of the reachable
								// fragment; a parent primary key it still carries is one the index cannot resolve
								// and therefore the last link of the chain the entity really has
								if (farthestOfferedDistance[0] == distance && node.parentEntityPrimaryKey() != null) {
									appendUnresolvableParent(
										entityType, stopPredicate, theParent, chainMembers,
										node.parentEntityPrimaryKey(), distance + 2
									);
								}
							};
							if (stopPredicate instanceof SelfTraversingPredicate selfTraversingPredicate) {
								selfTraversingPredicate.traverse(
									node.entityPrimaryKey(), level, distance + 1, upwardWalk);
							} else {
								upwardWalk.run();
							}
							theParent.setReference(new EntityReferenceWithParent(
								entityType, node.entityPrimaryKey(),
								theParent.getReference()
							));
							if (allReferencedParents != null) {
								allReferencedParents.add(node.entityPrimaryKey());
							}
						}
					},
					parentId
				);
				if (farthestOfferedDistance[0] < 0) {
					// the walk offered no node at all, which the index does only for a primary key it cannot
					// resolve - the entity points straight at a break, and that key is its whole parent chain
					appendUnresolvableParent(
						entityType, stopPredicate, theParent, chainMembers, parentId, 1
					);
				}
				// register the parent and also all its parents recursively, there is high chance other entities
				// will share the same parents
				EntityReferenceWithParent parent = theParent.getReference();
				parentEntityReferences.put(parentId, parent);
				while (shareSubChains && parent != null) {
					final EntityClassifierWithParent parentEntity = parent.getParentEntity().orElse(null);
					if (parentEntity == null) {
						parent = null;
					} else {
						parent = new EntityReferenceWithParent(
							parentEntity.getType(),
							parentEntity.getPrimaryKeyOrThrowException(),
							parentEntity.getParentEntity().orElse(null)
						);
						if (!parentEntityReferences.containsKey(parent.primaryKey())) {
							parentEntityReferences.put(parent.primaryKey(), parent);
						}
					}
				}
			}
		}
	}

	/**
	 * Places a bodyless pointer to a parent primary key the hierarchy index cannot resolve on top of the chain
	 * collected so far. Such a key is reached either because an ancestor was deleted from underneath the chain or
	 * because an entity was upserted with a parent that was never created; in both cases it is a primary key the
	 * entity genuinely carries, so it belongs to the reported chain of parent primary keys, and only the requested
	 * body it can never yield distinguishes it from any other ancestor. It is never registered for body fetching -
	 * there is no entity behind it to fetch.
	 *
	 * A ring is the one case where the fragment top carries a key the index resolves perfectly well: the walk stops
	 * on returning to a node it has already collected, which looks from here exactly like a break. The keys the
	 * chain already holds therefore have to be known, and a key among them is dropped rather than reported twice -
	 * a ring member is genuinely carried *and* genuinely already reported.
	 *
	 * The key is offered to the stop predicate at its own position in the chain, exactly like a resolvable ancestor,
	 * so that a `stopAt` bound cuts it when it reaches beyond the bound. Its level is
	 * {@link HierarchyIndexContract#UNKNOWN_LEVEL}, because a chain that does not reach a root has no knowable
	 * depth - the same answer the index gives for every node of such a fragment.
	 *
	 * @param entityType                the entity type name used to construct the pointer
	 * @param stopPredicate             the stop predicate of the `hierarchyContent` requirement
	 * @param theParent                 keeper of the chain collected so far, updated in place when the key is admitted
	 * @param chainMembers              primary keys the chain collected so far already holds
	 * @param unresolvableParentId      the parent primary key the index cannot resolve
	 * @param distanceFromQueriedEntity distance of that key from the entity whose parents are being collected
	 */
	private static void appendUnresolvableParent(
		@Nonnull String entityType,
		@Nonnull HierarchyTraversalPredicate stopPredicate,
		@Nonnull ReferenceKeeper<EntityReferenceWithParent> theParent,
		@Nonnull IntSet chainMembers,
		int unresolvableParentId,
		int distanceFromQueriedEntity
	) {
		if (!chainMembers.contains(unresolvableParentId) &&
			stopPredicate.test(unresolvableParentId, HierarchyIndexContract.UNKNOWN_LEVEL, distanceFromQueriedEntity)) {
			theParent.setReference(
				new EntityReferenceWithParent(entityType, unresolvableParentId, theParent.getReference())
			);
		}
	}

	/**
	 * Creates an instance of {@link PrefetchedEntities} by handling the retrieval and processing of referenced entities,
	 * groups, and their required metadata based on the provided requirements and context.
	 *
	 * @param executionContext                    the context within which a query is executed
	 * @param entitySchema                        the schema defining the structure and relationships of the entity
	 * @param existingEntityRetriever             a provider for retrieving existing entities by their primary keys
	 * @param referencedEntityIdsFormula          a function to compute formulas for referenced entity IDs based on a given
	 *                                            reference name and an integer parameter
	 * @param referenceContractsAccessor          per-source-entity accessor returning the reference contracts (with
	 *                                            attributes) so the slicer can pre-sort by the configured `orderBy`
	 *                                            before fetching
	 * @param ownerAccessor                       returns the source entity with the passed primary key as the fetch
	 *                                            got it, so that the filter of the references judges its rows
	 * @param groupToReferencedEntityIdTranslator a function for translating group IDs to the referenced entity IDs for
	 *                                            a specific reference
	 * @param referencedEntityToGroupIdTranslator a function for translating referenced entity IDs to group IDs based on
	 *                                            entity type, reference name, and group entity primary key
	 * @param entityPrimaryKey                    a map containing the primary keys of the entities involved in the operation, keyed by
	 *                                            the relevant scope
	 * @param referenceName                       the name of the reference for which entities are being prefetched
	 * @param requirements                        the requirements specifying the attributes, filters, and behaviors for fetching entities
	 * @param globalPrefetchCollector             a collector responsible for gathering global prefetch requirements across multiple
	 *                                            operations
	 * @param filterByVisitor                     a reference to a visitor instance used to apply filters based on criteria
	 * @return a {@link PrefetchedEntities} instance containing the prefetched entities, validity mappings, grouped
	 * entities, and any applicable comparators for sorting
	 */
	@Nonnull
	private static PrefetchedEntities createPrefetchedEntities(
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ExistingEntityProvider existingEntityRetriever,
		@Nonnull BiFunction<String, Integer, Formula> referencedEntityIdsFormula,
		@Nonnull BiFunction<String, Integer, Collection<ReferenceContract>> referenceContractsAccessor,
		@Nonnull IntFunction<SealedEntity> ownerAccessor,
		@Nonnull BiFunction<String, Integer, int[]> groupToReferencedEntityIdTranslator,
		@Nonnull TriFunction<Integer, String, Integer, IntStream> referencedEntityToGroupIdTranslator,
		@Nonnull Map<Scope, int[]> entityPrimaryKey,
		@Nonnull String referenceName,
		@Nonnull RequirementContext requirements,
		@Nonnull DefaultPrefetchRequirementCollector globalPrefetchCollector,
		@Nonnull ReferenceKeeper<FilterByVisitor> filterByVisitor
	) {
		final ReferenceSchema referenceSchema = entitySchema.getReferenceOrThrowException(referenceName);
		// initialize requirements with requested attributes
		if (requirements.attributeContent() != null) {
			globalPrefetchCollector.addRequirementsToPrefetch(requirements.attributeContent());
		}

		final OrderingDescriptor orderingDescriptor = requirements.orderBy() == null
			? null
			: ReferenceOrderByVisitor.getComparator(
				executionContext.getQueryContext(),
				globalPrefetchCollector,
				requirements.orderBy(),
				entitySchema,
				referenceSchema,
				// a plain chain is read in each owner's own scope, which an enriched owner may hold outside the
				// scopes its enrichment selects
				entityPrimaryKey.keySet()
			);

		final int ownerCount = entityPrimaryKey.values().stream().mapToInt(array -> array.length).sum();
		final ValidEntityToReferenceMapping validityMapping = new ValidEntityToReferenceMapping(
			ownerCount, referenceSchema, requirements.filterBy() != null
		);
		final int[] filteredReferencedEntityIdsArray;
		final Map<Integer, ServerEntityDecorator> entityIndex;
		final ReferenceSlicingMode slicingMode = resolveSlicingMode(orderingDescriptor, requirements);
		final EntityNestedQueryComparator nestedQueryComparator = slicingMode.nestedQueryComparator();
		final boolean preSortViable = slicingMode.preSortViable();
		final BitmapSlicer slicer = new BitmapSlicer(
			entityPrimaryKey,
			referenceName,
			referencedEntityIdsFormula,
			referencedEntityToGroupIdTranslator,
			slicingMode.chunkTransformer(),
			// only the ordering by a group property needs to know whether a referenced entity keeps one group
			slicingMode.groupSortActive()
		);

		// Resolve entity and group locales independently, so EXISTING agrees with each body's fetch request.
		final Locale requiredLocale = requirements.managedReferencesBehaviour() == ManagedReferencesBehaviour.EXISTING
			? resolveRequiredLocale(requirements.filterBy(), executionContext)
			: null;

		final Bitmap filteredReferencedEntityIds = admitFetchedReferences(
			entityPrimaryKey,
			ownerAccessor,
			executionContext,
			entitySchema,
			referenceSchema,
			filterByVisitor,
			requirements.managedReferencesBehaviour(),
			requirements.filterBy(),
			requiredLocale,
			validityMapping,
			nestedQueryComparator
		);
		// when pre-sort is viable the comparator needs its filteredEntities prepared
		// before slicing; group filter is unused in this path so an empty array suffices
		if (preSortViable && nestedQueryComparator != null) {
			nestedQueryComparator.setFilteredEntities(
				executionContext,
				filteredReferencedEntityIds.getArray(),
				ArrayUtils.EMPTY_INT_ARRAY,
				entityPk -> groupToReferencedEntityIdTranslator.apply(referenceName, entityPk),
				false
			);
		}
		// apply chunking if necessary
		if (requirements.entityFetch() != null) {
			if (!referenceSchema.isReferencedEntityTypeManaged()) {
				throw new EntityNotManagedException(referenceSchema.getReferencedEntityType());
			}
			final Bitmap filteredAndSlicedReferencedIds = preSortViable
				? slicer.sliceEntityIdsSorted(
					toFormula(filteredReferencedEntityIds),
					validityMapping,
					referenceContractsAccessor,
					slicingMode.preSortComparator()
				)
				: slicer.sliceEntityIds(
					toFormula(filteredReferencedEntityIds),
					validityMapping,
					// the decorator pages rows, and several rows of a reference allowing duplicates may share a key
					referenceSchema.getCardinality().allowsDuplicates() ? referenceContractsAccessor : null
				);
			if (!filteredAndSlicedReferencedIds.isEmpty()) {
				// if so, fetch them
				entityIndex = fetchReferencedEntities(
					executionContext,
					referenceSchema,
					referenceSchema.getReferencedEntityType(),
					pk -> existingEntityRetriever.getExistingEntity(referenceName, pk),
					requirements.filterBy(),
					false,
					requirements.orderBy(),
					requirements.entityFetch(),
					filteredAndSlicedReferencedIds
				);
			} else {
				entityIndex = Collections.emptyMap();
			}
		} else {
			// no referenced entity body is fetched, so neither slicing method runs and the slicer records no group -
			// yet the group bodies and the ordering by a group property below both read the groups it records
			if (
				referenceSchema.isReferencedGroupTypeManaged() && referenceSchema.getReferencedGroupType() != null &&
					(requirements.entityGroupFetch() != null || slicingMode.groupSortActive())
			) {
				slicer.collectGroupIds(toFormula(filteredReferencedEntityIds), validityMapping);
			}
			entityIndex = Collections.emptyMap();
		}
		filteredReferencedEntityIdsArray = filteredReferencedEntityIds.getArray();

		final int[] filteredReferencedGroupEntityIdsArray;
		final Map<Integer, ServerEntityDecorator> entityGroupIndex;
		// are we requested to (are we able to) fetch the entity group bodies?
		if (referenceSchema.isReferencedGroupTypeManaged() && referenceSchema.getReferencedGroupType() != null) {
			// if so, fetch them
			final Bitmap filteredReferencedGroupEntityIds = getReferencedGroupIds(
				entityPrimaryKey, executionContext, referenceSchema,
				requirements.managedReferencesBehaviour(),
				requirements.filterBy(),
				requirements.managedReferencesBehaviour() == ManagedReferencesBehaviour.EXISTING ?
					getGroupEntityLocale(
						requirements.filterBy(), executionContext.getEvitaRequest().getRequiredOrImplicitLocale()
					) :
					null,
				slicer
			);

			if (requirements.entityGroupFetch() != null && !filteredReferencedGroupEntityIds.isEmpty()) {
				entityGroupIndex = fetchReferencedEntities(
					executionContext,
					referenceSchema,
					referenceSchema.getReferencedGroupType(),
					pk -> existingEntityRetriever.getExistingGroupEntity(referenceName, pk),
					requirements.filterBy(),
					true,
					requirements.orderBy(),
					new EntityFetch(requirements.entityGroupFetch().getRequirements()),
					filteredReferencedGroupEntityIds
				);
			} else {
				entityGroupIndex = Collections.emptyMap();
			}

			filteredReferencedGroupEntityIdsArray = filteredReferencedGroupEntityIds.getArray();
		} else {
			// if not, leave the index empty
			filteredReferencedGroupEntityIdsArray = ArrayUtils.EMPTY_INT_ARRAY;
			entityGroupIndex = Collections.emptyMap();
		}

		// set them to the comparator instance, if such is provided — this prepares the
		// "pre-sorted" arrays in this comparator for faster sorting. See
		// ReferenceSlicingMode.requiresPostSliceFilteredEntities() for the condition rationale.
		if (nestedQueryComparator != null && slicingMode.requiresPostSliceFilteredEntities()) {
			nestedQueryComparator.setFilteredEntities(
				executionContext,
				filteredReferencedEntityIdsArray,
				filteredReferencedGroupEntityIdsArray,
				entityPk -> groupToReferencedEntityIdTranslator.apply(referenceName, entityPk),
				slicer.isGroupAssignmentVarying()
			);
		}

		return new PrefetchedEntities(
			entityIndex,
			requirements.filterBy() == null &&
				requirements.managedReferencesBehaviour() == ManagedReferencesBehaviour.ANY ?
				null : validityMapping,
			entityGroupIndex,
			orderingDescriptor == null ? null : orderingDescriptor.comparator()
		);
	}

	/**
	 * Decides whether the order-aware pre-fetch slice can engage for the current reference and
	 * pre-computes the comparator/chunk-transformer that should drive the slice.
	 * The three relevant cases are:
	 *
	 *   - no orderBy or comparator is DEFAULT (PK-ascending): bitmap slice agrees with the
	 *     post-fetch sort, so the plain PK-bitmap fast path applies.
	 *   - non-DEFAULT comparator without group ordering: pre-sort each source entity's
	 *     ReferenceContracts using the comparator chain and slice that — `preSortViable` is true
	 *     and `chunkTransformer` carries the requested page/strip.
	 *   - non-DEFAULT comparator WITH group ordering (EntityGroupProperty): the nested query
	 *     comparator needs both filteredEntities and filteredEntityGroups before it can rank;
	 *     the group filter is computed only after the slice, so the optimization can't engage.
	 *     We fall back to fetching all filtered referenced bodies (chunkTransformer is
	 *     {@link NoTransformer#INSTANCE}); the post-fetch sort+chunk in EntityDecorator still
	 *     produces a correct result.
	 *
	 * @param orderingDescriptor parsed orderBy descriptor for the reference, if any was configured
	 * @param requirements       requirement context whose `referenceChunkTransformer` is used for the page/strip
	 *                           when slicing applies
	 * @return the slicing-mode decision — see {@link ReferenceSlicingMode}
	 */
	@Nonnull
	private static ReferenceSlicingMode resolveSlicingMode(
		@Nullable OrderingDescriptor orderingDescriptor,
		@Nonnull RequirementContext requirements
	) {
		final EntityNestedQueryComparator nestedQueryComparator = orderingDescriptor == null
			? null
			: orderingDescriptor.nestedQueryComparator();
		final ReferenceComparator candidateComparator = orderingDescriptor == null
			? null
			: orderingDescriptor.comparator();
		final ReferenceComparator orderingComparator = candidateComparator == ReferenceComparator.DEFAULT
			? null
			: candidateComparator;
		final boolean groupSortActive = nestedQueryComparator != null
			&& nestedQueryComparator.getGroupOrderBy() != null;
		final boolean preSortViable = orderingComparator != null && !groupSortActive;
		final ChunkTransformer chunkTransformer = orderingComparator == null || preSortViable
			? ServerChunkTransformerAccessor.convertIfNecessary(requirements.referenceChunkTransformer())
			: NoTransformer.INSTANCE;
		return new ReferenceSlicingMode(
			nestedQueryComparator,
			orderingComparator,
			preSortViable,
			groupSortActive,
			chunkTransformer
		);
	}

	/**
	 * Captures the slicing-mode decision for a single reference: which comparators participate,
	 * whether the order-aware pre-slice can engage, and which chunk transformer drives the slice.
	 * See {@link #resolveSlicingMode(OrderingDescriptor, RequirementContext)} for the decision logic.
	 *
	 * @param nestedQueryComparator nested-query comparator extracted from the orderBy descriptor (drives both the
	 *                              pre- and post-slice `setFilteredEntities` calls); {@code null} when no orderBy is
	 *                              configured
	 * @param orderingComparator    head of the comparator chain that ranks the references; {@code null} when the
	 *                              orderBy resolves to {@link ReferenceComparator#DEFAULT} (PK-ascending — the bitmap
	 *                              fast path already matches it)
	 * @param preSortViable         {@code true} when the order-aware pre-fetch slice
	 *                              ({@link BitmapSlicer#sliceEntityIdsSorted}) can run: a non-DEFAULT comparator is
	 *                              present AND no group sort is active (group sort needs both filtered entities and
	 *                              filtered groups, the latter only known post-slice)
	 * @param groupSortActive       {@code true} when the orderBy includes an `EntityGroupProperty` ordering — the
	 *                              optimization can't engage and we fall back to the full-fetch path
	 * @param chunkTransformer      transformer that supplies the page/strip math to {@link BitmapSlicer}; carries
	 *                              the requested page/strip when slicing applies, otherwise {@link NoTransformer#INSTANCE}
	 */
	private record ReferenceSlicingMode(
		@Nullable EntityNestedQueryComparator nestedQueryComparator,
		@Nullable ReferenceComparator orderingComparator,
		boolean preSortViable,
		boolean groupSortActive,
		@Nonnull ChunkTransformer chunkTransformer
	) {
		/**
		 * Indicates that the post-slice {@code setFilteredEntities} call on the nested-query comparator is
		 * required. Returns {@code true} either on the PK-bitmap fast path (no pre-sort happened) or when group
		 * sort is active (the comparator needs the real group array, which only exists after the slice).
		 * Returns {@code false} on the pre-sort path where the comparator was already prepared upfront with the
		 * same entity array and an empty group array — calling it again would needlessly redo a sort that
		 * already ran.
		 */
		boolean requiresPostSliceFilteredEntities() {
			return !this.preSortViable || this.groupSortActive;
		}

		/**
		 * Returns the comparator chain that drives the pre-sort slice — must only be called when
		 * {@link #preSortViable} is {@code true}. The invariant `preSortViable ⇒ orderingComparator != null`
		 * is established in {@link #resolveSlicingMode}; this accessor makes it explicit at call sites that
		 * need a non-null comparator for the order-aware slicing path.
		 */
		@Nonnull
		ReferenceComparator preSortComparator() {
			return Objects.requireNonNull(
				this.orderingComparator,
				"orderingComparator must be non-null when preSortViable is true"
			);
		}
	}

	/**
	 * Provides a stream of collected requirement entries, combining provided requirement context entries
	 * with additional default context entries derived from the schema.
	 *
	 * If a default requirement context is provided, entries for references that are not already in the
	 * provided requirement context are generated using this default context. These additional entries
	 * are combined with the existing entries in the requirement context.
	 *
	 * @param requirementContext        a map containing the specific requirement contexts keyed by reference name
	 * @param defaultRequirementContext the default requirement context applied to references not explicitly listed
	 *                                  in {@code requirementContext}, may be null when no defaults are needed
	 * @param entitySchema              the entity schema used to discover all available reference names and check
	 *                                  whether referenced entity/group types are managed
	 * @return a stream of entries mapping reference names to their requirement contexts
	 */
	@Nonnull
	private static Stream<Entry<String, RequirementContext>> getCollectedRequirementStream(
		@Nonnull Map<String, RequirementContext> requirementContext,
		@Nullable RequirementContext defaultRequirementContext,
		@Nonnull EntitySchema entitySchema
	) {
		final Stream<Entry<String, RequirementContext>> collectedRequirements;
		if (defaultRequirementContext == null) {
			collectedRequirements = requirementContext.entrySet().stream();
		} else {
			final Set<String> existingReferenceNames = requirementContext.keySet();
			collectedRequirements = Stream.concat(
				requirementContext.entrySet().stream(),
				entitySchema.getReferences()
					.keySet()
					.stream()
					.filter(referenceName -> !existingReferenceNames.contains(referenceName))
					.map(
						referenceName -> {
							final boolean skipEntityFetch = defaultRequirementContext.entityFetch() != null &&
								!entitySchema.getReferenceOrThrowException(referenceName)
									.isReferencedEntityTypeManaged();
							final boolean skipEntityGroupFetch = defaultRequirementContext.entityGroupFetch() != null &&
								!entitySchema.getReferenceOrThrowException(referenceName)
									.isReferencedGroupTypeManaged();
							return new SimpleEntry<>(
								referenceName,
								skipEntityFetch || skipEntityGroupFetch ?
									new RequirementContext(
										defaultRequirementContext.managedReferencesBehaviour(),
										defaultRequirementContext.attributeContent(),
										skipEntityFetch ? null : defaultRequirementContext.entityFetch(),
										skipEntityGroupFetch ? null : defaultRequirementContext.entityGroupFetch(),
										defaultRequirementContext.filterBy(),
										defaultRequirementContext.orderBy(),
										defaultRequirementContext.referenceChunkTransformer()
									) :
									defaultRequirementContext
							);
						}
					)
			);
		}
		return collectedRequirements;
	}

	/**
	 * Constructor used when an already fetched entity is being further enriched. Bodies the passed `entity` still
	 * carries from its previous fetch are reused instead of being read from the storage again - see
	 * {@link ExistingEntityDecoratorProvider}.
	 *
	 * @param hierarchyContent          requirement for fetching the parents, `null` when parents are not requested
	 * @param referenceFetch            requirements for fetching the references, keyed by reference name
	 * @param namedReferenceFetch       requirements for fetching named reference sets, keyed by
	 *                                  {@link ReferenceContentKey}
	 * @param defaultRequirementContext requirements applied to references with no explicit entry in `referenceFetch`,
	 *                                  `null` when there is no such default
	 * @param executionContext          context of the query this fetch takes part in
	 * @param entity                    the entity being enriched - it has to be an {@link EntityDecorator}, otherwise
	 *                                  the constructor fails with a {@link ClassCastException}
	 * @param chunkTransformerAccessor  accessor providing {@link ChunkTransformer} implementations for particular
	 *                                  references
	 */
	public ReferencedEntityFetcher(
		@Nullable HierarchyContent hierarchyContent,
		@Nonnull Map<String, RequirementContext> referenceFetch,
		@Nonnull Map<ReferenceContentKey, RequirementContext> namedReferenceFetch,
		@Nullable RequirementContext defaultRequirementContext,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull EntityContract entity,
		@Nonnull ChunkTransformerAccessor chunkTransformerAccessor
	) {
		this(
			hierarchyContent,
			referenceFetch, namedReferenceFetch, defaultRequirementContext,
			executionContext,
			new ExistingEntityDecoratorProvider((EntityDecorator) entity),
			chunkTransformerAccessor
		);
	}

	/**
	 * Constructor used for the initial entity construction, when nothing has been fetched yet - every referenced body
	 * has to be read from the storage (see {@link EmptyEntityProvider}).
	 *
	 * @param hierarchyContent          requirement for fetching the parents, `null` when parents are not requested
	 * @param referenceFetch            requirements for fetching the references, keyed by reference name
	 * @param namedReferenceFetch       requirements for fetching named reference sets, keyed by
	 *                                  {@link ReferenceContentKey}
	 * @param defaultRequirementContext requirements applied to references with no explicit entry in `referenceFetch`,
	 *                                  `null` when there is no such default
	 * @param executionContext          context of the query this fetch takes part in
	 * @param chunkTransformerAccessor  accessor providing {@link ChunkTransformer} implementations for particular
	 *                                  references
	 */
	public ReferencedEntityFetcher(
		@Nullable HierarchyContent hierarchyContent,
		@Nonnull Map<String, RequirementContext> referenceFetch,
		@Nonnull Map<ReferenceContentKey, RequirementContext> namedReferenceFetch,
		@Nullable RequirementContext defaultRequirementContext,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull ChunkTransformerAccessor chunkTransformerAccessor
	) {
		this(
			hierarchyContent,
			referenceFetch, namedReferenceFetch, defaultRequirementContext,
			executionContext,
			EmptyEntityProvider.INSTANCE, chunkTransformerAccessor
		);
	}

	/**
	 * Internal constructor both public ones delegate to - they differ only in the way already fetched bodies are
	 * looked up. See them for the description of the remaining parameters.
	 *
	 * @param existingEntityRetriever provider of entity bodies fetched during a previous fetch of the same entity;
	 *                                {@link EmptyEntityProvider#INSTANCE} when there is no such history
	 */
	private ReferencedEntityFetcher(
		@Nullable HierarchyContent hierarchyContent,
		@Nonnull Map<String, RequirementContext> referenceFetch,
		@Nonnull Map<ReferenceContentKey, RequirementContext> namedReferenceFetch,
		@Nullable RequirementContext defaultRequirementContext,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull ExistingEntityProvider existingEntityRetriever,
		@Nonnull ChunkTransformerAccessor chunkTransformerAccessor
	) {
		this.hierarchyContent = hierarchyContent;
		this.referenceFetch = referenceFetch;
		this.namedReferenceFetch = namedReferenceFetch;
		this.defaultRequirementContext = defaultRequirementContext;
		this.executionContext = executionContext;
		this.existingEntityRetriever = existingEntityRetriever;
		this.chunkTransformerAccessor = chunkTransformerAccessor;
	}

	/**
	 * Single-entity variant of the prefetch. It first makes sure the entity really carries its reference container
	 * (it may have arrived from the cache without it), and then prefetches the parents and the referenced bodies for
	 * this one entity.
	 *
	 * Because only a single entity is processed, the `entityPk` handed to the resolver lambdas can never be anything
	 * else than the primary key of this very entity - the lambdas therefore ignore it and read the entity directly.
	 *
	 * Unlike the bulk variant this path does not open its own {@link QueryPhase#FETCHING_REFERENCE_BODIES} telemetry
	 * step; the nested {@link QueryPhase#FETCHING_REFERENCES} and {@link QueryPhase#FETCHING_PARENTS} steps of the
	 * individual fetches are still recorded.
	 *
	 * @param entity           the entity whose references should be prefetched
	 * @param entityCollection collection the entity belongs to, used to lazily fetch the missing reference container
	 * @return the entity with its references guaranteed to be fetched - possibly a different (richer) instance than
	 * the one passed in
	 */
	@Nonnull
	@Override
	public <T extends SealedEntity> T initReferenceIndex(
		@Nonnull T entity, @Nonnull EntityCollectionContract entityCollection) {
		// we need to ensure that references are fetched in order to be able to provide information about them
		final EntityCollection internalEntityCollection = (EntityCollection) entityCollection;
		final T richEnoughEntity = internalEntityCollection.ensureReferencesFetched(entity);
		final Entity theEntity = richEnoughEntity instanceof EntityDecorator entityDecorator ?
			entityDecorator.getDelegate() : (Entity) richEnoughEntity;
		final Scope ownerScope = theEntity.getScope();

		// prefetch the parents
		if (entityCollection.getSchema().isWithHierarchy()) {
			prefetchParents(
				this.hierarchyContent,
				this.executionContext,
				entityCollection,
				List.of(ownerScope),
				scope -> theEntity.getParent().stream().toArray(),
				1
			);
		}
		// prefetch the entities
		this.envelopingEntityRequest = prefetchEntities(
			this.referenceFetch,
			this.namedReferenceFetch,
			this.defaultRequirementContext,
			this.executionContext,
			internalEntityCollection.getInternalSchema(),
			this.existingEntityRetriever,
			(referenceName, entityPk) ->
				// we can ignore the entityPk, because this method processes only single entity,
				// and it can't be anything else than the pk of this entity
				toFormula(
					theEntity
						.getReferences(referenceName)
						.stream()
						.mapToInt(ReferenceContract::getReferencedPrimaryKey)
						.toArray()
				),
			// reference contract accessor — gives access to the source entity's references
			// (including their reference attributes) so BitmapSlicer can sort them by the
			// configured orderBy comparator before deciding which referenced entity bodies
			// to actually fetch
			(referenceName, entityPk) -> theEntity.getReferences(referenceName),
			// owner accessor - this entity is the only owner there is
			entityPk -> richEnoughEntity,
			(referenceName, groupId) -> {
				// allocation-optimized: hot path, avoids two stream allocations per group filter
				final Collection<ReferenceContract> references = theEntity.getReferences(referenceName);
				final int[] buffer = new int[references.size()];
				int count = 0;
				for (ReferenceContract ref : references) {
					final Optional<GroupEntityReference> group = ref.getGroup();
					if (group.isPresent() && group.get().getPrimaryKey() == groupId.intValue()) {
						buffer[count++] = ref.getReferencedPrimaryKey();
					}
				}
				return count == buffer.length ? buffer : Arrays.copyOf(buffer, count);
			},
			(entityPrimaryKey, referenceName, referencedEntityId) ->
				theEntity.getReferences(referenceName, referencedEntityId)
					.stream()
					.map(ReferenceContract::getGroup)
					.flatMap(Optional::stream)
					.mapToInt(GroupEntityReference::getPrimaryKeyOrThrowException),
			Map.of(
				ownerScope,
				new int[]{theEntity.getPrimaryKeyOrThrowException()}
			)
		);

		return richEnoughEntity;
	}

	/**
	 * Bulk variant of the prefetch and the main entry point for a whole page of results. All entities are first made
	 * sure to carry their reference containers, then the parents and all the referenced bodies are fetched in bulk -
	 * once per reference instead of once per entity, which is the entire point of this class.
	 *
	 * The prefetch is wrapped in the {@link QueryPhase#FETCHING_REFERENCE_BODIES} telemetry step, popped in a
	 * `finally` block so that a failing fetch cannot unbalance the step stack. The per-reference storage reads appear
	 * nested below it as {@link QueryPhase#FETCHING_REFERENCES} children.
	 *
	 * @param entities         the entities whose references should be prefetched
	 * @param entityCollection collection the entities belong to, used to lazily fetch missing reference containers
	 * @return the very same list instance that was passed in - the prefetched data stay in this fetcher and are
	 * handed over to the {@link EntityDecorator} constructors afterwards
	 */
	@Nonnull
	@Override
	public <T extends SealedEntity> List<T> initReferenceIndex(
		@Nonnull List<T> entities, @Nonnull EntityCollectionContract entityCollection) {
		// we need to ensure that references are fetched in order to be able to provide information about them
		final EntityCollection internalCollection = (EntityCollection) entityCollection;
		final List<T> richEnoughEntities = new ArrayList<>(entities.size());
		final IntObjectMap<SealedEntity> richEnoughEntitiesByPrimaryKey = new IntObjectHashMap<>(entities.size());
		for (T entity : entities) {
			final T richEnoughEntity = internalCollection.ensureReferencesFetched(entity);
			richEnoughEntities.add(richEnoughEntity);
			richEnoughEntitiesByPrimaryKey.put(richEnoughEntity.getPrimaryKeyOrThrowException(), richEnoughEntity);
		}

		// prefetch the parents
		if (entityCollection.getSchema().isWithHierarchy()) {
			// collect parent ids by their scope
			final EnumMap<Scope, CompositeIntArray> parentIdsByScopeBuilder = new EnumMap<>(Scope.class);
			for (T entity : richEnoughEntities) {
				final Entity delegate = entity instanceof EntityDecorator entityDecorator ?
					entityDecorator.getDelegate() : (Entity) entity;
				if (delegate.getParent().isPresent()) {
					parentIdsByScopeBuilder
						.computeIfAbsent(entity.getScope(), scope -> new CompositeIntArray())
						.add(delegate.getParent().orElseThrow());
				}
			}
			final EnumMap<Scope, int[]> parentIdsByScope = new EnumMap<>(Scope.class);
			for (Entry<Scope, CompositeIntArray> entry : parentIdsByScopeBuilder.entrySet()) {
				parentIdsByScope.put(entry.getKey(), entry.getValue().toArray());
			}

			prefetchParents(
				this.hierarchyContent,
				this.executionContext,
				entityCollection,
				parentIdsByScope.keySet(),
				scope -> parentIdsByScope.getOrDefault(scope, ArrayUtils.EMPTY_INT_ARRAY),
				richEnoughEntities.size()
			);
		}

		final Supplier<Map<Integer, Entity>> entityIndexSupplier = new EntityIndexSupplier<>(richEnoughEntities);
		final ReferenceMapping groupToEntityIdMapping = new ReferenceMapping(
			entityCollection.getSchema().getReferences().size(),
			richEnoughEntities
		);

		// prefetch the entities
		this.executionContext.pushStep(QueryPhase.FETCHING_REFERENCE_BODIES);
		try {
			this.envelopingEntityRequest = prefetchEntities(
				this.referenceFetch,
				this.namedReferenceFetch,
				this.defaultRequirementContext,
				this.executionContext,
				internalCollection.getInternalSchema(),
				this.existingEntityRetriever,
				(referenceName, entityPk) -> toFormula(
					entityIndexSupplier.get().get(entityPk).getReferences(referenceName)
						.stream()
						.mapToInt(ReferenceContract::getReferencedPrimaryKey)
						.toArray()
				),
				// reference contract accessor — see single-entity branch for rationale
				(referenceName, entityPk) -> entityIndexSupplier.get().get(entityPk).getReferences(referenceName),
				richEnoughEntitiesByPrimaryKey::get,
				groupToEntityIdMapping::getReferencedEntityPrimaryKeys,
				groupToEntityIdMapping::getGroup,
				getPrimaryKeysIndexedByScope(entities)
			);
		} finally {
			this.executionContext.popStep();
		}

		return entities;
	}

	@Nullable
	@Override
	public Function<Integer, EntityClassifierWithParent> getParentEntityFetcher() {
		return ofNullable(this.parentEntities)
			.map(
				prefetchedEntities -> (Function<Integer, EntityClassifierWithParent>) primaryKey -> {
					final EntityClassifierWithParent resolvedChain = prefetchedEntities.get(primaryKey);
					// a key the index never received - a scope holding no hierarchy index contributes none - is still
					// a resolved answer: nothing is reported above the entity. NULL would mean the opposite, that
					// nobody looked, and would send the decorator back to the raw ancestor its delegate carries
					return resolvedChain == null ? ParentChainEnd.INSTANCE : resolvedChain;
				}
			)
			.orElse(null);
	}

	/**
	 * Returns the request that has to be used to fetch the top level (enveloping) entity - it may have been widened
	 * with requirements the reference comparators need in order to sort. Available only once one of the
	 * `initReferenceIndex` methods has run; premature access ends with {@link GenericEvitaInternalError}.
	 */
	@Nonnull
	@Override
	public EvitaRequest getEnvelopingEntityRequest() {
		Assert.isPremiseValid(
			this.envelopingEntityRequest != null,
			() -> new GenericEvitaInternalError("Enveloping entity request must be initialized before it's accessed.")
		);
		return this.envelopingEntityRequest;
	}

	/**
	 * Provides access to the referenced entity bodies prefetched for the passed reference. When the reference was not
	 * prefetched at all, a no-op function resolving every primary key to `null` is returned instead of failing.
	 * Requires a preceding `initReferenceIndex` call - fails with {@link GenericEvitaInternalError} otherwise.
	 */
	@Nonnull
	@Override
	public Function<Integer, SealedEntity> getEntityFetcher(@Nonnull ReferenceSchemaContract referenceSchema) {
		return requireFetchedEntities().getEntityFetcher(referenceSchema);
	}

	/**
	 * Provides access to the group entity bodies prefetched for the passed reference. When the reference was not
	 * prefetched at all, a no-op function resolving every primary key to `null` is returned instead of failing.
	 * Requires a preceding `initReferenceIndex` call - fails with {@link GenericEvitaInternalError} otherwise.
	 */
	@Nonnull
	@Override
	public Function<Integer, SealedEntity> getEntityGroupFetcher(@Nonnull ReferenceSchemaContract referenceSchema) {
		return requireFetchedEntities().getEntityGroupFetcher(referenceSchema);
	}

	/**
	 * Tells whether the prefetch could have resolved a group body for the passed reference at all. It is `false`
	 * when no group bodies were prefetched for the reference, which lets the caller skip a scan that could only
	 * find nothing. Requires a preceding `initReferenceIndex` call - fails with
	 * {@link GenericEvitaInternalError} otherwise.
	 */
	@Override
	public boolean mayCarryGroupBodies(@Nonnull ReferenceSchemaContract referenceSchema) {
		return requireFetchedEntities().mayCarryGroupBodies(referenceSchema);
	}

	/**
	 * Returns the comparator ordering the references of the passed reference schema, or `null` when the reference was
	 * not prefetched at all or no ordering was requested for it. Requires a preceding `initReferenceIndex` call -
	 * fails with {@link GenericEvitaInternalError} otherwise.
	 */
	@Nullable
	@Override
	public ReferenceComparator getEntityComparator(@Nonnull ReferenceSchemaContract referenceSchema) {
		return requireFetchedEntities().getEntityComparator(referenceSchema);
	}

	/**
	 * Returns the predicate deciding which references of the passed reference schema remain visible for a particular
	 * owner entity - it is backed by the {@link ValidEntityToReferenceMapping} built during the prefetch. Returns
	 * `null` when the reference was not prefetched at all or when nothing had to be filtered out. Requires
	 * a preceding `initReferenceIndex` call - fails with {@link GenericEvitaInternalError} otherwise.
	 */
	@Nullable
	@Override
	public BiPredicate<Integer, ReferenceContract> getEntityFilter(
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		return requireFetchedEntities().getEntityFilter(referenceSchema);
	}

	/**
	 * Returns the `attributeContent` requirement that has to be applied when the references of the passed reference
	 * schema are read. It is gathered during the prefetch, both from the reference's own `attributeContent`
	 * requirement and from whatever the ordering turned out to need, so that all these attributes come along with the
	 * references in a single read. Returns `null` when nothing extra has to be prefetched. Requires a preceding
	 * `initReferenceIndex` call - fails with {@link GenericEvitaInternalError} otherwise.
	 */
	@Nullable
	@Override
	public AttributeContent getAttributeContentToPrefetch(
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		return requireFetchedEntities().getAttributeContentToPrefetch(referenceSchema);
	}

	/**
	 * Wraps the passed references into the {@link DataChunk} requested for the given reference name (page / strip).
	 * The `entity` argument is part of the {@link ReferenceFetcher} contract but is not consulted here - the chunking
	 * is driven purely by the per-reference {@link ChunkTransformer}. The return value of
	 * {@link #requireFetchedEntities()} is not used either; the call only asserts that the prefetch has already run.
	 */
	@Nonnull
	@Override
	public DataChunk<ReferenceContract> createChunk(
		@Nonnull Entity entity, @Nonnull String referenceName, @Nonnull List<ReferenceContract> references) {
		requireFetchedEntities();
		return this.chunkTransformerAccessor.apply(referenceName)
			.createChunk(references);
	}

	/**
	 * Returns the {@link ReferenceSetFetcher} that the prefetch built for the named reference set of the given
	 * instance name. Named reference sets are separate views over the same source references, each with its own
	 * filtering, ordering and chunking - which is exactly why they are kept aside from {@link #fetchedEntities}.
	 *
	 * @param instanceName {@link ReferenceContentKey#instanceName()} of the named reference set - unique among the
	 *                     named references of a single entity type
	 * @return the fetcher associated with the given instance name, never null
	 * @throws GenericEvitaInternalError if {@link #prefetchEntities} has not been called prior to this method, or
	 *                                   if it prepared no fetcher for the passed instance name
	 */
	@Internal("internal to the fetch pipeline")
	@Nonnull
	public ReferenceSetFetcher getMinimalReferenceFetcher(@Nonnull String instanceName) {
		Assert.isPremiseValid(
			this.namedFetchedEntities != null,
			() -> new GenericEvitaInternalError(
				"Method `prefetchEntities` must be called prior creating named fetchers!")
		);
		final ReferenceSetFetcher namedFetcher = this.namedFetchedEntities.get(instanceName);
		Assert.isPremiseValid(
			namedFetcher != null,
			() -> new GenericEvitaInternalError(
				"No reference fetcher was prepared for reference content instance `" + instanceName + "`!"
			)
		);
		return namedFetcher;
	}

	/**
	 * Asserts that {@link #fetchedEntities} has been initialized by a prior call to {@link #initReferenceIndex}
	 * and returns the initialized instance.
	 *
	 * @return the initialized {@link ReferenceSetFetcher} instance
	 * @throws GenericEvitaInternalError if {@link #initReferenceIndex} has not been called yet
	 */
	@Nonnull
	private ReferenceSetFetcher requireFetchedEntities() {
		Assert.isPremiseValid(
			this.fetchedEntities != null,
			() -> new GenericEvitaInternalError(
				"Method `initReferenceIndex` must be called prior to accessing reference data!"
			)
		);
		return this.fetchedEntities;
	}

	/**
	 * Method executes all the necessary referenced entities fetch. It loads only those referenced entities that are
	 * mentioned in `referenceFetch`. Execution reuses potentially existing fetched referenced entities from
	 * the last enrichment of the same entity. Comparator requirements widen the request for `entitySchema`
	 * even when the query context has no collection or targets a different owner.
	 *
	 * @param referenceFetch                      the map of reference names to their requirements
	 * @param namedReferenceFetch                 the map of reference content instance and reference names to their requirements
	 * @param defaultRequirementContext           the default requirements for all references
	 * @param executionContext                    query context used for querying the entity
	 * @param entitySchema                        the schema of the entity
	 * @param existingEntityRetriever             function that provides access to already fetched referenced entities (relict of last enrichment)
	 * @param referencedEntityIdsFormula          the formula containing superset of all possible referenced entities
	 * @param referenceContractsAccessor          per-source-entity accessor returning the reference contracts (with
	 *                                            attributes) so the slicer can pre-sort by the configured `orderBy`
	 *                                            before fetching
	 * @param ownerAccessor                       returns the top entity with the passed primary key as the fetch got
	 *                                            it, so that the filter of the references judges its rows
	 * @param groupToReferencedEntityIdTranslator the function that translates group ids to referenced entity ids
	 * @param referencedEntityToGroupIdTranslator the function that translates referenced entity ids to group ids
	 * @param entityPrimaryKey                    the array of top entity primary keys for which the references are being fetched
	 * @return the request that should be used to fetch the enveloping (top level) entity - the original request when
	 * nothing extra had to be collected, or its copy widened by the requirements the comparators need
	 */
	@Nonnull
	private EvitaRequest prefetchEntities(
		@Nonnull Map<String, RequirementContext> referenceFetch,
		@Nonnull Map<ReferenceContentKey, RequirementContext> namedReferenceFetch,
		@Nullable RequirementContext defaultRequirementContext,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ExistingEntityProvider existingEntityRetriever,
		@Nonnull BiFunction<String, Integer, Formula> referencedEntityIdsFormula,
		@Nonnull BiFunction<String, Integer, Collection<ReferenceContract>> referenceContractsAccessor,
		@Nonnull IntFunction<SealedEntity> ownerAccessor,
		@Nonnull BiFunction<String, Integer, int[]> groupToReferencedEntityIdTranslator,
		@Nonnull TriFunction<Integer, String, Integer, IntStream> referencedEntityToGroupIdTranslator,
		@Nonnull Map<Scope, int[]> entityPrimaryKey
	) {
		final ReferenceKeeper<FilterByVisitor> filterByVisitor = new ReferenceKeeper<>(null);
		final Stream<Entry<String, RequirementContext>> collectedRequirements = getCollectedRequirementStream(
			referenceFetch, defaultRequirementContext, entitySchema
		);

		final DefaultPrefetchRequirementCollector globalPrefetchCollector = new DefaultPrefetchRequirementCollector();
		this.fetchedEntities = new ReferencedSetEntityFetcher(
			collectedRequirements
				.filter(it -> it.getValue().requiresInit())
				.collect(
					Collectors.toMap(
						Entry::getKey,
						it -> createPrefetchedEntities(
							executionContext,
							entitySchema,
							existingEntityRetriever,
							referencedEntityIdsFormula,
							referenceContractsAccessor,
							ownerAccessor,
							groupToReferencedEntityIdTranslator,
							referencedEntityToGroupIdTranslator,
							entityPrimaryKey,
							it.getKey(),
							it.getValue(),
							globalPrefetchCollector,
							filterByVisitor
						)
					)
				),
			this.chunkTransformerAccessor,
			globalPrefetchCollector
		);
		if (namedReferenceFetch.isEmpty()) {
			this.namedFetchedEntities = Collections.emptyMap();
		} else {
			this.namedFetchedEntities = CollectionUtils.createHashMap(namedReferenceFetch.size());
			for (Entry<ReferenceContentKey, RequirementContext> namedEntry : namedReferenceFetch.entrySet()) {
				final ReferenceContentKey rck = namedEntry.getKey();
				final RequirementContext namedRequirementContext = namedEntry.getValue();
				final ChunkTransformer namedChunkTransformer = namedRequirementContext.referenceChunkTransformer();
				final ChunkTransformerAccessor namedChunkTransformerAccessor = referenceName -> namedChunkTransformer;
				final DefaultPrefetchRequirementCollector namedCollector = new DefaultPrefetchRequirementCollector();
				// a named set asking for attributes and nothing else needs no referenced entity index built for it,
				// and gets an empty one - `ReferencedSetEntityFetcher` answers a reference name it holds nothing for
				// with no-op entity fetchers and no narrowing, which is precisely what such a set asked for. The
				// fetcher itself must exist either way, because every named set is composed through its own.
				final Map<String, PrefetchedEntities> namedPrefetchedEntities = namedRequirementContext.requiresInit() ?
					Map.of(
						rck.referenceName(),
						createPrefetchedEntities(
							executionContext,
							entitySchema,
							existingEntityRetriever,
							referencedEntityIdsFormula,
							referenceContractsAccessor,
							ownerAccessor,
							groupToReferencedEntityIdTranslator,
							referencedEntityToGroupIdTranslator,
							entityPrimaryKey,
							rck.referenceName(),
							namedRequirementContext,
							namedCollector,
							filterByVisitor
						)
					) :
					Map.of();
				this.namedFetchedEntities.put(
					rck.instanceName(),
					new ReferencedSetEntityFetcher(
						namedPrefetchedEntities,
						namedChunkTransformerAccessor,
						namedCollector
					)
				);
			}
		}

		return ofNullable(globalPrefetchCollector.getEntityFetch())
			.map(it -> executionContext.getEvitaRequest().deriveCopyWith(entitySchema.getName(), it))
			.orElse(executionContext.getEvitaRequest());
	}

	/**
	 * Method executes all the necessary hierarchical entities fetch. Execution reuses potentially existing fetched
	 * hierarchical entities from the last enrichment of the same entity.
	 *
	 * Once this method has run, every chain in {@link #parentEntities} is terminated - a key whose chain reports
	 * nothing above it maps to {@link ParentChainEnd#INSTANCE} rather than to NULL, in both the body-requesting and
	 * the bodyless branch. This is the invariant {@link EntityDecorator#getParentEntity()} leans on: NULL is the slot
	 * value that means "nobody resolved the parent", so its fallback to the pointer the delegate carries is
	 * unreachable for anything this method resolved and serves only decorators built outside this path.
	 *
	 * @param hierarchyContent  the requirement specification for the hierarchical entities
	 * @param executionContext  query context used for querying the entity
	 * @param entityCollection  the entity collection whose hierarchy is being traversed
	 * @param scopes            the set of scopes within which to look up hierarchy indexes
	 * @param parentIdsSupplier the function returning the array of parent entity primary keys to prefetch for a given
	 *                          scope
	 * @param parentCount       number of entities being processed, used only as the initial capacity hint of the
	 *                          internal parent index - the number of parents actually discovered may differ in
	 *                          either direction, since the traversal walks all the way to the root and shared
	 *                          ancestors are registered only once
	 */
	private void prefetchParents(
		@Nullable HierarchyContent hierarchyContent,
		@Nonnull QueryExecutionContext executionContext,
		@Nonnull EntityCollectionContract entityCollection,
		@Nonnull Collection<Scope> scopes,
		@Nonnull Function<Scope, int[]> parentIdsSupplier,
		int parentCount
	) {
		// prefetch only if there is any requirement
		if (hierarchyContent != null) {
			final IntObjectHashMap<EntityClassifierWithParent> parentEntityReferences = new IntObjectHashMap<>(
				parentCount);
			final boolean bodyRequired = hierarchyContent.getEntityFetch().isPresent();
			final RoaringBitmapWriter<PersistentRoaringBitmap> allReferencedParents = bodyRequired ?
				RoaringBitmapBackedBitmap.buildWriter() : null;

			// initialize used data structures
			final EntitySchemaContract entitySchema = entityCollection.getSchema();
			final String entityType = entitySchema.getName();
			final QueryPlanningContext queryContext = executionContext.getQueryContext();

			for (Scope scope : scopes) {
				identifyParents(
					entityType, scope, hierarchyContent,
					queryContext, executionContext,
					entitySchema,
					allReferencedParents,
					parentEntityReferences,
					parentIdsSupplier.apply(scope)
				);
			}

			// second, replace the EntityReferenceWithParent with EntityDecorator if the bodies are requested
			if (bodyRequired) {
				final EvitaRequest fetchRequest = deriveParentBodyRequest(
					executionContext.getEvitaRequest(),
					entityType,
					hierarchyContent.getEntityFetch().get()
				);
				final EntityCollection referencedCollection = queryContext.getEntityCollectionOrThrowException(
					entityType, "fetch parents"
				);
				final Map<Integer, ServerEntityDecorator> parentBodies = fetchParentBodies(
					new BaseBitmap(allReferencedParents.get()),
					fetchRequest, executionContext,
					referencedCollection,
					this.existingEntityRetriever::getExistingParentEntity
				);

				// replace the previous EntityReferenceWithParent with EntityDecorator with filled parent
				final HierarchyParentsBehaviour parentsBehaviour = hierarchyContent.getParentsBehaviour();
				final IntObjectHashMap<EntityClassifierWithParent> parentSealedEntities = new IntObjectHashMap<>(
					parentEntityReferences.size());
				for (IntObjectCursor<EntityClassifierWithParent> parentRef : parentEntityReferences) {
					parentSealedEntities.put(
						parentRef.key,
						terminateChain(
							ofNullable(parentRef.value)
								.map(EntityReferenceWithParent.class::cast)
								.map(it -> replaceWithSealedEntities(it, parentBodies, parentsBehaviour))
								.orElse(null)
						)
					);
				}
				// initialize rich SealedEntities index
				this.parentEntities = parentSealedEntities;
			} else {
				// initialize plain EntityReferenceWithParent - no body was requested, so both parents behaviours
				// are inert and the complete chain of parent primary keys is reported as it stands
				this.parentEntities = terminateEmptyChains(parentEntityReferences);
			}
		}
	}

	/**
	 * Builds the request the ancestor bodies are read with.
	 *
	 * A query states the locale it is asked in as a filter, and the body read consults exactly that
	 * ({@link EvitaRequest#getRequiredOrImplicitLocale()}) when it decides whether an ancestor materializes - which is
	 * what makes {@link HierarchyParentsBehaviour#MATCHING} cut the chain below an ancestor that holds no data in it.
	 * An enrichment has no filter of its own: the request is assembled from the entity's own predicates and names its
	 * locales through `dataInLocales` instead, so the walk it runs would materialize the very ancestor the original
	 * query hid and hand back a different chain for a call that was asked to add nothing. When the entity was fetched
	 * in a single locale, that locale is therefore restated as a filter for the body read alone. Several locales carry
	 * no single gate to apply and are left as they are.
	 *
	 * @param sourceRequest the request this fetch takes part in
	 * @param entityType    the hierarchical collection the ancestors are read from
	 * @param entityFetch   the requirement describing the requested ancestor richness
	 * @return the request the ancestor bodies are read with
	 */
	@Nonnull
	private EvitaRequest deriveParentBodyRequest(
		@Nonnull EvitaRequest sourceRequest,
		@Nonnull String entityType,
		@Nonnull EntityFetch entityFetch
	) {
		if (this.existingEntityRetriever != EmptyEntityProvider.INSTANCE &&
			sourceRequest.getRequiredOrImplicitLocale() == null) {
			final Set<Locale> requiredLocales = sourceRequest.getRequiredLocales();
			if (requiredLocales != null && requiredLocales.size() == 1) {
				return sourceRequest.deriveCopyWith(
					entityType,
					filterBy(entityLocaleEquals(requiredLocales.iterator().next())),
					null,
					entityFetch
				);
			}
		}
		return sourceRequest.deriveCopyWith(entityType, entityFetch);
	}

	/**
	 * Returns the passed index of parent chains with every empty chain replaced by the terminator
	 * {@link #terminateChain(EntityClassifierWithParent)} produces. A chain comes out empty only when the `stopAt`
	 * predicate admitted no ancestor at all, so the index is usually free of them and is then returned untouched
	 * rather than copied.
	 *
	 * @param parentEntityReferences the index of parent chains built by {@link #identifyParents}
	 * @return an index in which no chain is NULL
	 */
	@Nonnull
	private static IntObjectMap<EntityClassifierWithParent> terminateEmptyChains(
		@Nonnull IntObjectHashMap<EntityClassifierWithParent> parentEntityReferences
	) {
		for (IntObjectCursor<EntityClassifierWithParent> parentRef : parentEntityReferences) {
			if (parentRef.value == null) {
				final IntObjectHashMap<EntityClassifierWithParent> terminatedReferences = new IntObjectHashMap<>(
					parentEntityReferences.size());
				for (IntObjectCursor<EntityClassifierWithParent> chain : parentEntityReferences) {
					terminatedReferences.put(chain.key, terminateChain(chain.value));
				}
				return terminatedReferences;
			}
		}
		return parentEntityReferences;
	}

	/**
	 * Translates a resolved parent chain into the value stored in the parent slot of an {@link EntityDecorator}.
	 * A chain that reports nothing above the entity - a genuine root, a `stopAt` cut, or a cut below an
	 * unmaterializable ancestor - becomes {@link ParentChainEnd#INSTANCE} rather than NULL, because NULL is the slot
	 * value that means "nobody resolved the parent" and sends the decorator back to the pointer its delegate carries.
	 * Leaving it NULL here would resurrect one raw ancestor past every cut this class makes.
	 *
	 * @param resolvedChain the resolved chain, or NULL when nothing is reported above the entity
	 * @return the value to store in the parent slot
	 */
	@Nonnull
	private static EntityClassifierWithParent terminateChain(@Nullable EntityClassifierWithParent resolvedChain) {
		return resolvedChain == null ? ParentChainEnd.INSTANCE : resolvedChain;
	}

}
