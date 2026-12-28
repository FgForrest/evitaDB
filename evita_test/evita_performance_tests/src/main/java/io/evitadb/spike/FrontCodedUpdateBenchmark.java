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

package io.evitadb.spike;

import io.evitadb.index.bPlusTree.TransactionalBucketBPlusTree;
import io.evitadb.index.bPlusTree.TransactionalBucketBPlusTree.BucketCursor;
import io.evitadb.index.bPlusTree.ValueColumnFactory;
import io.evitadb.utils.ArrayUtils;
import org.openjdk.jmh.annotations.*;

import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * Insert and remove a temporary variant code in a naturally ordered, front-coded unique attribute tree.
 * Sorted initial loading leaves 128 permanent records per 256-slot leaf. The timed writes visit interleaved
 * gaps in shuffled order without splitting or merging leaves. Each trial checks all keys and payloads.
 *
 * Run `java -jar benchmarks.jar FrontCodedUpdateBenchmark -prof gc` on both revisions.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class FrontCodedUpdateBenchmark {
	private static final int COUNT = 16_384;
	private final String[] permanent = new String[COUNT];
	private final String[] probes = new String[COUNT];
	private TransactionalBucketBPlusTree<String> tree;
	private int cursor;

	/** The last case mixes supplementary characters, control codes and a high BMP code point. */
	@Param({"ASCII", "BMP", "SUPPLEMENTARY"})
	public String pattern;

	/** Build and verify the fixture once. All codes and their access order are prepared outside timing. */
	@Setup
	@SuppressWarnings("unchecked")
	public void setup() {
		final ValueColumnFactory<String> factory = (ValueColumnFactory<String>) ValueColumnFactory.forKey(
			String.class, null
		);
		this.tree = TransactionalBucketBPlusTree.withLongPayload(256, 127, 127, 63, String.class, null, factory);
		final String[] variants = switch (this.pattern) {
			case "ASCII" -> new String[]{"amber", "black", "blue", "cream", "green", "red", "silver", "white"};
			case "BMP" -> new String[]{
				"černá", "žlutá", "blå", "grün", "赤色", "青色", "λευκό", "κόκκινο"
			};
			case "SUPPLEMENTARY" -> new String[]{"\0red", "\1blue", "🍏", "🍎", "🍊", "🍒", "🍋", "\uE000"};
			default -> throw new IllegalArgumentException("Unknown key pattern.");
		};
		final String[] sorted = new String[2 * COUNT];
		for (int i = 0; i < sorted.length; i++) {
			sorted[i] = "/catalog/variant-" + (100_000 + i / variants.length) + "/" + variants[i % variants.length];
		}
		Arrays.sort(sorted);
		for (int i = 0; i < COUNT; i++) {
			this.permanent[i] = sorted[2 * i];
			this.probes[i] = sorted[2 * i + 1];
			this.tree.addLongRecord(this.permanent[i], i + 1L);
		}
		ArrayUtils.shuffleArray(new Random(42), this.probes);
		verify();
	}

	/**
	 * @return whether the inserted bucket was removed
	 */
	@Benchmark
	public boolean addAndRemove() {
		final String key = this.probes[this.cursor];
		this.cursor = (this.cursor + 1) % COUNT;
		this.tree.addLongRecord(key, COUNT + 1L);
		return this.tree.removeLongRecord(key);
	}

	/** Verify the entire ordered key and payload sequence against the original sorted fixture. */
	@TearDown
	public void verify() {
		final BucketCursor<String> scan = this.tree.cursor();
		for (int i = 0; i < COUNT; i++) {
			if (!scan.next() || !this.permanent[i].equals(scan.value()) || scan.longRecordId() != i + 1L) {
				throw new IllegalStateException("Unexpected key or payload at slot " + i);
			}
		}
		if (scan.next() || this.tree.size() != COUNT) {
			throw new IllegalStateException("Unexpected bucket count.");
		}
	}
}
