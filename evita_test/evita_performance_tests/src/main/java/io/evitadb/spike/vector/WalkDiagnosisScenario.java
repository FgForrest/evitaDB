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

package io.evitadb.spike.vector;

import io.evitadb.spike.vector.ClickRecallScenario.Evaluator;
import io.evitadb.spike.vector.ClickRecallScenario.IoFunction;
import io.evitadb.spike.vector.ClickRecallScenario.Walk;
import io.evitadb.spike.vector.ClickRecallScenario.WalkStats;
import io.evitadb.spike.vector.EvitaGraphSearcher.NodeScorer;
import io.evitadb.spike.vector.JVectorFootprintScenarios.MappedRavv;
import io.github.jbellis.jvector.graph.GraphSearcher;
import io.github.jbellis.jvector.graph.ImmutableGraphIndex;
import io.github.jbellis.jvector.graph.SearchResult;
import io.github.jbellis.jvector.graph.similarity.DefaultSearchScoreProvider;
import io.github.jbellis.jvector.graph.similarity.ScoreFunction;
import io.github.jbellis.jvector.util.Bits;
import org.apache.lucene.util.hnsw.OnHeapHnswGraph;
import org.apache.lucene.util.hnsw.RandomVectorScorer;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.Function;

import static io.evitadb.spike.vector.VectorMemoryProbe.line;
import static io.evitadb.spike.vector.VectorMemoryProbe.section;

/**
 * Looks for the cause of two observations of the walk-depth runs, over the exact vectors so that no code takes part:
 *
 * - **Lucene returns the clicked record more often than our searcher over a jVector graph at the same recall@10.**
 *   The two graphs are each walked by their library's searcher and by ours, which tells the graph from the searcher.
 *   Every row prints which of the ten exact neighbours it finds (the nearest, the second, ... the tenth), how the
 *   queries spread by the number of neighbours found, and hit@5 counted strictly and tolerant to identical
 *   vectors, which tells a different order among identical vectors from a record that was not reached.
 * - **A jVector graph of `alpha` 1.2 stops short of full recall however deep the walk.** Every graph prints the
 *   nodes its level 0 cannot reach from the entry node and the nodes no edge points at, the share of the queries'
 *   exact neighbours among them, and the recall of a walk as deep as the corpus over a part of the queries. The
 *   `alpha` 1.2 graph is built three times, because its build runs on all cores and is not deterministic.
 *
 * Only aggregates are printed.
 *
 * @author Tomáš Pozler
 */
final class WalkDiagnosisScenario {
	/** The walk depths of the searcher comparison. */
	private static final int[] DEPTHS = {100, 400};
	/** The oversampling factor of the rerank; the exact vectors make it a truncation of the candidates. */
	private static final int FACTOR = 4;
	/** How many builds of the `alpha` 1.2 graph are examined. */
	private static final int BUILDS = 3;
	/** The walk as deep as the corpus runs over every that many-th query. */
	private static final int FULL_WALK_STRIDE = 20;

	private WalkDiagnosisScenario() {
		throw new UnsupportedOperationException("Utility class, not to be instantiated.");
	}

