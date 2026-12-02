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

import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPostingsBudget.PreparedTerm;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.util.ArrayList;
import java.util.List;

/**
 * One budget pass's decisions in input position order. The evidence owns its list and never aliases the input
 * or output arrays. Lifted preparations are staged by position until the whole stem's fate is known. One object
 * records one pass; a second pass with it fails. The accessors describe the pass once it has returned.
 */
@NotThreadSafe
final class FulltextBudgetEvidence {
	/** Work unit in which a pass prices views, reserves exact work and compares it with the limit. */
	enum Unit {
		/** Summed postings of the field views, the unit of a pass without lifting. */
		POSTINGS,
		/**
		 * Target postings plus the owner postings they fan out to for a lifted view; a view of an own group costs
		 * its posting count.
		 */
		TARGET_AND_OWNER_POSTINGS
	}

	/** Reason the pass stopped admitting inexact stems, if it stopped. */
	enum Stop {
		/** Every inexact stem the pass priced fit the limit. */
		WITHIN_LIMIT,
		/** An inexact stem exceeded the remaining limit and was cut together with every later inexact stem. */
		LIMIT_REACHED,
		/** The exact reservation alone exceeded the limit, so no inexact stem was admitted. */
		RESERVATION_OVER_LIMIT
	}

	/**
	 * Position of the first cut stem in the pass input.
	 * @param word compacted word index
	 * @param batch raw batch index within the word
	 * @param fromView inclusive starting field view
	 * @param toView exclusive ending field view
	 */
	record StemRange(int word, int batch, int fromView, int toView) { }

	/**
	 * Decision for one input field view. Dividing the batch by the word's part count gives its group. The remainder
	 * gives its part.
	 * @param word compacted word index in the pass
	 * @param batch raw batch index within the word
	 * @param view field view index within the input batch
	 * @param input input term at that exact position
	 * @param prepared returned preparation, even if discarded, or null without a successful preparation
	 * @param outputIndex index in the returned batch, or -1 if cut
	 * @param priced whether the pass summed this view’s postings or tried to prepare the view
	 * @param cost postings charged for a retained view or work priced for a successful preparation that fit its
	 *             remaining allowance, including when a later view causes the whole stem to be cut
	 * @param lift lift attempt, or null for own views and views never handed to a lifter
	 */
	record View(
		int word, int batch, int view, @Nonnull ExpandedTerm input, @Nullable ExpandedTerm prepared,
		int outputIndex, boolean priced, long cost, @Nullable FulltextLiftAttempt lift
	) { }

	/** Work unit of the pass, null until `begin()`, which uses it to refuse a second pass. */
	@Nullable private Unit unit;
	/** Allowance handed to the pass. */
	private long limit;
	/** Work of the exact views, reserved before any inexact decision. */
	private long reserved;
	/** Why the pass stopped admitting inexact stems. */
	@Nonnull private Stop stop = Stop.WITHIN_LIMIT;
	/** First stem the pass cut, null while none was cut. */
	@Nullable private StemRange firstCut;
	/** Decisions of every input field view, appended stem by stem in input order. */
	@Nonnull private final List<View> views = new ArrayList<>();
	/** Lifted-pass preparations by word, batch and view, released by `finish()`; null in the postings unit. */
	@Nullable private Preparation[][][] staged;

	/** Creates evidence for one budget pass. */
	FulltextBudgetEvidence() { }

	/**
	 * Claims this object before preparing or retaining views.
	 * @param unit work unit of this budget
	 * @param limit allowance supplied to the pass
	 * @param words input shape, used only to size the lifted preparation staging
	 */
	void begin(@Nonnull Unit unit, long limit, @Nonnull ExpandedTerm[][][] words) {
		Assert.isPremiseValid(this.unit == null, "Fulltext budget evidence can only be used once.");
		this.unit = unit;
		this.limit = limit;
		if (unit == Unit.TARGET_AND_OWNER_POSTINGS) {
			this.staged = new Preparation[words.length][][];
			for (int w = 0; w < words.length; w++) {
				this.staged[w] = new Preparation[words[w].length][];
				for (int b = 0; b < words[w].length; b++) {
					this.staged[w][b] = new Preparation[words[w][b].length];
				}
			}
		}
	}

