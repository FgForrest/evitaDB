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
import io.evitadb.externalApi.http.SuccessEndpointResponse;
import io.evitadb.externalApi.rest.api.system.model.DeleteFileEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Deletes one file of the export storage (`DELETE /files/{fileId}`), or answers `404` when it does not exist.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class DeleteFileHandler extends ManagementHandler {

	/**
	 * Creates the instance.
	 */
	public DeleteFileHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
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
		final UUID fileId = (UUID) getParametersFromRequest(executionContext)
			.get(DeleteFileEndpointHeaderDescriptor.FILE_ID.name());
		executionContext.requestExecutedEvent().finishInputDeserialization();
		return executionContext.executeAsyncInRequestThreadPool(
			() -> measured(
				executionContext,
				() -> {
					if (getEvita().management().getFileToFetch(fileId).isEmpty()) {
						return new NotFoundEndpointResponse();
					}
					try {
						getEvita().management().deleteFile(fileId);
					} catch (FileForFetchNotFoundException ex) {
						return new NotFoundEndpointResponse();
					}
					return SuccessEndpointResponse.NO_CONTENT;
				}
			)
		);
	}

	@Nonnull
	@Override
	public Set<HttpMethod> getSupportedHttpMethods() {
		return Set.of(HttpMethod.DELETE);
	}
}
