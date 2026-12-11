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

import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;
import io.evitadb.dataType.Scope;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * Diagnostic record for the primary keys named in a query.
 *
 * @param entities explanations in ascending primary-key order
 */
public record EntityExplanation(@Nonnull List<ExplainedEntity> entities) implements Serializable {

	/**
	 * Freezes the list of explanations.
	 *
	 * @param entities explanations in ascending primary-key order
	 */
	public EntityExplanation {
		entities = List.copyOf(entities);
	}

	/**
	 * Prints each key's diagnostic state and available details, followed by any off-page ordering evidence.
	 *
	 * @return the explanations in primary-key order, each terminated by a newline
	 */
	@Nonnull
	@Override
	public String toString() {
		final StringBuilder result = new StringBuilder(80 * this.entities.size());
		for (final ExplainedEntity entity : this.entities) {
			result.append('#').append(entity.primaryKey()).append(' ').append(entity.state());
			if (entity.scope() != null) {
				result.append(" · scope ").append(entity.scope());
			}
			if (entity.position() != null) {
				result.append(" · position ").append(entity.position());
			}
			if (entity.takenBy() != null) {
				result.append(" · taken by segment ").append(entity.takenBy());
			}
			for (final ExcludingConstraint exclusion : entity.excludedBy()) {
				result.append(" · ").append(exclusion.path()).append(": ")
					.append(exclusion.constraint().replace("\r", "\\r").replace("\n", "\\n"));
			}
			result.append('\n');
			appendOffPageSegments(result, entity.notTakenBy());
			for (final OrderingRank ordering : entity.orderings()) {
				appendOffPageOrdering(result, entity.primaryKey(), ordering);
			}
		}
		return result.toString();
	}

	/**
	 * Prints the reasons each preceding segment left the key behind, on one line when there are any.
	 *
	 * @param result destination for the segment line
	 * @param segments reasons in segment order
	 */
	private static void appendOffPageSegments(@Nonnull StringBuilder result, @Nonnull List<NotTakenBy> segments) {
		for (int i = 0; i < segments.size(); i++) {
			final NotTakenBy segment = segments.get(i);
			result.append(i == 0 ? "  not taken by segment " : " · segment ")
				.append(segment.segment()).append(": ");
			result.append(switch (segment.reason()) {
				case FILTER -> "failed its filter";
				case LIMIT -> segment.sortable() == null ? "limit full (sortability not established)" : "limit full";
				case NOT_SORTABLE -> "cannot sort it";
				case NOT_RECEIVED -> "never received it";
				case NOT_ASSESSED -> "not assessed";
			});
		}
		if (!segments.isEmpty()) {
			result.append('\n');
		}
	}

	/**
	 * Prints the ordering's outcome and, when available, the comparison with its last entity on the page.
	 *
	 * @param result destination for the ordering lines
	 * @param primaryKey off-page key being explained
	 * @param ordering evidence from this relevance ordering
	 */
	private static void appendOffPageOrdering(
		@Nonnull StringBuilder result, int primaryKey, @Nonnull OrderingRank ordering
	) {
		result.append("  ordering ").append(ordering.ordering()).append(" (");
		if (ordering.segment() != null) {
			result.append("segment ").append(ordering.segment()).append(", ");
		}
		result.append(ordering.status()).append(')');
		appendOffPageOutcome(result, ordering);
		result.append('\n');
		final LastOnPage last = ordering.lastOnPage();
		if (last != null) {
			result.append("    last on the page: #").append(last.primaryKey()).append(" · rank ").append(last.rank())
				.append(" · position ").append(last.position());
			appendOffPageScore(result, last.score());
			appendOffPageDecision(result, last, primaryKey, ordering.score());
			result.append('\n');
		}
	}

