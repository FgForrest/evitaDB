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

package io.evitadb.api.requestResponse.schema.mutation.attribute;

import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.requestResponse.schema.builder.InternalEntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntityAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.api.requestResponse.schema.builder.InternalSchemaBuilderHelper.MutationCombinationResult;
import io.evitadb.api.requestResponse.schema.dto.AttributeSchema;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator;
import io.evitadb.api.requestResponse.schema.dto.EntityAttributeSchema;
import io.evitadb.api.requestResponse.schema.dto.GlobalAttributeSchema;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeUniquenessType;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.Scope;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.schema.FulltextAnalyzerSchemaContract;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Tag;

import static java.math.BigDecimal.valueOf;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.SCHEMA;
import static java.util.Optional.of;
import static org.junit.jupiter.api.Assertions.*;

/**
 * This test verifies {@link CreateAttributeSchemaMutation} class.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
@DisplayName("CreateAttributeSchemaMutation")
@Tag(CONTRACT)
@Tag(SCHEMA)
@Tag(ATTRIBUTE)
class CreateAttributeSchemaMutationTest {
	static final String ATTRIBUTE_NAME = "name";

	@Nonnull
	static EntityAttributeSchemaContract createExistingEntityAttributeSchema() {
		return EntityAttributeSchema._internalBuild(
			ATTRIBUTE_NAME,
			"oldDescription",
			"oldDeprecationNotice",
			new ScopedAttributeUniquenessType[] {
				new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE)
			},
			Scope.NO_SCOPE,
			null,
			null,
			Scope.NO_SCOPE,
			false,
			false,
			false,
			Integer.class,
			null,
			2,
			ConflictResolutionOverride.INHERITED,
			null,
			FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
			AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	@Nonnull
	static GlobalAttributeSchemaContract createExistingGlobalAttributeSchema() {
		return GlobalAttributeSchema._internalBuild(
			ATTRIBUTE_NAME,
			"description",
			"deprecationNotice",
			new ScopedAttributeUniquenessType[]{
				new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE)
			},
			new ScopedGlobalAttributeUniquenessType[]{
				new ScopedGlobalAttributeUniquenessType(Scope.LIVE, GlobalAttributeUniquenessType.NOT_UNIQUE)
			},
			Scope.NO_SCOPE,
			null,
			null,
			Scope.NO_SCOPE,
			false,
			false,
			false,
			Integer.class,
			null,
			2,
			ConflictResolutionOverride.INHERITED,
			null,
			FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
			AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	@Nonnull
	static AttributeSchemaContract createExistingAttributeSchema() {
		return AttributeSchema._internalBuild(
			ATTRIBUTE_NAME,
			"oldDescription",
			"oldDeprecationNotice",
			new ScopedAttributeUniquenessType[]{
				new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE)
			},
			Scope.NO_SCOPE,
			null,
			null,
			Scope.NO_SCOPE,
			false,
			false,
			false,
			Integer.class,
			null,
			2,
			ConflictResolutionOverride.INHERITED,
			null,
			FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
			AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	/**
	 * Provides the reference mock shared by tests that customize individual contract getters.
	 * @return a named reference with a valid default decimal composition weight
	 */
	@Nonnull
	static ReferenceSchemaContract createMockedReferenceSchema() {
		final ReferenceSchemaContract referenceSchema = Mockito.mock(ReferenceSchema.class);
		Mockito.when(referenceSchema.getName()).thenReturn("referenceName");
		Mockito.when(referenceSchema.getReferencedEntityType()).thenReturn("abd");
		Mockito.when(referenceSchema.getSearchableThroughWeight())
			.thenReturn(ReferenceSchemaContract.DEFAULT_SEARCHABLE_THROUGH_WEIGHT);
		return referenceSchema;
	}

	/**
	 * Builds a plain, non-filterable, capability-free attribute schema of the requested type. The `String` and
	 * `String[]` forms are what the filter-capability tests across this package start from, since
	 * {@link #createExistingAttributeSchema()} declares an `Integer` attribute the substring capability refuses on
	 * type alone.
	 *
	 * @param type the attribute data type
	 * @return the attribute schema
	 */
	@Nonnull
	static AttributeSchemaContract createAttributeSchemaOfType(@Nonnull Class<? extends Serializable> type) {
		return AttributeSchema._internalBuild(
			ATTRIBUTE_NAME, null, null,
			null,
			Scope.NO_SCOPE, null, null, Scope.NO_SCOPE,
			false, false, false,
			type, null, 0,
			ConflictResolutionOverride.INHERITED,
			null,
			FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
			AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	/**
	 * The `String` form of {@link #createAttributeSchemaOfType(Class)}.
	 *
	 * @return a non-filterable, capability-free `String` attribute schema
	 */
	@Nonnull
	static AttributeSchemaContract createStringAttributeSchema() {
		return createAttributeSchemaOfType(String.class);
	}

	/**
	 * The entity-level counterpart of {@link #createStringAttributeSchema()} - a distinct DTO with its own
	 * `_internalBuild` arm and its own serializer, so it cannot be a wrapper of the plain form.
	 *
	 * @return a non-filterable, capability-free `String` entity attribute schema
	 */
	@Nonnull
	static EntityAttributeSchemaContract createStringEntityAttributeSchema() {
		return EntityAttributeSchema._internalBuild(
			ATTRIBUTE_NAME, null, null,
			null,
			Scope.NO_SCOPE, null, null, Scope.NO_SCOPE,
			false, false, false,
			String.class, null, 0,
			ConflictResolutionOverride.INHERITED,
			null,
			FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
			AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	/**
	 * The catalog-level counterpart of {@link #createStringAttributeSchema()}.
	 *
	 * @return a non-filterable, capability-free `String` global attribute schema
	 */
	@Nonnull
	static GlobalAttributeSchemaContract createStringGlobalAttributeSchema() {
		// the untyped nulls would leave the array- and map-shaped overloads equally applicable
		return GlobalAttributeSchema._internalBuild(
			ATTRIBUTE_NAME, null, null,
			null,
			(ScopedGlobalAttributeUniquenessType[]) null,
			Scope.NO_SCOPE, null, null, Scope.NO_SCOPE,
			false, false, false,
			String.class, null, 0,
			ConflictResolutionOverride.INHERITED,
			null,
			FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
			AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	/**
	 * Builds a non-filterable, capability-free attribute schema of the requested type holding the default value. The
	 * tests of a default value compared as a stored value - a range told apart from an `equals` one - start from it.
	 *
	 * @param type         the attribute data type
	 * @param defaultValue the default value the attribute holds
	 * @param <T>          the attribute data type
	 * @return the attribute schema
	 */
	@Nonnull
	static <T extends Serializable> AttributeSchemaContract createAttributeSchemaWithDefaultValue(
		@Nonnull Class<T> type,
		@Nonnull T defaultValue
	) {
		return AttributeSchema._internalBuild(
			ATTRIBUTE_NAME, null, null,
			null,
			Scope.NO_SCOPE, null, Scope.NO_SCOPE, Scope.NO_SCOPE,
			false, false, false,
			type, defaultValue, 0,
			ConflictResolutionOverride.INHERITED,
			null, FulltextAnalyzerSchemaContract.TEXT,
			AttributeSchemaContract.DEFAULT_LENGTH_PIVOT, AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	/**
	 * The entity-level counterpart of {@link #createAttributeSchemaWithDefaultValue(Class, Serializable)}.
	 *
	 * @param type         the attribute data type
	 * @param defaultValue the default value the attribute holds
	 * @param <T>          the attribute data type
	 * @return the entity attribute schema
	 */
	@Nonnull
	static <T extends Serializable> EntityAttributeSchemaContract createEntityAttributeSchemaWithDefaultValue(
		@Nonnull Class<T> type,
		@Nonnull T defaultValue
	) {
		return EntityAttributeSchema._internalBuild(
			ATTRIBUTE_NAME, null, null,
			null,
			Scope.NO_SCOPE, null, Scope.NO_SCOPE, Scope.NO_SCOPE,
			false, false, false,
			type, defaultValue, 0,
			ConflictResolutionOverride.INHERITED,
			null, FulltextAnalyzerSchemaContract.TEXT,
			AttributeSchemaContract.DEFAULT_LENGTH_PIVOT, AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	/**
	 * The catalog-level counterpart of {@link #createAttributeSchemaWithDefaultValue(Class, Serializable)}.
	 *
	 * @param type         the attribute data type
	 * @param defaultValue the default value the attribute holds
	 * @param <T>          the attribute data type
	 * @return the global attribute schema
	 */
	@Nonnull
	static <T extends Serializable> GlobalAttributeSchemaContract createGlobalAttributeSchemaWithDefaultValue(
		@Nonnull Class<T> type,
		@Nonnull T defaultValue
	) {
		// the untyped nulls would leave the array- and map-shaped overloads equally applicable
		return GlobalAttributeSchema._internalBuild(
			ATTRIBUTE_NAME, null, null,
			null,
			(ScopedGlobalAttributeUniquenessType[]) null,
			Scope.NO_SCOPE, null, Scope.NO_SCOPE, Scope.NO_SCOPE,
			false, false, false,
			type, defaultValue, 0,
			ConflictResolutionOverride.INHERITED,
			null, FulltextAnalyzerSchemaContract.TEXT,
			AttributeSchemaContract.DEFAULT_LENGTH_PIVOT, AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	@Test
	@DisplayName("Should throw exception when invalid type is provided")
	void shouldThrowExceptionWhenInvalidTypeIsProvided() {
		assertThrows(
			InvalidSchemaMutationException.class,
			() -> new CreateAttributeSchemaMutation(
				ATTRIBUTE_NAME, "description", "deprecationNotice",
				AttributeUniquenessType.NOT_UNIQUE, false, false, false, false, false,
				Serializable.class, null, 2
			)
		);
	}

	@Test
	@DisplayName("Should be replaced with individual mutations when attribute was removed and created with different settings")
	void shouldBeReplacedWithIndividualMutationsWhenAttributeWasRemovedAndCreatedWithDifferentSettings() {
		final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, "description", "deprecationNotice",
			AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION, true, true, true, true, true,
			String.class, "abc", 0
		);
		final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
		Mockito.when(entitySchema.getAttribute(ATTRIBUTE_NAME))
			.thenReturn(
				of(createExistingEntityAttributeSchema())
			);
		final RemoveAttributeSchemaMutation removeMutation = new RemoveAttributeSchemaMutation(ATTRIBUTE_NAME);
		final MutationCombinationResult<LocalEntitySchemaMutation> result = mutation.combineWith(
			Mockito.mock(CatalogSchemaContract.class),
			entitySchema,
			removeMutation
		);
		assertNotNull(result);
		assertFalse(result.discarded());
		assertEquals(10, result.current().length);
		assertTrue(Arrays.stream(result.current()).anyMatch(ModifyAttributeSchemaDescriptionMutation.class::isInstance));
		assertTrue(Arrays.stream(result.current()).anyMatch(
			ModifyAttributeSchemaDeprecationNoticeMutation.class::isInstance));
		assertTrue(Arrays.stream(result.current()).anyMatch(ModifyAttributeSchemaTypeMutation.class::isInstance));
		assertTrue(Arrays.stream(result.current()).anyMatch(ModifyAttributeSchemaDefaultValueMutation.class::isInstance));
		assertTrue(Arrays.stream(result.current()).anyMatch(SetAttributeSchemaLocalizedMutation.class::isInstance));
		assertTrue(Arrays.stream(result.current()).anyMatch(SetAttributeSchemaNullableMutation.class::isInstance));
		assertTrue(Arrays.stream(result.current()).anyMatch(SetAttributeSchemaUniqueMutation.class::isInstance));
		assertTrue(Arrays.stream(result.current()).anyMatch(SetAttributeSchemaFilterableMutation.class::isInstance));
		assertTrue(Arrays.stream(result.current()).anyMatch(SetAttributeSchemaSortableMutation.class::isInstance));
		assertTrue(Arrays.stream(result.current()).anyMatch(SetAttributeSchemaRepresentativeMutation.class::isInstance));
	}

	@Test
	@DisplayName("Should leave only the default value mutation when the new range merely encodes to the same numbers")
	void shouldLeaveOnlyDefaultValueMutationWhenRangeDefaultValueDiffersOnlyInRepresentation() {
		final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, null, null,
			AttributeUniquenessType.NOT_UNIQUE, false, false, false, false, false,
			BigDecimalNumberRange.class, BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0")), 0
		);
		final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
		Mockito.when(entitySchema.getAttribute(ATTRIBUTE_NAME))
			.thenReturn(
				of(
					createEntityAttributeSchemaWithDefaultValue(
						BigDecimalNumberRange.class,
						BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
					)
				)
			);

		final MutationCombinationResult<LocalEntitySchemaMutation> result = mutation.combineWith(
			Mockito.mock(CatalogSchemaContract.class), entitySchema, new RemoveAttributeSchemaMutation(ATTRIBUTE_NAME)
		);

		// the removed attribute differs in its default value alone, so the only mutation left is the one replacing it
		assertNotNull(result);
		assertNull(result.origin());
		assertNotNull(result.current());
		assertEquals(1, result.current().length, () -> Arrays.toString(result.current()));
		final ModifyAttributeSchemaDefaultValueMutation defaultValueMutation = assertInstanceOf(
			ModifyAttributeSchemaDefaultValueMutation.class, result.current()[0]
		);
		assertEquals("[1.0,2.0]", String.valueOf(defaultValueMutation.getDefaultValue()));
	}

	@Test
	@DisplayName("Should discard both mutations when the attribute comes again with the identical range default value")
	void shouldDiscardBothMutationsWhenAttributeComesAgainWithIdenticalRangeDefaultValue() {
		final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, null, null,
			AttributeUniquenessType.NOT_UNIQUE, false, false, false, false, false,
			BigDecimalNumberRange.class, BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20")), 0
		);
		final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
		Mockito.when(entitySchema.getAttribute(ATTRIBUTE_NAME))
			.thenReturn(
				of(
					createEntityAttributeSchemaWithDefaultValue(
						BigDecimalNumberRange.class,
						BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
					)
				)
			);

		final MutationCombinationResult<LocalEntitySchemaMutation> result = mutation.combineWith(
			Mockito.mock(CatalogSchemaContract.class), entitySchema, new RemoveAttributeSchemaMutation(ATTRIBUTE_NAME)
		);

		assertNotNull(result);
		assertNull(result.origin());
		assertNull(result.current(), () -> Arrays.toString(result.current()));
	}

	@Test
	@DisplayName("Should leave mutation intact when removal mutation targets different attribute")
	void shouldLeaveMutationIntactWhenRemovalMutationTargetsDifferentAttribute() {
		final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, "description", "deprecationNotice",
			AttributeUniquenessType.NOT_UNIQUE, false, false, false, false, false,
			String.class, null, 0
		);
		final RemoveAttributeSchemaMutation removeMutation = new RemoveAttributeSchemaMutation("differentName");
		assertNull(mutation.combineWith(null, null, removeMutation));
	}

	@Test
	@DisplayName("Should create entity attribute")
	void shouldCreateEntityAttribute() {
		final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, "description", "deprecationNotice",
			new ScopedAttributeUniquenessType[]{ new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE) },
			Scope.NO_SCOPE, Scope.NO_SCOPE, true, true, false,
			String.class, null, 0
		);
		final EntityAttributeSchemaContract attributeSchema = mutation.mutate(Mockito.mock(CatalogSchemaContract.class), null, EntityAttributeSchemaContract.class);
		assertNotNull(attributeSchema);
		assertEquals(ATTRIBUTE_NAME, attributeSchema.getName());
		assertEquals("description", attributeSchema.getDescription());
		assertEquals("deprecationNotice", attributeSchema.getDeprecationNotice());
		assertSame(String.class, attributeSchema.getType());
		assertTrue(attributeSchema.isLocalized());
		assertTrue(attributeSchema.isNullable());
		assertFalse(attributeSchema.isSortable());
		assertTrue(attributeSchema.getSortableInScopes().isEmpty());
		assertFalse(attributeSchema.isFilterable());
		assertTrue(attributeSchema.getFilterableInScopes().isEmpty());
		assertEquals(AttributeUniquenessType.NOT_UNIQUE, attributeSchema.getUniquenessType());
		assertNull(attributeSchema.getDefaultValue());
		assertEquals(0, attributeSchema.getIndexedDecimalPlaces());
	}

	@Test
	@DisplayName("Should create reference attribute")
	void shouldCreateReferenceAttribute() {
		final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, "description", "deprecationNotice",
			new ScopedAttributeUniquenessType[]{ new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE) },
			Scope.NO_SCOPE, Scope.NO_SCOPE, true, true, false,
			String.class, null, 0
		);
		final AttributeSchemaContract attributeSchema = mutation.mutate(Mockito.mock(CatalogSchemaContract.class), null, AttributeSchemaContract.class);
		assertNotNull(attributeSchema);
		assertEquals(ATTRIBUTE_NAME, attributeSchema.getName());
		assertEquals("description", attributeSchema.getDescription());
		assertEquals("deprecationNotice", attributeSchema.getDeprecationNotice());
		assertSame(String.class, attributeSchema.getType());
		assertTrue(attributeSchema.isLocalized());
		assertTrue(attributeSchema.isNullable());
		assertFalse(attributeSchema.isSortable());
		assertTrue(attributeSchema.getSortableInScopes().isEmpty());
		assertFalse(attributeSchema.isFilterable());
		assertTrue(attributeSchema.getFilterableInScopes().isEmpty());
		assertEquals(AttributeUniquenessType.NOT_UNIQUE, attributeSchema.getUniquenessType());
		assertNull(attributeSchema.getDefaultValue());
		assertEquals(0, attributeSchema.getIndexedDecimalPlaces());
	}

	@Test
	@DisplayName("Should create attribute in entity")
	void shouldCreateAttributeInEntity() {
		final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, "description", "deprecationNotice",
			new ScopedAttributeUniquenessType[]{ new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE) },
			Scope.NO_SCOPE, Scope.NO_SCOPE, true, true, false,
			String.class, null, 0
		);
		final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
		Mockito.when(entitySchema.version()).thenReturn(1);
		final EntitySchemaContract newEntitySchema = mutation.mutate(Mockito.mock(CatalogSchemaContract.class), entitySchema);
		assertNotNull(newEntitySchema);
		assertEquals(2, newEntitySchema.version());
		final AttributeSchemaContract attributeSchema = newEntitySchema.getAttribute(ATTRIBUTE_NAME).orElseThrow();
		assertNotNull(attributeSchema);
		assertEquals(ATTRIBUTE_NAME, attributeSchema.getName());
		assertEquals("description", attributeSchema.getDescription());
		assertEquals("deprecationNotice", attributeSchema.getDeprecationNotice());
		assertSame(String.class, attributeSchema.getType());
		assertTrue(attributeSchema.isLocalized());
		assertTrue(attributeSchema.isNullable());
		assertFalse(attributeSchema.isSortable());
		assertTrue(attributeSchema.getSortableInScopes().isEmpty());
		assertFalse(attributeSchema.isFilterable());
		assertTrue(attributeSchema.getFilterableInScopes().isEmpty());
		assertEquals(AttributeUniquenessType.NOT_UNIQUE, attributeSchema.getUniquenessType());
		assertNull(attributeSchema.getDefaultValue());
		assertEquals(0, attributeSchema.getIndexedDecimalPlaces());
	}

	@Test
	@DisplayName("Should create attribute in reference")
	void shouldCreateAttributeInReference() {
		final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, "description", "deprecationNotice",
			new ScopedAttributeUniquenessType[]{ new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE) },
			Scope.NO_SCOPE, Scope.NO_SCOPE, true, true, false,
			String.class, null, 0
		);
		final ReferenceSchemaContract referenceSchema = createMockedReferenceSchema();
		final ReferenceSchemaContract newReferenceSchema = mutation.mutate(Mockito.mock(EntitySchemaContract.class), referenceSchema);
		assertNotNull(newReferenceSchema);
		final AttributeSchemaContract attributeSchema = newReferenceSchema.getAttribute(ATTRIBUTE_NAME).orElseThrow();
		assertNotNull(attributeSchema);
		assertEquals(ATTRIBUTE_NAME, attributeSchema.getName());
		assertEquals("description", attributeSchema.getDescription());
		assertEquals("deprecationNotice", attributeSchema.getDeprecationNotice());
		assertSame(String.class, attributeSchema.getType());
		assertTrue(attributeSchema.isLocalized());
		assertTrue(attributeSchema.isNullable());
		assertFalse(attributeSchema.isSortable());
		assertTrue(attributeSchema.getSortableInScopes().isEmpty());
		assertFalse(attributeSchema.isFilterable());
		assertTrue(attributeSchema.getFilterableInScopes().isEmpty());
		assertEquals(AttributeUniquenessType.NOT_UNIQUE, attributeSchema.getUniquenessType(Scope.LIVE));
		assertNull(attributeSchema.getDefaultValue());
		assertEquals(0, attributeSchema.getIndexedDecimalPlaces());
	}

	@Test
	@DisplayName("Should throw exception when mutating entity schema with existing attribute")
	void shouldThrowExceptionWhenMutatingEntitySchemaWithExistingAttribute() {
		final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, "description", "deprecationNotice",
			new ScopedAttributeUniquenessType[]{ new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE) },
			Scope.NO_SCOPE, Scope.NO_SCOPE, false, false, false,
			String.class, null, 0
		);
		assertThrows(
			InvalidSchemaMutationException.class,
			() -> {
				final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
				Mockito.when(entitySchema.getAttribute(ATTRIBUTE_NAME))
					.thenReturn(of(createExistingEntityAttributeSchema()));
				mutation.mutate(Mockito.mock(CatalogSchemaContract.class), entitySchema);
			}
		);
	}

	@Nested
	@DisplayName("filter accelerators")
	class Accelerators {

		@Test
		@DisplayName("Should carry the filter capabilities through to the created attribute schema")
		void shouldCarryFilterCapabilitiesToCreatedSchema() {
			final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
				ATTRIBUTE_NAME, null, null,
				null,
				Scope.DEFAULT_SCOPES,
				new ScopedAttributeFilterAccelerators[]{
					new ScopedAttributeFilterAccelerators(Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH)
				},
				null,
				Scope.NO_SCOPE, false, false, false,
				String.class, null, 0,
				ConflictResolutionOverride.INHERITED
			);
			final AttributeSchemaContract created = mutation.mutate(
				null, null, AttributeSchemaContract.class
			);
			assertEquals(
				Set.of(AttributeFilterAccelerator.SUBSTRING_SEARCH), created.getAcceleratorsInScope(Scope.LIVE)
			);
		}

		@Test
		@DisplayName("Should default the filter capabilities to none when the field is absent on the wire")
		void shouldDefaultFilterCapabilitiesToNoneWhenAbsentOnTheWire() {
			final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
				ATTRIBUTE_NAME, null, null,
				null, Scope.DEFAULT_SCOPES, null, null, Scope.NO_SCOPE, false, false, false,
				String.class, null, 0,
				ConflictResolutionOverride.INHERITED
			);
			assertNotNull(mutation.getAcceleratorsInScopes());
			assertEquals(0, mutation.getAcceleratorsInScopes().length);
		}

		@Test
		@DisplayName("Should refuse creating a non-String attribute that declares the substring capability")
		void shouldRefuseCreatingNonStringAttributeWithSubstringCapability() {
			// no set-filterable mutation follows a create assembled field by field over the wire, so the create mutation
			// has to make this check itself
			final InvalidSchemaMutationException exception = assertThrows(
				InvalidSchemaMutationException.class,
				() -> new CreateAttributeSchemaMutation(
					ATTRIBUTE_NAME, null, null,
					null,
					Scope.DEFAULT_SCOPES,
					new ScopedAttributeFilterAccelerators[]{
						new ScopedAttributeFilterAccelerators(Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH)
					},
					null,
					Scope.NO_SCOPE, false, false, false,
					Integer.class, null, 0,
					ConflictResolutionOverride.INHERITED
				)
			);
			assertTrue(exception.getMessage().contains("String"));
		}

		@Test
		@DisplayName("Should refuse creating an attribute whose accelerator scope has no filter index")
		void shouldRefuseCreatingAttributeWithAcceleratorInScopeWithoutFilterIndex() {
			// LIVE is filterable and ARCHIVED is neither filterable nor unique, so the ARCHIVED carrier is orphaned
			assertThrows(
				InvalidSchemaMutationException.class,
				() -> new CreateAttributeSchemaMutation(
					ATTRIBUTE_NAME, null, null,
					null,
					new Scope[]{Scope.LIVE},
					new ScopedAttributeFilterAccelerators[]{
						new ScopedAttributeFilterAccelerators(
							Scope.ARCHIVED, AttributeFilterAccelerator.SUBSTRING_SEARCH
						)
					},
					null,
					Scope.NO_SCOPE, false, false, false,
					String.class, null, 0,
					ConflictResolutionOverride.INHERITED
				)
			);
		}

		@Test
		@DisplayName("Should accept an accelerator on a scope that is only unique, never filterable")
		void shouldAcceptAcceleratorOnUniqueOnlyScope() {
			// this is the case the filterability-bound rule rejected: the create mutation carries both declarations
			// itself, so it can see that `unique()` already supplies the filter index the accelerator rides on
			final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
				ATTRIBUTE_NAME, null, null,
				new ScopedAttributeUniquenessType[]{
					new ScopedAttributeUniquenessType(
						Scope.LIVE, AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION
					)
				},
				Scope.NO_SCOPE,
				new ScopedAttributeFilterAccelerators[]{
					new ScopedAttributeFilterAccelerators(Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH)
				},
				null,
				Scope.NO_SCOPE, false, false, false,
				String.class, null, 0,
				ConflictResolutionOverride.INHERITED
			);

			final AttributeSchemaContract created = mutation.mutate(null, null, AttributeSchemaContract.class);
			assertFalse(created.isFilterableInScope(Scope.LIVE));
			assertTrue(created.isUniqueInScope(Scope.LIVE));
			assertTrue(created.hasFilterIndexInScope(Scope.LIVE));
			assertEquals(
				Set.of(AttributeFilterAccelerator.SUBSTRING_SEARCH), created.getAcceleratorsInScope(Scope.LIVE)
			);
		}

		@Test
		@DisplayName("Should refuse an accelerator when the attribute is neither filterable nor unique anywhere")
		void shouldRefuseAcceleratorWhenNeitherFilterableNorUnique() {
			// the negative control for the relaxed rule - dropping the filterability requirement must not turn the
			// check into a no-op
			assertThrows(
				InvalidSchemaMutationException.class,
				() -> new CreateAttributeSchemaMutation(
					ATTRIBUTE_NAME, null, null,
					null,
					Scope.NO_SCOPE,
					new ScopedAttributeFilterAccelerators[]{
						new ScopedAttributeFilterAccelerators(
							Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH
						)
					},
					null,
					Scope.NO_SCOPE, false, false, false,
					String.class, null, 0,
					ConflictResolutionOverride.INHERITED
				)
			);
		}

		@Test
		@DisplayName("Should refuse creating a reference attribute that declares the substring capability")
		void shouldRefuseCreatingReferenceAttributeWithSubstringCapability() {
			// only at mutate time does the mutation learn it is targeting a reference - the same mutation class serves
			// entity attributes too, where the capability is perfectly legal
			final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
				ATTRIBUTE_NAME, null, null,
				null,
				Scope.DEFAULT_SCOPES,
				new ScopedAttributeFilterAccelerators[]{
					new ScopedAttributeFilterAccelerators(Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH)
				},
				null,
				Scope.NO_SCOPE, false, false, false,
				String.class, null, 0,
				ConflictResolutionOverride.INHERITED
			);
			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(entitySchema.getName()).thenReturn("product");
			final InvalidSchemaMutationException exception = assertThrows(
				InvalidSchemaMutationException.class,
				() -> mutation.mutate(entitySchema, createMockedReferenceSchema())
			);
			assertTrue(exception.getMessage().contains(AttributeFilterAccelerator.SUBSTRING_SEARCH.name()));
			assertTrue(exception.getMessage().contains("referenceName"));
		}

		@Test
		@DisplayName("Should still allow creating a plainly filterable reference attribute")
		void shouldStillAllowCreatingPlainlyFilterableReferenceAttribute() {
			final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
				ATTRIBUTE_NAME, null, null,
				null, Scope.DEFAULT_SCOPES, null, null, Scope.NO_SCOPE, false, false, false,
				String.class, null, 0,
				ConflictResolutionOverride.INHERITED
			);
			final ReferenceSchemaContract mutated = mutation.mutate(
				Mockito.mock(EntitySchemaContract.class), createMockedReferenceSchema()
			);
			assertNotNull(mutated);
			assertTrue(mutated.getAttribute(ATTRIBUTE_NAME).orElseThrow().isFilterable());
		}
	}


	/** Covers normalization carried directly by create statements, including remove/create combination. */
	@Nested
	@DisplayName("Normalization descriptions")
	class Normalization {

		/** The create statement owns its description array and transfers it to the DTO. */
		@Test
		@DisplayName("Create statements carry normalization and include it in equality and diagnostics")
		void shouldCarryNormalizationInCreatedSchema() {
			final AnalysisStep[] steps = {lowercase(), trim()};
			final CreateAttributeSchemaMutation mutation = createWithNormalization(steps);
			steps[0] = asciiFolding();
			mutation.getNormalization()[0] = asciiFolding();
			final EntityAttributeSchemaContract schema = mutation.mutate(
				null, null, EntityAttributeSchemaContract.class
			);
			assertEquals(List.of(lowercase(), trim()), schema.getNormalization());
			assertEquals(createWithNormalization(new AnalysisStep[]{lowercase(), trim()}), mutation);
			assertEquals(
				createWithNormalization(new AnalysisStep[]{lowercase(), trim()}).hashCode(), mutation.hashCode()
			);
			assertNotEquals(createWithNormalization(null), mutation);
			assertTrue(mutation.toString().contains("normalization=[lowercase, trim]"));
			assertTrue(createWithNormalization(null).mutate(null, null, EntityAttributeSchemaContract.class)
				.getNormalization().isEmpty());
		}

		/** Schema difference generation must include both setting and withdrawing the axis. */
		@Test
		@DisplayName("Remove/create combination emits the normalization difference")
		void shouldEmitNormalizationDifferenceWhenCombinedWithRemoval() {
			for (final boolean remove : new boolean[]{false, true}) {
				final CreateAttributeSchemaMutation mutation = createWithNormalization(
					remove ? null : new AnalysisStep[]{lowercase()}
				);
				final EntityAttributeSchemaContract original = createStringEntityAttributeSchema();
				final EntityAttributeSchemaContract existing = remove ?
					new SetAttributeSchemaNormalizedMutation(ATTRIBUTE_NAME, lowercase())
						.mutate(null, original, EntityAttributeSchemaContract.class) : original;
				final EntitySchemaContract owner = Mockito.mock(EntitySchemaContract.class);
				Mockito.when(owner.getAttribute(ATTRIBUTE_NAME)).thenReturn(of(existing));
				final MutationCombinationResult<LocalEntitySchemaMutation> combined =
					mutation.combineWith(
						Mockito.mock(CatalogSchemaContract.class), owner,
						new RemoveAttributeSchemaMutation(ATTRIBUTE_NAME)
					);
				assertNotNull(combined);
				assertTrue(Arrays.stream(combined.current()).anyMatch(change ->
					change instanceof SetAttributeSchemaNormalizedMutation normalized &&
						Arrays.equals(
							remove ? new AnalysisStep[0] : new AnalysisStep[]{lowercase()},
							normalized.getNormalization()
						)
				));
			}
		}

		/** Direct create statements leave cross-field type checks to assembled-schema validation. */
		@Test
		@DisplayName("Created attributes validate normalization against their final type")
		void shouldValidateNormalizationOnCreatedAttributeType() {
			final CreateAttributeSchemaMutation mutation = new CreateAttributeSchemaMutation(
				ATTRIBUTE_NAME, null, null, null, null, null, null, null,
				false, false, false, Integer.class, null, 0, ConflictResolutionOverride.INHERITED,
				new AnalysisStep[]{lowercase()},
				null, null, null
			);
			assertTrue(mutation.mutate(null, null, EntityAttributeSchemaContract.class)
				.validate().anyMatch(error -> error.contains("normalization")));
		}

		/**
		 * Builds a complete create statement with no unrelated schema settings.
		 *
		 * @param steps declared normalization chain, `null` when the statement carries none
		 * @return create statement for a `String` attribute carrying the given chain
		 */
		@Nonnull
		private CreateAttributeSchemaMutation createWithNormalization(@Nullable AnalysisStep[] steps) {
			return new CreateAttributeSchemaMutation(
				ATTRIBUTE_NAME, null, null, null, null, null, null, null,
				false, false, false, String.class, null, 0, ConflictResolutionOverride.INHERITED, steps, null, null,
				null
			);
		}
	}

	/**
	 * Create null means default; remove/create emits searchability only for an actual weight difference.
	 * @param weight decimal ranking contribution, or null to leave the weight unspecified
	 */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"0", "-0", "2.5", "3.5"})
	@DisplayName("should default create weights and include only real weight differences")
	@Tag(FULLTEXT)
	void shouldDefaultSearchWeightAndDetectWeightDifferences(@Nullable BigDecimal weight) {
		final CatalogSchema catalog = CatalogSchema._internalBuild(
			"test", Map.of(), null, Set.of(),
			EmptyEntitySchemaAccessor.INSTANCE
		);
		final EntitySchemaContract owner = new InternalEntitySchemaBuilder(catalog,
			EntitySchema._internalBuild("product"))
			.withAttribute(ATTRIBUTE_NAME, String.class,
				a -> a.localized().searchable().searchWeight(valueOf(3.5))).toInstance();
		final CreateAttributeSchemaMutation create = new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, null, null, null, null, null, Scope.DEFAULT_SCOPES, null, true, false, false,
			String.class, null, 0, ConflictResolutionOverride.INHERITED, null, null, null, weight
		);
		final BigDecimal expected = weight == null ? valueOf(1) : weight.stripTrailingZeros();
		final BigDecimal created = create.mutate(catalog, null, EntityAttributeSchemaContract.class).getSearchWeight();
		assertEquals(expected, created);
		if (weight != null) {
			assertEquals(expected, create.getSearchWeight());
		}
		final MutationCombinationResult<LocalEntitySchemaMutation> combined = create.combineWith(
			catalog, owner, new RemoveAttributeSchemaMutation(ATTRIBUTE_NAME)
		);
		assertNotNull(combined);
		if (expected.compareTo(valueOf(3.5)) == 0) {
			assertNull(combined.current());
		} else {
			assertEquals(1, combined.current().length);
			assertTrue(combined.current()[0] instanceof SetAttributeSchemaSearchableMutation);
			assertEquals(expected,
				((SetAttributeSchemaSearchableMutation) combined.current()[0]).getSearchWeight());
		}
	}

}
