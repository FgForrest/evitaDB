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

package io.evitadb.externalApi.graphql.api.catalog.dataApi;

import graphql.schema.GraphQLSchema;
import graphql.schema.idl.ScalarInfo;
import io.evitadb.api.CatalogContract;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.graphql.api.catalog.schemaApi.CatalogSchemaApiGraphQLSchemaBuilder;
import io.evitadb.externalApi.graphql.configuration.GraphQLOptions;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.TreeSet;

import static io.evitadb.externalApi.CatalogTypeReservationTestSupport.assertCatalogTypeNamesReserved;
import static io.evitadb.externalApi.CatalogTypeReservationTestSupport.assertPopulatedCatalogTypeNamesReserved;
import static io.evitadb.externalApi.CatalogTypeReservationTestSupport.populateReservationCatalog;
import static io.evitadb.externalApi.api.catalog.dataApi.model.CatalogDataApiRootDescriptor.CURRENCY_ENUM;
import static io.evitadb.externalApi.api.catalog.dataApi.model.CatalogDataApiRootDescriptor.LOCALE_ENUM;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the built-in type names of the data and schema GraphQL APIs. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(GRAPHQL)
@Tag(SCHEMA)
@DisplayName("GraphQL catalog API type reservations")
class CatalogGraphQLTypeReservationTest {

	/**
	 * Builds both APIs without collections and checks the names of all catalog types they register.
	 *
	 * @param evita engine with the empty test catalog
	 */
	@Test
	@DisplayName("Reserves the built-in GraphQL catalog types as collection names")
	void shouldReserveGraphQLCatalogTypes(@Nonnull Evita evita) {
		final CatalogContract catalog = evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		assertTrue(catalog.getSchema().getEntitySchemas().isEmpty());
		assertCatalogTypeNamesReserved(catalogTypeNames(evita, catalog));
	}

	/**
	 * Checks catalog type names with collection features that register additional types.
	 *
	 * @param evita engine with the test catalog
	 */
	@Test
	@DisplayName("Reserves GraphQL catalog types published for a feature-enabled catalog")
	void shouldReservePopulatedGraphQLCatalogTypes(@Nonnull Evita evita) {
		final Set<String> typeNames = catalogTypeNames(evita, populateReservationCatalog(evita));
		assertTrue(typeNames.containsAll(Set.of(LOCALE_ENUM.name(), CURRENCY_ENUM.name())), typeNames::toString);
		assertPopulatedCatalogTypeNamesReserved(typeNames);
	}

	/**
	 * Collects the built type names of both catalog GraphQL schemas.
	 *
	 * @param evita engine hosting the catalog
	 * @param catalog catalog supplying schema definitions
	 * @return all registered GraphQL types except specified scalars and introspection
	 */
	@Nonnull
	private static Set<String> catalogTypeNames(@Nonnull Evita evita, @Nonnull CatalogContract catalog) {
		final GraphQLOptions options = new GraphQLOptions("localhost:5555");
		final GraphQLSchema data = new CatalogDataApiGraphQLSchemaBuilder(options, evita, catalog).build();
		final GraphQLSchema schema = new CatalogSchemaApiGraphQLSchemaBuilder(options, evita, catalog).build();
		final Set<String> typeNames = new TreeSet<>(data.getTypeMap().keySet());
		typeNames.addAll(schema.getTypeMap().keySet());
		typeNames.removeIf(name -> name.startsWith("__") || ScalarInfo.isGraphqlSpecifiedScalar(name));
		return typeNames;
	}
}
