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

package io.evitadb.core.cdc;

import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.exception.TemporalDataNotAvailableException;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCapture;
import io.evitadb.core.Evita;
import io.evitadb.spi.store.engine.EnginePersistenceService;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.LongStream;

import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getWalFileName;
import static io.evitadb.store.wal.WalRetentionTestSupport.commitProduct;
import static io.evitadb.store.wal.WalRetentionTestSupport.defineProductCatalog;
import static io.evitadb.store.wal.WalRetentionTestSupport.removeProcessedWalFiles;
import static io.evitadb.test.EvitaTestSupport.catalogDirectory;
import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A subscriber catching up from the write-ahead log is served everything it is owed or told why not. The retention
 * may delete the log file while the catch-up reads it. The test makes that happen at a fixed point - when the first
 * capture is handed over - instead of racing two threads.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Change capture catching up from a log file the retention deletes")
@Tag(ENGINE)
@Tag(CDC)
@Tag(WAL)
class ChangeCaptureCatchUpOverDeletedFileTest implements EvitaTestSupport {

	/**
	 * Exercises a catch-up with the current file removed, including when its successor is gone as well.
	 *
	 * @param deleteNext whether retention also removes the successor
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("should deliver readable catalog captures and report a gap if retention also removes the next file")
	void shouldNotSkipTransactionsWhenRetentionDeletesFileBeingRead(boolean deleteNext) throws IOException {
		final TestPaths paths = createTestPaths(ChangeCaptureCatchUpOverDeletedFileTest.class.getSimpleName());
		Files.createDirectories(paths.storage());
		try (
			final Evita evita = new Evita(
				newTestEvitaConfigurationBuilder(paths)
					.transaction(TransactionOptions.builder().walFileSizeBytes(16_384L).walFileCountKept(2).build())
					.build()
			)
		) {
			evita.waitUntilFullyInitialized();
			defineProductCatalog(evita);
			// three transactions fill a file, so the fourth one sits in the second file
			for (int primaryKey = 1; primaryKey <= 4; primaryKey++) {
				commitProduct(evita, primaryKey, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			final Path folder = catalogDirectory(paths.storage(), TEST_CATALOG);
			final Path firstFile = folder.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path nextFile = folder.resolve(getWalFileName(TEST_CATALOG, 1));
			assertTrue(Files.exists(nextFile));
			final Path removeThrough = deleteNext ? nextFile : firstFile;
			final ChangeCatalogCapturePublisher publisher = evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					return (ChangeCatalogCapturePublisher) session.registerChangeCatalogCapture(
						ChangeCatalogCaptureRequest.builder().content(ChangeCaptureContent.HEADER).build()
					);
				}
			);
			final long publishedVersion = evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion();

			final ArrayDeque<ChangeCatalogCapture> captures = new ArrayDeque<>() {
				@Override
				public boolean offer(@Nonnull ChangeCatalogCapture capture) {
					if (isEmpty()) {
						for (int primaryKey = 5; Files.exists(removeThrough) && primaryKey < 50; primaryKey++) {
							commitProduct(evita, primaryKey, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
							removeProcessedWalFiles(evita);
						}
					}
					return super.offer(capture);
				}
			};
			if (deleteNext) {
				assertThrows(
					TemporalDataNotAvailableException.class,
					() -> publisher.getSharedPublisher().readWal(new WalPointer(2L, 0), captures)
				);
			} else {
				publisher.getSharedPublisher().readWal(new WalPointer(2L, 0), captures);
			}
			assertTrue(Files.notExists(removeThrough));
			final List<Long> versions = captures.stream().map(ChangeCatalogCapture::version).distinct().toList();
			assertEquals(LongStream.rangeClosed(2L, deleteNext ? 4L : publishedVersion).boxed().toList(), versions);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Unlinks the engine WAL at the first offered capture, after the reader acquired its file handle.
	 *
	 * @param deleteNext whether the adjacent file disappears too
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("should deliver readable engine captures and report a gap if the next WAL file is gone")
	void shouldReadEngineCapturesWhenFilesDisappear(boolean deleteNext) throws IOException {
		final TestPaths paths = createTestPaths(ChangeCaptureCatchUpOverDeletedFileTest.class.getSimpleName());
		final Path firstFile = paths.storage().resolve(EnginePersistenceService.getWalFileName(0));
		final Path nextFile = paths.storage().resolve(EnginePersistenceService.getWalFileName(1));
		try (
			final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths)
				.transaction(TransactionOptions.builder().walFileSizeBytes(1_024L).walFileCountKept(100).build())
				.build());
			final ExecutorService executor = Executors.newSingleThreadExecutor()
		) {
			evita.waitUntilFullyInitialized();
			evita.defineCatalog("catalog1");
			final long firstVersion = evita.getEngineState().version();
			long lastVersionInFirst = firstVersion;
			for (int i = 2; i <= 30; i++) {
				evita.defineCatalog("catalog" + i);
				if (Files.notExists(nextFile)) {
					lastVersionInFirst = evita.getEngineState().version();
				}
			}
			assertTrue(Files.exists(nextFile));
			if (deleteNext) {
				assertTrue(Files.exists(paths.storage().resolve(EnginePersistenceService.getWalFileName(2))));
			}
			try (final ChangeSystemCaptureSharedPublisher publisher =
				     new ChangeSystemCaptureSharedPublisher(evita, executor, 8, 64, capture -> {})) {
				final ArrayDeque<ChangeSystemCapture> captures = new ArrayDeque<>() {
					@Override
					public boolean offer(@Nonnull ChangeSystemCapture capture) {
						if (isEmpty()) {
							assertDoesNotThrow(() -> Files.delete(firstFile));
							if (deleteNext) {
								assertDoesNotThrow(() -> Files.delete(nextFile));
							}
						}
						return super.offer(capture);
					}
				};
				final WalPointer start = new WalPointer(firstVersion, 0);
				if (deleteNext) {
					final TemporalDataNotAvailableException failure = assertThrows(
						TemporalDataNotAvailableException.class, () -> publisher.readWal(start, captures)
					);
					assertEquals(evita.getFirstReplayableVersion(), failure.getCatalogVersion());
				} else {
					publisher.readWal(start, captures);
				}
				final long lastExpectedVersion = deleteNext ? lastVersionInFirst : evita.getEngineState().version();
				assertEquals(
					LongStream.rangeClosed(firstVersion, lastExpectedVersion).boxed().toList(),
					captures.stream().map(ChangeSystemCapture::version).distinct().toList()
				);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

}
