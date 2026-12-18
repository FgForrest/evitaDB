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

import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.PhaseDefinitions;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SearchWord;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SideRows;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.StepToken;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TextRow;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TokenRow;
import io.evitadb.api.requestResponse.schema.builder.InternalCatalogSchemaBuilder;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesTranslator;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesTranslator.AnalyzedQueryWord;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesTranslator.QueryWords;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.spi.analysis.*;
import io.evitadb.test.fulltext.FulltextAnalysisTestSupport;
import org.apache.lucene.analysis.CharFilter;
import org.apache.lucene.analysis.FilteringTokenFilter;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.FilterReader;
import java.io.IOException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.WordMatch.*;
import static io.evitadb.spi.analysis.FulltextAnalysisSide.INDEX;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the walkthrough with real schema declarations and installed analysis steps. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@Tag(SCHEMA)
@DisplayName("Fulltext analyzer walkthrough")
class FulltextAnalyzerWalkthroughTest {
	private static final String ENGLISH_SAMPLE = "The Runner's leather jackets";
	/**
	 * Samples covering markup and entities, decomposed accents, hyphen joins, apostrophes and elisions, word-number
	 * tokens, emoji, Czech folded stop words, an all-stop-word text and empty input.
	 */
	private static final List<String> EDGE_SAMPLES = List.of(
		ENGLISH_SAMPLE,
		"<p>Černé kožené <b>bundy</b> &amp; kabáty</p>",
		"není skladem formáty",
		"iPhone15 Galaxy-S24 USB-C 4K",
		"CAFÉ e-́ l'homme d'affaires",
		"😀 smile 😀",
		"the and",
		""
	);
	private static final Locale CZECH = Locale.forLanguageTag("cs");
	private static final CatalogSchemaContract CUSTOM_SCHEMA = new InternalCatalogSchemaBuilder(
		FulltextAnalysisTestSupport.SCHEMA
	)
		.withFulltextResource("clothes", synonymList(synonymGroup("jacket", "coat")))
		.withFulltextAnalyzer("clothing", a -> a.words(lowercase(), synonyms(resource("clothes"))))
		.withFulltextAnalyzer("joined", a -> a.text(removeCharacters("-")).words(lowercase()))
		.withFulltextAnalyzer("joined-html", a -> a.basedOn("html-text").text(htmlStrip(), removeCharacters("-")))
		.withFulltextLanguage("en", l -> l.wordNumberSplit())
		.toInstance();

	private final AnalysisStepRegistry steps = new AnalysisStepRegistry();

	/** Runs the walkthrough on the base schema. */
	@Nonnull
	private AnalyzerWalkthrough walk(
		@Nonnull String name, @Nonnull Locale locale, @Nonnull String index, @Nullable String search
	) {
		return FulltextAnalyzerWalkthrough.analyze(
			FulltextAnalysisTestSupport.SCHEMA, this.steps, name, locale, index, search
		);
	}

	/** Returns the ordered terms emitted by the row. */
	@Nonnull
	private static List<String> terms(@Nonnull TokenRow row) {
		return row.tokens().stream().map(StepToken::term).toList();
	}

