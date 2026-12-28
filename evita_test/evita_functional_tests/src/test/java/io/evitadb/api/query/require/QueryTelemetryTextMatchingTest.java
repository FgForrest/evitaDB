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

import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.Serializable;

import static io.evitadb.api.query.QueryConstraints.expandedTerms;
import static io.evitadb.api.query.QueryConstraints.plan;
import static io.evitadb.api.query.QueryConstraints.textMatching;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.REQUIRE;
import static org.junit.jupiter.api.Assertions.*;

/** Tests the construction and rewrite contracts of {@link QueryTelemetryTextMatching}. */
@DisplayName("QueryTelemetryTextMatching constraint")
@Tag(CONTRACT)
@Tag(REQUIRE)
@Tag(FULLTEXT)
class QueryTelemetryTextMatchingTest {

	/** Checks the requirement as it is built through its public factory. */
	@Nested
	@DisplayName("Construction and representation")
	class Construction {

		/** A bare part remains applicable and uses the default limit. */
		@Test
		@DisplayName("Uses the default listing limit when the option is omitted")
		void shouldUseDefaultLimitWhenBare() {
			final QueryTelemetryTextMatching bare = textMatching();
			assertTrue(bare.isApplicable());
			assertEquals(20, bare.getExpandedTermsLimit());
			assertEquals(0, bare.getRequirements().length);
			assertEquals("textMatching()", bare.toString());
		}

		/** An explicit limit is represented by a typed child, including when it is zero. */
		@Test
		@DisplayName("Retains the supplied listing option and its exact value")
		void shouldUseExplicitLimitWhenChildIsPresent() {
			final QueryTelemetryTextMatching limited = textMatching(expandedTerms(5));
			assertTrue(limited.isApplicable());
			assertArrayEquals(
				new QueryTelemetryTextMatchingRequireConstraint[]{expandedTerms(5)}, limited.getRequirements()
			);
			assertEquals(5, limited.getExpandedTermsLimit());
			assertEquals(0, textMatching(expandedTerms(0)).getExpandedTermsLimit());
			assertEquals("textMatching(expandedTerms(5))", limited.toString());
		}

		/** Optional child factories can yield null without changing the container. */
		@Test
		@DisplayName("Omits null children and treats a null array as empty")
		void shouldOmitChildrenWhenNull() {
			assertEquals(textMatching(), textMatching((QueryTelemetryTextMatchingRequireConstraint[]) null));
			assertEquals(textMatching(), textMatching(expandedTerms(null)));
			assertEquals(textMatching(expandedTerms(5)), textMatching(null, expandedTerms(5), null));
		}

		/** Child values participate in equality and hashing. */
		@Test
		@DisplayName("Compares requests by their listing options")
		void shouldCompareEqualWhenChildrenMatch() {
			final QueryTelemetryTextMatching first = textMatching(expandedTerms(5));
			final QueryTelemetryTextMatching second = textMatching(expandedTerms(5));
			assertNotSame(first, second);
			assertEquals(first, second);
			assertEquals(first.hashCode(), second.hashCode());
			assertNotEquals(first, textMatching(expandedTerms(0)));
			assertNotEquals(first, textMatching());
		}

		/** Only one listing option of each name is accepted. */
		@Test
		@DisplayName("Rejects repeated listing options")
		void shouldRejectChildrenWhenTheirNamesRepeat() {
			final EvitaInvalidUsageException error = assertThrows(
				EvitaInvalidUsageException.class,
				() -> textMatching(expandedTerms(1), expandedTerms(2))
			);
			assertTrue(error.getMessage().contains("`expandedTerms`"));
		}
	}

	/** Checks the copies made by generic tree rewrites. */
	@Nested
	@DisplayName("Copies")
	class Copies {

		/** Cloning arguments preserves the child and copying children sets a new limit. */
		@Test
		@DisplayName("Keeps the option until the child is explicitly replaced")
		void shouldPreserveRequirementsWhenClonedWithArguments() {
			final QueryTelemetryTextMatching original = textMatching(expandedTerms(5));
			assertEquals(original, original.cloneWithArguments(new Serializable[0]));
			assertEquals(original, original.cloneWithArguments(new Serializable[]{8}));
			assertEquals(
				textMatching(expandedTerms(0)),
				original.getCopyWithNewChildren(new RequireConstraint[]{expandedTerms(0)}, new Constraint<?>[0])
			);
		}

		/** The generic copy path validates child types and repetition. */
		@Test
		@DisplayName("Rejects foreign and repeated children in tree rewrites")
		void shouldRejectCopiesWhenReplacementChildrenAreInvalid() {
			assertThrows(EvitaInvalidUsageException.class, () -> textMatching().getCopyWithNewChildren(
				new RequireConstraint[]{plan()}, new Constraint<?>[0]
			));
			assertThrows(EvitaInvalidUsageException.class, () -> textMatching().getCopyWithNewChildren(
				new RequireConstraint[]{expandedTerms(1), expandedTerms(2)}, new Constraint<?>[0]
			));
			assertThrows(GenericEvitaInternalError.class, () -> textMatching().getCopyWithNewChildren(
				new RequireConstraint[0], new Constraint<?>[]{plan()}
			));
		}
	}
}
