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

import io.evitadb.api.task.Task;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.system.management.SystemManagementService;
import io.evitadb.externalApi.http.AcceptedEndpointResponse;
import io.evitadb.externalApi.http.EndpointResponse;
import io.evitadb.externalApi.rest.api.system.resolver.serializer.ManagementJsonSerializer;
import io.evitadb.externalApi.rest.exception.RestInvalidArgumentException;
import io.evitadb.externalApi.rest.io.JsonRestHandler;
import io.evitadb.externalApi.rest.io.RestEndpointExecutionContext;
import io.evitadb.externalApi.rest.metric.event.request.ExecutedEvent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Ancestor of the endpoints of the management part of the system API - server tasks (backup, restore) and files of
 * the export storage. Answers with JSON.
 *
 * Endpoints that create a task follow one rule: the request only does short, bounded work - validation, the checks
 * that can be done synchronously, and the creation of the task. Either the client receives the id of the task, or the
 * task does not go on: when the response cannot be delivered (the request timed out or was cancelled), the task is
 * cancelled.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public abstract class ManagementHandler extends JsonRestHandler<SystemRestHandlingContext> {
	/**
	 * Path item under which the asynchronous operations live; tasks live next to it under `tasks`.
	 */
	private static final String CATALOGS_ASYNC_PATH = "/catalogs-async/";
	/**
	 * Path item of the task endpoints.
	 */
	private static final String TASKS_PATH = "/tasks/";

	@Nonnull protected final ManagementJsonSerializer serializer;
	@Nonnull protected final SystemManagementService managementService;

	/**
	 * Creates the instance.
	 */
	protected ManagementHandler(@Nonnull SystemRestHandlingContext restHandlingContext) {
		super(restHandlingContext);
		this.serializer = new ManagementJsonSerializer(restHandlingContext);
		this.managementService = new SystemManagementService(restHandlingContext.getEvita());
	}

	@Nonnull
	@Override
	public LinkedHashSet<String> getSupportedResponseContentTypes() {
		return DEFAULT_SUPPORTED_CONTENT_TYPES;
	}

	/**
	 * Returns the engine.
	 *
	 * @return the engine
	 */
	@Nonnull
	protected Evita getEvita() {
		return this.restHandlingContext.getEvita();
	}

	/**
	 * Creates the `202 Accepted` response for a task the request created: the status of the task with the `Location`
	 * of its status endpoint. Registers the cancellation of the task for the case that the response is not
	 * delivered.
	 *
	 * @param executionContext context of the request
	 * @param task             the created task
	 * @return the response
	 */
	@Nonnull
	protected EndpointResponse taskAccepted(
		@Nonnull RestEndpointExecutionContext executionContext,
		@Nonnull Task<?, ?> task
	) {
		final TaskStatus<?, ?> status = task.getStatus();
		final UUID taskId = status.taskId();
		final Evita evita = getEvita();
		executionContext.addUndeliveredResponseCallback(() -> evita.management().cancelTask(taskId));
		final String path = executionContext.serviceRequestContext().path();
		final int asyncIndex = path.indexOf(CATALOGS_ASYNC_PATH);
		final String location = (asyncIndex < 0 ? "" : path.substring(0, asyncIndex)) + TASKS_PATH + taskId;
		return new AcceptedEndpointResponse(this.serializer.serialize(status), Map.of("Location", location));
	}

	/**
	 * Runs the operation measured as the evitaDB execution and marks the phases of the request.
	 *
	 * @param executionContext context of the request
	 * @param operation        the operation producing the response
	 * @return the response
	 */
	@Nonnull
	protected static EndpointResponse measured(
		@Nonnull RestEndpointExecutionContext executionContext,
		@Nonnull Supplier<EndpointResponse> operation
	) {
		final ExecutedEvent requestExecutedEvent = executionContext.requestExecutedEvent();
		final EndpointResponse response = requestExecutedEvent.measureInternalEvitaDBExecution(operation);
		requestExecutedEvent.finishOperationExecution();
		requestExecutedEvent.finishResultSerialization();
		return response;
	}

	/**
	 * Parses an ISO-8601 moment of a request body.
	 *
	 * @param value        the text, may be `null`
	 * @param propertyName name of the property, for the error message
	 * @return the moment, `null` for `null`
	 */
	@Nullable
	protected static OffsetDateTime parseMoment(@Nullable String value, @Nonnull String propertyName) {
		if (value == null) {
			return null;
		}
		try {
			return OffsetDateTime.parse(value);
		} catch (DateTimeParseException ex) {
			throw new RestInvalidArgumentException(
				"Property `" + propertyName + "` must be an ISO-8601 date and time with an offset, e.g. " +
					"`2026-11-26T10:15:00+01:00`, but was `" + value + "`."
			);
		}
	}
}
