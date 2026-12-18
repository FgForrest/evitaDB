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
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.MAX_TERMS_PER_PLACE;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState.*;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason.*;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus.*;
import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.*;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason.NO_CURRENT_PLACE;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate.*;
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
			), List.of()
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
			), List.of(), List.of()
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
				List.of(makeComparisonRow(onPage, lowerScores.get(i))), List.of()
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
					7, state, LIVE, null, List.of(), 0, List.of(), List.of(), List.of()
				));
				assertThrows(GenericEvitaInternalError.class, () -> new ExplainedEntity(
					7, state, LIVE, null, List.of(), null, List.of(new NotTakenBy(0, FILTER, null)),
					List.of(), List.of()
				));
				assertThrows(GenericEvitaInternalError.class, () -> new ExplainedEntity(
					7, state, LIVE, null, List.of(), null, List.of(), List.of(ordering), List.of()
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
			7, IN_RESULT_OFF_PAGE, LIVE, null, List.of(), null, segments, orderings, List.of()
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
			List.of(makeComparisonRow(score, score)), List.of()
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

	/** Renders every available status, word class, cut fate and kind of skipped field. */
	@Test
	@DisplayName("Prints text sources, words and skipped places in the telemetry root")
	void shouldRenderTextSourcesWhenEvidenceVaries() {
		final String path = "filterBy › textMatches";
		final List<TextSource> sources = List.of(
			new TextSource(0, path, "lamp\r\nshade", MATCHED, null, List.of(
				new SourceWord(0, "lamp", EXACT, List.of(), List.of(), List.of()),
				new SourceWord(1, "shade", PREFIX, List.of(), List.of(), List.of()),
				new SourceWord(3, "holder", FUZZY, List.of(), List.of(), List.of())
			), List.of()),
			new TextSource(1, path, "lamp shade", WORDS_MISSING, null, List.of(
				new SourceWord(0, "lamp", null, List.of(
					new CutTerm(0, "lump", FUZZY, 1, CUT_BY_BUDGET),
					new CutTerm(1, "lamps", PREFIX, 0, COMPLETION_WITHDRAWN),
					new CutTerm(0, "limp", FUZZY, 1, EXACT_PART_DROP)
				), List.of(), List.of()),
				new SourceWord(1, "shade", null, List.of(), List.of(), List.of())
			), List.of(
				new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "title", null),
				new TextPlace(FulltextFieldKind.ASSOCIATED_DATA, null, "notes", null),
				new TextPlace(FulltextFieldKind.REFERENCE_ATTRIBUTE, "label", "caption", null)
			)),
			new TextSource(2, path, "", MATCHES_NOTHING, NO_CURRENT_PLACE, List.of(), List.of()),
			new TextSource(3, "filterBy › referenceHaving › textMatches", "lamp",
				NOT_EVALUATED, null, List.of(), List.of()),
			new TextSource(4, path, "sapphire", MATCHED, null, List.of(), List.of()),
			new TextSource(5, path, "zircon", WORDS_MISSING, null, List.of(), List.of())
		);
		final EntityExplanation record = new EntityExplanation(List.of(new ExplainedEntity(
			7, EXCLUDED_BY_FILTER, LIVE, null, List.of(), null, List.of(), List.of(), sources
		)));
		assertEquals("""
			OVERALL: 0
			   · explainedEntities:
			     #7 EXCLUDED_BY_FILTER · scope LIVE
			       textMatches('lamp\\r\\nshade') · source 0 · filterBy › textMatches · MATCHED
			         word 1 "lamp": EXACT
			         word 2 "shade": PREFIX
			         word 4 "holder": FUZZY
			       textMatches('lamp shade') · source 1 · filterBy › textMatches · WORDS_MISSING
			         word 1 "lamp": missing · would have matched: FUZZY lump d=1 CUT_BY_BUDGET, \
			part 1 · PREFIX lamps d=0 COMPLETION_WITHDRAWN, FUZZY limp d=1 EXACT_PART_DROP
			         word 2 "shade": missing
			         OUTDATED place title: holds text, not searched
			         OUTDATED place notes (associated data): holds text, not searched
			         OUTDATED place label.caption: holds text, not searched
			       textMatches('') · source 2 · filterBy › textMatches · MATCHES_NOTHING (NO_CURRENT_PLACE)
			       textMatches('lamp') · source 3 · filterBy › referenceHaving › textMatches · NOT_EVALUATED
			       textMatches('sapphire') · source 4 · filterBy › textMatches · MATCHED · detail not recorded
			       textMatches('zircon') · source 5 · filterBy › textMatches · WORDS_MISSING · detail not recorded
			""", QueryTelemetry.root(QueryTelemetry.QueryPhase.OVERALL).recordExplainedEntities(record).toString());
	}

	/** Only keys that reach the filter checks can carry text details. */
	@Test
	@DisplayName("Rejects text sources when the entity state does not carry text details")
	void shouldRejectTextSourcesWhenTheEntityStateDoesNotSupportThem() {
		final TextSource source = new TextSource(0, "filterBy › textMatches", "lamp",
			MATCHED, null, List.of(), List.of());
		for (final EntityState state : List.of(PRIMARY_KEY_ABSENT, NOT_IN_SCOPE, NO_VALUES_IN_LOCALE)) {
			assertThrows(GenericEvitaInternalError.class, () -> new ExplainedEntity(
				7, state, LIVE, null, List.of(), null, List.of(), List.of(), List.of(source)
			));
		}
	}

	/** Each source premise fails independently when its status, word ids or cut terms contradict it. */
	@Test
	@DisplayName("Rejects inconsistent statuses, word ids and cut terms")
	void shouldRejectSourceEvidenceWhenItIsInconsistent() {
		final String path = "filterBy › textMatches";
		final SourceWord hit = new SourceWord(0, "lamp", EXACT, List.of(), List.of(), List.of());
		final SourceWord miss = new SourceWord(1, "shade", null, List.of(), List.of(), List.of());
		final CutTerm cut = new CutTerm(0, "lump", FUZZY, 1, CUT_BY_BUDGET);
		assertAll(
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(-1, path, "lamp", MATCHED, null, List.of(hit), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp", MATCHED, NO_CURRENT_PLACE, List.of(hit), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp", NOT_EVALUATED, null, List.of(hit), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp", MATCHED, null, List.of(hit),
					List.of(new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "title", null)))),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp", MATCHED, null,
					List.of(new SourceWord(-1, "lamp", EXACT, List.of(), List.of(), List.of())), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp lamp", MATCHED, null, List.of(hit, hit), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "shade", MATCHED, null, List.of(miss), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp", WORDS_MISSING, null, List.of(hit), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp", MATCHED, null,
					List.of(new SourceWord(0, "lamp", EXACT, List.of(cut), List.of(), List.of())), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp", WORDS_MISSING, null, List.of(new SourceWord(
					0, "lamp", null, List.of(new CutTerm(-1, "lump", FUZZY, 1, CUT_BY_BUDGET)), List.of(), List.of()
				)), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp", WORDS_MISSING, null, List.of(new SourceWord(
					0, "lamp", null, List.of(new CutTerm(0, "lump", FUZZY, -1, CUT_BY_BUDGET)), List.of(), List.of()
				)), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new TextSource(0, path, "lamp", WORDS_MISSING, null, List.of(new SourceWord(
					0, "lamp", null, List.of(new CutTerm(0, "lump", FUZZY, 1, KEPT)), List.of(), List.of()
				)), List.of()))
		);
	}

	/** Mutating any source list after construction cannot change the published evidence. */
	@Test
	@DisplayName("Copies the text evidence lists into unmodifiable lists")
	void shouldCopyListsWhenTextEvidenceIsConstructed() {
		final CutTerm cut = new CutTerm(0, "lump", FUZZY, 1, CUT_BY_BUDGET);
		final List<CutTerm> cuts = new ArrayList<>(List.of(cut));
		final SourceWord word = new SourceWord(0, "lamp", null, cuts, List.of(), List.of());
		final List<SourceWord> words = new ArrayList<>(List.of(word));
		final TextPlace place = new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "title", null);
		final List<TextPlace> places = new ArrayList<>(List.of(place));
		final TextSource source = new TextSource(
			0, "filterBy › textMatches", "lamp", WORDS_MISSING, null, words, places
		);
		final List<TextSource> sources = new ArrayList<>(List.of(source));
		final ExplainedEntity key = new ExplainedEntity(
			7, FILTER_RESULT_MISMATCH, LIVE, null, List.of(), null, List.of(), List.of(), sources
		);
		cuts.clear();
		words.clear();
		places.clear();
		sources.clear();
		assertEquals(List.of(cut), word.wouldHaveMatched());
		assertEquals(List.of(word), source.words());
		assertEquals(List.of(place), source.outdatedPlaces());
		assertEquals(List.of(source), key.textSources());
		assertThrows(UnsupportedOperationException.class, () -> word.wouldHaveMatched().clear());
		assertThrows(UnsupportedOperationException.class, () -> source.words().clear());
		assertThrows(UnsupportedOperationException.class, () -> source.outdatedPlaces().clear());
		assertThrows(UnsupportedOperationException.class, () -> key.textSources().clear());
	}

	/** Checks each term-count and target boundary independently. */
	@Test
	@DisplayName("Rejects empty or oversized lists, invalid omission counts and mismatched target identities")
	void shouldRejectInconsistentTermEvidenceWhenConstructingPlaceText() {
		final TextPlace own = new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "title", null);
		final TextPlace composed = new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "name", "category");
		final List<String> full = IntStream.range(0, MAX_TERMS_PER_PLACE).mapToObj(Integer::toString).toList();
		assertAll(
			() -> assertEquals(1, new PlaceText(own, null, full, 1).omittedTerms()),
			() -> assertEquals(full, new PlaceText(own, null, full, 0).terms()),
			() -> assertEquals(-1, new PlaceText(composed, -1, List.of("canopy"), 0).target()),
			() -> assertThrows(GenericEvitaInternalError.class, () -> new PlaceText(own, null, List.of(), 0)),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new PlaceText(own, null, Collections.nCopies(MAX_TERMS_PER_PLACE + 1, "lamp"), 0)),
			() -> assertThrows(GenericEvitaInternalError.class, () -> new PlaceText(own, null, full, -1)),
			() -> assertThrows(GenericEvitaInternalError.class, () -> new PlaceText(own, null, List.of("lamp"), 1)),
			() -> assertThrows(GenericEvitaInternalError.class, () -> new PlaceText(own, 0, List.of("lamp"), 0)),
			() -> assertThrows(GenericEvitaInternalError.class, () -> new PlaceText(composed, null, List.of("lamp"), 0))
		);
	}

	/** Checks that stored comparisons belong only to missing words and name each omitted reference once. */
	@Test
	@DisplayName("Rejects comparisons for matched words and invalid omitted target counts")
	void shouldRejectInconsistentTargetEvidenceWhenConstructingSourceWord() {
		final PlaceText text = new PlaceText(
			new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "title", null), null, List.of("lamp"), 0
		);
		final OmittedTargets omitted = new OmittedTargets("category", 1);
		assertEquals(List.of(omitted),
			new SourceWord(0, "lamp", null, List.of(), List.of(text), List.of(omitted)).omittedTargets());
		assertAll(
			() -> assertThrows(GenericEvitaInternalError.class, () -> new OmittedTargets("category", 0)),
			() -> assertThrows(GenericEvitaInternalError.class, () -> new OmittedTargets("category", -1)),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new SourceWord(0, "lamp", null, List.of(), List.of(), List.of(omitted, omitted))),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new SourceWord(0, "lamp", EXACT, List.of(), List.of(text), List.of())),
			() -> assertThrows(GenericEvitaInternalError.class, () ->
				new SourceWord(0, "lamp", EXACT, List.of(), List.of(), List.of(omitted)))
		);
	}

	/** The place terms and both comparison lists are immutable copies of the input. */
	@Test
	@DisplayName("Copies the stored terms, stored places and omitted target lists")
	void shouldFreezeStoredTextWhenComparisonListsAreChanged() {
		final List<String> terms = new ArrayList<>(List.of("lamp"));
		final PlaceText text = new PlaceText(
			new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "title", null), null, terms, 0
		);
		final OmittedTargets omitted = new OmittedTargets("category", 1);
		final List<PlaceText> places = new ArrayList<>(List.of(text));
		final List<OmittedTargets> omissions = new ArrayList<>(List.of(omitted));
		final SourceWord word = new SourceWord(0, "lamp", null, List.of(), places, omissions);
		terms.clear();
		places.clear();
		omissions.clear();
		assertEquals(List.of("lamp"), text.terms());
		assertEquals(List.of(text), word.storedText());
		assertEquals(List.of(omitted), word.omittedTargets());
		assertThrows(UnsupportedOperationException.class, () -> text.terms().clear());
		assertThrows(UnsupportedOperationException.class, () -> word.storedText().clear());
		assertThrows(UnsupportedOperationException.class, () -> word.omittedTargets().clear());
	}

	/** Renders own, composed, cut and outdated places and an omitted-target count. */
	@Test
	@DisplayName("Prints stored terms and omission counts beneath a missing word")
	void shouldPrintStoredPlacesWhenWordsAreMissing() {
		final TextPlace title = new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "title", null);
		final TextPlace category = new TextPlace(FulltextFieldKind.REFERENCE_ATTRIBUTE, "label", "caption", "category");
		final TextPlace body = new TextPlace(FulltextFieldKind.ASSOCIATED_DATA, null, "body", null);
		final TextPlace outdated = new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "alias", "category");
		final List<String> terms = IntStream.range(0, MAX_TERMS_PER_PLACE).mapToObj(Integer::toString).toList();
		final SourceWord word = new SourceWord(0, "lamp", null, List.of(), List.of(
			new PlaceText(title, null, List.of("lantern", "light"), 0), new PlaceText(body, null, terms, 1),
			new PlaceText(category, 0, List.of("shade"), 0)
		), List.of(new OmittedTargets("category", 2)));
		final EntityExplanation record = new EntityExplanation(List.of(new ExplainedEntity(
			7, EXCLUDED_BY_FILTER, LIVE, null, List.of(), null, List.of(), List.of(), List.of(new TextSource(
				0, "filterBy › textMatches", "lamp ", WORDS_MISSING, null, List.of(word), List.of(outdated)
			))
		)));
		assertEquals("""
			#7 EXCLUDED_BY_FILTER · scope LIVE
			  textMatches('lamp ') · source 0 · filterBy › textMatches · WORDS_MISSING
			    word 1 "lamp": missing
			      title: lantern, light
			      body (associated data): %s · 1 more terms
			      category #0 › label.caption: shade
			      category: 2 more targets not compared
			    OUTDATED place category › alias: holds text, not searched
			""".formatted(String.join(", ", terms)), record.toString());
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
