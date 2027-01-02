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
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import io.evitadb.api.CatalogState;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.requestResponse.schema.mutation.engine.CreateCatalogSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.executor.ImmediateScheduledThreadPoolExecutor;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.exception.ObsoleteStorageProtocolException;
import io.evitadb.spi.store.engine.EnginePersistenceService;
import io.evitadb.spi.store.engine.model.EngineState;
import io.evitadb.store.checksum.Crc32CChecksumFactory;
import io.evitadb.store.compression.CompressionFactory;
import io.evitadb.store.engine.DefaultEnginePersistenceService;
import io.evitadb.store.engine.serializer.EngineStateSerializer;
import io.evitadb.store.engine.serializer.EngineStateSerializer_2025_6;
import io.evitadb.store.engine.serializer.EngineStateSerializer_2026_2;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.offsetIndex.io.ReadOnlyFileHandle;
import io.evitadb.store.offsetIndex.model.StorageRecord;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.store.wal.AbstractMutationLog;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.upgrade.ReleaseFixtureWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.ObjectStreamClass;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.evitadb.spi.store.catalog.persistence.PersistenceService.STORAGE_PROTOCOL_VERSION;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.WAL;
import static io.evitadb.test.upgrade.Release2026_1FixtureRecipes.INHERITED_SORT_TWINS;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises bootstrap publication across full engine starts on copies of released storage directories. */
@Isolated
@Tag(STORAGE)
@Tag(WAL)
@DisplayName("Engine bootstrap on release fixture startup")
class Release2026_2EngineBootstrapTest implements EvitaTestSupport {
	/** Supplies isolated copies and starts the current engine over them. */
	private final ReleaseFixtureHarness harness = new ReleaseFixtureHarness(this);

	/** A refused catalog leaves its own files and the released engine bootstrap and WAL intact. */
	@Test
	@DisplayName("a refused upgrade preserves the released engine bootstrap, WAL and catalog")
	void shouldPreserveReleasedStorageWhenCatalogUpgradeIsRefused() throws IOException {
		final String catalog = "d10";
		final TestPaths paths = this.harness.copy(catalog);
		try {
			final Path bootstrap = paths.storage().resolve(EnginePersistenceService.getBootstrapFileName());
			final byte[] originalBootstrap = Files.readAllBytes(bootstrap);
			assertEquals(
				6, readBootstrap(bootstrap, 7261559824913670482L, new EngineStateSerializer_2026_2())
					.storageProtocolVersion()
			);
			final Map<String, String> engineFiles = ReleaseFixtureHarness.fileDigests(paths.storage());
			assertTrue(engineFiles.containsKey(EnginePersistenceService.getWalFileName(0)));
			final Path catalogDirectory = ReleaseFixtureHarness.catalogDirectory(paths, catalog);
			final Map<String, String> catalogFiles = ReleaseFixtureHarness.fileDigests(catalogDirectory);
			final Logger logger = (Logger) LoggerFactory.getLogger(Evita.class);
			final ListAppender<ILoggingEvent> appender = new ListAppender<>();
			appender.start();
			logger.addAppender(appender);
			try (Evita evita = this.harness.boot(paths)) {
				assertEquals(CatalogState.CORRUPTED, ReleaseFixtureWriter.awaitSettled(evita, catalog));
			} finally {
				logger.detachAppender(appender);
				appender.stop();
			}
			assertArrayEquals(
				originalBootstrap, Files.readAllBytes(bootstrap), "The engine bootstrap changed after upgrade refusal."
			);
			ReleaseFixtureHarness.assertByteIdentical(engineFiles, paths.storage());
			ReleaseFixtureHarness.assertByteIdentical(catalogFiles, catalogDirectory);
			final List<ILoggingEvent> errors = appender.list.stream()
				.filter(event -> event.getLevel() == Level.ERROR)
				.filter(event -> event.getFormattedMessage().startsWith("Catalog " + catalog + " "))
				.toList();
			assertEquals(
				List.of("Catalog d10 could not be loaded by this version and remains unavailable."),
				errors.stream().map(ILoggingEvent::getFormattedMessage).toList()
			);
			assertEquals(
				ObsoleteStorageProtocolException.class.getName(), errors.getFirst().getThrowableProxy().getClassName()
			);
		} finally {
			this.harness.cleanup(paths);
		}
	}

