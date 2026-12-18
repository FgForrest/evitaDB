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

package io.evitadb.store.wal;

import io.evitadb.api.requestResponse.schema.mutation.associatedData.SetAssociatedDataSchemaSearchableMutation;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityRemoveMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.associatedData.RemoveAssociatedDataMutation;
import io.evitadb.api.requestResponse.data.mutation.associatedData.UpsertAssociatedDataMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.ApplyDeltaAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.parent.RemoveParentMutation;
import io.evitadb.api.requestResponse.data.mutation.parent.SetParentMutation;
import io.evitadb.api.requestResponse.data.mutation.price.RemovePriceMutation;
import io.evitadb.api.requestResponse.data.mutation.price.SetPriceInnerRecordHandlingMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.CreateAssociatedDataSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.ModifyAssociatedDataSchemaDeprecationNoticeMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.ModifyAssociatedDataSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.ModifyAssociatedDataSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.ModifyAssociatedDataSchemaTypeMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.RemoveAssociatedDataSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.SetAssociatedDataSchemaLocalizedMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.SetAssociatedDataSchemaNullableMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.*;
import io.evitadb.api.requestResponse.schema.mutation.catalog.AllowEvolutionModeInCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.DisallowEvolutionModeInCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.RemoveEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.CreateCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.DuplicateCatalogMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.MakeCatalogAliveMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.MarkCatalogMissingMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.ModifyCatalogSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.RemoveCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.SetCatalogMutabilityMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.SetCatalogStateMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.UpgradeCatalogFormatMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.AllowCurrencyInEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.AllowEvolutionModeInEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.AllowLocaleInEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.DisallowCurrencyInEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.DisallowEvolutionModeInEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.DisallowLocaleInEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDeprecationNoticeMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.SetEntitySchemaWithGeneratedPrimaryKeyMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaDeprecationNoticeMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedBucketedPartially;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedFacetedPartially;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedHistogramIndexDefinition;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexType;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaBucketedMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaFacetedMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaIndexedMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.*;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.store.wal.schema.MutationSerializationFunctions;
import io.evitadb.store.wal.schema.reference.SetReferenceSchemaIndexedMutationSerializer_2026_1;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.ByteArrayOutputStream;
import java.io.ObjectStreamClass;
import java.io.Serializable;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import java.util.function.Consumer;

import static java.math.BigDecimal.valueOf;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * This test verifies serialization and deserialization of all mutation serializers configured in WalKryoConfigurer.
 * It ensures that all mutation objects can be properly serialized and deserialized without data loss.
 *
 * @author Generated Test (generated), FG Forrest a.s. (c) 2024
 */
