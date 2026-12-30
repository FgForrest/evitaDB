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

package io.evitadb.index.bitmap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.DATA_TYPE;

/**
 * This test verifies contract of {@link BitmapChanges}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@DisplayName("BitmapChanges")
@Tag(INDEXING)
@Tag(DATA_TYPE)
class BitmapChangesTest {

	@Nested
	@DisplayName("Construction")
	class ConstructionTest {

		@Test
		@DisplayName("should create from empty original")
		void shouldCreateFromEmptyOriginal() {
			final BitmapChanges changes = new BitmapChanges(new PersistentRoaringBitmap());
			assertTrue(changes.isEmpty());
			assertEquals(0, changes.getMergedLength());
		}

		@Test
		@DisplayName("should create from non-empty original")
		void shouldCreateFromNonEmptyOriginal() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			assertFalse(changes.isEmpty());
			assertEquals(3, changes.getMergedLength());
		}
	}

	@Nested
	@DisplayName("Add operations")
	class AddOperationsTest {

		@Test
		@DisplayName("should add new record to empty original")
		void shouldAddNewRecordToEmptyOriginal() {
			final BitmapChanges changes = new BitmapChanges(new PersistentRoaringBitmap());
			final boolean result = changes.addRecordId(5);
			assertTrue(result);
			assertTrue(changes.contains(5));
		}

		@Test
		@DisplayName("should return true when adding new record")
		void shouldReturnTrueWhenAddingNewRecord() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			assertTrue(changes.addRecordId(5));
		}

		@Test
		@DisplayName("should return false when adding record already in original")
		void shouldReturnFalseWhenAddingRecordAlreadyInOriginal() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			assertFalse(changes.addRecordId(2));
		}

		@Test
		@DisplayName("should add multiple records")
		void shouldAddMultipleRecords() {
			final BitmapChanges changes = new BitmapChanges(new PersistentRoaringBitmap());
			changes.addRecordId(5);
			changes.addRecordId(10);
			changes.addRecordId(15);
			assertEquals(3, changes.getMergedLength());
			assertTrue(changes.contains(5));
			assertTrue(changes.contains(10));
			assertTrue(changes.contains(15));
		}

		@Test
		@DisplayName("should cancel previous removal on add")
		void shouldCancelPreviousRemovalOnAdd() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(2);
			assertFalse(changes.contains(2));
			// re-add the same record
			assertTrue(changes.addRecordId(2));
			assertTrue(changes.contains(2));
			assertEquals(3, changes.getMergedLength());
		}
	}

	@Nested
	@DisplayName("Remove operations")
	class RemoveOperationsTest {

		@Test
		@DisplayName("should remove record from original")
		void shouldRemoveRecordFromOriginal() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(2);
			assertFalse(changes.contains(2));
			assertEquals(2, changes.getMergedLength());
		}

		@Test
		@DisplayName("should return true when removing existing record")
		void shouldReturnTrueWhenRemovingExistingRecord() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			assertTrue(changes.removeRecordId(2));
		}

		@Test
		@DisplayName("should return false when removing non-existing record")
		void shouldReturnFalseWhenRemovingNonExistingRecord() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			assertFalse(changes.removeRecordId(99));
		}

		@Test
		@DisplayName("should cancel previous insertion on remove")
		void shouldCancelPreviousInsertionOnRemove() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.addRecordId(5);
			assertTrue(changes.contains(5));
			// remove the just-added record
			assertTrue(changes.removeRecordId(5));
			assertFalse(changes.contains(5));
			assertEquals(3, changes.getMergedLength());
		}

		@Test
		@DisplayName("should remove multiple records")
		void shouldRemoveMultipleRecords() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3, 4, 5);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(2);
			changes.removeRecordId(4);
			assertEquals(3, changes.getMergedLength());
			assertFalse(changes.contains(2));
			assertFalse(changes.contains(4));
		}
	}

	@Nested
	@DisplayName("Contains")
	class ContainsTest {

		@Test
		@DisplayName("should contain record from original")
		void shouldContainRecordFromOriginal() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			assertTrue(changes.contains(1));
			assertTrue(changes.contains(2));
			assertTrue(changes.contains(3));
		}

		@Test
		@DisplayName("should not contain removed record")
		void shouldNotContainRemovedRecord() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(2);
			assertFalse(changes.contains(2));
		}

		@Test
		@DisplayName("should contain inserted record")
		void shouldContainInsertedRecord() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.addRecordId(10);
			assertTrue(changes.contains(10));
		}

		@Test
		@DisplayName("should not contain record neither in original nor inserted")
		void shouldNotContainRecordNeitherInOriginalNorInserted() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			assertFalse(changes.contains(99));
		}
	}

	@Nested
	@DisplayName("Merged bitmap")
	class MergedBitmapTest {

		@Test
		@DisplayName("should return original when no changes")
		void shouldReturnOriginalWhenNoChanges() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			// when there are no changes, getMergedBitmap returns the original identity
			assertSame(original, changes.getMergedBitmap());
		}

		@Test
		@DisplayName("should preserve the reader's view and prepare the final representation only once")
		void shouldKeepIntermediateViewUnchanged() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.addRecordId(4);
			final PersistentRoaringBitmap view = changes.getMergedBitmap();
			assertFalse(view.hasRunCompression());
			assertSame(view, changes.getMergedBitmap());

			final PersistentRoaringBitmap prepared = changes.getBitmapForCommit();
			assertTrue(prepared.hasRunCompression());
			assertFalse(view.hasRunCompression());
			assertEquals(view, prepared);
			assertSame(prepared, changes.getBitmapForCommit());
			assertFalse(changes.addRecordId(4));
			assertSame(prepared, changes.getMergedBitmap());
			assertArrayEquals(new int[]{1, 2, 3}, original.toArray());
		}

		@Test
		@DisplayName("should reuse a three-element array and optimize the next version after a write or restore")
		void shouldInvalidatePreparedRepresentation() {
			final BitmapChanges changes = new BitmapChanges(PersistentRoaringBitmap.bitmapOf(1, 2));
			changes.addRecordId(3);
			final PersistentRoaringBitmap tiny = changes.getMergedBitmap();
			assertSame(tiny, changes.getBitmapForCommit());
			changes.addRecordId(4);
			final BitmapChanges.BitmapChangesMemento saved = changes.snapshot();
			final PersistentRoaringBitmap first = changes.getBitmapForCommit();
			assertTrue(first.hasRunCompression());

			changes.removeRecordId(2);
			assertArrayEquals(new int[]{1, 3, 4}, changes.getBitmapForCommit().toArray());
			changes.restore(saved);
			assertFalse(changes.getMergedBitmap().hasRunCompression());
			final PersistentRoaringBitmap restored = changes.getBitmapForCommit();
			assertTrue(restored.hasRunCompression());
			assertEquals(first, restored);
			assertArrayEquals(new int[]{1, 2, 3}, tiny.toArray());
		}

		@Test
		@DisplayName("should leave an uncompressed baseline untouched when changes cancel out")
		void shouldNotOptimizeAnUnchangedBaseline() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3, 4, 5);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(5);
			assertTrue(changes.getBitmapForCommit().hasRunCompression());
			changes.addRecordId(5);
			assertSame(original, changes.getBitmapForCommit());
			assertFalse(original.hasRunCompression());
		}

		@Test
		@DisplayName("should return merged with insertions")
		void shouldReturnMergedWithInsertions() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.addRecordId(5);
			changes.addRecordId(7);
			final PersistentRoaringBitmap merged = changes.getMergedBitmap();
			assertArrayEquals(new int[]{1, 2, 3, 5, 7}, merged.toArray());
		}

		@Test
		@DisplayName("should return merged with removals")
		void shouldReturnMergedWithRemovals() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3, 4, 5);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(2);
			changes.removeRecordId(4);
			final PersistentRoaringBitmap merged = changes.getMergedBitmap();
			assertArrayEquals(new int[]{1, 3, 5}, merged.toArray());
		}

		@Test
		@DisplayName("should return merged with both insertions and removals")
		void shouldReturnMergedWithBothInsertionsAndRemovals() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(2);
			changes.addRecordId(10);
			final PersistentRoaringBitmap merged = changes.getMergedBitmap();
			assertArrayEquals(new int[]{1, 3, 10}, merged.toArray());
		}

		@Test
		@DisplayName("should memoize merged result")
		void shouldMemoizeMergedResult() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.addRecordId(5);
			final PersistentRoaringBitmap firstCall = changes.getMergedBitmap();
			final PersistentRoaringBitmap secondCall = changes.getMergedBitmap();
			assertSame(firstCall, secondCall);
		}

		@Test
		@DisplayName("should invalidate memoized result on add")
		void shouldInvalidateMemoizedResultOnAdd() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.addRecordId(5);
			final PersistentRoaringBitmap firstCall = changes.getMergedBitmap();
			changes.addRecordId(7);
			final PersistentRoaringBitmap afterAdd = changes.getMergedBitmap();
			assertNotSame(firstCall, afterAdd);
			assertArrayEquals(new int[]{1, 2, 3, 5, 7}, afterAdd.toArray());
		}

		@Test
		@DisplayName("should invalidate memoized result on remove")
		void shouldInvalidateMemoizedResultOnRemove() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.addRecordId(5);
			final PersistentRoaringBitmap firstCall = changes.getMergedBitmap();
			changes.removeRecordId(2);
			final PersistentRoaringBitmap afterRemove = changes.getMergedBitmap();
			assertNotSame(firstCall, afterRemove);
			assertArrayEquals(new int[]{1, 3, 5}, afterRemove.toArray());
		}
	}

	@Nested
	@DisplayName("Merged length")
	class MergedLengthTest {

		@Test
		@DisplayName("should return original length when no changes")
		void shouldReturnOriginalLengthWhenNoChanges() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			assertEquals(3, changes.getMergedLength());
		}

		@Test
		@DisplayName("should return length with insertions")
		void shouldReturnLengthWithInsertions() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.addRecordId(5);
			changes.addRecordId(7);
			assertEquals(5, changes.getMergedLength());
		}

		@Test
		@DisplayName("should return length with removals")
		void shouldReturnLengthWithRemovals() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3, 4, 5);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(2);
			changes.removeRecordId(4);
			assertEquals(3, changes.getMergedLength());
		}

		@Test
		@DisplayName("should return length with both insertions and removals")
		void shouldReturnLengthWithBothInsertionsAndRemovals() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(2);
			changes.addRecordId(10);
			changes.addRecordId(20);
			assertEquals(4, changes.getMergedLength());
		}
	}

	@Nested
	@DisplayName("isEmpty")
	class IsEmptyTest {

		@Test
		@DisplayName("should be empty when original is empty and no insertions")
		void shouldBeEmptyWhenOriginalIsEmptyAndNoInsertions() {
			final BitmapChanges changes = new BitmapChanges(new PersistentRoaringBitmap());
			assertTrue(changes.isEmpty());
		}

		@Test
		@DisplayName("should not be empty when original has records")
		void shouldNotBeEmptyWhenOriginalHasRecords() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			assertFalse(changes.isEmpty());
		}

		@Test
		@DisplayName("should be empty when all original records removed")
		void shouldBeEmptyWhenAllOriginalRecordsRemoved() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(1);
			changes.removeRecordId(2);
			changes.removeRecordId(3);
			assertTrue(changes.isEmpty());
		}

		@Test
		@DisplayName("should not be empty when record inserted")
		void shouldNotBeEmptyWhenRecordInserted() {
			final BitmapChanges changes = new BitmapChanges(new PersistentRoaringBitmap());
			changes.addRecordId(5);
			assertFalse(changes.isEmpty());
		}

		@Test
		@DisplayName("should not be empty when original has records and some removed")
		void shouldNotBeEmptyWhenOriginalHasRecordsAndSomeRemoved() {
			final PersistentRoaringBitmap original = PersistentRoaringBitmap.bitmapOf(1, 2, 3);
			final BitmapChanges changes = new BitmapChanges(original);
			changes.removeRecordId(1);
			assertFalse(changes.isEmpty());
		}
	}
}
