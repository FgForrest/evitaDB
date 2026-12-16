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

package io.evitadb.externalApi.grpc.dataType;

import com.google.protobuf.Int32Value;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.ByteNumberRange;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.IntegerNumberRange;
import io.evitadb.dataType.LongNumberRange;
import io.evitadb.dataType.ShortNumberRange;
import io.evitadb.dataType.data.DataItem;
import io.evitadb.dataType.data.DataItemArray;
import io.evitadb.dataType.data.DataItemMap;
import io.evitadb.dataType.data.DataItemValue;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.generated.GrpcBigDecimalNumberRange;
import io.evitadb.externalApi.grpc.generated.GrpcDataItem;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaAssociatedDataDataType;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaAssociatedDataValue;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaDataType;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaValue;
import io.evitadb.externalApi.grpc.generated.GrpcStringArray;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Currency;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static io.evitadb.test.TestTags.DATA_TYPE;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/**
 * This test verifies functionalities of methods in {@link EvitaDataTypesConverter} class.
 *
 * @author Tomáš Pozler, 2022
 */
@DisplayName("gRPC data type conversion")
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
class EvitaDataTypesConverterTest {

	private final ComplexDataObject complexDataObjectValue = new ComplexDataObject(new DataItemMap(Map.of("value", new DataItemValue("test"))));

	/**
	 * Checks how the converter handles type numbers unknown to this version.
	 */
	@Nested
	@DisplayName("Unknown type numbers")
	class UnknownTypes {

		/** A type with no corresponding Java class is invalid input. */
		@Test
		@DisplayName("Rejects an unknown data type")
		void shouldRefuseUnknownDataType() {
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> EvitaDataTypesConverter.toEvitaDataType(GrpcEvitaDataType.UNRECOGNIZED)
			);
		}

