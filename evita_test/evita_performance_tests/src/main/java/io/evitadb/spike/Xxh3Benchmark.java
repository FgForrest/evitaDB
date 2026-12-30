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

import io.evitadb.utils.Xxh3;
import net.openhft.hashing.Access;
import net.openhft.hashing.LongHashFunction;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.nio.ByteOrder;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * Compares the original OpenHFT code paths against the XXH3 facade used by evitaDB.
 * Run on JDK 25 with `-prof gc` to capture allocation per operation. The original methods use Unsafe.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 2, jvmArgsAppend = {"-Xms128m", "-Xmx128m", "-XX:+UseSerialGC"})
@Warmup(iterations = 3, time = 200, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 3, time = 200, timeUnit = TimeUnit.MILLISECONDS)
@State(Scope.Thread)
public class Xxh3Benchmark {
	@Param({"8", "64", "256"})
	private int length;

	private String text;
	private long[] words;
	private byte[] bytes;
	private long first;
	private long second;
	private long third;

	/** Prepares repeatable compact text and full-width words outside the measured operation. */
	@Setup
	public void setUp() {
		final Random random = new Random(4756);
		final char[] characters = new char[this.length];
		this.words = new long[this.length];
		for (int i = 0; i < this.length; i++) {
			characters[i] = (char) (32 + random.nextInt(95));
			this.words[i] = random.nextLong();
		}
		this.text = new String(characters);
		this.bytes = new byte[this.length];
		random.nextBytes(this.bytes);
		this.first = random.nextLong();
		this.second = random.nextLong();
		this.third = random.nextLong();
	}

	/** @return the original formula key hash of little-endian text */
	@Benchmark
	public long oldText() {
		return Legacy.HASHER.hash(this.text, Legacy.CHARS, 0, (long) this.text.length() * Character.BYTES);
	}

	/** @return the current formula key hash of little-endian text */
	@Benchmark
	public long newText() {
		return Xxh3.hashLittleEndianChars(this.text);
	}

	/** @return the original hash of a preexisting array of words */
	@Benchmark
	public long oldLongs() {
		return Legacy.HASHER.hashLongs(this.words);
	}

	/** @return the current hash of a preexisting array of words */
	@Benchmark
	public long newLongs() {
		return Xxh3.hashLongs(this.words);
	}

	/** @return the original hash of a preexisting byte array */
	@Benchmark
	public long oldBytes() {
		return Legacy.HASHER.hashBytes(this.bytes);
	}

	/** @return the current hash of a preexisting byte array */
	@Benchmark
	public long newBytes() {
		return Xxh3.hashBytes(this.bytes);
	}

	/** @return the original hash of a three-word key, computed through a temporary array */
	@Benchmark
	public long oldTriplet() {
		return Legacy.HASHER.hashLongs(new long[] {this.first, this.second, this.third});
	}

	/** @return the current hash of a three-word key */
	@Benchmark
	public long newTriplet() {
		return Xxh3.hashLongs(this.first, this.second, this.third);
	}

	/** Initializes OpenHFT only when the benchmark calls a legacy method. */
	private static final class Legacy {
		private static final LongHashFunction HASHER = LongHashFunction.xx3();
		private static final Access<CharSequence> CHARS = Access.toCharSequence(ByteOrder.LITTLE_ENDIAN);

		/** Holds benchmark constants. */
		private Legacy() {
		}
	}
}
