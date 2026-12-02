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
import io.evitadb.api.file.FileForFetch;
import io.evitadb.core.Evita;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.externalApi.graphql.api.system.model.FilesQueryHeaderDescriptor;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Returns a page of the files of the export storage, optionally filtered by their origins.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class FilesDataFetcher extends ManagementPageDataFetcher<FileForFetch> {

	public FilesDataFetcher(@Nonnull Evita evita) {
		super(evita);
	}

	@Nonnull
	@Override
	protected PaginatedList<FileForFetch> fetchPage(
		@Nonnull DataFetchingEnvironment environment,
		int pageNumber,
		int pageSize
	) {
		final String[] origins = getStringArrayArgument(environment, FilesQueryHeaderDescriptor.ORIGINS);
		return this.evita.management().listFilesToFetch(
			pageNumber, pageSize, origins == null ? Set.of() : new HashSet<>(Arrays.asList(origins))
		);
	}
}
