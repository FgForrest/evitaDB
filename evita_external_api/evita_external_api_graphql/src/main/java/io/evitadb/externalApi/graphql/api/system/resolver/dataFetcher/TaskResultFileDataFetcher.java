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

import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.externalApi.api.system.management.SystemManagementService;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Objects;

/**
 * Resolves the file a finished server task (the source of the field) produced, `null` when it produced none.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class TaskResultFileDataFetcher implements DataFetcher<FileForFetch> {
	private static final TaskResultFileDataFetcher INSTANCE = new TaskResultFileDataFetcher();

	/**
	 * Returns the shared instance - the fetcher is stateless.
	 *
	 * @return the instance
	 */
	@Nonnull
	public static TaskResultFileDataFetcher getInstance() {
		return INSTANCE;
	}

	@Nullable
	@Override
	public FileForFetch get(DataFetchingEnvironment environment) {
		final TaskStatus<?, ?> status = Objects.requireNonNull(environment.getSource());
		return SystemManagementService.resultFile(status);
	}
}
