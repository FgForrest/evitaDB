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

package io.evitadb.externalApi.rest.api.testSuite;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.REST;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises the response walk with small schemas and payloads. */
@Tag(REST)
@Tag(EXTERNAL_API)
@Tag(SCHEMA)
@DisplayName("REST OpenAPI response schema assertions")
class OpenApiResponseAssertionsTest {

	/** Uses the same JSON parser for every fixture. */
	private static final ObjectMapper MAPPER = new ObjectMapper();

	/** Serves one route whose JSON response refers to a component declaring an int32 identifier. */
	private static final String NAVIGATION_DOCUMENT = """
		{
			"paths":{"/items":{"get":{"responses":{"200":{"content":{"application/json":{
				"schema":{"$ref":"#/components/schemas/Item"}
			}}}}}}},
			"components":{"schemas":{"Item":{"type":"object","properties":{"id":{"type":"integer","format":"int32"}}}}}
		}
		""";

	/** Guards against a walker that reports valid responses, which the rejection cases alone cannot detect. */
	@Nested
	@DisplayName("Accepted payloads")
	class AcceptedPayloads {

		/** Supplies a description, a schema and a payload that satisfies it. */
		@Nonnull
		static Stream<Arguments> matchingPayloads() {
			final String object = """
				{"type":"object","required":["id"],"properties":{"id":{"type":"integer"},"name":{"type":"string"}}}
				""";
			return Stream.of(
				Arguments.of("required and optional properties", object, "{\"id\":1,\"name\":\"x\"}"),
				Arguments.of("absent optional property", object, "{\"id\":1}"),
				Arguments.of("null admitted by a type set", "{\"type\":[\"string\",\"null\"]}", "null"),
				Arguments.of("string admitted by a type set", "{\"type\":[\"string\",\"null\"]}", "\"text\""),
				Arguments.of("local reference", "{\"$ref\":\"#/components/schemas/Fixture\"}", "{\"any\":1}"),
				Arguments.of(
					"one matching anyOf branch", "{\"anyOf\":[{\"type\":\"string\"},{\"type\":\"integer\"}]}", "5"
				),
				Arguments.of(
					"one matching oneOf branch", "{\"oneOf\":[{\"type\":\"string\"},{\"type\":\"integer\"}]}", "5"
				),
				Arguments.of("lowest int64", "{\"type\":\"string\",\"format\":\"int64\"}", "\"-9223372036854775808\""),
				Arguments.of("highest int32", "{\"type\":\"integer\",\"format\":\"int32\"}", "2147483647"),
				Arguments.of(
					"array within its bounds",
					"{\"type\":\"array\",\"minItems\":1,\"maxItems\":2,\"items\":{\"type\":\"string\"}}", "[\"a\"]"
				),
				Arguments.of(
					"dictionary entries matching additionalProperties",
					"{\"type\":\"object\",\"additionalProperties\":{\"type\":\"string\"}}", "{\"a\":\"x\",\"b\":\"y\"}"
				)
			);
		}

		/** A payload satisfying every constraint produces no diagnostic. */
		@ParameterizedTest(name = "{0}")
		@MethodSource("matchingPayloads")
		@DisplayName("Accepts a payload matching the schema")
		void shouldAcceptMatchingPayload(
			@Nonnull String description, @Nonnull String schema, @Nonnull String payload
		) throws IOException {
			final List<String> mismatches = findMismatches(schema, payload);

			assertTrue(mismatches.isEmpty(), () -> description + ": expected no diagnostic, got " + mismatches);
		}
	}

	/** Checks the diagnostic of every assertion keyword the walker evaluates. */
	@Nested
	@DisplayName("Rejected payloads")
	class RejectedPayloads {

