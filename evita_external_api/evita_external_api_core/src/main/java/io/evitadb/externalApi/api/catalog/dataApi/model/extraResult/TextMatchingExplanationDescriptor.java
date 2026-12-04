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
import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.*;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.dataType.Scope;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

import java.util.List;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nonNullListRef;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nullableRef;

/** How the executed query prepared the text searches in its main filter. */
public interface TextMatchingExplanationDescriptor {

	/** Searches ordered by source and then by scope declaration order. */
	PropertyDescriptor SEARCHES = PropertyDescriptor.builder()
		.name("searches")
		.description("""
			Searches ordered by source and then by scope declaration order. Each occurrence has one entry per owner
			scope, or one entry without a scope if index selection proved the query empty or the plan did not translate
			it. Empty when no text was searched.
			""")
		.type(nonNullListRef(TextSearchDescriptor.THIS))
		.build();

	/** Published `TextMatchingExplanation` object. */
	ObjectDescriptor THIS = ObjectDescriptor.builder()
		.name("TextMatchingExplanation")
		.description("How the executed query prepared the text searches in its main filter.")
		.staticProperties(List.of(SEARCHES))
		.build();

	/**
	 * One text search occurrence in an owner scope, or a single scopeless entry when index selection proved the query
	 * empty or the plan did not translate it.
	 */
	interface TextSearchDescriptor {

		/** Zero-based occurrence ID in filter order. */
		PropertyDescriptor SOURCE = PropertyDescriptor.builder()
			.name("source")
			.description("Zero-based occurrence ID in filter order. Searches for the same occurrence share it.")
			.type(nonNull(Integer.class))
			.build();

		/** Constraint names from the filter root to the occurrence, separated by ` › `. */
		PropertyDescriptor PATH = PropertyDescriptor.builder()
			.name("path")
			.description("""
				Constraint names from the filter root to the occurrence, separated by ` › `. Repeated sibling names
				include their zero-based index as `[n]`.
				""")
			.type(nonNull(String.class))
			.build();

		/** Original text supplied to the search. */
		PropertyDescriptor TEXT = PropertyDescriptor.builder()
			.name("text")
			.description("Original text supplied to the search.")
			.type(nonNull(String.class))
			.build();

		/** Main query locale as a BCP 47 language tag, shared by every search. */
		PropertyDescriptor LOCALE = PropertyDescriptor.builder()
			.name("locale")
			.description("""
				Main query locale as a BCP 47 language tag, shared by every search.
				Absent when the query has no locale.
				""")
			.type(nullable(String.class))
			.build();

		/** Owner scope being prepared. */
		PropertyDescriptor SCOPE = PropertyDescriptor.builder()
			.name("scope")
			.description("""
				Owner scope being prepared. Absent for the single entry of a `NO_DATA` or `NOT_TRANSLATED` occurrence.
				""")
			.type(nullable(Scope.class))
			.build();

		/** Whether an odd number of `not` constraints enclose the occurrence. */
		PropertyDescriptor NEGATED = PropertyDescriptor.builder()
			.name("negated")
			.description("""
				Whether an odd number of `not` constraints enclose the occurrence. Own text can still score under
				negation. Text under odd negation inside a reference filter gives owners no positive row score.
				""")
			.type(nonNull(Boolean.class))
			.build();

		/** State reached while preparing this occurrence. */
		PropertyDescriptor OUTCOME = PropertyDescriptor.builder()
			.name("outcome")
			.description("State reached while preparing this occurrence.")
			.type(nonNull(SearchOutcome.class))
			.build();

		/** Reason for `MATCHES_NOTHING`, including exits before preparation. */
		PropertyDescriptor EMPTY_REASON = PropertyDescriptor.builder()
			.name("emptyReason")
			.description("""
				Reason for `MATCHES_NOTHING`, including exits before preparation. Absent for other outcomes.
				""")
			.type(nullable(EmptyReason.class))
			.build();

		/** Details of the search preparation. */
		PropertyDescriptor PREPARATION = PropertyDescriptor.builder()
			.name("preparation")
			.description("""
				Search preparation details. Absent when no detail was recorded, including exits before preparation
				and outcomes `NOT_TRANSLATED`, `NO_DATA` and `DETAIL_UNAVAILABLE`.
				""")
			.type(nullableRef(SearchPreparationDescriptor.THIS))
			.build();

