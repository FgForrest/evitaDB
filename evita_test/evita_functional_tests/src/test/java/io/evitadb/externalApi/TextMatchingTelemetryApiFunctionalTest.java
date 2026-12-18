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
import graphql.language.*;
import graphql.parser.Parser;
import graphql.schema.*;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.catalog.dataApi.dto.TextMatchingExplanationDto;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.TextMatchingExplanationDescriptor;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.CatalogDataApiGraphQLSchemaBuilder;
import io.evitadb.externalApi.graphql.configuration.GraphQLOptions;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.rest.api.catalog.CatalogRestBuilder;
import io.evitadb.externalApi.rest.api.resolver.serializer.ObjectJsonSerializer;
import io.evitadb.externalApi.rest.configuration.RestOptions;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.client.query.graphql.GraphQLQueryConverter;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.GraphQLTester;
import io.evitadb.test.tester.RestOpenApiAssertions;
import io.evitadb.test.tester.RestTester;
import io.swagger.v3.oas.models.OpenAPI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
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
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static com.fasterxml.jackson.databind.cfg.JsonNodeFeature.READ_NULL_PROPERTIES;
import static graphql.Scalars.GraphQLInt;
import static io.evitadb.externalApi.TextMatchingTelemetryApiTestSupport.*;
import static io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.PublishedEnumNames.publishedEnumName;
import static io.evitadb.test.TestTags.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the text-matching telemetry returned by the real catalog JSON APIs. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Text-matching telemetry over REST and GraphQL")
class TextMatchingTelemetryApiFunctionalTest {
	/** Searchable catalog shared by the two JSON APIs. */
	private static final String DATA_SET = "TextMatchingTelemetryApi";
	/** Catalog fixture with collection names that resemble reserved telemetry type names. */
	private static final String COLLECTION_NAME_COLLISION_DATA_SET = "TextMatchingCollectionNames";
	/** Plain mapper used to compare the embedded DTO with the response JSON. */
	private static final ObjectMapper MAPPER = new ObjectMapper();
	/** Applies the REST scalar encoding to the embedded record used as the REST comparison oracle. */
	private static final ObjectJsonSerializer REST_SERIALIZER = new ObjectJsonSerializer(MAPPER);
	/** JSON pointer to the GraphQL telemetry step list for the shared article query. */
	private static final String ARTICLE_TELEMETRY = "/data/queryArticle/extraResults/queryTelemetry";

	/**
	 * Builds the shared searchable catalog and its REST and GraphQL schemas.
	 *
	 * @param evita engine serving the catalog
	 * @return the two schemas built for the catalog
	 */
	@DataSet(value = DATA_SET, openWebApi = {RestProvider.CODE, GraphQLProvider.CODE})
	@Nonnull
	DataCarrier setUp(@Nonnull Evita evita) {
		createTextMatchingTelemetryCatalog(evita);
		final OpenAPI openAPI = new CatalogRestBuilder(
			new RestOptions(true, "localhost:5555", null, null, null, "rest", null),
			HeaderOptions.builder().build(),
			evita,
			evita.getCatalogInstance(CATALOG).orElseThrow()
		).build().openApi();
		final GraphQLSchema graphQLSchema = new CatalogDataApiGraphQLSchemaBuilder(
			new GraphQLOptions("localhost:5555"), evita, evita.getCatalogInstance(CATALOG).orElseThrow()
		).build();
		return new DataCarrier("openAPI", openAPI, "graphQLSchema", graphQLSchema);
	}

	/**
	 * Indexes a searchable attribute in both collections whose names resemble reserved schema names.
	 *
	 * @param evita engine serving the catalog
	 */
	@DataSet(value = COLLECTION_NAME_COLLISION_DATA_SET, openWebApi = {RestProvider.CODE, GraphQLProvider.CODE})
	void setUpCollectionNameCollision(@Nonnull Evita evita) {
		evita.defineCatalog(CATALOG);
		evita.updateCatalog(CATALOG, session -> {
			for (final String collection : List.of("textMatchingSearchGroups", "textMatchingTermFates")) {
				session.defineEntitySchema(collection).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
					.withAttribute("name", String.class, attribute -> attribute.localized().searchable())
					.updateVia(session);
				session.upsertEntity(session.createNewEntity(collection, 1)
					.setAttribute("name", Locale.ENGLISH, "amber"));
			}
			session.goLiveAndClose();
		});
	}