	/**
	 * Runs the diagnosis over the query set of the dataset.
	 *
	 * @param base       mapped corpus vectors
	 * @param workDir    directory holding the corpus mapping and the queries
	 * @param collection collection code of the filter, null for none; the walks run unfiltered either way
	 * @throws IOException when an input cannot be read
	 */
	public static void run(
		@Nonnull MappedVectors base,
		@Nonnull Path workDir,
		@Nullable String collection
	) throws IOException {
		section("Walk diagnosis: graph against searcher, and what a graph cannot reach");
		final Evaluator evaluator = ClickRecallScenario.evaluator(base, workDir, collection);
		final float[][] queries = evaluator.queries();
		final int[][] exact = new int[queries.length][];
		for (int q = 0; q < queries.length; q++) {
			exact[q] = evaluator.exactScan(queries[q], null, ClickRecallScenario.TOP_K);
		}
		outcome(evaluator, exact, "exact scan", q -> evaluator.exactScan(q, null, ClickRecallScenario.EXACT_DEPTH));

		final MappedRavv ravv = new MappedRavv(base);
		final Function<float[], ScoreFunction> jvFloat32 = SpikeIndexes.jvectorFloat32(ravv);
		final IoFunction<float[], RandomVectorScorer> luFloat32 = SpikeIndexes.luceneFloat32(base);
		final EvitaGraphSearcher searcher = new EvitaGraphSearcher();
		final WalkStats stats = new WalkStats();

		for (int build = 1; build <= BUILDS; build++) {
			final ImmutableGraphIndex graph = SpikeIndexes.jvectorGraph(ravv, SpikeIndexes.DEFAULT_ALPHA, true);
			final GraphView view = GraphView.ofJVector(graph, graph.getView());
			final String label = "jvector alpha 1.2 (build " + build + ")";
			reach(evaluator, base, exact, label, view,
				(q, depth) -> GraphSeamScenarios.ownWalk(searcher, view, NodeScorer.ofJVector(jvFloat32.apply(q)),
					null, false, Integer.MAX_VALUE, depth, stats));
			if (build == 1) {
				for (final int depth : DEPTHS) {
					outcome(evaluator, exact, label + ", our searcher, depth " + depth,
						q -> GraphSeamScenarios.ownWalk(searcher, view, NodeScorer.ofJVector(jvFloat32.apply(q)),
							null, false, Integer.MAX_VALUE, depth, stats));
					outcome(evaluator, exact, label + ", jVector's searcher, depth " + depth,
						q -> libraryWalk(graph, jvFloat32.apply(q), depth));
				}
			}
		}
		final ImmutableGraphIndex sparse = SpikeIndexes.jvectorGraph(ravv, 1.0f, true);
		final GraphView sparseView = GraphView.ofJVector(sparse, sparse.getView());
		reach(evaluator, base, exact, "jvector alpha 1.0", sparseView,
			(q, depth) -> GraphSeamScenarios.ownWalk(searcher, sparseView, NodeScorer.ofJVector(jvFloat32.apply(q)),
				null, false, Integer.MAX_VALUE, depth, stats));
		for (final int depth : DEPTHS) {
			outcome(evaluator, exact, "jvector alpha 1.0, our searcher, depth " + depth,
				q -> GraphSeamScenarios.ownWalk(searcher, sparseView, NodeScorer.ofJVector(jvFloat32.apply(q)),
					null, false, Integer.MAX_VALUE, depth, stats));
		}

		for (final int m : new int[]{SpikeIndexes.LUCENE_M, 2 * SpikeIndexes.LUCENE_M}) {
			final OnHeapHnswGraph graph = SpikeIndexes.luceneGraph(base, m);
			final GraphView view = GraphView.ofLucene(graph);
			final String label = "lucene M " + m;
			reach(evaluator, base, exact, label, view,
				(q, depth) -> GraphSeamScenarios.ownWalk(searcher, view, NodeScorer.ofLucene(luFloat32.apply(q)),
					null, false, Integer.MAX_VALUE, depth, stats));
			for (final int depth : DEPTHS) {
				outcome(evaluator, exact, label + ", Lucene's searcher, depth " + depth,
					q -> walked(ClickRecallScenario.luceneWalk(
						luFloat32.apply(q), graph, null, 0, Integer.MAX_VALUE, 0, depth, stats)));
				outcome(evaluator, exact, label + ", our searcher, depth " + depth,
					q -> GraphSeamScenarios.ownWalk(searcher, view, NodeScorer.ofLucene(luFloat32.apply(q)),
						null, false, Integer.MAX_VALUE, depth, stats));
			}
		}
	}

