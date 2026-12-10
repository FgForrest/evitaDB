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

import com.esotericsoftware.kryo.io.Input;
import io.evitadb.api.query.Query;
import io.evitadb.core.Evita;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexStoragePart.AttributeIndexType;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.EntityIndexStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.FilterIndexStoragePart;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

import static io.evitadb.spi.store.catalog.persistence.PersistenceService.STORAGE_PROTOCOL_VERSION;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.attributeEquals;
import static io.evitadb.api.query.QueryConstraints.attributeNatural;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.orderBy;
import static io.evitadb.store.catalog.ReleaseFixtureHarness.headerStorageProtocol;
import static io.evitadb.store.catalog.ReleaseFixtureHarness.pks;
import static io.evitadb.store.catalog.ReleaseFixtureHarness.requireAlive;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.upgrade.Release2026_1FixtureRecipes.INHERITED_SORT_TWINS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies a real 2026.1 catalog retains every sort record through the production upgrade chain and later writes, and
 * that its unique decimal range FILTER, written in the released inline form, survives normal startup and still answers
 * an equality query.
 */
@DisplayName("Inherited sort blocks survive upgrade, reopen and mutation")
@Tag(STORAGE)
@Tag(INDEXING)
class Migration_2026_3_InheritedSortUpgradeTest implements EvitaTestSupport {
	/** Copies immutable released catalogs into the test's storage directory. */
	@Nonnull
	private final ReleaseFixtureHarness harness = new ReleaseFixtureHarness(this);

	/** Verifies the released unique FILTER and merged ordering through normal startup, reopen and mutation. */
	@Test
	void shouldUpgradeInheritedSortTwinsAndKeepEveryRecordAfterMutation() {
		final TestPaths paths = this.harness.copy(INHERITED_SORT_TWINS);
		final Query ordered = query(collection("product"), orderBy(attributeNatural("sortValidity")));
		final BigDecimalNumberRange point = BigDecimalNumberRange.between(BigDecimal.ONE, BigDecimal.ONE);
		final Query unique = query(collection("product"), filterBy(attributeEquals("uniqueRange", point)));
		try {
			assertEquals(4, this.harness.lastBootstrapStorageProtocol(paths, INHERITED_SORT_TWINS));
			assertReleasedUniqueRangeFilter(paths);
			try (final Evita evita = this.harness.boot(paths)) {
				requireAlive(evita, INHERITED_SORT_TWINS);
				assertEquals(STORAGE_PROTOCOL_VERSION, headerStorageProtocol(evita, INHERITED_SORT_TWINS));
				assertEquals(List.of(1, 2, 3, 4, 5), pks(evita, INHERITED_SORT_TWINS, ordered));
				assertEquals(List.of(1), pks(evita, INHERITED_SORT_TWINS, unique));
			}
			try (final Evita evita = this.harness.boot(paths)) {
				requireAlive(evita, INHERITED_SORT_TWINS);
				assertEquals(List.of(1, 2, 3, 4, 5), pks(evita, INHERITED_SORT_TWINS, ordered));
				ReleaseFixtureHarness.update(
					evita, INHERITED_SORT_TWINS,
					session -> ReleaseFixtureHarness.setAttribute(
						session, 1, "sortValidity",
						DateTimeRange.until(OffsetDateTime.parse("2027-01-01T11:00:00+02:00"))
					)
				);
				assertEquals(List.of(2, 3, 4, 5, 1), pks(evita, INHERITED_SORT_TWINS, ordered));
			}
			try (final Evita evita = this.harness.boot(paths)) {
				requireAlive(evita, INHERITED_SORT_TWINS);
				assertEquals(STORAGE_PROTOCOL_VERSION, headerStorageProtocol(evita, INHERITED_SORT_TWINS));
				assertEquals(List.of(2, 3, 4, 5, 1), pks(evita, INHERITED_SORT_TWINS, ordered));
			}
		} finally {
			this.harness.cleanup(paths);
		}
	}

	/** Verifies that 2026.1 wrote the matching UNIQUE and legacy inline FILTER parts before engine startup. */
	private void assertReleasedUniqueRangeFilter(@Nonnull TestPaths paths) {
		this.harness.readPublishedCollection(paths, INHERITED_SORT_TWINS, "product", (version, collection) -> {
			final OffsetIndexStoragePartPersistenceService parts = collection.getStoragePartPersistenceService();
			final int index =
				Objects.requireNonNull(collection.getEntityCollectionHeader().globalEntityIndexPrimaryKey());
			final EntityIndexStoragePart manifest = Objects.requireNonNull(
				parts.getStoragePart(version, index, EntityIndexStoragePart.class)
			);
			final AttributeIndexKey key = new AttributeIndexKey(null, "uniqueRange", null);
			for (final AttributeIndexType role : List.of(AttributeIndexType.FILTER, AttributeIndexType.UNIQUE)) {
				assertTrue(manifest.getAttributeIndexes().stream()
					.anyMatch(entry -> entry.indexType() == role && entry.attribute().equals(key)),
					"The released manifest must list a " + role + " index of `uniqueRange`");
			}
			final long rootId = AttributeIndexStoragePart.computeUniquePartId(
				index, AttributeIndexType.FILTER, key, parts.getReadOnlyKeyCompressor()
			);
			final FilterIndexStoragePart root = Objects.requireNonNull(
				parts.getStoragePart(version, rootId, FilterIndexStoragePart.class)
			);
			assertEquals(BigDecimalNumberRange.class, root.getAttributeType());
			assertEquals(0, root.getIndexedDecimalPlaces());
			assertFalse(root.isPaged(), "The released FILTER root must be inline");
			assertFalse(root.isRangePaged(), "The released range companion must be inline");
			assertNotNull(root.getRangeIndex(), "The released FILTER must contain a range companion");
			assertEquals(5, root.getHistogramPoints().length);
			try (final Input input = new Input(Objects.requireNonNull(
				parts.getStoragePartAsBinary(version, rootId, FilterIndexStoragePart.class)
			))) {
				assertEquals(942367579256351640L, input.readLong(), "The FILTER must use the 2026.1 serializer");
			}
			return Boolean.TRUE;
		});
	}
}
