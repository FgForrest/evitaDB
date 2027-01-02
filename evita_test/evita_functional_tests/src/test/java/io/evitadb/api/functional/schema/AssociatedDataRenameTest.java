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

import io.evitadb.api.exception.AssociatedDataNotFoundException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.ModifyAssociatedDataSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static io.evitadb.api.functional.schema.AttributeRenameTest.captureWarnings;
import static io.evitadb.api.query.QueryConstraints.associatedDataContentAll;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link ModifyAssociatedDataSchemaNameMutation} moves the associated data to its new name instead of
 * adding a copy next to it.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Renaming associated data")
@Tag(CONTRACT)
@Tag(SCHEMA)
class AssociatedDataRenameTest implements EvitaTestSupport {
	private static final String ASSOCIATED_DATA_NOTES = "notes";
	private static final String ASSOCIATED_DATA_REMARKS = "remarks";
	private TestPaths paths;
	private Evita evita;

	/** Sets up an empty collection that declares optional associated data. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("AssociatedDataRenameTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(Entities.PRODUCT)
					.withAssociatedData(ASSOCIATED_DATA_NOTES, String.class, whichIs -> whichIs.nullable())
					.updateVia(session);
			}
		);
	}

	/** Closes the catalog and frees its test storage. */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Verifies that a rename moves the associated-data schema.
	 *
	 * @throws AssertionError when the old name survives or the new name is missing
	 */
	@DisplayName("Leaves only the new name in the schema")
	@Test
	void shouldRemoveAssociatedDataUnderOldNameWhenRenamed() {
		renameTo(ASSOCIATED_DATA_REMARKS);

		assertEquals(Set.of(ASSOCIATED_DATA_REMARKS), associatedDataNames());
	}

	/**
	 * Verifies that neither a raw name nor a naming variant may identify two associated-data definitions.
	 *
	 * @param newName the conflicting name or variant
	 * @throws AssertionError when the conflicting rename is accepted or the schema changes
	 */
	@DisplayName("Refuses a raw name or naming variant of existing associated data")
	@ParameterizedTest
	@ValueSource(strings = {ASSOCIATED_DATA_REMARKS, "Remarks"})
	void shouldRefuseRenameWhenAssociatedDataNameCollides(@Nonnull String newName) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
				.withAssociatedData(ASSOCIATED_DATA_REMARKS, Integer.class, whichIs -> whichIs.nullable())
				.updateVia(session);
		});

		final InvalidSchemaMutationException exception = assertThrows(
			InvalidSchemaMutationException.class, () -> renameTo(newName)
		);
		assertTrue(exception.getMessage().contains("`" + newName + "`"), exception::getMessage);
		assertEquals(Set.of(ASSOCIATED_DATA_NOTES, ASSOCIATED_DATA_REMARKS), associatedDataNames());
	}

	/**
	 * Verifies that the associated data's own old name is not a conflict, so a rename may move it onto a naming
	 * variant of the name it already has.
	 *
	 * @throws AssertionError when the rename is refused or the old name remains
	 */
	@DisplayName("Accepts a naming variant of the associated data's own name")
	@Test
	void shouldAllowRenameWhenNewNameIsNamingVariantOfOwnName() {
		renameTo("Notes");

		assertEquals(Set.of("Notes"), associatedDataNames());
	}

	/**
	 * Verifies the warning, the public read behavior and the retained value after a rename over a stored entity.
	 *
	 * @throws AssertionError when the rename does not warn or moves the stored value
	 */
	@DisplayName("Warns and leaves stored values under their original key")
	@Test
	void shouldWarnAndKeepStoredValueUnderOldNameWhenRenamed() {
		final int primaryKey = this.evita.updateCatalog(TEST_CATALOG, session -> {
			return session.upsertEntity(
				session.createNewEntity(Entities.PRODUCT).setAssociatedData(ASSOCIATED_DATA_NOTES, "stored")
			).getPrimaryKeyOrThrowException();
		});

		final List<String> warnings =
			captureWarnings("Associated data `", () -> renameTo(ASSOCIATED_DATA_REMARKS));
		assertEquals(List.of("Associated data `notes` of entity `PRODUCT` was renamed to `remarks`"), warnings);

		final SealedEntity stored = readProduct(primaryKey);
		assertNull(stored.getAssociatedData(ASSOCIATED_DATA_REMARKS));
		assertThrows(AssociatedDataNotFoundException.class, () -> stored.getAssociatedData(ASSOCIATED_DATA_NOTES));

		// Re-declaring the old key makes the original value visible again without writing any entity.
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
				.withAssociatedData(ASSOCIATED_DATA_NOTES, String.class, whichIs -> whichIs.nullable())
				.updateVia(session);
		});
		assertEquals("stored", readProduct(primaryKey).getAssociatedData(ASSOCIATED_DATA_NOTES));
	}

	/**
	 * Verifies that a rename over the collection without entities does not log a warning.
	 *
	 * @throws AssertionError when a rename warning is logged
	 */
	@DisplayName("Does not warn over a collection without entities")
	@Test
	void shouldNotWarnWhenAssociatedDataRenamedOverCollectionWithoutEntities() {
		final List<String> warnings =
			captureWarnings("Associated data `", () -> renameTo(ASSOCIATED_DATA_REMARKS));

		assertEquals(List.of(), warnings);
	}

	/**
	 * Verifies that a rename to the name the associated data already has does not log a warning over a stored entity.
	 *
	 * @throws AssertionError when a rename warning is logged
	 */
	@DisplayName("Does not warn about a rename to the name the associated data already has")
	@Test
	void shouldNotWarnWhenAssociatedDataRenamedToItsOwnName() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.upsertEntity(
				session.createNewEntity(Entities.PRODUCT).setAssociatedData(ASSOCIATED_DATA_NOTES, "stored")
			);
		});

		final List<String> warnings =
			captureWarnings("Associated data `", () -> renameTo(ASSOCIATED_DATA_NOTES));

		assertEquals(List.of(), warnings);
	}

	/**
	 * Reads the product with all associated data requested.
	 *
	 * @param primaryKey the primary key of the product
	 * @return the stored product
	 * @throws java.util.NoSuchElementException when the product is missing
	 */
	@Nonnull
	private SealedEntity readProduct(int primaryKey) {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			return session.getEntity(Entities.PRODUCT, primaryKey, associatedDataContentAll()).orElseThrow();
		});
	}

	/**
	 * Applies the associated-data rename to the product schema.
	 *
	 * @param newName the target name
	 * @throws InvalidSchemaMutationException when the target name conflicts
	 */
	private void renameTo(@Nonnull String newName) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateEntitySchema(new ModifyEntitySchemaMutation(
				Entities.PRODUCT, new ModifyAssociatedDataSchemaNameMutation(ASSOCIATED_DATA_NOTES, newName)
			));
		});
	}

	/**
	 * Reads the associated-data names in the product schema.
	 *
	 * @return the current names
	 */
	@Nonnull
	private Set<String> associatedDataNames() {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			return new TreeSet<>(
				session.getEntitySchemaOrThrowException(Entities.PRODUCT).getAssociatedData().keySet()
			);
		});
	}
}