	/**
	 * Prints what one configuration finds: recall@10, the share of queries per exact neighbour found, the spread of
	 * the queries by the number of neighbours found, and hit@5 strict and tolerant to identical vectors.
	 *
	 * @param evaluator the evaluator
	 * @param exact     per query, its ten exact neighbours, best first
	 * @param label     configuration name
	 * @param search    for a query, the candidates of the configuration, best first
	 * @throws IOException when a scorer fails
	 */
	private static void outcome(
		@Nonnull Evaluator evaluator,
		@Nonnull int[][] exact,
		@Nonnull String label,
		@Nonnull IoFunction<float[], int[]> search
	) throws IOException {
		final float[][] queries = evaluator.queries();
		final int k = ClickRecallScenario.TOP_K;
		final int[][] ranked = new int[queries.length][];
		final long[] byPosition = new long[k];
		final long[] byFound = new long[k + 1];
		long hits = 0;
		for (int q = 0; q < queries.length; q++) {
			ranked[q] = evaluator.rerank(queries[q], search.apply(queries[q]), FACTOR * k);
			int found = 0;
			for (int i = 0; i < k; i++) {
				// tie-robust: the i-th exact neighbour is found when the i-th returned score reaches its score
				final float wanted = evaluator.score(queries[q], exact[q][i]);
				if (i < ranked[q].length && evaluator.score(queries[q], ranked[q][i]) >= wanted - 1e-5f) {
					byPosition[i]++;
				}
				final float tenth = evaluator.score(queries[q], exact[q][k - 1]);
				if (i < ranked[q].length && evaluator.score(queries[q], ranked[q][i]) >= tenth - 1e-5f) {
					found++;
				}
			}
			hits += found;
			byFound[found]++;
		}
		final int[][] clicks = evaluator.clickRanks(ranked);
		int clicked = 0;
		int strict5 = 0;
		int tolerant5 = 0;
		int strict1 = 0;
		int tolerant1 = 0;
		for (int q = 0; q < queries.length; q++) {
			if (clicks[0][q] >= 0) {
				clicked++;
				strict1 += clicks[0][q] == 1 ? 1 : 0;
				tolerant1 += clicks[1][q] == 1 ? 1 : 0;
				strict5 += clicks[0][q] > 0 && clicks[0][q] <= 5 ? 1 : 0;
				tolerant5 += clicks[1][q] > 0 && clicks[1][q] <= 5 ? 1 : 0;
			}
		}
		final double n = queries.length;
		line(String.format(
			"%-52s | recall@10 %.3f | hit@1 %.3f tolerant %.3f | hit@5 %.3f tolerant %.3f",
			label, hits / (n * k), strict1 / (double) Math.max(1, clicked), tolerant1 / (double) Math.max(1, clicked),
			strict5 / (double) Math.max(1, clicked), tolerant5 / (double) Math.max(1, clicked)
		));
		final StringBuilder positions = new StringBuilder(96);
		for (int i = 0; i < k; i++) {
			positions.append(String.format(" %.3f", byPosition[i] / n));
		}
		line("    found per exact neighbour, the nearest first:" + positions);
		final StringBuilder spread = new StringBuilder(96);
		for (int i = 0; i <= k; i++) {
			spread.append(String.format(" %.3f", byFound[i] / n));
		}
		line("    share of queries by neighbours found, 0 to 10: " + spread);
	}

