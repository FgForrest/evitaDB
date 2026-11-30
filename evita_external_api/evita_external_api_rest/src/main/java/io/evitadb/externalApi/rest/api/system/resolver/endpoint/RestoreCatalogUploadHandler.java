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
import io.evitadb.externalApi.api.system.management.RestoreUploadService;
import io.evitadb.externalApi.api.system.management.RestoreUploadService.RestoreUploadChunk;
import io.evitadb.externalApi.api.system.management.RestoreUploadService.RestoreUploadResult;
import io.evitadb.externalApi.http.EndpointResponse;
import io.evitadb.externalApi.http.MimeTypes;
import io.evitadb.externalApi.http.NotFoundEndpointResponse;
import io.evitadb.externalApi.http.SuccessEndpointResponse;
import io.evitadb.externalApi.rest.api.system.model.RestoreCatalogUploadEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Accepts one chunk of an uploaded backup archive (`POST /catalogs-async/restore-upload`) and restores a catalog from
 * the archive once the last chunk arrives - see {@link RestoreUploadService} for the protocol. The body is the binary
 * chunk; the parameters travel in the query. An unknown upload is answered with `404`.
 *
 * The chunk is written on the transaction thread pool detached from the cancellation of the request, so a request
 * that times out cannot interrupt the write half way. When the response to the first chunk cannot be delivered, the
 * client never learns the id of the upload, so the upload is discarded right away.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class RestoreCatalogUploadHandler extends ManagementHandler {

	@Nonnull private final RestoreUploadService restoreUploadService;

	/**
	 * Creates the instance.
	 */
	public RestoreCatalogUploadHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
		super(restHandlingContext);
		this.restoreUploadService = new RestoreUploadService(restHandlingContext.getEvita());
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
		final Map<String, Object> parameters = getParametersFromRequest(executionContext);
		final String catalogName = (String)
			parameters.get(RestoreCatalogUploadEndpointHeaderDescriptor.CATALOG_NAME.name());
		final long totalSizeInBytes = (Long)
			parameters.get(RestoreCatalogUploadEndpointHeaderDescriptor.TOTAL_SIZE_IN_BYTES.name());
		final UUID fileId = (UUID) parameters.get(RestoreCatalogUploadEndpointHeaderDescriptor.FILE_ID.name());
		final Long offset = (Long) parameters.get(RestoreCatalogUploadEndpointHeaderDescriptor.OFFSET.name());
		return readRawRequestBodyBytes(executionContext)
			.thenCompose(chunk -> {
				executionContext.requestExecutedEvent().finishInputDeserialization();
				return executionContext.executeAsyncInTransactionThreadPoolDetached(
					() -> measured(
						executionContext,
						() -> {
							final RestoreUploadResult result;
							try {
								result = this.restoreUploadService.acceptChunk(
									catalogName, totalSizeInBytes, fileId, offset, RestoreUploadChunk.of(chunk)
								);
							} catch (FileForFetchNotFoundException ex) {
								return new NotFoundEndpointResponse();
							}
							if (fileId == null) {
								final UUID taskId = result.task().taskId();
								executionContext.addUndeliveredResponseCallback(
									() -> getEvita().management().cancelTask(taskId)
								);
							}
							return new SuccessEndpointResponse(this.serializer.serialize(result));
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
		return Set.of(MimeTypes.APPLICATION_OCTET_STREAM);
	}
}