	/** Resolution and the separate phases of a diagnostic run. */
	@Nested
	@DisplayName("Resolved steps")
	class ResolvedSteps {
		/** A single input supplies both sides, including the original search surfaces. */
		@Test
		@DisplayName("Walks the built-in English analyzer for one input")
		void shouldWalkBuiltInEnglishAnalyzerWhenGivenOneText() {
			final AnalyzerWalkthrough result = walk("text", Locale.ENGLISH, ENGLISH_SAMPLE, null);
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ROOT, Locale.ENGLISH), result.phaseDefinitions());
			for (final SideRows side : List.of(result.indexSide(), result.searchSide())) {
				assertEquals(ENGLISH_SAMPLE, side.normalizedText());
				assertTrue(side.textRows().isEmpty());
				assertEquals(
					List.of("english-possessive", "lowercase", "stop-words", "english-stemming"),
					side.wordsRows().stream().map(TokenRow::step).map(AnalysisStep::name).toList()
				);
				assertEquals(List.of("The", "Runner", "leather", "jackets"), terms(side.wordsRows().get(0)));
				assertEquals(List.of(new StepToken("the", 0, 3, 0, 0)), side.wordsRows().get(2).removedTokens());
			}
			assertEquals(List.of("The", "Runner's", "leather", "jackets"),
				result.searchWords().stream().map(SearchWord::surface).toList());
			assertEquals(List.of(DROPPED, FOUND, FOUND, FOUND),
				result.searchWords().stream().map(SearchWord::outcome).toList());
		}

		/** A schema declaration alone is enough and exposes offsets against NFC. */
		@Test
		@DisplayName("Walks a custom analyzer that no searchable field uses")
		void shouldWalkCustomAnalyzerWhenNoFieldUsesIt() {
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				CUSTOM_SCHEMA, FulltextAnalyzerWalkthroughTest.this.steps, "joined", Locale.ROOT, "CAFE\u0301-X", null
			);
			assertEquals("joined", result.analyzer());
			assertEquals("CAFÉ-X", result.indexSide().normalizedText());
			assertEquals(List.of(new TextRow(removeCharacters("-"), false, "CAFÉX")), result.indexSide().textRows());
			assertEquals(List.of(new StepToken("caféx", 0, 6, 0, 0)),
				result.indexSide().wordsRows().getFirst().tokens());
			assertEquals(List.of(new SearchWord("CAFÉ-X", 0, 6, List.of(List.of("caféx")), FOUND)),
				result.searchWords());
		}

		/** Both-sided text changes run even when an earlier step is skipped on search. */
		@Test
		@DisplayName("Reports the index-only HTML stripping and both-sided character removal")
		void shouldReportTextStepsPerSideWhenOneActsOnIndexOnly() {
			final AnalyzerWalkthrough html = walk("html-text", Locale.ENGLISH, "<b>Coat</b>", null);
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ROOT, Locale.ENGLISH), html.phaseDefinitions());
			assertEquals(List.of(new TextRow(htmlStrip(), false, "Coat")), html.indexSide().textRows());
			assertEquals(List.of(new TextRow(htmlStrip(), true, null)), html.searchSide().textRows());
			final AnalyzerWalkthrough joined = FulltextAnalyzerWalkthrough.analyze(
				CUSTOM_SCHEMA, FulltextAnalyzerWalkthroughTest.this.steps, "joined-html", Locale.ROOT,
				"<b>Lea-ther</b>", null
			);
			assertEquals(List.of(
				new TextRow(htmlStrip(), false, "Lea-ther"),
				new TextRow(removeCharacters("-"), false, "Leather")
			), joined.indexSide().textRows());
			assertEquals(List.of(
				new TextRow(htmlStrip(), true, null),
				new TextRow(removeCharacters("-"), false, "<b>Leather</b>")
			), joined.searchSide().textRows());
		}

		/** Word-number parts remain attached to one original search word. */
		@Test
		@DisplayName("Keeps each word-number part's splitting position in later rows")
		void shouldReportSplittingRowsWhenLanguageSplitsWordsAndNumbers() {
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				CUSTOM_SCHEMA, FulltextAnalyzerWalkthroughTest.this.steps, "joined", Locale.ENGLISH, "iPhone15", null
			);
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ENGLISH, Locale.ROOT), result.phaseDefinitions());
			assertTrue(result.toString().startsWith(
				"joined (en)  text: all languages · splitting: en · words: all languages\n"
			));
			for (final SideRows side : List.of(result.indexSide(), result.searchSide())) {
				assertFalse(side.textRows().getFirst().skipped());
				assertEquals("iPhone15", side.textRows().getFirst().text());
				assertEquals(List.of(new StepToken("iPhone15", 0, 8, 0, 0)),
					side.splittingRows().getFirst().tokens());
				assertEquals(List.of(
					new StepToken("iPhone15", 0, 8, 0, 0),
					new StepToken("iPhone", 0, 6, 0, 0),
					new StepToken("15", 6, 8, 1, 1)
				), side.splittingRows().getLast().tokens());
				assertEquals(List.of(
					new StepToken("iphone15", 0, 8, 0, 0),
					new StepToken("iphone", 0, 6, 0, 0),
					new StepToken("15", 6, 8, 1, 1)
				), side.wordsRows().getLast().tokens());
			}
			assertEquals(List.of(new SearchWord("iPhone15", 0, 8,
				List.of(List.of("iphone15"), List.of("iphone"), List.of("15")), FOUND)), result.searchWords());
		}

		/** An unknown analyzer retains the production resolver error. */
		@Test
		@DisplayName("Refuses an unknown analyzer by name")
		void shouldRefuseWhenAnalyzerIsUnknown() {
			final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
				() -> walk("missing", Locale.ENGLISH, "coat", null));
			assertTrue(error.getMessage().contains("missing"));
		}

		/** An empty override wins, and an all-languages phase takes precedence over an inherited override. */
		@Test
		@DisplayName("Reports the sources of an empty override and an all-languages phase that hides a base override")
		void shouldReportWinningDefinitionsWhenOverrideIsEmptyAndBaseIsShadowed() {
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("empty-english-text", a -> a.basedOn("text").text(removeCharacters("-"))
					.words(lowercase()).language("en", l -> l.text()))
				.toInstance();
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				schema, FulltextAnalyzerWalkthroughTest.this.steps, "empty-english-text", Locale.ENGLISH, "A-B", null
			);
			assertEquals(new PhaseDefinitions(Locale.ENGLISH, Locale.ROOT, Locale.ROOT), result.phaseDefinitions());
			assertTrue(result.indexSide().textRows().isEmpty());
			assertEquals(List.of(lowercase()), result.indexSide().wordsRows().stream().map(TokenRow::step).toList());
		}

		/** A locale without an override uses the all-languages definition and standard splitting. */
		@Test
		@DisplayName("Uses the all-languages definition and default splitting for French")
		void shouldFallBackToAllLanguagesWhenLocaleHasNoDefinition() {
			final AnalyzerWalkthrough result = walk("text", Locale.FRENCH, "LE iPhone15", null);
			assertEquals(Locale.FRENCH, result.locale());
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ROOT, Locale.ROOT), result.phaseDefinitions());
			assertTrue(result.toString().startsWith(
				"text (fr)  text: all languages · splitting: all languages · words: all languages\n"
			));
			for (final SideRows side : List.of(result.indexSide(), result.searchSide())) {
				assertEquals(List.of(new TokenRow(standardTokenizer(), false, List.of(
					new StepToken("LE", 0, 2, 0, 0), new StepToken("iPhone15", 3, 11, 1, 1)
				), List.of())), side.splittingRows());
				assertEquals(List.of(new TokenRow(lowercase(), false, List.of(
					new StepToken("le", 0, 2, 0, 0), new StepToken("iphone15", 3, 11, 1, 1)
				), List.of())), side.wordsRows());
			}
		}

		/** The header keeps the requested regional tag while each definition is named by its language only. */
		@Test
		@DisplayName("Shows the requested regional locale beside the language of the definition it selects")
		void shouldShowRequestedLocaleBesideDefinitionLanguageWhenLocaleIsRegional() {
			final AnalyzerWalkthrough result = walk("text", Locale.forLanguageTag("cs-CZ"), "formaty", null);
			assertEquals(
				"text (cs-CZ)  text: all languages · splitting: all languages · words: cs",
				result.toString().lines().findFirst().orElseThrow()
			);
		}
	}

	/** Positions, removed tokens and exact matches. */
	@Nested
	@DisplayName("Word rows and exact matches")
	class WordRows {
		/** Leading and interior stop words leave gaps in the stream after filtering. */
		@Test
		@DisplayName("Keeps zero-based positions and the gaps removed words leave")
		void shouldNumberPositionsWhenWordsStepsRun() {
			final SideRows side = walk("text", Locale.ENGLISH, "The runner and jackets", null).indexSide();
			assertEquals(List.of(
				new StepToken("the", 0, 3, 0, 0), new StepToken("runner", 4, 10, 1, 1),
				new StepToken("and", 11, 14, 2, 2), new StepToken("jackets", 15, 22, 3, 3)
			), side.wordsRows().get(1).tokens());
			assertEquals(List.of(
				new StepToken("runner", 4, 10, 1, 1), new StepToken("jackets", 15, 22, 3, 3)
			), side.wordsRows().get(2).tokens());
			assertEquals(List.of(
				new StepToken("runner", 4, 10, 1, 1), new StepToken("jacket", 15, 22, 3, 3)
			), side.wordsRows().get(3).tokens());
		}

		/** Changes to spelling in place do not count as removals. */
		@Test
		@DisplayName("Lists only the tokens removed by each active step")
		void shouldListRemovedTokensWhenStepRemovesThem() {
			final AnalyzerWalkthrough result = walk("text", Locale.ENGLISH, "Coats and the jackets", null);
			for (final SideRows side : List.of(result.indexSide(), result.searchSide())) {
				assertEquals(List.of(new StepToken("and", 6, 9, 1, 1), new StepToken("the", 10, 13, 2, 2)),
					side.wordsRows().get(2).removedTokens());
				assertTrue(side.wordsRows().get(0).removedTokens().isEmpty());
				assertTrue(side.wordsRows().get(1).removedTokens().isEmpty());
				assertTrue(side.wordsRows().get(3).removedTokens().isEmpty());
			}
		}

		/** An all-stop-word sample produces no indexed terms and has no mandatory search words. */
		@Test
		@DisplayName("Reports all search words dropped for an all-stop-word sample")
		void shouldDropEverySearchWordWhenAllWordsAreRemoved() {
			final AnalyzerWalkthrough result = walk("text", Locale.ENGLISH, "the and", null);
			assertTrue(result.indexSide().wordsRows().get(2).tokens().isEmpty());
			assertTrue(result.indexSide().wordsRows().getLast().tokens().isEmpty());
			assertEquals(List.of(DROPPED, DROPPED), result.searchWords().stream().map(SearchWord::outcome).toList());
		}

		/** A search-only synonym can match the other text at the same position as the original term. */
		@Test
		@DisplayName("Shows a search-only synonym stacked at the original position")
		void shouldListSynonymsAtOnePositionWhenSearchSideExpands() {
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				CUSTOM_SCHEMA, FulltextAnalyzerWalkthroughTest.this.steps, "clothing", Locale.ROOT, "coat", "jacket"
			);
			assertEquals(new TokenRow(synonyms(resource("clothes")), true, List.of(), List.of()),
				result.indexSide().wordsRows().getLast());
			final TokenRow search = result.searchSide().wordsRows().getLast();
			assertFalse(search.skipped());
			assertEquals(List.of(new StepToken("jacket", 0, 6, 0, 0), new StepToken("coat", 0, 6, 0, 0)),
				search.tokens());
			assertTrue(search.removedTokens().isEmpty());
			assertTrue(result.toString().contains("synonyms  skipped\n"));
			assertTrue(result.toString().contains("synonyms  jacket|coat@0\n"));
			assertEquals(List.of(new SearchWord("jacket", 0, 6, List.of(List.of("jacket", "coat")), FOUND)),
				result.searchWords());
		}

		/** A bare Czech query can emit multiple interpretations of one word. */
		@Test
		@DisplayName("Shows Czech stem variants at one search position")
		void shouldListStemVariantsAtOnePositionWhenStemmerBranches() {
			final AnalyzerWalkthrough result = walk("text", CZECH, "formaty", null);
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ROOT, CZECH), result.phaseDefinitions());
			assertEquals(List.of(
				new StepToken("format", 0, 7, 0, 0),
				new StepToken("form", 0, 7, 0, 0),
				new StepToken("formaty", 0, 7, 0, 0)
			), result.searchSide().wordsRows().getLast().tokens());
		}

		/** The exact-match rule drops a folded stop word even when it survives the chain itself. */
		@Test
		@DisplayName("Drops an unrepresented folded Czech stop word after the chain")
		void shouldReportDroppedWhenFoldedStopWordIsUnknownToIndex() {
			final AnalyzerWalkthrough result = walk("text", CZECH, "skladem", "neni skladem");
			assertTrue(result.searchSide().wordsRows().getLast().tokens().stream()
				.anyMatch(t -> t.wordPosition() == 0));
			assertEquals(new SearchWord("neni", 0, 4, List.of(List.of()), DROPPED), result.searchWords().getFirst());
			assertEquals(FOUND, result.searchWords().getLast().outcome());
		}

		/** End rows agree with the production chains for surviving words, including Czech variant stems. */
		@Test
		@DisplayName("Agrees with the production index terms and exact query alternatives")
		void shouldAgreeWithProductionChainsWhenRowsEnd() {
			final String searchText = "neni skladem formaty";
			final AnalyzerWalkthrough result = walk("text", CZECH, "skladem", searchText);
			try (final FulltextAnalyzerRegistry registry =
					 new FulltextAnalyzerRegistry(FulltextAnalyzerWalkthroughTest.this.steps)) {
				final CompiledFulltextAnalyzer compiled = registry.getCompiledAnalyzer(
					FulltextAnalysisTestSupport.SCHEMA, "text", CZECH
				);
				final Set<String> index = FulltextSelfMatch.indexTerms(compiled.indexSurface(), "skladem");
				assertEquals(index, Set.copyOf(terms(result.indexSide().wordsRows().getLast())));
				final String[][][] alternatives = TextMatchesTranslator.analyzeAlternatives(
					compiled, searchText, index
				);
				assertEquals(3, alternatives.length);
				final List<StepToken> finalSearch = result.searchSide().wordsRows().getLast().tokens();
				assertEquals(List.of(DROPPED, FOUND, NOT_FOUND),
					result.searchWords().stream().map(SearchWord::outcome).toList());
				for (int i = 0; i < alternatives.length; i++) {
					final SearchWord word = result.searchWords().get(i);
					assertEquals(Arrays.stream(alternatives[i]).map(List::of).toList(), word.alternatives());
					if (word.outcome() != DROPPED) {
						final Set<String> finalTerms = finalSearch.stream().filter(token ->
							token.startOffset() == word.startOffset() && token.endOffset() == word.endOffset()
						).map(StepToken::term).collect(Collectors.toSet());
						assertEquals(Set.copyOf(word.alternatives().getFirst()), finalTerms);
					}
				}
			}
		}
		/** A query term is normalized after text operations and splitting, before its words steps run. */
		@Test
		@DisplayName("Recomposes a split term before the query words phase")
		void shouldRecomposeSearchTermWhenTextStepJoinsLetterAndAccent() {
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				CUSTOM_SCHEMA, FulltextAnalyzerWalkthroughTest.this.steps, "joined", Locale.ROOT, "é", "e-\u0301"
			);
			assertEquals(List.of(new StepToken("e\u0301", 0, 3, 0, 0)),
				result.searchSide().splittingRows().getLast().tokens());
			assertEquals(List.of(new StepToken("é", 0, 3, 0, 0)),
				result.searchSide().wordsRows().getLast().tokens());
			assertEquals(List.of(new SearchWord("e-\u0301", 0, 3, List.of(List.of("é")), FOUND)),
				result.searchWords());
		}

		/** A search word can match solely through a split part, with a gap from a preceding stop word. */
		@Test
		@DisplayName("Agrees with production for each split part and finds a match through one part")
		void shouldAgreeWithProductionWhenOnlyOnePartMatchesTheIndex() {
			final String searchText = "the iPhone15";
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				CUSTOM_SCHEMA, FulltextAnalyzerWalkthroughTest.this.steps, "text", Locale.ENGLISH, "15", searchText
			);
			try (final FulltextAnalyzerRegistry registry =
					 new FulltextAnalyzerRegistry(FulltextAnalyzerWalkthroughTest.this.steps)) {
				final CompiledFulltextAnalyzer compiled = registry.getCompiledAnalyzer(
					CUSTOM_SCHEMA, "text", Locale.ENGLISH
				);
				final Set<String> index = FulltextSelfMatch.indexTerms(compiled.indexSurface(), "15");
				assertEquals(Set.of("15"), index);
				assertEquals(index, Set.copyOf(terms(result.indexSide().wordsRows().getLast())));
				final String[][][] production = TextMatchesTranslator.analyzeAlternatives(compiled, searchText, index);
				assertEquals(2, production.length);
				assertEquals(production.length, result.searchWords().size());
				assertEquals(3, production[1].length);
				final List<StepToken> finalRow = result.searchSide().wordsRows().getLast().tokens();
				final List<StepToken> split = result.searchSide().splittingRows().getLast().tokens();
				assertEquals(List.of(DROPPED, FOUND), result.searchWords().stream().map(SearchWord::outcome).toList());
				assertEquals(List.of(), termsForSpan(finalRow, split.getFirst()));
				for (int part = 0; part < production[1].length; part++) {
					assertEquals(List.of(production[1][part]), termsForSpan(finalRow, split.get(part + 1)));
					assertEquals(List.of(production[1][part]), result.searchWords().getLast().alternatives().get(part));
				}
				assertEquals(List.of(
					new StepToken("iphone15", 4, 12, 1, 1), new StepToken("iphon", 4, 10, 1, 1),
					new StepToken("15", 10, 12, 2, 2)
				), finalRow);
			}
		}

		/** Finds the terms emitted for one split span. */
		@Nonnull
		private List<String> termsForSpan(@Nonnull List<StepToken> row, @Nonnull StepToken span) {
			return row.stream().filter(token ->
				token.startOffset() == span.startOffset() && token.endOffset() == span.endOffset()
			).map(StepToken::term).toList();
		}

		/**
		 * The walkthrough assembles its own chains, so its end rows and verdict must keep agreeing with the cached
		 * production chains of every built-in analyzer, whatever the locale or the shape of the sample.
		 *
		 * @param language the language tag of the locale, `root` for the all-languages definition
		 */
		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"root", "en", "cs", "de"})
		@DisplayName("Agrees with the production chains for each built-in analyzer and edge sample")
		void shouldAgreeWithProductionWhenBuiltInAnalyzerWalksEdgeSamples(@Nonnull String language) {
			final Locale locale = "root".equals(language) ? Locale.ROOT : Locale.forLanguageTag(language);
			try (final FulltextAnalyzerRegistry registry =
					 new FulltextAnalyzerRegistry(FulltextAnalyzerWalkthroughTest.this.steps)) {
				for (final String analyzer : List.of("text", "html-text")) {
					final CompiledFulltextAnalyzer compiled = registry.getCompiledAnalyzer(
						FulltextAnalysisTestSupport.SCHEMA, analyzer, locale
					);
					for (final String sample : EDGE_SAMPLES) {
						final String label = analyzer + " / " + language + " / [" + sample + "]";

						final AnalyzerWalkthrough result = walk(analyzer, locale, sample, null);

						final Set<String> index = FulltextSelfMatch.indexTerms(compiled.indexSurface(), sample);
						assertEquals(index, finalTerms(result.indexSide()), label);
						final String[][][] production = TextMatchesTranslator.analyzeAlternatives(
							compiled, sample, index
						);
						assertEquals(production.length, result.searchWords().size(), label);
						final Set<String> surviving = new HashSet<>();
						for (int i = 0; i < production.length; i++) {
							final SearchWord word = result.searchWords().get(i);
							assertEquals(Arrays.stream(production[i]).map(List::of).toList(), word.alternatives(),
								label);
							final FulltextSelfMatch.QueryMatch expected = switch (word.outcome()) {
								case FOUND -> FulltextSelfMatch.QueryMatch.MATCH;
								case NOT_FOUND -> FulltextSelfMatch.QueryMatch.MISS;
								case DROPPED -> FulltextSelfMatch.QueryMatch.EMPTY;
							};
							assertEquals(expected,
								FulltextSelfMatch.searchMatch(new String[][][]{production[i]}, index), label);
							word.alternatives().forEach(surviving::addAll);
						}
						assertTrue(finalTerms(result.searchSide()).containsAll(surviving), label);
					}
				}
			}
		}

		/**
		 * Collects the nonempty terms of the last step that acted on the side.
		 *
		 * @param side the rows of one side
		 * @return the distinct terms of the last active words row, or of the last splitting row when none acted
		 */
		@Nonnull
		private Set<String> finalTerms(@Nonnull SideRows side) {
			List<StepToken> last = side.splittingRows().getLast().tokens();
			for (final TokenRow row : side.wordsRows()) {
				if (!row.skipped()) {
					last = row.tokens();
				}
			}
			return last.stream().map(StepToken::term).filter(term -> !term.isEmpty()).collect(Collectors.toSet());
		}
	}

	/** Limits apply independently to the two inputs. */
	@Nested
	@DisplayName("Input limits")
	class WalkthroughLimits {
		/** Both sides accept inputs of exactly 1,000 UTF-16 code units. */
		@Test
		@DisplayName("Accepts both inputs at the UTF-16 length limit")
		void shouldAcceptTextWhenAtCharacterLimit() {
			final String index = "😀".repeat(200) + " ".repeat(600);
			final String search = "e\u0301".repeat(500);
			final AnalyzerWalkthrough result = walk("text", Locale.ROOT, index, search);
			assertEquals(index, result.indexSide().normalizedText());
			assertEquals("é".repeat(500), result.searchSide().normalizedText());
		}

		/** The UTF-16 limit is checked before normalization and analyzer resolution. */
		@Test
		@DisplayName("Refuses either input over the UTF-16 length limit")
		void shouldRefuseTextWhenOverCharacterLimit() {
			final String tooLong = "e\u0301".repeat(500) + "x";
			assertLimit("index", 1_001, 1_000, tooLong, "coat");
			assertLimit("search", 1_001, 1_000, "coat", tooLong);
			final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
				() -> walk("missing", Locale.ROOT, "", tooLong));
			assertTrue(error.getMessage().contains("search text"));
		}

		/** Split parts do not count toward the original-word limit. */
		@Test
		@DisplayName("Accepts both inputs with exactly 255 original words")
		void shouldAcceptTextWhenAtWordLimit() {
			final String splitWords = "a1 ".repeat(255).stripTrailing();
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				CUSTOM_SCHEMA, FulltextAnalyzerWalkthroughTest.this.steps, "joined", Locale.ENGLISH,
				splitWords, splitWords
			);
			assertEquals(255, result.searchWords().size());
			assertEquals(765, result.indexSide().splittingRows().getLast().tokens().size());
			assertEquals(765, result.searchSide().splittingRows().getLast().tokens().size());
		}

		/** The query-side split also supplies the word count for the index text. */
		@Test
		@DisplayName("Refuses either input with 256 original words and counts index markup")
		void shouldRefuseTextWhenOverWordLimit() {
			final String words = "a ".repeat(256).stripTrailing();
			assertLimit("index", 256, 255, words, "coat");
			assertLimit("search", 256, 255, "coat", words);
			final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
				() -> walk("html-text", Locale.ROOT, "<b>".repeat(256), "coat"));
			assertTrue(error.getMessage().contains("index text has 256 words"));
		}

		/** Verifies the limit diagnostic names the offending side and both sizes. */
		private void assertLimit(
			@Nonnull String side, int actual, int limit, @Nonnull String index, @Nonnull String search
		) {
			final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
				() -> walk("text", Locale.ROOT, index, search));
			assertTrue(error.getMessage().contains(side + " text has " + actual), error.getMessage());
			assertTrue(error.getMessage().contains("limit is " + limit), error.getMessage());
		}
	}

	/** Exercises provider behavior at the bounds of what a prefix can report. */
	@Nested
	@DisplayName("Third-party steps")
	class ProviderCases {
		/** A bad offset remains visible in both the rows and the exact-match result. */
		@Test
		@DisplayName("Keeps out-of-range offsets without trying to slice the input")
		void shouldKeepReportedOffsetsWhenTextProviderShiftsThemOutsideInput() {
			final String step = "shift-offsets";
			final FulltextTextAnalysisStepFactory provider = new FixtureTextProvider(step, (text, side) ->
				new CharFilter(text) {
					@Override
					protected int correct(int offset) {
						return offset + 10;
					}

					@Override
					public int read(@Nonnull char[] buffer, int start, int length) throws IOException {
						return this.input.read(buffer, start, length);
					}
				}
			);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("shifted", a -> a.text(textStep(step)).words(lowercase()))
				.toInstance();
			final AnalysisStepRegistry registry = registryWith(provider);
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				schema, registry, "shifted", Locale.ROOT, "Coat", null
			);
			assertEquals(new StepToken("coat", 10, 14, 0, 0),
				result.searchSide().wordsRows().getLast().tokens().getFirst());
			assertEquals(List.of(new SearchWord("Coat", 10, 14, List.of(List.of("coat")), FOUND)),
				result.searchWords());
			try (final FulltextAnalyzerRegistry production = new FulltextAnalyzerRegistry(registry)) {
				final CompiledFulltextAnalyzer compiled =
					production.getCompiledAnalyzer(schema, "shifted", Locale.ROOT);
				assertThrows(IndexOutOfBoundsException.class,
					() -> TextMatchesTranslator.analyzeAlternatives(compiled, "Coat", Set.of("coat")));
			}
		}

		/** A valid full chain may have an extension that requires a following step. */
		@Test
		@DisplayName("Names the provider that refuses a truncated chain")
		void shouldNameStepWhenProviderRefusesPrefix() {
			final String step = "requires-following-step";
			final EvitaInvalidUsageException refusal = new EvitaInvalidUsageException(
				"private placement details", "The following operations must appear together."
			);
			final FulltextWordsAnalysisStepFactory provider = new FixtureWordsProvider(step, () ->
				new FulltextWordsAnalysisOperation() {
					@Nonnull
					@Override
					public TokenStream wrap(@Nonnull TokenStream words, @Nonnull FulltextAnalysisSide side) {
						return words;
					}

					@Override
					public void verifyPlacement(@Nonnull FulltextWordsPlacement placement) {
						if (placement.following().size() == 1) {
							throw refusal;
						}
					}
				}
			);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("requires-neighbour", a -> a.words(wordsStep(step), lowercase(), asciiFolding()))
				.toInstance();
			final AnalysisStepRegistry registry = registryWith(provider);
			final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
				() -> FulltextAnalyzerWalkthrough.analyze(
					schema, registry, "requires-neighbour", Locale.ROOT, "Coat", null
				));
			final String publicMessage = error.getPublicMessage();
			assertAll(
				() -> assertTrue(publicMessage.contains(step), publicMessage),
				() -> assertTrue(publicMessage.contains("ending at step `lowercase`"), publicMessage),
				() -> assertTrue(publicMessage.contains("must appear together"), publicMessage),
				() -> assertFalse(publicMessage.contains("private placement details"), publicMessage),
				() -> assertTrue(error.getMessage().contains("private placement details"), error.getMessage()),
				() -> assertSame(refusal, error.getCause().getCause())
			);
			final CatalogSchemaContract rejected = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("rejected-placement", a -> a.words(wordsStep(step), lowercase()))
				.toInstance();
			final ResolvedFulltextAnalyzer resolved = ResolvedFulltextAnalyzer.resolve(
				rejected, "rejected-placement", Locale.ROOT
			);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registry);
			assertAll(
				() -> assertSame(refusal, assertThrows(EvitaInvalidUsageException.class, () -> {
					try (final FulltextAnalyzer chain =
							 new FulltextAnalyzer("rejected", compiler.compile(resolved, INDEX))) {
						// A refused placement must never produce a chain.
					}
				})),
				() -> {
					final InvalidSchemaMutationException validation = assertThrows(InvalidSchemaMutationException.class,
						() -> FulltextAnalyzerValidator.validate(registry, rejected));
					assertEquals("Fulltext analyzer `rejected-placement` cannot analyze the all-languages definition"
						+ " on the index side: private placement details", validation.getMessage());
				}
			);
		}

		/** A stream-level filter sees one token per invocation on the query side. */
		@Test
		@DisplayName("Resets the query words prefix for each split term")
		void shouldKeepBothSearchTermsWhenAProviderOnlyEmitsTheFirstPerReset() {
			final String step = "first-per-reset";
			final AnalysisStepRegistry registry = registryWith(new FixtureWordsProvider(step, () ->
				(words, side) -> new TokenFilter(words) {
					private boolean first;

					@Override
					public void reset() throws IOException {
						super.reset();
						this.first = true;
					}

					@Override
					public boolean incrementToken() throws IOException {
						if (this.first) {
							this.first = false;
							return this.input.incrementToken();
						}
						return false;
					}
				}
			));
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("first-per-term", a -> a.words(wordsStep(step)))
				.toInstance();
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				schema, registry, "first-per-term", Locale.ROOT, "coat jacket", null
			);
			assertEquals(List.of("coat"), terms(result.indexSide().wordsRows().getLast()));
			assertEquals(List.of(
				new StepToken("coat", 0, 4, 0, 0), new StepToken("jacket", 5, 11, 1, 1)
			), result.searchSide().wordsRows().getLast().tokens());
			assertEquals(List.of(FOUND, NOT_FOUND), result.searchWords().stream().map(SearchWord::outcome).toList());
		}

		/** Over-limit text is rejected before resolving words operations or constructing their streams. */
		@Test
		@DisplayName("Refuses either oversized sample before compiling or running any words step")
		void shouldRefuseBothOversizedInputsBeforeWordsStepsRun() {
			final String step = "track-word-compilation";
			final AtomicInteger creates = new AtomicInteger();
			final AtomicInteger wraps = new AtomicInteger();
			final AnalysisStepRegistry registry = registryWith(new FixtureWordsProvider(step, () -> {
				creates.incrementAndGet();
				return (words, side) -> {
					wraps.incrementAndGet();
					return words;
				};
			}));
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("tracked", a -> a.words(wordsStep(step)))
				.toInstance();
			final String longText = "x ".repeat(256);
			final EvitaInvalidUsageException index = assertThrows(EvitaInvalidUsageException.class,
				() -> FulltextAnalyzerWalkthrough.analyze(schema, registry, "tracked", Locale.ROOT, longText, "x"));
			final EvitaInvalidUsageException search = assertThrows(EvitaInvalidUsageException.class,
				() -> FulltextAnalyzerWalkthrough.analyze(schema, registry, "tracked", Locale.ROOT, "x", longText));
			assertTrue(index.getMessage().contains("index text has 256 words"));
			assertTrue(search.getMessage().contains("search text has 256 words"));
			assertEquals(0, creates.get());
			assertEquals(0, wraps.get());
		}

		/** Walkthrough prefixes release their latest successful wrappers on failure. */
		@Test
		@DisplayName("Closes acquired reader and stream wrappers and suppresses close failures")
		void shouldClosePartialChainsWhenALaterProviderThrows() {
			final AtomicInteger openedReaders = new AtomicInteger();
			final AtomicInteger closedReaders = new AtomicInteger();
			final AtomicInteger streams = new AtomicInteger();
			final IOException closeFailure = new IOException("close failed");
			final IllegalStateException textFailure = new IllegalStateException("text assembly failed");
			final IllegalStateException wordFailure = new IllegalStateException("words assembly failed");
			final AnalysisStepRegistry registry = registryWith(
				new FixtureTextProvider("track-reader", (reader, side) -> {
					openedReaders.incrementAndGet();
					return new FilterReader(reader) {
						@Override
						public void close() throws IOException {
							closedReaders.incrementAndGet();
							super.close();
							throw closeFailure;
						}
					};
				}),
				new FixtureTextProvider("fail-reader", (reader, side) -> { throw textFailure; }),
				new FixtureWordsProvider("track-stream", () -> (words, side) -> new TokenFilter(words) {
					@Override
					public boolean incrementToken() throws IOException {
						return this.input.incrementToken();
					}

					@Override
					public void close() throws IOException {
						streams.incrementAndGet();
						super.close();
						throw closeFailure;
					}
				}),
				new FixtureWordsProvider("fail-stream", () -> (words, side) -> { throw wordFailure; })
			);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("reader-failure", a -> a.text(textStep("track-reader"), textStep("fail-reader")))
				.withFulltextAnalyzer("stream-failure", a -> a.words(
					wordsStep("track-stream"), wordsStep("fail-stream")
				))
				.withFulltextAnalyzer("mixed-failure", a -> a.text(textStep("track-reader"))
					.words(wordsStep("fail-stream")))
				.toInstance();
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registry);
			final ResolvedFulltextAnalyzer resolved = ResolvedFulltextAnalyzer.resolve(
				schema, "reader-failure", Locale.ROOT
			);
			try (final FulltextAnalyzer prefix = new FulltextAnalyzer("reader-failure",
				compiler.compileTextPrefix(resolved, INDEX))) {
				assertSame(textFailure, assertThrows(IllegalStateException.class,
					() -> prefix.analyze("coat", (term, surface, start, end, increment) -> {})));
			}

			final ResolvedFulltextAnalyzer streamProfile = ResolvedFulltextAnalyzer.resolve(
				schema, "stream-failure", Locale.ROOT
			);
			final ResolvedFulltextAnalyzer mixedProfile = ResolvedFulltextAnalyzer.resolve(
				schema, "mixed-failure", Locale.ROOT
			);
			try (final FulltextAnalyzer streamPrefix = new FulltextAnalyzer(
					"stream-failure", compiler.compileWalkthroughPrefix(streamProfile, INDEX, false));
				 final FulltextAnalyzer mixedPrefix = new FulltextAnalyzer(
					"mixed-failure", compiler.compileWalkthroughPrefix(mixedProfile, INDEX, false))) {
				assertSame(wordFailure, assertThrows(IllegalStateException.class,
					() -> FulltextSelfMatch.indexTerms(streamPrefix, "coat")));
				final int previousOpens = openedReaders.get();
				assertSame(wordFailure, assertThrows(IllegalStateException.class,
					() -> FulltextSelfMatch.indexTerms(mixedPrefix, "coat")));
				assertEquals(previousOpens + 1, openedReaders.get());
				assertEquals(openedReaders.get(), closedReaders.get());
			}
			assertAll(
				() -> assertEquals(2, closedReaders.get()),
				() -> assertEquals(openedReaders.get(), closedReaders.get()),
				() -> assertArrayEquals(new Throwable[]{closeFailure}, textFailure.getSuppressed()),
				() -> assertEquals(1, streams.get()),
				() -> assertArrayEquals(
					new Throwable[]{closeFailure, closeFailure}, wordFailure.getSuppressed()
				)
			);
		}

		/**
		 * A public walkthrough closes the index reader when verdict assembly or reset fails.
		 *
		 * @param failOnReset whether to fail in reset instead of during assembly
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Closes the index verdict after assembly or reset fails")
		void shouldCloseVerdictResourcesWhenIndexStreamFailsAfterQuerySplit(boolean failOnReset) {
			final List<String> events = new ArrayList<>();
			final IllegalStateException failure = new IllegalStateException("index verdict failure");
			final IOException closeFailure = new IOException("index reader close");
			final AnalysisStepRegistry registry = registryWith(
				new FixtureTextProvider("track-verdict-reader", (reader, side) -> {
					events.add("open " + side);
					return new FilterReader(reader) {
						@Override
						public void close() throws IOException {
							events.add("close " + side);
							super.close();
							if (failOnReset && side == INDEX) {
								throw closeFailure;
							}
						}
					};
				}),
				new FixtureWordsProvider("track-verdict-stream", () -> (words, side) -> new TokenFilter(words) {
					@Override
					public boolean incrementToken() throws IOException {
						return this.input.incrementToken();
					}

					@Override
					public void close() throws IOException {
						events.add("close stream");
						super.close();
					}
				}),
				new FixtureWordsProvider("fail-index-verdict", () -> (words, side) -> {
					if (side == INDEX) {
						if (!failOnReset) {
							throw failure;
						}
						return new TokenFilter(words) {
							/**
							 * Fails before the tokenizer can activate the reader.
							 *
							 * @throws IllegalStateException the configured reset failure
							 */
							@Override
							public void reset() {
								throw failure;
							}

							/**
							 * Delegates token iteration to the preceding stream.
							 *
							 * @return whether the preceding stream emitted a token
							 * @throws IOException if the input cannot be read
							 */
							@Override
							public boolean incrementToken() throws IOException {
								return this.input.incrementToken();
							}
						};
					}
					return words;
				})
			);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("verdict-failure", a -> a.text(textStep("track-verdict-reader"))
					.words(wordsStep("track-verdict-stream"), wordsStep("fail-index-verdict")))
				.toInstance();
			assertSame(failure, assertThrowsExactly(IllegalStateException.class, () ->
				FulltextAnalyzerWalkthrough.analyze(schema, registry, "verdict-failure", Locale.ROOT, "coat", null)
			));
			assertEquals(List.of("open QUERY", "close QUERY", "open INDEX", "close stream", "close INDEX"), events);
			assertArrayEquals(failOnReset ? new Throwable[]{closeFailure} : new Throwable[0], failure.getSuppressed());
		}

		/** A component reused after successful reset still owns the next call's pending reader. */
		@Test
		@DisplayName("Closes each reader once when a reused stream fails before tokenizer reset")
		void shouldClosePendingReaderWhenReusedComponentsFailToReset() {
			final AtomicInteger opened = new AtomicInteger();
			final AtomicInteger closed = new AtomicInteger();
			final AtomicInteger assembled = new AtomicInteger();
			final AtomicBoolean failOnReset = new AtomicBoolean();
			final IllegalStateException failure = new IllegalStateException("reused stream reset");
			final AnalysisStepRegistry registry = registryWith(
				new FixtureTextProvider("track-reused-reader", (reader, side) -> {
					opened.incrementAndGet();
					return new FilterReader(reader) {
						/**
						 * Counts closure of the text reader.
						 *
						 * @throws IOException if the input fails to close
						 */
						@Override
						public void close() throws IOException {
							closed.incrementAndGet();
							super.close();
						}
					};
				}),
				new FixtureWordsProvider("track-reused-components", () -> (words, side) -> {
					assembled.incrementAndGet();
					return new TokenFilter(words) {
						/**
						 * Fails before reset can reach the tokenizer on the second call.
						 *
						 * @throws IOException if the input fails to reset
						 */
						@Override
						public void reset() throws IOException {
							if (failOnReset.get()) {
								throw failure;
							}
							super.reset();
						}

						/**
						 * Advances the reused chain.
						 *
						 * @return whether the input emitted a token
						 * @throws IOException if the input cannot be read
						 */
						@Override
						public boolean incrementToken() throws IOException {
							return this.input.incrementToken();
						}
					};
				})
			);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("track-reused", a -> a.text(textStep("track-reused-reader"))
					.words(wordsStep("track-reused-components")))
				.toInstance();
			final ResolvedFulltextAnalyzer resolved = ResolvedFulltextAnalyzer.resolve(
				schema, "track-reused", Locale.ROOT
			);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registry);
			try (final FulltextAnalyzer prefix = new FulltextAnalyzer(
				"track-reused", compiler.compileWalkthroughPrefix(resolved, INDEX, false)
			)) {
				assertEquals(Set.of("coat"), FulltextSelfMatch.indexTerms(prefix, "coat"));
				assertEquals(1, closed.get());
				failOnReset.set(true);
				assertSame(failure, assertThrowsExactly(IllegalStateException.class,
					() -> FulltextSelfMatch.indexTerms(prefix, "shoe")));
			}
			assertEquals(1, assembled.get());
			assertEquals(2, opened.get());
			assertEquals(2, closed.get());
		}

		/** A cold call acquires the reader before token components, which the next call reuses. */
		@Test
		@DisplayName("Wraps text before building cold token components and only wraps text on reuse")
		void shouldPreserveProviderOrderWhenComponentsAreColdAndReused() {
			final List<String> calls = new ArrayList<>();
			final AnalysisStepRegistry registry = registryWith(
				new FixtureTextProvider("track-order-text", (reader, side) -> {
					calls.add("text");
					return reader;
				}),
				new FixtureTokenizerProvider("track-order-tokenizer", () -> {
					calls.add("tokenizer");
					return new KeywordTokenizer();
				}),
				new FixtureWordsProvider("track-order-words", () -> (words, side) -> {
					calls.add("words");
					return words;
				})
			);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextLanguage("en", l -> l.tokenizer(tokenizerStep("track-order-tokenizer")))
				.withFulltextAnalyzer("track-order", a -> a.text(textStep("track-order-text"))
					.words(wordsStep("track-order-words")))
				.toInstance();
			try (final FulltextAnalyzerRegistry production = new FulltextAnalyzerRegistry(registry)) {
				final CompiledFulltextAnalyzer compiled =
					production.getCompiledAnalyzer(schema, "track-order", Locale.ENGLISH);
				assertEquals(Set.of("coat"), FulltextSelfMatch.indexTerms(compiled.indexSurface(), "coat"));
				assertEquals(Set.of("shoe"), FulltextSelfMatch.indexTerms(compiled.indexSurface(), "shoe"));
				assertEquals(List.of("text", "tokenizer", "words", "text"), calls);
			}
		}

		/** The query grouping merges equal spans for matching while rows retain all source positions. */
		@Test
		@DisplayName("Keeps equal-span occurrences at their own positions")
		void shouldRetainEachOccurrenceWhenSplitOffsetsAreEqual() {
			final String tokenizer = "equal-span-tokenizer";
			final AnalysisStepRegistry registry = registryWith(new FixtureTokenizerProvider(tokenizer, () ->
				new Tokenizer() {
					private final CharTermAttribute term = addAttribute(CharTermAttribute.class);
					private final OffsetAttribute offset = addAttribute(OffsetAttribute.class);
					private final PositionIncrementAttribute increment = addAttribute(PositionIncrementAttribute.class);
					private int next;

					@Override
					public void reset() throws IOException {
						super.reset();
						this.next = this.input.read() < 0 ? 3 : 0;
					}

					@Override
					public boolean incrementToken() {
						if (this.next == 3) {
							return false;
						}
						clearAttributes();
						this.term.append(this.next == 1 ? "B" : "A");
						this.offset.setOffset(0, 1);
						this.increment.setPositionIncrement(this.next == 1 ? 2 : 1);
						this.next++;
						return true;
					}
				}
			), new FixtureWordsProvider("drop-middle-occurrence", () -> (words, side) ->
				new FilteringTokenFilter(words) {
					private final CharTermAttribute term = addAttribute(CharTermAttribute.class);

					@Override
					protected boolean accept() {
						return !"b".contentEquals(this.term);
					}
				}
			));
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextLanguage("en", l -> l.tokenizer(tokenizerStep(tokenizer)))
				.withFulltextAnalyzer("equal-spans", a -> a.words(lowercase()))
				.withFulltextAnalyzer("equal-spans-drop", a -> a.words(
					lowercase(), wordsStep("drop-middle-occurrence")
				))
				.toInstance();
			final AnalyzerWalkthrough result = FulltextAnalyzerWalkthrough.analyze(
				schema, registry, "equal-spans", Locale.ENGLISH, "X", null
			);
			final List<StepToken> expected = List.of(
				new StepToken("a", 0, 1, 0, 0), new StepToken("b", 0, 1, 2, 2),
				new StepToken("a", 0, 1, 3, 3)
			);
			for (final SideRows side : List.of(result.indexSide(), result.searchSide())) {
				final TokenRow row = side.wordsRows().getLast();
				assertEquals(expected, row.tokens());
				assertTrue(row.removedTokens().isEmpty());
			}
			assertEquals(List.of(new SearchWord("X", 0, 1, List.of(List.of("a", "b")), FOUND)), result.searchWords());

			final AnalyzerWalkthrough dropped = FulltextAnalyzerWalkthrough.analyze(
				schema, registry, "equal-spans-drop", Locale.ENGLISH, "X", null
			);
			for (final SideRows side : List.of(dropped.indexSide(), dropped.searchSide())) {
				final TokenRow row = side.wordsRows().getLast();
				assertEquals(List.of(expected.getFirst(), expected.getLast()), row.tokens());
				assertEquals(List.of(expected.get(1)), row.removedTokens());
			}
		}

		/** A provider bug remains an internal error even if it is first raised in a prefix. */
		@Test
		@DisplayName("Keeps an unexpected placement error internal")
		void shouldPropagateInternalFailureWhenPrefixPlacementThrowsUnexpectedly() {
			final String step = "broken-placement";
			final IllegalStateException failure = new IllegalStateException("internal placement failure");
			final AnalysisStepRegistry registry = registryWith(new FixtureWordsProvider(step, () ->
				new FulltextWordsAnalysisOperation() {
					@Nonnull
					@Override
					public TokenStream wrap(@Nonnull TokenStream words, @Nonnull FulltextAnalysisSide side) {
						return words;
					}

					@Override
					public void verifyPlacement(@Nonnull FulltextWordsPlacement placement) {
						if (placement.isLast()) {
							throw failure;
						}
					}
				}
			));
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("broken-placement", a -> a.words(wordsStep(step), lowercase()))
				.toInstance();
			assertSame(failure, assertThrows(IllegalStateException.class, () -> FulltextAnalyzerWalkthrough.analyze(
				schema, registry, "broken-placement", Locale.ROOT, "coat", null
			)));
		}

		/** Folded stop preparation must close readers before and after the tokenizer accepts them. */
		@Test
		@DisplayName("Closes folded-stop preparation readers when text or word wrapping fails")
		void shouldCloseFoldedStopReadersWhenPreparationAssemblyFails() {
			final AtomicBoolean armed = new AtomicBoolean();
			final AtomicInteger readers = new AtomicInteger();
			final AtomicInteger streams = new AtomicInteger();
			final IOException readerClose = new IOException("preparation reader close");
			final IOException streamClose = new IOException("preparation stream close");
			final IllegalStateException textFailure = new IllegalStateException("preparation text wrap");
			final IllegalStateException wordsFailure = new IllegalStateException("preparation words wrap");
			final AnalysisStepRegistry registry = registryWith(
				new FixtureTextProvider("track-prepared-reader", (reader, side) -> new FilterReader(reader) {
					@Override
					public void close() throws IOException {
						if (armed.get()) {
							readers.incrementAndGet();
							super.close();
							throw readerClose;
						}
						super.close();
					}
				}),
				new FixtureTextProvider("fail-prepared-reader", (reader, side) -> { throw textFailure; }),
				new FixtureWordsProvider("track-prepared-stream", () -> (words, side) -> new TokenFilter(words) {
					@Override
					public boolean incrementToken() throws IOException {
						return this.input.incrementToken();
					}

					@Override
					public void close() throws IOException {
						super.close();
						if (armed.get()) {
							streams.incrementAndGet();
							throw streamClose;
						}
					}
				}),
				new FixtureWordsProvider("fail-prepared-stream", () -> (words, side) -> {
					if (armed.get()) {
						throw wordsFailure;
					}
					return words;
				})
			);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("folded-reader", a -> a.text(
					textStep("track-prepared-reader"), textStep("fail-prepared-reader")
				).words(stopWords(englishStopWords())))
				.withFulltextAnalyzer("folded-stream", a -> a.text(textStep("track-prepared-reader")).words(
					wordsStep("track-prepared-stream"), wordsStep("fail-prepared-stream"), stopWords(englishStopWords())
				))
				.toInstance();
			try (final FulltextAnalyzerRegistry production = new FulltextAnalyzerRegistry(registry)) {
				final CompiledFulltextAnalyzer text =
					production.getCompiledAnalyzer(schema, "folded-reader", Locale.ROOT);
				final CompiledFulltextAnalyzer words =
					production.getCompiledAnalyzer(schema, "folded-stream", Locale.ROOT);
				armed.set(true);
				assertSame(textFailure, assertThrows(IllegalStateException.class, () -> text.isFoldedStopWord("coat")));
				assertSame(wordsFailure,
					assertThrows(IllegalStateException.class, () -> words.isFoldedStopWord("coat")));
				assertAll(
					() -> assertEquals(2, readers.get()),
					() -> assertEquals(1, streams.get()),
					() -> assertEquals(Set.of(readerClose), Set.of(textFailure.getSuppressed())),
					() -> assertEquals(Set.of(readerClose, streamClose), Set.of(wordsFailure.getSuppressed()))
				);
			}
		}

		/** A provider may activate the reader before failing during words assembly. */
		@Test
		@DisplayName("Closes the active preparation reader once after an eager reset")
		void shouldClosePreparationReaderOnceWhenWrapperResetsThenThrows() {
			final AtomicBoolean armed = new AtomicBoolean();
			final AtomicInteger closes = new AtomicInteger();
			final IOException closeFailure = new IOException("active reader close");
			final IllegalStateException failure = new IllegalStateException("eager words assembly");
			final AnalysisStepRegistry registry = registryWith(
				new FixtureTextProvider("track-active-reader", (reader, side) -> new FilterReader(reader) {
					@Override
					public void close() throws IOException {
						closes.incrementAndGet();
						super.close();
						throw closeFailure;
					}
				}),
				new FixtureWordsProvider("eager-word-reset", () -> (words, side) -> {
					if (armed.get()) {
						try {
							words.reset();
						} catch (IOException e) {
							throw new IllegalStateException(e);
						}
						throw failure;
					}
					return words;
				})
			);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("eager-folded-stop", a -> a.text(textStep("track-active-reader"))
					.words(wordsStep("eager-word-reset"), stopWords(englishStopWords())))
				.toInstance();
			try (final FulltextAnalyzerRegistry production = new FulltextAnalyzerRegistry(registry)) {
				final CompiledFulltextAnalyzer analyzer =
					production.getCompiledAnalyzer(schema, "eager-folded-stop", Locale.ROOT);
				armed.set(true);
				assertSame(failure, assertThrows(IllegalStateException.class, () -> analyzer.isFoldedStopWord("coat")));
				assertEquals(1, closes.get());
				assertArrayEquals(new Throwable[]{closeFailure}, failure.getSuppressed());
			}
		}

		/** Strict analysis finishes every keyword invocation before starting folded-stop preparation. */
		@Test
		@DisplayName("Analyzes all strict query terms before preparing folded stops")
		void shouldKeepTwoPassScheduleWhenAnalyzingStrictAlternatives() {
			final List<String> calls = new ArrayList<>();
			final AnalysisStepRegistry registry = registryWith(
				new FixtureTextProvider("track-query-text", (reader, side) -> {
					calls.add("text");
					return reader;
				}),
				new FixtureWordsProvider("track-query-words", () -> (words, side) -> new TokenFilter(words) {
					@Override
					public boolean incrementToken() throws IOException {
						if (this.input.incrementToken()) {
							calls.add("word");
							return true;
						}
						return false;
					}
				})
			);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(FulltextAnalysisTestSupport.SCHEMA)
				.withFulltextAnalyzer("track-query", a -> a.text(textStep("track-query-text")).words(
					wordsStep("track-query-words"), stopWords(englishStopWords())
				))
				.toInstance();
			try (final FulltextAnalyzerRegistry production = new FulltextAnalyzerRegistry(registry)) {
				final CompiledFulltextAnalyzer compiled =
					production.getCompiledAnalyzer(schema, "track-query", Locale.ROOT);
				calls.clear();
				assertArrayEquals(new String[][][]{{{"coat"}}, {{"shoe"}}},
					TextMatchesTranslator.analyzeAlternatives(compiled, "coat shoe", Set.of("coat", "shoe")));
				assertEquals(List.of("text", "word", "word", "text", "word", "text", "word"), calls);
			}
		}

	}

	/**
	 * Installs real extensions alongside the shipped providers.
	 *
	 * @param extensions additional test providers
	 * @return the registry containing the shipped providers and the extensions
	 */
	@Nonnull
	static AnalysisStepRegistry registryWith(@Nonnull AnalysisStepFactory... extensions) {
		final List<AnalysisStepFactory> factories = new ArrayList<>(
			ServiceLoader.load(AnalysisStepFactory.class).stream().map(ServiceLoader.Provider::get).toList()
		);
		factories.addAll(List.of(extensions));
		return new AnalysisStepRegistry(factories);
	}

	/** Parameterless provider fixture shared by the reader and words extensions. */
	private abstract static class WalkthroughTestProvider implements AnalysisStepFactory {
		@Nonnull private final String name;

		/** Sets the provider name used by schema declarations. */
		WalkthroughTestProvider(@Nonnull String name) {
			this.name = name;
		}

		@Nonnull
		@Override
		public String getName() {
			return this.name;
		}

		@Nonnull
		@Override
		public List<AnalysisStepParameterDescriptor> getParameters() {
			return List.of();
		}

		@Override
		public void validate(@Nonnull Map<String, Serializable> parameters) {
		}

		@Nonnull
		public Set<String> getIndexSideParameters() {
			return Set.of();
		}

		public int getBehaviourVersion() {
			return 1;
		}
	}

	/** Exposes an in-memory reader wrapper as a real analysis provider. */
	private static final class FixtureTextProvider extends WalkthroughTestProvider
		implements FulltextTextAnalysisStepFactory {
		@Nonnull private final FulltextTextAnalysisOperation operation;

		/** Installs a test reader operation on both sides. */
		FixtureTextProvider(@Nonnull String name, @Nonnull FulltextTextAnalysisOperation operation) {
			super(name);
			this.operation = operation;
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(INDEX, FulltextAnalysisSide.QUERY);
		}

		@Nonnull
		@Override
		public FulltextTextAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return this.operation;
		}
	}

	/** Exposes a tokenizer created on demand by the compiler's components. */
	private static final class FixtureTokenizerProvider extends WalkthroughTestProvider
		implements FulltextTokenizerAnalysisStepFactory {
		@Nonnull private final FulltextTokenizerAnalysisOperation operation;

		/** Installs a fixture tokenizer. */
		FixtureTokenizerProvider(@Nonnull String name, @Nonnull FulltextTokenizerAnalysisOperation operation) {
			super(name);
			this.operation = operation;
		}

		@Nonnull
		@Override
		public FulltextTokenizerAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return this.operation;
		}
	}

	/** Exposes word operations built by the fixture when the compiler requests them. */
	static final class FixtureWordsProvider extends WalkthroughTestProvider
		implements FulltextWordsAnalysisStepFactory {
		@Nonnull private final Supplier<FulltextWordsAnalysisOperation> operations;
		@Nonnull private final Set<FulltextAnalysisSide> sides;

		/**
		 * Installs a test words operation factory on both sides.
		 *
		 * @param name the provider name
		 * @param operations the supplier called during operation creation
		 */
		FixtureWordsProvider(@Nonnull String name, @Nonnull Supplier<FulltextWordsAnalysisOperation> operations) {
			this(name, operations, Set.of(INDEX, FulltextAnalysisSide.QUERY));
		}

		/**
		 * Installs a test words operation factory on the requested sides.
		 *
		 * @param name the provider name
		 * @param operations the supplier called during operation creation
		 * @param sides the pipeline sides using the operation
		 */
		FixtureWordsProvider(
			@Nonnull String name,
			@Nonnull Supplier<FulltextWordsAnalysisOperation> operations,
			@Nonnull Set<FulltextAnalysisSide> sides
		) {
			super(name);
			this.operations = operations;
			this.sides = Set.copyOf(sides);
		}

		/**
		 * Returns the sides using this fixture provider.
		 *
		 * @return supported pipeline sides
		 */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return this.sides;
		}

		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return this.operations.get();
		}
	}

	/** Public text rows require an output exactly when a step acts. */
	@Test
	@DisplayName("Requires text only for active rows")
	void shouldRejectTextRowsWhenOutputContradictsSkippedFlag() {
		assertThrows(IllegalArgumentException.class, () -> new TextRow(htmlStrip(), false, null));
		assertThrows(IllegalArgumentException.class, () -> new TextRow(htmlStrip(), true, ""));
		assertEquals("", new TextRow(htmlStrip(), false, "").text());
		assertNull(new TextRow(htmlStrip(), true, null).text());
	}

	/** Two independent query runs yield equal values and leave the alternatives immutable. */
	@Test
	@DisplayName("Returns immutable query alternatives with value equality")
	void shouldReturnImmutableAlternativesWhenQueryRunsTwice() {
		try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(this.steps)) {
			final CompiledFulltextAnalyzer compiled = registry.getCompiledAnalyzer(
				FulltextAnalysisTestSupport.SCHEMA, "text", Locale.ROOT
			);
			final QueryWords first = TextMatchesTranslator.splitWordsForWalkthrough(compiled.textSplitting(), "coat");
			final QueryWords second = TextMatchesTranslator.splitWordsForWalkthrough(compiled.textSplitting(), "coat");
			final AnalyzedQueryWord word =
				TextMatchesTranslator.analyzeWords(compiled, first, Set.of("coat")).getFirst();
			assertEquals(word, TextMatchesTranslator.analyzeWords(compiled, second, Set.of("coat")).getFirst());
			assertThrows(UnsupportedOperationException.class, word.alternatives()::clear);
			assertThrows(UnsupportedOperationException.class, word.alternatives().getFirst()::clear);

			final List<String> terms = new ArrayList<>(List.of("coat"));
			final List<List<String>> parts = new ArrayList<>(List.of(terms));
			final AnalyzedQueryWord copied = new AnalyzedQueryWord("coat", 0, 4, parts);
			terms.clear();
			parts.clear();
			assertEquals(word, copied);
		}
	}

	/** The plain-text rendering exposes both sides and the search verdict in a fixed order. */
	@Test
	@DisplayName("Prints the full walkthrough as readable text")
	void shouldPrintReadableTextWhenConvertedToString() {
		assertEquals("""
			text (en)  text: all languages · splitting: all languages · words: en
			Index  The Runner's leather jackets
			  standard  The@0 Runner's@1 leather@2 jackets@3
			  english-possessive  The@0 Runner@1 leather@2 jackets@3
			  lowercase  the@0 runner@1 leather@2 jackets@3
			  stop-words  runner@1 leather@2 jackets@3  removed: the@0
			  english-stemming  runner@1 leather@2 jacket@3
			Search  The Runner's leather jackets
			  standard  The@0 Runner's@1 leather@2 jackets@3
			  english-possessive  The@0 Runner@1 leather@2 jackets@3
			  lowercase  the@0 runner@1 leather@2 jackets@3
			  stop-words  runner@1 leather@2 jackets@3  removed: the@0
			  english-stemming  runner@1 leather@2 jacket@3
			Search words
			  The [0,3)  DROPPED  (empty)
			  Runner's [4,12)  FOUND  runner
			  leather [13,20)  FOUND  leather
			  jackets [21,28)  FOUND  jacket
			""", walk("text", Locale.ENGLISH, ENGLISH_SAMPLE, null).toString());
	}
}
