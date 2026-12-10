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
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.*;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * How the executed query ranked and placed the entities on the returned page.
 *
 * @param segments segments in query order
 * @param orderings relevance orderings in query order, including those that did not rank
 * @param entities placement and scoring details for returned entities, in page order
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RankingExplanationDto(
	@Nonnull List<RankingSegmentDto> segments,
	@Nonnull List<RankingOrderingDto> orderings,
	@Nonnull List<RankingEntityDto> entities
) {

	/**
	 * Converts the executed query's ranking record.
	 *
	 * @param record recorded evidence, or null when absent
	 * @return the corresponding DTO, or null when the evidence is absent
	 */
	@Nullable
	public static RankingExplanationDto from(@Nullable RankingExplanation record) {
		if (record == null) {
			return null;
		}
		return new RankingExplanationDto(
			record.segments().stream().map(RankingSegmentDto::from).toList(),
			record.orderings().stream().map(RankingOrderingDto::from).toList(),
			record.entities().stream().map(RankingEntityDto::from).toList()
		);
	}

	/**
	 * Execution of one segment of the query ordering.
	 *
	 * @param segment zero-based segment ID
	 * @param filter entity filter in EvitaQL. Null for a segment with no filter
	 * @param orderBy segment ordering in EvitaQL
	 * @param limit maximum number of entities the segment can take. Null for an unlimited segment
	 * @param reached whether the query entered this segment
	 * @param firstPosition first one-based result position taken. Null when the segment took nothing or was not
	 *        reached
	 * @param entitiesTaken number of entities taken, including those skipped before the page. Null when the segment
	 *        was not reached
	 * @param complete true when the segment exhausted its results or reached its limit. False when the page filled
	 *        first. Null when the segment was not reached
	 * @param orderings IDs of the relevance orderings in this segment
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record RankingSegmentDto(
		int segment,
		@Nullable String filter,
		@Nonnull String orderBy,
		@Nullable Integer limit,
		boolean reached,
		@Nullable Integer firstPosition,
		@Nullable Integer entitiesTaken,
		@Nullable Boolean complete,
		@Nonnull List<Integer> orderings
	) {

		/**
		 * Converts execution of one segment of the query ordering.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static RankingSegmentDto from(@Nonnull RankingSegment record) {
			return new RankingSegmentDto(
				record.segment(),
				record.filter(),
				record.orderBy(),
				record.limit(),
				record.reached(),
				record.firstPosition(),
				record.entitiesTaken(),
				record.complete(),
				record.orderings()
			);
		}
	}

	/**
	 * A planned relevance ordering and its outcome.
	 *
	 * @param ordering zero-based relevance ordering ID
	 * @param path constraint path from the query ordering root to this relevance ordering
	 * @param status outcome of this ordering
	 * @param segment iD of the enclosing segment. Null for a top-level relevance ordering
	 * @param sources IDs of the text sources feeding this ordering, in ascending order
	 * @param steps scoring step of this ordering
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record RankingOrderingDto(
		int ordering,
		@Nonnull String path,
		@Nonnull OrderingStatus status,
		@Nullable Integer segment,
		@Nonnull List<Integer> sources,
		@Nonnull List<RankingStepDto> steps
	) {

		/**
		 * Converts a planned relevance ordering and its outcome.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static RankingOrderingDto from(@Nonnull RankingOrdering record) {
			return new RankingOrderingDto(
				record.ordering(),
				record.path(),
				record.status(),
				record.segment(),
				record.sources(),
				record.steps().stream().map(RankingStepDto::from).toList()
			);
		}
	}

	/**
	 * One scoring step of a relevance ordering.
	 *
	 * @param kind kind of scoring performed
	 * @param entitiesIn number of rankable entities. Null unless the ordering ranked
	 * @param entitiesOut number of entities that scored. Null when no candidates were scored
	 * @param policy text scoring policy. Null when the ordering had no text sources
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record RankingStepDto(
		@Nonnull StepKind kind,
		@Nullable Integer entitiesIn,
		@Nullable Integer entitiesOut,
		@Nullable TextPolicyDto policy
	) {

		/**
		 * Converts one scoring step of a relevance ordering.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static RankingStepDto from(@Nonnull RankingStep record) {
			return new RankingStepDto(
				record.kind(),
				record.entitiesIn(),
				record.entitiesOut(),
				TextPolicyDto.from(record.policy())
			);
		}
	}

	/**
	 * Effective weights and the rules used to combine strengths.
	 *
	 * @param otherPlacesShare fraction of the other strengths added to the best strength
	 * @param referenceTargetFactor fraction of a referenced entity’s strength credited to the referring entity
	 * @param places searched fields and their effective weights in scoring order
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TextPolicyDto(
		@Nonnull BigDecimal otherPlacesShare,
		@Nonnull BigDecimal referenceTargetFactor,
		@Nonnull List<PolicyPlaceDto> places
	) {

		/**
		 * Converts effective weights and the rules used to combine strengths.
		 *
		 * @param record recorded evidence, or null when absent
		 * @return the corresponding DTO, or null when the evidence is absent
		 */
		@Nullable
		public static TextPolicyDto from(@Nullable TextPolicy record) {
			if (record == null) {
				return null;
			}
			return new TextPolicyDto(
				record.otherPlacesShare(),
				record.referenceTargetFactor(),
				record.places().stream().map(PolicyPlaceDto::from).toList()
			);
		}
	}

	/**
	 * Effective weighting of a field searched by the ordering.
	 *
	 * @param source iD of the text source that identifies the place in the text-matching record
	 * @param place place ID within that source. Null when the text-matching record has no ID for the place
	 * @param through reference through which the field was searched. Null when the field was searched directly
	 * @param kind kind of field searched
	 * @param reference name of the reference that owns the attribute. Null for other kinds of fields
	 * @param name name of the searched field
	 * @param weight effective weight. Null when there is no retained expansion or query override supplying it
	 * @param weightFrom whether the effective weight came from the query or the schema
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PolicyPlaceDto(
		int source,
		@Nullable Integer place,
		@Nullable String through,
		@Nonnull FulltextFieldKind kind,
		@Nullable String reference,
		@Nonnull String name,
		@Nullable BigDecimal weight,
		@Nonnull WeightOrigin weightFrom
	) {

		/**
		 * Converts effective weighting of a field searched by the ordering.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static PolicyPlaceDto from(@Nonnull PolicyPlace record) {
			return new PolicyPlaceDto(
				record.source(),
				record.place(),
				record.through(),
				record.kind(),
				record.reference(),
				record.name(),
				record.weight(),
				record.weightFrom()
			);
		}
	}

	/**
	 * Placement and available ordering details for a returned entity.
	 *
	 * @param primaryKey primary key as returned in the query response
	 * @param position one-based result position before page slicing
	 * @param segment iD of the segment that placed the entity. Null for a top-level placement
	 * @param ordering iD of the relevance ordering that placed the entity. Null for placement by another kind of
	 *        ordering
	 * @param attribute position and value in an attribute ordering. Null unless a natural entity attribute order
	 *        placed the entity
	 * @param text rank and score for a relevance ordering. Null unless a relevance ordering placed the entity
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record RankingEntityDto(
		int primaryKey,
		int position,
		@Nullable Integer segment,
		@Nullable Integer ordering,
		@Nullable AttributePositionDto attribute,
		@Nullable TextRankDto text
	) {

		/**
		 * Converts placement and available ordering details for a returned entity.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static RankingEntityDto from(@Nonnull RankingEntity record) {
			return new RankingEntityDto(
				record.primaryKey(),
				record.position(),
				record.segment(),
				record.ordering(),
				AttributePositionDto.from(record.attribute()),
				TextRankDto.from(record.text())
			);
		}
	}

	/**
	 * Placement by natural order of an entity attribute.
	 *
	 * @param name name of the ordered attribute
	 * @param position one-based position within the attribute ordering
	 * @param value stored comparison value, or null when the value is unavailable
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record AttributePositionDto(
		@Nonnull String name,
		int position,
		@Nullable Serializable value
	) {

		/**
		 * Converts placement by natural order of an entity attribute.
		 *
		 * @param record recorded evidence, or null when absent
		 * @return the corresponding DTO, or null when the evidence is absent
		 */
		@Nullable
		public static AttributePositionDto from(@Nullable AttributePosition record) {
			if (record == null) {
				return null;
			}
			return new AttributePositionDto(
				record.name(),
				record.position(),
				record.value()
			);
		}
	}

	/**
	 * Rank and score in the relevance ordering that placed the entity.
	 *
	 * @param rank one-based rank within the relevance ordering
	 * @param quality match quality compared before strength
	 * @param strength match strength used to break quality ties
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TextRankDto(
		int rank,
		@Nonnull TextQualityDto quality,
		@Nonnull TextStrengthDto strength
	) {

		/**
		 * Converts rank and score in the relevance ordering that placed the entity.
		 *
		 * @param record recorded evidence, or null when absent
		 * @return the corresponding DTO, or null when the evidence is absent
		 */
		@Nullable
		public static TextRankDto from(@Nullable TextRank record) {
			if (record == null) {
				return null;
			}
			return new TextRankDto(
				record.rank(),
				TextQualityDto.from(record.quality()),
				TextStrengthDto.from(record.strength())
			);
		}
	}

	/**
	 * Match quality compared by matched words, typo distance and inexact words, in that order.
	 *
	 * @param wordsMatched capped count of matchable units that matched
	 * @param wordsAsked number of matchable units requested. Null when quality is available only for the whole source
	 * @param typoDistance capped sum of typo distances
	 * @param inexactWords number of words that matched inexactly
	 * @param sources IDs of the sources that supplied quality. The first source identifies any word IDs in this score
	 * @param words matches for retained query words. Empty when quality is available only for the whole source
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TextQualityDto(
		int wordsMatched,
		@Nullable Integer wordsAsked,
		int typoDistance,
		int inexactWords,
		@Nonnull List<Integer> sources,
		@Nonnull List<WordMatchDto> words
	) {

		/**
		 * Converts match quality compared by matched words, typo distance and inexact words, in that order.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static TextQualityDto from(@Nonnull TextQuality record) {
			return new TextQualityDto(
				record.wordsMatched(),
				record.wordsAsked(),
				record.typoDistance(),
				record.inexactWords(),
				record.sources(),
				record.words().stream().map(WordMatchDto::from).toList()
			);
		}
	}

	/**
	 * How a retained query word matched the entity.
	 *
	 * @param word word ID in the text-matching record of the first enclosing source
	 * @param text original query word
	 * @param kind best match kind. Null when the word had no hit
	 * @param distance distance for the best match kind. Null when the word had no hit
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record WordMatchDto(
		int word,
		@Nonnull String text,
		@Nullable FulltextTermExactness kind,
		@Nullable Integer distance
	) {

		/**
		 * Converts how a retained query word matched the entity.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static WordMatchDto from(@Nonnull WordMatch record) {
			return new WordMatchDto(
				record.word(),
				record.text(),
				record.kind(),
				record.distance()
			);
		}
	}

	/**
	 * Strength used to break quality ties, with the contributions used to compute it.
	 *
	 * @param total final strength in points after applying the scoring policy and cap
	 * @param best greatest strength among the scoring sources
	 * @param others sum of the other strengths before applying their share
	 * @param sources strength contributions in scoring order
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TextStrengthDto(
		@Nonnull BigDecimal total,
		@Nonnull BigDecimal best,
		@Nonnull BigDecimal others,
		@Nonnull List<SourceStrengthDto> sources
	) {

		/**
		 * Converts strength used to break quality ties, with the contributions used to compute it.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static TextStrengthDto from(@Nonnull TextStrength record) {
			return new TextStrengthDto(
				record.total(),
				record.best(),
				record.others(),
				record.sources().stream().map(SourceStrengthDto::from).toList()
			);
		}
	}

	/**
	 * Strength contribution from one independently scored group of text sources.
	 *
	 * @param sources IDs of the text sources in this contribution. The first identifies any place and word IDs here
	 * @param strength strength in points credited to this contribution
	 * @param best whether this contribution supplied the best strength
	 * @param beforeReferenceFactor target strength before applying the reference target factor. Null for strength
	 *        without a reference mapping
	 * @param maskedOut whether the source scored but no matching reference row contributed that score
	 * @param places contributing places. Empty when strength is available only for the whole source
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record SourceStrengthDto(
		@Nonnull List<Integer> sources,
		@Nonnull BigDecimal strength,
		boolean best,
		@Nullable BigDecimal beforeReferenceFactor,
		boolean maskedOut,
		@Nonnull List<PlaceStrengthDto> places
	) {

		/**
		 * Converts strength contribution from one independently scored group of text sources.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static SourceStrengthDto from(@Nonnull SourceStrength record) {
			return new SourceStrengthDto(
				record.sources(),
				record.strength(),
				record.best(),
				record.beforeReferenceFactor(),
				record.maskedOut(),
				record.places().stream().map(PlaceStrengthDto::from).toList()
			);
		}
	}

	/**
	 * Strength and matched terms at one searched place.
	 *
	 * @param place place ID in the text-matching record of the first enclosing source. Null when that record has no
	 *        place ID
	 * @param raw sum of winning posting impacts before applying the place weight
	 * @param weight effective place weight. Null when the weight is unavailable
	 * @param units weighted strength in points after applying the place cap
	 * @param saturated whether the weighted strength exceeded the place cap
	 * @param terms matched terms in query word and expansion order
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PlaceStrengthDto(
		@Nullable Integer place,
		int raw,
		@Nullable BigDecimal weight,
		@Nonnull BigDecimal units,
		boolean saturated,
		@Nonnull List<PlaceTermDto> terms
	) {

		/**
		 * Converts strength and matched terms at one searched place.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static PlaceStrengthDto from(@Nonnull PlaceStrength record) {
			return new PlaceStrengthDto(
				record.place(),
				record.raw(),
				record.weight(),
				record.units(),
				record.saturated(),
				record.terms().stream().map(PlaceTermDto::from).toList()
			);
		}
	}

	/**
	 * An indexed term that matched a retained query word at this place.
	 *
	 * @param word word ID in the text-matching record of the first enclosing source
	 * @param term matched indexed term
	 * @param impact raw posting impact used to select the winning term
	 * @param winner whether this term supplied the word impact at this place
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PlaceTermDto(
		int word,
		@Nonnull String term,
		int impact,
		boolean winner
	) {

		/**
		 * Converts an indexed term that matched a retained query word at this place.
		 *
		 * @param record recorded evidence
		 * @return the corresponding DTO
		 */
		@Nonnull
		public static PlaceTermDto from(@Nonnull PlaceTerm record) {
			return new PlaceTermDto(
				record.word(),
				record.term(),
				record.impact(),
				record.winner()
			);
		}
	}
}
