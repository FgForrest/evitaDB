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
import io.evitadb.core.query.filter.FilterConstraintPath;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.PreparationPlace;
import io.evitadb.dataType.Scope;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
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
		return create(TextMatchesIdRegistry.of(occurrences), filterBy, locale);
	}

	/**
	 * Describes the executed plan's searches with the shared place and preparation lookup.
	 *
	 * @param ids registry built from the executed plan's occurrences
	 * @param filterBy normalized main filter that supplied the occurrence positions, null for a query without a filter
	 * @param locale locale of the main query, copied unchanged onto every search, or null when the query has none
	 * @return text matching record describing each occurrence in its bound scopes
	 */
	@Nonnull
	public static TextMatchingExplanation create(
		@Nonnull TextMatchesIdRegistry ids,
		@Nullable FilterBy filterBy,
		@Nullable Locale locale
	) {
		final TextMatchesOccurrences occurrences = ids.occurrences();
		final List<TextSearch> searches = new ArrayList<>(occurrences.occurrences().size());
		final boolean emptyIndexSelection = occurrences.isEmptyIndexSelection();
		for (final TextMatchesOccurrence occurrence : occurrences.occurrences()) {
			Assert.isPremiseValid(filterBy != null, "A text occurrence requires a main filter.");
			final String path = FilterConstraintPath.describe(filterBy, occurrence.positions());
			final Map<Scope, SearchOutcome> outcomes = ids.outcomesByScope(occurrence.id());
			if (emptyIndexSelection || outcomes.isEmpty()) {
				searches.add(search(occurrence, path, locale, null,
					emptyIndexSelection ? SearchOutcome.NO_DATA : SearchOutcome.NOT_TRANSLATED, null, ids));
			} else {
				for (final Map.Entry<Scope, SearchOutcome> entry : outcomes.entrySet()) {
					searches.add(search(occurrence, path, locale, entry.getKey(), entry.getValue(),
						ids.representative(occurrence.id(), entry.getKey()), ids));
				}
			}
		}
		return new TextMatchingExplanation(searches);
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
	 * @param ids registry that assigned place ids to the representative preparations of this source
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
		@Nonnull TextMatchesIdRegistry ids
	) {
		final List<SearchGroup> groups = evidence == null ? null : evidence.groups();
		final SearchPreparation preparation;
		if (groups == null) {
			preparation = null;
		} else {
			final List<SearchPlace> places = new ArrayList<>(evidence.places().size());
			for (final PreparationPlace place : evidence.places()) {
				final FulltextFieldKey field = place.place().key();
				places.add(new SearchPlace(ids.placeId(occurrence.id(), place.place()), place.group(), field.kind(),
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
