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

package io.evitadb.externalApi.rest.api.system.resolver.serializer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.core.transaction.engine.EngineMutationProgressStatus;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.externalApi.api.catalog.dataApi.model.DataChunkDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.PaginatedListDescriptor;
import io.evitadb.externalApi.api.system.management.RestoreUploadService.RestoreUploadResult;
import io.evitadb.externalApi.api.system.management.SystemManagementService;
import io.evitadb.externalApi.api.system.model.progress.EngineMutationProgressStatusDescriptor;
import io.evitadb.externalApi.api.system.model.task.FileForFetchDescriptor;
import io.evitadb.externalApi.api.system.model.task.RestoreUploadResultDescriptor;
import io.evitadb.externalApi.api.system.model.task.TaskStatusDescriptor;
import io.evitadb.externalApi.rest.api.resolver.serializer.ObjectJsonSerializer;
import io.evitadb.externalApi.rest.io.RestHandlingContext;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.function.Function;

/**
 * Serializes server tasks, export files and related objects of the management part of the system API into JSON, as
 * described by {@link TaskStatusDescriptor}, {@link FileForFetchDescriptor} and the related descriptors. The stack
 * trace of a failed task is never serialized, only its public message.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class ManagementJsonSerializer {

	@Nonnull private final ObjectJsonSerializer objectJsonSerializer;
	@Nonnull private final EngineMutationProgressChangeSerializer engineMutationProgressChangeSerializer;

	/**
	 * Creates the instance.
	 */
	public ManagementJsonSerializer(@Nonnull RestHandlingContext restHandlingContext) {
		this.objectJsonSerializer = new ObjectJsonSerializer(restHandlingContext.getObjectMapper());
		this.engineMutationProgressChangeSerializer = new EngineMutationProgressChangeSerializer(restHandlingContext);
	}

	/**
	 * Serializes the status of a task.
	 *
	 * @param taskStatus the status
	 * @return JSON object
	 */
	@Nonnull
	public ObjectNode serialize(@Nonnull TaskStatus<?, ?> taskStatus) {
		final ObjectNode node = this.objectJsonSerializer.objectNode();
		node.put(TaskStatusDescriptor.TASK_TYPE.name(), taskStatus.taskType());
		node.put(TaskStatusDescriptor.TASK_NAME.name(), taskStatus.taskName());
		node.put(TaskStatusDescriptor.TASK_ID.name(), taskStatus.taskId().toString());
		putIfNotNull(node, TaskStatusDescriptor.CATALOG_NAME.name(), taskStatus.catalogName());
		putIfNotNull(node, TaskStatusDescriptor.CREATED.name(), taskStatus.created());
		putIfNotNull(node, TaskStatusDescriptor.ISSUED.name(), taskStatus.issued());
		putIfNotNull(node, TaskStatusDescriptor.STARTED.name(), taskStatus.started());
		putIfNotNull(node, TaskStatusDescriptor.FINISHED.name(), taskStatus.finished());
		node.put(TaskStatusDescriptor.SIMPLIFIED_STATE.name(), taskStatus.simplifiedState().name());
		node.put(TaskStatusDescriptor.PROGRESS.name(), taskStatus.progress());
		putIfNotNull(node, TaskStatusDescriptor.SETTINGS.name(), SystemManagementService.settingsText(taskStatus));
		final FileForFetch resultFile = SystemManagementService.resultFile(taskStatus);
		if (resultFile != null) {
			node.set(TaskStatusDescriptor.RESULT_FILE.name(), serialize(resultFile));
		}
		putIfNotNull(node, TaskStatusDescriptor.RESULT_TEXT.name(), SystemManagementService.resultText(taskStatus));
		putIfNotNull(node, TaskStatusDescriptor.PUBLIC_EXCEPTION_MESSAGE.name(), taskStatus.publicExceptionMessage());
		node.set(TaskStatusDescriptor.TRAITS.name(), this.objectJsonSerializer.serializeObject(taskStatus.traits()));
		return node;
	}

	/**
	 * Serializes the metadata of a file.
	 *
	 * @param file the file
	 * @return JSON object
	 */
	@Nonnull
	public ObjectNode serialize(@Nonnull FileForFetch file) {
		final ObjectNode node = this.objectJsonSerializer.objectNode();
		node.put(FileForFetchDescriptor.FILE_ID.name(), file.fileId().toString());
		node.put(FileForFetchDescriptor.NAME.name(), file.name());
		putIfNotNull(node, FileForFetchDescriptor.DESCRIPTION.name(), file.description());
		node.put(FileForFetchDescriptor.CONTENT_TYPE.name(), file.contentType());
		putIfNotNull(node, FileForFetchDescriptor.TOTAL_SIZE_IN_BYTES.name(), file.totalSizeInBytes());
		putIfNotNull(node, FileForFetchDescriptor.CREATED.name(), file.created());
		putIfNotNull(node, FileForFetchDescriptor.ORIGIN.name(), file.origin());
		return node;
	}

	/**
	 * Serializes the answer to one chunk of an uploaded backup archive.
	 *
	 * @param result the answer
	 * @return JSON object
	 */
	@Nonnull
	public ObjectNode serialize(@Nonnull RestoreUploadResult result) {
		final ObjectNode node = this.objectJsonSerializer.objectNode();
		node.put(RestoreUploadResultDescriptor.FILE_ID.name(), result.fileId().toString());
		putIfNotNull(node, RestoreUploadResultDescriptor.READ.name(), result.read());
		node.set(RestoreUploadResultDescriptor.TASK.name(), serialize(result.task()));
		return node;
	}

	/**
	 * Serializes the polled status of an engine operation.
	 *
	 * @param status the status
	 * @return JSON object
	 */
	@Nonnull
	public ObjectNode serialize(@Nonnull EngineMutationProgressStatus status) {
		final ObjectNode node = this.engineMutationProgressChangeSerializer.serialize(status);
		node.put(
			EngineMutationProgressStatusDescriptor.FAILED.name(),
			status.status() == EngineMutationProgressStatus.Status.FAILED
		);
		putIfNotNull(node, EngineMutationProgressStatusDescriptor.ERROR_CODE.name(), status.errorCode());
		putIfNotNull(node, EngineMutationProgressStatusDescriptor.PUBLIC_MESSAGE.name(), status.publicMessage());
		return node;
	}

	/**
	 * Serializes a page of items in the shape of {@link PaginatedListDescriptor}.
	 *
	 * @param page           the page
	 * @param itemSerializer serializer of one item
	 * @param <T>            type of the items
	 * @return JSON object
	 */
	@Nonnull
	public <T extends Serializable> ObjectNode serializePage(
		@Nonnull PaginatedList<T> page,
		@Nonnull Function<T, ObjectNode> itemSerializer
	) {
		final ObjectNode node = this.objectJsonSerializer.objectNode();
		final ArrayNode data = this.objectJsonSerializer.arrayNode();
		for (T item : page.getData()) {
			data.add(itemSerializer.apply(item));
		}
		node.set(DataChunkDescriptor.DATA.name(), data);
		node.put(DataChunkDescriptor.TOTAL_RECORD_COUNT.name(), page.getTotalRecordCount());
		node.put(DataChunkDescriptor.FIRST.name(), page.isFirst());
		node.put(DataChunkDescriptor.LAST.name(), page.isLast());
		node.put(DataChunkDescriptor.HAS_PREVIOUS.name(), page.hasPrevious());
		node.put(DataChunkDescriptor.HAS_NEXT.name(), page.hasNext());
		node.put(DataChunkDescriptor.SINGLE_PAGE.name(), page.isSinglePage());
		node.put(DataChunkDescriptor.EMPTY.name(), page.isEmpty());
		node.put(PaginatedListDescriptor.PAGE_SIZE.name(), page.getPageSize());
		node.put(PaginatedListDescriptor.PAGE_NUMBER.name(), page.getPageNumber());
		node.put(PaginatedListDescriptor.LAST_PAGE_NUMBER.name(), page.getLastPageNumber());
		node.put(PaginatedListDescriptor.FIRST_PAGE_ITEM_NUMBER.name(), page.getFirstPageItemNumber());
		node.put(PaginatedListDescriptor.LAST_PAGE_ITEM_NUMBER.name(), page.getLastPageItemNumber());
		return node;
	}

	/**
	 * Puts the serialized value into the node unless it is `null`.
	 *
	 * @param node  target node
	 * @param name  name of the property
	 * @param value value of the property
	 */
	private void putIfNotNull(@Nonnull ObjectNode node, @Nonnull String name, @Nullable Object value) {
		if (value != null) {
			node.set(name, this.objectJsonSerializer.serializeObject(value));
		}
	}
}
