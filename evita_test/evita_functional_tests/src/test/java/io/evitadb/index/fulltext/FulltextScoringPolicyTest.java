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

package io.evitadb.index.fulltext;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.Random;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Verifies the policy's exact fixed-point shares: the bonus of the other strengths and the reference factor. */
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Fulltext scoring policy")
class FulltextScoringPolicyTest {

	/**
	 * Computes the exact share of a value from the factor's exact binary value, rounded half up.
	 *
	 * @param factor the share as the engine stores it
	 * @param value the value in fixed-point units
	 * @return the rounded share
	 */
	private static long halfUp(float factor, long value) {
		return new BigDecimal(factor).multiply(BigDecimal.valueOf(value)).setScale(0, RoundingMode.HALF_UP)
			.longValueExact();
	}

	/** The share of the other strengths that is added to the best strength. */
	@Nested
	@DisplayName("Bonus of the other strengths")
	class Bonus {

		/** Neither a zero coefficient nor an empty remainder grants anything. */
		@Test
		@DisplayName("Grants nothing for a zero coefficient or without other strengths")
		void shouldGrantNothingWhenTheCoefficientOrTheOtherStrengthsAreZero() {
			final FulltextScoringPolicy zero = new FulltextScoringPolicy(Map.of(), 0f);

			assertEquals(0, zero.bonus(0));
			assertEquals(0, zero.bonus(1));
			assertEquals(0, zero.bonus(Long.MAX_VALUE));
			assertEquals(0, new FulltextScoringPolicy(Map.of(), -0f).bonus(1000));
			assertEquals(0, new FulltextScoringPolicy(Map.of(), 0.3f).bonus(0));
		}

		/** An exact half of a fixed-point unit goes to the larger bonus. */
		@Test
		@DisplayName("Rounds an exact half of a fixed-point unit upward")
		void shouldRoundHalfUpWhenTheShareEndsInAHalf() {
			final FulltextScoringPolicy half = new FulltextScoringPolicy(Map.of(), 0.5f);

			assertEquals(1, half.bonus(1));
			assertEquals(1, half.bonus(2));
			assertEquals(2, half.bonus(3));
		}

		/** Both guards of the long arithmetic hand over to exact arithmetic without losing the rounding. */
		@Test
		@DisplayName("Stays exact when the coefficient's denominator or the product leaves the long range")
		void shouldStayExactWhenTheProductLeavesTheLongRange() {
			// 2^-40 is the significand 2^23 over 2^63, so its denominator alone leaves the long range
			final FulltextScoringPolicy tiny = new FulltextScoringPolicy(Map.of(), Math.scalb(1f, -40));
			// 0.5 is the significand 2^23 over 2^24, so other strengths from 2^39 on overflow the product
			final FulltextScoringPolicy half = new FulltextScoringPolicy(Map.of(), 0.5f);

			assertEquals(0, tiny.bonus((1L << 39) - 1));
			assertEquals(1, tiny.bonus(1L << 39));
			assertEquals(2, tiny.bonus(3L << 39));
			assertEquals(1L << 38, half.bonus((1L << 39) - 1));
			assertEquals((1L << 39) + 1, half.bonus((1L << 40) + 1));
			assertEquals(1L << 62, half.bonus(Long.MAX_VALUE));
		}

		/** The combined strength is the best strength plus the exact bonus, saturated once. */
		@Test
		@DisplayName("Combines the best strength with the exact bonus and saturates the sum once")
		void shouldCombineAsBestPlusBonusWhenCoefficientsAndStrengthsVary() {
			final Random random = new Random(70321);
			final float[] coefficients = {
				0f, Float.MIN_VALUE, Math.scalb(1f, -40), 0.1f, 0.3f, 0.5f, Math.nextDown(1f), 1f
			};
			for (int trial = 0; trial < 20_000; trial++) {
				final float coefficient = random.nextBoolean()
					? coefficients[random.nextInt(coefficients.length)] : random.nextFloat();
				final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), coefficient);
				final int best = random.nextInt(FulltextScoringPolicy.MAX_STRENGTH + 1);
				// half the trials sum a few capped strengths, the rest any sum keeping best + others within a long
				final long others = random.nextBoolean()
					? random.nextInt(4 * (FulltextScoringPolicy.MAX_STRENGTH + 1))
					: random.nextLong(Long.MAX_VALUE - best);

				final long bonus = policy.bonus(others);

				final String context = "coefficient " + coefficient + ", best " + best + ", others " + others;
				assertEquals(halfUp(coefficient, others), bonus, context);
				assertEquals((int) Math.min(FulltextScoringPolicy.MAX_STRENGTH, best + bonus),
					policy.combine(best, best + others), context);
			}
		}

		/** The reported coefficient is the one composition uses, with a negative zero normalized. */
		@Test
		@DisplayName("Reports the effective coefficient")
		void shouldReportTheEffectiveCoefficientWhenConstructed() {
			assertEquals(0.3f, new FulltextScoringPolicy(Map.of(), 0.3f).getOtherPlacesShare());
			// float equality compares bits, so a negative zero would fail here
			assertEquals(0f, new FulltextScoringPolicy(Map.of(), -0f).getOtherPlacesShare());
		}
	}

	/** The factor applied to the best target strength of a reference place. */
	@Nested
	@DisplayName("Reference target factor")
	class ReferenceTargetFactor {

		/** The declared factor and the fixed-point weighting of the scoring path must not drift apart. */
		@Test
		@DisplayName("Weights every reachable strength by the declared factor, rounded half up")
		void shouldMatchTheDeclaredFactorWhenWeightingAnyReachableStrength() {
			for (int strength = 0; strength <= FulltextScoringPolicy.MAX_STRENGTH; strength++) {
				assertEquals(halfUp(FulltextScoringPolicy.REFERENCE_TARGET_FACTOR, strength),
					FulltextScoringPolicy.weightReferenceStrength(strength), "strength " + strength);
			}
		}
	}

	/** Checks that telemetry can reconstruct the scorer's packed ordering key. */
	@Nested
	@DisplayName("Composite lanes")
	class CompositeLanes {
		/** Quality lanes invert the packed bytes and strength covers its full unsigned range. */
		@Test
		@DisplayName("Decodes the packed lanes at their boundaries")
		void shouldUnpackScoreWhenLanesReachTheirBoundaries() {
			final int[] boundaries = {0, 1, 254, 255};
			for (final int matched : boundaries) {
				for (final int typo : boundaries) {
					for (final int inexact : boundaries) {
						for (final int strength : new int[]{0, 65535}) {
							final long packed = (long) matched << 56 | (long) (255 - typo) << 48 |
								(long) (255 - inexact) << 40 | (long) strength << 24;
							if (packed == 0) {
								// The zero composite is the unscored sentinel.
								continue;
							}
							assertEquals(matched, FulltextScoringPolicy.decodeMatchedUnits(packed));
							assertEquals(typo, FulltextScoringPolicy.decodeTypoPenalty(packed));
							assertEquals(inexact, FulltextScoringPolicy.decodeExactnessPenalty(packed));
							assertEquals(strength, FulltextScoringPolicy.strength(packed));
						}
					}
				}
			}
		}
	}
}
