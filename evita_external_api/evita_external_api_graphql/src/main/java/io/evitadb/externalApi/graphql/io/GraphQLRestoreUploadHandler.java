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

package io.evitadb.externalApi.graphql.io;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.armeria.common.HttpData;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpResponseWriter;
import com.linecorp.armeria.common.QueryParams;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.system.management.RestoreUploadService;
import io.evitadb.externalApi.api.system.management.RestoreUploadService.RestoreUploadChunk;
import io.evitadb.externalApi.api.system.management.RestoreUploadService.RestoreUploadResult;
import io.evitadb.externalApi.api.system.management.SystemManagementService;
import io.evitadb.externalApi.api.system.model.task.FileForFetchDescriptor;
import io.evitadb.externalApi.api.system.model.task.RestoreUploadResultDescriptor;
import io.evitadb.externalApi.api.system.model.task.TaskStatusDescriptor;
import io.evitadb.externalApi.exception.ExternalApiInternalError;
import io.evitadb.externalApi.exception.ExternalApiInvalidUsageException;
import io.evitadb.externalApi.graphql.exception.GraphQLInternalError;
import io.evitadb.externalApi.graphql.exception.GraphQLInvalidUsageException;
import io.evitadb.externalApi.http.EndpointHandler;
import io.evitadb.externalApi.http.EndpointResponse;
import io.evitadb.externalApi.http.MimeTypes;
import io.evitadb.externalApi.http.NotFoundEndpointResponse;
import io.evitadb.externalApi.http.SuccessEndpointResponse;
import io.evitadb.utils.UUIDUtil;
import io.netty.channel.EventLoop;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Plain HTTP route next to the GraphQL system API accepting one chunk of an uploaded backup archive
 * (`POST /gql/system/catalogs-async/restore-upload`) - GraphQL cannot transfer binary data. The contract is the same
 * as of the REST endpoint: the body is the binary chunk, `catalogName`, `totalSizeInBytes`, `fileId` and `offset`
 * travel in the query, and the response is a JSON object with `fileId`, `read` and the status of the restore `task`.
 * The protocol itself is implemented by {@link RestoreUploadService}, shared by all APIs.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class GraphQLRestoreUploadHandler extends EndpointHandler<GraphQLSchemaEndpointExecutionContext> {
	/**
	 * Names of the query parameters, the same as of the REST endpoint.
	 */
	public static final String CATALOG_NAME_PARAMETER = "catalogName";
	public static final String TOTAL_SIZE_IN_BYTES_PARAMETER = "totalSizeInBytes";
	public static final String FILE_ID_PARAMETER = "fileId";
	public static final String OFFSET_PARAMETER = "offset";

	@Nonnull private final Evita evita;
	@Nonnull private final ObjectMapper objectMapper;
	@Nonnull private final RestoreUploadService restoreUploadService;

	/**
	 * Creates the instance.
	 */
	public GraphQLRestoreUploadHandler(@Nonnull Evita evita, @Nonnull ObjectMapper objectMapper) {
		this.evita = evita;
		this.objectMapper = objectMapper;
		this.restoreUploadService = new RestoreUploadService(evita);
	}

	@Nonnull
	@Override
	protected GraphQLSchemaEndpointExecutionContext createExecutionContext(
		@Nonnull HttpRequest httpRequest,
		@Nonnull ServiceRequestContext serviceRequestContext
	) {
		return new GraphQLSchemaEndpointExecutionContext(httpRequest, this.evita, serviceRequestContext);
	}

	@Nonnull
	@Override
	protected CompletableFuture<EndpointResponse> doHandleRequest(
		@Nonnull GraphQLSchemaEndpointExecutionContext executionContext
	) {
		final QueryParams query = QueryParams.fromQueryString(executionContext.serviceRequestContext().query());
		final String catalogName = requiredParameter(query, CATALOG_NAME_PARAMETER);
		final long totalSizeInBytes = parseLong(requiredParameter(query, TOTAL_SIZE_IN_BYTES_PARAMETER));
		final String fileIdValue = query.get(FILE_ID_PARAMETER);
		final UUID fileId = fileIdValue == null ? null : parseUuid(fileIdValue);
		final String offsetValue = query.get(OFFSET_PARAMETER);
		final Long offset = offsetValue == null ? null : parseLong(offsetValue);

		return readRawRequestBodyBytes(executionContext)
			.thenCompose(chunk -> executionContext.executeAsyncInTransactionThreadPoolDetached(
				() -> {
					final RestoreUploadResult result;
					try {
						result = this.restoreUploadService.acceptChunk(
							catalogName, totalSizeInBytes, fileId, offset, RestoreUploadChunk.of(chunk)
						);
					} catch (FileForFetchNotFoundException ex) {
						return new NotFoundEndpointResponse();
					}
					if (fileId == null) {
						// the client never learns the id of an upload whose first response is lost
						final UUID taskId = result.task().taskId();
						executionContext.addUndeliveredResponseCallback(
							() -> this.evita.management().cancelTask(taskId)
						);
					}
					return new SuccessEndpointResponse(toJson(result));
				}
			));
	}

	@Nonnull
	@Override
	public Set<HttpMethod> getSupportedHttpMethods() {
		return Set.of(HttpMethod.POST);
	}

	@Nonnull
	@Override
	public Set<String> getSupportedRequestContentTypes() {
		return Set.of(MimeTypes.APPLICATION_OCTET_STREAM);
	}

	@Nonnull
	@Override
	public LinkedHashSet<String> getSupportedResponseContentTypes() {
		return new LinkedHashSet<>(List.of(MimeTypes.APPLICATION_JSON));
	}

	@Override
	protected void writeResponse(
		@Nonnull GraphQLSchemaEndpointExecutionContext executionContext,
		@Nonnull HttpResponseWriter responseWriter,
		@Nonnull Object result,
		@Nonnull EventLoop eventExecutor
	) {
		try {
			responseWriter.write(HttpData.copyOf(this.objectMapper.writeValueAsBytes(result)));
		} catch (JsonProcessingException e) {
			throw new GraphQLInternalError("Could not serialize the upload result: " + e.getMessage(), e);
		}
	}

	@Nonnull
	@Override
	protected <T extends ExternalApiInternalError> T createInternalError(@Nonnull String message) {
		//noinspection unchecked
		return (T) new GraphQLInternalError(message);
	}

	@Nonnull
	@Override
	protected <T extends ExternalApiInternalError> T createInternalError(
		@Nonnull String message,
		@Nonnull Throwable cause
	) {
		//noinspection unchecked
		return (T) new GraphQLInternalError(message, cause);
	}

	@Nonnull
	@Override
	protected <T extends ExternalApiInvalidUsageException> T createInvalidUsageException(@Nonnull String message) {
		//noinspection unchecked
		return (T) new GraphQLInvalidUsageException(message);
	}

	/**
	 * Converts the result of a chunk into the JSON structure described by {@link RestoreUploadResultDescriptor}.
	 */
	@Nonnull
	private static Map<String, Object> toJson(@Nonnull RestoreUploadResult result) {
		final Map<String, Object> json = new LinkedHashMap<>(4);
		json.put(RestoreUploadResultDescriptor.FILE_ID.name(), result.fileId().toString());
		// numbers of the `Long` range travel as strings, exactly as the REST API serializes them
		json.put(RestoreUploadResultDescriptor.READ.name(), String.valueOf(result.read()));
		json.put(RestoreUploadResultDescriptor.TASK.name(), toJson(result.task()));
		return json;
	}

	/**
	 * Converts a task status into the JSON structure described by {@link TaskStatusDescriptor}. The stack trace of
	 * a failure is never included.
	 */
	@Nonnull
	private static Map<String, Object> toJson(@Nonnull TaskStatus<?, ?> status) {
		final Map<String, Object> json = new LinkedHashMap<>(16);
		json.put(TaskStatusDescriptor.TASK_TYPE.name(), status.taskType());
		json.put(TaskStatusDescriptor.TASK_NAME.name(), status.taskName());
		json.put(TaskStatusDescriptor.TASK_ID.name(), status.taskId().toString());
		json.put(TaskStatusDescriptor.CATALOG_NAME.name(), status.catalogName());
		json.put(TaskStatusDescriptor.CREATED.name(), toText(status.created()));
		json.put(TaskStatusDescriptor.ISSUED.name(), toText(status.issued()));
		json.put(TaskStatusDescriptor.STARTED.name(), toText(status.started()));
		json.put(TaskStatusDescriptor.FINISHED.name(), toText(status.finished()));
		json.put(TaskStatusDescriptor.SIMPLIFIED_STATE.name(), status.simplifiedState().name());
		json.put(TaskStatusDescriptor.PROGRESS.name(), status.progress());
		json.put(TaskStatusDescriptor.SETTINGS.name(), SystemManagementService.settingsText(status));
		final FileForFetch file = SystemManagementService.resultFile(status);
		json.put(TaskStatusDescriptor.RESULT_FILE.name(), file == null ? null : toJson(file));
		json.put(TaskStatusDescriptor.RESULT_TEXT.name(), SystemManagementService.resultText(status));
		json.put(TaskStatusDescriptor.PUBLIC_EXCEPTION_MESSAGE.name(), status.publicExceptionMessage());
		json.put(TaskStatusDescriptor.TRAITS.name(), status.traits().stream().map(Enum::name).toList());
		return json;
	}

	/**
	 * Converts a file into the JSON structure described by {@link FileForFetchDescriptor}.
	 */
	@Nonnull
	private static Map<String, Object> toJson(@Nonnull FileForFetch file) {
		final Map<String, Object> json = new LinkedHashMap<>(8);
		json.put(FileForFetchDescriptor.FILE_ID.name(), file.fileId().toString());
		json.put(FileForFetchDescriptor.NAME.name(), file.name());
		json.put(FileForFetchDescriptor.DESCRIPTION.name(), file.description());
		json.put(FileForFetchDescriptor.CONTENT_TYPE.name(), file.contentType());
		json.put(FileForFetchDescriptor.TOTAL_SIZE_IN_BYTES.name(), String.valueOf(file.totalSizeInBytes()));
		json.put(FileForFetchDescriptor.CREATED.name(), toText(file.created()));
		json.put(FileForFetchDescriptor.ORIGIN.name(), file.origin());
		return json;
	}

	/**
	 * Formats a moment as ISO-8601, `null` for `null`.
	 */
	@Nullable
	private static String toText(@Nullable OffsetDateTime moment) {
		return moment == null ? null : moment.toString();
	}

	/**
	 * Returns a required query parameter, refusing the request when it is missing.
	 */
	@Nonnull
	private static String requiredParameter(@Nonnull QueryParams query, @Nonnull String name) {
		final String value = query.get(name);
		if (value == null) {
			throw new GraphQLInvalidUsageException("Query parameter `" + name + "` is required.");
		}
		return value;
	}

	/**
	 * Parses a numeric query parameter, refusing the request when it is malformed.
	 */
	private static long parseLong(@Nonnull String value) {
		try {
			return Long.parseLong(value);
		} catch (NumberFormatException ex) {
			throw new GraphQLInvalidUsageException("Invalid number `" + value + "`.");
		}
	}

	/**
	 * Parses an id query parameter, refusing the request when it is malformed.
	 */
	@Nonnull
	private static UUID parseUuid(@Nonnull String value) {
		try {
			return UUIDUtil.uuid(value);
		} catch (IllegalArgumentException ex) {
			throw new GraphQLInvalidUsageException("Invalid file id `" + value + "`.");
		}
	}
}
