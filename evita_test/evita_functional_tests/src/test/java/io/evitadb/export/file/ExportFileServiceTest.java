/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2025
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

package io.evitadb.export.file;

import com.google.common.collect.Lists;
import io.evitadb.api.configuration.ExportOptions;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.core.executor.ImmediateScheduledThreadPoolExecutor;
import io.evitadb.core.executor.PlanRecordingExecutor;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.export.LogEventHook;
import io.evitadb.export.file.configuration.FileSystemExportOptions;
import io.evitadb.spi.export.model.ExportFileHandle;
import io.evitadb.spi.export.model.ExportFileSizeLimit;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.FolderLock;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.EXPORT;

/**
 * This test verifies behavior of {@link ExportFileService}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@DisplayName("ExportFileService")
@Tag(CONTRACT)
@Tag(EXPORT)
class ExportFileServiceTest implements EvitaTestSupport {
	private static final String SUBDIR_NAME = "exportFileServiceTest";
	/**
	 * Name of a directory placed into the export folder by someone other than the service.
	 */
	private static final String FOREIGN_DIRECTORY = "foreign";
	/**
	 * Test folder outside the export folder, holding the target of a symbolic link placed into the export folder.
	 */
	private static final String OUTSIDE_SUBDIR_NAME = "exportFileServiceTestOutside";
	/**
	 * Export folder of a service whose every purge pass fails, kept apart so that a lock it fails to release cannot
	 * reach the other tests.
	 */
	private static final String FAILING_PASS_SUBDIR_NAME = "exportFileServiceTestFailingPass";
	private final FileSystemExportOptions exportOptions = FileSystemExportOptions.builder()
		.sizeLimitBytes(1000)
		.historyExpirationSeconds(60)
		.directory(getPathInTargetDirectory(SUBDIR_NAME))
		.build();
	private ExportFileService exportService;
	private Scheduler scheduler;

	/**
	 * Method returns number files in target directory.
	 *
	 * @param path path to the catalog directory
	 * @return number of files
	 * @throws IOException when the directory cannot be read
	 */
	private static int numberOfFiles(@Nonnull Path path) throws IOException {
		try (final Stream<Path> list = Files.list(path)) {
			return list
				.mapToInt(it -> 1)
				.sum();
		}
	}

	@BeforeEach
	void setUp() throws IOException {
		cleanTestSubDirectory(SUBDIR_NAME);
		final ImmediateScheduledThreadPoolExecutor executor = new ImmediateScheduledThreadPoolExecutor();
		executor.setThreadFactory(Thread.ofPlatform().daemon(true).factory());
		this.scheduler = new Scheduler(executor);
		this.exportService = new ExportFileService(this.exportOptions, this.scheduler);
	}

	@AfterEach
	void tearDown() {
		this.exportService.close();
		this.scheduler.shutdownNow();
	}

	/** A restarted service must read line-break metadata and retain a payload of exactly its allowance. */
	@Test
	@DisplayName("Should retain an export with line breaks after reopening and purging")
	void shouldRetainExportWithLineBreaksAfterReopeningAndPurging() throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"first\nsecond\r\nthird\rfourth.zip", "first\nsecond\r\nthird\rfourth", "application/zip", "backup"
		);
		final byte[] payload = new byte[Math.toIntExact(handle.sizeLimit().maxFileSizeInBytes())];
		try (final OutputStream output = handle.outputStream()) {
			output.write(payload);
		}
		this.exportService.close();
		this.exportService = new ExportFileService(this.exportOptions, this.scheduler);
		assertEquals(1, this.exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount(),
			"the export must still be listed after reopening");
		final FileForFetch restored = this.exportService.getFile(handle.fileId()).orElseThrow();
		assertEquals("first second third fourth", restored.description());
		assertEquals("first_second_third_fourth.zip", restored.name());
		this.exportService.purgeFiles();
		assertTrue(this.exportService.getFile(handle.fileId()).isPresent(),
			"a file of exactly the allowance must survive purge");
		try (final InputStream input = this.exportService.fetchFile(handle.fileId())) {
			assertArrayEquals(payload, input.readAllBytes());
		}
		final long sidecarBytes = Files.size(restored.metadataPath(this.exportOptions.getDirectory()));
		final long unused = this.exportOptions.getSizeLimitBytes() - payload.length - sidecarBytes;
		assertTrue(unused >= 0 && unused <= 64, "sidecar reserve must leave at most 64 bytes unused: " + unused);
	}

	/** A sidecar write failure must terminate the future and remove all unpublished export files. */
	@Test
	@DisplayName("Should discard the archive and complete its future when writing metadata fails")
	void shouldDiscardArchiveWhenWritingMetadataFails() throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile("failed.zip", null, "application/zip", null);
		final Path archive = this.exportOptions.getDirectory().resolve(handle.fileId() + ".zip");
		final Path sidecar = this.exportOptions.getDirectory()
			.resolve(handle.fileId() + FileForFetch.METADATA_EXTENSION);
		handle.outputStream().write(new byte[]{1, 2, 3});
		Files.createDirectory(sidecar);
		final UnexpectedIOException failure = assertThrows(UnexpectedIOException.class, handle::close);
		assertAll(
			() -> assertTrue(handle.fileForFetchFuture().isCompletedExceptionally(),
				"the failed sidecar write must complete the future exceptionally"),
			() -> assertFalse(Files.exists(archive), "the failed sidecar write must remove the archive"),
			() -> assertFalse(Files.exists(sidecar), "the failed sidecar write must remove its sidecar"),
			() -> assertEquals(0, this.exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount())
		);
		assertSame(failure, assertThrows(CompletionException.class, handle.fileForFetchFuture()::join).getCause());
		assertInstanceOf(IOException.class, failure.getCause());
	}

	/** Per-file allowances reserve the bytes used by this export's sidecar. */
	@Nested
	@DisplayName("Per-file size limit")
	class SizeLimit {
		@Test
		@DisplayName("should retain a maximum-sized payload together with its sidecar")
		void shouldRetainMaximumPayloadWithSidecar() throws IOException {
			assertMaximumPayload("maximum.zip", "description", "backup");
		}

		@Test
		@DisplayName("should reserve UTF-8 bytes for multibyte metadata")
		void shouldReserveUtf8BytesForMultibyteMetadata() throws IOException {
			// Make the byte/character difference exceed the conservative size and timestamp padding.
			assertMaximumPayload(
				"žluťoučký🦊.zip", "説明".repeat(32) + " příliš žluťoučký 🦊", "záloha, 起源🦊"
			);
		}

		@Test
		@DisplayName("should floor the allowance at zero when metadata exceeds the limit")
		void shouldFloorAllowanceAtZero() {
			final ExportFileHandle handle = exportService.storeFile(
				"large.zip", "x".repeat(1100), "application/zip", null
			);
			assertEquals(0, handle.sizeLimit().maxFileSizeInBytes());
			assertTrue(handle.discard());
		}

		/** Writes the reported allowance and checks retention and reserve tightness. */
		private void assertMaximumPayload(
			@Nonnull String name, @Nonnull String description, @Nonnull String origin
		) throws IOException {
			final ExportFileHandle handle = exportService.storeFile(name, description, "application/zip", origin);
			final ExportFileSizeLimit limit = handle.sizeLimit();
			assertEquals(1000, limit.configuredLimitInBytes());
			assertEquals("export.fileSystem.sizeLimitBytes", limit.configurationProperty());
			final byte[] payload = new byte[Math.toIntExact(limit.maxFileSizeInBytes())];
			handle.outputStream().write(payload);
			handle.close();
			exportService.purgeFiles();
			assertTrue(exportService.getFile(handle.fileId()).isPresent(),
				"the maximum admitted payload and sidecar must survive purge");
			try (final InputStream input = exportService.fetchFile(handle.fileId())) {
				assertArrayEquals(payload, input.readAllBytes());
			}
			final long sidecarBytes = Files.size(exportOptions.getDirectory()
				.resolve(handle.fileId() + FileForFetch.METADATA_EXTENSION));
			final long unused = limit.configuredLimitInBytes() - payload.length - sidecarBytes;
			assertTrue(unused >= 0 && unused <= 64, "sidecar reserve must leave at most 64 bytes unused: " + unused);
		}
	}

	/**
	 * Contracts for abandoning an unpublished export and retaining an already published one.
	 */
	@Nested
	@DisplayName("Discarding an export")
	class Discard {
		@Test
		@DisplayName("should remove an open file without publishing metadata")
		void shouldDiscardOpenHandleWithoutPublishing() throws IOException {
			final ExportFileHandle handle = exportService.storeFile("discard.zip", null, "application/zip", null);
			final Path file = exportOptions.getDirectory().resolve(handle.fileId() + ".zip");
			final Path sidecar = exportOptions.getDirectory().resolve(handle.fileId() + FileForFetch.METADATA_EXTENSION);
			handle.outputStream().write(new byte[]{1, 2, 3});
			assertTrue(Files.exists(file));

			assertTrue(handle.discard());
			assertTrue(handle.fileForFetchFuture().isCancelled(), "the exposed future must be cancelled");
			assertFalse(Files.exists(file), "discard must remove the open file");
			assertFalse(Files.exists(sidecar), "discard must never publish a sidecar");
			assertEquals(0, exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
			assertTrue(exportService.getFile(handle.fileId()).isEmpty());
			assertFalse(handle.discard(), "a second discard must be a no-op");
			handle.close();
			assertEquals(1, numberOfFiles(exportOptions.getDirectory()), "later close must leave only the folder lock");
			assertEquals(0, exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
			assertThrows(IOException.class, () -> handle.outputStream().write(4));
		}

		@Test
		@DisplayName("should retain a closed file for fetching")
		void shouldRetainPublishedFileWhenDiscardingClosedHandle() throws IOException {
			final ExportFileHandle handle = exportService.storeFile("retain.zip", null, "application/zip", null);
			handle.outputStream().write(new byte[]{1, 2, 3});
			handle.close();

			assertFalse(handle.discard());
			assertFalse(handle.fileForFetchFuture().isCancelled());
			assertEquals(1, exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
			try (final InputStream input = exportService.fetchFile(handle.fileId())) {
				assertArrayEquals(new byte[]{1, 2, 3}, input.readAllBytes());
			}
			assertEquals(3, numberOfFiles(exportOptions.getDirectory()));
		}
	}

	@Test
	@DisplayName("Should store new file with correct metadata and content")
	void shouldStoreNewFile() throws IOException {
		writeFile("testFile.txt", "A,B");

		// verify the file was written
		final PaginatedList<FileForFetch> files = this.exportService.listFilesToFetch(1, Integer.MAX_VALUE, Set.of());
		assertEquals(1, files.getTotalRecordCount());

		final FileForFetch fileForFetch = files.getData().getFirst();
		assertEquals("testFile.txt", fileForFetch.name());
		assertEquals("With description ...", fileForFetch.description());
		assertEquals("text/plain", fileForFetch.contentType());
		assertEquals(15, fileForFetch.totalSizeInBytes());
		assertArrayEquals(new String[]{"A", "B"}, fileForFetch.origin());

		// verify the file content
		assertEquals("testFileContent", Files.readString(fileForFetch.path(this.exportOptions.getDirectory()), StandardCharsets.UTF_8));
	}

	@Test
	@DisplayName("Should list files with pagination and filter by origin")
	void shouldListAndFilterFiles() throws IOException {
		final Random rnd = new Random();
		final List<String[]> tags = new ArrayList<>(32);
		for (int i = 0; i < 28; i++) {
			final String[] theTags = Stream.generate(() -> Character.toString((char) ('A' + rnd.nextInt(16))))
				.limit(5)
				.toArray(String[]::new);
			tags.add(theTags);
			writeFile(
				"testFile" + i + ".txt",
				String.join(",", theTags)
			);
		}

		final PaginatedList<FileForFetch> fileForFetches = this.exportService.listFilesToFetch(1, 5, Set.of());
		assertArrayEquals(
			new String[]{
				"testFile27.txt", "testFile26.txt", "testFile25.txt", "testFile24.txt", "testFile23.txt"
			},
			fileForFetches.getData().stream().map(FileForFetch::name).toArray(String[]::new)
		);
		assertEquals(28, fileForFetches.getTotalRecordCount());

		assertArrayEquals(
			new String[]{
				"testFile2.txt", "testFile1.txt", "testFile0.txt"
			},
			this.exportService.listFilesToFetch(6, 5, Set.of())
				.getData().stream().map(FileForFetch::name).toArray(String[]::new)
		);

		final List<String> filteredNames = new ArrayList<>(32);
		for (int i = 0; i < tags.size(); i++) {
			final String[] tag = tags.get(i);
			if (Arrays.asList(tag).contains("A")) {
				filteredNames.add("testFile" + i + ".txt");
			}
		}

		assertArrayEquals(
			Lists.reverse(filteredNames).stream().limit(10).toArray(String[]::new),
			this.exportService.listFilesToFetch(1, 10, Set.of("A"))
				.getData().stream().map(FileForFetch::name).toArray(String[]::new)
		);
	}

	@Test
	@DisplayName("Should delete file and remove both data and metadata files")
	void shouldDeleteFile() throws IOException {
		for (int i = 0; i < 5; i++) {
			writeFile("testFile" + i + ".txt", null);
		}

		assertEquals(
			11, numberOfFiles(this.exportOptions.getDirectory())
		);

		final PaginatedList<FileForFetch> filesBeforeDelete = this.exportService.listFilesToFetch(1, 20, Set.of());
		assertEquals(5, filesBeforeDelete.getTotalRecordCount());

		this.exportService.deleteFile(filesBeforeDelete.getData().get(0).fileId());
		this.exportService.deleteFile(filesBeforeDelete.getData().get(3).fileId());

		assertEquals(3, this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount());

		assertEquals(
			7, numberOfFiles(this.exportOptions.getDirectory())
		);
	}

	@Test
	@DisplayName("Should fetch file content by file ID")
	void shouldFetchFile() throws IOException {
		final FileForFetch storedFile = writeFile("testFile.txt", "A,B");

		try (final InputStream inputStream = this.exportService.fetchFile(storedFile.fileId())) {
			final String content = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
			assertEquals("testFileContent", content);
		}
	}

	@Test
	@DisplayName("Should purge files based on date threshold and size limit")
	void shouldPurgeFiles() throws IOException {
		// Initialize some test files
		for (int i = 0; i < 10; i++) {
			writeFile(UUIDUtil.randomUUID() + ".txt", null);
		}

		// Check files before purging
		int numOfFilesBeforePurge = numberOfFiles(this.exportOptions.getDirectory());
		int totalFilesBeforePurge = this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount();
		assertEquals(10, totalFilesBeforePurge);
		assertEquals(totalFilesBeforePurge * 2 + 1, numOfFilesBeforePurge);

		// Purge the files
		this.exportService.purgeFiles(OffsetDateTime.now().minusMinutes(2));

		// Check files after purging
		int numOfFilesAfterPurge = numberOfFiles(this.exportOptions.getDirectory());
		int totalFilesAfterPurge = this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount();
		assertEquals(6, totalFilesAfterPurge);
		assertEquals(totalFilesAfterPurge * 2 + 1, numOfFilesAfterPurge);

		this.exportService.purgeFiles(OffsetDateTime.now());

		// Check files after purging
		int numOfFilesAfterPurge2 = numberOfFiles(this.exportOptions.getDirectory());
		int totalFilesAfterPurge2 = this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount();
		assertEquals(0, totalFilesAfterPurge2);
		assertEquals(totalFilesAfterPurge2 * 2 + 1, numOfFilesAfterPurge2);
	}

	// ==================== Exception Handling Tests ====================

	@Test
	@DisplayName("Should throw FileForFetchNotFoundException when fetching non-existent file")
	void shouldThrowExceptionWhenFetchingNonExistentFile() {
		final UUID nonExistentId = UUID.randomUUID();
		assertThrows(FileForFetchNotFoundException.class,
			() -> this.exportService.fetchFile(nonExistentId));
	}

	@Test
	@DisplayName("Should throw FileForFetchNotFoundException when deleting non-existent file")
	void shouldThrowExceptionWhenDeletingNonExistentFile() {
		final UUID nonExistentId = UUID.randomUUID();
		assertThrows(FileForFetchNotFoundException.class,
			() -> this.exportService.deleteFile(nonExistentId));
	}

	@Test
	@DisplayName("Should throw FileForFetchNotFoundException when deleting same file twice")
	void shouldThrowExceptionWhenDeletingSameFileTwice() throws IOException {
		final FileForFetch storedFile = writeFile("test.txt", "A");
		final UUID fileId = storedFile.fileId();

		// First delete should succeed
		assertDoesNotThrow(() -> this.exportService.deleteFile(fileId));

		// Second delete should throw
		assertThrows(FileForFetchNotFoundException.class,
			() -> this.exportService.deleteFile(fileId));
	}

	// ==================== getFile() Method Tests ====================

	@Test
	@DisplayName("Should return file when getting by valid UUID")
	void shouldReturnFileWhenGettingByValidId() throws IOException {
		final FileForFetch storedFile = writeFile("test.txt", "A");

		final Optional<FileForFetch> result = this.exportService.getFile(storedFile.fileId());

		assertTrue(result.isPresent());
		assertEquals(storedFile.fileId(), result.get().fileId());
		assertEquals(storedFile.name(), result.get().name());
	}

	@Test
	@DisplayName("Should return empty optional when getting file by non-existent UUID")
	void shouldReturnEmptyWhenFileNotFound() {
		final Optional<FileForFetch> result = this.exportService.getFile(UUID.randomUUID());

		assertTrue(result.isEmpty());
	}

	@Test
	@DisplayName("Should return empty optional after file is deleted")
	void shouldReturnEmptyAfterFileDeletion() throws IOException {
		final FileForFetch storedFile = writeFile("test.txt", "A");
		final UUID fileId = storedFile.fileId();

		// Verify file exists
		assertTrue(this.exportService.getFile(fileId).isPresent());

		// Delete the file
		this.exportService.deleteFile(fileId);

		// Should return empty
		assertTrue(this.exportService.getFile(fileId).isEmpty());
	}

	// ==================== File Name Edge Case Tests ====================

	@Test
	@DisplayName("Should handle file without extension")
	void shouldStoreFileWithoutExtension() throws IOException {
		final FileForFetch storedFile = writeFile("testfile", "A");

		// Verify the file path doesn't have trailing dot
		final Path filePath = storedFile.path(this.exportOptions.getDirectory());
		assertFalse(filePath.toString().endsWith("."));
		assertTrue(Files.exists(filePath));
		assertEquals("testfile", storedFile.name());
	}

	@Test
	@DisplayName("Should handle file with multiple dots in name")
	void shouldStoreFileWithMultipleDots() throws IOException {
		final FileForFetch storedFile = writeFile("test.backup.2024.tar.gz", "A");

		assertEquals("test.backup.2024.tar.gz", storedFile.name());
		// Extension should be "gz"
		assertTrue(storedFile.path(this.exportOptions.getDirectory()).toString().endsWith(".gz"));
	}

	@Test
	@DisplayName("Should sanitize special characters in file name")
	void shouldSanitizeSpecialCharactersInFileName() throws IOException {
		final FileForFetch storedFile = writeFile("test file with spaces.txt", "A");

		// Verify file was created and can be retrieved
		assertTrue(Files.exists(storedFile.path(this.exportOptions.getDirectory())));
	}

	// ==================== Empty File and Null Origin Tests ====================

	@Test
	@DisplayName("Should store empty file correctly")
	void shouldStoreEmptyFile() throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"empty.txt", "Empty file", "text/plain", null);
		handle.outputStream().close();  // Write nothing

		final FileForFetch fileForFetch = handle.fileForFetchFuture().getNow(null);
		assertEquals(0, fileForFetch.totalSizeInBytes());
	}

	@Test
	@DisplayName("Should handle null origin correctly")
	void shouldStoreFileWithNullOrigin() throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"test.txt", "desc", "text/plain", null);
		try (OutputStream os = handle.outputStream()) {
			os.write("content".getBytes());
		}

		final FileForFetch file = handle.fileForFetchFuture().getNow(null);
		assertNull(file.origin());
	}

	@Test
	@DisplayName("Should not match null origin files when filtering by origin")
	void shouldNotMatchNullOriginWhenFiltering() throws IOException {
		// Store file with null origin
		final ExportFileHandle handle = this.exportService.storeFile(
			"nullOrigin.txt", "desc", "text/plain", null);
		try (OutputStream os = handle.outputStream()) {
			os.write("content".getBytes());
		}

		// Store file with origin
		writeFile("withOrigin.txt", "TAG");

		// Filter by TAG should only return 1 file
		final PaginatedList<FileForFetch> filtered =
			this.exportService.listFilesToFetch(1, 10, Set.of("TAG"));
		assertEquals(1, filtered.getTotalRecordCount());
		assertEquals("withOrigin.txt", filtered.getData().getFirst().name());

		// No filter should return both files
		final PaginatedList<FileForFetch> all =
			this.exportService.listFilesToFetch(1, 10, Set.of());
		assertEquals(2, all.getTotalRecordCount());
	}

	// ==================== Pagination Edge Case Tests ====================

	@Test
	@DisplayName("Should return empty list when page exceeds available data")
	void shouldReturnEmptyListForPageBeyondData() throws IOException {
		writeFile("test.txt", "A");

		final PaginatedList<FileForFetch> result =
			this.exportService.listFilesToFetch(100, 10, Set.of());

		assertEquals(1, result.getTotalRecordCount());
		assertTrue(result.getData().isEmpty());
	}

	@Test
	@DisplayName("Should return empty results for empty file list")
	void shouldReturnEmptyResultsWhenNoFiles() {
		final PaginatedList<FileForFetch> result =
			this.exportService.listFilesToFetch(1, 10, Set.of());

		assertEquals(0, result.getTotalRecordCount());
		assertTrue(result.getData().isEmpty());
	}

	@Test
	@DisplayName("Should handle multiple origin filters")
	void shouldFilterByMultipleOrigins() throws IOException {
		writeFile("file1.txt", "A");
		writeFile("file2.txt", "B");
		writeFile("file3.txt", "C");

		final PaginatedList<FileForFetch> result =
			this.exportService.listFilesToFetch(1, 10, Set.of("A", "B"));

		assertEquals(2, result.getTotalRecordCount());
	}

	@Test
	@DisplayName("Should return empty results for non-existent origin filter")
	void shouldReturnEmptyForNonExistentOrigin() throws IOException {
		writeFile("file1.txt", "A");
		writeFile("file2.txt", "B");

		final PaginatedList<FileForFetch> result =
			this.exportService.listFilesToFetch(1, 10, Set.of("NON_EXISTENT"));

		assertEquals(0, result.getTotalRecordCount());
		assertTrue(result.getData().isEmpty());
	}

	// ==================== Service Restart/Initialization Tests ====================

	@Test
	@DisplayName("Should restore files from existing directory on restart")
	void shouldRestoreFilesFromExistingDirectoryOnRestart() throws IOException {
		// Create files with first service instance
		writeFile("file1.txt", "A");
		writeFile("file2.txt", "B");
		this.exportService.close();

		// Create new service instance pointing to same directory
		// Replace the field so tearDown closes the new service
		this.exportService = new ExportFileService(
			this.exportOptions, Mockito.mock(Scheduler.class));

		final PaginatedList<FileForFetch> files =
			this.exportService.listFilesToFetch(1, 10, Set.of());
		assertEquals(2, files.getTotalRecordCount());
	}

	@Test
	@DisplayName("Should handle initialization with corrupted metadata files")
	void shouldHandleCorruptedMetadataFiles() throws IOException {
		// Create proper file
		writeFile("proper.txt", "A");

		// Create corrupted metadata file directly
		final Path corruptedMetadata = this.exportOptions.getDirectory()
			.resolve(UUIDUtil.randomUUID() + FileForFetch.METADATA_EXTENSION);
		Files.writeString(corruptedMetadata, "corrupted content");

		this.exportService.close();

		// Create new service - should not fail due to corrupted file
		// Replace the field so tearDown closes the new service
		this.exportService = new ExportFileService(
			this.exportOptions, Mockito.mock(Scheduler.class));

		// Should only see the proper file
		final PaginatedList<FileForFetch> files =
			this.exportService.listFilesToFetch(1, 10, Set.of());
		assertEquals(1, files.getTotalRecordCount());
		assertEquals("proper.txt", files.getData().getFirst().name());
	}

	// ==================== Purge Edge Case Tests ====================

	@Test
	@DisplayName("Should purge orphan files without metadata")
	void shouldPurgeOrphanFilesWithoutMetadata() throws IOException {
		// Create proper file
		writeFile("proper.txt", "A");

		// Create orphan file (data file without metadata)
		final Path orphanPath = this.exportOptions.getDirectory().resolve("orphan-data.txt");
		Files.writeString(orphanPath, "orphan content");

		// Set last modified to past
		assertTrue(orphanPath.toFile().setLastModified(
			System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)));

		this.exportService.purgeFiles(OffsetDateTime.now().minusMinutes(30));

		// Orphan should be deleted
		assertFalse(Files.exists(orphanPath));
		// Proper file should remain
		assertEquals(1, this.exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
	}

	@Test
	@DisplayName("Should keep orphan files newer than threshold")
	void shouldKeepOrphanFilesNewerThanThreshold() throws IOException {
		// Create proper file
		writeFile("proper.txt", "A");

		// Create orphan file (data file without metadata) - don't change modification time
		final Path orphanPath = this.exportOptions.getDirectory().resolve("orphan-new.txt");
		Files.writeString(orphanPath, "orphan content");

		this.exportService.purgeFiles(OffsetDateTime.now().minusMinutes(30));

		// Orphan should remain (it's newer than threshold)
		assertTrue(Files.exists(orphanPath));
	}

	/**
	 * The service creates regular files only, so a directory in the export folder is someone else's and the orphan
	 * sweep must leave it alone, however old it is.
	 *
	 * @throws IOException when the directory cannot be prepared
	 */
	@Test
	@DisplayName("Should keep a foreign directory however old it is")
	void shouldKeepForeignDirectoryWhenPurging() throws IOException {
		final Path foreignDirectory = Files.createDirectory(
			this.exportOptions.getDirectory().resolve(FOREIGN_DIRECTORY)
		);
		Files.setLastModifiedTime(foreignDirectory, FileTime.fromMillis(0L));

		this.exportService.purgeFiles(OffsetDateTime.now().minusMinutes(30));

		assertTrue(
			Files.isDirectory(foreignDirectory), "the service creates no directories, so it must not delete one"
		);
	}

	/**
	 * Old links must be removed even if their targets have been modified recently.
	 *
	 * @throws IOException when the links, their targets or the export cannot be prepared
	 */
	@Test
	@DisplayName("Should unlink old symbolic links, keeping their targets and every export")
	void shouldUnlinkOldSymbolicLinkWhenPurging() throws IOException {
		final FileForFetch export = writeFile("export.txt", null);
		cleanTestSubDirectory(OUTSIDE_SUBDIR_NAME);
		final Path outside = Files.createDirectories(getPathInTargetDirectory(OUTSIDE_SUBDIR_NAME));
		try {
			final Path target = Files.write(outside.resolve("large.bin"), new byte[2000]);
			final Path targetDirectory = Files.createDirectory(outside.resolve("directory"));
			final FileTime recent = FileTime.from(OffsetDateTime.now().toInstant());
			Files.setLastModifiedTime(target, recent);
			Files.setLastModifiedTime(targetDirectory, recent);
			final Path link = this.exportOptions.getDirectory().resolve("large-link.bin");
			final Path directoryLink = this.exportOptions.getDirectory().resolve("directory-link");
			createSymbolicLink(link, target, FileTime.fromMillis(0L));
			createSymbolicLink(directoryLink, targetDirectory, FileTime.fromMillis(0L));

			this.exportService.purgeFiles(OffsetDateTime.now().minusMinutes(30));

			assertAll(
				() -> assertFalse(Files.exists(link, LinkOption.NOFOLLOW_LINKS), "the old link must be unlinked"),
				() -> assertFalse(
					Files.exists(directoryLink, LinkOption.NOFOLLOW_LINKS),
					"an old link to a directory is not a directory of its own and must be unlinked too"
				),
				() -> assertTrue(Files.isRegularFile(target), "unlinking must leave the link's target alone"),
				() -> assertTrue(Files.isDirectory(targetDirectory), "unlinking must leave a linked directory alone"),
				() -> assertTrue(
					this.exportService.getFile(export.fileId()).isPresent(), "the link must not evict an export"
				)
			);
		} finally {
			cleanTestSubDirectory(OUTSIDE_SUBDIR_NAME);
		}
	}

	/**
	 * A newly created link must remain even when its target is older than the threshold.
	 *
	 * @throws IOException when the link or its target cannot be prepared
	 */
	@Test
	@DisplayName("Should keep a fresh symbolic link to an old file")
	void shouldKeepFreshSymbolicLinkToOldFile() throws IOException {
		cleanTestSubDirectory(OUTSIDE_SUBDIR_NAME);
		final Path outside = Files.createDirectories(getPathInTargetDirectory(OUTSIDE_SUBDIR_NAME));
		try {
			final Path target = Files.writeString(outside.resolve("old.txt"), "content");
			Files.setLastModifiedTime(target, FileTime.fromMillis(0L));
			final Path link = this.exportOptions.getDirectory().resolve("fresh-link.txt");
			final FileTime recent = FileTime.from(OffsetDateTime.now().truncatedTo(ChronoUnit.MINUTES).toInstant());
			createSymbolicLink(link, target, recent);

			this.exportService.purgeFiles(OffsetDateTime.now().minusMinutes(30));

			assertTrue(Files.isSymbolicLink(link), "the link's own modification time is fresh");
		} finally {
			cleanTestSubDirectory(OUTSIDE_SUBDIR_NAME);
		}
	}

	/**
	 * A fresh link can remain in the folder without charging its target to the export quota.
	 *
	 * @throws IOException when the link, its target or the export cannot be prepared
	 */
	@Test
	@DisplayName("Should exclude a preserved symbolic link's target from the quota")
	void shouldExcludeSymbolicLinkTargetFromQuota() throws IOException {
		final FileForFetch export = writeFile("export.txt", null);
		cleanTestSubDirectory(OUTSIDE_SUBDIR_NAME);
		final Path outside = Files.createDirectories(getPathInTargetDirectory(OUTSIDE_SUBDIR_NAME));
		try {
			final Path target = Files.write(outside.resolve("large.bin"), new byte[2000]);
			final FileTime recent = FileTime.from(OffsetDateTime.now().truncatedTo(ChronoUnit.MINUTES).toInstant());
			Files.setLastModifiedTime(target, FileTime.fromMillis(0L));
			final Path link = this.exportOptions.getDirectory().resolve("fresh-link.bin");
			createSymbolicLink(link, target, recent);

			this.exportService.purgeFiles(OffsetDateTime.now().minusMinutes(30));

			assertTrue(Files.isSymbolicLink(link));
			assertTrue(this.exportService.getFile(export.fileId()).isPresent(), "the link must not evict the export");
		} finally {
			cleanTestSubDirectory(OUTSIDE_SUBDIR_NAME);
		}
	}

	/**
	 * The purge is planned once, by the constructor, and each later run is planned by the run before it. A run that
	 * throws plans nothing, so a single failing run would stop the purge until the engine restarts. The tests run the
	 * planned purge themselves and count its plans by identity.
	 */
	@Nested
	@DisplayName("Periodic purge")
	class PeriodicPurge {
		/**
		 * Creation time stamped on the files stored by a test; a day in the past, so the purge finds them expired.
		 */
		private final AtomicReference<OffsetDateTime> creationTime = new AtomicReference<>(
			OffsetDateTime.now().minusDays(1)
		);
		/**
		 * Executor recording the plans of the service under test; it never runs a task on its own.
		 */
		private PlanRecordingExecutor executor;
		/**
		 * The planned purge - the first and only task the service plans.
		 */
		private Runnable purge;

		/**
		 * Replaces the service of the outer set-up with one whose plans are recorded and whose files are created a
		 * day in the past.
		 */
		@BeforeEach
		void replaceServiceWithRecordedPlans() {
			exportService.close();
			this.executor = new PlanRecordingExecutor();
			exportService = new ExportFileService(exportOptions, new Scheduler(this.executor), this.creationTime::get);
			this.purge = this.executor.getFirstPlanned();
		}

		/**
		 * Removes the foreign directory before the outer tear-down closes the service, and stops the executor.
		 */
		@AfterEach
		void removeForeignDirectoryAndStopExecutor() {
			// the service purges once more on close, and an unguarded purge failing at the foreign directory would
			// keep the folder lock for every following test
			final Path foreignDirectory = exportOptions.getDirectory().resolve(FOREIGN_DIRECTORY);
			if (Files.exists(foreignDirectory)) {
				FileUtils.deleteDirectory(foreignDirectory);
			}
			this.executor.shutdownNow();
		}

		/**
		 * A foreign non-empty directory, older than the expiration, cannot be deleted. It must neither stop the purge
		 * nor keep a pass from reaching its last step, the size trim.
		 *
		 * @throws IOException when the directory or the file cannot be prepared
		 */
		@Test
		@DisplayName("should keep purging when the export folder holds a foreign non-empty directory")
		void shouldKeepPurgingWhenExportFolderHoldsForeignDirectory() throws IOException {
			final Path foreignDirectory = Files.createDirectory(
				exportOptions.getDirectory().resolve(FOREIGN_DIRECTORY)
			);
			Files.writeString(foreignDirectory.resolve("child.bin"), "foreign content");
			Files.setLastModifiedTime(foreignDirectory, FileTime.fromMillis(0L));

			PlanRecordingExecutor.runAsScheduled(this.purge);
			assertEquals(2, this.executor.countPlans(this.purge), "the purge must plan its next run");

			final FileForFetch expired = writeFile("expired.txt", null);
			// fresh files over the size limit, so the next pass has to get past the foreign directory to its size trim
			this.creationTime.set(OffsetDateTime.now());
			for (int i = 0; i < 5; i++) {
				writeFileWithContent("fresh" + i + ".txt", null, new byte[300]);
				this.creationTime.set(this.creationTime.get().plusSeconds(1));
			}
			this.purge.run();
			assertTrue(exportService.getFile(expired.fileId()).isEmpty(), "the next purge must delete an expired file");
			assertTrue(
				FileUtils.getDirectorySize(exportOptions.getDirectory()) <= exportOptions.getSizeLimitBytes(),
				"the next purge must get past the foreign directory and trim the folder to its size limit"
			);
		}

		/**
		 * A pass that fails as a whole - here because the expiration is too long for the cutoff to be a date - must
		 * neither stop the purge nor keep the folder lock when the service closes. The service under test has a
		 * folder and an executor of its own.
		 *
		 * @throws IOException when the folder of the service cannot be cleaned
		 */
		@Test
		@DisplayName("should keep purging and release the folder lock on close when a whole purge pass fails")
		void shouldKeepPurgingWhenWholePassFails() throws IOException {
			cleanTestSubDirectory(FAILING_PASS_SUBDIR_NAME);
			final Path folder = getPathInTargetDirectory(FAILING_PASS_SUBDIR_NAME);
			// `now - historyExpirationSeconds` lies outside the supported range of dates, so every pass throws
			final FileSystemExportOptions failingOptions = FileSystemExportOptions.builder(exportOptions)
				.directory(folder)
				.historyExpirationSeconds(Long.MAX_VALUE)
				.build();
			final PlanRecordingExecutor failingPassExecutor = new PlanRecordingExecutor();
			try {
				final ExportFileService failingService = new ExportFileService(
					failingOptions, new Scheduler(failingPassExecutor)
				);
				final Runnable failingPurge = failingPassExecutor.getFirstPlanned();

				PlanRecordingExecutor.runAsScheduled(failingPurge);

				// one `assertAll`, so that the service is closed and its lock released even when the count is wrong
				final int plans = failingPassExecutor.countPlans(failingPurge);
				assertAll(
					() -> assertEquals(2, plans, "the purge must plan its next run"),
					() -> assertDoesNotThrow(failingService::close, "closing must not fail with the purge it runs"),
					() -> assertDoesNotThrow(
						() -> new FolderLock(folder).close(), "closing must release the folder lock"
					)
				);
			} finally {
				failingPassExecutor.shutdownNow();
				cleanTestSubDirectory(FAILING_PASS_SUBDIR_NAME);
			}
		}

		/**
		 * Another caller - a client, a restore clean-up - deleting an expired file between the purge choosing it and
		 * deleting it leaves the purge nothing to delete, which must not stop the purge.
		 *
		 * @throws IOException when the files cannot be stored
		 */
		@Test
		@DisplayName("should keep purging when another caller deletes an expired file the purge is about to delete")
		void shouldKeepPurgingWhenExpiredFileIsDeletedConcurrently() throws IOException {
			final FileForFetch first = writeFile("first.txt", null);
			final FileForFetch second = writeFile("second.txt", null);

			// the newest file is listed first, so the purge reaches `second` before `first`
			try (
				final LogEventHook concurrentDelete = LogEventHook.attach(
					ExportFileService.class, "Purging file, because it has been created before",
					second.fileId().toString(), () -> exportService.deleteFile(second.fileId())
				)
			) {
				PlanRecordingExecutor.runAsScheduled(this.purge);
				concurrentDelete.assertActionCompleted("the concurrent delete of `second` inside the purge");
			}

			assertEquals(2, this.executor.countPlans(this.purge), "the purge must plan its next run");
			assertTrue(exportService.getFile(first.fileId()).isEmpty(), "the purge must carry on with the next file");
		}

		/**
		 * The same concurrent delete, landing while the purge trims the oldest files to fit the size limit.
		 *
		 * @throws IOException when the files cannot be stored
		 */
		@Test
		@DisplayName("should keep purging when another caller deletes a file the size limit trims")
		void shouldKeepPurgingWhenTrimmedFileIsDeletedConcurrently() throws IOException {
			// fresh files - none expires, so only the size limit removes any
			this.creationTime.set(OffsetDateTime.now());
			final List<FileForFetch> stored = new ArrayList<>(5);
			for (int i = 0; i < 5; i++) {
				stored.add(writeFileWithContent("file" + i + ".txt", null, new byte[300]));
				this.creationTime.set(this.creationTime.get().plusSeconds(1));
			}
			final FileForFetch oldest = stored.getFirst();

			try (
				final LogEventHook concurrentDelete = LogEventHook.attach(
					ExportFileService.class, "Purging the oldest file, because the export directory grew too big",
					oldest.fileId().toString(), () -> exportService.deleteFile(oldest.fileId())
				)
			) {
				PlanRecordingExecutor.runAsScheduled(this.purge);
				concurrentDelete.assertActionCompleted("the concurrent delete of the oldest file inside the purge");
			}

			assertEquals(2, this.executor.countPlans(this.purge), "the purge must plan its next run");
			assertTrue(
				FileUtils.getDirectorySize(exportOptions.getDirectory()) <= exportOptions.getSizeLimitBytes(),
				"the purge must carry on trimming until the folder fits its size limit"
			);
		}

		/**
		 * A file the purge is not permitted to delete - here because the export folder is read-only - must be logged
		 * and skipped, both when it is a listed export and when it is an orphaned entry, so that one such file cannot
		 * keep the pass from the rest of the folder. Once the folder can be written again, the next pass deletes the
		 * orphan the denied one could not.
		 *
		 * Root is not bound by the folder mode, so the test is skipped when the folder is still writable.
		 *
		 * @throws IOException when the files or the folder permissions cannot be prepared
		 */
		@Test
		@DisplayName("should keep purging past files it is not permitted to delete")
		void shouldKeepPurgingPastFilesItIsNotPermittedToDelete() throws IOException {
			final Path folder = exportOptions.getDirectory();
			assumeTrue(
				Files.getFileStore(folder).supportsFileAttributeView(PosixFileAttributeView.class),
				"POSIX permissions are needed to make the export folder read-only"
			);
			final FileForFetch expired = writeFile("expired.txt", null);
			final Path orphan = Files.writeString(folder.resolve("orphan.txt"), "orphan content");
			Files.setLastModifiedTime(orphan, FileTime.fromMillis(0L));
			final OffsetDateTime threshold = OffsetDateTime.now().minusMinutes(30);

			final Set<PosixFilePermission> originalPermissions = Files.getPosixFilePermissions(folder);
			Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));
			try {
				assumeFalse(
					Files.isWritable(folder), "the folder is writable without the permission - running as root?"
				);
				try (
					final LogEventHook exportFailure = LogEventHook.attach(
						ExportFileService.class, "Failed to purge file ", expired.fileId().toString(), () -> {
						}
					);
					final LogEventHook orphanFailure = LogEventHook.attach(
						ExportFileService.class, "Failed to purge temporary file ", orphan.getFileName().toString(),
						() -> {
						}
					)
				) {
					assertDoesNotThrow(
						() -> exportService.purgeFiles(threshold),
						"a file the purge cannot delete must not end the pass"
					);
					exportFailure.assertActionCompleted("the logged failure to delete the expired export");
					orphanFailure.assertActionCompleted("the logged failure to delete the orphan, after the export");
				}
			} finally {
				Files.setPosixFilePermissions(folder, originalPermissions);
			}

			exportService.purgeFiles(threshold);
			assertFalse(
				Files.exists(orphan), "once the folder can be written again, the next pass must delete the orphan"
			);
		}
	}

	/**
	 * Denied deletion leaves the export listed and readable, so the caller can retry once permissions allow it.
	 *
	 * @throws IOException when the export or the folder permissions cannot be prepared
	 */
	@Test
	@DisplayName("Should keep an export listed and fetchable when deletion is denied")
	void shouldKeepExportListedAndFetchableWhenDeletionIsDenied() throws IOException {
		final Path folder = this.exportOptions.getDirectory();
		assumeTrue(
			Files.getFileStore(folder).supportsFileAttributeView(PosixFileAttributeView.class),
			"POSIX permissions are needed to make the export folder read-only"
		);
		final FileForFetch export = writeFile("protected.txt", null);
		final Set<PosixFilePermission> originalPermissions = Files.getPosixFilePermissions(folder);
		Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));
		try {
			assumeFalse(Files.isWritable(folder), "the folder is still writable with read-only permissions");
			assertThrows(UnexpectedIOException.class, () -> this.exportService.deleteFile(export.fileId()));
			assertEquals(1, this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount());
			try (final InputStream input = this.exportService.fetchFile(export.fileId())) {
				assertEquals("testFileContent", new String(input.readAllBytes(), StandardCharsets.UTF_8));
			}
		} finally {
			Files.setPosixFilePermissions(folder, originalPermissions);
		}

		this.exportService.deleteFile(export.fileId());
		assertEquals(0, this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount());
		assertFalse(Files.exists(export.path(folder)));
		assertFalse(Files.exists(export.metadataPath(folder)));
	}

	/**
	 * Verifies that a payload deletion failure leaves enough metadata to find the export again after restart.
	 *
	 * @throws IOException when the payload cannot be replaced with a non-empty directory
	 */
	@Test
	@DisplayName("Should keep an export listed after restart when its payload cannot be deleted")
	void shouldKeepExportListedAfterRestartWhenPayloadDeletionFails() throws IOException {
		final FileForFetch export = writeFile("protected.txt", null);
		final Path payload = export.path(this.exportOptions.getDirectory());
		Files.delete(payload);
		Files.createDirectory(payload);
		final Path child = Files.createFile(payload.resolve("child"));

		assertThrows(UnexpectedIOException.class, () -> this.exportService.deleteFile(export.fileId()));
		this.exportService.close();
		this.exportService = new ExportFileService(this.exportOptions, this.scheduler);
		assertEquals(
			List.of(export.fileId()),
			this.exportService.listFilesToFetch(1, 20, Set.of()).getData().stream().map(FileForFetch::fileId).toList()
		);

		Files.delete(child);
		this.exportService.deleteFile(export.fileId());
		assertFalse(this.exportService.getFile(export.fileId()).isPresent());
	}

	@Test
	@DisplayName("Should delete oldest files when size limit exceeded")
	void shouldDeleteOldestFilesWhenSizeLimitExceeded() throws IOException {
		// Recreate service with controllable time
		final AtomicReference<OffsetDateTime> testTime =
			new AtomicReference<>(OffsetDateTime.now());

		this.exportService.close();
		this.exportService = new ExportFileService(
			this.exportOptions,
			Mockito.mock(Scheduler.class),
			testTime::get
		);

		// Service has sizeLimitBytes=1000 in test setup
		// Create files that exceed the limit - each file creates ~300 bytes content + metadata
		for (int i = 0; i < 5; i++) {
			writeFileWithContent("file" + i + ".txt", "A", new byte[300]);
			testTime.set(testTime.get().plusSeconds(1)); // Advance time deterministically
		}

		// All 5 files should exist now (total ~1500 bytes, over limit)
		assertEquals(5, this.exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());

		// Trigger purge with future date (don't delete by date, only by size)
		this.exportService.purgeFiles(OffsetDateTime.now().plusDays(1));

		// Files should be deleted from oldest until under limit
		final PaginatedList<FileForFetch> remaining =
			this.exportService.listFilesToFetch(1, 10, Set.of());

		// Should have fewer files now due to size limit
		assertTrue(remaining.getTotalRecordCount() < 5);
	}

	// ==================== Constructor Validation Tests ====================

	@Test
	@DisplayName("Should throw exception for wrong export options type")
	void shouldThrowExceptionForWrongOptionsType() {
		final ExportOptions wrongOptions = Mockito.mock(ExportOptions.class);

		assertThrows(IllegalArgumentException.class,
			() -> new ExportFileService(wrongOptions, Mockito.mock(Scheduler.class)));
	}

	// ==================== ExportFileHandleLocal Tests ====================

	@Test
	@DisplayName("Should return correct file size from handle")
	void shouldReturnCorrectFileSizeFromHandle() throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"test.txt", "desc", "text/plain", "A");
		try (OutputStream os = handle.outputStream()) {
			os.write("12345".getBytes());
		}

		assertEquals(5, handle.size());
	}

	@Test
	@DisplayName("Should handle double close of output stream safely")
	void shouldHandleDoubleCloseOfOutputStreamSafely() throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"test.txt", "desc", "text/plain", "A");
		final OutputStream os = handle.outputStream();
		os.write("content".getBytes());

		// Double close should not throw
		assertDoesNotThrow(() -> {
			os.close();
			os.close();
		});
	}

	@Test
	@DisplayName("Should complete future after stream close")
	void shouldCompleteFutureAfterStreamClose() throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"test.txt", "desc", "text/plain", "A");

		// Future should not be complete before close
		assertFalse(handle.fileForFetchFuture().isDone());

		try (OutputStream os = handle.outputStream()) {
			os.write("content".getBytes());
		}

		// Future should be complete after close
		assertTrue(handle.fileForFetchFuture().isDone());
		assertEquals("test.txt", handle.fileForFetchFuture().getNow(null).name());
	}

	// ==================== Additional Edge Cases ====================

	@Test
	@DisplayName("Should return export directory path")
	void shouldReturnExportDirectory() {
		assertEquals(this.exportOptions.getDirectory(), this.exportService.getExportDirectory());
	}

	@Test
	@DisplayName("Should handle file with null description")
	void shouldStoreFileWithNullDescription() throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"test.txt", null, "text/plain", "A");
		try (OutputStream os = handle.outputStream()) {
			os.write("content".getBytes());
		}

		final FileForFetch file = handle.fileForFetchFuture().getNow(null);
		assertNull(file.description());
	}

	@Test
	@DisplayName("Should preserve file order by creation time (newest first)")
	void shouldPreserveFileOrderByCreationTime() throws IOException {
		// Recreate service with controllable time
		final AtomicReference<OffsetDateTime> testTime =
			new AtomicReference<>(OffsetDateTime.now());

		this.exportService.close();
		this.exportService = new ExportFileService(
			this.exportOptions,
			Mockito.mock(Scheduler.class),
			testTime::get
		);

		writeFile("first.txt", "A");
		testTime.set(testTime.get().plusSeconds(1));

		writeFile("second.txt", "A");
		testTime.set(testTime.get().plusSeconds(1));

		writeFile("third.txt", "A");

		final PaginatedList<FileForFetch> files =
			this.exportService.listFilesToFetch(1, 10, Set.of());

		assertEquals(3, files.getTotalRecordCount());
		// Newest first
		assertEquals("third.txt", files.getData().get(0).name());
		assertEquals("second.txt", files.getData().get(1).name());
		assertEquals("first.txt", files.getData().get(2).name());
	}

	// ==================== Helper Methods ====================

	@Nullable
	private FileForFetch writeFile(@Nonnull String fileName, @Nullable String withOrigin) throws IOException {
		final ExportFileHandle exportFileHandle = this.exportService.storeFile(
			fileName,
			"With description ...",
			"text/plain",
			withOrigin
		);
		try (final OutputStream outputStream = exportFileHandle.outputStream()) {
			outputStream.write("testFileContent".getBytes());
		}
		return exportFileHandle.fileForFetchFuture().getNow(null);
	}

	@Nullable
	private FileForFetch writeFileWithContent(
		@Nonnull String fileName,
		@Nullable String origin,
		@Nonnull byte[] content
	) throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			fileName, "desc", "text/plain", origin);
		try (OutputStream os = handle.outputStream()) {
			os.write(content);
		}
		return handle.fileForFetchFuture().getNow(null);
	}

	/**
	 * Creates a symbolic link and verifies that its modification time can be set independently of its target.
	 * Skips the test when the file system cannot provide those capabilities.
	 *
	 * @param link path of the new link
	 * @param target path to which the link points
	 * @param lastModified modification time of the link itself
	 */
	private static void createSymbolicLink(
		@Nonnull Path link, @Nonnull Path target, @Nonnull FileTime lastModified
	) {
		try {
			Files.createSymbolicLink(link, target);
			final FileTime originalTargetTime = Files.getLastModifiedTime(target);
			final BasicFileAttributeView linkAttributes =
				Files.getFileAttributeView(link, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
			assumeTrue(linkAttributes != null, "The link has no no-follow basic attribute view");
			linkAttributes.setTimes(lastModified, null, null);
			final FileTime linkTime = Files.getLastModifiedTime(link, LinkOption.NOFOLLOW_LINKS);
			final FileTime targetTime = Files.getLastModifiedTime(target);
			assumeTrue(
				lastModified.equals(linkTime) && originalTargetTime.equals(targetTime) && !linkTime.equals(targetTime),
				"The link must have the requested modification time and leave its target's time unchanged"
			);
		} catch (UnsupportedOperationException | IOException e) {
			assumeTrue(false, "Cannot set and verify a symbolic link's own modification time: " + e.getMessage());
		}
	}

}
