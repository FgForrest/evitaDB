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

import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetPass;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetStop;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetUnit;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.CapOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.FirstCut;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.LiftingWork;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.OmittedTerms;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPlace;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPreparation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermExpansion;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermLift;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordInGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordPart;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordVariant;
import io.evitadb.exception.EvitaInvalidUsageException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SkipReason.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.VariantLane.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordOutcome.*;
import static io.evitadb.api.requestResponse.schema.FulltextFieldKind.*;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the public record's value semantics, serialization and text form. */
@DisplayName("Text matching explanation")
@Tag(CONTRACT)
@Tag(QUERY)
@Tag(FULLTEXT)
class TextMatchingExplanationTest {
	private static final String PATH = "filterBy › textMatches";

	/** Builds a kept exact row of the original word whose witness is the given variant index. */
	@Nonnull
	private static TermExpansion exactRow(int variant) {
		return new TermExpansion(
			0, "abcd", FulltextTermExactness.EXACT, 0, 1, List.of(0), TermFate.KEPT, null, variant
		);
	}

	/** Exercises the public value contract. */
	@Nested
	@DisplayName("Value semantics")
	class ValueSemantics {
		/** The constructor detaches the list and the returned list is immutable. */
		@Test
		@DisplayName("Copies the searches and exposes an immutable list")
		void shouldKeepSearchesWhenInputListChanges() {
			final TextSearch search = new TextSearch(
				0, PATH, "amber", Locale.ENGLISH, LIVE, false, PREPARED, null, null
			);
			final List<TextSearch> input = new ArrayList<>(List.of(search));
			final TextMatchingExplanation record = new TextMatchingExplanation(input);
			input.clear();
			assertEquals(List.of(search), record.searches());
			assertThrows(UnsupportedOperationException.class, () -> record.searches().clear());
		}

		/** Separate list and search instances have equal values. */
		@Test
		@DisplayName("Compares separate records by value")
		void shouldCompareEqualWhenSearchValuesAreEqual() {
			final TextMatchingExplanation first = new TextMatchingExplanation(List.of(
				new TextSearch(0, PATH, "amber", Locale.ENGLISH, LIVE, false, PREPARED, null, null)
			));
			final TextMatchingExplanation second = new TextMatchingExplanation(List.of(
				new TextSearch(0, PATH, "amber", Locale.ENGLISH, LIVE, false, PREPARED, null, null)
			));
			assertEquals(first, second);
			assertEquals(first.hashCode(), second.hashCode());
			assertNotEquals(first, new TextMatchingExplanation(List.of()));
		}

		/** Both fully prepared and unscoped searches survive Java serialization. */
		@Test
		@DisplayName("Preserves searches across Java serialization")
		void shouldKeepSearchesWhenSerializedAndReadBack() throws IOException, ClassNotFoundException {
			final TextMatchingExplanation original = new TextMatchingExplanation(List.of(
				new TextSearch(0, PATH, "amber", Locale.ENGLISH, LIVE, false, PREPARED, null, null),
				new TextSearch(1, PATH, "green", null, null, true, NOT_TRANSLATED, null, null)
			));
			final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			try (final ObjectOutputStream output = new ObjectOutputStream(bytes)) {
				output.writeObject(original);
			}
			try (final ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
				assertEquals(original, input.readObject());
			}
		}
	}

	/** Pins the public text form. */
	@Nested
	@DisplayName("Search descriptions")
	class SearchDescriptions {
		/** Includes each outcome and the optional fields in their specified order. */
		@Test
		@DisplayName("Prints a two-line entry for every outcome")
		void shouldPrintSearchLinesWhenOutcomesDiffer() {
			final TextMatchingExplanation record = new TextMatchingExplanation(List.of(
				new TextSearch(0, PATH, "amber's", Locale.UK, LIVE, false, PREPARED, null, null),
				new TextSearch(0, PATH, "amber's", Locale.UK, ARCHIVED, false, MATCHES_NOTHING, null, null),
				new TextSearch(1, PATH, "green", null, null, true, NOT_TRANSLATED, null, null),
				new TextSearch(2, PATH, "copper", Locale.ENGLISH, null, false, NO_DATA, null, null),
				new TextSearch(3, PATH, "silver", Locale.ENGLISH, LIVE, true, DETAIL_UNAVAILABLE, null, null)
			));
			assertEquals("""
				textMatches('amber\\'s') · source 0 · en-GB · LIVE · PREPARED
				path: filterBy › textMatches
				textMatches('amber\\'s') · source 0 · en-GB · ARCHIVED · MATCHES_NOTHING
				path: filterBy › textMatches
				textMatches('green') · source 1 · negated · NOT_TRANSLATED
				path: filterBy › textMatches
				textMatches('copper') · source 2 · en · NO_DATA
				path: filterBy › textMatches
				textMatches('silver') · source 3 · en · LIVE · negated · DETAIL_UNAVAILABLE
				path: filterBy › textMatches""", record.toString());
		}

