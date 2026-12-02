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

package io.evitadb.api.functional.query;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.core.Evita;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.QueryPlanningTestSupport;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.DebugMode.VERIFY_POSSIBLE_CACHING_TREES;
import static io.evitadb.api.query.require.QueryTelemetryContent.PLAN;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.*;
import static io.evitadb.core.query.QueryPlanningTestSupport.*;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.OCCURRENCE_FORMULAS;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.TEXT_MATCHING;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises text matching records through planning, execution and response telemetry. */
@ExtendWith(EvitaParameterResolver.class)
@DisplayName("Text matching telemetry")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
class TextMatchingTelemetryFunctionalTest {
	private static final String CATALOG = "testCatalog";
	private static final String DATA = "textMatchingTelemetry";
	private static final TextMatchesOccurrenceDemand ACTIVE = TextMatchesOccurrenceDemand.of(TEXT_MATCHING);

	/** Creates the shared searchable dataset. */
	@DataSet(DATA)
	void createDataSet(@Nonnull Evita evita) {
		QueryPlanningTestSupport.createDataSet(evita, CATALOG);
	}

	/** Exercises the searches that appear on the response root. */
	@Nested
	@DisplayName("Published searches")
	class PublishedSearches {
		/** Lists each prepared scope under the single source id. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Lists one search per scope in declaration order")
		void shouldListOneSearchPerScopeWhenQuerySearchesBothScopes(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatchingExplanation record = explanation(recorded(evita, session,
					search(scope(LIVE, ARCHIVED), textMatches("amber "))));
				assertEquals(List.of(
					new TextSearch(0, "filterBy › textMatches", "amber ", Locale.ENGLISH, LIVE, false, PREPARED),
					new TextSearch(0, "filterBy › textMatches", "amber ", Locale.ENGLISH, ARCHIVED, false, PREPARED)
				), record.searches());
			});
		}

		/** The same branch instance occupies two separate paths. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Lists equal text at different paths as separate sources")
		void shouldListTwoSourcesWhenEqualTextStandsAtTwoPaths(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint branch = and(textMatches("amber "), entityPrimaryKeyInSet(1, 2));
				final TextMatchingExplanation record = explanation(recorded(evita, session, search(or(branch, branch))));
				assertEquals(List.of(
					new TextSearch(0, "filterBy › or › and[0] › textMatches", "amber ", Locale.ENGLISH, LIVE, false,
						PREPARED),
					new TextSearch(1, "filterBy › or › and[1] › textMatches", "amber ", Locale.ENGLISH, LIVE, false,
						PREPARED)
				), record.searches());
			});
		}

		/** An enabled output still publishes an empty record when there is no text. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Attaches an empty record for a query with no text")
		void shouldAttachEmptyRecordWhenQueryHasNoText(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(OWNER), require(queryTelemetry()));
				assertEquals(List.of(), explanation(recorded(evita, session, query)).searches());
			});
		}

		/** Empty index selection publishes a source before any scope is translated. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports no data when index selection is empty")
		void shouldReportNoDataWhenIndexSelectionIsEmpty(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatchingExplanation record = explanation(recorded(evita, session,
					search(textMatches("amber "), referenceHaving(LABELS, entityPrimaryKeyInSet(999)))));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › textMatches", "amber ", Locale.ENGLISH, null, false, NO_DATA
				)), record.searches());
			});
		}

		/** Discovery of a reference row leaves its skipped archived text unbound in the executed plan. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports unbound text when only fallback reference discovery visits it")
		void shouldReportNotTranslatedWhenOnlyFallbackDiscoveryVisitsText(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<?> response = recorded(evita, session, search(scope(LIVE, ARCHIVED), or(
					referenceHaving(LABELS, entityPrimaryKeyInSet(2), inScope(ARCHIVED, textMatches("amber "))),
					entityPrimaryKeyInSet(4)
				)));
				assertEquals(List.of(3, 4), keys(response));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › or › referenceHaving › inScope › textMatches", "amber ",
					Locale.ENGLISH, null, false, NOT_TRANSLATED
				)), explanation(response).searches());
			});
		}

		/** An unsupported locale and a stop-word-only query both bind the shared empty formula. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports empty preparations for an unsupported locale and for dropped words")
		void shouldReportMatchesNothingWhenPreparationIsEmpty(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query unsupported = query(collection(OWNER),
					filterBy(entityLocaleEquals(Locale.GERMAN), textMatches("amber ")), require(queryTelemetry()));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › textMatches", "amber ", Locale.GERMAN, LIVE, false, MATCHES_NOTHING
				)), explanation(recorded(evita, session, unsupported)).searches());
				assertEquals(List.of(new TextSearch(
					0, "filterBy › textMatches", "the and of ", Locale.ENGLISH, LIVE, false, MATCHES_NOTHING
				)), explanation(recorded(evita, session, search(textMatches("the and of ")))).searches());
			});
		}

		/** Negation is reported without removing the text preparation. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Marks a text source under not as negated")
		void shouldMarkNegatedSourceWhenTextIsUnderNot(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatchingExplanation record = explanation(recorded(evita, session,
					search(not(textMatches("onyx ")))));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › not › textMatches", "onyx ", Locale.ENGLISH, LIVE, true, PREPARED
				)), record.searches());
			});
		}

		/** The direct reference formula is a text preparation for its owner scope. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports a prepared search for direct reference text")
		void shouldReportPreparedWhenTextIsInReferenceBody(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(referenceHaving(LABELS, textMatches("onyx ")));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › referenceHaving › textMatches", "onyx ", Locale.ENGLISH, LIVE, false, PREPARED
				)), explanation(recorded(evita, session, query)).searches());
			});
		}

		/** Nested entity and group formulas describe the whole having expression. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports unavailable preparation details for nested reference text")
		void shouldReportDetailUnavailableWhenTextFiltersReferencedEntity(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(referenceHaving(LABELS,
					entityHaving(and(textMatches("amber "), textMatches("green "))),
					groupHaving(textMatches("silver "))));
				assertEquals(List.of(
					new TextSearch(0, "filterBy › referenceHaving › entityHaving › and › textMatches[0]", "amber ",
						Locale.ENGLISH, LIVE, false, DETAIL_UNAVAILABLE),
					new TextSearch(1, "filterBy › referenceHaving › entityHaving › and › textMatches[1]", "green ",
						Locale.ENGLISH, LIVE, false, DETAIL_UNAVAILABLE),
					new TextSearch(2, "filterBy › referenceHaving › groupHaving › textMatches", "silver ",
						Locale.ENGLISH, LIVE, false, DETAIL_UNAVAILABLE)
				), explanation(recorded(evita, session, query)).searches());
			});
		}
	}

	/** Covers output selection, verification and execution parity. */
	@Nested
	@DisplayName("Executed plan publication")
	class ExecutedPlanPublication {
		/** Verification dry runs leave the live root unwritten until the winning plan executes. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Writes only the executed plan when alternative plans are verified")
		void shouldWriteOnlyExecutedPlanWhenAlternativesAreVerified(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint[] filters = {
					textMatches("amber "), referenceHaving(LINKED, entityPrimaryKeyInSet(1)),
					entityPrimaryKeyBetween(1, 2)
				};
				final Query expected = search(filters);
				final Query verified = query(collection(OWNER), expected.getFilterBy(), require(queryTelemetry(),
					debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)));
				final QueryPlanningContext context = context(evita, CATALOG, session, verified, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				assertNull(context.getTelemetryRoot().getTextMatching());
				assertEquals(explanation(recorded(evita, session, expected)), explanation(plan.execute()));
			});
		}

		/** Only the requested output authorizes publication of a record. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Leaves the record absent when its output is not requested")
		void shouldBuildNoRecordWhenQueryDoesNotAskForTextMatching(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final RequireConstraint[] modes = {null, queryTelemetry(), queryTelemetry(PLAN)};
				for (final RequireConstraint mode : modes) {
					final Query query = query(collection(OWNER),
						filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber ")),
						mode == null ? null : require(mode));
					final QueryPlanningContext context = context(evita, CATALOG, session, query, null);
					final QueryPlan plan = QueryPlanner.planQuery(context);
					assertSame(TextMatchesOccurrences.EMPTY, plan.getTextMatchesOccurrences());
					assertNull(field(context, "textMatchesOccurrenceEnumeration"));
					final QueryTelemetry telemetry = plan.execute().getExtraResult(QueryTelemetry.class);
					if (mode == null) {
						assertNull(telemetry);
					} else {
						assertNotNull(telemetry);
						assertNull(telemetry.getTextMatching());
					}
				}
				final Query query = search(textMatches("amber "));
				final QueryPlan occurrencePlan = QueryPlanner.planQuery(context(
					evita, CATALOG, session, query, TextMatchesOccurrenceDemand.of(OCCURRENCE_FORMULAS)
				));
				assertEquals(1, occurrencePlan.getTextMatchesOccurrences().occurrences().size());
				assertNull(occurrencePlan.execute().getExtraResult(QueryTelemetry.class).getTextMatching());
			});
		}

		/** An explicit demand without telemetry runs without a telemetry root. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Returns the same keys when demand is present without telemetry")
		void shouldDoNothingWhenTextMatchingIsAskedWithoutTelemetry(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(OWNER), search(textMatches("amber ")).getFilterBy());
				final EvitaResponse<?> baseline = QueryPlanner.planQuery(context(
					evita, CATALOG, session, query, null
				)).execute();
				final EvitaResponse<?> response = recorded(evita, session, query);
				assertNull(response.getExtraResult(QueryTelemetry.class));
				assertEquals(keys(baseline), keys(response));
			});
		}

		/** Compares normal planning with injected demand for each supported filter shape. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Preserves ordered keys, total count and the executed formula plan")
		void shouldReturnSameResultWhenTextMatchingIsRecorded(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				// Fulltext hashes include impact view identity. Single-record postings share their impact views
				// across plans, so these searches let the test compare raw hashes of prepared formulas.
				final FilterConstraint text = textMatches("onyx ");
				final FilterConstraint targetText = textMatches("copper ");
				final FilterConstraint branch = and(text, entityPrimaryKeyInSet(1, 2));
				final Query scopedTarget = query(collection(TARGET),
					filterBy(entityLocaleEquals(Locale.ENGLISH), scope(LIVE, ARCHIVED), targetText));
				final List<Query> queries = List.of(
					scopedTarget,
					search(and(text, not(text))),
					search(referenceHaving(LABELS, text)),
					search(referenceHaving(LABELS, entityHaving(targetText))),
					query(scopedTarget.getCollection(), scopedTarget.getFilterBy(), orderBy(relevanceText())),
					search(or(branch, branch))
				);
				for (final Query shape : queries) {
					final Query query = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
						require(queryTelemetry(PLAN)));
					final EvitaResponse<?> baseline = QueryPlanner.planQuery(context(
						evita, CATALOG, session, query, null
					)).execute();
					final EvitaResponse<?> response = recorded(evita, session, query);
					assertEquals(keys(baseline), keys(response), query::toString);
					assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount(), query::toString);
					assertSameFormulaPlan(baseline.getExtraResult(QueryTelemetry.class).getPlan(),
						response.getExtraResult(QueryTelemetry.class).getPlan(), query);
					assertFalse(explanation(response).searches().isEmpty(), query::toString);
				}
			});
		}
	}

	/** Pins the text written by the public records. */
	@Nested
	@DisplayName("Text rendering")
	class TextRendering {
		/** Prints two sources in scope order, including negation, and a separate empty record. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Prints the ordered search record and the empty record")
		void shouldPrintRecordAsGoldenText(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(scope(LIVE, ARCHIVED), textMatches("amber "), not(textMatches("green ")));
				assertEquals("""
					textMatches('amber\s') · source 0 · en · LIVE · PREPARED
					path: filterBy › textMatches
					textMatches('amber\s') · source 0 · en · ARCHIVED · PREPARED
					path: filterBy › textMatches
					textMatches('green\s') · source 1 · en · LIVE · negated · PREPARED
					path: filterBy › not › textMatches
					textMatches('green\s') · source 1 · en · ARCHIVED · negated · PREPARED
					path: filterBy › not › textMatches""", explanation(recorded(evita, session, query)).toString());
				assertEquals("no text searched", explanation(recorded(evita, session, search())).toString());
			});
		}

		/** The root printout includes the recorded metrics and executed plan with the text record. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Prints metrics, the executed formula plan and text matching")
		void shouldPrintMetricsPlanAndRecordWhenTelemetryIsPrinted(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(OWNER), search(textMatches("amber ")).getFilterBy(),
					require(queryTelemetry(PLAN)));
				final QueryTelemetry root = recorded(evita, session, query).getExtraResult(QueryTelemetry.class);
				final FormulaPlan plan = root.getPlan();
				assertNotNull(plan);
				final String profile = root.toString();
				assertTrue(profile.contains("\n   · metrics: ESTIMATED_CARDINALITY="), profile);
				assertTrue(profile.contains("\n   · plan:\n     #" + plan.id() + " " + plan.description() +
					" · estimated " + plan.estimatedCost()), profile);
				assertTrue(profile.contains("\n   · textMatching:\n     textMatches('amber ') · source 0 · en" +
					" · LIVE · PREPARED\n     path: filterBy › textMatches\n"), profile);
			});
		}
	}

	/** Builds a search on the shared owner collection with an English query locale and telemetry. */
	@Nonnull
	private static Query search(@Nonnull FilterConstraint... filters) {
		final List<FilterConstraint> children = new ArrayList<>(filters.length + 1);
		children.add(entityLocaleEquals(Locale.ENGLISH));
		children.addAll(List.of(filters));
		return query(collection(OWNER), filterBy(children.toArray(FilterConstraint[]::new)), require(queryTelemetry()));
	}

