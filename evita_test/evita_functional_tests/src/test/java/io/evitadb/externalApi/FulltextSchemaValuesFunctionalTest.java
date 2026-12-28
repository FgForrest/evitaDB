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
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.linecorp.armeria.client.ClientFactory;
import com.linecorp.armeria.client.grpc.GrpcClientBuilder;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.parser.DefaultQueryParser;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.PlaceStrength;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.PolicyPlace;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.RankingEntity;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.SourceStrength;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.TextRank;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPreparation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPlace;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.core.Evita;
import io.evitadb.driver.EvitaClient;
import io.evitadb.driver.config.EvitaClientConfiguration;
import io.evitadb.driver.interceptor.ClientSessionInterceptor;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.TestGrpcClientBuilderCreator;
import io.evitadb.externalApi.grpc.generated.GrpcEntitySchema;
import io.evitadb.externalApi.grpc.generated.GrpcEntitySchemaRequest;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.http.ExternalApiServer;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.GraphQLTester;
import io.evitadb.test.tester.RestTester;
import io.evitadb.utils.VersionUtils.SemVer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.externalApi.FulltextMutationFunctionalTestSupport.graphql;
import static io.evitadb.externalApi.FulltextMutationFunctionalTestSupport.json;
import static io.evitadb.externalApi.FulltextSchemaFunctionalTestSupport.read;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.utils.CollectionUtils.createHashSet;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises typed analysis parameters and weights across the real fulltext API surfaces. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(FULLTEXT)
@Tag(SCHEMA)
@DisplayName("Fulltext analyzer parameters and decimal weights")
class FulltextSchemaValuesFunctionalTest {
	private static final String DATA_SET = "FulltextSchemaValues";

	/** Shares one server across tests that use isolated catalogs. */
	@DataSet(value = DATA_SET,
		openWebApi = {RestProvider.CODE, GraphQLProvider.CODE, GrpcProvider.CODE, SystemProvider.CODE},
		readOnly = false, destroyAfterClass = true)
	void setUp() {
	}

	/** Confirms that a real analyzer's array parameter matches the served OpenAPI and Java client read. */
	@Test
	@UseDataSet(DATA_SET)
	@DisplayName("Reads the stop-words resource array through REST and the Java client")
	void shouldReadAnalyzerArrayParameter(
		@Nonnull Evita evita, @Nonnull RestTester rest, @Nonnull EvitaClient client
	) {
		final String catalog = FulltextSchemaFunctionalTestSupport.prepare(evita);
		rest.test(catalog).put("/schema").requestBody("""
			{"mutations":[{"createFulltextAnalyzerSchemaMutation":{
				"name":"filtered","basedOn":"text","allLanguages":{
					"words":[{"stopWords":{"words":["english-stop-words"]}}]
				}
			}}]}
			""").executeAndExpectOkAndThen();

		final JsonNode openApi = read(rest.test(catalog).get("").acceptHeader("application/json")
			.executeAndExpectOkAndThen().extract().asString());
		final JsonNode parameters = openApi.at("/components/schemas/AnalysisStep/properties/parameters");
		assertEquals("object", parameters.path("type").asText());
		// an absent `additionalProperties` and a literal `true` both declare a free-form object
		final JsonNode additionalProperties = parameters.path("additionalProperties");
		assertTrue(additionalProperties.isMissingNode() || BooleanNode.TRUE.equals(additionalProperties),
			() -> "Expected free-form analysis step parameters: " + parameters);
		final JsonNode request = resolveOpenApiReference(openApi,
			openApi.requiredAt("/paths/~1schema/put/requestBody/content/application~1json/schema"));
		final JsonNode mutations = resolveOpenApiReference(openApi, request.requiredAt("/properties/mutations"));
		final JsonNode mutation = resolveOpenApiReference(openApi, mutations.required("items"));
		final JsonNode analyzer = resolveOpenApiReference(openApi,
			mutation.requiredAt("/properties/createFulltextAnalyzerSchemaMutation"));
		final JsonNode phases = resolveOpenApiReference(openApi, analyzer.requiredAt("/properties/allLanguages"));
		final JsonNode steps = resolveOpenApiReference(openApi, phases.requiredAt("/properties/words"));
		final JsonNode wordStep = resolveOpenApiReference(openApi, steps.required("items"));
		final JsonNode stopWords = StreamSupport.stream(wordStep.required("oneOf").spliterator(), false)
			.map(branch -> resolveOpenApiReference(openApi, branch).at("/properties/stopWords"))
			.filter(property -> !property.isMissingNode()).findFirst().orElseThrow();
		final JsonNode words = resolveOpenApiReference(openApi,
			resolveOpenApiReference(openApi, stopWords).requiredAt("/properties/words"));
		assertEquals("array", words.path("type").asText());
		assertEquals("string", resolveOpenApiReference(openApi, words.required("items")).path("type").asText());

		final JsonNode response = read(rest.test(catalog).get("/schema").executeAndExpectOkAndThen()
			.extract().asString()).at("/fulltextAnalyzers/0/allLanguages/words/0");
		assertEquals("stop-words", response.path("step").asText());
		assertEquals(read("{\"words\":[\"english-stop-words\"]}"), response.path("parameters"));
		final AnalysisStep javaStep = client.queryCatalog(catalog, session -> {
			return session.getCatalogSchema().getFulltextAnalyzer("filtered").orElseThrow()
				.getAllLanguages().words().getFirst();
		});
		assertEquals(AnalysisStep.of("stop-words", Map.of("words", new String[]{"english-stop-words"})), javaStep);
	}

