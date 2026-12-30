/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026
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

package io.evitadb.spike.roaring;

import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import org.openjdk.jmh.annotations.*;

import javax.annotation.Nonnull;
import java.util.concurrent.TimeUnit;

/**
 * Measures the crossover between merging keys one by one and concatenating disjoint ranges.
 * Run the same class against both builds with `-prof gc`. Compare bytes per operation as well as time.
 * Each invocation produces a new bitmap. Inputs are reused so a previous invocation may have lent them.
 *
 * The update case follows the bitmap operations in `BitmapChanges.getMergedBitmap()` for an insertion
 * with no removals. The overlap case measures the extra dispatch cost when concatenation cannot apply.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
@State(Scope.Thread)
public class RoaringPersistentMergeBenchmark {
	/** Sum of the input container counts, including the single insertion in the update case. */
	@Param({"2", "3", "4", "5", "6", "7", "8", "10", "12", "16", "32", "1000"})
	public int chunks;

	private PersistentRoaringBitmap low;
	private PersistentRoaringBitmap high;
	private PersistentRoaringBitmap original;
	private PersistentRoaringBitmap insertion;
	private PersistentRoaringBitmap overlap;
	private PersistentRoaringBitmap empty;

	/** Builds sparse containers outside the timed methods. */
	@Setup
	public void setUp() {
		if (this.chunks < 2 || this.chunks > 1 << 16) {
			throw new IllegalArgumentException("Expected 2 to 65,536 chunks");
		}
		final int middle = this.chunks / 2;
		this.low = range(0, middle);
		this.high = range(middle, this.chunks);
		this.original = range(0, this.chunks - 1);
		this.insertion = PersistentRoaringBitmap.bitmapOf(((this.chunks - 1) << 16) | 1);
		this.overlap = PersistentRoaringBitmap.bitmapOf(5);
		this.empty = new PersistentRoaringBitmap();
	}

	/**
	 * @param from first high key
	 * @param to exclusive upper key
	 * @return three isolated values per key
	 */
	@Nonnull
	private static PersistentRoaringBitmap range(final int from, final int to) {
		final PersistentRoaringBitmap bitmap = new PersistentRoaringBitmap();
		for (int key = from; key < to; ++key) {
			final int start = key << 16;
			bitmap.add(start + 1, start + 10, start + 100);
		}
		return bitmap;
	}

	/** @return union of two similarly sized consecutive ranges */
	@Benchmark
	@Nonnull
	public PersistentRoaringBitmap balanced() {
		return PersistentRoaringBitmap.or(this.low, this.high);
	}

	/** @return union with a new highest key */
	@Benchmark
	@Nonnull
	public PersistentRoaringBitmap append() {
		return PersistentRoaringBitmap.or(this.original, this.insertion);
	}

	/** @return union with the same ranges as append in reverse operand order */
	@Benchmark
	@Nonnull
	public PersistentRoaringBitmap prepend() {
		return PersistentRoaringBitmap.or(this.insertion, this.original);
	}

	/** @return symmetric difference of two ordered ranges in reverse order */
	@Benchmark
	@Nonnull
	public PersistentRoaringBitmap xor() {
		return PersistentRoaringBitmap.xor(this.high, this.low);
	}

	/** @return difference when the right operand cannot remove any values */
	@Benchmark
	@Nonnull
	public PersistentRoaringBitmap difference() {
		return PersistentRoaringBitmap.andNot(this.original, this.insertion);
	}

	/** @return union with an insertion into an existing container */
	@Benchmark
	@Nonnull
	public PersistentRoaringBitmap overlapping() {
		return PersistentRoaringBitmap.or(this.original, this.overlap);
	}

	/** @return optimized result of adding one new highest key */
	@Benchmark
	@Nonnull
	public PersistentRoaringBitmap update() {
		final PersistentRoaringBitmap result = PersistentRoaringBitmap.andNot(
			PersistentRoaringBitmap.or(this.original, this.insertion), this.empty
		);
		result.runOptimize();
		return result;
	}
}
