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
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract.GroupEntityReference;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.RemoveEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaRelatedEntityMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.store.catalog.OfflineCatalogImages.CatalogReadMode;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.NamingConvention;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import static io.evitadb.api.query.QueryConstraints.entityGroupFetch;
import static io.evitadb.api.query.QueryConstraints.referenceContent;
import static io.evitadb.store.catalog.OfflineCatalogImages.appendSchemaTransactionToWal;
import static io.evitadb.store.catalog.OfflineCatalogImages.appendSchemaTransactionsToWal;
import static io.evitadb.store.catalog.OfflineCatalogImages.assertCheckpointReached;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.store.catalog.OfflineCatalogImages.rewriteEntitySchema;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers inherited managed groups and stored reflection chains through schema updates, checkpoints and WAL recovery.
 * Swapping the source and reflection owners exercises both orders of the catalog's relabel planning.
 */
@DisplayName("Renaming the managed group of a reflected reference")
@Tag(INDEXING)
@Tag(REFERENCE)
@Tag(SCHEMA)
class ReflectedReferenceGroupRenameTest implements EvitaTestSupport {
	/** Collection that owns the source reference in the ordinary fixture. */
	private static final String PRODUCT = "product";
	/** Collection that owns the reflection in the ordinary fixture. */
	private static final String CATEGORY = "category";
	/** Name of the reference on the source owner. */
	private static final String SOURCE_REFERENCE = "category";
	/** Name of the reference on the reflection owner. */
	private static final String PRODUCTS = "products";
	/** The reflection that survives a legacy replacement. */
	private static final String OTHER_PRODUCTS = "otherProducts";
	/** Original name of the managed group collection. */
	private static final String CATEGORY_GROUP = "categoryGroup";
	/** Destination name for the rename and replacement. */
	private static final String LABEL_GROUP = "labelGroup";
	/** Primary key of the group entity carried over to the destination collection. */
	private static final int GROUP_PK = 7;

