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

import io.evitadb.store.checksum.Crc32CChecksumFactory;
import io.evitadb.store.offsetIndex.io.OffHeapMemoryManager;
import io.evitadb.store.offsetIndex.io.OffHeapMemoryOutputStream;
import org.openjdk.jmh.annotations.*;

import java.io.IOException;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * Measures the WAL region hot path separately from catalog allocation and shutdown. Run the same
 * benchmark class with each server jar on the class path, using the same JDK and `-prof gc`.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(3)
public class OffHeapRegionBenchmark {
	/** Serialized WAL payload size in bytes. */
	@Param({"256", "4096", "65536"})
	public int size;

	private OffHeapMemoryManager manager;
	private byte[] payload;
	private byte[] destination;

	/** Allocate a reusable region pool and deterministic data once per trial. */
	@Setup
	public void setUp() {
		this.manager = new OffHeapMemoryManager(16 * 65536, 16, Crc32CChecksumFactory.INSTANCE);
		this.payload = new byte[this.size];
		this.destination = new byte[this.size];
		new Random(42L).nextBytes(this.payload);
	}

	/** Release all native memory after the trial. */
	@TearDown
	public void tearDown() {
		this.manager.close();
	}

	/**
	 * Reserve a region, write with CRC32C, copy the data out and release the region.
	 *
	 * @return the checksum and a byte from the copy
	 * @throws IOException if the stream fails
	 */
	@Benchmark
	public long roundTrip() throws IOException {
		try (final OffHeapMemoryOutputStream stream = this.manager.acquireRegionOutputStream().orElseThrow()) {
			stream.write(this.payload);
			stream.getByteBuffer().get(this.destination);
			return stream.getChecksum() ^ this.destination[this.size - 1];
		}
	}
}
