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

package io.evitadb.api.requestResponse.schema.dto;

import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.SchemaAlteringException;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.NamedSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSearchMode;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.builder.InternalSchemaBuilderHelper;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedBucketedPartially;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedFacetedPartially;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedHistogramIndexDefinition;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexType;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexedComponents;
import io.evitadb.dataType.ClassifierType;
import io.evitadb.dataType.Predecessor;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ClassifierUtils;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.NamingConvention;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.Immutable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serial;
import java.math.BigDecimal;
import java.util.*;
import java.util.Map.Entry;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.util.Optional.ofNullable;

/**
 * Internal implementation of {@link ReflectedReferenceSchemaContract}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 * @see ReflectedReferenceSchemaContract
 */
@Immutable
@ThreadSafe
public final class ReflectedReferenceSchema extends ReferenceSchema implements ReflectedReferenceSchemaContract {
	@Serial private static final long serialVersionUID = -3727686823037358035L;

	/**
	 * Contains name of the original reference of the {@link #getReferencedEntityType()} this reference reflects.
	 */
	private final String reflectedReferenceName;
	/**
	 * Contains the original reference this one reflects. Might be null for instances created in builders. If the schema
	 * instance is present on the server side, it may by null only if referenced entity doesn't (yet) have the reflected
	 * reference by that name.
	 */
	@Nullable
	private final ReferenceSchemaContract reflectedReference;
	/**
	 * Contains TRUE if the description of the reflected reference is inherited from the target reference.
	 */
	private final boolean descriptionInherited;
	/**
	 * Contains TRUE if the deprecated flag of the reflected reference is inherited from the target reference.
	 */
	private final boolean deprecatedInherited;
	/**
	 * Contains TRUE if the cardinality of the reflected reference is inherited from the target reference.
	 */
	private final boolean cardinalityInherited;
	/**
	 * Contains TRUE if the indexed scopes of the reflected reference is inherited from the target reference.
	 */
	private final boolean indexedInherited;
	/**
	 * Contains TRUE if the indexed components of the reflected reference is inherited from the target reference.
	 */
	private final boolean indexedComponentsInherited;
	/**
	 * Contains TRUE if the faceted scopes of the reflected reference is inherited from the target reference.
	 */
	private final boolean facetedInherited;
	/**
	 * Contains TRUE if the attributes of the reflected reference are inherited from the target reference.
	 */
	@Nonnull
	private final AttributeInheritanceBehavior attributesInheritanceBehavior;
	/**
	 * Contains the names of the attributes that are explicitly inherited / excluded from inheritance
	 * based on {@link #attributesInheritanceBehavior} value.
	 */
	@Nonnull
	private final String[] attributeInheritanceFilter;
	/**
	 * Set of inherited attribute from the original reference that is reflected by this one. When the original reference
	 * is not present, this set is empty.
	 */
	@Nonnull
	private final Set<String> inheritedAttributes;

