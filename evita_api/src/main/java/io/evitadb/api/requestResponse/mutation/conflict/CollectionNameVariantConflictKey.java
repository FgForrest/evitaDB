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

import io.evitadb.utils.NamingConvention;

import javax.annotation.Nonnull;

/**
 * Reserves a collection name in the namespace of one naming convention.
 *
 * @param convention the convention used to generate the name
 * @param name the generated name variant
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public record CollectionNameVariantConflictKey(@Nonnull NamingConvention convention, @Nonnull String name)
	implements ConflictKey {

	/** Returns the collection scope used by conflict diagnostics. */
	@Nonnull
	@Override
	public ConflictScope conflictScope() {
		return ConflictScope.COLLECTION;
	}

	/** Describes the reserved name and its convention. */
	@Nonnull
	@Override
	public String toString() {
		return "collection name variant `" + this.name + "` (" + this.convention + ")";
	}
}