	/** Exercises GraphQL text-matching telemetry. */
	@Nested
	@Tag(GRAPHQL)
	@DisplayName("GraphQL")
	class GraphQLTextMatchingCases {

		/**
		 * Requests the record through both collection queries whose names resemble its reserved object and enum.
		 *
		 * @param tester running GraphQL endpoint
		 * @throws IOException if a response cannot be read as JSON
		 */
		@Test
		@UseDataSet(COLLECTION_NAME_COLLISION_DATA_SET)
		@DisplayName("Serves GraphQL text matching for collection names that resemble reserved types")
		void shouldServeGraphQLTextMatchingWhenCollectionNamesMatchTypeNames(@Nonnull GraphQLTester tester)
			throws IOException {
			final String response = tester.test(CATALOG)
				.document("""
					{
						queryTextMatchingSearchGroups(
							filterBy: {entityLocaleEquals: en, textMatches: {text: "amber"}}
						) {
							extraResults {
								queryTelemetry(requirements: {textMatching: {}}) {
									textMatching { searches { text outcome } }
								}
							}
						}
						queryTextMatchingTermFates(
							filterBy: {entityLocaleEquals: en, textMatches: {text: "amber"}}
						) {
							extraResults {
								queryTelemetry(requirements: {textMatching: {}}) {
									textMatching { searches { text outcome } }
								}
							}
						}
					}
					""")
				.executeAndExpectOkAndThen()
				.extract().asString();
			final JsonNode data = MAPPER.readTree(response).path("data");
			for (final String query : List.of("queryTextMatchingSearchGroups", "queryTextMatchingTermFates")) {
				final JsonNode search = data.path(query).at("/extraResults/queryTelemetry/0/textMatching/searches/0");
				assertEquals("amber", search.path("text").textValue(), query);
				assertEquals("PREPARED", search.path("outcome").textValue(), query);
			}
		}

		/**
		 * Compares the entire GraphQL record with the embedded query and checks its position in the flattened profile.
		 *
		 * @param label readable name of the query case
		 * @param query Java query converted for GraphQL and executed directly as the oracle
		 * @param evita embedded query oracle
		 * @param tester running GraphQL endpoint
		 * @throws IOException if the response cannot be read as JSON
		 */
		@ParameterizedTest(name = "{0}")
		@MethodSource("graphQLTextMatchingQueries")
		@UseDataSet(DATA_SET)
		@DisplayName("Returns the complete embedded text-matching record over GraphQL")
		void shouldMatchEmbeddedTextMatchingRecordOverGraphQL(
			@Nonnull String label, @Nonnull Query query, @Nonnull Evita evita, @Nonnull GraphQLTester tester
		) throws IOException {
			final QueryTelemetry telemetry = evita.queryCatalog(CATALOG, session -> {
				return session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
			});
			assertNotNull(telemetry, label);
			final TextMatchingExplanation record = telemetry.getTextMatching();
			final String document = GraphQLQueryConverter.convert(evita, CATALOG, query);
			final Field telemetryField = selectedTelemetryField(document);
			if (query.equals(RICH) || query.equals(EXACT_ONLY)) {
				assertTextMatchingOptions(telemetryField, query.equals(RICH));
			}
			if (query.equals(NOT_ASKED)) {
				assertTrue(telemetryField.getArguments().isEmpty(), label);
				assertFalse(telemetryField.getSelectionSet().getSelectionsOfType(Field.class).stream()
					.anyMatch(field -> field.getName().equals("textMatching")), label);
			} else {
				assertCompleteTextMatchingSelection(
					selectedResponseField(telemetryField.getSelectionSet(), "textMatching"),
					TextMatchingExplanationDescriptor.THIS
				);
			}
			final String selection = query.equals(NOT_ASKED)
				? document.replace("queryTelemetry {", "queryTelemetry { textMatching { searches { text } }")
				: document;
			final String response = tester.test(CATALOG).document(selection)
				.executeAndExpectOkAndThen().extract().asString();
			final JsonNode steps = MAPPER.readTree(response).at(ARTICLE_TELEMETRY);
			assertTrue(steps.isArray() && !steps.isEmpty(), response);
			final JsonNode root = steps.get(0);
			assertEquals(1, root.path("level").intValue(), label);
			for (int i = 1; i < steps.size(); i++) {
				assertTrue(steps.get(i).path("level").intValue() > 1, label);
				assertTrue(steps.get(i).path("textMatching").isNull(), response);
			}
			final JsonNode actual = root.path("textMatching");
			if (query.equals(NOT_ASKED)) {
				assertNull(record, label);
				assertTrue(actual.isNull(), response);
				return;
			}

			assertNotNull(record, label);
			assertTrue(actual.isObject(), response);
			// The shared DTO omits nulls during Jackson serialization. GraphQL includes every selected field.
			final JsonNode comparable = MAPPER.reader().without(READ_NULL_PROPERTIES)
				.readTree(response).at(ARTICLE_TELEMETRY + "/0/textMatching");
			assertSameRecordJson(MAPPER.valueToTree(TextMatchingExplanationDto.from(record)), comparable, true);
			if (query.equals(NO_TEXT)) {
				assertEquals(MAPPER.createArrayNode(), actual.path("searches"), response);
			}
			if (query.equals(EMPTY)) {
				assertEquals("LOCALE_NOT_IN_SCHEMA", actual.at("/searches/0/emptyReason").textValue(), response);
			}
		}

