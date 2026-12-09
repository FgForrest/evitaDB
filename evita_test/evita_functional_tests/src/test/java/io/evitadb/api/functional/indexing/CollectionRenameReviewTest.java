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
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.CatalogExpressionTriggerRegistry;
import io.evitadb.dataType.Scope;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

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
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Probes the first two findings from the #2109 review of the rename purge.
 */
@DisplayName("Collection rename and replacement findings from the #2109 review")
@Tag(INDEXING)
@Tag(SCHEMA)
class CollectionRenameReviewTest implements EvitaTestSupport {
	private static final String A = "A";
	private static final String B = "B";
	private static final String CATEGORY = "category";
	private static final String LABELS = "labels";
	private static final String DISCARDED_LABELS = "discardedLabels";
	private static final String SELF_REFERENCE = "related";
	private static final String WEIGHT = "weight";
	private static final String TITLE = "title";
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
		return withOfflineCatalog(configuration, TEST_CATALOG, service -> {
			final long catalogVersion = service.getLastCatalogVersion();
			assertEquals(catalogVersion, service.getLastCatalogVersionInMutationStream());
			final long nextVersion = catalogVersion + 1;
			final UUID transactionId = UUIDUtil.randomUUID();
			try (IsolatedWalPersistenceService wal = service.createIsolatedWalPersistenceService(
				transactionId, catalogSchema, entityType -> A.equals(entityType) ? sourceSchema : null
			)) {
				for (final LocalCatalogSchemaMutation mutation : renameAndRemoveSelfReference()) {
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
}
