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
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * FileUtils contains various utility methods for work with file system.
 *
 * We know these functions are available in Apache Commons, but we try to keep our transitive dependencies as low as
 * possible, so we rather went through duplication of the code.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class FileUtils {
	private static final Path[] EMPTY_PATHS = new Path[0];
	private static final Pattern WHITESPACE_FILE_NAME_CHARACTERS_PATTERN = Pattern.compile("\\s+");
	private static final Pattern UNSUPPORTED_FILE_NAME_CHARACTERS_PATTERN = Pattern.compile("[+<>:\"/\\\\|?*]+");
	private static final Pattern COLLAPSE_PATTERN = Pattern.compile("[_-]{2,}");
	/**
	 * Windows cannot open a directory as a file channel, so a directory cannot be synced there - see
	 * {@link #syncDirectory(Path)}.
	 */
	private static final boolean DIRECTORY_SYNC_UNSUPPORTED = System.getProperty("os.name", "")
		.toLowerCase(Locale.ROOT)
		.startsWith("windows");

	/**
	 * Returns list of folders in Evita directory. Each folder is considered to be Evita catalog - name of the folder
	 * must be the name of catalog itself.
	 */
	@Nonnull
	public static Path[] listDirectories(@Nonnull Path directory) {
		if (directory.toFile().exists()) {
			try (final DirectoryStream<Path> dirStream = Files.newDirectoryStream(directory, entry -> entry.toFile().isDirectory())) {
				return StreamSupport.stream(dirStream.spliterator(), false).toArray(Path[]::new);
			} catch (IOException ex) {
				throw new UnexpectedIOException(
					"Failed to read directory: " + directory,
					"Failed to read directory!", ex
				);
			}
		} else {
			return EMPTY_PATHS;
		}
	}

	/**
	 * Method deletes directory along with its contents.
	 *
	 * A symbolic link encountered anywhere in the tree is **removed as a link and never traversed**. The walk
	 * runs without {@link java.nio.file.FileVisitOption#FOLLOW_LINKS}, so a link is handed to `visitFile` and
	 * deleting it unlinks it rather than emptying whatever it points at.
	 *
	 * evitaDB does not expect symbolic links inside its data folder at all — which is precisely why one turning
	 * up must not be followed. An unexpected link is an anomaly, and letting an anomaly steer a recursive delete
	 * outside the directory being removed is the worst available response to one: the damage lands on data this
	 * method was never pointed at, and none of it is recoverable.
	 */
	public static void deleteDirectory(@Nonnull Path directory) {
		// The walk is attempted rather than guarded by an existence check, because `Files.exists` answers FALSE
		// both for "not there" and for "cannot tell" - it swallows the IOException. A directory whose attributes
		// are unreadable (a Windows ACL, a POSIX parent without execute) would therefore have been reported as
		// already gone, and callers treat a normal return as proof the data is drained: the boot cleaner counts
		// it as reclaimed and a retired-folder tombstone is discharged, leaving the contents on disk with
		// nothing left referring to them. Letting the walk raise the real error keeps that distinction.
		try {
			Files.walkFileTree(directory, new SimpleFileVisitor<>() {

				@Nonnull
				@Override
				public FileVisitResult visitFile(
					@Nonnull Path file, @Nonnull BasicFileAttributes attributes
				) throws IOException {
					// symbolic links arrive here rather than in preVisitDirectory, so this unlinks them
					Files.delete(file);
					return FileVisitResult.CONTINUE;
				}

				@Nonnull
				@Override
				public FileVisitResult postVisitDirectory(
					@Nonnull Path visited, @Nullable IOException failure
				) throws IOException {
					if (failure != null) {
						throw failure;
					}
					Files.delete(visited);
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (NoSuchFileException ex) {
			// Deleting what is not there is the one success this method may report without having done
			// anything - and it is the *only* IOException that means that. `walkFileTree` hands a failure on the
			// start path to `SimpleFileVisitor#visitFileFailed`, which rethrows, so an unreadable directory
			// arrives here as `AccessDeniedException` and is reported below rather than mistaken for a delete.
		} catch (IOException ex) {
			throw new UnexpectedIOException(
				"Failed to delete directory: " + directory,
				"Failed to delete directory!", ex
			);
		}
	}

	/**
	 * Renames source folder to target folder including all subfolders and files within.
	 *
	 * @param source the source folder path to rename
	 * @param target the target folder path
	 * @throws UnexpectedIOException if an I/O error occurs during the renaming process
	 */
	public static void renameFolder(@Nonnull Path source, @Nonnull Path target) throws UnexpectedIOException {
		if (!Files.exists(source)) {
			throw new UnexpectedIOException("Source path does not exist: " + source);
		}

		// Copy recursively from source to target
		try (final Stream<Path> fileWalker = Files.walk(source)) {
			fileWalker
				.forEach(path -> {
					try {
						final Path relativePath = source.relativize(path);
						final Path targetPath = target.resolve(relativePath);

						if (Files.isDirectory(path)) {
							Files.createDirectories(targetPath);
						} else {
							Files.copy(path, targetPath, StandardCopyOption.REPLACE_EXISTING);
						}
					} catch (IOException e) {
						throw new UnexpectedIOException(
							"Failed to copy file: " + path,
							"Failed to copy file!", e
						);
					}
				});
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to walk through source directory: " + source,
				"Failed to walk through source directory!",
				e
			);
		}

		// Delete the original source folder recursively
		deleteDirectory(source);
	}


	/**
	 * Replaces the target file with the source file in a single atomic rename, so that a reader - and a restart
	 * after a crash - finds either the complete old target or the complete new one, never a gap and never a partial
	 * copy.
	 *
	 * There is deliberately no non-atomic fallback. When the file system cannot rename the source onto the target
	 * atomically - typically because the two lie on different file stores - the non-atomic move the JDK offers
	 * instead deletes the target first and then copies the source over it, without syncing the copy. That leaves no
	 * target at all while it runs, and none whatsoever when the copy fails half-way. Refusing keeps the old target in
	 * place instead, which is why callers must stage the source next to the target, in the same directory.
	 *
	 * The rename is atomic, but not by itself durable: it is certain to have reached the device only once the
	 * directory holding the target is synced, which a caller that needs the replacement to survive a power loss does
	 * with {@link #syncDirectory(Path)} afterwards.
	 *
	 * @param sourceFile the path of the file that replaces the target, staged in the target's directory
	 * @param targetFile the path of the file to be replaced
	 * @throws UnexpectedIOException if the file system cannot replace the target atomically (the target is left
	 *                               untouched then) or the rename fails
	 */
	public static void rewriteTargetFileAtomically(
		@Nonnull Path sourceFile,
		@Nonnull Path targetFile
	) {
		try {
			Files.move(
				sourceFile, targetFile,
				StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE
			);
		} catch (AtomicMoveNotSupportedException e) {
			throw new UnexpectedIOException(
				"Cannot replace `" + targetFile + "` with `" + sourceFile + "` in a single atomic rename - the two " +
					"most likely lie on different file stores. The target was left untouched.",
				"Cannot replace the file in a single atomic rename!",
				e
			);
		} catch (Exception e) {
			throw new UnexpectedIOException(
				"Failed to move temporary bootstrap file to the original location!",
				"Failed to move temporary bootstrap file!",
				e
			);
		}
	}

	/**
	 * Makes the entries of the passed directory durable on the storage device: files created in it, renamed into
	 * or out of it, or deleted from it.
	 *
	 * Syncing a file makes its *contents* durable, but not the directory entry that names it. Until the directory
	 * itself is synced, a power loss may undo a rename that has long returned, leaving the old file under the name -
	 * or, for a file created in place, no file at all. On POSIX systems the directory is synced by forcing a
	 * descriptor opened on it.
	 *
	 * Windows cannot open a directory as a file channel, and the JDK offers no other way to sync one there, so on
	 * Windows the call does nothing and the durability of the entries is left to the file system. Everywhere else
	 * a directory that cannot be opened or forced is reported rather than skipped: a device that refuses the sync
	 * gives no assurance that it has stored the entries either.
	 *
	 * @param directory the directory whose entries are to be made durable
	 * @throws UnexpectedIOException if the directory cannot be opened or forced
	 */
	public static void syncDirectory(@Nonnull Path directory) {
		if (DIRECTORY_SYNC_UNSUPPORTED) {
			return;
		}
		try (final FileChannel directoryChannel = FileChannel.open(directory, StandardOpenOption.READ)) {
			directoryChannel.force(true);
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to sync directory `" + directory + "`!",
				"Failed to sync directory!",
				e
			);
		}
	}

	/**
	 * Deletes the specified folder if it is empty. Returns normally if the folder is missing or non-empty,
	 * including when it disappears or gains an entry during cleanup.
	 *
	 * @param parentDirectory The path to the parent directory.
	 * @throws UnexpectedIOException If another I/O error occurs while listing or deleting the folder.
	 */
	public static void deleteFolderIfEmpty(@Nonnull Path parentDirectory) {
		try {
			if (parentDirectory.toFile().exists()) {
				try (final Stream<Path> fileStream = Files.list(parentDirectory)) {
					if (fileStream.findFirst().isEmpty()) {
						Files.delete(parentDirectory);
					}
				}
			}
		} catch (NoSuchFileException | DirectoryNotEmptyException ignored) {
			// The folder disappeared or gained an entry during cleanup.
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Cannot delete empty folder: " + parentDirectory,
				"Cannot delete empty folder!",
				e
			);
		}
	}

	/**
	 * Deletes the specified file.
	 *
	 * @param file The path to the file to be deleted.
	 * @throws UnexpectedIOException If an I/O error occurs during file deletion.
	 */
	public static void deleteFileIfExists(@Nonnull Path file) {
		try {
			Files.deleteIfExists(file);
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Cannot delete file: " + file,
				"Cannot delete file!",
				e
			);
		}
	}

	/**
	 * Returns the number of bytes the regular files in the specified directory and all its subdirectories occupy.
	 *
	 * The directory itself may be a symbolic link and is then measured at its target, because that is the folder
	 * the caller names. A symbolic link inside it is never followed: a link to a directory is not entered and a link
	 * to a file is not counted at its target's size, so the result is what the directory itself holds. An entry
	 * deleted while the walk runs no longer occupies space and is skipped instead of failing the walk.
	 *
	 * A directory that does not exist occupies no space and therefore reports zero. This is a legitimate outcome
	 * for every caller: the reporting and metrics consumers only need a byte count, and a size trim has nothing to
	 * trim in a folder that is not there. The absence of a catalog folder itself is signalled through other,
	 * dedicated channels (`CatalogState#MISSING` and the `unusable` flag of `CatalogStatistics`, the transitional
	 * catalog states for folders that are not created yet or are already deleted), so short-circuiting here hides
	 * nothing. A directory that cannot be looked at is reported as a failure, not as an empty one - `Files.exists`
	 * answers FALSE for both, which is why this method never asks it.
	 *
	 * @param directory the directory to measure
	 * @return bytes occupied by the regular files under the directory, zero when the directory does not exist
	 * @throws UnexpectedIOException when an entry that exists cannot be read
	 */
	public static long getDirectorySize(@Nonnull Path directory) {
		try {
			final Path resolvedDirectory;
			try {
				// a link the caller names is followed here, because the walk below follows no link at all
				resolvedDirectory = directory.toRealPath();
			} catch (NoSuchFileException e) {
				return 0L;
			}
			final RegularFileSizeVisitor visitor = new RegularFileSizeVisitor();
			Files.walkFileTree(resolvedDirectory, visitor);
			return visitor.getSize();
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to calculate size of directory: " + directory,
				"Failed to calculate size of directory!", e
			);
		}
	}

	/**
	 * Returns the extension of the file.
	 *
	 * @param fileName The name of the file.
	 * @return The extension of the file.
	 */
	@Nonnull
	public static Optional<String> getFileExtension(@Nonnull String fileName) {
		final int i = fileName.lastIndexOf('.') + 1;
		return i > 0 ? Optional.of(fileName.substring(i)).filter(it -> !it.isBlank()) : Optional.empty();
	}

	/**
	 * Returns the file name without its extension.
	 *
	 * @param name the full name of the file, including its extension
	 * @return the name of the file without the extension
	 */
	@Nonnull
	public static String getFileNameWithoutExtension(@Nonnull String name) {
		final int i = name.lastIndexOf('.');
		return i > 0 ? name.substring(0, i) : name;
	}

	/**
	 * Converts name with potentially unsupported characters to a name that is supported by all file systems.
	 *
	 * @param name The name to convert.
	 * @return The name with unsupported characters replaced by a dash.
	 */
	@Nonnull
	public static String convertToSupportedName(@Nonnull String name) {
		return Arrays.stream(
				name.split("\\.", 2)
			)
			.map(String::trim)
			.map(it -> WHITESPACE_FILE_NAME_CHARACTERS_PATTERN.matcher(it).replaceAll("_"))
			.map(it -> UNSUPPORTED_FILE_NAME_CHARACTERS_PATTERN.matcher(it).replaceAll("-"))
			.map(it -> COLLAPSE_PATTERN.matcher(it).replaceAll("-"))
			.collect(Collectors.joining("."));
	}

	/**
	 * Compresses the contents of the given directory and writes the compressed data
	 * to the provided output stream. The method ensures that all files and subdirectories
	 * in the specified directory are included in the compressed output.
	 *
	 * @param directory    The path of the directory to be compressed. This must not be null.
	 * @param outputStream The output stream where the compressed data will be written. This must not be null.
	 */
	public static void compressDirectory(
		@Nonnull Path directory,
		@Nonnull OutputStream outputStream
	) {
		try (
			final ZipOutputStream zipOutputStream = new ZipOutputStream(new BufferedOutputStream(outputStream, 8192));
			final Stream<Path> streamWalker = Files.walk(directory);
		) {
			streamWalker
				.forEach(path -> {
					try {
						var zipFilePath = directory.relativize(path).toString();
						if (Files.isDirectory(path)) {
							if (!zipFilePath.isEmpty()) {
								zipOutputStream.putNextEntry(new ZipEntry(zipFilePath + "/"));
								zipOutputStream.closeEntry();
							}
						} else {
							zipOutputStream.putNextEntry(new ZipEntry(zipFilePath));
							Files.copy(path, zipOutputStream);
							zipOutputStream.closeEntry();
						}
					} catch (IOException e) {
						throw new UnexpectedIOException(
							"Failed to compress directory: " + directory,
							"Failed to compress directory!", e
						);
					}
				});
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to open or write to the output stream during directory compression.",
				"Failed to compress directory!", e
			);
		}
	}

	/**
	 * Sums the sizes of the regular files a walk visits. The walk follows no symbolic links, so a link reaches
	 * {@link #visitFile(Path, BasicFileAttributes)} with its own attributes and adds nothing.
	 */
	private static final class RegularFileSizeVisitor extends SimpleFileVisitor<Path> {
		/**
		 * Bytes of the regular files visited so far.
		 */
		private long size;

		/**
		 * Adds the size of a regular file; a symbolic link or another special file adds nothing.
		 *
		 * @param file       the visited entry
		 * @param attributes the entry's own attributes, read without following links
		 * @return {@link FileVisitResult#CONTINUE}, so that the walk goes on
		 */
		@Nonnull
		@Override
		public FileVisitResult visitFile(@Nonnull Path file, @Nonnull BasicFileAttributes attributes) {
			if (attributes.isRegularFile()) {
				this.size += attributes.size();
			}
			return FileVisitResult.CONTINUE;
		}

		/**
		 * Skips an entry deleted after its directory was listed, because it no longer occupies space, and fails the
		 * walk on any other error.
		 *
		 * @param file    the entry that could not be visited
		 * @param failure the error the walk met on it
		 * @return {@link FileVisitResult#CONTINUE} when the entry no longer exists
		 * @throws IOException the failure itself when it has any other cause
		 */
		@Nonnull
		@Override
		public FileVisitResult visitFileFailed(@Nonnull Path file, @Nonnull IOException failure) throws IOException {
			if (failure instanceof NoSuchFileException) {
				return FileVisitResult.CONTINUE;
			}
			throw failure;
		}

		/**
		 * Returns the bytes counted by the walk.
		 *
		 * @return bytes of the regular files visited so far
		 */
		long getSize() {
			return this.size;
		}
	}

}
