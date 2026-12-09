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
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.core.Evita;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that a referencing collection retains its renamed target across a clean engine restart.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Restart after renaming a referenced collection")
@Tag(INDEXING)
@Tag(REFERENCE)
@Tag(SCHEMA)
@Tag(HISTOGRAM)
class ReferencedCollectionRenameRestartTest implements EvitaTestSupport {
	private static final String PRODUCT = "product";
	private static final String CATEGORY = "category";
	private static final String LABEL = "label";
	private static final String WEIGHT = "weight";
	private static final String UNRELATED = "unrelated";

	/** The publication path used for the rename. */
	private enum RenameMode {
		WARM_UP, LIVE, REPLAY
	}

	/**
	 * Whether the product reference has a histogram that reads the referenced entity.
	 */
	private enum ReferenceSchemaShape {
		/** An ordinary reference indexed for filtering. */
		PLAIN,
		/** A reference bucketed by the referenced entity's weight. */
		HISTOGRAM
	}

	/**
	 * Checks that the product reference points to the new target before and after restarting.
	 *
	 * @param state the catalog state at the time of the rename
	 * @param shape the schema of the referencing collection
	 */
	@ParameterizedTest(name = "{0}, {1}")
	@CsvSource({"WARMING_UP, PLAIN", "WARMING_UP, HISTOGRAM", "ALIVE, PLAIN", "ALIVE, HISTOGRAM"})
	@DisplayName("Loads the catalog with the renamed reference target")
	void shouldRetainRenamedReferenceTargetAfterRestart(
		@Nonnull CatalogState state,
		@Nonnull ReferenceSchemaShape shape
	) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try {
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			// read before the restart but asserted together with the restart checks, so that a rename that is already
			// wrong in memory does not hide what the restarted engine loads from disk
			final String targetBeforeRestart;
			final List<Integer> expectedVersions;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					createFixture(session, shape);
					session.defineEntitySchema(UNRELATED).updateVia(session);
				});
				if (state == CatalogState.ALIVE) {
					evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				}
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow(), "Catalog state before rename");

				final List<Integer> before = evita.queryCatalog(TEST_CATALOG,
					session -> {
						return versions(session, CATEGORY);
					});
				expectedVersions = List.of(before.get(0) + 1, before.get(1) + 1, before.get(2));
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.renameCollection(CATEGORY, LABEL), "Renaming category to label must succeed");
					assertEquals(expectedVersions, versions(session, LABEL), "Versions in the writing session");
				});
				assertEquals(expectedVersions, evita.queryCatalog(TEST_CATALOG, session -> {
					return versions(session, LABEL);
				}),
					"Versions on the trunk");
				targetBeforeRestart = getProductReferenceTarget(evita);
			}

			try (Evita evita = new Evita(configuration)) {
				assertAll(
					() -> assertEquals(
						LABEL, targetBeforeRestart, "Before restart, the product reference must target label"
					),
					() -> assertRestartedCatalog(evita, shape),
					() -> assertEquals(
						expectedVersions, evita.queryCatalog(TEST_CATALOG, session -> {
							return versions(session, LABEL);
						}),
						"Versions after restart"
					)
				);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Renames a managed group, including when the same reference also targets the renamed collection.
	 *
	 * @param mode the route through which the rename is applied
	 * @param alsoTarget whether the reference target also shares the renamed type
	 */
	@ParameterizedTest(name = "{0}, also target: {1}")
	@CsvSource({
		"WARM_UP, false", "WARM_UP, true", "LIVE, false", "LIVE, true", "REPLAY, false", "REPLAY, true"
	})
	@DisplayName("Retargets a managed group with or without a matching managed target")
	void shouldRetargetManagedGroup(@Nonnull RenameMode mode, boolean alsoTarget) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final CatalogSchemaContract catalogSchema;
			final Map<String, EntitySchemaContract> schemas;
			final List<Integer> expectedVersions;
			final String target = alsoTarget ? CATEGORY : UNRELATED;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.defineEntitySchema(CATEGORY).updateVia(session);
					session.defineEntitySchema(UNRELATED).updateVia(session);
					session.defineEntitySchema(PRODUCT)
						.withReferenceToEntity(CATEGORY, target, Cardinality.ZERO_OR_MORE, reference ->
							reference.withGroupTypeRelatedToEntity(CATEGORY).indexedForFiltering()
						).updateVia(session);
				});
				if (mode != RenameMode.WARM_UP) {
					evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				}
				if (mode == RenameMode.REPLAY) {
					// Seed a live WAL before stopping the engine at the bootstrap used by the replay test.
					evita.updateCatalog(TEST_CATALOG, session -> {
						session.getEntitySchemaOrThrowException(UNRELATED).openForWrite()
							.withDescription("published before rename").updateVia(session);
					});
				}
				try (EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
					catalogSchema = session.getCatalogSchema();
					schemas = Map.of(
						PRODUCT, session.getEntitySchemaOrThrowException(PRODUCT),
						CATEGORY, session.getEntitySchemaOrThrowException(CATEGORY),
						UNRELATED, session.getEntitySchemaOrThrowException(UNRELATED)
					);
					final List<Integer> before = versions(session, CATEGORY);
					expectedVersions = List.of(before.get(0) + 1, before.get(1) + 1, before.get(2));
				}
				if (mode != RenameMode.REPLAY) {
					evita.updateCatalog(TEST_CATALOG, session -> {
						assertTrue(session.renameCollection(CATEGORY, LABEL));
						assertGroupRetargeted(session, alsoTarget, expectedVersions);
					});
					evita.queryCatalog(TEST_CATALOG, session -> {
						assertGroupRetargeted(session, alsoTarget, expectedVersions);
					});
				}
			}
			if (mode == RenameMode.REPLAY) {
				final long version = CollectionRenameReviewTest.appendWal(
					configuration, catalogSchema, schemas::get,
					new ModifyEntitySchemaNameMutation(CATEGORY, LABEL, false)
				);
				assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < version);
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertGroupRetargeted(session, alsoTarget, expectedVersions);
				});
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Checks both parts of the reference and the collection versions after renaming.
	 *
	 * @param session the snapshot that must include the rename
	 * @param alsoTarget whether the reference target was renamed too
	 * @param expectedVersions the owner, renamed and unrelated schema versions
	 */
	private static void assertGroupRetargeted(
		@Nonnull EvitaSessionContract session, boolean alsoTarget, @Nonnull List<Integer> expectedVersions
	) {
		final ReferenceSchemaContract reference =
			session.getEntitySchemaOrThrowException(PRODUCT).getReferenceOrThrowException(CATEGORY);
		assertEquals(LABEL, reference.getReferencedGroupType());
		assertEquals(alsoTarget ? LABEL : UNRELATED, reference.getReferencedEntityType());
		assertEquals(expectedVersions, versions(session, LABEL));
	}

	/**
	 * Reads the version of the owner, the collection being renamed, and an unrelated collection.
	 *
	 * @param session the snapshot to read
	 * @param renamed the current name of the renamed collection
	 * @return the three schema versions in that order
	 */
	@Nonnull
	private static List<Integer> versions(@Nonnull EvitaSessionContract session, @Nonnull String renamed) {
		return List.of(
			session.getEntitySchemaOrThrowException(PRODUCT).version(),
			session.getEntitySchemaOrThrowException(renamed).version(),
			session.getEntitySchemaOrThrowException(UNRELATED).version()
		);
	}

	/**
	 * Checks that the restarted engine loads the catalog, serves the products and keeps the renamed target.
	 *
	 * @param evita the engine opened over the paths of the renamed catalog
	 * @param shape the schema of the referencing collection
	 */
	private static void assertRestartedCatalog(@Nonnull Evita evita, @Nonnull ReferenceSchemaShape shape) {
		assertDoesNotThrow(evita::waitUntilFullyInitialized, "The restarted engine must load the catalog");
		final CatalogState restartedState = evita.getCatalogState(TEST_CATALOG)
			.orElseThrow(() -> new AssertionError("The catalog must be present after restart"));
		assertNotEquals(CatalogState.CORRUPTED, restartedState, "The catalog must load without corruption");
		final List<EntityReferenceContract> products = assertDoesNotThrow(
			() -> evita.queryCatalog(TEST_CATALOG, session -> {
				return session.queryList(query(collection(PRODUCT)), EntityReferenceContract.class);
			}),
			"The product collection must be queryable after restart"
		);
		assertEquals(2, products.size(), "The product query after restart must return both seeded products");
		assertEquals(
			LABEL, getProductReferenceTarget(evita), "After restart, the stored product reference must target label"
		);
		if (shape == ReferenceSchemaShape.HISTOGRAM) {
			assertDoesNotThrow(
				() -> evita.updateCatalog(TEST_CATALOG, session -> {
					session.getEntity(LABEL, 1, entityFetchAllContent())
						.orElseThrow()
						.openForWrite()
						.setAttribute(WEIGHT, 30)
						.upsertVia(session);
				}),
				"Updating a label's weight with a dependent reference histogram must succeed after restart"
			);
		}
	}

	/**
	 * Creates two categories with distinct weights and two products that reference them.
	 *
	 * @param session the warm-up session
	 * @param shape the schema of the referencing collection
	 */
	private static void createFixture(@Nonnull EvitaSessionContract session, @Nonnull ReferenceSchemaShape shape) {
		session.defineEntitySchema(CATEGORY)
			.withoutGeneratedPrimaryKey()
			.withAttribute(WEIGHT, Integer.class, attribute -> attribute.filterable())
			.updateVia(session);
		session.defineEntitySchema(PRODUCT)
			.withoutGeneratedPrimaryKey()
			.withReferenceToEntity(CATEGORY, CATEGORY, Cardinality.ZERO_OR_MORE, reference -> {
				switch (shape) {
					case PLAIN -> reference.indexedForFiltering();
					case HISTOGRAM -> reference.indexedForFilteringAndPartitioning()
						.bucketed(WEIGHT, ExpressionFactory.parse("$reference.referencedEntity?.attributes['weight']"));
				}
			})
			.updateVia(session);
		session.createNewEntity(CATEGORY, 1).setAttribute(WEIGHT, 10).upsertVia(session);
		session.createNewEntity(CATEGORY, 2).setAttribute(WEIGHT, 20).upsertVia(session);
		session.createNewEntity(PRODUCT, 1).setReference(CATEGORY, 1).upsertVia(session);
		session.createNewEntity(PRODUCT, 2).setReference(CATEGORY, 2).upsertVia(session);
	}

	/**
	 * Reads the target entity type from the product schema.
	 *
	 * @param evita the running engine
	 * @return the referenced entity type
	 */
	@Nonnull
	private static String getProductReferenceTarget(@Nonnull Evita evita) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.getEntitySchemaOrThrowException(PRODUCT)
				.getReference(CATEGORY)
				.orElseThrow(() -> new AssertionError("The product schema must retain its category reference"))
				.getReferencedEntityType();
		});
	}
}
