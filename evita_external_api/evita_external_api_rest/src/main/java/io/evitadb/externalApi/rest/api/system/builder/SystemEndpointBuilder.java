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

package io.evitadb.externalApi.rest.api.system.builder;

import io.evitadb.externalApi.api.model.EndpointDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.system.model.CatalogUnionDescriptor;
import io.evitadb.externalApi.api.system.management.TaskStatusWatcher;
import io.evitadb.externalApi.api.system.model.progress.EngineMutationProgressHandleDescriptor;
import io.evitadb.externalApi.api.system.model.progress.EngineMutationProgressStatusDescriptor;
import io.evitadb.externalApi.api.system.model.task.FileForFetchDescriptor;
import io.evitadb.externalApi.api.system.model.task.FileForFetchPageDescriptor;
import io.evitadb.externalApi.api.system.model.task.RestoreUploadResultDescriptor;
import io.evitadb.externalApi.api.system.model.task.TaskStatusDescriptor;
import io.evitadb.externalApi.api.system.model.task.TaskStatusPageDescriptor;
import io.evitadb.externalApi.http.MimeTypes;
import io.evitadb.externalApi.rest.api.dataType.DataTypesConverter;
import io.evitadb.externalApi.rest.api.model.PropertyDescriptorToOpenApiOperationPathParameterTransformer;
import io.evitadb.externalApi.rest.api.model.PropertyDescriptorToOpenApiOperationQueryParameterTransformer;
import io.evitadb.externalApi.rest.api.model.RestRootDescriptor;
import io.evitadb.externalApi.rest.api.openApi.OpenApiBinary;
import io.evitadb.externalApi.rest.api.openApi.OpenApiEndpointParameter;
import io.evitadb.externalApi.rest.api.openApi.OpenApiSimpleType;
import io.evitadb.externalApi.rest.api.openApi.OpenApiSystemEndpoint;
import io.evitadb.externalApi.rest.api.openApi.OpenApiVoid;
import io.evitadb.externalApi.rest.api.resolver.endpoint.OpenApiSpecificationHandler;
import io.evitadb.externalApi.rest.api.system.model.BackupCatalogRequestDescriptor;
import io.evitadb.externalApi.rest.api.system.model.CatalogsHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.CancelTaskEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.DeleteFileEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.DownloadFileEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.GetEngineMutationProgressEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.GetFileEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.GetTaskEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.ListFilesEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.ListTasksEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.RestoreCatalogUploadEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.RestoreCatalogRequestDescriptor;
import io.evitadb.externalApi.rest.api.system.model.RestoreCatalogToVersionRequestDescriptor;
import io.evitadb.externalApi.rest.api.system.model.CreateCatalogRequestDescriptor;
import io.evitadb.externalApi.rest.api.system.model.LivenessDescriptor;
import io.evitadb.externalApi.rest.api.system.model.SystemRootDescriptor;
import io.evitadb.externalApi.rest.api.system.model.UpdateCatalogRequestDescriptor;
import io.evitadb.externalApi.rest.api.system.resolver.endpoint.*;
import io.evitadb.externalApi.rest.io.RestEndpointHandler;
import io.swagger.v3.oas.models.PathItem.HttpMethod;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import java.util.function.Function;

import static io.evitadb.externalApi.rest.api.openApi.OpenApiAccepted.accepted;
import static io.evitadb.externalApi.rest.api.openApi.OpenApiAccepted.acceptedWithLocation;
import static io.evitadb.externalApi.rest.api.openApi.OpenApiArray.arrayOf;
import static io.evitadb.externalApi.rest.api.openApi.OpenApiNonNull.nonNull;
import static io.evitadb.externalApi.rest.api.openApi.OpenApiSystemEndpoint.newSystemEndpoint;
import static io.evitadb.externalApi.rest.api.openApi.OpenApiTypeReference.typeRefTo;

/**
 * Creates OpenAPI {@link io.evitadb.externalApi.rest.api.openApi.OpenApiEndpoint} for each schema API endpoint.
 * for requests processing.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 */
@RequiredArgsConstructor
public class SystemEndpointBuilder {

