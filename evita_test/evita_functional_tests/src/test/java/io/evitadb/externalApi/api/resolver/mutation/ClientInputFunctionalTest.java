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

import io.evitadb.core.Evita;
import io.evitadb.dataType.IntegerNumberRange;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.GraphQLTester;
import io.evitadb.test.tester.RestTester;
import io.evitadb.test.tester.RestTester.Request;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import java.util.Arrays;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.DATA_TYPE;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.REST;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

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

	/**
	 * Creates the only collection of the catalog, the tests insert its entities themselves.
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
					.withAttribute(ATTRIBUTE_STOCK, IntegerNumberRange.class, whichIs -> whichIs.nullable())
					.withAttribute(ATTRIBUTE_WEIGHT, Long.class, whichIs -> whichIs.filterable().nullable())
					.withAttribute("names", String[].class, whichIs -> whichIs.nullable())
					.updateVia(session);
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

	/**
	 * Bodies of REST requests, which no schema validates before they are converted.
	 */
	@Nested
	@DisplayName("REST body")
	@Tag(REST)
	class RestBody {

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
	}
}