		/**
		 * Supplies all shared text-matching query cases to the GraphQL converter.
		 *
		 * @return the shared queries and readable scenario names
		 */
		@Nonnull
		private static Stream<Arguments> graphQLTextMatchingQueries() {
			return Stream.of(
				Arguments.of("RICH", RICH),
				Arguments.of("EXACT_ONLY", EXACT_ONLY),
				Arguments.of("NOT_ASKED", NOT_ASKED),
				Arguments.of("NO_TEXT", NO_TEXT),
				Arguments.of("EMPTY", EMPTY)
			);
		}

		/**
		 * Proves that the coverage helpers reject selections that would hide part of the record from the oracle.
		 *
		 * @param evita engine whose catalog schema converts the rich query into a GraphQL document
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rejects GraphQL selections that hide part of the text-matching record")
		void shouldRejectSelectionsThatHideTheTextMatchingRecord(@Nonnull Evita evita) {
			final String document = GraphQLQueryConverter.convert(evita, CATALOG, RICH);
			final String conditional = document.replaceFirst("\\bfirstCut\\b", "firstCut @skip(if: true)");
			final Field conditionalTelemetry = selectedTelemetryField(conditional);
			final AssertionError skipped = assertThrows(
				AssertionError.class, () -> assertCompleteTextMatchingSelection(
					selectedResponseField(conditionalTelemetry.getSelectionSet(), "textMatching"),
					TextMatchingExplanationDescriptor.THIS
				), "The coverage check must reject a skipped firstCut"
			);
			assertTrue(skipped.getMessage().contains("TextMatchingBudgetPass.firstCut"), skipped::getMessage);
			final String conditionalPath = document.replaceFirst(
				"\\bextraResults\\b", "extraResults @include(if: false)"
			);
			final AssertionError omitted = assertThrows(AssertionError.class,
				() -> selectedTelemetryField(conditionalPath), "The coverage check must reject a conditional path");
			assertTrue(omitted.getMessage().contains("extraResults must be selected without directives"),
				omitted::getMessage);
			final String fragmentBesideField = document.replaceFirst(
				"\\btextMatching\\s*\\{", "... @skip(if: true) { textMatching { searches { text } } } $0"
			);
			final AssertionError fragment = assertThrows(AssertionError.class, () -> selectedResponseField(
				selectedTelemetryField(fragmentBesideField).getSelectionSet(), "textMatching"
			), "The coverage check must reject a fragment beside the direct record field");
			assertTrue(
				fragment.getMessage().contains("Expected direct fields on the text-matching path to textMatching"),
				fragment::getMessage
			);
		}

		/**
		 * Checks the typed input and every object and enum reachable from the published record.
		 *
		 * @param graphQLSchema catalog data API schema built by the production builder
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Publishes typed text-matching options and the complete response schema")
		void shouldPublishGraphQLTextMatchingSchema(@Nonnull GraphQLSchema graphQLSchema) {
			final GraphQLInputObjectType requirements = graphQLTelemetryRequirements(graphQLSchema);
			final GraphQLInputObjectType textMatching = assertInstanceOf(
				GraphQLInputObjectType.class, requirements.getFieldDefinition("textMatching").getType()
			);
			assertEquals(GraphQLInt, textMatching.getFieldDefinition("expandedTerms").getType());
			assertNull(requirements.getFieldDefinition("expandedTerms"));

			final GraphQLObjectType telemetry = graphQLSchema.getObjectType("QueryTelemetry");
			assertGraphQLTextMatchingObject(
				assertInstanceOf(GraphQLObjectType.class, telemetry.getFieldDefinition("textMatching").getType()),
				TextMatchingExplanationDescriptor.THIS, TextMatchingExplanation.class
			);
			for (final Class<?> nested : TextMatchingExplanation.class.getDeclaredClasses()) {
				assertNull(graphQLSchema.getType(nested.getSimpleName()), nested.getSimpleName());
			}
		}

		/**
		 * Looks up the actual requirements type used by the article telemetry field.
		 *
		 * @param schema catalog data API schema
		 * @return input object accepted by the telemetry field's requirements argument
		 */
		@Nonnull
		private static GraphQLInputObjectType graphQLTelemetryRequirements(@Nonnull GraphQLSchema schema) {
			final GraphQLFieldsContainer query = (GraphQLFieldsContainer) GraphQLTypeUtil.unwrapAll(
				schema.getQueryType().getFieldDefinition("queryArticle").getType()
			);
			final GraphQLFieldsContainer extraResults = (GraphQLFieldsContainer) GraphQLTypeUtil.unwrapAll(
				query.getFieldDefinition("extraResults").getType()
			);
			return assertInstanceOf(GraphQLInputObjectType.class,
				extraResults.getFieldDefinition("queryTelemetry").getArgument("requirements").getType());
		}

