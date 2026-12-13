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
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import graphql.language.*;
import graphql.parser.Parser;
import graphql.schema.*;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.require.QueryTelemetryExplainMissingPrimaryKeys;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.OrderingRank;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.EntityExplanationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.QueryTelemetryDescriptor;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.CatalogDataApiGraphQLSchemaBuilder;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.extraResult.QueryTelemetryNodeDescriptor;
import io.evitadb.externalApi.graphql.configuration.GraphQLOptions;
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
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static com.fasterxml.jackson.databind.cfg.JsonNodeFeature.READ_NULL_PROPERTIES;
import static graphql.Scalars.*;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.externalApi.EntityTelemetryApiTestSupport.CATEGORY_REFERENCE;
import static io.evitadb.externalApi.EntityTelemetryApiTestSupport.ENTITY;
import static io.evitadb.externalApi.TextMatchingTelemetryApiTestSupport.assertSameRecordJson;
import static io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.PublishedEnumNames.publishedEnumName;
import static io.evitadb.externalApi.graphql.api.dataType.GraphQLScalars.BIG_DECIMAL;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRAPHQL;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises named-key explanations through the served catalog GraphQL API. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(GRAPHQL)
@Tag(FULLTEXT)
@DisplayName("Entity telemetry over GraphQL")
class EntityTelemetryGraphQLFunctionalTest {
	private static final String CATALOG = "entityTelemetryGraphQL";
	private static final String COLLISION_CATALOG = "entityExplanationTypeCollision";
	private static final String QUERY = "queryExplainedPage";
	private static final String EXTRA_RESULTS = "/data/" + QUERY + "/extraResults";
	private static final String TELEMETRY = EXTRA_RESULTS + "/queryTelemetry";
	private static final String EXPLANATION_SELECTION = "level explainedEntities { entities { primaryKey state } }";
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final ObjectMapper DTO_MAPPER = new ObjectMapper()
		.registerModule(new SimpleModule().addSerializer(BigDecimal.class, ToStringSerializer.instance));

	/** Creates DE5's shared fixture on a GraphQL-enabled server. */
	@DataSet(value = CATALOG, openWebApi = GraphQLProvider.CODE)
	void createEntityCatalog(@Nonnull Evita evita) {
		EntityTelemetryApiTestSupport.createEntityCatalog(evita, CATALOG);
	}

