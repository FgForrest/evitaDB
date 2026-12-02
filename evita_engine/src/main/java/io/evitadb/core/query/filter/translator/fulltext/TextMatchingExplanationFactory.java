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
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.filter.FilterConstraintPath;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.Binding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.NestedBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.dataType.Scope;
import io.evitadb.utils.Assert;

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
					emptyIndexSelection ? SearchOutcome.NO_DATA : SearchOutcome.NOT_TRANSLATED));
			} else {
				for (final Map.Entry<Scope, SearchOutcome> entry : outcomesByScope(bindings).entrySet()) {
					searches.add(search(occurrence, path, locale, entry.getKey(), entry.getValue()));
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
	 * Builds one search of an occurrence.
	 *
	 * @param occurrence occurrence supplying the source id, text and negation
	 * @param path named path of the occurrence from the filter root
	 * @param locale locale of the main query, null when it has none
	 * @param scope owner scope of the preparation, null for the single search of an untranslated occurrence
	 * @param outcome state of the preparation in that scope
	 * @return search describing the occurrence in the scope
	 */
	@Nonnull
	private static TextSearch search(
		@Nonnull TextMatchesOccurrence occurrence,
		@Nonnull String path,
		@Nullable Locale locale,
		@Nullable Scope scope,
		@Nonnull SearchOutcome outcome
	) {
		return new TextSearch(
			occurrence.id(), path, occurrence.constraint().getText(), locale, scope, occurrence.negated(), outcome
		);
	}
}
