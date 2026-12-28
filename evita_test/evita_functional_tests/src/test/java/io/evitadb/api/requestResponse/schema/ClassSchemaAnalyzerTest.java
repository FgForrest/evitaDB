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

package io.evitadb.api.requestResponse.schema;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SchemaPostProcessorCapturingResult;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.SchemaClassInvalidException;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.requestResponse.schema.CatalogSchemaEditor.CatalogSchemaBuilder;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.builder.InternalCatalogSchemaBuilder;
import io.evitadb.api.requestResponse.schema.dto.EntityAttributeSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.GlobalAttributeSchema;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.mutation.conflict.GranularConflictPolicy;
import io.evitadb.api.requestResponse.schema.FulltextAnalyzerSchemaContract;
import io.evitadb.api.requestResponse.schema.model.evolution.GetterBasedEntityFulltextFieldSettings;
import io.evitadb.api.requestResponse.schema.model.*;
import io.evitadb.api.requestResponse.schema.model.evolution.*;
import io.evitadb.api.requestResponse.schema.mutation.EntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.ReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.ReferenceSchemaMutator.ConsistencyChecks;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.CreateAssociatedDataSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.SetAssociatedDataSchemaLocalizedMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.SetAssociatedDataSchemaNullableMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaDefaultValueMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.RemoveAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaFilterableMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaLocalizedMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaNullableMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaAcceleratedMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaRepresentativeMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaSearchableMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaSortableMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaUniqueMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedBucketedPartially;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedFacetedPartially;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedHistogramIndexDefinition;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaFacetedMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.CreateSortableAttributeCompoundSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.ReflectionLookup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.Serializable;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Currency;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;

import static java.math.BigDecimal.valueOf;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.*;

