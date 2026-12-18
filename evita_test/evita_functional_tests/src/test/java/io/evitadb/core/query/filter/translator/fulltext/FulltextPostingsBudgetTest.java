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

import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetStop;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetUnit;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.filter.translator.fulltext.FulltextBudgetEvidence.StemRange;
import io.evitadb.core.query.filter.translator.fulltext.FulltextBudgetEvidence.View;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPostingsBudget.PreparedTerm;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPostingsBudget.TermPreparation;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static io.evitadb.index.fulltext.FulltextIndexTestSupport.defaultScoringPolicy;
import static io.evitadb.index.fulltext.FulltextIndexTestSupport.rankedScores;
import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.*;

/** Predicted-time arithmetic and query-wide pruning over real posting views. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@DisplayName("Fulltext postings budget")
class FulltextPostingsBudgetTest {

	@Nested
	@DisplayName("Closed worst-case cost model")
	class CostModel {
		/** Independently calculated integer floors cover both union regimes and the budget floor. */
		@ParameterizedTest
		@CsvSource({
			"1,0,3585065", "1,133879,3325183", "2,133879,3324543", "3,133879,3323903",
			"1,1000000,1643889", "2,1000000,1818962", "3,1000000,2175870",
			"1,2000000,3289513", "3,2000000,4353570", "10000,1,0"
		})
		@DisplayName("Floors the closed form across flat and proportional budgets and clamps at zero")
		void shouldComputePostingsLimit(int words, int documents, long expected) {
			assertEquals(expected, FulltextPostingsBudget.limit(words, documents));
		}
	}

	@Nested
	@DisplayName("Stop at the limit")
	class DropRule {
		/** A later exact reserves space before an earlier prefix, and stopping spans all later words/groups. */
		@Test
		@DisplayName("Reserves every exact and stops globally in production collection order")
		void shouldReserveExactsAndStopGlobally() {
			final ExpandedTerm exact = term(0, "exact", EXACT, 1, 2);
			final ExpandedTerm first = term(0, "prefix", PREFIX, 1, 2, 3);
			final ExpandedTerm overflow = term(1, "giant", FUZZY, 1, 2, 3, 4);
			final ExpandedTerm later = term(0, "small", FUZZY, 1);
			final ExpandedTerm[][][] words = {{{first}, {overflow}}, {{exact, later}}};
			final ExpandedTerm[][][] kept = FulltextPostingsBudget.retain(words, 8, null);
			assertArrayEquals(new ExpandedTerm[]{first}, kept[0][0]);
			assertEquals(0, kept[0][1].length);
			assertArrayEquals(new ExpandedTerm[]{exact}, kept[1][0]);
			assertArrayEquals(new ExpandedTerm[]{exact, later}, words[1][0], "The input stays intact");
			assertSame(first, kept[0][0][0]);
			assertTrue(Arrays.deepEquals(kept, FulltextPostingsBudget.retain(words, 8, null)));
		}

		/** Exact postings can exceed even a zero allowance without losing exact matches. */
		@Test
		@DisplayName("Keeps all exacts above the limit and removes every inexact")
		void shouldKeepExactsOverBudget() {
			final ExpandedTerm a = term(0, "a", EXACT, 1, 2);
			final ExpandedTerm b = term(0, "b", EXACT, 3);
			final ExpandedTerm[][][] kept = FulltextPostingsBudget.retain(new ExpandedTerm[][][]{
				{{term(0, "prefix", PREFIX, 1), a}}, {{b, term(0, "typo", FUZZY, 1)}}}, 0, null);
			assertArrayEquals(new ExpandedTerm[]{a}, kept[0][0]);
			assertArrayEquals(new ExpandedTerm[]{b}, kept[1][0]);
		}

		/** The first view fits on its own, but all views must fit before any may survive. */
		@Test
		@DisplayName("Drops a stem's field views atomically and counts overlapping postings twice")
		void shouldKeepFieldViewsTogether() {
			final ExpandedTerm[][][] words = {{{term(0, "same", PREFIX, 1, 2),
				term(1, "same", PREFIX, 1, 2), term(1, "later", FUZZY, 1)}}};
			assertEquals(0, FulltextPostingsBudget.retain(words, 3, null)[0][0].length);
			final ExpandedTerm[][][] kept = FulltextPostingsBudget.retain(words, 4, null);
			assertArrayEquals(Arrays.copyOf(words[0][0], 2), kept[0][0]);
		}

		/** Batch boundaries distinguish adjacent identical stems of different groups or split parts. */
		@Test
		@DisplayName("Keeps distinct group and part batches separate even with identical stems")
		void shouldRespectBatchBoundaries() {
			final ExpandedTerm same = term(0, "same", FUZZY, 1, 2);
			final ExpandedTerm[][][] words = {{{same}, {same}}};
			final ExpandedTerm[][][] kept = FulltextPostingsBudget.retain(words, 2, null);
			assertSame(words[0][0], kept[0][0]);
			assertEquals(0, kept[0][1].length);
		}

		/** Equality fits; the common case shares every array and posting/impact view. */
		@Test
		@DisplayName("Returns the original arrays when every expansion fits")
		void shouldShareUnchangedArrays() {
			final ExpandedTerm[][][] words = {{{term(0, "exact", EXACT, 1),
				term(0, "prefix", PREFIX, 1, 2)}, {term(1, "typo", FUZZY, 3)}}};
			assertSame(words, retainWithParity(words, 4, null, new int[]{1}).retained());
			assertSame(words, retainWithParity(words, Long.MAX_VALUE, null, new int[]{1}).retained());
		}

		/** The offline stop simulation and production keep exactly the same stems on a multi-field fixture. */
		@Test
		@DisplayName("Agrees with the census stop simulation")
		void shouldAgreeWithCensus() {
			final ExpandedTerm a = term(0, "a", EXACT, 1);
			final ExpandedTerm b = term(0, "b", PREFIX, 1, 2);
			final ExpandedTerm c = term(1, "b", PREFIX, 1, 2);
			final ExpandedTerm d = term(0, "d", FUZZY, 1);
			final ExpandedTerm[][][] words = {{{b, c, d}}, {{a, d}}};
			final List<FulltextExpansionCensusSupport.Word> census = List.of(
				censusWord(censusHit("b", PREFIX, Map.of(0, 2L, 1, 2L)),
					censusHit("d", FUZZY, Map.of(0, 1L))),
				censusWord(censusHit("a", EXACT, Map.of(0, 1L)), censusHit("d", FUZZY, Map.of(0, 1L))));
			for (final long limit : new long[]{0, 1, 3, 5, 6, 7}) {
				final ExpandedTerm[][][] kept = FulltextPostingsBudget.retain(words, limit, null);
				final List<FulltextExpansionCensusSupport.Word> simulated =
					FulltextExpansionCensusSupport.net(census, limit, true);
				for (int w = 0; w < words.length; w++) {
					assertEquals(simulated.get(w).hits().stream()
						.map(FulltextExpansionCensusSupport.Hit::hash).toList(),
						Arrays.stream(kept[w][0]).map(ExpandedTerm::term).distinct().toList());
				}
			}
		}
	}

	@Nested
	@DisplayName("Lifted retention")
	class LiftedRetention {
		/** Own groups keep their terms as they are and pay posting cardinality; composed groups pay their lift. */
		@Test
		@DisplayName("Keeps own-group terms unlifted and prices them by their postings")
		void shouldKeepOwnGroupTermsUnlifted() {
			final ExpandedTerm own = term(0, "own", PREFIX, 1, 2);
			final ExpandedTerm target = term(1, "target", PREFIX, 3);
			final ExpandedTerm lifted = term(-1, "target", PREFIX, 7, 8, 9);
			final TermPreparation[] preparations = {
				null, (term, remaining, attempt) -> remaining >= 4 ? new PreparedTerm(lifted, 4) : null
			};
			final ExpandedTerm[][][] words = {{{own}, {target}}};

			final ExpandedTerm[][][] fits =
				FulltextPostingsBudget.retainLifted(words, 6, preparations, new int[]{1}, null);
			final ExpandedTerm[][][] overflows = FulltextPostingsBudget.retainLifted(
				words, 5, preparations, new int[]{1}, null);

			assertSame(own, fits[0][0][0]);
			assertSame(lifted, fits[0][1][0]);
			assertArrayEquals(new ExpandedTerm[]{own}, overflows[0][0]);
			assertEquals(0, overflows[0][1].length);
			assertArrayEquals(new ExpandedTerm[]{own}, words[0][0], "The input stays intact");
			assertArrayEquals(new ExpandedTerm[]{target}, words[0][1], "The input stays intact");
		}

		/** A word's batches are laid out group by group, with each group's split parts together. */
		@Test
		@DisplayName("Prepares every part batch with the preparation of its own group, exacts first")
		void shouldMapPartBatchesToTheirGroup() {
			final List<String> first = new ArrayList<>(4);
			final List<String> second = new ArrayList<>(4);
			final TermPreparation[] preparations = {
				(term, remaining, attempt) -> {
					first.add(term.term());
					return new PreparedTerm(term, 1);
				},
				(term, remaining, attempt) -> {
					second.add(term.term());
					return new PreparedTerm(term, 1);
				}
			};
			final ExpandedTerm[][][] words = {
				{{term(0, "a0", EXACT, 1)}, {term(0, "a1", PREFIX, 1)}, {term(1, "b0", PREFIX, 1)},
					{term(1, "b1", EXACT, 1)}},
				{{term(0, "c", PREFIX, 1)}, {term(1, "d", EXACT, 1)}}
			};

			FulltextPostingsBudget.retainLifted(words, Long.MAX_VALUE, preparations, new int[]{2, 1}, null);

			assertEquals(List.of("a0", "a1", "c"), first);
			assertEquals(List.of("b1", "d", "b0"), second);
		}

		/** One stem's field views stand or fall together, and the first overflow ends all later inexact work. */
		@Test
		@DisplayName("Drops an overflowing stem's views together and stops every later inexact term")
		void shouldStopAtFirstOverflowAcrossWords() {
			final AtomicInteger calls = new AtomicInteger();
			final TermPreparation[] preparations = {
				(term, remaining, attempt) -> {
					calls.incrementAndGet();
					final long cost = term.postings().size();
					return cost <= remaining ? new PreparedTerm(term, cost) : null;
				}
			};
			final ExpandedTerm fits = term(0, "fits", PREFIX, 1);
			final ExpandedTerm firstView = term(0, "wide", PREFIX, 1, 2);
			final ExpandedTerm secondView = term(1, "wide", PREFIX, 1, 2, 3);
			final ExpandedTerm laterExact = term(0, "exact", EXACT, 4);
			final ExpandedTerm laterSmall = term(0, "small", FUZZY, 5);
			final ExpandedTerm[][][] words = {{{fits, firstView, secondView}}, {{laterExact, laterSmall}}};

			final ExpandedTerm[][][] kept = FulltextPostingsBudget.retainLifted(
				words, 4, preparations, new int[]{1, 1}, null);

			assertArrayEquals(new ExpandedTerm[]{fits}, kept[0][0], "The first view alone fits, its stem does not");
			assertArrayEquals(new ExpandedTerm[]{laterExact}, kept[1][0]);
			assertEquals(4, calls.get(), "The later inexact term is never prepared");
		}

		/** Exact terms are never budgeted away, so a preparation refusing one is a programming error. */
		@Test
		@DisplayName("Refuses a preparation that does not retain an exact term")
		void shouldRefuseUnretainedExact() {
			final TermPreparation[] preparations = {(term, remaining, attempt) -> null};
			final ExpandedTerm[][][] words = {{{term(0, "exact", EXACT, 1)}}};

			assertThrows(GenericEvitaInternalError.class,
				() -> FulltextPostingsBudget.retainLifted(words, Long.MAX_VALUE, preparations, new int[]{1}, null));
		}
	}

	/** Budget decisions and view links survive pass-local array mutations. */
	@Nested
	@DisplayName("Pass evidence")
	class PassEvidence {
		/** A lifted pass may retain a view only after its preparation was staged at the same position. */
		@Test
		@DisplayName("Rejects a retained view without its staged lifted preparation")
		void shouldRejectRetainedViewWithoutPreparedTerm() {
			final ExpandedTerm[] batch = {term(0, "amber", EXACT, 1)};
			final FulltextBudgetEvidence evidence = new FulltextBudgetEvidence();
			evidence.begin(BudgetUnit.TARGET_AND_OWNER_POSTINGS, 10, new ExpandedTerm[][][]{{batch}});

			assertEquals("Retained fulltext budget view 0/0/0 has no prepared term.",
				assertThrows(GenericEvitaInternalError.class, () -> evidence.stem(0, 0, batch, 0, 1, 0)).getMessage());
		}

		/** A later exact reservation leaves insufficient room for the first two-view stem. */
		@Test
		@DisplayName("Reports the allowance, exact reservation and first over-budget stem")
		void shouldReportLimitReservationAndFirstCutStemWhenInexactStemOverflows() {
			final ExpandedTerm[][][] words = {{{term(0, "wide", PREFIX, 1, 2), term(1, "wide", PREFIX, 3),
				term(0, "late", FUZZY, 4), term(0, "exact", EXACT, 5, 6)}}};
			final PassResult result = retainWithParity(words, 4, null, new int[]{1});
			final FulltextBudgetEvidence evidence = result.evidence();
			assertEquals(BudgetUnit.POSTINGS, evidence.unit());
			assertEquals(4, evidence.limit());
			assertEquals(2, evidence.reserved());
			assertEquals(BudgetStop.LIMIT_REACHED, evidence.stop());
			assertEquals(new StemRange(0, 0, 0), evidence.firstCut());
			assertEquals(List.of(-1, -1, -1, 0), evidence.views().stream().map(View::outputIndex).toList());
			assertArrayEquals(new ExpandedTerm[]{words[0][0][3]}, result.retained()[0][0]);
		}

		/** An oversized reservation flags both passes, including when there are no inexact stems. */
		@Test
		@DisplayName("Reports exact over-reservation without attempting any inexact lifts")
		void shouldReportReservationOverLimitInBothShapesWhenExactsExceedLimit() {
			final ExpandedTerm inexact = term(0, "prefix", PREFIX, 3);
			final ExpandedTerm exact = term(0, "exact", EXACT, 1, 2);
			final ExpandedTerm[][][] words = {{{inexact, exact}}};
			final FulltextBudgetEvidence plain = retainWithParity(words, 1, null, new int[]{1}).evidence();
			assertEquals(2, plain.reserved());
			assertSame(inexact, plain.views().getFirst().input());
			assertNull(plain.views().getFirst().prepared());

			final FulltextBudgetEvidence lifted = retainWithParity(words, 1,
				() -> new TermPreparation[]{lifting()}, new int[]{1}).evidence();
			assertEquals(BudgetUnit.TARGET_AND_OWNER_POSTINGS, lifted.unit());
			assertEquals(4, lifted.reserved());
			assertNull(lifted.views().getFirst().lift());
			assertNotNull(lifted.views().getLast().lift());
			assertSame(exact, lifted.views().getLast().input());

			for (final FulltextBudgetEvidence evidence : List.of(plain, lifted)) {
				assertEquals(BudgetStop.RESERVATION_OVER_LIMIT, evidence.stop());
				assertEquals(new StemRange(0, 0, 0), evidence.firstCut());
				assertEquals(-1, evidence.views().getFirst().outputIndex());
			}

			final ExpandedTerm[][][] exactOnly = {{{exact}}};
			final FulltextBudgetEvidence plainExact = retainWithParity(exactOnly, 0, null,
				new int[]{1}).evidence();
			final FulltextBudgetEvidence liftedExact = retainWithParity(exactOnly, 0,
				() -> new TermPreparation[]{lifting()}, new int[]{1}).evidence();
			for (final FulltextBudgetEvidence evidence : List.of(plainExact, liftedExact)) {
				assertEquals(BudgetStop.RESERVATION_OVER_LIMIT, evidence.stop());
				assertNull(evidence.firstCut());
			}
		}

		/** The inclusive allowance and sharing path apply when every posting fits. */
		@Test
		@DisplayName("Shares the input arrays and reports a pass within its allowance")
		void shouldReportWithinLimitAndShareArraysWhenEverythingFits() {
			final ExpandedTerm[][][] words = {{{term(0, "exact", EXACT, 1), term(0, "more", PREFIX, 2)}}};
			final PassResult result = retainWithParity(words, 2, null, new int[]{1});
			assertSame(words, result.retained());
			assertEquals(BudgetStop.WITHIN_LIMIT, result.evidence().stop());
			assertNull(result.evidence().firstCut());
			assertEquals(1, result.evidence().views().getLast().outputIndex());
		}

		/** Removing the final word frees its exact reservation in each unit. */
		@Test
		@DisplayName("Keeps an earlier stem when the second pass releases the last word's exact reservation")
		void shouldKeepInSecondPassWhatFirstPassCut() {
			final ExpandedTerm[][][] words = {{{term(0, "early", PREFIX, 1, 2)}}, {{term(0, "late", EXACT, 3, 4)}}};
			final Supplier<TermPreparation[]> lifted = () -> new TermPreparation[]{lifting()};
			for (final BudgetUnit unit : BudgetUnit.values()) {
				final Supplier<TermPreparation[]> preparations = unit == BudgetUnit.POSTINGS ? null : lifted;
				final int limit = unit == BudgetUnit.POSTINGS ? 3 : 6;
				final PassResult first = retainWithParity(words, limit, preparations, new int[]{1, 1});
				final PassResult second = retainWithParity(Arrays.copyOf(words, 1), limit, preparations, new int[]{1});
				assertEquals(unit, first.evidence().unit());
				assertEquals(BudgetStop.LIMIT_REACHED, first.evidence().stop());
				assertEquals(-1, first.evidence().views().getFirst().outputIndex());
				assertEquals(0, second.evidence().reserved());
				assertEquals(BudgetStop.WITHIN_LIMIT, second.evidence().stop());
				assertEquals(0, second.evidence().views().getFirst().outputIndex());
			}
		}

		/** Work already performed for a stem remains visible after a later view overflows. */
		@Test
		@DisplayName("Separates an attempted lift from retention when a later view overflows")
		void shouldTellAttemptedLiftFromRetainedViewWhenStemOverflowsMidway() {
			final ExpandedTerm[][][] words = {{{term(0, "wide", PREFIX, 1), term(1, "wide", PREFIX, 2, 3),
				term(0, "later", FUZZY, 4)}}};
			final PassResult result = retainWithParity(words, 3, () -> new TermPreparation[]{lifting()}, new int[]{1});
			final List<View> views = result.evidence().views();
			assertEquals(0, result.retained()[0][0].length);
			assertEquals(new StemRange(0, 0, 0), result.evidence().firstCut());
			assertNotNull(views.get(0).prepared());
			assertEquals(2, views.get(0).lift().chargedCost());
			assertEquals(-1, views.get(0).outputIndex());
			assertNull(views.get(1).prepared());
			assertEquals(2, views.get(1).lift().chargedCost());
			assertEquals(-1, views.get(1).outputIndex());
			assertNull(views.get(2).lift());
			assertNull(views.get(2).prepared());
		}

		/** Own fields participate in the lifted pass without an attempted projection. */
		@Test
		@DisplayName("Prices own groups at their posting cardinality in the lifted pass")
		void shouldPriceOwnGroupsByPostingsInLiftedUnit() {
			final ExpandedTerm own = term(0, "own", PREFIX, 1, 2);
			final ExpandedTerm[][][] words = {{{own}, {term(1, "target", EXACT, 3)}}};
			final FulltextBudgetEvidence evidence = retainWithParity(words, 4,
				() -> new TermPreparation[]{null, lifting()}, new int[]{1}).evidence();
			assertEquals(BudgetUnit.TARGET_AND_OWNER_POSTINGS, evidence.unit());
			assertEquals(2, evidence.reserved());
			final View first = evidence.views().getFirst();
			assertSame(own, first.input());
			assertSame(own, first.prepared());
			assertNull(first.lift());
			assertNotNull(evidence.views().getLast().lift());

			final FulltextBudgetEvidence overflows = retainWithParity(words, 3,
				() -> new TermPreparation[]{null, lifting()}, new int[]{1}).evidence();
			final View cutOwn = overflows.views().getFirst();
			assertSame(own, cutOwn.prepared());
			assertEquals(-1, cutOwn.outputIndex());
			assertNull(cutOwn.lift());
		}

		/** A cut before an exact view shifts output positions without moving input links. */
		@Test
		@DisplayName("Links input views to their compacted output positions in both budget units")
		void shouldLinkEveryViewToItsOutputPosition() {
			final ExpandedTerm[][][] words = {{{term(0, "fit", PREFIX, 1), term(0, "cut", PREFIX, 2, 3),
				term(0, "exact", EXACT, 4)}}, {{term(1, "next", EXACT, 5)}}};
			final PassResult plain = retainWithParity(words, 3, null, new int[]{1, 1});
			final PassResult lifted = retainWithParity(words, 6,
				() -> new TermPreparation[]{lifting()}, new int[]{1, 1});
			for (final PassResult result : List.of(plain, lifted)) {
				final List<View> views = result.evidence().views();
				assertEquals(List.of(0, -1, 1, 0), views.stream().map(View::outputIndex).toList());
				for (final View view : views) {
					assertSame(words[view.word()][view.batch()][view.view()], view.input());
					if (view.outputIndex() >= 0) {
						final ExpandedTerm output = result.retained()[view.word()][view.batch()][view.outputIndex()];
						assertSame(result == plain ? view.input() : view.prepared(), output);
					}
				}
			}
		}

		/** The shared arrays may be mutated by the translator after it reads the pass output. */
		@Test
		@DisplayName("Keeps view evidence when the caller replaces a shared result batch")
		void shouldKeepEvidenceWhenCallerReplacesReturnedBatches() {
			final ExpandedTerm exact = term(0, "exact", EXACT, 1);
			final ExpandedTerm[][][] words = {{{exact}}};
			final PassResult result = retainWithParity(words, 1, null, new int[]{1});
			assertSame(words, result.retained());
			result.retained()[0] = new ExpandedTerm[][]{new ExpandedTerm[0]};
			assertSame(exact, result.evidence().views().getFirst().input());
			assertEquals(0, result.evidence().views().getFirst().outputIndex());
			assertThrows(UnsupportedOperationException.class, () -> result.evidence().views().clear());
		}

		/** One evidence object describes one pass, in either unit, so a second pass cannot mix into the first. */
		@Test
		@DisplayName("Rejects a second pass recorded into the same evidence in either unit")
		void shouldRejectSecondPassWhenEvidenceWasUsed() {
			final ExpandedTerm exact = term(0, "exact", EXACT, 1);
			final ExpandedTerm[][][] words = {{{exact}}};
			final FulltextBudgetEvidence postings = new FulltextBudgetEvidence();
			final FulltextBudgetEvidence lifted = new FulltextBudgetEvidence();
			FulltextPostingsBudget.retain(words, 1, postings);
			FulltextPostingsBudget.retainLifted(words, 2, new TermPreparation[]{lifting()}, new int[]{1}, lifted);

			assertThrows(GenericEvitaInternalError.class, () -> FulltextPostingsBudget.retain(words, 0, postings));
			assertThrows(GenericEvitaInternalError.class, () -> FulltextPostingsBudget.retainLifted(
				words, 0, new TermPreparation[]{lifting()}, new int[]{1}, lifted));

			assertEquals(1, postings.limit());
			assertEquals(1, postings.views().size());
			assertEquals(2, lifted.limit());
			assertEquals(1, lifted.views().size());
		}
	}

	/** Supplies a fresh real lifter with one owner posting for each target. */
	@Nonnull
	private static TermPreparation lifting() {
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> new BaseBitmap(target + 100));
		return (term, remaining, attempt) -> lifter.prepare(term, -1 - term.fieldId(), remaining, attempt);
	}

	/** Compares budget results from both paths and validates the original-array sharing behavior. */
	@Nonnull
	private static PassResult retainWithParity(
		@Nonnull ExpandedTerm[][][] words, long limit, @Nullable Supplier<TermPreparation[]> preparations,
		@Nonnull int[] partCounts
	) {
		final FulltextBudgetEvidence evidence = new FulltextBudgetEvidence();
		if (preparations == null) {
			final ExpandedTerm[][][] plain = FulltextPostingsBudget.retain(words, limit, null);
			final ExpandedTerm[][][] recorded = FulltextPostingsBudget.retain(words, limit, evidence);
			assertTrue(Arrays.deepEquals(plain, recorded));
			if (plain == words) {
				assertSame(words, recorded);
			}
			return new PassResult(recorded, evidence);
		}
		final ExpandedTerm[][][] plain =
			FulltextPostingsBudget.retainLifted(words, limit, preparations.get(), partCounts, null);
		final ExpandedTerm[][][] recorded =
			FulltextPostingsBudget.retainLifted(words, limit, preparations.get(), partCounts, evidence);
		// Deferred ImpactView instances from fresh lifters use identity equality. Compare their contents instead.
		assertTrue(Arrays.deepEquals(contents(plain), contents(recorded)));
		return new PassResult(recorded, evidence);
	}

	/** Converts independent posting and impact views into values for deep equality. */
	@Nonnull
	private static Object[][][][] contents(@Nonnull ExpandedTerm[][][] words) {
		final Object[][][][] result = new Object[words.length][][][];
		for (int w = 0; w < words.length; w++) {
			result[w] = new Object[words[w].length][][];
			for (int b = 0; b < words[w].length; b++) {
				final ExpandedTerm[] batch = words[w][b];
				result[w][b] = new Object[batch.length][];
				for (int v = 0; v < batch.length; v++) {
					final ExpandedTerm term = batch[v];
					result[w][b][v] = new Object[]{term.term(), term.fieldId(), term.placeId(), term.exactness(),
						term.distance(), term.weight(), term.dependencyId(), term.postings().getArray(),
						term.impacts().toArray()};
				}
			}
		}
		return result;
	}

	/**
	 * Budget outputs from a recorded pass with parity checked against the plain pass.
	 * @param retained result batch arrays
	 * @param evidence view decisions and reservation
	 */
	private record PassResult(@Nonnull ExpandedTerm[][][] retained, @Nonnull FulltextBudgetEvidence evidence) { }

	@Nested
	@DisplayName("Formula construction")
	class FormulaConstruction {
		/** A group-first cut must be reflected in the part-first layout, including empty ranges. */
		@Test
		@DisplayName("Rebuilds split coverage after a group-first cut")
		void shouldRebuildCoverageAfterDropping() {
			final ExpandedTerm original = term(0, "original", EXACT, 1);
			final ExpandedTerm firstPart = term(0, "part", PREFIX, 2);
			final ExpandedTerm lastPart = term(0, "last", EXACT, 2, 3);
			final ExpandedTerm secondGroupOriginal = term(1, "other", FUZZY, 4);
			final ExpandedTerm[][][] words = {{{original}, {firstPart}, {}, {secondGroupOriginal}, {}, {lastPart}}};
			final ExpandedTerm[][][] kept = FulltextPostingsBudget.retain(words, 4, null);
			final FulltextFormula formula = FulltextPostingsBudget.toFormula(kept, new int[]{3},
				defaultScoringPolicy(), Map.of(), null);
			assertArrayEquals(new ExpandedTerm[]{original, firstPart, lastPart}, formula.getTokens()[0]);
			assertArrayEquals(new int[]{1, 2, 3}, formula.compute().getArray());
			final Result scores = rankedScores(formula, new int[]{1, 2, 3}, 3);
			assertArrayEquals(new int[]{1, 2, 3}, scores.primaryKeys());
			assertArrayEquals(new long[]{2, 2, 1}, Arrays.stream(scores.composites()).map(it -> it >>> 56).toArray());
		}

		/** A mandatory word emptied by the net stays mandatory. */
		@Test
		@DisplayName("Matches nothing when pruning empties a word")
		void shouldKeepEmptyWordsMandatory() {
			final ExpandedTerm[][][] words = {{{term(0, "a", EXACT, 1)}}, {{term(0, "b", PREFIX, 1)}}};
			final FulltextFormula formula = FulltextPostingsBudget.toFormula(
				FulltextPostingsBudget.retain(words, 1, null), new int[]{1, 1}, defaultScoringPolicy(), Map.of(), null);
			assertTrue(formula.compute().isEmpty());
			assertEquals(2, formula.getTokens().length);
		}

		/** Under-budget formulas preserve ordered terms, membership and ranking, and keep an opaque key. */
		@Test
		@DisplayName("Leaves an ordinary query's formula unchanged")
		void shouldLeaveOrdinaryFormulaUnchanged() {
			final ExpandedTerm a = term(0, "a", EXACT, 1, 2);
			final ExpandedTerm b = term(0, "b", FUZZY, 2, 3);
			final ExpandedTerm[][][] words = {{{a, b}}, {{a}}};
			final FulltextFormula expected = new FulltextFormula(new ExpandedTerm[][]{{a, b}, {a}}, null,
				defaultScoringPolicy(), Map.of(), null);
			final FulltextFormula actual = FulltextPostingsBudget.toFormula(
				FulltextPostingsBudget.retain(words, FulltextPostingsBudget.limit(2, 3), null), new int[]{1, 1},
					defaultScoringPolicy(), Map.of(), null);
			assertTrue(actual.getKey().isOpaque());
			assertArrayEquals(expected.getTokens(), actual.getTokens());
			assertArrayEquals(expected.compute().getArray(), actual.compute().getArray());
			assertArrayEquals(rankedScores(expected, new int[]{1, 2}, 2).composites(),
				rankedScores(actual, new int[]{1, 2}, 2).composites());
		}
	}

	/** Creates a real immutable posting and impact view with observable membership. */
	private static ExpandedTerm term(int field, String stem, FulltextTermExactness leg, int... postings) {
		final byte[] impacts = new byte[postings.length];
		Arrays.fill(impacts, (byte) 1);
		return new ExpandedTerm(field, stem, new ArrayBitmap(postings), ImpactView.of(impacts),
			leg == FUZZY ? 1 : 0, leg, field, 1.0f);
	}

	/** Creates the same ordered stem batch for the offline simulator. */
	private static FulltextExpansionCensusSupport.Word censusWord(FulltextExpansionCensusSupport.Hit... hits) {
		return new FulltextExpansionCensusSupport.Word(0, 0, 0, Set.of(), List.of(hits), 0);
	}

	/** Census field cardinalities mirror the real expanded views above. */
	private static FulltextExpansionCensusSupport.Hit censusHit(
		String stem, FulltextTermExactness leg, Map<Integer, Long> fields
	) {
		return new FulltextExpansionCensusSupport.Hit(stem, leg == FUZZY ? 1 : 0, leg, fields, false, false);
	}
}
