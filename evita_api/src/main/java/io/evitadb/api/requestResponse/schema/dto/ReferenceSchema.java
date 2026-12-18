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

package io.evitadb.api.requestResponse.schema.dto;

import io.evitadb.annotation.Internal;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.SchemaAlteringException;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSearchMode;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedBucketedPartially;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedFacetedPartially;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedHistogramIndexDefinition;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexType;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceSearchMode;
import io.evitadb.dataType.ClassifierType;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ClassifierUtils;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.NamingConvention;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.Immutable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serial;
import java.math.BigDecimal;
import java.util.*;
import java.util.Map.Entry;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.requestResponse.schema.dto.EntitySchema._internalGenerateNameVariantIndex;
import static io.evitadb.api.requestResponse.schema.dto.EntitySchema.toReferenceAttributeSchema;
import static java.util.Optional.ofNullable;

/**
 * Internal implementation of {@link ReferenceSchemaContract}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 * @see ReferenceSchemaContract
 */
@Immutable
@ThreadSafe
public sealed class ReferenceSchema implements ReferenceSchemaContract permits ReflectedReferenceSchema {
	@Serial private static final long serialVersionUID = 5443565766311111161L;
	/** Search modes declared on this reference, independently of reflected originals. */
	@Getter @Nonnull protected final Map<Scope, ReferenceSearchMode> searchableThroughInScopes;
	/** Ranking weight shared by all scopes, even when no mode is declared. */
	@Getter @Nonnull protected final BigDecimal searchableThroughWeight;
	/**
	 * Reference name distinguishing relations of the same target type.
	 */
	@Getter @Nonnull protected final String name;
	/**
	 * Expected number of relations per entity; influences API shape and validation.
	 */
	@Getter @Nonnull protected final Cardinality cardinality;
	/**
	 * Optional note explaining why the reference is deprecated.
	 */
	@Getter @Nullable protected final String deprecationNotice;
	/**
	 * Human‑readable reference description.
	 */
	@Getter @Nullable protected final String description;
	/**
	 * Per-item override of the conflict resolution granularity applied to this reference. When set to
	 * {@link ConflictResolutionOverride#INHERITED} (the default) the reference follows the conflict
	 * resolution resolved from the enclosing entity schema, catalog schema and engine configuration. See
	 * {@link ReferenceSchemaContract#getConflictResolutionOverride()} for the meaning of the individual values.
	 */
	@Getter @Nonnull protected final ConflictResolutionOverride conflictResolutionOverride;
	/**
	 * Index type configured per scope for this reference.
	 */
	protected final Map<Scope, ReferenceIndexType> indexedInScopes;
	/**
	 * Scopes in which this reference is actually indexed - i.e. the keys of {@link #indexedInScopes} whose value is
	 * something else than {@link ReferenceIndexType#NONE}. Derived from an immutable input, so it is computed once in
	 * the constructor instead of being re-collected into a new set on every {@link #getIndexedInScopes()} call.
	 */
	private final Set<Scope> indexedScopes;
	/**
	 * Indexed components configured per scope for this reference, specifying which parts
	 * of the reference relationship (entity, group entity, or both) are indexed.
	 */
	protected final Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes;
	/**
	 * Scopes where facet statistics are maintained for this reference.
	 */
	@Getter protected final Set<Scope> facetedInScopes;
	/**
	 * Per-scope expressions that narrow which entities participate in faceting.
	 * Only meaningful for scopes where {@link #facetedInScopes} is true.
	 * An empty map means all faceted entities participate.
	 */
	@Getter @Nonnull protected final Map<Scope, Expression> facetedPartiallyInScopes;
	/**
	 * Per-scope named bucketed histogram definitions. The presence of a scope key means the
	 * reference is bucketed in that scope. The inner map keys are histogram index names.
	 */
	protected final Map<Scope, Map<String, HistogramIndexDefinition>> bucketedInScopes;
	/**
	 * Per-scope index allowing O(1) lookup of a {@link HistogramIndexDefinition} by the index
	 * name expressed in any {@link NamingConvention}. The inner map key is the variant string
	 * in some convention; the value is an array of size {@link NamingConvention#values()} where
	 * the definition is placed on the index matching the convention. Scopes with no bucketed
	 * histograms are omitted.
	 */
	@Nonnull private final Map<Scope, Map<String, HistogramIndexDefinition[]>> histogramNameVariantIndexInScopes;
	/**
	 * Per-scope expressions that narrow which entities participate in bucketed histogram
	 * computation. Only meaningful for scopes where the reference is bucketed.
	 * An empty map means all bucketed entities participate.
	 */
	@Getter @Nonnull protected final Map<Scope, Expression> bucketedPartiallyInScopes;
	/**
	 * Variants of the reference name in different naming conventions.
	 */
	@Getter @Nonnull protected final Map<NamingConvention, String> nameVariants;
	/**
	 * Name of the referenced entity type (or external type identifier).
	 */
	@Getter @Nonnull protected final String referencedEntityType;
	/**
	 * Variants of the referenced entity type name when the type is not managed by evitaDB.
	 */
	@Nonnull protected final Map<NamingConvention, String> entityTypeNameVariants;
	/**
	 * True when {@code referencedEntityType} is an entity managed by evitaDB.
	 */
	@Getter protected final boolean referencedEntityTypeManaged;
	/**
	 * Optional name of the referenced group entity type.
	 */
	@Getter @Nullable protected final String referencedGroupType;
	/**
	 * Variants of the referenced group type name when the group type is not managed by evitaDB.
	 */
	@Nonnull protected final Map<NamingConvention, String> groupTypeNameVariants;
	/**
	 * True when {@code referencedGroupType} is an entity managed by evitaDB.
	 */
	@Getter protected final boolean referencedGroupTypeManaged;
	/**
	 * Precomputed definition identifying representative attribute(s) of this reference.
	 */
	@Getter private final RepresentativeAttributeDefinition representativeAttributeDefinition;
	/**
	 * Contains index of all {@link SortableAttributeCompoundSchema} that could be used as sortable attribute compounds
	 * of reference of this type.
	 */
	@Nonnull private final Map<String, SortableAttributeCompoundSchema> sortableAttributeCompounds;
	/**
	 * Index of attribute names that allows to quickly lookup sortable attribute compound schemas by name in specific
	 * naming convention. Key is the name in specific name convention, value is array of size {@link NamingConvention#values()}
	 * where reference to {@link SortableAttributeCompoundSchema} is placed on index of naming convention that matches
	 * the key.
	 */
	private final Map<String, SortableAttributeCompoundSchema[]> sortableAttributeCompoundNameIndex;

	/**
	 * Contains index of all {@link AttributeSchema} that could be used as attributes of entity of this type.
	 */
	@Nonnull private final Map<String, AttributeSchema> attributes;
	/**
	 * Index of attribute names that allows to quickly lookup attribute schemas by attribute name in specific naming
	 * convention. Key is the name in specific name convention, value is array of size {@link NamingConvention#values()}
	 * where reference to {@link AttributeSchema} is placed on index of naming convention that matches the key.
	 */
	@Nonnull private final Map<String, AttributeSchema[]> attributeNameIndex;
	/**
	 * Contains all definitions of the attributes that contain default value.
	 */
	@Getter @Nonnull private final Map<String, AttributeSchema> nonNullableOrDefaultValueAttributes;
	/**
	 * Index contains collections of sortable attribute compounds that reference the attribute with the name equal
	 * to a key of this index.
	 */
	@Nonnull private final Map<String, Collection<SortableAttributeCompoundSchemaContract>> attributeToSortableAttributeCompoundIndex;

	/**
	 * Converts an array of ScopedReferenceIndexType objects into a Map linking Scope to ReferenceIndexType.
	 * If the input array is null, it initializes the map with a default value of Scope.DEFAULT_SCOPE mapped to ReferenceIndexType.NONE.
	 *
	 * @param indexedInScopes An array of ScopedReferenceIndexType to be converted. Can be null.
	 * @return A Map where each Scope is associated with its corresponding ReferenceIndexType.
	 */
	@Nonnull
	public static Map<Scope, ReferenceIndexType> toReferenceIndexEnumMap(@Nullable ScopedReferenceIndexType[] indexedInScopes) {
		final Map<Scope, ReferenceIndexType> theIndexType = new EnumMap<>(Scope.class);
		if (indexedInScopes != null) {
			for (ScopedReferenceIndexType indexedInScope : indexedInScopes) {
				theIndexType.put(indexedInScope.scope(), indexedInScope.indexType());
			}
		}
		return theIndexType;
	}

	/**
	 * Extracts the scopes the reference is actually indexed in - i.e. those mapped to an index type other than
	 * {@link ReferenceIndexType#NONE}. The result backs {@link #getIndexedInScopes()} and is therefore immutable.
	 *
	 * @param indexedInScopes the per-scope index types of the reference
	 * @return an unmodifiable set of the scopes the reference is indexed in
	 */
	@Nonnull
	private static Set<Scope> toIndexedScopeSet(@Nonnull Map<Scope, ReferenceIndexType> indexedInScopes) {
		final EnumSet<Scope> result = EnumSet.noneOf(Scope.class);
		for (final Entry<Scope, ReferenceIndexType> entry : indexedInScopes.entrySet()) {
			if (entry.getValue() != ReferenceIndexType.NONE) {
				result.add(entry.getKey());
			}
		}
		return result.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(result);
	}

	/**
	 * Converts an array of ScopedReferenceIndexedComponents objects into a Map linking Scope to a Set of
	 * ReferenceIndexedComponents. If the input array is null, an empty map is returned.
	 *
	 * @param indexedComponentsInScopes An array of ScopedReferenceIndexedComponents to be converted. Can be null.
	 * @return A Map where each Scope is associated with its corresponding Set of ReferenceIndexedComponents.
	 */
	@Nonnull
	public static Map<Scope, Set<ReferenceIndexedComponents>> toIndexedComponentsEnumMap(
		@Nullable ScopedReferenceIndexedComponents[] indexedComponentsInScopes
	) {
		if (indexedComponentsInScopes == null) {
			return Collections.emptyMap();
		}
		final EnumMap<Scope, Set<ReferenceIndexedComponents>> result = new EnumMap<>(Scope.class);
		for (ScopedReferenceIndexedComponents entry : indexedComponentsInScopes) {
			final EnumSet<ReferenceIndexedComponents> components = EnumSet.noneOf(ReferenceIndexedComponents.class);
			Collections.addAll(components, entry.indexedComponents());
			result.put(entry.scope(), Collections.unmodifiableSet(components));
		}
		return result;
	}

