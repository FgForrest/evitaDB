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
import graphql.language.Argument;
import graphql.language.BooleanValue;
import graphql.language.Field;
import graphql.language.ObjectField;
import graphql.language.ObjectValue;
import graphql.language.OperationDefinition;
import graphql.language.SelectionSet;
import graphql.parser.Parser;
import graphql.schema.*;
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
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.CatalogDataApiGraphQLSchemaBuilder;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.extraResult.QueryTelemetryNodeDescriptor;
import io.evitadb.externalApi.graphql.configuration.GraphQLOptions;
import io.evitadb.externalApi.rest.api.resolver.serializer.ObjectJsonSerializer;
import io.evitadb.externalApi.serialization.BigDecimalSerializer;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.client.query.graphql.GraphQLQueryConverter;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.GraphQLTester;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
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
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.fasterxml.jackson.databind.cfg.JsonNodeFeature.READ_NULL_PROPERTIES;
import static graphql.Scalars.*;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.externalApi.TextMatchingTelemetryApiTestSupport.assertSameRecordJson;
import static io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.PublishedEnumNames.publishedEnumName;
import static io.evitadb.externalApi.graphql.api.dataType.GraphQLScalars.ANY;
import static io.evitadb.externalApi.graphql.api.dataType.GraphQLScalars.BIG_DECIMAL;
import static io.evitadb.externalApi.graphql.api.dataType.GraphQLScalars.LONG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRAPHQL;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises ranking telemetry through the catalog GraphQL schema and endpoint. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(GRAPHQL)
@Tag(FULLTEXT)
@DisplayName("Ranking telemetry over GraphQL")
class RankingTelemetryGraphQLFunctionalTest {
	private static final String CATALOG = "rankingTelemetryGraphQL";
	private static final String COLLISION_CATALOG = "rankingTypeCollision";
	private static final String ENTITY = "rankedPage";
	private static final String SORT_PHASE = "EXECUTION_SORT_AND_SLICE";
	private static final String TELEMETRY_PATH = "/data/queryRankedPage/extraResults/queryTelemetry";
	private static final String RANKING_SELECTION = "textRanking { entities { primaryKey text { rank } } }";
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final ObjectJsonSerializer DTO_SERIALIZER = new ObjectJsonSerializer(
		MAPPER.copy().registerModule(new SimpleModule().addSerializer(new BigDecimalSerializer()))
	);

	/** Creates text hits and attribute values that exercise exact date and long serialization. */
	@DataSet(value = CATALOG, openWebApi = GraphQLProvider.CODE)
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

	/** Creates collections whose public type names would collide with unprefixed ranking types. */
	@DataSet(value = COLLISION_CATALOG, openWebApi = GraphQLProvider.CODE)
	void createCollisionCatalog(@Nonnull Evita evita) {
		evita.defineCatalog(COLLISION_CATALOG);
		evita.updateCatalog(COLLISION_CATALOG, session -> {
			for (final String collection : List.of("rankingSegment", "placeTerm")) {
				session.defineEntitySchema(collection).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
					.withAttribute("title", String.class, attribute -> attribute.localized().searchable())
					.updateVia(session);
				session.upsertEntity(session.createNewEntity(collection, 1)
					.setAttribute("title", Locale.ENGLISH, "quartz"));
			}
			session.goLiveAndClose();
		});
	}

	/** Checks literal requests and converted EvitaQL queries against the running endpoint. */
	@Nested
	@DisplayName("Requests and responses")
	class RequestCases {

