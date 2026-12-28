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

package io.evitadb.externalApi.api.resolver.mutation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.ByteNumberRange;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.IntegerNumberRange;
import io.evitadb.dataType.LongNumberRange;
import io.evitadb.dataType.Predecessor;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.dataType.Range;
import io.evitadb.dataType.ShortNumberRange;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.api.catalog.mutation.TestMutationResolvingExceptionFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.DATA_TYPE;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies conversion of ranges that arrive in a mutation without a declared type, as it is with an attribute value
 * in both GraphQL and REST. Such a value is a plain list of two bounds written in the format of its data type.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Mutation input")
@Tag(EXTERNAL_API)
@Tag(DATA_TYPE)
class InputTest {

	private static final String PROPERTY = "value";

	/**
	 * Every range type builds its closed and half-open form on its own, hence all three forms of each. The bounds have
	 * the format in which the values of the type are returned to the client.
	 *
	 * @return the received list and the range it stands for
	 */
	@Nonnull
	static Stream<Arguments> ranges() {
		final String since = "2026-02-28T10:00:00.5+02:00";
		final String until = "2026-03-01T10:00:00Z";
		final OffsetDateTime sinceTime = OffsetDateTime.parse(since);
		final OffsetDateTime untilTime = OffsetDateTime.parse(until);
		final BigDecimal cheap = new BigDecimal("1.10");
		final BigDecimal expensive = new BigDecimal("20.25");
		return Stream.of(
			Arguments.of(Arrays.asList(since, until), DateTimeRange.between(sinceTime, untilTime)),
			Arguments.of(Arrays.asList(since, null), DateTimeRange.since(sinceTime)),
			Arguments.of(Arrays.asList(null, until), DateTimeRange.until(untilTime)),
			Arguments.of(Arrays.asList("1.10", "20.25"), BigDecimalNumberRange.between(cheap, expensive)),
			Arguments.of(Arrays.asList("1.10", null), BigDecimalNumberRange.from(cheap)),
			Arguments.of(Arrays.asList(null, "20.25"), BigDecimalNumberRange.to(expensive)),
			Arguments.of(Arrays.asList("-5", "9007199254740993"), LongNumberRange.between(-5L, 9007199254740993L)),
			Arguments.of(Arrays.asList("-5", null), LongNumberRange.from(-5L)),
			Arguments.of(Arrays.asList(null, "5"), LongNumberRange.to(5L)),
			Arguments.of(Arrays.asList(-5, 5), IntegerNumberRange.between(-5, 5)),
			Arguments.of(Arrays.asList(-5, null), IntegerNumberRange.from(-5)),
			Arguments.of(Arrays.asList(null, 5), IntegerNumberRange.to(5)),
			Arguments.of(Arrays.asList(-5, 5), ShortNumberRange.between((short) -5, (short) 5)),
			Arguments.of(Arrays.asList(-5, null), ShortNumberRange.from((short) -5)),
			Arguments.of(Arrays.asList(null, 5), ShortNumberRange.to((short) 5)),
			Arguments.of(Arrays.asList(-5, 5), ByteNumberRange.between((byte) -5, (byte) 5)),
			Arguments.of(Arrays.asList(-5, null), ByteNumberRange.from((byte) -5)),
			Arguments.of(Arrays.asList(null, 5), ByteNumberRange.to((byte) 5))
		);
	}

	/**
	 * Values no range can be made of. A range without bounds is refused by every type on its own, the rest fails in
	 * the code they share.
	 *
	 * @return the received value and the requested type
	 */
	@Nonnull
	static Stream<Arguments> malformedRanges() {
		final List<Object> unbounded = Arrays.asList(null, null);
		return Stream.of(
			Arguments.of(unbounded, DateTimeRange.class),
			Arguments.of(unbounded, BigDecimalNumberRange.class),
			Arguments.of(unbounded, LongNumberRange.class),
			Arguments.of(unbounded, IntegerNumberRange.class),
			Arguments.of(unbounded, ShortNumberRange.class),
			Arguments.of(unbounded, ByteNumberRange.class),
			Arguments.of(5, IntegerNumberRange.class),
			Arguments.of(List.of(5), IntegerNumberRange.class),
			Arguments.of(List.of(5, 1), IntegerNumberRange.class),
			Arguments.of(List.of("yesterday", "today"), DateTimeRange.class),
			Arguments.of(List.of(1, 300), ByteNumberRange.class)
		);
	}