	/**
	 * Renames the group to a free name with the source owner visited before the reflection owner.
	 */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Retargets the source and reflected schemas when the source owner is visited first")
	void shouldRetargetManagedGroupInheritedByReflection(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> defineGroupedReflection(session, PRODUCT, CATEGORY),
			session -> renameGroupWithCollectionOrder(session, PRODUCT, CATEGORY),
			session -> assertGroupSchemas(session, PRODUCT, CATEGORY, LABEL_GROUP)
		);
	}

	/**
	 * Renames the group with the same collection names assigned to the opposite reference roles.
	 */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Retargets the source and reflected schemas when the reflection owner is notified first")
	void shouldRetargetManagedGroupWhenReflectionOwnerIsVisitedFirst(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> defineGroupedReflection(session, CATEGORY, PRODUCT),
			session -> renameGroupWithCollectionOrder(session, CATEGORY, PRODUCT),
			session -> assertGroupSchemas(session, CATEGORY, PRODUCT, LABEL_GROUP)
		);
	}

	/**
	 * Fetches grouped reflected reference rows and their group bodies after a rename.
	 */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Fetches the renamed groups on existing reflected references")
	void shouldFetchRenamedGroupOnReflectedReferences(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> {
				defineGroupedReflection(session, PRODUCT, CATEGORY);
				session.createNewEntity(CATEGORY_GROUP, GROUP_PK).upsertVia(session);
				session.createNewEntity(CATEGORY, 1).upsertVia(session);
				for (int productPk : new int[]{1, 2}) {
					session.createNewEntity(PRODUCT, productPk)
						.setReference(SOURCE_REFERENCE, 1, ref -> ref.setGroup(CATEGORY_GROUP, GROUP_PK))
						.upsertVia(session);
				}

				// Group assignments belong to the individual rows. The automatically created reflections
				// inherit the group type, and their group primary keys are set on the reflected side.
				session.getEntity(CATEGORY, 1, referenceContent(PRODUCTS)).orElseThrow().openForWrite()
					.setReference(PRODUCTS, 1, ref -> ref.setGroup(CATEGORY_GROUP, GROUP_PK))
					.setReference(PRODUCTS, 2, ref -> ref.setGroup(CATEGORY_GROUP, GROUP_PK))
					.upsertVia(session);
			},
			session -> {
				assertReflectedGroups(session, CATEGORY_GROUP);
				assertTrue(session.renameCollection(CATEGORY_GROUP, LABEL_GROUP), "The group rename must succeed");
			},
			session -> {
				assertGroupSchemas(session, PRODUCT, CATEGORY, LABEL_GROUP);
				assertReflectedGroups(session, LABEL_GROUP);
			}
		);
	}

	/**
	 * Moves the old group collection onto an occupied name and checks that the original group entity survives.
	 */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Retargets inherited groups when their collection replaces an occupied name")
	void shouldRetargetManagedGroupWhenReplacingOccupiedCollection(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> {
				defineGroupedReflection(session, PRODUCT, CATEGORY);
				session.defineEntitySchema(LABEL_GROUP).updateVia(session);
				session.defineEntitySchema("item")
					.withReferenceToEntity("label", LABEL_GROUP, Cardinality.ZERO_OR_MORE,
						reference -> reference.withGroupTypeRelatedToEntity(CATEGORY_GROUP).indexedForFiltering())
					.updateVia(session);
				session.getEntitySchemaOrThrowException(LABEL_GROUP).openForWrite()
					.withReflectedReferenceToEntity("items", "item", "label")
					.updateVia(session);
				session.createNewEntity(CATEGORY_GROUP, GROUP_PK).upsertVia(session);
				session.createNewEntity(LABEL_GROUP, GROUP_PK + 1).upsertVia(session);
			},
			session -> assertTrue(
				session.replaceCollection(LABEL_GROUP, CATEGORY_GROUP), "The group replacement must succeed"
			),
			session -> {
				assertGroupSchemas(session, PRODUCT, CATEGORY, LABEL_GROUP);
				assertFalse(session.getAllEntityTypes().contains(CATEGORY_GROUP), "The old group name must be gone");
				assertTrue(
					session.getEntitySchemaOrThrowException(LABEL_GROUP).getReferences().isEmpty(),
					"The discarded destination's reflected declaration must be gone"
				);
				assertTrue(session.getEntity(LABEL_GROUP, GROUP_PK).isPresent(), "The incoming group must survive");
				assertTrue(
					session.getEntity(LABEL_GROUP, GROUP_PK + 1).isEmpty(), "The replaced collection must be discarded"
				);
			}
		);
	}

	/**
	 * Starts from a live checkpoint with a rename present only in the WAL, then checks the recovered checkpoint.
	 */
	@Test
	@Tag(WAL)
	@DisplayName("Retargets inherited groups during startup WAL replay")
	void shouldRetargetManagedGroupWhenReplayingRenameFromWal() {
		runAndReplay(
			session -> defineGroupedReflection(session, PRODUCT, CATEGORY),
			CATEGORY_GROUP, LABEL_GROUP,
			session -> assertGroupSchemas(session, PRODUCT, CATEGORY, LABEL_GROUP)
		);
	}

	/** Looks up managed group variants through a new session before any rename. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Exposes inherited group name variants before renaming")
	void shouldExposeInheritedGroupNameVariantsBeforeRename(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> defineGroupedReflection(session, PRODUCT, CATEGORY),
			session -> assertGroupNameVariants(session, CATEGORY, PRODUCTS, CATEGORY_GROUP),
			session -> assertGroupNameVariants(session, CATEGORY, PRODUCTS, CATEGORY_GROUP)
		);
	}

	/** Relabels the group or either participating collection in a stored reflection chain. */
	@ParameterizedTest
	@CsvSource({
		"WARMING_UP, categoryGroup", "ALIVE, categoryGroup",
		"WARMING_UP, product", "ALIVE, product",
		"WARMING_UP, category", "ALIVE, category"
	})
	@DisplayName("Retargets a stored legacy chain when its group or a participant is renamed")
	void shouldRetargetStoredLegacyChain(@Nonnull CatalogState state, @Nonnull String oldName) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			prepareLegacyChain(configuration, state);
			final long version;
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertEquals(CATEGORY_GROUP, session.getEntitySchemaOrThrowException(PRODUCT)
						.getReferenceOrThrowException("outer").getReferencedGroupType());
					assertTrue(session.renameCollection(oldName, LABEL_GROUP));
					assertRenamedChain(session, oldName);
				});
				version = evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getVersion();
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertRenamedChain(session, oldName);
				});
			}
			if (state == CatalogState.ALIVE) {
				assertCheckpointReached(configuration, TEST_CATALOG, version);
			}
			assertRestartedCatalog(configuration, state, session -> assertRenamedChain(session, oldName));
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Replays the rename of either participant in a chain that is present in the published legacy schema. */
	@ParameterizedTest
	@ValueSource(strings = {PRODUCT, CATEGORY})
	@Tag(WAL)
	@DisplayName("Retargets a stored legacy chain when WAL replay renames either participant")
	void shouldRetargetStoredLegacyChainWhenReplayingParticipantRename(@Nonnull String oldName) {
		runAndReplay(
			ReflectedReferenceGroupRenameTest::defineLegacyChainFixture,
			oldName, LABEL_GROUP, session -> assertRenamedChain(session, oldName),
			ReflectedReferenceGroupRenameTest::storeLegacyChain
		);
	}

	/** Recreates a participant in one batch and checks both bindings after publication and restart. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Retains a stored legacy chain when its category collection is recreated")
	void shouldRetainLegacyChainWhenRecreatingParticipant(@Nonnull CatalogState state) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			prepareLegacyChain(configuration, state);
			final int originalKey;
			final int recreatedKey;
			final long version;
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				originalKey = categoryCollectionKey(evita);
				evita.queryCatalog(TEST_CATALOG, ReflectedReferenceGroupRenameTest::assertLegacyChain);
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(recreateReflectionOwner(CATEGORY));
					assertLegacyChain(session);
				});
				recreatedKey = categoryCollectionKey(evita);
				assertNotEquals(originalKey, recreatedKey, "The recreated category must have a fresh key");
				evita.queryCatalog(TEST_CATALOG, ReflectedReferenceGroupRenameTest::assertLegacyChain);
				version = evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion();
			}
			if (state == CatalogState.ALIVE) {
				assertCheckpointReached(configuration, TEST_CATALOG, version);
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				assertEquals(recreatedKey, categoryCollectionKey(evita));
				evita.queryCatalog(TEST_CATALOG, ReflectedReferenceGroupRenameTest::assertLegacyChain);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Starts from the stored chain and replays all three recreation records in the same WAL transaction. */
	@Test
	@Tag(WAL)
	@DisplayName("Replays recreation of a participant in a stored legacy chain")
	void shouldReplayRecreatedParticipantInLegacyChain() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			prepareLegacyChain(configuration, CatalogState.ALIVE);
			final int originalKey;
			final CatalogSchemaContract catalogSchema;
			final EntitySchemaContract categorySchema;
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				originalKey = categoryCollectionKey(evita);
				try (EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
					assertLegacyChain(session);
					catalogSchema = session.getCatalogSchema();
					categorySchema = session.getEntitySchemaOrThrowException(CATEGORY);
				}
			}
			final long appendedVersion = appendSchemaTransactionToWal(
				configuration, TEST_CATALOG, catalogSchema, name -> CATEGORY.equals(name) ? categorySchema : null,
				recreateReflectionOwner(CATEGORY)
			);
			assertTrue(
				lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < appendedVersion,
				"The recreation must be beyond the published checkpoint"
			);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				assertNotEquals(originalKey, categoryCollectionKey(evita), "Replay must create a fresh category key");
				assertTrue(evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion() >= appendedVersion);
				evita.queryCatalog(TEST_CATALOG, ReflectedReferenceGroupRenameTest::assertLegacyChain);
			}
			assertCheckpointReached(configuration, TEST_CATALOG, appendedVersion);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Replays a recreation and a rename of the same chain participant as two transactions. Without a restart between
	 * them, startup replays both in one round. A restart between them replays each in a round of its own.
	 */
	@ParameterizedTest
	@CsvSource({
		"RECREATE_THEN_RENAME, false", "RENAME_THEN_RECREATE, false",
		"RECREATE_THEN_RENAME, true", "RENAME_THEN_RECREATE, true"
	})
	@Tag(WAL)
	@DisplayName("Replays a legacy-chain participant recreated and renamed in separate transactions")
	void shouldReplayParticipantRecreatedAndRenamedInSeparateTransactions(
		@Nonnull RecreateAndRename order, boolean restartBetween
	) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			prepareLegacyChain(configuration, CatalogState.ALIVE);
			final int originalKey;
			final CatalogSchemaContract catalogSchema;
			final EntitySchemaContract categorySchema;
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				originalKey = categoryCollectionKey(evita);
				try (EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
					catalogSchema = session.getCatalogSchema();
					categorySchema = session.getEntitySchemaOrThrowException(CATEGORY);
				}
			}
			final Function<String, EntitySchemaContract> entitySchemas =
				name -> CATEGORY.equals(name) ? categorySchema : null;
			final LocalCatalogSchemaMutation[][] transactions = order.transactions();
			final long appendedVersion;
			if (restartBetween) {
				appendSchemaTransactionToWal(
					configuration, TEST_CATALOG, catalogSchema, entitySchemas, transactions[0]
				);
				try (Evita evita = new Evita(configuration)) {
					evita.waitUntilFullyInitialized();
					assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				}
				appendedVersion = appendSchemaTransactionToWal(
					configuration, TEST_CATALOG, catalogSchema, entitySchemas, transactions[1]
				);
			} else {
				appendedVersion = appendSchemaTransactionsToWal(
					configuration, TEST_CATALOG, catalogSchema, entitySchemas, transactions
				);
			}
			assertTrue(
				lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < appendedVersion,
				"The last transaction must be beyond the published checkpoint"
			);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				assertTrue(evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion() >= appendedVersion);
				assertNotEquals(
					originalKey,
					evita.getCatalogInstanceOrThrowException(TEST_CATALOG)
						.getCollectionForEntityOrThrowException(LABEL_GROUP).getEntityTypePrimaryKey(),
					"Replay must recreate the participant with a fresh key"
				);
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertRenamedChain(session, CATEGORY);
				});
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Replays a replacement that temporarily retargets two reflections to the same source. A later record removes
	 * the duplicate. A live session still refuses the collision before writing it to the shared WAL.
	 *
	 * @param mode how to read the catalog after the replacement attempt
	 */
	@ParameterizedTest
	@EnumSource(CatalogReadMode.class)
	@Tag(WAL)
	@DisplayName("Replays a replacement with a temporary reflection collision")
	void shouldHandleReplacementWithTemporaryReflectionCollision(@Nonnull CatalogReadMode mode) {
		if (mode == CatalogReadMode.WAL_TAIL) {
			assertAll(() -> replayReplacementWithCollision(false), () -> replayReplacementWithCollision(true));
			return;
		}
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final long version;
			try (Evita evita = new Evita(configuration)) {
				prepareReplacementWithCollision(evita);
				final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
				final long walTip = catalog.getLastCatalogVersionInMutationStream();
				final InvalidSchemaMutationException refusal = assertThrows(
					InvalidSchemaMutationException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
						session.updateCatalogSchema(replacementWithCollision(false));
					})
				);
				assertTrue(refusal.getMessage().contains("cannot be retargeted because"), refusal::getMessage);
				assertEquals(walTip, catalog.getLastCatalogVersionInMutationStream());
				version = catalog.getVersion();
				if (mode == CatalogReadMode.LIVE) {
					evita.queryCatalog(TEST_CATALOG, ReflectedReferenceGroupRenameTest::assertReplacementRefused);
					return;
				}
			}
			assertCheckpointReached(configuration, TEST_CATALOG, version);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				evita.queryCatalog(TEST_CATALOG, ReflectedReferenceGroupRenameTest::assertReplacementRefused);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Replays the legacy order or the control that removes the reflection before replacing its collection.
	 *
	 * @param removeFirst whether this is the control order
	 */
	private void replayReplacementWithCollision(boolean removeFirst) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final CatalogSchemaContract catalogSchema;
			final Map<String, EntitySchemaContract> schemas;
			try (Evita evita = new Evita(configuration)) {
				prepareReplacementWithCollision(evita);
				try (EvitaSessionContract read = evita.createReadOnlySession(TEST_CATALOG)) {
					catalogSchema = read.getCatalogSchema();
					schemas = Map.of(
						PRODUCT, read.getEntitySchemaOrThrowException(PRODUCT),
						CATEGORY, read.getEntitySchemaOrThrowException(CATEGORY)
					);
				}
			}
			final long version = appendSchemaTransactionToWal(
				configuration, TEST_CATALOG, catalogSchema, schemas::get, replacementWithCollision(removeFirst)
			);
			assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < version);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(version, session.getCatalogVersion());
					assertEquals(Set.of(CATEGORY, PRODUCT), session.getAllEntityTypes());
					assertTrue(session.getEntitySchemaOrThrowException(PRODUCT).getReferences().isEmpty());
					final EntitySchemaContract survivor = session.getEntitySchemaOrThrowException(CATEGORY);
					assertEquals(Set.of(SOURCE_REFERENCE, OTHER_PRODUCTS), survivor.getReferences().keySet());
					final ReflectedReferenceSchema reflection = assertInstanceOf(
						ReflectedReferenceSchema.class, survivor.getReferenceOrThrowException(OTHER_PRODUCTS)
					);
					final ReferenceSchemaContract source = survivor.getReferenceOrThrowException(SOURCE_REFERENCE);
					assertEquals(CATEGORY, reflection.getReferencedEntityType());
					assertEquals(CATEGORY, source.getReferencedEntityType());
					assertEquals(SOURCE_REFERENCE, reflection.getReflectedReferenceName());
					assertTrue(reflection.isBoundTo(source));
				});
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Creates a self-reflection and another reflection of a reference with the same name on the destination.
	 *
	 * @param evita the fixture engine
	 */
	private static void prepareReplacementWithCollision(@Nonnull Evita evita) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(PRODUCT)
				.withReferenceToEntity(
					SOURCE_REFERENCE, PRODUCT, Cardinality.ZERO_OR_MORE, reference -> reference.indexedForFiltering()
				)
				.updateVia(session);
			session.defineEntitySchema(CATEGORY)
				.withReferenceToEntity(
					SOURCE_REFERENCE, PRODUCT, Cardinality.ZERO_OR_MORE, reference -> reference.indexedForFiltering()
				)
				.updateVia(session);
			session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
				.withReflectedReferenceToEntity(
					PRODUCTS, PRODUCT, SOURCE_REFERENCE, reference -> reference.withAttributesInherited()
				)
				.updateVia(session);
			session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
				.withReflectedReferenceToEntity(OTHER_PRODUCTS, CATEGORY, SOURCE_REFERENCE)
				.updateVia(session);
			session.goLiveAndClose();
		});
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
				.withDescription("Published before replacement").updateVia(session);
		});
	}

	/**
	 * Builds the legacy replacement records, with the control order optionally removing the reflection first.
	 *
	 * @param removeFirst whether to remove the reflection before the replacement
	 * @return the records of one transaction
	 */
	@Nonnull
	private static LocalCatalogSchemaMutation[] replacementWithCollision(boolean removeFirst) {
		final ModifyEntitySchemaNameMutation replace = new ModifyEntitySchemaNameMutation(PRODUCT, CATEGORY, true);
		final CreateEntitySchemaMutation recreate = new CreateEntitySchemaMutation(PRODUCT);
		final RemoveReferenceSchemaMutation remove = new RemoveReferenceSchemaMutation(PRODUCTS);
		final ModifyReferenceSchemaRelatedEntityMutation retarget =
			new ModifyReferenceSchemaRelatedEntityMutation(SOURCE_REFERENCE, CATEGORY, true);
		return removeFirst ?
			new LocalCatalogSchemaMutation[]{
				new ModifyEntitySchemaMutation(PRODUCT, remove), replace,
				new ModifyEntitySchemaMutation(CATEGORY, retarget), recreate
			} :
			new LocalCatalogSchemaMutation[]{
				replace, new ModifyEntitySchemaMutation(CATEGORY, remove, retarget), recreate
			};
	}

	/**
	 * Checks that the refused live replacement kept the two original schema declarations.
	 *
	 * @param session the original catalog state
	 */
	private static void assertReplacementRefused(@Nonnull EvitaSessionContract session) {
		assertEquals(Set.of(CATEGORY, PRODUCT), session.getAllEntityTypes());
		final EntitySchemaContract product = session.getEntitySchemaOrThrowException(PRODUCT);
		assertEquals(Set.of(SOURCE_REFERENCE, PRODUCTS, OTHER_PRODUCTS), product.getReferences().keySet());
		assertEquals(
			Set.of(SOURCE_REFERENCE), session.getEntitySchemaOrThrowException(CATEGORY).getReferences().keySet()
		);
		final ReflectedReferenceSchema reflection = assertInstanceOf(
			ReflectedReferenceSchema.class, product.getReferenceOrThrowException(PRODUCTS)
		);
		assertTrue(reflection.isBoundTo(product.getReferenceOrThrowException(SOURCE_REFERENCE)));
	}

	/** Orders the two transactions that recreate the chain's reflection owner and rename it. */
	private enum RecreateAndRename {
		/** Recreates the category collection, then renames the recreated collection. */
		RECREATE_THEN_RENAME,
		/** Renames the category collection, then recreates the collection under its new name. */
		RENAME_THEN_RECREATE;

		/**
		 * Returns the mutations of both transactions in commit order.
		 *
		 * @return the recreation and the rename, each as the mutations of one transaction
		 */
		@Nonnull
		LocalCatalogSchemaMutation[][] transactions() {
			final LocalCatalogSchemaMutation[] rename = {
				new ModifyEntitySchemaNameMutation(CATEGORY, LABEL_GROUP, false)
			};
			return switch (this) {
				case RECREATE_THEN_RENAME -> new LocalCatalogSchemaMutation[][]{
					recreateReflectionOwner(CATEGORY), rename
				};
				case RENAME_THEN_RECREATE -> new LocalCatalogSchemaMutation[][]{
					rename, recreateReflectionOwner(LABEL_GROUP)
				};
			};
		}
	}

	/** Reusing a renamed collection's old name cannot transfer its legacy chain allowance to the new collection. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Refuses a new chain through a collection that takes a renamed participant's old name")
	void shouldRefuseLegacyChainThroughReusedName(@Nonnull CatalogState state) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			prepareLegacyChain(configuration, state);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				final int originalKey = categoryCollectionKey(evita);
				final InvalidSchemaMutationException refusal = assertThrowsExactly(
					InvalidSchemaMutationException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
						assertTrue(session.renameCollection(CATEGORY, LABEL_GROUP));
						session.updateCatalogSchema(
							new ModifyEntitySchemaMutation(LABEL_GROUP, new RemoveReferenceSchemaMutation(PRODUCTS)),
							new ModifyEntitySchemaMutation(
								PRODUCT, new RemoveReferenceSchemaMutation("outer"),
								new RemoveReferenceSchemaMutation(SOURCE_REFERENCE)
							)
						);
						defineGroupedReflection(session, PRODUCT, CATEGORY);
						session.updateEntitySchema(new ModifyEntitySchemaMutation(
							PRODUCT, new CreateReflectedReferenceSchemaMutation(
								"outer", null, null, null, CATEGORY, PRODUCTS, null,
								AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
							)
						));
						assertLegacyChain(session);
					})
				);
				assertEquals(
					"Reflected reference `product.outer` cannot reflect `category.products`, " +
						"which itself reflects `product.category`.",
					refusal.getMessage()
				);
				if (state == CatalogState.ALIVE) {
					assertEquals(originalKey, categoryCollectionKey(evita));
					evita.queryCatalog(TEST_CATALOG, ReflectedReferenceGroupRenameTest::assertLegacyChain);
				}
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Publishes a checkpoint and rewrites its schema to contain the legacy chain. */
	private static void prepareLegacyChain(@Nonnull EvitaConfiguration configuration, @Nonnull CatalogState state) {
		try (Evita evita = new Evita(configuration)) {
			evita.defineCatalog(TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, ReflectedReferenceGroupRenameTest::defineLegacyChainFixture);
			if (state == CatalogState.ALIVE) {
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				// Initialize the WAL without populating either collection in the chain.
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(CATEGORY_GROUP, GROUP_PK).upsertVia(session);
				});
			}
		}
		storeLegacyChain(configuration);
	}

	/** Returns the three catalog mutations that restore the same reflection on a fresh collection of that name. */
	@Nonnull
	private static LocalCatalogSchemaMutation[] recreateReflectionOwner(@Nonnull String entityType) {
		return new LocalCatalogSchemaMutation[]{
			new RemoveEntitySchemaMutation(entityType),
			new CreateEntitySchemaMutation(entityType),
			new ModifyEntitySchemaMutation(
				entityType, new CreateReflectedReferenceSchemaMutation(
					PRODUCTS, null, null, null, PRODUCT, SOURCE_REFERENCE, null,
					AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
				)
			)
		};
	}

	/** Looks up the Category collection key by name in the catalog view. */
	private static int categoryCollectionKey(@Nonnull Evita evita) {
		return evita.getCatalogInstanceOrThrowException(TEST_CATALOG)
			.getCollectionForEntityOrThrowException(CATEGORY).getEntityTypePrimaryKey();
	}

	/** Checks the original collection names and both resolved links through their inherited settings. */
	private static void assertLegacyChain(@Nonnull EvitaSessionContract session) {
		assertGroupedBinding(session, PRODUCT, SOURCE_REFERENCE, CATEGORY, PRODUCTS);
		assertGroupedBinding(session, CATEGORY, PRODUCTS, PRODUCT, "outer");
	}

	/** Defines a valid catalog whose outer reference can be rewritten as a legacy reflection. */
	private static void defineLegacyChainFixture(@Nonnull EvitaSessionContract session) {
		defineGroupedReflection(session, PRODUCT, CATEGORY);
		session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
			.withReferenceToEntity("outer", CATEGORY, Cardinality.ZERO_OR_MORE,
				reference -> reference.indexedForFiltering())
			.updateVia(session);
	}

	/** Stores the outer reflection offline so the fixture predates the refusal to create a new chain. */
	private static void storeLegacyChain(@Nonnull EvitaConfiguration configuration) {
		rewriteEntitySchema(configuration, TEST_CATALOG, PRODUCT, schema -> schema.withReplacedReferenceSchema(
			new CreateReflectedReferenceSchemaMutation(
				"outer", null, null, null, CATEGORY, PRODUCTS, null,
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
			).mutate(schema, null)
		));
	}

	/** Checks that renaming the reflection owner also refreshes the source's retargeted declaration. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Refreshes the binding when the reflection owner is renamed")
	void shouldRebindAfterRenamingReflectionOwner(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> defineGroupedReflection(session, PRODUCT, CATEGORY),
			session -> {
				assertTrue(session.renameCollection(CATEGORY, "label"));
				assertGroupedBinding(session, PRODUCT, SOURCE_REFERENCE, "label", PRODUCTS);
			},
			session -> assertGroupedBinding(session, PRODUCT, SOURCE_REFERENCE, "label", PRODUCTS)
		);
	}

	/** Replays an owner relabel for each way the renamed collection participates in a reflection. */
	@ParameterizedTest
	@EnumSource(ReflectionOwnerRename.class)
	@Tag(WAL)
	@DisplayName("Refreshes the binding when replay renames a reflection participant")
	void shouldRebindRenamedOwnersWhenReplayingWal(@Nonnull ReflectionOwnerRename rename) {
		final boolean self = rename == ReflectionOwnerRename.SELF;
		final String originalReflectionOwner = self ? PRODUCT : CATEGORY;
		final String renamedOwner = rename == ReflectionOwnerRename.REFLECTION ? CATEGORY : PRODUCT;
		final String sourceOwner = rename == ReflectionOwnerRename.REFLECTION ? PRODUCT : "label";
		final String reflectionOwner = rename == ReflectionOwnerRename.SOURCE ? CATEGORY : "label";
		runAndReplay(
			session -> defineGroupedReflection(session, PRODUCT, originalReflectionOwner),
			renamedOwner, "label",
			session -> assertGroupedBinding(session, sourceOwner, SOURCE_REFERENCE, reflectionOwner, PRODUCTS)
		);
	}

	/** Identifies the participating collection renamed in the WAL fixture. */
	private enum ReflectionOwnerRename {
		/** The owner of a declared source reference. */
		SOURCE,
		/** The owner of a reflected reference to another collection. */
		REFLECTION,
		/** A collection with both the declared and reflected references. */
		SELF
	}

	/** Checks the surviving names and both bindings, including the group inherited through the chain. */
	private static void assertRenamedChain(@Nonnull EvitaSessionContract session, @Nonnull String oldName) {
		final String product = PRODUCT.equals(oldName) ? LABEL_GROUP : PRODUCT;
		final String category = CATEGORY.equals(oldName) ? LABEL_GROUP : CATEGORY;
		final String group = CATEGORY_GROUP.equals(oldName) ? LABEL_GROUP : CATEGORY_GROUP;
		assertFalse(session.getAllEntityTypes().contains(oldName));
		assertGroupSchemas(session, product, category, group);
		final ReflectedReferenceSchema outer = assertInstanceOf(
			ReflectedReferenceSchema.class, session.getEntitySchemaOrThrowException(product)
				.getReferenceOrThrowException("outer")
		);
		assertEquals(category, outer.getReferencedEntityType());
		assertTrue(outer.isBoundTo(session.getEntitySchemaOrThrowException(category)
			.getReferenceOrThrowException(PRODUCTS)));
		assertEquals(group, outer.getReferencedGroupType());
		assertGroupNameVariants(session, product, "outer", group);
	}

	/** Appends a rename beyond the published checkpoint, then verifies replay and a subsequent clean restart. */
	private void runAndReplay(
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull String oldName,
		@Nonnull String newName,
		@Nonnull Consumer<EvitaSessionContract> verify
	) {
		runAndReplay(fixture, oldName, newName, verify, null);
	}

	/** Allows a stored legacy fixture to adjust the published schema before appending the rename. */
	private void runAndReplay(
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull String oldName,
		@Nonnull String newName,
		@Nonnull Consumer<EvitaSessionContract> verify,
		@Nullable Consumer<EvitaConfiguration> updateStoredFixture
	) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final CatalogSchemaContract catalogSchema;
			final EntitySchemaContract renamedSchema;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, fixture);
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				// Initialize the live WAL before appending the separate schema transaction offline.
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(CATEGORY_GROUP, GROUP_PK).upsertVia(session);
				});
				try (EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
					catalogSchema = session.getCatalogSchema();
					renamedSchema = session.getEntitySchemaOrThrowException(oldName);
				}
			}

			if (updateStoredFixture != null) {
				updateStoredFixture.accept(configuration);
			}
			final long appendedVersion = appendSchemaTransactionToWal(
				configuration, TEST_CATALOG, catalogSchema,
				name -> renamedSchema.getName().equals(name) ? renamedSchema : null,
				new ModifyEntitySchemaNameMutation(renamedSchema.getName(), newName, false)
			);
			assertTrue(
				lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < appendedVersion,
				"The rename must be beyond the published checkpoint"
			);
			final long replayedVersion;
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				replayedVersion = evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getVersion();
				assertTrue(replayedVersion >= appendedVersion, "Startup must replay the rename");
				evita.queryCatalog(TEST_CATALOG, verify);
			}

			assertCheckpointReached(configuration, TEST_CATALOG, replayedVersion);
			assertRestartedCatalog(configuration, CatalogState.ALIVE, verify);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Defines an indexed reference and its reflection, with the managed group declared on the source only.
	 */
	private static void defineGroupedReflection(
		@Nonnull EvitaSessionContract session, @Nonnull String sourceOwner, @Nonnull String reflectionOwner
	) {
		session.defineEntitySchema(CATEGORY_GROUP).updateVia(session);
		session.defineEntitySchema(sourceOwner)
			.withReferenceToEntity(
				SOURCE_REFERENCE, reflectionOwner, Cardinality.ZERO_OR_MORE,
				reference -> reference.withGroupTypeRelatedToEntity(CATEGORY_GROUP).indexedForFiltering()
					.withDescription("Categorization")
					.withAttribute("priority", Integer.class, attribute -> attribute.nullable())
			)
			.updateVia(session);
		session.defineEntitySchema(reflectionOwner)
			.withReflectedReferenceToEntity(PRODUCTS, sourceOwner, SOURCE_REFERENCE,
				reference -> reference.withAttributesInherited())
			.updateVia(session);
	}

	/**
	 * Checks the two owners' relative order in the collection map before renaming their group.
	 */
	private static void renameGroupWithCollectionOrder(
		@Nonnull EvitaSessionContract session, @Nonnull String sourceOwner, @Nonnull String reflectionOwner
	) {
		final List<String> order = List.copyOf(session.getAllEntityTypes());
		assertTrue(
			order.indexOf(PRODUCT) < order.indexOf(CATEGORY),
			() -> "Expected product to precede category in the collection map, but the order was " + order
		);
		final ReferenceSchemaContract reflection = session.getEntitySchemaOrThrowException(reflectionOwner)
			.getReferenceOrThrowException(PRODUCTS);
		assertEquals(
			CATEGORY_GROUP, reflection.getReferencedGroupType(), "The reflection must start with the old group"
		);
		assertTrue(session.renameCollection(CATEGORY_GROUP, LABEL_GROUP), "The group rename must succeed");
	}

	/**
	 * Compares the declared and inherited group types with the managed collection visible to this session.
	 */
	private static void assertGroupSchemas(
		@Nonnull EvitaSessionContract session,
		@Nonnull String sourceOwner,
		@Nonnull String reflectionOwner,
		@Nonnull String expectedGroup
	) {
		final ReferenceSchemaContract source = session.getEntitySchemaOrThrowException(sourceOwner)
			.getReferenceOrThrowException(SOURCE_REFERENCE);
		final ReflectedReferenceSchemaContract reflection = assertInstanceOf(
			ReflectedReferenceSchemaContract.class,
			session.getEntitySchemaOrThrowException(reflectionOwner).getReferenceOrThrowException(PRODUCTS)
		);
		assertEquals(expectedGroup, source.getReferencedGroupType(), "The source must use the current group type");
		assertTrue(source.isReferencedGroupTypeManaged(), "The source group must stay managed");
		assertEquals(expectedGroup, reflection.getReferencedGroupType(), "The reflection must inherit the group type");
		assertTrue(reflection.isReferencedGroupTypeManaged(), "The inherited group must stay managed");
		assertGroupNameVariants(session, reflectionOwner, PRODUCTS, expectedGroup);
	}

	/** Compares a grouped reflection and its inherited metadata with the source currently in the catalog. */
	static void assertGroupedBinding(
		@Nonnull EvitaSessionContract session,
		@Nonnull String sourceOwner,
		@Nonnull String sourceReference,
		@Nonnull String reflectionOwner,
		@Nonnull String reflectionName
	) {
		final ReferenceSchemaContract source = session.getEntitySchemaOrThrowException(sourceOwner)
			.getReferenceOrThrowException(sourceReference);
		final ReflectedReferenceSchema reflection = assertInstanceOf(
			ReflectedReferenceSchema.class,
			session.getEntitySchemaOrThrowException(reflectionOwner).getReferenceOrThrowException(reflectionName)
		);
		assertAll(
			() -> assertEquals(sourceOwner, reflection.getReferencedEntityType()),
			() -> assertEquals(reflectionOwner, source.getReferencedEntityType()),
			() -> assertEquals(sourceReference, reflection.getReflectedReferenceName()),
			() -> assertTrue(reflection.isBoundTo(source), "The binding must use the current source declaration"),
			() -> assertEquals(source.getDescription(), reflection.getDescription()),
			() -> assertEquals(source.getIndexedComponentsInScopes(), reflection.getIndexedComponentsInScopes()),
			() -> assertEquals(source.getAttributes(), reflection.getAttributes()),
			() -> assertEquals(CATEGORY_GROUP, reflection.getReferencedGroupType()),
			() -> assertTrue(reflection.isReferencedGroupTypeManaged()),
			() -> assertGroupNameVariants(session, reflectionOwner, reflectionName, CATEGORY_GROUP)
		);
	}

	/** Looks up the inherited name variants using the managed collection visible in this session. */
	private static void assertGroupNameVariants(
		@Nonnull EvitaSessionContract session,
		@Nonnull String reflectionOwner,
		@Nonnull String reflectionName,
		@Nonnull String groupName
	) {
		final ReferenceSchemaContract reflection = session.getEntitySchemaOrThrowException(reflectionOwner)
			.getReferenceOrThrowException(reflectionName);
		assertEquals(
			NamingConvention.generate(groupName),
			reflection.getGroupTypeNameVariants(session::getEntitySchemaOrThrowException)
		);
		assertEquals(
			NamingConvention.generate(groupName).get(NamingConvention.PASCAL_CASE),
			reflection.getReferencedGroupTypeNameVariant(
				NamingConvention.PASCAL_CASE, session::getEntitySchemaOrThrowException
			)
		);
	}

	/**
	 * Reads both reflected rows, their group references and their fetched group entities.
	 */
	private static void assertReflectedGroups(@Nonnull EvitaSessionContract session, @Nonnull String expectedGroup) {
		final SealedEntity category = session.getEntity(CATEGORY, 1, referenceContent(PRODUCTS, entityGroupFetch()))
			.orElseThrow(() -> new AssertionError("The category must exist"));
		final Collection<ReferenceContract> products = category.getReferences(PRODUCTS);
		assertEquals(2, products.size(), "Both reflected rows must be returned");
		assertEquals(
			List.of(1, 2), products.stream().map(ReferenceContract::getReferencedPrimaryKey).sorted().toList()
		);
		for (final ReferenceContract product : products) {
			final GroupEntityReference group = product.getGroup()
				.orElseThrow(() -> new AssertionError("The reflected row must have a group reference"));
			assertEquals(expectedGroup, group.getType(), "The group reference must use the current collection name");
			assertEquals(GROUP_PK, group.getPrimaryKeyOrThrowException());
			final SealedEntity groupEntity = product.getGroupEntity()
				.orElseThrow(() -> new AssertionError("The reflected row must have its group entity fetched"));
			assertEquals(expectedGroup, groupEntity.getType(), "The group body must come from the current collection");
			assertEquals(GROUP_PK, groupEntity.getPrimaryKeyOrThrowException());
		}
	}

	/**
	 * Applies the relabel through a session, then verifies it in new sessions before and after a checkpoint restart.
	 */
	private void runAndRestart(
		@Nonnull CatalogState state,
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull Consumer<EvitaSessionContract> relabel,
		@Nonnull Consumer<EvitaSessionContract> verify
	) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final long versionBeforeClose;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, fixture);
				if (state == CatalogState.ALIVE) {
					evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				}
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow(), "Catalog state before relabel");
				evita.updateCatalog(TEST_CATALOG, relabel);
				versionBeforeClose = evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getVersion();
				evita.queryCatalog(TEST_CATALOG, verify);
			}

			if (state == CatalogState.ALIVE) {
				assertCheckpointReached(configuration, TEST_CATALOG, versionBeforeClose);
			}
			assertRestartedCatalog(configuration, state, verify);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Reopens the catalog and verifies the relabel from a new read session.
	 */
	private static void assertRestartedCatalog(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull CatalogState state,
		@Nonnull Consumer<EvitaSessionContract> verify
	) {
		try (Evita evita = new Evita(configuration)) {
			evita.waitUntilFullyInitialized();
			assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow(), "Catalog state after restart");
			evita.queryCatalog(TEST_CATALOG, verify);
		}
	}
}