	/**
	 * Records the exact reservation before the first inexact decision.
	 * @param reserved exact cost, possibly above the allowance
	 */
	void reserve(long reserved) {
		this.reserved = reserved;
		if (reserved > this.limit) {
			this.stop = Stop.RESERVATION_OVER_LIMIT;
		}
	}

	/**
	 * Stages a preparation at the input position where it was attempted.
	 * @param word compacted word index
	 * @param batch raw batch index
	 * @param view input field view index
	 * @param prepared term returned by preparation, or null on refusal
	 * @param cost cost accepted for this view, or zero when refused or unaffordable
	 * @param lift attempt for a lifted view, or null for an own view
	 */
	void stage(
		int word, int batch, int view, @Nullable PreparedTerm prepared, long cost, @Nullable FulltextLiftAttempt lift
	) {
		this.staged[word][batch][view] = new Preparation(prepared == null ? null : prepared.term(), cost, lift);
	}

	/**
	 * Records the whole stem's decision and every field view in its input order.
	 * @param word compacted word index
	 * @param batch raw batch index
	 * @param input input field views of the batch
	 * @param from inclusive start of this stem
	 * @param to exclusive end of this stem
	 * @param output start of the stem in the result batch, or -1 if cut
	 * @param postingsSummed whether the postings-only pass summed this stem's postings
	 */
	void stem(
		int word, int batch, @Nonnull ExpandedTerm[] input, int from, int to, int output, boolean postingsSummed
	) {
		if (output < 0 && this.firstCut == null) {
			this.firstCut = new StemRange(word, batch, from, to);
			if (this.stop == Stop.WITHIN_LIMIT) {
				this.stop = Stop.LIMIT_REACHED;
			}
		}
		for (int v = from; v < to; v++) {
			final int outputIndex = output < 0 ? -1 : output + v - from;
			final Preparation preparation = this.staged == null ? null : this.staged[word][batch][v];
			final long cost = viewCost(preparation, input[v], output);
			this.views.add(new View(word, batch, v, input[v], preparation == null ? null : preparation.term(),
				outputIndex, postingsSummed || preparation != null, cost,
				preparation == null ? null : preparation.lift()));
		}
	}

	/**
	 * Prices one view of a decided stem.
	 * @param preparation preparation staged for the view, or null in the postings unit and for a view never prepared
	 * @param input input field view
	 * @param output start of the stem in the result batch, or -1 if cut
	 * @return the staged cost, the postings of a retained view in the postings unit, or zero otherwise
	 */
	private long viewCost(@Nullable Preparation preparation, @Nonnull ExpandedTerm input, int output) {
		if (preparation != null) {
			return preparation.cost();
		}
		if (this.unit == Unit.POSTINGS && output >= 0) {
			return input.postings().size();
		}
		return 0;
	}

	/** Releases the temporary position index after all view decisions are emitted. */
	void finish() {
		this.staged = null;
	}

	/**
	 * Reports the pricing unit.
	 * @return the unit of the pass, null until the pass begins
	 */
	@Nullable
	Unit unit() {
		return this.unit;
	}

	/**
	 * Reports the original work allowance.
	 * @return limit passed to retention
	 */
	long limit() {
		return this.limit;
	}

	/**
	 * Reports the exact work reservation.
	 * @return exact cost reserved before the inexact work
	 */
	long reserved() {
		return this.reserved;
	}

	/**
	 * Reports the reason for stopping inexact work.
	 * @return stop of the completed pass
	 */
	@Nonnull
	Stop stop() {
		return this.stop;
	}

	/**
	 * Identifies the first stem cut in the input.
	 * @return the first cut range, or null if no stem was cut
	 */
	@Nullable
	StemRange firstCut() {
		return this.firstCut;
	}

	/**
	 * Reads all view decisions.
	 * @return unmodifiable decisions in word, batch and input view order
	 */
	@Nonnull
	List<View> views() {
		return List.copyOf(this.views);
	}

	/**
	 * Holds a view's preparation until retention decides the entire stem.
	 * @param term returned preparation, or null when refused
	 * @param cost accepted cost, zero on refusal
	 * @param lift attempt, or null for an own view
	 */
	private record Preparation(@Nullable ExpandedTerm term, long cost, @Nullable FulltextLiftAttempt lift) { }
}
