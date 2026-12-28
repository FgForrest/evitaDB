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

package io.evitadb.api.requestResponse.data.structure;

import io.evitadb.api.exception.AttributeNotFoundException;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException;
import io.evitadb.api.exception.ReferenceNotKnownException;
import io.evitadb.api.requestResponse.data.AssociatedDataContract.AssociatedDataKey;
import io.evitadb.api.requestResponse.data.AssociatedDataContract.AssociatedDataValue;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferencesEditor.ReferencesBuilder;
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
import io.evitadb.api.requestResponse.data.mutation.price.UpsertPriceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.api.requestResponse.schema.AssociatedDataSchemaEditor;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.api.requestResponse.schema.builder.InternalEntitySchemaBuilder;
import io.evitadb.dataType.Scope;
import io.evitadb.function.Functions;
import io.evitadb.test.Entities;
import io.evitadb.test.generator.DataGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;

import static io.evitadb.test.Entities.CATEGORY;
import static io.evitadb.test.Entities.STORE;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.QUERY;

/**
 * This test verifies contract and behavior of InitialEntityBuilder.
 */
@DisplayName("InitialEntityBuilder")
@Tag(CONTRACT)
@Tag(QUERY)
class InitialEntityBuilderTest extends AbstractBuilderTest {
	private static final String SORTABLE_ATTRIBUTE = "toSort";
	private static final String BRAND = Entities.BRAND;
	private static final String GROUP = "group";
	private static final String BRAND_PRIORITY = "brandPriority";
	private static final String CATEGORY_PRIORITY = "categoryPriority";
	private static final String ATTRIBUTE_COUNTRY = "country";
	private static final String NAME = "name";
	private static final String MANUAL = "manual";

	/**
	 * Validates the created references to ensure they conform to expected invariants such as uniqueness and newness of the references.
	 *
	 * @param expected               the expected number of unique references.
	 * @param updatedUniqueReference the list of references to be validated. Each reference is expected to have a unique
	 */
	private static void assertCreatedReferenceInvariants(
		int expected, @Nonnull Collection<ReferenceContract> updatedUniqueReference) {
		assertEquals(
			expected,
			updatedUniqueReference
				.stream()
				.mapToInt(r -> r.getReferenceKey().internalPrimaryKey())
				.distinct()
				.count()
		);
		assertTrue(updatedUniqueReference.stream().allMatch(r -> r.getReferenceKey().isNewReference()));
	}

	/**
	 * Prepares and returns an {@link InitialEntityBuilder} instance initialized with schema references for store, brand,
	 * and group entities. These references include cardinalities that allow zero or more occurrences, with the ability
	 * to specify duplicate entries for some references. Additionally, the builder is preconfigured with specific reference IDs.
	 *
	 * @return an {@link InitialEntityBuilder} initialized with store, brand, and group entity references and pre-set values.
	 */
	@Nonnull
	private static InitialEntityBuilder prepareBuilderWithStoreBrandGroupReferences() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(STORE, STORE, Cardinality.ZERO_OR_MORE, r -> {})
			.withReferenceToEntity(
				BRAND,
				BRAND,
				Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				r -> r.withAttribute(ATTRIBUTE_COUNTRY, String.class, AttributeSchemaEditor::representative)
			)
			.withReferenceToEntity(
				GROUP,
				GROUP,
				Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				r -> r.withAttribute(ATTRIBUTE_COUNTRY, String.class, AttributeSchemaEditor::representative)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);

		builder.setReference(STORE, 1);
		builder.setOrUpdateReference(BRAND, 1, io.evitadb.utils.Functions.alwaysFalse(), ref -> ref.setAttribute(ATTRIBUTE_COUNTRY, "CZ"));
		builder.setOrUpdateReference(BRAND, 1, io.evitadb.utils.Functions.alwaysFalse(), ref -> ref.setAttribute(ATTRIBUTE_COUNTRY, "DE"));
		builder.setOrUpdateReference(GROUP, 1, io.evitadb.utils.Functions.alwaysFalse(), ref -> ref.setAttribute(ATTRIBUTE_COUNTRY, "CZ"));
		builder.setOrUpdateReference(GROUP, 1, io.evitadb.utils.Functions.alwaysFalse(), ref -> ref.setAttribute(ATTRIBUTE_COUNTRY, "DE"));
		builder.setOrUpdateReference(GROUP, 1, io.evitadb.utils.Functions.alwaysFalse(), ref -> ref.setAttribute(ATTRIBUTE_COUNTRY, "EN"));

