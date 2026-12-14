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

package io.evitadb.api.functional.indexing;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.CatalogExpressionTriggerRegistry;
import io.evitadb.core.expression.trigger.DependencyType;
import io.evitadb.core.expression.trigger.ExpressionIndexTrigger;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.util.List;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.facetHaving;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.userFilter;
import static io.evitadb.test.TestTags.FACET;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that renaming a collection moves its conditional facet triggers to the new owner type and that the
 * renamed owner's facets still follow changes to the referenced category.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Renaming the owner of a conditionally faceted reference")
@Tag(INDEXING)
@Tag(FACET)
@Tag(SCHEMA)
class FacetedReferenceOwnerRenameTest implements EvitaTestSupport {
	/** The collection owning the conditionally faceted reference, before the rename. */
	private static final String PRODUCT = "product";
	/** The name the owner collection takes. */
	private static final String RENAMED_PRODUCT = "renamedProduct";
	/** The collection the faceted reference targets. */
	private static final String CATEGORY = "category";
	/** The conditionally faceted reference of the owner. */
	private static final String LABELS = "labels";
	/** The category attribute the facet expression reads. */
	private static final String TITLE = "title";
	/** The category title the facet expression accepts. */
	private static final String SHOWN = "SHOWN";

	/**
	 * Renames a populated owner collection, then retitles a category that had satisfied the facet expression.
	 *
	 * @param state the state in which to perform the rename and the subsequent write
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Retitling a category re-evaluates the facet under the new owner name")
	void shouldReevaluateFacetAfterOwnerRename(@Nonnull CatalogState state) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try (Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			evita.defineCatalog(TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, FacetedReferenceOwnerRenameTest::createFacetedOwner);
			if (state == CatalogState.ALIVE) {
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
			}
			assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			assertEquals(List.of(1), findFacetOwners(evita, PRODUCT), "the original owner must be faceted");

			evita.updateCatalog(TEST_CATALOG, session -> {
				assertTrue(session.renameCollection(PRODUCT, RENAMED_PRODUCT));
			});
			assertEquals(
				List.of(1), findFacetOwners(evita, RENAMED_PRODUCT), "the rename must retain facet membership"
			);

			assertDoesNotThrow(() -> evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntity(CATEGORY, 1, entityFetchAllContent())
					.orElseThrow()
					.openForWrite()
					.setAttribute(TITLE, "HIDDEN")
					.upsertVia(session);
			}), "retitling the referenced category must succeed");

			assertAll(
				() -> assertTriggersFollowOwnerName(evita),
				() -> assertEquals(
					List.of(), findFacetOwners(evita, RENAMED_PRODUCT), "the retitle must clear facet membership"
				)
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Defines the two collections and writes a product that is a member of the category facet.
	 *
	 * @param session the warm-up session
	 */
	private static void createFacetedOwner(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(CATEGORY)
			.withoutGeneratedPrimaryKey()
			.withAttribute(TITLE, String.class, attribute -> attribute.filterable().nullable())
			.updateVia(session);
		session.defineEntitySchema(PRODUCT)
			.withoutGeneratedPrimaryKey()
			.withReferenceToEntity(
				LABELS, CATEGORY, Cardinality.ZERO_OR_MORE,
				reference -> reference.indexedForFiltering().faceted().facetedPartially(
					ExpressionFactory.parse("($reference.referencedEntity.attributes['title'] ?? '') == 'SHOWN'")
				)
			)
			.updateVia(session);
		session.createNewEntity(CATEGORY, 1).setAttribute(TITLE, SHOWN).upsertVia(session);
		session.createNewEntity(PRODUCT, 1).setReference(LABELS, 1).upsertVia(session);
	}

	/**
	 * Finds the products that the category facet selects.
	 *
	 * @param evita the running engine
	 * @param ownerType the collection to query
	 * @return primary keys selected by the facet
	 */
	@Nonnull
	private static List<Integer> findFacetOwners(@Nonnull Evita evita, @Nonnull String ownerType) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(
				query(collection(ownerType), filterBy(userFilter(facetHaving(LABELS, entityPrimaryKeyInSet(1))))),
				EntityReferenceContract.class
			).getRecordData().stream().map(EntityReferenceContract::getPrimaryKey).toList();
		});
	}

	/**
	 * Checks that both local and category-dependent triggers target the renamed collection.
	 *
	 * @param evita the running engine
	 */
	private static void assertTriggersFollowOwnerName(@Nonnull Evita evita) {
		final CatalogExpressionTriggerRegistry registry =
			((Catalog) evita.getCatalogInstance(TEST_CATALOG).orElseThrow()).getExpressionTriggerRegistry();
		assertAll(
			() -> assertNull(registry.getLocalTrigger(PRODUCT, LABELS, Scope.LIVE), "the old local trigger remains"),
			() -> assertNotNull(
				registry.getLocalTrigger(RENAMED_PRODUCT, LABELS, Scope.LIVE), "the renamed owner needs a local trigger"
			),
			() -> assertEquals(
				List.of(RENAMED_PRODUCT),
				registry.getTriggersFor(CATEGORY, DependencyType.REFERENCED_ENTITY_ATTRIBUTE)
					.stream().map(ExpressionIndexTrigger::getOwnerEntityType).sorted().toList(),
				"the category trigger must target the renamed owner"
			)
		);
	}
}
