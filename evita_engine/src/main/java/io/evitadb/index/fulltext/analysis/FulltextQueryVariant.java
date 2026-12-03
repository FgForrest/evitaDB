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

package io.evitadb.index.fulltext.analysis;

import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * An analyzed query term and the available evidence about its origin.
 *
 * @param term term as emitted by the chain
 * @param from how the term was produced, null when diagnostic origin is unavailable
 * @param unchanged whether any ordinary stem emission equals the unstemmed input after lookup normalization;
 *                  a folding stemmer that only folds the word counts as unchanged. Null for other origins or
 *                  when no ordinary emission carries normalized input
 * @param synonymSpellings distinct spellings marked at synonym emission, in first-emission order, even when an
 *                         ordinary emission also produced this term. Third-party synonym steps can leave the
 *                         spelling unavailable or inherit the built-in spelling from restored state. Surface and
 *                         fragment variants always have an empty list
 */
public record FulltextQueryVariant(
	@Nonnull String term, @Nullable FulltextVariantOrigin from, @Nullable Boolean unchanged,
	@Nonnull List<String> synonymSpellings
) {
	/**
	 * Keeps an immutable copy of the marked spellings.
	 * @param term emitted term
	 * @param from origin of the term, null when diagnostic origin is unavailable
	 * @param unchanged whether a stem equals its normalized input, or null when unavailable or inapplicable
	 * @param synonymSpellings spellings marked at synonym emission
	 */
	public FulltextQueryVariant {
		synonymSpellings = List.copyOf(synonymSpellings);
	}

	/**
	 * Returns spellings recorded by built-in synonym emissions for this term.
	 * @return immutable spellings in emission order, always empty for surface and fragment variants
	 */
	@Nonnull
	public List<String> synonymSpellings() {
		return this.synonymSpellings;
	}
}
