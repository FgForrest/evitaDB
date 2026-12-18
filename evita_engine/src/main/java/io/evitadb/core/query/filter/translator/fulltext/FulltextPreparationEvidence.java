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

import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SkipReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordVariant;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Facts about one fulltext preparation, shared by every caller of its memoized formula. The planning thread
 * creates and fills this value once. Published bindings borrow it for read-only access.
 *
 * A preparation planned for the text-matching output also carries its `SearchExpansion`: the untruncated expansion
 * rows, the logical place of each field view and every budget pass. The expansion and budget evidence objects it
 * holds are mutable while the preparation runs and are only read once `fill` has published them.
 */
@NotThreadSafe
public final class FulltextPreparationEvidence {
	/** Completed explanations shared across preparations that stop before consulting the formula memo. */
	private static final Map<EmptyReason, FulltextPreparationEvidence> SHARED_EMPTY = sharedEmptyReasons();

	/**
	 * Explicit absence for a formula memoized without evidence. It is never filled, so its accessors refuse to read it;
	 * `TextMatchesIdRegistry` maps it to null instead of publishing it as evidence.
	 */
	static final FulltextPreparationEvidence UNAVAILABLE = new FulltextPreparationEvidence();

	/** Whether the preparation has finished. */
	private boolean filled;
	/** Reason the preparation returned an empty formula, null for a prepared search. */
	@Nullable private EmptyReason emptyReason;
	/** Execution groups in group order, absent for a preparation that stopped before the formula memo. */
	@Nullable private List<SearchGroup> groups;
	/** Place entries in group order and then in field order. */
	@Nonnull private List<PreparationPlace> places = List.of();
	/** Words of the shared split in original order. */
	@Nonnull private List<QueryWord> words = List.of();
	/** Original word positions in compacted formula order. */
	@Nonnull private List<Integer> originalWordByCompactedIndex = List.of();

	/** Whether the preparation requested expansion and budget data. */
	private boolean expansionRequested;
	/** Expansions and passes, absent when only the base facts were captured. */
	@Nullable private SearchExpansion searchExpansion;

	/** Creates an unfilled value for a memo key. */
	public FulltextPreparationEvidence() {
	}

	/**
	 * Creates the filled evidence of an early exit.
	 *
	 * @param reason reason the preparation stopped before the memo
	 */
	private FulltextPreparationEvidence(@Nonnull EmptyReason reason) {
		this.emptyReason = reason;
		this.filled = true;
	}

	/**
	 * Returns the shared preparation for an exit before the memo.
	 *
	 * @param reason reason the preparation ended before consulting the memo
	 * @return the shared, already filled evidence of that exit
	 */
	@Nonnull
	static FulltextPreparationEvidence sharedEmpty(@Nonnull EmptyReason reason) {
		final FulltextPreparationEvidence evidence = SHARED_EMPTY.get(reason);
		Assert.isPremiseValid(evidence != null, "A shared empty fulltext preparation requires a pre-memo reason.");
		return evidence;
	}

	/**
	 * Builds the shared early-exit preparations once.
	 *
	 * @return evidence of each exit before the formula memo
	 */
	@Nonnull
	private static Map<EmptyReason, FulltextPreparationEvidence> sharedEmptyReasons() {
		final Map<EmptyReason, FulltextPreparationEvidence> reasons = new EnumMap<>(EmptyReason.class);
		for (final EmptyReason reason : EmptyReason.values()) {
			switch (reason) {
				case LOCALE_NOT_IN_SCHEMA, NO_SEARCHABLE_PLACE, NO_ENTITIES_IN_SCOPE, NO_TEXT_IN_LOCALE, NO_WORDS ->
					reasons.put(reason, new FulltextPreparationEvidence(reason));
				case NO_CURRENT_PLACE, ALL_WORDS_DROPPED, FINAL_WORD_WITHDRAWN -> {
					// These exits have query-specific preparation detail.
				}
			}
		}
		return Map.copyOf(reasons);
	}

	/**
	 * Freezes the preparation facts at the end of the memo supplier's preparation.
	 *
	 * @param emptyReason reason for the empty formula, null when preparation produced a formula
	 * @param groups execution groups in group order
	 * @param places places in group and field order
	 * @param words words in original split order
	 * @param originalWordByCompactedIndex original word position for each retained formula word
	 */
	void fill(
		@Nullable EmptyReason emptyReason,
		@Nonnull List<SearchGroup> groups,
		@Nonnull List<PreparationPlace> places,
		@Nonnull List<QueryWord> words,
		@Nonnull List<Integer> originalWordByCompactedIndex
	) {
		Assert.isPremiseValid(!this.filled, "Fulltext preparation evidence has already been filled.");
		this.emptyReason = emptyReason;
		this.groups = List.copyOf(groups);
		this.places = List.copyOf(places);
		this.words = List.copyOf(words);
		this.originalWordByCompactedIndex = List.copyOf(originalWordByCompactedIndex);
		this.filled = true;
	}

