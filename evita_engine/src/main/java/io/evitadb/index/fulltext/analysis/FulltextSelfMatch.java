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

import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.WordMatch;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Set;

/** Exact-term matching shared by analyzer sample validation and the analyzer walkthrough. */
final class FulltextSelfMatch {
	/** Prevents instantiation of this utility. */
	private FulltextSelfMatch() {
	}

	/**
	 * Drives the same full index chain and callback as field indexing, retaining only distinct nonempty terms.
	 * @param analyzer full compiled index chain
	 * @param text field value element
	 * @return distinct terms which would enter postings
	 */
	@Nonnull
	static Set<String> indexTerms(@Nonnull FulltextAnalyzer analyzer, @Nonnull String text) {
		final Set<String> terms = CollectionUtils.createLinkedHashSet(8);
		analyzer.analyzeIndexed(text, (term, preStem, surface, start, end, increment) -> {
			if (!term.isEmpty()) {
				terms.add(term);
			}
		});
		return terms;
	}

	/**
	 * Tests the original word and its parts against a sample's index terms.
	 *
	 * @param word alternatives grouped by original word and its parts
	 * @param index distinct nonempty terms of the candidate text
	 * @return the outcome for this original word
	 */
	@Nonnull
	static WordMatch matchWord(@Nonnull List<List<String>> word, @Nonnull Set<String> index) {
		boolean survives = false;
		for (final List<String> part : word) {
			for (final String alternative : part) {
				survives = true;
				if (index.contains(alternative)) {
					return WordMatch.FOUND;
				}
			}
		}
		return survivingMiss(survives);
	}

	/**
	 * Applies the all-words rule of a closed query, requiring at least one surviving word.
	 *
	 * @param query alternatives grouped by word and part
	 * @param index distinct nonempty terms of the candidate text
	 * @return whether the query is empty, misses a mandatory word, or matches all surviving words
	 */
	@Nonnull
	static QueryMatch searchMatch(@Nonnull String[][][] query, @Nonnull Set<String> index) {
		boolean anyFound = false;
		for (final String[][] word : query) {
			final WordMatch match = matchWord(word, index);
			if (match == WordMatch.NOT_FOUND) {
				return QueryMatch.MISS;
			}
			anyFound |= match == WordMatch.FOUND;
		}
		return anyFound ? QueryMatch.MATCH : QueryMatch.EMPTY;
	}

	/**
	 * Tests the strict query's arrays in their original order, probing every alternative of the word.
	 *
	 * @param word alternatives grouped by original word and its parts
	 * @param index distinct nonempty terms of the candidate text
	 * @return the outcome for this original word
	 */
	@Nonnull
	private static WordMatch matchWord(@Nonnull String[][] word, @Nonnull Set<String> index) {
		boolean survives = false;
		boolean found = false;
		for (final String[] part : word) {
			for (final String alternative : part) {
				survives = true;
				found |= index.contains(alternative);
			}
		}
		return found ? WordMatch.FOUND : survivingMiss(survives);
	}

	/**
	 * Determines whether an unmatched word still has alternatives.
	 *
	 * @param survives whether at least one alternative survived query analysis
	 * @return a miss when the word survived, or a dropped word otherwise
	 */
	@Nonnull
	private static WordMatch survivingMiss(boolean survives) {
		return survives ? WordMatch.NOT_FOUND : WordMatch.DROPPED;
	}

	/** Outcomes of comparing the planner's surviving search words to the indexed sample. */
	enum QueryMatch {
		/** The search chains dropped every word. */
		EMPTY,
		/** A surviving mandatory word had no exact index term. */
		MISS,
		/** At least one word survived and every survivor found an exact term. */
		MATCH
	}

}