	/**
	 * Creates the default indexed components map from an indexed
	 * scopes map: for every scope that is indexed, the default
	 * component set `{REFERENCED_ENTITY}` is assigned.
	 *
	 * @param indexedScopes the indexed scopes map
	 * @return a map of scope to default indexed components
	 */
	@Nonnull
	public static Map<Scope, Set<ReferenceIndexedComponents>> defaultIndexedComponents(
		@Nonnull Map<Scope, ReferenceIndexType> indexedScopes
	) {
		final EnumMap<Scope, Set<ReferenceIndexedComponents>> result = new EnumMap<>(Scope.class);
		for (Map.Entry<Scope, ReferenceIndexType> entry : indexedScopes.entrySet()) {
			if (entry.getValue() != ReferenceIndexType.NONE) {
				result.put(
					entry.getKey(),
					Collections.unmodifiableSet(EnumSet.of(ReferenceIndexedComponents.REFERENCED_ENTITY))
				);
			}
		}
		return result;
	}

	/**
	 * Fills in the default component set for every indexed scope the given map does not already cover.
	 *
	 * An indexed scope with no components is not a half-configured reference but a **silent** one: the indexed
	 * components are what decide whether reduced indexes are built at all, while
	 * {@link ReferenceIndexType} only governs how much is mirrored into them. Such a scope reports itself indexed,
	 * resolves queries against whatever indexes already existed, and quietly indexes nothing written afterwards.
	 *
	 * An explicit component array is taken verbatim, so a reference already carrying components in one scope and then
	 * indexed in a second would hand the second scope an index type and no components. Defaulting per scope rather
	 * than only when the whole array is absent closes that, and cannot overwrite anything a caller asked for - it only
	 * fills scopes the caller left empty.
	 *
	 * When `previousSchema` is given, the scopes it was already stored with and indexed nothing in are left alone - see
	 * {@link #mayDefaultComponentsInScope}. Defaulting is a completion of what a caller declares, never a repair of what
	 * a catalog stored.
	 *
	 * Returns the same map instance when every indexed scope is already covered (allocation-free happy path).
	 *
	 * @param indexedComponentsInScopes the components map to complete
	 * @param indexedScopes             the index type per scope
	 * @param previousSchema            the reference as it was before the mutation being applied, or `null` when the
	 *                                  reference is being created
	 * @return a completed copy, or the original map when nothing had to be filled in
	 */
	@Internal("change the indexing of a reference through the entity schema builder - this backs SetReferenceSchemaIndexedMutation")
	@Nonnull
	public static Map<Scope, Set<ReferenceIndexedComponents>> withDefaultsForUncoveredScopes(
		@Nonnull Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nonnull Map<Scope, ReferenceIndexType> indexedScopes,
		@Nullable ReferenceSchemaContract previousSchema
	) {
		EnumMap<Scope, Set<ReferenceIndexedComponents>> completed = null;
		for (final Map.Entry<Scope, ReferenceIndexType> entry : indexedScopes.entrySet()) {
			final Scope scope = entry.getKey();
			if (entry.getValue() == ReferenceIndexType.NONE ||
				(previousSchema != null && !mayDefaultComponentsInScope(previousSchema, scope))) {
				continue;
			}
			final Set<ReferenceIndexedComponents> declared = indexedComponentsInScopes.get(scope);
			if (declared != null && !declared.isEmpty()) {
				continue;
			}
			if (completed == null) {
				completed = new EnumMap<>(Scope.class);
				completed.putAll(indexedComponentsInScopes);
			}
			completed.put(
				scope,
				Collections.unmodifiableSet(EnumSet.of(ReferenceIndexedComponents.REFERENCED_ENTITY))
			);
		}
		return completed == null ? indexedComponentsInScopes : completed;
	}

	/**
	 * Tells whether a mutation of `previousSchema` may complete `scope` with the default component set when it leaves
	 * the scope without components.
	 *
	 * It may not when `previousSchema` is already indexed in the scope with no component at all. Such a scope never
	 * indexed anything - it is the shape catalogs stored before the default was filled in still carry - so completing
	 * it would make it claim {@link ReferenceIndexedComponents#REFERENCED_ENTITY} over indexes that were never built,
	 * and a change to some other scope of the reference would quietly silence both the schema rule in `validate()` and
	 * the query guard that exist to refuse it. The scope keeps what it stored until the component is asked for
	 * explicitly; every other scope - newly indexed, or indexed with components the mutation dropped - is eligible.
	 *
	 * @param previousSchema the reference as it was before the mutation
	 * @param scope          the scope the mutation leaves without components
	 * @return `true` when the default component set may be filled into the scope
	 */
	static boolean mayDefaultComponentsInScope(
		@Nonnull ReferenceSchemaContract previousSchema,
		@Nonnull Scope scope
	) {
		if (previousSchema instanceof ReflectedReferenceSchemaContract reflected && !reflected.isReflectedReferenceAvailable()) {
			// a reflected reference that was never bound resolves neither inherited scopes nor inherited components
			// (asking throws) - and it cannot have indexed anything yet, so there is no stored shape to preserve
			return true;
		}
		return !previousSchema.isIndexedInScope(scope) || !previousSchema.getIndexedComponents(scope).isEmpty();
	}

	/**
	 * Resolves the indexed components map from an optional
	 * array of scoped indexed components. When the array
	 * is non-null, it is converted; otherwise, the default
	 * components (based on indexed scopes) are used.
	 *
	 * @param indexedComponentsInScopes explicit components,
	 *        or null to use defaults
	 * @param indexedScopesMap the indexed scopes map used
	 *        for default resolution
	 * @return resolved indexed components map
	 */
	@Nonnull
	public static Map<Scope, Set<ReferenceIndexedComponents>> resolveIndexedComponents(
		@Nullable ScopedReferenceIndexedComponents[] indexedComponentsInScopes,
		@Nonnull Map<Scope, ReferenceIndexType> indexedScopesMap
	) {
		return indexedComponentsInScopes != null
			? withDefaultsForUncoveredScopes(
				toIndexedComponentsEnumMap(indexedComponentsInScopes), indexedScopesMap, null
			)
			: defaultIndexedComponents(indexedScopesMap);
	}

	/**
	 * Removes entries from the indexed components map for any scope where the index type is
	 * {@link ReferenceIndexType#NONE}. Components are meaningless for non-indexed scopes and their
	 * presence would violate the schema invariant.
	 *
	 * Returns the same map instance when no filtering is needed (allocation-free happy path).
	 *
	 * @param indexedComponentsInScopes the components map to filter
	 * @param indexedScopes the index type per scope
	 * @return a filtered copy, or the original map if nothing was removed
	 */
	@Nonnull
	public static Map<Scope, Set<ReferenceIndexedComponents>> filterComponentsForNoneScopes(
		@Nonnull Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nonnull Map<Scope, ReferenceIndexType> indexedScopes
	) {
		boolean modified = false;
		final EnumMap<Scope, Set<ReferenceIndexedComponents>> result = new EnumMap<>(indexedComponentsInScopes);
		for (Scope scope : Scope.values()) {
			if (indexedScopes.getOrDefault(scope, ReferenceIndexType.NONE) == ReferenceIndexType.NONE) {
				if (result.remove(scope) != null) {
					modified = true;
				}
			}
		}
		return modified ? result : indexedComponentsInScopes;
	}

	/**
	 * Filters a scoped-components array, removing entries whose scope has index type
	 * {@link ReferenceIndexType#NONE} in the given index type map.
	 *
	 * Returns null if the input is null. Returns the same array instance when no filtering
	 * is needed (allocation-free happy path).
	 *
	 * @param components the scoped components array, may be null
	 * @param indexedScopes the index type per scope
	 * @return filtered array, or null if input was null
	 */
	@Nullable
	public static ScopedReferenceIndexedComponents[] filterComponentsArrayForNoneScopes(
		@Nullable ScopedReferenceIndexedComponents[] components,
		@Nonnull Map<Scope, ReferenceIndexType> indexedScopes
	) {
		if (components == null) {
			return null;
		}
		int kept = 0;
		for (ScopedReferenceIndexedComponents scopedComponent : components) {
			if (indexedScopes.getOrDefault(scopedComponent.scope(), ReferenceIndexType.NONE) != ReferenceIndexType.NONE) {
				kept++;
			}
		}
		if (kept == components.length) {
			return components;
		}
		final ScopedReferenceIndexedComponents[] filtered = new ScopedReferenceIndexedComponents[kept];
		int i = 0;
		for (ScopedReferenceIndexedComponents scopedComponent : components) {
			if (indexedScopes.getOrDefault(scopedComponent.scope(), ReferenceIndexType.NONE) != ReferenceIndexType.NONE) {
				filtered[i++] = scopedComponent;
			}
		}
		return filtered;
	}

	/**
	 * Converts an array of {@link ScopedFacetedPartially} objects into a map linking
	 * {@link Scope} to {@link Expression}. Entries with a null expression are skipped.
	 * If the input array is null or empty, an empty map is returned.
	 *
	 * @param scopedFacetedPartially an array of scoped faceted-partially entries, may be null
	 * @return a map where each scope is associated with its corresponding expression
	 */
	@Nonnull
	public static Map<Scope, Expression> toFacetedPartiallyMap(
		@Nullable ScopedFacetedPartially[] scopedFacetedPartially
	) {
		if (scopedFacetedPartially == null || scopedFacetedPartially.length == 0) {
			return Collections.emptyMap();
		}
		final EnumMap<Scope, Expression> result = new EnumMap<>(Scope.class);
		for (ScopedFacetedPartially entry : scopedFacetedPartially) {
			if (entry.expression() != null) {
				result.put(entry.scope(), entry.expression());
			}
		}
		return result.isEmpty() ? Collections.emptyMap() : result;
	}

