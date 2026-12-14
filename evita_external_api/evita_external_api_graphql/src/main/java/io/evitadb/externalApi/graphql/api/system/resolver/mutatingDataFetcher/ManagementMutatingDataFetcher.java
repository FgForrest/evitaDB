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

package io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher;

import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.graphql.api.resolver.dataFetcher.WriteDataFetcher;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Objects;

/**
 * Ancestor of the data fetchers of the management mutations of the system API - backups, restores, server tasks and
 * files of the export storage. It holds what they share: the engine and the reading of their arguments.
 *
 * @param <T> type of the result of the mutation
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@RequiredArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class ManagementMutatingDataFetcher<T> implements DataFetcher<T>, WriteDataFetcher {

	protected final Evita evita;

	/**
	 * Returns a mandatory argument of the mutation.
	 *
	 * @param environment environment carrying the arguments of the mutation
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
	 * Returns an optional argument of the mutation.
	 *
	 * @param environment environment carrying the arguments of the mutation
	 * @param argument    descriptor of the argument
	 * @param <A>         type of the argument
	 * @return value of the argument, null when it was not passed
	 */
	@Nullable
	protected static <A> A getArgument(
		@Nonnull DataFetchingEnvironment environment,
		@Nonnull PropertyDescriptor argument
	) {
		return environment.getArgument(argument.name());
	}

	/**
	 * Returns an optional numeric argument of the mutation as a long - GraphQL passes the value as the smallest
	 * fitting number type.
	 *
	 * @param environment environment carrying the arguments of the mutation
	 * @param argument    descriptor of the argument
	 * @return value of the argument, null when it was not passed
	 */
	@Nullable
	protected static Long getLongArgument(
		@Nonnull DataFetchingEnvironment environment,
		@Nonnull PropertyDescriptor argument
	) {
		final Number value = environment.getArgument(argument.name());
		return value == null ? null : value.longValue();
	}
}
