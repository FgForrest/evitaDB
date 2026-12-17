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

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.exception.ConflictingCatalogMutationException;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaDescriptionMutation;
import io.evitadb.core.Evita;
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
import java.util.function.Consumer;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
		this.evita.updateCatalog("warmingUp", session -> {
			assertEquals(CatalogState.WARMING_UP, session.getCatalogState());
			session.defineEntitySchema(BRAND).updateVia(session);
			addAttribute(session, BRAND, ATTRIBUTE_OWN);
			assertTrue(hasAttribute(session, BRAND, ATTRIBUTE_OWN));
			session.updateCatalogSchema(new ModifyCatalogSchemaDescriptionMutation(DESCRIPTION));
			assertEquals(DESCRIPTION, session.getCatalogSchema().getDescription());
			session.goLiveAndClose();
		});
		this.evita.queryCatalog("warmingUp", session -> {
			assertTrue(hasAttribute(session, BRAND, ATTRIBUTE_OWN));
			assertEquals(DESCRIPTION, session.getCatalogSchema().getDescription());
		});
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
		return newTestEvitaConfigurationBuilder(this.paths).build();
	}
}
