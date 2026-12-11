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

package io.evitadb.api.requestResponse.extraResult;

import io.evitadb.api.requestResponse.extraResult.EntityExplanation.*;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState.IN_RESULT_OFF_PAGE;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason.*;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.*;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Checks the entity explanation's text form and invariants with hand-built evidence. */
@DisplayName("Entity explanation")
@Tag(CONTRACT)
@Tag(QUERY)
@Tag(FULLTEXT)
class EntityExplanationTest {

	/** Each ordering row prints the first applicable description. */
	@Test
	@DisplayName("Prints each ordering outcome and omits the rank for unranked keys")
	void shouldRenderOrderingRowsWhenEvidenceVaries() {
		final TextScore score = new TextScore(1, 0, 0, new BigDecimal("2.500"));
		final EntityExplanation explanation = new EntityExplanation(List.of(new ExplainedEntity(
			7, IN_RESULT_OFF_PAGE, LIVE, null, List.of(), 0, List.of(), List.of(
				new OrderingRank(0, 1, NOT_REACHED, false, false, false, null, null, null, 0, null),
				new OrderingRank(1, null, NO_TEXT_SOURCE, false, false, false, null, null, null, null, null),
				new OrderingRank(2, 1, NOT_REACHED, false, false, false, null, null, null, null, null),
				new OrderingRank(3, 1, NO_WINDOW, true, false, true, null, null, null, null, null),
				new OrderingRank(4, 1, NO_WINDOW, false, false, false, null, null, null, null, null),
				new OrderingRank(5, null, NO_CANDIDATES, false, false, false, null, null, null, null, null),
				new OrderingRank(6, null, NOTHING_IN_SCOPE, true, false, true, null, null, null, null, null),
				new OrderingRank(7, null, RANKED, true, false, false, null, null, null, null, null),
				new OrderingRank(8, null, NONE_MATCHED, true, true, true, null, null, null, null, null),
				new OrderingRank(9, null, RANKED, true, true, false, null, null, null, null, null),
				new OrderingRank(10, null, RANKED, true, true, false, 1, 2, score, null, null),
				new OrderingRank(11, null, RANKED, true, true, false, 4, null, score, null, null)
			)
		)));
		assertEquals("""
			#7 IN_RESULT_OFF_PAGE · scope LIVE · taken by segment 0
			  ordering 0 (segment 1, NOT_REACHED) · taken by segment 0
			  ordering 1 (NO_TEXT_SOURCE)
			  ordering 2 (segment 1, NOT_REACHED)
			  ordering 3 (segment 1, NO_WINDOW) · handed on
			  ordering 4 (segment 1, NO_WINDOW)
			  ordering 5 (NO_CANDIDATES) · not received
			  ordering 6 (NOTHING_IN_SCOPE) · outside its scopes, handed on
			  ordering 7 (RANKED) · outside its scopes
			  ordering 8 (NONE_MATCHED) · scored nothing, handed on
			  ordering 9 (RANKED) · scored nothing, window full
			  ordering 10 (RANKED) · rank 1 · position 2 · words 1, typos 0, inexact 0, strength 2.5
			  ordering 11 (RANKED) · rank 4 · words 1, typos 0, inexact 0, strength 2.5
			""", explanation.toString());
	}

	/** The segment line distinguishes every reason and preserves uncertainty about a full limit. */
	@Test
	@DisplayName("Prints every segment reason, including a full limit with unknown sortability")
	void shouldRenderSegmentReasonsWhenSegmentsLeaveTheKeyBehind() {
		final EntityExplanation explanation = new EntityExplanation(List.of(new ExplainedEntity(
			7, IN_RESULT_OFF_PAGE, LIVE, null, List.of(), 6, List.of(
				new NotTakenBy(0, FILTER, null), new NotTakenBy(1, LIMIT, true), new NotTakenBy(2, LIMIT, null),
				new NotTakenBy(3, NOT_SORTABLE, false), new NotTakenBy(4, NOT_RECEIVED, null),
				new NotTakenBy(5, NOT_ASSESSED, null)
			), List.of()
		)));
		assertEquals("""
			#7 IN_RESULT_OFF_PAGE · scope LIVE · taken by segment 6
			  not taken by segment 0: failed its filter · segment 1: limit full · \
			segment 2: limit full (sortability not established) · segment 3: cannot sort it · \
			segment 4: never received it · segment 5: not assessed
			""", explanation.toString());
	}