		/** A value whose declared type is unknown is invalid input. */
		@Test
		@DisplayName("Rejects a value with an unknown data type")
		void shouldRefuseValueWhenDataTypeIsUnknown() {
			final GrpcEvitaValue value = GrpcEvitaValue.newBuilder().setTypeValue(99).build();
			assertThrows(EvitaInvalidUsageException.class, () -> EvitaDataTypesConverter.toEvitaValue(value));
		}
	}

	@Test
	void shouldConvertWithVersion() {
		//single value
		final String stringValue = "test";
		assertEquals(
			GrpcEvitaValue.newBuilder()
				.setType(GrpcEvitaDataType.STRING)
				.setVersion(Int32Value.of(1))
				.setStringValue(stringValue)
				.build(),
			EvitaDataTypesConverter.toGrpcEvitaValue(stringValue, 1)
		);

		//collections
		final String[] stringArrayValue = new String[]{"test1", "test2"};
		assertEquals(
			GrpcEvitaValue.newBuilder()
				.setType(GrpcEvitaDataType.STRING_ARRAY)
				.setVersion(Int32Value.of(1))
				.setStringValue(stringValue)
				.setStringArrayValue(GrpcStringArray.newBuilder().addAllValue(Arrays.asList(stringArrayValue)).build())
				.build(),
			EvitaDataTypesConverter.toGrpcEvitaValue(stringArrayValue, 1)
		);

		//complex data object
		assertThrows(EvitaInvalidUsageException.class, () -> EvitaDataTypesConverter.toGrpcEvitaValue(this.complexDataObjectValue, 1));
		Assertions.assertEquals(
			GrpcEvitaAssociatedDataValue.newBuilder()
				.setRoot(EvitaDataTypesConverter.toGrpcDataItem(this.complexDataObjectValue.root()))
				.setType(GrpcEvitaAssociatedDataDataType.GrpcEvitaDataType.COMPLEX_DATA_OBJECT)
				.setVersion(Int32Value.of(1))
				.build(),
			EvitaDataTypesConverter.toGrpcEvitaAssociatedDataValue(this.complexDataObjectValue, 1)
		);
	}

	/**
	 * Verifies the encoded null marker and the order of the decoded array children.
	 */
	@Test
	@DisplayName("preserves null array positions through structured gRPC conversion")
	void shouldRoundTripNullArrayElement() {
		final ComplexDataObject value = new ComplexDataObject(
			new DataItemArray(new DataItem[]{new DataItemValue("front"), null, new DataItemValue("back")})
		);
		final GrpcEvitaAssociatedDataValue grpcValue = EvitaDataTypesConverter.toGrpcEvitaAssociatedDataValue(value);

		assertEquals(3, grpcValue.getRoot().getArrayValue().getChildrenCount());
		assertEquals(GrpcDataItem.getDefaultInstance(), grpcValue.getRoot().getArrayValue().getChildren(1));
		assertEquals(value, EvitaDataTypesConverter.toEvitaValue(grpcValue));
	}

	@Test
	void shouldConvertSingleEvitaValue() {
		final String stringValue = "test";
		assertEquals(
			stringValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(stringValue))
		);
		final Character charValue = 't';
		assertEquals(
			charValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(charValue))
		);
		final Integer intValue = 1;
		assertEquals(
			intValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(intValue))
		);
		final Short shortValue = 2;
		assertEquals(
			shortValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(shortValue))
		);
		final Byte byteValue = 2;
		assertEquals(
			byteValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(byteValue))
		);
		final Long longValue = 100L;
		assertEquals(
			longValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(longValue))
		);
		final Boolean booleanValue = true;
		assertEquals(
			booleanValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(booleanValue))
		);
		final BigDecimal bigDecimalValue = BigDecimal.valueOf(1.1);
		assertEquals(
			bigDecimalValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(bigDecimalValue))
		);
		final OffsetDateTime offsetDateTimeValue = OffsetDateTime.now();
		assertEquals(
			offsetDateTimeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(offsetDateTimeValue))
		);
		final LocalDateTime localDateTimeValue = LocalDateTime.now();
		assertEquals(
			localDateTimeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(localDateTimeValue))
		);
		final LocalTime localTimeValue = LocalTime.now();
		assertEquals(
			localTimeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(localTimeValue))
		);
		final LocalDate localDateValue = LocalDate.now();
		assertEquals(
			localDateValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(localDateValue))
		);
		final DateTimeRange dateTimeRangeValue = DateTimeRange.since(OffsetDateTime.now());
		assertEquals(
			dateTimeRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(dateTimeRangeValue))
		);
		final BigDecimalNumberRange bigDecimalNumberRangeValue = BigDecimalNumberRange.from(BigDecimal.TEN);
		assertEquals(
			bigDecimalNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(bigDecimalNumberRangeValue))
		);
		final LongNumberRange longNumberRangeValue = LongNumberRange.from(10L);
		assertEquals(
			longNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(longNumberRangeValue))
		);
		final IntegerNumberRange integerNumberRangeValue = IntegerNumberRange.from(1);
		assertEquals(
			integerNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(integerNumberRangeValue))
		);
		final ShortNumberRange shortNumberRangeValue = ShortNumberRange.to((short) 1);
		assertEquals(
			shortNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(shortNumberRangeValue))
		);
		final ByteNumberRange byteNumberRangeValue = ByteNumberRange.to((byte) 1);
		assertEquals(
			byteNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(byteNumberRangeValue))
		);
		final Locale localeValue = Locale.ENGLISH;
		assertEquals(
			localeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(localeValue))
		);
		final Currency currencyValue = Currency.getInstance("EUR");
		assertEquals(
			currencyValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(currencyValue))
		);
		final UUID uuidValue = UUID.randomUUID();
		assertEquals(
			uuidValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(uuidValue))
		);

		assertEquals(
			this.complexDataObjectValue,
			EvitaDataTypesConverter.toEvitaValue(
				EvitaDataTypesConverter.toGrpcEvitaAssociatedDataValue(this.complexDataObjectValue)
			)
		);
	}

	@Test
	void shouldConvertArrayEvitaValue() {
		final String[] stringValue = new String[] { "test", "test2" };
		assertArrayEquals(
			stringValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(stringValue))
		);
		final Character[] charValue = new Character[] { 't', 'a' };
		assertArrayEquals(
			charValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(charValue))
		);
		assertArrayEquals(
			charValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(new char[] { 't', 'a' }))
		);
		final Integer[] intValue = new Integer[] { 1, 10 };
		assertArrayEquals(
			intValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(intValue))
		);
		assertArrayEquals(
			intValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(new int[] { 1, 10 }))
		);
		final Short[] shortValue = new Short[] { 2, 20 };
		assertArrayEquals(
			shortValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(shortValue))
		);
		assertArrayEquals(
			shortValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(new short[] { 2, 20 }))
		);
		final Byte[] byteValue = new Byte[] { 2, 20 };
		assertArrayEquals(
			byteValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(byteValue))
		);
		assertArrayEquals(
			byteValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(new byte[] { 2, 20 }))
		);
		final Long[] longValue = new Long[] { 100L, 200L };
		assertArrayEquals(
			longValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(longValue))
		);
		assertArrayEquals(
			longValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(new long[] { 100L, 200L }))
		);
		final Boolean[] booleanValue = new Boolean[] { true, false };
		assertArrayEquals(
			booleanValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(booleanValue))
		);
		assertArrayEquals(
			booleanValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(new boolean[] { true, false }))
		);
		final BigDecimal[] bigDecimalValue = new BigDecimal[] { BigDecimal.valueOf(1.1), BigDecimal.TEN };
		assertArrayEquals(
			bigDecimalValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(bigDecimalValue))
		);
		final OffsetDateTime[] offsetDateTimeValue = new OffsetDateTime[] { OffsetDateTime.now(), OffsetDateTime.now().plusDays(1) };
		assertArrayEquals(
			offsetDateTimeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(offsetDateTimeValue))
		);
		final LocalDateTime[] localDateTimeValue = new LocalDateTime[] { LocalDateTime.now(), LocalDateTime.now().plusDays(1) };
		assertArrayEquals(
			localDateTimeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(localDateTimeValue))
		);
		final LocalTime[] localTimeValue = new LocalTime[] { LocalTime.now().plusHours(2) };
		assertArrayEquals(
			localTimeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(localTimeValue))
		);
		final LocalDate[] localDateValue = new LocalDate[] { LocalDate.now().plusDays(1) };
		assertArrayEquals(
			localDateValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(localDateValue))
		);
		final DateTimeRange[] dateTimeRangeValue = new DateTimeRange[] { DateTimeRange.since(OffsetDateTime.now()), DateTimeRange.until(OffsetDateTime.now()) };
		assertArrayEquals(
			dateTimeRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(dateTimeRangeValue))
		);
		final BigDecimalNumberRange[] bigDecimalNumberRangeValue = new BigDecimalNumberRange[] { BigDecimalNumberRange.from(BigDecimal.TEN), BigDecimalNumberRange.to(BigDecimal.TEN) };
		assertArrayEquals(
			bigDecimalNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(bigDecimalNumberRangeValue))
		);
		final LongNumberRange[] longNumberRangeValue = new LongNumberRange[] { LongNumberRange.from(10L), LongNumberRange.to(10L) };
		assertArrayEquals(
			longNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(longNumberRangeValue))
		);
		final IntegerNumberRange[] integerNumberRangeValue = new IntegerNumberRange[] { IntegerNumberRange.from(1), IntegerNumberRange.to(1) };
		assertArrayEquals(
			integerNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(integerNumberRangeValue))
		);
		final ShortNumberRange[] shortNumberRangeValue = new ShortNumberRange[] { ShortNumberRange.from((short) 1), ShortNumberRange.to((short) 1) };
		assertArrayEquals(
			shortNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(shortNumberRangeValue))
		);
		final ByteNumberRange[] byteNumberRangeValue = new ByteNumberRange[] { ByteNumberRange.from((byte) 1), ByteNumberRange.to((byte) 1) };
		assertArrayEquals(
			byteNumberRangeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(byteNumberRangeValue))
		);
		final Locale[] localeValue = new Locale[] { Locale.ENGLISH, Locale.CANADA };
		assertArrayEquals(
			localeValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(localeValue))
		);
		final Currency[] currencyValue = new Currency[] { Currency.getInstance("EUR"), Currency.getInstance("USD") };
		assertArrayEquals(
			currencyValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(currencyValue))
		);
		final UUID[] uuidValue = new UUID[] { UUID.randomUUID(), UUID.randomUUID() };
		assertArrayEquals(
			uuidValue,
			EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(uuidValue))
		);
	}

	@Test
	void getSupportedDataType() {
		assertSame(BigDecimal.class, EvitaDataTypesConverter.toEvitaDataType(GrpcEvitaDataType.BIG_DECIMAL));
		assertSame(Short.class, EvitaDataTypesConverter.toEvitaDataType(GrpcEvitaDataType.SHORT));
		assertSame(DateTimeRange.class, EvitaDataTypesConverter.toEvitaDataType(GrpcEvitaDataType.DATE_TIME_RANGE));
		assertSame(ByteNumberRange.class, EvitaDataTypesConverter.toEvitaDataType(GrpcEvitaDataType.BYTE_NUMBER_RANGE));
		assertSame(Long[].class, EvitaDataTypesConverter.toEvitaDataType(GrpcEvitaDataType.LONG_ARRAY));
		assertSame(Boolean[].class, EvitaDataTypesConverter.toEvitaDataType(GrpcEvitaDataType.BOOLEAN_ARRAY));

		assertSame(
			ComplexDataObject.class,
			EvitaDataTypesConverter.toEvitaDataType(GrpcEvitaAssociatedDataDataType.GrpcEvitaDataType.COMPLEX_DATA_OBJECT)
		);
	}

	@Test
	@DisplayName("should carry a date-time range's sub-second bounds across the gRPC boundary")
	void shouldPreserveSubSecondDateTimeRangeBounds() {
		// the writer has always sent the sub-second component; the reader used to build each bound from the
		// timestamp's SECONDS alone and drop it. That was invisible while a range compared at whole-second
		// granularity - and became a real loss the moment ranges started comparing at the millisecond, because a
		// value written through gRPC then no longer equalled the same value written through the embedded API.
		// The probe is a fixed nano-bearing pair rather than `now()`, so it cannot pass by landing on a whole second
		final OffsetDateTime from = OffsetDateTime.parse("2026-05-20T12:19:26.123456789Z");
		final OffsetDateTime to = OffsetDateTime.parse("2026-05-25T18:45:01.987654321Z");

		final DateTimeRange closed = DateTimeRange.between(from, to);
		final DateTimeRange roundTripped = EvitaDataTypesConverter.toDateTimeRange(
			EvitaDataTypesConverter.toGrpcDateTimeRange(closed)
		);
		assertEquals(from, roundTripped.getPreciseFrom(), "the lower bound must survive to the nanosecond");
		assertEquals(to, roundTripped.getPreciseTo(), "the upper bound must survive to the nanosecond");
		assertEquals(closed.getFrom(), roundTripped.getFrom(), "and so must the comparison longs it derives");
		assertEquals(closed.getTo(), roundTripped.getTo());
		assertEquals(closed, roundTripped);

		// both one-sided shapes take the same path and must not lose the surviving bound either
		final DateTimeRange openFrom = DateTimeRange.until(to);
		final DateTimeRange openFromRoundTripped = EvitaDataTypesConverter.toDateTimeRange(
			EvitaDataTypesConverter.toGrpcDateTimeRange(openFrom)
		);
		assertNull(openFromRoundTripped.getPreciseFrom(), "an absent bound must stay absent");
		assertEquals(to, openFromRoundTripped.getPreciseTo());
		assertEquals(openFrom, openFromRoundTripped);

		final DateTimeRange openTo = DateTimeRange.since(from);
		final DateTimeRange openToRoundTripped = EvitaDataTypesConverter.toDateTimeRange(
			EvitaDataTypesConverter.toGrpcDateTimeRange(openTo)
		);
		assertNull(openToRoundTripped.getPreciseTo(), "an absent bound must stay absent");
		assertEquals(from, openToRoundTripped.getPreciseFrom());
		assertEquals(openTo, openToRoundTripped);
	}

	@Test
	@DisplayName("should carry a PRE-1970 date-time range's sub-second bounds across the gRPC boundary")
	void shouldPreservePreEpochDateTimeRangeBounds() {
		// a protobuf `Timestamp` normalizes a pre-epoch moment to a NEGATIVE `seconds` paired with a NON-NEGATIVE
		// `nanos`, so the two fields carry opposite signs and only their sum names the moment. Every other date-time
		// probe in this class is 2026, so that pairing is otherwise never decoded - and a rebuild that added the
		// nanoseconds to a truncated second, or dropped them, would land up to a second away while still producing a
		// perfectly well-formed range
		final OffsetDateTime from = OffsetDateTime.parse("1969-12-31T23:59:58.123456789Z");
		final OffsetDateTime to = OffsetDateTime.parse("1970-01-01T00:00:00.987654321Z");
		assertEquals(-2L, from.toEpochSecond(), "the lower bound must sit before the epoch");
		assertEquals(123456789, from.getNano(), "with a non-negative nanosecond field on top of it");

		final DateTimeRange straddlingTheEpoch = DateTimeRange.between(from, to);
		final DateTimeRange roundTripped = EvitaDataTypesConverter.toDateTimeRange(
			EvitaDataTypesConverter.toGrpcDateTimeRange(straddlingTheEpoch)
		);

		assertEquals(from, roundTripped.getPreciseFrom(), "the lower bound must survive to the nanosecond");
		assertEquals(to, roundTripped.getPreciseTo(), "the upper bound must survive to the nanosecond");
		// the comparison longs are what the index actually stores, and they must agree with the embedded-API
		// construction of the same two moments - which is what `straddlingTheEpoch` is
		assertEquals(-1_877L, straddlingTheEpoch.getFrom(), "a pre-epoch bound floors onto a negative millisecond");
		assertEquals(987L, straddlingTheEpoch.getTo());
		assertEquals(straddlingTheEpoch.getFrom(), roundTripped.getFrom());
		assertEquals(straddlingTheEpoch.getTo(), roundTripped.getTo());
		assertEquals(straddlingTheEpoch, roundTripped);

		// the one-sided shapes take the same decode and must not lose the surviving pre-epoch bound either
		final DateTimeRange openFrom = DateTimeRange.until(from);
		final DateTimeRange openFromRoundTripped = EvitaDataTypesConverter.toDateTimeRange(
			EvitaDataTypesConverter.toGrpcDateTimeRange(openFrom)
		);
		assertNull(openFromRoundTripped.getPreciseFrom(), "an absent bound must stay absent");
		assertEquals(from, openFromRoundTripped.getPreciseTo());
		assertEquals(openFrom, openFromRoundTripped);

		final DateTimeRange openTo = DateTimeRange.since(from);
		final DateTimeRange openToRoundTripped = EvitaDataTypesConverter.toDateTimeRange(
			EvitaDataTypesConverter.toGrpcDateTimeRange(openTo)
		);
		assertNull(openToRoundTripped.getPreciseTo(), "an absent bound must stay absent");
		assertEquals(from, openToRoundTripped.getPreciseFrom());
		assertEquals(openTo, openToRoundTripped);
	}

	/**
	 * A message without bounds decodes to `[0,0]`, so the unbounded range the Java writer sends without bounds does
	 * not survive the transfer.
	 */
	@Test
	@DisplayName("should decode a decimal range without bounds as the single point zero")
	void shouldDecodeDecimalRangeWithoutBoundsAsZeroPoint() {
		final GrpcBigDecimalNumberRange withoutBounds = GrpcBigDecimalNumberRange.getDefaultInstance();
		final BigDecimalNumberRange zeroPoint = BigDecimalNumberRange.between(BigDecimal.ZERO, BigDecimal.ZERO);
		assertEquals(zeroPoint, EvitaDataTypesConverter.toBigDecimalNumberRange(withoutBounds));

		final GrpcBigDecimalNumberRange written = EvitaDataTypesConverter.toGrpcBigDecimalNumberRange(
			BigDecimalNumberRange.INFINITE
		);
		assertFalse(written.hasFrom());
		assertFalse(written.hasTo());
		assertEquals(withoutBounds, written);
		final BigDecimalNumberRange readBack = EvitaDataTypesConverter.toBigDecimalNumberRange(written);
		assertEquals(BigDecimal.ZERO, readBack.getPreciseFrom());
		assertEquals(BigDecimal.ZERO, readBack.getPreciseTo());
		assertEquals(zeroPoint, readBack);
	}

	@Test
	void getGrpcDataType() {
		assertEquals(GrpcEvitaDataType.STRING, EvitaDataTypesConverter.toGrpcEvitaDataType(String.class));
		assertEquals(GrpcEvitaDataType.BYTE, EvitaDataTypesConverter.toGrpcEvitaDataType(Byte.class));
		assertEquals(GrpcEvitaDataType.LOCAL_DATE, EvitaDataTypesConverter.toGrpcEvitaDataType(LocalDate.class));
		assertEquals(GrpcEvitaDataType.INTEGER_ARRAY, EvitaDataTypesConverter.toGrpcEvitaDataType(Integer[].class));
		assertEquals(GrpcEvitaDataType.DATE_TIME_RANGE_ARRAY, EvitaDataTypesConverter.toGrpcEvitaDataType(DateTimeRange[].class));

		assertEquals(GrpcEvitaAssociatedDataDataType.GrpcEvitaDataType.STRING, EvitaDataTypesConverter.toGrpcEvitaAssociatedDataDataType(String.class));
		assertEquals(GrpcEvitaAssociatedDataDataType.GrpcEvitaDataType.COMPLEX_DATA_OBJECT, EvitaDataTypesConverter.toGrpcEvitaAssociatedDataDataType(ComplexDataObject.class));
	}
	/**
	 * A value fetched over gRPC and upserted again must not count as a change, so the conversion has to carry
	 * everything the stored value comparison reads - the zone offset and nanoseconds of a date-time range, the
	 * materialized bound of a long range, the retained scale of a decimal range given explicitly.
	 */
	@Test
	@DisplayName("should convert range values to gRPC and back as the very same stored value")
	void shouldConvertRangeValuesToGrpcAndBackAsSameStoredValue() {
		final Serializable[] values = {
			BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"), 1),
			BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20")),
			LongNumberRange.from(5L),
			LongNumberRange.between(Long.MIN_VALUE, Long.MAX_VALUE),
			DateTimeRange.between(
				OffsetDateTime.of(2024, 1, 1, 12, 0, 0, 123_456_789, ZoneOffset.ofHours(2)),
				OffsetDateTime.of(2024, 1, 2, 12, 0, 0, 0, ZoneOffset.ofHours(2))
			),
			new Integer[]{1, 2}
		};
		for (final Serializable value : values) {
			final Serializable stored = EvitaDataTypes.toSupportedStoredTypeOrItsArray(value);
			final Serializable readBack =
				EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(stored));

			assertFalse(
				EvitaDataTypes.storedValueDiffers(stored, readBack),
				() -> "Value read back differs: " + Arrays.deepToString(new Object[]{stored, readBack})
			);
		}
	}


	/**
	 * A `BigDecimalNumberRange` created without explicit retained decimal places encodes its comparison bounds at the
	 * scale its own bounds carry - `[1.0,2.0]` compares as `10..20`, not as `1..2`. The range read back from gRPC must
	 * compare exactly as the range that was sent: the same encoded bounds, the same effective precision, and so the
	 * same answer of `isWithin` for a value that only one of the two encodings would accept.
	 */
	@Nested
	@DisplayName("Decimal range precision across the gRPC boundary")
	@Tag(DATA_TYPE)
	class DecimalRangePrecisionTest {

		@Test
		@DisplayName("should keep the precision of a range whose bounds share one fractional scale")
		void shouldKeepPrecisionWhenBothBoundsShareFractionalScale() {
			final BigDecimalNumberRange sent = BigDecimalNumberRange.between(
				new BigDecimal("1.0"), new BigDecimal("2.0")
			);
			// `2.4` lies above `10..20`, yet rounds into `1..2`
			assertComparesAlike(sent, roundTrip(sent), new BigDecimal("2.4"), false);
		}

		@Test
		@DisplayName("should keep the precision of a range whose bounds differ in scale")
		void shouldKeepPrecisionWhenBoundsDifferInScale() {
			final BigDecimalNumberRange sent = BigDecimalNumberRange.between(
				new BigDecimal("1.5"), new BigDecimal("2.25")
			);
			// the larger scale wins - `150..225`, which `2.4` is above, while `2..2` would take it
			assertComparesAlike(sent, roundTrip(sent), new BigDecimal("2.4"), false);
		}

		@Test
		@DisplayName("should keep the precision of a range open above")
		void shouldKeepPrecisionWhenOnlyLowerBoundIsSet() {
			final BigDecimalNumberRange sent = BigDecimalNumberRange.from(new BigDecimal("1.2"));
			// `0.8` lies below `12..`, yet rounds onto the bound of `1..`
			assertComparesAlike(sent, roundTrip(sent), new BigDecimal("0.8"), false);
		}

		@Test
		@DisplayName("should keep the precision of a range open below")
		void shouldKeepPrecisionWhenOnlyUpperBoundIsSet() {
			final BigDecimalNumberRange sent = BigDecimalNumberRange.to(new BigDecimal("2.2"));
			// `2.4` lies above `..22`, yet rounds onto the bound of `..2`
			assertComparesAlike(sent, roundTrip(sent), new BigDecimal("2.4"), false);
		}

		@Test
		@DisplayName("should keep the precision of a range whose bounds carry a negative scale")
		void shouldKeepPrecisionWhenBoundsCarryNegativeScale() {
			// `stripTrailingZeros` turns `100` into `1E+2` - a scale of -2 that encodes the range in hundreds
			final BigDecimalNumberRange sent = BigDecimalNumberRange.between(
				new BigDecimal("100").stripTrailingZeros(), new BigDecimal("200").stripTrailingZeros()
			);
			// `249` rounds onto the upper bound in hundreds, but lies above `100..200`
			assertComparesAlike(sent, roundTrip(sent), new BigDecimal("249"), true);
		}

		@Test
		@DisplayName("should keep the precision of every range in an array")
		void shouldKeepPrecisionOfEveryRangeInArray() {
			final BigDecimalNumberRange[] sent = new BigDecimalNumberRange[]{
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0")),
				BigDecimalNumberRange.to(new BigDecimal("2.2"))
			};
			final BigDecimalNumberRange[] readBack = EvitaDataTypesConverter.toEvitaValue(
				EvitaDataTypesConverter.toGrpcEvitaValue(sent)
			);
			assertEquals(sent.length, readBack.length);
			for (int i = 0; i < sent.length; i++) {
				assertComparesAlike(sent[i], readBack[i], new BigDecimal("2.4"), false);
			}
		}

		@Test
		@DisplayName("should keep an explicit precision coarser than the scale of the bounds")
		void shouldKeepExplicitPrecisionCoarserThanScaleOfBounds() {
			final BigDecimalNumberRange sent = BigDecimalNumberRange.between(
				new BigDecimal("1.55"), new BigDecimal("2.00"), 1
			);
			final BigDecimalNumberRange readBack = roundTrip(sent);
			// `2.04` rounds to `2.0` at the explicit precision, but would lie above `155..200` at the bounds' scale
			assertComparesAlike(sent, readBack, new BigDecimal("2.04"), true);
			assertEquals(
				Integer.valueOf(1), readBack.getRetainedDecimalPlaces(), "an explicit precision must stay explicit"
			);
		}

		/**
		 * Sends the range through the gRPC value conversion and reads it back, as an attribute value travels.
		 *
		 * @param range the range to send
		 * @return the range read back on the other side
		 */
		@Nonnull
		private static BigDecimalNumberRange roundTrip(@Nonnull BigDecimalNumberRange range) {
			return EvitaDataTypesConverter.toEvitaValue(EvitaDataTypesConverter.toGrpcEvitaValue(range));
		}

		/**
		 * Asserts that the range read back compares exactly like the range sent: the same effective precision, the
		 * same encoded bounds, the same precise bounds and rendering, equality, and the same `isWithin` answer for a
		 * probe that the sent range and its rounded twin would answer differently.
		 *
		 * @param sent          the range that was sent
		 * @param readBack      the range read back
		 * @param probe         a value whose membership tells the sent encoding from the rounded one
		 * @param probeIsWithin whether the sent range contains the probe
		 */
		private static void assertComparesAlike(
			@Nonnull BigDecimalNumberRange sent,
			@Nonnull BigDecimalNumberRange readBack,
			@Nonnull BigDecimal probe,
			boolean probeIsWithin
		) {
			assertEquals(
				probeIsWithin, sent.isWithin(probe), "the probe must be answered by the sent range as expected"
			);
			assertAll(
				() -> assertEquals(
					sent.getEffectiveRetainedDecimalPlaces(), readBack.getEffectiveRetainedDecimalPlaces(),
					"effective retained decimal places of " + sent
				),
				() -> assertEquals(sent.getFrom(), readBack.getFrom(), "encoded lower bound of " + sent),
				() -> assertEquals(sent.getTo(), readBack.getTo(), "encoded upper bound of " + sent),
				() -> assertEquals(probeIsWithin, readBack.isWithin(probe), sent + " isWithin " + probe),
				() -> assertEquals(sent.getPreciseFrom(), readBack.getPreciseFrom(), "precise lower bound"),
				() -> assertEquals(sent.getPreciseTo(), readBack.getPreciseTo(), "precise upper bound"),
				() -> assertEquals(sent.toString(), readBack.toString(), "rendering"),
				() -> assertEquals(sent, readBack, "equality of " + sent)
			);
		}

	}
}
