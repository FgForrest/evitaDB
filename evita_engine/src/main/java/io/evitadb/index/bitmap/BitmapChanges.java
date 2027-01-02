/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.index.bitmap;

import io.evitadb.core.transaction.memory.Snapshotable;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;

/**
 * Collects insertions and removals recorded against a {@link TransactionalBitmap} during a transaction.
 * Reads merge the diff with the immutable baseline on demand. Only persistence and commit request run optimization.
 * Both share the result until the next effective change.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@NotThreadSafe
public class BitmapChanges implements Snapshotable<BitmapChanges.BitmapChangesMemento> {
	/**
	 * Unmodifiable underlying bitmap.
	 */
	private final PersistentRoaringBitmap originalBitmap;
	/**
	 * PersistentRoaringBitmap of record ids added to the bitmap.
	 */
	private final PersistentRoaringBitmap insertions = new PersistentRoaringBitmap();
	/**
	 * PersistentRoaringBitmap of record ids removed from the bitmap.
	 */
	private final PersistentRoaringBitmap removals = new PersistentRoaringBitmap();
	/**
	 * Temporary intermediate result of the last {@link #getMergedBitmap()} operation. Nullified immediately with next
	 * change.
	 */
	@Nullable private volatile PersistentRoaringBitmap memoizedMergedBitmap;
	/**
	 * Whether the current memo has already been prepared for persistence. Ignored when the memo is null.
	 */
	private boolean preparedForCommit;

	/**
	 * Creates a new diff layer over the given immutable baseline bitmap.
	 *
	 * @param original the immutable baseline bitmap
	 */
	BitmapChanges(@Nonnull PersistentRoaringBitmap original) {
		this.originalBitmap = original;
	}

	/**
	 * Returns true if bitmap with applied changes is empty.
	 */
	public boolean isEmpty() {
		if (!this.insertions.isEmpty()) {
			return false;
		}
		if (this.originalBitmap.isEmpty()) {
			return true;
		}
		return PersistentRoaringBitmap.andNotCardinality(this.originalBitmap, this.removals) == 0;
	}

	/**
	 * Returns the greatest record id at or below `fromValue` in signed order, or
	 * {@link RoaringBitmapBackedBitmap#NO_PREVIOUS_VALUE} when none exists — answered from the diff layer rather than
	 * from {@link #getMergedBitmap()}. This distinction is load-bearing on the write path: the memoized merge is
	 * nullified by EVERY modification, so answering through it would re-merge the whole bucket once per write, making
	 * the cost proportional to the bucket size exactly on the low-cardinality attributes where buckets are largest.
	 *
	 * Each probe takes the better of the baseline and the insertions, then steps below any id the transaction has
	 * removed. The loop therefore runs at most once per removed id, i.e. it is bounded by the size of the diff layer
	 * and never by the size of the bucket.
	 *
	 * @param fromValue inclusive upper bound in signed order
	 * @return the greatest signed value at or below `fromValue`, or {@link RoaringBitmapBackedBitmap#NO_PREVIOUS_VALUE}
	 */
	long signedPreviousValue(int fromValue) {
		int bound = fromValue;
		while (true) {
			final long fromOriginal = RoaringBitmapBackedBitmap.signedPreviousValue(this.originalBitmap, bound);
			final long fromInsertions = RoaringBitmapBackedBitmap.signedPreviousValue(this.insertions, bound);
			// both are either NO_PREVIOUS_VALUE (Long.MIN_VALUE) or a sign-extended record id, so the signed maximum
			// picks the closer candidate and propagates "nothing found" unchanged
			final long candidate = Math.max(fromOriginal, fromInsertions);
			if (candidate == RoaringBitmapBackedBitmap.NO_PREVIOUS_VALUE) {
				return RoaringBitmapBackedBitmap.NO_PREVIOUS_VALUE;
			}
			final int candidateId = (int) candidate;
			if (!this.removals.contains(candidateId)) {
				return candidateId;
			}
			if (candidateId == Integer.MIN_VALUE) {
				// the candidate was removed and nothing can sort below it
				return RoaringBitmapBackedBitmap.NO_PREVIOUS_VALUE;
			}
			bound = candidateId - 1;
		}
	}

	/**
	 * Returns true if passed recordId is part of the modified delegate bitmap. I.e. whether it was newly inserted or
	 * contained in the original bitmap and not removed so far.
	 */
	boolean contains(int recordId) {
		final boolean originalContainsRecord = this.originalBitmap.contains(recordId);
		if (originalContainsRecord) {
			return !this.removals.contains(recordId);
		} else {
			return this.insertions.contains(recordId);
		}
	}

	/**
	 * Adds new recordId to the bitmap (only when not already present).
	 * This operation also nullifies previous record id removal (if any).
	 */
	boolean addRecordId(int recordId) {
		// remove removal order for the record id if exists
		final boolean removalRemoved = this.removals.checkedRemove(recordId);
		// add insertion order for the record id
		final boolean inserted = !this.originalBitmap.contains(recordId) && this.insertions.checkedAdd(recordId);
		if (inserted || removalRemoved) {
			// nullify memoized result that becomes obsolete by this operation
			this.memoizedMergedBitmap = null;
			return true;
		} else {
			return false;
		}
	}

	/**
	 * Removes recordId from the bitmap (only when present).
	 * This operation also nullifies previous record id insertion (if any).
	 */
	boolean removeRecordId(int recordId) {
		final boolean addedRemovalOrder = this.originalBitmap.contains(recordId) && this.removals.checkedAdd(recordId);
		final boolean removedInsertionOrder = this.insertions.checkedRemove(recordId);
		if (addedRemovalOrder || removedInsertionOrder) {
			// nullify memoized result that becomes obsolete by this operation
			this.memoizedMergedBitmap = null;
			return true;
		} else {
			return false;
		}
	}

	/**
	 * @return the read-only transaction view, without scanning every container for runs on intermediate reads
	 */
	@Nonnull
	PersistentRoaringBitmap getMergedBitmap() {
		return getMergedBitmap(false);
	}

	/**
	 * The trunk flushes dirty pages before it merges their indexes into the new catalog version. Prepare the
	 * bitmap on whichever path reaches it first and reuse it on the other.
	 *
	 * @return the read-only bitmap for persistence and commit, or the unchanged baseline for an empty diff
	 */
	@Nonnull
	PersistentRoaringBitmap getBitmapForCommit() {
		return getMergedBitmap(true);
	}

	/**
	 * @param forCommit whether to prepare the final representation before returning the result
	 * @return the baseline with insertions and removals applied
	 */
	@Nonnull
	private PersistentRoaringBitmap getMergedBitmap(boolean forCommit) {
		if (this.insertions.isEmpty() && this.removals.isEmpty()) {
			return this.originalBitmap;
		}
		final PersistentRoaringBitmap cached = this.memoizedMergedBitmap;
		if (cached != null && (!forCommit || this.preparedForCommit)) {
			return cached;
		}
		final PersistentRoaringBitmap merged = cached == null ?
			PersistentRoaringBitmap.andNot(
				PersistentRoaringBitmap.or(this.originalBitmap, this.insertions),
				this.removals
			) : cached;
		final PersistentRoaringBitmap result;
		if (forCommit && needsRunCheck(merged)) {
			// A reader may still hold the previous view or an iterator over it. Only a fresh merge is private.
			result = cached == null ? merged : merged.clone();
			result.runOptimize();
		} else {
			result = merged;
		}
		this.preparedForCommit = forCommit;
		this.memoizedMergedBitmap = result;
		return result;
	}

	/**
	 * A single run costs six bytes, so converting up to three two-byte array entries cannot save space.
	 * An existing run may still need converting back after removals. Check cardinality only for a single
	 * container so the guard never adds a second walk over a large bitmap.
	 *
	 * @param bitmap merged transaction view
	 * @return whether the encoding could benefit from a run optimization pass
	 */
	private static boolean needsRunCheck(@Nonnull PersistentRoaringBitmap bitmap) {
		return !bitmap.isEmpty() && (
			bitmap.getContainerCount() > 1 || bitmap.getCardinality() > 3 || bitmap.hasRunCompression()
		);
	}

	/**
	 * Computes length of the bitmap with all requested changes applied.
	 */
	int getMergedLength() {
		// correct because insertions never overlap with originalBitmap (enforced by addRecordId)
		return this.originalBitmap.getCardinality()
			- this.removals.getCardinality()
			+ this.insertions.getCardinality();
	}

	/**
	 * Captures the current diff state ({@link #insertions} and {@link #removals}) into a memento. The two delta
	 * bitmaps are deep-cloned so a later {@link #addRecordId(int)} / {@link #removeRecordId(int)} cannot mutate the
	 * captured state (memento-independence invariant). The immutable {@link #originalBitmap} baseline is the shared
	 * MVCC snapshot and is therefore deliberately not captured, and {@link #memoizedMergedBitmap} is a derived cache
	 * reconstructible from the deltas, so it is not captured either.
	 *
	 * @return a memento holding independent clones of the current insertions and removals deltas
	 */
	@Nonnull
	@Override
	public BitmapChangesMemento snapshot() {
		// clone() is the established deep-copy primitive for PersistentRoaringBitmap in this codebase
		return new BitmapChangesMemento(this.insertions.clone(), this.removals.clone());
	}

	/**
	 * Resets this diff layer back to the state captured by the given memento, discarding any insertions / removals
	 * recorded since the snapshot. Because {@link #insertions} and {@link #removals} are final, their contents are
	 * cleared and refilled in place from the memento (copying out of the memento, so the same memento may be restored
	 * repeatedly). The shared immutable {@link #originalBitmap} baseline is never touched, and the derived
	 * {@link #memoizedMergedBitmap} cache is nulled so it is recomputed lazily and never reflects post-snapshot state.
	 *
	 * @param memento a memento previously produced by {@link #snapshot()} on this same layer
	 */
	@Override
	public void restore(@Nonnull BitmapChangesMemento memento) {
		this.insertions.clear();
		this.insertions.or(memento.insertions());
		this.removals.clear();
		this.removals.or(memento.removals());
		// invalidate the derived cache so the merged bitmap is recomputed from the restored deltas
		this.memoizedMergedBitmap = null;
	}

	/**
	 * Immutable carrier of a {@link BitmapChanges} diff snapshot. Holds independent deep clones of the per-transaction
	 * insertions and removals deltas captured at {@link #snapshot()} time. It intentionally does not carry the
	 * immutable {@code originalBitmap} baseline (shared MVCC state) nor the derived {@code memoizedMergedBitmap} cache.
	 *
	 * @param insertions deep clone of the record ids added this transaction (disjoint from baseline and removals)
	 * @param removals   deep clone of the record ids removed this transaction (subset of baseline, disjoint from
	 *                   insertions)
	 */
	public record BitmapChangesMemento(
		@Nonnull PersistentRoaringBitmap insertions,
		@Nonnull PersistentRoaringBitmap removals
	) {
	}

}
