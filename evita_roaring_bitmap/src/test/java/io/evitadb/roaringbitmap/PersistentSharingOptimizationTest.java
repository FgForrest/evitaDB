/*
 * (c) the authors Licensed under the Apache License, Version 2.0.
 */

package io.evitadb.roaringbitmap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static io.evitadb.roaringbitmap.PersistentRoaringBitmap.*;
import static io.evitadb.roaringbitmap.SharedContainerLockstepFuzzTest.assertLockstep;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the sharing shortcuts from RoaringBitmap PR 885 against the vendored array-level
 * copy-on-write implementation. Value equality alone cannot detect an unnecessary copy.
 */
@DisplayName("Persistent bitmap sharing across merges and writes")
class PersistentSharingOptimizationTest {

	/**
	 * Checks both the ordinary merge and bulk concatenation, including the unsigned boundary.
	 *
	 * @param lowerKeys number of low keys
	 * @param upperKeys number of keys up to and including 65535
	 */
	@ParameterizedTest
	@CsvSource({"1,1", "2,2", "2,3", "3,3", "3,4", "4,4", "32,1", "1,32"})
	@DisplayName("Ordered ranges remain independent in either operand order")
	void shouldShareOrderedRanges(final int lowerKeys, final int upperKeys) {
		for (final boolean reverse : new boolean[]{false, true}) {
			for (final boolean symmetricDifference : new boolean[]{false, true}) {
				final PersistentRoaringBitmap low = new PersistentRoaringBitmap();
				final PersistentRoaringBitmap high = new PersistentRoaringBitmap();
				for (int key = 0; key < lowerKeys; key++) {
					low.add((key << 16) | 1);
				}
				for (int key = 0; key < upperKeys; key++) {
					high.add(((0x10000 - upperKeys + key) << 16) | 0xFFFF);
				}
				final PersistentRoaringBitmap a = reverse ? high : low;
				final PersistentRoaringBitmap b = reverse ? low : high;
				assertTrue(and(a, b).isEmpty());
				assertFalse(a.lent);
				assertFalse(b.lent);

				final PersistentRoaringBitmap result = symmetricDifference ? xor(a, b) : or(a, b);
				assertEquals(lowerKeys + upperKeys, result.getCardinality());
				assertLockstep(result, "ordered merge");
				for (int i = 0; i < lowerKeys + upperKeys; i++) {
					final PersistentRoaringBitmap source = i < lowerKeys ? low : high;
					final int index = i < lowerKeys ? i : i - lowerKeys;
					assertEquals(source.getKeyAtIndex(index), result.getKeyAtIndex(i));
					assertSame(source.getContainerAtIndex(index), result.getContainerAtIndex(i));
					assertTrue(source.isShared(index));
					assertTrue(result.isShared(i));
				}
				result.remove(1);
				low.add(2);
				high.add(-2);
				assertTrue(low.contains(1));
				assertFalse(result.contains(2));
				assertFalse(result.contains(-2));
				assertTrue(result.contains(-1));
				assertLockstep(result, "after removal");
			}
		}
	}

	/**
	 * The difference shares backing arrays as well as containers until the first actual change.
	 *
	 * @param other value of the subtrahend or zero for an empty bitmap
	 */
	@ParameterizedTest
	@ValueSource(ints = {0, 1, -1})
	@DisplayName("An empty, lower or higher subtrahend leaves the backing arrays shared")
	void shouldCloneForDisjointDifference(final int other) {
		final PersistentRoaringBitmap source = bitmapOf(65537, 131075);
		final PersistentRoaringBitmap right = other == 0 ? new PersistentRoaringBitmap() : bitmapOf(other);
		final PersistentRoaringBitmap result = andNot(source, right);
		assertFalse(right.lent);
		assertSame(source.highLowContainer.keys, result.highLowContainer.keys);
		assertSame(source.highLowContainer.values, result.highLowContainer.values);
		result.remove(65537);
		source.add(131076);
		assertEquals(bitmapOf(131075), result);
		assertEquals(bitmapOf(65537, 131075, 131076), source);
	}

