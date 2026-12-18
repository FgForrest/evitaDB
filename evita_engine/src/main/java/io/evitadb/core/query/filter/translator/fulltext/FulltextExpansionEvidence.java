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

import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.core.query.filter.translator.fulltext.FulltextTermHeap.Entry;
import io.evitadb.core.query.filter.translator.fulltext.FulltextTermReach.Kind;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Evidence from one word expansion, independent of subsequent changes to the returned field views. One object
 * records one expansion; a second expansion with it fails.
 *
 * For every term a leg outputs, the inputs whose walks reached it in the leg's own class are listed, each with the
 * smallest distance recorded from it. Every input reaching the term at its final distance is listed; one reaching
 * it only at a worse distance can be missing when a field-heap eviction erased that reach. Cross-class reaches
 * appear where an exclusion guard saw them. Cap losers carry no reaches in the leg they lost.
 *
 * A bounded leg counts distinct stems offered across all its field heaps. The dropped count is the offered
 * count less the selected count, including stems rejected or evicted in a single field. The temporary set is
 * released at the end of each leg.
 */
@NotThreadSafe
final class FulltextExpansionEvidence {
	/** Order of a term's frozen reaches: distance, then walk kind, then input position. */
	private static final Comparator<FulltextTermReach> REACH_ORDER = Comparator
		.comparingInt(FulltextTermReach::distance)
		.thenComparing(FulltextTermReach::kind)
		.thenComparingInt(FulltextTermReach::input);

	/** Kept and dropped counts of every leg that ran, absent for a skipped leg. */
	@Nonnull private final Map<FulltextTermExactness, LegCounts> counts = CollectionUtils.createHashMap(3);
	/** Reaches of every stem a leg selected, mutable until `finish()` sorts and freezes them. */
	@Nonnull private final Map<String, List<FulltextTermReach>> selected = CollectionUtils.createHashMap(16);
	/** Reaches of the current occupant of each field-heap slot in the running leg, cleared when the leg ends. */
	@Nonnull private final Map<Entry, SlotReaches> slots = new IdentityHashMap<>();
	/** Distinct immutable stems offered during a bounded leg, null before its first offer and after it ends. */
	@Nullable private Set<String> offeredStems;
	/** Set by `begin()`, so the object records a single expansion. */
	private boolean used;

	/** Creates evidence for a single call to expansion. */
	FulltextExpansionEvidence() { }

	/** Claims this object before any work is recorded. */
	void begin() {
		Assert.isPremiseValid(!this.used, "Fulltext expansion evidence can only be used once.");
		this.used = true;
	}

	/**
	 * Reports whether the leg ran, including empty legs.
	 * @param leg matching class of the leg
	 * @return whether the leg ran
	 */
	boolean ran(@Nonnull FulltextTermExactness leg) {
		return this.counts.containsKey(leg);
	}

	/**
	 * Reports how many stems the leg selected.
	 * @param leg matching class of the leg
	 * @return selected stem count, or zero when the leg did not run
	 */
	int kept(@Nonnull FulltextTermExactness leg) {
		final LegCounts count = this.counts.get(leg);
		return count == null ? 0 : count.kept();
	}

	/**
	 * Reports how many distinct offered stems the leg did not select.
	 * @param leg matching class of the leg
	 * @return offered stem count less selected stem count, or zero when the leg did not run
	 */
	int droppedStems(@Nonnull FulltextTermExactness leg) {
		final LegCounts count = this.counts.get(leg);
		return count == null ? 0 : count.dropped();
	}

	/**
	 * Reads reaches of a selected stem, including any hits excluded by later legs. Valid once the expansion has
	 * returned: until then the lists are neither sorted nor frozen.
	 * @param term stem selected by any leg
	 * @return unmodifiable reaches in distance, kind and input order, empty for an unselected stem
	 */
	@Nonnull
	List<FulltextTermReach> reaches(@Nonnull String term) {
		return this.selected.getOrDefault(term, List.of());
	}