		/** Exercises the four selections of ranking, matching and timings. */
		@ParameterizedTest(name = "matching = {0}, timings = {1}")
		@CsvSource({"false, false", "true, false", "false, true", "true, true"})
		@UseDataSet(CATALOG)
		@DisplayName("Returns ranking with the selected telemetry fields")
		void shouldReturnRequestedParts(boolean withMatching, boolean withTimings, @Nonnull GraphQLTester tester)
			throws IOException {
			final String parts = withMatching ? "textRanking: true, textMatching: {}" : "textRanking: true";
			final String selection = """
				textRanking {
					entities { primaryKey text { rank } }
					orderings { steps { policy { places { weight } } } }
				}
				"""
				+ (withMatching ? " textMatching { searches { text } }" : "")
				+ (withTimings ? " spentTime" : "");
			final JsonNode steps = execute(tester, CATALOG, rankingQuery(
				"queryRankedPage", "{attributeTitleWeight: \"100000000\"}",
				"queryTelemetry(requirements: {" + parts + "}) { operation " + selection + " }"
			)).at(TELEMETRY_PATH);
			final JsonNode rank = rankingFromSortStep(steps);
			assertEquals(1, rank.at("/entities/0/primaryKey").intValue());
			assertEquals(1, rank.at("/entities/0/text/rank").intValue());
			final String weight = rank.at("/orderings/0/steps/0/policy/places/0/weight").textValue();
			assertEquals(new BigDecimal("1.0E+8"), new BigDecimal(weight));
			if (withMatching) {
				assertEquals("quartz ", steps.at("/0/textMatching/searches/0/text").textValue());
			} else {
				assertFalse(steps.get(0).has("textMatching"));
			}
			if (withTimings) {
				assertTimings(steps);
			} else {
				assertTrue(steps.valueStream().noneMatch(step -> step.has("spentTime")));
			}
		}

		/** Validates the converted argument and selection and compares the response with the embedded DTO. */
		@ParameterizedTest(name = "matching = {0}")
		@ValueSource(booleans = {false, true})
		@UseDataSet(CATALOG)
		@DisplayName("Converts ranking constraints into a complete embedded-equivalent record selection")
		void shouldMatchEmbeddedRanking(
			boolean withMatching, @Nonnull Evita evita, @Nonnull GraphQLTester tester
		) throws IOException {
			final String attribute = withMatching ? "releaseDate" : "code";
			final Query query = query(
				collection(ENTITY),
				filterBy(entityLocaleEquals(Locale.ENGLISH),
					or(textMatches("quartz "), entityPrimaryKeyInSet(1, 2, 3, 4, 5))),
				orderBy(segments(
					segment(entityHaving(entityPrimaryKeyInSet(1)),
						orderBy(relevanceText(attributeWeight("title", new BigDecimal("2.5"))))),
					segment(orderBy(attributeNatural(attribute, DESC))),
					segment(orderBy(attributeNatural(attribute, ASC)))
				)),
				require(
					page(1, 3),
					withMatching ? queryTelemetry(textMatching(), textRanking()) : queryTelemetry(textRanking())
				)
			);
			final QueryTelemetry embedded = evita.queryCatalog(CATALOG, session -> {
				return session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
			});
			assertNotNull(embedded);
			final String document = GraphQLQueryConverter.convert(evita, CATALOG, query);
			assertConvertedSelection(document, withMatching);

			final JsonNode steps = execute(tester, CATALOG, document).at(TELEMETRY_PATH);
			final JsonNode actual = rankingFromSortStep(steps);
			assertTimings(steps);
			final RankingExplanation record = findEmbeddedRanking(embedded);
			assertNotNull(record);
			// The DTO omits absent components. The selection guard also checks the fields that return null here.
			final JsonNode comparable = MAPPER.reader().without(READ_NULL_PROPERTIES).readTree(actual.toString());
			assertSameRecordJson(DTO_SERIALIZER.serializeDto(RankingExplanationDto.from(record)), comparable, true);
			assertRankingDetails(actual, attribute, withMatching ? "+10000-01-01" : "9007199254740997");
			if (withMatching) {
				assertEquals("9999-12-31", actual.at("/entities/2/attribute/value").textValue());
				assertEquals("quartz ", steps.at("/0/textMatching/searches/0/text").textValue());
			}
		}

