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

package io.evitadb.api.requestResponse.extraResult;

import io.evitadb.api.requestResponse.schema.FulltextFieldKind;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * Execution evidence for the relevance orderings and the entities they placed on the returned page.
 * Ids are zero-based. Global positions and positions within a sorter are one-based.
 * Place and word ids, including those on term hits, resolve in the text-matching record of the
 * first source in the enclosing source list. The scoring copy that supplied quality can have a different source
 * from the copy that supplied strength. A policy place names the source of its contributing formula directly.
 * Strengths are exact decimals in eighths of a point. The total is the strength the sorter compares
 * after quality and before its primary-key tie-break. Raw posting impacts are integer codes.
 * Weights preserve the decimal form of the float used by scoring.
 *
 * @param segments segments in their query order
 * @param orderings relevance orderings in query order, including those that did not rank
 * @param entities entities in page order
 */
public record RankingExplanation(
	@Nonnull List<RankingSegment> segments,
	@Nonnull List<RankingOrdering> orderings,
	@Nonnull List<RankingEntity> entities
) implements Serializable {
	/**
	 * Freezes the ordered evidence for publication.
	 *
	 * @param segments segments in their query order
	 * @param orderings relevance orderings in query order, including those that did not rank
	 * @param entities entities in page order
	 */
	public RankingExplanation {
		segments = List.copyOf(segments);
		orderings = List.copyOf(orderings);
		entities = List.copyOf(entities);
	}

	/**
	 * Execution of one segment in the ordering.
	 *
	 * @param segment segment id
	 * @param filter rendered entity predicate, or null when the segment has none
	 * @param orderBy rendered segment ordering
	 * @param limit segment limit, or null when unlimited
	 * @param reached whether execution entered this segment
	 * @param firstPosition first global position taken, or null when the segment took nothing or was not reached
	 * @param entitiesTaken number of entities taken, including those skipped before the page, or null when not reached
	 * @param complete true when exhaustion or the limit was established, false when the page filled before that
	 *                 could be established, or null when the segment was not reached
	 * @param orderings ids of the relevance orderings in this segment
	 */
	public record RankingSegment(
		int segment,
		@Nullable String filter,
		@Nonnull String orderBy,
		@Nullable Integer limit,
		boolean reached,
		@Nullable Integer firstPosition,
		@Nullable Integer entitiesTaken,
		@Nullable Boolean complete,
		@Nonnull List<Integer> orderings
	) implements Serializable {
		/**
		 * Freezes the ordered evidence for publication.
		 *
		 * @param segment segment id
		 * @param filter rendered entity predicate, or null when the segment has none
		 * @param orderBy rendered segment ordering
		 * @param limit segment limit, or null when unlimited
		 * @param reached whether execution entered this segment
		 * @param firstPosition first global position taken, or null when the segment took nothing or was not reached
		 * @param entitiesTaken number of entities taken, including those skipped before the page, or null when not
		 *                      reached
		 * @param complete true when exhaustion or the limit was established, false when the page filled before that
		 *                 could be established, or null when the segment was not reached
		 * @param orderings ids of the relevance orderings in this segment
		 */
		public RankingSegment {
			orderings = List.copyOf(orderings);
		}
	}

	/**
	 * A relevance ordering and its outcome.
	 *
	 * @param ordering ordering id
	 * @param path path from the query ordering root
	 * @param status outcome of this ordering
	 * @param segment enclosing segment id, or null at the top level
	 * @param sources ascending ids of all text sources feeding this ordering
	 * @param steps the single text step of this ordering
	 */
	public record RankingOrdering(
		int ordering,
		@Nonnull String path,
		@Nonnull OrderingStatus status,
		@Nullable Integer segment,
		@Nonnull List<Integer> sources,
		@Nonnull List<RankingStep> steps
	) implements Serializable {
		/**
		 * Freezes the ordered evidence for publication.
		 *
		 * @param ordering ordering id
		 * @param path path from the query ordering root
		 * @param status outcome of this ordering
		 * @param segment enclosing segment id, or null at the top level
		 * @param sources ascending ids of all text sources feeding this ordering
		 * @param steps the single text step of this ordering
		 */
		public RankingOrdering {
			sources = List.copyOf(sources);
			steps = List.copyOf(steps);
		}
	}

	/**
	 * One scoring step of an ordering.
	 *
	 * @param kind kind of scoring performed
	 * @param entitiesIn number of rankable entities, or null unless the ordering ranked
	 * @param entitiesOut number of scoring entities, or null unless candidates were scored
	 * @param policy text scoring policy, or null when there were no text sources
	 */
	public record RankingStep(
		@Nonnull StepKind kind,
		@Nullable Integer entitiesIn,
		@Nullable Integer entitiesOut,
		@Nullable TextPolicy policy
	) implements Serializable { }

	/**
	 * Weights and strength composition used by a text step.
	 *
	 * @param otherPlacesShare fraction of other strengths added to the best strength
	 * @param referenceTargetFactor fraction of the target strength credited to its owner
	 * @param places identified places in slot, copy and place order
	 */
	public record TextPolicy(
		@Nonnull BigDecimal otherPlacesShare,
		@Nonnull BigDecimal referenceTargetFactor,
		@Nonnull List<PolicyPlace> places
	) implements Serializable {
		/**
		 * Freezes the ordered evidence for publication.
		 *
		 * @param otherPlacesShare fraction of other strengths added to the best strength
		 * @param referenceTargetFactor fraction of the target strength credited to its owner
		 * @param places identified places in slot, copy and place order
		 */
		public TextPolicy {
			places = List.copyOf(places);
		}
	}

	/**
	 * Effective weighting of a field searched by an ordering.
	 *
	 * @param source text source id that qualifies this place
	 * @param place matching record place id, or null when the matching record lists no such place
	 * @param through composing reference, or null for a directly searched field
	 * @param kind kind of field searched
	 * @param reference reference of a reference attribute, or null for other kinds
	 * @param name field name
	 * @param weight effective weight, or null without a retained expansion or query override
	 * @param weightFrom origin of the effective weight
	 */
	public record PolicyPlace(
		int source,
		@Nullable Integer place,
		@Nullable String through,
		@Nonnull FulltextFieldKind kind,
		@Nullable String reference,
		@Nonnull String name,
		@Nullable BigDecimal weight,
		@Nonnull WeightOrigin weightFrom
	) implements Serializable { }

	/**
	 * Position and available ordering evidence for one returned entity.
	 *
	 * @param primaryKey primary key of the entity as returned in the query response
	 * @param position global position before slicing the page
	 * @param segment placing segment id, or null for a top-level placement
	 * @param ordering placing relevance ordering id, or null for other orders
	 * @param attribute natural entity attribute position, or null for other orders
	 * @param text relevance rank, or null for other orders
	 */
	public record RankingEntity(
		int primaryKey,
		int position,
		@Nullable Integer segment,
		@Nullable Integer ordering,
		@Nullable AttributePosition attribute,
		@Nullable TextRank text
	) implements Serializable { }

	/**
	 * Position by natural order of an entity attribute.
	 *
	 * @param name ordered attribute name
	 * @param position position within the placing sorter
	 * @param value stored comparison value, or null when the value cannot be reported
	 */
	public record AttributePosition(
		@Nonnull String name,
		int position,
		@Nullable Serializable value
	) implements Serializable { }

	/**
	 * Rank and score of an entity in the relevance ordering that placed it.
	 *
	 * @param rank rank within the relevance sorter
	 * @param quality quality lanes compared before strength
	 * @param strength strength lane and its source contributions
	 */
	public record TextRank(
		int rank,
		@Nonnull TextQuality quality,
		@Nonnull TextStrength strength
	) implements Serializable { }

	/**
	 * The winning quality lanes, in comparison order.
	 *
	 * @param wordsMatched saturated count of matchable units that matched
	 * @param wordsAsked count of matchable units requested, or null for source-level evidence
	 * @param typoDistance saturated sum of typo distances
	 * @param inexactWords count of words matched inexactly
	 * @param sources source ids of the slot that supplied quality, with the qualifier of any word ids first
	 * @param words matches of retained query words, empty for source-level evidence
	 */
	public record TextQuality(
		int wordsMatched,
		@Nullable Integer wordsAsked,
		int typoDistance,
		int inexactWords,
		@Nonnull List<Integer> sources,
		@Nonnull List<WordMatch> words
	) implements Serializable {
		/**
		 * Freezes the ordered evidence for publication.
		 *
		 * @param wordsMatched saturated count of matchable units that matched
		 * @param wordsAsked count of matchable units requested, or null for source-level evidence
		 * @param typoDistance saturated sum of typo distances
		 * @param inexactWords count of words matched inexactly
		 * @param sources source ids of the slot that supplied quality, with the qualifier of any word ids first
		 * @param words matches of retained query words, empty for source-level evidence
		 */
		public TextQuality {
			sources = List.copyOf(sources);
			words = List.copyOf(words);
		}
	}

	/**
	 * How a retained query word matched the entity.
	 *
	 * @param word matching record word id
	 * @param text original query word
	 * @param kind best match class, or null without a hit
	 * @param distance distance for the best match class, or null without a hit
	 */
	public record WordMatch(
		int word,
		@Nonnull String text,
		@Nullable FulltextTermExactness kind,
		@Nullable Integer distance
	) implements Serializable { }

	/**
	 * Strength used to break quality ties, with the inputs to the strength fold.
	 *
	 * @param total credited strength after applying the policy and saturation
	 * @param best greatest strength of any scoring slot
	 * @param others sum of the strengths of the other slots, before applying their share
	 * @param sources contributions in ordering slot order
	 */
	public record TextStrength(
		@Nonnull BigDecimal total,
		@Nonnull BigDecimal best,
		@Nonnull BigDecimal others,
		@Nonnull List<SourceStrength> sources
	) implements Serializable {
		/**
		 * Freezes the ordered evidence for publication.
		 *
		 * @param total credited strength after applying the policy and saturation
		 * @param best greatest strength of any scoring slot
		 * @param others sum of the strengths of the other slots, before applying their share
		 * @param sources contributions in ordering slot order
		 */
		public TextStrength {
			sources = List.copyOf(sources);
		}
	}

	/**
	 * Strength reported for one independent scoring slot.
	 *
	 * @param sources text source ids feeding this slot, with the qualifier of any place and word ids first
	 * @param strength credited strength of this slot
	 * @param best whether this slot supplied the best strength
	 * @param beforeReferenceFactor target strength before weighting, or null for an unmapped source
	 * @param maskedOut whether the union scored but no matching reference row admitted the score
	 * @param places contributing places, empty for source-level evidence
	 */
	public record SourceStrength(
		@Nonnull List<Integer> sources,
		@Nonnull BigDecimal strength,
		boolean best,
		@Nullable BigDecimal beforeReferenceFactor,
		boolean maskedOut,
		@Nonnull List<PlaceStrength> places
	) implements Serializable {
		/**
		 * Freezes the ordered evidence for publication.
		 *
		 * @param sources text source ids feeding this slot, with the qualifier of any place and word ids first
		 * @param strength credited strength of this slot
		 * @param best whether this slot supplied the best strength
		 * @param beforeReferenceFactor target strength before weighting, or null for an unmapped source
		 * @param maskedOut whether the union scored but no matching reference row admitted the score
		 * @param places contributing places, empty for source-level evidence
		 */
		public SourceStrength {
			sources = List.copyOf(sources);
			places = List.copyOf(places);
		}
	}

	/**
	 * Strength and term hits at one searched place.
	 *
	 * @param place matching record place id, or null when the matching record lists no such place
	 * @param raw sum of the winning unweighted posting impacts at this place
	 * @param weight effective place weight, or null when unavailable
	 * @param units weighted strength after the place cap
	 * @param saturated whether the weighted strength exceeded the place cap
	 * @param terms hit terms by query word and expansion order
	 */
	public record PlaceStrength(
		@Nullable Integer place,
		int raw,
		@Nullable BigDecimal weight,
		@Nonnull BigDecimal units,
		boolean saturated,
		@Nonnull List<PlaceTerm> terms
	) implements Serializable {
		/**
		 * Freezes the ordered evidence for publication.
		 *
		 * @param place matching record place id, or null when the matching record lists no such place
		 * @param raw sum of the winning unweighted posting impacts at this place
		 * @param weight effective place weight, or null when unavailable
		 * @param units weighted strength after the place cap
		 * @param saturated whether the weighted strength exceeded the place cap
		 * @param terms hit terms by query word and expansion order
		 */
		public PlaceStrength {
			terms = List.copyOf(terms);
		}
	}

	/**
	 * A term that hit this place for a retained query word.
	 *
	 * @param word matching record word id
	 * @param term matched indexed term
	 * @param impact raw posting impact used to select the winning term
	 * @param winner whether this expansion supplied the word impact at this place
	 */
	public record PlaceTerm(
		int word,
		@Nonnull String term,
		int impact,
		boolean winner
	) implements Serializable { }

	/** Kind of scoring performed by a ranking step. */
	public enum StepKind {
		/** Relevance based on a text search. */
		TEXT
	}

	/** The outcome of one planned relevance ordering during an execution. */
	public enum OrderingStatus {
		/** The ordering had no text source to score. */
		NO_TEXT_SOURCE,
		/**
		 * The chain never reached the ordering: an earlier sort of any kind - attribute, price, another relevance
		 * ordering or an earlier segment - filled the page, or the offset lay past the last record.
		 */
		NOT_REACHED,
		/** The sorter ran after the ordering window was exhausted. */
		NO_WINDOW,
		/**
		 * The window was open but the sorter received no candidate keys - also when the predicate of its segment
		 * selected none of the keys the chain handed to the segment.
		 */
		NO_CANDIDATES,
		/** The sorter received keys but none was in its ranked scopes. */
		NOTHING_IN_SCOPE,
		/** The sorter evaluated candidates but none scored. */
		NONE_MATCHED,
		/** At least one candidate scored. */
		RANKED
	}

	/** Origin of a searched place's effective weight. */
	public enum WeightOrigin {
		/** The ordering supplied an override. */
		QUERY,
		/** The place uses its schema defaults. */
		SCHEMA
	}
}
