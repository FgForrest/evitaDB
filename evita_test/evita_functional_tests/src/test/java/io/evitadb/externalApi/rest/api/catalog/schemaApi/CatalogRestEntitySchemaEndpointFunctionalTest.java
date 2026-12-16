/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.externalApi.rest.api.catalog.schemaApi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.api.CatalogState;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.OrderBehaviour;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.mutation.conflict.GranularConflictPolicy;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;
import io.evitadb.externalApi.api.catalog.model.VersionedDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.*;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.Entities;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.tester.RestOpenApiAssertions;
import io.evitadb.test.tester.RestTester;
import io.evitadb.test.tester.RestTester.Request;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;

import static io.evitadb.externalApi.graphql.api.testSuite.TestDataGenerator.ENTITY_EMPTY;
import static io.evitadb.externalApi.rest.api.testSuite.TestDataGenerator.REST_THOUSAND_PRODUCTS;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.REST;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.utils.ListBuilder.list;
import static io.evitadb.utils.MapBuilder.map;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

/**
 * Functional tests for REST endpoints managing internal evitaDB entity schemas.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 */
@Tag(REST)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(SCHEMA)
class CatalogRestEntitySchemaEndpointFunctionalTest extends CatalogRestSchemaEndpointFunctionalTest {

	private static final String REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE = REST_THOUSAND_PRODUCTS + "forEntitySchemaUpdate";

