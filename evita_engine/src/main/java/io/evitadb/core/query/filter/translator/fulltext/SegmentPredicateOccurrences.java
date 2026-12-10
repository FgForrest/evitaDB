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

package io.evitadb.core.query.filter.translator.fulltext;

import io.evitadb.api.query.filter.EntityHaving;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * Text occurrence positions of a segment predicate, in the query's global id space.
 *
 * @param segment zero-based segment ordinal across all containers
 * @param positions child slots from the ordering root to this segment
 * @param predicate original predicate or null for a segment without one
 * @param occurrences immutable occurrences in document order with paths relative to the synthetic filter root
 */
public record SegmentPredicateOccurrences(
	int segment, @Nonnull int[] positions, @Nullable EntityHaving predicate,
	@Nonnull List<TextMatchesOccurrence> occurrences
) {
	/**
	 * Detaches structural metadata for publication.
	 *
	 * @param segment zero-based segment ordinal across all containers
	 * @param positions child slots from the ordering root to this segment
	 * @param predicate original predicate or null for a segment without one
	 * @param occurrences occurrences with global ids and predicate-relative paths
	 */
	public SegmentPredicateOccurrences {
		positions = positions.clone();
		occurrences = List.copyOf(occurrences);
	}

	/**
	 * Returns a detached path to the segment.
	 *
	 * @return child slots from the ordering root
	 */
	@Nonnull
	@Override
	public int[] positions() {
		return this.positions.clone();
	}
}
