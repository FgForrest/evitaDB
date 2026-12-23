/*
 * (c) the authors Licensed under the Apache License, Version 2.0.
 */

package io.evitadb.roaringbitmap;

import io.evitadb.roaringbitmap.longlong.LongUtils;

import javax.annotation.Nonnull;

/**
 * The hash functions of the containers. The values may change from one version to the next.
 *
 * A container is hashed as the set of its values, whatever its encoding, which is what
 * {@link Container#equals(Object)} compares: `runOptimize()` re-encodes a chunk without changing its hash. The
 * set is viewed as a bitset made of 2,048 words of 32 bits, `w_0, w_1, ...`, and hashed with the multilinear
 * function `K_0 * w_0 + K_1 * w_1 + ...` modulo `2^64`, of which the 32 most significant bits are kept. The
 * `K_i` are fixed pseudo-random 64-bit integers. Had they been picked uniformly at random, any two distinct
 * sets would collide with probability `2^-32` (see Lemire and Kaser, Strongly universal string hashing is fast,
 * Computer Journal 57 (11), 2014).
 *
 * Because the function is linear, each encoding is hashed directly, without materializing the words:
 *
 * - a value `v` contributes `K_{v / 32} * 2^{v mod 32}`, which is a shift;
 * - a 64-bit word of a bitmap container contributes two products;
 * - a run contributes the difference between two prefix sums, so its length does not matter.
 *
 * Upstream's class of the same name also hashes the buffer containers, which are not vendored, and holds
 * `hashEntry`, which lives in {@link LongUtils#hashEntry(long, int)} here so that this class can stay
 * package-private.
 */
final class ContainerHash {
	/**
	 * Number of 32-bit words in the canonical bitset form of a chunk.
	 */
	private static final int WORDS = 1 << 11;
	/**
	 * The multipliers `K_i`. The last entry is never multiplied by a nonzero value: it spares a branch in
	 * {@link #hashBelow(int)}.
	 */
	private static final long[] KEYS = new long[WORDS + 1];
	/**
	 * `FULL_WORDS[i]` is the sum of `KEYS[k] * 0xFFFFFFFF` for `k < i`.
	 */
	private static final long[] FULL_WORDS = new long[WORDS + 1];

	static {
		// Each key is derived from the previous one. Do not use a plain SplitMix64 generator, which is
		// mix(c), mix(2 * c), mix(3 * c), ...: mix(2 * x) is too often 2 * mix(x), and a key that is twice
		// another key makes distinct values collide, since a value is hashed as a shifted key.
		long key = 0L;
		for (int i = 0; i < WORDS; i++) {
			key = LongUtils.mix(key + 0x9E3779B97F4A7C15L);
			KEYS[i] = key;
			FULL_WORDS[i + 1] = FULL_WORDS[i] + key * 0xFFFFFFFFL;
		}
	}

	private ContainerHash() {
	}

	/**
	 * Hashes the values of an array container.
	 *
	 * @param values      distinct values
	 * @param cardinality number of values
	 * @return the hash code of the set of values
	 */
	static int hashArray(@Nonnull final char[] values, final int cardinality) {
		long sum = 0L;
		for (int k = 0; k < cardinality; ++k) {
			final char value = values[k];
			sum += KEYS[value >>> 5] << (value & 31);
		}
		return finish(sum);
	}

	/**
	 * Hashes the values of a bitmap container.
	 *
	 * @param bitmap the 1,024 words of the bitset
	 * @return the hash code of the set of values
	 */
	static int hashBitmap(@Nonnull final long[] bitmap) {
		long sum = 0L;
		for (int k = 0; k < bitmap.length; ++k) {
			final long word = bitmap[k];
			sum += KEYS[2 * k] * (word & 0xFFFFFFFFL) + KEYS[2 * k + 1] * (word >>> 32);
		}
		return finish(sum);
	}

	/**
	 * Hashes the values of a run container.
	 *
	 * @param valuesLengths disjoint runs, as interleaved starting values and lengths (minus one)
	 * @param runs          number of runs
	 * @return the hash code of the set of values
	 */
	static int hashRuns(@Nonnull final char[] valuesLengths, final int runs) {
		long sum = 0L;
		for (int k = 0; k < runs; ++k) {
			final int start = valuesLengths[2 * k];
			sum += hashBelow(start + valuesLengths[2 * k + 1] + 1) - hashBelow(start);
		}
		return finish(sum);
	}

	/**
	 * Sums the contributions of all the values smaller than `end`, which is at most 65,536.
	 */
	private static long hashBelow(final int end) {
		return FULL_WORDS[end >>> 5] + KEYS[end >>> 5] * ((1L << (end & 31)) - 1);
	}

	/**
	 * Keeps the 32 most significant bits, the only ones the collision bound covers.
	 */
	private static int finish(final long sum) {
		return (int) (sum >>> 32);
	}
}
