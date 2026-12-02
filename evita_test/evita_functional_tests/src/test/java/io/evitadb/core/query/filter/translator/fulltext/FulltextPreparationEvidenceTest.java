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

package io.evitadb.core.query.filter.translator.fulltext;

import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchGroup;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.PreparationPlace;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.utils.CollectionUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the lifecycle and immutable values of the preparation side table. */
@DisplayName("Fulltext preparation evidence")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
class FulltextPreparationEvidenceTest {

	/** Checks the boundary between a memo miss and a completed preparation. */
	@Nested
	@DisplayName("Preparation lifecycle")
	class Lifecycle {

		/** A placeholder lets a reader detect any preparation whose supplier has not filled it. */
		@Test
		@DisplayName("Rejects reads while evidence is unfilled")
		void shouldRejectReadsWhenEvidenceIsUnfilled() {
			final FulltextPreparationEvidence evidence = new FulltextPreparationEvidence();
			assertFalse(evidence.isFilled());
			assertThrows(GenericEvitaInternalError.class, evidence::emptyReason);
			assertThrows(GenericEvitaInternalError.class, evidence::groups);
			assertThrows(GenericEvitaInternalError.class, evidence::places);
			assertThrows(GenericEvitaInternalError.class, evidence::words);
			assertThrows(GenericEvitaInternalError.class, evidence::originalWordByCompactedIndex);
		}

		/** A memo hit must borrow the existing evidence without writing it again. */
		@Test
		@DisplayName("Rejects a second fill of completed evidence")
		void shouldRejectFillWhenEvidenceIsAlreadyFilled() {
			final FulltextPreparationEvidence evidence = new FulltextPreparationEvidence();
			evidence.fill(null, List.of(), List.of(), List.of(), List.of());
			assertTrue(evidence.isFilled());
			assertThrows(GenericEvitaInternalError.class,
				() -> evidence.fill(null, List.of(), List.of(), List.of(), List.of()));
		}

		/** The binder can deduplicate visits that reached the same exit before the memo. */
		@Test
		@DisplayName("Shares one filled preparation per pre-memo reason")
		void shouldShareEvidenceWhenPreparationStopsBeforeMemo() {
			final Set<FulltextPreparationEvidence> distinct = CollectionUtils.createHashSet(5);
			for (final EmptyReason reason : List.of(
				LOCALE_NOT_IN_SCHEMA, NO_SEARCHABLE_PLACE, NO_ENTITIES_IN_SCOPE, NO_TEXT_IN_LOCALE, NO_WORDS
			)) {
				final FulltextPreparationEvidence evidence = FulltextPreparationEvidence.sharedEmpty(reason);
				assertTrue(evidence.isFilled());
				assertSame(evidence, FulltextPreparationEvidence.sharedEmpty(reason));
				assertEquals(reason, evidence.emptyReason());
				assertNull(evidence.groups());
				assertEquals(List.of(), evidence.places());
				assertEquals(List.of(), evidence.words());
				assertTrue(distinct.add(evidence));
			}
			assertThrows(GenericEvitaInternalError.class,
				() -> FulltextPreparationEvidence.sharedEmpty(ALL_WORDS_DROPPED));
		}

		/** Lists are detached on fill, including the mapping of formula positions back to shared words. */
		@Test
		@DisplayName("Freezes all lists and preserves the compacted word mapping")
		void shouldFreezeListsWhenEvidenceIsFilled() {
			final FulltextPreparationEvidence evidence = new FulltextPreparationEvidence();
			final SearchGroup group = new SearchGroup(0, List.of("text"), null, null);
			final PreparationPlace place = new PreparationPlace(0, new Place(null, FulltextFieldKey.attribute("name")),
				null);
			final QueryWord word = new QueryWord(2, "amber", 7, 12, false, List.of(), List.of());
			final List<SearchGroup> groups = new ArrayList<>(List.of(group));
			final List<PreparationPlace> places = new ArrayList<>(List.of(place));
			final List<QueryWord> words = new ArrayList<>(List.of(word));
			final List<Integer> positions = new ArrayList<>(List.of(2, 4));
			evidence.fill(null, groups, places, words, positions);
			groups.clear();
			places.clear();
			words.clear();
			positions.clear();

			assertNull(evidence.emptyReason());
			assertEquals(List.of(group), evidence.groups());
			assertEquals(List.of(place), evidence.places());
			assertEquals(List.of(word), evidence.words());
			assertEquals(List.of(2, 4), evidence.originalWordByCompactedIndex());
			assertThrows(UnsupportedOperationException.class, () -> evidence.groups().clear());
			assertThrows(UnsupportedOperationException.class, () -> evidence.places().clear());
			assertThrows(UnsupportedOperationException.class, () -> evidence.words().clear());
			assertThrows(UnsupportedOperationException.class, () -> evidence.originalWordByCompactedIndex().clear());
		}
	}

	/** Preparation evidence lives outside the translator's ordinary work records. */
	@Nested
	@DisplayName("Ordinary path")
	class OrdinaryPath {

		/** Tokens and analyzer groups retain their original components even when evidence is supported. */
		@Test
		@DisplayName("Keeps evidence outside both translator work records")
		void shouldPreserveWorkRecordsWhenPreparationEvidenceIsAvailable() throws ClassNotFoundException {
			final String translator = TextMatchesTranslator.class.getName();
			assertEquals(List.of("surfaceForm", "terms", "endOffset", "parts"),
				Arrays.stream(Class.forName(translator + "$QueryToken").getRecordComponents())
					.map(RecordComponent::getName).toList());
			assertEquals(List.of("analyzer", "fields", "alternatives", "surfaces", "fragments", "source"),
				Arrays.stream(Class.forName(translator + "$AnalyzedFieldGroup").getRecordComponents())
					.map(RecordComponent::getName).toList());
		}
	}
}
