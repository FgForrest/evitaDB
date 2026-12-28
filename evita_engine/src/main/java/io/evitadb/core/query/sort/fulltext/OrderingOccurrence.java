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

import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.dataType.Scope;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * One relevance ordering of a query plan. Accessors, slot keys and occurrence id arrays are shared read-only.
 *
 * @param id zero-based ordering id in document order
 * @param positions child slots from the normalized ordering root
 * @param segment enclosing segment ordinal, null for an ordering outside a segment
 * @param scopes scopes this ordering ranks, null for every requested scope
 * @param weights immutable ordering overrides
 * @param policy schema scoring policy used by the sorter, null for a catalog-wide source-free ordering
 * @param accessors exact slot array passed to the sorter, empty when there is no score source
 * @param slotKeys structural source identities or reference place keys, aligned with the accessors
 * @param slotOccurrenceIds ascending distinct text occurrence ids per slot, aligned with the accessors
 */
public record OrderingOccurrence(
	int id, @Nonnull int[] positions, @Nullable Integer segment, @Nullable Set<Scope> scopes,
	@Nonnull Map<Place, Float> weights, @Nullable FulltextScoringPolicy policy,
	@Nonnull FulltextScoreAccessor[] accessors,
	@Nonnull Object[] slotKeys, @Nonnull int[][] slotOccurrenceIds
) {
	/**
	 * Detaches the path, scope set and weights; scorer data is shared.
	 *
	 * @param id zero-based ordering id in document order
	 * @param positions child slots from the normalized ordering root
	 * @param segment enclosing segment ordinal, null outside a segment
	 * @param scopes ranked scope set, null when unrestricted
	 * @param weights immutable weight overrides
	 * @param policy schema scoring policy, null for a catalog-wide source-free ordering
	 * @param accessors exact slot array passed to the sorter
	 * @param slotKeys structural keys aligned with the slots
	 * @param slotOccurrenceIds sorted distinct text ids aligned with the slots
	 */
	public OrderingOccurrence {
		positions = positions.clone();
		scopes = scopes == null ? null : Set.copyOf(scopes);
		weights = Map.copyOf(weights);
	}

	/**
	 * Returns the path of the ordering in the query.
	 *
	 * @return defensive copy of the child slots
	 */
	@Nonnull
	@Override
	public int[] positions() {
		return this.positions.clone();
	}

	/**
	 * Compares positions by content and the remaining components according to their normal equality.
	 *
	 * @param other candidate to compare
	 * @return true when all components are equal
	 */
	@Override
	public boolean equals(@Nullable Object other) {
		if (this == other) {
			return true;
		}
		return other instanceof OrderingOccurrence that && this.id == that.id &&
			Arrays.equals(this.positions, that.positions) && Objects.equals(this.segment, that.segment) &&
			Objects.equals(this.scopes, that.scopes) && this.weights.equals(that.weights) &&
			Objects.equals(this.policy, that.policy) &&
			this.accessors == that.accessors && this.slotKeys == that.slotKeys &&
			this.slotOccurrenceIds == that.slotOccurrenceIds;
	}

	/**
	 * Hashes positions by content and the other arrays by identity.
	 *
	 * @return hash consistent with {@link #equals(Object)}
	 */
	@Override
	public int hashCode() {
		return 31 * (31 * Integer.hashCode(this.id) + Arrays.hashCode(this.positions)) +
			Objects.hash(this.segment, this.scopes, this.weights, this.policy, this.accessors, this.slotKeys,
				this.slotOccurrenceIds);
	}

	/**
	 * Renders the ordering metadata with a readable positional array.
	 *
	 * @return record-style rendering with path and slots displayed by content
	 */
	@Nonnull
	@Override
	public String toString() {
		return "OrderingOccurrence[id=" + this.id + ", positions=" + Arrays.toString(this.positions) +
			", segment=" + this.segment + ", scopes=" + this.scopes + ", weights=" + this.weights +
			", policy=" + this.policy + ", accessors=" + Arrays.toString(this.accessors) +
			", slotKeys=" + Arrays.toString(this.slotKeys) +
			", slotOccurrenceIds=" + Arrays.deepToString(this.slotOccurrenceIds) + "]";
	}
}
