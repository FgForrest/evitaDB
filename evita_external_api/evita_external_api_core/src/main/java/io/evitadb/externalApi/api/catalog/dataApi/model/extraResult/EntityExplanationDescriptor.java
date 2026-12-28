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

import io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.dataType.Scope;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

import java.math.BigDecimal;
import java.util.List;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nonNullListRef;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nonNullRef;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nullableRef;

/** What happened to the entities whose primary keys the query named. */
public interface EntityExplanationDescriptor {
	/**
	 * Explanations in ascending primary-key order.
	 */
	PropertyDescriptor ENTITIES = PropertyDescriptor.builder()
		.name("entities")
		.description("""
			Explanations in ascending primary-key order.
			""")
		.type(nonNullListRef(ExplainedEntityDescriptor.THIS))
		.build();

	/** Published object type. */
	ObjectDescriptor THIS = ObjectDescriptor.builder()
		.name("EntityExplanation")
		.description("What happened to the entities whose primary keys the query named.")
		.staticProperties(List.of(ENTITIES))
		.build();

	/** Outcome of the query for one requested primary key. */
	interface ExplainedEntityDescriptor {
		/**
		 * Primary key named in the request.
		 */
		PropertyDescriptor PRIMARY_KEY = PropertyDescriptor.builder()
			.name("primaryKey")
			.description("""
				Primary key named in the request.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Outcome of the existence, locale, filter and page checks.
		 */
		PropertyDescriptor STATE = PropertyDescriptor.builder()
			.name("state")
			.description("""
				Outcome of the existence, locale, filter and page checks.
				""")
			.type(nonNull(EntityState.class))
			.build();

		/**
		 * Scope in which the entity exists.
		 */
		PropertyDescriptor SCOPE = PropertyDescriptor.builder()
			.name("scope")
			.description("""
				Scope in which the entity exists. Null when the key is absent.
				""")
			.type(nullable(Scope.class))
			.build();

		/**
		 * One-based position in the full result.
		 */
		PropertyDescriptor POSITION = PropertyDescriptor.builder()
			.name("position")
			.description("""
				One-based position in the full result. Null when the key is outside the returned page.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * Filter constraints that excluded this key, in filter order. Empty when none were identified.
		 */
		PropertyDescriptor EXCLUDED_BY = PropertyDescriptor.builder()
			.name("excludedBy")
			.description("""
				Filter constraints that excluded this key, in filter order. Empty when none were identified.
				""")
			.type(nonNullListRef(ExcludingConstraintDescriptor.THIS))
			.build();

		/**
		 * Numbered segment that took the off-page key.
		 */
		PropertyDescriptor TAKEN_BY = PropertyDescriptor.builder()
			.name("takenBy")
			.description("""
				Numbered segment that took the off-page key. Null when no numbered segment took it.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * Reasons preceding segments left the off-page key behind, in segment order.
		 */
		PropertyDescriptor NOT_TAKEN_BY = PropertyDescriptor.builder()
			.name("notTakenBy")
			.description("""
				Reasons preceding segments left the off-page key behind, in segment order.
				""")
			.type(nonNullListRef(NotTakenByDescriptor.THIS))
			.build();

		/**
		 * Evidence from the planned relevance orderings for an off-page key, in ordering ID order.
		 */
		PropertyDescriptor ORDERINGS = PropertyDescriptor.builder()
			.name("orderings")
			.description("""
				Evidence from the planned relevance orderings for an off-page key, in ordering ID order.
				""")
			.type(nonNullListRef(OrderingRankDescriptor.THIS))
			.build();

		/**
		 * Evidence from individual text searches, in source ID order.
		 */
		PropertyDescriptor TEXT_SOURCES = PropertyDescriptor.builder()
			.name("textSources")
			.description("""
				Evidence from individual text searches, in source ID order.
				""")
			.type(nonNullListRef(TextSourceDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationExplainedEntity")
			.description("Outcome of the query for one requested primary key.")
			.staticProperties(List.of(
				PRIMARY_KEY, STATE, SCOPE, POSITION, EXCLUDED_BY, TAKEN_BY, NOT_TAKEN_BY, ORDERINGS, TEXT_SOURCES
			))
			.build();
	}

	/** Evidence from one text search for the entity. */
	interface TextSourceDescriptor {
		/**
		 * Zero-based ID of the text search in the query.
		 */
		PropertyDescriptor SOURCE = PropertyDescriptor.builder()
			.name("source")
			.description("""
				Zero-based ID of the text search in the query.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Path of the text search in the filter.
		 */
		PropertyDescriptor PATH = PropertyDescriptor.builder()
			.name("path")
			.description("""
				Path of the text search in the filter.
				""")
			.type(nonNull(String.class))
			.build();

		/**
		 * Original search text.
		 */
		PropertyDescriptor TEXT = PropertyDescriptor.builder()
			.name("text")
			.description("""
				Original search text.
				""")
			.type(nonNull(String.class))
			.build();

		/**
		 * Outcome of the text search for this key.
		 */
		PropertyDescriptor STATUS = PropertyDescriptor.builder()
			.name("status")
			.description("""
				Outcome of the text search for this key.
				""")
			.type(nonNull(TextSourceStatus.class))
			.build();

		/**
		 * Reason the search matches nothing.
		 */
		PropertyDescriptor EMPTY_REASON = PropertyDescriptor.builder()
			.name("emptyReason")
			.description("""
				Reason the search matches nothing. Null when no such reason is available.
				""")
			.type(nullable(EmptyReason.class))
			.build();

		/**
		 * Retained query words in their original order. Empty when word details are unavailable.
		 */
		PropertyDescriptor WORDS = PropertyDescriptor.builder()
			.name("words")
			.description("""
				Retained query words in their original order. Empty when word details are unavailable.
				""")
			.type(nonNullListRef(SourceWordDescriptor.THIS))
			.build();

		/**
		 * Fields whose indexed text no longer matches the field's current index configuration (analysis chain or
		 * field-length pivot) and is therefore skipped until it is rebuilt.
		 */
		PropertyDescriptor OUTDATED_PLACES = PropertyDescriptor.builder()
			.name("outdatedPlaces")
			.description("""
				Fields whose indexed text no longer matches the field's current index configuration (analysis chain
				or field-length pivot). The search skips them until their text is rebuilt.
				""")
			.type(nonNullListRef(TextPlaceDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationTextSource")
			.description("Evidence from one text search for the entity.")
			.staticProperties(List.of(SOURCE, PATH, TEXT, STATUS, EMPTY_REASON, WORDS, OUTDATED_PLACES))
			.build();
	}

	/** Best retained match or evidence for a missing query word. */
	interface SourceWordDescriptor {
		/**
		 * Zero-based position of the word in the original search text.
		 */
		PropertyDescriptor WORD = PropertyDescriptor.builder()
			.name("word")
			.description("""
				Zero-based position of the word in the original search text.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Word from the original split of the search text.
		 */
		PropertyDescriptor TEXT = PropertyDescriptor.builder()
			.name("text")
			.description("""
				Word from the original split of the search text.
				""")
			.type(nonNull(String.class))
			.build();

		/**
		 * Best retained matching class.
		 */
		PropertyDescriptor MATCHED_AS = PropertyDescriptor.builder()
			.name("matchedAs")
			.description("""
				Best retained matching class. Null when the word misses the key.
				""")
			.type(nullable(FulltextTermExactness.class))
			.build();

		/**
		 * Expansions removed from the search that would have matched this key.
		 */
		PropertyDescriptor WOULD_HAVE_MATCHED = PropertyDescriptor.builder()
			.name("wouldHaveMatched")
			.description("""
				Expansions removed from the search that would have matched this key.
				""")
			.type(nonNullListRef(CutTermDescriptor.THIS))
			.build();

		/**
		 * Indexed terms for a missing word, with the entity's own fields first.
		 */
		PropertyDescriptor STORED_TEXT = PropertyDescriptor.builder()
			.name("storedText")
			.description("""
				Indexed terms for a missing word, with the entity's own fields first.
				""")
			.type(nonNullListRef(PlaceTextDescriptor.THIS))
			.build();

		/**
		 * Counts of referenced entities excluded from the missing-word comparison by the target cap.
		 */
		PropertyDescriptor OMITTED_TARGETS = PropertyDescriptor.builder()
			.name("omittedTargets")
			.description("""
				Counts of referenced entities excluded from the missing-word comparison by the target cap.
				""")
			.type(nonNullListRef(OmittedTargetsDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationSourceWord")
			.description("Best retained match or evidence for a missing query word.")
			.staticProperties(List.of(
				WORD, TEXT, MATCHED_AS, WOULD_HAVE_MATCHED, STORED_TEXT, OMITTED_TARGETS
			))
			.build();
	}

	/** Indexed terms from one searched field, ordered by proximity to the missing query word. */
	interface PlaceTextDescriptor {
		/**
		 * Field that supplied the indexed terms.
		 */
		PropertyDescriptor PLACE = PropertyDescriptor.builder()
			.name("place")
			.description("""
				Field that supplied the indexed terms.
				""")
			.type(nonNullRef(TextPlaceDescriptor.THIS))
			.build();

		/**
		 * Primary key of the referenced entity whose text was included.
		 */
		PropertyDescriptor TARGET = PropertyDescriptor.builder()
			.name("target")
			.description("""
				Primary key of the referenced entity whose text was included. Null for the explained entity's own
				text.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * Indexed terms displayed in comparison order.
		 */
		PropertyDescriptor TERMS = PropertyDescriptor.builder()
			.name("terms")
			.description("""
				Indexed terms displayed in comparison order.
				""")
			.type(nonNull(String[].class))
			.build();

		/**
		 * Number of additional distinct terms beyond the display limit.
		 */
		PropertyDescriptor OMITTED_TERMS = PropertyDescriptor.builder()
			.name("omittedTerms")
			.description("""
				Number of additional distinct terms beyond the display limit.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationPlaceText")
			.description("Indexed terms from one searched field, ordered by proximity to the missing query word.")
			.staticProperties(List.of(PLACE, TARGET, TERMS, OMITTED_TERMS))
			.build();
	}

	/** Count of referenced entities beyond the per-key and per-reference comparison cap. */
	interface OmittedTargetsDescriptor {
		/**
		 * Reference through which the omitted targets contribute text.
		 */
		PropertyDescriptor REFERENCE = PropertyDescriptor.builder()
			.name("reference")
			.description("""
				Reference through which the omitted targets contribute text.
				""")
			.type(nonNull(String.class))
			.build();

		/**
		 * Number of omitted targets that hold indexed text in the fields compared by this search.
		 */
		PropertyDescriptor COUNT = PropertyDescriptor.builder()
			.name("count")
			.description("""
				Number of omitted targets that hold indexed text in the fields compared by this search.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationOmittedTargets")
			.description("Count of referenced entities beyond the per-key and per-reference comparison cap.")
			.staticProperties(List.of(REFERENCE, COUNT))
			.build();
	}

	/** An expansion removed from the search that would have matched the entity. */
	interface CutTermDescriptor {
		/**
		 * Zero for the original word, or the one-based number of its split part.
		 */
		PropertyDescriptor PART = PropertyDescriptor.builder()
			.name("part")
			.description("""
				Zero for the original word, or the one-based number of its split part.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Indexed term removed from the search.
		 */
		PropertyDescriptor TERM = PropertyDescriptor.builder()
			.name("term")
			.description("""
				Indexed term removed from the search.
				""")
			.type(nonNull(String.class))
			.build();

		/**
		 * Matching class of the expansion.
		 */
		PropertyDescriptor KIND = PropertyDescriptor.builder()
			.name("kind")
			.description("""
				Matching class of the expansion.
				""")
			.type(nonNull(FulltextTermExactness.class))
			.build();

		/**
		 * Edit distance of the expansion.
		 */
		PropertyDescriptor DISTANCE = PropertyDescriptor.builder()
			.name("distance")
			.description("""
				Edit distance of the expansion.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Reason the expansion was removed.
		 */
		PropertyDescriptor FATE = PropertyDescriptor.builder()
			.name("fate")
			.description("""
				Reason the expansion was removed.
				""")
			.type(nonNull(TermFate.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationCutTerm")
			.description("An expansion removed from the search that would have matched the entity.")
			.staticProperties(List.of(PART, TERM, KIND, DISTANCE, FATE))
			.build();
	}

	/** A field that holds indexed text used by a search. */
	interface TextPlaceDescriptor {
		/**
		 * Kind of field that holds the indexed text.
		 */
		PropertyDescriptor KIND = PropertyDescriptor.builder()
			.name("kind")
			.description("""
				Kind of field that holds the indexed text.
				""")
			.type(nonNull(FulltextFieldKind.class))
			.build();

		/**
		 * Reference that owns the indexed reference attribute.
		 */
		PropertyDescriptor REFERENCE = PropertyDescriptor.builder()
			.name("reference")
			.description("""
				Reference that owns the indexed reference attribute. Null for attributes and associated data.
				""")
			.type(nullable(String.class))
			.build();

		/**
		 * Name of the indexed field.
		 */
		PropertyDescriptor NAME = PropertyDescriptor.builder()
			.name("name")
			.description("""
				Name of the indexed field.
				""")
			.type(nonNull(String.class))
			.build();

		/**
		 * Reference through which the target field contributes text.
		 */
		PropertyDescriptor COMPOSED_THROUGH = PropertyDescriptor.builder()
			.name("composedThrough")
			.description("""
				Reference through which the target field contributes text. Null for the explained entity's own text.
				""")
			.type(nullable(String.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationTextPlace")
			.description("A field that holds indexed text used by a search.")
			.staticProperties(List.of(KIND, REFERENCE, NAME, COMPOSED_THROUGH))
			.build();
	}

	/** Why a numbered segment left an off-page key behind. */
	interface NotTakenByDescriptor {
		/**
		 * Zero-based ID of the segment.
		 */
		PropertyDescriptor SEGMENT = PropertyDescriptor.builder()
			.name("segment")
			.description("""
				Zero-based ID of the segment.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * First applicable reason the segment did not take the key.
		 */
		PropertyDescriptor REASON = PropertyDescriptor.builder()
			.name("reason")
			.description("""
				First applicable reason the segment did not take the key.
				""")
			.type(nonNull(NotTakenReason.class))
			.build();

		/**
		 * Whether the segment could sort the key.
		 */
		PropertyDescriptor SORTABLE = PropertyDescriptor.builder()
			.name("sortable")
			.description("""
				Whether the segment could sort the key. Null when execution did not establish this.
				""")
			.type(nullable(Boolean.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationNotTakenBy")
			.description("Why a numbered segment left an off-page key behind.")
			.staticProperties(List.of(SEGMENT, REASON, SORTABLE))
			.build();
	}

	/** Evidence from one relevance ordering for an off-page key. */
	interface OrderingRankDescriptor {
		/**
		 * Zero-based ID of the relevance ordering.
		 */
		PropertyDescriptor ORDERING = PropertyDescriptor.builder()
			.name("ordering")
			.description("""
				Zero-based ID of the relevance ordering.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Zero-based ID of the enclosing segment.
		 */
		PropertyDescriptor SEGMENT = PropertyDescriptor.builder()
			.name("segment")
			.description("""
				Zero-based ID of the enclosing segment. Null for a top-level relevance ordering.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * Outcome of the ordering in this execution.
		 */
		PropertyDescriptor STATUS = PropertyDescriptor.builder()
			.name("status")
			.description("""
				Outcome of the ordering in this execution.
				""")
			.type(nonNull(OrderingStatus.class))
			.build();

		/**
		 * Whether the key was in the ordering's input.
		 */
		PropertyDescriptor RECEIVED = PropertyDescriptor.builder()
			.name("received")
			.description("""
				Whether the key was in the ordering's input.
				""")
			.type(nonNull(Boolean.class))
			.build();

		/**
		 * Whether the key was in scope for scoring.
		 */
		PropertyDescriptor CANDIDATE = PropertyDescriptor.builder()
			.name("candidate")
			.description("""
				Whether the key was in scope for scoring.
				""")
			.type(nonNull(Boolean.class))
			.build();

		/**
		 * Whether the ordering left the key in its remainder for later orderings.
		 */
		PropertyDescriptor HANDED_ON = PropertyDescriptor.builder()
			.name("handedOn")
			.description("""
				Whether the ordering left the key in its remainder for later orderings.
				""")
			.type(nonNull(Boolean.class))
			.build();

		/**
		 * One-based rank among the ordering's nonzero candidates.
		 */
		PropertyDescriptor RANK = PropertyDescriptor.builder()
			.name("rank")
			.description("""
				One-based rank among the ordering's nonzero candidates. Null when the key did not rank.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * One-based position in the full result.
		 */
		PropertyDescriptor POSITION = PropertyDescriptor.builder()
			.name("position")
			.description("""
				One-based position in the full result. Null unless this ordering placed the key before the page.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * Relevance score for this key.
		 */
		PropertyDescriptor SCORE = PropertyDescriptor.builder()
			.name("score")
			.description("""
				Relevance score for this key. Null when the key did not rank.
				""")
			.type(nullableRef(TextScoreDescriptor.THIS))
			.build();

		/**
		 * ID of the earlier segment that took this key.
		 */
		PropertyDescriptor TAKEN_BY = PropertyDescriptor.builder()
			.name("takenBy")
			.description("""
				ID of the earlier segment that took this key. Null when no such segment is known to this ordering.
				""")
			.type(nullable(Integer.class))
			.build();

		/**
		 * Last entity this ordering placed on the page.
		 */
		PropertyDescriptor LAST_ON_PAGE = PropertyDescriptor.builder()
			.name("lastOnPage")
			.description("""
				Last entity this ordering placed on the page. Null when no comparison is available for this key.
				""")
			.type(nullableRef(LastOnPageDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationOrderingRank")
			.description("Evidence from one relevance ordering for an off-page key.")
			.staticProperties(List.of(
				ORDERING, SEGMENT, STATUS, RECEIVED, CANDIDATE, HANDED_ON, RANK, POSITION, SCORE, TAKEN_BY,
				LAST_ON_PAGE
			))
			.build();
	}

	/** Quality and strength used by the relevance ordering. */
	interface TextScoreDescriptor {
		/**
		 * Count of matched search units, capped at the scoring limit.
		 */
		PropertyDescriptor WORDS_MATCHED = PropertyDescriptor.builder()
			.name("wordsMatched")
			.description("""
				Count of matched search units, capped at the scoring limit.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Sum of edit distances across matches, capped at the scoring limit.
		 */
		PropertyDescriptor TYPO_DISTANCE = PropertyDescriptor.builder()
			.name("typoDistance")
			.description("""
				Sum of edit distances across matches, capped at the scoring limit.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Number of inexact word matches.
		 */
		PropertyDescriptor INEXACT_WORDS = PropertyDescriptor.builder()
			.name("inexactWords")
			.description("""
				Number of inexact word matches.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Combined strength in points, expressed as an exact decimal.
		 */
		PropertyDescriptor STRENGTH = PropertyDescriptor.builder()
			.name("strength")
			.description("""
				Combined strength in points, expressed as an exact decimal.
				""")
			.type(nonNull(BigDecimal.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationTextScore")
			.description("Quality and strength used by the relevance ordering.")
			.staticProperties(List.of(WORDS_MATCHED, TYPO_DISTANCE, INEXACT_WORDS, STRENGTH))
			.build();
	}

	/** Last entity placed on the page by this relevance ordering. */
	interface LastOnPageDescriptor {
		/**
		 * Primary key of the on-page entity.
		 */
		PropertyDescriptor PRIMARY_KEY = PropertyDescriptor.builder()
			.name("primaryKey")
			.description("""
				Primary key of the on-page entity.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * One-based rank within this ordering.
		 */
		PropertyDescriptor RANK = PropertyDescriptor.builder()
			.name("rank")
			.description("""
				One-based rank within this ordering.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * One-based position in the full result.
		 */
		PropertyDescriptor POSITION = PropertyDescriptor.builder()
			.name("position")
			.description("""
				One-based position in the full result.
				""")
			.type(nonNull(Integer.class))
			.build();

		/**
		 * Relevance score of the on-page entity.
		 */
		PropertyDescriptor SCORE = PropertyDescriptor.builder()
			.name("score")
			.description("""
				Relevance score of the on-page entity.
				""")
			.type(nonNullRef(TextScoreDescriptor.THIS))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationLastOnPage")
			.description("Last entity placed on the page by this relevance ordering.")
			.staticProperties(List.of(PRIMARY_KEY, RANK, POSITION, SCORE))
			.build();
	}

	/** Filter constraint that excluded the key, or the matching argument of a failing negation. */
	interface ExcludingConstraintDescriptor {
		/**
		 * Path from the filter root, with ordinals for siblings of the same name.
		 */
		PropertyDescriptor PATH = PropertyDescriptor.builder()
			.name("path")
			.description("""
				Path from the filter root, with ordinals for siblings of the same name.
				""")
			.type(nonNull(String.class))
			.build();

		/**
		 * EvitaQL text of the constraint at this path.
		 */
		PropertyDescriptor CONSTRAINT = PropertyDescriptor.builder()
			.name("constraint")
			.description("""
				EvitaQL text of the constraint at this path.
				""")
			.type(nonNull(String.class))
			.build();

		/** Published object type. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("EntityExplanationExcludingConstraint")
			.description("Filter constraint that excluded the key, or the matching argument of a failing negation.")
			.staticProperties(List.of(PATH, CONSTRAINT))
			.build();
	}
}
