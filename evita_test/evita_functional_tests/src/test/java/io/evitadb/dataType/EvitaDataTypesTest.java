/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.dataType;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.dataType.data.DataItem;
import io.evitadb.dataType.data.DataItemArray;
import io.evitadb.dataType.data.DataItemMap;
import io.evitadb.dataType.data.DataItemValue;
import io.evitadb.dataType.exception.InconvertibleDataTypeException;
import io.evitadb.dataType.exception.UnsupportedDataTypeException;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.JolHeapSize;
import io.evitadb.utils.MemoryMeasuringConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayOutputStream;
import java.io.Serializable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;

import javax.annotation.Nonnull;

import static io.evitadb.dataType.EvitaDataTypes.formatValue;
import static io.evitadb.dataType.EvitaDataTypes.getWrappingPrimitiveClass;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.DATA_TYPE;

/**
 * Tests verifying {@link EvitaDataTypes} contract including value
 * formatting, primitive wrapper resolution, and type conversion
 * for all supported data types.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@DisplayName("EvitaDataTypes")
@Tag(CONTRACT)
@Tag(DATA_TYPE)
class EvitaDataTypesTest {

	/** Reports exact numeric conversion failures through the evitaDB type conversion contract. */
	@Nested
	@DisplayName("Exact numeric conversion")
	class ExactNumericConversion {
		/**
		 * Supplies JSON number shapes and non-finite Java floating-point inputs.
		 *
		 * @return the numbers to reject
		 */
		static Stream<Number> inexactValues() {
			return Stream.of(
				new BigInteger("18446744073709551621"), 1.5f, 1.5d,
				Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY,
				Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY
			);
		}

		/**
		 * All four integral types report these inputs consistently.
		 *
		 * @param value the number to convert
		 */
		@ParameterizedTest
		@MethodSource("inexactValues")
		@DisplayName("Reports non-finite or oversized numbers as inconvertible")
		void shouldReportInconvertibleTypeWhenNumberDoesNotFit(@Nonnull Number value) {
			assertThrows(
				InconvertibleDataTypeException.class, () -> EvitaDataTypes.toTargetType(value, Long.class)
			);
			assertThrows(
				InconvertibleDataTypeException.class, () -> EvitaDataTypes.toTargetType(value, Integer.class)
			);
			assertThrows(
				InconvertibleDataTypeException.class, () -> EvitaDataTypes.toTargetType(value, Short.class)
			);
			assertThrows(
				InconvertibleDataTypeException.class, () -> EvitaDataTypes.toTargetType(value, Byte.class)
			);
		}

		/** The Java conversion keeps its existing treatment of a floating-point input for Integer. */
		@Test
		@DisplayName("Keeps floating-point to Integer conversion explicit")
		void shouldRefuseIntegerWhenInputIsFloatingPoint() {
			assertThrows(InconvertibleDataTypeException.class, () -> EvitaDataTypes.toTargetType(5.0d, Integer.class));
			assertEquals(5L, EvitaDataTypes.toTargetType(5.0d, Long.class));
		}
	}

	@Nested
	@DisplayName("Value formatting")
	class FormatValueTest {

		@Test
		@DisplayName("should format byte value")
		void shouldFormatByte() {
			assertEquals("5", formatValue((byte) 5));
		}

		@Test
		@DisplayName("should format short value")
		void shouldFormatShort() {
			assertEquals("5", formatValue((short) 5));
		}

		@Test
		@DisplayName("should format int value")
		void shouldFormatInt() {
			assertEquals("5", formatValue(5));
		}

		@Test
		@DisplayName("should format long value")
		void shouldFormatLong() {
			assertEquals("5", formatValue((long) 5));
		}

		@Test
		@DisplayName("should format char value")
		void shouldFormatChar() {
			assertEquals("'5'", formatValue('5'));
		}

		@Test
		@DisplayName("should format boolean value")
		void shouldFormatBoolean() {
			assertEquals("true", formatValue(true));
		}

		@Test
		@DisplayName("should format String value")
		void shouldFormatString() {
			assertEquals("'5'", formatValue("5"));
		}

		@Test
		@DisplayName("should escape the apostrophe and the backslash of a String value")
		void shouldEscapeApostropheAndBackslashOfString() {
			assertEquals("'it\\'s'", formatValue("it's"));
			assertEquals("'C:\\\\new'", formatValue("C:\\new"));
			assertEquals("'end\\\\'", formatValue("end\\"));
		}

		@Test
		@DisplayName("should escape the control characters of a String value, which the grammar refuses raw")
		void shouldEscapeControlCharactersOfString() {
			assertEquals("'a\\bb\\fc\\nd\\re\\tf'", formatValue("a\bb\fc\nd\re\tf"));
			assertEquals("'\\u0000\\u001f'", formatValue("\u0000\u001f"));
			// the first character past the control range is written as it is
			assertEquals("' '", formatValue(" "));
		}

		@Test
		@DisplayName("should escape a char value the way it escapes a String value")
		void shouldEscapeChar() {
			assertEquals("'\\''", formatValue('\''));
			assertEquals("'\\\\'", formatValue('\\'));
			assertEquals("'\\n'", formatValue('\n'));
		}

		@Test
		@DisplayName("should format BigDecimal value")
		void shouldFormatBigDecimal() {
			assertEquals(
				"1.123",
				formatValue(new BigDecimal("1.123"))
			);
		}

		@Test
		@DisplayName("should format Locale value")
		void shouldFormatLocale() {
			final Locale czechLocale =
				new Locale("cs", "CZ");

			assertEquals(
				"'cs-CZ'", formatValue(czechLocale)
			);
		}

		@Test
		@DisplayName("should format Currency value")
		void shouldFormatCurrency() {
			final Currency czkCurrency =
				Currency.getInstance("CZK");

			assertEquals(
				"'CZK'", formatValue(czkCurrency)
			);
		}

		@Test
		@DisplayName("should format UUID value")
		void shouldFormatUUID() {
			final UUID uuid = UUID.randomUUID();

			assertEquals(
				"'" + uuid + "'", formatValue(uuid)
			);
		}

		@Test
		@DisplayName("should format OffsetDateTime value")
		void shouldFormatOffsetDateTime() {
			final OffsetDateTime dateTime =
				OffsetDateTime.of(
					2021, 1, 30, 14, 45, 16, 0,
					ZoneId.of("Europe/Prague")
						.getRules()
						.getOffset(
							LocalDateTime.of(
								2022, 12, 1, 0, 0
							)
						)
				);

			assertEquals(
				"2021-01-30T14:45:16+01:00",
				formatValue(dateTime)
			);
		}

		@Test
		@DisplayName("should format LocalDateTime value")
		void shouldFormatLocalDateTime() {
			final LocalDateTime dateTime =
				LocalDateTime.of(
					2021, 1, 30, 14, 45, 16, 0
				);

			assertEquals(
				"2021-01-30T14:45:16",
				formatValue(dateTime)
			);
		}

		@Test
		@DisplayName("should format LocalDate value")
		void shouldFormatLocalDate() {
			final LocalDate date =
				LocalDate.of(2021, 1, 30);

			assertEquals(
				"2021-01-30", formatValue(date)
			);
		}

		@Test
		@DisplayName("should format LocalTime value")
		void shouldFormatLocalTime() {
			final LocalTime time =
				LocalTime.of(14, 45, 16, 0);

			assertEquals(
				"14:45:16", formatValue(time)
			);
		}

		@Test
		@DisplayName("should format NumberRange values")
		void shouldFormatNumberRange() {
			final NumberRange<?> fromRange =
				BigDecimalNumberRange.from(
					new BigDecimal("45.45"), 2
				);
			assertEquals(
				"[45.45,]", formatValue(fromRange)
			);

			final NumberRange<?> toRange =
				BigDecimalNumberRange.to(
					new BigDecimal("45.45"), 2
				);
			assertEquals(
				"[,45.45]", formatValue(toRange)
			);

			final NumberRange<?> betweenRange =
				BigDecimalNumberRange.between(
					new BigDecimal("45.45"),
					new BigDecimal("89.5"), 2
				);
			assertEquals(
				"[45.45,89.5]",
				formatValue(betweenRange)
			);
		}

		@Test
		@DisplayName("should format DateTimeRange values")
		void shouldFormatDateTimeRange() {
			final OffsetDateTime dateTimeA =
				OffsetDateTime.of(
					2021, 1, 30, 14, 45, 16, 0,
					ZoneId.of("Europe/Prague")
						.getRules()
						.getOffset(
							LocalDateTime.of(
								2022, 12, 1, 0, 0
							)
						)
				);
			final OffsetDateTime dateTimeB =
				OffsetDateTime.of(
					2022, 1, 30, 14, 45, 16, 0,
					ZoneId.of("Europe/Prague")
						.getRules()
						.getOffset(
							LocalDateTime.of(
								2022, 12, 1, 0, 0
							)
						)
				);

			final DateTimeRange since =
				DateTimeRange.since(dateTimeA);
			assertEquals(
				"[2021-01-30T14:45:16+01:00,]",
				formatValue(since)
			);

			final DateTimeRange toRange =
				DateTimeRange.until(dateTimeA);
			assertEquals(
				"[,2021-01-30T14:45:16+01:00]",
				formatValue(toRange)
			);

			final DateTimeRange betweenRange =
				DateTimeRange.between(
					dateTimeA, dateTimeB
				);
			assertEquals(
				"[2021-01-30T14:45:16+01:00,"
					+ "2022-01-30T14:45:16+01:00]",
				formatValue(betweenRange)
			);
		}

		@Test
		@DisplayName(
			"should throw for null value"
		)
		void shouldThrowForNullValue() {
			assertThrows(
				GenericEvitaInternalError.class,
				() -> formatValue(null)
			);
		}

		@Test
		@DisplayName(
			"should format String with embedded quote"
		)
		void shouldFormatStringWithEmbeddedQuote() {
			assertEquals(
				"'it\\'s'",
				formatValue("it's")
			);
		}

		@Test
		@DisplayName(
			"should format Predecessor value"
		)
		void shouldFormatPredecessor() {
			final Predecessor predecessor =
				new Predecessor(42);

			assertEquals(
				predecessor.toString(),
				formatValue(predecessor)
			);
		}

		@Test
		@DisplayName(
			"should format ReferencedEntityPredecessor"
			+ " value"
		)
		void shouldFormatReferencedEntityPredecessor() {
			final ReferencedEntityPredecessor predecessor =
				new ReferencedEntityPredecessor(42);

			assertEquals(
				predecessor.toString(),
				formatValue(predecessor)
			);
		}
	}

	@Nested
	@DisplayName("Wrapper class resolution")
	class WrapperClassTest {

		@Test
		@DisplayName(
			"should return wrapper class for"
			+ " int and char"
		)
		void shouldReturnWrapperClass() {
			assertSame(Integer.class, EvitaDataTypes.getWrappingPrimitiveClass(int.class));
			assertSame(Character.class, EvitaDataTypes.getWrappingPrimitiveClass(char.class));
		}

		@Test
		@DisplayName(
			"should return wrapper class for boolean"
		)
		void shouldReturnWrapperClassForBoolean() {
			assertSame(Boolean.class, EvitaDataTypes.getWrappingPrimitiveClass(boolean.class));
		}

		@Test
		@DisplayName(
			"should return wrapper class for byte"
		)
		void shouldReturnWrapperClassForByte() {
			assertSame(Byte.class, EvitaDataTypes.getWrappingPrimitiveClass(byte.class));
		}

		@Test
		@DisplayName(
			"should return wrapper class for short"
		)
		void shouldReturnWrapperClassForShort() {
			assertSame(Short.class, EvitaDataTypes.getWrappingPrimitiveClass(short.class));
		}

		@Test
		@DisplayName(
			"should return wrapper class for long"
		)
		void shouldReturnWrapperClassForLong() {
			assertSame(Long.class, EvitaDataTypes.getWrappingPrimitiveClass(long.class));
		}

		@Test
		@DisplayName(
			"should return wrapper class for float"
		)
		void shouldReturnWrapperClassForFloat() {
			assertSame(Float.class, EvitaDataTypes.getWrappingPrimitiveClass(float.class));
		}

		@Test
		@DisplayName(
			"should return wrapper class for double"
		)
		void shouldReturnWrapperClassForDouble() {
			assertSame(Double.class, EvitaDataTypes.getWrappingPrimitiveClass(double.class));
		}

		@Test
		@DisplayName(
			"should throw for non-primitive class"
		)
		void shouldThrowForNonPrimitive() {
			assertThrows(
				IllegalArgumentException.class,
				() -> getWrappingPrimitiveClass(
					String.class
				)
			);
		}

		@Test
		@DisplayName(
			"should convert to wrapped form including"
			+ " arrays"
		)
		void shouldConvertToWrapperClass() {
			assertSame(Integer.class, EvitaDataTypes.toWrappedForm(int.class));
			assertSame(Integer[].class, EvitaDataTypes.toWrappedForm(int[].class));
			assertSame(Character.class, EvitaDataTypes.toWrappedForm(char.class));
			assertSame(Character[].class, EvitaDataTypes.toWrappedForm(char[].class));
		}

		@Test
		@DisplayName(
			"should pass through non-primitive in"
			+ " toWrappedForm"
		)
		void shouldPassThroughNonPrimitive() {
			assertSame(String.class, EvitaDataTypes.toWrappedForm(String.class));
		}

		@Test
		@DisplayName(
			"should pass through void in"
			+ " toWrappedForm"
		)
		void shouldPassThroughVoid() {
			assertSame(void.class, EvitaDataTypes.toWrappedForm(void.class));
		}

		@Test
		@DisplayName(
			"should wrap all 8 primitive types"
		)
		void shouldWrapAllPrimitiveTypes() {
			assertSame(Boolean.class, EvitaDataTypes.toWrappedForm(boolean.class));
			assertSame(Byte.class, EvitaDataTypes.toWrappedForm(byte.class));
			assertSame(Short.class, EvitaDataTypes.toWrappedForm(short.class));
			assertSame(Long.class, EvitaDataTypes.toWrappedForm(long.class));
			assertSame(Float.class, EvitaDataTypes.toWrappedForm(float.class));
			assertSame(Double.class, EvitaDataTypes.toWrappedForm(double.class));
		}
	}

	@Nested
	@DisplayName("Conversion to Byte")
	class ConvertToByteTest {

		@Test
		@DisplayName(
			"should convert various types to Byte"
		)
		void shouldConvertToByte() {
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					(byte) 8, Byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					(short) 8, Byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					8, Byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					(long) 8, Byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"), Byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					"8", Byte.class
				)
			);

			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					(byte) 8, byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					(short) 8, byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					8, byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					(long) 8, byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"), byte.class
				)
			);
			assertEquals(
				(byte) 8,
				EvitaDataTypes.toTargetType(
					"8", byte.class
				)
			);

			assertArrayEquals(
				new Byte[]{8},
				EvitaDataTypes.toTargetType(
					8, Byte[].class
				)
			);
			assertArrayEquals(
				new Byte[]{8},
				EvitaDataTypes.toTargetType(
					new int[]{8}, Byte[].class
				)
			);
			assertArrayEquals(
				new Byte[]{8},
				EvitaDataTypes.toTargetType(
					new Integer[]{8}, Byte[].class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to Byte"
		)
		void shouldFailToConvertToByte() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					Byte.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"), Byte.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to Short")
	class ConvertToShortTest {

		@Test
		@DisplayName(
			"should convert various types to Short"
		)
		void shouldConvertToShort() {
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					(byte) 8, Short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					(short) 8, Short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					8, Short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					(long) 8, Short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"), Short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					"8", Short.class
				)
			);

			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					(byte) 8, short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					(short) 8, short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					8, short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					(long) 8, short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"), short.class
				)
			);
			assertEquals(
				(short) 8,
				EvitaDataTypes.toTargetType(
					"8", short.class
				)
			);

			assertArrayEquals(
				new Short[]{8},
				EvitaDataTypes.toTargetType(
					8, Short[].class
				)
			);
			assertArrayEquals(
				new Short[]{8},
				EvitaDataTypes.toTargetType(
					new int[]{8}, Short[].class
				)
			);
			assertArrayEquals(
				new Short[]{8},
				EvitaDataTypes.toTargetType(
					new Integer[]{8}, Short[].class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to Short"
		)
		void shouldFailToConvertToShort() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					Short.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"), Short.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to Integer")
	class ConvertToIntTest {

		@Test
		@DisplayName(
			"should convert various types to Integer"
		)
		void shouldConvertToInt() {
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(byte) 8, Integer.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(short) 8, Integer.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					8, Integer.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(long) 8, Integer.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"), Integer.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					"8", Integer.class
				)
			);

			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(byte) 8, int.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(short) 8, int.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					8, int.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(long) 8, int.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"), int.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					"8", int.class
				)
			);

			assertArrayEquals(
				new Integer[]{8},
				EvitaDataTypes.toTargetType(
					8, Integer[].class
				)
			);
			assertArrayEquals(
				new Integer[]{8},
				EvitaDataTypes.toTargetType(
					new int[]{8}, Integer[].class
				)
			);
			assertArrayEquals(
				new Integer[]{8},
				EvitaDataTypes.toTargetType(
					new Integer[]{8}, Integer[].class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to Integer"
		)
		void shouldFailToConvertToInt() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					Integer.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"),
					Integer.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to Long")
	class ConvertToLongTest {

		@Test
		@DisplayName(
			"should convert various types to Long"
		)
		void shouldConvertToLong() {
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(byte) 8, Long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(short) 8, Long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					8, Long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(long) 8, Long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"), Long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					"8", Long.class
				)
			);

			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(byte) 8, long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(short) 8, long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					8, long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					(long) 8, long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"), long.class
				)
			);
			assertEquals(
				8,
				EvitaDataTypes.toTargetType(
					"8", long.class
				)
			);

			assertArrayEquals(
				new Long[]{8L},
				EvitaDataTypes.toTargetType(
					8, Long[].class
				)
			);
			assertArrayEquals(
				new Long[]{8L},
				EvitaDataTypes.toTargetType(
					new int[]{8}, Long[].class
				)
			);
			assertArrayEquals(
				new Long[]{8L},
				EvitaDataTypes.toTargetType(
					new Integer[]{8}, Long[].class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to Long"
		)
		void shouldFailToConvertToLong() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					Long.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"), Long.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to BigDecimal")
	class ConvertToBigDecimalTest {

		@Test
		@DisplayName(
			"should convert various types to BigDecimal"
		)
		void shouldConvertToBigDecimal() {
			assertEquals(
				new BigDecimal("8"),
				EvitaDataTypes.toTargetType(
					(byte) 8, BigDecimal.class
				)
			);
			assertEquals(
				new BigDecimal("8"),
				EvitaDataTypes.toTargetType(
					(short) 8, BigDecimal.class
				)
			);
			assertEquals(
				new BigDecimal("8"),
				EvitaDataTypes.toTargetType(
					8, BigDecimal.class
				)
			);
			assertEquals(
				new BigDecimal("8"),
				EvitaDataTypes.toTargetType(
					(long) 8, BigDecimal.class
				)
			);
			assertEquals(
				new BigDecimal("8"),
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"),
					BigDecimal.class
				)
			);
			assertEquals(
				new BigDecimal("8"),
				EvitaDataTypes.toTargetType(
					"8", BigDecimal.class
				)
			);

			assertArrayEquals(
				new BigDecimal[]{new BigDecimal("8")},
				EvitaDataTypes.toTargetType(
					8, BigDecimal[].class
				)
			);
			assertArrayEquals(
				new BigDecimal[]{new BigDecimal("8")},
				EvitaDataTypes.toTargetType(
					new int[]{8}, BigDecimal[].class
				)
			);
			assertArrayEquals(
				new BigDecimal[]{new BigDecimal("8")},
				EvitaDataTypes.toTargetType(
					new Integer[]{8},
					BigDecimal[].class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to BigDecimal"
		)
		void shouldFailToConvertToBigDecimal() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					BigDecimal.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to Boolean")
	class ConvertToBooleanTest {

		@Test
		@DisplayName(
			"should convert various types to Boolean"
		)
		void shouldConvertToBoolean() {
			assertTrue(
				EvitaDataTypes.toTargetType(
					(byte) 1, Boolean.class
				)
			);
			assertTrue(
				EvitaDataTypes.toTargetType(
					true, Boolean.class
				)
			);
			assertTrue(
				EvitaDataTypes.toTargetType(
					"true", Boolean.class
				)
			);
			assertFalse(
				EvitaDataTypes.toTargetType(
					(byte) 0, Boolean.class
				)
			);
			assertFalse(
				EvitaDataTypes.toTargetType(
					"false", Boolean.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to Character")
	class ConvertToCharTest {

		@Test
		@DisplayName(
			"should convert various types to Character"
		)
		void shouldConvertToChar() {
			assertEquals(
				(char) 8,
				EvitaDataTypes.toTargetType(
					(byte) 8, Character.class
				)
			);
			assertEquals(
				(char) 8,
				EvitaDataTypes.toTargetType(
					(short) 8, Character.class
				)
			);
			assertEquals(
				(char) 8,
				EvitaDataTypes.toTargetType(
					(char) 8, Character.class
				)
			);
			assertEquals(
				(char) 8,
				EvitaDataTypes.toTargetType(
					(long) 8, Character.class
				)
			);
			assertEquals(
				(char) 8,
				EvitaDataTypes.toTargetType(
					new BigDecimal("8"),
					Character.class
				)
			);
			assertEquals(
				(char) 56,
				EvitaDataTypes.toTargetType(
					"8", Character.class
				)
			);
			assertEquals(
				(char) 65,
				EvitaDataTypes.toTargetType(
					"A", Character.class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to Character"
		)
		void shouldFailToConvertToChar() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					Character.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"),
					Character.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"AB", Character.class
				)
			);
		}

		@Test
		@DisplayName("should convert the literal formatValue writes for a char back to the same char")
		void shouldConvertFormattedCharBack() {
			for (final char character : new char[]{'A', '\'', '\\', '\n', (char) 1}) {
				final String literal = formatValue(character);

				assertEquals(
					character,
					EvitaDataTypes.toTargetType(literal, Character.class),
					() -> "Literal: " + literal
				);
			}
		}

		@Test
		@DisplayName("should convert the three-character literal older versions wrote for a backslash")
		void shouldConvertUnescapedBackslashLiteral() {
			assertEquals('\\', EvitaDataTypes.toTargetType("'\\'", Character.class));
		}

		@Test
		@DisplayName("should fail to convert a malformed or multi-character escaped literal to Character")
		void shouldFailToConvertMalformedEscapedCharLiteral() {
			// an unknown escape, a Unicode escape cut short, and two escaped characters
			for (final String literal : new String[]{"'\\x'", "'\\" + "u12'", "'\\n\\n'"}) {
				assertThrows(
					InconvertibleDataTypeException.class,
					() -> EvitaDataTypes.toTargetType(literal, Character.class),
					literal
				);
			}
		}
	}

	@Nested
	@DisplayName("Conversion to date/time types")
	class ConvertToDateTimeTest {

		@Test
		@DisplayName(
			"should convert to OffsetDateTime"
		)
		void shouldConvertToOffsetDateTime() {
			final OffsetDateTime theDate =
				OffsetDateTime.of(
					2021, 1, 1, 0, 0, 0, 0,
					ZoneOffset.UTC
				);

			assertEquals(
				theDate,
				EvitaDataTypes.toTargetType(
					theDate, OffsetDateTime.class
				)
			);
			assertEquals(
				theDate,
				EvitaDataTypes.toTargetType(
					theDate.toLocalDateTime()
						.format(
							DateTimeFormatter
								.ISO_LOCAL_DATE_TIME
						),
					OffsetDateTime.class
				)
			);
			assertEquals(
				theDate,
				EvitaDataTypes.toTargetType(
					theDate.toLocalDate()
						.format(
							DateTimeFormatter
								.ISO_LOCAL_DATE
						),
					OffsetDateTime.class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to OffsetDateTime"
		)
		void shouldFailToConvertToOffsetDateTime() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					OffsetDateTime.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"),
					OffsetDateTime.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"AB", OffsetDateTime.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					LocalTime.of(11, 45),
					OffsetDateTime.class
				)
			);
		}

		@Test
		@DisplayName(
			"should convert to LocalDateTime"
		)
		void shouldConvertToLocalDateTime() {
			final OffsetDateTime theDate =
				OffsetDateTime.of(
					2021, 1, 1, 0, 0, 0, 0,
					ZoneOffset.UTC
				);
			final LocalDateTime theLocalDate =
				LocalDateTime.of(
					2021, 1, 1, 0, 0, 0, 0
				);

			assertEquals(
				theLocalDate,
				EvitaDataTypes.toTargetType(
					theDate, LocalDateTime.class
				)
			);
			assertEquals(
				theLocalDate,
				EvitaDataTypes.toTargetType(
					theDate.toLocalDateTime()
						.format(
							DateTimeFormatter
								.ISO_LOCAL_DATE_TIME
						),
					LocalDateTime.class
				)
			);
			assertEquals(
				theLocalDate,
				EvitaDataTypes.toTargetType(
					theDate.toLocalDate()
						.format(
							DateTimeFormatter
								.ISO_LOCAL_DATE
						),
					LocalDateTime.class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to LocalDateTime"
		)
		void shouldFailToConvertToLocalDateTime() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					LocalDateTime.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"),
					LocalDateTime.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"AB", LocalDateTime.class
				)
			);
			// Bug fix: was testing OffsetDateTime.class
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					LocalTime.of(11, 45),
					LocalDateTime.class
				)
			);
		}

		@Test
		@DisplayName("should convert to LocalDate")
		void shouldConvertToLocalDate() {
			final OffsetDateTime theDate =
				OffsetDateTime.of(
					2021, 1, 1, 0, 0, 0, 0,
					ZoneOffset.UTC
				);
			final LocalDate theLocalDate =
				LocalDate.of(2021, 1, 1);

			assertEquals(
				theLocalDate,
				EvitaDataTypes.toTargetType(
					theDate, LocalDate.class
				)
			);
			assertEquals(
				theLocalDate,
				EvitaDataTypes.toTargetType(
					theDate.toLocalDateTime()
						.format(
							DateTimeFormatter
								.ISO_LOCAL_DATE_TIME
						),
					LocalDate.class
				)
			);
			assertEquals(
				theLocalDate,
				EvitaDataTypes.toTargetType(
					theDate.toLocalDate()
						.format(
							DateTimeFormatter
								.ISO_LOCAL_DATE
						),
					LocalDate.class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to LocalDate"
		)
		void shouldFailToConvertToLocalDate() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					LocalDate.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"),
					LocalDate.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"AB", LocalDate.class
				)
			);
			// Bug fix: was testing OffsetDateTime.class
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Boolean.TRUE,
					LocalDate.class
				)
			);
		}

		@Test
		@DisplayName("should convert to LocalTime")
		void shouldConvertToLocalTime() {
			final OffsetDateTime theDate =
				OffsetDateTime.of(
					2021, 1, 1, 11, 45, 51, 0,
					ZoneOffset.UTC
				);
			final LocalTime theLocalTime =
				LocalTime.of(11, 45, 51);

			assertEquals(
				theLocalTime,
				EvitaDataTypes.toTargetType(
					theDate, LocalTime.class
				)
			);
			assertEquals(
				theLocalTime,
				EvitaDataTypes.toTargetType(
					theDate.toLocalTime()
						.format(
							DateTimeFormatter
								.ISO_LOCAL_TIME
						),
					LocalTime.class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to LocalTime"
		)
		void shouldFailToConvertToLocalTime() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					LocalTime.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"),
					LocalTime.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"AB", LocalTime.class
				)
			);
			// Bug fix: was testing
			// LocalTime->OffsetDateTime, replaced
			// with Boolean->LocalTime
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Boolean.TRUE,
					LocalTime.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to DateTimeRange")
	class ConvertToDateTimeRangeTest {

		@Test
		@DisplayName(
			"should convert to DateTimeRange"
		)
		void shouldConvertToDateTimeRange() {
			final OffsetDateTime theDate =
				OffsetDateTime.of(
					2021, 1, 1, 0, 0, 0, 0,
					ZoneOffset.UTC
				);

			assertEquals(
				DateTimeRange.since(theDate),
				EvitaDataTypes.toTargetType(
					DateTimeRange.since(theDate),
					DateTimeRange.class
				)
			);
			assertEquals(
				DateTimeRange.since(theDate),
				EvitaDataTypes.toTargetType(
					"["
						+ theDate.toLocalDateTime()
						.format(
							DateTimeFormatter
								.ISO_LOCAL_DATE_TIME
						)
						+ ",]",
					DateTimeRange.class
				)
			);
			assertEquals(
				DateTimeRange.since(theDate),
				EvitaDataTypes.toTargetType(
					"["
						+ theDate.toLocalDate()
						.format(
							DateTimeFormatter
								.ISO_LOCAL_DATE
						)
						+ ",]",
					DateTimeRange.class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to DateTimeRange"
		)
		void shouldFailToConvertToDateTimeRange() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					DateTimeRange.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"),
					DateTimeRange.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"AB", DateTimeRange.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to NumberRange types")
	class ConvertToNumberRangeTest {

		@Test
		@DisplayName(
			"should convert between NumberRange types"
		)
		void shouldConvertToNumberRange() {
			assertEquals(
				ByteNumberRange.from((byte) 8),
				EvitaDataTypes.toTargetType(
					ByteNumberRange.from((byte) 8),
					ByteNumberRange.class
				)
			);
			assertEquals(
				ByteNumberRange.from((byte) 8),
				EvitaDataTypes.toTargetType(
					ShortNumberRange.from((short) 8),
					ByteNumberRange.class
				)
			);
			assertEquals(
				ByteNumberRange.from((byte) 8),
				EvitaDataTypes.toTargetType(
					IntegerNumberRange.from(8),
					ByteNumberRange.class
				)
			);
			assertEquals(
				ByteNumberRange.from((byte) 8),
				EvitaDataTypes.toTargetType(
					LongNumberRange.from(8L),
					ByteNumberRange.class
				)
			);

			assertEquals(
				ShortNumberRange.from((short) 8),
				EvitaDataTypes.toTargetType(
					ByteNumberRange.from((byte) 8),
					ShortNumberRange.class
				)
			);
			assertEquals(
				ShortNumberRange.from((short) 8),
				EvitaDataTypes.toTargetType(
					ShortNumberRange.from((short) 8),
					ShortNumberRange.class
				)
			);
			assertEquals(
				ShortNumberRange.from((short) 8),
				EvitaDataTypes.toTargetType(
					IntegerNumberRange.from(8),
					ShortNumberRange.class
				)
			);
			assertEquals(
				ShortNumberRange.from((short) 8),
				EvitaDataTypes.toTargetType(
					LongNumberRange.from(8L),
					ShortNumberRange.class
				)
			);

			assertEquals(
				IntegerNumberRange.from(8),
				EvitaDataTypes.toTargetType(
					ByteNumberRange.from((byte) 8),
					IntegerNumberRange.class
				)
			);
			assertEquals(
				IntegerNumberRange.from(8),
				EvitaDataTypes.toTargetType(
					ShortNumberRange.from((short) 8),
					IntegerNumberRange.class
				)
			);
			assertEquals(
				IntegerNumberRange.from(8),
				EvitaDataTypes.toTargetType(
					IntegerNumberRange.from(8),
					IntegerNumberRange.class
				)
			);
			assertEquals(
				IntegerNumberRange.from(8),
				EvitaDataTypes.toTargetType(
					LongNumberRange.from(8L),
					IntegerNumberRange.class
				)
			);

			assertEquals(
				LongNumberRange.from(8L),
				EvitaDataTypes.toTargetType(
					ByteNumberRange.from((byte) 8),
					LongNumberRange.class
				)
			);
			assertEquals(
				LongNumberRange.from(8L),
				EvitaDataTypes.toTargetType(
					ShortNumberRange.from((short) 8),
					LongNumberRange.class
				)
			);
			assertEquals(
				LongNumberRange.from(8L),
				EvitaDataTypes.toTargetType(
					IntegerNumberRange.from(8),
					LongNumberRange.class
				)
			);
			assertEquals(
				LongNumberRange.from(8L),
				EvitaDataTypes.toTargetType(
					LongNumberRange.from(8L),
					LongNumberRange.class
				)
			);

			assertEquals(
				BigDecimalNumberRange.from(
					new BigDecimal("8")
				),
				EvitaDataTypes.toTargetType(
					ByteNumberRange.from((byte) 8),
					BigDecimalNumberRange.class
				)
			);
			assertEquals(
				BigDecimalNumberRange.from(
					new BigDecimal("8")
				),
				EvitaDataTypes.toTargetType(
					ShortNumberRange.from((short) 8),
					BigDecimalNumberRange.class
				)
			);
			assertEquals(
				BigDecimalNumberRange.from(
					new BigDecimal("8")
				),
				EvitaDataTypes.toTargetType(
					IntegerNumberRange.from(8),
					BigDecimalNumberRange.class
				)
			);
			assertEquals(
				BigDecimalNumberRange.from(
					new BigDecimal("8")
				),
				EvitaDataTypes.toTargetType(
					LongNumberRange.from(8L),
					BigDecimalNumberRange.class
				)
			);

			assertEquals(
				ByteNumberRange.from((byte) 8),
				EvitaDataTypes.toTargetType(
					"[8,]", ByteNumberRange.class
				)
			);
			assertEquals(
				ShortNumberRange.from((short) 8),
				EvitaDataTypes.toTargetType(
					"[8,]", ShortNumberRange.class
				)
			);
			assertEquals(
				IntegerNumberRange.from(8),
				EvitaDataTypes.toTargetType(
					"[8,]", IntegerNumberRange.class
				)
			);
			assertEquals(
				LongNumberRange.from(8L),
				EvitaDataTypes.toTargetType(
					"[8,]", LongNumberRange.class
				)
			);
			assertEquals(
				BigDecimalNumberRange.from(
					new BigDecimal(8)
				),
				EvitaDataTypes.toTargetType(
					"[8,]",
					BigDecimalNumberRange.class
				)
			);

			assertEquals(
				BigDecimalNumberRange.to(
					new BigDecimal("8.78"), 2
				),
				EvitaDataTypes.toTargetType(
					"[,8.78]",
					BigDecimalNumberRange.class, 2
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible types"
			+ " to NumberRange"
		)
		void shouldFailToConvertToNumberRange() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					Currency.getInstance("CZK"),
					IntegerNumberRange.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"),
					IntegerNumberRange.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"AB", IntegerNumberRange.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to Locale")
	class ConvertToLocaleTest {

		@Test
		@DisplayName(
			"should convert to Locale"
		)
		void shouldConvertToLocale() {
			assertEquals(
				Locale.ENGLISH,
				EvitaDataTypes.toTargetType(
					Locale.ENGLISH, Locale.class
				)
			);
			assertEquals(
				Locale.ENGLISH,
				EvitaDataTypes.toTargetType(
					"en", Locale.class
				)
			);
			assertEquals(
				new Locale("en", "US"),
				EvitaDataTypes.toTargetType(
					"en-US", Locale.class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible values"
			+ " to Locale"
		)
		void shouldFailToConvertToLocale() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"WHATEVER", Locale.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"),
					Locale.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"", Locale.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"-cs", Locale.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to UUID")
	class ConvertToUuidTest {

		@Test
		@DisplayName("should convert to UUID")
		void shouldConvertToUuid() {
			final UUID uuid = UUID.randomUUID();

			assertEquals(
				uuid,
				EvitaDataTypes.toTargetType(
					uuid, UUID.class
				)
			);
			assertEquals(
				uuid,
				EvitaDataTypes.toTargetType(
					uuid.toString(), UUID.class
				)
			);
		}

		@Test
		@DisplayName(
			"should fail to convert incompatible values"
			+ " to UUID"
		)
		void shouldFailToConvertToUuid() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"WHATEVER", UUID.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					new BigDecimal("8.78"), UUID.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"", UUID.class
				)
			);
		}
	}

	@Nested
	@DisplayName("BigDecimal string formatting")
	class BigDecimalFormattingTest {

		@Test
		@DisplayName(
			"should convert string BigDecimal values"
			+ " properly"
		)
		void shouldConvertStringBigDecimalValues() {
			final String integerValueStr = "1";
			final BigDecimal integerValue =
				BigDecimal.valueOf(1);
			assertEquals(
				integerValue,
				EvitaDataTypes.toTargetType(
					integerValueStr, BigDecimal.class
				)
			);

			final String positiveStr = "+3.14";
			final BigDecimal positiveValue =
				BigDecimal.valueOf(3.14);
			assertEquals(
				positiveValue,
				EvitaDataTypes.toTargetType(
					positiveStr, BigDecimal.class
				)
			);

			final String negativeStr = "-2.5";
			final BigDecimal negativeValue =
				BigDecimal.valueOf(-2.5);
			assertEquals(
				negativeValue,
				EvitaDataTypes.toTargetType(
					negativeStr, BigDecimal.class
				)
			);

			final String zeroLengthStr = ".5";
			final BigDecimal zeroLengthValue =
				BigDecimal.valueOf(0.5);
			assertEquals(
				zeroLengthValue,
				EvitaDataTypes.toTargetType(
					zeroLengthStr, BigDecimal.class
				)
			);

			final String exponentialStr = "2.5E8";
			final BigDecimal exponentialValue =
				BigDecimal.valueOf(2.5e8);
			assertEquals(
				exponentialValue,
				EvitaDataTypes.toTargetType(
					exponentialStr, BigDecimal.class
				)
			);

			final String zeroExponentStr = "2.5e0";
			final BigDecimal zeroExponentValue =
				BigDecimal.valueOf(2.5);
			assertEquals(
				zeroExponentValue,
				EvitaDataTypes.toTargetType(
					zeroExponentStr, BigDecimal.class
				)
			);
		}

		@Test
		@DisplayName(
			"should format BigDecimal values properly"
		)
		void shouldFormatBigDecimalValues() {
			assertEquals(
				"1",
				formatValue(new BigDecimal("1"))
			);
			assertEquals(
				"3.14",
				formatValue(new BigDecimal("+3.14"))
			);
			assertEquals(
				"-2.5",
				formatValue(new BigDecimal("-2.5"))
			);
			assertEquals(
				"0.5",
				formatValue(new BigDecimal(".5"))
			);
			assertEquals(
				"2.5e8",
				formatValue(new BigDecimal("2.5E8"))
			);
			assertEquals(
				"-2.5e-8",
				formatValue(new BigDecimal("-2.5E-8"))
			);
			assertEquals(
				"2.5",
				formatValue(new BigDecimal("2.5e0"))
			);
		}
	}

	@Nested
	@DisplayName("Supported types")
	class SupportedTypesTest {

		@Test
		@DisplayName(
			"should return non-empty set of supported"
			+ " types"
		)
		void shouldReturnNonEmptySetOfSupportedTypes() {
			final Set<Class<?>> types =
				EvitaDataTypes.getSupportedDataTypes();

			assertNotNull(types);
			assertFalse(types.isEmpty());
		}

		@Test
		@DisplayName(
			"should contain all expected types"
		)
		void shouldContainAllExpectedTypes() {
			final Set<Class<?>> types =
				EvitaDataTypes.getSupportedDataTypes();

			assertTrue(types.contains(String.class));
			assertTrue(types.contains(Byte.class));
			assertTrue(types.contains(byte.class));
			assertTrue(types.contains(Short.class));
			assertTrue(types.contains(short.class));
			assertTrue(types.contains(Integer.class));
			assertTrue(types.contains(int.class));
			assertTrue(types.contains(Long.class));
			assertTrue(types.contains(long.class));
			assertTrue(types.contains(Boolean.class));
			assertTrue(types.contains(boolean.class));
			assertTrue(types.contains(Character.class));
			assertTrue(types.contains(char.class));
			assertTrue(
				types.contains(BigDecimal.class)
			);
			assertTrue(
				types.contains(OffsetDateTime.class)
			);
			assertTrue(
				types.contains(LocalDateTime.class)
			);
			assertTrue(
				types.contains(LocalDate.class)
			);
			assertTrue(
				types.contains(LocalTime.class)
			);
			assertTrue(
				types.contains(DateTimeRange.class)
			);
			assertTrue(
				types.contains(
					BigDecimalNumberRange.class
				)
			);
			assertTrue(
				types.contains(
					LongNumberRange.class
				)
			);
			assertTrue(
				types.contains(
					IntegerNumberRange.class
				)
			);
			assertTrue(
				types.contains(
					ShortNumberRange.class
				)
			);
			assertTrue(
				types.contains(
					ByteNumberRange.class
				)
			);
			assertTrue(types.contains(Locale.class));
			assertTrue(
				types.contains(Currency.class)
			);
			assertTrue(types.contains(UUID.class));
			assertTrue(
				types.contains(Predecessor.class)
			);
			assertTrue(
				types.contains(
					ReferencedEntityPredecessor.class
				)
			);
		}

		@Test
		@DisplayName(
			"should return unmodifiable set"
		)
		void shouldReturnUnmodifiableSet() {
			final Set<Class<?>> types =
				EvitaDataTypes.getSupportedDataTypes();

			assertThrows(
				UnsupportedOperationException.class,
				() -> types.add(Object.class)
			);
			assertThrows(
				UnsupportedOperationException.class,
				() -> types.remove(String.class)
			);
		}

		@Test
		@DisplayName(
			"should return true for all supported"
			+ " types"
		)
		void shouldReturnTrueForAllSupportedTypes() {
			assertTrue(
				EvitaDataTypes.isSupportedType(
					String.class
				)
			);
			assertTrue(
				EvitaDataTypes.isSupportedType(
					Integer.class
				)
			);
			assertTrue(
				EvitaDataTypes.isSupportedType(
					int.class
				)
			);
			assertTrue(
				EvitaDataTypes.isSupportedType(
					BigDecimal.class
				)
			);
			assertTrue(
				EvitaDataTypes.isSupportedType(
					OffsetDateTime.class
				)
			);
			assertTrue(
				EvitaDataTypes.isSupportedType(
					UUID.class
				)
			);
			assertTrue(
				EvitaDataTypes.isSupportedType(
					Predecessor.class
				)
			);
		}

		@Test
		@DisplayName(
			"should return false for unsupported types"
		)
		void shouldReturnFalseForUnsupportedTypes() {
			assertFalse(
				EvitaDataTypes.isSupportedType(
					Float.class
				)
			);
			assertFalse(
				EvitaDataTypes.isSupportedType(
					Double.class
				)
			);
			assertFalse(
				EvitaDataTypes.isSupportedType(
					Object.class
				)
			);
		}

		@Test
		@DisplayName(
			"should return true for supported array"
			+ " types"
		)
		void shouldReturnTrueForSupportedArrayTypes() {
			assertTrue(
				EvitaDataTypes.isSupportedTypeOrItsArray(
					String[].class
				)
			);
			assertTrue(
				EvitaDataTypes.isSupportedTypeOrItsArray(
					Integer[].class
				)
			);
		}

		@Test
		@DisplayName(
			"should return false for unsupported array"
			+ " types"
		)
		void shouldReturnFalseForUnsupportedArrayTypes() {
			assertFalse(
				EvitaDataTypes.isSupportedTypeOrItsArray(
					Float[].class
				)
			);
		}

		/**
		 * Accepts supported types and their arrays, `Predecessor` included, as attribute types.
		 *
		 * @throws AssertionError when a supported type or its array is refused
		 */
		@Test
		@DisplayName("should accept supported types and their arrays as attribute types")
		void shouldAcceptSupportedTypeAsAttributeTypeWhenItIsNotExpression() {
			assertTrue(EvitaDataTypes.isSupportedAttributeType(String.class));
			assertTrue(EvitaDataTypes.isSupportedAttributeType(String[].class));
			assertTrue(EvitaDataTypes.isSupportedAttributeType(Integer[].class));
			assertTrue(EvitaDataTypes.isSupportedAttributeType(Predecessor.class));
		}

		/**
		 * Refuses `Expression`, which the general type check accepts for queries, and types no check supports.
		 *
		 * @throws AssertionError when an expression, an expression array or an unsupported type is accepted
		 */
		@Test
		@DisplayName("should refuse expressions, their arrays and unsupported types as attribute types")
		void shouldRefuseAttributeTypeWhenItIsExpressionOrUnsupported() {
			assertFalse(EvitaDataTypes.isSupportedAttributeType(Expression.class));
			assertFalse(EvitaDataTypes.isSupportedAttributeType(Expression[].class));
			assertFalse(EvitaDataTypes.isSupportedAttributeType(Float[].class));
			assertFalse(EvitaDataTypes.isSupportedAttributeType(Object.class));
		}

		@Test
		@DisplayName(
			"should recognize supported enums"
		)
		void shouldRecognizeSupportedEnums() {
			// Scope is annotated with @SupportedEnum
			assertTrue(
				EvitaDataTypes
					.isSupportedTypeOrItsArrayOrEnum(
						Scope.class
					)
			);
			assertTrue(
				EvitaDataTypes
					.isSupportedTypeOrItsArrayOrEnum(
						Scope[].class
					)
			);
		}

		@Test
		@DisplayName(
			"should return true for enum type"
		)
		void shouldReturnTrueForEnumType() {
			assertTrue(
				EvitaDataTypes.isEnumOrArrayOfEnums(
					Scope.class
				)
			);
		}

		@Test
		@DisplayName(
			"should return true for enum array type"
		)
		void shouldReturnTrueForEnumArrayType() {
			assertTrue(
				EvitaDataTypes.isEnumOrArrayOfEnums(
					Scope[].class
				)
			);
		}

		@Test
		@DisplayName(
			"should return false for non-enum type"
		)
		void shouldReturnFalseForNonEnumType() {
			assertFalse(
				EvitaDataTypes.isEnumOrArrayOfEnums(
					String.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to supported type")
	class ToSupportedTypeTest {

		@Test
		@DisplayName(
			"should return null for null input"
		)
		void shouldReturnNullForNullInput() {
			assertNull(
				EvitaDataTypes.toSupportedType(null)
			);
		}

		@Test
		@DisplayName(
			"should return supported types unchanged"
		)
		void shouldReturnSupportedTypesUnchanged() {
			final String string = "hello";
			assertSame(
				string,
				EvitaDataTypes.toSupportedType(string)
			);

			final Integer integer = 42;
			assertSame(
				integer,
				EvitaDataTypes.toSupportedType(integer)
			);

			final BigDecimal decimal =
				new BigDecimal("3.14");
			assertSame(
				decimal,
				EvitaDataTypes.toSupportedType(decimal)
			);
		}

		@Test
		@DisplayName(
			"should convert Float to BigDecimal"
		)
		void shouldConvertFloatToBigDecimal() {
			final Float input = 3.14f;

			final Object result =
				EvitaDataTypes.toSupportedType(input);

			assertInstanceOf(BigDecimal.class, result);
			assertEquals(
				new BigDecimal("3.14"),
				result
			);
		}

		@Test
		@DisplayName(
			"should convert Double to BigDecimal"
		)
		void shouldConvertDoubleToBigDecimal() {
			final Double input = 3.14;

			final Object result =
				EvitaDataTypes.toSupportedType(input);

			assertInstanceOf(BigDecimal.class, result);
			assertEquals(
				new BigDecimal("3.14"),
				result
			);
		}

		@Test
		@DisplayName(
			"should convert LocalDateTime to"
			+ " OffsetDateTime"
		)
		void shouldConvertLocalDateTimeToOffsetDateTime() {
			final LocalDateTime input =
				LocalDateTime.of(
					2021, 6, 15, 10, 30
				);

			final Object result =
				EvitaDataTypes.toSupportedType(input);

			assertInstanceOf(OffsetDateTime.class, result);
			final OffsetDateTime expected =
				input.atOffset(ZoneOffset.UTC);
			assertEquals(expected, result);
		}

		@Test
		@DisplayName(
			"should throw for unsupported type"
		)
		void shouldThrowForUnsupportedType() {
			final HashMap<String, String> map =
				new HashMap<>();

			assertThrows(
				UnsupportedDataTypeException.class,
				() -> EvitaDataTypes.toSupportedType(
					map
				)
			);
		}

		@Test
		@DisplayName(
			"should pass through @SupportedEnum"
		)
		void shouldPassThroughSupportedEnum() {
			// Scope is annotated with @SupportedEnum
			assertSame(
				Scope.LIVE,
				EvitaDataTypes.toSupportedType(
					Scope.LIVE
				)
			);
		}

		@Test
		@DisplayName(
			"should convert non-@SupportedEnum to"
			+ " String"
		)
		void shouldConvertNonSupportedEnumToString() {
			// ClassifierType is NOT annotated
			// with @SupportedEnum
			final Object result =
				EvitaDataTypes.toSupportedType(
					ClassifierType.CATALOG
				);

			assertEquals("CATALOG", result);
		}
	}

	@Nested
	@DisplayName("Conversion to supported stored type")
	class ConversionToSupportedStoredType {

		@Test
		@DisplayName(
			"should keep LocalDateTime as"
			+ " LocalDateTime"
		)
		void shouldKeepLocalDateTime() {
			// the query-path variant rewrites this
			// value to an OffsetDateTime at UTC; a
			// value on its way into storage must
			// keep the type its schema declares
			final LocalDateTime input =
				LocalDateTime.of(
					2021, 6, 15, 10, 30
				);

			assertSame(
				input,
				EvitaDataTypes.toSupportedStoredType(
					input
				)
			);
		}

		@Test
		@DisplayName(
			"should keep a LocalDateTime array"
			+ " untouched"
		)
		void shouldKeepLocalDateTimeArray() {
			final LocalDateTime[] input = {
				LocalDateTime.of(
					2021, 6, 15, 10, 30
				),
				LocalDateTime.of(
					2021, 6, 16, 11, 45
				)
			};

			assertSame(
				input,
				EvitaDataTypes
					.toSupportedStoredTypeOrItsArray(
						input
					)
			);
		}

		@Test
		@DisplayName(
			"should still normalize Float to"
			+ " BigDecimal"
		)
		void shouldStillNormalizeFloat() {
			assertEquals(
				new BigDecimal("3.14"),
				EvitaDataTypes.toSupportedStoredType(
					3.14f
				)
			);
		}

		@Test
		@DisplayName(
			"should still convert non-@SupportedEnum"
			+ " to String"
		)
		void shouldStillConvertNonSupportedEnum() {
			assertEquals(
				"CATALOG",
				EvitaDataTypes.toSupportedStoredType(
					ClassifierType.CATALOG
				)
			);
		}

		@Test
		@DisplayName(
			"should still reject an unsupported type"
		)
		void shouldStillRejectUnsupportedType() {
			assertThrows(
				UnsupportedDataTypeException.class,
				() -> EvitaDataTypes
					.toSupportedStoredType(
						new HashMap<String, String>()
					)
			);
		}

		@Test
		@DisplayName(
			"should type a rebuilt array from the"
			+ " first non-null element"
		)
		void shouldTypeRebuiltArrayFromFirstNonNullElement() {
			// a leading `null` says nothing about what the
			// remaining elements normalize to - deriving the
			// component type from element zero alone rebuilt
			// a Float[] and then threw on Array.set
			final Float[] input = {null, 1.5f};

			final Serializable result =
				EvitaDataTypes
					.toSupportedStoredTypeOrItsArray(
						input
					);

			assertInstanceOf(
				BigDecimal[].class, result
			);
			final BigDecimal[] normalized =
				(BigDecimal[]) result;
			assertNull(normalized[0]);
			assertEquals(
				new BigDecimal("1.5"), normalized[1]
			);
		}

		@Test
		@DisplayName(
			"should type a rebuilt query-path array from"
			+ " the first non-null element"
		)
		void shouldTypeRebuiltQueryArrayFromFirstNonNull() {
			// same hazard on the query path, where a
			// LocalDateTime element still normalizes away
			final LocalDateTime[] input = {
				null,
				LocalDateTime.of(2026, 5, 20, 12, 19, 26)
			};

			final Serializable result =
				EvitaDataTypes.toSupportedTypeOrItsArray(
					input
				);

			assertInstanceOf(
				OffsetDateTime[].class, result
			);
			final OffsetDateTime[] normalized =
				(OffsetDateTime[]) result;
			assertNull(normalized[0]);
			assertEquals(
				input[1].atOffset(ZoneOffset.UTC),
				normalized[1]
			);
		}

		@Test
		@DisplayName(
			"should keep LocalDate and LocalTime"
			+ " untouched"
		)
		void shouldKeepLocalDateAndLocalTime() {
			final LocalDate date =
				LocalDate.of(2021, 6, 15);
			final LocalTime time =
				LocalTime.of(10, 30);

			assertSame(
				date,
				EvitaDataTypes.toSupportedStoredType(
					date
				)
			);
			assertSame(
				time,
				EvitaDataTypes.toSupportedStoredType(
					time
				)
			);
		}

	}

	@Nested
	@DisplayName("Millisecond precision of temporal values")
	class MillisecondPrecisionTest {

		/**
		 * A moment whose sub-millisecond digits are non-zero on purpose - `456789` nanoseconds beyond the
		 * `123` milliseconds. Every expectation below names the truncated value explicitly, so an
		 * implementation that stopped truncating would produce `...123456789` and fail the comparison.
		 */
		private static final OffsetDateTime NANO_PRECISE_MOMENT =
			OffsetDateTime.of(2021, 6, 15, 10, 15, 30, 123_456_789, ZoneOffset.UTC);
		private static final OffsetDateTime TRUNCATED_MOMENT =
			OffsetDateTime.of(2021, 6, 15, 10, 15, 30, 123_000_000, ZoneOffset.UTC);
		private static final LocalDateTime NANO_PRECISE_LOCAL_MOMENT =
			LocalDateTime.of(2021, 6, 15, 10, 15, 30, 123_456_789);
		private static final LocalDateTime TRUNCATED_LOCAL_MOMENT =
			LocalDateTime.of(2021, 6, 15, 10, 15, 30, 123_000_000);
		private static final LocalTime NANO_PRECISE_TIME =
			LocalTime.of(10, 15, 30, 123_456_789);
		private static final LocalTime TRUNCATED_TIME =
			LocalTime.of(10, 15, 30, 123_000_000);
		/**
		 * The latest moment evitaDB holds, written out independently of the production constants: the last whole
		 * millisecond of the highest epoch second whose millisecond count still fits a `long` with one second to
		 * spare.
		 */
		private static final long LATEST_SUPPORTED_EPOCH_MILLI = (Long.MAX_VALUE / 1_000L - 1L) * 1_000L + 999L;
		/**
		 * The earliest moment evitaDB holds - the first millisecond of the lowest supported epoch second.
		 */
		private static final long EARLIEST_SUPPORTED_EPOCH_MILLI = (Long.MIN_VALUE / 1_000L + 1L) * 1_000L;
		private static final Instant LATEST_SUPPORTED_INSTANT = Instant.ofEpochMilli(LATEST_SUPPORTED_EPOCH_MILLI);
		private static final Instant EARLIEST_SUPPORTED_INSTANT = Instant.ofEpochMilli(EARLIEST_SUPPORTED_EPOCH_MILLI);

		@Test
		@DisplayName(
			"should truncate an OffsetDateTime on"
			+ " the storage path"
		)
		void shouldTruncateOffsetDateTimeOnStoragePath() {
			final Serializable result =
				EvitaDataTypes.toSupportedStoredType(
					NANO_PRECISE_MOMENT
				);

			assertEquals(TRUNCATED_MOMENT, result);
			assertEquals(
				123_000_000,
				((OffsetDateTime) result).getNano()
			);
		}

		@Test
		@DisplayName(
			"should truncate an OffsetDateTime on"
			+ " the query path"
		)
		void shouldTruncateOffsetDateTimeOnQueryPath() {
			final Serializable result =
				EvitaDataTypes.toSupportedType(
					NANO_PRECISE_MOMENT
				);

			assertEquals(TRUNCATED_MOMENT, result);
			assertEquals(
				123_000_000,
				((OffsetDateTime) result).getNano()
			);
		}

		@Test
		@DisplayName(
			"should truncate a LocalDateTime and"
			+ " keep its type when stored"
		)
		void shouldTruncateLocalDateTimeOnStoragePath() {
			final Serializable result =
				EvitaDataTypes.toSupportedStoredType(
					NANO_PRECISE_LOCAL_MOMENT
				);

			assertInstanceOf(
				LocalDateTime.class, result
			);
			assertEquals(
				TRUNCATED_LOCAL_MOMENT, result
			);
			assertEquals(
				123_000_000,
				((LocalDateTime) result).getNano()
			);
		}

		@Test
		@DisplayName(
			"should truncate a LocalDateTime before"
			+ " rewriting it to UTC on the query path"
		)
		void shouldTruncateLocalDateTimeOnQueryPath() {
			final Serializable result =
				EvitaDataTypes.toSupportedType(
					NANO_PRECISE_LOCAL_MOMENT
				);

			assertInstanceOf(
				OffsetDateTime.class, result
			);
			assertEquals(
				TRUNCATED_LOCAL_MOMENT
					.atOffset(ZoneOffset.UTC),
				result
			);
			assertEquals(
				123_000_000,
				((OffsetDateTime) result).getNano()
			);
		}

		@Test
		@DisplayName(
			"should truncate a LocalTime on both"
			+ " paths"
		)
		void shouldTruncateLocalTime() {
			final Serializable stored =
				EvitaDataTypes.toSupportedStoredType(
					NANO_PRECISE_TIME
				);
			final Serializable queried =
				EvitaDataTypes.toSupportedType(
					NANO_PRECISE_TIME
				);

			assertEquals(TRUNCATED_TIME, stored);
			assertEquals(TRUNCATED_TIME, queried);
			assertEquals(
				123_000_000,
				((LocalTime) stored).getNano()
			);
			assertEquals(
				123_000_000,
				((LocalTime) queried).getNano()
			);
		}

		@Test
		@DisplayName(
			"should truncate every element of a"
			+ " temporal array"
		)
		void shouldTruncateTemporalArrays() {
			final OffsetDateTime[] moments = {
				NANO_PRECISE_MOMENT,
				OffsetDateTime.of(
					2021, 6, 16, 11, 45, 0,
					999_999_999, ZoneOffset.UTC
				)
			};

			final Serializable result =
				EvitaDataTypes
					.toSupportedStoredTypeOrItsArray(
						moments
					);

			assertInstanceOf(
				OffsetDateTime[].class, result
			);
			final OffsetDateTime[] normalized =
				(OffsetDateTime[]) result;
			assertEquals(
				TRUNCATED_MOMENT, normalized[0]
			);
			assertEquals(
				OffsetDateTime.of(
					2021, 6, 16, 11, 45, 0,
					999_000_000, ZoneOffset.UTC
				),
				normalized[1]
			);
		}

		@Test
		@DisplayName(
			"should truncate every element of a"
			+ " LocalDateTime and LocalTime array"
		)
		void shouldTruncateLocalTemporalArrays() {
			final Serializable dateTimes =
				EvitaDataTypes
					.toSupportedStoredTypeOrItsArray(
						new LocalDateTime[]{
							NANO_PRECISE_LOCAL_MOMENT
						}
					);
			final Serializable times =
				EvitaDataTypes
					.toSupportedStoredTypeOrItsArray(
						new LocalTime[]{
							NANO_PRECISE_TIME
						}
					);

			assertInstanceOf(
				LocalDateTime[].class, dateTimes
			);
			assertEquals(
				TRUNCATED_LOCAL_MOMENT,
				((LocalDateTime[]) dateTimes)[0]
			);
			assertInstanceOf(
				LocalTime[].class, times
			);
			assertEquals(
				TRUNCATED_TIME,
				((LocalTime[]) times)[0]
			);
		}

		@Test
		@DisplayName(
			"should leave an already truncated value"
			+ " as the very same instance"
		)
		void shouldBeIdempotent() {
			// truncation must not churn objects, and truncating twice must not move the value again
			assertSame(
				TRUNCATED_MOMENT,
				EvitaDataTypes.toSupportedStoredType(
					TRUNCATED_MOMENT
				)
			);
			assertSame(
				TRUNCATED_LOCAL_MOMENT,
				EvitaDataTypes.toSupportedStoredType(
					TRUNCATED_LOCAL_MOMENT
				)
			);
			assertSame(
				TRUNCATED_TIME,
				EvitaDataTypes.toSupportedStoredType(
					TRUNCATED_TIME
				)
			);
			assertEquals(
				TRUNCATED_MOMENT,
				EvitaDataTypes.toSupportedStoredType(
					EvitaDataTypes
						.toSupportedStoredType(
							NANO_PRECISE_MOMENT
						)
				)
			);
		}

		@Test
		@DisplayName(
			"should cut a stored value and a query"
			+ " probe to the same moment"
		)
		void shouldMakeStoredValueAndQueryProbeMeet() {
			final Serializable stored =
				EvitaDataTypes.toSupportedStoredType(
					NANO_PRECISE_MOMENT
				);
			final Serializable probe =
				EvitaDataTypes.toSupportedType(
					NANO_PRECISE_MOMENT
				);

			// both halves are pinned to the exact truncated moment, so neither can drift together
			assertEquals(TRUNCATED_MOMENT, stored);
			assertEquals(TRUNCATED_MOMENT, probe);
			assertEquals(stored, probe);
			assertNotEquals(
				NANO_PRECISE_MOMENT, stored
			);
		}

		@Test
		@DisplayName(
			"should leave a LocalDate untouched"
		)
		void shouldLeaveLocalDateUntouched() {
			// a local date carries no sub-day component at all
			final LocalDate date =
				LocalDate.of(2021, 6, 15);

			assertSame(
				date,
				EvitaDataTypes.toSupportedStoredType(
					date
				)
			);
			assertSame(
				date,
				EvitaDataTypes.toSupportedType(date)
			);
		}

		@Test
		@DisplayName(
			"should leave a DateTimeRange and its"
			+ " sub-millisecond bounds untouched"
		)
		void shouldLeaveDateTimeRangeUntouched() {
			// DateTimeRange compares at second granularity, so its bounds are deliberately not cut
			final DateTimeRange range =
				DateTimeRange.between(
					NANO_PRECISE_MOMENT,
					NANO_PRECISE_MOMENT.plusDays(1)
				);

			assertSame(
				range,
				EvitaDataTypes.toSupportedStoredType(
					range
				)
			);
			assertEquals(
				123_456_789,
				range.getPreciseFrom().getNano()
			);
		}

		@Test
		@DisplayName(
			"should still build a DateTimeRange with"
			+ " open bounds"
		)
		void shouldStillBuildOpenEndedRanges() {
			// the open bounds are LocalDateTime.MIN / MAX internally - the guard must not reach them
			final DateTimeRange since =
				DateTimeRange.since(NANO_PRECISE_MOMENT);
			final DateTimeRange until =
				DateTimeRange.until(NANO_PRECISE_MOMENT);
			final DateTimeRange widest =
				DateTimeRange.between(
					LocalDateTime.MIN, LocalDateTime.MAX,
					ZoneOffset.UTC
				);

			assertSame(
				since,
				EvitaDataTypes.toSupportedStoredType(
					since
				)
			);
			assertSame(
				until,
				EvitaDataTypes.toSupportedStoredType(
					until
				)
			);
			assertSame(
				widest,
				EvitaDataTypes.toSupportedStoredType(
					widest
				)
			);
		}

		@Test
		@DisplayName("should clamp the JDK temporal sentinels to the edges of the supported window")
		void shouldClampJdkSentinelsToSupportedWindow() {
			final OffsetDateTime latest = (OffsetDateTime) EvitaDataTypes.toSupportedType(OffsetDateTime.MAX);
			final OffsetDateTime earliest = (OffsetDateTime) EvitaDataTypes.toSupportedType(OffsetDateTime.MIN);

			// the instant is clamped, the offset of the sentinel is kept
			assertEquals(OffsetDateTime.ofInstant(LATEST_SUPPORTED_INSTANT, ZoneOffset.MIN), latest);
			assertEquals("+292278994-08-16T13:12:54.999-18:00", latest.toString());
			assertEquals(OffsetDateTime.ofInstant(EARLIEST_SUPPORTED_INSTANT, ZoneOffset.MAX), earliest);
			// both edges encode as epoch milliseconds without overflow - what every temporal index key needs
			assertEquals(LATEST_SUPPORTED_EPOCH_MILLI, latest.toInstant().toEpochMilli());
			assertEquals(EARLIEST_SUPPORTED_EPOCH_MILLI, earliest.toInstant().toEpochMilli());

			// a local date-time is clamped as the wall clock at UTC
			assertEquals(
				LocalDateTime.ofInstant(LATEST_SUPPORTED_INSTANT, ZoneOffset.UTC),
				EvitaDataTypes.toSupportedStoredType(LocalDateTime.MAX)
			);
			assertEquals(
				LocalDateTime.ofInstant(EARLIEST_SUPPORTED_INSTANT, ZoneOffset.UTC),
				EvitaDataTypes.toSupportedStoredType(LocalDateTime.MIN)
			);
		}

		@Test
		@DisplayName("should clamp without truncating through the public clamp-only helper")
		void shouldClampWithoutTruncatingThroughPublicHelper() {
			assertEquals(
				OffsetDateTime.ofInstant(LATEST_SUPPORTED_INSTANT, ZoneOffset.MIN),
				EvitaDataTypes.clampToSupportedWindow(OffsetDateTime.MAX)
			);
			assertEquals(
				LocalDateTime.ofInstant(EARLIEST_SUPPORTED_INSTANT, ZoneOffset.UTC),
				EvitaDataTypes.clampToSupportedWindow(LocalDateTime.MIN)
			);
			assertEquals(LATEST_SUPPORTED_INSTANT, EvitaDataTypes.clampToSupportedWindow(Instant.MAX));
			assertEquals(EARLIEST_SUPPORTED_INSTANT, EvitaDataTypes.clampToSupportedWindow(Instant.MIN));

			// inside the window the very same instance returns, sub-millisecond digits included
			final OffsetDateTime nanos = OffsetDateTime.of(2030, 1, 2, 3, 4, 5, 123_456_789, ZoneOffset.UTC);
			assertSame(nanos, EvitaDataTypes.clampToSupportedWindow(nanos));
			final LocalDateTime localNanos = LocalDateTime.of(2030, 1, 2, 3, 4, 5, 123_456_789);
			assertSame(localNanos, EvitaDataTypes.clampToSupportedWindow(localNanos));
			final Instant instantNanos = nanos.toInstant();
			assertSame(instantNanos, EvitaDataTypes.clampToSupportedWindow(instantNanos));
		}

		@Test
		@DisplayName("should keep every moment of the edge seconds through the public clamp-only helper")
		void shouldKeepEveryMomentOfEdgeSecondsThroughPublicHelper() {
			// the last nanosecond of the latest supported second lies inside the window - the helper compares seconds
			final Instant lastNanosecond =
				Instant.ofEpochSecond(LATEST_SUPPORTED_INSTANT.getEpochSecond(), 999_999_999L);
			assertSame(lastNanosecond, EvitaDataTypes.clampToSupportedWindow(lastNanosecond));
			final OffsetDateTime lastOffsetNanosecond = OffsetDateTime.ofInstant(lastNanosecond, ZoneOffset.UTC);
			assertSame(lastOffsetNanosecond, EvitaDataTypes.clampToSupportedWindow(lastOffsetNanosecond));
			final LocalDateTime lastLocalNanosecond = LocalDateTime.ofInstant(lastNanosecond, ZoneOffset.UTC);
			assertSame(lastLocalNanosecond, EvitaDataTypes.clampToSupportedWindow(lastLocalNanosecond));
			// and so does the first moment of the earliest one
			assertSame(EARLIEST_SUPPORTED_INSTANT, EvitaDataTypes.clampToSupportedWindow(EARLIEST_SUPPORTED_INSTANT));
			final OffsetDateTime earliest = OffsetDateTime.ofInstant(EARLIEST_SUPPORTED_INSTANT, ZoneOffset.UTC);
			assertSame(earliest, EvitaDataTypes.clampToSupportedWindow(earliest));
			final LocalDateTime localEarliest = LocalDateTime.ofInstant(EARLIEST_SUPPORTED_INSTANT, ZoneOffset.UTC);
			assertSame(localEarliest, EvitaDataTypes.clampToSupportedWindow(localEarliest));

			// one second beyond the latest one and one nanosecond before the earliest one are clamped onto the edges
			assertEquals(
				LATEST_SUPPORTED_INSTANT, EvitaDataTypes.clampToSupportedWindow(lastNanosecond.plusSeconds(1L))
			);
			assertEquals(
				OffsetDateTime.ofInstant(LATEST_SUPPORTED_INSTANT, ZoneOffset.UTC),
				EvitaDataTypes.clampToSupportedWindow(lastOffsetNanosecond.plusSeconds(1L))
			);
			assertEquals(
				LocalDateTime.ofInstant(LATEST_SUPPORTED_INSTANT, ZoneOffset.UTC),
				EvitaDataTypes.clampToSupportedWindow(lastLocalNanosecond.plusSeconds(1L))
			);
			assertEquals(
				LocalDateTime.ofInstant(LATEST_SUPPORTED_INSTANT, ZoneOffset.UTC),
				EvitaDataTypes.clampToSupportedWindow(LocalDateTime.MAX)
			);
			assertEquals(
				EARLIEST_SUPPORTED_INSTANT,
				EvitaDataTypes.clampToSupportedWindow(EARLIEST_SUPPORTED_INSTANT.minusNanos(1L))
			);
			assertEquals(earliest, EvitaDataTypes.clampToSupportedWindow(earliest.minusNanos(1L)));
			assertEquals(localEarliest, EvitaDataTypes.clampToSupportedWindow(localEarliest.minusNanos(1L)));
		}

		@Test
		@DisplayName("should clamp a stored value and a query probe of the same sentinel to the same moment")
		void shouldClampStoredValueAndQueryProbeAlike() {
			assertEquals(
				EvitaDataTypes.toSupportedStoredType(OffsetDateTime.MAX),
				EvitaDataTypes.toSupportedType(OffsetDateTime.MAX)
			);
			assertEquals(
				EvitaDataTypes.toSupportedStoredType(OffsetDateTime.MIN),
				EvitaDataTypes.toSupportedType(OffsetDateTime.MIN)
			);
			// the query path turns a local date-time into an offset one at UTC - after clamping, at the same instant
			final OffsetDateTime probe = (OffsetDateTime) EvitaDataTypes.toSupportedType(LocalDateTime.MAX);
			assertEquals(ZoneOffset.UTC, probe.getOffset());
			assertEquals(
				((LocalDateTime) EvitaDataTypes.toSupportedStoredType(LocalDateTime.MAX)).toInstant(ZoneOffset.UTC),
				probe.toInstant()
			);
		}

		@Test
		@DisplayName("should keep the offset of a clamped moment whatever it is")
		void shouldKeepOffsetOfClampedMoment() {
			final ZoneOffset offset = ZoneOffset.ofHours(5);
			final OffsetDateTime clamped = (OffsetDateTime) EvitaDataTypes.toSupportedStoredType(
				LocalDateTime.MAX.atOffset(offset)
			);

			assertEquals(offset, clamped.getOffset());
			assertEquals(LATEST_SUPPORTED_INSTANT, clamped.toInstant());
		}

		@Test
		@DisplayName("should leave a moment inside the window untouched and never clamp below it")
		void shouldLeaveMomentInsideWindowUntouched() {
			// the last second of the window, half way through - accepted as the very same instance
			final OffsetDateTime insideLastSecond = OffsetDateTime.ofInstant(
				LATEST_SUPPORTED_INSTANT.minusMillis(499L), ZoneOffset.UTC
			);
			assertSame(insideLastSecond, EvitaDataTypes.toSupportedStoredType(insideLastSecond));
			final OffsetDateTime insideFirstSecond =
				OffsetDateTime.ofInstant(EARLIEST_SUPPORTED_INSTANT, ZoneOffset.UTC);
			assertSame(insideFirstSecond, EvitaDataTypes.toSupportedStoredType(insideFirstSecond));

			// one second beyond the window lands on its last millisecond, which sorts after anything accepted as is
			final OffsetDateTime beyond = (OffsetDateTime) EvitaDataTypes.toSupportedStoredType(
				OffsetDateTime.ofInstant(LATEST_SUPPORTED_INSTANT.plusSeconds(1L), ZoneOffset.UTC)
			);
			assertEquals(LATEST_SUPPORTED_INSTANT, beyond.toInstant());
			assertTrue(beyond.isAfter(insideLastSecond));
		}

		@Test
		@DisplayName("should clamp a sentinel inside a temporal array")
		void shouldClampSentinelInsideArray() {
			final Serializable result = EvitaDataTypes.toSupportedStoredTypeOrItsArray(
				new LocalDateTime[]{NANO_PRECISE_LOCAL_MOMENT, LocalDateTime.MAX}
			);

			assertArrayEquals(
				new LocalDateTime[]{
					TRUNCATED_LOCAL_MOMENT,
					LocalDateTime.ofInstant(LATEST_SUPPORTED_INSTANT, ZoneOffset.UTC)
				},
				(LocalDateTime[]) result
			);
		}

		@Test
		@DisplayName(
			"should accept every realistic calendar"
			+ " year"
		)
		void shouldAcceptRealisticYears() {
			final LocalDateTime endOfYear9999 =
				LocalDateTime.of(
					9999, 12, 31, 23, 59, 59,
					999_999_999
				);
			final LocalDateTime startOfYear1 =
				LocalDateTime.of(1, 1, 1, 0, 0);

			assertEquals(
				LocalDateTime.of(
					9999, 12, 31, 23, 59, 59,
					999_000_000
				),
				EvitaDataTypes.toSupportedStoredType(
					endOfYear9999
				)
			);
			assertSame(
				startOfYear1,
				EvitaDataTypes.toSupportedStoredType(
					startOfYear1
				)
			);
		}

		@Test
		@DisplayName(
			"should report temporal values as"
			+ " requiring normalization"
		)
		void shouldReportTemporalValuesAsRequiringNormalization() {
			// a supported *type* is not a normalized *value* - see EvitaDataTypes#requiresNormalization
			assertTrue(
				EvitaDataTypes.requiresNormalization(
					TRUNCATED_MOMENT
				)
			);
			assertTrue(
				EvitaDataTypes.requiresNormalization(
					TRUNCATED_LOCAL_MOMENT
				)
			);
			assertTrue(
				EvitaDataTypes.requiresNormalization(
					TRUNCATED_TIME
				)
			);
			assertTrue(
				EvitaDataTypes.requiresNormalization(
					3.14f
				)
			);
			assertFalse(
				EvitaDataTypes.requiresNormalization(
					LocalDate.of(2021, 6, 15)
				)
			);
			assertFalse(
				EvitaDataTypes.requiresNormalization(
					"code"
				)
			);
			assertFalse(
				EvitaDataTypes.requiresNormalization(
					DateTimeRange.since(
						TRUNCATED_MOMENT
					)
				)
			);
			// the ARRAY arm, which is load-bearing and otherwise unasserted: the scalar `toSupportedType` rejects an
			// array outright, so an array-valued constraint argument has to reach `toSupportedTypeOrItsArray`
			// instead. Were this to report `true`, `BaseConstraint.convertArgumentsIfNeeded`'s second pass would
			// throw `UnsupportedDataTypeException` on every array-valued argument - including one whose components
			// carry nanoseconds, which is why the probe below does
			assertFalse(
				EvitaDataTypes.requiresNormalization(
					new OffsetDateTime[]{
						TRUNCATED_MOMENT.plusNanos(123_456L),
						TRUNCATED_MOMENT.plusNanos(654_321L)
					}
				)
			);
			assertFalse(
				EvitaDataTypes.requiresNormalization(
					new String[]{"code", "ean"}
				)
			);
		}
	}

	@Nested
	@DisplayName("Size estimation")
	class EstimateSizeTest {

		@Test
		@DisplayName(
			"should return zero for null"
		)
		void shouldReturnZeroForNull() {
			assertEquals(
				0,
				EvitaDataTypes.estimateSize(null)
			);
		}

		@Test
		@DisplayName(
			"should estimate size of String"
		)
		void shouldEstimateSizeOfString() {
			final String value = "hello";
			final int size =
				EvitaDataTypes.estimateSize(value);

			assertEquals(
				MemoryMeasuringConstants
					.computeStringSize(value),
				size
			);
		}

		@Test
		@DisplayName(
			"should estimate size of Byte"
		)
		void shouldEstimateSizeOfByte() {
			final Byte value = (byte) 1;
			assertEquals(JolHeapSize.shallowSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of Short"
		)
		void shouldEstimateSizeOfShort() {
			final Short value = (short) 1;
			assertEquals(JolHeapSize.shallowSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of Integer"
		)
		void shouldEstimateSizeOfInteger() {
			final Integer value = 1;
			assertEquals(JolHeapSize.shallowSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of Long"
		)
		void shouldEstimateSizeOfLong() {
			final Long value = 1L;
			assertEquals(JolHeapSize.shallowSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of Boolean"
		)
		void shouldEstimateSizeOfBoolean() {
			final Boolean value = true;
			assertEquals(JolHeapSize.shallowSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of Character"
		)
		void shouldEstimateSizeOfCharacter() {
			final Character value = 'A';
			assertEquals(JolHeapSize.shallowSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of BigDecimal"
		)
		void shouldEstimateSizeOfBigDecimal() {
			// `1.23` fits the inline `intCompact` long, so no BigInteger is allocated and the value owns
			// its whole graph - which is what passing no shared roots asserts
			final BigDecimal value = new BigDecimal("1.23");
			assertEquals(JolHeapSize.ownedSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of OffsetDateTime"
		)
		void shouldEstimateSizeOfOffsetDateTime() {
			// the ZoneOffset is interned by `ZoneOffset.ofTotalSeconds` and pulls the shared timezone-rules
			// database in with it, so it belongs to the JVM rather than to this value - naming it here is what
			// separates the ~96 bytes the value owns from the ~280 a naive deep walk reports
			final OffsetDateTime value = OffsetDateTime.now();
			assertEquals(
				JolHeapSize.ownedSize(value, value.getOffset()),
				EvitaDataTypes.estimateSize(value)
			);
		}

		@Test
		@DisplayName(
			"should estimate size of LocalDateTime"
		)
		void shouldEstimateSizeOfLocalDateTime() {
			// owns its LocalDate and LocalTime outright - nothing here is borrowed
			final LocalDateTime value = LocalDateTime.now();
			assertEquals(JolHeapSize.ownedSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of LocalDate"
		)
		void shouldEstimateSizeOfLocalDate() {
			final LocalDate value = LocalDate.now();
			assertEquals(JolHeapSize.ownedSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of LocalTime"
		)
		void shouldEstimateSizeOfLocalTime() {
			final LocalTime value = LocalTime.now();
			assertEquals(JolHeapSize.ownedSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of DateTimeRange"
		)
		void shouldEstimateSizeOfDateTimeRange() {
			// the two endpoints must share NOTHING but the offset: the estimate describes a range holding two
			// independent OffsetDateTime values, so any aliasing leaves JOL measuring less than the arithmetic
			// counts. `between(now, now)` shares everything; even `from.plusDays(1)` still shares the LocalTime,
			// since changing only the date reuses the time instance - which is a 24-byte discrepancy
			final OffsetDateTime from = OffsetDateTime.of(2026, 8, 6, 7, 30, 15, 0, ZoneOffset.UTC);
			final OffsetDateTime to = OffsetDateTime.of(2026, 8, 7, 9, 45, 30, 0, ZoneOffset.UTC);
			final DateTimeRange range = DateTimeRange.between(from, to);

			// both endpoints share the same interned ZoneOffset, which belongs to the JVM
			assertEquals(
				JolHeapSize.ownedSize(range, from.getOffset()),
				EvitaDataTypes.estimateSize(range)
			);
		}

		@Test
		@DisplayName("should estimate size of a DateTimeRange with one endpoint")
		void shouldEstimateSizeOfOpenDateTimeRange() {
			final OffsetDateTime from = OffsetDateTime.of(2026, 8, 6, 7, 30, 15, 0, ZoneOffset.UTC);
			final DateTimeRange range = DateTimeRange.since(from);

			assertEquals(JolHeapSize.ownedSize(range, ZoneOffset.UTC), EvitaDataTypes.estimateSize(range));
		}

		@Test
		@DisplayName(
			"should estimate size of NumberRange"
			+ " (from-only)"
		)
		void shouldEstimateSizeOfNumberRangeFromOnly() {
			final LongNumberRange range =
				LongNumberRange.from(10L);
			final int size =
				EvitaDataTypes.estimateSize(range);

			assertTrue(
				size > 0,
				"NumberRange from-only size should"
					+ " be positive"
			);
		}

		@Test
		@DisplayName(
			"should estimate size of NumberRange"
			+ " (to-only)"
		)
		void shouldEstimateSizeOfNumberRangeToOnly() {
			final LongNumberRange range =
				LongNumberRange.to(10L);
			final int size =
				EvitaDataTypes.estimateSize(range);

			assertTrue(
				size > 0,
				"NumberRange to-only size should"
					+ " be positive"
			);
		}

		@Test
		@DisplayName(
			"should estimate size of NumberRange"
			+ " (both bounds)"
		)
		void shouldEstimateSizeOfNumberRangeBothBounds() {
			final LongNumberRange range =
				LongNumberRange.between(5L, 10L);
			final int size =
				EvitaDataTypes.estimateSize(range);

			assertTrue(
				size > 0,
				"NumberRange between size should"
					+ " be positive"
			);
		}

		@Test
		@DisplayName(
			"should return zero for Locale"
		)
		void shouldReturnZeroForLocale() {
			assertEquals(
				0,
				EvitaDataTypes.estimateSize(
					Locale.ENGLISH
				)
			);
		}

		@Test
		@DisplayName(
			"should return zero for Currency"
		)
		void shouldReturnZeroForCurrency() {
			assertEquals(
				0,
				EvitaDataTypes.estimateSize(
					Currency.getInstance("USD")
				)
			);
		}

		@Test
		@DisplayName(
			"should estimate size of UUID"
		)
		void shouldEstimateSizeOfUUID() {
			final UUID value = UUID.randomUUID();
			assertEquals(JolHeapSize.shallowSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of Predecessor"
		)
		void shouldEstimateSizeOfPredecessor() {
			final Predecessor value = new Predecessor(42);
			assertEquals(JolHeapSize.shallowSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should estimate size of"
			+ " ReferencedEntityPredecessor"
		)
		void shouldEstimateSizeOfRefEntityPredecessor() {
			final ReferencedEntityPredecessor value = new ReferencedEntityPredecessor(42);
			assertEquals(JolHeapSize.shallowSize(value), EvitaDataTypes.estimateSize(value));
		}

		@Test
		@DisplayName(
			"should return zero for Enum"
		)
		void shouldReturnZeroForEnum() {
			assertEquals(
				0,
				EvitaDataTypes.estimateSize(
					Scope.LIVE
				)
			);
		}

		@Test
		@DisplayName(
			"should estimate size of array"
		)
		void shouldEstimateSizeOfArray() {
			final Integer[] array = {1, 2, 3};
			final int size =
				EvitaDataTypes.estimateSize(array);

			// array base size + 3 elements
			// (reference + int each)
			assertTrue(
				size > 0,
				"Array size should be positive"
			);
			final int expectedBase =
				MemoryMeasuringConstants
					.ARRAY_BASE_SIZE
					+ 3
					* MemoryMeasuringConstants
					.REFERENCE_SIZE;
			assertTrue(
				size >= expectedBase,
				"Array size should include base"
					+ " overhead"
			);
		}

		@Test
		@DisplayName("should align 64-bit primitive array elements")
		void shouldEstimateSizeOfLongArray() {
			final long[] array = {1, 2, 3};
			assertEquals(JolHeapSize.shallowSize(array), EvitaDataTypes.estimateSize(array));
		}

		@Test
		@DisplayName(
			"should throw for unsupported type"
		)
		void shouldThrowForUnsupportedType() {
			assertThrows(
				UnsupportedDataTypeException.class,
				() -> EvitaDataTypes.estimateSize(
					new HashMap<>()
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to String")
	class ConvertToStringTest {

		@Test
		@DisplayName(
			"should convert Integer to String"
		)
		void shouldConvertIntegerToString() {
			assertEquals(
				"42",
				EvitaDataTypes.toTargetType(
					42, String.class
				)
			);
		}

		@Test
		@DisplayName(
			"should convert BigDecimal to String"
		)
		void shouldConvertBigDecimalToString() {
			assertEquals(
				"3.14",
				EvitaDataTypes.toTargetType(
					new BigDecimal("3.14"),
					String.class
				)
			);
		}

		@Test
		@DisplayName(
			"should convert Boolean to String"
		)
		void shouldConvertBooleanToString() {
			assertEquals(
				"true",
				EvitaDataTypes.toTargetType(
					true, String.class
				)
			);
		}

		@Test
		@DisplayName(
			"should convert null to null"
		)
		void shouldConvertNullToNull() {
			assertNull(
				EvitaDataTypes.toTargetType(
					null, String.class
				)
			);
		}

		@Test
		@DisplayName(
			"should convert array to String array"
		)
		void shouldConvertArrayToStringArray() {
			assertArrayEquals(
				new String[]{"1", "2"},
				EvitaDataTypes.toTargetType(
					new Integer[]{1, 2},
					String[].class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to Currency")
	class ConvertToCurrencyTest {

		@Test
		@DisplayName(
			"should convert String to Currency"
		)
		void shouldConvertStringToCurrency() {
			assertSame(
				Currency.getInstance("USD"), EvitaDataTypes.toTargetType(
					"USD", Currency.class
				)
			);
		}

		@Test
		@DisplayName(
			"should pass through Currency instance"
		)
		void shouldPassThroughCurrencyInstance() {
			final Currency usd =
				Currency.getInstance("USD");

			assertSame(
				usd,
				EvitaDataTypes.toTargetType(
					usd, Currency.class
				)
			);
		}

		@Test
		@DisplayName(
			"should throw for invalid currency code"
		)
		void shouldThrowForInvalidCurrencyCode() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"INVALID", Currency.class
				)
			);
		}

		@Test
		@DisplayName(
			"should throw for Number to Currency"
		)
		void shouldThrowForNumberToCurrency() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					42, Currency.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Conversion to Enum")
	class ConvertToEnumTest {

		@Test
		@DisplayName(
			"should convert String to enum"
		)
		void shouldConvertStringToEnum() {
			assertEquals(
				Scope.LIVE,
				EvitaDataTypes.toTargetType(
					"LIVE", Scope.class
				)
			);
		}

		@Test
		@DisplayName(
			"should pass through enum instance"
		)
		void shouldPassThroughEnumInstance() {
			assertSame(
				Scope.LIVE,
				EvitaDataTypes.toTargetType(
					Scope.LIVE, Scope.class
				)
			);
		}

		@Test
		@DisplayName(
			"should convert String to another enum"
			+ " value"
		)
		void shouldConvertStringToAnotherEnumValue() {
			assertEquals(
				Scope.ARCHIVED,
				EvitaDataTypes.toTargetType(
					"ARCHIVED", Scope.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Null and edge cases")
	class NullAndEdgeCaseTest {

		@Test
		@DisplayName(
			"should return null for null input"
			+ " to any type"
		)
		void shouldReturnNullForNullInputToAnyType() {
			assertNull(
				EvitaDataTypes.toTargetType(
					null, Integer.class
				)
			);
		}

		@Test
		@DisplayName(
			"should return same object when already"
			+ " correct type"
		)
		void shouldReturnSameObjectWhenCorrectType() {
			final Integer value = 42;

			assertSame(
				value,
				EvitaDataTypes.toTargetType(
					value, Integer.class
				)
			);
		}

		@Test
		@DisplayName(
			"should throw for unsupported requested"
			+ " type"
		)
		void shouldThrowForUnsupportedRequestedType() {
			assertThrows(
				IllegalArgumentException.class,
				() -> EvitaDataTypes.toTargetType(
					"test", Float.class
				)
			);
		}
	}

	@Nested
	@DisplayName("Regression bug fixes")
	class KnownBugTests {

		@Test
		@DisplayName(
			"Float and Double can be converted"
			+ " to BigDecimal"
		)
		void shouldConvertFloatAndDoubleToBigDecimal() {
			final BigDecimal fromFloat =
				EvitaDataTypes.toTargetType(
					3.14f, BigDecimal.class
				);
			assertNotNull(fromFloat);
			assertEquals(
				new BigDecimal("3.14"), fromFloat
			);

			final BigDecimal fromDouble =
				EvitaDataTypes.toTargetType(
					3.14d, BigDecimal.class
				);
			assertNotNull(fromDouble);
			assertEquals(
				new BigDecimal("3.14"), fromDouble
			);
		}

		@Test
		@DisplayName(
			"NaN and Infinity throw"
			+ " UnsupportedDataTypeException"
		)
		void shouldThrowUnsupportedDataTypeForNaN() {
			assertThrows(
				UnsupportedDataTypeException.class,
				() -> EvitaDataTypes.toSupportedType(
					Float.NaN
				)
			);
			assertThrows(
				UnsupportedDataTypeException.class,
				() -> EvitaDataTypes.toSupportedType(
					Float.POSITIVE_INFINITY
				)
			);
			assertThrows(
				UnsupportedDataTypeException.class,
				() -> EvitaDataTypes.toSupportedType(
					Double.NaN
				)
			);
			assertThrows(
				UnsupportedDataTypeException.class,
				() -> EvitaDataTypes.toSupportedType(
					Double.NEGATIVE_INFINITY
				)
			);
		}

		@Test
		@DisplayName(
			"Empty DateTimeRange [,] throws"
			+ " InconvertibleDataTypeException"
		)
		void shouldThrowInconvertibleForEmptyDateTimeRange() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"[,]", DateTimeRange.class
				)
			);
		}

		@Test
		@DisplayName(
			"Empty NumberRange [,] throws"
			+ " InconvertibleDataTypeException"
		)
		void shouldThrowInconvertibleForEmptyNumberRange() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"[,]", LongNumberRange.class
				)
			);
		}

		@Test
		@DisplayName(
			"Null array elements are preserved"
			+ " during conversion"
		)
		void shouldPreserveNullArrayElements() {
			final Integer[] result =
				EvitaDataTypes.toTargetType(
					new String[]{"42", null, "7"},
					Integer[].class
				);
			assertNotNull(result);
			assertEquals(3, result.length);
			assertEquals(42, result[0]);
			assertNull(result[1]);
			assertEquals(7, result[2]);
		}

		@Test
		@DisplayName(
			"Numbers in valid char range (0-65535)"
			+ " convert to Character"
		)
		void shouldConvertValidCharRangeNumbers() {
			final Character result =
				EvitaDataTypes.toTargetType(
					200, Character.class
				);
			assertEquals((char) 200, result);

			final Character maxChar =
				EvitaDataTypes.toTargetType(
					65535, Character.class
				);
			assertEquals((char) 65535, maxChar);

			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					-1, Character.class
				)
			);
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					65536, Character.class
				)
			);
		}

		@Test
		@DisplayName(
			"Invalid enum name throws"
			+ " InconvertibleDataTypeException"
		)
		void shouldThrowInconvertibleForInvalidEnumName() {
			assertThrows(
				InconvertibleDataTypeException.class,
				() -> EvitaDataTypes.toTargetType(
					"NONEXISTENT_VALUE",
					Scope.class
				)
			);
		}

		@Test
		@DisplayName(
			"getElementSize returns correct sizes"
			+ " for primitive types"
		)
		void shouldReturnCorrectElementSizes() {
			assertEquals(
				MemoryMeasuringConstants.BYTE_SIZE,
				MemoryMeasuringConstants
					.getElementSize(byte.class)
			);
			assertEquals(
				MemoryMeasuringConstants.SMALL_SIZE,
				MemoryMeasuringConstants
					.getElementSize(short.class)
			);
			assertEquals(
				MemoryMeasuringConstants.INT_SIZE,
				MemoryMeasuringConstants
					.getElementSize(int.class)
			);
			assertEquals(
				MemoryMeasuringConstants.LONG_SIZE,
				MemoryMeasuringConstants
					.getElementSize(long.class)
			);
			assertEquals(
				MemoryMeasuringConstants.CHAR_SIZE,
				MemoryMeasuringConstants
					.getElementSize(char.class)
			);
			assertEquals(
				MemoryMeasuringConstants
					.REFERENCE_SIZE,
				MemoryMeasuringConstants
					.getElementSize(String.class)
			);
		}
	}


	@Nested
	@DisplayName("Telling stored values apart")
	class StoredValueDiffersTest {

		@Test
		@DisplayName("should tell apart decimal ranges whose bounds encode to the same longs")
		void shouldTellApartDecimalRangesEncodedToSameLongs() {
			final BigDecimalNumberRange oneToTwo =
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"));
			final BigDecimalNumberRange tenToTwenty =
				BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"));

			// equality is the index identity and stays encoded
			assertEquals(oneToTwo, tenToTwenty);
			assertTrue(EvitaDataTypes.storedValueDiffers(oneToTwo, tenToTwenty));
		}

		@Test
		@DisplayName("should treat decimal ranges of equal bounds and effective scale as the same value")
		void shouldTreatDecimalRangesOfEqualBoundsAndEffectiveScaleAsSameValue() {
			final BigDecimalNumberRange implicitScale =
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"));

			assertFalse(
				EvitaDataTypes.storedValueDiffers(
					implicitScale, BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"))
				)
			);
			// the explicit scale equals the scale the bounds carry
			assertFalse(
				EvitaDataTypes.storedValueDiffers(
					implicitScale, BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"), 1)
				)
			);
			// the same bounds retained at another scale
			assertTrue(
				EvitaDataTypes.storedValueDiffers(
					implicitScale, BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"), 2)
				)
			);
			// the same numbers written at another scale, as for a plain BigDecimal
			assertTrue(
				EvitaDataTypes.storedValueDiffers(
					implicitScale, BigDecimalNumberRange.between(new BigDecimal("1.00"), new BigDecimal("2.00"), 1)
				)
			);
		}

		@Test
		@DisplayName("should tell apart date-time ranges naming the same instants at different offsets")
		void shouldTellApartDateTimeRangesOfSameInstantsAtDifferentOffsets() {
			final LocalDateTime noon = LocalDateTime.of(2024, 1, 1, 12, 0);
			final DateTimeRange atTwo = DateTimeRange.between(
				noon.atOffset(ZoneOffset.ofHours(2)), noon.plusHours(1).atOffset(ZoneOffset.ofHours(2))
			);
			final DateTimeRange atOne = DateTimeRange.between(
				noon.minusHours(1).atOffset(ZoneOffset.ofHours(1)), noon.atOffset(ZoneOffset.ofHours(1))
			);

			assertEquals(atTwo, atOne);
			assertTrue(EvitaDataTypes.storedValueDiffers(atTwo, atOne));
			assertFalse(
				EvitaDataTypes.storedValueDiffers(
					atTwo,
					DateTimeRange.between(
						noon.atOffset(ZoneOffset.ofHours(2)), noon.plusHours(1).atOffset(ZoneOffset.ofHours(2))
					)
				)
			);
		}

		@Test
		@DisplayName("should tell apart an open long range from one with the materialized sentinel bound")
		void shouldTellApartOpenLongRangeFromMaterializedSentinelBound() {
			final LongNumberRange open = LongNumberRange.to(5L);
			final LongNumberRange materialized = LongNumberRange.between(Long.MIN_VALUE, 5L);

			assertEquals(open, materialized);
			assertTrue(EvitaDataTypes.storedValueDiffers(open, materialized));
			assertFalse(EvitaDataTypes.storedValueDiffers(open, LongNumberRange.to(5L)));
		}

		@Test
		@DisplayName("should tell apart ranges of different classes with the same bounds")
		void shouldTellApartRangesOfDifferentClasses() {
			final IntegerNumberRange integerRange = IntegerNumberRange.between(1, 2);
			final LongNumberRange longRange = LongNumberRange.between(1L, 2L);

			assertEquals(integerRange, longRange);
			assertTrue(EvitaDataTypes.storedValueDiffers(integerRange, longRange));
		}

		@Test
		@DisplayName("should compare arrays element by element under the same rule")
		void shouldCompareArraysElementByElement() {
			final BigDecimalNumberRange[] ranges = {
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"))
			};

			assertFalse(
				EvitaDataTypes.storedValueDiffers(
					ranges,
					new BigDecimalNumberRange[]{
						BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"))
					}
				)
			);
			assertTrue(
				EvitaDataTypes.storedValueDiffers(
					ranges,
					new BigDecimalNumberRange[]{
						BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
					}
				)
			);
			assertTrue(EvitaDataTypes.storedValueDiffers(ranges, new BigDecimalNumberRange[0]));
			assertFalse(EvitaDataTypes.storedValueDiffers(new Integer[]{1, 2}, new Integer[]{1, 2}));
			assertTrue(EvitaDataTypes.storedValueDiffers(new Integer[]{1, 2}, new Integer[]{1, 3}));
			assertTrue(EvitaDataTypes.storedValueDiffers(new Integer[]{1}, 1));
		}

		@Test
		@DisplayName("should compare arrays of primitives element by element")
		void shouldCompareArraysOfPrimitivesElementByElement() {
			assertFalse(EvitaDataTypes.storedValueDiffers(new int[]{1, 2}, new int[]{1, 2}));
			assertTrue(EvitaDataTypes.storedValueDiffers(new int[]{1, 2}, new int[]{1, 3}));
		}

		@Test
		@DisplayName("should compare other values by equals")
		void shouldCompareOtherValuesByEquals() {
			assertTrue(EvitaDataTypes.storedValueDiffers(new BigDecimal("1.0"), new BigDecimal("1.00")));
			assertFalse(EvitaDataTypes.storedValueDiffers(new BigDecimal("1.0"), new BigDecimal("1.0")));
			assertFalse(EvitaDataTypes.storedValueDiffers(null, null));
			assertTrue(EvitaDataTypes.storedValueDiffers(null, "a"));
			assertTrue(EvitaDataTypes.storedValueDiffers("a", null));
		}

		@Test
		@DisplayName("should leave every value but a range to the base comparison")
		void shouldLeaveEveryValueButRangeToBaseComparison() {
			// the range question only - a rescaled decimal number is the business of the base comparison
			assertFalse(EvitaDataTypes.rangeRepresentationDiffers(new BigDecimal("1.0"), new BigDecimal("1.00")));
			assertFalse(EvitaDataTypes.rangeRepresentationDiffers(new Integer[]{1}, new Integer[]{1}));
			assertFalse(EvitaDataTypes.rangeRepresentationDiffers(null, null));
		}

		@Test
		@DisplayName("should tell apart ranges and arrays of ranges a base comparison finds the same")
		void shouldTellApartRangesAndArraysOfRangesBaseComparisonFindsSame() {
			final BigDecimalNumberRange oneToTwo =
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"));
			final BigDecimalNumberRange tenToTwenty =
				BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"));

			assertTrue(EvitaDataTypes.rangeRepresentationDiffers(oneToTwo, tenToTwenty));
			assertFalse(
				EvitaDataTypes.rangeRepresentationDiffers(
					oneToTwo, BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"))
				)
			);
			assertTrue(
				EvitaDataTypes.rangeRepresentationDiffers(
					new BigDecimalNumberRange[]{oneToTwo}, new BigDecimalNumberRange[]{tenToTwenty}
				)
			);
			assertFalse(
				EvitaDataTypes.rangeRepresentationDiffers(
					new BigDecimalNumberRange[]{oneToTwo, null}, new BigDecimalNumberRange[]{oneToTwo, null}
				)
			);
		}

		/**
		 * Complex data compare equal by their trees, and a range leaf of the tree compares equal by its encoded bounds,
		 * so two complex objects differing only in such a leaf are equal. Each shape a range can sit in - a property of
		 * a map, an item of nested arrays next to a null item, a property of a map inside an array root - must tell the
		 * two apart on its own.
		 */
		@Test
		@DisplayName("should tell apart complex data differing only in a range leaf encoded to the same longs")
		void shouldTellApartComplexDataDifferingOnlyInRangeLeaf() {
			final List<ComplexDataObject> oneToTwo = complexDataShapesHolding(
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"))
			);
			final List<ComplexDataObject> tenToTwenty = complexDataShapesHolding(
				BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
			);
			final List<ComplexDataObject> sameAsOneToTwo = complexDataShapesHolding(
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"))
			);

			for (int i = 0; i < oneToTwo.size(); i++) {
				final ComplexDataObject stored = oneToTwo.get(i);
				final ComplexDataObject replacement = tenToTwenty.get(i);
				final ComplexDataObject same = sameAsOneToTwo.get(i);
				final String shape = "shape " + i + ": " + stored;
				// equality of complex data reaches the range leaf, whose equality is the index identity
				assertEquals(stored, replacement, shape);
				assertTrue(EvitaDataTypes.storedValueDiffers(stored, replacement), shape);
				assertTrue(EvitaDataTypes.rangeRepresentationDiffers(stored, replacement), shape);
				assertFalse(EvitaDataTypes.storedValueDiffers(stored, same), shape);
				assertFalse(EvitaDataTypes.rangeRepresentationDiffers(stored, same), shape);
			}
		}

		/**
		 * A leaf of complex data that is not a range is the business of the base comparison - a rescaled decimal number
		 * is a change for `equals` and no change for `compareTo`, and the range question must answer neither way.
		 */
		@Test
		@DisplayName("should leave complex data without a range leaf to the base comparison")
		void shouldLeaveComplexDataWithoutRangeLeafToBaseComparison() {
			assertFalse(
				EvitaDataTypes.rangeRepresentationDiffers(
					new ComplexDataObject(new DataItemMap(Map.of("amount", new DataItemValue(new BigDecimal("1.0"))))),
					new ComplexDataObject(new DataItemMap(Map.of("amount", new DataItemValue(new BigDecimal("1.00")))))
				)
			);
		}

		@Test
		@DisplayName("should treat complex data read back from the storage serialization as the same value")
		void shouldTreatComplexDataReadBackFromStorageAsSameValue() {
			final Kryo kryo = KryoFactory.createKryo();
			final List<ComplexDataObject> values =
				complexDataShapesHolding(BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0")));
			for (final ComplexDataObject stored : values) {
				final ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
				try (final Output output = new Output(bytes, 256)) {
					kryo.writeClassAndObject(output, stored);
				}
				final Serializable readBack;
				try (final Input input = new Input(bytes.toByteArray())) {
					readBack = (Serializable) kryo.readClassAndObject(input);
				}

				assertNotSame(stored, readBack);
				assertFalse(
					EvitaDataTypes.storedValueDiffers(stored, readBack),
					() -> "Value read back differs from the stored one: " +
						Arrays.deepToString(new Object[]{stored, readBack})
				);
			}
		}

		@Test
		@DisplayName("should treat a value read back from the storage serialization as the same value")
		void shouldTreatValueReadBackFromStorageAsSameValue() {
			final Kryo kryo = KryoFactory.createKryo();
			final Serializable[] values = {
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0")),
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"), 1),
				BigDecimalNumberRange.from(new BigDecimal("1.5")),
				LongNumberRange.from(5L),
				LongNumberRange.between(Long.MIN_VALUE, Long.MAX_VALUE),
				DateTimeRange.between(
					OffsetDateTime.of(2024, 1, 1, 12, 0, 0, 123_456_789, ZoneOffset.ofHours(2)),
					OffsetDateTime.of(2024, 1, 2, 12, 0, 0, 0, ZoneOffset.ofHours(2))
				),
				new BigDecimalNumberRange[]{
					BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0")),
					BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
				},
				new Integer[]{1, 2}
			};
			for (final Serializable value : values) {
				// the value as an upsert stores it
				final Serializable stored = EvitaDataTypes.toSupportedStoredTypeOrItsArray(value);
				final ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
				try (final Output output = new Output(bytes, 128)) {
					kryo.writeClassAndObject(output, stored);
				}
				final Serializable readBack;
				try (final Input input = new Input(bytes.toByteArray())) {
					readBack = (Serializable) kryo.readClassAndObject(input);
				}

				assertNotSame(stored, readBack);
				assertFalse(
					EvitaDataTypes.storedValueDiffers(stored, readBack),
					() -> "Value read back differs from the stored one: " +
						Arrays.deepToString(new Object[]{stored, readBack})
				);
			}
		}

		@Test
		@DisplayName("should tell apart an open decimal range from one with the materialized sentinel bound")
		void shouldTellApartOpenDecimalRangeFromMaterializedSentinelBound() {
			final BigDecimalNumberRange open = BigDecimalNumberRange.from(new BigDecimal("1"));
			final BigDecimalNumberRange materialized =
				BigDecimalNumberRange.between(new BigDecimal("1"), new BigDecimal(Long.MAX_VALUE));

			assertEquals(open, materialized);
			assertTrue(EvitaDataTypes.storedValueDiffers(open, materialized));
		}

		@Test
		@DisplayName("should compare object arrays holding null elements or nested arrays element by element")
		void shouldCompareObjectArraysHoldingNullElementsOrNestedArraysElementByElement() {
			assertFalse(EvitaDataTypes.storedValueDiffers(new Integer[]{1, null}, new Integer[]{1, null}));
			assertTrue(EvitaDataTypes.storedValueDiffers(new Integer[]{1, null}, new Integer[]{1, 2}));
			assertTrue(EvitaDataTypes.storedValueDiffers(new Integer[]{1, 2}, new Integer[]{1, null}));
			assertFalse(
				EvitaDataTypes.storedValueDiffers(new Integer[][]{{1}, {2, 3}}, new Integer[][]{{1}, {2, 3}})
			);
			assertTrue(
				EvitaDataTypes.storedValueDiffers(new Integer[][]{{1}, {2, 3}}, new Integer[][]{{1}, {2, 4}})
			);
		}

		/**
		 * Only a range, an array of ranges or complex data stored so far puts the candidate the range question - any
		 * other stored value leaves the decision to the base comparison, whatever the candidate is.
		 */
		@Test
		@DisplayName("should tell a stored range apart from a candidate of another type, not the other way round")
		void shouldTellStoredRangeApartFromCandidateOfAnotherTypeOnly() {
			final BigDecimalNumberRange oneToTwo =
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"));
			final ComplexDataObject complexData =
				new ComplexDataObject(new DataItemMap(Map.of("range", new DataItemValue(oneToTwo))));

			assertTrue(EvitaDataTypes.rangeRepresentationDiffers(oneToTwo, null));
			assertTrue(EvitaDataTypes.rangeRepresentationDiffers(oneToTwo, new BigDecimal("1.0")));
			assertTrue(EvitaDataTypes.rangeRepresentationDiffers(new BigDecimalNumberRange[]{oneToTwo}, oneToTwo));
			assertTrue(EvitaDataTypes.rangeRepresentationDiffers(complexData, oneToTwo));
			assertFalse(EvitaDataTypes.rangeRepresentationDiffers(new BigDecimal("1.0"), oneToTwo));
			assertFalse(EvitaDataTypes.rangeRepresentationDiffers(null, oneToTwo));
		}

		@Test
		@DisplayName("should tell apart arrays of ranges of other length or with a null element on one side only")
		void shouldTellApartArraysOfRangesOfOtherLengthOrWithNullElementOnOneSideOnly() {
			final BigDecimalNumberRange oneToTwo =
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"));

			assertTrue(
				EvitaDataTypes.rangeRepresentationDiffers(
					new BigDecimalNumberRange[]{oneToTwo}, new BigDecimalNumberRange[]{oneToTwo, oneToTwo}
				)
			);
			assertTrue(
				EvitaDataTypes.rangeRepresentationDiffers(
					new BigDecimalNumberRange[]{oneToTwo, null}, new BigDecimalNumberRange[]{oneToTwo, oneToTwo}
				)
			);
			assertTrue(
				EvitaDataTypes.rangeRepresentationDiffers(
					new BigDecimalNumberRange[]{oneToTwo, oneToTwo}, new BigDecimalNumberRange[]{oneToTwo, null}
				)
			);
		}

		@Test
		@DisplayName("should tell apart arrays of decimal ranges of equal bounds retained at another precision")
		void shouldTellApartArraysOfDecimalRangesOfEqualBoundsRetainedAtAnotherPrecision() {
			final BigDecimalNumberRange[] onePlace = {
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"), 1)
			};
			final BigDecimalNumberRange[] twoPlaces = {
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"), 2)
			};

			assertTrue(EvitaDataTypes.rangeRepresentationDiffers(onePlace, twoPlaces));
			assertTrue(EvitaDataTypes.storedValueDiffers(onePlace, twoPlaces));
		}

		/**
		 * The walk over complex data reports two trees of a different shape as told apart, whether or not they hold a
		 * range leaf - none of the trees here does.
		 *
		 * @param shape     description of the difference
		 * @param existing  root of the complex data stored so far
		 * @param candidate root of the complex data about to be stored
		 */
		@ParameterizedTest(name = "{0}")
		@MethodSource("complexDataOfDifferentShape")
		@DisplayName("should tell apart complex data of a different shape")
		void shouldTellApartComplexDataOfDifferentShape(
			@Nonnull String shape,
			@Nonnull DataItem existing,
			@Nonnull DataItem candidate
		) {
			assertTrue(
				EvitaDataTypes.rangeRepresentationDiffers(
					new ComplexDataObject(existing), new ComplexDataObject(candidate)
				),
				shape
			);
		}

		/**
		 * Pairs of complex data roots that differ in shape only, none of them holding a range leaf.
		 *
		 * @return description of the difference, the root stored so far and the root about to be stored
		 */
		@Nonnull
		static Stream<Arguments> complexDataOfDifferentShape() {
			final DataItem one = new DataItemValue(1);
			return Stream.of(
				Arguments.of(
					"value versus array",
					new DataItemMap(Map.of("p", one)),
					new DataItemMap(Map.of("p", new DataItemArray(new DataItem[]{one})))
				),
				Arguments.of(
					"array versus map",
					new DataItemMap(Map.of("p", new DataItemArray(new DataItem[]{one}))),
					new DataItemMap(Map.of("p", new DataItemMap(Map.of("x", one))))
				),
				Arguments.of(
					"map versus value",
					new DataItemMap(Map.of("p", new DataItemMap(Map.of("x", one)))),
					new DataItemMap(Map.of("p", one))
				),
				Arguments.of(
					"map root versus array root",
					new DataItemMap(Map.of("p", one)),
					new DataItemArray(new DataItem[]{one})
				),
				Arguments.of(
					"arrays of other length",
					new DataItemMap(Map.of("p", new DataItemArray(new DataItem[]{one}))),
					new DataItemMap(Map.of("p", new DataItemArray(new DataItem[]{one, one})))
				),
				Arguments.of(
					"maps of other size",
					new DataItemMap(Map.of("a", one)),
					new DataItemMap(Map.of("a", one, "b", one))
				),
				Arguments.of(
					"maps of the same size with another property name",
					new DataItemMap(Map.of("a", one)),
					new DataItemMap(Map.of("b", one))
				),
				Arguments.of(
					"null leaf value on one side only",
					new DataItemMap(Map.of("a", new DataItemValue(null))),
					new DataItemMap(Map.of("a", one))
				),
				Arguments.of(
					"null array item on one side only",
					new DataItemMap(Map.of("p", new DataItemArray(new DataItem[]{null}))),
					new DataItemMap(Map.of("p", new DataItemArray(new DataItem[]{one})))
				)
			);
		}

		/**
		 * Builds a fresh complex object for every shape a range leaf can sit in, each holding the passed range as its
		 * only range leaf next to leaves of other types.
		 *
		 * @param range the range leaf
		 * @return complex objects in a stable order of shapes
		 */
		@Nonnull
		private static List<ComplexDataObject> complexDataShapesHolding(@Nonnull BigDecimalNumberRange range) {
			// a property of a map, next to a plain value and a null value
			final Map<String, DataItem> mapProperties = CollectionUtils.createLinkedHashMap(3);
			mapProperties.put("name", new DataItemValue("holder"));
			mapProperties.put("missing", new DataItemValue(null));
			mapProperties.put("range", new DataItemValue(range));
			// an item of arrays nested in a map, next to a null item
			final Map<String, DataItem> nestedProperties = CollectionUtils.createLinkedHashMap(1);
			nestedProperties.put(
				"ranges",
				new DataItemArray(
					new DataItem[]{
						new DataItemArray(new DataItem[]{new DataItemValue(range)}),
						null
					}
				)
			);
			// a property of a map inside an array root
			final DataItemArray arrayRoot = new DataItemArray(
				new DataItem[]{
					new DataItemValue(1),
					new DataItemMap(Map.of("range", new DataItemValue(range)))
				}
			);
			return List.of(
				new ComplexDataObject(new DataItemMap(mapProperties)),
				new ComplexDataObject(new DataItemMap(nestedProperties)),
				new ComplexDataObject(arrayRoot)
			);
		}
	}

}
