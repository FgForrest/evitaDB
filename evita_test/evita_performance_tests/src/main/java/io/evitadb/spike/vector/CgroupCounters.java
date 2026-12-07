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

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The counters of the cgroup v2 the JVM runs in, read from inside the container: what the measurement of a
 * memory-limited container (issue #2009) records next to every latency. A container sees its own cgroup at
 * `/sys/fs/cgroup`, under Docker and under Kubernetes alike.
 *
 * The page cache of a mapped file is charged to the cgroup that first touched the page, so `file` and
 * `fileMapped` say how much of the limit the mapped vector files hold, and `majorFaults` counts the faults that
 * had to read a page from disk. The cgroup counts every process of the container, the JMH launcher included.
 *
 * @param limit            `memory.max` in bytes, `-1` when the cgroup has no limit
 * @param anon             anonymous memory in bytes: the heap and everything else the JVM allocated
 * @param file             page cache in bytes charged to the cgroup, mapped or not
 * @param fileMapped       the part of `file` that is mapped into a process
 * @param majorFaults      page faults that read from disk since the cgroup was created
 * @param faults           all page faults since the cgroup was created
 * @param cgroupReadBytes  bytes the cgroup read from block devices (`rbytes` of `io.stat` over all devices),
 *                         `-1` when the io controller is not enabled for the cgroup
 * @param processReadBytes bytes this process caused to be read from storage (`read_bytes` of `/proc/self/io`),
 *                         the fallback where `io.stat` is missing; it covers this JVM only
 * @author Tomáš Pozler, FG Forrest a.s. (c) 2026
 */
public record CgroupCounters(
	long limit,
	long anon,
	long file,
	long fileMapped,
	long majorFaults,
	long faults,
	long cgroupReadBytes,
	long processReadBytes
) {
	/** Where a container sees its own cgroup. */
	private static final Path CGROUP = Path.of("/sys/fs/cgroup");
	/** The memory counters. */
	private static final Path MEMORY_STAT = CGROUP.resolve("memory.stat");
	/** The memory limit. */
	private static final Path MEMORY_MAX = CGROUP.resolve("memory.max");
	/** The block device counters. */
	private static final Path IO_STAT = CGROUP.resolve("io.stat");
	/** The I/O counters of this process. */
	private static final Path PROCESS_IO = Path.of("/proc/self/io");

	/**
	 * @return whether the JVM runs where a cgroup v2 memory controller is visible
	 */
	public static boolean available() {
		return Files.isReadable(MEMORY_STAT) && Files.isReadable(MEMORY_MAX);
	}

	/**
	 * Reads the counters as they are now.
	 *
	 * @return the counters
	 * @throws IOException when a cgroup file cannot be read
	 */
	@Nonnull
	public static CgroupCounters read() throws IOException {
		final String limit = Files.readString(MEMORY_MAX, StandardCharsets.UTF_8).trim();
		long anon = 0;
		long file = 0;
		long fileMapped = 0;
		long majorFaults = 0;
		long faults = 0;
		for (final String line : Files.readAllLines(MEMORY_STAT, StandardCharsets.UTF_8)) {
			final int space = line.indexOf(' ');
			if (space < 0) {
				continue;
			}
			final String key = line.substring(0, space);
			switch (key) {
				case "anon" -> anon = Long.parseLong(line.substring(space + 1).trim());
				case "file" -> file = Long.parseLong(line.substring(space + 1).trim());
				case "file_mapped" -> fileMapped = Long.parseLong(line.substring(space + 1).trim());
				case "pgmajfault" -> majorFaults = Long.parseLong(line.substring(space + 1).trim());
				case "pgfault" -> faults = Long.parseLong(line.substring(space + 1).trim());
				default -> {
					// the other counters are not recorded
				}
			}
		}
		return new CgroupCounters(
			"max".equals(limit) ? -1L : Long.parseLong(limit), anon, file, fileMapped, majorFaults, faults,
			readCgroupReadBytes(), readProcessReadBytes()
		);
	}

	/**
	 * @return the limit minus the anonymous memory: the room the page cache of the mapped files can take, `-1`
	 *         when the cgroup has no limit
	 */
	public long headroom() {
		return this.limit < 0 ? -1L : this.limit - this.anon;
	}

	/**
	 * @return `rbytes` of `io.stat` summed over the devices, `-1` when the file is missing or lists no device
	 * @throws IOException when the file cannot be read
	 */
	private static long readCgroupReadBytes() throws IOException {
		if (!Files.isReadable(IO_STAT)) {
			return -1L;
		}
		final List<String> lines = Files.readAllLines(IO_STAT, StandardCharsets.UTF_8);
		long bytes = 0;
		boolean found = false;
		for (final String line : lines) {
			for (final String field : line.split(" ")) {
				if (field.startsWith("rbytes=")) {
					bytes += Long.parseLong(field.substring("rbytes=".length()));
					found = true;
				}
			}
		}
		return found ? bytes : -1L;
	}

	/**
	 * @return `read_bytes` of `/proc/self/io`, `-1` when the file is missing
	 * @throws IOException when the file cannot be read
	 */
	private static long readProcessReadBytes() throws IOException {
		if (!Files.isReadable(PROCESS_IO)) {
			return -1L;
		}
		for (final String line : Files.readAllLines(PROCESS_IO, StandardCharsets.UTF_8)) {
			if (line.startsWith("read_bytes:")) {
				return Long.parseLong(line.substring("read_bytes:".length()).trim());
			}
		}
		return -1L;
	}
}
