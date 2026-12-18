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

import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.core.Evita;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.IntegerNumberRange;
import io.evitadb.dataType.Predecessor;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.dataType.data.DataItemMap;
import io.evitadb.dataType.data.DataItemValue;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.GraphQLTester;
import io.evitadb.test.tester.RestTester;
import io.evitadb.test.tester.RestTester.Request;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static io.evitadb.api.query.QueryConstraints.associatedDataContent;
import static io.evitadb.api.query.QueryConstraints.attributeContent;
import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.DATA_TYPE;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.REST;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Verifies what the client of a running server gets for the values it sends: a documented value is stored as it was
 * written, a mistake is answered as a mistake of the client and never as an internal server error. An internal error
 * tells the client to retry or to report a bug of the database, so it would hide the typo in the request.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Client input")
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(DATA_TYPE)
class ClientInputFunctionalTest {

	private static final String CLIENT_INPUT = "clientInput";
	private static final String ENTITY_ITEM = "Item";
	private static final String ATTRIBUTE_STOCK = "stock";
	private static final String ATTRIBUTE_WEIGHT = "weight";

	private static final int GRAPHQL_ITEM = 51;
	private static final int REST_ITEM = 52;
	private static final long STORED_WEIGHT = 42L;
	private static final List<Number> INVALID_WEIGHTS = List.of(
		new BigInteger("18446744073709551621"), 1.5d, new BigDecimal("5.0000000000000001")
	);

