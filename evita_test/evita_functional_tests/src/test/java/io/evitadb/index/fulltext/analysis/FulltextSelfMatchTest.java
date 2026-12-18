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


package io.evitadb.index.fulltext.analysis;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.WordMatch.*;
import static io.evitadb.index.fulltext.analysis.FulltextSelfMatch.QueryMatch.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Pins the exact-match rules shared by the walkthrough and sample validation. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@Tag(SCHEMA)
@DisplayName("Fulltext self-match rule")
class FulltextSelfMatchTest {
	/** An exact alternative in any part satisfies the original word. */
	@Test
	@DisplayName("Distinguishes a hit in a split part, a miss and a dropped word")
	void shouldReportFoundNotFoundAndDroppedWhenMatchingOneWord() {
		final Set<String> index = Set.of("coat");
		assertEquals(FOUND, FulltextSelfMatch.matchWord(List.of(List.of("coat")), index));
		assertEquals(FOUND,
			FulltextSelfMatch.matchWord(List.of(List.of("wintercoat"), List.of("winter", "coat")), index));
		assertEquals(NOT_FOUND, FulltextSelfMatch.matchWord(List.of(List.of("jacket"), List.of()), index));
		assertEquals(DROPPED, FulltextSelfMatch.matchWord(List.of(List.of(), List.of()), index));
	}

	/** An entire query matches only when every surviving word has an exact hit. */
	@Test
	@DisplayName("Combines exact word outcomes into the whole-query verdict")
	void shouldDeriveQueryMatchWhenCombiningWords() {
		final Set<String> index = Set.of("coat");
		assertEquals(EMPTY, FulltextSelfMatch.searchMatch(new String[][][]{}, index));
		assertEquals(EMPTY, FulltextSelfMatch.searchMatch(new String[][][]{{{}}, {{}, {}}}, index));
		assertEquals(MISS, FulltextSelfMatch.searchMatch(new String[][][]{{{"coat"}}, {{}}, {{"jacket"}}}, index));
		assertEquals(MATCH, FulltextSelfMatch.searchMatch(new String[][][]{{{}}, {{"coat"}}}, index));
	}
}
