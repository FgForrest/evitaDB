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
import io.evitadb.externalApi.http.EndpointResponse;
import io.evitadb.externalApi.http.NotFoundEndpointResponse;
import io.evitadb.externalApi.rest.api.system.dto.RestoreCatalogToVersionRequestDto;
import io.evitadb.externalApi.rest.api.system.model.CatalogsHeaderDescriptor;
import io.evitadb.externalApi.rest.api.system.model.RestoreCatalogToVersionRequestDescriptor;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Restores a catalog to an earlier version (`POST /catalogs-async/{name}/actions/restore-to-version`) and answers with
 * the status of the restore task. A missing source catalog is answered with `404`, an unavailable version with
 * `400`.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class RestoreCatalogToVersionHandler extends ManagementHandler {

	/**
	 * Creates the instance.
	 */
	public RestoreCatalogToVersionHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
		super(restHandlingContext);
	}

	@Override
	protected boolean modifiesData() {
		return true;
	}

	@Nonnull
	@Override
	protected CompletableFuture<EndpointResponse> doHandleRequest(
		@Nonnull RestEndpointExecutionContext executionContext
	) {
		final String catalogName = (String) getParametersFromRequest(executionContext)
			.get(CatalogsHeaderDescriptor.NAME.name());
		return parseRequestBody(executionContext, RestoreCatalogToVersionRequestDto.class)
			.thenCompose(request -> {
				executionContext.requestExecutedEvent().finishInputDeserialization();
				return executionContext.executeAsyncInTransactionThreadPool(
					() -> measured(
						executionContext,
						() -> {
							if (getEvita().getCatalogInstance(catalogName).isEmpty()) {
								return new NotFoundEndpointResponse();
							}
							return taskAccepted(
								executionContext,
								getEvita().management().restoreCatalogToVersion(
									catalogName,
									parseMoment(
										request.pastMoment(),
										RestoreCatalogToVersionRequestDescriptor.PAST_MOMENT.name()
									),
									request.catalogVersion(),
									request.targetCatalogName()
								)
							);
						}
					)
				);
			});
	}

	@Nonnull
	@Override
	public Set<HttpMethod> getSupportedHttpMethods() {
		return Set.of(HttpMethod.POST);
	}

	@Nonnull
	@Override
	public Set<String> getSupportedRequestContentTypes() {
		return DEFAULT_SUPPORTED_CONTENT_TYPES;
	}
}