		/** Supplies a description, a schema, a payload violating it and the start of the expected diagnostic. */
		@Nonnull
		static Stream<Arguments> violatingPayloads() {
			final String declaredId = "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"integer\"}}}";
			return Stream.of(
				Arguments.of(
					"undeclared property", declaredId, "{\"id\":1,\"extra\":2}", "$.extra: property is not declared"
				),
				Arguments.of("explicit null", "{\"type\":\"string\"}", "null", "$: explicit null is forbidden"),
				Arguments.of(
					"wrong JSON kind", "{\"type\":\"string\"}", "5", "$: expected \"string\", got integral number"
				),
				Arguments.of("enum", "{\"enum\":[\"a\",\"b\"]}", "\"c\"", "$: \"c\" is not a member of [\"a\",\"b\"]"),
				Arguments.of("minimum", "{\"type\":\"integer\",\"minimum\":1}", "0", "$: 0 violates minimum 1"),
				Arguments.of("maximum", "{\"type\":\"number\",\"maximum\":10}", "11", "$: 11 violates maximum 10"),
				Arguments.of(
					"pattern", "{\"type\":\"string\",\"pattern\":\"^a\"}", "\"b\"",
					"$: value does not match pattern \"^a\""
				),
				Arguments.of(
					"additionalProperties false", "{\"type\":\"object\",\"additionalProperties\":false}",
					"{\"extra\":1}", "$.extra: property is not declared"
				),
				Arguments.of(
					"no matching anyOf branch", "{\"anyOf\":[{\"type\":\"string\"},{\"type\":\"boolean\"}]}", "5",
					"$: expected \"string\", got integral number"
				),
				Arguments.of(
					"false schema", "{\"type\":\"object\",\"properties\":{\"forbidden\":false}}", "{\"forbidden\":1}",
					"$.forbidden: value is forbidden by the schema"
				)
			);
		}

		/** A violation is reported at its JSON path with the keyword that failed. */
		@ParameterizedTest(name = "{0}")
		@MethodSource("violatingPayloads")
		@DisplayName("Reports the violated keyword at its path")
		void shouldReportViolatedKeywordAtItsPath(
			@Nonnull String description, @Nonnull String schema, @Nonnull String payload, @Nonnull String expected
		) throws IOException {
			assertRejected(schema, payload, expected);
		}
	}

	/** Checks the lookups the functional tests use to reach a declaration in the served document. */
	@Nested
	@DisplayName("Schema navigation")
	class Navigation {

		/** The response schema keeps its reference, so constraints next to it still apply. */
		@Test
		@DisplayName("Returns the JSON response schema of a route")
		void shouldReturnJsonResponseSchemaOfRoute() throws IOException {
			final JsonNode document = MAPPER.readTree(NAVIGATION_DOCUMENT);

			final JsonNode schema = OpenApiResponseAssertions.responseSchema(document, "/items", "get");

			assertEquals(MAPPER.readTree("{\"$ref\":\"#/components/schemas/Item\"}"), schema);
		}

		/** A route without a JSON 200 response has nothing to check against. */
		@Test
		@DisplayName("Fails for a route without a JSON response")
		void shouldFailForRouteWithoutJsonResponse() throws IOException {
			final JsonNode document = MAPPER.readTree(NAVIGATION_DOCUMENT);

			final AssertionError error = assertThrows(
				AssertionError.class, () -> OpenApiResponseAssertions.responseSchema(document, "/missing", "get")
			);

			assertTrue(error.getMessage().contains("get /missing: missing response schema"), error::getMessage);
		}

		/** Declarations of one property in several conjunctive schemas all apply to its value. */
		@Test
		@DisplayName("Combines the declarations of a property found through allOf")
		void shouldCombineDeclarationsFoundThroughAllOf() throws IOException {
			final JsonNode document = MAPPER.readTree(NAVIGATION_DOCUMENT);
			final JsonNode schema = MAPPER.readTree("""
				{"allOf":[{"properties":{"p":{"type":"string"}}},{"properties":{"p":{"format":"int64"}}}]}
				""");

			final JsonNode declaration = OpenApiResponseAssertions.propertySchema(document, schema, "p", "$.p");

			assertEquals(MAPPER.readTree("{\"allOf\":[{\"type\":\"string\"},{\"format\":\"int64\"}]}"), declaration);
		}

