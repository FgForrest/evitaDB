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

package io.evitadb.externalApi.graphql.api.dataType.coercing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLContext;
import graphql.execution.CoercedVariables;
import graphql.parser.Parser;
import graphql.schema.CoercingParseLiteralException;
import graphql.schema.DataFetcher;
import graphql.schema.FieldCoordinates;
import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLCodeRegistry;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLScalarType;
import graphql.schema.GraphQLSchema;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.ByteNumberRange;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.IntegerNumberRange;
import io.evitadb.dataType.LongNumberRange;
import io.evitadb.dataType.Range;
import io.evitadb.dataType.ShortNumberRange;
import io.evitadb.dataType.data.JsonToComplexDataObjectConverter;
import io.evitadb.externalApi.graphql.api.dataType.GraphQLScalars;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.Currency;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static graphql.schema.GraphQLFieldDefinition.newFieldDefinition;
import static io.evitadb.test.TestTags.DATA_TYPE;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRAPHQL;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the client's side of the custom GraphQL scalars: what a client reads can be sent back, as a variable and as
 * a literal written into the document, and arrives as the same Java value; what cannot be read is reported to the
 * client among the GraphQL errors instead of failing the whole request.
 *
 * The scalars are executed by graphql-java on a schema with a single scalar, because the library decides which
 * failures of a scalar it reports to the client and which it lets escape.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("GraphQL scalar input")
@Tag(GRAPHQL)
@Tag(EXTERNAL_API)
@Tag(DATA_TYPE)
class GraphQLScalarInputTest {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	/**
	 * Values with the part that is easiest to lose on the way: digits beyond the range of a double, milliseconds,
	 * the offset, the region of a language tag.
	 *
	 * @return scalar and the Java value it carries
	 */
	@Nonnull
	static Stream<Arguments> readableValues() {
		return Stream.of(
			row(GraphQLScalars.LONG, Long.MAX_VALUE),
			row(GraphQLScalars.BIG_DECIMAL, new BigDecimal("12345678901234567.890123456789")),
			row(GraphQLScalars.LOCAL_DATE, LocalDate.of(2026, 2, 28)),
			row(GraphQLScalars.LOCAL_TIME, LocalTime.of(23, 59, 58, 123_000_000)),
			row(GraphQLScalars.LOCAL_DATE_TIME, LocalDateTime.of(2026, 2, 28, 23, 59, 58, 123_000_000)),
			row(GraphQLScalars.OFFSET_DATE_TIME, OffsetDateTime.parse("2026-02-28T23:59:58.123+05:30")),
			row(GraphQLScalars.LOCALE, Locale.forLanguageTag("cs-CZ")),
			row(GraphQLScalars.CURRENCY, Currency.getInstance("CZK")),
			row(GraphQLScalars.UUID, UUID.fromString("16a3f1a4-6c1f-4e0e-9d52-0c2c0f7f6a11"))
		);
	}

