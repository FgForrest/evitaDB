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
import io.evitadb.spike.vector.EvitaGraphSearcher.NodeScorer;
import io.evitadb.spike.vector.JVectorFootprintScenarios.MappedRavv;
import io.github.jbellis.jvector.graph.ImmutableGraphIndex;
import io.github.jbellis.jvector.graph.similarity.ScoreFunction;
import org.apache.lucene.util.hnsw.RandomVectorScorer;
import org.apache.lucene.util.quantization.QuantizedByteVectorValues.ScalarEncoding;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import static io.evitadb.spike.vector.VectorMemoryProbe.line;
import static io.evitadb.spike.vector.VectorMemoryProbe.section;

/**
 * Scenario `query-profile`: which queries the default index loses recall on.
 *
 * It answers two questions the aggregate recall of the other scenarios cannot:
 *
 * - **Does a crowded neighbourhood cost recall?** For every query it takes the exact scores of its nearest 100
 *   vectors. The gap between the 10th and the 100th score says how sharply the ten wanted vectors stand out: a
 *   small gap means the walk and the code have to tell apart vectors that score almost the same.
 * - **Does a short text cost recall?** When the work directory holds the optional `query-lengths.txt` (the length
 *   of every query row, one integer per line) or `text-lengths.txt` (the length of every corpus vector's text), the
 *   queries are also grouped by the length of the query and by the length of the clicked record's text.
 *
 * The queries are split into four groups of the same size by each property, and every group prints the recall@10 of
 * the walk over the exact vectors and of the default index (jVector graph of the default `alpha`, Lucene's OSQ
 * 1-bit codes, our searcher, walk depth 100, rerank at 4×), and with clicks the hit@5 of the exact scan and of the
 * default index. It prints aggregates only: no query, text or per-query outcome leaves the process.
 *
 * @author Tomáš Pozler (pozler@fg.cz)
 */
public final class QueryProfileScenario {
	/** Optional file of the work directory: the length of every query row, one integer per line. */
	static final String QUERY_LENGTHS_FILE = "query-lengths.txt";
	/** Optional file of the work directory: the length of every corpus vector's text, one integer per line. */
	static final String TEXT_LENGTHS_FILE = "text-lengths.txt";
	/** How many nearest vectors of a query describe its neighbourhood. */
	private static final int NEIGHBOURHOOD = 100;
	/** The oversampling factor of the default index. */
	private static final int DEFAULT_FACTOR = 4;
	/** The number of groups the queries are split into by every property. */
	private static final int GROUPS = 4;

	private QueryProfileScenario() {
		throw new UnsupportedOperationException("Utility class, not to be instantiated.");
	}

