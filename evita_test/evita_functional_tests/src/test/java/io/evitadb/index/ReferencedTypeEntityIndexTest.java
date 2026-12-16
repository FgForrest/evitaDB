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

package io.evitadb.index;

import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.AttributeSchema;
import io.evitadb.core.exception.ReferenceNotIndexedException;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.array.CompositeIntArray;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.attribute.UniqueIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.schema.FulltextAnalyzerSchemaContract;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.utils.AssertionUtils.assertStateAfterCommit;
import static io.evitadb.utils.AssertionUtils.assertStateAfterRollback;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link ReferencedTypeEntityIndex} verifying cardinality-aware primary key tracking,
 * reference lookup operations, filter attribute cardinality, sort attribute no-ops, throwing stub
 * proxy creation, and STM transactional behavior.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@DisplayName("ReferencedTypeEntityIndex")
@Tag(INDEXING)
@Tag(MANAGEMENT)
@Tag(REFERENCE)
class ReferencedTypeEntityIndexTest extends AbstractEntityIndexTest<ReferencedTypeEntityIndex> {

	private static final int INDEX_PK = 1;
	private static final String REFERENCE_NAME = "BRAND";
	private static final String HISTOGRAM_NAME = "priceHistogram";

	@Nonnull
	@Override
	protected ReferencedTypeEntityIndex createInstance() {
		return new ReferencedTypeEntityIndex(
			INDEX_PK,
			ENTITY_TYPE,
			new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.LIVE, REFERENCE_NAME)
		);
	}

	@Override
	protected void insertPk(@Nonnull ReferencedTypeEntityIndex index, int entityPrimaryKey) {
		// use 2-arg variant with a synthetic referenced PK to satisfy the cardinality tracking
		index.insertPrimaryKeyIfMissing(entityPrimaryKey, entityPrimaryKey);
	}

	@Override
	protected void removePk(@Nonnull ReferencedTypeEntityIndex index, int entityPrimaryKey) {
		index.removePrimaryKey(entityPrimaryKey, entityPrimaryKey);
	}

	/**
	 * Creates a non-localized, filterable {@link AttributeSchemaContract} stub for testing.
	 *
	 * @param name the attribute name
	 * @param type the attribute value type
	 * @return a new attribute schema
	 */
	@Nonnull
	private static AttributeSchemaContract createFilterableAttributeSchema(
		@Nonnull String name, @Nonnull Class<? extends Serializable> type
	) {
		return AttributeSchema._internalBuild(
			name, null, null,
			null,
			new Scope[]{Scope.LIVE},
			null,
			null,
			null,
			false, false, false,
			type, null,
			0, ConflictResolutionOverride.INHERITED,
			null,
			FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
			AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
		);
	}

	/**
	 * Tests for basic construction and identity of {@link ReferencedTypeEntityIndex}.
	 */
	@Nested
	@DisplayName("Construction and initialization")
	class ConstructionTest {

		@Test
		@DisplayName("should use REFERENCED_ENTITY_TYPE index type")
		void shouldUseReferencedEntityTypeIndexType() {
			final EntityIndexKey key = ReferencedTypeEntityIndexTest.this.index.getIndexKey();

			assertEquals(EntityIndexType.REFERENCED_ENTITY_TYPE, key.type());
		}

		@Test
		@DisplayName("should return reference name from discriminator")
		void shouldReturnReferenceName() {
			final String referenceName = ReferencedTypeEntityIndexTest.this.index.getReferenceName();

			assertEquals(REFERENCE_NAME, referenceName);
		}

		@Test
		@DisplayName("should have String discriminator in index key")
		void shouldHaveStringDiscriminator() {
			final Serializable discriminator = ReferencedTypeEntityIndexTest.this.index.getIndexKey().discriminator();

			assertInstanceOf(String.class, discriminator);
			assertEquals(REFERENCE_NAME, discriminator);
		}
	}

	/**
	 * Tests that single-arg PK methods throw {@link UnsupportedOperationException}.
	 */
	@Nested
	@DisplayName("Single-arg method guards")
	class SingleArgMethodGuardsTest {

		@Test
		@DisplayName("should throw on single-arg insertPrimaryKeyIfMissing")
		void shouldThrowOnSingleArgInsert() {
			final UnsupportedOperationException ex = assertThrows(
				UnsupportedOperationException.class,
				() -> ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10)
			);

			assertTrue(ex.getMessage().contains("insertPrimaryKeyIfMissing"));
		}

		@Test
		@DisplayName("should throw on single-arg removePrimaryKey")
		void shouldThrowOnSingleArgRemove() {
			final UnsupportedOperationException ex = assertThrows(
				UnsupportedOperationException.class,
				() -> ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(10)
			);

			assertTrue(ex.getMessage().contains("removePrimaryKey"));
		}
	}

	/**
	 * Tests for cardinality-aware primary key tracking via
	 * {@link ReferencedTypeEntityIndex#insertPrimaryKeyIfMissing(int, int)} and
	 * {@link ReferencedTypeEntityIndex#removePrimaryKey(int, int)}.
	 */
	@Nested
	@DisplayName("Primary key cardinality tracking")
	class PrimaryKeyCardinalityTrackingTest {

		@Test
		@DisplayName("should add index PK to bitmap on first reference insertion")
		void shouldAddPkOnFirstInsertion() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);

			final Bitmap allPks = ReferencedTypeEntityIndexTest.this.index.getAllPrimaryKeys();
			assertEquals(1, allPks.size());
			assertTrue(allPks.contains(10));
		}

		@Test
		@DisplayName("should not duplicate PK when second reference is added")
		void shouldNotDuplicatePkOnSecondReference() {
			// index PK 10 referenced via entity 1 and entity 2
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 2);

			final Bitmap allPks = ReferencedTypeEntityIndexTest.this.index.getAllPrimaryKeys();
			assertEquals(1, allPks.size());
			assertTrue(allPks.contains(10));
		}

		@Test
		@DisplayName("should retain PK after removing one of two references")
		void shouldRetainPkAfterRemovingOneReference() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 2);

			ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(10, 1);

			final Bitmap allPks = ReferencedTypeEntityIndexTest.this.index.getAllPrimaryKeys();
			assertEquals(1, allPks.size());
			assertTrue(allPks.contains(10));
		}

		@Test
		@DisplayName("should remove PK after removing last reference")
		void shouldRemovePkAfterLastReference() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 2);

			ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(10, 1);
			ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(10, 2);

			assertTrue(ReferencedTypeEntityIndexTest.this.index.getAllPrimaryKeys().isEmpty());
		}

		@Test
		@DisplayName("should track multiple entities independently")
		void shouldTrackMultipleEntitiesIndependently() {
			// entity index PK 10 -> referenced entities 1,2
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 2);
			// entity index PK 20 -> referenced entity 3
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 3);

			final Bitmap allPks = ReferencedTypeEntityIndexTest.this.index.getAllPrimaryKeys();
			assertEquals(2, allPks.size());
			assertTrue(allPks.contains(10));
			assertTrue(allPks.contains(20));

			// remove one reference for PK 10 -- should remain
			ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(10, 1);
			assertEquals(2, ReferencedTypeEntityIndexTest.this.index.getAllPrimaryKeys().size());

			// remove the only reference for PK 20 -- should disappear
			ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(20, 3);
			final Bitmap remaining = ReferencedTypeEntityIndexTest.this.index.getAllPrimaryKeys();
			assertEquals(1, remaining.size());
			assertTrue(remaining.contains(10));
			assertFalse(remaining.contains(20));
		}

		@Test
		@DisplayName("should always return true from insertPrimaryKeyIfMissing")
		void shouldAlwaysReturnTrueFromInsert() {
			final boolean first = ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);
			final boolean second = ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 2);

			assertTrue(first);
			assertTrue(second);
		}

		@Test
		@DisplayName("should always return true from removePrimaryKey")
		void shouldAlwaysReturnTrueFromRemove() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 2);

			final boolean first = ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(10, 1);
			final boolean second = ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(10, 2);

			assertTrue(first);
			assertTrue(second);
		}
	}

	/**
	 * Tests for {@link ReferencedTypeEntityIndex#getAllTrackedReferencedEntityPrimaryKeys()}.
	 */
	@Nested
	@DisplayName("Tracked referenced entity PK lookup")
	class TrackedReferencedEntityPrimaryKeysTest {

		@Test
		@DisplayName("should return empty set when no references tracked")
		void shouldReturnEmptySetWhenNoReferencesTracked() {
			final Set<Integer> result = ReferencedTypeEntityIndexTest.this.index.getAllTrackedReferencedEntityPrimaryKeys();

			assertNotNull(result);
			assertTrue(result.isEmpty());
		}

		@Test
		@DisplayName("should return all distinct referenced entity PKs")
		void shouldReturnAllDistinctReferencedEntityPrimaryKeys() {
			// index PK 10 -> referenced entities 1, 2
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 2);
			// index PK 20 -> referenced entity 2 (overlap with 10)
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 2);
			// index PK 30 -> referenced entity 3
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(30, 3);

			final Set<Integer> result = ReferencedTypeEntityIndexTest.this.index.getAllTrackedReferencedEntityPrimaryKeys();

			assertEquals(3, result.size());
			assertTrue(result.contains(1));
			assertTrue(result.contains(2));
			assertTrue(result.contains(3));
		}

		@Test
		@DisplayName("should remove referenced entity PK when all references to it are removed")
		void shouldRemoveReferencedEntityPkWhenAllReferencesRemoved() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 1);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(30, 2);

			ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(10, 1);
			ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(20, 1);

			final Set<Integer> result = ReferencedTypeEntityIndexTest.this.index.getAllTrackedReferencedEntityPrimaryKeys();
			assertEquals(1, result.size());
			assertTrue(result.contains(2));
			assertFalse(result.contains(1));
		}

		@Test
		@DisplayName("should return unmodifiable set")
		void shouldReturnUnmodifiableSet() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);

			final Set<Integer> result = ReferencedTypeEntityIndexTest.this.index.getAllTrackedReferencedEntityPrimaryKeys();

			assertThrows(UnsupportedOperationException.class, () -> result.add(999));
		}

		@Test
		@DisplayName("getAllReferencedPrimaryKeys should return an empty non-null bitmap when no references are tracked")
		void shouldReturnEmptyBitmapFromGetAllReferencedPrimaryKeysWhenIndexIsFresh() {
			final Bitmap result = ReferencedTypeEntityIndexTest.this.index.getAllReferencedPrimaryKeys();

			assertNotNull(result);
			assertTrue(result.isEmpty());
		}

		@Test
		@DisplayName("getAllReferencedPrimaryKeys should deduplicate and return each distinct referenced PK exactly once")
		void shouldDeduplicateDistinctReferencedPksInGetAllReferencedPrimaryKeys() {
			// owner 10 references 1 and 2; owner 20 also references 2 (duplicate); owner 30 references 3
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 2);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 2);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(30, 3);

			final Bitmap result = ReferencedTypeEntityIndexTest.this.index.getAllReferencedPrimaryKeys();

			// three distinct referenced PKs expected — PK=2 must not appear twice
			assertEquals(3, result.size());
			assertTrue(result.contains(1));
			assertTrue(result.contains(2));
			assertTrue(result.contains(3));
		}

		@Test
		@DisplayName("getAllReferencedPrimaryKeys should invalidate the cardinality-index memo when a new referenced PK is inserted after first read")
		void shouldInvalidateCardinalityIndexMemoWhenNewReferencedPkInsertedAfterFirstRead() {
			// first read memoizes the snapshot on ReferenceTypeCardinalityIndex
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);

			final Bitmap first = ReferencedTypeEntityIndexTest.this.index.getAllReferencedPrimaryKeys();
			assertEquals(1, first.size());

			// insert a new referenced PK — the second read must reflect it, which requires the
			// cardinality-index memo to have been invalidated by the mutation.
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 7);

			final Bitmap second = ReferencedTypeEntityIndexTest.this.index.getAllReferencedPrimaryKeys();
			assertEquals(2, second.size());
			assertTrue(second.contains(7));
		}
	}

	/**
	 * Tests for reference lookup methods:
	 * {@link ReferencedTypeEntityIndex#getAllReferenceIndexes(int)},
	 * {@link ReferencedTypeEntityIndex#getReferenceIndexPrimaryKeyIterator(int)},
	 * {@link ReferencedTypeEntityIndex#getReferencedPrimaryKeysForIndexPks(Bitmap)},
	 * and {@link ReferencedTypeEntityIndex#getIndexPrimaryKeys(PersistentRoaringBitmap)}.
	 */
	@Nested
	@DisplayName("Reference lookup")
	class ReferenceLookupTest {

		@Test
		@DisplayName("should return all index PKs for a given referenced entity PK")
		void shouldReturnAllReferenceIndexes() {
			// index PK 10 and 20 both reference entity 5
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 5);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 5);

			final int[] indexes = ReferencedTypeEntityIndexTest.this.index.getAllReferenceIndexes(5);

			assertEquals(2, indexes.length);
			assertArrayEquals(new int[]{10, 20}, indexes);
		}

		@Test
		@DisplayName("should return empty array for unknown referenced entity PK")
		void shouldReturnEmptyForUnknownReferencedPk() {
			final int[] indexes = ReferencedTypeEntityIndexTest.this.index.getAllReferenceIndexes(999);

			assertEquals(0, indexes.length);
		}

		@Test
		@DisplayName("should iterate the index PKs of a referenced entity PK")
		void shouldIterateReferenceIndexPrimaryKeys() {
			// index PK 10 and 20 both reference entity 5
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 5);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 5);

			final int[] indexes = CompositeIntArray.toArray(
				ReferencedTypeEntityIndexTest.this.index.getReferenceIndexPrimaryKeyIterator(5)
			);

			assertArrayEquals(new int[]{10, 20}, indexes);
			assertArrayEquals(ReferencedTypeEntityIndexTest.this.index.getAllReferenceIndexes(5), indexes);
		}

		@Test
		@DisplayName("should iterate nothing for unknown referenced entity PK")
		void shouldIterateNothingForUnknownReferencedPk() {
			assertFalse(ReferencedTypeEntityIndexTest.this.index.getReferenceIndexPrimaryKeyIterator(999).hasNext());
		}

		@Test
		@DisplayName("should return referenced PKs for given index PKs")
		void shouldReturnReferencedPrimaryKeysForIndexPks() {
			// index PK 10 -> referenced entity 5
			// index PK 20 -> referenced entity 6
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 5);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 6);

			final Bitmap result = ReferencedTypeEntityIndexTest.this.index.getReferencedPrimaryKeysForIndexPks(
				new BaseBitmap(10, 20)
			);

			assertEquals(2, result.size());
			assertTrue(result.contains(5));
			assertTrue(result.contains(6));
		}

		@Test
		@DisplayName("should return empty bitmap when no index PKs match")
		void shouldReturnEmptyBitmapForNonMatchingIndexPks() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 5);

			final Bitmap result = ReferencedTypeEntityIndexTest.this.index.getReferencedPrimaryKeysForIndexPks(
				new BaseBitmap(999)
			);

			assertTrue(result.isEmpty());
		}

		@Test
		@DisplayName("should return empty bitmap for empty input")
		void shouldReturnEmptyBitmapForEmptyInput() {
			final Bitmap result = ReferencedTypeEntityIndexTest.this.index.getReferencedPrimaryKeysForIndexPks(
				EmptyBitmap.INSTANCE
			);

			assertSame(EmptyBitmap.INSTANCE, result);
		}

		@Test
		@DisplayName("should return index PKs for given referenced entity PKs")
		void shouldReturnIndexPrimaryKeys() {
			// index PK 10 references entity 5
			// index PK 20 references entity 6
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 5);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 6);

			final PersistentRoaringBitmap referencedPks = PersistentRoaringBitmap.bitmapOf(5, 6);
			final Bitmap result = ReferencedTypeEntityIndexTest.this.index.getIndexPrimaryKeys(referencedPks);

			assertEquals(2, result.size());
			assertTrue(result.contains(10));
			assertTrue(result.contains(20));
		}

		@Test
		@DisplayName("should return empty bitmap for empty referenced PK input")
		void shouldReturnEmptyForEmptyReferencedPkInput() {
			final Bitmap result = ReferencedTypeEntityIndexTest.this.index.getIndexPrimaryKeys(new PersistentRoaringBitmap());

			assertSame(EmptyBitmap.INSTANCE, result);
		}

		@Test
		@DisplayName("should return partial result for partially matching referenced PKs")
		void shouldReturnPartialResultForPartialMatch() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 5);
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(20, 6);

			// only ask for referenced entity 5
			final Bitmap result = ReferencedTypeEntityIndexTest.this.index.getIndexPrimaryKeys(
				PersistentRoaringBitmap.bitmapOf(5)
			);

			assertEquals(1, result.size());
			assertTrue(result.contains(10));
		}
	}

	/**
	 * Tests that sort attribute insert/remove and compound sort attribute insert/remove
	 * are no-ops.
	 */
	@Nested
	@DisplayName("Sort attribute no-ops")
	class SortAttributeNoOpsTest {

		@Test
		@DisplayName("should not create sort index from insertSortAttribute")
		void shouldNotCreateSortIndex() {
			final ReferenceSchemaContract refSchema = mock(ReferenceSchemaContract.class);
			final AttributeSchemaContract attrSchema =
				createFilterableAttributeSchema("name", String.class);
			final Set<Locale> noLocales = Collections.emptySet();

			ReferencedTypeEntityIndexTest.this.index.insertSortAttribute(
				refSchema, attrSchema, noLocales, null, "value", 10
			);

			assertNull(
				ReferencedTypeEntityIndexTest.this.index.getSortIndex(new AttributeIndexKey(null, "name", null))
			);
		}

		@Test
		@DisplayName("should not throw from removeSortAttribute on empty index")
		void shouldNotThrowFromRemoveSortAttribute() {
			final ReferenceSchemaContract refSchema = mock(ReferenceSchemaContract.class);
			final AttributeSchemaContract attrSchema =
				createFilterableAttributeSchema("name", String.class);
			final Set<Locale> noLocales = Collections.emptySet();

			assertDoesNotThrow(
				() -> ReferencedTypeEntityIndexTest.this.index.removeSortAttribute(
					refSchema, attrSchema, noLocales, null, "value", 10
				)
			);
		}

		@Test
		@DisplayName("should not create sort index from insertSortAttributeCompound")
		void shouldNotCreateSortIndexCompound() {
			final EntitySchemaContract entitySchema = mock(EntitySchemaContract.class);
			final ReferenceSchemaContract refSchema = mock(ReferenceSchemaContract.class);
			final SortableAttributeCompoundSchemaContract compoundSchema =
				mock(SortableAttributeCompoundSchemaContract.class);

			assertDoesNotThrow(
				() -> ReferencedTypeEntityIndexTest.this.index.insertSortAttributeCompound(
					entitySchema, refSchema, compoundSchema,
					name -> String.class, null,
					new Serializable[]{"a", "b"}, 10
				)
			);
		}

		@Test
		@DisplayName("should not throw from removeSortAttributeCompound")
		void shouldNotThrowFromRemoveSortAttributeCompound() {
			final EntitySchemaContract entitySchema = mock(EntitySchemaContract.class);
			final ReferenceSchemaContract refSchema = mock(ReferenceSchemaContract.class);
			final SortableAttributeCompoundSchemaContract compoundSchema =
				mock(SortableAttributeCompoundSchemaContract.class);

			assertDoesNotThrow(
				() -> ReferencedTypeEntityIndexTest.this.index.removeSortAttributeCompound(
					entitySchema, refSchema, compoundSchema,
					null, new Serializable[]{"a", "b"}, 10
				)
			);
		}
	}

	/**
	 * Tests for filter attribute cardinality tracking via
	 * {@link ReferencedTypeEntityIndex#insertFilterAttribute} and
	 * {@link ReferencedTypeEntityIndex#removeFilterAttribute}.
	 */
	@Nested
	@DisplayName("Filter attribute cardinality tracking")
	class FilterAttributeCardinalityTest {

		private ReferenceSchemaContract referenceSchema;
		private AttributeSchemaContract stringAttrSchema;

		/**
		 * Initializes a fresh mock `ReferenceSchemaContract` and a filterable `String` attribute
		 * schema named "code" before each test. Eager setup (rather than the previous lazy init)
		 * guarantees every test starts with pristine, independent fixture state — stale mock
		 * interactions from a prior test cannot leak across test boundaries.
		 */
		@BeforeEach
		void setUpAttributes() {
			this.referenceSchema = mock(ReferenceSchemaContract.class);
			this.stringAttrSchema = createFilterableAttributeSchema("code", String.class);
		}

		/**
		 * Returns the per-test reference schema mock initialized by `setUpAttributes`. Kept as a
		 * private accessor to preserve existing call sites without exposing the field.
		 *
		 * @return the per-test mock {@link ReferenceSchemaContract}
		 */
		@Nonnull
		private ReferenceSchemaContract getReferenceSchema() {
			return this.referenceSchema;
		}

		/**
		 * Returns the per-test filterable `String` attribute schema named "code" initialized by
		 * `setUpAttributes`. Kept as a private accessor to preserve existing call sites without
		 * exposing the field.
		 *
		 * @return the per-test filterable `String` attribute schema named "code"
		 */
		@Nonnull
		private AttributeSchemaContract getStringAttrSchema() {
			return this.stringAttrSchema;
		}

		@Test
		@DisplayName("should add attribute to filter index on first occurrence")
		void shouldAddAttributeOnFirstOccurrence() {
			final Set<Locale> noLocales = Collections.emptySet();

			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10, false
			);

			final Bitmap result = ReferencedTypeEntityIndexTest.this.index
				.getFilterIndex(new AttributeIndexKey(null, "code", null))
				.getRecordsEqualTo("ABC");
			assertEquals(1, result.size());
			assertTrue(result.contains(10));
		}

		@Test
		@DisplayName("folded-unique view registers through the cardinality-gated filter write (boundary cross)")
		void shouldRegisterFoldedUniqueViewThroughGatedFilterWrite() {
			final Set<Locale> noLocales = Collections.emptySet();

			// foldedUnique=true exercises a folded unique reference-attribute write. This index gates the shared-tree
			// write on a cardinality boundary, so the folded view must be registered there — the first occurrence
			// crosses the boundary, forwards to the base filter write, and that write self-registers the view.
			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(), noLocales, null, "ABC", 10, true
			);

			final UniqueIndex view = ReferencedTypeEntityIndexTest.this.index.getUniqueIndex(
				getReferenceSchema(), getStringAttrSchema(), null
			);
			assertNotNull(view, "the gated filter write must register the folded unique view on boundary cross");
			assertEquals(10, view.getRecordIdByUniqueValue("ABC"));
		}

		@Test
		@DisplayName("should not duplicate attribute on second occurrence with same value")
		void shouldNotDuplicateAttributeOnSecondOccurrence() {
			final Set<Locale> noLocales = Collections.emptySet();

			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10, false
			);
			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10, false
			);

			final Bitmap result = ReferencedTypeEntityIndexTest.this.index
				.getFilterIndex(new AttributeIndexKey(null, "code", null))
				.getRecordsEqualTo("ABC");
			assertEquals(1, result.size());
		}

		@Test
		@DisplayName("should retain attribute after removing one of two occurrences")
		void shouldRetainAttributeAfterRemovingOneOccurrence() {
			final Set<Locale> noLocales = Collections.emptySet();

			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10, false
			);
			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10, false
			);

			ReferencedTypeEntityIndexTest.this.index.removeFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10
			);

			final Bitmap result = ReferencedTypeEntityIndexTest.this.index
				.getFilterIndex(new AttributeIndexKey(null, "code", null))
				.getRecordsEqualTo("ABC");
			assertEquals(1, result.size());
			assertTrue(result.contains(10));
		}

		@Test
		@DisplayName("should remove attribute from filter index when last occurrence removed")
		void shouldRemoveAttributeOnLastOccurrence() {
			final Set<Locale> noLocales = Collections.emptySet();

			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10, false
			);
			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10, false
			);

			ReferencedTypeEntityIndexTest.this.index.removeFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10
			);
			ReferencedTypeEntityIndexTest.this.index.removeFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10
			);

			assertNull(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(new AttributeIndexKey(null, "code", null))
			);
		}

		@Test
		@DisplayName("should handle array attribute values with cardinality delta tracking")
		void shouldHandleArrayAttributeValuesWithCardinality() {
			final Set<Locale> noLocales = Collections.emptySet();
			final AttributeSchemaContract arrayAttrSchema =
				createFilterableAttributeSchema("tags", String[].class);

			// first reference adds tags ["A", "B"]
			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), arrayAttrSchema, noLocales, null,
				new String[]{"A", "B"}, 10, false
			);

			// second reference adds tags ["B", "C"] -- "B" already has cardinality,
			// only "C" should be newly added to the filter index
			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), arrayAttrSchema, noLocales, null,
				new String[]{"B", "C"}, 10, false
			);

			final AttributeIndexKey tagKey =
				new AttributeIndexKey(null, "tags", null);
			assertTrue(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(tagKey).getRecordsEqualTo("A").contains(10)
			);
			assertTrue(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(tagKey).getRecordsEqualTo("B").contains(10)
			);
			assertTrue(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(tagKey).getRecordsEqualTo("C").contains(10)
			);

			// remove first reference's tags ["A", "B"]
			// "A" cardinality 1->0 => removed; "B" cardinality 2->1 => stays
			ReferencedTypeEntityIndexTest.this.index.removeFilterAttribute(
				getReferenceSchema(), arrayAttrSchema, noLocales, null,
				new String[]{"A", "B"}, 10
			);

			assertFalse(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(tagKey).getRecordsEqualTo("A").contains(10)
			);
			assertTrue(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(tagKey).getRecordsEqualTo("B").contains(10)
			);
			assertTrue(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(tagKey).getRecordsEqualTo("C").contains(10)
			);
		}

		@Test
		@DisplayName("should handle different attribute values from different references")
		void shouldHandleDifferentValuesFromDifferentReferences() {
			final Set<Locale> noLocales = Collections.emptySet();

			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10, false
			);
			ReferencedTypeEntityIndexTest.this.index.insertFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "XYZ", 10, false
			);

			final AttributeIndexKey codeKey =
				new AttributeIndexKey(null, "code", null);
			assertTrue(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(codeKey).getRecordsEqualTo("ABC").contains(10)
			);
			assertTrue(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(codeKey).getRecordsEqualTo("XYZ").contains(10)
			);

			ReferencedTypeEntityIndexTest.this.index.removeFilterAttribute(
				getReferenceSchema(), getStringAttrSchema(),
				noLocales, null, "ABC", 10
			);

			assertFalse(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(codeKey).getRecordsEqualTo("ABC").contains(10)
			);
			assertTrue(
				ReferencedTypeEntityIndexTest.this.index.getFilterIndex(codeKey).getRecordsEqualTo("XYZ").contains(10)
			);
		}
	}

	/**
	 * Tests for {@link ReferencedTypeEntityIndex#isEmpty()} including
	 * cardinality index emptiness check.
	 */
	@Nested
	@DisplayName("isEmpty with cardinality index")
	class IsEmptyTest {

		@Test
		@DisplayName("should be empty when freshly created")
		void shouldBeEmptyWhenFreshlyCreated() {
			assertTrue(ReferencedTypeEntityIndexTest.this.index.isEmpty());
		}

		@Test
		@DisplayName("should not be empty after inserting a PK")
		void shouldNotBeEmptyAfterInsert() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);

			assertFalse(ReferencedTypeEntityIndexTest.this.index.isEmpty());
		}

		@Test
		@DisplayName("should become empty after removing all PKs")
		void shouldBecomeEmptyAfterRemovingAll() {
			ReferencedTypeEntityIndexTest.this.index.insertPrimaryKeyIfMissing(10, 1);

			ReferencedTypeEntityIndexTest.this.index.removePrimaryKey(10, 1);

			assertTrue(ReferencedTypeEntityIndexTest.this.index.isEmpty());
		}
	}

	/**
	 * Tests for the ByteBuddy proxy stub created by
	 * {@link ReferencedTypeEntityIndex#createThrowingStub(EntitySchemaContract, EntityIndexKey)}.
	 */
	@Nested
	@DisplayName("Throwing stub proxy")
	class ThrowingStubProxyTest {

		/**
		 * Creates a throwing stub proxy instance for testing.
		 *
		 * @return a proxy {@link ReferencedTypeEntityIndex} that throws for most methods
		 */
		@Nonnull
		private static ReferencedTypeEntityIndex createStub() {
			final EntitySchemaContract schema = mock(EntitySchemaContract.class);
			when(schema.getName()).thenReturn(ENTITY_TYPE);
			final EntityIndexKey key = new EntityIndexKey(
				EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.LIVE, REFERENCE_NAME
			);
			return ReferencedTypeEntityIndex.createThrowingStub(schema, key);
		}

		@Test
		@DisplayName("createThrowingStub should return a proxy whose index key preserves the configured reference name and type")
		void shouldCreateThrowingStubWithPreservedIndexKeyIdentity() {
			// The returned proxy extends `ReferencedTypeEntityIndex` by construction — asserting
			// `instanceof` would be tautological. Instead verify that the proxy carries the
			// expected identity so a regression that swaps the target class would be caught.
			// Only `getIndexKey()` is safe to call on the throwing stub; every other accessor
			// would trigger the "this should not be called" classification, so we derive the
			// reference name from the key's discriminator rather than from a dedicated getter.
			final ReferencedTypeEntityIndex stub = createStub();

			assertNotNull(stub, "Stub must not be null");
			assertEquals(REFERENCE_NAME, stub.getIndexKey().discriminator(),
				"Stub must preserve the discriminator-derived reference name");
			assertEquals(
				EntityIndexType.REFERENCED_ENTITY_TYPE, stub.getIndexKey().type(),
				"Stub must carry the REFERENCED_ENTITY_TYPE index-type identity"
			);
		}

		@Test
		@DisplayName("should return 0 as ID")
		void shouldReturnZeroId() {
			final ReferencedTypeEntityIndex stub = createStub();

			assertEquals(0L, stub.getId());
		}

		@Test
		@DisplayName("should return correct index key")
		void shouldReturnIndexKey() {
			final EntityIndexKey expectedKey = new EntityIndexKey(
				EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.LIVE, REFERENCE_NAME
			);
			final EntitySchemaContract schema = mock(EntitySchemaContract.class);
			when(schema.getName()).thenReturn(ENTITY_TYPE);
			final ReferencedTypeEntityIndex stub =
				ReferencedTypeEntityIndex.createThrowingStub(schema, expectedKey);

			assertEquals(expectedKey, stub.getIndexKey());
		}

		@Test
		@DisplayName("should answer getActivity with a holder instead of throwing")
		void shouldReturnActivityHolder() {
			// this is the stub `FilterByVisitor` plants where a reference index does not exist, so it is the one that
			// can genuinely reach a winning target index set - and the plan builder records a query on every member of
			// that set. `EntityIndex#getActivity()` is final so ByteBuddy cannot override it with the throwing
			// classification; drop that modifier and such a query fails from the planner instead of running
			final ReferencedTypeEntityIndex stub = createStub();

			assertNotNull(stub.getActivity(), "A stub must answer with the holder its super instance allocated");
			assertDoesNotThrow(() -> stub.getActivity().recordQuery(System.currentTimeMillis()));
		}

		@Test
		@DisplayName("should throw ReferenceNotIndexedException for insertPrimaryKeyIfMissing")
		void shouldThrowForInsert() {
			final ReferencedTypeEntityIndex stub = createStub();

			assertThrows(
				ReferenceNotIndexedException.class,
				() -> stub.insertPrimaryKeyIfMissing(10, 1)
			);
		}

		@Test
		@DisplayName("should throw ReferenceNotIndexedException for getAllPrimaryKeys")
		void shouldThrowForGetAllPrimaryKeys() {
			final ReferencedTypeEntityIndex stub = createStub();

			assertThrows(
				ReferenceNotIndexedException.class,
				stub::getAllPrimaryKeys
			);
		}

		@Test
		@DisplayName("should not throw for Object methods (toString, hashCode, equals)")
		void shouldNotThrowForObjectMethods() {
			final ReferencedTypeEntityIndex stub = createStub();

			assertDoesNotThrow(stub::toString);
			assertDoesNotThrow(stub::hashCode);
			assertDoesNotThrow(() -> stub.equals(stub));
		}
	}

	/**
	 * Tests for STM transactional commit behavior.
	 */
	@Nested
	@DisplayName("STM commit")
	class StmCommitTest {

		@Test
		@DisplayName("should commit PK insert with cardinality and preserve in new instance")
		void shouldCommitPkInsertWithCardinality() {
			final AtomicReference<ReferencedTypeEntityIndex> committedRef =
				new AtomicReference<>();

			assertStateAfterCommit(
				ReferencedTypeEntityIndexTest.this.index,
				original -> {
					original.insertPrimaryKeyIfMissing(10, 1);
					original.insertPrimaryKeyIfMissing(10, 2);
					original.insertPrimaryKeyIfMissing(20, 3);
				},
				(original, committed) -> {
					// original should still be empty
					assertTrue(original.getAllPrimaryKeys().isEmpty());

					// committed should have the PKs
					assertNotNull(committed);
					assertTrue(committed.getAllPrimaryKeys().contains(10));
					assertTrue(committed.getAllPrimaryKeys().contains(20));
					assertEquals(2, committed.getAllPrimaryKeys().size());

					committedRef.set(committed);
				}
			);

			// verify cardinality survived commit by checking reference lookup
			final ReferencedTypeEntityIndex committed = committedRef.get();
			assertNotNull(committed);
			final int[] refIndexes = committed.getAllReferenceIndexes(1);
			assertEquals(1, refIndexes.length);
			assertEquals(10, refIndexes[0]);
		}

		@Test
		@DisplayName("should commit filter attribute changes")
		void shouldCommitFilterAttributeChanges() {
			final ReferenceSchemaContract refSchema = mock(ReferenceSchemaContract.class);
			final AttributeSchemaContract attrSchema =
				createFilterableAttributeSchema("code", String.class);
			final Set<Locale> noLocales = Collections.emptySet();

			assertStateAfterCommit(
				ReferencedTypeEntityIndexTest.this.index,
				original -> original.insertFilterAttribute(
					refSchema, attrSchema, noLocales, null, "ABC", 10
				, false),
				(original, committed) -> {
					// original should not have the attribute
					assertNull(
						original.getFilterIndex(
							new AttributeIndexKey(null, "code", null)
						)
					);

					// committed should have it
					assertNotNull(committed);
					final Bitmap result = committed
						.getFilterIndex(
							new AttributeIndexKey(null, "code", null)
						)
						.getRecordsEqualTo("ABC");
					assertEquals(1, result.size());
					assertTrue(result.contains(10));
				}
			);
		}

		@Test
		@DisplayName("should increment version when dirty")
		void shouldIncrementVersionWhenDirty() {
			assertStateAfterCommit(
				ReferencedTypeEntityIndexTest.this.index,
				original -> original.insertPrimaryKeyIfMissing(10, 1),
				(original, committed) -> {
					assertEquals(1, original.version());
					assertNotNull(committed);
					assertEquals(2, committed.version());
				}
			);
		}

		@Test
		@DisplayName("should not increment version when clean")
		void shouldNotIncrementVersionWhenClean() {
			assertStateAfterCommit(
				ReferencedTypeEntityIndexTest.this.index,
				original -> {
					// no mutations
				},
				(original, committed) -> {
					assertEquals(1, original.version());
					assertNotNull(committed);
					assertEquals(1, committed.version());
				}
			);
		}
	}

	/**
	 * Tests for STM transactional rollback behavior.
	 */
	@Nested
	@DisplayName("STM rollback")
	class StmRollbackTest {

		@Test
		@DisplayName("should discard PK insert on rollback")
		void shouldDiscardPkInsertOnRollback() {
			assertStateAfterRollback(
				ReferencedTypeEntityIndexTest.this.index,
				original -> {
					original.insertPrimaryKeyIfMissing(10, 1);
					original.insertPrimaryKeyIfMissing(20, 2);
				},
				(original, committed) -> {
					assertTrue(original.getAllPrimaryKeys().isEmpty());
					assertNull(committed);
				}
			);
		}

		@Test
		@DisplayName("should discard filter attribute changes on rollback")
		void shouldDiscardFilterAttributeOnRollback() {
			final ReferenceSchemaContract refSchema = mock(ReferenceSchemaContract.class);
			final AttributeSchemaContract attrSchema =
				createFilterableAttributeSchema("code", String.class);
			final Set<Locale> noLocales = Collections.emptySet();

			assertStateAfterRollback(
				ReferencedTypeEntityIndexTest.this.index,
				original -> original.insertFilterAttribute(
					refSchema, attrSchema, noLocales, null, "ABC", 10
				, false),
				(original, committed) -> {
					assertNull(
						original.getFilterIndex(
							new AttributeIndexKey(null, "code", null)
						)
					);
					assertNull(committed);
				}
			);
		}
	}

	/**
	 * Thin delegation test verifying that RTEI convenience methods correctly delegate to
	 * {@link HistogramIndex}. Full histogram transactional lifecycle is tested in
	 * {@link HistogramIndexTest}.
	 */
	@Nested
	@DisplayName("Histogram delegation")
	class HistogramDelegationTest {

		@Test
		@DisplayName("should delegate histogram insert and retrieval to HistogramIndex")
		void shouldDelegateHistogramInsertAndRetrieval() {
			assertStateAfterCommit(
				ReferencedTypeEntityIndexTest.this.index,
				original -> {
					original.insertPrimaryKeyIfMissing(10, 1);
					original.insertHistogramValue(HISTOGRAM_NAME, null, 42, 10, Integer.class, 0);

					final FilterIndex filter = original.getHistogramFilterIndex(HISTOGRAM_NAME, null);
					assertNotNull(filter, "Filter index should be accessible via convenience method");
					assertTrue(filter.getRecordsEqualTo(42).contains(10));
				},
				(original, committed) -> {
					assertNotNull(committed, "Committed copy must not be null");
					assertNotNull(
						committed.getHistogramFilterIndex(HISTOGRAM_NAME, null),
						"Committed copy should have histogram data"
					);
				}
			);
		}

		@Test
		@DisplayName("should report non-empty when only histogram data exists")
		void shouldReportNonEmptyWhenOnlyHistogramDataExists() {
			assertStateAfterCommit(
				ReferencedTypeEntityIndexTest.this.index,
				original -> {
					original.insertHistogramValue(HISTOGRAM_NAME, null, 99, 10, Integer.class, 0);
					assertFalse(original.isEmpty(), "Index with histogram data should not be empty");
				},
				(original, committed) -> {
					assertNotNull(committed, "Committed copy must not be null");
					assertFalse(committed.isEmpty(), "Committed index with histogram data should not be empty");
				}
			);
		}

		@Test
		@DisplayName("should isolate histogram values per locale so one locale's records never leak into another")
		void shouldIsolateHistogramValuesPerLocale() {
			ReferencedTypeEntityIndexTest.this.index.insertHistogramValue(
				HISTOGRAM_NAME, Locale.ENGLISH, 42, 10, Integer.class, 0
			);
			ReferencedTypeEntityIndexTest.this.index.insertHistogramValue(
				HISTOGRAM_NAME, Locale.GERMAN, 42, 11, Integer.class, 0
			);

			final FilterIndex englishFilter = ReferencedTypeEntityIndexTest.this.index
				.getHistogramFilterIndex(HISTOGRAM_NAME, Locale.ENGLISH);
			final FilterIndex germanFilter = ReferencedTypeEntityIndexTest.this.index
				.getHistogramFilterIndex(HISTOGRAM_NAME, Locale.GERMAN);

			assertNotNull(englishFilter);
			assertNotNull(germanFilter);
			assertTrue(englishFilter.getRecordsEqualTo(42).contains(10));
			assertFalse(englishFilter.getRecordsEqualTo(42).contains(11));
			assertTrue(germanFilter.getRecordsEqualTo(42).contains(11));
			assertFalse(germanFilter.getRecordsEqualTo(42).contains(10));
		}

		@Test
		@DisplayName("should dispose the histogram filter index once the last value under a given name/locale is removed")
		void shouldDisposeHistogramFilterIndexWhenLastValueRemoved() {
			ReferencedTypeEntityIndexTest.this.index.insertHistogramValue(
				HISTOGRAM_NAME, null, 42, 10, Integer.class, 0
			);
			assertNotNull(
				ReferencedTypeEntityIndexTest.this.index.getHistogramFilterIndex(HISTOGRAM_NAME, null)
			);

			ReferencedTypeEntityIndexTest.this.index.removeHistogramValue(
				HISTOGRAM_NAME, null, 42, 10, 0
			);

			assertNull(
				ReferencedTypeEntityIndexTest.this.index.getHistogramFilterIndex(HISTOGRAM_NAME, null),
				"Filter index must be gone once all histogram values are removed"
			);
		}

		@Test
		@DisplayName("histogram insert into a scale-drifted index fails loudly")
		void shouldThrowWhenHistogramInsertScaleDrifts() {
			// build the histogram frozen at two decimal places
			ReferencedTypeEntityIndexTest.this.index.insertHistogramValue(
				HISTOGRAM_NAME, null, new BigDecimal("1.50"), 10, BigDecimal.class, 2
			);

			// the schema now declares three decimal places -- feeding the frozen histogram must refuse rather than mangle
			assertThrows(
				GenericEvitaInternalError.class,
				() -> ReferencedTypeEntityIndexTest.this.index.insertHistogramValue(
					HISTOGRAM_NAME, null, new BigDecimal("2.500"), 11, BigDecimal.class, 3
				)
			);
		}

		@Test
		@DisplayName("histogram remove from a scale-drifted index fails loudly")
		void shouldThrowWhenHistogramRemoveScaleDrifts() {
			ReferencedTypeEntityIndexTest.this.index.insertHistogramValue(
				HISTOGRAM_NAME, null, new BigDecimal("1.50"), 10, BigDecimal.class, 2
			);

			assertThrows(
				GenericEvitaInternalError.class,
				() -> ReferencedTypeEntityIndexTest.this.index.removeHistogramValue(
					HISTOGRAM_NAME, null, new BigDecimal("1.50"), 10, 3
				)
			);
		}

		/**
		 * The histograms of a grouped reference live in the histogram store of each group, so the group-type index of
		 * the reference never holds one: a value written into it is refused and leaves no histogram behind.
		 */
		@Test
		@DisplayName("a group-type index refuses a histogram value")
		void shouldRefuseHistogramValueWhenIndexIsGroupTypeIndex() {
			final ReferencedTypeEntityIndex groupTypeIndex = new ReferencedTypeEntityIndex(
				INDEX_PK, ENTITY_TYPE,
				new EntityIndexKey(EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE, Scope.LIVE, REFERENCE_NAME)
			);

			final GenericEvitaInternalError error = assertThrows(
				GenericEvitaInternalError.class,
				() -> groupTypeIndex.insertHistogramValue(HISTOGRAM_NAME, null, 42, 10, Integer.class, 0)
			);

			assertTrue(error.getMessage().contains(HISTOGRAM_NAME), error.getMessage());
			assertTrue(error.getMessage().contains(REFERENCE_NAME), error.getMessage());
			assertNull(groupTypeIndex.getHistogramIndex(HISTOGRAM_NAME), "no histogram is created");
			assertTrue(groupTypeIndex.isEmpty(), "the index stays empty");
		}

		@Test
		@DisplayName("histogram modification at the unchanged scale is accepted")
		void shouldAcceptHistogramModificationAtUnchangedScale() {
			ReferencedTypeEntityIndexTest.this.index.insertHistogramValue(
				HISTOGRAM_NAME, null, new BigDecimal("1.50"), 10, BigDecimal.class, 2
			);

			// same scale -> no drift -> a second modification is accepted
			assertDoesNotThrow(
				() -> ReferencedTypeEntityIndexTest.this.index.insertHistogramValue(
					HISTOGRAM_NAME, null, new BigDecimal("2.50"), 11, BigDecimal.class, 2
				)
			);
		}
	}

}
