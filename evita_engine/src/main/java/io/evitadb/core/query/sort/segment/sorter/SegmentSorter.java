/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2026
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

package io.evitadb.core.query.sort.segment.sorter;


import io.evitadb.api.query.order.SegmentLimit;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.fulltext.RankingCollector;
import io.evitadb.core.query.sort.fulltext.RelevanceTextSorter;
import io.evitadb.core.query.sort.fulltext.SegmentInvocation;
import io.evitadb.core.query.sort.fulltext.SorterInvocation;
import io.evitadb.core.query.sort.primaryKey.sorter.AscendingPrimaryKeySorter;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.roaringbitmap.RoaringBitmapWriter;
import io.evitadb.utils.ArrayUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * The SegmentSorter class is a specialized sorter that sorts only a single output segment of the query result defined
 * by a {@link SegmentLimit} constraint - extracted to {@link #limit}. The sorter will delegate sorting to another sorter,
 * and when the limit is reached, it excludes all primary keys that has been already sorted by this segment and passes
 * the rest to another sorter in the chain (probably another segment sorter).
 *
 * The segment consists only of the records its {@link #embeddedSorters} place: a record they pass on because it
 * lacks the data they sort by is not part of the segment, does not count towards its limit and is handed to the next
 * sorter in the chain together with the records the segment did not select. The embedded chain contains only
 * declared orders, without an implicit {@link io.evitadb.core.query.sort.NoSorter} fallback, so a declared ascending
 * key is registered at its position: as {@link AscendingPrimaryKeySorter} when it orders every queried scope of a
 * top-level query, otherwise as an explicit `NoSorter`, which an `inScope` container may restrict to its scopes.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
public class SegmentSorter implements Sorter {
	/**
	 * The delegate sorter instance that will be used for actual sorting.
	 */
	private final List<Sorter> embeddedSorters;
	/**
	 * The filter that will be used to filter the input records prior to sorting.
	 */
	private final Formula filter;
	/**
	 * The maximum number of records that will be sorted by this sorter - even though the input may contain more records.
	 * The value is sourced from {@link SegmentLimit} constraint.
	 */
	private final int limit;

	/**
	 * Creates the sorter of one segment.
	 *
	 * @param embeddedSorters the sorters of the segment ordering, possibly empty when the ordering can sort no record
	 * @param filter          the filter selecting the records the segment may take, or `null` to select all
	 * @param limit           the maximum number of records the segment takes
	 */
	public SegmentSorter(@Nonnull List<Sorter> embeddedSorters, @Nullable Formula filter, int limit) {
		this.embeddedSorters = embeddedSorters;
		this.filter = filter;
		this.limit = limit;
	}

	/**
	 * Lets the embedded sorters sort the selected records up to the segment limit and passes everything they did not
	 * place or skip - the records the segment did not select, the ones beyond its limit and the ones its ordering
	 * cannot sort - to the next sorter.
	 *
	 * @param sortingContext         the records to sort and the requested slice
	 * @param result                 the array the sorted records are written to
	 * @param skippedRecordsConsumer consumer of the records skipped before the requested slice, or `null`
	 * @return the context carrying the records left for the next sorter
	 */
	@Nonnull
	@Override
	public SortingContext sortAndSlice(
		@Nonnull SortingContext sortingContext,
		@Nonnull int[] result,
		@Nullable IntConsumer skippedRecordsConsumer
	) {
		final QueryExecutionContext queryContext = sortingContext.queryContext();
		final RankingCollector collector = queryContext.getRankingCollector();
		final int ordinal = collector == null ? -1 : collector.segmentOf(this);
		if (this.embeddedSorters.isEmpty()) {
			// the segment ordering can sort no record at all, so the segment is empty
			if (ordinal >= 0) {
				recordSegmentResult(collector, ordinal, sortingContext, sortingContext, true, List.of());
				if (collector.hasNamedKeys()) {
					final Bitmap input = sortingContext.nonSortedKeys();
					collector.recordNamedKeySegmentOutcome(
						ordinal, input, this.filter == null ? input : null, null, ArrayUtils.EMPTY_INT_ARRAY, 0, 0,
						true, false, false
					);
				}
			}
			return sortingContext;
		}
		final Bitmap nonSortedKeys = sortingContext.nonSortedKeys();
		final ConstantFormula nonSortedKeysFormula = new ConstantFormula(nonSortedKeys);
		final Bitmap keysToSort;

		// if the filter is defined we need to narrow the input to only records that satisfy the filter
		final Formula filterFormula;
		if (this.filter == null) {
			keysToSort = nonSortedKeys;
		} else {
			filterFormula = FormulaFactory.and(
				nonSortedKeysFormula,
				this.filter
			);
			filterFormula.initialize(queryContext);
			keysToSort = filterFormula.compute();
		}
		// if there are no records to sort
		if (keysToSort.isEmpty()) {
			// an execution capturing relevance ranking learns that the segment's orderings got no candidate
			if (collector != null) {
				for (final Sorter embeddedSorter : this.embeddedSorters) {
					if (embeddedSorter instanceof RelevanceTextSorter relevanceSorter) {
						relevanceSorter.captureEmptySegment(sortingContext);
					}
				}
			}
			if (ordinal >= 0) {
				recordSegmentResult(collector, ordinal, sortingContext, sortingContext, true, List.of());
				if (collector.hasNamedKeys()) {
					collector.recordNamedKeySegmentOutcome(
						ordinal, nonSortedKeys, keysToSort, null, ArrayUtils.EMPTY_INT_ARRAY, 0, 0,
						false, false, false
					);
				}
			}
			// continue with the next sorter
			return sortingContext;
		} else {
			// otherwise, we need to fully calculate the segment to be able to exclude it from the next sorter
			final int physicalLimit = Math.min(keysToSort.size(), this.limit);
			final int recomputedEndIndex = Math.min(sortingContext.startIndex() + result.length, sortingContext.skipped() + sortingContext.peak() + physicalLimit);

			// all the skipped records will be written to this bitmap
			final RoaringBitmapWriter<PersistentRoaringBitmap> drainedRecordPks = RoaringBitmapBackedBitmap.buildWriter();
			SortingContext subResult = new SortingContext(
				queryContext,
				keysToSort,
				Math.min(sortingContext.startIndex(), recomputedEndIndex),
				recomputedEndIndex,
				sortingContext.peak(),
				sortingContext.skipped(),
				sortingContext.referenceKey()
			);
			if (ordinal >= 0) {
				return sortAndSliceRecorded(sortingContext, result, skippedRecordsConsumer, collector, ordinal,
					physicalLimit, nonSortedKeysFormula, drainedRecordPks, subResult);
			}
			for (Sorter embeddedSorter : this.embeddedSorters) {
				subResult = embeddedSorter.sortAndSlice(
					subResult,
					result,
					skippedRecordsConsumer == null ?
						drainedRecordPks::add :
						pk -> {
							skippedRecordsConsumer.accept(pk);
							drainedRecordPks.add(pk);
						}
				);
				if (result.length == subResult.peak()) {
					break;
				}
			}

			if (result.length == subResult.peak()) {
				// if the next sorter would receive empty input, we can skip it
				return sortingContext.createResultContext(
					EmptyBitmap.INSTANCE,
					subResult.peak() - sortingContext.peak(),
					subResult.skipped() - sortingContext.skipped()
				);
			} else {
				// now we have to manually add also all the records that were added to the result
				// since they hadn't been passed to drained records via skipped records consumer
				for (int i = sortingContext.peak(); i < subResult.peak(); i++) {
					drainedRecordPks.add(result[i]);
				}

				final int writtenRecords = subResult.peak() - sortingContext.peak();
				final PersistentRoaringBitmap drainedRecordIds = drainedRecordPks.get();
				int skippedRecords = drainedRecordIds.getCardinality() - (writtenRecords);
				// and filter the filtered input to next query to avoid records that has been already consumed
				// by this segment
				final Bitmap nextInput = drainedRecordIds.isEmpty() ?
					nonSortedKeys :
					FormulaFactory.not(
						new ConstantFormula(new BaseBitmap(drainedRecordIds)),
						nonSortedKeysFormula
					).compute();
				return sortingContext.createResultContext(
					nextInput.isEmpty() ?
						EmptyBitmap.INSTANCE : nextInput,
					writtenRecords,
					skippedRecords
				);
			}
		}
	}

	/**
	 * Runs the embedded sorters and captures their deltas before reporting the segment's take.
	 *
	 * @param context context received by the segment
	 * @param result page array receiving the sorted keys
	 * @param skippedConsumer downstream consumer of skipped keys, null when absent
	 * @param collector ranking capture of the current execution
	 * @param ordinal ordinal of this segment in the plan
	 * @param physicalLimit maximum possible take after applying the predicate
	 * @param nonSortedKeysFormula original input used to compute remaining candidates
	 * @param drainedKeys destination for skipped keys, later used to remove placed keys from the input
	 * @param initial first embedded sorter's context with the segment's bounded window
	 * @return context carrying the records left for the next sorter
	 */
	@Nonnull
	private SortingContext sortAndSliceRecorded(
		@Nonnull SortingContext context, @Nonnull int[] result, @Nullable IntConsumer skippedConsumer,
		@Nonnull RankingCollector collector, int ordinal, int physicalLimit,
		@Nonnull ConstantFormula nonSortedKeysFormula,
		@Nonnull RoaringBitmapWriter<PersistentRoaringBitmap> drainedKeys, @Nonnull SortingContext initial
	) {
		final List<SorterInvocation> invocations = new ArrayList<>(this.embeddedSorters.size());
		SortingContext current = initial;
		int index = 0;
		for (final Sorter sorter : this.embeddedSorters) {
			final SortingContext after = sorter.sortAndSlice(current, result, skippedConsumer == null ?
				drainedKeys::add :
				pk -> {
					skippedConsumer.accept(pk);
					drainedKeys.add(pk);
				}
			);
			invocations.add(SorterInvocation.between(index++, current, after));
			current = after;
			if (current.peak() == result.length) {
				break;
			}
		}

		final int written = current.peak() - context.peak();
		final SortingContext afterSegment;
		final boolean complete;
		if (current.peak() == result.length) {
			final int skipped = current.skipped() - context.skipped();
			afterSegment = context.createResultContext(EmptyBitmap.INSTANCE, written, skipped);
			complete = written + skipped == physicalLimit;
			if (collector.hasNamedKeys()) {
				collector.recordNamedKeySegmentOutcome(
					ordinal, context.nonSortedKeys(), initial.nonSortedKeys(), drainedKeys.get(),
					result, context.peak(), current.peak(), false, false, written + skipped == this.limit
				);
			}
		} else {
			for (int i = context.peak(); i < current.peak(); i++) {
				drainedKeys.add(result[i]);
			}
			final PersistentRoaringBitmap drainedIds = drainedKeys.get();
			final int skipped = drainedIds.getCardinality() - written;
			final Bitmap nextInput = drainedIds.isEmpty() ? context.nonSortedKeys() :
				FormulaFactory.not(new ConstantFormula(new BaseBitmap(drainedIds)), nonSortedKeysFormula).compute();
			afterSegment = context.createResultContext(
				nextInput.isEmpty() ? EmptyBitmap.INSTANCE : nextInput, written, skipped
			);
			complete = true;
			if (collector.hasNamedKeys()) {
				collector.recordNamedKeySegmentOutcome(
					ordinal, context.nonSortedKeys(), initial.nonSortedKeys(), drainedIds, ArrayUtils.EMPTY_INT_ARRAY,
					0, 0, false, written + skipped < physicalLimit, written + skipped == this.limit
				);
			}
		}
		recordSegmentResult(collector, ordinal, context, afterSegment, complete, List.copyOf(invocations));
		return afterSegment;
	}

	/**
	 * Records exactly the counts reported back to the enclosing sorter list.
	 *
	 * @param collector ranking capture of the current execution
	 * @param ordinal ordinal of this segment in the plan
	 * @param before context received by the segment
	 * @param after context returned by the segment
	 * @param complete whether the segment's take is final
	 * @param invocations read-only list of invoked embedded sorters
	 */
	private static void recordSegmentResult(
		@Nonnull RankingCollector collector, int ordinal, @Nonnull SortingContext before, @Nonnull SortingContext after,
		boolean complete, @Nonnull List<SorterInvocation> invocations
	) {
		collector.record(new SegmentInvocation(ordinal, before.peak(), before.skipped(),
			after.peak() - before.peak(), after.skipped() - before.skipped(), complete, invocations));
	}

}
