/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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
import io.evitadb.api.query.ConstraintVisitor;
import io.evitadb.api.query.QueryConstraints;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.exception.EvitaInvalidUsageException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.explainMissingPrimaryKeys;
import static io.evitadb.api.query.QueryConstraints.expandedTerms;
import static io.evitadb.api.query.QueryConstraints.page;
import static io.evitadb.api.query.QueryConstraints.plan;
import static io.evitadb.api.query.QueryConstraints.queryTelemetry;
import static io.evitadb.api.query.QueryConstraints.require;
import static io.evitadb.api.query.QueryConstraints.textMatching;
import static io.evitadb.api.query.QueryConstraints.textRanking;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.REQUIRE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link QueryTelemetry} verifying construction, the children that ask for additional parts of the
 * profile, applicability, clone operations, visitor acceptance, and equality contract.
 *
 * @author Jan Novotny (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@DisplayName("QueryTelemetry constraint")
@Tag(CONTRACT)
@Tag(REQUIRE)
class QueryTelemetryTest {

	@Nested
	@DisplayName("Construction and factory methods")
	class ConstructionTest {

		@Test
		@DisplayName("should create no-arg instance via factory")
		void shouldCreateNoArgInstanceViaFactory() {
			final QueryTelemetry telemetry = queryTelemetry();

			assertNotNull(telemetry);
			assertEquals(0, telemetry.getArguments().length);
			assertEquals(0, telemetry.getChildren().length);
			assertEquals(0, telemetry.getRequirements().length);
			assertFalse(telemetry.isPlanRequested());
		}

		@Test
		@DisplayName("should treat a missing child array as no children")
		void shouldTreatMissingChildArrayAsNoChildren() {
			assertEquals(queryTelemetry(), queryTelemetry((QueryTelemetryRequireConstraint[]) null));
			assertEquals(queryTelemetry(), new QueryTelemetry((QueryTelemetryRequireConstraint[]) null));
		}

		@Test
		@DisplayName("should create instance asking for the formula plan")
		void shouldCreateInstanceAskingForTheFormulaPlan() {
			final QueryTelemetry telemetry = queryTelemetry(plan());

			assertArrayEquals(new RequireConstraint[]{plan()}, telemetry.getChildren());
			assertArrayEquals(new QueryTelemetryRequireConstraint[]{plan()}, telemetry.getRequirements());
			assertTrue(telemetry.isPlanRequested());
		}

		@Test
		@DisplayName("should leave null children out")
		void shouldLeaveNullChildrenOut() {
			assertEquals(queryTelemetry(plan()), queryTelemetry(null, plan(), null));
			assertEquals(queryTelemetry(), queryTelemetry((QueryTelemetryRequireConstraint) null));
		}

		@Test
		@DisplayName("should refuse a part of the profile asked for twice")
		void shouldRefuseAPartAskedForTwice() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> queryTelemetry(plan(), plan())
			);
			assertTrue(exception.getMessage().contains("`plan`"), exception.getMessage());
		}

		@Test
		@DisplayName("should refuse two implementations of one part of the profile")
		void shouldRefuseTwoImplementationsOfOnePart() {
			// a part is identified by its name, which is also its key in the external APIs and its EvitaQL form -
			// a second class answering to the same name would print a query the parser refuses
			final QueryTelemetryPlan subclassedPlan = new QueryTelemetryPlan() {
			};
			assertThrows(EvitaInvalidUsageException.class, () -> queryTelemetry(plan(), subclassedPlan));
		}

		@Test
		@DisplayName("should refuse a child that is not a part of the profile")
		void shouldRefuseAChildThatIsNotAPartOfTheProfile() {
			// the typed constructor makes this impossible, but a generic rewrite of the tree passes plain requirements
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> queryTelemetry().getCopyWithNewChildren(
					new RequireConstraint[]{page(1, 20)}, new Constraint<?>[0]
				)
			);
		}

		@Test
		@DisplayName("should refuse a part of the profile asked for twice when rewritten generically")
		void shouldRefuseAPartAskedForTwiceWhenRewrittenGenerically() {
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> queryTelemetry().getCopyWithNewChildren(
					new RequireConstraint[]{plan(), plan()}, new Constraint<?>[0]
				)
			);
		}
	}

	/** Checks text-matching part lookup and placement. */
	@Nested
	@DisplayName("Text matching")
	@Tag(FULLTEXT)
	class TextMatchingPart {

		/** Lookup considers only the direct part, independently of sibling order. */
		@Test
		@DisplayName("Finds the text-matching part in either order beside the plan")
		void shouldFindTextMatchingWhenItIsADirectChild() {
			final QueryTelemetryTextMatching part = textMatching(expandedTerms(5));
			assertNull(queryTelemetry().getTextMatching());
			assertNull(queryTelemetry(plan()).getTextMatching());
			assertSame(part, queryTelemetry(part).getTextMatching());
			assertSame(part, queryTelemetry(plan(), part).getTextMatching());
			assertSame(part, queryTelemetry(part, plan()).getTextMatching());
		}

		/** The listing option belongs to the text-matching container and the part can occur once. */
		@Test
		@DisplayName("Rejects duplicate parts and misplaced listing options")
		void shouldRejectChildrenWhenTextMatchingOptionsAreMisplacedOrRepeated() {
			assertThrows(EvitaInvalidUsageException.class, () -> queryTelemetry(textMatching(), textMatching()));
			assertThrows(EvitaInvalidUsageException.class, () -> queryTelemetry().getCopyWithNewChildren(
				new RequireConstraint[]{expandedTerms(5)}, new Constraint<?>[0]
			));
		}
	}

	/** Checks ranking as a direct, unique telemetry part. */
	@Nested
	@DisplayName("Text ranking")
	@Tag(FULLTEXT)
	class TextRankingPart {

		/** Direct child lookup is independent of the order of the parts. */
		@Test
		@DisplayName("Finds ranking only as a direct telemetry part")
		void shouldRequestRankingWhenRankingIsADirectChild() {
			assertFalse(queryTelemetry().isTextRankingRequested());
			assertFalse(queryTelemetry(plan()).isTextRankingRequested());
			assertFalse(queryTelemetry(textMatching()).isTextRankingRequested());
			assertTrue(queryTelemetry(textRanking()).isTextRankingRequested());
			assertTrue(queryTelemetry(plan(), textRanking()).isTextRankingRequested());
			assertTrue(queryTelemetry(textRanking(), plan()).isTextRankingRequested());
			assertTrue(queryTelemetry(textMatching(expandedTerms(5)), textRanking()).isTextRankingRequested());
			assertTrue(queryTelemetry(textRanking(), textMatching(expandedTerms(5))).isTextRankingRequested());
			assertTrue(queryTelemetry(plan(), textMatching(expandedTerms(5)), textRanking()).isTextRankingRequested());
			assertTrue(queryTelemetry(textRanking(), textMatching(expandedTerms(5)), plan()).isTextRankingRequested());
		}

		/** A direct explanation part survives normalization and other telemetry children. */
		@Test
		@Tag(FULLTEXT)
		void shouldKeepExplainedPrimaryKeysWhenTelemetryIsNormalized() {
			final QueryTelemetryExplainMissingPrimaryKeys part = explainMissingPrimaryKeys(1);
			final Query telemetryOnly = query(collection("product"), require(queryTelemetry(part)));
			assertEquals(telemetryOnly, telemetryOnly.normalizeQuery());
			assertSame(part, queryTelemetry(plan(), part, textRanking()).getExplainMissingPrimaryKeys());
			assertNull(queryTelemetry(plan()).getExplainMissingPrimaryKeys());

			final Query emptyPart = query(collection("product"), require(queryTelemetry(explainMissingPrimaryKeys())));
			assertEquals(query(collection("product"), require(queryTelemetry())), emptyPart.normalizeQuery());
		}

		/** The container refuses two explanation parts even when they name different keys. */
		@Test
		@Tag(FULLTEXT)
		void shouldRejectDuplicateExplanationParts() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> queryTelemetry(explainMissingPrimaryKeys(1), explainMissingPrimaryKeys(2))
			);
			assertTrue(exception.getMessage().contains("explainMissingPrimaryKeys"));
		}

		/** The telemetry container accepts one ranking part and text matching accepts only its own options. */
		@Test
		@DisplayName("Rejects repeated ranking parts and ranking under text matching")
		void shouldRejectRankingWhenDuplicatedOrMisplaced() {
			assertThrows(EvitaInvalidUsageException.class, () -> queryTelemetry(textRanking(), textRanking()));
			assertThrows(EvitaInvalidUsageException.class, () -> textMatching().getCopyWithNewChildren(
				new RequireConstraint[]{textRanking()}, new Constraint<?>[0]
			));
		}
	}

	@Nested
	@DisplayName("Applicability")
	class ApplicabilityTest {

		@Test
		@DisplayName("should always be applicable")
		void shouldAlwaysBeApplicable() {
			assertTrue(queryTelemetry().isApplicable());
			assertTrue(queryTelemetry(plan()).isApplicable());
		}

		@Test
		@DisplayName("should keep a bare queryTelemetry when the query is normalized")
		void shouldKeepABareQueryTelemetryWhenTheQueryIsNormalized() {
			// a container without children is normally dropped by the normalization - this one is a complete request
			final Query normalized = query(collection("product"), require(queryTelemetry())).normalizeQuery();

			assertEquals(queryTelemetry(), QueryUtils.findRequire(normalized, QueryTelemetry.class));
		}

		@Test
		@DisplayName("should keep the requested parts when the query is normalized")
		void shouldKeepTheRequestedPartsWhenTheQueryIsNormalized() {
			final Query normalized = query(collection("product"), require(queryTelemetry(plan()))).normalizeQuery();

			final QueryTelemetry telemetry = QueryUtils.findRequire(normalized, QueryTelemetry.class);
			assertEquals(queryTelemetry(plan()), telemetry);
			assertTrue(telemetry.isPlanRequested());
		}
	}

	@Nested
	@DisplayName("Type and visitor")
	class TypeAndVisitorTest {

		@Test
		@DisplayName("should return RequireConstraint class as type")
		void shouldReturnRequireConstraintClassAsType() {
			assertSame(RequireConstraint.class, QueryConstraints.queryTelemetry().getType());
		}

		@Test
		@DisplayName("should accept visitor")
		void shouldAcceptVisitor() {
			final QueryTelemetry telemetry = queryTelemetry();
			final AtomicReference<Constraint<?>> visited = new AtomicReference<>();
			telemetry.accept(new ConstraintVisitor() {
				@Override
				public void visit(@Nonnull Constraint<?> constraint) {
					visited.set(constraint);
				}
			});

			assertSame(telemetry, visited.get());
		}
	}

	@Nested
	@DisplayName("Clone operations")
	class CloneTest {

		@Test
		@DisplayName("should keep the children when cloned with new arguments")
		void shouldKeepTheChildrenWhenClonedWithNewArguments() {
			final RequireConstraint cloned = queryTelemetry(plan()).cloneWithArguments(new Serializable[0]);

			assertEquals(queryTelemetry(plan()), cloned);
			assertTrue(((QueryTelemetry) cloned).isPlanRequested());
		}

		@Test
		@DisplayName("should copy with new children")
		void shouldCopyWithNewChildren() {
			final RequireConstraint withPlan = queryTelemetry().getCopyWithNewChildren(
				new RequireConstraint[]{plan()}, new Constraint<?>[0]
			);
			assertEquals(queryTelemetry(plan()), withPlan);

			final RequireConstraint withoutPlan = queryTelemetry(plan()).getCopyWithNewChildren(
				new RequireConstraint[0], new Constraint<?>[0]
			);
			assertEquals(queryTelemetry(), withoutPlan);
			assertFalse(((QueryTelemetry) withoutPlan).isPlanRequested());
		}
	}

	@Nested
	@DisplayName("String representation")
	class ToStringTest {

		@Test
		@DisplayName("should produce expected toString")
		void shouldProduceExpectedToString() {
			assertEquals("queryTelemetry()", queryTelemetry().toString());
			assertEquals("queryTelemetry(plan())", queryTelemetry(plan()).toString());
		}
	}

	@Nested
	@DisplayName("Equality and hashCode")
	class EqualityTest {

		@Test
		@DisplayName("should conform to equals and hashCode contract")
		void shouldConformToEqualsAndHashContract() {
			assertNotSame(queryTelemetry(), queryTelemetry());
			assertEquals(queryTelemetry(), queryTelemetry());
			assertEquals(queryTelemetry().hashCode(), queryTelemetry().hashCode());
			assertEquals(queryTelemetry(plan()), queryTelemetry(plan()));
			assertEquals(queryTelemetry(plan()).hashCode(), queryTelemetry(plan()).hashCode());
			assertNotEquals(queryTelemetry(), queryTelemetry(plan()));
		}
	}
}