	/**
	 * Builds a per-scope index for looking up {@link HistogramIndexDefinition} by any name
	 * variant. Within each scope, the inner map is produced by
	 * {@link EntitySchema#_internalGenerateNameVariantIndex(Collection, Function)} against the
	 * scope's histogram definitions, so the key is a variant string in some naming convention
	 * and the value is an array sized {@link NamingConvention#values()} with the definition
	 * placed at the matching convention ordinal.
	 *
	 * @param bucketedInScopes the authoritative per-scope histogram-name → definition map
	 * @return the per-scope variant lookup index, empty when no scope has histograms
	 */
	@Nonnull
	private static Map<Scope, Map<String, HistogramIndexDefinition[]>> toHistogramNameVariantIndexInScopes(
		@Nonnull Map<Scope, Map<String, HistogramIndexDefinition>> bucketedInScopes
	) {
		if (bucketedInScopes.isEmpty()) {
			return Collections.emptyMap();
		}
		final EnumMap<Scope, Map<String, HistogramIndexDefinition[]>> result = new EnumMap<>(Scope.class);
		for (final Entry<Scope, Map<String, HistogramIndexDefinition>> entry : bucketedInScopes.entrySet()) {
			result.put(
				entry.getKey(),
				_internalGenerateNameVariantIndex(
					entry.getValue().values(), HistogramIndexDefinition::getNameVariants
				)
			);
		}
		return Collections.unmodifiableMap(result);
	}

	/**
	 * Wraps a nested scope-to-name-to-definition map in unmodifiable views for both
	 * the outer and all inner maps. Returns {@link Collections#emptyMap()} when the
	 * input is empty.
	 *
	 * @param map the mutable nested map
	 * @return an unmodifiable copy of the nested map
	 */
	@Nonnull
	private static Map<Scope, Map<String, HistogramIndexDefinition>> toUnmodifiableNestedMap(
		@Nonnull Map<Scope, Map<String, HistogramIndexDefinition>> map
	) {
		if (map.isEmpty()) {
			return Collections.emptyMap();
		}
		final EnumMap<Scope, Map<String, HistogramIndexDefinition>> result = new EnumMap<>(Scope.class);
		for (final Entry<Scope, Map<String, HistogramIndexDefinition>> entry : map.entrySet()) {
			if (!entry.getValue().isEmpty()) {
				result.put(entry.getKey(), Collections.unmodifiableMap(entry.getValue()));
			}
		}
		return Collections.unmodifiableMap(result);
	}

	/**
	 * Validates that the entity type and optional group type
	 * conform to the required classifier format.
	 *
	 * @param entityType the entity type to validate
	 * @param groupType the optional group type to validate
	 */
	private static void validateEntityTypeClassifiers(
		@Nonnull String entityType,
		@Nullable String groupType
	) {
		ClassifierUtils.validateClassifierFormat(ClassifierType.ENTITY, entityType);
		if (groupType != null) {
			ClassifierUtils.validateClassifierFormat(ClassifierType.ENTITY, groupType);
		}
	}

	/**
	 * Converts an array of {@link ScopedHistogramIndexDefinition} objects into a nested map
	 * linking {@link Scope} to a map of histogram names to {@link HistogramIndexDefinition}.
	 * Names must be unique within a (reference, scope) pair; multiple entries sharing the same
	 * scope but with different names produce multiple entries in the inner map. If the input
	 * array is null or empty, an empty map is returned.
	 *
	 * @param scopedBucketedHistograms an array of scoped bucketed histogram entries, may be null
	 * @return a nested map: scope to (histogram name to definition)
	 * @throws InvalidSchemaMutationException if the same `nameOfTheIndex` is declared more than
	 *                                        once within the same scope
	 */
	@Nonnull
	public static Map<Scope, Map<String, HistogramIndexDefinition>> toBucketedHistogramMap(
		@Nullable ScopedHistogramIndexDefinition[] scopedBucketedHistograms
	) {
		if (scopedBucketedHistograms == null || scopedBucketedHistograms.length == 0) {
			return Collections.emptyMap();
		}
		final EnumMap<Scope, Map<String, HistogramIndexDefinition>> result = new EnumMap<>(Scope.class);
		for (final ScopedHistogramIndexDefinition entry : scopedBucketedHistograms) {
			final HistogramIndexDefinition previous = result
				.computeIfAbsent(entry.scope(), k -> new LinkedHashMap<>())
				.put(
					entry.nameOfTheIndex(),
					HistogramIndexDefinition.of(
						entry.nameOfTheIndex(),
						entry.valueExpression(),
						entry.assignedWhen()
					)
				);
			if (previous != null) {
				throw new InvalidSchemaMutationException(
					"Histogram index name '" + entry.nameOfTheIndex() +
						"' is declared more than once in scope " + entry.scope() +
						" — names must be unique within a (reference, scope)."
				);
			}
		}
		return result;
	}

	/**
	 * Converts an array of {@link ScopedBucketedPartially} objects into a map linking
	 * {@link Scope} to {@link Expression}. Entries with a null expression are skipped.
	 * If the input array is null or empty, an empty map is returned.
	 *
	 * @param scopedBucketedPartially an array of scoped bucketed-partially entries, may be null
	 * @return a map where each scope is associated with its corresponding expression
	 */
	@Nonnull
	public static Map<Scope, Expression> toBucketedPartiallyMap(
		@Nullable ScopedBucketedPartially[] scopedBucketedPartially
	) {
		if (scopedBucketedPartially == null || scopedBucketedPartially.length == 0) {
			return Collections.emptyMap();
		}
		final EnumMap<Scope, Expression> result = new EnumMap<>(Scope.class);
		for (ScopedBucketedPartially entry : scopedBucketedPartially) {
			if (entry.expression() != null) {
				result.put(entry.scope(), entry.expression());
			}
		}
		return result.isEmpty() ? Collections.emptyMap() : result;
	}

	/**
	 * Creates an internal reference schema with explicit text composition metadata.
	 *
	 * @param name reference name
	 * @param entityType referenced entity type
	 * @param referencedEntityTypeManaged whether the referenced type is managed by evitaDB
	 * @param cardinality reference cardinality
	 * @param groupType referenced group type, or null without a group
	 * @param referencedGroupTypeManaged whether the group type is managed
	 * @param indexedInScopes per-scope index configuration, or null for none
	 * @param facetedInScopes faceted scopes, or null for none
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 * @return newly created reference schema
	 */
	@Nonnull
	public static ReferenceSchema _internalBuild(
		@Nonnull String name,
		@Nonnull String entityType,
		boolean referencedEntityTypeManaged,
		@Nonnull Cardinality cardinality,
		@Nullable String groupType,
		boolean referencedGroupTypeManaged,
		@Nullable ScopedReferenceIndexType[] indexedInScopes,
		@Nullable Scope[] facetedInScopes,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		return _internalBuild(
			name, NamingConvention.generate(name),
			null, null,
			entityType,
			referencedEntityTypeManaged
				? Collections.emptyMap()
				: NamingConvention.generate(entityType),
			referencedEntityTypeManaged,
			cardinality,
			groupType,
			groupType != null && !groupType.isBlank() && !referencedGroupTypeManaged
				? NamingConvention.generate(groupType)
				: Collections.emptyMap(),
			referencedGroupTypeManaged,
			indexedInScopes != null ? indexedInScopes : ScopedReferenceIndexType.EMPTY,
			null,
			facetedInScopes != null ? facetedInScopes : Scope.NO_SCOPE,
			null,
			null, null,
			Collections.emptyMap(), Collections.emptyMap(),
			ConflictResolutionOverride.INHERITED,
			searchableThroughInScopes, searchableThroughWeight
		);
	}

	/**
	 * This method is for internal purposes only. It could be used for reconstruction of ReferenceSchema from
	 * different package than current, but still internal code of the Evita ecosystems.
	 *
	 * Do not use this method from in the client code!
	 *
	 * @param name reference name
	 * @param nameVariants reference name variants
	 * @param description description, or null when absent
	 * @param deprecationNotice deprecation notice, or null when absent
	 * @param cardinality reference cardinality
	 * @param referencedEntityType referenced entity type
	 * @param entityTypeNameVariants unmanaged referenced type name variants
	 * @param referencedEntityTypeManaged whether the referenced type is managed by evitaDB
	 * @param referencedGroupType referenced group type, or null
	 * @param groupTypeNameVariants unmanaged group type name variants
	 * @param referencedGroupTypeManaged whether the group type is managed
	 * @param indexedInScopes per-scope index configuration
	 * @param indexedComponentsInScopes per-scope indexed components
	 * @param facetedInScopes faceted scopes
	 * @param facetedPartiallyInScopes per-scope facet predicates
	 * @param bucketedInScopes per-scope histogram definitions
	 * @param bucketedPartiallyInScopes per-scope histogram predicates
	 * @param attributes declared attributes
	 * @param sortableAttributeCompounds declared sortable attribute compounds
	 * @param conflictResolutionOverride conflict resolution override
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 * @return reconstructed reference schema
	 */
	@Nonnull
	public static ReferenceSchema _internalBuild(
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable String deprecationNotice,
		@Nullable Cardinality cardinality,
		@Nonnull String referencedEntityType,
		@Nonnull Map<NamingConvention, String> entityTypeNameVariants,
		boolean referencedEntityTypeManaged,
		@Nullable String referencedGroupType,
		@Nonnull Map<NamingConvention, String> groupTypeNameVariants,
		boolean referencedGroupTypeManaged,
		@Nonnull Map<Scope, ReferenceIndexType> indexedInScopes,
		@Nonnull Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nonnull Set<Scope> facetedInScopes,
		@Nonnull Map<Scope, Expression> facetedPartiallyInScopes,
		@Nonnull Map<Scope, Map<String, HistogramIndexDefinition>> bucketedInScopes,
		@Nonnull Map<Scope, Expression> bucketedPartiallyInScopes,
		@Nonnull Map<String, AttributeSchemaContract> attributes,
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> sortableAttributeCompounds,
		@Nonnull ConflictResolutionOverride conflictResolutionOverride,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		return new ReferenceSchema(
			name, nameVariants,
			description, deprecationNotice, cardinality,
			referencedEntityType,
			entityTypeNameVariants,
			referencedEntityTypeManaged,
			referencedGroupType,
			ofNullable(groupTypeNameVariants).orElse(Collections.emptyMap()),
			referencedGroupTypeManaged,
			indexedInScopes,
			indexedComponentsInScopes,
			facetedInScopes,
			facetedPartiallyInScopes,
			bucketedInScopes,
			bucketedPartiallyInScopes,
			attributes,
			sortableAttributeCompounds,
			conflictResolutionOverride,
			searchableThroughInScopes, searchableThroughWeight
		);
	}

