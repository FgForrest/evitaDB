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

import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SearchWord;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SideRows;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.StepToken;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TextRow;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TokenRow;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesTranslator;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesTranslator.QueryWords;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry.WalkthroughAnalyzers;
import io.evitadb.spi.analysis.FulltextAnalysisSide;
import io.evitadb.spi.analysis.FulltextAnalysisStepFactory;
import io.evitadb.spi.analysis.FulltextTextAnalysisStepFactory;
import io.evitadb.spi.analysis.FulltextWordsAnalysisStepFactory;
import org.apache.lucene.analysis.Analyzer;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import static io.evitadb.api.requestResponse.schema.FulltextAnalyzerSchemaContract.MAX_SAMPLE_LENGTH;
import static io.evitadb.index.fulltext.FulltextPhaseOneScorer.MAX_QUERY_TOKENS;

/** Runs successive prefixes of a named fulltext analyzer against sample text. */
public final class FulltextAnalyzerWalkthrough {
	/** Prevents instantiation of this utility. */
	private FulltextAnalyzerWalkthrough() {
	}

	/**
	 * Reports the steps of both sides and exact-term matches for each original search word.
	 *
	 * Both texts are limited to 1,000 UTF-16 code units before normalization and 255 original words of the
	 * production query split. Split parts do not count toward the limit. On the index side this is a size bound,
	 * and markup in an `html-text` input counts as words because the query split omits index-only text steps.
	 * The match verdict uses exact terms, without prefix or typo expansion.
	 *
	 * @param schema the catalog schema declaring analyzers, languages and resources
	 * @param steps the installed analysis providers
	 * @param analyzer the name of a built-in or declared analyzer
	 * @param locale the locale used to resolve the analyzer and language splitting
	 * @param indexText the text used on the index side
	 * @param searchText the text used on the search side, null to use the index text on both sides
	 * @return analysis rows for both texts and the search words' exact-match outcomes
	 * @throws EvitaInvalidUsageException when the analyzer is unknown, a text exceeds a limit or a prefix fails
	 */
	@Nonnull
	public static AnalyzerWalkthrough analyze(
		@Nonnull CatalogSchemaContract schema,
		@Nonnull AnalysisStepRegistry steps,
		@Nonnull String analyzer,
		@Nonnull Locale locale,
		@Nonnull String indexText,
		@Nullable String searchText
	) {
		checkLimit("index", indexText.length(), MAX_SAMPLE_LENGTH, "UTF-16 code units");
		if (searchText != null) {
			checkLimit("search", searchText.length(), MAX_SAMPLE_LENGTH, "UTF-16 code units");
		}
		final ResolvedFulltextAnalyzer resolved = ResolvedFulltextAnalyzer.resolve(schema, analyzer, locale);
		final FulltextChainCompiler compiler = new FulltextChainCompiler(steps);
		final QueryWords queryWords;
		final ResolvedFulltextAnalyzer querySplit = new ResolvedFulltextAnalyzer(
			analyzer, resolved.text(), resolved.splitting(), List.of(), resolved.context()
		);
		try (final FulltextAnalyzer splitting = new FulltextAnalyzer(
			analyzer, compiler.compileWalkthroughPrefix(querySplit, FulltextAnalysisSide.QUERY, false)
		)) {
			final QueryWords indexWords = TextMatchesTranslator.splitWordsForWalkthrough(splitting, indexText);
			checkLimit("index", indexWords.size(), MAX_QUERY_TOKENS, "words");
			queryWords = searchText == null ? indexWords :
				TextMatchesTranslator.splitWordsForWalkthrough(splitting, searchText);
			checkLimit("search", queryWords.size(), MAX_QUERY_TOKENS, "words");
		}
		final List<SearchWord> searchWords;
		try (final WalkthroughAnalyzers verdict = FulltextAnalyzerRegistry.compileWalkthrough(compiler, resolved)) {
			final CompiledFulltextAnalyzer compiled = verdict.analyzer();
			final Set<String> index = FulltextSelfMatch.indexTerms(compiled.indexSurface(), indexText);
			searchWords = TextMatchesTranslator.analyzeWords(compiled, queryWords, index).stream().map(word ->
				new SearchWord(word.surface(), word.startOffset(), word.endOffset(), word.alternatives(),
					FulltextSelfMatch.matchWord(word.alternatives(), index))
			).toList();
		}
		return new AnalyzerWalkthrough(
			analyzer, locale, ResolvedFulltextAnalyzer.phaseDefinitions(schema, analyzer, locale),
			walkSide(steps, compiler, resolved, FulltextAnalysisSide.INDEX, indexText, null),
			walkSide(steps, compiler, resolved, FulltextAnalysisSide.QUERY,
				searchText == null ? indexText : searchText, queryWords),
			searchWords
		);
	}

