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

package io.evitadb.core.query;

import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.core.cache.CacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.query.sort.NestedContextSorter;
import io.evitadb.core.query.sort.random.sorter.RandomSorter;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.utils.RandomUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * Verifies the executions that plan verification derives for captured nested orderings.
 *
 * Verification compares the responses of alternative plans by value, and extra results such as the facet summary or
 * the hierarchy statistics compare their nested order by position. A nested execution that draws on another random
 * source than the verification run that invoked it therefore reports plans as inconsistent although they agree.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Query execution derived during plan verification")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(ORDER)
class QueryExecutionContextVerificationTest {
	/**
	 * Enough records that two independent shuffles coincide with a negligible probability (1 in 20!).
	 */
	private static final int[] RECORD_IDS = {
		1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20
	};

	/**
	 * Sorts one captured random order from two verification runs sharing one frozen random source, the way the main
	 * plan and an alternative plan do, and expects the same permutation from both.
	 */
	@Test
	@DisplayName("a nested random order repeats in every verification dry run")
	void shouldRepeatNestedRandomOrderWhenPlansAreVerified() {
		final QueryPlanningContext planning = planningContext();
		final byte[] frozenRandom = RandomUtils.getFrozenRandom();
		try (
			final QueryExecutionContext captured = planning.createExecutionContext();
			final QueryExecutionContext mainPlan = planning.createExecutionContext(false, frozenRandom);
			final QueryExecutionContext alternativePlan = planning.createExecutionContext(false, frozenRandom)
		) {
			final NestedContextSorter sorter = new NestedContextSorter(
				captured, () -> "nested random order", List.of(RandomSorter.INSTANCE)
			);

			final int[] mainOrder = sorter.sortAndSlice(new BaseBitmap(RECORD_IDS), mainPlan);
			final int[] alternativeOrder = sorter.sortAndSlice(new BaseBitmap(RECORD_IDS), alternativePlan);

			assertArrayEquals(
				mainOrder, alternativeOrder,
				"Both verification runs must shuffle with the frozen random source they were given!"
			);
		}
	}

	/**
	 * Builds a planning context of a query that did not ask for telemetry. Everything beyond the context itself is
	 * mocked or empty, because the derived executions read nothing from the catalog, the session or the indexes.
	 *
	 * @return the planning context
	 */
	@Nonnull
	private static QueryPlanningContext planningContext() {
		final Map<EntityIndexKey, EntityIndex> noIndexes = Map.of();
		return new QueryPlanningContext(
			null,
			Mockito.mock(Catalog.class),
			null,
			Mockito.mock(EvitaSession.class),
			Mockito.mock(EvitaRequest.class),
			null,
			noIndexes,
			Map.of(),
			Mockito.mock(CacheSupervisor.class)
		);
	}
}
