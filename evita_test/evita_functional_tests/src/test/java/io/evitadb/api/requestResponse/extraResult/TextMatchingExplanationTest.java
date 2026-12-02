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

import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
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

import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.*;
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
			final TextSearch search = new TextSearch(0, PATH, "amber", Locale.ENGLISH, LIVE, false, PREPARED);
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
				new TextSearch(0, PATH, "amber", Locale.ENGLISH, LIVE, false, PREPARED)
			));
			final TextMatchingExplanation second = new TextMatchingExplanation(List.of(
				new TextSearch(0, PATH, "amber", Locale.ENGLISH, LIVE, false, PREPARED)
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
				new TextSearch(0, PATH, "amber", Locale.ENGLISH, LIVE, false, PREPARED),
				new TextSearch(1, PATH, "green", null, null, true, NOT_TRANSLATED)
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
				new TextSearch(0, PATH, "amber's", Locale.UK, LIVE, false, PREPARED),
				new TextSearch(0, PATH, "amber's", Locale.UK, ARCHIVED, false, MATCHES_NOTHING),
				new TextSearch(1, PATH, "green", null, null, true, NOT_TRANSLATED),
				new TextSearch(2, PATH, "copper", Locale.ENGLISH, null, false, NO_DATA),
				new TextSearch(3, PATH, "silver", Locale.ENGLISH, LIVE, true, DETAIL_UNAVAILABLE)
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
}
