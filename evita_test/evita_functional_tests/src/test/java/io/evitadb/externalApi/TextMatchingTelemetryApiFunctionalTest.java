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


package io.evitadb.externalApi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.catalog.dataApi.dto.TextMatchingExplanationDto;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.rest.api.catalog.CatalogRestBuilder;
import io.evitadb.externalApi.rest.configuration.RestOptions;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.RestOpenApiAssertions;
import io.evitadb.test.tester.RestTester;
import io.swagger.v3.oas.models.OpenAPI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static io.evitadb.externalApi.TextMatchingTelemetryApiTestSupport.*;
import static io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.PublishedEnumNames.publishedEnumName;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the text-matching telemetry returned by the real catalog JSON API. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(REST)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Text-matching telemetry over REST")
class TextMatchingTelemetryApiFunctionalTest {
	/** Searchable catalog served by REST. */
	private static final String DATA_SET = "TextMatchingTelemetryApi";
	/** Catalog fixture whose collection names match the original telemetry type names. */
	private static final String COLLECTION_NAME_COLLISION_DATA_SET = "TextMatchingCollectionNames";
	/** Plain mapper used to compare the embedded DTO with the response JSON. */
	private static final ObjectMapper MAPPER = new ObjectMapper();

	/**
	 * Builds the shared searchable catalog and its OpenAPI model.
	 *
	 * @param evita engine serving the catalog
	 * @return the REST schema built for the catalog
	 */
	@DataSet(value = DATA_SET, openWebApi = RestProvider.CODE)
	@Nonnull
	DataCarrier setUp(@Nonnull Evita evita) {
		createTextMatchingTelemetryCatalog(evita);
		return new DataCarrier("openAPI", new CatalogRestBuilder(
			new RestOptions(true, "localhost:5555", null, null, null, "rest", null),
			HeaderOptions.builder().build(),
			evita,
			evita.getCatalogInstance(CATALOG).orElseThrow()
		).build().openApi());
	}

	/**
	 * Indexes a searchable attribute in both collections whose names match the original schema names.
	 *
	 * @param evita engine serving the catalog
	 */
	@DataSet(value = COLLECTION_NAME_COLLISION_DATA_SET, openWebApi = RestProvider.CODE)
	void setUpCollectionNameCollision(@Nonnull Evita evita) {
		evita.defineCatalog(CATALOG);
		evita.updateCatalog(CATALOG, session -> {
			for (final String collection : List.of("searchGroup", "termFate")) {
				session.defineEntitySchema(collection).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
					.withAttribute("name", String.class, attribute -> attribute.localized().searchable())
					.updateVia(session);
				session.upsertEntity(session.createNewEntity(collection, 1)
					.setAttribute("name", Locale.ENGLISH, "amber"));
			}
			session.goLiveAndClose();
		});
	}

	/**
	 * Requests the record from both collections through the catalog's registered REST routes.
	 *
	 * @param tester running REST endpoint
	 * @throws IOException if a response cannot be read as JSON
	 */
	@Test
	@UseDataSet(COLLECTION_NAME_COLLISION_DATA_SET)
	@DisplayName("Serves text matching for collections named searchGroup and termFate")
	void shouldServeTextMatchingWhenCollectionNamesMatchTypeNames(@Nonnull RestTester tester) throws IOException {
		for (final String collection : List.of("searchGroup", "termFate")) {
			final String response = tester.test(CATALOG)
				.urlPathSuffix("/" + collection + "/query")
				.httpMethod(RestTester.Request.METHOD_POST)
				.requestBody("""
					{
						"filterBy": {"entityLocaleEquals": "en", "textMatches": {"text": "amber"}},
						"require": {"queryTelemetry": {"textMatching": true}}
					}
					""")
				.executeAndExpectOkAndThen()
				.extract().asString();
			final JsonNode result = MAPPER.readTree(response);
			final JsonNode search = result.at("/extraResults/queryTelemetry/textMatching/searches/0");
			assertEquals("amber", search.path("text").textValue(), collection);
			assertEquals("PREPARED", search.path("outcome").textValue(), collection);
		}
	}

