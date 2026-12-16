/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.externalApi.rest.io.webSocket;

import com.fasterxml.jackson.databind.JsonMappingException;
import io.evitadb.externalApi.rest.exception.RestInvalidArgumentException;
import io.evitadb.externalApi.rest.io.RestHandlingContext;
import io.evitadb.utils.ExceptionUtils;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.reactivestreams.Publisher;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

/**
 * Executor processes incoming WebSocket messages based on the payload and returns a publisher.
 *
 * @see RestWebSocketHandler
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2025
 */
@RequiredArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class RestWebSocketExecutor<CTX extends RestHandlingContext, P> {

	@Nonnull
	protected final CTX restHandlingContext;

	@Nonnull
	public Publisher<Object> subscribe(@Nonnull Map<String, Object> payload) {
		return this.doSubscribe(this.parsePayload(payload, this.getPayloadType()));
	}

	@Nonnull
	protected abstract Publisher<Object> doSubscribe(@Nullable P payload);

	@Nonnull
	protected abstract Class<P> getPayloadType();

	/**
	 * Converts the payload to the requested type.
	 *
	 * @param payload the input payload
	 * @param dataClass the target class
	 * @param <T> the target type
	 * @return the converted payload, or `null` for `Void` or an empty payload
	 * @throws RestInvalidArgumentException when the payload cannot be converted to the target type
	 */
	@Nullable
	protected <T> T parsePayload(@Nonnull Map<String, Object> payload, @Nonnull Class<T> dataClass) {
		if (Void.class.equals(dataClass) || payload.isEmpty()) {
			return null;
		}
		try {
			return this.restHandlingContext.getObjectMapper().convertValue(payload, dataClass);
		} catch (IllegalArgumentException e) {
			throw new RestInvalidArgumentException(describeInvalidPayload(e), e);
		}
	}

	/**
	 * Reports the JSON path without including Jackson's Java type names or the rejected value.
	 *
	 * @param failure conversion failure from the object mapper
	 * @return the public message, with a generic fallback when the mapper provides no path
	 */
	@Nonnull
	private static String describeInvalidPayload(@Nonnull IllegalArgumentException failure) {
		final JsonMappingException mapping = ExceptionUtils.findInCauseChain(failure, JsonMappingException.class);
		if (mapping != null) {
			final StringBuilder path = new StringBuilder(48);
			for (final JsonMappingException.Reference reference : mapping.getPath()) {
				if (reference.getFieldName() != null) {
					if (!path.isEmpty()) {
						path.append('.');
					}
					path.append(reference.getFieldName());
				} else if (reference.getIndex() >= 0) {
					path.append('[').append(reference.getIndex()).append(']');
				}
			}
			if (!path.isEmpty()) {
				return "Invalid value of field `" + path + "`.";
			}
		}
		return "Invalid subscription payload.";
	}
}
