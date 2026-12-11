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

import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.VariantLane;

import javax.annotation.Nonnull;
import javax.annotation.concurrent.Immutable;

/**
 * An input reaching a dictionary stem in one walk.
 * @param kind walk and input array
 * @param input position in that array as passed to expansion
 * @param distance smallest recorded distance from that input through this walk
 */
@Immutable
record FulltextTermReach(@Nonnull Kind kind, int input, int distance) {
	/** Identifies the input array and matching class of each walk. */
	enum Kind {
		/** An analyzed variant equal to the stem. */
		VARIANT_EXACT(VariantLane.ANALYZED, FulltextTermExactness.EXACT),
		/** A typed surface word equal to a surface form in the surface-form lane, whose stem it yields. */
		SURFACE_EXACT(VariantLane.SURFACE_FORM, FulltextTermExactness.EXACT),
		/** An analyzed variant the stem starts with. */
		VARIANT_PREFIX(VariantLane.ANALYZED, FulltextTermExactness.PREFIX),
		/** A raw fragment the stem starts with. */
		FRAGMENT_PREFIX(VariantLane.FRAGMENT, FulltextTermExactness.PREFIX),
		/** A raw fragment that starts a surface form in the surface-form lane, which yields the stem. */
		FRAGMENT_SURFACE_PREFIX(VariantLane.FRAGMENT, FulltextTermExactness.PREFIX),
		/** An analyzed variant within its edit budget of the stem, or of a stem prefix in an open-ended walk. */
		VARIANT_TYPO(VariantLane.ANALYZED, FulltextTermExactness.FUZZY),
		/** A typed surface word within its edit budget of a surface form in the lane, which yields the stem. */
		SURFACE_TYPO(VariantLane.SURFACE_FORM, FulltextTermExactness.FUZZY);

		/** Lane of the input array that a reach's `input` position indexes. */
		@Nonnull private final VariantLane lane;
		@Nonnull private final FulltextTermExactness exactness;

		/**
		 * Labels a walk.
		 * @param lane lane supplying the input
		 * @param exactness matching class of the walk
		 */
		Kind(@Nonnull VariantLane lane, @Nonnull FulltextTermExactness exactness) {
			this.lane = lane;
			this.exactness = exactness;
		}

		/**
		 * Identifies the indexed input.
		 * @return the lane of the array passed to expansion
		 */
		@Nonnull
		VariantLane lane() {
			return this.lane;
		}

		/**
		 * Identifies the walk's matching class.
		 * @return the existing expansion leg identity
		 */
		@Nonnull
		FulltextTermExactness exactness() {
			return this.exactness;
		}
	}
}
