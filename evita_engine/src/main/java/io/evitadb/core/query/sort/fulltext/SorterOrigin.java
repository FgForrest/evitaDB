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

package io.evitadb.core.query.sort.fulltext;

import io.evitadb.api.query.OrderConstraint;
import io.evitadb.core.query.sort.Sorter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Origin of one sorter at its position in the plan's sorter list. Readers identifying the data being ordered
 * must check the origin constraint and sorter type as well as the reference marker. Reference traversal can
 * publish a `referenceProperty` origin with no inline reference marker.
 *
 * @param sorter planned list element, including any scope wrapper
 * @param origin constraint that emitted the sorter, null for default order
 * @param referenceName reference name for an inline pick-first ordering, null when that marker is absent
 * @param ordering query id of a captured relevance sorter, null for other sorters
 */
public record SorterOrigin(
	@Nonnull Sorter sorter, @Nullable OrderConstraint origin, @Nullable String referenceName, @Nullable Integer ordering
) { }
