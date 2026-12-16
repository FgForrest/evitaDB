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

package io.evitadb.api.functional.storage;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.invertedIndex.ValueToRecord;
import io.evitadb.index.invertedIndex.ValueToRecordBitmap;
import io.evitadb.index.range.RangeIndex;
import io.evitadb.index.range.RangePoint;
import io.evitadb.index.range.TransactionalRangePoint;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AbstractLeafPagePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.HistogramIndexLeafPagePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.HistogramIndexStorageKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.HistogramIndexStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.HistogramLeafStreamKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.HistogramLeafStreamKey.StreamKind;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.HistogramRangeIndexLeafPagePart;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static io.evitadb.spi.store.catalog.persistence.PersistenceService.STORAGE_PROTOCOL_VERSION;
import static io.evitadb.store.catalog.LegacyHistogramIndexImages.writeProtocolSixHistogram;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.STORAGE;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises both axes of a legacy histogram through catalog upgrade, load repair and publication. */
@Tag(STORAGE)
@Tag(HISTOGRAM)
@DisplayName("Histogram indexes repaired on load survive publication")
class HistogramIndexLoadRepairPersistenceTest implements EvitaTestSupport {
	private static final String BRAND = "brand";
	private static final String HISTOGRAM_NAME = "temporal";
	private static final EntityIndexKey INDEX_KEY =
		new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.LIVE, BRAND);
	private static final HistogramIndexStorageKey HISTOGRAM_KEY =
		new HistogramIndexStorageKey(INDEX_KEY, HISTOGRAM_NAME, null);
	private static final Instant MOMENT = Instant.parse("2024-01-01T09:00:00Z");
	private static final OffsetDateTime RANGE_BASE = OffsetDateTime.parse("2023-11-14T22:13:20Z");
	private static final int RANGE_COUNT = 300;
	private static final int[] BUCKET_PAGES = {101, 102};
	private static final int[] RANGE_PAGES = {11, 17, 23};
	private static final int RANGE_HIGH_WATER = 100;

	private TestPaths paths;
	private EvitaConfiguration configuration;
	private Evita evita;

	/** Creates an isolated catalog for the protocol-6 image. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("HistogramIndexLoadRepairPersistence");
		this.configuration = newTestEvitaConfigurationBuilder(this.paths).build();
		open();
	}

	/** Closes the engine before removing the fixture directory. */
	@AfterEach
	void tearDown() {
		if (this.evita.isActive()) {
			this.evita.close();
		}
		cleanupTestPaths(this.paths);
	}

	/** Colliding keys straddle a page boundary. Both changed pages must be replaced by the next write. */
	@Test
	@DisplayName("Merges sub-millisecond histogram buckets and publishes a new live page list")
	void shouldPublishRepairedHistogramBucketPages() {
		final int indexPk = seedReferenceIndex(3);
		final OffsetDateTime firstMoment = MOMENT.atOffset(ZoneOffset.UTC);
		final OffsetDateTime secondMoment = MOMENT.plusMillis(1).atOffset(ZoneOffset.UTC);
		final HistogramIndexStoragePart root = new HistogramIndexStoragePart(
			indexPk, HISTOGRAM_NAME, null, OffsetDateTime.class, new ValueToRecordBitmap[0], null, 0,
			true, BUCKET_PAGES[1], BUCKET_PAGES, false, -1, new int[0], null
		);
		final List<HistogramIndexLeafPagePart> pages = List.of(
			new HistogramIndexLeafPagePart(indexPk, HISTOGRAM_NAME, null, BUCKET_PAGES[0],
				new ValueToRecord[]{new ValueToRecordBitmap(MOMENT.plusNanos(1), 1)}),
			new HistogramIndexLeafPagePart(indexPk, HISTOGRAM_NAME, null, BUCKET_PAGES[1],
				new ValueToRecord[]{
					new ValueToRecordBitmap(MOMENT.plusNanos(2), 2),
					new ValueToRecordBitmap(MOMENT.plusMillis(1).plusNanos(3), 3)
				})
		);

		openLegacyImage(root, pages);
		final FilterIndex loaded = histogram();
		assertArrayEquals(new int[]{1, 2}, loaded.getRecordsEqualTo(firstMoment).getArray());
		assertArrayEquals(new int[]{3}, loaded.getRecordsEqualTo(secondMoment).getArray());
		assertArrayEquals(BUCKET_PAGES, storedRoot().getLeafPageSequences());

		writeOwner(4, firstMoment, OffsetDateTime.class);
		reopen();
		final FilterIndex reopened = histogram();
		assertEquals(2, reopened.getDistinctValueCount());
		assertArrayEquals(new int[]{1, 2, 4}, reopened.getRecordsEqualTo(firstMoment).getArray());
		assertArrayEquals(new int[]{3}, reopened.getRecordsEqualTo(secondMoment).getArray());

		final HistogramIndexStoragePart publishedRoot = storedRoot();
		assertTrue(publishedRoot.isPaged());
		final int[] livePages = publishedRoot.getLeafPageSequences();
		assertEquals(BUCKET_PAGES.length, livePages.length);
		final EntityCollection collection = productCollection();
		final int streamId = collection.getStoragePartPersistenceService().getReadOnlyKeyCompressor()
			.getId(new HistogramLeafStreamKey(indexPk, HISTOGRAM_NAME, null, StreamKind.BUCKET));
		final long version = catalog().getVersion();
		for (final int page : livePages) {
			assertTrue(page > BUCKET_PAGES[1], "Every live page must have a fresh sequence.");
			assertNotNull(collection.getDataStoreReader().fetch(
				version, AbstractLeafPagePart.computeUniquePartId(streamId, page), HistogramIndexLeafPagePart.class
			), "The published root must address a stored page.");
		}
		for (final int page : BUCKET_PAGES) {
			assertNull(collection.getDataStoreReader().fetch(
				version, AbstractLeafPagePart.computeUniquePartId(streamId, page), HistogramIndexLeafPagePart.class
			), "The published offset index must retire the superseded page.");
		}
	}

	/** Checks a second-granularity companion with enough points to span multiple leaves after conversion. */
	@Test
	@DisplayName("Converts every threshold of a 300-interval histogram range companion across two opens")
	void shouldPublishConvertedMultiLeafHistogramRangeCompanion() {
		final int indexPk = seedReferenceIndex(RANGE_COUNT);
		final ValueToRecordBitmap[] buckets = new ValueToRecordBitmap[RANGE_COUNT];
		final TransactionalRangePoint[] points = new TransactionalRangePoint[2 * RANGE_COUNT + 2];
		final long[] expectedThresholds = new long[points.length];
		points[0] = new TransactionalRangePoint(Long.MIN_VALUE);
		expectedThresholds[0] = Long.MIN_VALUE;
		for (int owner = 1; owner <= RANGE_COUNT; owner++) {
			final OffsetDateTime from = startOfInterval(owner);
			final OffsetDateTime to = from.plusMinutes(30);
			buckets[owner - 1] = new ValueToRecordBitmap(DateTimeRange.between(from, to), owner);
			points[2 * owner - 1] = new TransactionalRangePoint(from.toEpochSecond(), new int[]{owner}, new int[0]);
			points[2 * owner] = new TransactionalRangePoint(to.toEpochSecond(), new int[0], new int[]{owner});
			expectedThresholds[2 * owner - 1] = from.toInstant().toEpochMilli();
			expectedThresholds[2 * owner] = to.toInstant().toEpochMilli();
		}
		points[points.length - 1] = new TransactionalRangePoint(Long.MAX_VALUE);
		expectedThresholds[points.length - 1] = Long.MAX_VALUE;
		final List<HistogramRangeIndexLeafPagePart> pages = new ArrayList<>(RANGE_PAGES.length);
		for (int i = 0; i < RANGE_PAGES.length; i++) {
			pages.add(new HistogramRangeIndexLeafPagePart(indexPk, HISTOGRAM_NAME, null, RANGE_PAGES[i],
				Arrays.copyOfRange(points, i * points.length / RANGE_PAGES.length,
					(i + 1) * points.length / RANGE_PAGES.length)));
		}
		final HistogramIndexStoragePart root = new HistogramIndexStoragePart(
			indexPk, HISTOGRAM_NAME, null, DateTimeRange.class, buckets, null, 0,
			false, -1, new int[0], true, RANGE_HIGH_WATER, RANGE_PAGES, null
		);

		openLegacyImage(root, pages);
		assertTrue(storedRoot().isSecondGranularityRangeThresholds(), "The first load must read the released root.");
		assertRangeCompanion(expectedThresholds, new int[]{1});

		final OffsetDateTime firstStart = startOfInterval(1);
		writeOwner(RANGE_COUNT + 1, DateTimeRange.between(firstStart, firstStart.plusMinutes(30)), DateTimeRange.class);
		reopen();
		assertRangeCompanion(expectedThresholds, new int[]{1, RANGE_COUNT + 1});
		final HistogramIndexStoragePart publishedRoot = storedRoot();
		assertFalse(
			publishedRoot.isSecondGranularityRangeThresholds(), "The next publication must store milliseconds."
		);
		assertTrue(publishedRoot.isRangePaged());
		final int[] livePages = publishedRoot.getRangeLeafPageSequences();
		assertTrue(livePages.length > 1, "The converted thresholds must span multiple published leaves.");
		for (final int livePage : livePages) {
			assertTrue(livePage > RANGE_HIGH_WATER, "The new range pages must replace the legacy ones.");
		}
	}

	/** Asserts the full threshold vector, both extreme owners and the gap between the first two intervals. */
	private void assertRangeCompanion(@Nonnull long[] expectedThresholds, @Nonnull int[] firstOwners) {
		final FilterIndex loaded = histogram();
		final RangeIndex range = loaded.getRangeIndex();
		assertNotNull(range);
		assertTrue(range.isPaged());
		final long[] thresholds = Arrays.stream(range.getRanges()).mapToLong(RangePoint::getThreshold).toArray();
		assertArrayEquals(expectedThresholds, thresholds);
		assertArrayEquals(firstOwners,
			loaded.getRecordsValidInFormula(startOfInterval(1).plusSeconds(1).toInstant().toEpochMilli())
				.compute().getArray());
		assertArrayEquals(new int[]{RANGE_COUNT},
			loaded.getRecordsValidInFormula(startOfInterval(RANGE_COUNT).plusSeconds(1).toInstant().toEpochMilli())
				.compute().getArray());
		assertArrayEquals(new int[0],
			loaded.getRecordsValidInFormula(startOfInterval(1).plusMinutes(31).toInstant().toEpochMilli())
				.compute().getArray());
		assertArrayEquals(new int[0],
			loaded.getRecordsValidInFormula(startOfInterval(1).plusSeconds(1).toEpochSecond()).compute().getArray());
	}

	/** Returns the first threshold of a half-hour interval with a half-hour gap before the next interval. */
	@Nonnull
	private static OffsetDateTime startOfInterval(int owner) {
		return RANGE_BASE.plusHours(owner);
	}

	/** Creates the real referenced-type index whose manifest will advertise the legacy histogram. */
	private int seedReferenceIndex(int ownerCount) {
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(BRAND).withoutGeneratedPrimaryKey().updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey()
				.withReferenceToEntity(BRAND, BRAND, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringInScope(Scope.LIVE))
				.updateVia(session);
			for (int owner = 1; owner <= ownerCount; owner++) {
				addOwner(session, owner);
			}
		});
		return histogramOwner().getPrimaryKey();
	}

	/** Writes a product and its contribution to the loaded legacy histogram in the warm-up session. */
	private void writeOwner(int owner, @Nonnull Serializable value, @Nonnull Class<? extends Serializable> type) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			addOwner(session, owner);
			// The catalog loader supports these legacy histogram types independently of schema expression validation.
			histogramOwner().insertHistogramValue(HISTOGRAM_NAME, null, value, owner, type, 0);
		});
	}

	/** Inserts a product belonging to the histogram's reference type. */
	private static void addOwner(@Nonnull EvitaSessionContract session, int owner) {
		session.createNewEntity(Entities.PRODUCT, owner).setReference(BRAND, 1).upsertVia(session);
	}

	/** Installs a protocol-6 image and opens it through the released upgrade path. */
	private void openLegacyImage(@Nonnull HistogramIndexStoragePart root, @Nonnull List<? extends StoragePart> pages) {
		this.evita.close();
		writeProtocolSixHistogram(this.configuration, TEST_CATALOG, Entities.PRODUCT, root, pages);
		assertEquals(6, lastBootstrap(this.configuration, TEST_CATALOG).storageProtocolVersion());
		open();
		assertEquals(
			STORAGE_PROTOCOL_VERSION, lastBootstrap(this.configuration, TEST_CATALOG).storageProtocolVersion()
		);
	}

	/** Restarts from the last published catalog. */
	private void reopen() {
		this.evita.close();
		open();
	}

	/** Opens the catalog and waits for its indexes to load. */
	private void open() {
		this.evita = new Evita(this.configuration);
		this.evita.waitUntilFullyInitialized();
	}

	/** Reads the published histogram root from the collection store. */
	@Nonnull
	private HistogramIndexStoragePart storedRoot() {
		final EntityCollection collection = productCollection();
		final long rootPk = HISTOGRAM_KEY.computeUniquePartId(
			histogramOwner().getPrimaryKey(), collection.getStoragePartPersistenceService().getReadOnlyKeyCompressor()
		);
		final HistogramIndexStoragePart root =
			collection.getDataStoreReader().fetch(catalog().getVersion(), rootPk, HistogramIndexStoragePart.class);
		assertNotNull(root);
		return root;
	}

	/** Reads the histogram filter reconstructed by the catalog loader. */
	@Nonnull
	private FilterIndex histogram() {
		final FilterIndex histogram = histogramOwner().getHistogramFilterIndex(HISTOGRAM_NAME, null);
		assertNotNull(histogram);
		return histogram;
	}

	/** Resolves the referenced-type index through the loaded entity collection. */
	@Nonnull
	private ReferencedTypeEntityIndex histogramOwner() {
		final ReferencedTypeEntityIndex index = (ReferencedTypeEntityIndex)
			productCollection().getIndexByKeyIfExists(INDEX_KEY);
		assertNotNull(index);
		return index;
	}

	/** Resolves the on-disk collection opened by the engine. */
	@Nonnull
	private EntityCollection productCollection() {
		return (EntityCollection) catalog().getCollectionForEntityOrThrowException(Entities.PRODUCT);
	}

	/** Returns the live catalog instance after initialization. */
	@Nonnull
	private Catalog catalog() {
		return (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
	}
}