		/** Published `TextMatchingTextSearch` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingTextSearch")
			.description("""
				One text search occurrence in an owner scope, or a single scopeless entry when index selection proved
				the query empty or the plan did not translate it.
				""")
			.staticProperties(List.of(SOURCE, PATH, TEXT, LOCALE, SCOPE, NEGATED, OUTCOME, EMPTY_REASON, PREPARATION))
			.build();
	}

	/** Execution groups, field views, word analysis and retention work recorded for one search. */
	interface SearchPreparationDescriptor {

		/** Execution groups in preparation order. */
		PropertyDescriptor GROUPS = PropertyDescriptor.builder()
			.name("groups")
			.description("Execution groups in preparation order.")
			.type(nonNullListRef(SearchGroupDescriptor.THIS))
			.build();

		/** Searched and skipped field views in group and field order. */
		PropertyDescriptor PLACES = PropertyDescriptor.builder()
			.name("places")
			.description("Searched and skipped field views in group and field order.")
			.type(nonNullListRef(SearchPlaceDescriptor.THIS))
			.build();

		/** Words in the original order of the shared split, including dropped words. */
		PropertyDescriptor WORDS = PropertyDescriptor.builder()
			.name("words")
			.description("Words in the original order of the shared split, including dropped words.")
			.type(nonNullListRef(QueryWordDescriptor.THIS))
			.build();

		/** Term retention passes in execution order. */
		PropertyDescriptor BUDGET = PropertyDescriptor.builder()
			.name("budget")
			.description("Term retention passes in execution order.")
			.type(nonNullListRef(BudgetPassDescriptor.THIS))
			.build();

		/** Published `TextMatchingSearchPreparation` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingSearchPreparation")
			.description("Execution groups, field views, word analysis and retention work recorded for one search.")
			.staticProperties(List.of(GROUPS, PLACES, WORDS, BUDGET))
			.build();
	}

	/**
	 * Places that share one expansion and cap per word. Each target scope of a composed reference is a separate
	 * execution source.
	 */
	interface SearchGroupDescriptor {

		/** Zero-based group ID within this search. */
		PropertyDescriptor GROUP = PropertyDescriptor.builder()
			.name("group")
			.description("Zero-based group ID within this search.")
			.type(nonNull(Integer.class))
			.build();

		/** Distinct analyzer names in field order. */
		PropertyDescriptor ANALYZERS = PropertyDescriptor.builder()
			.name("analyzers")
			.description("Distinct analyzer names in field order.")
			.type(nonNull(String[].class))
			.build();

		/** Name of the composing reference. */
		PropertyDescriptor THROUGH = PropertyDescriptor.builder()
			.name("through")
			.description("Name of the composing reference. Absent for a group searching the owner's fields.")
			.type(nullable(String.class))
			.build();

		/** Scope of the composing reference's target. */
		PropertyDescriptor TARGET_SCOPE = PropertyDescriptor.builder()
			.name("targetScope")
			.description("""
				Scope of the composing reference's target. Absent for a group searching the owner's fields.
				""")
			.type(nullable(Scope.class))
			.build();

		/** Published `TextMatchingSearchGroup` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingSearchGroup")
			.description("""
				Places that share one expansion and cap per word. Each target scope of a composed reference is a
				separate execution source.
				""")
			.staticProperties(List.of(GROUP, ANALYZERS, THROUGH, TARGET_SCOPE))
			.build();
	}

	/** One field view considered for the group's expansion. */
	interface SearchPlaceDescriptor {

		/** Zero-based place ID within the source occurrence. */
		PropertyDescriptor PLACE = PropertyDescriptor.builder()
			.name("place")
			.description("Zero-based place ID within the source occurrence. Views of the same logical place share it.")
			.type(nonNull(Integer.class))
			.build();

		/** Zero-based group ID within this search. */
		PropertyDescriptor GROUP = PropertyDescriptor.builder()
			.name("group")
			.description("Zero-based group ID within this search.")
			.type(nonNull(Integer.class))
			.build();

