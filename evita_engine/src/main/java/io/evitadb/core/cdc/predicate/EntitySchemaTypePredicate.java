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

import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.mutation.MutationPredicate;
import io.evitadb.api.requestResponse.mutation.MutationPredicateContext;

import javax.annotation.Nonnull;

/**
 * Matches the collection scope that schema capture conversion establishes for the current mutation.
 *
 * The tested mutation itself is ignored: the predicate reads only the scope that
 * {@link io.evitadb.api.requestResponse.schema.mutation.SchemaMutation#toChangeCatalogCapture} assigns to the shared
 * context just before applying it, so it is meaningful only inside that conversion. A catalog-level edit outside any
 * collection, such as a global attribute change, has no scope and never matches.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
public class EntitySchemaTypePredicate extends MutationPredicate {
	private final String entityType;

	public EntitySchemaTypePredicate(@Nonnull MutationPredicateContext context, @Nonnull String entityType) {
		super(context);
		this.entityType = entityType;
	}

	@Override
	public boolean test(@Nonnull Mutation mutation) {
		return this.context.matchEntityType(this.entityType);
	}

}