	/**
	 * Pins the root-only record and representative details from the live search preparation.
	 *
	 * @param tester running REST endpoint
	 * @throws IOException if the REST response cannot be read as JSON
	 */
	@Test
	@UseDataSet(DATA_SET)
	@DisplayName("Returns the search text on the root step only")
	void shouldReturnTextMatchingRecordOverRest(@Nonnull RestTester tester) throws IOException {
		final String response = tester.test(CATALOG)
			.urlPathSuffix("/article/query")
			.httpMethod(RestTester.Request.METHOD_POST)
			.requestBody("""
				{
					"filterBy": {"entityLocaleEquals": "en", "textMatches": {"text": "jackets cosst wome"}},
					"require": {"queryTelemetry": {"textMatching": true}}
				}
				""")
			.executeAndExpectOkAndThen()
			.extract().asString();
		final JsonNode telemetry = MAPPER.readTree(response).at("/extraResults/queryTelemetry");
		final JsonNode search = telemetry.at("/textMatching/searches/0");
		assertEquals("jackets cosst wome", search.path("text").textValue());
		assertFalse(search.has("emptyReason"));
		final JsonNode child = telemetry.at("/steps/0");
		assertTrue(child.isObject());
		assertFalse(child.has("textMatching"));

		final JsonNode preparation = search.path("preparation");
		assertTrue(preparation.path("groups").valueStream()
			.anyMatch(group -> "categories".equals(group.path("through").textValue())), "Composed categories group");
		assertTrue(preparation.path("words").valueStream()
			.filter(word -> "cosst".equals(word.path("text").textValue()))
			.flatMap(word -> word.path("groups").valueStream())
			.flatMap(group -> group.path("expansions").valueStream())
			.anyMatch(row -> "FUZZY".equals(row.path("kind").textValue())
				&& "cost".equals(row.path("term").textValue())
				&& row.path("distance").equals(MAPPER.getNodeFactory().numberNode(1))),
			"Fuzzy expansion of cosst to cost at distance one");
	}

	/**
	 * Compares each public request shape with the record produced by the equivalent embedded query. The exact-only
	 * case also checks that its listing limit left only exact rows and counted the rest as omitted.
	 *
	 * @param label readable name of the REST case
	 * @param query Java equivalent of the request
	 * @param requestBody literal REST request body
	 * @param evita embedded query oracle
	 * @param tester running REST endpoint
	 * @throws IOException if the REST response cannot be read as JSON
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textMatchingRequests")
	@UseDataSet(DATA_SET)
	@DisplayName("Returns the embedded record for every REST request form")
	void shouldMatchEmbeddedTextMatchingRecord(
		@Nonnull String label,
		@Nonnull Query query,
		@Nonnull String requestBody,
		@Nonnull Evita evita,
		@Nonnull RestTester tester
	) throws IOException {
		final QueryTelemetry telemetry = evita.queryCatalog(CATALOG, session -> {
			return session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
		});
		assertNotNull(telemetry, label);
		final TextMatchingExplanation record = telemetry.getTextMatching();
		final String response = tester.test(CATALOG)
			.urlPathSuffix("/article/query")
			.httpMethod(RestTester.Request.METHOD_POST)
			.requestBody(requestBody)
			.executeAndExpectOkAndThen()
			.extract().asString();
		final JsonNode responseTelemetry = MAPPER.readTree(response).at("/extraResults/queryTelemetry");
		assertTrue(responseTelemetry.isObject(), label);
		if (query.equals(NOT_ASKED)) {
			assertNull(record, label);
			assertFalse(responseTelemetry.has("textMatching"), label);
			return;
		}

		assertNotNull(record, label);
		final JsonNode actual = responseTelemetry.path("textMatching");
		assertSameRecordJson(MAPPER.valueToTree(TextMatchingExplanationDto.from(record)), actual);
		if (query.equals(NO_TEXT)) {
			final JsonNode emptyRecord = MAPPER.createObjectNode().set("searches", MAPPER.createArrayNode());
			assertEquals(emptyRecord, actual, label);
		}
		if (query.equals(EXACT_ONLY)) {
			// the comparison above would still pass if both sides ignored the limit, so check that it took effect
			final List<JsonNode> groups = actual.path("searches").valueStream()
				.flatMap(search -> search.at("/preparation/words").valueStream())
				.flatMap(word -> word.path("groups").valueStream())
				.toList();
			final List<JsonNode> rows = groups.stream().flatMap(group -> group.path("expansions").valueStream())
				.toList();
			assertFalse(rows.isEmpty(), actual::toString);
			assertTrue(rows.stream().allMatch(row -> "EXACT".equals(row.path("kind").textValue())), rows::toString);
			assertTrue(groups.stream().anyMatch(group -> group.path("omitted").size() > 0), groups::toString);
		}
	}

	/**
	 * Pairs each literal REST request with the shared Java query for that case.
	 *
	 * @return request bodies covering default, limited, suppressed, absent and empty text searches
	 */
	@Nonnull
	private static Stream<Arguments> textMatchingRequests() {
		return Stream.of(
			Arguments.of("true", RICH, """
				{
					"filterBy": {"entityLocaleEquals": "en", "textMatches": {"text": "jackets cosst wome"}},
					"require": {"queryTelemetry": {"textMatching": true}}
				}
				"""),
			Arguments.of("empty options", RICH, """
				{
					"filterBy": {"entityLocaleEquals": "en", "textMatches": {"text": "jackets cosst wome"}},
					"require": {"queryTelemetry": {"textMatching": {}}}
				}
				"""),
			Arguments.of("exact terms only", EXACT_ONLY, """
				{
					"filterBy": {"entityLocaleEquals": "en", "textMatches": {"text": "jackets cosst wome"}},
					"require": {"queryTelemetry": {"textMatching": {"expandedTerms": 0}}}
				}
				"""),
			Arguments.of("false", NOT_ASKED, """
				{
					"filterBy": {"entityLocaleEquals": "en", "textMatches": {"text": "jackets cosst wome"}},
					"require": {"queryTelemetry": {"textMatching": false}}
				}
				"""),
			Arguments.of("bare telemetry", NOT_ASKED, """
				{
					"filterBy": {"entityLocaleEquals": "en", "textMatches": {"text": "jackets cosst wome"}},
					"require": {"queryTelemetry": true}
				}
				"""),
			Arguments.of("no text search", NO_TEXT, """
				{
					"filterBy": {"entityLocaleEquals": "en"},
					"require": {"queryTelemetry": {"textMatching": true}}
				}
				"""),
			Arguments.of("no matching locale", EMPTY, """
				{
					"filterBy": {"entityLocaleEquals": "de", "textMatches": {"text": "amber "}},
					"require": {"queryTelemetry": {"textMatching": true}}
				}
				""")
		);
	}

