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

package io.evitadb.api.requestResponse.mutation.conflict;

import javax.annotation.Nonnull;

/**
 * Conflict key for a dependency on an entity collection's schema. It overlaps collection-wide operations and
 * sits alongside entity keys, so a dependency on the schema does not conflict with entity-scoped writes.
 *
 * @param entityType the collection whose schema the mutation depends on
 */
public record EntitySchemaConflictKey(@Nonnull String entityType) implements ConflictKey {

	/** Returns the collection-wide scope that contains this schema. */
	@Nonnull
	@Override
	public ConflictKey parentConflictKey() {
		return new CollectionConflictKey(this.entityType);
	}

	/** Returns the collection schema scope used by conflict diagnostics. */
	@Nonnull
	@Override
	public ConflictScope conflictScope() {
		return ConflictScope.COLLECTION_SCHEMA;
	}

	/** Describes the dependency in a conflict error. */
	@Nonnull
	@Override
	public String toString() {
		return "schema of entity collection `" + this.entityType + '`';
	}
}