	@Override
	@DataSet(value = REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE, openWebApi = RestProvider.CODE, readOnly = false, destroyAfterClass = true)
	protected DataCarrier setUp(Evita evita, EvitaServer evitaServer) {
		return super.setUpData(evita, evitaServer, 20, false);
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("round-trips typed normalization for entity and reference attributes")
	void shouldRoundTripAttributeNormalization(boolean reference, RestTester tester) {
		final String attributeName = reference ? "normalizedReferenceCode" : "normalizedEntityCode";
		final String path = reference ? "references.normalizationTags.attributes." : "attributes.";
		if (reference) {
			tester.test(TEST_CATALOG).urlPathSuffix("/empty/schema").httpMethod(Request.METHOD_PUT)
				.requestBody("""
					{"mutations":[{"createReferenceSchemaMutation":{"name":"normalizationTags",
					"referencedEntityType":"tag","referencedEntityTypeManaged":false,
					"referencedGroupTypeManaged":false}}]}
					""")
				.executeAndExpectOkAndThen();
		}
		final String create = """
			{"createAttributeSchemaMutation":{"name":"%s","type":"String",
			"normalization":[{"removeCharacters":{"characters":"- "}},{"trim":true},
			{"lowercase":true},{"asciiFolding":true}]}}
			""".formatted(attributeName);
		final List<Map<String, Object>> expected = List.of(
			Map.of("step", "remove-characters", "parameters", Map.of("characters", "- ")),
			Map.of("step", "trim", "parameters", Map.of()),
			Map.of("step", "lowercase", "parameters", Map.of()),
			Map.of("step", "ascii-folding", "parameters", Map.of())
		);
		tester.test(TEST_CATALOG).urlPathSuffix("/empty/schema").httpMethod(Request.METHOD_PUT)
			.requestBody(wrapNormalizationMutation(reference, create))
			.executeAndExpectOkAndThen().body(path + attributeName + ".normalized", equalTo(expected));
		tester.test(TEST_CATALOG).urlPathSuffix("/empty/schema").httpMethod(Request.METHOD_GET)
			.executeAndExpectOkAndThen().body(path + attributeName + ".normalized", equalTo(expected));

		final String replacement = """
			{"setAttributeSchemaNormalizedMutation":{"name":"%s","normalization":[{"lowercase":true}]}}
			""".formatted(attributeName);
		tester.test(TEST_CATALOG).urlPathSuffix("/empty/schema").httpMethod(Request.METHOD_PUT)
			.requestBody(wrapNormalizationMutation(reference, replacement))
			.executeAndExpectOkAndThen().body(path + attributeName + ".normalized",
				equalTo(List.of(Map.of("step", "lowercase", "parameters", Map.of()))));
		for (final String invalid : List.of(
			"{}", "{\"lowercase\":null}", "{\"lowercase\":false}",
			"{\"lowercase\":true,\"trim\":true}", "{\"removeCharacters\":{}}",
			"{\"removeCharacters\":{\"characters\":4}}"
		)) {
			tester.test(TEST_CATALOG).urlPathSuffix("/empty/schema").httpMethod(Request.METHOD_PUT)
				.requestBody(wrapNormalizationMutation(reference, """
					{"setAttributeSchemaNormalizedMutation":{"name":"%s","normalization":[%s]}}
					""".formatted(attributeName, invalid)))
				.executeAndThen().statusCode(400);
		}
		for (final String withdrawal : List.of("\"normalization\":[]", "")) {
			final String mutation = """
				{"setAttributeSchemaNormalizedMutation":{"name":"%s"%s}}
				""".formatted(attributeName, withdrawal.isEmpty() ? "" : "," + withdrawal);
			tester.test(TEST_CATALOG).urlPathSuffix("/empty/schema").httpMethod(Request.METHOD_PUT)
				.requestBody(wrapNormalizationMutation(reference, mutation))
				.executeAndExpectOkAndThen().body(path + attributeName + ".normalized", equalTo(List.of()));
		}
		tester.test(TEST_CATALOG).urlPathSuffix("/empty/schema").httpMethod(Request.METHOD_PUT)
			.requestBody(wrapNormalizationMutation(reference,
				"{\"removeAttributeSchemaMutation\":{\"name\":\"" + attributeName + "\"}}"))
			.executeAndExpectOkAndThen();
		if (reference) {
			tester.test(TEST_CATALOG).urlPathSuffix("/empty/schema").httpMethod(Request.METHOD_PUT)
				.requestBody("{\"mutations\":[{\"removeReferenceSchemaMutation\":{\"name\":\"normalizationTags\"}}]}")
				.executeAndExpectOkAndThen();
		}
	}

	/**
	 * Wraps an attribute mutation in the reference envelope only for reference-owned attributes.
	 *
	 * @param reference `true` when the attribute belongs to the `normalizationTags` reference, `false` for an entity
	 *     attribute
	 * @param mutation JSON of the attribute schema mutation
	 * @return JSON request body for the schema endpoint
	 */
	@Nonnull
	private static String wrapNormalizationMutation(boolean reference, @Nonnull String mutation) {
		return reference ?
			"{\"mutations\":[{\"modifyReferenceAttributeSchemaMutation\":{\"name\":\"normalizationTags\"," +
				"\"attributeSchemaMutation\":" + mutation + "}}]}" :
			"{\"mutations\":[" + mutation + "]}";
	}

	/** Dataset for the reflected group schema endpoint. */
	private static final String REFLECTED_GROUP_SCHEMA = "restReflectedGroupSchema";
	/** The same schema fixture served by a warming-up catalog. */
	private static final String WARMING_UP_REFLECTED_GROUP_SCHEMA = REFLECTED_GROUP_SCHEMA + "WarmingUp";


	/** Defines a managed group on a source reference and reflects it on the target collection. */
	@DataSet(value = REFLECTED_GROUP_SCHEMA, openWebApi = RestProvider.CODE)
	void setUpReflectedGroupSchema(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema("categoryGroup").updateVia(session);
			session.defineEntitySchema("source")
				.withReferenceToEntity("category", "category", Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().withGroupTypeRelatedToEntity("categoryGroup"))
				.updateVia(session);
			session.defineEntitySchema("category")
				.withReflectedReferenceToEntity("sources", "source", "category")
				.updateVia(session);
		});
	}

	/** Defines the grouped reflection without switching the catalog to transactional mode. */
	@DataSet(
		value = WARMING_UP_REFLECTED_GROUP_SCHEMA,
		expectedCatalogState = CatalogState.WARMING_UP,
		openWebApi = RestProvider.CODE
	)
	void setUpWarmingUpReflectedGroupSchema(@Nonnull Evita evita) {
		setUpReflectedGroupSchema(evita);
	}

	/** Exposes the inherited managed group variants from a warming-up catalog. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(WARMING_UP_REFLECTED_GROUP_SCHEMA)
	@DisplayName("Exposes the inherited managed group name variants during warm-up")
	void shouldExposeReflectedGroupNameVariantsDuringWarmUp(@Nonnull RestTester tester) {
		assertReflectedGroupNameVariants(tester);
	}

	/** Exposes the managed group's canonical name and all name variants on the reflection. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(REFLECTED_GROUP_SCHEMA)
	@DisplayName("Exposes the inherited managed group name variants")
	void shouldExposeReflectedGroupNameVariants(@Nonnull RestTester tester) {
		assertReflectedGroupNameVariants(tester);
	}

	/** Reads the inherited managed group name and variants through the entity schema endpoint. */
	private static void assertReflectedGroupNameVariants(@Nonnull RestTester tester) {
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/category/schema")
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body("references.sources.referencedGroupType", equalTo("categoryGroup"))
			.body("references.sources.referencedGroupTypeManaged", equalTo(true))
			.body("references.sources.groupTypeNameVariants", equalTo(Map.of(
				"camelCase", "categoryGroup", "pascalCase", "CategoryGroup", "snakeCase", "category_group",
				"upperSnakeCase", "CATEGORY_GROUP", "kebabCase", "category-group"
			)));
	}

	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should return full product schema")
	void shouldReturnFullProductSchema(Evita evita, RestTester tester) throws IOException {
		final EntitySchemaContract productSchema = getEntitySchemaFromTestData(evita, Entities.PRODUCT);
		final Map<String, Object> expectedBody = createEntitySchemaDto(evita, productSchema);

		final String route = "/PRODUCT/schema";
		final JsonNode document = RestOpenApiAssertions.fetchDocument(tester, TEST_CATALOG);
		final String response = tester.test(TEST_CATALOG)
			.urlPathSuffix(route)
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body("", equalTo(expectedBody)).extract().asString();
		assertSchemaWithKnownReferenceFields(
			document, route, new ObjectMapper().readTree(response),
			"$.references.", PRODUCT_REFERENCE_FIELDS_WITHOUT_SCHEMA
		);
	}

	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should return error for missing mutations when updating entity schema")
	void shouldReturnErrorForMissingMutationsWhenUpdatingEntitySchema(RestTester tester) {
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("{}")
			.executeAndThen()
			.statusCode(400);
	}

	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should not update entity schema when no mutations")
	void shouldNotUpdateCatalogSchemaWhenNoMutations(Evita evita, RestTester tester) {
		final int initialEntitySchemaVersion = getEntitySchemaVersion(tester, ENTITY_EMPTY);

		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
                {
                    "mutations": []
                }
                """)
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion))
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);
	}

	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should change entity schema itself")
	void shouldChangeEntitySchemaItself(Evita evita, RestTester tester) {
		final int initialEntitySchemaVersion = getEntitySchemaVersion(tester, ENTITY_EMPTY);

		// allow new locales
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"allowLocaleInEntitySchemaMutation": {
								"locales": ["fr", "it"]
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 1))
			.body(EntitySchemaDescriptor.LOCALES.name(), equalTo(List.of("fr", "it")))
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);;

		// revert
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"disallowLocaleInEntitySchemaMutation": {
								"locales": ["fr", "it"]
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 2))
			.body(EntitySchemaDescriptor.LOCALES.name(), equalTo(List.of()))
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);
	}

	/**
	 * Edits an attribute and checks its canonical decimal ranking default in REST output.
	 * @param evita engine supplying the committed schema for comparison
	 * @param tester client sending schema mutations and reading REST responses
	 */
	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should change attribute schema")
	void shouldChangeAttributeSchema(Evita evita, RestTester tester) {
		final int initialEntitySchemaVersion = getEntitySchemaVersion(tester, ENTITY_EMPTY);

		// add new attribute
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"createAttributeSchemaMutation": {
								"name": "mySpecialCode",
								"uniqueInScopes": [
									{
										"scope": "LIVE",
										"uniquenessType": "UNIQUE_WITHIN_COLLECTION"
									}
								],
								"filterableInScopes": ["LIVE"],
								"sortableInScopes": ["LIVE"],
								"localized": false,
								"nullable": false,
								"type": "String",
								"indexedDecimalPlaces": 0
							}
						}
					]
				}
				""")
			.executeAndExpectOkAndThen()
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 1))
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// verify new attribute schema
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_GET)
			.executeAndExpectOkAndThen()
			.body(
				EntitySchemaDescriptor.ATTRIBUTES.name() + ".mySpecialCode",
				equalTo(
					map()
						.e(NamedSchemaDescriptor.NAME.name(), "mySpecialCode")
						.e(NamedSchemaDescriptor.NAME_VARIANTS.name(), map()
							.e(NameVariantsDescriptor.CAMEL_CASE.name(), "mySpecialCode")
							.e(NameVariantsDescriptor.PASCAL_CASE.name(), "MySpecialCode")
							.e(NameVariantsDescriptor.SNAKE_CASE.name(), "my_special_code")
							.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "MY_SPECIAL_CODE")
							.e(NameVariantsDescriptor.KEBAB_CASE.name(), "my-special-code")
							.build())
						.e(AttributeSchemaDescriptor.UNIQUENESS_TYPE.name(), createAttributeUniquenessTypeDto(AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION))
						.e(AttributeSchemaDescriptor.FILTERABLE.name(), list().i(Scope.LIVE.name()))
						.e(AttributeSchemaDescriptor.ACCELERATED.name(), list())
						.e(AttributeSchemaDescriptor.NORMALIZED.name(), list())
						.e(AttributeSchemaDescriptor.SEARCHABLE.name(), list())
						.e(AttributeSchemaDescriptor.ANALYZER.name(), "text")
						.e(AttributeSchemaDescriptor.LENGTH_PIVOT.name(), 25)
						.e(AttributeSchemaDescriptor.SEARCH_WEIGHT.name(), "1")
						.e(AttributeSchemaDescriptor.SORTABLE.name(), list().i(Scope.LIVE.name()))
						.e(AttributeSchemaDescriptor.LOCALIZED.name(), false)
						.e(AttributeSchemaDescriptor.NULLABLE.name(), false)
						.e(EntityAttributeSchemaDescriptor.REPRESENTATIVE.name(), false)
						.e(AttributeSchemaDescriptor.TYPE.name(), String.class.getSimpleName())
						.e(AttributeSchemaDescriptor.INDEXED_DECIMAL_PLACES.name(), 0)
						.e(AttributeSchemaDescriptor.CONFLICT_RESOLUTION_OVERRIDE.name(), ConflictResolutionOverride.INHERITED.name())
						.build()
				)
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// update attribute schema
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"modifyAttributeSchemaDescriptionMutation": {
								"name": "mySpecialCode",
								"description": "desc"
							}
						}
					]
				}
				""")
			.executeAndExpectOkAndThen()
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 2))
			.body(
				EntitySchemaDescriptor.ATTRIBUTES.name() + ".mySpecialCode",
				equalTo(
					map()
						.e(NamedSchemaDescriptor.NAME.name(), "mySpecialCode")
						.e(NamedSchemaDescriptor.NAME_VARIANTS.name(), map()
							.e(NameVariantsDescriptor.CAMEL_CASE.name(), "mySpecialCode")
							.e(NameVariantsDescriptor.PASCAL_CASE.name(), "MySpecialCode")
							.e(NameVariantsDescriptor.SNAKE_CASE.name(), "my_special_code")
							.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "MY_SPECIAL_CODE")
							.e(NameVariantsDescriptor.KEBAB_CASE.name(), "my-special-code")
							.build())
						.e(NamedSchemaDescriptor.DESCRIPTION.name(), "desc")
						.e(AttributeSchemaDescriptor.UNIQUENESS_TYPE.name(), createAttributeUniquenessTypeDto(AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION))
						.e(AttributeSchemaDescriptor.FILTERABLE.name(), list().i(Scope.LIVE.name()))
						.e(AttributeSchemaDescriptor.ACCELERATED.name(), list())
						.e(AttributeSchemaDescriptor.NORMALIZED.name(), list())
						.e(AttributeSchemaDescriptor.SEARCHABLE.name(), list())
						.e(AttributeSchemaDescriptor.ANALYZER.name(), "text")
						.e(AttributeSchemaDescriptor.LENGTH_PIVOT.name(), 25)
						.e(AttributeSchemaDescriptor.SEARCH_WEIGHT.name(), "1")
						.e(AttributeSchemaDescriptor.SORTABLE.name(), list().i(Scope.LIVE.name()))
						.e(AttributeSchemaDescriptor.LOCALIZED.name(), false)
						.e(AttributeSchemaDescriptor.NULLABLE.name(), false)
						.e(EntityAttributeSchemaDescriptor.REPRESENTATIVE.name(), false)
						.e(AttributeSchemaDescriptor.TYPE.name(), String.class.getSimpleName())
						.e(AttributeSchemaDescriptor.INDEXED_DECIMAL_PLACES.name(), 0)
						.e(AttributeSchemaDescriptor.CONFLICT_RESOLUTION_OVERRIDE.name(), ConflictResolutionOverride.INHERITED.name())
						.build()
				)
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// remove attribute
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"removeAttributeSchemaMutation": {
								"name": "mySpecialCode"
							}
						}
					]
				}
				""")
			.executeAndExpectOkAndThen()
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 3))
			.body(EntitySchemaDescriptor.ATTRIBUTES.name() + ".mySpecialCode", nullValue())
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);
	}

	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should change sortable attribute compound schema")
	void shouldChangeSortableAttributeCompoundSchema(Evita evita, RestTester tester) {
		final int initialEntitySchemaVersion = getEntitySchemaVersion(tester, ENTITY_EMPTY);

		// add new sortable attribute compound
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"createSortableAttributeCompoundSchemaMutation": {
								"name": "mySpecialCompound",
								"attributeElements": [
									{
										"attributeName": "code",
										"direction": "ASC",
										"behaviour": "NULLS_LAST"
									},
									{
										"attributeName": "name",
										"direction": "DESC",
										"behaviour": "NULLS_FIRST"
									}
								],
								"indexedInScopes": ["LIVE"]
							}
						}
					]
				}
				""")
			.executeAndExpectOkAndThen()
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 1))
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// verify that the new sortable attribute compound is present
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_GET)
			.executeAndExpectOkAndThen()
			.body(
				SortableAttributeCompoundsSchemaProviderDescriptor.SORTABLE_ATTRIBUTE_COMPOUNDS.name() + ".mySpecialCompound",
				equalTo(
					map()
						.e(NamedSchemaDescriptor.NAME.name(), "mySpecialCompound")
						.e(NamedSchemaDescriptor.NAME_VARIANTS.name(), map()
							.e(NameVariantsDescriptor.CAMEL_CASE.name(), "mySpecialCompound")
							.e(NameVariantsDescriptor.PASCAL_CASE.name(), "MySpecialCompound")
							.e(NameVariantsDescriptor.SNAKE_CASE.name(), "my_special_compound")
							.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "MY_SPECIAL_COMPOUND")
							.e(NameVariantsDescriptor.KEBAB_CASE.name(), "my-special-compound")
							.build())
						.e(SortableAttributeCompoundSchemaDescriptor.ATTRIBUTE_ELEMENTS.name(), List.of(
							map()
								.e(AttributeElementDescriptor.ATTRIBUTE_NAME.name(), "code")
								.e(AttributeElementDescriptor.DIRECTION.name(), OrderDirection.ASC.name())
								.e(AttributeElementDescriptor.BEHAVIOUR.name(), OrderBehaviour.NULLS_LAST.name())
								.build(),
							map()
								.e(AttributeElementDescriptor.ATTRIBUTE_NAME.name(), "name")
								.e(AttributeElementDescriptor.DIRECTION.name(), OrderDirection.DESC.name())
								.e(AttributeElementDescriptor.BEHAVIOUR.name(), OrderBehaviour.NULLS_FIRST.name())
								.build()
							)
						)
						.e(SortableAttributeCompoundSchemaDescriptor.INDEXED.name(), list().i(Scope.LIVE.name()))
						.build()
				)
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// update sortable attribute compound
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"modifySortableAttributeCompoundSchemaDescriptionMutation": {
								"name": "mySpecialCompound",
								"description": "desc"
							}
						}
					]
				}
				""")
			.executeAndExpectOkAndThen()
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 2))
			.body(
				SortableAttributeCompoundsSchemaProviderDescriptor.SORTABLE_ATTRIBUTE_COMPOUNDS.name() + ".mySpecialCompound",
				equalTo(
					map()
						.e(NamedSchemaDescriptor.NAME.name(), "mySpecialCompound")
						.e(NamedSchemaDescriptor.NAME_VARIANTS.name(), map()
							.e(NameVariantsDescriptor.CAMEL_CASE.name(), "mySpecialCompound")
							.e(NameVariantsDescriptor.PASCAL_CASE.name(), "MySpecialCompound")
							.e(NameVariantsDescriptor.SNAKE_CASE.name(), "my_special_compound")
							.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "MY_SPECIAL_COMPOUND")
							.e(NameVariantsDescriptor.KEBAB_CASE.name(), "my-special-compound")
							.build())
						.e(NamedSchemaDescriptor.DESCRIPTION.name(), "desc")
						.e(SortableAttributeCompoundSchemaDescriptor.ATTRIBUTE_ELEMENTS.name(), List.of(
								map()
									.e(AttributeElementDescriptor.ATTRIBUTE_NAME.name(), "code")
									.e(AttributeElementDescriptor.DIRECTION.name(), OrderDirection.ASC.name())
									.e(AttributeElementDescriptor.BEHAVIOUR.name(), OrderBehaviour.NULLS_LAST.name())
									.build(),
								map()
									.e(AttributeElementDescriptor.ATTRIBUTE_NAME.name(), "name")
									.e(AttributeElementDescriptor.DIRECTION.name(), OrderDirection.DESC.name())
									.e(AttributeElementDescriptor.BEHAVIOUR.name(), OrderBehaviour.NULLS_FIRST.name())
									.build()
							)
						)
						.e(SortableAttributeCompoundSchemaDescriptor.INDEXED.name(), list().i(Scope.LIVE.name()))
						.build()
				)
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// remove sortable attribute compound
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"removeSortableAttributeCompoundSchemaMutation": {
								"name": "mySpecialCompound"
							}
						}
					]
				}
				""")
			.executeAndExpectOkAndThen()
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 3))
			.body(
				SortableAttributeCompoundsSchemaProviderDescriptor.SORTABLE_ATTRIBUTE_COMPOUNDS.name() + ".mySpecialCompound",
				nullValue()
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);
	}

	/**
	 * Edits associated data and checks its canonical decimal ranking default in REST output.
	 * @param evita engine supplying the committed schema for comparison
	 * @param tester client sending schema mutations and reading REST responses
	 */
	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should change associated data schema")
	void shouldChangeAssociatedDataSchema(Evita evita, RestTester tester) {
		final int initialEntitySchemaVersion = getEntitySchemaVersion(tester, ENTITY_EMPTY);

		// add new associated data
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"createAssociatedDataSchemaMutation": {
								"name": "mySpecialLabel",
								"type": "String",
								"localized": true,
								"nullable": false
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 1))
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// verify new associated data schema
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body(
				EntitySchemaDescriptor.ASSOCIATED_DATA.name() + ".mySpecialLabel",
				equalTo(
					map()
						.e(NamedSchemaDescriptor.NAME.name(), "mySpecialLabel")
						.e(NamedSchemaDescriptor.NAME_VARIANTS.name(), map()
							.e(NameVariantsDescriptor.CAMEL_CASE.name(), "mySpecialLabel")
							.e(NameVariantsDescriptor.PASCAL_CASE.name(), "MySpecialLabel")
							.e(NameVariantsDescriptor.SNAKE_CASE.name(), "my_special_label")
							.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "MY_SPECIAL_LABEL")
							.e(NameVariantsDescriptor.KEBAB_CASE.name(), "my-special-label")
							.build())
						.e(AssociatedDataSchemaDescriptor.TYPE.name(), String.class.getSimpleName())
						.e(AssociatedDataSchemaDescriptor.LOCALIZED.name(), true)
						.e(AssociatedDataSchemaDescriptor.NULLABLE.name(), false)
						.e(AssociatedDataSchemaDescriptor.SEARCHABLE.name(), list())
						.e(AssociatedDataSchemaDescriptor.ANALYZER.name(), "text")
						.e(AssociatedDataSchemaDescriptor.LENGTH_PIVOT.name(), 25)
						.e(AssociatedDataSchemaDescriptor.SEARCH_WEIGHT.name(), "1")
						.e(AssociatedDataSchemaDescriptor.CONFLICT_RESOLUTION_OVERRIDE.name(), ConflictResolutionOverride.INHERITED.name())
						.build()
				)
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// update associated data schema
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"modifyAssociatedDataSchemaDescriptionMutation": {
								"name": "mySpecialLabel",
								"description": "desc"
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 2))
			.body(
				EntitySchemaDescriptor.ASSOCIATED_DATA.name() + ".mySpecialLabel",
				equalTo(
					map()
						.e(NamedSchemaDescriptor.NAME.name(), "mySpecialLabel")
						.e(NamedSchemaDescriptor.NAME_VARIANTS.name(), map()
							.e(NameVariantsDescriptor.CAMEL_CASE.name(), "mySpecialLabel")
							.e(NameVariantsDescriptor.PASCAL_CASE.name(), "MySpecialLabel")
							.e(NameVariantsDescriptor.SNAKE_CASE.name(), "my_special_label")
							.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "MY_SPECIAL_LABEL")
							.e(NameVariantsDescriptor.KEBAB_CASE.name(), "my-special-label")
							.build())
						.e(NamedSchemaDescriptor.DESCRIPTION.name(), "desc")
						.e(AssociatedDataSchemaDescriptor.TYPE.name(), String.class.getSimpleName())
						.e(AssociatedDataSchemaDescriptor.LOCALIZED.name(), true)
						.e(AssociatedDataSchemaDescriptor.NULLABLE.name(), false)
						.e(AssociatedDataSchemaDescriptor.SEARCHABLE.name(), list())
						.e(AssociatedDataSchemaDescriptor.ANALYZER.name(), "text")
						.e(AssociatedDataSchemaDescriptor.LENGTH_PIVOT.name(), 25)
						.e(AssociatedDataSchemaDescriptor.SEARCH_WEIGHT.name(), "1")
						.e(AssociatedDataSchemaDescriptor.CONFLICT_RESOLUTION_OVERRIDE.name(), ConflictResolutionOverride.INHERITED.name())
						.build()
				)
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// remove associated data
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"removeAssociatedDataSchemaMutation": {
								"name": "mySpecialLabel"
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 3))
			.body(EntitySchemaDescriptor.ASSOCIATED_DATA.name() + ".mySpecialLabel", nullValue())
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);
	}

	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should change reference schema")
	void shouldChangeReferenceSchema(Evita evita, RestTester tester) {
		final int initialEntitySchemaVersion = getEntitySchemaVersion(tester, ENTITY_EMPTY);

		// add new reference
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"createReferenceSchemaMutation": {
								"name": "mySpecialTags",
								"referencedEntityType": "tag",
								"referencedEntityTypeManaged": false,
								"referencedGroupTypeManaged": false,
								"indexedInScopes": [
									{
										"scope": "LIVE",
										"indexType": "FOR_FILTERING"
									}
								],
								"facetedInScopes": ["LIVE"]
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 1))
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// verify new reference schema
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 1))
			.body(
				EntitySchemaDescriptor.REFERENCES.name() + ".mySpecialTags",
				equalTo(
					map()
						.e(NamedSchemaDescriptor.NAME.name(), "mySpecialTags")
						.e(NamedSchemaDescriptor.NAME_VARIANTS.name(), map()
							.e(NameVariantsDescriptor.CAMEL_CASE.name(), "mySpecialTags")
							.e(NameVariantsDescriptor.PASCAL_CASE.name(), "MySpecialTags")
							.e(NameVariantsDescriptor.SNAKE_CASE.name(), "my_special_tags")
							.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "MY_SPECIAL_TAGS")
							.e(NameVariantsDescriptor.KEBAB_CASE.name(), "my-special-tags"))
						.e(ReferenceSchemaDescriptor.CARDINALITY.name(), Cardinality.ZERO_OR_MORE.name())
						.e(ReferenceSchemaDescriptor.REFERENCED_ENTITY_TYPE.name(), "tag")
						.e(ReferenceSchemaDescriptor.ENTITY_TYPE_NAME_VARIANTS.name(), map()
							.e(NameVariantsDescriptor.CAMEL_CASE.name(), "tag")
							.e(NameVariantsDescriptor.PASCAL_CASE.name(), "Tag")
							.e(NameVariantsDescriptor.SNAKE_CASE.name(), "tag")
							.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "TAG")
							.e(NameVariantsDescriptor.KEBAB_CASE.name(), "tag"))
						.e(ReferenceSchemaDescriptor.REFERENCED_ENTITY_TYPE_MANAGED.name(), false)

						.e(ReferenceSchemaDescriptor.REFERENCED_GROUP_TYPE_MANAGED.name(), false)
						.e(
							ReferenceSchemaDescriptor.INDEXED.name(),
							createReferenceIndexTypeDto(getEntitySchemaFromTestData(evita, ENTITY_EMPTY).getReference("mySpecialTags").orElseThrow())
						)
						.e(
							ReferenceSchemaDescriptor.INDEXED_COMPONENTS.name(),
							createReferenceIndexedComponentsDto(getEntitySchemaFromTestData(evita, ENTITY_EMPTY).getReference("mySpecialTags").orElseThrow())
						)
						.e(ReferenceSchemaDescriptor.FACETED.name(), list().i(Scope.LIVE.name()))
						.e(ReferenceSchemaDescriptor.FACETED_PARTIALLY.name(), list())
						.e(ReferenceSchemaDescriptor.BUCKETED.name(), list())
						.e(ReferenceSchemaDescriptor.BUCKETED_PARTIALLY.name(), list())
						.e(ReferenceSchemaDescriptor.SEARCHABLE_THROUGH.name(), list())
						.e(ReferenceSchemaDescriptor.SEARCHABLE_THROUGH_WEIGHT.name(), "0.5")
						.e(ReferenceSchemaDescriptor.CONFLICT_RESOLUTION_OVERRIDE.name(), ConflictResolutionOverride.INHERITED.name())
						.e(ReferenceSchemaDescriptor.ATTRIBUTES.name(), map())
						.e(SortableAttributeCompoundsSchemaProviderDescriptor.SORTABLE_ATTRIBUTE_COMPOUNDS.name(), map())
						.build()
				)
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// update reference schema
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"modifyReferenceAttributeSchemaMutation": {
								"name": "mySpecialTags",
								"attributeSchemaMutation": {
									"createAttributeSchemaMutation": {
										"name": "mySpecialCode",
										"unique": false,
										"filterableInScopes": ["LIVE"],
										"sortableInScopes": [],
										"localized": false,
										"nullable": false,
										"type": "String",
										"indexedDecimalPlaces": 0
									}
								}
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 2))
			.body(
				EntitySchemaDescriptor.REFERENCES.name() + ".mySpecialTags." + ReferenceSchemaDescriptor.ATTRIBUTES.name() + ".mySpecialCode",
				notNullValue()
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// remove reference
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"removeReferenceSchemaMutation": {
								"name": "mySpecialTags"
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 3))
			.body(EntitySchemaDescriptor.REFERENCES.name() + ".mySpecialTags", nullValue())
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);
	}


	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should change reference schema with bucketed histogram")
	void shouldChangeReferenceSchemaWithBucketedHistogram(Evita evita, RestTester tester) throws IOException {
		// create reference with numeric filterable attribute for bucketed histogram
		createBucketedReferenceWithAttribute(tester);
		final int refCreatedVersion = getEntitySchemaVersion(tester, ENTITY_EMPTY);

		// set bucketed config with valid valueExpression referencing the attribute
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"setReferenceSchemaBucketedMutation": {
								"name": "myBucketedRef",
								"bucketedInScopes": [
									{
										"scope": "LIVE",
										"nameOfTheIndex": "priceHistogram",
										"valueExpression": "$reference.attributes['quantity']"
									}
								],
								"bucketedPartiallyInScopes": [
									{
										"scope": "LIVE",
										"expression": "1 > 0"
									}
								]
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(refCreatedVersion + 1))
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// verify the bucketed reference schema with valueExpression and bucketedPartially
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body(
				EntitySchemaDescriptor.REFERENCES.name() + ".myBucketedRef."
					+ ReferenceSchemaDescriptor.BUCKETED.name(),
				equalTo(
					list().i(
						map()
							.e(ScopedDataDescriptor.SCOPE.name(), Scope.LIVE.name())
							.e(ScopedHistogramIndexDefinitionDescriptor.NAME_OF_THE_INDEX.name(), "priceHistogram")
							.e(ScopedHistogramIndexDefinitionDescriptor.NAME_VARIANTS.name(), map()
								.e(NameVariantsDescriptor.CAMEL_CASE.name(), "priceHistogram")
								.e(NameVariantsDescriptor.PASCAL_CASE.name(), "PriceHistogram")
								.e(NameVariantsDescriptor.SNAKE_CASE.name(), "price_histogram")
								.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "PRICE_HISTOGRAM")
								.e(NameVariantsDescriptor.KEBAB_CASE.name(), "price-histogram")
								.build())
							.e(ScopedHistogramIndexDefinitionDescriptor.VALUE_EXPRESSION.name(), "$reference.attributes['quantity']")
							.build()
					).build()
				)
			)
			.body(
				EntitySchemaDescriptor.REFERENCES.name() + ".myBucketedRef."
					+ ReferenceSchemaDescriptor.BUCKETED_PARTIALLY.name(),
				equalTo(
					list().i(
						map()
							.e(ScopedDataDescriptor.SCOPE.name(), Scope.LIVE.name())
							.e(ScopedBucketedPartiallyDescriptor.EXPRESSION.name(), "1 > 0")
							.build()
					).build()
				)
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// update bucketed config with null valueExpression and remove bucketedPartially
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"setReferenceSchemaBucketedMutation": {
								"name": "myBucketedRef",
								"bucketedInScopes": [
									{
										"scope": "LIVE",
										"nameOfTheIndex": "countHistogram"
									}
								],
								"bucketedPartiallyInScopes": []
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(refCreatedVersion + 2))
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);

		// Verify updated bucketed config against the endpoint schema.
		final String response = tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body(
				EntitySchemaDescriptor.REFERENCES.name() + ".myBucketedRef."
					+ ReferenceSchemaDescriptor.BUCKETED.name(),
				equalTo(
					list().i(
						map()
							.e(ScopedDataDescriptor.SCOPE.name(), Scope.LIVE.name())
							.e(ScopedHistogramIndexDefinitionDescriptor.NAME_OF_THE_INDEX.name(), "countHistogram")
							.e(ScopedHistogramIndexDefinitionDescriptor.NAME_VARIANTS.name(), map()
								.e(NameVariantsDescriptor.CAMEL_CASE.name(), "countHistogram")
								.e(NameVariantsDescriptor.PASCAL_CASE.name(), "CountHistogram")
								.e(NameVariantsDescriptor.SNAKE_CASE.name(), "count_histogram")
								.e(NameVariantsDescriptor.UPPER_SNAKE_CASE.name(), "COUNT_HISTOGRAM")
								.e(NameVariantsDescriptor.KEBAB_CASE.name(), "count-histogram")
								.build())
							.build()
					).build()
				)
			)
			.body(
				EntitySchemaDescriptor.REFERENCES.name() + ".myBucketedRef."
					+ ReferenceSchemaDescriptor.BUCKETED_PARTIALLY.name(),
				equalTo(List.of())
			)
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			).extract().asString();
		final JsonNode document = await().atMost(Duration.ofSeconds(30)).until(
			() -> RestOpenApiAssertions.fetchDocument(tester, TEST_CATALOG),
			schema -> schema.at("/components/schemas/EmptyReferenceSchemas/properties/myBucketedRef").isObject()
		);
		assertSchemaWithKnownReferenceFields(
			document, "/empty/schema", new ObjectMapper().readTree(response),
			"$.references.", List.of(
				"conflictReference.attributes", "conflictReference.sortableAttributeCompounds",
				"myBucketedRef.sortableAttributeCompounds"
			)
		);

		// clean up: remove the reference
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"removeReferenceSchemaMutation": {
								"name": "myBucketedRef"
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200)
			.body(VersionedDescriptor.VERSION.name(), equalTo(refCreatedVersion + 3))
			.body(EntitySchemaDescriptor.REFERENCES.name() + ".myBucketedRef", nullValue())
			.body(
				"",
				equalTo(
					createEntitySchemaDto(evita, getEntitySchemaFromTestData(evita, ENTITY_EMPTY))
				)
			);
	}


	/**
	 * Creates a reference "myBucketedRef" to "tag" with a numeric filterable attribute "quantity"
	 * so that bucketed histogram expressions can reference it.
	 */
	private static void createBucketedReferenceWithAttribute(@Nonnull RestTester tester) {
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"createReferenceSchemaMutation": {
								"name": "myBucketedRef",
								"referencedEntityType": "tag",
								"referencedEntityTypeManaged": false,
								"referencedGroupTypeManaged": false,
								"indexedInScopes": [
									{
										"scope": "LIVE",
										"indexType": "FOR_FILTERING"
									}
								]
							}
						},
						{
							"modifyReferenceAttributeSchemaMutation": {
								"name": "myBucketedRef",
								"attributeSchemaMutation": {
									"createAttributeSchemaMutation": {
										"name": "quantity",
										"uniqueInScopes": [
											{
												"scope": "LIVE",
												"uniquenessType": "NOT_UNIQUE"
											}
										],
										"filterableInScopes": ["LIVE"],
										"sortableInScopes": [],
										"localized": false,
										"nullable": true,
										"type": "Integer",
										"indexedDecimalPlaces": 0
									}
								}
							}
						}
					]
				}
				""")
			.executeAndThen()
			.statusCode(200);
	}

	@Test
	@UseDataSet(REST_THOUSAND_PRODUCTS_FOR_SCHEMA_UPDATE)
	@DisplayName("Should change conflict resolution of entity schema and attribute override")
	void shouldChangeConflictResolutionOfEntitySchema(Evita evita, RestTester tester) {
		final int initialEntitySchemaVersion = getEntitySchemaVersion(tester, ENTITY_EMPTY);

		// create an attribute, a reference and an associated data we can attach non-default overrides to
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"createAttributeSchemaMutation": {
								"name": "conflictAttribute",
								"type": "String",
								"indexedDecimalPlaces": 0
							}
						},
						{
							"createReferenceSchemaMutation": {
								"name": "conflictReference",
								"referencedEntityType": "tag",
								"referencedEntityTypeManaged": false,
								"referencedGroupTypeManaged": false
							}
						},
						{
							"createAssociatedDataSchemaMutation": {
								"name": "conflictLabel",
								"type": "String",
								"localized": false,
								"nullable": false
							}
						}
					]
				}
				""")
			.executeAndExpectOkAndThen()
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 3));

		// set a non-default entity-level conflict resolution and non-default overrides on all three elements
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"mutations": [
						{
							"modifyEntitySchemaConflictResolutionMutation": {
								"conflictResolution": {
									"policy": "ENTITY",
									"granularity": ["ENTITY_ATTRIBUTE"]
								}
							}
						},
						{
							"setAttributeSchemaConflictResolutionOverrideMutation": {
								"name": "conflictAttribute",
								"conflictResolutionOverride": "GRANULAR"
							}
						},
						{
							"setReferenceSchemaConflictResolutionOverrideMutation": {
								"name": "conflictReference",
								"conflictResolutionOverride": "GRANULAR"
							}
						},
						{
							"setAssociatedDataSchemaConflictResolutionOverrideMutation": {
								"name": "conflictLabel",
								"conflictResolutionOverride": "GRANULAR"
							}
						}
					]
				}
				""")
			.executeAndExpectOkAndThen()
			.body(VersionedDescriptor.VERSION.name(), equalTo(initialEntitySchemaVersion + 7));

		// read the schema back and assert the non-default values survived the hand-written serialization
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/empty/schema")
			.httpMethod(Request.METHOD_GET)
			.executeAndExpectOkAndThen()
			.body(
				EntitySchemaDescriptor.CONFLICT_RESOLUTION.name(),
				equalTo(
					map()
						.e(ConflictResolutionDescriptor.POLICY.name(), ConflictPolicy.ENTITY.name())
						.e(
							ConflictResolutionDescriptor.GRANULARITY.name(),
							List.of(GranularConflictPolicy.ENTITY_ATTRIBUTE.name())
						)
						.build()
				)
			)
			.body(
				EntitySchemaDescriptor.ATTRIBUTES.name() + ".conflictAttribute." + AttributeSchemaDescriptor.CONFLICT_RESOLUTION_OVERRIDE.name(),
				equalTo(ConflictResolutionOverride.GRANULAR.name())
			)
			.body(
				EntitySchemaDescriptor.REFERENCES.name() + ".conflictReference." + ReferenceSchemaDescriptor.CONFLICT_RESOLUTION_OVERRIDE.name(),
				equalTo(ConflictResolutionOverride.GRANULAR.name())
			)
			.body(
				EntitySchemaDescriptor.ASSOCIATED_DATA.name() + ".conflictLabel." + AssociatedDataSchemaDescriptor.CONFLICT_RESOLUTION_OVERRIDE.name(),
				equalTo(ConflictResolutionOverride.GRANULAR.name())
			);
	}

	private static int getEntitySchemaVersion(@Nonnull RestTester tester, @Nonnull String entityType) {
		return tester.test(TEST_CATALOG)
			.urlPathSuffix("/" + entityType + "/schema")
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.extract()
			.jsonPath()
			.get(VersionedDescriptor.VERSION.name());
	}
}