	/**
	 * Path item introducing a catalog action.
	 */
	private static final String ACTIONS_PATH_ITEM = "actions";
	/**
	 * Path item of the `duplicate` catalog action.
	 */
	private static final String DUPLICATE_ACTION = "duplicate";
	/**
	 * Path item of the `replace` catalog action.
	 */
	private static final String REPLACE_ACTION = "replace";
	/**
	 * Path item of the engine mutation progress WebSocket under `catalogs-async`.
	 */
	private static final String PROGRESS_PATH_ITEM = "progress";

	/**
	 * Path item of the backup catalog action.
	 */
	private static final String BACKUP_ACTION = "backup";
	/**
	 * Path item of the full backup catalog action.
	 */
	private static final String FULL_BACKUP_ACTION = "full-backup";
	/**
	 * Path item of the restore-to-version catalog action.
	 */
	private static final String RESTORE_TO_VERSION_ACTION = "restore-to-version";
	/**
	 * Path item of the restore of a catalog from a file stored on the server, under `catalogs-async`.
	 */
	private static final String RESTORE_PATH_ITEM = "restore";
	/**
	 * Path item of the chunked upload of a backup archive, under `catalogs-async`.
	 */
	private static final String RESTORE_UPLOAD_PATH_ITEM = "restore-upload";
	/**
	 * Path item of the contents of a file.
	 */
	private static final String CONTENT_PATH_ITEM = "content";
	/**
	 * Description of the `Location` header of a `202 Accepted` response of an endpoint creating a server task.
	 */
	private static final String TASK_LOCATION_DESCRIPTION =
		"Path of the status of the created task (`/tasks/{taskId}`) relative to the server.";

	@Nonnull private final PropertyDescriptorToOpenApiOperationPathParameterTransformer operationPathParameterBuilderTransformer;
	@Nonnull
	private final PropertyDescriptorToOpenApiOperationQueryParameterTransformer
		operationQueryParameterBuilderTransformer;
	/**
	 * Server-wide bridge pushing status changes of server tasks, used by the task status stream.
	 */
	@Nonnull private final TaskStatusWatcher taskStatusWatcher;