	/**
	 * Every range type builds its closed and half-open form on its own, hence all three forms of each.
	 *
	 * @return scalar and the range it carries
	 */
	@Nonnull
	static Stream<Arguments> readableRanges() {
		final OffsetDateTime since = OffsetDateTime.parse("2026-02-28T10:00:00.5+02:00");
		final OffsetDateTime until = OffsetDateTime.parse("2026-03-01T10:00:00Z");
		final BigDecimal cheap = new BigDecimal("1.10");
		final BigDecimal expensive = new BigDecimal("12345678.25");
		return Stream.of(
			row(GraphQLScalars.DATE_TIME_RANGE, DateTimeRange.between(since, until)),
			row(GraphQLScalars.DATE_TIME_RANGE, DateTimeRange.since(since)),
			row(GraphQLScalars.DATE_TIME_RANGE, DateTimeRange.until(until)),
			row(GraphQLScalars.BIG_DECIMAL_NUMBER_RANGE, BigDecimalNumberRange.between(cheap, expensive)),
			row(GraphQLScalars.BIG_DECIMAL_NUMBER_RANGE, BigDecimalNumberRange.from(cheap)),
			row(GraphQLScalars.BIG_DECIMAL_NUMBER_RANGE, BigDecimalNumberRange.to(expensive)),
			row(GraphQLScalars.LONG_NUMBER_RANGE, LongNumberRange.between(-5L, Long.MAX_VALUE - 1)),
			row(GraphQLScalars.LONG_NUMBER_RANGE, LongNumberRange.from(-5L)),
			row(GraphQLScalars.LONG_NUMBER_RANGE, LongNumberRange.to(5L)),
			row(GraphQLScalars.INTEGER_NUMBER_RANGE, IntegerNumberRange.between(-5, Integer.MAX_VALUE)),
			row(GraphQLScalars.INTEGER_NUMBER_RANGE, IntegerNumberRange.from(-5)),
			row(GraphQLScalars.INTEGER_NUMBER_RANGE, IntegerNumberRange.to(5)),
			row(GraphQLScalars.SHORT_NUMBER_RANGE, ShortNumberRange.between((short) -5, Short.MAX_VALUE)),
			row(GraphQLScalars.SHORT_NUMBER_RANGE, ShortNumberRange.from((short) -5)),
			row(GraphQLScalars.SHORT_NUMBER_RANGE, ShortNumberRange.to((short) 5)),
			row(GraphQLScalars.BYTE_NUMBER_RANGE, ByteNumberRange.between((byte) -5, Byte.MAX_VALUE)),
			row(GraphQLScalars.BYTE_NUMBER_RANGE, ByteNumberRange.from((byte) -5)),
			row(GraphQLScalars.BYTE_NUMBER_RANGE, ByteNumberRange.to((byte) 5))
		);
	}

	/**
	 * Input of the right GraphQL kind whose content makes no sense for the scalar. The JSON form is a valid GraphQL
	 * literal as well.
	 *
	 * @return scalar and the JSON form of the malformed value
	 */
	@Nonnull
	static Stream<Arguments> malformedValues() {
		return Stream.of(
			row(GraphQLScalars.LONG, "\"12a\""),
			row(GraphQLScalars.LONG, "\"9223372036854775808\""),
			row(GraphQLScalars.BIG_DECIMAL, "\"1,5\""),
			row(GraphQLScalars.LOCAL_DATE, "\"2026-02-30\""),
			row(GraphQLScalars.LOCAL_TIME, "\"25:00:00\""),
			row(GraphQLScalars.LOCAL_DATE_TIME, "\"2026-02-28\""),
			row(GraphQLScalars.OFFSET_DATE_TIME, "\"2026-02-28T10:00:00\""),
			row(GraphQLScalars.LOCALE, "\"!!\""),
			row(GraphQLScalars.CURRENCY, "\"crowns\""),
			row(GraphQLScalars.UUID, "\"16a3f1a4\""),
			row(GraphQLScalars.EXPRESSION, "\"$pageNumber >\""),
			row(GraphQLScalars.DATE_TIME_RANGE, "[\"yesterday\", null]"),
			row(GraphQLScalars.BIG_DECIMAL_NUMBER_RANGE, "[\"1,5\", null]"),
			row(GraphQLScalars.BYTE_NUMBER_RANGE, "[1, 300]"),
			// the remaining rows fail in the code shared by all ranges
			row(GraphQLScalars.INTEGER_NUMBER_RANGE, "[5, 1]"),
			row(GraphQLScalars.INTEGER_NUMBER_RANGE, "[null, null]"),
			row(GraphQLScalars.INTEGER_NUMBER_RANGE, "[1]"),
			row(GraphQLScalars.INTEGER_NUMBER_RANGE, "[1, \"5\"]")
		);
	}

	/**
	 * Creates a row displayed under the name of its scalar.
	 *
	 * @param scalar scalar under test
	 * @param value  value of the row
	 * @return arguments of a parameterized test
	 */
	@Nonnull
	private static Arguments row(@Nonnull GraphQLScalarType scalar, @Nonnull Object value) {
		return Arguments.of(Named.of(scalar.getName(), scalar), value);
	}

