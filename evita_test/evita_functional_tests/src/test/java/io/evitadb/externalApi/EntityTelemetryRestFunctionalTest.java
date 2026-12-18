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
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.node.BooleanNode;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.EntityExplanationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.QueryTelemetryDescriptor;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.rest.api.resolver.serializer.ObjectJsonSerializer;
import io.evitadb.externalApi.serialization.BigDecimalSerializer;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.client.query.rest.RestQueryConverter;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.RestOpenApiAssertions;
import io.evitadb.test.tester.RestTester;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.externalApi.EntityTelemetryApiTestSupport.CATEGORY_REFERENCE;
import static io.evitadb.externalApi.EntityTelemetryApiTestSupport.ENTITY;
import static io.evitadb.externalApi.TextMatchingTelemetryApiTestSupport.assertSameRecordJson;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.REST;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises named-key explanations and their schema through the running REST API. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(REST)
@Tag(FULLTEXT)
@DisplayName("Entity telemetry over REST")
class EntityTelemetryRestFunctionalTest {
	private static final String CATALOG = "entityTelemetryRest";
	private static final String DECIMAL_PATTERN = "^[+-]?[0-9]+([.][0-9]+)?([eE][+-]?[0-9]+)?$";
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final ObjectJsonSerializer REST_SERIALIZER = new ObjectJsonSerializer(
		MAPPER.copy().registerModule(new SimpleModule().addSerializer(new BigDecimalSerializer()))
	);

	/** Creates DE5's shared fixture on a REST-enabled server. */
	@DataSet(value = CATALOG, openWebApi = RestProvider.CODE)
	void createEntityCatalog(@Nonnull Evita evita) {
		EntityTelemetryApiTestSupport.createEntityCatalog(evita, CATALOG);
	}

