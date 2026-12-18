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

package io.evitadb.externalApi.rest.api.catalog;

import io.evitadb.api.CatalogContract;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.rest.api.catalog.dataApi.model.EntityUnion;
import io.evitadb.externalApi.rest.configuration.RestOptions;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.swagger.v3.oas.models.OpenAPI;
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
import static io.evitadb.test.TestTags.REST;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the built-in schema component names of the REST catalog API. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(REST)
@Tag(SCHEMA)
@DisplayName("REST catalog API type reservations")
class CatalogRestTypeReservationTest {

	/**
	 * Builds OpenAPI without collections and checks the names of all published schema components.
	 *
	 * @param evita engine with the empty test catalog
	 */
	@Test
	@DisplayName("Reserves the built-in REST catalog types as collection names")
	void shouldReserveRestCatalogTypes(@Nonnull Evita evita) {
		final CatalogContract catalog = evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		assertTrue(catalog.getSchema().getEntitySchemas().isEmpty());
		assertCatalogTypeNamesReserved(catalogTypeNames(evita, catalog));
	}

	/**
	 * Checks catalog type names with collection features that register additional components.
	 *
	 * @param evita engine with the test catalog
	 */
	@Test
	@DisplayName("Reserves REST catalog types published for a feature-enabled catalog")
	void shouldReservePopulatedRestCatalogTypes(@Nonnull Evita evita) {
		final Set<String> typeNames = catalogTypeNames(evita, populateReservationCatalog(evita));
		assertTrue(typeNames.containsAll(
			Set.of(LOCALE_ENUM.name(), CURRENCY_ENUM.name(), EntityUnion.THIS.name(), EntityUnion.THIS_LOCALIZED.name())
		), typeNames::toString);
		assertPopulatedCatalogTypeNamesReserved(typeNames);
	}

	/**
	 * Collects the built OpenAPI schema component names.
	 *
	 * @param evita engine hosting the catalog
	 * @param catalog catalog supplying schema definitions
	 * @return published OpenAPI schema component names
	 */
	@Nonnull
	private static Set<String> catalogTypeNames(@Nonnull Evita evita, @Nonnull CatalogContract catalog) {
		final OpenAPI openApi = new CatalogRestBuilder(
			new RestOptions("localhost:5555"), HeaderOptions.builder().build(), evita, catalog
		).build().openApi();
		return new TreeSet<>(openApi.getComponents().getSchemas().keySet());
	}
}
