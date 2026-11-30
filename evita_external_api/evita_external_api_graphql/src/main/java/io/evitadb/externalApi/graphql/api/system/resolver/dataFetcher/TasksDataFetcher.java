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

import graphql.schema.DataFetchingEnvironment;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.core.Evita;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.externalApi.graphql.api.system.model.TasksQueryHeaderDescriptor;

import javax.annotation.Nonnull;
import java.util.Collection;

/**
 * Returns a page of the statuses of server tasks, optionally filtered by their types and states.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class TasksDataFetcher extends ManagementPageDataFetcher<TaskStatus<?, ?>> {

	public TasksDataFetcher(@Nonnull Evita evita) {
		super(evita);
	}

	@Nonnull
	@Override
	protected PaginatedList<TaskStatus<?, ?>> fetchPage(
		@Nonnull DataFetchingEnvironment environment,
		int pageNumber,
		int pageSize
	) {
		final Collection<?> states = environment.getArgument(TasksQueryHeaderDescriptor.STATES.name());
		final TaskSimplifiedState[] theStates = states == null ?
			new TaskSimplifiedState[0] :
			states.stream()
				.map(it -> it instanceof TaskSimplifiedState state ? state : TaskSimplifiedState.valueOf(it.toString()))
				.toArray(TaskSimplifiedState[]::new);
		return this.evita.management().listTaskStatuses(
			pageNumber, pageSize,
			getStringArrayArgument(environment, TasksQueryHeaderDescriptor.TASK_TYPES),
			theStates
		);
	}
}
