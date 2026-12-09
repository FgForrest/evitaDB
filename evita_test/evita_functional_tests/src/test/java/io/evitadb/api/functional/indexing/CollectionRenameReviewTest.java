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

import io.evitadb.api.CommitProgress;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.exception.ConflictingCatalogMutationException;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.mutation.conflict.CatalogConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.CatalogExpressionTriggerRegistry;
import io.evitadb.core.transaction.TransactionManager;
import io.evitadb.dataType.Scope;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.store.catalog.model.CatalogBootstrap;
import io.evitadb.store.model.header.CollectionFileReference;
import io.evitadb.store.model.header.EntityCollectionFileHeader;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.utils.ReflectionUtils;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.facetHaving;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.userFilter;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.store.catalog.OfflineCatalogImages.withOfflineCatalog;
import static io.evitadb.test.TestTags.FACET;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.WAL;
import static io.evitadb.utils.ExceptionUtils.findInCauseChain;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies collection name changes, trigger ownership and admission of overlapping writes.
 */
@DisplayName("Collection rename and replacement")
@Tag(INDEXING)
@Tag(SCHEMA)
class CollectionRenameReviewTest implements EvitaTestSupport {
	private static final String A = "A";
	private static final String B = "B";
	private static final String UNRELATED = "unrelated";
	private static final String CATEGORY = "category";
	private static final String LABELS = "labels";
	private static final String DISCARDED_LABELS = "discardedLabels";
	private static final String SELF_REFERENCE = "related";
	private static final String WEIGHT = "weight";
	private static final String TITLE = "title";
	private static final String BATCH_DESCRIPTION = "added by the schema batch";
	private static final String FACET_CONDITION = "($reference.referencedEntity.attributes['title'] ?? '') == 'SHOWN'";

