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

import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.task.ServerTask;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.core.Evita;
import io.evitadb.core.management.EvitaManagement;
import io.evitadb.dataType.ClassifierType;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceServiceFactory.FileIdCarrier;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ClassifierUtils;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.UUIDUtil;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Accepts a backup archive uploaded in chunks and restores a catalog from it once the last chunk arrives. It is the
 * one implementation of the chunked restore upload shared by all external APIs - gRPC `RestoreCatalogUnary`, and the
 * plain HTTP upload routes of REST and GraphQL.
 *
 * ## Protocol
 *
 * - The first chunk carries no `fileId`. It creates a temporary file in the work directory and a restore task that
 *   waits for the rest of the archive (`WAITING_FOR_PRECONDITION`), and the response hands the client the `fileId`
 *   every later chunk has to carry.
 * - Every later chunk is appended to the file. Once the file reaches the declared total size, the restore task is
 *   submitted and runs as an ordinary restore. A file that grows beyond the declared size cancels the task.
 * - Each chunk may carry an `offset` - the position it starts at. A chunk whose offset equals the current size is
 *   appended, a chunk that ends within the current size has already been accepted and is acknowledged without being
 *   written again, and any other offset is refused. That is what makes repeating a chunk after a lost response safe.
 *   A chunk without an offset is appended, as the protocol behaved before the offset existed.
 * - A chunk that arrives after the restore task has left the waiting state - typically the last chunk repeated
 *   after its response was lost - only reports the state of the task. The file is not touched and the task is not
 *   submitted again.
 *
 * ## Single source of truth
 *
 * The service holds no state of its own and takes no lock. The upload is identified by the waiting restore task the
 * scheduler keeps, found by the `fileId` of its archive, and its state decides what a chunk does. Looking the task
 * up through {@link EvitaManagement#getWaitingTask} also refreshes its activity, so an upload that keeps sending
 * chunks is never purged as abandoned, while one that stops for longer than the scheduler's waiting limit is - and
 * the completion hook attached here deletes its file.
 *
 * Concurrent chunks of one upload are not serialized. A client sends chunks sequentially, and the rare overlap of a
 * chunk with its own retry ends either in a refused offset or in an archive that fails the restore - never in
 * a damaged catalog, because the restore publishes nothing until the archive is unpacked completely.
 *
 * ## File IO
 *
 * The temporary file lives in the work directory, which is not catalog storage: the storage boundary in
 * `module-boundaries.md` explicitly exempts exports, backups and the work directory, so appending to it and reading
 * its length here is legitimate.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@Slf4j
public class RestoreUploadService {
	/**
	 * Suffix of the temporary file an upload is assembled in.
	 */
	private static final String ARCHIVE_SUFFIX = ".zip";

	/**
	 * Engine the catalog is restored into.
	 */
	private final Evita evita;

	/**
	 * Creates the service for the given engine.
	 *
	 * @param evita engine the catalogs are restored into
	 */
	public RestoreUploadService(@Nonnull Evita evita) {
		this.evita = evita;
	}

	/**
	 * Creates a predicate that finds the restore task assembling the archive with the given id.
	 *
	 * @param fileId id of the uploaded archive
	 * @return predicate matching the task
	 */
	@Nonnull
	private static Predicate<ServerTask<?, ?>> createRestoreTaskFindPredicate(@Nonnull UUID fileId) {
		return serverTask -> serverTask.getStatus().settings() instanceof FileIdCarrier fileIdCarrier &&
			fileIdCarrier.fileId().equals(fileId);
	}

	/**
	 * Accepts one chunk of an uploaded archive.
	 *
	 * The method performs blocking IO bounded by the size of the chunk. Callers should run it on an executor that is
	 * not interrupted by request cancellation, so that a timed-out request cannot leave a half-written chunk behind -
	 * although a failed write is rolled back to the size before the chunk either way.
	 *
	 * @param catalogName      name of the catalog the archive is restored into
	 * @param totalSizeInBytes declared size of the whole archive
	 * @param fileId           id of the upload returned for the first chunk, `null` for the first chunk
	 * @param offset           position the chunk starts at, `null` to append it wherever the file ends
	 * @param chunk            content of the chunk
	 * @return state of the upload after the chunk
	 * @throws FileForFetchNotFoundException when no upload with the given `fileId` exists (anymore)
	 * @throws EvitaInvalidUsageException    when the chunk does not fit the upload
	 */
	@Nonnull
	public RestoreUploadResult acceptChunk(
		@Nonnull String catalogName,
		long totalSizeInBytes,
		@Nullable UUID fileId,
		@Nullable Long offset,
		@Nonnull RestoreUploadChunk chunk
	) throws FileForFetchNotFoundException, EvitaInvalidUsageException {
		this.evita.assertActiveAndWritable();
		Assert.isTrue(
			totalSizeInBytes > 0,
			"The total size of the uploaded archive must be positive, but was " + totalSizeInBytes + "!"
		);
		Assert.isTrue(
			offset == null || offset >= 0,
			"The offset of the uploaded chunk must not be negative, but was " + offset + "!"
		);
		return fileId == null ?
			startUpload(catalogName, totalSizeInBytes, offset, chunk) :
			continueUpload(catalogName, totalSizeInBytes, fileId, offset, chunk);
	}

	/**
	 * Handles the first chunk: creates the temporary file and the waiting restore task and appends the chunk.
	 *
	 * @param catalogName      name of the catalog the archive is restored into
	 * @param totalSizeInBytes declared size of the whole archive
	 * @param offset           position the chunk starts at, must be `null` or zero
	 * @param chunk            content of the chunk
	 * @return state of the upload after the chunk
	 */
	@Nonnull
	private RestoreUploadResult startUpload(
		@Nonnull String catalogName,
		long totalSizeInBytes,
		@Nullable Long offset,
		@Nonnull RestoreUploadChunk chunk
	) {
		Assert.isTrue(
			offset == null || offset == 0L,
			"The first chunk of an upload must start at offset 0, but starts at " + offset + "!"
		);
		// The name is checked now rather than when the whole archive has arrived - a name that is malformed or taken
		// would otherwise be reported only by a restore task failing after the client uploaded everything.
		ClassifierUtils.validateClassifierFormat(ClassifierType.CATALOG, catalogName);
		CatalogSchema.checkCatalogNameIsAvailable(this.evita, catalogName);

		final EvitaManagement management = this.evita.management();
		final UUID fileId = UUIDUtil.randomUUID();
		final Path archive = management.fileManagementService().createTempFile(fileId + ARCHIVE_SUFFIX);
		final ServerTask<?, ?> restorationTask = management.createRestorationTask(
			catalogName, fileId, archive, totalSizeInBytes, true
		);
		// The archive assembled here has no other owner. `createTempFile` deliberately does not reserve the file,
		// nothing sweeps the work directory, and the restore step - which deletes it once it runs - only runs for an
		// upload that completed. The task's future completes on every terminal outcome, including the scheduler's
		// purge of tasks left waiting for longer than its limit, which is what catches a client that was killed or
		// lost the network mid-upload.
		restorationTask.getFutureResult().whenComplete(
			(result, exception) -> {
				if (exception != null) {
					FileUtils.deleteFileIfExists(archive);
				}
			}
		);
		management.registerWaitingTask(restorationTask);
		try {
			return appendAndSubmit(catalogName, totalSizeInBytes, fileId, archive, 0L, restorationTask, chunk);
		} catch (RuntimeException e) {
			// the client never learns the id of an upload whose first chunk failed, so nobody would ever continue it
			management.cancelTask(restorationTask.getStatus().taskId());
			throw e;
		}
	}

	/**
	 * Handles every chunk after the first one.
	 *
	 * @param catalogName      name of the catalog the archive is restored into
	 * @param totalSizeInBytes declared size of the whole archive
	 * @param fileId           id of the upload
	 * @param offset           position the chunk starts at, `null` to append it wherever the file ends
	 * @param chunk            content of the chunk
	 * @return state of the upload after the chunk
	 */
	@Nonnull
	private RestoreUploadResult continueUpload(
		@Nonnull String catalogName,
		long totalSizeInBytes,
		@Nonnull UUID fileId,
		@Nullable Long offset,
		@Nonnull RestoreUploadChunk chunk
	) {
		final EvitaManagement management = this.evita.management();
		// the lookup also refreshes the activity of the waiting task, so an upload that keeps sending chunks is
		// never purged as abandoned
		final ServerTask<?, ?> restorationTask = management.getWaitingTask(createRestoreTaskFindPredicate(fileId))
			.orElseThrow(() -> new FileForFetchNotFoundException(fileId));
		final TaskStatus<?, ?> status = restorationTask.getStatus();
		Assert.isTrue(
			catalogName.equals(status.catalogName()),
			"The upload `" + fileId + "` restores catalog `" + status.catalogName() + "`, not `" + catalogName + "`!"
		);

		if (status.simplifiedState() != TaskSimplifiedState.WAITING_FOR_PRECONDITION) {
			// The task has been submitted already, so the whole archive has arrived - this chunk is a repetition,
			// typically of the last chunk whose response was lost. Submitting again would start the restore a second
			// time over an archive the first run deletes, so only the state of the task is reported.
			return new RestoreUploadResult(fileId, totalSizeInBytes, status);
		}

		final Path archive = resolveArchive(fileId);
		// a missing file means the task was purged as abandoned and its file deleted between the lookup and now -
		// read in one call, so the file cannot disappear between a check and the read
		final long currentSize = sizeOf(fileId, archive);
		if (offset != null && offset != currentSize) {
			// written as a subtraction, so that a huge offset cannot overflow into "already accepted"
			if (offset <= currentSize - chunk.length()) {
				// the chunk has already been accepted - a repetition after a lost response is acknowledged as is
				if (currentSize == totalSizeInBytes) {
					// the archive is complete, but the task is still waiting: the submission of the chunk that
					// completed it failed, and this repetition is the only chance to submit it
					management.submitWaitingTask(createRestoreTaskFindPredicate(fileId));
				}
				return new RestoreUploadResult(fileId, currentSize, restorationTask.getStatus());
			}
			throw new EvitaInvalidUsageException(
				"The chunk of upload `" + fileId + "` starts at offset " + offset + ", but " + currentSize +
					" bytes have been received so far. Send the chunk starting at offset " + currentSize + "."
			);
		}
		return appendAndSubmit(catalogName, totalSizeInBytes, fileId, archive, currentSize, restorationTask, chunk);
	}

	/**
	 * Appends the chunk to the archive and submits the restore task once the archive is complete.
	 *
	 * @param catalogName      name of the catalog the archive is restored into
	 * @param totalSizeInBytes declared size of the whole archive
	 * @param fileId           id of the upload
	 * @param archive          path of the archive
	 * @param currentSize      size of the archive before the chunk
	 * @param restorationTask  the waiting restore task
	 * @param chunk            content of the chunk
	 * @return state of the upload after the chunk
	 */
	@Nonnull
	private RestoreUploadResult appendAndSubmit(
		@Nonnull String catalogName,
		long totalSizeInBytes,
		@Nonnull UUID fileId,
		@Nonnull Path archive,
		long currentSize,
		@Nonnull ServerTask<?, ?> restorationTask,
		@Nonnull RestoreUploadChunk chunk
	) {
		final EvitaManagement management = this.evita.management();
		final long actualSize = append(archive, currentSize, chunk);

		// An over-long upload has to be rejected *before* the client is told the chunk was accepted. Cancelling the
		// task is what discards the archive: its completion hook owns that file.
		if (actualSize > totalSizeInBytes) {
			management.cancelTask(restorationTask.getStatus().taskId());
			throw new EvitaInvalidUsageException(
				"The uploaded archive for catalog `" + catalogName + "` has " + actualSize + " bytes, more than " +
					"the declared " + totalSizeInBytes + " bytes. The upload `" + fileId + "` was discarded."
			);
		}

		if (actualSize == totalSizeInBytes) {
			management.submitWaitingTask(createRestoreTaskFindPredicate(fileId));
		}

		return new RestoreUploadResult(fileId, actualSize, restorationTask.getStatus());
	}

	/**
	 * Appends the chunk to the archive. A write that fails - including one interrupted half way - is rolled back to
	 * the size the archive had before the chunk, so a repetition of the chunk finds the offset it expects.
	 *
	 * @param archive     path of the archive
	 * @param currentSize size of the archive before the chunk
	 * @param chunk       content of the chunk
	 * @return size of the archive after the chunk
	 */
	private static long append(@Nonnull Path archive, long currentSize, @Nonnull RestoreUploadChunk chunk) {
		try (final FileChannel channel = FileChannel.open(archive, StandardOpenOption.WRITE)) {
			try {
				channel.position(currentSize);
				// the stream is deliberately not closed - closing it would close the channel the rollback needs
				final OutputStream outputStream = Channels.newOutputStream(channel);
				chunk.writeTo(outputStream);
				outputStream.flush();
				return channel.size();
			} catch (IOException | RuntimeException e) {
				rollBack(archive, currentSize);
				throw e;
			}
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to append a chunk to the uploaded archive `" + archive + "`: " + e.getMessage(),
				"Failed to append a chunk to the uploaded archive.",
				e
			);
		}
	}

	/**
	 * Truncates the archive back to the given size. Runs with the interrupt flag cleared, because a channel used by
	 * an interrupted thread is closed by the JDK and the truncation would fail with `ClosedByInterruptException`;
	 * the flag is restored afterwards.
	 *
	 * @param archive path of the archive
	 * @param size    size to truncate the archive to
	 */
	private static void rollBack(@Nonnull Path archive, long size) {
		final boolean interrupted = Thread.interrupted();
		try (final FileChannel channel = FileChannel.open(archive, StandardOpenOption.WRITE)) {
			channel.truncate(size);
		} catch (IOException e) {
			log.error("Failed to roll back the uploaded archive `{}` to {} bytes.", archive, size, e);
		} finally {
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	/**
	 * Resolves the path of the archive with the given id in the work directory.
	 *
	 * @param fileId id of the upload
	 * @return path of the archive
	 */
	@Nonnull
	private Path resolveArchive(@Nonnull UUID fileId) {
		return this.evita.getConfiguration().storage().workDirectory().resolve(fileId + ARCHIVE_SUFFIX);
	}

	/**
	 * Returns the size of the archive.
	 *
	 * @param fileId  id of the upload, reported when the archive no longer exists
	 * @param archive path of the archive
	 * @return size in bytes
	 * @throws FileForFetchNotFoundException when the archive no longer exists
	 */
	private static long sizeOf(@Nonnull UUID fileId, @Nonnull Path archive) {
		try {
			return Files.size(archive);
		} catch (NoSuchFileException e) {
			throw new FileForFetchNotFoundException(fileId);
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to read the size of the uploaded archive `" + archive + "`: " + e.getMessage(),
				"Failed to read the size of the uploaded archive.",
				e
			);
		}
	}

	/**
	 * Content of one uploaded chunk, written by the API-specific representation of the request.
	 */
	public interface RestoreUploadChunk {

		/**
		 * Creates a chunk over a byte array.
		 *
		 * @param data content of the chunk
		 * @return the chunk
		 */
		@Nonnull
		static RestoreUploadChunk of(@Nonnull byte[] data) {
			Objects.requireNonNull(data);
			return new RestoreUploadChunk() {
				@Override
				public long length() {
					return data.length;
				}

				@Override
				public void writeTo(@Nonnull OutputStream outputStream) throws IOException {
					outputStream.write(data);
				}
			};
		}

		/**
		 * Returns the number of bytes in the chunk.
		 *
		 * @return length of the chunk
		 */
		long length();

		/**
		 * Writes the content of the chunk to the stream.
		 *
		 * @param outputStream stream to write to
		 * @throws IOException when writing fails
		 */
		void writeTo(@Nonnull OutputStream outputStream) throws IOException;
	}

	/**
	 * State of an upload after a chunk.
	 *
	 * @param fileId id of the upload, to be sent with every later chunk
	 * @param read   number of bytes of the archive received so far
	 * @param task   status of the restore task
	 */
	public record RestoreUploadResult(
		@Nonnull UUID fileId,
		long read,
		@Nonnull TaskStatus<?, ?> task
	) {
	}

}
