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
import io.evitadb.api.CommitProgress;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.exception.AttributeAlreadyPresentInEntitySchemaException;
import io.evitadb.api.exception.CollectionNotFoundException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.CatalogExpressionTriggerRegistry;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.exception.CatalogUnpublishableException;
import io.evitadb.core.expression.trigger.DependencyType;
import io.evitadb.core.expression.trigger.ExpressionIndexTrigger;
import io.evitadb.core.expression.trigger.HistogramExpressionTrigger;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.spi.store.catalog.header.model.CatalogHeader;
import io.evitadb.spi.store.catalog.header.model.EntityCollectionHeader;
import io.evitadb.store.catalog.OfflineCatalogImages.CatalogReadMode;
import io.evitadb.store.catalog.model.CatalogBootstrap;
import io.evitadb.store.model.header.CollectionFileReference;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.ExceptionUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.facetHaving;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.userFilter;
import static io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement
	.attributeElement;
import static io.evitadb.store.catalog.OfflineCatalogImages.appendSchemaTransactionToWal;
import static io.evitadb.store.catalog.OfflineCatalogImages.assertCheckpointReached;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.test.TestTags.FACET;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks schemas, collection lookups and expression triggers of surviving collections after a rename or replacement.
 */
@DisplayName("Collection relabeling with expression triggers")
@Tag(INDEXING)
@Tag(SCHEMA)
class CollectionRelabelExpressionTriggersTest implements EvitaTestSupport {
	/** The collection undergoing the rename or replacement. */
	static final String SOURCE = "source";
	/** The name the surviving collection takes. */
	static final String DESTINATION = "destination";
	/** The description applied alongside nested renames that preserve the collection name. */
	private static final String UPDATED_DESCRIPTION = "Updated source description";
	/** The collection whose name is restored by the second nested rename. */
	private static final String NODE = "Node";
	/** The intermediate name used by the first nested rename. */
	private static final String TEMPORARY_NODE = "TemporaryNode";
	/** The target collection of the conditional facet. */
	static final String CATEGORY = "category";
	/** The facet reference of the source collection. */
	static final String LABELS = "labels";
	/** The category attribute read by the facet. */
	static final String TITLE = "title";
	/** The managed self-reference. */
	private static final String PARENT = "parent";
	/** The attribute and the histogram that reads it. */
	private static final String WEIGHT = "weight";
	/** The ordinary reference belonging to the discarded destination. */
	private static final String LINK_TO_SOURCE = "linkToSource";

	/**
	 * Exercises a managed self-reference whose histogram reads the target's weight.
	 */
	@Nested
	@Tag(HISTOGRAM)
	@DisplayName("Renaming the owner of a self-reference histogram")
	class SelfReference {
		/**
		 * Verifies the retargeted schema and moves the owner between histogram buckets after a clean restart.
		 *
		 * @param state the catalog state when the collection is renamed
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("Retargets the self-reference and moves the histogram after restart")
		void shouldRetargetSelfReferenceAndMoveHistogramAfterRestart(@Nonnull CatalogState state) {
			runAndRestart(state, CollectionRelabelExpressionTriggersTest::createSelfReferenceOwner, evita -> {
				assertTrue(
					isInWeightBucket(getCatalog(evita), SOURCE, 10), "The original histogram must bucket owner 2"
				);
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.renameCollection(SOURCE, DESTINATION), "Renaming the owner must succeed");
				});
			}, CollectionRelabelExpressionTriggersTest::assertRetargetedSelfReference, evita -> {
				assertRetargetedSelfReference(evita);
				assertTrue(isInWeightBucket(getCatalog(evita), DESTINATION, 10), "Owner 2 must start in bucket 10");
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.getEntity(DESTINATION, 1, entityFetchAllContent()).orElseThrow().openForWrite()
						.setAttribute(WEIGHT, 20).upsertVia(session);
				});
				final Catalog catalog = getCatalog(evita);
				assertAll(
					() -> assertFalse(isInWeightBucket(catalog, DESTINATION, 10), "Owner 2 must leave bucket 10"),
					() -> assertTrue(isInWeightBucket(catalog, DESTINATION, 20), "Owner 2 must move to bucket 20")
				);
			});
		}

		/**
		 * Submits both mutations through one schema call and checks that their result survives a clean restart.
		 *
		 * @param state the catalog state when the batch is submitted
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("Accepts a rename and self-reference removal in one schema batch")
		void shouldAcceptRenameAndSelfReferenceRemovalInOneBatch(@Nonnull CatalogState state) {
			runAndRestart(state, CollectionRelabelExpressionTriggersTest::createSelfReferenceOwner,
				evita -> evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(renameAndRemoveSelfReference());
				}),
				CollectionRelabelExpressionTriggersTest::assertSelfReferenceRemoved,
				CollectionRelabelExpressionTriggersTest::assertSelfReferenceRemoved
			);
		}

		/**
		 * Replays the live batch with the intermediate rename still visible to trigger rebuilding.
		 */
		@Test
		@Tag(WAL)
		@DisplayName("Replays a rename followed by self-reference removal in one WAL transaction")
		void shouldReplayRenameAndSelfReferenceRemovalInOneTransaction() {
			replayFromWal(
				CollectionRelabelExpressionTriggersTest::createSelfReferenceOwner,
				CollectionRelabelExpressionTriggersTest::assertSelfReferenceRemoved,
				renameAndRemoveSelfReference()
			);
		}

		/**
		 * Replays a plain rename, whose retargeted self-reference stays in the schema to be checked.
		 */
		@Test
		@Tag(WAL)
		@DisplayName("Retargets the self-reference when replaying the rename from WAL")
		void shouldRetargetSelfReferenceWhenReplayingRename() {
			replayFromWal(
				CollectionRelabelExpressionTriggersTest::createSelfReferenceOwner,
				CollectionRelabelExpressionTriggersTest::assertRetargetedSelfReference,
				new ModifyEntitySchemaNameMutation(SOURCE, DESTINATION, false)
			);
		}
	}