		/** Kind of entity data that holds the indexed text. */
		PropertyDescriptor KIND = PropertyDescriptor.builder()
			.name("kind")
			.description("Kind of entity data that holds the indexed text.")
			.type(nonNull(FulltextFieldKind.class))
			.build();

		/** Reference that owns the reference attribute. */
		PropertyDescriptor REFERENCE = PropertyDescriptor.builder()
			.name("reference")
			.description("Reference that owns the reference attribute. Absent for other kinds of fields.")
			.type(nullable(String.class))
			.build();

		/** Schema name of the searched or skipped field. */
		PropertyDescriptor NAME = PropertyDescriptor.builder()
			.name("name")
			.description("Schema name of the searched or skipped field.")
			.type(nonNull(String.class))
			.build();

		/** Reason this view was skipped. */
		PropertyDescriptor SKIPPED = PropertyDescriptor.builder()
			.name("skipped")
			.description("Reason this view was skipped. Absent when it was searched.")
			.type(nullable(SkipReason.class))
			.build();

		/** Published `TextMatchingSearchPlace` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingSearchPlace")
			.description("One field view considered for the group's expansion.")
			.staticProperties(List.of(PLACE, GROUP, KIND, REFERENCE, NAME, SKIPPED))
			.build();
	}

	/** One word of the shared split, including words dropped during preparation. */
	interface QueryWordDescriptor {

		/** Zero-based position in the shared split, counting dropped words. */
		PropertyDescriptor WORD = PropertyDescriptor.builder()
			.name("word")
			.description("Zero-based position in the shared split, counting dropped words.")
			.type(nonNull(Integer.class))
			.build();

		/** Original spelling in the NFC-normalized search text. */
		PropertyDescriptor TEXT = PropertyDescriptor.builder()
			.name("text")
			.description("Original spelling in the NFC-normalized search text.")
			.type(nonNull(String.class))
			.build();

		/** Inclusive UTF-16 offset in the NFC-normalized search text. */
		PropertyDescriptor START_OFFSET = PropertyDescriptor.builder()
			.name("startOffset")
			.description("Inclusive UTF-16 offset in the NFC-normalized search text.")
			.type(nonNull(Integer.class))
			.build();

		/** Exclusive UTF-16 offset in the NFC-normalized search text. */
		PropertyDescriptor END_OFFSET = PropertyDescriptor.builder()
			.name("endOffset")
			.description("Exclusive UTF-16 offset in the NFC-normalized search text.")
			.type(nonNull(Integer.class))
			.build();

		/** Whether the search applied its unfinished-word policy to this word. */
		PropertyDescriptor UNFINISHED = PropertyDescriptor.builder()
			.name("unfinished")
			.description("Whether the search applied its unfinished-word policy to this word.")
			.type(nonNull(Boolean.class))
			.build();

		/** Pieces of a split word in text order. */
		PropertyDescriptor PARTS = PropertyDescriptor.builder()
			.name("parts")
			.description("Pieces of a split word in text order.")
			.type(nonNullListRef(WordPartDescriptor.THIS))
			.build();

		/** Outcomes for groups with current places, in group order. */
		PropertyDescriptor GROUPS = PropertyDescriptor.builder()
			.name("groups")
			.description("Outcomes for groups with current places, in group order.")
			.type(nonNullListRef(WordInGroupDescriptor.THIS))
			.build();

		/** Published `TextMatchingQueryWord` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingQueryWord")
			.description("One word of the shared split, including words dropped during preparation.")
			.staticProperties(List.of(WORD, TEXT, START_OFFSET, END_OFFSET, UNFINISHED, PARTS, GROUPS))
			.build();
	}

	/** One piece of an original word that the analysis split. */
	interface WordPartDescriptor {

		/** Original spelling of the part in the NFC-normalized search text. */
		PropertyDescriptor TEXT = PropertyDescriptor.builder()
			.name("text")
			.description("Original spelling of the part in the NFC-normalized search text.")
			.type(nonNull(String.class))
			.build();

		/** Inclusive UTF-16 offset in the NFC-normalized search text. */
		PropertyDescriptor START_OFFSET = PropertyDescriptor.builder()
			.name("startOffset")
			.description("Inclusive UTF-16 offset in the NFC-normalized search text.")
			.type(nonNull(Integer.class))
			.build();

