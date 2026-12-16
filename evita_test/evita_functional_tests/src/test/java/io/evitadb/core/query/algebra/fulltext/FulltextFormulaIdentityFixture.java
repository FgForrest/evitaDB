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
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.test.identity.ClonePath;
import io.evitadb.test.identity.ConstructionMode;
import io.evitadb.test.identity.IdentityFixture;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Set;

import static io.evitadb.test.identity.CloneOutcome.REJECTED;

/** Exercises the identity of {@link FulltextFormula}. */
public class FulltextFormulaIdentityFixture implements IdentityFixture<FulltextFormula> {
	@Override
	@Nonnull
	public Map<String, ConstructionMode<FulltextFormula>> modes() {
		return Map.of("expanded tokens", new ConstructionMode<>(null, Map.of(),
			Map.of("scoring inputs", () -> new FulltextFormula(new ExpandedTerm[][]{{
				new ExpandedTerm(1, "term", new ArrayBitmap(2), ImpactView.of(new byte[]{1}),
				0, FulltextTermExactness.EXACT, 0, 1f)
			}}, null, new FulltextScoringPolicy(Map.of(), Map.of()), Map.of(), null)), Map.of(),
			Map.of("inner formulas", new ClonePath<>(FulltextFormula::getCloneWithInnerFormulas, REJECTED)),
			Set.of(), Set.of(), Set.of()));
	}
}