		/** Compares a literal segment request with the embedded ranking record. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Returns the filter, limit and execution of a bounded segment")
		void shouldReportBoundedSegment(@Nonnull Evita evita, @Nonnull GraphQLTester tester) throws IOException {
			final Query query = query(
				collection(ENTITY),
				filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
				orderBy(segments(segment(
					entityHaving(entityPrimaryKeyInSet(1, 2)),
					orderBy(relevanceText()),
					limit(1)
				))),
				require(page(1, 3), queryTelemetry(textRanking()))
			);
			final QueryTelemetry embedded = evita.queryCatalog(CATALOG, session -> {
				return session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
			});
			assertNotNull(embedded);
			final RankingExplanation record = findEmbeddedRanking(embedded);
			assertNotNull(record);
			final RankingSegment expected = record.segments().getFirst();

			final JsonNode steps = execute(tester, CATALOG, """
				{
					queryRankedPage(
						filterBy: {entityLocaleEquals: en, textMatches: {text: "quartz "}}
						orderBy: [{segments: [{segment: {
							entityHaving: {entityPrimaryKeyInSet: [1, 2]}
							orderBy: [{relevanceText: []}]
							limit: 1
						}}]}]
					) {
						recordPage(number: 1, size: 3) { data { primaryKey } }
						extraResults {
							queryTelemetry(requirements: {textRanking: true}) {
								operation
								textRanking { segments { filter limit reached entitiesTaken complete } }
							}
						}
					}
				}
				""").at(TELEMETRY_PATH);
			final JsonNode actual = rankingFromSortStep(steps);
			final JsonNode segment = actual.at("/segments/0");
			assertEquals(MAPPER.createObjectNode()
				.put("filter", expected.filter())
				.put("limit", expected.limit())
				.put("reached", expected.reached())
				.put("entitiesTaken", expected.entitiesTaken())
				.put("complete", expected.complete()), segment);
			assertEquals("entityHaving(entityPrimaryKeyInSet(1,2))", segment.path("filter").textValue());
			assertEquals(1, segment.path("limit").intValue());
			assertEquals(1, segment.path("entitiesTaken").intValue());
			assertTrue(segment.path("reached").booleanValue());
			assertTrue(segment.path("complete").booleanValue());
		}

		/** Checks the timing profile when ranking is selected without requesting it. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Returns null on every step when ranking was left out or set to false")
		void shouldReturnNullWhenRankingWasNotRequested(@Nonnull GraphQLTester tester) throws IOException {
			for (final String argument : List.of("", "(requirements: {textRanking: false})")) {
				final JsonNode steps = execute(tester, CATALOG, rankingQuery(
					"queryRankedPage",
					"queryTelemetry" + argument + " { operation spentTime " + RANKING_SELECTION + " }"
				)).at(TELEMETRY_PATH);
				assertTimings(steps);
				assertTrue(steps.valueStream().anyMatch(step -> SORT_PHASE.equals(step.path("operation").textValue())));
				assertTrue(steps.valueStream().allMatch(step -> step.path("textRanking").isNull()));
			}
		}

		/** Checks that aliases may select the same profile when their resolved requirements agree. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Serves equal telemetry aliases regardless of input field order")
		void shouldServeEqualTelemetryAliases(@Nonnull GraphQLTester tester) throws IOException {
			final JsonNode extra = execute(tester, CATALOG, aliases(
				"textRanking: true, textMatching: {}", "textMatching: {}, textRanking: true"
			)).at("/data/queryRankedPage/extraResults");
			final JsonNode first = rankingFromSortStep(extra.path("first"));
			assertEquals(1, first.at("/entities/0/text/rank").intValue());
			assertEquals(first, rankingFromSortStep(extra.path("second")));
		}

		/** Pins the existing resolver rule when aliases ask for different parts. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Rejects aliases requesting different telemetry parts")
		void shouldRejectConflictingTelemetryAliases(@Nonnull GraphQLTester tester) {
			tester.test(CATALOG).document(aliases("textRanking: true", "textMatching: {}"))
				.executeAndExpectErrorsAndThen().body("errors[0].message", containsString("multiple different"));
		}
	}

	/** Guards published types and their coexistence with collection-derived names. */
	@Nested
	@DisplayName("Schema")
	class SchemaCases {