	@Nonnull
	public OpenApiSystemEndpoint buildOpenApiSpecificationEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(RestRootDescriptor.OPEN_API_SPECIFICATION.urlPathItem()))
			.method(HttpMethod.GET)
			.operationId(RestRootDescriptor.OPEN_API_SPECIFICATION.operation())
			.description(RestRootDescriptor.OPEN_API_SPECIFICATION.description())
			.successResponse(nonNull(DataTypesConverter.getOpenApiScalar(String.class)))
			.handler(OpenApiSpecificationHandler::new)
			.build();
	}

	@Nonnull
	public OpenApiSystemEndpoint buildLivenessEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.LIVENESS.urlPathItem()))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.LIVENESS.operation())
			.description(SystemRootDescriptor.LIVENESS.description())
			.successResponse(nonNull(typeRefTo(LivenessDescriptor.THIS.name())))
			.handler(LivenessHandler::new)
			.build();
	}

	@Nonnull
	public OpenApiSystemEndpoint buildGetCatalogEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.GET_CATALOG.urlPathItem())
				.paramItem(CatalogsHeaderDescriptor.NAME.to(this.operationPathParameterBuilderTransformer)))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.GET_CATALOG.operation())
			.description(SystemRootDescriptor.GET_CATALOG.description())
			.successResponse(typeRefTo(CatalogUnionDescriptor.THIS.name()))
			.handler(GetCatalogHandler::new)
			.build();
	}

	@Nonnull
	public OpenApiSystemEndpoint buildListCatalogsEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.LIST_CATALOGS.urlPathItem()))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.LIST_CATALOGS.operation())
			.description(SystemRootDescriptor.LIST_CATALOGS.description())
			.successResponse(nonNull(arrayOf(typeRefTo(CatalogUnionDescriptor.THIS.name()))))
			.handler(ListCatalogsHandler::new)
			.build();
	}

	@Nonnull
	public OpenApiSystemEndpoint buildCreateCatalogEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.CREATE_CATALOG.urlPathItem()))
			.method(HttpMethod.POST)
			.operationId(SystemRootDescriptor.CREATE_CATALOG.operation())
			.description(SystemRootDescriptor.CREATE_CATALOG.description())
			.requestBody(typeRefTo(CreateCatalogRequestDescriptor.THIS.name()))
			.successResponse(nonNull(typeRefTo(CatalogUnionDescriptor.THIS.name())))
			.handler(CreateCatalogHandler::new)
			.build();
	}

	/**
	 * Builds the blocking (`/catalogs/{name}`) or the asynchronous (`/catalogs-async/{name}`) catalog update endpoint.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildUpdateCatalogEndpoint(boolean async) {
		final EndpointDescriptor endpoint = async ?
			SystemRootDescriptor.UPDATE_CATALOG_ASYNC : SystemRootDescriptor.UPDATE_CATALOG;
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(endpoint.urlPathItem())
				.paramItem(CatalogsHeaderDescriptor.NAME.to(this.operationPathParameterBuilderTransformer)))
			.method(HttpMethod.PATCH)
			.operationId(endpoint.operation())
			.description(endpoint.description())
			.requestBody(typeRefTo(UpdateCatalogRequestDescriptor.THIS.name()))
			.successResponse(engineOperationResponse(async))
			.handler(ctx -> new UpdateCatalogHandler(ctx, async))
			.build();
	}

	/**
	 * Builds the blocking (`/catalogs/{name}`) or the asynchronous (`/catalogs-async/{name}`) catalog delete endpoint.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildDeleteCatalogEndpoint(boolean async) {
		final EndpointDescriptor endpoint = async ?
			SystemRootDescriptor.DELETE_CATALOG_ASYNC : SystemRootDescriptor.DELETE_CATALOG;
		final OpenApiSystemEndpoint.Builder builder = newSystemEndpoint()
			.path(p -> p
				.staticItem(endpoint.urlPathItem())
				.paramItem(CatalogsHeaderDescriptor.NAME.to(this.operationPathParameterBuilderTransformer)))
			.method(HttpMethod.DELETE)
			.operationId(endpoint.operation())
			.description(endpoint.description())
			.handler(ctx -> new DeleteCatalogHandler(ctx, async));
		if (async) {
			builder.successResponse(accepted(nonNull(typeRefTo(EngineMutationProgressHandleDescriptor.THIS.name()))));
		}
		return builder.build();
	}

	/**
	 * Builds the blocking or the asynchronous `duplicate` catalog action endpoint.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildDuplicateCatalogEndpoint(boolean async) {
		return buildCatalogActionEndpoint(
			async ? SystemRootDescriptor.DUPLICATE_CATALOG_ASYNC : SystemRootDescriptor.DUPLICATE_CATALOG,
			DUPLICATE_ACTION,
			async,
			ctx -> new DuplicateCatalogHandler(ctx, async)
		);
	}

	/**
	 * Builds the blocking or the asynchronous `replace` catalog action endpoint.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildReplaceCatalogEndpoint(boolean async) {
		return buildCatalogActionEndpoint(
			async ? SystemRootDescriptor.REPLACE_CATALOG_ASYNC : SystemRootDescriptor.REPLACE_CATALOG,
			REPLACE_ACTION,
			async,
			ctx -> new ReplaceCatalogHandler(ctx, async)
		);
	}

	/**
	 * Builds the WebSocket endpoint streaming the progress of an engine operation.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildEngineMutationProgressEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.ENGINE_MUTATION_PROGRESS.urlPathItem())
				.staticItem(PROGRESS_PATH_ITEM))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.ENGINE_MUTATION_PROGRESS.operation())
			.description(SystemRootDescriptor.ENGINE_MUTATION_PROGRESS.description())
			.successResponse(OpenApiVoid.INSTANCE)
			.handler(EngineMutationProgressStreamHandler::new)
			.build();
	}

	/**
	 * Builds an endpoint of a catalog action: `POST /{catalogs|catalogs-async}/{name}/actions/{action}/{newName}`.
	 */
	@Nonnull
	private OpenApiSystemEndpoint buildCatalogActionEndpoint(
		@Nonnull EndpointDescriptor endpoint,
		@Nonnull String action,
		boolean async,
		@Nonnull Function<SystemRestHandlingContext, RestEndpointHandler<SystemRestHandlingContext>> handlerBuilder
	) {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(endpoint.urlPathItem())
				.paramItem(CatalogsHeaderDescriptor.NAME.to(this.operationPathParameterBuilderTransformer))
				.staticItem(ACTIONS_PATH_ITEM)
				.staticItem(action)
				.paramItem(CatalogsHeaderDescriptor.NEW_NAME.to(this.operationPathParameterBuilderTransformer)))
			.method(HttpMethod.POST)
			.operationId(endpoint.operation())
			.description(endpoint.description())
			.successResponse(engineOperationResponse(async))
			.handler(handlerBuilder)
			.build();
	}

	/**
	 * Response of an engine operation endpoint: the resulting catalog for the blocking variant, `202 Accepted` with
	 * a progress handle for the asynchronous one. Neither is wrapped in `nonNull` as a whole, so that the operation
	 * documents the `404` both answer for a missing catalog.
	 */
	@Nonnull
	private static OpenApiSimpleType engineOperationResponse(boolean async) {
		return async ?
			accepted(nonNull(typeRefTo(EngineMutationProgressHandleDescriptor.THIS.name()))) :
			typeRefTo(CatalogUnionDescriptor.THIS.name());
	}

	/**
	 * Builds the endpoint polling the status of an engine operation: `GET /catalogs-async/progress/{progressId}`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildGetEngineMutationProgressEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.GET_ENGINE_MUTATION_PROGRESS.urlPathItem())
				.staticItem(PROGRESS_PATH_ITEM)
				.paramItem(
					GetEngineMutationProgressEndpointHeaderDescriptor.PROGRESS_ID
						.to(this.operationPathParameterBuilderTransformer)
				))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.GET_ENGINE_MUTATION_PROGRESS.operation())
			.description(SystemRootDescriptor.GET_ENGINE_MUTATION_PROGRESS.description())
			.successResponse(typeRefTo(EngineMutationProgressStatusDescriptor.THIS.name()))
			.handler(GetEngineMutationProgressHandler::new)
			.build();
	}

	/**
	 * Builds the backup or full backup endpoint: `POST /catalogs-async/{name}/actions/{backup|full-backup}`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildBackupCatalogEndpoint(boolean full) {
		final EndpointDescriptor endpoint = full ?
			SystemRootDescriptor.FULL_BACKUP_CATALOG : SystemRootDescriptor.BACKUP_CATALOG;
		final OpenApiSystemEndpoint.Builder builder = newSystemEndpoint()
			.path(p -> p
				.staticItem(endpoint.urlPathItem())
				.paramItem(CatalogsHeaderDescriptor.NAME.to(this.operationPathParameterBuilderTransformer))
				.staticItem(ACTIONS_PATH_ITEM)
				.staticItem(full ? FULL_BACKUP_ACTION : BACKUP_ACTION))
			.method(HttpMethod.POST)
			.operationId(endpoint.operation())
			.description(endpoint.description())
			.successResponse(taskAcceptedResponse())
			.handler(ctx -> new BackupCatalogHandler(ctx, full));
		if (!full) {
			builder.requestBody(typeRefTo(BackupCatalogRequestDescriptor.THIS.name()));
		}
		return builder.build();
	}

	/**
	 * Builds the endpoint restoring a catalog from a file stored on the server: `POST /catalogs-async/restore`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildRestoreCatalogEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.RESTORE_CATALOG.urlPathItem())
				.staticItem(RESTORE_PATH_ITEM))
			.method(HttpMethod.POST)
			.operationId(SystemRootDescriptor.RESTORE_CATALOG.operation())
			.description(SystemRootDescriptor.RESTORE_CATALOG.description())
			.requestBody(typeRefTo(RestoreCatalogRequestDescriptor.THIS.name()))
			.successResponse(taskAcceptedResponse())
			.handler(RestoreCatalogHandler::new)
			.build();
	}

	/**
	 * Builds the endpoint restoring a catalog to an earlier version:
	 * `POST /catalogs-async/{name}/actions/restore-to-version`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildRestoreCatalogToVersionEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.RESTORE_CATALOG_TO_VERSION.urlPathItem())
				.paramItem(CatalogsHeaderDescriptor.NAME.to(this.operationPathParameterBuilderTransformer))
				.staticItem(ACTIONS_PATH_ITEM)
				.staticItem(RESTORE_TO_VERSION_ACTION))
			.method(HttpMethod.POST)
			.operationId(SystemRootDescriptor.RESTORE_CATALOG_TO_VERSION.operation())
			.description(SystemRootDescriptor.RESTORE_CATALOG_TO_VERSION.description())
			.requestBody(typeRefTo(RestoreCatalogToVersionRequestDescriptor.THIS.name()))
			.successResponse(taskAcceptedResponse())
			.handler(RestoreCatalogToVersionHandler::new)
			.build();
	}

	/**
	 * Builds the endpoint accepting one chunk of an uploaded backup archive: `POST /catalogs-async/restore-upload`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildRestoreCatalogUploadEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.RESTORE_CATALOG_UPLOAD.urlPathItem())
				.staticItem(RESTORE_UPLOAD_PATH_ITEM))
			.method(HttpMethod.POST)
			.operationId(SystemRootDescriptor.RESTORE_CATALOG_UPLOAD.operation())
			.description(SystemRootDescriptor.RESTORE_CATALOG_UPLOAD.description())
			.queryParameter(queryParameter(RestoreCatalogUploadEndpointHeaderDescriptor.CATALOG_NAME))
			.queryParameter(queryParameter(RestoreCatalogUploadEndpointHeaderDescriptor.TOTAL_SIZE_IN_BYTES))
			.queryParameter(queryParameter(RestoreCatalogUploadEndpointHeaderDescriptor.FILE_ID))
			.queryParameter(queryParameter(RestoreCatalogUploadEndpointHeaderDescriptor.OFFSET))
			.requestBody(OpenApiBinary.INSTANCE)
			.requestBodyMediaType(MimeTypes.APPLICATION_OCTET_STREAM)
			.successResponse(typeRefTo(RestoreUploadResultDescriptor.THIS.name()))
			.handler(RestoreCatalogUploadHandler::new)
			.build();
	}

	/**
	 * Builds the endpoint listing task statuses: `GET /tasks`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildListTasksEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.LIST_TASKS.urlPathItem()))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.LIST_TASKS.operation())
			.description(SystemRootDescriptor.LIST_TASKS.description())
			.queryParameter(queryParameter(ListTasksEndpointHeaderDescriptor.PAGE_NUMBER))
			.queryParameter(queryParameter(ListTasksEndpointHeaderDescriptor.PAGE_SIZE))
			.queryParameter(queryParameter(ListTasksEndpointHeaderDescriptor.TASK_TYPE))
			.queryParameter(queryParameter(ListTasksEndpointHeaderDescriptor.STATE))
			.successResponse(nonNull(typeRefTo(TaskStatusPageDescriptor.THIS.name())))
			.handler(ListTasksHandler::new)
			.build();
	}

	/**
	 * Builds the endpoint returning one task status: `GET /tasks/{taskId}`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildGetTaskEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.GET_TASK.urlPathItem())
				.paramItem(GetTaskEndpointHeaderDescriptor.TASK_ID.to(this.operationPathParameterBuilderTransformer)))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.GET_TASK.operation())
			.description(SystemRootDescriptor.GET_TASK.description())
			.successResponse(typeRefTo(TaskStatusDescriptor.THIS.name()))
			.handler(GetTaskHandler::new)
			.build();
	}

	/**
	 * Builds the endpoint cancelling a task: `DELETE /tasks/{taskId}`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildCancelTaskEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.CANCEL_TASK.urlPathItem())
				.paramItem(
					CancelTaskEndpointHeaderDescriptor.TASK_ID.to(this.operationPathParameterBuilderTransformer)
				))
			.method(HttpMethod.DELETE)
			.operationId(SystemRootDescriptor.CANCEL_TASK.operation())
			.description(SystemRootDescriptor.CANCEL_TASK.description())
			.successResponse(DataTypesConverter.getOpenApiScalar(Boolean.class))
			.handler(CancelTaskHandler::new)
			.build();
	}

	/**
	 * Builds the WebSocket endpoint streaming the status of a task: `GET /tasks/progress`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildTaskStatusProgressEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.TASK_STATUS_PROGRESS.urlPathItem())
				.staticItem(PROGRESS_PATH_ITEM))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.TASK_STATUS_PROGRESS.operation())
			.description(SystemRootDescriptor.TASK_STATUS_PROGRESS.description())
			.successResponse(OpenApiVoid.INSTANCE)
			.handler(ctx -> new TaskStatusStreamHandler(ctx, this.taskStatusWatcher))
			.build();
	}

	/**
	 * Builds the endpoint listing files of the export storage: `GET /files`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildListFilesEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.LIST_FILES.urlPathItem()))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.LIST_FILES.operation())
			.description(SystemRootDescriptor.LIST_FILES.description())
			.queryParameter(queryParameter(ListFilesEndpointHeaderDescriptor.PAGE_NUMBER))
			.queryParameter(queryParameter(ListFilesEndpointHeaderDescriptor.PAGE_SIZE))
			.queryParameter(queryParameter(ListFilesEndpointHeaderDescriptor.ORIGIN))
			.successResponse(nonNull(typeRefTo(FileForFetchPageDescriptor.THIS.name())))
			.handler(ListFilesHandler::new)
			.build();
	}

	/**
	 * Builds the endpoint returning the metadata of a file: `GET /files/{fileId}`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildGetFileEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.GET_FILE.urlPathItem())
				.paramItem(GetFileEndpointHeaderDescriptor.FILE_ID.to(this.operationPathParameterBuilderTransformer)))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.GET_FILE.operation())
			.description(SystemRootDescriptor.GET_FILE.description())
			.successResponse(typeRefTo(FileForFetchDescriptor.THIS.name()))
			.handler(GetFileHandler::new)
			.build();
	}

	/**
	 * Builds the endpoint downloading the contents of a file: `GET /files/{fileId}/content`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildDownloadFileEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.DOWNLOAD_FILE.urlPathItem())
				.paramItem(
					DownloadFileEndpointHeaderDescriptor.FILE_ID.to(this.operationPathParameterBuilderTransformer)
				)
				.staticItem(CONTENT_PATH_ITEM))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.DOWNLOAD_FILE.operation())
			.description(SystemRootDescriptor.DOWNLOAD_FILE.description())
			.successResponse(OpenApiBinary.INSTANCE)
			.successResponseMediaType(MimeTypes.APPLICATION_OCTET_STREAM)
			.handler(DownloadFileHandler::new)
			.build();
	}

	/**
	 * Builds the endpoint deleting a file: `DELETE /files/{fileId}`.
	 */
	@Nonnull
	public OpenApiSystemEndpoint buildDeleteFileEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.DELETE_FILE.urlPathItem())
				.paramItem(
					DeleteFileEndpointHeaderDescriptor.FILE_ID.to(this.operationPathParameterBuilderTransformer)
				))
			.method(HttpMethod.DELETE)
			.operationId(SystemRootDescriptor.DELETE_FILE.operation())
			.description(SystemRootDescriptor.DELETE_FILE.description())
			.handler(DeleteFileHandler::new)
			.build();
	}

	/**
	 * Builds a query parameter from its descriptor.
	 */
	@Nonnull
	private OpenApiEndpointParameter queryParameter(@Nonnull PropertyDescriptor descriptor) {
		return descriptor.to(this.operationQueryParameterBuilderTransformer).build();
	}

	/**
	 * Response of an endpoint creating a server task: `202 Accepted` with the status of the task and the `Location`
	 * of its status endpoint. Not wrapped in `nonNull`, so that the operation documents the `404` for a missing
	 * catalog or file.
	 */
	@Nonnull
	private static OpenApiSimpleType taskAcceptedResponse() {
		return acceptedWithLocation(typeRefTo(TaskStatusDescriptor.THIS.name()), TASK_LOCATION_DESCRIPTION);
	}

	@Nonnull
	public OpenApiSystemEndpoint buildChangeSystemCaptureEndpoint() {
		return newSystemEndpoint()
			.path(p -> p
				.staticItem(SystemRootDescriptor.CHANGE_SYSTEM_CAPTURE.urlPathItem()))
			.method(HttpMethod.GET)
			.operationId(SystemRootDescriptor.CHANGE_SYSTEM_CAPTURE.operation())
			.description(SystemRootDescriptor.CHANGE_SYSTEM_CAPTURE.description())
			.successResponse(OpenApiVoid.INSTANCE)
			.handler(ChangeSystemCaptureStreamHandler::new)
			.build();
	}
}
