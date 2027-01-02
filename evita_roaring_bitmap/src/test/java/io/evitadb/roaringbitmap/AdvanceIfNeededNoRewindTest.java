package io.evitadb.roaringbitmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.function.Supplier;

/**
 * `advanceIfNeeded` must never move an iterator backwards: once values have been consumed, a target that lies behind
 * the current position is a no-op. The run-container scenarios are ported from upstream RoaringBitmap #909, which
 * fixed the forward and reverse run iterators; the run rank iterator and the reverse bitmap iterator had the same
 * defect and are fixed only in this fork.
 */
@DisplayName("advanceIfNeeded never rewinds")
public class AdvanceIfNeededNoRewindTest {

	/**
	 * Builds a bitmap whose two chunks are both run containers: `[36000, 41000]` in chunk 0 and 100 values starting at
	 * `0x30000` in chunk 3.
	 *
	 * @return the run-encoded bitmap
	 */
	@Nonnull
	private static PersistentRoaringBitmap bitmapWithRun() {
		final PersistentRoaringBitmap bitmap = PersistentRoaringBitmap.bitmapOf();
		bitmap.add(36000L, 41001L);
		bitmap.add(0x30000L, 0x30000L + 100);
		bitmap.runOptimize();
		return bitmap;
	}

	/**
	 * Builds a single-chunk bitmap holding every even value of `[0, 10000]`: 5,001 values, above the array threshold,
	 * so chunk 0 is a bitmap container whose first word holds the even values `0 .. 62`.
	 *
	 * @return the bitmap-encoded bitmap
	 */
	@Nonnull
	private static PersistentRoaringBitmap bitmapWithBitmapContainer() {
		final PersistentRoaringBitmap bitmap = new PersistentRoaringBitmap();
		for (int value = 0; value <= 10000; value += 2) {
			bitmap.add(value);
		}
		assertInstanceOf(
			BitmapContainer.class, bitmap.highLowContainer.getContainerAtIndex(0),
			"fixture must produce a bitmap container"
		);
		return bitmap;
	}

	/**
	 * Consumes ten values of the first run from `40000` on, then asks for an earlier target, which must leave the
	 * cursor where it was.
	 *
	 * @param iterators supplier of fresh forward iterators over {@link #bitmapWithRun()}
	 */
	private static void checkForward(@Nonnull final Supplier<PeekableIntIterator> iterators) {
		final PeekableIntIterator it = iterators.get();
		it.advanceIfNeeded(40000);
		for (int i = 0; i < 10; i++) {
			assertEquals(40000 + i, it.next());
		}
		it.advanceIfNeeded(36500);
		assertTrue(it.hasNext());
		assertEquals(40010, it.peekNext());
		assertEquals(40010, it.next());
	}

	/**
	 * Consumes ten values of the first run from `36311` down, then asks for a later target, which must leave the cursor
	 * where it was.
	 *
	 * @param iterators supplier of fresh reverse iterators over {@link #bitmapWithRun()}
	 */
	private static void checkReverse(@Nonnull final Supplier<PeekableIntIterator> iterators) {
		final PeekableIntIterator it = iterators.get();
		it.advanceIfNeeded(36311);
		for (int i = 0; i < 10; i++) {
			assertEquals(36311 - i, it.next());
		}
		it.advanceIfNeeded(40892);
		assertTrue(it.hasNext());
		assertEquals(36301, it.peekNext());
		assertEquals(36301, it.next());
	}

	/**
	 * Consumes `40, 38, 36` of the first bitmap word, then asks for `39`, which lies inside the same word but above the
	 * cursor: the next value must be `34`, not the already returned `38`.
	 *
	 * @param iterators supplier of fresh reverse iterators over {@link #bitmapWithBitmapContainer()}
	 */
	private static void checkReverseWithinWord(@Nonnull final Supplier<PeekableIntIterator> iterators) {
		final PeekableIntIterator it = iterators.get();
		it.advanceIfNeeded(40);
		assertEquals(40, it.next());
		assertEquals(38, it.next());
		assertEquals(36, it.next());
		it.advanceIfNeeded(39);
		assertTrue(it.hasNext());
		assertEquals(34, it.peekNext());
		assertEquals(34, it.next());
	}

