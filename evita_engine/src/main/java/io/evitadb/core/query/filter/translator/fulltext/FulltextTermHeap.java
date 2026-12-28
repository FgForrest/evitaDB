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

package io.evitadb.core.query.filter.translator.fulltext;

import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.util.Objects;

/**
 * A field's bounded, worst-first term collector. Entries and their borrowed views may change on the next offer;
 * callers enumerate the heap only between scans. Distance, descending frequency and term define the order.
 * Repeated offers of a retained stem keep its smallest distance and preserve its field views and frequency.
 */
@NotThreadSafe
final class FulltextTermHeap {
	/** Retained entries, with the worst at the root. */
	@Nonnull private final Entry[] heap;
	/** Occupied heap slots. */
	private int size;

	/**
	 * Creates a bounded field collector.
	 * @param capacity maximum retained entries, at least one
	 */
	FulltextTermHeap(int capacity) {
		Assert.isPremiseValid(capacity > 0, "A fulltext term collector needs positive capacity.");
		this.heap = new Entry[capacity];
	}

	/**
	 * Returns the occupied slot count.
	 * @return retained entries, bounded by the constructor capacity
	 */
	int size() {
		return this.size;
	}

	/**
	 * Returns a borrowed entry in heap order, valid until the next offer.
	 * @param index occupied heap slot
	 * @return the current entry at that slot
	 */
	@Nonnull
	Entry get(int index) {
		return this.heap[Objects.checkIndex(index, this.size)];
	}

	/**
	 * Keeps a competitive hit, reusing the worst slot on replacement. A repeated offer of a retained stem only
	 * lowers its distance, in place, and restores the order; its field views and frequency stay.
	 * @param term dictionary stem
	 * @param postings borrowed posting view
	 * @param impacts aligned borrowed impacts
	 * @param distance classified edit distance
	 * @param frequency document frequency in this field
	 * @return the holding entry, even when a repeated offer left it unchanged, or null when the hit is noncompetitive;
	 *         the entry is borrowed: a later offer can reuse its slot for another stem, so a caller that keeps it
	 *         must check its `term()`
	 */
	@Nullable
	Entry offer(@Nonnull String term, @Nonnull Bitmap postings, @Nonnull ImpactView impacts,
		int distance, int frequency) {
		final int hash = term.hashCode();
		// Only retained slots are scanned: cached hashes avoid equals for almost every nonduplicate.
		for (int i = 0; i < this.size; i++) {
			final Entry existing = this.heap[i];
			if (existing.termHash == hash && existing.term.equals(term)) {
				if (distance < existing.distance) {
					existing.distance = distance;
					siftDown(i);
				}
				return existing;
			}
		}
		if (this.size < this.heap.length) {
			final Entry entry = new Entry(term, postings, impacts, distance, frequency);
			this.heap[this.size] = entry;
			siftUp(this.size++);
			return entry;
		} else {
			final Entry worst = this.heap[0];
			if (compare(distance, frequency, term, worst.distance, worst.frequency, worst.term) >= 0) {
				return null;
			}
			worst.term = term;
			worst.termHash = hash;
			worst.postings = postings;
			worst.impacts = impacts;
			worst.distance = distance;
			worst.frequency = frequency;
			siftDown(0);
			return worst;
		}
	}

	/**
	 * Tests a borrowed lane term before freezing characters or acquiring posting/impact views. A retained term
	 * needs another offer only when its distance improves: its field views and frequency do not depend on the
	 * variant or surface form that reached it.
	 * @param term decoded borrowed stem
	 * @param hash String-compatible hash already computed for the exclusion probe
	 * @param distance classified edit distance
	 * @param frequency current field's document frequency
	 * @return true when a subsequent offer would retain a new entry, replace the worst, or improve a distance
	 */
	boolean canOffer(@Nonnull CharSequence term, int hash, int distance, int frequency) {
		if (this.size == this.heap.length) {
			// A smaller distance for a retained stem always beats the worst slot, even before checking its name.
			final Entry worst = this.heap[0];
			if (distance > worst.distance || distance == worst.distance && (frequency < worst.frequency ||
				frequency == worst.frequency && CharSequence.compare(term, worst.term) >= 0)) {
				return false;
			}
		}
		final Entry existing = find(term, hash);
		return existing == null || distance < existing.distance;
	}

	/**
	 * Finds a retained stem without freezing its characters or changing heap order.
	 * @param term borrowed stem to look up
	 * @param hash String-compatible hash of the borrowed stem
	 * @return holding entry, borrowed until the next offer, or null if the stem is absent
	 */
	@Nullable
	Entry find(@Nonnull CharSequence term, int hash) {
		for (int i = 0; i < this.size; i++) {
			final Entry entry = this.heap[i];
			if (entry.termHash == hash && CharSequence.compare(term, entry.term) == 0) {
				return entry;
			}
		}
		return null;
	}