		/** Exclusive UTF-16 offset in the NFC-normalized search text. */
		PropertyDescriptor END_OFFSET = PropertyDescriptor.builder()
			.name("endOffset")
			.description("Exclusive UTF-16 offset in the NFC-normalized search text.")
			.type(nonNull(Integer.class))
			.build();

		/** Published `TextMatchingWordPart` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingWordPart")
			.description("One piece of an original word that the analysis split.")
			.staticProperties(List.of(TEXT, START_OFFSET, END_OFFSET))
			.build();
	}

	/** The original word and its parts as prepared in one group that had a current place. */
	interface WordInGroupDescriptor {

		/** Zero-based group ID within this search. */
		PropertyDescriptor GROUP = PropertyDescriptor.builder()
			.name("group")
			.description("Zero-based group ID within this search.")
			.type(nonNull(Integer.class))
			.build();

		/** Outcome of the original word at index zero, followed by the outcome of part k at index k. */
		PropertyDescriptor OUTCOMES = PropertyDescriptor.builder()
			.name("outcomes")
			.description("Outcome of the original word at index zero, followed by the outcome of part k at index k.")
			.type(nonNull(WordOutcome[].class))
			.build();

		/** Inputs to expansion in part order and then lane order. */
		PropertyDescriptor VARIANTS = PropertyDescriptor.builder()
			.name("variants")
			.description("Inputs to expansion in part order and then lane order.")
			.type(nonNullListRef(WordVariantDescriptor.THIS))
			.build();

		/** All exact rows followed by the listed inexact rows. */
		PropertyDescriptor EXPANSIONS = PropertyDescriptor.builder()
			.name("expansions")
			.description("""
				All exact rows followed by the listed inexact rows. Each row points to its witnessing input in
				`variants`.
				""")
			.type(nonNullListRef(TermExpansionDescriptor.THIS))
			.build();

		/** Counts of unlisted inexact rows by fate, in fate declaration order. */
		PropertyDescriptor OMITTED = PropertyDescriptor.builder()
			.name("omitted")
			.description("Counts of unlisted inexact rows by fate, in fate declaration order.")
			.type(nonNullListRef(OmittedTermsDescriptor.THIS))
			.build();

		/** Counts for the bounded expansion legs that ran, in part and leg order. */
		PropertyDescriptor CAP = PropertyDescriptor.builder()
			.name("cap")
			.description("Counts for the bounded expansion legs that ran, in part and leg order.")
			.type(nonNullListRef(CapOutcomeDescriptor.THIS))
			.build();

		/** Published `TextMatchingWordInGroup` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingWordInGroup")
			.description("The original word and its parts as prepared in one group that had a current place.")
			.staticProperties(List.of(GROUP, OUTCOMES, VARIANTS, EXPANSIONS, OMITTED, CAP))
			.build();
	}

	/** One query input to the expansion of a typed word or part. */
	interface WordVariantDescriptor {

		/** Zero for the original word or k for its kth part. */
		PropertyDescriptor PART = PropertyDescriptor.builder()
			.name("part")
			.description("Zero for the original word or k for its kth part.")
			.type(nonNull(Integer.class))
			.build();

		/** Analysis lane that supplied the input to expansion. */
		PropertyDescriptor LANE = PropertyDescriptor.builder()
			.name("lane")
			.description("Analysis lane that supplied the input to expansion.")
			.type(nonNull(VariantLane.class))
			.build();

		/** Query-side term passed to the expansion walk. */
		PropertyDescriptor TERM = PropertyDescriptor.builder()
			.name("term")
			.description("Query-side term passed to the expansion walk.")
			.type(nonNull(String.class))
			.build();

		/** How the input was produced. */
		PropertyDescriptor FROM = PropertyDescriptor.builder()
			.name("from")
			.description("How the input was produced. Absent when its origin is unavailable.")
			.type(nullable(FulltextVariantOrigin.class))
			.build();

		/** Whether a stem equals its normalized input. */
		PropertyDescriptor UNCHANGED = PropertyDescriptor.builder()
			.name("unchanged")
			.description("Whether a stem equals its normalized input. Absent when inapplicable or unavailable.")
			.type(nullable(Boolean.class))
			.build();

