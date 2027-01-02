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

package io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher;

import graphql.schema.DataFetchingEnvironment;
import io.evitadb.api.task.Task;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.graphql.api.catalog.GraphQLContextKey;
import io.evitadb.externalApi.http.EndpointExecutionContext;

import javax.annotation.Nonnull;
import java.util.UUID;

/**
 * Ancestor of the data fetchers of the mutations that start a server task - backups and restores. The mutation returns
 * the status of the task as soon as it is created and never waits for the task to finish.
 *
 * It registers the cancellation of the created task for the case that the HTTP response cannot be delivered, so that a
 * client that saw the request fail does not leave a task running it knows nothing about.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public abstract class TaskCreatingMutatingDataFetcher extends ManagementMutatingDataFetcher<TaskStatus<?, ?>> {

	protected TaskCreatingMutatingDataFetcher(@Nonnull Evita evita) {
		super(evita);
	}

	@Nonnull
	@Override
	public final TaskStatus<?, ?> get(DataFetchingEnvironment environment) {
		final TaskStatus<?, ?> status = startTask(environment).getStatus();
		final EndpointExecutionContext executionContext = environment.getGraphQlContext()
			.get(GraphQLContextKey.ENDPOINT_EXECUTION_CONTEXT);
		if (executionContext != null) {
			final UUID taskId = status.taskId();
			executionContext.addUndeliveredResponseCallback(() -> this.evita.management().cancelTask(taskId));
		}
		return status;
	}

	/**
	 * Starts the task with arguments taken from the environment.
	 *
	 * @param environment environment carrying the arguments of the mutation
	 * @return the started task
	 */
	@Nonnull
	protected abstract Task<?, ?> startTask(@Nonnull DataFetchingEnvironment environment);

	/**
	 * Creates the error reporting a missing catalog.
	 *
	 * @param catalogName name of the missing catalog
	 * @return the error
	 */
	@Nonnull
	protected static EvitaInvalidUsageException catalogNotFound(@Nonnull String catalogName) {
		return new EvitaInvalidUsageException("Catalog `" + catalogName + "` doesn't exist.");
	}
}