	/**
	 * Upstream's own scenarios from RoaringBitmap #909.
	 */
	@Nested
	@DisplayName("Run container iterators")
	class RunIterators {

		@Test
		@DisplayName("the bitmap's own forward and reverse iterators do not rewind")
		public void heapRunIteratorsDoNotRewind() {
			final PersistentRoaringBitmap bitmap = bitmapWithRun();
			checkForward(bitmap::getIntIterator);
			checkReverse(bitmap::getReverseIntIterator);
		}

		@Test
		@DisplayName("the flyweight iterators do not rewind")
		public void heapFlyweightRunIteratorsDoNotRewind() {
			final PersistentRoaringBitmap bitmap = bitmapWithRun();
			checkForward(() -> new IntIteratorFlyweight(bitmap));
			checkReverse(() -> new ReverseIntIteratorFlyweight(bitmap));
		}

		@Test
		@DisplayName("a reverse advance still moves within the current run")
		public void reverseAdvanceStillMovesWithinCurrentRun() {
			final PersistentRoaringBitmap bitmap = bitmapWithRun();
			final PeekableIntIterator it = bitmap.getReverseIntIterator();
			it.advanceIfNeeded(40000);
			assertEquals(40000, it.next());
			it.advanceIfNeeded(36000);
			assertEquals(36000, it.next());
			assertFalse(it.hasNext());
		}
	}

	@Nested
	@DisplayName("Run container rank iterator")
	class RunRankIterator {

		@Test
		@DisplayName("neither the position nor the rank moves back")
		public void runRankIteratorDoesNotRewind() {
			final Container container = bitmapWithRun().highLowContainer.getContainerAtIndex(0);
			assertInstanceOf(RunContainer.class, container, "fixture must produce a run container");
			final PeekableCharRankIterator it = container.getCharRankIterator();
			it.advanceIfNeeded((char) 40000);
			for (int i = 0; i < 10; i++) {
				assertEquals(40000 + i, it.next());
			}
			it.advanceIfNeeded((char) 36500);
			assertTrue(it.hasNext());
			assertEquals(40010, it.peekNext());
			assertEquals(container.rank((char) 40010), it.peekNextRank());
			assertEquals(40010, it.next());
		}
	}

	@Nested
	@DisplayName("Reverse bitmap container iterator")
	class ReverseBitmapIterator {

		@Test
		@DisplayName("a target above the cursor inside the current word does not rewind")
		public void reverseBitmapIteratorsDoNotRewindWithinWord() {
			final PersistentRoaringBitmap bitmap = bitmapWithBitmapContainer();
			checkReverseWithinWord(bitmap::getReverseIntIterator);
			checkReverseWithinWord(() -> new ReverseIntIteratorFlyweight(bitmap));
		}

		@Test
		@DisplayName("a target below the cursor inside the current word still moves")
		public void reverseAdvanceStillMovesWithinCurrentWord() {
			final PeekableIntIterator it = bitmapWithBitmapContainer().getReverseIntIterator();
			it.advanceIfNeeded(40);
			assertEquals(40, it.next());
			it.advanceIfNeeded(31);
			assertEquals(30, it.next());
			assertEquals(28, it.next());
		}

		@Test
		@DisplayName("a target in a lower word still moves to that word")
		public void reverseAdvanceStillMovesToLowerWord() {
			final PeekableIntIterator it = bitmapWithBitmapContainer().getReverseIntIterator();
			it.advanceIfNeeded(200);
			assertEquals(200, it.next());
			it.advanceIfNeeded(41);
			assertEquals(40, it.next());
		}
	}
}
