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

package io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher;

import com.linecorp.armeria.server.ServiceRequestContext;
import graphql.schema.DataFetchingEnvironment;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.Task;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.core.Evita;
import io.evitadb.core.transaction.engine.EngineMutationProgressStatus;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.api.system.management.SystemManagementService;
import io.evitadb.externalApi.graphql.api.catalog.GraphQLContextKey;
import io.evitadb.externalApi.graphql.api.system.model.ManagementHeaderDescriptor;
import io.evitadb.externalApi.http.EndpointExecutionContext;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves the management fields of the GraphQL system API - backups, restores, server tasks and files of the export
 * storage - by delegating to the engine and to the logic shared with the REST API ({@link SystemManagementService}).
 *
 * A mutation that creates a task registers its cancellation for the case that the HTTP response cannot be delivered,
 * so that a client that saw the request fail does not leave a task running it knows nothing about.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class ManagementFields {
	/**
	 * Page size used when the client asks for none.
	 */
	private static final int DEFAULT_PAGE_SIZE = 20;
	/**
	 * Path of the file download route relative to the system API, `%s` stands for the id of the file.
	 */
	private static final String DOWNLOAD_PATH = "/files/%s/content";

	@Nonnull private final Evita evita;
	@Nonnull private final SystemManagementService managementService;

	/**
	 * Creates the resolvers.
	 *
	 * @param evita engine the fields operate on
	 */
	public ManagementFields(@Nonnull Evita evita) {
		this.evita = evita;
		this.managementService = new SystemManagementService(evita);
	}

	/**
	 * Starts a backup of a catalog. Fails when the catalog does not exist.
	 */
	@Nonnull
	public TaskStatus<?, ?> backupCatalog(@Nonnull DataFetchingEnvironment environment) {
		final String catalogName = requiredArgument(environment, ManagementHeaderDescriptor.CATALOG_NAME.name());
		final OffsetDateTime pastMoment = environment.getArgument(ManagementHeaderDescriptor.PAST_MOMENT.name());
		final Long catalogVersion = toLong(environment.getArgument(ManagementHeaderDescriptor.CATALOG_VERSION.name()));
		final Boolean includingWal = environment.getArgument(ManagementHeaderDescriptor.INCLUDING_WAL.name());
		return created(
			environment,
			this.managementService.backupCatalog(
					catalogName, pastMoment, catalogVersion, Boolean.TRUE.equals(includingWal)
				)
				.orElseThrow(() -> catalogNotFound(catalogName))
		);
	}

	/**
	 * Starts a full backup of a catalog. Fails when the catalog does not exist.
	 */
	@Nonnull
	public TaskStatus<?, ?> fullBackupCatalog(@Nonnull DataFetchingEnvironment environment) {
		final String catalogName = requiredArgument(environment, ManagementHeaderDescriptor.CATALOG_NAME.name());
		return created(
			environment,
			this.managementService.fullBackupCatalog(catalogName).orElseThrow(() -> catalogNotFound(catalogName))
		);
	}

	/**
	 * Restores a catalog from a file stored on the server.
	 */
	@Nonnull
	public TaskStatus<?, ?> restoreCatalogFromFile(@Nonnull DataFetchingEnvironment environment) {
		final String catalogName = requiredArgument(
			environment, ManagementHeaderDescriptor.RESTORED_CATALOG_NAME.name()
		);
		final UUID fileId = requiredArgument(environment, ManagementHeaderDescriptor.FILE_ID.name());
		return created(environment, this.evita.management().restoreCatalog(catalogName, fileId));
	}

	/**
	 * Restores a catalog to an earlier version.
	 */
	@Nonnull
	public TaskStatus<?, ?> restoreCatalogToVersion(@Nonnull DataFetchingEnvironment environment) {
		final String catalogName = requiredArgument(environment, ManagementHeaderDescriptor.CATALOG_NAME.name());
		final OffsetDateTime pastMoment = environment.getArgument(ManagementHeaderDescriptor.PAST_MOMENT.name());
		final Long catalogVersion = toLong(environment.getArgument(ManagementHeaderDescriptor.CATALOG_VERSION.name()));
		final String targetCatalogName = environment.getArgument(ManagementHeaderDescriptor.TARGET_CATALOG_NAME.name());
		return created(
			environment,
			this.evita.management().restoreCatalogToVersion(catalogName, pastMoment, catalogVersion, targetCatalogName)
		);
	}

	/**
	 * Cancels a task.
	 */
	@Nonnull
	public Boolean cancelTask(@Nonnull DataFetchingEnvironment environment) {
		final UUID taskId = requiredArgument(environment, ManagementHeaderDescriptor.TASK_ID.name());
		return this.evita.management().cancelTask(taskId);
	}

	/**
	 * Deletes a file of the export storage.
	 */
	@Nonnull
	public Boolean deleteFile(@Nonnull DataFetchingEnvironment environment) {
		final UUID fileId = requiredArgument(environment, ManagementHeaderDescriptor.FILE_ID.name());
		if (this.evita.management().getFileToFetch(fileId).isEmpty()) {
			return false;
		}
		try {
			this.evita.management().deleteFile(fileId);
			return true;
		} catch (FileForFetchNotFoundException ex) {
			// removed by the retention of the export storage meanwhile
			return false;
		}
	}

	/**
	 * Returns a page of task statuses.
	 */
	@Nonnull
	public PaginatedList<TaskStatus<?, ?>> tasks(@Nonnull DataFetchingEnvironment environment) {
		final String[] taskTypes = toStringArray(environment.getArgument(ManagementHeaderDescriptor.TASK_TYPES.name()));
		final Collection<?> states = environment.getArgument(ManagementHeaderDescriptor.STATES.name());
		final TaskSimplifiedState[] theStates = states == null ?
			new TaskSimplifiedState[0] :
			states.stream()
				.map(it -> it instanceof TaskSimplifiedState state ? state : TaskSimplifiedState.valueOf(it.toString()))
				.toArray(TaskSimplifiedState[]::new);
		return this.evita.management().listTaskStatuses(
			pageNumber(environment), pageSize(environment), taskTypes, theStates
		);
	}

	/**
	 * Returns the status of a task, or `null` when the server does not know it.
	 */
	@Nullable
	public TaskStatus<?, ?> task(@Nonnull DataFetchingEnvironment environment) {
		final UUID taskId = requiredArgument(environment, ManagementHeaderDescriptor.TASK_ID.name());
		return this.evita.management().getTaskStatus(taskId).orElse(null);
	}

	/**
	 * Returns a page of files of the export storage.
	 */
	@Nonnull
	public PaginatedList<FileForFetch> files(@Nonnull DataFetchingEnvironment environment) {
		final String[] origins = toStringArray(environment.getArgument(ManagementHeaderDescriptor.ORIGINS.name()));
		return this.evita.management().listFilesToFetch(
			pageNumber(environment), pageSize(environment),
			origins == null ? Set.of() : new HashSet<>(Arrays.asList(origins))
		);
	}

	/**
	 * Returns the metadata of a file, or `null` when it does not exist.
	 */
	@Nullable
	public FileForFetch file(@Nonnull DataFetchingEnvironment environment) {
		final UUID fileId = requiredArgument(environment, ManagementHeaderDescriptor.FILE_ID.name());
		return this.evita.management().getFileToFetch(fileId).orElse(null);
	}

	/**
	 * Returns the polled status of an engine operation, or `null` for an unknown or expired id.
	 */
	@Nullable
	public EngineMutationProgressStatus engineMutationProgress(@Nonnull DataFetchingEnvironment environment) {
		final UUID progressId = requiredArgument(environment, ManagementHeaderDescriptor.PROGRESS_ID.name());
		return this.evita.getEngineMutationProgressStatus(progressId).orElse(null);
	}

	/**
	 * Returns the URL the contents of the file (the source of the environment) are downloaded from - a path absolute
	 * to the server, next to the GraphQL system API the request came to.
	 */
	@Nonnull
	public static String downloadUrl(@Nonnull DataFetchingEnvironment environment) {
		final FileForFetch file = Objects.requireNonNull(environment.getSource());
		final ServiceRequestContext requestContext = environment.getGraphQlContext()
			.get(GraphQLContextKey.SERVICE_REQUEST_CONTEXT);
		String apiPath = requestContext == null ? "" : requestContext.path();
		if (apiPath.endsWith("/")) {
			apiPath = apiPath.substring(0, apiPath.length() - 1);
		}
		return apiPath + DOWNLOAD_PATH.formatted(file.fileId());
	}

	/**
	 * Returns whether the polled engine operation (the source of the environment) failed.
	 */
	@Nonnull
	public static Boolean engineMutationFailed(@Nonnull DataFetchingEnvironment environment) {
		final EngineMutationProgressStatus status = Objects.requireNonNull(environment.getSource());
		return status.status() == EngineMutationProgressStatus.Status.FAILED;
	}

	/**
	 * Registers the cancellation of the created task for the case that the response cannot be delivered, and returns
	 * its status.
	 */
	@Nonnull
	private TaskStatus<?, ?> created(@Nonnull DataFetchingEnvironment environment, @Nonnull Task<?, ?> task) {
		final TaskStatus<?, ?> status = task.getStatus();
		final EndpointExecutionContext executionContext = environment.getGraphQlContext()
			.get(GraphQLContextKey.ENDPOINT_EXECUTION_CONTEXT);
		if (executionContext != null) {
			final UUID taskId = status.taskId();
			executionContext.addUndeliveredResponseCallback(() -> this.evita.management().cancelTask(taskId));
		}
		return status;
	}

	/**
	 * Returns the requested page number, 1 by default.
	 */
	private static int pageNumber(@Nonnull DataFetchingEnvironment environment) {
		final int pageNumber = Optional.ofNullable(
				(Integer) environment.getArgument(ManagementHeaderDescriptor.PAGE_NUMBER.name())
			)
			.orElse(1);
		Assert.isTrue(pageNumber >= 1, "Page number must be at least 1, but was " + pageNumber + ".");
		return pageNumber;
	}

	/**
	 * Returns the requested page size, {@link #DEFAULT_PAGE_SIZE} by default.
	 */
	private static int pageSize(@Nonnull DataFetchingEnvironment environment) {
		final int pageSize = Optional.ofNullable(
				(Integer) environment.getArgument(ManagementHeaderDescriptor.PAGE_SIZE.name())
			)
			.orElse(DEFAULT_PAGE_SIZE);
		Assert.isTrue(pageSize >= 1, "Page size must be at least 1, but was " + pageSize + ".");
		return pageSize;
	}

	/**
	 * Returns a required argument.
	 */
	@Nonnull
	private static <T> T requiredArgument(@Nonnull DataFetchingEnvironment environment, @Nonnull String name) {
		return Objects.requireNonNull(environment.getArgument(name), () -> "Argument `" + name + "` is required.");
	}

	/**
	 * Converts a list argument of strings into an array.
	 */
	@Nullable
	private static String[] toStringArray(@Nullable Object value) {
		if (value == null) {
			return null;
		} else if (value instanceof String[] array) {
			return array;
		} else if (value instanceof Collection<?> collection) {
			return collection.stream().map(Object::toString).toArray(String[]::new);
		} else {
			return new String[]{value.toString()};
		}
	}

	/**
	 * Converts a numeric argument into a long.
	 */
	@Nullable
	private static Long toLong(@Nullable Object value) {
		return value == null ? null : ((Number) value).longValue();
	}

	/**
	 * Creates the error reporting a missing catalog.
	 */
	@Nonnull
	private static EvitaInvalidUsageException catalogNotFound(@Nonnull String catalogName) {
		return new EvitaInvalidUsageException("Catalog `" + catalogName + "` doesn't exist.");
	}
}
