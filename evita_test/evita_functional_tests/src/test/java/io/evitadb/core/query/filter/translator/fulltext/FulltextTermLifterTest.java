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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.filter.translator.fulltext.FulltextBudgetEvidence.View;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPostingsBudget.PreparedTerm;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPostingsBudget.TermPreparation;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.Functions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.utils.ReflectionUtils.getNonnullFieldValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Exercises projection, lazy maxima, complete int-key support, fan-out pricing and formula dependencies. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@DisplayName("Fulltext target terms lifted to owners")
class FulltextTermLifterTest {
	/** Shared owners get the largest unsigned impact; zero and negative targets remain ordinary primary keys. */
	@Test
	@DisplayName("Lifts complete int keys and takes the maximum impact over referenced items")
	void shouldLiftPostingsAndMaximumImpacts() {
		final AtomicInteger lookups = new AtomicInteger();
		final AtomicInteger impactReads = new AtomicInteger();
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> {
			lookups.incrementAndGet();
			return target == 0 ? new BaseBitmap(1, 2) : new BaseBitmap(2, 3);
		});
		final ExpandedTerm source = term("winter", new BaseBitmap(0, -1),
			ImpactView.deferred(2, () -> {
				impactReads.incrementAndGet();
				return new byte[]{12, (byte) 240};
			}));

		final PreparedTerm prepared = lifter.prepare(source, -1, Long.MAX_VALUE, null);