	/**
	 * Refuses a sample whose length or word count exceeds the corresponding bound.
	 *
	 * @param side the label of the offending input
	 * @param actual the measured size
	 * @param limit the maximum inclusive size
	 * @param unit the unit of measurement
	 */
	private static void checkLimit(@Nonnull String side, int actual, int limit, @Nonnull String unit) {
		if (actual > limit) {
			throw new EvitaInvalidUsageException(
				"The " + side + " text has " + actual + " " + unit + ". The limit is " + limit + "."
			);
		}
	}

	/**
	 * Evaluates the text, splitting and words prefixes of one side.
	 *
	 * @param steps the registry used to resolve which steps act on this side
	 * @param compiler the compiler for each prefix
	 * @param resolved the effective analyzer definition
	 * @param side the side being inspected
	 * @param text the original sample
	 * @param queryWords production query grouping for the search side, null for the index side
	 * @return the ordered rows of all three phases
	 */
	@Nonnull
	private static SideRows walkSide(
		@Nonnull AnalysisStepRegistry steps,
		@Nonnull FulltextChainCompiler compiler,
		@Nonnull ResolvedFulltextAnalyzer resolved,
		@Nonnull FulltextAnalysisSide side,
		@Nonnull String text,
		@Nullable QueryWords queryWords
	) {
		final String normalized = Normalizer.normalize(text, Normalizer.Form.NFC);
		final List<TextRow> textRows = walkTextRows(steps, compiler, resolved, side, text);
		final List<TokenRow> splittingRows = walkSplittingRows(compiler, resolved, side, text);
		final List<TokenRow> wordsRows = walkWordsRows(
			steps, compiler, resolved, side, text, splittingRows.getLast().tokens(), queryWords
		);
		return new SideRows(normalized, textRows, splittingRows, wordsRows);
	}

	/**
	 * Evaluates each text prefix of one side, recording the text it leaves or that the step does not act on the side.
	 *
	 * @param steps the registry used to resolve which steps act on this side
	 * @param compiler the compiler for each prefix
	 * @param resolved the effective analyzer definition
	 * @param side the side being inspected
	 * @param text the original sample
	 * @return one row per text step, in declaration order
	 */
	@Nonnull
	private static List<TextRow> walkTextRows(
		@Nonnull AnalysisStepRegistry steps,
		@Nonnull FulltextChainCompiler compiler,
		@Nonnull ResolvedFulltextAnalyzer resolved,
		@Nonnull FulltextAnalysisSide side,
		@Nonnull String text
	) {
		final List<TextRow> textRows = new ArrayList<>(resolved.text().size());
		for (int i = 0; i < resolved.text().size(); i++) {
			final AnalysisStep step = resolved.text().get(i);
			if (isSkipped(steps, step, side)) {
				textRows.add(new TextRow(step, true, null));
			} else {
				final ResolvedFulltextAnalyzer prefix = new ResolvedFulltextAnalyzer(
					resolved.analyzer(), resolved.text().subList(0, i + 1), List.of(), List.of(), resolved.context()
				);
				final List<StepToken> output = collectTokens(prefix, step, text,
					() -> compiler.compileTextPrefix(prefix, side));
				textRows.add(new TextRow(step, false, output.get(0).term()));
			}
		}
		return textRows;
	}

