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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.Reference;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.Scope;
import io.evitadb.export.file.ExportFileService;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.invertedIndex.ValueToRecord;
import io.evitadb.index.invertedIndex.ValueToRecordBitmap;
import io.evitadb.spi.store.catalog.persistence.PersistenceService;
import io.evitadb.spi.store.catalog.persistence.EntitySchemaContext;
import io.evitadb.spi.store.catalog.header.model.CatalogHeader;
import io.evitadb.spi.store.catalog.persistence.storageParts.schema.EntitySchemaStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexStorageKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexStoragePart.AttributeIndexType;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeKeyWithIndexType;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.EntityIndexStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.FilterIndexLeafPagePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.FilterIndexStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.GlobalUniqueIndexLeafPagePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.GlobalUniqueIndexStoragePart;
import io.evitadb.spi.store.engine.model.CatalogFolderId;
import io.evitadb.store.catalog.Migration_2025_6.NoChangeHeaderInfoSupplier;
import io.evitadb.store.catalog.model.CatalogBootstrap;
import io.evitadb.store.model.header.CollectionFileReference;
import io.evitadb.store.model.header.EntityCollectionFileHeader;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.offsetIndex.OffsetIndexDescriptor;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.upgrade.ReleaseFixtureWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ObjLongConsumer;
import java.util.stream.IntStream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.api.query.QueryConstraints.attributeEquals;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.upgrade.ReleaseFixtureValues.BASE;
import static io.evitadb.test.upgrade.ReleaseFixtureValues.FAR;
import static io.evitadb.test.upgrade.ReleaseFixtureValues.U1;
import static io.evitadb.test.upgrade.ReleaseFixtureValues.U2;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** Verifies range unique repairs and refusals through storage publication, reopen and subsequent writes. */
@Tag(STORAGE)
@Tag(INDEXING)
@Isolated
@DisplayName("Migration_2026_3 — range unique keys across upgrade and reopen")
class Migration_2026_3_RangeUniqueUpgradeRoundTripTest implements EvitaTestSupport {
	/** The catalog of the range FILTER images. */
	private static final String RANGE_CATALOG = "rangeFilters";
	/** The schema scale of the decimal-range images, finer than some released keys and coarser than others. */
	private static final int DECIMAL_PLACES = 2;
	/** Supplies isolated copies of release catalogs. */
	private final ReleaseFixtureHarness harness = new ReleaseFixtureHarness(this);

	/** Different owners of equal current values must be diagnosed before publication. */
	@ParameterizedTest
	@ValueSource(strings = {"d10", "d11", "d11t"})
	@DisplayName("Should refuse equal unique values of different owners before publication")
	void shouldRefuseEqualUniqueValuesBeforePublication(@Nonnull String fixture) {
		final TestPaths paths = this.harness.copy(fixture);
		try {
			final var before = this.harness.bootstrapRecords(paths, fixture);
			assertEquals(6, before.getLast().storageProtocolVersion());
			final var files = ReleaseFixtureHarness.fileDigests(ReleaseFixtureHarness.catalogDirectory(paths, fixture));
			final RuntimeException failure = assertThrows(RuntimeException.class, () ->
				OfflineCatalogImages.withOfflineCatalog(newTestEvitaConfigurationBuilder(paths).build(), fixture,
					service -> Boolean.TRUE), "Unique collisions must refuse before publication");
			final String message = LegacyRepresentativeKeyPreflightTest.refusal(failure).getMessage();
			for (final String detail : List.of(fixture, "period", "product", "`product` 1", "`product` 2",
				"scope LIVE", "Nothing has been published - the catalog is unchanged.")) {
				assertTrue(message.contains(detail), message);
			}
			assertFalse(message.contains("Restore a pre-upgrade backup"), message);
			if (!fixture.equals("d11t")) {
				assertTrue(message.contains(U1.toString()), message);
				assertTrue(message.contains(U2.toString()), message);
			} else {
				assertTrue(message.contains("2026-01-01T00:00:00.000100Z"), message);
				assertTrue(message.contains("2026-01-01T00:00:00.000500Z"), message);
			}
			assertEquals(before, this.harness.bootstrapRecords(paths, fixture));
			assertEquals(6, this.harness.lastBootstrapStorageProtocol(paths, fixture));
			ReleaseFixtureHarness.assertByteIdentical(files, ReleaseFixtureHarness.catalogDirectory(paths, fixture));
		} finally {
			this.harness.cleanup(paths);
		}
	}

