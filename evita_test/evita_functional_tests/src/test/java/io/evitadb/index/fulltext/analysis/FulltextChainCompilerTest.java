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
import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.FulltextAnalyzerSchemaContract;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.api.requestResponse.schema.analysis.FulltextResourceContent;
import io.evitadb.api.requestResponse.schema.analysis.WordList;
import io.evitadb.api.requestResponse.schema.builder.InternalCatalogSchemaBuilder;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesTranslator;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.analysis.LowercaseAnalysisStepFactory;
import io.evitadb.spi.analysis.AnalysisStepFactory;
import io.evitadb.spi.analysis.AnalysisStepParameterDescriptor;
import io.evitadb.spi.analysis.FulltextAnalysisContext;
import io.evitadb.spi.analysis.FulltextAnalysisSide;
import io.evitadb.spi.analysis.FulltextAnalysisTrait;
import io.evitadb.spi.analysis.FulltextSplittingAnalysisOperation;
import io.evitadb.spi.analysis.FulltextSplittingAnalysisStepFactory;
import io.evitadb.spi.analysis.FulltextTextAnalysisOperation;
import io.evitadb.spi.analysis.FulltextTextAnalysisStepFactory;
import io.evitadb.spi.analysis.FulltextWordsAnalysisOperation;
import io.evitadb.spi.analysis.FulltextWordsAnalysisStepFactory;
import io.evitadb.spi.analysis.FulltextWordsPlacement.PlacedStep;
import io.evitadb.spi.analysis.FulltextWordsPlacement;
import io.evitadb.test.TestConstants;
import io.evitadb.test.fulltext.AnalyzedTerm;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.NamingConvention;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.FilteringTokenFilter;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.charfilter.MappingCharFilter;
import org.apache.lucene.analysis.charfilter.NormalizeCharMap;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.pattern.PatternReplaceFilter;
import org.apache.lucene.analysis.synonym.SynonymGraphFilter;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.KeywordAttribute;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttributeImpl;
import org.apache.lucene.util.Attribute;
import org.apache.lucene.util.AttributeFactory;
import org.apache.lucene.util.AttributeSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.io.BufferedReader;
import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.fulltext.FulltextAnalysisTestSupport.SCHEMA;
import static io.evitadb.test.fulltext.FulltextAnalysisTestSupport.collectTerms;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

/**
 * Verifies the step-list chains {@link FulltextChainCompiler} builds: the built-in `text` analyzer must produce in
 * each built-in language exactly the terms the removed per-language chains produced, pinned by the golden TSV files
 * (markup stripping aside, which `text` does not do and `html-text` does), and the compiler must refuse what cannot
 * form a chain.
 */
@DisplayName("Fulltext chain compiler")
@Tag(ENGINE)
@Tag(FULLTEXT)
class FulltextChainCompilerTest {
	/** The Czech locale every chain here is built for. */
	private static final Locale CZECH = Locale.forLanguageTag("cs");
	/** The word splitting of a language the catalog does not declare. */
	private static final List<AnalysisStep> SPLITTING = List.of(standardTokenizer());
	/** The words phase of the Czech line of the built-in `text` analyzer. */
	private static final List<AnalysisStep> CZECH_WORDS =
		List.of(lowercase(), stopWords(czechStopWords()), czechStemming());
	/** A catalog schema declaring nothing: the built-in analyzers resolve in it as they are. */
	private static final CatalogSchema EMPTY_CATALOG = CatalogSchema._internalBuild(
		TestConstants.TEST_CATALOG,
		NamingConvention.generate(TestConstants.TEST_CATALOG),
		null,
		EnumSet.allOf(CatalogEvolutionMode.class),
		EmptyEntitySchemaAccessor.INSTANCE
	);
	/** A text step on both sides, splitting a word at its underscores. */
	private static final ReplaceCharacter UNDERSCORE_TO_SPACE =
		new ReplaceCharacter("test-underscore-to-space", "_", " ", EnumSet.allOf(FulltextAnalysisSide.class));
	/** The same text step, acting on the index side only. */
	private static final ReplaceCharacter UNDERSCORE_TO_SPACE_ON_INDEX = new ReplaceCharacter(
		"test-underscore-to-space-on-index", "_", " ", EnumSet.of(FulltextAnalysisSide.INDEX)
	);
	/** A text step on both sides, joining the parts of a word at its underscores. */
	private static final ReplaceCharacter UNDERSCORE_TO_X =
		new ReplaceCharacter("test-underscore-to-x", "_", "x", EnumSet.allOf(FulltextAnalysisSide.class));
	/** A further splitting step replacing `a` by `b` in every word. */
	private static final ReplaceInWords A_TO_B = new ReplaceInWords("test-a-to-b", "a", "b");
	/** A further splitting step replacing `b` by `c` in every word. */
	private static final ReplaceInWords B_TO_C = new ReplaceInWords("test-b-to-c", "b", "c");

	/** The registry discovering the installed step providers. */
	private final AnalysisStepRegistry stepRegistry = new AnalysisStepRegistry();
	/** The compiler under test. */
	private final FulltextChainCompiler compiler = new FulltextChainCompiler(this.stepRegistry);

	/** Pins the compiled built-ins to the output recorded from the retired language chains. */
	@Nested
	@DisplayName("Golden output of the built-in analyzers")
	class BuiltInGoldenOutput {
		/** Preserves plain index output, including offsets and position increments. */
		@Test
		@DisplayName("should preserve recorded index terms")
		void shouldProduceTodaysIndexTerms() throws IOException {
			verifyGolden("text", FulltextAnalysisSide.INDEX);
		}

		/** Preserves query variants and their stream order. */
		@Test
		@DisplayName("should preserve recorded query terms")
		void shouldProduceTodaysQueryTerms() throws IOException {
			verifyGolden("text", FulltextAnalysisSide.QUERY);
		}

		/** Preserves markup stripping and corrected offsets on the HTML index side. */
		@Test
		@DisplayName("should preserve recorded index terms on markup")
		void shouldProduceTodaysIndexTermsOnMarkup() throws IOException {
			verifyGolden("html-text", FulltextAnalysisSide.INDEX);
		}

		/** Every recorded query stream also pins production splitting followed by per-word alternatives. */
		@Test
		@DisplayName("should preserve recorded query alternatives through the production split and word route")
		void shouldProduceGoldenAlternativesThroughProductionRoute() throws Exception {
			final Method split = translatorMethod("analyze", FulltextAnalyzer.class, String.class);
			final Method groups = translatorMethod(
				"analyzeGroups", CompiledFulltextAnalyzer.class, split.getReturnType(), boolean.class
			);
			try (final FulltextAnalyzerRegistry cache =
					 new FulltextAnalyzerRegistry(FulltextChainCompilerTest.this.stepRegistry)) {
				for (final String language : List.of("cs", "sk", "pl", "ro", "en", "de", "fr")) {
					final CompiledFulltextAnalyzer compiled =
						cache.getCompiledAnalyzer(EMPTY_CATALOG, "text", Locale.forLanguageTag(language));
					final String resource = "/analysis/fulltext-text-query-" + language + ".tsv";
					try (final InputStream stream = getClass().getResourceAsStream(resource);
						 final BufferedReader reader = new BufferedReader(new InputStreamReader(
							 assertGoldenExists(stream, resource), StandardCharsets.UTF_8))) {
						assertEquals("# version=1", reader.readLine(), resource);
						int rows = 0;
						for (final String row : reader.lines().toList()) {
							if (row.startsWith("#")) {
								continue;
							}
							rows++;
							final String[] cells = row.split("\t", -1);
							final String input = decodeGolden(cells[0]);
							final List<List<String>> expected = new ArrayList<>();
							for (final String term : decodeGolden(cells[1]).split("\n")) {
								if (term.isEmpty()) {
									continue;
								}
								final int at = term.lastIndexOf('@');
								final int increment = Integer.parseInt(term.substring(term.lastIndexOf('+') + 1));
								if (increment > 0 || expected.isEmpty()) {
									expected.add(new ArrayList<>());
								}
								final String value = term.substring(0, at);
								if (!expected.getLast().contains(value)) {
									expected.getLast().add(value);
								}
							}
							final Object words = split.invoke(null, compiled.textSplitting(), input);
							final String[][][] analyzed = (String[][][]) groups.invoke(null, compiled, words, true);
							final List<List<String>> actual = new ArrayList<>();
							for (final String[][] word : analyzed) {
								assertEquals(1, word.length, "These golden profiles do not split word-number parts");
								final String[] alternatives = word[0];
								if (alternatives.length > 0) {
									actual.add(Arrays.asList(alternatives));
								}
							}
							assertEquals(expected, actual, "Production query alternatives " + resource + ": " + input);
						}
						assertGoldenRecorded(rows, resource);
					}
				}
			}
		}
	}

	/**
	 * Returns a method of {@link TextMatchesTranslator}, made accessible. The golden route runs the translator's own
	 * split and per-word analysis, which are not public, so it reaches them by name - and a rename or a signature
	 * change fails here, naming the member to follow, rather than with a bare `NoSuchMethodException`.
	 */
	@Nonnull
	private static Method translatorMethod(@Nonnull String name, @Nonnull Class<?>... parameterTypes) {
		try {
			final Method method = TextMatchesTranslator.class.getDeclaredMethod(name, parameterTypes);
			method.setAccessible(true);
			return method;
		} catch (NoSuchMethodException ex) {
			return fail(
				"The golden route calls TextMatchesTranslator#" + name + " by name - follow its rename or signature " +
					"change here.", ex
			);
		}
	}

	/** Reads versioned UTF-8 TSV with Base64 UTF-8 cells, preserving every Unicode and control character. */
	private void verifyGolden(@Nonnull String name, @Nonnull FulltextAnalysisSide side) throws IOException {
		for (final String language : List.of("cs", "sk", "pl", "ro", "en", "de", "fr")) {
			final String resource = "/analysis/fulltext-" + name + "-" + side.name().toLowerCase(Locale.ROOT) +
				"-" + language + ".tsv";
			try (
				final FulltextAnalyzer compiled = compileBuiltIn(name, side, Locale.forLanguageTag(language));
				final InputStream stream = getClass().getResourceAsStream(resource);
				final BufferedReader reader = new BufferedReader(new InputStreamReader(
					assertGoldenExists(stream, resource), StandardCharsets.UTF_8))
			) {
				assertEquals("# version=1", reader.readLine(), resource);
				int rows = 0;
				for (final String row : reader.lines().toList()) {
					if (!row.startsWith("#")) {
						rows++;
						final String[] cells = row.split("\t", -1);
						final String input = decodeGolden(cells[0]);
						assertEquals(decodeGolden(cells[1]), String.join("\n", terms(compiled, input)),
							"The output changed - bump the behaviour version of the changed step and " +
								"re-record deliberately, or revert. " + resource + ": " + input);
					}
				}
				assertGoldenRecorded(rows, resource);
			}
		}
	}

	/** Fails a golden file that holds no recorded row, which would otherwise pass without a single assertion. */
	private static void assertGoldenRecorded(int rows, @Nonnull String resource) {
		assertTrue(rows > 0, "Golden file " + resource + " holds no recorded row - record it deliberately.");
	}

	/** Fails with the resource name when a golden file is missing, instead of a bare null dereference. */
	@Nonnull
	private static InputStream assertGoldenExists(@Nullable InputStream stream, @Nonnull String resource) {
		assertNotNull(stream, "Golden file " + resource + " is missing - record it deliberately, never skip it.");
		return stream;
	}

	/** Decodes a complete TSV cell. */
	@Nonnull
	private static String decodeGolden(@Nonnull String value) {
		return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
	}

	/** Protected words stay unstemmed on both sides, but are still folded. */
	@Nested
	@DisplayName("Protected words")
	class ProtectedWords {