	/**
	 * Evaluates each splitting prefix of one side, then maps the tokens of every earlier row to the positions of the
	 * last row, which is the split the words phase receives.
	 *
	 * @param compiler the compiler for each prefix
	 * @param resolved the effective analyzer definition
	 * @param side the side being inspected
	 * @param text the original sample
	 * @return one row per splitting step, in declaration order, the last one holding the final split
	 */
	@Nonnull
	private static List<TokenRow> walkSplittingRows(
		@Nonnull FulltextChainCompiler compiler,
		@Nonnull ResolvedFulltextAnalyzer resolved,
		@Nonnull FulltextAnalysisSide side,
		@Nonnull String text
	) {
		final List<TokenRow> splittingRows = new ArrayList<>(resolved.splitting().size());
		for (int i = 0; i < resolved.splitting().size(); i++) {
			final AnalysisStep step = resolved.splitting().get(i);
			final ResolvedFulltextAnalyzer prefix = new ResolvedFulltextAnalyzer(
				resolved.analyzer(), resolved.text(), resolved.splitting().subList(0, i + 1),
				List.of(), resolved.context()
			);
			final List<StepToken> tokens = collectTokens(prefix, step, text,
				() -> compiler.compileWalkthroughPrefix(prefix, side, false));
			splittingRows.add(new TokenRow(step, false, tokens, List.of()));
		}
		final List<StepToken> split = splittingRows.getLast().tokens();
		for (int i = 0; i < splittingRows.size() - 1; i++) {
			final TokenRow row = splittingRows.get(i);
			splittingRows.set(i, new TokenRow(row.step(), false, assignWordPositions(row.tokens(), split), List.of()));
		}
		return splittingRows;
	}

	/**
	 * Evaluates each words prefix of one side, recording its tokens and those it removed from the preceding active
	 * row. The index side runs the prefix over the whole sample; the search side runs it over each term of the
	 * query split, as the query planner analyzes its words.
	 *
	 * @param steps the registry used to resolve which steps act on this side
	 * @param compiler the compiler for each prefix
	 * @param resolved the effective analyzer definition
	 * @param side the side being inspected
	 * @param text the original sample
	 * @param split tokens of the last splitting row, which supply the word positions
	 * @param queryWords production query grouping for the search side, null for the index side
	 * @return one row per words step, in declaration order
	 */
	@Nonnull
	private static List<TokenRow> walkWordsRows(
		@Nonnull AnalysisStepRegistry steps,
		@Nonnull FulltextChainCompiler compiler,
		@Nonnull ResolvedFulltextAnalyzer resolved,
		@Nonnull FulltextAnalysisSide side,
		@Nonnull String text,
		@Nonnull List<StepToken> split,
		@Nullable QueryWords queryWords
	) {
		List<StepToken> previous = split;
		final List<TokenRow> wordsRows = new ArrayList<>(resolved.words().size());
		for (int i = 0; i < resolved.words().size(); i++) {
			final AnalysisStep step = resolved.words().get(i);
			if (isSkipped(steps, step, side)) {
				wordsRows.add(new TokenRow(step, true, List.of(), List.of()));
			} else {
				final ResolvedFulltextAnalyzer prefix = new ResolvedFulltextAnalyzer(
					resolved.analyzer(), resolved.text(), resolved.splitting(),
					resolved.words().subList(0, i + 1), resolved.context()
				);
				final List<StepToken> tokens = queryWords == null
					? assignWordPositions(collectTokens(prefix, step, text,
						() -> compiler.compileWalkthroughPrefix(prefix, side, false)), split)
					: runPrefix(prefix, step, () -> compiler.compileWalkthroughPrefix(prefix, side, true),
						queryWords::analyzePrefix);
				wordsRows.add(new TokenRow(step, false, tokens, removedTokens(previous, tokens)));
				previous = tokens;
			}
		}
		return wordsRows;
	}

	/**
	 * Checks whether a text or words step excludes the current side.
	 *
	 * @param steps the registry of installed providers
	 * @param step the step being inspected
	 * @param side the side being inspected
	 * @return whether the step is skipped
	 */
	private static boolean isSkipped(
		@Nonnull AnalysisStepRegistry steps, @Nonnull AnalysisStep step, @Nonnull FulltextAnalysisSide side
	) {
		final FulltextAnalysisStepFactory factory = steps.resolveFulltext(step);
		if (factory instanceof FulltextTextAnalysisStepFactory text) {
			return !text.getSides().contains(side);
		}
		if (factory instanceof FulltextWordsAnalysisStepFactory words) {
			return !words.getSides().contains(side);
		}
		throw new EvitaInvalidUsageException("Analysis step `" + step.name() + "` has no text or words phase.");
	}

