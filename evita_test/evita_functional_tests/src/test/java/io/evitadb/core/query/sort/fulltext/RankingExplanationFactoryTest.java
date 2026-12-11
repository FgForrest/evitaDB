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

package io.evitadb.core.query.sort.fulltext;

import io.evitadb.api.requestResponse.extraResult.RankingExplanation.PolicyPlace;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;

import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin.QUERY;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin.SCHEMA;
import static io.evitadb.api.requestResponse.schema.FulltextFieldKind.ATTRIBUTE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises policy weight agreement across copies of one source. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@DisplayName("Ranking policy place merge")
class RankingExplanationFactoryTest {

	/** Checks which entry survives when a later copy of the same source and place is seen in scope order. */
	@Nested
	@DisplayName("Filling a missing weight")
	class MissingPolicyWeights {

		/** A copy that retained terms at the place supplies the weight the first entry lacks. */
		@Test
		@DisplayName("Takes the copy when it retained terms and resolved the missing weight")
		void shouldTakeCopyWhenRetainedCopyResolvesMissingWeight() {
			final PolicyPlace first = place(null, SCHEMA);
			final PolicyPlace copy = place("0.125", SCHEMA);

			assertSame(copy, RankingExplanationFactory.mergePolicyPlace(first, copy, true));
		}

		/** A weight of a copy that retained no term at the place is not the weight the ranking used. */
		@Test
		@DisplayName("Keeps the unresolved entry when the resolving copy retained no term")
		void shouldKeepFirstWhenResolvingCopyRetainedNoTerm() {
			final PolicyPlace first = place(null, SCHEMA);

			assertSame(first, RankingExplanationFactory.mergePolicyPlace(first, place("0.125", SCHEMA), false));
		}

		/** An unresolved copy neither replaces nor contradicts a resolved entry. */
		@Test
		@DisplayName("Keeps the resolved entry when the copy has no weight")
		void shouldKeepFirstWhenCopyHasNoWeight() {
			final PolicyPlace first = place("0.125", SCHEMA);

			assertSame(first, RankingExplanationFactory.mergePolicyPlace(first, place(null, QUERY), true));
		}

		/** Two unresolved copies keep the first-discovered entry. */
		@Test
		@DisplayName("Keeps the first entry when neither copy has a weight")
		void shouldKeepFirstWhenNeitherCopyHasWeight() {
			final PolicyPlace first = place(null, SCHEMA);

			assertSame(first, RankingExplanationFactory.mergePolicyPlace(first, place(null, SCHEMA), true));
		}
	}

	/** Checks that resolved copies of one source and place must agree on the effective weight and its origin. */
	@Nested
	@DisplayName("Agreement of resolved copies")
	class ResolvedPolicyWeights {

		/** Decimal weights compare by value, so a different scale of the same weight is no conflict. */
		@Test
		@DisplayName("Keeps the first entry when the copy has the same weight at another scale")
		void shouldKeepFirstWhenCopyAgreesAtDifferentScale() {
			final PolicyPlace first = place("0.125", SCHEMA);

			assertSame(first, RankingExplanationFactory.mergePolicyPlace(first, place("0.1250", SCHEMA), true));
		}

		/** A copy resolving a different weight means the copies were scored under different policies. */
		@Test
		@DisplayName("Rejects a copy with a conflicting weight")
		void shouldThrowExceptionWhenCopyWeightConflicts() {
			assertConflict(place("0.25", SCHEMA), "0.25 (SCHEMA)");
		}

		/** A copy resolving the same weight from a different origin is a conflict too. */
		@Test
		@DisplayName("Rejects a copy with the same weight from a conflicting origin")
		void shouldThrowExceptionWhenCopyOriginConflicts() {
			assertConflict(place("0.125", QUERY), "0.125 (QUERY)");
		}
	}

	/** Checks that a conflicting copy reports both weights, their origins and the affected source and place. */
	private static void assertConflict(@Nonnull PolicyPlace copy, @Nonnull String description) {
		final GenericEvitaInternalError error = assertThrows(GenericEvitaInternalError.class,
			() -> RankingExplanationFactory.mergePolicyPlace(place("0.125", SCHEMA), copy, true));

		assertEquals("Conflicting policy weights for source 4, place body (id 2): 0.125 (SCHEMA) and " +
			description + ".", error.getMessage());
	}

	/** Builds one scope copy of the same policy place. */
	@Nonnull
	private static PolicyPlace place(@Nullable String weight, @Nonnull WeightOrigin origin) {
		return new PolicyPlace(4, 2, null, ATTRIBUTE, null, "body",
			weight == null ? null : new BigDecimal(weight), origin);
	}
}