	/** Compares six live entity states and the numbered segments' evidence for both off-page keys. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Returns the root entity record with all three text telemetry parts requested")
	void shouldMatchEmbeddedStatesAndOrderings(@Nonnull Evita evita, @Nonnull RestTester tester) throws IOException {
		final Query query = query(
			collection(ENTITY),
			filterBy(scope(LIVE), entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ", inAttribute("title"))),
			orderBy(segments(segment(orderBy(relevanceText()), limit(1)), segment(orderBy(relevanceText())))),
			require(strip(1, 1), queryTelemetry(explainMissingPrimaryKeys(99, 6, 5, 4, 3, 2, 1),
				textMatching(), textRanking()))
		);
		// The existing converter wraps a segment limit in an extra object. The REST schema expects an integer.
		final JsonNode telemetry = readTelemetry(tester, """
			{
				"filterBy": {
					"scope": ["LIVE"],
					"entityLocaleEquals": "en",
					"textMatches": {"text": "quartz ", "in": {"attributeTitleIn": true}}
				},
				"orderBy": [{"segments": [
					{"segment": {"orderBy": [{"relevanceText": []}], "limit": 1}},
					{"segment": {"orderBy": [{"relevanceText": []}]}}
				]}],
				"require": {
					"strip": {"offset": 1, "limit": 1},
					"queryTelemetry": {
						"explainMissingPrimaryKeys": [99, 6, 5, 4, 3, 2, 1],
						"textMatching": true,
						"textRanking": true
					}
				}
			}
			""");
		final EntityExplanation embedded = readEmbeddedExplanation(evita, query);
		final JsonNode entities = assertEmbeddedParity(embedded, telemetry).path("entities");
		assertEquals("quartz ", telemetry.at("/textMatching/searches/0/text").textValue());
		assertFalse(telemetry.has("textRanking"));
		final JsonNode rankedStep = steps(telemetry).filter(step -> step.has("textRanking"))
			.findFirst().orElseThrow();
		assertEquals("EXECUTION_SORT_AND_SLICE", rankedStep.path("operation").textValue());
		assertEquals(1, rankedStep.at("/textRanking/segments/0/limit").intValue());

		assertEquals(List.of(1, 2, 3, 4, 5, 6, 99),
			entities.valueStream().map(row -> row.path("primaryKey").intValue()).toList());
		assertEquals(List.of("IN_RESULT_OFF_PAGE", "ON_PAGE", "IN_RESULT_OFF_PAGE", "EXCLUDED_BY_FILTER",
				"NO_VALUES_IN_LOCALE", "NOT_IN_SCOPE", "PRIMARY_KEY_ABSENT"),
			entities.valueStream().map(row -> row.path("state").textValue()).toList());
		assertEquals(2, entities.at("/1/position").intValue());
		assertEquals("ARCHIVED", entities.at("/5/scope").textValue());
		assertFalse(entities.get(6).has("scope"));
		assertEquals("filterBy › textMatches", entities.at("/3/excludedBy/0/path").textValue());
		assertEquals("textMatches('quartz ',inAttribute('title'))",
			entities.at("/3/excludedBy/0/constraint").textValue());

		final JsonNode skipped = entities.get(0);
		assertEquals(0, skipped.path("takenBy").asInt(-1));
		assertEquals(1, skipped.at("/orderings/0/rank").intValue());
		assertEquals(1, skipped.at("/orderings/0/position").intValue());
		assertEquals(0, skipped.at("/orderings/1/takenBy").asInt(-1));

		final JsonNode belowPage = entities.get(2);
		assertEquals(0, belowPage.at("/notTakenBy/0/segment").asInt(-1));
		assertEquals("LIMIT", belowPage.at("/notTakenBy/0/reason").textValue());
		assertEquals(BooleanNode.TRUE, belowPage.at("/notTakenBy/0/sortable"));
		final JsonNode beyondWindow = belowPage.at("/orderings/1");
		assertEquals(2, beyondWindow.path("rank").intValue());
		assertEquals(1, beyondWindow.at("/score/wordsMatched").intValue());
		final JsonNode last = beyondWindow.path("lastOnPage");
		assertEquals(2, last.path("primaryKey").intValue());
		assertEquals(1, last.path("rank").intValue());
		assertEquals(2, last.path("position").intValue());
		assertEquals(1, last.at("/score/wordsMatched").intValue());
		final EntityExplanation.OrderingRank ordering = embedded.entities().get(2).orderings().getLast();
		assertStrength(ordering.score().strength(), beyondWindow.at("/score/strength"));
		assertStrength(ordering.lastOnPage().score().strength(), last.at("/score/strength"));
	}

	/** Compares stored and omitted terms and targets, and verifies the outdated field in the served record. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Returns missing-word evidence and the skipped outdated field")
	void shouldMatchEmbeddedTextSources(@Nonnull Evita evita, @Nonnull RestTester tester) throws IOException {
		final Query query = query(
			collection(ENTITY),
			filterBy(entityLocaleEquals(Locale.ENGLISH), or(
				textMatches("amber ", inAttribute("title")),
				textMatches("amber zircon ", inAttribute("title"),
					inReference(CATEGORY_REFERENCE, inEntity(inAttribute("name")))),
				textMatches("antique ", inAttribute("legacy"))
			)),
			require(queryTelemetry(explainMissingPrimaryKeys(4, 7)))
		);
		final JsonNode sources = assertEmbeddedParity(readEmbeddedExplanation(evita, query),
			readConvertedTelemetry(evita, tester, query)).at("/entities/0/textSources");
		assertEquals(List.of("MATCHED", "WORDS_MISSING", "MATCHES_NOTHING"),
			sources.valueStream().map(source -> source.path("status").textValue()).toList());
		assertEquals("EXACT", sources.at("/0/words/0/matchedAs").textValue());
		final JsonNode missing = sources.at("/1/words/1");
		assertEquals("zircon", missing.path("text").textValue());
		assertFalse(missing.has("matchedAs"));
		assertEquals("title", missing.at("/storedText/0/place/name").textValue());
		assertFalse(missing.at("/storedText/0").has("target"));
		final JsonNode composed = missing.path("storedText").valueStream()
			.filter(place -> place.path("target").intValue() == 1).findFirst().orElseThrow();
		assertEquals(CATEGORY_REFERENCE, composed.at("/place/composedThrough").textValue());
		assertEquals(20, composed.path("terms").size());
		assertEquals(3, composed.path("omittedTerms").intValue());
		assertEquals(CATEGORY_REFERENCE, missing.at("/omittedTargets/0/reference").textValue());
		assertEquals(2, missing.at("/omittedTargets/0/count").intValue());
		assertEquals("NO_CURRENT_PLACE", sources.at("/2/emptyReason").textValue());
		assertEquals("ATTRIBUTE", sources.at("/2/outdatedPlaces/0/kind").textValue());
		assertEquals("legacy", sources.at("/2/outdatedPlaces/0/name").textValue());
	}

	/** Verifies the withdrawn fuzzy expansion for an unfinished word retained through a composing reference. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Returns a cut expansion that would have matched the missing word")
	void shouldMatchEmbeddedCutTerms(@Nonnull Evita evita, @Nonnull RestTester tester) throws IOException {
		final Query query = query(
			collection(ENTITY),
			filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("pasto", inAttribute("cutText"),
				inReference(CATEGORY_REFERENCE, inEntity(inAttribute("name"))))),
			require(queryTelemetry(explainMissingPrimaryKeys(4, 7)))
		);
		final JsonNode entities = assertEmbeddedParity(readEmbeddedExplanation(evita, query),
			readConvertedTelemetry(evita, tester, query)).path("entities");
		assertEquals("ON_PAGE", entities.at("/1/state").textValue());
		assertEquals("WORDS_MISSING", entities.at("/0/textSources/0/status").textValue());
		final JsonNode cut = entities.at("/0/textSources/0/words/0/wouldHaveMatched/0");
		assertEquals(0, cut.path("part").asInt(-1));
		assertEquals("pasta", cut.path("term").textValue());
		assertEquals("FUZZY", cut.path("kind").textValue());
		assertEquals(1, cut.path("distance").intValue());
		assertEquals("COMPLETION_WITHDRAWN", cut.path("fate").textValue());
	}

	/** Exercises an empty key array and verifies the absence of the root field. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Omits the record when the request names no keys")
	void shouldOmitExplanationWhenNoKeysAreNamed(@Nonnull RestTester tester) throws IOException {
		final JsonNode telemetry = readTelemetry(tester, """
			{"require": {"queryTelemetry": {"explainMissingPrimaryKeys": []}}}
			""");
		assertTrue(steps(telemetry).noneMatch(step -> step.has("explainedEntities")));
	}

	/** Checks that rejection by the named-key limit uses the usual REST usage error. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Reports the usage error when more than twenty distinct keys are requested")
	void shouldRefuseTooManyExplainedPrimaryKeys(@Nonnull RestTester tester) {
		tester.test(CATALOG).post("/" + ENTITY + "/query").requestBody("""
			{"require": {"queryTelemetry": {
				"explainMissingPrimaryKeys": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21]
			}}}
			""")
			.executeAndThen()
			.statusCode(400)
			.body("message", containsString("at most 20 distinct primary keys, but received 21"));
	}

	/** Checks the response schema against the nested API and DTO record components. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Publishes every entity explanation type with the declared nullability")
	void shouldPublishEntityExplanationSchema(@Nonnull RestTester tester) throws IOException {
		final JsonNode schemas = RestOpenApiAssertions.fetchDocument(tester, CATALOG).at("/components/schemas");
		final JsonNode telemetry = schemas.path("QueryTelemetry");
		final JsonNode field = telemetry.at("/properties/explainedEntities");
		assertReference(field, "EntityExplanation", "QueryTelemetry.explainedEntities");
		assertTrue(field.path("description").textValue().contains("null on every other step and on the root"));
		assertTrue(field.path("description").textValue().contains("when the request names no keys"));
		assertTrue(telemetry.path("required").valueStream()
			.noneMatch(node -> "explainedEntities".equals(node.asText())));
		assertFalse(QueryTelemetryDescriptor.EXPLAINED_ENTITIES.type().nonNull());
		assertRecordShape(schemas, EntityExplanation.class, EntityExplanationDto.class,
			EntityExplanationDescriptor.THIS);
	}

	/** Checks the existing REST plain-string decimal convention against the value recorded by the engine. */
	private static void assertStrength(@Nonnull BigDecimal embedded, @Nonnull JsonNode json) {
		final String served = json.textValue();
		assertEquals(embedded.toPlainString(), served);
		assertEquals(0, new BigDecimal(served).compareTo(embedded));
	}

