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

import io.evitadb.spike.vector.ClickRecallScenario.Corpus;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import static io.evitadb.spike.vector.VectorMemoryProbe.line;
import static io.evitadb.spike.vector.VectorMemoryProbe.section;

/**
 * Counts the vectors of a corpus that another vector repeats exactly.
 *
 * A graph keeps one of several identical vectors reachable and tends to leave the others without an incoming edge
 * (`walk-diagnosis`): the recall by score does not suffer, but the record of an unreachable vector is never
 * returned. How much that matters depends on the corpus, so this scenario prints, for one:
 *
 * - the vectors another vector repeats, the groups they form and the largest group;
 * - the vectors a vector of **another record** repeats, which is the case a walk can lose a record in;
 * - the records every vector of which another record repeats: these have no vector of their own to be found by.
 *
 * Only counts are printed.
 *
 * @author Tomáš Pozler
 */
final class DuplicateVectorsScenario {

	private DuplicateVectorsScenario() {
		throw new UnsupportedOperationException("Utility class, not to be instantiated.");
	}

	/**
	 * Counts the repeated vectors of the dataset.
	 *
	 * @param base    mapped corpus vectors
	 * @param workDir directory holding the corpus mapping
	 * @throws IOException when the corpus mapping cannot be read
	 */
	public static void run(@Nonnull MappedVectors base, @Nonnull Path workDir) throws IOException {
		section("Repeated vectors: what a graph may leave unreachable");
		final Corpus corpus = Corpus.load(workDir.resolve(VectorExportExtractor.TEXT_ORDINALS_FILE), base);
		final int count = base.count();
		final int[] hash = new int[count];
		final Integer[] order = new Integer[count];
		final float[] scratch = new float[base.dimension()];
		for (int i = 0; i < count; i++) {
			base.read(i, scratch);
			hash[i] = Arrays.hashCode(scratch);
			order[i] = i;
		}
		Arrays.sort(order, Comparator.comparingInt((Integer i) -> hash[i]).thenComparingInt(i -> i));

		int repeated = 0;
		int groups = 0;
		int largest = 0;
		int repeatedByOtherRecord = 0;
		// per record, the number of its vectors that no other record repeats
		final int[] ownVectors = new int[corpus.recordCount()];
		int start = 0;
		while (start < count) {
			int end = start + 1;
			while (end < count && hash[order[end]] == hash[order[start]]) {
				end++;
			}
			// vectors of one hash are almost always identical, but the hash alone does not prove it
			final List<List<Integer>> identical = new ArrayList<>(2);
			for (int i = start; i < end; i++) {
				final float[] vector = base.copy(order[i]);
				List<Integer> home = null;
				for (final List<Integer> group : identical) {
					base.read(group.get(0), scratch);
					if (Arrays.equals(vector, scratch)) {
						home = group;
						break;
					}
				}
				if (home == null) {
					home = new ArrayList<>(2);
					identical.add(home);
				}
				home.add(order[i]);
			}
			for (final List<Integer> group : identical) {
				if (group.size() > 1) {
					groups++;
					repeated += group.size();
					largest = Math.max(largest, group.size());
				}
				final int firstRecord = corpus.record()[group.get(0)];
				boolean severalRecords = false;
				for (final int ordinal : group) {
					severalRecords |= corpus.record()[ordinal] != firstRecord;
				}
				for (final int ordinal : group) {
					if (severalRecords) {
						repeatedByOtherRecord++;
					} else {
						ownVectors[corpus.record()[ordinal]]++;
					}
				}
			}
			start = end;
		}
		final boolean[] present = new boolean[corpus.recordCount()];
		for (final int record : corpus.record()) {
			present[record] = true;
		}
		int records = 0;
		int withoutOwn = 0;
		for (int record = 0; record < present.length; record++) {
			if (present[record]) {
				records++;
				withoutOwn += ownVectors[record] == 0 ? 1 : 0;
			}
		}
		line(String.format(
			"%d vectors of %d records; vectors another vector repeats: %d (%.2f %%) in %d groups, the largest of %d",
			count, records, repeated, 100.0 * repeated / count, groups, largest
		));
		line(String.format(
			"vectors a vector of another record repeats: %d (%.2f %%); records every vector of which another record "
				+ "repeats: %d (%.2f %%)",
			repeatedByOtherRecord, 100.0 * repeatedByOtherRecord / count, withoutOwn, 100.0 * withoutOwn / records
		));
	}
}
