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
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.externalApi.http.EndpointResponse;
import io.evitadb.externalApi.http.NotFoundEndpointResponse;
import io.evitadb.externalApi.rest.api.system.dto.RestoreCatalogRequestDto;
import io.evitadb.externalApi.rest.api.system.model.RestoreCatalogRequestDescriptor;
import io.evitadb.externalApi.rest.exception.RestInvalidArgumentException;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Restores a catalog from a backup archive stored on the server (`POST /catalogs-async/restore`) and answers with the
 * status of the restore task. The copy of the archive is part of the task, so the request returns right away. An
 * unknown file is answered with `404`, a name of an existing catalog with `400`.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class RestoreCatalogHandler extends ManagementHandler {

	/**
	 * Creates the instance.
	 */
	public RestoreCatalogHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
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
		getParametersFromRequest(executionContext);
		return parseRequestBody(executionContext, RestoreCatalogRequestDto.class)
			.thenCompose(request -> {
				if (request.fileId() == null || request.catalogName() == null) {
					throw new RestInvalidArgumentException(
						"Both `" + RestoreCatalogRequestDescriptor.FILE_ID.name() + "` and `" +
							RestoreCatalogRequestDescriptor.CATALOG_NAME.name() + "` are required."
					);
				}
				executionContext.requestExecutedEvent().finishInputDeserialization();
				return executionContext.executeAsyncInTransactionThreadPool(
					() -> measured(
						executionContext,
						() -> {
							try {
								return taskAccepted(
									executionContext,
									getEvita().management().restoreCatalog(request.catalogName(), request.fileId())
								);
							} catch (FileForFetchNotFoundException ex) {
								return new NotFoundEndpointResponse();
							}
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
