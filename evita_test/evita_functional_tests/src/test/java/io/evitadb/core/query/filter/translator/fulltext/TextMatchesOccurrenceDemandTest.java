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

import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.ArrayUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.NONE;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.EXPLAINED_ENTITIES;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.OCCURRENCE_FORMULAS;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.RANKING;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.TEXT_MATCHING;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.of;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Tests occurrence demand for text matching, ranking and named primary keys. */
@DisplayName("Text matches occurrence demand")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
class TextMatchesOccurrenceDemandTest {

	/** Checks ranking evidence and its interaction with the text-matching limit. */
	@Nested
	@DisplayName("Ranking")
	class Ranking {

		/** Either request carrying ranking needs the preparation evidence. */
		@Test
		@DisplayName("Collects preparation evidence for ranking alone and with text matching")
		void shouldNeedPreparationEvidenceWhenRankingIsRequested() {
			assertTrue(of(RANKING).needsPreparationEvidence());
			assertTrue(of(TEXT_MATCHING, RANKING).needsPreparationEvidence());
		}

		/** The text-matching output owns its limit even when ranking is requested too. */
		@Test
		@DisplayName("Applies a zero listing limit only when text matching is also requested")
		void shouldKeepBothOutputsWhenListingLimitIsOverridden() {
			final TextMatchesOccurrenceDemand limited = of(TEXT_MATCHING, RANKING).withExpandedTermsLimit(0);
			assertTrue(limited.contains(TEXT_MATCHING));
			assertTrue(limited.contains(RANKING));
			assertEquals(0, limited.getExpandedTermsLimit());
			assertThrows(GenericEvitaInternalError.class, () -> of(RANKING).withExpandedTermsLimit(5));
		}
	}

	/** Checks the default and how it can be overridden. */
	@Nested
	@DisplayName("Expanded terms listing")
	class ListingLimits {

		/** The shared demand and explicitly constructed demands carry the same default. */
		@Test
		@DisplayName("Uses the default limit when no override is supplied")
		void shouldUseDefaultLimitWhenConstructed() {
			assertEquals(20, NONE.getExpandedTermsLimit());
			assertEquals(20, of(TEXT_MATCHING).getExpandedTermsLimit());
		}

		/** Overriding a limit keeps both outputs and the existing evidence decision. */
		@Test
		@DisplayName("Keeps requested outputs and preparation evidence when copying the limit")
		void shouldPreserveOutputsWhenLimitIsChanged() {
			final TextMatchesOccurrenceDemand original = of(OCCURRENCE_FORMULAS, TEXT_MATCHING);
			final TextMatchesOccurrenceDemand limited = original.withExpandedTermsLimit(0);
			assertEquals(0, limited.getExpandedTermsLimit());
			assertEquals(20, original.getExpandedTermsLimit());
			assertTrue(limited.contains(OCCURRENCE_FORMULAS));
			assertTrue(limited.contains(TEXT_MATCHING));
			assertTrue(original.needsPreparationEvidence());
			assertTrue(limited.needsPreparationEvidence());
		}

		/** Both the output and the non-negative value are required for an override. */
		@Test
		@DisplayName("Rejects limits outside the text-matching output and negative limits")
		void shouldRejectOverrideWhenPremisesFail() {
			final TextMatchesOccurrenceDemand formulaOnly = of(OCCURRENCE_FORMULAS);
			assertThrows(GenericEvitaInternalError.class, () -> formulaOnly.withExpandedTermsLimit(5));
			assertThrows(GenericEvitaInternalError.class, () -> NONE.withExpandedTermsLimit(5));
			assertThrows(GenericEvitaInternalError.class, () -> of(TEXT_MATCHING).withExpandedTermsLimit(-1));
			assertFalse(NONE.needsPreparationEvidence());
			assertFalse(formulaOnly.needsPreparationEvidence());
		}
	}

	/** Checks named key input and the shared ranking gate. */
	@Nested
	@DisplayName("Named primary keys")
	class NamedPrimaryKeys {

		/** The entity record alone needs preparation evidence while a request with no outputs does not. */
		@Test
		@DisplayName("Needs preparation evidence when only named keys are explained")
		void shouldNeedPreparationEvidenceWhenOnlyKeysAreExplained() {
			assertTrue(of(EXPLAINED_ENTITIES).withExplainedPrimaryKeys(1).needsPreparationEvidence());
			assertFalse(NONE.needsPreparationEvidence());
		}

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

		/** The engine re-checks the request limit on distinct keys, so repeats do not count against it. */
		@Test
		@DisplayName("Accepts twenty distinct keys with repeats and rejects twenty-one distinct keys")
		void shouldAcceptTwentyDistinctKeysAndRejectTwentyOne() {
			final int[] twentyWithRepeats = IntStream.rangeClosed(1, 22).map(key -> Math.min(key, 20)).toArray();
			final int[] twentyOne = IntStream.rangeClosed(1, 21).toArray();

			final TextMatchesOccurrenceDemand accepted =
				of(EXPLAINED_ENTITIES).withExplainedPrimaryKeys(twentyWithRepeats);
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class, () -> of(EXPLAINED_ENTITIES).withExplainedPrimaryKeys(twentyOne)
			);

			assertArrayEquals(IntStream.rangeClosed(1, 20).toArray(), accepted.getExplainedPrimaryKeys());
			assertTrue(exception.getMessage().contains("at most 20 distinct primary keys, but received 21"));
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

		/** The listing limit and named keys survive both orders of composition. */
		@Test
		void shouldPreserveKeysAndLimitInEitherOrder() {
			final TextMatchesOccurrenceDemand combined = of(TEXT_MATCHING, EXPLAINED_ENTITIES);
			for (final TextMatchesOccurrenceDemand demand : List.of(
				combined.withExpandedTermsLimit(5).withExplainedPrimaryKeys(7, 0, -3, 7),
				combined.withExplainedPrimaryKeys(7, 0, -3, 7).withExpandedTermsLimit(5)
			)) {
				assertEquals(5, demand.getExpandedTermsLimit());
				assertArrayEquals(new int[]{-3, 0, 7}, demand.getExplainedPrimaryKeys());
			}
		}

		/** Classification keeps both the telemetry options and the named keys. */
		@Test
		void shouldPreserveKeysWhenAddingClassification() {
			final TextMatchesOccurrenceDemand demand = of(TEXT_MATCHING, EXPLAINED_ENTITIES)
				.withExpandedTermsLimit(4)
				.withExplainedPrimaryKeys(2, -3, 0)
				.withOccurrenceFormulas();

			assertTrue(demand.contains(OCCURRENCE_FORMULAS));
			assertTrue(demand.contains(TEXT_MATCHING));
			assertTrue(demand.contains(EXPLAINED_ENTITIES));
			assertEquals(4, demand.getExpandedTermsLimit());
			assertArrayEquals(new int[]{-3, 0, 2}, demand.getExplainedPrimaryKeys());
		}
	}
}
