/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.core.query.filter;

import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.FilterConstraint;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Structural key of one reference text place, independent of scope and membership memoization.
 *
 * @param referenceName name of the reference
 * @param textKind direct reference attributes or a nested target query
 * @param mappingKind original entity/group mapping kind, null for direct text
 * @param origin originating filter constraint, compared by structural equality
 */
public record ReferencedFulltextPlace(
	@Nonnull String referenceName, @Nonnull ReferenceTextPlaceKind textKind,
	@Nullable EntityIndexType mappingKind, @Nonnull FilterConstraint origin
) {
}
