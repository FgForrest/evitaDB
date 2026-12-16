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
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.ReferencePartitionSplit;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.test.identity.ClonePath;
import io.evitadb.test.identity.ConstructionMode;
import io.evitadb.test.identity.IdentityFixture;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;

import static io.evitadb.test.identity.CloneOutcome.REJECTED;

/** Verifies the instance-local identity of {@link ReferenceFulltextFormula}. */
public class ReferenceFulltextFormulaIdentityFixture implements IdentityFixture<ReferenceFulltextFormula> {
	@Nonnull
	@Override
	public Map<String, ConstructionMode<ReferenceFulltextFormula>> modes() {
		final FulltextIndex index = new FulltextIndex();
		final FulltextFormula union = new FulltextFormula(new ExpandedTerm[][]{{
			new ExpandedTerm(1, "term", new ArrayBitmap(2), ImpactView.of(new byte[]{1}),
				0, FulltextTermExactness.EXACT, 0, 1f)
		}}, null, new FulltextScoringPolicy(Map.of(), Map.of()), Map.of(), null);
		final Function<int[], ReferencePartitionSplit> partitions = targets -> {
			throw new AssertionError("Identity must not read partitions.");
		};
		final IntFunction<ReferencePartition> partitionAccessor = target -> {
			throw new AssertionError("Identity must not resolve a partition.");
		};
		return Map.of("preparation", new ConstructionMode<>(
			null, Map.of(),
			Map.of("preparation", () -> new ReferenceFulltextFormula(index, union, partitions, partitionAccessor)),
			Map.of(),
			Map.of("inner formulas", new ClonePath<>(ReferenceFulltextFormula::getCloneWithInnerFormulas, REJECTED)),
			Set.of(), Set.of(), Set.of()
		));
	}
}