		/** An empty record has a single line of its own. */
		@Test
		@DisplayName("Prints a single line when no text was searched")
		void shouldPrintNoTextSearchedWhenRecordIsEmpty() {
			assertEquals("no text searched", new TextMatchingExplanation(List.of()).toString());
		}
	}

	/** Verifies the immutable preparation records and their public rendering. */
	@Nested
	@DisplayName("Preparation detail")
	class PreparationDetail {

		/** The public records own their lists, including parts, analyzer outcomes, expansion rows and passes. */
		@Test
		@DisplayName("Copies the preparation lists and compares them by value")
		void shouldKeepDetailWhenInputListsChange() {
			final List<String> analyzers = new ArrayList<>(List.of("text"));
			final List<WordOutcome> outcomes = new ArrayList<>(List.of(SEARCHED, SEARCHED));
			final List<WordPart> parts = new ArrayList<>(List.of(new WordPart("ab", 0, 2)));
			final List<Integer> termPlaces = new ArrayList<>(List.of(0));
			final List<String> spellings = new ArrayList<>(List.of("abcde"));
			final List<WordVariant> variants = new ArrayList<>(List.of(
				new WordVariant(0, ANALYZED, "abcd", SYNONYM, null, spellings)
			));
			final List<TermExpansion> expansions = new ArrayList<>(List.of(
				new TermExpansion(0, "abcd", FulltextTermExactness.EXACT, 0, 1, termPlaces, TermFate.KEPT, null, 0)
			));
			final List<OmittedTerms> omitted = new ArrayList<>(List.of(new OmittedTerms(TermFate.KEPT, 2)));
			final List<CapOutcome> cap = new ArrayList<>(List.of(
				new CapOutcome(0, FulltextTermExactness.FUZZY, 1, 0, 100)
			));
			final List<WordInGroup> inGroup = new ArrayList<>(List.of(
				new WordInGroup(0, outcomes, variants, expansions, omitted, cap)
			));
			final List<SearchGroup> groups = new ArrayList<>(List.of(new SearchGroup(0, analyzers, null, null)));
			final List<SearchPlace> places = new ArrayList<>(List.of(
				new SearchPlace(0, 0, ATTRIBUTE, null, "title", null)
			));
			final List<QueryWord> words = new ArrayList<>(List.of(
				new QueryWord(0, "abcd", 0, 4, false, parts, inGroup)
			));
			final List<BudgetPass> budget = new ArrayList<>(List.of(
				new BudgetPass(BudgetUnit.POSTINGS, 10, 1, BudgetStop.WITHIN_LIMIT, null, null)
			));
			final TextSearch actual = new TextSearch(
				0, PATH, "abcd", Locale.ENGLISH, LIVE, false, PREPARED, null,
				new SearchPreparation(groups, places, words, budget)
			);
			analyzers.clear();
			outcomes.clear();
			parts.clear();
			termPlaces.clear();
			spellings.clear();
			variants.clear();
			expansions.clear();
			omitted.clear();
			cap.clear();
			inGroup.clear();
			groups.clear();
			places.clear();
			words.clear();
			budget.clear();

			final TextSearch expected = new TextSearch(
				0, PATH, "abcd", Locale.ENGLISH, LIVE, false, PREPARED, null, new SearchPreparation(
					List.of(new SearchGroup(0, List.of("text"), null, null)),
					List.of(new SearchPlace(0, 0, ATTRIBUTE, null, "title", null)),
					List.of(new QueryWord(0, "abcd", 0, 4, false, List.of(new WordPart("ab", 0, 2)),
						List.of(new WordInGroup(0, List.of(SEARCHED, SEARCHED),
							List.of(new WordVariant(0, ANALYZED, "abcd", SYNONYM, null, List.of("abcde"))),
							List.of(new TermExpansion(
								0, "abcd", FulltextTermExactness.EXACT, 0, 1, List.of(0), TermFate.KEPT, null, 0
							)),
							List.of(new OmittedTerms(TermFate.KEPT, 2)),
							List.of(new CapOutcome(0, FulltextTermExactness.FUZZY, 1, 0, 100))
						)))),
					List.of(new BudgetPass(BudgetUnit.POSTINGS, 10, 1, BudgetStop.WITHIN_LIMIT, null, null))
				)
			);
			assertEquals(expected, actual);
			assertEquals(expected.hashCode(), actual.hashCode());
			final SearchPreparation preparation = actual.preparation();
			assertThrows(UnsupportedOperationException.class, () -> preparation.groups().clear());
			assertThrows(UnsupportedOperationException.class, () -> preparation.places().clear());
			assertThrows(UnsupportedOperationException.class, () -> preparation.words().clear());
			assertThrows(UnsupportedOperationException.class, () -> preparation.budget().clear());
			assertThrows(UnsupportedOperationException.class,
				() -> preparation.groups().getFirst().analyzers().clear());
			final QueryWord word = preparation.words().getFirst();
			assertThrows(UnsupportedOperationException.class, () -> word.parts().clear());
			assertThrows(UnsupportedOperationException.class, () -> word.groups().clear());
			final WordInGroup group = word.groups().getFirst();
			assertThrows(UnsupportedOperationException.class, () -> group.outcomes().clear());
			assertThrows(UnsupportedOperationException.class, () -> group.variants().clear());
			assertThrows(UnsupportedOperationException.class,
				() -> group.variants().getFirst().synonymSpellings().clear());
			assertThrows(UnsupportedOperationException.class, () -> group.expansions().clear());
			assertThrows(UnsupportedOperationException.class, () -> group.omitted().clear());
			assertThrows(UnsupportedOperationException.class, () -> group.cap().clear());
			assertThrows(UnsupportedOperationException.class, () -> group.expansions().getFirst().places().clear());
		}

