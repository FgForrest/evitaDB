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
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPlace;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.core.Evita;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.PreparationPlace;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesIdRegistry.FormulaBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.evitadb.api.query.require.QueryTelemetryTextMatching.DEFAULT_EXPANDED_TERMS_LIMIT;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.core.query.QueryPlanningTestSupport.context;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.OCCURRENCE_FORMULAS;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.index.IndexHeapSizeAssertions.readField;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/** Tests id resolution against real fulltext preparations published by the query planner. */
@ExtendWith(EvitaParameterResolver.class)
@DisplayName("Text matches id registry")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
class TextMatchesIdRegistryTest {
	/** Catalog in which the fulltext searches are planned and executed. */
	private static final String CATALOG = "testCatalog";
	/** Dataset name shared by the registry tests. */
	private static final String DATA = "textMatchesIds";
	/** Type with two searchable places in both owner scopes. */
	private static final String ARTICLE = "Article";

	/** Creates two searchable attributes, one of which drops stop words from the query split. */
	@DataSet(DATA)
	void createDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextLanguage("en", language -> language.wordNumberSplit())
				.withFulltextResource("accentedStops", wordList("když"))
				.withFulltextAnalyzer("accentedStop", a -> a.words(lowercase(), stopWords(resource("accentedStops"))))
				.updateVia(session);
			session.defineEntitySchema(ARTICLE).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class,
					a -> a.localized().searchableInScope(LIVE, ARCHIVED).analyzer("accentedStop"))
				.withAttribute("body", String.class, a -> a.localized().searchableInScope(LIVE, ARCHIVED))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(ARTICLE, 1)
				.setAttribute("title", Locale.ENGLISH, "amber")
				.setAttribute("body", Locale.ENGLISH, "amber quartz"));
			session.upsertEntity(session.createNewEntity(ARTICLE, 2).setScope(ARCHIVED)
				.setAttribute("title", Locale.ENGLISH, "amber")
				.setAttribute("body", Locale.ENGLISH, "amber quartz"));
		});
	}

	/** Exercises the registry entry points used by the telemetry writers. */
	@Nested
	@DisplayName("Published preparations")
	class PlannedPreparations {

		/** Writing the matching record leaves the formula index unbuilt until a ranking lookup needs it. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Builds the formula index on the first ranking lookup and reuses it thereafter")
		void shouldBuildFormulaBindingsWhenFirstRankingLookupRuns(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(ARTICLE),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber ", inAttribute("title"))),
					require(queryTelemetry(textMatching())));
				final TextMatchesOccurrences occurrences = registryOccurrences(evita, session, query, null);
				final ScopeBinding prepared = registryScopeBinding(occurrences, 0, LIVE);
				final FulltextFormula formula = assertInstanceOf(FulltextFormula.class, prepared.formulas().getFirst());
				final TextMatchesIdRegistry registry = TextMatchesIdRegistry.of(occurrences);

				assertNull(readField(registry, "formulaBindings"));
				final TextMatchingExplanation matching = TextMatchingExplanationFactory.create(
					registry, query.getFilterBy(), Locale.ENGLISH, DEFAULT_EXPANDED_TERMS_LIMIT
				);
				assertEquals(1, matching.searches().size());
				assertNull(readField(registry, "formulaBindings"));

				final FormulaBinding binding = registry.findBinding(formula);
				final Object index = readField(registry, "formulaBindings");
				assertNotNull(index);
				assertNotNull(binding);
				assertEquals(List.of(0), binding.sources());
				assertEquals(LIVE, binding.scope());
				assertSame(prepared.preparations().getFirst(), binding.evidence());
				assertSame(binding, registry.findBinding(formula));
				assertSame(index, readField(registry, "formulaBindings"));
				assertEquals(
					matching, TextMatchingExplanationFactory.create(
						registry, query.getFilterBy(), Locale.ENGLISH, DEFAULT_EXPANDED_TERMS_LIMIT
					)
				);
			});
		}

		/** A formula token retains its original split id after the analyzer elides earlier words. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Resolves the retained token to its original word id after two drops")
		void shouldResolveWordIdsWhenPreparationDropsWords(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(ARTICLE),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("když kdyz amber ", inAttribute("title"))),
					orderBy(relevanceText()), require(queryTelemetry(textRanking())));
				final TextMatchesOccurrences occurrences = registryOccurrences(evita, session, query, null);
				final ScopeBinding prepared = registryScopeBinding(occurrences, 0, LIVE);
				final FulltextFormula formula = assertInstanceOf(FulltextFormula.class, prepared.formulas().getFirst());
				final TextMatchesIdRegistry registry = TextMatchesIdRegistry.of(occurrences);

				final FormulaBinding binding = registry.findBinding(formula);
				assertNotNull(binding);
				assertEquals(List.of(0), binding.sources());
				assertEquals(LIVE, binding.scope());
				assertSame(prepared.preparations().getFirst(), binding.evidence());
				assertEquals(1, formula.getTokens().length);
				final int wordId = registry.wordId(binding, 0);
				assertEquals(2, wordId);
				assertEquals("amber", binding.evidence().words().get(wordId).text());
			});
		}

		/** Equal searches in separate positions share one preparation in each scope and contribute both ids. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Collects both source ids for each shared formula identity")
		void shouldCollectSourceIdsWhenEqualSearchesShareAFormula(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(ARTICLE),
					filterBy(entityLocaleEquals(Locale.ENGLISH), scope(LIVE, ARCHIVED), or(
						and(entityPrimaryKeyInSet(1), textMatches("amber ")),
						and(entityPrimaryKeyInSet(2), textMatches("amber "))
					)), orderBy(relevanceText()), require(queryTelemetry(textRanking())));
				final TextMatchesOccurrences occurrences = registryOccurrences(evita, session, query, null);
				final TextMatchesIdRegistry registry = TextMatchesIdRegistry.of(occurrences);

				for (final Scope scope : List.of(LIVE, ARCHIVED)) {
					final ScopeBinding first = registryScopeBinding(occurrences, 0, scope);
					final ScopeBinding second = registryScopeBinding(occurrences, 1, scope);
					final FulltextFormula formula =
						assertInstanceOf(FulltextFormula.class, first.formulas().getFirst());
					assertSame(formula, second.formulas().getFirst());

					final FormulaBinding binding = registry.findBinding(formula);
					assertNotNull(binding);
					assertEquals(List.of(0, 1), binding.sources());
					assertThrows(UnsupportedOperationException.class, () -> binding.sources().add(2));
					assertEquals(scope, binding.scope());
					assertSame(first.preparations().getFirst(), binding.evidence());
				}

				final TextMatchesOccurrences independentPlan = registryOccurrences(evita, session, query, null);
				final FulltextFormula independentFormula = assertInstanceOf(
					FulltextFormula.class, registryScopeBinding(independentPlan, 0, LIVE).formulas().getFirst()
				);
				assertNull(registry.findBinding(independentFormula));
			});
		}

		/** A ranking-only plan assigns the ids that the public text matching response uses in both scopes. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Uses the published place ids when ranking is requested alone")
		void shouldMatchPublishedPlaceIdsWhenRankingAloneCollectsEvidence(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query ranking = query(collection(ARTICLE), filterBy(
					entityLocaleEquals(Locale.ENGLISH), scope(LIVE, ARCHIVED), textMatches("amber ")
				), orderBy(relevanceText()), require(queryTelemetry(textRanking())));
				final TextMatchesOccurrences occurrences = registryOccurrences(evita, session, ranking, null);
				final TextMatchesIdRegistry registry = TextMatchesIdRegistry.of(occurrences);
				final Query matching = query(ranking.getCollection(), ranking.getFilterBy(), ranking.getOrderBy(),
					require(queryTelemetry(textMatching())));
				final EvitaResponse<EntityReference> response = session.query(matching, EntityReference.class);
				final TextMatchingExplanation explanation = response.getExtraResult(QueryTelemetry.class)
					.getTextMatching();

				assertEquals(List.of(LIVE, ARCHIVED), explanation.searches().stream().map(TextSearch::scope).toList());
				for (final TextSearch search : explanation.searches()) {
					final ScopeBinding prepared = registryScopeBinding(occurrences, search.source(), search.scope());
					final List<PreparationPlace> places = prepared.preparations().getFirst().places();
					final List<SearchPlace> published = search.preparation().places();
					assertEquals(List.of(0, 1), published.stream().map(SearchPlace::place).toList());
					assertEquals(published.size(), places.size());
					for (int i = 0; i < places.size(); i++) {
						final PreparationPlace place = places.get(i);
						assertEquals(published.get(i).name(), place.place().key().name());
						assertEquals(published.get(i).place(), registry.placeId(search.source(), place.place()));
						assertNull(registry.placeId(1, place.place()));
					}
				}
			});
		}

		/** Formula-only capture can locate a binding but lacks the token map required to resolve word ids. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Requires preparation evidence to resolve a word id")
		void shouldRequireEvidenceWhenResolvingWordIds(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(ARTICLE),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber ")));
				final TextMatchesOccurrences occurrences = registryOccurrences(
					evita, session, query, TextMatchesOccurrenceDemand.of(OCCURRENCE_FORMULAS)
				);
				final ScopeBinding prepared = registryScopeBinding(occurrences, 0, LIVE);
				final FulltextFormula formula = assertInstanceOf(FulltextFormula.class, prepared.formulas().getFirst());
				final TextMatchesIdRegistry registry = TextMatchesIdRegistry.of(occurrences);
				final FormulaBinding binding = registry.findBinding(formula);
				assertNotNull(binding);
				assertNull(binding.evidence());
				assertThrows(GenericEvitaInternalError.class, () -> registry.wordId(binding, 0));
			});
		}

		/** A title-only search lists no body place, so the body gets no id while the title holds the first one. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Assigns no place id to a place the preparation did not list")
		void shouldReturnNullPlaceIdWhenPreparationDidNotListThePlace(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(ARTICLE),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber ", inAttribute("title"))),
					require(queryTelemetry(textMatching())));
				final TextMatchesIdRegistry registry =
					TextMatchesIdRegistry.of(registryOccurrences(evita, session, query, null));

				assertEquals(0, registry.placeId(0, new Place(null, FulltextFieldKey.attribute("title"))));
				assertNull(registry.placeId(0, new Place(null, FulltextFieldKey.attribute("body"))));
			});
		}

		/** A search the analyzer empties of words matches nothing, and a source without bindings has no outcome. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports an emptied search as matching nothing and no outcome for a source without bindings")
		void shouldReportMatchesNothingWhenPreparationDropsEveryWord(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(ARTICLE),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("když ", inAttribute("title"))),
					require(queryTelemetry(textMatching())));
				final TextMatchesOccurrences occurrences = registryOccurrences(evita, session, query, null);
				assertSame(EmptyFormula.INSTANCE, registryScopeBinding(occurrences, 0, LIVE).formulas().getFirst());

				final TextMatchesIdRegistry registry = TextMatchesIdRegistry.of(occurrences);

				assertEquals(Map.of(LIVE, SearchOutcome.MATCHES_NOTHING), registry.outcomesByScope(0));
				assertEquals(Map.of(), registry.outcomesByScope(1));
			});
		}
	}

	/** Plans against the real catalog and returns the occurrence bindings of the selected plan. */
	@Nonnull
	private static TextMatchesOccurrences registryOccurrences(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query,
		@Nullable TextMatchesOccurrenceDemand demand
	) {
		final QueryPlan plan = QueryPlanner.planQuery(context(evita, CATALOG, session, query, demand));
		return plan.getTextMatchesOccurrences();
	}

	/** Selects the direct preparation for an occurrence in the specified owner scope. */
	@Nonnull
	private static ScopeBinding registryScopeBinding(
		@Nonnull TextMatchesOccurrences occurrences, int source, @Nonnull Scope scope
	) {
		return occurrences.bindings(source).stream()
			.filter(binding -> binding instanceof ScopeBinding && binding.scope() == scope)
			.map(ScopeBinding.class::cast)
			.findFirst()
			.orElseThrow();
	}
}