		/** Spellings recorded when a synonym was emitted. */
		PropertyDescriptor SYNONYM_SPELLINGS = PropertyDescriptor.builder()
			.name("synonymSpellings")
			.description("Spellings recorded when a synonym was emitted. Empty outside analyzed variants.")
			.type(nonNull(String[].class))
			.build();

		/** Published `TextMatchingWordVariant` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingWordVariant")
			.description("One query input to the expansion of a typed word or part.")
			.staticProperties(List.of(PART, LANE, TERM, FROM, UNCHANGED, SYNONYM_SPELLINGS))
			.build();
	}

	/** One expanded stem and its field views in a part of a word. */
	interface TermExpansionDescriptor {

		/** Zero for the original word or k for its kth part. */
		PropertyDescriptor PART = PropertyDescriptor.builder()
			.name("part")
			.description("Zero for the original word or k for its kth part.")
			.type(nonNull(Integer.class))
			.build();

		/** Dictionary stem selected by an expansion leg. */
		PropertyDescriptor TERM = PropertyDescriptor.builder()
			.name("term")
			.description("Dictionary stem selected by an expansion leg.")
			.type(nonNull(String.class))
			.build();

		/** Whether the stem was selected as an exact, prefix or fuzzy match. */
		PropertyDescriptor KIND = PropertyDescriptor.builder()
			.name("kind")
			.description("Whether the stem was selected as an exact, prefix or fuzzy match.")
			.type(nonNull(FulltextTermExactness.class))
			.build();

		/** Edit distance from the input that witnessed this match. */
		PropertyDescriptor DISTANCE = PropertyDescriptor.builder()
			.name("distance")
			.description("Edit distance from the input that witnessed this match.")
			.type(nonNull(Integer.class))
			.build();

		/** Sum of the views' posting counts. */
		PropertyDescriptor DOCUMENTS = PropertyDescriptor.builder()
			.name("documents")
			.description("""
				Sum of the views' posting counts. It bounds the number of distinct documents in the searched index,
				which is the target index for a composed row.
				""")
			.type(nonNull(Long.class))
			.build();

		/** Source-local place IDs of the field views. */
		PropertyDescriptor PLACES = PropertyDescriptor.builder()
			.name("places")
			.description("Source-local place IDs of the field views.")
			.type(nonNull(Integer[].class))
			.build();

		/** Outcome of the stem. */
		PropertyDescriptor FATE = PropertyDescriptor.builder()
			.name("fate")
			.description("Outcome of the stem. It is kept if any field view reached the formula.")
			.type(nonNull(TermFate.class))
			.build();

		/** Owner count and budget charge of a composed row. */
		PropertyDescriptor LIFT = PropertyDescriptor.builder()
			.name("lift")
			.description("""
				Owner count and budget charge of a composed row. Absent for a row from the owner's own fields.
				Either count inside it may also be absent.
				""")
			.type(nullableRef(TermLiftDescriptor.THIS))
			.build();

		/**
		 * Zero-based index into the group's `variants` of the input that witnessed the row's match kind and distance.
		 */
		PropertyDescriptor VARIANT = PropertyDescriptor.builder()
			.name("variant")
			.description("""
				Zero-based index into the group's `variants` of the input that witnessed the row's match kind and
				distance.
				""")
			.type(nonNull(Integer.class))
			.build();

		/** Published `TextMatchingTermExpansion` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingTermExpansion")
			.description("One expanded stem and its field views in a part of a word.")
			.staticProperties(List.of(PART, TERM, KIND, DISTANCE, DOCUMENTS, PLACES, FATE, LIFT, VARIANT))
			.build();
	}

	/** Owner count and budget charge of a composed row, using each view's latest pass. */
	interface TermLiftDescriptor {

		/** Sum of the distinct owners within each view. */
		PropertyDescriptor OWNERS = PropertyDescriptor.builder()
			.name("owners")
			.description("""
				Sum of the distinct owners within each view. Absent unless every view was lifted. Zero means the row
				cannot witness a match.
				""")
			.type(nullable(Long.class))
			.build();

		/**
		 * Budget charge for lifting in target-plus-owner postings, including reused costs and costs incurred before
		 * refusal.
		 */
		PropertyDescriptor CHARGE = PropertyDescriptor.builder()
			.name("charge")
			.description("""
				Budget charge for lifting in target-plus-owner postings, including reused costs and costs incurred
				before refusal. Absent if no view was handed to the lifter.
				""")
			.type(nullable(Long.class))
			.build();