	/** Plans and executes against a real root context with explicit text matching demand. */
	@Nonnull
	private static EvitaResponse<?> recorded(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query
	) {
		return QueryPlanner.planQuery(context(evita, CATALOG, session, query, ACTIVE)).execute();
	}

	/** Reads the record returned on the response telemetry root. */
	@Nonnull
	private static TextMatchingExplanation explanation(@Nonnull EvitaResponse<?> response) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		final TextMatchingExplanation record = telemetry.getTextMatching();
		assertNotNull(record);
		return record;
	}

	/** Reads the primary keys in response order. */
	@Nonnull
	private static List<Integer> keys(@Nonnull EvitaResponse<?> response) {
		return response.getRecordData().stream().map(EntityReference.class::cast)
			.map(EntityReference::getPrimaryKey).toList();
	}

	/** Compares the reported formula identity by structure and observed result counts. */
	private static void assertSameFormulaPlan(
		@Nullable FormulaPlan expected, @Nullable FormulaPlan actual, @Nonnull Query query
	) {
		assertNotNull(expected);
		assertNotNull(actual);
		assertEquals(expected.description(), actual.description());
		assertEquals(expected.hash(), actual.hash(), () -> query + " | " + expected.description());
		assertEquals(expected.resultCount(), actual.resultCount());
		assertEquals(expected.children().size(), actual.children().size());
		for (int i = 0; i < expected.children().size(); i++) {
			assertSameFormulaPlan(expected.children().get(i), actual.children().get(i), query);
		}
	}
}
