/*
 * (c) the authors Licensed under the Apache License, Version 2.0.
 */

package io.evitadb.roaringbitmap;

import org.junit.jupiter.api.DisplayName;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

public class TestEmptyContainerAnd {

	@Test
	@DisplayName("a lazy intersection with an empty array clears word 0")
	public void lazyAndEmptyArrayClearsWordZero() {
		long[] words = new long[1024];
		Arrays.fill(words, -1L);
		Container result =
			new BitmapContainer(words, -1).iand(new ArrayContainer()).repairAfterLazy();
		assertEquals(0, result.getCardinality());
		assertFalse(result.contains((char) 0));
	}

	@Test
	@DisplayName("an empty run container removes nothing and intersects to nothing")
	public void inPlaceRunRemovesNothingWhenEmpty() {
		ArrayContainer values = new ArrayContainer();
		values.add((char) 0);
		values.add((char) 1);
		values.add((char) 2);

		Container kept = values.clone().iandNot(new RunContainer());
		assertEquals(3, kept.getCardinality());
		assertTrue(kept.contains((char) 0));
		assertTrue(kept.contains((char) 1));
		assertTrue(kept.contains((char) 2));

		Container dropped = values.iand(new RunContainer());
		assertEquals(0, dropped.getCardinality());
	}

	/**
	 * Upstream #952 fixed three operations with an empty operand; this sweeps every binary operation over
	 * every pair of encodings, with either side empty. The bitmaps above the containers never store an empty
	 * container, so only a direct container call can reach these paths.
	 */
	@Test
	@DisplayName("every binary operation treats an empty operand of any encoding as the empty set")
	public void emptyOperandIsTheEmptySetForEveryEncoding() {
		final Container[] filled = {
			new ArrayContainer().iadd(0, 3),
			new BitmapContainer().iadd(0, 5000),
			new RunContainer().iadd(0, 3)
		};
		final Container[] empty = {new ArrayContainer(), new BitmapContainer(), new RunContainer()};
		for (final Container x : filled) {
			for (final Container none : empty) {
				final String pair = x.getContainerName() + " / empty " + none.getContainerName();
				final int all = x.getCardinality();
				assertEquals(0, x.and(none).getCardinality(), pair + " and");
				assertEquals(0, none.and(x).getCardinality(), pair + " and, swapped");
				assertEquals(0, x.clone().iand(none).getCardinality(), pair + " iand");
				assertEquals(0, none.clone().iand(x).getCardinality(), pair + " iand, swapped");
				assertEquals(all, x.andNot(none).getCardinality(), pair + " andNot");
				assertEquals(0, none.andNot(x).getCardinality(), pair + " andNot, swapped");
				assertEquals(all, x.clone().iandNot(none).getCardinality(), pair + " iandNot");
				assertEquals(0, none.clone().iandNot(x).getCardinality(), pair + " iandNot, swapped");
				assertEquals(all, x.or(none).getCardinality(), pair + " or");
				assertEquals(all, none.or(x).getCardinality(), pair + " or, swapped");
				assertEquals(all, x.clone().ior(none).getCardinality(), pair + " ior");
				assertEquals(all, none.clone().ior(x).getCardinality(), pair + " ior, swapped");
				assertEquals(all, x.xor(none).getCardinality(), pair + " xor");
				assertEquals(all, none.xor(x).getCardinality(), pair + " xor, swapped");
				assertEquals(all, x.clone().ixor(none).getCardinality(), pair + " ixor");
				assertEquals(all, none.clone().ixor(x).getCardinality(), pair + " ixor, swapped");
				assertEquals(
					all, x.clone().lazyIOR(none).repairAfterLazy().getCardinality(), pair + " lazyIOR");
				assertFalse(x.intersects(none), pair + " intersects");
			}
		}
		for (final Container none : empty) {
			final long[] words = new long[1024];
			Arrays.fill(words, -1L);
			assertEquals(
				0, new BitmapContainer(words, -1).iand(none).repairAfterLazy().getCardinality(),
				"lazy iand with an empty " + none.getContainerName());
		}
	}
}