		/** Checks the GraphQL contract and walks each record component, including list items. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Publishes every ranking object and enum with the source record's field shape")
		void shouldPublishRankingSchema(@Nonnull Evita evita) {
			final GraphQLSchema schema = buildSchema(evita, CATALOG);
			final GraphQLObjectType telemetry = schema.getObjectType(QueryTelemetryNodeDescriptor.THIS.name());
			final GraphQLFieldDefinition field =
				telemetry.getFieldDefinition(QueryTelemetryDescriptor.TEXT_RANKING.name());
			assertNotNull(field);
			assertEquals(QueryTelemetryDescriptor.TEXT_RANKING.description().strip(), field.getDescription().strip());
			assertTrue(field.getDescription().contains(SORT_PHASE));
			assertRankingObject(
				assertInstanceOf(GraphQLObjectType.class, field.getType()),
				RankingExplanationDescriptor.THIS, RankingExplanation.class
			);
			assertNull(schema.getType(RankingExplanation.class.getSimpleName()));
			for (final Class<?> nested : RankingExplanation.class.getDeclaredClasses()) {
				assertNull(schema.getType(nested.getSimpleName()), nested.getSimpleName());
			}

			final GraphQLFieldsContainer query = assertInstanceOf(GraphQLFieldsContainer.class,
				GraphQLTypeUtil.unwrapAll(schema.getQueryType().getFieldDefinition("queryRankedPage").getType()));
			final GraphQLFieldsContainer extra = assertInstanceOf(GraphQLFieldsContainer.class,
				GraphQLTypeUtil.unwrapAll(query.getFieldDefinition("extraResults").getType()));
			final GraphQLInputObjectType requirements = assertInstanceOf(GraphQLInputObjectType.class,
				extra.getFieldDefinition("queryTelemetry").getArgument("requirements").getType());
			assertSame(GraphQLBoolean, requirements.getFieldDefinition("textRanking").getType());
			assertInstanceOf(GraphQLInputObjectType.class, requirements.getFieldDefinition("textMatching").getType());
		}

		/** Runs ranking through the GraphQL queries of both collections that use unprefixed names. */
		@Test
		@UseDataSet(COLLISION_CATALOG)
		@DisplayName("Serves ranking for collections named after unprefixed ranking objects")
		void shouldServeRankingForCollectionsNamedLikeRankingObjects(
			@Nonnull Evita evita, @Nonnull GraphQLTester tester
		) throws IOException {
			final GraphQLSchema schema = buildSchema(evita, COLLISION_CATALOG);
			assertNotNull(schema.getObjectType(RankingExplanation.RankingSegment.class.getSimpleName()));
			assertNotNull(schema.getObjectType(RankingExplanation.PlaceTerm.class.getSimpleName()));
			for (final String query : List.of("queryRankingSegment", "queryPlaceTerm")) {
				final JsonNode steps = execute(tester, COLLISION_CATALOG, rankingQuery(
					query, "queryTelemetry(requirements: {textRanking: true}) { operation " + RANKING_SELECTION + " }"
				)).at("/data/" + query + "/extraResults/queryTelemetry");
				final JsonNode rank = rankingFromSortStep(steps);
				assertEquals(1, rank.at("/entities/0/primaryKey").intValue());
				assertEquals(1, rank.at("/entities/0/text/rank").intValue());
			}
		}
	}

	/** Builds a literal GraphQL search with the given extra-results selection. */
	@Nonnull
	private static String rankingQuery(@Nonnull String query, @Nonnull String extraResults) {
		return rankingQuery(query, "", extraResults);
	}