	/**
	 * Ranges received as a list of two bounds.
	 */
	@Nested
	@DisplayName("Range given as a list of its bounds")
	class Ranges {

		/**
		 * Checks both bounds of the created range, including the one that is open. Ranges are not compared as a whole,
		 * because the equality of ranges ignores the scale of their bounds.
		 *
		 * @param received list sent by the client
		 * @param expected range the list stands for
		 */
		@ParameterizedTest
		@MethodSource("io.evitadb.externalApi.api.resolver.mutation.InputTest#ranges")
		@DisplayName("becomes a range with the same bounds")
		void shouldCreateRangeWhenListOfBoundsReceived(@Nonnull List<Object> received, @Nonnull Range<?> expected) {
			final Range<?> range = convert(received, expected.getClass());

			assertEquals(expected.getClass(), range.getClass());
			assertEquals(expected.getPreciseFrom(), range.getPreciseFrom());
			assertEquals(expected.getPreciseTo(), range.getPreciseTo());
		}

		/**
		 * Checks that a malformed range is reported as a mistake of the client, not as an internal error.
		 *
		 * @param received value sent by the client
		 * @param type     requested range type
		 */
		@ParameterizedTest
		@MethodSource("io.evitadb.externalApi.api.resolver.mutation.InputTest#malformedRanges")
		@DisplayName("is refused as an invalid argument when no range can be made of it")
		void shouldRefuseRangeWhenMalformed(
			@Nonnull Object received, @Nonnull Class<? extends Range<?>> type
		) {
			assertThrows(EvitaInvalidUsageException.class, () -> convert(received, type));
		}

	}

	/**
	 * Decodes numeric values as received in GraphQL variables and REST bodies.
	 */
	@Nested
	@DisplayName("Untyped JSON numbers")
	class UntypedNumbers {
		private static final ObjectMapper MAPPER = new ObjectMapper();
		private static final String BEYOND_LONG = "18446744073709551621";
		private static final String OVERFLOWING_BOUNDS = "[18446744073709551621, 18446744073709551630]";
		private static final String FRACTIONAL_BOUNDS = "[5.7, 9.9]";

		/**
		 * Supplies JSON numbers whose low bits or whole part fit the target.
		 *
		 * @return JSON text and target type
		 */
		static Stream<Arguments> inexactNumbers() {
			return Stream.of(
				Arguments.of(BEYOND_LONG, Long.class),
				Arguments.of(BEYOND_LONG, Integer.class),
				Arguments.of(BEYOND_LONG, Short.class),
				Arguments.of(BEYOND_LONG, Byte.class),
				Arguments.of("1.5", Long.class),
				Arguments.of("1.5", Short.class),
				Arguments.of("1.5", Byte.class)
			);
		}

		/**
		 * Supplies overflow and fractional cases for arrays and ranges in addition to scalar boundaries.
		 *
		 * @return JSON text and target type
		 */
		static Stream<Arguments> inexactBoundsAndElements() {
			return Stream.of(
				Arguments.of("9223372036854775808", Long.class),
				Arguments.of(OVERFLOWING_BOUNDS, Long[].class),
				Arguments.of(OVERFLOWING_BOUNDS, Integer[].class),
				Arguments.of(OVERFLOWING_BOUNDS, LongNumberRange.class),
				Arguments.of(OVERFLOWING_BOUNDS, IntegerNumberRange.class),
				Arguments.of(OVERFLOWING_BOUNDS, ShortNumberRange.class),
				Arguments.of(OVERFLOWING_BOUNDS, ByteNumberRange.class),
				Arguments.of(FRACTIONAL_BOUNDS, Long[].class),
				Arguments.of(FRACTIONAL_BOUNDS, LongNumberRange.class),
				Arguments.of(FRACTIONAL_BOUNDS, ShortNumberRange.class),
				Arguments.of(FRACTIONAL_BOUNDS, ByteNumberRange.class)
			);
		}

