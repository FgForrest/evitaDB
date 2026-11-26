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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.Task;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.http.StreamedFileEndpointResponse;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.InputStream;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Management operations of the system API that the REST and GraphQL APIs expose in the same way - starting a backup,
 * opening a file for download and presenting a task status. Keeps the APIs thin and their behaviour identical.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class SystemManagementService {
	/**
	 * Engine the operations run on.
	 */
	private final Evita evita;

	/**
	 * Creates the service for the given engine.
	 *
	 * @param evita engine the operations run on
	 */
	public SystemManagementService(@Nonnull Evita evita) {
		this.evita = evita;
	}

	/**
	 * Returns the file the task produced, if its result is a file - e.g. the archive of a finished backup.
	 *
	 * @param taskStatus status of the task
	 * @return the file, or `null` when the result is not a file
	 */
	@Nullable
	public static FileForFetch resultFile(@Nonnull TaskStatus<?, ?> taskStatus) {
		return taskStatus.result() instanceof FileForFetch file ? file : null;
	}

	/**
	 * Returns the textual representation of a result that is not a file.
	 *
	 * @param taskStatus status of the task
	 * @return the text, or `null` when the task has no result or the result is a file
	 */
	@Nullable
	public static String resultText(@Nonnull TaskStatus<?, ?> taskStatus) {
		final Object result = taskStatus.result();
		return result == null || result instanceof FileForFetch ? null : result.toString();
	}

	/**
	 * Returns the human-readable description of the settings of the task.
	 *
	 * @param taskStatus status of the task
	 * @return the description, or `null` when the task has no settings
	 */
	@Nullable
	public static String settingsText(@Nonnull TaskStatus<?, ?> taskStatus) {
		final Object settings = taskStatus.settings();
		return settings == null ? null : settings.toString();
	}

	/**
	 * Starts a backup of the catalog. The backup task is started through a read-write session, exactly as the gRPC
	 * API does, so a catalog that refuses such a session (e.g. a read-only one) refuses the backup synchronously.
	 *
	 * @param catalogName    name of the catalog to back up
	 * @param pastMoment     moment in the past to back up the catalog as of, `null` for the current state
	 * @param catalogVersion version of the catalog to back up, `null` for the current one
	 * @param includingWal   whether to include the write-ahead log
	 * @return the backup task, empty when the catalog does not exist
	 */
	@Nonnull
	public Optional<Task<?, FileForFetch>> backupCatalog(
		@Nonnull String catalogName,
		@Nullable OffsetDateTime pastMoment,
		@Nullable Long catalogVersion,
		boolean includingWal
	) {
		this.evita.assertActiveAndWritable();
		if (this.evita.getCatalogInstance(catalogName).isEmpty()) {
			return Optional.empty();
		}
		// the backup task outlives the session - the session only starts it
		try (final EvitaSessionContract session = this.evita.createReadWriteSession(catalogName)) {
			return Optional.of(session.backupCatalog(pastMoment, catalogVersion, includingWal));
		}
	}

	/**
	 * Starts a full backup of the catalog - see {@link #backupCatalog(String, OffsetDateTime, Long, boolean)}.
	 *
	 * @param catalogName name of the catalog to back up
	 * @return the backup task, empty when the catalog does not exist
	 */
	@Nonnull
	public Optional<Task<?, FileForFetch>> fullBackupCatalog(@Nonnull String catalogName) {
		this.evita.assertActiveAndWritable();
		if (this.evita.getCatalogInstance(catalogName).isEmpty()) {
			return Optional.empty();
		}
		try (final EvitaSessionContract session = this.evita.createReadWriteSession(catalogName)) {
			return Optional.of(session.fullBackupCatalog());
		}
	}

	/**
	 * Opens a file of the export storage for download. The file is opened right away, so that a missing file or
	 * a failure to open it (e.g. on object storage) is reported before any part of the response is written.
	 *
	 * @param fileId id of the file
	 * @return the response streaming the file, empty when the file does not exist
	 */
	@Nonnull
	public Optional<StreamedFileEndpointResponse> openFile(@Nonnull UUID fileId) {
		final Optional<FileForFetch> file = this.evita.management().getFileToFetch(fileId);
		if (file.isEmpty()) {
			return Optional.empty();
		}
		final InputStream inputStream;
		try {
			inputStream = this.evita.management().fetchFile(fileId);
		} catch (FileForFetchNotFoundException ex) {
			// removed by the retention of the export storage between the two calls
			return Optional.empty();
		}
		final FileForFetch theFile = file.get();
		return Optional.of(
			new StreamedFileEndpointResponse(
				inputStream, theFile.contentType(), theFile.totalSizeInBytes(), theFile.name()
			)
		);
	}

}