	/**
	 * Exercises replacement when the discarded collection references the surviving collection.
	 */
	@Nested
	@Tag(FACET)
	@DisplayName("Replacing an occupied name with the owner of a conditional facet")
	class OccupiedName {
		/**
		 * Checks the incoming conditional facet in a new session and after clean restart.
		 *
		 * @param state the catalog state when the collection is replaced
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("Preserves conditional facets in a new session and after restart")
		void shouldPreserveConditionalFacetAfterReplacingOccupiedName(@Nonnull CatalogState state) {
			final AtomicInteger incomingKey = new AtomicInteger();
			final AtomicInteger displacedKey = new AtomicInteger();
			runAndRestart(state, CollectionRelabelExpressionTriggersTest::createReplacementFixture, evita -> {
				final Catalog catalog = getCatalog(evita);
				incomingKey.set(catalog.toEntityTypePrimaryKey(SOURCE));
				displacedKey.set(catalog.toEntityTypePrimaryKey(DESTINATION));
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(
						session.replaceCollection(DESTINATION, SOURCE), "Replacing the occupied name must succeed"
					);
					assertReplacementKeys(catalog, incomingKey.get(), displacedKey.get());
				});
			}, evita -> {
				final Catalog catalog = getCatalog(evita);
				assertReplacementKeys(catalog, incomingKey.get(), displacedKey.get());
				if (state == CatalogState.WARMING_UP) {
					final CatalogHeader<?, ?> published = catalog.getPersistenceService()
						.getCatalogHeader(catalog.getVersion());
					assertEquals(incomingKey.get(),
						published.getEntityTypeFileIndexIfExists(DESTINATION).orElseThrow().entityTypePrimaryKey());
				}
				assertReplacementFacet(evita, 2);
			}, evita -> {
				assertReplacementKeys(getCatalog(evita), incomingKey.get(), displacedKey.get());
				assertReplacementFacet(evita, 3);
			});
		}

		/**
		 * Checks the same replacement when the schema transaction is applied by startup replay.
		 */
		@Test
		@Tag(WAL)
		@DisplayName("Preserves conditional facets when replaying the replacement from WAL")
		void shouldPreserveConditionalFacetWhenReplayingReplacement() {
			replayFromWal(
				CollectionRelabelExpressionTriggersTest::createReplacementFixture,
				evita -> assertReplacementFacet(evita, 2),
				new ModifyEntitySchemaNameMutation(SOURCE, DESTINATION, true)
			);
		}
	}

