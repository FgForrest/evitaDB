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
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.RankingSegment;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.catalog.dataApi.dto.RankingExplanationDto;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.QueryTelemetryDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.RankingExplanationDescriptor;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor;
import io.evitadb.externalApi.dataType.Any;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.rest.api.resolver.serializer.ObjectJsonSerializer;
import io.evitadb.externalApi.serialization.BigDecimalSerializer;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.RestOpenApiAssertions;
import io.evitadb.test.tester.RestTester;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.externalApi.TextMatchingTelemetryApiTestSupport.assertSameRecordJson;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.REST;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the ranking record and its schema through the running REST API. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(REST)
@Tag(FULLTEXT)
@DisplayName("Ranking telemetry over REST")
class RankingTelemetryRestFunctionalTest {
	private static final String CATALOG = "rankingTelemetryRest";
	private static final String ENTITY = "rankedPage";
	private static final String SORT_PHASE = "EXECUTION_SORT_AND_SLICE";
	private static final String DECIMAL_PATTERN = "^[+-]?[0-9]+([.][0-9]+)?([eE][+-]?[0-9]+)?$";
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final ObjectJsonSerializer REST_SERIALIZER = new ObjectJsonSerializer(
		MAPPER.copy().registerModule(new SimpleModule().addSerializer(new BigDecimalSerializer()))
	);