	/** A healthy catalog can reopen before the first engine mutation publishes the upgraded bootstrap. */
	@Test
	@DisplayName("the first engine mutation publishes the current bootstrap after a healthy upgrade")
	void shouldPublishCurrentBootstrapWhenEngineFirstMutates() throws IOException {
		final String catalog = "dU";
		final String newCatalog = "newCatalog";
		final TestPaths paths = this.harness.copy(catalog);
		try {
			final Path bootstrap = paths.storage().resolve(EnginePersistenceService.getBootstrapFileName());
			final byte[] originalBootstrap = Files.readAllBytes(bootstrap);
			assertEquals(
				6, readBootstrap(bootstrap, 7261559824913670482L, new EngineStateSerializer_2026_2())
					.storageProtocolVersion()
			);
			try (Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureHarness.requireAlive(evita, catalog);
			}
			assertArrayEquals(
				originalBootstrap, Files.readAllBytes(bootstrap), "The engine bootstrap changed without a mutation."
			);
			try (Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureHarness.requireAlive(evita, catalog);
				assertEquals(STORAGE_PROTOCOL_VERSION, evita.getEngineState().engineState().storageProtocolVersion());
				assertArrayEquals(originalBootstrap, Files.readAllBytes(bootstrap));
				evita.defineCatalog(newCatalog);
				assertEquals(
					STORAGE_PROTOCOL_VERSION,
					readCurrentBootstrap(bootstrap).storageProtocolVersion()
				);
			}
			try (Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureHarness.requireAlive(evita, catalog);
				assertEquals(CatalogState.WARMING_UP, ReleaseFixtureWriter.awaitSettled(evita, newCatalog));
			}
		} finally {
			this.harness.cleanup(paths);
		}
	}

	/** A torn first append must be recovered while the bootstrap still uses the release layout. */
	@Test
	@DisplayName("a torn first engine append is backed up and truncated on restart")
	void shouldRecoverWhenFirstEngineAppendIsTorn() throws IOException {
		final String catalog = "dU";
		final TestPaths paths = this.harness.copy(catalog);
		try {
			final Path bootstrap = paths.storage().resolve(EnginePersistenceService.getBootstrapFileName());
			final byte[] originalBootstrap = Files.readAllBytes(bootstrap);
			final long originalVersion = readBootstrap(
				bootstrap, 7261559824913670482L, new EngineStateSerializer_2026_2()
			).version();
			try (Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureHarness.requireAlive(evita, catalog);
			}
			assertArrayEquals(originalBootstrap, Files.readAllBytes(bootstrap));
			final Path wal = paths.storage().resolve(EnginePersistenceService.getWalFileName(0));
			final byte[] completeWal = Files.readAllBytes(wal);
			final byte[] nextFramePrefix = ByteBuffer.allocate(Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN)
				.putInt(100).array();
			Files.write(wal, nextFramePrefix, StandardOpenOption.APPEND);
			final byte[] tornWal = Files.readAllBytes(wal);

			try (Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureHarness.requireAlive(evita, catalog);
				assertEquals(originalVersion, evita.getEngineState().version());
			}
			assertArrayEquals(originalBootstrap, Files.readAllBytes(bootstrap));
			assertArrayEquals(tornWal, Files.readAllBytes(paths.storage().resolve("_damaged_wal.bck")));
			assertArrayEquals(completeWal, Files.readAllBytes(wal));
		} finally {
			this.harness.cleanup(paths);
		}
	}