	/** Blocks creation of the renamed file after the source has been flushed by the warm-up rename. */
	@ParameterizedTest
	@CsvSource({"false, false", "true, false", "false, true"})
	@DisplayName("Protects the warm-up checkpoint when the rename fails to create its copy")
	void shouldBarWarmUpPublicationWhenRenameCopyFails(boolean occupied, boolean compactSource) throws IOException {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration defaults = newTestEvitaConfigurationBuilder(paths).build();
		final EvitaConfiguration configuration = compactSource ?
			newTestEvitaConfigurationBuilder(paths).storage(
				StorageOptions.builder(defaults.storage())
					.fileSizeCompactionThresholdBytes(1L)
					.minimalActiveRecordShare(0.99)
					.maxWasteActiveShare(0.99)
					.minCompactionIntervalMilliseconds(0L)
					.build()
			).build() : defaults;
		try {
			final Set<String> originalNames = occupied ? Set.of(SOURCE, DESTINATION) : Set.of(SOURCE);
			final CatalogBootstrap checkpoint;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.defineEntitySchema(SOURCE).withoutGeneratedPrimaryKey().updateVia(session);
					session.createNewEntity(SOURCE, 1).upsertVia(session);
					if (occupied) {
						session.defineEntitySchema(DESTINATION).withoutGeneratedPrimaryKey().updateVia(session);
						session.createNewEntity(DESTINATION, 2).upsertVia(session);
					}
				});
				checkpoint = lastBootstrap(configuration, TEST_CATALOG);
				final Catalog catalog = getCatalog(evita);
				final CollectionFileReference sourceFile = assertInstanceOf(
					CollectionFileReference.class,
					catalog.getPersistenceService().getCatalogHeader(catalog.getVersion())
						.getEntityTypeFileIndexIfExists(SOURCE).orElseThrow()
				);
				final int copyGeneration = sourceFile.fileIndex() + (compactSource ? 2 : 1);
				final Path blockedCopy = new CollectionFileReference(
					DESTINATION, sourceFile.entityTypePrimaryKey(), copyGeneration, null
				).toFilePath(EvitaTestSupport.catalogDirectory(
					configuration.storage().storageDirectory(), TEST_CATALOG
				));
				Files.createDirectory(blockedCopy);
				try (EvitaSessionContract session = evita.createReadWriteSession(TEST_CATALOG)) {
					final GenericEvitaInternalError failure = assertThrows(GenericEvitaInternalError.class, () -> {
						if (occupied) {
							session.replaceCollection(DESTINATION, SOURCE);
						} else {
							session.renameCollection(SOURCE, DESTINATION);
						}
					});
					assertTrue(
						failure.getMessage().contains("Cannot create new entity collection file") &&
							failure.getMessage().contains(blockedCopy.getFileName().toString()),
						failure::getMessage
					);
					assertAll(
						() -> assertFalse(catalog.isPublishable(), "The copy failure must raise the barrier"),
						() -> assertThrows(CatalogUnpublishableException.class, () -> {
							final ProgressingFuture<Void> flush = catalog.flush();
							flush.execute(evita.getTransactionExecutor());
							flush.get(30, TimeUnit.SECONDS);
						}),
						() -> assertEquals(checkpoint, lastBootstrap(configuration, TEST_CATALOG))
					);
				} catch (CatalogUnpublishableException closeFailure) {
					// The barrier schedules an asynchronous deactivation that closes this session itself. Closing the
					// resource refuses publication only when it runs first, so either outcome is valid; a refusal
					// must still carry the copy failure.
					assertNotNull(
						ExceptionUtils.findInCauseChain(closeFailure, GenericEvitaInternalError.class),
						"The close must refuse publication with the original copy failure"
					);
				} finally {
					Files.deleteIfExists(blockedCopy);
				}
			}
			assertEquals(checkpoint, lastBootstrap(configuration, TEST_CATALOG));
			try (Evita reopened = new Evita(configuration)) {
				reopened.waitUntilFullyInitialized();
				CatalogUnpublishableBarrierAssertions.activateIfDeactivated(reopened, TEST_CATALOG);
				assertEquals(CatalogState.WARMING_UP, reopened.getCatalogState(TEST_CATALOG).orElseThrow());
				reopened.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(originalNames, Set.copyOf(session.getAllEntityTypes()));
					assertEquals(SOURCE, session.getEntitySchemaOrThrowException(SOURCE).getName());
					assertTrue(session.getEntity(SOURCE, 1).isPresent());
					if (occupied) {
						assertEquals(DESTINATION, session.getEntitySchemaOrThrowException(DESTINATION).getName());
						assertTrue(session.getEntity(DESTINATION, 2).isPresent());
					}
				});
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Applies the description change while the same-name child preserves the collection name and key. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Accepts a same-name child alongside a description change")
	void shouldAcceptSameNameChildWithDescriptionChange(@Nonnull CatalogState state) {
		final AtomicInteger originalKey = new AtomicInteger();
		final Consumer<Evita> verify = evita -> assertDescriptionAndOriginalKey(evita, originalKey.get());
		runAndRestart(state, session -> session.defineEntitySchema(SOURCE).updateVia(session), evita -> {
			originalKey.set(getCatalog(evita).toEntityTypePrimaryKey(SOURCE));
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int originalVersion = session.getEntitySchemaOrThrowException(SOURCE).version();
				session.updateCatalogSchema(sameNameChildWithDescriptionChange());
				assertOriginalName(session);
				final EntitySchemaContract updated = session.getEntitySchemaOrThrowException(SOURCE);
				assertEquals(UPDATED_DESCRIPTION, updated.getDescription());
				assertEquals(originalVersion + 1, updated.version());
			});
		}, verify, verify);
	}

	/** Replays the same-name child and description change from a checkpoint predating both. */
	@Test
	@Tag(WAL)
	@DisplayName("Replays a same-name child alongside a description change")
	void shouldReplaySameNameChildWithDescriptionChange() {
		replayFromWal(
			SOURCE,
			session -> session.defineEntitySchema(SOURCE).withoutGeneratedPrimaryKey().updateVia(session),
			CatalogState.ALIVE,
			CollectionRelabelExpressionTriggersTest::assertDescriptionAndOriginalKey,
			sameNameChildWithDescriptionChange()
		);
	}

	/** Constructs the wrapper previously accepted with a no-op rename in the WAL. */
	@Nonnull
	private static ModifyEntitySchemaMutation sameNameChildWithDescriptionChange() {
		return new ModifyEntitySchemaMutation(
			SOURCE,
			new ModifyEntitySchemaNameMutation(SOURCE, SOURCE, false),
			new ModifyEntitySchemaDescriptionMutation(UPDATED_DESCRIPTION)
		);
	}

	/** Verifies the new description and that both collection lookups preserve the original identity. */
	private static void assertDescriptionAndOriginalKey(@Nonnull Evita evita, int originalKey) {
		final Catalog catalog = getCatalog(evita);
		final EntityCollection collection = catalog.getCollectionForEntityOrThrowException(SOURCE);
		assertEquals(originalKey, collection.getEntityTypePrimaryKey());
		assertSame(collection, catalog.getCollectionForEntityPrimaryKeyOrThrowException(originalKey));
		evita.queryCatalog(TEST_CATALOG, session -> {
			assertOriginalName(session);
			assertEquals(UPDATED_DESCRIPTION, session.getEntitySchemaOrThrowException(SOURCE).getDescription());
		});
	}

	/** Checks the restored name and updated description during the session and after publication. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Accepts nested renames that restore the collection name")
	void shouldAcceptNestedRenamesThatRestoreCollectionName(@Nonnull CatalogState state) {
		final AtomicInteger originalKey = new AtomicInteger();
		final Consumer<Evita> verify = evita -> assertNodeDescriptionAndOriginalKey(evita, originalKey.get());
		runAndRestart(state, session -> session.defineEntitySchema(NODE).updateVia(session), evita -> {
			originalKey.set(getCatalog(evita).toEntityTypePrimaryKey(NODE));
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(roundTripRenameWithDescriptionChange());
				final EntitySchemaContract updated = session.getEntitySchemaOrThrowException(NODE);
				assertEquals(NODE, updated.getName());
				assertEquals(UPDATED_DESCRIPTION, updated.getDescription());
			});
		}, verify, verify);
	}

	/** Replays the three-child wrapper from a checkpoint predating the nested renames and description change. */
	@Test
	@Tag(WAL)
	@DisplayName("Replays nested renames that restore the collection name")
	void shouldReplayNestedRenamesThatRestoreCollectionName() {
		replayFromWal(
			NODE,
			session -> session.defineEntitySchema(NODE).withoutGeneratedPrimaryKey().updateVia(session),
			CatalogState.ALIVE,
			CollectionRelabelExpressionTriggersTest::assertNodeDescriptionAndOriginalKey,
			roundTripRenameWithDescriptionChange()
		);
	}

	/** Constructs the ordered mutation wrapper with an intermediate rename and a final description change. */
	@Nonnull
	private static ModifyEntitySchemaMutation roundTripRenameWithDescriptionChange() {
		return new ModifyEntitySchemaMutation(
			NODE,
			new ModifyEntitySchemaNameMutation(NODE, TEMPORARY_NODE, false),
			new ModifyEntitySchemaNameMutation(TEMPORARY_NODE, NODE, false),
			new ModifyEntitySchemaDescriptionMutation(UPDATED_DESCRIPTION)
		);
	}

	/** Verifies the restored collection name and key, the schema index and the updated description. */
	private static void assertNodeDescriptionAndOriginalKey(@Nonnull Evita evita, int originalKey) {
		final Catalog catalog = getCatalog(evita);
		final EntityCollection collection = catalog.getCollectionForEntityOrThrowException(NODE);
		assertEquals(NODE, collection.getEntityType());
		assertEquals(originalKey, collection.getEntityTypePrimaryKey());
		assertSame(collection, catalog.getCollectionForEntityPrimaryKeyOrThrowException(originalKey));
		assertFalse(catalog.getCollectionForEntity(TEMPORARY_NODE).isPresent());
		assertEquals(Set.of(NODE), catalog.getEntitySchemaIndex().keySet());
		assertEquals(UPDATED_DESCRIPTION, catalog.getEntitySchemaIndex().get(NODE).getDescription());
	}

	/** Refuses the raw nested rename before changing either the collection lookups or the schema index. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Refuses a collection rename nested inside an entity schema update")
	void shouldRefuseNestedCollectionRename(@Nonnull CatalogState state) {
		runAndRestart(state, session -> session.defineEntitySchema(SOURCE).updateVia(session), evita -> {
			final Catalog catalog = getCatalog(evita);
			final EntityCollection original = catalog.getCollectionForEntityOrThrowException(SOURCE);
			final Map<String, EntitySchemaContract> originalIndex = Map.copyOf(catalog.getEntitySchemaIndex());
			final EvitaInternalSessionContract session =
				(EvitaInternalSessionContract) evita.createReadWriteSession(TEST_CATALOG);
			try {
				session.execute(active -> {
					final InvalidSchemaMutationException refusal = assertThrows(
						InvalidSchemaMutationException.class, () -> active.updateCatalogSchema(nestedRename())
					);
					assertTrue(refusal.getMessage().contains("catalog-level"), refusal::getMessage);
					assertSame(original, catalog.getCollectionForEntityOrThrowException(SOURCE));
					assertSame(original, catalog.getCollectionForEntityPrimaryKeyOrThrowException(
						original.getEntityTypePrimaryKey()));
					assertFalse(catalog.getCollectionForEntity(DESTINATION).isPresent());
					assertEquals(originalIndex, catalog.getEntitySchemaIndex());
					assertOriginalName(active);
				});
			} finally {
				closeAfterRefusal(session);
			}
		}, CollectionRelabelExpressionTriggersTest::assertOriginalName,
			CollectionRelabelExpressionTriggersTest::assertOriginalName);
	}

	/** Refuses the same nested rename during startup replay without advancing the checkpoint. */
	@Test
	@Tag(WAL)
	@DisplayName("Refuses a collection rename nested inside a replayed entity schema update")
	void shouldRefuseNestedCollectionRenameOnReplay() {
		replayFromWal(
			SOURCE,
			session -> session.defineEntitySchema(SOURCE).withoutGeneratedPrimaryKey().updateVia(session),
			CatalogState.CORRUPTED,
			(evita, originalKey) -> {
				final Exception failure = assertThrows(Exception.class, () -> assertOriginalName(evita));
				final InvalidSchemaMutationException refusal =
					ExceptionUtils.findInCauseChain(failure, InvalidSchemaMutationException.class);
				assertNotNull(refusal, () -> "Expected the nested rename refusal in the cause chain of " + failure);
				assertTrue(refusal.getMessage().contains("catalog-level"), refusal::getMessage);
			},
			nestedRename()
		);
	}

	/** Constructs the invalid wrapper in the same form that an external client or WAL can supply. */
	@Nonnull
	private static ModifyEntitySchemaMutation nestedRename() {
		return new ModifyEntitySchemaMutation(SOURCE, new ModifyEntitySchemaNameMutation(SOURCE, DESTINATION, false));
	}

	/** Verifies the original collection name from a fresh session. */
	private static void assertOriginalName(@Nonnull Evita evita) {
		evita.queryCatalog(TEST_CATALOG, session -> {
			assertOriginalName(session);
		});
	}

	/** Verifies that the collection and schema names match inside the supplied session. */
	private static void assertOriginalName(@Nonnull EvitaSessionContract session) {
		assertEquals(Set.of(SOURCE), Set.copyOf(session.getAllEntityTypes()));
		assertEquals(SOURCE, session.getEntitySchemaOrThrowException(SOURCE).getName());
	}

	/** Refuses inherited partial faceting before a replacement changes either collection. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Keeps both collection lookups when inherited faceting refuses a replacement")
	void shouldKeepBothCollectionsWhenReplacementCannotBindFaceting(@Nonnull CatalogState state) {
		runAndRestart(state, session -> defineReflectionReplacement(session, null), evita -> {
			assertReplacementRefusedAndUnchanged(evita, session -> {
				final InvalidSchemaMutationException refusal = assertThrows(
					InvalidSchemaMutationException.class, () -> session.replaceCollection(DESTINATION, SOURCE)
				);
				assertTrue(refusal.getMessage().contains("cannot inherit faceted settings"), refusal::getMessage);
			});
		}, CollectionRelabelExpressionTriggersTest::assertOriginalReflection,
			CollectionRelabelExpressionTriggersTest::assertOriginalReflection);
	}

	/** Refuses the same inherited namespace clash for an attribute addition and a collection replacement. */
	@ParameterizedTest
	@CsvSource({"WARMING_UP, rankOrder", "WARMING_UP, rank_order", "ALIVE, rankOrder", "ALIVE, rank_order"})
	@DisplayName("Refuses exact and naming-convention namespace clashes during replacement")
	void shouldRefuseMatchingAndConventionOnlyNamespaceClashes(
		@Nonnull CatalogState state, @Nonnull String attributeName
	) {
		runAndRestart(state, session -> defineReflectionReplacement(session, attributeName), evita -> {
			final EvitaSessionContract update = evita.createReadWriteSession(TEST_CATALOG);
			final AttributeAlreadyPresentInEntitySchemaException direct;
			try {
				direct = assertThrows(AttributeAlreadyPresentInEntitySchemaException.class, () ->
					update.getEntitySchemaOrThrowException(DESTINATION).openForWrite()
						.withReferenceToEntity(LABELS, CATEGORY, Cardinality.ZERO_OR_MORE,
							ref -> ref.withAttribute(attributeName, Integer.class, attr -> attr.nullable()))
						.updateVia(update)
				);
			} finally {
				closeAfterRefusal(update);
			}
			assertReplacementRefusedAndUnchanged(evita, session -> {
				final AttributeAlreadyPresentInEntitySchemaException replacement = assertThrows(
					AttributeAlreadyPresentInEntitySchemaException.class,
					() -> session.replaceCollection(DESTINATION, SOURCE)
				);
				assertEquals(direct.getMessage(), replacement.getMessage());
			});
		}, CollectionRelabelExpressionTriggersTest::assertOriginalReflection,
			CollectionRelabelExpressionTriggersTest::assertOriginalReflection);
	}

	/** Keeps the published target when the unchanged histogram owner cannot use the replacement. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@Tag(HISTOGRAM)
	@DisplayName("Keeps the published histogram target when its replacement lacks the source attribute")
	void shouldRefuseReplacementWithoutTheHistogramTargetAttribute(@Nonnull CatalogState state) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					defineHistogramTargetReplacement(session, false);
					session.createNewEntity(CATEGORY, 2).setReference(PARENT, 1).upsertVia(session);
				});
				if (state == CatalogState.ALIVE) {
					evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				}
				assertTrue(isInWeightBucket(getCatalog(evita), CATEGORY, 10));
				final Runnable replace = () -> evita.updateCatalog(TEST_CATALOG, session -> {
					session.replaceCollection(DESTINATION, SOURCE);
				});
				final InvalidSchemaMutationException refusal = state == CatalogState.WARMING_UP ?
					CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
						evita, TEST_CATALOG, InvalidSchemaMutationException.class, replace::run
					) :
					assertThrows(InvalidSchemaMutationException.class, replace::run);
				assertTrue(
					refusal.getMessage().contains("references attribute 'weight' which does not exist"),
					refusal::getMessage
				);
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				CatalogUnpublishableBarrierAssertions.activateIfDeactivated(evita, TEST_CATALOG);
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				final Catalog catalog = getCatalog(evita);
				assertTrue(catalog.getCollectionForEntity(SOURCE).isPresent());
				assertTrue(catalog.getCollectionForEntityOrThrowException(DESTINATION).getSchema()
					.getAttribute(WEIGHT).isPresent());
				assertEquals(List.of(CATEGORY), triggerOwners(catalog.getExpressionTriggerRegistry(), DESTINATION));
				assertTrue(isInWeightBucket(catalog, CATEGORY, 10));
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Rebuilds the unchanged histogram owner for a compatible target and indexes the incoming value after restart. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@Tag(HISTOGRAM)
	@DisplayName("Rebuilds the histogram of an unchanged owner when replacing its target")
	void shouldRebuildHistogramWhenReplacingWithACompatibleTarget(@Nonnull CatalogState state) {
		runAndRestart(state, session -> defineHistogramTargetReplacement(session, true), evita -> {
			final Catalog catalog = getCatalog(evita);
			final Collection<HistogramExpressionTrigger> oldTriggers = catalog.getExpressionTriggerRegistry()
				.getLocalHistogramTriggers(CATEGORY, PARENT, Scope.LIVE);
			assertEquals(1, oldTriggers.size());
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertTrue(session.replaceCollection(DESTINATION, SOURCE));
				final Collection<HistogramExpressionTrigger> rebuiltTriggers = catalog.getExpressionTriggerRegistry()
					.getLocalHistogramTriggers(CATEGORY, PARENT, Scope.LIVE);
				assertEquals(1, rebuiltTriggers.size());
				assertNotSame(
					oldTriggers.iterator().next(), rebuiltTriggers.iterator().next(),
					"The unchanged owner must be rebuilt inside the replacement call"
				);
			});
		}, evita -> assertFalse(getCatalog(evita).getCollectionForEntity(SOURCE).isPresent()), evita -> {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(CATEGORY, 2).setReference(PARENT, 1).upsertVia(session);
			});
			assertTrue(isInWeightBucket(getCatalog(evita), CATEGORY, 20));
		});
	}

	/**
	 * Replaces the histogram target and adds its missing attribute in one schema call.
	 *
	 * @param mode how to read the repaired histogram
	 */
	@ParameterizedTest
	@EnumSource(CatalogReadMode.class)
	@Tag(HISTOGRAM)
	@Tag(WAL)
	@DisplayName("Rebuilds an unchanged owner's histogram after the replacement is repaired in the same schema call")
	void shouldRebuildHistogramWhenReplacementIsRepairedInTheSameSchemaCall(@Nonnull CatalogReadMode mode) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		final LocalCatalogSchemaMutation[] mutations = {
			new ModifyEntitySchemaNameMutation(SOURCE, DESTINATION, true),
			new ModifyEntitySchemaMutation(
				DESTINATION, new CreateAttributeSchemaMutation(
					WEIGHT, null, null, AttributeUniquenessType.NOT_UNIQUE,
					true, false, false, true, false, Integer.class, null, 0
				)
			)
		};
		try {
			final long version;
			final CatalogSchemaContract catalogSchema;
			final Map<String, EntitySchemaContract> schemas;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					defineHistogramTargetReplacement(session, false);
					session.goLiveAndClose();
				});
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(DESTINATION, 5).setAttribute(WEIGHT, 50).upsertVia(session);
				});
				try (EvitaSessionContract read = evita.createReadOnlySession(TEST_CATALOG)) {
					catalogSchema = read.getCatalogSchema();
					schemas = Map.of(
						SOURCE, read.getEntitySchemaOrThrowException(SOURCE),
						DESTINATION, read.getEntitySchemaOrThrowException(DESTINATION),
						CATEGORY, read.getEntitySchemaOrThrowException(CATEGORY)
					);
				}
				version = mode == CatalogReadMode.WAL_TAIL ? getCatalog(evita).getVersion() :
					commitReplacementAndRepair(evita, mutations);
				if (mode == CatalogReadMode.LIVE) {
					assertRepairedHistogram(evita, version);
					return;
				}
			}
			assertCheckpointReached(configuration, TEST_CATALOG, version);
			final long expectedVersion;
			if (mode == CatalogReadMode.WAL_TAIL) {
				expectedVersion = appendSchemaTransactionToWal(
					configuration, TEST_CATALOG, catalogSchema, schemas::get, mutations
				);
				assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < expectedVersion);
			} else {
				expectedVersion = version;
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				assertRepairedHistogram(evita, expectedVersion);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Commits the replacement and its repair, observing the WAL append and visibility separately.
	 *
	 * @param evita the fixture engine
	 * @param mutations the mutations of one schema call
	 * @return the committed catalog version
	 */
	private static long commitReplacementAndRepair(
		@Nonnull Evita evita, @Nonnull LocalCatalogSchemaMutation[] mutations
	) {
		final long walTip = getCatalog(evita).getLastCatalogVersionInMutationStream();
		try (EvitaSessionContract session = evita.createReadWriteSession(TEST_CATALOG)) {
			session.updateCatalogSchema(mutations);
			final CommitProgress progress = session.closeNowWithProgress();
			final long appendedVersion = assertDoesNotThrow(
				() -> progress.onWalAppended().toCompletableFuture().get(30, TimeUnit.SECONDS).catalogVersion()
			);
			assertTrue(walTip < appendedVersion);
			final long visibleVersion = assertDoesNotThrow(
				() -> progress.onChangesVisible().toCompletableFuture().get(30, TimeUnit.SECONDS).catalogVersion(),
				() -> "The replacement and repair must become visible after WAL append at " + appendedVersion
			);
			assertEquals(appendedVersion, visibleVersion);
			return visibleVersion;
		}
	}

	/**
	 * Checks the repaired schema and indexes an owner against an entity in the new target.
	 *
	 * @param evita the running engine
	 * @param version the version that applied the replacement
	 */
	private static void assertRepairedHistogram(@Nonnull Evita evita, long version) {
		evita.queryCatalog(TEST_CATALOG, read -> {
			assertEquals(version, read.getCatalogVersion());
			assertEquals(Set.of(DESTINATION, CATEGORY), read.getAllEntityTypes());
			assertTrue(read.getEntitySchemaOrThrowException(DESTINATION).getAttribute(WEIGHT).isPresent());
			assertEquals(
				DESTINATION, read.getEntitySchemaOrThrowException(CATEGORY)
					.getReferenceOrThrowException(PARENT).getReferencedEntityType()
			);
		});
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(DESTINATION, 7).setAttribute(WEIGHT, 30).upsertVia(session);
			session.createNewEntity(CATEGORY, 2).setReference(PARENT, 7).upsertVia(session);
		});
		assertTrue(isInWeightBucket(getCatalog(evita), CATEGORY, 30), "The repaired histogram must bucket owner 2");
	}

	/**
	 * Defines an unchanged histogram owner and two possible target schemas with different values.
	 *
	 * @param session the fixture session
	 * @param compatible whether the incoming collection already declares weight
	 */
	private static void defineHistogramTargetReplacement(@Nonnull EvitaSessionContract session, boolean compatible) {
		session.defineEntitySchema(DESTINATION)
			.withAttribute(WEIGHT, Integer.class, attr -> attr.filterable().nullable())
			.updateVia(session);
		final EntitySchemaBuilder incoming = session.defineEntitySchema(SOURCE);
		if (compatible) {
			incoming.withAttribute(WEIGHT, Integer.class, attr -> attr.filterable().nullable());
		}
		incoming.updateVia(session);
		session.createNewEntity(DESTINATION, 1).setAttribute(WEIGHT, 10).upsertVia(session);
		if (compatible) {
			session.createNewEntity(SOURCE, 1).setAttribute(WEIGHT, 20).upsertVia(session);
		}
		session.defineEntitySchema(CATEGORY)
			.withReferenceToEntity(PARENT, DESTINATION, Cardinality.ZERO_OR_MORE,
				ref -> ref.indexedForFilteringAndPartitioning()
					.bucketed(WEIGHT, ExpressionFactory.parse("$reference.referencedEntity?.attributes['weight']")))
			.updateVia(session);
	}

	/** Defines an inherited facet and an incoming source that conflicts with the reflection's facet or namespace. */
	private static void defineReflectionReplacement(
		@Nonnull EvitaSessionContract session, @Nullable String conflictingAttribute
	) {
		session.defineEntitySchema(CATEGORY)
			.withAttribute(TITLE, String.class, attr -> attr.nullable())
			.updateVia(session);
		session.defineEntitySchema(DESTINATION)
			.withReferenceToEntity(LABELS, CATEGORY, Cardinality.ZERO_OR_MORE,
				ref -> ref.indexedForFiltering().faceted())
			.updateVia(session);
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withReflectedReferenceToEntity("back", DESTINATION, LABELS, ref -> ref.withAttributesInherited()
				.withAttribute("rank", Integer.class, attr -> attr.nullable())
				.withAttribute("priority", Integer.class, attr -> attr.nullable()))
			.updateVia(session);
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withReflectedReferenceToEntity("back", DESTINATION, LABELS, ref ->
				ref.withSortableAttributeCompound("rankOrder", attributeElement("rank"), attributeElement("priority")))
			.updateVia(session);
		session.defineEntitySchema(SOURCE)
			.withReferenceToEntity(LABELS, CATEGORY, Cardinality.ZERO_OR_MORE, ref -> {
				ref.indexedForFiltering().faceted();
				if (conflictingAttribute == null) {
					ref.facetedPartially(ExpressionFactory.parse(
						"($reference.referencedEntity.attributes['title'] ?? '') == 'SHOWN'"
					));
				} else {
					ref.withAttribute(conflictingAttribute, Integer.class, attr -> attr.nullable());
				}
			})
			.updateVia(session);
	}

	/** Checks both lookup maps, the effective schema, trigger routing and published header around the refusal. */
	private static void assertReplacementRefusedAndUnchanged(
		@Nonnull Evita evita, @Nonnull Consumer<EvitaSessionContract> refuse
	) {
		final Catalog catalog = getCatalog(evita);
		final EntityCollection incoming = catalog.getCollectionForEntityOrThrowException(SOURCE);
		final EntityCollection destination = catalog.getCollectionForEntityOrThrowException(DESTINATION);
		final CatalogHeader<?, ?> publishedHeader = catalog.getPersistenceService()
			.getCatalogHeader(catalog.getVersion());
		final EntityCollectionHeader incomingHeader = incoming.getEntityCollectionHeader();
		final EntityCollectionHeader destinationHeader = destination.getEntityCollectionHeader();
		final Map<String, EntitySchemaContract> originalIndex = Map.copyOf(catalog.getEntitySchemaIndex());
		final List<String> originalTriggerOwners = triggerOwners(catalog.getExpressionTriggerRegistry(), CATEGORY);
		final EvitaInternalSessionContract session =
			(EvitaInternalSessionContract) evita.createReadWriteSession(TEST_CATALOG);
		try {
			session.execute(active -> {
				refuse.accept(active);
				assertAll(
					() -> assertSame(incoming, catalog.getCollectionForEntityOrThrowException(SOURCE)),
					() -> assertSame(destination, catalog.getCollectionForEntityOrThrowException(DESTINATION)),
					() -> assertSame(incoming, catalog.getCollectionForEntityPrimaryKeyOrThrowException(
						incoming.getEntityTypePrimaryKey())),
					() -> assertSame(destination, catalog.getCollectionForEntityPrimaryKeyOrThrowException(
						destination.getEntityTypePrimaryKey())),
					() -> assertEquals(originalIndex, catalog.getEntitySchemaIndex()),
					() -> assertEquals(originalTriggerOwners,
						triggerOwners(catalog.getExpressionTriggerRegistry(), CATEGORY)),
					() -> assertEquals(incomingHeader, incoming.getEntityCollectionHeader()),
					() -> assertEquals(destinationHeader, destination.getEntityCollectionHeader()),
					() -> assertEquals(publishedHeader,
						catalog.getPersistenceService().getCatalogHeader(catalog.getVersion())),
					() -> assertOriginalReflection(evita)
				);
			});
		} finally {
			closeAfterRefusal(session);
		}
		evita.queryCatalog(TEST_CATALOG, active -> {
			assertEquals(Set.of(SOURCE, DESTINATION, CATEGORY), Set.copyOf(active.getAllEntityTypes()));
			assertOriginalReflection(evita);
		});
		assertEquals(publishedHeader, catalog.getPersistenceService().getCatalogHeader(catalog.getVersion()));
	}

	/** Closes the warm-up writer or completes the rollback of the live writer. */
	private static void closeAfterRefusal(@Nonnull EvitaSessionContract session) {
		if (session.isRollbackOnly()) {
			assertThrows(RollbackException.class, session::close);
		} else {
			session.close();
		}
	}

	/** Verifies that the original source still backs the facet and the incoming owner's trigger is unchanged. */
	private static void assertOriginalReflection(@Nonnull Evita evita) {
		final Catalog catalog = getCatalog(evita);
		final ReferenceSchemaContract source = catalog.getCollectionForEntityOrThrowException(DESTINATION).getSchema()
			.getReferenceOrThrowException(LABELS);
		final ReflectedReferenceSchema reflection = assertInstanceOf(
			ReflectedReferenceSchema.class, catalog.getCollectionForEntityOrThrowException(CATEGORY).getSchema()
				.getReferenceOrThrowException("back")
		);
		final ReferenceSchemaContract incoming = catalog.getCollectionForEntityOrThrowException(SOURCE).getSchema()
			.getReferenceOrThrowException(LABELS);
		assertAll(
			() -> assertTrue(reflection.isBoundTo(source)),
			() -> assertTrue(reflection.isFacetedInScope(Scope.LIVE)),
			() -> assertEquals(Set.of("rank", "priority"), reflection.getAttributes().keySet()),
			() -> assertEquals(Set.of("rankOrder"), reflection.getSortableAttributeCompounds().keySet()),
			() -> assertEquals(incoming.getFacetedPartiallyInScopes().isEmpty() ? List.of() : List.of(SOURCE),
				triggerOwners(catalog.getExpressionTriggerRegistry(), CATEGORY))
		);
	}

	/** Resolves the same surviving collection and its rebound source by name and by the incoming key. */
	private static void assertReplacementKeys(@Nonnull Catalog catalog, int incomingKey, int displacedKey) {
		final EntityCollection named = catalog.getCollectionForEntityOrThrowException(DESTINATION);
		final EntityCollection keyed = catalog.getCollectionForEntityPrimaryKeyOrThrowException(incomingKey);
		final ReflectedReferenceSchema reflection = assertInstanceOf(
			ReflectedReferenceSchema.class, named.getSchema().getReferenceOrThrowException("categories")
		);
		assertAll(
			() -> assertThrows(CollectionNotFoundException.class,
				() -> catalog.getCollectionForEntityPrimaryKeyOrThrowException(displacedKey)),
			() -> assertSame(named, keyed),
			() -> assertTrue(reflection.isBoundTo(catalog.getCollectionForEntityOrThrowException(CATEGORY)
				.getSchema().getReferenceOrThrowException("sources")))
		);
	}

	/**
	 * Creates a conditional facet and categories accepted and rejected by its expression.
	 *
	 * @param session the warm-up session
	 */
	static void createFacetedOwner(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(CATEGORY)
			.withoutGeneratedPrimaryKey()
			.withAttribute(TITLE, String.class, attribute -> attribute.filterable().nullable())
			.updateVia(session);
		session.defineEntitySchema(SOURCE)
			.withoutGeneratedPrimaryKey()
			.withReferenceToEntity(
				LABELS, CATEGORY, Cardinality.ZERO_OR_MORE,
				reference -> reference.indexedForFiltering().faceted().facetedPartially(
					ExpressionFactory.parse("($reference.referencedEntity.attributes['title'] ?? '') == 'SHOWN'")
				)
			)
			.updateVia(session);
		session.createNewEntity(CATEGORY, 1).setAttribute(TITLE, "SHOWN").upsertVia(session);
		session.createNewEntity(CATEGORY, 2).setAttribute(TITLE, "HIDDEN").upsertVia(session);
		session.createNewEntity(SOURCE, 1).setReference(LABELS, 1).upsertVia(session);
	}

	/**
	 * Queries the entity IDs selected by a category facet on the surviving collection.
	 *
	 * @param evita the running engine
	 * @param category the primary key of the category
	 * @return the selected owners
	 */
	@Nonnull
	static List<Integer> findFacetOwners(@Nonnull Evita evita, int category) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.queryList(
				query(
					collection(DESTINATION), filterBy(userFilter(facetHaving(LABELS, entityPrimaryKeyInSet(category))))
				),
				EntityReferenceContract.class
			).stream().map(EntityReferenceContract::getPrimaryKey).toList();
		});
	}

	/**
	 * Checks that only the surviving facet owner is indexed and registered for the category.
	 *
	 * @param evita the running engine
	 */
	static void assertFacetTriggers(@Nonnull Evita evita) {
		final Catalog catalog = getCatalog(evita);
		final CatalogExpressionTriggerRegistry registry = catalog.getExpressionTriggerRegistry();
		assertAll(
			() -> assertEquals(Set.of(CATEGORY, DESTINATION), catalog.getEntitySchemaIndex().keySet()),
			() -> assertEquals(
				Set.of(LABELS, "categories"), catalog.getEntitySchemaIndex().get(DESTINATION).getReferences().keySet(),
				"The schema index must contain the surviving collection's references"
			),
			() -> assertNull(registry.getLocalTrigger(SOURCE, LABELS, Scope.LIVE), "The old local trigger remains"),
			() -> assertNull(
				registry.getLocalTrigger(DESTINATION, LINK_TO_SOURCE, Scope.LIVE), "The discarded reference remains"
			),
			() -> assertNotNull(
				registry.getLocalTrigger(DESTINATION, LABELS, Scope.LIVE), "The local trigger is missing"
			),
			() -> assertEquals(
				List.of(DESTINATION), triggerOwners(registry, CATEGORY), "The category must trigger the surviving owner"
			),
			() -> assertTrue(triggerOwners(registry, SOURCE).isEmpty(), "The source must have no dependent triggers"),
			() -> assertTrue(
				triggerOwners(registry, DESTINATION).isEmpty(), "The discarded reference must leave no trigger"
			)
		);
	}

	/**
	 * Adds an occupied destination with a managed reference to the source.
	 *
	 * @param session the warm-up session
	 */
	private static void createReplacementFixture(@Nonnull EvitaSessionContract session) {
		createFacetedOwner(session);
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withReferenceToEntity("sources", SOURCE, Cardinality.ZERO_OR_MORE,
				reference -> reference.indexedForFiltering().withDescription("Source links"))
			.updateVia(session);
		session.getEntitySchemaOrThrowException(SOURCE).openForWrite()
			.withReflectedReferenceToEntity("categories", CATEGORY, "sources")
			.updateVia(session);
		session.defineEntitySchema(DESTINATION)
			.withoutGeneratedPrimaryKey()
			.withReferenceToEntity(
				LINK_TO_SOURCE, SOURCE, Cardinality.ZERO_OR_MORE, reference -> reference.indexedForFiltering()
			)
			.updateVia(session);
		session.createNewEntity(DESTINATION, 99).setReference(LINK_TO_SOURCE, 1).upsertVia(session);
	}

	/**
	 * Writes a reference the facet expression rejects, then checks the schema, triggers and facet membership.
	 *
	 * @param evita the running engine
	 * @param owner the primary key of the new owner
	 */
	private static void assertReplacementFacet(@Nonnull Evita evita, int owner) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(DESTINATION, owner).setReference(LABELS, 2).upsertVia(session);
		});
		assertAll(
			() -> assertEquals(List.of(1), findFacetOwners(evita, 1), "The accepted category must still facet owner 1"),
			() -> {
				final List<Integer> owners = findFacetOwners(evita, 2);
				assertFalse(
					owners.contains(owner), () -> "The rejected category faceted owner " + owner + ": " + owners
				);
			},
			() -> assertFacetTriggers(evita)
		);
	}

	/**
	 * Creates a reference histogram whose target is in the same collection as its owner.
	 *
	 * @param session the warm-up session
	 */
	private static void createSelfReferenceOwner(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(SOURCE)
			.withoutGeneratedPrimaryKey()
			.withAttribute(WEIGHT, Integer.class, attribute -> attribute.filterable().nullable())
			.updateVia(session);
		session.getEntitySchemaOrThrowException(SOURCE).openForWrite()
			.withReferenceToEntity(
				PARENT, SOURCE, Cardinality.ZERO_OR_MORE,
				reference -> reference.indexedForFilteringAndPartitioning()
					.bucketed(WEIGHT, ExpressionFactory.parse("$reference.referencedEntity.attributes['weight']"))
			)
			.updateVia(session);
		session.createNewEntity(SOURCE, 1).setAttribute(WEIGHT, 10).upsertVia(session);
		session.createNewEntity(SOURCE, 2).setReference(PARENT, 1).upsertVia(session);
	}

	/**
	 * Looks for the owner in a bucket of the reference histogram.
	 *
	 * @param catalog the running catalog
	 * @param ownerType the collection holding the histogram
	 * @param weight the histogram bucket
	 * @return whether the bucket contains owner 2
	 */
	private static boolean isInWeightBucket(@Nonnull Catalog catalog, @Nonnull String ownerType, int weight) {
		final ReferencedTypeEntityIndex index = (ReferencedTypeEntityIndex) IndexingTestSupport
			.getReferencedEntityTypeIndex(
				catalog.getCollectionForEntity(ownerType).orElseThrow(), Scope.LIVE, PARENT
			);
		assertNotNull(index, "The reference index must exist");
		final FilterIndex buckets = index.getHistogramFilterIndex(WEIGHT, null);
		assertNotNull(buckets, "The weight histogram must exist");
		return buckets.getRecordsEqualTo(weight).contains(2);
	}

	/**
	 * Checks the stored self-reference in a new session and the routing of both kinds of trigger.
	 *
	 * @param evita the running engine
	 */
	private static void assertRetargetedSelfReference(@Nonnull Evita evita) {
		final Catalog catalog = getCatalog(evita);
		final CatalogExpressionTriggerRegistry registry = catalog.getExpressionTriggerRegistry();
		final String target = evita.queryCatalog(TEST_CATALOG, session -> {
			return session.getEntitySchemaOrThrowException(DESTINATION).getReferenceOrThrowException(PARENT)
				.getReferencedEntityType();
		});
		assertAll(
			() -> assertEquals(DESTINATION, target, "The self-reference must target the renamed collection"),
			() -> assertEquals(Set.of(DESTINATION), catalog.getEntitySchemaIndex().keySet()),
			() -> assertTrue(registry.getLocalHistogramTriggers(SOURCE, PARENT, Scope.LIVE).isEmpty()),
			() -> assertTrue(triggerOwners(registry, SOURCE).isEmpty(), "The old target must have no triggers"),
			() -> assertEquals(
				1, registry.getLocalHistogramTriggers(DESTINATION, PARENT, Scope.LIVE).size(),
				"The renamed collection must own the histogram trigger"
			),
			() -> assertEquals(List.of(DESTINATION), triggerOwners(registry, DESTINATION))
		);
	}

	/**
	 * Describes the changes in the schema batch, in the order each mutation reaches the WAL.
	 *
	 * @return the rename and reference removal
	 */
	@Nonnull
	private static LocalCatalogSchemaMutation[] renameAndRemoveSelfReference() {
		return new LocalCatalogSchemaMutation[]{
			new ModifyEntitySchemaNameMutation(SOURCE, DESTINATION, false),
			new ModifyEntitySchemaMutation(DESTINATION, new RemoveReferenceSchemaMutation(PARENT))
		};
	}

	/**
	 * Verifies that the batch left only the renamed collection and removed its self-reference and histogram triggers.
	 *
	 * @param evita the running engine
	 */
	private static void assertSelfReferenceRemoved(@Nonnull Evita evita) {
		final Catalog catalog = getCatalog(evita);
		final CatalogExpressionTriggerRegistry registry = catalog.getExpressionTriggerRegistry();
		evita.queryCatalog(TEST_CATALOG, session -> {
			assertTrue(
				session.getEntitySchemaOrThrowException(DESTINATION).getReference(PARENT).isEmpty(),
				"The reference removal must be applied to the renamed collection"
			);
			return null;
		});
		assertAll(
			() -> assertEquals(Set.of(DESTINATION), catalog.getEntitySchemaIndex().keySet()),
			() -> assertTrue(registry.getLocalHistogramTriggers(SOURCE, PARENT, Scope.LIVE).isEmpty()),
			() -> assertTrue(registry.getLocalHistogramTriggers(DESTINATION, PARENT, Scope.LIVE).isEmpty()),
			() -> assertTrue(triggerOwners(registry, SOURCE).isEmpty(), "The old target must have no triggers"),
			() -> assertTrue(triggerOwners(registry, DESTINATION).isEmpty(), "The new target must have no triggers")
		);
	}

	/**
	 * Lists owners of expression triggers that read attributes of the specified target.
	 *
	 * @param registry the catalog's expression trigger registry
	 * @param target the referenced entity type
	 * @return the registered owner types
	 */
	@Nonnull
	private static List<String> triggerOwners(
		@Nonnull CatalogExpressionTriggerRegistry registry, @Nonnull String target
	) {
		return registry.getTriggersFor(target, DependencyType.REFERENCED_ENTITY_ATTRIBUTE)
			.stream().map(ExpressionIndexTrigger::getOwnerEntityType).sorted().toList();
	}

	/**
	 * Gets the catalog for index and registry assertions.
	 *
	 * @param evita the running engine
	 * @return the loaded catalog
	 */
	@Nonnull
	private static Catalog getCatalog(@Nonnull Evita evita) {
		return (Catalog) evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
	}

	/**
	 * Applies schema changes using a running engine and checks both the in-memory and checkpointed state.
	 *
	 * @param state the state of the catalog for the changes
	 * @param fixture the schema and data to seed before the changes
	 * @param change the schema changes to apply
	 * @param beforeRestart assertion on the running engine
	 * @param afterRestart assertion on the restarted engine
	 */
	private void runAndRestart(
		@Nonnull CatalogState state,
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull Consumer<Evita> change,
		@Nonnull Consumer<Evita> beforeRestart,
		@Nonnull Consumer<Evita> afterRestart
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
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				change.accept(evita);
				beforeRestart.accept(evita);
				versionBeforeClose = getCatalog(evita).getVersion();
			}
			if (state == CatalogState.ALIVE) {
				assertCheckpointReached(configuration, TEST_CATALOG, versionBeforeClose);
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow(), "Catalog after restart");
				afterRestart.accept(evita);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Verifies a WAL replay that successfully opens the catalog. */
	private void replayFromWal(
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull Consumer<Evita> afterReplay,
		@Nonnull LocalCatalogSchemaMutation... mutations
	) {
		replayFromWal(
			SOURCE, fixture, CatalogState.ALIVE, (evita, originalKey) -> afterReplay.accept(evita), mutations
		);
	}

	/**
	 * Appends the schema mutations beyond the published checkpoint and starts an engine that must replay them.
	 * The append is done offline so incorporation during the original engine's shutdown cannot publish the change.
	 *
	 * @param entityType the collection to use for initializing the WAL and resolving the original key
	 * @param fixture the schema and data to publish before appending
	 * @param expectedState the catalog state after startup attempts to replay
	 * @param afterReplay assertions on the recovered catalog or replay failure, with the original collection key
	 * @param mutations the mutations to commit together in the WAL
	 */
	private void replayFromWal(
		@Nonnull String entityType,
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull CatalogState expectedState,
		@Nonnull ObjIntConsumer<Evita> afterReplay,
		@Nonnull LocalCatalogSchemaMutation... mutations
	) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final CatalogSchemaContract catalogSchema;
			final EntitySchemaContract sourceSchema;
			final int originalKey;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, fixture);
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				// Initialize the live WAL with a data transaction.
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(entityType, 10).upsertVia(session);
				});
				originalKey = getCatalog(evita).toEntityTypePrimaryKey(entityType);
				try (EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
					catalogSchema = session.getCatalogSchema();
					sourceSchema = session.getEntitySchemaOrThrowException(entityType);
				}
			}
			final long appendedVersion = appendSchemaTransactionToWal(
				configuration, TEST_CATALOG, catalogSchema, name -> entityType.equals(name) ? sourceSchema : null,
				mutations
			);
			final CatalogBootstrap checkpoint = lastBootstrap(configuration, TEST_CATALOG);
			assertTrue(
				checkpoint.catalogVersion() < appendedVersion,
				"The schema transaction must be beyond the published checkpoint"
			);
			try (Evita evita = new Evita(configuration)) {
				if (expectedState == CatalogState.CORRUPTED) {
					assertThrows(Exception.class, evita::waitUntilFullyInitialized);
				} else {
					evita.waitUntilFullyInitialized();
				}
				assertEquals(expectedState, evita.getCatalogState(TEST_CATALOG).orElseThrow(), "Catalog after replay");
				afterReplay.accept(evita, originalKey);
			}
			if (expectedState == CatalogState.CORRUPTED) {
				assertEquals(checkpoint, lastBootstrap(configuration, TEST_CATALOG));
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}
}
