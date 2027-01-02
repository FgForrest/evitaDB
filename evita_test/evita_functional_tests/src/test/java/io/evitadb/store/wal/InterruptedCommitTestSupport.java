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

package io.evitadb.store.wal;

import io.evitadb.utils.FileUtils;

import javax.annotation.Nonnull;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.Stream;

import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.WAL_FILE_SUFFIX;

/**
 * Leaves the storage of a stopped engine in the state a process killed while it was appending a transaction to a
 * write-ahead log leaves it in: everything written before the append is complete, and the log ends somewhere inside
 * the appended transaction.
 *
 * The transaction is a real one. It is committed by an engine running over a copy of the storage, and the log files
 * of that copy are then carried over, the newest one only up to a point inside what the commit added to it. When the
 * append had to rotate the log first, the finished file and the new one come out exactly as the rotation wrote them.
 * Nothing else is taken from the copy, because an interrupted commit has published nothing.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class InterruptedCommitTestSupport {
	/**
	 * Name of the file an engine locks its folders with - held by a running engine, so it is never copied.
	 */
	private static final String LOCK_FILE_NAME = ".lock";

	private InterruptedCommitTestSupport() {
	}

	/**
	 * Copies the storage of a stopped engine, so that another engine can be started over the copy.
	 *
	 * @param storage the storage folder of the stopped engine
	 * @param copy    the folder to create the copy in, replaced when it exists
	 * @throws IOException when a file cannot be copied
	 */
	public static void copyStorage(@Nonnull Path storage, @Nonnull Path copy) throws IOException {
		if (Files.exists(copy)) {
			FileUtils.deleteDirectory(copy);
		}
		try (final Stream<Path> paths = Files.walk(storage)) {
			for (final Path path : paths.toList()) {
				final Path target = copy.resolve(storage.relativize(path).toString());
				if (Files.isDirectory(path)) {
					Files.createDirectories(target);
				} else if (!LOCK_FILE_NAME.equals(path.getFileName().toString())) {
					Files.copy(path, target);
				}
			}
		}
	}

	/**
	 * Carries the log files written by the copy over to the original, cutting the newest one inside the transaction
	 * the copy appended to it.
	 *
	 * @param committedFolder folder with the log files after the whole commit, taken from the copy
	 * @param crashedFolder   the same folder of the original storage, whose commit is to look interrupted
	 * @param cutPoint        how much of the transaction reached the file
	 * @throws IOException when a log file cannot be read or written
	 */
	public static void interruptCommit(
		@Nonnull Path committedFolder, @Nonnull Path crashedFolder, @Nonnull CutPoint cutPoint
	) throws IOException {
		final File[] walFiles = committedFolder.toFile().listFiles((dir, name) -> name.endsWith(WAL_FILE_SUFFIX));
		if (walFiles == null || walFiles.length == 0) {
			throw new IllegalStateException("The commit wrote no log file to `" + committedFolder + "`!");
		}
		Arrays.sort(
			walFiles,
			Comparator.comparingInt(file -> AbstractMutationLog.getIndexFromWalFileName(file.getName()))
		);
		for (int i = 0; i < walFiles.length - 1; i++) {
			Files.write(crashedFolder.resolve(walFiles[i].getName()), Files.readAllBytes(walFiles[i].toPath()));
		}
		final byte[] newestContent = Files.readAllBytes(walFiles[walFiles.length - 1].toPath());
		final Path crashedFile = crashedFolder.resolve(walFiles[walFiles.length - 1].getName());
		// a file the commit had to create starts with the checksum header, written before the transaction
		final int appendStart = Files.exists(crashedFile) ?
			Math.toIntExact(Files.size(crashedFile)) : AbstractMutationLog.CUMULATIVE_CRC32_SIZE;
		final int appendedBytes = newestContent.length - appendStart;
		if (appendedBytes <= 0) {
			throw new IllegalStateException("The commit appended nothing to `" + crashedFile.getFileName() + "`!");
		}
		Files.write(
			crashedFile, Arrays.copyOf(newestContent, appendStart + cutPoint.getSurvivingByteCount(appendedBytes))
		);
	}

	/**
	 * The place inside an appended transaction the log ends at. A transaction is written as the length of what
	 * follows, the record describing the transaction, its mutations, and a checksum.
	 */
	public enum CutPoint {
		/**
		 * Two of the four bytes of the length.
		 */
		INSIDE_LENGTH,
		/**
		 * The length and nothing of what it announces.
		 */
		BEHIND_LENGTH,
		/**
		 * The length and the first half of the record describing the transaction.
		 */
		INSIDE_TRANSACTION_RECORD,
		/**
		 * The record describing the transaction and a part of the mutations.
		 */
		INSIDE_MUTATIONS,
		/**
		 * Everything except for the checksum.
		 */
		BEFORE_CHECKSUM;

		/**
		 * Computes how many bytes of the transaction are left in the file.
		 *
		 * @param transactionBytes the number of bytes the whole transaction takes in the file
		 * @return the number of bytes that reached the file
		 */
		private int getSurvivingByteCount(int transactionBytes) {
			return switch (this) {
				case INSIDE_LENGTH -> AbstractMutationLog.TRANSACTION_PREFIX_SIZE / 2;
				case BEHIND_LENGTH -> AbstractMutationLog.TRANSACTION_PREFIX_SIZE;
				case INSIDE_TRANSACTION_RECORD ->
					AbstractMutationLog.TRANSACTION_PREFIX_SIZE + AbstractMutationLog.TRANSACTION_MUTATION_SIZE / 2;
				case INSIDE_MUTATIONS -> transactionBytes * 3 / 4;
				case BEFORE_CHECKSUM -> transactionBytes - AbstractMutationLog.CUMULATIVE_CRC32_SIZE;
			};
		}
	}

}
