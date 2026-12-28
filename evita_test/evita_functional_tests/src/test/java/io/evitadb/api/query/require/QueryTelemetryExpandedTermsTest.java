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

import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.Serializable;

import static io.evitadb.api.query.QueryConstraints.expandedTerms;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.REQUIRE;
import static org.junit.jupiter.api.Assertions.*;

/** Tests the value and copy contracts of {@link QueryTelemetryExpandedTerms}. */
@DisplayName("QueryTelemetryExpandedTerms constraint")
@Tag(CONTRACT)
@Tag(REQUIRE)
@Tag(FULLTEXT)
class QueryTelemetryExpandedTermsTest {

	/** Checks the public factory and the constraint it creates. */
	@Nested
	@DisplayName("Construction and representation")
	class Construction {

		/** A limit of zero is a complete listing option. */
		@Test
		@DisplayName("Keeps zero as an applicable option")
		void shouldBeApplicableWhenLimitIsZero() {
			final QueryTelemetryExpandedTerms option = expandedTerms(0);
			assertTrue(option.isApplicable());
			assertEquals(0, option.getLimit());
			assertEquals("expandedTerms(0)", option.toString());
		}

		/** Value equality includes the limit and the text represents it. */
		@Test
		@DisplayName("Compares options by the limit and includes it in the string form")
		void shouldCompareEqualWhenLimitsMatch() {
			final QueryTelemetryExpandedTerms first = expandedTerms(5);
			final QueryTelemetryExpandedTerms second = expandedTerms(5);
			assertNotSame(first, second);
			assertEquals(first, second);
			assertEquals(first.hashCode(), second.hashCode());
			assertEquals(5, first.getLimit());
			assertEquals("expandedTerms(5)", first.toString());
			assertNotEquals(first, expandedTerms(0));
		}

		/** The nullable factory lets the parent use its default. */
		@Test
		@DisplayName("Omits the option for a null limit")
		void shouldOmitOptionWhenLimitIsNull() {
			assertNull(expandedTerms(null));
		}

		/** A negative limit is a usage error naming the constraint. */
		@Test
		@DisplayName("Rejects negative limits")
		void shouldRejectOptionWhenLimitIsNegative() {
			final EvitaInvalidUsageException error = assertThrows(
				EvitaInvalidUsageException.class, () -> expandedTerms(-1)
			);
			assertTrue(error.getMessage().contains("`expandedTerms`"));
		}
	}

	/** Checks the premises and value validation for replacement arguments. */
	@Nested
	@DisplayName("Copies")
	class Copies {

		/** A single non-negative integer replaces the original limit. */
		@Test
		@DisplayName("Uses the new limit from a single integer")
		void shouldReplaceLimitWhenClonedWithOneInteger() {
			assertEquals(expandedTerms(0), expandedTerms(5).cloneWithArguments(new Serializable[]{0}));
		}

		/** Other argument shapes violate the clone premise. */
		@Test
		@DisplayName("Rejects missing, extra and non-integer clone arguments")
		void shouldRejectCopyWhenArgumentsAreInvalid() {
			final QueryTelemetryExpandedTerms option = expandedTerms(5);
			assertThrows(GenericEvitaInternalError.class, () -> option.cloneWithArguments(new Serializable[0]));
			assertThrows(GenericEvitaInternalError.class, () -> option.cloneWithArguments(new Serializable[]{1, 2}));
			assertThrows(GenericEvitaInternalError.class, () -> option.cloneWithArguments(new Serializable[]{1L}));
			assertThrows(GenericEvitaInternalError.class, () -> option.cloneWithArguments(new Serializable[]{null}));
		}

		/** A replacement limit is validated by the same constructor. */
		@Test
		@DisplayName("Rejects a negative replacement limit")
		void shouldRejectCopyWhenReplacementLimitIsNegative() {
			assertThrows(EvitaInvalidUsageException.class,
				() -> expandedTerms(5).cloneWithArguments(new Serializable[]{-1}));
		}
	}
}
