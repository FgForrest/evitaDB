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

package io.evitadb.externalApi.rest.api.system.model;

import io.evitadb.externalApi.api.model.EndpointDescriptor;
import io.evitadb.externalApi.api.system.model.CatalogDescriptor;
import io.evitadb.externalApi.api.system.model.CatalogUnionDescriptor;
import io.evitadb.externalApi.api.system.model.progress.EngineMutationProgressHandleDescriptor;
import io.evitadb.externalApi.api.system.model.progress.EngineMutationProgressStatusDescriptor;
import io.evitadb.externalApi.api.system.model.task.FileForFetchDescriptor;
import io.evitadb.externalApi.api.system.model.task.FileForFetchPageDescriptor;
import io.evitadb.externalApi.api.system.model.task.RestoreUploadResultDescriptor;
import io.evitadb.externalApi.api.system.model.task.TaskStatusDescriptor;
import io.evitadb.externalApi.api.system.model.task.TaskStatusPageDescriptor;

import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nonNullRef;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nullableListRef;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nullableRef;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;

/**
 * Descriptor of root of management API for schema-based external APIs.
 *
 * Note: this descriptor is meant be template for generated specific DTOs base on internal data. Endpoints in this
 * descriptor are supposed to be dynamically registered to target generated DTO.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2022
 */
public interface SystemRootDescriptor {

	/**
	 * Common part of the description of the endpoints that create a server task.
	 */
	String TASK_NOTE = """
		The call returns `202 Accepted` as soon as the task is created, with the status of the task. Its `taskId` is
		observed through `GET /tasks/{taskId}` (also named by the `Location` header) or the WebSocket endpoint
		`/tasks/progress` - not through `/catalogs-async/progress`, which serves the `progressId` of engine
		operations. Checks that precede the creation of the task still fail the call itself, and when the response
		cannot be delivered (e.g. the request timed out), the task is cancelled.""";

    EndpointDescriptor LIVENESS = EndpointDescriptor.builder()
        .operation("liveness")
        .urlPathItem("liveness")
        .description("""
            Returns `true` when the API is ready to take requests.
            """)
        .type(nonNullRef(LivenessDescriptor.THIS))
        .build();

    EndpointDescriptor GET_CATALOG = EndpointDescriptor.builder()
        .operation("getCatalog")
        .urlPathItem("catalogs")
        .description("""
            Returns single catalog by its name.
            """)
        .type(nullableRef(CatalogDescriptor.THIS))
        .build();
    EndpointDescriptor LIST_CATALOGS = EndpointDescriptor.builder()
        .operation("listCatalogs")
        .urlPathItem("catalogs")
        .description("""
            Returns all catalogs known to evitaDB.
            """)
        .type(nullableListRef(CatalogDescriptor.THIS))
        .build();

