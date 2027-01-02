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

package io.evitadb.externalApi.graphql.io;

import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.system.management.SystemManagementService;
import io.evitadb.externalApi.exception.ExternalApiInternalError;
import io.evitadb.externalApi.exception.ExternalApiInvalidUsageException;
import io.evitadb.externalApi.graphql.exception.GraphQLInternalError;
import io.evitadb.externalApi.graphql.exception.GraphQLInvalidUsageException;
import io.evitadb.externalApi.http.EndpointHandler;
import io.evitadb.externalApi.http.EndpointResponse;
import io.evitadb.externalApi.http.NotFoundEndpointResponse;
import io.evitadb.externalApi.http.routing.RouteParameters;
import io.evitadb.utils.UUIDUtil;

import javax.annotation.Nonnull;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Plain HTTP route next to the GraphQL system API downloading the contents of a file of the export storage
 * (`GET /gql/system/files/{fileId}/content`) - GraphQL cannot transfer binary data, so the `downloadUrl` of
 * `FileForFetch` points here. The contract is the same as of the REST download endpoint: a binary stream with
 * `Content-Length` and `Content-Disposition`, or `404` for an unknown file. The logic is shared with REST through
 * {@link SystemManagementService}, the streaming through {@link EndpointHandler}.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class GraphQLFileDownloadHandler extends EndpointHandler<GraphQLSchemaEndpointExecutionContext> {
	/**
	 * Name of the path parameter carrying the id of the file.
	 */
	public static final String FILE_ID_PARAMETER = "fileId";

	@Nonnull private final Evita evita;
	@Nonnull private final SystemManagementService managementService;

	/**
	 * Creates the instance.
	 */
	public GraphQLFileDownloadHandler(@Nonnull Evita evita) {
		this.evita = evita;
		this.managementService = new SystemManagementService(evita);
	}

	@Nonnull
	@Override
	protected GraphQLSchemaEndpointExecutionContext createExecutionContext(
		@Nonnull HttpRequest httpRequest,
		@Nonnull ServiceRequestContext serviceRequestContext
	) {
		return new GraphQLSchemaEndpointExecutionContext(httpRequest, this.evita, serviceRequestContext);
	}

	@Nonnull
	@Override
	protected CompletableFuture<EndpointResponse> doHandleRequest(
		@Nonnull GraphQLSchemaEndpointExecutionContext executionContext
	) {
		final RouteParameters parameters = Objects.requireNonNull(
			executionContext.serviceRequestContext().attr(RouteParameters.KEY)
		);
		String fileIdValue = null;
		for (int i = 0; i < parameters.size(); i++) {
			if (FILE_ID_PARAMETER.equals(parameters.nameAt(i))) {
				fileIdValue = parameters.valueAt(i);
			}
		}
		final UUID fileId;
		try {
			fileId = UUIDUtil.uuid(Objects.requireNonNull(fileIdValue));
		} catch (IllegalArgumentException ex) {
			throw new GraphQLInvalidUsageException("Invalid file id: " + ex.getMessage());
		}
		return executionContext.executeAsyncInRequestThreadPool(
			() -> this.managementService.openFile(fileId)
				.map(EndpointResponse.class::cast)
				.orElseGet(NotFoundEndpointResponse::new)
		);
	}

	@Nonnull
	@Override
	public Set<HttpMethod> getSupportedHttpMethods() {
		return Set.of(HttpMethod.GET);
	}

	@Nonnull
	@Override
	protected <T extends ExternalApiInternalError> T createInternalError(@Nonnull String message) {
		//noinspection unchecked
		return (T) new GraphQLInternalError(message);
	}

	@Nonnull
	@Override
	protected <T extends ExternalApiInternalError> T createInternalError(
		@Nonnull String message,
		@Nonnull Throwable cause
	) {
		//noinspection unchecked
		return (T) new GraphQLInternalError(message, cause);
	}

	@Nonnull
	@Override
	protected <T extends ExternalApiInvalidUsageException> T createInvalidUsageException(@Nonnull String message) {
		//noinspection unchecked
		return (T) new GraphQLInvalidUsageException(message);
	}
}