		/**
		 * A scalar that does not fit is a client error.
		 *
		 * @param json value sent by the client
		 * @param type requested numeric type
		 */
		@ParameterizedTest
		@MethodSource("inexactNumbers")
		@DisplayName("Refuses a scalar when it does not fit")
		void shouldRefuseNumberWhenItDoesNotFit(@Nonnull String json, @Nonnull Class<? extends Serializable> type) {
			assertThrows(EvitaInvalidUsageException.class, () -> convert(MAPPER.readValue(json, Object.class), type));
		}

		/**
		 * Array elements and range bounds must fit the declared type exactly.
		 *
		 * @param json value sent by the client
		 * @param type requested scalar, array or range type
		 */
		@ParameterizedTest
		@MethodSource("inexactBoundsAndElements")
		@DisplayName("Refuses an overflowing or fractional value in a scalar, array or range")
		void shouldRefuseNumberWhenTargetTypeCannotHoldIt(
			@Nonnull String json, @Nonnull Class<? extends Serializable> type
		) {
			assertThrows(EvitaInvalidUsageException.class, () -> convert(MAPPER.readValue(json, Object.class), type));
		}

		/**
		 * JSON whole numbers can include a decimal point in both scalar and compound values.
		 */
		@Test
		@DisplayName("Accepts whole numbers written with a decimal point")
		void shouldAcceptWholeNumberWhenWrittenWithFraction() throws JsonProcessingException {
			assertEquals(5, convert(MAPPER.readValue("5.0", Object.class), Integer.class));
			assertArrayEquals(
				new Integer[]{5, 9},
				convert(MAPPER.readValue("[5.0, 9.0]", Object.class), Integer[].class)
			);
			assertEquals(
				IntegerNumberRange.to(5),
				convert(MAPPER.readValue("[null, 5.0]", Object.class), IntegerNumberRange.class)
			);
		}
	}

	/** Reads a mutation value directly, without a containing property. */
	@Nested
	@DisplayName("Whole mutation value")
	class MutationValues {

		/** A missing value is valid only for optional reads. */
		@Test
		@DisplayName("A null value gives an empty optional and fails a required read")
		void shouldReturnEmptyOnlyForOptionalReadsWhenValueIsNull() {
			final Input input = new Input(
				"testMutation", null, TestMutationResolvingExceptionFactory.INSTANCE, Map.of()
			);

			assertEquals(Optional.empty(), input.getOptionalValue());
			assertEquals(Optional.empty(), input.getOptionalValue(Predecessor.class));
			assertThrows(EvitaInvalidUsageException.class, () -> input.getRequiredValue());
			assertThrows(EvitaInvalidUsageException.class, () -> input.getRequiredValue(Predecessor.class));
		}

		/** Only a typed read converts a predecessor primary key. */
		@Test
		@DisplayName("Raw and converted values agree across optional and required reads")
		void shouldConvertOnlyTypedReadsWhenValueIsPresent() {
			final Input input = new Input(
				"testMutation", 42, TestMutationResolvingExceptionFactory.INSTANCE, Map.of()
			);

			assertEquals(Optional.of(42), input.getOptionalValue());
			assertEquals(Optional.of(new Predecessor(42)), input.getOptionalValue(Predecessor.class));
			assertEquals(42, input.<Integer>getRequiredValue());
			assertEquals(new Predecessor(42), input.getRequiredValue(Predecessor.class));
		}
	}

	/** Numeric and array values passed to a mutation without a declared input type. */
	@Nested
	@DisplayName("Untyped values")
	class UntypedValues {

		/**
		 * Verifies each predecessor type converts its primary key and the head marker.
		 *
		 * @param position the predecessor primary key or head marker
		 */
		@ParameterizedTest
		@ValueSource(ints = {-1, 1})
		@DisplayName("An integer is accepted as an entity or reference predecessor")
		void shouldConvertPredecessorWhenIntegerIsProvided(int position) {
			final Input input = new Input(
				"testMutation", Map.of(PROPERTY, position), TestMutationResolvingExceptionFactory.INSTANCE, Map.of()
			);
			assertEquals(new Predecessor(position), input.getRequiredProperty(PROPERTY, Predecessor.class));
			assertEquals(
				new ReferencedEntityPredecessor(position),
				input.getRequiredProperty(PROPERTY, ReferencedEntityPredecessor.class)
			);
		}

