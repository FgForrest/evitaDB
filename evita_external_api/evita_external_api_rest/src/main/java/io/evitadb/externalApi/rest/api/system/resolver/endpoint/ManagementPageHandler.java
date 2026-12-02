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

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.linecorp.armeria.common.HttpMethod;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.externalApi.http.EndpointResponse;
import io.evitadb.externalApi.http.SuccessEndpointResponse;
import io.evitadb.externalApi.rest.api.system.model.PageEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.exception.RestInvalidArgumentException;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Ancestor of the management endpoints that return a page of records (`GET /tasks`, `GET /files`). It resolves the
 * requested page (see {@link PageEndpointHeaderDescriptor}), fetches it on the request executor and serializes it in
 * the shape of a paginated list; the descendant fetches the page and serializes one record.
 *
 * @param <T> type of the records of the page
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public abstract class ManagementPageHandler<T extends Serializable> extends ManagementHandler {
	/**
	 * Page size used when the client asks for none.
	 */
	private static final int DEFAULT_PAGE_SIZE = 20;

	/**
	 * Creates the instance.
	 *
	 * @param restHandlingContext context of the system REST API
	 */
	protected ManagementPageHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
		super(restHandlingContext);
	}

	@Nonnull
	@Override
	protected final CompletableFuture<EndpointResponse> doHandleRequest(
		@Nonnull RestEndpointExecutionContext executionContext
	) {
		final Map<String, Object> parameters = getParametersFromRequest(executionContext);
		executionContext.requestExecutedEvent().finishInputDeserialization();
		final Integer pageNumber = (Integer) parameters.get(PageEndpointHeaderDescriptor.PAGE_NUMBER.name());
		final Integer pageSize = (Integer) parameters.get(PageEndpointHeaderDescriptor.PAGE_SIZE.name());
		final int thePageNumber = pageNumber == null ? 1 : pageNumber;
		final int thePageSize = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
		if (thePageNumber < 1 || thePageSize < 1) {
			throw new RestInvalidArgumentException(
				"Page number and page size must be at least 1, but were " + thePageNumber + " and " + thePageSize +
					"."
			);
		}
		return executionContext.executeAsyncInRequestThreadPool(
			() -> measured(
				executionContext,
				() -> {
					final PaginatedList<T> page = fetchPage(parameters, thePageNumber, thePageSize);
					return new SuccessEndpointResponse(this.serializer.serializePage(page, this::serializeRecord));
				}
			)
		);
	}

	/**
	 * Fetches the requested page.
	 *
	 * @param parameters parameters of the request
	 * @param pageNumber number of the page, indexed from 1
	 * @param pageSize   number of records per page
	 * @return the page
	 */
	@Nonnull
	protected abstract PaginatedList<T> fetchPage(
		@Nonnull Map<String, Object> parameters,
		int pageNumber,
		int pageSize
	);

	/**
	 * Serializes one record of the page.
	 *
	 * @param record the record
	 * @return the JSON of the record
	 */
	@Nonnull
	protected abstract ObjectNode serializeRecord(@Nonnull T record);

	@Nonnull
	@Override
	public Set<HttpMethod> getSupportedHttpMethods() {
		return Set.of(HttpMethod.GET);
	}
}
