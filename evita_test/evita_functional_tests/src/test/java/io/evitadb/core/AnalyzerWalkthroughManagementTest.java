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


package io.evitadb.core;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaManagementContract;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.CatalogNotFoundException;
import io.evitadb.api.exception.ReadOnlyException;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.PhaseDefinitions;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SearchWord;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.StepToken;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TokenRow;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.exception.CatalogInactiveException;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerWalkthrough;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.WordMatch.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises session-free analyzer diagnostics against a real embedded catalog. */
@Tag(ENGINE)
@Tag(MANAGEMENT)
@Tag(FULLTEXT)
@DisplayName("Embedded traceAnalyzer management")
class AnalyzerWalkthroughManagementTest implements EvitaTestSupport {

	private static final String ENGLISH_SAMPLE = "The Runner's leather jackets";
	private static final String CUSTOM_ANALYZER = "related";

	@Nonnull private TestPaths paths;
	@Nonnull private Evita evita;

	/** Creates an empty catalog in warm-up. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("AnalyzerWalkthroughManagementTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/** Closes the engine and removes the isolated catalog files. */
	@AfterEach
	void tearDown() {
		try {
			this.evita.close();
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/**
	 * Uses the embedded management entry point with the built-in analyzer.
	 *
	 * @param locale the locale used to resolve the built-in analyzer
	 * @param index the index sample
	 * @param search the search sample, null to use the index sample
	 * @return the intermediate rows and exact search matches
	 */
	@Nonnull
	private AnalyzerWalkthrough walk(@Nonnull Locale locale, @Nonnull String index, @Nullable String search) {
		return this.evita.management().traceAnalyzer(TEST_CATALOG, "text", locale, index, search);
	}

	/**
	 * Declares a custom analyzer with an explicit synonym resource.
	 *
	 * @param session the active schema writer
	 */
	private void declareAnalyzer(@Nonnull EvitaSessionContract session) {
		session.getCatalogSchema().openForWrite()
			.withFulltextResource("equivalents", synonymList(synonymGroup("running", "walking")))
			.withFulltextAnalyzer(CUSTOM_ANALYZER, a -> a.words(lowercase(), synonyms(resource("equivalents"))))
			.updateVia(session);
	}

	/** Tests named analyzer selection and language resolution. */
	@Nested
	@DisplayName("Analyzer resolution")
	class AnalyzerResolution {

		/** The result identifies the Czech override even when the caller supplied a regional locale. */
		@Test
		@DisplayName("Reports the Czech definition for a regional Czech locale")
		void shouldReportDefinitionLanguageWhenTracingRegionalCzech() {
			final Locale requested = Locale.forLanguageTag("cs-CZ");
			final AnalyzerWalkthrough trace = walk(requested, "běží", null);
			assertEquals(requested, trace.locale());
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ROOT, Locale.of("cs")), trace.phaseDefinitions());
		}

		/** A built-in analyzer has the same rows through management as through the engine entry point. */
		@Test
		@DisplayName("Returns the built-in English analysis and its exact matches")
		void shouldWalkBuiltInEnglishAnalyzerWhenCalledThroughManagement() {
			final Catalog catalog = (Catalog) AnalyzerWalkthroughManagementTest.this.evita
				.getCatalogInstanceOrThrowException(TEST_CATALOG);
			final AnalyzerWalkthrough expected = FulltextAnalyzerWalkthrough.analyze(
				catalog.getSchema(), catalog.getAnalysisStepRegistry(), "text", Locale.ENGLISH, ENGLISH_SAMPLE, null
			);
			final AnalyzerWalkthrough actual = walk(Locale.ENGLISH, ENGLISH_SAMPLE, null);
			assertEquals(expected, actual);
			assertEquals(List.of(DROPPED, FOUND, FOUND, FOUND),
				actual.searchWords().stream().map(SearchWord::outcome).toList());
		}

		/** An analyzer declared without any entity schema can find a synonym across samples. */
		@Test
		@DisplayName("Uses the declared synonym resource without any field binding")
		void shouldWalkCustomAnalyzerWhenDeclaredWithoutField() {
			final Evita engine = AnalyzerWalkthroughManagementTest.this.evita;
			engine.updateCatalog(TEST_CATALOG, session -> { declareAnalyzer(session); });

			final AnalyzerWalkthrough result = engine.management()
				.traceAnalyzer(TEST_CATALOG, CUSTOM_ANALYZER, Locale.ENGLISH, "running", "walking");
			assertEquals("running", result.indexSide().normalizedText());
			assertEquals("walking", result.searchSide().normalizedText());
			final SearchWord word = result.searchWords().getFirst();
			assertEquals(FOUND, word.outcome());
			assertTrue(word.alternatives().getFirst().containsAll(List.of("running", "walking")));
		}

		/** Unknown names keep the resolver's diagnostic. */
		@Test
		@DisplayName("Refuses an unknown analyzer")
		void shouldRefuseWhenAnalyzerIsUnknown() {
			final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
				() -> AnalyzerWalkthroughManagementTest.this.evita.management()
					.traceAnalyzer(TEST_CATALOG, "missing", Locale.ENGLISH, "coat", null));
			assertTrue(error.getMessage().contains("Fulltext analyzer `missing`"));
		}

