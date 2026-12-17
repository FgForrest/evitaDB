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
 * Claim on a reference with a declared upper limit and a counterpart. An explicit insert or a possible
 * owner creation can claim the limit. Parallel writes that share the claim conflict under every policy.
 * For a move between scopes, the limit is checked only within the moving transaction because the scope
 * mutation carries only the destination scope.
 *
 * @param entityType collection owning the limited reference
 * @param entityPrimaryKey primary key of the owner
 * @param referenceName name of the limited reference
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public record ReferenceCardinalityConflictKey(
	@Nonnull String entityType,
	int entityPrimaryKey,
	@Nonnull String referenceName
) implements ConflictKey {

	@Override
	@Nonnull
	public ConflictScope conflictScope() {
		return ConflictScope.REFERENCE_CARDINALITY;
	}

	/**
	 * Describes the reference whose upper limit is being protected.
	 *
	 * @return the reference name and the identity of its owner
	 */
	@Override
	@Nonnull
	public String toString() {
		return "cardinality of reference `" + this.referenceName + "` of entity `" +
			this.entityType + "` with primary key `" + this.entityPrimaryKey + '`';
	}
}
