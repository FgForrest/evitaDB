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

import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPlace;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPreparation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.filter.FilterConstraintPath;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.PreparationPlace;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.Binding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.NestedBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.dataType.Scope;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Builds the public text matching record from the executed plan's published occurrences. */
public final class TextMatchingExplanationFactory {

	/** Utility class with no instances. */
	private TextMatchingExplanationFactory() {
	}

	/**
	 * Describes preparations using only the published bindings and the query that supplied their positions.
	 * When a scope has several preparations, the first prepared pair supplies the detail. For an empty scope,
	 * the first pair supplies the detail.
	 *
	 * @param occurrences occurrences and bindings of the executed plan
	 * @param filterBy normalized main filter that supplied the occurrence positions; null only when the query has no
	 *                 filter, and then there must be no occurrences
	 * @param locale locale of the main query, copied unchanged onto every search; null when the query has none
	 * @return text matching record with one search per occurrence and bound owner scope, and a single search without
	 *         a scope for an occurrence whose index selection was empty or that was never translated
	 */
	@Nonnull
	public static TextMatchingExplanation create(
		@Nonnull TextMatchesOccurrences occurrences,
		@Nullable FilterBy filterBy,
		@Nullable Locale locale
	) {
		final List<TextSearch> searches = new ArrayList<>(occurrences.occurrences().size());
		final boolean emptyIndexSelection = occurrences.isEmptyIndexSelection();
		for (final TextMatchesOccurrence occurrence : occurrences.occurrences()) {
			Assert.isPremiseValid(filterBy != null, "A text occurrence requires a main filter.");
			final String path = FilterConstraintPath.describe(filterBy, occurrence.positions());
			final List<Binding> bindings = occurrences.bindings(occurrence.id());
			if (emptyIndexSelection || bindings.isEmpty()) {
				searches.add(search(occurrence, path, locale, null,
					emptyIndexSelection ? SearchOutcome.NO_DATA : SearchOutcome.NOT_TRANSLATED, null, Map.of()));
			} else {
				final Map<Scope, SearchOutcome> outcomes = outcomesByScope(bindings);
				final Map<Scope, FulltextPreparationEvidence> preparations = new EnumMap<>(Scope.class);
				final Map<Place, Integer> placeIds = CollectionUtils.createHashMap(8);
				for (final Map.Entry<Scope, SearchOutcome> entry : outcomes.entrySet()) {
					final FulltextPreparationEvidence evidence =
						representative(bindings, entry.getKey(), entry.getValue());
					if (evidence != null && evidence.isFilled()) {
						preparations.put(entry.getKey(), evidence);
						for (final PreparationPlace place : evidence.places()) {
							placeIds.computeIfAbsent(place.place(), ignored -> placeIds.size());
						}
					}
				}
				for (final Map.Entry<Scope, SearchOutcome> entry : outcomes.entrySet()) {
					searches.add(search(occurrence, path, locale, entry.getKey(), entry.getValue(),
						preparations.get(entry.getKey()), placeIds));
				}
			}
		}
		return new TextMatchingExplanation(searches);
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
	private static Map<Scope, SearchOutcome> outcomesByScope(@Nonnull List<Binding> bindings) {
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
	 * @return selected pair's evidence, null when the search has no applicable or recorded pair
	 */
	@Nullable
	private static FulltextPreparationEvidence representative(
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
						return prepared.preparations().isEmpty() ? null : prepared.preparations().get(i);
					}
				}
			}
		}
		return null;
	}

	/**
	 * Builds one search of an occurrence.
	 *
	 * @param occurrence occurrence supplying the source id, text and negation
	 * @param path named path of the occurrence from the filter root
	 * @param locale locale of the main query, null when it has none
	 * @param scope owner scope of the preparation, null for the single search of an untranslated occurrence
	 * @param outcome state of the preparation in that scope
	 * @param evidence filled evidence of the selected preparation, null when unavailable
	 * @param placeIds place ids assigned in first-seen scope, group and field order for this source
	 * @return search describing the occurrence in the scope
	 */
	@Nonnull
	private static TextSearch search(
		@Nonnull TextMatchesOccurrence occurrence,
		@Nonnull String path,
		@Nullable Locale locale,
		@Nullable Scope scope,
		@Nonnull SearchOutcome outcome,
		@Nullable FulltextPreparationEvidence evidence,
		@Nonnull Map<Place, Integer> placeIds
	) {
		final List<SearchGroup> groups = evidence == null ? null : evidence.groups();
		final SearchPreparation preparation;
		if (groups == null) {
			preparation = null;
		} else {
			final List<SearchPlace> places = new ArrayList<>(evidence.places().size());
			for (final PreparationPlace place : evidence.places()) {
				final FulltextFieldKey field = place.place().key();
				places.add(new SearchPlace(placeIds.get(place.place()), place.group(), field.kind(),
					field.referenceName(), field.name(), place.skipped()));
			}
			preparation = new SearchPreparation(groups, places, evidence.words());
		}
		return new TextSearch(
			occurrence.id(), path, occurrence.constraint().getText(), locale, scope, occurrence.negated(), outcome,
			evidence != null && outcome == SearchOutcome.MATCHES_NOTHING ? evidence.emptyReason() : null,
			preparation
		);
	}
}
