/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.utils;

import io.evitadb.exception.UnexpectedIOException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.DATA_TYPE;

/**
 * Test verifies behaviour of {@link FileUtils}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@DisplayName("FileUtils contract tests")
@Tag(ENGINE)
@Tag(DATA_TYPE)
class FileUtilsTest {
	private final Path tmpFolder = Path.of(System.getProperty("java.io.tmpdir") + File.separator);
	private Path directoryTest;

	@BeforeEach
	void setUp() {
		this.directoryTest = this.tmpFolder.resolve("directoryTest");
		this.directoryTest.toFile().mkdirs();
	}

	@AfterEach
	void tearDown() throws IOException {
		FileUtils.deleteDirectory(this.directoryTest);
	}

	@Nested
	@DisplayName("Deleting a directory")
	class DeletingADirectory {

		@Test
		@DisplayName("Reports success for a directory that was never there")
		void shouldSucceedWhenTheDirectoryDoesNotExist() {
			// The one case where returning without deleting anything is honest, and the reason the walk
			// suppresses `NoSuchFileException` specifically rather than guarding on an existence check.
			assertDoesNotThrow(
				() -> FileUtils.deleteDirectory(FileUtilsTest.this.directoryTest.resolve("neverExisted"))
			);
		}

		@Test
		@DisplayName("Refuses to report a directory it could not even look at as deleted")
		void shouldFailWhenTheDirectoryCannotBeRead() throws IOException {
			// `Files.exists` answers FALSE both for "not there" and for "cannot tell" - it swallows the
			// IOException - so guarding the walk with it made an unreadable directory indistinguishable from an
			// absent one. Callers read a normal return as proof the data is drained: the boot cleaner counts the
			// folder as reclaimed and a retired-folder tombstone is discharged, leaving the contents on disk
			// with nothing left referring to them. The delete must fail loudly instead.
			final Path unreadable = FileUtilsTest.this.directoryTest.resolve("unreadable");
			Files.createDirectories(unreadable.resolve("payload"));
			assumeTrue(
				Files.getFileStore(unreadable).supportsFileAttributeView(PosixFileAttributeView.class),
				"POSIX permissions are required to make a directory unreadable"
			);

			// the *parent* loses traversal, so resolving `unreadable` itself fails - which is what makes
			// `Files.exists` answer FALSE for a directory that is plainly still there
			Files.setPosixFilePermissions(
				FileUtilsTest.this.directoryTest, PosixFilePermissions.fromString("rw-------")
			);
			try {
				assumeFalse(
					Files.exists(unreadable), "running as root - permissions do not restrict traversal"
				);

				assertThrows(UnexpectedIOException.class, () -> FileUtils.deleteDirectory(unreadable));
			} finally {
				// restore traversal so the fixture can be cleaned up
				Files.setPosixFilePermissions(
					FileUtilsTest.this.directoryTest, PosixFilePermissions.fromString("rwx------")
				);
			}
		}

	}

	@Nested
	@DisplayName("Directory operations tests")
	class DirectoryOperationsTests {

		@Test
		@DisplayName("Should list directories")
		void shouldListDirectories() throws IOException {
			org.apache.commons.io.FileUtils.deleteDirectory(FileUtilsTest.this.directoryTest.toFile());

			assertTrue(FileUtilsTest.this.directoryTest.toFile().mkdirs());
			assertTrue(FileUtilsTest.this.directoryTest.resolve("A").toFile().mkdirs());
			assertTrue(FileUtilsTest.this.directoryTest.resolve("B").toFile().mkdirs());
			assertTrue(FileUtilsTest.this.directoryTest.resolve("C").toFile().mkdirs());

			final Path[] paths = FileUtils.listDirectories(FileUtilsTest.this.directoryTest);
			assertEquals(3, paths.length);

			assertArrayEquals(
				new String[]{"A", "B", "C"},
				Arrays.stream(paths).map(Path::toFile).map(File::getName).sorted().toArray(String[]::new)
			);

			org.apache.commons.io.FileUtils.deleteDirectory(FileUtilsTest.this.directoryTest.toFile());
		}

		@Test
		@DisplayName("Should rename folder successfully")
		void shouldRenameFolderSuccessfully() throws IOException {
			Path sourceDir = FileUtilsTest.this.directoryTest.resolve("sourceDir");
			Path targetDir = FileUtilsTest.this.directoryTest.resolve("targetDir");

			Files.createDirectory(sourceDir);
			Files.write(sourceDir.resolve("file1.txt"), "File 1 content".getBytes());
			Files.createDirectory(sourceDir.resolve("subDir"));
			Files.write(sourceDir.resolve("subDir").resolve("file2.txt"), "File 2 content".getBytes());

			assertTrue(Files.exists(sourceDir));
			assertFalse(Files.exists(targetDir));

			FileUtils.renameFolder(sourceDir, targetDir);

			assertFalse(Files.exists(sourceDir));
			assertTrue(Files.exists(targetDir));
			assertTrue(Files.exists(targetDir.resolve("file1.txt")));
			assertTrue(Files.exists(targetDir.resolve("subDir").resolve("file2.txt")));
		}

		@Test
		@DisplayName("Should throw exception when source does not exist")
		void shouldThrowExceptionWhenSourceDoesNotExist() {
			Path nonExistentSource = FileUtilsTest.this.directoryTest.resolve("nonExistentSource");
			Path targetDir = FileUtilsTest.this.directoryTest.resolve("targetDir");

			assertFalse(Files.exists(nonExistentSource));

			assertThrows(UnexpectedIOException.class, () -> FileUtils.renameFolder(nonExistentSource, targetDir));

			assertFalse(Files.exists(targetDir));
		}

		@Test
		@DisplayName("Should rename folder with nested structure successfully")
		void shouldRenameFolderWithNestedStructureSuccessfully() throws IOException {
			Path sourceDir = FileUtilsTest.this.directoryTest.resolve("nestedSource");
			Path targetDir = FileUtilsTest.this.directoryTest.resolve("nestedTarget");

			Files.createDirectory(sourceDir);
			Files.createDirectory(sourceDir.resolve("nested1"));
			Files.createDirectory(sourceDir.resolve("nested1").resolve("nested2"));
			Files.write(
				sourceDir.resolve("nested1").resolve("nested2").resolve("file.txt"), "Nested file content".getBytes());

			assertTrue(Files.exists(sourceDir));

			FileUtils.renameFolder(sourceDir, targetDir);

			assertFalse(Files.exists(sourceDir));
			assertTrue(Files.exists(targetDir));
			assertTrue(Files.exists(targetDir.resolve("nested1").resolve("nested2").resolve("file.txt")));
		}
	}

	@Nested
	@DisplayName("File size tests")
	class FileSizeTests {

		@Test
		@DisplayName("Should calculate directory size including subdirectories")
		void shouldCalculateDirectorySizeIncludingSubdirectories() throws IOException {
			Path file1 = FileUtilsTest.this.directoryTest.resolve("file1.txt");
			Files.write(file1, "Hello".getBytes(), StandardOpenOption.CREATE);

			Path file2 = FileUtilsTest.this.directoryTest.resolve("file2.txt");
			Files.write(file2, "World".getBytes(), StandardOpenOption.CREATE);

			Path subDir = FileUtilsTest.this.directoryTest.resolve("subdir");
			Files.createDirectory(subDir);
			Path file3 = subDir.resolve("file3.txt");
			Files.write(file3, "Hello, Subdirectory".getBytes(), StandardOpenOption.CREATE);

			long expectedSize = Files.size(file1) + Files.size(file2) + Files.size(file3);

			long actualSize = FileUtils.getDirectorySize(FileUtilsTest.this.directoryTest);

			assertEquals(expectedSize, actualSize);
		}

		@Test
		@DisplayName("Should not count a linked file at its target's size")
		void shouldNotCountLinkedFileAtItsTargetSize() throws IOException {
			final Path file = Files.write(FileUtilsTest.this.directoryTest.resolve("file.txt"), "Hello".getBytes());
			final Path outside = createOutsideDirectory();
			try {
				final Path target = Files.write(outside.resolve("large.bin"), new byte[2000]);
				createSymbolicLinkOrSkip(FileUtilsTest.this.directoryTest.resolve("link.bin"), target);

				assertEquals(Files.size(file), FileUtils.getDirectorySize(FileUtilsTest.this.directoryTest));
			} finally {
				FileUtils.deleteDirectory(outside);
			}
		}

		@Test
		@DisplayName("Should not enter a linked directory")
		void shouldNotEnterLinkedDirectory() throws IOException {
			final Path file = Files.write(FileUtilsTest.this.directoryTest.resolve("file.txt"), "Hello".getBytes());
			final Path outside = createOutsideDirectory();
			try {
				Files.write(outside.resolve("large.bin"), new byte[2000]);
				createSymbolicLinkOrSkip(FileUtilsTest.this.directoryTest.resolve("directory-link"), outside);

				assertEquals(Files.size(file), FileUtils.getDirectorySize(FileUtilsTest.this.directoryTest));
			} finally {
				FileUtils.deleteDirectory(outside);
			}
		}

		@Test
		@DisplayName("Should measure a directory named through a link at its target")
		void shouldMeasureDirectoryNamedThroughLinkAtItsTarget() throws IOException {
			final Path file = Files.write(FileUtilsTest.this.directoryTest.resolve("file.txt"), "Hello".getBytes());
			final Path outside = createOutsideDirectory();
			try {
				final Path link = outside.resolve("directory-link");
				createSymbolicLinkOrSkip(link, FileUtilsTest.this.directoryTest);

				assertEquals(Files.size(file), FileUtils.getDirectorySize(link));
			} finally {
				FileUtils.deleteDirectory(outside);
			}
		}

		@Test
		@DisplayName("Should report zero for a directory that does not exist")
		void shouldReportZeroForDirectoryThatDoesNotExist() {
			assertEquals(0L, FileUtils.getDirectorySize(FileUtilsTest.this.directoryTest.resolve("neverExisted")));
		}

		@Test
		@DisplayName("Refuses to report a directory it could not even look at as empty")
		void shouldFailWhenTheMeasuredDirectoryCannotBeRead() throws IOException {
			// `Files.exists` answers FALSE both for "not there" and for "cannot tell", so a directory hidden behind
			// a parent without traversal must fail the measurement instead of reading as an empty one
			final Path unreadable = FileUtilsTest.this.directoryTest.resolve("unreadable");
			Files.createDirectories(unreadable);
			Files.write(unreadable.resolve("payload.txt"), "Hello".getBytes());
			assumeTrue(
				Files.getFileStore(unreadable).supportsFileAttributeView(PosixFileAttributeView.class),
				"POSIX permissions are required to make a directory unreadable"
			);

			Files.setPosixFilePermissions(
				FileUtilsTest.this.directoryTest, PosixFilePermissions.fromString("rw-------")
			);
			try {
				assumeFalse(
					Files.exists(unreadable), "running as root - permissions do not restrict traversal"
				);

				assertThrows(UnexpectedIOException.class, () -> FileUtils.getDirectorySize(unreadable));
			} finally {
				// restore traversal so the fixture can be cleaned up
				Files.setPosixFilePermissions(
					FileUtilsTest.this.directoryTest, PosixFilePermissions.fromString("rwx------")
				);
			}
		}

		/**
		 * Creates an empty directory next to the test directory, for link targets that must lie outside it.
		 *
		 * @return the created directory
		 * @throws IOException when the directory cannot be created
		 */
		@Nonnull
		private Path createOutsideDirectory() throws IOException {
			final Path outside = FileUtilsTest.this.tmpFolder.resolve("directoryTestOutside");
			FileUtils.deleteDirectory(outside);
			return Files.createDirectories(outside);
		}

		/**
		 * Creates a symbolic link, or skips the test on a platform that does not let the test create one.
		 *
		 * @param link   the link to create
		 * @param target the entry the link points at
		 */
		private void createSymbolicLinkOrSkip(@Nonnull Path link, @Nonnull Path target) {
			try {
				Files.createSymbolicLink(link, target);
			} catch (UnsupportedOperationException | IOException e) {
				assumeTrue(false, "Cannot create a symbolic link: " + e.getMessage());
			}
		}
	}

	@Nested
	@DisplayName("File naming tests")
	class FileNamingTests {

		@Test
		@DisplayName("Should convert to safe file name")
		void shouldConvertToSafeFileName() {
			assertEquals("Abc-d784_2.z1p", FileUtils.convertToSupportedName("Abc   +-_ d784 2 .z1p"));
		}

		@Test
		@DisplayName("Should get file name without extension when input is valid")
		void shouldGetFileNameWithoutExtensionWhenInputIsValid() {
			String fileNameWithExtension = "testFile.txt";
			String expectedOutput = "testFile";

			String result = FileUtils.getFileNameWithoutExtension(fileNameWithExtension);

			assertEquals(expectedOutput, result);
		}

		@Test
		@DisplayName("Should get file name when there is no extension")
		void shouldGetFileNameWhenThereIsNoExtension() {
			String fileNameWithoutExtension = "testFile";
			String expectedOutput = "testFile";

			String result = FileUtils.getFileNameWithoutExtension(fileNameWithoutExtension);

			assertEquals(expectedOutput, result);
		}

		@Test
		@DisplayName("Should get file name until last period when there are multiple periods")
		void shouldGetFileNameUntilLastPeriodWhenThereAreMultiplePeriods() {
			String fileNameWithMultiplePeriods = "test.File.txt";
			String expectedOutput = "test.File";

			String result = FileUtils.getFileNameWithoutExtension(fileNameWithMultiplePeriods);

			assertEquals(expectedOutput, result);
		}
	}

	@Nested
	@DisplayName("Deletion tests")
	class DeletionTests {

		@Test
		@DisplayName("Should delete file if exists")
		void shouldDeleteFileIfExists() throws IOException {
			Path testFile = FileUtilsTest.this.directoryTest.resolve("testFile.txt");
			Files.write(testFile, "test content".getBytes(), StandardOpenOption.CREATE);

			assertTrue(testFile.toFile().exists());

			FileUtils.deleteFileIfExists(testFile);

			assertFalse(testFile.toFile().exists());
		}

		@Test
		@DisplayName("Should delete a symbolic link without following it out of the deleted tree")
		void shouldDeleteSymbolicLinkWithoutFollowingIt() throws IOException {
			// evitaDB does not expect symbolic links inside its data folder, which is exactly why one turning up
			// must not be followed: an anomaly steering a recursive delete outside the directory it was pointed
			// at destroys data nobody chose, and none of it is recoverable
			final Path outside = FileUtilsTest.this.directoryTest.getParent().resolve("outsideDeletionTest");
			FileUtils.deleteDirectory(outside);
			Files.createDirectories(outside);
			final Path treasure = Files.createFile(outside.resolve("treasure.dat"));

			final Path doomed = Files.createDirectories(
				FileUtilsTest.this.directoryTest.resolve("doomed")
			);
			try {
				Files.createSymbolicLink(doomed.resolve("escape"), outside);
			} catch (UnsupportedOperationException | FileSystemException ex) {
				assumeTrue(false, "symbolic links are not available on this platform: " + ex.getMessage());
			}

			try {
				FileUtils.deleteDirectory(doomed);

				assertFalse(doomed.toFile().exists(), "The directory that was pointed at must be gone!");
				assertTrue(Files.exists(treasure), "Data behind the link must never be touched!");
				assertTrue(Files.exists(outside), "The link target directory must survive!");
			} finally {
				FileUtils.deleteDirectory(outside);
			}
		}

		@Test
		@DisplayName("Should silently do nothing when the directory does not exist")
		void shouldDoNothingWhenDirectoryIsAbsent() {
			FileUtils.deleteDirectory(FileUtilsTest.this.directoryTest.resolve("neverExisted"));
		}
	}

	/**
	 * Covers {@link FileUtils#rewriteTargetFileAtomically(Path, Path)}, which replaces a file in one atomic rename or
	 * not at all.
	 */
	@Nested
	@DisplayName("Atomic file replacement")
	class AtomicFileReplacementTests {

		/**
		 * Checks that a source staged next to the target replaces it.
		 *
		 * @throws IOException when the files cannot be written or read
		 */
		@Test
		@DisplayName("Should replace the target with the source staged in the same directory")
		void shouldReplaceTargetWithSourceFromTheSameDirectory() throws IOException {
			final Path sourceFile = FileUtilsTest.this.directoryTest.resolve("target.txt.tmp");
			final Path targetFile = FileUtilsTest.this.directoryTest.resolve("target.txt");
			Files.writeString(sourceFile, "new content");
			Files.writeString(targetFile, "old content");

			FileUtils.rewriteTargetFileAtomically(sourceFile, targetFile);

			assertFalse(Files.exists(sourceFile));
			assertEquals("new content", Files.readString(targetFile));
		}

		/**
		 * Checks that a source on another file store - `/dev/shm`, when it is one - is refused, and that the refusal
		 * leaves both the target and the source as they were.
		 *
		 * @throws IOException when the files cannot be written or read
		 */
		@Test
		@DisplayName("Should refuse a source on another file store and leave the target untouched")
		void shouldRefuseSourceOnAnotherFileStoreAndLeaveTargetUntouched() throws IOException {
			final Path sharedMemory = Path.of("/dev/shm");
			assumeTrue(
				Files.isDirectory(sharedMemory) && Files.isWritable(sharedMemory),
				"`/dev/shm` must be a writable directory"
			);
			assumeFalse(
				Files.getFileStore(sharedMemory).equals(Files.getFileStore(FileUtilsTest.this.directoryTest)),
				"`/dev/shm` must lie on another file store than the test directory"
			);
			final Path sourceFile = Files.createTempFile(sharedMemory, "target.txt", ".tmp");
			try {
				final Path targetFile = FileUtilsTest.this.directoryTest.resolve("target.txt");
				Files.writeString(sourceFile, "new content");
				Files.writeString(targetFile, "old content");

				// a move across file stores deletes the target before it copies the source, and is no replacement in
				// one step - for a file that must never be missing, refusing is the only safe answer
				assertThrows(
					UnexpectedIOException.class, () -> FileUtils.rewriteTargetFileAtomically(sourceFile, targetFile)
				);
				assertEquals("old content", Files.readString(targetFile));
				assertTrue(Files.exists(sourceFile), "A refused replacement must not consume its source!");
			} finally {
				Files.deleteIfExists(sourceFile);
			}
		}

	}

	/**
	 * Covers {@link FileUtils#syncDirectory(Path)}, which makes the entries of a directory durable.
	 */
	@Nested
	@DisplayName("Directory sync")
	class DirectorySyncTests {

		/**
		 * Checks that a directory holding a freshly written entry syncs without an error.
		 *
		 * @throws IOException when the entry cannot be written
		 */
		@Test
		@DisplayName("Should sync an existing directory")
		void shouldSyncAnExistingDirectory() throws IOException {
			Files.writeString(FileUtilsTest.this.directoryTest.resolve("entry.txt"), "content");

			assertDoesNotThrow(() -> FileUtils.syncDirectory(FileUtilsTest.this.directoryTest));
		}

		/**
		 * Checks that a directory which cannot be opened - here one that does not exist - fails the sync instead of
		 * being skipped.
		 */
		@Test
		@DisplayName("Should report a directory it cannot open rather than skip the sync")
		void shouldReportDirectoryItCannotOpen() {
			// Windows cannot open any directory for a sync, so the call does nothing there by design
			assumeFalse(
				System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"),
				"directories are never synced on Windows"
			);
			final Path missingDirectory = FileUtilsTest.this.directoryTest.resolve("neverExisted");

			assertThrows(UnexpectedIOException.class, () -> FileUtils.syncDirectory(missingDirectory));
		}

	}

	@Nested
	@DisplayName("Compression tests")
	class CompressionTests {

		@Test
		@DisplayName("Should compress directory successfully")
		void shouldCompressDirectorySuccessfully() throws IOException {
			Path subDir = FileUtilsTest.this.directoryTest.resolve("subDir");
			Files.createDirectory(subDir);
			Path file1 = FileUtilsTest.this.directoryTest.resolve("file1.txt");
			Path file2 = subDir.resolve("file2.txt");
			Files.write(file1, "File1 Content".getBytes(), StandardOpenOption.CREATE);
			Files.write(file2, "File2 Content".getBytes(), StandardOpenOption.CREATE);

			Path zipFile = FileUtilsTest.this.tmpFolder.resolve("output.zip");

			try (OutputStream outputStream = Files.newOutputStream(zipFile)) {
				FileUtils.compressDirectory(FileUtilsTest.this.directoryTest, outputStream);
			}

			assertTrue(Files.exists(zipFile));
			try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zipFile))) {
				List<String> entryNames = new ArrayList<>();
				ZipEntry entry;
				while ((entry = zis.getNextEntry()) != null) {
					entryNames.add(entry.getName());
				}

				assertEquals(3, entryNames.size(), "Expected 3 entries in the ZIP file");
				assertTrue(entryNames.contains("file1.txt"), "ZIP should contain file1.txt");
				assertTrue(entryNames.contains("subDir/"), "ZIP should contain subDir/");
				assertTrue(entryNames.contains("subDir" + File.separatorChar + "file2.txt"), "ZIP should contain subDir/file2.txt");
			}
		}

		@Test
		@DisplayName("Should handle compression of empty directory")
		void shouldHandleCompressionOfEmptyDirectory() throws IOException {
			Path zipFile = FileUtilsTest.this.tmpFolder.resolve("output_empty.zip");

			try (OutputStream outputStream = Files.newOutputStream(zipFile)) {
				FileUtils.compressDirectory(FileUtilsTest.this.directoryTest, outputStream);
			}

			assertTrue(Files.exists(zipFile));
			try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zipFile))) {
				assertNull(zis.getNextEntry());
			}
		}

		@Test
		@DisplayName("Should throw exception when directory does not exist")
		void shouldThrowExceptionWhenDirectoryDoesNotExist() {
			Path nonExistentDirectory = FileUtilsTest.this.tmpFolder.resolve("nonExistentDir");
			Path zipFile = FileUtilsTest.this.tmpFolder.resolve("output_error.zip");

			try (OutputStream outputStream = Files.newOutputStream(zipFile)) {
				assertThrows(
					UnexpectedIOException.class, () -> FileUtils.compressDirectory(nonExistentDirectory, outputStream));
			} catch (IOException e) {
				fail("Unexpected error occurred: " + e.getMessage());
			}
		}
	}
}