	/**
	 * Freezes the preparation facts and the optional expansion detail.
	 * @param emptyReason reason for an empty formula, or null for a prepared search
	 * @param groups execution groups in group order
	 * @param places places in group and field order
	 * @param words words in original split order
	 * @param originalWordByCompactedIndex original word position for each retained formula word
	 * @param searchExpansion expansions and budget passes requested for this preparation
	 */
	void fill(
		@Nullable EmptyReason emptyReason,
		@Nonnull List<SearchGroup> groups,
		@Nonnull List<PreparationPlace> places,
		@Nonnull List<QueryWord> words,
		@Nonnull List<Integer> originalWordByCompactedIndex,
		@Nullable SearchExpansion searchExpansion
	) {
		fill(emptyReason, groups, places, words, originalWordByCompactedIndex);
		this.searchExpansion = searchExpansion;
	}

	/** Records the expansion demand before preparation starts. */
	void requestExpansion() {
		this.expansionRequested = true;
	}

	/** Whether expansion detail was requested for this preparation. */
	boolean isExpansionRequested() {
		return this.expansionRequested;
	}

	/**
	 * Returns the expansion facts together with their place and budget metadata.
	 * @return expansion detail, or null when it was not supplied
	 */
	@Nullable
	SearchExpansion searchExpansion() {
		assertFilled();
		return this.searchExpansion;
	}

	/**
	 * Checks whether preparation has supplied the evidence.
	 *
	 * @return true once all facts are available
	 */
	public boolean isFilled() {
		return this.filled;
	}

	/**
	 * Returns the reason the preparation stopped with an empty formula.
	 *
	 * @return empty reason, or null when the preparation produced a formula
	 */
	@Nullable
	public EmptyReason emptyReason() {
		assertFilled();
		return this.emptyReason;
	}

	/**
	 * Returns the execution groups in preparation order.
	 *
	 * @return immutable groups, or null for a preparation that stopped before the memo
	 */
	@Nullable
	public List<SearchGroup> groups() {
		assertFilled();
		return this.groups;
	}

	/**
	 * Returns the places, including skipped fields.
	 *
	 * @return immutable places in group order and then in field order
	 */
	@Nonnull
	public List<PreparationPlace> places() {
		assertFilled();
		return this.places;
	}

	/**
	 * Returns the words of the shared split.
	 *
	 * @return immutable words in original order, including dropped words
	 */
	@Nonnull
	public List<QueryWord> words() {
		assertFilled();
		return this.words;
	}

	/**
	 * Maps compacted formula words to original positions in the shared split.
	 *
	 * @return immutable positions in compacted word order, excluding withdrawn words
	 */
	@Nonnull
	public List<Integer> originalWordByCompactedIndex() {
		assertFilled();
		return this.originalWordByCompactedIndex;
	}

	/** Checks that preparation finished before a read. */
	private void assertFilled() {
		Assert.isPremiseValid(this.filled, "Fulltext preparation evidence has not been filled.");
	}

	/**
	 * A group's view of an engine place before the record assigns it a source-local id.
	 *
	 * @param group zero-based position of the execution group
	 * @param place logical place including the composing reference, when present
	 * @param skipped why the field was skipped, null for a current place
	 */
	public record PreparationPlace(int group, @Nonnull Place place, @Nullable SkipReason skipped) {
	}

	/**
	 * One expansion's coordinates in the original shared split.
	 * @param word original word id
	 * @param group execution group id
	 * @param part zero for the original or k for the kth part
	 */
	record ExpansionPosition(int word, int group, int part) { }

	/**
	 * One field view and its logical place, retaining the target and lifted terms for composed fields.
	 * @param input original expanded field view, including its postings
	 * @param place logical own or composed place of the view
	 * @param decision latest lifted pass decision, or null for an own view or a view removed before retention
	 */
	record ExpansionFieldView(
		@Nonnull ExpandedTerm input, @Nonnull Place place, @Nullable FulltextBudgetEvidence.View decision
	) { }

	/**
	 * One stem and its field views, preserving even the original postings that the budget cut.
	 * @param views original field views of the stem
	 * @param fate furthest stage reached by any of the views
	 * @param witnessIndex index of the witnessing input in the batch's variants
	 */
	record ExpansionRow(@Nonnull List<ExpansionFieldView> views, @Nonnull TermFate fate, int witnessIndex) { }

	/**
	 * Untruncated expansion data of one original word or part in one group.
	 * @param rows final outcome of each stem selected by an expansion leg
	 * @param counts expansion evidence with per-leg counts and selected reaches
	 * @param variants inputs in the order each lane received them
	 */
	record ExpansionBatch(
		@Nonnull List<ExpansionRow> rows, @Nonnull FulltextExpansionEvidence counts, @Nonnull List<WordVariant> variants
	) { }

	/**
	 * One run of the postings budget and the word positions it received.
	 * @param evidence decisions in the pass's input order
	 * @param originalPositions original word id for each compacted word passed to retention
	 */
	record BudgetRun(@Nonnull FulltextBudgetEvidence evidence, @Nonnull List<Integer> originalPositions) { }

	/**
	 * Expansion data shared by occurrences that use the same memoized formula.
	 * @param expansionBatches capped batches keyed by original word, group and part
	 * @param budgetRuns passes that ran, in order
	 */
	record SearchExpansion(
		@Nonnull Map<ExpansionPosition, ExpansionBatch> expansionBatches,
		@Nonnull List<BudgetRun> budgetRuns
	) { }
}