	/**
	 * This method is for internal purposes only. It could be used for reconstruction of ReferenceSchema from
	 * different package than current, but still internal code of the Evita ecosystems.
	 *
	 * Do not use this method from in the client code!
	 *
	 * @param name reference name
	 * @param nameVariants reference name variants
	 * @param description description, or null when absent
	 * @param deprecationNotice deprecation notice, or null when absent
	 * @param entityType referenced entity type
	 * @param entityTypeNameVariants unmanaged referenced type name variants
	 * @param referencedEntityTypeManaged whether the referenced type is managed by evitaDB
	 * @param cardinality reference cardinality
	 * @param groupType referenced group type, or null without a group
	 * @param groupTypeNameVariants unmanaged group type name variants
	 * @param referencedGroupTypeManaged whether the group type is managed
	 * @param indexedInScopes per-scope index configuration
	 * @param indexedComponentsInScopes per-scope indexed components
	 * @param facetedInScopes faceted scopes
	 * @param facetedPartiallyInScopes per-scope facet predicates
	 * @param bucketedInScopes per-scope histogram definitions
	 * @param bucketedPartiallyInScopes per-scope histogram predicates
	 * @param attributes declared attributes
	 * @param sortableAttributeCompounds declared sortable attribute compounds
	 * @param conflictResolutionOverride conflict resolution override
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 * @return reconstructed reference schema
	 */
	@Nonnull
	public static ReferenceSchema _internalBuild(
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable String deprecationNotice,
		@Nonnull String entityType,
		@Nonnull Map<NamingConvention, String> entityTypeNameVariants,
		boolean referencedEntityTypeManaged,
		@Nonnull Cardinality cardinality,
		@Nullable String groupType,
		@Nullable Map<NamingConvention, String> groupTypeNameVariants,
		boolean referencedGroupTypeManaged,
		@Nonnull ScopedReferenceIndexType[] indexedInScopes,
		@Nullable ScopedReferenceIndexedComponents[] indexedComponentsInScopes,
		@Nonnull Scope[] facetedInScopes,
		@Nullable ScopedFacetedPartially[] facetedPartiallyInScopes,
		@Nullable ScopedHistogramIndexDefinition[] bucketedInScopes,
		@Nullable ScopedBucketedPartially[] bucketedPartiallyInScopes,
		@Nonnull Map<String, AttributeSchemaContract> attributes,
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> sortableAttributeCompounds,
		@Nonnull ConflictResolutionOverride conflictResolutionOverride,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		validateEntityTypeClassifiers(entityType, groupType);

		final Map<Scope, ReferenceIndexType> indexedScopesMap = toReferenceIndexEnumMap(indexedInScopes);
		final Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsMap = resolveIndexedComponents(
			indexedComponentsInScopes, indexedScopesMap
		);
		final EnumSet<Scope> facetedScopes = ArrayUtils.toEnumSet(Scope.class, facetedInScopes);
		final Map<Scope, Expression> facetedPartiallyMap = toFacetedPartiallyMap(facetedPartiallyInScopes);
		final Map<Scope, Map<String, HistogramIndexDefinition>> bucketedMap = toBucketedHistogramMap(bucketedInScopes);
		final Map<Scope, Expression> bucketedPartiallyMap = toBucketedPartiallyMap(bucketedPartiallyInScopes);
		validateScopeSettings(facetedScopes, bucketedMap, indexedScopesMap, indexedComponentsMap);

		return new ReferenceSchema(
			name, nameVariants,
			description, deprecationNotice, cardinality,
			entityType,
			entityTypeNameVariants,
			referencedEntityTypeManaged,
			groupType,
			ofNullable(groupTypeNameVariants).orElse(Collections.emptyMap()),
			referencedGroupTypeManaged,
			indexedScopesMap,
			indexedComponentsMap,
			facetedScopes,
			facetedPartiallyMap,
			bucketedMap,
			bucketedPartiallyMap,
			attributes,
			sortableAttributeCompounds,
			conflictResolutionOverride,
			searchableThroughInScopes, searchableThroughWeight
		);
	}

	/**
	 * This method is for internal purposes only. It could be used for reconstruction of ReferenceSchema from
	 * different package than current, but still internal code of the Evita ecosystems.
	 *
	 * Do not use this method from in the client code!
	 *
	 * @param referenceSchema schema whose settings should be retained
	 * @param elevatedCardinality new cardinality
	 * @return schema retaining all other settings
	 */
	public static ReferenceSchemaContract _internalBuild(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Cardinality elevatedCardinality
	) {
		return new ReferenceSchema(
			referenceSchema.getName(),
			referenceSchema.getNameVariants(),
			referenceSchema.getDescription(),
			referenceSchema.getDeprecationNotice(),
			elevatedCardinality,
			referenceSchema.getReferencedEntityType(),
			referenceSchema.isReferencedEntityTypeManaged() ?
				Map.of() :
				referenceSchema.getEntityTypeNameVariants(s -> { throw new UnsupportedOperationException("Should not be called!"); } ),
			referenceSchema.isReferencedEntityTypeManaged(),
			referenceSchema.getReferencedGroupType(),
			referenceSchema.isReferencedGroupTypeManaged() ?
				Map.of() :
				referenceSchema.getGroupTypeNameVariants(s -> { throw new UnsupportedOperationException("Should not be called!"); }),
			referenceSchema.isReferencedGroupTypeManaged(),
			referenceSchema.getReferenceIndexTypeInScopes(),
			referenceSchema.getIndexedComponentsInScopes(),
			referenceSchema.getFacetedInScopes(),
			referenceSchema.getFacetedPartiallyInScopes(),
			referenceSchema.getAllHistogramIndexDefinitions(),
			referenceSchema.getBucketedPartiallyInScopes(),
			referenceSchema.getAttributes(),
			referenceSchema.getSortableAttributeCompounds(),
			referenceSchema.getConflictResolutionOverride(),
			referenceSchema.getSearchableThroughInScopes(), referenceSchema.getSearchableThroughWeight()
		);
	}

	/**
	 * Validates the consistency between faceted scopes, indexed scopes and indexed components.
	 * Ensures that:
	 *
	 * - any scope marked as faceted is also marked as indexed
	 * - no indexed components exist for scopes where the index type is {@link ReferenceIndexType#NONE}
	 *
	 * This overload does **not** validate the {@link ReferenceIndexedComponents#REFERENCED_GROUP_ENTITY} /
	 * group-type consistency — use the 4-parameter variant when the referenced group type is known.
	 *
	 * @param facetedScopes the set of scopes where faceting is enabled
	 * @param indexedScopes the set of scopes where indexing is enabled
	 * @param indexedComponentsInScopes the indexed components per scope, or null when inherited
	 *                                 (component validation is skipped when null)
	 */
	static void validateScopeSettings(
		@Nonnull Set<Scope> facetedScopes,
		@Nonnull Map<Scope, ReferenceIndexType> indexedScopes,
		@Nullable Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes
	) {
		validateScopeSettings(facetedScopes, Collections.emptyMap(), indexedScopes, indexedComponentsInScopes);
	}

	/**
	 * Validates the consistency between faceted scopes, bucketed scopes, indexed scopes and indexed
	 * components. Ensures that:
	 *
	 * - any scope marked as faceted is also marked as indexed
	 * - any scope marked as bucketed is also marked as indexed
	 * - no indexed components exist for scopes where the index type is {@link ReferenceIndexType#NONE}
	 *
	 * @param facetedScopes the set of scopes where faceting is enabled
	 * @param bucketedScopes the map of scopes where bucketed histogram indexing is enabled
	 * @param indexedScopes the set of scopes where indexing is enabled
	 * @param indexedComponentsInScopes the indexed components per scope, or null when inherited
	 *                                 (component validation is skipped when null)
	 */
	static void validateScopeSettings(
		@Nonnull Set<Scope> facetedScopes,
		@Nonnull Map<Scope, Map<String, HistogramIndexDefinition>> bucketedScopes,
		@Nonnull Map<Scope, ReferenceIndexType> indexedScopes,
		@Nullable Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes
	) {
		final Scope[] scopes = Scope.values();
		for (Scope scope : scopes) {
			final boolean isNone = indexedScopes.getOrDefault(scope, ReferenceIndexType.NONE) == ReferenceIndexType.NONE;
			if (facetedScopes.contains(scope)) {
				Assert.isTrue(
					!isNone,
					() -> new InvalidSchemaMutationException(
						"When reference is marked as faceted in scope `" + scope +
							"`, it needs also to be indexed for the same scope."
					)
				);
			}
			if (bucketedScopes.containsKey(scope)) {
				Assert.isTrue(
					!isNone,
					() -> new InvalidSchemaMutationException(
						"When reference is marked as bucketed in scope `" + scope +
							"`, it needs also to be indexed for the same scope."
					)
				);
			}
			if (indexedComponentsInScopes != null && isNone && indexedComponentsInScopes.containsKey(scope)) {
				throw new InvalidSchemaMutationException(
					"Indexed components must not be defined for scope `" + scope +
						"` when the reference index type is NONE."
				);
			}
		}
	}