	/** The first differing lane wins, followed by the primary-key tie-breaker. */
	@Test
	@DisplayName("Names the deciding lane with the on-page value first")
	void shouldNameDecidingLaneWhenComparingWithLastOnPage() {
		final TextScore onPage = new TextScore(2, 1, 1, new BigDecimal("2.00"));
		final List<TextScore> lowerScores = List.of(
			new TextScore(1, 2, 2, BigDecimal.ONE),
			new TextScore(2, 2, 2, BigDecimal.ONE),
			new TextScore(2, 1, 2, BigDecimal.ONE),
			new TextScore(2, 1, 1, BigDecimal.ONE),
			new TextScore(2, 1, 1, BigDecimal.valueOf(2))
		);
		final List<String> decisions = List.of(
			"decided by quality: words 2/? vs 1/?",
			"decided by quality: typos 1 vs 2",
			"decided by quality: inexact words 1 vs 2",
			"same quality, decided by strength: 2 vs 1",
			"same quality and strength, decided by primary key: #3 before #7"
		);
		for (int i = 0; i < decisions.size(); i++) {
			final EntityExplanation explanation = new EntityExplanation(List.of(new ExplainedEntity(
				7, IN_RESULT_OFF_PAGE, LIVE, null, List.of(), null, List.of(),
				List.of(makeComparisonRow(onPage, lowerScores.get(i)))
			)));
			assertEquals("    last on the page: #3 · rank 2 · position 3 · words 2, typos 1, inexact 1, strength 2 · " +
				decisions.get(i), explanation.toString().lines().toList().getLast());
		}
	}

	/** Placement and exclusion states cannot carry either kind of off-page evidence. */
	@Test
	@DisplayName("Rejects each kind of off-page detail on all other entity states")
	void shouldRejectOffPageDetailsWhenKeyHasAnotherState() {
		final OrderingRank ordering =
			new OrderingRank(0, null, NOT_REACHED, false, false, false, null, null, null, null, null);
		for (final EntityState state : EntityState.values()) {
			if (state != IN_RESULT_OFF_PAGE) {
				assertThrows(GenericEvitaInternalError.class, () -> new ExplainedEntity(
					7, state, LIVE, null, List.of(), 0, List.of(), List.of()
				));
				assertThrows(GenericEvitaInternalError.class, () -> new ExplainedEntity(
					7, state, LIVE, null, List.of(), null, List.of(new NotTakenBy(0, FILTER, null)), List.of()
				));
				assertThrows(GenericEvitaInternalError.class, () -> new ExplainedEntity(
					7, state, LIVE, null, List.of(), null, List.of(), List.of(ordering)
				));
			}
		}
	}

	/** A comparison needs a rank beyond a page boundary and the score must agree with the rank. */
	@Test
	@DisplayName("Rejects inconsistent ranks, scores, positions and comparisons")
	void shouldRejectInvalidScoreOrPageComparisonWhenConstructingOrderingRank() {
		final TextScore score = new TextScore(1, 0, 0, BigDecimal.ONE);
		final LastOnPage last = new LastOnPage(3, 2, 3, score);
		assertThrows(GenericEvitaInternalError.class,
			() -> new OrderingRank(0, null, RANKED, true, true, false, 3, null, null, null, null));
		assertThrows(GenericEvitaInternalError.class,
			() -> new OrderingRank(0, null, RANKED, true, true, false, null, null, score, null, null));
		assertThrows(GenericEvitaInternalError.class,
			() -> new OrderingRank(0, null, RANKED, true, true, false, 0, null, score, null, null));
		assertThrows(GenericEvitaInternalError.class,
			() -> new OrderingRank(0, null, RANKED, true, true, false, null, null, null, null, last));
		assertThrows(GenericEvitaInternalError.class,
			() -> new OrderingRank(0, null, RANKED, true, true, false, 3, 3, score, null, last));
		assertThrows(GenericEvitaInternalError.class,
			() -> new OrderingRank(0, null, RANKED, true, true, false, 2, null, score, null, last));
		assertThrows(GenericEvitaInternalError.class,
			() -> new OrderingRank(0, null, RANKED, true, true, false, 1, null, score, null, last));
	}

	/** The comparison's rank and position are both one-based. */
	@Test
	@DisplayName("Rejects zero rank and zero position for the last entity on the page")
	void shouldRejectNonPositiveRankOrPositionWhenConstructingLastOnPage() {
		final TextScore score = new TextScore(1, 0, 0, BigDecimal.ONE);
		assertAll(
			() -> assertThrows(GenericEvitaInternalError.class, () -> new LastOnPage(3, 0, 1, score), "rank 0"),
			() -> assertThrows(GenericEvitaInternalError.class, () -> new LastOnPage(3, 1, 0, score), "position 0")
		);
	}

