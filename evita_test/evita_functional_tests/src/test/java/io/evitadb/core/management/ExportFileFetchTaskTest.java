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

package io.evitadb.core.management;

import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.spi.export.ExportService;
import io.evitadb.spi.export.model.ExportFileHandle;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.TASK;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives the copy step of a restore from a server file directly, so that every outcome - including a cancellation
 * landing in the middle of the copy - is reached deterministically from a single thread.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@DisplayName("Fetching an export file for a restore")
@Tag(ENGINE)
@Tag(MANAGEMENT)
@Tag(TASK)
class ExportFileFetchTaskTest {
	/**
	 * Content of the export file - larger than one copy block, so the copy runs through several of them.
	 */
	private static final byte[] CONTENT = createContent(200_000);

	private Path workDirectory;
	private FileManagementService fileManagementService;
	private StubExportService exportService;
	private Path targetFile;

	/**
	 * Creates deterministic content of the given size.
	 *
	 * @param size number of bytes
	 * @return the content
	 */
	@Nonnull
	private static byte[] createContent(int size) {
		final byte[] content = new byte[size];
		for (int i = 0; i < size; i++) {
			content[i] = (byte) (i % 251);
		}
		return content;
	}

	@BeforeEach
	void setUp(@TempDir Path workDirectory, @TempDir Path storageDirectory) {
		this.workDirectory = workDirectory;
		this.fileManagementService = new FileManagementService(
			StorageOptions.builder()
				.storageDirectory(storageDirectory)
				.workDirectory(workDirectory)
				.build()
		);
		this.exportService = new StubExportService();
		this.targetFile = workDirectory.resolve(UUIDUtil.randomUUID() + ".zip");
	}

	@AfterEach
	void tearDown() {
		// a cancellation test leaves the interrupt flag of this thread set on purpose - never leak it to the next test
		//noinspection ResultOfMethodCallIgnored
		Thread.interrupted();
		this.fileManagementService.close();
	}

	/**
	 * Creates the task under test for a file of the given declared size.
	 *
	 * @param declaredSize size the export service declares for the file
	 * @return the task
	 */
	@Nonnull
	private ExportFileFetchTask createTask(long declaredSize) {
		return new ExportFileFetchTask(
			"restoredCatalog", UUIDUtil.randomUUID(), declaredSize, this.targetFile,
			this.exportService, this.fileManagementService
		);
	}

	/**
	 * Runs the task inline on this thread, the way a sequence runs its steps.
	 *
	 * @param task the task to run
	 */
	private static void runInline(@Nonnull ExportFileFetchTask task) {
		task.transitionToIssued();
		try {
			task.execute();
		} catch (RuntimeException ignored) {
			// the outcome is asserted from the status and the future
		}
	}

	@Nested
	@DisplayName("Successful copy")
	class SuccessfulCopy {

		@Test
		@DisplayName("should copy the whole file and report full progress")
		void shouldCopyTheWholeFileAndReportFullProgress() throws IOException {
			final ExportFileFetchTask task = createTask(CONTENT.length);

			runInline(task);

			assertEquals(TaskSimplifiedState.FINISHED, task.getStatus().simplifiedState());
			assertEquals(100, task.getStatus().progress());
			assertArrayEquals(CONTENT, Files.readAllBytes(ExportFileFetchTaskTest.this.targetFile));
		}

		@Test
		@DisplayName("should keep the copy until the sequence releases it")
		void shouldKeepTheCopyUntilTheSequenceReleasesIt() {
			final ExportFileFetchTask task = createTask(CONTENT.length);

			runInline(task);
			assertTrue(Files.exists(ExportFileFetchTaskTest.this.targetFile));

			task.release();
			assertFalse(Files.exists(ExportFileFetchTaskTest.this.targetFile));
			// releasing again is harmless
			task.release();
		}

		@Test
		@DisplayName("should name the step so that its type is recognizable in a sequence")
		void shouldNameTheStepSoThatItsTypeIsRecognizable() {
			assertEquals("ExportFileFetchTask", createTask(CONTENT.length).getStatus().taskType());
		}
	}

	@Nested
	@DisplayName("Failed copy")
	class FailedCopy {

		@Test
		@DisplayName("should fail and delete the copy when the size does not match")
		void shouldFailAndDeleteTheCopyWhenTheSizeDoesNotMatch() {
			final ExportFileFetchTask task = createTask(CONTENT.length + 1L);

			runInline(task);

			assertEquals(TaskSimplifiedState.FAILED, task.getStatus().simplifiedState());
			final CompletionException exception = assertThrows(
				CompletionException.class, () -> task.getFutureResult().join()
			);
			assertInstanceOf(UnexpectedIOException.class, exception.getCause());
			assertWorkDirectoryEmpty();
		}

		@Test
		@DisplayName("should fail and delete the copy when the export file disappeared")
		void shouldFailAndDeleteTheCopyWhenTheExportFileDisappeared() {
			ExportFileFetchTaskTest.this.exportService.contentSupplier = () -> {
				throw new FileForFetchNotFoundException(UUIDUtil.randomUUID());
			};
			final ExportFileFetchTask task = createTask(CONTENT.length);

			runInline(task);

			assertEquals(TaskSimplifiedState.FAILED, task.getStatus().simplifiedState());
			assertWorkDirectoryEmpty();
		}

		@Test
		@DisplayName("should fail and delete the partial copy when reading breaks in the middle")
		void shouldFailAndDeleteThePartialCopyWhenReadingBreaks() {
			ExportFileFetchTaskTest.this.exportService.contentSupplier = () -> new FailingInputStream(
				CONTENT, CONTENT.length / 2, () -> {
					throw new IOException("Simulated read failure.");
				}
			);
			final ExportFileFetchTask task = createTask(CONTENT.length);

			runInline(task);

			assertEquals(TaskSimplifiedState.FAILED, task.getStatus().simplifiedState());
			assertWorkDirectoryEmpty();
		}
	}

