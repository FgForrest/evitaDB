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
import io.evitadb.api.requestResponse.schema.builder.InternalCatalogSchemaBuilder;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerWalkthroughTest.FixtureWordsProvider;
import io.evitadb.spi.analysis.FulltextAnalysisSide;
import io.evitadb.test.fulltext.AnalyzedTerm;
import io.evitadb.test.fulltext.FulltextAnalysisTestSupport;
import org.apache.lucene.analysis.Analyzer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.lowercase;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.removeCharacters;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.wordsStep;
import static io.evitadb.index.fulltext.analysis.FulltextAnalyzerWalkthroughTest.registryWith;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.fulltext.FulltextAnalysisTestSupport.SCHEMA;
import static io.evitadb.test.fulltext.FulltextAnalysisTestSupport.collectTerms;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Tests compiled lookup, prepared stop words and ownership when catalog close races compilation. */
@DisplayName("Full-text analyzer registry")
@Tag(ENGINE)
@Tag(FULLTEXT)
class FulltextAnalyzerRegistryTest {
	/** One profile with a query text phase, so text-split chains are compiled separately, and one without. */
	private static final CatalogSchemaContract TEXT_PHASE_SCHEMA = new InternalCatalogSchemaBuilder(SCHEMA)
		.withFulltextAnalyzer("joined", a -> a.text(removeCharacters("-")).words(lowercase()))
		.withFulltextAnalyzer("plain", a -> a.words(lowercase()))
		.toInstance();

	/** The production cache API, with the same real schema used by catalog-free index fixtures. */
	@Nonnull
	private static CompiledFulltextAnalyzer lookup(
		@Nonnull FulltextAnalyzerRegistry registry, @Nonnull String language
	) {
		return registry.getCompiledAnalyzer(SCHEMA, "text", Locale.forLanguageTag(language));
	}

