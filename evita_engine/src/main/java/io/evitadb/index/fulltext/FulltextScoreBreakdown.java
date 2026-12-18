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

package io.evitadb.index.fulltext;

import com.carrotsearch.hppc.IntArrayList;
import com.carrotsearch.hppc.IntHashSet;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Expansion;
import io.evitadb.roaringbitmap.PeekableIntRankIterator;
import io.evitadb.utils.Assert;
import io.evitadb.utils.NumberUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Map;
import java.util.PrimitiveIterator.OfInt;
import java.util.TreeMap;

/**
 * Evidence of a formula's scoring fold for the explained keys.
 * Treat the arrays as read-only. Record equality compares arrays by identity.
 *
 * @param keys the primary keys in the requested order
 * @param placeIds sorted distinct place ids of every expansion
 * @param placeWeights first expansion's weight for each place, aligned with the ids
 * @param unitsAsked total matchable units before saturation, counting at least one per word
 * @param perKey breakdown aligned with the keys
 */
public record FulltextScoreBreakdown(
	@Nonnull int[] keys, @Nonnull int[] placeIds, @Nonnull float[] placeWeights, int unitsAsked,
	@Nonnull KeyBreakdown[] perKey
) {

	/** Hit places of every word without a hit; a zero-length array cannot be written, so all such words share it. */
	@Nonnull private static final WordPlaceBreakdown[] NO_PLACES = new WordPlaceBreakdown[0];

	/**
	 * Replays the fold over the explained keys after ordinary scoring has returned. Sorts the page keys once in
	 * unsigned order and keeps their original result indexes. Each expansion uses at most one forward posting
	 * cursor for the whole page, seeking across Roaring containers in unsigned order or walking plain bitmaps
	 * in their own order and binary-searching the sorted page keys for each posting. Each posting or whole skipped
	 * container is passed at most once per expansion. The cursor supplies nondecreasing posting ordinals, so
	 * the impact reader traverses each of its chunks at most once.
	 *
	 * @param keys primary keys to explain
	 * @param tokens expansions grouped by formula word
	 * @param partEnds optional exclusive ends of the original and split parts for each word
	 * @param policy the scoring policy used by the formula
	 * @return the candidate-aligned score evidence
	 */
	@Nonnull
	public static FulltextScoreBreakdown compute(
		@Nonnull int[] keys, @Nonnull Expansion[][] tokens, @Nullable int[][] partEnds,
		@Nonnull FulltextScoringPolicy policy
	) {
		Assert.isPremiseValid(
			tokens.length <= FulltextPhaseOneScorer.MAX_QUERY_TOKENS,
			() -> "A query may carry at most " + FulltextPhaseOneScorer.MAX_QUERY_TOKENS +
				" tokens, " + tokens.length + " were passed!"
		);
		FulltextPhaseOneScorer.validatePartEnds(tokens, partEnds);
		final IntHashSet ids = new IntHashSet();
		for (final Expansion[] word : tokens) {
			for (final Expansion expansion : word) {
				ids.add(expansion.placeId());
			}
		}
		final int[] placeIds = ids.toArray();
		Arrays.sort(placeIds);
		final float[] placeWeights = new float[placeIds.length];
		final char[][] tables = new char[placeIds.length][];
		final long[] orderedKeys = new long[keys.length];
		for (int k = 0; k < keys.length; k++) {
			// Flipping the sign bit makes a signed long sort put the key in unsigned order.
			orderedKeys[k] = NumberUtils.pack(keys[k] ^ Integer.MIN_VALUE, k);
		}
		Arrays.sort(orderedKeys);
		final int[] pageImpacts = new int[keys.length];
		final WordBreakdown[][] wordsByKey = new WordBreakdown[keys.length][tokens.length];
		final int[] matched = new int[keys.length];
		int unitsAsked = 0;
		for (int word = 0; word < tokens.length; word++) {
			final int[] ends = partEnds == null ? null : partEnds[word];
			final int partCount = ends == null ? 0 : Math.max(0, ends.length - 1);
			unitsAsked += Math.max(1, partCount);
			final WordHits[] hits = new WordHits[keys.length];
			int part = 0;
			for (int e = 0; e < tokens[word].length; e++) {
				final Expansion expansion = tokens[word][e];
				if (partCount > 0) {
					while (e >= ends[part]) {
						part++;
					}
				}
				final int place = Arrays.binarySearch(placeIds, expansion.placeId());
				// Even an expansion without postings is eligible to determine the place's table.
				if (tables[place] == null) {
					placeWeights[place] = expansion.weight();
					tables[place] = policy.getWeightedImpacts(expansion.weight());
				}
				readPageImpacts(expansion, orderedKeys, pageImpacts);
				for (int k = 0; k < keys.length; k++) {
					final int impact = pageImpacts[k];
					if (impact >= 0) {
						if (hits[k] == null) {
							hits[k] = new WordHits();
						}
						hits[k].add(expansion, e, place, impact, part, partCount);
					}
				}
			}
			for (int k = 0; k < keys.length; k++) {
				final WordHits hit = hits[k];
				final WordBreakdown breakdown = hit == null
					? new WordBreakdown(0, -1, false, null, NO_PLACES)
					: hit.finish(tables, 255 - matched[k]);
				wordsByKey[k][word] = breakdown;
				matched[k] += breakdown.units();
			}
		}
		final KeyBreakdown[] perKey = new KeyBreakdown[keys.length];
		for (int k = 0; k < keys.length; k++) {
			perKey[k] = foldKey(wordsByKey[k], matched[k], placeIds.length, policy);
		}
		return new FulltextScoreBreakdown(keys, placeIds, placeWeights, unitsAsked, perKey);
	}

	/**
	 * Reads one expansion's aligned impacts in posting order.
	 *
	 * @param expansion posting list and its ordinal-aligned impacts
	 * @param orderedKeys unsigned-sorted keys packed with their original page indexes
	 * @param pageImpacts destination in original page order, filled with -1 for misses
	 */
	private static void readPageImpacts(
		@Nonnull Expansion expansion, @Nonnull long[] orderedKeys, @Nonnull int[] pageImpacts
	) {
		Arrays.fill(pageImpacts, -1);
		if (orderedKeys.length == 0) {
			return;
		}
		final Bitmap postings = expansion.postings();
		final ImpactView.Reader reader = expansion.impacts().reader();
		if (postings instanceof final RoaringBitmapBackedBitmap roaring) {
			final PeekableIntRankIterator cursor = roaring.getRoaringBitmap().getIntRankIterator();
			for (final long entry : orderedKeys) {
				final int key = NumberUtils.unpackHigh(entry) ^ Integer.MIN_VALUE;
				cursor.advanceIfNeeded(key);
				if (!cursor.hasNext()) {
					return;
				}
				if (cursor.peekNext() == key) {
					pageImpacts[NumberUtils.unpackLow(entry)] =
						Byte.toUnsignedInt(reader.impactAt(cursor.peekNextRank() - 1));
				}
			}
		} else {
			final OfInt cursor = postings.iterator();
			int remaining = orderedKeys.length;
			for (int ordinal = 0; remaining > 0 && cursor.hasNext(); ordinal++) {
				final int key = cursor.nextInt() ^ Integer.MIN_VALUE;
				// Index zero is the first possible page index for this posting.
				final int position = Arrays.binarySearch(orderedKeys, NumberUtils.pack(key, 0));
				int index = position >= 0 ? position : -position - 1;
				if (index < orderedKeys.length && NumberUtils.unpackHigh(orderedKeys[index]) == key) {
					final int impact = Byte.toUnsignedInt(reader.impactAt(ordinal));
					do {
						pageImpacts[NumberUtils.unpackLow(orderedKeys[index++])] = impact;
						remaining--;
					} while (index < orderedKeys.length && NumberUtils.unpackHigh(orderedKeys[index]) == key);
				}
			}
		}
	}

	/**
	 * Sums the quantized word contributions, caps each place and packs the quality and strength lanes.
	 *
	 * @param words evidence in formula word order
	 * @param matched saturated matched units
	 * @param placeCount number of places searched by the formula
	 * @param policy scoring policy for the bonus and combined strength
	 * @return score evidence for one key
	 */
	@Nonnull
	private static KeyBreakdown foldKey(
		@Nonnull WordBreakdown[] words, int matched, int placeCount, @Nonnull FulltextScoringPolicy policy
	) {
		final int[] raw = new int[placeCount];
		final long[] beforeCaps = new long[placeCount];
		int typo = 0;
		int inexact = 0;
		for (final WordBreakdown word : words) {
			if (word.matchClass() != null) {
				typo = Math.min(255, typo + word.distance());
				if (!word.exact()) {
					inexact++;
				}
				for (final WordPlaceBreakdown place : word.places()) {
					raw[place.place()] += place.rawImpact();
					beforeCaps[place.place()] += place.tableUnits();
				}
			}
		}
		final PlaceBreakdown[] places = new PlaceBreakdown[placeCount];
		int best = 0;
		long sum = 0;
		for (int p = 0; p < placeCount; p++) {
			// Nonnegative entries make the final cap equivalent to capping after each addition.
			final int units = (int) Math.min(FulltextScoringPolicy.MAX_STRENGTH, beforeCaps[p]);
			places[p] = new PlaceBreakdown(raw[p], beforeCaps[p], units);
			best = Math.max(best, units);
			sum += units;
		}
		if (matched == 0) {
			return new KeyBreakdown(0, 0, 0, 0, 0, 0, 0, 0, places, words);
		}
		final int strength = policy.combine(best, sum);
		final long composite = ((long) matched << 56)
			| ((long) (255 - typo) << 48)
			| ((long) (255 - inexact) << 40)
			| ((long) strength << FulltextScoringPolicy.STRENGTH_SHIFT);
		return new KeyBreakdown(
			composite, matched, typo, inexact, best, sum, policy.bonus(sum - best), strength - best, places, words
		);
	}

	/**
	 * One key's score and the operands used to compose it.
	 *
	 * @param composite the packed score, zero without a match
	 * @param matchedUnits saturated count of covered query units
	 * @param typoPenalty saturated sum of best word distances
	 * @param exactnessPenalty number of hit words without an exact match
	 * @param bestPlaceUnits largest capped place strength
	 * @param placeUnitsSum wide sum of capped place strengths
	 * @param requestedBonus rounded bonus on the sum of the other places
	 * @param creditedBonus bonus admitted by the combined strength cap
	 * @param places evidence aligned with all place ids
	 * @param words evidence aligned with all formula words
	 */
	public record KeyBreakdown(
		long composite, int matchedUnits, int typoPenalty, int exactnessPenalty, int bestPlaceUnits, long placeUnitsSum,
		long requestedBonus, int creditedBonus, @Nonnull PlaceBreakdown[] places, @Nonnull WordBreakdown[] words
	) { }

	/**
	 * The strength accumulated for one place.
	 *
	 * @param raw sum of unweighted per-word maxima
	 * @param unitsBeforeCap wide sum of rounded and individually capped table entries
	 * @param units fixed-point strength capped at 65535
	 */
	public record PlaceBreakdown(int raw, long unitsBeforeCap, int units) { }

	/**
	 * Match quality and place contributions for one formula word, including its split parts.
	 *
	 * @param units units added to the matched lane, limited by the lane's remaining capacity
	 * @param distance smallest edit distance, or -1 without a hit
	 * @param exact whether any expansion hit exactly
	 * @param matchClass best matching class among hits, or null without a hit
	 * @param places only the hit places, ordered by place index
	 */
	public record WordBreakdown(
		int units, int distance, boolean exact, @Nullable FulltextTermExactness matchClass,
		@Nonnull WordPlaceBreakdown[] places
	) { }

	/**
	 * Strength and term links for a single word in one place.
	 *
	 * @param place index into the breakdown's place ids
	 * @param rawImpact maximum raw impact among expansions that hit
	 * @param tableUnits fixed-point entry for the maximum raw impact, with 65535 at the table cap
	 * @param winner index within the word of the first expansion with the maximum raw impact
	 * @param hitExpansions indexes within the word of all hits, in expansion order
	 * @param hitImpacts unsigned raw impacts aligned with the hit indexes
	 */
	public record WordPlaceBreakdown(
		int place, int rawImpact, int tableUnits, int winner, @Nonnull int[] hitExpansions, @Nonnull int[] hitImpacts
	) { }

	/** Collects one word's hits for one key until all its expansions have been visited. */
	private static final class WordHits {
		@Nonnull private final Map<Integer, PlaceHits> places = new TreeMap<>();
		private int units;
		private int distance = Integer.MAX_VALUE;
		private int lastPart;
		@Nullable private FulltextTermExactness matchClass;

		/**
		 * Records a hit and merges its quality and split coverage.
		 *
		 * @param expansion the expansion that hit
		 * @param index the expansion's index in the word
		 * @param place the place's index in sorted place order
		 * @param impact the unsigned raw impact of the hit
		 * @param part the part that hit, with zero denoting the original
		 * @param partCount the number of split parts, zero for an ordinary word
		 */
		private void add(@Nonnull Expansion expansion, int index, int place, int impact, int part, int partCount) {
			this.distance = Math.min(this.distance, expansion.distance());
			final FulltextTermExactness exactness = expansion.exactness();
			if (this.matchClass == null || exactness.compareTo(this.matchClass) < 0) {
				this.matchClass = exactness;
			}
			if (partCount == 0) {
				this.units = 1;
			} else if (this.lastPart != -1 && (part == 0 || part != this.lastPart)) {
				// The original covers all parts. Consecutive expansions of any other part count once.
				this.units += part == 0 ? partCount : 1;
				this.lastPart = part == 0 ? -1 : part;
			}
			this.places.computeIfAbsent(place, key -> new PlaceHits()).add(index, impact);
		}

		/**
		 * Quantizes each hit place's maximum and reports the units that fit into the matched lane.
		 *
		 * @param tables scoring tables aligned to place indexes
		 * @param remaining remaining capacity in the matched lane
		 * @return evidence for this hit word
		 */
		@Nonnull
		private WordBreakdown finish(@Nonnull char[][] tables, int remaining) {
			final WordPlaceBreakdown[] hits = new WordPlaceBreakdown[this.places.size()];
			int index = 0;
			for (final Map.Entry<Integer, PlaceHits> entry : this.places.entrySet()) {
				final int place = entry.getKey();
				hits[index++] = entry.getValue().finish(place, tables[place]);
			}
			return new WordBreakdown(
				Math.min(this.units, remaining), this.distance, this.matchClass == FulltextTermExactness.EXACT,
				this.matchClass, hits
			);
		}
	}

	/** Retains all hits in expansion order and the first expansion with the maximum impact. */
	private static final class PlaceHits {
		@Nonnull private final IntArrayList expansions = new IntArrayList();
		@Nonnull private final IntArrayList impacts = new IntArrayList();
		private int rawImpact = -1;
		private int winner;

		/**
		 * Appends a hit, updating the winner only on a strict improvement.
		 *
		 * @param index the hit expansion's index within its word
		 * @param impact the unsigned impact at this key's posting ordinal
		 */
		private void add(int index, int impact) {
			this.expansions.add(index);
			this.impacts.add(impact);
			if (impact > this.rawImpact) {
				this.rawImpact = impact;
				this.winner = index;
			}
		}

		/**
		 * Applies the place table to the winning impact.
		 *
		 * @param place index into the breakdown's place ids
		 * @param table the scorer's quantized impact table for this place
		 * @return the word's contribution for this place and its term links
		 */
		@Nonnull
		private WordPlaceBreakdown finish(int place, @Nonnull char[] table) {
			return new WordPlaceBreakdown(
				place, this.rawImpact, table[this.rawImpact], this.winner, this.expansions.toArray(),
				this.impacts.toArray()
			);
		}
	}
}
