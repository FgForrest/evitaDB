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

import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanationTest.FixedScores;
import io.evitadb.core.query.algebra.identity.TokenList;
import io.evitadb.test.identity.ConstructionMode;
import io.evitadb.test.identity.IdentityFixture;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Verifies the detached key and composite pairs of the test score source. */
public class FulltextScoreExplanationTestFixedScoresIdentityFixture implements IdentityFixture<FixedScores> {
	@Nonnull
	@Override
	public Map<String, ConstructionMode<FixedScores>> modes() {
		return Map.of("scores", new ConstructionMode<>(
			() -> new FixedScores(Map.of(1, 7L)),
			Map.of(
				"candidate", () -> new FixedScores(Map.of(2, 7L)),
				"composite", () -> new FixedScores(Map.of(1, 11L))
			),
			Map.of(),
			Map.of("scores", () -> new FixedScores(IntStream.rangeClosed(0, TokenList.CAP).boxed()
				.collect(Collectors.toMap(key -> key, Integer::longValue)))),
			Map.of(), Set.of(), Set.of(), Set.of()
		));
	}
}
