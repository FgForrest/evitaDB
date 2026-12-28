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

import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.typo.FulltextTypoParameters;

import javax.annotation.Nonnull;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Shared production cap resolution and alphabetic fixtures for expansion tests. */
public final class FulltextExpansionTestSupport {
	/** Utility class. */
	private FulltextExpansionTestSupport() { }

	/** Resolves the JVM-start tuning property through the same production resolver as the initialized cap. */
	public static int effectiveTermsPerLeg() {
		return FulltextTermExpansion.resolveTermsPerLeg(Integer.getInteger("evita.fulltext.termsPerLeg"));
	}

	/** Encodes an ordinal as a fixed-width alphabetic suffix that remains one token under real analyzers. */
	public static String alphabeticSuffix(int ordinal) {
		final char[] suffix = new char[4];
		for (int i = suffix.length - 1; i >= 0; i--) {
			suffix[i] = (char) ('a' + ordinal % 26);
			ordinal /= 26;
		}
		return new String(suffix);
	}

	/** Runs fresh expanders with and without evidence and checks full result parity. */
	@Nonnull
	static ExpansionResult expandWithParity(
		@Nonnull FulltextTypoParameters parameters, @Nonnull FulltextIndex index, @Nonnull int[] fields,
		@Nonnull float[] weights, @Nonnull String[] variants, @Nonnull String[] surfaces, @Nonnull String[] fragments,
		boolean unfinished
	) {
		final List<ExpandedTerm> plain = new FulltextTermExpansion(parameters)
			.expand(index, fields, weights, variants, surfaces, fragments, unfinished, null);
		final FulltextExpansionEvidence evidence = new FulltextExpansionEvidence();
		final List<ExpandedTerm> recorded = new FulltextTermExpansion(parameters)
			.expand(index, fields, weights, variants, surfaces, fragments, unfinished, evidence);
		assertViews(plain, recorded);
		return new ExpansionResult(plain, evidence);
	}

	/** Compares metadata, scoring places and borrowed content by result position. */
	static void assertViews(@Nonnull List<ExpandedTerm> expected, @Nonnull List<ExpandedTerm> actual) {
		assertEquals(expected.size(), actual.size(), "Expansion view count");
		for (int i = 0; i < expected.size(); i++) {
			final ExpandedTerm left = expected.get(i);
			final ExpandedTerm right = actual.get(i);
			assertEquals(left.term(), right.term(), "Stem order at view " + i);
			assertEquals(left.fieldId(), right.fieldId(), "Field order at view " + i);
			assertEquals(left.placeId(), right.placeId(), "Place at view " + i);
			assertEquals(left.distance(), right.distance(), "Distance at view " + i);
			assertEquals(left.exactness(), right.exactness(), "Exactness at view " + i);
			assertEquals(left.weight(), right.weight(), "Weight at view " + i);
			assertArrayEquals(left.postings().getArray(), right.postings().getArray(), "Postings at view " + i);
			assertArrayEquals(left.impacts().toArray(), right.impacts().toArray(), "Impacts at view " + i);
		}
	}

	/**
	 * Outputs from an expansion whose two modes had identical field views.
	 * @param terms result with no evidence supplied
	 * @param evidence results of the recorded path
	 */
	record ExpansionResult(@Nonnull List<ExpandedTerm> terms, @Nonnull FulltextExpansionEvidence evidence) { }
}
