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

import io.evitadb.api.CatalogContract;
import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.exception.ConflictingCatalogMutationException;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.*;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.*;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static io.evitadb.api.TransactionContract.CommitBehavior.WAIT_FOR_CHANGES_VISIBLE;
import static io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator.SUBSTRING_SEARCH;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies schema changes made in a read-write session that was opened before another session committed. Such a session
 * works with the catalog version it was opened with, so its schema changes have to apply to that version as well: the
 * session sees them, it sees nothing that was committed later, and their conflicts are detected when it commits.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Schema changes in a session older than the last commit")
@Tag(ENGINE)
@Tag(SCHEMA)
@Tag(TRANSACTION)
class SchemaChangeInOlderSessionTest implements EvitaTestSupport {
	private static final String CATEGORY = "Category";
	private static final String NOTE = "Note";
	private static final String BRAND = "Brand";
	private static final String ATTRIBUTE_OWN = "own";
	private static final String ATTRIBUTE_LATER = "later";
	private static final String DESCRIPTION = "changed";

	private TestPaths paths;
	private Evita evita;

	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("SchemaChangeInOlderSession");
		this.evita = new Evita(configuration());
		createLiveCatalog(TEST_CATALOG);
	}

	@AfterEach
	void tearDown() {
		if (this.evita != null && this.evita.isActive()) {
			this.evita.close();
		}
		cleanupTestPaths(this.paths);
	}

	/**
	 * The other session commits a change that does not conflict with the one of the older session.
	 */
	@Nested
	@DisplayName("After another session has stored an entity")
	class AfterUnrelatedCommit {

		@Test
		@DisplayName("A new collection can be defined, filled and committed")
		void shouldStoreNewCollectionWhenAnotherSessionHasCommitted() {
			final EvitaSessionContract older = openSessionBefore(SchemaChangeInOlderSessionTest::storeNote);

			older.defineEntitySchema(BRAND)
				.withoutGeneratedPrimaryKey()
				.withAttribute(ATTRIBUTE_OWN, String.class)
				.updateVia(older);
			older.createNewEntity(BRAND, 1).setAttribute(ATTRIBUTE_OWN, "acme").upsertVia(older);
			assertEquals(1, older.getEntityCollectionSize(BRAND));
			assertEquals(0, older.getEntityCollectionSize(NOTE), "The session must not see the later commit.");
			older.close();

			reopen();
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntitySchemaOrThrowException(BRAND).getAttribute(ATTRIBUTE_OWN).isPresent());
				assertEquals(1, session.getEntityCollectionSize(BRAND));
				assertEquals(1, session.getEntityCollectionSize(NOTE));
			});
		}

		@Test
		@DisplayName("A changed collection schema is visible to its writer and is committed")
		void shouldSeeOwnAttributeWhenAnotherSessionHasCommitted() {
			final EvitaSessionContract older = openSessionBefore(SchemaChangeInOlderSessionTest::storeNote);

			addAttribute(older, CATEGORY, ATTRIBUTE_OWN);
			assertTrue(hasAttribute(older, CATEGORY, ATTRIBUTE_OWN));
			older.close();

			evita().queryCatalog(TEST_CATALOG, session -> {
				assertTrue(hasAttribute(session, CATEGORY, ATTRIBUTE_OWN));
			});
		}

		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("A changed catalog schema is visible to its writer")
		void shouldSeeOwnDescriptionWhenAnotherSessionHasCommitted(boolean fetch) {
			final EvitaSessionContract older = openSessionBefore(SchemaChangeInOlderSessionTest::storeNote);
			try {
				final int openingVersion = older.getCatalogSchema().version();
				final ModifyCatalogSchemaDescriptionMutation change =
					new ModifyCatalogSchemaDescriptionMutation(DESCRIPTION);
				final int changedVersion = fetch ?
					older.updateAndFetchCatalogSchema(change).version() : older.updateCatalogSchema(change);

				assertEquals(openingVersion + 1, changedVersion);
				assertEquals(changedVersion, older.getCatalogSchema().version());
				assertEquals(DESCRIPTION, older.getCatalogSchema().getDescription());
			} finally {
				rollBack(older);
			}
		}

		@Test
		@DisplayName("An invalid schema is still refused at the close")
		void shouldRefuseInvalidSchemaWhenAnotherSessionHasCommitted() {
			final EvitaSessionContract older = openSessionBefore(SchemaChangeInOlderSessionTest::storeNote);

			older.getEntitySchemaOrThrowException(CATEGORY)
				.openForWrite()
				.withReferenceToEntity("brand", BRAND, Cardinality.ZERO_OR_ONE)
				.updateVia(older);

			assertThrows(RollbackException.class, older::close, "The reference points to a missing collection.");
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntitySchemaOrThrowException(CATEGORY).getReference("brand").isEmpty());
			});
		}
	}

	/**
	 * Both sessions change the schema. The one that commits later is refused unless the changes are independent.
	 */
	@Nested
	@DisplayName("After another session has changed the schema")
	class AfterSchemaCommit {

		@Test
		@DisplayName("The change of the same collection is refused as a conflict")
		void shouldRefuseChangeWhenAnotherSessionHasChangedSameCollection() {
			final EvitaSessionContract older = openSessionBefore(
				session -> addAttribute(session, CATEGORY, ATTRIBUTE_LATER)
			);

			addAttribute(older, CATEGORY, ATTRIBUTE_OWN);
			assertTrue(hasAttribute(older, CATEGORY, ATTRIBUTE_OWN));
			assertFalse(hasAttribute(older, CATEGORY, ATTRIBUTE_LATER), "The session must not see the later commit.");

			assertThrows(ConflictingCatalogMutationException.class, older::close);
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertTrue(hasAttribute(session, CATEGORY, ATTRIBUTE_LATER));
				assertFalse(hasAttribute(session, CATEGORY, ATTRIBUTE_OWN));
			});
		}

		@Test
		@DisplayName("The definition of the same new collection is refused as a conflict")
		void shouldRefuseCollectionWhenAnotherSessionHasDefinedIt() {
			final EvitaSessionContract older = openSessionBefore(
				session -> session.defineEntitySchema(BRAND)
					.withAttribute(ATTRIBUTE_LATER, String.class, AttributeSchemaEditor::nullable)
					.updateVia(session)
			);

			assertTrue(older.getEntitySchema(BRAND).isEmpty());
			older.defineEntitySchema(BRAND)
				.withAttribute(ATTRIBUTE_OWN, String.class, AttributeSchemaEditor::nullable)
				.updateVia(older);
			assertFalse(hasAttribute(older, BRAND, ATTRIBUTE_LATER), "The session must not see the later commit.");

			assertThrows(ConflictingCatalogMutationException.class, older::close);
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertTrue(hasAttribute(session, BRAND, ATTRIBUTE_LATER));
				assertFalse(hasAttribute(session, BRAND, ATTRIBUTE_OWN));
			});
		}

		@Test
		@DisplayName("The change of the catalog schema is refused as a conflict")
		void shouldRefuseDescriptionWhenAnotherSessionHasChangedCatalogSchema() {
			final EvitaSessionContract older = openSessionBefore(
				session -> session.getCatalogSchema().openForWrite()
					.withAttribute(ATTRIBUTE_LATER, String.class).updateVia(session)
			);

			final SealedCatalogSchema changed = older.getCatalogSchema().openForWrite()
				.withDescription(DESCRIPTION).updateAndFetchVia(older);
			assertEquals(DESCRIPTION, changed.getDescription());
			assertTrue(
				changed.getAttribute(ATTRIBUTE_LATER).isEmpty(), "The session must not see the later commit."
			);

			assertThrows(ConflictingCatalogMutationException.class, older::close);
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getCatalogSchema().getAttribute(ATTRIBUTE_LATER).isPresent());
				assertNull(session.getCatalogSchema().getDescription());
			});
		}

		@Test
		@DisplayName("Two new collections of two sessions are both stored")
		void shouldStoreBothCollectionsWhenSessionsDefineDifferentOnes() {
			final EvitaSessionContract older = openSessionBefore(session -> {
				session.defineEntitySchema("Store").withoutGeneratedPrimaryKey().updateVia(session);
				session.createNewEntity("Store", 1).upsertVia(session);
			});

			older.defineEntitySchema(BRAND).withoutGeneratedPrimaryKey().updateVia(older);
			older.createNewEntity(BRAND, 1).upsertVia(older);
			older.createNewEntity(BRAND, 2).upsertVia(older);
			assertTrue(older.getEntitySchema("Store").isEmpty());
			older.close();

			reopen();
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertEquals(1, session.getEntityCollectionSize("Store"));
				assertEquals(2, session.getEntityCollectionSize(BRAND));
			});
		}
	}

	/**
	 * The name of the catalog no longer belongs to the catalog the session was opened with.
	 */
	@Nested
	@DisplayName("After the catalog has been renamed or replaced")
	class AfterCatalogNameHasMoved {

		@Test
		@DisplayName("A session of the replaced catalog cannot change the new one")
		void shouldRefuseChangeWhenCatalogHasBeenReplaced() {
			createLiveCatalog("replacement");
			final EvitaSessionContract older =
				evita().createReadWriteSession(TEST_CATALOG);

			evita().replaceCatalog("replacement", TEST_CATALOG);

			assertThrows(InstanceTerminatedException.class, () -> older.defineEntitySchema(BRAND));
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntitySchema(BRAND).isEmpty());
			});
		}

		@Test
		@DisplayName("A session of the renamed catalog is closed")
		void shouldRefuseChangeWhenCatalogHasBeenRenamed() {
			final EvitaSessionContract older =
				evita().createReadWriteSession(TEST_CATALOG);

			evita().renameCatalog(TEST_CATALOG, "renamed");

			assertThrows(InstanceTerminatedException.class, () -> older.defineEntitySchema(BRAND));
			evita().queryCatalog("renamed", session -> {
				assertTrue(session.getEntitySchema(BRAND).isEmpty());
			});
		}
	}

	/**
	 * A warming-up catalog has no transactions and allows one session at a time.
	 */
	@Test
	@DisplayName("A session of a warming-up catalog sees all forms of its schema changes")
	void shouldSeeOwnChangesWhenCatalogIsWarmingUp() {
		this.evita.defineCatalog("warmingUp");
		final CatalogContract catalog = this.evita.getCatalogInstanceOrThrowException("warmingUp");
		this.evita.updateCatalog("warmingUp", session -> {
			assertEquals(CatalogState.WARMING_UP, session.getCatalogState());
			session.defineEntitySchema(BRAND).updateVia(session);
			addAttribute(session, BRAND, ATTRIBUTE_OWN);
			assertTrue(hasAttribute(session, BRAND, ATTRIBUTE_OWN));
			final int version = session.updateCatalogSchema(new ModifyCatalogSchemaDescriptionMutation("first"));
			assertEquals(version, session.getCatalogSchema().version());
			assertEquals("first", session.getCatalogSchema().getDescription());
			assertEquals(
				DESCRIPTION,
				session.updateAndFetchCatalogSchema(new ModifyCatalogSchemaDescriptionMutation(DESCRIPTION))
					.getDescription()
			);
			assertSame(catalog, this.evita.getCatalogInstanceOrThrowException("warmingUp"));
			assertEquals(DESCRIPTION, catalog.getSchema().getDescription());
			session.goLiveAndClose();
		});
		this.evita.queryCatalog("warmingUp", session -> {
			assertTrue(hasAttribute(session, BRAND, ATTRIBUTE_OWN));
			assertEquals(DESCRIPTION, session.getCatalogSchema().getDescription());
		});
	}

	/** Verifies that incompatible schema changes are refused before their WAL entry is written. */
	@Nested
	@DisplayName("Schema changes that conflict with another writer")
	class SchemaCommitConflicts {

		/**
		 * Exercises the name check for two collection creations.
		 *
		 * @param stageFirst whether to stage the losing change before the winning commit
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Collection creations cannot claim the same naming variant")
		void shouldRefuseCollidingCollectionCreations(boolean stageFirst) {
			verifyCommitConflict(
				stageFirst,
				session -> session.defineEntitySchema("abc").updateVia(session),
				session -> session.defineEntitySchema("Abc").updateVia(session),
				session -> {
					assertTrue(session.getAllEntityTypes().contains("abc"));
					assertFalse(session.getAllEntityTypes().contains("Abc"));
				}
			);
		}

		/**
		 * Exercises collection creation and rename with either operation committing first.
		 *
		 * @param stageFirst whether to stage the losing change before the winning commit
		 * @param renameWins whether the rename commits first
		 */
		@ParameterizedTest
		@CsvSource({"true,true", "true,false", "false,true", "false,false"})
		@DisplayName("A collection rename and creation cannot claim the same naming variant")
		void shouldRefuseCollidingRenameAndCreation(boolean stageFirst, boolean renameWins) {
			final Consumer<EvitaSessionContract> create =
				session -> session.defineEntitySchema("abc").updateVia(session);
			final Consumer<EvitaSessionContract> rename =
				session -> assertTrue(session.renameCollection(CATEGORY, "Abc"));
			verifyCommitConflict(
				stageFirst, renameWins ? rename : create, renameWins ? create : rename,
				session -> {
					assertEquals(renameWins, session.getAllEntityTypes().contains("Abc"));
					assertEquals(!renameWins, session.getAllEntityTypes().contains("abc"));
					assertEquals(!renameWins, session.getAllEntityTypes().contains(CATEGORY));
				}
			);
		}

		/**
		 * Exercises a raw rename that allows replacement when the destination does not exist in its snapshot.
		 *
		 * @param renameWins whether the rename commits first
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("A rename allowing overwrite reserves naming variants of a free destination")
		void shouldReserveDestinationWhenOverwriteIsAllowed(boolean renameWins) {
			final Consumer<EvitaSessionContract> create =
				session -> session.defineEntitySchema("abc").updateVia(session);
			final Consumer<EvitaSessionContract> rename =
				session -> session.updateCatalogSchema(new ModifyEntitySchemaNameMutation(CATEGORY, "Abc", true));
			verifyCommitConflict(
				true, renameWins ? rename : create, renameWins ? create : rename,
				session -> {
					assertEquals(renameWins, session.getAllEntityTypes().contains("Abc"));
					assertEquals(!renameWins, session.getAllEntityTypes().contains("abc"));
					assertEquals(!renameWins, session.getAllEntityTypes().contains(CATEGORY));
				}
			);
		}

		/**
		 * Exercises adding a managed target or group against concurrent removal of the collection.
		 *
		 * @param stageFirst whether to stage the losing change before the winning commit
		 * @param removalWins whether removal commits first
		 * @param group whether the removed collection is used as the group
		 */
		@ParameterizedTest
		@CsvSource({
			"true,true,false", "true,false,false", "false,true,false", "false,false,false",
			"true,true,true", "true,false,true", "false,true,true", "false,false,true"
		})
		@DisplayName("Adding a managed target or group conflicts with removing its collection")
		void shouldRefuseReferenceAndCollectionRemoval(boolean stageFirst, boolean removalWins, boolean group) {
			final Consumer<EvitaSessionContract> remove = session -> assertTrue(session.deleteCollection(CATEGORY));
			final Consumer<EvitaSessionContract> reference = session -> {
				final EntitySchemaBuilder owner = session.defineEntitySchema(BRAND);
				if (group) {
					owner.withReferenceTo("link", "external", Cardinality.ZERO_OR_MORE,
						it -> it.withGroupTypeRelatedToEntity(CATEGORY));
				} else {
					owner.withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE);
				}
				owner.updateVia(session);
			};
			verifyCommitConflict(
				stageFirst, removalWins ? remove : reference, removalWins ? reference : remove,
				session -> {
					assertEquals(!removalWins, session.getAllEntityTypes().contains(CATEGORY));
					assertEquals(!removalWins, session.getAllEntityTypes().contains(BRAND));
					if (!removalWins) {
						final ReferenceSchemaContract referenceSchema = session.getEntitySchemaOrThrowException(BRAND)
							.getReference("link").orElseThrow();
						assertEquals(CATEGORY, group ? referenceSchema.getReferencedGroupType() :
							referenceSchema.getReferencedEntityType());
					}
				}
			);
		}

		/**
		 * Exercises the histogram expression that reads schema through the managed reference.
		 *
		 * @param stageFirst whether to stage the losing change before the winning commit
		 * @param renameWins whether renaming the referenced collection commits first
		 */
		@ParameterizedTest
		@CsvSource({"true,true", "true,false", "false,true", "false,false"})
		@DisplayName("A histogram reference conflicts with renaming the collection it reads")
		void shouldRefuseHistogramReferenceAndRenameOfManagedCollection(boolean stageFirst, boolean renameWins) {
			createReferenceOwner();
			evita().updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
					.withAttribute("weight", Integer.class, it -> it.filterable().nullable()).updateVia(session);
				session.createNewEntity(CATEGORY, 1).setAttribute("weight", 10).upsertVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			final Consumer<EvitaSessionContract> rename = session -> assertTrue(
				session.renameCollection(CATEGORY, "RenamedCategory")
			);
			final Consumer<EvitaSessionContract> reference = session ->
				session.getEntitySchemaOrThrowException(BRAND).openForWrite()
					.withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE, it -> it
						.indexedForFilteringAndPartitioning()
						.bucketed(
							"weight",
							ExpressionFactory.parse("$reference.referencedEntity?.attributes['weight']")
						))
					.updateVia(session);
			verifyCommitConflict(
				stageFirst, renameWins ? rename : reference, renameWins ? reference : rename,
				session -> {
					assertEquals(!renameWins, session.getAllEntityTypes().contains(CATEGORY));
					assertEquals(renameWins, session.getAllEntityTypes().contains("RenamedCategory"));
					assertEquals(!renameWins, session.getEntitySchemaOrThrowException(BRAND)
						.getReference("link").isPresent());
				}
			);
		}

		/**
		 * Exercises the emptiness check with an insert carrying only an explicit primary key.
		 *
		 * @param stageFirst whether to stage the losing change before the winning commit
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Adding an accelerator conflicts with a primary-key-only upsert")
		void shouldRefuseAcceleratorWhenPrimaryKeyOnlyUpsertCommitted(boolean stageFirst) {
			evita().updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
					.withAttribute("label", String.class, it -> it.filterable().nullable()).updateVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			final Consumer<EvitaSessionContract> insert = session ->
				session.upsertEntity(new EntityUpsertMutation(CATEGORY, 1, EntityExistence.MAY_EXIST));
			final Consumer<EvitaSessionContract> accelerate = session ->
				session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
					.withAttribute("label", String.class, it -> it.acceleratedFor(SUBSTRING_SEARCH)).updateVia(session);
			verifyCommitConflict(
				stageFirst, insert, accelerate,
				session -> {
					assertEquals(1, session.getEntityCollectionSize(CATEGORY));
					assertTrue(session.getEntitySchemaOrThrowException(CATEGORY)
						.getAttribute("label").orElseThrow().getAccelerators().isEmpty());
				}
			);
		}

		/**
		 * Exercises two owners introducing references to the same managed target.
		 *
		 * @param stageFirst whether to stage the losing change before the winning commit
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Two new managed references to the same collection conflict")
		void shouldRefuseSecondReferenceWhenWritersChooseSameManagedCollection(boolean stageFirst) {
			createReferenceOwner();
			verifyCommitConflict(
				stageFirst,
				session -> session.getEntitySchemaOrThrowException(BRAND).openForWrite()
					.withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE).updateVia(session),
				session -> session.getEntitySchemaOrThrowException(NOTE).openForWrite()
					.withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE).updateVia(session),
				session -> {
					assertTrue(session.getEntitySchemaOrThrowException(BRAND).getReference("link").isPresent());
					assertTrue(session.getEntitySchemaOrThrowException(NOTE).getReference("link").isEmpty());
				}
			);
		}

		/**
		 * Exercises a histogram on an existing reference against changes to its source attribute.
		 *
		 * @param expressionWins whether adding the expression commits first
		 * @param remove whether to remove the source attribute or its filterability
		 */
		@ParameterizedTest
		@CsvSource({"true,true", "false,true", "true,false", "false,false"})
		@DisplayName("An existing reference histogram depends on its source attribute")
		void shouldRefuseHistogramWhenItsSourceAttributeChanges(boolean expressionWins, boolean remove) {
			createExpressionReference();
			final Consumer<EvitaSessionContract> histogram = session ->
				session.getEntitySchemaOrThrowException(BRAND).openForWrite()
					.withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE, it -> it.bucketed(
						"weight", ExpressionFactory.parse("$reference.referencedEntity?.attributes['weight']")
					)).updateVia(session);
			final Consumer<EvitaSessionContract> change = session -> {
				final EntitySchemaBuilder target = session.getEntitySchemaOrThrowException(CATEGORY).openForWrite();
				if (remove) {
					target.withoutAttribute("weight");
				} else {
					target.withAttribute("weight", Integer.class, AttributeSchemaEditor::nonFilterable);
				}
				target.updateVia(session);
			};
			verifyCommitConflict(
				true, expressionWins ? histogram : change, expressionWins ? change : histogram,
				session -> assertEquals(expressionWins, session.getEntitySchemaOrThrowException(BRAND)
					.getReferenceOrThrowException("link").getHistogramIndexDefinitions(Scope.LIVE)
					.containsKey("weight"))
			);
		}

		/**
		 * Exercises enabling inheritance alongside a change that would shadow an existing local attribute.
		 *
		 * @param reflectionWins whether enabling inheritance commits first
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Changing inheritance can introduce an attribute collision")
		void shouldRefuseInheritanceWhenSourceAddsConflictingAttribute(boolean reflectionWins) {
			createReflectionWithLocalAttribute();
			final Consumer<EvitaSessionContract> inherit = SchemaChangeInOlderSessionTest::inheritAttributes;
			final Consumer<EvitaSessionContract> source = SchemaChangeInOlderSessionTest::addCollidingAttribute;
			verifyCommitConflict(
				true, reflectionWins ? inherit : source, reflectionWins ? source : inherit,
				session -> assertEquals(!reflectionWins, session.getEntitySchemaOrThrowException(BRAND)
					.getReferenceOrThrowException("link").getAttribute("rank").isPresent())
			);
		}

		/**
		 * Exercises conflicting rename destinations on a source and an existing reflection.
		 *
		 * @param reflectionWins whether the reflected compound rename commits first
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("A reflected compound rename depends on the inherited compound namespace")
		void shouldRefuseCompoundRenameWhenInheritedCompoundUsesDestination(boolean reflectionWins) {
			createReferenceOwner();
			evita().updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException(BRAND).openForWrite()
					.withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE,
						it -> it.indexedForFilteringAndPartitioning()
							.withAttribute("rank", Integer.class)
							.withAttribute("weight", Integer.class)
							.withSortableAttributeCompound("sourceOrder", AttributeElement.attributeElement("rank"),
								AttributeElement.attributeElement("weight"))).updateVia(session);
				session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
					.withReflectedReferenceToEntity("back", BRAND, "link",
						it -> it.withAttribute("priority", Integer.class)
							.withAttribute("score", Integer.class)
							.withSortableAttributeCompound("localOrder", AttributeElement.attributeElement("priority"),
								AttributeElement.attributeElement("score"))).updateVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			evita().updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
					.withReflectedReferenceToEntity("back", BRAND, "link",
						it -> it.withAttributesInherited()).updateVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			final Consumer<EvitaSessionContract> source = session ->
				session.updateEntitySchema(new ModifyEntitySchemaMutation(BRAND,
					new ModifyReferenceSortableAttributeCompoundSchemaMutation("link",
						new ModifySortableAttributeCompoundSchemaNameMutation("sourceOrder", "sharedOrder"))));
			final Consumer<EvitaSessionContract> reflection = session ->
				session.updateEntitySchema(new ModifyEntitySchemaMutation(CATEGORY,
					new ModifyReferenceSortableAttributeCompoundSchemaMutation("back",
						new ModifySortableAttributeCompoundSchemaNameMutation("localOrder", "sharedOrder"))));
			verifyCommitConflict(
				true, reflectionWins ? reflection : source, reflectionWins ? source : reflection,
				session -> assertEquals(!reflectionWins, session.getEntitySchemaOrThrowException(BRAND)
					.getReferenceOrThrowException("link").getSortableAttributeCompound("sharedOrder").isPresent())
			);
		}

		/**
		 * A reference only depends on the target schema, so its writer can commit alongside a target entity.
		 *
		 * @param stageFirst whether to stage the reference before the entity commits
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("A managed reference can commit alongside an entity write in its target")
		void shouldCommitManagedReferenceWhenTargetEntityWasWritten(boolean stageFirst) {
			createReferenceOwner();
			try (EvitaSessionContract older = evita().createReadWriteSession(TEST_CATALOG)) {
				final Consumer<EvitaSessionContract> reference = session ->
					session.getEntitySchemaOrThrowException(BRAND).openForWrite()
						.withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE).updateVia(session);
				if (stageFirst) {
					reference.accept(older);
				}
				evita().updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(CATEGORY, 1).upsertVia(session);
				}, WAIT_FOR_CHANGES_VISIBLE);
				if (!stageFirst) {
					reference.accept(older);
				}
				awaitVisible(older);
			}
			reopen();
			assertEquals(CatalogState.ALIVE, evita().getCatalogState(TEST_CATALOG).orElseThrow());
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertEquals(1, session.getEntityCollectionSize(CATEGORY));
				assertTrue(session.getEntitySchemaOrThrowException(BRAND).getReference("link").isPresent());
			});
		}
	}

	/**
	 * Creates the existing collection on which a test can introduce or change a reference.
	 */
	private void createReferenceOwner() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(BRAND).withoutGeneratedPrimaryKey().updateVia(session);
		}, WAIT_FOR_CHANGES_VISIBLE);
	}

	/** Verifies that conflicts are detected before replay against the winning catalog version. */
	@Nested
	@DisplayName("Schema dependencies across commits")
	class SchemaDependenciesAcrossCommits {

		/** A raw collection edit can define the collection under catalog schema evolution. */
		@Test
		@DisplayName("An implicitly created collection reserves its naming variants")
		void shouldRefuseImplicitCreationWhenNamingVariantIsTaken() {
			verifyCommitConflict(
				true, session -> session.defineEntitySchema("abc").updateVia(session),
				session -> session.updateEntitySchema(new ModifyEntitySchemaMutation(
					"Abc", new ModifyEntitySchemaDescriptionMutation("Implicit")
				)),
				session -> {
					assertTrue(session.getAllEntityTypes().contains("abc"));
					assertFalse(session.getAllEntityTypes().contains("Abc"));
				}
			);
		}

		/** Existing collections with distinct names can still change concurrently. */
		@Test
		@DisplayName("Distinct existing collection schemas can change concurrently")
		void shouldCommitWhenExistingCollectionNamesAreDistinct() {
			try (EvitaSessionContract older = openSessionBefore(session -> addAttribute(session, NOTE, "title"))) {
				addAttribute(older, CATEGORY, "label");
			}
			reopen();
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertTrue(hasAttribute(session, CATEGORY, "label"));
				assertTrue(hasAttribute(session, NOTE, "title"));
			});
		}

		/** The histogram reads the target of the reference under its new name in an ordered batch. */
		@Test
		@DisplayName("Renaming a reference in the histogram batch preserves its dependency")
		void shouldRefuseHistogramWhenReferenceIsRenamedInSameBatch() {
			createExpressionReference();
			verifyCommitConflict(
				true, SchemaChangeInOlderSessionTest::removeWeightFilterability,
				session -> session.updateEntitySchema(new ModifyEntitySchemaMutation(
					BRAND, new ModifyReferenceSchemaNameMutation("link", "renamed"), histogram("renamed")
				)),
				session -> {
					assertTrue(session.getEntitySchemaOrThrowException(BRAND).getReference("link").isPresent());
					assertFalse(session.getEntitySchemaOrThrowException(CATEGORY).getAttribute("weight")
						.orElseThrow().isFilterable());
				}
			);
		}

		/**
		 * Exercises historical keys after their reference or owner has changed names or disappeared.
		 *
		 * @param change how the reference moves away from its original name
		 */
		@ParameterizedTest
		@ValueSource(strings = {"renameReference", "removeReference", "renameOwner"})
		@DisplayName("The WAL preserves the histogram dependency after its declaration moves")
		void shouldRefuseSourceChangeWhenHistogramKeysAreEvicted(@Nonnull String change) {
			createExpressionReference();
			prepareConflictWindow();
			verifyCommitConflict(
				false, session -> session.updateEntitySchema(new ModifyEntitySchemaMutation(BRAND, histogram("link"))),
				session -> {
					evita().updateCatalog(TEST_CATALOG, peer -> {
						switch (change) {
							case "renameReference" -> peer.updateEntitySchema(new ModifyEntitySchemaMutation(
								BRAND, new ModifyReferenceSchemaNameMutation("link", "renamed")
							));
							case "removeReference" -> peer.updateEntitySchema(new ModifyEntitySchemaMutation(
								BRAND, new RemoveReferenceSchemaMutation("link")
							));
							case "renameOwner" -> assertTrue(peer.renameCollection(BRAND, "RenamedBrand"));
							default -> throw new AssertionError(change);
						}
					}, WAIT_FOR_CHANGES_VISIBLE);
					evictConflictKeys();
					removeWeightFilterability(session);
				},
				session -> assertTrue(session.getEntitySchemaOrThrowException(CATEGORY)
					.getAttribute("weight").orElseThrow().isFilterable())
			);
		}

		/** A reflection that was renamed after the change cannot be found under the name in the log. */
		@Test
		@DisplayName("The WAL preserves the dependency of a changed reflection after its rename")
		void shouldRefuseSourceChangeWhenKeysOfRenamedReflectionAreEvicted() {
			createReflectionWithLocalAttribute();
			prepareConflictWindow();
			verifyCommitConflict(
				false, SchemaChangeInOlderSessionTest::inheritAttributes,
				session -> {
					evita().updateCatalog(TEST_CATALOG, peer -> {
						peer.updateEntitySchema(new ModifyEntitySchemaMutation(
							CATEGORY, new ModifyReferenceSchemaNameMutation("back", "renamed")
						));
					}, WAIT_FOR_CHANGES_VISIBLE);
					evictConflictKeys();
					addCollidingAttribute(session);
				},
				session -> assertFalse(session.getEntitySchemaOrThrowException(BRAND)
					.getReferenceOrThrowException("link").getAttribute("rank").isPresent())
			);
		}

		/** A rename alone changes nothing that another collection could contradict. */
		@Test
		@DisplayName("An evicted rename of a reference does not conflict with writes elsewhere")
		void shouldCommitWhenOnlyRenameOfReferenceIsEvicted() {
			createExpressionReference();
			prepareConflictWindow();
			try (EvitaSessionContract older = openSessionBefore(session -> session.updateEntitySchema(
				new ModifyEntitySchemaMutation(BRAND, new ModifyReferenceSchemaNameMutation("link", "renamed"))
			))) {
				evictConflictKeys();
				removeWeightFilterability(older);
			}
			reopen();
			evita().queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntitySchemaOrThrowException(BRAND).getReference("renamed").isPresent());
				assertFalse(session.getEntitySchemaOrThrowException(CATEGORY).getAttribute("weight")
					.orElseThrow().isFilterable());
			});
		}

		/**
		 * Exercises declarations for which the writer can determine the correct dependency.
		 *
		 * @param sequence how the reference becomes available to the histogram mutation
		 */
		@ParameterizedTest
		@ValueSource(strings = {"sameBatch", "separateSteps", "renameStep"})
		@DisplayName("An unrelated write can commit alongside a histogram with a resolvable reference")
		void shouldCommitHistogramWhenItsReferenceCanBeResolved(@Nonnull String sequence) {
			if ("renameStep".equals(sequence)) {
				createExpressionReference();
			} else {
				createReferenceOwner();
				evita().updateCatalog(TEST_CATALOG, session -> {
					session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
						.withAttribute("weight", Integer.class, it -> it.filterable().nullable()).updateVia(session);
				}, WAIT_FOR_CHANGES_VISIBLE);
			}
			final EvitaSessionContract older = openSessionBefore(SchemaChangeInOlderSessionTest::storeNote);
			try {
				final CreateReferenceSchemaMutation creation = new CreateReferenceSchemaMutation(
					"link", null, null, Cardinality.ZERO_OR_MORE, CATEGORY, true, null, false, true, false
				);
				switch (sequence) {
					case "sameBatch" -> older.updateEntitySchema(
						new ModifyEntitySchemaMutation(BRAND, creation, histogram("link"))
					);
					case "separateSteps" -> {
						older.updateEntitySchema(new ModifyEntitySchemaMutation(BRAND, creation));
						older.updateEntitySchema(new ModifyEntitySchemaMutation(BRAND, histogram("link")));
					}
					case "renameStep" -> {
						older.updateEntitySchema(new ModifyEntitySchemaMutation(
							BRAND, new ModifyReferenceSchemaNameMutation("link", "renamed")
						));
						older.updateEntitySchema(new ModifyEntitySchemaMutation(BRAND, histogram("renamed")));
					}
					default -> throw new AssertionError(sequence);
				}
				awaitVisible(older);
			} finally {
				if (older.isActive()) {
					rollBack(older);
				}
			}
			reopen();
			assertEquals(CatalogState.ALIVE, evita().getCatalogState(TEST_CATALOG).orElseThrow());
			evita().queryCatalog(TEST_CATALOG, session -> {
				final String referenceName = "renameStep".equals(sequence) ? "renamed" : "link";
				assertTrue(session.getEntitySchemaOrThrowException(BRAND).getReferenceOrThrowException(referenceName)
					.getHistogramIndexDefinitions(Scope.LIVE).containsKey("weight"));
				assertTrue(session.getEntity(NOTE, 1).isPresent());
			});
		}

		/** An evicted catalog-level schema edit still conflicts with a later entity write. */
		@Test
		@DisplayName("An evicted catalog description can be checked for conflicts")
		void shouldRefuseEntityWriteWhenCatalogDescriptionKeyIsEvicted() {
			prepareConflictWindow();
			verifyCommitConflict(
				false, session -> session.updateCatalogSchema(new ModifyCatalogSchemaDescriptionMutation("changed")),
				session -> {
					evictConflictKeys();
					session.createNewEntity(CATEGORY, 1).upsertVia(session);
				},
				session -> {
					assertEquals("changed", session.getCatalogSchema().getDescription());
					assertEquals(0, session.getEntityCollectionSize(CATEGORY));
				}
			);
		}

		/** The WAL must also recover a key emitted by the catalog policy fallback. */
		@Test
		@DisplayName("The catalog policy fallback survives eviction")
		void shouldRefuseEntityWriteWhenCatalogFallbackKeyIsEvicted() {
			evita().updateCatalog(TEST_CATALOG, session -> {
				session.getCatalogSchema().openForWrite()
					.withConflictResolution(new ConflictResolution(ConflictPolicy.CATALOG)).updateVia(session);
				session.getEntitySchemaOrThrowException(NOTE).openForWrite()
					.withConflictResolution(new ConflictResolution(ConflictPolicy.ENTITY)).updateVia(session);
				session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
					.withConflictResolution(new ConflictResolution(ConflictPolicy.NONE)).updateVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			prepareConflictWindow();
			verifyCommitConflict(
				false, session -> session.upsertEntity(
					new EntityUpsertMutation(CATEGORY, 1, EntityExistence.MAY_EXIST)
				),
				session -> {
					evictConflictKeys();
					session.createNewEntity(NOTE, 2).upsertVia(session);
				},
				session -> {
					assertEquals(1, session.getEntityCollectionSize(CATEGORY));
					assertTrue(session.getEntity(NOTE, 2).isEmpty());
				}
			);
		}

		/** An empty update still requires its entity to exist when it is replayed. */
		@Test
		@DisplayName("A primary-key-only update conflicts with removal of its entity")
		void shouldRefuseEmptyUpdateWhenEntityWasRemoved() {
			evita().updateCatalog(TEST_CATALOG, session -> {
				addAttribute(session, CATEGORY, "label");
				session.createNewEntity(CATEGORY, 1).setAttribute("label", "stored").upsertVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			verifyCommitConflict(
				true, session -> assertTrue(session.deleteEntity(CATEGORY, 1)),
				session -> session.upsertEntity(new EntityUpsertMutation(CATEGORY, 1, EntityExistence.MUST_EXIST)),
				session -> assertTrue(session.getEntity(CATEGORY, 1).isEmpty())
			);
		}
	}

	/** Keeps setup schema changes outside the older writer's conflict window. */
	private void prepareConflictWindow() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(NOTE, 99).upsertVia(session);
		}, WAIT_FOR_CHANGES_VISIBLE);
	}

	/** Advances the ring buffer with transactions that do not overlap the older writer. */
	private void evictConflictKeys() {
		for (int i = 0; i < 16; i++) {
			final int pk = 100 + i;
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(NOTE, pk).upsertVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
		}
	}

	/**
	 * Builds a raw change to the histogram on a reference.
	 *
	 * @param referenceName the reference name used in the ordered mutation batch
	 * @return the histogram mutation
	 */
	@Nonnull
	private static SetReferenceSchemaBucketedMutation histogram(@Nonnull String referenceName) {
		return new SetReferenceSchemaBucketedMutation(referenceName, new ScopedHistogramIndexDefinition[]{
			new ScopedHistogramIndexDefinition(Scope.LIVE, "weight",
				ExpressionFactory.parse("$reference.referencedEntity?.attributes['weight']"), null)
		});
	}

	/**
	 * Disables filterability on the histogram source attribute.
	 *
	 * @param session the writer of the source schema
	 */
	private static void removeWeightFilterability(@Nonnull EvitaSessionContract session) {
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withAttribute("weight", Integer.class, AttributeSchemaEditor::nonFilterable).updateVia(session);
	}

	/** Creates a reference and its reflection, which declares an attribute of its own and inherits none. */
	private void createReflectionWithLocalAttribute() {
		createReferenceOwner();
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(BRAND).openForWrite()
				.withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE,
					it -> it.indexedForFilteringAndPartitioning()).updateVia(session);
			session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
				.withReflectedReferenceToEntity("back", BRAND, "link",
					it -> it.withAttribute("rank", String.class)).updateVia(session);
		}, WAIT_FOR_CHANGES_VISIBLE);
	}

	/**
	 * Lets the reflection inherit the attributes of its source.
	 *
	 * @param session the writer of the reflection
	 */
	private static void inheritAttributes(@Nonnull EvitaSessionContract session) {
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withReflectedReferenceToEntity("back", BRAND, "link", it -> it.withAttributesInherited())
			.updateVia(session);
	}

	/**
	 * Adds an attribute to the source that the reflection declares with another type.
	 *
	 * @param session the writer of the source
	 */
	private static void addCollidingAttribute(@Nonnull EvitaSessionContract session) {
		session.getEntitySchemaOrThrowException(BRAND).openForWrite()
			.withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE,
				it -> it.withAttribute("rank", Integer.class)).updateVia(session);
	}

	/** Creates an indexed reference and its managed target before either writer opens. */
	private void createExpressionReference() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
				.withAttribute("weight", Integer.class, it -> it.filterable().nullable()).updateVia(session);
			session.defineEntitySchema(BRAND).withReferenceToEntity("link", CATEGORY, Cardinality.ZERO_OR_MORE,
				it -> it.indexedForFilteringAndPartitioning()).updateVia(session);
		}, WAIT_FOR_CHANGES_VISIBLE);
	}

	/**
	 * Opens both writers at the same version and checks refusal, continued writes and the durable winning state.
	 *
	 * @param stageFirst whether the losing change is staged before the winning commit
	 * @param winner change committed first
	 * @param loser conflicting change committed second
	 * @param verifyWinner assertions on the winning state after reopening
	 */
	private void verifyCommitConflict(
		boolean stageFirst,
		@Nonnull Consumer<EvitaSessionContract> winner,
		@Nonnull Consumer<EvitaSessionContract> loser,
		@Nonnull Consumer<EvitaSessionContract> verifyWinner
	) {
		assertAll(
			() -> {
				final EvitaSessionContract older = this.evita.createReadWriteSession(TEST_CATALOG);
				try {
					if (stageFirst) {
						loser.accept(older);
					}
					this.evita.updateCatalog(TEST_CATALOG, winner, WAIT_FOR_CHANGES_VISIBLE);
					if (!stageFirst) {
						loser.accept(older);
					}
					final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
					final long walTip = catalog.getLastCatalogVersionInMutationStream();
					assertThrows(ConflictingCatalogMutationException.class, () -> awaitVisible(older));
					assertEquals(walTip, catalog.getLastCatalogVersionInMutationStream());
				} finally {
					// A refused commit has closed the session. Closing it twice reports the same refusal again.
					if (older.isActive()) {
						rollBack(older);
					}
				}
			},
			() -> {
				final EvitaSessionContract next = this.evita.createReadWriteSession(TEST_CATALOG);
				try {
					storeNote(next);
					awaitVisible(next);
				} finally {
					if (next.isActive()) {
						rollBack(next);
					}
				}
			},
			() -> {
				reopen();
				assertEquals(CatalogState.ALIVE, this.evita.getCatalogState(TEST_CATALOG).orElseThrow());
				this.evita.queryCatalog(TEST_CATALOG, session -> {
					verifyWinner.accept(session);
					assertTrue(session.getEntity(NOTE, 1).isPresent());
				});
			}
		);
	}

	/**
	 * Commits the writer and waits for replay, surfacing a commit refusal directly.
	 *
	 * @param session writer to commit
	 */
	private static void awaitVisible(@Nonnull EvitaSessionContract session) {
		try {
			session.closeNowWithProgress().onChangesVisible().toCompletableFuture()
				.orTimeout(10, TimeUnit.SECONDS).join();
		} catch (CompletionException ex) {
			if (ex.getCause() instanceof RuntimeException refusal) {
				throw refusal;
			}
			throw ex;
		}
	}

	/**
	 * Opens a read-write session and commits the change of another session afterwards.
	 *
	 * @param laterChange change committed by the other session
	 * @return the session that was opened before the commit
	 */
	@Nonnull
	private EvitaSessionContract openSessionBefore(@Nonnull Consumer<EvitaSessionContract> laterChange) {
		final EvitaSessionContract older = this.evita.createReadWriteSession(TEST_CATALOG);
		this.evita.updateCatalog(TEST_CATALOG, laterChange);
		return older;
	}

	/**
	 * Stores an entity in a collection that the older sessions do not touch.
	 *
	 * @param session session of the later commit
	 */
	private static void storeNote(@Nonnull EvitaSessionContract session) {
		session.createNewEntity(NOTE, 1).upsertVia(session);
	}

	/**
	 * Adds an attribute to the schema of the collection.
	 *
	 * @param session    writer of the schema
	 * @param entityType name of the collection
	 * @param attribute  name of the attribute
	 */
	private static void addAttribute(
		@Nonnull EvitaSessionContract session, @Nonnull String entityType, @Nonnull String attribute
	) {
		session.getEntitySchemaOrThrowException(entityType)
			.openForWrite()
			.withAttribute(attribute, String.class, AttributeSchemaEditor::nullable)
			.updateVia(session);
	}

	/**
	 * Looks for an attribute in the schema the session sees.
	 *
	 * @param session    reader of the schema
	 * @param entityType name of the collection
	 * @param attribute  name of the attribute
	 * @return whether the schema has the attribute
	 */
	private static boolean hasAttribute(
		@Nonnull EvitaSessionContract session, @Nonnull String entityType, @Nonnull String attribute
	) {
		return session.getEntitySchemaOrThrowException(entityType).getAttribute(attribute).isPresent();
	}

	/**
	 * Discards the changes of the session.
	 *
	 * @param session the session to close
	 */
	private static void rollBack(@Nonnull EvitaSessionContract session) {
		session.setRollbackOnly();
		assertThrows(RollbackException.class, session::close);
	}

	/**
	 * Gives the nested classes the running instance, which {@link #reopen()} replaces.
	 *
	 * @return the running instance
	 */
	@Nonnull
	private Evita evita() {
		return this.evita;
	}

	/**
	 * Creates a catalog with two collections and makes it transactional.
	 *
	 * @param catalogName name of the new catalog
	 */
	private void createLiveCatalog(@Nonnull String catalogName) {
		this.evita.defineCatalog(catalogName);
		this.evita.updateCatalog(catalogName, session -> {
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey().updateVia(session);
			session.defineEntitySchema(NOTE).withoutGeneratedPrimaryKey().updateVia(session);
			session.goLiveAndClose();
		});
	}

	/**
	 * Closes the instance and opens a new one over the same storage, so that the test reads what was persisted.
	 */
	private void reopen() {
		this.evita.close();
		this.evita = new Evita(configuration());
		this.evita.waitUntilFullyInitialized();
	}

	/**
	 * Builds the configuration of the embedded instance.
	 *
	 * @return the configuration
	 */
	@Nonnull
	private EvitaConfiguration configuration() {
		return newTestEvitaConfigurationBuilder(this.paths)
			.transaction(TransactionOptions.builder().conflictRingBufferSize(8).build()).build();
	}
}
