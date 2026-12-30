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

package io.evitadb.utils;

import com.dynatrace.hash4j.hashing.ByteAccess;
import com.dynatrace.hash4j.hashing.Hasher64;
import com.dynatrace.hash4j.hashing.Hashing;

import javax.annotation.Nonnull;
import java.nio.ByteOrder;

/**
 * Unseeded XXH3-64 for lookup keys and identifiers. The native-order overloads preserve the original
 * representation of primitive inputs. The content hash for formula identity explicitly uses little endian.
 */
public final class Xxh3 {
	private static final Hasher64 HASHER = Hashing.xxh3_64();
	private static final boolean LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;
	private static final long FALSE_HASH = HASHER.hashBytesToLong(new byte[] {0});
	private static final long TRUE_HASH = HASHER.hashBytesToLong(new byte[] {1});

	/** Reads native-order UTF-16 bytes on big-endian machines. */
	private static final ByteAccess<CharSequence> BIG_ENDIAN_CHARS = (text, offset) ->
		(byte) (text.charAt((int) (offset >>> 1)) >>> ((1 - (offset & 1)) * Byte.SIZE));

	/** Presents the native-order bytes of the input array without copying. */
	private static final ByteAccess<long[]> LONG_ARRAY_BYTES = new ByteAccess<>() {
		@Override
		public byte getByte(@Nonnull long[] values, long offset) {
			return (byte) (nativeWord(values[(int) (offset >>> 3)]) >>> ((offset & 7) * Byte.SIZE));
		}

		@Override
		public int getInt(@Nonnull long[] values, long offset) {
			return (offset & 3) == 0 ?
				(int) (nativeWord(values[(int) (offset >>> 3)]) >>> ((offset & 4) * Byte.SIZE)) :
				ByteAccess.super.getInt(values, offset);
		}

		@Override
		public long getLong(@Nonnull long[] values, long offset) {
			return (offset & 7) == 0 ?
				nativeWord(values[(int) (offset >>> 3)]) :
				ByteAccess.super.getLong(values, offset);
		}
	};

	/** Static utility class. */
	private Xxh3() {
	}

	/**
	 * Hashes a string as native-order UTF-16 code units.
	 *
	 * @param text the string to read without copying or normalizing
	 * @return the 64-bit XXH3 hash of its native-order UTF-16 bytes
	 */
	public static long hashChars(@Nonnull String text) {
		return LITTLE_ENDIAN ?
			hashLittleEndianChars(text) :
			HASHER.hashBytesToLong(text, 0, (long) text.length() * Character.BYTES, BIG_ENDIAN_CHARS);
	}

	/**
	 * Hashes a character sequence as little-endian UTF-16 code units.
	 *
	 * @param text the sequence to read without copying or normalizing
	 * @return the 64-bit XXH3 hash of its little-endian UTF-16 bytes
	 */
	public static long hashLittleEndianChars(@Nonnull CharSequence text) {
		return HASHER.hashCharsToLong(text);
	}

	/**
	 * Hashes a byte array.
	 *
	 * @param bytes the entire byte array, in order
	 * @return the 64-bit XXH3 hash of the supplied bytes
	 */
	public static long hashBytes(@Nonnull byte[] bytes) {
		return HASHER.hashBytesToLong(bytes);
	}

	/**
	 * Hashes a boolean as a single byte with the value zero or one.
	 *
	 * @param value the boolean to encode as zero if false and one if true
	 * @return the 64-bit XXH3 hash of that byte
	 */
	public static long hashBoolean(boolean value) {
		return value ? TRUE_HASH : FALSE_HASH;
	}

	/**
	 * Hashes an array of longs without allocating a temporary byte array.
	 *
	 * @param values the entire array of longs, in order
	 * @return the 64-bit XXH3 hash of the native-order bytes
	 */
	public static long hashLongs(@Nonnull long[] values) {
		return HASHER.hashBytesToLong(values, 0, (long) values.length * Long.BYTES, LONG_ARRAY_BYTES);
	}

	/**
	 * Hashes two longs without constructing an array.
	 *
	 * @param first the first long to encode in native byte order
	 * @param second the second long to encode in native byte order
	 * @return the 64-bit XXH3 hash of the two consecutive native-order words
	 */
	public static long hashLongs(long first, long second) {
		return HASHER.hashLongLongToLong(nativeWord(first), nativeWord(second));
	}

	/**
	 * Hashes three longs without constructing an array.
	 *
	 * @param first the first long to encode in native byte order
	 * @param second the second long to encode in native byte order
	 * @param third the third long to encode in native byte order
	 * @return the 64-bit XXH3 hash of the three consecutive native-order words
	 */
	public static long hashLongs(long first, long second, long third) {
		return HASHER.hashLongLongLongToLong(nativeWord(first), nativeWord(second), nativeWord(third));
	}

	/**
	 * Arranges a word's native-order bytes for a little-endian reader.
	 *
	 * @param value the word whose native-order byte representation to preserve
	 * @return the word whose low byte represents the first native-order byte
	 */
	private static long nativeWord(long value) {
		return LITTLE_ENDIAN ? value : Long.reverseBytes(value);
	}
}
