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

package io.evitadb.api.requestResponse.schema.mutation.associatedData;

import java.math.BigDecimal;
import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.requestResponse.schema.builder.InternalEntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.api.requestResponse.mutation.conflict.CollectionConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictGenerationContext;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.schema.AssociatedDataSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.builder.InternalSchemaBuilderHelper.MutationCombinationResult;
import io.evitadb.api.requestResponse.schema.dto.AssociatedDataSchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.Predecessor;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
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
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Tag;

import static java.math.BigDecimal.valueOf;
import static java.util.Optional.of;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.SCHEMA;

/**
 * This test verifies {@link CreateAssociatedDataSchemaMutation} class.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
@DisplayName("CreateAssociatedDataSchemaMutation")
@Tag(CONTRACT)
@Tag(SCHEMA)
class CreateAssociatedDataSchemaMutationTest {
	static final String ASSOCIATED_DATA_NAME = "name";

	@Nonnull
	static AssociatedDataSchemaContract createExistingAssociatedDataSchema() {
		return AssociatedDataSchema._internalBuild(
			ASSOCIATED_DATA_NAME,
			"oldDescription",
			"oldDeprecationNotice",
			Integer.class,
			false,
			false,
			null,
			null,
			ConflictResolutionOverride.INHERITED,
			FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
			AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	@SuppressWarnings("ResultOfObjectAllocationIgnored")
	@Nested
	@DisplayName("Create associated data schema")
	class Creation {

		@Test
		@DisplayName("should create associated data with all properties")
		void shouldCreateAssociatedData() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", "deprecationNotice", String.class, true, true
			);
			final AssociatedDataSchemaContract associatedSchema = mutation.mutate(null);
			assertNotNull(associatedSchema);
			assertEquals(ASSOCIATED_DATA_NAME, associatedSchema.getName());
			assertEquals("description", associatedSchema.getDescription());
			assertEquals("deprecationNotice", associatedSchema.getDeprecationNotice());
			assertSame(String.class, associatedSchema.getType());
			assertTrue(associatedSchema.isLocalized());
			assertTrue(associatedSchema.isNullable());
		}

		@Test
		@DisplayName("should throw exception when unsupported type is provided")
		void shouldThrowExceptionWhenInvalidTypeIsProvided() {
			assertThrows(
				InvalidSchemaMutationException.class,
				() -> new CreateAssociatedDataSchemaMutation(
					ASSOCIATED_DATA_NAME, "description", "deprecationNotice", Serializable.class, true, true
				)
			);
		}

		@Test
		@DisplayName("should reject Predecessor type")
		void shouldRejectPredecessorType() {
			assertThrows(
				InvalidSchemaMutationException.class,
				() -> new CreateAssociatedDataSchemaMutation(
					ASSOCIATED_DATA_NAME, "description", null, Predecessor.class, false, false
				)
			);
		}

		@Test
		@DisplayName("should reject ReferencedEntityPredecessor type")
		void shouldRejectReferencedEntityPredecessorType() {
			assertThrows(
				InvalidSchemaMutationException.class,
				() -> new CreateAssociatedDataSchemaMutation(
					ASSOCIATED_DATA_NAME, "description", null, ReferencedEntityPredecessor.class, false, false
				)
			);
		}

		@Test
		@DisplayName("should accept ComplexDataObject type")
		void shouldAcceptComplexDataObjectType() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", null, ComplexDataObject.class, false, false
			);
			final AssociatedDataSchemaContract schema = mutation.mutate(null);
			assertSame(ComplexDataObject.class, schema.getType());
		}

		@Test
		@DisplayName("should create searchable associated data with its text expression")
		@Tag(FULLTEXT)
		void shouldCreateSearchableAssociatedDataWithTextExpression() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, null, null, ComplexDataObject.class, true, false,
				new Scope[]{Scope.LIVE, Scope.ARCHIVED}, ExpressionFactory.parse("$value.title"),
				ConflictResolutionOverride.INHERITED,
				null, null, null
			);
			assertTrue(mutation.isSearchable());
			final AssociatedDataSchemaContract schema = mutation.mutate(null);
			assertEquals(EnumSet.of(Scope.LIVE, Scope.ARCHIVED), schema.getSearchableInScopes());
			assertEquals(ExpressionFactory.parse("$value.title"), schema.getTextExpression());
			assertTrue(mutation.toString().contains("textExpression=$value.title"));
		}

		@Test
		@DisplayName("should create not searchable associated data by default")
		@Tag(FULLTEXT)
		void shouldCreateNotSearchableAssociatedDataByDefault() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, null, null, String.class, true, false
			);
			assertFalse(mutation.isSearchable());
			assertEquals(0, mutation.getSearchableInScopes().length);
			assertNull(mutation.getTextExpression());
			assertTrue(mutation.mutate(null).getSearchableInScopes().isEmpty());
		}

		@Test
		@DisplayName("should accept array types")
		void shouldAcceptArrayTypes() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", null, String[].class, false, false
			);
			final AssociatedDataSchemaContract schema = mutation.mutate(null);
			assertSame(String[].class, schema.getType());
		}
	}

	@Nested
	@DisplayName("Combine with other mutations")
	class CombineWith {

		@Test
		@DisplayName("should be replaced with individual mutations when combined with remove mutation")
		void shouldBeReplacedWithIndividualMutationsWhenAssociatedDataWasRemovedAndCreatedWithDifferentSettings() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", "deprecationNotice", String.class, true, true
			);
			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(entitySchema.getAssociatedData(ASSOCIATED_DATA_NAME))
				.thenReturn(of(createExistingAssociatedDataSchema()));
			final RemoveAssociatedDataSchemaMutation removeMutation = new RemoveAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME);
			final MutationCombinationResult<LocalEntitySchemaMutation> result = mutation.combineWith(
				Mockito.mock(CatalogSchemaContract.class), entitySchema, removeMutation
			);
			assertNotNull(result);
			assertFalse(result.discarded());
			assertEquals(5, result.current().length);
			assertTrue(Arrays.stream(result.current())
				           .anyMatch(ModifyAssociatedDataSchemaDescriptionMutation.class::isInstance));
			assertTrue(Arrays.stream(result.current())
				           .anyMatch(ModifyAssociatedDataSchemaDeprecationNoticeMutation.class::isInstance));
			assertTrue(
				Arrays.stream(result.current()).anyMatch(ModifyAssociatedDataSchemaTypeMutation.class::isInstance));
			assertTrue(
				Arrays.stream(result.current()).anyMatch(SetAssociatedDataSchemaLocalizedMutation.class::isInstance));
			assertTrue(
				Arrays.stream(result.current()).anyMatch(SetAssociatedDataSchemaNullableMutation.class::isInstance));
		}

		@Test
		@DisplayName("should reset searchability when searchable associated data is removed and created again")
		@Tag(FULLTEXT)
		void shouldResetSearchabilityWhenRecreated() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "oldDescription", "oldDeprecationNotice", Integer.class, false, false
			);
			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(entitySchema.getAssociatedData(ASSOCIATED_DATA_NAME))
				.thenReturn(
					of(
						AssociatedDataSchema._internalBuild(
							ASSOCIATED_DATA_NAME, "oldDescription", "oldDeprecationNotice", Integer.class, false, false,
							new Scope[]{Scope.LIVE}, null, ConflictResolutionOverride.INHERITED,
								FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
								AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
						)
					)
				);
			final MutationCombinationResult<LocalEntitySchemaMutation> result = mutation.combineWith(
				Mockito.mock(CatalogSchemaContract.class), entitySchema,
				new RemoveAssociatedDataSchemaMutation(ASSOCIATED_DATA_NAME)
			);
			assertNotNull(result);
			assertEquals(1, result.current().length);
			final SetAssociatedDataSchemaSearchableMutation reset =
				assertInstanceOf(SetAssociatedDataSchemaSearchableMutation.class, result.current()[0]);
			assertFalse(reset.isSearchable());
			assertNull(reset.getTextExpression());
		}

		@Test
		@DisplayName("should leave mutation intact when removal targets different associated data")
		void shouldLeaveMutationIntactWhenRemovalMutationTargetsDifferentAssociateData() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", "deprecationNotice", String.class, true, true
			);
			final RemoveAssociatedDataSchemaMutation removeMutation = new RemoveAssociatedDataSchemaMutation(
				"differentName");
			assertNull(mutation.combineWith(null, null, removeMutation));
		}
	}

	@Nested
	@DisplayName("Mutate entity schema")
	class MutateEntitySchema {

		@Test
		@DisplayName("should create associated data in entity schema")
		void shouldCreateAssociatedDataInEntity() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", "deprecationNotice", String.class, true, true
			);
			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(entitySchema.version()).thenReturn(1);
			final EntitySchemaContract newEntitySchema = mutation.mutate(
				Mockito.mock(CatalogSchemaContract.class), entitySchema
			);
			assertNotNull(newEntitySchema);
			assertEquals(2, newEntitySchema.version());
			final AssociatedDataSchemaContract associatedSchema = newEntitySchema
				.getAssociatedData(ASSOCIATED_DATA_NAME).orElseThrow();
			assertNotNull(associatedSchema);
			assertEquals(ASSOCIATED_DATA_NAME, associatedSchema.getName());
			assertEquals("description", associatedSchema.getDescription());
			assertEquals("deprecationNotice", associatedSchema.getDeprecationNotice());
			assertSame(String.class, associatedSchema.getType());
			assertTrue(associatedSchema.isLocalized());
			assertTrue(associatedSchema.isNullable());
		}

		@Test
		@DisplayName("should throw exception when associated data already exists with different definition")
		void shouldThrowExceptionWhenMutatingEntitySchemaWithExistingAssociatedData() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", "deprecationNotice", String.class, true, true
			);
			assertThrows(
				InvalidSchemaMutationException.class,
				() -> {
					final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
					Mockito.when(entitySchema.getAssociatedData(ASSOCIATED_DATA_NAME))
						.thenReturn(of(createExistingAssociatedDataSchema()));
					mutation.mutate(Mockito.mock(CatalogSchemaContract.class), entitySchema);
				}
			);
		}
	}

	@Nested
	@DisplayName("Contract methods")
	class ContractMethods {

		@Test
		@DisplayName("should return UPSERT operation")
		void shouldReturnCorrectOperation() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", null, String.class, false, false
			);
			assertEquals(Operation.UPSERT, mutation.operation());
		}

		@Test
		@DisplayName("should return associated data name as container name")
		void shouldReturnAssociatedDataNameAsContainerName() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", null, String.class, false, false
			);
			assertEquals(ASSOCIATED_DATA_NAME, mutation.containerName());
		}

		@Test
		@DisplayName("should return associated data name via getName")
		void shouldReturnAssociatedDataNameViaGetName() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", null, String.class, false, false
			);
			assertEquals(ASSOCIATED_DATA_NAME, mutation.getName());
		}

		@Test
		@DisplayName("should return collection conflict key with entity type")
		void shouldReturnCollectionConflictKeyWithEntityType() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", null, String.class, false, false
			);
			final List<ConflictKey> keys = new ConflictGenerationContext(new ConflictResolution(ConflictPolicy.NONE)).withEntityType(
				"product", null,
				ctx -> mutation.collectConflictKeys(ctx).toList()
			);
			assertEquals(1, keys.size());
			assertInstanceOf(CollectionConflictKey.class, keys.getFirst());
			assertEquals("product", ((CollectionConflictKey) keys.getFirst()).entityType());
		}

		@Test
		@DisplayName("should produce readable toString output")
		void shouldProduceReadableToStringOutput() {
			final CreateAssociatedDataSchemaMutation mutation = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", "deprecationNotice", String.class, true, true
			);
			final String result = mutation.toString();
			assertTrue(result.contains(ASSOCIATED_DATA_NAME));
			assertTrue(result.contains("description"));
			assertTrue(result.contains("deprecationNotice"));
			assertTrue(result.contains("localized=true"));
			assertTrue(result.contains("nullable=true"));
		}

		@Test
		@DisplayName("should be equal to mutation with same parameters")
		void shouldBeEqualToMutationWithSameParameters() {
			final CreateAssociatedDataSchemaMutation mutation1 = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", "deprecationNotice", String.class, true, true
			);
			final CreateAssociatedDataSchemaMutation mutation2 = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", "deprecationNotice", String.class, true, true
			);
			assertEquals(mutation1, mutation2);
			assertEquals(mutation1.hashCode(), mutation2.hashCode());
		}

		@Test
		@DisplayName("should not be equal to mutation with different parameters")
		void shouldNotBeEqualToMutationWithDifferentParameters() {
			final CreateAssociatedDataSchemaMutation mutation1 = new CreateAssociatedDataSchemaMutation(
				ASSOCIATED_DATA_NAME, "description", null, String.class, true, true
			);
			final CreateAssociatedDataSchemaMutation mutation2 = new CreateAssociatedDataSchemaMutation(
				"differentName", "description", null, String.class, true, true
			);
			assertNotEquals(mutation1, mutation2);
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
			.withAssociatedData(ASSOCIATED_DATA_NAME, String.class,
				a -> a.localized().searchable().searchWeight(valueOf(3.5))).toInstance();
		final CreateAssociatedDataSchemaMutation create = new CreateAssociatedDataSchemaMutation(
			ASSOCIATED_DATA_NAME, null, null, String.class, true, false, Scope.DEFAULT_SCOPES, null,
			ConflictResolutionOverride.INHERITED, null, null, weight
		);
		final BigDecimal expected = weight == null ? valueOf(1) : weight.stripTrailingZeros();
		final BigDecimal created = create.mutate(null).getSearchWeight();
		assertEquals(expected, created);
		if (weight != null) {
			assertEquals(expected, create.getSearchWeight());
		}
		final MutationCombinationResult<LocalEntitySchemaMutation> combined = create.combineWith(catalog, owner,
			new RemoveAssociatedDataSchemaMutation(ASSOCIATED_DATA_NAME));
		assertNotNull(combined);
		if (expected.compareTo(valueOf(3.5)) == 0) {
			assertNull(combined.current());
		} else {
			assertEquals(1, combined.current().length);
			assertTrue(combined.current()[0] instanceof SetAssociatedDataSchemaSearchableMutation);
			assertEquals(expected,
				((SetAssociatedDataSchemaSearchableMutation) combined.current()[0]).getSearchWeight());
		}
	}

	/** A create statement includes its explicit weight in equality, hashing and diagnostic output. */
	@Test
	@DisplayName("should include an explicit weight in equality, hash code and toString")
	@Tag(FULLTEXT)
	void shouldIncludeSearchWeightInValueSemantics() {
		final CreateAssociatedDataSchemaMutation zero = new CreateAssociatedDataSchemaMutation(
			ASSOCIATED_DATA_NAME, null, null, String.class, false, false, null, null,
			ConflictResolutionOverride.INHERITED, null, null, valueOf(0)
		);
		final CreateAssociatedDataSchemaMutation weighted = new CreateAssociatedDataSchemaMutation(
			ASSOCIATED_DATA_NAME, null, null, String.class, false, false, null, null,
			ConflictResolutionOverride.INHERITED, null, null, valueOf(2.5)
		);
		assertNotEquals(zero, weighted);
		assertNotEquals(zero.hashCode(), weighted.hashCode());
		assertTrue(weighted.toString().contains("searchWeight=2.5"));
	}
}
