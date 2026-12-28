package io.evitadb.roaringbitmap;

import javax.annotation.Nonnull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Lists;
import com.google.common.primitives.Ints;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.Spliterator;

/**
 * Regression tests for {@link PersistentRoaringBitmap} stream and iterator traversal, ported from
 * the upstream RoaringBitmap test suite. They pin down forward and reverse iteration and the
 * `stream()` view against empty, small and randomly populated bitmaps.
 */
@DisplayName("PersistentRoaringBitmap streaming and iteration")
public class TestStreams {
	private static List<Integer> asList(IntIterator ints) {
		int[] values = new int[10];
		int size = 0;
		while (ints.hasNext()) {
			if (!(size < values.length)) {
				values = Arrays.copyOf(values, values.length * 2);
			}
			values[size++] = ints.next();
		}
		return Ints.asList(Arrays.copyOf(values, size));
	}

	private static List<Integer> asList(final CharIterator shorts) {
		return asList(
			new IntIterator() {
				@Nonnull
				@Override
				public IntIterator clone() {
					throw new UnsupportedOperationException();
				}

				@Override
				public boolean hasNext() {
					return shorts.hasNext();
				}

				@Override
				public int next() {
					return shorts.next();
				}
			});
	}

	private static int[] takeSortedAndDistinct(Random source, int count) {
		LinkedHashSet<Integer> ints = new LinkedHashSet<Integer>(count);
		for (int size = 0; size < count; size++) {
			int next;
			do {
				next = Math.abs(source.nextInt());
			} while (!ints.add(next));
		}
		int[] unboxed = Ints.toArray(ints);
		Arrays.sort(unboxed);
		return unboxed;
	}

	@Test
	public void testEmptyViaIteration() {
		assertFalse(PersistentRoaringBitmap.bitmapOf().stream().iterator().hasNext());
		assertFalse(PersistentRoaringBitmap.bitmapOf().reverseStream().iterator().hasNext());
	}

	@Test
	public void testViaIteration() {
		final Random source = new Random(0xcb000a2b9b5bdfb6l);
		final int[] data = takeSortedAndDistinct(source, 450000);
		PersistentRoaringBitmap bitmap = PersistentRoaringBitmap.bitmapOf(data);

		final List<Integer> iteratorCopy = ImmutableList.copyOf(bitmap.iterator());
		final List<Integer> intIteratorCopy =
			bitmap.stream().mapToObj(Integer::valueOf).collect(Collectors.toList());
		final List<Integer> reverseIntIteratorCopy =
			bitmap.reverseStream().mapToObj(Integer::valueOf).collect(Collectors.toList());

		assertEquals(bitmap.getCardinality(), iteratorCopy.size());
		assertEquals(bitmap.getCardinality(), intIteratorCopy.size());
		assertEquals(bitmap.getCardinality(), reverseIntIteratorCopy.size());
		assertEquals(Ints.asList(data), iteratorCopy);
		assertEquals(Ints.asList(data), intIteratorCopy);
		assertEquals(Lists.reverse(Ints.asList(data)), reverseIntIteratorCopy);
	}

	@Test
	public void testSmallIteration() {
		PersistentRoaringBitmap bitmap = PersistentRoaringBitmap.bitmapOf(1, 2, 3);

		final List<Integer> iteratorCopy = ImmutableList.copyOf(bitmap.iterator());
		final List<Integer> intIteratorCopy =
			bitmap.stream().mapToObj(Integer::valueOf).collect(Collectors.toList());
		final List<Integer> reverseIntIteratorCopy =
			bitmap.reverseStream().mapToObj(Integer::valueOf).collect(Collectors.toList());

		assertEquals(ImmutableList.of(1, 2, 3), iteratorCopy);
		assertEquals(ImmutableList.of(1, 2, 3), intIteratorCopy);
		assertEquals(ImmutableList.of(3, 2, 1), reverseIntIteratorCopy);
		assertEquals(bitmap.last(), bitmap.reverseStream().max().getAsInt());
		assertEquals(bitmap.last(), bitmap.stream().max().getAsInt());
	}

	// getCardinality() is a 32-bit cast. 2^32 becomes 0, and 2^31 becomes negative.
	@Test
	@DisplayName("the stream size is the full 64-bit cardinality")
	public void streamSizeUsesFullCardinality() {
		PersistentRoaringBitmap full = new PersistentRoaringBitmap();
		full.add(0L, 1L << 32);
		assertEquals(1L << 32, full.stream().count());
		assertEquals(1L << 32, full.reverseStream().count());
		assertEquals(1L << 32, full.stream().spliterator().getExactSizeIfKnown());

		PersistentRoaringBitmap pastMaxInt = new PersistentRoaringBitmap();
		pastMaxInt.add(0L, 1L << 31);
		assertEquals(1L << 31, pastMaxInt.stream().count());
		assertEquals(1L << 31, pastMaxInt.reverseStream().count());
	}

	// Iteration is unsigned. SORTED would make sorted() leave that order unchanged.
	@Test
	@DisplayName("a stream mixing signs does not claim to be sorted")
	public void streamIsUnsignedAndNotNaturallySorted() {
		PersistentRoaringBitmap bitmap = PersistentRoaringBitmap.bitmapOf(1, -1);
		assertEquals(0, bitmap.stream().spliterator().characteristics() & Spliterator.SORTED);
		assertEquals(1, bitmap.stream().toArray()[0]);
		assertEquals(-1, bitmap.stream().toArray()[1]);
		int[] sorted = bitmap.stream().sorted().toArray();
		assertEquals(-1, sorted[0]);
		assertEquals(1, sorted[1]);
	}

	@Test
	@DisplayName("a stream whose ends share a sign claims to be sorted")
	public void streamIsSortedWhenEndpointsShareASign() {
		assertEquals(
			Spliterator.SORTED,
			PersistentRoaringBitmap.bitmapOf().stream().spliterator().characteristics() & Spliterator.SORTED);

		PersistentRoaringBitmap negatives = PersistentRoaringBitmap.bitmapOf(-2, -1);
		assertEquals(
			Spliterator.SORTED,
			negatives.stream().spliterator().characteristics() & Spliterator.SORTED);
		assertEquals(-2, negatives.stream().sorted().findFirst().getAsInt());

		// 0 through Integer.MAX_VALUE - 1. sorted() must not buffer the whole bitmap.
		PersistentRoaringBitmap nonnegative = new PersistentRoaringBitmap();
		nonnegative.add(0L, (long) Integer.MAX_VALUE);
		assertEquals(
			Spliterator.SORTED,
			nonnegative.stream().spliterator().characteristics() & Spliterator.SORTED);
		assertEquals(0, nonnegative.stream().sorted().findFirst().getAsInt());
		assertEquals((long) Integer.MAX_VALUE, nonnegative.stream().count());
	}

	// A bitmap container whose last words are empty must still report the sign from its key.
	@Test
	@DisplayName("the stream reads the sign from the container keys")
	public void streamSignUsesContainerKeys() {
		PersistentRoaringBitmap sparse = new PersistentRoaringBitmap();
		for (int i = 1; i < 10000; i += 2) {
			sparse.add(i);
		}
		assertEquals(1, sparse.stream().findFirst().getAsInt());
		assertEquals(
			Spliterator.SORTED, sparse.stream().spliterator().characteristics() & Spliterator.SORTED);
	}
}