	/**
	 * Prints what the ordering did with the off-page key: the segment that took it earlier, the hand-on, why it
	 * scored nothing, or its rank and score.
	 *
	 * @param result destination for the outcome text on the ordering's line
	 * @param ordering evidence from this relevance ordering
	 */
	private static void appendOffPageOutcome(@Nonnull StringBuilder result, @Nonnull OrderingRank ordering) {
		if (ordering.takenBy() != null) {
			result.append(" · taken by segment ").append(ordering.takenBy());
		} else if (ordering.status() == OrderingStatus.NO_WINDOW) {
			if (ordering.received()) {
				result.append(" · handed on");
			}
		} else if (ordering.status() != OrderingStatus.NO_TEXT_SOURCE &&
			ordering.status() != OrderingStatus.NOT_REACHED) {
			if (!ordering.received()) {
				result.append(" · not received");
			} else if (!ordering.candidate()) {
				result.append(" · outside its scopes");
				if (ordering.handedOn()) {
					result.append(", handed on");
				}
			} else if (ordering.rank() == null) {
				result.append(" · scored nothing").append(ordering.handedOn() ? ", handed on" : ", window full");
			} else {
				result.append(" · rank ").append(ordering.rank());
				if (ordering.position() != null) {
					result.append(" · position ").append(ordering.position());
				}
				appendOffPageScore(result, ordering.score());
			}
		}
	}

	/**
	 * Prints the quality lanes and strength of one composite score.
	 *
	 * @param result destination for the score
	 * @param score quality and strength captured for this rank
	 */
	private static void appendOffPageScore(@Nonnull StringBuilder result, @Nonnull TextScore score) {
		result.append(" · words ").append(score.wordsMatched()).append(", typos ").append(score.typoDistance())
			.append(", inexact ").append(score.inexactWords()).append(", strength ")
			.append(formatOffPageStrength(score.strength()));
	}

	/**
	 * Names the first differing score lane, comparing the entity on the page with the off-page key.
	 *
	 * @param result destination for the comparison text
	 * @param upper last entity this ordering placed on the page
	 * @param lowerKey off-page key ranked below that entity
	 * @param lower off-page key's score from the same ordering
	 */
	private static void appendOffPageDecision(
		@Nonnull StringBuilder result, @Nonnull LastOnPage upper, int lowerKey, @Nonnull TextScore lower
	) {
		final TextScore first = upper.score();
		// the composite keeps no count of words asked, so the denominator is "?", as when the ranking record lacks one
		if (first.wordsMatched() != lower.wordsMatched()) {
			result.append(" · decided by quality: words ").append(first.wordsMatched()).append("/? vs ")
				.append(lower.wordsMatched()).append("/?");
		} else if (first.typoDistance() != lower.typoDistance()) {
			result.append(" · decided by quality: typos ").append(first.typoDistance()).append(" vs ")
				.append(lower.typoDistance());
		} else if (first.inexactWords() != lower.inexactWords()) {
			result.append(" · decided by quality: inexact words ").append(first.inexactWords()).append(" vs ")
				.append(lower.inexactWords());
		} else if (first.strength().compareTo(lower.strength()) != 0) {
			result.append(" · same quality, decided by strength: ").append(formatOffPageStrength(first.strength()))
				.append(" vs ").append(formatOffPageStrength(lower.strength()));
		} else {
			result.append(" · same quality and strength, decided by primary key: #").append(upper.primaryKey())
				.append(" before #").append(lowerKey);
		}
	}

	/**
	 * Formats an exact strength in points.
	 *
	 * @param strength composite strength to print
	 * @return decimal points without insignificant zeros
	 */
	@Nonnull
	private static String formatOffPageStrength(@Nonnull BigDecimal strength) {
		return strength.stripTrailingZeros().toPlainString();
	}