		assertNotNull(prepared);
		assertArrayEquals(new int[]{1, 2, 3}, prepared.term().postings().getArray());
		assertEquals(6, prepared.cost());
		assertEquals(2, lookups.get());
		assertEquals(0, impactReads.get(), "Membership and impact cardinality checks do not read impacts");
		assertArrayEquals(new byte[]{12, (byte) 240, (byte) 240}, prepared.term().impacts().toArray());
		assertEquals(1, impactReads.get());
		assertEquals(-1, prepared.term().placeId());
		assertEquals(2, lookups.get(), "Scoring uses the retained owner mapping");
		assertSame(prepared, lifter.prepare(source, -1, Long.MAX_VALUE, null));
	}

	@Test
	@DisplayName("Rejects an owner posting without a positive target impact")
	void shouldRejectOwnerPostingWithoutImpact() {
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> new BaseBitmap(7));
		final ExpandedTerm source = term("winter", new BaseBitmap(1), ImpactView.of(new byte[]{0}));
		final PreparedTerm prepared = lifter.prepare(source, -1, Long.MAX_VALUE, null);

		assertEquals("Lifted fulltext term winter, place -1 has no valid impact for owner 7.",
			assertThrows(GenericEvitaInternalError.class, () -> prepared.term().impacts().toArray()).getMessage());
	}

	/** A distinct expansion never repeats the target partition lookup, including an empty answer. */
	@Test
	@DisplayName("Looks up each distinct target only once across terms")
	void shouldMemoizeOwnerLookupIncludingEmptyAndVirtualPartitions() {
		final AtomicInteger lookups = new AtomicInteger();
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> {
			lookups.incrementAndGet();
			return target == 0 ? EmptyBitmap.INSTANCE : new BaseBitmap(7);
		});
		final Bitmap targets = new BaseBitmap(0, -1);
		for (final String word : new String[]{"winter", "jacket", "leather"}) {
			final PreparedTerm prepared = lifter.prepare(term(word, targets, ImpactView.of(new byte[]{1, 2})),
				-2, Long.MAX_VALUE, null);
			assertNotNull(prepared);
			assertArrayEquals(new int[]{7}, prepared.term().postings().getArray());
		}
		assertEquals(2, lookups.get());
	}

	/** Hashing reference provenance must be independent of the number of expanded terms. */
	@Test
	@DisplayName("Hashes each target's owner bitmap once across terms and repricing")
	void shouldHashOwnersOncePerTarget() {
		final Bitmap owners = spy(new BaseBitmap(7, 8));
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> owners);
		for (final String word : new String[]{"winter", "jacket", "leather"}) {
			final ExpandedTerm term = term(word, new BaseBitmap(0, -1), ImpactView.of(new byte[]{1, 2}));
			assertNull(lifter.prepare(term, -2, 3, null));
			final PreparedTerm prepared = lifter.prepare(term, -2, Long.MAX_VALUE, null);
			assertNotNull(prepared);
			assertSame(prepared, lifter.prepare(term, -2, Long.MAX_VALUE, null));
			assertArrayEquals(new int[]{7, 8}, prepared.term().postings().getArray());
		}
		verify(owners, times(2)).getContentHash(any());
	}

	/** Unreferenced targets contribute no owner and no impact allocation. */
	@Test
	@DisplayName("Keeps an empty lifted posting list empty")
	void shouldLiftEmptyOwners() {
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> EmptyBitmap.INSTANCE);
		final PreparedTerm prepared = lifter.prepare(term("winter", new BaseBitmap(1), ImpactView.of(new byte[]{5})),
			-1, 1, null);
		assertNotNull(prepared);
		assertTrue(prepared.term().postings().isEmpty());
		assertSame(ImpactView.EMPTY, prepared.term().impacts());
	}

	/** Checks the allowance before the union, and avoids all target lookups when even the input cannot fit. */
	@Test
	@DisplayName("Stops a lift before owner fan-out exceeds the remaining allowance")
	void shouldBoundFanOut() {
		final AtomicInteger lookups = new AtomicInteger();
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> {
			lookups.incrementAndGet();
			return new BaseBitmap(1, 2, 3);
		});
		final ExpandedTerm source = term("winter", new BaseBitmap(1, 2), ImpactView.of(new byte[]{5, 6}));
		assertNull(lifter.prepare(source, -1, 1, null));
		assertEquals(0, lookups.get());
		assertNull(lifter.prepare(source, -1, 4, null));
		assertEquals(1, lookups.get(), "Stops at the first target's overflowing fan-out");
		assertNotNull(lifter.prepare(source, -1, 8, null));
		assertEquals(2, lookups.get());
	}

	/** Reserves exact fan-out before an earlier prefix and stops every later inexact term deterministically. */
	@Test
	@DisplayName("Reserves uncapped lifted exacts and cuts inexact work globally")
	void shouldBudgetLiftedTerms() {
		final AtomicInteger lookups = new AtomicInteger();
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> {
			lookups.incrementAndGet();
			return new BaseBitmap(1, 2, 3, 4);
		});
		final ExpandedTerm exact = term("winter", new BaseBitmap(1, 2), ImpactView.of(new byte[]{5, 6}));
		final ExpandedTerm prefix = new ExpandedTerm(0, "winters", new BaseBitmap(3),
			ImpactView.of(new byte[]{7}), 0, FulltextTermExactness.PREFIX, 0, 1f);
		final ExpandedTerm laterPrefix = new ExpandedTerm(0, "wintery", new BaseBitmap(4),
			ImpactView.of(new byte[]{8}), 0, FulltextTermExactness.PREFIX, 0, 1f);
		final ExpandedTerm[][][] words = {{{prefix, exact, laterPrefix}}};
		final FulltextPostingsBudget.TermPreparation[] preparations = {
			(term, remaining, attempt) -> lifter.prepare(term, -1, remaining, attempt)
		};
		final ExpandedTerm[][][] retained =
			FulltextPostingsBudget.retainLifted(words, 0, preparations, new int[]{1}, null);
		assertEquals(1, retained[0][0].length);
		assertEquals("winter", retained[0][0][0].term());
		assertEquals(2, lookups.get(), "Already-reserved exacts prevent all inexact owner lookups");
		assertArrayEquals(new int[]{1, 2, 3, 4},
			FulltextPostingsBudget.toFormula(
				retained, new int[]{1}, new FulltextScoringPolicy(Map.of(), Map.of()), Map.of(), null
			).compute()
				.getArray());
		assertEquals(1, FulltextPostingsBudget.retainLifted(words, 0, preparations, new int[]{1}, null)[0][0].length);
	}

	/** Target changes can leave the owner union identical; both structural and bitmap dependencies still change. */
	@Test
	@DisplayName("Changes formula and bitmap identity when target text or reference membership changes")
	void shouldRetainTargetAndOwnerDependencies() {
		final ExpandedTerm first = term("winter", new BaseBitmap(1), ImpactView.of(new byte[]{12}));
		final ExpandedTerm changed = term("winter", new BaseBitmap(2), ImpactView.of(new byte[]{24}));
		final FulltextFormula a = formula(first, new BaseBitmap(7));
		final FulltextFormula b = formula(changed, new BaseBitmap(7));
		final FulltextFormula c = formula(changed, new BaseBitmap(7, 8));
		final FulltextFormula d = formula(changed, new BaseBitmap(8));
		assertNotEquals(a.getKey(), b.getKey());
		assertNotEquals(
			a.getTokens()[0][0].dependencyId(), b.getTokens()[0][0].dependencyId()
		);
		assertNotEquals(b.getKey(), c.getKey());
		assertNotEquals(
			b.getTokens()[0][0].dependencyId(), c.getTokens()[0][0].dependencyId()
		);
		assertNotEquals(c.getKey(), d.getKey());
		assertNotEquals(
			c.getTokens()[0][0].dependencyId(), d.getTokens()[0][0].dependencyId()
		);
	}

	/** Reports uncapped common-word work and verifies filtering does no impact aggregation. */
	@Test
	@DisplayName("Keeps a common exact beyond the budget and never lifts the following inexact")
	void shouldKeepCommonExactAndReportItsLiftWork() {
		final int targetCount = 1_000;
		final int ownerCount = 4_000;
		final AtomicInteger lookups = new AtomicInteger();
		final AtomicInteger reads = new AtomicInteger();
		final Bitmap owners = new BaseBitmap(IntStream.rangeClosed(1, ownerCount).toArray());
		final Bitmap targets = new BaseBitmap(IntStream.range(0, targetCount).toArray());
		final ImpactView impacts = ImpactView.deferred(targetCount, () -> {
			reads.incrementAndGet();
			final byte[] bytes = new byte[targetCount];
			Arrays.fill(bytes, (byte) 128);
			return bytes;
		});
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> {
			lookups.incrementAndGet();
			return owners;
		});
		final ExpandedTerm exact = term("mahogany", targets, impacts);
		final ExpandedTerm prefix = new ExpandedTerm(0, "mahoganies", new BaseBitmap(10_000),
			ImpactView.of(new byte[]{12}), 0, FulltextTermExactness.PREFIX, 0, 1f);
		final long allowance = FulltextPostingsBudget.limit(1, ownerCount);
		final FulltextPostingsBudget.TermPreparation[] preparations = {
			(term, remaining, attempt) -> lifter.prepare(term, -1, remaining, attempt)
		};
		final ExpandedTerm[][][] retained = FulltextPostingsBudget.retainLifted(
			new ExpandedTerm[][][]{{{exact, prefix}}}, allowance, preparations, new int[]{1}, null);
		final PreparedTerm lifted = lifter.prepare(exact, -1, Long.MAX_VALUE, null);
		assertNotNull(lifted);
		assertEquals(4_001_000L, lifted.cost(), "1,000 targets and 4,000,000 owner edges produced");
		assertTrue(lifted.cost() > allowance);
		assertEquals(targetCount, lookups.get());
		assertEquals(1, retained[0][0].length);
		final FulltextFormula formula = FulltextPostingsBudget.toFormula(retained, new int[]{1},
			new FulltextScoringPolicy(Map.of(), Map.of()), Map.of(), null);
		assertArrayEquals(owners.getArray(), formula.compute().getArray());
		assertEquals(0, reads.get());
		assertEquals(ownerCount, formula.getFulltextScores(owners.getArray(), Map.of()).matchedDocuments());
		assertArrayEquals(owners.getArray(), formula.compute().getArray());
		assertEquals(1, reads.get());
		assertEquals(targetCount, lookups.get(), "Scoring never repeats an owner lookup");
	}

	/** Charges, work performed in one call, and input-to-owner links. */
	@Nested
	@DisplayName("Lift attempts")
	class LiftAttempts {
		/** Shared owners are charged repeatedly and appear once in the union. */
		@Test
		@DisplayName("Separates charged edges, partition lookups and unique owners")
		void shouldReportChargedWorkApartFromLookupsAndOwnerCardinality() {
			final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) ->
				target == 1 ? new BaseBitmap(7, 8) : new BaseBitmap(8, 9));
			final FulltextLiftAttempt attempt = new FulltextLiftAttempt();
			final PreparedTerm result = lifter.prepare(prefix(0, "winter", 1, 2), -1, 6, attempt);
			assertEquals(6, attempt.chargedCost());
			assertEquals(2, attempt.targetsRead());
			assertEquals(2, attempt.ownerLookups());
			assertEquals(8, attempt.ownerPostings());
			assertEquals(3, attempt.uniqueOwners());
			assertEquals(-1, result.term().placeId());
			assertEquals(6, result.cost());
			assertFalse(attempt.memoHit());

			final FulltextLiftAttempt cachedTargets = new FulltextLiftAttempt();
			lifter.prepare(prefix(0, "winters", 1, 2), -1, 6, cachedTargets);
			assertEquals(2, cachedTargets.targetsRead());
			assertEquals(0, cachedTargets.ownerLookups());
			assertEquals(4, cachedTargets.ownerPostings());
		}

		/** The same term's memoized cost is available on both success and refusal. */
		@Test
		@DisplayName("Reports a memo hit without doing target or owner work")
		void shouldReportMemoHitWithoutWorkWhenTermIsPreparedAgain() {
			final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> new BaseBitmap(5, 6));
			final ExpandedTerm source = prefix(0, "winter", 1);
			final PreparedTerm prepared = lifter.prepare(source, -1, 3, new FulltextLiftAttempt());
			for (final long remaining : new long[]{3, 2}) {
				final FulltextLiftAttempt memo = new FulltextLiftAttempt();
				assertSame(remaining == 3 ? prepared : null, lifter.prepare(source, -1, remaining, memo));
				assertTrue(memo.memoHit());
				assertEquals(3, memo.chargedCost());
				assertEquals(0, memo.targetsRead());
				assertEquals(0, memo.ownerLookups());
				assertEquals(0, memo.ownerPostings());
				assertEquals(2, memo.uniqueOwners());
			}
		}

		/** One attempt describes one lifting call, so a second call cannot overwrite what the first recorded. */
		@Test
		@DisplayName("Rejects a second lift recorded into the same attempt")
		void shouldRejectSecondLiftWhenAttemptWasUsed() {
			final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> new BaseBitmap(5, 6));
			final ExpandedTerm source = prefix(0, "winter", 1);
			final FulltextLiftAttempt attempt = new FulltextLiftAttempt();
			assertNotNull(lifter.prepare(source, -1, 3, attempt));

			assertThrows(GenericEvitaInternalError.class, () -> lifter.prepare(source, -1, 3, attempt));

			assertEquals(3, attempt.chargedCost());
			assertFalse(attempt.memoHit());
		}

		/** An oversized target list and an overflowing fan-out report distinct refusal points. */
		@Test
		@DisplayName("Reports the fan-out refusal point and work done before it")
		void shouldReportRefusalPointWhenFanOutExceedsAllowance() {
			final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> new BaseBitmap(3, 4, 5));
			final ExpandedTerm source = prefix(0, "winter", 1, 2);
			final FulltextLiftAttempt targetsTooWide = new FulltextLiftAttempt();
			assertNull(lifter.prepare(source, -1, 1, targetsTooWide));
			assertEquals(2, targetsTooWide.chargedCost());
			assertEquals(0, targetsTooWide.targetsRead());
			assertEquals(0, targetsTooWide.ownerLookups());
			assertEquals(0, targetsTooWide.ownerPostings());
			final FulltextLiftAttempt ownersTooWide = new FulltextLiftAttempt();
			assertNull(lifter.prepare(source, -1, 7, ownersTooWide));
			assertEquals(8, ownersTooWide.chargedCost());
			assertEquals(2, ownersTooWide.targetsRead());
			assertEquals(2, ownersTooWide.ownerLookups());
			assertEquals(9, ownersTooWide.ownerPostings());
			assertEquals(-1, ownersTooWide.uniqueOwners());
		}

		/** A cold owner bitmap is read for its hash even when its fan-out is refused before the union. */
		@Test
		@DisplayName("Counts owner postings hashed before refusing the first target's fan-out")
		void shouldCountHashedOwnerPostingsWhenTheFirstTargetOverflows() {
			final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> new BaseBitmap(3, 4, 5));
			final FulltextLiftAttempt attempt = new FulltextLiftAttempt();
			assertNull(lifter.prepare(prefix(0, "winter", 1, 2), -1, 4, attempt));
			assertEquals(5, attempt.chargedCost());
			assertEquals(1, attempt.targetsRead());
			assertEquals(1, attempt.ownerLookups());
			assertEquals(3, attempt.ownerPostings());
		}

		/** A different target can reuse the same bitmap's hash without reading any postings on refusal. */
		@Test
		@DisplayName("Skips posting reads when a new target's owner bitmap already has a memoized hash")
		void shouldCountNoOwnerPostingsWhenARefusedTargetUsesAWarmOwnerHash() {
			final Bitmap owners = new BaseBitmap(3, 4, 5);
			final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> owners);
			assertNull(lifter.prepare(prefix(0, "winter", 1, 2), -1, 4, null));

			final FulltextLiftAttempt attempt = new FulltextLiftAttempt();
			assertNull(lifter.prepare(prefix(0, "winters", 3, 4), -1, 4, attempt));
			assertEquals(5, attempt.chargedCost());
			assertEquals(1, attempt.targetsRead());
			assertEquals(1, attempt.ownerLookups());
			assertEquals(0, attempt.ownerPostings());
		}

		/** A kept projection can contain no owners. */
		@Test
		@DisplayName("Reports zero owners for a retained projection with no referenced owners")
		void shouldReportZeroUniqueOwnersWhenTargetsHaveNoOwners() {
			final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> EmptyBitmap.INSTANCE);
			final TermPreparation[] preparations = {(term, remaining, attempt) ->
				lifter.prepare(term, -1, remaining, attempt)};
			final FulltextBudgetEvidence budget = new FulltextBudgetEvidence();
			final ExpandedTerm[][][] result = FulltextPostingsBudget.retainLifted(
				new ExpandedTerm[][][]{{{prefix(0, "winter", 1)}}}, 1, preparations, new int[]{1}, budget);
			final View view = budget.views().getFirst();
			assertSame(result[0][0][0], view.prepared());
			assertEquals(0, view.outputIndex());
			assertEquals(0, view.lift().uniqueOwners());
			assertEquals(1, view.lift().chargedCost());
		}

		/** Identical strings from two target scopes have separate links and owner-space places. */
		@Test
		@DisplayName("Keeps independent input-to-output links for equal stems from different scopes")
		void shouldKeepTwoLinksWhenEqualTermsComeFromTwoTargetScopes() {
			final FulltextTermLifter first = new FulltextTermLifter((target, evidence) -> new BaseBitmap(3));
			final FulltextTermLifter second = new FulltextTermLifter((target, evidence) -> new BaseBitmap(4));
			final ExpandedTerm left = prefix(0, "winter", 1);
			final ExpandedTerm right = prefix(0, "winter", 1);
			final TermPreparation[] preparations = {
				(term, remaining, attempt) -> first.prepare(term, -1, remaining, attempt),
				(term, remaining, attempt) -> second.prepare(term, -2, remaining, attempt)
			};
			final FulltextBudgetEvidence budget = new FulltextBudgetEvidence();
			final ExpandedTerm[][][] result = FulltextPostingsBudget.retainLifted(
				new ExpandedTerm[][][]{{{left}, {right}}}, 4, preparations, new int[]{1}, budget);
			final List<View> views = budget.views();
			assertSame(left, views.get(0).input());
			assertSame(right, views.get(1).input());
			assertSame(result[0][0][0], views.get(0).prepared());
			assertSame(result[0][1][0], views.get(1).prepared());
			assertNotSame(views.get(0).prepared(), views.get(1).prepared());
			assertEquals(-1, result[0][0][0].placeId());
			assertEquals(-2, result[0][1][0].placeId());
		}

		/** Repricing can reuse one prepared view of a previously rejected stem. */
		@Test
		@DisplayName("Reuses the first lift of a cut stem when the second pass can retain both views")
		void shouldReportSecondPassMemoHitsForLiftsOfRejectedStem() {
			final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> new BaseBitmap(10 + target));
			final TermPreparation[] preparations = {(term, remaining, attempt) ->
				lifter.prepare(term, -1 - term.fieldId(), remaining, attempt)};
			final ExpandedTerm[][][] words = {{{prefix(0, "wide", 1), prefix(1, "wide", 2)}},
				{{term("exact", new BaseBitmap(3), ImpactView.of(new byte[]{1}))}}};
			final FulltextBudgetEvidence first = new FulltextBudgetEvidence();
			FulltextPostingsBudget.retainLifted(words, 4, preparations, new int[]{1, 1}, first);
			assertEquals(-1, first.views().get(0).outputIndex());
			assertNotNull(first.views().get(0).prepared());
			assertNull(first.views().get(1).prepared());
			final FulltextBudgetEvidence second = new FulltextBudgetEvidence();
			FulltextPostingsBudget.retainLifted(Arrays.copyOf(words, 1), 4, preparations, new int[]{1}, second);
			assertTrue(second.views().get(0).lift().memoHit());
			assertSame(first.views().get(0).prepared(), second.views().get(0).prepared());
			assertFalse(second.views().get(1).lift().memoHit());
			assertEquals(1, second.views().get(1).lift().targetsRead());
			assertEquals(1, second.views().get(1).outputIndex());
		}
	}

	/** The translator's partition lookup over one real catalog, read through a lifter with evidence. */
	@Nested
	@TestInstance(Lifecycle.PER_CLASS)
	@DisplayName("Owner partitions read by the translator")
	class TranslatorOwnerLookup implements EvitaTestSupport {
		/** Store whose owners span two partitions, one per market. */
		private static final int SHARED_STORE = 1;
		/** Store referenced by one product in one market. */
		private static final int SINGLE_STORE = 2;
		/** Store no product references. */
		private static final int UNREFERENCED_STORE = 3;
		/** Folders of the instance every branch reads. */
		private TestPaths paths;
		/** Instance holding the catalog every branch reads. */
		private Evita evita;

		/** Builds the catalog once: the shared store has two partitions, the single store one, the third none. */
		@BeforeAll
		void setUp() {
			this.paths = createTestPaths("FulltextTermLifterTest");
			this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
			this.evita.defineCatalog(TEST_CATALOG);
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("store").withoutGeneratedPrimaryKey().updateVia(session);
				session.defineEntitySchema("product").withoutGeneratedPrimaryKey()
					.withReferenceToEntity("stores", "store", Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
						reference -> reference.indexedForFilteringInScope(Scope.LIVE)
							.withAttribute("market", String.class,
								attribute -> attribute.filterable().representative()))
					.updateVia(session);
				for (int store = SHARED_STORE; store <= UNREFERENCED_STORE; store++) {
					session.createNewEntity("store", store).upsertVia(session);
				}
				session.createNewEntity("product", 5)
					.setOrUpdateReference("stores", SHARED_STORE, Functions.alwaysFalse(),
						ref -> ref.setAttribute("market", "DE"))
					.upsertVia(session);
				session.createNewEntity("product", 6)
					.setOrUpdateReference("stores", SHARED_STORE, Functions.alwaysFalse(),
						ref -> ref.setAttribute("market", "DE"))
					.setOrUpdateReference("stores", SHARED_STORE, Functions.alwaysFalse(),
						ref -> ref.setAttribute("market", "US"))
					.upsertVia(session);
				session.createNewEntity("product", 7)
					.setOrUpdateReference("stores", SHARED_STORE, Functions.alwaysFalse(),
						ref -> ref.setAttribute("market", "US"))
					.upsertVia(session);
				session.createNewEntity("product", 8)
					.setOrUpdateReference("stores", SINGLE_STORE, Functions.alwaysFalse(),
						ref -> ref.setAttribute("market", "DE"))
					.upsertVia(session);
			});
		}

		/** Closes the instance and removes its folders. */
		@AfterAll
		void tearDown() {
			this.evita.close();
			cleanupTestPaths(this.paths);
		}

		/** A refused fan-out still reads both real owner partitions and hashes their union. */
		@Test
		@DisplayName("Counts all partition and hash reads when a combined fan-out is refused")
		void shouldCountPartitionReadsWhenCombinedFanOutIsRefused() {
			withOwnerPartitions(owners -> {
				assertEquals(Set.of(List.of(5, 6), List.of(6, 7)), owners.partitions(SHARED_STORE));
				final FulltextLiftAttempt refused = new FulltextLiftAttempt();

				assertNull(new FulltextTermLifter(owners).prepare(prefix(0, "winter", SHARED_STORE), -1, 3, refused));

				assertEquals(4, refused.chargedCost());
				assertEquals(1, refused.targetsRead());
				assertEquals(1, refused.ownerLookups());
				assertEquals(7, refused.ownerPostings(), "two partitions of two owners, then a hash of three owners");
			});
		}

		/** Owners cached by a refused lift are projected again without a lookup, a union or a hash. */
		@Test
		@DisplayName("Reads only the projected owners when a retry finds the owners cached")
		void shouldReadOnlyProjectedOwnersWhenRetryFindsCachedOwners() {
			withOwnerPartitions(owners -> {
				final FulltextTermLifter lifter = new FulltextTermLifter(owners);
				final ExpandedTerm source = prefix(0, "winter", SHARED_STORE);
				assertNull(lifter.prepare(source, -1, 3, new FulltextLiftAttempt()));
				final FulltextLiftAttempt retried = new FulltextLiftAttempt();

				final PreparedTerm result = lifter.prepare(source, -1, 4, retried);

				assertNotNull(result);
				assertArrayEquals(new int[]{5, 6, 7}, result.term().postings().getArray());
				assertEquals(1, retried.targetsRead());
				assertEquals(0, retried.ownerLookups());
				assertEquals(3, retried.ownerPostings());
				final PreparedTerm plain = new FulltextTermLifter(owners).prepare(source, -1, 4, null);
				assertNotNull(plain);
				assertArrayEquals(result.term().postings().getArray(), plain.term().postings().getArray());
				assertEquals(result.term().dependencyId(), plain.term().dependencyId());
				assertEquals(result.cost(), plain.cost());
			});
		}

		/** A target nobody references resolves to no owners, and nothing reads an owner posting. */
		@Test
		@DisplayName("Reads no owner posting for a target without partitions")
		void shouldReadNoOwnerPostingsWhenTargetHasNoPartition() {
			withOwnerPartitions(owners -> {
				assertEquals(Set.of(), owners.partitions(UNREFERENCED_STORE));
				final FulltextLiftAttempt attempt = new FulltextLiftAttempt();

				final PreparedTerm result = new FulltextTermLifter(owners)
					.prepare(prefix(0, "winter", UNREFERENCED_STORE), -1, 4, attempt);

				assertNotNull(result);
				assertTrue(result.term().postings().isEmpty());
				assertEquals(1, attempt.chargedCost());
				assertEquals(1, attempt.targetsRead());
				assertEquals(1, attempt.ownerLookups());
				assertEquals(0, attempt.ownerPostings());
				assertEquals(0, attempt.uniqueOwners());
			});
		}

		/** The only partition is handed over unread; the lifter's hash and projection read its owner. */
		@Test
		@DisplayName("Returns a single partition without a union read")
		void shouldReturnSinglePartitionWithoutUnionRead() {
			withOwnerPartitions(owners -> {
				assertEquals(Set.of(List.of(8)), owners.partitions(SINGLE_STORE));
				final FulltextLiftAttempt lookup = new FulltextLiftAttempt();
				final FulltextLiftAttempt lift = new FulltextLiftAttempt();

				final Bitmap partition = owners.apply(SINGLE_STORE, lookup);
				final PreparedTerm result = new FulltextTermLifter(owners)
					.prepare(prefix(0, "winter", SINGLE_STORE), -1, 4, lift);

				assertArrayEquals(new int[]{8}, partition.getArray());
				assertEquals(0, lookup.ownerPostings(), "the lookup hands the stored partition over unread");
				assertNotNull(result);
				assertArrayEquals(new int[]{8}, result.term().postings().getArray());
				assertEquals(2, lift.chargedCost());
				assertEquals(1, lift.ownerLookups());
				assertEquals(2, lift.ownerPostings(), "one hash read and one projected owner, no union read");
				assertEquals(1, lift.uniqueOwners());
			});
		}

		/** Runs a branch against a planning context over the products, as the translator's lookup sees them. */
		private void withOwnerPartitions(@Nonnull Consumer<OwnerPartitions> branch) {
			this.evita.queryCatalog(TEST_CATALOG, session -> {
				final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
				final EntityCollection products = catalog.getCollectionForEntityInternal("product").orElseThrow();
				final EntitySchemaContract schema = products.getSchema();
				final QueryPlanningContext context = products.createQueryContext(
					new EvitaRequest(query(collection("product")), OffsetDateTime.now(), EntityReference.class, null),
					localSession(session)
				);
				branch.accept(new OwnerPartitions(context, schema, schema.getReferenceOrThrowException("stores")));
			});
		}

		/** Obtains the local session that direct engine planning requires. */
		@Nonnull
		private EvitaSessionContract localSession(@Nonnull EvitaSessionContract session) {
			return Proxy.isProxyClass(session.getClass()) ?
				getNonnullFieldValue(Proxy.getInvocationHandler(session), "evitaSession") : session;
		}
	}

	/**
	 * The translator's production owner lookup over one planning context, called by a lifter like production does.
	 * @param context planning context of a query over the products
	 * @param schema product schema
	 * @param stores reference from products to stores
	 */
	private record OwnerPartitions(
		@Nonnull QueryPlanningContext context, @Nonnull EntitySchemaContract schema,
		@Nonnull ReferenceSchemaContract stores
	) implements FulltextTermLifter.OwnerLookup {
		@Nonnull
		@Override
		public Bitmap apply(int target, @Nullable FulltextLiftAttempt attempt) {
			return TextMatchesTranslator.ownersOf(this.context, this.schema, this.stores, Scope.LIVE, target, attempt);
		}

		/** Lists every partition of the target as its owner primary keys. */
		@Nonnull
		Set<List<Integer>> partitions(int target) {
			return Arrays.stream(
					this.context.resolvePartitionsOfTargetForRead(this.schema, this.stores, Scope.LIVE, target))
				.map(partition -> Arrays.stream(partition.getAllPrimaryKeys().getArray()).boxed().toList())
				.collect(Collectors.toSet());
		}
	}

	/** Creates an inexact target expansion for tests of the budgeted lifting path. */
	@Nonnull
	private static ExpandedTerm prefix(int field, @Nonnull String word, @Nonnull int... postings) {
		return new ExpandedTerm(field, word, new BaseBitmap(postings), ImpactView.of(new byte[postings.length]),
			0, FulltextTermExactness.PREFIX, field, 1f);
	}

	/** Builds a real formula over the projection, preserving the supplied source dependency. */
	private static FulltextFormula formula(ExpandedTerm term, Bitmap owners) {
		final FulltextTermLifter lifter = new FulltextTermLifter((target, evidence) -> owners);
		final PreparedTerm lifted = lifter.prepare(term, -1, Long.MAX_VALUE, null);
		assertNotNull(lifted);
		return new FulltextFormula(new ExpandedTerm[][]{{lifted.term()}}, null,
			new FulltextScoringPolicy(Map.of(), Map.of()), Map.of(), null);
	}

	/** Creates a target expansion with independent posting and impact views. */
	private static ExpandedTerm term(String word, Bitmap postings, ImpactView impacts) {
		return new ExpandedTerm(0, word, postings, impacts, 0, FulltextTermExactness.EXACT, 0, 1f);
	}
}