		/** All three lists participate in preparation value equality. */
		@Test
		@DisplayName("Compares preparation details by their group, place and word values")
		void shouldComparePreparationsByValueWhenDetailsAreEqual() {
			final List<SearchGroup> groups = List.of(new SearchGroup(0, List.of("text"), null, null));
			final List<SearchPlace> places = List.of(new SearchPlace(0, 0, ATTRIBUTE, null, "title", null));
			final List<QueryWord> words = List.of(new QueryWord(0, "amber", 0, 5, false, List.of(), List.of()));
			final SearchPreparation actual = new SearchPreparation(groups, places, words, List.of());
			final SearchPreparation equal = new SearchPreparation(
				new ArrayList<>(groups), new ArrayList<>(places), new ArrayList<>(words),
				List.of()
			);
			assertEquals(equal, actual);
			assertEquals(equal.hashCode(), actual.hashCode());
			assertNotEquals(new SearchPreparation(List.of(), places, words, List.of()), actual);
			assertNotEquals(new SearchPreparation(groups, List.of(), words, List.of()), actual);
			assertNotEquals(new SearchPreparation(groups, places, List.of(), List.of()), actual);
		}

		/** The text form prints each row's witness, so the record refuses a row that names no listed variant. */
		@Test
		@DisplayName("Rejects an expansion row whose witness lies outside the group's variants")
		void shouldRejectRowWhenWitnessIsOutsideGroupVariants() {
			final List<WordVariant> variants = List.of(new WordVariant(0, ANALYZED, "abcd", STEM, true, List.of()));

			assertThrows(EvitaInvalidUsageException.class,
				() -> new WordInGroup(0, List.of(SEARCHED), variants, List.of(exactRow(1)), List.of(), List.of()));
			assertThrows(EvitaInvalidUsageException.class,
				() -> new WordInGroup(0, List.of(SEARCHED), variants, List.of(exactRow(-1)), List.of(), List.of()));
			assertThrows(EvitaInvalidUsageException.class,
				() -> new WordInGroup(0, List.of(SEARCHED), List.of(exactRow(0)), List.of(), List.of()));
			assertEquals(variants,
				new WordInGroup(0, List.of(SEARCHED), variants, List.of(exactRow(0)), List.of(), List.of()).variants());
		}