	/**
	 * Validates the consistency between faceted scopes, indexed scopes and indexed components.
	 * Ensures that:
	 *
	 * - any scope marked as faceted is also marked as indexed
	 * - no indexed components exist for scopes where the index type is {@link ReferenceIndexType#NONE}
	 * - {@link ReferenceIndexedComponents#REFERENCED_GROUP_ENTITY} is only used when a group type is defined
	 *
	 * This overload does **not** validate bucketed scopes — use the 4-parameter variant that accepts
	 * a `bucketedScopes` map when bucketed validation is needed.
	 *
	 * @param facetedScopes the set of scopes where faceting is enabled
	 * @param indexedScopes the set of scopes where indexing is enabled
	 * @param indexedComponentsInScopes the indexed components per scope, or null when inherited
	 *                                 (component validation is skipped when null)
	 * @param referencedGroupType the group entity type, or null if the reference has no group;
	 *                            when null the group entity component validation is skipped
	 */
	static void validateScopeSettings(
		@Nonnull Set<Scope> facetedScopes,
		@Nonnull Map<Scope, ReferenceIndexType> indexedScopes,
		@Nullable Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nullable String referencedGroupType
	) {
		final Scope[] scopes = Scope.values();
		for (Scope scope : scopes) {
			final boolean isNone = indexedScopes.getOrDefault(scope, ReferenceIndexType.NONE) == ReferenceIndexType.NONE;
			if (facetedScopes.contains(scope)) {
				Assert.isTrue(
					!isNone,
					() -> new InvalidSchemaMutationException(
						"When reference is marked as faceted in scope `" + scope +
							"`, it needs also to be indexed for the same scope."
					)
				);
			}
			if (indexedComponentsInScopes != null) {
				if (isNone && indexedComponentsInScopes.containsKey(scope)) {
					throw new InvalidSchemaMutationException(
						"Indexed components must not be defined for scope `" + scope +
							"` when the reference index type is NONE."
					);
				}
				final Set<ReferenceIndexedComponents> components = indexedComponentsInScopes.get(scope);
				if (referencedGroupType == null
					&& components != null
					&& components.contains(ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)) {
					throw new InvalidSchemaMutationException(
						"Indexed component `REFERENCED_GROUP_ENTITY` in scope `" + scope +
							"` requires a non-null referenced group type on the reference schema."
					);
				}
			}
		}
	}

	/**
	 * Reports every scope in which the reference is indexed without
	 * {@link ReferenceIndexedComponents#REFERENCED_ENTITY} among its indexed components.
	 *
	 * The entity component builds the reduced entity indexes, and every query over a reference reads that index
	 * family and nothing else - `referenceHaving`, `hierarchyWithin`, `hierarchyOfReference`, `referenceContent` with
	 * a filter, `referenceProperty` ordering and `histogramHaving`. A scope indexed for
	 * {@link ReferenceIndexedComponents#REFERENCED_GROUP_ENTITY} alone, or with no component at all, reports itself
	 * indexed while every one of those queries answers it with nothing. Answering them from the group family instead
	 * is not possible: rows without a group are indexed nowhere in it, and one group partition fuses the rows of an
	 * owner, so row-local conditions cannot be told apart there.
	 *
	 * **Call this from `validate()` only, never from construction.** Construction-time validation also runs when a
	 * stored catalog is loaded - on WAL replay of a `CreateReferenceSchemaMutation` and on rebinding a reflected
	 * reference to the reference it reflects - and catalogs written before this rule existed store the refused
	 * shapes. They must keep loading; the query engine refuses the queries it cannot answer over them instead.
	 *
	 * The effective (inheritance-resolved) getters are used, so a reflected reference must be bound to the reference
	 * it reflects before it is passed here.
	 *
	 * @param referenceSchema the reference to check, with its indexed scopes and components resolved
	 * @param entityType      name of the entity type owning the reference, quoted in the messages
	 * @return one error message per offending scope, in {@link Scope} declaration order; empty when the reference is
	 *         valid
	 */
	@Nonnull
	static Stream<String> validateEntityComponentIndexed(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String entityType
	) {
		Stream<String> errors = Stream.empty();
		for (Scope scope : Scope.values()) {
			if (!referenceSchema.isIndexedInScope(scope)) {
				continue;
			}
			final Set<ReferenceIndexedComponents> components = referenceSchema.getIndexedComponents(scope);
			if (!components.contains(ReferenceIndexedComponents.REFERENCED_ENTITY)) {
				final String fix = referenceSchema instanceof ReflectedReferenceSchemaContract reflected &&
					reflected.isIndexedComponentsInherited() ?
					"The components are inherited from reference `" + reflected.getReflectedReferenceName() +
						"` of entity `" + reflected.getReferencedEntityType() + "`, which carries no " +
						"`REFERENCED_ENTITY` in scope `" + scope + "` - declare the indexed components of reference `" +
						referenceSchema.getName() + "` explicitly, with `REFERENCED_ENTITY` in scope `" + scope +
						"`, or index reference `" + reflected.getReflectedReferenceName() + "` in that scope with it." :
					"Add `REFERENCED_ENTITY` to `indexedComponentsInScopes` of reference `" +
						referenceSchema.getName() + "` in scope `" + scope + "`.";
				errors = Stream.concat(
					errors,
					Stream.of(
						"Reference `" + referenceSchema.getName() + "` of entity `" + entityType +
							"` is indexed in scope `" + scope + "` with indexed components " + components +
							", which lack `REFERENCED_ENTITY`. Every scope a reference is indexed in must contain " +
							"`REFERENCED_ENTITY` - it builds the reduced entity indexes every query over the " +
							"reference reads, so without it those queries could never match anything. " + fix +
							" On a collection that already holds data the change does not index the entities " +
							"already stored - they are indexed only as they are written - so data written before it " +
							"stays invisible to queries over the reference until it is written again."
					)
				);
			}
		}
		return errors;
	}

	/**
	 * Reconstructs an immutable reference schema with its declared text composition metadata.
	 *
	 * @param name reference name
	 * @param nameVariants reference name variants
	 * @param description description, or null when absent
	 * @param deprecationNotice deprecation notice, or null when absent
	 * @param cardinality reference cardinality
	 * @param referencedEntityType referenced entity type
	 * @param entityTypeNameVariants unmanaged referenced type name variants
	 * @param referencedEntityTypeManaged whether the referenced type is managed by evitaDB
	 * @param referencedGroupType referenced group type, or null
	 * @param groupTypeNameVariants unmanaged group type name variants
	 * @param referencedGroupTypeManaged whether the group type is managed
	 * @param indexedInScopes per-scope index configuration
	 * @param indexedComponentsInScopes per-scope indexed components
	 * @param facetedInScopes faceted scopes
	 * @param facetedPartiallyInScopes per-scope facet predicates
	 * @param bucketedInScopes per-scope histogram definitions
	 * @param bucketedPartiallyInScopes per-scope histogram predicates
	 * @param attributes declared attributes
	 * @param sortableAttributeCompounds declared sortable attribute compounds
	 * @param conflictResolutionOverride conflict resolution override
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 */
	protected ReferenceSchema(
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable String deprecationNotice,
		@Nullable Cardinality cardinality,
		@Nonnull String referencedEntityType,
		@Nonnull Map<NamingConvention, String> entityTypeNameVariants,
		boolean referencedEntityTypeManaged,
		@Nullable String referencedGroupType,
		@Nonnull Map<NamingConvention, String> groupTypeNameVariants,
		boolean referencedGroupTypeManaged,
		@Nonnull Map<Scope, ReferenceIndexType> indexedInScopes,
		@Nonnull Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nonnull Set<Scope> facetedInScopes,
		@Nonnull Map<Scope, Expression> facetedPartiallyInScopes,
		@Nonnull Map<Scope, Map<String, HistogramIndexDefinition>> bucketedInScopes,
		@Nonnull Map<Scope, Expression> bucketedPartiallyInScopes,
		@Nonnull Map<String, AttributeSchemaContract> attributes,
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> sortableAttributeCompounds,
		@Nonnull ConflictResolutionOverride conflictResolutionOverride,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		ClassifierUtils.validateClassifierFormat(ClassifierType.ENTITY, referencedEntityType);
		this.name = name;
		this.nameVariants = Collections.unmodifiableMap(nameVariants);
		this.description = description;
		this.deprecationNotice = deprecationNotice;
		this.conflictResolutionOverride = conflictResolutionOverride;
		this.searchableThroughInScopes = searchableThroughInScopes == null
			? Collections.emptyMap()
			: CollectionUtils.toUnmodifiableMap(searchableThroughInScopes);
		this.searchableThroughWeight = AttributeSchemaContract.normalizeSearchWeight(
			searchableThroughWeight, "Reference `" + name + "`"
		);
		this.cardinality = cardinality == null ? Cardinality.ZERO_OR_MORE : cardinality;
		this.referencedEntityType = referencedEntityType;
		this.entityTypeNameVariants = Collections.unmodifiableMap(entityTypeNameVariants);
		this.referencedEntityTypeManaged = referencedEntityTypeManaged;
		this.referencedGroupType = referencedGroupType;
		this.groupTypeNameVariants = Collections.unmodifiableMap(groupTypeNameVariants);
		this.referencedGroupTypeManaged = referencedGroupTypeManaged;
		this.indexedInScopes = CollectionUtils.toUnmodifiableMap(indexedInScopes);
		this.indexedScopes = toIndexedScopeSet(this.indexedInScopes);
		this.indexedComponentsInScopes = CollectionUtils.toUnmodifiableMap(indexedComponentsInScopes);
		this.facetedInScopes = CollectionUtils.toUnmodifiableSet(facetedInScopes);
		this.facetedPartiallyInScopes = CollectionUtils.toUnmodifiableMap(facetedPartiallyInScopes);
		this.bucketedInScopes = toUnmodifiableNestedMap(bucketedInScopes);
		this.histogramNameVariantIndexInScopes = toHistogramNameVariantIndexInScopes(this.bucketedInScopes);
		this.bucketedPartiallyInScopes = CollectionUtils.toUnmodifiableMap(bucketedPartiallyInScopes);
		this.attributes = Collections.unmodifiableMap(
			attributes.entrySet()
				.stream()
				.collect(
					Collectors.toMap(
						Entry::getKey,
						it -> toReferenceAttributeSchema(it.getValue())
					)
				)
		);
		this.representativeAttributeDefinition = this.cardinality.allowsDuplicates() ?
			new RepresentativeAttributeDefinition(this.attributes) :
			new RepresentativeAttributeDefinition(Collections.emptyMap());
		this.attributeNameIndex = _internalGenerateNameVariantIndex(
			this.attributes.values(), AttributeSchemaContract::getNameVariants
		);
		this.nonNullableOrDefaultValueAttributes = this.attributes
			.values()
			.stream()
			.filter(it -> !it.isNullable() || it.getDefaultValue() != null)
			.collect(
				Collectors.toMap(
					AttributeSchema::getName,
					Function.identity()
				)
			);
		this.sortableAttributeCompounds = Collections.unmodifiableMap(
			sortableAttributeCompounds.entrySet()
				.stream()
				.collect(
					Collectors.toMap(
						Entry::getKey,
						it -> toSortableAttributeCompoundSchema(it.getValue())
					)
				)
		);
		this.sortableAttributeCompoundNameIndex = _internalGenerateNameVariantIndex(
			this.sortableAttributeCompounds.values(), SortableAttributeCompoundSchemaContract::getNameVariants
		);
		this.attributeToSortableAttributeCompoundIndex = this.sortableAttributeCompounds
			.values()
			.stream()
			.flatMap(it -> it.getAttributeElements().stream().map(attribute -> new AttributeToCompound(attribute, it)))
			.collect(
				Collectors.groupingBy(
					rec -> rec.attribute().attributeName(),
					Collectors.mapping(
						AttributeToCompound::compoundSchema,
						Collectors.toCollection(ArrayList::new)
					)
				)
			);
	}