	/**
	 * Checks object shapes and enum vocabularies in the document served over HTTP.
	 *
	 * @param tester running REST endpoint
	 * @param openAPI schema built directly for the catalog
	 * @throws IOException if the served OpenAPI document cannot be read
	 */
	@Test
	@UseDataSet(DATA_SET)
	@DisplayName("Publishes the response objects and enums in OpenAPI")
	void shouldPublishTextMatchingResponseSchema(@Nonnull RestTester tester, @Nonnull OpenAPI openAPI)
		throws IOException {
		final JsonNode document = RestOpenApiAssertions.fetchDocument(tester, CATALOG);
		final JsonNode schemas = document.at("/components/schemas");
		assertEquals(openAPI.getComponents().getSchemas().keySet(), schemas.properties().stream()
			.map(Map.Entry::getKey).collect(Collectors.toSet()));
		final JsonNode telemetry = schemas.path("QueryTelemetry");
		assertEquals(MAPPER.createObjectNode().put("$ref", "#/components/schemas/FormulaPlan"),
			telemetry.at("/properties/plan"));
		assertEquals(
			MAPPER.createObjectNode().put("$ref", "#/components/schemas/" +
				publishedTextMatchingSchemaName(TextMatchingExplanation.class)),
			telemetry.at("/properties/textMatching")
		);
		for (final JsonNode required : telemetry.path("required")) {
			assertNotEquals("plan", required.asText());
			assertNotEquals("textMatching", required.asText());
		}

		assertPublishedTextMatchingShape(schemas, TextMatchingExplanation.class);
		for (final Class<?> nested : TextMatchingExplanation.class.getDeclaredClasses()) {
			assertFalse(schemas.has(nested.getSimpleName()), nested.getSimpleName());
			if (nested.isRecord()) {
				assertPublishedTextMatchingShape(schemas, nested);
			}
		}
	}