		/** The protected word is folded and kept whole; its neighbours are stemmed as usual. */
		@Test
		@DisplayName("should leave a protected word unstemmed on the index side")
		void shouldLeaveProtectedWordUnstemmedOnIndexSide() {
			final List<AnalysisStep> words = List.of(
				lowercase(), czechStemming(protectedWords(resource("brands")))
			);
			try (
				final FulltextAnalyzer compiled = compile(words, FulltextAnalysisSide.INDEX, brandResources());
				final FulltextAnalyzer unprotected = compile(
					List.of(lowercase(), czechStemming()), FulltextAnalysisSide.INDEX, Map.of()
				)
			) {
				final List<String> stem = termTexts(unprotected, "černým");

				final List<String> terms = termTexts(compiled, "Černých černým");

				assertEquals(1, stem.size(), "the index side stems a word to one term");
				assertEquals(List.of("cernych", stem.get(0)), terms, "an unprotected word is still stemmed");
			}
		}

		/** The protected word is looked up as one folded term, never as its variant stems. */
		@Test
		@DisplayName("should look a protected word up as it is on the query side")
		void shouldLookProtectedWordUpAsItIsOnQuerySide() {
			final List<AnalysisStep> words = List.of(
				lowercase(), czechStemming(protectedWords(resource("brands")))
			);
			try (final FulltextAnalyzer compiled = compile(words, FulltextAnalysisSide.QUERY, brandResources())) {
				assertEquals(List.of("cernych"), collectTerms(compiled, "černých")
					.stream().map(AnalyzedTerm::term).toList());
			}
		}

		/** A protected word between two stemmed ones is looked up once, and its neighbours keep all their stems. */
		@Test
		@DisplayName("should keep the variant stems of the words around a protected word on the query side")
		void shouldKeepVariantStemsAroundProtectedWordOnQuerySide() {
			final List<AnalysisStep> words = List.of(
				lowercase(), czechStemming(protectedWords(resource("brands")))
			);
			try (
				final FulltextAnalyzer compiled = compile(words, FulltextAnalysisSide.QUERY, brandResources());
				final FulltextAnalyzer unprotected = compile(
					List.of(lowercase(), czechStemming()), FulltextAnalysisSide.QUERY, Map.of()
				)
			) {
				final List<String> neighbour = termsAndIncrements(unprotected, "černým");
				final List<String> expected = new ArrayList<>(2 * neighbour.size() + 1);
				expected.addAll(neighbour);
				expected.add("cernych+1");
				expected.addAll(neighbour);

				final List<String> terms = termsAndIncrements(compiled, "černým černých černým");

				assertTrue(neighbour.size() > 1, "the neighbour must have several variant stems: " + neighbour);
				assertEquals(expected, terms);
			}
		}

		/**
		 * Returns resources holding the word list `brands` with one protected word, lower-cased as the chain compares.
		 *
		 * @return the resources
		 */
		@Nonnull
		private Map<String, FulltextResourceContent> brandResources() {
			return Map.of("brands", new WordList(List.of("černých")));
		}
	}

	/** A text or words step joins only the chains of the sides it declares. */
	@Nested
	@DisplayName("Sides")
	class Sides {

		/** A query-only step leaves the index chain as it is and acts on the query chain. */
		@Test
		@DisplayName("should build a query-only step into the query chain only")
		void shouldBuildQueryOnlyStepIntoQueryChainOnly() {
			final AnalysisStepRegistry registry = registryWith(new DropAllOnQuerySide());
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registry);
			final List<AnalysisStep> words = List.of(lowercase(), wordsStep(DropAllOnQuerySide.NAME));
			final FulltextAnalysisContext context = new FulltextAnalysisContext(CZECH, Map.of());
			try (
				final FulltextAnalyzer index = new FulltextAnalyzer(
					"index", compiler.compile(List.of(), SPLITTING, words, FulltextAnalysisSide.INDEX, context)
				);
				final FulltextAnalyzer query = new FulltextAnalyzer(
					"query", compiler.compile(List.of(), SPLITTING, words, FulltextAnalysisSide.QUERY, context)
				)
			) {
				assertEquals(List.of("boty"), collectTerms(index, "Boty").stream().map(AnalyzedTerm::term).toList());
				assertTrue(collectTerms(query, "Boty").isEmpty());
			}
		}