		/** Pins the ordering and indentation of the place and word blocks. */
		@Test
		@DisplayName("Prints execution groups, skipped places and split word outcomes")
		void shouldPrintGroupAndWordBlocksWhenPreparationIsRecorded() {
			final TextMatchingExplanation record = new TextMatchingExplanation(List.of(new TextSearch(
				0, PATH, "kdyz abc123 když", Locale.ENGLISH, LIVE, false, PREPARED, null,
				new SearchPreparation(
					List.of(
						new SearchGroup(0, List.of("accentedStop"), null, null),
						new SearchGroup(1, List.of("text"), "category", ARCHIVED)
					),
					List.of(
						new SearchPlace(0, 0, ATTRIBUTE, null, "title", null),
						new SearchPlace(1, 0, ATTRIBUTE, null, "legacy", OUTDATED),
						new SearchPlace(2, 1, ATTRIBUTE, null, "name", NO_INDEX)
					),
					List.of(
						new QueryWord(0, "kdyz", 0, 4, false, List.of(),
							List.of(new WordInGroup(
								0, List.of(STOP_WORD), List.of(), List.of(), List.of(), List.of()
							))),
						new QueryWord(1, "abc123", 5, 11, false,
							List.of(new WordPart("abc", 5, 8), new WordPart("123", 8, 11)),
							List.of(new WordInGroup(
								0, List.of(SEARCHED, SEARCHED, SEARCHED), List.of(), List.of(), List.of(), List.of()
							))),
						new QueryWord(2, "když", 12, 16, true, List.of(),
							List.of(new WordInGroup(
								0, List.of(KEPT_FOR_COMPLETION), List.of(), List.of(), List.of(), List.of()
							)))
					),
					List.of()
				)
			)));
			assertEquals("""
				textMatches('kdyz abc123 když') · source 0 · en · LIVE · PREPARED
				path: filterBy › textMatches
				places: 3 in 2 groups
				group 0 · analyzer accentedStop · 2 places
				  title
				  legacy: SKIPPED (OUTDATED)
				group 1 · analyzer text · through category · target ARCHIVED · 1 place
				  name: SKIPPED (NO_INDEX)
				word 1 "kdyz": DROPPED
				  group 0: STOP_WORD
				word 2 "abc123" · parts "abc", "123"
				  group 0: SEARCHED · part 1 SEARCHED · part 2 SEARCHED
				word 3 "když…"
				  group 0: KEPT_FOR_COMPLETION""", record.toString());
		}