	EndpointDescriptor CREATE_CATALOG = EndpointDescriptor.builder()
		.operation("createCatalog")
		.urlPathItem("catalogs")
		.description("""
			Creates a new catalog of the given name if it doesn't exist yet, and returns it. An existing catalog of that
			name is returned as it is. A new catalog is created in the `WARMING_UP` state.
			""")
		.type(nonNullRef(CatalogUnionDescriptor.THIS))
		.build();
	EndpointDescriptor UPDATE_CATALOG = EndpointDescriptor.builder()
		.operation("updateCatalog")
		.urlPathItem("catalogs")
		.description("""
			Changes the catalog `{name}`. The request body must contain exactly one of the properties:

			- `name`: renames the catalog to the new name, which must not be taken (to take the name of an existing
			  catalog, use the `replace` action); the catalog must be loaded in memory (not `INACTIVE`),
			- `state`: `ALIVE` activates an inactive catalog, or switches a catalog in the `WARMING_UP` state to the
			  `ALIVE` state; `INACTIVE` deactivates the catalog,
			- `readOnly`: `true` makes the catalog read-only, `false` writable again.

			The call waits until the operation finishes and returns the resulting catalog. Activating a catalog that was
			deactivated during warm-up returns it in the `WARMING_UP` state - send `ALIVE` once more to make it alive.
			""")
		.type(nonNullRef(CatalogUnionDescriptor.THIS))
		.build();
	EndpointDescriptor UPDATE_CATALOG_ASYNC = EndpointDescriptor.builder()
		.operation("updateCatalogAsync")
		.urlPathItem("catalogs-async")
		.description("""
			Changes the catalog `{name}`. The request body must contain exactly one of the properties:

			- `name`: renames the catalog to the new name, which must not be taken (to take the name of an existing
			  catalog, use the `replace` action); the catalog must be loaded in memory (not `INACTIVE`),
			- `state`: `ALIVE` activates an inactive catalog, or switches a catalog in the `WARMING_UP` state to the
			  `ALIVE` state; `INACTIVE` deactivates the catalog,
			- `readOnly`: `true` makes the catalog read-only, `false` writable again.

			The call returns `202 Accepted` as soon as the operation is accepted, with a handle whose `progressId`
			can be used to observe the progress and the outcome of the operation through the WebSocket endpoint
			`/catalogs-async/progress`. Checks that precede the acceptance (e.g. that the catalog exists) still fail
			the call itself.
			""")
		.type(nonNullRef(EngineMutationProgressHandleDescriptor.THIS))
		.build();
	EndpointDescriptor DELETE_CATALOG = EndpointDescriptor.builder()
		.operation("deleteCatalog")
		.urlPathItem("catalogs")
		.description("""
			Deletes the catalog `{name}` along with its contents on disk.

			The call waits until the catalog is deleted.
			""")
		.type(nonNull(Boolean.class))
		.build();
	EndpointDescriptor DELETE_CATALOG_ASYNC = EndpointDescriptor.builder()
		.operation("deleteCatalogAsync")
		.urlPathItem("catalogs-async")
		.description("""
			Deletes the catalog `{name}` along with its contents on disk.

			The call returns `202 Accepted` as soon as the operation is accepted, with a handle whose `progressId`
			can be used to observe the progress and the outcome of the operation through the WebSocket endpoint
			`/catalogs-async/progress`. Checks that precede the acceptance (e.g. that the catalog exists) still fail
			the call itself.
			""")
		.type(nonNullRef(EngineMutationProgressHandleDescriptor.THIS))
		.build();
	EndpointDescriptor DUPLICATE_CATALOG = EndpointDescriptor.builder()
		.operation("duplicateCatalog")
		.urlPathItem("catalogs")
		.description("""
			Duplicates the catalog `{name}` into a new catalog `{newName}`, copying all its data and schema. The source
			catalog must be `ALIVE` or `WARMING_UP` and no catalog `{newName}` may exist. The duplicate is created
			`INACTIVE`.

			The call waits until the operation finishes and returns the new catalog.
			""")
		.type(nonNullRef(CatalogUnionDescriptor.THIS))
		.build();
	EndpointDescriptor DUPLICATE_CATALOG_ASYNC = EndpointDescriptor.builder()
		.operation("duplicateCatalogAsync")
		.urlPathItem("catalogs-async")
		.description("""
			Duplicates the catalog `{name}` into a new catalog `{newName}`, copying all its data and schema. The source
			catalog must be `ALIVE` or `WARMING_UP` and no catalog `{newName}` may exist. The duplicate is created
			`INACTIVE`.

			The call returns `202 Accepted` as soon as the operation is accepted, with a handle whose `progressId`
			can be used to observe the progress and the outcome of the operation through the WebSocket endpoint
			`/catalogs-async/progress`. Checks that precede the acceptance (e.g. that the catalog exists) still fail
			the call itself.
			""")
		.type(nonNullRef(EngineMutationProgressHandleDescriptor.THIS))
		.build();
	EndpointDescriptor REPLACE_CATALOG = EndpointDescriptor.builder()
		.operation("replaceCatalog")
		.urlPathItem("catalogs")
		.description("""
			Replaces the catalog `{newName}` with the catalog `{name}`: after the operation the catalog `{name}` is
			known under the name `{newName}`, and the original contents of `{newName}` are dropped. The operation waits
			briefly for open sessions and commits in progress and is refused when they do not finish in time. When the
			operation fails, both catalogs stay as they were. The catalogs must be loaded in memory (not `INACTIVE`).

			The call waits until the operation finishes and returns the catalog under its new name `{newName}`.
			""")
		.type(nonNullRef(CatalogUnionDescriptor.THIS))
		.build();
	EndpointDescriptor REPLACE_CATALOG_ASYNC = EndpointDescriptor.builder()
		.operation("replaceCatalogAsync")
		.urlPathItem("catalogs-async")
		.description("""
			Replaces the catalog `{newName}` with the catalog `{name}`: after the operation the catalog `{name}` is
			known under the name `{newName}`, and the original contents of `{newName}` are dropped. The operation waits
			briefly for open sessions and commits in progress and is refused when they do not finish in time. When the
			operation fails, both catalogs stay as they were. The catalogs must be loaded in memory (not `INACTIVE`).

			The call returns `202 Accepted` as soon as the operation is accepted, with a handle whose `progressId`
			can be used to observe the progress and the outcome of the operation through the WebSocket endpoint
			`/catalogs-async/progress`. Checks that precede the acceptance (e.g. that the catalog exists) still fail
			the call itself.
			""")
		.type(nonNullRef(EngineMutationProgressHandleDescriptor.THIS))
		.build();
	EndpointDescriptor ENGINE_MUTATION_PROGRESS = EndpointDescriptor.builder()
		.operation("registerEngineMutationProgress")
		.urlPathItem("catalogs-async")
		.description("""
			Opens WebSocket connection to the progress stream of an engine operation started by one of the asynchronous
			(`catalogs-async`) endpoints. The subscription payload carries the `progressId` of the operation. The first
			message carries the state of the operation at the moment of subscription, the following ones its changes;
			a successful operation ends the stream with a message with `finished` set to `true`, a failed one with an
			error. An unknown or expired id ends the stream with an error.
			""")
		.build();
	EndpointDescriptor BACKUP_CATALOG = EndpointDescriptor.builder()
		.operation("backupCatalog")
		.urlPathItem("catalogs-async")
		.description("""
			Starts a backup of the catalog `{name}` into a ZIP archive in the export storage of the server. The backup
			holds the catalog data at a single version; the catalog keeps serving meanwhile. A read-only catalog cannot
			be backed up.

			%s

			A finished backup task carries the archive in `resultFile`; download it from `/files/{fileId}/content`. A
			backup exceeding the size limit of the export storage ends as `FAILED` with the reason in
			`publicExceptionMessage`.
			""".formatted(TASK_NOTE))
		.type(nonNullRef(TaskStatusDescriptor.THIS))
		.build();
	EndpointDescriptor FULL_BACKUP_CATALOG = EndpointDescriptor.builder()
		.operation("fullBackupCatalog")
		.urlPathItem("catalogs-async")
		.description("""
			Starts a full backup of the catalog `{name}` - a copy of all its data files including the whole history
			and the write-ahead log - into a ZIP archive in the export storage of the server. A read-only catalog cannot
			be backed up.

			%s

			A finished backup task carries the archive in `resultFile`; download it from `/files/{fileId}/content`.
			""".formatted(TASK_NOTE))
		.type(nonNullRef(TaskStatusDescriptor.THIS))
		.build();
	EndpointDescriptor RESTORE_CATALOG = EndpointDescriptor.builder()
		.operation("restoreCatalog")
		.urlPathItem("catalogs-async")
		.description("""
			Restores a catalog from a backup archive stored on the server (e.g. the result of a backup) under the name
			`catalogName`, which must not denote an existing catalog. The restored catalog is `INACTIVE` and has to be
			activated.

			%s
			""".formatted(TASK_NOTE))
		.type(nonNullRef(TaskStatusDescriptor.THIS))
		.build();
	EndpointDescriptor RESTORE_CATALOG_TO_VERSION = EndpointDescriptor.builder()
		.operation("restoreCatalogToVersion")
		.urlPathItem("catalogs-async")
		.description("""
			Restores the catalog `{name}` to an earlier version or moment and serves the result under
			`targetCatalogName` (the source catalog itself by default), replacing the catalog of that name. The source
			catalog keeps serving until the swap.

			%s
			""".formatted(TASK_NOTE))
		.type(nonNullRef(TaskStatusDescriptor.THIS))
		.build();
	EndpointDescriptor RESTORE_CATALOG_UPLOAD = EndpointDescriptor.builder()
		.operation("restoreCatalogUpload")
		.urlPathItem("catalogs-async")
		.description("""
			Uploads one chunk of a backup archive from the client and restores a catalog from it once the last chunk
			arrives. The body is the binary chunk (`application/octet-stream`), which must fit `api.maxEntitySizeInBytes`
			(2 MB by default) - send the archive in chunks of e.g. 1 MB, sequentially. The first chunk is sent without
			`fileId`; its response carries the `fileId` every following chunk has to carry. Send `offset` with every
			chunk to make repeating a chunk safe.

			The response carries the number of bytes received so far and the status of the restore task, which waits
			for the rest of the archive and starts the restore once the received bytes reach `totalSizeInBytes`.
			Observe it as any other task (`/tasks/{taskId}`). An upload that receives no chunk for 10 minutes is
			discarded. The restored catalog is `INACTIVE` and has to be activated.
			""")
		.type(nonNullRef(RestoreUploadResultDescriptor.THIS))
		.build();
	EndpointDescriptor GET_ENGINE_MUTATION_PROGRESS = EndpointDescriptor.builder()
		.operation("getEngineMutationProgress")
		.urlPathItem("catalogs-async")
		.description("""
			Returns the current status of an engine operation started by one of the asynchronous (`catalogs-async`)
			endpoints that answer with a `progressId` - an alternative to the WebSocket `/catalogs-async/progress` for
			clients that poll. Returns `404` for an unknown id and for an operation whose outcome was already
			forgotten (the outcome is retained only for a limited time).
			""")
		.type(nonNullRef(EngineMutationProgressStatusDescriptor.THIS))
		.build();
	EndpointDescriptor LIST_TASKS = EndpointDescriptor.builder()
		.operation("listTasks")
		.urlPathItem("tasks")
		.description("""
			Returns a page of statuses of tasks known to the server (running, waiting, and finished in the last
			5 minutes), the most recently created first.
			""")
		.type(nonNullRef(TaskStatusPageDescriptor.THIS))
		.build();
	EndpointDescriptor GET_TASK = EndpointDescriptor.builder()
		.operation("getTask")
		.urlPathItem("tasks")
		.description("""
			Returns the status of the task `{taskId}`, or `404` when the server does not know the task (a finished task
			is kept only for 5 minutes).
			""")
		.type(nullableRef(TaskStatusDescriptor.THIS))
		.build();
	EndpointDescriptor CANCEL_TASK = EndpointDescriptor.builder()
		.operation("cancelTask")
		.urlPathItem("tasks")
		.description("""
			Cancels the task `{taskId}`. Returns `true` when the task was cancelled, `false` when it could not be (e.g.
			it has already finished), and `404` when the server does not know the task.
			""")
		.type(nonNull(Boolean.class))
		.build();
	EndpointDescriptor TASK_STATUS_PROGRESS = EndpointDescriptor.builder()
		.operation("registerTaskStatusProgress")
		.urlPathItem("tasks")
		.description("""
			Opens WebSocket connection to the status stream of a task. The subscription payload carries the `taskId`.
			The first message carries the current status of the task, the following ones its changes (checked once per
			second); the stream ends after a message with a terminal state (`FINISHED` or `FAILED` - a failure is a
			normal message with `publicExceptionMessage`). An unknown or expired task ends the stream with an error.
			""")
		.build();
	EndpointDescriptor LIST_FILES = EndpointDescriptor.builder()
		.operation("listFiles")
		.urlPathItem("files")
		.description("""
			Returns a page of files stored in the export storage of the server (e.g. backup archives), the most
			recently created first.
			""")
		.type(nonNullRef(FileForFetchPageDescriptor.THIS))
		.build();
	EndpointDescriptor GET_FILE = EndpointDescriptor.builder()
		.operation("getFile")
		.urlPathItem("files")
		.description("""
			Returns the metadata of the file `{fileId}`, or `404` when the file does not exist.
			""")
		.type(nullableRef(FileForFetchDescriptor.THIS))
		.build();
	EndpointDescriptor DOWNLOAD_FILE = EndpointDescriptor.builder()
		.operation("downloadFile")
		.urlPathItem("files")
		.description("""
			Downloads the contents of the file `{fileId}` as a binary stream with `Content-Length` and
			`Content-Disposition`, or returns `404` when the file does not exist. A transfer cut short is recognized by
			the received length not reaching `Content-Length`. The file contains complete catalog data - protect access
			to the system API accordingly.
			""")
		.build();
	EndpointDescriptor DELETE_FILE = EndpointDescriptor.builder()
		.operation("deleteFile")
		.urlPathItem("files")
		.description("""
			Deletes the file `{fileId}` from the export storage, or returns `404` when the file does not exist.
			""")
		.build();
    EndpointDescriptor CHANGE_SYSTEM_CAPTURE = EndpointDescriptor.builder()
        .operation("registerSystemChangeCapture")
        .urlPathItem("change-captures")
        .description("""
            Opens WebSocket connection to system change capture stream.
            """)
        .build();
}