	/**
	 * Range collision detection spans nonadjacent buckets and pages, and ignores legitimate repeated ownership. The
	 * expected outcome is stated per case rather than derived from the other columns, so a changed refusal rule shows
	 * up as a failing case instead of moving the expectation along with it.
	 */
	@ParameterizedTest
	@CsvSource({"false,true,false,true,true", "true,true,false,true,true", "false,true,true,true,false",
		"true,true,true,true,false", "false,false,false,true,false", "true,false,false,true,false",
		"false,true,false,false,false", "true,true,false,false,false"})
	@DisplayName("Should inspect complete unique range filter trees without rejecting healthy ownership")
	void shouldInspectCompleteUniqueRangeFilterTrees(
		boolean paged, boolean unique, boolean sameOwner, boolean twins, boolean refused
	) {
		final TestPaths paths = createTestPaths("RangeFilter_" + paged + unique + sameOwner + twins);
		final String catalog = "ranges";
		try {
			try (final Evita evita = this.harness.boot(paths)) {
				evita.defineCatalog(catalog);
				try (final EvitaSessionContract session = evita.createReadWriteSession(catalog)) {
					session.defineEntitySchema("product").withAttribute("period", DateTimeRange.class,
						attribute -> {
							if (unique) {
								attribute.unique();
							} else {
								attribute.filterable();
							}
						})
						.updateVia(session);
					session.createNewEntity("product", 1).setAttribute("period", U1).upsertVia(session);
					session.createNewEntity("product", 2).setAttribute("period", FAR).upsertVia(session);
					session.goLiveAndClose();
				}
			}
			final var configuration = newTestEvitaConfigurationBuilder(paths).build();
			final var before = OfflineCatalogImages.lastBootstrap(configuration, catalog);
			OfflineCatalogImages.withOfflineCatalog(configuration, catalog, service -> {
				final long version = service.getLastCatalogVersion();
				final var catalogParts = service.getStoragePartPersistenceService(version);
				final var header = catalogParts.getCatalogHeader(version);
				final var reference = header.collectionFileIndex().get("product");
				final var collectionService = service.createEntityCollectionPersistenceService(Objects.requireNonNull(
					catalogParts.getStoragePart(version, reference.entityTypePrimaryKey(),
						EntityCollectionFileHeader.class)));
				final var parts = collectionService.getStoragePartPersistenceService();
				final int index = Objects.requireNonNull(collectionService.getEntityCollectionHeader()
					.globalEntityIndexPrimaryKey());
				final AttributeIndexKey key = new AttributeIndexKey(null, "period", null);
				final FilterIndexStoragePart old = Objects.requireNonNull(parts.getStoragePart(version,
					AttributeIndexStoragePart.computeUniquePartId(index, AttributeIndexType.FILTER, key,
						parts.getReadOnlyKeyCompressor()), FilterIndexStoragePart.class));
				final DateTimeRange distinct = DateTimeRange.between(
					BASE.plusDays(5),
					BASE.plusDays(6));
				final DateTimeRange separator = DateTimeRange.until(
					BASE.plusHours(20).withOffsetSameInstant(ZoneOffset.ofHoursMinutes(1, 30)));
				final ValueToRecordBitmap[] buckets = {
					new ValueToRecordBitmap(U2, new BaseBitmap(1)),
					new ValueToRecordBitmap(separator, new BaseBitmap(2)),
					new ValueToRecordBitmap(twins ? U1 : distinct, new BaseBitmap(sameOwner ? 1 : 3))
				};
				if (paged) {
					for (int i = 0; i < buckets.length; i++) {
						parts.putStoragePart(version, new FilterIndexLeafPagePart(index,
							new AttributeKeyWithIndexType(key, AttributeIndexType.FILTER), i,
							new ValueToRecord[]{buckets[i]}, null));
					}
				}
				parts.putStoragePart(version, new FilterIndexStoragePart(index, key, DateTimeRange.class,
					paged ? new ValueToRecordBitmap[0] : buckets, old.getRangeIndex(), 0, paged, paged ? 2 : -1,
					paged ? new int[]{0, 1, 2} : new int[0], false, -1, new int[0], old.getStoragePartPK()));
				final AtomicBoolean published = new AtomicBoolean();
				final Runnable migration = () -> Migration_2026_3.upgradeFromStorageProtocolVersion_6_to_9(
					header, 6, catalogParts, ignored -> collectionService, ignored -> published.set(true));
				if (refused) {
					final String message = LegacyRepresentativeKeyPreflightTest.refusal(
						assertThrows(RuntimeException.class, migration::run,
							"Equal range keys across filter parts must refuse before publication")).getMessage();
					assertTrue(message.contains(U1.toString()) && message.contains(U2.toString()), message);
					assertFalse(published.get(), "A collision must not invoke the publication callback");
				} else {
					migration.run();
					assertTrue(published.get(), "Healthy ownership must reach the publication callback");
				}
				assertTrue(collectionService.isClosed(), "The refused or successful planner must close its service");
				return Boolean.TRUE;
			});
			assertEquals(before, OfflineCatalogImages.lastBootstrap(configuration, catalog));
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Release 2026.1 keyed a decimal range at its own scale, and 2026.2 folded a unique attribute onto that FILTER
	 * tree with the keys kept, so two owners of numerically equal ranges such as `[0.1,0.1]` and `[0.100,0.100]` hold
	 * two keys there. At the frozen index scale the paged rewrite merges their buckets. The inline root retains its
	 * buckets during the rewrite, and the inline loader normalizes them into one key. The owners must therefore be
	 * refused before publication, whether the release order puts their buckets side by side or apart, inline or across
	 * pages. Repeated contributions of one owner, a filter-only tree and
	 * keys that stay apart at the frozen scale must publish. The expected outcome is stated per case.
	 */
	@ParameterizedTest
	@CsvSource({"true,true,false,INVERTED,true", "true,true,false,ADJACENT,true", "false,true,false,INVERTED,true",
		"false,true,false,ADJACENT,true", "true,true,true,INVERTED,false", "true,false,false,INVERTED,false",
		"true,true,false,DISTINCT,false", "false,true,false,DISTINCT,false"})
	@DisplayName("Should refuse owners of decimal ranges meeting at the frozen scale before publication")
	void shouldRefuseDecimalRangeOwnersMeetingAtFrozenScale(
		boolean paged, boolean unique, boolean sameOwner, @Nonnull DecimalLayout layout, boolean refused
	) {
		final TestPaths paths = createTestPaths("DecimalRange_" + paged + unique + sameOwner + layout);
		try {
			final EvitaConfiguration configuration = writeRangeImage(
				paths, BigDecimalNumberRange.class, unique, List.of(decimal("1"), decimal("2"), decimal("3")),
				layout.buckets(sameOwner), paged, DECIMAL_PLACES
			);
			OfflineCatalogImages.stamp(configuration, RANGE_CATALOG, 6, 6);
			final List<CatalogBootstrap> before = OfflineCatalogImages.bootstrapRecords(configuration, RANGE_CATALOG);
			final Executable upgrade = () -> OfflineCatalogImages.withOfflineCatalog(
				configuration, RANGE_CATALOG, service -> Boolean.TRUE);
			if (refused) {
				final String message = LegacyRepresentativeKeyPreflightTest.refusal(assertThrows(
					RuntimeException.class, upgrade,
					"Two owners of one decimal-range key at the frozen scale must refuse before publication"
				)).getMessage();
				for (final String detail : List.of("range", "`product` 1", "`product` 3", layout.first().toString(),
					layout.twin().toString(), "Nothing has been published")) {
					assertTrue(message.contains(detail), message);
				}
				assertEquals(before, OfflineCatalogImages.bootstrapRecords(configuration, RANGE_CATALOG),
					"A refused upgrade must leave the published bootstrap records unchanged");
				assertEquals(6, OfflineCatalogImages.lastBootstrap(configuration, RANGE_CATALOG)
					.storageProtocolVersion());
			} else {
				assertDoesNotThrow(upgrade, "Ranges meeting no other owner must reach publication");
				assertEquals(PersistenceService.STORAGE_PROTOCOL_VERSION,
					OfflineCatalogImages.lastBootstrap(configuration, RANGE_CATALOG).storageProtocolVersion());
				try (final Evita evita = this.harness.boot(paths)) {
					ReleaseFixtureHarness.requireAlive(evita, RANGE_CATALOG);
				}
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Inherited unique ranges meet at zero index places even though the schema's two places keep them distinct. */
	@ParameterizedTest
	@CsvSource({"4,true", "4,false", "5,true", "5,false", "6,true", "6,false"})
	@DisplayName("Should refuse inherited decimal-range collisions before publishing any bootstrap record")
	void shouldRefuseInheritedDecimalRangesBeforePublication(int protocol, boolean paged) {
		final TestPaths paths = createTestPaths("InheritedDecimalRange_" + protocol + paged);
		try {
			final BigDecimalNumberRange first = decimal("0.1");
			final BigDecimalNumberRange second = decimal("0.20");
			final EvitaConfiguration configuration = writeRangeImage(
				paths, BigDecimalNumberRange.class, true, List.of(first, second),
				new ValueToRecordBitmap[]{bucket(first, 1), bucket(second, 2)}, paged, 0
			);
			final String message = assertRefusalBeforePublication(configuration, protocol);
			for (final String detail : List.of(
				"attribute `range` of entity `product` (scope LIVE)",
				"`[0.1,0.1]` held by `product` 1", "`[0.20,0.20]` held by `product` 2",
				"equal at the index's inherited 0 decimal places while the schema declares 2",
				"Load the affected collections from source into a new catalog on this version, "
					+ "which builds indexes at their schema scales; values that are equal at the schema scale are "
					+ "refused there as unique conflicts and must be corrected in the source first. Collisions:"
			)) {
				assertTrue(message.contains(detail), message);
			}
			assertFalse(message.contains("change or remove"), message);
			assertFalse(message.contains("retry the upgrade"), message);
			assertFalse(message.contains("Correct these pairs in the source first"), message);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** A type-level collision requires live contributions from both partitions at the frozen scale. */
	@ParameterizedTest(name = "protocol {0}, stale spelling: {1}")
	@CsvSource({"4,false", "5,false", "6,false", "4,true", "5,true", "6,true"})
	@DisplayName("Should refuse folded type-level decimal keys only when both partitions hold the key")
	void shouldCheckLiveTypeLevelDecimalRangeCollisions(int protocol, boolean stale) {
		final TestPaths paths = createTestPaths("TypeLevelDecimalRange_" + protocol + stale);
		try {
			final int liveTarget = stale ? 2 : 1;
			final int otherTarget = stale ? 1 : 2;
			final EvitaConfiguration configuration = writeTypeLevelRangeImage(paths,
				stale ? List.of(List.of("2"), List.of("0.1")) : List.of(List.of("0.1"), List.of("0.104")),
				new RangePosting("0.1", liveTarget), new RangePosting("0.104", otherTarget),
				stale ? new RangePosting("2", otherTarget) : null
			);
			if (stale) {
				OfflineCatalogImages.stamp(configuration, RANGE_CATALOG, protocol, protocol);
				try (final Evita evita = this.harness.boot(paths)) {
					ReleaseFixtureHarness.requireAlive(evita, RANGE_CATALOG);
					final Catalog catalog = (Catalog) evita.getCatalogInstance(RANGE_CATALOG).orElseThrow();
					final EntityCollection collection = catalog.getCollectionForEntityOrThrowException("product");
					final EntityIndex index = collection.getIndexByKeyIfExists(
						new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.LIVE, "brand"));
					final AttributeIndexKey key = new AttributeIndexKey("brand", "range", null);
					final int stalePartition = index.getFilterIndex(key).getRecordsEqualTo(decimal("2")).getFirst();
					final int live = collection.getIndexByKeyIfExists(new EntityIndexKey(
						EntityIndexType.REFERENCED_ENTITY, Scope.LIVE,
						new RepresentativeReferenceKey(new ReferenceKey("brand", liveTarget), new Serializable[0])
					)).getPrimaryKey();
					assertTrue(stalePartition < live);
					assertAll(
						() -> assertArrayEquals(new int[]{live}, index.getFilterIndex(key)
							.getRecordsEqualTo(decimal("0.1")).getArray()),
						() -> assertEquals(live, index.getUniqueIndex(key).getRecordIdByUniqueValue(decimal("0.1")))
					);
				}
				assertEquals(PersistenceService.STORAGE_PROTOCOL_VERSION,
					OfflineCatalogImages.lastBootstrap(configuration, RANGE_CATALOG).storageProtocolVersion());
			} else {
				final String message = assertRefusalBeforePublication(configuration, protocol, () -> {
					try (final Evita evita = this.harness.boot(paths)) {
						evita.waitUntilFullyInitialized();
					}
				});
				for (final String detail : List.of("range", "product", "brand", "[0.1,0.1]", "[0.104,0.104]")) {
					assertTrue(message.contains(detail), message);
				}
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Different live and persisted spellings still identify the same frozen key. */
	@ParameterizedTest
	@ValueSource(ints = {4, 5, 6})
	@DisplayName("Should refuse live type-level twins with a different spelling before publication")
	void shouldRefuseLiveTypeLevelTwinsWithAnAlternateSpelling(int protocol) {
		final TestPaths paths = createTestPaths("AlternateTypeLevelRange_" + protocol);
		try {
			final EvitaConfiguration configuration = writeTypeLevelRangeImage(paths,
				List.of(List.of("0.1"), List.of("0.104")),
				new RangePosting("0.1", 1), new RangePosting("0.103", 2));
			final String message = assertRefusalBeforePublication(
				configuration, protocol, () -> runInlineUpgrade(configuration));
			assertTrue(message.contains("[0.104,0.104]"), message);
			assertFalse(message.contains("[0.103,0.103]"), message);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Runs the storage upgrade work phase directly, including protocol 4. */
	private static void runInlineUpgrade(@Nonnull EvitaConfiguration configuration) {
		final CatalogFolderId folder = new CatalogFolderId(
			OfflineCatalogImages.catalogFolder(configuration, RANGE_CATALOG).getFileName().toString());
		final Scheduler scheduler = new Scheduler(new ScheduledThreadPoolExecutor(1));
		try (final ExportFileService export = new ExportFileService(configuration.export(), scheduler)) {
			DefaultCatalogPersistenceService.runStorageProtocolUpgrade(
				RANGE_CATALOG, folder, configuration.storage(), configuration.transaction(), scheduler, export);
		} finally {
			scheduler.shutdownNow();
		}
	}

	/** The source-correction advice must name the two partitions still equal at the schema scale. */
	@Test
	@DisplayName("Should report the type-level pair requiring correction before import")
	void shouldReportTypeLevelTwinsAtTheSchemaScale() {
		final TestPaths paths = createTestPaths("TypeLevelRangeSourceCorrection");
		try {
			final EvitaConfiguration configuration = writeTypeLevelRangeImage(paths,
				List.of(List.of("0.1"), List.of("0.104"), List.of("0.103")),
				new RangePosting("0.1", 1), new RangePosting("0.104", 2), new RangePosting("0.1040", 3));
			// Write the historical spelling offline because the current writer rejects it at schema scale 3.
			rewriteProductCollection(paths, (collection, version) -> {
				final OffsetIndexStoragePartPersistenceService parts = collection.getStoragePartPersistenceService();
				final EntitySchema schema =
					parts.getStoragePart(version, 1, EntitySchemaStoragePart.class).entitySchema();
				EntitySchemaContext.executeWithSchemaContext(schema, () -> {
					final ReferencesStoragePart body = parts.getStoragePart(version, 3, ReferencesStoragePart.class);
					final Reference original = body.getReferences()[0];
					final AttributeKey key = new AttributeKey("range");
					final Reference respelled = new Reference(schema, original.getReferenceSchemaOrThrow(),
						original.version(), original.getReferenceKey(), null,
						Map.of(key, new AttributeValue(key, decimal("0.1040"))),
						false);
					return parts.putStoragePart(version, new ReferencesStoragePart(
						3, body.getLastUsedPrimaryKey(), new Reference[]{respelled}, -1));
				});
			});
			final String message = assertRefusalBeforePublication(configuration, 6);
			final int correction = message.indexOf("Correct these pairs in the source first");
			assertTrue(correction >= 0, message);
			final String advice = message.substring(correction);
			assertTrue(advice.contains("[0.104,0.104]") && advice.contains("[0.1040,0.1040]"), advice);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Counts reference-part reads at the real storage reader with most owners in one target partition. */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("Should read only owners narrowed by the reduced partition FILTER")
	void shouldReadOnlyNarrowedReferenceOwners(boolean crossPartition) {
		final TestPaths paths = createTestPaths("TypeLevelRangeReadCount_" + crossPartition);
		try {
			final List<String> shared = List.of("1", "2", "3", "4", "5", "0.104");
			final EvitaConfiguration configuration = writeTypeLevelRangeImage(paths,
				crossPartition ? List.of(shared, List.of("20")) : List.of(shared),
				new RangePosting("0.103", 1), new RangePosting("0.104", crossPartition ? 2 : 1));
			OfflineCatalogImages.withOfflineCatalog(configuration, RANGE_CATALOG, service -> {
				final long version = service.getLastCatalogVersion();
				final CollectionFileReference reference = service.getStoragePartPersistenceService(version)
					.getCatalogHeader(version).collectionFileIndex().get("product");
				final DefaultEntityCollectionPersistenceService collection =
					service.getOrCreateEntityCollectionPersistenceService(
						version, "product", reference.entityTypePrimaryKey()
					);
				final OffsetIndexStoragePartPersistenceService parts =
					spy(collection.getStoragePartPersistenceService());
				final EntitySchema schema =
					parts.getStoragePart(version, 1, EntitySchemaStoragePart.class).entitySchema();
				final Set<Integer> indexes =
					Set.copyOf(collection.getEntityCollectionHeader().usedEntityIndexPrimaryKeys());
				final Migration_2026_3.ReferenceRangePostingChecks checks =
					new Migration_2026_3.ReferenceRangePostingChecks();
				final List<Migration_2026_3.UniqueKeyCollision> collisions = new ArrayList<>();
				Migration_2026_3.detectFoldedUniqueCollisions(
					version, schema, indexes, parts, collisions, true, checks);
				Migration_2026_3.detectFoldedUniqueCollisions(
					version, schema, indexes, parts, collisions, false, checks);
				assertTrue(collisions.isEmpty());
				verify(parts, times(crossPartition ? 1 : 0))
					.getStoragePart(eq(version), anyLong(), eq(ReferencesStoragePart.class));
				return Boolean.TRUE;
			});
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Three owners meet at the inherited zero places, and two of them stay equal at the schema's two places: a fresh
	 * load can tell only the first owner apart, so the pair it cannot must be corrected in the source first.
	 */
	@Test
	@DisplayName("Should advise source correction for owners that stay equal at the schema scale")
	void shouldAdviseSourceCorrectionForOwnersEqualAtSchemaScale() {
		final TestPaths paths = createTestPaths("ThreeOwnerInheritedDecimalRange");
		try {
			final BigDecimalNumberRange first = decimal("0.1");
			final BigDecimalNumberRange second = decimal("0.20");
			final BigDecimalNumberRange third = decimal("0.200");
			final EvitaConfiguration configuration = writeRangeImage(
				paths, BigDecimalNumberRange.class, true, List.of(decimal("1"), decimal("2"), decimal("3")),
				new ValueToRecordBitmap[]{bucket(first, 1), bucket(second, 2), bucket(third, 3)}, false, 0
			);

			final String message = assertRefusalBeforePublication(configuration, 6);

			final String structure = "attribute `range` of entity `product` (scope LIVE), with keys equal at the " +
				"index's inherited 0 decimal places while the schema declares 2: ";
			assertTrue(message.contains("Then load the affected collections from source into a new catalog on this " +
				"version. Collisions: " + structure + "`" + second + "` held by `product` 2 and `" + third +
				"` held by `product` 3."), message);
			assertTrue(message.contains("must be corrected in the source first. Collisions: " + structure + "`" +
				first + "` held by `product` 1 and `" + second + "` held by `product` 2."), message);
			assertFalse(message.contains("held by `product` 1 and `" + third + "`"), message);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * A decimal range indexed in reference partitions has a FILTER root in every partition besides the global one,
	 * and every root of a 2026.1 catalog inherits the same scale: the upgrade reports the attribute's mismatch once.
	 */
	@Test
	@DisplayName("Should warn once about the inherited scale of a decimal range held by several indexes")
	void shouldWarnOnceAboutInheritedScaleOfPartitionedDecimalRanges() {
		final TestPaths paths = createTestPaths("PartitionedInheritedDecimalRange");
		final Logger logger = (Logger) LoggerFactory.getLogger(Migration_2026_3.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			try (final Evita evita = this.harness.boot(paths)) {
				evita.defineCatalog(RANGE_CATALOG);
				try (final EvitaSessionContract session = evita.createReadWriteSession(RANGE_CATALOG)) {
					session.defineEntitySchema("brand").updateVia(session);
					session.defineEntitySchema("product")
						.withAttribute("range", BigDecimalNumberRange.class,
							attribute -> attribute.filterable().indexDecimalPlaces(DECIMAL_PLACES))
						.withReferenceToEntity("brand", "brand", Cardinality.ZERO_OR_MORE, reference -> reference
							.indexedForFilteringAndPartitioning()
							.indexedWithComponentsInScope(Scope.LIVE, ReferenceIndexedComponents.REFERENCED_ENTITY))
						.updateVia(session);
					session.createNewEntity("brand", 1).upsertVia(session);
					session.createNewEntity("brand", 2).upsertVia(session);
					for (int owner = 1; owner <= 4; owner++) {
						session.createNewEntity("product", owner)
							.setAttribute("range", decimal(String.valueOf(owner)))
							.setReference("brand", owner <= 2 ? 1 : 2)
							.upsertVia(session);
					}
					session.goLiveAndClose();
				}
			}
			final int rewrittenRoots = inheritZeroScaleInEveryFilterRoot(paths, "range");
			assertTrue(rewrittenRoots >= 2, "The attribute must have FILTER roots in several indexes");
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			OfflineCatalogImages.stamp(configuration, RANGE_CATALOG, 6, 6);

			OfflineCatalogImages.withOfflineCatalog(configuration, RANGE_CATALOG, service -> Boolean.TRUE);

			assertEquals(PersistenceService.STORAGE_PROTOCOL_VERSION,
				OfflineCatalogImages.lastBootstrap(configuration, RANGE_CATALOG).storageProtocolVersion());
			final List<String> warnings = appender.list.stream()
				.filter(event -> event.getLevel() == Level.WARN)
				.map(ILoggingEvent::getFormattedMessage)
				.filter(message -> message.contains("decimal range FILTER index")).toList();
			assertEquals(1, warnings.size(), warnings.toString());
		} finally {
			logger.detachAppender(appender);
			appender.stop();
			cleanupTestPaths(paths);
		}
	}

	/**
	 * A decimal range FILTER whose stored scale differs from the schema's is reported after publication, whether the
	 * tree is filter-only and merges owners or unique and keeps them apart; a tree at the schema scale is not reported.
	 */
	@ParameterizedTest
	@CsvSource({"false,0,0.20,1", "true,0,2,1", "false,2,0.20,0"})
	@DisplayName("Should publish and warn only when a decimal range FILTER scale differs from the schema")
	void shouldWarnOnlyWhenDecimalRangeFilterScaleDiffersFromSchema(
		boolean unique, int frozenScale, @Nonnull String secondPoint, int expectedWarnings
	) {
		final TestPaths paths = createTestPaths("InheritedDecimalRangeWarning_" + unique + frozenScale);
		final Logger logger = (Logger) LoggerFactory.getLogger(Migration_2026_3.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			final BigDecimalNumberRange first = decimal("0.1");
			final BigDecimalNumberRange second = decimal(secondPoint);
			final EvitaConfiguration configuration = writeRangeImage(
				paths, BigDecimalNumberRange.class, unique, List.of(first, second),
				new ValueToRecordBitmap[]{bucket(first, 1), bucket(second, 2)}, true, frozenScale
			);
			OfflineCatalogImages.stamp(configuration, RANGE_CATALOG, 6, 6);
			OfflineCatalogImages.withOfflineCatalog(configuration, RANGE_CATALOG, service -> Boolean.TRUE);
			assertEquals(PersistenceService.STORAGE_PROTOCOL_VERSION,
				OfflineCatalogImages.lastBootstrap(configuration, RANGE_CATALOG).storageProtocolVersion());
			final List<String> warnings = appender.list.stream()
				.filter(event -> event.getLevel() == Level.WARN)
				.map(ILoggingEvent::getFormattedMessage)
				.filter(message -> message.contains("decimal range FILTER index")).toList();
			assertEquals(expectedWarnings, warnings.size(), warnings.toString());
			for (final String warning : warnings) {
				for (final String detail : List.of(
					"Catalog `rangeFilters`, collection `product`, scope LIVE, attribute `range`",
					"at 0 decimal places while the schema declares 2",
					"Equality is decided at the index's 0 decimal places",
					"Range queries with fractional points can miss matches",
					"Writes to the attribute fail until the collection is republished",
					"Run a full reindex by republishing the collection from source"
				)) {
					assertTrue(warning.contains(detail), warning);
				}
			}
		} finally {
			logger.detachAppender(appender);
			appender.stop();
			cleanupTestPaths(paths);
		}
	}

	/** Identically rendered bounds can retain different scales and survive as distinct legacy keys. */
	@Test
	@DisplayName("Should report the retained precision of identically printed decimal-range keys")
	void shouldReportRetainedPrecisionOfIdenticallyPrintedRanges() {
		final TestPaths paths = createTestPaths("IdenticalDecimalRangeSpellings");
		try {
			final EvitaConfiguration configuration = writeRangeImage(
				paths, BigDecimalNumberRange.class, true, List.of(decimal("1"), decimal("2")),
				new ValueToRecordBitmap[]{
					bucket(BigDecimalNumberRange.between(BigDecimal.ONE, BigDecimal.ONE, 0), 1),
					bucket(BigDecimalNumberRange.between(BigDecimal.ONE, BigDecimal.ONE, 1), 2)
				}, false, 0
			);
			final String message = assertRefusalBeforePublication(configuration, 6);
			assertTrue(message.contains("`[1,1]` (retained precision 0 decimal places) held by `product` 1"), message);
			assertTrue(message.contains("`[1,1]` (retained precision 1 decimal places) held by `product` 2"), message);
			assertTrue(message.contains("Correct these pairs in the source first"), message);
			assertTrue(message.contains("Then load the affected collections from source into a new catalog"), message);
			assertFalse(message.contains("change or remove"), message);
			assertFalse(message.contains("retry the upgrade"), message);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Protocol 5 checks date-time FILTER collisions before publication and still upgrades a healthy unique tree. */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@DisplayName("Should check unique date-time range FILTER keys before publishing from protocol 5")
	void shouldCheckDateTimeRangesBeforeProtocol5Publication(boolean collision) {
		final TestPaths paths = createTestPaths("ChainedDateTimeRange_" + collision);
		try {
			final ValueToRecordBitmap[] buckets = collision ?
				new ValueToRecordBitmap[]{bucket(U1, 1), bucket(U2, 2)} :
				new ValueToRecordBitmap[]{bucket(FAR, 2), bucket(U1, 1)};
			final EvitaConfiguration configuration = writeRangeImage(
				paths, DateTimeRange.class, true, List.of(U1, FAR), buckets, true, 0
			);
			if (collision) {
				final String message = assertRefusalBeforePublication(configuration, 5);
				assertTrue(message.contains("`" + U1 + "` held by `product` 1"), message);
				assertTrue(message.contains("`" + U2 + "` held by `product` 2"), message);
			} else {
				OfflineCatalogImages.stamp(configuration, RANGE_CATALOG, 5, 5);
				OfflineCatalogImages.withOfflineCatalog(configuration, RANGE_CATALOG, service -> Boolean.TRUE);
				assertEquals(PersistenceService.STORAGE_PROTOCOL_VERSION,
					OfflineCatalogImages.lastBootstrap(configuration, RANGE_CATALOG).storageProtocolVersion());
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** A scalar-time refusal reports the intermediate bootstrap both on the protocol-5 chain and on retry. */
	@Test
	@DisplayName("Should report intermediate publication on both attempts to upgrade a scalar temporal collision")
	void shouldReportIntermediatePublicationForLateUniqueRefusal() {
		final TestPaths paths = createTestPaths("ChainedScalarTemporalCollision");
		try {
			final EvitaConfiguration configuration = writeRangeImage(
				paths, OffsetDateTime.class, true, List.of(BASE, BASE.plusSeconds(1)),
				new ValueToRecordBitmap[]{
					bucket(Instant.parse("2026-01-01T00:00:00.000100Z"), 1),
					bucket(Instant.parse("2026-01-01T00:00:00.000500Z"), 2)
				}, false, 0
			);
			OfflineCatalogImages.stamp(configuration, RANGE_CATALOG, 5, 5);
			final List<CatalogBootstrap> before = OfflineCatalogImages.bootstrapRecords(configuration, RANGE_CATALOG);
			final Executable upgrade =
				() -> OfflineCatalogImages.withOfflineCatalog(configuration, RANGE_CATALOG, service -> Boolean.TRUE);
			final String message = LegacyRepresentativeKeyPreflightTest.refusal(assertThrows(
				RuntimeException.class, upgrade
			)).getMessage();
			final List<CatalogBootstrap> after = OfflineCatalogImages.bootstrapRecords(configuration, RANGE_CATALOG);
			assertEquals(before.size() + 1, after.size());
			assertEquals(before, after.subList(0, before.size()));
			assertEquals(PersistenceService.STORAGE_PROTOCOL_VERSION, after.getLast().storageProtocolVersion());
			assertTrue(message.contains("published through catalog header protocol 6"), message);
			assertTrue(message.contains(
				"Restore a pre-upgrade backup and apply the advice below to the restored copy. Start the evitaDB " +
					"version that wrote this catalog on it"), message);
			assertFalse(message.contains("Nothing has been published"), message);
			final String retryMessage = LegacyRepresentativeKeyPreflightTest.refusal(
				assertThrows(RuntimeException.class, upgrade)
			).getMessage();
			assertEquals(message, retryMessage, "A retry must retain the intermediate publication and recovery advice");
			assertEquals(after, OfflineCatalogImages.bootstrapRecords(configuration, RANGE_CATALOG),
				"The retry must preserve the intermediate bootstrap and its history");
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** A native protocol-6 refusal can list a date-time pair and an inherited-scale decimal-range pair together. */
	@Test
	@DisplayName("Should give each collision in a mixed refusal its own recovery advice")
	void shouldGiveEachCollisionItsOwnRecoveryAdvice() {
		final TestPaths paths = createTestPaths("MixedUniqueCollisions");
		final BigDecimalNumberRange first = decimal("0.1");
		final BigDecimalNumberRange second = decimal("0.20");
		try {
			try (final Evita evita = this.harness.boot(paths)) {
				evita.defineCatalog(RANGE_CATALOG);
				try (final EvitaSessionContract session = evita.createReadWriteSession(RANGE_CATALOG)) {
					session.defineEntitySchema("product")
						.withAttribute("moment", OffsetDateTime.class, attribute -> attribute.unique())
						.withAttribute("range", BigDecimalNumberRange.class,
							attribute -> attribute.unique().indexDecimalPlaces(DECIMAL_PLACES))
						.updateVia(session);
					session.createNewEntity("product", 1)
						.setAttribute("moment", BASE).setAttribute("range", first).upsertVia(session);
					session.createNewEntity("product", 2)
						.setAttribute("moment", BASE.plusSeconds(1)).setAttribute("range", second).upsertVia(session);
					session.goLiveAndClose();
				}
			}
			final EvitaConfiguration configuration = replaceFilterRoots(
				paths,
				new FilterImage("range", new ValueToRecordBitmap[]{bucket(first, 1), bucket(second, 2)}, false, 0),
				new FilterImage("moment", new ValueToRecordBitmap[]{
					bucket(Instant.parse("2026-01-01T00:00:00.000100Z"), 1),
					bucket(Instant.parse("2026-01-01T00:00:00.000500Z"), 2)
				}, false, 0)
			);
			final String message = assertRefusalBeforePublication(configuration, 6);
			assertTrue(message.contains(
				"change or remove one value of every pair, and then start this version again. " +
					"Collisions: attribute `moment`"), message);
			assertTrue(message.contains(
				"Load the affected collections from source into a new catalog on this version, " +
					"which builds indexes at their schema scales; values that are equal at the schema scale are " +
					"refused there as unique conflicts and must be corrected in the source first. " +
					"Collisions: attribute `range`"), message);
			assertTrue(message.contains("`[0.20,0.20]` held by `product` 2"), message);
			assertTrue(message.contains("`2026-01-01T00:00:00.000500Z` held by `product` 2"), message);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Stamps the image, opens it through the real dispatcher and verifies both bootstrap records and file bytes.
	 *
	 * @param configuration the configuration of the stopped engine holding the image
	 * @param protocol      the storage protocol both the catalog header and the bootstrap record are stamped with
	 * @return the refusal message
	 */
	@Nonnull
	private static String assertRefusalBeforePublication(@Nonnull EvitaConfiguration configuration, int protocol) {
		return assertRefusalBeforePublication(configuration, protocol,
			() -> OfflineCatalogImages.withOfflineCatalog(configuration, RANGE_CATALOG, service -> Boolean.TRUE));
	}

	/** Checks that the given upgrade entry point refuses before changing any published bytes. */
	@Nonnull
	private static String assertRefusalBeforePublication(
		@Nonnull EvitaConfiguration configuration, int protocol, @Nonnull Executable upgrade
	) {
		final CatalogBootstrap original = OfflineCatalogImages.stamp(configuration, RANGE_CATALOG, protocol, protocol);
		final List<CatalogBootstrap> before = OfflineCatalogImages.bootstrapRecords(configuration, RANGE_CATALOG);
		final Map<String, String> files =
			ReleaseFixtureHarness.fileDigests(OfflineCatalogImages.catalogFolder(configuration, RANGE_CATALOG));
		final String message = LegacyRepresentativeKeyPreflightTest.refusal(
			assertThrows(RuntimeException.class, upgrade)
		).getMessage();
		final List<CatalogBootstrap> after = OfflineCatalogImages.bootstrapRecords(configuration, RANGE_CATALOG);
		assertEquals(before, after);
		assertEquals(original, after.getLast());
		ReleaseFixtureHarness.assertByteIdentical(
			files, OfflineCatalogImages.catalogFolder(configuration, RANGE_CATALOG)
		);
		assertTrue(message.contains("Nothing has been published - the catalog is unchanged"), message);
		assertFalse(message.contains("Restore a pre-upgrade backup"), message);
		return message;
	}

	/** Cross-page duplicates need the same complete-payload decision as inline roots. */
	@ParameterizedTest
	@CsvSource({"false,false", "false,true", "true,false", "true,true"})
	@DisplayName("Should plan range twins across inline roots and separate leaf pages")
	void shouldPlanRangeTwinsAcrossStorageParts(boolean paged, boolean sameEntry) {
		final TestPaths paths = createTestPaths("RangeUnique_" + paged + "_" + sameEntry);
		final String catalog = "d10s";
		try {
			try (final Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureWriter.replay(evita, ReleaseFixtureHarness.recipe(catalog));
			}
			final var configuration = newTestEvitaConfigurationBuilder(paths).build();
			final int fileIndex = OfflineCatalogImages.lastBootstrap(configuration, catalog).catalogFileIndex();
			final CatalogBootstrap legacyBootstrap = OfflineCatalogImages.withOfflineCatalog(
				configuration, catalog, service -> {
				final long version = service.getLastCatalogVersion();
				final var parts = service.getStoragePartPersistenceService(version);
				final var header = parts.getCatalogHeader(version);
				final AttributeKey key = new AttributeKey("periods");
				final GlobalUniqueIndexStoragePart old = Objects.requireNonNull(parts.getStoragePart(
					version, GlobalUniqueIndexStoragePart.computeUniquePartId(
						Scope.LIVE, key, parts.getReadOnlyKeyCompressor()), GlobalUniqueIndexStoragePart.class
				));
				final Serializable[] original = Objects.requireNonNull(old.getValues());
				final long[] payloads = Objects.requireNonNull(old.getPayloads());
				final long first = payloads[original[0].equals(U1) ? 0 : 1];
				final long far = payloads[original[0].equals(FAR) ? 0 : 1];
				final Serializable[] values = {U2, U1, FAR};
				final long[] owners = {first, sameEntry ? first : far, far};
				if (paged) {
					for (int i = 0; i < values.length; i++) {
						parts.putStoragePart(version, new GlobalUniqueIndexLeafPagePart(
							Scope.LIVE, key, i, new Serializable[]{values[i]}, new long[]{owners[i]}));
					}
					parts.putStoragePart(version, GlobalUniqueIndexStoragePart.paged(
						Scope.LIVE, key, old.getType(), 2, new int[]{0, 1, 2},
						old.getLocaleIndex(), old.getStoragePartPK()));
				} else {
					parts.putStoragePart(version, new GlobalUniqueIndexStoragePart(
						Scope.LIVE, key, old.getType(), values, owners, old.getLocaleIndex(), old.getStoragePartPK()));
				}
				parts.writeCatalogHeader(6, version, service.getCatalogStoragePath(), header.walFileReference(),
					header.collectionFileIndex(), header.catalogId(), catalog, header.catalogState(),
					header.lastEntityCollectionPrimaryKey());
				return service.recordBootstrap(version, fileIndex, null);
			});
			OfflineCatalogImages.appendBootstrapRecord(configuration, catalog, new CatalogBootstrap(
				6, legacyBootstrap.catalogVersion(), legacyBootstrap.catalogFileIndex(), legacyBootstrap.timestamp(),
				legacyBootstrap.fileLocation()));
			final var before = this.harness.bootstrapRecords(paths, catalog);
			if (sameEntry) {
				try (final Evita evita = this.harness.boot(paths)) {
					ReleaseFixtureHarness.requireAlive(evita, catalog);
					for (final DateTimeRange twin : List.of(U1, U2)) {
						assertEquals(List.of(1), ReleaseFixtureHarness.pks(evita, catalog,
							query(collection("product"), filterBy(attributeEquals("periods", twin)))));
					}
				}
				OfflineCatalogImages.withOfflineCatalog(configuration, catalog, service -> {
					final long version = service.getLastCatalogVersion();
					assertEquals(PersistenceService.STORAGE_PROTOCOL_VERSION,
						service.getStoragePartPersistenceService(version).getCatalogHeader(version)
							.storageProtocolVersion());
					return Boolean.TRUE;
				});
			} else {
				final RuntimeException failure = assertThrows(RuntimeException.class, () ->
					OfflineCatalogImages.withOfflineCatalog(configuration, catalog, service -> Boolean.TRUE),
					"Cross-part unique collisions must refuse before publication");
				final String message = LegacyRepresentativeKeyPreflightTest.refusal(failure).getMessage();
				assertTrue(message.contains(U1.toString()) && message.contains(U2.toString()), message);
				assertEquals(before, this.harness.bootstrapRecords(paths, catalog));
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** The index relation folds once, survives reopen, and releases the key once on replacement and removal. */
	@Test
	@DisplayName("Should persist one complete owner for equal range array values")
	void shouldPersistOneCompleteOwnerForEqualRangeArrayValues() {
		final TestPaths paths = this.harness.copy("d10s");
		try {
			OfflineCatalogImages.withOfflineCatalog(
				newTestEvitaConfigurationBuilder(paths).build(), "d10s", service -> {
				final long version = service.getLastCatalogVersion();
				final var parts = service.getStoragePartPersistenceService(version);
				final GlobalUniqueIndexStoragePart root = Objects.requireNonNull(parts.getStoragePart(
					version, GlobalUniqueIndexStoragePart.computeUniquePartId(
						Scope.LIVE, new AttributeKey("periods"), parts.getReadOnlyKeyCompressor()
					), GlobalUniqueIndexStoragePart.class
				));
				assertEquals(2, Objects.requireNonNull(root.getValues()).length,
					"Equal range spellings of one complete owner must be persisted as one key");
				final long[] payloads = Objects.requireNonNull(root.getPayloads());
				for (int i = 0; i < root.getValues().length; i++) {
					assertEquals(root.getValues()[i].equals(U1) ? 1 : 2, (int) payloads[i]);
				}
				return Boolean.TRUE;
			});
			try (final Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureHarness.requireAlive(evita, "d10s");
				for (final DateTimeRange twin : List.of(U1, U2)) {
					assertEquals(List.of(1), ReleaseFixtureHarness.pks(evita, "d10s",
						query(collection("product"), filterBy(attributeEquals("periods", twin)))));
				}
				evita.updateCatalog("d10s", session -> {
					session.getEntity("product", 1, attributeContentAll())
						.orElseThrow().openForWrite().setAttribute("periods", new DateTimeRange[]{DateTimeRange.between(
							BASE.plusDays(20), BASE.plusDays(21))}).upsertVia(session);
					session.createNewEntity("product", 3)
						.setAttribute("periods", new DateTimeRange[]{U2}).upsertVia(session);
					session.deleteEntity("product", 1);
					session.createNewEntity("product", 4)
						.setAttribute("periods", new DateTimeRange[]{DateTimeRange.between(
						BASE.plusDays(20), BASE.plusDays(21))}).upsertVia(session);
				});
			}
			try (final Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureHarness.requireAlive(evita, "d10s");
				assertEquals(List.of(3), ReleaseFixtureHarness.pks(evita, "d10s",
					query(collection("product"), filterBy(attributeEquals("periods", U1)))));
				assertEquals(List.of(2), ReleaseFixtureHarness.pks(evita, "d10s",
					query(collection("product"), filterBy(attributeEquals("periods", FAR)))));
				assertEquals(List.of(4), ReleaseFixtureHarness.pks(evita, "d10s", query(collection("product"),
					filterBy(attributeEquals("periods",
						DateTimeRange.between(BASE.plusDays(20), BASE.plusDays(21)))))));
			}
		} finally {
			this.harness.cleanup(paths);
		}
	}

	/**
	 * Boots the current engine to write a real `product` collection, then replaces its FILTER root offline with
	 * buckets in release order, inline or one per leaf page. Publishes the image so it can be stamped and reopened.
	 *
	 * @param paths       the isolated test paths
	 * @param type        the schema attribute type
	 * @param unique      whether the attribute is unique, folding its unique index onto the FILTER tree
	 * @param values      the values used to populate the collection before the root is replaced
	 * @param buckets     the buckets in the order the release stored them
	 * @param paged       whether the buckets live in leaf pages rather than inline
	 * @param frozenScale the scale stored on the replacement FILTER root
	 * @return the configuration of the stopped engine
	 */
	@Nonnull
	private EvitaConfiguration writeRangeImage(
		@Nonnull TestPaths paths,
		@Nonnull Class<? extends Serializable> type,
		boolean unique,
		@Nonnull List<? extends Serializable> values,
		@Nonnull ValueToRecordBitmap[] buckets,
		boolean paged,
		int frozenScale
	) {
		try (final Evita evita = this.harness.boot(paths)) {
			evita.defineCatalog(RANGE_CATALOG);
			try (final EvitaSessionContract session = evita.createReadWriteSession(RANGE_CATALOG)) {
				session.defineEntitySchema("product").withAttribute("range", type,
					attribute -> {
						if (unique) {
							attribute.unique();
						} else {
							attribute.filterable();
						}
						if (type == BigDecimalNumberRange.class) {
							attribute.indexDecimalPlaces(DECIMAL_PLACES);
						}
					})
					.updateVia(session);
				for (int owner = 1; owner <= values.size(); owner++) {
					session.createNewEntity("product", owner)
						.setAttribute("range", values.get(owner - 1)).upsertVia(session);
				}
				session.goLiveAndClose();
			}
		}
		return replaceFilterRoots(paths, new FilterImage("range", buckets, paged, frozenScale));
	}

	/** Seeds physical reference partitions and publishes legacy buckets in their type-level FILTER. */
	@Nonnull
	private EvitaConfiguration writeTypeLevelRangeImage(
		@Nonnull TestPaths paths, @Nonnull List<List<String>> liveValues, @Nonnull RangePosting... postings
	) {
		try (final Evita evita = this.harness.boot(paths)) {
			evita.defineCatalog(RANGE_CATALOG);
			try (final EvitaSessionContract session = evita.createReadWriteSession(RANGE_CATALOG)) {
				session.defineEntitySchema("brand").updateVia(session);
				session.defineEntitySchema("product")
					.withReferenceToEntity("brand", "brand", Cardinality.ZERO_OR_MORE, reference -> reference
						.indexedForFilteringAndPartitioning()
						.indexedWithComponentsInScope(Scope.LIVE, ReferenceIndexedComponents.REFERENCED_ENTITY)
						.withAttribute("range", BigDecimalNumberRange.class,
							attribute -> attribute.unique().indexDecimalPlaces(3)))
					.updateVia(session);
				int owner = 0;
				for (int i = 0; i < liveValues.size(); i++) {
					final int target = i + 1;
					session.createNewEntity("brand", target).upsertVia(session);
					for (final String value : liveValues.get(i)) {
						session.createNewEntity("product", ++owner)
							.setReference("brand", target, reference -> reference.setAttribute("range", decimal(value)))
							.upsertVia(session);
					}
				}
				if (liveValues.size() > 1) {
					session.createNewEntity("product", owner + 1).upsertVia(session);
				}
				session.goLiveAndClose();
			}
		}
		return rewriteProductCollection(paths, (collectionService, version) -> {
			final OffsetIndexStoragePartPersistenceService parts = collectionService.getStoragePartPersistenceService();
			final List<EntityIndexStoragePart> manifests = collectionService.getEntityCollectionHeader()
				.usedEntityIndexPrimaryKeys().stream()
				.map(index -> parts.getStoragePart(version, index, EntityIndexStoragePart.class)).toList();
			final EntityIndexStoragePart manifest = manifests.stream()
				.filter(index -> index.getEntityIndexKey().type() == EntityIndexType.REFERENCED_ENTITY_TYPE)
				.findFirst().orElseThrow();
			final Map<Integer, Integer> partitions = new HashMap<>();
			for (final EntityIndexStoragePart part : manifests) {
				if (part.getEntityIndexKey().type() == EntityIndexType.REFERENCED_ENTITY &&
					part.getEntityIndexKey().discriminator() instanceof RepresentativeReferenceKey partition) {
					partitions.put(partition.referenceKey().primaryKey(), part.getPrimaryKey());
				}
			}
			final AttributeIndexKey key = new AttributeIndexKey("brand", "range", null);
			for (final AttributeIndexType role : List.of(AttributeIndexType.UNIQUE, AttributeIndexType.FILTER)) {
				assertTrue(manifest.getAttributeIndexes().contains(
					new AttributeIndexStorageKey(manifest.getEntityIndexKey(), role, key)
				), "The type-level manifest must list a " + role + " index of `range`");
			}
			final int index = manifest.getPrimaryKey();
			final FilterIndexStoragePart old = Objects.requireNonNull(parts.getStoragePart(version,
				AttributeIndexStoragePart.computeUniquePartId(index, AttributeIndexType.FILTER, key,
					parts.getReadOnlyKeyCompressor()), FilterIndexStoragePart.class));
			final ValueToRecordBitmap[] buckets = Arrays.stream(postings).filter(Objects::nonNull)
				.map(posting -> bucket(decimal(posting.value()), partitions.get(posting.target())))
				.toArray(ValueToRecordBitmap[]::new);
			parts.putStoragePart(version, new FilterIndexStoragePart(index, key, BigDecimalNumberRange.class,
				buckets, old.getRangeIndex(), DECIMAL_PLACES, false, -1, new int[0],
				false, -1, new int[0], old.getStoragePartPK()));
		});
	}

	/** One legacy type-level bucket spelling and its reference target. */
	private record RangePosting(@Nonnull String value, int target) {
	}

	/** Replaces and publishes the selected FILTER roots of the global index in a stopped catalog. */
	@Nonnull
	private EvitaConfiguration replaceFilterRoots(@Nonnull TestPaths paths, @Nonnull FilterImage... replacements) {
		return rewriteProductCollection(paths, (collectionService, version) -> {
			final int index = Objects.requireNonNull(
				collectionService.getEntityCollectionHeader().globalEntityIndexPrimaryKey());
			for (final FilterImage replacement : replacements) {
				replaceFilterRoot(collectionService.getStoragePartPersistenceService(), version, index, replacement);
			}
		});
	}

	/**
	 * Gives every FILTER root of `attribute` - in the global index and in every reduced one - the frozen scale of zero
	 * places a 2026.1 root reads with, keeping its buckets, and publishes the result in a stopped catalog.
	 *
	 * @param paths     the isolated test paths
	 * @param attribute the attribute whose roots inherit the scale
	 * @return the number of roots rewritten
	 */
	private int inheritZeroScaleInEveryFilterRoot(@Nonnull TestPaths paths, @Nonnull String attribute) {
		final AtomicInteger rewritten = new AtomicInteger();
		rewriteProductCollection(paths, (collectionService, version) -> {
			final OffsetIndexStoragePartPersistenceService parts = collectionService.getStoragePartPersistenceService();
			final EntityCollectionFileHeader header = collectionService.getEntityCollectionHeader();
			final List<Integer> indexes = new ArrayList<>(header.usedEntityIndexPrimaryKeys());
			indexes.add(Objects.requireNonNull(header.globalEntityIndexPrimaryKey()));
			for (final int index : indexes) {
				final EntityIndexStoragePart manifest =
					parts.getStoragePart(version, index, EntityIndexStoragePart.class);
				if (manifest == null) {
					continue;
				}
				for (final AttributeIndexStorageKey storageKey : manifest.getAttributeIndexes()) {
					if (storageKey.indexType() != AttributeIndexType.FILTER ||
						!storageKey.attribute().attributeName().equals(attribute)) {
						continue;
					}
					final FilterIndexStoragePart old = Objects.requireNonNull(parts.getStoragePart(version,
						AttributeIndexStoragePart.computeUniquePartId(index, AttributeIndexType.FILTER,
							storageKey.attribute(), parts.getReadOnlyKeyCompressor()), FilterIndexStoragePart.class));
					assertFalse(old.isPaged() || old.isRangePaged(), "The written root must be inline");
					parts.putStoragePart(version, new FilterIndexStoragePart(index, storageKey.attribute(),
						old.getAttributeType(), old.getHistogramPoints(), old.getRangeIndex(), 0, false, -1, new int[0],
						false, -1, new int[0], old.getStoragePartPK()));
					rewritten.incrementAndGet();
				}
			}
		});
		return rewritten.get();
	}

	/**
	 * Applies `rewrite` to the `product` collection of a stopped catalog, then flushes the collection and publishes
	 * it under a new catalog header and bootstrap record of the same storage protocol.
	 *
	 * @param paths   the isolated test paths
	 * @param rewrite puts the replacement parts, given the collection service and the catalog version
	 * @return the configuration of the stopped engine
	 */
	@Nonnull
	private EvitaConfiguration rewriteProductCollection(
		@Nonnull TestPaths paths, @Nonnull ObjLongConsumer<DefaultEntityCollectionPersistenceService> rewrite
	) {
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		final int fileIndex = OfflineCatalogImages.lastBootstrap(configuration, RANGE_CATALOG).catalogFileIndex();
		OfflineCatalogImages.withOfflineCatalog(configuration, RANGE_CATALOG, service -> {
			final long version = service.getLastCatalogVersion();
			final CatalogOffsetIndexStoragePartPersistenceService catalogParts =
				service.getStoragePartPersistenceService(version);
			final CatalogHeader<LogFileRecordReference, CollectionFileReference> header =
				catalogParts.getCatalogHeader(version);
			final CollectionFileReference reference =
				Objects.requireNonNull(header.collectionFileIndex().get("product"));
			final DefaultEntityCollectionPersistenceService collectionService =
				service.getOrCreateEntityCollectionPersistenceService(
					version, "product", reference.entityTypePrimaryKey()
				);
			rewrite.accept(collectionService, version);
			final OffsetIndexDescriptor descriptor = collectionService.flush(
				version, new NoChangeHeaderInfoSupplier(collectionService.getEntityCollectionHeader()));
			catalogParts.putStoragePart(version, collectionService.getEntityCollectionHeader());
			final Map<String, CollectionFileReference> references = new HashMap<>(header.collectionFileIndex());
			references.put("product", new CollectionFileReference("product", reference.entityTypePrimaryKey(),
				reference.fileIndex(), descriptor.fileLocation()));
			catalogParts.writeCatalogHeader(header.storageProtocolVersion(), version, service.getCatalogStoragePath(),
				header.walFileReference(), references, header.catalogId(), header.catalogName(),
				header.catalogState(), header.lastEntityCollectionPrimaryKey());
			return service.recordBootstrap(version, fileIndex, null);
		});
		return configuration;
	}

	/** Replaces a single FILTER root with release-order buckets, inline or one per leaf page. */
	private static void replaceFilterRoot(
		@Nonnull OffsetIndexStoragePartPersistenceService parts, long version, int index, @Nonnull FilterImage image
	) {
		final AttributeIndexKey key = new AttributeIndexKey(null, image.attribute(), null);
		final FilterIndexStoragePart old = Objects.requireNonNull(parts.getStoragePart(version,
			AttributeIndexStoragePart.computeUniquePartId(index, AttributeIndexType.FILTER, key,
				parts.getReadOnlyKeyCompressor()), FilterIndexStoragePart.class));
		final Class<?> type = old.getAttributeType();
		assertEquals(type == BigDecimalNumberRange.class ? DECIMAL_PLACES : 0, old.getIndexedDecimalPlaces());
		final ValueToRecordBitmap[] buckets = image.buckets();
		final boolean paged = image.paged();
		if (paged) {
			for (int i = 0; i < buckets.length; i++) {
				parts.putStoragePart(version, new FilterIndexLeafPagePart(index,
					new AttributeKeyWithIndexType(key, AttributeIndexType.FILTER), i,
					new ValueToRecord[]{buckets[i]}, null));
			}
		}
		parts.putStoragePart(version, new FilterIndexStoragePart(index, key, type,
			paged ? new ValueToRecordBitmap[0] : buckets, old.getRangeIndex(), image.frozenScale(), paged,
			paged ? buckets.length - 1 : -1, paged ? IntStream.range(0, buckets.length).toArray() : new int[0],
			false, -1, new int[0], old.getStoragePartPK()));
	}

	/**
	 * Describes one FILTER root replacement in a storage image.
	 *
	 * @param attribute the attribute whose root is being replaced
	 * @param buckets the buckets in release order
	 * @param paged whether the buckets are stored on separate pages
	 * @param frozenScale the indexed scale on the replacement root
	 */
	private record FilterImage(
		@Nonnull String attribute, @Nonnull ValueToRecordBitmap[] buckets, boolean paged, int frozenScale
	) {
	}

	/** Creates a point range retaining the decimal places of its spelling. */
	@Nonnull
	private static BigDecimalNumberRange decimal(@Nonnull String value) {
		final BigDecimal point = new BigDecimal(value);
		return BigDecimalNumberRange.between(point, point);
	}

	/** Associates a legacy bucket value with its owner record. */
	@Nonnull
	private static ValueToRecordBitmap bucket(@Nonnull Serializable value, int owner) {
		return new ValueToRecordBitmap(value, new BaseBitmap(owner));
	}

	/**
	 * Three owners' decimal ranges in the order a release kept them: compared at each value's own scale, so every
	 * layout ascends as stored. At the frozen scale of two decimal places the first range meets its twin or stays
	 * apart from both others.
	 */
	enum DecimalLayout {
		/** Stored bounds 1, 20 and 100 ascend; at the frozen scale the first and the last meet across the middle. */
		INVERTED(new String[]{"0.1", "0.20", "0.100"}, 2),
		/** Stored bounds 1, 10 and 20 ascend; at the frozen scale the first two meet side by side. */
		ADJACENT(new String[]{"0.1", "0.10", "0.20"}, 1),
		/** Stored bounds 1, 20 and 300 ascend and stay apart at the frozen scale. */
		DISTINCT(new String[]{"0.1", "0.20", "0.300"}, 2);

		/** The point of every range, spelled at the scale the release kept it at. */
		@Nonnull private final String[] points;
		/** The position of the range that owner 3 holds - the twin of the first one where they meet. */
		private final int twin;

		/**
		 * Creates the layout.
		 *
		 * @param points the point of every range, spelled at its own scale
		 * @param twin   the position of the range owner 3 holds
		 */
		DecimalLayout(@Nonnull String[] points, int twin) {
			this.points = points;
			this.twin = twin;
		}

		/**
		 * Returns the range of owner 1, stored first.
		 *
		 * @return the range
		 */
		@Nonnull
		BigDecimalNumberRange first() {
			return range(0);
		}

		/**
		 * Returns the range of owner 3.
		 *
		 * @return the range
		 */
		@Nonnull
		BigDecimalNumberRange twin() {
			return range(this.twin);
		}

		/**
		 * Builds the stored buckets, owner 1 holding the first range, owner 3 the twin and owner 2 the other one.
		 *
		 * @param sameOwner whether owner 1 holds the twin as well, in place of owner 3
		 * @return the buckets in stored order
		 */
		@Nonnull
		ValueToRecordBitmap[] buckets(boolean sameOwner) {
			final ValueToRecordBitmap[] buckets = new ValueToRecordBitmap[this.points.length];
			for (int i = 0; i < this.points.length; i++) {
				final int owner = i == 0 ? 1 : i == this.twin ? (sameOwner ? 1 : 3) : 2;
				buckets[i] = bucket(range(i), owner);
			}
			return buckets;
		}

		/**
		 * Builds a point range at the scale of its spelling, as a release kept it.
		 *
		 * @param position the position of the range
		 * @return the range
		 */
		@Nonnull
		private BigDecimalNumberRange range(int position) {
			return decimal(this.points[position]);
		}
	}
}