		/** Published `TextMatchingTermLift` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingTermLift")
			.description("Owner count and budget charge of a composed row, using each view's latest pass.")
			.staticProperties(List.of(OWNERS, CHARGE))
			.build();
	}

	/** Number of inexact rows of a given fate beyond the listing limit. */
	interface OmittedTermsDescriptor {

		/** Outcome shared by the unlisted stems in this count. */
		PropertyDescriptor FATE = PropertyDescriptor.builder()
			.name("fate")
			.description("Outcome shared by the unlisted stems in this count.")
			.type(nonNull(TermFate.class))
			.build();

		/** Positive number of unlisted stems with that fate. */
		PropertyDescriptor COUNT = PropertyDescriptor.builder()
			.name("count")
			.description("Positive number of unlisted stems with that fate.")
			.type(nonNull(Integer.class))
			.build();

		/** Published `TextMatchingOmittedTerms` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingOmittedTerms")
			.description("Number of inexact rows of a given fate beyond the listing limit.")
			.staticProperties(List.of(FATE, COUNT))
			.build();
	}

	/** Counts from a bounded expansion leg for one part of a word. */
	interface CapOutcomeDescriptor {

		/** Zero for the original word or k for its kth part. */
		PropertyDescriptor PART = PropertyDescriptor.builder()
			.name("part")
			.description("Zero for the original word or k for its kth part.")
			.type(nonNull(Integer.class))
			.build();

		/** Bounded expansion leg that supplied these counts (prefix or fuzzy). */
		PropertyDescriptor LEG = PropertyDescriptor.builder()
			.name("leg")
			.description("Bounded expansion leg that supplied these counts (prefix or fuzzy).")
			.type(nonNull(FulltextTermExactness.class))
			.build();

		/** Number of distinct stems selected by this leg. */
		PropertyDescriptor KEPT = PropertyDescriptor.builder()
			.name("kept")
			.description("Number of distinct stems selected by this leg.")
			.type(nonNull(Integer.class))
			.build();

		/** Number of distinct stems offered to a field heap of this leg that the leg did not select. */
		PropertyDescriptor DROPPED = PropertyDescriptor.builder()
			.name("dropped")
			.description("Number of distinct stems offered to a field heap of this leg that the leg did not select.")
			.type(nonNull(Integer.class))
			.build();

		/** Configured maximum number of distinct stems for this leg. */
		PropertyDescriptor LIMIT = PropertyDescriptor.builder()
			.name("limit")
			.description("Configured maximum number of distinct stems for this leg.")
			.type(nonNull(Integer.class))
			.build();

		/** Published `TextMatchingCapOutcome` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingCapOutcome")
			.description("Counts from a bounded expansion leg for one part of a word.")
			.staticProperties(List.of(PART, LEG, KEPT, DROPPED, LIMIT))
			.build();
	}

	/** Summary of one term retention pass, including the pass with lifting for composed searches. */
	interface BudgetPassDescriptor {

		/** Unit of work priced by this pass. */
		PropertyDescriptor UNIT = PropertyDescriptor.builder()
			.name("unit")
			.description("Unit of work priced by this pass.")
			.type(nonNull(BudgetUnit.class))
			.build();

		/** Inclusive allowance in the work unit of this pass. */
		PropertyDescriptor LIMIT = PropertyDescriptor.builder()
			.name("limit")
			.description("Inclusive allowance in the work unit of this pass.")
			.type(nonNull(Long.class))
			.build();

		/** Work reserved for exact terms before pricing any inexact terms, in the work unit of this pass. */
		PropertyDescriptor RESERVED = PropertyDescriptor.builder()
			.name("reserved")
			.description("""
				Work reserved for exact terms before pricing any inexact terms, in the work unit of this pass.
				""")
			.type(nonNull(Long.class))
			.build();

		/** Whether all inexact stems fit and, if they did not, what stopped admission. */
		PropertyDescriptor STOP = PropertyDescriptor.builder()
			.name("stop")
			.description("Whether all inexact stems fit and, if they did not, what stopped admission.")
			.type(nonNull(BudgetStop.class))
			.build();

