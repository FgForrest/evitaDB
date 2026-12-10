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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.NONE;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.OCCURRENCE_FORMULAS;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.RANKING;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.TEXT_MATCHING;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.of;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Tests how occurrence demands carry the limit for text-matching telemetry. */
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
}
