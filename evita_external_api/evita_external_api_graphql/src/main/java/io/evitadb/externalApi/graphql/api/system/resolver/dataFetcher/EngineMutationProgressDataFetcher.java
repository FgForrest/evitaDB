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
import io.evitadb.core.Evita;
import io.evitadb.core.transaction.engine.EngineMutationProgressStatus;
import io.evitadb.externalApi.graphql.api.system.model.EngineMutationProgressQueryHeaderDescriptor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Returns the polled status of an engine operation, or `null` for an unknown or expired id.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class EngineMutationProgressDataFetcher extends ManagementDataFetcher<EngineMutationProgressStatus> {

	public EngineMutationProgressDataFetcher(@Nonnull Evita evita) {
		super(evita);
	}

	@Nullable
	@Override
	public EngineMutationProgressStatus get(DataFetchingEnvironment environment) {
		return this.evita
			.getEngineMutationProgressStatus(
				getRequiredArgument(environment, EngineMutationProgressQueryHeaderDescriptor.PROGRESS_ID)
			)
			.orElse(null);
	}
}
