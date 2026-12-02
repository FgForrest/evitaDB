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
import io.evitadb.dataType.PaginatedList;
import io.evitadb.externalApi.graphql.api.system.model.PageHeaderDescriptor;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.io.Serializable;

/**
 * Ancestor of the data fetchers of the management queries that return a page of records. It resolves the requested
 * page (see {@link PageHeaderDescriptor}) and leaves fetching the page to the descendant.
 *
 * @param <T> type of the records of the page
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public abstract class ManagementPageDataFetcher<T extends Serializable>
	extends ManagementDataFetcher<PaginatedList<T>> {
	/**
	 * Page size used when the client asks for none.
	 */
	private static final int DEFAULT_PAGE_SIZE = 20;

	protected ManagementPageDataFetcher(@Nonnull Evita evita) {
		super(evita);
	}

	@Nonnull
	@Override
	public final PaginatedList<T> get(DataFetchingEnvironment environment) {
		final Integer pageNumber = environment.getArgument(PageHeaderDescriptor.PAGE_NUMBER.name());
		final Integer pageSize = environment.getArgument(PageHeaderDescriptor.PAGE_SIZE.name());
		final int thePageNumber = pageNumber == null ? 1 : pageNumber;
		final int thePageSize = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
		Assert.isTrue(thePageNumber >= 1, "Page number must be at least 1, but was " + thePageNumber + ".");
		Assert.isTrue(thePageSize >= 1, "Page size must be at least 1, but was " + thePageSize + ".");
		return fetchPage(environment, thePageNumber, thePageSize);
	}

	/**
	 * Fetches the requested page.
	 *
	 * @param environment environment carrying the arguments of the query
	 * @param pageNumber  number of the page, indexed from 1
	 * @param pageSize    number of records per page
	 * @return the page
	 */
	@Nonnull
	protected abstract PaginatedList<T> fetchPage(
		@Nonnull DataFetchingEnvironment environment,
		int pageNumber,
		int pageSize
	);
}
