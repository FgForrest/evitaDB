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

package io.evitadb.api.requestResponse.schema.analysis;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * Step-by-step analysis of a sample on the index and search sides of one analyzer.
 *
 * @param analyzer the resolved analyzer name
 * @param locale the requested locale, used to resolve the analyzer
 * @param phaseDefinitions the definition selected for each phase
 * @param indexSide the index analysis of the first text
 * @param searchSide the search analysis of the second text, or of the first when only one was supplied
 * @param searchWords the original search words and their exact matches against the index sample
 */
public record AnalyzerWalkthrough(
	@Nonnull String analyzer,
	@Nonnull Locale locale,
	@Nonnull PhaseDefinitions phaseDefinitions,
	@Nonnull SideRows indexSide,
	@Nonnull SideRows searchSide,
	@Nonnull List<SearchWord> searchWords
) {
	/**
	 * Freezes the search words in text order.
	 *
	 * @param analyzer the resolved analyzer name
	 * @param locale the requested locale
	 * @param phaseDefinitions the definition selected for each phase
	 * @param indexSide the rows from index analysis
	 * @param searchSide the rows from search analysis
	 * @param searchWords the original search words and their outcomes
	 */
	public AnalyzerWalkthrough {
		searchWords = List.copyOf(searchWords);
	}

	/**
	 * The source of each phase as a language-only locale. {@link Locale#ROOT} denotes all languages, including the
	 * default splitter or an undefined text or words phase that runs no steps.
	 *
	 * @param text the definition selected for the text phase
	 * @param splitting the language whose splitting definition was used, or root for the default splitter
	 * @param words the definition selected for the words phase
	 */
	public record PhaseDefinitions(@Nonnull Locale text, @Nonnull Locale splitting, @Nonnull Locale words) {
	}

	/**
	 * Renders a header naming the analyzer, the requested locale and the definition selected for each phase, then
	 * each step on its own line, then the search words and their outcomes.
	 *
	 * @return the walkthrough in plain text
	 */
	@Nonnull
	@Override
	public String toString() {
		return render();
	}

	/**
	 * Builds the plain-text form that {@link #toString()} returns.
	 *
	 * @return the full plain-text output
	 */
	@Nonnull
	private String render() {
		final StringBuilder result = new StringBuilder(512);
		result.append(this.analyzer).append(" (").append(this.locale.toLanguageTag()).append(")  text: ")
			.append(definitionLabel(this.phaseDefinitions.text()))
			.append(" · splitting: ").append(definitionLabel(this.phaseDefinitions.splitting()))
			.append(" · words: ").append(definitionLabel(this.phaseDefinitions.words())).append('\n');
		appendSide(result, "Index", this.indexSide);
		appendSide(result, "Search", this.searchSide);
		result.append("Search words\n");
		for (final SearchWord word : this.searchWords) {
			final StringJoiner parts = new StringJoiner(" / ");
			for (final List<String> alternatives : word.alternatives()) {
				parts.add(alternatives.isEmpty() ? "(empty)" : String.join("|", alternatives));
			}
			result.append("  ").append(singleLine(word.surface())).append(" [").append(word.startOffset())
				.append(',').append(word.endOffset()).append(")  ").append(word.outcome())
				.append("  ").append(singleLine(parts.toString())).append('\n');
		}
		return result.toString();
	}

	/**
	 * Names the definition in the plain-text output.
	 *
	 * @param definition the phase's language-only locale, or root for all languages
	 * @return the language tag or the label for all languages
	 */
	@Nonnull
	private static String definitionLabel(@Nonnull Locale definition) {
		return Locale.ROOT.equals(definition) ? "all languages" : definition.toLanguageTag();
	}

	/**
	 * Appends the input and rows of one side in phase order.
	 *
	 * @param result destination for the plain-text output
	 * @param label the side's heading
	 * @param side the rows of the side being rendered
	 */
	private static void appendSide(@Nonnull StringBuilder result, @Nonnull String label, @Nonnull SideRows side) {
		result.append(label).append("  ").append(singleLine(side.normalizedText())).append('\n');
		for (final TextRow row : side.textRows()) {
			result.append("  ").append(row.step().name()).append("  ")
				.append(row.skipped() ? "skipped" : singleLine(Objects.requireNonNull(row.text()))).append('\n');
		}
		appendTokenRows(result, side.splittingRows());
		appendTokenRows(result, side.wordsRows());
	}

	/**
	 * Appends each token row, with the removed tokens after the surviving ones.
	 *
	 * @param result destination for the plain-text output
	 * @param rows token rows in execution order
	 */
	private static void appendTokenRows(@Nonnull StringBuilder result, @Nonnull List<TokenRow> rows) {
		for (final TokenRow row : rows) {
			result.append("  ").append(row.step().name()).append("  ");
			if (row.skipped()) {
				result.append("skipped");
			} else {
				appendTokens(result, row.tokens());
				if (!row.removedTokens().isEmpty()) {
					result.append("  removed: ");
					appendTokens(result, row.removedTokens());
				}
			}
			result.append('\n');
		}
	}

	/**
	 * Appends the alternatives at each position joined by a vertical bar.
	 *
	 * @param result destination for the plain-text output
	 * @param tokens tokens in emission order, or an empty list after a step removed them all
	 */
	private static void appendTokens(@Nonnull StringBuilder result, @Nonnull List<StepToken> tokens) {
		if (tokens.isEmpty()) {
			result.append("(empty)");
			return;
		}
		final StepToken first = tokens.get(0);
		result.append(singleLine(first.term()));
		int position = first.position();
		for (final StepToken token : tokens.subList(1, tokens.size())) {
			if (token.position() == position) {
				result.append('|');
			} else {
				result.append('@').append(position).append(' ');
				position = token.position();
			}
			result.append(singleLine(token.term()));
		}
		result.append('@').append(position);
	}

	/**
	 * Escapes characters that would move the rest of a row to another line or column.
	 *
	 * @param text the displayed input, intermediate text or term
	 * @return the escaped display on one line
	 */
	@Nonnull
	private static String singleLine(@Nonnull String text) {
		return text.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
	}

	/**
	 * Analysis rows for one side. Each row is identified by its step and its index in the corresponding list.
	 *
	 * @param normalizedText the input in NFC, which the reported offsets address
	 * @param textRows output of the text steps in execution order
	 * @param splittingRows output of the tokenizer and each further splitting step in execution order
	 * @param wordsRows output of the words steps in execution order
	 */
	public record SideRows(
		@Nonnull String normalizedText,
		@Nonnull List<TextRow> textRows,
		@Nonnull List<TokenRow> splittingRows,
		@Nonnull List<TokenRow> wordsRows
	) {
		/**
		 * Freezes the ordered rows of each phase.
		 *
		 * @param normalizedText the input in NFC
		 * @param textRows output of the text steps
		 * @param splittingRows output of the tokenizer and any further splitting steps
		 * @param wordsRows output of the words steps
		 */
		public SideRows {
			textRows = List.copyOf(textRows);
			splittingRows = List.copyOf(splittingRows);
			wordsRows = List.copyOf(wordsRows);
		}
	}

	/**
	 * A text step and its output.
	 *
	 * @param step the declared step, including its parameters
	 * @param skipped whether the step's factory excludes this side
	 * @param text the transformed text, null for a skipped step
	 */
	public record TextRow(@Nonnull AnalysisStep step, boolean skipped, @Nullable String text) {
		/**
		 * Requires an output exactly when the step acts on this side.
		 *
		 * @param step the declared step and its parameters
		 * @param skipped whether the step excludes this side
		 * @param text the transformed text, null for a skipped step
		 * @throws IllegalArgumentException when the text and skipped flag disagree
		 */
		public TextRow {
			if (skipped != (text == null)) {
				throw new IllegalArgumentException("Only a step that acts on this side has an output text.");
			}
		}
	}

	/**
	 * A tokenizer, splitting or words step and its output.
	 *
	 * @param step the declared step, including its parameters
	 * @param skipped whether the step's factory excludes this side
	 * @param tokens tokens emitted through this step, empty for a skipped step
	 * @param removedTokens tokens from the preceding active row whose word position and offsets did not survive,
	 *                      empty for tokenizer, splitting and skipped steps
	 */
	public record TokenRow(
		@Nonnull AnalysisStep step,
		boolean skipped,
		@Nonnull List<StepToken> tokens,
		@Nonnull List<StepToken> removedTokens
	) {
		/**
		 * Freezes the emitted and removed tokens.
		 *
		 * @param step the declared step, including its parameters
		 * @param skipped whether the step's factory excludes this side
		 * @param tokens tokens emitted through this step
		 * @param removedTokens tokens whose word position and offsets did not survive
		 */
		public TokenRow {
			tokens = List.copyOf(tokens);
			removedTokens = List.copyOf(removedTokens);
		}
	}

	/**
	 * A token with the position and offsets reported by the chain.
	 *
	 * @param term the emitted term
	 * @param startOffset inclusive start in the NFC text
	 * @param endOffset exclusive end in the NFC text
	 * @param position zero-based position in this row, including gaps left by removed tokens
	 * @param wordPosition position of its source token in the last splitting row, or -1 if no span matches
	 */
	public record StepToken(@Nonnull String term, int startOffset, int endOffset, int position, int wordPosition) {}

	/**
	 * An original search word, including its split parts, and its exact-match outcome.
	 *
	 * @param surface the original word, or the splitting term for offsets outside the NFC text
	 * @param startOffset inclusive start in the NFC search text
	 * @param endOffset exclusive end in the NFC search text
	 * @param alternatives groups of exact alternatives for the original word, then for each of its parts
	 * @param outcome the exact-match result against the index text
	 */
	public record SearchWord(
		@Nonnull String surface,
		int startOffset,
		int endOffset,
		@Nonnull List<List<String>> alternatives,
		@Nonnull WordMatch outcome
	) {
		/**
		 * Freezes the alternatives of the original word and of each part.
		 *
		 * @param surface the surface of the original word
		 * @param startOffset inclusive start in the NFC search text
		 * @param endOffset exclusive end in the NFC search text
		 * @param alternatives groups of exact alternatives for the word and its parts
		 * @param outcome the exact-match result against the index text
		 */
		public SearchWord {
			alternatives = List.copyOf(alternatives.stream().map(List::copyOf).toList());
		}
	}

	/** Exact-match outcomes for an original search word. */
	public enum WordMatch {
		/** The index contains an alternative of the word or one of its split parts. */
		FOUND,
		/** The search kept the word, but the index contains none of its alternatives. */
		NOT_FOUND,
		/** The search dropped the word and all its parts. */
		DROPPED
	}
}
