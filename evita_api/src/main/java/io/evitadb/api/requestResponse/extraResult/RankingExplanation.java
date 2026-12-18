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
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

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
	 * Renders the ranking block with segments, ordering policies and evidence for the returned page, or
	 * `nothing ranked` when the record holds no segment, ordering or entity.
	 *
	 * @return the ranking block without a trailing newline
	 * @throws GenericEvitaInternalError when the record contradicts itself, for example a segment outcome that
	 *                                   disagrees with its reach state or a row whose evidence does not fit its
	 *                                   ordering
	 */
	@Nonnull
	@Override
	public String toString() {
		if (this.segments.isEmpty() && this.orderings.isEmpty() && this.entities.isEmpty()) {
			return "nothing ranked";
		}
		final StringBuilder result = new StringBuilder(128 + this.entities.size() * 128);
		result.append("ranking · ");
		if (this.entities.isEmpty()) {
			result.append("no entity on the page");
		} else {
			result.append(this.entities.size())
				.append(this.entities.size() == 1 ? " entity on the page" : " entities on the page");
		}
		appendRankingCount(result, this.segments.size(), "segment");
		appendRankingCount(result, this.orderings.size(), "ordering");
		for (final RankingSegment segment : this.segments) {
			appendRankingSegment(result, segment);
		}
		for (final RankingOrdering ordering : this.orderings) {
			appendRankingOrdering(result, ordering);
		}
		if (!this.entities.isEmpty()) {
			result.append("\nentities");
			for (int i = 0; i < this.entities.size(); i++) {
				final RankingEntity entity = this.entities.get(i);
				final TextPolicy policy = findPlacingTextPolicy(entity);
				if (i > 0) {
					appendRankingDecision(result, this.entities.get(i - 1), entity);
				}
				appendRankingEntity(result, entity, policy);
			}
		}
		return result.toString();
	}

	/**
	 * Appends a header count when the record has items of that kind.
	 *
	 * @param result destination for the header
	 * @param count number of items
	 * @param label singular item label
	 */
	private static void appendRankingCount(@Nonnull StringBuilder result, int count, @Nonnull String label) {
		if (count > 0) {
			result.append(" · ").append(count).append(' ').append(label);
			if (count > 1) {
				result.append('s');
			}
		}
	}

	/**
	 * Renders the segment's query and execution window.
	 *
	 * @param result destination for the segment line
	 * @param segment segment in query order
	 * @throws GenericEvitaInternalError when the segment's outcome contradicts its reach state or limit
	 */
	private static void appendRankingSegment(@Nonnull StringBuilder result, @Nonnull RankingSegment segment) {
		final Integer taken = segment.entitiesTaken();
		final Boolean complete = segment.complete();
		final Integer first = segment.firstPosition();
		final Integer limit = segment.limit();
		Assert.isPremiseValid(isSegmentOutcomeConsistent(segment),
			() -> "Ranking segment " + segment.segment() + " has an inconsistent outcome.");
		result.append("\nsegment ").append(segment.segment()).append(" · ").append(segment.orderBy());
		if (segment.filter() != null) {
			result.append(" · filter ").append(segment.filter());
		}
		if (limit != null) {
			result.append(" · limit ").append(limit);
		}
		if (segment.reached()) {
			if (taken == 0) {
				result.append(" · took nothing");
			} else if (complete) {
				result.append(" · positions ").append(first).append('-').append(first + taken - 1)
					.append(" · took ").append(taken);
			} else {
				result.append(" · from position ").append(first).append(" · took ").append(taken);
			}
			result.append(complete ? ", complete" : ", partial");
		} else {
			result.append(" · NOT_REACHED");
		}
		result.append(" · orderings ").append(segment.orderings());
	}

	/**
	 * Checks a segment's recorded outcome against its reach state and limit. A reached segment knows how many
	 * entities it took and whether that take is final, has a first position exactly when it took something, ends
	 * within the int position range, and fills its limit only when complete. A segment that was not reached took
	 * nothing and has neither a first position nor a completion.
	 *
	 * @param segment segment in query order
	 * @return true when the outcome is consistent
	 */
	private static boolean isSegmentOutcomeConsistent(@Nonnull RankingSegment segment) {
		final Integer taken = segment.entitiesTaken();
		final Boolean complete = segment.complete();
		final Integer first = segment.firstPosition();
		final Integer limit = segment.limit();
		return segment.reached() ?
			taken != null && taken >= 0 && complete != null && (taken == 0 ? first == null : first != null && first > 0
				&& (long) first + taken - 1 <= Integer.MAX_VALUE)
				&& (limit == null || taken < limit || taken.equals(limit) && complete) :
			(taken == null || taken == 0) && first == null && complete == null;
	}

	/**
	 * Renders an ordering and its policy, using the page to identify contributing places.
	 *
	 * @param result destination for the ordering block
	 * @param ordering relevance ordering to describe
	 */
	private void appendRankingOrdering(@Nonnull StringBuilder result, @Nonnull RankingOrdering ordering) {
		result.append("\nrelevanceText · ordering ").append(ordering.ordering()).append(" · ")
			.append(ordering.status());
		if (ordering.segment() != null) {
			result.append(" · segment ").append(ordering.segment());
		}
		result.append(" · sources ").append(ordering.sources()).append("\n  path: ").append(ordering.path());
		for (final RankingStep step : ordering.steps()) {
			final TextPolicy policy = step.policy();
			if (policy != null) {
				result.append("\n  ").append(step.kind());
				if (step.entitiesIn() != null) {
					result.append(" · ").append(step.entitiesIn()).append(" in");
				}
				if (step.entitiesOut() != null) {
					result.append(" · ").append(step.entitiesOut()).append(" out");
				}
				appendRankingWeights(result, policy, findPageRankingPlaces(ordering.ordering()));
				result.append("\n  strength rule: best + ").append(policy.otherPlacesShare().toPlainString())
					.append(" × the rest · reference target × ").append(policy.referenceTargetFactor().toPlainString())
					.append(" · engine rounds to 1/8 point and caps");
			}
		}
	}

	/**
	 * Prints effective weights by page match status, preserving policy order within each status. A page hit carries
	 * the exact address of its place, so a place with an id is matched only by a hit at that id. A place the matching
	 * record lists without an id has an unknown match when its source was hit without an id, because the text does
	 * not attribute such a hit to a particular place. Every other place has no match on this page.
	 *
	 * @param result destination for the weight lines
	 * @param policy weights of this ordering
	 * @param used source-qualified place addresses hit on this page, with a null place id for a hit at a place the
	 *             matching record lists without an id
	 */
	private static void appendRankingWeights(
		@Nonnull StringBuilder result, @Nonnull TextPolicy policy, @Nonnull Set<RankingPlaceAddress> used
	) {
		final List<String> matched = new ArrayList<>();
		final List<String> unmatched = new ArrayList<>();
		final List<String> unknown = new ArrayList<>();
		for (final PolicyPlace place : policy.places()) {
			if (!used.contains(new RankingPlaceAddress(place.source(), place.place()))) {
				unmatched.add(describeRankingPlace(place));
			} else if (place.place() == null) {
				// a hit without a place id may belong to any of the source's places listed without one
				unknown.add(describeRankingPlace(place));
			} else {
				matched.add(describeRankingPlace(place));
			}
		}
		final String weights;
		if (!matched.isEmpty()) {
			weights = String.join(", ", matched);
		} else if (unknown.isEmpty()) {
			weights = "none on this page";
		} else {
			weights = "no confirmed match on this page";
		}
		result.append("\n  weights: ").append(weights);
		appendRankingPlaceStatus(result, unmatched, "without a match");
		appendRankingPlaceStatus(result, unknown, "with unknown match");
	}

	/**
	 * Appends the weights for one group without a confirmed match.
	 *
	 * @param result destination for the weight lines
	 * @param places rendered policy places in the group
	 * @param status why the group's places have no confirmed match
	 */
	private static void appendRankingPlaceStatus(
		@Nonnull StringBuilder result, @Nonnull List<String> places, @Nonnull String status
	) {
		if (!places.isEmpty()) {
			result.append("\n    + ").append(places.size()).append(places.size() == 1 ? " place " : " places ")
				.append(status).append(" on this page: ").append(String.join(", ", places));
		}
	}

	/**
	 * Collects places from the strength slots of entities placed by this ordering.
	 *
	 * @param ordering id of the ordering whose weights are being displayed
	 * @return source-qualified places in its returned entities, with null place IDs for unresolved hits
	 */
	@Nonnull
	private Set<RankingPlaceAddress> findPageRankingPlaces(int ordering) {
		final Set<RankingPlaceAddress> places = CollectionUtils.createHashSet(this.entities.size());
		for (final RankingEntity entity : this.entities) {
			if (Objects.equals(entity.ordering(), ordering) && entity.text() != null) {
				for (final SourceStrength source : entity.text().strength().sources()) {
					Assert.isPremiseValid(!source.sources().isEmpty() || source.places().isEmpty(),
						() -> "Ranking ordering " + ordering + " has place evidence without a source qualifier.");
					for (final PlaceStrength place : source.places()) {
						places.add(new RankingPlaceAddress(source.sources().get(0), place.place()));
					}
				}
			}
		}
		return places;
	}

	/**
	 * Formats a policy place with the identity its label and weight describe.
	 *
	 * @param place place and weight from the ordering policy
	 * @return display label, effective weight, origin and ids
	 */
	@Nonnull
	private static String describeRankingPlace(@Nonnull PolicyPlace place) {
		return rankingFieldLabel(place) + " ×" + formatRankingWeight(place.weight()) + " (" +
			place.weightFrom().name().toLowerCase(Locale.ROOT) + ") [source " + place.source() +
			", place " + (place.place() == null ? "?" : place.place()) + "]";
	}

	/**
	 * Formats a field label using the same qualifiers as the text matching block.
	 *
	 * @param place field description from the placing ordering's policy
	 * @return the direct or composed field label
	 * @throws GenericEvitaInternalError when a reference attribute has no reference name
	 */
	@Nonnull
	private static String rankingFieldLabel(@Nonnull PolicyPlace place) {
		final String label = switch (place.kind()) {
			case ATTRIBUTE -> place.name();
			case ASSOCIATED_DATA -> place.name() + " (associated data)";
			case REFERENCE_ATTRIBUTE -> {
				Assert.isPremiseValid(place.reference() != null, "A ranking reference attribute needs its reference.");
				yield place.reference() + "." + place.name();
			}
		};
		return place.through() == null ? label : place.through() + " › " + label;
	}

	/**
	 * Renders one entity's global position and the placing sorter's evidence.
	 *
	 * @param result destination for the entity row
	 * @param entity validated entity in page order
	 * @param policy placing ordering's policy for a text row, null otherwise
	 */
	private static void appendRankingEntity(
		@Nonnull StringBuilder result, @Nonnull RankingEntity entity, @Nullable TextPolicy policy
	) {
		result.append("\n  ").append(entity.position()).append(". #").append(entity.primaryKey());
		if (entity.segment() != null) {
			result.append(" · segment ").append(entity.segment());
		}
		final TextRank text = entity.text();
		final AttributePosition attribute = entity.attribute();
		if (text != null) {
			final TextQuality quality = text.quality();
			result.append(" · ordering ").append(entity.ordering()).append(" rank ").append(text.rank())
				.append(" · words ").append(describeRankingWordCount(quality));
			if (quality.typoDistance() == 0 && quality.inexactWords() == 0) {
				result.append(", exact");
			} else {
				if (quality.typoDistance() != 0) {
					result.append(", typos ").append(quality.typoDistance());
				}
				if (quality.inexactWords() != 0) {
					result.append(", inexact ").append(quality.inexactWords());
				}
			}
			final TextStrength strength = text.strength();
			result.append(" · quality sources ").append(quality.sources())
				.append("\n    strength ").append(formatRankingStrength(strength.total()))
				.append(" · best source ").append(formatRankingStrength(strength.best()))
				.append(" · other sources ").append(formatRankingStrength(strength.others()));
			for (final SourceStrength source : strength.sources()) {
				appendRankedSource(result, source, policy);
			}
			appendRankedWords(result, quality.words());
		} else if (attribute != null) {
			result.append(" · ").append(attribute.name()).append(' ').append(attribute.position());
			result.append(attribute.value() == null ? " (no value)" :
				" (value " + EvitaDataTypes.formatValue(attribute.value()) + ")");
		}
	}

	/**
	 * Validates one placement and finds the policy of its placing text ordering, taken from the first step of that
	 * ordering that carries one.
	 *
	 * @param entity page row whose evidence is being rendered
	 * @return policy used to score a text row, null for attribute or opaque placements
	 * @throws GenericEvitaInternalError when the row's placement evidence is inconsistent or its ordering has no
	 *                                   step with a policy
	 */
	@Nullable
	private TextPolicy findPlacingTextPolicy(@Nonnull RankingEntity entity) {
		final Integer orderingId = entity.ordering();
		final AttributePosition attribute = entity.attribute();
		if (orderingId == null && entity.text() == null) {
			Assert.isPremiseValid(attribute == null || attribute.name() != null && !attribute.name().isBlank() &&
				attribute.position() > 0,
				() -> "Ranking entity #" + entity.primaryKey() + " has invalid attribute evidence for ordering null.");
			return null;
		}
		Assert.isPremiseValid(orderingId != null && entity.text() != null && attribute == null,
			() -> "Ranking entity #" + entity.primaryKey() + " has inconsistent placement evidence for ordering " +
				orderingId + ".");
		for (final RankingOrdering ordering : this.orderings) {
			if (Objects.equals(ordering.ordering(), orderingId)) {
				for (final RankingStep step : ordering.steps()) {
					if (step.policy() != null) {
						return step.policy();
					}
				}
			}
		}
		throw new GenericEvitaInternalError(
			"Ranking entity #" + entity.primaryKey() + " has no text policy for ordering " + orderingId + ".");
	}

	/**
	 * Renders the credited slot and place strengths and any reference evidence.
	 *
	 * @param result destination for the slot and place lines
	 * @param source contribution of one source slot
	 * @param policy placing ordering's place labels
	 */
	private static void appendRankedSource(
		@Nonnull StringBuilder result, @Nonnull SourceStrength source, @Nonnull TextPolicy policy
	) {
		result.append("\n    source ").append(source.sources()).append(' ')
			.append(formatRankingStrength(source.strength()));
		if (source.best()) {
			result.append(" (best)");
		}
		final List<PlaceStrength> places = source.places();
		if (source.beforeReferenceFactor() != null) {
			result.append(" · before reference factor ").append(formatRankingStrength(source.beforeReferenceFactor()));
		}
		if (source.maskedOut()) {
			result.append(" · masked out");
		}
		if (places.isEmpty()) {
			result.append(" · no place detail");
		}
		for (final PlaceStrength place : places) {
			final String label = labelRankedPlace(policy, source.sources().get(0), place.place());
			result.append("\n      ");
			if (label == null) {
				result.append("place ").append(place.place() == null ? "?" : place.place());
			} else {
				result.append(label).append(" [place ").append(place.place()).append(']');
			}
			result.append(" · raw ").append(place.raw()).append(" · ×").append(formatRankingWeight(place.weight()))
				.append(" · ").append(formatRankingStrength(place.units()));
			if (place.saturated()) {
				result.append(" · saturated");
			}
			appendRankedPlaceTerms(result, place.terms());
		}
	}

	/**
	 * Appends indexed term hits, in recorded word and expansion order, marking with `*` the term that supplied the
	 * word's impact at this place.
	 *
	 * @param result destination for the place's term suffix
	 * @param terms hit terms in this place
	 */
	private static void appendRankedPlaceTerms(@Nonnull StringBuilder result, @Nonnull List<PlaceTerm> terms) {
		for (int i = 0; i < terms.size(); i++) {
			final PlaceTerm term = terms.get(i);
			result.append(i == 0 ? " · terms: " : ", ").append("word ").append(term.word() + 1).append(' ')
				.append(term.term()).append(' ').append(term.impact());
			if (term.winner()) {
				result.append('*');
			}
		}
	}

	/**
	 * Finds the field label of a source-qualified place.
	 *
	 * @param policy placing ordering's policy
	 * @param source first source id of this contribution
	 * @param place place id in that source, null when unavailable
	 * @return the field label, or null when the policy cannot identify the place
	 */
	@Nullable
	private static String labelRankedPlace(@Nonnull TextPolicy policy, int source, @Nullable Integer place) {
		if (place != null) {
			for (final PolicyPlace candidate : policy.places()) {
				if (source == candidate.source() && place.equals(candidate.place())) {
					return rankingFieldLabel(candidate);
				}
			}
		}
		return null;
	}

	/**
	 * Renders the retained words of the quality winner with their match kind, or `missing` without a hit, and the
	 * edit distance of a fuzzy match or of any match with a non-zero distance.
	 *
	 * @param result destination for the word line
	 * @param words words published for the winning quality source
	 */
	private static void appendRankedWords(@Nonnull StringBuilder result, @Nonnull List<WordMatch> words) {
		for (int i = 0; i < words.size(); i++) {
			final WordMatch word = words.get(i);
			final FulltextTermExactness kind = word.kind();
			result.append(i == 0 ? "\n    words: " : ", ").append("word ").append(word.word() + 1)
				.append(" \"").append(word.text()).append("\" ").append(kind == null ? "missing" : kind.name());
			if (kind == FulltextTermExactness.FUZZY || (word.distance() != null && word.distance() != 0)) {
				result.append(" d=").append(word.distance() == null ? "?" : word.distance());
			}
		}
	}

	/**
	 * Identifies the first differing score lane between neighboring rows placed by the same ordering in the same
	 * segment. Nothing is appended for rows of different orderings or segments.
	 *
	 * @param result destination beneath the upper row
	 * @param upper earlier page entity
	 * @param lower next page entity
	 * @throws GenericEvitaInternalError when a compared row of that ordering has no text evidence
	 */
	private static void appendRankingDecision(
		@Nonnull StringBuilder result, @Nonnull RankingEntity upper, @Nonnull RankingEntity lower
	) {
		if (upper.ordering() == null || !upper.ordering().equals(lower.ordering()) ||
			!Objects.equals(upper.segment(), lower.segment())) {
			return;
		}
		final TextRank first = upper.text();
		final TextRank second = lower.text();
		Assert.isPremiseValid(first != null && second != null,
			() -> "Ranking entities #" + upper.primaryKey() + " and #" + lower.primaryKey() + " of ordering " +
				upper.ordering() + " lack text evidence.");
		final TextQuality upperQuality = first.quality();
		final TextQuality lowerQuality = second.quality();
		if (upperQuality.wordsMatched() != lowerQuality.wordsMatched()) {
			result.append("\n    decided by quality: words ").append(describeRankingWordCount(upperQuality))
				.append(" vs ").append(describeRankingWordCount(lowerQuality));
		} else if (upperQuality.typoDistance() != lowerQuality.typoDistance()) {
			result.append("\n    decided by quality: typos ").append(upperQuality.typoDistance()).append(" vs ")
				.append(lowerQuality.typoDistance());
		} else if (upperQuality.inexactWords() != lowerQuality.inexactWords()) {
			result.append("\n    decided by quality: inexact words ").append(upperQuality.inexactWords())
				.append(" vs ").append(lowerQuality.inexactWords());
		} else if (first.strength().total().compareTo(second.strength().total()) != 0) {
			result.append("\n    same quality, decided by strength: ")
				.append(formatRankingStrength(first.strength().total()))
				.append(" vs ").append(formatRankingStrength(second.strength().total()));
		} else {
			result.append("\n    same quality and strength, decided by primary key: #").append(upper.primaryKey())
				.append(" before #").append(lower.primaryKey());
		}
	}

	/**
	 * Formats the winning word count and its available denominator.
	 *
	 * @param quality quality lanes of the winning slot
	 * @return matched words over requested words or an unknown denominator
	 */
	@Nonnull
	private static String describeRankingWordCount(@Nonnull TextQuality quality) {
		return quality.wordsMatched() + "/" + (quality.wordsAsked() == null ? "?" : quality.wordsAsked());
	}

	/**
	 * Formats an exact strength already in decimal points.
	 *
	 * @param strength credited or input strength
	 * @return decimal points without insignificant zeros
	 */
	@Nonnull
	private static String formatRankingStrength(@Nonnull BigDecimal strength) {
		return strength.stripTrailingZeros().toPlainString();
	}

	/**
	 * Formats a weight with its recorded scale.
	 *
	 * @param weight effective place weight, null when unavailable
	 * @return the weight as a plain decimal, or a question mark
	 */
	@Nonnull
	private static String formatRankingWeight(@Nullable BigDecimal weight) {
		return weight == null ? "?" : weight.toPlainString();
	}

	/**
	 * Identifies a place within the source that published it.
	 *
	 * @param source qualifying source id
	 * @param place place id within that source, null for a hit without a known ID
	 */
	private record RankingPlaceAddress(int source, @Nullable Integer place) { }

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