	/** Executes a converted Java query through REST and extracts its telemetry tree. */
	@Nonnull
	private static JsonNode readConvertedTelemetry(
		@Nonnull Evita evita, @Nonnull RestTester tester, @Nonnull Query query
	) throws IOException {
		final String request = new RestQueryConverter().convert(evita, CATALOG, query);
		return readTelemetry(tester, request.substring(request.indexOf('{')));
	}

	/** Executes the request, requiring telemetry in a successful response. */
	@Nonnull
	private static JsonNode readTelemetry(@Nonnull RestTester tester, @Nonnull String body) throws IOException {
		final String response = tester.test(CATALOG).post("/" + ENTITY + "/query").requestBody(body)
			.executeAndExpectOkAndThen().extract().asString();
		final JsonNode telemetry = MAPPER.readTree(response).at("/extraResults/queryTelemetry");
		assertTrue(telemetry.isObject(), response);
		return telemetry;
	}

	/** Executes the corresponding query in the embedded engine and reads the root's explanation. */
	@Nonnull
	private static EntityExplanation readEmbeddedExplanation(@Nonnull Evita evita, @Nonnull Query query) {
		final QueryTelemetry telemetry = evita.queryCatalog(CATALOG, session -> {
			return session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
		});
		assertNotNull(telemetry);
		final EntityExplanation explanation = telemetry.getExplainedEntities();
		assertNotNull(explanation);
		return explanation;
	}