		/** A step acting on no side would silently do nothing anywhere, so the registry refuses it. */
		@Test
		@DisplayName("should refuse a step acting on no side")
		void shouldRefuseStepActingOnNoSide() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class, () -> registryWith(new NoSide())
			);
			assertTrue(exception.getMessage().contains("acts on no side"), exception.getMessage());
		}

		/** A class implementing two phases says no phase, so the registry refuses it. */
		@Test
		@DisplayName("should refuse a step implementing two phases")
		void shouldRefuseStepImplementingTwoPhases() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class, () -> registryWith(new TwoPhases())
			);
			assertTrue(exception.getMessage().contains("implements 2 fulltext phases"), exception.getMessage());
		}
	}

	/** Text steps change the text before the tokenizer splits it, in their order. */
	@Nested
	@DisplayName("Text phase")
	class TextPhase {

		/** An index-only text step changes the index chain and leaves the query chain as it is. */
		@Test
		@DisplayName("should build a text step into the chains of its sides only")
		void shouldBuildTextStepIntoChainsOfItsSidesOnly() {
			final FulltextChainCompiler compiler = new FulltextChainCompiler(
				registryWith(UNDERSCORE_TO_SPACE_ON_INDEX)
			);
			final List<AnalysisStep> text = List.of(textStep(UNDERSCORE_TO_SPACE_ON_INDEX.getName()));

			try (
				final FulltextAnalyzer index = chain(compiler, text, SPLITTING, FulltextAnalysisSide.INDEX);
				final FulltextAnalyzer query = chain(compiler, text, SPLITTING, FulltextAnalysisSide.QUERY)
			) {
				assertEquals(List.of("foo", "bar"), termTexts(index, "foo_bar"));
				assertEquals(List.of("foo_bar"), termTexts(query, "foo_bar"));
			}
		}

		/** The second text step reads the text the first one produced. */
		@Test
		@DisplayName("should apply text steps in their order")
		void shouldApplyTextStepsInTheirOrder() {
			final FulltextChainCompiler compiler = new FulltextChainCompiler(
				registryWith(UNDERSCORE_TO_SPACE, UNDERSCORE_TO_X)
			);
			final AnalysisStep toSpace = textStep(UNDERSCORE_TO_SPACE.getName());
			final AnalysisStep toX = textStep(UNDERSCORE_TO_X.getName());

			try (
				final FulltextAnalyzer spaceFirst = chain(
					compiler, List.of(toSpace, toX), SPLITTING, FulltextAnalysisSide.INDEX
				);
				final FulltextAnalyzer xFirst = chain(
					compiler, List.of(toX, toSpace), SPLITTING, FulltextAnalysisSide.INDEX
				)
			) {
				assertEquals(List.of("foo", "bar"), termTexts(spaceFirst, "foo_bar"));
				assertEquals(List.of("fooxbar"), termTexts(xFirst, "foo_bar"));
			}
		}

		/**
		 * A query text step that is not idempotent changes each query word exactly once, through the translator's own
		 * split and per-word route: before the text-aware split and not again per word, or per word after the raw
		 * split. Applied twice, `Cat` would become `caaaat` and miss the indexed `caat`.
		 */
		@Test
		@DisplayName("should run the query text phase once per word after either split")
		void shouldRunQueryTextPhaseOncePerWord() throws Exception {
			final ReplaceCharacter aToAa = new ReplaceCharacter(
				"test-a-to-aa", "a", "aa", EnumSet.allOf(FulltextAnalysisSide.class)
			);
			final Method split = translatorMethod("analyze", FulltextAnalyzer.class, String.class);
			final Method groups = translatorMethod(
				"analyzeGroups", CompiledFulltextAnalyzer.class, split.getReturnType(), boolean.class
			);
			final InternalCatalogSchemaBuilder builder = new InternalCatalogSchemaBuilder(EMPTY_CATALOG);
			builder.withFulltextAnalyzer("doubling", a -> a.text(textStep(aToAa.getName())).words(lowercase()));
			try (final FulltextAnalyzerRegistry cache = new FulltextAnalyzerRegistry(registryWith(aToAa))) {
				final CompiledFulltextAnalyzer compiled =
					cache.getCompiledAnalyzer(builder.toInstance(), "doubling", Locale.ENGLISH);
				assertEquals(List.of("caat"), termTexts(compiled.indexSurface(), "Cat"));
				assertNotSame(compiled.word(), compiled.textSplitWord(), "A query text phase needs a chain without it");
				for (final boolean textSplit : new boolean[]{true, false}) {
					final Object words = split.invoke(
						null, textSplit ? compiled.textSplitting() : compiled.splitting(), "Cat"
					);
					final String[][][] analyzed = (String[][][]) groups.invoke(null, compiled, words, textSplit);
					assertEquals(1, analyzed.length);
					assertEquals(1, analyzed[0].length);
					assertArrayEquals(new String[]{"caat"}, analyzed[0][0], "text-aware split: " + textSplit);
				}
				// no query-side text step (html-strip acts on the index side only): one word chain serves both splits
				for (final String analyzer : List.of("text", "html-text")) {
					final CompiledFulltextAnalyzer plain =
						cache.getCompiledAnalyzer(EMPTY_CATALOG, analyzer, Locale.ENGLISH);
					assertSame(plain.word(), plain.textSplitWord(), analyzer);
				}
			}
		}
	}

	/** Further splitting steps act on the tokenizer's words, in their order. */
	@Nested
	@DisplayName("Further splitting")
	class FurtherSplitting {

		/** The second splitting step reads the words the first one produced. */
		@Test
		@DisplayName("should apply further splitting steps in their order")
		void shouldApplyFurtherSplittingStepsInTheirOrder() {
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(A_TO_B, B_TO_C));
			final AnalysisStep aToB = AnalysisStep.of(A_TO_B.getName(), Map.of());
			final AnalysisStep bToC = AnalysisStep.of(B_TO_C.getName(), Map.of());

			try (
				final FulltextAnalyzer aToBFirst = chain(
					compiler, List.of(), List.of(standardTokenizer(), aToB, bToC), FulltextAnalysisSide.INDEX
				);
				final FulltextAnalyzer bToCFirst = chain(
					compiler, List.of(), List.of(standardTokenizer(), bToC, aToB), FulltextAnalysisSide.INDEX
				)
			) {
				assertEquals(List.of("cc"), termTexts(aToBFirst, "aa"));
				assertEquals(List.of("bb"), termTexts(bToCFirst, "aa"));
			}
		}
	}

	/** Definitions that cannot form a chain are refused when compiled. */
	@Nested
	@DisplayName("Refusals")
	class Refusals {

		/** A words phase step placed in the word splitting belongs to another phase. */
		@Test
		@DisplayName("should refuse a step of another phase")
		void shouldRefuseStepOfAnotherPhase() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> FulltextChainCompilerTest.this.compiler.compile(
					List.of(), List.of(standardTokenizer(), lowercase()), List.of(), FulltextAnalysisSide.INDEX,
					new FulltextAnalysisContext(CZECH, Map.of())
				)
			);
			assertTrue(
				exception.getMessage().contains(
					"`lowercase` is a words step, it cannot serve as a further splitting step."
				),
				exception.getMessage()
			);
		}

		/** A words step cannot be the tokenizer either. */
		@Test
		@DisplayName("should refuse a words step as the tokenizer")
		void shouldRefuseWordsStepAsTokenizer() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> FulltextChainCompilerTest.this.compiler.compile(
					List.of(), List.of(lowercase()), List.of(), FulltextAnalysisSide.INDEX,
					new FulltextAnalysisContext(CZECH, Map.of())
				)
			);
			assertTrue(
				exception.getMessage().contains("`lowercase` is a words step, it cannot serve as the tokenizer."),
				exception.getMessage()
			);
		}

		/** The tokenizer belongs to the word splitting, never to the words phase. */
		@Test
		@DisplayName("should refuse the tokenizer in the words phase")
		void shouldRefuseTokenizerInWordsPhase() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> FulltextChainCompilerTest.this.compiler.compile(
					List.of(), SPLITTING, List.of(lowercase(), standardTokenizer()), FulltextAnalysisSide.INDEX,
					new FulltextAnalysisContext(CZECH, Map.of())
				)
			);
			assertTrue(
				exception.getMessage().contains("`standard` is a tokenizer, it cannot serve as a words step."),
				exception.getMessage()
			);
		}

		/** The tokenizer splits the text, it cannot change it before splitting. */
		@Test
		@DisplayName("should refuse the tokenizer in the text phase")
		void shouldRefuseTokenizerInTextPhase() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> FulltextChainCompilerTest.this.compiler.compile(
					List.of(standardTokenizer()), SPLITTING, List.of(), FulltextAnalysisSide.INDEX,
					new FulltextAnalysisContext(CZECH, Map.of())
				)
			);
			assertTrue(
				exception.getMessage().contains("`standard` is a tokenizer, it cannot serve as a text step."),
				exception.getMessage()
			);
		}

		/** A text step reads the whole text, so it cannot act on the words. */
		@Test
		@DisplayName("should refuse a text step in the words phase")
		void shouldRefuseTextStepInWordsPhase() {
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(UNDERSCORE_TO_SPACE));
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> compiler.compile(
					List.of(), SPLITTING, List.of(textStep(UNDERSCORE_TO_SPACE.getName())), FulltextAnalysisSide.INDEX,
					new FulltextAnalysisContext(CZECH, Map.of())
				)
			);
			assertTrue(
				exception.getMessage().contains(
					"`" + UNDERSCORE_TO_SPACE.getName() + "` is a text step, it cannot serve as a words step."
				),
				exception.getMessage()
			);
		}

		/** A further splitting step needs the words of a tokenizer, so it cannot be one. */
		@Test
		@DisplayName("should refuse a further splitting step as the tokenizer")
		void shouldRefuseFurtherSplittingStepAsTokenizer() {
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(A_TO_B));
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> compiler.compile(
					List.of(), List.of(AnalysisStep.of(A_TO_B.getName(), Map.of())), List.of(),
					FulltextAnalysisSide.INDEX, new FulltextAnalysisContext(CZECH, Map.of())
				)
			);
			assertTrue(
				exception.getMessage().contains(
					"`" + A_TO_B.getName() + "` is a further splitting step, it cannot serve as the tokenizer."
				),
				exception.getMessage()
			);
		}

		/** Word splitting without its tokenizer has nothing to split the text with. */
		@Test
		@DisplayName("should refuse word splitting without a tokenizer")
		void shouldRefuseSplittingWithoutTokenizer() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> FulltextChainCompilerTest.this.compiler.compile(
					List.of(), List.of(), CZECH_WORDS, FulltextAnalysisSide.INDEX,
					new FulltextAnalysisContext(CZECH, czechResources())
				)
			);
			assertTrue(exception.getMessage().contains("must start with a tokenizer"), exception.getMessage());
		}
	}

	/** Each words step checks its place among the others through their traits. */
	@Nested
	@DisplayName("Placement checks")
	class PlacementChecks {

		/**
		 * Codex's first case: a fold before the Czech stemmer makes it stem folded words - `Čeští` would be indexed as
		 * `cest` instead of `cesk` and `český` would miss it.
		 */
		@Test
		@DisplayName("should refuse a fold before a stemmer deciding by the diacritics")
		void shouldRefuseFoldBeforeStemmerDecidingByDiacritics() {
			for (final FulltextAnalysisSide side : FulltextAnalysisSide.values()) {
				final EvitaInvalidUsageException exception = assertThrows(
					EvitaInvalidUsageException.class,
					() -> compile(List.of(lowercase(), asciiFolding(), czechStemming()), side, czechResources())
				);
				assertTrue(
					exception.getMessage().contains("`ascii-folding` cannot precede it"), exception.getMessage()
				);
			}
		}

		/**
		 * Codex's third case: a second Czech stemmer after the first would leak its keyword marker into the variants
		 * the first one has not emitted yet. The query side refuses any step after the variants, the index side the
		 * second stemming.
		 */
		@Test
		@DisplayName("should refuse a words step after the variant stems on the query side")
		void shouldRefuseWordsStepAfterVariantStemsOnQuerySide() {
			final List<AnalysisStep> words = List.of(
				lowercase(), czechStemming(), czechStemming(protectedWords(resource("p")))
			);
			final Map<String, FulltextResourceContent> resources = Map.of("p", wordList("konek"));

			final EvitaInvalidUsageException query = assertThrows(
				EvitaInvalidUsageException.class, () -> compile(words, FulltextAnalysisSide.QUERY, resources)
			);
			final EvitaInvalidUsageException index = assertThrows(
				EvitaInvalidUsageException.class, () -> compile(words, FulltextAnalysisSide.INDEX, resources)
			);

			assertTrue(
				query.getMessage().contains("must be the last words step on the query side, but `czech-stemming`"),
				query.getMessage()
			);
			assertTrue(index.getMessage().contains("has already stemmed"), index.getMessage());
		}

		/** Stop words after the Czech stemmer work on stems on the index side, but would corrupt the query variants. */
		@Test
		@DisplayName("should refuse a step after the variant stems on the query side only")
		void shouldRefuseStepAfterVariantStemsOnQuerySideOnly() {
			final List<AnalysisStep> words = List.of(lowercase(), czechStemming(), stopWords(czechStopWords()));
			try (final FulltextAnalyzer index = compile(words, FulltextAnalysisSide.INDEX, czechResources())) {
				assertTrue(!collectTerms(index, "Boty").isEmpty());
			}

			assertThrows(
				EvitaInvalidUsageException.class, () -> compile(words, FulltextAnalysisSide.QUERY, czechResources())
			);
		}

		/** A step acting on the index side only is not on the query side, so it cannot follow the query variants. */
		@Test
		@DisplayName("should accept an index-only step after the variant stems")
		void shouldAcceptIndexOnlyStepAfterVariantStems() {
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(new PassOnIndexSide()));
			final List<AnalysisStep> words = List.of(lowercase(), czechStemming(), wordsStep(PassOnIndexSide.NAME));
			for (final FulltextAnalysisSide side : FulltextAnalysisSide.values()) {
				try (
					final FulltextAnalyzer chain = new FulltextAnalyzer(
						"text",
						compiler.compile(
							List.of(), SPLITTING, words, side, new FulltextAnalysisContext(CZECH, Map.of())
						)
					)
				) {
					assertTrue(!collectTerms(chain, "Boty").isEmpty(), side.name());
				}
			}
		}

		/** A stem is not a word: a second stemmer would stem it again. */
		@Test
		@DisplayName("should refuse a stemmer after a stemmer")
		void shouldRefuseStemmerAfterStemmer() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> compile(
					List.of(lowercase(), englishStemming(), germanStemming()), FulltextAnalysisSide.INDEX, Map.of()
				)
			);

			assertTrue(
				exception.getMessage().contains(
					"`german-stemming` would stem the words step `english-stemming` has already stemmed"
				),
				exception.getMessage()
			);
		}

		/** A stemmer that keeps the diacritics emits one stem per word and may be followed on the query side. */
		@Test
		@DisplayName("should let a step follow a stemmer that keeps the diacritics")
		void shouldLetStepFollowStemmerThatKeepsDiacritics() {
			final List<AnalysisStep> words = List.of(
				lowercase(), englishStemming(), stopWords(englishStopWords()), asciiFolding()
			);
			try (
				final FulltextAnalyzer query = compile(
					words, FulltextAnalysisSide.QUERY, BuiltInFulltextResources.getResources(), Locale.ENGLISH
				)
			) {
				assertEquals(List.of("run"), collectTerms(query, "the running")
					.stream().map(AnalyzedTerm::term).toList());
			}
		}

		/** `stemming()` checks its place as the step it runs in the language does, and runs none in French. */
		@Test
		@DisplayName("should check the place of `stemming` by the language")
		void shouldCheckPlaceOfStemmingByLanguage() {
			final List<AnalysisStep> words = List.of(lowercase(), asciiFolding(), stemming());

			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> compile(words, FulltextAnalysisSide.INDEX, Map.of(), Locale.forLanguageTag("cs"))
			);
			assertTrue(
				exception.getMessage().contains("Step `stemming` decides by the diacritics"), exception.getMessage()
			);
			for (final Locale accepting : List.of(Locale.ENGLISH, Locale.FRENCH)) {
				try (final FulltextAnalyzer chain = compile(words, FulltextAnalysisSide.QUERY, Map.of(), accepting)) {
					assertTrue(!collectTerms(chain, "Café").isEmpty(), accepting.toString());
				}
			}
		}

		/** A step sees the whole phase of the side with the traits of its steps, and its own position in it. */
		@Test
		@DisplayName("should hand a step the phase of its side with the traits")
		void shouldHandStepPhaseOfItsSideWithTraits() {
			final RecordPlacement recorder = new RecordPlacement();
			final FulltextChainCompiler compiler =
				new FulltextChainCompiler(registryWith(recorder, new PassOnIndexSide()));
			final List<AnalysisStep> words = List.of(
				lowercase(), wordsStep(PassOnIndexSide.NAME), asciiFolding(), wordsStep(RecordPlacement.NAME)
			);

			compiler.compile(
				List.of(), SPLITTING, words, FulltextAnalysisSide.QUERY, new FulltextAnalysisContext(CZECH, Map.of())
			).close();

			assertEquals(1, recorder.placements.size());
			final FulltextWordsPlacement placement = recorder.placements.get(0);
			assertEquals(FulltextAnalysisSide.QUERY, placement.side());
			assertEquals(2, placement.position());
			assertEquals(
				List.of(
					new PlacedStep(LOWERCASE, Set.of()),
					new PlacedStep(ASCII_FOLDING, Set.of(FulltextAnalysisTrait.FOLDS_DIACRITICS)),
					new PlacedStep(RecordPlacement.NAME, Set.of())
				),
				placement.steps()
			);
		}
	}

	/** The words of resources are compared as the steps before the reading step leave them. */
	@Nested
	@DisplayName("Word preparation")
	class WordPreparation {

		/** A protected word written capitalized is protected after `lowercase`, on both sides. */
		@Test
		@DisplayName("should protect a word written as the user types it")
		void shouldProtectWordWrittenAsUserTypesIt() {
			final List<AnalysisStep> words = List.of(lowercase(), czechStemming(protectedWords(resource("brands"))));
			final Map<String, FulltextResourceContent> resources = Map.of("brands", wordList("Černých"));
			for (final FulltextAnalysisSide side : FulltextAnalysisSide.values()) {
				try (final FulltextAnalyzer chain = compile(words, side, resources)) {
					assertEquals(
						List.of("cernych"), collectTerms(chain, "ČERNÝCH").stream().map(AnalyzedTerm::term).toList(),
						side.name()
					);
				}
			}
		}

		/** A list word in decomposed Unicode is normalized to NFC, as the text is. */
		@Test
		@DisplayName("should normalize a list word to NFC")
		void shouldNormalizeListWordToNfc() {
			final List<AnalysisStep> words = List.of(lowercase(), stopWords(resource("stop")));
			final Map<String, FulltextResourceContent> resources = Map.of("stop", wordList("c\u030Cerny\u0301"));
			try (final FulltextAnalyzer chain = compile(words, FulltextAnalysisSide.INDEX, resources)) {
				assertEquals(List.of("boty"), collectTerms(chain, "černý boty")
					.stream().map(AnalyzedTerm::term).toList());
			}
		}

		/** A stop word does not stop its synonyms: the list word stands for itself, not for its group. */
		@Test
		@DisplayName("should not stop the synonyms of a stop word")
		void shouldNotStopSynonymsOfStopWord() {
			final List<AnalysisStep> words = List.of(
				lowercase(), synonyms(resource("groups")), stopWords(resource("stop"))
			);
			final Map<String, FulltextResourceContent> resources = Map.of(
				"groups", synonymList(synonymGroup("mobil", "telefon")), "stop", wordList("Mobil")
			);
			try (final FulltextAnalyzer query = compile(words, FulltextAnalysisSide.QUERY, resources)) {
				assertEquals(List.of("telefon"), collectTerms(query, "mobil")
					.stream().map(AnalyzedTerm::term).toList());
				assertEquals(List.of("telefon"), collectTerms(query, "telefon")
					.stream().map(AnalyzedTerm::term).toList());
			}
		}

		/** A preceding step failing to wrap a word fails the compilation, and the streams built so far are closed. */
		@Test
		@DisplayName("should close the streams built so far when a preceding step fails to wrap")
		void shouldCloseStreamsWhenPrecedingStepFailsToWrap() {
			final TrackClose tracker = new TrackClose();
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(tracker, new FailToWrap()));
			final List<AnalysisStep> words = List.of(
				wordsStep(TrackClose.NAME), wordsStep(FailToWrap.NAME), stopWords(resource("stop"))
			);

			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> compiler.compile(
					List.of(), SPLITTING, words, FulltextAnalysisSide.INDEX,
					new FulltextAnalysisContext(CZECH, Map.of("stop", wordList("a")))
				)
			);

			assertEquals(FailToWrap.MESSAGE, exception.getMessage());
			assertTrue(tracker.closed.get(), "The stream the first step built must be closed.");
		}
	}

	/**
	 * Builds a registry of the installed providers plus the given ones.
	 *
	 * @param extras the additional providers
	 * @return the registry
	 */
	@Nonnull
	private static AnalysisStepRegistry registryWith(@Nonnull AnalysisStepFactory... extras) {
		final List<AnalysisStepFactory> factories = new ArrayList<>(
			ServiceLoader.load(AnalysisStepFactory.class).stream().map(ServiceLoader.Provider::get).toList()
		);
		Collections.addAll(factories, extras);
		return new AnalysisStepRegistry(factories);
	}

	/** Checks that diagnostic assembly follows production ordering and handles external token operations. */
	@Nested
	@DisplayName("Variant origin chain")
	class VariantOriginChain {
		/** Compares six production arrays, including a distinct text-split route and one that aliases the raw route. */
		@Test
		@DisplayName("Preserves production arrays with and without a query text step")
		void shouldMatchProductionArraysWhenTypedAnalysisIsAligned() {
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(EMPTY_CATALOG)
				.withFulltextResource("group", synonymList(synonymGroup("jackets", "coats")))
				.withFulltextResource("stop", wordList("the"))
				.withFulltextAnalyzer("variants", a -> a.words(
					lowercase(), stopWords(resource("stop")), synonyms(resource("group")), englishStemming()
				))
				.withFulltextAnalyzer("joined-variants", a -> a.basedOn("variants").text(removeCharacters("-")))
				.toInstance();
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				for (final String name : List.of("variants", "joined-variants")) {
					final CompiledFulltextAnalyzer production = registry.getCompiledAnalyzer(
						schema, name, Locale.ENGLISH
					);
					final boolean queryText = name.equals("joined-variants");
					assertEquals(queryText, production.word() != production.textSplitWord());
					try (final FulltextQueryVariants variants = registry.compileQueryVariants(production)) {
						final String[] raw = {"jac-kets", "", "the", "coats", "Coats", "jackets"};
						final String[] split = {"jackets", "", "the", "coats", "Coats", "jackets"};
						assertDiagnosticTokens(production.word(), raw);
						assertDiagnosticTokens(production.textSplitWord(), split);
						assertVariantTerms(production.word(), raw, variants.ofWord(raw, false));
						assertVariantTerms(production.textSplitWord(), split, variants.ofWord(split, true));
						assertUnstemmedTerms(production.surface(), raw);
						assertUnstemmedTerms(production.textSplitSurface(), split);
						assertUnstemmedTerms(production.fragment(), raw);
						assertUnstemmedTerms(production.textSplitFragment(), split);
					}
				}
			}
		}

		/** A cleared per-token capture deprives the driver of comparison characters but keeps chain metadata. */
		@Test
		@DisplayName("Keeps the stem origin when a downstream operation clears token state")
		void shouldReportProvenanceUnavailableWhenOperationClearsAttributes() {
			final RewriteTokenState step = new RewriteTokenState(false);
			final ResolvedFulltextAnalyzer resolved = stepProfile(step);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(step)));
			try (
				final FulltextAnalyzer production = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileWordChain(resolved, new ArrayList<>())
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				final String[] inputs = {"coats"};
				final List<FulltextQueryVariant> result = variants.ofWord(inputs, false);
				assertVariantTerms(production, inputs, result);
				assertEquals(List.of(new FulltextQueryVariant("coat", FulltextVariantOrigin.STEM, null, List.of())),
					result);
			}
		}

		/** The token type alone can identify a synonym emitted by a provider. */
		@Test
		@DisplayName("Reports a synonym without a spelling when only its type is supplied")
		void shouldGiveNoSpellingWhenFilterTypesSynonym() {
			final RewriteTokenState step = new RewriteTokenState(true);
			final ResolvedFulltextAnalyzer resolved = stepProfile(step);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(step)));
			try (
				final FulltextAnalyzer production = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileWordChain(resolved, new ArrayList<>())
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				final String[] inputs = {"coats"};
				final List<FulltextQueryVariant> result = variants.ofWord(inputs, false);
				assertVariantTerms(production, inputs, result);
				assertEquals(List.of(
					new FulltextQueryVariant("coat", FulltextVariantOrigin.STEM, false, List.of()),
					new FulltextQueryVariant("parka", FulltextVariantOrigin.SYNONYM, null, List.of())
				), result);
			}
		}

		/** A typed word outranks a stem of the same term, whichever input reaches the term first. */
		@Test
		@DisplayName("Labels a term reached both as a typed word and as a stem a word in either arrival order")
		void shouldPreferWordOverStemWhenOrdinaryRoutesConvergeInEitherOrder() {
			final RetypeSynonymsAsWords step = new RetypeSynonymsAsWords();
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(step)));
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"retyped-synonyms", List.of(), SPLITTING,
				List.of(lowercase(), englishStemming(), synonyms(resource("group")), wordsStep(step.getName())),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of(
					"group", synonymList(synonymGroup("jacket", "coat"))
				))
			);
			final FulltextQueryVariant jacket =
				new FulltextQueryVariant("jacket", FulltextVariantOrigin.WORD, null, List.of());
			final FulltextQueryVariant coat =
				new FulltextQueryVariant("coat", FulltextVariantOrigin.WORD, null, List.of());
			try (
				final FulltextAnalyzer production = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileWordChain(resolved, new ArrayList<>())
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				final String[] jacketsFirst = {"jackets", "coats"};
				final String[] coatsFirst = {"coats", "jackets"};

				final List<FulltextQueryVariant> fromJacketsFirst = variants.ofWord(jacketsFirst, false);
				final List<FulltextQueryVariant> fromCoatsFirst = variants.ofWord(coatsFirst, false);

				assertVariantTerms(production, jacketsFirst, fromJacketsFirst);
				assertVariantTerms(production, coatsFirst, fromCoatsFirst);
				assertEquals(List.of(jacket, coat), fromJacketsFirst);
				assertEquals(List.of(coat, jacket), fromCoatsFirst);
			}
		}

		/** No input term, or only an empty one, yields no variant on either lane, and the result is read-only. */
		@Test
		@DisplayName("Returns an empty read-only list when no term or only an empty term is given")
		void shouldReturnNoVariantsWhenNoTermsOrOnlyEmptyTermsAreGiven() {
			final FulltextChainCompiler compiler = FulltextChainCompilerTest.this.compiler;
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"empty-input", List.of(), SPLITTING, List.of(lowercase(), englishStemming()),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			final FulltextQueryVariant extra =
				new FulltextQueryVariant("coat", FulltextVariantOrigin.STEM, false, List.of());
			try (
				final FulltextAnalyzer surface = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileSurfaceChain(resolved, false)
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				for (final String[] inputs : List.of(new String[0], new String[]{""})) {
					final List<FulltextQueryVariant> word = variants.ofWord(inputs, false);
					final List<FulltextQueryVariant> unstemmed = FulltextQueryVariants.ofUnstemmed(surface, inputs);

					assertEquals(List.of(), word);
					assertEquals(List.of(), unstemmed);
					assertThrows(UnsupportedOperationException.class, () -> word.add(extra));
					assertThrows(UnsupportedOperationException.class, () -> unstemmed.add(extra));
				}
			}
		}

		/** Inspect a real production synonym filter and the attribute source it uses. */
		@Test
		@DisplayName("Leaves the production word chain and its synonym filter free of diagnostic state")
		void shouldKeepProductionChainsFreeOfVariantOriginState() throws ReflectiveOperationException, IOException {
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"production-test", List.of(), SPLITTING,
				List.of(lowercase(), synonyms(resource("group")), englishStemming()),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of(
					"group", synonymList(synonymGroup("jackets", "coats"))
				))
			);
			try (
				final Analyzer analyzer = FulltextChainCompilerTest.this.compiler.compileWordChain(
					resolved, new ArrayList<>()
				);
				final TokenStream stream = analyzer.tokenStream("value", "jackets")
			) {
				assertFalse(stream.hasAttribute(FulltextVariantOriginAttribute.class));
				final Field input = TokenFilter.class.getDeclaredField("input");
				input.setAccessible(true);
				TokenStream current = stream;
				while (current instanceof TokenFilter && !(current instanceof SynonymExpansionFilter)) {
					current = (TokenStream) input.get(current);
				}
				assertTrue(current instanceof SynonymExpansionFilter);
				final Field origin = SynonymExpansionFilter.class.getDeclaredField("variantOrigin");
				origin.setAccessible(true);
				assertNull(origin.get(current));
			}
		}

		/** A later transform can make different stemmer-boundary terms equal in the lookup space. */
		@Test
		@DisplayName("Recognizes a comparison that becomes equal only after downstream normalization")
		void shouldKeepStemUnchangedWhenDownstreamStepMakesInputsEqual() {
			final TrailingPluralNormalization step = new TrailingPluralNormalization();
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(step)));
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"suffix-comparison", List.of(), SPLITTING,
				List.of(lowercase(), englishStemming(), wordsStep(step.getName())),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			try (
				final FulltextAnalyzer production = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileWordChain(resolved, new ArrayList<>())
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				assertEquals(List.of("coat@0-5+1"), terms(production, "coats"));
				assertEquals(List.of(new FulltextQueryVariant("coat", FulltextVariantOrigin.STEM, true, List.of())),
					variants.ofWord(new String[]{"coats"}, false));
			}
		}

		/** A provider may forward Lucene state to a fresh packed attribute source. */
		@Test
		@DisplayName("Preserves token tuples when a provider restores state into an independent source")
		void shouldKeepTokensWhenOperationRestoresIntoIndependentSource() {
			final StateCopyingWords step = new StateCopyingWords(true);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(step));
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"state-copy", List.of(), SPLITTING, List.of(lowercase(), englishStemming(), wordsStep(step.getName())),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			try (
				final FulltextAnalyzer production = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileWordChain(resolved, new ArrayList<>())
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				final List<String> expected = List.of("coat@0-5+1");
				assertEquals(expected, terms(production, "coats"));
				assertNull(variants.ofWord(new String[]{"coats"}, false));
			}
		}

		/** The production surface reader must preserve the reusable attribute layout. */
		@Test
		@DisplayName("Skips replay when a cached surface stream uses an extension")
		void shouldLeaveAttributesUntouchedWhenCachedSurfaceHasNoType() {
			final StateCopyingWords step = new StateCopyingWords(false);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(EMPTY_CATALOG)
				.withFulltextAnalyzer("state-copy", a -> a.words(lowercase(), wordsStep(step.getName())))
				.toInstance();
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(registryWith(step))) {
				final FulltextAnalyzer surface = registry.getCompiledAnalyzer(schema, "state-copy", Locale.ENGLISH)
					.surface();
				assertEquals(List.of("coats@0-5+1"), terms(surface, "Coats"));
				final TokenStream stream = step.output;
				assertNotNull(stream);
				assertFalse(stream.hasAttribute(TypeAttribute.class));
				final List<Class<? extends Attribute>> before = new ArrayList<>();
				stream.getAttributeClassesIterator().forEachRemaining(before::add);

				assertNull(FulltextQueryVariants.ofUnstemmed(surface, new String[]{"Coats"}));

				assertSame(stream, step.output);
				final List<Class<? extends Attribute>> after = new ArrayList<>();
				stream.getAttributeClassesIterator().forEachRemaining(after::add);
				assertEquals(before, after);
			}
		}

		/** A late wrapping failure must close the normalization stream and retain the original exception. */
		@Test
		@DisplayName("Closes stemmer normalization and suppresses close failure beneath the wrapping failure")
		void shouldCloseNormalizationWhenLaterOperationFailsToWrap() {
			final FailingVariantWords stemmer = new FailingVariantWords();
			final FulltextChainCompiler compiler = new FulltextChainCompiler(
				registryWith(builtInWords(stemmer), builtInWords(new FailToWrap()))
			);
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"close-normalization", List.of(), SPLITTING,
				List.of(wordsStep(stemmer.getName()), wordsStep(FailToWrap.NAME)),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			try (final FulltextAnalyzer diagnostic = new FulltextAnalyzer(
				resolved.analyzer(), compileReplay(compiler, resolved)
			)) {
				final EvitaInvalidUsageException failure = assertThrows(EvitaInvalidUsageException.class,
					() -> terms(diagnostic, "coats"));
				assertEquals(FailToWrap.MESSAGE, failure.getMessage());
				assertTrue(stemmer.closed.get(), "The stemmer's normalization stream was opened during wrapping.");
				assertArrayEquals(new Throwable[]{stemmer.closeFailure}, failure.getSuppressed());
			}
		}

		@Test
		@DisplayName("Skips origin replay for an extension requiring the stemmer's keyword attribute")
		void shouldSkipReplayWithAttributeDependentSuffix() {
			assertSkipsExtensionReplay(new ReplaySensitiveWords(false));
		}

		@Test
		@DisplayName("Skips origin replay for an extension using a cloned attribute source")
		void shouldSkipReplayWithClonedAttributes() {
			assertSkipsExtensionReplay(new ReplaySensitiveWords(true));
		}

		private void assertSkipsExtensionReplay(@Nonnull ReplaySensitiveWords step) {
			final ResolvedFulltextAnalyzer resolved = stepProfile(step);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(step));
			try (
				final FulltextAnalyzer production = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileWordChain(resolved, new ArrayList<>())
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				assertEquals(List.of("coat@0-5+1"), terms(production, "coats"));
				assertNull(variants.ofWord(new String[]{"coats"}, false));
				assertEquals(1, step.wrapCount, "Only normal word analysis should wrap the extension.");
			}
		}

		/** A shared output can conceal an incompatible private destination for full token state. */
		@Test
		@DisplayName("Keeps query tokens when a provider uses private token state")
		void shouldKeepQueryTokensWithoutReplayWhenProviderUsesPrivateState() {
			final ScratchTransferWords step = new ScratchTransferWords(false);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(step));
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"private-scratch", List.of(), SPLITTING,
				List.of(lowercase(), englishStemming(), wordsStep(step.getName())),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			try (
				final FulltextAnalyzer production = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileWordChain(resolved, new ArrayList<>())
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				assertEquals(List.of("coat@0-5+1"), terms(production, "coats"));
				assertNull(variants.ofWord(new String[]{"coats"}, false));
			}
		}

		@Test
		@DisplayName("Keeps a stem with an unavailable comparison when its lookup suffix is empty")
		void shouldAcceptEmptyVariantLookupSuffixWithoutTermAttribute() {
			final LookupSuffixWords step = new LookupSuffixWords(false);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(step)));
			final ResolvedFulltextAnalyzer resolved = stepProfile(step);
			try (final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)) {
				assertEquals(List.of(new FulltextQueryVariant("coat", FulltextVariantOrigin.STEM, null, List.of())),
					variants.ofWord(new String[]{"coats"}, false));
				assertTrue(step.ended.get(), "The empty lookup suffix must finish its stream.");
			}
		}

		@Test
		@DisplayName("Rejects a token emitted by a variant lookup suffix without a term attribute")
		void shouldRejectVariantLookupSuffixEmittingWithoutTermAttribute() {
			final LookupSuffixWords step = new LookupSuffixWords(true);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(step)));
			final ResolvedFulltextAnalyzer resolved = stepProfile(step);
			try (final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)) {
				final GenericEvitaInternalError failure = assertThrows(GenericEvitaInternalError.class,
					() -> variants.ofWord(new String[]{"coats"}, false));
				assertEquals("Fulltext variant lookup suffix emitted a token without CharTermAttribute.",
					failure.getMessage());
			}
		}

		/** The normalizer belongs to diagnostics even when its close fails after the main stream succeeded. */
		@Test
		@DisplayName("Fails diagnostics when normalization close fails")
		void shouldFailWhenNormalizationCloseFails() {
			final FailingVariantWords stemmer = new FailingVariantWords();
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(stemmer)));
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"close-normalization", List.of(), SPLITTING, List.of(wordsStep(stemmer.getName())),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			try (
				final FulltextAnalyzer production = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileWordChain(resolved, new ArrayList<>())
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				assertEquals(List.of("coats@0-5+1"), terms(production, "coats"));
				final GenericEvitaInternalError failure = assertThrows(GenericEvitaInternalError.class,
					() -> variants.ofWord(new String[]{"coats"}, false));
				assertEquals("Failed to analyse text with analyzer `close-normalization`: Normalization close failed.",
					failure.getMessage());
				assertTrue(stemmer.closed.get());
			}
		}

		/** A fresh independent component emits offsets only when its private word driver requests them. */
		@Test
		@DisplayName("Keeps ordinary coordinates when an extension needs requested offsets")
		void shouldKeepOrdinaryCoordinatesWhenProviderNeedsOffsetRequest() {
			final DemandOffsetsWords step = new DemandOffsetsWords(false);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(step));
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"offset-demand", List.of(), SPLITTING, List.of(wordsStep(step.getName())),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			try (
				final FulltextAnalyzer production = new FulltextAnalyzer(
					resolved.analyzer(), compiler.compileWordChain(resolved, new ArrayList<>())
				);
				final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)
			) {
				final List<String> expected = List.of("coats@0-5+1");
				assertEquals(expected, terms(production, "coats"));
				assertNull(variants.ofWord(new String[]{"coats"}, false));
			}
		}

		/** A provider may expose a type attribute that ordinary analysis never reads. */
		@Test
		@DisplayName("Skips replay when an extension exposes an unreadable type")
		void shouldSkipReplayWhenExtensionExposesUnreadableType() {
			final DemandOffsetsWords step = new DemandOffsetsWords(true);
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(EMPTY_CATALOG)
				.withFulltextAnalyzer("unreadable-type", a -> a.words(wordsStep(step.getName())))
				.toInstance();
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(registryWith(step))) {
				final CompiledFulltextAnalyzer production =
					registry.getCompiledAnalyzer(schema, "unreadable-type", Locale.ENGLISH);
				try (final FulltextQueryVariants variants = registry.compileQueryVariants(production)) {
					final String[] inputs = {"coats"};
					assertEquals(List.of("coats@0-5+1"), terms(production.word(), "coats"));
					assertEquals(List.of("coats@0-5+1"), terms(production.surface(), "coats"));
					assertNull(variants.ofWord(inputs, false));
					assertNull(FulltextQueryVariants.ofUnstemmed(production.surface(), inputs));
				}
			}
		}

		/** A diagnostic-only coordinate change invalidates provenance for the word. */
		@Test
		@DisplayName("Fails diagnostics when the token coordinates diverge")
		void shouldFailWhenDiagnosticCoordinatesDiverge() {
			final ScratchTransferWords step = new ScratchTransferWords(true);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(step)));
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"coordinate-divergence", List.of(), SPLITTING,
				List.of(lowercase(), englishStemming(), wordsStep(step.getName())),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			try (final FulltextQueryVariants variants = diagnosticVariants(compiler, resolved)) {
				final GenericEvitaInternalError failure = assertThrows(GenericEvitaInternalError.class,
					() -> variants.ofWord(new String[]{"coats"}, false));
				assertEquals(
					"Fulltext diagnostic and ordinary token streams diverged for analyzer coordinate-divergence.",
					failure.getMessage()
				);
			}
		}

		/** A failure only the diagnostic stream meets is a broken replay, not an ordinary analysis failure. */
		@Test
		@DisplayName("Wraps a failure of the diagnostic stream and passes an evitaDB error through unchanged")
		void shouldWrapDiagnosticStreamFailure() {
			final IllegalStateException failure = new IllegalStateException("The diagnostic stream fails.");
			final DiagnosticFailureWords failing = new DiagnosticFailureWords(failure);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(failing)));
			try (final FulltextQueryVariants variants = diagnosticVariants(compiler, stepProfile(failing))) {
				final GenericEvitaInternalError wrapped = assertThrows(GenericEvitaInternalError.class,
					() -> variants.ofWord(new String[]{"coats"}, false));

				assertEquals("Fulltext diagnostic word analysis failed for analyzer variant-test.",
					wrapped.getMessage());
				assertSame(failure, wrapped.getCause());
			}

			final EvitaInvalidUsageException usage = new EvitaInvalidUsageException("The diagnostic input is refused.");
			final DiagnosticFailureWords refusing = new DiagnosticFailureWords(usage);
			final FulltextChainCompiler refusingCompiler =
				new FulltextChainCompiler(registryWith(builtInWords(refusing)));
			try (final FulltextQueryVariants variants = diagnosticVariants(refusingCompiler, stepProfile(refusing))) {
				assertSame(usage, assertThrows(EvitaInvalidUsageException.class,
					() -> variants.ofWord(new String[]{"coats"}, false)));
			}
		}

		/** A replayed built-in chain reads the token type, so a type that cannot be read fails the record. */
		@Test
		@DisplayName("Wraps a token type the replayed stream cannot read")
		void shouldWrapUnreadableTokenTypeOfReplayedStream() {
			final DemandOffsetsWords step = new DemandOffsetsWords(true);
			final FulltextChainCompiler compiler = new FulltextChainCompiler(registryWith(builtInWords(step)));
			try (final FulltextQueryVariants variants = diagnosticVariants(compiler, stepProfile(step))) {
				final GenericEvitaInternalError failure = assertThrows(GenericEvitaInternalError.class,
					() -> variants.ofWord(new String[]{"coats"}, false));

				assertEquals("Cannot read fulltext token type for analyzer variant-test.", failure.getMessage());
				assertEquals("Token type is unreadable.", failure.getCause().getMessage());
			}
		}

		/** Only the prepared query word chain carries the operations a replay may reuse. */
		@Test
		@DisplayName("Refuses to replay a chain that is not a compiled keyword word chain")
		void shouldRejectReplayOfChainThatIsNotCompiledKeywordWordChain() {
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer(
				"standard", List.of(), SPLITTING, List.of(lowercase()),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			final FulltextChainCompiler compiler = FulltextChainCompilerTest.this.compiler;
			try (
				final Analyzer tokenized = compiler.compile(resolved, FulltextAnalysisSide.QUERY);
				final Analyzer foreign = new KeywordAnalyzer()
			) {
				for (final Analyzer chain : List.of(tokenized, foreign)) {
					assertEquals("Fulltext variant replay requires a compiled keyword word chain.",
						assertThrows(GenericEvitaInternalError.class,
							() -> compiler.compileVariantOriginWordChain(chain)).getMessage());
				}
			}
		}

		/**
		 * The replay recognizes built-in factories by class; a built-in step missing from that list would silently
		 * drop every origin of the analyzers that place it.
		 */
		@ParameterizedTest
		@ValueSource(strings = {"cs", "sk", "pl", "ro", "en", "de"})
		@DisplayName("Replays the word chains of both built-in analyzers in every built-in language")
		void shouldReplayBuiltInAnalyzersInEveryBuiltInLanguage(@Nonnull String language) {
			final Locale locale = Locale.forLanguageTag(language);
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				for (final String name : List.of(FulltextAnalyzerSchemaContract.TEXT,
					FulltextAnalyzerSchemaContract.HTML_TEXT)) {
					final CompiledFulltextAnalyzer compiled = registry.getCompiledAnalyzer(SCHEMA, name, locale);
					try (final FulltextQueryVariants variants = registry.compileQueryVariants(compiled)) {
						assertNotNull(variants.ofWord(new String[]{"words"}, false), name);
						assertNotNull(variants.ofWord(new String[]{"words"}, true), name);
					}
				}
			}
		}

		/** ASCII folding is a built-in step no built-in analyzer places. */
		@Test
		@DisplayName("Replays a word chain that folds to ASCII")
		void shouldReplayAsciiFoldingChain() {
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(EMPTY_CATALOG)
				.withFulltextAnalyzer("folded", a -> a.words(lowercase(), asciiFolding()))
				.toInstance();
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				final CompiledFulltextAnalyzer compiled =
					registry.getCompiledAnalyzer(schema, "folded", Locale.ENGLISH);
				try (final FulltextQueryVariants variants = registry.compileQueryVariants(compiled)) {
					assertEquals(
						List.of(new FulltextQueryVariant("cafe", FulltextVariantOrigin.WORD, null, List.of())),
						variants.ofWord(new String[]{"Café"}, false)
					);
				}
			}
		}

		/**
		 * Neither the diagnostic chain nor its ordinary companion hands the wrapped reader to a tokenizer when building
		 * the components fails on first use, so each closes it. Production chains keep Lucene's sequence and leave it.
		 */
		@Test
		@DisplayName("Closes the wrapped reader on diagnostic first-use failure")
		void shouldCloseWrappedReaderWhenDiagnosticFirstUseFails() {
			assertReaderCleanup(true, false);
		}

		/** A text step failing to wrap releases the reader the text steps before it have already wrapped. */
		@Test
		@DisplayName("Closes the reader wrapped so far when a later query text step fails to wrap")
		void shouldCloseWrappedReaderWhenLaterTextStepFailsToWrap() {
			assertReaderCleanup(false, true);
			assertReaderCleanup(true, true);
		}

		/**
		 * Checks that reader cleanup remains secondary to the wrapping failure: a second query text step failing to
		 * wrap, or a words step failing while the first use builds the components. A diagnostic chain is checked
		 * directly and through labelling, which runs its ordinary companion first.
		 */
		private void assertReaderCleanup(boolean diagnostic, boolean textStepFails) {
			final TrackedQueryText step = new TrackedQueryText();
			final FailToWrap wordsFailure = new FailToWrap();
			final FailToWrapText textFailure = new FailToWrapText();
			final FulltextChainCompiler compiler = new FulltextChainCompiler(diagnostic
				? registryWith(builtInText(step), builtInWords(wordsFailure), builtInText(textFailure))
				: registryWith(step, wordsFailure, textFailure));
			final ResolvedFulltextAnalyzer resolved = new ResolvedFulltextAnalyzer("reader-cleanup",
				textStepFails
					? List.of(textStep(step.getName()), textStep(FailToWrapText.NAME))
					: List.of(textStep(step.getName())),
				SPLITTING, textStepFails ? List.of(lowercase()) : List.of(wordsStep(FailToWrap.NAME)),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
			try (final FulltextAnalyzer chain = new FulltextAnalyzer(resolved.analyzer(), diagnostic
				? compileReplay(compiler, resolved)
				: compiler.compileWordChain(resolved, new ArrayList<>()))) {
				assertWrappedReaderClosed(step, () -> terms(chain, "coats"));
				if (diagnostic) {
					step.closed.set(false);
					try (final FulltextQueryVariants variants = new FulltextQueryVariants(chain, chain)) {
						assertWrappedReaderClosed(step, () -> variants.ofWord(new String[]{"coats"}, false));
					}
				}
			}
		}

		/** Runs one analysis that must fail with the wrapping failure after closing the reader wrapped so far. */
		private void assertWrappedReaderClosed(@Nonnull TrackedQueryText step, @Nonnull Executable analysis) {
			final EvitaInvalidUsageException failure = assertThrows(EvitaInvalidUsageException.class, analysis);
			assertEquals(FailToWrap.MESSAGE, failure.getMessage());
			assertTrue(step.closed.get());
			assertArrayEquals(new Throwable[]{step.closeFailure}, failure.getSuppressed());
		}

		/** Builds the English profile used with each test-only words operation. */
		@Nonnull
		private ResolvedFulltextAnalyzer stepProfile(@Nonnull FulltextWordsAnalysisStepFactory step) {
			return new ResolvedFulltextAnalyzer(
				"variant-test", List.of(), SPLITTING,
				List.of(lowercase(), englishStemming(), wordsStep(step.getName())),
				new FulltextAnalysisContext(Locale.ENGLISH, Map.of())
			);
		}

		/** Creates a replay from a prepared word chain and releases that chain's stream resources. */
		@Nullable
		private Analyzer compileReplay(
			@Nonnull FulltextChainCompiler compiler, @Nonnull ResolvedFulltextAnalyzer resolved
		) {
			try (final Analyzer prepared = compiler.compileWordChain(resolved, new ArrayList<>())) {
				return compiler.compileVariantOriginWordChain(prepared);
			}
		}

		/** Compiles the single diagnostic chain owned by a no-text-step holder. */
		@Nonnull
		private FulltextQueryVariants diagnosticVariants(
			@Nonnull FulltextChainCompiler compiler, @Nonnull ResolvedFulltextAnalyzer resolved
		) {
			final Analyzer chain = compileReplay(compiler, resolved);
			final FulltextAnalyzer diagnostic = chain == null ? null : new FulltextAnalyzer(resolved.analyzer(), chain);
			return new FulltextQueryVariants(diagnostic, diagnostic);
		}

		/** Compares token order and coordinates for a profile with synonyms, stop words and optional text steps. */
		private void assertDiagnosticTokens(@Nonnull FulltextAnalyzer production, @Nonnull String[] inputs) {
			try (final FulltextAnalyzer diagnostic = production.compileVariantOriginWordChain(
				FulltextChainCompilerTest.this.compiler
			)) {
				assertNotNull(diagnostic);
				for (final String input : inputs) {
					final List<String> expected = terms(production, input);
					final List<String> typed = new ArrayList<>(expected.size());
					diagnostic.analyzeVariants(input, (term, synonym, provenance, stemmed, preStem, spelling,
						start, end, increment) -> typed.add(term + "@" + start + "-" + end + "+" + increment));
					assertEquals(expected, terms(diagnostic, input), input);
					assertEquals(expected, typed, input);
				}
			}
		}

		/** Verifies that surface or fragment variants preserve array positions. */
		private void assertUnstemmedTerms(@Nonnull FulltextAnalyzer chain, @Nonnull String[] inputs) {
			assertVariantTerms(chain, inputs, FulltextQueryVariants.ofUnstemmed(chain, inputs));
		}

		/** Compares ordered variant terms with the exact production word loop for one part. */
		private void assertVariantTerms(
			@Nonnull FulltextAnalyzer wordChain, @Nonnull String[] inputs,
			@Nonnull List<FulltextQueryVariant> variants
		) {
			final Set<String> terms = CollectionUtils.createLinkedHashSet(4);
			for (final String term : inputs) {
				wordChain.analyze(term, (value, surface, start, end, increment) -> {
					if (!value.isEmpty()) {
						terms.add(value);
					}
				});
			}
			assertArrayEquals(terms.toArray(String[]::new),
				variants.stream().map(FulltextQueryVariant::term).toArray(String[]::new));
		}
	}

	/**
	 * Injects a fault or token-state change at a built-in words factory. The spy exists only because the replay runs
	 * built-in factories alone and recognizes them by class, which a test step cannot extend.
	 */
	@Nonnull
	private static FulltextWordsAnalysisStepFactory builtInWords(@Nonnull FulltextWordsAnalysisStepFactory fault) {
		final LowercaseAnalysisStepFactory factory = spy(new LowercaseAnalysisStepFactory());
		doReturn(fault.getName()).when(factory).getName();
		doReturn(fault.getSides()).when(factory).getSides();
		doAnswer(call -> fault.create(call.getArgument(0), call.getArgument(1)))
			.when(factory).create(anyMap(), any(FulltextAnalysisContext.class));
		return factory;
	}

	/**
	 * Injects a reader wrapping or close failure at a built-in text factory. The spy exists only because the replay
	 * runs built-in factories alone and recognizes them by class, which a test step cannot extend.
	 */
	@Nonnull
	private static FulltextTextAnalysisStepFactory builtInText(@Nonnull FulltextTextAnalysisStepFactory fault) {
		final HtmlStripAnalysisStepFactory factory = spy(new HtmlStripAnalysisStepFactory());
		doReturn(fault.getName()).when(factory).getName();
		doReturn(fault.getSides()).when(factory).getSides();
		doAnswer(call -> fault.create(call.getArgument(0), call.getArgument(1)))
			.when(factory).create(anyMap(), any(FulltextAnalysisContext.class));
		return factory;
	}

	/** Drops a final s so the lookup space can collapse terms that differ at the stemmer boundary. */
	private static final class TrailingPluralNormalization extends TestStep
		implements FulltextWordsAnalysisStepFactory {
		/** Supplies the registration name. */
		@Nonnull
		@Override
		public String getName() {
			return "test-trailing-plural-normalization";
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Builds the lookup transform. */
		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			final Pattern ending = Pattern.compile("s$");
			return (words, side) -> new PatternReplaceFilter(words, ending, "", false);
		}
	}

	/** Copies tokens into an independent source with either packed or individually registered attributes. */
	private static final class StateCopyingWords extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** Whether the stream forwards Lucene's packed state as a unit. */
		private final boolean packed;
		/** Most recently built stream, for inspecting its attribute layout after reuse. */
		@Nullable private TokenStream output;

		/** Selects the transfer mode and independent source's factory. */
		private StateCopyingWords(boolean packed) {
			this.packed = packed;
		}

		/** Supplies the registration name. */
		@Nonnull
		@Override
		public String getName() {
			return "test-state-copy";
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Builds the operation that transfers tokens to a new source. */
		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> {
				final CharTermAttribute inputTerm = words.addAttribute(CharTermAttribute.class);
				final OffsetAttribute inputOffset = words.addAttribute(OffsetAttribute.class);
				final PositionIncrementAttribute inputIncrement = words.addAttribute(PositionIncrementAttribute.class);
				final TokenStream independent = new TokenStream(this.packed
					? TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY : AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY
				) {
					@Nonnull private final CharTermAttribute term = addAttribute(CharTermAttribute.class);
					@Nonnull private final OffsetAttribute offset = addAttribute(OffsetAttribute.class);
					@Nonnull private final PositionIncrementAttribute increment =
						addAttribute(PositionIncrementAttribute.class);

					/** Forwards each emitted token without sharing Lucene attributes. */
					@Override
					public boolean incrementToken() throws IOException {
						if (!words.incrementToken()) {
							return false;
						}
						if (StateCopyingWords.this.packed) {
							restoreState(words.captureState());
						} else {
							this.term.copyBuffer(inputTerm.buffer(), 0, inputTerm.length());
							this.offset.setOffset(inputOffset.startOffset(), inputOffset.endOffset());
							this.increment.setPositionIncrement(inputIncrement.getPositionIncrement());
						}
						return true;
					}

					/** Resets the wrapped stream. */
					@Override
					public void reset() throws IOException {
						words.reset();
					}

					/** Ends the wrapped stream. */
					@Override
					public void end() throws IOException {
						words.end();
					}

					/** Closes the wrapped stream. */
					@Override
					public void close() throws IOException {
						words.close();
					}
				};
				if (this.packed) {
					independent.addAttribute(KeywordAttribute.class);
				}
				this.output = independent;
				return independent;
			};
		}
	}

	/** Preserves normal word analysis and supplies a separate stream for suffix lookup. */
	private static final class LookupSuffixWords extends TestStep implements FulltextWordsAnalysisStepFactory {
		private final boolean emit;
		private final AtomicBoolean ended = new AtomicBoolean();

		private LookupSuffixWords(boolean emit) {
			this.emit = emit;
		}

		@Nonnull
		@Override
		public String getName() {
			return "test-lookup-suffix";
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> {
				if (words.hasAttribute(KeywordAttribute.class)) {
					return words;
				}
				return new TokenStream() {
					private boolean emitted;

					@Override
					public boolean incrementToken() {
						if (this.emitted || !LookupSuffixWords.this.emit) {
							return false;
						}
						this.emitted = true;
						return true;
					}

					@Override
					public void reset() throws IOException {
						super.reset();
						this.emitted = false;
					}

					@Override
					public void end() throws IOException {
						super.end();
						LookupSuffixWords.this.ended.set(true);
					}

					@Override
					public void close() throws IOException {
						words.close();
					}
				};
			};
		}
	}

	/** Exercises state owned by the real stemmer and a provider with its own destination. */
	private static final class ReplaySensitiveWords extends TestStep implements FulltextWordsAnalysisStepFactory {
		private final boolean cloned;
		private int wrapCount;

		private ReplaySensitiveWords(boolean cloned) {
			this.cloned = cloned;
		}

		@Nonnull
		@Override
		public String getName() {
			return "test-replay-sensitive";
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> {
				this.wrapCount++;
				if (!words.hasAttribute(KeywordAttribute.class)) {
					throw new IllegalStateException("The stemmer must install KeywordAttribute before this operation.");
				}
				if (!this.cloned) {
					return words;
				}
				return new TokenStream(words.cloneAttributes()) {
					@Override
					public boolean incrementToken() throws IOException {
						if (!words.incrementToken()) {
							return false;
						}
						restoreState(words.captureState());
						return true;
					}

					@Override
					public void reset() throws IOException {
						words.reset();
					}

					@Override
					public void end() throws IOException {
						words.end();
					}

					@Override
					public void close() throws IOException {
						words.close();
					}
				};
			};
		}
	}

	/** Transfers full state through private scratch while leaving the output source shared. */
	private static final class ScratchTransferWords extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** Whether to change the coordinates on the diagnostic path. */
		private final boolean shiftDiagnosticOffset;

		/** Selects private state transfer or diagnostic-only coordinate divergence. */
		private ScratchTransferWords(boolean shiftDiagnosticOffset) {
			this.shiftDiagnosticOffset = shiftDiagnosticOffset;
		}

		/** Supplies the registration name. */
		@Nonnull
		@Override
		public String getName() {
			return "test-scratch-transfer";
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Creates a filter with a private packed destination for the incoming token state. */
		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> {
				final AttributeSource scratch = new AttributeSource(TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY);
				scratch.addAttribute(CharTermAttribute.class);
				scratch.addAttribute(KeywordAttribute.class);
				return new TokenFilter(words) {
					/** Copies each incoming token to the private source before forwarding it. */
					@Override
					public boolean incrementToken() throws IOException {
						if (!this.input.incrementToken()) {
							return false;
						}
						if (ScratchTransferWords.this.shiftDiagnosticOffset) {
							if (hasAttribute(FulltextVariantOriginAttribute.class)) {
								final OffsetAttribute offset = getAttribute(OffsetAttribute.class);
								offset.setOffset(1, offset.endOffset());
							}
						} else {
							scratch.restoreState(this.input.captureState());
						}
						return true;
					}
				};
			};
		}
	}

	/** Fails on the first token of a diagnostic stream and passes every token of an ordinary one. */
	private static final class DiagnosticFailureWords extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** The failure thrown from the diagnostic stream. */
		private final RuntimeException failure;

		/** Selects the failure the diagnostic stream throws. */
		private DiagnosticFailureWords(@Nonnull RuntimeException failure) {
			this.failure = failure;
		}

		/** Supplies the registration name. */
		@Nonnull
		@Override
		public String getName() {
			return "test-diagnostic-failure";
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Creates a filter that tells the diagnostic stream by its origin attribute. */
		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> new TokenFilter(words) {
				/** Throws once a diagnostic token arrives. */
				@Override
				public boolean incrementToken() throws IOException {
					if (!this.input.incrementToken()) {
						return false;
					}
					if (hasAttribute(FulltextVariantOriginAttribute.class)) {
						throw DiagnosticFailureWords.this.failure;
					}
					return true;
				}
			};
		}
	}

	/** Exposes offsets only when a consumer requests them on the independent destination. */
	private static final class DemandOffsetsWords extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** Whether the optional type read fails. */
		private final boolean unreadableType;

		/** Selects whether the independent source has an unreadable type attribute. */
		private DemandOffsetsWords(boolean unreadableType) {
			this.unreadableType = unreadableType;
		}

		/** Supplies the registration name. */
		@Nonnull
		@Override
		public String getName() {
			return "test-demand-offsets";
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Copies tokens and only fills coordinate attributes requested before the read. */
		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> {
				final CharTermAttribute sourceTerm = words.addAttribute(CharTermAttribute.class);
				final OffsetAttribute sourceOffsets = words.addAttribute(OffsetAttribute.class);
				final TokenStream independent = new TokenStream(AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY) {
					@Nonnull private final CharTermAttribute term = addAttribute(CharTermAttribute.class);

					/** Copies each token and its offsets when the attribute was requested. */
					@Override
					public boolean incrementToken() throws IOException {
						if (!words.incrementToken()) {
							return false;
						}
						this.term.copyBuffer(sourceTerm.buffer(), 0, sourceTerm.length());
						final OffsetAttribute offsets = getAttribute(OffsetAttribute.class);
						if (offsets != null) {
							offsets.setOffset(sourceOffsets.startOffset(), sourceOffsets.endOffset());
						}
						return true;
					}

					/** Resets the wrapped stream. */
					@Override
					public void reset() throws IOException {
						words.reset();
					}

					/** Closes the wrapped stream. */
					@Override
					public void close() throws IOException {
						words.close();
					}
				};
				if (this.unreadableType) {
					independent.addAttributeImpl(new TypeAttributeImpl() {
						/** Fails only when reading the optional token type. */
						@Nonnull
						@Override
						public String type() {
							throw new IllegalStateException("Token type is unreadable.");
						}
					});
				}
				return independent;
			};
		}
	}

	/** Owns a query reader wrapper with observable, failing cleanup. */
	private static final class TrackedQueryText extends TestStep implements FulltextTextAnalysisStepFactory {
		/** Set when the wrapper is closed. */
		@Nonnull private final AtomicBoolean closed = new AtomicBoolean();
		/** Raised during cleanup after the delegate closes. */
		@Nonnull private final IOException closeFailure = new IOException("Query reader close failed.");

		/** Supplies the registration name. */
		@Nonnull
		@Override
		public String getName() {
			return "test-tracked-query-text";
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Wraps the query reader with a resource whose release is observable. */
		@Nonnull
		@Override
		public FulltextTextAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (reader, side) -> new FilterReader(reader) {
				/** Releases the wrapped reader and reports the cleanup failure. */
				@Override
				public void close() throws IOException {
					TrackedQueryText.this.closed.set(true);
					super.close();
					throw TrackedQueryText.this.closeFailure;
				}
			};
		}
	}

	/** Supplies a stemmer normalization stream whose closure can be observed. */
	private static final class FailingVariantWords extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** Indicates the normalization stream was closed. */
		@Nonnull private final AtomicBoolean closed = new AtomicBoolean();
		/** Error raised when closing that stream. */
		@Nonnull private final IOException closeFailure = new IOException("Normalization close failed.");

		/** Supplies the registration name. */
		@Nonnull
		@Override
		public String getName() {
			return "test-failing-variant-words";
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Builds a pass-through stemmer with a normalization stream that fails during close. */
		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return new FulltextWordsAnalysisOperation() {
				/** Leaves the emitted tokens untouched. */
				@Nonnull
				@Override
				public TokenStream wrap(@Nonnull TokenStream words, @Nonnull FulltextAnalysisSide side) {
					return words;
				}

				/** Declares the capture boundary. */
				@Nonnull
				@Override
				public Set<FulltextAnalysisTrait> getTraits(@Nonnull FulltextAnalysisSide side) {
					return Set.of(FulltextAnalysisTrait.STEMS);
				}

				/** Creates the normalization stream whose cleanup the test observes. */
				@Nonnull
				@Override
				public TokenStream wrapQuerySurface(@Nonnull TokenStream words) {
					return new TokenFilter(words) {
						/** Forwards a token from the normalization input. */
						@Override
						public boolean incrementToken() throws IOException {
							return this.input.incrementToken();
						}

						/** Reports that the stream was closed, then fails. */
						@Override
						public void close() throws IOException {
							FailingVariantWords.this.closed.set(true);
							super.close();
							throw FailingVariantWords.this.closeFailure;
						}
					};
				}
			};
		}
	}

	/** Exercises downstream operations that clear token state or emit a synonym using only its type. */
	private static final class RewriteTokenState extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** Whether the filter adds a synonym after each ordinary token. */
		private final boolean emitSynonym;

		/** Chooses between clearing token state and emitting synonyms. */
		private RewriteTokenState(boolean emitSynonym) {
			this.emitSynonym = emitSynonym;
		}

		/** Supplies the provider's registration name. */
		@Nonnull
		@Override
		public String getName() {
			return "test-rewrite-token-state";
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Creates the provider's query words operation. */
		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> new TokenFilter(words) {
				@Nonnull private final CharTermAttribute term = addAttribute(CharTermAttribute.class);
				@Nonnull private final OffsetAttribute offset = addAttribute(OffsetAttribute.class);
				@Nonnull private final PositionIncrementAttribute increment =
					addAttribute(PositionIncrementAttribute.class);
				@Nonnull private final TypeAttribute type = addAttribute(TypeAttribute.class);
				@Nullable private State pending;

				/** Provides an extra typed synonym or clears and restores just the ordinary token's coordinates. */
				@Override
				public boolean incrementToken() throws IOException {
					if (this.pending != null) {
						restoreState(this.pending);
						this.pending = null;
						this.term.setEmpty().append("parka");
						this.increment.setPositionIncrement(0);
						this.type.setType(SynonymGraphFilter.TYPE_SYNONYM);
						return true;
					}
					if (!this.input.incrementToken()) {
						return false;
					}
					if (RewriteTokenState.this.emitSynonym) {
						this.pending = captureState();
					} else {
						final String value = this.term.toString();
						final int start = this.offset.startOffset();
						final int end = this.offset.endOffset();
						final int step = this.increment.getPositionIncrement();
						clearAttributes();
						this.term.append(value);
						this.offset.setOffset(start, end);
						this.increment.setPositionIncrement(step);
					}
					return true;
				}

				/** Drops a pending synonym before reusing the stream. */
				@Override
				public void reset() throws IOException {
					super.reset();
					this.pending = null;
				}
			};
		}
	}

	/**
	 * Types every synonym as an ordinary word and leaves all other token state alone, as a provider step that rebuilds
	 * the token type would: the inherited synonym mark then reaches the typed driver on an ordinary token.
	 */
	private static final class RetypeSynonymsAsWords extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** Supplies the registration name. */
		@Nonnull
		@Override
		public String getName() {
			return "test-retype-synonyms-as-words";
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Creates the filter replacing the synonym token type. */
		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> new TokenFilter(words) {
				@Nonnull private final TypeAttribute type = addAttribute(TypeAttribute.class);

				/** Forwards the token, typing a synonym as an ordinary word. */
				@Override
				public boolean incrementToken() throws IOException {
					if (!this.input.incrementToken()) {
						return false;
					}
					if (SynonymGraphFilter.TYPE_SYNONYM.equals(this.type.type())) {
						this.type.setType(TypeAttribute.DEFAULT_TYPE);
					}
					return true;
				}
			};
		}
	}

	/** Fails whenever the query text phase asks it to wrap a reader. */
	private static final class FailToWrapText extends TestStep implements FulltextTextAnalysisStepFactory {
		/** The step's name. */
		static final String NAME = "test-fail-to-wrap-text";

		/** Supplies the registration name. */
		@Nonnull
		@Override
		public String getName() {
			return NAME;
		}

		/** Applies only during query analysis. */
		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of(FulltextAnalysisSide.QUERY);
		}

		/** Creates an operation that throws the same failure as the failing words step. */
		@Nonnull
		@Override
		public FulltextTextAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return (reader, side) -> {
				throw new EvitaInvalidUsageException(FailToWrap.MESSAGE);
			};
		}
	}

	/**
	 * Base of the test providers: a parameterless step at version 1.
	 */
	private abstract static class TestStep implements AnalysisStepFactory {
		@Nonnull
		@Override
		public List<AnalysisStepParameterDescriptor> getParameters() {
			return List.of();
		}

		@Override
		public void validate(@Nonnull Map<String, Serializable> parameters) {
			// parameterless
		}

		@Nonnull
		public Set<String> getIndexSideParameters() {
			return Set.of();
		}

		public int getBehaviourVersion() {
			return 1;
		}
	}

	/**
	 * A words step acting on the query side only, which drops every word - easy to tell from no step at all.
	 */
	private static final class DropAllOnQuerySide extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** The step's name. */
		static final String NAME = "test-drop-all-on-query-side";

		@Nonnull
		@Override
		public String getName() {
			return NAME;
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return EnumSet.of(FulltextAnalysisSide.QUERY);
		}

		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters,
			@Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> new FilteringTokenFilter(words) {
				@Override
				protected boolean accept() {
					return false;
				}
			};
		}
	}

	/**
	 * A words step on both sides whose filter remembers being closed.
	 */
	private static final class TrackClose extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** The step's name. */
		static final String NAME = "test-track-close";
		/** Set when a filter of the step is closed. */
		final AtomicBoolean closed = new AtomicBoolean();

		@Nonnull
		@Override
		public String getName() {
			return NAME;
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return EnumSet.allOf(FulltextAnalysisSide.class);
		}

		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters,
			@Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> new TokenFilter(words) {
				@Override
				public boolean incrementToken() throws IOException {
					return this.input.incrementToken();
				}

				@Override
				public void close() throws IOException {
					TrackClose.this.closed.set(true);
					super.close();
				}
			};
		}
	}

	/**
	 * A words step on both sides that fails whenever it is asked to wrap a stream.
	 */
	private static final class FailToWrap extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** The step's name. */
		static final String NAME = "test-fail-to-wrap";
		/** The message of the failure. */
		static final String MESSAGE = "Wrapping failed.";

		@Nonnull
		@Override
		public String getName() {
			return NAME;
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return EnumSet.allOf(FulltextAnalysisSide.class);
		}

		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters,
			@Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> {
				throw new EvitaInvalidUsageException(MESSAGE);
			};
		}
	}

	/**
	 * A words step acting on the index side only, which leaves the words as they are.
	 */
	private static final class PassOnIndexSide extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** The step's name. */
		static final String NAME = "test-pass-on-index-side";

		@Nonnull
		@Override
		public String getName() {
			return NAME;
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return EnumSet.of(FulltextAnalysisSide.INDEX);
		}

		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters,
			@Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> words;
		}
	}

	/**
	 * A words step on both sides recording every place it is checked in.
	 */
	private static final class RecordPlacement extends TestStep implements FulltextWordsAnalysisStepFactory {
		/** The step's name. */
		static final String NAME = "test-record-placement";
		/** The places the step was checked in, in order. */
		final List<FulltextWordsPlacement> placements = new ArrayList<>(2);

		@Nonnull
		@Override
		public String getName() {
			return NAME;
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return EnumSet.allOf(FulltextAnalysisSide.class);
		}

		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters,
			@Nonnull FulltextAnalysisContext context
		) {
			return new FulltextWordsAnalysisOperation() {
				@Nonnull
				@Override
				public TokenStream wrap(@Nonnull TokenStream words, @Nonnull FulltextAnalysisSide side) {
					return words;
				}

				@Override
				public void verifyPlacement(@Nonnull FulltextWordsPlacement placement) {
					RecordPlacement.this.placements.add(placement);
				}
			};
		}
	}

	/**
	 * A words step declaring no side.
	 */
	private static final class NoSide extends TestStep implements FulltextWordsAnalysisStepFactory {
		@Nonnull
		@Override
		public String getName() {
			return "test-no-side";
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return Set.of();
		}

		@Nonnull
		@Override
		public FulltextWordsAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters,
			@Nonnull FulltextAnalysisContext context
		) {
			return (words, side) -> words;
		}
	}

	/**
	 * A step implementing the text and the words phase at once - possible only through an operation type serving
	 * both.
	 */
	private static final class TwoPhases extends TestStep
		implements FulltextTextAnalysisStepFactory, FulltextWordsAnalysisStepFactory {

		/** An operation serving both phases. */
		interface BothOperations extends FulltextTextAnalysisOperation, FulltextWordsAnalysisOperation {
		}

		@Nonnull
		@Override
		public String getName() {
			return "test-two-phases";
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return EnumSet.allOf(FulltextAnalysisSide.class);
		}

		@Nonnull
		@Override
		public BothOperations create(
			@Nonnull Map<String, Serializable> parameters,
			@Nonnull FulltextAnalysisContext context
		) {
			throw new UnsupportedOperationException("never compiled");
		}
	}

	/**
	 * A text step replacing a character by another one on the sides it is given, through Lucene's character filter,
	 * which keeps the offsets pointing into the original text.
	 */
	private static final class ReplaceCharacter extends TestStep implements FulltextTextAnalysisStepFactory {
		/** The step's name. */
		@Nonnull private final String name;
		/** The replacement, as the character filter reads it. */
		@Nonnull private final NormalizeCharMap replacement;
		/** The sides the step acts on. */
		@Nonnull private final Set<FulltextAnalysisSide> sides;

		/**
		 * Creates the step.
		 *
		 * @param name        the step's name
		 * @param character   the character to replace
		 * @param replacement the character replacing it
		 * @param sides       the sides the step acts on
		 */
		ReplaceCharacter(
			@Nonnull String name,
			@Nonnull String character,
			@Nonnull String replacement,
			@Nonnull Set<FulltextAnalysisSide> sides
		) {
			final NormalizeCharMap.Builder builder = new NormalizeCharMap.Builder();
			builder.add(character, replacement);
			this.name = name;
			this.replacement = builder.build();
			this.sides = sides;
		}

		@Nonnull
		@Override
		public String getName() {
			return this.name;
		}

		@Nonnull
		@Override
		public Set<FulltextAnalysisSide> getSides() {
			return this.sides;
		}

		@Nonnull
		@Override
		public FulltextTextAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters,
			@Nonnull FulltextAnalysisContext context
		) {
			return (text, side) -> new MappingCharFilter(this.replacement, text);
		}
	}

	/**
	 * A further splitting step replacing a pattern in every word.
	 */
	private static final class ReplaceInWords extends TestStep implements FulltextSplittingAnalysisStepFactory {
		/** The step's name. */
		@Nonnull private final String name;
		/** The pattern to replace. */
		@Nonnull private final Pattern pattern;
		/** The text replacing every match. */
		@Nonnull private final String replacement;

		/**
		 * Creates the step.
		 *
		 * @param name        the step's name
		 * @param regex       the pattern to replace
		 * @param replacement the text replacing every match
		 */
		ReplaceInWords(@Nonnull String name, @Nonnull String regex, @Nonnull String replacement) {
			this.name = name;
			this.pattern = Pattern.compile(regex);
			this.replacement = replacement;
		}

		@Nonnull
		@Override
		public String getName() {
			return this.name;
		}

		@Nonnull
		@Override
		public FulltextSplittingAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters,
			@Nonnull FulltextAnalysisContext context
		) {
			return words -> new PatternReplaceFilter(words, this.pattern, this.replacement, true);
		}
	}

	/**
	 * Compiles a chain over the standard tokenizer and wraps it the way the registry wraps today's chains.
	 *
	 * @param words     the words phase
	 * @param side      the side to compile
	 * @param resources the resources the steps may name
	 * @return the wrapped chain, to be closed by the caller
	 */
	@Nonnull
	private FulltextAnalyzer compile(
		@Nonnull List<AnalysisStep> words,
		@Nonnull FulltextAnalysisSide side,
		@Nonnull Map<String, FulltextResourceContent> resources
	) {
		return compile(words, side, resources, CZECH);
	}

	/**
	 * Compiles a chain over the standard tokenizer for a locale and wraps it the way the registry wraps today's
	 * chains.
	 *
	 * @param words     the words phase
	 * @param side      the side to compile
	 * @param resources the resources the steps may name
	 * @param locale    the locale the chain is built for
	 * @return the wrapped chain, to be closed by the caller
	 */
	@Nonnull
	private FulltextAnalyzer compile(
		@Nonnull List<AnalysisStep> words,
		@Nonnull FulltextAnalysisSide side,
		@Nonnull Map<String, FulltextResourceContent> resources,
		@Nonnull Locale locale
	) {
		return new FulltextAnalyzer(
			"text",
			this.compiler.compile(List.of(), SPLITTING, words, side, new FulltextAnalysisContext(locale, resources))
		);
	}

	/**
	 * Returns the built-in resources the engine serves, the Czech stop list `czech-stop-words` among them.
	 *
	 * @return the resources of the built-in lines
	 */
	@Nonnull
	private static Map<String, FulltextResourceContent> czechResources() {
		return BuiltInFulltextResources.getResources();
	}

	/**
	 * Resolves a built-in analyzer for a locale, compiles one side of it and wraps it the way the registry wraps
	 * today's chains.
	 *
	 * @param analyzer the name of the built-in analyzer
	 * @param side     the side to compile
	 * @param locale   the locale the analyzer is resolved for
	 * @return the wrapped chain, to be closed by the caller
	 */
	@Nonnull
	private FulltextAnalyzer compileBuiltIn(
		@Nonnull String analyzer,
		@Nonnull FulltextAnalysisSide side,
		@Nonnull Locale locale
	) {
		return new FulltextAnalyzer(
			analyzer, this.compiler.compile(ResolvedFulltextAnalyzer.resolve(EMPTY_CATALOG, analyzer, locale), side)
		);
	}

	/**
	 * Returns every term a chain produces for a text, with its offsets and position increment.
	 *
	 * @param analyzer the chain
	 * @param text     the text
	 * @return the terms, comparable across chains
	 */
	@Nonnull
	private static List<String> terms(@Nonnull FulltextAnalyzer analyzer, @Nonnull String text) {
		return collectTerms(analyzer, text).stream()
			.map(term -> term.term() + "@" + term.startOffset() + "-" + term.endOffset() + "+" +
				term.positionIncrement())
			.toList();
	}

	/**
	 * Compiles a chain without a words phase and wraps it the way the registry wraps today's chains.
	 *
	 * @param compiler  the compiler resolving the steps
	 * @param text      the text phase
	 * @param splitting the word splitting
	 * @param side      the side to compile
	 * @return the wrapped chain, to be closed by the caller
	 */
	@Nonnull
	private static FulltextAnalyzer chain(
		@Nonnull FulltextChainCompiler compiler,
		@Nonnull List<AnalysisStep> text,
		@Nonnull List<AnalysisStep> splitting,
		@Nonnull FulltextAnalysisSide side
	) {
		return new FulltextAnalyzer(
			"test", compiler.compile(text, splitting, List.of(), side, new FulltextAnalysisContext(CZECH, Map.of()))
		);
	}

	/**
	 * Returns the text of every term a chain produces for a text.
	 *
	 * @param analyzer the chain
	 * @param text     the text
	 * @return the term texts in stream order
	 */
	@Nonnull
	private static List<String> termTexts(@Nonnull FulltextAnalyzer analyzer, @Nonnull String text) {
		return collectTerms(analyzer, text).stream().map(AnalyzedTerm::term).toList();
	}

	/**
	 * Returns every term a chain produces for a text with its position increment, without the offsets - comparable
	 * between words at different places of a text.
	 *
	 * @param analyzer the chain
	 * @param text     the text
	 * @return the terms as `term+increment`
	 */
	@Nonnull
	private static List<String> termsAndIncrements(@Nonnull FulltextAnalyzer analyzer, @Nonnull String text) {
		return collectTerms(analyzer, text).stream().map(term -> term.term() + "+" + term.positionIncrement()).toList();
	}

}