	/**
	 * Profiles the query set of the dataset.
	 *
	 * @param base       mapped corpus vectors
	 * @param workDir    directory holding the corpus mapping, the queries, the code files and the optional lengths
	 * @param collection collection code of the filter, null for none; the walks run unfiltered either way
	 * @throws IOException when an input cannot be read
	 */
	public static void run(
		@Nonnull MappedVectors base,
		@Nonnull Path workDir,
		@Nullable String collection
	) throws IOException {
		section("Query profile: recall of the default index by neighbourhood and by text length");
		final Evaluator evaluator = ClickRecallScenario.evaluator(base, workDir, collection);
		final int queries = evaluator.queries().length;

		final MappedRavv ravv = new MappedRavv(base);
		final ImmutableGraphIndex graph = SpikeIndexes.jvectorGraph(ravv, SpikeIndexes.DEFAULT_ALPHA, true);
		final GraphView view = GraphView.ofJVector(graph, graph.getView());
		final EvitaGraphSearcher searcher = new EvitaGraphSearcher();
		final Function<float[], ScoreFunction> float32 = SpikeIndexes.jvectorFloat32(ravv);
		final IoFunction<float[], RandomVectorScorer> osq1 = SpikeIndexes.luceneOsq(
			SpikeIndexes.osqCodes(workDir, base, ScalarEncoding.SINGLE_BIT_QUERY_NIBBLE));

		final int[][] exact = evaluator.perQuery(null, 0);
		final int[][] graphOnly = evaluator.perQuery((q, stats) -> GraphSeamScenarios.ownWalk(
			searcher, view, NodeScorer.ofJVector(float32.apply(q)), null, false, Integer.MAX_VALUE,
			ClickRecallScenario.CANDIDATES, stats), DEFAULT_FACTOR);
		final int[][] defaultIndex = evaluator.perQuery((q, stats) -> GraphSeamScenarios.ownWalk(
			searcher, view, NodeScorer.ofLucene(GraphSeamScenarios.unchecked(osq1, q)), null, false,
			Integer.MAX_VALUE, ClickRecallScenario.CANDIDATES, stats), DEFAULT_FACTOR);
		final Outcomes outcomes = new Outcomes(graphOnly[0], defaultIndex[0], exact[1], defaultIndex[1]);

		final double[] first = new double[queries];
		final double[] tenth = new double[queries];
		final double[] gap = new double[queries];
		for (int q = 0; q < queries; q++) {
			final float[] scores = evaluator.nearestScores(q, NEIGHBOURHOOD);
			first[q] = scores[0];
			tenth[q] = scores[Math.min(ClickRecallScenario.TOP_K, scores.length) - 1];
			gap[q] = tenth[q] - scores[scores.length - 1];
		}
		line(String.format(
			"%d queries; exact score of the nearest vector: mean %.3f; of the 10th: mean %.3f; gap between the 10th "
				+ "and the %dth: mean %.4f, p10 %.4f, p50 %.4f, p90 %.4f",
			queries, mean(first), mean(tenth), NEIGHBOURHOOD, mean(gap), percentile(gap, 0.10),
			percentile(gap, 0.50), percentile(gap, 0.90)
		));

		groups("gap between the 10th and the " + NEIGHBOURHOOD + "th exact score", "%.4f", gap, null, outcomes);
		groups("exact score of the nearest vector", "%.3f", first, null, outcomes);
		final Path queryLengths = workDir.resolve(QUERY_LENGTHS_FILE);
		if (Files.exists(queryLengths)) {
			groups("length of the query", "%.0f", lengthsOfQueries(queryLengths, queries), null, outcomes);
		} else {
			line("no " + QUERY_LENGTHS_FILE + " in the work directory: the queries are not grouped by their length");
		}
		final Path textLengths = workDir.resolve(TEXT_LENGTHS_FILE);
		if (Files.exists(textLengths)) {
			final double[] ofVector = lengths(textLengths, base.count());
			final int[] clicked = evaluator.clickedOrdinals();
			final double[] ofClicked = new double[queries];
			final boolean[] known = new boolean[queries];
			for (int q = 0; q < queries; q++) {
				known[q] = clicked[q] >= 0;
				ofClicked[q] = known[q] ? ofVector[clicked[q]] : 0.0;
			}
			groups("length of the clicked record's text", "%.0f", ofClicked, known, outcomes);
		} else {
			line("no " + TEXT_LENGTHS_FILE + " in the work directory: the queries are not grouped by the length of "
				+ "the clicked text");
		}
	}