	/**
	 * Values a client reads and sends back.
	 */
	@Nested
	@DisplayName("Sending back what was read")
	class RoundTrip {

		/**
		 * Checks that the value survives the way to the client and back.
		 *
		 * @param scalar scalar type of the value
		 * @param value  value stored in the database
		 * @throws JsonProcessingException when the value has no JSON form
		 */
		@ParameterizedTest
		@MethodSource("io.evitadb.externalApi.graphql.api.dataType.coercing.GraphQLScalarInputTest#readableValues")
		@DisplayName("accepts the read value as a variable and as a literal")
		void shouldAcceptReadValueWhenSentBack(
			@Nonnull GraphQLScalarType scalar, @Nonnull Object value
		) throws JsonProcessingException {
			final ScalarApi api = new ScalarApi(scalar, value);
			final String json = api.readAsJson();

			assertEquals(value, api.sendAsVariable(json));
			assertEquals(value, api.sendAsLiteral(json));
		}

		/**
		 * Checks both bounds of the received range, including the one that is open. Ranges are not compared as a whole,
		 * because the equality of ranges ignores the scale of their bounds.
		 *
		 * @param scalar scalar type of the range
		 * @param range  range stored in the database
		 * @throws JsonProcessingException when the range has no JSON form
		 */
		@ParameterizedTest
		@MethodSource("io.evitadb.externalApi.graphql.api.dataType.coercing.GraphQLScalarInputTest#readableRanges")
		@DisplayName("accepts the read range with both bounds or a single one")
		void shouldAcceptReadRangeWhenSentBack(
			@Nonnull GraphQLScalarType scalar, @Nonnull Range<?> range
		) throws JsonProcessingException {
			final ScalarApi api = new ScalarApi(scalar, range);
			final String json = api.readAsJson();

			assertSameRange(range, api.sendAsVariable(json));
			assertSameRange(range, api.sendAsLiteral(json));
		}

		/**
		 * Asserts that the received value is a range of the same type with the same bounds.
		 *
		 * @param expected range stored in the database
		 * @param received value that arrived from the client
		 */
		private static void assertSameRange(@Nonnull Range<?> expected, @Nullable Object received) {
			assertEquals(expected.getClass(), received == null ? null : received.getClass());
			final Range<?> receivedRange = (Range<?>) received;
			assertEquals(expected.getPreciseFrom(), receivedRange.getPreciseFrom());
			assertEquals(expected.getPreciseTo(), receivedRange.getPreciseTo());
		}
	}

	/**
	 * Schemaless JSON documents, e.g. complex associated data.
	 */
	@Nested
	@DisplayName("Schemaless documents")
	class Documents {

