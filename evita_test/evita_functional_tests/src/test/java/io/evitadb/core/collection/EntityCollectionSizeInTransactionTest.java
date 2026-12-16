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

package io.evitadb.core.collection;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.core.Evita;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;

import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Asks for the size of an entity collection inside the transaction that changes it.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Entity collection size inside a transaction")
@Tag(ENGINE)
@Tag(TRANSACTION)
class EntityCollectionSizeInTransactionTest implements EvitaTestSupport {
	private static final String ATTRIBUTE_NAME = "name";

	private TestPaths paths;
	private Evita evita;

	/**
	 * Creates a product.
	 *
	 * @param session    the session to write into
	 * @param primaryKey the primary key of the product
	 */
	private static void insertProduct(@Nonnull EvitaSessionContract session, int primaryKey) {
		session.upsertEntity(
			session.createNewEntity(Entities.PRODUCT, primaryKey).setAttribute(ATTRIBUTE_NAME, "product" + primaryKey)
		);
	}

	/**
	 * Changes the name of an existing product.
	 *
	 * @param session    the session to write into
	 * @param primaryKey the primary key of the product
	 */
	private static void renameProduct(@Nonnull EvitaSessionContract session, int primaryKey) {
		session.getEntity(Entities.PRODUCT, primaryKey, attributeContentAll()).orElseThrow()
			.openForWrite()
			.setAttribute(ATTRIBUTE_NAME, "renamed" + primaryKey)
			.upsertVia(session);
	}

	@BeforeEach
	void setUp() throws IOException {
		this.paths = createTestPaths(EntityCollectionSizeInTransactionTest.class.getSimpleName());
		Files.createDirectories(this.paths.storage());
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.waitUntilFullyInitialized();
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(Entities.PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_NAME, String.class)
					.updateVia(session);
				insertProduct(session, 1);
				insertProduct(session, 2);
				insertProduct(session, 3);
				session.goLiveAndClose();
			}
		);
	}

	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * The transaction starts with products 1, 2 and 3 committed.
	 */
	@Test
	@DisplayName("should count every entity once, whatever the transaction did to it")
	void shouldCountEveryEntityOnceWhenTransactionChangesThem() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				assertEquals(3, session.getEntityCollectionSize(Entities.PRODUCT));

				renameProduct(session, 1);
				assertEquals(3, session.getEntityCollectionSize(Entities.PRODUCT), "An update adds no entity.");

				insertProduct(session, 4);
				assertEquals(4, session.getEntityCollectionSize(Entities.PRODUCT));

				session.deleteEntity(Entities.PRODUCT, 2);
				assertEquals(3, session.getEntityCollectionSize(Entities.PRODUCT));

				session.deleteEntity(Entities.PRODUCT, 1);
				assertEquals(
					2, session.getEntityCollectionSize(Entities.PRODUCT),
					"An entity updated and then deleted is gone once."
				);

				insertProduct(session, 2);
				assertEquals(
					3, session.getEntityCollectionSize(Entities.PRODUCT),
					"An entity deleted and created again is one entity."
				);

				session.deleteEntity(Entities.PRODUCT, 4);
				assertEquals(
					2, session.getEntityCollectionSize(Entities.PRODUCT),
					"An entity created and deleted in the same transaction leaves nothing to count."
				);
			},
			CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
		);
		this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				assertEquals(
					2, session.getEntityCollectionSize(Entities.PRODUCT),
					"The size must not change by committing the transaction."
				);
			}
		);
	}

}
