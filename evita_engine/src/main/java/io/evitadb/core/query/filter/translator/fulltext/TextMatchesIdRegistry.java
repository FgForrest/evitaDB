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

import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.PreparationPlace;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.Binding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.NestedBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves the text source, place and word ids used by telemetry from the executed plan's published occurrences.
 * Place ids are local to one source and follow the first appearance in its representative preparations. The formula
 * identity index is built without synchronization on the first {@link #findBinding(FulltextFormula)} call.
 */
@NotThreadSafe
public final class TextMatchesIdRegistry {

	/** Published occurrences of the executed plan, in source id order. */
	@Nonnull private final TextMatchesOccurrences occurrences;
	/** Scope outcomes, representative evidence and place ids keyed by source id; a source without bindings has none. */
	@Nonnull private final Map<Integer, SourcePreparation> preparationsBySource;
	/** Prepared formula identities and the positions that produced them, null until the first formula lookup. */
	@Nullable private Map<FulltextFormula, FormulaBinding> formulaBindings;

	/**
	 * Assigns place ids from the representative preparations.
	 *
	 * @param occurrences published occurrences and bindings of the executed plan
	 */
	private TextMatchesIdRegistry(@Nonnull TextMatchesOccurrences occurrences) {
		this.occurrences = occurrences;
		this.preparationsBySource = CollectionUtils.createHashMap(occurrences.occurrences().size());
		for (final TextMatchesOccurrence occurrence : occurrences.occurrences()) {
			final int source = occurrence.id();
			final List<Binding> bindings = occurrences.bindings(source);
			if (bindings.isEmpty()) {
				continue;
			}
			final Map<Scope, SearchOutcome> outcomes = foldOutcomes(bindings);
			final Map<Scope, FulltextPreparationEvidence> preparations = new EnumMap<>(Scope.class);
			final Map<Place, Integer> placeIds = CollectionUtils.createHashMap(8);
			for (final Map.Entry<Scope, SearchOutcome> entry : outcomes.entrySet()) {
				final FulltextPreparationEvidence evidence =
					selectRepresentative(bindings, entry.getKey(), entry.getValue());
				if (evidence != null) {
					final Scope scope = entry.getKey();
					Assert.isPremiseValid(evidence.isFilled(),
						() -> "Fulltext preparation evidence for source " + source + ", scope " + scope +
							" was published before it was filled.");
					preparations.put(scope, evidence);
					for (final PreparationPlace place : evidence.places()) {
						placeIds.computeIfAbsent(place.place(), ignored -> placeIds.size());
					}
				}
			}
			this.preparationsBySource.put(
				source, new SourcePreparation(Collections.unmodifiableMap(outcomes), preparations, placeIds)
			);
		}
	}

	/**
	 * Builds the registry for the records of one execution.
	 *
	 * @param occurrences published occurrences and bindings of the executed plan
	 * @return the shared lookup for this execution's telemetry records
	 */
	@Nonnull
	public static TextMatchesIdRegistry of(@Nonnull TextMatchesOccurrences occurrences) {
		return new TextMatchesIdRegistry(occurrences);
	}

	/**
	 * Resolves the id assigned to a searched place of a source.
	 *
	 * @param source text occurrence id within the query
	 * @param place searched field and its optional composing reference
	 * @return the source's place id, or null when the representative preparations did not list the place
	 */
	@Nullable
	public Integer placeId(int source, @Nonnull Place place) {
		final SourcePreparation preparation = this.preparationsBySource.get(source);
		return preparation == null ? null : preparation.placeIds().get(place);
	}

	/**
	 * Counts the main filter's query-wide source ids, including occurrences with no prepared formula.
	 *
	 * @return exclusive upper bound of main-filter source ids
	 */
	public int sourceCount() {
		return this.occurrences.occurrences().size();
	}

	/**
	 * Locates the binding that prepared the supplied formula instance, building the identity index on first use.
	 *
	 * @param formula prepared fulltext formula to locate by identity
	 * @return the sources and evidence of the preparation, or null when the formula has no binding here
	 */
	@Nullable
	public FormulaBinding findBinding(@Nonnull FulltextFormula formula) {
		if (this.formulaBindings == null) {
			this.formulaBindings = buildFormulaBindings();
		}
		return this.formulaBindings.get(formula);
	}

	/**
	 * Maps a retained formula token to its original position in the shared query split.
	 *
	 * @param binding binding with evidence for the formula in question
	 * @param token compacted index of the retained formula token
	 * @return original word id, counting words dropped during preparation
	 * @throws GenericEvitaInternalError when the binding has no evidence because the demand did not ask for it
	 */
	public int wordId(@Nonnull FormulaBinding binding, int token) {
		final FulltextPreparationEvidence evidence = binding.evidence();
		Assert.isPremiseValid(evidence != null, "A formula needs preparation evidence to resolve a word id.");
		return evidence.originalWordByCompactedIndex().get(token);
	}

	/**
	 * Returns the same occurrence enumeration the registry was built from.
	 *
	 * @return published occurrences of the executed plan
	 */
	@Nonnull
	TextMatchesOccurrences occurrences() {
		return this.occurrences;
	}

	/**
	 * Returns the recorded outcomes for a source.
	 *
	 * @param source text occurrence id within the query
	 * @return outcomes in scope declaration order, or an empty map for a source without bindings
	 */
	@Nonnull
	Map<Scope, SearchOutcome> outcomesByScope(int source) {
		final SourcePreparation preparation = this.preparationsBySource.get(source);
		return preparation == null ? Map.of() : preparation.outcomes();
	}

	/**
	 * Returns the detail chosen for the text matching record of a source in one scope.
	 *
	 * @param source text occurrence id within the query with at least one binding
	 * @param scope owner scope of the search
	 * @return representative filled evidence, or null when there is no publishable detail
	 */
	@Nullable
	FulltextPreparationEvidence representative(int source, @Nonnull Scope scope) {
		return this.preparationsBySource.get(source).preparations().get(scope);
	}

	/**
	 * Indexes bound formulas for plan links and preparation detail lookup.
	 *
	 * @return formula identities associated with their frozen source lists and preparation evidence
	 */
	@Nonnull
	private Map<FulltextFormula, FormulaBinding> buildFormulaBindings() {
		final Map<FulltextFormula, PendingFormulaBinding> pending = new IdentityHashMap<>();
		for (final TextMatchesOccurrence occurrence : this.occurrences.occurrences()) {
			final int source = occurrence.id();
			indexFormulaBindings(pending, source, this.occurrences.bindings(source));
		}
		final Map<FulltextFormula, FormulaBinding> bindings = new IdentityHashMap<>();
		pending.forEach((formula, binding) -> bindings.put(
			formula, new FormulaBinding(binding.sources(), binding.evidence())
		));
		return bindings;
	}

	/**
	 * Adds one source to the identities of every fulltext formula prepared for it. Visits sources in ascending
	 * order, so the first entry supplies the evidence and repeated bindings of a source can be deduplicated.
	 *
	 * @param pending formula identities and their accumulated sources
	 * @param source id of the occurrence now being registered
	 * @param bindings published bindings of that occurrence
	 */
	private static void indexFormulaBindings(
		@Nonnull Map<FulltextFormula, PendingFormulaBinding> pending, int source, @Nonnull List<Binding> bindings
	) {
		for (final Binding binding : bindings) {
			if (binding instanceof ScopeBinding prepared) {
				for (int i = 0; i < prepared.formulas().size(); i++) {
					if (prepared.formulas().get(i) instanceof FulltextFormula formula) {
						final FulltextPreparationEvidence evidence =
							preparationAt(prepared, i);
						final PendingFormulaBinding entry = pending.computeIfAbsent(
							formula, ignored -> new PendingFormulaBinding(new ArrayList<>(), evidence)
						);
						if (entry.sources().isEmpty() || entry.sources().getLast() != source) {
							entry.sources().add(source);
						}
					}
				}
			}
		}
	}

	/**
	 * Folds the bindings of one occurrence into one outcome per owner scope, independently of their order: a nested
	 * binding hides the details of its whole scope, and a scope is prepared when any of its formulas differs from
	 * the shared empty formula.
	 *
	 * @param bindings bindings of one occurrence, not empty
	 * @return outcomes keyed by owner scope, iterated in scope declaration order
	 */
	@Nonnull
	private static Map<Scope, SearchOutcome> foldOutcomes(@Nonnull List<Binding> bindings) {
		final Map<Scope, SearchOutcome> outcomes = new EnumMap<>(Scope.class);
		for (final Binding binding : bindings) {
			final Scope scope = binding.scope();
			switch (binding) {
				case NestedBinding ignored -> outcomes.put(scope, SearchOutcome.DETAIL_UNAVAILABLE);
				case ScopeBinding prepared -> {
					if (outcomes.get(scope) != SearchOutcome.DETAIL_UNAVAILABLE) {
						if (prepared.formulas().stream().anyMatch(formula -> formula != EmptyFormula.INSTANCE)) {
							outcomes.put(scope, SearchOutcome.PREPARED);
						} else {
							outcomes.putIfAbsent(scope, SearchOutcome.MATCHES_NOTHING);
						}
					}
				}
			}
		}
		return outcomes;
	}

	/**
	 * Selects the first pair whose formula is nonempty for a prepared scope, or the first pair for an empty scope.
	 * A nested association hides all details of its scope.
	 *
	 * @param bindings published bindings of one occurrence
	 * @param scope owner scope whose search is being described
	 * @param outcome outcome determined from all bindings in the scope
	 * @return selected pair's evidence, null for `DETAIL_UNAVAILABLE` or when the selected pair has no evidence or
	 *         only the unavailable marker
	 * @throws GenericEvitaInternalError when no binding of the scope supplies a pair matching the outcome
	 */
	@Nullable
	private static FulltextPreparationEvidence selectRepresentative(
		@Nonnull List<Binding> bindings, @Nonnull Scope scope, @Nonnull SearchOutcome outcome
	) {
		if (outcome == SearchOutcome.DETAIL_UNAVAILABLE) {
			return null;
		}
		for (final Binding binding : bindings) {
			if (binding instanceof ScopeBinding prepared && prepared.scope() == scope) {
				for (int i = 0; i < prepared.formulas().size(); i++) {
					if (outcome == SearchOutcome.MATCHES_NOTHING ||
						prepared.formulas().get(i) != EmptyFormula.INSTANCE) {
						return preparationAt(prepared, i);
					}
				}
			}
		}
		throw new GenericEvitaInternalError(
			"Fulltext source scope " + scope + " has outcome " + outcome + " but no matching formula binding."
		);
	}

	/**
	 * Reads the evidence paired with one formula of a binding.
	 *
	 * @param binding the scope binding holding the formula
	 * @param index position of the formula within the binding
	 * @return the paired evidence, null when the binding was captured without evidence or the pair holds
	 *         {@link FulltextPreparationEvidence#UNAVAILABLE}
	 */
	@Nullable
	private static FulltextPreparationEvidence preparationAt(@Nonnull ScopeBinding binding, int index) {
		final FulltextPreparationEvidence evidence =
			binding.preparations().isEmpty() ? null : binding.preparations().get(index);
		return evidence == FulltextPreparationEvidence.UNAVAILABLE ? null : evidence;
	}

	/**
	 * The source ids sharing a prepared formula and its associated evidence.
	 *
	 * @param sources distinct text occurrence ids in ascending order
	 * @param evidence preparation detail of the first source, or null when the plan did not capture it
	 */
	public record FormulaBinding(
		@Nonnull List<Integer> sources, @Nullable FulltextPreparationEvidence evidence
	) {
		/**
		 * Detaches the source list from the registry's construction state.
		 *
		 * @param sources distinct text occurrence ids in ascending order
		 * @param evidence preparation detail of the first source, or null when the plan did not capture it
		 */
		public FormulaBinding {
			sources = List.copyOf(sources);
		}
	}

	/**
	 * All text matching data used to describe one source.
	 *
	 * @param outcomes outcome of each bound scope in declaration order
	 * @param preparations representative filled evidence by scope
	 * @param placeIds first-seen place ids across those preparations
	 */
	private record SourcePreparation(
		@Nonnull Map<Scope, SearchOutcome> outcomes,
		@Nonnull Map<Scope, FulltextPreparationEvidence> preparations,
		@Nonnull Map<Place, Integer> placeIds
	) { }

	/**
	 * Formula association while the registry is still collecting source ids.
	 *
	 * @param sources mutable list of the source ids visited so far
	 * @param evidence evidence aligned with the formula in its first binding, or null when absent
	 */
	private record PendingFormulaBinding(
		@Nonnull List<Integer> sources, @Nullable FulltextPreparationEvidence evidence
	) { }
}
