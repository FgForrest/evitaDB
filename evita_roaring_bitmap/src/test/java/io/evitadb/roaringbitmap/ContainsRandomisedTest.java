package io.evitadb.roaringbitmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * Checks point membership queries against a reference model, for array, bitmap and run containers of many sizes, in
 * the 32-bit and the 64-bit bitmap. Runs are probed at and around their edges, and every container is additionally
 * probed at all of its 65,536 values, so the lower-bound search and the run bisection that `contains` uses are
 * exercised on both sides of their linear-scan cut-offs. Ported from upstream RoaringBitmap #900; the buffer-backed
 * and `Roaring64NavigableMap` flavours are not vendored and were dropped.
 */
@DisplayName("Point contains against a reference model")
public class ContainsRandomisedTest {

	/**
	 * Builds a reference model mapping the high 16 bits of a value to the set of its low 16 bits.
	 *
	 * @param r source of randomness
	 * @return the model, with chunks 0 and `0xFFFF` drawn more often than the rest
	 */
	@Nonnull
	private static TreeMap<Integer, BitSet> randomModel(@Nonnull final Random r) {
		final TreeMap<Integer, BitSet> model = new TreeMap<>();
		final int nkeys = 1 + r.nextInt(r.nextBoolean() ? 8 : 300);
		while (model.size() < nkeys) {
			final int key;
			switch (r.nextInt(4)) {
				case 0:
					key = 0;
					break;
				case 1:
					key = 0xFFFF;
					break;
				default:
					key = r.nextInt(1 << 16);
			}
			model.put(key, randomContainer(r));
		}
		return model;
	}

	/**
	 * Draws the low 16 bits of one chunk, shaped to end up as an array, a bitmap or a run container.
	 *
	 * @param r source of randomness
	 * @return the set of low values
	 */
	@Nonnull
	private static BitSet randomContainer(@Nonnull final Random r) {
		final BitSet bs = new BitSet(1 << 16);
		switch (r.nextInt(3)) {
			case 0: { // array container
				final int card = 1 + r.nextInt(r.nextBoolean() ? 40 : 4000);
				if (r.nextBoolean()) {
					bs.set(0);
				}
				if (r.nextBoolean()) {
					bs.set(0xFFFF);
				}
				while (bs.cardinality() < card) {
					bs.set(r.nextInt(1 << 16));
				}
				break;
			}
			case 1: // bitmap container
				for (int i = 0; i < (1 << 16); i++) {
					if (r.nextBoolean()) {
						bs.set(i);
					}
				}
				break;
			default: { // run container
				final int nruns = 1 + r.nextInt(r.nextBoolean() ? 40 : 2000);
				final int maxStride = (1 << 16) / nruns;
				int pos = r.nextBoolean() ? 0 : r.nextInt(Math.max(1, maxStride / 2));
				for (int i = 0; i < nruns && pos < (1 << 16); i++) {
					final int len = 1 + r.nextInt(Math.max(1, maxStride / 2));
					final int end = Math.min(1 << 16, pos + len);
					bs.set(pos, end);
					pos = end + 1 + r.nextInt(Math.max(1, maxStride / 2));
				}
				if (r.nextInt(4) == 0) {
					bs.set(0xFFF0, 1 << 16); // run reaching the end of the container
				}
			}
		}
		return bs;
	}

	/**
	 * Lists the values to probe: every run edge and its neighbours, both ends of every chunk, the neighbouring
	 * (possibly absent) chunks, and random values.
	 *
	 * @param r     source of randomness
	 * @param model the reference model
	 * @return the probes
	 */
	@Nonnull
	private static int[] probes(@Nonnull final Random r, @Nonnull final TreeMap<Integer, BitSet> model) {
		final List<Integer> list = new ArrayList<>(64);
		for (Map.Entry<Integer, BitSet> e : model.entrySet()) {
			final int high = e.getKey() << 16;
			final BitSet bs = e.getValue();
			for (int i = bs.nextSetBit(0); i >= 0; ) {
				final int end = bs.nextClearBit(i); // run is [i, end)
				for (int d = -1; d <= 1; d++) {
					if (i + d >= 0 && i + d < (1 << 16)) {
						list.add(high | (i + d));
					}
					if (end - 1 + d >= 0 && end - 1 + d < (1 << 16)) {
						list.add(high | (end - 1 + d));
					}
				}
				i = end < (1 << 16) ? bs.nextSetBit(end) : -1;
			}
			list.add(high);
			list.add(high | 0xFFFF);
			// neighbouring keys, which may be absent
			list.add(high - (1 << 16));
			list.add(high + (1 << 16));
		}
		for (int i = 0; i < 20000; i++) {
			list.add(r.nextInt());
		}
		final int[] answer = new int[list.size()];
		for (int i = 0; i < answer.length; i++) {
			answer[i] = list.get(i);
		}
		return answer;
	}

	/**
	 * Answers membership from the reference model.
	 *
	 * @param model the reference model
	 * @param x     the 32-bit value, read as unsigned
	 * @return whether the model holds `x`
	 */
	private static boolean expected(@Nonnull final TreeMap<Integer, BitSet> model, final int x) {
		final BitSet bs = model.get(x >>> 16);
		return bs != null && bs.get(x & 0xFFFF);
	}

	@ParameterizedTest(name = "seed {0}")
	@ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16})
	@DisplayName("contains agrees with the model for every probe")
	public void containsMatchesModel(final int seed) {
		final Random r = new Random(seed);
		final TreeMap<Integer, BitSet> model = randomModel(r);
		final PersistentRoaringBitmap rb = new PersistentRoaringBitmap();
		for (Map.Entry<Integer, BitSet> e : model.entrySet()) {
			final int high = e.getKey() << 16;
			final BitSet bs = e.getValue();
			for (int i = bs.nextSetBit(0); i >= 0; ) {
				final int end = bs.nextClearBit(i);
				final long start = Integer.toUnsignedLong(high | i);
				rb.add(start, start + (end - i));
				i = end < (1 << 16) ? bs.nextSetBit(end) : -1;
			}
		}
		rb.runOptimize();

		final PersistentLongRoaringBitmap r64 = new PersistentLongRoaringBitmap();
		final long offset = 7L << 32;
		rb.forEach((IntConsumer) x -> r64.addLong(offset + Integer.toUnsignedLong(x)));
		r64.runOptimize();

		for (int x : probes(r, model)) {
			final boolean exp = expected(model, x);
			assertEquals(exp, rb.contains(x), "PersistentRoaringBitmap " + x);
			final long lx = offset + Integer.toUnsignedLong(x);
			assertEquals(exp, r64.contains(lx), "PersistentLongRoaringBitmap " + x);
			assertFalse(r64.contains(Integer.toUnsignedLong(x)), "PersistentLongRoaringBitmap low " + x);
		}

		// every container, at every one of its values
		final RoaringArray hlc = rb.highLowContainer;
		for (int i = 0; i < hlc.size(); i++) {
			final Container c = hlc.getContainerAtIndex(i);
			final BitSet bs = model.get((int) hlc.getKeyAtIndex(i));
			for (int low = 0; low < (1 << 16); low++) {
				assertEquals(
					bs.get(low), c.contains((char) low),
					c.getClass().getSimpleName() + " of key " + (int) hlc.getKeyAtIndex(i) + " at " + low
				);
			}
		}
	}
}
