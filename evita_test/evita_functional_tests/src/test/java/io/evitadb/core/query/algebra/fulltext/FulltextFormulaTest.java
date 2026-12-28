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

package io.evitadb.core.query.algebra.fulltext;

import com.carrotsearch.hppc.IntObjectHashMap;
import io.evitadb.api.query.require.EntityFetchRequire;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.identity.IdentityExempt;
import io.evitadb.core.query.algebra.identity.IdentityRecord;
import io.evitadb.core.query.algebra.identity.IdentityToken;
import io.evitadb.core.query.algebra.identity.KeyAccumulator;
import io.evitadb.core.query.algebra.base.AndFormula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor.SourceIdentity;
import io.evitadb.core.query.algebra.prefetch.EntityFilteringFormula;
import io.evitadb.core.query.algebra.prefetch.EntityToBitmapFilter;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.TransactionalBitmap;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Expansion;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzer;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.test.fulltext.AnalyzedTerm;
import io.evitadb.test.fulltext.FulltextAnalysisTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.IntStream;

import static io.evitadb.api.query.QueryConstraints.textMatches;
import static io.evitadb.index.fulltext.FulltextFieldKey.attribute;
import static io.evitadb.index.fulltext.FulltextIndexTestSupport.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.fulltext.FulltextAnalysisTestSupport.collectTerms;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests {@link FulltextFormula} - its strict match set, the scores it hands out through {@link FulltextScoreAccessor},
 * its identity - and the delegation of that accessor through the prefetch wrappers {@link SelectionFormula} and
 * {@link EntityFilteringFormula}, without which relevance would silently stop ordering whenever the planner chose
 * prefetch.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Fulltext formula")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
class FulltextFormulaTest {