	/**
	 * Creates the only collection of the catalog, including the entities used to check rejected writes.
	 *
	 * @param evita database of the data set
	 */
	@DataSet(
		value = CLIENT_INPUT,
		openWebApi = {GraphQLProvider.CODE, RestProvider.CODE},
		readOnly = false,
		destroyAfterClass = true
	)
	void setUp(@Nonnull Evita evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(ENTITY_ITEM)
					.verifySchemaButAllow(EvolutionMode.ADDING_ATTRIBUTES)
					.withAttribute(ATTRIBUTE_STOCK, IntegerNumberRange.class, whichIs -> whichIs.nullable())
					.withAttribute(ATTRIBUTE_WEIGHT, Long.class, whichIs -> whichIs.filterable().nullable())
					.withAttribute("names", String[].class, whichIs -> whichIs.nullable())
					.withAttribute("position", Predecessor.class, whichIs -> whichIs.nullable())
					.withAssociatedData("payload", ComplexDataObject.class, whichIs -> whichIs.nullable())
					.withReferenceTo("link", "Link", Cardinality.ZERO_OR_ONE, whichIs -> whichIs
						.withAttribute(
							"position", ReferencedEntityPredecessor.class, attribute -> attribute.nullable()
						))
					.updateVia(session);
				session.createNewEntity(ENTITY_ITEM, GRAPHQL_ITEM).setAttribute(ATTRIBUTE_WEIGHT, STORED_WEIGHT)
					.upsertVia(session);
				session.createNewEntity(ENTITY_ITEM, REST_ITEM).setAttribute(ATTRIBUTE_WEIGHT, STORED_WEIGHT)
					.upsertVia(session);
			}
		);
	}

	/**
	 * Values written directly into a GraphQL document.
	 */
	@Nested
	@DisplayName("GraphQL literal")
	@Tag(GRAPHQL)
	class GraphQLLiteral {

		/**
		 * Checks the documented form of a range without its upper bound.
		 *
		 * @param tester client of the running server
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("stores a range with an open end")
		void shouldStoreHalfOpenRangeWhenWrittenInline(@Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG)
				.document(
					"""
					mutation {
						upsertItem(primaryKey: 1, entityExistence: MAY_EXIST, mutations: [
							{upsertAttributeMutation: {name: "stock", value: [5, null]}}
						]) {
							attributes { stock }
						}
					}
					"""
				)
				.executeAndThen()
				.statusCode(200)
				.body("errors", nullValue())
				.body("data.upsertItem.attributes.stock", equalTo(Arrays.asList(5, null)));
		}

		/**
		 * Checks a `Long` written as a number, although it is transferred as a string.
		 *
		 * @param tester client of the running server
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("of a wrong kind is a mistake of the client")
		void shouldReportValidationErrorWhenLiteralHasWrongKind(@Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG)
				.document(
					"""
					query {
						queryItem(filterBy: {attributeWeightEquals: 5}) {
							recordPage { data { primaryKey } }
						}
					}
					"""
				)
				.executeAndThen()
				.statusCode(200)
				.body("data", nullValue())
				.body("errors[0].message", containsString("attributeWeightEquals"))
				.body("errors[0].locations[0].line", notNullValue());
		}

		/**
		 * An oversized inline integer is refused during validation.
		 *
		 * @param tester client of the running server
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("An overflowing integer in an untyped literal produces a validation error")
		void shouldReportValidationErrorWhenInlineIntegerOverflows(@Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG)
				.document("""
					mutation {
						upsertItem(primaryKey: 2, entityExistence: MAY_EXIST, mutations: [
							{upsertAttributeMutation: {name: "weight", value: 99999999999999999999}}
						]) { primaryKey }
					}
					""")
				.executeAndThen()
				.statusCode(200)
				.body("data", nullValue())
				.body("errors[0].message", containsString("99999999999999999999"))
				.body("errors[0].locations[0].line", notNullValue());
		}

		/**
		 * A null element in a typed attribute array is refused with a message naming the value.
		 *
		 * @param tester client of the running server
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("A null list element produces a client input error")
		void shouldReportClientErrorWhenAttributeListContainsNull(@Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG)
				.document("""
					mutation {
						upsertItem(primaryKey: 3, entityExistence: MAY_EXIST, mutations: [
							{upsertAttributeMutation: {name: "names", value: ["a", null]}}
						]) { primaryKey }
					}
					""")
				.executeAndThen()
				.statusCode(200)
				.body("data.upsertItem", nullValue())
				.body(
					"errors[0].message",
					containsString("Property `value` of mutation `UpsertAttributeMutation` contains a null.")
				);
		}
	}

	/** Verifies round trips for untyped values accepted by GraphQL mutations. */
	@Nested
	@DisplayName("GraphQL mutation input")
	@Tag(GRAPHQL)
	class GraphQLMutationInput {
		/**
		 * Writes a predecessor primary key or head marker, then fetches the stored values.
		 *
		 * @param position the predecessor primary key or head marker
		 * @param tester HTTP client
		 */
		@ParameterizedTest
		@ValueSource(ints = {-1, 1})
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("Stores and reads entity and reference predecessor attributes")
		void shouldReadPredecessorsWhenWrittenOverGraphQL(int position, @Nonnull GraphQLTester tester) {
			final int primaryKey = 10 + position;
			tester.test(TEST_CATALOG)
				.document("""
					mutation {
						upsertItem(primaryKey: %d, entityExistence: MAY_EXIST, mutations: [
							{upsertAttributeMutation: {name: "position", value: %d}}
							{insertReferenceMutation: {name: "link", primaryKey: 2}}
							{referenceAttributeMutation: {name: "link", primaryKey: 2, attributeMutation: {
								upsertAttributeMutation: {name: "position", value: %d}
							}}}
						]) { primaryKey }
					}
					""", primaryKey, position, position)
				.executeAndThen()
				.statusCode(200)
				.body("errors", nullValue());

			tester.test(TEST_CATALOG)
				.document("""
					{ getItem(primaryKey: %d) {
						attributes { position }
						link { attributes { position } }
					} }
					""", primaryKey)
				.executeAndThen()
				.statusCode(200)
				.body("errors", nullValue())
				.body("data.getItem.attributes.position", equalTo(position))
				.body("data.getItem.link.attributes.position", equalTo(position));
		}

		/**
		 * Verifies that the stored document uses matching representations on both sides of the integer boundary.
		 *
		 * @param tester HTTP client
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("Stores inline document integers with the same types as variables")
		void shouldStoreSameIntegersWhenDocumentIsInlineOrVariable(@Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG)
				.document("""
					mutation Write($payload: Any!) {
						inline: upsertItem(primaryKey: 31, entityExistence: MAY_EXIST, mutations: [
							{upsertAssociatedDataMutation: {
								name: "payload", value: {width: 5, max: 2147483647, min: -2147483648, large: 2147483648}
							}}
						]) { primaryKey }
						variable: upsertItem(primaryKey: 32, entityExistence: MAY_EXIST, mutations: [
							{upsertAssociatedDataMutation: {name: "payload", value: $payload}}
						]) { primaryKey }
					}
					""")
				.variable("payload", Map.of("width", 5, "max", Integer.MAX_VALUE, "min", Integer.MIN_VALUE,
					"large", 2147483648L))
				.executeAndThen()
				.statusCode(200)
				.body("errors", nullValue());

			tester.test(TEST_CATALOG)
				.document("""
					{
						inline: getItem(primaryKey: 31) { associatedData { payload } }
						variable: getItem(primaryKey: 32) { associatedData { payload } }
					}
					""")
				.executeAndThen()
				.statusCode(200)
				.body("errors", nullValue())
				.body("data.inline.associatedData.payload", equalTo(Map.of(
					"width", 5, "max", Integer.MAX_VALUE, "min", Integer.MIN_VALUE, "large", "2147483648"
				)))
				.body("data.variable.associatedData.payload", equalTo(Map.of(
					"width", 5, "max", Integer.MAX_VALUE, "min", Integer.MIN_VALUE, "large", "2147483648"
				)));
		}

		/**
		 * Verifies that requesting an output field outside the schema is rejected before the catalog can change.
		 *
		 * @param evita the engine
		 * @param tester HTTP client
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("An attribute missing from the GraphQL schema cannot be selected in the request that adds it")
		void shouldRejectSelectionWhenGraphQLAttributeIsNotDeclared(
			@Nonnull Evita evita, @Nonnull GraphQLTester tester
		) {
			tester.test(TEST_CATALOG)
				.document("""
					mutation {
						upsertItem(primaryKey: 13, entityExistence: MAY_EXIST, mutations: [
							{upsertAttributeMutation: {
								name: "newGraphqlTags", value: ["blue", "green"], valueType: StringArray
							}}
						]) { attributes { newGraphqlTags } }
					}
					""")
				.executeAndThen()
				.statusCode(200)
				.body("data", nullValue())
				.body("errors[0].message", containsString("newGraphqlTags"));

			final boolean attributeExists = evita.queryCatalog(
				TEST_CATALOG, session -> {
					return session.getEntitySchema(ENTITY_ITEM).orElseThrow()
						.getAttribute("newGraphqlTags").isPresent();
				}
			);
			assertFalse(attributeExists);
		}
	}

	/**
	 * Uncoerced values sent in GraphQL variables.
	 */
	@Nested
	@DisplayName("GraphQL variables")
	@Tag(GRAPHQL)
	class GraphQLVariables {
		/**
		 * Verifies both failure responses and reads the stored attribute after each attempt.
		 *
		 * @param tester the GraphQL client
		 * @param evita the database serving the mutation
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("Rejects an inexact Long variable and preserves the stored weight")
		void shouldRefuseWeightWhenGraphQLVariableDoesNotFit(@Nonnull GraphQLTester tester, @Nonnull Evita evita) {
			assertAll(INVALID_WEIGHTS.stream().map(weight -> () -> assertAll(
				() -> tester.test(TEST_CATALOG)
					.document(
						"""
						mutation($weight: Any!) {
							upsertItem(primaryKey: %d, entityExistence: MUST_EXIST, mutations: [
								{upsertAttributeMutation: {name: "weight", value: $weight}}
							]) { primaryKey }
						}
						""", GRAPHQL_ITEM
					)
					.variable("weight", weight)
					.executeAndThen()
					.statusCode(200)
					.body("errors[0].message", containsString(weight.toString()))
					.body("data.upsertItem", nullValue()),
				() -> assertStoredWeight(evita, GRAPHQL_ITEM)
			)));
		}
	}

	/**
	 * Bodies of REST requests, which no schema validates before they are converted.
	 */
	@Nested
	@DisplayName("REST body")
	@Tag(REST)
	class RestBody {

		/**
		 * Writes a predecessor primary key or head marker through REST and reads it back.
		 *
		 * @param position the predecessor primary key or head marker
		 * @param tester HTTP client
		 */
		@ParameterizedTest
		@ValueSource(ints = {-1, 1})
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("Stores and reads entity and reference predecessor attributes")
		void shouldReadPredecessorsWhenWrittenOverRest(int position, @Nonnull RestTester tester) {
			final int primaryKey = 20 + position;
			tester.test(TEST_CATALOG)
				.httpMethod(Request.METHOD_PUT)
				.urlPathSuffix("/Item/" + primaryKey)
				.requestBody("""
					{
						"entityExistence": "MAY_EXIST",
						"mutations": [
							{"upsertAttributeMutation": {"name": "position", "value": %d}},
							{"insertReferenceMutation": {"name": "link", "primaryKey": 2}},
							{"referenceAttributeMutation": {
								"name": "link", "primaryKey": 2, "attributeMutation": {
									"upsertAttributeMutation": {"name": "position", "value": %d}
								}
							}}
						]
					}
					""", position, position)
				.executeAndThen()
				.statusCode(200);

			tester.test(TEST_CATALOG)
				.httpMethod(Request.METHOD_POST)
				.urlPathSuffix("/Item/list")
				.requestBody("""
					{
						"filterBy": {"entityPrimaryKeyInSet": [%d]},
						"require": {"entityFetch": {
							"attributeContentAll": true,
							"referenceContentAllWithAttributes": {"attributeContentAll": true}
						}}
					}
					""", primaryKey)
				.executeAndThen()
				.statusCode(200)
				.body("[0].attributes.global.position", equalTo(position))
				.body("[0].link.attributes.global.position", equalTo(position));
		}

		/**
		 * Fetches and verifies a newly inferred array attribute in the response that creates it.
		 *
		 * @param evita the engine
		 * @param tester HTTP client
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("Returns a newly inferred REST attribute in the upsert response")
		void shouldReturnNewAttributeWhenUpsertFetchesEntity(@Nonnull Evita evita, @Nonnull RestTester tester) {
			final ValidatableResponse response = tester.test(TEST_CATALOG)
				.httpMethod(Request.METHOD_PUT)
				.urlPathSuffix("/Item/41")
				.requestBody("""
					{
						"entityExistence": "MAY_EXIST",
						"mutations": [{"upsertAttributeMutation": {
							"name": "tags", "value": ["blue", "green"], "valueType": "StringArray"
						}}],
						"require": {"entityFetch": {"attributeContentAll": true}}
					}
					""")
				.executeAndThen();

			final String[] stored = evita.queryCatalog(TEST_CATALOG, session -> {
				return session.getEntity(ENTITY_ITEM, 41, attributeContentAll()).orElseThrow()
					.getAttributeArray("tags");
			});
			assertArrayEquals(new String[]{"blue", "green"}, stored);
			response.statusCode(200).body("attributes.global.tags", equalTo(List.of("blue", "green")));
		}

		/**
		 * Checks that a malformed body is refused with a message naming the wrong part of it.
		 *
		 * @param path       path of the endpoint accepting the body
		 * @param identifier part of the body the message has to name
		 * @param body       malformed request body
		 * @param tester     client of the running server
		 */
		@ParameterizedTest
		@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			// the header of the request
			"/Item/1 | MAYBE | {\"entityExistence\": \"MAYBE\", \"mutations\": []}",
			// an enum value, alone and in a list
			"/Item/1 | LIFE | {\"entityExistence\": \"MAY_EXIST\", "
				+ "\"mutations\": [{\"setEntityScopeMutation\": {\"scope\": \"LIFE\"}}]}",
			"/Item/schema | ADDING_LOCALE | {\"mutations\": ["
				+ "{\"allowEvolutionModeInEntitySchemaMutation\": {\"evolutionModes\": [\"ADDING_LOCALE\"]}}]}",
			// a value in place of an object
			"/Item/1 | AttributeMutation | {\"entityExistence\": \"MAY_EXIST\", "
				+ "\"mutations\": [{\"removeAttributeMutation\": \"stock\"}]}"
		})
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("with a mistake is a bad request")
		void shouldReportBadRequestWhenBodyIsMalformed(
			@Nonnull String path, @Nonnull String identifier, @Nonnull String body, @Nonnull RestTester tester
		) {
			tester.test(TEST_CATALOG)
				.httpMethod(Request.METHOD_PUT)
				.urlPathSuffix(path)
				.requestBody(body)
				.executeAndThen()
				.statusCode(400)
				.body("message", containsString(identifier));
		}

		/**
		 * Stores every digit of a whole decimal beyond double's exact-integer range.
		 *
		 * @param tester HTTP client
		 * @param evita the database serving the mutation
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("Preserves a whole decimal beyond double precision")
		void shouldPreserveWholeDecimalWhenRestNumberExceedsDoublePrecision(
			@Nonnull RestTester tester,
			@Nonnull Evita evita
		) {
			final int primaryKey = 53;
			tester.test(TEST_CATALOG)
				.httpMethod(Request.METHOD_PUT)
				.urlPathSuffix("/Item/" + primaryKey)
				.requestBody(
					"""
					{"entityExistence": "MAY_EXIST", "mutations": [
						{"upsertAttributeMutation": {"name": "weight", "value": 9007199254740993.0}}
					]}
					"""
				)
				.executeAndThen()
				.statusCode(200);
			final Long weight = evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					return session.getEntity(ENTITY_ITEM, primaryKey, attributeContent(ATTRIBUTE_WEIGHT))
						.orElseThrow()
						.getAttribute(ATTRIBUTE_WEIGHT);
				}
			);
			assertEquals(9007199254740993L, weight);
		}

		/**
		 * Verifies that storing JSON associated data retains numeric values as numbers.
		 *
		 * @param tester HTTP client
		 * @param evita the database serving the mutation
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("Retains the decimal type of REST associated data")
		void shouldKeepDecimalTypeInRestAssociatedData(@Nonnull RestTester tester, @Nonnull Evita evita) {
			final int primaryKey = 54;
			tester.test(TEST_CATALOG)
				.httpMethod(Request.METHOD_PUT)
				.urlPathSuffix("/Item/" + primaryKey)
				.requestBody(
					"""
					{"entityExistence": "MAY_EXIST", "mutations": [
						{"upsertAssociatedDataMutation": {"name": "payload", "value": {"number": 12.5, "text": "12.5"}}}
					]}
					"""
				)
				.executeAndThen()
				.statusCode(200);
			final ComplexDataObject data = evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					return session.getEntity(ENTITY_ITEM, primaryKey, associatedDataContent("payload"))
						.orElseThrow()
						.getAssociatedData("payload");
				}
			);
			assertEquals(
				new ComplexDataObject(new DataItemMap(Map.of(
					"number", new DataItemValue(new BigDecimal("12.5")),
					"text", new DataItemValue("12.5")
				))),
				data
			);
		}

		/**
		 * Rejects a fractional predecessor even when a double would round it to an integer.
		 *
		 * @param tester HTTP client
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("Rejects a fractional predecessor close to a whole number")
		void shouldRefuseFractionalPredecessorWhenRestNumberRoundsToInteger(@Nonnull RestTester tester) {
			tester.test(TEST_CATALOG)
				.httpMethod(Request.METHOD_PUT)
				.urlPathSuffix("/Item/" + REST_ITEM)
				.requestBody(
					"""
					{"entityExistence": "MUST_EXIST", "mutations": [
						{"upsertAttributeMutation": {"name": "position", "value": 5.0000000000000001}}
					]}
					"""
				)
				.executeAndThen()
				.statusCode(400);
		}

		/**
		 * Verifies both bad requests and reads the stored attribute after each attempt.
		 *
		 * @param tester the REST client
		 * @param evita the database serving the mutation
		 */
		@Test
		@UseDataSet(CLIENT_INPUT)
		@DisplayName("Rejects an inexact Long in a REST body and preserves the stored weight")
		void shouldRefuseWeightWhenRestNumberDoesNotFit(@Nonnull RestTester tester, @Nonnull Evita evita) {
			assertAll(INVALID_WEIGHTS.stream().map(weight -> () -> assertAll(
				() -> tester.test(TEST_CATALOG)
					.httpMethod(Request.METHOD_PUT)
					.urlPathSuffix("/Item/" + REST_ITEM)
					.requestBody(
						"""
						{"entityExistence": "MUST_EXIST", "mutations": [
							{"upsertAttributeMutation": {"name": "weight", "value": %s}}
						]}
						""".formatted(weight)
					)
					.executeAndThen()
					.statusCode(400)
					.body("message", containsString(weight.toString())),
				() -> assertStoredWeight(evita, REST_ITEM)
			)));
		}
	}

	/**
	 * Reads the weight from the committed entity after an attempted mutation.
	 *
	 * @param evita the database serving the mutation
	 * @param primaryKey the entity that the client attempted to change
	 */
	private static void assertStoredWeight(@Nonnull Evita evita, int primaryKey) {
		final Long weight = evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.getEntity(ENTITY_ITEM, primaryKey, attributeContent(ATTRIBUTE_WEIGHT))
					.orElseThrow()
					.getAttribute(ATTRIBUTE_WEIGHT);
			}
		);
		assertEquals(STORED_WEIGHT, weight);
	}
}