	/** Follows local JSON Pointers against the served OpenAPI document. */
	@Nonnull
	private static JsonNode resolveOpenApiReference(@Nonnull JsonNode openApi, @Nonnull JsonNode node) {
		final Set<String> visited = createHashSet(4);
		JsonNode resolved = node;
		while (resolved.has("$ref")) {
			final String reference = resolved.path("$ref").asText();
			assertTrue(reference.startsWith("#/"), () -> "Expected a local OpenAPI reference: " + reference);
			assertTrue(visited.add(reference), () -> "Cyclic OpenAPI reference: " + reference);
			resolved = openApi.requiredAt(URI.create(reference).getFragment());
		}
		return resolved;
	}

	/**
	 * Round-trips both weights through each schema mutation. The gRPC columns are the exact protobuf decimal strings
	 * the server sends; the REST and GraphQL strings are compared numerically and then sent back unchanged as new
	 * places, which must keep the same weights.
	 */
	@ParameterizedTest
	@CsvSource({
		"0.0000001, 10000000, 1e-7, 10000000",
		"10000000, 0.0000001, 10000000, 1e-7",
		"1.2345678901234567890123456789, 9.8765432109876543210987654321, " +
			"1.2345678901234567890123456789, 9.8765432109876543210987654321"
	})
	@UseDataSet(DATA_SET)
	@DisplayName("Preserves attribute and associated data weights through schema mutations and reads")
	void shouldRoundTripSchemaWeights(
		@Nonnull String titleLiteral, @Nonnull String bodyLiteral, @Nonnull String grpcTitle, @Nonnull String grpcBody,
		@Nonnull Evita evita, @Nonnull EvitaClient client, @Nonnull EvitaServer server,
		@Nonnull RestTester rest, @Nonnull GraphQLTester graphQL
	) {
		final String catalog = FulltextSchemaFunctionalTestSupport.prepare(evita);
		final BigDecimal titleWeight = new BigDecimal(titleLiteral);
		final BigDecimal bodyWeight = new BigDecimal(bodyLiteral);
		client.updateCatalog(catalog, session -> {
			applyWeights(session, titleWeight, bodyWeight);
		});
		assertEquals(List.of(titleWeight, bodyWeight), client.queryCatalog(catalog, session -> {
			return weightsOf(session.getEntitySchemaOrThrowException("owner"));
		}));
		final GrpcEntitySchema grpcSchema = readGrpcSchema(catalog, server);
		assertEquals(grpcTitle, grpcSchema.getAttributesOrThrow("title").getSearchWeight().getValueString());
		assertEquals(grpcBody, grpcSchema.getAssociatedDataOrThrow("body").getSearchWeight().getValueString());

		final JsonNode restSchema = read(rest.test(catalog).get("/owner/schema").executeAndExpectOkAndThen()
			.extract().asString());
		final JsonNode restAttribute = restSchema.at("/attributes/title/searchWeight");
		final JsonNode restData = restSchema.at("/associatedData/body/searchWeight");

		final JsonNode graphqlSchema = read(graphQL.test(catalog).urlPathSuffix("/schema").document("""
			{ getCatalogSchema { entitySchemas { owner {
				allAttributes { ... on EntityAttributeSchema { name searchWeight } }
				allAssociatedData { name searchWeight }
			} } } }
			""").executeAndExpectOkAndThen().extract().asString()).at("/data/getCatalogSchema/entitySchemas/owner");
		final JsonNode graphqlAttribute = named(graphqlSchema.path("allAttributes"), "title").path("searchWeight");
		final JsonNode graphqlData = named(graphqlSchema.path("allAssociatedData"), "body").path("searchWeight");
		assertDecimal(titleWeight, restAttribute);
		assertDecimal(bodyWeight, restData);
		assertDecimal(titleWeight, graphqlAttribute);
		assertDecimal(bodyWeight, graphqlData);

		rest.test(catalog).put("/owner/schema").requestBody(json(Map.of("mutations",
			weightInputs(restAttribute.asText(), restData.asText(), "restTitle", "restBody"))))
			.executeAndExpectOkAndThen();
		final List<Map<String, Object>> graphqlInputs =
			weightInputs(graphqlAttribute.asText(), graphqlData.asText(), "graphqlTitle", "graphqlBody");
		graphQL.test(catalog).urlPathSuffix("/schema").document(
			"mutation { updateOwnerSchema(mutations: [" + graphql(graphqlInputs.get(0), "") + "," +
				graphql(graphqlInputs.get(1), "") + "]) { version } }"
		).executeAndExpectOkAndThen();
		evita.queryCatalog(catalog, session -> {
			final EntitySchemaContract schema = session.getEntitySchemaOrThrowException("owner");
			assertEquals(List.of(titleWeight, bodyWeight), weightsOf(schema));
			assertEquals(titleWeight, schema.getAttribute("restTitle").orElseThrow().getSearchWeight());
			assertEquals(bodyWeight, schema.getAssociatedData("restBody").orElseThrow().getSearchWeight());
			assertEquals(titleWeight, schema.getAttribute("graphqlTitle").orElseThrow().getSearchWeight());
			assertEquals(bodyWeight, schema.getAssociatedData("graphqlBody").orElseThrow().getSearchWeight());
			return null;
		});
	}

