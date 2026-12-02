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

import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPlace;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPreparation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordInGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordPart;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SkipReason.*;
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

		/** The public records own their lists, including parts and analyzer outcomes. */
		@Test
		@DisplayName("Copies the preparation lists and compares them by value")
		void shouldKeepDetailWhenInputListsChange() {
			final List<String> analyzers = new ArrayList<>(List.of("text"));
			final List<WordOutcome> outcomes = new ArrayList<>(List.of(SEARCHED, SEARCHED));
			final List<WordPart> parts = new ArrayList<>(List.of(new WordPart("ab", 0, 2)));
			final List<WordInGroup> inGroup = new ArrayList<>(List.of(new WordInGroup(0, outcomes)));
			final List<SearchGroup> groups = new ArrayList<>(List.of(new SearchGroup(0, analyzers, null, null)));
			final List<SearchPlace> places = new ArrayList<>(List.of(
				new SearchPlace(0, 0, ATTRIBUTE, null, "title", null)
			));
			final List<QueryWord> words = new ArrayList<>(List.of(
				new QueryWord(0, "abcd", 0, 4, false, parts, inGroup)
			));
			final TextSearch actual = new TextSearch(
				0, PATH, "abcd", Locale.ENGLISH, LIVE, false, PREPARED, null,
				new SearchPreparation(groups, places, words)
			);
			analyzers.clear();
			outcomes.clear();
			parts.clear();
			inGroup.clear();
			groups.clear();
			places.clear();
			words.clear();

			final TextSearch expected = new TextSearch(
				0, PATH, "abcd", Locale.ENGLISH, LIVE, false, PREPARED, null, new SearchPreparation(
					List.of(new SearchGroup(0, List.of("text"), null, null)),
					List.of(new SearchPlace(0, 0, ATTRIBUTE, null, "title", null)),
					List.of(new QueryWord(0, "abcd", 0, 4, false, List.of(new WordPart("ab", 0, 2)),
						List.of(new WordInGroup(0, List.of(SEARCHED, SEARCHED)))))
				)
			);
			assertEquals(expected, actual);
			assertEquals(expected.hashCode(), actual.hashCode());
			final SearchPreparation preparation = actual.preparation();
			assertThrows(UnsupportedOperationException.class, () -> preparation.groups().clear());
			assertThrows(UnsupportedOperationException.class, () -> preparation.places().clear());
			assertThrows(UnsupportedOperationException.class, () -> preparation.words().clear());
			assertThrows(UnsupportedOperationException.class,
				() -> preparation.groups().getFirst().analyzers().clear());
			final QueryWord word = preparation.words().getFirst();
			assertThrows(UnsupportedOperationException.class, () -> word.parts().clear());
			assertThrows(UnsupportedOperationException.class, () -> word.groups().clear());
			assertThrows(UnsupportedOperationException.class, () -> word.groups().getFirst().outcomes().clear());
		}

		/** All three lists participate in preparation value equality. */
		@Test
		@DisplayName("Compares preparation details by their group, place and word values")
		void shouldComparePreparationsByValueWhenDetailsAreEqual() {
			final List<SearchGroup> groups = List.of(new SearchGroup(0, List.of("text"), null, null));
			final List<SearchPlace> places = List.of(new SearchPlace(0, 0, ATTRIBUTE, null, "title", null));
			final List<QueryWord> words = List.of(new QueryWord(0, "amber", 0, 5, false, List.of(), List.of()));
			final SearchPreparation actual = new SearchPreparation(groups, places, words);
			final SearchPreparation equal = new SearchPreparation(
				new ArrayList<>(groups), new ArrayList<>(places), new ArrayList<>(words)
			);
			assertEquals(equal, actual);
			assertEquals(equal.hashCode(), actual.hashCode());
			assertNotEquals(new SearchPreparation(List.of(), places, words), actual);
			assertNotEquals(new SearchPreparation(groups, List.of(), words), actual);
			assertNotEquals(new SearchPreparation(groups, places, List.of()), actual);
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
							List.of(new WordInGroup(0, List.of(STOP_WORD)))),
						new QueryWord(1, "abc123", 5, 11, false,
							List.of(new WordPart("abc", 5, 8), new WordPart("123", 8, 11)),
							List.of(new WordInGroup(0, List.of(SEARCHED, SEARCHED, SEARCHED)))),
						new QueryWord(2, "když", 12, 16, true, List.of(),
							List.of(new WordInGroup(0, List.of(KEPT_FOR_COMPLETION))))
					)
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
						List.of(new QueryWord(0, "amber", 0, 5, false, List.of(), List.of()))
					)),
				new TextSearch(2, PATH, "with", Locale.ENGLISH, LIVE, false, MATCHES_NOTHING, FINAL_WORD_WITHDRAWN,
					new SearchPreparation(
						List.of(new SearchGroup(0, List.of("text", "plain"), null, null)),
						List.of(
							new SearchPlace(0, 0, REFERENCE_ATTRIBUTE, "labels", "note", null),
							new SearchPlace(1, 0, ASSOCIATED_DATA, null, "notes", null)
						),
						List.of(new QueryWord(0, "with", 0, 4, true, List.of(),
							List.of(new WordInGroup(0, List.of(WITHDRAWN)))))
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
	}
}
