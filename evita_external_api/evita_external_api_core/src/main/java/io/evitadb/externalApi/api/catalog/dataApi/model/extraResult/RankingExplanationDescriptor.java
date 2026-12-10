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

package io.evitadb.externalApi.api.catalog.dataApi.model.extraResult;

import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.StepKind;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.dataType.Any;

import java.math.BigDecimal;
import java.util.List;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nonNullListRef;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nonNullRef;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nullableRef;

/** How the executed query ranked and placed the entities on the returned page. */
public interface RankingExplanationDescriptor {
	/** Segments in query order. */
	PropertyDescriptor SEGMENTS = PropertyDescriptor.builder()
		.name("segments")
		.description("""
			Segments in query order.
			""")
		.type(nonNullListRef(RankingSegmentDescriptor.THIS))
		.build();

	/** Relevance orderings in query order, including those that did not rank. */
	PropertyDescriptor ORDERINGS = PropertyDescriptor.builder()
		.name("orderings")
		.description("""
			Relevance orderings in query order, including those that did not rank.
			""")
		.type(nonNullListRef(RankingOrderingDescriptor.THIS))
		.build();

	/** Placement and scoring details for returned entities, in page order. */
	PropertyDescriptor ENTITIES = PropertyDescriptor.builder()
		.name("entities")
		.description("""
			Placement and scoring details for returned entities, in page order.
			""")
		.type(nonNullListRef(RankingEntityDescriptor.THIS))
		.build();

	/** Published object type. */
	ObjectDescriptor THIS = ObjectDescriptor.builder()
		.name("TextRanking")
		.description("How the executed query ranked and placed the entities on the returned page.")
		.staticProperties(List.of(SEGMENTS, ORDERINGS, ENTITIES))
		.build();

