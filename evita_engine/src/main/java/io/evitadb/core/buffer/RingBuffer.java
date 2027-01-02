/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.core.buffer;


import io.evitadb.core.metric.event.system.RingBufferStatisticsEvent;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.ArrayUtils.InsertionPosition;
import io.evitadb.utils.Assert;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serial;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntBiFunction;

import static io.evitadb.api.configuration.EvitaConfiguration.MIN_RING_BUFFER_CAPACITY;
import static java.util.Optional.empty;
import static java.util.Optional.ofNullable;

/**
 * A generic ring buffer implementation for storing and retrieving ordered data elements.
 * This buffer maintains a fixed-size circular array, automatically discarding the oldest
 * entries when the buffer becomes full. The capacity must be at least 2 because eviction
 * reads the next slot as the new oldest element.
 *
 * The buffer tracks the effective start and end boundaries of the data it contains,
 * allowing clients to query for data starting from a specific watermark position.
 * When the buffer is full and new items are added, the oldest items are removed, and the
 * effective start boundary is updated accordingly.
 *
 * The effective start is the lower bound of the buffer's coverage, which is not always the boundary of its oldest
 * entry: {@link #clearAllUntil(Comparable)} advances it to the requested boundary even when the oldest retained entry
 * lies later, and {@link #clearAll()} can leave it exclusive, at the newest entry it discarded. A read from a
 * watermark the buffer does not cover fails with {@link OutsideScopeException}.
 *
 * This implementation uses a {@link ReentrantLock} to ensure thread safety for reading operations.
 * However, writing operations must always be performed from the same thread to maintain consistency.
 *
 * Thread safety: Safe for concurrent reads, but writes must be serialized (single writer thread).
 *
 * @param <DATA> the type of data elements stored in the buffer
 * @param <BOUNDARY> the comparable type used to define the range boundaries of stored data
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@ThreadSafe
public abstract class RingBuffer<DATA, BOUNDARY extends Comparable<BOUNDARY> & Serializable> {
	/**
	 * Lock used to ensure thread safety for reading operations.
	 */
	private final ReentrantLock lock = new ReentrantLock();

	/**
	 * Name of the catalog this buffer is associated with (for metrics purposes).
	 */
	private final String catalogName;

	/**
	 * The circular array that stores the data elements.
	 */
	private final DATA[] workspace;

	/**
	 * The index of the oldest element in the buffer.
	 * When the buffer wraps around, this index may be greater than or equal to endIndex.
	 */
	private int startIndex = 0;

	/**
	 * The index where the next element will be inserted.
	 * This is always one position ahead of the last inserted element.
	 */
	private int endIndex = 0;

	/**
	 * Flag indicating whether the buffer has wrapped around.
	 */
	private boolean wrappedAround;

	/**
	 * The lower boundary of the buffer's coverage, which can precede the oldest retained entry after a trim.
	 * The boundary is exclusive when a full clear discarded the entry at that position.
	 */
	@Getter private BOUNDARY effectiveStart;

	/**
	 * Whether the effective start itself was discarded by a full clear.
	 */
	private boolean effectiveStartExclusive;

	/**
	 * The latest boundary value that defines the upper limit of data visibility.
	 * Data elements with boundaries greater than this are not returned when copying to a target queue.
	 */
	@Getter private BOUNDARY effectiveEnd;

	/**
	 * Function to extract the boundary value from a data element.
	 */
	@Nonnull private final Function<DATA, BOUNDARY> boundaryExtractor;

	/**
	 * Comparator to compare a boundary value with a watermark.
	 * Returns negative if boundary < watermark, 0 if equal, positive if boundary > watermark.
	 */
	@Nonnull private final ToIntBiFunction<BOUNDARY, BOUNDARY> boundaryWatermarkComparator;

	/**
	 * Comparator to compare a data element with a watermark.
	 * Returns negative if data < watermark, 0 if equal, positive if data > watermark.
	 */
	@Nonnull private final ToIntBiFunction<DATA, BOUNDARY> dataWatermarkComparator;

	/**
	 * Counter of items accepted into the buffer since creation.
	 */
	private long itemsAccepted;

	/**
	 * Counter of items copied via {@link #copyTo(Comparable, Queue)} since creation.
	 */
	private long itemsCopied;

	/**
	 * Counter of items scanned via {@link #forEachSince(Comparable, Consumer)} since creation.
	 */
	private long itemsScanned;

	/**
	 * Cached gauge: number of items currently present in the buffer (occupied slots).
	 */
	private int itemsPresentTotal;

	/**
	 * Cached gauge: number of items currently available to scan/copy with respect to {@link #effectiveEnd}.
	 * Every mutation keeps it exact - an offer that evicts nothing in constant time - so emitting statistics reads
	 * it without scanning the buffer.
	 */
	private int itemsAvailableTotal;

	/**
	 * Constructs a new ring buffer with the specified initial state and size.
	 *
	 * @param catalogName the catalog name for metrics, or `null` for a system-wide buffer
	 * @param effectiveStart the boundary value of the oldest data element that will be stored in the buffer
	 * @param effectiveEnd the latest boundary value defining the upper limit of data visibility
	 * @param bufferSize the maximum number of data elements that can be stored, at least 2
	 * @param type the class of the data elements to create a properly typed array
	 * @param boundaryExtractor function to extract boundary values from data elements
	 * @param boundaryWatermarkComparator comparator to compare boundary values with watermarks
	 * @param dataWatermarkComparator comparator to compare data elements with watermarks
	 * @throws GenericEvitaInternalError if the capacity is below the minimum
	 */
	protected RingBuffer(
		@Nullable final String catalogName,
		final BOUNDARY effectiveStart,
		final BOUNDARY effectiveEnd,
		final int bufferSize,
		@Nonnull Class<DATA> type,
		@Nonnull Function<DATA, BOUNDARY> boundaryExtractor,
		@Nonnull ToIntBiFunction<BOUNDARY, BOUNDARY> boundaryWatermarkComparator,
		@Nonnull ToIntBiFunction<DATA, BOUNDARY> dataWatermarkComparator
	) {
		this.catalogName = catalogName;
		this.effectiveStart = effectiveStart;
		this.effectiveEnd = effectiveEnd;
		Assert.isPremiseValid(
			bufferSize >= MIN_RING_BUFFER_CAPACITY,
			"Ring buffer capacity must be at least " + MIN_RING_BUFFER_CAPACITY +
				" because eviction reads the next slot as the new oldest element."
		);
		//noinspection unchecked
		this.workspace = (DATA[]) Array.newInstance(type, bufferSize);
		this.boundaryExtractor = boundaryExtractor;
		this.boundaryWatermarkComparator = boundaryWatermarkComparator;
		this.dataWatermarkComparator = dataWatermarkComparator;
		// initialize cached gauges
		recomputeGaugesLocked();
	}

	/**
	 * Sets the effective end boundary.
	 *
	 * @param effectiveEnd the boundary to set as the effective end; must not be null
	 */
	public void setEffectiveEnd(@Nonnull BOUNDARY effectiveEnd) {
		this.lock.lock();
		try {
			this.effectiveEnd = effectiveEnd;
			// changing watermark affects only availability gauge - present stays the same
			this.itemsAvailableTotal = computeItemsAvailableLocked();
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Adds a new data element to the ring buffer. If the buffer is full, the oldest element is removed
	 * to make space for the new one, and the effective start boundary is updated accordingly.
	 *
	 * This method is thread-safe as it acquires a lock before modifying the buffer.
	 *
	 * @param data the data element to add to the buffer, must not be null
	 */
	public void offer(@Nonnull DATA data) {
		this.lock.lock();
		try {
			// increment accepted items counter
			this.itemsAccepted++;
			this.endIndex++;
			// wrap around the ring buffer
			if (this.endIndex == this.workspace.length + 1) {
				this.endIndex = 1;
				this.wrappedAround = true;
			}
			// Store the new element before an eviction scans the retained slots for availability.
			this.workspace[this.endIndex - 1] = data;
			// if the ring buffer is full, remove the oldest element
			if (this.endIndex - 1 == this.startIndex && this.wrappedAround) {
				// remove the oldest element
				final int newStartIndex = (this.startIndex + 1) % this.workspace.length;
				final DATA startData = Objects.requireNonNull(this.workspace[newStartIndex]);
				this.effectiveStart = this.boundaryExtractor.apply(startData);
				this.effectiveStartExclusive = false;
				this.startIndex = newStartIndex;
				// update cached gauges
				recomputeGaugesLocked();
			} else {
				this.itemsPresentTotal = computeItemsPresentLocked();
				// Entries are ordered by boundary, so the new element is visible only when every retained one is:
				// availability then equals presence, and otherwise stays as it was - no slot scan is needed.
				if (this.dataWatermarkComparator.applyAsInt(data, this.effectiveEnd) <= 0) {
					this.itemsAvailableTotal = this.itemsPresentTotal;
				}
			}
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Copies data elements from the ring buffer to the target queue, starting from the specified watermark position.
	 * Only data elements with boundaries less than or equal to the effective end boundary are copied.
	 *
	 * This method is thread-safe as it acquires a lock before reading from the buffer.
	 *
	 * @param watermark the watermark indicating where to start copying from, must not be null
	 * @param data the target queue to copy data elements to, must not be null
	 * @return last data element that was copied to the target queue, or empty if nothing was copied
	 * @throws OutsideScopeException if the watermark is outside the scope of data currently in the buffer
	 */
	@Nonnull
	public Optional<DATA> copyTo(
		@Nonnull BOUNDARY watermark,
		@Nonnull Queue<DATA> data
	) throws OutsideScopeException {
		this.lock.lock();
		try {
			// throw exception if the watermark is outside the covered scope
			if (isOutsideScope(watermark)) {
				throw new OutsideScopeException(this.effectiveStart);
			}
			if (this.startIndex >= this.endIndex && this.wrappedAround) {
				// The buffer has wrapped around, so we need to search in two segments
				final InsertionPosition headIndex = ArrayUtils.computeInsertPositionOfObjInOrderedArray(watermark, this.workspace, this.startIndex, this.workspace.length, this.dataWatermarkComparator);
				if (headIndex.alreadyPresent() || headIndex.position() < this.workspace.length) {
					// Found in the first segment, copy from there to the end, then from start to endIndex
					final Optional<DATA> tailResult = copyTo(headIndex.position(), this.workspace.length, data);
					return copyTo(0, this.endIndex, data).or(() -> tailResult);
				} else  {
					// Not found in the first segment, try the second segment
					final InsertionPosition tailIndex = ArrayUtils.computeInsertPositionOfObjInOrderedArray(watermark, this.workspace, 0, this.endIndex, this.dataWatermarkComparator);
					if (tailIndex.alreadyPresent() || tailIndex.position() < this.endIndex) {
						return copyTo(tailIndex.position(), this.endIndex, data);
					} else {
						return empty();
					}
				}
			} else if (this.startIndex < this.endIndex) {
				// The buffer hasn't wrapped around, so we can search in a single segment
				final InsertionPosition index = ArrayUtils.computeInsertPositionOfObjInOrderedArray(watermark, this.workspace, this.startIndex, this.endIndex, this.dataWatermarkComparator);
				if (index.alreadyPresent() || index.position() < this.endIndex) {
					return copyTo(index.position(), this.endIndex, data);
				} else {
					return empty();
				}
			} else {
				return empty();
			}
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Iterates over all data elements in the buffer that were added since the specified watermark (inclusive)
	 * and applies the provided consumer to each of them.
	 *
	 * @param watermark the watermark since which data elements should be processed
	 * @param dataConsumer the consumer that will process each data element
	 * @throws OutsideScopeException if the watermark is outside the scope of data currently in the buffer
	 */
	protected void forEachSince(
		@Nonnull BOUNDARY watermark,
		@Nonnull Consumer<DATA> dataConsumer
	) throws OutsideScopeException {
		this.lock.lock();
		try {
			// throw exception if the watermark is outside the covered scope
			final OutsideScopeException exceptionToThrow;
			if (isOutsideScope(watermark)) {
				exceptionToThrow = new OutsideScopeException(this.effectiveStart);
			} else {
				exceptionToThrow = null;
			}
			// now apply the data consumer
			if (this.startIndex >= this.endIndex && this.wrappedAround) {
				// The buffer has wrapped around, so we need to search in two segments
				final InsertionPosition headIndex = ArrayUtils.computeInsertPositionOfObjInOrderedArray(watermark, this.workspace, this.startIndex, this.workspace.length, this.dataWatermarkComparator);
				if (headIndex.alreadyPresent() || headIndex.position() < this.workspace.length) {
					// Found in the first segment, iterate from there to the end, then from start to endIndex
					forEach(headIndex.position(), this.workspace.length, dataConsumer);
					forEach(0, this.endIndex, dataConsumer);
				} else  {
					// Not found in the first segment, try the second segment
					final InsertionPosition tailIndex = ArrayUtils.computeInsertPositionOfObjInOrderedArray(watermark, this.workspace, 0, this.endIndex, this.dataWatermarkComparator);
					if (tailIndex.alreadyPresent() || tailIndex.position() < this.endIndex) {
						forEach(tailIndex.position(), this.endIndex, dataConsumer);
					}
				}
			} else if (this.startIndex < this.endIndex) {
				// The buffer hasn't wrapped around, so we can search in a single segment
				final InsertionPosition index = ArrayUtils.computeInsertPositionOfObjInOrderedArray(watermark, this.workspace, this.startIndex, this.endIndex, this.dataWatermarkComparator);
				if (index.alreadyPresent() || index.position() < this.endIndex) {
					forEach(index.position(), this.endIndex, dataConsumer);
				}
			}
			// throw exception if needed
			if (exceptionToThrow != null) {
				throw exceptionToThrow;
			}
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Checks whether a watermark precedes the buffer's coverage. The caller must hold the buffer lock.
	 *
	 * @param watermark the boundary from which the reader wants to start
	 * @return whether the watermark is outside the scope of the buffer
	 */
	private boolean isOutsideScope(@Nonnull BOUNDARY watermark) {
		final int comparison = this.boundaryWatermarkComparator.applyAsInt(this.effectiveStart, watermark);
		return comparison > 0 || (comparison == 0 && this.effectiveStartExclusive);
	}

	/**
	 * Clears all entries in the ring buffer up to (but not including) the specified boundary value.
	 * Entries with boundary values less than the specified boundary are set to null, and the
	 * starting index of the buffer is updated accordingly. If the buffer is wrapped around, it clears
	 * entries in two segments: first clearing from the start index to the end of the array, then
	 * clearing from the beginning of the array to the end index.
	 *
	 * Advances the effective start to the greater of its current value and the requested boundary, even if the
	 * first retained entry has a later boundary or no entries remain. Only a greater boundary makes the start
	 * inclusive again: a boundary equal to an exclusive start left by {@link #clearAll()} keeps it exclusive.
	 *
	 * This method acquires a lock to ensure thread safety during the operation.
	 *
	 * @param boundary the boundary value up to which entries in the buffer should be cleared
	 */
	public void clearAllUntil(@Nonnull BOUNDARY boundary) {
		this.lock.lock();
		try {
			if (this.startIndex >= this.endIndex && this.wrappedAround) {
				if (!clearSegmentUntil(this.startIndex, this.workspace.length, boundary)) {
					// we've cleared the entire tail, now we need to clear the head
					this.startIndex = 0;
					clearSegmentUntil(0, this.endIndex, boundary);
					this.wrappedAround = false;
				}
			} else if (this.startIndex < this.endIndex) {
				clearSegmentUntil(this.startIndex, this.endIndex, boundary);
				this.wrappedAround = false;
			}
			if (boundary.compareTo(this.effectiveStart) > 0) {
				// INVARIANT - the effective start never moves back. Everything between a lower boundary and the
				// current start has already been cleared, so lowering it would claim coverage of a range the buffer
				// holds nothing for, and a scan from inside that range would report it as empty instead of throwing
				// `OutsideScopeException`. Callers do pass lower boundaries: conflict keys are released down to the
				// lowest version a racy census reports, which can drop below an earlier release - and the conflict
				// check then skipped its write-ahead log fallback and missed a real conflict.
				this.effectiveStart = boundary;
				this.effectiveStartExclusive = false;
			}
			// indices and boundaries changed -> recompute gauges
			recomputeGaugesLocked();
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Clears all entries in the ring buffer with boundary values greater than or equal to the specified
	 * boundary. Matching entries are logically removed by adjusting the end index of the buffer. If
	 * the buffer is wrapped around, it processes entries in two segments: first from the start index
	 * to the end of the array (the oldest entries), then from the beginning of the array to the end
	 * index (the newest entries).
	 *
	 * Note: This method doesn't physically clear the buffer, it only adjusts the start and end indexes.
	 *
	 * When a full clear left an exclusive effective start at or after the boundary, that start belonged to the
	 * removed suffix: the effective start becomes the boundary itself, inclusive, so the retried entries are served
	 * from the buffer again while everything discarded below the boundary stays outside its scope.
	 *
	 * This method acquires a lock to ensure thread safety during the operation.
	 *
	 * @param boundary the boundary value at or after which entries in the buffer should be cleared
	 */
	public void clearAllAfter(@Nonnull BOUNDARY boundary) {
		this.lock.lock();
		try {
			if (this.startIndex >= this.endIndex && this.wrappedAround) {
				// Buffer has wrapped around, clear in two segments — the tail segment holds the oldest
				// entries, the head segment the newest ones
				final int tailCut = findFirstEntryAtOrAfter(this.startIndex, this.workspace.length, boundary);
				if (tailCut < this.workspace.length) {
					// removal starts in the tail segment — the entire (newer) head segment goes with it
					this.endIndex = tailCut;
					this.wrappedAround = false;
				} else {
					// the tail segment is fully retained — removal (if any) starts in the head segment
					this.endIndex = findFirstEntryAtOrAfter(0, this.endIndex, boundary);
				}
			} else if (this.startIndex < this.endIndex) {
				// Buffer hasn't wrapped around, clear in a single segment
				this.endIndex = findFirstEntryAtOrAfter(this.startIndex, this.endIndex, boundary);
				this.wrappedAround = false;
			}
			if (this.effectiveStartExclusive && boundary.compareTo(this.effectiveStart) <= 0) {
				// the entry a full clear discarded at the exclusive start belongs to the rolled back suffix, so its
				// position is offered again when the rolled back work is retried; everything discarded below the
				// rollback boundary stays outside the scope
				this.effectiveStart = boundary;
				this.effectiveStartExclusive = false;
			}
			// update cached gauges (even if nothing was cleared, indices may have been adjusted)
			recomputeGaugesLocked();
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Finds the index of the first entry in the specified segment whose boundary value is greater than
	 * or equal to the specified boundary — i.e. the position where removal must start when clearing all
	 * entries at or after the boundary. When every entry in the segment lies below the boundary,
	 * `toIndex` is returned, meaning there is nothing to remove in the segment. An absent boundary must
	 * resolve to its insertion point rather than a miss: treating it as a miss would discard entries
	 * below the boundary that are still valid.
	 *
	 * @param fromIndex the starting index of the segment to search (inclusive)
	 * @param toIndex the ending index of the segment to search (exclusive)
	 * @param boundary the boundary value threshold; entries at or above it are subject to removal
	 * @return the index of the first entry at or above the boundary, or `toIndex` when there is none
	 */
	private int findFirstEntryAtOrAfter(
		int fromIndex,
		int toIndex,
		@Nonnull BOUNDARY boundary
	) {
		final int result = ArrayUtils.binarySearch(
			this.workspace, boundary,
			fromIndex, toIndex,
			(data, b) -> this.boundaryExtractor.apply(data).compareTo(b)
		);
		// an exact match is the first entry to remove; otherwise the insertion point marks the cut
		return result >= 0 ? result : -result - 1;
	}

	/**
	 * Clears a segment of the ring buffer up to (but not including) the specified boundary value.
	 * This method iterates through the specified range of the workspace array and clears entries
	 * with boundary values less than the specified boundary.
	 *
	 * The start index moves to the first retained entry, or past the segment when the whole segment was cleared. The
	 * end index moves only when the whole segment was cleared and the segment ends at the end index, which leaves the
	 * buffer empty. The tail segment of a wrapped buffer ends at the array end instead, so clearing it whole keeps the
	 * head segment for the caller to clear next.
	 *
	 * @param fromIndex the starting index of the segment to clear (inclusive)
	 * @param toIndex the ending index of the segment to clear (exclusive)
	 * @param boundary the boundary value up to which entries should be cleared
	 * @return true if the clearing operation finished (reached an entry at or beyond the boundary),
	 *         false if the entire segment was cleared
	 */
	private boolean clearSegmentUntil(
		int fromIndex,
		int toIndex,
		@Nonnull BOUNDARY boundary
	) {
		for (int i = fromIndex; i < toIndex; i++) {
			if (this.workspace[i] != null && this.boundaryExtractor.apply(this.workspace[i]).compareTo(boundary) < 0) {
				this.workspace[i] = null;
			} else if (this.workspace[i] != null) {
				// we reached an entry at or beyond the specified boundary, finish
				this.startIndex = i;
				return true;
			}
		}
		this.startIndex = toIndex % this.workspace.length;
		// only a segment ending where the data ends leaves the buffer empty - the tail segment of a wrapped buffer
		// ends at the array end while the head segment still holds data up to `endIndex`, which must survive
		if (toIndex == this.endIndex) {
			this.endIndex = this.startIndex;
		}
		return false;
	}

	/**
	 * Clears all entries and resets the buffer indices. If the newest discarded entry reaches or exceeds
	 * the previous effective start, its boundary becomes the new exclusive start. Reads at or below that
	 * boundary must fall back to another source, even after new entries are offered.
	 */
	public void clearAll() {
		this.lock.lock();
		try {
			if (this.itemsPresentTotal > 0) {
				// A suffix trim can leave data only at the end of the array.
				final int newestIndex = this.endIndex == 0 ? this.workspace.length - 1 : this.endIndex - 1;
				final BOUNDARY newestBoundary = this.boundaryExtractor.apply(this.workspace[newestIndex]);
				if (newestBoundary.compareTo(this.effectiveStart) >= 0) {
					this.effectiveStart = newestBoundary;
					this.effectiveStartExclusive = true;
				}
			}
			Arrays.fill(this.workspace, null);
			this.startIndex = 0;
			this.endIndex = 0;
			this.wrappedAround = false;
			// reset gauges without scanning
			this.itemsPresentTotal = 0;
			this.itemsAvailableTotal = 0;
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Copies data elements from a specific range in the buffer to the target queue.
	 * Only data elements with boundaries less than or equal to the effective end boundary are copied.
	 * The copying stops if any of the following conditions are met:
	 *
	 * - A data element with a boundary greater than the effective end boundary is encountered
	 * - An empty slot is encountered
	 * - The target queue refuses to accept a data element (returns false from offer)
	 * - The end of the specified range is reached
	 * - The end of the workspace array is reached
	 *
	 * @param from the starting index in the buffer (inclusive)
	 * @param to the ending index in the buffer (exclusive)
	 * @param target the target queue to copy data elements to, must not be null
	 * @return last data element that was copied to the target queue, or empty if nothing was copied
	 */
	@Nonnull
	private Optional<DATA> copyTo(int from, int to, @Nonnull Queue<DATA> target) {
		boolean continueCopy = true;
		int index = from;
		DATA lastData = null;
		int copiedNow = 0;
		while (continueCopy) {
			final DATA currentData = this.workspace[index];
			// stop if we reach `to` index or if the data element boundary exceeds the effective end boundary
			final boolean shouldCopyData = index++ < to &&
				currentData != null &&
				this.boundaryExtractor.apply(currentData).compareTo(this.effectiveEnd) <= 0;
			// offer data to the target queue - an accepted element is the last one copied so far, also when the copy
			// ends with it at the last slot of the array and no further iteration runs
			if (shouldCopyData && target.offer(currentData)) {
				lastData = currentData;
				copiedNow++;
				continueCopy = index < this.workspace.length;
			} else {
				continueCopy = false;
			}
		}
		// update copied counter
		this.itemsCopied += copiedNow;
		return ofNullable(lastData);
	}

	/**
	 * Iterates over data elements from a specific range in the buffer and applies the consumer to each of them.
	 * Only data elements with boundaries less than or equal to the effective end boundary are processed.
	 * The iteration stops if any of the following conditions are met:
	 *
	 * - A data element with a boundary greater than the effective end boundary is encountered
	 * - An empty slot is encountered
	 * - The end of the specified range is reached
	 *
	 * The range is tested before every read, so an empty range reads nothing. Slots outside the range may still hold
	 * elements {@link #clearAllAfter(Comparable)} removed only by moving the end index - the emptied head of a wrapped
	 * buffer is such an empty range - and reporting one would present a rolled-back element as present.
	 *
	 * @param from the starting index in the buffer (inclusive)
	 * @param to the ending index in the buffer (exclusive), never greater than the workspace length
	 * @param dataConsumer the consumer that will process each data element, must not be null
	 */
	private void forEach(int from, int to, @Nonnull Consumer<DATA> dataConsumer) {
		int scannedNow = 0;
		for (int index = from; index < to; index++) {
			final DATA currentData = this.workspace[index];
			// stop at an empty slot or at the first data element beyond the effective end boundary
			if (currentData == null || this.boundaryExtractor.apply(currentData).compareTo(this.effectiveEnd) > 0) {
				break;
			}
			dataConsumer.accept(currentData);
			scannedNow++;
		}
		// update scanned counter
		this.itemsScanned += scannedNow;
	}


	/**
	 * Creates a statistics JFR event snapshot reflecting current metrics of this ring buffer and emits it.
	 */
	public void emitObservabilityEvents() {
		final int present = this.itemsPresentTotal;
		final int available = this.itemsAvailableTotal;
		new RingBufferStatisticsEvent(
			this.catalogName,
			this.getRingBufferType(),
			this.itemsAccepted,
			this.itemsCopied,
			this.itemsScanned,
			present,
			available
		).commit();
	}

	/**
	 * Returns the type of the ring buffer, typically represented as a string.
	 * This is an abstract method that must be implemented by subclasses to
	 * specify the specific type of the ring buffer being used.
	 *
	 * @return the type of the ring buffer as a non-null string
	 */
	@Nonnull
	protected abstract String getRingBufferType();

	/**
	 * Counts items within [from,to) that are not null and have boundary <= effectiveEnd.
	 */
	private int countAvailableInRange(int from, int to) {
		int count = 0;
		for (int i = from; i < to; i++) {
			final DATA data = this.workspace[i];
			if (data == null) {
				break;
			}
			if (this.boundaryExtractor.apply(data).compareTo(this.effectiveEnd) <= 0) {
				count++;
			} else {
				break;
			}
		}
		return count;
	}

	/**
	 * Recomputes cached gauges under the assumption the lock is already held.
	 */
	private void recomputeGaugesLocked() {
		this.itemsPresentTotal = computeItemsPresentLocked();
		this.itemsAvailableTotal = computeItemsAvailableLocked();
	}

	/**
	 * Computes the number of items present in a locked state, considering
	 * the indices and whether the buffer has wrapped around.
	 *
	 * The segments are told apart the same way the read paths tell them apart: a start index below the end index
	 * means a single segment, even when the buffer has wrapped around - a full buffer whose newest element sits in
	 * the last slot of the array starts at index 0 and ends at the array end with the wrap-around flag still set.
	 *
	 * @return the total number of items present: the difference between endIndex and startIndex when the data occupy
	 *         a single segment, the length of the workspace when a wrapped buffer is full, the sum of both segments
	 *         when the data wrap around the array end, and 0 when the buffer is empty
	 */
	private int computeItemsPresentLocked() {
		if (this.startIndex < this.endIndex) {
			return this.endIndex - this.startIndex;
		} else if (this.wrappedAround) {
			return (this.workspace.length - this.startIndex) + this.endIndex;
		} else {
			return 0;
		}
	}

	/**
	 * Computes the total number of items available in the locked section of the workspace.
	 * The calculation considers wrapping around scenarios based on start and end indexes.
	 *
	 * @return the total count of available items based on current indices and workspace state.
	 */
	private int computeItemsAvailableLocked() {
		int available = 0;
		if (this.startIndex >= this.endIndex && this.wrappedAround) {
			available += countAvailableInRange(this.startIndex, this.workspace.length);
			available += countAvailableInRange(0, this.endIndex);
		} else if (this.startIndex < this.endIndex) {
			available += countAvailableInRange(this.startIndex, this.endIndex);
		}
		return available;
	}

	/**
	 * Exception thrown when a requested operation operates outside the scope of the ring buffer.
	 *
	 * This exception is thrown by {@link #copyTo(Comparable, Queue)} and {@link #forEachSince(Comparable, Consumer)}
	 * when the requested watermark precedes the buffer's coverage - it lies before the effective start, or at an
	 * exclusive one - so the data from the watermark on may not all be in the buffer. Clients should handle this
	 * exception by requesting data from a different source, such as persistent storage or a write-ahead log.
	 */
	public static class OutsideScopeException extends Exception {
		/**
		 * Serial version UID for serialization.
		 */
		@Serial private static final long serialVersionUID = -7914519281407020017L;
		/**
		 * The effective start boundary of the buffer when the exception was thrown. It is exclusive when a full clear
		 * discarded the entry at it, which the exception does not record.
		 */
		private final Serializable effectiveStart;

		public OutsideScopeException(@Nonnull Serializable effectiveStart) {
			this.effectiveStart = effectiveStart;
		}

		/**
		 * Retrieves the effective start boundary of the buffer when the exception was thrown. The buffer covers the
		 * data after this boundary, and the data at it unless {@link #clearAll()} discarded the entry there - the
		 * exception does not say which.
		 *
		 * @param <BOUNDARY> the type of the boundary, which extends {@link Comparable}.
		 * @return the effective start boundary, cast to the specified type.
		 */
		@Nonnull
		public <BOUNDARY extends Comparable<BOUNDARY>> BOUNDARY getEffectiveStart() {
			//noinspection unchecked
			return (BOUNDARY) this.effectiveStart;
		}

	}

}