	/**
	 * Compiles, drives and closes a single prefix, recording every emitted token.
	 *
	 * @param prefix the analyzer definition whose prefix is compiled
	 * @param step the last step of the prefix
	 * @param text the original text to analyze
	 * @param compile the compiler for the selected type of prefix
	 * @return emitted tokens, provisionally using their own positions as word positions
	 */
	@Nonnull
	private static List<StepToken> collectTokens(
		@Nonnull ResolvedFulltextAnalyzer prefix,
		@Nonnull AnalysisStep step,
		@Nonnull String text,
		@Nonnull Supplier<Analyzer> compile
	) {
		return runPrefix(prefix, step, compile, chain -> {
			final List<StepToken> tokens = new ArrayList<>();
			final int[] position = {-1};
			chain.analyze(text, (term, surface, start, end, increment) -> {
				position[0] += increment;
				tokens.add(new StepToken(term, start, end, position[0], position[0]));
			});
			return tokens;
		});
	}

	/**
	 * Owns a prefix chain for one capture and reports the prefix endpoint on failure.
	 *
	 * @param <T> the captured output type
	 * @param prefix the analyzer definition whose prefix is compiled
	 * @param step the last step of the prefix
	 * @param compile the compiler for this type of prefix
	 * @param capture the operation that drives the compiled prefix
	 * @return the captured output
	 */
	@Nonnull
	private static <T> T runPrefix(
		@Nonnull ResolvedFulltextAnalyzer prefix, @Nonnull AnalysisStep step, @Nonnull Supplier<Analyzer> compile,
		@Nonnull Function<FulltextAnalyzer, T> capture
	) {
		try (final FulltextAnalyzer chain = new FulltextAnalyzer(prefix.analyzer(), compile.get())) {
			return capture.apply(chain);
		} catch (EvitaInvalidUsageException e) {
			final String context = "Cannot analyze the prefix ending at step `" + step.name() + "`: ";
			throw new EvitaInvalidUsageException(context + e.getPrivateMessage(), context + e.getPublicMessage(), e);
		}
	}

	/**
	 * Maps the tokens to positions in the last splitting row using their offsets.
	 *
	 * @param tokens output of the prefix
	 * @param split tokens of the last splitting row
	 * @return tokens with their original word positions assigned
	 */
	@Nonnull
	private static List<StepToken> assignWordPositions(
		@Nonnull List<StepToken> tokens, @Nonnull List<StepToken> split
	) {
		return tokens.stream().map(token -> new StepToken(
			token.term(), token.startOffset(), token.endOffset(), token.position(),
			wordPosition(token, split)
		)).toList();
	}

	/**
	 * Finds an exact split span, preferring the same position for repeated spans. If the span changed, falls
	 * back to the first split span containing the emitted token's start.
	 *
	 * @param token the emitted token and its position
	 * @param split tokens of the last splitting row in emission order
	 * @return the position of the matching split token, or -1 if no span matches
	 */
	private static int wordPosition(@Nonnull StepToken token, @Nonnull List<StepToken> split) {
		final int startOffset = token.startOffset();
		int exact = -1;
		int containing = -1;
		for (final StepToken word : split) {
			if (word.startOffset() == startOffset && word.endOffset() == token.endOffset()) {
				if (word.position() == token.position()) {
					return word.position();
				}
				if (exact == -1) {
					exact = word.position();
				}
			}
			if (containing == -1 && word.startOffset() <= startOffset && startOffset < word.endOffset()) {
				containing = word.position();
			}
		}
		return exact == -1 ? containing : exact;
	}

	/**
	 * Compares successive active rows by original word position and offsets.
	 *
	 * @param previous tokens emitted through the preceding active step
	 * @param current tokens emitted through the current step
	 * @return preceding tokens whose word position and span are absent from this row
	 */
	@Nonnull
	private static List<StepToken> removedTokens(@Nonnull List<StepToken> previous, @Nonnull List<StepToken> current) {
		return previous.stream().filter(token -> current.stream().noneMatch(candidate ->
			candidate.wordPosition() == token.wordPosition() && candidate.startOffset() == token.startOffset() &&
				candidate.endOffset() == token.endOffset()
		)).toList();
	}
}
