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

import org.openjdk.jmh.infra.BenchmarkParams;
import org.openjdk.jmh.infra.IterationParams;
import org.openjdk.jmh.profile.InternalProfiler;
import org.openjdk.jmh.profile.ProfilerException;
import org.openjdk.jmh.results.AggregationPolicy;
import org.openjdk.jmh.results.IterationResult;
import org.openjdk.jmh.results.Result;
import org.openjdk.jmh.results.ScalarResult;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * A JMH profiler that records, per iteration, what the container's cgroup did while the benchmark ran: major
 * page faults and bytes read from disk per operation, and how the memory limit was divided at the end of the
 * iteration. It runs inside the forked JVM, so the setup and the warm-up of the fork stay out of the counts,
 * which a measurement around the whole process cannot achieve.
 *
 * ```
 * java -cp <cp> io.evitadb.spike.vector.ClickSearchLatencyBenchmark ClickSearchLatencyBenchmark \
 *   -prof io.evitadb.spike.vector.CgroupProfiler ...
 * ```
 *
 * The secondary results land in the JSON beside the latency:
 *
 * - `cgroup.pgmajfault.norm`: major page faults per operation;
 * - `cgroup.rbytes.norm`: bytes the cgroup read from block devices per operation (`io.stat`), missing where the
 *   io controller is not enabled for the container;
 * - `process.read_bytes.norm`: bytes the forked JVM caused to be read per operation (`/proc/self/io`);
 * - `cgroup.anon`, `cgroup.file`, `cgroup.file_mapped`, `cgroup.headroom` (the limit minus `anon`): bytes at the
 *   end of the iteration.
 *
 * In `SingleShotTime` with a batch of one, an iteration is one query, so the results are per query in order.
 * The counters are those of the whole container, not of the benchmark's threads alone.
 *
 * @author Tomáš Pozler, FG Forrest a.s. (c) 2026
 */
public class CgroupProfiler implements InternalProfiler {
	/** JMH's mark of a secondary result that a profiler produced. */
	private static final String PREFIX = "\u00b7";
	/** The counters when the iteration started, null before the first iteration. */
	@Nullable private CgroupCounters before;

	/**
	 * @throws ProfilerException when the JVM does not run where a cgroup v2 memory controller is visible
	 */
	public CgroupProfiler() throws ProfilerException {
		if (!CgroupCounters.available()) {
			throw new ProfilerException(
				"No cgroup v2 memory controller at /sys/fs/cgroup; the profiler runs inside a Linux container only."
			);
		}
	}

	@Nonnull
	@Override
	public String getDescription() {
		return "Major page faults and disk reads per operation, and the division of the container's memory limit";
	}

	@Override
	public void beforeIteration(@Nonnull BenchmarkParams benchmarkParams, @Nonnull IterationParams iterationParams) {
		this.before = read();
	}

	@Nonnull
	@Override
	public Collection<? extends Result> afterIteration(
		@Nonnull BenchmarkParams benchmarkParams,
		@Nonnull IterationParams iterationParams,
		@Nonnull IterationResult result
	) {
		final CgroupCounters after = read();
		final CgroupCounters start = this.before;
		if (start == null) {
			throw new IllegalStateException("The iteration ended without having started.");
		}
		final long ops = Math.max(1L, result.getMetadata().getMeasuredOps());
		final List<Result<?>> results = new ArrayList<>(8);
		results.add(perOperation("cgroup.pgmajfault", after.majorFaults() - start.majorFaults(), ops, "faults/op"));
		if (after.cgroupReadBytes() >= 0 && start.cgroupReadBytes() >= 0) {
			results.add(perOperation("cgroup.rbytes", after.cgroupReadBytes() - start.cgroupReadBytes(), ops, "B/op"));
		}
		if (after.processReadBytes() >= 0 && start.processReadBytes() >= 0) {
			results.add(perOperation(
				"process.read_bytes", after.processReadBytes() - start.processReadBytes(), ops, "B/op"
			));
		}
		results.add(gauge("cgroup.anon", after.anon()));
		results.add(gauge("cgroup.file", after.file()));
		results.add(gauge("cgroup.file_mapped", after.fileMapped()));
		if (after.limit() >= 0) {
			results.add(gauge("cgroup.headroom", after.headroom()));
		}
		return results;
	}

	/**
	 * @return the counters as they are now
	 */
	@Nonnull
	private static CgroupCounters read() {
		try {
			return CgroupCounters.read();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * @param name  the counter's name
	 * @param delta how much the counter grew over the iteration
	 * @param ops   the operations the iteration measured
	 * @param unit  the unit of the result
	 * @return the counter per operation, averaged over the iterations
	 */
	@Nonnull
	private static Result<?> perOperation(@Nonnull String name, long delta, long ops, @Nonnull String unit) {
		return new ScalarResult(PREFIX + name + ".norm", delta / (double) ops, unit, AggregationPolicy.AVG);
	}

	/**
	 * @param name  the counter's name
	 * @param bytes its value at the end of the iteration
	 * @return the value, averaged over the iterations
	 */
	@Nonnull
	private static Result<?> gauge(@Nonnull String name, long bytes) {
		return new ScalarResult(PREFIX + name, bytes, "B", AggregationPolicy.AVG);
	}
}