	/**
	 * Converts the complete scoped declaration; null denotes no declared scope.
	 *
	 * @param modes scoped search modes, or null for none
	 * @return map of declared modes
	 */
	@Nonnull
	public static Map<Scope, ReferenceSearchMode> toSearchableThroughMap(
		@Nullable ScopedReferenceSearchMode[] modes
	) {
		final Map<Scope, ReferenceSearchMode> result = new EnumMap<>(Scope.class);
		if (modes != null) {
			for (final ScopedReferenceSearchMode mode : modes) {
				result.put(mode.scope(), mode.mode());
			}
		}
		return result;
	}

	/**
	 * Converts a scope map back to the complete scoped declaration carried by mutations; the inverse of
	 * {@link #toSearchableThroughMap(ScopedReferenceSearchMode[])}.
	 *
	 * @param modes declared mode of each scope
	 * @return scoped search modes in the iteration order of the map, empty when no scope declares a mode
	 */
	@Nonnull
	public static ScopedReferenceSearchMode[] toScopedSearchModes(@Nonnull Map<Scope, ReferenceSearchMode> modes) {
		return modes.entrySet().stream()
			.map(entry -> new ScopedReferenceSearchMode(entry.getKey(), entry.getValue()))
			.toArray(ScopedReferenceSearchMode[]::new);
	}

	@Nullable
	@Override
	public ReferenceSearchMode getSearchableThrough(@Nonnull Scope scope) {
		return this.searchableThroughInScopes.get(scope);
	}

	/**
	 * Collects search-through requirements using the effective index settings.
	 * Inherited index checks await binding when a reflected original is unavailable.
	 *
	 * @param entityType owner entity named in errors
	 * @return errors naming the reference, owner and offending scopes
	 */
	@Nonnull
	public Stream<String> validateSearchableThrough(@Nonnull String entityType) {
		final boolean indexAvailable = !(this instanceof ReflectedReferenceSchema reflected) ||
			reflected.isReflectedReferenceAvailable() || !reflected.isIndexedInherited();
		final List<Scope> invalidScopes = this.searchableThroughInScopes.keySet().stream()
			.filter(scope -> !isReferencedEntityTypeManaged() || indexAvailable && (!isIndexedInScope(scope) ||
				!getIndexedComponents(scope).contains(ReferenceIndexedComponents.REFERENCED_ENTITY)))
			.toList();
		Stream<String> errors = invalidScopes.isEmpty() ? Stream.empty() : Stream.of(
			"Reference `" + this.name + "` of entity `" + entityType +
				"` declares searchableThrough in scopes " + invalidScopes +
				"! Searchable-through references must target a managed entity type and be indexed with " +
				"`REFERENCED_ENTITY` in every declared scope."
		);
		try {
			AttributeSchemaContract.normalizeSearchWeight(
				this.searchableThroughWeight, "Reference `" + this.name + "`"
			);
		} catch (InvalidSchemaMutationException ex) {
			errors = Stream.concat(errors, Stream.of(ex.getMessage()));
		}
		return errors;
	}

	/**
	 * Copies this reference with an independent text composition declaration.
	 *
	 * @param modes complete new scope map
	 * @param weight shared ranking weight
	 * @return updated immutable reference schema
	 */
	@Nonnull
	public ReferenceSchema withSearchableThrough(
		@Nonnull Map<Scope, ReferenceSearchMode> modes, @Nonnull BigDecimal weight
	) {
		return _internalBuild(
			this.name, this.nameVariants, this.description, this.deprecationNotice, this.cardinality,
			this.referencedEntityType, this.entityTypeNameVariants, this.referencedEntityTypeManaged,
			this.referencedGroupType, this.groupTypeNameVariants, this.referencedGroupTypeManaged,
			this.indexedInScopes, this.indexedComponentsInScopes, this.facetedInScopes,
			this.facetedPartiallyInScopes, this.bucketedInScopes, this.bucketedPartiallyInScopes,
			getAttributes(), getSortableAttributeCompounds(), this.conflictResolutionOverride, modes, weight
		);
	}

	@Override
	@Nonnull
	public String getNameVariant(@Nonnull NamingConvention namingConvention) {
		return this.nameVariants.get(namingConvention);
	}

	@Override
	@Nonnull
	public String getReferencedEntityTypeNameVariant(@Nonnull NamingConvention namingConvention, @Nonnull Function<String, EntitySchemaContract> entitySchemaFetcher) {
		return this.referencedEntityTypeManaged ?
			Objects.requireNonNull(entitySchemaFetcher.apply(this.referencedEntityType)).getNameVariant(namingConvention) :
			this.entityTypeNameVariants.get(namingConvention);
	}

	@Override
	@Nonnull
	public String getReferencedGroupTypeNameVariant(@Nonnull NamingConvention namingConvention, @Nonnull Function<String, EntitySchemaContract> entitySchemaFetcher) {
		return this.referencedGroupTypeManaged ?
			Objects.requireNonNull(entitySchemaFetcher.apply(this.referencedGroupType)).getNameVariant(namingConvention) :
			this.groupTypeNameVariants.get(namingConvention);
	}

	@Nonnull
	@Override
	public Map<NamingConvention, String> getEntityTypeNameVariants(@Nonnull Function<String, EntitySchemaContract> entitySchemaFetcher) {
		return this.referencedEntityTypeManaged ?
			Objects.requireNonNull(entitySchemaFetcher.apply(this.referencedEntityType)).getNameVariants() :
			this.entityTypeNameVariants;
	}

	@Nonnull
	@Override
	public Map<NamingConvention, String> getGroupTypeNameVariants(@Nonnull Function<String, EntitySchemaContract> entitySchemaFetcher) {
		return this.referencedGroupTypeManaged ?
			Objects.requireNonNull(entitySchemaFetcher.apply(this.referencedGroupType)).getNameVariants() :
			this.groupTypeNameVariants;
	}

	@Override
	public boolean isIndexedInScope(@Nonnull Scope scope) {
		// single map lookup - a missing entry and an explicit NONE mean the same thing here
		final ReferenceIndexType indexType = this.indexedInScopes.get(scope);
		return indexType != null && indexType != ReferenceIndexType.NONE;
	}

	@Nonnull
	@Override
	public Set<Scope> getIndexedInScopes() {
		return this.indexedScopes;
	}

	@Nonnull
	@Override
	public ReferenceIndexType getReferenceIndexType(@Nonnull Scope scope) {
		return this.indexedInScopes.getOrDefault(scope, ReferenceIndexType.NONE);
	}

	@Nonnull
	@Override
	public Map<Scope, ReferenceIndexType> getReferenceIndexTypeInScopes() {
		return this.indexedInScopes;
	}

	@Nonnull
	@Override
	public Set<ReferenceIndexedComponents> getIndexedComponents(@Nonnull Scope scope) {
		final Set<ReferenceIndexedComponents> components = this.indexedComponentsInScopes.get(scope);
		return components != null ? components : Collections.emptySet();
	}

	@Nonnull
	@Override
	public Map<Scope, Set<ReferenceIndexedComponents>> getIndexedComponentsInScopes() {
		return this.indexedComponentsInScopes;
	}

	@Override
	public boolean isFacetedInScope(@Nonnull Scope scope) {
		return this.facetedInScopes.contains(scope);
	}

	@Nullable
	@Override
	public Expression getFacetedPartiallyInScope(@Nonnull Scope scope) {
		return this.facetedPartiallyInScopes.get(scope);
	}

	@Override
	public boolean isBucketedInScope(@Nonnull Scope scope) {
		return this.bucketedInScopes.containsKey(scope);
	}

	@Nonnull
	@Override
	public Set<Scope> getBucketedInScopes() {
		return this.bucketedInScopes.isEmpty()
			? Collections.emptySet()
			: Collections.unmodifiableSet(EnumSet.copyOf(this.bucketedInScopes.keySet()));
	}