		/** Reasons and field labels remain visible alongside the word suffix derived from group outcomes. */
		@Test
		@DisplayName("Prints reasons, singular counts, namespaced labels and absent or withdrawn words")
		void shouldPrintReasonAndSuffixWhenSearchIsEmpty() {
			final TextMatchingExplanation record = new TextMatchingExplanation(List.of(
				new TextSearch(0, PATH, "!!! ", Locale.ENGLISH, LIVE, false, MATCHES_NOTHING,
					NO_WORDS, null),
				new TextSearch(1, PATH, "amber ", Locale.ENGLISH, LIVE, false, MATCHES_NOTHING, NO_CURRENT_PLACE,
					new SearchPreparation(
						List.of(new SearchGroup(0, List.of("text"), null, null)),
						List.of(new SearchPlace(0, 0, ASSOCIATED_DATA, null, "notes", UNKNOWN_FIELD)),
						List.of(new QueryWord(0, "amber", 0, 5, false, List.of(), List.of())),
						List.of()
					)),
				new TextSearch(2, PATH, "with", Locale.ENGLISH, LIVE, false, MATCHES_NOTHING, FINAL_WORD_WITHDRAWN,
					new SearchPreparation(
						List.of(new SearchGroup(0, List.of("text", "plain"), null, null)),
						List.of(
							new SearchPlace(0, 0, REFERENCE_ATTRIBUTE, "labels", "note", null),
							new SearchPlace(1, 0, ASSOCIATED_DATA, null, "notes", null)
						),
						List.of(new QueryWord(0, "with", 0, 4, true, List.of(),
							List.of(new WordInGroup(
								0, List.of(WITHDRAWN), List.of(), List.of(), List.of(), List.of()
							)))),
						List.of()
					))
			));
			assertEquals("""
				textMatches('!!!\s') · source 0 · en · LIVE · MATCHES_NOTHING (NO_WORDS)
				path: filterBy › textMatches
				textMatches('amber\s') · source 1 · en · LIVE · MATCHES_NOTHING (NO_CURRENT_PLACE)
				path: filterBy › textMatches
				places: 1 place in 1 group
				group 0 · analyzer text · 1 place
				  notes (associated data): SKIPPED (UNKNOWN_FIELD)
				word 1 "amber": not searched
				textMatches('with') · source 2 · en · LIVE · MATCHES_NOTHING (FINAL_WORD_WITHDRAWN)
				path: filterBy › textMatches
				places: 2 in 1 group
				group 0 · analyzer text, plain · 2 places
				  labels.note, notes (associated data)
				word 1 "with…": WITHDRAWN
				  group 0: WITHDRAWN""", record.toString());
		}

		/** Part rows, caps and cuts carry their part, and the place labels follow the place order. */
		@Test
		@DisplayName("Prints part-qualified expansions and caps, omissions by fate and the first cut of a pass")
		void shouldPrintExpansionAndBudgetLinesWhenDetailIsRecorded() {
			final TextMatchingExplanation record = new TextMatchingExplanation(List.of(new TextSearch(
				0, PATH, "abc123", Locale.ENGLISH, LIVE, false, PREPARED, null,
				new SearchPreparation(
					List.of(new SearchGroup(0, List.of("text"), null, null)),
					List.of(
						new SearchPlace(0, 0, ATTRIBUTE, null, "title", null),
						new SearchPlace(1, 0, ATTRIBUTE, null, "body", null)
					),
					List.of(new QueryWord(0, "abc123", 0, 6, false,
						List.of(new WordPart("abc", 0, 3), new WordPart("123", 3, 6)),
						List.of(new WordInGroup(0, List.of(SEARCHED, SEARCHED, SEARCHED),
							List.of(
								new WordVariant(0, ANALYZED, "abc123", STEM, true, List.of()),
								new WordVariant(0, SURFACE_FORM, "abc123", WORD, null, List.of()),
								new WordVariant(1, ANALYZED, "abc", SYNONYM, null, List.of("abcd")),
								new WordVariant(2, FRAGMENT, "123", null, null, List.of())
							),
							List.of(
								new TermExpansion(0, "abc123", FulltextTermExactness.EXACT, 0, 2, List.of(0),
									TermFate.KEPT, null, 1),
								new TermExpansion(1, "abd", FulltextTermExactness.FUZZY, 1, 5, List.of(1, 0),
									TermFate.EXACT_PART_DROP, null, 2),
								new TermExpansion(2, "1234", FulltextTermExactness.PREFIX, 0, 1, List.of(0),
									TermFate.KEPT, null, 3)
							),
							List.of(new OmittedTerms(TermFate.KEPT, 3), new OmittedTerms(TermFate.CUT_BY_BUDGET, 2)),
							List.of(
								new CapOutcome(1, FulltextTermExactness.FUZZY, 100, 7, 100),
								new CapOutcome(2, FulltextTermExactness.PREFIX, 4, 0, 100)
							)
						)))),
					List.of(
						new BudgetPass(BudgetUnit.POSTINGS, 1000, 2, BudgetStop.LIMIT_REACHED,
							new FirstCut(0, 0, 1, "abe"), null),
						new BudgetPass(BudgetUnit.POSTINGS, 1200, 2, BudgetStop.WITHIN_LIMIT, null, null)
					)
				)
			)));
			assertEquals("""
				textMatches('abc123') · source 0 · en · LIVE · PREPARED
				path: filterBy › textMatches
				places: 2 in 1 group
				group 0 · analyzer text · 2 places
				  title, body
				word 1 "abc123" · parts "abc", "123"
				  group 0: SEARCHED · part 1 SEARCHED · part 2 SEARCHED
				    variants: abc123 STEM unchanged, surface abc123 WORD
				    part 1 · variants: abc SYNONYM (abcd)
				    part 2 · variants: fragment 123 ? (not stemmed)
				    EXACT abc123 ← surface abc123 d=0 2 KEPT · title
				    part 1 · FUZZY abd ← abc d=1 5 EXACT_PART_DROP · title, body
				    part 2 · PREFIX 1234 ← fragment 123 d=0 1 KEPT · title
				    not listed: 3 KEPT, 2 CUT_BY_BUDGET
				    part 1 · FUZZY cap 100 reached (7 dropped)
				    part 2 · PREFIX cap 100 not reached
				budget: POSTINGS · limit 1000 · reserved 2 · LIMIT_REACHED · first cut at word 1, group 0, part 1: abe
				budget: POSTINGS · limit 1200 · reserved 2 · WITHIN_LIMIT""", record.toString());
		}

