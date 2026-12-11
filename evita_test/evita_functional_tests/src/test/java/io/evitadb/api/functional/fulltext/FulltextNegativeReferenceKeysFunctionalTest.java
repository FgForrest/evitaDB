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

package io.evitadb.api.functional.fulltext;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.Locale;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents.REFERENCED_ENTITY;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/** Exercises stored direct reference text on signed owners through writes, queries and a cold restart. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@Tag(QUERY)
@Tag(REFERENCE)
@DisplayName("Fulltext reference attributes on negative owners")
class FulltextNegativeReferenceKeysFunctionalTest implements EvitaTestSupport {

	/** Collection that owns the reference text. */
	private static final String OWNER = "Owner";
	/** Reference whose local attribute supplies the searchable text. */
	private static final String REFERENCE_NAME = "labels";
	/** Locale shared by the indexed reference text and the filters. */
	private static final Locale LOCALE = Locale.ENGLISH;

	/**
	 * Shared target rows exercise materialized membership; a single row also exercises virtual membership. A deleted
	 * owner leaves its enrollment block, while an owner whose reference is removed stays enrolled without rows.
	 */
	@Test
	@DisplayName("Filters and ranks signed owners after upsert, live update, removal and restart")
	void shouldFilterAndRankMixedSignOwnersAfterRestart() {
		final TestPaths paths = createTestPaths("FulltextNegativeReferenceKeysFunctionalTest");
		try {
			try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.defineEntitySchema(OWNER).withoutGeneratedPrimaryKey().withLocale(LOCALE)
						.withReferenceTo(REFERENCE_NAME, "Label", Cardinality.ZERO_OR_MORE,
							r -> r.indexedForFiltering().indexedWithComponents(REFERENCED_ENTITY)
								.withAttribute("text", String.class, a -> a.localized().searchable().lengthPivot(10)))
						.updateVia(session);
					writeOwner(session, -1, -7, "quartz " + "dilution ".repeat(20));
					writeOwner(session, 1, -7, "quartz");
					writeOwner(session, 2, -7, "quartz " + "dilution ".repeat(200));
					writeOwner(session, -65_537, -7, "marble");
					writeOwner(session, -2, -8, "zircon");
					session.goLiveAndClose();
				});
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertMatches(session, new int[]{1, -1, 2}, "quartz ");
					assertMatches(session, new int[]{-65_537}, "marble ");
				});

				evita.updateCatalog(TEST_CATALOG, session -> {
					session.upsertEntity(session.getEntity(OWNER, -65_537, entityFetchAllContent())
						.orElseThrow().openForWrite()
						.setReference(REFERENCE_NAME, -7, r -> r.setAttribute("text", LOCALE, "onyx")));
				});
				evita.queryCatalog(TEST_CATALOG, FulltextNegativeReferenceKeysFunctionalTest::assertUpdatedResults);

				evita.updateCatalog(TEST_CATALOG, session -> {
					session.deleteEntity(OWNER, -1);
					session.upsertEntity(session.getEntity(OWNER, -65_537, entityFetchAllContent())
						.orElseThrow().openForWrite()
						.removeReference(REFERENCE_NAME, -7));
				});
				evita.queryCatalog(TEST_CATALOG, FulltextNegativeReferenceKeysFunctionalTest::assertRemovedResults);
			}
			try (final Evita reloaded = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
				reloaded.waitUntilFullyInitialized();
				reloaded.queryCatalog(TEST_CATALOG, FulltextNegativeReferenceKeysFunctionalTest::assertRemovedResults);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Inserts a localized reference attribute at a target that need not be a managed entity.
	 *
	 * @param session write session
	 * @param owner owner primary key
	 * @param target referenced primary key
	 * @param text searchable reference attribute
	 */
	private static void writeOwner(@Nonnull EvitaSessionContract session, int owner, int target, @Nonnull String text) {
		session.upsertEntity(session.createNewEntity(OWNER, owner)
			.setReference(REFERENCE_NAME, target, r -> r.setAttribute("text", LOCALE, text)));
	}

	/**
	 * Checks committed replacement and both materialized and virtual reference text.
	 *
	 * @param session read session
	 */
	private static void assertUpdatedResults(@Nonnull EvitaSessionContract session) {
		assertMatches(session, new int[]{1, -1, 2}, "quartz ");
		assertMatches(session, new int[]{-65_537}, "onyx ");
		assertMatches(session, new int[]{-2}, "zircon ");
		assertMatches(session, new int[0], "marble ");
	}

	/**
	 * Checks that a deleted owner and an owner without its reference no longer match, and that the others still do.
	 *
	 * @param session read session
	 */
	private static void assertRemovedResults(@Nonnull EvitaSessionContract session) {
		assertMatches(session, new int[]{1, 2}, "quartz ");
		assertMatches(session, new int[0], "onyx ");
		assertMatches(session, new int[]{-2}, "zircon ");
		assertMatches(session, new int[0], "marble ");
	}

	/**
	 * Checks membership with no relevance sorter and the exact relevance order with it enabled.
	 *
	 * @param session read session
	 * @param rankedKeys expected primary keys in relevance order
	 * @param text complete query word
	 */
	private static void assertMatches(
		@Nonnull EvitaSessionContract session, @Nonnull int[] rankedKeys, @Nonnull String text
	) {
		final FilterBy filter = filterBy(entityLocaleEquals(LOCALE),
			referenceHaving(REFERENCE_NAME, textMatches(text, inAttribute("text"))));
		final int[] matching = session.queryList(query(collection(OWNER), filter), EntityReference.class)
			.stream().mapToInt(EntityReference::getPrimaryKey).sorted().toArray();
		assertArrayEquals(Arrays.stream(rankedKeys).sorted().toArray(), matching, text);
		final int[] ranked = session.queryList(
			query(collection(OWNER), filter, orderBy(relevanceText())), EntityReference.class
		).stream().mapToInt(EntityReference::getPrimaryKey).toArray();
		assertArrayEquals(rankedKeys, ranked, text);
	}
}
