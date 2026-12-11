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

import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.NonCacheableFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.FormulaScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.PlaceWeight;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Expansion;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoreBreakdown;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * The formula a fulltext condition translates into: it computes the entities matching every token of the query, and
 * ranks them on request through {@link FulltextScoreAccessor}.
 *
 * ## What it matches
 *
 * A query is a sequence of **tokens**; each token has expanded, before this formula was built, into the
 * {@link ExpandedTerm terms} of the {@link FulltextIndex} dictionary it stands for — its stem variants, prefix
 * completions and typo neighbours, in every searched field. The match set is **strict**: an entity matches when it
 * contains, for every token, at least one of that token's terms - the intersection over tokens of the union over each
 * token's posting lists. A token that expanded into no term therefore matches nothing, and neither does the query;
 * loosening that is the opt-in relaxation the query design reserves for a later child of the constraint, never a
 * silent default, because facets, histograms and totals all stand on the match set. The terms of a split word - its
 * original and every part - all belong to its one token, so any of them satisfies the word.
 *
 * ## What it ranks
 *
 * {@link #getFulltextScores(int[], Map)} runs {@link FulltextPhaseOneScorer} over the same terms and the impact bytes
 * aligned with their postings, for whatever candidates the caller passes - typically the final result of the whole
 * filter. Scoring is not bound to the strict match set: a candidate containing only some of the tokens receives
 * a score too, below the candidates containing more, while one containing none receives a zero composite. A token
 * counts once however many of its terms hit a candidate, whichever field they came from. A split word instead
 * counts its covered parts, with original hits covering every part; quality penalties still count once for the
 * whole word. For strength, each place sums the best weighted impact of each word; a split word contributes
 * once through the best impact of its original or parts. These saturating place sums combine by best + t × others.
 *
 * ## Why it is never cached
 *
 * The formula implements {@link NonCacheableFormula}, which keeps it and every formula above it out of the result
 * cache. A cached sub-tree is flattened into a bitmap and the flattened form would keep the match set but drop the
 * terms and impacts the scores are computed from, so relevance would silently stop ordering anything on a cache
 * hit. Caching a fulltext result means a flattened form that carries the scores, as the price formulas' flattened
 * forms carry their price records.
 *
 * Composed reference places arrive as owner-space postings, with negative query-local field/place ids and lazy
 * maximum impacts across the referenced items. They participate in the same word intersection and scoring source.
 * Their additional bitmap dependency tokens retain the target input even when the lifted owner union stays unchanged.
 *
 * Stored terms are read, never copied or written: the posting lists and impact views are the dictionary's own read-only
 * views, so the index must not be written while the formula is in use - which the transactional snapshot a query
 * runs against already guarantees.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public class FulltextFormula extends AbstractFormula implements NonCacheableFormula, FulltextScoreAccessor {
	/**
	 * Unique identifier of this formula used in {@link AbstractFormula#getClassId()} for hash computation.
	 */
	private static final long CLASS_ID = 3355763462417010376L;
	/**
	 * The most entities matching the tokens so far that a further token cuts down term by term; past it the token
	 * always builds its union and intersects once (see {@link #narrowsCheaper(int, long, long)}). Hand-set from an
	 * end-to-end measurement of whole plain queries on two production corpora - a CMS catalog of 972,611 articles and
	 * an e-commerce catalog - with the limit swept from 5,000 to 20,000. A plateau ran from 7,000 to 10,000: two common
	 * words on the CMS corpus took 0.77-0.80 of the time they took without the limit, three common words 0.96, every
	 * other query shape stayed within a percent. At 5,000 two common words on the e-commerce corpus started to slow
	 * down (1.03, one query 1.4x); past 10,000 the CMS gain faded (0.82 at 15,000, 0.86 at 20,000, and three common
	 * words back to 1.00). A retune should stay inside the plateau; the fulltext ADR records the measurement.
	 */
	static final long NARROWING_MATCHING_LIMIT = 10_000;
	/** Maximum number of non-exact expansions shown for one token in the formula plan. */
	private static final int PLAN_CARD_INEXACT_TERMS = 10;
	/**
	 * The query tokens, each as the terms it expanded into.
	 */
	@Nonnull private final ExpandedTerm[][] tokens;
	/**
	 * Exclusive expansion ends of each split word's original and then each of its parts, one row per token: `null`
	 * when no word is split, and an empty row for an ordinary word beside a split one. Validated by
	 * {@link FulltextPhaseOneScorer#validatePartEnds}.
	 */
	@Nullable private final int[][] partEnds;
	/**
	 * Scorer expansions memoized by the complete immutable override map, so one prepared search can serve several
	 * relevance orderings. Like other formula memos, these belong to the one thread evaluating the query.
	 */
	@Nonnull private final Map<Map<Place, Float>, Expansion[][]> memoizedExpansions = CollectionUtils.createHashMap(2);
	/** Place identities of stored and synthetic field ids, independent of ordering weights. */
	@Nonnull private final Map<Integer, Place> places;
	/**
	 * Schema defaults and tie breaker; query overrides never enter this formula's structural identity.
	 */
	@Nonnull private final FulltextScoringPolicy scoringPolicy;

	/** Origin metadata for score-source grouping, separate from scope-sensitive preparation and membership hashes. */
	@Nullable private final SourceIdentity sourceIdentity;

	/**
	 * One term of the dictionary a query token expanded into, in one field.
	 *
	 * @param fieldId  id of the field the term was found in
	 * @param term     the analyzed term, without the field prefix
	 * @param postings primary keys of the entities whose field contains the term, ascending
	 * @param impacts  impact byte of each posting, the i-th belonging to the i-th posting
	 * @param distance edit distance at which the term matched the token, `0` for exact and prefix matches
	 * @param placeId query-local grouping identity, shared by all items of one place
	 * @param weight effective rank-time weight
	 * @param exactness best matching class across all expansion legs
	 * @param dependencyId input bitmap dependency of a synthetic posting list, zero for a stored posting view
	 */
	public record ExpandedTerm(
		int fieldId,
		@Nonnull String term,
		@Nonnull Bitmap postings,
		@Nonnull ImpactView impacts,
		int distance,
		@Nonnull FulltextTermExactness exactness,
		int placeId,
		float weight,
		long dependencyId
	) {

		/**
		 * Validates the term.
		 * @param fieldId id of the dictionary field
		 * @param term the bare analyzed term
		 * @param postings primary keys containing the term
		 * @param impacts impact bytes aligned with the postings
		 * @param distance edit distance, independent of prefix exactness
		 * @param exactness best matching class across expansion legs
		 * @param placeId grouping identity of the place
		 * @param weight finite nonnegative effective weight
		 * @param dependencyId input bitmap dependency, zero when the posting view carries its own identity
		 */
		public ExpandedTerm {
			Assert.isPremiseValid(Float.isFinite(weight) && weight >= 0, "Invalid fulltext place weight!");
			Assert.isPremiseValid(
				postings.size() == impacts.size(),
				() -> "Term `" + term + "` carries " + postings.size() + " postings but " + impacts.size() + " impacts!"
			);
			Assert.isPremiseValid(
				distance >= 0 && distance <= FulltextPhaseOneScorer.MAX_DISTANCE,
				() -> "Edit distance " + distance + " is outside 0.." + FulltextPhaseOneScorer.MAX_DISTANCE + "!"
			);
		}

		/**
		 * Creates an expansion backed by a stored posting view, without an additional synthetic dependency.
		 * @param fieldId dictionary field identity
		 * @param term bare analyzed term
		 * @param postings primary keys containing the term
		 * @param impacts impact bytes aligned with the postings
		 * @param distance edit distance
		 * @param exactness best expansion matching class
		 * @param placeId query-local place grouping identity
		 * @param weight finite nonnegative effective weight
		 */
		public ExpandedTerm(
			int fieldId, @Nonnull String term, @Nonnull Bitmap postings, @Nonnull ImpactView impacts,
			int distance, @Nonnull FulltextTermExactness exactness, int placeId, float weight
		) {
			this(fieldId, term, postings, impacts, distance, exactness, placeId, weight, 0L);
		}

		@Nonnull
		@Override
		public String toString() {
			return this.fieldId + ":" + this.term + (this.distance == 0 ? "" : "~" + this.distance) +
				" (" + this.postings.size() + ")";
		}

	}

	/**
	 * Creates a formula with schema default weights, grouping and stable place identities attached to its terms.
	 * Both token and part-end arrays, including their rows, are adopted without copying and must not be written
	 * after this call. A token may carry no terms; that mandatory word then matches nothing.
	 * Split coverage is checked by {@link FulltextPhaseOneScorer#validatePartEnds} before the arrays are adopted.
	 * Ranking tables are fetched lazily when scores are requested.
	 * @param tokens query words and expansions carrying schema default weights
	 * @param partEnds optional split-word boundaries
	 * @param scoringPolicy schema coefficient and default place table
	 * @param places field/place ids mapped to schema place identities for rank-time overrides
	 * @param sourceIdentity semantic text-search identity, NULL for a standalone formula without a query origin
	 * @throws io.evitadb.exception.GenericEvitaInternalError when there are no tokens, too many tokens, or malformed
	 *                                                        part ends
	 */
	public FulltextFormula(
		@Nonnull ExpandedTerm[][] tokens, @Nullable int[][] partEnds, @Nonnull FulltextScoringPolicy scoringPolicy,
		@Nonnull Map<Integer, Place> places, @Nullable SourceIdentity sourceIdentity
	) {
		Assert.isPremiseValid(tokens.length > 0, "A fulltext formula needs at least one query token!");
		Assert.isPremiseValid(
			tokens.length <= FulltextPhaseOneScorer.MAX_QUERY_TOKENS,
			() -> "A query may carry at most " + FulltextPhaseOneScorer.MAX_QUERY_TOKENS + " tokens, " +
				tokens.length + " were passed!"
		);
		FulltextPhaseOneScorer.validatePartEnds(tokens, partEnds);
		this.tokens = tokens;
		this.partEnds = partEnds;
		this.scoringPolicy = scoringPolicy;
		this.places = Map.copyOf(places);
		this.sourceIdentity = sourceIdentity;
		this.initFields();
	}

	/**
	 * Returns the query tokens, each as the terms it expanded into.
	 *
	 * @return the tokens, in query order; the arrays are this formula's own and must not be written
	 */
	@Nonnull
	public ExpandedTerm[][] getTokens() {
		return this.tokens;
	}

	/** Returns the query origin used to collapse independently prepared copies of the same scoring search. */
	@Nullable
	@Override
	public SourceIdentity getFulltextSourceIdentity() {
		return this.sourceIdentity;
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
		final Expansion[][] expansions = this.memoizedExpansions.computeIfAbsent(
			Map.copyOf(weights), it -> toExpansions(this.tokens, it)
		);
		return FulltextPhaseOneScorer.scoreAll(candidates, expansions, this.partEnds, this.scoringPolicy);
	}

	/**
	 * Explains the formula's production scores and replays the place and word fold over the same expansions.
	 *
	 * @param keys ascending, distinct keys to explain
	 * @param weights overrides of the requesting relevance ordering
	 * @return scores and breakdown aligned with the explained keys
	 * @throws GenericEvitaInternalError when a formula with a query origin lacks the logical place of an expansion
	 */
	@Nonnull
	@Override
	public FormulaScores explainFulltextScores(@Nonnull int[] keys, @Nonnull Map<Place, Float> weights) {
		final Map<Place, Float> overrides = Map.copyOf(weights);
		final Expansion[][] memoized = this.memoizedExpansions.get(overrides);
		final Expansion[][] expansions = memoized == null ? toExpansions(this.tokens, overrides) : memoized;
		final long[] composites = FulltextPhaseOneScorer.scoreAll(
			keys, expansions, this.partEnds, this.scoringPolicy
		).composites();
		final FulltextScoreBreakdown breakdown = FulltextScoreBreakdown.compute(
			keys, expansions, this.partEnds, this.scoringPolicy
		);
		final int[] placeIds = breakdown.placeIds();
		final Place[] alignedPlaces = new Place[placeIds.length];
		for (int i = 0; i < placeIds.length; i++) {
			alignedPlaces[i] = logicalPlace(placeIds[i], "explained");
		}
		return new FormulaScores(this, keys, composites, breakdown, alignedPlaces);
	}

	/**
	 * Describes the ordering's effective weights for all searched places. As in the scorer, the first expansion
	 * of each place in token order determines the weight for that place.
	 *
	 * @param weights overrides of the requesting relevance ordering
	 * @return place weights in ascending place id, including places without retained terms
	 * @throws GenericEvitaInternalError when a formula with a query origin lacks the logical place of a retained term
	 */
	@Nonnull
	public List<PlaceWeight> describePlaces(@Nonnull Map<Place, Float> weights) {
		final Map<Integer, Float> retainedWeights = new TreeMap<>();
		for (final ExpandedTerm[] token : this.tokens) {
			for (final ExpandedTerm term : token) {
				final Place place = logicalPlace(term.placeId(), "retained");
				final float weight = place == null ? term.weight() : weights.getOrDefault(place, term.weight());
				retainedWeights.putIfAbsent(term.placeId(), weight);
			}
		}
		for (final int placeId : this.places.keySet()) {
			retainedWeights.putIfAbsent(placeId, null);
		}
		final List<PlaceWeight> result = new ArrayList<>(retainedWeights.size());
		for (final Map.Entry<Integer, Float> entry : retainedWeights.entrySet()) {
			final Place place = this.places.get(entry.getKey());
			final boolean overridden = place != null && weights.containsKey(place);
			// a null value marks a place without retained expansions
			final Float retainedWeight = entry.getValue();
			final boolean retained = retainedWeight != null;
			final Float weight;
			if (retained) {
				weight = retainedWeight;
			} else if (overridden) {
				weight = weights.get(place);
			} else {
				weight = null;
			}
			result.add(new PlaceWeight(
				place, weight, overridden ? WeightOrigin.QUERY : WeightOrigin.SCHEMA, retained
			));
		}
		return List.copyOf(result);
	}

	@Nonnull
	@Override
	public Formula getCloneWithInnerFormulas(@Nonnull Formula... innerFormulas) {
		throw new UnsupportedOperationException("Fulltext formula cannot have inner formulas!");
	}

	@Override
	public int getEstimatedCardinality() {
		// a strict match cannot exceed its narrowest token, and a token cannot exceed the sum of its postings
		long narrowest = Integer.MAX_VALUE;
		for (final ExpandedTerm[] token : this.tokens) {
			narrowest = Math.min(narrowest, postingCount(token));
		}
		return (int) narrowest;
	}

	@Override
	public long getOperationCost() {
		return 1;
	}

	@Nonnull
	@Override
	public String toString() {
		return "FULLTEXT MATCH OF " + this.tokens.length + " TOKENS";
	}

	@Nonnull
	@Override
	public String toStringVerbose() {
		final StringBuilder sb = new StringBuilder(toString()).append(':');
		for (final ExpandedTerm[] token : this.tokens) {
			sb.append(' ').append(Arrays.toString(token));
		}
		return sb.toString();
	}

	/**
	 * Describes retained terms and their places for the formula plan without evaluating the formula or impacts.
	 * Token and word labels are one-based, matching the text-matching record's word labels. Every exact term of a
	 * token is listed, in formula order; at most `PLAN_CARD_INEXACT_TERMS` (ten) inexact terms follow, those with
	 * the most postings first and ties in term order, and any further ones are only counted as `+k more`.
	 *
	 * @param sources ids of the text searches bound to this formula in ascending order, empty when none is known
	 * @param wordId maps a zero-based formula token index to its zero-based word id in the shared query split, which
	 *               the card prints plus one; null when no preparation evidence is available, which omits word labels
	 * @return the single-line description stored in the plan node
	 */
	@Nonnull
	public String describeForPlan(@Nonnull List<Integer> sources, @Nullable IntUnaryOperator wordId) {
		final StringBuilder card = new StringBuilder(32 + this.tokens.length * 64);
		card.append("FULLTEXT MATCH OF ").append(this.tokens.length).append(" TOKENS");
		if (!sources.isEmpty()) {
			card.append(" · sources ").append(sources.getFirst());
			for (int i = 1; i < sources.size(); i++) {
				card.append(", ").append(sources.get(i));
			}
		}
		appendPlanTokens(token -> {
			card.append(" · token ").append(token + 1);
			if (wordId != null) {
				card.append(" = word ").append(wordId.applyAsInt(token) + 1);
			}
			return card.append(": ");
		});
		return card.toString();
	}

	/**
	 * Renders the plan payload of every retained token, in query order, into the builder the caller supplies for it.
	 * It is the only token renderer: {@link #describeForPlan} supplies its card builder after appending the token
	 * heading, so no payload needs a builder or a string of its own, while a caller comparing payloads can supply a
	 * separate builder per token and keep the token boundaries independent of headings and word links.
	 *
	 * @param tokenTarget called once per token with its zero-based index; returns the builder that receives the
	 *                    token's payload, after appending anything that must precede it
	 */
	public void appendPlanTokens(@Nonnull IntFunction<StringBuilder> tokenTarget) {
		for (int i = 0; i < this.tokens.length; i++) {
			appendPlanCardToken(tokenTarget.apply(i), this.tokens[i]);
		}
	}

	/**
	 * Appends all exact terms in formula order, then selects the most frequent inexact terms of the token.
	 *
	 * @param card builder receiving the token payload after its current end
	 * @param terms retained expansions of the original word and any split parts
	 */
	private void appendPlanCardToken(@Nonnull StringBuilder card, @Nonnull ExpandedTerm[] terms) {
		if (terms.length == 0) {
			card.append("no terms");
			return;
		}
		final int start = card.length();
		final List<ExpandedTerm> inexact = new ArrayList<>();
		for (final ExpandedTerm term : terms) {
			if (term.exactness() == FulltextTermExactness.EXACT) {
				appendPlanCardTerm(card, term, start);
			} else {
				inexact.add(term);
			}
		}
		if (!inexact.isEmpty()) {
			inexact.sort(
				Comparator.comparingInt((ExpandedTerm term) -> term.postings().size()).reversed()
					.thenComparing(ExpandedTerm::term)
			);
			final int shown = Math.min(PLAN_CARD_INEXACT_TERMS, inexact.size());
			for (int i = 0; i < shown; i++) {
				appendPlanCardTerm(card, inexact.get(i), start);
			}
			if (shown < inexact.size()) {
				card.append(", +").append(inexact.size() - shown).append(" more");
			}
		}
	}

	/**
	 * Appends one expansion with its matching kind, optional distance, field label and posting count.
	 *
	 * @param card description being built
	 * @param term retained expansion whose posting count is already available
	 * @param start character offset of the term list, used to delimit successive terms
	 */
	private void appendPlanCardTerm(@Nonnull StringBuilder card, @Nonnull ExpandedTerm term, int start) {
		if (card.length() > start) {
			card.append(", ");
		}
		card.append(term.term().replace("\r", "\\r").replace("\n", "\\n")).append(' ').append(term.exactness());
		if (term.distance() > 0) {
			card.append(" d").append(term.distance());
		}
		card.append(' ');
		final Place place = logicalPlace(term.placeId(), "retained");
		if (place == null) {
			card.append("place ").append(term.placeId());
		} else {
			final FulltextFieldKey key = place.key();
			card.append(switch (key.kind()) {
				case ATTRIBUTE -> key.name();
				case ASSOCIATED_DATA -> key.name() + " (associated data)";
				case REFERENCE_ATTRIBUTE -> key.referenceName() + "." + key.name();
			});
			if (place.composingReference() != null) {
				card.append(" through ").append(place.composingReference());
			}
		}
		card.append(' ').append(term.postings().size());
	}

	@Override
	protected long getEstimatedCostInternal() {
		// every posting of every term is read once - the union per token, then the intersection of the unions
		long postings = 0L;
		for (final ExpandedTerm[] token : this.tokens) {
			postings += postingCount(token);
		}
		return postings * getOperationCost();
	}

	@Override
	protected long getCostInternal() {
		return getEstimatedCostInternal();
	}

	@Nonnull
	@Override
	protected long[] gatherBitmapIdsInternal() {
		int termCount = 0;
		for (final ExpandedTerm[] token : this.tokens) {
			for (final ExpandedTerm term : token) {
				termCount += term.dependencyId() == 0L ? 1 : 2;
			}
		}
		final long[] result = new long[termCount];
		int index = 0;
		for (final ExpandedTerm[] token : this.tokens) {
			for (final ExpandedTerm term : token) {
				result[index++] = bitmapIdentityToken(term.postings(), HASH_FUNCTION);
				if (term.dependencyId() != 0L) {
					result[index++] = term.dependencyId();
				}
			}
		}
		return result;
	}

	@Override
	protected long includeAdditionalHash(@Nonnull LongHashFunction hashFunction) {
		// neither the order of the tokens nor the order of the terms within one range changes the match set or the
		// scores, so both are hashed order-independently; which range a term falls into does change the scores, so
		// the range structure is hashed too. Field and term distinguish buckets sharing posting contents. The
		// dependency id of a lifted term separates owner lists whose union is equal while the target input differs.
		// The immutable impact view is a conservative query-local version token: distinct views remain distinct
		// even when their bytes happen to agree. This avoids reading impacts or allocating an identity wrapper.
		final long[] tokenHashes = new long[this.tokens.length];
		for (int i = 0; i < this.tokens.length; i++) {
			final ExpandedTerm[] token = this.tokens[i];
			final long[] termHashes = new long[token.length];
			for (int j = 0; j < token.length; j++) {
				termHashes[j] = hashFunction.hashLongs(
					new long[]{bitmapIdentityToken(token[j].postings(), hashFunction), token[j].fieldId(),
						hashFunction.hashChars(token[j].term()), token[j].distance(), token[j].exactness().ordinal(),
						token[j].placeId(), Float.floatToIntBits(token[j].weight()), token[j].dependencyId(),
						Integer.toUnsignedLong(System.identityHashCode(token[j].impacts()))}
				);
			}
			final int[] ends = this.partEnds == null ? new int[0] : this.partEnds[i];
			final long[] groupingHashes = new long[ends.length + 1];
			int start = 0;
			for (int part = 0; part < ends.length; part++) {
				final long[] partHashes = Arrays.copyOfRange(termHashes, start, ends[part]);
				Arrays.sort(partHashes);
				groupingHashes[part + 1] = hashFunction.hashLongs(partHashes);
				start = ends[part];
			}
			Arrays.sort(termHashes);
			groupingHashes[0] = hashFunction.hashLongs(termHashes);
			// slot 0 is the whole word's membership, slot 1 the original's range and the slots from 2 the ranges of
			// the parts, sorted because coverage counts parts whatever their order; the original's range keeps its
			// slot, as its hit covers every part
			if (ends.length > 1) {
				Arrays.sort(groupingHashes, 2, groupingHashes.length);
			}
			tokenHashes[i] = hashFunction.hashLongs(groupingHashes);
		}
		Arrays.sort(tokenHashes);
		return hashFunction.hashLongs(new long[]{hashFunction.hashLongs(tokenHashes),
			this.scoringPolicy.computeHash(hashFunction)});
	}

	@Override
	protected long getClassId() {
		return CLASS_ID;
	}

	/**
	 * Reads the best matching class for each retained token, over the original word and all its split parts, where
	 * best is earliest in the {@link FulltextTermExactness} preference order.
	 * The tokens already reflect the exact-part drop and the postings budget. The key belongs to {@link #compute()}
	 * exactly when no entry is null. A call walks the retained terms, with at most one postings check per term,
	 * without computing or initializing the formula.
	 *
	 * @param primaryKey key to look up in the retained postings
	 * @return a fresh array in token order, with null for each token that misses the key
	 */
	@Nonnull
	public FulltextTermExactness[] getWordClasses(int primaryKey) {
		final FulltextTermExactness[] classes = new FulltextTermExactness[this.tokens.length];
		for (int i = 0; i < this.tokens.length; i++) {
			FulltextTermExactness best = null;
			for (final ExpandedTerm term : this.tokens[i]) {
				final FulltextTermExactness kind = term.exactness();
				if ((best == null || kind.ordinal() < best.ordinal()) && term.postings().contains(primaryKey)) {
					best = kind;
					if (best == FulltextTermExactness.EXACT) {
						break;
					}
				}
			}
			classes[i] = best;
		}
		return classes;
	}

	@Nonnull
	@Override
	protected Bitmap computeInternal() {
		// the tokens ordered narrowest first by their summed postings - an upper bound of each token's union, known
		// before any union is built
		final int tokenCount = this.tokens.length;
		final int[] order = new int[tokenCount];
		final long[] widths = new long[tokenCount];
		for (int i = 0; i < tokenCount; i++) {
			if (this.tokens[i].length == 0) {
				// a token that matched no term cannot be satisfied, so neither can the query
				return EmptyBitmap.INSTANCE;
			}
			final long width = postingCount(this.tokens[i]);
			// insertion sort: a query carries a handful of tokens
			int position = i;
			while (position > 0 && widths[position - 1] > width) {
				widths[position] = widths[position - 1];
				order[position] = order[position - 1];
				position--;
			}
			widths[position] = width;
			order[position] = i;
		}
		// only the narrowest token's union is built up front; every further token cuts it down either term by term -
		// A AND (B OR C) = (A AND B) OR (A AND C) - or through its own union, whichever is estimated to walk fewer
		// values, and term by term only while the matching entities are few; a token of a single term is its own
		// union, so both routes are the same one intersection
		PersistentRoaringBitmap matching = union(this.tokens[order[0]]);
		for (int i = 1; i < tokenCount && !matching.isEmpty(); i++) {
			final ExpandedTerm[] token = this.tokens[order[i]];
			matching = token.length > 1 && narrowsCheaper(token.length, matching.getLongCardinality(), widths[i])
				? narrow(matching, token)
				: PersistentRoaringBitmap.and(matching, union(token));
		}
		return matching.isEmpty() ? EmptyBitmap.INSTANCE : new BaseBitmap(matching);
	}

	/**
	 * Decides how the next token of several terms cuts down the entities matching the tokens so far. Both routes give
	 * the same entities, at different costs: narrowing intersects every term's posting list with the matching
	 * entities on its own, so it walks the matching entities up to once per term, while building the token's union
	 * folds the terms' posting lists into one, one list at a time, and leaves a single intersection to compute.
	 * Narrowing is priced at that worst case, although it skips the remaining terms once every matching entity is
	 * covered; the summed posting count stands in for the union's cost - an estimate, as the fold works chunk by chunk
	 * rather than value by value. Narrowing therefore pays when the matching entities are few and the token's posting
	 * lists long - the common word after a rare one - and loses when the matching entities are already many and the
	 * token expanded into many terms, as two common words do: it then walks the wide matching set over and over for
	 * terms whose postings the union would read once. Both sides of the comparison are known before any intersection
	 * is computed.
	 *
	 * The comparison alone underprices narrowing a wide matching set: every term's intersection with it is a pass of
	 * its own over many containers, which counting walked values does not weigh, and measured on whole queries the
	 * union was faster there even where the count favoured narrowing. So a token narrows only while the matching
	 * entities are at most {@link #NARROWING_MATCHING_LIMIT}.
	 *
	 * @param termCount     the number of terms the next token expanded into
	 * @param matchingCount the number of entities matching the tokens so far
	 * @param postingCount  the summed posting count of the next token's terms
	 * @return `true` when the matching entities are within {@link #NARROWING_MATCHING_LIMIT} and narrowing term by
	 *         term is estimated to walk fewer values than building the token's union
	 */
	static boolean narrowsCheaper(int termCount, long matchingCount, long postingCount) {
		return matchingCount <= NARROWING_MATCHING_LIMIT && termCount * matchingCount < postingCount;
	}

	/**
	 * Returns the union of a token's posting lists. A token of a single term returns the dictionary's own posting list,
	 * which the callers only read.
	 *
	 * @param token the terms of one token, at least one
	 * @return the entities containing at least one of the terms
	 */
	@Nonnull
	private static PersistentRoaringBitmap union(@Nonnull ExpandedTerm[] token) {
		if (token.length == 1) {
			return RoaringBitmapBackedBitmap.getRoaringBitmap(token[0].postings());
		}
		final PersistentRoaringBitmap[] postings = new PersistentRoaringBitmap[token.length];
		for (int i = 0; i < token.length; i++) {
			postings[i] = RoaringBitmapBackedBitmap.getRoaringBitmap(token[i].postings());
		}
		return PersistentRoaringBitmap.or(postings);
	}

	/**
	 * Narrows the entities matching the tokens so far to those containing at least one term of the next token, the
	 * route {@link #narrowsCheaper(int, long, long)} picks when the matching entities are few. Each term's posting list
	 * is intersected with the matching entities on its own, so a common word's wide posting lists are never merged
	 * into one union just to be cut down to the few entities the narrower tokens left. The intersections are folded,
	 * one at a time, into an accumulator, so at most one of them is alive beside it however many terms the token
	 * expanded into; once the accumulator covers every matching entity, the remaining terms cannot add anything and
	 * are skipped.
	 *
	 * @param matching the entities matching the tokens so far, not empty
	 * @param token    the terms of the next token, at least two - a single term is intersected directly
	 * @return the entities matching the tokens so far and the next one
	 */
	@Nonnull
	private static PersistentRoaringBitmap narrow(
		@Nonnull PersistentRoaringBitmap matching,
		@Nonnull ExpandedTerm[] token
	) {
		final long matchingCount = matching.getLongCardinality();
		PersistentRoaringBitmap narrowed = null;
		for (final ExpandedTerm term : token) {
			final PersistentRoaringBitmap part = PersistentRoaringBitmap.and(
				matching, RoaringBitmapBackedBitmap.getRoaringBitmap(term.postings())
			);
			if (part.isEmpty()) {
				continue;
			}
			if (narrowed == null) {
				// an intersection owns all of its containers, so the first one can serve as the accumulator
				narrowed = part;
			} else {
				narrowed.or(part);
			}
			// every intersection is a subset of the matching entities - once all of them are covered, nothing can add
			if (narrowed.getLongCardinality() == matchingCount) {
				break;
			}
		}
		return narrowed == null ? new PersistentRoaringBitmap() : narrowed;
	}

	/**
	 * Returns the summed posting count of a token's terms.
	 *
	 * @param token the terms of one token
	 * @return the number of postings, which bounds the size of the token's union from above
	 */
	private static long postingCount(@Nonnull ExpandedTerm[] token) {
		long count = 0L;
		for (final ExpandedTerm term : token) {
			count += term.postings().size();
		}
		return count;
	}

	/**
	 * Wraps the tokens' terms as the scorer's expansions. The posting lists and impact views are handed over as they
	 * are, never copied - the scorer reads them where the dictionary stores them.
	 *
	 * @param tokens the tokens
	 * @param weights overrides supplied by this scoring request
	 * @return the scorer's expansions, token by token
	 */
	@Nonnull
	private Expansion[][] toExpansions(
		@Nonnull ExpandedTerm[][] tokens, @Nonnull Map<Place, Float> weights
	) {
		final Expansion[][] expansions = new Expansion[tokens.length][];
		for (int i = 0; i < tokens.length; i++) {
			final ExpandedTerm[] token = tokens[i];
			final Expansion[] tokenExpansions = new Expansion[token.length];
			for (int j = 0; j < token.length; j++) {
				final ExpandedTerm term = token[j];
				final Place place = logicalPlace(term.placeId(), "scoring");
				final float weight = place == null ? term.weight() : weights.getOrDefault(place, term.weight());
				tokenExpansions[j] = new Expansion(term.postings(), term.impacts(), term.distance(), term.exactness(),
					term.placeId(), weight);
			}
			expansions[i] = tokenExpansions;
		}
		return expansions;
	}

	/**
	 * Resolves the logical place of an expansion. Every place id of a formula built for a query occurrence must have
	 * one; a standalone formula without a source identity may lack it.
	 *
	 * @param id place id carried by the expansion
	 * @param usage what the place is resolved for, named in the failure message
	 * @return the logical place, null only for a formula without a source identity
	 * @throws GenericEvitaInternalError when a formula with a source identity lacks the place
	 */
	@Nullable
	private Place logicalPlace(int id, @Nonnull String usage) {
		final Place place = this.places.get(id);
		if (place == null && this.sourceIdentity != null) {
			throw new GenericEvitaInternalError("Fulltext formula for " + this.sourceIdentity.collection() +
				", locale " + this.sourceIdentity.locale() + ", search " + this.sourceIdentity.origin().getText() +
				" has no logical place for " + usage + " place id " + id + ".");
		}
		return place;
	}
}
