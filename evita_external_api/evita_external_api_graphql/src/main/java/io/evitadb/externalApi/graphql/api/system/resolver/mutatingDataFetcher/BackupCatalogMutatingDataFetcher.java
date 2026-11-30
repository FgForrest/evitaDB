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
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.system.management.SystemManagementService;
import io.evitadb.externalApi.graphql.api.system.model.BackupCatalogMutationHeaderDescriptor;

import javax.annotation.Nonnull;

/**
 * Starts a backup of a catalog. Fails when the catalog does not exist.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class BackupCatalogMutatingDataFetcher extends TaskCreatingMutatingDataFetcher {

	private final SystemManagementService managementService;

	public BackupCatalogMutatingDataFetcher(@Nonnull Evita evita) {
		super(evita);
		this.managementService = new SystemManagementService(evita);
	}

	@Nonnull
	@Override
	protected Task<?, ?> startTask(@Nonnull DataFetchingEnvironment environment) {
		final String catalogName = getRequiredArgument(environment, BackupCatalogMutationHeaderDescriptor.CATALOG_NAME);
		final Boolean includingWal = getArgument(environment, BackupCatalogMutationHeaderDescriptor.INCLUDING_WAL);
		return this.managementService.backupCatalog(
				catalogName,
				getArgument(environment, BackupCatalogMutationHeaderDescriptor.PAST_MOMENT),
				getLongArgument(environment, BackupCatalogMutationHeaderDescriptor.CATALOG_VERSION),
				Boolean.TRUE.equals(includingWal)
			)
			.orElseThrow(() -> catalogNotFound(catalogName));
	}
}
