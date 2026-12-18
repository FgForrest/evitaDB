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

package io.evitadb.store.catalog;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.core.Evita;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator.SUBSTRING_SEARCH;
import static io.evitadb.api.requestResponse.schema.AttributeSchemaContract.DEFAULT_LENGTH_PIVOT;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.store.catalog.ReleaseFixtureHarness.pks;
import static io.evitadb.store.catalog.ReleaseFixtureHarness.requireAlive;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.WAL;
import static io.evitadb.test.upgrade.Release2026_3FixtureGenerator.CATALOG;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises both the checkpoint and the outstanding transaction written by the v2026.3.0 engine. */
@Tag(STORAGE)
@Tag(ATTRIBUTE)
@DisplayName("Upgrade a catalog written by release 2026.3.0")
class Release2026_3UpgradeTest implements EvitaTestSupport {

	/** Opens independent copies of the release-written fixture. */
	@Nonnull private final ReleaseFixtureHarness harness = new ReleaseFixtureHarness(this);

	/** The released checkpoint carries entity, global and reference attribute schemas and populated entity indexes. */
	@Test
	@DisplayName("should retain the released schemas and answer queries on the original entities")
	void shouldLoadReleasedSchemasAndIndexes() {
		this.harness.withUpgradedCatalog(CATALOG, evita -> {
			evita.queryCatalog(CATALOG, session -> {
				final EntitySchemaContract item = session.getEntitySchemaOrThrowException("item");
				final AttributeSchemaContract title = item.getAttribute("title").orElseThrow();
				assertEquals(String.class, title.getType());
				assertEquals("Untitled", title.getDefaultValue());
				assertTrue(title.isLocalized());
				assertFalse(title.isNullable());
				assertTrue(title.isRepresentative());
				assertEquals(Set.of(LIVE, ARCHIVED), title.getFilterableInScopes());
				assertEquals(Set.of(LIVE), title.getSortableInScopes());
				assertEquals(Set.of(SUBSTRING_SEARCH), title.getAcceleratorsInScope(LIVE));
				assertFalse(title.isSearchableInAnyScope());
				assertEquals(DEFAULT_LENGTH_PIVOT, title.getLengthPivot());

				final GlobalAttributeSchemaContract code = session.getCatalogSchema().getAttribute("itemCode")
					.orElseThrow();
				assertEquals("Shared item code", code.getDescription());
				assertTrue(code.isUniqueGloballyInScope(LIVE));
				assertTrue(code.isUniqueInScope(LIVE));
				assertTrue(code.hasFilterIndexInScope(LIVE));
				assertEquals(Set.of(LIVE), code.getSortableInScopes());
				assertEquals(Set.of(SUBSTRING_SEARCH), code.getAcceleratorsInScope(LIVE));

				final AttributeSchemaContract priority = item.getReference("warehouse").orElseThrow()
					.getAttribute("priority").orElseThrow();
				assertEquals(Integer.class, priority.getType());
				assertTrue(priority.isNullable());
				assertFalse(priority.isLocalized());
				assertEquals(Set.of(LIVE), priority.getFilterableInScopes());
				assertEquals(Set.of(LIVE), priority.getSortableInScopes());
			});

			assertEquals(List.of(2, 1), pks(evita, CATALOG, query(
				collection("item"), filterBy(entityLocaleEquals(Locale.ENGLISH)),
				orderBy(attributeNatural("title", DESC))
			)));
			assertEquals(List.of(1), pks(evita, CATALOG, query(
				collection("item"), filterBy(entityLocaleEquals(Locale.ENGLISH), attributeContains("title", "lamp"))
			)));
			assertEquals(List.of(2), pks(evita, CATALOG, query(
				collection("item"), filterBy(attributeEquals("itemCode", "bowl-02"))
			)));
			assertEquals(List.of(1), pks(evita, CATALOG, query(
				collection("item"), filterBy(referenceHaving("warehouse", attributeEquals("priority", 2)))
			)));
		});
	}

	/** The on-disk checkpoint precedes the WAL transaction, and current writes also survive a restart. */
	@Test
	@Tag(WAL)
	@DisplayName("should replay both create-attribute mutations and preserve a subsequent write on reopen")
	void shouldReplayReleasedWalAndPersistNewWrites() {
		final TestPaths paths = this.harness.copy(CATALOG);
		try {
			final long checkpoint = this.harness.bootstrapRecords(paths, CATALOG).getLast().catalogVersion();
			try (Evita evita = this.harness.boot(paths)) {
				requireAlive(evita, CATALOG);
				final long version = evita.queryCatalog(CATALOG, EvitaSessionContract::getCatalogVersion);
				assertEquals(checkpoint + 1, version);
				evita.queryCatalog(CATALOG, session -> {
					final AttributeSchemaContract label = session.getEntitySchemaOrThrowException("shipment")
						.getAttribute("label").orElseThrow();
					assertEquals(String.class, label.getType());
					assertEquals(Set.of(LIVE), label.getFilterableInScopes());
					assertEquals(Set.of(LIVE), label.getSortableInScopes());
					assertEquals(Set.of(SUBSTRING_SEARCH), label.getAcceleratorsInScope(LIVE));
					final GlobalAttributeSchemaContract code = session.getCatalogSchema().getAttribute("shipmentCode")
						.orElseThrow();
					assertTrue(code.isUniqueGloballyInScope(LIVE));
					assertTrue(code.isUniqueInScope(LIVE));
					assertTrue(code.hasFilterIndexInScope(LIVE));
					assertEquals(Set.of(SUBSTRING_SEARCH), code.getAcceleratorsInScope(LIVE));
				});
				assertEquals(List.of(3), pks(evita, CATALOG, query(
					collection("shipment"), filterBy(attributeContains("label", "Morning"),
						attributeEquals("shipmentCode", "parcel-03"))
				)));
				evita.updateCatalog(CATALOG, session -> {
					session.createNewEntity("shipment", 4)
						.setAttribute("label", "Evening delivery")
						.setAttribute("shipmentCode", "parcel-04")
						.upsertVia(session);
				});
			}
			try (Evita evita = this.harness.boot(paths)) {
				requireAlive(evita, CATALOG);
				assertEquals(List.of(4, 3), pks(evita, CATALOG, query(
					collection("shipment"), filterBy(attributeContains("label", "delivery")),
					orderBy(attributeNatural("label"))
				)));
			}
		} finally {
			this.harness.cleanup(paths);
		}
	}
}