	/** Uses the real rotation writer, then cuts the new file back to the checksum header it wrote. */
	@Test
	@DisplayName("a header-only WAL left by the first rotation is accepted on restart")
	void shouldRecoverWhenFirstEngineRotationLeavesAnEmptyWal() throws IOException {
		final String catalog = "dU";
		final TestPaths paths = this.harness.copy(catalog);
		try {
			final Path bootstrap = paths.storage().resolve(EnginePersistenceService.getBootstrapFileName());
			final byte[] originalBootstrap = Files.readAllBytes(bootstrap);
			final EngineState<LogFileRecordReference> original = readBootstrap(
				bootstrap, 7261559824913670482L, new EngineStateSerializer_2026_2()
			);
			assertNotNull(original.walReference());
			assertEquals(0, original.walReference().fileIndex());
			try (Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureHarness.requireAlive(evita, catalog);
			}
			assertArrayEquals(originalBootstrap, Files.readAllBytes(bootstrap));

			final Path firstWal = paths.storage().resolve(EnginePersistenceService.getWalFileName(0));
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			final TransactionOptions transactionOptions = TransactionOptions.builder(configuration.transaction())
				.walFileSizeBytes(Files.size(firstWal))
				.build();
			try (
				final ImmediateScheduledThreadPoolExecutor executor = new ImmediateScheduledThreadPoolExecutor();
				final DefaultEnginePersistenceService service = new DefaultEnginePersistenceService(
					configuration.storage(), transactionOptions, new Scheduler(executor)
				)
			) {
				assertEquals(1, service.appendWal(
					original.version() + 1, UUID.randomUUID(), new CreateCatalogSchemaMutation("unpublished")
				).walReference().fileIndex());
			}
			final Path secondWal = paths.storage().resolve(EnginePersistenceService.getWalFileName(1));
			try (final RandomAccessFile file = new RandomAccessFile(secondWal.toFile(), "rw")) {
				file.setLength(AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
			}
			final byte[] finalizedWal = Files.readAllBytes(firstWal);
			final byte[] checksumHeader = Files.readAllBytes(secondWal);
			assertArrayEquals(originalBootstrap, Files.readAllBytes(bootstrap));

			try (Evita evita = this.harness.boot(paths)) {
				ReleaseFixtureHarness.requireAlive(evita, catalog);
				assertEquals(original.version(), evita.getEngineState().version());
			}
			assertArrayEquals(originalBootstrap, Files.readAllBytes(bootstrap));
			assertArrayEquals(finalizedWal, Files.readAllBytes(firstWal));
			assertArrayEquals(checksumHeader, Files.readAllBytes(secondWal));
		} finally {
			this.harness.cleanup(paths);
		}
	}

	/** Starts engine persistence alone so no catalog upgrade or mutation can publish the converted reference. */
	@ParameterizedTest(name = "prepared conversion exists: {0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("a pre-checksum release WAL is converted and published during engine initialization")
	void shouldPublishBootstrapWhenLegacyWalIsConverted(boolean preparedConversion) throws IOException {
		final TestPaths paths = this.harness.copy(INHERITED_SORT_TWINS);
		try {
			final Path bootstrap = paths.storage().resolve(EnginePersistenceService.getBootstrapFileName());
			final EngineState<LogFileRecordReference> original = readBootstrap(
				bootstrap, 3167647107268939398L, new EngineStateSerializer_2025_6()
			);
			assertEquals(4, original.storageProtocolVersion());
			final Path wal = paths.storage().resolve(EnginePersistenceService.getWalFileName(0));
			final long originalWalLength = Files.size(wal);
			final LogFileRecordReference originalReference = original.walReference();
			assertNotNull(originalReference);
			if (preparedConversion) {
				// Leave the original WAL and the converter's output where recovery would find them.
				final byte[] originalWal = Files.readAllBytes(wal);
				Migration_2026_1.upgradeEngineWalFiles(
					paths.storage(), originalReference, Crc32CChecksumFactory.INSTANCE
				);
				Files.move(wal, wal.resolveSibling(wal.getFileName() + Migration_2026_1.UPGRADE_SUFFIX));
				Files.write(wal, originalWal);
			}
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			try (
				final ImmediateScheduledThreadPoolExecutor executor = new ImmediateScheduledThreadPoolExecutor();
				final DefaultEnginePersistenceService service = new DefaultEnginePersistenceService(
					configuration.storage(), configuration.transaction(), new Scheduler(executor)
				)
			) {
				final EngineState<LogFileRecordReference> converted = readCurrentBootstrap(bootstrap);
				assertEquals(STORAGE_PROTOCOL_VERSION, converted.storageProtocolVersion());
				assertEquals(original.version(), converted.version());
				assertEquals(
					service.getEngineState().walReference().fileLocation(), converted.walReference().fileLocation()
				);
				if (!preparedConversion) {
					assertNotEquals(originalReference.fileLocation(), converted.walReference().fileLocation());
				}
				assertTrue(Files.size(wal) > originalWalLength);
			}
		} finally {
			this.harness.cleanup(paths);
		}
	}

	/** Reads the bootstrap using the current engine state layout. */
	@Nonnull
	private static EngineState<LogFileRecordReference> readCurrentBootstrap(@Nonnull Path bootstrap) {
		return readBootstrap(
			bootstrap, ObjectStreamClass.lookup(EngineState.class).getSerialVersionUID(), new EngineStateSerializer()
		);
	}

	/** Checks the stored Kryo UID and decodes the engine state without starting the persistence service. */
	@Nonnull
	@SuppressWarnings("unchecked")
	private static EngineState<LogFileRecordReference> readBootstrap(
		@Nonnull Path bootstrap,
		long expectedUid,
		@Nonnull Serializer<EngineState> serializer
	) {
		final Kryo kryo = KryoFactory.createKryo();
		try (
			final ReadOnlyFileHandle handle = new ReadOnlyFileHandle(
				bootstrap, Crc32CChecksumFactory.INSTANCE, CompressionFactory.NO_COMPRESSION
			)
		) {
			return handle.execute(input -> StorageRecord.read(input, (payload, length) -> {
				assertEquals(expectedUid, payload.readLong());
				return (EngineState<LogFileRecordReference>) serializer.read(kryo, payload, EngineState.class);
			}).payload());
		}
	}
}