	/** Builds a literal GraphQL search with the given weights and extra-results selection. */
	@Nonnull
	private static String rankingQuery(
		@Nonnull String query, @Nonnull String weights, @Nonnull String extraResults
	) {
		return """
			{
				%s(
					filterBy: {entityLocaleEquals: en, textMatches: {text: "quartz "}}
					orderBy: [{relevanceText: [%s]}]
				) {
					recordPage { data { primaryKey } }
					extraResults { %s }
				}
			}
			""".formatted(query, weights, extraResults);
	}

	/** Builds a search with two aliases and independently supplied telemetry requirements. */
	@Nonnull
	private static String aliases(@Nonnull String first, @Nonnull String second) {
		return rankingQuery("queryRankedPage", """
			first: queryTelemetry(requirements: {%s}) { operation %s }
			second: queryTelemetry(requirements: {%s}) { operation %s }
			""".formatted(first, RANKING_SELECTION, second, RANKING_SELECTION));
	}

	/** Builds the catalog data API schema used to serve the test queries. */
	@Nonnull
	private static GraphQLSchema buildSchema(@Nonnull Evita evita, @Nonnull String catalog) {
		return new CatalogDataApiGraphQLSchemaBuilder(
			new GraphQLOptions("localhost:5555"), evita, evita.getCatalogInstanceOrThrowException(catalog)
		).build();
	}

	/** Executes the document against the catalog and parses the successful JSON response. */
	@Nonnull
	private static JsonNode execute(
		@Nonnull GraphQLTester tester, @Nonnull String catalog, @Nonnull String document
	) throws IOException {
		return MAPPER.readTree(tester.test(catalog).document(document)
			.executeAndExpectOkAndThen().extract().asString());
	}

	/** Requires the ranking record on one sort step and explicit nulls on every other selected node. */
	@Nonnull
	private static JsonNode rankingFromSortStep(@Nonnull JsonNode steps) {
		assertTrue(steps.isArray(), steps::toString);
		final List<JsonNode> rankedSteps = steps.valueStream()
			.filter(step -> step.path("textRanking").isObject())
			.toList();
		assertEquals(1, rankedSteps.size(), steps::toString);
		final JsonNode sortStep = rankedSteps.getFirst();
		assertEquals(SORT_PHASE, sortStep.path("operation").textValue());
		assertTrue(steps.valueStream().allMatch(step -> step == sortStep || step.path("textRanking").isNull()),
			steps::toString);
		assertTrue(steps.at("/0/textRanking").isNull(), steps::toString);
		return sortStep.path("textRanking");
	}

	/** Requires phase timings to use the GraphQL Long encoding. */
	private static void assertTimings(@Nonnull JsonNode steps) {
		assertTrue(steps.isArray() && !steps.isEmpty(), steps::toString);
		for (final JsonNode step : steps) {
			final JsonNode time = step.path("spentTime");
			assertTrue(time.isTextual(), step::toString);
			assertTrue(Long.parseLong(time.textValue()) >= 0, step::toString);
		}
	}

	/** Finds the ranking record on the embedded sort-and-slice phase. */
	@Nullable
	private static RankingExplanation findEmbeddedRanking(@Nonnull QueryTelemetry step) {
		if (step.getRanking() != null) {
			assertEquals(SORT_PHASE, step.getOperation().name());
			return step.getRanking();
		}
		for (final QueryTelemetry child : step.getSteps()) {
			final RankingExplanation ranking = findEmbeddedRanking(child);
			if (ranking != null) {
				return ranking;
			}
		}
		return null;
	}

	/** Pins segment reach, independent text evidence and the stored ordering key. */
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
		assertEquals("orderBy(attributeNatural('" + attribute + "',ASC))", last.path("orderBy").textValue());
		assertTrue(last.path("reached").isBoolean());
		assertFalse(last.path("reached").booleanValue());
		assertTrue(last.path("firstPosition").isNull());
		assertTrue(last.path("entitiesTaken").isNull());
		assertTrue(last.path("complete").isNull());

