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

package io.evitadb.performance.emptyquery;

import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.performance.emptyquery.state.EmptyQueryPlanningState;
import io.evitadb.performance.setup.BenchmarkForkArgs;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Warmup;

import javax.annotation.Nonnull;
import java.util.concurrent.TimeUnit;

/**
 * Measures the average time to plan and execute one embedded query over a synthetic catalog of facet groups, facets,
 * facet values, and items. The query filters groups through three levels of references, including the bidirectional
 * facet-to-value reference, and orders the groups by an attribute.
 *
 * Each cell chooses an empty owner collection (`EMPTY_COLLECTION`), a populated collection whose owners reference
 * none of the matching facets (`EMPTY_RESULT`), or a populated collection with matching owners (`MATCHING`).
 * The cell varies the facet count (`referencedSize`) and whether the query fetches filtered facet content (`fetch`).
 * {@link EmptyQueryPlanningState} checks the result and query telemetry during trial setup.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Fork(
	value = 2,
	jvmArgsAppend = {
		BenchmarkForkArgs.ADD_OPENS, BenchmarkForkArgs.OPEN_LANG,
		BenchmarkForkArgs.ADD_OPENS, BenchmarkForkArgs.OPEN_LANG_INVOKE,
		BenchmarkForkArgs.ADD_OPENS, BenchmarkForkArgs.OPEN_MATH,
		BenchmarkForkArgs.ADD_OPENS, BenchmarkForkArgs.OPEN_UTIL
	}
)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
public class EmptyQueryPlanningBenchmark {

	/**
	 * One query per invocation.
	 *
	 * @param state the seeded catalog and the cell's query
	 * @return the response, so the call cannot be eliminated
	 */
	@Benchmark
	@Nonnull
	public EvitaResponse<EntityClassifier> query(@Nonnull EmptyQueryPlanningState state) {
		return state.getSession().query(state.getQuery(), EntityClassifier.class);
	}
}
