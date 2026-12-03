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

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.externalApi.rest.api.system.model.ListTasksEndpointHeaderDescriptor;

import javax.annotation.Nonnull;
import java.util.Map;

/**
 * Returns a page of statuses of the tasks known to the server (`GET /tasks`), optionally filtered by type and state.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class ListTasksHandler extends ManagementPageHandler<TaskStatus<?, ?>> {

	/**
	 * Creates the instance.
	 */
	public ListTasksHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
		super(restHandlingContext);
	}

	@Nonnull
	@Override
	protected PaginatedList<TaskStatus<?, ?>> fetchPage(
		@Nonnull Map<String, Object> parameters,
		int pageNumber,
		int pageSize
	) {
		final String[] taskTypes = (String[]) parameters.get(ListTasksEndpointHeaderDescriptor.TASK_TYPE.name());
		final TaskSimplifiedState[] states =
			(TaskSimplifiedState[]) parameters.get(ListTasksEndpointHeaderDescriptor.STATE.name());
		return getEvita().management().listTaskStatuses(
			pageNumber, pageSize, taskTypes, states == null ? new TaskSimplifiedState[0] : states
		);
	}

	@Nonnull
	@Override
	protected ObjectNode serializeRecord(@Nonnull TaskStatus<?, ?> record) {
		return this.serializer.serialize(record);
	}
}