	/**
	 * Prints what a graph cannot reach on level 0 and what a walk as deep as the corpus finds.
	 *
	 * @param evaluator the evaluator
	 * @param base      the corpus vectors
	 * @param exact     per query, its ten exact neighbours, best first
	 * @param label     graph name
	 * @param view      the graph
	 * @param walk      for a query and a depth, the candidates of our searcher over the graph
	 * @throws IOException when a scorer fails
	 */
	private static void reach(
		@Nonnull Evaluator evaluator,
		@Nonnull MappedVectors base,
		@Nonnull int[][] exact,
		@Nonnull String label,
		@Nonnull GraphView view,
		@Nonnull DeepWalk walk
	) throws IOException {
		final int[] nodes = view.nodesOnLevel(0);
		final int bound = view.idUpperBound();
		final int[] inDegree = new int[bound];
		final boolean[] reached = new boolean[bound];
		final int[] neighbours = new int[view.maxDegree() + 1];
		long edges = 0;
		for (final int node : nodes) {
			final int count = view.neighbors(0, node, neighbours);
			edges += count;
			for (int i = 0; i < count; i++) {
				inDegree[neighbours[i]]++;
			}
		}
		final int[] queue = new int[nodes.length];
		int head = 0;
		int tail = 0;
		queue[tail++] = view.entryNode();
		reached[view.entryNode()] = true;
		while (head < tail) {
			final int count = view.neighbors(0, queue[head++], neighbours);
			for (int i = 0; i < count; i++) {
				if (!reached[neighbours[i]]) {
					reached[neighbours[i]] = true;
					queue[tail++] = neighbours[i];
				}
			}
		}
		int orphans = 0;
		int weak = 0;
		final int[] degrees = new int[nodes.length];
		for (int i = 0; i < nodes.length; i++) {
			degrees[i] = inDegree[nodes[i]];
			orphans += degrees[i] == 0 ? 1 : 0;
			weak += degrees[i] <= 2 ? 1 : 0;
		}
		Arrays.sort(degrees);
		long wanted = 0;
		long wantedUnreached = 0;
		long wantedWeak = 0;
		for (final int[] neighboursOfQuery : exact) {
			for (final int ordinal : neighboursOfQuery) {
				wanted++;
				wantedUnreached += reached[ordinal] ? 0 : 1;
				wantedWeak += inDegree[ordinal] <= 2 ? 1 : 0;
			}
		}
		line(String.format(
			"%-28s level 0: %d nodes, mean out-degree %.1f; not reachable from the entry node %d (%.2f %%); "
				+ "no incoming edge %d (%.2f %%), at most two %d (%.2f %%); in-degree p1 %d p10 %d p50 %d p99 %d",
			label, nodes.length, edges / (double) nodes.length, nodes.length - tail,
			100.0 * (nodes.length - tail) / nodes.length, orphans, 100.0 * orphans / nodes.length,
			weak, 100.0 * weak / nodes.length, degrees[nodes.length / 100], degrees[nodes.length / 10],
			degrees[nodes.length / 2], degrees[nodes.length - 1 - nodes.length / 100]
		));
		line(String.format(
			"    of the queries' exact neighbours: not reachable %.2f %%, with at most two incoming edges %.2f %%",
			100.0 * wantedUnreached / wanted, 100.0 * wantedWeak / wanted
		));
		// an unreachable node whose vector another node repeats costs no recall, yet its record is never returned
		int repeated = 0;
		for (final int node : nodes) {
			if (!reached[node]) {
				final float[] vector = base.copy(node);
				final int[] nearest = evaluator.exactScan(vector, null, 2);
				final int other = nearest[0] == node ? nearest[1] : nearest[0];
				repeated += evaluator.score(vector, other) >= evaluator.score(vector, node) - 1e-5f ? 1 : 0;
			}
		}
		line(String.format(
			"    of the %d nodes not reachable, %d have a vector another node repeats", nodes.length - tail, repeated
		));
		// the records the queries ask for, against the whole level
		long clickedDegree = 0;
		int clickedCount = 0;
		int clickedUnreached = 0;
		for (final int ordinal : evaluator.clickedOrdinals()) {
			if (ordinal >= 0) {
				clickedCount++;
				clickedDegree += inDegree[ordinal];
				clickedUnreached += reached[ordinal] ? 0 : 1;
			}
		}
		if (clickedCount > 0) {
			long allDegree = 0;
			for (final int node : nodes) {
				allDegree += inDegree[node];
			}
			line(String.format(
				"    mean in-degree of the clicked records %.1f against %.1f of every node; clicked records not "
					+ "reachable %.2f %%",
				clickedDegree / (double) clickedCount, allDegree / (double) nodes.length,
				100.0 * clickedUnreached / clickedCount
			));
		}
		final float[][] queries = evaluator.queries();
		final int k = ClickRecallScenario.TOP_K;
		for (final int depth : new int[]{800, nodes.length}) {
			long hits = 0;
			int walked = 0;
			for (int q = 0; q < queries.length; q += FULL_WALK_STRIDE) {
				final int[] ranked = evaluator.rerank(queries[q], walk.search(queries[q], depth), depth);
				final float tenth = evaluator.score(queries[q], exact[q][k - 1]);
				for (int i = 0; i < Math.min(k, ranked.length); i++) {
					hits += evaluator.score(queries[q], ranked[i]) >= tenth - 1e-5f ? 1 : 0;
				}
				walked++;
			}
			line(String.format(
				"    our searcher at depth %d with every candidate reranked, %d queries: recall@10 %.4f",
				depth, walked, hits / (double) (walked * k)
			));
		}
	}

	/**
	 * One walk of jVector's own searcher over the exact vectors.
	 *
	 * @param graph  the jVector graph
	 * @param scores the query's score function
	 * @param depth  the beam of the walk and the number of candidates it returns
	 * @return candidate ordinals, best first
	 * @throws IOException when the searcher cannot be closed
	 */
	@Nonnull
	private static int[] libraryWalk(
		@Nonnull ImmutableGraphIndex graph,
		@Nonnull ScoreFunction scores,
		int depth
	) throws IOException {
		try (final GraphSearcher searcher = new GraphSearcher(graph)) {
			final SearchResult result = searcher.search(
				new DefaultSearchScoreProvider(scores), depth, depth, 0.0f, 0.0f, Bits.ALL
			);
			final SearchResult.NodeScore[] nodes = result.getNodes();
			final int[] ordinals = new int[nodes.length];
			for (int i = 0; i < nodes.length; i++) {
				ordinals[i] = nodes[i].node;
			}
			return ordinals;
		}
	}

	/**
	 * @param candidates the candidates of an unlimited walk
	 * @return the same candidates
	 */
	@Nonnull
	private static int[] walked(@Nullable int[] candidates) {
		if (candidates == null) {
			throw new IllegalStateException("A walk without a budget cannot exceed it.");
		}
		return candidates;
	}

	/**
	 * A walk of a chosen depth.
	 */
	@FunctionalInterface
	private interface DeepWalk {
		/**
		 * @param query the query vector
		 * @param depth the beam of the walk and the number of candidates it returns
		 * @return candidate ordinals, best first
		 * @throws IOException when a scorer fails
		 */
		@Nonnull
		int[] search(@Nonnull float[] query, int depth) throws IOException;
	}
}