	/** Picks a GraphQL schema entry by name, so the order or number of the owner's fields cannot change the pick. */
	@Nonnull
	private static JsonNode named(@Nonnull JsonNode entries, @Nonnull String name) {
		return StreamSupport.stream(entries.spliterator(), false)
			.filter(entry -> name.equals(entry.path("name").asText()))
			.findFirst()
			.orElseGet(() -> fail("No `" + name + "` in " + entries));
	}

	/** Checks the decimal string's numeric value across plain and exponent formats. */
	private static void assertDecimal(@Nonnull BigDecimal expected, @Nonnull JsonNode decimal) {
		assertTrue(decimal.isTextual(), decimal::toString);
		assertEquals(0, expected.compareTo(new BigDecimal(decimal.asText())), decimal::toString);
	}

	/** Makes the owner's `title` attribute and `body` associated data searchable with the given schema weights. */
	private static void applyWeights(
		@Nonnull EvitaSessionContract session, @Nonnull BigDecimal titleWeight, @Nonnull BigDecimal bodyWeight
	) {
		session.getEntitySchemaOrThrowException("owner").openForWrite()
			.withAttribute("title", String.class, field -> field.localized().searchable().searchWeight(titleWeight))
			.withAssociatedData("body", String.class,
				field -> field.localized().searchable().searchWeight(bodyWeight))
			.updateVia(session);
	}