	/** Membership does not need impact tables; scoring creates and shares them only when requested. */
	@Test
	@DisplayName("should leave ranking tables absent until scores are requested")
	void shouldKeepRankingTablesLazy() throws ReflectiveOperationException {
		final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), Map.of());
		final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{{term("green", 0, 1, 100)}},
			null, policy, Map.of(), null);
		final Field field = FulltextScoringPolicy.class.getDeclaredField("impactTables");
		field.setAccessible(true);
		final IntObjectHashMap<?> tables = (IntObjectHashMap<?>) field.get(policy);
		assertTrue(tables.isEmpty(), "Formula construction must not build ranking tables");
		assertArrayEquals(new int[]{1}, formula.compute().getArray());
		assertTrue(tables.isEmpty(), "Filter-only execution must not build ranking tables");
		assertEquals(800,
			FulltextScoringPolicy.strength(formula.getFulltextScores(new int[]{1}, Map.of()).composites()[0]));
		assertEquals(1, tables.size());
		final Object table = tables.get(Float.floatToIntBits(1f));
		formula.getFulltextScores(new int[]{1}, Map.of());
		assertSame(table, tables.get(Float.floatToIntBits(1f)));
	}

	/**
	 * Words the randomized test builds values from - content words only, so each analyzes to at least one term.
	 */
	private static final String[] VOCABULARY = {
		"Praha", "Brno", "Ostrava", "kolo", "kola", "horské", "horský", "elektrické", "město", "hrad", "hradu",
		"řeka", "most", "mostu", "žlutý", "kůň"
	};

	/**
	 * Registry providing the real Czech index-slot analyzer.
	 */
	private static FulltextAnalyzerRegistry registry;

	/**
	 * The Czech index-slot analyzer the randomized test indexes with.
	 */
	private static FulltextAnalyzer analyzer;

	@BeforeAll
	static void setUpAnalyzer() {
		registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry());
		analyzer = registry.getCompiledAnalyzer(
			FulltextAnalysisTestSupport.SCHEMA, "text", Locale.forLanguageTag("cs")).indexSurface();
	}

	@AfterAll
	static void closeRegistry() {
		registry.close();
	}

	/**
	 * Creates an expanded term over explicit postings and impacts.
	 *
	 * @param term     the term
	 * @param distance the edit distance
	 * @param postings the postings and, pairwise, their impacts: `pk1, impact1, pk2, impact2, ...`
	 * @return the term in field 0
	 */
	@Nonnull
	private static ExpandedTerm term(@Nonnull String term, int distance, @Nonnull int... postings) {
		final int[] primaryKeys = new int[postings.length / 2];
		final byte[] impacts = new byte[postings.length / 2];
		for (int i = 0; i < primaryKeys.length; i++) {
			primaryKeys[i] = postings[i * 2];
			impacts[i] = (byte) postings[i * 2 + 1];
		}
		return new ExpandedTerm(
			0, term, primaryKeys.length == 0 ? EmptyBitmap.INSTANCE : new ArrayBitmap(primaryKeys),
			ImpactView.of(impacts), distance,
			distance == 0 ? FulltextTermExactness.EXACT : FulltextTermExactness.FUZZY, 0, 1.0f
		);
	}

	/**
	 * Creates a prefix expansion over the supplied postings and impacts.
	 *
	 * @param text the matched term
	 * @param postings pairs of primary keys and impacts
	 * @return the prefix term in field 0
	 */
	@Nonnull
	private static ExpandedTerm prefixTerm(@Nonnull String text, @Nonnull int... postings) {
		final ExpandedTerm exact = term(text, 0, postings);
		return new ExpandedTerm(
			exact.fieldId(), exact.term(), exact.postings(), exact.impacts(), 0, FulltextTermExactness.PREFIX,
			exact.placeId(), exact.weight()
		);
	}

	/**
	 * Creates the query of the passed tokens.
	 *
	 * @param tokens the tokens, each as its terms
	 * @return the formula
	 */
	@Nonnull
	private static FulltextFormula query(@Nonnull ExpandedTerm[]... tokens) {
		return new FulltextFormula(tokens, null, defaultScoringPolicy(), Map.of(), null);
	}

	/**
	 * Groups terms into one token.
	 *
	 * @param terms the terms
	 * @return the token
	 */
	@Nonnull
	private static ExpandedTerm[] token(@Nonnull ExpandedTerm... terms) {
		return terms;
	}

	/**
	 * Creates an expanded term over a posting list whose reads are counted, with zero impacts.
	 *
	 * @param term     the term
	 * @param postings the posting list
	 * @return the term in field 0, exact
	 */
	@Nonnull
	private static ExpandedTerm countedTerm(@Nonnull String term, @Nonnull ReadCountingBitmap postings) {
		return new ExpandedTerm(0, term, postings, ImpactView.of(new byte[postings.size()]), 0,
			FulltextTermExactness.EXACT, 0, 1.0f);
	}

	/**
	 * Counts roaring access separately from array decoding and other record-content access. Cached hash requests
	 * are metadata reads; a cold content hash's getArray call is counted. This observes both roaring-union and
	 * direct-array materialization routes without a production hook.
	 */
	private static final class ReadCountingBitmap extends BaseBitmap {
		/**
		 * How many times the roaring bitmap was read.
		 */
		private int roaringReads;
		/** Full record-array decodes, including BaseBitmap.addAll's direct-array route. */
		private int arrayReads;
		/** Other operations reading record ids rather than cardinality metadata. */
		private int contentReads;

		/**
		 * Creates the posting list of the passed primary keys.
		 *
		 * @param primaryKeys the primary keys
		 */
		ReadCountingBitmap(@Nonnull int... primaryKeys) {
			super(primaryKeys);
		}

		/** Resets observation after intentional operand-content hash priming. */
		private void resetReads() {
			this.roaringReads = 0;
			this.arrayReads = 0;
			this.contentReads = 0;
		}

		/** Counts direct record-array decoding, even when roaring access is bypassed. */
		@Nonnull
		@Override
		public int[] getArray() {
			this.arrayReads++;
			return super.getArray();
		}

		/** Counts partial array decoding. */
		@Nonnull
		@Override
		public int[] getRange(int start, int end) {
			this.contentReads++;
			return super.getRange(start, end);
		}

		/** Counts first-record reads. */
		@Override
		public int getFirst() {
			this.contentReads++;
			return super.getFirst();
		}

		/** Counts last-record reads. */
		@Override
		public int getLast() {
			this.contentReads++;
			return super.getLast();
		}

		/** Counts membership reads. */
		@Override
		public boolean contains(int recordId) {
			this.contentReads++;
			return super.contains(recordId);
		}

		/** Counts record-position searches. */
		@Override
		public int indexOf(int recordId) {
			this.contentReads++;
			return super.indexOf(recordId);
		}

		/** Counts iterator acquisition; stream traversal also reaches this accessor. */
		@Nonnull
		@Override
		public java.util.PrimitiveIterator.OfInt iterator() {
			this.contentReads++;
			return super.iterator();
		}

		/** Counts content-based object hashing. */
		@Override
		public int hashCode() {
			this.contentReads++;
			return super.hashCode();
		}

		/** Counts content equality checks. */
		@Override
		public boolean equals(Object other) {
			this.contentReads++;
			return super.equals(other);
		}

		/** Counts rendering of record contents. */
		@Nonnull
		@Override
		public String toString() {
			this.contentReads++;
			return super.toString();
		}

		@Nonnull
		@Override
		public PersistentRoaringBitmap getRoaringBitmap() {
			this.roaringReads++;
			return super.getRoaringBitmap();
		}
	}

	/**
	 * Converts tokens to the scorer's expansions, independently of the formula's own conversion.
	 *
	 * @param formula the formula whose tokens to convert
	 * @return the expansions
	 */
	@Nonnull
	private static Expansion[][] expansionsOf(@Nonnull FulltextFormula formula) {
		final ExpandedTerm[][] tokens = formula.getTokens();
		final Expansion[][] result = new Expansion[tokens.length][];
		for (int i = 0; i < tokens.length; i++) {
			result[i] = new Expansion[tokens[i].length];
			for (int j = 0; j < tokens[i].length; j++) {
				final ExpandedTerm term = tokens[i][j];
				// fresh copies of both, so the formula's own hand-over of the dictionary's views is what gets compared
				result[i][j] = new Expansion(
					new BaseBitmap(term.postings().getArray()), ImpactView.of(term.impacts().toArray()),
					term.distance(), term.exactness(), term.placeId(), term.weight()
				);
			}
		}
		return result;
	}

	/**
	 * Asserts two scoring results are identical.
	 *
	 * @param expected the expected result
	 * @param actual   the actual result
	 */
	private static void assertSameScores(@Nonnull Result expected, @Nonnull Result actual) {
		assertArrayEquals(expected.primaryKeys(), actual.primaryKeys());
		assertArrayEquals(expected.composites(), actual.composites());
		assertEquals(expected.matchedDocuments(), actual.matchedDocuments());
	}

	/**
	 * A sample query with two tokens, the first in two terms.
	 *
	 * @return the formula
	 */
	@Nonnull
	private static FulltextFormula sampleQuery() {
		return query(
			token(term("kol", 0, 1, 10, 2, 20, 5, 50), term("kolo", 1, 3, 30)),
			token(term("hrad", 0, 2, 200, 3, 100, 7, 70))
		);
	}

	/** Checks the retained word classes with real postings and the formula's membership as the oracle. */
	@Nested
	@DisplayName("Word classes")
	class WordClasses {

		/** A later better class replaces an earlier hit, and a worse class cannot replace it. */
		@Test
		@DisplayName("Chooses the strongest class when term postings overlap")
		void shouldUseBestClassWhenPostingsOverlap() {
			final FulltextFormula formula = query(token(
				term("lump", 1, 1, 1, 2, 1, 3, 1),
				prefixTerm("lamps", 1, 1, 2, 1),
				term("lamp", 0, 1, 1),
				term("limp", 1, 2, 1)
			));
			assertArrayEquals(new FulltextTermExactness[]{FulltextTermExactness.EXACT}, formula.getWordClasses(1));
			assertArrayEquals(new FulltextTermExactness[]{FulltextTermExactness.PREFIX}, formula.getWordClasses(2));
			assertArrayEquals(new FulltextTermExactness[]{FulltextTermExactness.FUZZY}, formula.getWordClasses(3));
			assertArrayEquals(new FulltextTermExactness[]{null}, formula.getWordClasses(4));
			assertWordClassesAgreeWithMembership(formula);
		}

		/** An exact split part takes precedence over a fuzzy part that holds the same key. */
		@Test
		@DisplayName("Chooses the strongest class across the original and split parts")
		void shouldUseBestPartWhenTheWordIsSplit() {
			final FulltextFormula formula = new FulltextFormula(
				new ExpandedTerm[][]{token(
					term("lamp123", 0, 1, 1), term("lamp", 0, 2, 1), term("124", 1, 2, 1, 3, 1)
				)},
				new int[][]{{1, 2, 3}}, defaultScoringPolicy(), Map.of(), null
			);
			assertArrayEquals(new FulltextTermExactness[]{FulltextTermExactness.EXACT}, formula.getWordClasses(1));
			assertArrayEquals(new FulltextTermExactness[]{FulltextTermExactness.EXACT}, formula.getWordClasses(2));
			assertArrayEquals(new FulltextTermExactness[]{FulltextTermExactness.FUZZY}, formula.getWordClasses(3));
			assertArrayEquals(new FulltextTermExactness[]{null}, formula.getWordClasses(4));
			assertWordClassesAgreeWithMembership(formula);
		}

		/** The entries remain in formula token order even when only one token has a hit. */
		@Test
		@DisplayName("Reads the classes of two tokens independently")
		void shouldReadClassesIndependentlyWhenThereAreTwoTokens() {
			final FulltextFormula formula = query(
				token(term("lamp", 0, 1, 1, 2, 1)),
				token(prefixTerm("holder", 2, 1, 3, 1))
			);
			assertArrayEquals(
				new FulltextTermExactness[]{FulltextTermExactness.EXACT, null}, formula.getWordClasses(1)
			);
			assertArrayEquals(
				new FulltextTermExactness[]{FulltextTermExactness.EXACT, FulltextTermExactness.PREFIX},
				formula.getWordClasses(2)
			);
			assertArrayEquals(
				new FulltextTermExactness[]{null, FulltextTermExactness.PREFIX}, formula.getWordClasses(3)
			);
			assertWordClassesAgreeWithMembership(formula);
		}

		/** An empty token always has a null class, even alongside a token that holds the key. */
		@Test
		@DisplayName("Misses a token with no terms")
		void shouldMissWhenATokenHasNoTerms() {
			final FulltextFormula formula = query(token(term("lamp", 0, 1, 1)), token());
			assertArrayEquals(
				new FulltextTermExactness[]{FulltextTermExactness.EXACT, null}, formula.getWordClasses(1)
			);
			assertWordClassesAgreeWithMembership(formula);
		}

		/** Changes made to one returned array never affect the next read. */
		@Test
		@DisplayName("Returns a fresh array on every class lookup")
		void shouldReturnFreshClassesWhenTheCallerChangesTheArray() {
			final FulltextFormula formula = query(token(term("lamp", 0, 1, 1)));
			final FulltextTermExactness[] classes = formula.getWordClasses(1);
			classes[0] = FulltextTermExactness.FUZZY;
			assertArrayEquals(new FulltextTermExactness[]{FulltextTermExactness.EXACT}, formula.getWordClasses(1));
			assertWordClassesAgreeWithMembership(formula);
		}

		/**
		 * Reads each key before evaluating the formula, then compares with the computed membership.
		 *
		 * @param formula formula with known test postings
		 */
		private void assertWordClassesAgreeWithMembership(@Nonnull FulltextFormula formula) {
			final boolean[] matches = new boolean[11];
			for (int key = 0; key < matches.length; key++) {
				matches[key] = Arrays.stream(formula.getWordClasses(key)).noneMatch(Objects::isNull);
				assertNull(formula.getMemoizedResult());
			}
			final Bitmap membership = formula.compute();
			for (int key = 0; key < matches.length; key++) {
				assertEquals(membership.contains(key), matches[key], "key " + key);
			}
		}
	}

	@Nested
	@DisplayName("Match set")
	class MatchSet {

		@Test
		@DisplayName("A single token matches the union of its terms")
		void shouldMatchTheUnionOfOneTokensTerms() {
			final FulltextFormula formula = query(token(term("a", 0, 1, 1, 4, 1), term("b", 1, 2, 1, 4, 1)));

			assertArrayEquals(new int[]{1, 2, 4}, formula.compute().getArray());
		}

		@Test
		@DisplayName("Several tokens match the intersection of their unions")
		void shouldMatchTheIntersectionOfTokenUnions() {
			assertArrayEquals(new int[]{2, 3}, sampleQuery().compute().getArray());
		}

		@Test
		@DisplayName("Random queries of many terms per token match the intersection of the token unions")
		void shouldMatchTheIntersectionOfTokenUnionsOnRandomQueries() {
			final Random random = new Random(31);
			final int bound = 100_000;
			for (int round = 0; round < 60; round++) {
				final int tokenCount = 1 + random.nextInt(4);
				final ExpandedTerm[][] tokens = new ExpandedTerm[tokenCount][];
				BitSet expected = null;
				for (int t = 0; t < tokenCount; t++) {
					final int termCount = 1 + random.nextInt(30);
					tokens[t] = new ExpandedTerm[termCount];
					final BitSet union = new BitSet(bound);
					int[] first = null;
					for (int e = 0; e < termCount; e++) {
						// from a few postings to a quarter of the ids; now and then a repeat of the token's first
						// term, so a narrowed token is covered before its last term is reached
						final int count = random.nextInt(3) == 0 ? bound / 4 : 1 + random.nextInt(2_000);
						final int[] postings = first != null && random.nextInt(4) == 0
							? first
							: randomPostings(random, count, bound);
						if (first == null) {
							first = postings;
						}
						for (int pk : postings) {
							union.set(pk);
						}
						tokens[t][e] = new ExpandedTerm(
							0, "t" + t + "_" + e, new BaseBitmap(postings), ImpactView.of(new byte[postings.length]), 0,
							FulltextTermExactness.EXACT, 0, 1.0f
						);
					}
					if (expected == null) {
						expected = union;
					} else {
						expected.and(union);
					}
				}
				assertArrayEquals(
					expected.stream().toArray(), query(tokens).compute().getArray(), "round " + round
				);
			}
		}

		@Test
		@DisplayName("A token without terms matches nothing, and so does the query")
		void shouldMatchNothingWhenATokenHasNoTerm() {
			final FulltextFormula formula = query(token(term("a", 0, 1, 1)), token());

			assertSame(EmptyBitmap.INSTANCE, formula.compute());
		}

		@Test
		@DisplayName("A token whose terms have no postings matches nothing")
		void shouldMatchNothingWhenATokensTermsAreEmpty() {
			final FulltextFormula formula = query(token(term("a", 0, 1, 1)), token(term("b", 0)));

			assertSame(EmptyBitmap.INSTANCE, formula.compute());
		}

		@Test
		@DisplayName("Disjoint tokens match nothing")
		void shouldMatchNothingWhenTokensAreDisjoint() {
			final FulltextFormula formula = query(token(term("a", 0, 1, 1)), token(term("b", 0, 2, 1)));

			assertSame(EmptyBitmap.INSTANCE, formula.compute());
		}

		@Test
		@DisplayName("A token of several terms, none of which meets the narrower tokens, matches nothing")
		void shouldMatchNothingWhenNoTermOfANarrowedTokenHits() {
			// the first token is the narrower one and matches 3 entities; the second spreads 12 postings over 3 terms,
			// more than the 3 x 3 values narrowing walks, so it narrows term by term, and every intersection is empty
			final FulltextFormula formula = query(
				token(term("a", 0, 1, 1, 2, 1, 3, 1)),
				token(
					term("b", 0, 10, 1, 11, 1, 12, 1, 13, 1, 14, 1),
					term("c", 0, 20, 1, 21, 1, 22, 1, 23, 1, 24, 1),
					term("d", 0, 30, 1, 31, 1)
				)
			);
			// both routes match the same entities, so only the rule tells that this fixture takes the narrow route
			assertTrue(FulltextFormula.narrowsCheaper(3, 3, 12));

			assertSame(EmptyBitmap.INSTANCE, formula.compute());
		}

		@Test
		@DisplayName("A token of several terms whose first term misses still matches through its later terms")
		void shouldMatchThroughLaterTermsWhenTheFirstTermOfANarrowedTokenMisses() {
			// the first token is the narrower one and matches 2 entities; the second spreads 7 postings over 3 terms,
			// more than the 3 x 2 values narrowing walks, so it narrows term by term - of its terms the first meets
			// none of the entities, the second meets one and the third the other
			final FulltextFormula formula = query(
				token(term("a", 0, 5, 1, 6, 1)),
				token(term("b", 0, 100, 1, 101, 1, 102, 1), term("c", 0, 5, 1), term("d", 0, 6, 1, 200, 1, 201, 1))
			);
			// both routes match the same entities, so only the rule tells that this fixture takes the narrow route
			assertTrue(FulltextFormula.narrowsCheaper(3, 2, 7));

			assertArrayEquals(new int[]{5, 6}, formula.compute().getArray());
		}

		@Test
		@DisplayName("A wide narrower token met by a token of many terms matches the intersection through its union")
		void shouldMatchTheIntersectionThroughTheUnionWhenTheMatchingEntitiesAreMany() {
			// the first token matches the 1,000 even keys below 2,000; the second spreads 1,200 postings over 20 terms,
			// term j holding every twentieth key from j: narrowing would walk the 1,000 entities 20 times, so the
			// second token's union - every key below 1,200 - is built and intersected once
			final int[] evenKeys = new int[1_000];
			for (int i = 0; i < evenKeys.length; i++) {
				evenKeys[i] = i * 2;
			}
			final ExpandedTerm[] secondToken = new ExpandedTerm[20];
			for (int j = 0; j < secondToken.length; j++) {
				final int[] postings = new int[60];
				for (int k = 0; k < postings.length; k++) {
					postings[k] = j + k * 20;
				}
				secondToken[j] = new ExpandedTerm(
					0, "t" + j, new BaseBitmap(postings), ImpactView.of(new byte[postings.length]), 0,
					FulltextTermExactness.EXACT, 0, 1.0f
				);
			}
			final ExpandedTerm firstToken = new ExpandedTerm(
				0, "even", new BaseBitmap(evenKeys), ImpactView.of(new byte[evenKeys.length]), 0,
				FulltextTermExactness.EXACT, 0, 1.0f
			);

			final int[] expected = new int[600];
			for (int i = 0; i < expected.length; i++) {
				expected[i] = i * 2;
			}
			assertArrayEquals(expected, query(token(firstToken), secondToken).compute().getArray());
		}

		@Test
		@DisplayName("A token narrows term by term only while that walks fewer values than building its union")
		void shouldNarrowTermByTermOnlyWhileItWalksFewerValuesThanTheUnion() {
			// few matching entities against long posting lists: narrowing walks 3 x 10 values, the union 3,000
			assertTrue(FulltextFormula.narrowsCheaper(3, 10, 3_000));
			// one posting past a tie narrows: narrowing walks 2 x 500 values, the union 1,001
			assertTrue(FulltextFormula.narrowsCheaper(2, 500, 1_001));
			// many matching entities against a token of many terms: narrowing walks 20 x 1,000 values, the union 1,200
			assertFalse(FulltextFormula.narrowsCheaper(20, 1_000, 1_200));
			// a tie goes to the union, which computes one intersection instead of one per term
			assertFalse(FulltextFormula.narrowsCheaper(2, 500, 1_000));
		}

		@Test
		@DisplayName("A token takes its union once the matching entities exceed the narrowing limit")
		void shouldTakeTheUnionOnceTheMatchingEntitiesExceedTheNarrowingLimit() {
			final long limit = FulltextFormula.NARROWING_MATCHING_LIMIT;
			// at the limit the walked values still decide: narrowing walks 2 x limit values, the union 100 x limit
			assertTrue(FulltextFormula.narrowsCheaper(2, limit, 100 * limit));
			// one entity past it the union is built, although narrowing would still walk fewer values
			assertFalse(FulltextFormula.narrowsCheaper(2, limit + 1, 100 * limit));
		}

		@Test
		@DisplayName("A token met by exactly the limit of matching entities still narrows term by term")
		void shouldNarrowTermByTermAtTheNarrowingLimit() {
			// the narrower token matches exactly the limit of entities; the wider one spreads its postings over two
			// terms - every key up to twice the matching entities and a single key outside them - two more than the
			// 2 x matching values narrowing walks, so it narrows term by term, and its first term alone covers every
			// matching entity, so the second term is never read
			final int matchingCount = (int) FulltextFormula.NARROWING_MATCHING_LIMIT;
			final int[] matching = IntStream.range(0, matchingCount).toArray();
			final ReadCountingBitmap first = new ReadCountingBitmap(
				IntStream.range(0, 2 * matchingCount + 1).toArray()
			);
			final ReadCountingBitmap second = new ReadCountingBitmap(5 * matchingCount);
			final FulltextFormula formula = query(
				token(countedTerm("a", new ReadCountingBitmap(matching))),
				token(countedTerm("b", first), countedTerm("c", second))
			);

			assertArrayEquals(matching, formula.compute().getArray());
			assertEquals(1, first.roaringReads, "the first term");
			assertEquals(0, second.roaringReads, "the second term");
		}

		@Test
		@DisplayName("A token met by more matching entities than the limit reads every term through its union")
		void shouldReadEveryTermThroughTheUnionPastTheNarrowingLimit() {
			// the narrower token matches one entity more than the limit; the wider one spreads its postings over two
			// terms - every key up to twice the matching entities and a single key outside them - two more than the
			// 2 x matching values narrowing would walk, so only the limit sends it to the union; its first term alone
			// covers every matching entity - narrowing would stop reading after it, the union reads both terms
			final int matchingCount = (int) FulltextFormula.NARROWING_MATCHING_LIMIT + 1;
			final int[] matching = IntStream.range(0, matchingCount).toArray();
			final ReadCountingBitmap first = new ReadCountingBitmap(
				IntStream.range(0, 2 * matchingCount + 1).toArray()
			);
			final ReadCountingBitmap second = new ReadCountingBitmap(5 * matchingCount);
			final FulltextFormula formula = query(
				token(countedTerm("a", new ReadCountingBitmap(matching))),
				token(countedTerm("b", first), countedTerm("c", second))
			);

			assertArrayEquals(matching, formula.compute().getArray());
			assertEquals(1, first.roaringReads, "the first term");
			assertEquals(1, second.roaringReads, "the second term");
		}

		@Test
		@DisplayName("A token narrowing term by term reads no further term once the matching entities are covered")
		void shouldStopReadingTermsOnceNarrowingCoversTheMatchingEntities() {
			// the narrower token matches 3 entities; the wider one spreads 21 postings over 3 terms, more than the
			// 3 x 3 values narrowing walks, so it narrows term by term - and its first term already covers the 3
			// entities; the wider token is passed first, so the formula has to order the tokens itself
			final ReadCountingBitmap first = new ReadCountingBitmap(1, 2, 3, 10, 11, 12, 13);
			final ReadCountingBitmap second = new ReadCountingBitmap(20, 21, 22, 23, 24, 25, 26);
			final ReadCountingBitmap third = new ReadCountingBitmap(30, 31, 32, 33, 34, 35, 36);
			final FulltextFormula formula = query(
				token(countedTerm("b", first), countedTerm("c", second), countedTerm("d", third)),
				token(term("a", 0, 1, 1, 2, 1, 3, 1))
			);

			assertArrayEquals(new int[]{1, 2, 3}, formula.compute().getArray());
			assertEquals(1, first.roaringReads, "the first term");
			assertEquals(0, second.roaringReads, "the second term");
			assertEquals(0, third.roaringReads, "the third term");
		}

		@Test
		@DisplayName("A token taking its union reads every term, even when its first one covers the matching entities")
		void shouldReadEveryTermWhenTheTokenTakesItsUnion() {
			// the narrower token matches 10 entities; the wider one spreads 20 postings over 2 terms - exactly the
			// 2 x 10 values narrowing would walk, and a tie goes to the union, which reads both terms although the
			// first one alone covers the 10 entities
			final ReadCountingBitmap first = new ReadCountingBitmap(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
			final ReadCountingBitmap second = new ReadCountingBitmap(100, 101, 102, 103, 104, 105, 106, 107, 108, 109);
			final FulltextFormula formula = query(
				token(countedTerm("a", new ReadCountingBitmap(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))),
				token(countedTerm("b", first), countedTerm("c", second))
			);

			assertArrayEquals(new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, formula.compute().getArray());
			assertEquals(1, first.roaringReads, "the first term");
			assertEquals(1, second.roaringReads, "the second term");
		}

		@Test
		@DisplayName("Each token weighs its route against the entities still matching after the tokens before it")
		void shouldWeighEachTokensRouteAgainstTheEntitiesStillMatching() {
			// the narrowest token matches 10 entities and the next one, a single term, cuts them down to 2; the widest
			// spreads 20 postings over 2 terms - against the 10 entities first matched it would tie and take its
			// union, against the 2 still matching it narrows term by term, and its first term covers both
			final ReadCountingBitmap first = new ReadCountingBitmap(1, 2, 200, 201, 202, 203, 204, 205, 206, 207);
			final ReadCountingBitmap second = new ReadCountingBitmap(300, 301, 302, 303, 304, 305, 306, 307, 308, 309);
			final FulltextFormula formula = query(
				token(countedTerm("a", new ReadCountingBitmap(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))),
				token(countedTerm("b", new ReadCountingBitmap(1, 2, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59))),
				token(countedTerm("c", first), countedTerm("d", second))
			);

			assertArrayEquals(new int[]{1, 2}, formula.compute().getArray());
			assertEquals(1, first.roaringReads, "the first term");
			assertEquals(0, second.roaringReads, "the second term");
		}

		@Test
		@DisplayName("Matching term by term leaves every term's posting list as it was")
		void shouldLeaveEveryTermsPostingsUnchangedWhenNarrowingTermByTerm() {
			// the wider token's 210,003 postings outnumber the 3 x 10,000 values narrowing walks: its terms are
			// intersected with the matching entities and folded together, the first intersection - a subset of its own
			// term, an array chunk - taking in a bitmap chunk and a run chunk
			assertMatchingLeavesPostingsUnchanged(400_000, true);
		}

		@Test
		@DisplayName("Matching through the token's union leaves every term's posting list as it was")
		void shouldLeaveEveryTermsPostingsUnchangedWhenIntersectingTheUnion() {
			// the wider token's 20,003 postings are fewer than the 3 x 10,000 values narrowing would walk: its union is
			// built and intersected with the matching entities once
			assertMatchingLeavesPostingsUnchanged(20_000, false);
		}

		/**
		 * Matches a narrower token of one posting list, keys 0 to 9,999 as a run, against a wider token of three
		 * terms - three keys in an array chunk, every second key below `everySecondBound` and the run of keys 5,000 to
		 * 14,999 - and checks the route the fixture takes, the match and that no term's posting list changed. The
		 * narrower token's posting list serves as the matching entities as it is; at 10,000 entities it stays within
		 * {@link FulltextFormula#NARROWING_MATCHING_LIMIT}, so the posting counts alone decide the route.
		 *
		 * @param everySecondBound the exclusive bound of the every-second-key term, which decides the route the wider
		 *                         token takes
		 * @param narrows          whether the fixture is meant to narrow term by term rather than build the union
		 */
		private static void assertMatchingLeavesPostingsUnchanged(int everySecondBound, boolean narrows) {
			final PersistentRoaringBitmap firstTenThousand = new PersistentRoaringBitmap();
			firstTenThousand.add(0L, 10_000L);
			firstTenThousand.runOptimize();
			final PersistentRoaringBitmap everySecond = new PersistentRoaringBitmap();
			for (int primaryKey = 0; primaryKey < everySecondBound; primaryKey += 2) {
				everySecond.add(primaryKey);
			}
			final PersistentRoaringBitmap fiveToFifteenThousand = new PersistentRoaringBitmap();
			fiveToFifteenThousand.add(5_000L, 15_000L);
			fiveToFifteenThousand.runOptimize();
			final Bitmap[] postings = {
				new BaseBitmap(firstTenThousand), new BaseBitmap(1, 3, 5), new BaseBitmap(everySecond),
				new BaseBitmap(fiveToFifteenThousand)
			};
			final int[][] before = new int[postings.length][];
			final ExpandedTerm[] terms = new ExpandedTerm[postings.length];
			for (int i = 0; i < postings.length; i++) {
				before[i] = postings[i].getArray();
				terms[i] = new ExpandedTerm(0, "t" + i, postings[i], ImpactView.of(new byte[postings[i].size()]), 0,
					FulltextTermExactness.EXACT, 0, 1.0f);
			}
			final long widerPostings = (long) postings[1].size() + postings[2].size() + postings[3].size();
			assertEquals(
				narrows, FulltextFormula.narrowsCheaper(3, postings[0].size(), widerPostings),
				"the route the fixture is meant to take"
			);

			final Bitmap matched = query(token(terms[0]), token(terms[1], terms[2], terms[3])).compute();

			// 1, 3 and 5, then the 5,000 even keys below 10,000, then the 2,500 odd keys from 5,000 to 9,999
			assertEquals(7_503, matched.size());
			for (int i = 0; i < postings.length; i++) {
				assertArrayEquals(before[i], postings[i].getArray(), "the posting list of term " + i);
			}
		}

		@Test
		@DisplayName("The estimated cardinality is the narrowest token's posting count")
		void shouldEstimateCardinalityByTheNarrowestToken() {
			// token 1 holds 4 postings over two terms, token 2 holds 3
			assertEquals(3, sampleQuery().getEstimatedCardinality());
		}

		@Test
		@DisplayName("A token without terms makes the estimated cardinality zero")
		void shouldEstimateZeroCardinalityWhenATokenHasNoTerm() {
			assertEquals(0, query(token(term("a", 0, 1, 1)), token()).getEstimatedCardinality());
		}

		@Test
		@DisplayName("The estimated cost counts every posting of every term once")
		void shouldEstimateTheCostAsEveryPostingRead() {
			// token 1 holds 3 + 1 postings, token 2 holds 3
			assertEquals(7L, sampleQuery().getEstimatedCost());
		}

	}

	@Nested
	@DisplayName("Scores")
	class Scores {

		@Test
		@DisplayName("Scores are the phase-one scorer's over the same terms and impacts")
		void shouldScoreLikeTheScorer() {
			final FulltextFormula formula = sampleQuery();
			final int[] candidates = {1, 2, 3, 5, 7, 9};

			assertSameScores(
				scoreTopN(candidates, expansionsOf(formula), 4, (int[][]) null),
				rankedScores(formula, candidates, 4)
			);
		}

		@Test
		@DisplayName("A candidate matching both tokens outranks one matching a single token")
		void shouldRankFullMatchesFirst() {
			final Result result = rankedScores(sampleQuery(), new int[]{1, 2, 3, 5, 7}, 5);

			// 2 and 3 match both tokens and both have an exact match; 2 carries the larger impact (200 against 100)
			assertArrayEquals(new int[]{2, 3}, Arrays.copyOf(result.primaryKeys(), 2));
		}

		@Test
		@DisplayName("A match through a typo ranks below an exact match even with a larger impact")
		void shouldRankTypoMatchesBelowExactOnes() {
			final FulltextFormula formula = query(token(term("kol", 0, 1, 10), term("kolo", 1, 2, 200)));

			// the edit distance must reach the scorer: without it both are exact and 2's impact would win
			assertArrayEquals(new int[]{1, 2}, rankedScores(formula, new int[]{1, 2}, 2).primaryKeys());
		}

		@Test
		@DisplayName("An exact term outranks a zero-distance prefix completion with a larger impact")
		void shouldRankExactTermsAboveZeroDistancePrefixes() {
			final ExpandedTerm exact = new ExpandedTerm(
				0, "stem", new ArrayBitmap(1), ImpactView.of(new byte[]{1}), 0, FulltextTermExactness.EXACT,
				0, 1.0f
			);
			final ExpandedTerm prefix = new ExpandedTerm(
				0, "stems", new ArrayBitmap(2), ImpactView.of(new byte[]{100}), 0, FulltextTermExactness.PREFIX,
				0, 1.0f
			);
			final FulltextFormula formula = query(token(exact, prefix));

			// both match at distance zero, so only the matching class keeps the prefix's larger impact below
			assertArrayEquals(new int[]{1, 2}, rankedScores(formula, new int[]{1, 2}, 2).primaryKeys());
		}

		@Test
		@DisplayName("Scores are computed for the candidates passed, not for the formula's own result")
		void shouldScoreOnlyThePassedCandidates() {
			final Result result = rankedScores(sampleQuery(), new int[]{5, 7}, 10);

			// each matches one token exactly, so the impact decides: 70 for 7 against 50 for 5
			assertArrayEquals(new int[]{7, 5}, result.primaryKeys());
			assertEquals(2, result.matchedDocuments());
		}

		@Test
		@DisplayName("Repeated scoring requests give the same answer")
		void shouldScoreRepeatably() {
			final FulltextFormula formula = sampleQuery();
			final int[] candidates = {1, 2, 3, 5, 7};

			assertSameScores(rankedScores(formula, candidates, 3), rankedScores(formula, candidates, 3));
		}

		@Test
		@DisplayName("The formula always provides scores")
		void shouldAlwaysProvideScores() {
			assertTrue(sampleQuery().providesFulltextScores());
		}

	}

	@Nested
	@DisplayName("Split-group coverage")
	class SplitCoverage {
		/** The opaque key is available without reading any postings. */
		@Test
		@DisplayName("Constructs and keys split coverage without materializing its postings")
		void shouldKeySplitGroupingWithoutReadingCoverage() {
			final ReadCountingBitmap original = new ReadCountingBitmap(1);
			final ReadCountingBitmap letters = new ReadCountingBitmap(2);
			final ReadCountingBitmap common = new ReadCountingBitmap(
				java.util.stream.IntStream.rangeClosed(1, 10000).toArray());
			final ExpandedTerm a = countedTerm("uhd7800", original);
			final ExpandedTerm b = countedTerm("uhd", letters);
			final ExpandedTerm c = countedTerm("7800", common);
			final ExpandedTerm[][] words = {{a, b, c}};
			original.resetReads();
			letters.resetReads();
			common.resetReads();
			final FulltextFormula first = new FulltextFormula(
				words, new int[][]{{1, 2, 3}}, defaultScoringPolicy(), Map.of(), null);
			final FulltextFormula reordered = new FulltextFormula(
				new ExpandedTerm[][]{{a, c, b}}, new int[][]{{1, 2, 3}}, defaultScoringPolicy(), Map.of(), null);
			assertTrue(first.getKey().isOpaque());
			assertNotEquals(first.getKey(), reordered.getKey());
			assertNotEquals(first.getKey(), new FulltextFormula(words, new int[][]{{0, 2, 3}},
				defaultScoringPolicy(), Map.of(), null).getKey());
			final int roaring = original.roaringReads + letters.roaringReads + common.roaringReads;
			final int arrays = original.arrayReads + letters.arrayReads + common.arrayReads;
			final int other = original.contentReads + letters.contentReads + common.contentReads;
			assertEquals(0, roaring + arrays + other,
				"Coverage posting reads: roaring=" + roaring + ", arrays=" + arrays + ", other=" + other);
			assertArrayEquals(new int[]{1, 2, 3}, rankedScores(first, new int[]{1, 2, 3}, 3).primaryKeys());
			final int[] candidates = java.util.stream.IntStream.rangeClosed(1, 10000).toArray();
			final Result ranked = rankedScores(first, candidates, 3);
			assertSameScores(ranked, rankedScores(reordered, candidates, 3));
			assertArrayEquals(new int[]{1, 2, 3}, ranked.primaryKeys());
			assertEquals(2, (ranked.composites()[0] >>> 56) & 255);
			assertEquals(2, (ranked.composites()[1] >>> 56) & 255);
			assertEquals(1, (ranked.composites()[2] >>> 56) & 255);
			assertSameScores(ranked, rankedScores(first, candidates, 3));
			final FulltextFormula repeated = new FulltextFormula(
				new ExpandedTerm[][]{{a, b, c}, {a, b, c}}, new int[][]{{1, 2, 3}, {1, 2, 3}},
				defaultScoringPolicy(), Map.of(), null);
			final Result repeatedScores = rankedScores(repeated, new int[]{1, 2, 3}, 3);
			assertArrayEquals(new int[]{1, 2, 3}, repeatedScores.primaryKeys());
			assertEquals(4, repeatedScores.composites()[0] >>> 56);
			assertEquals(4, repeatedScores.composites()[1] >>> 56);
			assertEquals(2, repeatedScores.composites()[2] >>> 56);
		}

		/** Empty part ranges remain significant because an original covers them even without part postings. */
		@Test
		@DisplayName("Counts original-only hits across empty parts and deduplicates overlapping part expansions")
		void shouldCoverEmptyPartsAndDeduplicateHits() {
			final FulltextFormula original = new FulltextFormula(
				new ExpandedTerm[][]{{term("code", 0, 1, 1)}}, new int[][]{{1, 1, 1}},
				defaultScoringPolicy(), Map.of(), null);
			assertEquals(2, rankedScores(original, new int[]{1}, 1).composites()[0] >>> 56);
			final FulltextFormula parts = new FulltextFormula(new ExpandedTerm[][]{{
				term("letter", 0, 1, 1, 2, 1), term("variant", 1, 1, 1), term("number", 0, 1, 1)
			}}, new int[][]{{0, 2, 3}}, defaultScoringPolicy(), Map.of(), null);
			final Result scores = rankedScores(parts, new int[]{1, 2}, 2);
			assertEquals(2, scores.composites()[0] >>> 56);
			assertEquals(1, scores.composites()[1] >>> 56);
			final FulltextFormula fuzzy = new FulltextFormula(new ExpandedTerm[][]{{
				term("code", 1, 1, 1), term("part", 1, 1, 1), term("other", 1, 1, 1)
			}}, new int[][]{{1, 2, 3}}, defaultScoringPolicy(), Map.of(), null);
			final long fuzzyScore = rankedScores(fuzzy, new int[]{1}, 1).composites()[0];
			assertEquals(2, fuzzyScore >>> 56);
			assertEquals(254, (fuzzyScore >>> 48) & 255);
			assertEquals(254, (fuzzyScore >>> 40) & 255, "A split group contributes one non-exact word");
		}
	}

	@Nested
	@DisplayName("Expansion identity")
	class ExpansionIdentity {
		/** Each score-source component independently distinguishes equal posting contents. */
		@ParameterizedTest
		@ValueSource(ints = {0, 1, 2})
		@DisplayName("Includes field, term and impact-source identity beside posting contents")
		void shouldIncludeEachScoreSourceComponent(int component) {
			final Bitmap postings = new BaseBitmap(1, 2);
			final ImpactView impacts = ImpactView.of(new byte[]{1, (byte) 255});
			final ExpandedTerm original = new ExpandedTerm(0, "a", postings, impacts, 0, FulltextTermExactness.EXACT, 0,
				1.0f);
			final ExpandedTerm changed = switch (component) {
				case 0 -> new ExpandedTerm(1, "a", postings, impacts, 0, FulltextTermExactness.EXACT, 1, 1.0f);
				case 1 -> new ExpandedTerm(0, "b", postings, impacts, 0, FulltextTermExactness.EXACT, 0, 1.0f);
				case 2 -> new ExpandedTerm(0, "a", postings, ImpactView.of(new byte[]{(byte) 255, 1}), 0,
					FulltextTermExactness.EXACT, 0, 1.0f);
				default -> throw new IllegalArgumentException("Unknown score-source component");
			};
			assertNotEquals(query(token(original)).getKey(), query(token(changed)).getKey());
		}

		/** Equal records cannot make opposite impact distributions interchangeable, including original-only groups. */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Distinguishes equal-posting score sources with opposite impacts and split ranges")
		void shouldDistinguishOppositeImpactSources(boolean split) {
			final ExpandedTerm[][] a = {{new ExpandedTerm(0, "a", new BaseBitmap(1, 2),
				ImpactView.of(new byte[]{1, (byte) 255}), 0, FulltextTermExactness.EXACT, 0, 1.0f)}};
			final ExpandedTerm[][] b = {{new ExpandedTerm(0, "b", new BaseBitmap(1, 2),
				ImpactView.of(new byte[]{(byte) 255, 1}), 0, FulltextTermExactness.EXACT, 0, 1.0f)}};
			final FulltextFormula first = new FulltextFormula(a, split ? new int[][]{{1, 1, 1}} : null,
				defaultScoringPolicy(), Map.of(), null);
			final FulltextFormula second = new FulltextFormula(b, split ? new int[][]{{1, 1, 1}} : null,
				defaultScoringPolicy(), Map.of(), null);
			assertArrayEquals(new int[]{2, 1}, rankedScores(first, new int[]{1, 2}, 2).primaryKeys());
			assertArrayEquals(new int[]{1, 2}, rankedScores(second, new int[]{1, 2}, 2).primaryKeys());
			assertNotEquals(first.getKey(), second.getKey());
		}
	}

	@Nested
	@DisplayName("Split boundary validation")
	class RangeValidation {
		/** Non-null rows are required even for ordinary words, which use an empty row. */
		@Test
		@DisplayName("Rejects a null part row with a domain assertion")
		void shouldRejectNullPartRows() {
			assertThrows(GenericEvitaInternalError.class, () -> new FulltextFormula(
				new ExpandedTerm[][]{{term("a", 0, 1, 1)}}, new int[][]{null}, defaultScoringPolicy(), Map.of(), null));
		}
	}

	@Nested
	@DisplayName("Formula contract")
	class Contract {

		@Test
		@DisplayName("A fulltext key is instance-local and propagates through an ancestor")
		void shouldKeepFulltextScoringInstanceLocal() {
			final FulltextFormula first = sampleQuery();
			final FulltextFormula second = sampleQuery();

			assertSame(first.getKey(), first.getKey());
			assertTrue(first.getKey().isOpaque());
			assertNotEquals(first.getKey(), second.getKey());
			assertTrue(new AndFormula(first, new ConstantFormula(new ArrayBitmap(1, 2))).getKey().isQueryLocal());
		}

		@Test
		@DisplayName("Token and term order preserve membership and scores")
		void shouldScoreIndependentlyOfOrder() {
			final ExpandedTerm a = term("a", 0, 1, 1, 2, 1);
			final ExpandedTerm b = term("b", 1, 3, 1);
			final ExpandedTerm c = term("c", 0, 2, 1, 3, 1);

			final FulltextFormula first = query(token(a, b), token(c));
			final FulltextFormula reordered = query(token(c), token(b, a));
			assertArrayEquals(first.compute().getArray(), reordered.compute().getArray());
			assertSameScores(
				rankedScores(first, new int[]{1, 2, 3}, 3), rankedScores(reordered, new int[]{1, 2, 3}, 3)
			);
		}

		@Test
		@DisplayName("Postings and edit distance affect membership and scores")
		void shouldRespectPostingsAndDistance() {
			final Bitmap postings = new ArrayBitmap(1, 2);
			final ImpactView impacts = ImpactView.of(new byte[]{1, 1});
			final FulltextFormula exact = query(token(new ExpandedTerm(0, "a", postings, impacts, 0,
				FulltextTermExactness.EXACT, 0, 1f)));
			final FulltextFormula other = query(token(new ExpandedTerm(0, "a", new ArrayBitmap(1, 3), impacts, 0,
				FulltextTermExactness.EXACT, 0, 1f)));
			final FulltextFormula fuzzy = query(token(new ExpandedTerm(0, "a", postings, impacts, 1,
				FulltextTermExactness.FUZZY, 0, 1f)));
			assertArrayEquals(new int[]{1, 2}, exact.compute().getArray());
			assertArrayEquals(new int[]{1, 3}, other.compute().getArray());
			assertNotEquals(
				rankedScores(exact, new int[]{1}, 1).composites()[0],
				rankedScores(fuzzy, new int[]{1}, 1).composites()[0]
			);
		}

		@Test
		@DisplayName("Matching classes differ for exact and prefix expansions with zero edits")
		void shouldRespectExactness() {
			final Bitmap postings = new ArrayBitmap(1, 2);
			final ImpactView impacts = ImpactView.of(new byte[]{1, 1});
			final ExpandedTerm exact = new ExpandedTerm(0, "a", postings, impacts, 0, FulltextTermExactness.EXACT, 0,
				1f);
			final ExpandedTerm prefix = new ExpandedTerm(0, "a", postings, impacts, 0, FulltextTermExactness.PREFIX, 0,
				1f);
			assertArrayEquals(new FulltextTermExactness[]{FulltextTermExactness.EXACT},
				query(token(exact)).getWordClasses(1));
			assertArrayEquals(new FulltextTermExactness[]{FulltextTermExactness.PREFIX},
				query(token(prefix)).getWordClasses(1));
		}

		@Test
		@DisplayName("Moving a term to another token requires matching both tokens")
		void shouldRespectTokenGrouping() {
			final ExpandedTerm a = term("a", 0, 1, 1);
			final ExpandedTerm b = term("b", 0, 2, 1);
			assertArrayEquals(new int[]{1, 2}, query(token(a, b)).compute().getArray());
			assertTrue(query(token(a), token(b)).compute().isEmpty());
		}

		@Test
		@DisplayName("A query without tokens is refused")
		void shouldRefuseAQueryWithoutTokens() {
			assertThrows(GenericEvitaInternalError.class, () -> new FulltextFormula(new ExpandedTerm[0][], null,
				defaultScoringPolicy(), Map.of(), null));
		}

		@Test
		@DisplayName("More tokens than the scorer can count are refused")
		void shouldRefuseTooManyTokens() {
			final ExpandedTerm[][] tokens = new ExpandedTerm[FulltextPhaseOneScorer.MAX_QUERY_TOKENS + 1][];
			for (int i = 0; i < tokens.length; i++) {
				tokens[i] = token(term("t" + i, 0, 1, 1));
			}
			assertThrows(GenericEvitaInternalError.class, () -> new FulltextFormula(tokens, null,
				defaultScoringPolicy(), Map.of(), null));
		}

		@Test
		@DisplayName("The most tokens and the largest edit distance the scorer can count are accepted")
		void shouldAcceptTheLargestTokenCountAndDistance() {
			final ExpandedTerm[][] tokens = new ExpandedTerm[FulltextPhaseOneScorer.MAX_QUERY_TOKENS][];
			tokens[0] = token(term("far", FulltextPhaseOneScorer.MAX_DISTANCE, 1, 1));
			for (int i = 1; i < tokens.length; i++) {
				tokens[i] = token(term("t" + i, 0, 1, 1));
			}
			final FulltextFormula formula = new FulltextFormula(tokens, null, defaultScoringPolicy(), Map.of(), null);

			assertArrayEquals(new int[]{1}, formula.compute().getArray());
			assertArrayEquals(new int[]{1}, rankedScores(formula, new int[]{1}, 1).primaryKeys());
		}

		@Test
		@DisplayName("A term whose impacts do not align with its postings is refused")
		void shouldRefuseMisalignedImpacts() {
			assertThrows(
				GenericEvitaInternalError.class,
				() -> new ExpandedTerm(0, "a", new ArrayBitmap(1, 2), ImpactView.of(new byte[]{1}), 0,
					FulltextTermExactness.EXACT, 0, 1.0f)
			);
		}

		@Test
		@DisplayName("An edit distance outside the scorer's lane is refused")
		void shouldRefuseAnOutOfRangeDistance() {
			assertThrows(GenericEvitaInternalError.class, () -> term("a", -1, 1, 1));
			assertThrows(
				GenericEvitaInternalError.class, () -> term("a", FulltextPhaseOneScorer.MAX_DISTANCE + 1, 1, 1)
			);
		}

		@Test
		@DisplayName("The formula takes no inner formulas")
		void shouldRefuseInnerFormulas() {
			assertThrows(UnsupportedOperationException.class, () -> sampleQuery().getCloneWithInnerFormulas());
		}

		@Test
		@DisplayName("The verbose form names every term")
		void shouldPrintEveryTerm() {
			final String verbose = sampleQuery().toStringVerbose();

			assertTrue(verbose.contains("0:kol (3)"), verbose);
			assertTrue(verbose.contains("0:kolo~1 (1)"), verbose);
			assertTrue(verbose.contains("0:hrad (3)"), verbose);
		}

	}

	@Test
	@DisplayName("Requires a retained query place when describing its weight")
	void shouldRejectMissingRetainedPlace() {
		final FulltextFormula formula = queryWithoutLogicalPlace();

		assertEquals(
			"Fulltext formula for Article, locale en, search amber has no logical place for retained place id 0.",
			assertThrows(GenericEvitaInternalError.class, () -> formula.describePlaces(Map.of())).getMessage());
	}

	@Test
	@DisplayName("Requires a query place when creating scoring expansions")
	void shouldRejectMissingScoringPlace() {
		final FulltextFormula formula = queryWithoutLogicalPlace();

		assertEquals(
			"Fulltext formula for Article, locale en, search amber has no logical place for scoring place id 0.",
			assertThrows(GenericEvitaInternalError.class,
				() -> formula.getFulltextScores(new int[]{1}, Map.of())).getMessage());
	}

	@Nonnull
	private static FulltextFormula queryWithoutLogicalPlace() {
		return new FulltextFormula(
			new ExpandedTerm[][]{token(term("amber", 0, 1, 1))}, null,
			new FulltextScoringPolicy(Map.of(), Map.of()), Map.of(),
			new SourceIdentity(textMatches("amber"),
				"Article", Locale.ENGLISH, null)
		);
	}

	/** Covers the term selection and ordering of the one-line card the formula plan shows for a fulltext node. */
	@Nested
	@DisplayName("Plan card")
	class PlanCard {

		/** The bound applies to the listed inexact terms; the ones past it are only counted. */
		@ParameterizedTest
		@ValueSource(ints = {10, 11})
		@DisplayName("Lists at most ten inexact terms of a token and counts the rest")
		void shouldListAtMostTenInexactTermsAndCountTheRest(int count) {
			final ExpandedTerm[] terms = IntStream.range(0, count)
				.mapToObj(i -> cardTerm("t" + (char) ('a' + i), FulltextTermExactness.PREFIX, 0, 1))
				.toArray(ExpandedTerm[]::new);

			final String card = query(terms).describeForPlan(List.of(), null);

			final String listed = "FULLTEXT MATCH OF 1 TOKENS · token 1: ta PREFIX place 0 1, tb PREFIX place 0 1, " +
				"tc PREFIX place 0 1, td PREFIX place 0 1, te PREFIX place 0 1, tf PREFIX place 0 1, " +
				"tg PREFIX place 0 1, th PREFIX place 0 1, ti PREFIX place 0 1, tj PREFIX place 0 1";
			assertEquals(count == 10 ? listed : listed + ", +1 more", card);
		}

		/** Equal posting counts fall back to the term text, so the card does not depend on the expansion order. */
		@Test
		@DisplayName("Orders inexact terms by posting count, then by term")
		void shouldOrderInexactTermsByPostingCountThenByTerm() {
			final FulltextFormula formula = query(token(
				cardTerm("delta", FulltextTermExactness.FUZZY, 1, 1),
				cardTerm("beta", FulltextTermExactness.PREFIX, 0, 1),
				cardTerm("gamma", FulltextTermExactness.PREFIX, 0, 2),
				cardTerm("alpha", FulltextTermExactness.FUZZY, 2, 1)
			));

			final String card = formula.describeForPlan(List.of(), null);

			assertEquals(
				"FULLTEXT MATCH OF 1 TOKENS · token 1: gamma PREFIX place 0 2, alpha FUZZY d2 place 0 1, " +
					"beta PREFIX place 0 1, delta FUZZY d1 place 0 1",
				card
			);
		}

		/** Exact terms are never capped: the bound counts inexact terms only. */
		@Test
		@DisplayName("Lists every exact term beyond the inexact bound")
		void shouldListEveryExactTermBeyondTheInexactBound() {
			final ExpandedTerm[] terms = new ExpandedTerm[12];
			terms[0] = cardTerm("near", FulltextTermExactness.FUZZY, 1, 1);
			for (int i = 1; i < terms.length; i++) {
				terms[i] = cardTerm(String.valueOf((char) ('a' + i - 1)), FulltextTermExactness.EXACT, 0, 1);
			}

			final String card = query(terms).describeForPlan(List.of(), null);

			assertEquals(
				"FULLTEXT MATCH OF 1 TOKENS · token 1: a EXACT place 0 1, b EXACT place 0 1, c EXACT place 0 1, " +
					"d EXACT place 0 1, e EXACT place 0 1, f EXACT place 0 1, g EXACT place 0 1, h EXACT place 0 1, " +
					"i EXACT place 0 1, j EXACT place 0 1, k EXACT place 0 1, near FUZZY d1 place 0 1",
				card
			);
		}

		/** A line break inside a term would split the card across lines of the printed profile. */
		@Test
		@DisplayName("Escapes line breaks inside a term")
		void shouldEscapeLineBreaksInsideATerm() {
			final FulltextFormula formula = query(token(cardTerm("a\r\nb", FulltextTermExactness.EXACT, 0, 1)));

			final String card = formula.describeForPlan(List.of(), null);

			assertEquals("FULLTEXT MATCH OF 1 TOKENS · token 1: a\\r\\nb EXACT place 0 1", card);
		}

		/**
		 * Creates a term in place 0, which the formula has no place entry for, with postings `1..postings`.
		 *
		 * @param term      the term
		 * @param exactness the matching class of the term
		 * @param distance  the edit distance
		 * @param postings  the number of postings
		 * @return the term in field 0
		 */
		@Nonnull
		private static ExpandedTerm cardTerm(
			@Nonnull String term, @Nonnull FulltextTermExactness exactness, int distance, int postings
		) {
			return new ExpandedTerm(
				0, term, new ArrayBitmap(IntStream.rangeClosed(1, postings).toArray()),
				ImpactView.of(new byte[postings]), distance, exactness, 0, 1.0f
			);
		}
	}

	@Nested
	@DisplayName("Over a real index")
	class OverARealIndex {

		@Test
		@DisplayName("Random queries match exactly the entities containing every query word in a searched field")
		void shouldMatchLikeABruteForceOracle() {
			final Random random = new Random(42);
			final FulltextIndex index = new FulltextIndex();
			final String[] fields = {"title", "body"};
			final int entityCount = 200;
			// per entity and field, the set of analyzed terms - the oracle
			final List<List<Set<String>>> model = new ArrayList<>(entityCount);
			for (int pk = 0; pk < entityCount; pk++) {
				final List<Set<String>> entityTerms = new ArrayList<>(fields.length);
				for (final String field : fields) {
					final String value = randomText(random, 1 + random.nextInt(4));
					index.addValue(attribute(field), pk, testAnalyzer(), 25.0, null, value);
					entityTerms.add(termsOf(value));
				}
				model.add(entityTerms);
			}

			// the oracle proves nothing over rounds that all match nothing, so the matching ones are counted
			int matchingRounds = 0;
			int matchingMultiWordRounds = 0;
			for (int round = 0; round < 200; round++) {
				final int wordCount = 1 + random.nextInt(3);
				final List<Set<String>> queryWords = new ArrayList<>(wordCount);
				final ExpandedTerm[][] tokens = new ExpandedTerm[wordCount][];
				for (int w = 0; w < wordCount; w++) {
					final Set<String> wordTerms = termsOf(VOCABULARY[random.nextInt(VOCABULARY.length)]);
					queryWords.add(wordTerms);
					tokens[w] = expand(index, fields, wordTerms);
				}
				final FulltextFormula formula = new FulltextFormula(
					tokens, null, defaultScoringPolicy(), Map.of(), null);

				final TreeSet<Integer> expected = new TreeSet<>();
				for (int pk = 0; pk < entityCount; pk++) {
					if (matchesEveryWord(model.get(pk), queryWords)) {
						expected.add(pk);
					}
				}
				final int[] actual = formula.compute().getArray();
				assertArrayEquals(
					expected.stream().mapToInt(Integer::intValue).toArray(), actual,
					() -> "Round " + formula.toStringVerbose()
				);
				if (actual.length > 0) {
					matchingRounds++;
					if (wordCount >= 2) {
						matchingMultiWordRounds++;
					}
					assertSameScores(
						scoreTopN(actual, expansionsOf(formula), actual.length, (int[][]) null),
						rankedScores(formula, actual, actual.length)
					);
				}
			}
			assertTrue(matchingRounds > 0, "Some round must match an entity.");
			assertTrue(matchingMultiWordRounds > 0, "Some round of several words must match an entity.");
		}

		@Test
		@DisplayName("Postings past the sorted-array tier match and score like array-tier ones, and stay untouched")
		void shouldMatchAndScoreOverBitmapTierPostings() {
			final FulltextIndex index = new FulltextIndex();
			final int body = registerExactField(index, attribute("body"), 25.0);
			// two terms past the sorted-array tier, into bitmaps spanning three roaring containers, sharing every
			// multiple of 97 * 89; and a term in the array tier on multiples of 89 alone - each value repeating its
			// terms a varying number of times, so the impacts differ
			final TreeSet<Integer> kolo = new TreeSet<>();
			final TreeSet<Integer> hrad = new TreeSet<>();
			final TreeSet<Integer> kola = new TreeSet<>();
			final Map<Integer, StringBuilder> bodies = new TreeMap<>();
			for (int primaryKey = 0; primaryKey <= 140_000; primaryKey += 97) {
				bodies.computeIfAbsent(primaryKey, pk -> new StringBuilder(64))
					.append("kolo ".repeat(1 + primaryKey % 5));
				kolo.add(primaryKey);
			}
			for (int primaryKey = 0; primaryKey <= 140_000; primaryKey += 89) {
				bodies.computeIfAbsent(primaryKey, pk -> new StringBuilder(64))
					.append("hrad ".repeat(1 + primaryKey % 3));
				hrad.add(primaryKey);
			}
			for (final Map.Entry<Integer, StringBuilder> value : bodies.entrySet()) {
				addWords(index, attribute("body"), value.getKey(), value.getValue().toString());
			}
			for (int multiple = 1; multiple <= 10; multiple++) {
				addWords(index, attribute("title"), 89 * multiple, "kola ".repeat(multiple));
				kola.add(89 * multiple);
			}
			assertInstanceOf(TransactionalBitmap.class, postingsOf(index, body, "kolo"), "The fixture needs a bitmap.");
			assertInstanceOf(TransactionalBitmap.class, postingsOf(index, body, "hrad"), "The fixture needs a bitmap.");
			final int[] koloBefore = postingsOf(index, body, "kolo").getArray();
			final int[] hradBefore = postingsOf(index, body, "hrad").getArray();
			final byte[] koloImpactsBefore = impactsOf(index, body, "kolo");
			final byte[] hradImpactsBefore = impactsOf(index, body, "hrad");

			final String[] fields = {"body", "title"};
			// a two-term token takes the union branch, a single-term one the branch adopting the posting bitmap
			final FulltextFormula formula = new FulltextFormula(
				new ExpandedTerm[][]{
					expand(index, fields, Set.of("kolo", "kola")),
					expand(index, fields, Set.of("hrad"))
				},
				null, defaultScoringPolicy(), Map.of(), null
			);
			final TreeSet<Integer> expected = new TreeSet<>(kolo);
			expected.addAll(kola);
			expected.retainAll(hrad);
			final int[] actual = formula.compute().getArray();

			assertArrayEquals(expected.stream().mapToInt(Integer::intValue).toArray(), actual);
			assertTrue(actual.length > kola.size(), "Both tiers must contribute to the match.");
			assertSameScores(
				scoreTopN(actual, expansionsOf(formula), actual.length, (int[][]) null),
				rankedScores(formula, actual, actual.length)
			);
			// the formula reads the dictionary's own posting bitmaps and impacts, it must never write them
			assertArrayEquals(koloBefore, postingsOf(index, body, "kolo").getArray());
			assertArrayEquals(hradBefore, postingsOf(index, body, "hrad").getArray());
			assertArrayEquals(koloImpactsBefore, impactsOf(index, body, "kolo"));
			assertArrayEquals(hradImpactsBefore, impactsOf(index, body, "hrad"));
		}

		/**
		 * Composes a text of random vocabulary words.
		 *
		 * @param random    the source of randomness
		 * @param wordCount how many words
		 * @return the text
		 */
		@Nonnull
		private String randomText(@Nonnull Random random, int wordCount) {
			final StringBuilder sb = new StringBuilder(wordCount * 12);
			for (int i = 0; i < wordCount; i++) {
				sb.append(VOCABULARY[random.nextInt(VOCABULARY.length)]).append(' ');
			}
			return sb.toString();
		}

		/**
		 * Analyzes a text into the set of its terms.
		 *
		 * @param text the text
		 * @return the terms
		 */
		@Nonnull
		private Set<String> termsOf(@Nonnull String text) {
			final Set<String> terms = new TreeSet<>();
			for (final AnalyzedTerm term : collectTerms(analyzer, text)) {
				terms.add(term.term());
			}
			return terms;
		}

		/**
		 * Expands a query word's terms into the terms of every searched field the index holds them in.
		 *
		 * @param index     the index
		 * @param fields    the searched fields
		 * @param wordTerms the analyzed terms of the word
		 * @return the token
		 */
		@Nonnull
		private ExpandedTerm[] expand(
			@Nonnull FulltextIndex index,
			@Nonnull String[] fields,
			@Nonnull Set<String> wordTerms
		) {
			final List<ExpandedTerm> result = new ArrayList<>(fields.length * wordTerms.size());
			for (final String field : fields) {
				final int fieldId = index.getFieldId(attribute(field));
				for (final String term : wordTerms) {
					// looked up the way the query path does: the walk from the term itself, whose first key is the
					// term when the field holds it
					index.forEachTerm(fieldId, term, (visited, postings, impacts) -> {
						if (visited.equals(term) && !postings.isEmpty()) {
							result.add(new ExpandedTerm(fieldId, visited, postings, impacts, 0,
								FulltextTermExactness.EXACT, fieldId, 1.0f));
						}
						return false;
					});
				}
			}
			return result.toArray(ExpandedTerm[]::new);
		}

		/**
		 * The oracle: does the entity contain, for every query word, one of the word's terms in some field?
		 *
		 * @param entityTerms the entity's terms per field
		 * @param queryWords  the terms of each query word
		 * @return true when every word is matched
		 */
		private boolean matchesEveryWord(
			@Nonnull List<Set<String>> entityTerms,
			@Nonnull List<Set<String>> queryWords
		) {
			for (final Set<String> word : queryWords) {
				boolean found = false;
				for (final Set<String> fieldTerms : entityTerms) {
					for (final String term : word) {
						if (fieldTerms.contains(term)) {
							found = true;
							break;
						}
					}
				}
				if (!found) {
					return false;
				}
			}
			return true;
		}

	}

	@Nested
	@DisplayName("Behind the prefetch wrappers")
	class BehindPrefetchWrappers {

		@Test
		@DisplayName("A SHALLOW lookup stops at the selection wrapper, which therefore has to delegate the scores")
		void shouldStopAtTheSelectionWrapper() {
			final FulltextFormula fulltext = sampleQuery();
			final SelectionFormula selection = new SelectionFormula(fulltext, new FailingFilter());
			final Formula root = new AndFormula(selection, new ConstantFormula(new ArrayBitmap(1, 2, 3)));

			final Collection<FulltextScoreAccessor> found =
				FormulaFinder.find(root, FulltextScoreAccessor.class, LookUp.SHALLOW);

			// this is the trap: the fulltext formula itself is never reached, only the wrapper above it
			assertEquals(List.of(selection), List.copyOf(found));
			assertTrue(selection.providesFulltextScores());
			final int[] candidates = {1, 2, 3, 7};
			assertSameScores(rankedScores(fulltext, candidates, 3), rankedScores(selection, candidates, 3));
		}

		@Test
		@DisplayName("The selection wrapper finds the fulltext formula in a container and in a nested wrapper")
		void shouldDelegateThroughContainersAndNestedWrappers() {
			final FulltextFormula fulltext = sampleQuery();
			final SelectionFormula inner = new SelectionFormula(fulltext, new FailingFilter());
			final SelectionFormula outer = new SelectionFormula(
				new AndFormula(inner, new ConstantFormula(new ArrayBitmap(2, 3))), new FailingFilter()
			);
			final int[] candidates = {2, 3};

			assertTrue(outer.providesFulltextScores());
			assertSameScores(rankedScores(fulltext, candidates, 2), rankedScores(outer, candidates, 2));
		}

		@Test
		@DisplayName("Scores never come from the alternative - the score is keyed by primary key, not entity content")
		void shouldNeverAskTheAlternativeForScores() {
			final FulltextFormula fulltext = sampleQuery();
			final ScoringFilter alternative = new ScoringFilter(null);
			final SelectionFormula selection = new SelectionFormula(fulltext, alternative);
			final int[] candidates = {1, 2, 3};

			assertSameScores(rankedScores(fulltext, candidates, 3), rankedScores(selection, candidates, 3));
			assertFalse(alternative.asked);
		}

		@Test
		@DisplayName("A selection wrapper without a fulltext formula inside provides no scores")
		void shouldProvideNoScoresWithoutAFulltextFormula() {
			final SelectionFormula selection = new SelectionFormula(
				new ConstantFormula(new ArrayBitmap(1, 2)), new FailingFilter()
			);

			assertFalse(selection.providesFulltextScores());
			assertThrows(GenericEvitaInternalError.class, () -> rankedScores(selection, new int[]{1}, 1));
		}

		@Test
		@DisplayName("A selection wrapper without fulltext does not count as a score source of an outer wrapper")
		void shouldSkipWrappersWithoutScores() {
			final FulltextFormula fulltext = sampleQuery();
			final SelectionFormula plain = new SelectionFormula(
				new ConstantFormula(new ArrayBitmap(1, 2, 3)), new FailingFilter()
			);
			final SelectionFormula outer = new SelectionFormula(new AndFormula(plain, fulltext), new FailingFilter());
			final int[] candidates = {2, 3};

			assertSameScores(rankedScores(fulltext, candidates, 2), rankedScores(outer, candidates, 2));
		}

		@Test
		@DisplayName("A selection wrapper over two fulltext formulas refuses to pick one")
		void shouldRefuseTwoScoreSources() {
			final SelectionFormula selection = new SelectionFormula(
				new AndFormula(sampleQuery(), query(token(term("x", 0, 2, 1)))), new FailingFilter()
			);

			assertTrue(selection.providesFulltextScores());
			assertThrows(GenericEvitaInternalError.class, () -> rankedScores(selection, new int[]{2}, 1));
		}

		@Test
		@DisplayName("The entity filtering wrapper delegates to an alternative that provides scores")
		void shouldDelegateEntityFilteringToAScoringAlternative() {
			final FulltextFormula fulltext = sampleQuery();
			final EntityFilteringFormula filtering = new EntityFilteringFormula("test", new ScoringFilter(fulltext));
			final int[] candidates = {1, 2, 3};

			assertTrue(filtering.providesFulltextScores());
			assertSameScores(rankedScores(fulltext, candidates, 3), rankedScores(filtering, candidates, 3));
		}

		@Test
		@DisplayName("The entity filtering wrapper over a plain alternative provides no scores")
		void shouldProvideNoScoresFromAPlainEntityFilteringAlternative() {
			final EntityFilteringFormula plain = new EntityFilteringFormula("test", new FailingFilter());
			final EntityFilteringFormula silent = new EntityFilteringFormula("test", new ScoringFilter(null));

			assertFalse(plain.providesFulltextScores());
			assertFalse(silent.providesFulltextScores());
			assertThrows(GenericEvitaInternalError.class, () -> rankedScores(plain, new int[]{1}, 1));
		}

	}

	/**
	 * An alternative filter that must never be used - every test here exercises the delegate path.
	 */
	static final class FailingFilter implements EntityToBitmapFilter {

		private static final long CLASS_ID = -7919462745826970021L;

		@Override
		public long getClassId() {
			return CLASS_ID;
		}

		@Nonnull
		@Override
		public IdentityRecord identity() {
			return new Identity();
		}

		record Identity() implements IdentityRecord {
			@Override
			public long classId() {
				return CLASS_ID;
			}
		}


		@Nullable
		@Override
		public EntityFetchRequire getEntityRequire() {
			return null;
		}

		@Nonnull
		@Override
		public Bitmap filter(@Nonnull QueryExecutionContext context) {
			throw new AssertionError("The alternative must not be evaluated.");
		}

	}

	/**
	 * An alternative filter that is also a fulltext score source, either backed by a formula or providing none, and
	 * records whether it was asked for scores.
	 */
	static final class ScoringFilter implements EntityToBitmapFilter, FulltextScoreAccessor {

		private static final long CLASS_ID = 5371071953893858952L;

		@Override
		public long getClassId() {
			return CLASS_ID;
		}

		@Nonnull
		@Override
		public IdentityRecord identity() {
			return new Identity(IdentityToken.OPAQUE);
		}

		record Identity(@Nonnull IdentityToken filter) implements IdentityRecord {
			@Override
			public long classId() {
				return CLASS_ID;
			}

			@Override
			public void describeTo(@Nonnull KeyAccumulator accumulator) {
				accumulator.add(this.filter);
			}
		}

		/**
		 * The formula the scores come from, or null when this source provides none.
		 */
		@IdentityExempt(IdentityExempt.Reason.DECOMPOSED)
		@Nullable private final FulltextFormula source;
		/**
		 * Whether scores were requested.
		 */
		@IdentityExempt(IdentityExempt.Reason.STATE)
		private boolean asked;

		ScoringFilter(@Nullable FulltextFormula source) {
			this.source = source;
		}

		@Nullable
		@Override
		public EntityFetchRequire getEntityRequire() {
			return null;
		}

		@Nonnull
		@Override
		public Bitmap filter(@Nonnull QueryExecutionContext context) {
			throw new AssertionError("The alternative must not be evaluated.");
		}

		@Override
		public boolean providesFulltextScores() {
			return this.source != null;
		}

		/** Supplies the fixture's aligned score vector through the production scoring contract. */
		@Nonnull
		@Override
		public Result getFulltextScores(
			@Nonnull int[] candidates,
			@Nonnull Map<FulltextScoringPolicy.Place, Float> weights
		) {
			this.asked = true;
			if (this.source == null) {
				throw new AssertionError("This source provides no scores.");
			}
			return this.source.getFulltextScores(candidates, weights);
		}

	}

	/**
	 * Draws about `count` distinct primary keys below `bound`, ascending.
	 *
	 * @param random the source of randomness
	 * @param count  how many keys to draw on average
	 * @param bound  exclusive upper bound of the keys
	 * @return the keys, at least one
	 */
	@Nonnull
	private static int[] randomPostings(@Nonnull Random random, int count, int bound) {
		final double meanExtraGap = Math.max(0.0, (double) bound / count - 1.0);
		int[] values = new int[count + count / 2 + 8];
		int size = 0;
		long value = (long) (random.nextDouble() * (meanExtraGap + 1.0));
		while (value < bound) {
			if (size == values.length) {
				values = Arrays.copyOf(values, size * 2);
			}
			values[size++] = (int) value;
			value += 1 + (long) (-Math.log(1.0 - random.nextDouble()) * meanExtraGap);
		}
		if (size == 0) {
			values[size++] = random.nextInt(bound);
		}
		return Arrays.copyOf(values, size);
	}

}