	/**
	 * Compares a hit without allocating an entry for it.
	 * @param leftDistance first distance
	 * @param leftFrequency first frequency
	 * @param leftTerm first stem
	 * @param rightDistance second distance
	 * @param rightFrequency second frequency
	 * @param rightTerm second stem
	 * @return negative when the first hit ranks better
	 */
	static int compare(int leftDistance, int leftFrequency, @Nonnull String leftTerm,
		int rightDistance, int rightFrequency, @Nonnull String rightTerm) {
		final int distance = Integer.compare(leftDistance, rightDistance);
		if (distance != 0) {
			return distance;
		}
		final int frequency = Integer.compare(rightFrequency, leftFrequency);
		return frequency == 0 ? leftTerm.compareTo(rightTerm) : frequency;
	}

	/**
	 * Restores worst-first order after appending an entry.
	 * @param start inserted slot
	 */
	private void siftUp(int start) {
		int position = start;
		while (position > 0) {
			final int parent = (position - 1) >>> 1;
			if (compareEntries(this.heap[position], this.heap[parent]) <= 0) {
				break;
			}
			swap(position, parent);
			position = parent;
		}
	}

	/**
	 * Restores worst-first order after improving a retained distance or replacing the root.
	 * @param start changed slot
	 */
	private void siftDown(int start) {
		int position = start;
		while (2 * position + 1 < this.size) {
			final int left = 2 * position + 1;
			final int child = left + 1 < this.size && compareEntries(this.heap[left + 1], this.heap[left]) > 0
				? left + 1 : left;
			if (compareEntries(this.heap[position], this.heap[child]) >= 0) {
				break;
			}
			swap(position, child);
			position = child;
		}
	}

	/**
	 * Exchanges occupied slots.
	 * @param left first slot
	 * @param right second slot
	 */
	private void swap(int left, int right) {
		final Entry saved = this.heap[left];
		this.heap[left] = this.heap[right];
		this.heap[right] = saved;
	}

	/**
	 * Compares retained entries in the same order as incoming hits.
	 * @param left first entry
	 * @param right second entry
	 * @return negative when the first entry ranks better
	 */
	private static int compareEntries(@Nonnull Entry left, @Nonnull Entry right) {
		return compare(left.distance, left.frequency, left.term, right.distance, right.frequency, right.term);
	}

	/** Mutable retained slot; its payload is borrowed from the dictionary. */
	@NotThreadSafe
	static final class Entry {
		/** Stem occupying the slot. */
		@Nonnull private String term;
		/** Its posting view. */
		@Nonnull private Bitmap postings;
		/** Its aligned impacts. */
		@Nonnull private ImpactView impacts;
		/** Its smallest classified edit distance. */
		private int distance;
		/** Its field document frequency. */
		private int frequency;
		/** Cached hash of the current stem for allocation-free duplicate detection. */
		private int termHash;

		/**
		 * Starts one retained slot.
		 * @param term dictionary stem
		 * @param postings borrowed postings
		 * @param impacts aligned impacts
		 * @param distance classified edit distance
		 * @param frequency field frequency
		 */
		private Entry(@Nonnull String term, @Nonnull Bitmap postings, @Nonnull ImpactView impacts,
			int distance, int frequency) {
			this.term = term;
			this.termHash = term.hashCode();
			this.postings = postings;
			this.impacts = impacts;
			this.distance = distance;
			this.frequency = frequency;
		}

		/**
		 * Returns the current stem in this retained slot.
		 * @return current stem in this retained slot
		 */
		@Nonnull
		String term() {
			return this.term;
		}

		/**
		 * Returns the borrowed posting view of the current stem.
		 * @return borrowed posting view of the current stem
		 */
		@Nonnull
		Bitmap postings() {
			return this.postings;
		}

		/**
		 * Returns the aligned borrowed impacts of the current stem.
		 * @return aligned borrowed impacts of the current stem
		 */
		@Nonnull
		ImpactView impacts() {
			return this.impacts;
		}

		/**
		 * Returns the smallest classified edit distance of the current stem.
		 * @return smallest classified edit distance of the current stem
		 */
		int distance() {
			return this.distance;
		}

		/**
		 * Returns the field document frequency of the current stem.
		 * @return field document frequency of the current stem
		 */
		int frequency() {
			return this.frequency;
		}
	}
}