	/** Returns the attribute and associated data weights from Java's schema API. */
	@Nonnull
	private static List<BigDecimal> weightsOf(@Nonnull EntitySchemaContract schema) {
		return List.of(schema.getAttribute("title").orElseThrow().getSearchWeight(),
			schema.getAssociatedData("body").orElseThrow().getSearchWeight());
	}

	/** Creates two new places using exactly the decimal strings returned by a successful schema read. */
	@Nonnull
	private static List<Map<String, Object>> weightInputs(
		@Nonnull String attribute, @Nonnull String data, @Nonnull String attributeName, @Nonnull String dataName
	) {
		return List.of(
			Map.of("createAttributeSchemaMutation", Map.of("name", attributeName, "type", "String",
				"localized", true, "searchableInScopes", List.of("LIVE"), "searchWeight", attribute)),
			Map.of("createAssociatedDataSchemaMutation", Map.of("name", dataName, "type", "String",
				"localized", true, "searchableInScopes", List.of("LIVE"), "searchWeight", data))
		);
	}

	/**
	 * Reads the protobuf fields before the Java driver converts them to decimal values. Opens a transport and a
	 * read-only session of its own and closes both before returning.
	 */
	@Nonnull
	private static GrpcEntitySchema readGrpcSchema(@Nonnull String catalog, @Nonnull EvitaServer server) {
		final ExternalApiServer apiServer = server.getExternalApiServer();
		try (final ClientFactory factory = TestGrpcClientBuilderCreator.createClientFactory(apiServer)) {
			final GrpcClientBuilder grpc = TestGrpcClientBuilderCreator.getBuilder(
				new ClientSessionInterceptor(
					EvitaClientConfiguration.builder().build().clientId(), new SemVer(2026, 3)),
				apiServer, factory);
			return FulltextSchemaFunctionalTestSupport.withGrpcSession(grpc, catalog, true,
				session -> session.getEntitySchema(GrpcEntitySchemaRequest.newBuilder().setEntityType("owner").build())
					.getEntitySchema());
		}
	}

	/**
	 * Parses canonical EvitaQL text back into the original weighted query: the query-language leg of the extreme
	 * weights this class sends through the APIs, which needs no server. `TextPlaceWeightsTest` pins the general
	 * contract for decimal weight text.
	 */
	@ParameterizedTest
	@CsvSource({"0.0000001", "10000000"})
	@DisplayName("Round-trips both place weights in EvitaQL plain decimal text")
	void shouldRoundTripWeightQueryText(@Nonnull String literal) {
		final BigDecimal weight = new BigDecimal(literal);
		final Query query = query(collection("owner"),
			orderBy(relevanceText(attributeWeight("title", weight), associatedDataWeight("body", weight))));
		assertEquals("query(collection('owner'),orderBy(relevanceText(attributeWeight('title', " +
			literal + "),associatedDataWeight('body', " + literal + "))))", query.toString());
		assertEquals(query, DefaultQueryParser.getInstance().parseQueryUnsafe(query.toString()));
	}

