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
import io.evitadb.externalApi.rest.api.system.dto.BackupCatalogRequestDto;
import io.evitadb.externalApi.rest.api.system.model.BackupCatalogRequestDescriptor;
import io.evitadb.externalApi.rest.api.system.model.CatalogsHeaderDescriptor;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Starts a backup (`POST /catalogs-async/{name}/actions/backup`) or a full backup
 * (`POST /catalogs-async/{name}/actions/full-backup`) of a catalog and answers with the status of the backup task.
 * A missing catalog is answered with `404`, a catalog that refuses a read-write session (e.g. a read-only one) with
 * `400`, exactly as the gRPC API does.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class BackupCatalogHandler extends ManagementHandler {

	/**
	 * Whether the handler starts a full backup, which takes no request body.
	 */
	private final boolean full;

	/**
	 * Creates the instance.
	 */
	public BackupCatalogHandler(@Nonnull SystemRestHandlingContext restHandlingContext, boolean full) {
		super(restHandlingContext);
		this.full = full;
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
		final CompletableFuture<BackupCatalogRequestDto> body = this.full ?
			CompletableFuture.completedFuture(new BackupCatalogRequestDto(null, null, null)) :
			parseRequestBody(executionContext, BackupCatalogRequestDto.class);
		return body.thenCompose(request -> {
			executionContext.requestExecutedEvent().finishInputDeserialization();
			return executionContext.executeAsyncInTransactionThreadPool(
				() -> measured(
					executionContext,
					() -> (this.full ?
						this.managementService.fullBackupCatalog(catalogName) :
						this.managementService.backupCatalog(
							catalogName,
							parseMoment(request.pastMoment(), BackupCatalogRequestDescriptor.PAST_MOMENT.name()),
							request.catalogVersion(),
							Boolean.TRUE.equals(request.includingWal())
						))
						.map(task -> taskAccepted(executionContext, task))
						.orElseGet(NotFoundEndpointResponse::new)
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
		return this.full ? Set.of() : DEFAULT_SUPPORTED_CONTENT_TYPES;
	}
}
