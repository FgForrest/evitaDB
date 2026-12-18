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

import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.FormulaScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.MaskedReferenceScores;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies how a direct reference text place explains its union scores and the owners its matching rows reject. */
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Fulltext scores of a direct reference place")
class ReferenceFulltextScoreAccessorTest {

	/**
	 * Owner 1 is scored by the union without a matching row, owner 2 is scored and matched, owner 4 matches nothing
	 * and owner 5 has a matching row but no scored text.
	 */
	@Test
	@DisplayName("Masks only owners the union scores outside the matching rows and keeps the union evidence intact")
	void shouldMarkOnlyScoredOwnersWhenNoMatchingRowAdmitsThem() {
		final Place place = new Place(null, FulltextFieldKey.referenceAttribute("r", "text"));
		final FulltextFormula union = new FulltextFormula(new ExpandedTerm[][]{{
			new ExpandedTerm(0, "quartz", new BaseBitmap(1, 2, 3), ImpactView.of(new byte[]{10, 20, 30}), 0,
				FulltextTermExactness.EXACT, 0, 1f)
		}}, null, new FulltextScoringPolicy(Map.of(), Map.of()), Map.of(0, place), null);
		final ReferenceFulltextScoreAccessor accessor = new ReferenceFulltextScoreAccessor(new ReferenceFulltextFormula(
			new FulltextIndex(), union,
			targets -> { throw new AssertionError("Explaining scores must not discover partitions"); },
			pk -> { throw new AssertionError("Explaining scores must not resolve partitions"); }
		));
		accessor.include(new BaseBitmap(2, 5));
		final int[] keys = {1, 2, 4, 5};
		final Map<Place, Float> weights = Map.of(place, 2f);

		final MaskedReferenceScores explanation = accessor.explainFulltextScores(keys, weights);

		assertSame(accessor, explanation.source());
		assertSame(keys, explanation.keys());
		final FormulaScores unmasked = assertInstanceOf(FormulaScores.class, explanation.union());
		assertSame(union, unmasked.source());
		assertSame(keys, unmasked.keys());
		final long[] unionScores = union.getFulltextScores(keys, weights).composites();
		assertNotEquals(0, unionScores[0]);
		assertNotEquals(0, unionScores[1]);
		assertEquals(0, unionScores[2]);
		assertEquals(0, unionScores[3]);
		assertArrayEquals(unionScores, unmasked.composites());
		assertArrayEquals(new boolean[]{true, false, false, false}, explanation.maskedOut());
		assertArrayEquals(new long[]{0, unionScores[1], 0, 0}, explanation.composites());
		final long[] larger = accessor.getFulltextScores(new int[]{1, 2, 3, 4, 5}, weights).composites();
		assertArrayEquals(new long[]{larger[0], larger[1], larger[3], larger[4]}, explanation.composites());
	}

}