	/**
	 * Checks property names, required fields and types against a source record's components.
	 *
	 * @param schemas served OpenAPI components
	 * @param recordType API record that determines the published schema name
	 */
	private static void assertPublishedTextMatchingShape(@Nonnull JsonNode schemas, @Nonnull Class<?> recordType) {
		final String name = publishedTextMatchingSchemaName(recordType);
		final JsonNode schema = schemas.path(name);
		assertEquals("object", schema.path("type").asText(), name);
		final RecordComponent[] components = recordType.getRecordComponents();
		final Set<String> properties = Arrays.stream(components).map(RecordComponent::getName)
			.collect(Collectors.toSet());
		final Set<String> required = Arrays.stream(components)
			.filter(component -> !component.isAnnotationPresent(Nullable.class))
			.map(RecordComponent::getName).collect(Collectors.toSet());
		assertEquals(properties, schema.path("properties").properties().stream()
			.map(Map.Entry::getKey).collect(Collectors.toSet()), name);
		final JsonNode requiredFields = schema.path("required");
		assertEquals(required.size(), requiredFields.size(), name);
		assertEquals(required, StreamSupport.stream(requiredFields.spliterator(), false)
			.map(JsonNode::asText).collect(Collectors.toSet()), name);
		for (final RecordComponent component : components) {
			final String property = component.getName();
			assertPublishedTextMatchingType(
				schemas, schema.path("properties").path(property), component.getGenericType(), name + "." + property
			);
		}
	}

	/**
	 * Checks the served shape for a component or array item using the source Java type.
	 *
	 * @param schemas served OpenAPI components used to resolve enums
	 * @param published schema of the property or array item
	 * @param javaType declared Java type, including list item types
	 * @param path record property path for assertion failures
	 */
	private static void assertPublishedTextMatchingType(
		@Nonnull JsonNode schemas, @Nonnull JsonNode published, @Nonnull Type javaType, @Nonnull String path
	) {
		if (javaType instanceof Class<?> type && (type.isRecord() || type.isEnum())) {
			assertEquals("#/components/schemas/" + publishedTextMatchingSchemaName(type),
				published.path("$ref").textValue(), path);
			if (type.isEnum()) {
				assertPublishedTextMatchingEnum(schemas, type);
			}
			return;
		}

		assertFalse(published.has("$ref"), path);
		if (javaType instanceof ParameterizedType list && list.getRawType() == List.class) {
			assertEquals("array", published.path("type").textValue(), path);
			assertPublishedTextMatchingType(schemas, published.path("items"), list.getActualTypeArguments()[0],
				path + "[]");
		} else if (javaType == int.class || javaType == Integer.class) {
			assertEquals("integer", published.path("type").textValue(), path);
			assertEquals("int32", published.path("format").textValue(), path);
		} else if (javaType == long.class || javaType == Long.class) {
			assertEquals("string", published.path("type").textValue(), path);
			assertEquals("int64", published.path("format").textValue(), path);
		} else if (javaType == boolean.class || javaType == Boolean.class) {
			assertEquals("boolean", published.path("type").textValue(), path);
		} else if (javaType == String.class || javaType == Locale.class) {
			assertEquals("string", published.path("type").textValue(), path);
		} else {
			fail("Unsupported Java type " + javaType + " at " + path);
		}
	}

	/**
	 * Resolves the name expected in the text-matching response schema.
	 *
	 * @param recordOrEnum Java record or enum referenced by the response schema
	 * @return the shared enum name or the published name of the root or nested record
	 */
	@Nonnull
	private static String publishedTextMatchingSchemaName(@Nonnull Class<?> recordOrEnum) {
		if (recordOrEnum.isEnum()) {
			return publishedEnumName(recordOrEnum);
		}
		return recordOrEnum == TextMatchingExplanation.class ?
			recordOrEnum.getSimpleName() : "TextMatching" + recordOrEnum.getSimpleName();
	}

	/**
	 * Checks a published enum against its Java constants in declaration order.
	 *
	 * @param schemas served OpenAPI components
	 * @param enumType enum that supplies the published name and constants
	 */
	private static void assertPublishedTextMatchingEnum(
		@Nonnull JsonNode schemas, @Nonnull Class<?> enumType
	) {
		final String name = publishedEnumName(enumType);
		final JsonNode schema = schemas.path(name);
		assertEquals("string", schema.path("type").asText(), name);
		assertEquals(Arrays.stream(enumType.getEnumConstants()).map(constant -> ((Enum<?>) constant).name()).toList(),
			StreamSupport.stream(schema.path("enum").spliterator(), false).map(JsonNode::asText).toList(),
			name);
	}
}