	/**
	 * Splits the queries into groups of the same size by one property and prints one line per group.
	 *
	 * @param property name of the property
	 * @param format   how one value of the property is printed
	 * @param values   the property of every query
	 * @param included which queries have the property, null when all do
	 * @param outcomes the outcome of every query
	 */
	private static void groups(
		@Nonnull String property,
		@Nonnull String format,
		@Nonnull double[] values,
		@Nullable boolean[] included,
		@Nonnull Outcomes outcomes
	) {
		final Integer[] order = new Integer[values.length];
		int count = 0;
		for (int q = 0; q < values.length; q++) {
			if (included == null || included[q]) {
				order[count++] = q;
			}
		}
		final Integer[] sorted = Arrays.copyOf(order, count);
		Arrays.sort(sorted, Comparator.comparingDouble(q -> values[q]));
		line("by " + property + ", " + GROUPS + " groups of the same size:");
		for (int group = 0; group < GROUPS && count > 0; group++) {
			final int from = (int) ((long) count * group / GROUPS);
			final int to = (int) ((long) count * (group + 1) / GROUPS);
			if (to == from) {
				continue;
			}
			long graphHits = 0;
			long defaultHits = 0;
			int clicked = 0;
			int exactHit5 = 0;
			int defaultHit5 = 0;
			for (int i = from; i < to; i++) {
				final int q = sorted[i];
				graphHits += outcomes.graphHits[q];
				defaultHits += outcomes.defaultHits[q];
				if (outcomes.exactRank[q] >= 0) {
					clicked++;
					exactHit5 += outcomes.exactRank[q] >= 1 && outcomes.exactRank[q] <= 5 ? 1 : 0;
					defaultHit5 += outcomes.defaultRank[q] >= 1 && outcomes.defaultRank[q] <= 5 ? 1 : 0;
				}
			}
			final double slots = (to - from) * (double) ClickRecallScenario.TOP_K;
			final String range = String.format(format + " .. " + format, values[sorted[from]], values[sorted[to - 1]]);
			final String hits = clicked == 0 ? "" : String.format(
				" | hit@5 exact %.3f default index %.3f", exactHit5 / (double) clicked, defaultHit5 / (double) clicked
			);
			line(String.format(
				"  %-22s %6d queries | recall@10 float32 walk %.3f default index %.3f%s",
				range, to - from, graphHits / slots, defaultHits / slots, hits
			));
		}
	}

	/**
	 * @param file  a file of one integer per line
	 * @param count the number of rows in use; the file may hold more, when the query set is capped
	 * @return the first `count` values
	 * @throws IOException           when the file cannot be read
	 * @throws IllegalStateException when the file holds fewer rows
	 */
	@Nonnull
	private static double[] lengths(@Nonnull Path file, int count) throws IOException {
		final List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
		if (lines.size() < count) {
			throw new IllegalStateException(
				file.getFileName() + " has " + lines.size() + " lines, fewer than the " + count + " rows it describes."
			);
		}
		final double[] values = new double[count];
		for (int i = 0; i < count; i++) {
			values[i] = Integer.parseInt(lines.get(i).trim());
		}
		return values;
	}

	/**
	 * Reads the length of every query in use; the file describes the whole query set, of which
	 * {@link ClickRecallScenario#QUERY_LIMIT_PROPERTY} may keep a part.
	 *
	 * @param file    a file of one integer per row of the query set
	 * @param queries the number of queries in use
	 * @return the length of each query in use
	 * @throws IOException when the file cannot be read
	 */
	@Nonnull
	private static double[] lengthsOfQueries(@Nonnull Path file, int queries) throws IOException {
		final List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
		final int[] rows = ClickRecallScenario.sampledRows(lines.size());
		if (rows.length != queries) {
			throw new IllegalStateException(
				file.getFileName() + " has " + lines.size() + " lines, which gives " + rows.length
					+ " rows in use, not the " + queries + " queries of the set."
			);
		}
		final double[] values = new double[queries];
		for (int i = 0; i < queries; i++) {
			values[i] = Integer.parseInt(lines.get(rows[i]).trim());
		}
		return values;
	}

	/**
	 * @param values the values
	 * @return their mean
	 */
	private static double mean(@Nonnull double[] values) {
		double sum = 0;
		for (final double value : values) {
			sum += value;
		}
		return sum / values.length;
	}

	/**
	 * @param values   the values, in any order
	 * @param fraction the percentile as a fraction
	 * @return the value at the percentile
	 */
	private static double percentile(@Nonnull double[] values, double fraction) {
		final double[] sorted = values.clone();
		Arrays.sort(sorted);
		return sorted[(int) Math.min(sorted.length - 1L, Math.round(fraction * (sorted.length - 1)))];
	}

	/**
	 * The outcome of every query.
	 *
	 * @param graphHits   results of the walk over the exact vectors that reach the tenth exact score
	 * @param defaultHits the same of the default index
	 * @param exactRank   position of the clicked record in the exact scan, 0 when absent, -1 without a click
	 * @param defaultRank the same of the default index
	 */
	private record Outcomes(
		@Nonnull int[] graphHits,
		@Nonnull int[] defaultHits,
		@Nonnull int[] exactRank,
		@Nonnull int[] defaultRank
	) {
	}
}
