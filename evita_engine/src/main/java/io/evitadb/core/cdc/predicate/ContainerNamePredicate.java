/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2025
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

package io.evitadb.core.cdc.predicate;

import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.NamedLocalMutation;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.mutation.MutationPredicate;
import io.evitadb.api.requestResponse.mutation.MutationPredicateContext;
import io.evitadb.api.requestResponse.schema.mutation.NamedSchemaMutation;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Predicate that passes mutations of containers whose name is exactly one of the configured names - never a substring
 * match. {@link DataAreaPredicate} and {@link SchemaAreaPredicate} use it for every non-empty container name list
 * of a site, whether it holds one name or several:
 *
 * - a {@link NamedLocalMutation} or a {@link NamedSchemaMutation} passes when its own container name is in the set,
 *   so a schema wrapper is judged by its own name and its children are tested separately
 * - an {@link EntityMutation} passes when at least one of its local mutations is a named one whose name is in the set
 * - every other mutation is rejected
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
public class ContainerNamePredicate extends MutationPredicate {
	private final Set<String> classifierName;

	public ContainerNamePredicate(@Nonnull MutationPredicateContext context, @Nonnull String... classifierName) {
		super(context);
		this.classifierName = new HashSet<>(Arrays.asList(classifierName));
	}

	@Override
	public boolean test(Mutation mutation) {
		if (mutation instanceof NamedLocalMutation<?, ?> namedMutation) {
			return this.classifierName.contains(namedMutation.containerName());
		} else if (mutation instanceof NamedSchemaMutation namedMutation) {
			return this.classifierName.contains(namedMutation.containerName());
		} else if (mutation instanceof EntityMutation em) {
			final List<? extends LocalMutation<?, ?>> localMutations = em.getLocalMutations();
			for (LocalMutation<?, ?> localMutation : localMutations) {
				if (localMutation instanceof NamedLocalMutation<?, ?> namedMutation &&
					this.classifierName.contains(namedMutation.containerName())) {
					return true;
				}
			}
		}
		return false;
	}
}
