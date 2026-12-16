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

package io.evitadb.externalApi.rest.api.resolver.serializer;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.TextNode;
import io.evitadb.api.requestResponse.data.structure.Price;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.IntegerNumberRange;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.dataType.ShortNumberRange;
import io.evitadb.dataType.data.DataItemMap;
import io.evitadb.dataType.data.DataItemValue;
import io.evitadb.externalApi.api.catalog.dataApi.dto.RankingExplanationDto.AttributePositionDto;
import io.evitadb.externalApi.serialization.BigDecimalSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static io.evitadb.test.TestTags.REST;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.SERIALIZATION;

/**
 * Description
 *
 * @author Martin Veska (veska@fg.cz), FG Forrest a.s. (c) 2022
 */
@Tag(REST)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(SERIALIZATION)
@DisplayName("REST JSON value serialization")
class ObjectJsonSerializerTest {
	private final ObjectMapper mapper = new ObjectMapper();
	private final ObjectJsonSerializer tested = new ObjectJsonSerializer(this.mapper);

	@Test
	void shouldSerializeString() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject("Text"));
		assertEquals("\"Text\"", serialized);
	}

	@Test
	void shouldSerializeBoolean() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(Boolean.FALSE));
		assertEquals("false", serialized);
	}

	@Test
	void shouldSerializeByte() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(Integer.valueOf(8).byteValue()));
		assertEquals("8", serialized);
	}

	@Test
	void shouldSerializeBigDecimal() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(new BigDecimal("154.2640")));
		assertEquals("\"154.2640\"", serialized);
	}

	@Test
	void shouldSerializeLong() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(4587665216654L));
		assertEquals("\"4587665216654\"", serialized);
	}

	/** A referenced predecessor is returned as the integer accepted by the mutation input. */
	@Test
	@DisplayName("Serializes the head reference predecessor as its primary key marker")
	void shouldSerializePrimaryKeyMarkerWhenReferencedPredecessorIsHead() {
		assertEquals(IntNode.valueOf(-1), this.tested.serializeObject(ReferencedEntityPredecessor.HEAD));
	}

	/**
	 * Checks DTO scalar kinds, exact 64-bit precision, and omission of a null boxed value.
	 */
	@Test
	@DisplayName("Should apply REST scalar rules when serializing a DTO tree")
	void shouldApplyRestScalarRulesWhenSerializingDto() {
		final ObjectMapper mapper = new ObjectMapper().registerModule(new SimpleModule()
			.addSerializer(new BigDecimalSerializer()));
		final ScalarDto dto = new ScalarDto(9_007_199_254_740_993L, -9_007_199_254_740_995L, null,
			42, new BigDecimal("154.2640"));

		final JsonNode tree = new ObjectJsonSerializer(mapper).serializeDto(dto);
		assertAll(
			() -> assertEquals(TextNode.valueOf("9007199254740993"), tree.path("primitiveLong"), "primitive long"),
			() -> assertEquals(TextNode.valueOf("-9007199254740995"), tree.path("boxedLong"), "boxed Long"),
			() -> assertFalse(tree.has("absentLong"), "null Long"),
			() -> assertEquals(IntNode.valueOf(42), tree.path("integer"), "int"),
			() -> assertEquals(TextNode.valueOf("154.2640"), tree.path("decimal"), "BigDecimal"),
			() -> assertEquals(LongNode.valueOf(dto.primitiveLong()), mapper.valueToTree(dto).path("primitiveLong"),
				"shared mapper")
		);
	}

	/**
	 * Checks that 64-bit values below the top level - in a nested DTO, a list and a map - are written as text too.
	 */
	@Test
	@DisplayName("Should write 64-bit integers nested in a DTO tree as text")
	void shouldWriteNestedLongsAsTextWhenSerializingDto() {
		final ContainerDto dto = new ContainerDto(
			new ScalarDto(9_007_199_254_740_993L, 1L, null, 7, BigDecimal.ONE),
			List.of(9_007_199_254_740_993L),
			Map.of("key", -9_007_199_254_740_995L)
		);

		final JsonNode tree = this.tested.serializeDto(dto);

		assertAll(
			() -> assertEquals(TextNode.valueOf("9007199254740993"), tree.path("nested").path("primitiveLong"), "DTO"),
			() -> assertEquals(TextNode.valueOf("9007199254740993"), tree.path("longs").path(0), "list member"),
			() -> assertEquals(TextNode.valueOf("-9007199254740995"), tree.path("longsByKey").path("key"), "map value")
		);
	}

	/**
	 * Checks that a ranking comparison value uses the REST attribute encoding and that an absent value is omitted
	 * rather than written as null.
	 */
	@Test
	@Tag(FULLTEXT)
	@DisplayName("Should serialize a ranking attribute position with its comparison value")
	void shouldSerializeRankingAttributePosition() {
		final AttributePositionDto byCode = new AttributePositionDto("code", 2, 9_007_199_254_740_993L);
		final AttributePositionDto byDate = new AttributePositionDto("releaseDate", 1, LocalDate.of(9999, 12, 31));
		final AttributePositionDto withoutValue = new AttributePositionDto("code", 3, null);

		final JsonNode code = this.tested.serializeDto(byCode);
		final JsonNode date = this.tested.serializeDto(byDate);
		final JsonNode absent = this.tested.serializeDto(withoutValue);

		assertAll(
			() -> assertEquals(TextNode.valueOf("code"), code.path("name"), "name"),
			() -> assertEquals(IntNode.valueOf(2), code.path("position"), "position"),
			() -> assertEquals(TextNode.valueOf("9007199254740993"), code.path("value"), "Long value"),
			() -> assertEquals(TextNode.valueOf("9999-12-31"), date.path("value"), "LocalDate value"),
			() -> assertEquals(IntNode.valueOf(3), absent.path("position"), "position without a value"),
			() -> assertFalse(absent.has("value"), "absent value")
		);
	}

	/**
	 * DTO representative of the primitive, boxed, and optional values in a REST response.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private record ScalarDto(
		long primitiveLong,
		@Nonnull Long boxedLong,
		@Nullable Long absentLong,
		int integer,
		@Nonnull BigDecimal decimal
	) {}

	/**
	 * DTO holding 64-bit integers below its own components.
	 */
	private record ContainerDto(
		@Nonnull ScalarDto nested,
		@Nonnull List<Long> longs,
		@Nonnull Map<String, Long> longsByKey
	) {}

	@Test
	void shouldSerializeZonedDateTime() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(OffsetDateTime.of(2022, 10, 21, 10, 9, 1, 0, ZoneOffset.ofHours(2))));
		assertEquals("\"2022-10-21T10:09:01+02:00\"", serialized);
	}

	@Test
	void shouldSerializeLocalDateTime() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(LocalDateTime.of(2022, 10, 21, 10, 9, 1)));
		assertEquals("\"2022-10-21T10:09:01\"", serialized);
	}

	@Test
	void shouldSerializeLocalDate() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(LocalDate.of(2022, 10, 21)));
		assertEquals("\"2022-10-21\"", serialized);
	}

	@Test
	void shouldSerializeLocalTime() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(LocalTime.of(10,11, 21)));
		assertEquals("\"10:11:21\"", serialized);
	}

	@Test
	void shouldSerializeLocale() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(new Locale("cs", "CZ")));
		assertEquals("\"cs-CZ\"", serialized);
	}

	@Test
	void shouldSerializeCurrency() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(Currency.getInstance("CZK")));
		assertEquals("\"CZK\"", serialized);
	}

	@Test
	void shouldSerializeListOfIntegers() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(Arrays.asList(5, 2, 6)));
		assertEquals("[5,2,6]", serialized);
	}

	@Test
	void shouldSerializeRangeOfIntegersBetween() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(IntegerNumberRange.between(50, 100)));
		assertEquals("[50,100]", serialized);
	}

	@Test
	void shouldSerializeRangeOfBigDecimalsFrom() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(BigDecimalNumberRange.from(new BigDecimal("50.23"), 2)));
		assertEquals("[\"50.23\",null]", serialized);
	}

	@Test
	void shouldSerializeRangeOfShortsTo() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(ShortNumberRange.to((short) 22)));
		assertEquals("[null,22]", serialized);
	}

	@Test
	void shouldSerializeComplexDataObject() throws Exception {
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(new ComplexDataObject(new DataItemMap(Map.of("value", new DataItemValue("test"))))));
		assertEquals("{\"value\":\"test\"}", serialized);
	}

	@Test
	void shouldSerializePrice() throws Exception {
		final Price price = new Price(new PriceKey(1, "my", Currency.getInstance("CZK")), 2, new BigDecimal("10.5"),
			new BigDecimal("5.4"), new BigDecimal("15.9"), DateTimeRange.until(OffsetDateTime.of(2022, 10, 24, 14, 2, 10,5, ZoneOffset.ofHours(2))), true);
		final String serialized = this.mapper.writeValueAsString(this.tested.serializeObject(price));
		assertEquals("{\"priceId\":1,\"priceList\":\"my\",\"currency\":\"CZK\",\"innerRecordId\":2,\"indexed\":true,\"priceWithoutTax\":\"10.5\",\"priceWithTax\":\"15.9\",\"taxRate\":\"5.4\",\"validity\":[null,\"2022-10-24T14:02:10+02:00\"]}", serialized);
	}

}
