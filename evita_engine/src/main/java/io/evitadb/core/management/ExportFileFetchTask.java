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

import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.task.TaskStatus.TaskTrait;
import io.evitadb.core.executor.ClientRunnableTask;
import io.evitadb.core.executor.Interruptible;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.spi.export.ExportService;
import io.evitadb.utils.StringUtils;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Copies a file from the export storage into a uniquely named file in the work directory, where the restore step
 * that follows it can unpack it.
 *
 * It is the first step of a restore from a file already stored on the server
 * ({@link EvitaManagement#restoreCatalog(String, UUID)}). The copy used to run synchronously inside that call, so the
 * caller waited for the whole archive to be copied - seconds for a gigabyte on a local disk and longer on object
 * storage - and a request timeout of an external API cut the call off while the copy and the restore went on
 * running on the server. As a step of the restore task the copy is visible as the first phase of its progress and
 * can be stopped only by cancelling the task.
 *
 * ## Ownership of the local file
 *
 * The step creates the local file itself, as a managed temporary file of {@link FileManagementService}, and owns it
 * until the restore step consumes it. The restore step deletes the archive only on the path where it gets to open
 * it, so the file is released here on every other outcome:
 *
 * - a failed or interrupted copy deletes it in its own `finally` block,
 * - {@link #release()} - attached by the caller to the completion of the whole sequence - deletes it once the
 *   sequence ended, whatever the outcome, unless the copy is still running, in which case the copy deletes it as
 *   soon as it stops.
 *
 * Deleting from the completion of the sequence alone would not do: cancelling a
 * {@link io.evitadb.core.executor.SequentialTask} completes its future while the step in flight is still running,
 * and the file would disappear under a running copy.
 *
 * The local file name is a fresh UUID rather than the id of the export file, so concurrent restores of one export
 * file never share - and overwrite - a single local copy. The name carries
 * {@link FileManagementService#RESTORE_COPY_PREFIX}, by which copies left behind by a crash are swept on start.
 *
 * Writing the copy is file IO in the engine, which the storage boundary in `module-boundaries.md` permits only
 * because the work directory is not catalog storage.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@Slf4j
public class ExportFileFetchTask extends ClientRunnableTask<ExportFileFetchTask.ExportFileFetchSettings> {
	/**
	 * Size of the block copied between two interruption checks and progress updates.
	 */
	private static final int BLOCK_SIZE = 65_536;

	/**
	 * Export service the file is read from.
	 */
	private final ExportService exportService;
	/**
	 * Service owning the work directory the file is copied into.
	 */
	private final FileManagementService fileManagementService;
	/**
	 * Path of the local copy in the work directory. Known before the copy runs, so the restore step can be built
	 * against it, but the file itself is created only by {@link #copyToTargetFile()}.
	 */
	private final Path targetFile;
	/**
	 * Set while {@link #copyToTargetFile()} is running - the window in which only the copy itself may delete the file.
	 */
	private final AtomicBoolean copying = new AtomicBoolean();
	/**
	 * Set by {@link #release()} once the sequence this step belongs to has ended.
	 */
	private final AtomicBoolean released = new AtomicBoolean();

	/**
	 * Creates the step.
	 *
	 * @param catalogName           name of the catalog the restored archive is going to become
	 * @param fileId                id of the export file to copy
	 * @param totalSizeInBytes      size of the export file, used to report progress and to verify the copy
	 * @param targetFile            path of the local copy in the work directory of `fileManagementService`
	 * @param exportService         export service the file is read from
	 * @param fileManagementService service owning the work directory
	 */
	public ExportFileFetchTask(
		@Nonnull String catalogName,
		@Nonnull UUID fileId,
		long totalSizeInBytes,
		@Nonnull Path targetFile,
		@Nonnull ExportService exportService,
		@Nonnull FileManagementService fileManagementService
	) {
		super(
			catalogName,
			ExportFileFetchTask.class.getSimpleName(),
			"Fetch export file `" + fileId + "` for restoring catalog `" + catalogName + "`",
			new ExportFileFetchSettings(fileId, totalSizeInBytes),
			task -> ((ExportFileFetchTask) task).copyToTargetFile(),
			TaskTrait.CAN_BE_STARTED, TaskTrait.CAN_BE_CANCELLED
		);
		this.exportService = exportService;
		this.fileManagementService = fileManagementService;
		this.targetFile = targetFile;
	}

	/**
	 * Returns the path the file is copied to.
	 *
	 * @return path of the local copy in the work directory
	 */
	@Nonnull
	public Path getTargetFile() {
		return this.targetFile;
	}

	/**
	 * Signals that the sequence this step belongs to has ended and the local copy is no longer needed by anyone.
	 * Deletes the file unless the copy is still running - the copy then deletes it itself once it stops. Safe to
	 * call repeatedly; deleting a file the restore step has already consumed only drops its registration.
	 */
	public void release() {
		this.released.set(true);
		if (!this.copying.get()) {
			this.fileManagementService.purgeManagedTempFile(this.targetFile);
		}
	}

	/**
	 * Creates the local file and copies the export file into it, deleting the local file again unless the copy
	 * completed and the sequence still needs it.
	 */
	private void copyToTargetFile() {
		this.copying.set(true);
		boolean copied = false;
		try {
			final ExportFileFetchSettings settings = getStatus().settings();
			final Path localFile = this.fileManagementService.createManagedTempFile(
				this.targetFile.getFileName().toString()
			);
			final long bytesCopied = copy(settings.fileId(), localFile, settings.totalSizeInBytes());
			if (bytesCopied != settings.totalSizeInBytes()) {
				throw new UnexpectedIOException(
					"The export file `" + settings.fileId() + "` has " + bytesCopied + " bytes, but " +
						settings.totalSizeInBytes() + " bytes were expected!",
					"The export file has a different size than expected!"
				);
			}
			copied = true;
		} finally {
			this.copying.set(false);
			// a copy that did not finish leaves nothing the restore step could use; a sequence that ended while
			// the copy was running left the deletion to us (see #release)
			if (!copied || this.released.get()) {
				this.fileManagementService.purgeManagedTempFile(this.targetFile);
			}
		}
	}

	/**
	 * Copies the export file into the local file block by block, checking for interruption and reporting progress
	 * between the blocks. The JDK file streams are not interruptible, so the explicit checkpoints are what makes
	 * cancelling the task stop the copy.
	 *
	 * @param fileId           id of the export file
	 * @param localFile        local file to copy into
	 * @param totalSizeInBytes expected size of the file, used to compute progress
	 * @return number of bytes copied
	 */
	private long copy(@Nonnull UUID fileId, @Nonnull Path localFile, long totalSizeInBytes) {
		try (
			final InputStream inputStream = this.exportService.fetchFile(fileId);
			final OutputStream outputStream = Files.newOutputStream(localFile, StandardOpenOption.TRUNCATE_EXISTING)
		) {
			final byte[] buffer = new byte[BLOCK_SIZE];
			long bytesCopied = 0;
			int bytesRead;
			while ((bytesRead = inputStream.read(buffer)) != -1) {
				bytesCopied += copyBlock(outputStream, buffer, bytesRead, bytesCopied, totalSizeInBytes);
			}
			return bytesCopied;
		} catch (FileForFetchNotFoundException e) {
			throw e;
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to copy the export file `" + fileId + "` for restoring catalog `" +
					getStatus().catalogName() + "`: " + e.getMessage(),
				"Failed to copy the export file for restoring the catalog!",
				e
			);
		}
	}

	/**
	 * Writes one block and updates the progress. The woven interruption check on entry is what stops the copy when
	 * the task is cancelled.
	 *
	 * @param outputStream     stream of the local file
	 * @param buffer           buffer holding the block
	 * @param length           number of valid bytes in the buffer
	 * @param bytesCopied      number of bytes copied before this block
	 * @param totalSizeInBytes expected size of the file
	 * @return number of bytes written
	 * @throws IOException when the block cannot be written
	 */
	@Interruptible
	private int copyBlock(
		@Nonnull OutputStream outputStream,
		@Nonnull byte[] buffer,
		int length,
		long bytesCopied,
		long totalSizeInBytes
	) throws IOException {
		outputStream.write(buffer, 0, length);
		if (totalSizeInBytes > 0) {
			updateProgress((int) Math.min(100L, ((bytesCopied + length) * 100L) / totalSizeInBytes));
		}
		return length;
	}

	/**
	 * Settings of the copy step.
	 *
	 * @param fileId           id of the export file being copied
	 * @param totalSizeInBytes size of the export file
	 */
	public record ExportFileFetchSettings(
		@Nonnull UUID fileId,
		long totalSizeInBytes
	) implements Serializable {

		@Nonnull
		@Override
		public String toString() {
			return "FileId: `" + this.fileId + '`' +
				", totalSizeInBytes: " + StringUtils.formatByteSize(this.totalSizeInBytes);
		}
	}

}
