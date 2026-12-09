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

package io.evitadb.externalApi.rest.api.catalog.dataApi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.externalApi.api.catalog.dataApi.model.ResponseDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ExtraResultsDescriptor;
import io.evitadb.externalApi.rest.api.testSuite.OpenApiResponseAssertions;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.tester.RestOpenApiAssertions;
import io.evitadb.test.tester.RestTester;
import io.evitadb.test.tester.RestTester.Request;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.util.List;

import static io.evitadb.externalApi.rest.api.testSuite.TestDataGenerator.REST_THOUSAND_PRODUCTS;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.SERIALIZATION;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compares a live REST query telemetry tree with the catalog's served OpenAPI schema.
 */
@Tag(SERIALIZATION)
@DisplayName("REST query telemetry schema")
class CatalogRestQueryTelemetrySchemaFunctionalTest extends CatalogRestDataEndpointFunctionalTest {

	/**
	 * Exercises the schema of the telemetry steps, metrics, and nested formula plan nodes in one query.
	 */
	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS)
	@DisplayName("Should match the served schema when requesting telemetry with a formula plan")
	void shouldMatchServedSchemaWhenRequestingTelemetryWithFormulaPlan(@Nonnull RestTester tester) throws IOException {
		final JsonNode document = RestOpenApiAssertions.fetchDocument(tester, TEST_CATALOG);
		final String queryPath = "/PRODUCT/query";
		final String response = tester.test(TEST_CATALOG)
			.urlPathSuffix(queryPath)
			.httpMethod(Request.METHOD_POST)
			.requestBody("""
				{
					"filterBy": {
						"entityPrimaryKeyInSet": [1, 2, 3, 4, 5, 6],
						"entityPrimaryKeyGreaterThan": 2
					},
					"require": {
						"page": {"number": 1, "size": 5},
						"queryTelemetry": {"plan": true}
					}
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.extract().asString();

		final String extraResults = ResponseDescriptor.EXTRA_RESULTS.name();
		final String queryTelemetry = ExtraResultsDescriptor.QUERY_TELEMETRY.name();
		final String path = "$." + extraResults + "." + queryTelemetry;
		final JsonNode telemetry = new ObjectMapper().readTree(response).path(extraResults).path(queryTelemetry);
		assertTrue(telemetry.path("metrics").isObject(), path + ".metrics: expected a metrics object");
		assertTrue(telemetry.path("steps").has(0), path + ".steps: expected nested telemetry");
		assertTrue(telemetry.path("plan").path("children").has(0), path + ".plan.children: expected a nested plan");

		final JsonNode responseSchema = OpenApiResponseAssertions.responseSchema(document, queryPath, "post");
		final JsonNode extraResultsSchema = OpenApiResponseAssertions.propertySchema(
			document, responseSchema, extraResults, "$." + extraResults
		);
		final JsonNode schema = OpenApiResponseAssertions.propertySchema(
			document, extraResultsSchema, queryTelemetry, path
		);
		assertTelemetryFormats(document, schema, path);
		OpenApiResponseAssertions.assertMatches(document, schema, telemetry, path);
	}

	/** Pins the published integer widths on the telemetry schema reached from the query endpoint. */
	private static void assertTelemetryFormats(
		@Nonnull JsonNode document, @Nonnull JsonNode telemetry, @Nonnull String path
	) {
		for (final String property : List.of("start", "spentTime", "selfTime")) {
			OpenApiResponseAssertions.assertPropertyFormat(document, telemetry, property, path, "string", "int64");
		}
		final String metricsPath = path + ".metrics";
		final JsonNode metrics = OpenApiResponseAssertions.propertySchema(document, telemetry, "metrics", metricsPath);
		for (final String property : List.of(
			"estimatedCardinality", "actualCardinality", "estimatedCost", "actualCost",
			"recordsReturned", "ioFetchCount", "ioFetchedSizeBytes"
		)) {
			OpenApiResponseAssertions.assertPropertyFormat(document, metrics, property, metricsPath, "string", "int64");
		}
		final String planPath = path + ".plan";
		final JsonNode plan = OpenApiResponseAssertions.propertySchema(document, telemetry, "plan", planPath);
		for (final String property : List.of("hash", "estimatedCost", "actualCost")) {
			OpenApiResponseAssertions.assertPropertyFormat(document, plan, property, planPath, "string", "int64");
		}
		for (final String property : List.of("id", "refTo", "resultCount")) {
			OpenApiResponseAssertions.assertPropertyFormat(document, plan, property, planPath, "integer", "int32");
		}
	}
}
