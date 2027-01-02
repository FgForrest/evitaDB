/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.api.requestResponse.mutation.conflict;

import io.evitadb.api.exception.ConflictingCatalogCommutativeMutationException;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.dataType.IntegerNumberRange;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import io.evitadb.utils.NamingConvention;
import java.util.Currency;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.SCHEMA;

/**
 * Tests for all conflict key record types: equality, hashCode, and toString verification.
 *
 * @author Jan Novotny (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@DisplayName("Conflict keys")
@Tag(CONTRACT)
@Tag(SCHEMA)
class ConflictKeyTest implements EvitaTestSupport {

	@Nested
	@DisplayName("CatalogConflictKey")
	class CatalogConflictKeyTest {

		@Test
		@DisplayName("should be equal for same catalog name")
		void shouldBeEqualForSameCatalogName() {
			final CatalogConflictKey key1 = new CatalogConflictKey("testCatalog");
			final CatalogConflictKey key2 = new CatalogConflictKey("testCatalog");

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should not be equal for different catalog names")
		void shouldNotBeEqualForDifferentCatalogNames() {
			final CatalogConflictKey key1 = new CatalogConflictKey("catalog1");
			final CatalogConflictKey key2 = new CatalogConflictKey("catalog2");

			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final CatalogConflictKey key = new CatalogConflictKey("testCatalog");

			assertTrue(key.toString().contains("testCatalog"));
		}
	}

	@Nested
	@DisplayName("Claiming an introduced catalog name")
	class IntroducedCatalogNameTest {

		@Test
		@DisplayName("should claim the name in every naming convention")
		void shouldClaimEveryConvention() {
			final Set<ConflictKey> keys = CatalogConflictKey
				.forIntroducedCatalogName("reportsArchive")
				.collect(Collectors.toSet());

			// catalog names are unique convention-wide, so a key set narrower than this would let two creates whose
			// names differ only in convention run concurrently and both pass a uniqueness check neither could see
			for (final String variant : NamingConvention.generate("reportsArchive").values()) {
				assertTrue(
					keys.contains(new CatalogConflictKey(variant)),
					"Introducing `reportsArchive` must claim its `" + variant + "` form too, but claimed: " + keys
				);
			}
		}

		@Test
		@DisplayName("should claim the raw name even when no convention reproduces it")
		void shouldClaimTheRawNameEvenWhenNoConventionReproducesIt() {
			// `ClassifierUtils` admits this name and none of the five conventions generates it back; a variant-only
			// claim would therefore stop intersecting every catalog-scoped mutation, which keys the literal name
			final String awkward = "Reports_Archive";
			assertFalse(
				NamingConvention.generate(awkward).containsValue(awkward),
				"This test is pointless unless the name really is absent from its own variants."
			);

			final Set<ConflictKey> keys = CatalogConflictKey
				.forIntroducedCatalogName(awkward)
				.collect(Collectors.toSet());

			assertTrue(
				keys.contains(new CatalogConflictKey(awkward)),
				"The literal name must be claimed alongside the variants, or widening trades one race for another."
			);
		}

		@Test
		@DisplayName("should make convention-colliding introductions conflict with each other")
		void shouldMakeConventionCollidingIntroductionsConflict() {
			// the defect this exists to close: a create of `reportsArchive` and a swap into `reports_archive` name
			// the same catalog as far as uniqueness is concerned, so their claims have to overlap
			final Set<ConflictKey> creating = CatalogConflictKey
				.forIntroducedCatalogName("reportsArchive")
				.collect(Collectors.toSet());
			final Set<ConflictKey> swapping = CatalogConflictKey
				.forIntroducedCatalogName("reports_archive")
				.collect(Collectors.toSet());

			assertTrue(
				creating.stream().anyMatch(swapping::contains),
				"Two operations introducing names that collide by convention must share a key, or nothing " +
					"serialises them: " + creating + " vs " + swapping
			);
		}

		@Test
		@DisplayName("should not claim names of unrelated catalogs")
		void shouldNotClaimUnrelatedNames() {
			final Set<ConflictKey> keys = CatalogConflictKey
				.forIntroducedCatalogName("reportsArchive")
				.collect(Collectors.toSet());

			assertFalse(
				keys.contains(new CatalogConflictKey("orders")),
				"Widening must stay within the name's own conventions, or it serialises unrelated work: " + keys
			);
		}
	}

	@Nested
	@DisplayName("CollectionConflictKey")
	class CollectionConflictKeyTest {

		@Test
		@DisplayName("should be equal for same entity type")
		void shouldBeEqualForSameEntityType() {
			final CollectionConflictKey key1 = new CollectionConflictKey("Product");
			final CollectionConflictKey key2 = new CollectionConflictKey("Product");

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should not be equal for different entity types")
		void shouldNotBeEqualForDifferentEntityTypes() {
			final CollectionConflictKey key1 = new CollectionConflictKey("Product");
			final CollectionConflictKey key2 = new CollectionConflictKey("Category");

			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final CollectionConflictKey key = new CollectionConflictKey("Product");

			assertTrue(key.toString().contains("Product"));
		}
	}

	/** Verifies that a naming reservation has no collection identity. */
	@Nested
	@DisplayName("Collection name variant key")
	class CollectionNameVariantConflictKeyTest {

		/** A naming reservation has an independent identity within its convention. */
		@Test
		@DisplayName("The collection scope reports the variant without identifying a collection")
		void shouldReportVariantWhenCollectionIdentityIsAbsent() {
			final ConflictKey key = new CollectionNameVariantConflictKey(NamingConvention.CAMEL_CASE, "product");
			assertNull(key.entityType());
			assertNull(key.parentConflictKey());
			assertEquals(ConflictScope.COLLECTION, key.conflictScope());
			assertTrue(key.toString().contains("product"));
			assertNotEquals(new CollectionNameVariantConflictKey(NamingConvention.SNAKE_CASE, "product"), key);
			assertNotEquals(new CollectionConflictKey("product"), key);
		}
	}

	@Nested
	@DisplayName("EntitySchemaConflictKey")
	class EntitySchemaConflictKeyTest {

		@Test
		@DisplayName("should be equal for same entity type")
		void shouldBeEqualForSameEntityType() {
			final EntitySchemaConflictKey key1 = new EntitySchemaConflictKey("Product");
			final EntitySchemaConflictKey key2 = new EntitySchemaConflictKey("Product");

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should not be equal for different entity types")
		void shouldNotBeEqualForDifferentEntityTypes() {
			final EntitySchemaConflictKey key1 = new EntitySchemaConflictKey("Product");
			final EntitySchemaConflictKey key2 = new EntitySchemaConflictKey("Category");

			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("should stay distinct from the collection key of the same entity type")
		void shouldNotBeEqualToCollectionConflictKeyOfSameEntityType() {
			// an entity write emits keys contained by the collection key, never the schema key, so collapsing the two
			// would make every entity write of the source conflict with a reflection created from it
			final ConflictKey schemaKey = new EntitySchemaConflictKey("Product");
			final ConflictKey collectionKey = new CollectionConflictKey("Product");

			assertNotEquals(schemaKey, collectionKey);
			assertNotEquals(collectionKey, schemaKey);
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final EntitySchemaConflictKey key = new EntitySchemaConflictKey("Product");

			assertEquals("schema of entity collection `Product`", key.toString());
		}
	}

	@Nested
	@DisplayName("EntityConflictKey")
	class EntityConflictKeyTest {

		@Test
		@DisplayName("should be equal for same entity type and primary key")
		void shouldBeEqualForSameEntityTypeAndPrimaryKey() {
			final EntityConflictKey key1 = new EntityConflictKey("Product", 1);
			final EntityConflictKey key2 = new EntityConflictKey("Product", 1);

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should not be equal for different primary keys")
		void shouldNotBeEqualForDifferentPrimaryKeys() {
			final EntityConflictKey key1 = new EntityConflictKey("Product", 1);
			final EntityConflictKey key2 = new EntityConflictKey("Product", 2);

			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final EntityConflictKey key = new EntityConflictKey("Product", 42);
			final String str = key.toString();

			assertTrue(str.contains("Product"));
			assertTrue(str.contains("42"));
		}
	}

	@Nested
	@DisplayName("EntityResidualConflictKey")
	class EntityResidualConflictKeyTest {

		@Test
		@DisplayName("should be equal for same entity type and primary key")
		void shouldBeEqualForSameEntityTypeAndPrimaryKey() {
			final EntityResidualConflictKey key1 = new EntityResidualConflictKey("Product", 1);
			final EntityResidualConflictKey key2 = new EntityResidualConflictKey("Product", 1);

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should not be equal for different primary keys")
		void shouldNotBeEqualForDifferentPrimaryKeys() {
			final EntityResidualConflictKey key1 = new EntityResidualConflictKey("Product", 1);
			final EntityResidualConflictKey key2 = new EntityResidualConflictKey("Product", 2);

			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("should not be equal to the full entity key it is contained by")
		void shouldNotBeEqualToFullEntityKey() {
			final EntityResidualConflictKey residual = new EntityResidualConflictKey("Product", 1);
			final EntityConflictKey full = new EntityConflictKey("Product", 1);

			assertNotEquals(residual, full);
			assertNotEquals(full, residual);
		}

		@Test
		@DisplayName("should map to the ENTITY scope, same as the full entity key")
		void shouldMapToEntityScope() {
			assertEquals(ConflictScope.ENTITY, new EntityResidualConflictKey("Product", 1).conflictScope());
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final EntityResidualConflictKey key = new EntityResidualConflictKey("Product", 42);
			final String str = key.toString();

			assertTrue(str.contains("Product"));
			assertTrue(str.contains("42"));
		}
	}

	@Nested
	@DisplayName("AttributeConflictKey")
	class AttributeConflictKeyTest {

		@Test
		@DisplayName("should be equal for same components")
		void shouldBeEqualForSameComponents() {
			final AttributeConflictKey key1 = new AttributeConflictKey("Product", 1, "name");
			final AttributeConflictKey key2 = new AttributeConflictKey("Product", 1, "name");

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should not be equal for different attribute names")
		void shouldNotBeEqualForDifferentAttributeNames() {
			final AttributeConflictKey key1 = new AttributeConflictKey("Product", 1, "name");
			final AttributeConflictKey key2 = new AttributeConflictKey("Product", 1, "code");

			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final AttributeConflictKey key = new AttributeConflictKey("Product", 1, "name");
			final String str = key.toString();

			assertTrue(str.contains("name"));
			assertTrue(str.contains("Product"));
		}
	}

	@Nested
	@DisplayName("ReferenceConflictKey")
	class ReferenceConflictKeyTest {

		@Test
		@DisplayName("should be equal for same components")
		void shouldBeEqualForSameComponents() {
			final ReferenceConflictKey key1 = new ReferenceConflictKey("Product", 1, "brand", 10);
			final ReferenceConflictKey key2 = new ReferenceConflictKey("Product", 1, "brand", 10);

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should not be equal for different reference primary keys")
		void shouldNotBeEqualForDifferentReferencePrimaryKeys() {
			final ReferenceConflictKey key1 = new ReferenceConflictKey("Product", 1, "brand", 10);
			final ReferenceConflictKey key2 = new ReferenceConflictKey("Product", 1, "brand", 20);

			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final ReferenceConflictKey key = new ReferenceConflictKey("Product", 1, "brand", 10);
			final String str = key.toString();

			assertTrue(str.contains("brand"));
			assertTrue(str.contains("10"));
			assertTrue(str.contains("Product"));
		}
	}

	/**
	 * Verifies the identity and diagnostics of the upper-cardinality claim.
	 */
	@Nested
	@DisplayName("Reference cardinality conflict keys")
	class ReferenceCardinalityKeys {

		/**
		 * Checks the coordinates used to identify a limited reference.
		 */
		@Test
		@DisplayName("Uses the collection, entity ID and reference name for equality")
		void shouldMatchWhenAllCoordinatesAreEqual() {
			final ReferenceCardinalityConflictKey key = new ReferenceCardinalityConflictKey("brand", 42, "products");
			final ReferenceCardinalityConflictKey equal = new ReferenceCardinalityConflictKey("brand", 42, "products");
			assertEquals(key, equal);
			assertEquals(key.hashCode(), equal.hashCode());
			assertNotEquals(key, new ReferenceCardinalityConflictKey("category", 42, "products"));
			assertNotEquals(key, new ReferenceCardinalityConflictKey("brand", 43, "products"));
			assertNotEquals(key, new ReferenceCardinalityConflictKey("brand", 42, "suppliers"));
		}

		/**
		 * Checks that the conflict describes the limited reference and its owner.
		 */
		@Test
		@DisplayName("Identifies the limited reference in conflict diagnostics")
		void shouldDescribeReferenceWhenReportingConflict() {
			final ReferenceCardinalityConflictKey key = new ReferenceCardinalityConflictKey("brand", 42, "products");
			final String description = key.toString();
			assertAll(
				() -> assertTrue(description.contains("brand")),
				() -> assertTrue(description.contains("42")),
				() -> assertTrue(description.contains("products")),
				() -> assertNull(key.parentConflictKey())
			);
		}
	}

	@Nested
	@DisplayName("ReferenceAttributeConflictKey")
	class ReferenceAttributeConflictKeyTest {

		@Test
		@DisplayName("should be equal for same components")
		void shouldBeEqualForSameComponents() {
			final ReferenceAttributeConflictKey key1 = new ReferenceAttributeConflictKey(
				"Product", 1, "brand", 10, "priority"
			);
			final ReferenceAttributeConflictKey key2 = new ReferenceAttributeConflictKey(
				"Product", 1, "brand", 10, "priority"
			);

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final ReferenceAttributeConflictKey key = new ReferenceAttributeConflictKey(
				"Product", 1, "brand", 10, "priority"
			);
			final String str = key.toString();

			assertTrue(str.contains("brand"));
			assertTrue(str.contains("priority"));
			assertTrue(str.contains("Product"));
		}
	}

	@Nested
	@DisplayName("PriceConflictKey")
	class PriceConflictKeyTest {

		@Test
		@DisplayName("should be equal for same components")
		void shouldBeEqualForSameComponents() {
			final PriceConflictKey key1 = new PriceConflictKey(
				"Product", 1, 100, Currency.getInstance("USD"), "basic"
			);
			final PriceConflictKey key2 = new PriceConflictKey(
				"Product", 1, 100, Currency.getInstance("USD"), "basic"
			);

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should not be equal for different currencies")
		void shouldNotBeEqualForDifferentCurrencies() {
			final PriceConflictKey key1 = new PriceConflictKey(
				"Product", 1, 100, Currency.getInstance("USD"), "basic"
			);
			final PriceConflictKey key2 = new PriceConflictKey(
				"Product", 1, 100, Currency.getInstance("EUR"), "basic"
			);

			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("should include priceList in toString")
		void shouldIncludePriceListInToString() {
			final PriceConflictKey key = new PriceConflictKey(
				"Product", 1, 100, Currency.getInstance("USD"), "basic"
			);
			final String str = key.toString();

			assertTrue(str.contains("basic"), "toString should contain priceList value");
			assertTrue(str.contains("USD"));
			assertTrue(str.contains("Product"));
		}
	}

	@Nested
	@DisplayName("HierarchyConflictKey")
	class HierarchyConflictKeyTest {

		@Test
		@DisplayName("should be equal for same components")
		void shouldBeEqualForSameComponents() {
			final HierarchyConflictKey key1 = new HierarchyConflictKey("Category", 5);
			final HierarchyConflictKey key2 = new HierarchyConflictKey("Category", 5);

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final HierarchyConflictKey key = new HierarchyConflictKey("Category", 5);
			final String str = key.toString();

			assertTrue(str.contains("hierarchy"));
			assertTrue(str.contains("Category"));
			assertTrue(str.contains("5"));
		}
	}

	@Nested
	@DisplayName("AssociatedDataConflictKey")
	class AssociatedDataConflictKeyTest {

		@Test
		@DisplayName("should be equal for same components")
		void shouldBeEqualForSameComponents() {
			final AssociatedDataConflictKey key1 = new AssociatedDataConflictKey("Product", 1, "description");
			final AssociatedDataConflictKey key2 = new AssociatedDataConflictKey("Product", 1, "description");

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final AssociatedDataConflictKey key = new AssociatedDataConflictKey("Product", 1, "description");
			final String str = key.toString();

			assertTrue(str.contains("description"));
			assertTrue(str.contains("Product"));
		}
	}

	@Nested
	@DisplayName("PriceInnerRecordHandlingStrategyConflictKey")
	class PriceInnerRecordHandlingStrategyConflictKeyTest {

		@Test
		@DisplayName("should be equal for same components")
		void shouldBeEqualForSameComponents() {
			final PriceInnerRecordHandlingStrategyConflictKey key1 =
				new PriceInnerRecordHandlingStrategyConflictKey("Product", 1);
			final PriceInnerRecordHandlingStrategyConflictKey key2 =
				new PriceInnerRecordHandlingStrategyConflictKey("Product", 1);

			assertEquals(key1, key2);
			assertEquals(key1.hashCode(), key2.hashCode());
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final PriceInnerRecordHandlingStrategyConflictKey key =
				new PriceInnerRecordHandlingStrategyConflictKey("Product", 1);
			final String str = key.toString();

			assertTrue(str.contains("price inner record handling"));
			assertTrue(str.contains("Product"));
		}
	}

	@Nested
	@DisplayName("AttributeDeltaConflictKey")
	class AttributeDeltaConflictKeyTest {

		@Test
		@DisplayName("should aggregate numbers using sum")
		void shouldAggregateNumbersUsingSum() {
			final AttributeDeltaConflictKey key = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, null, false
			);

			final Number result = key.aggregate(3, 7);

			assertEquals(10, result.intValue());
		}

		@Test
		@DisplayName("should not be constrained to range when allowedRange is null")
		void shouldNotBeConstrainedWhenRangeIsNull() {
			final AttributeDeltaConflictKey key = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, null, false
			);

			assertFalse(key.isConstrainedToRange());
		}

		@Test
		@DisplayName("should be constrained to range when allowedRange is present")
		void shouldBeConstrainedWhenRangeIsPresent() {
			final AttributeDeltaConflictKey key = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, IntegerNumberRange.between(0, 100), false
			);

			assertTrue(key.isConstrainedToRange());
		}

		@Test
		@DisplayName("should pass range check when value is within range")
		void shouldPassRangeCheckWhenWithinRange() {
			final AttributeDeltaConflictKey key = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, IntegerNumberRange.between(0, 100), false
			);

			assertDoesNotThrow(() -> key.assertInAllowedRange("catalog", 1L, 50));
		}

		@Test
		@DisplayName("should throw when value is outside allowed range")
		void shouldThrowWhenValueIsOutsideRange() {
			final AttributeDeltaConflictKey key = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, IntegerNumberRange.between(0, 100), false
			);

			assertThrows(
				ConflictingCatalogCommutativeMutationException.class,
				() -> key.assertInAllowedRange("catalog", 1L, 200)
			);
		}

		@Test
		@DisplayName("custom equals includes deltaValue and allowedRange")
		void customEqualsIncludesDeltaValueAndAllowedRange() {
			final AttributeDeltaConflictKey key1 = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, null, false
			);
			final AttributeDeltaConflictKey key2 = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 10, null, false
			);

			// Different deltaValue means not equal
			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("custom equals distinguishes sharedSurface")
		void customEqualsDistinguishesSharedSurface() {
			final AttributeDeltaConflictKey carvedOut = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, null, false
			);
			final AttributeDeltaConflictKey sharedSurface = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, null, true
			);

			assertNotEquals(carvedOut, sharedSurface);
		}

		@Test
		@DisplayName("aggregation key groups deltas that differ only in value or range")
		void aggregationKeyGroupsDeltasByAttribute() {
			// the aggregation key deliberately drops deltaValue and allowedRange so that concurrent deltas
			// on the same attribute accumulate into a single running total; equals()/hashCode() stay
			// delta-sensitive for per-transaction key sets and the conflict ring buffer
			final AttributeDeltaConflictKey key1 = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, null, false
			);
			final AttributeDeltaConflictKey key2 = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 10, IntegerNumberRange.between(0, 100), false
			);
			final AttributeDeltaConflictKey differentAttribute = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("weight"), 5, null, false
			);

			assertEquals(key1.aggregationKey(), key2.aggregationKey());
			assertEquals(key1.aggregationKey().hashCode(), key2.aggregationKey().hashCode());
			assertNotEquals(key1.aggregationKey(), differentAttribute.aggregationKey());
			// hashCode is now consistent with the delta-sensitive equals: identical keys share a hash
			assertEquals(
				key1.hashCode(),
				new AttributeDeltaConflictKey("Product", 1, new AttributeKey("quantity"), 5, null, false).hashCode()
			);
		}

		@Test
		@DisplayName("aggregation key groups deltas that differ only in sharedSurface")
		void aggregationKeyGroupsDeltasRegardlessOfSharedSurface() {
			// a carved-out delta and a shared-surface delta on the same attribute must still accumulate into
			// a single running total: the carve-out decision is an emission-time classification, not a
			// distinct accumulation slot
			final AttributeDeltaConflictKey carvedOut = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, null, false
			);
			final AttributeDeltaConflictKey sharedSurface = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 10, null, true
			);

			assertEquals(carvedOut.aggregationKey(), sharedSurface.aggregationKey());
			assertEquals(carvedOut.aggregationKey().hashCode(), sharedSurface.aggregationKey().hashCode());
		}

		@Test
		@DisplayName("aggregation key rejects an unresolved (null) primary key as a programming error")
		void aggregationKeyRequiresResolvedPrimaryKey() {
			// the commit-time accumulation slot must be keyed by a resolved primary key; a generated key is
			// assigned during upsert before the mutation is read back from the WAL, so a null primary key
			// here would collapse every concurrently-created entity into one slot and is rejected fail-fast
			final AttributeDeltaConflictKey unresolved = new AttributeDeltaConflictKey(
				"Product", null, new AttributeKey("quantity"), 5, IntegerNumberRange.between(0, 100), false
			);
			assertThrows(GenericEvitaInternalError.class, unresolved::aggregationKey);
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final AttributeDeltaConflictKey key = new AttributeDeltaConflictKey(
				"Product", 1, new AttributeKey("quantity"), 5, null, false
			);
			final String str = key.toString();

			assertTrue(str.contains("quantity"));
			assertTrue(str.contains("Product"));
		}
	}

	@Nested
	@DisplayName("ReferenceAttributeDeltaConflictKey")
	class ReferenceAttributeDeltaConflictKeyTest {

		@Test
		@DisplayName("should aggregate numbers using sum")
		void shouldAggregateNumbersUsingSum() {
			final ReferenceAttributeDeltaConflictKey key = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
			);

			final Number result = key.aggregate(3, 7);

			assertEquals(10, result.intValue());
		}

		@Test
		@DisplayName("should not be constrained to range when allowedRange is null")
		void shouldNotBeConstrainedWhenRangeIsNull() {
			final ReferenceAttributeDeltaConflictKey key = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
			);

			assertFalse(key.isConstrainedToRange());
		}

		@Test
		@DisplayName("should throw when value is outside allowed range")
		void shouldThrowWhenValueIsOutsideRange() {
			final ReferenceAttributeDeltaConflictKey key = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5,
				IntegerNumberRange.between(0, 100), false
			);

			assertThrows(
				ConflictingCatalogCommutativeMutationException.class,
				() -> key.assertInAllowedRange("catalog", 1L, 200)
			);
		}

		@Test
		@DisplayName("should be constrained to range when allowedRange is present")
		void shouldBeConstrainedWhenRangePresent() {
			final ReferenceAttributeDeltaConflictKey key = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5,
				IntegerNumberRange.between(0, 100), false
			);

			assertTrue(key.isConstrainedToRange());
		}

		@Test
		@DisplayName("should not throw when value is within allowed range")
		void shouldNotThrowWhenValueWithinRange() {
			final ReferenceAttributeDeltaConflictKey key = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5,
				IntegerNumberRange.between(0, 100), false
			);

			assertDoesNotThrow(() -> key.assertInAllowedRange("catalog", 1L, 50));
		}

		@Test
		@DisplayName("custom equals includes deltaValue and allowedRange")
		void customEqualsIncludesDeltaValueAndAllowedRange() {
			final ReferenceAttributeDeltaConflictKey key1 = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
			);
			final ReferenceAttributeDeltaConflictKey key2 = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 10, null, false
			);

			assertNotEquals(key1, key2);
		}

		@Test
		@DisplayName("custom equals distinguishes sharedSurface")
		void customEqualsDistinguishesSharedSurface() {
			final ReferenceAttributeDeltaConflictKey carvedOut = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
			);
			final ReferenceAttributeDeltaConflictKey sharedSurface = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, true
			);

			assertNotEquals(carvedOut, sharedSurface);
		}

		@Test
		@DisplayName("aggregation key groups reference-attribute deltas that differ only in value or range")
		void aggregationKeyGroupsDeltasByReferenceAttribute() {
			final ReferenceAttributeDeltaConflictKey key1 = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
			);
			final ReferenceAttributeDeltaConflictKey key2 = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 10,
				IntegerNumberRange.between(0, 100), false
			);
			final ReferenceAttributeDeltaConflictKey differentReference = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 20), new AttributeKey("priority"), 5, null, false
			);

			assertEquals(key1.aggregationKey(), key2.aggregationKey());
			assertEquals(key1.aggregationKey().hashCode(), key2.aggregationKey().hashCode());
			assertNotEquals(key1.aggregationKey(), differentReference.aggregationKey());
			assertEquals(
				key1.hashCode(),
				new ReferenceAttributeDeltaConflictKey(
					"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
				).hashCode()
			);
		}

		@Test
		@DisplayName("aggregation key groups reference-attribute deltas that differ only in sharedSurface")
		void aggregationKeyGroupsDeltasRegardlessOfSharedSurface() {
			final ReferenceAttributeDeltaConflictKey carvedOut = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
			);
			final ReferenceAttributeDeltaConflictKey sharedSurface = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 10, null, true
			);

			assertEquals(carvedOut.aggregationKey(), sharedSurface.aggregationKey());
			assertEquals(carvedOut.aggregationKey().hashCode(), sharedSurface.aggregationKey().hashCode());
		}

		@Test
		@DisplayName("aggregation key rejects an unresolved (null) primary key as a programming error")
		void aggregationKeyRequiresResolvedPrimaryKey() {
			// same invariant as the plain attribute delta: accumulation demands a resolved primary key, so a
			// null one (never produced once the mutation is read back from the WAL) fails fast
			final ReferenceAttributeDeltaConflictKey unresolved = new ReferenceAttributeDeltaConflictKey(
				"Product", null, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5,
				IntegerNumberRange.between(0, 100), false
			);
			assertThrows(GenericEvitaInternalError.class, unresolved::aggregationKey);
		}

		@Test
		@DisplayName("should produce readable toString")
		void shouldProduceReadableToString() {
			final ReferenceAttributeDeltaConflictKey key = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
			);
			final String str = key.toString();

			assertTrue(str.contains("brand"));
			assertTrue(str.contains("priority"));
			assertTrue(str.contains("Product"));
		}
	}

	@Nested
	@DisplayName("ConflictPolicy")
	class ConflictPolicyTest {

		@Test
		@DisplayName("should expose exactly the four coarse scopes")
		void shouldExposeOnlyCoarseScopes() {
			assertEquals(4, ConflictPolicy.values().length);
			assertArrayEquals(
				new ConflictPolicy[] {
					ConflictPolicy.NONE,
					ConflictPolicy.CATALOG,
					ConflictPolicy.COLLECTION,
					ConflictPolicy.ENTITY
				},
				ConflictPolicy.values()
			);
		}
	}

	@Nested
	@DisplayName("parentConflictKey containment chain")
	class ParentConflictKeyTest {

		@Test
		@DisplayName("catalog and collection keys sit at the top of the chain")
		void shouldReturnNullAtTopOfChain() {
			assertNull(new CatalogConflictKey("testCatalog").parentConflictKey());
			assertNull(new CollectionConflictKey("Product").parentConflictKey());
		}

		@Test
		@DisplayName("entity key is contained by its collection")
		void shouldChainEntityToCollection() {
			assertEquals(
				new CollectionConflictKey("Product"),
				new EntityConflictKey("Product", 1).parentConflictKey()
			);
		}

		@Test
		@DisplayName("collection schema key is contained by its collection and terminates there")
		void shouldChainEntitySchemaToCollection() {
			final ConflictKey parent = new EntitySchemaConflictKey("Product").parentConflictKey();

			assertEquals(new CollectionConflictKey("Product"), parent);
			assertNull(parent.parentConflictKey());
		}

		@Test
		@DisplayName("residual key is contained by the full entity key, never equal to a granular key")
		void shouldChainResidualToFullEntity() {
			assertEquals(
				new EntityConflictKey("Product", 1),
				new EntityResidualConflictKey("Product", 1).parentConflictKey()
			);
			// the residual is a sibling of the granular keys, never their ancestor or descendant
			assertNotEquals(
				new AttributeConflictKey("Product", 1, "name"),
				new EntityResidualConflictKey("Product", 1)
			);
		}

		@Test
		@DisplayName("entity-level granular keys are contained by their entity")
		void shouldChainEntityLevelKeysToEntity() {
			final EntityConflictKey expected = new EntityConflictKey("Product", 1);
			assertEquals(expected, new AttributeConflictKey("Product", 1, "name").parentConflictKey());
			assertEquals(expected, new AssociatedDataConflictKey("Product", 1, "gallery").parentConflictKey());
			assertEquals(
				expected,
				new PriceConflictKey("Product", 1, 100, Currency.getInstance("EUR"), "basic").parentConflictKey()
			);
			assertEquals(expected, new PriceInnerRecordHandlingStrategyConflictKey("Product", 1).parentConflictKey());
			assertEquals(expected, new HierarchyConflictKey("Product", 1).parentConflictKey());
			assertEquals(expected, new ReferenceConflictKey("Product", 1, "brand", 10).parentConflictKey());
		}

		@Test
		@DisplayName("reference attribute is contained by its reference")
		void shouldChainReferenceAttributeToReference() {
			assertEquals(
				new ReferenceConflictKey("Product", 1, "brand", 10),
				new ReferenceAttributeConflictKey("Product", 1, "brand", 10, "priority").parentConflictKey()
			);
		}

		@Test
		@DisplayName("attribute key walks up to the collection and terminates")
		void shouldWalkAttributeChainToRoot() {
			ConflictKey key = new AttributeConflictKey("Product", 1, "name");
			key = key.parentConflictKey();
			assertEquals(new EntityConflictKey("Product", 1), key);
			key = key.parentConflictKey();
			assertEquals(new CollectionConflictKey("Product"), key);
			assertNull(key.parentConflictKey());
		}

		@Test
		@DisplayName("reference-attribute key walks reference → entity → collection and terminates")
		void shouldWalkReferenceAttributeChainToRoot() {
			ConflictKey key = new ReferenceAttributeConflictKey("Product", 1, "brand", 10, "priority");
			key = key.parentConflictKey();
			assertEquals(new ReferenceConflictKey("Product", 1, "brand", 10), key);
			key = key.parentConflictKey();
			assertEquals(new EntityConflictKey("Product", 1), key);
			key = key.parentConflictKey();
			assertEquals(new CollectionConflictKey("Product"), key);
			assertNull(key.parentConflictKey());
		}

		@Test
		@DisplayName("attribute delta with known primary key reaches the absolute attribute key when carved out")
		void shouldChainAttributeDeltaToAbsoluteAttribute() {
			final AttributeDeltaConflictKey delta =
				new AttributeDeltaConflictKey("Product", 1, new AttributeKey("stock"), 5, null, false);
			assertEquals(new AttributeConflictKey("Product", 1, "stock"), delta.parentConflictKey());
		}

		@Test
		@DisplayName("attribute delta with known primary key reaches the residual key when on the shared surface")
		void shouldChainSharedSurfaceAttributeDeltaToResidual() {
			final AttributeDeltaConflictKey delta =
				new AttributeDeltaConflictKey("Product", 1, new AttributeKey("stock"), 5, null, true);
			assertEquals(new EntityResidualConflictKey("Product", 1), delta.parentConflictKey());
		}

		@Test
		@DisplayName("attribute delta without primary key falls back to the collection regardless of sharedSurface")
		void shouldChainPklessAttributeDeltaToCollection() {
			final AttributeDeltaConflictKey carvedOut =
				new AttributeDeltaConflictKey("Product", null, new AttributeKey("stock"), 5, null, false);
			assertEquals(new CollectionConflictKey("Product"), carvedOut.parentConflictKey());

			final AttributeDeltaConflictKey sharedSurface =
				new AttributeDeltaConflictKey("Product", null, new AttributeKey("stock"), 5, null, true);
			assertEquals(new CollectionConflictKey("Product"), sharedSurface.parentConflictKey());
		}

		@Test
		@DisplayName("reference-attribute delta with known primary key reaches the absolute reference attribute key when carved out")
		void shouldChainReferenceAttributeDeltaToAbsoluteReferenceAttribute() {
			final ReferenceAttributeDeltaConflictKey delta = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
			);
			assertEquals(
				new ReferenceAttributeConflictKey("Product", 1, "brand", 10, "priority"),
				delta.parentConflictKey()
			);
		}

		@Test
		@DisplayName("reference-attribute delta with known primary key reaches the residual key when on the shared surface")
		void shouldChainSharedSurfaceReferenceAttributeDeltaToResidual() {
			final ReferenceAttributeDeltaConflictKey delta = new ReferenceAttributeDeltaConflictKey(
				"Product", 1, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, true
			);
			assertEquals(new EntityResidualConflictKey("Product", 1), delta.parentConflictKey());
		}

		@Test
		@DisplayName("reference-attribute delta without primary key falls back to the collection regardless of sharedSurface")
		void shouldChainPklessReferenceAttributeDeltaToCollection() {
			final ReferenceAttributeDeltaConflictKey carvedOut = new ReferenceAttributeDeltaConflictKey(
				"Product", null, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, false
			);
			assertEquals(new CollectionConflictKey("Product"), carvedOut.parentConflictKey());

			final ReferenceAttributeDeltaConflictKey sharedSurface = new ReferenceAttributeDeltaConflictKey(
				"Product", null, new ReferenceKey("brand", 10), new AttributeKey("priority"), 5, null, true
			);
			assertEquals(new CollectionConflictKey("Product"), sharedSurface.parentConflictKey());
		}
	}

	@Nested
	@DisplayName("entityType accessor")
	class EntityTypeAccessorTest {

		@Test
		@DisplayName("entity-scoped keys report their entity type")
		void shouldReportEntityTypeForEntityScopedKeys() {
			assertEquals("Product", new EntityConflictKey("Product", 1).entityType());
			assertEquals("Product", new EntityResidualConflictKey("Product", 1).entityType());
			assertEquals("Product", new CollectionConflictKey("Product").entityType());
			assertEquals("Product", new AttributeConflictKey("Product", 1, "name").entityType());
		}

		@Test
		@DisplayName("catalog-wide key reports no entity type")
		void shouldReportNoEntityTypeForCatalogKey() {
			// the catalog-wide key is not bound to any single collection, so it falls back to the null default
			assertNull(new CatalogConflictKey("someCatalog").entityType());
		}
	}
}