	/**
	 * Reads numeric ranking weights and their plain text from a query against both schema-weighted places. The last
	 * two columns are the expected telemetry text: it prints the scorer's effective `float` weight from its shortest
	 * string form without an exponent, so `1e-7`, whose float string is `1.0E-7`, renders as `0.00000010`.
	 */
	@ParameterizedTest
	@CsvSource({
		"0.0000001, 10000000, 0.00000010, 10000000",
		"10000000, 0.0000001, 10000000, 0.00000010"
	})
	@UseDataSet(DATA_SET)
	@DisplayName("Preserves ranking weights numerically and renders them as plain decimals in telemetry")
	void shouldRenderRankingWeights(
		@Nonnull String titleLiteral, @Nonnull String bodyLiteral,
		@Nonnull String renderedTitle, @Nonnull String renderedBody, @Nonnull Evita evita
	) {
		final String catalog = FulltextSchemaFunctionalTestSupport.prepare(evita);
		final BigDecimal titleWeight = new BigDecimal(titleLiteral);
		final BigDecimal bodyWeight = new BigDecimal(bodyLiteral);
		final Map<String, BigDecimal> expectedWeights = Map.of("title", titleWeight, "body", bodyWeight);
		evita.updateCatalog(catalog, session -> {
			applyWeights(session, titleWeight, bodyWeight);
			session.upsertEntity(session.createNewEntity("owner", 1)
				.setAttribute("title", Locale.ENGLISH, "quartz").setAssociatedData("body", Locale.ENGLISH, "quartz"));
		});
		final Query query = query(collection("owner"),
			filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz")),
			orderBy(relevanceText()), require(queryTelemetry(textMatching(), textRanking())));
		final QueryTelemetry telemetry = evita.queryCatalog(catalog, session -> {
			return session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
		});
		assertNotNull(telemetry);
		final RankingExplanation ranking = findSortStep(telemetry).getRanking();
		assertNotNull(ranking);
		final List<PolicyPlace> places = ranking.orderings().getFirst().steps().getFirst().policy().places();
		assertEquals(List.of("body", "title"), places.stream().map(PolicyPlace::name).sorted().toList());
		for (final PolicyPlace place : places) {
			assertEquals(WeightOrigin.SCHEMA, place.weightFrom());
			assertEquals(0, expectedWeights.get(place.name()).compareTo(place.weight()), place.name());
		}
		assertRankedPlaces(telemetry, ranking, expectedWeights);
		final String profile = telemetry.toString();
		assertTrue(profile.contains("title ×" + renderedTitle + " (schema)"), profile);
		assertTrue(profile.contains("body (associated data) ×" + renderedBody + " (schema)"), profile);
	}

	/** Returns the sort-and-slice step of the execution phase, which carries the ranking record. */
	@Nonnull
	private static QueryTelemetry findSortStep(@Nonnull QueryTelemetry telemetry) {
		return telemetry.getSteps().stream()
			.filter(step -> step.getOperation() == QueryTelemetry.QueryPhase.EXECUTION).findFirst().orElseThrow()
			.getSteps().stream()
			.filter(step -> step.getOperation() == QueryTelemetry.QueryPhase.EXECUTION_SORT_AND_SLICE)
			.findFirst().orElseThrow();
	}

	/**
	 * Checks that the single ranked entity credits its one text source with exactly the two weighted places, each
	 * resolved through the text matching record to its field kind and carrying its schema weight.
	 */
	private static void assertRankedPlaces(
		@Nonnull QueryTelemetry telemetry, @Nonnull RankingExplanation ranking,
		@Nonnull Map<String, BigDecimal> expectedWeights
	) {
		assertEquals(1, ranking.entities().size());
		final RankingEntity entity = ranking.entities().getFirst();
		assertEquals(1, entity.primaryKey());
		final TextRank rank = entity.text();
		assertNotNull(rank);
		assertEquals(1, rank.strength().sources().size());
		final SourceStrength source = rank.strength().sources().getFirst();
		assertEquals(1, source.sources().size());
		final int sourceId = source.sources().getFirst();
		final TextMatchingExplanation matching = telemetry.getTextMatching();
		assertNotNull(matching);
		final SearchPreparation preparation = matching.searches().stream()
			.filter(search -> search.source() == sourceId).findFirst().orElseThrow().preparation();
		assertNotNull(preparation);
		final Map<String, FulltextFieldKind> expectedKinds = Map.of(
			"title", FulltextFieldKind.ATTRIBUTE, "body", FulltextFieldKind.ASSOCIATED_DATA);
		final List<String> rankedPlaces = new ArrayList<>(2);
		for (final PlaceStrength strength : source.places()) {
			assertNotNull(strength.place());
			final SearchPlace place = preparation.places().stream()
				.filter(candidate -> candidate.place() == strength.place()).findFirst().orElseThrow();
			assertEquals(expectedKinds.get(place.name()), place.kind(), place.name());
			assertEquals(0, expectedWeights.get(place.name()).compareTo(strength.weight()), place.name());
			rankedPlaces.add(place.name());
		}
		assertEquals(List.of("body", "title"), rankedPlaces.stream().sorted().toList());
	}
}
