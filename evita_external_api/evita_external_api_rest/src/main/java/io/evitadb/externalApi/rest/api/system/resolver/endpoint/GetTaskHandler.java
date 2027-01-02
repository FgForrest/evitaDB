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
import io.evitadb.externalApi.http.SuccessEndpointResponse;
import io.evitadb.externalApi.rest.api.system.model.GetTaskEndpointHeaderDescriptor;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Returns the status of one task (`GET /tasks/{taskId}`), or `404` when the server does not know it.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public class GetTaskHandler extends ManagementHandler {

	/**
	 * Creates the instance.
	 */
	public GetTaskHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
		super(restHandlingContext);
	}

	@Nonnull
	@Override
	protected CompletableFuture<EndpointResponse> doHandleRequest(
		@Nonnull RestEndpointExecutionContext executionContext
	) {
		final UUID taskId = (UUID) getParametersFromRequest(executionContext)
			.get(GetTaskEndpointHeaderDescriptor.TASK_ID.name());
		executionContext.requestExecutedEvent().finishInputDeserialization();
		return executionContext.executeAsyncInRequestThreadPool(
			() -> measured(
				executionContext,
				() -> getEvita().management()
					.getTaskStatus(taskId)
					.map(status -> (EndpointResponse) new SuccessEndpointResponse(this.serializer.serialize(status)))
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