		/** French uses the all-languages steps for the built-in text analyzer. */
		@Test
		@DisplayName("Falls back to the all-languages definition when French has no override")
		void shouldFallBackToAllLanguagesWhenLocaleHasNoDefinition() {
			final AnalyzerWalkthrough french = walk(Locale.FRENCH, "LE iPhone15", null);
			assertEquals(Locale.FRENCH, french.locale());
			final PhaseDefinitions allLanguages = new PhaseDefinitions(Locale.ROOT, Locale.ROOT, Locale.ROOT);
			assertEquals(allLanguages, french.phaseDefinitions());
			assertEquals(List.of(new TokenRow(lowercase(), false, List.of(
				new StepToken("le", 0, 2, 0, 0), new StepToken("iphone15", 3, 11, 1, 1)
			), List.of())), french.searchSide().wordsRows());
			final AnalyzerWalkthrough root = walk(Locale.ROOT, "LE iPhone15", null);
			assertEquals(Locale.ROOT, root.locale());
			assertEquals(allLanguages, root.phaseDefinitions());
			assertEquals(root.indexSide(), french.indexSide());
			assertEquals(root.searchSide(), french.searchSide());
			assertEquals(root.searchWords(), french.searchWords());
		}

		/** Reports the language scope of each phase in both forms of mixed chain. */
		@Test
		@DisplayName("Reports declared splitting and inherited words independently of the other phases")
		void shouldReportEachDefinitionWhenAnalyzersUseMixedPhases() {
			final Evita engine = AnalyzerWalkthroughManagementTest.this.evita;
			engine.updateCatalog(TEST_CATALOG, session -> {
				session.getCatalogSchema().openForWrite()
					.withFulltextAnalyzer("joined", a -> a.text(removeCharacters("-")).words(lowercase()))
					.withFulltextLanguage("en", l -> l.wordNumberSplit())
					.updateVia(session);
			});
			final EvitaManagementContract management = engine.management();
			final AnalyzerWalkthrough joined = management.traceAnalyzer(
				TEST_CATALOG, "joined", Locale.ENGLISH, "iPhone15", null
			);
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ENGLISH, Locale.ROOT), joined.phaseDefinitions());
			assertEquals(wordNumberSplit(), joined.indexSide().splittingRows().getLast().step());

			final Locale czech = Locale.of("cs");
			final AnalyzerWalkthrough html =
				management.traceAnalyzer(TEST_CATALOG, "html-text", czech, "<b>boty</b>", null);
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ROOT, czech), html.phaseDefinitions());
		}

		/** Catalog resolution happens before analyzer dispatch. */
		@Test
		@DisplayName("Refuses an unknown catalog")
		void shouldRefuseWhenCatalogIsUnknown() {
			assertThrows(CatalogNotFoundException.class, () -> AnalyzerWalkthroughManagementTest.this.evita
				.management().traceAnalyzer("missing", "text", Locale.ENGLISH, "coat", null));
		}
	}

	/** Tests the limits independently on each sample. */
	@Nested
	@DisplayName("Sample limits")
	class SampleLimits {

		/** Both samples may use all 1,000 UTF-16 code units. */
		@Test
		@DisplayName("Accepts both samples at 1,000 UTF-16 code units")
		void shouldAcceptTextWhenAtCharacterLimit() {
			final String sample = "😀".repeat(200) + " ".repeat(600);
			final AnalyzerWalkthrough result = walk(Locale.ROOT, sample, sample);
			assertEquals(sample, result.indexSide().normalizedText());
			assertEquals(sample, result.searchSide().normalizedText());
		}

		/** Counts UTF-16 code units rather than Unicode code points or normalized length. */
		@Test
		@DisplayName("Refuses either sample at 1,001 UTF-16 code units")
		void shouldRefuseTextWhenOverCharacterLimit() {
			final String sample = "e\u0301".repeat(500) + "x";
			assertLimit(sample, "coat", "The index text has 1001 UTF-16 code units. The limit is 1000.");
			assertLimit("coat", sample, "The search text has 1001 UTF-16 code units. The limit is 1000.");
		}

		/** Both sides handle the maximum count of original words. */
		@Test
		@DisplayName("Accepts both samples with 255 words")
		void shouldAcceptTextWhenAtWordLimit() {
			final String sample = "aa ".repeat(255).stripTrailing();
			final AnalyzerWalkthrough result = walk(Locale.ROOT, sample, sample);
			assertEquals(255, result.indexSide().splittingRows().getLast().tokens().size());
			assertEquals(255, result.searchWords().size());
		}

		/** The error names the over-limit side and the maximum. */
		@Test
		@DisplayName("Refuses either sample with 256 words")
		void shouldRefuseTextWhenOverWordLimit() {
			final String sample = "aa ".repeat(256).stripTrailing();
			assertLimit(sample, "coat", "The index text has 256 words. The limit is 255.");
			assertLimit("coat", sample, "The search text has 256 words. The limit is 255.");
		}

		/**
		 * Checks that the complete engine limit diagnostic reaches the management caller.
		 *
		 * @param index the index sample
		 * @param search the search sample
		 * @param message the expected engine limit diagnostic
		 */
		private void assertLimit(@Nonnull String index, @Nonnull String search, @Nonnull String message) {
			final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
				() -> walk(Locale.ROOT, index, search));
			assertEquals(message, error.getMessage());
		}
	}

	/** Tests session-free analysis and which schema a concurrent session exposes. */
	@Nested
	@DisplayName("Catalog state and schema visibility")
	class CatalogStates {

		/** Switches the empty catalog to transactional operation. */
		private void makeAlive() {
			AnalyzerWalkthroughManagementTest.this.evita.updateCatalog(
				TEST_CATALOG, session -> { session.goLiveAndClose(); }
			);
		}

		/** Warm-up accepts a management read without a session. */
		@Test
		@DisplayName("Analyzes a warm-up catalog without a session")
		void shouldAnalyzeWhenCatalogIsInWarmUp() {
			assertEquals(CatalogState.WARMING_UP, AnalyzerWalkthroughManagementTest.this.evita
				.getCatalogState(TEST_CATALOG).orElseThrow());
			assertEquals(FOUND, walk(Locale.ENGLISH, "coat", null).searchWords().getFirst().outcome());
		}

		/** An alive catalog accepts a management read without a session. */
		@Test
		@DisplayName("Analyzes an alive catalog without a session")
		void shouldAnalyzeWhenCatalogIsAlive() {
			makeAlive();
			assertEquals(CatalogState.ALIVE, AnalyzerWalkthroughManagementTest.this.evita
				.getCatalogState(TEST_CATALOG).orElseThrow());
			assertEquals(FOUND, walk(Locale.ENGLISH, "coat", null).searchWords().getFirst().outcome());
		}

		/** An immutable catalog permits the walkthrough while refusing a write session. */
		@Test
		@DisplayName("Analyzes an immutable catalog without opening a session")
		void shouldAnalyzeWhenCatalogIsImmutable() {
			makeAlive();
			final Evita engine = AnalyzerWalkthroughManagementTest.this.evita;
			engine.makeCatalogImmutable(TEST_CATALOG);
			assertThrows(ReadOnlyException.class, () -> {
				try (final EvitaSessionContract session = engine.createReadWriteSession(TEST_CATALOG)) {
					assertTrue(session.isActive());
				}
			});
			assertEquals(FOUND, walk(Locale.ENGLISH, "coat", null).searchWords().getFirst().outcome());
		}

		/** An inactive catalog raises the same availability error as its other catalog operations. */
		@Test
		@DisplayName("Propagates the inactive catalog's availability error")
		void shouldReportCatalogCauseWhenCatalogIsInactive() {
			makeAlive();
			final Evita engine = AnalyzerWalkthroughManagementTest.this.evita;
			engine.deactivateCatalog(TEST_CATALOG);
			assertEquals(CatalogState.INACTIVE, engine.getCatalogState(TEST_CATALOG).orElseThrow());
			assertThrows(CatalogInactiveException.class, () -> walk(Locale.ENGLISH, "coat", null));
		}

		/** An alive catalog exposes its pending schema only within the writer's transaction. */
		@Test
		@DisplayName("Hides a pending analyzer from management outside the writer's transaction")
		void shouldNotSeeAnalyzerWhenItsSchemaChangeIsUncommitted() {
			makeAlive();
			final Evita engine = AnalyzerWalkthroughManagementTest.this.evita;
			try (final ExecutorService reader = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon()
				.factory())) {
				engine.updateCatalog(TEST_CATALOG, session -> {
					declareAnalyzer(session);
					assertTrue(session.getCatalogSchema().getFulltextAnalyzer(CUSTOM_ANALYZER).isPresent());
					assertEquals(CUSTOM_ANALYZER, engine.management().traceAnalyzer(
						TEST_CATALOG, CUSTOM_ANALYZER, Locale.ENGLISH, "running", null
					).analyzer());

					// The separate reader has no transaction bound to its thread.
					CompletableFuture.runAsync(() -> {
						final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
							() -> engine.management().traceAnalyzer(
								TEST_CATALOG, CUSTOM_ANALYZER, Locale.ENGLISH, "running", null
							));
						assertTrue(error.getMessage().contains("neither built in nor declared"));
					}, reader).orTimeout(30, TimeUnit.SECONDS).join();
				});
			}
			assertEquals(CUSTOM_ANALYZER, engine.management()
				.traceAnalyzer(TEST_CATALOG, CUSTOM_ANALYZER, Locale.ENGLISH, "running", null).analyzer());
		}

		/** Warm-up publishes its in-memory schema while the writer is still open. */
		@Test
		@DisplayName("Sees a warm-up analyzer during the write session and after it closes")
		void shouldReportAnalyzerVisibilityWhenWarmUpSessionIsOpen() {
			final Evita engine = AnalyzerWalkthroughManagementTest.this.evita;
			try (final EvitaSessionContract session = engine.createReadWriteSession(TEST_CATALOG)) {
				declareAnalyzer(session);
				assertEquals(CUSTOM_ANALYZER, engine.management()
					.traceAnalyzer(TEST_CATALOG, CUSTOM_ANALYZER, Locale.ENGLISH, "running", null).analyzer());
			}
			assertEquals(CUSTOM_ANALYZER, engine.management()
				.traceAnalyzer(TEST_CATALOG, CUSTOM_ANALYZER, Locale.ENGLISH, "running", null).analyzer());
		}
	}
}