		/** First stem the pass cut. */
		PropertyDescriptor FIRST_CUT = PropertyDescriptor.builder()
			.name("firstCut")
			.description("First stem the pass cut. Absent when the pass cut none.")
			.type(nullableRef(FirstCutDescriptor.THIS))
			.build();

		/** Work performed lifting field views during this pass. */
		PropertyDescriptor LIFTING = PropertyDescriptor.builder()
			.name("lifting")
			.description("Work performed lifting field views during this pass. Absent for a postings-only pass.")
			.type(nullableRef(LiftingWorkDescriptor.THIS))
			.build();

		/** Published `TextMatchingBudgetPass` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingBudgetPass")
			.description("Summary of one term retention pass, including the pass with lifting for composed searches.")
			.staticProperties(List.of(UNIT, LIMIT, RESERVED, STOP, FIRST_CUT, LIFTING))
			.build();
	}

	/** Work performed lifting field views in one retention pass, including refused attempts. */
	interface LiftingWorkDescriptor {

		/** Number of field views handed to the lifter. */
		PropertyDescriptor ATTEMPTS = PropertyDescriptor.builder()
			.name("attempts")
			.description("Number of field views handed to the lifter.")
			.type(nonNull(Integer.class))
			.build();

		/** Number of attempts that reused a previous lift and performed no reads. */
		PropertyDescriptor REUSED = PropertyDescriptor.builder()
			.name("reused")
			.description("Number of attempts that reused a previous lift and performed no reads.")
			.type(nonNull(Integer.class))
			.build();

		/** Number of target IDs read, including targets whose owners were cached. */
		PropertyDescriptor TARGETS_READ = PropertyDescriptor.builder()
			.name("targetsRead")
			.description("Number of target IDs read, including targets whose owners were cached.")
			.type(nonNull(Long.class))
			.build();

		/** Number of targets whose owners had to be looked up. */
		PropertyDescriptor OWNER_LOOKUPS = PropertyDescriptor.builder()
			.name("ownerLookups")
			.description("Number of targets whose owners had to be looked up.")
			.type(nonNull(Long.class))
			.build();

		/** Number of owner IDs read while combining partitions, hashing and projecting postings. */
		PropertyDescriptor OWNER_POSTINGS = PropertyDescriptor.builder()
			.name("ownerPostings")
			.description("Number of owner IDs read while combining partitions, hashing and projecting postings.")
			.type(nonNull(Long.class))
			.build();

		/** Published `TextMatchingLiftingWork` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingLiftingWork")
			.description("Work performed lifting field views in one retention pass, including refused attempts.")
			.staticProperties(List.of(ATTEMPTS, REUSED, TARGETS_READ, OWNER_LOOKUPS, OWNER_POSTINGS))
			.build();
	}

	/** Position and identity of the first stem cut by a retention pass. */
	interface FirstCutDescriptor {

		/** Zero-based original word position in the shared split. */
		PropertyDescriptor WORD = PropertyDescriptor.builder()
			.name("word")
			.description("Zero-based original word position in the shared split.")
			.type(nonNull(Integer.class))
			.build();

		/** Zero-based execution group ID within the search. */
		PropertyDescriptor GROUP = PropertyDescriptor.builder()
			.name("group")
			.description("Zero-based execution group ID within the search.")
			.type(nonNull(Integer.class))
			.build();

		/** Zero for the original word or k for its kth part. */
		PropertyDescriptor PART = PropertyDescriptor.builder()
			.name("part")
			.description("Zero for the original word or k for its kth part.")
			.type(nonNull(Integer.class))
			.build();

		/** Dictionary stem that the pass cut first. */
		PropertyDescriptor TERM = PropertyDescriptor.builder()
			.name("term")
			.description("Dictionary stem that the pass cut first.")
			.type(nonNull(String.class))
			.build();

		/** Published `TextMatchingFirstCut` object. */
		ObjectDescriptor THIS = ObjectDescriptor.builder()
			.name("TextMatchingFirstCut")
			.description("Position and identity of the first stem cut by a retention pass.")
			.staticProperties(List.of(WORD, GROUP, PART, TERM))
			.build();
	}
}