	/** An ordering row's position belongs to a ranked key and is one-based. */
	@Test
	@DisplayName("Rejects a zero, negative or rankless position for an ordering row")
	void shouldRejectNonPositiveOrRanklessPositionWhenConstructingOrderingRank() {
		final TextScore score = new TextScore(1, 0, 0, BigDecimal.ONE);
		assertAll(
			() -> assertThrows(GenericEvitaInternalError.class,
				() -> new OrderingRank(0, null, RANKED, true, true, false, 2, 0, score, null, null), "position 0"),
			() -> assertThrows(GenericEvitaInternalError.class,
				() -> new OrderingRank(0, null, RANKED, true, true, false, 2, -1, score, null, null), "position -1"),
			() -> assertThrows(GenericEvitaInternalError.class,
				() -> new OrderingRank(0, null, RANKED, true, true, false, null, 3, null, null, null), "no rank")
		);
	}

	/** Sortability must support the segment reason. */
	@Test
	@DisplayName("Rejects sortability that contradicts the segment reason")
	void shouldRejectIncompatibleSortabilityWhenConstructingSegmentReason() {
		assertThrows(GenericEvitaInternalError.class, () -> new NotTakenBy(0, NOT_SORTABLE, true));
		assertThrows(GenericEvitaInternalError.class, () -> new NotTakenBy(0, NOT_SORTABLE, null));
		assertThrows(GenericEvitaInternalError.class, () -> new NotTakenBy(0, LIMIT, false));
	}

	/** Mutating the caller's lists does not change the stored evidence, whose lists are also unmodifiable. */
	@Test
	@DisplayName("Copies the evidence lists and rejects mutations through record accessors")
	void shouldFreezeEvidenceWhenInputListsAreChanged() {
		final NotTakenBy segment = new NotTakenBy(0, NOT_ASSESSED, null);
		final OrderingRank ordering =
			new OrderingRank(0, null, NOT_REACHED, false, false, false, null, null, null, null, null);
		final List<NotTakenBy> segments = new ArrayList<>(List.of(segment));
		final List<OrderingRank> orderings = new ArrayList<>(List.of(ordering));
		final ExplainedEntity key = new ExplainedEntity(
			7, IN_RESULT_OFF_PAGE, LIVE, null, List.of(), null, segments, orderings
		);
		final List<ExplainedEntity> keys = new ArrayList<>(List.of(key));
		final EntityExplanation record = new EntityExplanation(keys);
		segments.clear();
		orderings.clear();
		keys.clear();
		assertEquals(List.of(segment), key.notTakenBy());
		assertEquals(List.of(ordering), key.orderings());
		assertEquals(List.of(key), record.entities());
		assertThrows(UnsupportedOperationException.class, () -> key.notTakenBy().clear());
		assertThrows(UnsupportedOperationException.class, () -> key.orderings().clear());
		assertThrows(UnsupportedOperationException.class, () -> record.entities().clear());
	}

	/** The telemetry root indents the key, ordering row and comparison at their respective levels. */
	@Test
	@DisplayName("Prints nested evidence within the telemetry root")
	void shouldRenderOffPageExplanationWhenAttachedToTelemetry() {
		final TextScore score = new TextScore(1, 0, 0, BigDecimal.ONE);
		final EntityExplanation explanation = new EntityExplanation(List.of(new ExplainedEntity(
			7, IN_RESULT_OFF_PAGE, LIVE, null, List.of(), null, List.of(new NotTakenBy(0, LIMIT, true)),
			List.of(makeComparisonRow(score, score))
		)));
		assertEquals("""
			OVERALL: 0
			   · explainedEntities:
			     #7 IN_RESULT_OFF_PAGE · scope LIVE
			       not taken by segment 0: limit full
			       ordering 0 (segment 0, RANKED) · rank 3 · words 1, typos 0, inexact 0, strength 1
			         last on the page: #3 · rank 2 · position 3 · words 1, typos 0, inexact 0, strength 1 · \
			same quality and strength, decided by primary key: #3 before #7
			""",
			QueryTelemetry.root(QueryTelemetry.QueryPhase.OVERALL).recordExplainedEntities(explanation).toString()
		);
	}

	/**
	 * Builds an ordering row with a page boundary and an off-page key ranked immediately after it.
	 *
	 * @param onPage score of the last entity this ordering wrote
	 * @param offPage score of the key ranked outside the window
	 * @return the row for the off-page key
	 */
	@Nonnull
	private static OrderingRank makeComparisonRow(@Nonnull TextScore onPage, @Nonnull TextScore offPage) {
		return new OrderingRank(
			0, 0, RANKED, true, true, false, 3, null, offPage, null, new LastOnPage(3, 2, 3, onPage)
		);
	}
}