	/**
	 * Associates one or more coalesced inputs with an already selected stem.
	 * @param term immutable selected stem
	 * @param reaches inputs reaching the stem in the same walk
	 */
	void attachSelected(@Nonnull String term, @Nonnull List<FulltextTermReach> reaches) {
		final List<FulltextTermReach> collected = this.selected.computeIfAbsent(term, ignored -> new ArrayList<>());
		for (final FulltextTermReach reach : reaches) {
			merge(collected, reach);
		}
	}

	/**
	 * Records a hit against the slot that holds it, discarding the previous occupant's reaches on reuse.
	 * @param entry retained slot, or null if the offer lost
	 * @param reaches inputs reaching the stem in the same walk
	 */
	void attachSlot(@Nullable Entry entry, @Nonnull List<FulltextTermReach> reaches) {
		if (entry == null) {
			return;
		}
		SlotReaches slot = this.slots.get(entry);
		if (slot == null || !slot.term().equals(entry.term())) {
			slot = new SlotReaches(entry.term(), new ArrayList<>());
			this.slots.put(entry, slot);
		}
		for (final FulltextTermReach reach : reaches) {
			merge(slot.reaches(), reach);
		}
	}

	/**
	 * Merges a field survivor's reaches into the evidence of a globally selected stem.
	 * @param entry field survivor for a selected stem
	 */
	void select(@Nonnull Entry entry) {
		final SlotReaches slot = this.slots.get(entry);
		Assert.isPremiseValid(slot != null && slot.term().equals(entry.term()), "Missing fulltext survivor evidence.");
		attachSelected(entry.term(), slot.reaches());
	}

	/**
	 * Counts a stem offered to a bounded leg. Cursor characters are borrowed only for this call.
	 * @param stem offered stem
	 */
	void offerStem(@Nonnull CharSequence stem) {
		if (this.offeredStems == null) {
			this.offeredStems = CollectionUtils.createHashSet(16);
		}
		this.offeredStems.add(stem.toString());
	}

	/**
	 * Saves a leg's counts and releases its temporary state.
	 * @param leg matching class of the leg
	 * @param kept selected stems
	 */
	void finishLeg(@Nonnull FulltextTermExactness leg, int kept) {
		final int dropped = leg == FulltextTermExactness.EXACT ? 0 :
			(this.offeredStems == null ? 0 : this.offeredStems.size()) - kept;
		Assert.isPremiseValid(dropped >= 0, "A fulltext leg selected more stems than it was offered.");
		this.counts.put(leg, new LegCounts(kept, dropped));
		this.offeredStems = null;
		this.slots.clear();
	}

	/** Sorts and freezes all reaches once the later exclusion guards have run. */
	void finish() {
		this.selected.replaceAll((term, reaches) -> {
			reaches.sort(REACH_ORDER);
			return List.copyOf(reaches);
		});
	}

	/**
	 * Keeps the smallest distance per kind and input.
	 * @param collected reaches of the stem so far
	 * @param reach hit to merge
	 */
	private static void merge(@Nonnull List<FulltextTermReach> collected, @Nonnull FulltextTermReach reach) {
		for (int i = 0; i < collected.size(); i++) {
			final FulltextTermReach previous = collected.get(i);
			if (previous.kind() == reach.kind() && previous.input() == reach.input()) {
				if (reach.distance() < previous.distance()) {
					collected.set(i, reach);
				}
				return;
			}
		}
		collected.add(reach);
	}

	/**
	 * Stores reaches for the current occupant of a heap slot during selection.
	 * @param term current slot occupant
	 * @param reaches reaches of that stem so far
	 */
	private record SlotReaches(@Nonnull String term, @Nonnull List<FulltextTermReach> reaches) { }

	/**
	 * Stores the counts from a leg that ran.
	 * @param kept selected stem count
	 * @param dropped distinct offered stems less the selected count
	 */
	private record LegCounts(int kept, int dropped) { }
}