	@Nullable
	@Override
	public HistogramIndexDefinition getHistogramIndexDefinition(@Nonnull Scope scope, @Nonnull String name) {
		final Map<String, HistogramIndexDefinition> scopeMap = this.bucketedInScopes.get(scope);
		return scopeMap != null ? scopeMap.get(name) : null;
	}

	@Nonnull
	@Override
	public Optional<HistogramIndexDefinition> getHistogramIndexDefinitionByName(
		@Nonnull Scope scope,
		@Nonnull String name,
		@Nonnull NamingConvention namingConvention
	) {
		final Map<String, HistogramIndexDefinition[]> scopeIndex = this.histogramNameVariantIndexInScopes.get(scope);
		if (scopeIndex == null) {
			return Optional.empty();
		}
		final HistogramIndexDefinition[] byConvention = scopeIndex.get(name);
		return byConvention != null ? Optional.ofNullable(byConvention[namingConvention.ordinal()]) : Optional.empty();
	}

	@Nonnull
	@Override
	public Map<String, HistogramIndexDefinition> getHistogramIndexDefinitions(@Nonnull Scope scope) {
		return this.bucketedInScopes.getOrDefault(scope, Collections.emptyMap());
	}

	@Nonnull
	@Override
	public Map<Scope, Map<String, HistogramIndexDefinition>> getAllHistogramIndexDefinitions() {
		return this.bucketedInScopes;
	}

	@Nullable
	@Override
	public Expression getBucketedPartiallyInScope(@Nonnull Scope scope) {
		return this.bucketedPartiallyInScopes.get(scope);
	}

	@Override
	public void validate(@Nonnull CatalogSchemaContract catalogSchema, @Nonnull EntitySchema entitySchema) throws SchemaAlteringException {
		final Optional<EntitySchemaContract> referencedEntityTypeSchema = catalogSchema.getEntitySchema(this.referencedEntityType);
		Stream<String> referenceErrors = validateSearchableThrough(entitySchema.getName());
		if (this.referencedEntityTypeManaged && referencedEntityTypeSchema.isEmpty()) {
			referenceErrors = Stream.concat(
				referenceErrors,
				Stream.of("Referenced entity type `" + this.referencedEntityType + "` is not present in catalog `" + catalogSchema.getName() + "` schema!"));
		} else if (!this.referencedEntityTypeManaged && referencedEntityTypeSchema.isPresent()) {
			referenceErrors = Stream.concat(
				referenceErrors,
				Stream.of("Referenced entity type `" + this.referencedEntityType + "` is present in catalog `" + catalogSchema.getName() + "` schema, but it's marked as not managed!"));
		}
		if (this.referencedGroupTypeManaged) {
			if (this.referencedGroupType == null) {
				referenceErrors = Stream.concat(
					referenceErrors,
					Stream.of("Referenced group entity is not defined even though it's declared as managed!"));
			} else if (catalogSchema.getEntitySchema(this.referencedGroupType).isEmpty()) {
				referenceErrors = Stream.concat(
					referenceErrors,
					Stream.of("Referenced group entity type `" + this.referencedGroupType + "` is not present in catalog `" + catalogSchema.getName() + "` schema!"));
			}
		} else if (this.referencedGroupType != null) {
			if (catalogSchema.getEntitySchema(this.referencedGroupType).isPresent()) {
				referenceErrors = Stream.concat(
					referenceErrors,
					Stream.of("Referenced group entity type `" + this.referencedGroupType + "` is present in catalog `" + catalogSchema.getName() + "` schema, but it's marked as not managed!"));
			}
		}

		for (Scope scope : this.facetedPartiallyInScopes.keySet()) {
			if (!this.facetedInScopes.contains(scope)) {
				referenceErrors = Stream.concat(
					referenceErrors,
					Stream.of(
						"FacetedPartially expression is defined for scope `" + scope +
							"` but the reference is not faceted in that scope!"
					)
				);
			}
		}

		for (Scope scope : this.bucketedPartiallyInScopes.keySet()) {
			if (!this.bucketedInScopes.containsKey(scope)) {
				referenceErrors = Stream.concat(
					referenceErrors,
					Stream.of(
						"BucketedPartially expression is defined for scope `" + scope +
							"` but the reference is not bucketed in that scope!"
					)
				);
			}
		}

		// grouped-reference histograms live in the histogram store of each group, but both sides depend
		// on the group-type index that REFERENCED_GROUP_ENTITY on indexedComponents creates - the reader
		// finds the groups there, and an entity's own write refuses a value whose group that index does
		// not track, so without the component no grouped histogram can be filled or read.
		// Validate the final post-mutation state here — individual mutations (Create, ModifyGroup,
		// SetIndexed, SetBucketed) can each leave the schema temporarily inconsistent on the way to a valid result,
		// so the invariant is enforced once at session commit rather than per-mutation.
		if (this.referencedGroupType != null) {
			for (final Map.Entry<Scope, Map<String, HistogramIndexDefinition>> entry : this.bucketedInScopes.entrySet()) {
				if (entry.getValue() == null || entry.getValue().isEmpty()) {
					continue;
				}
				final Scope scope = entry.getKey();
				final Set<ReferenceIndexedComponents> components = this.indexedComponentsInScopes.get(scope);
				if (components == null
					|| !components.contains(ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)) {
					referenceErrors = Stream.concat(
						referenceErrors,
						Stream.of(
							"Bucketed histogram is defined in scope `" + scope +
								"` for grouped reference (group type `" + this.referencedGroupType +
								"`), but `REFERENCED_GROUP_ENTITY` is missing from " +
								"indexedComponents in that scope. Add `REFERENCED_GROUP_ENTITY` to " +
								"indexedComponentsInScopes for scope `" + scope +
								"` or remove the bucketed configuration — without the group " +
								"component the engine has nowhere to store grouped-reference " +
								"histogram data."
						)
					);
				}
			}
		}

		referenceErrors = Stream.concat(
			referenceErrors,
			validateEntityComponentIndexed(this, entitySchema.getName())
		);

		referenceErrors = Stream.concat(
			referenceErrors,
			validateAttributes(catalogSchema, this.getAttributes())
		);

		final List<String> errors = referenceErrors.map(it -> "\t" + it).toList();
		if (!errors.isEmpty()) {
			throw new InvalidSchemaMutationException(
				"Reference schema `" + this.name + "` contains validation errors:\n" + String.join("\n", errors)
			);
		}
	}

	@Nonnull
	@Override
	public Map<String, AttributeSchemaContract> getAttributes() {
		// we need EntitySchema to provide access to internal representations - i.e. whoever has
		// reference to EntitySchema should have access to other internal schema representations as well
		// unfortunately, the Generics in Java is just stupid, and we cannot provide subtype at the place of supertype
		// collection, so we have to work around that issue using generics stripping
		//noinspection unchecked,rawtypes
		return (Map) this.attributes;
	}

	@Nonnull
	@Override
	public Optional<AttributeSchemaContract> getAttribute(@Nonnull String attributeName) {
		return ofNullable(this.attributes.get(attributeName));
	}

	@Nonnull
	@Override
	public Optional<AttributeSchemaContract> getAttributeByName(@Nonnull String attributeName, @Nonnull NamingConvention namingConvention) {
		return ofNullable(this.attributeNameIndex.get(attributeName))
			.map(it -> it[namingConvention.ordinal()]);
	}

	@Nonnull
	@Override
	public Map<String, SortableAttributeCompoundSchemaContract> getSortableAttributeCompounds() {
		// we need EntitySchema to provide access to internal representations - i.e. whoever has
		// reference to EntitySchema should have access to other internal schema representations as well
		// unfortunately, the Generics in Java is just stupid, and we cannot provide subtype at the place of supertype
		// collection, so we have to work around that issue using generics stripping
		//noinspection unchecked,rawtypes
		return (Map) this.sortableAttributeCompounds;
	}

	@Nonnull
	@Override
	public Optional<SortableAttributeCompoundSchemaContract> getSortableAttributeCompound(@Nonnull String name) {
		return ofNullable(this.sortableAttributeCompounds.get(name));
	}

	@Nonnull
	@Override
	public Optional<SortableAttributeCompoundSchemaContract> getSortableAttributeCompoundByName(@Nonnull String name, @Nonnull NamingConvention namingConvention) {
		return ofNullable(this.sortableAttributeCompoundNameIndex.get(name))
			.map(it -> it[namingConvention.ordinal()]);
	}

	@Nonnull
	@Override
	public Collection<SortableAttributeCompoundSchemaContract> getSortableAttributeCompoundsForAttribute(@Nonnull String attributeName) {
		return ofNullable(this.attributeToSortableAttributeCompoundIndex.get(attributeName))
			.orElse(Collections.emptyList());
	}