		/** A property the schema does not declare cannot be navigated to. */
		@Test
		@DisplayName("Fails for an undeclared property")
		void shouldFailForUndeclaredProperty() throws IOException {
			final JsonNode document = MAPPER.readTree(NAVIGATION_DOCUMENT);
			final JsonNode schema = OpenApiResponseAssertions.responseSchema(document, "/items", "get");

			final AssertionError error = assertThrows(
				AssertionError.class, () -> OpenApiResponseAssertions.propertySchema(document, schema, "name", "$.name")
			);

			assertTrue(error.getMessage().contains("$.name: missing property schema"), error::getMessage);
		}

		/** Only one branch of a union applies to a value, so no declaration holds for every response. */
		@Test
		@DisplayName("Refuses to navigate into a union")
		void shouldRefuseToNavigateIntoUnion() throws IOException {
			final JsonNode document = MAPPER.readTree(NAVIGATION_DOCUMENT);
			final JsonNode schema = MAPPER.readTree("""
				{"anyOf":[{"properties":{"p":{"type":"string"}}}]}
				""");

			final AssertionError error = assertThrows(
				AssertionError.class, () -> OpenApiResponseAssertions.propertySchema(document, schema, "p", "$.p")
			);

			assertTrue(error.getMessage().contains("$.p: cannot navigate an alternative"), error::getMessage);
		}

		/** The published type and format are read through the reference to the component. */
		@Test
		@DisplayName("Accepts the declared type and format of a referenced property")
		void shouldAcceptDeclaredFormatOfReferencedProperty() throws IOException {
			final JsonNode document = MAPPER.readTree(NAVIGATION_DOCUMENT);
			final JsonNode schema = OpenApiResponseAssertions.responseSchema(document, "/items", "get");

			assertDoesNotThrow(
				() -> OpenApiResponseAssertions.assertPropertyFormat(document, schema, "id", "$", "integer", "int32")
			);
		}

		/** A different integer width is a change of the published contract. */
		@Test
		@DisplayName("Rejects a different declared format")
		void shouldRejectDifferentDeclaredFormat() throws IOException {
			final JsonNode document = MAPPER.readTree(NAVIGATION_DOCUMENT);
			final JsonNode schema = OpenApiResponseAssertions.responseSchema(document, "/items", "get");

			final AssertionError error = assertThrows(
				AssertionError.class,
				() -> OpenApiResponseAssertions.assertPropertyFormat(document, schema, "id", "$", "integer", "int64")
			);

			assertTrue(error.getMessage().contains("$.id: declared format"), error::getMessage);
		}
	}

	/** Checks references, composition and object declarations. */
	@Nested
	@DisplayName("Object constraints and composition")
	class ObjectConstraints {

		/** A reference cannot discard an adjacent required key. */
		@Test
		@DisplayName("Checks required next to a reference")
		void shouldCheckRequiredBesideReference() throws IOException {
			assertRejected("""
				{"$ref":"#/components/schemas/Fixture","required":["id"]}
				""", "{}", "$.id: required property is absent");
		}

		/** A type-less union still enforces its sibling object constraints. */
		@Test
		@DisplayName("Checks required next to a type-less union")
		void shouldCheckRequiredBesideUnion() throws IOException {
			assertRejected("""
				{"anyOf":[{"type":"object"}],"required":["id"]}
				""", "{}", "$.id: required property is absent");
		}

		/** An inherited dictionary constraint applies to entries outside the inherited declarations. */
		@Test
		@DisplayName("Checks an inherited additionalProperties schema")
		void shouldCheckInheritedAdditionalProperties() throws IOException {
			assertRejected("""
				{"allOf":[{"type":"object","additionalProperties":{"type":"string"}}]}
				""", "{\"dynamic\":1}", "$.dynamic: expected \"string\", got integral number");
		}

		/** The schema is invalid even when the response omits the property. */
		@Test
		@DisplayName("Rejects a dangling reference on an omitted optional field")
		void shouldRejectDanglingOptionalReference() {
			assertMalformedSchema("""
				{"type":"object","properties":{"optional":{"$ref":"#/components/schemas/Missing"}}}
				""", "{}", "$.optional: unresolved OpenAPI reference: #/components/schemas/Missing");
		}