	/**
	 * This method is for internal purposes only. It could be used for reconstruction of ReferenceSchema from
	 * different package than current, but still internal code of the Evita ecosystems.
	 *
	 * Do not use this method from in the client code!
	 * Creates an internal reference schema with explicit text composition metadata.
	 *
	 * @param name reference name
	 * @param entityType referenced entity type
	 * @param reflectedReferenceName name of the original reference
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 * @return newly created reference schema
	 */
	@Nonnull
	public static ReflectedReferenceSchema _internalBuild(
		@Nonnull String name,
		@Nonnull String entityType,
		@Nonnull String reflectedReferenceName,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		ClassifierUtils.validateClassifierFormat(ClassifierType.ENTITY, entityType);

		return new ReflectedReferenceSchema(
			name, NamingConvention.generate(name),
			null, null, null,
			entityType,
			reflectedReferenceName,
			null, null, null,
			null, null, null,
			Collections.emptyMap(),
			Collections.emptyMap(),
			AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
			ArrayUtils.EMPTY_STRING_ARRAY,
			null,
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
	 * @param description description, or null when absent
	 * @param deprecationNotice deprecation notice, or null when absent
	 * @param entityType referenced entity type
	 * @param reflectedReferenceName name of the original reference
	 * @param cardinality reference cardinality
	 * @param indexedInScopes per-scope index configuration
	 * @param indexedComponentsInScopes per-scope indexed components
	 * @param facetedInScopes faceted scopes
	 * @param facetedPartiallyInScopes per-scope facet predicates
	 * @param bucketedInScopes per-scope histogram definitions
	 * @param bucketedPartiallyInScopes per-scope histogram predicates
	 * @param attributes declared attributes
	 * @param sortableAttributeCompounds declared sortable attribute compounds
	 * @param attributesInherited attribute inheritance behavior
	 * @param attributesExcludedFromInheritance attribute inheritance filter, or null for no entries
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 * @return reconstructed reference schema
	 */
	@Nonnull
	public static ReflectedReferenceSchema _internalBuild(
		@Nonnull String name,
		@Nullable String description,
		@Nullable String deprecationNotice,
		@Nonnull String entityType,
		@Nonnull String reflectedReferenceName,
		@Nullable Cardinality cardinality,
		@Nullable ScopedReferenceIndexType[] indexedInScopes,
		@Nullable ScopedReferenceIndexedComponents[] indexedComponentsInScopes,
		@Nullable Scope[] facetedInScopes,
		@Nullable ScopedFacetedPartially[] facetedPartiallyInScopes,
		@Nullable ScopedHistogramIndexDefinition[] bucketedInScopes,
		@Nullable ScopedBucketedPartially[] bucketedPartiallyInScopes,
		@Nonnull Map<String, AttributeSchemaContract> attributes,
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> sortableAttributeCompounds,
		@Nonnull AttributeInheritanceBehavior attributesInherited,
		@Nullable String[] attributesExcludedFromInheritance,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		ClassifierUtils.validateClassifierFormat(ClassifierType.ENTITY, entityType);
		// we cannot validate here that all faceted scopes are
		// also indexed, in case indexed scopes are inherited
		final Map<Scope, ReferenceIndexType> indexedScopesMap = indexedInScopes == null
				? null
				: ReferenceSchema.toReferenceIndexEnumMap(indexedInScopes);
		final Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsMap =
				resolveIndexedComponentsForBuild(indexedComponentsInScopes, indexedScopesMap);
		final EnumSet<Scope> facetedScopes = facetedInScopes == null
				? null
				: ArrayUtils.toEnumSet(Scope.class, facetedInScopes);
		final Map<Scope, Expression> facetedPartiallyMap =
				ReferenceSchema.toFacetedPartiallyMap(facetedPartiallyInScopes);
		final Map<Scope, Map<String, HistogramIndexDefinition>> bucketedMap =
				ReferenceSchema.toBucketedHistogramMap(bucketedInScopes);
		final Map<Scope, Expression> bucketedPartiallyMap =
				ReferenceSchema.toBucketedPartiallyMap(bucketedPartiallyInScopes);
		if (indexedInScopes != null && facetedInScopes != null) {
			validateScopeSettings(facetedScopes, bucketedMap, indexedScopesMap, indexedComponentsMap);
		}

		return new ReflectedReferenceSchema(
			name, NamingConvention.generate(name),
			description, deprecationNotice, cardinality,
			entityType,
			reflectedReferenceName,
			indexedScopesMap,
			indexedComponentsMap,
			facetedScopes,
			facetedPartiallyInScopes == null
				? null
				: facetedPartiallyMap,
			bucketedInScopes == null
				? null
				: bucketedMap,
			bucketedPartiallyInScopes == null
				? null
				: bucketedPartiallyMap,
			attributes,
			sortableAttributeCompounds,
			attributesInherited,
			attributesExcludedFromInheritance == null ? ArrayUtils.EMPTY_STRING_ARRAY : attributesExcludedFromInheritance,
			null,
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
	 * @param reflectedReferenceName name of the original reference
	 * @param cardinality reference cardinality
	 * @param indexedInScopes per-scope index configuration
	 * @param indexedComponentsInScopes per-scope indexed components
	 * @param facetedInScopes faceted scopes
	 * @param facetedPartiallyInScopes per-scope facet predicates
	 * @param bucketedInScopes per-scope histogram definitions
	 * @param bucketedPartiallyInScopes per-scope histogram predicates
	 * @param attributes declared attributes
	 * @param sortableAttributeCompounds declared sortable attribute compounds
	 * @param attributesInherited attribute inheritance behavior
	 * @param attributesExcludedFromInheritance attribute inheritance filter, or null for no entries
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 * @return reconstructed reference schema
	 */
	@Nonnull
	public static ReflectedReferenceSchema _internalBuild(
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable String deprecationNotice,
		@Nonnull String entityType,
		@Nonnull String reflectedReferenceName,
		@Nullable Cardinality cardinality,
		@Nullable Map<Scope, ReferenceIndexType> indexedInScopes,
		@Nullable Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nullable EnumSet<Scope> facetedInScopes,
		@Nullable Map<Scope, Expression> facetedPartiallyInScopes,
		@Nullable Map<Scope, Map<String, HistogramIndexDefinition>> bucketedInScopes,
		@Nullable Map<Scope, Expression> bucketedPartiallyInScopes,
		@Nonnull Map<String, AttributeSchemaContract> attributes,
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> sortableAttributeCompounds,
		@Nonnull AttributeInheritanceBehavior attributesInherited,
		@Nullable String[] attributesExcludedFromInheritance,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		ClassifierUtils.validateClassifierFormat(ClassifierType.ENTITY, entityType);
		// we cannot validate here that all faceted scopes are also indexed, in case indexed scopes are inherited
		if (indexedInScopes != null && facetedInScopes != null) {
			validateScopeSettings(
				facetedInScopes,
				bucketedInScopes != null
					? bucketedInScopes
					: Collections.emptyMap(),
				indexedInScopes,
				indexedComponentsInScopes
			);
		}

		return new ReflectedReferenceSchema(
			name, nameVariants,
			description, deprecationNotice, cardinality,
			entityType,
			reflectedReferenceName,
			indexedInScopes,
			indexedComponentsInScopes,
			facetedInScopes,
			facetedPartiallyInScopes,
			bucketedInScopes,
			bucketedPartiallyInScopes,
			attributes,
			sortableAttributeCompounds,
			attributesInherited,
			attributesExcludedFromInheritance == null ? ArrayUtils.EMPTY_STRING_ARRAY : attributesExcludedFromInheritance,
			null,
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
	 * @param entityTypeVariants referenced type name variants
	 * @param referencedGroupType referenced group type, or null
	 * @param groupTypeVariants group type name variants
	 * @param referencedGroupManaged whether the group type is managed
	 * @param reflectedReferenceName name of the original reference
	 * @param cardinality reference cardinality
	 * @param indexedInScopes per-scope index configuration
	 * @param indexedComponentsInScopes per-scope indexed components
	 * @param facetedInScopes faceted scopes
	 * @param facetedPartiallyInScopes per-scope facet predicates
	 * @param attributes declared attributes
	 * @param sortableAttributeCompounds declared sortable attribute compounds
	 * @param descriptionInherited true when the description is taken from the original reference
	 * @param deprecatedInherited true when the deprecation notice is taken from the original reference
	 * @param cardinalityInherited true when the cardinality is taken from the original reference
	 * @param indexedInherited true when the indexed scopes are taken from the original reference
	 * @param indexedComponentsInherited true when the indexed components are taken from the original reference
	 * @param facetedInherited true when the faceted scopes are taken from the original reference
	 * @param attributesInherited attribute inheritance behavior
	 * @param attributesExcludedFromInheritance attribute inheritance filter, or null for no entries
	 * @param reflectedReference original reference, or null before binding
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 * @return reconstructed reference schema
	 */
	@Nonnull
	public static ReflectedReferenceSchema _internalBuild(
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable String deprecationNotice,
		@Nonnull String entityType,
		@Nonnull Map<NamingConvention, String> entityTypeVariants,
		@Nullable String referencedGroupType,
		@Nonnull Map<NamingConvention, String> groupTypeVariants,
		boolean referencedGroupManaged,
		@Nonnull String reflectedReferenceName,
		@Nullable Cardinality cardinality,
		@Nullable ScopedReferenceIndexType[] indexedInScopes,
		@Nullable ScopedReferenceIndexedComponents[] indexedComponentsInScopes,
		@Nullable Scope[] facetedInScopes,
		@Nullable ScopedFacetedPartially[] facetedPartiallyInScopes,
		@Nonnull Map<String, AttributeSchemaContract> attributes,
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> sortableAttributeCompounds,
		boolean descriptionInherited,
		boolean deprecatedInherited,
		boolean cardinalityInherited,
		boolean indexedInherited,
		boolean indexedComponentsInherited,
		boolean facetedInherited,
		@Nonnull AttributeInheritanceBehavior attributesInherited,
		@Nullable String[] attributesExcludedFromInheritance,
		@Nullable ReferenceSchemaContract reflectedReference,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		return _internalBuild(
			name, nameVariants,
			description, deprecationNotice,
			entityType, entityTypeVariants,
			referencedGroupType, groupTypeVariants, referencedGroupManaged,
			reflectedReferenceName, cardinality,
			indexedInScopes, indexedComponentsInScopes,
			facetedInScopes, facetedPartiallyInScopes,
			null, null,
			attributes, sortableAttributeCompounds,
			descriptionInherited, deprecatedInherited, cardinalityInherited,
			indexedInherited, indexedComponentsInherited,
			facetedInherited,
			attributesInherited, attributesExcludedFromInheritance,
			reflectedReference, searchableThroughInScopes, searchableThroughWeight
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
	 * @param entityTypeVariants referenced type name variants
	 * @param referencedGroupType referenced group type, or null
	 * @param groupTypeVariants group type name variants
	 * @param referencedGroupManaged whether the group type is managed
	 * @param reflectedReferenceName name of the original reference
	 * @param cardinality reference cardinality
	 * @param indexedInScopes per-scope index configuration
	 * @param indexedComponentsInScopes per-scope indexed components
	 * @param facetedInScopes faceted scopes
	 * @param facetedPartiallyInScopes per-scope facet predicates
	 * @param bucketedInScopes per-scope histogram definitions
	 * @param bucketedPartiallyInScopes per-scope histogram predicates
	 * @param attributes declared attributes
	 * @param sortableAttributeCompounds declared sortable attribute compounds
	 * @param descriptionInherited true when the description is taken from the original reference
	 * @param deprecatedInherited true when the deprecation notice is taken from the original reference
	 * @param cardinalityInherited true when the cardinality is taken from the original reference
	 * @param indexedInherited true when the indexed scopes are taken from the original reference
	 * @param indexedComponentsInherited true when the indexed components are taken from the original reference
	 * @param facetedInherited true when the faceted scopes are taken from the original reference
	 * @param attributesInherited attribute inheritance behavior
	 * @param attributesExcludedFromInheritance attribute inheritance filter, or null for no entries
	 * @param reflectedReference original reference, or null before binding
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 * @return reconstructed reference schema
	 */
	@Nonnull
	public static ReflectedReferenceSchema _internalBuild(
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable String deprecationNotice,
		@Nonnull String entityType,
		@Nonnull Map<NamingConvention, String> entityTypeVariants,
		@Nullable String referencedGroupType,
		@Nonnull Map<NamingConvention, String> groupTypeVariants,
		boolean referencedGroupManaged,
		@Nonnull String reflectedReferenceName,
		@Nullable Cardinality cardinality,
		@Nullable ScopedReferenceIndexType[] indexedInScopes,
		@Nullable ScopedReferenceIndexedComponents[] indexedComponentsInScopes,
		@Nullable Scope[] facetedInScopes,
		@Nullable ScopedFacetedPartially[] facetedPartiallyInScopes,
		@Nullable ScopedHistogramIndexDefinition[] bucketedInScopes,
		@Nullable ScopedBucketedPartially[] bucketedPartiallyInScopes,
		@Nonnull Map<String, AttributeSchemaContract> attributes,
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> sortableAttributeCompounds,
		boolean descriptionInherited,
		boolean deprecatedInherited,
		boolean cardinalityInherited,
		boolean indexedInherited,
		boolean indexedComponentsInherited,
		boolean facetedInherited,
		@Nonnull AttributeInheritanceBehavior attributesInherited,
		@Nullable String[] attributesExcludedFromInheritance,
		@Nullable ReferenceSchemaContract reflectedReference,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		ClassifierUtils.validateClassifierFormat(ClassifierType.ENTITY, entityType);

		// we cannot validate here that all faceted scopes are also indexed, in case indexed scopes are inherited
		final Map<Scope, ReferenceIndexType> indexedScopesMap = ReferenceSchema.toReferenceIndexEnumMap(indexedInScopes);
		final Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsMap = indexedComponentsInScopes != null ?
			ReferenceSchema.toIndexedComponentsEnumMap(indexedComponentsInScopes) : null;
		final EnumSet<Scope> facetedScopes = ArrayUtils.toEnumSet(Scope.class, facetedInScopes);
		final Map<Scope, Expression> facetedPartiallyMap = ReferenceSchema.toFacetedPartiallyMap(facetedPartiallyInScopes);
		final Map<Scope, Map<String, HistogramIndexDefinition>> bucketedMap =
			ReferenceSchema.toBucketedHistogramMap(bucketedInScopes);
		final Map<Scope, Expression> bucketedPartiallyMap =
			ReferenceSchema.toBucketedPartiallyMap(bucketedPartiallyInScopes);
		if (!indexedInherited && !facetedInherited) {
			validateScopeSettings(
				facetedScopes, bucketedMap, indexedScopesMap,
				indexedComponentsInherited ? null : indexedComponentsMap
			);
		}

		return new ReflectedReferenceSchema(
			name, nameVariants,
			description, deprecationNotice, cardinality,
			entityType, entityTypeVariants,
			referencedGroupType, groupTypeVariants, referencedGroupManaged,
			reflectedReferenceName,
			indexedScopesMap,
			indexedComponentsMap,
			facetedScopes,
			facetedPartiallyMap,
			bucketedMap,
			bucketedPartiallyMap,
			attributes,
			sortableAttributeCompounds,
			descriptionInherited,
			deprecatedInherited,
			cardinalityInherited,
			indexedInherited,
			indexedComponentsInherited,
			facetedInherited,
			attributesInherited,
			attributesExcludedFromInheritance == null ? ArrayUtils.EMPTY_STRING_ARRAY : attributesExcludedFromInheritance,
			reflectedReference,
			searchableThroughInScopes, searchableThroughWeight
		);
	}

	/**
	 * Returns new map that contains all the attributes of the reference and the reflected reference except the ones
	 * that are excluded from inheritance.
	 *
	 * A name the filter selects must not also be among `attributes` - the merge treats that as a broken premise, not
	 * as a user error. For a bound reference, {@link #withAttributeInheritance(AttributeInheritanceBehavior, String...)}
	 * refuses a filter that would select a local declaration.
	 *
	 * @param attributes                    the attributes of the reference
	 * @param reflectedAttributes           the attributes of the reflected reference (inherited ones)
	 * @param attributesInheritanceBehavior the inheritance mode to use
	 * @param attributeInheritanceFilter    the attributes inherited / excluded from inheritance
	 * @param <V>                           the type of the attributes
	 * @return the union of the attributes
	 */
	@Nonnull
	private static <V> Map<String, V> union(
		@Nonnull Map<String, V> attributes,
		@Nonnull Map<String, V> reflectedAttributes,
		@Nonnull AttributeInheritanceBehavior attributesInheritanceBehavior,
		@Nonnull String[] attributeInheritanceFilter
	) {
		final HashMap<String, V> result = new HashMap<>(attributes);
		final Predicate<String> attributeFilter = createInheritancePredicate(
			reflectedAttributes, attributesInheritanceBehavior, attributeInheritanceFilter
		);
		for (Entry<String, V> reflectedEntry : reflectedAttributes.entrySet()) {
			if (attributeFilter.test(reflectedEntry.getKey())) {
				Assert.isPremiseValid(
					!result.containsKey(reflectedEntry.getKey()),
					"Attribute `" + reflectedEntry.getKey() + "` is inherited from the reflected reference, " +
						"but it is already defined!"
				);
				result.put(reflectedEntry.getKey(), reflectedEntry.getValue());
			}
		}
		return result;
	}

	/**
	 * Selects names present on the original reference and included by the inheritance filter. Attributes and sortable
	 * compounds share this rule so that excluding an original name leaves room for an independent local declaration.
	 *
	 * @param originalSchemas original attributes or sortable compounds
	 * @param inheritanceBehavior whether the filter includes or excludes names
	 * @param inheritanceFilter names the behavior includes or excludes
	 * @return predicate identifying inherited declarations
	 */
	@Nonnull
	private static Predicate<String> createInheritancePredicate(
		@Nonnull Map<String, ?> originalSchemas,
		@Nonnull AttributeInheritanceBehavior inheritanceBehavior,
		@Nonnull String[] inheritanceFilter
	) {
		final Set<String> filteredNames = Set.of(inheritanceFilter);
		final Predicate<String> selected = inheritanceBehavior == AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED ?
			filteredNames::contains : name -> !filteredNames.contains(name);
		return name -> originalSchemas.containsKey(name) && selected.test(name);
	}

	/**
	 * Resolves the attribute names a reflected reference with the given inheritance settings takes over from its
	 * original reference.
	 *
	 * @param reflectedReference            the bound original reference, or `null` while it is not bound
	 * @param attributesInheritanceBehavior whether the filter includes or excludes names
	 * @param attributeInheritanceFilter    names the behavior includes or excludes
	 * @return inherited attribute names, empty while the original reference is not bound
	 */
	@Nonnull
	private static Set<String> resolveInheritedAttributes(
		@Nullable ReferenceSchemaContract reflectedReference,
		@Nonnull AttributeInheritanceBehavior attributesInheritanceBehavior,
		@Nonnull String[] attributeInheritanceFilter
	) {
		return reflectedReference == null ? Collections.emptySet() :
			reflectedReference.getAttributes().keySet().stream()
				.filter(createInheritancePredicate(
					reflectedReference.getAttributes(), attributesInheritanceBehavior, attributeInheritanceFilter
				))
				.collect(Collectors.toSet());
	}

	/**
	 * Returns a new map with the entries of `unionAttributes` whose names the predicate does not match. Given the
	 * inheritance predicate, it keeps the locally declared entries and so reverses
	 * {@link #union(Map, Map, AttributeInheritanceBehavior, String[])}.
	 *
	 * @param unionAttributes     the map containing the attributes
	 * @param isOriginalPredicate identifies the inherited names, whose entries are dropped
	 * @param <V>                 the type of the attributes
	 * @return a new map without the entries the predicate matches
	 */
	@Nonnull
	private static <V> Map<String, V> intersect(
		@Nonnull Map<String, V> unionAttributes,
		@Nonnull Predicate<String> isOriginalPredicate
	) {
		return unionAttributes
			.entrySet()
			.stream()
			.filter(entry -> !isOriginalPredicate.test(entry.getKey()))
			.collect(Collectors.toMap(Entry::getKey, Entry::getValue));
	}

	/**
	 * This method processes the given map of attribute schema contracts and returns
	 * a new map where the types of necessary attributes are inverted based on specific conditions.
	 *
	 * @param inputSchemas A map containing attribute schema contracts identified by a string key.
	 * @return A map with the types of the necessary attributes inverted, or the original map if no inversion is needed.
	 */
	@Nonnull
	private static Map<String, AttributeSchemaContract> invertNecessaryAttributeTypes(
		@Nonnull Map<String, AttributeSchemaContract> inputSchemas
	) {
		// we optimize for a scenario where no attribute schema needs inverted type
		Map<String, AttributeSchemaContract> invertedTypes = null;
		for (Entry<String, AttributeSchemaContract> entry : inputSchemas.entrySet()) {
			if (Predecessor.class.equals(entry.getValue().getPlainType()) ||
				ReferencedEntityPredecessor.class.equals(entry.getValue().getPlainType())) {
				invertedTypes = invertedTypes == null ? CollectionUtils.createHashMap(inputSchemas.size()) : invertedTypes;
				invertedTypes.put(
					entry.getKey(),
					((AttributeSchema) entry.getValue()).withInvertedType()
				);
			}
		}
		if (invertedTypes != null) {
			// and we pay for it by second iteration
			for (Entry<String, AttributeSchemaContract> entry : inputSchemas.entrySet()) {
				if (!invertedTypes.containsKey(entry.getKey())) {
					invertedTypes.put(entry.getKey(), entry.getValue());
				}
			}
			return invertedTypes;
		} else {
			return inputSchemas;
		}
	}

	/**
	 * Resolves the indexed components for a reflected reference.
	 * When explicitly provided, uses the provided value. When
	 * null (inherited), attempts to inherit from the reflected
	 * reference; if that is also unavailable, falls back to
	 * defaults derived from indexed scopes.
	 *
	 * @param indexedComponentsInScopes explicit components,
	 *        or null to inherit
	 *
	 * @param reflectedReference the original reference being
	 *        reflected, may be null
	 *
	 * @param indexedInScopes the explicit indexed scopes,
	 *        or null if inherited
	 * @return resolved indexed components map
	 */
	@Nonnull
	private static Map<Scope, Set<ReferenceIndexedComponents>> resolveInheritedIndexedComponents(
		@Nullable Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nullable ReferenceSchemaContract reflectedReference,
		@Nullable Map<Scope, ReferenceIndexType> indexedInScopes
	) {
		if (indexedComponentsInScopes != null) {
			return indexedComponentsInScopes;
		}
		// inherit from reflected reference if available
		if (reflectedReference != null) {
			return reflectedReference.getIndexedComponentsInScopes();
		}
		// fall back to defaults based on indexed scopes
		final Map<Scope, ReferenceIndexType> effectiveScopes = indexedInScopes != null
				? indexedInScopes
				: Collections.singletonMap(Scope.DEFAULT_SCOPE, ReferenceIndexType.FOR_FILTERING);
		return ReferenceSchema.defaultIndexedComponents(effectiveScopes);
	}

	/**
	 * Resolves indexed components for `_internalBuild` overloads
	 * that accept raw arrays. When indexed scopes are inherited
	 * (null), components inherit too unless explicitly provided.
	 * When indexed scopes are explicit, defaults apply when
	 * components are not specified. Explicit components are taken
	 * verbatim - a scope they leave uncovered is completed once
	 * the reference is bound, see
	 * {@link #withReferencedSchemaAfterSchemaChange}.
	 *
	 * @param indexedComponentsInScopes explicit components array,
	 *        or null
	 *
	 * @param indexedScopesMap the resolved indexed scopes map,
	 *        or null if inherited
	 * @return resolved indexed components map, or null if both
	 *         scopes and components are inherited
	 */
	@Nullable
	private static Map<Scope, Set<ReferenceIndexedComponents>> resolveIndexedComponentsForBuild(
		@Nullable ScopedReferenceIndexedComponents[] indexedComponentsInScopes,
		@Nullable Map<Scope, ReferenceIndexType> indexedScopesMap
	) {
		if (indexedComponentsInScopes != null) {
			return ReferenceSchema.toIndexedComponentsEnumMap(indexedComponentsInScopes);
		}
		// when indexed scopes are inherited, components
		// are inherited too (return null)
		if (indexedScopesMap == null) {
			return null;
		}
		// when indexed scopes are explicit, use defaults
		return ReferenceSchema.defaultIndexedComponents(indexedScopesMap);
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
	 * @param reflectedReferenceName name of the original reference
	 * @param indexedInScopes per-scope index configuration
	 * @param indexedComponentsInScopes per-scope indexed components
	 * @param facetedInScopes faceted scopes
	 * @param facetedPartiallyInScopes per-scope facet predicates
	 * @param bucketedInScopes per-scope histogram definitions
	 * @param bucketedPartiallyInScopes per-scope histogram predicates
	 * @param attributes declared attributes
	 * @param sortableAttributeCompounds declared sortable attribute compounds
	 * @param attributesInheritanceBehavior attribute inheritance behavior
	 * @param attributeInheritanceFilter attribute inheritance filter, or null for no entries
	 * @param reflectedReference original reference, or null before binding
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 */
	public ReflectedReferenceSchema(
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable String deprecationNotice,
		@Nullable Cardinality cardinality,
		@Nonnull String referencedEntityType,
		@Nonnull String reflectedReferenceName,
		@Nullable Map<Scope, ReferenceIndexType> indexedInScopes,
		@Nullable Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nullable Set<Scope> facetedInScopes,
		@Nullable Map<Scope, Expression> facetedPartiallyInScopes,
		@Nullable Map<Scope, Map<String, HistogramIndexDefinition>> bucketedInScopes,
		@Nullable Map<Scope, Expression> bucketedPartiallyInScopes,
		@Nonnull Map<String, AttributeSchemaContract> attributes,
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> sortableAttributeCompounds,
		@Nonnull AttributeInheritanceBehavior attributesInheritanceBehavior,
		@Nullable String[] attributeInheritanceFilter,
		@Nullable ReferenceSchemaContract reflectedReference,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		super(
			name, nameVariants,
			reflectedReference != null && description == null ? reflectedReference.getDescription() : description,
			reflectedReference != null && deprecationNotice == null ? reflectedReference.getDeprecationNotice() : deprecationNotice,
			reflectedReference != null && cardinality == null ? reflectedReference.getCardinality() : cardinality,
			referencedEntityType,
			Map.of(), true,
			reflectedReference != null ? reflectedReference.getReferencedGroupType() : null,
			Map.of(),
			reflectedReference != null && reflectedReference.isReferencedGroupTypeManaged(),
			indexedInScopes == null ?
				ofNullable(reflectedReference)
					.map(
						rr -> Arrays.stream(Scope.values())
							.filter(rr::isIndexedInScope)
							.collect(
								Collectors.toMap(
									Function.identity(),
									rr::getReferenceIndexType,
									(existing, replacement) -> {
										throw new GenericEvitaInternalError("Unexpected duplicate key!");
									},
									() -> new EnumMap<>(Scope.class)
								)
							)
					)
					.orElseGet(() -> {
						final EnumMap<Scope, ReferenceIndexType> defaultMap = new EnumMap<>(Scope.class);
						defaultMap.put(Scope.DEFAULT_SCOPE, ReferenceIndexType.FOR_FILTERING);
						return defaultMap;
					})
				: indexedInScopes,
			resolveInheritedIndexedComponents(
				indexedComponentsInScopes,
				reflectedReference,
				indexedInScopes
			),
			facetedInScopes == null ?
				ofNullable(reflectedReference)
					.map(
						rr -> Arrays.stream(Scope.values())
							.filter(rr::isFacetedInScope)
							.collect(Collectors.toCollection(() -> EnumSet.noneOf(Scope.class)))
					)
					.orElseGet(() -> EnumSet.noneOf(Scope.class))
				: facetedInScopes,
			// facetedPartially: use provided value if present, otherwise inherit from reflected reference
			facetedPartiallyInScopes != null
				? facetedPartiallyInScopes
				: facetedInScopes == null
					? ofNullable(reflectedReference)
						.map(ReferenceSchemaContract::getFacetedPartiallyInScopes)
						.orElse(Collections.emptyMap())
					: Collections.emptyMap(),
			// bucketed: use provided value if present, otherwise empty (not inherited)
			bucketedInScopes != null
				? bucketedInScopes
				: Collections.emptyMap(),
			// bucketedPartially: use provided value if present, otherwise empty (not inherited)
			bucketedPartiallyInScopes != null
				? bucketedPartiallyInScopes
				: Collections.emptyMap(),
			reflectedReference == null ?
				attributes :
				union(
					attributes,
					invertNecessaryAttributeTypes(reflectedReference.getAttributes()),
					attributesInheritanceBehavior,
					attributeInheritanceFilter == null ? ArrayUtils.EMPTY_STRING_ARRAY : attributeInheritanceFilter
				),
			reflectedReference == null ?
				sortableAttributeCompounds :
				union(
					sortableAttributeCompounds,
					reflectedReference.getSortableAttributeCompounds(),
					attributesInheritanceBehavior,
					attributeInheritanceFilter == null ? ArrayUtils.EMPTY_STRING_ARRAY : attributeInheritanceFilter
				),
			// a reflected reference always inherits its conflict resolution; the override is never
			// declared on the reflected side (see ReflectedReferenceSchemaBuilder)
			ConflictResolutionOverride.INHERITED,
			searchableThroughInScopes, searchableThroughWeight
		);
		Assert.isTrue(
			reflectedReference == null || reflectedReference.getName().equals(reflectedReferenceName),
			() -> "Reflected reference name `" + referencedEntityType + "` must have the same name as the target reference (`" + (reflectedReference == null ? "NULL" : reflectedReference.getName()) + "`)!"
		);
		Assert.isTrue(
			reflectedReference == null || reflectedReference.isReferencedEntityTypeManaged(),
			() -> "Reflected reference name `" + referencedEntityType + "` must refer to a managed entity type!"
		);
		this.reflectedReferenceName = reflectedReferenceName;
		this.reflectedReference = reflectedReference;
		this.descriptionInherited = description == null;
		this.deprecatedInherited = deprecationNotice == null;
		this.cardinalityInherited = cardinality == null;
		Assert.isTrue(
			this.cardinalityInherited || cardinality != null,
			"Cardinality must be either inherited or specified explicitly!"
		);
		this.indexedInherited = indexedInScopes == null;
		Assert.isTrue(
			this.indexedInherited || indexedInScopes != null,
			"Indexed scopes must be either inherited or specified explicitly!"
		);
		this.indexedComponentsInherited = indexedComponentsInScopes == null;
		this.facetedInherited = facetedInScopes == null;
		Assert.isTrue(
			this.facetedInherited || facetedInScopes != null,
			"Faceted scopes must be either inherited or specified explicitly!"
		);
		this.attributesInheritanceBehavior = attributesInheritanceBehavior;
		this.attributeInheritanceFilter = attributeInheritanceFilter == null ? ArrayUtils.EMPTY_STRING_ARRAY : attributeInheritanceFilter;
		this.inheritedAttributes = resolveInheritedAttributes(
			this.reflectedReference, this.attributesInheritanceBehavior, this.attributeInheritanceFilter
		);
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
	 * @param entityTypeVariants referenced type name variants
	 * @param referencedGroupType referenced group type, or null
	 * @param groupTypeVariants group type name variants
	 * @param referencedGroupManaged whether the group type is managed
	 * @param reflectedReferenceName name of the original reference
	 * @param indexedInScopes per-scope index configuration
	 * @param indexedComponentsInScopes per-scope indexed components
	 * @param facetedInScopes faceted scopes
	 * @param facetedPartiallyInScopes per-scope facet predicates
	 * @param bucketedInScopes per-scope histogram definitions
	 * @param bucketedPartiallyInScopes per-scope histogram predicates
	 * @param attributes declared attributes
	 * @param sortableAttributeCompounds declared sortable attribute compounds
	 * @param descriptionInherited true when the description is taken from the original reference
	 * @param deprecatedInherited true when the deprecation notice is taken from the original reference
	 * @param cardinalityInherited true when the cardinality is taken from the original reference
	 * @param indexedInherited true when the indexed scopes are taken from the original reference
	 * @param indexedComponentsInherited true when the indexed components are taken from the original reference
	 * @param facetedInherited true when the faceted scopes are taken from the original reference
	 * @param attributesInheritanceBehavior attribute inheritance behavior
	 * @param attributeInheritanceFilter attribute inheritance filter, or null for no entries
	 * @param reflectedReference original reference, or null before binding
	 * @param searchableThroughInScopes complete search mode declaration, or null for none
	 * @param searchableThroughWeight ranking weight shared by every scope
	 */
	ReflectedReferenceSchema(
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable String deprecationNotice,
		@Nullable Cardinality cardinality,
		@Nonnull String referencedEntityType,
		@Nonnull Map<NamingConvention, String> entityTypeVariants,
		@Nullable String referencedGroupType,
		@Nullable Map<NamingConvention, String> groupTypeVariants,
		boolean referencedGroupManaged,
		@Nonnull String reflectedReferenceName,
		@Nullable Map<Scope, ReferenceIndexType> indexedInScopes,
		@Nullable Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nullable Set<Scope> facetedInScopes,
		@Nonnull Map<Scope, Expression> facetedPartiallyInScopes,
		@Nonnull Map<Scope, Map<String, HistogramIndexDefinition>> bucketedInScopes,
		@Nonnull Map<Scope, Expression> bucketedPartiallyInScopes,
		@Nonnull Map<String, AttributeSchemaContract> attributes,
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> sortableAttributeCompounds,
		boolean descriptionInherited,
		boolean deprecatedInherited,
		boolean cardinalityInherited,
		boolean indexedInherited,
		boolean indexedComponentsInherited,
		boolean facetedInherited,
		@Nonnull AttributeInheritanceBehavior attributesInheritanceBehavior,
		@Nullable String[] attributeInheritanceFilter,
		@Nullable ReferenceSchemaContract reflectedReference,
		@Nullable Map<Scope, ReferenceSearchMode> searchableThroughInScopes,
		@Nonnull BigDecimal searchableThroughWeight
	) {
		super(
			name, nameVariants,
			description,
			deprecationNotice,
			cardinality,
			referencedEntityType,
			entityTypeVariants,
			true,
			referencedGroupType,
			groupTypeVariants == null ? Map.of() : groupTypeVariants,
			referencedGroupManaged,
			indexedInScopes == null ? new EnumMap<>(Scope.class) : indexedInScopes,
			indexedComponentsInScopes == null ? Collections.emptyMap() : indexedComponentsInScopes,
			facetedInScopes == null ? EnumSet.noneOf(Scope.class) : facetedInScopes,
			facetedPartiallyInScopes,
			bucketedInScopes,
			bucketedPartiallyInScopes,
			attributes,
			sortableAttributeCompounds,
			// a reflected reference always inherits its conflict resolution; the override is never
			// declared on the reflected side (see ReflectedReferenceSchemaBuilder)
			ConflictResolutionOverride.INHERITED,
			searchableThroughInScopes, searchableThroughWeight
		);
		this.reflectedReferenceName = reflectedReferenceName;
		this.reflectedReference = reflectedReference;
		this.descriptionInherited = descriptionInherited;
		this.deprecatedInherited = deprecatedInherited;
		this.cardinalityInherited = cardinalityInherited;
		this.indexedInherited = indexedInherited;
		this.indexedComponentsInherited = indexedComponentsInherited;
		this.facetedInherited = facetedInherited;
		this.attributesInheritanceBehavior = attributesInheritanceBehavior;
		this.attributeInheritanceFilter = attributeInheritanceFilter == null ? ArrayUtils.EMPTY_STRING_ARRAY : attributeInheritanceFilter;
		this.inheritedAttributes = resolveInheritedAttributes(
			this.reflectedReference, this.attributesInheritanceBehavior, this.attributeInheritanceFilter
		);
	}

	@Nonnull
	@Override
	public String getReflectedReferenceName() {
		return this.reflectedReferenceName;
	}

	@Override
	public boolean isDescriptionInherited() {
		return this.descriptionInherited;
	}

	@Override
	public boolean isDeprecatedInherited() {
		return this.deprecatedInherited;
	}

	@Override
	public boolean isCardinalityInherited() {
		return this.cardinalityInherited;
	}

	@Override
	public boolean isIndexedInherited() {
		return this.indexedInherited;
	}

	@Override
	public boolean isIndexedComponentsInherited() {
		return this.indexedComponentsInherited;
	}

	@Override
	public boolean isFacetedInherited() {
		return this.facetedInherited;
	}

	/**
	 * Returns true if the source reference (the one this reflected reference points to) has
	 * `facetedPartially` expressions defined in any scope. Direction-specific expressions in
	 * `facetedPartially` cannot be inherited because `$reference.referencedEntity` resolves to
	 * the wrong entity type in the reflected direction.
	 *
	 * @return true if the source reference has facetedPartially defined,
	 *         false if the source is not available or has no such expressions
	 */
	public boolean isSourceFacetedPartiallyDefined() {
		return this.reflectedReference != null
			&& !this.reflectedReference.getFacetedPartiallyInScopes().isEmpty();
	}

	@Nonnull
	@Override
	public AttributeInheritanceBehavior getAttributesInheritanceBehavior() {
		return this.attributesInheritanceBehavior;
	}

	@Nonnull
	@Override
	public String[] getAttributeInheritanceFilter() {
		return this.attributeInheritanceFilter;
	}

	@Override
	public boolean isReflectedReferenceAvailable() {
		return this.reflectedReference != null;
	}

	/**
	 * Tests whether this reflection already holds the supplied source by value. When the source is itself a reflected
	 * reference (a legacy chain), its declaration, effective metadata and own binding down the chain must all agree.
	 *
	 * @param source the current source reference
	 * @return true when this reflection is already bound to that source by value
	 */
	public boolean isBoundTo(@Nonnull ReferenceSchemaContract source) {
		if (this.reflectedReference == source) {
			return true;
		}
		if (this.reflectedReference instanceof ReflectedReferenceSchema previous &&
			source instanceof ReflectedReferenceSchema current) {
			return previous.hasSameBinding(current);
		}
		return source.equals(this.reflectedReference);
	}

	/**
	 * Compares a reflected source's declaration and effective schema, then its binding farther down the chain.
	 */
	private boolean hasSameBinding(@Nonnull ReflectedReferenceSchema source) {
		return equals(source) && super.equals(source) &&
			(source.reflectedReference == null ?
				this.reflectedReference == null : isBoundTo(source.reflectedReference));
	}

	@Nullable
	@Override
	public String getDescription() {
		Assert.isTrue(
			!this.descriptionInherited || this.reflectedReference != null,
			"Description of the reflected reference is inherited from the target reference, but the reflected reference is not available!"
		);
		return super.getDescription();
	}

	@Nullable
	@Override
	public String getDeprecationNotice() {
		Assert.isTrue(
			!this.deprecatedInherited || this.reflectedReference != null,
			"Deprecation notice of the reflected reference is inherited from the target reference, but the reflected reference is not available!"
		);
		return super.getDeprecationNotice();
	}

	@Nonnull
	@Override
	public Cardinality getCardinality() {
		Assert.isTrue(
			!this.cardinalityInherited || this.reflectedReference != null,
			"Cardinality of the reflected reference is inherited from the target reference, but the reflected reference is not available!"
		);
		return super.getCardinality();
	}

	@Nullable
	@Override
	public String getReferencedGroupType() {
		Assert.isTrue(
			this.reflectedReference != null,
			"Reflected reference must be available to return a referenced group type!"
		);
		return this.reflectedReference.getReferencedGroupType();
	}

	@Override
	public boolean isReferencedGroupTypeManaged() {
		Assert.isTrue(
			this.reflectedReference != null,
			"Reflected reference must be available to return if the referenced group type is managed!"
		);
		return this.reflectedReference.isReferencedGroupTypeManaged();
	}

	@Nonnull
	@Override
	public Map<String, AttributeSchema> getNonNullableOrDefaultValueAttributes() {
		assertAttributes();
		return super.getNonNullableOrDefaultValueAttributes();
	}

	@Override
	public boolean isIndexedInScope(@Nonnull Scope scope) {
		Assert.isTrue(
			!this.indexedInherited || this.reflectedReference != null,
			"indexed property of the reflected reference is inherited from the target reference, but the reflected reference is not available!"
		);
		return super.isIndexedInScope(scope);
	}

	@Override
	public boolean isFacetedInScope(@Nonnull Scope scope) {
		Assert.isTrue(
			!this.facetedInherited || this.reflectedReference != null,
			"Faceted property of the reflected reference is inherited from the target reference, but the reflected reference is not available!"
		);
		return super.isFacetedInScope(scope);
	}

	@Override
	public void validate(@Nonnull CatalogSchemaContract catalogSchema, @Nonnull EntitySchema entitySchema) throws SchemaAlteringException {
		final String referencedEntityType = this.getReferencedEntityType();
		final Optional<EntitySchemaContract> referencedEntityTypeSchema = catalogSchema.getEntitySchema(referencedEntityType);
		Stream<String> referenceErrors = validateSearchableThrough(entitySchema.getName());
		if (referencedEntityTypeSchema.isEmpty()) {
			referenceErrors = Stream.concat(
				referenceErrors,
				Stream.of("Referenced entity type `" + referencedEntityType + "` is not present in catalog `" + catalogSchema.getName() + "` schema!"));
		}
		final Optional<ReferenceSchemaContract> originalReference = referencedEntityTypeSchema.flatMap(it -> it.getReference(this.reflectedReferenceName));
		if (originalReference.isEmpty()) {
			referenceErrors = Stream.concat(
				referenceErrors,
				Stream.of(
					"Referenced entity type `" + referencedEntityType + "` " +
						"doesn't contain reference `" + this.reflectedReferenceName + "`, " +
						"which is reflected in reference `" + this.getName() + "`!")
			);
		} else if (!originalReference.get().getReferencedEntityType().equals(entitySchema.getName())) {
			referenceErrors = Stream.concat(
				referenceErrors,
				Stream.of(
					"Referenced entity type `" + referencedEntityType + "` " +
						"contains reference `" + this.reflectedReferenceName + "`, " +
						"but it targets different entity type `" + originalReference.get().getReferencedEntityType() + "` (expected `" + entitySchema.getName() + "`)!")
			);
		} else if (!originalReference.get().isReferencedEntityTypeManaged()) {
			referenceErrors = Stream.concat(
				referenceErrors,
				Stream.of(
					"Referenced entity type `" + referencedEntityType + "` " +
						"contains reference `" + this.reflectedReferenceName + "`, " +
						"but it's not managed entity type!")
			);
		} else {
			final ReferenceSchemaContract theReflectedReference = this.reflectedReference;
			if (theReflectedReference == null) {
				referenceErrors = Stream.concat(
					referenceErrors,
					Stream.of(
						"Reflected reference schema `" + getName() + "` is not properly initialized!")
				);
			} else {
				for (Entry<Scope, ReferenceIndexType> entry : this.indexedInScopes.entrySet()) {
					final Scope scope = entry.getKey();
					if (entry.getValue() != ReferenceIndexType.NONE) {
						if (!theReflectedReference.isIndexedInScope(scope)) {
							referenceErrors = Stream.concat(
								referenceErrors,
								Stream.of(
									"Referenced entity type `" + referencedEntityType + "` " +
										"is not indexed in scope `" + scope + "` " +
										"which is used for reflected reference `" + this.getName() + "` in `" + entitySchema.getName() + "`!")
							);
						}
					}
				}
				if (this.indexedInherited) {
					final Map<Scope, ReferenceIndexType> originalIndexed = theReflectedReference.getReferenceIndexTypeInScopes();
					if (!this.indexedInScopes.equals(originalIndexed)) {
						referenceErrors = Stream.concat(
							referenceErrors,
							Stream.of(
								"Indexed scopes differ from the original reference `" +
									this.reflectedReferenceName + "` in entity `" + referencedEntityType +
									"`, but indexed setting is inherited!"
							)
						);
					}
				}
				if (this.indexedComponentsInherited) {
					final Map<Scope, Set<ReferenceIndexedComponents>> originalComponents = theReflectedReference.getIndexedComponentsInScopes();
					if (!this.indexedComponentsInScopes.equals(originalComponents)) {
						referenceErrors = Stream.concat(
							referenceErrors,
							Stream.of(
								"Indexed components differ from the original reference `" +
									this.reflectedReferenceName + "` in entity `" + referencedEntityType +
									"`, but indexed components setting is inherited!"
							)
						);
					}
				}
				// evaluated only here, with the reflected reference bound: inherited scopes and components resolve
				// through it, and they are what the indexer reads - whether declared on this side or inherited
				referenceErrors = Stream.concat(
					referenceErrors,
					ReferenceSchema.validateEntityComponentIndexed(this, entitySchema.getName())
				);
				// both sides must agree on duplicates - the engine propagates references between them by looking up
				// the partitions of one side with the duplicate setting of the other, and a mismatch makes it miss
				final boolean originalAllowsDuplicates = this.reflectedReference.getCardinality().allowsDuplicates();
				if (originalAllowsDuplicates != this.getCardinality().allowsDuplicates()) {
					referenceErrors = Stream.concat(
						referenceErrors,
						Stream.of(
							"Reflected reference `" + this.getName() + "` cannot " +
								(originalAllowsDuplicates ? "disallow" : "allow") + " duplicates, " +
								"because the original reflected reference `" + this.reflectedReferenceName + "` " +
								"in entity `" + referencedEntityType + "` " +
								(originalAllowsDuplicates ? "allows" : "disallows") + " them! " +
								"Align the cardinality of both references, for example by letting the reflected " +
								"reference inherit the cardinality of the original one."
						)
					);
				}
				if (originalAllowsDuplicates) {
					final Set<String> representativeAttributes;
					if (this.reflectedReference instanceof ReferenceSchema rs) {
						representativeAttributes = new HashSet<>(
							rs.getRepresentativeAttributeDefinition().getAttributeNames()
						);
					} else {
						representativeAttributes = this.reflectedReference
							.getAttributes()
							.values()
							.stream()
							.filter(AttributeSchemaContract::isRepresentative)
							.map(NamedSchemaContract::getName)
							.collect(Collectors.toSet());
					}
					// a same-named local declaration does not count: propagation fills only inherited attributes
					representativeAttributes.removeAll(this.inheritedAttributes);
					if (!representativeAttributes.isEmpty()) {
						referenceErrors = Stream.concat(
							referenceErrors,
							Stream.of(
								"Reflected reference `" + this.getName() + "` must inherit all representative attributes " +
									"of the original reflected reference `" + this.reflectedReferenceName + "` " +
									"in entity `" + referencedEntityType + "`! " +
									"Representative attributes not inherited: " + String.join(", ", representativeAttributes)
							)
						);
					}
				}
				for (Scope scope : this.facetedPartiallyInScopes.keySet()) {
					if (!isFacetedInScope(scope)) {
						referenceErrors = Stream.concat(
							referenceErrors,
							Stream.of(
								"FacetedPartially expression is defined for scope `" + scope +
									"` but the reference is not faceted in that scope!"
							)
						);
					}
				}
				if (this.facetedInherited) {
					if (!theReflectedReference.getFacetedPartiallyInScopes().isEmpty()) {
						referenceErrors = Stream.concat(
							referenceErrors,
							Stream.of(
								"Reflected reference `" + this.getName() + "` cannot " +
									"inherit faceted settings because source reference `" +
									this.reflectedReferenceName + "` in entity `" +
									referencedEntityType + "` defines facetedPartially " +
									"expressions with direction-specific paths."
							)
						);
					}
					final Set<Scope> originalFacetedScopes = theReflectedReference.getFacetedInScopes();
					if (!this.facetedInScopes.equals(originalFacetedScopes)) {
						referenceErrors = Stream.concat(
							referenceErrors,
							Stream.of(
								"Faceted scopes differ from the original reference `" +
									this.reflectedReferenceName + "` in entity `" + referencedEntityType +
									"`, but faceted setting is inherited!"
							)
						);
					}
					final Map<Scope, Expression> originalPartially = theReflectedReference.getFacetedPartiallyInScopes();
					if (!this.facetedPartiallyInScopes.equals(originalPartially)) {
						referenceErrors = Stream.concat(
							referenceErrors,
							Stream.of(
								"FacetedPartially expressions differ from the original reference `" +
									this.reflectedReferenceName + "` in entity `" + referencedEntityType +
									"`, but faceted setting is inherited!"
							)
						);
					}
				}
				for (Scope scope : this.bucketedPartiallyInScopes.keySet()) {
					if (!isBucketedInScope(scope)) {
						referenceErrors = Stream.concat(
							referenceErrors,
							Stream.of(
								"BucketedPartially expression is defined for scope `" + scope +
									"` but the reference is not bucketed in that scope!"
							)
						);
					}
				}
			}
		}

		if (this.isReflectedReferenceAvailable()) {
			referenceErrors = Stream.concat(referenceErrors, validateSortableAttributeCompoundAttributes());
		}

		if (
			this.isReflectedReferenceAvailable() ||
				this.attributesInheritanceBehavior == AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED &&
					ArrayUtils.isEmpty(this.attributeInheritanceFilter)
		) {
			referenceErrors = Stream.concat(
				referenceErrors,
				validateAttributes(catalogSchema, this.getAttributes())
			);
		}

		final List<String> errors = referenceErrors.map(it -> "\t" + it).toList();
		if (!errors.isEmpty()) {
			throw new InvalidSchemaMutationException(
				"Reference schema `" + this.name + "` contains validation errors:\n" + String.join("\n", errors)
			);
		}
	}

	/**
	 * Validates that every exposed sortable compound can resolve all of its attribute elements on this reference.
	 * Inheriting a compound requests that ordering; dropping it when an attribute is excluded would silently change
	 * which orderings exist. Rejecting the schema lets the user choose which attributes or compounds to inherit.
	 * This check runs only during validation with the original reference available, so construction and catalog loading
	 * can still accept intermediate or previously stored schemas. For an inherited compound the advice extends the
	 * current inheritance filter - by the missing attributes for an allow list, by the compound's name for an except
	 * list - and for a compound declared on this reference it names the compound's removal, which no filter achieves.
	 *
	 * @return validation errors for compounds whose attributes are missing
	 */
	@Nonnull
	private Stream<String> validateSortableAttributeCompoundAttributes() {
		final Set<String> attributeNames = this.getAttributes().keySet();
		return this.getSortableAttributeCompounds().values().stream().flatMap(compound -> {
			final List<String> missingAttributes = compound.getAttributeElements().stream()
				.map(SortableAttributeCompoundSchemaContract.AttributeElement::attributeName)
				.filter(attributeName -> !attributeNames.contains(attributeName))
				.distinct()
				.toList();
			if (missingAttributes.isEmpty()) {
				return Stream.empty();
			}
			final Stream<String> currentFilter = Arrays.stream(this.attributeInheritanceFilter);
			final String repair;
			if (this.getDeclaredSortableAttributeCompound(compound.getName()).isPresent()) {
				// the compound is declared on this reference, so no inheritance filter removes it
				repair = "Either inherit the missing attributes again, or remove the compound with " +
					"`withoutSortableAttributeCompound(\"" + compound.getName() + "\")`.";
			} else if (this.attributesInheritanceBehavior == AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED) {
				repair = "Either inherit the missing attributes too, for example `withAttributesInherited(" +
					quotedNames(Stream.concat(currentFilter, missingAttributes.stream())) + ")`, or exclude the " +
					"compound from that inheritance filter by leaving `" + compound.getName() + "` out of it.";
			} else {
				repair = "Either inherit the missing attributes too, or exclude the compound by name in the same " +
					"inheritance filter, for example `withAttributesInheritedExcept(" +
					quotedNames(Stream.concat(currentFilter, Stream.of(compound.getName()))) + ")`.";
			}
			return Stream.of(
				"Reflected reference `" + this.getName() + "` exposes sortable attribute compound `" +
					compound.getName() + "` but is missing its attributes: `" +
					String.join("`, `", missingAttributes) + "`. " + repair
			);
		});
	}

	/**
	 * Formats names as the argument list of an inheritance filter call, keeping the first occurrence of each.
	 *
	 * @param names the names in the order the call should list them
	 * @return the names in double quotes, separated by commas
	 */
	@Nonnull
	private static String quotedNames(@Nonnull Stream<String> names) {
		return names.distinct().map(name -> "\"" + name + "\"").collect(Collectors.joining(", "));
	}

	@Nonnull
	@Override
	public Map<String, AttributeSchemaContract> getAttributes() {
		assertAttributes();
		return super.getAttributes();
	}

	@Nonnull
	@Override
	public Optional<AttributeSchemaContract> getAttribute(@Nonnull String attributeName) {
		assertAttributes();
		return super.getAttribute(attributeName);
	}

	@Nonnull
	@Override
	public Optional<AttributeSchemaContract> getAttributeByName(@Nonnull String attributeName, @Nonnull NamingConvention namingConvention) {
		assertAttributes();
		return super.getAttributeByName(attributeName, namingConvention);
	}

	@Nonnull
	@Override
	public Map<String, SortableAttributeCompoundSchemaContract> getSortableAttributeCompounds() {
		assertAttributes();
		return super.getSortableAttributeCompounds();
	}

	@Nonnull
	@Override
	public Optional<SortableAttributeCompoundSchemaContract> getSortableAttributeCompound(@Nonnull String name) {
		assertAttributes();
		return super.getSortableAttributeCompound(name);
	}

	@Nonnull
	@Override
	public Optional<SortableAttributeCompoundSchemaContract> getSortableAttributeCompoundByName(@Nonnull String name, @Nonnull NamingConvention namingConvention) {
		assertAttributes();
		return super.getSortableAttributeCompoundByName(name, namingConvention);
	}

	@Nonnull
	@Override
	public Collection<SortableAttributeCompoundSchemaContract> getSortableAttributeCompoundsForAttribute(@Nonnull String attributeName) {
		assertAttributes();
		return super.getSortableAttributeCompoundsForAttribute(attributeName);
	}

	/**
	 * Relabels the reflected source's collection, leaving the effective metadata and binding for the catalog pass.
	 *
	 * @param newReferencedEntityType the source collection's new name
	 * @return the reflection using the new collection name
	 */
	@Nonnull
	@Override
	public ReferenceSchemaContract withUpdatedReferencedEntityType(@Nonnull String newReferencedEntityType) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			newReferencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			super.getAttributes(),
			super.getSortableAttributeCompounds(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	@Nonnull
	@Override
	public ReferenceSchemaContract withUpdatedReferencedGroupType(@Nonnull String newReferencedGroupType) {
		throw new GenericEvitaInternalError(
			"Referenced group type cannot be modified on reflected reference schema!"
		);
	}

	/**
	 * Returns a hash code consistent with {@link #equals(Object)}: derived from the own definition of the reflected
	 * reference only.
	 *
	 * @return the hash code of the own definition
	 */
	@Override
	public int hashCode() {
		int result = this.name.hashCode();
		result = 31 * result + this.searchableThroughInScopes.hashCode();
		result = 31 * result + this.searchableThroughWeight.hashCode();
		result = 31 * result + this.referencedEntityType.hashCode();
		result = 31 * result + this.reflectedReferenceName.hashCode();
		result = 31 * result + (this.descriptionInherited ? 1 : 31 + Objects.hashCode(this.description));
		result = 31 * result + (this.deprecatedInherited ? 1 : 31 + Objects.hashCode(this.deprecationNotice));
		result = 31 * result + (this.cardinalityInherited ? 1 : 31 + Objects.hashCode(this.cardinality));
		result = 31 * result + (this.indexedInherited ? 1 : 31 + Objects.hashCode(this.indexedInScopes));
		result = 31 * result + (this.indexedComponentsInherited ? 1 : 31 + Objects.hashCode(this.indexedComponentsInScopes));
		result = 31 * result + (this.facetedInherited ? 1 : 31 + Objects.hashCode(this.facetedInScopes));
		result = 31 * result + Objects.hashCode(this.facetedPartiallyInScopes);
		result = 31 * result + Objects.hashCode(this.bucketedInScopes);
		result = 31 * result + Objects.hashCode(this.bucketedPartiallyInScopes);
		result = 31 * result + this.attributesInheritanceBehavior.hashCode();
		result = 31 * result + Arrays.hashCode(this.attributeInheritanceFilter);
		result = 31 * result + getDeclaredAttributes().hashCode();
		result = 31 * result + getDeclaredSortableAttributeCompounds().hashCode();
		return result;
	}

	/**
	 * Two reflected references are equal when their own definitions are equal: the set of properties the reflected
	 * reference declares itself, which is exactly what gets persisted. A property the reference inherits is compared
	 * only by its inheritance flag, and the attributes and compounds only by their declared part. The state taken
	 * over from the original reference is not compared, because it depends on whether and to which version of the
	 * original the copy is bound: a copy read from storage is not bound at all, a copy produced by a mutation keeps
	 * the original but not the values it took from it. The original itself is identified by the referenced entity
	 * type and the reflected reference name, which are compared, and its content is a schema element of its own.
	 *
	 * Every property a mutation can change must be compared here, otherwise schema builders would drop a genuine
	 * change of it - `ReflectedReferenceSchemaTest` fails when the schema gains an unclassified field.
	 *
	 * @param o the object to compare with
	 * @return true when `o` is a reflected reference with the same own definition
	 */
	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (o == null || getClass() != o.getClass()) return false;

		final ReflectedReferenceSchema that = (ReflectedReferenceSchema) o;
		return this.name.equals(that.name) &&
			this.searchableThroughInScopes.equals(that.searchableThroughInScopes) &&
			this.searchableThroughWeight.compareTo(that.searchableThroughWeight) == 0 &&
			Objects.equals(this.nameVariants, that.nameVariants) &&
			this.referencedEntityType.equals(that.referencedEntityType) &&
			this.reflectedReferenceName.equals(that.reflectedReferenceName) &&
			this.referencedEntityTypeManaged == that.referencedEntityTypeManaged &&
			this.conflictResolutionOverride == that.conflictResolutionOverride &&
			this.descriptionInherited == that.descriptionInherited &&
			(this.descriptionInherited || Objects.equals(this.description, that.description)) &&
			this.deprecatedInherited == that.deprecatedInherited &&
			(this.deprecatedInherited || Objects.equals(this.deprecationNotice, that.deprecationNotice)) &&
			this.cardinalityInherited == that.cardinalityInherited &&
			(this.cardinalityInherited || this.cardinality == that.cardinality) &&
			this.indexedInherited == that.indexedInherited &&
			(this.indexedInherited || Objects.equals(this.indexedInScopes, that.indexedInScopes)) &&
			this.indexedComponentsInherited == that.indexedComponentsInherited &&
			(this.indexedComponentsInherited || Objects.equals(this.indexedComponentsInScopes, that.indexedComponentsInScopes)) &&
			this.facetedInherited == that.facetedInherited &&
			(this.facetedInherited || Objects.equals(this.facetedInScopes, that.facetedInScopes)) &&
			// compared always: a reference inheriting its faceting carries no expression in any valid state
			Objects.equals(this.facetedPartiallyInScopes, that.facetedPartiallyInScopes) &&
			Objects.equals(this.bucketedInScopes, that.bucketedInScopes) &&
			Objects.equals(this.bucketedPartiallyInScopes, that.bucketedPartiallyInScopes) &&
			this.attributesInheritanceBehavior == that.attributesInheritanceBehavior &&
			Arrays.equals(this.attributeInheritanceFilter, that.attributeInheritanceFilter) &&
			getDeclaredAttributes().equals(that.getDeclaredAttributes()) &&
			getDeclaredSortableAttributeCompounds().equals(that.getDeclaredSortableAttributeCompounds());
	}

	/**
	 * Returns the attribute declared on this reflected reference itself. A name inherited from the original reference
	 * yields empty, while a local attribute sharing a name the inheritance filter keeps out is returned.
	 *
	 * @param attributeName name of the attribute
	 * @return the locally declared attribute, or empty when the name is inherited or not declared at all
	 */
	@Nonnull
	public Optional<AttributeSchemaContract> getDeclaredAttribute(@Nonnull String attributeName) {
		// when attribute is inherited - return empty result
		if (this.inheritedAttributes.contains(attributeName)) {
			return Optional.empty();
		}
		return super.getAttribute(attributeName);
	}

	/**
	 * Returns the attributes declared on this reflected reference itself, without the ones inherited from the
	 * original reference. While the original reference is not bound, every attribute counts as declared.
	 *
	 * @return locally declared attributes by name
	 */
	@Nonnull
	public Map<String, AttributeSchemaContract> getDeclaredAttributes() {
		// inherited attributes are merged in only while the original reference is bound
		if (this.reflectedReference != null) {
			// this method always creates new map and is suboptimal, if it becomes bottleneck, we should memoize the product
			return intersect(
				super.getAttributes(),
				this.inheritedAttributes::contains
			);
		} else {
			return super.getAttributes();
		}
	}

	/**
	 * Returns the sortable compounds declared on this reflected reference itself, without the ones inherited from the
	 * original reference. Compounds follow the membership rule of attributes: an original compound is inherited only
	 * when the inheritance filter selects its name. While the original reference is not bound, every compound counts
	 * as declared.
	 *
	 * @return locally declared sortable compounds by name
	 */
	@Nonnull
	public Map<String, SortableAttributeCompoundSchemaContract> getDeclaredSortableAttributeCompounds() {
		// inherited compounds are merged in only while the original reference is bound
		if (this.reflectedReference != null) {
			// this method always creates new map and is suboptimal, if it becomes bottleneck, we should memoize the product
			return intersect(
				super.getSortableAttributeCompounds(),
				createCompoundInheritancePredicate(this.reflectedReference)
			);
		} else {
			return super.getSortableAttributeCompounds();
		}
	}

	/**
	 * Returns the sortable compound declared on this reflected reference itself, under the membership rule described
	 * at {@link #getDeclaredSortableAttributeCompounds()}.
	 *
	 * @param name name of the sortable compound
	 * @return the locally declared compound, or empty when the name is inherited or not declared at all
	 */
	@Nonnull
	public Optional<SortableAttributeCompoundSchemaContract> getDeclaredSortableAttributeCompound(@Nonnull String name) {
		// when sortable attribute compound is inherited - return empty result
		if (this.reflectedReference != null && createCompoundInheritancePredicate(this.reflectedReference).test(name)) {
			return Optional.empty();
		}
		return super.getSortableAttributeCompound(name);
	}

	@Override
	@Nonnull
	public ReflectedReferenceSchema withSearchableThrough(
		@Nonnull Map<Scope, ReferenceSearchMode> modes, @Nonnull BigDecimal weight
	) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			modes, weight
		);
	}

	/**
	 * Identifies the sortable compounds of the original reference this reference inherits under its own inheritance
	 * settings.
	 *
	 * @param originalReference the bound original reference
	 * @return predicate matching inherited compound names
	 */
	@Nonnull
	private Predicate<String> createCompoundInheritancePredicate(@Nonnull ReferenceSchemaContract originalReference) {
		return createInheritancePredicate(
			originalReference.getSortableAttributeCompounds(), this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter
		);
	}

	/**
	 * Checks an inherited compound rename against this reflected reference's own declarations. The source
	 * mutation checks the source namespace. The inheritance filter determines whether the reflection will
	 * expose the renamed compound. It compares compounds only: a clash with an attribute is judged on the finished
	 * schema when a session applies the update.
	 *
	 * @param source the current source reference
	 * @param compound the renamed source compound, already under its new name
	 * @throws InvalidSchemaMutationException when the destination or a variant conflicts on this reflection
	 */
	public void verifyCompoundRenameAgainstInheritance(
		@Nonnull ReferenceSchemaContract source,
		@Nonnull SortableAttributeCompoundSchemaContract compound
	) {
		if (!createCompoundInheritancePredicate(source).test(compound.getName())) {
			return;
		}
		final Map<String, SortableAttributeCompoundSchemaContract> compounds = getDeclaredSortableAttributeCompounds();
		final String destination = compound.getName();
		final String message = "Cannot use sortable attribute compound rename destination `" + destination +
			"` on reflected reference `" + this.name + "`";
		if (compounds.containsKey(destination)) {
			throw new InvalidSchemaMutationException(message + " because the name is already in use.");
		}
		InternalSchemaBuilderHelper.checkNamesAreUniqueInAllNamingConventions(
			compounds.values().stream(),
			compound,
			(it, variant) -> new InvalidSchemaMutationException(
				message + " because `" + it.getName() + "` has the same name `" + variant.getValue() +
					"` in `" + variant.getKey() + "` convention."
			)
		);
	}

	/**
	 * Creates a copy of this instance with different settings for:
	 *
	 * @param name new value of name property
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withName(@Nonnull String name) {
		ClassifierUtils.validateClassifierFormat(ClassifierType.ENTITY, name);
		return new ReflectedReferenceSchema(
			name,
			NamingConvention.generate(name),
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different settings for:
	 *
	 * @param description new value of description property
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withDescription(@Nullable String description) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			description == null,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different settings for:
	 *
	 * @param deprecationNotice new value of deprecation notice property
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withDeprecationNotice(@Nullable String deprecationNotice) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			deprecationNotice == null,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different settings for:
	 *
	 * @param cardinality new value of cardinality property
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withCardinality(@Nullable Cardinality cardinality) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			cardinality == null,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Extracts local sortable compounds from the merged schema for copy methods. A same-named original compound is
	 * inherited only when selected by the inheritance filter.
	 *
	 * @return sortable compounds declared on this reference
	 */
	@Nonnull
	private Map<String, SortableAttributeCompoundSchemaContract> collectAttributeCompoundSchemas() {
		return getDeclaredSortableAttributeCompounds();
	}

	/**
	 * Extracts local attributes from the merged schema for copy methods. A same-named original attribute is inherited
	 * only when selected by the inheritance filter.
	 *
	 * @return attributes declared on this reference
	 */
	@Nonnull
	private Map<String, AttributeSchemaContract> collectAttributeSchemas() {
		return getDeclaredAttributes();
	}

	/**
	 * Creates a copy of this instance with different settings for indexed property. The NULL value has specific meaning.
	 * It means that the indexed property is inherited from the reflected reference. Empty array means that the reflected
	 * reference is not indexed.
	 *
	 * When the scopes become inherited and the reflected reference is already bound, they are resolved from it right
	 * away, exactly as {@link #withReferencedSchema(ReferenceSchemaContract)} would. Left unresolved, the copy would
	 * report no indexed scope at all, and whatever judges the scopes it is indexed in against the scopes it was
	 * indexed in before - {@link #withDefaultComponentsInUncoveredScopes} and
	 * {@link #withReferencedSchemaAfterSchemaChange} - would miss every scope it keeps.
	 *
	 * @param indexedInScopes new value of indexed property
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withIndexed(@Nullable ScopedReferenceIndexType[] indexedInScopes) {
		final ReferenceSchemaContract theReflectedReference = this.reflectedReference;
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			indexedInScopes == null ?
				(
					theReflectedReference == null ?
						null :
						Arrays.stream(Scope.values())
							.filter(theReflectedReference::isIndexedInScope)
							.collect(
								Collectors.toMap(
									Function.identity(),
									theReflectedReference::getReferenceIndexType,
									(existing, replacement) -> existing,
									() -> new EnumMap<>(Scope.class)
								)
							)
				) :
				Arrays.stream(indexedInScopes)
					.collect(
						Collectors.toMap(
							ScopedReferenceIndexType::scope,
							ScopedReferenceIndexType::indexType,
							(existing, replacement) -> {
								throw new GenericEvitaInternalError("Unexpected duplicate key!");
							},
							() -> new EnumMap<>(Scope.class)
						)
					),
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			indexedInScopes == null,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different settings for indexed components property.
	 * The NULL value has specific meaning. It means that the indexed components property is inherited
	 * from the reflected reference.
	 *
	 * @param indexedComponentsInScopes new value of indexed components property
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withIndexedComponents(
		@Nullable ScopedReferenceIndexedComponents[] indexedComponentsInScopes
	) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			indexedComponentsInScopes == null ?
				null :
				ReferenceSchema.toIndexedComponentsEnumMap(indexedComponentsInScopes),
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			indexedComponentsInScopes == null,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different settings for faceted property. The NULL value has specific meaning.
	 * It means that the faceted property is inherited from the reflected reference. Empty array means that the reflected
	 * reference is not faceted.
	 *
	 * @param facetedInScopes new value of faceted property
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withFaceted(@Nullable Scope[] facetedInScopes) {
		final Set<Scope> newFacetedScopes = facetedInScopes == null ?
			null : ArrayUtils.toEnumSet(Scope.class, facetedInScopes);
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			newFacetedScopes,
			facetedInScopes == null ?
				Collections.emptyMap() :
				filterFacetedPartiallyForScopes(this.facetedPartiallyInScopes, newFacetedScopes),
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			facetedInScopes == null,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different facetedPartially expressions.
	 *
	 * @param facetedPartiallyInScopes new facetedPartially expressions per scope
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchema withFacetedPartially(
		@Nonnull Map<Scope, Expression> facetedPartiallyInScopes
	) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different bucketed histogram definitions.
	 * A null value means clearing all bucketed definitions (empty map).
	 *
	 * @param bucketedInScopes new bucketed histogram definitions per scope, or null to clear
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withBucketed(
		@Nullable Map<Scope, Map<String, HistogramIndexDefinition>> bucketedInScopes
	) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			bucketedInScopes == null ? Collections.emptyMap() : bucketedInScopes,
			bucketedInScopes == null ? Collections.emptyMap() : this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different bucketedPartially expressions.
	 *
	 * @param bucketedPartiallyInScopes new bucketedPartially expressions per scope
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchema withBucketedPartially(
		@Nonnull Map<Scope, Expression> bucketedPartiallyInScopes
	) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different settings for:
	 *
	 * @param inheritanceBehavior        attribute inheritance property
	 * @param attributeInheritanceFilter set of attributes inherited / excluded from inheritance
	 * @return copy of the schema with applied changes
	 * @throws InvalidSchemaMutationException when the reference is bound and the new settings would inherit a name
	 *                                        it declares locally, as an attribute or a sortable compound
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withAttributeInheritance(
		@Nonnull AttributeInheritanceBehavior inheritanceBehavior,
		@Nonnull String... attributeInheritanceFilter
	) {
		this.assertNoLocalInheritanceClash(inheritanceBehavior, attributeInheritanceFilter);
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			inheritanceBehavior,
			attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Refuses inheritance that would replace a local definition with an original definition of the same name.
	 * The two definitions have independently stored values: replacing the local schema would leave those values
	 * divergent and change query answers when the bidirectional rewriter starts using the original side.
	 * This refusal applies even when no data exists. An unbound reference has no original maps to compare and passes
	 * unchecked; a clash surfacing once it is bound trips the premise assertion in `union`, not this refusal.
	 *
	 * @param inheritanceBehavior requested inheritance behavior
	 * @param inheritanceFilter requested included or excluded names
	 * @throws InvalidSchemaMutationException if an actual original attribute or compound would replace a local one
	 */
	private void assertNoLocalInheritanceClash(
		@Nonnull AttributeInheritanceBehavior inheritanceBehavior, @Nonnull String[] inheritanceFilter
	) {
		if (this.reflectedReference == null) {
			return;
		}
		final Predicate<String> inheritedAttribute = createInheritancePredicate(
			this.reflectedReference.getAttributes(), inheritanceBehavior, inheritanceFilter
		);
		final Predicate<String> inheritedCompound = createInheritancePredicate(
			this.reflectedReference.getSortableAttributeCompounds(), inheritanceBehavior, inheritanceFilter
		);
		final String clashingNames = Stream.concat(
			this.getDeclaredAttributes().keySet().stream().filter(inheritedAttribute),
			this.getDeclaredSortableAttributeCompounds().keySet().stream().filter(inheritedCompound)
		).distinct().sorted().map(name -> "`" + name + "`").collect(Collectors.joining(", "));
		Assert.isTrue(
			clashingNames.isEmpty(),
			() -> new InvalidSchemaMutationException(
				"Cannot change attribute inheritance of reflected reference `" + this.name + "` in entity `" +
					this.reflectedReference.getReferencedEntityType() + "`: locally declared names " + clashingNames +
					" would be inherited. Remove or rename the local declaration first, or keep the name " +
					"excluded from inheritance."
			)
		);
	}

	/**
	 * Creates a copy of this instance with different settings for:
	 *
	 * @param newlyDeclaredAttributes new set of attributes declared on reflected reference itself
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withDeclaredAttributes(
		@Nonnull Map<String, AttributeSchemaContract> newlyDeclaredAttributes
	) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			this.reflectedReference == null ?
				newlyDeclaredAttributes :
				union(
					newlyDeclaredAttributes,
					invertNecessaryAttributeTypes(this.reflectedReference.getAttributes()),
					this.attributesInheritanceBehavior,
					this.attributeInheritanceFilter
				),
			collectAttributeCompoundSchemas(),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Creates a copy of this instance with different settings for:
	 *
	 * @param newlyDeclaredSortableAttributeCompounds new set of sortable attribute compounds declared on reflected reference itself
	 * @return copy of the schema with applied changes
	 */
	@Nonnull
	public ReflectedReferenceSchemaContract withDeclaredSortableAttributeCompounds(
		@Nonnull Map<String, SortableAttributeCompoundSchemaContract> newlyDeclaredSortableAttributeCompounds
	) {
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.description,
			this.deprecationNotice,
			this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			this.referencedGroupType,
			this.groupTypeNameVariants,
			this.referencedGroupTypeManaged,
			this.reflectedReferenceName,
			this.indexedInScopes,
			this.indexedComponentsInScopes,
			this.facetedInScopes,
			this.facetedPartiallyInScopes,
			this.bucketedInScopes,
			this.bucketedPartiallyInScopes,
			collectAttributeSchemas(),
			this.reflectedReference == null ?
				newlyDeclaredSortableAttributeCompounds :
				union(
					newlyDeclaredSortableAttributeCompounds,
					this.reflectedReference.getSortableAttributeCompounds(),
					this.attributesInheritanceBehavior,
					this.attributeInheritanceFilter
				),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			this.reflectedReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Binds this reflected reference to the reference it reflects - exactly like
	 * {@link #withReferencedSchema(ReferenceSchemaContract)} - and fills the default component set into every scope
	 * that becomes indexed through this binding while the explicit components of this reference do not cover it.
	 *
	 * **Use it on schema-change paths only** - when this reference, or the reference it reflects, has just been
	 * changed. A reflected reference with inherited scopes and explicit components otherwise picks up a newly indexed
	 * scope from the reference it reflects with no component for it, and such a scope builds no index at all: it
	 * reports itself indexed while nothing written to it is ever indexed.
	 *
	 * **Catalog load must keep calling {@link #withReferencedSchema(ReferenceSchemaContract)}.** A stored reference
	 * that already carries such a scope never indexed anything there, so filling it would make the scope claim
	 * {@link ReferenceIndexedComponents#REFERENCED_ENTITY} over indexes that were never built - silencing both the
	 * schema rule in {@link #validate} and the query guard, which exist precisely to refuse that scope loudly. For the
	 * same reason only scopes that were **not** indexed before this binding are eligible: a scope this reference was
	 * already indexed in keeps whatever it stored, so an unrelated change to the reflected reference cannot quietly
	 * turn a stored empty scope into one that looks healthy. A reference that was not bound yet has no previous scopes,
	 * so every scope counts as newly indexed.
	 *
	 * @param originalReference the schema this schema reflects
	 * @return copy of the schema bound to `originalReference`, with default components in the newly indexed scopes
	 */
	@Nonnull
	public ReflectedReferenceSchema withReferencedSchemaAfterSchemaChange(
		@Nonnull ReferenceSchemaContract originalReference
	) {
		final EnumSet<Scope> previouslyIndexed = EnumSet.noneOf(Scope.class);
		if (this.reflectedReference != null) {
			for (Entry<Scope, ReferenceIndexType> entry : this.indexedInScopes.entrySet()) {
				if (entry.getValue() != ReferenceIndexType.NONE) {
					previouslyIndexed.add(entry.getKey());
				}
			}
		}
		return withReferencedSchema(originalReference)
			.withDefaultComponentsInScopes(scope -> !previouslyIndexed.contains(scope));
	}

	/**
	 * Fills the default component set into every indexed scope that the explicit components of this reference leave
	 * uncovered or empty - the reflected counterpart of {@link ReferenceSchema#withDefaultsForUncoveredScopes} - except
	 * the scopes `previousSchema` was already indexed in with no component at all
	 * (see {@link ReferenceSchema#mayDefaultComponentsInScope}).
	 *
	 * Meant for a mutation that changes the indexing of this very reference, where the caller has asked for the
	 * scopes and components it gets. See {@link #withReferencedSchemaAfterSchemaChange} for why nothing that runs
	 * on catalog load may call it.
	 *
	 * @param previousSchema this reference as it was before the mutation
	 * @return the same instance when nothing had to be filled in, otherwise a completed copy
	 */
	@Nonnull
	public ReflectedReferenceSchema withDefaultComponentsInUncoveredScopes(
		@Nonnull ReferenceSchemaContract previousSchema
	) {
		return withDefaultComponentsInScopes(scope -> ReferenceSchema.mayDefaultComponentsInScope(previousSchema, scope));
	}

	/**
	 * Fills the default component set into every indexed scope accepted by `eligible` that the explicit components
	 * leave uncovered or empty. Inherited components are left alone - they resolve through the reflected reference -
	 * and so are explicit components whose indexed scopes are inherited from a reflected reference that is not bound
	 * yet, because those scopes are unknown until it is.
	 *
	 * @param eligible decides which indexed scopes may be filled
	 * @return the same instance when nothing had to be filled in, otherwise a completed copy
	 */
	@Nonnull
	private ReflectedReferenceSchema withDefaultComponentsInScopes(@Nonnull Predicate<Scope> eligible) {
		if (this.indexedComponentsInherited || (this.indexedInherited && this.reflectedReference == null)) {
			return this;
		}
		EnumMap<Scope, Set<ReferenceIndexedComponents>> completed = null;
		for (Entry<Scope, ReferenceIndexType> entry : this.indexedInScopes.entrySet()) {
			final Scope scope = entry.getKey();
			if (entry.getValue() == ReferenceIndexType.NONE || !eligible.test(scope)) {
				continue;
			}
			final Set<ReferenceIndexedComponents> declared = this.indexedComponentsInScopes.get(scope);
			if (declared != null && !declared.isEmpty()) {
				continue;
			}
			if (completed == null) {
				completed = new EnumMap<>(Scope.class);
				completed.putAll(this.indexedComponentsInScopes);
			}
			completed.put(scope, Collections.unmodifiableSet(EnumSet.of(ReferenceIndexedComponents.REFERENCED_ENTITY)));
		}
		if (completed == null) {
			return this;
		}
		final ScopedReferenceIndexedComponents[] completedArray =
			new ScopedReferenceIndexedComponents[completed.size()];
		int i = 0;
		for (Entry<Scope, Set<ReferenceIndexedComponents>> entry : completed.entrySet()) {
			completedArray[i++] = new ScopedReferenceIndexedComponents(
				entry.getKey(), entry.getValue().toArray(ReferenceIndexedComponents.EMPTY)
			);
		}
		return (ReflectedReferenceSchema) withIndexedComponents(completedArray);
	}

	/**
	 * Resolves the values inherited from the source reference. The source supplies all group metadata.
	 *
	 * @param originalReference the schema this schema reflects
	 * @return the copy bound to the source reference
	 * @throws InvalidSchemaMutationException when the source is indexed in no scope, when the resolved scope settings
	 *                                        are inconsistent, or when the reflection would inherit faceting from a
	 *                                        source that declares partial faceting expressions
	 */
	@Nonnull
	public ReflectedReferenceSchema withReferencedSchema(@Nonnull ReferenceSchemaContract originalReference) {
		Assert.isTrue(
			Arrays.stream(Scope.values()).anyMatch(originalReference::isIndexedInScope),
			() -> new InvalidSchemaMutationException(
				"Referenced reference `" + originalReference.getName() +
					"` must be indexed in order to propagate changes to reflected reference `" + getName() + "`!"
			)
		);
		final Map<Scope, ReferenceIndexType> indexedScopes = this.indexedInherited ?
			Arrays.stream(Scope.values())
				.filter(originalReference::isIndexedInScope)
				.collect(Collectors.toMap(
					scope -> scope,
					originalReference::getReferenceIndexType,
					(existing, replacement) -> existing,
					() -> new EnumMap<>(Scope.class)
				)) :
			this.indexedInScopes;
		final Map<Scope, Set<ReferenceIndexedComponents>> indexedComponents = this.indexedComponentsInherited
			? originalReference.getIndexedComponentsInScopes()
			: this.indexedComponentsInScopes;
		final Set<Scope> facetedScopes = this.facetedInherited ?
			Arrays.stream(Scope.values())
				.filter(originalReference::isFacetedInScope)
				.collect(Collectors.toCollection(() -> EnumSet.noneOf(Scope.class))) :
			this.facetedInScopes;
		// bucketed is always explicit for reflected references (not inherited)
		final Map<Scope, Map<String, HistogramIndexDefinition>> resolvedBucketed = this.bucketedInScopes;
		validateScopeSettings(facetedScopes, resolvedBucketed, indexedScopes, indexedComponents);
		Assert.isTrue(
			!this.facetedInherited || originalReference.getFacetedPartiallyInScopes().isEmpty(),
			() -> new InvalidSchemaMutationException(
				"Reflected reference `" + getName() + "` cannot inherit faceted settings " +
					"from source reference `" + originalReference.getName() + "` because " +
					"the source defines facetedPartially expressions containing " +
					"direction-specific paths (e.g. `$reference.referencedEntity`) that " +
					"resolve to the wrong entity type in the reflected direction. " +
					"Define explicit faceted/facetedPartially settings on the reflected " +
					"reference instead."
			)
		);

		final boolean managedGroup = originalReference.isReferencedGroupTypeManaged();
		final Map<NamingConvention, String> groupNameVariants = managedGroup ?
			Map.of() :
			originalReference.getGroupTypeNameVariants(groupType -> {
				throw new GenericEvitaInternalError("Unmanaged group names must come from the reference schema.");
			});
		return new ReflectedReferenceSchema(
			this.name,
			this.nameVariants,
			this.descriptionInherited ? originalReference.getDescription() : this.description,
			this.deprecatedInherited ? originalReference.getDeprecationNotice() : this.deprecationNotice,
			this.cardinalityInherited ? originalReference.getCardinality() : this.cardinality,
			this.referencedEntityType,
			this.entityTypeNameVariants,
			originalReference.getReferencedGroupType(),
			groupNameVariants,
			managedGroup,
			this.reflectedReferenceName,
			indexedScopes,
			indexedComponents,
			facetedScopes,
			this.facetedInherited ?
				originalReference.getFacetedPartiallyInScopes() :
				this.facetedPartiallyInScopes,
			resolvedBucketed,
			this.bucketedPartiallyInScopes,
			this.reflectedReference == null ?
				// when reflected reference is not present, only attributes unique for reflected ones are present
				union(
					super.getAttributes(),
					invertNecessaryAttributeTypes(originalReference.getAttributes()),
					this.attributesInheritanceBehavior,
					this.attributeInheritanceFilter
				) :
				// if the reflected reference is present, attributes are merged using union function and we need to
				// filter them out to leave attributes added on the reflected reference only
				union(
					this.getDeclaredAttributes(),
					invertNecessaryAttributeTypes(originalReference.getAttributes()),
					this.attributesInheritanceBehavior,
					this.attributeInheritanceFilter
				),
			this.reflectedReference == null ?
				// when reflected reference is not present, only attributes unique for reflected ones are present
				union(
					super.getSortableAttributeCompounds(),
					originalReference.getSortableAttributeCompounds(),
					this.attributesInheritanceBehavior,
					this.attributeInheritanceFilter
				) :
				// if the reflected reference is present, attributes are merged using union function and we need to
				// filter them out to leave attributes added on the reflected reference only
				union(
					this.getDeclaredSortableAttributeCompounds(),
					originalReference.getSortableAttributeCompounds(),
					this.attributesInheritanceBehavior,
					this.attributeInheritanceFilter
				),
			this.descriptionInherited,
			this.deprecatedInherited,
			this.cardinalityInherited,
			this.indexedInherited,
			this.indexedComponentsInherited,
			this.facetedInherited,
			this.attributesInheritanceBehavior,
			this.attributeInheritanceFilter,
			originalReference,
			this.searchableThroughInScopes, this.searchableThroughWeight
		);
	}

	/**
	 * Retrieves the set of inherited attributes from the original reference. When the reflected reference is not available,
	 * the set is empty.
	 *
	 * @return a set containing the names of inherited attributes
	 */
	@Nonnull
	public Set<String> getInheritedAttributes() {
		return this.inheritedAttributes;
	}

	/**
	 * We validate only attributes that are not inherited from the original reference. When attributes are inherited,
	 * we don't control their indexing / faceting settings - they are controlled by the original reference schema.
	 * But we still allow the reference to be non-indexed and then the index is not present on the reflected reference
	 * either. We enforce reference to be indexed only when there is new explicitly defined attribute that needs indexing.
	 * Searchability is the exception: {@link ReferenceSchema#validateAttributes} checks it for inherited attributes
	 * too, because fulltext data is written for a searchable attribute whether the reference is indexed or not.
	 *
	 * @param attributeSchema the attribute schema contract to be checked for validation
	 * @return true if the attribute should be validated, false otherwise
	 */
	@Override
	protected boolean shouldValidate(@Nonnull AttributeSchemaContract attributeSchema) {
		return !this.inheritedAttributes.contains(attributeSchema.getName());
	}

	/**
	 * Filters the given facetedPartially map to only retain entries whose scope is present in the
	 * provided set of faceted scopes.
	 *
	 * @param facetedPartially the original map of faceted partially expressions per scope
	 * @param facetedScopes    the set of scopes to retain
	 * @return a new map containing only entries whose scope is in facetedScopes
	 */
	@Nonnull
	private static Map<Scope, Expression> filterFacetedPartiallyForScopes(
		@Nonnull Map<Scope, Expression> facetedPartially,
		@Nonnull Set<Scope> facetedScopes
	) {
		if (facetedPartially.isEmpty()) {
			return Collections.emptyMap();
		}
		final EnumMap<Scope, Expression> result = new EnumMap<>(Scope.class);
		for (Entry<Scope, Expression> entry : facetedPartially.entrySet()) {
			if (facetedScopes.contains(entry.getKey())) {
				result.put(entry.getKey(), entry.getValue());
			}
		}
		return result.isEmpty() ? Collections.emptyMap() : result;
	}

	/**
	 * Verifies that the attributes of the reflected reference are available.
	 */
	private void assertAttributes() {
		Assert.isTrue(
			(this.attributesInheritanceBehavior == AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED && ArrayUtils.isEmpty(this.attributeInheritanceFilter))
				|| this.reflectedReference != null,
			"Attributes of the reflected reference are inherited from the target reference, but the reflected reference is not available!"
		);
	}
}