		/**
		 * Verifies that a primary key written with a decimal point is the same key, and that a fraction is refused.
		 */
		@Test
		@DisplayName("A whole number with a decimal point is accepted as a predecessor, a fraction is refused")
		void shouldConvertPredecessorWhenWholeDecimalNumberIsProvided() {
			final Input whole = new Input(
				"testMutation", Map.of(PROPERTY, 5.0), TestMutationResolvingExceptionFactory.INSTANCE, Map.of()
			);
			assertEquals(new Predecessor(5), whole.getRequiredProperty(PROPERTY, Predecessor.class));
			assertEquals(
				new ReferencedEntityPredecessor(5),
				whole.getRequiredProperty(PROPERTY, ReferencedEntityPredecessor.class)
			);

			final Input fraction = new Input(
				"testMutation", Map.of(PROPERTY, 5.5), TestMutationResolvingExceptionFactory.INSTANCE, Map.of()
			);
			assertThrows(
				EvitaInvalidUsageException.class, () -> fraction.getRequiredProperty(PROPERTY, Predecessor.class)
			);
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> fraction.getRequiredProperty(PROPERTY, ReferencedEntityPredecessor.class)
			);
		}

		/**
		 * Verifies that a predecessor primary key cannot wrap around when JSON supplies a large integer.
		 *
		 * @param type the predecessor schema type
		 */
		@ParameterizedTest
		@ValueSource(classes = {Predecessor.class, ReferencedEntityPredecessor.class})
		@DisplayName("An oversized integer cannot wrap around to a valid predecessor primary key")
		void shouldRejectPredecessorWhenIntegerWouldWrap(@Nonnull Class<? extends Serializable> type) {
			final BigInteger oversized = BigInteger.ONE.shiftLeft(64).add(BigInteger.ONE);
			final Input input = new Input(
				"testMutation", Map.of(PROPERTY, oversized), TestMutationResolvingExceptionFactory.INSTANCE, Map.of()
			);
			assertThrows(EvitaInvalidUsageException.class, () -> input.getRequiredProperty(PROPERTY, type));
		}

		/** A number larger than a long can be stored in a decimal attribute without losing precision. */
		@Test
		@DisplayName("An integer beyond the long range is stored as a decimal")
		void shouldConvertNumberToDecimalWhenBeyondLong() {
			final BigInteger received = BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(5));
			final Input input = new Input(
				"testMutation", Map.of(PROPERTY, received), TestMutationResolvingExceptionFactory.INSTANCE, Map.of()
			);
			assertEquals(new BigDecimal(received), input.getRequiredProperty(PROPERTY, BigDecimal.class));
		}

		/** An array element must have a value when the mutation converts it to the attribute's component type. */
		@Test
		@DisplayName("A typed array with a null element is rejected")
		void shouldRefuseListWhenElementIsNull() {
			final Input input = new Input(
				"testMutation", Map.of(PROPERTY, Arrays.asList("a", null)),
				TestMutationResolvingExceptionFactory.INSTANCE, Map.of()
			);
			final EvitaInvalidUsageException failure = assertThrows(
				EvitaInvalidUsageException.class, () -> input.getRequiredProperty(PROPERTY, String[].class)
			);
			assertEquals(
				"Property `" + PROPERTY + "` of mutation `testMutation` contains a null.", failure.getMessage()
			);
		}
	}

	/**
	 * Converts a property of a mutation.
	 *
	 * @param received value sent by the client
	 * @param type requested property type
	 * @param <T> property type
	 * @return the converted property
	 */
	@Nonnull
	private static <T extends Serializable> T convert(@Nonnull Object received, @Nonnull Class<T> type) {
		final Input input = new Input(
			"testMutation", Map.of(PROPERTY, received), TestMutationResolvingExceptionFactory.INSTANCE, Map.of()
		);
		return input.getRequiredProperty(PROPERTY, type);
	}
}
