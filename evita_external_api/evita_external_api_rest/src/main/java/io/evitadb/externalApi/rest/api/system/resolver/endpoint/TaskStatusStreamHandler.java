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

package io.evitadb.externalApi.rest.api.system.resolver.endpoint;

import io.evitadb.externalApi.rest.api.system.dto.TaskStatusProgressRequestDto;
import io.evitadb.externalApi.rest.api.system.model.TaskStatusProgressRequestDescriptor;
import io.evitadb.externalApi.rest.api.system.resolver.serializer.ManagementJsonSerializer;
import io.evitadb.externalApi.rest.exception.RestInvalidArgumentException;
import io.evitadb.externalApi.rest.io.webSocket.DtoConvertingStreamProcessor;
import io.evitadb.externalApi.rest.io.webSocket.RestWebSocketExecutor;
import io.evitadb.externalApi.rest.io.webSocket.RestWebSocketHandler;
import io.evitadb.externalApi.api.system.management.TaskStatusWatcher;
import org.reactivestreams.FlowAdapters;
import org.reactivestreams.Publisher;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * REST API for {@link TaskStatusWatcher} using WebSockets: streams the status of a server task (backup, restore, ...)
 * named by the `taskId` of the subscription payload.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class TaskStatusStreamHandler extends RestWebSocketHandler<SystemRestHandlingContext> {

	/**
	 * Creates the instance.
	 */
	public TaskStatusStreamHandler(
		@Nonnull SystemRestHandlingContext restHandlingContext,
		@Nonnull TaskStatusWatcher taskStatusWatcher
	) {
		super(
			restHandlingContext,
			new TaskStatusStreamExecutor(restHandlingContext, taskStatusWatcher)
		);
	}

	/**
	 * Subscribes to the status of the task named by the payload.
	 */
	private static class TaskStatusStreamExecutor
		extends RestWebSocketExecutor<SystemRestHandlingContext, TaskStatusProgressRequestDto> {

		@Nonnull private final ManagementJsonSerializer serializer;
		@Nonnull private final TaskStatusWatcher taskStatusWatcher;

		public TaskStatusStreamExecutor(
			@Nonnull SystemRestHandlingContext restHandlingContext,
			@Nonnull TaskStatusWatcher taskStatusWatcher
		) {
			super(restHandlingContext);
			this.serializer = new ManagementJsonSerializer(restHandlingContext);
			this.taskStatusWatcher = taskStatusWatcher;
		}

		@Nonnull
		@Override
		protected Publisher<Object> doSubscribe(@Nullable TaskStatusProgressRequestDto payload) {
			if (payload == null || payload.taskId() == null) {
				throw new RestInvalidArgumentException(
					"The subscription payload must contain `" +
						TaskStatusProgressRequestDescriptor.TASK_ID.name() + "`."
				);
			}
			return FlowAdapters.toProcessor(
				new DtoConvertingStreamProcessor<>(
					this.taskStatusWatcher.watch(payload.taskId()),
					this.serializer::serialize
				)
			);
		}

		@Nonnull
		@Override
		protected Class<TaskStatusProgressRequestDto> getPayloadType() {
			return TaskStatusProgressRequestDto.class;
		}
	}
}
