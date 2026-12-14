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

package io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher;

import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.graphql.api.resolver.dataFetcher.ReadDataFetcher;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Objects;

/**
 * Ancestor of the data fetchers of the management queries of the system API - server tasks, files of the export
 * storage and engine operations. It holds what they share: the engine and the reading of their arguments.
 *
 * @param <T> type of the result of the query
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@RequiredArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class ManagementDataFetcher<T> implements DataFetcher<T>, ReadDataFetcher {

	protected final Evita evita;

	/**
	 * Returns a mandatory argument of the query.
	 *
	 * @param environment environment carrying the arguments of the query
	 * @param argument    descriptor of the argument
	 * @param <A>         type of the argument
	 * @return value of the argument
	 */
	@Nonnull
	protected static <A> A getRequiredArgument(
		@Nonnull DataFetchingEnvironment environment,
		@Nonnull PropertyDescriptor argument
	) {
		return Objects.requireNonNull(
			environment.getArgument(argument.name()), () -> "Argument `" + argument.name() + "` is required."
		);
	}

	/**
	 * Returns an optional list argument of strings as an array.
	 *
	 * @param environment environment carrying the arguments of the query
	 * @param argument    descriptor of the argument
	 * @return values of the argument, null when it was not passed
	 */
	@Nullable
	protected static String[] getStringArrayArgument(
		@Nonnull DataFetchingEnvironment environment,
		@Nonnull PropertyDescriptor argument
	) {
		final Object value = environment.getArgument(argument.name());
		if (value == null) {
			return null;
		} else if (value instanceof String[] array) {
			return array;
		} else if (value instanceof Collection<?> collection) {
			return collection.stream().map(Object::toString).toArray(String[]::new);
		} else {
			return new String[]{value.toString()};
		}
	}
}
