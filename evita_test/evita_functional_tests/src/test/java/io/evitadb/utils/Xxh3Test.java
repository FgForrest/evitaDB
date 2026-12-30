/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.utils;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static io.evitadb.test.TestTags.DATA_TYPE;
import static io.evitadb.test.TestTags.ENGINE;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pins the legacy XXH3 values used for string and primitive lookup keys.
 * The vectors were computed with OpenHFT 2026.0 using explicit primitive byte order.
 */
@Tag(ENGINE)
@Tag(DATA_TYPE)
class Xxh3Test {
	private static final long EMPTY_HASH = 0x2d06800538d394c2L;

	/** Verifies raw bytes across XXH3 size thresholds, including the first complete block. */
	@Test
	void shouldMatchByteVectors() {
		assertByteVector(0, EMPTY_HASH);
		assertByteVector(1, 0xc44bdff4074eecdbL);
		assertByteVector(16, 0x8355e3a6f61770dbL);
		assertByteVector(128, 0x85c6174c7ff4c46bL);
		assertByteVector(240, 0x375a384d957fe865L);
		assertByteVector(241, 0x02e8cd95421c6d02L);
		assertByteVector(1024, 0xa870f92984398d22L);
		assertByteVector(1025, 0x78c86e91ee939852L);
	}

	/** Verifies UTF-16 code units for ASCII, supplementary characters and an unpaired surrogate. */
	@Test
	void shouldMatchCharacterVectors() {
		assertCharacterVector("", EMPTY_HASH, EMPTY_HASH);
		assertCharacterVector("Catalog_123", 0x8d8580ecff223d8fL, 0xaae1fdb03ff1c729L);
		assertCharacterVector("\u0000ä台𝄞\uD802", 0xdcfbb066aec18278L, 0x0976b8cc1bdb4900L);
		assertCharacterVector("abcdefgh12345678ä台𝄞".repeat(33), 0x6460a3c3fca084a4L, 0x826e2b9845d9f106L);
	}

	/** Verifies native-order long arrays and the allocation-free pair and triplet overloads. */
	@Test
	void shouldMatchLongVectors() {
		assertLongVector(0, EMPTY_HASH, EMPTY_HASH);
		assertLongVector(1, 0xb78df414284277a6L, 0x2eeaf09d1cb5f662L);
		assertLongVector(2, 0x32cb07bebd859189L, 0xbdbdfe593fd2d1e0L);
		assertLongVector(3, 0xe73791378546a91aL, 0xa9a94396b82119a1L);
		assertLongVector(30, 0x7ee9b8604d04bae9L, 0xcfa1f7c38b9aeba1L);
		assertLongVector(31, 0xaab6107648ba997aL, 0xd5331edb4d94b4f2L);
		assertLongVector(129, 0x281632cf8048e0b1L, 0x79ab1cb4617bb319L);

		final long first = 0x0123456789abcdefL;
		final long second = 0x02468acf13579bdeL;
		final long third = 0x0369d0369d0369cdL;
		assertEquals(nativeHash(0x32cb07bebd859189L, 0xbdbdfe593fd2d1e0L), Xxh3.hashLongs(first, second));
		assertEquals(nativeHash(0xe73791378546a91aL, 0xa9a94396b82119a1L), Xxh3.hashLongs(first, second, third));
	}

	/** Verifies the OpenJDK boolean byte representation used by the former implementation. */
	@Test
	void shouldMatchBooleanVectors() {
		assertEquals(0xc44bdff4074eecdbL, Xxh3.hashBoolean(false));
		assertEquals(0xe12ef9d2eb86ceebL, Xxh3.hashBoolean(true));
	}

	/**
	 * Hashes the repeating byte range from 0 to 255.
	 *
	 * @param length number of bytes to hash
	 * @param expected legacy hash value
	 */
	private static void assertByteVector(int length, long expected) {
		final byte[] bytes = new byte[length];
		for (int i = 0; i < length; i++) {
			bytes[i] = (byte) i;
		}
		assertEquals(expected, Xxh3.hashBytes(bytes));
	}

	/**
	 * Verifies character hashing and the raw byte representation for both byte orders.
	 *
	 * @param text the exact sequence of UTF-16 code units to test
	 * @param littleEndian the legacy hash of the little-endian encoding
	 * @param bigEndian the legacy hash of the big-endian encoding
	 */
	private static void assertCharacterVector(@Nonnull String text, long littleEndian, long bigEndian) {
		assertEquals(littleEndian, Xxh3.hashLittleEndianChars(new StringBuilder(text)));
		assertEquals(nativeHash(littleEndian, bigEndian), Xxh3.hashChars(text));
		final ByteBuffer bytes = ByteBuffer.allocate(text.length() * Character.BYTES);
		bytes.asCharBuffer().put(text);
		assertEquals(bigEndian, Xxh3.hashBytes(bytes.array()));
		bytes.order(ByteOrder.LITTLE_ENDIAN).asCharBuffer().put(text);
		assertEquals(littleEndian, Xxh3.hashBytes(bytes.array()));
	}

	/**
	 * Verifies long-array hashing and the raw byte representation for both byte orders.
	 *
	 * @param length number of long words in the array
	 * @param littleEndian the legacy hash of the little-endian encoding
	 * @param bigEndian the legacy hash of the big-endian encoding
	 */
	private static void assertLongVector(int length, long littleEndian, long bigEndian) {
		final long[] values = new long[length];
		for (int i = 0; i < length; i++) {
			values[i] = 0x0123456789abcdefL * (i + 1);
		}
		assertEquals(nativeHash(littleEndian, bigEndian), Xxh3.hashLongs(values));
		final ByteBuffer bytes = ByteBuffer.allocate(length * Long.BYTES);
		bytes.asLongBuffer().put(values);
		assertEquals(bigEndian, Xxh3.hashBytes(bytes.array()));
		bytes.order(ByteOrder.LITTLE_ENDIAN).asLongBuffer().put(values);
		assertEquals(littleEndian, Xxh3.hashBytes(bytes.array()));
	}

	/**
	 * Selects the legacy hash for the current machine's native byte order.
	 *
	 * @param littleEndian the legacy hash of the little-endian encoding
	 * @param bigEndian the legacy hash of the big-endian encoding
	 * @return the expected hash of native-order values on this machine
	 */
	private static long nativeHash(long littleEndian, long bigEndian) {
		return ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN ? littleEndian : bigEndian;
	}
}