		/**
		 * Checks the published name, fields and nullability of a record and walks its nested fields.
		 *
		 * @param type GraphQL object reached from the telemetry field
		 * @param descriptor shared description that supplies the object's public name and references
		 * @param recordType Java record that supplies the expected components and their nullability
		 */
		private static void assertGraphQLTextMatchingObject(
			@Nonnull GraphQLObjectType type, @Nonnull ObjectDescriptor descriptor, @Nonnull Class<?> recordType
		) {
			assertEquals(descriptor.name(), type.getName());
			final RecordComponent[] components = recordType.getRecordComponents();
			final Set<String> expected = Arrays.stream(components)
				.map(RecordComponent::getName).collect(Collectors.toSet());
			final Set<String> actual = type.getFieldDefinitions().stream()
				.map(GraphQLFieldDefinition::getName).collect(Collectors.toSet());
			assertEquals(expected, actual, type.getName());
			final Map<String, PropertyDescriptor> properties = descriptor.staticProperties().stream()
				.collect(Collectors.toMap(PropertyDescriptor::name, property -> property));
			for (final RecordComponent component : components) {
				final String name = component.getName();
				final String path = type.getName() + "." + name;
				final GraphQLType fieldType = type.getFieldDefinition(name).getType();
				assertEquals(!component.isAnnotationPresent(Nullable.class), fieldType instanceof GraphQLNonNull, path);
				assertGraphQLTextMatchingFieldType(fieldType, properties.get(name), component.getGenericType(), path);
			}
		}