@DisplayName("WAL mutation serialization test")
@Tag(STORAGE)
@Tag(WAL)
public class WalMutationSerializationTest {
	private final Kryo kryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);

	@Test
	@DisplayName("Should serialize and deserialize associated data schema mutations")
	void shouldSerializeAssociatedDataSchemaMutations() {
		assertSerializationRound(new CreateAssociatedDataSchemaMutation("testAssociatedData", "Test description", "Test deprecation", String.class, true, false));
		assertSerializationRound(new ModifyAssociatedDataSchemaDeprecationNoticeMutation("testAssociatedData", "New deprecation notice"));
		assertSerializationRound(new ModifyAssociatedDataSchemaDescriptionMutation("testAssociatedData", "New description"));
		assertSerializationRound(new ModifyAssociatedDataSchemaNameMutation("testAssociatedData", "newAssociatedDataName"));
		assertSerializationRound(new ModifyAssociatedDataSchemaTypeMutation("testAssociatedData", String.class));
		assertSerializationRound(new RemoveAssociatedDataSchemaMutation("testAssociatedData"));
		assertSerializationRound(new SetAssociatedDataSchemaLocalizedMutation("testAssociatedData", true));
		assertSerializationRound(new SetAssociatedDataSchemaNullableMutation("testAssociatedData", true));
	}

	@Test
	@DisplayName("Should serialize and deserialize attribute schema mutations")
	void shouldSerializeAttributeSchemaMutations() {
		assertSerializationRound(new CreateAttributeSchemaMutation("testAttribute", "Test description", "Test deprecation", AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION, true, true, true, true, true, String.class, "defaultValue", 2));
		assertSerializationRound(new ModifyAttributeSchemaDefaultValueMutation("testAttribute", "newDefaultValue"));
		assertSerializationRound(new ModifyAttributeSchemaDeprecationNoticeMutation("testAttribute", "New deprecation"));
		assertSerializationRound(new ModifyAttributeSchemaDescriptionMutation("testAttribute", "New description"));
		assertSerializationRound(new ModifyAttributeSchemaNameMutation("testAttribute", "newAttributeName"));
		assertSerializationRound(new RemoveAttributeSchemaMutation("testAttribute"));
		assertSerializationRound(new SetAttributeSchemaFilterableMutation("testAttribute", true));
		assertSerializationRound(new SetAttributeSchemaGloballyUniqueMutation("testAttribute", GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG));
		assertSerializationRound(new SetAttributeSchemaLocalizedMutation("testAttribute", true));
		assertSerializationRound(new SetAttributeSchemaNullableMutation("testAttribute", true));
		assertSerializationRound(new SetAttributeSchemaRepresentativeMutation("testAttribute", true));
		assertSerializationRound(new SetAttributeSchemaUniqueMutation("testAttribute", AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION));
	}

	/**
	 * Verifies that attribute type changes preserve both the declared class and decimal precision.
	 */
	@ParameterizedTest
	@ValueSource(classes = {Integer.class, Long.class, Boolean.class, int.class, long.class, boolean.class,
		String.class, BigDecimal.class, Integer[].class})
	@DisplayName("Should preserve the attribute type and non-zero indexed decimal places")
	void shouldSerializeAttributeSchemaTypeMutation(@Nonnull Class<? extends Serializable> attributeType) {
		final ModifyAttributeSchemaTypeMutation mutation = new ModifyAttributeSchemaTypeMutation(
			"testAttribute", attributeType, 2
		);
		final ModifyAttributeSchemaTypeMutation deserialized = deserialize(mutation);
		assertSame(attributeType, deserialized.getType());
		assertEquals(2, deserialized.getIndexedDecimalPlaces());
		assertEquals(mutation, deserialized);
	}

	/**
	 * Verifies that the class flag does not shift a following mutation in the same entity schema record.
	 */
	@ParameterizedTest
	@ValueSource(classes = {Integer.class, Long.class, Boolean.class, int.class, long.class, boolean.class,
		String.class, BigDecimal.class, Integer[].class})
	@DisplayName("Should preserve the mutation following an attribute type change")
	void shouldSerializeMutationFollowingAttributeSchemaTypeMutation(
		@Nonnull Class<? extends Serializable> attributeType
	) {
		final ModifyAttributeSchemaTypeMutation typeMutation = new ModifyAttributeSchemaTypeMutation(
			"testAttribute", attributeType, 2
		);
		final ModifyEntitySchemaDescriptionMutation followingMutation = new ModifyEntitySchemaDescriptionMutation(
			"Description after the attribute type change"
		);
		final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
			"testEntity", typeMutation, followingMutation
		);
		final ModifyEntitySchemaMutation deserialized = deserialize(mutation);
		assertEquals(mutation.getName(), deserialized.getName());
		assertArrayEquals(mutation.getSchemaMutations(), deserialized.getSchemaMutations());
	}

	@Test
	@DisplayName("Should serialize and deserialize catalog schema mutations")
	void shouldSerializeCatalogSchemaMutations() {
		assertSerializationRound(new AllowEvolutionModeInCatalogSchemaMutation(CatalogEvolutionMode.ADDING_ENTITY_TYPES));
		assertSerializationRound(new CreateCatalogSchemaMutation("testCatalog"));
		assertSerializationRound(new CreateEntitySchemaMutation("testEntity"));
		assertSerializationRound(new DisallowEvolutionModeInCatalogSchemaMutation(CatalogEvolutionMode.ADDING_ENTITY_TYPES));
		assertSerializationRound(new ModifyCatalogSchemaDescriptionMutation("New catalog description"));
		assertSerializationRound(new ModifyCatalogSchemaNameMutation("testCatalog", "newCatalogName", true));
		assertSerializationRound(new RemoveCatalogSchemaMutation("testCatalog"));
		assertSerializationRound(new RemoveEntitySchemaMutation("testEntity"));
	}

	@Test
	@DisplayName("Should serialize and deserialize entity schema mutations")
	void shouldSerializeEntitySchemaMutations() {
		assertSerializationRound(new AllowCurrencyInEntitySchemaMutation(Currency.getInstance("USD")));
		assertSerializationRound(new AllowEvolutionModeInEntitySchemaMutation(EvolutionMode.ADDING_ATTRIBUTES));
		assertSerializationRound(new AllowLocaleInEntitySchemaMutation(Locale.ENGLISH));
		assertSerializationRound(new DisallowCurrencyInEntitySchemaMutation(Currency.getInstance("EUR")));
		assertSerializationRound(new DisallowEvolutionModeInEntitySchemaMutation(EvolutionMode.ADDING_ATTRIBUTES));
		assertSerializationRound(new DisallowLocaleInEntitySchemaMutation(Locale.FRENCH));
		assertSerializationRound(new ModifyEntitySchemaDeprecationNoticeMutation("Entity deprecation notice"));
		assertSerializationRound(new ModifyEntitySchemaDescriptionMutation("Entity description"));
		assertSerializationRound(new SetEntitySchemaWithGeneratedPrimaryKeyMutation(true));
	}

	@Test
	@DisplayName("Should serialize and deserialize data mutations")
	void shouldSerializeDataMutations() {
		assertSerializationRound(new RemoveAssociatedDataMutation("associatedData", Locale.ENGLISH));
		assertSerializationRound(new UpsertAssociatedDataMutation("associatedData", "value"));
		assertSerializationRound(new ApplyDeltaAttributeMutation<>("attribute", BigDecimal.TEN));
		assertSerializationRound(new RemoveAttributeMutation("attribute", Locale.ENGLISH));
		assertSerializationRound(new UpsertAttributeMutation("attribute", "value"));
		assertSerializationRound(new RemoveParentMutation());
		assertSerializationRound(new SetParentMutation(123));
		assertSerializationRound(new RemovePriceMutation(1, "priceList", Currency.getInstance("USD")));
		assertSerializationRound(new SetPriceInnerRecordHandlingMutation(PriceInnerRecordHandling.LOWEST_PRICE));
		assertSerializationRound(new EntityRemoveMutation("testEntity", 1));
		assertSerializationRound(new EntityUpsertMutation("testEntity", 1, EntityExistence.MAY_EXIST));
		assertSerializationRound(new SetEntityScopeMutation(Scope.LIVE));
	}

	@Test
	@DisplayName("Should serialize and deserialize transaction mutations")
	void shouldSerializeTransactionMutations() {
		assertSerializationRound(new TransactionMutation(UUID.randomUUID(), 1L, 1, 4_096L, OffsetDateTime.now()));
	}

	@Test
	@DisplayName("Should serialize and deserialize catalog engine mutations")
	void shouldSerializeCatalogEngineMutations() {
		assertSerializationRound(new MakeCatalogAliveMutation("testCatalog"));
		assertSerializationRound(new SetCatalogStateMutation("testCatalog", true));
		assertSerializationRound(new SetCatalogMutabilityMutation("testCatalog", true));
		assertSerializationRound(new DuplicateCatalogMutation("sourceCatalog", "targetCatalog"));
		assertSerializationRound(new MarkCatalogMissingMutation("missingCatalog"));
		assertSerializationRound(new UpgradeCatalogFormatMutation("testCatalog", 4, 5));
	}

	@Test
	@DisplayName("Should serialize and deserialize reference schema mutations")
	void shouldSerializeAndDeserializeReferenceSchemaMutations() {
		// CreateReferenceSchemaMutation with all bucketed fields populated
		final Expression bucketedValueExpr = ExpressionFactory.parse("$price * $quantity");
		assertSerializationRound(
			new CreateReferenceSchemaMutation(
				"testReference",
				"Test reference description",
				"Deprecated",
				Cardinality.ZERO_OR_MORE,
				"Product",
				true,
				"ProductGroup",
				true,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				new ScopedReferenceIndexedComponents[]{
					new ScopedReferenceIndexedComponents(
						Scope.LIVE, ReferenceIndexedComponents.DEFAULT_INDEXED_COMPONENTS
					)
				},
				new Scope[]{Scope.LIVE},
				new ScopedFacetedPartially[]{
					new ScopedFacetedPartially(Scope.LIVE, ExpressionFactory.parse("1 > 0"))
				},
				new ScopedHistogramIndexDefinition[]{
					new ScopedHistogramIndexDefinition(Scope.LIVE, "priceHistogram", bucketedValueExpr, null)
				},
				new ScopedBucketedPartially[]{
					new ScopedBucketedPartially(Scope.LIVE, ExpressionFactory.parse("$active == 1"))
				}
			)
		);

		// CreateReflectedReferenceSchemaMutation with both bucketed fields populated
		assertSerializationRound(
			new CreateReflectedReferenceSchemaMutation(
				"reflectedRef",
				"Reflected reference description",
				null,
				Cardinality.ONE_OR_MORE,
				"Category",
				"productReference",
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING)
				},
				new ScopedReferenceIndexedComponents[]{
					new ScopedReferenceIndexedComponents(
						Scope.LIVE, ReferenceIndexedComponents.DEFAULT_INDEXED_COMPONENTS
					)
				},
				new Scope[]{Scope.LIVE, Scope.ARCHIVED},
				new ScopedFacetedPartially[]{
					new ScopedFacetedPartially(Scope.LIVE, ExpressionFactory.parse("$visible == 1"))
				},
				new ScopedHistogramIndexDefinition[]{
					new ScopedHistogramIndexDefinition(
						Scope.LIVE, "categoryHistogram", ExpressionFactory.parse("$score"),
						null
					),
					new ScopedHistogramIndexDefinition(Scope.ARCHIVED, "archivedHistogram", null, null)
				},
				new ScopedBucketedPartially[]{
					new ScopedBucketedPartially(Scope.LIVE, ExpressionFactory.parse("$status > 0"))
				},
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				new String[]{"name", "code"}
			)
		);

		// CreateReflectedReferenceSchemaMutation with null bucketed fields (inherited from source)
		assertSerializationRound(
			new CreateReflectedReferenceSchemaMutation(
				"inheritedRef",
				"Inherited reference",
				null,
				null,
				"Brand",
				"categoryRef",
				null,
				null,
				null,
				null,
				null,
				null,
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				new String[]{"internalCode"}
			)
		);

		// SetReferenceSchemaFacetedMutation
		assertSerializationRound(
			new SetReferenceSchemaFacetedMutation(
				"testReference",
				new Scope[]{Scope.LIVE},
				new ScopedFacetedPartially[]{
					new ScopedFacetedPartially(Scope.LIVE, ExpressionFactory.parse("$visible == 1"))
				}
			)
		);

		// SetReferenceSchemaBucketedMutation with basic data
		assertSerializationRound(
			new SetReferenceSchemaBucketedMutation(
				"testReference",
				new ScopedHistogramIndexDefinition[]{
					new ScopedHistogramIndexDefinition(
						Scope.LIVE, "histogramIndex", ExpressionFactory.parse("$price"),
						null
					)
				},
				new ScopedBucketedPartially[]{
					new ScopedBucketedPartially(Scope.LIVE, ExpressionFactory.parse("$active == 1"))
				}
			)
		);
	}

	@Test
	@DisplayName(
		"Should round-trip assignedWhen on ScopedHistogramIndexDefinition for both Set and Create mutations"
	)
	@Tag(HISTOGRAM)
	void shouldRoundTripAssignedWhenOnScopedHistogramIndexDefinition() {
		// Exercises the input.readBoolean() codec branch for the fourth-positional
		// `assignedWhen` of ScopedHistogramIndexDefinition: one LIVE entry with a
		// non-null partition selector and one ARCHIVED entry with null force the deserializer
		// down both arms of the boolean prefix.
		final Expression liveValueExpr = ExpressionFactory.parse("$price * $quantity");
		final Expression liveAssignedWhen = ExpressionFactory.parse("$active == 1");

		final SetReferenceSchemaBucketedMutation setMutation = new SetReferenceSchemaBucketedMutation(
			"perHistogramFilterRef",
			new ScopedHistogramIndexDefinition[]{
				new ScopedHistogramIndexDefinition(
					Scope.LIVE, "liveHistogram", liveValueExpr, liveAssignedWhen
				),
				new ScopedHistogramIndexDefinition(
					Scope.ARCHIVED, "archivedHistogram", null, null
				)
			},
			null
		);
		final SetReferenceSchemaBucketedMutation deserializedSet = deserialize(setMutation);
		assertEquals(setMutation, deserializedSet);
		final ScopedHistogramIndexDefinition[] roundTrippedSet = deserializedSet.getBucketedInScopes();
		assertEquals(2, roundTrippedSet.length, "Both scoped entries must survive round-trip");
		final ScopedHistogramIndexDefinition liveSet = findByScope(roundTrippedSet, Scope.LIVE);
		final ScopedHistogramIndexDefinition archivedSet = findByScope(roundTrippedSet, Scope.ARCHIVED);
		assertEquals(
			liveAssignedWhen.toExpressionString(),
			liveSet.assignedWhen().toExpressionString(),
			"LIVE per-histogram assignedWhen must survive round-trip unchanged"
		);
		assertNull(
			archivedSet.assignedWhen(),
			"ARCHIVED per-histogram assignedWhen was null — must remain null"
		);

		// CreateReferenceSchemaMutation carries the same ScopedHistogramIndexDefinition codec —
		// re-run the assertion through that mutation to pin the parallel WAL surface.
		final Expression createAssignedWhen = ExpressionFactory.parse("$status > 0");
		final CreateReferenceSchemaMutation createMutation = new CreateReferenceSchemaMutation(
			"perHistogramFilterCreate",
			"Create-form per-histogram assignedWhen probe",
			null,
			Cardinality.ZERO_OR_MORE,
			"Product",
			true,
			null,
			false,
			new ScopedReferenceIndexType[]{
				new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
			},
			new ScopedReferenceIndexedComponents[]{
				new ScopedReferenceIndexedComponents(
					Scope.LIVE, ReferenceIndexedComponents.DEFAULT_INDEXED_COMPONENTS
				)
			},
			new Scope[]{Scope.LIVE},
			null,
			new ScopedHistogramIndexDefinition[]{
				new ScopedHistogramIndexDefinition(
					Scope.LIVE, "createLiveHistogram",
					ExpressionFactory.parse("$price"),
					createAssignedWhen
				),
				new ScopedHistogramIndexDefinition(
					Scope.ARCHIVED, "createArchivedHistogram", null, null
				)
			},
			null
		);
		final CreateReferenceSchemaMutation deserializedCreate = deserialize(createMutation);
		assertEquals(createMutation, deserializedCreate);
		final ScopedHistogramIndexDefinition[] roundTrippedCreate =
			deserializedCreate.getBucketedInScopes();
		assertEquals(
			2, roundTrippedCreate.length,
			"Create mutation must round-trip both scoped entries"
		);
		final ScopedHistogramIndexDefinition liveCreate =
			findByScope(roundTrippedCreate, Scope.LIVE);
		final ScopedHistogramIndexDefinition archivedCreate =
			findByScope(roundTrippedCreate, Scope.ARCHIVED);
		assertEquals(
			createAssignedWhen.toExpressionString(),
			liveCreate.assignedWhen().toExpressionString(),
			"LIVE per-histogram assignedWhen must survive round-trip on Create mutation"
		);
		assertNull(
			archivedCreate.assignedWhen(),
			"ARCHIVED per-histogram assignedWhen was null — must remain null on Create mutation"
		);
	}

	/**
	 * Locates the single {@link ScopedHistogramIndexDefinition} matching the supplied scope.
	 * Used by the per-histogram assignedWhen round-trip assertion to retrieve the LIVE
	 * and ARCHIVED entries without depending on array ordering.
	 *
	 * @param entries the deserialized definition array
	 * @param scope   the scope to look up
	 * @return the matching entry
	 * @throws AssertionError when no entry carries the requested scope
	 */
	@Nonnull
	private static ScopedHistogramIndexDefinition findByScope(
		@Nonnull ScopedHistogramIndexDefinition[] entries,
		@Nonnull Scope scope
	) {
		for (final ScopedHistogramIndexDefinition entry : entries) {
			if (entry.scope() == scope) {
				return entry;
			}
		}
		throw new AssertionError("No ScopedHistogramIndexDefinition found for scope " + scope);
	}

	@Test
	@DisplayName("Should serialize and deserialize SetReferenceSchemaBucketedMutation with various nullability scenarios")
	void shouldSerializeAndDeserializeSetReferenceSchemaBucketedMutationWithNullability() {
		// multi-scope: LIVE with valueExpression, ARCHIVED with null valueExpression
		final SetReferenceSchemaBucketedMutation multiScopeMutation = new SetReferenceSchemaBucketedMutation(
			"multiScopeRef",
			new ScopedHistogramIndexDefinition[]{
				new ScopedHistogramIndexDefinition(
					Scope.LIVE, "liveHistogram", ExpressionFactory.parse("$price * $quantity"),
					null
				),
				new ScopedHistogramIndexDefinition(Scope.ARCHIVED, "archivedHistogram", null, null)
			},
			new ScopedBucketedPartially[]{
				new ScopedBucketedPartially(Scope.LIVE, ExpressionFactory.parse("$active == 1")),
				new ScopedBucketedPartially(Scope.ARCHIVED, null)
			}
		);
		assertSerializationRound(multiScopeMutation);

		// null bucketedInScopes (inherited semantics)
		final SetReferenceSchemaBucketedMutation nullBucketedMutation = new SetReferenceSchemaBucketedMutation(
			"inheritedRef",
			null,
			null
		);
		final SetReferenceSchemaBucketedMutation deserialized3 = deserialize(nullBucketedMutation);
		assertEquals(nullBucketedMutation, deserialized3);
		assertNull(deserialized3.getBucketedInScopes(), "bucketedInScopes should be null after round-trip");

		// empty arrays (non-null but zero-length — "not bucketed")
		final SetReferenceSchemaBucketedMutation emptyArrayMutation = new SetReferenceSchemaBucketedMutation(
			"notBucketedRef",
			ScopedHistogramIndexDefinition.EMPTY,
			ScopedBucketedPartially.EMPTY
		);
		final SetReferenceSchemaBucketedMutation deserialized4 = deserialize(emptyArrayMutation);
		assertEquals(emptyArrayMutation, deserialized4);
		assertArrayEquals(
			ScopedHistogramIndexDefinition.EMPTY, deserialized4.getBucketedInScopes(),
			"bucketedInScopes should be empty array, not null"
		);
		assertArrayEquals(
			ScopedBucketedPartially.EMPTY, deserialized4.getBucketedPartiallyInScopes(),
			"bucketedPartiallyInScopes should be empty array, not null"
		);

		// non-null bucketedInScopes with null bucketedPartiallyInScopes
		final SetReferenceSchemaBucketedMutation nullPartiallyMutation = new SetReferenceSchemaBucketedMutation(
			"partiallyNullRef",
			new ScopedHistogramIndexDefinition[]{
				new ScopedHistogramIndexDefinition(Scope.LIVE, "histogram", null, null)
			},
			null
		);
		final SetReferenceSchemaBucketedMutation deserialized5 = deserialize(nullPartiallyMutation);
		assertEquals(nullPartiallyMutation, deserialized5);
		assertNull(
			deserialized5.getBucketedPartiallyInScopes(),
			"bucketedPartiallyInScopes should be null after round-trip"
		);
	}

	@Test
	@DisplayName("Should keep null and empty indexed components apart for a mutation inheriting the index types")
	void shouldKeepNullAndEmptyIndexedComponentsApartWhenIndexTypesAreInherited() {
		// null leaves the components of a reflected reference as they are, an empty array declares none - the WAL
		// holds the empty array for every such mutation written before null had a meaning of its own
		final SetReferenceSchemaIndexedMutation leavingComponents =
			new SetReferenceSchemaIndexedMutation("reference", (ScopedReferenceIndexType[]) null);
		final SetReferenceSchemaIndexedMutation declaringNoComponents =
			new SetReferenceSchemaIndexedMutation("reference", null, ScopedReferenceIndexedComponents.EMPTY);

		assertNull(deserialize(leavingComponents).getIndexedComponentsInScopes());
		assertArrayEquals(
			ScopedReferenceIndexedComponents.EMPTY, deserialize(declaringNoComponents).getIndexedComponentsInScopes()
		);
	}

	@Test
	@DisplayName("Should read a mutation inheriting the index types from a format without components as declaring none")
	void shouldReadInheritedIndexTypesFromFormatWithoutComponentsAsDeclaringNone() {
		// the 2026.1 format, which has no components, was written while such a mutation got an empty array of
		// components from its constructor, so replaying it must keep declaring none
		final Serializer<SetReferenceSchemaIndexedMutation> format =
			new SetReferenceSchemaIndexedMutationSerializer_2026_1();
		final ByteArrayOutputStream os = new ByteArrayOutputStream(64);
		try (final Output output = new Output(os, 64)) {
			output.writeString("reference");
			output.writeBoolean(false);
		}
		try (final Input input = new Input(os.toByteArray())) {
			final SetReferenceSchemaIndexedMutation read =
				format.read(this.kryo, input, SetReferenceSchemaIndexedMutation.class);
			assertNull(read.getIndexedInScopes());
			assertArrayEquals(ScopedReferenceIndexedComponents.EMPTY, read.getIndexedComponentsInScopes());
		}
	}

	@Test
	@DisplayName("Should read a mutation declaring the index types from a format without components as it was written")
	void shouldReadDeclaredIndexTypesFromFormatWithoutComponentsUnchanged() {
		// only the mutations inheriting the index types got an empty array of components when the 2026.1 format was
		// written - declared index types without components kept the components inherited, and must still do so
		final MutationSerializationFunctions functions = new MutationSerializationFunctions() { };
		final ScopedReferenceIndexType[] liveIndexType = {
			new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
		};
		final Serializer<SetReferenceSchemaIndexedMutation> format =
			new SetReferenceSchemaIndexedMutationSerializer_2026_1();
		final ByteArrayOutputStream os = new ByteArrayOutputStream(64);
		try (final Output output = new Output(os, 64)) {
			output.writeString("reference");
			output.writeBoolean(true);
			functions.writeScopedReferenceIndexTypeArray(this.kryo, output, liveIndexType);
		}
		try (final Input input = new Input(os.toByteArray())) {
			final SetReferenceSchemaIndexedMutation read =
				format.read(this.kryo, input, SetReferenceSchemaIndexedMutation.class);
			assertArrayEquals(liveIndexType, read.getIndexedInScopes());
			assertNull(read.getIndexedComponentsInScopes());
		}
	}

	/**
	 * The engine WAL is not rewritten by a catalog rebuild, so it may still hold these schema mutations under the
	 * former `serialVersionUID` of their class, which the WAL Kryo routes to the current reader.
	 *
	 * @param mutation the mutation to write
	 * @param formerUid the former UID the written mutation carries
	 */
	@ParameterizedTest(name = "{0} under {1}")
	@MethodSource("schemaMutationsUnderFormerUids")
	@DisplayName("Should read a schema mutation written under a former serialVersionUID of its class")
	void shouldReadSchemaMutationWrittenUnderFormerUid(@Nonnull Serializable mutation, long formerUid) {
		final int uidOffset;
		try (final Output output = new Output(64, -1)) {
			this.kryo.writeClass(output, mutation.getClass());
			uidOffset = output.position();
		}
		final byte[] bytes;
		try (final Output output = new Output(4_096, -1)) {
			this.kryo.writeClassAndObject(output, mutation);
			bytes = output.toBytes();
		}
		final ByteBuffer uid = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
		assertEquals(
			ObjectStreamClass.lookup(mutation.getClass()).getSerialVersionUID(), uid.getLong(uidOffset),
			"the current UID must follow the class registration"
		);

		uid.putLong(uidOffset, formerUid);

		try (final Input input = new Input(bytes)) {
			assertEquals(mutation, this.kryo.readClassAndObject(input));
		}
	}

	/**
	 * Lists the schema mutations the WAL Kryo reads under a former `serialVersionUID`, each with that UID.
	 *
	 * @return the mutation and the former UID of its class
	 */
	@Nonnull
	private static Stream<Arguments> schemaMutationsUnderFormerUids() {
		return Stream.of(
			formerUidCase(
				new ModifyAssociatedDataSchemaDeprecationNoticeMutation("associatedData", "Deprecated"),
				-4883997849814882447L
			),
			formerUidCase(
				new ModifyAssociatedDataSchemaDescriptionMutation("associatedData", "Description"),
				-4883997849814882447L
			),
			formerUidCase(
				new ModifyAssociatedDataSchemaNameMutation("associatedData", "renamedAssociatedData"),
				-4883997849814882447L
			),
			formerUidCase(
				new ModifyAttributeSchemaDescriptionMutation("attribute", "Description"),
				-9180398601079510531L
			),
			formerUidCase(
				new ModifyAttributeSchemaNameMutation("attribute", "renamedAttribute"),
				-9180398601079510531L
			),
			formerUidCase(
				new ModifyCatalogSchemaNameMutation("catalog", "renamedCatalog", true),
				-5779012919587623154L
			),
			formerUidCase(
				new ModifyReferenceSchemaDeprecationNoticeMutation("reference", "Deprecated"),
				4496317134851290790L
			),
			formerUidCase(
				new ModifySortableAttributeCompoundSchemaDeprecationNoticeMutation("compound", "Deprecated"),
				-9180398601079510531L
			),
			formerUidCase(
				new ModifySortableAttributeCompoundSchemaDescriptionMutation("compound", "Description"),
				-9180398601079510531L
			),
			formerUidCase(
				new ModifySortableAttributeCompoundSchemaNameMutation("compound", "renamedCompound"),
				-9180398601079510531L
			)
		);
	}

	/**
	 * Creates one case of {@link #shouldReadSchemaMutationWrittenUnderFormerUid(Serializable, long)} named after the
	 * class of the mutation.
	 *
	 * @param mutation the mutation to write
	 * @param formerUid the former UID the written mutation carries
	 * @return the arguments of the case
	 */
	@Nonnull
	private static Arguments formerUidCase(@Nonnull Serializable mutation, long formerUid) {
		return Arguments.of(Named.of(mutation.getClass().getSimpleName(), mutation), formerUid);
	}

	/**
	 * Performs a serialization round-trip and returns the deserialized mutation instance,
	 * allowing callers to perform additional assertions on the result.
	 *
	 * @param mutation the mutation to serialize and deserialize
	 * @return the deserialized mutation instance
	 */
	@Nonnull
	private <T> T deserialize(@Nonnull T mutation) {
		final ByteArrayOutputStream os = new ByteArrayOutputStream(4_096);
		try (final Output output = new Output(os, 4_096)) {
			this.kryo.writeObject(output, mutation);
		}
		try (final Input input = new Input(os.toByteArray())) {
			@SuppressWarnings("unchecked")
			final T deserialized = (T) this.kryo.readObject(input, mutation.getClass());
			return deserialized;
		}
	}

	/**
	 * Performs a serialization round-trip test on the given object.
	 * Serializes the object, then deserializes it and verifies equality.
	 *
	 * @param object the object to test serialization for
	 */
	private void assertSerializationRound(@Nonnull Object object) {
		final ByteArrayOutputStream os = new ByteArrayOutputStream(4_096);
		try (final Output output = new Output(os, 4_096)) {
			this.kryo.writeObject(output, object);
		}
		try (final Input input = new Input(os.toByteArray())) {
			final Object deserialized = this.kryo.readObject(input, object.getClass());
			assertEquals(object, deserialized);
		}
	}

	/** Every searchable/create serializer preserves optional ranking weights, including zero. */
	@Test
	@DisplayName("should round trip search weights in all searchable and create mutations")
	@Tag(FULLTEXT)
	void shouldRoundTripSearchWeights() {
		for (final BigDecimal weight : new BigDecimal[]{null, BigDecimal.ZERO, valueOf(0.0000001),
			valueOf(12345678.5), new BigDecimal("0.123456789012345678901234567891")}) {
			assertSerializationRound(new SetAttributeSchemaSearchableMutation(
				"name", Scope.DEFAULT_SCOPES, null, null, weight));
			assertSerializationRound(new SetAssociatedDataSchemaSearchableMutation(
				"body", Scope.DEFAULT_SCOPES, ExpressionFactory.parse("$value.title"), null, null, weight));
			assertSerializationRound(new CreateAttributeSchemaMutation(
				"name", null, null, null, null, null, Scope.DEFAULT_SCOPES, null, true, false, false,
				String.class, null, 0, ConflictResolutionOverride.INHERITED,
				null, null, null, weight));
			assertSerializationRound(new CreateGlobalAttributeSchemaMutation(
				"title", null, null, null, null, null, null, Scope.DEFAULT_SCOPES, null, true, false, false,
				String.class, null, 0, ConflictResolutionOverride.INHERITED,
				null, null, null, weight));
			assertSerializationRound(new CreateAssociatedDataSchemaMutation(
				"body", null, null, String.class, true, false, Scope.DEFAULT_SCOPES, null,
				ConflictResolutionOverride.INHERITED,
				null, null, weight));
		}
	}

}
