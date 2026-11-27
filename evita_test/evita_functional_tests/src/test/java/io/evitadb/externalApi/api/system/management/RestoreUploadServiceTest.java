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

package io.evitadb.externalApi.api.system.management;

import io.evitadb.api.CatalogState;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.exception.ReadOnlyException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.ServerTask;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.export.file.configuration.FileSystemExportOptions;
import io.evitadb.externalApi.api.system.management.RestoreUploadService.RestoreUploadChunk;
import io.evitadb.externalApi.api.system.management.RestoreUploadService.RestoreUploadResult;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.TASK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the chunked restore upload shared by all external APIs against a real engine.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@DisplayName("Chunked restore upload")
@Tag(EXTERNAL_API)
@Tag(MANAGEMENT)
@Tag(TASK)
class RestoreUploadServiceTest implements EvitaTestSupport {
	private static final String RESTORED_CATALOG = "restoredCatalog";
	private static final int CHUNK_SIZE = 128;

	private TestPaths paths;
	private Evita evita;
	private RestoreUploadService service;
	private byte[] archive;

	@BeforeEach
	void setUp() throws IOException {
		this.paths = createTestPaths("RestoreUploadService");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.service = new RestoreUploadService(this.evita);
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema("product");
				for (int i = 1; i <= 10; i++) {
					session.upsertEntity(session.createNewEntity("product", i));
				}
			}
		);
		final FileForFetch backup = this.evita.management().backupCatalog(TEST_CATALOG, null, null, false).join();
		this.archive = Files.readAllBytes(
			backup.path(((FileSystemExportOptions) this.evita.getConfiguration().export()).getDirectory())
		);
		assertTrue(
			this.archive.length > 4 * CHUNK_SIZE, "The archive must span several chunks: " + this.archive.length
		);
	}

	@AfterEach
	void tearDown() {
		if (this.evita != null && this.evita.isActive()) {
			this.evita.close();
		}
		cleanupTestPaths(this.paths);
	}

	/**
	 * Returns a chunk of the archive.
	 *
	 * @param from inclusive start
	 * @param to   exclusive end
	 * @return the chunk
	 */
	@Nonnull
	private RestoreUploadChunk chunk(int from, int to) {
		return RestoreUploadChunk.of(Arrays.copyOfRange(this.archive, from, to));
	}

	/**
	 * Uploads the whole archive with offsets and returns the result of the last chunk.
	 *
	 * @return result of the last chunk
	 */
	@Nonnull
	private RestoreUploadResult uploadAll() {
		RestoreUploadResult result = null;
		UUID fileId = null;
		for (int from = 0; from < this.archive.length; from += CHUNK_SIZE) {
			final int to = Math.min(from + CHUNK_SIZE, this.archive.length);
			result = this.service.acceptChunk(
				RESTORED_CATALOG, this.archive.length, fileId, (long) from, chunk(from, to)
			);
			fileId = result.fileId();
		}
		return result;
	}

	/**
	 * Waits until the restore task reported by the upload finishes and returns its status.
	 *
	 * @param upload result of the chunk that submitted the restore
	 * @return final status
	 */
	@Nonnull
	private TaskStatus<?, ?> awaitTask(@Nonnull RestoreUploadResult upload) throws Exception {
		final UUID taskId = upload.task().taskId();
		final ServerTask<?, ?> task = this.evita.management()
			.getWaitingTask(it -> it.getStatus().taskId().equals(taskId))
			.orElseThrow();
		task.getFutureResult().handle((result, ex) -> null).get(30, TimeUnit.SECONDS);
		return task.getStatus();
	}

	/**
	 * Returns the archives in the work directory.
	 *
	 * @return names of the archives left
	 */
	@Nonnull
	private List<String> archivesInWorkDirectory() throws IOException {
		try (Stream<Path> files = Files.list(this.paths.work())) {
			return files.map(it -> it.getFileName().toString()).filter(it -> it.endsWith(".zip")).toList();
		}
	}

	@Nested
	@DisplayName("Complete upload")
	class CompleteUpload {

		@Test
		@DisplayName("should restore the catalog once the last chunk arrives")
		void shouldRestoreTheCatalogOnceTheLastChunkArrives() throws Exception {
			final RestoreUploadResult result = uploadAll();

			assertEquals(RestoreUploadServiceTest.this.archive.length, result.read());
			assertEquals(TaskSimplifiedState.FINISHED, awaitTask(result).simplifiedState());
			assertEquals(
				Optional.of(CatalogState.INACTIVE),
				RestoreUploadServiceTest.this.evita.getCatalogState(RESTORED_CATALOG)
			);
			assertTrue(archivesInWorkDirectory().isEmpty());
		}

		@Test
		@DisplayName("should append chunks without an offset as the protocol did before offsets existed")
		void shouldAppendChunksWithoutAnOffset() throws Exception {
			final byte[] archive = RestoreUploadServiceTest.this.archive;
			RestoreUploadResult result = null;
			UUID fileId = null;
			for (int from = 0; from < archive.length; from += CHUNK_SIZE) {
				result = RestoreUploadServiceTest.this.service.acceptChunk(
					RESTORED_CATALOG, archive.length, fileId, null,
					chunk(from, Math.min(from + CHUNK_SIZE, archive.length))
				);
				fileId = result.fileId();
			}

			assertEquals(TaskSimplifiedState.FINISHED, awaitTask(result).simplifiedState());
		}

		@Test
		@DisplayName("should not restore twice when the last chunk is repeated before and after the restore")
		void shouldNotRestoreTwiceWhenTheLastChunkIsRepeated() throws Exception {
			final byte[] archive = RestoreUploadServiceTest.this.archive;
			final int lastFrom = (archive.length - 1) / CHUNK_SIZE * CHUNK_SIZE;
			final RestoreUploadResult result = uploadAll();

			// repeated right away - the task is queued or running
			final RestoreUploadResult repeated = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, archive.length, result.fileId(), (long) lastFrom, chunk(lastFrom, archive.length)
			);
			assertEquals(result.task().taskId(), repeated.task().taskId());
			assertEquals(archive.length, repeated.read());

			assertEquals(TaskSimplifiedState.FINISHED, awaitTask(result).simplifiedState());

			// repeated after the restore finished - the task is still kept by the scheduler
			final RestoreUploadResult repeatedAfter = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, archive.length, result.fileId(), (long) lastFrom, chunk(lastFrom, archive.length)
			);
			assertEquals(TaskSimplifiedState.FINISHED, repeatedAfter.task().simplifiedState());
			assertEquals(
				1,
				RestoreUploadServiceTest.this.evita.management()
					.listTaskStatuses(1, 100, new String[]{"RestoreTask"})
					.getTotalRecordCount()
			);
		}

		@Test
		@DisplayName("should restore only once when the last chunk is repeated concurrently")
		void shouldRestoreOnlyOnceWhenTheLastChunkIsRepeatedConcurrently() throws Exception {
			final byte[] archive = RestoreUploadServiceTest.this.archive;
			final int lastFrom = (archive.length - 1) / CHUNK_SIZE * CHUNK_SIZE;
			RestoreUploadResult result = null;
			UUID fileId = null;
			for (int from = 0; from < lastFrom; from += CHUNK_SIZE) {
				result = RestoreUploadServiceTest.this.service.acceptChunk(
					RESTORED_CATALOG, archive.length, fileId, (long) from, chunk(from, from + CHUNK_SIZE)
				);
				fileId = result.fileId();
			}
			final UUID theFileId = fileId;
			final List<CompletableFuture<Void>> attempts = new ArrayList<>(2);
			for (int i = 0; i < 2; i++) {
				attempts.add(
					CompletableFuture.runAsync(
						() -> RestoreUploadServiceTest.this.service.acceptChunk(
							RESTORED_CATALOG, archive.length, theFileId, (long) lastFrom,
							chunk(lastFrom, archive.length)
						)
					)
				);
			}
			// one of the attempts may lose the race and fail - the restore must run exactly once either way
			for (CompletableFuture<Void> attempt : attempts) {
				attempt.handle((ignored, ex) -> null).get(30, TimeUnit.SECONDS);
			}

			assertEquals(TaskSimplifiedState.FINISHED, awaitTask(result).simplifiedState());
			assertEquals(
				Optional.of(CatalogState.INACTIVE),
				RestoreUploadServiceTest.this.evita.getCatalogState(RESTORED_CATALOG)
			);
		}

		@Test
		@DisplayName("should fail the restore and create no catalog when the archive is damaged")
		void shouldFailTheRestoreWhenTheArchiveIsDamaged() throws Exception {
			final byte[] damaged = RestoreUploadServiceTest.this.archive.clone();
			for (int i = damaged.length / 3; i < damaged.length / 3 + 64; i++) {
				damaged[i] = (byte) ~damaged[i];
			}
			RestoreUploadServiceTest.this.archive = damaged;

			final RestoreUploadResult result = uploadAll();

			assertEquals(TaskSimplifiedState.FAILED, awaitTask(result).simplifiedState());
			assertFalse(RestoreUploadServiceTest.this.evita.getCatalogNames().contains(RESTORED_CATALOG));
		}
	}

	@Nested
	@DisplayName("Offsets")
	class Offsets {

		@Test
		@DisplayName("should acknowledge an already accepted chunk without writing it again")
		void shouldAcknowledgeAnAlreadyAcceptedChunk() throws Exception {
			final RestoreUploadResult first = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 0L, chunk(0, CHUNK_SIZE)
			);
			final RestoreUploadResult repeated = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, first.fileId(), 0L,
				chunk(0, CHUNK_SIZE)
			);

			assertEquals(CHUNK_SIZE, repeated.read());
			assertEquals(
				CHUNK_SIZE,
				Files.size(RestoreUploadServiceTest.this.paths.work().resolve(first.fileId() + ".zip"))
			);
		}

		@Test
		@DisplayName("should refuse a chunk with an offset beyond the received bytes")
		void shouldRefuseAChunkWithAnOffsetBeyondTheReceivedBytes() {
			final RestoreUploadResult first = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 0L, chunk(0, CHUNK_SIZE)
			);

			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> RestoreUploadServiceTest.this.service.acceptChunk(
					RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, first.fileId(),
					(long) CHUNK_SIZE * 2, chunk(CHUNK_SIZE * 2, CHUNK_SIZE * 3)
				)
			);
			assertTrue(exception.getMessage().contains(String.valueOf(CHUNK_SIZE)), exception.getMessage());
		}

		@Test
		@DisplayName("should refuse a chunk overlapping the end of the received bytes")
		void shouldRefuseAChunkOverlappingTheEndOfTheReceivedBytes() {
			final RestoreUploadResult first = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 0L, chunk(0, CHUNK_SIZE)
			);

			assertThrows(
				EvitaInvalidUsageException.class,
				() -> RestoreUploadServiceTest.this.service.acceptChunk(
					RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, first.fileId(),
					(long) CHUNK_SIZE / 2, chunk(CHUNK_SIZE / 2, CHUNK_SIZE * 2)
				)
			);
		}

		@Test
		@DisplayName("should refuse a first chunk that does not start at zero")
		void shouldRefuseAFirstChunkThatDoesNotStartAtZero() throws IOException {
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> RestoreUploadServiceTest.this.service.acceptChunk(
					RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 10L, chunk(10, 20)
				)
			);
			assertTrue(archivesInWorkDirectory().isEmpty());
		}
	}

	@Nested
	@DisplayName("Refused uploads")
	class RefusedUploads {

		@Test
		@DisplayName("should discard the upload when it grows beyond the declared size")
		void shouldDiscardTheUploadWhenItGrowsBeyondTheDeclaredSize() throws Exception {
			final RestoreUploadResult first = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, CHUNK_SIZE + 10, null, 0L, chunk(0, CHUNK_SIZE)
			);

			assertThrows(
				EvitaInvalidUsageException.class,
				() -> RestoreUploadServiceTest.this.service.acceptChunk(
					RESTORED_CATALOG, CHUNK_SIZE + 10, first.fileId(), (long) CHUNK_SIZE,
					chunk(CHUNK_SIZE, CHUNK_SIZE * 2)
				)
			);
			assertEquals(TaskSimplifiedState.FAILED, awaitTask(first).simplifiedState());
			assertTrue(archivesInWorkDirectory().isEmpty());
		}

		@Test
		@DisplayName("should refuse the name of an existing catalog on the first chunk")
		void shouldRefuseTheNameOfAnExistingCatalogOnTheFirstChunk() throws IOException {
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> RestoreUploadServiceTest.this.service.acceptChunk(
					TEST_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 0L, chunk(0, CHUNK_SIZE)
				)
			);
			assertTrue(archivesInWorkDirectory().isEmpty());
			assertEquals(
				0,
				RestoreUploadServiceTest.this.evita.management()
					.listTaskStatuses(1, 100, new String[]{"RestoreTask"})
					.getTotalRecordCount()
			);
		}

		@Test
		@DisplayName("should report an unknown upload as not found")
		void shouldReportAnUnknownUploadAsNotFound() {
			assertThrows(
				FileForFetchNotFoundException.class,
				() -> RestoreUploadServiceTest.this.service.acceptChunk(
					RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, UUIDUtil.randomUUID(),
					(long) CHUNK_SIZE, chunk(CHUNK_SIZE, CHUNK_SIZE * 2)
				)
			);
		}

		@Test
		@DisplayName("should refuse a chunk naming a different catalog than the upload")
		void shouldRefuseAChunkNamingADifferentCatalog() {
			final RestoreUploadResult first = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 0L, chunk(0, CHUNK_SIZE)
			);

			assertThrows(
				EvitaInvalidUsageException.class,
				() -> RestoreUploadServiceTest.this.service.acceptChunk(
					"otherCatalog", RestoreUploadServiceTest.this.archive.length, first.fileId(),
					(long) CHUNK_SIZE, chunk(CHUNK_SIZE, CHUNK_SIZE * 2)
				)
			);
		}

		@Test
		@DisplayName("should roll back a chunk whose write fails")
		void shouldRollBackAChunkWhoseWriteFails() throws IOException {
			final RestoreUploadResult first = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 0L, chunk(0, CHUNK_SIZE)
			);
			final RestoreUploadChunk failing = new RestoreUploadChunk() {
				@Override
				public long length() {
					return CHUNK_SIZE;
				}

				@Override
				public void writeTo(@Nonnull OutputStream outputStream) throws IOException {
					outputStream.write(new byte[CHUNK_SIZE / 2]);
					throw new IOException("Simulated broken request body.");
				}
			};

			assertThrows(
				RuntimeException.class,
				() -> RestoreUploadServiceTest.this.service.acceptChunk(
					RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, first.fileId(),
					(long) CHUNK_SIZE, failing
				)
			);
			assertEquals(
				CHUNK_SIZE,
				Files.size(RestoreUploadServiceTest.this.paths.work().resolve(first.fileId() + ".zip"))
			);
			// the chunk can be repeated at the same offset
			final RestoreUploadResult repeated = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, first.fileId(),
				(long) CHUNK_SIZE, chunk(CHUNK_SIZE, CHUNK_SIZE * 2)
			);
			assertEquals(CHUNK_SIZE * 2L, repeated.read());
		}

		@Test
		@DisplayName("should refuse an upload to a read-only engine")
		void shouldRefuseAnUploadToAReadOnlyEngine() {
			RestoreUploadServiceTest.this.evita.close();
			RestoreUploadServiceTest.this.evita = new Evita(
				newTestEvitaConfigurationBuilder(RestoreUploadServiceTest.this.paths)
					.server(ServerOptions.builder().readOnly(true).build())
					.build()
			);
			final RestoreUploadService readOnlyService = new RestoreUploadService(RestoreUploadServiceTest.this.evita);

			assertThrows(
				ReadOnlyException.class,
				() -> readOnlyService.acceptChunk(
					RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 0L, chunk(0, CHUNK_SIZE)
				)
			);
		}

		@Test
		@DisplayName("should hand out a different upload for a repeated first chunk")
		void shouldHandOutADifferentUploadForARepeatedFirstChunk() {
			final RestoreUploadResult first = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 0L, chunk(0, CHUNK_SIZE)
			);
			final RestoreUploadResult second = RestoreUploadServiceTest.this.service.acceptChunk(
				RESTORED_CATALOG, RestoreUploadServiceTest.this.archive.length, null, 0L, chunk(0, CHUNK_SIZE)
			);

			assertNotEquals(first.fileId(), second.fileId());
		}
	}

}
