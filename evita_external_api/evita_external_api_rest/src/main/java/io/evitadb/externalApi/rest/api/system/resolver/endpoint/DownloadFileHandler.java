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
import io.evitadb.externalApi.api.system.management.SystemManagementService;
import io.evitadb.externalApi.http.EndpointResponse;
import io.evitadb.externalApi.http.NotFoundEndpointResponse;
import io.evitadb.externalApi.rest.api.system.model.DownloadFileEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;
import io.evitadb.externalApi.rest.io.RestEndpointHandler;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Downloads the contents of one file of the export storage (`GET /files/{fileId}/content`) as a binary stream, or
 * answers `404` when the file does not exist. The file is opened before the response starts, so every failure that
 * can be reported as a status is; the streaming itself, its backpressure and timeout handling are done by
 * {@link io.evitadb.externalApi.http.EndpointHandler}.
 *
 * The handler declares no response media types: the media type of the response is the one of the file, so it takes
 * no part in content negotiation.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class DownloadFileHandler extends RestEndpointHandler<SystemRestHandlingContext> {

	@Nonnull private final SystemManagementService managementService;

	/**
	 * Creates the instance.
	 */
	public DownloadFileHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
		super(restHandlingContext);
		this.managementService = new SystemManagementService(restHandlingContext.getEvita());
	}

	@Nonnull
	@Override
	protected CompletableFuture<EndpointResponse> doHandleRequest(
		@Nonnull RestEndpointExecutionContext executionContext
	) {
		final UUID fileId = (UUID) getParametersFromRequest(executionContext)
			.get(DownloadFileEndpointHeaderDescriptor.FILE_ID.name());
		executionContext.requestExecutedEvent().finishInputDeserialization();
		return executionContext.executeAsyncInRequestThreadPool(
			() -> ManagementHandler.measured(
				executionContext,
				() -> this.managementService.openFile(fileId)
					.map(EndpointResponse.class::cast)
					.orElseGet(NotFoundEndpointResponse::new)
			)
		);
	}

	@Nonnull
	@Override
	public Set<HttpMethod> getSupportedHttpMethods() {
		return Set.of(HttpMethod.GET);
	}
}
