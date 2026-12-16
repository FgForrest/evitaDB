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

import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.test.identity.ClonePath;
import io.evitadb.test.identity.ConstructionMode;
import io.evitadb.test.identity.IdentityFixture;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Set;

import static io.evitadb.test.identity.CloneOutcome.UNEQUAL;

/** Verifies the instance-local identity of {@link ScoredFilterFormula}. */
public class ScoredFilterFormulaIdentityFixture implements IdentityFixture<ScoredFilterFormula> {
	@Nonnull
	@Override
	public Map<String, ConstructionMode<ScoredFilterFormula>> modes() {
		final ConstantFormula membership = new ConstantFormula(new ArrayBitmap(1));
		return Map.of("scoring", new ConstructionMode<>(
			null, Map.of(),
			Map.of("scoring", () -> new ScoredFilterFormula(membership, Map.of(), TextMatchesOccurrences.EMPTY)),
			Map.of(),
			Map.of("inner formulas", new ClonePath<>(value ->
				value.getCloneWithInnerFormulas(value.getInnerFormulas()), UNEQUAL)),
			Set.of(), Set.of(), Set.of()
		));
	}
}