	@Nested
	@DisplayName("Cancellation")
	class Cancellation {

		@Test
		@DisplayName("should stop the copy and delete the partial file when cancelled in the middle")
		void shouldStopTheCopyAndDeleteThePartialFileWhenCancelled() {
			final AtomicReference<ExportFileFetchTask> taskRef = new AtomicReference<>();
			final AtomicReference<FailingInputStream> streamRef = new AtomicReference<>();
			ExportFileFetchTaskTest.this.exportService.contentSupplier = () -> streamRef.updateAndGet(
				ignored -> new FailingInputStream(
					CONTENT, CONTENT.length / 2, () -> {
						// what the scheduler does to a cancelled task: cancel its future and interrupt its worker
						taskRef.get().cancel();
						Thread.currentThread().interrupt();
					}
				)
			);
			final ExportFileFetchTask task = createTask(CONTENT.length);
			taskRef.set(task);

			runInline(task);

			assertTrue(task.getFutureResult().isCancelled());
			assertTrue(
				streamRef.get().position < CONTENT.length,
				"The copy must stop before it reaches the end of the file."
			);
			assertWorkDirectoryEmpty();
		}

		@Test
		@DisplayName("should delete the copy only after the copy stops when released while still copying")
		void shouldDeferTheDeletionWhenReleasedWhileCopying() {
			final AtomicReference<ExportFileFetchTask> taskRef = new AtomicReference<>();
			final AtomicReference<Boolean> existedAfterRelease = new AtomicReference<>();
			ExportFileFetchTaskTest.this.exportService.contentSupplier = () -> new FailingInputStream(
				CONTENT, CONTENT.length / 2, () -> {
					// the sequence ended (e.g. it was cancelled) while this step is still copying
					taskRef.get().release();
					existedAfterRelease.set(Files.exists(ExportFileFetchTaskTest.this.targetFile));
				}
			);
			final ExportFileFetchTask task = createTask(CONTENT.length);
			taskRef.set(task);

			runInline(task);

			assertTrue(existedAfterRelease.get(), "The file must not disappear under a running copy.");
			assertWorkDirectoryEmpty();
		}
	}

	/**
	 * Asserts that no file is left in the work directory.
	 */
	private void assertWorkDirectoryEmpty() {
		try (Stream<Path> files = Files.list(this.workDirectory)) {
			// the folder lock of the file management service is the only file that legitimately stays
			final String[] remaining = files.map(it -> it.getFileName().toString())
				.filter(it -> !".lock".equals(it))
				.toArray(String[]::new);
			assertEquals(0, remaining.length, "Unexpected files left: " + Arrays.toString(remaining));
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	/**
	 * Action run by {@link FailingInputStream} once its threshold is reached.
	 */
	@FunctionalInterface
	private interface ThresholdAction {

		/**
		 * Runs the action.
		 *
		 * @throws IOException to simulate a broken stream
		 */
		void run() throws IOException;
	}

	/**
	 * Stream over fixed content that runs an action the first time a read crosses the given threshold.
	 */
	private static class FailingInputStream extends InputStream {
		private final ByteArrayInputStream delegate;
		private final int threshold;
		private final ThresholdAction action;
		private int position;
		private boolean triggered;

		FailingInputStream(@Nonnull byte[] content, int threshold, @Nonnull ThresholdAction action) {
			this.delegate = new ByteArrayInputStream(content);
			this.threshold = threshold;
			this.action = action;
		}

		@Override
		public int read() throws IOException {
			final byte[] single = new byte[1];
			return read(single, 0, 1) == -1 ? -1 : single[0] & 0xFF;
		}

		@Override
		public int read(@Nonnull byte[] b, int off, int len) throws IOException {
			if (!this.triggered && this.position >= this.threshold) {
				this.triggered = true;
				this.action.run();
			}
			final int read = this.delegate.read(b, off, Math.min(len, 16_384));
			if (read > 0) {
				this.position += read;
			}
			return read;
		}
	}

	/**
	 * Export service serving a single file whose content the test controls.
	 */
	private static class StubExportService implements ExportService {
		/**
		 * Supplies the content of the file.
		 */
		private Supplier<InputStream> contentSupplier = () -> new ByteArrayInputStream(CONTENT);

		@Nonnull
		@Override
		public PaginatedList<FileForFetch> listFilesToFetch(int page, int pageSize, @Nonnull Set<String> origin) {
			throw new UnsupportedOperationException();
		}

		@Nonnull
		@Override
		public Optional<FileForFetch> getFile(@Nonnull UUID fileId) {
			throw new UnsupportedOperationException();
		}

		@Nonnull
		@Override
		public ExportFileHandle storeFile(
			@Nonnull String fileName,
			@Nullable String description,
			@Nonnull String contentType,
			@Nullable String origin
		) {
			throw new UnsupportedOperationException();
		}

		@Nonnull
		@Override
		public InputStream fetchFile(@Nonnull UUID fileId) throws FileForFetchNotFoundException {
			return this.contentSupplier.get();
		}

		@Override
		public void deleteFile(@Nonnull UUID fileId) throws FileForFetchNotFoundException {
			throw new UnsupportedOperationException();
		}

		@Override
		public long purgeFiles() {
			throw new UnsupportedOperationException();
		}

		@Override
		public void purgeFiles(@Nonnull OffsetDateTime thresholdDate) {
			throw new UnsupportedOperationException();
		}

		@Override
		public void close() {
			// nothing is held open
		}
	}

}