	/** Checks root placement and compares the complete served record with the embedded record mapped to the DTO. */
	@Nonnull
	private static JsonNode assertEmbeddedParity(@Nonnull EntityExplanation embedded, @Nonnull JsonNode telemetry) {
		final JsonNode actual = telemetry.path("explainedEntities");
		assertTrue(actual.isObject(), telemetry::toString);
		assertTrue(telemetry.path("steps").valueStream().flatMap(EntityTelemetryRestFunctionalTest::steps)
			.noneMatch(step -> step.has("explainedEntities")));
		assertSameRecordJson(REST_SERIALIZER.serializeDto(EntityExplanationDto.from(embedded)), actual);
		return actual;
	}

	/** Visits each node in the served telemetry tree. */
	@Nonnull
	private static Stream<JsonNode> steps(@Nonnull JsonNode node) {
		return Stream.concat(Stream.of(node), node.path("steps").valueStream()
			.flatMap(EntityTelemetryRestFunctionalTest::steps));
	}

	/** Checks names, DTO component order, nullability and required fields against a source record. */
	private static void assertRecordShape(
		@Nonnull JsonNode schemas, @Nonnull Class<?> record, @Nonnull Class<?> dto, @Nonnull ObjectDescriptor descriptor
	) {
		final String name = publishedName(record);
		assertEquals(name, descriptor.name());
		final JsonNode schema = schemas.path(name);
		assertEquals("object", schema.path("type").textValue(), name);
		final RecordComponent[] components = record.getRecordComponents();
		final RecordComponent[] dtoComponents = dto.getRecordComponents();
		assertEquals(record.getSimpleName() + "Dto", dto.getSimpleName(), name);
		assertEquals(Arrays.stream(components).map(RecordComponent::getName).toList(),
			Arrays.stream(dtoComponents).map(RecordComponent::getName).toList(), name);
		final Set<String> names = Arrays.stream(components).map(RecordComponent::getName).collect(Collectors.toSet());
		final Map<String, PropertyDescriptor> properties = descriptor.staticProperties().stream()
			.collect(Collectors.toMap(PropertyDescriptor::name, property -> property));
		assertEquals(names, properties.keySet(), name);
		assertEquals(names, schema.path("properties").properties().stream().map(Map.Entry::getKey)
			.collect(Collectors.toSet()), name);
		final Set<String> required = Arrays.stream(components)
			.filter(component -> !component.isAnnotationPresent(Nullable.class))
			.map(RecordComponent::getName).collect(Collectors.toSet());
		assertEquals(required.size(), schema.path("required").size(), name);
		assertEquals(required, schema.path("required").valueStream().map(JsonNode::asText).collect(Collectors.toSet()),
			name);
		for (int i = 0; i < components.length; i++) {
			final RecordComponent component = components[i];
			final String field = component.getName();
			final String path = name + "." + field;
			final PropertyDescriptor property = properties.get(field);
			assertEquals(required.contains(field), property.type().nonNull(), path);
			assertEquals(!required.contains(field), dtoComponents[i].isAnnotationPresent(Nullable.class), path);
			final JsonNode published = schema.path("properties").path(field);
			if (!required.contains(field)) {
				assertTrue(published.path("description").asText().contains("Null when") ||
					published.path("description").asText().contains("Null for") ||
					published.path("description").asText().contains("Null unless"), path);
			}
			assertProperty(schemas, published, property, component.getGenericType(),
				dtoComponents[i].getGenericType(), path);
		}
	}