	/** Execution of one segment of the query ordering. */
	interface RankingSegmentDescriptor {
		/** Zero-based segment ID. */
		PropertyDescriptor SEGMENT = PropertyDescriptor.builder()
			.name("segment")
			.description("""
				Zero-based segment ID.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Entity filter in EvitaQL. Absent for a segment with no filter. */
		PropertyDescriptor FILTER = PropertyDescriptor.builder()
			.name("filter")
			.description("""
				Entity filter in EvitaQL. Absent for a segment with no filter.
				""")
			.type(nullable(String.class))
			.build();

		/** Segment ordering in EvitaQL. */
		PropertyDescriptor ORDER_BY = PropertyDescriptor.builder()
			.name("orderBy")
			.description("""
				Segment ordering in EvitaQL.
				""")
			.type(nonNull(String.class))
			.build();

		/** Maximum number of entities the segment can take. Absent for an unlimited segment. */
		PropertyDescriptor LIMIT = PropertyDescriptor.builder()
			.name("limit")
			.description("""
				Maximum number of entities the segment can take. Absent for an unlimited segment.
				""")
			.type(nullable(Integer.class))
			.build();

		/** Whether the query entered this segment. */
		PropertyDescriptor REACHED = PropertyDescriptor.builder()
			.name("reached")
			.description("""
				Whether the query entered this segment.
				""")
			.type(nonNull(Boolean.class))
			.build();

		/** First one-based result position taken. Absent when the segment took nothing or was not reached. */
		PropertyDescriptor FIRST_POSITION = PropertyDescriptor.builder()
			.name("firstPosition")
			.description("""
				First one-based result position taken. Absent when the segment took nothing or was not reached.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * Number of entities taken, including those skipped before the page. Absent when the segment was not reached.
		 */
		PropertyDescriptor ENTITIES_TAKEN = PropertyDescriptor.builder()
			.name("entitiesTaken")
			.description("""
				Number of entities taken, including those skipped before the page. Absent when the segment was not
				reached.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * True when the segment exhausted its results or reached its limit. False when the page filled first.
		 * Absent when the segment was not reached.
		 */
		PropertyDescriptor COMPLETE = PropertyDescriptor.builder()
			.name("complete")
			.description("""
				True when the segment exhausted its results or reached its limit. False when the page filled first.
				Absent when the segment was not reached.
				""")
			.type(nullable(Boolean.class))
			.build();

		/** IDs of the relevance orderings in this segment. */
		PropertyDescriptor ORDERINGS = PropertyDescriptor.builder()
			.name("orderings")
			.description("""
				IDs of the relevance orderings in this segment.
				""")
			.type(nonNull(Integer[].class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingSegment")
			.description("Execution of one segment of the query ordering.")
			.staticProperties(List.of(
				SEGMENT, FILTER, ORDER_BY, LIMIT, REACHED, FIRST_POSITION, ENTITIES_TAKEN, COMPLETE, ORDERINGS
			))
			.build();
	}

	/** A planned relevance ordering and its outcome. */
	interface RankingOrderingDescriptor {
		/** Zero-based relevance ordering ID. */
		PropertyDescriptor ORDERING = PropertyDescriptor.builder()
			.name("ordering")
			.description("""
				Zero-based relevance ordering ID.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Constraint path from the query ordering root to this relevance ordering. */
		PropertyDescriptor PATH = PropertyDescriptor.builder()
			.name("path")
			.description("""
				Constraint path from the query ordering root to this relevance ordering.
				""")
			.type(nonNull(String.class))
			.build();

		/** Outcome of this ordering. */
		PropertyDescriptor STATUS = PropertyDescriptor.builder()
			.name("status")
			.description("""
				Outcome of this ordering.
				""")
			.type(nonNull(OrderingStatus.class))
			.build();

		/** ID of the enclosing segment. Absent for a top-level relevance ordering. */
		PropertyDescriptor SEGMENT = PropertyDescriptor.builder()
			.name("segment")
			.description("""
				ID of the enclosing segment. Absent for a top-level relevance ordering.
				""")
			.type(nullable(Integer.class))
			.build();

		/** IDs of the text sources feeding this ordering, in ascending order. */
		PropertyDescriptor SOURCES = PropertyDescriptor.builder()
			.name("sources")
			.description("""
				IDs of the text sources feeding this ordering, in ascending order.
				""")
			.type(nonNull(Integer[].class))
			.build();

		/** Scoring step of this ordering. */
		PropertyDescriptor STEPS = PropertyDescriptor.builder()
			.name("steps")
			.description("""
				Scoring step of this ordering.
				""")
			.type(nonNullListRef(RankingStepDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingOrdering")
			.description("A planned relevance ordering and its outcome.")
			.staticProperties(List.of(ORDERING, PATH, STATUS, SEGMENT, SOURCES, STEPS))
			.build();
	}

	/** One scoring step of a relevance ordering. */
	interface RankingStepDescriptor {
		/** Kind of scoring performed. */
		PropertyDescriptor KIND = PropertyDescriptor.builder()
			.name("kind")
			.description("""
				Kind of scoring performed.
				""")
			.type(nonNull(StepKind.class))
			.build();

		/** Number of rankable entities. Absent unless the ordering ranked. */
		PropertyDescriptor ENTITIES_IN = PropertyDescriptor.builder()
			.name("entitiesIn")
			.description("""
				Number of rankable entities. Absent unless the ordering ranked.
				""")
			.type(nullable(Integer.class))
			.build();

		/** Number of entities that scored. Absent when no candidates were scored. */
		PropertyDescriptor ENTITIES_OUT = PropertyDescriptor.builder()
			.name("entitiesOut")
			.description("""
				Number of entities that scored. Absent when no candidates were scored.
				""")
			.type(nullable(Integer.class))
			.build();

		/** Text scoring policy. Absent when the ordering had no text sources. */
		PropertyDescriptor POLICY = PropertyDescriptor.builder()
			.name("policy")
			.description("""
				Text scoring policy. Absent when the ordering had no text sources.
				""")
			.type(nullableRef(TextPolicyDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingStep")
			.description("One scoring step of a relevance ordering.")
			.staticProperties(List.of(KIND, ENTITIES_IN, ENTITIES_OUT, POLICY))
			.build();
	}

	/** Effective weights and the rules used to combine strengths. */
	interface TextPolicyDescriptor {
		/** Fraction of the other strengths added to the best strength. */
		PropertyDescriptor OTHER_PLACES_SHARE = PropertyDescriptor.builder()
			.name("otherPlacesShare")
			.description("""
				Fraction of the other strengths added to the best strength.
				""")
			.type(nonNull(BigDecimal.class))
			.build();

		/** Fraction of a referenced entity's strength credited to the referring entity. */
		PropertyDescriptor REFERENCE_TARGET_FACTOR = PropertyDescriptor.builder()
			.name("referenceTargetFactor")
			.description("""
				Fraction of a referenced entity's strength credited to the referring entity.
				""")
			.type(nonNull(BigDecimal.class))
			.build();

		/** Searched fields and their effective weights in scoring order. */
		PropertyDescriptor PLACES = PropertyDescriptor.builder()
			.name("places")
			.description("""
				Searched fields and their effective weights in scoring order.
				""")
			.type(nonNullListRef(PolicyPlaceDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingTextPolicy")
			.description("Effective weights and the rules used to combine strengths.")
			.staticProperties(List.of(OTHER_PLACES_SHARE, REFERENCE_TARGET_FACTOR, PLACES))
			.build();
	}

	/** Effective weighting of a field searched by the ordering. */
	interface PolicyPlaceDescriptor {
		/** ID of the text source that identifies the place in the text-matching record. */
		PropertyDescriptor SOURCE = PropertyDescriptor.builder()
			.name("source")
			.description("""
				ID of the text source that identifies the place in the text-matching record.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Place ID within that source. Absent when the text-matching record has no ID for the place. */
		PropertyDescriptor PLACE = PropertyDescriptor.builder()
			.name("place")
			.description("""
				Place ID within that source. Absent when the text-matching record has no ID for the place.
				""")
			.type(nullable(Integer.class))
			.build();

		/** Reference through which the field was searched. Absent when the field was searched directly. */
		PropertyDescriptor THROUGH = PropertyDescriptor.builder()
			.name("through")
			.description("""
				Reference through which the field was searched. Absent when the field was searched directly.
				""")
			.type(nullable(String.class))
			.build();

		/** Kind of field searched. */
		PropertyDescriptor KIND = PropertyDescriptor.builder()
			.name("kind")
			.description("""
				Kind of field searched.
				""")
			.type(nonNull(FulltextFieldKind.class))
			.build();

		/** Name of the reference that owns the attribute. Absent for other kinds of fields. */
		PropertyDescriptor REFERENCE = PropertyDescriptor.builder()
			.name("reference")
			.description("""
				Name of the reference that owns the attribute. Absent for other kinds of fields.
				""")
			.type(nullable(String.class))
			.build();

		/** Name of the searched field. */
		PropertyDescriptor NAME = PropertyDescriptor.builder()
			.name("name")
			.description("""
				Name of the searched field.
				""")
			.type(nonNull(String.class))
			.build();

		/** Effective weight. Absent when there is no retained expansion or query override supplying it. */
		PropertyDescriptor WEIGHT = PropertyDescriptor.builder()
			.name("weight")
			.description("""
				Effective weight. Absent when there is no retained expansion or query override supplying it.
				""")
			.type(nullable(BigDecimal.class))
			.build();

		/** Whether the effective weight came from the query or the schema. */
		PropertyDescriptor WEIGHT_FROM = PropertyDescriptor.builder()
			.name("weightFrom")
			.description("""
				Whether the effective weight came from the query or the schema.
				""")
			.type(nonNull(WeightOrigin.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingPolicyPlace")
			.description("Effective weighting of a field searched by the ordering.")
			.staticProperties(List.of(SOURCE, PLACE, THROUGH, KIND, REFERENCE, NAME, WEIGHT, WEIGHT_FROM))
			.build();
	}

	/** Placement and available ordering details for a returned entity. */
	interface RankingEntityDescriptor {
		/** Primary key as returned in the query response. */
		PropertyDescriptor PRIMARY_KEY = PropertyDescriptor.builder()
			.name("primaryKey")
			.description("""
				Primary key as returned in the query response.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** One-based result position before page slicing. */
		PropertyDescriptor POSITION = PropertyDescriptor.builder()
			.name("position")
			.description("""
				One-based result position before page slicing.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** ID of the segment that placed the entity. Absent for a top-level placement. */
		PropertyDescriptor SEGMENT = PropertyDescriptor.builder()
			.name("segment")
			.description("""
				ID of the segment that placed the entity. Absent for a top-level placement.
				""")
			.type(nullable(Integer.class))
			.build();

		/** ID of the relevance ordering that placed the entity. Absent for placement by another kind of ordering. */
		PropertyDescriptor ORDERING = PropertyDescriptor.builder()
			.name("ordering")
			.description("""
				ID of the relevance ordering that placed the entity. Absent for placement by another kind of ordering.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * Position and value in an attribute ordering. Absent unless a natural entity attribute order placed the
		 * entity.
		 */
		PropertyDescriptor ATTRIBUTE = PropertyDescriptor.builder()
			.name("attribute")
			.description("""
				Position and value in an attribute ordering. Absent unless a natural entity attribute order placed the
				entity.
				""")
			.type(nullableRef(AttributePositionDescriptor.THIS))
			.build();

		/** Rank and score for a relevance ordering. Absent unless a relevance ordering placed the entity. */
		PropertyDescriptor TEXT = PropertyDescriptor.builder()
			.name("text")
			.description("""
				Rank and score for a relevance ordering. Absent unless a relevance ordering placed the entity.
				""")
			.type(nullableRef(TextRankDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingEntity")
			.description("Placement and available ordering details for a returned entity.")
			.staticProperties(List.of(PRIMARY_KEY, POSITION, SEGMENT, ORDERING, ATTRIBUTE, TEXT))
			.build();
	}

	/** Placement by natural order of an entity attribute. */
	interface AttributePositionDescriptor {
		/** Name of the ordered attribute. */
		PropertyDescriptor NAME = PropertyDescriptor.builder()
			.name("name")
			.description("""
				Name of the ordered attribute.
				""")
			.type(nonNull(String.class))
			.build();

		/** One-based position within the attribute ordering. */
		PropertyDescriptor POSITION = PropertyDescriptor.builder()
			.name("position")
			.description("""
				One-based position within the attribute ordering.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Stored comparison value in the format of its attribute type. Absent when unavailable. */
		PropertyDescriptor VALUE = PropertyDescriptor.builder()
			.name("value")
			.description("""
				Stored comparison value in the format of its attribute type. Absent when unavailable.
				""")
			.type(nullable(Any.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingAttributePosition")
			.description("Placement by natural order of an entity attribute.")
			.staticProperties(List.of(NAME, POSITION, VALUE))
			.build();
	}

	/** Rank and score in the relevance ordering that placed the entity. */
	interface TextRankDescriptor {
		/** One-based rank within the relevance ordering. */
		PropertyDescriptor RANK = PropertyDescriptor.builder()
			.name("rank")
			.description("""
				One-based rank within the relevance ordering.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Match quality compared before strength. */
		PropertyDescriptor QUALITY = PropertyDescriptor.builder()
			.name("quality")
			.description("""
				Match quality compared before strength.
				""")
			.type(nonNullRef(TextQualityDescriptor.THIS))
			.build();

		/** Match strength used to break quality ties. */
		PropertyDescriptor STRENGTH = PropertyDescriptor.builder()
			.name("strength")
			.description("""
				Match strength used to break quality ties.
				""")
			.type(nonNullRef(TextStrengthDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingTextRank")
			.description("Rank and score in the relevance ordering that placed the entity.")
			.staticProperties(List.of(RANK, QUALITY, STRENGTH))
			.build();
	}

	/** Match quality compared by matched words, typo distance and inexact words, in that order. */
	interface TextQualityDescriptor {
		/** Capped count of matchable units that matched. */
		PropertyDescriptor WORDS_MATCHED = PropertyDescriptor.builder()
			.name("wordsMatched")
			.description("""
				Capped count of matchable units that matched.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Number of matchable units requested. Absent when quality is available only for the whole source. */
		PropertyDescriptor WORDS_ASKED = PropertyDescriptor.builder()
			.name("wordsAsked")
			.description("""
				Number of matchable units requested. Absent when quality is available only for the whole source.
				""")
			.type(nullable(Integer.class))
			.build();

		/** Capped sum of typo distances. */
		PropertyDescriptor TYPO_DISTANCE = PropertyDescriptor.builder()
			.name("typoDistance")
			.description("""
				Capped sum of typo distances.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Number of words that matched inexactly. */
		PropertyDescriptor INEXACT_WORDS = PropertyDescriptor.builder()
			.name("inexactWords")
			.description("""
				Number of words that matched inexactly.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** IDs of the sources that supplied quality. The first source identifies any word IDs in this score. */
		PropertyDescriptor SOURCES = PropertyDescriptor.builder()
			.name("sources")
			.description("""
				IDs of the sources that supplied quality. The first source identifies any word IDs in this score.
				""")
			.type(nonNull(Integer[].class))
			.build();

		/** Matches for retained query words. Empty when quality is available only for the whole source. */
		PropertyDescriptor WORDS = PropertyDescriptor.builder()
			.name("words")
			.description("""
				Matches for retained query words. Empty when quality is available only for the whole source.
				""")
			.type(nonNullListRef(WordMatchDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingTextQuality")
			.description("Match quality compared by matched words, typo distance and inexact words, in that order.")
			.staticProperties(List.of(WORDS_MATCHED, WORDS_ASKED, TYPO_DISTANCE, INEXACT_WORDS, SOURCES, WORDS))
			.build();
	}

	/** How a retained query word matched the entity. */
	interface WordMatchDescriptor {
		/** Word ID in the text-matching record of the first enclosing source. */
		PropertyDescriptor WORD = PropertyDescriptor.builder()
			.name("word")
			.description("""
				Word ID in the text-matching record of the first enclosing source.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Original query word. */
		PropertyDescriptor TEXT = PropertyDescriptor.builder()
			.name("text")
			.description("""
				Original query word.
				""")
			.type(nonNull(String.class))
			.build();

		/** Best match kind. Absent when the word had no hit. */
		PropertyDescriptor KIND = PropertyDescriptor.builder()
			.name("kind")
			.description("""
				Best match kind. Absent when the word had no hit.
				""")
			.type(nullable(FulltextTermExactness.class))
			.build();

		/** Distance for the best match kind. Absent when the word had no hit. */
		PropertyDescriptor DISTANCE = PropertyDescriptor.builder()
			.name("distance")
			.description("""
				Distance for the best match kind. Absent when the word had no hit.
				""")
			.type(nullable(Integer.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingWordMatch")
			.description("How a retained query word matched the entity.")
			.staticProperties(List.of(WORD, TEXT, KIND, DISTANCE))
			.build();
	}

	/** Strength used to break quality ties, with the contributions used to compute it. */
	interface TextStrengthDescriptor {
		/** Final strength in points after applying the scoring policy and cap. */
		PropertyDescriptor TOTAL = PropertyDescriptor.builder()
			.name("total")
			.description("""
				Final strength in points after applying the scoring policy and cap.
				""")
			.type(nonNull(BigDecimal.class))
			.build();

		/** Greatest strength among the scoring sources. */
		PropertyDescriptor BEST = PropertyDescriptor.builder()
			.name("best")
			.description("""
				Greatest strength among the scoring sources.
				""")
			.type(nonNull(BigDecimal.class))
			.build();

		/** Sum of the other strengths before applying their share. */
		PropertyDescriptor OTHERS = PropertyDescriptor.builder()
			.name("others")
			.description("""
				Sum of the other strengths before applying their share.
				""")
			.type(nonNull(BigDecimal.class))
			.build();

		/** Strength contributions in scoring order. */
		PropertyDescriptor SOURCES = PropertyDescriptor.builder()
			.name("sources")
			.description("""
				Strength contributions in scoring order.
				""")
			.type(nonNullListRef(SourceStrengthDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingTextStrength")
			.description("Strength used to break quality ties, with the contributions used to compute it.")
			.staticProperties(List.of(TOTAL, BEST, OTHERS, SOURCES))
			.build();
	}

	/** Strength contribution from one independently scored group of text sources. */
	interface SourceStrengthDescriptor {
		/** IDs of the text sources in this contribution. The first identifies any place and word IDs here. */
		PropertyDescriptor SOURCES = PropertyDescriptor.builder()
			.name("sources")
			.description("""
				IDs of the text sources in this contribution. The first identifies any place and word IDs here.
				""")
			.type(nonNull(Integer[].class))
			.build();

		/** Strength in points credited to this contribution. */
		PropertyDescriptor STRENGTH = PropertyDescriptor.builder()
			.name("strength")
			.description("""
				Strength in points credited to this contribution.
				""")
			.type(nonNull(BigDecimal.class))
			.build();

		/** Whether this contribution supplied the best strength. */
		PropertyDescriptor BEST = PropertyDescriptor.builder()
			.name("best")
			.description("""
				Whether this contribution supplied the best strength.
				""")
			.type(nonNull(Boolean.class))
			.build();

		/**
		 * Target strength before applying the reference target factor. Absent for strength without a reference mapping.
		 */
		PropertyDescriptor BEFORE_REFERENCE_FACTOR = PropertyDescriptor.builder()
			.name("beforeReferenceFactor")
			.description("""
				Target strength before applying the reference target factor. Absent for strength without a reference
				mapping.
				""")
			.type(nullable(BigDecimal.class))
			.build();

		/** Whether the source scored but no matching reference row contributed that score. */
		PropertyDescriptor MASKED_OUT = PropertyDescriptor.builder()
			.name("maskedOut")
			.description("""
				Whether the source scored but no matching reference row contributed that score.
				""")
			.type(nonNull(Boolean.class))
			.build();

		/** Contributing places. Empty when strength is available only for the whole source. */
		PropertyDescriptor PLACES = PropertyDescriptor.builder()
			.name("places")
			.description("""
				Contributing places. Empty when strength is available only for the whole source.
				""")
			.type(nonNullListRef(PlaceStrengthDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingSourceStrength")
			.description("Strength contribution from one independently scored group of text sources.")
			.staticProperties(List.of(SOURCES, STRENGTH, BEST, BEFORE_REFERENCE_FACTOR, MASKED_OUT, PLACES))
			.build();
	}

	/** Strength and matched terms at one searched place. */
	interface PlaceStrengthDescriptor {
		/**
		 * Place ID in the text-matching record of the first enclosing source. Absent when that record has no place ID.
		 */
		PropertyDescriptor PLACE = PropertyDescriptor.builder()
			.name("place")
			.description("""
				Place ID in the text-matching record of the first enclosing source. Absent when that record has no place
				ID.
				""")
			.type(nullable(Integer.class))
			.build();

		/** Sum of winning posting impacts before applying the place weight. */
		PropertyDescriptor RAW = PropertyDescriptor.builder()
			.name("raw")
			.description("""
				Sum of winning posting impacts before applying the place weight.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Effective place weight. Absent when the weight is unavailable. */
		PropertyDescriptor WEIGHT = PropertyDescriptor.builder()
			.name("weight")
			.description("""
				Effective place weight. Absent when the weight is unavailable.
				""")
			.type(nullable(BigDecimal.class))
			.build();

		/** Weighted strength in points after applying the place cap. */
		PropertyDescriptor UNITS = PropertyDescriptor.builder()
			.name("units")
			.description("""
				Weighted strength in points after applying the place cap.
				""")
			.type(nonNull(BigDecimal.class))
			.build();

		/** Whether the weighted strength exceeded the place cap. */
		PropertyDescriptor SATURATED = PropertyDescriptor.builder()
			.name("saturated")
			.description("""
				Whether the weighted strength exceeded the place cap.
				""")
			.type(nonNull(Boolean.class))
			.build();

		/** Matched terms in query word and expansion order. */
		PropertyDescriptor TERMS = PropertyDescriptor.builder()
			.name("terms")
			.description("""
				Matched terms in query word and expansion order.
				""")
			.type(nonNullListRef(PlaceTermDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingPlaceStrength")
			.description("Strength and matched terms at one searched place.")
			.staticProperties(List.of(PLACE, RAW, WEIGHT, UNITS, SATURATED, TERMS))
			.build();
	}

	/** An indexed term that matched a retained query word at this place. */
	interface PlaceTermDescriptor {
		/** Word ID in the text-matching record of the first enclosing source. */
		PropertyDescriptor WORD = PropertyDescriptor.builder()
			.name("word")
			.description("""
				Word ID in the text-matching record of the first enclosing source.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Matched indexed term. */
		PropertyDescriptor TERM = PropertyDescriptor.builder()
			.name("term")
			.description("""
				Matched indexed term.
				""")
			.type(nonNull(String.class))
			.build();

		/** Raw posting impact used to select the winning term. */
		PropertyDescriptor IMPACT = PropertyDescriptor.builder()
			.name("impact")
			.description("""
				Raw posting impact used to select the winning term.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Whether this term supplied the word impact at this place. */
		PropertyDescriptor WINNER = PropertyDescriptor.builder()
			.name("winner")
			.description("""
				Whether this term supplied the word impact at this place.
				""")
			.type(nonNull(Boolean.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextRankingPlaceTerm")
			.description("An indexed term that matched a retained query word at this place.")
			.staticProperties(List.of(WORD, TERM, IMPACT, WINNER))
			.build();
	}
}