	/** Ranges that merely touch at a common high key require a real container operation. */
	@Test
	@DisplayName("Equal boundary keys are combined even for large operands")
	void shouldMergeMatchingBoundaryKeys() {
		final PersistentRoaringBitmap low = bitmapOf(1, 65537, 131073, 196609, 262145, 262146);
		final PersistentRoaringBitmap high = bitmapOf(262146, 262147, 327681, 393217, 458753, -1);
		final PersistentRoaringBitmap union = or(low, high);
		assertArrayEquals(
			new int[]{1, 65537, 131073, 196609, 262145, 262146, 262147, 327681, 393217, 458753, -1},
			union.toArray()
		);
		assertTrue(union.contains(262145L, 262148L));
		assertFalse(union.isShared(4));
		assertFalse(xor(high, low).contains(262146));
		assertEquals(bitmapOf(1, 65537, 131073, 196609, 262145), andNot(low, high));
	}

	/**
	 * Endpoints prove containment only for a single run.
	 *
	 * @param reverse whether the covering range comes second
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("OR can borrow a covering run but must fill a gap between two runs")
	void shouldBorrowOnlyACoveringRun(final boolean reverse) {
		final PersistentRoaringBitmap outer = bitmapOfRange(10, 500);
		final PersistentRoaringBitmap inner = bitmapOf(10, 80, 499);
		final PersistentRoaringBitmap result = reverse ? or(inner, outer) : or(outer, inner);
		assertSame(outer.getContainerAtIndex(0), result.getContainerAtIndex(0));
		assertTrue(result.isShared(0));
		outer.remove(80);
		result.remove(100);
		assertTrue(result.contains(80));
		assertTrue(outer.contains(100));
		assertTrue(inner.contains(80));
		assertTrue(or(outer, inner).contains(80));
	}

	/** The sole trailing key is borrowed after a privately computed match. */
	@Test
	@DisplayName("The final slot carries its own sharing flag")
	void shouldShareOneTrailingKey() {
		final PersistentRoaringBitmap source = bitmapOf(1, 65539);
		final PersistentRoaringBitmap result = or(bitmapOf(2), source);
		assertEquals(bitmapOf(1, 2, 65539), result);
		assertFalse(result.isShared(0));
		assertSame(source.getContainerAtIndex(1), result.getContainerAtIndex(1));
		result.add(65540);
		assertFalse(source.contains(65540));
	}

	/** A shared run remains a run, so the vendored return value stays true. */
	@Test
	@DisplayName("Optimizing an existing run preserves the backing arrays and run storage")
	void shouldKeepSharedRunStorage() {
		final PersistentRoaringBitmap source = bitmapOfRange(0, 100);
		final PersistentRoaringBitmap copy = source.clone();
		final RunContainer run = assertInstanceOf(RunContainer.class, source.getContainerAtIndex(0));
		final char[] storage = run.valueslength;
		assertTrue(copy.runOptimize());
		assertSame(source.highLowContainer.keys, copy.highLowContainer.keys);
		assertSame(source.highLowContainer.values, copy.highLowContainer.values);
		assertSame(run, copy.getContainerAtIndex(0));
		assertSame(storage, run.valueslength);
		assertEquals(bitmapOfRange(0, 100), source);
		copy.remove(9);
		assertTrue(source.contains(9));
	}

	/** No-op point and range writes preserve sharing for all three encodings. */
	@Test
	@DisplayName("A redundant write keeps every slot shared until a value changes")
	void shouldSkipRedundantWrites() {
		final PersistentRoaringBitmap source = bitmapOf(2, 3, 5);
		source.add(65536L, 65636L);
		for (int i = 0; i < 20000; i += 2) {
			source.add(131072 + i);
		}
		final PersistentRoaringBitmap copy = source.clone();
		for (final int value : new int[]{3, 65635, 131074}) {
			copy.add(value);
			copy.remove(value + 1);
			assertFalse(copy.checkedAdd(value));
			assertFalse(copy.checkedRemove(value + 1));
			copy.remove(value + 1L, value + 2L);
		}
		copy.add(2L, 4L);
		copy.add(65536L, 65636L);
		assertSame(source.highLowContainer.values, copy.highLowContainer.values);
		for (final int value : new int[]{3, 65635, 131074}) {
			assertTrue(copy.checkedRemove(value));
			assertTrue(copy.checkedAdd(value + 1));
			assertTrue(source.contains(value));
			assertFalse(source.contains(value + 1));
		}
	}

