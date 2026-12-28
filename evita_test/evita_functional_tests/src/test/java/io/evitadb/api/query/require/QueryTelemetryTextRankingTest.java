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

package io.evitadb.api.query.require;

import io.evitadb.api.query.RequireConstraint;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.Serializable;

import static io.evitadb.api.query.QueryConstraints.plan;
import static io.evitadb.api.query.QueryConstraints.textRanking;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.REQUIRE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the no-argument ranking telemetry constraint.
 */
@DisplayName("QueryTelemetryTextRanking constraint")
@Tag(CONTRACT)
@Tag(REQUIRE)
@Tag(FULLTEXT)
class QueryTelemetryTextRankingTest {

	/** Checks creation and applicability of the leaf. */
	@Nested
	@DisplayName("Construction")
	class Construction {

		/** A no-argument ranking leaf is applicable and belongs to the telemetry container. */
		@Test
		@DisplayName("Creates an applicable telemetry part through the factory")
		void shouldBeApplicableWhenCreatedByFactory() {
			final QueryTelemetryTextRanking ranking = textRanking();
			assertNotNull(ranking);
			assertEquals(0, ranking.getArguments().length);
			assertTrue(ranking.isApplicable());
			assertInstanceOf(QueryTelemetryRequireConstraint.class, ranking);
		}
	}

	/** Checks which copies the leaf can make. */
	@Nested
	@DisplayName("Cloning")
	class Cloning {

		/** Generic cloning retains the leaf when given no arguments. */
		@Test
		@DisplayName("Clones with an empty argument array")
		void shouldCloneWhenArgumentsAreEmpty() {
			final RequireConstraint original = textRanking();
			final RequireConstraint cloned = original.cloneWithArguments(new Serializable[0]);
			assertNotSame(original, cloned);
			assertEquals(original, cloned);
		}

		/** The leaf refuses any argument supplied by a generic caller. */
		@Test
		@DisplayName("Refuses a non-empty argument array")
		void shouldRejectCloneWhenArgumentsArePresent() {
			final GenericEvitaInternalError error = assertThrows(
				GenericEvitaInternalError.class, () -> textRanking().cloneWithArguments(new Serializable[]{1})
			);
			assertTrue(error.getMessage().contains("`textRanking`"), error::getMessage);
		}
	}

	/** Checks the EvitaQL spelling and structural equality. */
	@Nested
	@DisplayName("Representation and equality")
	class RepresentationAndEquality {

		/** The leaf prints the EvitaQL name without arguments. */
		@Test
		@DisplayName("Prints the no-argument EvitaQL form")
		void shouldUseEvitaQlNameWhenPrinted() {
			assertEquals("textRanking()", textRanking().toString());
		}

		/** Independently created leaves are equal and remain distinct from the plan part. */
		@Test
		@DisplayName("Equals other ranking leaves and differs from the plan part")
		void shouldEqualOnlyRankingLeavesWhenCompared() {
			assertNotSame(textRanking(), textRanking());
			assertEquals(textRanking(), textRanking());
			assertEquals(textRanking().hashCode(), textRanking().hashCode());
			assertNotEquals(plan(), textRanking());
		}
	}
}
