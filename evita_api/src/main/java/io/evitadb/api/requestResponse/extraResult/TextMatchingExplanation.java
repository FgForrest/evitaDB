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

package io.evitadb.api.requestResponse.extraResult;

import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.Scope;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.List;
import java.util.Locale;

/**
 * Describes how the executed plan prepared the `textMatches` occurrences of its main filter.
 *
 * @param searches searches in source id order and then in scope declaration order, empty when there is no text: one
 *                 search for each owner scope the occurrence was bound in, or a single search without a scope when
 *                 index selection proved the query empty or the plan never translated the occurrence
 */
public record TextMatchingExplanation(@Nonnull List<TextSearch> searches) implements Serializable {

	/**
	 * Freezes the ordered searches for publication.
	 *
	 * @param searches searches of the executed plan
	 */
	public TextMatchingExplanation {
		searches = List.copyOf(searches);
	}

	/**
	 * Renders two lines per search: the text, source, locale and scope when present, negation when set, and outcome,
	 * then the path.
	 *
	 * @return the search lines, or `no text searched` for an empty record
	 */
	@Nonnull
	@Override
	public String toString() {
		if (this.searches.isEmpty()) {
			return "no text searched";
		}
		final StringBuilder result = new StringBuilder(128 * this.searches.size());
		for (final TextSearch search : this.searches) {
			if (!result.isEmpty()) {
				result.append('\n');
			}
			result.append("textMatches(").append(EvitaDataTypes.formatValue(search.text())).append(") · source ")
				.append(search.source());
			if (search.locale() != null) {
				result.append(" · ").append(search.locale().toLanguageTag());
			}
			if (search.scope() != null) {
				result.append(" · ").append(search.scope());
			}
			if (search.negated()) {
				result.append(" · negated");
			}
			result.append(" · ").append(search.outcome()).append("\npath: ").append(search.path());
		}
		return result.toString();
	}

	/**
	 * One occurrence in an owner scope, or one entry without a scope when no translation took place.
	 *
	 * @param source occurrence id, counting from 0 in filter order; every search of one occurrence shares it
	 * @param path names of the constraints from the filter root to the occurrence, separated by ` › `; a name that
	 *             siblings share carries its zero-based position among them as `[n]`
	 * @param text original search text
	 * @param locale locale of the main query, the same on every search; null when the query has none
	 * @param scope owner scope of the preparation; null on the single search of an occurrence with outcome
	 *              `NO_DATA` or `NOT_TRANSLATED`
	 * @param negated true when an odd number of `not` containers enclose the occurrence; the flag does not decide
	 *                scoring: own text can still score under a negation, while text under an odd number of `not`
	 *                inside a `referenceHaving` body gives the owners no positive row score
	 * @param outcome state of the preparation for this search
	 */
	public record TextSearch(
		int source,
		@Nonnull String path,
		@Nonnull String text,
		@Nullable Locale locale,
		@Nullable Scope scope,
		boolean negated,
		@Nonnull SearchOutcome outcome
	) implements Serializable {
	}

	/** What preparing one text occurrence in a scope produced. */
	public enum SearchOutcome {
		/** A preparation exists, independently of whether it matched any entities. */
		PREPARED,
		/** Translation in this scope produced the shared empty formula. */
		MATCHES_NOTHING,
		/** The executed plan never translated the occurrence. */
		NOT_TRANSLATED,
		/** Index selection proved the query empty before translation. */
		NO_DATA,
		/** A nested `entityHaving` or `groupHaving` preparation has no details in this record. */
		DETAIL_UNAVAILABLE
	}
}