		/**
		 * Checks that a document written into the query is stored like the same document sent as a variable.
		 *
		 * @param literal the document as a GraphQL literal
		 * @param json    the same document as JSON
		 * @throws JsonProcessingException when the row holds an invalid JSON
		 */
		@ParameterizedTest
		@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"{name: \"a\", fragile: true, width: 1.5} | {\"name\": \"a\", \"fragile\": true, \"width\": 1.5}",
			"{note: null, size: {depth: null}}        | {\"note\": null, \"size\": {\"depth\": null}}",
			"{tags: [\"a\", null], empty: []}         | {\"tags\": [\"a\", null], \"empty\": []}",
			"{small: 5, max: 2147483647, min: -2147483648} | {\"small\": 5, \"max\": 2147483647, \"min\": -2147483648}",
			"{above: 2147483648, below: -2147483649} | {\"above\": 2147483648, \"below\": -2147483649}"
		})
		@DisplayName("store the same data whether written as a literal or sent as a variable")
		void shouldStoreSameDocumentWhenWrittenAsLiteral(
			@Nonnull String literal, @Nonnull String json
		) throws JsonProcessingException {
			final ScalarApi api = new ScalarApi(GraphQLScalars.ANY, "unused");

			assertEquals(toStoredDocument(api.sendAsVariable(json)), toStoredDocument(api.sendAsLiteral(literal)));
		}

		/**
		 * Checks that a literal document may take some of its properties from variables.
		 *
		 * @throws JsonProcessingException never, the document is converted in memory
		 */
		@Test
		@DisplayName("take the value of a variable used inside of a literal")
		void shouldResolveVariableWhenNestedInLiteral() throws JsonProcessingException {
			final ScalarApi api = new ScalarApi(GraphQLScalars.ANY, "unused");

			final Object received = api.send(
				"query($name: String, $missing: String) { echo(value: {name: $name, tags: [$name, $missing]}) }",
				Map.of("name", "a")
			);

			assertEquals(
				toStoredDocument(OBJECT_MAPPER.readValue("{\"name\": \"a\", \"tags\": [\"a\", null]}", Object.class)),
				toStoredDocument(received)
			);
		}

		/**
		 * Converts the received document to the form in which it is stored.
		 *
		 * @param document document received from the client
		 * @return the stored form
		 * @throws JsonProcessingException never, the document is converted in memory
		 */
		@Nonnull
		@SuppressWarnings("unchecked")
		private static ComplexDataObject toStoredDocument(@Nullable Object document) throws JsonProcessingException {
			return new JsonToComplexDataObjectConverter(OBJECT_MAPPER).fromMap((Map<String, Object>) document);
		}
	}

	/**
	 * Values that cannot be read.
	 */
	@Nested
	@DisplayName("Refusing malformed input")
	class Refusal {

		/** An integer embedded in an untyped document still has to fit in a long. */
		@Test
		@DisplayName("An untyped inline integer must fit in the long range")
		void shouldRefuseInlineIntegerWhenBeyondLong() {
			final ScalarApi api = new ScalarApi(GraphQLScalars.ANY, "unused");
			assertAll(
				() -> assertEquals(Map.of("width", Long.MAX_VALUE), api.sendAsLiteral("{width: 9223372036854775807}")),
				() -> assertEquals(Map.of("width", Long.MIN_VALUE), api.sendAsLiteral("{width: -9223372036854775808}")),
				() -> assertLiteralRejected(GraphQLScalars.ANY, "{width: 9223372036854775808}"),
				() -> assertLiteralRejected(GraphQLScalars.ANY, "{width: -9223372036854775809}")
			);
		}

		/** Predecessors are primary keys and their literals have to fit in an integer. */
		@Test
		@DisplayName("Predecessors outside the primary key range are refused")
		void shouldRefusePredecessorsWhenBeyondInteger() {
			assertAll(
				() -> assertLiteralRejected(GraphQLScalars.PREDECESSOR, "3000000000"),
				() -> assertLiteralRejected(GraphQLScalars.REFERENCED_ENTITY_PREDECESSOR, "3000000000")
			);
		}

		/**
		 * Exercises literal coercion with the wrong GraphQL value kind.
		 *
		 * @param scalar the scalar under test
		 * @param literal the literal of the wrong kind
		 */
		@ParameterizedTest(name = "{0}")
		@MethodSource("wrongKindLiterals")
		@DisplayName("A scalar reports a literal of the wrong kind as a validation error")
		void shouldReportLiteralWhenOfWrongKind(@Nonnull GraphQLScalarType scalar, @Nonnull String literal) {
			assertLiteralRejected(scalar, literal);
		}

		/**
		 * Supplies integers to scalars expecting strings and strings to predecessors expecting integers.
		 *
		 * @return scalars paired with literals of the wrong kind
		 */
		@Nonnull
		private static Stream<Arguments> wrongKindLiterals() {
			return Stream.of(
				row(GraphQLScalars.CURRENCY, "5"),
				row(GraphQLScalars.EXPRESSION, "5"),
				row(GraphQLScalars.LOCAL_DATE, "5"),
				row(GraphQLScalars.LOCAL_DATE_TIME, "5"),
				row(GraphQLScalars.LOCAL_TIME, "5"),
				row(GraphQLScalars.LOCALE, "5"),
				row(GraphQLScalars.UUID, "5"),
				row(GraphQLScalars.OFFSET_DATE_TIME, "5"),
				row(GraphQLScalars.LONG, "5"),
				row(GraphQLScalars.PREDECESSOR, "\"5\""),
				row(GraphQLScalars.REFERENCED_ENTITY_PREDECESSOR, "\"5\"")
			);
		}

		/**
		 * Confirms that GraphQL Java can report the coercion failure during document validation.
		 *
		 * @param scalar the argument's scalar
		 * @param literal the GraphQL literal
		 */
		private static void assertLiteralRejected(@Nonnull GraphQLScalarType scalar, @Nonnull String literal) {
			assertThrows(CoercingParseLiteralException.class, () -> scalar.getCoercing().parseLiteral(
				Parser.parseValue(literal), CoercedVariables.emptyVariables(),
				GraphQLContext.getDefault(), Locale.ENGLISH
			));
		}

		/**
		 * Checks that the client gets a GraphQL error for malformed content, however it was sent.
		 *
		 * @param scalar scalar type of the argument
		 * @param json   the malformed value
		 * @throws JsonProcessingException when the row holds an invalid JSON
		 */
		@ParameterizedTest
		@MethodSource("io.evitadb.externalApi.graphql.api.dataType.coercing.GraphQLScalarInputTest#malformedValues")
		@DisplayName("reports malformed content as a GraphQL error")
		void shouldReportErrorWhenContentIsMalformed(
			@Nonnull GraphQLScalarType scalar, @Nonnull String json
		) throws JsonProcessingException {
			final ScalarApi api = new ScalarApi(scalar, "unused");

			api.assertVariableRefused(json);
			api.assertLiteralRefused(json);
		}

		/**
		 * Checks scalars transferred as strings against a JSON number, the usual mistake with a `Long`.
		 *
		 * @param scalar scalar type of the argument
		 * @param stored value the API returns, not used by the argument
		 * @throws JsonProcessingException never, the value is a constant
		 */
		@ParameterizedTest
		@MethodSource("io.evitadb.externalApi.graphql.api.dataType.coercing.GraphQLScalarInputTest#readableValues")
		@DisplayName("reports a number sent instead of a string as a GraphQL error")
		void shouldReportErrorWhenVariableIsNumberInsteadOfString(
			@Nonnull GraphQLScalarType scalar, @Nonnull Object stored
		) throws JsonProcessingException {
			new ScalarApi(scalar, stored).assertVariableRefused("5");
		}
	}

	/**
	 * Minimal GraphQL API with one field returning a stored value of the scalar and one field accepting it.
	 */
	private static class ScalarApi {
		private static final String VARIABLE_QUERY = "query($value: %s) { echo(value: $value) }";

		private final AtomicReference<Object> received = new AtomicReference<>();
		private final String scalarName;
		private final GraphQL graphQL;

		/**
		 * Builds the API.
		 *
		 * @param scalar scalar under test
		 * @param stored value returned to the client
		 */
		ScalarApi(@Nonnull GraphQLScalarType scalar, @Nonnull Object stored) {
			this.scalarName = scalar.getName();
			final GraphQLObjectType query = GraphQLObjectType.newObject()
				.name("Query")
				.field(newFieldDefinition().name("stored").type(scalar))
				.field(
					newFieldDefinition()
						.name("echo")
						.type(GraphQLScalars.BOOLEAN)
						.argument(GraphQLArgument.newArgument().name("value").type(scalar))
				)
				.build();
			final DataFetcher<Object> storedFetcher = environment -> stored;
			final DataFetcher<Object> echoFetcher = environment -> {
				this.received.set(environment.getArgument("value"));
				return true;
			};
			final GraphQLCodeRegistry codeRegistry = GraphQLCodeRegistry.newCodeRegistry()
				.dataFetcher(FieldCoordinates.coordinates("Query", "stored"), storedFetcher)
				.dataFetcher(FieldCoordinates.coordinates("Query", "echo"), echoFetcher)
				.build();
			this.graphQL = GraphQL.newGraphQL(
				GraphQLSchema.newSchema().query(query).codeRegistry(codeRegistry).build()
			).build();
		}

		/**
		 * Reads the stored value the way a client does.
		 *
		 * @return JSON form of the value
		 * @throws JsonProcessingException when the value cannot be written as JSON
		 */
		@Nonnull
		String readAsJson() throws JsonProcessingException {
			final ExecutionResult result = execute("{ stored }", Collections.emptyMap());
			assertTrue(result.getErrors().isEmpty(), () -> "The value cannot be read: " + result.getErrors());
			final Map<String, Object> data = result.getData();
			return OBJECT_MAPPER.writeValueAsString(data.get("stored"));
		}

		/**
		 * Sends the value as a variable.
		 *
		 * @param json JSON form of the value
		 * @return the value received by the API
		 * @throws JsonProcessingException when the JSON is invalid
		 */
		@Nullable
		Object sendAsVariable(@Nonnull String json) throws JsonProcessingException {
			return send(String.format(VARIABLE_QUERY, this.scalarName), parseVariables(json));
		}

		/**
		 * Sends the value written directly into the document.
		 *
		 * @param literal GraphQL literal
		 * @return the value received by the API
		 */
		@Nullable
		Object sendAsLiteral(@Nonnull String literal) {
			return send("{ echo(value: " + literal + ") }", Collections.emptyMap());
		}

		/**
		 * Executes a document calling the `echo` field and expects it to succeed.
		 *
		 * @param document  GraphQL document
		 * @param variables raw variables
		 * @return the value received by the API
		 */
		@Nullable
		Object send(@Nonnull String document, @Nonnull Map<String, Object> variables) {
			this.received.set(null);
			final ExecutionResult result = execute(document, variables);
			assertTrue(result.getErrors().isEmpty(), () -> document + " was refused: " + result.getErrors());
			return this.received.get();
		}

		/**
		 * Asserts that the value sent as a variable is reported as an error and never reaches the API.
		 *
		 * @param json JSON form of the value
		 * @throws JsonProcessingException when the JSON is invalid
		 */
		void assertVariableRefused(@Nonnull String json) throws JsonProcessingException {
			assertRefused(String.format(VARIABLE_QUERY, this.scalarName), parseVariables(json));
		}

		/**
		 * Asserts that the value written into the document is reported as an error and never reaches the API.
		 *
		 * @param literal GraphQL literal
		 */
		void assertLiteralRefused(@Nonnull String literal) {
			assertRefused("{ echo(value: " + literal + ") }", Collections.emptyMap());
		}

		/**
		 * Executes the document and asserts that its argument was refused. An exception thrown by the execution is the
		 * failure this method guards against, so it is left to fail the test.
		 *
		 * @param document  GraphQL document
		 * @param variables raw variables
		 */
		private void assertRefused(@Nonnull String document, @Nonnull Map<String, Object> variables) {
			this.received.set(null);
			final ExecutionResult result = execute(document, variables);
			assertFalse(result.getErrors().isEmpty(), () -> document + " with " + variables + " was accepted.");
			assertNull(this.received.get());
		}

		/**
		 * Wraps the value into the raw variables of a request.
		 *
		 * @param json JSON form of the value
		 * @return raw variables
		 * @throws JsonProcessingException when the JSON is invalid
		 */
		@Nonnull
		private static Map<String, Object> parseVariables(@Nonnull String json) throws JsonProcessingException {
			return Map.of("value", OBJECT_MAPPER.readValue(json, Object.class));
		}

		/**
		 * Executes the document.
		 *
		 * @param document  GraphQL document
		 * @param variables raw variables
		 * @return the result sent to the client
		 */
		@Nonnull
		private ExecutionResult execute(@Nonnull String document, @Nonnull Map<String, Object> variables) {
			return this.graphQL.execute(
				ExecutionInput.newExecutionInput().query(document).variables(variables).build()
			);
		}
	}
}
