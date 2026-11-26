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

import com.linecorp.armeria.common.HttpMethod;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.externalApi.http.EndpointResponse;
import io.evitadb.externalApi.http.SuccessEndpointResponse;
import io.evitadb.externalApi.rest.api.system.model.TasksHeaderDescriptor;
import io.evitadb.externalApi.rest.exception.RestInvalidArgumentException;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Returns a page of statuses of the tasks known to the server (`GET /tasks`), optionally filtered by type and state.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class ListTasksHandler extends ManagementHandler {
	/**
	 * Page size used when the client asks for none.
	 */
	public static final int DEFAULT_PAGE_SIZE = 20;

	/**
	 * Creates the instance.
	 */
	public ListTasksHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
		super(restHandlingContext);
	}

	@Nonnull
	@Override
	protected CompletableFuture<EndpointResponse> doHandleRequest(
		@Nonnull RestEndpointExecutionContext executionContext
	) {
		final Map<String, Object> parameters = getParametersFromRequest(executionContext);
		executionContext.requestExecutedEvent().finishInputDeserialization();
		final int pageNumber = Optional.ofNullable((Integer) parameters.get(TasksHeaderDescriptor.PAGE_NUMBER.name()))
			.orElse(1);
		final int pageSize = Optional.ofNullable((Integer) parameters.get(TasksHeaderDescriptor.PAGE_SIZE.name()))
			.orElse(DEFAULT_PAGE_SIZE);
		final String[] taskTypes = (String[]) parameters.get(TasksHeaderDescriptor.TASK_TYPE.name());
		final TaskSimplifiedState[] states = Optional.ofNullable(
				(TaskSimplifiedState[]) parameters.get(TasksHeaderDescriptor.STATE.name())
			)
			.orElse(new TaskSimplifiedState[0]);
		verifyPage(pageNumber, pageSize);
		return executionContext.executeAsyncInRequestThreadPool(
			() -> measured(
				executionContext,
				() -> {
					final PaginatedList<TaskStatus<?, ?>> page = getEvita().management()
						.listTaskStatuses(pageNumber, pageSize, taskTypes, states);
					return new SuccessEndpointResponse(this.serializer.serializePage(page, this.serializer::serialize));
				}
			)
		);
	}

	/**
	 * Refuses a page number or size below 1.
	 *
	 * @param pageNumber requested page number
	 * @param pageSize   requested page size
	 */
	static void verifyPage(int pageNumber, int pageSize) {
		if (pageNumber < 1 || pageSize < 1) {
			throw new RestInvalidArgumentException(
				"Page number and page size must be at least 1, but were " + pageNumber + " and " + pageSize + "."
			);
		}
	}

	@Nonnull
	@Override
	public Set<HttpMethod> getSupportedHttpMethods() {
		return Set.of(HttpMethod.GET);
	}
}
