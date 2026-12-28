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

package io.evitadb.core.query.algebra.fulltext;

import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.MaskedReferenceScores;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;

import javax.annotation.Nonnull;

import java.util.Map;

/**
 * Scores a direct reference text place with reference-attribute union impacts, masked to owners matched by
 * positive occurrences. Odd negation depth contributes no owners; double negation contributes normally.
 * Partitions sharing a preparation accumulate one mask. The shared union retains reference attribute schema
 * defaults. Each scoring request supplies its ordering's overrides. This source applies no referenced-entity
 * factor and never truncates the candidate array.
 */
public final class ReferenceFulltextScoreAccessor implements FulltextScoreAccessor {
	/** Shared rank-time preparation, hidden from the formula tree. */
	@Nonnull private final FulltextFormula union;
	/** Positive text matches in the actual rows evaluated by this visitor. */
	@Nonnull private final BaseBitmap matches = new BaseBitmap();

	/**
	 * Creates one scope copy of a direct reference text place.
	 * @param membership scope's memoized reference membership and union preparation
	 */
	public ReferenceFulltextScoreAccessor(@Nonnull ReferenceFulltextFormula membership) {
		this.union = membership.getUnion();
	}

	/**
	 * Accumulates positive matches from one actual materialized or virtual row subset.
	 * @param owners owners matched by a positive occurrence; callers exclude occurrences under odd negation depth
	 */
	public void include(@Nonnull Bitmap owners) {
		this.matches.addAll(owners);
	}

	/**
	 * Accumulates one virtual owner's positive match without a temporary bitmap.
	 * @param owner owner matched by a positive occurrence
	 */
	public void include(int owner) {
		this.matches.add(owner);
	}

	/**
	 * Accumulates row matches only when both masks are scored by the same memoized union formula.
	 *
	 * @param other another visit to rows of the same place and scope
	 * @return true if the masks were merged, false if the caller must keep both preparations for scoring
	 */
	public boolean tryMerge(@Nonnull ReferenceFulltextScoreAccessor other) {
		if (this.union != other.union) {
			return false;
		}
		include(other.matches);
		return true;
	}

	@Override
	public boolean providesFulltextScores() {
		return true;
	}

	/** Scores with the requesting relevance ordering's weights; preparation stays weight-independent. */
	@Nonnull
	@Override
	public Result getFulltextScores(
		@Nonnull int[] candidates,
		@Nonnull Map<Place, Float> weights
	) {
		final Result scores = this.union.getFulltextScores(candidates, weights);
		final long[] masked = scores.composites().clone();
		int matched = 0;
		for (int i = 0; i < candidates.length; i++) {
			if (!this.matches.contains(candidates[i])) {
				masked[i] = 0L;
			}
			if (masked[i] != 0L) {
				matched++;
			}
		}
		return new Result(candidates, masked, matched, scores.postingsWalked());
	}

	@Nonnull
	@Override
	public MaskedReferenceScores explainFulltextScores(@Nonnull int[] keys, @Nonnull Map<Place, Float> weights) {
		final FulltextScoreExplanation unionExplanation = this.union.explainFulltextScores(keys, weights);
		final long[] composites = unionExplanation.composites().clone();
		final boolean[] maskedOut = new boolean[keys.length];
		for (int i = 0; i < keys.length; i++) {
			if (composites[i] != 0 && !this.matches.contains(keys[i])) {
				composites[i] = 0;
				maskedOut[i] = true;
			}
		}
		return new MaskedReferenceScores(this, keys, composites, unionExplanation, maskedOut);
	}
}