	/** A removal inside a single key can drop the whole slot, including at the unsigned ceiling. */
	@Test
	@DisplayName("Removing a shared chunk inside a single key keeps the next slot shared")
	void shouldDropWholeSharedKey() {
		final PersistentRoaringBitmap source = bitmapOf(2, 4, 65540, -1);
		final PersistentRoaringBitmap copy = source.clone();
		copy.remove(2L, 5L);
		assertEquals(bitmapOf(65540, -1), copy);
		assertSame(source.getContainerAtIndex(1), copy.getContainerAtIndex(0));
		assertTrue(copy.isShared(0));
		copy.remove(0xFFFF_FFFFL, 1L << 32);
		assertEquals(bitmapOf(65540), copy);
		assertLockstep(copy, "single slot");
		assertEquals(bitmapOf(2, 4, 65540, -1), source);
	}

	/** The first key can be present without having any affected low bits. */
	@Test
	@DisplayName("Range removal skips an untouched first key and crosses the unsigned boundary")
	void shouldSkipUntouchedFirstKey() {
		final PersistentRoaringBitmap source = bitmapOf(3, 5, Integer.MIN_VALUE, -1);
		final PersistentRoaringBitmap copy = source.clone();
		copy.remove(6L, (1L << 31) + 1);
		assertSame(source.getContainerAtIndex(0), copy.getContainerAtIndex(0));
		assertEquals(bitmapOf(3, 5, -1), copy);
		copy.add(6);
		copy.remove(7L, 1L << 32);
		assertEquals(bitmapOf(3, 5, 6), copy);
		assertEquals(bitmapOf(3, 5, Integer.MIN_VALUE, -1), source);
	}

	/** An exclusive upper bound equal to the first value of a key leaves it shared. */
	@Test
	@DisplayName("Only the partially removed first chunk is copied")
	void shouldSkipUntouchedLastKey() {
		final PersistentRoaringBitmap source = bitmapOf(4, 8, 65540, 65544, -1);
		final PersistentRoaringBitmap copy = source.clone();
		copy.remove(8L, 65540L);
		assertEquals(bitmapOf(4, 65540, 65544, -1), copy);
		assertSame(source.getContainerAtIndex(1), copy.getContainerAtIndex(1));
		assertNotSame(source.getContainerAtIndex(0), copy.getContainerAtIndex(0));
		copy.remove(65540);
		assertTrue(source.contains(65540));
		assertTrue(source.contains(8));
	}

	/** Partial key ranges can still cover all of a container's values. */
	@Test
	@DisplayName("Dropping whole chunks preserves private and shared slots in the shifted tail")
	void shouldShiftOwnershipAlongWithTail() {
		final PersistentRoaringBitmap source = bitmapOf(1, 65538, 131075, Integer.MIN_VALUE, -2, -1);
		final PersistentRoaringBitmap copy = source.clone();
		copy.add(Integer.MIN_VALUE + 1);
		final Container owned = copy.getContainerAtIndex(3);
		copy.remove(65538L, 131076L);
		assertEquals(bitmapOf(1, Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -2, -1), copy);
		assertSame(owned, copy.getContainerAtIndex(1));
		assertFalse(copy.isShared(1));
		assertSame(source.getContainerAtIndex(4), copy.getContainerAtIndex(2));
		assertTrue(copy.isShared(2));
		assertLockstep(copy, "shifted tail");
		copy.remove(1L << 31, (1L << 32) - 1);
		assertEquals(bitmapOf(1, -1), copy);
		assertEquals(bitmapOf(1, 65538, 131075, Integer.MIN_VALUE, -2, -1), source);
	}
}