		final JsonNode ordering = ranking.at("/orderings/0");
		assertEquals("RANKED", ordering.path("status").textValue());
		final JsonNode policyPlace = ordering.at("/steps/0/policy/places/0");
		assertEquals("title", policyPlace.path("name").textValue());
		assertEquals("2.5", policyPlace.path("weight").textValue());
		assertEquals("QUERY", policyPlace.path("weightFrom").textValue());

		final JsonNode first = ranking.at("/entities/0");
		assertTrue(first.path("attribute").isNull());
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
		assertTrue(second.path("ordering").isNull());
		assertTrue(second.path("text").isNull());
		assertEquals(attribute, second.at("/attribute/name").textValue());
		assertEquals(1, second.at("/attribute/position").intValue());
		assertEquals(comparisonValue, second.at("/attribute/value").textValue());
	}

	/** Checks the exact argument values and every unconditional ranking field in the converted document. */
	private static void assertConvertedSelection(@Nonnull String document, boolean withMatching) {
		final SelectionSet operation = Parser.parse(document).getDefinitionsOfType(OperationDefinition.class)
			.getFirst().getSelectionSet();
		final Field query = selectedField(operation, "queryRankedPage");
		final Field extraResults = selectedField(query.getSelectionSet(), "extraResults");
		final Field telemetry = selectedField(extraResults.getSelectionSet(), "queryTelemetry");
		assertEquals(1, telemetry.getArguments().size());
		final Argument requirements = telemetry.getArguments().getFirst();
		assertEquals("requirements", requirements.getName());
		final Map<String, ObjectField> parts = assertInstanceOf(ObjectValue.class, requirements.getValue())
			.getObjectFields().stream().collect(Collectors.toMap(ObjectField::getName, Function.identity()));
		assertEquals(withMatching ? Set.of("textRanking", "textMatching") : Set.of("textRanking"), parts.keySet());
		assertTrue(assertInstanceOf(BooleanValue.class, parts.get("textRanking").getValue()).isValue());
		if (withMatching) {
			assertTrue(assertInstanceOf(ObjectValue.class, parts.get("textMatching").getValue())
				.getObjectFields().isEmpty());
		}
		assertCompleteRecordSelection(selectedField(telemetry.getSelectionSet(), "textRanking"),
			RankingExplanationDescriptor.THIS);
	}

	/** Finds the named direct field and rejects fragment and directive workarounds on the record path. */
	@Nonnull
	private static Field selectedField(@Nonnull SelectionSet selection, @Nonnull String name) {
		final Field field = directFields(selection).get(name);
		assertNotNull(field, name);
		assertTrue(field.getDirectives().isEmpty(), name);
		assertNull(field.getAlias(), name);
		return field;
	}

	/** Lists direct fields, requiring unique names and excluding fragments. */
	@Nonnull
	private static Map<String, Field> directFields(@Nonnull SelectionSet selection) {
		return selection.getSelections().stream().map(node -> assertInstanceOf(Field.class, node))
			.collect(Collectors.toMap(Field::getName, Function.identity()));
	}

	/** Checks that the requested ranking object selects every descriptor field at each depth. */
	private static void assertCompleteRecordSelection(@Nonnull Field field, @Nonnull ObjectDescriptor descriptor) {
		final SelectionSet selection = field.getSelectionSet();
		assertNotNull(selection, descriptor.name());
		final Map<String, Field> fields = directFields(selection);
		assertEquals(descriptor.staticProperties().stream().map(PropertyDescriptor::name).collect(Collectors.toSet()),
			fields.keySet(), descriptor.name());
		for (final PropertyDescriptor property : descriptor.staticProperties()) {
			final Field child = fields.get(property.name());
			assertTrue(child.getDirectives().isEmpty(), property.name());
			assertNull(child.getAlias(), property.name());
			if (property.type() instanceof TypePropertyDataTypeDescriptor reference) {
				assertCompleteRecordSelection(
					child, assertInstanceOf(ObjectDescriptor.class, reference.typeReference())
				);
			} else {
				assertNull(child.getSelectionSet(), property.name());
			}
		}
	}