	/**
	 * Renames a live collection with its histogram self-reference intact, then exercises it after shutdown.
	 */
	@Test
	@Tag(HISTOGRAM)
	@Tag(WAL)
	@DisplayName("Commits and reloads a standalone rename with a histogram self-reference")
	void shouldCommitAndReloadStandaloneRenameWithHistogramSelfReference() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try {
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			assertAll(
				() -> {
					final CommitVersions visible;
					try (Evita evita = new Evita(configuration)) {
						prepareHistogramSelfReference(evita);
						evita.updateCatalog(TEST_CATALOG, session -> {
							session.createNewEntity(A, 2).setAttribute(WEIGHT, 20)
								.setReference(SELF_REFERENCE, 1).upsertVia(session);
						});
						final CommitProgress commit = assertDoesNotThrow(() -> evita.updateCatalogAsync(
							TEST_CATALOG,
							session -> {
								assertTrue(session.renameCollection(A, B));
							},
							CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
						), "The session must accept the standalone rename");
						assertDoesNotThrow(
							() -> commit.onWalAppended().toCompletableFuture().get(30, TimeUnit.SECONDS),
							"The standalone rename must reach the WAL"
						);
						visible = assertDoesNotThrow(
							() -> commit.onChangesVisible().toCompletableFuture().get(30, TimeUnit.SECONDS),
							"The standalone rename must become visible in the trunk"
						);
						evita.queryCatalog(TEST_CATALOG, CollectionRenameReviewTest::assertRenamedHistogramSchema);
					}
					assertTrue(
						lastBootstrap(configuration, TEST_CATALOG).catalogVersion() >= visible.catalogVersion(),
						"The clean shutdown must publish the rename before restart"
					);
				},
				() -> {
					try (Evita evita = new Evita(configuration)) {
						assertDoesNotThrow(evita::waitUntilFullyInitialized, "Startup must load the histogram schema");
						evita.queryCatalog(TEST_CATALOG, CollectionRenameReviewTest::assertRenamedHistogramSchema);
						evita.updateCatalog(TEST_CATALOG, session -> {
							session.getEntity(B, 1, entityFetchAllContent()).orElseThrow().openForWrite()
								.setAttribute(WEIGHT, 20).upsertVia(session);
						});
					}
				}
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Submits one live schema call, waits for WAL and visibility separately, then checks a clean restart.
	 */
	@Test
	@Tag(HISTOGRAM)
	@Tag(WAL)
	@DisplayName("Commits and reloads a rename batched with removal of the histogram self-reference")
	void shouldCommitRenameAndHistogramSelfReferenceRemovalInOneBatch() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try {
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			try (Evita evita = new Evita(configuration)) {
				prepareHistogramSelfReference(evita);
				final CommitProgress commit = assertDoesNotThrow(() -> evita.updateCatalogAsync(
					TEST_CATALOG,
					session -> {
						session.updateCatalogSchema(renameAndRemoveSelfReference());
						assertRenamedSchema(session);
					},
					CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
				), "The session must accept the schema batch");
				assertDoesNotThrow(
					() -> commit.onWalAppended().toCompletableFuture().get(30, TimeUnit.SECONDS),
					"The accepted batch must reach the WAL"
				);
				assertDoesNotThrow(
					() -> commit.onChangesVisible().toCompletableFuture().get(30, TimeUnit.SECONDS),
					"The batch already in the WAL must become visible in the trunk"
				);
				evita.queryCatalog(TEST_CATALOG, CollectionRenameReviewTest::assertRenamedSchema);
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				evita.queryCatalog(TEST_CATALOG, CollectionRenameReviewTest::assertRenamedSchema);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Appends the same two mutations as one WAL transaction beyond the bootstrap and exercises startup replay.
	 */
	@Test
	@Tag(HISTOGRAM)
	@Tag(WAL)
	@DisplayName("Replays a rename batched with removal of the histogram self-reference")
	void shouldReplayRenameAndHistogramSelfReferenceRemovalInOneBatch() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try {
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			final CatalogSchemaContract catalogSchema;
			final EntitySchemaContract sourceSchema;
			try (Evita evita = new Evita(configuration)) {
				prepareHistogramSelfReference(evita);
				try (EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
					catalogSchema = session.getCatalogSchema();
					sourceSchema = session.getEntitySchemaOrThrowException(A);
				}
			}
			final long appendedVersion = appendRenameBatch(configuration, catalogSchema, sourceSchema);
			assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < appendedVersion);
			try (Evita evita = new Evita(configuration)) {
				assertDoesNotThrow(evita::waitUntilFullyInitialized, "Startup must replay both schema mutations");
				evita.queryCatalog(TEST_CATALOG, CollectionRenameReviewTest::assertRenamedSchema);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Replaces the destination that references the source and probes the surviving owner's conditional facet.
	 *
	 * @param destinationHasFacet whether the discarded schema also owns a conditional facet of its own
	 */
	@ParameterizedTest(name = "discarded destination has a conditional facet: {0}")
	@ValueSource(booleans = {false, true})
	@Tag(FACET)
	@DisplayName("Keeps only the surviving owner's triggers after a live replacement")
	void shouldApplyOnlySurvivingConditionalFacetAfterReplacement(boolean destinationHasFacet) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try (Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			evita.defineCatalog(TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, session -> {
				createReplacementFixture(session, destinationHasFacet);
			});
			evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
			assertNotNull(getTriggers(evita).getLocalTrigger(A, LABELS, Scope.LIVE));
			if (destinationHasFacet) {
				assertNotNull(getTriggers(evita).getLocalTrigger(B, DISCARDED_LABELS, Scope.LIVE));
			}

			evita.updateCatalog(TEST_CATALOG, session -> {
				assertTrue(session.replaceCollection(B, A));
			});

			final CatalogExpressionTriggerRegistry registry = getTriggers(evita);
			assertAll(
				() -> assertNotNull(registry.getLocalTrigger(B, LABELS, Scope.LIVE), "B must use A's labels trigger"),
				() -> assertNull(
					registry.getLocalTrigger(B, DISCARDED_LABELS, Scope.LIVE), "The discarded B trigger must be removed"
				),
				() -> {
					evita.updateCatalog(TEST_CATALOG, session -> {
						session.createNewEntity(B, 1).setReference(LABELS, 1).setReference(LABELS, 2)
							.upsertVia(session);
					});
					assertAll(
						() -> assertEquals(List.of(1), findFacetOwners(evita, 1), "A visible label must facet"),
						() -> assertEquals(List.of(), findFacetOwners(evita, 2), "A hidden label must be excluded")
					);
				}
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Verifies warm-up replacement publishes the surviving owner and its trigger.
	 */
	@Test
	@DisplayName("Publishes the surviving collection and facet trigger after warm-up replacement")
	void shouldReplaceInWarmUp() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					createReplacementFixture(session, true);
				});
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.replaceCollection(B, A));
				});
				assertNotNull(getTriggers(evita).getLocalTrigger(B, LABELS, Scope.LIVE));
				assertNull(getTriggers(evita).getLocalTrigger(B, DISCARDED_LABELS, Scope.LIVE));
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(Set.of(B, CATEGORY), session.getAllEntityTypes());
					assertEquals(Set.of(LABELS), session.getEntitySchemaOrThrowException(B).getReferences().keySet());
				});
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Blocks creation of the renamed file while leaving the source available for the warm-up flush.
	 *
	 * @throws IOException if the destination cannot be occupied
	 */
	@Test
	@DisplayName("Keeps the previous bootstrap after a warm-up relabel failure")
	void shouldBarPublicationAfterWarmUpRelabelFails() throws IOException {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					createReplacementFixture(session, false);
				});
				final Catalog catalog = (Catalog) evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
				final EntityCollectionFileHeader sourceHeader = (EntityCollectionFileHeader)
					catalog.getCollectionForEntityOrThrowException(A).getEntityCollectionHeader();
				final Path blockedPath = new CollectionFileReference(
					B, sourceHeader.entityTypePrimaryKey(), sourceHeader.entityTypeFileIndex() + 1, null
				).toFilePath(EvitaTestSupport.catalogDirectory(paths.storage(), TEST_CATALOG));
				Files.createDirectory(blockedPath);
				final CatalogBootstrap bootstrap = lastBootstrap(configuration, TEST_CATALOG);
				final RuntimeException failure = assertThrows(RuntimeException.class, () ->
					evita.updateCatalog(TEST_CATALOG, session -> {
						session.replaceCollection(B, A);
					})
				);
				assertTrue(
					failure.getMessage().contains("Cannot create new entity collection file"), failure::toString
				);
				assertFalse(catalog.isPublishable(), "The name exchange must bar publication after the relabel fails");
				assertEquals(bootstrap, lastBootstrap(configuration, TEST_CATALOG));
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(Set.of(A, B, CATEGORY), session.getAllEntityTypes());
					assertEquals(Set.of("source"), session.getEntitySchemaOrThrowException(B).getReferences().keySet());
				});
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Commits each kind of name change and an owner schema edit in both orders.
	 *
	 * @param operation the entry point used for the name change
	 * @param renameFirst whether to commit the rename before the owner edit
	 * @throws Exception if a commit did not complete
	 */
	@ParameterizedTest(name = "{0}, name change commits first: {1}")
	@CsvSource({
		"RENAME, true", "RENAME, false", "REPLACE, true", "REPLACE, false", "SCHEMA_BATCH, true", "SCHEMA_BATCH, false"
	})
	@DisplayName("Retries overlapping renames and owner schema edits in both commit orders")
	void shouldRetryOverlappingOwnerEdit(@Nonnull RenameOperation operation, boolean renameFirst) throws Exception {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try (Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			prepareAdmissionFixture(evita, ConflictPolicy.ENTITY);
			if (operation == RenameOperation.REPLACE) {
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.defineEntitySchema(B).withDescription("discarded destination").updateVia(session);
				});
			}
			// Close at explicitly chosen commit boundaries. A repeated close also observes a failed commit.
			final EvitaSessionContract rename = evita.createReadWriteSession(TEST_CATALOG);
			final EvitaSessionContract edit = evita.createReadWriteSession(TEST_CATALOG);
			changeCollectionName(rename, operation);
			editOwner(edit);
			final EvitaSessionContract first = renameFirst ? rename : edit;
			final EvitaSessionContract second = renameFirst ? edit : rename;
			final long firstVersion = awaitVisibility(first.closeNowWithProgress()).catalogVersion();
			assertAdmissionConflict(second.closeNowWithProgress(), firstVersion);
			evita.updateCatalog(TEST_CATALOG, session -> {
				if (renameFirst) {
					assertEquals(B, session.getEntitySchemaOrThrowException(CATEGORY)
						.getReferenceOrThrowException(LABELS).getReferencedEntityType());
					editOwner(session);
				} else {
					changeCollectionName(session, operation);
				}
			});
			evita.queryCatalog(TEST_CATALOG, session -> {
				final EntitySchemaContract owner = session.getEntitySchemaOrThrowException(CATEGORY);
				assertEquals(B, owner.getReferenceOrThrowException(LABELS).getReferencedEntityType());
				assertEquals("edited owner", owner.getDescription());
				assertFalse(session.getAllEntityTypes().contains(A));
				assertEquals(
					operation == RenameOperation.SCHEMA_BATCH ? BATCH_DESCRIPTION : null,
					session.getEntitySchemaOrThrowException(B).getDescription()
				);
			});
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Checks admission with an entity or catalog policy that produces no keys for the stale writer.
	 *
	 * @param policy the catalog's policy
	 * @throws Exception if a commit did not complete
	 */
	@ParameterizedTest(name = "catalog conflict policy: {0}")
	@ValueSource(strings = {"ENTITY", "NONE"})
	@DisplayName("Retries a writer without conflict keys and accepts a fresh writer")
	void shouldRetryWriterWithConflictResolutionDisabled(@Nonnull ConflictPolicy policy) throws Exception {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try (Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			prepareAdmissionFixture(evita, policy);
			final EvitaSessionContract stale = evita.createReadWriteSession(TEST_CATALOG);
			stale.createNewEntity(UNRELATED, 1).upsertVia(stale);
			final EvitaSessionContract rename = evita.createReadWriteSession(TEST_CATALOG);
			assertTrue(rename.renameCollection(A, B));
			final long renameVersion = awaitVisibility(rename.closeNowWithProgress()).catalogVersion();
			// Move the tip past the rename so the diagnostic must identify the rename's version.
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(UNRELATED, 2).upsertVia(session);
			});
			assertAdmissionConflict(stale.closeNowWithProgress(), renameVersion);
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(UNRELATED, 1).upsertVia(session);
			});
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntity(UNRELATED, 1).isPresent());
			});
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Opens a rename session after a WAL commit returns but before its changes become visible.
	 *
	 * @throws Exception if a commit stage cannot be observed
	 */
	@Test
	@DisplayName("Retries a rename started after a durable commit whose changes are still unpublished")
	void shouldRetryRenameWhileAnEarlierCommitIsNotVisible() throws Exception {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try (Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			prepareAdmissionFixture(evita, ConflictPolicy.ENTITY);
			final Catalog catalog = (Catalog) evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
			final TransactionManager manager = catalog.getTransactionManager();
			// Hold replay at its existing lock to make the visibility gap deterministic with a single writer at a time.
			final ReentrantLock replayLock = ReflectionUtils.getFieldValue(manager, "trunkIncorporationLock");
			final CommitProgress write;
			replayLock.lock();
			try {
				write = evita.updateCatalogAsync(TEST_CATALOG, session -> {
					session.createNewEntity(UNRELATED, 1).upsertVia(session);
				}, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
				final long writeVersion = write.onWalAppended().toCompletableFuture()
					.get(15, TimeUnit.SECONDS).catalogVersion();
				final EvitaSessionContract rename = evita.createReadWriteSession(TEST_CATALOG);
				assertFalse(write.onChangesVisible().toCompletableFuture().isDone());
				assertEquals(writeVersion - 1, rename.getCatalogVersion());
				assertEquals(writeVersion, manager.getLastAssignedCatalogVersion());
				assertTrue(rename.renameCollection(A, B));
				assertAdmissionConflict(rename.closeNowWithProgress(), writeVersion);
			} finally {
				replayLock.unlock();
			}
			awaitVisibility(write);
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertTrue(session.renameCollection(A, B));
			});
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntity(UNRELATED, 1).isPresent());
				assertFalse(session.getAllEntityTypes().contains(A));
				assertEquals(B, session.getEntitySchemaOrThrowException(CATEGORY)
					.getReferenceOrThrowException(LABELS).getReferencedEntityType());
			});
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Changes the name using the selected session entry point.
	 *
	 * @param session the applying session
	 * @param operation the entry point to exercise
	 */
	private static void changeCollectionName(
		@Nonnull EvitaSessionContract session,
		@Nonnull RenameOperation operation
	) {
		switch (operation) {
			case RENAME -> assertTrue(session.renameCollection(A, B));
			case REPLACE -> assertTrue(session.replaceCollection(B, A));
			case SCHEMA_BATCH -> session.updateCatalogSchema(
				new ModifyEntitySchemaNameMutation(A, B, false),
				new ModifyEntitySchemaMutation(B, new ModifyEntitySchemaDescriptionMutation(BATCH_DESCRIPTION))
			);
		}
	}

	/**
	 * Sets up an owner whose schema edit does not ordinarily conflict with a rename of its target.
	 *
	 * @param evita the engine for the transaction test
	 * @param policy the catalog's conflict policy
	 */
	private static void prepareAdmissionFixture(@Nonnull Evita evita, @Nonnull ConflictPolicy policy) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite().withConflictResolution(new ConflictResolution(policy))
				.updateVia(session);
			session.defineEntitySchema(A).updateVia(session);
			session.defineEntitySchema(CATEGORY)
				.withReferenceToEntity(
					LABELS, A, Cardinality.ZERO_OR_MORE, reference -> reference.indexedForFiltering()
				)
				.updateVia(session);
			final EntitySchemaEditor.EntitySchemaBuilder unrelated =
				session.defineEntitySchema(UNRELATED).withoutGeneratedPrimaryKey();
			if (policy == ConflictPolicy.ENTITY) {
				unrelated.withConflictResolution(new ConflictResolution(ConflictPolicy.NONE));
			}
			unrelated.updateVia(session);
			session.goLiveAndClose();
		});
	}

	/**
	 * Makes a versioned edit to the owner without changing its reference target.
	 *
	 * @param session the editing session
	 */
	private static void editOwner(@Nonnull EvitaSessionContract session) {
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withDescription("edited owner").updateVia(session);
	}

	/**
	 * Asserts that admission refused the transaction with the retryable conflict and did not append its WAL.
	 *
	 * @param progress the progress record of the stale transaction
	 * @param conflictingVersion the version of the write or rename that made the session stale
	 */
	private static void assertAdmissionConflict(@Nonnull CommitProgress progress, long conflictingVersion) {
		final ExecutionException exception = assertThrows(ExecutionException.class, () ->
			progress.onWalAppended().toCompletableFuture().get(15, TimeUnit.SECONDS)
		);
		final ConflictingCatalogMutationException conflict = findInCauseChain(
			exception, ConflictingCatalogMutationException.class
		);
		assertNotNull(conflict, exception::toString);
		assertEquals(new CatalogConflictKey(TEST_CATALOG), conflict.getConflictKey());
		assertEquals(conflictingVersion, conflict.getCatalogVersion());
		assertNull(conflict.getResolvedConflictResolution());
		assertNull(conflict.getResolutionLayer());
	}

	/**
	 * Waits for the first commit to become visible to sessions opened for a retry.
	 *
	 * @param progress the first commit's progress record
	 * @return the versions made visible to new sessions
	 * @throws Exception if the transaction fails or times out
	 */
	@Nonnull
	private static CommitVersions awaitVisibility(@Nonnull CommitProgress progress) throws Exception {
		return progress.onChangesVisible().toCompletableFuture().get(15, TimeUnit.SECONDS);
	}

	/**
	 * Creates the live source with an expression histogram over its managed self-reference.
	 *
	 * @param evita the engine for this case
	 */
	private static void prepareHistogramSelfReference(@Nonnull Evita evita) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(A).withoutGeneratedPrimaryKey()
				.withAttribute(WEIGHT, Integer.class, attribute -> attribute.filterable())
				.withReferenceToEntity(SELF_REFERENCE, A, Cardinality.ZERO_OR_MORE, reference -> reference
					.indexedForFilteringAndPartitioning()
					.bucketed(WEIGHT, ExpressionFactory.parse("$reference.referencedEntity?.attributes['weight']")))
				.updateVia(session);
			session.goLiveAndClose();
		});
		// Initialize the live WAL with a published transaction before the rename batch.
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(A, 1).setAttribute(WEIGHT, 10).upsertVia(session);
		});
	}

	/**
	 * Returns the two mutations in the order submitted by the application.
	 *
	 * @return the rename followed by removal from the new entity type
	 */
	@Nonnull
	private static LocalCatalogSchemaMutation[] renameAndRemoveSelfReference() {
		return new LocalCatalogSchemaMutation[] {
			new ModifyEntitySchemaNameMutation(A, B, false),
			new ModifyEntitySchemaMutation(B, new RemoveReferenceSchemaMutation(SELF_REFERENCE))
		};
	}

	/**
	 * Verifies the two changes represented by the single batch.
	 *
	 * @param session the applying or reading session
	 */
	private static void assertRenamedSchema(@Nonnull EvitaSessionContract session) {
		assertFalse(session.getAllEntityTypes().contains(A), "The old collection name must be removed");
		assertTrue(
			session.getEntitySchemaOrThrowException(B).getReference(SELF_REFERENCE).isEmpty(),
			"The name change and subsequent schema edit must both take effect"
		);
	}

	/**
	 * Checks that the surviving histogram reference points to its renamed owner.
	 *
	 * @param session the reading session
	 */
	private static void assertRenamedHistogramSchema(@Nonnull EvitaSessionContract session) {
		assertFalse(session.getAllEntityTypes().contains(A), "The old collection name must be removed");
		assertEquals(
			B,
			session.getEntitySchemaOrThrowException(B).getReference(SELF_REFERENCE).orElseThrow()
				.getReferencedEntityType(),
			"The surviving histogram reference must point to the renamed collection"
		);
	}

	/**
	 * Writes and syncs the two mutations as one unpublished WAL-only transaction.
	 *
	 * @param configuration the configuration of the stopped engine
	 * @param catalogSchema the schema at the published version
	 * @param sourceSchema the source entity schema at the published version
	 * @return the version appended to the WAL
	 */
	private static long appendRenameBatch(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntitySchemaContract sourceSchema
	) {
		return appendWal(
			configuration, catalogSchema, entityType -> A.equals(entityType) ? sourceSchema : null,
			renameAndRemoveSelfReference()
		);
	}

	/**
	 * Appends schema mutations to a stopped catalog without changing the last bootstrap.
	 *
	 * @param configuration the configuration of the stopped engine
	 * @param catalogSchema the published catalog schema
	 * @param schemaLookup finds published entity schemas
	 * @param mutations the mutations to record
	 * @return the appended catalog version
	 */
	static long appendWal(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull Function<String, EntitySchemaContract> schemaLookup,
		@Nonnull LocalCatalogSchemaMutation... mutations
	) {
		return withOfflineCatalog(configuration, TEST_CATALOG, service -> {
			final long catalogVersion = service.getLastCatalogVersion();
			assertEquals(catalogVersion, service.getLastCatalogVersionInMutationStream());
			final long nextVersion = catalogVersion + 1;
			final UUID transactionId = UUIDUtil.randomUUID();
			try (IsolatedWalPersistenceService wal = service.createIsolatedWalPersistenceService(
				transactionId, catalogSchema, schemaLookup
			)) {
				for (final LocalCatalogSchemaMutation mutation : mutations) {
					wal.write(catalogVersion, mutation);
				}
				service.appendWalAndDiscardDeferringSync(
					catalogVersion,
					new TransactionMutation(
						transactionId, nextVersion, wal.getMutationCount(), wal.getMutationSizeInBytes(),
						OffsetDateTime.now()
					),
					wal.getWalReference()
				);
			}
			service.syncWal();
			return nextVersion;
		});
	}

	/**
	 * Creates A with conditional labels and B with an ordinary managed reference to A, plus an optional facet.
	 *
	 * @param session the warm-up session
	 * @param destinationHasFacet whether B has a conditional facet to discard
	 */
	private static void createReplacementFixture(@Nonnull EvitaSessionContract session, boolean destinationHasFacet) {
		session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey()
			.withAttribute(TITLE, String.class, attribute -> attribute.filterable())
			.updateVia(session);
		session.defineEntitySchema(A).withoutGeneratedPrimaryKey()
			.withReferenceToEntity(LABELS, CATEGORY, Cardinality.ZERO_OR_MORE, reference -> reference
				.indexedForFiltering().faceted().facetedPartially(ExpressionFactory.parse(FACET_CONDITION)))
			.updateVia(session);
		session.defineEntitySchema(B)
			.withReferenceToEntity("source", A, Cardinality.ZERO_OR_MORE, reference -> reference.indexedForFiltering())
			.updateVia(session);
		if (destinationHasFacet) {
			session.getEntitySchemaOrThrowException(B).openForWrite()
				.withReferenceToEntity(DISCARDED_LABELS, CATEGORY, Cardinality.ZERO_OR_MORE, reference -> reference
					.indexedForFiltering().faceted().facetedPartially(ExpressionFactory.parse(FACET_CONDITION)))
				.updateVia(session);
		}
		session.createNewEntity(CATEGORY, 1).setAttribute(TITLE, "SHOWN").upsertVia(session);
		session.createNewEntity(CATEGORY, 2).setAttribute(TITLE, "HIDDEN").upsertVia(session);
	}

	/**
	 * Returns the committed registry after the visible replacement.
	 *
	 * @param evita the live engine
	 * @return the catalog's expression trigger registry
	 */
	@Nonnull
	private static CatalogExpressionTriggerRegistry getTriggers(@Nonnull Evita evita) {
		return ((Catalog) evita.getCatalogInstance(TEST_CATALOG).orElseThrow()).getExpressionTriggerRegistry();
	}

	/**
	 * Finds the replacement owners selected by a label facet.
	 *
	 * @param evita the live engine
	 * @param label the category primary key to select
	 * @return the selected entity primary keys
	 */
	@Nonnull
	private static List<Integer> findFacetOwners(@Nonnull Evita evita, int label) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(
				query(collection(B), filterBy(userFilter(facetHaving(LABELS, entityPrimaryKeyInSet(label))))),
				EntityReferenceContract.class
			).getRecordData().stream().map(EntityReferenceContract::getPrimaryKey).toList();
		});
	}

	/** Session entry points that record a collection name change. */
	private enum RenameOperation {
		RENAME, REPLACE, SCHEMA_BATCH
	}
}
