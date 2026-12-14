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
import io.evitadb.core.transaction.engine.EngineMutationProgressStatus;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import java.util.Objects;

/**
 * Resolves whether the polled engine operation (the source of the field) failed.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class EngineMutationFailedDataFetcher implements DataFetcher<Boolean> {
	private static final EngineMutationFailedDataFetcher INSTANCE = new EngineMutationFailedDataFetcher();

	/**
	 * Returns the shared instance - the fetcher is stateless.
	 *
	 * @return the instance
	 */
	@Nonnull
	public static EngineMutationFailedDataFetcher getInstance() {
		return INSTANCE;
	}

	@Nonnull
	@Override
	public Boolean get(DataFetchingEnvironment environment) {
		final EngineMutationProgressStatus status = Objects.requireNonNull(environment.getSource());
		return status.status() == EngineMutationProgressStatus.Status.FAILED;
	}
}
