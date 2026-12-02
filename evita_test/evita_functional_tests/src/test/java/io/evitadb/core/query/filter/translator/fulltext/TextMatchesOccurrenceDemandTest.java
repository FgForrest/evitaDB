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

import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.ArrayUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.NONE;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.EXPLAINED_ENTITIES;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.OCCURRENCE_FORMULAS;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.RANKING;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.of;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the explained-entities input and the shared ranking gate. */
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Fulltext occurrence demand")
class TextMatchesOccurrenceDemandTest {

	/** Signed keys are detached, sorted and deduplicated while preserving the original demand. */
	@Test
	@DisplayName("Sorts and deduplicates a copy of the named primary keys")
	void shouldSortAndDeduplicateExplainedPrimaryKeys() {
		final int[] keys = {5, -1, 5, 0};
		final TextMatchesOccurrenceDemand original = of(EXPLAINED_ENTITIES, OCCURRENCE_FORMULAS);

		final TextMatchesOccurrenceDemand demand = original.withExplainedPrimaryKeys(keys);

		assertArrayEquals(new int[]{5, -1, 5, 0}, keys);
		keys[0] = 100;
		assertArrayEquals(new int[]{-1, 0, 5}, demand.getExplainedPrimaryKeys());
		assertSame(ArrayUtils.EMPTY_INT_ARRAY, original.getExplainedPrimaryKeys());
		assertTrue(demand.contains(EXPLAINED_ENTITIES));
		assertTrue(demand.contains(OCCURRENCE_FORMULAS));
		assertFalse(demand.contains(RANKING));
	}

	/** Repeated input collapses to one key, and a distinct input keeps every key in a detached sorted copy. */
	@Test
	@DisplayName("Collapses repeated keys to one and keeps every key of a distinct input")
	void shouldCollapseRepeatedKeysAndKeepDistinctOnes() {
		final int[] distinct = {7, -3, 0};

		final int[] collapsed = of(EXPLAINED_ENTITIES).withExplainedPrimaryKeys(3, 3, 3).getExplainedPrimaryKeys();
		final int[] sorted = of(EXPLAINED_ENTITIES).withExplainedPrimaryKeys(distinct).getExplainedPrimaryKeys();

		assertArrayEquals(new int[]{3}, collapsed);
		assertArrayEquals(new int[]{-3, 0, 7}, sorted);
		assertNotSame(distinct, sorted);
		assertArrayEquals(new int[]{7, -3, 0}, distinct);
	}

	/** Naming keys on a demand that already has some yields a new demand holding only the new keys. */
	@Test
	@DisplayName("Replaces rather than merges keys named on a demand that already names some")
	void shouldReplaceExplainedPrimaryKeysWhenNamedAgain() {
		final TextMatchesOccurrenceDemand first = of(EXPLAINED_ENTITIES).withExplainedPrimaryKeys(1, 2);

		final TextMatchesOccurrenceDemand second = first.withExplainedPrimaryKeys(3);

		assertArrayEquals(new int[]{3}, second.getExplainedPrimaryKeys());
		assertArrayEquals(new int[]{1, 2}, first.getExplainedPrimaryKeys());
		assertTrue(second.contains(EXPLAINED_ENTITIES));
	}

	/** The input can only accompany the explained-entities output. */
	@Test
	@DisplayName("Rejects primary keys without their output")
	void shouldThrowExceptionWhenKeysComeWithoutTheirOutput() {
		assertThrows(GenericEvitaInternalError.class, () -> of(RANKING).withExplainedPrimaryKeys(1));
	}

	/** Adding the input requires at least one key. */
	@Test
	@DisplayName("Rejects an empty explained-primary-key input")
	void shouldThrowExceptionWhenNoExplainedPrimaryKeyIsGiven() {
		assertThrows(GenericEvitaInternalError.class, () -> of(EXPLAINED_ENTITIES).withExplainedPrimaryKeys());
	}

	/** Either output enables ranking capture and occurrence formulas alone do not enable it. */
	@Test
	@DisplayName("Enables ranking capture for ranking or explained entities")
	void shouldCaptureRankingForEitherOutput() {
		assertFalse(NONE.capturesRanking());
		assertFalse(of(OCCURRENCE_FORMULAS).capturesRanking());
		assertTrue(of(RANKING).capturesRanking());
		assertTrue(of(EXPLAINED_ENTITIES).capturesRanking());
		assertTrue(of(RANKING, EXPLAINED_ENTITIES).capturesRanking());
	}

	/** Every demand without explicit key input uses the shared empty array. */
	@Test
	@DisplayName("Shares the empty key array when no primary keys are named")
	void shouldShareTheEmptyKeysWhenNoneAreNamed() {
		assertSame(NONE, of());
		assertSame(ArrayUtils.EMPTY_INT_ARRAY, NONE.getExplainedPrimaryKeys());
		assertSame(ArrayUtils.EMPTY_INT_ARRAY, of(RANKING).getExplainedPrimaryKeys());
		assertSame(ArrayUtils.EMPTY_INT_ARRAY, of(EXPLAINED_ENTITIES).getExplainedPrimaryKeys());
		assertSame(ArrayUtils.EMPTY_INT_ARRAY, of(OCCURRENCE_FORMULAS).getExplainedPrimaryKeys());
	}
}
