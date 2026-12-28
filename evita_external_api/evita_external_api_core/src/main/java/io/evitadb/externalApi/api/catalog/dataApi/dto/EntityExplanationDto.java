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

package io.evitadb.externalApi.api.catalog.dataApi.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.*;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.dataType.Scope;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.List;

/**
 * What happened to the entities whose primary keys the query named.
 *
 * @param entities Explanations in ascending primary-key order.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EntityExplanationDto(
	@Nonnull List<ExplainedEntityDto> entities
) {
	/**
	 * Converts the recorded evidence.
	 *
	 * @param record recorded evidence, or null when absent
	 * @return the corresponding DTO, or null when the evidence is absent
	 */
	@Nullable
	public static EntityExplanationDto from(@Nullable EntityExplanation record) {
		if (record == null) {
			return null;
		}
		return new EntityExplanationDto(
			record.entities().stream().map(ExplainedEntityDto::from).toList()
		);
	}

	/**
	 * Outcome of the query for one requested primary key.
	 *
	 * @param primaryKey Primary key named in the request.
	 * @param state Outcome of the existence, locale, filter and page checks.
	 * @param scope Scope in which the entity exists. Null when the key is absent.
	 * @param position One-based position in the full result. Null when the key is outside the returned page.
	 * @param excludedBy Filter constraints that excluded this key, in filter order. Empty when none were identified.
	 * @param takenBy Numbered segment that took the off-page key. Null when no numbered segment took it.
	 * @param notTakenBy Reasons preceding segments left the off-page key behind, in segment order.
	 * @param orderings Evidence from the planned relevance orderings for an off-page key, in ordering ID order.
	 * @param textSources Evidence from individual text searches, in source ID order.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record ExplainedEntityDto(
		int primaryKey,
		@Nonnull EntityState state,
		@Nullable Scope scope,
		@Nullable Integer position,
		@Nonnull List<ExcludingConstraintDto> excludedBy,
		@Nullable Integer takenBy,
		@Nonnull List<NotTakenByDto> notTakenBy,
		@Nonnull List<OrderingRankDto> orderings,
		@Nonnull List<TextSourceDto> textSources
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static ExplainedEntityDto from(@Nonnull ExplainedEntity record) {
			return new ExplainedEntityDto(
				record.primaryKey(),
				record.state(),
				record.scope(),
				record.position(),
				record.excludedBy().stream().map(ExcludingConstraintDto::from).toList(),
				record.takenBy(),
				record.notTakenBy().stream().map(NotTakenByDto::from).toList(),
				record.orderings().stream().map(OrderingRankDto::from).toList(),
				record.textSources().stream().map(TextSourceDto::from).toList()
			);
		}
	}

	/**
	 * Evidence from one text search for the entity.
	 *
	 * @param source Zero-based ID of the text search in the query.
	 * @param path Path of the text search in the filter.
	 * @param text Original search text.
	 * @param status Outcome of the text search for this key.
	 * @param emptyReason Reason the search matches nothing. Null when no such reason is available.
	 * @param words Retained query words in their original order. Empty when word details are unavailable.
	 * @param outdatedPlaces Fields whose indexed text no longer matches the field's current index configuration
	 *        (analysis chain or field-length pivot) and is therefore skipped until it is rebuilt.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TextSourceDto(
		int source,
		@Nonnull String path,
		@Nonnull String text,
		@Nonnull TextSourceStatus status,
		@Nullable EmptyReason emptyReason,
		@Nonnull List<SourceWordDto> words,
		@Nonnull List<TextPlaceDto> outdatedPlaces
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static TextSourceDto from(@Nonnull TextSource record) {
			return new TextSourceDto(
				record.source(),
				record.path(),
				record.text(),
				record.status(),
				record.emptyReason(),
				record.words().stream().map(SourceWordDto::from).toList(),
				record.outdatedPlaces().stream().map(TextPlaceDto::from).toList()
			);
		}
	}

	/**
	 * Best retained match or evidence for a missing query word.
	 *
	 * @param word Zero-based position of the word in the original search text.
	 * @param text Word from the original split of the search text.
	 * @param matchedAs Best retained matching class. Null when the word misses the key.
	 * @param wouldHaveMatched Expansions removed from the search that would have matched this key.
	 * @param storedText Indexed terms for a missing word, with the entity's own fields first.
	 * @param omittedTargets Counts of referenced entities excluded from the missing-word comparison by the target cap.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record SourceWordDto(
		int word,
		@Nonnull String text,
		@Nullable FulltextTermExactness matchedAs,
		@Nonnull List<CutTermDto> wouldHaveMatched,
		@Nonnull List<PlaceTextDto> storedText,
		@Nonnull List<OmittedTargetsDto> omittedTargets
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static SourceWordDto from(@Nonnull SourceWord record) {
			return new SourceWordDto(
				record.word(),
				record.text(),
				record.matchedAs(),
				record.wouldHaveMatched().stream().map(CutTermDto::from).toList(),
				record.storedText().stream().map(PlaceTextDto::from).toList(),
				record.omittedTargets().stream().map(OmittedTargetsDto::from).toList()
			);
		}
	}

	/**
	 * Indexed terms from one searched field, ordered by proximity to the missing query word.
	 *
	 * @param place Field that supplied the indexed terms.
	 * @param target Primary key of the referenced entity whose text was included. Null for the explained entity's own
	 *        text.
	 * @param terms Indexed terms displayed in comparison order.
	 * @param omittedTerms Number of additional distinct terms beyond the display limit.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PlaceTextDto(
		@Nonnull TextPlaceDto place,
		@Nullable Integer target,
		@Nonnull List<String> terms,
		int omittedTerms
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static PlaceTextDto from(@Nonnull PlaceText record) {
			return new PlaceTextDto(
				TextPlaceDto.from(record.place()),
				record.target(),
				record.terms(),
				record.omittedTerms()
			);
		}
	}

	/**
	 * Count of referenced entities beyond the per-key and per-reference comparison cap.
	 *
	 * @param reference Reference through which the omitted targets contribute text.
	 * @param count Number of omitted targets that hold indexed text in the fields compared by this search.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record OmittedTargetsDto(
		@Nonnull String reference,
		int count
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static OmittedTargetsDto from(@Nonnull OmittedTargets record) {
			return new OmittedTargetsDto(
				record.reference(),
				record.count()
			);
		}
	}

	/**
	 * An expansion removed from the search that would have matched the entity.
	 *
	 * @param part Zero for the original word, or the one-based number of its split part.
	 * @param term Indexed term removed from the search.
	 * @param kind Matching class of the expansion.
	 * @param distance Edit distance of the expansion.
	 * @param fate Reason the expansion was removed.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record CutTermDto(
		int part,
		@Nonnull String term,
		@Nonnull FulltextTermExactness kind,
		int distance,
		@Nonnull TermFate fate
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static CutTermDto from(@Nonnull CutTerm record) {
			return new CutTermDto(
				record.part(),
				record.term(),
				record.kind(),
				record.distance(),
				record.fate()
			);
		}
	}

	/**
	 * A field that holds indexed text used by a search.
	 *
	 * @param kind Kind of field that holds the indexed text.
	 * @param reference Reference that owns the indexed reference attribute. Null for attributes and associated data.
	 * @param name Name of the indexed field.
	 * @param composedThrough Reference through which the target field contributes text. Null for the explained
	 *        entity's own text.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TextPlaceDto(
		@Nonnull FulltextFieldKind kind,
		@Nullable String reference,
		@Nonnull String name,
		@Nullable String composedThrough
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static TextPlaceDto from(@Nonnull TextPlace record) {
			return new TextPlaceDto(
				record.kind(),
				record.reference(),
				record.name(),
				record.composedThrough()
			);
		}
	}

	/**
	 * Why a numbered segment left an off-page key behind.
	 *
	 * @param segment Zero-based ID of the segment.
	 * @param reason First applicable reason the segment did not take the key.
	 * @param sortable Whether the segment could sort the key. Null when execution did not establish this.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record NotTakenByDto(
		int segment,
		@Nonnull NotTakenReason reason,
		@Nullable Boolean sortable
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static NotTakenByDto from(@Nonnull NotTakenBy record) {
			return new NotTakenByDto(
				record.segment(),
				record.reason(),
				record.sortable()
			);
		}
	}

	/**
	 * Evidence from one relevance ordering for an off-page key.
	 *
	 * @param ordering Zero-based ID of the relevance ordering.
	 * @param segment Zero-based ID of the enclosing segment. Null for a top-level relevance ordering.
	 * @param status Outcome of the ordering in this execution.
	 * @param received Whether the key was in the ordering's input.
	 * @param candidate Whether the key was in scope for scoring.
	 * @param handedOn Whether the ordering left the key in its remainder for later orderings.
	 * @param rank One-based rank among the ordering's nonzero candidates. Null when the key did not rank.
	 * @param position One-based position in the full result. Null unless this ordering placed the key before the page.
	 * @param score Relevance score for this key. Null when the key did not rank.
	 * @param takenBy ID of the earlier segment that took this key. Null when no such segment is known to this
	 *        ordering.
	 * @param lastOnPage Last entity this ordering placed on the page. Null when no comparison is available for this
	 *        key.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record OrderingRankDto(
		int ordering,
		@Nullable Integer segment,
		@Nonnull OrderingStatus status,
		boolean received,
		boolean candidate,
		boolean handedOn,
		@Nullable Integer rank,
		@Nullable Integer position,
		@Nullable TextScoreDto score,
		@Nullable Integer takenBy,
		@Nullable LastOnPageDto lastOnPage
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static OrderingRankDto from(@Nonnull OrderingRank record) {
			return new OrderingRankDto(
				record.ordering(),
				record.segment(),
				record.status(),
				record.received(),
				record.candidate(),
				record.handedOn(),
				record.rank(),
				record.position(),
				TextScoreDto.from(record.score()),
				record.takenBy(),
				LastOnPageDto.from(record.lastOnPage())
			);
		}
	}

	/**
	 * Quality and strength used by the relevance ordering.
	 *
	 * @param wordsMatched Count of matched search units, capped at the scoring limit.
	 * @param typoDistance Sum of edit distances across matches, capped at the scoring limit.
	 * @param inexactWords Number of inexact word matches.
	 * @param strength Combined strength in points, expressed as an exact decimal.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TextScoreDto(
		int wordsMatched,
		int typoDistance,
		int inexactWords,
		@Nonnull BigDecimal strength
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence, or null when absent
		 * @return the corresponding DTO, or null when the evidence is absent
		 */
		@Nullable
		public static TextScoreDto from(@Nullable TextScore record) {
			if (record == null) {
				return null;
			}
			return new TextScoreDto(
				record.wordsMatched(),
				record.typoDistance(),
				record.inexactWords(),
				record.strength()
			);
		}
	}

	/**
	 * Last entity placed on the page by this relevance ordering.
	 *
	 * @param primaryKey Primary key of the on-page entity.
	 * @param rank One-based rank within this ordering.
	 * @param position One-based position in the full result.
	 * @param score Relevance score of the on-page entity.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record LastOnPageDto(
		int primaryKey,
		int rank,
		int position,
		@Nonnull TextScoreDto score
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence, or null when absent
		 * @return the corresponding DTO, or null when the evidence is absent
		 */
		@Nullable
		public static LastOnPageDto from(@Nullable LastOnPage record) {
			if (record == null) {
				return null;
			}
			return new LastOnPageDto(
				record.primaryKey(),
				record.rank(),
				record.position(),
				TextScoreDto.from(record.score())
			);
		}
	}

	/**
	 * Filter constraint that excluded the key, or the matching argument of a failing negation.
	 *
	 * @param path Path from the filter root, with ordinals for siblings of the same name.
	 * @param constraint EvitaQL text of the constraint at this path.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record ExcludingConstraintDto(
		@Nonnull String path,
		@Nonnull String constraint
	) {
		/**
		 * Converts the recorded evidence.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static ExcludingConstraintDto from(@Nonnull ExcludingConstraint record) {
			return new ExcludingConstraintDto(
				record.path(),
				record.constraint()
			);
		}
	}
}
