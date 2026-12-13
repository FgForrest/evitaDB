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

package io.evitadb.core.query.filter.translator.fulltext;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.CutTerm;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExplainedEntity;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.SourceWord;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSource;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetPass;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.FirstCut;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.LiftingWork;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPreparation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermExpansion;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermLift;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordInGroup;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.core.query.filter.translator.fulltext.FulltextExpansionCensusMeasurementSupport.Group;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.bPlusTree.TransactionalBucketBPlusTree;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.TransactionalBitmap;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.FulltextTermKeys;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.*;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.lowercase;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.removeCharacters;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetStop.LIMIT_REACHED;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetStop.RESERVATION_OVER_LIMIT;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetStop.WITHIN_LIMIT;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetUnit.POSTINGS;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetUnit.TARGET_AND_OWNER_POSTINGS;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason.FINAL_WORD_WITHDRAWN;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.MATCHES_NOTHING;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.PREPARED;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate.COMPLETION_WITHDRAWN;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate.CUT_BY_BUDGET;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate.KEPT;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordOutcome.KEPT_FOR_COMPLETION;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordOutcome.WITHDRAWN;
import static io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION;
import static io.evitadb.core.query.QueryPlanningTestSupport.context;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.TEXT_MATCHING;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the translator's actual N/k inputs and census semantics over compact real indexes. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@DisplayName("Fulltext postings budget and census integration")
class FulltextPostingsBudgetIntegrationTest implements EvitaTestSupport {
	/** Documents of the sole-word fixture: the fewest for which two full views of one word exceed its allowance. */
	private static final int SOLE_WORD_DOCUMENTS = 909_644;
	/** Isolated test catalog folders. */
	private TestPaths paths;
	/** Real engine that runs every comparison query. */
	private Evita evita;