		return builder;
	}

	/**
	 * Asserts that the cardinality of a given reference matches the expected cardinality defined in the schema.
	 *
	 * @param cardinality  the expected cardinality to be checked against
	 * @param builder      the {@link InitialEntityBuilder} instance used to retrieve the reference
	 * @param referenceKey the {@link ReferenceKey} representing the reference for which the cardinality is validated
	 */
	static void assertCardinality(
		@Nonnull Cardinality cardinality,
		@Nonnull EntityBuilder builder,
		@Nonnull ReferenceKey referenceKey
	) {
		final Collection<ReferenceContract> references = builder.getReferences(referenceKey.referenceName());
		assertFalse(references.isEmpty());
		for (ReferenceContract reference : references) {
			assertEquals(
				cardinality,
				reference
					.getReferenceSchemaOrThrow()
					.getCardinality()
			);
		}

		final Collection<ReferenceContract> builtReferences = builder.toInstance().getReferences(
			referenceKey.referenceName());
		for (ReferenceContract reference : builtReferences) {
			assertEquals(
				cardinality,
				reference
					.getReferenceSchemaOrThrow()
					.getCardinality()
			);
		}
	}

	@Test
    @DisplayName("creates new entity with type and no primary key")
	void shouldCreateNewEntity() {
		final InitialEntityBuilder builder = new InitialEntityBuilder("product");
		final Entity product = builder.toMutation().orElseThrow().mutate(builder.getSchema(), null);
		assertNotNull(product);
		assertEquals("product", product.getType());
		// no one has an opportunity to set the primary key (yet)
		assertNull(product.getPrimaryKey());
	}

	@Test
	@DisplayName("throws on adding array as value for sortable attribute")
	void shouldFailToAddArrayAsSortableAttribute() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withAttribute(SORTABLE_ATTRIBUTE, String.class, AttributeSchemaEditor::sortable)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		assertThrows(
			IllegalArgumentException.class, () -> builder.setAttribute(SORTABLE_ATTRIBUTE, new String[]{"abc", "def"}));
	}

	/**
	 * Materializing an archived entity preserves the scope used by its mutation.
	 */
	@Test
	@DisplayName("preserves archived scope when materializing an entity")
	void shouldPreserveArchivedScopeWhenMaterializingEntity() {
		final InitialEntityBuilder builder = new InitialEntityBuilder(PRODUCT_SCHEMA);
		builder.setScope(Scope.ARCHIVED);

		final Entity mutatedEntity = builder.toMutation().orElseThrow().mutate(PRODUCT_SCHEMA, null);
		final Entity entity = builder.toInstance();

		assertEquals(Scope.ARCHIVED, mutatedEntity.getScope());
		assertEquals(Scope.ARCHIVED, entity.getScope());
		assertFalse(entity.dropped());
	}

	/**
	 * Materializing an entity without an explicit scope uses the live scope, as its mutation does.
	 */
	@Test
	@DisplayName("defaults to live scope when materializing an entity")
	void shouldDefaultToLiveScopeWhenMaterializingEntity() {
		final InitialEntityBuilder builder = new InitialEntityBuilder(PRODUCT_SCHEMA);

		final Entity mutatedEntity = builder.toMutation().orElseThrow().mutate(PRODUCT_SCHEMA, null);
		final Entity entity = builder.toInstance();

		assertEquals(Scope.LIVE, mutatedEntity.getScope());
		assertEquals(Scope.LIVE, entity.getScope());
		assertFalse(entity.dropped());
	}

	@Test
	@DisplayName("includes scope mutation when scope not LIVE")
	void shouldIncludeScopeMutationWhenScopeNotLive() {
		final InitialEntityBuilder builder = new InitialEntityBuilder("product");
		builder.setScope(Scope.ARCHIVED);

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		assertTrue(
			mutation.getLocalMutations()
			        .stream()
			        .anyMatch(m -> m instanceof SetEntityScopeMutation sm && sm.getScope() == Scope.ARCHIVED),
			"Expected scope mutation ARCHIVED to be present"
		);
	}

	@Test
	@DisplayName("does not include scope mutation when scope is LIVE")
	void shouldNotIncludeScopeMutationWhenScopeLive() {
		final InitialEntityBuilder builder = new InitialEntityBuilder("product");
		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		assertFalse(
			mutation.getLocalMutations().stream().anyMatch(SetEntityScopeMutation.class::isInstance),
			"Did not expect scope mutation for LIVE scope"
		);
	}

	@Test
	@DisplayName("includes parent mutation and exposes parent entity when parent is set")
	void shouldIncludeParentMutationAndExposeParentEntityWhenSet() {
		final InitialEntityBuilder builder = new InitialEntityBuilder("product");
		builder.setParent(42);
		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		assertTrue(
			mutation.getLocalMutations()
			        .stream()
			        .anyMatch(m -> m instanceof SetParentMutation spm && spm.getParentPrimaryKey() == 42),
			"Expected SetParentMutation with PK 42"
		);
		assertTrue(builder.getParentEntity().isPresent());
		assertEquals(42, builder.getParentEntity().orElseThrow().getPrimaryKey());
	}

	@Test
	@DisplayName("manages references with group and attributes and exposes accessors")
	void shouldManageReferencesWithGroupAndAttributesAndExposeAccessors() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_ONE, ref -> {
					ref.withGroupType(GROUP);
					ref.withAttribute(BRAND_PRIORITY, Long.class, AttributeSchemaEditor::nullable);
					ref.withAttribute(ATTRIBUTE_COUNTRY, String.class, AttributeSchemaEditor::localized);
				}
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setReference(
			BRAND, 5, rb -> {
				rb.setGroup(GROUP, 10);
				rb.setAttribute(BRAND_PRIORITY, 123L);
				rb.setAttribute(ATTRIBUTE_COUNTRY, Locale.ENGLISH, "UK");
			}
		);

		// Accessors
		final Set<String> referenceNames = builder.getReferenceNames();
		assertTrue(referenceNames.contains(BRAND));
		assertEquals(1, builder.getReferences(BRAND).size());
		assertEquals(1, builder.getReferenceChunk(BRAND).getData().size());

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		final ReferenceKey rk = new ReferenceKey(BRAND, 5);
		assertTrue(
			mutation.getLocalMutations()
			        .stream()
			        .anyMatch(m -> m instanceof InsertReferenceMutation irm && irm.getReferenceKey().equals(rk)),
			"Expected InsertReferenceMutation for reference key"
		);
		assertTrue(
			mutation.getLocalMutations()
			        .stream()
			        .anyMatch(m -> m instanceof SetReferenceGroupMutation srgm && srgm.getReferenceKey()
			                                                                          .equals(rk) && GROUP.equals(
				        srgm.getGroupType()) && srgm.getGroupPrimaryKey() == 10),
			"Expected SetReferenceGroupMutation for group"
		);
		assertTrue(
			mutation.getLocalMutations()
			        .stream()
			        .anyMatch(m -> m instanceof ReferenceAttributeMutation ram && ram.getReferenceKey().equals(rk)),
			"Expected at least one ReferenceAttributeMutation"
		);
	}

	@Test
	@DisplayName("throws when setting unknown reference")
	void shouldThrowWhenSettingUnknownReference() {
		final InitialEntityBuilder builder = new InitialEntityBuilder("product");
		assertThrows(
			ReferenceNotKnownException.class,
			() -> builder.setReference(BRAND, 7)
		);
	}

	@Test
	@DisplayName("aggregates locales from attributes and associated data")
	void shouldAggregateLocalesFromAttributesAndAssociatedData() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withAttribute(NAME, String.class, AttributeSchemaEditor::localized)
			.withAssociatedData(MANUAL, String.class, AssociatedDataSchemaEditor::localized)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setAttribute(NAME, Locale.ENGLISH, "Name EN");
		builder.setAssociatedData(MANUAL, Locale.GERMAN, "Manual DE");

		assertTrue(builder.getAllLocales().contains(Locale.ENGLISH));
		assertTrue(builder.getAllLocales().contains(Locale.GERMAN));
	}

	@Test
	@DisplayName("includes price mutations when price is set")
	void shouldIncludePriceMutationsWhenPriceSet() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withPrice()
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setPrice(
			1,
			"basic",
			Currency.getInstance("USD"),
			new BigDecimal("10.00"),
			new BigDecimal("20.00"),
			new BigDecimal("30.00"),
			true
		);

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		assertTrue(
			mutation.getLocalMutations().stream().anyMatch(SetPriceInnerRecordHandlingMutation.class::isInstance),
			"Expected SetPriceInnerRecordHandlingMutation to be present"
		);
		assertTrue(
			mutation.getLocalMutations().stream().anyMatch(UpsertPriceMutation.class::isInstance),
			"Expected UpsertPriceMutation to be present"
		);
	}

	@Test
	@DisplayName("filters null attribute values from attribute upserts")
	void shouldNotUpsertNullAttributeValues() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withAttribute("nullableAttr", String.class, AttributeSchemaEditor::nullable)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setAttribute("nullableAttr", (String) null);
		builder.setAttribute("anotherAttr", "value");

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		final long attributeUpserts = mutation.getLocalMutations().stream().filter(
			UpsertAttributeMutation.class::isInstance).count();
		assertEquals(1L, attributeUpserts, "Only non-null attribute values should be upserted");
	}

	@Test
	@DisplayName("constructs from schema with default scope")
	void shouldConstructFromSchemaWithDefaultScope() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		).toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		assertEquals(schema.getName(), builder.getType());
		assertEquals(schema.getName(), builder.getSchema().getName());
		assertNull(builder.getPrimaryKey());
		assertEquals(Scope.LIVE, builder.getScope());
	}

	@Test
	@DisplayName("constructs from type and primary key")
	void shouldConstructFromTypeAndPrimaryKey() {
		final InitialEntityBuilder builder = new InitialEntityBuilder("product", 123);
		assertEquals("product", builder.getType());
		assertEquals(123, builder.getPrimaryKey());
		assertEquals(Scope.LIVE, builder.getScope());
	}

	@Test
	@DisplayName("constructs from schema and primary key")
	void shouldConstructFromSchemaAndPrimaryKey() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		).toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 321);
		assertEquals(schema.getName(), builder.getType());
		assertEquals(schema.getName(), builder.getSchema().getName());
		assertEquals(321, builder.getPrimaryKey());
		assertEquals(Scope.LIVE, builder.getScope());
	}

	@Test
	@DisplayName("preloads state via full constructor")
	void shouldPreloadStateWithFullConstructor() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withAttribute("code", String.class)
			.withAttribute("loc", String.class, AttributeSchemaEditor::localized)
			.withAssociatedData("manual", String.class, AssociatedDataSchemaEditor::localized)
			.toInstance();

		final AttributeValue a1 =
			new AttributeValue(
				new AttributeKey("code"),
				"X"
			);
		final AttributeValue a2 =
			new AttributeValue(
				new AttributeKey("loc", Locale.ENGLISH),
				"EN"
			);

		final AssociatedDataValue d1 =
			new AssociatedDataValue(
				new AssociatedDataKey("manual", Locale.ENGLISH),
				"Man EN"
			);

		final Reference ref = new Reference(
			schema,
			ReferencesBuilder.createImplicitSchema(schema, "brand", "brand", Cardinality.ZERO_OR_ONE, null),
			new ReferenceKey(Entities.BRAND, 7, -1),
			null
		);

		final Price price = new Price(
			1,
			"basic",
			Currency.getInstance("USD"),
			null,
			new BigDecimal("10.00"),
			new BigDecimal("20.00"),
			new BigDecimal("30.00"),
			null,
			true
		);

		final InitialEntityBuilder builder = new InitialEntityBuilder(
			schema,
			555,
			Scope.ARCHIVED,
			List.of(a1, a2),
			List.of(d1),
			List.of(ref),
			PriceInnerRecordHandling.NONE,
			List.of(price)
		);

		assertEquals(schema.getName(), builder.getType());
		assertEquals(555, builder.getPrimaryKey());
		assertEquals(Scope.ARCHIVED, builder.getScope());
		assertEquals("X", builder.getAttribute("code"));
		assertEquals("EN", builder.getAttribute("loc", Locale.ENGLISH));
		assertEquals("Man EN", builder.getAssociatedData("manual", Locale.ENGLISH));
		assertTrue(builder.getReferenceNames().contains(Entities.BRAND));
		assertTrue(builder.getReference(Entities.BRAND, 7).isPresent());
		assertTrue(builder.getAllLocales().contains(Locale.ENGLISH));

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		assertTrue(
			mutation.getLocalMutations().stream().anyMatch(SetPriceInnerRecordHandlingMutation.class::isInstance),
			"Expected SetPriceInnerRecordHandlingMutation to be present"
		);
		assertTrue(
			mutation.getLocalMutations().stream().anyMatch(UpsertPriceMutation.class::isInstance),
			"Expected UpsertPriceMutation to be present"
		);
		assertTrue(
			mutation.getLocalMutations()
			        .stream()
			        .anyMatch(m -> m instanceof SetEntityScopeMutation sm && sm.getScope() == Scope.ARCHIVED),
			"Expected scope mutation ARCHIVED to be present"
		);
	}

	@Test
	@DisplayName("removes parent and does not emit parent mutation")
	void shouldRemoveParentAndNotEmitMutation() {
		final InitialEntityBuilder builder = new InitialEntityBuilder("product");
		builder.setParent(101);
		builder.removeParent();

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		assertFalse(
			mutation.getLocalMutations().stream().anyMatch(SetParentMutation.class::isInstance),
			"Should not emit SetParentMutation after removeParent()"
		);
		assertTrue(builder.getParentEntity().isEmpty());
	}

	@Test
	@DisplayName("toggles price inner record handling to NONE after remove")
	void shouldHaveNonePriceHandlingAfterRemove() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withPrice()
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM);
		builder.removePriceInnerRecordHandling();

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		final SetPriceInnerRecordHandlingMutation pirh = (SetPriceInnerRecordHandlingMutation) mutation.getLocalMutations()
		                                                                                               .stream().filter(
				SetPriceInnerRecordHandlingMutation.class::isInstance).findFirst().orElseThrow();
		assertEquals(PriceInnerRecordHandling.NONE, pirh.getPriceInnerRecordHandling());
	}

	@Test
	@DisplayName("removes one of two prices and keeps the other")
	void shouldRemoveOnlyOnePrice() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withPrice()
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		final Currency usd = Currency.getInstance("USD");
		builder.setPrice(
			1, "basic", usd, new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("30.00"), true);
		builder.setPrice(
			2, "special", usd, new BigDecimal("11.00"), new BigDecimal("21.00"), new BigDecimal("31.00"), true);
		builder.removePrice(1, "basic", usd);

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		final long upserts = mutation.getLocalMutations()
		                             .stream()
		                             .filter(UpsertPriceMutation.class::isInstance)
		                             .count();
		assertEquals(1L, upserts, "Expected only one remaining UpsertPriceMutation");
	}

	@Test
	@DisplayName("removeAllNonTouchedPrices keeps all prices in InitialEntityBuilder")
	void shouldKeepAllPricesAfterRemoveAllNonTouched() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withPrice()
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		final Currency usd = Currency.getInstance("USD");
		builder.setPrice(
			1, "basic", usd, new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("30.00"), true);
		builder.removeAllNonTouchedPrices();

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		final long upserts = mutation.getLocalMutations()
		                             .stream()
		                             .filter(UpsertPriceMutation.class::isInstance)
		                             .count();
		assertEquals(1L, upserts, "Expected price to remain after removeAllNonTouchedPrices()");
	}

	@Test
	@DisplayName("toInstance merges reference names and toggles hierarchy with parent")
	void shouldMergeReferenceNamesAndSetHierarchyWithParent() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_ONE, r -> {})
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setReference("customRef", "customRef", Cardinality.ZERO_OR_ONE, 1);

		final Entity entityWithoutParent = builder.toInstance();
		assertFalse(
			entityWithoutParent.parentAvailable(),
			"Parent should not be available without parent and non-hierarchical schema"
		);
		assertTrue(entityWithoutParent.getReferenceNames().contains(Entities.BRAND));
		assertTrue(entityWithoutParent.getReferenceNames().contains("customRef"));

		builder.setParent(5);
		final Entity entityWithParent = builder.toInstance();
		assertTrue(entityWithParent.parentAvailable(), "Parent should be available when parent is set");
	}

	@Test
	@DisplayName("removeReference removes queued reference and related mutations")
	void shouldRemoveReferenceAndMutations() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_ONE, r -> {})
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setReference(Entities.BRAND, 8);
		builder.removeReference(Entities.BRAND, 8);

		assertTrue(builder.getReference(Entities.BRAND, 8).isEmpty());

		final EntityUpsertMutation mutation = (EntityUpsertMutation) builder.toMutation().orElseThrow();
		assertFalse(
			mutation.getLocalMutations().stream().anyMatch(InsertReferenceMutation.class::isInstance),
			"Should not contain InsertReferenceMutation after removing reference"
		);
	}

	@Test
	@DisplayName("setReference supports add/update and duplicates via filter and builder")
	void shouldHandleSetOrUpdateReferenceAddUpdateAndDuplicates() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_ONE,
				ref -> ref.withAttribute(
					BRAND_PRIORITY, Long.class,
					thatIs -> thatIs.nullable().representative()
				)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);

		/* cardinality cannot be changed on the fly explicitly */
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setReference(
				BRAND,
				BRAND,
				Cardinality.ZERO_OR_MORE,
				1,
				rb -> rb.setAttribute(BRAND_PRIORITY, 10L)
			)
		);

		// A) add new reference (unique key)
		builder.setReference(
			BRAND,
			1,
			rb -> {
				rb.setAttribute(ATTRIBUTE_COUNTRY, "CZ");
				rb.setAttribute(BRAND_PRIORITY, 10L);
			}
		);
		assertTrue(builder.getReference(BRAND, 1).isPresent(), "Expected single reference present for key (brand,1)");

		final Collection<ReferenceContract> createdUniqueReference = builder.getReferences(BRAND);
		assertEquals(1, createdUniqueReference.size());
		assertCreatedReferenceInvariants(1, createdUniqueReference);

		// B) update the existing single reference (filter matches)
		builder.setOrUpdateReference(
			BRAND,
			1,
			ref -> BRAND.equals(ref.getReferenceName()) && ref.getReferencedPrimaryKey() == 1,
			rb -> rb.setAttribute(BRAND_PRIORITY, 11L)
		);
		final List<ReferenceContract> updatedUniqueReference = builder.getReferences(new ReferenceKey(BRAND, 1));
		assertEquals(1, updatedUniqueReference.size(), "Still single after update");
		assertEquals(11L, updatedUniqueReference.getFirst().getAttribute(BRAND_PRIORITY, Long.class).longValue());
		assertCreatedReferenceInvariants(1, updatedUniqueReference);

		// C) add duplicate (filter not matching) -> introduce duplication
		builder.setOrUpdateReference(
			BRAND,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> {
				rb.setAttribute(ATTRIBUTE_COUNTRY, "FR");
				rb.setAttribute(BRAND_PRIORITY, 12L);
			}
		);
		final List<ReferenceContract> duplicatedReferences = builder.getReferences(new ReferenceKey(BRAND, 1));
		assertEquals(2, duplicatedReferences.size(), "Expected two duplicates");
		assertCreatedReferenceInvariants(2, duplicatedReferences);

		assertThrows(
			ReferenceAllowsDuplicatesException.class,
			() -> builder.getReference(BRAND, 1),
			"Single-get should throw on duplicates"
		);

		// D) update one of the duplicates using filter (target priority 12 -> 13)
		builder.setOrUpdateReference(
			BRAND,
			1,
			ref -> BRAND.equals(ref.getReferenceName()) && ref.getReferencedPrimaryKey() == 1 &&
				Long.valueOf(12L).equals(ref.getAttribute(BRAND_PRIORITY)),
			rb -> rb.setAttribute(BRAND_PRIORITY, 13L)
		);
		final List<ReferenceContract> afterUpdateOnce = builder.getReferences(new ReferenceKey(BRAND, 1));
		final long count13 = afterUpdateOnce.stream()
		                                    .filter(r -> Long.valueOf(13L).equals(r.getAttribute(BRAND_PRIORITY)))
		                                    .count();
		final long count11 = afterUpdateOnce.stream()
		                                    .filter(r -> Long.valueOf(11L).equals(r.getAttribute(BRAND_PRIORITY)))
		                                    .count();
		assertEquals(1L, count13, "Exactly one duplicate should be updated to 13");
		assertEquals(1L, count11, "The other duplicate remains at 11");
		assertCreatedReferenceInvariants(2, afterUpdateOnce);

		// E) add another duplicate when duplicates already exist (filter not matching)
		builder.setOrUpdateReference(
			BRAND,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> {
				rb.setAttribute(ATTRIBUTE_COUNTRY, "DE");
				rb.setAttribute(BRAND_PRIORITY, 14L);
			}
		);
		final List<ReferenceContract> threeDuplicates = builder.getReferences(new ReferenceKey(BRAND, 1));
		assertEquals(3, threeDuplicates.size(), "Expected three duplicates now");
		assertCreatedReferenceInvariants(3, threeDuplicates);

		// F) update an already existing duplicate (target 11 -> 15)
		builder.setOrUpdateReference(
			BRAND,
			1,
			ref -> Long.valueOf(11L).equals(ref.getAttribute(BRAND_PRIORITY)),
			rb -> rb.setAttribute(BRAND_PRIORITY, 15L)
		);
		final List<ReferenceContract> finalRefs = builder.getReferences(new ReferenceKey(BRAND, 1));
		final long count15 = finalRefs.stream()
		                              .filter(r -> Long.valueOf(15L).equals(r.getAttribute(BRAND_PRIORITY)))
		                              .count();
		assertEquals(1L, count15, "Exactly one duplicate should be updated to 15");
		assertEquals(3, finalRefs.size(), "Count unchanged after targeted update");
		assertCreatedReferenceInvariants(3, finalRefs);
	}

	@Test
	@DisplayName("reference builders internal state must be distinguished for insertion and update")
	void shouldCorrectlyInitializeReferenceBuilder() {
		// Setup schema with BRAND (0..1) and CATEGORY (0..*:N) references
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withGeneratedPrimaryKey()
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_ONE,
				ref -> ref.withAttribute(
					BRAND_PRIORITY, Long.class,
					thatIs -> thatIs.nullable().representative()
				).withGroupType(STORE)
			)
			.withReferenceToEntity(
				CATEGORY, CATEGORY, Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				ref -> ref.withAttribute(
					CATEGORY_PRIORITY, Long.class,
					thatIs -> thatIs.nullable().representative()
				).withGroupType(STORE)
			)
			.verifySchemaStrictly()
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);

		/*
		 * Test 1: Insert BRAND reference #1
		 * Expected: Builder starts with clean state (no existing attributes or group)
		 * New values: priority=20, group=2000
		 */
		builder.setReference(
			BRAND,
			1,
			rb -> {
				assertNull(rb.getAttribute(BRAND_PRIORITY, Long.class));
				assertTrue(rb.getGroup().isEmpty());
				rb.setAttribute(BRAND_PRIORITY, 20L);
				rb.setGroup(STORE, 2000);
				assertEquals(20L, rb.getAttribute(BRAND_PRIORITY, Long.class));
				assertEquals(2000, rb.getGroup().orElseThrow().getPrimaryKey());
			}
		);

		/*
		 * Test 2: Insert new CATEGORY reference #1 (first duplicate)
		 * Filter: false (no match - this is an insertion)
		 * Expected: Builder starts with clean state
		 * New values: priority=100, group=10000
		 */
		builder.setOrUpdateReference(
			CATEGORY,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> {
				assertNull(rb.getAttribute(CATEGORY_PRIORITY));
				assertTrue(rb.getGroup().isEmpty());
				rb.setAttribute(CATEGORY_PRIORITY, 100L);
				rb.setGroup(STORE, 10000);
				assertEquals(100L, rb.getAttribute(CATEGORY_PRIORITY, Long.class));
				assertEquals(10000, rb.getGroup().orElseThrow().getPrimaryKey());
			}
		);

		/*
		 * Test 3: Insert new CATEGORY reference #1 (second duplicate)
		 * Filter: false (no match - this is an insertion)
		 * Expected: Builder starts with clean state
		 * New values: priority=200, group=20000
		 */
		builder.setOrUpdateReference(
			CATEGORY,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> {
				assertNull(rb.getAttribute(CATEGORY_PRIORITY));
				assertTrue(rb.getGroup().isEmpty());
				rb.setAttribute(CATEGORY_PRIORITY, 200L);
				rb.setGroup(STORE, 20000);
				assertEquals(200L, rb.getAttribute(CATEGORY_PRIORITY, Long.class));
				assertEquals(20000, rb.getGroup().orElseThrow().getPrimaryKey());
			}
		);

		/*
		 * Test 4: Insert new CATEGORY reference #1 (third duplicate)
		 * Filter: false (no match - this is an insertion)
		 * Expected: Builder starts with clean state
		 * New values: priority=110, group=11000
		 */
		builder.setOrUpdateReference(
			CATEGORY,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> {
				assertNull(rb.getAttribute(CATEGORY_PRIORITY));
				assertTrue(rb.getGroup().isEmpty());
				rb.setAttribute(CATEGORY_PRIORITY, 110L);
				rb.setGroup(STORE, 11000);
				assertEquals(110L, rb.getAttribute(CATEGORY_PRIORITY, Long.class));
				assertEquals(11000, rb.getGroup().orElseThrow().getPrimaryKey());
			}
		);

		/*
		 * Test 5: Update CATEGORY reference with priority=200
		 * Filter: priority==200 (matches the reference inserted in Test 3)
		 * Expected: Builder contains existing data from that insertion (priority=200, group=20000)
		 * New values: priority=210, group=21000
		 */
		builder.setOrUpdateReference(
			CATEGORY,
			1,
			ref -> ref.getAttribute(CATEGORY_PRIORITY, Long.class) == 200L,
			rb -> {
				assertEquals(200L, rb.getAttribute(CATEGORY_PRIORITY, Long.class));
				assertEquals(20000, rb.getGroup().orElseThrow().getPrimaryKey());
				rb.setAttribute(CATEGORY_PRIORITY, 210L);
				rb.setGroup(STORE, 21000);
				assertEquals(210L, rb.getAttribute(CATEGORY_PRIORITY, Long.class));
				assertEquals(21000, rb.getGroup().orElseThrow().getPrimaryKey());
			}
		);

		/*
		 * Test 6: Update CATEGORY reference with priority=110
		 * Filter: priority==110 (matches the reference inserted in Test 4)
		 * Expected: Builder contains existing data from that insertion (priority=110, group=11000)
		 * New values: priority=120, group=12000
		 */
		builder.setOrUpdateReference(
			CATEGORY,
			1,
			ref -> ref.getAttribute(CATEGORY_PRIORITY, Long.class) == 110L,
			rb -> {
				assertEquals(110L, rb.getAttribute(CATEGORY_PRIORITY, Long.class));
				assertEquals(11000, rb.getGroup().orElseThrow().getPrimaryKey());
				rb.setAttribute(CATEGORY_PRIORITY, 120L);
				rb.setGroup(STORE, 12000);
				assertEquals(120L, rb.getAttribute(CATEGORY_PRIORITY, Long.class));
				assertEquals(12000, rb.getGroup().orElseThrow().getPrimaryKey());
			}
		);

		/*
		 * Verify final state:
		 * - BRAND reference #1: priority=20, group=2000
		 * - CATEGORY reference #1 (3 duplicates):
		 *   1) priority=100, group=10000 (Test 2 insertion)
		 *   2) priority=210, group=21000 (Test 3 → Test 5 update chain)
		 *   3) priority=120, group=12000 (Test 4 → Test 6 update chain)
		 */
		final Entity builtInstance = builder.toInstance();

		// Verify BRAND reference
		final ReferenceContract brandReference = builtInstance.getReference(BRAND, 1).orElseThrow();
		assertEquals(20L, brandReference.getAttribute(BRAND_PRIORITY, Long.class));
		assertEquals(2000, brandReference.getGroup().orElseThrow().getPrimaryKey());

		// Verify CATEGORY references
		final List<ReferenceContract> categoryReferences = builtInstance.getReferences(CATEGORY, 1);
		assertEquals(3, categoryReferences.size());

		final Set<Long> categoryPriorities = categoryReferences
			.stream()
			.map(r -> r.getAttribute(CATEGORY_PRIORITY, Long.class))
			.collect(Collectors.toSet());
		assertTrue(categoryPriorities.contains(100L));
		assertTrue(categoryPriorities.contains(120L));
		assertTrue(categoryPriorities.contains(210L));

		final Set<Integer> categoryGroups = categoryReferences
			.stream()
			.map(r -> r.getGroup().orElseThrow().getPrimaryKey())
			.collect(Collectors.toSet());
		assertEquals(3, categoryGroups.size());
		assertTrue(categoryGroups.contains(10000));
		assertTrue(categoryGroups.contains(12000));
		assertTrue(categoryGroups.contains(21000));
	}

	@Test
	@DisplayName("updates multiple matching references using predicate")
	void shouldUpdateMultipleReferencesByPredicate() {
		final String targetEntityType = "supplier";
		final String attributeLoc = "loc";
		final String attributePriority = "priority";

		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE, r -> {
					r.withAttribute(attributePriority, Integer.class, AttributeSchemaEditor::nullable);
					r.withAttribute(attributeLoc, String.class, AttributeSchemaEditor::localized);
				}
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		// seed references: two brands and one different ref name
		builder.setReference(
			Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE, 1,
			rb -> rb.setAttribute(attributePriority, 1)
		);
		builder.setReference(
			Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE, 2,
			rb -> rb.setAttribute(attributePriority, 2)
		);
		builder.setReference(targetEntityType, targetEntityType, Cardinality.ZERO_OR_ONE, 5);

		// update only brand references to set localized attribute
		builder.updateReferences(
			ref -> Entities.BRAND.equals(ref.getReferenceName()),
			refb -> refb.setAttribute(attributeLoc, Locale.ENGLISH, "EN")
		);

		// both brand refs should now have localized attribute while supplier remains untouched
		assertEquals(2, builder.getReferences(Entities.BRAND).size());
		for (ReferenceContract rc : builder.getReferences(Entities.BRAND)) {
			assertEquals("EN", rc.getAttribute(attributeLoc, Locale.ENGLISH));
		}
		assertTrue(builder.getReference(targetEntityType, 5).isPresent());

		final ReferenceContract newReferenceWithImplicitSchema = builder.getReference(targetEntityType, 5)
		                                                                .orElseThrow();
		assertNotNull(newReferenceWithImplicitSchema);
		assertThrows(
			AttributeNotFoundException.class,
			() -> newReferenceWithImplicitSchema.getAttribute(attributeLoc, Locale.ENGLISH)
		);
	}

	@Test
	@DisplayName("mutate with RemoveAssociatedDataMutation removes associated data")
	void shouldMutateWithRemoveAssociatedDataMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withAssociatedData(MANUAL, String.class)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setAssociatedData(MANUAL, "User Manual");
		assertEquals("User Manual", builder.getAssociatedData(MANUAL));

		builder.mutate(new RemoveAssociatedDataMutation(new AssociatedDataKey(MANUAL)));

		assertNull(builder.getAssociatedData(MANUAL));
	}

	@Test
	@DisplayName("mutate with UpsertAssociatedDataMutation upserts associated data")
	void shouldMutateWithUpsertAssociatedDataMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withAssociatedData(MANUAL, String.class, AssociatedDataSchemaEditor::localized)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.mutate(
            new UpsertAssociatedDataMutation(
                new AssociatedDataKey(MANUAL, Locale.ENGLISH),
			"English Manual"
		    )
        );

		assertEquals("English Manual", builder.getAssociatedData(MANUAL, Locale.ENGLISH));
	}

	@Test
	@DisplayName("mutate with ApplyDeltaAttributeMutation applies delta to numeric attribute")
	void shouldMutateWithApplyDeltaAttributeMutation() {
        final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
            CATALOG_SCHEMA,
            PRODUCT_SCHEMA
        )
            .withAttribute("quantity", Integer.class)
            .toInstance();

        final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
        builder.setAttribute("quantity", 100);

        builder.mutate(
            new ApplyDeltaAttributeMutation<>(
                new AttributeKey("quantity"),
                10
            )
        );

        assertEquals(110, builder.getAttribute("quantity"));
	}

	@Test
	@DisplayName("mutate with RemoveAttributeMutation removes attribute")
	void shouldMutateWithRemoveAttributeMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withAttribute(NAME, String.class, AttributeSchemaEditor::localized)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setAttribute(NAME, Locale.ENGLISH, "Product Name");
		assertEquals("Product Name", builder.getAttribute(NAME, Locale.ENGLISH));

        builder.mutate(
            new RemoveAttributeMutation(
                new AttributeKey(NAME, Locale.ENGLISH)
            )
        );

		assertNull(builder.getAttribute(NAME, Locale.ENGLISH));
	}

	@Test
	@DisplayName("mutate with UpsertAttributeMutation upserts attribute")
	void shouldMutateWithUpsertAttributeMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withAttribute("code", String.class)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
        builder.mutate(
            new UpsertAttributeMutation(
                new AttributeKey("code"),
                "PROD-001"
            )
        );

		assertEquals("PROD-001", builder.getAttribute("code"));
	}

	@Test
	@DisplayName("mutate with RemoveParentMutation removes parent")
	void shouldMutateWithRemoveParentMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withHierarchy()
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setParent(42);
		assertTrue(builder.getParentEntity().isPresent());

		builder.mutate(new RemoveParentMutation());

		assertTrue(builder.getParentEntity().isEmpty());
	}

	@Test
	@DisplayName("mutate with SetParentMutation sets parent")
	void shouldMutateWithSetParentMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withHierarchy()
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.mutate(new SetParentMutation(99));

		assertTrue(builder.getParentEntity().isPresent());
		assertEquals(99, builder.getParentEntity().orElseThrow().getPrimaryKey());
	}

	@Test
	@DisplayName("mutate with RemovePriceMutation removes price")
	void shouldMutateWithRemovePriceMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withPrice()
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		final Currency usd = Currency.getInstance("USD");
		builder.setPrice(1, "basic", usd, new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("30.00"), true);
		assertTrue(builder.getPrice(1, "basic", usd).isPresent());

        builder.mutate(
            new RemovePriceMutation(
                new PriceKey(1, "basic", usd)
            )
        );

		assertTrue(builder.getPrice(1, "basic", usd).isEmpty());
	}

	@Test
	@DisplayName("mutate with SetPriceInnerRecordHandlingMutation sets price inner record handling")
	void shouldMutateWithSetPriceInnerRecordHandlingMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withPrice()
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.mutate(new SetPriceInnerRecordHandlingMutation(PriceInnerRecordHandling.SUM));

		assertEquals(PriceInnerRecordHandling.SUM, builder.getPriceInnerRecordHandling());
	}

	@Test
	@DisplayName("mutate with UpsertPriceMutation upserts price")
	void shouldMutateWithUpsertPriceMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withPrice()
			.toInstance();

        final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
        final Currency eur = Currency.getInstance("EUR");
        builder.mutate(
            new UpsertPriceMutation(
                new PriceKey(2, "wholesale", eur),
                null,
                new BigDecimal("50.00"),
                new BigDecimal("10.00"),
                new BigDecimal("55.00"),
                null,
                true
            )
        );

		assertTrue(builder.getPrice(2, "wholesale", eur).isPresent());
		assertEquals(new BigDecimal("50.00"), builder.getPrice(2, "wholesale", eur).orElseThrow().priceWithoutTax());
	}

	@Test
	@DisplayName("mutate with InsertReferenceMutation inserts reference")
	void shouldMutateWithInsertReferenceMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(BRAND, BRAND, Cardinality.ZERO_OR_MORE, r -> {})
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
        builder.mutate(
            new InsertReferenceMutation(
                new ReferenceKey(BRAND, 5),
                Cardinality.ZERO_OR_MORE,
                BRAND
            )
        );

		assertTrue(builder.getReference(BRAND, 5).isPresent());
	}

	@Test
	@DisplayName("mutate with ReferenceAttributeMutation modifies reference attribute")
	void shouldMutateWithReferenceAttributeMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_MORE,
				r -> r.withAttribute(BRAND_PRIORITY, Long.class, AttributeSchemaEditor::nullable)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setReference(BRAND, 10);

        builder.mutate(
            new ReferenceAttributeMutation(
                new ReferenceKey(BRAND, 10),
                new UpsertAttributeMutation(new AttributeKey(BRAND_PRIORITY), 100L)
            )
        );

		final ReferenceContract ref = builder.getReference(BRAND, 10).orElseThrow();
		assertEquals(100L, ref.getAttribute(BRAND_PRIORITY, Long.class));
	}

	@Test
	@DisplayName("mutate with RemoveReferenceGroupMutation removes reference group")
	void shouldMutateWithRemoveReferenceGroupMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_MORE,
				r -> r.withGroupType(GROUP)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setReference(BRAND, 15, rb -> rb.setGroup(GROUP, 20));
		assertTrue(builder.getReference(BRAND, 15).orElseThrow().getGroup().isPresent());

		builder.mutate(
            new RemoveReferenceGroupMutation(
    			new ReferenceKey(BRAND, 15)
	    	)
        );

		assertTrue(builder.getReference(BRAND, 15).orElseThrow().getGroup().isEmpty());
	}

	@Test
	@DisplayName("mutate with RemoveReferenceMutation removes reference")
	void shouldMutateWithRemoveReferenceMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(BRAND, BRAND, Cardinality.ZERO_OR_MORE, r -> {})
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setReference(BRAND, 25);
		assertTrue(builder.getReference(BRAND, 25).isPresent());

		builder.mutate(
            new RemoveReferenceMutation(
			    new ReferenceKey(BRAND, 25)
		    )
        );

		assertTrue(builder.getReference(BRAND, 25).isEmpty());
	}

	/**
	 * Reference mutations on a new entity describe its final rows.
	 */
	@Nested
	@DisplayName("Pending reference lifetimes")
	class PendingReferenceLifetimeTest {

		/**
		 * Cancels a draft's insert and attribute edit while still creating the new entity.
		 */
		@Test
		@DisplayName("Creates a new entity with no reference mutations after removing its draft reference")
		void shouldCreateEntityWithoutReferenceMutationsWhenDraftRowIsRemoved() {
			final EntitySchemaContract schema = new InternalEntitySchemaBuilder(CATALOG_SCHEMA, PRODUCT_SCHEMA)
				.withReferenceToEntity(BRAND, BRAND, Cardinality.ZERO_OR_MORE,
					ref -> ref.withAttribute(BRAND_PRIORITY, Integer.class))
				.toInstance();
			final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
			final ReferenceKey key = new ReferenceKey(BRAND, 25, -1);
			builder.mutateReference(new InsertReferenceMutation(key, Cardinality.ZERO_OR_MORE, BRAND));
			builder.mutateReference(
				new ReferenceAttributeMutation(key, new UpsertAttributeMutation(BRAND_PRIORITY, 1))
			);
			builder.mutateReference(new RemoveReferenceMutation(key));

			assertTrue(builder.getReferences().isEmpty());
			assertTrue(builder.toMutation().orElseThrow().getLocalMutations().isEmpty());
		}
	}

	@Test
	@DisplayName("mutate with SetReferenceGroupMutation sets reference group")
	void shouldMutateWithSetReferenceGroupMutation() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_MORE,
				r -> r.withGroupType(GROUP)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setReference(BRAND, 30);
		assertTrue(builder.getReference(BRAND, 30).orElseThrow().getGroup().isEmpty());

        builder.mutate(
            new SetReferenceGroupMutation(
                new ReferenceKey(BRAND, 30),
                GROUP,
                50
            )
        );

		final ReferenceContract ref = builder.getReference(BRAND, 30).orElseThrow();
		assertTrue(ref.getGroup().isPresent());
		assertEquals(50, ref.getGroup().orElseThrow().getPrimaryKey());
	}

	@Test
	@DisplayName("mutate with SetEntityScopeMutation sets entity scope")
	void shouldMutateWithSetEntityScopeMutation() {
		final InitialEntityBuilder builder = new InitialEntityBuilder("product");
		assertEquals(Scope.LIVE, builder.getScope());

		builder.mutate(new SetEntityScopeMutation(Scope.ARCHIVED));

		assertEquals(Scope.ARCHIVED, builder.getScope());
	}

	@Test
	@DisplayName("updates only references satisfying complex predicate")
	void shouldUpdateOnlySelectedReferences() {
		final String attributePriority = "priority";
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE, r -> r.withAttribute(attributePriority, Integer.class, AttributeSchemaEditor::nullable)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		builder.setReference(
			Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE, 1,
			rb -> rb.setAttribute(attributePriority, 1)
		);
		builder.setReference(
			Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE, 2,
			rb -> rb.setAttribute(attributePriority, 2)
		);
		builder.setReference(
			Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE, 3,
			rb -> rb.setAttribute(attributePriority, 3)
		);

		// update only those with priority >= 2
		builder.updateReferences(
			ref -> Entities.BRAND.equals(ref.getReferenceName()) && ref.getAttribute(
				attributePriority, Integer.class) >= 2,
			refb -> refb.setAttribute(attributePriority, 100)
		);

		assertEquals(
			100,
			builder.getReference(new ReferenceKey(Entities.BRAND, 2))
			       .orElseThrow()
			       .getAttribute(attributePriority, Integer.class)
			       .intValue()
		);
		assertEquals(
			100,
			builder.getReference(new ReferenceKey(Entities.BRAND, 3))
			       .orElseThrow()
			       .getAttribute(attributePriority, Integer.class)
			       .intValue()
		);
		assertEquals(
			1,
			builder.getReference(new ReferenceKey(Entities.BRAND, 1))
			       .orElseThrow()
			       .getAttribute(attributePriority, Integer.class)
			       .intValue()
		);
	}

	@Test
	@DisplayName("removeReference(ReferenceKey) removes only uniquely identified reference; throws on unknown internal PK when duplicates; no-op when key not known")
	void shouldRemoveReferenceOnlyWhenUniquelyIdentifiedOrThrowOnUnknownInternalPk() {
		final InitialEntityBuilder builder = prepareBuilderWithStoreBrandGroupReferences();

		// remove single non-conflicting reference - should succeed
		assertFalse(builder.getReference(STORE, 1).isEmpty());
		builder.removeReference(new ReferenceKey(STORE, 1));
		assertTrue(builder.getReference(STORE, 1).isEmpty(), "Reference STORE, 1 should be removed");

		// remove one of the duplicates - should succeed when using internal PK
		final List<ReferenceContract> duplicates = builder.getReferences(new ReferenceKey(BRAND, 1));
		assertEquals(2, duplicates.size(), "Expected two duplicates before removals");

		final int firstInternalPk = duplicates.get(0).getReferenceKey().internalPrimaryKey();
		final int secondInternalPk = duplicates.get(1).getReferenceKey().internalPrimaryKey();
		assertNotEquals(firstInternalPk, secondInternalPk, "Internal PKs of duplicates must differ");

		// unknown internal PK (0) with duplicates -> expect exception and no change
		assertThrows(
			ReferenceAllowsDuplicatesException.class,
			() -> builder.removeReference(new ReferenceKey(BRAND, 1)),
			"Should throw when trying to remove by key with unknown internal PK while duplicates exist"
		);
		assertEquals(
			2, builder.getReferences(new ReferenceKey(BRAND, 1)).size(), "State must remain unchanged after exception");

		// non-existent key -> no-op
		builder.removeReference(new ReferenceKey(BRAND, 2));
		assertEquals(
			2, builder.getReferences(new ReferenceKey(BRAND, 1)).size(),
			"No change expected when removing non-existent key"
		);

		// remove one of the duplicates using its internal PK -> should succeed and leave single reference
		builder.removeReference(new ReferenceKey(BRAND, 1, firstInternalPk));
		final List<ReferenceContract> remaining = builder.getReferences(new ReferenceKey(BRAND, 1));
		assertEquals(1, remaining.size(), "Exactly one reference should remain after targeted removal");
		assertEquals(
			secondInternalPk,
			remaining.getFirst().getReferenceKey().internalPrimaryKey(),
			"Remaining reference should match the other internal PK"
		);

		// Remove one of three GROUP references using internal PK
		final List<ReferenceContract> groupRefs = builder.getReferences(new ReferenceKey(GROUP, 1));
		assertEquals(3, groupRefs.size(), "Expected three GROUP references initially");
		final int firstGroupInternalPk = groupRefs.getFirst().getReferenceKey().internalPrimaryKey();

		builder.removeReference(new ReferenceKey(GROUP, 1, firstGroupInternalPk));
		final List<ReferenceContract> remainingGroups = builder.getReferences(new ReferenceKey(GROUP, 1));
		assertEquals(2, remainingGroups.size(), "Two GROUP references should remain after removal");
		assertFalse(
			remainingGroups.stream()
			               .anyMatch(r -> r.getReferenceKey().internalPrimaryKey() == firstGroupInternalPk),
			"Removed reference should not be present"
		);

		// Single-get should still throw due to remaining duplicates
		assertThrows(
			ReferenceAllowsDuplicatesException.class,
			() -> builder.getReference(GROUP, 1),
			"Single-get should still throw with remaining duplicates"
		);
	}

	@Test
	@DisplayName("removeReferences(name, id) removes all references for unique and duplicate cases")
	void shouldRemoveReferencesByNameAndReferencedIdInAllCases() {
		final InitialEntityBuilder builder = prepareBuilderWithStoreBrandGroupReferences();

		// STORE: single occurrence -> remove all by name+id
		assertTrue(builder.getReference(STORE, 1).isPresent());
		builder.removeReferences(STORE, 1);
		assertTrue(builder.getReference(STORE, 1).isEmpty());
		assertEquals(0, builder.getReferences(new ReferenceKey(STORE, 1)).size());

		// BRAND: two duplicates -> remove all by name+id
		assertEquals(2, builder.getReferences(new ReferenceKey(BRAND, 1)).size());
		builder.removeReferences(BRAND, 1);
		assertTrue(builder.getReference(BRAND, 1).isEmpty());
		assertEquals(0, builder.getReferences(new ReferenceKey(BRAND, 1)).size());

		// GROUP: three duplicates -> remove all by name+id
		assertEquals(3, builder.getReferences(new ReferenceKey(GROUP, 1)).size());
		builder.removeReferences(GROUP, 1);
		assertTrue(builder.getReference(GROUP, 1).isEmpty());
		assertEquals(0, builder.getReferences(new ReferenceKey(GROUP, 1)).size());
	}

	@Test
	@DisplayName("removeReferences(name) removes all references for the given name regardless of id and duplicates")
	void shouldRemoveAllReferencesByNameRegardlessOfId() {
		final InitialEntityBuilder builder = prepareBuilderWithStoreBrandGroupReferences();

		// initial state checks
		assertTrue(builder.getReference(STORE, 1).isPresent());
		assertEquals(2, builder.getReferences(new ReferenceKey(BRAND, 1)).size());
		assertEquals(3, builder.getReferences(new ReferenceKey(GROUP, 1)).size());

		// remove all BRAND references by name
		builder.removeReferences(BRAND);
		assertTrue(builder.getReference(BRAND, 1).isEmpty(), "All BRAND references should be removed");
		assertEquals(0, builder.getReferences(new ReferenceKey(BRAND, 1)).size());
		// other references should remain
		assertTrue(builder.getReference(STORE, 1).isPresent(), "STORE should remain after removing BRAND");
		assertEquals(3, builder.getReferences(new ReferenceKey(GROUP, 1)).size(), "GROUP should remain");

		// remove all GROUP references by name
		builder.removeReferences(GROUP);
		assertTrue(builder.getReference(GROUP, 1).isEmpty(), "All GROUP references should be removed");
		assertEquals(0, builder.getReferences(new ReferenceKey(GROUP, 1)).size());
		// STORE should still remain
		assertTrue(builder.getReference(STORE, 1).isPresent(), "STORE should still remain");

		// finally remove STORE by name
		builder.removeReferences(STORE);
		assertTrue(builder.getReference(STORE, 1).isEmpty(), "STORE should be removed as well");
	}

	@Test
	@DisplayName("removeReferences(predicate) removes exactly one reference by internal id for each name")
	void shouldRemoveExactlyOneReferenceByInternalIdUsingPredicate() {
		final InitialEntityBuilder builder = prepareBuilderWithStoreBrandGroupReferences();

		// STORE: single occurrence -> remove exactly this one by internal id
		final List<ReferenceContract> storeRefsBefore = builder.getReferences(new ReferenceKey(STORE, 1));
		assertEquals(1, storeRefsBefore.size(), "Expected single STORE reference initially");
		final int storeInternalPk = storeRefsBefore.getFirst().getReferenceKey().internalPrimaryKey();
		builder.removeReferences(
			ref -> STORE.equals(ref.getReferenceName()) &&
				ref.getReferenceKey().internalPrimaryKey() == storeInternalPk
		);
		assertEquals(
			0,
			builder.getReferences(new ReferenceKey(STORE, 1)).size(),
			"STORE reference should be fully removed"
		);
		assertTrue(
			builder.getReference(STORE, 1).isEmpty(),
			"Single-get should return empty for STORE after removal"
		);

		// BRAND: two duplicates -> remove exactly one by internal id
		final List<ReferenceContract> brandRefsBefore = builder.getReferences(new ReferenceKey(BRAND, 1));
		assertEquals(2, brandRefsBefore.size(), "Expected two BRAND references initially");
		final int brandInternalPkToRemove = brandRefsBefore.get(0).getReferenceKey().internalPrimaryKey();
		final int brandInternalPkToRemain = brandRefsBefore.get(1).getReferenceKey().internalPrimaryKey();
		assertNotEquals(
			brandInternalPkToRemove, brandInternalPkToRemain,
			"Internal PKs of BRAND duplicates must differ"
		);
		builder.removeReferences(
			ref -> BRAND.equals(ref.getReferenceName()) &&
				ref.getReferenceKey().internalPrimaryKey() == brandInternalPkToRemove
		);
		final List<ReferenceContract> brandRefsAfter = builder.getReferences(new ReferenceKey(BRAND, 1));
		assertEquals(1, brandRefsAfter.size(), "Exactly one BRAND reference should remain");
		assertEquals(
			brandInternalPkToRemain,
			brandRefsAfter.getFirst().getReferenceKey().internalPrimaryKey(),
			"Remaining BRAND reference should be the other internal PK"
		);

		// GROUP: three duplicates -> remove exactly one by internal id
		final List<ReferenceContract> groupRefsBefore = builder.getReferences(new ReferenceKey(GROUP, 1));
		assertEquals(3, groupRefsBefore.size(), "Expected three GROUP references initially");
		final int groupInternalPkToRemove = groupRefsBefore.getFirst().getReferenceKey().internalPrimaryKey();
		builder.removeReferences(
			ref -> GROUP.equals(ref.getReferenceName()) &&
				ref.getReferenceKey().internalPrimaryKey() == groupInternalPkToRemove
		);
		final List<ReferenceContract> groupRefsAfter = builder.getReferences(new ReferenceKey(GROUP, 1));
		assertEquals(2, groupRefsAfter.size(), "Two GROUP references should remain after removal");
		assertFalse(
			groupRefsAfter.stream().anyMatch(
				r -> r.getReferenceKey().internalPrimaryKey() == groupInternalPkToRemove
			), "Removed GROUP reference should not be present"
		);
		// Single-get should still throw due to remaining duplicates
		assertThrows(
			ReferenceAllowsDuplicatesException.class,
			() -> builder.getReference(GROUP, 1),
			"Single-get should still throw with remaining GROUP duplicates"
		);
	}

	@Test
	@DisplayName("gradually promote reference cardinality from unique to duplicates")
	void shouldGraduallyPromoteReferenceCardinality() {
		// default evolution strategy is ALLOW all
		final InitialEntityBuilder builder = new InitialEntityBuilder("product", 100);
		builder.setReference(BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1);
		assertTrue(builder.getReference(new ReferenceKey(BRAND, 1)).isPresent());
		assertCardinality(Cardinality.ZERO_OR_ONE, builder, new ReferenceKey(BRAND, 1));

		// promote to ZERO_OR_MORE
		builder.setReference(BRAND, 2);
		assertTrue(builder.getReference(new ReferenceKey(BRAND, 1)).isPresent());
		assertCardinality(Cardinality.ZERO_OR_MORE, builder, new ReferenceKey(BRAND, 1));

		// fail to promote to ZERO_OR_MORE_WITH_DUPLICATES - no representative attribute can be set this way
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setOrUpdateReference(
				BRAND,
				2,
				io.evitadb.utils.Functions.alwaysFalse(),
				Functions.noOpConsumer()
			)
		);

		/* cannot change referenced entity type this way */
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setOrUpdateReference(
				BRAND,
				"differentEntityType",
				Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				2,
				io.evitadb.utils.Functions.alwaysFalse(),
				Functions.noOpConsumer()
			)
		);

		/* cannot change cardinality this way */
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setOrUpdateReference(
				BRAND,
				BRAND,
				Cardinality.ONE_OR_MORE,
				2,
				io.evitadb.utils.Functions.alwaysFalse(),
				Functions.noOpConsumer()
			)
		);
		assertNotNull(builder.getReference(new ReferenceKey(BRAND, 1)));
		assertCardinality(Cardinality.ZERO_OR_MORE, builder, new ReferenceKey(BRAND, 1));

		// add another reference
		builder.setOrUpdateReference(
			BRAND,
			3,
			io.evitadb.utils.Functions.alwaysFalse(),
			Functions.noOpConsumer()
		);

		checkCollectionBrands(builder.getReferences(BRAND), 1, 2, 3);
		checkCollectionBrands(builder.toInstance().getReferences(BRAND), 1, 2, 3);
	}

	@Test
	@DisplayName("allows adding new definitions when evolution is allowed")
	void shouldAllowAddingNewDefinitions() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(EvolutionMode.values())
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		// add parent
		builder.setParent(1);
		// add attribute
		builder.setAttribute("code", "X");
		// add localized attribute
		builder.setAttribute("loc", Locale.ENGLISH, "EN");
		builder.setAttribute("loc", Locale.FRENCH, "FR");
		// add associated data
		builder.setAssociatedData("manual", Locale.ENGLISH, "Manual EN");
		// add reference with attribute
		builder.setReference(
			BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1,
			whichIs -> whichIs.setAttribute("priority", 1)
		);
		// automatically elevate cardinality to ZERO_OR_MORE
		builder.setReference(
			BRAND, 2,
			whichIs -> whichIs.setAttribute("priority", 2)
		);
		// set price inner record handling
		builder.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM);
		// add price
		builder.setPrice(1, "basic", Currency.getInstance("USD"), new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("30.00"), true);

		// assert everything is present
		assertEquals(1, builder.getParentEntity().orElseThrow().getPrimaryKeyOrThrowException());
		assertEquals("X", builder.getAttribute("code"));
		assertEquals("EN", builder.getAttribute("loc", Locale.ENGLISH));
		assertEquals("FR", builder.getAttribute("loc", Locale.FRENCH));
		assertEquals("Manual EN", builder.getAssociatedData("manual", Locale.ENGLISH));
		assertEquals(2, builder.getReferences(BRAND).size());
		assertEquals(1, builder.getReference(BRAND, 1).orElseThrow().getAttribute("priority", Integer.class).intValue());
		assertEquals(2, builder.getReference(BRAND, 2).orElseThrow().getAttribute("priority", Integer.class).intValue());
		assertEquals(PriceInnerRecordHandling.SUM, builder.getPriceInnerRecordHandling());
		assertEquals(1, builder.getPrices().size());
		assertNotNull(builder.getPrice(new PriceKey(1, "basic", Currency.getInstance("USD"))).orElseThrow());

		// assert everything is present in the built entity
		final Entity entity = builder.toInstance();
		assertEquals(1, entity.getParentEntity().orElseThrow().getPrimaryKeyOrThrowException());
		assertEquals("X", entity.getAttribute("code"));
		assertEquals("EN", entity.getAttribute("loc", Locale.ENGLISH));
		assertEquals("FR", entity.getAttribute("loc", Locale.FRENCH));
		assertEquals("Manual EN", entity.getAssociatedData("manual", Locale.ENGLISH));
		assertEquals(2, entity.getReferences(BRAND).size());
		assertEquals(1, entity.getReference(BRAND, 1).orElseThrow().getAttribute("priority", Integer.class).intValue());
		assertEquals(2, entity.getReference(BRAND, 2).orElseThrow().getAttribute("priority", Integer.class).intValue());
		assertEquals(PriceInnerRecordHandling.SUM, entity.getPriceInnerRecordHandling());
		assertEquals(1, entity.getPrices().size());
		assertNotNull(entity.getPrice(new PriceKey(1, "basic", Currency.getInstance("USD"))).orElseThrow());
	}

	@Test
	@DisplayName("keeps reference attribute schema consistent across references")
	void shouldKeepAttributeSchemaConsistentOverMultipleReferences() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(EvolutionMode.values())
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);
		// add reference with attribute
		builder.setReference(
			BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1,
			whichIs -> whichIs.setAttribute("priority", 1)
		);
		// attempt to set attribute as localized should fail
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setReference(
				BRAND, 2,
				whichIs -> whichIs.setAttribute("priority", Locale.ENGLISH, 2)
			)
		);
		// attempt to set attribute as different type should fail
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setReference(
				BRAND, 2,
				whichIs -> whichIs.setAttribute("priority", "2")
			)
		);
	}

	@Test
	@DisplayName("throws when providing external primary key but schema requires generated PK")
	void shouldDenyExternalPrimaryKey() {

		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaStrictly()
			.withGeneratedPrimaryKey()
			.toInstance();

		assertThrows(
			InvalidMutationException.class,
			() -> new InitialEntityBuilder(schema, 1)
		);
	}

	@Test
	@DisplayName("throws when using generated primary key but schema requires external PK")
	void shouldDenyGeneratedPrimaryKey() {

		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaStrictly()
			.withoutGeneratedPrimaryKey()
			.toInstance();

		assertThrows(
			InvalidMutationException.class,
			() -> new InitialEntityBuilder(schema)
		);
	}

	@Test
	@DisplayName("denies adding attributes when schema disallows attribute evolution")
	void shouldDenyAddingAttributes() {

		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(
				EvolutionMode.ADAPT_PRIMARY_KEY_GENERATION,
				EvolutionMode.ADDING_REFERENCES
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setAttribute("code", "X")
		);
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setReference(
				BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1,
				whichIs -> whichIs.setAttribute("priority", 1)
			)
		);
	}

	@Test
	@DisplayName("denies adding associated data when schema disallows evolution")
	void shouldDenyAddingAssociatedData() {

		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(
				EvolutionMode.ADAPT_PRIMARY_KEY_GENERATION
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setAssociatedData("key", "value")
		);
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setAssociatedData("key", Locale.ENGLISH, "value")
		);
	}

	@Test
	@DisplayName("denies using non-configured locale for attributes and associated data")
	void shouldDenyAddingLanguage() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(
				EvolutionMode.ADAPT_PRIMARY_KEY_GENERATION,
				EvolutionMode.ADDING_REFERENCES,
				EvolutionMode.ADDING_ATTRIBUTES,
				EvolutionMode.ADDING_ASSOCIATED_DATA
			)
			.withLocale(Locale.ENGLISH)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		// this should work - adding data in existing language
		builder.setAttribute("code", Locale.ENGLISH, "X");
		builder.setAssociatedData("whatever", Locale.ENGLISH, "X");
		// this should fail - adding data in non-supported language
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setAttribute("code", Locale.GERMAN, "X")
		);
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setAssociatedData("whatever", Locale.GERMAN, "X")
		);
		// this should work - adding data in existing language
		builder.setReference(
			BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1,
			whichIs -> whichIs.setAttribute("priority", Locale.ENGLISH, 1)
		);
		// this should fail - adding data in non-supported language
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setReference(
				BRAND, BRAND, Cardinality.ZERO_OR_ONE, 2,
				whichIs -> whichIs.setAttribute("priority", Locale.GERMAN, 1)
			)
		);
	}

	@Test
	@DisplayName("denies setting parent when schema disallows hierarchy changes")
	void shouldDenyAddingParent() {

		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(
				EvolutionMode.ADAPT_PRIMARY_KEY_GENERATION
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setParent(1)
		);
	}

	@Test
	@DisplayName("denies adding prices and handling when schema disallows prices")
	void shouldDenyAddingPrice() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(
				EvolutionMode.ADAPT_PRIMARY_KEY_GENERATION
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM)
		);
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setPrice(
				1, "basic", Currency.getInstance("USD"),
				new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("30.00"), true
			)
		);
	}

	@Test
	@DisplayName("denies price in a non-allowed currency")
	void shouldDenyAddingPriceCurrency() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(
				EvolutionMode.ADAPT_PRIMARY_KEY_GENERATION
			)
			.withPriceInCurrency(DataGenerator.CURRENCY_CZK)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		// adding price in allowed currency should work
		builder.setPrice(
			1, "basic", DataGenerator.CURRENCY_CZK,
			new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("30.00"), true
		);
		// adding price in non-allowed currency should fail
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setPrice(
				1, "basic", Currency.getInstance("USD"),
				new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("30.00"), true
			)
		);
	}

	@Test
	@DisplayName("denies adding references when schema disallows references")
	void shouldDenyAddingReference() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(
				EvolutionMode.ADAPT_PRIMARY_KEY_GENERATION
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setReference(BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1)
		);
	}

	@Test
	@DisplayName("denies elevating reference cardinality when schema disallows")
	void shouldDenyElevatingCardinality() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(
				EvolutionMode.ADAPT_PRIMARY_KEY_GENERATION,
				EvolutionMode.ADDING_REFERENCES
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		builder.setReference(BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1);

		assertThrows(
			InvalidMutationException.class,
			() -> builder.setReference(BRAND, 2)
		);
	}

	@Test
	@DisplayName("fails to insert duplicate reference with identical representative attribute value")
	void failToInsertDuplicatedReferenceSharingRepresentativeAttributeValues() {
		final String ATTRIBUTE_COUNTRY = InitialEntityBuilderTest.ATTRIBUTE_COUNTRY;
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaStrictly()
			.withReferenceTo(
				BRAND, BRAND, Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				ref -> ref
					.indexedForFiltering()
					.withAttribute(
						ATTRIBUTE_COUNTRY,
						String.class,
						thatIs -> thatIs.filterable().representative()
					)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		builder.setOrUpdateReference(
			BRAND,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> rb.setAttribute(ATTRIBUTE_COUNTRY, "CZ")
		);
		// different ATTRIBUTE_COUNTRY is ok
		builder.setOrUpdateReference(
			BRAND,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> rb.setAttribute(ATTRIBUTE_COUNTRY, "DE")
		);
		// creating another reference with same ATTRIBUTE_COUNTRY should fail
		assertThrows(
			InvalidMutationException.class,
			() -> builder.setOrUpdateReference(
				BRAND,
				1,
				io.evitadb.utils.Functions.alwaysFalse(),
				rb -> rb.setAttribute(ATTRIBUTE_COUNTRY, "CZ")
			)
		);

		final Collection<ReferenceContract> references = builder.toInstance().getReferences(BRAND);
		assertEquals(2, references.size());
	}

	@Test
	@DisplayName("allows reusing freed representative values in duplicated references")
	void allowReusingFreedRepresentativeAssociatedValuesInDuplicatedReference() {
		final String ATTRIBUTE_COUNTRY = InitialEntityBuilderTest.ATTRIBUTE_COUNTRY;
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaStrictly()
			.withReferenceTo(
				BRAND, BRAND, Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				ref -> ref
					.indexedForFiltering()
					.withAttribute(
						ATTRIBUTE_COUNTRY,
						String.class,
						thatIs -> thatIs.filterable().representative()
					)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema, 1);
		builder.setOrUpdateReference(
			BRAND,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> rb.setAttribute(ATTRIBUTE_COUNTRY, "CZ")
		);
		// different ATTRIBUTE_COUNTRY is ok
		builder.setOrUpdateReference(
			BRAND,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> rb.setAttribute(ATTRIBUTE_COUNTRY, "DE")
		);
		// now, we free DE and change it to FR
		builder.setOrUpdateReference(
			BRAND,
			1,
			ref -> "DE".equals(ref.getAttribute(ATTRIBUTE_COUNTRY)),
			rb -> rb.setAttribute(ATTRIBUTE_COUNTRY, "FR")
		);
		// then we can reuse DE
		builder.setOrUpdateReference(
			BRAND,
			1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> rb.setAttribute(ATTRIBUTE_COUNTRY, "DE")
		);

		final Collection<ReferenceContract> references = builder.toInstance().getReferences(BRAND);
		assertEquals(3, references.size());
	}

	private static void checkCollectionBrands(Collection<ReferenceContract> references, int... expectedPks) {
		assertEquals(expectedPks.length, references.size());

		int i = 0;
		for (ReferenceContract ref : references) {
			assertEquals(expectedPks[i++], ref.getReferencedPrimaryKey());
		}
	}

	@Test
	@DisplayName("updateReference(name, id, consumer) updates existing reference and does nothing when reference not found")
	void shouldUpdateExistingReferenceOrDoNothingWhenNotFound() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_ONE,
				ref -> ref.withAttribute(
					BRAND_PRIORITY, Long.class,
					thatIs -> thatIs.nullable().representative()
				)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);

		// attempt to update non-existent reference -> no change
		builder.updateReference(BRAND, 1, rb -> rb.setAttribute(BRAND_PRIORITY, 100L));
		assertTrue(builder.getReference(BRAND, 1).isEmpty(), "Reference should not exist");
		assertEquals(0, builder.getReferences(BRAND).size());

		// create reference
		builder.setReference(BRAND, 1, rb -> rb.setAttribute(BRAND_PRIORITY, 10L));
		assertTrue(builder.getReference(BRAND, 1).isPresent());
		assertEquals(10L, builder.getReference(BRAND, 1).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));

		// update existing reference -> should modify
		builder.updateReference(BRAND, 1, rb -> rb.setAttribute(BRAND_PRIORITY, 20L));
		assertEquals(20L, builder.getReference(BRAND, 1).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));

		// verify final state
		final Entity entity = builder.toInstance();
		assertEquals(1, entity.getReferences(BRAND).size());
		assertEquals(20L, entity.getReference(BRAND, 1).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));

		// attempt to update different reference id -> no change
		builder.updateReference(BRAND, 2, rb -> rb.setAttribute(BRAND_PRIORITY, 30L));
		assertEquals(1, builder.getReferences(BRAND).size(), "No new reference should be created");
		assertEquals(20L, builder.getReference(BRAND, 1).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));
	}

	@Test
	@DisplayName("updateReference(name, entityType, cardinality, id, consumer) updates existing reference and does nothing when reference not found")
	void shouldUpdateExistingReferenceWithCardinalityOrDoNothingWhenNotFound() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.verifySchemaButAllow(EvolutionMode.values())
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);

		// attempt to update non-existent reference -> no change
		builder.updateReference(
			BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1,
			rb -> rb.setAttribute(BRAND_PRIORITY, 100L)
		);
		assertTrue(builder.getReference(BRAND, 1).isEmpty(), "Reference should not exist");
		assertEquals(0, builder.getReferences(BRAND).size());

		// create reference
		builder.setReference(
			BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1,
			rb -> rb.setAttribute(BRAND_PRIORITY, 10L)
		);
		assertTrue(builder.getReference(BRAND, 1).isPresent());
		assertEquals(10L, builder.getReference(BRAND, 1).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));

		// update existing reference -> should modify
		builder.updateReference(
			BRAND, BRAND, Cardinality.ZERO_OR_ONE, 1,
			rb -> rb.setAttribute(BRAND_PRIORITY, 25L)
		);
		assertEquals(25L, builder.getReference(BRAND, 1).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));

		// verify final state
		final Entity entity = builder.toInstance();
		assertEquals(1, entity.getReferences(BRAND).size());
		assertEquals(25L, entity.getReference(BRAND, 1).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));

		// attempt to update different reference id -> no change
		builder.updateReference(
			BRAND, BRAND, Cardinality.ZERO_OR_ONE, 2,
			rb -> rb.setAttribute(BRAND_PRIORITY, 30L)
		);
		assertEquals(1, builder.getReferences(BRAND).size(), "No new reference should be created");
		assertEquals(25L, builder.getReference(BRAND, 1).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));
	}

	@Test
	@DisplayName("updateReference methods work correctly with multiple references of same type")
	void shouldUpdateOnlyTargetedReferenceAmongMultiple() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_MORE,
				ref -> ref.withAttribute(
					BRAND_PRIORITY, Long.class,
					thatIs -> thatIs.nullable().representative()
				)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);

		// create multiple references
		builder.setReference(BRAND, 1, rb -> rb.setAttribute(BRAND_PRIORITY, 10L));
		builder.setReference(BRAND, 2, rb -> rb.setAttribute(BRAND_PRIORITY, 20L));
		builder.setReference(BRAND, 3, rb -> rb.setAttribute(BRAND_PRIORITY, 30L));

		assertEquals(3, builder.getReferences(BRAND).size());

		// update only reference 2
		builder.updateReference(BRAND, 2, rb -> rb.setAttribute(BRAND_PRIORITY, 200L));

		// verify only reference 2 was modified
		assertEquals(10L, builder.getReference(BRAND, 1).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));
		assertEquals(200L, builder.getReference(BRAND, 2).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));
		assertEquals(30L, builder.getReference(BRAND, 3).orElseThrow().getAttribute(BRAND_PRIORITY, Long.class));

		// attempt to update non-existent reference 4 -> no change
		builder.updateReference(BRAND, 4, rb -> rb.setAttribute(BRAND_PRIORITY, 400L));
		assertEquals(3, builder.getReferences(BRAND).size(), "No new reference should be created");
	}

	@Test
	@DisplayName("updateReference methods respect duplicates with ZERO_OR_MORE_WITH_DUPLICATES")
	void shouldUpdateCorrectDuplicateReferenceWhenMultipleSameIdExist() {
		final EntitySchemaContract schema = new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA,
			PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				ref -> ref.withAttribute(
					BRAND_PRIORITY, Long.class,
					thatIs -> thatIs.nullable().representative()
				).withAttribute(
					ATTRIBUTE_COUNTRY, String.class,
					AttributeSchemaEditor::representative
				)
			)
			.toInstance();

		final InitialEntityBuilder builder = new InitialEntityBuilder(schema);

		// create multiple duplicate references with same id but different attributes
		builder.setOrUpdateReference(
			BRAND, 1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> {
				rb.setAttribute(BRAND_PRIORITY, 10L);
				rb.setAttribute(ATTRIBUTE_COUNTRY, "CZ");
			}
		);
		builder.setOrUpdateReference(
			BRAND, 1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> {
				rb.setAttribute(BRAND_PRIORITY, 20L);
				rb.setAttribute(ATTRIBUTE_COUNTRY, "DE");
			}
		);
		builder.setOrUpdateReference(
			BRAND, 1,
			io.evitadb.utils.Functions.alwaysFalse(),
			rb -> {
				rb.setAttribute(BRAND_PRIORITY, 30L);
				rb.setAttribute(ATTRIBUTE_COUNTRY, "FR");
			}
		);

		assertEquals(3, builder.getReferences(new ReferenceKey(BRAND, 1)).size());

		// updateReference with just id cannot distinguish between duplicates - must throw exception
		assertThrows(
			ReferenceAllowsDuplicatesException.class,
			() -> builder.updateReference(BRAND, 1, rb -> rb.setAttribute(BRAND_PRIORITY, 11L))
		);
	}
}