		/** A value matching multiple alternatives cannot satisfy oneOf. */
		@Test
		@DisplayName("Rejects overlapping oneOf branches")
		void shouldRejectOverlappingOneOf() throws IOException {
			assertRejected("""
				{"type":"string","oneOf":[{"type":"string"},{"enum":["both"]}]}
				""", "\"both\"", "$: value matches multiple oneOf branches");
		}

		/** Failing on unknown schema keywords keeps partial validation visible. */
		@Test
		@DisplayName("Rejects unsupported constraints explicitly")
		void shouldRejectUnsupportedConstraint() {
			assertMalformedSchema("""
				{"type":"string","not":{"enum":["forbidden"]}}
				""", "\"forbidden\"", "$: unsupported schema keyword not");
		}
	}

	/** Checks integer formats and array bounds. */
	@Nested
	@DisplayName("Scalar formats and array cardinality")
	class ScalarAndArrayConstraints {

		/** Java Long values need signed decimal syntax. */
		@Test
		@DisplayName("Rejects non-decimal int64 strings")
		void shouldRejectBadDigits() throws IOException {
			assertRejected("""
				{"type":"string","format":"int64"}
				""", "\"１２e3\"", "$: expected a signed decimal int64 string");
		}

		/** Java Long values must fit in a signed 64-bit integer. */
		@Test
		@DisplayName("Rejects int64 overflow")
		void shouldRejectInt64Overflow() throws IOException {
			assertRejected("""
				{"type":"string","format":"int64"}
				""", "\"9223372036854775808\"", "$: expected a signed decimal int64 string");
		}

		/** Java Integer values must fit in a signed 32-bit integer. */
		@Test
		@DisplayName("Rejects int32 overflow")
		void shouldRejectInt32Overflow() throws IOException {
			assertRejected("""
				{"type":"integer","format":"int32"}
				""", "2147483648", "$: expected a signed int32 number");
		}

		/** The format is meaningful only on the published scalar kind. */
		@Test
		@DisplayName("Rejects int32 attached to a string schema")
		void shouldRejectWrongFormat() {
			assertMalformedSchema("""
				{"type":"string","format":"int32"}
				""", "\"12\"", "$: int32 requires integer");
		}

		/** Checking each item is insufficient if the array is too small. */
		@Test
		@DisplayName("Rejects arrays below minItems")
		void shouldRejectTooFewItems() throws IOException {
			assertRejected("""
				{"type":"array","minItems":1,"items":{"type":"string"}}
				""", "[]", "$: 0 items is below minItems 1");
		}

		/** Checking each item is insufficient if the array is too large. */
		@Test
		@DisplayName("Rejects arrays above maxItems")
		void shouldRejectTooManyItems() throws IOException {
			assertRejected("""
				{"type":"array","maxItems":1,"items":{"type":"string"}}
				""", "[\"first\",\"second\"]", "$: 2 items is above maxItems 1");
		}
	}

	/** Requires a diagnostic that starts with the expected JSON path and reason, so an unrelated one cannot match. */
	private static void assertRejected(
		@Nonnull String schema, @Nonnull String payload, @Nonnull String expected
	) throws IOException {
		final List<String> mismatches = findMismatches(schema, payload);
		assertTrue(
			mismatches.stream().anyMatch(diagnostic -> diagnostic.startsWith(expected)),
			() -> "Expected a diagnostic starting with " + expected + ", got " + mismatches
		);
	}

	/** Requires the schema itself to fail before payload validation. */
	private static void assertMalformedSchema(
		@Nonnull String schema, @Nonnull String payload, @Nonnull String expected
	) {
		final AssertionError error = assertThrows(AssertionError.class, () -> findMismatches(schema, payload));
		assertTrue(error.getMessage().contains(expected), error::getMessage);
	}

	/** Parses a fixture and supplies a local target for reference tests. */
	@Nonnull
	private static List<String> findMismatches(@Nonnull String schema, @Nonnull String payload) throws IOException {
		final JsonNode document = MAPPER.readTree("""
			{"components":{"schemas":{"Fixture":{"type":"object"}}}}
			""");
		return OpenApiResponseAssertions.findMismatches(document, MAPPER.readTree(schema), MAPPER.readTree(payload));
	}

}