	/**
	 * One key's status with details available at the step that determined it.
	 *
	 * @param primaryKey key requested by the query
	 * @param state outcome of the diagnostic checks
	 * @param scope scope in which the entity exists, null when the entity is absent
	 * @param position one-based position in the entire result, null when the key is outside the returned page
	 * @param excludedBy excluding filter constraints in filter order, empty when none are identified
	 * @param takenBy segment that took an off-page key, null when no numbered segment took it
	 * @param notTakenBy reasons preceding segments left an off-page key behind
	 * @param orderings evidence from each planned relevance ordering for an off-page key, in ordering id order
	 */
	public record ExplainedEntity(
		int primaryKey,
		@Nonnull EntityState state,
		@Nullable Scope scope,
		@Nullable Integer position,
		@Nonnull List<ExcludingConstraint> excludedBy,
		@Nullable Integer takenBy,
		@Nonnull List<NotTakenBy> notTakenBy,
		@Nonnull List<OrderingRank> orderings
	) implements Serializable {
		/**
		 * Freezes the evidence lists and checks that ordering and segment details explain an off-page key.
		 *
		 * @param primaryKey key requested by the query
		 * @param state outcome of the diagnostic checks
		 * @param scope scope in which the entity exists, null when the entity is absent
		 * @param position one-based position in the entire result, null when the key is outside the returned page
		 * @param excludedBy excluding filter constraints in filter order, empty when none are identified
		 * @param takenBy segment that took an off-page key, null when no numbered segment took it
		 * @param notTakenBy reasons preceding segments left an off-page key behind
		 * @param orderings evidence from each planned relevance ordering for an off-page key, in ordering id order
		 */
		public ExplainedEntity {
			Assert.isPremiseValid(
				state == EntityState.IN_RESULT_OFF_PAGE ||
					(takenBy == null && notTakenBy.isEmpty() && orderings.isEmpty()),
				() -> "Key #" + primaryKey + " in state " + state + " cannot carry off-page segment or ordering data."
			);
			excludedBy = List.copyOf(excludedBy);
			notTakenBy = List.copyOf(notTakenBy);
			orderings = List.copyOf(orderings);
		}
	}

	/**
	 * Evidence of why a numbered segment did not take an off-page key.
	 *
	 * @param segment ordinal of the segment
	 * @param reason first applicable reason the segment did not take the key
	 * @param sortable whether the segment could sort the key, null when execution did not establish it
	 */
	public record NotTakenBy(int segment, @Nonnull NotTakenReason reason, @Nullable Boolean sortable)
		implements Serializable {

		/**
		 * Checks that the segment reason agrees with any established sortability.
		 *
		 * @param segment ordinal of the segment
		 * @param reason first applicable reason the segment did not take the key
		 * @param sortable whether the segment could sort the key, null when execution did not establish it
		 */
		public NotTakenBy {
			Assert.isPremiseValid(
				reason != NotTakenReason.NOT_SORTABLE || Boolean.FALSE.equals(sortable),
				() -> "Segment " + segment + " must establish that the off-page key is not sortable."
			);
			Assert.isPremiseValid(
				reason != NotTakenReason.LIMIT || !Boolean.FALSE.equals(sortable),
				() -> "Segment " + segment + " cannot attribute an unsortable off-page key to its limit."
			);
		}
	}

	/** Why a numbered segment left an off-page key behind. */
	public enum NotTakenReason {
		/** The key failed the segment's filter. */
		FILTER,
		/** The segment filled its limit and did not establish that the key was unsortable. */
		LIMIT,
		/** The segment established that its ordering could not sort the key. */
		NOT_SORTABLE,
		/** An earlier sorter consumed the key before the segment received it. */
		NOT_RECEIVED,
		/** The page ended inside this segment or before it ran, leaving the reason unestablished. */
		NOT_ASSESSED
	}