	/** Creates two heterogeneous schema profiles, including an optional absent physical generation. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("FulltextPostingsBudgetIntegrationTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextLanguage("en", language -> language.wordNumberSplit()).updateVia(session);
			session.defineEntitySchema("product").withoutGeneratedPrimaryKey()
				.withLocale(Locale.ENGLISH).withLocale(Locale.FRENCH)
				.withAttribute("title", String.class, a -> a.localized().nullable().searchable().analyzer("text"))
				.withAttribute("body", String.class, a -> a.localized().nullable().searchable().analyzer("html-text"))
				.updateVia(session);
		});
	}

	/** Closes the unmodified persistent catalog; synthetic postings exist only in its in-memory read snapshot. */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	@Nested
	@DisplayName("Production planning")
	class Planning {
		/**
		 * N=1m, k=2 permits 1.7m postings but rejects 1.9m. The count pins the post-stop k: a k of 1 would also reject
		 * the first fuzzy term (count 0), a k of 3 would keep both fuzzy terms (count 300,000).
		 */
		@Test
		@DisplayName("Cuts real translator expansions using locale/scope N and post-stop mandatory k")
		void shouldApplyBudgetThroughTranslator() throws Exception {
			FulltextPostingsBudgetIntegrationTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.upsertEntity(session.createNewEntity("product", 1)
					.setAttribute("title", Locale.ENGLISH, "lamp bright"));
				session.upsertEntity(session.createNewEntity("product", 2)
					.setAttribute("title", Locale.FRENCH, "elsewhere"));
				session.upsertEntity(session.createNewEntity("product", 3)
					.setAttribute("title", Locale.ENGLISH, "archived").setScope(Scope.ARCHIVED));
			});
			final GlobalEntityIndex global = global(Scope.LIVE);
			widenScope(global, Map.of(Locale.ENGLISH, range(1, 1_000_001), Locale.FRENCH, range(1_000_001, 3_000_001)),
				3_000_001);
			final FulltextIndex index = global.getFulltextIndex(Locale.ENGLISH);
			final int field = index.getFieldId(FulltextFieldKey.attribute("title"));
			loadPostings(index, new int[]{field, field, field, field}, new String[]{"bright", "brighx", "lamp", "lump"},
				range(900_001, 1_000_001), range(1, 200_001), range(1, 700_001), range(100_001, 1_000_001));
			assertEquals(100_000, count("the lamp bright "));
			assertEquals(200_000, count("lamp brighx "), "The dropped term really has distinct matches");
		}

		/**
		 * The unfinished stop word `with` stays only for its completion `within`. At N=1m and k=2 the budget keeps
		 * `lump` (1.7m) and cuts `within` (2.0m), so the word must leave the query as if it had been closed: priced
		 * for k=1, which cuts `lump` too.
		 */
		@Test
		@DisplayName("Drops an unfinished stop word whose completions the budget cuts, as if it had been closed")
		void shouldDropUnfinishedStopWordWhenBudgetCutsItsCompletions() throws Exception {
			FulltextPostingsBudgetIntegrationTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.upsertEntity(session.createNewEntity("product", 1)
					.setAttribute("title", Locale.ENGLISH, "lamp within"));
			});
			final GlobalEntityIndex global = global(Scope.LIVE);
			widenScope(global, Map.of(Locale.ENGLISH, range(1, 1_000_001)), 1_000_001);
			final FulltextIndex index = global.getFulltextIndex(Locale.ENGLISH);
			final int field = index.getFieldId(FulltextFieldKey.attribute("title"));
			loadPostings(index, new int[]{field, field, field}, new String[]{"lamp", "lump", "within"},
				range(1, 700_001), range(1, 1_000_001), range(1, 300_001));
			assertEquals(300_000, count("with"), "The completion admits the unfinished stop word");
			assertEquals(700_000, count("lamp with "), "The closed stop word leaves and k=1 cuts the fuzzy term");
			assertEquals(700_000, count("lamp with"));
		}
	}

	@Nested
	@DisplayName("Census and translator agreement")
	class Census {
		/** A declared but absent profile must still participate in the shared query-text phase decision. */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps absent-generation profiles in the shared splitting decision")
		void shouldKeepAbsentProfilesForSplitting(boolean queryTextPhase) throws Exception {
			final String text = queryTextPhase ? "bright-winter" : "<p>bright winter jackets</p>";
			FulltextPostingsBudgetIntegrationTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				if (queryTextPhase) {
					// html-strip is index-only; a query-side text phase makes the splitting difference observable.
					session.getCatalogSchema().openForWrite().withFulltextAnalyzer("joined", a ->
						a.text(removeCharacters("-"))
							.words(lowercase())).updateVia(session);
					session.defineEntitySchema("product").withAttribute("body", String.class,
						a -> a.localized().nullable().searchable().analyzer("joined")).updateVia(session);
				}
				session.upsertEntity(session.createNewEntity("product", 1)
					.setAttribute("body", Locale.ENGLISH, text));
			});
			final FulltextIndex index = global(Scope.LIVE).getFulltextIndex(Locale.ENGLISH);
			index.retireField(FulltextFieldKey.attribute("title"));
			assertEquals(FulltextIndex.UNKNOWN_FIELD_ID,
				index.getFieldId(FulltextFieldKey.attribute("title")));
			final List<Group> profiles = groups();
			assertEquals(0, count(text + " "));
			final List<FulltextExpansionCensusSupport.Word> words = census(text + " ");
			assertEquals(queryTextPhase ? 2 : 5,
				words.stream().map(FulltextExpansionCensusSupport.Word::word).distinct().count());
			assertEquals(2, profiles.size());
			assertEquals(0, profiles.getFirst().ids().length);
			assertTrue(words.stream().map(FulltextExpansionCensusSupport.Word::word).distinct().anyMatch(w ->
				words.stream().filter(it -> it.word() == w).allMatch(it -> it.hits().isEmpty())),
				"The census must retain every mandatory raw token with no postings, just like the translator");
		}

		/** Real N=2m gives a binding allowance: the first group's fuzzy part precedes the second's prefix. */
		@Test
		@DisplayName("Matches census selection when the real translator cuts split words across profiles")
		void shouldVisitProfilesBeforeParts() throws Exception {
			final Map<Locale, TransactionalBitmap> byLocale = loadProfileSplitFixture();
			final FulltextIndex index = global(Scope.LIVE).getFulltextIndex(Locale.ENGLISH);
			final List<FulltextExpansionCensusSupport.Word> words = census("lamp123");
			final int mandatoryWords = (int) words.stream()
				.map(FulltextExpansionCensusSupport.Word::word).distinct().count();
			assertEquals(1, mandatoryWords);
			assertEquals(2, words.stream().map(FulltextExpansionCensusSupport.Word::group).distinct().count());
			final long allowance = FulltextPostingsBudget.limit(mandatoryWords, byLocale.get(Locale.ENGLISH).size());
			assertEquals(3_289_513, allowance);
			final List<FulltextExpansionCensusSupport.Word> kept =
				FulltextExpansionCensusSupport.net(words, allowance, true);
			final Set<String> selected = new TreeSet<>();
			kept.forEach(w -> w.hits().forEach(h -> selected.add(h.hash())));
			assertEquals(Set.of(FulltextExpansionCensusSupport.hash("lamp"),
				FulltextExpansionCensusSupport.hash("lump")), selected);
			final BaseBitmap expectedMatches = new BaseBitmap();
			for (final FulltextExpansionCensusSupport.Word word : kept) {
				for (final FulltextExpansionCensusSupport.Hit hit : word.hits()) {
					for (final int field : hit.fields().keySet()) {
						index.forEachTerm(field, "", (term, postings, impacts) -> {
							if (FulltextExpansionCensusSupport.hash(term).equals(hit.hash())) {
								expectedMatches.addAll(postings);
							}
							return true;
						});
					}
				}
			}
			assertEquals(2_000_000, expectedMatches.size());
			// Observe the complete real query result; no reconstruction of production batches or pruning order.
			final int[] actualMatches = FulltextPostingsBudgetIntegrationTest.this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					return session.query(query(collection("product"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("lamp123")),
					require(page(1, 2_000_000))), EntityReference.class)
					.getRecordData().stream().mapToInt(EntityReference::getPrimaryKey).sorted().toArray();
				});
			assertArrayEquals(expectedMatches.getArray(), actualMatches);
		}
	}

	/** Verifies the word outcomes produced by the real translator's completion and budget gates. */
	@Nested
	@Tag(QUERY)
	@DisplayName("Preparation record")
	class PreparationRecord {

		/** A cut typo holds an excluded key, while the withdrawn word is absent from every entity's details. */
		@Test
		@DisplayName("Lists a cut term when the postings budget removed the term holding the key")
		void shouldListTheCutTermWhenTheBudgetCutTheTermHoldingTheKey() throws ReflectiveOperationException {
			loadWithdrawalFixture();
			FulltextPostingsBudgetIntegrationTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterBy filter = filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("lamp with"));
				final EvitaResponse<EntityReference> baseline = session.query(
					query(collection("product"), filter, require(page(1, 1))), EntityReference.class
				);
				final EvitaResponse<EntityReference> response = session.query(query(collection("product"), filter,
					require(page(1, 1), queryTelemetry(explainMissingPrimaryKeys(600_000, 800_000, 2_000_000)))),
					EntityReference.class);
				assertEquals(700_000, response.getTotalRecordCount());
				assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount());
				final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				assertEquals("""
					#600000 IN_RESULT_OFF_PAGE · scope LIVE
					  textMatches('lamp with') · source 0 · filterBy › textMatches · MATCHED
					    word 1 "lamp": EXACT
					#800000 EXCLUDED_BY_FILTER · scope LIVE · filterBy › textMatches: textMatches('lamp with')
					  textMatches('lamp with') · source 0 · filterBy › textMatches · WORDS_MISSING
					    word 1 "lamp": missing · would have matched: FUZZY lump d=1 CUT_BY_BUDGET
					#2000000 PRIMARY_KEY_ABSENT
					""", record.toString());

				for (final ExplainedEntity entity : record.entities()) {
					final boolean matched = entity.textSources().stream()
						.anyMatch(source -> source.status() == TextSourceStatus.MATCHED);
					assertEquals(entity.primaryKey() >= 1 && entity.primaryKey() <= 700_000, matched);
				}
				final TextSearch oracle = budgetSearch(session.query(query(collection("product"), filter,
					require(page(1, 1), queryTelemetry(textMatching()))), EntityReference.class));
				final List<TermExpansion> terms = oracle.preparation().words().getFirst().groups().getFirst()
					.expansions();
				final TermExpansion lamp = terms.stream().filter(row -> row.term().equals("lamp"))
					.findFirst().orElseThrow();
				assertEquals(KEPT, lamp.fate());
				assertEquals(lamp.kind(), record.entities().getFirst().textSources().getFirst().words().getFirst()
					.matchedAs());
				final TermExpansion lump = terms.stream().filter(row -> row.term().equals("lump"))
					.findFirst().orElseThrow();
				assertEquals(CUT_BY_BUDGET, lump.fate());
				assertEquals(FulltextTermExactness.FUZZY, lump.kind());
				assertEquals(List.of(new CutTerm(lump.part(), lump.term(), lump.kind(), lump.distance(), lump.fate())),
					record.entities().get(1).textSources().getFirst().words().getFirst().wouldHaveMatched());
			});
		}

		/** A fuzzy hit on one part and an exact hit on another key are both matches for the split word. */
		@Test
		@DisplayName("Classifies a split word by the best retained part holding the key")
		void shouldClassifyASplitWordByItsBestPartWhenPartsMatchDifferently() throws ReflectiveOperationException {
			loadProfileSplitFixture();
			FulltextPostingsBudgetIntegrationTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterBy filter = filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("lamp123"));
				final EvitaResponse<EntityReference> response = session.query(query(collection("product"), filter,
					require(page(1, 1), queryTelemetry(explainMissingPrimaryKeys(500_000, 1_500_000)))),
					EntityReference.class);
				final QueryPlan baseline = budgetPlan(session, "lamp123", null);
				assertEquals(baseline.execute().getTotalRecordCount(), response.getTotalRecordCount());
				final Bitmap membership = baseline.getFilter().getMemoizedResult();
				assertNotNull(membership);
				final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				assertEquals(List.of(500_000, 1_500_000),
					record.entities().stream().map(ExplainedEntity::primaryKey).toList());
				final TextSearch oracle = budgetSearch(session.query(query(collection("product"), filter,
					require(page(1, 1), queryTelemetry(textMatching()))), EntityReference.class));
				final List<TermExpansion> terms = oracle.preparation().words().getFirst().groups().stream()
					.flatMap(group -> group.expansions().stream()).filter(row -> row.fate() == KEPT).toList();
				final TermExpansion lump = terms.stream().filter(row -> row.term().equals("lump"))
					.findFirst().orElseThrow();
				final TermExpansion lamp = terms.stream().filter(row -> row.term().equals("lamp"))
					.findFirst().orElseThrow();
				assertEquals(FulltextTermExactness.FUZZY, lump.kind());
				assertEquals(FulltextTermExactness.EXACT, lamp.kind());
				for (final ExplainedEntity entity : record.entities()) {
					assertEquals(1, entity.textSources().size());
					final TextSource source = entity.textSources().getFirst();
					assertEquals(TextSourceStatus.MATCHED, source.status());
					assertEquals(membership.contains(entity.primaryKey()), source.status() == TextSourceStatus.MATCHED);
					final TermExpansion expected = entity.primaryKey() == 500_000 ? lump : lamp;
					assertEquals(
						List.of(new SourceWord(0, "lamp123", expected.kind(), List.of(), List.of(), List.of())),
						source.words()
					);
				}
			});
		}

		/** A completion on its own fits the budget because no earlier word consumes the allowance. */
		@Test
		@DisplayName("Reports a stop word that participates through its completion")
		void shouldReportKeptForCompletionWhenStopWordCompletes() throws ReflectiveOperationException {
			loadWithdrawalFixture();
			final Evita evita = FulltextPostingsBudgetIntegrationTest.this.evita;
			evita.queryCatalog(TEST_CATALOG, session -> {
				final EvitaResponse<?> response =
					budgetPlan(session, "with", TextMatchesOccurrenceDemand.of(TEXT_MATCHING)).execute();
				assertEquals(300_000, response.getTotalRecordCount());
				final TextSearch search = budgetSearch(response);
				assertEquals(PREPARED, search.outcome());
				assertTrue(search.preparation().words().getFirst().unfinished());
				final WordInGroup group = search.preparation().words().getFirst().groups().getFirst();
				assertEquals(List.of(KEPT_FOR_COMPLETION), group.outcomes());
				assertEquals(KEPT, group.expansions().getFirst().fate());
			});
		}

		/** The cut removes the final word and makes the translator price the first word again. */
		@Test
		@DisplayName("Reports a withdrawn completion word and preserves the ordinary count")
		void shouldReportWithdrawnWordWhenBudgetCutsItsCompletions() throws ReflectiveOperationException {
			loadWithdrawalFixture();
			final Evita evita = FulltextPostingsBudgetIntegrationTest.this.evita;
			evita.queryCatalog(TEST_CATALOG, session -> {
				final QueryPlan ordinary = budgetPlan(session, "lamp with", null);
				final QueryPlan recorded =
					budgetPlan(session, "lamp with", TextMatchesOccurrenceDemand.of(TEXT_MATCHING));
				final ScopeBinding binding =
					assertInstanceOf(ScopeBinding.class, recorded.getTextMatchesOccurrences().bindings(0).getFirst());
				assertEquals(List.of(0), binding.preparations().getFirst().originalWordByCompactedIndex());
				final EvitaResponse<?> response = recorded.execute();
				assertEquals(700_000, response.getTotalRecordCount());
				assertEquals(ordinary.execute().getTotalRecordCount(), response.getTotalRecordCount());
				final TextSearch search = budgetSearch(response);
				assertEquals(PREPARED, search.outcome());
				assertNull(search.emptyReason());
				final WordInGroup finalGroup = search.preparation().words().get(1).groups().getFirst();
				assertEquals(List.of(WITHDRAWN), finalGroup.outcomes());
				assertEquals("within", finalGroup.expansions().getFirst().term());
				assertEquals(COMPLETION_WITHDRAWN, finalGroup.expansions().getFirst().fate());
				assertEquals(List.of(
					new BudgetPass(POSTINGS, FulltextPostingsBudget.limit(2, 1_000_000), 700_000,
						LIMIT_REACHED, new FirstCut(1, 0, 0, "within"), null),
					new BudgetPass(POSTINGS, FulltextPostingsBudget.limit(1, 1_000_000), 700_000,
						LIMIT_REACHED, new FirstCut(0, 0, 0, "lump"), null)
				), search.preparation().budget());
				final TermExpansion lump = search.preparation().words().getFirst().groups().getFirst().expansions()
					.stream().filter(row -> row.term().equals("lump")).findFirst().orElseThrow();
				assertEquals(CUT_BY_BUDGET, lump.fate());
				final FulltextPreparationEvidence evidence = binding.preparations().getFirst();
				final FulltextPreparationEvidence.ExpansionRow cut = evidence.searchExpansion().expansionBatches()
					.get(new FulltextPreparationEvidence.ExpansionPosition(0, 0, 0)).rows().stream()
					.filter(row -> row.views().getFirst().input().term().equals("lump")).findFirst().orElseThrow();
				assertEquals(CUT_BY_BUDGET, cut.fate());
				assertEquals(1_000_000, cut.views().getFirst().input().postings().size());
			});
		}

		/** The only completion has two field views in the same execution group and exceeds the sole-word allowance. */
		@Test
		@DisplayName("Explains an empty preparation when the budget cuts the sole word")
		void shouldReportFinalWordWithdrawnWhenBudgetCutsSoleWord() throws ReflectiveOperationException {
			final int documents = SOLE_WORD_DOCUMENTS;
			assertTrue(2L * (documents - 1) <= FulltextPostingsBudget.limit(1, documents - 1));
			assertTrue(2L * documents > FulltextPostingsBudget.limit(1, documents));
			loadSoleWordFixture();
			final Evita evita = FulltextPostingsBudgetIntegrationTest.this.evita;
			evita.queryCatalog(TEST_CATALOG, session -> {
				final QueryPlan recorded = budgetPlan(session, "with", TextMatchesOccurrenceDemand.of(TEXT_MATCHING));
				final ScopeBinding binding =
					assertInstanceOf(ScopeBinding.class, recorded.getTextMatchesOccurrences().bindings(0).getFirst());
				assertEquals(List.of(), binding.preparations().getFirst().originalWordByCompactedIndex());
				final EvitaResponse<?> response = recorded.execute();
				assertEquals(0, response.getTotalRecordCount());
				final TextSearch search = budgetSearch(response);
				assertEquals(MATCHES_NOTHING, search.outcome());
				assertEquals(FINAL_WORD_WITHDRAWN, search.emptyReason());
				final WordInGroup group = search.preparation().words().getFirst().groups().getFirst();
				assertEquals(List.of(WITHDRAWN), group.outcomes());
				assertEquals(COMPLETION_WITHDRAWN, group.expansions().getFirst().fate());
				assertEquals(1, search.preparation().budget().size());
				assertEquals(new FirstCut(0, 0, 0, "within"), search.preparation().budget().getFirst().firstCut());
			});
		}

		/** Once the document-cost term saturates, removing a mandatory word frees its fixed setup cost. */
		@Test
		@DisplayName("Keeps a stem cut in the first pass after dropping the unfinished word")
		void shouldReportFirstCutAndRepricedStem() throws ReflectiveOperationException {
			final Evita evita = FulltextPostingsBudgetIntegrationTest.this.evita;
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException("product").openForWrite()
					.withAttribute("body", String.class,
						attr -> attr.localized().nullable().searchable().analyzer("text"))
					.updateVia(session);
				session.upsertEntity(session.createNewEntity("product", 1)
					.setAttribute("title", Locale.ENGLISH, "bright lamp within")
					.setAttribute("body", Locale.ENGLISH, "bright lamp"));
			});
			final int documents = 500_000;
			final GlobalEntityIndex global = global(Scope.LIVE);
			widenScope(global, Map.of(Locale.ENGLISH, range(1, documents + 1)), documents + 1);
			final FulltextIndex index = global.getFulltextIndex(Locale.ENGLISH);
			final int firstField = Math.min(index.getFieldId(FulltextFieldKey.attribute("title")),
				index.getFieldId(FulltextFieldKey.attribute("body")));
			final int secondField = Math.max(index.getFieldId(FulltextFieldKey.attribute("title")),
				index.getFieldId(FulltextFieldKey.attribute("body")));
			final TransactionalBitmap full = range(1, documents + 1);
			final TransactionalBitmap fuzzy = range(1, 306_751);
			loadPostings(index, new int[]{firstField, firstField, firstField, firstField, secondField, secondField,
				secondField}, new String[]{"bright", "lamp", "lump", "within", "bright", "lamp", "lump"},
				full, full, fuzzy, range(1, 2), full, full, fuzzy);
			evita.queryCatalog(TEST_CATALOG, session -> {
				final TextSearch search = budgetSearch(budgetPlan(
					session, "the lamp bright with", TextMatchesOccurrenceDemand.of(TEXT_MATCHING)
				).execute());
				assertEquals(List.of(
					new BudgetPass(POSTINGS, FulltextPostingsBudget.limit(3, documents), 2_000_000, LIMIT_REACHED,
						new FirstCut(1, 0, 0, "lump"), null),
					new BudgetPass(POSTINGS, FulltextPostingsBudget.limit(2, documents), 2_000_000,
						WITHIN_LIMIT, null, null)
				), search.preparation().budget());
				final List<TermExpansion> expansions =
					search.preparation().words().get(1).groups().getFirst().expansions();
				final TermExpansion lump = expansions.stream()
					.filter(row -> row.term().equals("lump")).findFirst().orElseThrow();
				assertEquals(KEPT, lump.fate());
				assertEquals(613_500, lump.documents());
				assertEquals(COMPLETION_WITHDRAWN,
					search.preparation().words().getLast().groups().getFirst().expansions().getFirst().fate());
			});
		}

		/** A partially lifted stem exceeds the first allowance and fits when the completion word leaves. */
		@Test
		@DisplayName("Reports partial lift charges and memo reuse when a composed stem is repriced")
		void shouldReportComposedCutAndMemoizedRepricing() throws ReflectiveOperationException {
			final Evita evita = FulltextPostingsBudgetIntegrationTest.this.evita;
			defineCategoryComposition();
			final int documents = 500_000;
			final long firstLimit = FulltextPostingsBudget.limit(3, documents);
			final long secondLimit = FulltextPostingsBudget.limit(2, documents);
			final long reservation = firstLimit - 3;
			final GlobalEntityIndex global = global(Scope.LIVE);
			final TransactionalBitmap full = range(1, documents + 1);
			widenScope(global, Map.of(Locale.ENGLISH, full), documents + 1);
			final FulltextIndex index = global.getFulltextIndex(Locale.ENGLISH);
			final int[] fields = {index.getFieldId(FulltextFieldKey.attribute("title")),
				index.getFieldId(FulltextFieldKey.attribute("body")),
				index.getFieldId(FulltextFieldKey.attribute("subtitle"))};
			Arrays.sort(fields);
			loadPostings(index, new int[]{fields[0], fields[0], fields[0], fields[1], fields[1], fields[2], fields[2]},
				new String[]{"bright", "lamp", "raven", "bright", "lamp", "bright", "lamp"},
				full, full, range(1, 2), full, full, full, range(1, (int) (reservation - 2 - 5L * documents) + 1));
			final FulltextIndex target = composedTargetIndex(evita);
			final int name = target.getFieldId(FulltextFieldKey.attribute("name"));
			final int description = target.getFieldId(FulltextFieldKey.attribute("description"));
			final int firstField = Math.min(name, description);
			final int secondField = Math.max(name, description);
			loadPostings(target, new int[]{firstField, firstField, firstField, secondField},
				new String[]{"lamp", "lump", "within", "lump"},
				range(1, 2), range(1, 2), range(1, 2), range(1, 2));

			evita.queryCatalog(TEST_CATALOG, session -> {
				final TextSearch single = composedBudgetSearch(session, "the lamp bright raven ");
				final WordInGroup cutGroup = single.preparation().words().get(1).groups().getLast();
				assertEquals("category", single.preparation().groups().get(cutGroup.group()).through());
				final TermExpansion cut = cutGroup.expansions().stream()
					.filter(row -> row.term().equals("lump")).findFirst().orElseThrow();
				assertEquals(CUT_BY_BUDGET, cut.fate());
				assertEquals(2, cut.documents());
				assertEquals(new TermLift(null, 3L), cut.lift(), single.preparation()::toString);
				assertEquals(List.of(new BudgetPass(TARGET_AND_OWNER_POSTINGS, firstLimit, reservation + 1,
					LIMIT_REACHED, new FirstCut(1, cutGroup.group(), 0, "lump"), new LiftingWork(3, 0, 2, 1, 3)
				)), single.preparation().budget());
				assertTrue(cut.lift().charge() > firstLimit - (reservation + 1));

				final TextSearch repriced = composedBudgetSearch(session, "the lamp bright with");
				final TermExpansion kept = repriced.preparation().words().get(1).groups().getLast().expansions()
					.stream()
					.filter(row -> row.term().equals("lump")).findFirst().orElseThrow();
				assertEquals(KEPT, kept.fate());
				assertEquals(cut.places(), kept.places());
				assertEquals(new TermLift(2L, 4L), kept.lift());
				final TermExpansion withdrawn = repriced.preparation().words().getLast().groups().getLast()
					.expansions().getFirst();
				assertEquals("within", withdrawn.term());
				assertEquals(COMPLETION_WITHDRAWN, withdrawn.fate());
				assertEquals(new TermLift(null, null), withdrawn.lift());
				final List<BudgetPass> passes = repriced.preparation().budget();
				assertEquals(List.of(
					new BudgetPass(TARGET_AND_OWNER_POSTINGS, firstLimit, reservation, LIMIT_REACHED,
						new FirstCut(1, cutGroup.group(), 0, "lump"), new LiftingWork(3, 0, 3, 1, 3)),
					new BudgetPass(TARGET_AND_OWNER_POSTINGS, secondLimit, reservation, WITHIN_LIMIT,
						null, new LiftingWork(3, 2, 1, 0, 1))
				), passes);
			});
		}

		/** The first view of the cut stem lifts target keys 1 and 2 to owner 1. */
		@Test
		@DisplayName("Lists a cut composed term only for the owner reached by the partial lift")
		void shouldReportCutComposedTermForLiftedOwnerWhenBudgetRunsOut() throws ReflectiveOperationException {
			final Evita evita = FulltextPostingsBudgetIntegrationTest.this.evita;
			defineCategoryComposition();
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.upsertEntity(session.createNewEntity("product", 2)
					.setAttribute("subtitle", Locale.ENGLISH, "qqqqqqqq"));
			});
			final int documents = 500_000;
			final long limit = FulltextPostingsBudget.limit(3, documents);
			final long reservation = limit - 3;
			final GlobalEntityIndex global = global(Scope.LIVE);
			final TransactionalBitmap full = range(1, documents + 1);
			widenScope(global, Map.of(Locale.ENGLISH, full), documents + 1);
			final FulltextIndex index = global.getFulltextIndex(Locale.ENGLISH);
			final int[] fields = {index.getFieldId(FulltextFieldKey.attribute("title")),
				index.getFieldId(FulltextFieldKey.attribute("body")),
				index.getFieldId(FulltextFieldKey.attribute("subtitle"))};
			Arrays.sort(fields);
			// Reserve all but three postings and keep exact lamp off owner keys 1 and 2.
			final TransactionalBitmap otherOwners = range(3, documents + 1);
			final int lastLampCount = Math.toIntExact(reservation - 5L * documents + 2);
			loadPostings(index, new int[]{fields[0], fields[0], fields[0], fields[1], fields[1], fields[2], fields[2]},
				new String[]{"bright", "lamp", "raven", "bright", "lamp", "bright", "lamp"},
				full, otherOwners, range(1, 2), full, otherOwners, full, range(3, 3 + lastLampCount));
			final FulltextIndex target = composedTargetIndex(evita);
			final int name = target.getFieldId(FulltextFieldKey.attribute("name"));
			final int description = target.getFieldId(FulltextFieldKey.attribute("description"));
			final int firstField = Math.min(name, description);
			final int secondField = Math.max(name, description);
			// Only category 1 has a referencing owner. Lifting the first lump view costs two targets and one owner.
			loadPostings(target, new int[]{firstField, firstField, secondField}, new String[]{"lamp", "lump", "lump"},
				range(2, 3), range(1, 3), range(1, 3));

			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterBy filter = filterBy(
					entityLocaleEquals(Locale.ENGLISH), textMatches("the lamp bright raven ")
				);
				final TextSearch oracle = budgetSearch(session.query(query(collection("product"), filter,
					require(page(1, 1), queryTelemetry(textMatching()))), EntityReference.class));
				final SearchPreparation preparation = oracle.preparation();
				final WordInGroup cutGroup = preparation.words().get(1).groups().getLast();
				assertEquals("category", preparation.groups().get(cutGroup.group()).through());
				final TermExpansion cut = cutGroup.expansions().stream()
					.filter(row -> row.term().equals("lump")).findFirst().orElseThrow();
				assertEquals(CUT_BY_BUDGET, cut.fate());
				assertEquals(FulltextTermExactness.FUZZY, cut.kind());
				assertEquals(1, cut.distance());
				assertEquals(4, cut.documents());
				assertEquals(new TermLift(null, 5L), cut.lift(), preparation::toString);
				final BudgetPass pass = preparation.budget().getFirst();
				assertEquals(reservation, pass.reserved());
				assertEquals(LIMIT_REACHED, pass.stop());
				assertEquals(new FirstCut(1, cutGroup.group(), 0, "lump"), pass.firstCut());

				final EvitaResponse<EntityReference> response = session.query(query(collection("product"), filter,
					require(page(1, 1), queryTelemetry(explainMissingPrimaryKeys(1, 2)))), EntityReference.class);
				final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				assertNotNull(record);
				assertEquals(List.of(1, 2), record.entities().stream().map(ExplainedEntity::primaryKey).toList());
				final List<SourceWord> missingLamp = record.entities().stream().map(entity -> {
					assertEquals(1, entity.textSources().size());
					final TextSource source = entity.textSources().getFirst();
					assertEquals(TextSourceStatus.WORDS_MISSING, source.status());
					return source.words().getFirst();
				}).toList();
				final CutTerm expected = new CutTerm(cut.part(), cut.term(), cut.kind(), cut.distance(), cut.fate());
				for (final SourceWord word : missingLamp) {
					assertEquals(1, word.word());
					assertEquals("lamp", word.text());
					assertNull(word.matchedAs());
				}
				assertEquals(List.of(expected), missingLamp.getFirst().wouldHaveMatched(), "Owner #1");
				assertEquals(List.of(), missingLamp.getLast().wouldHaveMatched(), "Owner #2");
			});
		}

		/**
		 * Above the sparse-branch threshold the completion word's withdrawal lowers the allowance, so the second pass
		 * refuses by its memoized cost the lift of a stem the first pass kept.
		 */
		@Test
		@DisplayName("Reports a memoized lift refused when the repriced allowance shrinks")
		void shouldReportMemoizedLiftRefusedWhenRepricedAllowanceShrinks() throws ReflectiveOperationException {
			final Evita evita = FulltextPostingsBudgetIntegrationTest.this.evita;
			defineCategoryComposition();
			final int documents = 1_000_000;
			final long firstLimit = FulltextPostingsBudget.limit(3, documents);
			final long secondLimit = FulltextPostingsBudget.limit(2, documents);
			assertTrue(secondLimit < firstLimit);
			final long reservation = secondLimit - 1;
			final GlobalEntityIndex global = global(Scope.LIVE);
			final TransactionalBitmap full = range(1, documents + 1);
			widenScope(global, Map.of(Locale.ENGLISH, full), documents + 1);
			final FulltextIndex index = global.getFulltextIndex(Locale.ENGLISH);
			final int title = index.getFieldId(FulltextFieldKey.attribute("title"));
			loadPostings(index, new int[]{title, title, title}, new String[]{"blight", "bright", "lamp"},
				range(1, (int) (firstLimit - reservation) + 1), range(1, (int) (reservation - 2 - documents) + 1),
				full);
			final FulltextIndex target = composedTargetIndex(evita);
			final int name = target.getFieldId(FulltextFieldKey.attribute("name"));
			final int description = target.getFieldId(FulltextFieldKey.attribute("description"));
			final int firstField = Math.min(name, description);
			final int secondField = Math.max(name, description);
			loadPostings(target, new int[]{firstField, firstField, firstField, secondField},
				new String[]{"lamp", "lump", "within", "lump"},
				range(1, 2), range(1, 2), range(1, 2), range(1, 2));

			evita.queryCatalog(TEST_CATALOG, session -> {
				final SearchPreparation preparation = composedBudgetSearch(session, "lamp bright with").preparation();
				final WordInGroup composed = preparation.words().getFirst().groups().getLast();
				final TermExpansion lump = composed.expansions().stream()
					.filter(row -> row.term().equals("lump")).findFirst().orElseThrow();
				assertEquals(CUT_BY_BUDGET, lump.fate(), preparation::toString);
				assertEquals(new TermLift(null, 2L), lump.lift(), preparation::toString);
				final int blightGroup = preparation.words().get(1).groups().stream()
					.filter(group -> group.expansions().stream().anyMatch(row -> row.term().equals("blight")))
					.findFirst().orElseThrow().group();
				assertEquals(List.of(
					new BudgetPass(TARGET_AND_OWNER_POSTINGS, firstLimit, reservation, LIMIT_REACHED,
						new FirstCut(1, blightGroup, 0, "blight"), new LiftingWork(3, 0, 3, 1, 4)),
					new BudgetPass(TARGET_AND_OWNER_POSTINGS, secondLimit, reservation, LIMIT_REACHED,
						new FirstCut(0, composed.group(), 0, "lump"), new LiftingWork(2, 2, 0, 0, 0))
				), preparation.budget(), preparation::toString);
			});
		}

		/**
		 * Defines `product` with three own text fields composing the `name` and `description` of the categories it
		 * references, and one product referencing category 1; each test then loads its own postings.
		 */
		private void defineCategoryComposition() {
			FulltextPostingsBudgetIntegrationTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("category").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
					.withAttribute("name", String.class, attr -> attr.localized().searchable())
					.withAttribute("description", String.class, attr -> attr.localized().searchable())
					.updateVia(session);
				session.getEntitySchemaOrThrowException("product").openForWrite()
					.withAttribute("body", String.class, attr -> attr.localized().nullable().searchable())
					.withAttribute("subtitle", String.class, attr -> attr.localized().searchable())
					.withReferenceToEntity("category", "category", Cardinality.ZERO_OR_MORE,
						ref -> ref.indexedForFiltering().searchableThrough(COMPOSITION))
					.updateVia(session);
				session.upsertEntity(session.createNewEntity("category", 1)
					.setAttribute("name", Locale.ENGLISH, "lamp lump within")
					.setAttribute("description", Locale.ENGLISH, "lump"));
				session.upsertEntity(session.createNewEntity("category", 2)
					.setAttribute("name", Locale.ENGLISH, "plain")
					.setAttribute("description", Locale.ENGLISH, "plain"));
				session.upsertEntity(session.createNewEntity("product", 1)
					.setAttribute("title", Locale.ENGLISH, "bright lamp raven")
					.setAttribute("body", Locale.ENGLISH, "bright lamp")
					.setAttribute("subtitle", Locale.ENGLISH, "bright lamp")
					.setReference("category", 1));
			});
		}

		/** Compares ordinary and recorded composed preparations before reading the published record. */
		@Nonnull
		private TextSearch composedBudgetSearch(@Nonnull EvitaSessionContract session, @Nonnull String text) {
			final Evita evita = FulltextPostingsBudgetIntegrationTest.this.evita;
			final Query ordinary = query(collection("product"),
				filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches(text)), require(page(1, 1),
					queryTelemetry(plan())));
			final Query requested = query(ordinary.getCollection(), ordinary.getFilterBy(),
				require(page(1, 1), queryTelemetry(plan(), textMatching())));
			final QueryPlan baselinePlan = QueryPlanner.planQuery(
				context(evita, TEST_CATALOG, session, ordinary, null));
			final QueryPlan recordedPlan = QueryPlanner.planQuery(context(
				evita, TEST_CATALOG, session, requested, TextMatchesOccurrenceDemand.of(TEXT_MATCHING)
			));
			final EvitaResponse<?> baseline = baselinePlan.execute();
			final EvitaResponse<?> response = recordedPlan.execute();
			assertEquals(baseline.getRecordData(), response.getRecordData());
			assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount());
			final String annotations = "hash=-?[0-9]+, | · sources [0-9]+(?:, [0-9]+)*| = word [0-9]+";
			assertEquals(
				baseline.getExtraResult(QueryTelemetry.class).getPlan().toString().replaceAll(annotations, ""),
				response.getExtraResult(QueryTelemetry.class).getPlan().toString().replaceAll(annotations, "")
			);
			final ExpandedTerm[][] expected = FormulaFinder.find(
				baselinePlan.getFilter(), FulltextFormula.class, FormulaFinder.LookUp.SHALLOW
			).iterator().next().getTokens();
			final ExpandedTerm[][] actual = FormulaFinder.find(
				recordedPlan.getFilter(), FulltextFormula.class, FormulaFinder.LookUp.SHALLOW
			).iterator().next().getTokens();
			assertEquals(expected.length, actual.length);
			for (int i = 0; i < expected.length; i++) {
				FulltextExpansionTestSupport.assertViews(Arrays.asList(expected[i]), Arrays.asList(actual[i]));
			}
			return budgetSearch(response);
		}

		/** Returns the target dictionary of the explicit composition fixture. */
		@Nonnull
		private FulltextIndex composedTargetIndex(@Nonnull Evita evita) {
			final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
			final GlobalEntityIndex target = (GlobalEntityIndex) catalog.getCollectionForEntityOrThrowException(
				"category").getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL, Scope.LIVE));
			return target.getFulltextIndex(Locale.ENGLISH);
		}

		/** The two exact views of a closed sole word exceed the allowance before any inexact stem is priced. */
		@Test
		@DisplayName("Reports a reservation over the limit when exact work alone exceeds the allowance")
		void shouldReportReservationOverLimitWhenExactWorkExceedsAllowance() throws ReflectiveOperationException {
			final int documents = SOLE_WORD_DOCUMENTS;
			assertTrue(2L * documents > FulltextPostingsBudget.limit(1, documents));
			loadSoleWordFixture();
			FulltextPostingsBudgetIntegrationTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final TextSearch search = budgetSearch(
					budgetPlan(session, "within ", TextMatchesOccurrenceDemand.of(TEXT_MATCHING)).execute()
				);
				assertEquals(PREPARED, search.outcome());
				assertEquals(List.of(new BudgetPass(POSTINGS, FulltextPostingsBudget.limit(1, documents),
					2L * documents, RESERVATION_OVER_LIMIT, null, null)), search.preparation().budget());
			});
		}

		/** The split word's batches are numbered group by group, so the cut prefix stem lies in the second group. */
		@Test
		@DisplayName("Locates the first cut in a later execution group of a split word")
		void shouldReportFirstCutInLaterGroupOfSplitWord() throws ReflectiveOperationException {
			loadProfileSplitFixture();
			FulltextPostingsBudgetIntegrationTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final TextSearch search = budgetSearch(
					budgetPlan(session, "lamp123", TextMatchesOccurrenceDemand.of(TEXT_MATCHING)).execute()
				);
				assertEquals(2, search.preparation().words().getFirst().parts().size());
				final List<BudgetPass> passes = search.preparation().budget();
				assertEquals(1, passes.size());
				assertEquals(LIMIT_REACHED, passes.getFirst().stop());
				assertEquals(new FirstCut(0, 1, 0, "lamp12345"), passes.getFirst().firstCut());
			});
		}

		/** Indexes `within` in two `text` fields of one execution group, each view matching every document. */
		private void loadSoleWordFixture() throws ReflectiveOperationException {
			final int documents = SOLE_WORD_DOCUMENTS;
			FulltextPostingsBudgetIntegrationTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException("product").openForWrite()
					.withAttribute("body", String.class, a -> a.localized().nullable().searchable().analyzer("text"))
					.updateVia(session);
				session.upsertEntity(session.createNewEntity("product", 1)
					.setAttribute("title", Locale.ENGLISH, "within")
					.setAttribute("body", Locale.ENGLISH, "within"));
			});
			final GlobalEntityIndex global = global(Scope.LIVE);
			widenScope(global, Map.of(Locale.ENGLISH, range(1, documents + 1)), documents + 1);
			final FulltextIndex index = global.getFulltextIndex(Locale.ENGLISH);
			final int title = index.getFieldId(FulltextFieldKey.attribute("title"));
			final int body = index.getFieldId(FulltextFieldKey.attribute("body"));
			loadPostings(index, new int[]{Math.min(title, body), Math.max(title, body)},
				new String[]{"within", "within"}, range(1, documents + 1), range(1, documents + 1));
		}

		/** Loads the two-word fixture where a fuzzy neighbor and a completion together exceed the allowance. */
		private void loadWithdrawalFixture() throws ReflectiveOperationException {
			FulltextPostingsBudgetIntegrationTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.upsertEntity(session.createNewEntity("product", 1)
					.setAttribute("title", Locale.ENGLISH, "lamp within"));
			});
			final GlobalEntityIndex global = global(Scope.LIVE);
			widenScope(global, Map.of(Locale.ENGLISH, range(1, 1_000_001)), 1_000_001);
			final FulltextIndex index = global.getFulltextIndex(Locale.ENGLISH);
			final int field = index.getFieldId(FulltextFieldKey.attribute("title"));
			loadPostings(index, new int[]{field, field, field}, new String[]{"lamp", "lump", "within"},
				range(1, 700_001), range(1, 1_000_001), range(1, 300_001));
		}

		/** Plans over widened indexes using the same root context as real telemetry queries. */
		@Nonnull
		private QueryPlan budgetPlan(
			@Nonnull EvitaSessionContract session, @Nonnull String text, @Nullable TextMatchesOccurrenceDemand demand
		) {
			final Query query = query(collection("product"),
				filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches(text)), require(page(1, 1), queryTelemetry()));
			return QueryPlanner.planQuery(context(FulltextPostingsBudgetIntegrationTest.this.evita,
				TEST_CATALOG, session, query, demand));
		}

		/** Reads the one published preparation from the executed plan. */
		@Nonnull
		private TextSearch budgetSearch(@Nonnull EvitaResponse<?> response) {
			final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
			assertNotNull(telemetry);
			final TextMatchingExplanation record = telemetry.getTextMatching();
			assertNotNull(record);
			assertEquals(1, record.searches().size());
			return record.searches().getFirst();
		}
	}

	/**
	 * Indexes `lump` in the `text` title and `lamp` with `lamp12345` in the `html-text` body over two million
	 * documents, so the split word `lamp123` expands in two execution groups and its allowance keeps the first
	 * group's fuzzy part but cuts the second group's prefix stem.
	 */
	private Map<Locale, TransactionalBitmap> loadProfileSplitFixture() throws ReflectiveOperationException {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.upsertEntity(session.createNewEntity("product", 1)
				.setAttribute("title", Locale.ENGLISH, "lump"));
			session.upsertEntity(session.createNewEntity("product", 2)
				.setAttribute("body", Locale.ENGLISH, "lamp12345"));
		});
		final GlobalEntityIndex global = global(Scope.LIVE);
		final Map<Locale, TransactionalBitmap> byLocale =
			widenScope(global, Map.of(Locale.ENGLISH, range(1, 2_000_001)), 2_000_001);
		final FulltextIndex index = global.getFulltextIndex(Locale.ENGLISH);
		final int title = index.getFieldId(FulltextFieldKey.attribute("title"));
		final int body = index.getFieldId(FulltextFieldKey.attribute("body"));
		assertTrue(title < body);
		loadPostings(index, new int[]{title, body, body}, new String[]{"lump", "lamp", "lamp12345"},
			range(1, 1_200_001), range(800_001, 2_000_001), range(800_001, 2_000_001));
		return byLocale;
	}

	/** Uses the census runner's real schema grouping, including its generation checks. */
	private List<FulltextExpansionCensusSupport.Word> census(String text) throws Exception {
		return FulltextExpansionCensusMeasurementSupport.expand(new FulltextExpansionCensusSupport.Query(
			FulltextExpansionCensusSupport.hash(text), "test", "clean", text, text, 1), groups(),
			global(Scope.LIVE).getFulltextIndex(Locale.ENGLISH), this.evita.getFulltextTypoParameters(), false);
	}

	/** Reads the complete schema profiles and the census runner's actual current-generation selection. */
	private List<Group> groups() throws ReflectiveOperationException {
		final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final FulltextIndex index = global(Scope.LIVE).getFulltextIndex(Locale.ENGLISH);
		return FulltextExpansionCensusMeasurementSupport.groups(catalog,
			catalog.getCollectionForEntityOrThrowException("product").getSchema(), index, Locale.ENGLISH);
	}

	/** Reads the actual scope global index from the catalog snapshot. */
	private GlobalEntityIndex global(Scope scope) {
		final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		return (GlobalEntityIndex) catalog.getCollectionForEntityOrThrowException("product")
			.getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL, scope));
	}

	/** Executes only an ordinary query, with reference materialization limited to one record. */
	private int count(String text) {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(query(collection("product"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches(text)), require(page(1, 1))),
				EntityReference.class).getTotalRecordCount();
		});
	}

	/**
	 * Replaces the scope global index's locale and entity bitmaps in its in-memory read snapshot, so the translator
	 * reads a large N without creating entities; the persistent catalog stays unmodified.
	 */
	@SuppressWarnings("unchecked")
	private static Map<Locale, TransactionalBitmap> widenScope(
		GlobalEntityIndex global, Map<Locale, TransactionalBitmap> perLocale, int entityEnd
	) throws ReflectiveOperationException {
		final Field languages = EntityIndex.class.getDeclaredField("entityIdsByLanguage");
		languages.setAccessible(true);
		final Map<Locale, TransactionalBitmap> byLocale = (Map<Locale, TransactionalBitmap>) languages.get(global);
		byLocale.putAll(perLocale);
		final Field entities = EntityIndex.class.getDeclaredField("entityIds");
		entities.setAccessible(true);
		entities.set(global, range(1, entityEnd));
		return byLocale;
	}

	/**
	 * Loads range-filled postings with ordinary aligned impact columns into the in-memory dictionary snapshot only.
	 * The terms must be given in ascending dictionary-key order, field first.
	 */
	@SuppressWarnings("unchecked")
	private static void loadPostings(
		FulltextIndex index, int[] fields, String[] terms, TransactionalBitmap... postings
	) throws ReflectiveOperationException {
		final Field dictionary = FulltextIndex.class.getDeclaredField("dictionary");
		dictionary.setAccessible(true);
		final TransactionalBucketBPlusTree<String> tree = (TransactionalBucketBPlusTree<String>) dictionary.get(index);
		final Object[] keys = new Object[terms.length];
		final byte[][] impacts = new byte[terms.length][];
		for (int i = 0; i < terms.length; i++) {
			keys[i] = FulltextTermKeys.encode(fields[i], terms[i]);
			impacts[i] = new byte[postings[i].size()];
			Arrays.fill(impacts[i], (byte) 1);
		}
		tree.bulkLoadPage(keys, new long[terms.length], Arrays.copyOf(postings, postings.length, Object[].class), null,
			impacts, terms.length);
	}

	/** Builds a compact real posting bitmap without creating entities. */
	private static TransactionalBitmap range(int start, int end) {
		final PersistentRoaringBitmap bitmap = new PersistentRoaringBitmap();
		bitmap.add((long) start, (long) end);
		return new TransactionalBitmap(new BaseBitmap(bitmap));
	}
}
