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

package io.evitadb.api.functional.schema;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.EntityIndexStoragePart;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.evitadb.api.CatalogState.ALIVE;
import static io.evitadb.api.TransactionContract.CommitBehavior.WAIT_FOR_CHANGES_VISIBLE;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.directRelation;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.hierarchyWithinRootSelf;
import static io.evitadb.api.query.QueryConstraints.hierarchyWithinSelf;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.normalizingStep;
import static io.evitadb.test.Entities.CATEGORY;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies that enabling hierarchy publishes the roots of the current entities. */
@DisplayName("Hierarchy schema enablement")
@Tag(ENGINE)
@Tag(SCHEMA)
class HierarchyEnablementFunctionalTest implements EvitaTestSupport {

	/** The isolated storage paths used for the initial open and the reopen. */
	private TestPaths paths;
	/** The engine serving the current catalog. */
	private Evita evita;

	/** Starts an isolated warming-up catalog. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("HierarchyEnablementFunctionalTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/** Closes the engine and deletes its fixture. */
	@AfterEach
	void tearDown() {
		try {
			if (this.evita != null && this.evita.isActive()) {
				this.evita.close();
			}
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/** Covers a writer that changes only the hierarchy schema. */
	@Nested
	@DisplayName("Schema-only enablement")
	class SchemaOnly {

		/** Roots seeded during warm-up survive closing and reopening the engine. */
		@Test
		@DisplayName("should persist roots after closing and reopening a warming-up catalog")
		void shouldPersistRootsWhenWarmUpUpdateOnlyEnablesHierarchy() {
			publishNonHierarchicalCategories();
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(
				TEST_CATALOG, HierarchyEnablementFunctionalTest::enableHierarchy
			);
			reopenCatalog();
			assertPublishedRoots(List.of(1, 3));
		}

		/** A schema-only live commit exposes the roots to a fresh reader and keeps the catalog alive. */
		@Test
		@DisplayName("should publish roots and keep the catalog alive after a schema-only commit")
		void shouldPublishRootsWhenLiveUpdateOnlyEnablesHierarchy() {
			publishNonHierarchicalCategories();
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(
				TEST_CATALOG, EvitaSessionContract::goLiveAndClose
			);
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(
				TEST_CATALOG, HierarchyEnablementFunctionalTest::enableHierarchy, WAIT_FOR_CHANGES_VISIBLE
			);
			assertEquals(
				ALIVE, HierarchyEnablementFunctionalTest.this.evita.getCatalogState(TEST_CATALOG).orElseThrow()
			);
			assertPublishedRoots(List.of(1, 3));
		}

		/** A rejected provider must leave the hierarchy empty in the writer, in memory and on disk. */
		@ParameterizedTest(name = "live catalog: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("should leave no hierarchy roots when a combined schema update is refused")
		void shouldLeaveNoRootsWhenNormalizationProviderIsMissing(boolean live) {
			final HierarchyEnablementFunctionalTest fixture = HierarchyEnablementFunctionalTest.this;
			fixture.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(CATEGORY).withAttribute("code", String.class).updateVia(session);
				session.createNewEntity(CATEGORY, 1).setAttribute("code", "one").upsertVia(session);
			});
			if (live) {
				fixture.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
			}
			final AtomicBoolean hasRootsInWriter = new AtomicBoolean();
			final Runnable update = () -> fixture.evita.updateCatalog(TEST_CATALOG, session -> {
				final InvalidSchemaMutationException refusal = assertThrows(InvalidSchemaMutationException.class,
					() -> session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
						.withHierarchy()
						.withAttribute(
							"code", String.class, attribute -> attribute.normalized(normalizingStep("absent"))
						)
						.updateVia(session));
				assertTrue(refusal.getMessage().contains("absent"), refusal::getMessage);
				assertFalse(session.getEntitySchemaOrThrowException(CATEGORY).isWithHierarchy());
				hasRootsInWriter.set(!categoryCollection().getGlobalIndex().getRootHierarchyNodes().isEmpty());
			}, WAIT_FOR_CHANGES_VISIBLE);
			if (live) {
				assertThrows(RollbackException.class, update::run);
			} else {
				update.run();
			}
			final boolean hasRootsAfterClose = !categoryCollection().getGlobalIndex().getRootHierarchyNodes().isEmpty();
			reopenCatalog();
			final EntityCollection collection = categoryCollection();
			final EntityIndexStoragePart manifest = Objects.requireNonNull(
				collection.getStoragePartPersistenceService().getStoragePart(
					fixture.evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion(),
					collection.getGlobalIndex().getPrimaryKey(), EntityIndexStoragePart.class
				)
			);
			assertAll(
				() -> assertFalse(hasRootsInWriter.get(), "The refused update left roots in the writer"),
				() -> assertFalse(hasRootsAfterClose, "The refused update left roots after the writer closed"),
				() -> assertFalse(manifest.isHierarchyIndex(), "The published manifest declares a hierarchy"),
				() -> assertTrue(collection.getGlobalIndex().getRootHierarchyNodes().isEmpty(),
					"Reopening the catalog restored roots for the refused update")
			);
		}
	}

	/** Covers enabling hierarchy again when the index still has nodes from the first enablement. */
	@Nested
	@DisplayName("Re-enablement")
	class Reenablement {

		/** One writer can enable, disable and re-enable hierarchy on the same populated collection. */
		@ParameterizedTest(name = "live catalog: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("should rebuild roots when hierarchy is toggled within one writer")
		void shouldRebuildRootsWhenToggledWithinOneWriter(boolean live) {
			publishNonHierarchicalCategories();
			if (live) {
				HierarchyEnablementFunctionalTest.this.evita.updateCatalog(
					TEST_CATALOG, EvitaSessionContract::goLiveAndClose
				);
			}
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				enableHierarchy(session);
				disableHierarchy(session);
				enableHierarchy(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			assertPublishedRoots(List.of(1, 3));
		}

		/** Rebuilds the roots after this same live writer has modified a root's child array. */
		@Test
		@DisplayName("should commit rebuilt roots when the same live writer added a child before re-enabling")
		void shouldCommitRebuiltRootsWhenSameLiveWriterAddedChild() {
			publishNonHierarchicalCategories();
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(
				TEST_CATALOG, EvitaSessionContract::goLiveAndClose
			);
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				enableHierarchy(session);
				session.createNewEntity(CATEGORY, 5).setParent(1).upsertVia(session);
				assertEquals(
					List.of(1, 5),
					session.queryList(
						query(
							collection(CATEGORY),
							filterBy(hierarchyWithinSelf(entityPrimaryKeyInSet(1), directRelation()))
						),
						EntityReference.class
					).stream().map(EntityReference::getPrimaryKey).sorted().toList()
				);
				disableHierarchy(session);
				enableHierarchy(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			assertEquals(
				ALIVE, HierarchyEnablementFunctionalTest.this.evita.getCatalogState(TEST_CATALOG).orElseThrow()
			);
			assertPublishedRoots(List.of(1, 3, 5));
		}

		/** A later writer rebuilds roots from the keys left after writes made while hierarchy was off. */
		@ParameterizedTest(name = "live catalog: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("should rebuild roots from the current keys when hierarchy is toggled across writers")
		void shouldRebuildRootsWhenToggledAcrossWriters(boolean live) {
			publishNonHierarchicalCategories();
			if (live) {
				HierarchyEnablementFunctionalTest.this.evita.updateCatalog(
					TEST_CATALOG, EvitaSessionContract::goLiveAndClose
				);
			}
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				enableHierarchy(session);
				session.createNewEntity(CATEGORY, 5).setParent(1).upsertVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			assertPublishedRoots(List.of(1, 3));
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				disableHierarchy(session);
				session.deleteEntity(CATEGORY, 3);
				session.createNewEntity(CATEGORY, 7).upsertVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(
				TEST_CATALOG, HierarchyEnablementFunctionalTest::enableHierarchy, WAIT_FOR_CHANGES_VISIBLE
			);
			assertPublishedRoots(List.of(1, 5, 7));
		}
	}

	/** Covers the other ways a hierarchy starts. */
	@Nested
	@DisplayName("Other enablement paths")
	class Controls {

		/** A defined collection without any entities can enable hierarchy. */
		@Test
		@DisplayName("should enable hierarchy on an empty collection")
		void shouldEnableHierarchyWhenCollectionIsEmpty() {
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(CATEGORY).updateVia(session);
			});
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(
				TEST_CATALOG, HierarchyEnablementFunctionalTest::enableHierarchy
			);
			reopenCatalog();
			assertPublishedRoots(List.of());
		}

		/** An entity write in the enabling writer persists both the old and new roots. */
		@Test
		@DisplayName("should persist roots when the enabling writer also inserts an entity")
		void shouldPersistRootsWhenEnablingWriterInsertsAnEntity() {
			publishNonHierarchicalCategories();
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				enableHierarchy(session);
				session.createNewEntity(CATEGORY, 5).upsertVia(session);
			});
			reopenCatalog();
			assertPublishedRoots(List.of(1, 3, 5));
		}

		/** A collection defined with hierarchy still distinguishes children from roots. */
		@Test
		@DisplayName("should persist roots and exclude children when the schema starts with hierarchy")
		void shouldPersistRootsWhenCollectionStartsWithHierarchy() {
			HierarchyEnablementFunctionalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(CATEGORY).withHierarchy().updateVia(session);
				session.createNewEntity(CATEGORY, 1).upsertVia(session);
				session.createNewEntity(CATEGORY, 3).upsertVia(session);
				session.createNewEntity(CATEGORY, 5).setParent(1).upsertVia(session);
			});
			reopenCatalog();
			assertPublishedRoots(List.of(1, 3));
		}
	}

	/** Publishes a collection containing two entities with hierarchy disabled. */
	private void publishNonHierarchicalCategories() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(CATEGORY).updateVia(session);
			session.createNewEntity(CATEGORY, 1).upsertVia(session);
			session.createNewEntity(CATEGORY, 3).upsertVia(session);
		});
	}

	/** Reopens the same catalog from its published bootstrap. */
	private void reopenCatalog() {
		this.evita.close();
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.waitUntilFullyInitialized();
	}

	/** Gives access to the actual hierarchy even while the schema disables hierarchy queries. */
	@Nonnull
	private EntityCollection categoryCollection() {
		return ((Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG))
			.getCollectionForEntityOrThrowException(CATEGORY);
	}

	/** Turns hierarchy on using only a schema mutation. */
	private static void enableHierarchy(@Nonnull EvitaSessionContract session) {
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite().withHierarchy().updateVia(session);
	}

	/** Turns hierarchy off and verifies the writer sees the disabled schema. */
	private static void disableHierarchy(@Nonnull EvitaSessionContract session) {
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite().withoutHierarchy().updateVia(session);
		assertFalse(session.getEntitySchemaOrThrowException(CATEGORY).isWithHierarchy());
	}

	/** Uses a fresh reader to check the published schema and its exact direct roots. */
	private void assertPublishedRoots(@Nonnull List<Integer> expectedRoots) {
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			assertTrue(session.getEntitySchemaOrThrowException(CATEGORY).isWithHierarchy());
			assertEquals(
				expectedRoots,
				session.queryList(
					query(collection(CATEGORY), filterBy(hierarchyWithinRootSelf(directRelation()))),
					EntityReference.class
				).stream().map(EntityReference::getPrimaryKey).sorted().toList()
			);
		});
	}
}