	/**
	 * The evidence one planned relevance ordering recorded for an off-page key.
	 *
	 * @param ordering query id of the relevance ordering
	 * @param segment ordinal of the enclosing numbered segment, null when this ordering has none
	 * @param status outcome of the ordering in this execution
	 * @param received whether the key belonged to the ordering's input
	 * @param candidate whether the key was in scope for scoring
	 * @param handedOn whether the ordering left the key in its remainder
	 * @param rank one-based rank among the ordering's nonzero candidates, null when the key did not rank
	 * @param position one-based position in the full result when this ordering placed the key before the page,
	 *                 otherwise null
	 * @param score score of the ranked key, null when the key did not rank
	 * @param takenBy ordinal of an earlier taking segment known to this ordering, null when none is known
	 * @param lastOnPage last entity this ordering wrote to the page when the key ranked beyond its window
	 */
	public record OrderingRank(
		int ordering, @Nullable Integer segment, @Nonnull OrderingStatus status, boolean received, boolean candidate,
		boolean handedOn, @Nullable Integer rank, @Nullable Integer position, @Nullable TextScore score,
		@Nullable Integer takenBy, @Nullable LastOnPage lastOnPage
	) implements Serializable {

		/**
		 * Checks that the rank, score, position and comparison agree.
		 *
		 * @param ordering query id of the relevance ordering
		 * @param segment ordinal of the enclosing numbered segment, null when this ordering has none
		 * @param status outcome of the ordering in this execution
		 * @param received whether the key belonged to the ordering's input
		 * @param candidate whether the key was in scope for scoring
		 * @param handedOn whether the ordering left the key in its remainder
		 * @param rank one-based rank among the ordering's nonzero candidates, null when the key did not rank
		 * @param position one-based position in the full result when this ordering placed the key before the page,
		 *                 otherwise null
		 * @param score score of the ranked key, null when the key did not rank
		 * @param takenBy ordinal of an earlier taking segment known to this ordering, null when none is known
		 * @param lastOnPage last entity this ordering wrote to the page when the key ranked beyond its window
		 */
		public OrderingRank {
			Assert.isPremiseValid(
				(rank == null) == (score == null),
				() -> "Ordering " + ordering + " must give the off-page key a score exactly when it has a rank."
			);
			Assert.isPremiseValid(
				rank == null || rank > 0,
				() -> "Ordering " + ordering + " must give the off-page key a one-based rank."
			);
			Assert.isPremiseValid(
				position == null || (rank != null && position > 0),
				() -> "Ordering " + ordering + " can give the off-page key a one-based position only with a rank."
			);
			Assert.isPremiseValid(
				lastOnPage == null || (rank != null && position == null && lastOnPage.rank() < rank),
				() -> "Ordering " + ordering + " can compare an off-page key only when it ranks beyond its window."
			);
		}
	}

	/**
	 * Quality and strength from the relevance ordering's composite score.
	 *
	 * @param wordsMatched saturated count of matchable units that matched
	 * @param typoDistance saturated sum of typo distances across matched words
	 * @param inexactWords number of inexact word matches
	 * @param strength exact combined strength in points
	 */
	public record TextScore(int wordsMatched, int typoDistance, int inexactWords, @Nonnull BigDecimal strength)
		implements Serializable {
	}

	/**
	 * Last entity that the ordering of the enclosing `OrderingRank` wrote to the page.
	 *
	 * @param primaryKey key of the on-page entity
	 * @param rank one-based rank within that ordering
	 * @param position one-based position in the full result
	 * @param score score from that ordering
	 */
	public record LastOnPage(int primaryKey, int rank, int position, @Nonnull TextScore score)
		implements Serializable {

		/**
		 * Checks that the comparison uses a one-based rank and position.
		 *
		 * @param primaryKey key of the on-page entity
		 * @param rank one-based rank within that ordering
		 * @param position one-based position in the full result
		 * @param score score from that ordering
		 */
		public LastOnPage {
			Assert.isPremiseValid(
				rank > 0,
				() -> "Page comparison key #" + primaryKey + " must have a one-based rank."
			);
			Assert.isPremiseValid(
				position > 0,
				() -> "Page comparison key #" + primaryKey + " must have a one-based position."
			);
		}
	}

	/** Outcomes of the existence, locale, filter and page checks for one key. */
	public enum EntityState {
		/** No global index of the collection contains the key. */
		PRIMARY_KEY_ABSENT,
		/** The key exists in a scope outside those requested. */
		NOT_IN_SCOPE,
		/** The key exists in a queried scope, the filter did not match it, and it has no values in the query locale. */
		NO_VALUES_IN_LOCALE,
		/** The filter excluded the key. */
		EXCLUDED_BY_FILTER,
		/** The key appears on the returned page. */
		ON_PAGE,
		/** The key matched and is outside the returned page, with ordering and segment evidence when available. */
		IN_RESULT_OFF_PAGE,
		/** The diagnostic filter and executed filter disagree on whether the key matched. */
		FILTER_RESULT_MISMATCH
	}

	/**
	 * A filter leaf responsible for excluding the key, or the matching argument of a failing negation.
	 *
	 * @param path position from the root of the filter, with ordinals for siblings of the same name
	 * @param constraint EvitaQL text at that position
	 */
	public record ExcludingConstraint(@Nonnull String path, @Nonnull String constraint) implements Serializable {
	}
}