		/**
		 * Checks list shape, object names, enum names and constants, and long scalar fields.
		 *
		 * @param type published GraphQL field type including any wrappers
		 * @param property shared definition of the field
		 * @param javaType declared Java type including list elements
		 * @param path GraphQL object and field names shown on assertion failures
		 */
		private static void assertGraphQLTextMatchingFieldType(
			@Nonnull GraphQLType type,
			@Nonnull PropertyDescriptor property,
			@Nonnull Type javaType,
			@Nonnull String path
		) {
			final GraphQLType unwrapped = GraphQLTypeUtil.unwrapNonNull(type);
			final Type valueType;
			if (javaType instanceof ParameterizedType list && list.getRawType() == List.class) {
				final GraphQLList graphQLList = assertInstanceOf(GraphQLList.class, unwrapped, path);
				assertInstanceOf(GraphQLNonNull.class, graphQLList.getWrappedType(), path);
				valueType = list.getActualTypeArguments()[0];
			} else {
				assertFalse(unwrapped instanceof GraphQLList, path);
				valueType = javaType;
			}

			final Class<?> javaClass = assertInstanceOf(Class.class, valueType, path);
			final GraphQLType published = GraphQLTypeUtil.unwrapAll(unwrapped);
			if (javaClass.isRecord()) {
				final TypePropertyDataTypeDescriptor reference =
					assertInstanceOf(TypePropertyDataTypeDescriptor.class, property.type(), path);
				assertGraphQLTextMatchingObject(assertInstanceOf(GraphQLObjectType.class, published, path),
					assertInstanceOf(ObjectDescriptor.class, reference.typeReference(), path), javaClass);
			} else if (javaClass.isEnum()) {
				final GraphQLEnumType enumType = assertInstanceOf(GraphQLEnumType.class, published, path);
				assertEquals(publishedEnumName(javaClass), enumType.getName(), path);
				assertEquals(Arrays.stream(javaClass.getEnumConstants()).map(constant -> ((Enum<?>) constant).name())
					.toList(), enumType.getValues().stream().map(GraphQLEnumValueDefinition::getName).toList(), path);
			} else if (javaClass == Long.class || javaClass == long.class) {
				assertEquals("Long", assertInstanceOf(GraphQLScalarType.class, published, path).getName(), path);
			}
		}

