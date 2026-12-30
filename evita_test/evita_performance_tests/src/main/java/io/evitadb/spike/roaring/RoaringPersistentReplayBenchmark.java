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
import org.openjdk.jmh.infra.Blackhole;

import javax.annotation.Nonnull;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Replays the adjacent unions from RoaringBitmap PR 885 against the vendored bitmap. Pass
 * `-p archive=/path/to/dimension_008.zip -prof gc` with an archive from RoaringBitmap's
 * `real-roaring-dataset/src/main/resources/real-roaring-dataset` directory. The other upstream cases
 * are `census1881.zip`, `census-income.zip` and `wikileaks-noquotes.zip`.
 *
 * One invocation visits every adjacent pair in archive order. Loading and run optimization happen
 * once per trial. Use the same archive with both builds when comparing time and allocated bytes.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
@State(Scope.Thread)
public class RoaringPersistentReplayBenchmark {
	/** Local ZIP with one comma-separated list of bit positions per entry. */
	@Param({"dimension_008.zip"})
	public String archive;

	private PersistentRoaringBitmap[] rows;

	/**
	 * Reads the public dataset in central directory order.
	 *
	 * @throws IOException if the archive cannot be read or contains no pairs
	 */
	@Setup
	public void setUp() throws IOException {
		try (final ZipFile zip = new ZipFile(this.archive)) {
			if (zip.size() < 2) {
				throw new IOException("Expected at least two bitmaps in " + this.archive);
			}
			this.rows = new PersistentRoaringBitmap[zip.size()];
			int index = 0;
			final Enumeration<? extends ZipEntry> entries = zip.entries();
			while (entries.hasMoreElements()) {
				final ZipEntry entry = entries.nextElement();
				try (final BufferedReader reader = new BufferedReader(
					new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8)
				)) {
					final String line = reader.readLine();
					if (line == null || entry.isDirectory()) {
						throw new IOException("Missing bitmap in " + entry.getName());
					}
					final String[] positions = line.split(",");
					final int[] values = new int[positions.length];
					for (int i = 0; i < positions.length; i++) {
						values[i] = Integer.parseInt(positions[i]);
					}
					final PersistentRoaringBitmap bitmap = PersistentRoaringBitmap.bitmapOf(values);
					bitmap.runOptimize();
					this.rows[index++] = bitmap;
				}
			}
		}
	}

	/**
	 * @param sink consumes each result so the JVM must materialize the full union
	 */
	@Benchmark
	public void adjacentUnions(@Nonnull final Blackhole sink) {
		for (int i = 1; i < this.rows.length; i++) {
			sink.consume(PersistentRoaringBitmap.or(this.rows[i - 1], this.rows[i]));
		}
	}
}