	/** Prepared index stop words, compared by exactly the folding used by the translator. */
	@Nested
	@DisplayName("Folded stop words")
	class FoldedStopWords {
		/** Pins accented and bare forms, including the real-word collision that requires a postings check. */
		@Test
		@DisplayName("should recognize folded stop words and preserve ordinary words")
		void shouldRecognizeFoldedStopWords() {
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				for (final String word : List.of("neni", "Není", "JESTE", "byt")) {
					assertTrue(lookup(registry, "cs").foldedStopWords().contains(
						CompiledFulltextAnalyzer.foldStopWord(word)));
				}
				assertFalse(lookup(registry, "cs").foldedStopWords().contains("skladem"));
				assertTrue(lookup(registry, "cs").foldedStopWords().contains("neni"));
				assertFalse(lookup(registry, "cs").foldedStopWords().contains("není"));
				for (final String word : List.of("byc", "juz")) {
					assertTrue(lookup(registry, "pl").foldedStopWords().contains(word));
				}
				assertFalse(lookup(registry, "pl").foldedStopWords().contains("herbata"));
				for (final String word : List.of("dupa", "și", "şi")) {
					assertTrue(lookup(registry, "ro").foldedStopWords().contains(
						CompiledFulltextAnalyzer.foldStopWord(word)));
				}
				assertFalse(lookup(registry, "ro").foldedStopWords().contains("ceai"));
				for (final String word : List.of("fur", "für")) {
					assertTrue(lookup(registry, "de").foldedStopWords().contains(
						CompiledFulltextAnalyzer.foldStopWord(word)));
				}
				assertFalse(lookup(registry, "de").foldedStopWords().contains("schuhe"));
				assertTrue(lookup(registry, "sk").foldedStopWords().isEmpty());
				assertTrue(lookup(registry, "fi").foldedStopWords().isEmpty());
				assertThrows(UnsupportedOperationException.class,
					() -> lookup(registry, "cs").foldedStopWords().add("x"));
			}
		}
	}

	/** Schema/content lookup replaces the retired language-to-name assignment. */
	@Nested
	@DisplayName("Instance resolution")
	class InstanceResolution {
		/** A schema can retain an entire retired catalog. Simulate collection without relying on GC timing. */
		@Test
		@DisplayName("Retains only a weak schema identity while reusing compiled definitions")
		void shouldReleaseSchemaWhenRegistryOutlivesIt() throws ReflectiveOperationException {
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				final CompiledFulltextAnalyzer compiled = lookup(registry, "en");
				final Field memos = FulltextAnalyzerRegistry.class.getDeclaredField("schemaMemos");
				memos.setAccessible(true);
				final Object memo = ((List<?>) memos.get(registry)).getFirst();
				final Field identity = memo.getClass().getDeclaredField("schema");
				identity.setAccessible(true);
				final WeakReference<?> reference = assertInstanceOf(WeakReference.class, identity.get(memo));
				assertSame(SCHEMA, reference.get());
				reference.clear();
				assertSame(compiled, lookup(registry, "en"));
				final CatalogSchemaContract next = new InternalCatalogSchemaBuilder(SCHEMA)
					.withFulltextAnalyzer("unused", a -> a.words(lowercase())).toInstance();
				assertSame(compiled, registry.getCompiledAnalyzer(next, "text", Locale.ENGLISH));
			}
		}

		/** Collections share a catalog cache; full locale is part of the content context. */
		@Test
		@DisplayName("should share compiled content and preserve language output across countries")
		void shouldShareCompiledContent() {
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				assertSame(lookup(registry, "cs-CZ"), lookup(registry, "cs-CZ"));
				assertEquals(collectTerms(lookup(registry, "cs").indexSurface(), "Černé boty"),
					collectTerms(lookup(registry, "cs-CZ").indexSurface(), "Černé boty"));
				assertEquals(List.of("kirjat"), collectTerms(lookup(registry, "fi").indexSurface(), "Kirjat")
					.stream().map(AnalyzedTerm::term).toList());
				for (final String language : List.of("cs", "sk", "pl", "ro", "en", "de", "fi")) {
					final CompiledFulltextAnalyzer compiled = lookup(registry, language);
					assertNotSame(compiled.indexSurface(), compiled.word());
					assertFalse(collectTerms(compiled.indexSurface(), "Books").isEmpty());
					assertFalse(collectTerms(compiled.word(), "Books").isEmpty());
				}
				assertEquals(List.of("english", "book"),
					collectTerms(lookup(registry, "en").indexSurface(), "English Books")
						.stream().map(AnalyzedTerm::term).toList());
				assertEquals(List.of("english", "book"), List.of("English", "Books").stream()
					.flatMap(word -> collectTerms(lookup(registry, "en").word(), word).stream())
					.map(AnalyzedTerm::term).toList());
				for (final String name : List.of("no-such-chain", " ")) {
					assertThrows(EvitaInvalidUsageException.class,
						() -> registry.getCompiledAnalyzer(SCHEMA, name, Locale.ENGLISH));
				}
			}
		}
	}

	/** A compiler spy observes close ownership without a legacy constructor or test-only production API. */
	@Nested
	@DisplayName("Lifecycle")
	class Lifecycle {
		/** All retained handles and future lookups fail explicitly after catalog close. */
		@Test
		@DisplayName("should refuse lookup after close and tolerate repeated close")
		void shouldFailAfterClose() {
			final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry());
			final CompiledFulltextAnalyzer compiled = lookup(registry, "cs");
			registry.close();
			assertDoesNotThrow(registry::close);
			assertThrows(EvitaInvalidUsageException.class, () -> lookup(registry, "cs"));
			assertThrows(EvitaInvalidUsageException.class, () -> collectTerms(compiled.indexSurface(), "boty"));
			assertThrows(EvitaInvalidUsageException.class, () -> collectTerms(compiled.word(), "boty"));
			assertThrows(EvitaInvalidUsageException.class, () -> collectTerms(compiled.surface(), "boty"));
			assertThrows(EvitaInvalidUsageException.class, () -> collectTerms(compiled.fragment(), "boty"));
			assertThrows(EvitaInvalidUsageException.class, () -> collectTerms(compiled.splitting(), "boty"));
		}

		/** Close drains an empty cache while compilation is still private; the losing lookup must release it. */
		@Test
		@DisplayName("should release an analyzer built while closing exactly once")
		void shouldNotLeakAnalyzerBuiltWhileClosing() throws Exception {
			final CountDownLatch built = new CountDownLatch(1);
			final CountDownLatch finish = new CountDownLatch(1);
			final List<Analyzer> observed = new CopyOnWriteArrayList<>();
			try (
				final FulltextAnalyzerRegistry registry = observedRegistry(observed, built, finish);
				final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()
			) {
				final Future<?> lookup = executor.submit(() -> lookup(registry, "cs"));
				try {
					assertTrue(built.await(30, TimeUnit.SECONDS));
					registry.close();
				} finally {
					finish.countDown();
				}
				final ExecutionException failure = assertThrows(ExecutionException.class,
					() -> lookup.get(30, TimeUnit.SECONDS));
				assertInstanceOf(EvitaInvalidUsageException.class, failure.getCause());
				verify(observed.getFirst(), times(1)).close();
			}
		}

		/** A published entry belongs to close, which must never close it twice. */
		@Test
		@DisplayName("should release a published analyzer exactly once")
		void shouldReleaseAnAnalyzerPublishedBeforeCloseOnce() throws Exception {
			final List<Analyzer> observed = new CopyOnWriteArrayList<>();
			try (final FulltextAnalyzerRegistry registry = observedRegistry(
				observed, new CountDownLatch(0), new CountDownLatch(0))) {
				lookup(registry, "cs");
				registry.close();
				registry.close();
				verify(observed.getFirst(), times(1)).close();
			}
		}

		/** Two lookups compiling the same content publish one result; the loser closes the chains it built. */
		@Test
		@DisplayName("should publish one of two concurrent compilations and close the other's chains once")
		void shouldCloseTheLosingChainsOfAConcurrentCompilation() throws Exception {
			final CountDownLatch built = new CountDownLatch(2);
			final CountDownLatch finish = new CountDownLatch(1);
			final List<Analyzer> observed = new CopyOnWriteArrayList<>();
			try (
				final FulltextAnalyzerRegistry registry = observedRegistry(observed, built, finish);
				final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()
			) {
				final Future<CompiledFulltextAnalyzer> first = executor.submit(() -> lookup(registry, "cs"));
				final Future<CompiledFulltextAnalyzer> second = executor.submit(() -> lookup(registry, "cs"));
				try {
					// both lookups have built their own index chain before either publishes
					assertTrue(built.await(30, TimeUnit.SECONDS));
				} finally {
					finish.countDown();
				}
				final CompiledFulltextAnalyzer published = first.get(30, TimeUnit.SECONDS);
				assertSame(published, second.get(30, TimeUnit.SECONDS));
				assertEquals(2, observed.size());
				assertEquals(1, closeCount(observed.get(0)) + closeCount(observed.get(1)),
					"Exactly the losing fragment chain is closed at publication");
				assertFalse(collectTerms(published.indexSurface(), "boty").isEmpty(),
					"The published chain stays usable");

				registry.close();
				for (final Analyzer analyzer : observed) {
					verify(analyzer, times(1)).close();
				}
			}
		}

		/** A compilation failing at its last chain must release every chain it built before, in any order. */
		@Test
		@DisplayName("should close every chain built before a failing compilation step and stay usable")
		void shouldCloseBuiltChainsWhenCompilationFails() throws Exception {
			final List<Analyzer> observed = new CopyOnWriteArrayList<>();
			try (final FulltextAnalyzerRegistry registry = recordingRegistry(observed, "compileSurfaceChain")) {
				final RuntimeException failure = assertThrows(RuntimeException.class,
					() -> registry.getCompiledAnalyzer(TEXT_PHASE_SCHEMA, "joined", Locale.ENGLISH));
				assertInstanceOf(IllegalStateException.class,
					failure instanceof IllegalStateException ? failure : failure.getCause(),
					"The injected compilation failure surfaces, whether or not the registry wraps it");

				assertEquals(8, observed.size(), "Every chain but the failing text-split surface was built");
				for (final Analyzer analyzer : observed) {
					verify(analyzer, times(1)).close();
				}
				final CompiledFulltextAnalyzer plain =
					registry.getCompiledAnalyzer(TEXT_PHASE_SCHEMA, "plain", Locale.ENGLISH);
				assertFalse(collectTerms(plain.indexSurface(), "boty").isEmpty(), "A later compilation succeeds");
			}
		}

		/** A provider error during query compilation releases the index chain and remains the primary failure. */
		@Test
		@DisplayName("Closes the index chain when a query provider throws during operation creation")
		void shouldCloseIndexWhenQueryOperationCreationThrowsError() {
			final AssertionError failure = new AssertionError("query operation creation");
			final IllegalStateException closeFailure = new IllegalStateException("index analyzer close");
			final AnalysisStepRegistry steps = registryWith(new FixtureWordsProvider(
				"fail-query-operation", () -> {
					throw failure;
				}, Set.of(FulltextAnalysisSide.QUERY)
			));
			final CatalogSchemaContract schema = new InternalCatalogSchemaBuilder(SCHEMA)
				.withFulltextAnalyzer("query-failure", a -> a.words(wordsStep("fail-query-operation")))
				.toInstance();
			final ResolvedFulltextAnalyzer resolved = ResolvedFulltextAnalyzer.resolve(
				schema, "query-failure", Locale.ROOT
			);
			final FulltextChainCompiler compiler = spy(new FulltextChainCompiler(steps));
			final List<Analyzer> observed = new CopyOnWriteArrayList<>();
			doAnswer(invocation -> {
				final Analyzer analyzer = spy((Analyzer) invocation.callRealMethod());
				observed.add(analyzer);
				doAnswer(close -> {
					close.callRealMethod();
					throw closeFailure;
				}).when(analyzer).close();
				return analyzer;
			}).when(compiler).compileIndexSurfaceChain(eq(resolved), anyList(), eq(true));

			assertSame(failure, assertThrowsExactly(AssertionError.class, () -> {
				try (final FulltextAnalyzerRegistry.WalkthroughAnalyzers analyzers =
					FulltextAnalyzerRegistry.compileWalkthrough(compiler, resolved)) {
					fail("The provider should have refused query operation creation.");
				}
			}));
			assertEquals(1, observed.size());
			verify(observed.getFirst(), times(1)).close();
			assertArrayEquals(new Throwable[]{closeFailure}, failure.getSuppressed());
		}

		/** Text-split chains are owned separately only when a query text phase exists; aliases must not close twice. */
		@Test
		@DisplayName("should close every distinct chain exactly once, with and without a query text phase")
		void shouldCloseEveryDistinctChainOnce() throws Exception {
			final List<Analyzer> observed = new CopyOnWriteArrayList<>();
			try (final FulltextAnalyzerRegistry registry = recordingRegistry(observed, null)) {
				final CompiledFulltextAnalyzer joined =
					registry.getCompiledAnalyzer(TEXT_PHASE_SCHEMA, "joined", Locale.ENGLISH);
				final CompiledFulltextAnalyzer plain =
					registry.getCompiledAnalyzer(TEXT_PHASE_SCHEMA, "plain", Locale.ENGLISH);
				assertNotSame(joined.fragment(), joined.textSplitFragment());
				assertNotSame(joined.surface(), joined.textSplitSurface());
				assertSame(plain.fragment(), plain.textSplitFragment());
				assertSame(plain.surface(), plain.textSplitSurface());

				registry.close();

				assertEquals(14, observed.size(), "Nine chains with a query text phase, five without");
				for (final Analyzer analyzer : observed) {
					verify(analyzer, times(1)).close();
				}
			}
		}
	}

	/** Exercises caller-owned diagnostic compilation through the real registry. */
	@Nested
	@DisplayName("Query variants")
	class QueryVariants {
		/** Diagnostic chains are separate from cached chains and share within a holder only without query text. */
		@Test
		@DisplayName("Compiles fresh owned chains and leaves the cache usable after closing them")
		void shouldCompileOwnedChainsWithoutTouchingCacheWhenQueryVariantsAreRequested()
			throws ReflectiveOperationException {
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				for (final String name : List.of("plain", "joined")) {
					final CompiledFulltextAnalyzer cached =
						registry.getCompiledAnalyzer(TEXT_PHASE_SCHEMA, name, Locale.ENGLISH);
					try (
						final FulltextQueryVariants holder = registry.compileQueryVariants(cached);
						final FulltextQueryVariants other = registry.compileQueryVariants(cached)
					) {
						final FulltextAnalyzer word = chain(holder, "word");
						final FulltextAnalyzer textSplit = chain(holder, "textSplitWord");
						assertNotSame(cached.word(), word);
						assertNotSame(cached.textSplitWord(), textSplit);
						assertNotSame(chain(other, "word"), word);
						if (name.equals("plain")) {
							assertSame(word, textSplit);
						} else {
							assertNotSame(word, textSplit);
						}
					}
					assertSame(cached, registry.getCompiledAnalyzer(TEXT_PHASE_SCHEMA, name, Locale.ENGLISH));
					assertFalse(collectTerms(cached.word(), "coats").isEmpty());
					assertFalse(collectTerms(cached.textSplitWord(), "coats").isEmpty());
				}
			}
		}

		/** A closed registry refuses to compile diagnostic chains. */
		@Test
		@DisplayName("Refuses diagnostic compilation after registry close")
		void shouldRefuseQueryVariantsWhenRegistryIsClosed() {
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				final CompiledFulltextAnalyzer compiled =
					registry.getCompiledAnalyzer(TEXT_PHASE_SCHEMA, "plain", Locale.ENGLISH);
				registry.close();
				assertThrows(EvitaInvalidUsageException.class, () -> registry.compileQueryVariants(compiled));
			}
		}

		/** The holder releases its chains on the first close, tolerates another close and refuses later use. */
		@Test
		@DisplayName("Tolerates a repeated close and refuses labelling afterwards, with and without query text")
		void shouldRefuseLabellingWhenVariantsHolderIsClosed() {
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				for (final String name : List.of("plain", "joined")) {
					final FulltextQueryVariants holder = registry.compileQueryVariants(
						registry.getCompiledAnalyzer(TEXT_PHASE_SCHEMA, name, Locale.ENGLISH)
					);

					holder.close();
					holder.close();

					for (final boolean textSplit : new boolean[]{false, true}) {
						final EvitaInvalidUsageException failure = assertThrows(EvitaInvalidUsageException.class,
							() -> holder.ofWord(new String[]{"coats"}, textSplit));
						assertTrue(failure.getMessage().contains("already been closed"), failure.getMessage());
					}
				}
			}
		}

		/** A failure compiling the text-split chain must not leak the raw-input chain compiled before it. */
		@Test
		@DisplayName("Closes the raw-input chain when the text-split chain fails to compile")
		void shouldCloseRawChainWhenTextSplitChainFailsToCompile() throws Exception {
			final List<Analyzer> observed = new CopyOnWriteArrayList<>();
			try (final FulltextAnalyzerRegistry registry =
				recordingRegistry(observed, "compileVariantOriginWordChain")) {
				final CompiledFulltextAnalyzer joined =
					registry.getCompiledAnalyzer(TEXT_PHASE_SCHEMA, "joined", Locale.ENGLISH);
				observed.clear();
				assertThrows(IllegalStateException.class, () -> registry.compileQueryVariants(joined));

				assertEquals(1, observed.size(), "Only the raw-input chain was compiled");
				verify(observed.get(0), times(1)).close();
			}
		}

		/** Reads an owned chain to compare its identity without adding a production accessor. */
		@Nonnull
		private FulltextAnalyzer chain(@Nonnull FulltextQueryVariants holder, @Nonnull String name)
			throws ReflectiveOperationException {
			final Field field = FulltextQueryVariants.class.getDeclaredField(name);
			field.setAccessible(true);
			return (FulltextAnalyzer) field.get(holder);
		}
	}

	/** Counts the closes a spied analyzer has seen. */
	private static long closeCount(@Nonnull Analyzer analyzer) {
		return mockingDetails(analyzer).getInvocations().stream()
			.filter(invocation -> invocation.getMethod().getName().equals("close"))
			.count();
	}

	/**
	 * Observes every fragment chain a real compiler builds and optionally pauses its return before cache publication.
	 */
	@Nonnull
	private static FulltextAnalyzerRegistry observedRegistry(
		@Nonnull List<Analyzer> observed, @Nonnull CountDownLatch built, @Nonnull CountDownLatch finish
	) throws Exception {
		final AnalysisStepRegistry steps = new AnalysisStepRegistry();
		final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(steps);
		final FulltextChainCompiler compiler = spy(new FulltextChainCompiler(steps));
		doAnswer(invocation -> {
			final Analyzer analyzer = spy((Analyzer) invocation.callRealMethod());
			observed.add(analyzer);
			built.countDown();
			assertTrue(finish.await(30, TimeUnit.SECONDS));
			return analyzer;
		}).when(compiler).compileFragmentChain(any(ResolvedFulltextAnalyzer.class), eq(false));
		installCompiler(registry, compiler);
		return registry;
	}

	/**
	 * Observes every chain a real compiler builds, optionally failing the text-split call of one compiler method -
	 * among the cached chains, the text-split surface chain is the last one a profile with a query text phase
	 * compiles.
	 */
	@Nonnull
	private static FulltextAnalyzerRegistry recordingRegistry(
		@Nonnull List<Analyzer> observed, @Nullable String failingTextSplitMethod
	) throws Exception {
		final AnalysisStepRegistry steps = new AnalysisStepRegistry();
		final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(steps);
		final FulltextChainCompiler compiler = mock(FulltextChainCompiler.class, withSettings()
			.spiedInstance(new FulltextChainCompiler(steps))
			.defaultAnswer(invocation -> {
				if (invocation.getMethod().getName().equals(failingTextSplitMethod)) {
					final boolean textSplit = invocation.getArguments().length == 1
						? !observed.isEmpty() : Boolean.TRUE.equals(invocation.getArgument(1));
					if (textSplit) {
						throw new IllegalStateException("The text-split chain fails to compile.");
					}
				}
				final Object result = invocation.callRealMethod();
				// a public overload calling another one returns the chain the inner call already observed
				if (result instanceof Analyzer analyzer && !mockingDetails(analyzer).isMock()) {
					final Analyzer spied = spy(analyzer);
					observed.add(spied);
					return spied;
				}
				return result;
			}));
		installCompiler(registry, compiler);
		return registry;
	}

	/** Replaces the registry's private compiler, which has no constructor or setter accepting one. */
	private static void installCompiler(
		@Nonnull FulltextAnalyzerRegistry registry, @Nonnull FulltextChainCompiler compiler
	) throws Exception {
		final Field field = FulltextAnalyzerRegistry.class.getDeclaredField("compiler");
		field.setAccessible(true);
		field.set(registry, compiler);
	}
}