/**
 * This test verifies contract of {@link ClassSchemaAnalyzer}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@DisplayName("Class schema analyzer")
@Tag(CONTRACT)
@Tag(SCHEMA)
class ClassSchemaAnalyzerTest implements EvitaTestSupport {
	public static final String ATTRIBUTE_DCODE = "code";
	public static final String ATTRIBUTE_NAME = "name";
	public static final String ATTRIBUTE_EAN = "ean";
	public static final String ATTRIBUTE_QUANTITY = "quantity";

	private TestPaths paths;
	private Evita evita;

	private static void assertAttribute(
		@Nonnull AttributeSchemaProvider<?> attributeSchemaProvider,
		@Nonnull String attributeName,
		@Nullable String description,
		@Nullable String deprecation,
		@Nonnull Class<?> expectedType,
		boolean global,
		boolean globallyUnique,
		boolean unique,
		boolean filterable,
		boolean sortable,
		boolean localized,
		boolean nullable,
		boolean representative
	) {
		final AttributeSchemaContract attributeSchema = attributeSchemaProvider
			.getAttribute(attributeName)
			.orElseThrow();

		if (description == null) {
			assertNull(attributeSchema.getDescription());
		} else {
			assertEquals(description, attributeSchema.getDescription());
		}
		if (deprecation == null) {
			assertNull(attributeSchema.getDeprecationNotice());
		} else {
			assertEquals(deprecation, attributeSchema.getDeprecationNotice());
		}
		assertSame(expectedType, attributeSchema.getType());
		if (global) {
			assertInstanceOf(GlobalAttributeSchema.class, attributeSchema);
		}
		if (globallyUnique) {
			assertInstanceOf(GlobalAttributeSchema.class, attributeSchema);
			assertTrue(((GlobalAttributeSchema) attributeSchema).isUniqueGlobally());
		}
		assertEquals(
			unique, attributeSchema.isUnique(), "Attribute `" + attributeName + "` is expected to be " + (unique ?
				"" :
				"not") + " unique, but it " + (unique ? "is not" : "is") + "."
		);
		assertEquals(
			filterable, attributeSchema.isFilterable(), "Attribute `" + attributeName + "` is expected to be " + (
				filterable ?
					"" :
					"not") + " filterable, but it " + (filterable ? "is not" : "is") + "."
		);
		assertEquals(
			sortable, attributeSchema.isSortable(), "Attribute `" + attributeName + "` is expected to be " + (sortable ?
				"" :
				"not") + " sortable, but it " + (sortable ? "is not" : "is") + "."
		);
		assertEquals(
			localized, attributeSchema.isLocalized(), "Attribute `" + attributeName + "` is expected to be " + (
				localized ?
					"" :
					"not") + "localized, but it " + (localized ? "is not" : "is") + "."
		);
		assertEquals(
			nullable, attributeSchema.isNullable(), "Attribute `" + attributeName + "` is expected to be " + (nullable ?
				"" :
				"not") + " nullable, but it " + (nullable ? "is not" : "is") + "."
		);
		if (attributeSchema instanceof EntityAttributeSchema entityAttributeSchema) {
			assertEquals(
				representative,
				entityAttributeSchema.isRepresentative(),
				"Attribute `" + attributeName + "` is expected to be " + (nullable ?
					"" :
					"not") + " representative, but it " + (nullable ? "is not" : "is") + "."
			);
		}
	}

	private static void assertAssociatedData(
		@Nonnull EntitySchemaContract entitySchemaContract,
		@Nonnull String associatedDataName,
		@Nullable String description,
		@Nullable String deprecation,
		@Nonnull Class<ComplexDataObject> expectedType,
		boolean localized,
		boolean nullable
	) {
		final AssociatedDataSchemaContract associatedData = entitySchemaContract.getAssociatedData(associatedDataName)
			.orElseThrow();

		if (description == null) {
			assertNull(associatedData.getDescription());
		} else {
			assertEquals(description, associatedData.getDescription());
		}
		if (deprecation == null) {
			assertNull(associatedData.getDeprecationNotice());
		} else {
			assertEquals(deprecation, associatedData.getDeprecationNotice());
		}
		assertSame(
			expectedType, associatedData.getType(),
			"Associated data `" + associatedDataName + "` is expected to be `" + expectedType + "`, but is `" + associatedData.getType() + "`."
		);
		assertEquals(
			localized, associatedData.isLocalized(),
			"Associated data `" + associatedDataName + "` is expected to be " + (localized ?
				"" :
				"not") + "localized, but it " + (localized ? "is not" : "is") + "."
		);
		assertEquals(
			nullable, associatedData.isNullable(), "Associated data `" + associatedDataName + "` is expected to be " + (
				nullable ?
					"" :
					"not") + " nullable, but it " + (nullable ? "is not" : "is") + "."
		);
	}

	private static void assertReference(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String name,
		@Nullable String description,
		@Nullable String deprecation,
		@Nonnull Cardinality cardinality,
		boolean referencedEntityTypeManaged,
		@Nonnull String entityType,
		boolean referencedGroupTypeManaged,
		@Nonnull String groupEntityType,
		boolean faceted,
		boolean indexed
	) {
		assertEquals(name, referenceSchema.getName());
		if (description == null) {
			assertNull(referenceSchema.getDescription());
		} else {
			assertEquals(description, referenceSchema.getDescription());
		}
		if (deprecation == null) {
			assertNull(referenceSchema.getDeprecationNotice());
		} else {
			assertEquals(deprecation, referenceSchema.getDeprecationNotice());
		}
		assertEquals(cardinality, referenceSchema.getCardinality());
		assertEquals(entityType, referenceSchema.getReferencedEntityType());
		assertEquals(referencedEntityTypeManaged, referenceSchema.isReferencedEntityTypeManaged());
		assertEquals(groupEntityType, referenceSchema.getReferencedGroupType());
		assertEquals(referencedGroupTypeManaged, referenceSchema.isReferencedGroupTypeManaged());
		assertEquals(
			faceted, referenceSchema.isFaceted(),
			"Attribute `" + name + "` is expected to be " + (faceted ? "" : "not") + " faceted, but it " + (faceted ?
				"is not" :
				"is") + "."
		);
		assertEquals(
			indexed, referenceSchema.isIndexed(),
			"Attribute `" + name + "` is expected to be " + (indexed ? "" : "not") + " indexed, but it " + (indexed ?
				"is not" :
				"is") + "."
		);
	}

	@SafeVarargs
	private static <T> void assertSetEquals(Set<T> actualValues, T... expectedValues) {
		assertEquals(expectedValues.length, actualValues.size());
		for (T expectedValue : expectedValues) {
			assertTrue(actualValues.contains(expectedValue), "Expected value not found: " + expectedValue);
		}
	}

	private static void assertReflectedReference(
		@Nonnull ReflectedReferenceSchemaContract referenceSchema,
		@Nonnull String name,
		@Nullable String description,
		@Nullable String deprecation,
		@Nonnull Cardinality cardinality,
		@Nonnull String entityType,
		boolean referencedGroupTypeManaged,
		@Nonnull String groupEntityType,
		boolean faceted,
		boolean indexed
	) {
		assertEquals(name, referenceSchema.getName());
		if (description == null) {
			assertNull(referenceSchema.getDescription());
		} else {
			assertEquals(description, referenceSchema.getDescription());
		}
		if (deprecation == null) {
			assertNull(referenceSchema.getDeprecationNotice());
		} else {
			assertEquals(deprecation, referenceSchema.getDeprecationNotice());
		}
		assertEquals(cardinality, referenceSchema.getCardinality());
		assertEquals(entityType, referenceSchema.getReferencedEntityType());
		assertEquals(groupEntityType, referenceSchema.getReferencedGroupType());
		assertEquals(referencedGroupTypeManaged, referenceSchema.isReferencedGroupTypeManaged());
		assertEquals(
			faceted, referenceSchema.isFaceted(),
			"Attribute `" + name + "` is expected to be " + (faceted ? "" : "not") + " faceted, but it " + (faceted ?
				"is not" :
				"is") + "."
		);
		assertEquals(
			indexed, referenceSchema.isIndexed(),
			"Attribute `" + name + "` is expected to be " + (indexed ? "" : "not") + " indexed, but it " + (indexed ?
				"is not" :
				"is") + "."
		);
	}

	private static void assertEvolutionMode(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull EvolutionMode... expectedEvolutionModes
	) {
		final Set<EvolutionMode> evolutionMode = entitySchema.getEvolutionMode();
		assertEquals(expectedEvolutionModes.length, evolutionMode.size());
		for (EvolutionMode expectedEvolutionMode : expectedEvolutionModes) {
			assertTrue(evolutionMode.contains(expectedEvolutionMode));
		}
	}

	private static void assertSortableAttributeCompound(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull String compoundName,
		@Nullable String description,
		@Nullable String deprecation,
		@Nonnull Scope[] indexedScopes,
		@Nonnull AttributeElement[] attributeElements
	) {
		final SortableAttributeCompoundSchemaContract compound = entitySchema.getSortableAttributeCompound(compoundName)
			.orElseThrow();

		if (description == null) {
			assertNull(compound.getDescription());
		} else {
			assertEquals(description, compound.getDescription());
		}
		if (deprecation == null) {
			assertNull(compound.getDeprecationNotice());
		} else {
			assertEquals(deprecation, compound.getDeprecationNotice());
		}

		for (Scope scope : Scope.values()) {
			boolean shouldBeIndexed = false;
			for (Scope indexedScope : indexedScopes) {
				if (scope == indexedScope) {
					shouldBeIndexed = true;
					break;
				}
			}
			assertEquals(
				shouldBeIndexed, compound.isIndexedInScope(scope),
				"Compound `" + compoundName + "` is expected to be " + (shouldBeIndexed ? "" : "not") +
					" indexed in scope " + scope + ", but it " + (shouldBeIndexed ? "is not" : "is") + "."
			);
		}

		assertEquals(attributeElements.length, compound.getAttributeElements().size());
		for (int i = 0; i < attributeElements.length; i++) {
			final AttributeElement expectedElement = attributeElements[i];
			final AttributeElement actualElement = compound.getAttributeElements().get(i);

			assertEquals(expectedElement.attributeName(), actualElement.attributeName());
			assertEquals(expectedElement.direction(), actualElement.direction());
			assertEquals(expectedElement.behaviour(), actualElement.behaviour());
		}
	}

	private static void assertSortableAttributeCompound(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String compoundName,
		@Nullable String description,
		@Nullable String deprecation,
		@Nonnull Scope[] indexedScopes,
		@Nonnull AttributeElement[] attributeElements
	) {
		final SortableAttributeCompoundSchemaContract compound = referenceSchema.getSortableAttributeCompound(
				compoundName)
			.orElseThrow();

		if (description == null) {
			assertNull(compound.getDescription());
		} else {
			assertEquals(description, compound.getDescription());
		}
		if (deprecation == null) {
			assertNull(compound.getDeprecationNotice());
		} else {
			assertEquals(deprecation, compound.getDeprecationNotice());
		}

		for (Scope scope : Scope.values()) {
			boolean shouldBeIndexed = false;
			for (Scope indexedScope : indexedScopes) {
				if (scope == indexedScope) {
					shouldBeIndexed = true;
					break;
				}
			}
			assertEquals(
				shouldBeIndexed, compound.isIndexedInScope(scope),
				"Compound `" + compoundName + "` is expected to be " + (shouldBeIndexed ? "" : "not") +
					" indexed in scope " + scope + ", but it " + (shouldBeIndexed ? "is not" : "is") + "."
			);
		}

		assertEquals(attributeElements.length, compound.getAttributeElements().size());
		for (int i = 0; i < attributeElements.length; i++) {
			final AttributeElement expectedElement = attributeElements[i];
			final AttributeElement actualElement = compound.getAttributeElements().get(i);

			assertEquals(expectedElement.attributeName(), actualElement.attributeName());
			assertEquals(expectedElement.direction(), actualElement.direction());
			assertEquals(expectedElement.behaviour(), actualElement.behaviour());
		}
	}

	private static void assertReferenceWithScopeSettings(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String name,
		@Nullable String description,
		@Nullable String deprecation,
		@Nonnull Cardinality cardinality,
		boolean referencedEntityTypeManaged,
		@Nonnull String entityType,
		boolean referencedGroupTypeManaged,
		@Nonnull String groupEntityType,
		@Nonnull Map<Scope, Boolean> facetedInScopes,
		@Nonnull Map<Scope, ReferenceIndexType> indexedInScopes
	) {
		assertEquals(name, referenceSchema.getName());
		if (description == null) {
			assertNull(referenceSchema.getDescription());
		} else {
			assertEquals(description, referenceSchema.getDescription());
		}
		if (deprecation == null) {
			assertNull(referenceSchema.getDeprecationNotice());
		} else {
			assertEquals(deprecation, referenceSchema.getDeprecationNotice());
		}
		assertEquals(cardinality, referenceSchema.getCardinality());
		assertEquals(entityType, referenceSchema.getReferencedEntityType());
		assertEquals(referencedEntityTypeManaged, referenceSchema.isReferencedEntityTypeManaged());
		assertEquals(groupEntityType, referenceSchema.getReferencedGroupType());
		assertEquals(referencedGroupTypeManaged, referenceSchema.isReferencedGroupTypeManaged());

		// Check scope-specific faceted settings
		for (Map.Entry<Scope, Boolean> entry : facetedInScopes.entrySet()) {
			assertEquals(
				entry.getValue(),
				referenceSchema.isFacetedInScope(entry.getKey()),
				"Reference `" + name + "` is expected to be " + (entry.getValue() ? "" : "not") +
					" faceted in scope " + entry.getKey() + ", but it " + (entry.getValue() ? "is not" : "is") + "."
			);
		}

		// Check scope-specific indexed settings
		for (Map.Entry<Scope, ReferenceIndexType> entry : indexedInScopes.entrySet()) {
			assertEquals(
				entry.getValue(),
				referenceSchema.getReferenceIndexType(entry.getKey()),
				"Reference `" + name + "` is expected to have index type " + entry.getValue() +
					" in scope " + entry.getKey() + ", but has " + referenceSchema.getReferenceIndexType(
					entry.getKey()) + "."
			);
		}
	}

	private static void assertReflectedReferenceWithScopeSettings(
		@Nonnull ReflectedReferenceSchemaContract referenceSchema,
		@Nonnull String name,
		@Nullable String description,
		@Nullable String deprecation,
		@Nonnull Cardinality cardinality,
		@Nonnull String entityType,
		boolean referencedGroupTypeManaged,
		@Nonnull String groupEntityType,
		@Nonnull Map<Scope, Boolean> facetedInScopes,
		@Nonnull Map<Scope, ReferenceIndexType> indexedInScopes
	) {
		assertEquals(name, referenceSchema.getName());
		if (description == null) {
			assertNull(referenceSchema.getDescription());
		} else {
			assertEquals(description, referenceSchema.getDescription());
		}
		if (deprecation == null) {
			assertNull(referenceSchema.getDeprecationNotice());
		} else {
			assertEquals(deprecation, referenceSchema.getDeprecationNotice());
		}
		assertEquals(cardinality, referenceSchema.getCardinality());
		assertEquals(entityType, referenceSchema.getReferencedEntityType());
		assertEquals(groupEntityType, referenceSchema.getReferencedGroupType());
		assertEquals(referencedGroupTypeManaged, referenceSchema.isReferencedGroupTypeManaged());

		// Check scope-specific faceted settings
		for (Map.Entry<Scope, Boolean> entry : facetedInScopes.entrySet()) {
			assertEquals(
				entry.getValue(),
				referenceSchema.isFacetedInScope(entry.getKey()),
				"Reflected reference `" + name + "` is expected to be " + (entry.getValue() ? "" : "not") +
					" faceted in scope " + entry.getKey() + ", but it " + (entry.getValue() ? "is not" : "is") + "."
			);
		}

		// Check scope-specific indexed settings
		for (Map.Entry<Scope, ReferenceIndexType> entry : indexedInScopes.entrySet()) {
			assertEquals(
				entry.getValue(),
				referenceSchema.getReferenceIndexType(entry.getKey()),
				"Reflected reference `" + name + "` is expected to have index type " + entry.getValue() +
					" in scope " + entry.getKey() + ", but has " + referenceSchema.getReferenceIndexType(
					entry.getKey()) + "."
			);
		}
	}

	private static void assertAttributeWithScopeSettings(
		@Nonnull AttributeSchemaProvider<?> attributeSchemaProvider,
		@Nonnull String attributeName,
		@Nullable String description,
		@Nullable String deprecation,
		@Nonnull Class<?> expectedType,
		boolean global,
		@Nonnull Map<Scope, GlobalAttributeUniquenessType> globallyUniqueInScopes,
		@Nonnull Map<Scope, AttributeUniquenessType> uniqueInScopes,
		@Nonnull Map<Scope, Boolean> filterableInScopes,
		@Nonnull Map<Scope, Boolean> sortableInScopes,
		boolean localized,
		boolean nullable,
		boolean representative
	) {
		final AttributeSchemaContract attributeSchema = attributeSchemaProvider
			.getAttribute(attributeName)
			.orElseThrow();

		if (description == null) {
			assertNull(attributeSchema.getDescription());
		} else {
			assertEquals(description, attributeSchema.getDescription());
		}
		if (deprecation == null) {
			assertNull(attributeSchema.getDeprecationNotice());
		} else {
			assertEquals(deprecation, attributeSchema.getDeprecationNotice());
		}
		assertSame(expectedType, attributeSchema.getType());
		if (global) {
			assertInstanceOf(GlobalAttributeSchema.class, attributeSchema);
		}
		assertEquals(
			localized, attributeSchema.isLocalized(), "Attribute `" + attributeName + "` is expected to be " + (
				localized ?
					"" :
					"not") + "localized, but it " + (localized ? "is not" : "is") + "."
		);
		assertEquals(
			nullable, attributeSchema.isNullable(), "Attribute `" + attributeName + "` is expected to be " + (nullable ?
				"" :
				"not") + " nullable, but it " + (nullable ? "is not" : "is") + "."
		);
		if (attributeSchema instanceof EntityAttributeSchema entityAttributeSchema) {
			assertEquals(
				representative,
				entityAttributeSchema.isRepresentative(),
				"Attribute `" + attributeName + "` is expected to be " + (representative ?
					"" :
					"not") + " representative, but it " + (representative ? "is not" : "is") + "."
			);
		}

		// Check scope-specific globally unique settings
		for (Map.Entry<Scope, GlobalAttributeUniquenessType> entry : globallyUniqueInScopes.entrySet()) {
			if (attributeSchema instanceof GlobalAttributeSchema globalAttributeSchema) {
				assertEquals(
					entry.getValue(),
					globalAttributeSchema.getGlobalUniquenessType(entry.getKey()),
					"Global attribute `" + attributeName + "` is expected to have global uniqueness type " + entry.getValue() +
						" in scope " + entry.getKey() + ", but has " + globalAttributeSchema.getGlobalUniquenessType(
						entry.getKey()) + "."
				);
			}
		}

		// Check scope-specific unique settings
		for (Map.Entry<Scope, AttributeUniquenessType> entry : uniqueInScopes.entrySet()) {
			assertEquals(
				entry.getValue(),
				attributeSchema.getUniquenessType(entry.getKey()),
				"Attribute `" + attributeName + "` is expected to have uniqueness type " + entry.getValue() +
					" in scope " + entry.getKey() + ", but has " + attributeSchema.getUniquenessType(
					entry.getKey()) + "."
			);
		}

		// Check scope-specific filterable settings
		for (Map.Entry<Scope, Boolean> entry : filterableInScopes.entrySet()) {
			assertEquals(
				entry.getValue(),
				attributeSchema.isFilterableInScope(entry.getKey()),
				"Attribute `" + attributeName + "` is expected to be " + (entry.getValue() ? "" : "not") +
					" filterable in scope " + entry.getKey() + ", but it " + (entry.getValue() ? "is not" : "is") + "."
			);
		}

		// Check scope-specific sortable settings
		for (Map.Entry<Scope, Boolean> entry : sortableInScopes.entrySet()) {
			assertEquals(
				entry.getValue(),
				attributeSchema.isSortableInScope(entry.getKey()),
				"Attribute `" + attributeName + "` is expected to be " + (entry.getValue() ? "" : "not") +
					" sortable in scope " + entry.getKey() + ", but it " + (entry.getValue() ? "is not" : "is") + "."
			);
		}
	}

	/**
	 * Analyzes the given model class and captures the mutations generated.
	 *
	 * @param session    the evita session to use
	 * @param modelClass the model class to analyze
	 * @return the captured mutations array
	 */
	@Nonnull
	private static LocalCatalogSchemaMutation[] analyzeAndCaptureMutations(
		@Nonnull EvitaSessionContract session,
		@Nonnull Class<?> modelClass
	) {
		final AtomicReference<LocalCatalogSchemaMutation[]> capturedMutations = new AtomicReference<>();
		session.defineEntitySchemaFromModelClass(
			modelClass,
			new SchemaPostProcessorCapturingResult() {
				@Override
				public void postProcess(
					@Nonnull CatalogSchemaBuilder catalogBuilder,
					@Nonnull EntitySchemaBuilder entityBuilder
				) {
					// no-op
				}

				@Override
				public void captureResult(@Nonnull LocalCatalogSchemaMutation[] mutations) {
					capturedMutations.set(mutations);
				}
			}
		);
		return capturedMutations.get();
	}

	/**
	 * Streams every mutation of the requested type found at any nesting level inside the captured
	 * catalog mutation array. Walks top-level mutations, the entity-level children of
	 * `ModifyEntitySchemaMutation`, and the attribute-level mutations wrapped inside
	 * `ModifyReferenceAttributeSchemaMutation`.
	 *
	 * @param mutations    the array of catalog mutations to search
	 * @param mutationType the expected mutation class
	 * @param <T>          the mutation type
	 * @return stream of all matching mutations in iteration order
	 */
	@Nonnull
	private static <T extends EntitySchemaMutation> Stream<T> streamEntitySchemaMutations(
		@Nonnull LocalCatalogSchemaMutation[] mutations,
		@Nonnull Class<T> mutationType
	) {
		return Stream.of(
				Arrays.stream(mutations),
				Arrays.stream(mutations)
					.filter(ModifyEntitySchemaMutation.class::isInstance)
					.map(ModifyEntitySchemaMutation.class::cast)
					.flatMap(m -> Arrays.stream(m.getSchemaMutations())),
				Arrays.stream(mutations)
					.filter(ModifyEntitySchemaMutation.class::isInstance)
					.map(ModifyEntitySchemaMutation.class::cast)
					.flatMap(m -> Arrays.stream(m.getSchemaMutations()))
					.filter(ModifyReferenceAttributeSchemaMutation.class::isInstance)
					.map(ModifyReferenceAttributeSchemaMutation.class::cast)
					.map(ModifyReferenceAttributeSchemaMutation::getAttributeSchemaMutation)
			)
			.flatMap(Function.identity())
			.filter(mutationType::isInstance)
			.map(mutationType::cast);
	}

	/**
	 * Finds the first mutation of the requested type at any nesting level inside the captured
	 * catalog mutation array.
	 *
	 * @param mutations    the array of catalog mutations to search
	 * @param mutationType the expected mutation class
	 * @param <T>          the mutation type
	 * @return optional containing the first found mutation, or empty if not found
	 */
	@Nonnull
	private static <T extends EntitySchemaMutation> Optional<T> findEntitySchemaMutation(
		@Nonnull LocalCatalogSchemaMutation[] mutations,
		@Nonnull Class<T> mutationType
	) {
		return streamEntitySchemaMutations(mutations, mutationType).findFirst();
	}

	@BeforeEach
	void setUp() throws IOException {
		this.paths = createTestPaths("ClassSchemaAnalyzerTest");
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths).build()
		);
		this.evita.defineCatalog(TEST_CATALOG);
	}

	@AfterEach
	void tearDown() throws IOException {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	@DisplayName("Verify that interface methods re analyzed and set up with defaults")
	@Test
	void shouldSetupNewSchemaByClassGetters() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntity.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("GetterBasedEntity").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertNull(entitySchema.getDescription());
				assertNull(entitySchema.getDeprecationNotice());
				assertTrue(entitySchema.isWithGeneratedPrimaryKey());
				assertTrue(entitySchema.isWithHierarchy());
				assertTrue(entitySchema.isWithPrice());
				assertTrue(entitySchema.getCurrencies().isEmpty());
				assertTrue(entitySchema.getLocales().isEmpty());
				assertEquals(5, entitySchema.getAttributes().size());

				assertAttribute(
					entitySchema, ATTRIBUTE_DCODE, null, null, String.class,
					false, false, false, false, false, false, false, false
				);
				assertAttribute(
					entitySchema, ATTRIBUTE_NAME, null, null, String.class,
					false, false, false, false, false, true, false, false
				);
				assertAttribute(
					entitySchema, ATTRIBUTE_EAN, null, null, String.class,
					false, false, false, false, false, false, false, false
				);
				assertAttribute(
					entitySchema, ATTRIBUTE_QUANTITY, null, null, BigDecimal.class,
					false, false, false, false, false, false, false, false
				);
				assertAttribute(
					entitySchema, "years", null, null, Integer[].class,
					false, false, false, false, false, false, false, false
				);
				assertArrayEquals(
					new Integer[]{1978, 2005, 2020},
					(Integer[]) entitySchema.getAttribute("years").orElseThrow().getDefaultValue()
				);

				final Map<String, AssociatedDataSchemaContract> associatedData = entitySchema.getAssociatedData();
				assertNotNull(associatedData);
				assertEquals(1, associatedData.size());
				assertAssociatedData(
					entitySchema, "referencedFiles", null, null,
					ComplexDataObject.class,
					false, false
				);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(2, references.size());

				final ReferenceSchemaContract brand = references.get("marketingBrand");
				assertNotNull(brand);
				assertReference(
					brand,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					false,
					"brand",
					false,
					"brandGroup",
					false, false
				);

				final Map<String, AttributeSchemaContract> brandAttributes = brand.getAttributes();
				assertNotNull(brandAttributes);
				assertEquals(2, brandAttributes.size());

				assertAttribute(
					brand, "market", null, null, String.class,
					false, false, false, false, false, false, false, false
				);

				assertAttribute(
					brand, "inceptionYear", null, null, Integer.class,
					false, false, false, false, false, false, false, false
				);

				final ReferenceSchemaContract licensingBrands = references.get("licensingBrands");
				assertNotNull(licensingBrands);
				assertReference(
					licensingBrands,
					"licensingBrands",
					null, null,
					Cardinality.ZERO_OR_MORE,
					false, "brand",
					false, "brandGroup",
					false, false
				);

				assertEvolutionMode(entitySchema, EvolutionMode.ADDING_CURRENCIES, EvolutionMode.ADDING_LOCALES);

				// Assert sortable attribute compounds
				assertEquals(2, entitySchema.getSortableAttributeCompounds().size());

				assertSortableAttributeCompound(
					entitySchema,
					"compoundA",
					"Compound A description",
					null,
					new Scope[]{Scope.LIVE},
					new AttributeElement[]{
						new AttributeElement(ATTRIBUTE_DCODE, OrderDirection.DESC, OrderBehaviour.NULLS_FIRST),
						new AttributeElement(ATTRIBUTE_NAME, OrderDirection.ASC, OrderBehaviour.NULLS_LAST)
					}
				);

				assertSortableAttributeCompound(
					entitySchema,
					"compoundB",
					"Compound B description",
					"Not used anymore",
					Scope.NO_SCOPE,
					new AttributeElement[]{
						new AttributeElement(ATTRIBUTE_EAN, OrderDirection.ASC, OrderBehaviour.NULLS_LAST),
						new AttributeElement(ATTRIBUTE_QUANTITY, OrderDirection.DESC, OrderBehaviour.NULLS_FIRST)
					}
				);

				// Assert sortable attribute compound on reference 'brand'
				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertSortableAttributeCompound(
					marketingBrand,
					"compoundC",
					"Compound C description",
					null,
					new Scope[]{Scope.LIVE},
					new AttributeElement[]{
						new AttributeElement("market", OrderDirection.DESC, OrderBehaviour.NULLS_FIRST),
						new AttributeElement("inceptionYear", OrderDirection.ASC, OrderBehaviour.NULLS_LAST)
					}
				);
			}
		);
	}

	@DisplayName("Verify that field-based entities are analyzed and set up with defaults")
	@Test
	void shouldSetupNewSchemaByClassFields() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(FieldBasedEntity.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("FieldBasedEntity").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertNull(entitySchema.getDescription());
				assertNull(entitySchema.getDeprecationNotice());
				assertTrue(entitySchema.isWithGeneratedPrimaryKey());
				assertTrue(entitySchema.isWithHierarchy());
				assertTrue(entitySchema.isWithPrice());
				assertTrue(entitySchema.getCurrencies().isEmpty());
				assertTrue(entitySchema.getLocales().isEmpty());
				assertEquals(5, entitySchema.getAttributes().size());

				assertAttribute(
					entitySchema, ATTRIBUTE_DCODE, null, null, String.class,
					false, false, false, false, false, false, false, false
				);
				assertAttribute(
					entitySchema, ATTRIBUTE_NAME, null, null, String.class,
					false, false, false, false, false, true, false, false
				);
				assertAttribute(
					entitySchema, ATTRIBUTE_EAN, null, null, String.class,
					false, false, false, false, false, false, false, false
				);
				assertAttribute(
					entitySchema, ATTRIBUTE_QUANTITY, null, null, BigDecimal.class,
					false, false, false, false, false, false, false, false
				);
				assertAttribute(
					entitySchema, "years", null, null, Integer[].class,
					false, false, false, false, false, false, false, false
				);
				assertArrayEquals(
					new Integer[]{1978, 2005, 2020},
					(Integer[]) entitySchema.getAttribute("years").orElseThrow().getDefaultValue()
				);

				final Map<String, AssociatedDataSchemaContract> associatedData = entitySchema.getAssociatedData();
				assertNotNull(associatedData);
				assertEquals(1, associatedData.size());
				assertAssociatedData(
					entitySchema, "referencedFiles", null, null,
					ComplexDataObject.class,
					false, false
				);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(2, references.size());

				final ReferenceSchemaContract brand = references.get("marketingBrand");
				assertNotNull(brand);
				assertReference(
					brand,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					false,
					"brand",
					false,
					"brandGroup",
					false, false
				);

				final Map<String, AttributeSchemaContract> brandAttributes = brand.getAttributes();
				assertNotNull(brandAttributes);
				assertEquals(2, brandAttributes.size());

				assertAttribute(
					brand, "market", null, null, String.class,
					false, false, false, false, false, false, false, false
				);

				assertAttribute(
					brand, "inceptionYear", null, null, Integer.class,
					false, false, false, false, false, false, false, false
				);

				final ReferenceSchemaContract licensingBrands = references.get("licensingBrands");
				assertNotNull(licensingBrands);
				assertReference(
					licensingBrands,
					"licensingBrands",
					null, null,
					Cardinality.ZERO_OR_MORE,
					false, "brand",
					false, "brandGroup",
					false, false
				);

				assertEvolutionMode(entitySchema, EvolutionMode.ADDING_CURRENCIES, EvolutionMode.ADDING_LOCALES);

				// Assert sortable attribute compounds
				assertEquals(2, entitySchema.getSortableAttributeCompounds().size());

				assertSortableAttributeCompound(
					entitySchema,
					"compoundA",
					"Compound A description",
					null,
					new Scope[]{Scope.LIVE},
					new AttributeElement[]{
						new AttributeElement(ATTRIBUTE_DCODE, OrderDirection.DESC, OrderBehaviour.NULLS_FIRST),
						new AttributeElement(ATTRIBUTE_NAME, OrderDirection.ASC, OrderBehaviour.NULLS_LAST)
					}
				);

				assertSortableAttributeCompound(
					entitySchema,
					"compoundB",
					"Compound B description",
					"Not used anymore",
					Scope.NO_SCOPE,
					new AttributeElement[]{
						new AttributeElement(ATTRIBUTE_EAN, OrderDirection.ASC, OrderBehaviour.NULLS_LAST),
						new AttributeElement(ATTRIBUTE_QUANTITY, OrderDirection.DESC, OrderBehaviour.NULLS_FIRST)
					}
				);

				// Assert sortable attribute compound on reference 'brand'
				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertSortableAttributeCompound(
					marketingBrand,
					"compoundC",
					"Compound C description",
					null,
					new Scope[]{Scope.LIVE},
					new AttributeElement[]{
						new AttributeElement("market", OrderDirection.DESC, OrderBehaviour.NULLS_FIRST),
						new AttributeElement("inceptionYear", OrderDirection.ASC, OrderBehaviour.NULLS_LAST)
					}
				);
			}
		);
	}

	@DisplayName("Verify that record components are analyzed and set up with defaults")
	@Test
	void shouldSetupNewSchemaByRecordComponents() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(RecordBasedEntity.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("RecordBasedEntity").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertNull(entitySchema.getDescription());
				assertNull(entitySchema.getDeprecationNotice());
				assertTrue(entitySchema.isWithGeneratedPrimaryKey());
				assertTrue(entitySchema.isWithHierarchy());
				assertTrue(entitySchema.isWithPrice());
				assertTrue(entitySchema.getCurrencies().isEmpty());
				assertTrue(entitySchema.getLocales().isEmpty());
				assertEquals(5, entitySchema.getAttributes().size());

				assertAttribute(
					entitySchema, ATTRIBUTE_DCODE, null, null, String.class,
					false, false, false, false, false, false, false, false
				);
				assertAttribute(
					entitySchema, ATTRIBUTE_NAME, null, null, String.class,
					false, false, false, false, false, true, false, false
				);
				assertAttribute(
					entitySchema, ATTRIBUTE_EAN, null, null, String.class,
					false, false, false, false, false, false, false, false
				);
				assertAttribute(
					entitySchema, ATTRIBUTE_QUANTITY, null, null, BigDecimal.class,
					false, false, false, false, false, false, false, false
				);
				assertAttribute(
					entitySchema, "years", null, null, Integer[].class,
					false, false, false, false, false, false, false, false
				);

				final Map<String, AssociatedDataSchemaContract> associatedData = entitySchema.getAssociatedData();
				assertNotNull(associatedData);
				assertEquals(1, associatedData.size());
				assertAssociatedData(
					entitySchema, "referencedFiles", null, null,
					ComplexDataObject.class,
					false, false
				);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(2, references.size());

				final ReferenceSchemaContract brand = references.get("marketingBrand");
				assertNotNull(brand);
				assertReference(
					brand,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					false,
					"brand",
					false,
					"brandGroup",
					false, false
				);

				final Map<String, AttributeSchemaContract> brandAttributes = brand.getAttributes();
				assertNotNull(brandAttributes);
				assertEquals(2, brandAttributes.size());

				assertAttribute(
					brand, "market", null, null, String.class,
					false, false, false, false, false, false, false, false
				);

				assertAttribute(
					brand, "inceptionYear", null, null, Integer.class,
					false, false, false, false, false, false, false, false
				);

				final ReferenceSchemaContract licensingBrands = references.get("licensingBrands");
				assertNotNull(licensingBrands);
				assertReference(
					licensingBrands,
					"licensingBrands",
					null, null,
					Cardinality.ZERO_OR_MORE,
					false, "brand",
					false, "brandGroup",
					false, false
				);

				assertEvolutionMode(entitySchema, EvolutionMode.ADDING_CURRENCIES, EvolutionMode.ADDING_LOCALES);

				// Assert sortable attribute compounds
				assertEquals(2, entitySchema.getSortableAttributeCompounds().size());

				assertSortableAttributeCompound(
					entitySchema,
					"compoundA",
					"Compound A description",
					null,
					new Scope[]{Scope.LIVE},
					new AttributeElement[]{
						new AttributeElement(ATTRIBUTE_DCODE, OrderDirection.DESC, OrderBehaviour.NULLS_FIRST),
						new AttributeElement(ATTRIBUTE_NAME, OrderDirection.ASC, OrderBehaviour.NULLS_LAST)
					}
				);

				assertSortableAttributeCompound(
					entitySchema,
					"compoundB",
					"Compound B description",
					"Not used anymore",
					Scope.NO_SCOPE,
					new AttributeElement[]{
						new AttributeElement(ATTRIBUTE_EAN, OrderDirection.ASC, OrderBehaviour.NULLS_LAST),
						new AttributeElement(ATTRIBUTE_QUANTITY, OrderDirection.DESC, OrderBehaviour.NULLS_FIRST)
					}
				);

				// Assert sortable attribute compound on reference 'brand'
				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertSortableAttributeCompound(
					marketingBrand,
					"compoundC",
					"Compound C description",
					null,
					new Scope[]{Scope.LIVE},
					new AttributeElement[]{
						new AttributeElement("market", OrderDirection.DESC, OrderBehaviour.NULLS_FIRST),
						new AttributeElement("inceptionYear", OrderDirection.ASC, OrderBehaviour.NULLS_LAST)
					}
				);
			}
		);
	}

	@DisplayName("Verify that all interface method annotation attributes are recognized and processed")
	@Test
	void shouldSetupNewSchemaByClassGettersWithAttributesDefined() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithNonDefaults.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("CustomEntity").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertEquals("CustomEntity description", entitySchema.getDescription());
				assertEquals("And already deprecated!", entitySchema.getDeprecationNotice());
				assertFalse(entitySchema.isWithGeneratedPrimaryKey());
				assertTrue(entitySchema.isWithHierarchy());
				assertTrue(entitySchema.isWithPrice());
				assertSetEquals(entitySchema.getLocales(), new Locale("cs", "CZ"), new Locale("en", "US"));
				assertSetEquals(entitySchema.getCurrencies(), Currency.getInstance("CZK"), Currency.getInstance("EUR"));

				assertEquals(3, entitySchema.getAttributes().size());
				assertAttribute(
					entitySchema, "customCode",
					"customCode description", "And already deprecated!",
					String.class,
					true, true, true, false, true, false, false, true
				);
				assertAttribute(
					entitySchema, "customYears",
					"customYears description", "And already deprecated!",
					Integer[].class,
					false, false, false, true, false, false, true, false
				);
				assertAttribute(
					entitySchema, "customName",
					"customName description", "And already deprecated!",
					String.class,
					true, false, false, false, false, true, false, false
				);

				final Map<String, AssociatedDataSchemaContract> associatedData = entitySchema.getAssociatedData();
				assertNotNull(associatedData);
				assertEquals(2, associatedData.size());
				assertAssociatedData(
					entitySchema, "customReferencedFiles",
					"customReferencedFiles description", "And already deprecated!",
					ComplexDataObject.class,
					false, true
				);

				assertAssociatedData(
					entitySchema, "customLocalizedTexts",
					"customLocalizedTexts description", "And already deprecated!",
					ComplexDataObject.class,
					true, false
				);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(2, references.size());

				final ReferenceSchemaContract brand = references.get("marketingBrand");
				assertNotNull(brand);
				assertReference(
					brand,
					"marketingBrand", null, null,
					Cardinality.ZERO_OR_ONE,
					false,
					"brand",
					false,
					"brandGroup",
					false, true
				);

				final Map<String, AttributeSchemaContract> brandAttributes = brand.getAttributes();
				assertNotNull(brandAttributes);
				assertEquals(1, brandAttributes.size());

				assertAttribute(
					brand, "customMarket",
					"customMarket description", "And already deprecated!",
					String.class,
					false, false, false, true, true, false, false, true
				);

				final ReferenceSchemaContract licensingBrands = references.get("customLicensingBrand");
				assertNotNull(licensingBrands);
				assertReference(
					licensingBrands,
					"customLicensingBrand",
					"customLicensingBrand description",
					"And already deprecated!",
					Cardinality.ONE_OR_MORE,
					false, "customLicensingBrand",
					false, "customBrandGroup",
					true, true
				);

				assertEvolutionMode(entitySchema, EvolutionMode.values());
			}
		);
	}

	@DisplayName("Verify that all class field annotation attributes are recognized and processed")
	@Test
	void shouldSetupNewSchemaByFieldsWithAttributesDefined() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(FieldBasedEntityWithNonDefaults.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("CustomEntity").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertEquals("CustomEntity description", entitySchema.getDescription());
				assertEquals("And already deprecated!", entitySchema.getDeprecationNotice());
				assertFalse(entitySchema.isWithGeneratedPrimaryKey());
				assertTrue(entitySchema.isWithHierarchy());
				assertTrue(entitySchema.isWithPrice());
				assertSetEquals(entitySchema.getLocales(), new Locale("cs", "CZ"), new Locale("en", "US"));
				assertSetEquals(entitySchema.getCurrencies(), Currency.getInstance("CZK"), Currency.getInstance("EUR"));

				assertEquals(3, entitySchema.getAttributes().size());
				assertAttribute(
					entitySchema, "customCode",
					"customCode description", "And already deprecated!",
					String.class,
					true, true, true, false, true, false, false, true
				);
				assertAttribute(
					entitySchema, "customYears",
					"customYears description", "And already deprecated!",
					Integer[].class,
					false, false, false, true, false, false, true, false
				);
				assertArrayEquals(
					new Integer[]{1978, 2005, 2020},
					(Integer[]) entitySchema.getAttribute("customYears").orElseThrow().getDefaultValue()
				);
				assertAttribute(
					entitySchema, "customName",
					"customName description", "And already deprecated!",
					String.class,
					true, false, false, false, false, true, false, false
				);

				final Map<String, AssociatedDataSchemaContract> associatedData = entitySchema.getAssociatedData();
				assertNotNull(associatedData);
				assertEquals(2, associatedData.size());
				assertAssociatedData(
					entitySchema, "customReferencedFiles",
					"customReferencedFiles description", "And already deprecated!",
					ComplexDataObject.class,
					false, true
				);

				assertAssociatedData(
					entitySchema, "customLocalizedTexts",
					"customLocalizedTexts description", "And already deprecated!",
					ComplexDataObject.class,
					true, false
				);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(2, references.size());

				final ReferenceSchemaContract brand = references.get("marketingBrand");
				assertNotNull(brand);
				assertReference(
					brand,
					"marketingBrand", null, null,
					Cardinality.ZERO_OR_ONE,
					false,
					"brand",
					false,
					"brandGroup",
					false, true
				);

				final Map<String, AttributeSchemaContract> brandAttributes = brand.getAttributes();
				assertNotNull(brandAttributes);
				assertEquals(1, brandAttributes.size());

				assertAttribute(
					brand, "customMarket",
					"customMarket description", "And already deprecated!",
					String.class,
					false, false, false, true, true, false, false, true
				);

				final ReferenceSchemaContract licensingBrands = references.get("customLicensingBrand");
				assertNotNull(licensingBrands);
				assertReference(
					licensingBrands,
					"customLicensingBrand",
					"customLicensingBrand description",
					"And already deprecated!",
					Cardinality.ONE_OR_MORE,
					false, "customLicensingBrand",
					false, "customBrandGroup",
					true, true
				);

				assertEvolutionMode(entitySchema, EvolutionMode.values());
			}
		);
	}

	@DisplayName("Verify that all record components annotation attributes are recognized and processed")
	@Test
	void shouldSetupNewSchemaByRecordComponentsWithAttributesDefined() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(RecordBasedEntityWithNonDefaults.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("CustomEntity").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertEquals("CustomEntity description", entitySchema.getDescription());
				assertEquals("And already deprecated!", entitySchema.getDeprecationNotice());
				assertFalse(entitySchema.isWithGeneratedPrimaryKey());
				assertTrue(entitySchema.isWithHierarchy());
				assertTrue(entitySchema.isWithPrice());
				assertSetEquals(entitySchema.getLocales(), new Locale("cs", "CZ"), new Locale("en", "US"));
				assertSetEquals(entitySchema.getCurrencies(), Currency.getInstance("CZK"), Currency.getInstance("EUR"));

				assertEquals(3, entitySchema.getAttributes().size());
				assertAttribute(
					entitySchema, "customCode",
					"customCode description", "And already deprecated!",
					String.class,
					true, true, true, false, true, false, false, true
				);
				assertAttribute(
					entitySchema, "customYears",
					"customYears description", "And already deprecated!",
					Integer[].class,
					false, false, false, true, false, false, true, false
				);
				assertAttribute(
					entitySchema, "customName",
					"customName description", "And already deprecated!",
					String.class,
					true, false, false, false, false, true, false, false
				);

				final Map<String, AssociatedDataSchemaContract> associatedData = entitySchema.getAssociatedData();
				assertNotNull(associatedData);
				assertEquals(2, associatedData.size());
				assertAssociatedData(
					entitySchema, "customReferencedFiles",
					"customReferencedFiles description", "And already deprecated!",
					ComplexDataObject.class,
					false, true
				);

				assertAssociatedData(
					entitySchema, "customLocalizedTexts",
					"customLocalizedTexts description", "And already deprecated!",
					ComplexDataObject.class,
					true, false
				);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(2, references.size());

				final ReferenceSchemaContract brand = references.get("marketingBrand");
				assertNotNull(brand);
				assertReference(
					brand,
					"marketingBrand", null, null,
					Cardinality.ZERO_OR_ONE,
					false,
					"brand",
					false,
					"brandGroup",
					false, true
				);

				final Map<String, AttributeSchemaContract> brandAttributes = brand.getAttributes();
				assertNotNull(brandAttributes);
				assertEquals(1, brandAttributes.size());

				assertAttribute(
					brand, "customMarket",
					"customMarket description", "And already deprecated!",
					String.class,
					false, false, false, true, true, false, false, true
				);

				final ReferenceSchemaContract licensingBrands = references.get("customLicensingBrand");
				assertNotNull(licensingBrands);
				assertReference(
					licensingBrands,
					"customLicensingBrand",
					"customLicensingBrand description",
					"And already deprecated!",
					Cardinality.ONE_OR_MORE,
					false, "customLicensingBrand",
					false, "customBrandGroup",
					true, true
				);

				assertEvolutionMode(entitySchema, EvolutionMode.values());
			}
		);
	}

	@DisplayName("Verify that external entities in methods are recognized and used in references")
	@Test
	void shouldSetupNewSchemaByClassGettersWithExternalReferences() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithReferencedEntity.Brand.class);
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithReferencedEntity.BrandGroup.class);
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithReferencedEntity.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("GetterBasedEntityWithReferencedEntity")
					.orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertNull(entitySchema.getDescription());
				assertNull(entitySchema.getDeprecationNotice());
				assertTrue(entitySchema.isWithGeneratedPrimaryKey());
				assertFalse(entitySchema.isWithHierarchy());
				assertFalse(entitySchema.isWithPrice());
				assertTrue(entitySchema.getCurrencies().isEmpty());
				assertTrue(entitySchema.getLocales().isEmpty());
				assertTrue(entitySchema.getAttributes().isEmpty());
				assertTrue(entitySchema.getAssociatedData().isEmpty());

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(1, references.size());

				final ReferenceSchemaContract brand = references.get("marketingBrand");
				assertNotNull(brand);
				assertReference(
					brand,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					true,
					"Brand",
					true,
					"BrandGroup",
					false, false
				);

				assertEvolutionMode(entitySchema, EvolutionMode.values());
			}
		);
	}

	@DisplayName("Verify that external entities in methods are recognized and used in reflected references")
	@Test
	void shouldSetupNewSchemaByClassGettersWithReflectedReferences() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithReflectedReferencedEntity.Brand.class);
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityWithReflectedReferencedEntity.BrandGroup.class);
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithReflectedReferencedEntity.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"GetterBasedEntityWithReflectedReferencedEntity").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertNull(entitySchema.getDescription());
				assertNull(entitySchema.getDeprecationNotice());
				assertTrue(entitySchema.isWithGeneratedPrimaryKey());
				assertFalse(entitySchema.isWithHierarchy());
				assertFalse(entitySchema.isWithPrice());
				assertTrue(entitySchema.getCurrencies().isEmpty());
				assertTrue(entitySchema.getLocales().isEmpty());
				assertTrue(entitySchema.getAttributes().isEmpty());
				assertTrue(entitySchema.getAssociatedData().isEmpty());

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(1, references.size());

				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertInstanceOf(ReflectedReferenceSchemaContract.class, marketingBrand);
				final ReflectedReferenceSchemaContract reflectedReference = (ReflectedReferenceSchemaContract) marketingBrand;
				assertNotNull(reflectedReference);
				assertReflectedReference(
					reflectedReference,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					"Brand",
					true,
					"BrandGroup",
					false, true
				);

				assertEvolutionMode(entitySchema, EvolutionMode.values());
				final Map<String, AttributeSchemaContract> attributes = reflectedReference.getAttributes();
				assertEquals(2, attributes.size());

				assertTrue(attributes.containsKey("brandNote"));
				assertTrue(attributes.containsKey("order"));
			}
		);
	}

	@DisplayName("Verify that external entities in fields are recognized and used in references")
	@Test
	void shouldSetupNewSchemaByClassFieldsWithExternalReferences() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(FieldBasedEntityWithReflectedReferencedEntity.Brand.class);
				session.defineEntitySchemaFromModelClass(
					FieldBasedEntityWithReflectedReferencedEntity.BrandGroup.class);
				session.defineEntitySchemaFromModelClass(FieldBasedEntityWithReflectedReferencedEntity.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"FieldBasedEntityWithReflectedReferencedEntity").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertNull(entitySchema.getDescription());
				assertNull(entitySchema.getDeprecationNotice());
				assertTrue(entitySchema.isWithGeneratedPrimaryKey());
				assertFalse(entitySchema.isWithHierarchy());
				assertFalse(entitySchema.isWithPrice());
				assertTrue(entitySchema.getCurrencies().isEmpty());
				assertTrue(entitySchema.getLocales().isEmpty());
				assertTrue(entitySchema.getAttributes().isEmpty());
				assertTrue(entitySchema.getAssociatedData().isEmpty());

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(1, references.size());

				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertInstanceOf(ReflectedReferenceSchemaContract.class, marketingBrand);
				final ReflectedReferenceSchemaContract reflectedReference = (ReflectedReferenceSchemaContract) marketingBrand;
				assertNotNull(reflectedReference);
				assertReflectedReference(
					reflectedReference,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					"Brand",
					true,
					"BrandGroup",
					false, true
				);

				assertEvolutionMode(entitySchema, EvolutionMode.values());
				final Map<String, AttributeSchemaContract> attributes = reflectedReference.getAttributes();
				assertEquals(2, attributes.size());

				assertTrue(attributes.containsKey("brandNote"));
				assertTrue(attributes.containsKey("order"));
			}
		);
	}

	@DisplayName("Verify that external entities in fields are recognized and used in reflected references")
	@Test
	void shouldSetupNewSchemaByClassFieldsWithReflectedReferences() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(FieldBasedEntityWithReferencedEntity.Brand.class);
				session.defineEntitySchemaFromModelClass(FieldBasedEntityWithReferencedEntity.BrandGroup.class);
				session.defineEntitySchemaFromModelClass(FieldBasedEntityWithReferencedEntity.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("FieldBasedEntityWithReferencedEntity")
					.orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertNull(entitySchema.getDescription());
				assertNull(entitySchema.getDeprecationNotice());
				assertTrue(entitySchema.isWithGeneratedPrimaryKey());
				assertFalse(entitySchema.isWithHierarchy());
				assertFalse(entitySchema.isWithPrice());
				assertTrue(entitySchema.getCurrencies().isEmpty());
				assertTrue(entitySchema.getLocales().isEmpty());
				assertTrue(entitySchema.getAttributes().isEmpty());
				assertTrue(entitySchema.getAssociatedData().isEmpty());

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(1, references.size());

				final ReferenceSchemaContract brand = references.get("marketingBrand");
				assertNotNull(brand);
				assertReference(
					brand,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					true,
					"Brand",
					true,
					"BrandGroup",
					false, false
				);

				assertEvolutionMode(entitySchema, EvolutionMode.values());
			}
		);
	}

	@DisplayName("Verify that external entities in record components are recognized and used in references")
	@Test
	void shouldSetupNewSchemaByRecordComponentsWithExternalReferences() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(RecordBasedEntityWithReferencedEntity.Brand.class);
				session.defineEntitySchemaFromModelClass(RecordBasedEntityWithReferencedEntity.BrandGroup.class);
				session.defineEntitySchemaFromModelClass(RecordBasedEntityWithReferencedEntity.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("RecordBasedEntityWithReferencedEntity")
					.orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertNull(entitySchema.getDescription());
				assertNull(entitySchema.getDeprecationNotice());
				assertTrue(entitySchema.isWithGeneratedPrimaryKey());
				assertFalse(entitySchema.isWithHierarchy());
				assertFalse(entitySchema.isWithPrice());
				assertTrue(entitySchema.getCurrencies().isEmpty());
				assertTrue(entitySchema.getLocales().isEmpty());
				assertTrue(entitySchema.getAttributes().isEmpty());
				assertTrue(entitySchema.getAssociatedData().isEmpty());

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(1, references.size());

				final ReferenceSchemaContract brand = references.get("marketingBrand");
				assertNotNull(brand);
				assertReference(
					brand,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					true,
					"Brand",
					true,
					"BrandGroup",
					false, false
				);

				assertEvolutionMode(entitySchema, EvolutionMode.values());
			}
		);
	}

	@DisplayName("Verify that external entities in record components are recognized and used in reflected references")
	@Test
	void shouldSetupNewSchemaByRecordComponentsWithReflectedReferences() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(RecordBasedEntityWithReflectedReferencedEntity.Brand.class);
				session.defineEntitySchemaFromModelClass(
					RecordBasedEntityWithReflectedReferencedEntity.BrandGroup.class);
				session.defineEntitySchemaFromModelClass(RecordBasedEntityWithReflectedReferencedEntity.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"RecordBasedEntityWithReflectedReferencedEntity").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				assertNull(entitySchema.getDescription());
				assertNull(entitySchema.getDeprecationNotice());
				assertTrue(entitySchema.isWithGeneratedPrimaryKey());
				assertFalse(entitySchema.isWithHierarchy());
				assertFalse(entitySchema.isWithPrice());
				assertTrue(entitySchema.getCurrencies().isEmpty());
				assertTrue(entitySchema.getLocales().isEmpty());
				assertTrue(entitySchema.getAttributes().isEmpty());
				assertTrue(entitySchema.getAssociatedData().isEmpty());

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(1, references.size());

				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertInstanceOf(ReflectedReferenceSchemaContract.class, marketingBrand);
				final ReflectedReferenceSchemaContract reflectedReference = (ReflectedReferenceSchemaContract) marketingBrand;
				assertNotNull(reflectedReference);
				assertReflectedReference(
					reflectedReference,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					"Brand",
					true,
					"BrandGroup",
					false, true
				);

				assertEvolutionMode(entitySchema, EvolutionMode.values());

				final Map<String, AttributeSchemaContract> attributes = reflectedReference.getAttributes();
				assertEquals(2, attributes.size());

				assertTrue(attributes.containsKey("brandNote"));
				assertTrue(attributes.containsKey("order"));
			}
		);
	}

	@DisplayName("Verify that defining attribute on two places fails with exception")
	@Test
	void shouldFailToSetupAttributeOnTwoPlaces() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				assertThrows(
					SchemaClassInvalidException.class,
					() -> session.defineEntitySchemaFromModelClass(EntityWithAttributeOnTwoPlaces.class)
				);
			}
		);
	}

	@DisplayName("Verify that defining associated data on two places fails with exception")
	@Test
	void shouldFailToSetupAssociatedDataOnTwoPlaces() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				assertThrows(
					SchemaClassInvalidException.class,
					() -> session.defineEntitySchemaFromModelClass(EntityWithAssociatedDataOnTwoPlaces.class)
				);
			}
		);
	}

	@DisplayName("Verify that single reference can be mapped twice with primitive type")
	@Test
	void shouldMapSingleReferenceTwiceWithPrimitive() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(EntityWithReferenceMappedTwice.Brand.class);
				session.defineEntitySchemaFromModelClass(EntityWithReferenceMappedTwice.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema("EntityWithReferenceMappedTwice")
					.orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				final ReferenceSchemaContract marketingBrand = entitySchema.getReference("marketingBrand")
					.orElseThrow();

				assertTrue(marketingBrand.isReferencedEntityTypeManaged());
				assertEquals("Brand", marketingBrand.getReferencedEntityType());
			}
		);
	}

	@DisplayName("Verify that defining reference on two places fails with exception")
	@Test
	void shouldFailToSetupReferencesOnTwoPlaces() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				assertThrows(
					SchemaClassInvalidException.class,
					() -> session.defineEntitySchemaFromModelClass(EntityWithReferenceOnTwoPlaces.class)
				);
			}
		);
	}

	@DisplayName("Verify that ScopeReferenceSettings work correctly with getter-based entities")
	@Test
	void shouldSetupNewSchemaWithScopeReferenceSettingsForGetters() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithScopeReferenceSettings.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"GetterBasedEntityWithScopeReferenceSettings").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(3, references.size());

				// Test marketingBrand - indexed and faceted in LIVE scope only
				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertNotNull(marketingBrand);
				assertReferenceWithScopeSettings(
					marketingBrand,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					false, "brand",
					false, "brandGroup",
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, ReferenceIndexType.FOR_FILTERING,
						Scope.ARCHIVED, ReferenceIndexType.NONE
					)
				);

				// Test supplierBrands - different settings for different scopes
				final ReferenceSchemaContract supplierBrands = references.get("supplierBrands");
				assertNotNull(supplierBrands);

				assertReferenceWithScopeSettings(
					supplierBrands,
					"supplierBrands",
					null, null,
					Cardinality.ZERO_OR_MORE,
					false, "brand",
					false, "brandGroup",
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING,
						Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING
					)
				);

				// Test defaultBrand - should use defaults (LIVE scope only)
				final ReferenceSchemaContract defaultBrand = references.get("defaultBrand");
				assertNotNull(defaultBrand);
				assertReference(
					defaultBrand,
					"defaultBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					false, "brand",
					false, "brandGroup",
					true, true
				);
			}
		);
	}

	@DisplayName("Verify that ScopeReferenceSettings work correctly with field-based entities")
	@Test
	void shouldSetupNewSchemaWithScopeReferenceSettingsForFields() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(FieldBasedEntityWithScopeReferenceSettings.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"FieldBasedEntityWithScopeReferenceSettings").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(3, references.size());

				// Test marketingBrand - indexed and faceted in LIVE scope only
				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertNotNull(marketingBrand);
				assertReferenceWithScopeSettings(
					marketingBrand,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					false, "brand",
					false, "brandGroup",
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, ReferenceIndexType.FOR_FILTERING,
						Scope.ARCHIVED, ReferenceIndexType.NONE
					)
				);

				// Test supplierBrands - different settings for different scopes
				final ReferenceSchemaContract supplierBrands = references.get("supplierBrands");
				assertNotNull(supplierBrands);
				assertReferenceWithScopeSettings(
					supplierBrands,
					"supplierBrands",
					null, null,
					Cardinality.ZERO_OR_MORE,
					false, "brand",
					false, "brandGroup",
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING,
						Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING
					)
				);

				// Test defaultBrand - should use defaults (LIVE scope only)
				final ReferenceSchemaContract defaultBrand = references.get("defaultBrand");
				assertNotNull(defaultBrand);
				assertReference(
					defaultBrand,
					"defaultBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					false, "brand",
					false, "brandGroup",
					true, true
				);
			}
		);
	}

	@DisplayName("Verify that ScopeReferenceSettings work correctly with record-based entities")
	@Test
	void shouldSetupNewSchemaWithScopeReferenceSettingsForRecords() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(RecordBasedEntityWithScopeReferenceSettings.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"RecordBasedEntityWithScopeReferenceSettings").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(3, references.size());

				// Test marketingBrand - indexed and faceted in LIVE scope only
				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertNotNull(marketingBrand);
				assertReferenceWithScopeSettings(
					marketingBrand,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					false, "brand",
					false, "brandGroup",
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, ReferenceIndexType.FOR_FILTERING,
						Scope.ARCHIVED, ReferenceIndexType.NONE
					)
				);

				// Test supplierBrands - different settings for different scopes
				final ReferenceSchemaContract supplierBrands = references.get("supplierBrands");
				assertNotNull(supplierBrands);
				assertReferenceWithScopeSettings(
					supplierBrands,
					"supplierBrands",
					null, null,
					Cardinality.ZERO_OR_MORE,
					false, "brand",
					false, "brandGroup",
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING,
						Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING
					)
				);

				// Test defaultBrand - should use defaults (LIVE scope only)
				final ReferenceSchemaContract defaultBrand = references.get("defaultBrand");
				assertNotNull(defaultBrand);
				assertReference(
					defaultBrand,
					"defaultBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					false, "brand",
					false, "brandGroup",
					true, true
				);
			}
		);
	}

	@DisplayName("Verify that ScopeReferenceSettings work correctly with reflected references")
	@Test
	void shouldSetupNewSchemaWithScopeReferenceSettingsForReflectedReferences() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithScopeReflectedReference.Brand.class);
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithScopeReflectedReference.BrandGroup.class);
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithScopeReflectedReference.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"GetterBasedEntityWithScopeReflectedReference").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertNotNull(references);
				assertEquals(1, references.size());

				// Test marketingBrand - reflected reference with scope-specific settings
				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertInstanceOf(ReflectedReferenceSchemaContract.class, marketingBrand);
				final ReflectedReferenceSchemaContract reflectedReference = (ReflectedReferenceSchemaContract) marketingBrand;
				assertNotNull(reflectedReference);
				assertReflectedReferenceWithScopeSettings(
					reflectedReference,
					"marketingBrand",
					null, null,
					Cardinality.ZERO_OR_ONE,
					"Brand",
					true, "BrandGroup",
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, ReferenceIndexType.FOR_FILTERING,
						Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING
					)
				);

				final Map<String, AttributeSchemaContract> attributes = reflectedReference.getAttributes();
				assertEquals(2, attributes.size());
				assertTrue(attributes.containsKey("brandNote"));
				assertTrue(attributes.containsKey("order"));
			}
		);
	}

	@DisplayName("Verify that @Reference#indexedComponents is wired through ClassSchemaAnalyzer")
	@Test
	void shouldSetupNewSchemaWithIndexedComponents() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithIndexedComponents.class);

				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"GetterBasedEntityWithIndexedComponents").orElseThrow();
				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertEquals(4, references.size());

				// default annotation value `{REFERENCED_ENTITY}` resolves to the schema default
				final ReferenceSchemaContract defaultComponents = references.get("defaultComponents");
				assertEquals(
					Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY),
					defaultComponents.getIndexedComponents(Scope.LIVE)
				);

				// both components selected - a non-default override wired through
				final ReferenceSchemaContract bothComponents = references.get("bothComponents");
				assertEquals(
					Set.of(
						ReferenceIndexedComponents.REFERENCED_ENTITY,
						ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
					),
					bothComponents.getIndexedComponents(Scope.LIVE)
				);

				// per-scope components: LIVE has both, ARCHIVED has only the referenced entity
				final ReferenceSchemaContract perScope = references.get("perScopeComponents");
				assertEquals(
					Set.of(
						ReferenceIndexedComponents.REFERENCED_ENTITY,
						ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
					),
					perScope.getIndexedComponents(Scope.LIVE)
				);
				assertEquals(
					Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY),
					perScope.getIndexedComponents(Scope.ARCHIVED)
				);

				// `indexed = NONE` means components are silently ignored even if non-default
				final ReferenceSchemaContract notIndexed = references.get("ignoredWhenNotIndexed");
				assertEquals(ReferenceIndexType.NONE, notIndexed.getReferenceIndexType(Scope.LIVE));
				assertEquals(Set.of(), notIndexed.getIndexedComponents(Scope.LIVE));
			}
		);
	}

	@DisplayName("Verify that @ReflectedReference#indexedComponents is wired through ClassSchemaAnalyzer")
	@Test
	void shouldSetupReflectedReferenceWithIndexedComponents() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityWithReflectedIndexedComponents.Brand.class);
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityWithReflectedIndexedComponents.BrandGroup.class);
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityWithReflectedIndexedComponents.class);

				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"GetterBasedEntityWithReflectedIndexedComponents").orElseThrow();

				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
				assertEquals(2, references.size());

				// general `indexedComponents = {REFERENCED_ENTITY, REFERENCED_GROUP_ENTITY}` on a reflected
				// reference - the source indexes `{REFERENCED_ENTITY}` only, so the group component proves the
				// override was wired through rather than inherited
				final ReferenceSchemaContract marketingBrand = references.get("marketingBrand");
				assertInstanceOf(ReflectedReferenceSchemaContract.class, marketingBrand);
				assertEquals(
					Set.of(
						ReferenceIndexedComponents.REFERENCED_ENTITY,
						ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
					),
					marketingBrand.getIndexedComponents(Scope.LIVE)
				);

				// per-scope reflected: LIVE indexes both sides; ARCHIVED indexes only the referenced entity
				final ReferenceSchemaContract secondaryBrand = references.get("secondaryBrand");
				assertInstanceOf(ReflectedReferenceSchemaContract.class, secondaryBrand);
				assertEquals(
					Set.of(
						ReferenceIndexedComponents.REFERENCED_ENTITY,
						ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
					),
					secondaryBrand.getIndexedComponents(Scope.LIVE)
				);
				assertEquals(
					Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY),
					secondaryBrand.getIndexedComponents(Scope.ARCHIVED)
				);
			}
		);
	}

	@DisplayName("Verify that re-analysis of @Reference does not lose explicit indexedComponents")
	@Test
	void shouldPreserveIndexedComponentsOnReanalysis() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// first analysis pass
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithIndexedComponents.class);
				// second pass — analyzer must be idempotent (no clobbering of explicit components)
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithIndexedComponents.class);

				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"GetterBasedEntityWithIndexedComponents").orElseThrow();
				final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();

				assertEquals(
					Set.of(
						ReferenceIndexedComponents.REFERENCED_ENTITY,
						ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
					),
					references.get("bothComponents").getIndexedComponents(Scope.LIVE)
				);
				assertEquals(
					Set.of(
						ReferenceIndexedComponents.REFERENCED_ENTITY,
						ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
					),
					references.get("perScopeComponents").getIndexedComponents(Scope.LIVE)
				);
				assertEquals(
					Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY),
					references.get("perScopeComponents").getIndexedComponents(Scope.ARCHIVED)
				);
			}
		);
	}

	/**
	 * The analyzer wires `indexedComponents` through verbatim, including a declaration that leaves an indexed scope
	 * without `REFERENCED_ENTITY` - once through the general attribute and once per scope. Such a scope builds no
	 * reduced entity index, so the session that defines it must be refused when it closes. The wiring is
	 * asserted inside the session and the refusal after it, so the test also proves the refusal comes from the close
	 * and not from the analyzer.
	 */
	@DisplayName("Verify that indexedComponents without REFERENCED_ENTITY are wired through and refused at close")
	@Test
	void shouldWireGroupOnlyIndexedComponentsThroughAndRefuseThemAtClose() {
		final AtomicBoolean wiringAsserted = new AtomicBoolean(false);
		final InvalidSchemaMutationException exception = assertThrows(
			InvalidSchemaMutationException.class,
			() -> this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(GetterBasedEntityWithGroupOnlyIndexedComponents.class);

					final Map<String, ReferenceSchemaContract> references = session
						.getEntitySchema("GetterBasedEntityWithGroupOnlyIndexedComponents")
						.orElseThrow()
						.getReferences();
					assertEquals(
						Set.of(ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY),
						references.get("groupOnlyComponents").getIndexedComponents(Scope.LIVE),
						"The general `indexedComponents` must be wired through verbatim"
					);
					assertEquals(
						Set.of(ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY),
						references.get("groupOnlyInArchiveComponents").getIndexedComponents(Scope.ARCHIVED),
						"The per-scope `indexedComponents` must be wired through verbatim"
					);
					wiringAsserted.set(true);
				}
			),
			"An indexed scope without REFERENCED_ENTITY must be refused when the session closes"
		);
		assertTrue(
			wiringAsserted.get(),
			"The refusal must come from the session close, not from the analyzer - was: " + exception.getMessage()
		);
		for (String expected : List.of("`groupOnlyComponents`", "`groupOnlyInArchiveComponents`", "ARCHIVED")) {
			assertTrue(
				exception.getMessage().contains(expected),
				"The refusal must name `" + expected + "` - both references and the scope the second one lacks " +
					"the component in - was: " + exception.getMessage()
			);
		}
	}

	@DisplayName("Debug simple ScopeAttributeSettings")
	@Test
	void shouldSetupSimpleScopeAttributeSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(SimpleEntityWithScopeAttributeSettings.class);

				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"SimpleEntityWithScopeAttributeSettings").orElseThrow();
				assertNotNull(entitySchema);

				// Test name attribute - should be filterable in LIVE scope
				final AttributeSchemaContract nameAttribute = entitySchema.getAttribute("name").orElseThrow();
				assertTrue(nameAttribute.isFilterableInScope(Scope.LIVE));
				assertFalse(nameAttribute.isFilterableInScope(Scope.ARCHIVED));
			}
		);
	}

	@DisplayName("Debug minimal ScopeAttributeSettings with two attributes")
	@Test
	void shouldSetupMinimalScopeAttributeSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(MinimalEntityWithScopeAttributeSettings.class);

				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"MinimalEntityWithScopeAttributeSettings").orElseThrow();
				assertNotNull(entitySchema);

				// Test code attribute - regular attribute, should use defaults (not filterable)
				final AttributeSchemaContract codeAttribute = entitySchema.getAttribute("code").orElseThrow();
				assertFalse(codeAttribute.isFilterableInScope(Scope.LIVE));
				assertFalse(codeAttribute.isFilterableInScope(Scope.ARCHIVED));

				// Test name attribute - should be filterable and sortable in LIVE scope
				final AttributeSchemaContract nameAttribute = entitySchema.getAttribute("name").orElseThrow();
				assertTrue(nameAttribute.isFilterableInScope(Scope.LIVE));
				assertTrue(nameAttribute.isSortableInScope(Scope.LIVE));
				assertFalse(nameAttribute.isFilterableInScope(Scope.ARCHIVED));
				assertFalse(nameAttribute.isSortableInScope(Scope.ARCHIVED));
			}
		);
	}

	@DisplayName("Verify that ScopeAttributeSettings work correctly with getter-based entities")
	@Test
	void shouldSetupNewSchemaWithScopeAttributeSettingsForGetters() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithScopeAttributeSettings.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"GetterBasedEntityWithScopeAttributeSettings").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				// Test marketingName - filterable and sortable in LIVE scope only
				assertAttributeWithScopeSettings(
					entitySchema,
					"marketingName",
					null, null,
					String.class,
					false,
					Map.of(),
					Map.of(
						Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE,
						Scope.ARCHIVED, AttributeUniquenessType.NOT_UNIQUE
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					false, false, false
				);

				// Test productCode - different settings for different scopes
				assertAttributeWithScopeSettings(
					entitySchema,
					"productCode",
					null, null,
					String.class,
					false,
					Map.of(),
					Map.of(
						Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE,
						Scope.ARCHIVED, AttributeUniquenessType.NOT_UNIQUE
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, true
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					false, false, false
				);

				// Test defaultAttribute - should use defaults (LIVE scope only)
				assertAttribute(
					entitySchema,
					"defaultAttribute",
					null, null,
					String.class,
					false, false, false,
					true, true,
					false, false, false
				);
			}
		);
	}

	@DisplayName("Verify that ScopeAttributeSettings work correctly with field-based entities")
	@Test
	void shouldSetupNewSchemaWithScopeAttributeSettingsForFields() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(FieldBasedEntityWithScopeAttributeSettings.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"FieldBasedEntityWithScopeAttributeSettings").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				// Test marketingName - filterable and sortable in LIVE scope only
				assertAttributeWithScopeSettings(
					entitySchema,
					"marketingName",
					null, null,
					String.class,
					false,
					Map.of(),
					Map.of(
						Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE,
						Scope.ARCHIVED, AttributeUniquenessType.NOT_UNIQUE
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					false, false, false
				);

				// Test productCode - different settings for different scopes
				assertAttributeWithScopeSettings(
					entitySchema,
					"productCode",
					null, null,
					String.class,
					false,
					Map.of(),
					Map.of(
						Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE,
						Scope.ARCHIVED, AttributeUniquenessType.NOT_UNIQUE
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, true
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					false, false, false
				);

				// Test defaultAttribute - should use defaults (LIVE scope only)
				assertAttribute(
					entitySchema,
					"defaultAttribute",
					null, null,
					String.class,
					false, false, false,
					true, true,
					false, false, false
				);
			}
		);
	}

	@DisplayName("Verify that ScopeAttributeSettings work correctly with record-based entities")
	@Test
	void shouldSetupNewSchemaWithScopeAttributeSettingsForRecords() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(RecordBasedEntityWithScopeAttributeSettings.class);

				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"RecordBasedEntityWithScopeAttributeSettings").orElseThrow();

				assertNotNull(catalogSchema);
				assertNotNull(entitySchema);

				// Test marketingName - filterable and sortable in LIVE scope only
				assertAttributeWithScopeSettings(
					entitySchema,
					"marketingName",
					null, null,
					String.class,
					false,
					Map.of(),
					Map.of(
						Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE,
						Scope.ARCHIVED, AttributeUniquenessType.NOT_UNIQUE
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					false, false, false
				);

				// Test productCode - different settings for different scopes
				assertAttributeWithScopeSettings(
					entitySchema,
					"productCode",
					null, null,
					String.class,
					false,
					Map.of(),
					Map.of(
						Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE,
						Scope.ARCHIVED, AttributeUniquenessType.NOT_UNIQUE
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, true
					),
					Map.of(
						Scope.LIVE, true,
						Scope.ARCHIVED, false
					),
					false, false, false
				);

				// Test defaultAttribute - should use defaults (LIVE scope only)
				assertAttribute(
					entitySchema,
					"defaultAttribute",
					null, null,
					String.class,
					false, false, false,
					true, true,
					false, false, false
				);
			}
		);
	}

	@DisplayName("Verify that analyzing same class twice produces no mutations on second analysis (getter-based)")
	@Test
	void shouldProduceNoMutationsWhenGetterBasedSchemaUnchanged() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// First analysis - creates schema
				session.defineEntitySchemaFromModelClass(GetterBasedEntity.class);

				// Second analysis - should produce no mutations
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntity.class);

				// Verify no mutations generated
				assertEquals(
					0, mutations.length,
					"Expected no mutations but got: " + Arrays.toString(mutations)
				);
			}
		);
	}

	@DisplayName("Verify that analyzing same class twice produces no mutations on second analysis (field-based)")
	@Test
	void shouldProduceNoMutationsWhenFieldBasedSchemaUnchanged() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// First analysis - creates schema
				session.defineEntitySchemaFromModelClass(FieldBasedEntity.class);

				// Second analysis - should produce no mutations
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, FieldBasedEntity.class);

				// Verify no mutations generated
				assertEquals(
					0, mutations.length,
					"Expected no mutations but got: " + Arrays.toString(mutations)
				);
			}
		);
	}

	@DisplayName("Verify that analyzing same class twice produces no mutations on second analysis (record-based)")
	@Test
	void shouldProduceNoMutationsWhenRecordBasedSchemaUnchanged() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// First analysis - creates schema
				session.defineEntitySchemaFromModelClass(RecordBasedEntity.class);

				// Second analysis - should produce no mutations
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, RecordBasedEntity.class);

				// Verify no mutations generated
				assertEquals(
					0, mutations.length,
					"Expected no mutations but got: " + Arrays.toString(mutations)
				);
			}
		);
	}

	@DisplayName("Verify that analyzing full-featured entity class twice produces no mutations on second analysis")
	@Test
	void shouldProduceNoMutationsWhenFullFeaturedSchemaUnchanged() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// First analysis - creates schema (including referenced entities)
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithReferencedEntity.Brand.class);
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithReferencedEntity.BrandGroup.class);
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithReferencedEntity.class);

				// Second analysis - should produce no mutations
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityWithReferencedEntity.class);

				// Verify no mutations generated
				assertEquals(
					0, mutations.length,
					"Expected no mutations but got: " + Arrays.toString(mutations)
				);
			}
		);
	}

	@DisplayName("Verify that analyzing entity with scope attribute settings twice produces no mutations on second analysis")
	@Test
	void shouldProduceNoMutationsWhenScopeAttributeSettingsSchemaUnchanged() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// First analysis - creates schema
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithScopeAttributeSettings.class);

				// Second analysis - should produce no mutations
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityWithScopeAttributeSettings.class);

				// Verify no mutations generated
				assertEquals(
					0, mutations.length,
					"Expected no mutations but got: " + Arrays.toString(mutations)
				);
			}
		);
	}

	@DisplayName("Verify CreateAttributeSchemaMutation generated when adding attribute to getter-based entity")
	@Test
	void shouldGenerateCreateAttributeMutationWhenAddingAttributeToGetterBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(GetterBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getAttribute("name").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityEvolutionV2AddAttribute.class
				);

				// Verify mutation
				final Optional<CreateAttributeSchemaMutation> attributeMutation =
					findEntitySchemaMutation(mutations, CreateAttributeSchemaMutation.class);
				assertTrue(attributeMutation.isPresent(), "Expected CreateAttributeSchemaMutation");
				assertEquals("name", attributeMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getAttribute("name").isPresent());
			}
		);
	}

	@DisplayName("Verify SetAttributeSchemaFilterableMutation generated when modifying attribute in getter-based entity")
	@Test
	void shouldGenerateSetAttributeFilterableMutationWhenModifyingAttributeInGetterBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(GetterBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getAttribute("code").orElseThrow().isFilterable());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityEvolutionV2ModifyAttribute.class
				);

				// Verify mutation
				final Optional<SetAttributeSchemaFilterableMutation> filterableMutation =
					findEntitySchemaMutation(mutations, SetAttributeSchemaFilterableMutation.class);
				assertTrue(filterableMutation.isPresent(), "Expected SetAttributeSchemaFilterableMutation");
				assertEquals("code", filterableMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getAttribute("code").orElseThrow().isFilterable());
			}
		);
	}

	@DisplayName("Verify nullable=true is narrowed to non-null when annotation uses default settings")
	@Test
	void shouldNarrowNullableAttributeToNonNullWhenAnnotationUsesDefaultSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema with nullable=true
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNullableEvolutionV1.class);

				// Verify initial state: attribute is nullable
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						GetterBasedEntityNullableEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(
					initialSchema.getAttribute("code").orElseThrow().isNullable(),
					"Initial `code` attribute is expected to be nullable."
				);

				// Re-analyze with V2 that uses default @Attribute (nullable=false)
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityNullableEvolutionV2NarrowToNonNull.class
				);

				// Expected mutation: nullable flipped to false
				final Optional<SetAttributeSchemaNullableMutation> nullableMutation =
					findEntitySchemaMutation(mutations, SetAttributeSchemaNullableMutation.class);
				assertTrue(
					nullableMutation.isPresent(),
					"Expected SetAttributeSchemaNullableMutation flipping `code` to non-null."
				);
				assertEquals("code", nullableMutation.get().getName());
				assertFalse(
					nullableMutation.get().isNullable(),
					"Expected the nullable mutation to set nullable=false."
				);

				// Verify schema is now non-null
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						GetterBasedEntityNullableEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(
					updatedSchema.getAttribute("code").orElseThrow().isNullable(),
					"`code` attribute is expected to be non-null after re-analysis with default @Attribute."
				);
			}
		);
	}

	@DisplayName("Verify a range default value is replaced by a range whose bounds merely encode to the same numbers")
	@Test
	void shouldReplaceRangeDefaultValueWhenNewRangeDiffersOnlyInScale() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityDefaultValueEvolutionV1.class);
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						GetterBasedEntityDefaultValueEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertEquals(
					"[10,20]", String.valueOf(initialSchema.getAttribute("range").orElseThrow().getDefaultValue())
				);

				// the new range is `equals` to the stored one, because the equality of a range is that of its
				// encoded bounds
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityDefaultValueEvolutionV2RescaledRange.class
				);

				final Optional<ModifyAttributeSchemaDefaultValueMutation> defaultValueMutation =
					findEntitySchemaMutation(mutations, ModifyAttributeSchemaDefaultValueMutation.class);
				assertTrue(
					defaultValueMutation.isPresent(),
					"Expected ModifyAttributeSchemaDefaultValueMutation but got: " + Arrays.toString(mutations)
				);
				assertEquals("range", defaultValueMutation.get().getName());
				assertEquals("[1.0,2.0]", String.valueOf(defaultValueMutation.get().getDefaultValue()));

				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						GetterBasedEntityDefaultValueEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertEquals(
					"[1.0,2.0]", String.valueOf(updatedSchema.getAttribute("range").orElseThrow().getDefaultValue())
				);
			}
		);
	}

	@DisplayName("Verify that analyzing a model with an unchanged range default value again produces no mutations")
	@Test
	void shouldProduceNoMutationsWhenRangeDefaultValueIsUnchanged() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityDefaultValueEvolutionV1.class);

				// the getter builds a new instance of the range on every call, so the second analysis compares two
				// distinct instances of the same range - a mutation follows only when both the analysis and the
				// `equals` of the rebuilt attribute schema tell them apart
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityDefaultValueEvolutionV1.class
				);

				assertEquals(
					0, mutations.length,
					"Expected no mutations but got: " + Arrays.toString(mutations)
				);
			}
		);
	}

	@DisplayName("Verify Attribute.localized=true is narrowed when annotation uses default settings")
	@Test
	void shouldNarrowAttributeLocalizedWhenAnnotationUsesDefaultSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNarrowingEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertTrue(initial.getAttribute("localizedCode").orElseThrow().isLocalized());

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				final Optional<SetAttributeSchemaLocalizedMutation> mutation = streamEntitySchemaMutations(
					mutations, SetAttributeSchemaLocalizedMutation.class)
					.filter(m -> "localizedCode".equals(m.getName()))
					.findFirst();
				assertTrue(mutation.isPresent(),
					"Expected SetAttributeSchemaLocalizedMutation(false) for `localizedCode`.");
				assertFalse(mutation.get().isLocalized());

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertFalse(updated.getAttribute("localizedCode").orElseThrow().isLocalized());
			}
		);
	}

	@DisplayName("Verify Attribute.representative=true is narrowed when annotation uses default settings")
	@Test
	void shouldNarrowAttributeRepresentativeWhenAnnotationUsesDefaultSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNarrowingEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertTrue(initial.getAttribute("representativeCode")
					.orElseThrow().isRepresentative());

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				final Optional<SetAttributeSchemaRepresentativeMutation> mutation = streamEntitySchemaMutations(
					mutations, SetAttributeSchemaRepresentativeMutation.class)
					.filter(m -> "representativeCode".equals(m.getName()))
					.findFirst();
				assertTrue(mutation.isPresent(),
					"Expected SetAttributeSchemaRepresentativeMutation(false) for `representativeCode`.");
				assertFalse(mutation.get().isRepresentative());

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertFalse(updated.getAttribute("representativeCode")
					.orElseThrow().isRepresentative());
			}
		);
	}

	@DisplayName("Verify Attribute.filterable=true is narrowed when annotation uses default settings")
	@Test
	void shouldNarrowAttributeFilterableWhenAnnotationUsesDefaultSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNarrowingEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertTrue(initial.getAttribute("filterableCode").orElseThrow()
					.isFilterableInScope(Scope.DEFAULT_SCOPE));

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				final Optional<SetAttributeSchemaFilterableMutation> mutation = streamEntitySchemaMutations(
					mutations, SetAttributeSchemaFilterableMutation.class)
					.filter(m -> "filterableCode".equals(m.getName()))
					.findFirst();
				assertTrue(mutation.isPresent(),
					"Expected SetAttributeSchemaFilterableMutation clearing filterable for `filterableCode`.");

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertFalse(updated.getAttribute("filterableCode").orElseThrow()
					.isFilterableInScope(Scope.DEFAULT_SCOPE));
			}
		);
	}

	@DisplayName("Verify Attribute.sortable=true is narrowed when annotation uses default settings")
	@Test
	void shouldNarrowAttributeSortableWhenAnnotationUsesDefaultSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNarrowingEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertTrue(initial.getAttribute("sortableCode").orElseThrow()
					.isSortableInScope(Scope.DEFAULT_SCOPE));

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				final Optional<SetAttributeSchemaSortableMutation> mutation = streamEntitySchemaMutations(
					mutations, SetAttributeSchemaSortableMutation.class)
					.filter(m -> "sortableCode".equals(m.getName()))
					.findFirst();
				assertTrue(mutation.isPresent(),
					"Expected SetAttributeSchemaSortableMutation clearing sortable for `sortableCode`.");

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertFalse(updated.getAttribute("sortableCode").orElseThrow()
					.isSortableInScope(Scope.DEFAULT_SCOPE));
			}
		);
	}

	@DisplayName("Verify Attribute.unique is narrowed to NOT_UNIQUE when annotation uses default settings")
	@Test
	void shouldNarrowAttributeUniqueWhenAnnotationUsesDefaultSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNarrowingEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertEquals(
					AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION,
					initial.getAttribute("uniqueCode").orElseThrow()
						.getUniquenessType(Scope.DEFAULT_SCOPE)
				);

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				final Optional<SetAttributeSchemaUniqueMutation> mutation = streamEntitySchemaMutations(
					mutations, SetAttributeSchemaUniqueMutation.class)
					.filter(m -> "uniqueCode".equals(m.getName()))
					.findFirst();
				assertTrue(mutation.isPresent(),
					"Expected SetAttributeSchemaUniqueMutation(NOT_UNIQUE) for `uniqueCode`.");
				assertEquals(AttributeUniquenessType.NOT_UNIQUE, mutation.get().getUnique());

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertEquals(
					AttributeUniquenessType.NOT_UNIQUE,
					updated.getAttribute("uniqueCode").orElseThrow()
						.getUniquenessType(Scope.DEFAULT_SCOPE)
				);
			}
		);
	}

	@DisplayName("Verify Attribute.unique within-locale is narrowed to within-collection when annotation switches kind")
	@Test
	void shouldNarrowAttributeUniqueWithinLocaleToCollectionWhenAnnotationSwitchesKind() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityUniquenessKindEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityUniquenessKindEvolutionV1.ENTITY_NAME).orElseThrow();
				assertEquals(
					AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION_LOCALE,
					initial.getAttribute("localeUniqueCode").orElseThrow()
						.getUniquenessType(Scope.DEFAULT_SCOPE)
				);

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityUniquenessKindEvolutionV2SwitchToCollection.class
				);

				final Optional<SetAttributeSchemaUniqueMutation> mutation = streamEntitySchemaMutations(
					mutations, SetAttributeSchemaUniqueMutation.class)
					.filter(m -> "localeUniqueCode".equals(m.getName()))
					.findFirst();
				assertTrue(mutation.isPresent(),
					"Expected SetAttributeSchemaUniqueMutation(UNIQUE_WITHIN_COLLECTION) for `localeUniqueCode`.");
				assertEquals(AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION, mutation.get().getUnique());

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityUniquenessKindEvolutionV1.ENTITY_NAME).orElseThrow();
				assertEquals(
					AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION,
					updated.getAttribute("localeUniqueCode").orElseThrow()
						.getUniquenessType(Scope.DEFAULT_SCOPE)
				);
			}
		);
	}

	@DisplayName("Verify global Attribute.uniqueGlobally within-locale is narrowed to within-catalog when annotation switches kind")
	@Test
	void shouldNarrowGlobalAttributeUniqueGloballyWithinCatalogLocaleToCatalogWhenAnnotationSwitchesKind() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityUniquenessKindEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityUniquenessKindEvolutionV1.ENTITY_NAME).orElseThrow();
				final GlobalAttributeSchema initialGlobal = (GlobalAttributeSchema) initial
					.getAttribute("globalLocaleUniqueCode").orElseThrow();
				assertEquals(
					GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG_LOCALE,
					initialGlobal.getGlobalUniquenessType(Scope.DEFAULT_SCOPE)
				);

				analyzeAndCaptureMutations(
					session, GetterBasedEntityUniquenessKindEvolutionV2SwitchToCollection.class
				);

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityUniquenessKindEvolutionV1.ENTITY_NAME).orElseThrow();
				final GlobalAttributeSchema updatedGlobal = (GlobalAttributeSchema) updated
					.getAttribute("globalLocaleUniqueCode").orElseThrow();
				assertEquals(
					GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG,
					updatedGlobal.getGlobalUniquenessType(Scope.DEFAULT_SCOPE)
				);
			}
		);
	}

	@DisplayName("Verify per-scope Attribute.unique within-locale is narrowed to within-collection when annotation switches kind")
	@Test
	void shouldNarrowPerScopeAttributeUniqueWithinLocaleToCollectionWhenAnnotationSwitchesKind() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityUniquenessKindEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityUniquenessKindEvolutionV1.ENTITY_NAME).orElseThrow();
				assertEquals(
					AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION_LOCALE,
					initial.getAttribute("scopedLocaleUniqueCode").orElseThrow()
						.getUniquenessType(Scope.LIVE)
				);

				analyzeAndCaptureMutations(
					session, GetterBasedEntityUniquenessKindEvolutionV2SwitchToCollection.class
				);

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityUniquenessKindEvolutionV1.ENTITY_NAME).orElseThrow();
				assertEquals(
					AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION,
					updated.getAttribute("scopedLocaleUniqueCode").orElseThrow()
						.getUniquenessType(Scope.LIVE)
				);
			}
		);
	}

	@DisplayName("Verify re-analyzing an already-narrowed schema produces no further entity-schema mutations")
	@Test
	void shouldProduceNoMutationsWhenAlreadyNarrowedSchemaReanalyzed() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNarrowingEvolutionV1.class);

				// First narrowing pass converges the schema to all-default flag values.
				analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				// Second pass over the same narrowed model must be idempotent.
				final LocalCatalogSchemaMutation[] secondPass = analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				final long entityMutationCount = streamEntitySchemaMutations(
					secondPass, EntitySchemaMutation.class).count();
				assertEquals(
					0L, entityMutationCount,
					"Re-analyzing an already-narrowed schema must not emit further entity-schema mutations."
				);
			}
		);
	}

	@DisplayName("Verify per-scope Attribute.filterable/sortable are narrowed when annotation drops the scoped flags")
	@Test
	void shouldNarrowPerScopeAttributeFilterableAndSortableWhenAnnotationDropsScopedFlags() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityScopedFlagsEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityScopedFlagsEvolutionV1.ENTITY_NAME).orElseThrow();
				assertTrue(initial.getAttribute("scopedFlags").orElseThrow()
					.isFilterableInScope(Scope.LIVE));
				assertTrue(initial.getAttribute("scopedFlags").orElseThrow()
					.isSortableInScope(Scope.LIVE));

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityScopedFlagsEvolutionV2NarrowFlags.class
				);

				final Optional<SetAttributeSchemaFilterableMutation> filterableMutation =
					streamEntitySchemaMutations(mutations, SetAttributeSchemaFilterableMutation.class)
						.filter(m -> "scopedFlags".equals(m.getName()))
						.findFirst();
				assertTrue(filterableMutation.isPresent(),
					"Expected SetAttributeSchemaFilterableMutation clearing the scope for `scopedFlags`.");
				final Optional<SetAttributeSchemaSortableMutation> sortableMutation =
					streamEntitySchemaMutations(mutations, SetAttributeSchemaSortableMutation.class)
						.filter(m -> "scopedFlags".equals(m.getName()))
						.findFirst();
				assertTrue(sortableMutation.isPresent(),
					"Expected SetAttributeSchemaSortableMutation clearing the scope for `scopedFlags`.");

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityScopedFlagsEvolutionV1.ENTITY_NAME).orElseThrow();
				assertFalse(updated.getAttribute("scopedFlags").orElseThrow()
					.isFilterableInScope(Scope.LIVE));
				assertFalse(updated.getAttribute("scopedFlags").orElseThrow()
					.isSortableInScope(Scope.LIVE));
			}
		);
	}

	@DisplayName("Verify Reference.faceted=true is narrowed when annotation uses default settings")
	@Test
	void shouldNarrowReferenceFacetedWhenAnnotationUsesDefaultSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNarrowingEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertTrue(initial.getReferenceOrThrowException("facetedReference")
					.isFacetedInScope(Scope.DEFAULT_SCOPE));

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				final Optional<SetReferenceSchemaFacetedMutation> mutation = streamEntitySchemaMutations(
					mutations, SetReferenceSchemaFacetedMutation.class)
					.filter(m -> "facetedReference".equals(m.getName()))
					.findFirst();
				assertTrue(mutation.isPresent(),
					"Expected SetReferenceSchemaFacetedMutation clearing faceted for `facetedReference`.");

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertFalse(updated.getReferenceOrThrowException("facetedReference")
					.isFacetedInScope(Scope.DEFAULT_SCOPE));
			}
		);
	}

	@DisplayName("Verify AssociatedData.nullable=true is narrowed when annotation uses default settings")
	@Test
	void shouldNarrowAssociatedDataNullableWhenAnnotationUsesDefaultSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNarrowingEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertTrue(initial.getAssociatedData("nullableAssoc").orElseThrow().isNullable());

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				final Optional<SetAssociatedDataSchemaNullableMutation> mutation = streamEntitySchemaMutations(
					mutations, SetAssociatedDataSchemaNullableMutation.class)
					.filter(m -> "nullableAssoc".equals(m.getName()))
					.findFirst();
				assertTrue(mutation.isPresent(),
					"Expected SetAssociatedDataSchemaNullableMutation(false) for `nullableAssoc`.");
				assertFalse(mutation.get().isNullable());

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertFalse(updated.getAssociatedData("nullableAssoc").orElseThrow().isNullable());
			}
		);
	}

	@DisplayName("Verify AssociatedData.localized=true is narrowed when annotation uses default settings")
	@Test
	void shouldNarrowAssociatedDataLocalizedWhenAnnotationUsesDefaultSettings() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityNarrowingEvolutionV1.class);
				final SealedEntitySchema initial = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertTrue(initial.getAssociatedData("localizedAssoc").orElseThrow().isLocalized());

				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityNarrowingEvolutionV2NarrowAll.class
				);

				final Optional<SetAssociatedDataSchemaLocalizedMutation> mutation = streamEntitySchemaMutations(
					mutations, SetAssociatedDataSchemaLocalizedMutation.class)
					.filter(m -> "localizedAssoc".equals(m.getName()))
					.findFirst();
				assertTrue(mutation.isPresent(),
					"Expected SetAssociatedDataSchemaLocalizedMutation(false) for `localizedAssoc`.");
				assertFalse(mutation.get().isLocalized());

				final SealedEntitySchema updated = session.getEntitySchema(
					GetterBasedEntityNarrowingEvolutionV1.ENTITY_NAME).orElseThrow();
				assertFalse(updated.getAssociatedData("localizedAssoc").orElseThrow().isLocalized());
			}
		);
	}

	@DisplayName("Verify CreateAssociatedDataSchemaMutation generated when adding associated data to getter-based entity")
	@Test
	void shouldGenerateCreateAssociatedDataMutationWhenAddingAssociatedDataToGetterBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(GetterBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getAssociatedData("referencedFiles").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityEvolutionV2AddAssociatedData.class
				);

				// Verify mutation
				final Optional<CreateAssociatedDataSchemaMutation> associatedDataMutation =
					findEntitySchemaMutation(mutations, CreateAssociatedDataSchemaMutation.class);
				assertTrue(associatedDataMutation.isPresent(), "Expected CreateAssociatedDataSchemaMutation");
				assertEquals("referencedFiles", associatedDataMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getAssociatedData("referencedFiles").isPresent());
			}
		);
	}

	@DisplayName("Verify CreateReferenceSchemaMutation generated when adding reference to getter-based entity")
	@Test
	void shouldGenerateCreateReferenceMutationWhenAddingReferenceToGetterBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(GetterBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getReference("category").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityEvolutionV2AddReference.class
				);

				// Verify mutation
				final Optional<CreateReferenceSchemaMutation> referenceMutation =
					findEntitySchemaMutation(mutations, CreateReferenceSchemaMutation.class);
				assertTrue(referenceMutation.isPresent(), "Expected CreateReferenceSchemaMutation");
				assertEquals("category", referenceMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getReference("category").isPresent());
			}
		);
	}

	@DisplayName("Verify SetReferenceSchemaFacetedMutation generated when modifying reference in getter-based entity")
	@Test
	void shouldGenerateSetReferenceFacetedMutationWhenModifyingReferenceInGetterBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(GetterBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getReference("marketingBrand").orElseThrow().isFaceted());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityEvolutionV2ModifyReference.class
				);

				// Verify mutation
				final Optional<SetReferenceSchemaFacetedMutation> facetedMutation =
					findEntitySchemaMutation(mutations, SetReferenceSchemaFacetedMutation.class);
				assertTrue(facetedMutation.isPresent(), "Expected SetReferenceSchemaFacetedMutation");
				assertEquals("marketingBrand", facetedMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getReference("marketingBrand").orElseThrow().isFaceted());
			}
		);
	}

	@DisplayName("Verify ModifyReferenceAttributeSchemaMutation generated when adding attribute to reference in getter-based entity")
	@Test
	void shouldGenerateModifyReferenceAttributeMutationWhenAddingAttributeToReferenceInGetterBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(GetterBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getReference("marketingBrand")
					            .orElseThrow()
					            .getAttribute("inceptionYear")
					            .isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityEvolutionV2AddRefAttribute.class
				);

				// Verify mutation
				final Optional<ModifyReferenceAttributeSchemaMutation> refAttributeMutation =
					findEntitySchemaMutation(mutations, ModifyReferenceAttributeSchemaMutation.class);
				assertTrue(refAttributeMutation.isPresent(), "Expected ModifyReferenceAttributeSchemaMutation");
				assertEquals("marketingBrand", refAttributeMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getReference("marketingBrand")
					           .orElseThrow()
					           .getAttribute("inceptionYear")
					           .isPresent());
			}
		);
	}

	@DisplayName("Verify CreateSortableAttributeCompoundSchemaMutation generated when adding compound to getter-based entity")
	@Test
	void shouldGenerateCreateSortableCompoundMutationWhenAddingCompoundToGetterBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(GetterBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getSortableAttributeCompound("codeNameCompound").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityEvolutionV2AddCompound.class
				);

				// Verify mutation
				final Optional<CreateSortableAttributeCompoundSchemaMutation> compoundMutation =
					findEntitySchemaMutation(mutations, CreateSortableAttributeCompoundSchemaMutation.class);
				assertTrue(compoundMutation.isPresent(), "Expected CreateSortableAttributeCompoundSchemaMutation");
				assertEquals("codeNameCompound", compoundMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						GetterBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getSortableAttributeCompound("codeNameCompound").isPresent());
			}
		);
	}

	@DisplayName("Verify CreateAttributeSchemaMutation generated when adding attribute to field-based entity")
	@Test
	void shouldGenerateCreateAttributeMutationWhenAddingAttributeToFieldBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(FieldBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getAttribute("name").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, FieldBasedEntityEvolutionV2AddAttribute.class
				);

				// Verify mutation
				final Optional<CreateAttributeSchemaMutation> attributeMutation =
					findEntitySchemaMutation(mutations, CreateAttributeSchemaMutation.class);
				assertTrue(attributeMutation.isPresent(), "Expected CreateAttributeSchemaMutation");
				assertEquals("name", attributeMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getAttribute("name").isPresent());
			}
		);
	}

	@DisplayName("Verify SetAttributeSchemaFilterableMutation generated when modifying attribute in field-based entity")
	@Test
	void shouldGenerateSetAttributeFilterableMutationWhenModifyingAttributeInFieldBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(FieldBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getAttribute("code").orElseThrow().isFilterable());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, FieldBasedEntityEvolutionV2ModifyAttribute.class
				);

				// Verify mutation
				final Optional<SetAttributeSchemaFilterableMutation> filterableMutation =
					findEntitySchemaMutation(mutations, SetAttributeSchemaFilterableMutation.class);
				assertTrue(filterableMutation.isPresent(), "Expected SetAttributeSchemaFilterableMutation");
				assertEquals("code", filterableMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getAttribute("code").orElseThrow().isFilterable());
			}
		);
	}

	@DisplayName("Verify CreateAssociatedDataSchemaMutation generated when adding associated data to field-based entity")
	@Test
	void shouldGenerateCreateAssociatedDataMutationWhenAddingAssociatedDataToFieldBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(FieldBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getAssociatedData("referencedFiles").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, FieldBasedEntityEvolutionV2AddAssociatedData.class
				);

				// Verify mutation
				final Optional<CreateAssociatedDataSchemaMutation> associatedDataMutation =
					findEntitySchemaMutation(mutations, CreateAssociatedDataSchemaMutation.class);
				assertTrue(associatedDataMutation.isPresent(), "Expected CreateAssociatedDataSchemaMutation");
				assertEquals("referencedFiles", associatedDataMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getAssociatedData("referencedFiles").isPresent());
			}
		);
	}

	@DisplayName("Verify CreateReferenceSchemaMutation generated when adding reference to field-based entity")
	@Test
	void shouldGenerateCreateReferenceMutationWhenAddingReferenceToFieldBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(FieldBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getReference("category").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, FieldBasedEntityEvolutionV2AddReference.class
				);

				// Verify mutation
				final Optional<CreateReferenceSchemaMutation> referenceMutation =
					findEntitySchemaMutation(mutations, CreateReferenceSchemaMutation.class);
				assertTrue(referenceMutation.isPresent(), "Expected CreateReferenceSchemaMutation");
				assertEquals("category", referenceMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getReference("category").isPresent());
			}
		);
	}

	@DisplayName("Verify SetReferenceSchemaFacetedMutation generated when modifying reference in field-based entity")
	@Test
	void shouldGenerateSetReferenceFacetedMutationWhenModifyingReferenceInFieldBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(FieldBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getReference("marketingBrand").orElseThrow().isFaceted());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, FieldBasedEntityEvolutionV2ModifyReference.class
				);

				// Verify mutation
				final Optional<SetReferenceSchemaFacetedMutation> facetedMutation =
					findEntitySchemaMutation(mutations, SetReferenceSchemaFacetedMutation.class);
				assertTrue(facetedMutation.isPresent(), "Expected SetReferenceSchemaFacetedMutation");
				assertEquals("marketingBrand", facetedMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getReference("marketingBrand").orElseThrow().isFaceted());
			}
		);
	}

	@DisplayName("Verify ModifyReferenceAttributeSchemaMutation generated when adding attribute to reference in field-based entity")
	@Test
	void shouldGenerateModifyReferenceAttributeMutationWhenAddingAttributeToReferenceInFieldBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(FieldBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getReference("marketingBrand")
					            .orElseThrow()
					            .getAttribute("inceptionYear")
					            .isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, FieldBasedEntityEvolutionV2AddRefAttribute.class
				);

				// Verify mutation
				final Optional<ModifyReferenceAttributeSchemaMutation> refAttributeMutation =
					findEntitySchemaMutation(mutations, ModifyReferenceAttributeSchemaMutation.class);
				assertTrue(refAttributeMutation.isPresent(), "Expected ModifyReferenceAttributeSchemaMutation");
				assertEquals("marketingBrand", refAttributeMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getReference("marketingBrand")
					           .orElseThrow()
					           .getAttribute("inceptionYear")
					           .isPresent());
			}
		);
	}

	@DisplayName("Verify CreateSortableAttributeCompoundSchemaMutation generated when adding compound to field-based entity")
	@Test
	void shouldGenerateCreateSortableCompoundMutationWhenAddingCompoundToFieldBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(FieldBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getSortableAttributeCompound("codeNameCompound").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, FieldBasedEntityEvolutionV2AddCompound.class
				);

				// Verify mutation
				final Optional<CreateSortableAttributeCompoundSchemaMutation> compoundMutation =
					findEntitySchemaMutation(mutations, CreateSortableAttributeCompoundSchemaMutation.class);
				assertTrue(compoundMutation.isPresent(), "Expected CreateSortableAttributeCompoundSchemaMutation");
				assertEquals("codeNameCompound", compoundMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						FieldBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getSortableAttributeCompound("codeNameCompound").isPresent());
			}
		);
	}

	@DisplayName("Verify CreateAttributeSchemaMutation generated when adding attribute to record-based entity")
	@Test
	void shouldGenerateCreateAttributeMutationWhenAddingAttributeToRecordBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(RecordBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getAttribute("name").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, RecordBasedEntityEvolutionV2AddAttribute.class
				);

				// Verify mutation
				final Optional<CreateAttributeSchemaMutation> attributeMutation =
					findEntitySchemaMutation(mutations, CreateAttributeSchemaMutation.class);
				assertTrue(attributeMutation.isPresent(), "Expected CreateAttributeSchemaMutation");
				assertEquals("name", attributeMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getAttribute("name").isPresent());
			}
		);
	}

	@DisplayName("Verify SetAttributeSchemaFilterableMutation generated when modifying attribute in record-based entity")
	@Test
	void shouldGenerateSetAttributeFilterableMutationWhenModifyingAttributeInRecordBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(RecordBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getAttribute("code").orElseThrow().isFilterable());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, RecordBasedEntityEvolutionV2ModifyAttribute.class
				);

				// Verify mutation
				final Optional<SetAttributeSchemaFilterableMutation> filterableMutation =
					findEntitySchemaMutation(mutations, SetAttributeSchemaFilterableMutation.class);
				assertTrue(filterableMutation.isPresent(), "Expected SetAttributeSchemaFilterableMutation");
				assertEquals("code", filterableMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getAttribute("code").orElseThrow().isFilterable());
			}
		);
	}

	@DisplayName("Verify CreateAssociatedDataSchemaMutation generated when adding associated data to record-based entity")
	@Test
	void shouldGenerateCreateAssociatedDataMutationWhenAddingAssociatedDataToRecordBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(RecordBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getAssociatedData("referencedFiles").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, RecordBasedEntityEvolutionV2AddAssociatedData.class
				);

				// Verify mutation
				final Optional<CreateAssociatedDataSchemaMutation> associatedDataMutation =
					findEntitySchemaMutation(mutations, CreateAssociatedDataSchemaMutation.class);
				assertTrue(associatedDataMutation.isPresent(), "Expected CreateAssociatedDataSchemaMutation");
				assertEquals("referencedFiles", associatedDataMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getAssociatedData("referencedFiles").isPresent());
			}
		);
	}

	@DisplayName("Verify CreateReferenceSchemaMutation generated when adding reference to record-based entity")
	@Test
	void shouldGenerateCreateReferenceMutationWhenAddingReferenceToRecordBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(RecordBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getReference("category").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, RecordBasedEntityEvolutionV2AddReference.class
				);

				// Verify mutation
				final Optional<CreateReferenceSchemaMutation> referenceMutation =
					findEntitySchemaMutation(mutations, CreateReferenceSchemaMutation.class);
				assertTrue(referenceMutation.isPresent(), "Expected CreateReferenceSchemaMutation");
				assertEquals("category", referenceMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getReference("category").isPresent());
			}
		);
	}

	@DisplayName("Verify SetReferenceSchemaFacetedMutation generated when modifying reference in record-based entity")
	@Test
	void shouldGenerateSetReferenceFacetedMutationWhenModifyingReferenceInRecordBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(RecordBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getReference("marketingBrand").orElseThrow().isFaceted());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, RecordBasedEntityEvolutionV2ModifyReference.class
				);

				// Verify mutation
				final Optional<SetReferenceSchemaFacetedMutation> facetedMutation =
					findEntitySchemaMutation(mutations, SetReferenceSchemaFacetedMutation.class);
				assertTrue(facetedMutation.isPresent(), "Expected SetReferenceSchemaFacetedMutation");
				assertEquals("marketingBrand", facetedMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getReference("marketingBrand").orElseThrow().isFaceted());
			}
		);
	}

	@DisplayName("Verify ModifyReferenceAttributeSchemaMutation generated when adding attribute to reference in record-based entity")
	@Test
	void shouldGenerateModifyReferenceAttributeMutationWhenAddingAttributeToReferenceInRecordBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(RecordBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getReference("marketingBrand")
					            .orElseThrow()
					            .getAttribute("inceptionYear")
					            .isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, RecordBasedEntityEvolutionV2AddRefAttribute.class
				);

				// Verify mutation
				final Optional<ModifyReferenceAttributeSchemaMutation> refAttributeMutation =
					findEntitySchemaMutation(mutations, ModifyReferenceAttributeSchemaMutation.class);
				assertTrue(refAttributeMutation.isPresent(), "Expected ModifyReferenceAttributeSchemaMutation");
				assertEquals("marketingBrand", refAttributeMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getReference("marketingBrand")
					           .orElseThrow()
					           .getAttribute("inceptionYear")
					           .isPresent());
			}
		);
	}

	@DisplayName("Verify CreateSortableAttributeCompoundSchemaMutation generated when adding compound to record-based entity")
	@Test
	void shouldGenerateCreateSortableCompoundMutationWhenAddingCompoundToRecordBasedEntity() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Create initial schema
				session.defineEntitySchemaFromModelClass(RecordBasedEntityEvolutionV1.class);

				// Verify initial state
				final SealedEntitySchema initialSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertFalse(initialSchema.getSortableAttributeCompound("codeNameCompound").isPresent());

				// Evolve schema
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, RecordBasedEntityEvolutionV2AddCompound.class
				);

				// Verify mutation
				final Optional<CreateSortableAttributeCompoundSchemaMutation> compoundMutation =
					findEntitySchemaMutation(mutations, CreateSortableAttributeCompoundSchemaMutation.class);
				assertTrue(compoundMutation.isPresent(), "Expected CreateSortableAttributeCompoundSchemaMutation");
				assertEquals("codeNameCompound", compoundMutation.get().getName());

				// Verify schema updated
				final SealedEntitySchema updatedSchema = session.getEntitySchema(
						RecordBasedEntityEvolutionV1.ENTITY_NAME)
					.orElseThrow();
				assertTrue(updatedSchema.getSortableAttributeCompound("codeNameCompound").isPresent());
			}
		);
	}

	@DisplayName("Verify that enum attributes are converted to String type")
	@Test
	void shouldConvertEnumAttributeToStringType() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityEvolutionV1.class);
				session.defineEntitySchemaFromModelClass(GetterBasedEntityEvolutionV2EnumAttribute.class);

				final SealedEntitySchema schema = session.getEntitySchema(
					GetterBasedEntityEvolutionV1.ENTITY_NAME
				).orElseThrow();

				final AttributeSchemaContract priorityAttr = schema.getAttribute("priority").orElseThrow();
				assertSame(String.class, priorityAttr.getType(), "Enum attribute should be converted to String type");
			}
		);
	}

	@DisplayName("Verify that @ReferenceRef properly updates reflected references")
	@Test
	void shouldUpdateReflectedReferenceViaReferenceRefAnnotation() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// First define the Brand entity with its reference
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityEvolutionV1WithReflectedRef.Brand.class
				);
				// Then define the main entity with reflected reference
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityEvolutionV1WithReflectedRef.class
				);

				// Now evolve with V2 that adds attribute via @ReferenceRef
				final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
					session, GetterBasedEntityEvolutionV2ModifyReflectedRef.class
				);

				// Should generate mutation for new attribute on reflected reference
				final Optional<CreateAttributeSchemaMutation> mutation =
					findEntitySchemaMutation(mutations, CreateAttributeSchemaMutation.class);

				assertTrue(
					mutation.isPresent(),
					"Expected CreateAttributeSchemaMutation for brandNote attribute"
				);
				assertEquals("brandNote", mutation.get().getName());
			}
		);
	}

	@DisplayName("@Reference + @ReferenceRef on the same reference must not corrupt attribute schema")
	@Test
	void shouldDefineReferenceWithDescriptionWhenAlsoMappedViaReferenceRef() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// V1 persists the entity with the reference but no attributes on the reference DTO
				// so that the "update round" (V2) is the one that actually creates the attribute.
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityWithReferenceAndReferenceRef.MarketingBrand.class
				);
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityWithReferenceAndReferenceRefV1.class
				);

				// V2 adds the `market` attribute via two getters pointing at the same reference:
				// - mandatory `getMarketingBrand()`           with `@Reference` (carries description)
				// - optional  `getMarketingBrandIfExists()`   with `@ReferenceRef("marketingBrand")`
				// The first analyzer pass (`@Reference`) creates the attribute with a follow-up
				// `ModifyAttributeSchemaDescriptionMutation`; the second pass (`@ReferenceRef`)
				// re-scans the reference DTO and must reuse the already-created attribute schema
				// instead of re-creating it with a conflicting `CreateAttributeSchemaMutation`.
				final LocalCatalogSchemaMutation[] mutations =
					analyzeAndCaptureMutations(session, GetterBasedEntityWithReferenceAndReferenceRef.class);

				// Exactly one CreateAttributeSchemaMutation for `market` — guards against the
				// duplicate-create regression that originally surfaced this bug.
				final long createMarketCount = streamEntitySchemaMutations(mutations, CreateAttributeSchemaMutation.class)
					.filter(it -> GetterBasedEntityWithReferenceAndReferenceRef.ATTRIBUTE_NAME.equals(it.getName()))
					.count();
				assertEquals(
					1L, createMarketCount,
					"Expected exactly one CreateAttributeSchemaMutation for `market`, found " + createMarketCount
				);

				// No RemoveAttributeSchemaMutation should be emitted — the second analyzer pass must
				// not scrub-and-recreate the attribute the first pass already created.
				final long removeMarketCount = streamEntitySchemaMutations(mutations, RemoveAttributeSchemaMutation.class)
					.filter(it -> GetterBasedEntityWithReferenceAndReferenceRef.ATTRIBUTE_NAME.equals(it.getName()))
					.count();
				assertEquals(
					0L, removeMarketCount,
					"No RemoveAttributeSchemaMutation for `market` expected, found " + removeMarketCount
				);

				// V1 already created `marketingBrand`, so the V2 analyzer round must not emit any
				// further CreateReferenceSchemaMutation for it.
				final long createReferenceCount = streamEntitySchemaMutations(mutations, CreateReferenceSchemaMutation.class)
					.filter(it -> GetterBasedEntityWithReferenceAndReferenceRef.REFERENCE_NAME.equals(it.getName()))
					.count();
				assertEquals(
					0L, createReferenceCount,
					"No CreateReferenceSchemaMutation for `marketingBrand` expected (V1 already created it)," +
						" found " + createReferenceCount
				);

				final SealedEntitySchema entitySchema = session.getEntitySchema(
					GetterBasedEntityWithReferenceAndReferenceRef.ENTITY_NAME
				).orElseThrow();

				final ReferenceSchemaContract reference = entitySchema
					.getReference(GetterBasedEntityWithReferenceAndReferenceRef.REFERENCE_NAME)
					.orElseThrow();

				assertEquals(
					GetterBasedEntityWithReferenceAndReferenceRef.REFERENCE_DESCRIPTION,
					reference.getDescription(),
					"Reference description from @Reference annotation must be preserved."
				);

				final AttributeSchemaContract attribute = reference
					.getAttribute(GetterBasedEntityWithReferenceAndReferenceRef.ATTRIBUTE_NAME)
					.orElseThrow();

				assertEquals(
					GetterBasedEntityWithReferenceAndReferenceRef.ATTRIBUTE_DESCRIPTION,
					attribute.getDescription(),
					"Attribute description from the reference DTO must be preserved."
				);
				assertSame(
					String.class, attribute.getType(),
					"Attribute type must remain String after the second analyzer pass."
				);
			}
		);
	}

	@DisplayName("@ReflectedReference + @ReferenceRef on the same reference must not corrupt attribute schema")
	@Test
	void shouldDefineReflectedReferenceWithDescriptionWhenAlsoMappedViaReferenceRef() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Persist Brand (the source entity holding the standard `products` reference) and the
				// V1 entity with the reflected `marketingBrand` mirror, which carries no attributes
				// yet. The "update round" (V2) is the one that actually creates the `market` attribute
				// on the reflected reference.
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityWithReflectedReferenceAndReferenceRef.Brand.class
				);
				session.defineEntitySchemaFromModelClass(
					GetterBasedEntityWithReflectedReferenceAndReferenceRefV1.class
				);

				// V2 adds the `market` attribute via two getters pointing at the same reflected
				// reference:
				// - mandatory `getMarketingBrand()`           with `@ReflectedReference("products")`
				// - optional  `getMarketingBrandIfExists()`   with `@ReferenceRef("marketingBrand")`
				// The first analyzer pass (`@ReflectedReference`) calls `withReflectedReferenceToEntity`
				// once, the second pass (`@ReferenceRef`) calls it a second time. The second call must
				// not re-emit the inherited attribute create on top of an already-mutated base — the
				// reflected counterpart of the original ReferenceSchemaBuilder bug.
				final LocalCatalogSchemaMutation[] mutations =
					analyzeAndCaptureMutations(session, GetterBasedEntityWithReflectedReferenceAndReferenceRef.class);

				// Exactly one CreateAttributeSchemaMutation for `market` — guards against the
				// duplicate-create regression on the reflected sibling builder.
				final long createMarketCount = streamEntitySchemaMutations(mutations, CreateAttributeSchemaMutation.class)
					.filter(it -> GetterBasedEntityWithReflectedReferenceAndReferenceRef.ATTRIBUTE_NAME.equals(it.getName()))
					.count();
				assertEquals(
					1L, createMarketCount,
					"Expected exactly one CreateAttributeSchemaMutation for `market` on the reflected reference," +
						" found " + createMarketCount
				);

				// No RemoveAttributeSchemaMutation should be emitted on the reflected reference either.
				final long removeMarketCount = streamEntitySchemaMutations(mutations, RemoveAttributeSchemaMutation.class)
					.filter(it -> GetterBasedEntityWithReflectedReferenceAndReferenceRef.ATTRIBUTE_NAME.equals(it.getName()))
					.count();
				assertEquals(
					0L, removeMarketCount,
					"No RemoveAttributeSchemaMutation for `market` expected, found " + removeMarketCount
				);

				final SealedEntitySchema entitySchema = session.getEntitySchema(
					GetterBasedEntityWithReflectedReferenceAndReferenceRef.ENTITY_NAME
				).orElseThrow();

				final ReferenceSchemaContract reference = entitySchema
					.getReference(GetterBasedEntityWithReflectedReferenceAndReferenceRef.REFERENCE_NAME)
					.orElseThrow();

				final AttributeSchemaContract attribute = reference
					.getAttribute(GetterBasedEntityWithReflectedReferenceAndReferenceRef.ATTRIBUTE_NAME)
					.orElseThrow();

				assertEquals(
					GetterBasedEntityWithReflectedReferenceAndReferenceRef.ATTRIBUTE_DESCRIPTION,
					attribute.getDescription(),
					"Attribute description from the reflected DTO must be preserved."
				);
				assertSame(
					String.class, attribute.getType(),
					"Attribute type must remain String after the second analyzer pass."
				);
			}
		);
	}

	@DisplayName("Verify no duplicate mutations for already-global attributes")
	@Test
	void shouldNotGenerateDuplicateGlobalAttributeMutation() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// Define schema with global attribute
				session.defineEntitySchemaFromModelClass(EntityWithGlobalAttributeForEvolution.class);

				// Verify schema has the attribute as global
				final SealedEntitySchema schema = session.getEntitySchema(
					EntityWithGlobalAttributeForEvolution.ENTITY_NAME
				).orElseThrow();

				assertTrue(schema.getAttribute("globalCode").isPresent());

				// Verify the representative flag is set on the global attribute
				final AttributeSchemaContract globalCodeAttribute = schema.getAttribute("globalCode").orElseThrow();
				assertTrue(
					globalCodeAttribute.isRepresentative(),
					"Global attribute should have representative flag set"
				);

				// Re-analyze same class - should produce no mutations
				final LocalCatalogSchemaMutation[] mutations =
					analyzeAndCaptureMutations(session, EntityWithGlobalAttributeForEvolution.class);

				// Should produce no entity schema mutations since schema is unchanged
				final long entityMutationCount = Arrays.stream(mutations)
					.filter(ModifyEntitySchemaMutation.class::isInstance)
					.map(ModifyEntitySchemaMutation.class::cast)
					.flatMap(m -> Arrays.stream(m.getSchemaMutations()))
					.count();

				assertEquals(
					0, entityMutationCount,
					"Should not generate mutations for already-defined global attribute"
				);
			}
		);
	}

	@DisplayName("Verify exception when creating standard reference over reflected reference")
	@Test
	void shouldThrowExceptionWhenCreatingStandardReferenceOverReflected() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// First define Brand and Product with reflected reference
				session.defineEntitySchemaFromModelClass(
					EntityWithReflectedReferenceConflict.Brand.class
				);
				session.defineEntitySchemaFromModelClass(
					EntityWithReflectedReferenceConflict.Product.class
				);

				// Now try to define InvalidProduct which tries standard ref over reflected
				assertThrows(
					SchemaClassInvalidException.class,
					() -> session.defineEntitySchemaFromModelClass(
						EntityWithReflectedReferenceConflict.InvalidProduct.class
					),
					"Should throw exception when trying to create standard reference " +
						"where reflected reference already exists"
				);
			}
		);
	}

	@DisplayName(
		"extractDefaultValue propagates Error for non-default methods"
	)
	@Test
	void shouldPropagateErrorFromExtractDefaultValueWhenNoDefaultImpl() {
		// After fix: extractDefaultValue re-throws Error subclasses
		// (e.g., AbstractMethodError) instead of swallowing them.
		// getCode() has no default implementation, so unreflectSpecial
		// throws AbstractMethodError which must not be caught.
		final Method getter = assertDoesNotThrow(
			() -> GetterBasedEntity.class.getMethod("getCode")
		);
		assertThrows(
			AbstractMethodError.class,
			() -> ClassSchemaAnalyzer.extractDefaultValue(
				GetterBasedEntity.class, getter
			),
			"Non-default method should propagate " +
				"AbstractMethodError"
		);
	}

	@DisplayName("extractDefaultValue returns value from default method implementation")
	@Test
	void shouldReturnValueFromExtractDefaultValueWhenDefaultImpl() {
		final Serializable result = ClassSchemaAnalyzer.extractDefaultValue(
			GetterBasedEntity.class,
			assertDoesNotThrow(() -> GetterBasedEntity.class.getMethod("getYears"))
		);
		// getYears() has a default implementation returning {1978, 2005, 2020}
		assertNotNull(result, "Default method should return non-null value");
		assertInstanceOf(int[].class, result);
		assertArrayEquals(new int[]{1978, 2005, 2020}, (int[]) result);
	}

	@DisplayName("extractFieldType resolves Collection generic element type from field")
	@Test
	void shouldResolveCollectionGenericTypeFromField() {
		// This test verifies Bug 5: extractFieldType must use
		// field.getGenericType() (not field.getType()) to resolve the
		// generic element type from a Collection field.
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(
					FieldBasedEntityWithCollectionAttribute.class
				);

				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"FieldBasedEntityWithCollectionAttribute"
				).orElseThrow();

				// The tags attribute should be String[]
				// (List<String> -> String[])
				final AttributeSchemaContract tagsAttribute = entitySchema
					.getAttribute("tags")
					.orElseThrow();
				assertSame(
					String[].class, tagsAttribute.getType(), "List<String> field should be resolved to String[]");
			}
		);
	}

	@DisplayName(
		"extractRecordComponentType resolves Collection generic element" +
			" type from record component"
	)
	@Test
	void shouldResolveCollectionGenericTypeFromRecordComponent() {
		// This test verifies Bug 6: extractRecordComponentType must use
		// recordComponent.getGenericType() (not recordComponent.getType())
		// to resolve the generic element type from a Collection
		// record component.
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(
					RecordBasedEntityWithCollectionAttribute.class
				);

				final SealedEntitySchema entitySchema = session.getEntitySchema(
					"RecordBasedEntityWithCollectionAttribute"
				).orElseThrow();

				// The tags attribute should be String[]
				// (List<String> -> String[])
				final AttributeSchemaContract tagsAttribute = entitySchema
					.getAttribute("tags")
					.orElseThrow();
				assertSame(
					String[].class, tagsAttribute.getType(), "List<String> record component should be " +
						"resolved to String[]"
				);
			}
		);
	}

	@DisplayName(
		"CreateReferenceSchemaMutation must carry facetedPartially, bucketed and bucketedPartially " +
			"when declared via @ScopeReferenceSettings"
	)
	@Test
	void shouldPreserveFacetedPartiallyAndBucketedOnCreateReferenceSchemaMutation() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// mirror the user's usage: construct the analyzer directly and inspect
				// the returned entity mutations without applying them to the catalog
				// (applying would require pre-defined referenced entities)
				final ClassSchemaAnalyzer analyzer = new ClassSchemaAnalyzer(
					GetterBasedEntityWithFacetedPartiallyAndBucketed.class,
					ReflectionLookup.NO_CACHE_INSTANCE
				);
				final ClassSchemaAnalyzer.AnalysisResult analysisResult = analyzer.analyze(
					session, session.getCatalogSchema().openForWrite()
				);

				final Optional<CreateReferenceSchemaMutation> referenceMutation =
					streamEntitySchemaMutations(analysisResult.entityMutations(), CreateReferenceSchemaMutation.class)
						.filter(it -> GetterBasedEntityWithFacetedPartiallyAndBucketed
							.REFERENCE_PARAMETER_VALUES.equals(it.getName()))
						.findFirst();
				assertTrue(
					referenceMutation.isPresent(),
					"Expected CreateReferenceSchemaMutation for `parameterValues`"
				);

				final CreateReferenceSchemaMutation mutation = referenceMutation.get();

				// facetedPartially must survive into the final mutation for LIVE scope
				final ScopedFacetedPartially[] facetedPartially = mutation.getFacetedPartiallyInScopes();
				assertEquals(
					1, facetedPartially.length,
					"Expected exactly one facetedPartially entry for LIVE scope, but got: "
						+ Arrays.toString(facetedPartially)
				);
				assertEquals(Scope.LIVE, facetedPartially[0].scope());
				assertNotNull(
					facetedPartially[0].expression(),
					"facetedPartially expression must not be null"
				);

				// bucketed histogram must survive into the final mutation for LIVE scope
				final ScopedHistogramIndexDefinition[] bucketed = mutation.getBucketedInScopes();
				assertEquals(
					1, bucketed.length,
					"Expected exactly one bucketed histogram definition for LIVE scope, but got: "
						+ Arrays.toString(bucketed)
				);
				assertEquals(Scope.LIVE, bucketed[0].scope());
				assertEquals(
					GetterBasedEntityWithFacetedPartiallyAndBucketed.INTERVAL_REFERENCE_PARAMETER_VALUES,
					bucketed[0].nameOfTheIndex()
				);
				assertNotNull(
					bucketed[0].valueExpression(),
					"bucketed value expression must not be null"
				);

				// bucketedPartially must survive into the final mutation for LIVE scope
				final ScopedBucketedPartially[] bucketedPartially = mutation.getBucketedPartiallyInScopes();
				assertEquals(
					1, bucketedPartially.length,
					"Expected exactly one bucketedPartially entry for LIVE scope, but got: "
						+ Arrays.toString(bucketedPartially)
				);
				assertEquals(Scope.LIVE, bucketedPartially[0].scope());
				assertNotNull(
					bucketedPartially[0].expression(),
					"bucketedPartially expression must not be null"
				);
			}
		);
	}

	@DisplayName("indexedDecimalPlaces is propagated for a BigDecimalNumberRange attribute")
	@Tag(ATTRIBUTE)
	@Test
	void shouldApplyIndexedDecimalPlacesForBigDecimalNumberRangeAttribute() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithBigDecimalNumberRangeAttribute.class);

				final AttributeSchemaContract priceRangeAttr = session
					.getEntitySchema("BigDecimalRangeEntity")
					.orElseThrow()
					.getAttribute("priceRange")
					.orElseThrow();

				assertSame(
					BigDecimalNumberRange.class, priceRangeAttr.getType(),
					"Attribute `priceRange` must be of type BigDecimalNumberRange"
				);
				assertEquals(
					2, priceRangeAttr.getIndexedDecimalPlaces(),
					"indexedDecimalPlaces must be 2 for BigDecimalNumberRange attribute; " +
						"was dropped to 0 due to missing type check"
				);
			}
		);
	}

	@DisplayName("indexedDecimalPlaces is propagated for a BigDecimal array attribute")
	@Tag(ATTRIBUTE)
	@Test
	void shouldApplyIndexedDecimalPlacesForBigDecimalArrayAttribute() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchemaFromModelClass(GetterBasedEntityWithBigDecimalNumberRangeAttribute.class);

				final AttributeSchemaContract pricesAttr = session
					.getEntitySchema("BigDecimalRangeEntity")
					.orElseThrow()
					.getAttribute("prices")
					.orElseThrow();

				assertSame(
					BigDecimal[].class, pricesAttr.getType(),
					"Attribute `prices` must be of type BigDecimal[]"
				);
				assertEquals(
					3, pricesAttr.getIndexedDecimalPlaces(),
					"indexedDecimalPlaces must be 3 for BigDecimal[] attribute; " +
						"the array component type must be unwrapped before the type check"
				);
			}
		);
	}

	@DisplayName("Reflected reference faceted tri-state is propagated into mutations")
	@Nested
	class ReflectedReferenceFacetedTriState {

		@DisplayName("default (omitted) faceted means explicitly not faceted")
		@Test
		void shouldEmitNonFacetedMutationWhenReflectedReferenceHasDefaultFaceted() {
			assertFacetedInScopes(
				ReflectedReferenceFacetedTriStateFixtures.ReflectedReferenceDefaultFaceted.class,
				Scope.NO_SCOPE
			);
		}

		@DisplayName("explicit InheritableBoolean.FALSE means explicitly not faceted")
		@Test
		void shouldEmitNonFacetedMutationWhenReflectedReferenceHasExplicitFalseFaceted() {
			assertFacetedInScopes(
				ReflectedReferenceFacetedTriStateFixtures.ReflectedReferenceExplicitFalseFaceted.class,
				Scope.NO_SCOPE
			);
		}

		@DisplayName("explicit InheritableBoolean.TRUE means faceted in the default scope")
		@Test
		void shouldEmitFacetedMutationWhenReflectedReferenceHasExplicitTrueFaceted() {
			assertFacetedInScopes(
				ReflectedReferenceFacetedTriStateFixtures.ReflectedReferenceExplicitTrueFaceted.class,
				Scope.DEFAULT_SCOPES
			);
		}

		@DisplayName("explicit InheritableBoolean.INHERITED keeps faceted state inherited (null)")
		@Test
		void shouldKeepFacetedInheritedWhenReflectedReferenceHasExplicitInheritedFaceted() {
			assertFacetedInScopes(
				ReflectedReferenceFacetedTriStateFixtures.ReflectedReferenceExplicitInheritedFaceted.class,
				null
			);
		}

		@DisplayName("@ReferenceRef helper must not overwrite explicit-FALSE faceted on re-analysis")
		@Test
		void shouldPreserveExplicitFalseFacetedWhenReferenceRefTriggersReanalysis() {
			assertFacetedInScopes(
				ReflectedReferenceFacetedTriStateFixtures.ReflectedReferenceDefaultFacetedWithRefHelper.class,
				Scope.NO_SCOPE
			);
		}

		@DisplayName("@ReferenceRef helper must not strip per-scope facetedPartially on re-analysis")
		@Test
		void shouldPreserveFacetedPartiallyWhenReferenceRefTriggersReanalysis() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final ClassSchemaAnalyzer analyzer = new ClassSchemaAnalyzer(
						ReflectedReferenceFacetedTriStateFixtures.ReflectedReferenceWithFacetedPartiallyAndRefHelper.class,
						ReflectionLookup.NO_CACHE_INSTANCE
					);
					final ClassSchemaAnalyzer.AnalysisResult analysisResult = analyzer.analyze(
						session, session.getCatalogSchema().openForWrite()
					);

					final CreateReflectedReferenceSchemaMutation mutation =
						streamEntitySchemaMutations(
							analysisResult.entityMutations(),
							CreateReflectedReferenceSchemaMutation.class
						)
							.filter(it -> ReflectedReferenceFacetedTriStateFixtures.REFLECTED_REFERENCE_NAME
								.equals(it.getName()))
							.findFirst()
							.orElseThrow(() -> new AssertionError(
								"Expected a CreateReflectedReferenceSchemaMutation for `"
									+ ReflectedReferenceFacetedTriStateFixtures.REFLECTED_REFERENCE_NAME + "`"
							));

					final ScopedFacetedPartially[] partially = mutation.getFacetedPartiallyInScopes();
					assertNotNull(
						partially,
						"facetedPartiallyInScopes was null — stripped by @ReferenceRef re-analysis"
					);
					assertEquals(
						1, partially.length,
						"Expected exactly one facetedPartially entry for LIVE but got: "
							+ Arrays.toString(partially)
					);
					assertEquals(Scope.LIVE, partially[0].scope());
					assertNotNull(
						partially[0].expression(),
						"facetedPartially expression must not be null"
					);
				}
			);
		}

		/**
		 * Runs the analyzer on `modelClass`, locates the emitted
		 * [CreateReflectedReferenceSchemaMutation] for the fixture's reflected reference and
		 * asserts its `facetedInScopes` payload matches `expectedFacetedInScopes` (using `null`
		 * to denote an inherited state).
		 */
		private void assertFacetedInScopes(
			@Nonnull Class<?> modelClass,
			@Nullable Scope[] expectedFacetedInScopes
		) {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final ClassSchemaAnalyzer analyzer = new ClassSchemaAnalyzer(
						modelClass, ReflectionLookup.NO_CACHE_INSTANCE
					);
					final ClassSchemaAnalyzer.AnalysisResult analysisResult = analyzer.analyze(
						session, session.getCatalogSchema().openForWrite()
					);

					final CreateReflectedReferenceSchemaMutation mutation =
						streamEntitySchemaMutations(
							analysisResult.entityMutations(),
							CreateReflectedReferenceSchemaMutation.class
						)
							.filter(it -> ReflectedReferenceFacetedTriStateFixtures.REFLECTED_REFERENCE_NAME
								.equals(it.getName()))
							.findFirst()
							.orElseThrow(() -> new AssertionError(
								"Expected a CreateReflectedReferenceSchemaMutation for `"
									+ ReflectedReferenceFacetedTriStateFixtures.REFLECTED_REFERENCE_NAME + "`"
							));

					final Scope[] actualFacetedInScopes = mutation.getFacetedInScopes();
					if (expectedFacetedInScopes == null) {
						assertNull(
							actualFacetedInScopes,
							"Expected facetedInScopes to be null (inherited) but was: "
								+ Arrays.toString(actualFacetedInScopes)
						);
					} else {
						assertNotNull(
							actualFacetedInScopes,
							"Expected facetedInScopes to be " + Arrays.toString(expectedFacetedInScopes)
								+ " but was null (inherited)"
						);
						assertArrayEquals(
							expectedFacetedInScopes, actualFacetedInScopes,
							"Expected facetedInScopes " + Arrays.toString(expectedFacetedInScopes)
								+ " but got " + Arrays.toString(actualFacetedInScopes)
						);
					}
				}
			);
		}

	}

	/**
	 * Tests covering the multi-histogram `bucketed = { @Histogram, … }` array path on
	 * `@Reference` and `@ScopeReferenceSettings` annotations as processed by
	 * `ClassSchemaAnalyzer.applyBucketedHistograms`. Verifies the analyzer emits one
	 * `ScopedHistogramIndexDefinition` per entry, rejects duplicate names and empty
	 * `nameOfTheIndex` values, and treats an explicit empty array as "no histograms".
	 */
	@DisplayName("Multi-histogram analyzer support")
	@Tag(HISTOGRAM)
	@Tag(REFERENCE)
	@Nested
	class MultiHistogramAnalyzer {

		@DisplayName("multi-histogram on @Reference emits one entry per @Histogram in default scope")
		@Test
		void shouldEmitDistinctScopedHistogramEntriesForMultipleBucketedOnReferenceAnnotation() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final CreateReferenceSchemaMutation mutation = analyzeAndGetReferenceMutation(
						session,
						GetterBasedEntityWithMultipleBucketed.class,
						GetterBasedEntityWithMultipleBucketed.REFERENCE_PARAMETER_VALUES
					);

					final ScopedHistogramIndexDefinition[] bucketed = mutation.getBucketedInScopes();
					assertEquals(
						2, bucketed.length,
						"Expected exactly two histogram entries in DEFAULT_SCOPE, got: "
							+ Arrays.toString(bucketed)
					);
					final ScopedHistogramIndexDefinition priceEntry = findHistogramByName(
						bucketed, GetterBasedEntityWithMultipleBucketed.HISTOGRAM_PRICE
					);
					final ScopedHistogramIndexDefinition quantityEntry = findHistogramByName(
						bucketed, GetterBasedEntityWithMultipleBucketed.HISTOGRAM_QUANTITY
					);
					assertAll(
						() -> assertEquals(Scope.DEFAULT_SCOPE, priceEntry.scope()),
						() -> assertEquals(Scope.DEFAULT_SCOPE, quantityEntry.scope()),
						() -> assertNotNull(
							priceEntry.valueExpression(),
							"price histogram must carry a non-null value expression"
						),
						() -> assertNotNull(
							quantityEntry.valueExpression(),
							"quantity histogram must carry a non-null value expression"
						),
						() -> assertNotEquals(
							priceEntry.valueExpression().toExpressionString(),
							quantityEntry.valueExpression().toExpressionString(),
							"the two histogram entries must carry distinct value expressions"
						)
					);
				}
			);
		}

		@DisplayName("multi-histogram on @ScopeReferenceSettings is keyed by the declared scope")
		@Test
		void shouldEmitPerScopeHistogramEntriesForBucketedOnScopeReferenceSettings() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final CreateReferenceSchemaMutation mutation = analyzeAndGetReferenceMutation(
						session,
						GetterBasedEntityWithPerScopeMultipleBucketed.class,
						GetterBasedEntityWithPerScopeMultipleBucketed.REFERENCE_PARAMETER_VALUES
					);

					final ScopedHistogramIndexDefinition[] bucketed = mutation.getBucketedInScopes();
					final long archivedCount = Arrays.stream(bucketed)
						.filter(it -> it.scope() == Scope.ARCHIVED)
						.count();
					final long liveCount = Arrays.stream(bucketed)
						.filter(it -> it.scope() == Scope.LIVE)
						.count();
					assertAll(
						() -> assertEquals(
							2, archivedCount,
							"Expected exactly two histograms tagged ARCHIVED, got: "
								+ Arrays.toString(bucketed)
						),
						() -> assertEquals(
							0, liveCount,
							"LIVE scope declared no histograms, so none must be emitted: "
								+ Arrays.toString(bucketed)
						),
						() -> assertNotNull(
							findHistogramByName(
								bucketed, GetterBasedEntityWithPerScopeMultipleBucketed.HISTOGRAM_PRICE
							)
						),
						() -> assertNotNull(
							findHistogramByName(
								bucketed, GetterBasedEntityWithPerScopeMultipleBucketed.HISTOGRAM_QUANTITY
							)
						)
					);
				}
			);
		}

		@DisplayName("explicit empty bucketed array produces no histogram entries")
		@Test
		void shouldEmitNoBucketedWhenEmptyArrayDeclaredOnReferenceAnnotation() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final CreateReferenceSchemaMutation mutation = analyzeAndGetReferenceMutation(
						session,
						GetterBasedEntityWithEmptyBucketedArray.class,
						GetterBasedEntityWithEmptyBucketedArray.REFERENCE_PARAMETER_VALUES
					);

					final ScopedHistogramIndexDefinition[] bucketed = mutation.getBucketedInScopes();
					assertEquals(
						0, bucketed.length,
						"Empty `bucketed = {}` array must not emit any histogram entries, got: "
							+ Arrays.toString(bucketed)
					);
				}
			);
		}

		@DisplayName("duplicate nameOfTheIndex within a single @Reference is rejected")
		@Test
		void shouldRejectDuplicateHistogramNameWithinSingleReferenceAnnotation() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final SchemaClassInvalidException thrown = assertThrows(
						SchemaClassInvalidException.class,
						() -> {
							final ClassSchemaAnalyzer analyzer = new ClassSchemaAnalyzer(
								GetterBasedEntityWithDuplicateHistogramNames.class,
								ReflectionLookup.NO_CACHE_INSTANCE
							);
							analyzer.analyze(session, session.getCatalogSchema().openForWrite());
						}
					);
					final Throwable rootCause = findCauseOfType(
						thrown, InvalidSchemaMutationException.class
					);
					assertNotNull(
						rootCause,
						"SchemaClassInvalidException must wrap an InvalidSchemaMutationException, got: "
							+ thrown.getMessage()
					);
					final String message = rootCause.getMessage();
					assertAll(
						() -> assertTrue(
							message.contains(GetterBasedEntityWithDuplicateHistogramNames.DUPLICATE_NAME),
							"Message must name the duplicated histogram: " + message
						),
						() -> assertTrue(
							message.contains("more than once"),
							"Message must explain the duplication rule: " + message
						)
					);
				}
			);
		}

		@DisplayName("empty nameOfTheIndex inside non-empty bucketed array is rejected")
		@Test
		void shouldRejectEmptyNameOfTheIndexInsideNonEmptyBucketedArray() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final SchemaClassInvalidException thrown = assertThrows(
						SchemaClassInvalidException.class,
						() -> {
							final ClassSchemaAnalyzer analyzer = new ClassSchemaAnalyzer(
								GetterBasedEntityWithEmptyHistogramName.class,
								ReflectionLookup.NO_CACHE_INSTANCE
							);
							analyzer.analyze(session, session.getCatalogSchema().openForWrite());
						}
					);
					final Throwable rootCause = findCauseOfType(
						thrown, InvalidSchemaMutationException.class
					);
					assertNotNull(
						rootCause,
						"SchemaClassInvalidException must wrap an InvalidSchemaMutationException, got: "
							+ thrown.getMessage()
					);
					assertTrue(
						rootCause.getMessage().contains("empty"),
						"Message must mention empty nameOfTheIndex: " + rootCause.getMessage()
					);
				}
			);
		}

		@DisplayName("blank (whitespace-only) nameOfTheIndex inside non-empty bucketed array is rejected")
		@Test
		void shouldRejectBlankNameOfTheIndexInsideNonEmptyBucketedArray() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final SchemaClassInvalidException thrown = assertThrows(
						SchemaClassInvalidException.class,
						() -> {
							final ClassSchemaAnalyzer analyzer = new ClassSchemaAnalyzer(
								GetterBasedEntityWithBlankHistogramName.class,
								ReflectionLookup.NO_CACHE_INSTANCE
							);
							analyzer.analyze(session, session.getCatalogSchema().openForWrite());
						}
					);
					final Throwable rootCause = findCauseOfType(
						thrown, InvalidSchemaMutationException.class
					);
					assertNotNull(
						rootCause,
						"SchemaClassInvalidException must wrap an InvalidSchemaMutationException, got: "
							+ thrown.getMessage()
					);
					final String message = rootCause.getMessage();
					assertTrue(
						message.contains("blank"),
						"Message must mention blank nameOfTheIndex: " + message
					);
					assertTrue(
						message.contains(
							GetterBasedEntityWithBlankHistogramName.REFERENCE_PARAMETER_VALUES
						),
						"Message must mention the offending reference name: " + message
					);
				}
			);
		}

		/**
		 * Runs the analyzer on `modelClass` and locates the emitted
		 * `CreateReferenceSchemaMutation` for the reference of name `referenceName`.
		 *
		 * @param session       the active write session used by the analyzer
		 * @param modelClass    the entity model class to analyze
		 * @param referenceName the reference name to extract the mutation for
		 * @return the matching `CreateReferenceSchemaMutation`
		 */
		@Nonnull
		private static CreateReferenceSchemaMutation analyzeAndGetReferenceMutation(
			@Nonnull EvitaSessionContract session,
			@Nonnull Class<?> modelClass,
			@Nonnull String referenceName
		) {
			final ClassSchemaAnalyzer analyzer = new ClassSchemaAnalyzer(
				modelClass, ReflectionLookup.NO_CACHE_INSTANCE
			);
			final ClassSchemaAnalyzer.AnalysisResult analysisResult = analyzer.analyze(
				session, session.getCatalogSchema().openForWrite()
			);
			return streamEntitySchemaMutations(
				analysisResult.entityMutations(),
				CreateReferenceSchemaMutation.class
			)
				.filter(it -> referenceName.equals(it.getName()))
				.findFirst()
				.orElseThrow(() -> new AssertionError(
					"Expected a CreateReferenceSchemaMutation for `" + referenceName + "`"
				));
		}

		/**
		 * Walks the cause chain of `top` looking for the first `Throwable` assignable to
		 * `targetType`.
		 *
		 * @param top        the topmost throwable
		 * @param targetType the throwable type to find in the chain
		 * @return the matching cause or `null` when not found
		 */
		@Nullable
		private static Throwable findCauseOfType(
			@Nonnull Throwable top,
			@Nonnull Class<? extends Throwable> targetType
		) {
			Throwable current = top;
			while (current != null) {
				if (targetType.isInstance(current)) {
					return current;
				}
				current = current.getCause();
			}
			return null;
		}

		/**
		 * Locates the `ScopedHistogramIndexDefinition` whose `nameOfTheIndex` equals `name`
		 * inside a non-empty array, asserting it exists.
		 *
		 * @param entries the histogram entries to scan
		 * @param name    the index name to match
		 * @return the matching entry — never null
		 */
		@Nonnull
		private static ScopedHistogramIndexDefinition findHistogramByName(
			@Nonnull ScopedHistogramIndexDefinition[] entries,
			@Nonnull String name
		) {
			for (final ScopedHistogramIndexDefinition entry : entries) {
				if (name.equals(entry.nameOfTheIndex())) {
					return entry;
				}
			}
			throw new AssertionError(
				"Expected histogram entry named `" + name + "` in: " + Arrays.toString(entries)
			);
		}

	}

	@Nested
	@DisplayName("Conflict resolution")
	class ConflictResolutionAnalysis {

		@DisplayName("Entity-level conflict resolution is derived from the annotation")
		@Test
		void shouldDeriveEntityLevelConflictResolutionFromAnnotation() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(ConflictResolutionAnnotatedEntity.class);

					final SealedEntitySchema entitySchema = session.getEntitySchema("ConflictResolutionEntity")
						.orElseThrow();
					final ConflictResolution resolution = entitySchema.getConflictResolution().orElseThrow();

					assertEquals(ConflictPolicy.ENTITY, resolution.policy());
					assertEquals(EnumSet.of(GranularConflictPolicy.PRICE), resolution.granularity());
				}
			);
		}

		@DisplayName("Per-item conflict resolution overrides are derived from the annotations")
		@Test
		void shouldDerivePerItemConflictResolutionOverrides() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(ConflictResolutionAnnotatedEntity.class);

					final SealedEntitySchema entitySchema = session.getEntitySchema("ConflictResolutionEntity")
						.orElseThrow();

					// entity attribute without the annotation follows the resolved policy
					assertEquals(
						ConflictResolutionOverride.INHERITED,
						entitySchema.getAttribute("inheritedCode").orElseThrow().getConflictResolutionOverride()
					);
					// GRANULAR opts the attribute into its own key
					assertEquals(
						ConflictResolutionOverride.GRANULAR,
						entitySchema.getAttribute("granularQuantity").orElseThrow().getConflictResolutionOverride()
					);
					// ENTITY pins the attribute to the whole-entity key
					assertEquals(
						ConflictResolutionOverride.ENTITY,
						entitySchema.getAttribute("entityPinnedName").orElseThrow().getConflictResolutionOverride()
					);

					// a global attribute honors the override identically to a locally declared attribute
					final AttributeSchemaContract globalAttribute = entitySchema.getAttribute("globalGranularCode")
						.orElseThrow();
					assertInstanceOf(GlobalAttributeSchemaContract.class, globalAttribute);
					assertEquals(
						ConflictResolutionOverride.GRANULAR,
						globalAttribute.getConflictResolutionOverride()
					);

					// associated data
					assertEquals(
						ConflictResolutionOverride.GRANULAR,
						entitySchema.getAssociatedData("granularData").orElseThrow().getConflictResolutionOverride()
					);

					// a reference and one of its attributes carry independent overrides
					final ReferenceSchemaContract reference = entitySchema.getReference("granularBrand").orElseThrow();
					assertEquals(ConflictResolutionOverride.GRANULAR, reference.getConflictResolutionOverride());
					assertEquals(
						ConflictResolutionOverride.ENTITY,
						reference.getAttribute("pinnedRefAttr").orElseThrow().getConflictResolutionOverride()
					);
				}
			);
		}

		@DisplayName("Absent conflict annotations leave items inherited and the entity resolution unset")
		@Test
		void shouldLeaveConflictResolutionInheritedByDefault() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(ConflictResolutionDefaultEntity.class);

					final SealedEntitySchema entitySchema = session.getEntitySchema("ConflictResolutionDefaultEntity")
						.orElseThrow();

					assertTrue(entitySchema.getConflictResolution().isEmpty());
					assertEquals(
						ConflictResolutionOverride.INHERITED,
						entitySchema.getAttribute("plainCode").orElseThrow().getConflictResolutionOverride()
					);
					assertEquals(
						ConflictResolutionOverride.INHERITED,
						entitySchema.getAttribute("plainName").orElseThrow().getConflictResolutionOverride()
					);
				}
			);
		}

		@DisplayName("Granular refinements under a coarser-than-entity policy are rejected")
		@Test
		void shouldRejectGranularConflictResolutionUnderCoarserPolicy() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					assertThrows(
						SchemaClassInvalidException.class,
						() -> session.defineEntitySchemaFromModelClass(ConflictResolutionIllegalEntity.class)
					);
				}
			);
		}

		@DisplayName("Re-deriving from a model class whose annotation omits a conflict resolution preserves an explicit per-item override")
		@Test
		void shouldPreservePerItemOverrideWhenReDerivedFromDefaultAnnotation() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					// derive the schema from a model class that carries no conflict-resolution annotation
					session.defineEntitySchemaFromModelClass(ConflictResolutionDefaultEntity.class);

					// explicitly opt an attribute and an associated data into their own conflict key through the
					// fluent schema builder - these route through two distinct reconciliation sites in the analyzer
					session.getEntitySchema("ConflictResolutionDefaultEntity")
						.orElseThrow()
						.openForWrite()
						.withAttribute(
							"plainCode", String.class,
							whichIs -> whichIs.withConflictResolutionOverride(ConflictResolutionOverride.GRANULAR))
						.withAssociatedData(
							"plainData", String.class,
							whichIs -> whichIs.withConflictResolutionOverride(ConflictResolutionOverride.GRANULAR))
						.updateVia(session);

					// sanity: the explicit overrides are now in place
					final SealedEntitySchema afterOverride = session.getEntitySchema("ConflictResolutionDefaultEntity")
						.orElseThrow();
					assertEquals(
						ConflictResolutionOverride.GRANULAR,
						afterOverride.getAttribute("plainCode").orElseThrow().getConflictResolutionOverride()
					);
					assertEquals(
						ConflictResolutionOverride.GRANULAR,
						afterOverride.getAssociatedData("plainData").orElseThrow().getConflictResolutionOverride()
					);

					// re-derive from the same annotation-free model class
					session.defineEntitySchemaFromModelClass(ConflictResolutionDefaultEntity.class);

					// the annotation attributes default to INHERITED, which carries no opinion; reconciliation must
					// leave the explicitly-set GRANULAR overrides untouched rather than resetting them to INHERITED
					final SealedEntitySchema afterReDerive = session.getEntitySchema("ConflictResolutionDefaultEntity")
						.orElseThrow();
					assertEquals(
						ConflictResolutionOverride.GRANULAR,
						afterReDerive.getAttribute("plainCode").orElseThrow().getConflictResolutionOverride()
					);
					assertEquals(
						ConflictResolutionOverride.GRANULAR,
						afterReDerive.getAssociatedData("plainData").orElseThrow().getConflictResolutionOverride()
					);
				}
			);
		}

		@DisplayName("Reflected references never receive a conflict resolution override")
		@Test
		void shouldLeaveReflectedReferenceConflictResolutionInherited() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(FieldBasedEntityWithReflectedReferencedEntity.Brand.class);
					session.defineEntitySchemaFromModelClass(
						FieldBasedEntityWithReflectedReferencedEntity.BrandGroup.class);
					session.defineEntitySchemaFromModelClass(FieldBasedEntityWithReflectedReferencedEntity.class);

					final SealedEntitySchema entitySchema = session.getEntitySchema(
						"FieldBasedEntityWithReflectedReferencedEntity").orElseThrow();
					final ReferenceSchemaContract reflectedReference = entitySchema.getReference("marketingBrand")
						.orElseThrow();

					assertInstanceOf(ReflectedReferenceSchemaContract.class, reflectedReference);
					assertEquals(
						ConflictResolutionOverride.INHERITED,
						reflectedReference.getConflictResolutionOverride()
					);
				}
			);
		}

	}

	/**
	 * Covers the two attribute settings the annotations gained after the schema API: `searchable` and
	 * `acceleratedFor`, in the general form and per scope, on entity, global and reference attributes.
	 */
	@Nested
	@DisplayName("Searchable and accelerated attributes declared by annotation")
	class SearchableAndAcceleratedAttributes {

		@DisplayName("searchable and acceleratedFor reach the entity, global and reference attribute schemas")
		@Test
		@Tag(FULLTEXT)
		void shouldSetupSearchableAndAcceleratedAttributes() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(GetterBasedEntitySearchableEvolutionV1.class);
					final SealedEntitySchema schema = session.getEntitySchema(
						GetterBasedEntitySearchableEvolutionV1.ENTITY_NAME).orElseThrow();

					// the general form applies to the default scope only
					final AttributeSchemaContract name = schema.getAttribute("name").orElseThrow();
					assertTrue(name.isSearchableInScope(Scope.LIVE));
					assertFalse(name.isSearchableInScope(Scope.ARCHIVED));
					final AttributeSchemaContract code = schema.getAttribute("code").orElseThrow();
					assertEquals(
						Set.of(AttributeFilterAccelerator.SUBSTRING_SEARCH), code.getAcceleratorsInScope(Scope.LIVE)
					);
					assertTrue(code.getAcceleratorsInScope(Scope.ARCHIVED).isEmpty());

					// the per-scope form sets each scope on its own
					final AttributeSchemaContract scopedText = schema.getAttribute("scopedText").orElseThrow();
					assertTrue(scopedText.isSearchableInScope(Scope.LIVE));
					assertTrue(scopedText.isSearchableInScope(Scope.ARCHIVED));
					assertEquals(
						Set.of(AttributeFilterAccelerator.SUBSTRING_SEARCH),
						scopedText.getAcceleratorsInScope(Scope.LIVE)
					);
					assertTrue(scopedText.getAcceleratorsInScope(Scope.ARCHIVED).isEmpty());

					final AttributeSchemaContract globalTitle = session.getCatalogSchema()
						.getAttribute("searchableGlobalTitle").orElseThrow();
					assertTrue(globalTitle.isSearchableInScope(Scope.LIVE));
					assertFalse(globalTitle.isSearchableInScope(Scope.ARCHIVED));
					final AttributeSchemaContract label = schema.getReference("marketingBrand").orElseThrow()
						.getAttribute("label").orElseThrow();
					assertTrue(label.isSearchableInScope(Scope.LIVE));
					assertFalse(label.isSearchableInScope(Scope.ARCHIVED));
					// associated data: a String is searchable as it is, a POJO through its text expression
					final AssociatedDataSchemaContract body = schema.getAssociatedData("body").orElseThrow();
					assertTrue(body.isSearchableInScope(Scope.LIVE));
					assertFalse(body.isSearchableInScope(Scope.ARCHIVED));
					assertNull(body.getTextExpression());
					final AssociatedDataSchemaContract article = schema.getAssociatedData("article").orElseThrow();
					assertTrue(article.isSearchable());
					assertEquals(ExpressionFactory.parse("$value.title"), article.getTextExpression());
				}
			);
		}

		@DisplayName("re-analyzing an unchanged model produces no mutations")
		@Test
		@Tag(FULLTEXT)
		void shouldProduceNoMutationsWhenReanalyzedUnchanged() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(GetterBasedEntitySearchableEvolutionV1.class);

					final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
						session, GetterBasedEntitySearchableEvolutionV1.class
					);

					assertEquals(0, mutations.length, "Expected no mutations but got: " + Arrays.toString(mutations));
				}
			);
		}

		@DisplayName("dropping searchable and acceleratedFor from the model withdraws them from the schema")
		@Test
		@Tag(FULLTEXT)
		void shouldWithdrawSearchableAndAcceleratorsDroppedFromModel() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(GetterBasedEntitySearchableEvolutionV1.class);

					final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
						session, GetterBasedEntitySearchableEvolutionV2NarrowAll.class
					);

					assertTrue(
						streamEntitySchemaMutations(mutations, SetAttributeSchemaSearchableMutation.class)
							.anyMatch(it -> "name".equals(it.getName())),
						"Expected SetAttributeSchemaSearchableMutation withdrawing `name`."
					);
					assertTrue(
						streamEntitySchemaMutations(mutations, SetAttributeSchemaAcceleratedMutation.class)
							.anyMatch(it -> "code".equals(it.getName())),
						"Expected SetAttributeSchemaAcceleratedMutation withdrawing the accelerator of `code`."
					);

					final SealedEntitySchema schema = session.getEntitySchema(
						GetterBasedEntitySearchableEvolutionV1.ENTITY_NAME).orElseThrow();
					assertFalse(schema.getAttribute("name").orElseThrow().isSearchable());
					final AttributeSchemaContract code = schema.getAttribute("code").orElseThrow();
					assertTrue(code.getAcceleratorsInScope(Scope.LIVE).isEmpty());
					// the filter index the accelerator sped up stays
					assertTrue(code.isFilterableInScope(Scope.LIVE));
					final AttributeSchemaContract scopedText = schema.getAttribute("scopedText").orElseThrow();
					assertFalse(scopedText.isSearchable());
					assertTrue(scopedText.getAcceleratorsInScope(Scope.LIVE).isEmpty());
					assertTrue(scopedText.isFilterableInScope(Scope.LIVE));
					assertFalse(
						session.getCatalogSchema().getAttribute("searchableGlobalTitle").orElseThrow().isSearchable()
					);
					assertFalse(
						schema.getReference("marketingBrand").orElseThrow()
							.getAttribute("label").orElseThrow()
							.isSearchable()
					);
					assertFalse(schema.getAssociatedData("body").orElseThrow().isSearchableInAnyScope());
					final AssociatedDataSchemaContract article = schema.getAssociatedData("article").orElseThrow();
					assertFalse(article.isSearchableInAnyScope());
					assertNull(article.getTextExpression());
				}
			);
		}

		@DisplayName("the general searchable next to per-scope settings is refused")
		@Test
		@Tag(FULLTEXT)
		void shouldRefuseGeneralSearchableNextToScopeSettings() {
			assertRefusedWith(
				EntityWithSearchableAndScopeSettings.class,
				"the value of `searchable` property is not taken into an account"
			);
		}

		@DisplayName("the general acceleratedFor next to per-scope settings is refused")
		@Test
		void shouldRefuseGeneralAcceleratedForNextToScopeSettings() {
			assertRefusedWith(
				EntityWithAcceleratorAndScopeSettings.class,
				"the value of `acceleratedFor` property is not taken into an account"
			);
		}

		@DisplayName("a searchable attribute that is not localized is refused")
		@Test
		@Tag(FULLTEXT)
		void shouldRefuseSearchableAttributeThatIsNotLocalized() {
			assertRefusedWith(
				EntityWithNonLocalizedSearchableAttribute.class, "is searchable, but it is not localized"
			);
		}

		@DisplayName("an accelerator on an attribute without a filter index is refused")
		@Test
		void shouldRefuseAcceleratorWithoutFilterIndex() {
			assertRefusedWith(EntityWithAcceleratorWithoutFilterIndex.class, "has no filter index there");
		}

		/**
		 * Defines the schema from `modelClass` and asserts the analyzer refuses it with a
		 * {@link SchemaClassInvalidException} whose cause chain carries `expectedMessagePart` - the analyzer's own
		 * checks and the attribute validation it triggers are both reported that way.
		 */
		private void assertRefusedWith(@Nonnull Class<?> modelClass, @Nonnull String expectedMessagePart) {
			final SchemaClassInvalidException thrown = assertThrows(
				SchemaClassInvalidException.class,
				() -> ClassSchemaAnalyzerTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.defineEntitySchemaFromModelClass(modelClass);
					}
				)
			);
			Throwable current = thrown;
			while (current != null &&
				(current.getMessage() == null || !current.getMessage().contains(expectedMessagePart))) {
				current = current.getCause();
			}
			assertNotNull(current, "Expected a refusal saying `" + expectedMessagePart + "`, got: " + thrown);
		}

	}

	/**
	 * Covers the fulltext field settings the annotations carry next to `searchable`: the analyzer and the length pivot,
	 * on entity, global and reference attributes and on associated data.
	 */
	@Nested
	@DisplayName("Fulltext analyzer and length pivot declared by annotation")
	@Tag(FULLTEXT)
	class FulltextFieldSettings {

		@DisplayName("the analyzer and the length pivot reach every kind of field schema, defaults where left out")
		@Test
		void shouldSetupAnalyzerAndLengthPivot() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(GetterBasedEntityFulltextFieldSettings.class);
					final SealedEntitySchema schema = session.getEntitySchema(
						GetterBasedEntityFulltextFieldSettings.ENTITY_NAME).orElseThrow();

					final AttributeSchemaContract name = schema.getAttribute("name").orElseThrow();
					assertEquals(FulltextAnalyzerSchemaContract.HTML_TEXT, name.getAnalyzer());
					assertEquals(8, name.getLengthPivot());
					assertEquals(valueOf(2.5), name.getSearchWeight());
					final AttributeSchemaContract plainName = schema.getAttribute("plainName").orElseThrow();
					assertEquals(FulltextAnalyzerSchemaContract.TEXT, plainName.getAnalyzer());
					assertEquals(AttributeSchemaContract.DEFAULT_LENGTH_PIVOT, plainName.getLengthPivot());
					assertEquals(valueOf(1), plainName.getSearchWeight());

					final AttributeSchemaContract globalTitle = session.getCatalogSchema()
						.getAttribute("fieldSettingsGlobalTitle").orElseThrow();
					assertEquals(FulltextAnalyzerSchemaContract.TEXT, globalTitle.getAnalyzer());
					assertEquals(12, globalTitle.getLengthPivot());
					assertEquals(valueOf(3.5), globalTitle.getSearchWeight());
					final AttributeSchemaContract label = schema.getReference("marketingBrand").orElseThrow()
						.getAttribute("label").orElseThrow();
					assertEquals(FulltextAnalyzerSchemaContract.HTML_TEXT, label.getAnalyzer());
					assertEquals(AttributeSchemaContract.DEFAULT_LENGTH_PIVOT, label.getLengthPivot());
					assertEquals(valueOf(4.5), label.getSearchWeight());

					final AssociatedDataSchemaContract body = schema.getAssociatedData("body").orElseThrow();
					assertEquals(FulltextAnalyzerSchemaContract.HTML_TEXT, body.getAnalyzer());
					assertEquals(400, body.getLengthPivot());
					assertEquals(valueOf(0), body.getSearchWeight());
					assertEquals(valueOf(5.5), schema.getAssociatedData("paragraphs").orElseThrow().getSearchWeight());
					assertEquals(valueOf(6.5), schema.getAssociatedData("article").orElseThrow().getSearchWeight());
				}
			);
		}

		@DisplayName("re-analyzing an unchanged model produces no mutations")
		@Test
		void shouldProduceNoMutationsWhenReanalyzedUnchanged() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchemaFromModelClass(GetterBasedEntityFulltextFieldSettings.class);

					final LocalCatalogSchemaMutation[] mutations = analyzeAndCaptureMutations(
						session, GetterBasedEntityFulltextFieldSettings.class
					);

					assertEquals(0, mutations.length, "Expected no mutations but got: " + Arrays.toString(mutations));
				}
			);
		}

	}


	/** Exercises normalization annotations on candidate schemas without reaching later-phase WAL serialization. */
	@Nested
	@DisplayName("Normalized attributes declared by annotation")
	class NormalizedAttributes {

		/** Entity, global and reference steps preserve declared order and string-valued parameters. */
		@Test
		@DisplayName("Normalization maps to every attribute location alongside scoped indexing")
		void shouldMapNormalizationAnnotations() {
			ClassSchemaAnalyzerTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final Candidate candidate = analyzeCandidate(
					session, GetterBasedEntityNormalizedEvolutionV1.class, null
				);
				final EntitySchemaContract schema = candidate.entity();
				final AttributeSchemaContract code = schema.getAttribute("code").orElseThrow();
				assertEquals(List.of(lowercase(), removeCharacters("- ")), code.getNormalization());
				assertFalse(code.isFilterableInScope(Scope.LIVE));
				assertTrue(code.isFilterableInScope(Scope.ARCHIVED));
				assertEquals(List.of(asciiFolding()), candidate.catalog()
					.getAttribute("normalizedGlobalCode").orElseThrow().getNormalization());
				assertEquals(List.of(asciiFolding()), schema.getAttribute("normalizedGlobalCode")
					.orElseThrow().getNormalization());
				assertEquals(List.of(trim()), schema.getReference("brand").orElseThrow()
					.getAttribute("labels").orElseThrow().getNormalization());
				assertEquals(0, analyzeCandidate(session, GetterBasedEntityNormalizedEvolutionV1.class, candidate)
					.mutations().length);
			});
		}

		/** Omitting normalization in a later model withdraws it on all three attribute locations. */
		@Test
		@DisplayName("Removing normalization annotations removes the declarations")
		void shouldWithdrawNormalizationOmittedByLaterModel() {
			ClassSchemaAnalyzerTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final Candidate original = analyzeCandidate(
					session, GetterBasedEntityNormalizedEvolutionV1.class, null
				);
				final Candidate changed = analyzeCandidate(
					session, GetterBasedEntityNormalizedEvolutionV2.class, original
				);
				assertTrue(changed.entity().getAttribute("code").orElseThrow().getNormalization().isEmpty());
				assertTrue(changed.catalog().getAttribute("normalizedGlobalCode")
					.orElseThrow().getNormalization().isEmpty());
				assertTrue(changed.entity().getReference("brand").orElseThrow()
					.getAttribute("labels").orElseThrow().getNormalization().isEmpty());
			});
		}

		/**
		 * Analyzes the candidate in memory, presenting any preceding candidate as the session's schema.
		 *
		 * @param session session whose catalog schema is the base of the first analysis
		 * @param model annotated model class to analyze
		 * @param previous result of the preceding analysis to build upon, or `null` for the first one
		 * @return catalog and entity schemas produced by the analysis, with the mutations that led to them
		 */
		@Nonnull
		private Candidate analyzeCandidate(
			@Nonnull EvitaSessionContract session,
			@Nonnull Class<?> model,
			@Nullable Candidate previous
		) {
			final CatalogSchemaBuilder catalog = previous == null ? session.getCatalogSchema().openForWrite() :
				new InternalCatalogSchemaBuilder(previous.catalog());
			final EvitaSessionContract candidateSession = Mockito.mock(EvitaSessionContract.class);
			Mockito.when(candidateSession.getEntitySchema(GetterBasedEntityNormalizedEvolutionV1.ENTITY_NAME))
				.thenReturn(previous == null ? Optional.empty() : Optional.of(
					new EntitySchemaDecorator(previous::catalog, (EntitySchema) previous.entity())
				));
			final AtomicReference<EntitySchemaBuilder> entity = new AtomicReference<>();
			final ClassSchemaAnalyzer analyzer = new ClassSchemaAnalyzer(
				model, ReflectionLookup.NO_CACHE_INSTANCE, (catalogBuilder, entityBuilder) -> entity.set(entityBuilder)
			);
			final ClassSchemaAnalyzer.AnalysisResult result = analyzer.analyze(candidateSession, catalog);
			return new Candidate(catalog.toInstance(), entity.get().toInstance(), result.mutations());
		}

		/**
		 * In-memory analyzer output used to verify schema evolution without persisting a mutation.
		 *
		 * @param catalog catalog schema after applying the analyzer output
		 * @param entity schema of the analyzed entity after applying the analyzer output
		 * @param mutations schema mutations emitted by the analyzer
		 */
		private record Candidate(
			@Nonnull CatalogSchemaContract catalog,
			@Nonnull EntitySchemaContract entity,
			@Nonnull LocalCatalogSchemaMutation[] mutations
		) {
		}
	}

	/** Verifies both annotation shapes, replacement scopes and the shared composition weight. */
	@Nested
	@DisplayName("Reference searchableThrough annotations")
	@Tag(FULLTEXT)
	class SearchableThroughAnnotations {

		/** Without scope entries the general mode lands in LIVE and carries the general weight. */
		@Test
		@DisplayName("general reference composition applies to LIVE with its explicit weight")
		void shouldApplyGeneralSearchableThroughToLive() {
			final CreateReferenceSchemaMutation mutation =
				analyzeReference(SearchableThroughAnnotationFixtures.General.class);
			assertSearchableThrough(mutation, valueOf(0.75), Scope.LIVE);
		}

		/** An annotation silent on composition creates an empty declaration with the default weight. */
		@Test
		@DisplayName("empty mode defaults to none with the default shared weight")
		void shouldKeepEmptySearchableThroughByDefault() {
			final CreateReferenceSchemaMutation mutation =
				analyzeReference(SearchableThroughAnnotationFixtures.Defaults.class);
			assertSearchableThrough(mutation, ReferenceSchemaContract.DEFAULT_SEARCHABLE_THROUGH_WEIGHT);
		}

		/** Scope entries win over the general weight, and scopes they leave out get no mode. */
		@Test
		@DisplayName("scope declarations replace general settings and leave unlisted scopes empty")
		void shouldReplaceGeneralSearchableThroughWithScopedSettings() {
			final CreateReferenceSchemaMutation mutation =
				analyzeReference(SearchableThroughAnnotationFixtures.Scoped.class);
			assertSearchableThrough(mutation, valueOf(0.3), Scope.ARCHIVED);
		}

		/** Differing weights in scope entries ask for per-scope weights, which the single shared weight cannot hold. */
		@Test
		@DisplayName("scope entries declaring different weights are refused by the analyzer")
		void shouldRefuseConflictingScopedWeights() {
			final SchemaClassInvalidException exception = assertThrows(SchemaClassInvalidException.class,
				() -> analyzeReference(SearchableThroughAnnotationFixtures.ConflictingScopedWeights.class));
			assertInstanceOf(InvalidSchemaMutationException.class, exception.getCause());
			assertTrue(exception.getCause().getMessage().contains("`blocks`"));
			assertTrue(exception.getCause().getMessage().contains("0.2"));
			assertTrue(exception.getCause().getMessage().contains("0.8"));
		}

		/** Scope entries repeating one weight agree on it, and it applies to every declared scope. */
		@Test
		@DisplayName("scope entries repeating the same weight share it across all declared scopes")
		void shouldShareRepeatedScopedWeightAcrossScopes() {
			final CreateReferenceSchemaMutation mutation =
				analyzeReference(SearchableThroughAnnotationFixtures.RepeatedScopedWeight.class);
			assertSearchableThrough(mutation, valueOf(0.8), Scope.LIVE, Scope.ARCHIVED);
		}

		/** A scope entry leaving the weight at its default does not reset a weight an earlier entry declares. */
		@Test
		@DisplayName("a later scope entry with the default weight keeps the weight an earlier entry declares")
		void shouldKeepEarlierScopedWeightWhenLaterEntryLeavesDefault() {
			final CreateReferenceSchemaMutation mutation =
				analyzeReference(SearchableThroughAnnotationFixtures.EarlierScopedWeight.class);
			assertSearchableThrough(mutation, valueOf(0.8), Scope.LIVE);
		}

		/** A weight is declared even without a mode, so it is in place once a mode is added. */
		@Test
		@DisplayName("weight is declared even when no scope has a mode")
		void shouldApplyWeightWithoutSearchableThroughMode() {
			final CreateReferenceSchemaMutation mutation =
				analyzeReference(SearchableThroughAnnotationFixtures.WeightOnly.class);
			assertSearchableThrough(mutation, valueOf(0));
		}

		/** A reflected annotation declares its own composition instead of inheriting the original one. */
		@Test
		@DisplayName("general reflected composition is explicitly declared in LIVE")
		void shouldDeclareOwnReflectedSearchableThrough() {
			final ReferenceSchemaContract reference =
				analyzeReflectedReferenceSchema(SearchableThroughAnnotationFixtures.ReflectedGeneral.class);
			assertEquals(Map.of(Scope.LIVE, ReferenceSearchMode.COMPOSITION), reference.getSearchableThroughInScopes());
			assertEquals(valueOf(0.4), reference.getSearchableThroughWeight());
		}

		/** Scope entries of a reflected annotation declare composition only in the scopes they list. */
		@Test
		@DisplayName("scoped reflected composition uses only the supplied scope")
		void shouldDeclareScopedReflectedSearchableThrough() {
			final ReferenceSchemaContract reference =
				analyzeReflectedReferenceSchema(SearchableThroughAnnotationFixtures.ReflectedScoped.class);
			assertEquals(
				Map.of(Scope.ARCHIVED, ReferenceSearchMode.COMPOSITION), reference.getSearchableThroughInScopes()
			);
			assertEquals(valueOf(0.6), reference.getSearchableThroughWeight());
		}

		/** A reflected annotation without composition creates an explicit empty declaration, not an inherited one. */
		@Test
		@DisplayName("reflected annotation defaults to its own empty mode map")
		void shouldDefaultReflectedSearchableThroughToNone() {
			final CreateReflectedReferenceSchemaMutation mutation =
				analyzeReflectedReference(SearchableThroughAnnotationFixtures.ReflectedDefaults.class);
			assertEquals(0, mutation.getSearchableThroughInScopes().length);
			assertEquals(ReferenceSchemaContract.DEFAULT_SEARCHABLE_THROUGH_WEIGHT,
				mutation.getSearchableThroughWeight());
		}

		/** The general annotation array may carry one mode at most. */
		@Test
		@DisplayName("multiple general modes are refused by the analyzer")
		void shouldRefuseMultipleGeneralModes() {
			assertInvalidModes(SearchableThroughAnnotationFixtures.TooManyGeneral.class);
		}

		/** Each scope entry may carry one mode at most. */
		@Test
		@DisplayName("multiple scoped modes are refused by the analyzer")
		void shouldRefuseMultipleScopedModes() {
			assertInvalidModes(SearchableThroughAnnotationFixtures.TooManyScoped.class);
		}

		/** The reflected annotation array may carry one mode at most. */
		@Test
		@DisplayName("multiple reflected modes are refused by the analyzer")
		void shouldRefuseMultipleReflectedModes() {
			assertInvalidModes(SearchableThroughAnnotationFixtures.TooManyReflected.class);
		}

		/** A general mode next to scope entries would be dropped silently, so the analysis refuses it. */
		@Test
		@DisplayName("a general mode cannot be mixed with scope declarations")
		void shouldRefuseMixedGeneralAndScopedModes() {
			assertThrows(SchemaClassInvalidException.class,
				() -> analyzeReference(SearchableThroughAnnotationFixtures.MixedGeneralAndScoped.class));
		}

		/** A negative weight surfaces as a schema mutation error wrapped by the class analysis. */
		@Test
		@DisplayName("invalid annotation weights are refused during analysis")
		void shouldRefuseInvalidAnnotationWeight() {
			final SchemaClassInvalidException exception = assertThrows(SchemaClassInvalidException.class,
				() -> analyzeReference(SearchableThroughAnnotationFixtures.InvalidWeight.class));
			assertInstanceOf(InvalidSchemaMutationException.class, exception.getCause());
		}

		/** Negative zero reaches the mutation with the bit pattern of positive zero. */
		@Test
		@DisplayName("negative zero annotation weight is stored as positive zero")
		void shouldNormalizeNegativeZeroAnnotationWeight() {
			final CreateReferenceSchemaMutation mutation =
				analyzeReference(SearchableThroughAnnotationFixtures.NegativeZero.class);
			assertEquals(valueOf(0), mutation.getSearchableThroughWeight());
		}

		/** Annotation evolution preserves the clear before index withdrawal, including a shared weight change. */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("annotation evolution can withdraw composition and its index while changing the weight")
		void shouldRemoveCompositionBeforeWithdrawingIndex(boolean changeWeight) {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(SearchableThroughAnnotationFixtures.TARGET).updateVia(session);
				session.defineEntitySchema(SearchableThroughAnnotationFixtures.OWNER)
					.withReferenceToEntity(
						"blocks", SearchableThroughAnnotationFixtures.TARGET, Cardinality.ZERO_OR_MORE,
						reference -> reference.indexed().searchableThrough(ReferenceSearchMode.COMPOSITION))
					.updateVia(session);
				session.defineEntitySchemaFromModelClass(changeWeight
					? SearchableThroughAnnotationFixtures.WeightOnly.class
					: SearchableThroughAnnotationFixtures.Defaults.class);
				final ReferenceSchemaContract reference = session
					.getEntitySchema(SearchableThroughAnnotationFixtures.OWNER)
					.orElseThrow().getReference("blocks").orElseThrow();
				assertTrue(reference.getSearchableThroughInScopes().isEmpty());
				assertFalse(reference.isIndexed());
				assertEquals(changeWeight ? valueOf(0) : valueOf(0.5), reference.getSearchableThroughWeight());
			});
		}

		/** Annotation evolution withdraws composition before retargeting the reference to an unmanaged type. */
		@Test
		@DisplayName("annotation evolution can withdraw composition while retargeting to an unmanaged entity type")
		void shouldWithdrawCompositionWhenRetargetingToUnmanagedEntity() {
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(SearchableThroughAnnotationFixtures.TARGET).updateVia(session);
				session.defineEntitySchema(SearchableThroughAnnotationFixtures.OWNER)
					.withReferenceToEntity(
						"blocks", SearchableThroughAnnotationFixtures.TARGET, Cardinality.ZERO_OR_MORE,
						reference -> reference.indexed().searchableThrough(ReferenceSearchMode.COMPOSITION))
					.updateVia(session);
				session.defineEntitySchemaFromModelClass(SearchableThroughAnnotationFixtures.UnmanagedTarget.class);
				final ReferenceSchemaContract reference = session
					.getEntitySchema(SearchableThroughAnnotationFixtures.OWNER)
					.orElseThrow().getReference("blocks").orElseThrow();
				assertEquals("ExternalBlock", reference.getReferencedEntityType());
				assertFalse(reference.isReferencedEntityTypeManaged());
				assertTrue(reference.getSearchableThroughInScopes().isEmpty());
			});
		}

		/**
		 * Checks the exact declared scope map and the one shared weight.
		 * @param mutation annotation-derived creation mutation whose declaration is verified
		 * @param weight decimal ranking contribution supplied by this case
		 * @param scopes scopes expected to declare composition
		 */
		private void assertSearchableThrough(
			CreateReferenceSchemaMutation mutation, @Nonnull BigDecimal weight, Scope... scopes
		) {
			assertArrayEquals(scopes, Arrays.stream(mutation.getSearchableThroughInScopes())
				.map(entry -> entry.scope()).toArray(Scope[]::new));
			assertTrue(Arrays.stream(mutation.getSearchableThroughInScopes())
				.allMatch(entry -> entry.mode() == ReferenceSearchMode.COMPOSITION));
			assertEquals(weight, mutation.getSearchableThroughWeight());
		}

		/** Extracts the normal reference creation from real schema analysis. */
		private CreateReferenceSchemaMutation analyzeReference(Class<?> model) {
			final AtomicReference<CreateReferenceSchemaMutation> result = new AtomicReference<>();
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final ClassSchemaAnalyzer.AnalysisResult analysis = new ClassSchemaAnalyzer(model,
					ReflectionLookup.NO_CACHE_INSTANCE).analyze(session, session.getCatalogSchema().openForWrite());
				result.set(streamEntitySchemaMutations(analysis.entityMutations(), CreateReferenceSchemaMutation.class)
					.filter(mutation -> "blocks".equals(mutation.getName())).findFirst().orElseThrow());
			});
			return result.get();
		}

		/** Extracts the reflected reference creation from real schema analysis. */
		private CreateReflectedReferenceSchemaMutation analyzeReflectedReference(Class<?> model) {
			final AtomicReference<CreateReflectedReferenceSchemaMutation> result = new AtomicReference<>();
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final ClassSchemaAnalyzer.AnalysisResult analysis = new ClassSchemaAnalyzer(model,
					ReflectionLookup.NO_CACHE_INSTANCE).analyze(session, session.getCatalogSchema().openForWrite());
				result.set(streamEntitySchemaMutations(
						analysis.entityMutations(), CreateReflectedReferenceSchemaMutation.class
					)
					.filter(mutation -> "blocks".equals(mutation.getName())).findFirst().orElseThrow());
			});
			return result.get();
		}

		/**
		 * Replays every mutation the analysis emits for the reflected reference. The declaration folds into the
		 * creation only when no index change follows it, so the effective reference is what the annotation decides.
		 */
		private ReferenceSchemaContract analyzeReflectedReferenceSchema(Class<?> model) {
			final AtomicReference<ReferenceSchemaContract> result = new AtomicReference<>();
			ClassSchemaAnalyzerTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final ClassSchemaAnalyzer.AnalysisResult analysis = new ClassSchemaAnalyzer(model,
					ReflectionLookup.NO_CACHE_INSTANCE).analyze(session, session.getCatalogSchema().openForWrite());
				final EntitySchemaContract owner =
					EntitySchema._internalBuild(SearchableThroughAnnotationFixtures.OWNER);
				ReferenceSchemaContract reference = null;
				for (final ReferenceSchemaMutation mutation : streamEntitySchemaMutations(
					analysis.entityMutations(), ReferenceSchemaMutation.class
				).filter(it -> "blocks".equals(it.getName())).toList()) {
					reference = mutation.mutate(owner, reference, ConsistencyChecks.SKIP);
				}
				result.set(reference);
			});
			return Objects.requireNonNull(result.get());
		}

		/** More than one annotation mode is a schema mutation error wrapped by class analysis. */
		private void assertInvalidModes(Class<?> model) {
			final SchemaClassInvalidException exception = assertThrows(SchemaClassInvalidException.class, () -> {
				if (model == SearchableThroughAnnotationFixtures.TooManyReflected.class) {
					analyzeReflectedReference(model);
				} else {
					analyzeReference(model);
				}
			});
			assertInstanceOf(InvalidSchemaMutationException.class, exception.getCause());
			assertTrue(exception.getCause().getMessage().contains("more than one searchableThrough mode"));
		}
	}

}