	/** Creates the colliding collections and enables both generic and collection-specific lookup fields. */
	@DataSet(value = COLLISION_CATALOG, openWebApi = GraphQLProvider.CODE)
	void createCollisionCatalog(@Nonnull Evita evita) {
		evita.defineCatalog(COLLISION_CATALOG);
		evita.updateCatalog(COLLISION_CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withAttribute("lookupKey", String.class, attribute -> attribute.uniqueGlobally())
				.updateVia(session);
			for (final String collection : List.of("textSource", "sourceWord")) {
				session.defineEntitySchema(collection).withoutGeneratedPrimaryKey()
					.withGlobalAttribute("lookupKey")
					.withPriceInCurrency(Currency.getInstance("USD"))
					.updateVia(session);
				session.upsertEntity(session.createNewEntity(collection, 1).setAttribute("lookupKey", collection));
			}
			session.goLiveAndClose();
		});
	}

	/** Checks the complete evidence returned by the literal and converted requests. */
	@Nested
	@DisplayName("Responses")
	class ResponseCases {

		/** Compares six live entity states and the segmented ordering evidence, with all telemetry parts selected. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Returns the root explanation with matching, ranking, and timings")
		void shouldMatchEmbeddedStatesAndOrderings(@Nonnull Evita evita, @Nonnull GraphQLTester tester)
			throws IOException {
			final Query query = query(
				collection(ENTITY),
				filterBy(scope(LIVE), entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ", inAttribute("title"))),
				orderBy(segments(segment(orderBy(relevanceText()), limit(1)), segment(orderBy(relevanceText())))),
				require(strip(1, 1), queryTelemetry(textMatching(), textRanking(),
					explainMissingPrimaryKeys(99, 6, 5, 4, 3, 2, 1)))
			);
			// The existing converter wraps segment.limit in an object. The GraphQL argument expects an integer.
			final JsonNode steps = execute(tester, CATALOG, """
				{
					queryExplainedPage(
						filterBy: {scope: [LIVE], entityLocaleEquals: en,
							textMatches: {text: "quartz ", in: {attributeTitleIn: true}}}
						orderBy: [{segments: [
							{segment: {orderBy: [{relevanceText: []}], limit: 1}},
							{segment: {orderBy: [{relevanceText: []}]}}
						]}]
					) {
						recordStrip(offset: 1, limit: 1) { data { primaryKey } }
						extraResults {
							queryTelemetry(requirements: {
								textMatching: {}, textRanking: true, explainMissingPrimaryKeys: [99, 6, 5, 4, 3, 2, 1]
							}) {
								level operation spentTime
								textMatching { searches { text } }
								textRanking { segments { limit } }
								explainedEntities {
									entities {
										primaryKey state scope position takenBy
										excludedBy { path constraint }
										notTakenBy { segment reason sortable }
										orderings {
											ordering segment status received candidate handedOn rank position takenBy
											score { wordsMatched typoDistance inexactWords strength }
											lastOnPage {
												primaryKey rank position
												score { wordsMatched typoDistance inexactWords strength }
											}
										}
										textSources {
											source path text status emptyReason
											words {
												word text matchedAs
												wouldHaveMatched { part term kind distance fate }
												storedText {
													place { kind reference name composedThrough }
													target terms omittedTerms
												}
												omittedTargets { reference count }
											}
											outdatedPlaces { kind reference name composedThrough }
										}
									}
								}
							}
						}
					}
				}
				""").at(TELEMETRY);
			final EntityExplanation embedded = readEmbeddedExplanation(evita, query);
			final JsonNode entities = assertEmbeddedParity(embedded, steps).path("entities");
			assertTrue(steps.size() > 1);
			for (final JsonNode step : steps) {
				assertTrue(step.path("spentTime").isTextual(), step::toString);
				assertTrue(Long.parseLong(step.path("spentTime").textValue()) >= 0, step::toString);
			}
			assertEquals("quartz ", steps.at("/0/textMatching/searches/0/text").textValue());
			assertTrue(steps.at("/0/textRanking").isNull());
			final JsonNode ranked = steps.valueStream().filter(step -> step.path("textRanking").isObject())
				.findFirst().orElseThrow();
			assertEquals("EXECUTION_SORT_AND_SLICE", ranked.path("operation").textValue());
			assertEquals(1, ranked.at("/textRanking/segments/0/limit").intValue());

			assertEquals(List.of(1, 2, 3, 4, 5, 6, 99),
				entities.valueStream().map(row -> row.path("primaryKey").intValue()).toList());
			assertEquals(List.of("IN_RESULT_OFF_PAGE", "ON_PAGE", "IN_RESULT_OFF_PAGE", "EXCLUDED_BY_FILTER",
					"NO_VALUES_IN_LOCALE", "NOT_IN_SCOPE", "PRIMARY_KEY_ABSENT"),
				entities.valueStream().map(row -> row.path("state").textValue()).toList());
			assertEquals(2, entities.at("/1/position").intValue());
			assertEquals("ARCHIVED", entities.at("/5/scope").textValue());
			assertTrue(entities.at("/6/scope").isNull());
			assertEquals("filterBy › textMatches", entities.at("/3/excludedBy/0/path").textValue());
			assertEquals("textMatches('quartz ',inAttribute('title'))",
				entities.at("/3/excludedBy/0/constraint").textValue());

			final JsonNode belowPage = entities.get(2);
			assertEquals(0, belowPage.at("/notTakenBy/0/segment").asInt(-1));
			assertEquals("LIMIT", belowPage.at("/notTakenBy/0/reason").textValue());
			assertTrue(belowPage.at("/notTakenBy/0/sortable").booleanValue());
			final JsonNode ordering = belowPage.at("/orderings/1");
			assertEquals(2, ordering.path("rank").intValue());
			assertEquals(1, ordering.at("/score/wordsMatched").intValue());
			final JsonNode last = ordering.path("lastOnPage");
			assertEquals(2, last.path("primaryKey").intValue());
			assertEquals(1, last.path("rank").intValue());
			assertEquals(2, last.path("position").intValue());
			assertEquals(1, last.at("/score/wordsMatched").intValue());
			final OrderingRank expected = embedded.entities().get(2).orderings().getLast();
			assertStrength(expected.score().strength(), ordering.at("/score/strength"));
			assertStrength(expected.lastOnPage().score().strength(), last.at("/score/strength"));
		}

		/** Compares stored text, omitted terms and targets, and the outdated field in the served record. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Returns missing-word evidence and the skipped outdated field")
		void shouldMatchEmbeddedTextSources(@Nonnull Evita evita, @Nonnull GraphQLTester tester) throws IOException {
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
			assertTrue(missing.path("matchedAs").isNull());
			assertEquals("title", missing.at("/storedText/0/place/name").textValue());
			assertTrue(missing.at("/storedText/0/target").isNull());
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
		void shouldMatchEmbeddedCutTerms(@Nonnull Evita evita, @Nonnull GraphQLTester tester) throws IOException {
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
	}

	/** Checks requirement forms and the existing equality rule across aliases. */
	@Nested
	@DisplayName("Requests")
	class RequestCases {

		/** Checks the actual argument AST and whole selection before executing the converted query. */
		@ParameterizedTest(name = "With matching and ranking: {0}")
		@ValueSource(booleans = {false, true})
		@UseDataSet(CATALOG)
		@DisplayName("Converts named keys alone and with the other text telemetry parts")
		void shouldRoundTripConvertedNamedKeys(
			boolean withOtherParts, @Nonnull Evita evita, @Nonnull GraphQLTester tester
		) throws IOException {
			final List<Integer> keys = withOtherParts ? List.of(1) : List.of(1, 2);
			final Query query = query(
				collection(ENTITY),
				filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ", inAttribute("title"))),
				orderBy(relevanceText()),
				require(withOtherParts
					? queryTelemetry(textMatching(), textRanking(), explainMissingPrimaryKeys(1))
					: queryTelemetry(explainMissingPrimaryKeys(1, 2)))
			);
			final String document = new GraphQLQueryConverter().convert(evita, CATALOG, query);
			assertConvertedSelection(document, keys, withOtherParts);
			final JsonNode steps = execute(tester, CATALOG, document).at(TELEMETRY);
			final JsonNode entities = assertEmbeddedParity(readEmbeddedExplanation(evita, query), steps)
				.path("entities");
			assertEquals(keys, entities.valueStream().map(entity -> entity.path("primaryKey").intValue()).toList());
			assertEquals("ON_PAGE", entities.at("/0/state").textValue());
			if (withOtherParts) {
				assertEquals("quartz ", steps.at("/0/textMatching/searches/0/text").textValue());
				assertTrue(steps.valueStream().anyMatch(step -> step.path("textRanking").isObject()));
			}
		}

		/** Selecting the field without naming any keys returns an explicit null on every node. */
		@ParameterizedTest(name = "Telemetry argument: {0}")
		@ValueSource(strings = {"", "(requirements: {explainMissingPrimaryKeys: []})"})
		@UseDataSet(CATALOG)
		@DisplayName("Returns null when no primary keys are named")
		void shouldReturnNullWhenNoKeysAreNamed(@Nonnull String argument, @Nonnull GraphQLTester tester)
			throws IOException {
			final JsonNode steps = execute(tester, CATALOG, document(QUERY,
				"queryTelemetry" + argument + " { " + EXPLANATION_SELECTION + " }")).at(TELEMETRY);
			assertTrue(steps.isArray() && !steps.isEmpty(), steps::toString);
			assertTrue(steps.valueStream().allMatch(step -> step.path("explainedEntities").isNull()), steps::toString);
		}

		/** Pins the usual GraphQL error carrying the engine's distinct-key limit message. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Reports the engine error for too many distinct primary keys")
		void shouldRejectTooManyDistinctKeys(@Nonnull GraphQLTester tester) {
			final int limit = QueryTelemetryExplainMissingPrimaryKeys.MAX_DISTINCT_PRIMARY_KEYS;
			final String keys = IntStream.rangeClosed(1, limit + 1).mapToObj(Integer::toString)
				.collect(Collectors.joining(", "));
			tester.test(CATALOG).document(document(QUERY, telemetrySelection(keys)))
				.executeAndExpectErrorsAndThen()
				.body("errors", hasSize(1))
				.body("errors[0].message", containsString("at most " + limit + " distinct primary keys"));
		}

		/** Equal resolved constraints allow two aliases to read the same entity record. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Serves equal telemetry aliases with named keys")
		void shouldServeEqualTelemetryAliases(@Nonnull GraphQLTester tester) throws IOException {
			final JsonNode extra = execute(tester, CATALOG, document(QUERY,
				"first: " + telemetrySelection("1, 99") + " second: " + telemetrySelection("1, 99")
			)).at(EXTRA_RESULTS);
			final JsonNode first = rootExplanation(extra.path("first"));
			assertEquals(1, first.at("/entities/0/primaryKey").intValue());
			assertEquals("PRIMARY_KEY_ABSENT", first.at("/entities/1/state").textValue());
			assertEquals(first, rootExplanation(extra.path("second")));
		}

		/** Different key lists resolve to different constraints and are refused by the existing resolver. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Rejects aliases requesting different lists of keys")
		void shouldRejectDifferentTelemetryAliases(@Nonnull GraphQLTester tester) {
			tester.test(CATALOG).document(document(QUERY,
				"first: " + telemetrySelection("1, 99") + " second: " + telemetrySelection("1, 98")
			)).executeAndExpectErrorsAndThen()
				.body("errors", hasSize(1))
				.body("errors[0].message", containsString("multiple different parameters"));
		}
	}

	/** Checks the published names, field types and the separation from collection-derived names. */
	@Nested
	@DisplayName("Schema")
	class SchemaCases {

		/** Walks every GraphQL property against the Java records and shared object descriptors. */
		@Test
		@UseDataSet(CATALOG)
		@DisplayName("Publishes every entity record object and enum with the source record's field shape")
		void shouldPublishEntityExplanationSchema(@Nonnull Evita evita) {
			final GraphQLSchema schema = buildSchema(evita, CATALOG);
			final GraphQLObjectType telemetry = schema.getObjectType(QueryTelemetryNodeDescriptor.THIS.name());
			final GraphQLFieldDefinition field =
				telemetry.getFieldDefinition(QueryTelemetryDescriptor.EXPLAINED_ENTITIES.name());
			assertNotNull(field);
			assertEquals(QueryTelemetryDescriptor.EXPLAINED_ENTITIES.description().strip(),
				field.getDescription().strip());
			assertRecordShape(assertInstanceOf(GraphQLObjectType.class, field.getType()),
				EntityExplanationDescriptor.THIS, EntityExplanation.class);
			for (final Class<?> nested : EntityExplanation.class.getDeclaredClasses()) {
				assertNull(schema.getType(nested.getSimpleName()), nested.getSimpleName());
			}
		}

		/** Builds the collision catalog and queries the nested explanation from both collection fields. */
		@Test
		@UseDataSet(COLLISION_CATALOG)
		@DisplayName("Serves explanations for collections named after unprefixed evidence types")
		void shouldServeExplanationsForCollectionsNamedLikeEvidence(
			@Nonnull Evita evita, @Nonnull GraphQLTester tester
		) throws IOException {
			final GraphQLSchema schema = buildSchema(evita, COLLISION_CATALOG);
			for (final Class<?> type : List.of(
				EntityExplanation.TextSource.class, EntityExplanation.SourceWord.class
			)) {
				final String collectionType = type.getSimpleName();
				assertNotNull(schema.getObjectType(collectionType));
				final String query = "query" + collectionType;
				final JsonNode steps = execute(tester, COLLISION_CATALOG, document(query, telemetrySelection("1")))
					.at("/data/" + query + "/extraResults/queryTelemetry");
				final JsonNode entity = rootExplanation(steps).at("/entities/0");
				assertEquals(1, entity.path("primaryKey").intValue());
				assertEquals("ON_PAGE", entity.path("state").textValue());
			}
		}

		/** Checks the available require inputs with global lookups and price-enabled collection queries present. */
		@Test
		@UseDataSet(COLLISION_CATALOG)
		@DisplayName("Exposes explained keys through collection extra results")
		void shouldKeepTelemetryRequirementsOnCollectionQueries(@Nonnull Evita evita) {
			final GraphQLObjectType root = buildSchema(evita, COLLISION_CATALOG).getQueryType();
			for (final String lookup : List.of("getEntity", "listEntity")) {
				final GraphQLFieldDefinition global = root.getFieldDefinition(lookup);
				assertNotNull(global.getArgument("lookupKey"), lookup);
				assertNull(global.getArgument("require"), lookup);
				assertNull(global.getArgument("requirements"), lookup);
			}
			for (final String query : List.of(
				"queryTextSource", "listTextSource", "querySourceWord", "listSourceWord"
			)) {
				final GraphQLInputObjectType require = assertInstanceOf(GraphQLInputObjectType.class,
					root.getFieldDefinition(query).getArgument("require").getType(), query);
				assertNull(require.getFieldDefinition("queryTelemetry"), query);
				assertNull(require.getFieldDefinition("explainMissingPrimaryKeys"), query);
			}
		}
	}

	/** Builds a collection query with the given extra-results selection. */
	@Nonnull
	private static String document(@Nonnull String query, @Nonnull String extraResults) {
		return "{ %s { recordPage { data { primaryKey } } extraResults { %s } } }".formatted(query, extraResults);
	}

	/** Selects an explanation for the given GraphQL integer list items. */
	@Nonnull
	private static String telemetrySelection(@Nonnull String keys) {
		return "queryTelemetry(requirements: {explainMissingPrimaryKeys: [%s]}) { %s }"
			.formatted(keys, EXPLANATION_SELECTION);
	}

	/** Builds the same catalog schema used by the endpoint. */
	@Nonnull
	private static GraphQLSchema buildSchema(@Nonnull Evita evita, @Nonnull String catalog) {
		return new CatalogDataApiGraphQLSchemaBuilder(
			new GraphQLOptions("localhost:5555"), evita, evita.getCatalogInstanceOrThrowException(catalog)
		).build();
	}

	/** Executes a converted EvitaQL query and reads its telemetry steps. */
	@Nonnull
	private static JsonNode readConvertedTelemetry(
		@Nonnull Evita evita, @Nonnull GraphQLTester tester, @Nonnull Query query
	) throws IOException {
		return execute(tester, CATALOG, new GraphQLQueryConverter().convert(evita, CATALOG, query)).at(TELEMETRY);
	}

	/** Executes the document against the running catalog endpoint. */
	@Nonnull
	private static JsonNode execute(
		@Nonnull GraphQLTester tester, @Nonnull String catalog, @Nonnull String document
	) throws IOException {
		return MAPPER.readTree(tester.test(catalog).document(document)
			.executeAndExpectOkAndThen().extract().asString());
	}

	/** Runs the equivalent embedded query and reads the explanation recorded by its root. */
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

	/** Requires the record on the root at level one and explicit nulls on all other steps. */
	@Nonnull
	private static JsonNode rootExplanation(@Nonnull JsonNode steps) {
		assertTrue(steps.isArray() && !steps.isEmpty(), steps::toString);
		final JsonNode root = steps.get(0);
		assertEquals(1, root.path("level").intValue());
		final JsonNode record = root.path("explainedEntities");
		assertTrue(record.isObject(), root::toString);
		for (int i = 1; i < steps.size(); i++) {
			assertTrue(steps.get(i).path("explainedEntities").isNull(), steps.get(i)::toString);
		}
		return record;
	}

	/** Compares the complete response against the embedded DTO with the same null handling. */
	@Nonnull
	private static JsonNode assertEmbeddedParity(@Nonnull EntityExplanation embedded, @Nonnull JsonNode steps)
		throws IOException {
		final JsonNode actual = rootExplanation(steps);
		assertSameRecordJson(DTO_MAPPER.valueToTree(EntityExplanationDto.from(embedded)),
			MAPPER.reader().without(READ_NULL_PROPERTIES).readTree(actual.toString()));
		return actual;
	}

	/** Checks the served string as a scale-sensitive decimal. */
	private static void assertStrength(@Nonnull BigDecimal expected, @Nonnull JsonNode actual) {
		assertTrue(actual.isTextual(), actual::toString);
		assertEquals(expected, new BigDecimal(actual.textValue()));
	}

	/** Checks integer list items and the exact options for the combined telemetry parts. */
	private static void assertConvertedSelection(
		@Nonnull String document, @Nonnull List<Integer> keys, boolean withOtherParts
	) {
		final SelectionSet operation = Parser.parse(document).getDefinitionsOfType(OperationDefinition.class)
			.getFirst().getSelectionSet();
		final Field query = selectedField(operation, QUERY);
		final Field extraResults = selectedField(query.getSelectionSet(), "extraResults");
		final Field telemetry = selectedField(extraResults.getSelectionSet(), "queryTelemetry");
		assertEquals(1, telemetry.getArguments().size());
		final Argument requirements = telemetry.getArguments().getFirst();
		assertEquals("requirements", requirements.getName());
		final Map<String, ObjectField> parts = assertInstanceOf(ObjectValue.class, requirements.getValue())
			.getObjectFields().stream().collect(Collectors.toMap(ObjectField::getName, Function.identity()));
		assertEquals(withOtherParts ? Set.of("textMatching", "textRanking", "explainMissingPrimaryKeys")
			: Set.of("explainMissingPrimaryKeys"), parts.keySet());
		final ArrayValue values = assertInstanceOf(ArrayValue.class, parts.get("explainMissingPrimaryKeys").getValue());
		assertEquals(keys, values.getValues().stream()
			.map(value -> assertInstanceOf(IntValue.class, value).getValue().intValueExact()).toList());
		if (withOtherParts) {
			assertTrue(assertInstanceOf(ObjectValue.class, parts.get("textMatching").getValue())
				.getObjectFields().isEmpty());
			assertTrue(assertInstanceOf(BooleanValue.class, parts.get("textRanking").getValue()).isValue());
		}
		assertCompleteRecordSelection(selectedField(telemetry.getSelectionSet(), "explainedEntities"),
			EntityExplanationDescriptor.THIS);
	}

	/** Finds a direct unconditional field and rejects fragments on the path to the record. */
	@Nonnull
	private static Field selectedField(@Nonnull SelectionSet selection, @Nonnull String name) {
		final Field field = directFields(selection).get(name);
		assertNotNull(field, name);
		assertTrue(field.getDirectives().isEmpty(), name);
		assertNull(field.getAlias(), name);
		return field;
	}

	/** Lists direct unique fields, rejecting fragments. */
	@Nonnull
	private static Map<String, Field> directFields(@Nonnull SelectionSet selection) {
		return selection.getSelections().stream().map(node -> assertInstanceOf(Field.class, node))
			.collect(Collectors.toMap(Field::getName, Function.identity()));
	}

	/** Checks that the complete record is selected unconditionally, even when some properties are null. */
	private static void assertCompleteRecordSelection(@Nonnull Field field, @Nonnull ObjectDescriptor descriptor) {
		assertNotNull(field.getSelectionSet(), descriptor.name());
		final Map<String, Field> fields = directFields(field.getSelectionSet());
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

	/** Checks descriptor names and Java component field sets and nullability against the built schema. */
	private static void assertRecordShape(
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
			assertFieldType(
				GraphQLTypeUtil.unwrapNonNull(type), properties.get(name), component.getGenericType(), path
			);
		}
	}

	/** Checks required list items, the nested record types, all enum constants, and the scalar types. */
	private static void assertFieldType(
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
			assertRecordShape(assertInstanceOf(GraphQLObjectType.class, itemType, path),
				assertInstanceOf(ObjectDescriptor.class, reference.typeReference(), path), javaClass);
		} else if (javaClass.isEnum()) {
			final GraphQLEnumType enumType = assertInstanceOf(GraphQLEnumType.class, itemType, path);
			assertEquals(publishedEnumName(javaClass), enumType.getName(), path);
			assertEquals(Arrays.stream(javaClass.getEnumConstants()).map(constant -> ((Enum<?>) constant).name())
				.toList(), enumType.getValues().stream().map(GraphQLEnumValueDefinition::getName).toList(), path);
		} else {
			final GraphQLScalarType expected = switch (javaClass.getName()) {
				case "int", "java.lang.Integer" -> GraphQLInt;
				case "boolean", "java.lang.Boolean" -> GraphQLBoolean;
				case "java.lang.String" -> GraphQLString;
				case "java.math.BigDecimal" -> BIG_DECIMAL;
				default -> throw new AssertionError("Unexpected field type " + javaClass + " at " + path);
			};
			assertSame(expected, itemType, path);
		}
	}
}
