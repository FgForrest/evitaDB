/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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

import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/**
 * String utils contains shared utility method for working with Numbers.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class NumberUtils {

	/**
	 * Count of byte values {@link #intToByte4(int)} spends on encoding values as themselves - every byte value the
	 * four-bit float of `Integer.MAX_VALUE` leaves unused. Evaluates to `24`.
	 */
	private static final int BYTE4_EXACT_VALUES = 255 - encodeInt4(Integer.MAX_VALUE);

	private NumberUtils() {
	}

	/**
	 * Method returns true if the parameter type represents a number convertible to an integer.
	 * @param parameterType parameter type
	 * @return true if the parameter type represents a number convertible to an integer
	 */
	public static boolean isIntConvertibleNumber(@Nonnull Class<?> parameterType) {
		return int.class.equals(parameterType) ||
			long.class.equals(parameterType) ||
			short.class.equals(parameterType) ||
			byte.class.equals(parameterType) ||
			Number.class.isAssignableFrom(parameterType);
	}

	/**
	 * This method sums two numbers. The target number type is derived from the number `a`, number `b` is automatically
	 * converted to the same type and applied. Method checks that there is no loss of precision during sum.
	 */
	@SuppressWarnings("RedundantCast")
	@Nonnull
	public static Number sum(@Nonnull Number a, @Nonnull Number b) {
		if (a instanceof Byte) {
			final long longResult = convertToLong(a) + convertToLong(b);
			final byte byteResult = (byte) (((byte) a) + convertToByte(b));
			if (longResult != byteResult) {
				throw new ArithmeticException("byte overflow: " + longResult);
			}
			return byteResult;
		} else if (a instanceof Short) {
			final long longResult = convertToLong(a) + convertToLong(b);
			final short shortResult = (short) (((short) a) + convertToShort(b));
			if (longResult != shortResult) {
				throw new ArithmeticException("short overflow: " + longResult);
			}
			return shortResult;
		} else if (a instanceof Integer) {
			final long longResult = convertToLong(a) + convertToLong(b);
			final int intResult = (((int) a) + convertToInt(b));
			if (longResult != intResult) {
				throw new ArithmeticException("int overflow: " + longResult);
			}
			return intResult;
		} else if (a instanceof Long) {
			return (long) (((long) a) + convertToLong(b));
		} else if (a instanceof BigDecimal) {
			return ((BigDecimal) a).add(convertToBigDecimal(b));
		} else {
			throw new IllegalArgumentException("Unsupported number type: " + a.getClass());
		}
	}

	/**
	 * Converts a number to `byte` exactly.
	 *
	 * @param number the number to convert
	 * @return the same value as a `byte`
	 * @throws ArithmeticException when the number has a fraction or does not fit
	 */
	public static byte convertToByte(@Nonnull Number number) {
		if (number instanceof Byte) {
			return (byte) number;
		} else if (number instanceof BigDecimal bigDecimal) {
			return bigDecimal.byteValueExact();
		} else {
			final long exact = convertToLong(number);
			final byte converted = (byte) exact;
			if (exact != converted) {
				throw new ArithmeticException("byte overflow: " + number);
			}
			return converted;
		}
	}

	/**
	 * Converts a number to `short` exactly.
	 *
	 * @param number the number to convert
	 * @return the same value as a `short`
	 * @throws ArithmeticException when the number has a fraction or does not fit
	 */
	public static short convertToShort(@Nonnull Number number) {
		if (number instanceof Short) {
			return (short) number;
		} else if (number instanceof BigDecimal bigDecimal) {
			return bigDecimal.shortValueExact();
		} else {
			final long exact = convertToLong(number);
			final short converted = (short) exact;
			if (exact != converted) {
				throw new ArithmeticException("short overflow: " + number);
			}
			return converted;
		}
	}

	/**
	 * Converts a number to `int` exactly.
	 * A caller that wants to accept `5.0` converts it to {@link BigDecimal} first.
	 *
	 * @param number the number to convert
	 * @return the same value as an `int`
	 * @throws ArithmeticException when the number has a fraction, does not fit, or is a `float` or a `double`
	 */
	public static int convertToInt(@Nonnull Number number) {
		if (number instanceof Byte) {
			return ((byte) number);
		} else if (number instanceof Short) {
			return ((short) number);
		} else if (number instanceof Integer) {
			return (int) number;
		} else if (number instanceof BigDecimal bigDecimal) {
			return bigDecimal.intValueExact();
		} else if (number instanceof Float) {
			throw new ArithmeticException("Cannot convert float to integer exactly!");
		} else if (number instanceof Double) {
			throw new ArithmeticException("Cannot convert double to integer exactly!");
		} else {
			final long exact = convertToLong(number);
			final int converted = (int) exact;
			if (exact != converted) {
				throw new ArithmeticException("int overflow: " + number);
			}
			return converted;
		}
	}

	/**
	 * Converts {@link BigDecimal} to {@link int} scaling it to the accepted decimal places. Digits beyond the accepted
	 * decimal places are rounded half up (see {@link #scaleToInteger(BigDecimal, int)}), never refused; only a scaled
	 * number outside the `int` range fails the conversion.
	 *
	 * @param number              the number to convert
	 * @param acceptDecimalPlaces the number of decimal places kept, the rest is rounded half up
	 * @return the number scaled to the accepted decimal places as an `int`
	 * @throws ArithmeticException when the scaled number does not fit the `int` range
	 */
	public static int convertToInt(@Nonnull BigDecimal number, int acceptDecimalPlaces) {
		try {
			return scaleToInteger(number, acceptDecimalPlaces).intValueExact();
		} catch (ArithmeticException ex) {
			throw new ArithmeticException(
				"Cannot convert big decimal " + number +
					" to exact integer by using " + acceptDecimalPlaces + " decimal places!"
			);
		}
	}

	/**
	 * Scales {@link BigDecimal} to a whole number of units of its last accepted decimal place, rounding half up - the
	 * value {@link #convertToInt(BigDecimal, int)} encodes, before it is narrowed to an `int`. Two numbers order and
	 * equal one another the same way as their `int` encodings wherever those fit, and the result does not overflow
	 * where they do not.
	 *
	 * @param number              the number to scale
	 * @param acceptDecimalPlaces the number of decimal places kept, the rest is rounded half up
	 * @return the scaled number, always with scale zero
	 */
	@Nonnull
	public static BigDecimal scaleToInteger(@Nonnull BigDecimal number, int acceptDecimalPlaces) {
		return number.stripTrailingZeros()
			.scaleByPowerOfTen(acceptDecimalPlaces)
			.setScale(0, RoundingMode.HALF_UP);
	}

	/**
	 * Converts passed {@link BigDecimal} number to integer value with rounding and overflow handling.
	 *
	 * @param number             number to convert
	 * @param indexedPricePlaces number of decimal places to keep in the integer value
	 * @return converted integer value
	 * @throws EvitaInvalidUsageException if the number is too large to be converted to integer
	 */
	public static int convertExternalNumberToInt(@Nonnull BigDecimal number, int indexedPricePlaces) {
		try {
			return convertToInt(number, indexedPricePlaces);
		} catch (ArithmeticException ex) {
			throw new EvitaInvalidUsageException(ex.getMessage(), ex);
		}
	}

	/**
	 * Converts a number to `long` exactly.
	 *
	 * @param number the number to convert
	 * @return the same value as a `long`
	 * @throws ArithmeticException when the number has a fraction or does not fit
	 */
	public static long convertToLong(@Nonnull Number number) {
		if (number instanceof BigDecimal bigDecimal) {
			return bigDecimal.longValueExact();
		} else if (
			number instanceof Byte || number instanceof Short || number instanceof Integer || number instanceof Long
		) {
			return number.longValue();
		} else if (number instanceof BigInteger bigInteger) {
			return bigInteger.longValueExact();
		} else if (number instanceof Float || number instanceof Double) {
			final double value = number.doubleValue();
			final long integral = (long) value;
			// Long.MAX_VALUE rounds up to 2^63 as a double.
			if (value < -0x1p63 || value >= 0x1p63 || value != integral) {
				throw new ArithmeticException("Not an exact long: " + number);
			}
			return integral;
		} else {
			try {
				return new BigDecimal(number.toString()).longValueExact();
			} catch (NumberFormatException ex) {
				throw new ArithmeticException("Not an exact long: " + number);
			}
		}
	}

	/**
	 * Converts unknown number to {@link BigDecimal}.
	 */
	@Nonnull
	public static BigDecimal convertToBigDecimal(@Nonnull Number number) {
		if (number instanceof Byte) {
			return new BigDecimal(number.toString());
		} else if (number instanceof Short) {
			return new BigDecimal(number.toString());
		} else if (number instanceof Integer) {
			return new BigDecimal(number.toString());
		} else if (number instanceof Long) {
			return new BigDecimal(number.toString());
		} else if (number instanceof BigDecimal bigDecimal) {
			return bigDecimal;
		} else if (number instanceof Float) {
			return new BigDecimal(number.toString());
		} else if (number instanceof Double) {
			return new BigDecimal(number.toString());
		} else if (number instanceof BigInteger bigInteger) {
			return new BigDecimal(bigInteger);
		} else {
			throw new IllegalArgumentException("Unsupported number type: " + number.getClass());
		}
	}

	/**
	 * Converts a {@link Number} to a specific target numeric type supported by evitaDB (`Byte`, `Short`, `Integer`,
	 * `Long`, or `BigDecimal`). For integral target types, the value is first converted to {@link BigDecimal}
	 * and then narrowed using exact-value methods to detect overflow. For `BigDecimal` targets, trailing zeros
	 * are stripped to ensure consistent equality semantics.
	 *
	 * @param number     the source number to convert
	 * @param targetType the desired numeric class
	 * @return the converted number in the target type
	 * @throws ArithmeticException      if the value does not fit in the target type
	 * @throws IllegalArgumentException if the target type is not one of the supported types
	 */
	@Nonnull
	public static Number convertToNumericType(
		@Nonnull Number number,
		@Nonnull Class<? extends Serializable> targetType
	) {
		if (targetType == Byte.class) {
			return convertToBigDecimal(number).byteValueExact();
		} else if (targetType == Short.class) {
			return convertToBigDecimal(number).shortValueExact();
		} else if (targetType == Integer.class) {
			return convertToBigDecimal(number).intValueExact();
		} else if (targetType == Long.class) {
			return convertToBigDecimal(number).longValueExact();
		} else if (targetType == BigDecimal.class) {
			return convertToBigDecimal(number).stripTrailingZeros();
		}
		throw new IllegalArgumentException("Unsupported target numeric type: " + targetType);
	}

	/**
	 * Packs two integer numbers into a single long — `numberA` occupies the high-order 32 bits, `numberB` the low-order
	 * 32 bits. Inverse of {@link #unpack(long)} / {@link #unpackHigh(long)} / {@link #unpackLow(long)}.
	 * Solution taken from https://stackoverflow.com/questions/12772939/java-storing-two-ints-in-a-long/12772968
	 */
	public static long pack(int numberA, int numberB) {
		return (((long) numberA) << 32) | (numberB & 0xffffffffL);
	}

	/**
	 * Packs two 16-bit values and one 32-bit value into a single long with the layout `high16:16 | mid16:16 | low32:32`.
	 * Both `high16` and `mid16` MUST fit into an unsigned 16-bit field (range `0..65535`); a value that overflows the
	 * field would be silently truncated, so it is rejected loudly instead — packing such a value is a broken caller
	 * assumption, not a recoverable condition. The `low32` value occupies the full low 32 bits and is stored
	 * sign-preservingly (any int is valid). Inverse of {@link #unpackHigh16(long)} / {@link #unpackMid16(long)} /
	 * {@link #unpackLow32(long)}.
	 *
	 * @param high16 value stored in the high 16-bit field (must be in the unsigned 16-bit range `0..65535`)
	 * @param mid16  value stored in the mid 16-bit field (must be in the unsigned 16-bit range `0..65535`)
	 * @param low32  value stored in the low 32-bit field (any int)
	 * @return the packed long
	 */
	public static long pack(int high16, int mid16, int low32) {
		// hand-rolled bounds check keeps this hot-path packer zero-allocation on success (no eager string, no lambda)
		if ((high16 & ~0xFFFF) != 0) {
			throw new GenericEvitaInternalError(
				"Value " + high16 + " does not fit into the high 16-bit field of a packed long.");
		}
		if ((mid16 & ~0xFFFF) != 0) {
			throw new GenericEvitaInternalError(
				"Value " + mid16 + " does not fit into the mid 16-bit field of a packed long.");
		}
		return ((long) high16 << 48) | ((long) mid16 << 32) | (low32 & 0xFFFFFFFFL);
	}

	/**
	 * Inverse method to {@link #pack(int, int)}. Allocates a two-element array holding the high-order
	 * component at index 0 and the low-order component at index 1. On hot paths that need only one of
	 * the two halves prefer the allocation-free {@link #unpackHigh(long)} / {@link #unpackLow(long)}.
	 */
	public static int[] unpack(long number) {
		return new int[]{
			unpackHigh(number),
			unpackLow(number)
		};
	}

	/**
	 * Returns the high-order 32 bits of `number` as an int — the index-0 component of
	 * {@link #unpack(long)}, i.e. the `numberA` that was passed to {@link #pack(int, int)}. Unlike
	 * {@link #unpack(long)} this performs no array allocation, so it is safe to call on hot paths that
	 * decompose a packed long.
	 */
	public static int unpackHigh(long number) {
		return (int) (number >> 32);
	}

	/**
	 * Returns the low-order 32 bits of `number` as an int — the index-1 component of
	 * {@link #unpack(long)}, i.e. the `numberB` that was passed to {@link #pack(int, int)}. Unlike
	 * {@link #unpack(long)} this performs no array allocation, so it is safe to call on hot paths that
	 * decompose a packed long.
	 */
	public static int unpackLow(long number) {
		return (int) number;
	}

	/**
	 * Returns the high 16-bit field (bits 48..63) of a long packed by {@link #pack(int, int, int)} as an unsigned int in
	 * the range `0..65535`.
	 */
	public static int unpackHigh16(long packed) {
		return (int) ((packed >>> 48) & 0xFFFF);
	}

	/**
	 * Returns the mid 16-bit field (bits 32..47) of a long packed by {@link #pack(int, int, int)} as an unsigned int in
	 * the range `0..65535`.
	 */
	public static int unpackMid16(long packed) {
		return (int) ((packed >>> 32) & 0xFFFF);
	}

	/**
	 * Returns the low 32-bit field (bits 0..31) of a long packed by {@link #pack(int, int, int)} as a sign-preserving int.
	 */
	public static int unpackLow32(long packed) {
		return (int) packed;
	}

	/**
	 * Encodes a non-negative int into one byte: exact for small values, a float with four significant bits beyond
	 * them, and monotone throughout, so a larger value never encodes below a smaller one. Inverse of
	 * {@link #byte4ToInt(byte)}, which decodes to the value itself or the largest representable value below it.
	 *
	 * The bytes are identical to those of Lucene's `SmallFloat#intToByte4`, which the fulltext field lengths were first
	 * persisted with, so the encoding must never change: stored bytes have to decode the same forever.
	 *
	 * Values below {@link #BYTE4_EXACT_VALUES} stand for themselves. The remaining byte values hold
	 * `value - BYTE4_EXACT_VALUES` in the four-bit float of {@link #encodeInt4(long)}, whose largest code - the one of
	 * `Integer.MAX_VALUE` - fixes how many byte values are left to spend on the exact range.
	 *
	 * @param value the value to encode, zero or more
	 * @return the encoded byte; read it with {@link Byte#toUnsignedInt(byte)} to compare two encodings
	 * @throws GenericEvitaInternalError when the value is negative
	 */
	public static byte intToByte4(int value) {
		// hand-rolled check keeps this per-value encoder zero-allocation on success (no eager string, no lambda)
		if (value < 0) {
			throw new GenericEvitaInternalError(
				"Only a non-negative value can be encoded into a byte, got " + value + "."
			);
		}
		return value < BYTE4_EXACT_VALUES
			? (byte) value
			: (byte) (BYTE4_EXACT_VALUES + encodeInt4(value - BYTE4_EXACT_VALUES));
	}

	/**
	 * Decodes a byte produced by {@link #intToByte4(int)}: the encoded value when it is exactly representable,
	 * otherwise the largest representable value below it.
	 *
	 * @param encoded the encoded byte, any of the 256 values
	 * @return the decoded value, zero or more
	 */
	public static int byte4ToInt(byte encoded) {
		final int unsigned = Byte.toUnsignedInt(encoded);
		return unsigned < BYTE4_EXACT_VALUES
			? unsigned
			// the largest code decodes to 2,013,265,944, so the sum never leaves the int range
			: (int) (BYTE4_EXACT_VALUES + decodeInt4(unsigned - BYTE4_EXACT_VALUES));
	}

	/**
	 * Encodes a non-negative long as an order-preserving float with four significant bits: three explicit mantissa bits
	 * in the low bits and the exponent above them. A value of fewer than four bits is stored as is under exponent `0`;
	 * a longer one keeps its four leading bits, drops the implicit leading one and stores its shift plus one as the
	 * exponent.
	 *
	 * @param value the value to encode, zero or more
	 * @return the code, non-negative
	 */
	private static int encodeInt4(long value) {
		final int significantBits = Long.SIZE - Long.numberOfLeadingZeros(value);
		if (significantBits < 4) {
			return (int) value;
		}
		final int shift = significantBits - 4;
		return (int) ((value >>> shift) & 0x07) | ((shift + 1) << 3);
	}

	/**
	 * Decodes a code of {@link #encodeInt4(long)}, restoring the implicit leading one of a value of four bits or more.
	 *
	 * @param code the code, non-negative
	 * @return the value, with every bit below the four significant ones cleared
	 */
	private static long decodeInt4(int code) {
		final long mantissa = code & 0x07;
		final int shift = (code >>> 3) - 1;
		return shift < 0 ? mantissa : (mantissa | 0x08) << shift;
	}

	/**
	 * Normalizes BigDecimal value to the form which can be used as a reliable key in a map.
	 * @param bigDecimal value to be normalized
	 * @return normalized value
	 */
	@Nonnull
	public static BigDecimal normalize(@Nonnull BigDecimal bigDecimal) {
		return bigDecimal.stripTrailingZeros();
	}

	/**
	 * Returns the value with `BigDecimal` trailing zeros stripped if the value is a `BigDecimal`;
	 * otherwise returns the value unchanged. Used at the boundary between entity storage and
	 * indexes to ensure consistent `BigDecimal` representation in index keys.
	 *
	 * @param value the serializable value to normalize
	 * @return normalized value
	 */
	@Nonnull
	public static Serializable normalizeIfBigDecimal(@Nonnull Serializable value) {
		if (value instanceof BigDecimal bd) {
			return normalize(bd);
		} else if (value instanceof BigDecimal[] bdArray) {
			final BigDecimal[] normalized = new BigDecimal[bdArray.length];
			for (int i = 0; i < bdArray.length; i++) {
				normalized[i] = normalize(bdArray[i]);
			}
			return normalized;
		}
		return value;
	}

	/**
	 * Normalizes a value into the canonical form fed to the attribute indexes at the index-write boundary.
	 *
	 * This is the precision-aware counterpart of {@link #normalizeIfBigDecimal(Serializable)}: in addition to
	 * stripping trailing zeros from scalar `BigDecimal` values (so numerically equal values map to the same
	 * inverted-index key), it re-encodes {@link BigDecimalNumberRange} values to the attribute schema's
	 * `indexedDecimalPlaces`. A range constructed from `BigDecimal`s whose own scale differs from the schema
	 * (e.g. via {@link BigDecimalNumberRange#between(BigDecimal, BigDecimal)}) carries comparable longs frozen
	 * at that intrinsic scale; left unchanged, those longs would not line up with the query bounds (which are
	 * always encoded at `indexedDecimalPlaces`), so range overlap tests would silently miss. Re-encoding here
	 * keeps the stored value untouched (store-verbatim) while guaranteeing the range index uses the same scale
	 * as the query side. Both directions of an index mutation (insert and remove) must run through this method
	 * so the encoded longs stay symmetric.
	 *
	 * Array variants are handled element-wise (preserving `null` elements); all other types are returned
	 * unchanged. This null-guarding of array elements is the reason this method is kept separate from
	 * {@link #normalizeIfBigDecimal(Serializable)} rather than folded into it — do not merge the two, the
	 * differing element handling is a deliberate behavioral distinction.
	 *
	 * @param value                the value to normalize for indexing
	 * @param indexedDecimalPlaces the attribute schema's indexed decimal places — the authoritative scale used
	 *                             to encode `BigDecimalNumberRange` bounds into comparable longs
	 * @return the value in its canonical index form
	 */
	@Nonnull
	public static Serializable normalizeForIndexing(@Nonnull Serializable value, int indexedDecimalPlaces) {
		if (value instanceof BigDecimal bd) {
			return normalize(bd);
		} else if (value instanceof BigDecimalNumberRange range) {
			return normalizeRangeForIndexing(range, indexedDecimalPlaces);
		} else if (value instanceof BigDecimal[] bdArray) {
			final BigDecimal[] normalized = new BigDecimal[bdArray.length];
			for (int i = 0; i < bdArray.length; i++) {
				normalized[i] = bdArray[i] == null ? null : normalize(bdArray[i]);
			}
			return normalized;
		} else if (value instanceof BigDecimalNumberRange[] rangeArray) {
			final BigDecimalNumberRange[] normalized = new BigDecimalNumberRange[rangeArray.length];
			for (int i = 0; i < rangeArray.length; i++) {
				normalized[i] = rangeArray[i] == null ?
					null : normalizeRangeForIndexing(rangeArray[i], indexedDecimalPlaces);
			}
			return normalized;
		}
		return value;
	}

	/**
	 * Re-encodes a {@link BigDecimalNumberRange} so its comparable-long bounds use `indexedDecimalPlaces`.
	 * Returns the original instance when it already carries the requested scale, or when it has no bounds to
	 * re-scale (fully open / infinite range).
	 *
	 * @param range                the range to re-encode
	 * @param indexedDecimalPlaces the authoritative scale to encode the bounds with
	 * @return a range whose comparable-long bounds are encoded at `indexedDecimalPlaces`
	 */
	@Nonnull
	private static BigDecimalNumberRange normalizeRangeForIndexing(
		@Nonnull BigDecimalNumberRange range,
		int indexedDecimalPlaces
	) {
		if (range.getEffectiveRetainedDecimalPlaces() == indexedDecimalPlaces) {
			// already encoded at the requested scale (explicitly or by natural bound scale) - nothing to do
			return range;
		}
		final BigDecimal from = range.getPreciseFrom();
		final BigDecimal to = range.getPreciseTo();
		if (from != null && to != null) {
			return BigDecimalNumberRange.between(from, to, indexedDecimalPlaces);
		} else if (from != null) {
			return BigDecimalNumberRange.from(from, indexedDecimalPlaces);
		} else if (to != null) {
			return BigDecimalNumberRange.to(to, indexedDecimalPlaces);
		} else {
			// fully open / infinite range - no bounds to encode
			return range;
		}
	}

}