	/** Checks the shared descriptor and matching served type for a component. */
	private static void assertProperty(
		@Nonnull JsonNode schemas,
		@Nonnull JsonNode published,
		@Nonnull PropertyDescriptor property,
		@Nonnull Type javaType,
		@Nonnull Type dtoType,
		@Nonnull String path
	) {
		final boolean list = javaType instanceof ParameterizedType;
		final Class<?> valueType = elementType(javaType);
		final Class<?> dtoValueType = elementType(dtoType);
		assertEquals(list, dtoType instanceof ParameterizedType, path);
		final JsonNode valueSchema = list ? published.path("items") : published;
		if (list) {
			assertEquals("array", published.path("type").textValue(), path);
		}
		if (valueType.isRecord()) {
			final TypePropertyDataTypeDescriptor reference =
				assertInstanceOf(TypePropertyDataTypeDescriptor.class, property.type(), path);
			assertEquals(list, reference.list(), path);
			assertReference(valueSchema, publishedName(valueType), path);
			assertRecordShape(schemas, valueType, dtoValueType,
				assertInstanceOf(ObjectDescriptor.class, reference.typeReference(), path));
		} else {
			assertEquals(valueType, dtoValueType, path);
			final Class<?> descriptorType = switch (valueType.getName()) {
				case "int" -> Integer.class;
				case "boolean" -> Boolean.class;
				default -> valueType;
			};
			assertEquals(list ? Array.newInstance(descriptorType, 0).getClass() : descriptorType,
				assertInstanceOf(PrimitivePropertyDataTypeDescriptor.class, property.type(), path).javaType(), path);
			assertScalarSchema(schemas, valueSchema, descriptorType, path);
		}
	}

	/** Unwraps a list component to its item class or returns the scalar or record class. */
	@Nonnull
	private static Class<?> elementType(@Nonnull Type type) {
		return assertInstanceOf(Class.class,
			type instanceof ParameterizedType list ? list.getActualTypeArguments()[0] : type);
	}

	/** Checks enum values and scalar types in the served schema. */
	private static void assertScalarSchema(
		@Nonnull JsonNode schemas, @Nonnull JsonNode field, @Nonnull Class<?> type, @Nonnull String path
	) {
		if (type.isEnum()) {
			final String name = publishedName(type);
			assertReference(field, name, path);
			final JsonNode schema = schemas.path(name);
			assertEquals("string", schema.path("type").textValue(), path);
			assertEquals(Arrays.stream(type.getEnumConstants()).map(constant -> ((Enum<?>) constant).name()).toList(),
				schema.path("enum").valueStream().map(JsonNode::asText).toList(), path);
		} else if (type == BigDecimal.class) {
			assertEquals("string", field.path("type").textValue(), path);
			assertEquals("decimal", field.path("format").textValue(), path);
			assertEquals(DECIMAL_PATTERN, field.path("pattern").textValue(), path);
		} else if (type == Integer.class) {
			assertEquals("integer", field.path("type").textValue(), path);
			assertEquals("int32", field.path("format").textValue(), path);
		} else if (type == Boolean.class) {
			assertEquals("boolean", field.path("type").textValue(), path);
		} else {
			assertEquals(String.class, type, path);
			assertEquals("string", field.path("type").textValue(), path);
		}
	}

	/** Checks the target of an OpenAPI component reference. */
	private static void assertReference(@Nonnull JsonNode field, @Nonnull String name, @Nonnull String path) {
		assertEquals("#/components/schemas/" + name, field.path("$ref").textValue(), path);
	}

	/** Returns the public type name independent of the actual descriptor and enum registry. */
	@Nonnull
	private static String publishedName(@Nonnull Class<?> type) {
		if (type == EntityExplanation.class || type.getEnclosingClass() == EntityExplanation.class) {
			return type == EntityExplanation.class ? "EntityExplanation" : "EntityExplanation" + type.getSimpleName();
		}
		return switch (type.getSimpleName()) {
			case "EmptyReason" -> "TextMatchingEmptyReason";
			case "TermFate" -> "TextMatchingTermFate";
			case "OrderingStatus" -> "TextRankingOrderingStatus";
			default -> type.getSimpleName();
		};
	}
}
