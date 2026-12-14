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

package io.evitadb.externalApi.graphql.api.system.resolver.subscribingDataFetcher;

import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.externalApi.api.system.management.TaskStatusWatcher;
import io.evitadb.externalApi.graphql.api.system.model.OnTaskStatusChangeSubscriptionHeaderDescriptor;
import lombok.RequiredArgsConstructor;
import org.reactivestreams.FlowAdapters;
import org.reactivestreams.Publisher;

import javax.annotation.Nonnull;
import java.util.Objects;
import java.util.UUID;

/**
 * Streams the status changes of a server task to the subscriber, bridged from polling by {@link TaskStatusWatcher}.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@RequiredArgsConstructor
public class OnTaskStatusChangeSubscribingDataFetcher implements DataFetcher<Publisher<TaskStatus<?, ?>>> {

	private final TaskStatusWatcher taskStatusWatcher;

	@Nonnull
	@Override
	public Publisher<TaskStatus<?, ?>> get(DataFetchingEnvironment environment) {
		final UUID taskId = Objects.requireNonNull(
			environment.getArgument(OnTaskStatusChangeSubscriptionHeaderDescriptor.TASK_ID.name())
		);
		return FlowAdapters.toPublisher(this.taskStatusWatcher.watch(taskId));
	}
}
