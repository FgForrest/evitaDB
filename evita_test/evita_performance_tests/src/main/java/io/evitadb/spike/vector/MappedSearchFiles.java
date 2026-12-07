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

import io.evitadb.spike.vector.ClickRecallScenario.ExactScorer;
import io.evitadb.spike.vector.ClickRecallScenario.IoFunction;
import io.evitadb.spike.vector.JVectorFootprintScenarios.MappedRavv;
import io.evitadb.spike.vector.OsqCodeFile.MappedOsqCodes;
import io.github.jbellis.jvector.graph.ImmutableGraphIndex;
import org.apache.lucene.util.hnsw.RandomVectorScorer;
import org.apache.lucene.util.quantization.QuantizedByteVectorValues.ScalarEncoding;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static io.evitadb.spike.vector.VectorMemoryProbe.line;
import static io.evitadb.spike.vector.VectorMemoryProbe.mb;
import static io.evitadb.spike.vector.VectorMemoryProbe.section;

/**
 * The files a search runs over when nothing of the index is on the heap, and the scenarios around them: the
 * measurement of a memory-limited container (issue #2009), where the graph, the codes and the raw vectors are all
 * mapped and their pages compete for the container's limit.
 *
 * - `mapped-files` ({@link #prepare}) writes them once, outside the measured runs: the jVector graph in our graph
 *   file, the OSQ 1-bit code file, and the exact tenth score of the first queries as the recall reference. A file
 *   that is current is kept, so every measured run walks the same graph; jVector builds on all cores and two builds
 *   differ.
 * - {@link #openGraph} and {@link #openCodes} open them for a measured run and refuse a missing or outdated file
 *   instead of writing it: writing reads every vector, which warms the page cache before the first query.
 * - `mapped-recall` ({@link #recall}) checks recall@10 against the stored reference without an exact scan.
 * - `mapped-sparse` ({@link #sparse}) searches at a low rate and prints every query's latency and page faults.
 *
 * @author Tomáš Pozler, FG Forrest a.s. (c) 2026
 */
public final class MappedSearchFiles {
	/** File name of the jVector graph in our graph file; the `graph-file` scenario writes the same file. */
	public static final String GRAPH_FILE = "graph-jvector.graph";
	/** File name of the recall reference: the exact tenth score of the first queries, float32 little-endian. */
	public static final String EXACT_SCORES_FILE = "exact-tenth-scores.f32";
	/** The code the mapped search walks by. */
	public static final ScalarEncoding ENCODING = ScalarEncoding.SINGLE_BIT_QUERY_NIBBLE;
	/** Oversampling factor the walk's candidates are reranked at. */
	static final int FACTOR = 4;
	/** The most queries the recall reference covers; an exact scan per query is what it costs. */
	private static final int REFERENCE_QUERIES = 1000;

	private MappedSearchFiles() {
		throw new UnsupportedOperationException("Static helpers, not to be instantiated.");
	}