		/** Composed lines describe completed, empty, refused and unattempted lifts and the pass's work. */
		@Test
		@DisplayName("Prints composed owner counts, charges and performed lifting work")
		void shouldPrintComposedLiftAndWork() {
			final TextMatchingExplanation record = new TextMatchingExplanation(List.of(new TextSearch(
				0, PATH, "canopy", Locale.ENGLISH, LIVE, false, PREPARED, null,
				new SearchPreparation(
					List.of(new SearchGroup(0, List.of("text"), "category", LIVE)),
					List.of(new SearchPlace(0, 0, ATTRIBUTE, null, "name", null)),
					List.of(new QueryWord(0, "canopy", 0, 6, true, List.of(),
						List.of(new WordInGroup(0, List.of(SEARCHED),
							List.of(new WordVariant(0, ANALYZED, "canopy", WORD, null, List.of())), List.of(
							new TermExpansion(0, "canopy", FulltextTermExactness.EXACT, 0, 2, List.of(0),
								TermFate.KEPT, new TermLift(1L, 4L), 0),
							new TermExpansion(0, "canopying", FulltextTermExactness.PREFIX, 0, 1, List.of(0),
								TermFate.KEPT, new TermLift(0L, 1L), 0),
							new TermExpansion(0, "canopyish", FulltextTermExactness.PREFIX, 0, 3, List.of(0),
								TermFate.CUT_BY_BUDGET, new TermLift(null, 3L), 0),
							new TermExpansion(0, "canopyless", FulltextTermExactness.PREFIX, 0, 1, List.of(0),
								TermFate.CUT_BY_BUDGET, new TermLift(null, null), 0)
						), List.of(), List.of())))),
					List.of(new BudgetPass(BudgetUnit.TARGET_AND_OWNER_POSTINGS, 7, 4, BudgetStop.LIMIT_REACHED,
						new FirstCut(0, 0, 0, "canopyish"), new LiftingWork(3, 1, 1, 1, 0)))
				)
			)));
			assertEquals("""
				textMatches('canopy') · source 0 · en · LIVE · PREPARED
				path: filterBy › textMatches
				places: 1 place in 1 group
				group 0 · analyzer text · through category · target LIVE · 1 place
				  name
				word 1 "canopy…"
				  group 0: SEARCHED
				    variants: canopy WORD
				    EXACT canopy d=0 2 KEPT · name · owners 1 · charge 4
				    PREFIX canopying ← canopy d=0 1 KEPT · name · no owners · charge 1
				    PREFIX canopyish ← canopy d=0 3 CUT_BY_BUDGET · name · charge 3
				    PREFIX canopyless ← canopy d=0 1 CUT_BY_BUDGET · name · not lifted
				budget: TARGET_AND_OWNER_POSTINGS · limit 7 · reserved 4 · LIMIT_REACHED\
				 · first cut at word 1, group 0, part 0: canopyish\
				 · lifting 3 attempts, 1 reused, 1 targets read, 1 owner lookups, 0 owner postings read""",
				record.toString());
		}
	}
}