	/** Uses the descriptor for published names and the source record for the exact field set and nullability. */
	private static void assertRankingObject(
		@Nonnull GraphQLObjectType object, @Nonnull ObjectDescriptor descriptor, @Nonnull Class<?> record
	) {
		assertEquals(descriptor.name(), object.getName());
		final Map<String, PropertyDescriptor> properties = descriptor.staticProperties().stream()
			.collect(Collectors.toMap(PropertyDescriptor::name, Function.identity()));
		final RecordComponent[] components = record.getRecordComponents();
		final Set<String> names = Arrays.stream(components).map(RecordComponent::getName).collect(Collectors.toSet());
		assertEquals(names, properties.keySet(), object.getName());
		assertEquals(names, object.getFieldDefinitions().stream().map(GraphQLFieldDefinition::getName)
			.collect(Collectors.toSet()), object.getName());
		for (final RecordComponent component : components) {
			final String name = component.getName();
			final String path = object.getName() + "." + name;
			final GraphQLType type = object.getFieldDefinition(name).getType();
			assertEquals(!component.isAnnotationPresent(Nullable.class), type instanceof GraphQLNonNull, path);
			assertRankingField(
				GraphQLTypeUtil.unwrapNonNull(type), properties.get(name), component.getGenericType(), path
			);
		}
	}

	/** Checks list items, nested objects, all enum constants and the scalar of every record component. */
	private static void assertRankingField(
		@Nonnull GraphQLType type, @Nonnull PropertyDescriptor property, @Nonnull Type javaType, @Nonnull String path
	) {
		final GraphQLType itemType;
		final Type javaItem;
		if (javaType instanceof ParameterizedType list && list.getRawType() == List.class) {
			final GraphQLList graphQLList = assertInstanceOf(GraphQLList.class, type, path);
			final GraphQLNonNull item = assertInstanceOf(GraphQLNonNull.class, graphQLList.getWrappedType(), path);
			itemType = item.getWrappedType();
			javaItem = list.getActualTypeArguments()[0];
		} else {
			itemType = type;
			javaItem = javaType;
		}

		final Class<?> javaClass = assertInstanceOf(Class.class, javaItem, path);
		if (javaClass.isRecord()) {
			final TypePropertyDataTypeDescriptor reference =
				assertInstanceOf(TypePropertyDataTypeDescriptor.class, property.type(), path);
			assertRankingObject(assertInstanceOf(GraphQLObjectType.class, itemType, path),
				assertInstanceOf(ObjectDescriptor.class, reference.typeReference(), path), javaClass);
		} else if (javaClass.isEnum()) {
			final GraphQLEnumType enumType = assertInstanceOf(GraphQLEnumType.class, itemType, path);
			assertEquals(publishedEnumName(javaClass), enumType.getName(), path);
			assertEquals(Arrays.stream(javaClass.getEnumConstants()).map(constant -> ((Enum<?>) constant).name())
				.toList(), enumType.getValues().stream().map(GraphQLEnumValueDefinition::getName).toList(), path);
		} else {
			final GraphQLScalarType expected = switch (javaClass.getName()) {
				case "int", "java.lang.Integer" -> GraphQLInt;
				case "long", "java.lang.Long" -> LONG;
				case "boolean", "java.lang.Boolean" -> GraphQLBoolean;
				case "java.lang.String" -> GraphQLString;
				case "java.math.BigDecimal" -> BIG_DECIMAL;
				case "java.io.Serializable" -> ANY;
				default -> throw new AssertionError("Unexpected ranking field type " + javaClass + " at " + path);
			};
			assertEquals(expected, itemType, path);
		}
	}
}
