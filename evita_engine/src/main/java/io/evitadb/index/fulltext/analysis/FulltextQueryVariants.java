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
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Owns the diagnostic query chains used to label terms in one query preparation.
 * {@link FulltextAnalyzerRegistry#compileQueryVariants} creates a holder for one analyzer and query preparation; the
 * caller owns it and closes it after use.
 */
public final class FulltextQueryVariants implements AutoCloseable {
	/** Diagnostic word chain that includes the query text phase. */
	@Nonnull private final FulltextAnalyzer word;
	/** Diagnostic word chain for terms that already passed the query text phase. */
	@Nonnull private final FulltextAnalyzer textSplitWord;

	/**
	 * Takes ownership of the diagnostic chains.
	 * @param word word chain including query text operations
	 * @param textSplitWord word chain omitting query text operations, possibly the same instance
	 */
	FulltextQueryVariants(@Nonnull FulltextAnalyzer word, @Nonnull FulltextAnalyzer textSplitWord) {
		this.word = word;
		this.textSplitWord = textSplitWord;
	}

	/**
	 * Labels the alternatives of one shared word or part in production lookup order.
	 * If a diagnostic pass fails or diverges, variants of that word or part have unknown origin.
	 * @param terms every input term of the word or part
	 * @param textSplit whether the inputs already passed the query text phase
	 * @return distinct, nonempty variants in first-emission order
	 */
	@Nonnull
	public List<FulltextQueryVariant> ofWord(@Nonnull String[] terms, boolean textSplit) {
		return assemble(textSplit ? this.textSplitWord : this.word, terms, false);
	}

	/**
	 * Labels the terms produced by a production surface or unfinished fragment chain using token types.
	 * Surface and fragment variants carry no synonym spellings. When the token type cannot be read, every variant of
	 * the word or part has unknown origin.
	 * @param chain the production surface or fragment chain, still owned by its registry
	 * @param terms every input term of one word or part
	 * @return distinct, nonempty variants in first-emission order
	 */
	@Nonnull
	public static List<FulltextQueryVariant> ofUnstemmed(@Nonnull FulltextAnalyzer chain, @Nonnull String[] terms) {
		return assemble(chain, terms, true);
	}

	/**
	 * Accumulates emissions across all inputs of one word or part and freezes the result in lookup order.
	 * @param chain the chain to run for each input term
	 * @param terms every input term of the word or part
	 * @param unstemmed true for a production surface or fragment chain, where every ordinary token is a word and
	 *                  synonym spellings are dropped; false for a diagnostic word chain, where the stem capture
	 *                  decides the origin
	 * @return immutable variants in first-emission order
	 */
	@Nonnull
	private static List<FulltextQueryVariant> assemble(
		@Nonnull FulltextAnalyzer chain, @Nonnull String[] terms, boolean unstemmed
	) {
		final Map<String, VariantOriginAccumulator> variants = CollectionUtils.createLinkedHashMap(4);
		boolean aligned = true;
		for (final String term : terms) {
			aligned &= chain.analyzeVariants(term, (value, synonym, provenance, stemmed, preStem, spelling, start, end, inc) -> {
				if (!value.isEmpty()) {
					variants.computeIfAbsent(value, ignored -> new VariantOriginAccumulator())
						.add(value, synonym, provenance, stemmed, preStem, unstemmed ? null : spelling, unstemmed);
				}
			});
		}
		final List<FulltextQueryVariant> result = new ArrayList<>(variants.size());
		final boolean trusted = aligned;
		variants.forEach((term, variant) -> result.add(
			trusted ? variant.finish(term) : new FulltextQueryVariant(term, null, null, List.of())
		));
		return List.copyOf(result);
	}

	/**
	 * Attempts both diagnostic closes, closing a shared chain only once. A runtime exception, assertion error or
	 * linkage error from either close is swallowed, because diagnostic cleanup must not fail the caller's query.
	 */
	@Override
	public void close() {
		final FulltextAnalyzer first = this.word;
		try (first) {
			if (this.textSplitWord != first) {
				this.textSplitWord.close();
			}
		} catch (RuntimeException | AssertionError | LinkageError failure) {
			// The holder owns diagnostic resources only; cleanup cannot fail the caller's query.
		}
	}

	/** Collects the origin and marked spellings of a single emitted term. */
	private static final class VariantOriginAccumulator {
		/** A synonym-only term starts with synonym origin. An ordinary emission supersedes it. */
		@Nullable private FulltextVariantOrigin from = FulltextVariantOrigin.SYNONYM;
		/** Whether any ordinary emission equalled its normalized stemmer input, null when no comparison was possible. */
		@Nullable private Boolean unchanged;
		/** Distinct marked spellings, in emission order. */
		@Nonnull private final Set<String> spellings = CollectionUtils.createLinkedHashSet(2);

		/** Starts with an empty set of emissions for the term. */
		private VariantOriginAccumulator() {
		}

		/**
		 * Merges one emission. Whatever the arrival order, a typed word beats a stem of the same term and every
		 * ordinary emission beats a synonym.
		 * @param term emitted term
		 * @param synonym whether the token type denotes a synonym
		 * @param provenance whether the stream carries diagnostic state
		 * @param stemmed whether the token passed stemming, null when unavailable
		 * @param preStem unstemmed text in final lookup space, null when unavailable
		 * @param spelling marked synonym spelling, null when unavailable or omitted for surface or fragment lanes
		 * @param unstemmed whether the chain is a production surface or fragment chain
		 */
		private void add(
			@Nonnull String term, boolean synonym, boolean provenance, @Nullable Boolean stemmed,
			@Nullable CharSequence preStem, @Nullable CharSequence spelling, boolean unstemmed
		) {
			if (synonym) {
				if (spelling != null) {
					this.spellings.add(spelling.toString());
				}
			} else if (unstemmed || Boolean.FALSE.equals(stemmed)) {
				this.from = FulltextVariantOrigin.WORD;
			} else if (provenance) {
				if (this.from != FulltextVariantOrigin.WORD) {
					// a typed word form of the same term outranks its stem, whichever arrives first
					this.from = FulltextVariantOrigin.STEM;
				}
				if (preStem != null && !Boolean.TRUE.equals(this.unchanged)) {
					this.unchanged = term.contentEquals(preStem);
				}
			} else {
				this.from = null;
			}
		}

		/**
		 * Creates the immutable variant for the accumulated emissions.
		 * @param term distinct emitted term
		 * @return the term and its origin evidence
		 */
		@Nonnull
		private FulltextQueryVariant finish(@Nonnull String term) {
			return new FulltextQueryVariant(term, this.from,
				this.from == FulltextVariantOrigin.STEM ? this.unchanged : null, List.copyOf(this.spellings));
		}
	}
}
