/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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

package io.evitadb.core.query.extraResult.translator.hierarchyStatistics.producer;

import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.requestResponse.extraResult.Hierarchy.LevelInfo;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.sort.NestedContextSorter;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.utils.ArrayUtils;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.roaringbitmap.RoaringBitmapWriter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The hierarchy set envelopes set of computers that relate to the same target hierarchical entity. It allows to
 * compute the sort order in cost-effective way for all of them at once when the final {@link List<LevelInfo>} results
 * are created. See {@link #createStatistics(QueryExecutionContext, Locale)} method.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
@RequiredArgsConstructor
public class HierarchySet {
	/**
	 * The list contains all registered hierarchy computers along with the string key their output will be indexed.
	 */
	private final List<NamedComputer> computers = new LinkedList<>();
	/**
	 * The output names claimed by the statistics of a tree with no index in the requested scope. Such statistics
	 * compute nothing and produce no output, but their names are taken all the same, exactly as with data.
	 */
	private final Set<String> claimedOutputNames = new HashSet<>(4);
	/**
	 * Contains optional sorter of the computed results. If the sorter is not defined the output hierarchy is sorted
	 * by its primary key in ascending order.
	 */
	@Nullable
	private NestedContextSorter sorter;
	/**
	 * Contains the `orderBy` constraint the {@link #sorter} was built from. Sibling `hierarchyOfSelf` /
	 * `hierarchyOfReference` constraints aimed at the same target all contribute their output names to this single
	 * set, which carries exactly one order - the remembered constraint is what allows a second, contradicting order
	 * to be recognized instead of silently replacing the first one.
	 */
	@Nullable
	@Getter
	private OrderBy orderConstraint;

	/**
	 * Adds all {@link LevelInfo#entity()} primary keys to the `writer` traversing them recursively so that all entities
	 * from the output tree are registered.
	 */
	private static void collect(@Nonnull List<LevelInfo> unsortedResult, @Nonnull RoaringBitmapWriter<PersistentRoaringBitmap> writer) {
		for (LevelInfo levelInfo : unsortedResult) {
			writer.add(levelInfo.entity().getPrimaryKeyOrThrowException());
			collect(levelInfo.children(), writer);
		}
	}

	/**
	 * Method sorts `result` list deeply (it means also all its {@link LevelInfo#children()} along
	 * the position of their primary key in `sortedEntities` array.
	 */
	@Nonnull
	private static List<LevelInfo> sort(@Nonnull List<LevelInfo> result, @Nonnull int[] sortedEntities) {
		final LevelInfo[] levelInfoToSort = result
			.stream()
			.map(levelInfo -> {
				if (levelInfo.children().size() > 1) {
					return new LevelInfo(levelInfo, sort(levelInfo.children(), sortedEntities));
				} else {
					return levelInfo;
				}
			})
			.toArray(LevelInfo[]::new);
		if (result.size() > 1) {
			return Arrays.asList(
				ArrayUtils.sortAlong(
					sortedEntities,
					levelInfoToSort,
					it -> it.entity().getPrimaryKeyOrThrowException()
				)
			);
		} else if (result.isEmpty()) {
			return Collections.emptyList();
		} else {
			return Collections.singletonList(
				levelInfoToSort[0]
			);
		}
	}

	/**
	 * Initializes the {@link #sorter} field along with the {@link #orderConstraint} it was built from. The order is
	 * only ever set from a constraint that declares one - a sibling constraint that declares none leaves the order
	 * already in effect untouched.
	 *
	 * @param orderConstraint the `orderBy` constraint the `sorter` was built from
	 * @param sorter          sorter built from the `orderConstraint`
	 */
	public void setSorter(@Nonnull OrderBy orderConstraint, @Nonnull NestedContextSorter sorter) {
		this.orderConstraint = orderConstraint;
		this.sorter = sorter;
	}

	/**
	 * Records the `orderBy` constraint declared by the statistics of a tree with no index in the requested scope,
	 * without a sorter - such statistics produce no output to sort, but a sibling constraint contradicting their
	 * order must be recognized exactly as with data.
	 *
	 * @param orderConstraint the `orderBy` constraint declared by the statistics
	 */
	public void claimOrder(@Nonnull OrderBy orderConstraint) {
		this.orderConstraint = orderConstraint;
	}

	/**
	 * Claims the `outputName` for the statistics of a tree with no index in the requested scope. Such statistics
	 * produce no output, but the name is taken all the same, exactly as with data.
	 *
	 * @param outputName the label the result of the statistics would be indexed by
	 */
	public void claimOutputName(@Nonnull String outputName) {
		this.claimedOutputNames.add(outputName);
	}

	/**
	 * Returns true when at least one computer is registered in this set, so it produces any output at all.
	 *
	 * @return true when there is a computer to invoke
	 */
	public boolean hasComputers() {
		return !this.computers.isEmpty();
	}

	/**
	 * Registers a `computer` with specified `outputName` to collection of {@link #computers}.
	 */
	public void addComputer(@Nonnull String outputName, @Nonnull AbstractHierarchyStatisticsComputer computer) {
		this.computers.add(new NamedComputer(outputName, computer));
	}

	/**
	 * Returns true when a computer producing the result labeled `outputName` is already registered in this set.
	 *
	 * @param outputName the label the result of a computer is indexed by
	 * @return true when the name is already claimed
	 */
	public boolean containsOutputName(@Nonnull String outputName) {
		if (this.claimedOutputNames.contains(outputName)) {
			return true;
		}
		for (NamedComputer namedComputer : this.computers) {
			if (outputName.equals(namedComputer.outputName())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Invokes all the registered {@link #computers} and registers their result to the output result map.
	 * If the {@link #sorter} is defined, it uses it to sort all lists in the result map.
	 */
	@Nonnull
	public Map<String, List<LevelInfo>> createStatistics(@Nonnull QueryExecutionContext context, @Nullable Locale language) {
		// invoke computers and register their output using `outputName`
		final Map<String, List<LevelInfo>> unsortedResult = this.computers
			.stream()
			.collect(
				Collectors.toMap(
					NamedComputer::outputName,
					it -> it.computer().createStatistics(context, language)
				)
			);
		// if the sorter is defined, sort them
		if (this.sorter != null) {
			final RoaringBitmapWriter<PersistentRoaringBitmap> writer = RoaringBitmapBackedBitmap.buildWriter();
			// collect all entity primary keys
			unsortedResult.values().forEach(it -> collect(it, writer));
			// create sorted array using the sorter
			final PersistentRoaringBitmap bitmap = writer.get();
			// replace the output with the sorted one
			final int[] normalizedSortedResult = this.sorter.sortAndSlice(
				bitmap.isEmpty() ? EmptyBitmap.INSTANCE : new BaseBitmap(bitmap), context
			);
			for (Entry<String, List<LevelInfo>> entry : unsortedResult.entrySet()) {
				entry.setValue(sort(entry.getValue(), normalizedSortedResult));
			}
		}
		return unsortedResult;
	}

	/**
	 * Simple tuple allowing to trap computer along with the output name for {@link #computers} field.
	 */
	private record NamedComputer(
		@Nonnull String outputName,
		@Nonnull AbstractHierarchyStatisticsComputer computer
	) {
	}

}