		/**
		 * Verifies defaults, explicit nulls, the exact-only limit and argument variables on a real query.
		 *
		 * @param tester running GraphQL endpoint
		 * @param graphQLSchema catalog schema supplying the variable's input type
		 * @throws IOException if a response cannot be read as JSON
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Resolves literal and variable text-matching options")
		void shouldResolveGraphQLTextMatchingRequestForms(
			@Nonnull GraphQLTester tester, @Nonnull GraphQLSchema graphQLSchema
		) throws IOException {
			final String recordPath = ARTICLE_TELEMETRY + "/0/textMatching";
			final String defaults = tester.test(CATALOG)
				.document(graphQLTextMatchingRequest("", "(requirements: {textMatching: {}})"))
				.executeAndExpectOkAndThen().extract().asString();
			final JsonNode defaultRecord = MAPPER.readTree(defaults).at(recordPath);
			assertEquals("jackets cosst wome", defaultRecord.at("/searches/0/text").textValue(), defaults);

			final String exact = tester.test(CATALOG)
				.document(graphQLTextMatchingRequest("", "(requirements: {textMatching: {expandedTerms: 0}})"))
				.executeAndExpectOkAndThen().extract().asString();
			final JsonNode exactRecord = MAPPER.readTree(exact).at(recordPath);
			final List<JsonNode> rows = exactRecord.at("/searches/0/preparation/words").valueStream()
				.flatMap(word -> word.path("groups").valueStream())
				.flatMap(group -> group.path("expansions").valueStream())
				.toList();
			assertFalse(rows.isEmpty(), exact);
			assertTrue(rows.stream().allMatch(row -> row.path("documents").isTextual()), exact);
			assertTrue(rows.stream().allMatch(row -> "EXACT".equals(row.path("kind").textValue())), exact);
			assertNotEquals(defaultRecord, exactRecord, exact);

			final String nullLimit = tester.test(CATALOG)
				.document(graphQLTextMatchingRequest("", "(requirements: {textMatching: {expandedTerms: null}})"))
				.executeAndExpectOkAndThen().extract().asString();
			assertEquals(defaultRecord, MAPPER.readTree(nullLimit).at(recordPath), nullLimit);

			for (final String argument : List.of("(requirements: {textMatching: null})", "")) {
				final String skipped = tester.test(CATALOG)
					.document(graphQLTextMatchingRequest("", argument))
					.executeAndExpectOkAndThen().extract().asString();
				assertTrue(MAPPER.readTree(skipped).at(recordPath).isNull(), skipped);
			}

			final String type = graphQLTelemetryRequirements(graphQLSchema).getName();
			final String variable = tester.test(CATALOG)
				.document(graphQLTextMatchingRequest("($requirements: " + type + ")", "(requirements: $requirements)"))
				.variable("requirements", Map.of("textMatching", Map.of()))
				.executeAndExpectOkAndThen().extract().asString();
			assertEquals(defaultRecord, MAPPER.readTree(variable).at(recordPath), variable);
		}

		/**
		 * Verifies that GraphQL refuses a Boolean at validation and a negative limit at resolution.
		 *
		 * @param tester running GraphQL endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rejects Boolean text-matching options and a negative listing limit")
		void shouldRejectInvalidGraphQLTextMatchingRequest(@Nonnull GraphQLTester tester) {
			tester.test(CATALOG)
				.document(graphQLTextMatchingRequest("", "(requirements: {textMatching: true})"))
				.executeAndThen()
				.body("errors[0].message", containsString("Validation error (WrongType"));
			tester.test(CATALOG)
				.document(graphQLTextMatchingRequest("", "(requirements: {textMatching: {expandedTerms: -1}})"))
				.executeAndExpectErrorsAndThen()
				.body("errors[0].message", containsString("non-negative limit"));
		}

		/**
		 * Checks that an unknown catalog locale prevents a text-matching request from reaching query execution.
		 *
		 * @param tester running GraphQL endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rejects a locale missing from the catalog before collecting telemetry")
		void shouldRejectTextMatchingWhenLocaleIsOutsideCatalog(@Nonnull GraphQLTester tester) {
			tester.test(CATALOG)
				.document("""
					{
						queryArticle(filterBy: {entityLocaleEquals: fr, textMatches: {text: "amber "}}) {
							extraResults {
								queryTelemetry(requirements: {textMatching: {}}) {
									textMatching { searches { emptyReason } }
								}
							}
						}
					}
					""")
				.executeAndExpectErrorsAndThen()
				.body("errors", hasSize(1))
				.body("errors[0].message", equalTo(
					"Validation error (WrongType@[queryArticle]) : argument 'filterBy.entityLocaleEquals' with value " +
						"'EnumValue{name='fr'}' is not a valid 'CatalogLocale' - Literal value not in allowable " +
						"values for enum 'CatalogLocale' - 'EnumValue{name='fr'}'"
				))
				.body("data", nullValue());
		}

		/**
		 * Checks that equal requirements produce a record under both aliases, including reordered input fields.
		 *
		 * @param tester running GraphQL endpoint
		 * @throws IOException if a response cannot be read as JSON
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Serves the same record for equivalent telemetry aliases regardless of input field order")
		void shouldResolveGraphQLTextMatchingAliases(@Nonnull GraphQLTester tester) throws IOException {
			for (final List<String> options : List.of(
				List.of("{textMatching: {expandedTerms: 1}}", "{textMatching: {expandedTerms: 1}}"),
				List.of("{plan: true, textMatching: {}}", "{textMatching: {}, plan: true}")
			)) {
				final String response = tester.test(CATALOG)
					.document(graphQLTextMatchingAliases(options.getFirst(), options.getLast()))
					.executeAndExpectOkAndThen().extract().asString();
				final JsonNode extra = MAPPER.readTree(response).at("/data/queryArticle/extraResults");
				final JsonNode first = extra.at("/first/0/textMatching");
				assertEquals("jackets cosst wome", first.at("/searches/0/text").textValue(), response);
				assertEquals(first, extra.at("/second/0/textMatching"), response);
			}
		}

		/**
		 * Checks that aliases refuse differing limits, including an omitted limit paired with an explicit default.
		 *
		 * @param tester running GraphQL endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rejects telemetry aliases that spell text-matching options differently")
		void shouldRejectConflictingGraphQLTextMatchingAliases(@Nonnull GraphQLTester tester) {
			for (final List<String> options : List.of(
				List.of("{textMatching: {expandedTerms: 1}}", "{textMatching: {expandedTerms: 2}}"),
				List.of("{textMatching: {}}", "{textMatching: {expandedTerms: 20}}")
			)) {
				tester.test(CATALOG)
					.document(graphQLTextMatchingAliases(options.getFirst(), options.getLast()))
					.executeAndExpectErrorsAndThen()
					.body("errors[0].message", containsString("multiple different"));
			}
		}

		/**
		 * Writes a search with a hand-written selection and the caller's literal or variable requirements.
		 *
		 * @param variables operation variable declaration including parentheses, or empty
		 * @param argument field argument including parentheses, or empty
		 * @return GraphQL query selecting text matching on the telemetry steps
		 */
		@Nonnull
		private static String graphQLTextMatchingRequest(@Nonnull String variables, @Nonnull String argument) {
			return """
				query%s {
					queryArticle(filterBy: {entityLocaleEquals: en, textMatches: {text: "jackets cosst wome"}}) {
						extraResults {
							queryTelemetry%s {
								textMatching {
									searches {
										text
										outcome
										preparation {
											words {
												text
												groups { expansions { term kind documents } omitted { fate count } }
											}
										}
									}
								}
							}
						}
					}
				}
				""".formatted(variables, argument);
		}