	/** Creates text hits with different term counts and two attribute types with precision-sensitive values. */
	@DataSet(value = CATALOG, openWebApi = RestProvider.CODE)
	void createRankingCatalog(@Nonnull Evita evita) {
		evita.defineCatalog(CATALOG);
		evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(ENTITY).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class, attribute -> attribute.localized().searchable())
				.withAttribute("code", Long.class, attribute -> attribute.sortable())
				.withAttribute("releaseDate", LocalDate.class, attribute -> attribute.sortable())
				.updateVia(session);
			for (int key = 1; key <= 5; key++) {
				session.upsertEntity(session.createNewEntity(ENTITY, key)
					.setAttribute("title", Locale.ENGLISH, ("quartz ".repeat(5 - key) + "plain ".repeat(key)).trim())
					.setAttribute("code", 9_007_199_254_740_992L + key)
					.setAttribute("releaseDate", LocalDate.of(9999, 12, 27).plusDays(key)));
			}
			session.goLiveAndClose();
		});
	}

	/** Compares segmented ranking, on its own or with matching, and verifies that the profile still carries timings. */
	@ParameterizedTest(name = "textMatching requested = {0}")
	@ValueSource(booleans = {false, true})
	@UseDataSet(CATALOG)
	@DisplayName("Returns the complete embedded ranking record on the sort-and-slice step")
	void shouldMatchEmbeddedRanking(boolean withMatching, @Nonnull Evita evita, @Nonnull RestTester tester)
		throws IOException {
		final String attribute = withMatching ? "releaseDate" : "code";
		final Query query = query(
			collection(ENTITY),
			filterBy(entityLocaleEquals(Locale.ENGLISH),
				or(textMatches("quartz "), entityPrimaryKeyInSet(1, 2, 3, 4, 5))),
			orderBy(segments(
				segment(orderBy(relevanceText(attributeWeight("title", new BigDecimal("2.5")))), limit(1)),
				segment(orderBy(attributeNatural(attribute, DESC))),
				segment(orderBy(attributeNatural(attribute, ASC)))
			)),
			require(
				page(1, 3),
				withMatching ? queryTelemetry(textRanking(), textMatching()) : queryTelemetry(textRanking())
			)
		);
		final QueryTelemetry embedded = evita.queryCatalog(CATALOG, session -> {
			return session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
		});
		assertNotNull(embedded);
		final String orderKey = withMatching ? "attributeReleaseDateNatural" : "attributeCodeNatural";
		final JsonNode telemetry = readTelemetry(tester, """
			{
				"filterBy": {
					"entityLocaleEquals": "en",
					"or": [{"textMatches": {"text": "quartz "}}, {"entityPrimaryKeyInSet": [1, 2, 3, 4, 5]}]
				},
				"orderBy": [{"segments": [
					{"segment": {"orderBy": [{"relevanceText": [{"attributeTitleWeight": "2.5"}]}], "limit": 1}},
					{"segment": {"orderBy": [{"%s": "DESC"}]}},
					{"segment": {"orderBy": [{"%s": "ASC"}]}}
				]}],
				"require": {"page": {"number": 1, "size": 3}, "queryTelemetry": %s}
			}
			""".formatted(orderKey, orderKey, withMatching ?
			"{\"textRanking\": true, \"textMatching\": true}" : "{\"textRanking\": true}"));

		final List<QueryTelemetry> embeddedSteps = embeddedSteps(embedded)
			.filter(step -> step.getRanking() != null).toList();
		assertEquals(1, embeddedSteps.size());
		assertEquals(SORT_PHASE, embeddedSteps.getFirst().getOperation().name());
		final List<JsonNode> stepsWithRank = responseSteps(telemetry).filter(step -> step.has("textRanking")).toList();
		assertEquals(1, stepsWithRank.size());
		assertFalse(telemetry.has("textRanking"));
		final JsonNode sortStep = stepsWithRank.getFirst();
		assertEquals(SORT_PHASE, sortStep.path("operation").textValue());
		assertTrue(telemetry.path("spentTime").isTextual());
		assertTrue(sortStep.path("spentTime").isTextual());
		assertTrue(Long.parseLong(sortStep.path("spentTime").textValue()) >= 0);
		if (withMatching) {
			assertEquals("quartz ", telemetry.at("/textMatching/searches/0/text").textValue());
		} else {
			assertFalse(telemetry.has("textMatching"));
		}

		final JsonNode actual = sortStep.path("textRanking");
		assertSameRecordJson(REST_SERIALIZER.serializeDto(
			RankingExplanationDto.from(embeddedSteps.getFirst().getRanking())), actual);
		assertRankingDetails(actual, attribute, withMatching ? "+10000-01-01" : "9007199254740997");
		if (withMatching) {
			assertEquals("9999-12-31", actual.at("/entities/2/attribute/value").textValue());
		}
	}

	/** Compares the served segment filter and limit directly with the engine record. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Returns the filter and limit of a bounded segment")
	void shouldReportBoundedSegment(@Nonnull Evita evita, @Nonnull RestTester tester) throws IOException {
		final Query query = query(
			collection(ENTITY),
			filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
			orderBy(segments(segment(entityHaving(entityPrimaryKeyInSet(1, 2)), orderBy(relevanceText()), limit(1)))),
			require(queryTelemetry(textRanking()))
		);
		final RankingSegment expected = readEmbeddedRanking(evita, query).segments().getFirst();
		final JsonNode segment = readRanking(tester, """
			{
				"filterBy": {"entityLocaleEquals": "en", "textMatches": {"text": "quartz "}},
				"orderBy": [{"segments": [{"segment": {
					"entityHaving": {"entityPrimaryKeyInSet": [1, 2]},
					"orderBy": [{"relevanceText": []}],
					"limit": 1
				}}]}],
				"require": {"queryTelemetry": {"textRanking": true}}
			}
			""").at("/segments/0");
		assertEquals(expected.filter(), segment.path("filter").textValue());
		assertEquals(expected.limit(), segment.path("limit").intValue());
		assertEquals("entityHaving(entityPrimaryKeyInSet(1,2))", segment.path("filter").textValue());
		assertEquals(1, segment.path("limit").intValue());
	}

	/** Exercises a policy weight whose embedded decimal has a negative scale. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Serves a negative-scale ranking weight as a plain decimal string")
	void shouldServeNegativeScaleWeightAsPlainString(@Nonnull Evita evita, @Nonnull RestTester tester)
		throws IOException {
		final Query query = query(
			collection(ENTITY),
			filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
			orderBy(relevanceText(attributeWeight("title", new BigDecimal("100000000")))),
			require(queryTelemetry(textRanking()))
		);
		final BigDecimal embedded = readEmbeddedRanking(evita, query).orderings().getFirst().steps().getFirst()
			.policy().places().getFirst().weight();
		assertTrue(embedded.scale() < 0);
		final String served = readRanking(tester, """
			{
				"filterBy": {"entityLocaleEquals": "en", "textMatches": {"text": "quartz "}},
				"orderBy": [{"relevanceText": [{"attributeTitleWeight": "100000000"}]}],
				"require": {"queryTelemetry": {"textRanking": true}}
			}
			""").at("/orderings/0/steps/0/policy/places/0/weight").textValue();
		// REST DTOs serialize BigDecimal as a plain string via BigDecimalSerializer.
		assertEquals(embedded.toPlainString(), served);
		assertEquals(0, new BigDecimal(served).compareTo(embedded));
	}

	/** Checks that a timings-only request omits ranking throughout its tree. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Omits the ranking record when only timings were requested")
	void shouldOmitRankingWhenOnlyTimingsRequested(@Nonnull RestTester tester) throws IOException {
		final JsonNode response = readTelemetry(tester, """
			{"filterBy": {"entityLocaleEquals": "en"}, "require": {"queryTelemetry": true}}
			""");
		assertTrue(response.path("spentTime").isTextual());
		assertTrue(responseSteps(response).anyMatch(step -> SORT_PHASE.equals(step.path("operation").textValue())));
		assertTrue(responseSteps(response).noneMatch(step -> step.has("textRanking")));
	}

	/** Checks the served schema and guards the DTO and descriptor tree against changes in the Java records. */
	@Test
	@UseDataSet(CATALOG)
	@DisplayName("Publishes every ranking schema with the declared types and required properties")
	void shouldPublishRankingSchema(@Nonnull RestTester tester) throws IOException {
		final JsonNode schemas = RestOpenApiAssertions.fetchDocument(tester, CATALOG).at("/components/schemas");
		final JsonNode telemetry = schemas.path("QueryTelemetry");
		final JsonNode ranking = telemetry.at("/properties/textRanking");
		assertReference(ranking, "TextRanking", "QueryTelemetry.textRanking");
		assertTrue(ranking.path("description").textValue().contains(SORT_PHASE));
		assertTrue(telemetry.path("required").valueStream().noneMatch(field -> "textRanking".equals(field.asText())));
		assertFalse(QueryTelemetryDescriptor.TEXT_RANKING.type().nonNull());
		assertRankingShape(schemas, RankingExplanation.class, RankingExplanationDto.class,
			RankingExplanationDescriptor.THIS);
	}

	/** Pins returned values independently of the embedded-to-DTO comparison. */
	private static void assertRankingDetails(
		@Nonnull JsonNode ranking, @Nonnull String attribute, @Nonnull String comparisonValue
	) {
		assertEquals(List.of(1, 5, 4), ranking.path("entities").valueStream()
			.map(row -> row.path("primaryKey").intValue()).toList());
		assertEquals(3, ranking.path("segments").size());
		assertEquals(1, ranking.at("/segments/0/firstPosition").intValue());
		assertEquals(1, ranking.at("/segments/0/entitiesTaken").intValue());
		assertTrue(ranking.at("/segments/0/complete").booleanValue());
		assertEquals(2, ranking.at("/segments/1/firstPosition").intValue());
		final JsonNode last = ranking.at("/segments/2");
		assertTrue(last.path("reached").isBoolean());
		assertFalse(last.path("reached").booleanValue());
		assertFalse(last.has("firstPosition"));
		assertFalse(last.has("entitiesTaken"));
		assertFalse(last.has("complete"));

		final JsonNode ordering = ranking.at("/orderings/0");
		assertEquals("RANKED", ordering.path("status").textValue());
		final JsonNode policy = ordering.at("/steps/0/policy");
		assertEquals("title", policy.at("/places/0/name").textValue());
		assertEquals("2.5", policy.at("/places/0/weight").textValue());
		assertEquals("QUERY", policy.at("/places/0/weightFrom").textValue());

		final JsonNode first = ranking.at("/entities/0");
		assertFalse(first.has("attribute"));
		assertEquals(1, first.at("/text/rank").intValue());
		assertEquals("quartz", first.at("/text/quality/words/0/text").textValue());
		final JsonNode strength = first.at("/text/strength");
		assertTrue(new BigDecimal(strength.path("total").textValue()).signum() > 0);
		final JsonNode place = strength.at("/sources/0/places/0");
		assertEquals(0, place.path("place").intValue());
		assertTrue(place.path("place").isIntegralNumber());
		assertEquals("2.5", place.path("weight").textValue());
		assertEquals("quartz", place.at("/terms/0/term").textValue());
		assertTrue(place.at("/terms/0/winner").booleanValue());

		final JsonNode second = ranking.at("/entities/1");
		assertEquals(1, second.path("segment").intValue());
		assertFalse(second.has("ordering"));
		assertFalse(second.has("text"));
		assertEquals(attribute, second.at("/attribute/name").textValue());
		assertEquals(1, second.at("/attribute/position").intValue());
		assertEquals(comparisonValue, second.at("/attribute/value").textValue());
	}

	/** Executes a literal REST query and extracts its telemetry tree. */
	@Nonnull
	private static JsonNode readTelemetry(@Nonnull RestTester tester, @Nonnull String body) throws IOException {
		final String response = tester.test(CATALOG).post("/" + ENTITY + "/query").requestBody(body)
			.executeAndExpectOkAndThen().extract().asString();
		final JsonNode root = MAPPER.readTree(response).at("/extraResults/queryTelemetry");
		assertTrue(root.isObject(), response);
		return root;
	}

	/** Finds the ranking record on the served sort-and-slice step. */
	@Nonnull
	private static JsonNode readRanking(@Nonnull RestTester tester, @Nonnull String body) throws IOException {
		final JsonNode telemetry = readTelemetry(tester, body);
		return responseSteps(telemetry)
			.filter(step -> SORT_PHASE.equals(step.path("operation").textValue()))
			.findFirst().orElseThrow().path("textRanking");
	}

	/** Runs the equivalent query in the embedded engine and reads its ranking record. */
	@Nonnull
	private static RankingExplanation readEmbeddedRanking(@Nonnull Evita evita, @Nonnull Query query) {
		final QueryTelemetry embedded = evita.queryCatalog(CATALOG, session -> {
			return session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
		});
		assertNotNull(embedded);
		return embeddedSteps(embedded).filter(step -> step.getRanking() != null).findFirst().orElseThrow().getRanking();
	}

	/** Visits each node in the embedded profile. */
	@Nonnull
	private static Stream<QueryTelemetry> embeddedSteps(@Nonnull QueryTelemetry root) {
		return Stream.concat(
			Stream.of(root), root.getSteps().stream().flatMap(RankingTelemetryRestFunctionalTest::embeddedSteps)
		);
	}

	/** Visits each node in the served profile. */
	@Nonnull
	private static Stream<JsonNode> responseSteps(@Nonnull JsonNode root) {
		return Stream.concat(Stream.of(root), root.path("steps").valueStream()
			.flatMap(RankingTelemetryRestFunctionalTest::responseSteps));
	}

	/** Checks names, DTO component order, nullability and required fields against a source record. */
	private static void assertRankingShape(
		@Nonnull JsonNode schemas, @Nonnull Class<?> record, @Nonnull Class<?> dto, @Nonnull ObjectDescriptor descriptor
	) {
		final String name = publishedName(record);
		assertEquals(name, descriptor.name());
		final JsonNode schema = schemas.path(name);
		assertEquals("object", schema.path("type").textValue(), name);
		final RecordComponent[] components = record.getRecordComponents();
		final RecordComponent[] dtoComponents = dto.getRecordComponents();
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
			assertRankingProperty(schemas, published, property, component.getGenericType(),
				dtoComponents[i].getGenericType(), path);
		}
	}

	/** Checks the shared descriptor and matching served type for a component. */
	private static void assertRankingProperty(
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
			assertRankingShape(schemas, valueType, dtoValueType,
				assertInstanceOf(ObjectDescriptor.class, reference.typeReference(), path));
		} else {
			assertEquals(valueType, dtoValueType, path);
			final Class<?> descriptorType = switch (valueType.getName()) {
				case "int" -> Integer.class;
				case "boolean" -> Boolean.class;
				case "java.io.Serializable" -> Any.class;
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

	/** Checks enum values, arbitrary values and the scalar types in the served schema. */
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
		} else if (type == Any.class) {
			assertEquals(Set.of("string", "number", "integer", "boolean", "array", "object"),
				field.path("anyOf").valueStream().map(item -> item.path("type").textValue())
					.collect(Collectors.toSet()), path);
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
		if (type == RankingExplanation.class) {
			return "TextRanking";
		}
		if (type.getEnclosingClass() == RankingExplanation.class) {
			return "TextRanking" + type.getSimpleName().replaceFirst("^Ranking", "");
		}
		return type.getSimpleName();
	}
}
