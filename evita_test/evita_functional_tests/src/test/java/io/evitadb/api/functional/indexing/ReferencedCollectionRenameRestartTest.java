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
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.RemoveEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.store.catalog.OfflineCatalogImages.CatalogReadMode;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.api.functional.indexing.ReflectedReferenceGroupRenameTest.assertGroupedBinding;
import static io.evitadb.store.catalog.OfflineCatalogImages.appendSchemaTransactionsToWal;
import static io.evitadb.store.catalog.OfflineCatalogImages.assertCheckpointReached;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that the managed references other collections hold to a renamed or replacement collection are retargeted
 * to its new name and that the retargeted schema is persisted. The cases cover the referenced entity type, the
 * referenced group type (also when it is the same type as the referenced entity) and the source of a reflected
 * reference (also when the renamed collection reflects its own reference), each in a warming-up and in a live catalog,
 * read before and after a clean engine restart. The retarget keeps the schema version, so a check in memory alone
 * cannot tell whether the schema was stored.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Restart after renaming a referenced collection")
@Tag(INDEXING)
@Tag(REFERENCE)
@Tag(SCHEMA)
@Tag(HISTOGRAM)
class ReferencedCollectionRenameRestartTest implements EvitaTestSupport {
	/** The collection holding the ordinary reference. */
	private static final String PRODUCT = "product";
	/** The collection targeted by the ordinary reference. */
	private static final String CATEGORY = "category";
	/** The new name of the renamed or replacement collection. */
	private static final String LABEL = "label";
	/** The attribute read by the histogram. */
	private static final String WEIGHT = "weight";
	/** The managed group collection of the ordinary reference. */
	private static final String CATEGORY_GROUP = "categoryGroup";
	/** The reflected reference on the category schema. */
	private static final String PRODUCTS = "products";
	/** The reference of the category schema to its own collection. */
	private static final String PARENT = "parent";
	/** The reflection of the parent reference on the category schema itself. */
	private static final String CHILDREN = "children";
	/** The attribute of the plain collection recreated and renamed within a transaction. */
	private static final String CODE = "code";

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
	 * Checks that renaming a managed reference group changes the group's type in the product schema.
	 *
	 * @param state the catalog state at the time of the rename
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Keeps a renamed managed reference group after restart")
	void shouldRetainRenamedReferenceGroupAfterRestart(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> {
				session.defineEntitySchema(CATEGORY).updateVia(session);
				session.defineEntitySchema(CATEGORY_GROUP).updateVia(session);
				session.defineEntitySchema(PRODUCT)
					.withReferenceToEntity(CATEGORY, CATEGORY, Cardinality.ZERO_OR_MORE, reference -> reference
						.withGroupTypeRelatedToEntity(CATEGORY_GROUP)
						.indexedForFiltering())
					.updateVia(session);
			},
			evita -> {
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.renameCollection(CATEGORY_GROUP, LABEL), "Renaming the group must succeed");
				});
				return getProductReferenceGroup(evita);
			},
			(groupBeforeRestart, evita) -> {
				evita.waitUntilFullyInitialized();
				assertAll(
					() -> assertEquals(LABEL, groupBeforeRestart, "Before restart, the group must target label"),
					() -> assertEquals(
						LABEL, getProductReferenceGroup(evita), "After restart, the stored group must target label"
					)
				);
			}
		);
	}

	/**
	 * Checks that renaming a collection that is both the managed target and the managed group of one reference
	 * retargets both in the product schema, so that neither retarget overwrites the other.
	 *
	 * @param state the catalog state at the time of the rename
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Keeps both the renamed target and the renamed group of the same type after restart")
	void shouldRetainRenamedTargetThatIsAlsoReferenceGroupAfterRestart(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> {
				session.defineEntitySchema(CATEGORY).updateVia(session);
				session.defineEntitySchema(PRODUCT)
					.withReferenceToEntity(CATEGORY, CATEGORY, Cardinality.ZERO_OR_MORE, reference -> reference
						.withGroupTypeRelatedToEntity(CATEGORY)
						.indexedForFiltering())
					.updateVia(session);
			},
			evita -> {
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.renameCollection(CATEGORY, LABEL), "Renaming the category must succeed");
				});
				return getProductReferenceTargetAndGroup(evita);
			},
			(targetAndGroupBeforeRestart, evita) -> {
				evita.waitUntilFullyInitialized();
				assertAll(
					() -> assertEquals(
						List.of(LABEL, LABEL), targetAndGroupBeforeRestart,
						"Before restart, the reference and its group must target label"
					),
					() -> assertEquals(
						List.of(LABEL, LABEL), getProductReferenceTargetAndGroup(evita),
						"After restart, the stored reference and its group must target label"
					)
				);
			}
		);
	}

	/**
	 * Checks that a reflection follows its renamed source and that a subsequent schema update can commit.
	 *
	 * @param state the catalog state at the time of the rename
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Keeps the renamed source of a reflected reference and allows later schema changes")
	void shouldRetainRenamedReflectionSourceAfterRestart(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> {
				session.defineEntitySchema(CATEGORY_GROUP).updateVia(session);
				session.defineEntitySchema(PRODUCT)
					.withReferenceToEntity(CATEGORY, CATEGORY, Cardinality.ZERO_OR_MORE,
						reference -> reference.withGroupTypeRelatedToEntity(CATEGORY_GROUP).indexedForFiltering()
							.withDescription("Categorization").withAttribute("priority", Integer.class))
					.updateVia(session);
				session.defineEntitySchema(CATEGORY)
					.withReflectedReferenceToEntity(PRODUCTS, PRODUCT, CATEGORY,
						reference -> reference.withAttributesInherited())
					.updateVia(session);
			},
			evita -> {
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.renameCollection(PRODUCT, LABEL), "Renaming the source must succeed");
					assertGroupedBinding(session, LABEL, CATEGORY, CATEGORY, PRODUCTS);
				});
				final String sourceBeforeRestart = getReflectionSource(evita);
				assertDoesNotThrow(
					() -> evita.updateCatalog(TEST_CATALOG, session -> {
						// Update an unrelated schema so the change cannot write the reflected reference.
						session.defineEntitySchema("brand").updateVia(session);
					}),
					"A later schema change must succeed"
				);
				return sourceBeforeRestart;
			},
			(sourceBeforeRestart, evita) -> {
				evita.waitUntilFullyInitialized();
				assertAll(
					() -> assertEquals(LABEL, sourceBeforeRestart, "Before restart, the reflection must target label"),
					() -> assertEquals(
						LABEL, getReflectionSource(evita), "After restart, the stored reflection must target label"
					)
				);
			}
		);
	}

	/**
	 * Checks that renaming a collection which reflects its own reference retargets both that reference and its
	 * reflection, which only the renamed collection's own schema holds.
	 *
	 * @param state the catalog state at the time of the rename
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Keeps the renamed self-reference and its reflection on the renamed collection after restart")
	void shouldRetainRenamedSelfReflectionAfterRestart(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> {
				session.defineEntitySchema(CATEGORY_GROUP).updateVia(session);
				session.defineEntitySchema(CATEGORY)
					.withReferenceToEntity(PARENT, CATEGORY, Cardinality.ZERO_OR_MORE,
						reference -> reference.withGroupTypeRelatedToEntity(CATEGORY_GROUP).indexedForFiltering()
							.withDescription("Hierarchy").withAttribute("priority", Integer.class))
					.updateVia(session);
				session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
					.withReflectedReferenceToEntity(CHILDREN, CATEGORY, PARENT,
						reference -> reference.withAttributesInherited())
					.updateVia(session);
			},
			evita -> {
				assertEquals(
					List.of(CATEGORY, CATEGORY), getSelfReflectionTargets(evita, CATEGORY),
					"Before the rename, the reference and its reflection must target category"
				);
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.renameCollection(CATEGORY, LABEL), "Renaming the category must succeed");
					assertGroupedBinding(session, LABEL, PARENT, LABEL, CHILDREN);
				});
				return getSelfReflectionTargets(evita, LABEL);
			},
			(targetsBeforeRestart, evita) -> {
				evita.waitUntilFullyInitialized();
				assertAll(
					() -> assertEquals(
						List.of(LABEL, LABEL), targetsBeforeRestart,
						"Before restart, the reference and its reflection must target label"
					),
					() -> assertEquals(
						List.of(LABEL, LABEL), getSelfReflectionTargets(evita, LABEL),
						"After restart, the stored reference and its reflection must target label"
					)
				);
			}
		);
	}

	/**
	 * Checks that replacing an occupied name publishes the incoming collection and retargets a separate reference.
	 *
	 * @param state the catalog state at the time of the replacement
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Keeps the incoming collection and retargets references after replacing an occupied name")
	void shouldRetainIncomingCollectionWhenReplacingOccupiedName(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> {
				createFixture(session, ReferenceSchemaShape.PLAIN);
				session.defineEntitySchema(LABEL)
					.withoutGeneratedPrimaryKey()
					.withReferenceToEntity(CATEGORY, CATEGORY, Cardinality.ZERO_OR_MORE,
						reference -> reference.indexedForFiltering())
					.updateVia(session);
				session.createNewEntity(LABEL, 3).setReference(CATEGORY, 1).upsertVia(session);
			},
			evita -> {
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.replaceCollection(LABEL, CATEGORY), "Replacing the occupied label must succeed");
				});
				assertOccupiedReplacement(evita);
				return null;
			},
			(ignored, evita) -> {
				evita.waitUntilFullyInitialized();
				assertOccupiedReplacement(evita);
			}
		);
	}

	/**
	 * Checks that replacing a free collection name retargets a reference to the incoming collection.
	 *
	 * @param state the catalog state at the time of the replacement
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Keeps the new reference target after replacing a collection onto a free name")
	void shouldRetainReplacementReferenceTargetAfterRestart(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> createFixture(session, ReferenceSchemaShape.PLAIN),
			evita -> {
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.replaceCollection(LABEL, CATEGORY), "Replacing onto label must succeed");
				});
				return getProductReferenceTarget(evita);
			},
			(targetBeforeRestart, evita) -> assertAll(
				() -> assertEquals(
					LABEL, targetBeforeRestart, "Before restart, the product reference must target label"
				),
				() -> assertRestartedCatalog(evita, ReferenceSchemaShape.PLAIN)
			)
		);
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
		runAndRestart(
			state,
			session -> createFixture(session, shape),
			evita -> {
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.renameCollection(CATEGORY, LABEL), "Renaming category to label must succeed");
				});
				return getProductReferenceTarget(evita);
			},
			(targetBeforeRestart, evita) -> assertAll(
				() -> assertEquals(
					LABEL, targetBeforeRestart, "Before restart, the product reference must target label"
				),
				() -> assertRestartedCatalog(evita, shape)
			)
		);
	}

	/**
	 * Seeds the catalog, applies the change in the requested state and opens a new engine over the same files.
	 *
	 * The value read before the engine closes is handed to the assertion on the restarted engine instead of being
	 * asserted at once, so that a change that is already wrong in memory does not hide what the restarted engine
	 * loads from disk. The restart assertion therefore waits for the engine to initialize itself.
	 *
	 * @param state the catalog state at the time of the change
	 * @param fixture the schema and data to seed before the change
	 * @param changeAndRead applies the change and reads the value to assert together with the restarted engine
	 * @param afterRestart asserts the value read before closing and the restarted engine
	 * @param <T> the type of the value read before closing
	 */
	private <T> void runAndRestart(
		@Nonnull CatalogState state,
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull Function<Evita, T> changeAndRead,
		@Nonnull BiConsumer<T, Evita> afterRestart
	) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try {
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			final T beforeRestart;
			final long versionBeforeClose;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, fixture);
				if (state == CatalogState.ALIVE) {
					evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				}
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow(), "Catalog state before change");
				beforeRestart = changeAndRead.apply(evita);
				versionBeforeClose = evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getVersion();
			}

			if (state == CatalogState.ALIVE) {
				assertCheckpointReached(configuration, TEST_CATALOG, versionBeforeClose);
			}
			try (Evita evita = new Evita(configuration)) {
				afterRestart.accept(beforeRestart, evita);
			}
		} finally {
			cleanupTestPaths(paths);
		}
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
	 * Reads the published replacement in a new session and verifies the collection contents and schemas.
	 *
	 * @param evita the running engine after replacement or restart
	 */
	private static void assertOccupiedReplacement(@Nonnull Evita evita) {
		evita.queryCatalog(TEST_CATALOG, session -> {
			final List<Integer> labelPrimaryKeys = session
				.queryList(query(collection(LABEL)), EntityReferenceContract.class)
				.stream()
				.map(EntityReferenceContract::getPrimaryKey)
				.sorted()
				.toList();
			assertAll(
				() -> assertEquals(List.of(1, 2), labelPrimaryKeys, "Label must contain only the incoming entities"),
				() -> assertFalse(
					session.getEntitySchemaOrThrowException(LABEL).getReference(CATEGORY).isPresent(),
					"Label must drop the displaced collection's category reference"
				),
				() -> assertEquals(
					LABEL,
					session.getEntitySchemaOrThrowException(PRODUCT)
						.getReferenceOrThrowException(CATEGORY).getReferencedEntityType(),
					"The product reference must target label"
				)
			);
		});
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
					case HISTOGRAM -> reference.indexedForFilteringAndPartitioning().bucketed(
						WEIGHT, ExpressionFactory.parse("$reference.referencedEntity?.attributes['weight']")
					);
				}
			})
			.updateVia(session);
		session.createNewEntity(CATEGORY, 1).setAttribute(WEIGHT, 10).upsertVia(session);
		session.createNewEntity(CATEGORY, 2).setAttribute(WEIGHT, 20).upsertVia(session);
		session.createNewEntity(PRODUCT, 1).setReference(CATEGORY, 1).upsertVia(session);
		session.createNewEntity(PRODUCT, 2).setReference(CATEGORY, 2).upsertVia(session);
	}

	/**
	 * Recreates a plain collection and renames it in the same live transaction.
	 *
	 * @param mode how to read the renamed collection
	 */
	@ParameterizedTest
	@EnumSource(CatalogReadMode.class)
	@Tag(WAL)
	@DisplayName("Keeps a plain collection recreated and renamed in one transaction")
	void shouldKeepPlainCollectionRecreatedAndRenamedInOneTransaction(@Nonnull CatalogReadMode mode) {
		runCollectionRecreationAndRename(mode, false, true);
	}

	/**
	 * Recreates a reflected-reference owner and renames it in the same live transaction.
	 *
	 * @param mode how to read the renamed collection
	 */
	@ParameterizedTest
	@EnumSource(CatalogReadMode.class)
	@Tag(WAL)
	@DisplayName("Keeps a reflected-reference owner recreated and renamed in one transaction")
	void shouldKeepReflectionOwnerRecreatedAndRenamedInOneTransaction(@Nonnull CatalogReadMode mode) {
		runCollectionRecreationAndRename(mode, true, true);
	}

	/**
	 * Exercises the plain and reflected fixtures with a committed recreation before the rename.
	 *
	 * @param mode how to read the renamed collection
	 * @param reflected whether the collection owns a reflected reference
	 */
	@ParameterizedTest
	@CsvSource({
		"LIVE, false", "CHECKPOINT, false", "WAL_TAIL, false",
		"LIVE, true", "CHECKPOINT, true", "WAL_TAIL, true"
	})
	@Tag(WAL)
	@DisplayName("Keeps a collection recreated and renamed in separate transactions")
	void shouldKeepCollectionRecreatedAndRenamedInSeparateTransactions(
		@Nonnull CatalogReadMode mode, boolean reflected
	) {
		runCollectionRecreationAndRename(mode, reflected, false);
	}

	/**
	 * Builds a collection with data, recreates it with a new collection key, and renames the new collection.
	 *
	 * @param mode how to read the final state
	 * @param reflected whether the recreated schema includes a reflected reference
	 * @param oneTransaction whether the recreation and rename are one transaction
	 */
	private void runCollectionRecreationAndRename(
		@Nonnull CatalogReadMode mode, boolean reflected, boolean oneTransaction
	) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		final LocalCatalogSchemaMutation[] recreate = recreateCategory(reflected);
		final ModifyEntitySchemaNameMutation rename = new ModifyEntitySchemaNameMutation(CATEGORY, LABEL, false);
		try {
			final long version;
			final int originalKey;
			final CatalogSchemaContract catalogSchema;
			final EntitySchemaContract categorySchema;
			try (Evita evita = new Evita(configuration)) {
				prepareCategoryRecreation(evita, reflected);
				originalKey = collectionKey(evita, CATEGORY);
				try (EvitaSessionContract read = evita.createReadOnlySession(TEST_CATALOG)) {
					assertEquals(1, read.getEntityCollectionSize(CATEGORY));
					catalogSchema = read.getCatalogSchema();
					categorySchema = read.getEntitySchemaOrThrowException(CATEGORY);
				}
				if (mode != CatalogReadMode.WAL_TAIL) {
					if (oneTransaction) {
						evita.updateCatalog(TEST_CATALOG, session -> {
							session.updateCatalogSchema(recreate);
							assertTrue(session.renameCollection(CATEGORY, LABEL));
						});
					} else {
						evita.updateCatalog(TEST_CATALOG, session -> {
							session.updateCatalogSchema(recreate);
						});
						evita.updateCatalog(TEST_CATALOG, session -> {
							assertTrue(session.renameCollection(CATEGORY, LABEL));
						});
					}
					if (mode == CatalogReadMode.LIVE) {
						assertRecreatedCategory(evita, originalKey, reflected);
						return;
					}
				}
				version = evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion();
			}
			final long expectedVersion = mode == CatalogReadMode.WAL_TAIL ?
				replayCategoryRecreationAndRename(
					configuration, catalogSchema, categorySchema, recreate, rename, oneTransaction
				) : version;
			assertCheckpointReached(configuration, TEST_CATALOG, expectedVersion);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertRecreatedCategory(evita, originalKey, reflected);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Publishes the original collection and seeds a row that must disappear when the collection is recreated.
	 *
	 * @param evita the fixture engine
	 * @param reflected whether the collection owns a grouped reflected reference
	 */
	private static void prepareCategoryRecreation(@Nonnull Evita evita, boolean reflected) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			if (reflected) {
				session.defineEntitySchema(CATEGORY_GROUP).updateVia(session);
				session.defineEntitySchema(PRODUCT)
					.withReferenceToEntity(
						CATEGORY, CATEGORY, Cardinality.ZERO_OR_MORE,
						reference -> reference.withGroupTypeRelatedToEntity(CATEGORY_GROUP).indexedForFiltering()
							.withAttribute("priority", Integer.class, attribute -> attribute.nullable())
					)
					.updateVia(session);
				session.defineEntitySchema(CATEGORY)
					.withReflectedReferenceToEntity(
						PRODUCTS, PRODUCT, CATEGORY, reference -> reference.withAttributesInherited()
					)
					.updateVia(session);
			} else {
				session.defineEntitySchema(CATEGORY).withAttribute(CODE, String.class).updateVia(session);
			}
			session.goLiveAndClose();
		});
		evita.updateCatalog(TEST_CATALOG, session -> {
			if (reflected) {
				session.createNewEntity(CATEGORY_GROUP, 7).upsertVia(session);
				session.createNewEntity(CATEGORY, 1).upsertVia(session);
			} else {
				session.createNewEntity(CATEGORY, 1).setAttribute(CODE, "first").upsertVia(session);
			}
		});
	}

	/**
	 * Builds the records that replace the category with a new, empty collection of the same shape.
	 *
	 * @param reflected whether the new schema is a reflection owner
	 * @return the recreation records
	 */
	@Nonnull
	private static LocalCatalogSchemaMutation[] recreateCategory(boolean reflected) {
		return new LocalCatalogSchemaMutation[]{
			new RemoveEntitySchemaMutation(CATEGORY),
			new CreateEntitySchemaMutation(CATEGORY),
			new ModifyEntitySchemaMutation(
				CATEGORY, reflected ?
					new CreateReflectedReferenceSchemaMutation(
						PRODUCTS, null, null, null, PRODUCT, CATEGORY, null,
						AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
					) :
					new CreateAttributeSchemaMutation(
						CODE, null, null, AttributeUniquenessType.NOT_UNIQUE,
						false, false, false, false, false, String.class, null, 0
					)
			)
		};
	}

	/**
	 * Replays the recreation and rename beyond the bootstrap. The separate-transaction control publishes the
	 * recreation before replaying the rename, matching the live control's two incorporation rounds.
	 *
	 * @param configuration the fixture storage configuration
	 * @param catalogSchema the schema used to write the records
	 * @param categorySchema the original category schema used to write the records
	 * @param recreate the recreation records
	 * @param rename the rename record
	 * @param oneTransaction whether both operations are appended as one transaction
	 * @return the version replayed and published by startup
	 */
	private static long replayCategoryRecreationAndRename(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntitySchemaContract categorySchema,
		@Nonnull LocalCatalogSchemaMutation[] recreate,
		@Nonnull ModifyEntitySchemaNameMutation rename,
		boolean oneTransaction
	) {
		final long version;
		if (oneTransaction) {
			final LocalCatalogSchemaMutation[] mutations = Arrays.copyOf(recreate, recreate.length + 1);
			mutations[recreate.length] = rename;
			version = appendSchemaTransactionsToWal(
				configuration, TEST_CATALOG, catalogSchema, name -> CATEGORY.equals(name) ? categorySchema : null,
				mutations
			);
		} else {
			final long recreationVersion = appendSchemaTransactionsToWal(
				configuration, TEST_CATALOG, catalogSchema, name -> CATEGORY.equals(name) ? categorySchema : null,
				recreate
			);
			assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < recreationVersion);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				assertEquals(recreationVersion, evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion());
			}
			assertCheckpointReached(configuration, TEST_CATALOG, recreationVersion);
			version = appendSchemaTransactionsToWal(
				configuration, TEST_CATALOG, catalogSchema, name -> CATEGORY.equals(name) ? categorySchema : null,
				new LocalCatalogSchemaMutation[]{rename}
			);
		}
		assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < version);
		try (Evita evita = new Evita(configuration)) {
			evita.waitUntilFullyInitialized();
			assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			assertEquals(version, evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion());
		}
		return version;
	}

	/**
	 * Checks the loaded schema and verifies that the surviving key belongs to a new collection.
	 *
	 * @param evita the running engine
	 * @param originalKey the key of the removed collection
	 * @param reflected whether the collection owns the grouped reflection
	 */
	private static void assertRecreatedCategory(@Nonnull Evita evita, int originalKey, boolean reflected) {
		evita.queryCatalog(TEST_CATALOG, read -> {
			assertFalse(read.getAllEntityTypes().contains(CATEGORY));
			assertEquals(LABEL, read.getEntitySchemaOrThrowException(LABEL).getName());
			assertEquals(0, read.getEntityCollectionSize(LABEL));
			if (reflected) {
				assertGroupedBinding(read, PRODUCT, CATEGORY, LABEL, PRODUCTS);
			} else {
				assertTrue(read.getEntitySchemaOrThrowException(LABEL).getAttribute(CODE).isPresent());
			}
		});
		assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
		assertNotEquals(originalKey, collectionKey(evita, LABEL));
	}

	/**
	 * Reads the collection's storage identity.
	 *
	 * @param evita the running engine
	 * @param type the collection name
	 * @return the collection's primary key
	 */
	private static int collectionKey(@Nonnull Evita evita, @Nonnull String type) {
		return evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getCollectionForEntityOrThrowException(type)
			.getEntityTypePrimaryKey();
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

	/**
	 * Reads the target entity type and the managed group type of the product's category reference.
	 *
	 * @param evita the running engine
	 * @return the referenced entity type, followed by the referenced group type
	 */
	@Nonnull
	private static List<String> getProductReferenceTargetAndGroup(@Nonnull Evita evita) {
		return Arrays.asList(getProductReferenceTarget(evita), getProductReferenceGroup(evita));
	}

	/**
	 * Reads the managed group type of the product's category reference.
	 *
	 * @param evita the running engine
	 * @return the referenced group type
	 */
	@Nullable
	private static String getProductReferenceGroup(@Nonnull Evita evita) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.getEntitySchemaOrThrowException(PRODUCT)
				.getReferenceOrThrowException(CATEGORY)
				.getReferencedGroupType();
		});
	}

	/**
	 * Reads the source entity type of the category's reflected reference.
	 *
	 * @param evita the running engine
	 * @return the entity type providing the source reference
	 */
	@Nonnull
	private static String getReflectionSource(@Nonnull Evita evita) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			assertGroupedBinding(session, LABEL, CATEGORY, CATEGORY, PRODUCTS);
			return assertInstanceOf(
				ReflectedReferenceSchemaContract.class,
				session.getEntitySchemaOrThrowException(CATEGORY).getReferenceOrThrowException(PRODUCTS)
			).getReferencedEntityType();
		});
	}

	/**
	 * Reads the target of the parent reference and the source entity type of its reflection, both held by one schema.
	 *
	 * @param evita the running engine
	 * @param entityType the collection holding the parent reference and its reflection
	 * @return the referenced entity type of the parent reference, followed by that of the reflection
	 */
	@Nonnull
	private static List<String> getSelfReflectionTargets(@Nonnull Evita evita, @Nonnull String entityType) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			if (LABEL.equals(entityType)) {
				assertGroupedBinding(session, entityType, PARENT, entityType, CHILDREN);
			}
			final EntitySchemaContract schema = session.getEntitySchemaOrThrowException(entityType);
			final ReflectedReferenceSchemaContract reflection = assertInstanceOf(
				ReflectedReferenceSchemaContract.class, schema.getReferenceOrThrowException(CHILDREN)
			);
			return List.of(
				schema.getReferenceOrThrowException(PARENT).getReferencedEntityType(),
				reflection.getReferencedEntityType()
			);
		});
	}
}
