/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.export.s3;

import io.evitadb.api.configuration.ExportOptions;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.core.executor.DelayedAsyncTask;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.management.FileManagementService;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.export.s3.configuration.S3ExportOptions;
import io.evitadb.spi.export.ExportService;
import io.evitadb.spi.export.model.ExportFileHandle;
import io.evitadb.spi.export.model.ExportFileSizeLimit;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.ExceptionUtils;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.IOUtils;
import io.evitadb.utils.UUIDUtil;
import io.minio.*;
import io.minio.BucketExistsArgs.Builder;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.EventType;
import io.minio.messages.Item;
import io.minio.messages.ListBucketResultV2;
import io.minio.messages.NotificationRecords;
import io.minio.messages.NotificationRecords.Event;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Headers;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Implementation of {@link ExportService} that stores exported files in S3-compatible storage
 * (such as Amazon S3 or MinIO).
 *
 * This implementation uses the MinIO Java client to interact with S3-compatible storage.
 * File metadata is stored as S3 user metadata on each object to avoid separate metadata objects
 * and reduce API calls.
 *
 * The bucket is the source of truth, and the cache follows it under these rules:
 *
 * - A reconciliation round removes a cached export only when a complete listing, walked to its final page, omits
 *   its key and a HEAD confirms `NoSuchKey`, or when a HEAD shows that the exact cached key no longer holds that
 *   export. A key missing from a listing that stopped early removes nothing.
 * - A local delete and a removal notification remove the export directly.
 * - A cache mutation newer than the start of a round wins over that round's observations.
 * - A round, an upload or a notification never adds a tombstoned file ID back.
 * - Network calls run outside the cache lock.
 *
 * @author Jan Novotny (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@Slf4j
public class ExportS3Service implements ExportService {

	/**
	 * User metadata key for file ID.
	 */
	private static final String META_FILE_ID = "file-id";

	/**
	 * User metadata key for original file name.
	 */
	private static final String META_NAME = "name";

	/**
	 * User metadata key for file description.
	 */
	private static final String META_DESCRIPTION = "description";

	/**
	 * User metadata key for content type.
	 */
	private static final String META_CONTENT_TYPE = "content-type";

	/**
	 * User metadata key for creation timestamp.
	 */
	private static final String META_CREATED = "created";

	/**
	 * User metadata key for origin tags.
	 */
	private static final String META_ORIGIN = "origin";

	/**
	 * Part size for S3 multipart upload (10MB).
	 */
	private static final long PART_SIZE = 10_485_760L;
	/** Base delay in seconds between attempts to listen for bucket notifications. */
	private static final int REFRESH_DELAY_SECONDS = 600;
	/** Base delay in seconds between bucket reconciliation rounds. */
	private static final int RECONCILIATION_DELAY_SECONDS = 60;
	/** Maximum number of seconds subtracted from the next reconciliation delay. */
	private static final int RECONCILIATION_JITTER_SECONDS = 10;

	/**
	 * Prefix for user metadata keys in S3 objects.
	 */
	private static final String USER_METADATA_PREFIX = "x-amz-meta-";

	/**
	 * Prefix of concrete creation event names. The wildcard is only a subscription filter.
	 */
	private static final String OBJECT_CREATED_PREFIX = "ObjectCreated:";

	/**
	 * Prefix of concrete removal event names. The wildcard is only a subscription filter.
	 */
	private static final String OBJECT_REMOVED_PREFIX = "ObjectRemoved:";

	/**
	 * S3-specific export configuration options containing all settings.
	 */
	private final S3ExportOptions s3Options;

	/**
	 * MinIO async client for S3 operations.
	 */
	private final MinioAsyncClient minioClient;
	/**
	 * System file management service.
	 */
	private final FileManagementService fileManagementService;
	/**
	 * Task that consumes bucket notifications.
	 */
	private final DelayedAsyncTask refreshTask;
	/** Task that reconciles the cache independently of the notification stream. */
	private final DelayedAsyncTask reconciliationTask;
	/**
	 * Task that periodically purges old files from the storage.
	 */
	private final DelayedAsyncTask purgeTask;
	/**
	 * Iterator for bucket notifications to allow explicit close on shutdown.
	 */
	@Nullable
	private volatile CloseableIterator<Result<NotificationRecords>> notificationIterator;
	/**
	 * Future that completes when the initial loading of files is done.
	 */
	private final CompletableFuture<Boolean> initializationFuture = new CompletableFuture<>();
	/**
	 * Guards mutations of the live list, its associated observations and outstanding deletions and publications.
	 */
	private final ReentrantLock filesLock = new ReentrantLock();
	/**
	 * Cached list of files to fetch, sorted by creation date (newest first).
	 */
	private final CopyOnWriteArrayList<FileForFetch> files = new CopyOnWriteArrayList<>();
	/** Exact keys and ETags of cached exports, indexed by file ID. */
	private final Map<UUID, CachedObject> cachedObjects = new HashMap<>();
	/**
	 * ETags of UUID-based keys whose metadata has been read and does not describe an export. Guarded by `filesLock`.
	 */
	private final Map<String, String> nonExports = new HashMap<>();
	/**
	 * Local deletions protected until the remote outcome is known and a later listing confirms absence. Guarded by
	 * `filesLock`.
	 */
	private final Map<UUID, Tombstone> tombstones = new HashMap<>();
	/**
	 * Publications that a delete can invalidate while an upload or notification HEAD is in flight. Guarded by
	 * `filesLock`.
	 */
	private final Map<UUID, PendingPublications> pendingPublications = new HashMap<>();
	/**
	 * Last cache mutation per file ID during the active round. Cleared when the round finishes. Guarded by
	 * `filesLock`.
	 */
	private final Map<UUID, Long> lastMutations = new HashMap<>();
	/** Monotonically increasing sequence of round starts and cache mutations. Guarded by `filesLock`. */
	private long generation;
	/**
	 * Whether a round can still apply observations and therefore needs concurrent mutations recorded. Guarded by
	 * `filesLock`.
	 */
	private boolean reconciling;
	/** Set before closing the tasks to prevent publication from work already in flight. Guarded by `filesLock`. */
	private boolean closing;
	/** Whether the preceding reconciliation round failed, accessed only by the reconciliation task. */
	private boolean previousRoundFailed;
	/** Whether the preceding round had a failed metadata read, tracked independently of listing failures. */
	private boolean previousRoundHadMetadataFailures;

	/**
	 * Collects failed metadata reads even if a later page prevents the round from completing.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private static final class MetadataReadFailures {
		/** Number of failed HEAD requests for listed objects in this round. */
		private int count;
		/** Exact key of the first failed request, for the log summary. */
		@Nullable private String exampleKey;

		/**
		 * Counts a failed read and remembers the first object it affected.
		 *
		 * @param key the exact key sent to HEAD
		 */
		private void record(@Nonnull String key) {
			if (this.count++ == 0) {
				this.exampleKey = key;
			}
		}
	}

	/**
	 * The exact object observed for a cached export.
	 *
	 * @param key the exact S3 key under which the export was observed
	 * @param etag the normalized ETag, or null when the response did not include one
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private record CachedObject(@Nonnull String key, @Nullable String etag) {
	}

	/**
	 * Protects a deleted file ID while DELETE is pending and until a subsequent complete round omits the key.
	 *
	 * @param key the exact key sent to DELETE
	 * @param finishedAt the generation when DELETE succeeded, or Long.MAX_VALUE while it is pending
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private record Tombstone(@Nonnull String key, long finishedAt) {
	}

	/**
	 * Identifies a group of publications for one file ID that a local delete can invalidate together.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private static final class PendingPublications {
		/** Number of uploads and notification HEAD requests sharing this token, guarded by filesLock. */
		private int count;
	}

	/**
	 * Builds the same key for uploads and for validating metadata read from S3.
	 *
	 * @param fileId the export identifier
	 * @param fileName the name from export metadata
	 * @return the file ID with the last extension appended when present
	 */
	@Nonnull
	private static String objectKey(@Nonnull UUID fileId, @Nonnull String fileName) {
		return fileId + FileUtils.getFileExtension(fileName).map(it -> "." + it).orElse("");
	}

	/**
	 * Extracts a potential export identifier from the key. Only the canonical lower-case form written by
	 * `UUID#toString` is accepted, because {@link #storeFile} builds every key from it; other spellings that
	 * `UUID#fromString` accepts, such as upper case or short dash-separated groups, can never identify an export.
	 *
	 * @param key the exact listed object key
	 * @return the UUID before the first dot, or null when that part is not a UUID in its canonical form
	 */
	@Nullable
	private static UUID fileIdFromKey(@Nonnull String key) {
		final int dot = key.indexOf('.');
		final String base = dot < 0 ? key : key.substring(0, dot);
		if (base.length() != 36) {
			return null;
		}
		try {
			final UUID fileId = UUID.fromString(base);
			return fileId.toString().equals(base) ? fileId : null;
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/**
	 * Removes quotes so ETags from listing, HEAD and PUT can be compared.
	 *
	 * @param etag the ETag returned by the SDK
	 * @return the unquoted ETag, or null when no tag is available
	 */
	@Nullable
	private static String normalizeEtag(@Nullable String etag) {
		final String unquoted = etag == null ? "" : etag.replace("\"", "");
		return unquoted.isEmpty() ? null : unquoted;
	}

	/**
	 * Parses the metadata of an export whose identity matches its exact S3 key.
	 *
	 * @param key the key from listing or HEAD
	 * @param keyFileId the candidate file ID extracted from the key
	 * @param userMetadata the S3 object user metadata
	 * @param size         the object size in bytes
	 * @return parsed FileForFetch or null if metadata is invalid
	 */
	@Nullable
	private static FileForFetch parseFileForFetch(
		@Nonnull String key, @Nonnull UUID keyFileId, @Nonnull Map<String, String> userMetadata, long size
	) {
		try {
			final String fileIdStr = userMetadata.get(META_FILE_ID);
			final String name = userMetadata.get(META_NAME);
			final String description = userMetadata.get(META_DESCRIPTION);
			final String contentType = userMetadata.get(META_CONTENT_TYPE);
			final String createdStr = userMetadata.get(META_CREATED);
			final String originStr = userMetadata.get(META_ORIGIN);

			if (fileIdStr == null || name == null || createdStr == null) {
				return null;
			}

			final UUID fileId = UUID.fromString(fileIdStr);
			if (!keyFileId.equals(fileId) || !key.equals(objectKey(fileId, name))) {
				return null;
			}
			final OffsetDateTime created = OffsetDateTime.parse(createdStr, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
			final String[] origin = (originStr == null || originStr.isBlank())
				? null
				: Arrays.stream(originStr.split(",")).map(String::trim).toArray(String[]::new);

			return new FileForFetch(
				fileId,
				name,
				(description == null || description.isBlank()) ? null : description,
				contentType != null ? contentType : "application/octet-stream",
				size,
				created,
				origin
			);
		} catch (Exception e) {
			log.error("Failed to parse file metadata", e);
			return null;
		}
	}

	/**
	 * Validates whether the given region string is non-null and not blank.
	 *
	 * @param region the region string to validate; may be null
	 * @return {@code true} if the region is non-null and not blank, {@code false} otherwise
	 */
	private static boolean isRegionValid(@Nullable String region) {
		return region != null && !region.isBlank();
	}

	/**
	 * Closes the given {@link Closeable} object if it is not null.
	 *
	 * @param object the {@link Closeable} object to be closed; may be null
	 * @throws IOException if an I/O error occurs during the closing of the object
	 */
	private static void closeIfNotNull(@Nullable Closeable object) throws IOException {
		if (object != null) {
			object.close();
		}
	}

	/**
	 * Connects to the export bucket and starts the purge, reconciliation and notification tasks.
	 *
	 * @param exportOptions         the export configuration options
	 * @param scheduler             the scheduler for background tasks
	 * @param fileManagementService file management service
	 * @throws IllegalArgumentException if the options are for a different export backend
	 * @throws UnexpectedIOException if the service cannot ensure the bucket exists
	 */
	public ExportS3Service(
		@Nonnull ExportOptions exportOptions,
		@Nonnull Scheduler scheduler,
		@Nonnull FileManagementService fileManagementService
	) {
		if (!(exportOptions instanceof S3ExportOptions)) {
			throw new IllegalArgumentException(
				"ExportS3Service requires S3ExportOptions but got: " + exportOptions.getClass().getSimpleName()
			);
		}
		this.s3Options = (S3ExportOptions) exportOptions;
		this.fileManagementService = fileManagementService;

		// Initialize MinIO async client
		final long requestTimeout = this.s3Options.getRequestTimeoutInMillis();
		final MinioAsyncClient.Builder clientBuilder = MinioAsyncClient.builder()
			.endpoint(this.s3Options.getEndpointOrThrowException())
			.credentials(
				this.s3Options.getAccessKeyOrThrowException(),
				this.s3Options.getSecretKeyOrThrowException()
			)
			.httpClient(
				Http.setTimeout(Http.newDefaultClient(), requestTimeout, requestTimeout, requestTimeout),
				true
			);

		if (isRegionValid(this.s3Options.getRegion())) {
			clientBuilder.region(this.s3Options.getRegion());
		}

		this.minioClient = clientBuilder.build();

		// Ensure bucket exists
		ensureBucketExists();

		// Schedule automatic purging task
		this.purgeTask = new DelayedAsyncTask(
			null,
			"S3 export file service purging task",
			scheduler,
			this::purgeFilesLoggingFailure,
			5, TimeUnit.MINUTES
		);
		this.purgeTask.schedule();

		this.reconciliationTask = new DelayedAsyncTask(
			null,
			"S3 export file service reconciliation task",
			scheduler,
			this::reconcileFiles,
			RECONCILIATION_DELAY_SECONDS, TimeUnit.SECONDS
		);
		this.reconciliationTask.scheduleImmediately();

		this.refreshTask = new DelayedAsyncTask(
			null,
			"S3 export file service refresh task",
			scheduler,
			this::loadOrRefreshFiles,
			REFRESH_DELAY_SECONDS, TimeUnit.SECONDS
		);
		this.refreshTask.scheduleImmediately();
	}

	/**
	 * Waits for the initialization process of the service to complete.
	 * This method blocks the calling thread until the initializationFuture,
	 * representing the asynchronous initialization task, is completed.
	 */
	public void awaitInitialization() {
		this.initializationFuture.join();
	}

	@Nonnull
	@Override
	public PaginatedList<FileForFetch> listFilesToFetch(int page, int pageSize, @Nonnull Set<String> origin) {
		final CopyOnWriteArrayList<FileForFetch> allFiles = getFiles();
		final List<FileForFetch> filteredFiles;

		if (origin.isEmpty()) {
			filteredFiles = new ArrayList<>(allFiles);
		} else {
			final int size = allFiles.size();
			final List<FileForFetch> filtered = new ArrayList<>(size);
			for (final FileForFetch file : allFiles) {
				final String[] fileOrigin = file.origin();
				if (fileOrigin != null) {
					for (final String o : fileOrigin) {
						if (origin.contains(o)) {
							filtered.add(file);
							break;
						}
					}
				}
			}
			filteredFiles = filtered;
		}

		final int firstItem = PaginatedList.getFirstItemNumberForPage(page, pageSize);
		final int totalSize = filteredFiles.size();
		final int endIndex = Math.min(firstItem + pageSize, totalSize);

		final List<FileForFetch> filePage;
		if (firstItem >= totalSize) {
			filePage = List.of();
		} else {
			filePage = filteredFiles.subList(firstItem, endIndex);
		}

		return new PaginatedList<>(
			page, pageSize,
			totalSize,
			filePage
		);
	}

	@Nonnull
	@Override
	public Optional<FileForFetch> getFile(@Nonnull UUID fileId) {
		final CopyOnWriteArrayList<FileForFetch> fileList = getFiles();
		for (final FileForFetch file : fileList) {
			if (file.fileId().equals(fileId)) {
				return Optional.of(file);
			}
		}
		return Optional.empty();
	}

	/**
	 * Opens a temporary stream that is uploaded to S3 when it closes. The handle's future completes when the upload
	 * finishes. A successful upload adds the export with its PUT ETag to the cache unless the service is closing or
	 * the file was deleted in the meantime, so a completed future does not by itself mean the export is listed.
	 *
	 * @param fileName the requested name and source of the S3 key extension
	 * @param description optional description of the export
	 * @param contentType the media type sent with the upload
	 * @param origin optional comma-separated origin tags
	 * @return the handle for writing, discarding or awaiting the export
	 * @throws UnexpectedIOException if the temporary upload file cannot be opened
	 */
	@Nonnull
	@Override
	public ExportFileHandle storeFile(
		@Nonnull String fileName,
		@Nullable String description,
		@Nonnull String contentType,
		@Nullable String origin
	) {
		final UUID fileId = UUIDUtil.randomUUID();
		final String objectKey = objectKey(fileId, fileName);
		final OffsetDateTime created = OffsetDateTime.now();

		// Prepare user metadata
		final Map<String, String> userMetadata = CollectionUtils.createHashMap(8);
		userMetadata.put(META_FILE_ID, fileId.toString());
		userMetadata.put(META_NAME, FileForFetch.singleLine(fileName));
		userMetadata.put(META_DESCRIPTION, description != null ? FileForFetch.singleLine(description) : "");
		userMetadata.put(META_CONTENT_TYPE, FileForFetch.singleLine(contentType));
		userMetadata.put(META_CREATED, created.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
		userMetadata.put(META_ORIGIN, origin != null ? FileForFetch.singleLine(origin) : "");

		// Parse origin tags
		final String[] originTags = origin == null ? null : Arrays.stream(origin.split(","))
			.map(String::trim)
			.toArray(String[]::new);

		final CompletableFuture<FileForFetch> fileForFetchFuture = new CompletableFuture<>();

		// Create output stream that buffers data and uploads to S3 when closed
		final S3UploadOutputStream uploadOutputStream = new S3UploadOutputStream(
			this.fileManagementService.createTempFile(fileId.toString()),
			this.s3Options.getBucketOrThrowException(),
			this.s3Options.getRegion(),
			objectKey,
			contentType,
			userMetadata,
			fileId,
			fileName,
			description,
			created,
			originTags,
			fileForFetchFuture
		);

		return new ExportFileHandleS3(
			fileId,
			fileForFetchFuture.copy(),
			objectKey,
			new ExportFileSizeLimit(
				this.s3Options.getSizeLimitBytes(), this.s3Options.getSizeLimitBytes(), "export.s3.sizeLimitBytes"
			),
			uploadOutputStream
		);
	}

	/**
	 * Opens the object associated with the cached ID, using its exact key.
	 *
	 * @param fileId the identifier from the export listing
	 * @return the S3 response stream, which the caller closes
	 * @throws FileForFetchNotFoundException if the ID is absent from the cache
	 * @throws UnexpectedIOException if the S3 read fails
	 */
	@Nonnull
	@Override
	public InputStream fetchFile(@Nonnull UUID fileId) throws FileForFetchNotFoundException {
		final CachedObject cached;
		this.filesLock.lock();
		try {
			cached = this.cachedObjects.get(fileId);
			if (cached == null) {
				throw new FileForFetchNotFoundException(fileId);
			}
		} finally {
			this.filesLock.unlock();
		}

		try {
			final long timeout = this.s3Options.getRequestTimeoutInMillis();
			final GetObjectArgs.Builder getObjectBuilder = GetObjectArgs.builder()
				.bucket(this.s3Options.getBucketOrThrowException())
				.object(cached.key());
			final String region = this.s3Options.getRegion();
			if (isRegionValid(region)) {
				getObjectBuilder.region(region);
			}
			return this.minioClient.getObject(
				getObjectBuilder.build()
			).get(timeout, TimeUnit.MILLISECONDS);
		} catch (Exception e) {
			throw new UnexpectedIOException(
				"Failed to fetch file from S3: " + e.getMessage(),
				"Failed to fetch file from S3.",
				e
			);
		}
	}

	/**
	 * Removes the export from the cache and tombstones its ID before sending the DELETE, which also invalidates an
	 * upload or a notification HEAD still in flight for it. A failed DELETE is logged rather than thrown: the tombstone
	 * is lifted but the entry is not restored, so a later round adds the export again if the object still exists.
	 * After a successful DELETE the tombstone stays until a complete listing of a later round omits the key.
	 *
	 * @param fileId the export identifier from the cache
	 * @throws FileForFetchNotFoundException if the ID is absent from the cache
	 */
	@Override
	public void deleteFile(@Nonnull UUID fileId) throws FileForFetchNotFoundException {
		final String objectKey;
		this.filesLock.lock();
		try {
			final CachedObject cached = this.cachedObjects.get(fileId);
			if (cached == null) {
				throw new FileForFetchNotFoundException(fileId);
			}
			objectKey = cached.key();
			this.tombstones.put(fileId, new Tombstone(objectKey, Long.MAX_VALUE));
			this.pendingPublications.remove(fileId);
			removeCachedFile(fileId);
		} finally {
			this.filesLock.unlock();
		}

		boolean deleted = false;
		try {
			final long timeout = this.s3Options.getRequestTimeoutInMillis();
			final RemoveObjectArgs.Builder removeObjectArgsBuilder = RemoveObjectArgs.builder()
				.bucket(this.s3Options.getBucketOrThrowException())
				.object(objectKey);
			final String region = this.s3Options.getRegion();
			if (isRegionValid(region)) {
				removeObjectArgsBuilder.region(region);
			}
			this.minioClient.removeObject(removeObjectArgsBuilder.build()).get(timeout, TimeUnit.MILLISECONDS);
			deleted = true;
		} catch (Exception e) {
			log.warn(
				"Failed to delete S3 object {}, ignoring and keeping cache consistent: {}", objectKey, e.getMessage()
			);
		} finally {
			this.filesLock.lock();
			try {
				recordMutation(fileId);
				if (deleted) {
					this.tombstones.put(fileId, new Tombstone(objectKey, this.generation));
				} else {
					this.tombstones.remove(fileId);
				}
			} finally {
				this.filesLock.unlock();
			}
		}
	}

	/**
	 * Runs one purge pass the way {@link #purgeFiles()} does, but logs a failure of the whole pass instead of throwing
	 * it. The periodic purge is planned again only by its own run, and only when that run returns: a pass that threw
	 * would stop the purge until the engine restarts, and in {@link #close()} it would keep the S3 client open. The
	 * guards around each delete inside the pass still let it carry on past a single file; this guard catches what fails
	 * the pass as a whole, such as an expiration too long for its cutoff to be a date.
	 *
	 * @return `0`, the value a successful pass returns, so that the task plans its next run one full period after
	 * this one and never sooner
	 */
	private long purgeFilesLoggingFailure() {
		try {
			return purgeFiles();
		} catch (RuntimeException e) {
			log.error(
				"Purging the exported files from S3 failed; whatever this pass did not delete stays until the next " +
					"purge.",
				e
			);
			return 0L;
		}
	}

	@Override
	public long purgeFiles() {
		final OffsetDateTime thresholdDate = OffsetDateTime.now().minusSeconds(
			this.s3Options.getHistoryExpirationSeconds()
		);
		purgeFiles(thresholdDate);
		return 0L;
	}

	/**
	 * Purges the exported objects created before the threshold, then the oldest ones until the bucket fits its size
	 * limit.
	 *
	 * Both passes walk a snapshot of the file list, because other callers - a client delete, a removal notification -
	 * remove files from the live list while the purge waits for S3. Indexing the live list would then run past its
	 * end, and the pass would stop short of the remaining expired files and of the size trim.
	 *
	 * @param thresholdDate files strictly older than this date are removed
	 */
	@Override
	public void purgeFiles(@Nonnull OffsetDateTime thresholdDate) {
		// Delete files older than threshold, oldest first - from a snapshot, as other callers shrink the live list
		final CopyOnWriteArrayList<FileForFetch> fileList = getFiles();
		final FileForFetch[] filesToCheck = fileList.toArray(new FileForFetch[0]);
		for (int i = filesToCheck.length - 1; i >= 0; i--) {
			final FileForFetch file = filesToCheck[i];
			if (file.created().isBefore(thresholdDate)) {
				log.info("Purging file from S3, because it has been created before {}: {}", thresholdDate, file);
				purgeFile(file);
			}
		}

		// Check total size and delete oldest files if over limit
		try {
			long totalSize = 0L;
			for (FileForFetch fileForFetch : fileList) {
				totalSize += fileForFetch.totalSizeInBytes();
			}

			if (totalSize > this.s3Options.getSizeLimitBytes()) {
				// Sort by creation date (oldest first) for deletion
				final FileForFetch[] sortedFiles = fileList.toArray(new FileForFetch[0]);
				Arrays.sort(sortedFiles, Comparator.comparing(FileForFetch::created));

				long savedSize = 0L;
				for (final FileForFetch file : sortedFiles) {
					log.info("Purging the oldest file from S3, because the storage grew too big: {}", file);
					if (purgeFile(file)) {
						savedSize += file.totalSizeInBytes();
						if (totalSize - savedSize <= this.s3Options.getSizeLimitBytes()) {
							break;
						}
					}
				}
			}
		} catch (Exception e) {
			log.error("Failed to calculate total size for purging", e);
		}
	}

	/**
	 * Deletes one selected export, accepting deletions completed by another caller after the selection.
	 *
	 * @param file the export selected for purging
	 * @return true when the export has left the listing, removed here or by another caller, even if its remote
	 * object could not be removed; false when the deletion failed
	 */
	private boolean purgeFile(@Nonnull FileForFetch file) {
		try {
			deleteFile(file.fileId());
			return true;
		} catch (FileForFetchNotFoundException e) {
			// This removal also frees space that the size trim counted in its snapshot.
			log.debug("File {} was deleted by another caller before the purge reached it.", file);
			return true;
		} catch (Exception e) {
			log.error("Failed to purge file from S3: {}", file, e);
			return false;
		}
	}

	/**
	 * Stops the periodic tasks, releases any initialization waiter, runs one last purge pass and closes the S3 client.
	 * It sets the closing flag first, so rounds, notifications and uploads still in flight can no longer change the
	 * cache. A failed final purge is logged so that the client can still close.
	 *
	 * @throws IOException declared by the {@link java.io.Closeable} contract; this implementation absorbs the failure
	 * of every step
	 */
	@Override
	public void close() throws IOException {
		this.filesLock.lock();
		try {
			this.closing = true;
		} finally {
			this.filesLock.unlock();
		}
		IOUtils.closeQuietly(
			this.purgeTask::close,
			this.reconciliationTask::close,
			this.refreshTask::close,
			() -> {
				closeIfNotNull(this.notificationIterator);
			}
		);
		this.initializationFuture.complete(true);
		// Run final purge - guarded, so that a failing pass cannot keep the S3 client below from being closed
		purgeFilesLoggingFailure();
		// Close MinIO client
		IOUtils.closeQuietly(this.minioClient::close);
	}

	/**
	 * Retrieves the list of files available for fetching.
	 * The returned list is backed by a thread-safe {@link CopyOnWriteArrayList}
	 * to ensure safe iteration and modification in concurrent environments.
	 *
	 * @return a non-null {@link CopyOnWriteArrayList} of {@link FileForFetch} instances,
	 * representing the files available for fetching.
	 */
	@Nonnull
	private CopyOnWriteArrayList<FileForFetch> getFiles() {
		return this.files;
	}

	/**
	 * Ensures the configured S3 bucket exists, creating it if necessary.
	 */
	private void ensureBucketExists() {
		final String bucket = this.s3Options.getBucketOrThrowException();
		final String region = this.s3Options.getRegion();
		final boolean regionSet = isRegionValid(region);
		try {
			final long timeout = this.s3Options.getRequestTimeoutInMillis();
			final Builder bucketExistsBuilder = BucketExistsArgs.builder().bucket(bucket);
			if (regionSet) {
				bucketExistsBuilder.region(region);
			}
			final boolean bucketExists = this.minioClient.bucketExists(
				bucketExistsBuilder.build()
			).get(timeout, TimeUnit.MILLISECONDS);

			if (!bucketExists) {
				final MakeBucketArgs.Builder makeBucketBuilder = MakeBucketArgs.builder().bucket(bucket);
				if (regionSet) {
					makeBucketBuilder.region(region);
				}
				try (final S3BucketCreator bucketCreator = new S3BucketCreator(this.minioClient)) {
					bucketCreator.makeBucket(makeBucketBuilder.build()).get(timeout, TimeUnit.MILLISECONDS);
				}
				log.info("Created S3 bucket: {}", bucket);
			}
		} catch (Exception e) {
			throw new UnexpectedIOException(
				"Failed to ensure S3 bucket `" + bucket + "`" + (regionSet ?
					" in region `" + region + "`" :
					"") + " exists: " + e.getMessage(),
				"Failed to ensure S3 bucket exists.",
				e
			);
		}
	}

	/**
	 * Runs the notification listener on its own schedule.
	 *
	 * @return the number of seconds to subtract from the next listener delay
	 */
	private long loadOrRefreshFiles() {
		this.notificationIterator = refreshFiles();
		return this.notificationIterator == null ? 0L : REFRESH_DELAY_SECONDS - 15;
	}

	/**
	 * Runs one reconciliation and logs listing and metadata failures without interrupting the periodic schedule.
	 * A round that starts after {@link #close()} does nothing. Every other round releases initialization waiters when
	 * it ends, successful or not, so the first one releases them with every export it was able to load.
	 *
	 * @return the jitter to subtract from the next reconciliation delay, in seconds
	 */
	private long reconcileFiles() {
		final long roundStart;
		this.filesLock.lock();
		try {
			if (this.closing) {
				return 0L;
			}
			roundStart = ++this.generation;
			this.reconciling = true;
		} finally {
			this.filesLock.unlock();
		}
		final MetadataReadFailures metadataFailures = new MetadataReadFailures();
		try {
			reconcileBucket(roundStart, metadataFailures);
			this.previousRoundFailed = false;
		} catch (Exception e) {
			final String message = ExceptionUtils.unwrapCompletionWrappers(e) instanceof ErrorResponseException ?
				"Failed to load metadata for S3 object listing in bucket {}, keeping listed files" :
				"S3 listing failed for bucket {}, keeping listed files";
			if (this.previousRoundFailed) {
				log.debug(message, this.s3Options.getBucket(), e);
			} else {
				log.warn(message, this.s3Options.getBucket(), e);
			}
			this.previousRoundFailed = true;
			if (e instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
		} finally {
			logMetadataReadFailures(metadataFailures);
			this.filesLock.lock();
			try {
				this.reconciling = false;
				this.lastMutations.clear();
			} finally {
				this.filesLock.unlock();
			}
			this.initializationFuture.complete(true);
		}
		return ThreadLocalRandom.current().nextLong(RECONCILIATION_JITTER_SECONDS + 1L);
	}

	/**
	 * Logs one summary per affected round and starts a new warning series after a round without failed reads.
	 *
	 * @param failures failed metadata reads accumulated during the current round
	 */
	private void logMetadataReadFailures(@Nonnull MetadataReadFailures failures) {
		if (failures.count > 0) {
			final String message = "S3 metadata read failures in bucket {} (count {}, example key {})";
			if (this.previousRoundHadMetadataFailures) {
				log.debug(message, this.s3Options.getBucket(), failures.count, failures.exampleKey);
			} else {
				log.warn(message, this.s3Options.getBucket(), failures.count, failures.exampleKey);
			}
		}
		this.previousRoundHadMetadataFailures = failures.count > 0;
	}

	/**
	 * Applies observations as pages arrive. Reaching the final page is required before checking any
	 * cached key for absence or forgetting observations of objects that have left the listing.
	 *
	 * @param roundStart the generation reserved before the first page request
	 * @param metadataFailures collects failed reads for the round summary
	 * @throws Exception if a page request, decoding or continuation token fails
	 */
	private void reconcileBucket(long roundStart, @Nonnull MetadataReadFailures metadataFailures) throws Exception {
		final Set<String> seenKeys = CollectionUtils.createHashSet(this.files.size());
		final Set<String> seenTokens = CollectionUtils.createHashSet(4);
		final String bucket = this.s3Options.getBucketOrThrowException();
		final String region = this.s3Options.getRegion();
		final long timeout = this.s3Options.getRequestTimeoutInMillis();
		String continuationToken = null;
		do {
			final ListObjectsV2Args.Builder args = ListObjectsV2Args.builder()
				.bucket(bucket)
				.encodingType("url")
				.includeUserMetadata(true)
				.continuationToken(continuationToken);
			if (isRegionValid(region)) {
				args.region(region);
			}
			final ListBucketResultV2 page = this.minioClient.listObjectsV2(args.build())
				.get(timeout, TimeUnit.MILLISECONDS).result();
			for (final Item item : page.contents()) {
				item.setEncodingType(page.encodingType());
				final String key = item.objectName();
				final UUID fileId = fileIdFromKey(key);
				if (fileId != null) {
					// Only keys with a file ID are ever looked up, so other objects in the bucket cannot grow the set.
					seenKeys.add(key);
					reconcileListedObject(roundStart, fileId, key, item, metadataFailures);
				}
			}
			continuationToken = page.nextContinuationToken();
			if (!page.isTruncated()) {
				break;
			}
			if (continuationToken == null || continuationToken.isBlank() || !seenTokens.add(continuationToken)) {
				throw new IOException("S3 returned a truncated listing with a missing or repeated continuation token.");
			}
		} while (true);

		removeMissingFiles(roundStart, seenKeys);
		this.filesLock.lock();
		try {
			this.nonExports.keySet().removeIf(key -> !seenKeys.contains(key));
			this.tombstones.values().removeIf(
				tombstone -> tombstone.finishedAt() < roundStart && !seenKeys.contains(tombstone.key())
			);
		} finally {
			this.filesLock.unlock();
		}
	}

	/**
	 * Applies one listed object whose key carries a file ID. The object is skipped when its ETag equals the ETag cached
	 * for the same key or the one remembered for a non-export. Otherwise the inline listing metadata is parsed, and a
	 * HEAD is read when the listing has none, or when the inline metadata fails for the exact cached key. The result
	 * upserts the export or remembers a non-export; the cached entry is evicted only after a HEAD showed it invalid.
	 * A failed HEAD leaves the entry and its ETag untouched, so the next round reads the object again.
	 *
	 * @param roundStart the generation reserved before listing
	 * @param fileId the candidate export identifier extracted from the key
	 * @param key the exact object key returned by S3
	 * @param item the listing item containing the fingerprint and any inline metadata
	 * @param metadataFailures collects failed reads for the round summary
	 * @throws InterruptedException if waiting for metadata is interrupted
	 */
	private void reconcileListedObject(
		long roundStart, @Nonnull UUID fileId, @Nonnull String key, @Nonnull Item item,
		@Nonnull MetadataReadFailures metadataFailures
	) throws InterruptedException {
		final String listedEtag = normalizeEtag(item.etag());
		final boolean cachedKey;
		this.filesLock.lock();
		try {
			if (!canApplyObservation(fileId, roundStart)) {
				return;
			}
			final CachedObject cached = this.cachedObjects.get(fileId);
			cachedKey = matchesCachedKey(cached, key);
			final boolean cachedVersion =
				cachedKey && listedEtag != null && listedEtag.equals(cached.etag());
			if (cachedVersion || (listedEtag != null && listedEtag.equals(this.nonExports.get(key)))) {
				return;
			}
		} finally {
			this.filesLock.unlock();
		}

		final Map<String, String> inlineMetadata = item.userMetadata();
		final boolean hasInlineMetadata = hasInlineMetadata(inlineMetadata);
		FileForFetch file = hasInlineMetadata ?
			parseFileForFetch(key, fileId, normalizeMetadataNames(inlineMetadata), item.size()) : null;
		String etag = listedEtag;
		final boolean readHead = !hasInlineMetadata || (file == null && cachedKey);
		if (readHead) {
			final StatObjectResponse stat;
			try {
				stat = statObject(key);
			} catch (Exception e) {
				metadataFailures.record(key);
				log.debug("Failed to get user metadata for S3 object: {}", key, e);
				if (e instanceof InterruptedException interrupted) {
					throw interrupted;
				}
				return;
			}
			file = parseFileForFetch(key, fileId, toUserMetadataMap(stat.headers()), stat.size());
			etag = normalizeEtag(stat.etag());
		}

		this.filesLock.lock();
		try {
			if (canApplyObservation(fileId, roundStart)) {
				if (file == null) {
					if (readHead) {
						removeInvalidCachedFile(fileId, key);
					}
					this.nonExports.put(key, etag);
				} else {
					upsertCachedFile(file, new CachedObject(key, etag));
				}
			}
		} finally {
			this.filesLock.unlock();
		}
	}

	/**
	 * Checks whether a listing supplied metadata that can be parsed without a HEAD request.
	 *
	 * @param metadata the map returned by the listing item
	 * @return whether the map contains any metadata
	 */
	static boolean hasInlineMetadata(@Nullable Map<String, String> metadata) {
		return metadata != null && !metadata.isEmpty();
	}

	/**
	 * Checks omitted keys with HEAD, evicting only when S3 confirms object-level absence and the observation is
	 * still current under the cache lock.
	 *
	 * @param roundStart the generation reserved before listing
	 * @param seenKeys every key carrying a file ID that the complete listing returned
	 * @throws InterruptedException if waiting for a confirming HEAD is interrupted
	 */
	private void removeMissingFiles(long roundStart, @Nonnull Set<String> seenKeys) throws InterruptedException {
		final Map<UUID, CachedObject> candidates;
		this.filesLock.lock();
		try {
			candidates = new HashMap<>(this.cachedObjects);
		} finally {
			this.filesLock.unlock();
		}
		for (final Map.Entry<UUID, CachedObject> candidate : candidates.entrySet()) {
			final UUID fileId = candidate.getKey();
			final String key = candidate.getValue().key();
			if (seenKeys.contains(key) || !isConfirmedAbsent(key)) {
				continue;
			}
			this.filesLock.lock();
			try {
				if (canApplyObservation(fileId, roundStart)) {
					removeCachedFile(fileId);
				}
			} finally {
				this.filesLock.unlock();
			}
		}
	}

	/**
	 * Asks S3 with a HEAD whether an object a complete listing omitted is really gone.
	 *
	 * @param key the exact cached key to check
	 * @return true only when S3 answered `NoSuchKey`; false when the object exists or the request failed otherwise,
	 * because a denied or failed request does not prove absence
	 * @throws InterruptedException if waiting for the response is interrupted
	 */
	private boolean isConfirmedAbsent(@Nonnull String key) throws InterruptedException {
		try {
			statObject(key);
			return false;
		} catch (InterruptedException e) {
			throw e;
		} catch (Exception e) {
			// For an object HEAD, the SDK translates a bodyless 404 to NoSuchKey.
			if (!(ExceptionUtils.unwrapCompletionWrappers(e) instanceof ErrorResponseException error) ||
				error.response().code() != 404 || !"NoSuchKey".equals(error.errorResponse().code())) {
				log.debug("Could not confirm absence of S3 object {}", key, e);
				return false;
			}
			return true;
		}
	}

	/**
	 * Issues a timeout-bounded request for object metadata.
	 *
	 * @param key the exact S3 key to check
	 * @return the HEAD response, including the metadata, size and ETag of the same version
	 * @throws Exception if the request fails, expires or is interrupted
	 */
	@Nonnull
	private StatObjectResponse statObject(@Nonnull String key) throws Exception {
		final StatObjectArgs.Builder args = StatObjectArgs.builder()
			.bucket(this.s3Options.getBucketOrThrowException())
			.object(key);
		final String region = this.s3Options.getRegion();
		if (isRegionValid(region)) {
			args.region(region);
		}
		return this.minioClient.statObject(args.build())
			.get(this.s3Options.getRequestTimeoutInMillis(), TimeUnit.MILLISECONDS);
	}

	/**
	 * Checks whether a round may apply an observation, with filesLock held.
	 *
	 * @param fileId the export that would be affected
	 * @param roundStart the generation reserved before listing
	 * @return false while the service is closing or the ID is tombstoned, or when a cache mutation of the ID is newer
	 * than the round start; true otherwise
	 */
	private boolean canApplyObservation(@Nonnull UUID fileId, long roundStart) {
		return !this.closing && !this.tombstones.containsKey(fileId) &&
			this.lastMutations.getOrDefault(fileId, 0L) < roundStart;
	}

	/**
	 * Advances the cache generation under filesLock and retains the change while a round could observe older data.
	 *
	 * @param fileId the affected file ID, including an absent ID mentioned by a removal notification
	 */
	private void recordMutation(@Nonnull UUID fileId) {
		this.generation++;
		if (this.reconciling) {
			this.lastMutations.put(fileId, this.generation);
		}
	}

	/**
	 * Classifies the S3 event name by the cache operation it triggers.
	 * The subscription uses `*` wildcards. The server sends only concrete event names such as
	 * `s3:ObjectCreated:Put` and `s3:ObjectRemoved:Delete`, so classification matches name prefixes.
	 * The `s3:` qualifier is optional because AWS S3 event records omit it, as in `ObjectCreated:Put`.
	 *
	 * @param eventName the S3 event name, which may be `null`
	 * @return the cache operation to perform, or `IGNORE` for a missing or unrecognized event name
	 */
	@Nonnull
	static NotificationKind classifyNotification(@Nullable String eventName) {
		if (eventName == null) {
			return NotificationKind.IGNORE;
		}
		final int nameStart = eventName.startsWith("s3:") ? "s3:".length() : 0;
		if (eventName.startsWith(OBJECT_CREATED_PREFIX, nameStart)) {
			return NotificationKind.CREATE_OR_UPDATE;
		}
		if (eventName.startsWith(OBJECT_REMOVED_PREFIX, nameStart)) {
			return NotificationKind.REMOVE;
		}
		return NotificationKind.IGNORE;
	}

	/**
	 * Starts background listener that consumes S3 bucket notifications and updates local cache.
	 * The listener auto-reconnects on failures after ~1 minute.
	 */
	@Nullable
	private CloseableIterator<Result<NotificationRecords>> refreshFiles() {
		try {
			final CloseableIterator<Result<NotificationRecords>> iterator = getNotificationIterator();
			while (iterator.hasNext()) {
				final Result<NotificationRecords> res = iterator.next();
				final NotificationRecords records = res.get();
				if (records == null || records.events() == null) {
					continue;
				}
				for (final Event event : records.events()) {
					final Event.Object object = event.object();
					final String objectKey = object == null ? null : object.key();
					if (objectKey == null) {
						continue;
					}
					final NotificationKind kind = classifyNotification(event.eventName());
					if (kind == NotificationKind.REMOVE) {
						onObjectRemoved(objectKey);
					} else if (kind == NotificationKind.CREATE_OR_UPDATE) {
						onObjectCreatedOrUpdated(objectKey);
					}
				}
			}
			return iterator;
		} catch (Exception ex) {
			// backend probably doesn't support listening to notifications
			IOUtils.closeQuietly(() -> closeIfNotNull(this.notificationIterator));
			return null;
		}
	}

	/**
	 * Retrieves an iterator for listening to S3 bucket notifications.
	 * This method returns an existing iterator if it is already initialized.
	 * If no iterator exists, a new one is created for listening to notification events
	 * such as object creation or removal within the bucket.
	 *
	 * The iterator utilizes the MinIO client to connect to the S3 bucket and
	 * listen to notification events in real-time. It supports specific
	 * configuration such as bucket name and region, which are retrieved
	 * from the associated S3 options.
	 *
	 * @return a non-null {@link CloseableIterator} of {@link Result} containing
	 * {@link NotificationRecords}. Each result corresponds to an S3 bucket
	 * notification.
	 * @throws Exception if an error occurs while initializing the iterator
	 *                   or setting up the connection to the bucket.
	 */
	@Nonnull
	private CloseableIterator<Result<NotificationRecords>> getNotificationIterator() throws Exception {
		final CloseableIterator<Result<NotificationRecords>> existingIterator = this.notificationIterator;
		if (existingIterator == null) {
			final String bucket = this.s3Options.getBucketOrThrowException();
			final String region = this.s3Options.getRegion();
			final boolean regionSet = isRegionValid(region);

			final ListenBucketNotificationArgs.Builder args = ListenBucketNotificationArgs.builder()
				.bucket(bucket)
				.events(
					new String[]{
						EventType.OBJECT_CREATED_ANY.toString(),
						EventType.OBJECT_REMOVED_ANY.toString()
					}
				);
			if (regionSet) {
				args.region(region);
			}
			final CloseableIterator<Result<NotificationRecords>> newIterator =
				this.minioClient.listenBucketNotification(args.build());
			this.notificationIterator = newIterator;
			return newIterator;
		} else {
			return existingIterator;
		}
	}

	/**
	 * Applies an object removal notification to the matching cached key. A removal also supersedes an in-flight
	 * round's observation of an ID that was absent when the event arrived.
	 *
	 * @param objectKey the S3 object key reported in the notification
	 */
	private void onObjectRemoved(@Nonnull String objectKey) {
		final UUID fileId = fileIdFromKey(objectKey);
		if (fileId == null) {
			return;
		}
		this.filesLock.lock();
		try {
			final CachedObject cached = this.cachedObjects.get(fileId);
			if (!this.closing && !this.tombstones.containsKey(fileId) &&
				(cached == null || objectKey.equals(cached.key()))) {
				removeCachedFile(fileId);
			}
		} finally {
			this.filesLock.unlock();
		}
	}

	/**
	 * Reads the current metadata for a creation event and updates the cache if the file ID still accepts
	 * publications. A HEAD showing that the exact key has lost its export identity can evict the cached entry.
	 *
	 * @param objectKey the S3 object key reported in the notification
	 */
	private void onObjectCreatedOrUpdated(@Nonnull String objectKey) {
		final UUID fileId = fileIdFromKey(objectKey);
		if (fileId == null) {
			return;
		}
		final PendingPublications publication = beginPublication(fileId);
		if (publication == null) {
			return;
		}
		try {
			final StatObjectResponse stat = statObject(objectKey);
			final FileForFetch file = parseFileForFetch(
				objectKey, fileId, toUserMetadataMap(stat.headers()), stat.size()
			);
			publishFile(publication, fileId, file, objectKey, stat.etag());
		} catch (Exception e) {
			log.debug("Failed to refresh cache entry for object key {}", objectKey, e);
		} finally {
			endPublication(fileId, publication);
		}
	}

	/**
	 * Registers a publisher before its network call, so a delete can invalidate it even if the tombstone is
	 * retired before the request returns.
	 *
	 * @param fileId the export ID the publisher may add to the cache
	 * @return the shared token for outstanding publishers, or null if publication is already blocked
	 */
	@Nullable
	private PendingPublications beginPublication(@Nonnull UUID fileId) {
		this.filesLock.lock();
		try {
			if (this.closing || this.tombstones.containsKey(fileId)) {
				return null;
			}
			final PendingPublications publication = this.pendingPublications.computeIfAbsent(
				fileId, ignored -> new PendingPublications()
			);
			publication.count++;
			return publication;
		} finally {
			this.filesLock.unlock();
		}
	}

	/**
	 * Applies an upload or notification HEAD only while its registration is current.
	 *
	 * @param publication the token obtained before the request, or null when publication was blocked
	 * @param fileId the export ID registered before the request
	 * @param file the observed descriptor, or null when HEAD shows that the key does not identify an export
	 * @param key the exact object key
	 * @param etag the ETag returned with the observation
	 */
	private void publishFile(
		@Nullable PendingPublications publication, @Nonnull UUID fileId, @Nullable FileForFetch file,
		@Nonnull String key, @Nullable String etag
	) {
		if (publication == null) {
			return;
		}
		this.filesLock.lock();
		try {
			if (!this.closing && this.pendingPublications.get(fileId) == publication) {
				if (file == null) {
					removeInvalidCachedFile(fileId, key);
				} else {
					upsertCachedFile(file, new CachedObject(key, normalizeEtag(etag)));
				}
			}
		} finally {
			this.filesLock.unlock();
		}
	}

	/**
	 * Checks whether the key belongs to this cached descriptor, including its extension.
	 *
	 * @param cached the fingerprint for the candidate file ID, or null when absent
	 * @param key the key of the observation
	 * @return whether the observation is for the cached object's exact key
	 */
	private static boolean matchesCachedKey(@Nullable CachedObject cached, @Nonnull String key) {
		return cached != null && key.equals(cached.key());
	}

	/**
	 * Evicts a cached export when HEAD has shown that its exact key no longer identifies it, with filesLock held.
	 *
	 * @param fileId the candidate file ID extracted from the key
	 * @param key the key checked by HEAD
	 */
	private void removeInvalidCachedFile(@Nonnull UUID fileId, @Nonnull String key) {
		if (matchesCachedKey(this.cachedObjects.get(fileId), key)) {
			removeCachedFile(fileId);
		}
	}

	/**
	 * Releases the publication registration after a request, including requests that failed.
	 *
	 * @param fileId the export ID the publisher could have cached
	 * @param publication the token obtained before the request, or null when publication was blocked
	 */
	private void endPublication(@Nonnull UUID fileId, @Nullable PendingPublications publication) {
		if (publication == null) {
			return;
		}
		this.filesLock.lock();
		try {
			if (--publication.count == 0) {
				this.pendingPublications.remove(fileId, publication);
			}
		} finally {
			this.filesLock.unlock();
		}
	}

	/**
	 * Updates a cached export in place or inserts a new one by descending creation time, with filesLock held.
	 *
	 * @param file the export descriptor readers see
	 * @param object the key and ETag of the same observation
	 */
	private void upsertCachedFile(@Nonnull FileForFetch file, @Nonnull CachedObject object) {
		// FileForFetch equality compares the file ID only.
		final int existingIndex = this.files.indexOf(file);
		if (existingIndex >= 0) {
			this.files.set(existingIndex, file);
		} else {
			int index = 0;
			for (final FileForFetch existing : this.files) {
				if (file.created().isAfter(existing.created())) {
					break;
				}
				index++;
			}
			this.files.add(index, file);
		}
		this.cachedObjects.put(file.fileId(), object);
		this.nonExports.remove(object.key());
		recordMutation(file.fileId());
	}

	/**
	 * Removes an export and its fingerprint under filesLock, recording the mutation even if the cache missed it.
	 *
	 * @param fileId the identifier affected by the removal
	 */
	private void removeCachedFile(@Nonnull UUID fileId) {
		this.files.removeIf(file -> file.fileId().equals(fileId));
		this.cachedObjects.remove(fileId);
		recordMutation(fileId);
	}

	/**
	 * Keeps only HEAD response headers with the case-insensitive `x-amz-meta-` prefix,
	 * lowercases their names, and strips the prefix. A repeated header yields its last value.
	 *
	 * @param headers the original HEAD response headers
	 * @return the user metadata map with lowercased keys and the S3 prefix removed
	 */
	@Nonnull
	static Map<String, String> toUserMetadataMap(@Nonnull Headers headers) {
		final Set<String> names = headers.names();
		final Map<String, String> result = CollectionUtils.createHashMap(names.size());
		for (final String name : names) {
			final String key = name.toLowerCase(Locale.US);
			if (key.startsWith(USER_METADATA_PREFIX)) {
				result.put(key.substring(USER_METADATA_PREFIX.length()), headers.get(name));
			}
		}
		return result;
	}

	/**
	 * Lowercases the user metadata keys and removes the S3 metadata prefix where present.
	 *
	 * @param userMetadata a map containing user-defined metadata where the keys are
	 *                     strings and the values represent metadata values; must not
	 *                     be null.
	 * @return a normalized map, or the input map if all keys are already normalized
	 */
	@Nonnull
	static Map<String, String> normalizeMetadataNames(@Nonnull Map<String, String> userMetadata) {
		Map<String, String> normalizedMetadata = null;
		for (Map.Entry<String, String> entry : userMetadata.entrySet()) {
			final String key = entry.getKey();
			final String lowerCaseKey = key.toLowerCase(Locale.US);
			final boolean hasPrefix = lowerCaseKey.startsWith(USER_METADATA_PREFIX);
			if (normalizedMetadata == null && (hasPrefix || !key.equals(lowerCaseKey))) {
				normalizedMetadata = CollectionUtils.createHashMap(userMetadata.size());
				// Copy the preceding entries, which already have normalized keys.
				for (Map.Entry<String, String> e : userMetadata.entrySet()) {
					if (e.getKey().equals(key)) {
						break;
					}
					normalizedMetadata.put(e.getKey(), e.getValue());
				}
			}
			if (normalizedMetadata != null) {
				final String normalizedKey =
					hasPrefix ? lowerCaseKey.substring(USER_METADATA_PREFIX.length()) : lowerCaseKey;
				normalizedMetadata.put(normalizedKey, entry.getValue());
			}
		}
		return normalizedMetadata != null ? normalizedMetadata : userMetadata;
	}

	/**
	 * Record that contains output stream the export file can be written to and future that will be
	 * completed when the file is uploaded to S3.
	 *
	 * @param fileId             ID of the file
	 * @param fileForFetchFuture Future that will be completed when the file is uploaded
	 * @param objectKey          S3 object key
	 * @param sizeLimit          Whole configured limit; nothing is reserved because metadata lives on the object
	 * @param outputStream       Output stream the file can be written to
	 */
	public record ExportFileHandleS3(
		@Nonnull UUID fileId,
		@Nonnull CompletableFuture<FileForFetch> fileForFetchFuture,
		@Nonnull String objectKey,
		@Nonnull ExportFileSizeLimit sizeLimit,
		@Nonnull S3UploadOutputStream outputStream
	) implements ExportFileHandle {

		@Override
		public boolean discard() {
			if (!this.outputStream.discard()) {
				return false;
			}
			// Cancel the exposed dependent before its source can complete it exceptionally.
			this.fileForFetchFuture.cancel(false);
			this.outputStream.fileForFetchFuture.cancel(false);
			return true;
		}

		@Override
		public long size() {
			return this.outputStream.size();
		}

		@Override
		public void close() throws IOException {
			this.outputStream.close();
		}

		@Nonnull
		@Override
		public String toString() {
			return "s3://" + this.objectKey + " (fileId: " + this.fileId + ")";
		}
	}

	/**
	 * Cache operation associated with an S3 notification.
	 */
	enum NotificationKind {
		/** Adds or updates the cached entry for the object. */
		CREATE_OR_UPDATE,
		/** Removes the cached entry for the object. */
		REMOVE,
		/** Leaves the cache untouched. */
		IGNORE
	}

	/**
	 * An implementation of OutputStream that writes data to a temporary file and uploads it to an S3-compatible storage
	 * upon stream closure. This class is designed to facilitate stream-based file uploads while managing metadata and
	 * ensuring temporary file cleanup.
	 *
	 * This output stream writes data to a local temporary file and uploads the file to a S3 bucket on close. The class
	 * also supports metadata handling for the uploaded object and returns a `FileForFetch` object upon successful upload.
	 *
	 * Thread Safety: This class is not thread-safe, and instances should not be shared between threads.
	 */
	private final class S3UploadOutputStream extends OutputStream {
		private final OutputStream delegate;
		private final Path path;
		private final String bucket;
		private final String region;
		private final String objectKey;
		private final String contentType;
		private final Map<String, String> userMetadata;
		private final UUID fileId;
		private final String fileName;
		private final String description;
		private final OffsetDateTime created;
		private final String[] originTags;
		private final CompletableFuture<FileForFetch> fileForFetchFuture;
		private boolean closed;

		/**
		 * Opens the temporary file and captures the inputs for the eventual PUT.
		 *
		 * @param tempFilePath the local staging file
		 * @param bucket the destination bucket
		 * @param region the request region, when explicitly configured
		 * @param objectKey the exact destination key
		 * @param contentType the media type sent on upload
		 * @param userMetadata the metadata stored with the object
		 * @param fileId the export ID associated with the PUT
		 * @param fileName the requested name for the descriptor
		 * @param description optional description for the descriptor
		 * @param created the creation timestamp recorded before writing
		 * @param originTags optional origin tags for the descriptor
		 * @param fileForFetchFuture the future completed when the upload finishes, whether or not the export
		 * entered the cache
		 * @throws UnexpectedIOException if the temporary stream cannot be opened
		 */
		S3UploadOutputStream(
			@Nonnull Path tempFilePath,
			@Nonnull String bucket,
			@Nullable String region,
			@Nonnull String objectKey,
			@Nonnull String contentType,
			@Nonnull Map<String, String> userMetadata,
			@Nonnull UUID fileId,
			@Nonnull String fileName,
			@Nullable String description,
			@Nonnull OffsetDateTime created,
			@Nullable String[] originTags,
			@Nonnull CompletableFuture<FileForFetch> fileForFetchFuture
		) {
			try {
				final File theFile = tempFilePath.toFile();
				if (!theFile.exists()) {
					Assert.isPremiseValid(
						theFile.createNewFile(),
						"Failed to create temporary file for S3 upload."
					);
				}
				this.delegate = new BufferedOutputStream(new FileOutputStream(theFile));
			} catch (IOException e) {
				throw new UnexpectedIOException(
					"Failed to create temporary file for S3 upload: " + e.getMessage(),
					"Failed to create temporary file for S3 upload.",
					e
				);
			}
			this.path = tempFilePath;
			this.bucket = bucket;
			this.region = region;
			this.objectKey = objectKey;
			this.contentType = contentType;
			this.userMetadata = userMetadata;
			this.fileId = fileId;
			this.fileName = fileName;
			this.description = description;
			this.created = created;
			this.originTags = originTags;
			this.fileForFetchFuture = fileForFetchFuture;
			this.closed = false;
		}

		@Override
		public void write(int b) throws IOException {
			assertOpen();
			this.delegate.write(b);
		}

		@Override
		public void write(@Nonnull byte[] b) throws IOException {
			assertOpen();
			this.delegate.write(b);
		}

		@Override
		public void write(@Nonnull byte[] b, int off, int len) throws IOException {
			assertOpen();
			this.delegate.write(b, off, len);
		}

		@Override
		public void flush() throws IOException {
			this.delegate.flush();
		}

		/**
		 * Refuses a write after the stream was closed or discarded. The delegate cannot be relied on for this: it is
		 * buffered, so a late write would quietly land in its buffer.
		 *
		 * @throws IOException if the stream is no longer open
		 */
		private void assertOpen() throws IOException {
			if (this.closed) {
				throw new IOException("Export stream is closed.");
			}
		}

		/**
		 * Closes the delegate and removes the temporary file without starting an upload.
		 *
		 * @return whether this call abandoned an open stream
		 */
		public boolean discard() {
			if (this.closed) {
				return false;
			}
			this.closed = true;
			try {
				this.delegate.close();
			} catch (Exception e) {
				log.error("Failed to close discarded S3 export: {}", this.path, e);
			}
			try {
				FileUtils.deleteFileIfExists(this.path);
			} catch (Exception e) {
				log.error("Failed to delete discarded S3 export: {}", this.path, e);
			}
			return true;
		}

		/**
		 * Closes the staging stream and initiates an asynchronous PUT. When the upload finishes, the upload future
		 * receives the descriptor or the request failure. A successful upload adds the export to the cache first,
		 * unless the service is closing or the file was deleted in the meantime.
		 */
		@Override
		public void close() {
			if (this.closed) {
				return;
			}
			this.closed = true;

			final PendingPublications publication = beginPublication(this.fileId);
			try {
				// Ensure all buffered content is written to temporary file
				this.delegate.close();

				// Prepare upload resources
				final File tmpFile = this.path.toFile();
				final long tmpFileSize = tmpFile.length();
				final BufferedInputStream bis = new BufferedInputStream(new FileInputStream(tmpFile));
				final PutObjectArgs.Builder putObjectArgsBuilder = PutObjectArgs.builder()
					.bucket(this.bucket)
					.object(this.objectKey)
					.stream(bis, tmpFileSize, PART_SIZE)
					.contentType(this.contentType)
					.userMetadata(this.userMetadata);
				if (isRegionValid(this.region)) {
					putObjectArgsBuilder.region(this.region);
				}

				// Start async upload, complete the future and clean resources on completion
				ExportS3Service.this.minioClient
					.putObject(putObjectArgsBuilder.build())
					.whenComplete((response, throwable) -> {
						try {
							if (throwable == null) {
								final FileForFetch fileForFetch = new FileForFetch(
									this.fileId,
									this.fileName,
									this.description,
									this.contentType,
									tmpFileSize,
									this.created,
									this.originTags
								);
								publishFile(publication, this.fileId, fileForFetch, this.objectKey, response.etag());
								this.fileForFetchFuture.complete(fileForFetch);
							} else {
								log.error("Failed to upload file to S3: {}", this.objectKey, throwable);
								final UnexpectedIOException exception = new UnexpectedIOException(
									"Failed to upload file to S3: " + throwable.getMessage(),
									"Failed to upload file to S3.",
									throwable
								);
								this.fileForFetchFuture.completeExceptionally(exception);
							}
						} finally {
							endPublication(this.fileId, publication);
							// Close the upload stream and delete temporary file
							IOUtils.closeQuietly(
								bis::close,
								() -> FileUtils.deleteFileIfExists(this.path)
							);
						}
					});
			} catch (Exception e) {
				endPublication(this.fileId, publication);
				log.error("Failed to initiate upload to S3: {}", this.objectKey, e);
				final UnexpectedIOException exception = new UnexpectedIOException(
					"Failed to upload file to S3: " + e.getMessage(),
					"Failed to upload file to S3.",
					e
				);
				this.fileForFetchFuture.completeExceptionally(exception);
				// Best-effort cleanup when async upload hasn't started
				IOUtils.closeQuietly(() -> FileUtils.deleteFileIfExists(this.path));
			}
		}

		/**
		 * Returns the size of the file represented by the output stream.
		 *
		 * @return The size of the file in bytes.
		 */
		public long size() {
			return this.path.toFile().length();
		}
	}

}