		/**
		 * Writes one search with two occurrences of the telemetry selection.
		 *
		 * @param first requirements object for the first alias
		 * @param second requirements object for the second alias
		 * @return GraphQL query selecting both aliased text-matching records
		 */
		@Nonnull
		private static String graphQLTextMatchingAliases(@Nonnull String first, @Nonnull String second) {
			return """
				{
					queryArticle(filterBy: {entityLocaleEquals: en, textMatches: {text: "jackets cosst wome"}}) {
						extraResults {
							first: queryTelemetry(requirements: %s) { textMatching { searches { text outcome } } }
							second: queryTelemetry(requirements: %s) { textMatching { searches { text outcome } } }
						}
					}
				}
				""".formatted(first, second);
		}
	}

	/** Exercises REST text-matching telemetry. */
	@Nested
	@Tag(REST)
	@DisplayName("REST")
	class RestTextMatchingCases {

		/**
		 * Requests the record from both collections through the catalog's registered REST routes.
		 *
		 * @param tester running REST endpoint
		 * @throws IOException if a response cannot be read as JSON
		 */
		@Test
		@UseDataSet(COLLECTION_NAME_COLLISION_DATA_SET)
		@DisplayName("Serves REST text matching for collection names that resemble reserved types")
		void shouldServeTextMatchingWhenCollectionNamesMatchTypeNames(@Nonnull RestTester tester) throws IOException {
			for (final String collection : List.of("textMatchingSearchGroups", "textMatchingTermFates")) {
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
				.anyMatch(group -> "categories".equals(group.path("through").textValue())),
				"Composed categories group");
			assertTrue(preparation.path("words").valueStream()
				.filter(word -> "cosst".equals(word.path("text").textValue()))
				.flatMap(word -> word.path("groups").valueStream())
				.flatMap(group -> group.path("expansions").valueStream())
				.anyMatch(row -> "FUZZY".equals(row.path("kind").textValue())
					&& "cost".equals(row.path("term").textValue())
					&& row.path("distance").equals(MAPPER.getNodeFactory().numberNode(1))
					&& row.path("documents").isTextual()),
				"Fuzzy expansion of cosst to cost at distance one, with a string-encoded document count");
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
			assertSameRecordJson(REST_SERIALIZER.serializeDto(TextMatchingExplanationDto.from(record)), actual);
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
			assertEquals("#/components/schemas/FormulaPlan", telemetry.at("/properties/plan/$ref").textValue());
			assertEquals(
				"#/components/schemas/" + publishedTextMatchingSchemaName(TextMatchingExplanation.class),
				telemetry.at("/properties/textMatching/$ref").textValue()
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
	}

	/**
	 * Parses the converted document and locates the telemetry field on the article query.
	 *
	 * @param document GraphQL document generated from the embedded query
	 * @return the telemetry field in the operation's extra-results selection
	 */
	@Nonnull
	private static Field selectedTelemetryField(@Nonnull String document) {
		final SelectionSet operation = Parser.parse(document).getDefinitionsOfType(OperationDefinition.class)
			.getFirst().getSelectionSet();
		final Field article = selectedResponseField(operation, "queryArticle");
		final Field extraResults = selectedResponseField(article.getSelectionSet(), "extraResults");
		return selectedResponseField(extraResults.getSelectionSet(), "queryTelemetry");
	}

	/**
	 * Finds the single unconditional direct field in a fragment-free selection.
	 *
	 * @param selection nodes selected on the current response object
	 * @param name field that the conversion must select on this object
	 * @return the selected field's syntax node
	 */
	@Nonnull
	private static Field selectedResponseField(@Nonnull SelectionSet selection, @Nonnull String name) {
		final List<Field> fields = selection.getSelections().stream()
			.map(node -> assertInstanceOf(
				Field.class, node, "Expected direct fields on the text-matching path to " + name
			))
			.filter(field -> field.getName().equals(name))
			.toList();
		assertEquals(1, fields.size(), "Expected one direct selection of " + name);
		final Field field = fields.getFirst();
		assertUnconditionalTextMatchingSelection(field, name);
		return field;
	}

	/**
	 * Requires the converter to select a field without GraphQL directives.
	 *
	 * @param field field selected by the converter
	 * @param fieldName name identifying the field in assertion messages
	 */
	private static void assertUnconditionalTextMatchingSelection(@Nonnull Field field, @Nonnull String fieldName) {
		assertEquals(List.of(), field.getDirectives(), fieldName + " must be selected without directives");
	}

	/**
	 * Checks the exact default or exact-only options represented by the parsed telemetry argument.
	 *
	 * @param telemetryField query telemetry selection holding the requirements argument
	 * @param useDefaults whether the embedded query supplies no text-matching option
	 */
	private static void assertTextMatchingOptions(@Nonnull Field telemetryField, boolean useDefaults) {
		final List<Argument> arguments = telemetryField.getArguments();
		assertEquals(1, arguments.size(), "Telemetry arguments");
		final Argument requirements = arguments.getFirst();
		assertEquals("requirements", requirements.getName());
		final ObjectValue parts = assertInstanceOf(ObjectValue.class, requirements.getValue());
		final ObjectField textMatching = parts.getObjectFields().stream()
			.filter(part -> part.getName().equals("textMatching"))
			.findFirst()
			.orElseThrow(() -> new AssertionError("Missing textMatching requirements part"));
		final ObjectValue options = assertInstanceOf(ObjectValue.class, textMatching.getValue());
		if (useDefaults) {
			assertEquals(List.of(), options.getObjectFields(), "Default textMatching options");
		} else {
			assertEquals(1, options.getObjectFields().size(), "Exact-only textMatching options");
			final ObjectField limit = options.getObjectFields().getFirst();
			assertEquals("expandedTerms", limit.getName());
			assertEquals(BigInteger.ZERO, assertInstanceOf(IntValue.class, limit.getValue()).getValue());
		}
	}

	/**
	 * Checks every selected field and recurses into descriptor-backed record objects.
	 *
	 * @param field field whose child selection exposes this record object
	 * @param descriptor shared description of the fields required in this selection
	 */
	private static void assertCompleteTextMatchingSelection(
		@Nonnull Field field, @Nonnull ObjectDescriptor descriptor
	) {
		final SelectionSet selection = field.getSelectionSet();
		assertNotNull(selection, descriptor.name());
		final Map<String, Field> selected = selection.getSelections().stream()
			.map(node -> assertInstanceOf(Field.class, node, descriptor.name()))
			.collect(Collectors.toMap(Field::getName, Function.identity()));
		final Set<String> expected = descriptor.staticProperties().stream()
			.map(PropertyDescriptor::name)
			.collect(Collectors.toSet());
		assertEquals(expected, selected.keySet(), descriptor.name());
		for (final PropertyDescriptor property : descriptor.staticProperties()) {
			final Field child = selected.get(property.name());
			final String fieldName = descriptor.name() + "." + property.name();
			assertUnconditionalTextMatchingSelection(child, fieldName);
			assertNull(child.getAlias(), fieldName);
			if (property.type() instanceof TypePropertyDataTypeDescriptor reference) {
				assertCompleteTextMatchingSelection(
					child, assertInstanceOf(ObjectDescriptor.class, reference.typeReference())
				);
			} else {
				assertNull(child.getSelectionSet(), fieldName);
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
