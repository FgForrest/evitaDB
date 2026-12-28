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

import io.evitadb.core.query.algebra.fulltext.ReferenceOwnerFulltextScoreAccessorTest.ScoringFormula;
import io.evitadb.core.query.algebra.identity.IdentityToken;
import io.evitadb.core.query.algebra.identity.TokenList;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.test.identity.ClonePath;
import io.evitadb.test.identity.ConstructionMode;
import io.evitadb.test.identity.IdentityFixture;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.evitadb.test.identity.CloneOutcome.REJECTED;

/** Verifies target membership, composite scores and score availability on the test formula. */
public class ReferenceOwnerFulltextScoreAccessorTestScoringFormulaIdentityFixture
	implements IdentityFixture<ScoringFormula> {
	@Nonnull
	@Override
	public Map<String, ConstructionMode<ScoringFormula>> modes() {
		final ArrayBitmap targets = new ArrayBitmap(1);
		final Map<Integer, Long> scores = Map.of(1, 7L);
		final ArrayBitmap largeTargets = new ArrayBitmap(
			IntStream.rangeClosed(0, IdentityToken.CONTENT_LIMIT).toArray()
		);
		final Map<Integer, Long> largeScores = IntStream.rangeClosed(0, TokenList.CAP).boxed()
			.collect(Collectors.toMap(key -> key, Integer::longValue));
		return Map.of("target scores", new ConstructionMode<>(
			() -> new ScoringFormula(targets, scores, true),
			Map.of(
				"targets", () -> new ScoringFormula(new ArrayBitmap(2), scores, true),
				"scores", () -> new ScoringFormula(targets, Map.of(1, 11L), true),
				"availability", () -> new ScoringFormula(targets, scores, false)
			),
			Map.of("large targets", () -> new ScoringFormula(largeTargets, scores, true)),
			Map.of("large scores", () -> new ScoringFormula(targets, largeScores, true)),
			Map.of("inner formulas", new ClonePath<>(ScoringFormula::getCloneWithInnerFormulas, REJECTED)),
			Set.of(), Set.of(), Set.of("suppliedIdentity")
		));
	}
}
