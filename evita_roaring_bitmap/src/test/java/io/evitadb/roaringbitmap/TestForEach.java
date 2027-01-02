package io.evitadb.roaringbitmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for {@link PersistentRoaringBitmap#forEach}, ported from the upstream
 * RoaringBitmap test suite. They pin down that the consumer visits every set bit in order and
 * exactly cardinality-many times across continuous and densely populated bitmaps.
 */
@DisplayName("PersistentRoaringBitmap.forEach")
public class TestForEach {

	@Test
	public void testContinuous() {
		PersistentRoaringBitmap bitmap = new PersistentRoaringBitmap();
		bitmap.add(100L, 10000L);

		final MutableInteger cardinality = new MutableInteger();
		bitmap.forEach(
			new IntConsumer() {
				int expected = 100;

				@Override
				public void accept(int value) {
					cardinality.value++;
					assertEquals(value, this.expected++);
				}
			});
		assertEquals(cardinality.value, bitmap.getCardinality());
	}

	@Test
	public void testDense() {
		PersistentRoaringBitmap bitmap = new PersistentRoaringBitmap();
		for (int k = 0; k < 100000; k += 3) bitmap.add(k);

		final MutableInteger cardinality = new MutableInteger();
		bitmap.forEach(
			new IntConsumer() {
				int expected = 0;

				@Override
				public void accept(int value) {
					cardinality.value++;
					assertEquals(value, this.expected);
					this.expected += 3;
				}
			});
		assertEquals(cardinality.value, bitmap.getCardinality());
	}

	@Test
	public void testSparse() {
		PersistentRoaringBitmap bitmap = new PersistentRoaringBitmap();
		for (int k = 0; k < 100000; k += 3000) bitmap.add(k);

		final MutableInteger cardinality = new MutableInteger();
		bitmap.forEach(
			new IntConsumer() {
				int expected = 0;

				@Override
				public void accept(int value) {
					cardinality.value++;
					assertEquals(value, this.expected);
					this.expected += 3000;
				}
			});
		assertEquals(cardinality.value, bitmap.getCardinality());
	}

	/**
	 * A run in a chunk whose key is at least `0x8000` has a negative signed base; when its start is
	 * smaller than its length, a loop bounded by `l - length <= base` underflows on the first step
	 * and skips the whole run (upstream #902).
	 */
	@Test
	@DisplayName("forEach visits a run starting at Integer.MIN_VALUE")
	public void testRunAtIntegerMinValue() {
		assertForEachMatchesToArray(PersistentRoaringBitmap.bitmapOfRange(1L << 31, (1L << 31) + 10));
	}

	/**
	 * A single-value run at `0x7FFFFFFF` wraps the signed loop counter to `Integer.MIN_VALUE`, which
	 * still satisfies a signed bound, so the walk keeps emitting values that are not in the bitmap
	 * (upstream #902).
	 */
	@Test
	@DisplayName("forEach stops after a run ending at Integer.MAX_VALUE")
	public void testRunAtIntegerMaxValue() {
		final PersistentRoaringBitmap bitmap = new PersistentRoaringBitmap();
		bitmap.add(0x7FFF0000L, 0x7FFF0010L);
		bitmap.add(0x7FFFFFFF);
		assertForEachMatchesToArray(bitmap);
	}

	/**
	 * Asserts that {@link PersistentRoaringBitmap#forEach} visits exactly the values of
	 * {@link PersistentRoaringBitmap#toArray()}, in the same order.
	 *
	 * @param bitmap the bitmap to walk
	 */
	private static void assertForEachMatchesToArray(final PersistentRoaringBitmap bitmap) {
		final int[] expected = bitmap.toArray();
		final MutableInteger count = new MutableInteger();
		bitmap.forEach(
			new IntConsumer() {
				@Override
				public void accept(int value) {
					assertTrue(count.value < expected.length, "too many values, got " + value);
					assertEquals(expected[count.value++], value);
				}
			});
		assertEquals(expected.length, count.value);
	}
}

class MutableInteger {
	public int value = 0;
}