	/**
	 * Writes the graph file, the code file and the recall reference of a dataset, each only when it is missing or
	 * older than the corpus.
	 *
	 * @param dataset the dataset
	 * @throws IOException when a file cannot be read or written
	 */
	static void prepare(@Nonnull SpikeDataset dataset) throws IOException {
		section("The mapped files of a search with nothing on the heap");
		final Path dir = dataset.workDir();
		final MappedVectors base = dataset.base();
		final Path corpus = dir.resolve(VectorExportExtractor.TEXT_FILE);

		final Path codeFile = SpikeIndexes.osqCodeFile(dir, ENCODING);
		final boolean codesKept = isCurrent(codeFile, corpus);
		SpikeIndexes.osqCodes(dir, base, ENCODING);
		line("codes " + codeFile.getFileName() + ": " + mb(Files.size(codeFile))
			+ (codesKept ? ", kept" : ", written"));

		final Path graphFile = dir.resolve(GRAPH_FILE);
		if (isCurrent(graphFile, corpus)) {
			line("graph " + GRAPH_FILE + ": " + mb(Files.size(graphFile)) + ", kept");
		} else {
			final ImmutableGraphIndex graph = SpikeIndexes.jvectorGraph(
				new MappedRavv(base), SpikeIndexes.DEFAULT_ALPHA, true
			);
			final long bytes = MappedGraphFile.write(GraphView.ofJVector(graph, graph.getView()), graphFile);
			line("graph " + GRAPH_FILE + ": " + mb(bytes) + ", written");
		}

		final Path scoresFile = dir.resolve(EXACT_SCORES_FILE);
		if (isCurrent(scoresFile, corpus)) {
			line("reference " + EXACT_SCORES_FILE + ": " + Files.size(scoresFile) / Float.BYTES + " queries, kept");
		} else {
			final float[][] queries = ClickRecallScenario.loadQueries(dir, dataset.dimension());
			final ExactScorer exact = new ExactScorer(base);
			final int count = Math.min(REFERENCE_QUERIES, queries.length);
			final ByteBuffer scores = ByteBuffer.allocate(count * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
			for (int q = 0; q < count; q++) {
				final int[] top = exact.exactScan(queries[q], null, ClickRecallScenario.TOP_K);
				scores.putFloat(exact.score(queries[q], top[top.length - 1]));
			}
			Files.write(scoresFile, scores.array());
			line("reference " + EXACT_SCORES_FILE + ": " + count + " queries, written");
		}
		line("raw vectors " + VectorExportExtractor.TEXT_FILE + ": " + mb(Files.size(corpus)));
		line("all three mapped files: " + mb(Files.size(corpus) + Files.size(codeFile) + Files.size(graphFile)));
	}

	/**
	 * Maps the graph file of a measured run.
	 *
	 * @param workDir the work directory
	 * @return the mapped graph
	 * @throws IOException           when the file cannot be mapped
	 * @throws IllegalStateException when the file is missing or older than the corpus
	 */
	@Nonnull
	static MappedGraphFile openGraph(@Nonnull Path workDir) throws IOException {
		return MappedGraphFile.open(requireCurrent(workDir, workDir.resolve(GRAPH_FILE)));
	}

	/**
	 * Maps the code file of a measured run.
	 *
	 * @param workDir the work directory
	 * @return the mapped codes
	 * @throws IOException           when the file cannot be mapped
	 * @throws IllegalStateException when the file is missing or older than the corpus
	 */
	@Nonnull
	static MappedOsqCodes openCodes(@Nonnull Path workDir) throws IOException {
		return OsqCodeFile.open(requireCurrent(workDir, SpikeIndexes.osqCodeFile(workDir, ENCODING)));
	}

	/**
	 * Prints recall@10 of the mapped search against the stored reference: on ordinals, a returned vector is a hit
	 * when its exact score reaches the exact tenth score, so ties count. It is a sanity check that the search
	 * returns the same results under every memory limit, and it reads only the vectors the search returns.
	 *
	 * @param dataset the dataset
	 * @throws IOException when a file cannot be read
	 */
	static void recall(@Nonnull SpikeDataset dataset) throws IOException {
		section("Recall of the mapped search against the stored reference");
		final Path dir = dataset.workDir();
		final Path scoresFile = requireCurrent(dir, dir.resolve(EXACT_SCORES_FILE));
		final ByteBuffer scores = ByteBuffer.wrap(Files.readAllBytes(scoresFile)).order(ByteOrder.LITTLE_ENDIAN);
		final int count = scores.remaining() / Float.BYTES;
		final float[][] queries = ClickRecallScenario.loadQueries(dir, dataset.dimension());
		final MappedSearch search = MappedSearch.open(dataset);
		long hits = 0;
		for (int q = 0; q < count; q++) {
			final float tenth = scores.getFloat(q * Float.BYTES);
			final int[] ranked = search.search(queries[q]);
			for (int i = 0; i < Math.min(ClickRecallScenario.TOP_K, ranked.length); i++) {
				if (search.exact.score(queries[q], ranked[i]) >= tenth) {
					hits++;
				}
			}
		}
		line(String.format(
			"recall@%d %.4f over %d queries (OSQ 1-bit walk, rerank at %dx)",
			ClickRecallScenario.TOP_K, hits / (double) ((long) count * ClickRecallScenario.TOP_K), count, FACTOR
		));
	}

	/**
	 * Searches at a low rate and prints every query: the case of a search among other traffic, where the question
	 * is whether the pages of the vector files survive between two searches at all. The other traffic is not part
	 * of the scenario; a second process of the container produces it.
	 *
	 * The scenario first runs `sparse.warmupQueries` queries back to back (default 2,000), so the timed queries
	 * are compiled code, then `sparse.queries` further queries (default 300), one every `sparse.intervalMs`
	 * (default 1,000). The counters are those of the container's cgroup, so they include the other process.
	 *
	 * @param dataset the dataset
	 * @throws IOException          when a file cannot be read
	 * @throws InterruptedException when the wait between two queries is interrupted
	 */
	static void sparse(@Nonnull SpikeDataset dataset) throws IOException, InterruptedException {
		section("Sparse searches over the mapped files");
		final int warmup = Integer.getInteger("sparse.warmupQueries", 2000);
		final int count = Integer.getInteger("sparse.queries", 300);
		final long intervalNs = Long.getLong("sparse.intervalMs", 1000L) * 1_000_000L;
		final float[][] queries = ClickRecallScenario.loadQueries(dataset.workDir(), dataset.dimension());
		final MappedSearch search = MappedSearch.open(dataset);
		for (int q = 0; q < warmup; q++) {
			search.search(queries[q % queries.length]);
		}
		final boolean cgroup = CgroupCounters.available();
		line("warm-up " + warmup + " queries, then " + count + " queries every " + intervalNs / 1_000_000 + " ms"
			+ (cgroup ? "" : "; no cgroup v2 here, the fault and read columns stay empty"));
		line("query  latency_us  major_faults  cgroup_read_bytes  process_read_bytes");
		final long[] latencies = new long[count];
		long faults = 0;
		long next = System.nanoTime() + intervalNs;
		for (int i = 0; i < count; i++) {
			final long wait = next - System.nanoTime();
			if (wait > 0) {
				Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
			}
			next += intervalNs;
			final float[] query = queries[(warmup + i) % queries.length];
			final CgroupCounters before = cgroup ? CgroupCounters.read() : null;
			final long start = System.nanoTime();
			search.search(query);
			latencies[i] = System.nanoTime() - start;
			final CgroupCounters after = cgroup ? CgroupCounters.read() : null;
			faults += before == null ? 0 : after.majorFaults() - before.majorFaults();
			line(String.format(
				"%5d  %10d  %12s  %17s  %18s", i, latencies[i] / 1000,
				delta(before, after, Counter.MAJOR_FAULTS), delta(before, after, Counter.CGROUP_READ_BYTES),
				delta(before, after, Counter.PROCESS_READ_BYTES)
			));
		}
		Arrays.sort(latencies);
		line(String.format(
			"latency in us: p50 %d, p95 %d, p99 %d, max %d; major faults per query %s",
			percentile(latencies, 0.50) / 1000, percentile(latencies, 0.95) / 1000, percentile(latencies, 0.99) / 1000,
			latencies[latencies.length - 1] / 1000, cgroup ? String.format("%.1f", faults / (double) count) : "-"
		));
	}

	/**
	 * @param workDir the work directory
	 * @param file    a derived file of it
	 * @return the file
	 * @throws IOException           when a modification time cannot be read
	 * @throws IllegalStateException when the file is missing or older than the corpus
	 */
	@Nonnull
	private static Path requireCurrent(@Nonnull Path workDir, @Nonnull Path file) throws IOException {
		if (!isCurrent(file, workDir.resolve(VectorExportExtractor.TEXT_FILE))) {
			throw new IllegalStateException(
				"File " + file + " is missing or older than the corpus; run `P6Harness <workDir> mapped-files` once, "
					+ "outside the measured runs. A copy of the work directory has to keep the modification times."
			);
		}
		return file;
	}

	/**
	 * @param file   a derived file
	 * @param corpus the corpus block it was derived from
	 * @return whether the file exists and is not older than the corpus
	 * @throws IOException when a modification time cannot be read
	 */
	private static boolean isCurrent(@Nonnull Path file, @Nonnull Path corpus) throws IOException {
		return Files.exists(file)
			&& Files.getLastModifiedTime(file).compareTo(Files.getLastModifiedTime(corpus)) >= 0;
	}

	/**
	 * @param sorted   latencies, ascending
	 * @param quantile the quantile, 0 to 1
	 * @return the latency at the quantile
	 */
	private static long percentile(@Nonnull long[] sorted, double quantile) {
		return sorted[Math.min(sorted.length - 1, (int) Math.ceil(quantile * sorted.length) - 1)];
	}

	/**
	 * @param before  the counters before a query, null without a cgroup
	 * @param after   the counters after it, null without a cgroup
	 * @param counter which counter
	 * @return how much the counter grew, `-` when it is not available
	 */
	@Nonnull
	private static String delta(
		@Nullable CgroupCounters before, @Nullable CgroupCounters after, @Nonnull Counter counter
	) {
		if (before == null || after == null) {
			return "-";
		}
		final long from = counter.of(before);
		final long to = counter.of(after);
		return from < 0 || to < 0 ? "-" : Long.toString(to - from);
	}

	/**
	 * The counters the sparse scenario prints per query.
	 */
	private enum Counter {
		MAJOR_FAULTS, CGROUP_READ_BYTES, PROCESS_READ_BYTES;

		/**
		 * @param counters the counters of the cgroup
		 * @return this counter's value, negative when it is not available
		 */
		long of(@Nonnull CgroupCounters counters) {
			return switch (this) {
				case MAJOR_FAULTS -> counters.majorFaults();
				case CGROUP_READ_BYTES -> counters.cgroupReadBytes();
				case PROCESS_READ_BYTES -> counters.processReadBytes();
			};
		}
	}

	/**
	 * The unfiltered search over the mapped files, for one thread: the walk of our searcher over the graph file,
	 * scored by the OSQ 1-bit codes, and the exact rerank of its first candidates.
	 */
	private static final class MappedSearch {
		/** The mapped graph. */
		private final MappedGraphFile graph;
		/** For a query, the scorer over the mapped codes. */
		private final IoFunction<float[], RandomVectorScorer> scorers;
		/** Our searcher. */
		private final EvitaGraphSearcher searcher = new EvitaGraphSearcher();
		/** The exact scorer of the rerank. */
		private final ExactScorer exact;

		/**
		 * @param graph   the mapped graph
		 * @param scorers for a query, the scorer over the mapped codes
		 * @param exact   the exact scorer of the rerank
		 */
		private MappedSearch(
			@Nonnull MappedGraphFile graph,
			@Nonnull IoFunction<float[], RandomVectorScorer> scorers,
			@Nonnull ExactScorer exact
		) {
			this.graph = graph;
			this.scorers = scorers;
			this.exact = exact;
		}

		/**
		 * @param dataset the dataset
		 * @return the search over its mapped files
		 * @throws IOException when a file cannot be mapped
		 */
		@Nonnull
		static MappedSearch open(@Nonnull SpikeDataset dataset) throws IOException {
			return new MappedSearch(
				openGraph(dataset.workDir()), SpikeIndexes.luceneOsq(openCodes(dataset.workDir())),
				new ExactScorer(dataset.base())
			);
		}

		/**
		 * @param query the query vector
		 * @return the reranked ordinals, best first
		 * @throws IOException when a scorer fails
		 */
		@Nonnull
		int[] search(@Nonnull float[] query) throws IOException {
			return this.exact.rerank(
				query, ClickSearchLatencyBenchmark.ownWalk(this.searcher, this.graph, this.scorers.apply(query), null),
				FACTOR * ClickRecallScenario.TOP_K
			);
		}
	}
}