	/**
	 * Updates the referenced entity type for managed entity types, but leaves all other properties unchanged.
	 *
	 * @param newReferencedEntityType the new referenced entity type, must not be null
	 * @return a new ReferenceSchema with the updated referenced entity type, never null
	 * @throws EvitaInternalError if the referenced entity type is not managed
	 */
	@Nonnull
	public ReferenceSchemaContract withUpdatedReferencedEntityType(@Nonnull String newReferencedEntityType) {
		Assert.isPremiseValid(
			this.referencedEntityTypeManaged,
			"The new referenced entity type can be changed only for managed entity types!"
		);
		return new ReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			newReferencedEntityType,
			// is always empty for managed types
			Map.of(),
			true,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			this.getAttributes(),
			this.getSortableAttributeCompounds(),
			this.conflictResolutionOverride,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Updates the referenced group type for managed group types, but leaves all other properties unchanged.
	 *
	 * @param newReferencedGroupType the new referenced group type, must not be null
	 * @return a new ReferenceSchema with the updated referenced group type, never null
	 * @throws EvitaInternalError if the referenced group type is not managed
	 */
	@Nonnull
	public ReferenceSchemaContract withUpdatedReferencedGroupType(@Nonnull String newReferencedGroupType) {
		Assert.isPremiseValid(
			this.referencedGroupTypeManaged,
			"The new referenced entity group type can be changed only for managed entity types!"
		);
		return new ReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedEntityTypeManaged,
			newReferencedGroupType,
			// is always empty for managed types
			Map.of(),
			true,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			this.getAttributes(),
			this.getSortableAttributeCompounds(),
			this.conflictResolutionOverride,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Hashes the schema definition, including its canonical decimal composition weight.
	 * @return a hash consistent with definition equality
	 */
	@Override
	public int hashCode() {
		int result = this.name.hashCode();
		result = 31 * result + this.searchableThroughInScopes.hashCode();
		result = 31 * result + this.searchableThroughWeight.hashCode();
		result = 31 * result + this.nameVariants.hashCode();
		result = 31 * result + Objects.hashCode(this.description);
		result = 31 * result + Objects.hashCode(this.deprecationNotice);
		result = 31 * result + Objects.hashCode(this.cardinality);
		result = 31 * result + this.referencedEntityType.hashCode();
		result = 31 * result + this.entityTypeNameVariants.hashCode();
		result = 31 * result + Boolean.hashCode(this.referencedEntityTypeManaged);
		result = 31 * result + Objects.hashCode(this.referencedGroupType);
		result = 31 * result + this.groupTypeNameVariants.hashCode();
		result = 31 * result + Boolean.hashCode(this.referencedGroupTypeManaged);
		result = 31 * result + this.indexedInScopes.hashCode();
		result = 31 * result + this.indexedComponentsInScopes.hashCode();
		result = 31 * result + this.facetedInScopes.hashCode();
		result = 31 * result + this.facetedPartiallyInScopes.hashCode();
		result = 31 * result + this.bucketedInScopes.hashCode();
		result = 31 * result + this.bucketedPartiallyInScopes.hashCode();
		result = 31 * result + this.sortableAttributeCompounds.hashCode();
		result = 31 * result + this.attributes.hashCode();
		result = 31 * result + this.conflictResolutionOverride.hashCode();
		return result;
	}

	/**
	 * Compares reference definitions, including scale-independent ranking weights.
	 * @param o candidate schema definition
	 * @return true when both objects declare the same reference schema
	 */
	@Override
	public boolean equals(@Nullable Object o) {
		if (this == o) return true;
		if (o == null || getClass() != o.getClass()) return false;

		final ReferenceSchema that = (ReferenceSchema) o;
		return this.searchableThroughInScopes.equals(that.searchableThroughInScopes) &&
			this.searchableThroughWeight.compareTo(that.searchableThroughWeight) == 0 &&
			this.referencedEntityTypeManaged == that.referencedEntityTypeManaged &&
			this.referencedGroupTypeManaged == that.referencedGroupTypeManaged &&
			this.indexedInScopes.equals(that.indexedInScopes) &&
			this.indexedComponentsInScopes.equals(that.indexedComponentsInScopes) &&
			this.facetedInScopes.equals(that.facetedInScopes) &&
			this.facetedPartiallyInScopes.equals(that.facetedPartiallyInScopes) &&
			this.bucketedInScopes.equals(that.bucketedInScopes) &&
			this.bucketedPartiallyInScopes.equals(that.bucketedPartiallyInScopes) &&
			this.name.equals(that.name) &&
			this.nameVariants.equals(that.nameVariants) &&
			Objects.equals(this.description, that.description) &&
			Objects.equals(this.deprecationNotice, that.deprecationNotice) &&
			this.cardinality == that.cardinality &&
			this.referencedEntityType.equals(that.referencedEntityType) &&
			this.entityTypeNameVariants.equals(that.entityTypeNameVariants) &&
			Objects.equals(this.referencedGroupType, that.referencedGroupType) &&
			this.groupTypeNameVariants.equals(that.groupTypeNameVariants) &&
			this.sortableAttributeCompounds.equals(that.sortableAttributeCompounds) &&
			this.attributes.equals(that.attributes) &&
			this.conflictResolutionOverride == that.conflictResolutionOverride;
	}

	/**
	 * Describes the reference's text composition declaration using the canonical decimal weight.
	 * @return reference type, name, composition scopes and their shared weight
	 */
	@Nonnull
	@Override
	public String toString() {
		return getClass().getSimpleName() + "{name='" + this.name + "', searchableThroughInScopes=" +
			this.searchableThroughInScopes + ", searchableThroughWeight=" + this.searchableThroughWeight + '}';
	}

	/**
	 * Collects errors for reference attributes.
	 *
	 * @param catalogSchema the catalog schema the attributes' fulltext analyzers are declared in
	 * @param attributes    a map of attribute schemas
	 * @return returns errors for reference attribute schemas as a stream
	 */
	@Nonnull
	protected Stream<String> validateAttributes(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull Map<String, AttributeSchemaContract> attributes
	) {
		Stream<String> attributeErrors = Stream.empty();
		for (Scope scope : Scope.values()) {
			if (!this.isIndexedInScope(scope)) {
				for (AttributeSchemaContract attribute : attributes.values()) {
					if (shouldValidate(attribute)) {
						if (attribute.isFilterableInScope(scope)) {
							attributeErrors = Stream.concat(
								attributeErrors,
								Stream.of(
									"Attribute `" + attribute.getName() + "` of reference schema `" + this.name + "` is filterable but reference schema is not indexed!")
							);
						}
						if (attribute.isSortableInScope(scope)) {
							attributeErrors = Stream.concat(
								attributeErrors,
								Stream.of(
									"Attribute `" + attribute.getName() + "` of reference schema `" + this.name + "` is sortable but reference schema is not indexed!")
							);
						}
						if (attribute.isUniqueInScope(scope)) {
							attributeErrors = Stream.concat(
								attributeErrors,
								Stream.of(
									"Attribute `" + attribute.getName() + "` of reference schema `" + this.name + "` is unique but reference schema is not indexed!")
							);
						}
					}
					// searchability is part of indexing the reference: a reference that is not indexed keeps no
					// fulltext data at all, so no write pays for words that `referenceHaving` - which refuses such a
					// reference - could never search; unlike the flags above, an inherited attribute of a reflected
					// reference is not exempt, because the fulltext write path consults the attribute alone and would
					// store its words even where no reduced index of the reflected reference exists
					if (attribute.isSearchableInScope(scope)) {
						attributeErrors = Stream.concat(
							attributeErrors,
							Stream.of(
								"Attribute `" + attribute.getName() + "` of reference schema `" + this.name +
									"` is searchable in scope `" + scope +
									"` but reference schema is not indexed there!")
						);
					}
				}
			}
		}
		// the self-contained rules of an attribute, searchability among them - an inherited attribute of a reflected
		// reference is skipped, because the reference it is inherited from already reports it
		for (AttributeSchemaContract attribute : attributes.values()) {
			if (shouldValidate(attribute)) {
				attributeErrors = Stream.concat(attributeErrors, attribute.validate());
				attributeErrors = Stream.concat(
					attributeErrors,
					FulltextSchemaValidator.validateAnalyzerReference(
						"Attribute `" + attribute.getName() + "` of reference schema `" + this.name + "`",
						attribute.getAnalyzer(), catalogSchema.getFulltextAnalyzers()
					)
				);
			}
		}
		if (this.cardinality.allowsDuplicates()) {
			int representativeAttributes = 0;
			for (AttributeSchemaContract attribute : attributes.values()) {
				if (attribute.isRepresentative()) {
					representativeAttributes++;
					if (attribute.isLocalized()) {
						/* TOBEDONE #956 */
						attributeErrors = Stream.concat(
							attributeErrors,
							Stream.of(
								"Attribute `" + attribute.getName() + "` of reference schema `" + this.name + "` " +
									"is marked as representative but also localized! This is not supported yet - see issue #956."
							)
						);
					}
				}
			}
			if (representativeAttributes == 0) {
				attributeErrors = Stream.concat(
					attributeErrors,
					Stream.of(
						"Reference schema `" + this.name + "` allows duplicates but has no representative attribute defined! " +
							"This would effectively prevent multiple references to the same entity if the duplicates need to be uniquely identified by their representative attributes."
					)
				);
			}
		}
		return attributeErrors;
	}

	/**
	 * Determines whether the given attribute schema should be validated.
	 *
	 * @param attributeSchema the attribute schema contract to be checked for validation
	 * @return true if the attribute schema should be validated, false otherwise
	 */
	protected boolean shouldValidate(@Nonnull AttributeSchemaContract attributeSchema) {
		return true;
	}

	/**
	 * Method converts the "unknown" contract implementation and converts it to the "known"
	 * {@link SortableAttributeCompoundSchema} so that the entity schema can access the internal API of it.
	 */
	@Nonnull
	private static SortableAttributeCompoundSchema toSortableAttributeCompoundSchema(
		@Nonnull SortableAttributeCompoundSchemaContract sortableAttributeCompoundSchemaContract
	) {
		return sortableAttributeCompoundSchemaContract instanceof SortableAttributeCompoundSchema sortableAttributeCompoundSchema ?
			sortableAttributeCompoundSchema :
			SortableAttributeCompoundSchema._internalBuild(
				sortableAttributeCompoundSchemaContract.getName(),
				sortableAttributeCompoundSchemaContract.getNameVariants(),
				sortableAttributeCompoundSchemaContract.getDescription(),
				sortableAttributeCompoundSchemaContract.getDeprecationNotice(),
				Arrays.stream(Scope.values())
					.filter(sortableAttributeCompoundSchemaContract::isIndexedInScope)
					.toArray(Scope[]::new),
				sortableAttributeCompoundSchemaContract.getAttributeElements()
			);
	}

	/**
	 * Helper DTO to envelope relation between {@link AttributeElement} and {@link SortableAttributeCompoundSchemaContract}.
	 *
	 * @param attribute      {@link SortableAttributeCompoundSchemaContract#getAttributeElements()} item
	 * @param compoundSchema {@link SortableAttributeCompoundSchemaContract} enveloping compound
	 */
	private record AttributeToCompound(
		@Nonnull AttributeElement attribute,
		@Nonnull SortableAttributeCompoundSchema compoundSchema
	) {
	}

}
