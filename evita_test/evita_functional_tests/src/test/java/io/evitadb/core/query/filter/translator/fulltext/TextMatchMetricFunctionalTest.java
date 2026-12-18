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
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.FulltextOptions;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.require.Require;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.metric.event.query.FinishedEvent;
import io.evitadb.core.metric.event.query.TextMatchClassifiedEvent;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.QueryPlanningTestSupport;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.core.query.indexSelection.IndexSelectionVisitor;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.utils.ReflectionUtils;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.ArgumentCaptor;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.DebugMode.*;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.EXPLAINED_ENTITIES;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.RANKING;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.TEXT_MATCHING;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** Exercises occurrence classification from the configuration gate to recorded query events. */
@DisplayName("Query text-match metrics")
@Tag(ENGINE)
@Tag(FULLTEXT)
@Tag(OBSERVABILITY)
@Isolated
class TextMatchMetricFunctionalTest implements EvitaTestSupport {
	/** Catalog of the query fixture. */
	static final String CATALOG = "testCatalog";
	/** Collection with searchable text and indexed references. */
	static final String ITEM = "Item";
	/** Schema with searchable text and no entities. */
	private static final String EMPTY = "EmptyItem";
	/** Referenced collection with independently searchable text. */
	private static final String TARGET = "Target";
	/** Indexed entity reference. */
	static final String LINKS = "links";
	/** Output directory of the recording. */
	@TempDir Path recordingDirectory;

	/** Classifies absent, matching, nonmatching, overlapping and negated sources. */
	@Test
	@DisplayName("Classifies own text, including overlapping sources and a pruned conjunction")
	void shouldClassifyOwnText() throws IOException {
		final TestPaths paths = createTestPaths("text-match-classes");
		try (final Evita evita = createEvita(newTestEvitaConfigurationBuilder(paths), true)) {
			assertClass(evita, search(), "none", 3);
			assertClass(evita, search(textMatches("amber ")), "matched", 2);
			assertClass(evita, search(textMatches("zirconium ")), "noMatch", 0);
			assertClass(evita, search(or(textMatches("amber "), textMatches("copper "))), "matched", 3);
			assertClass(evita, search(or(
				and(textMatches("amber "), referenceHaving(LINKS, entityPrimaryKeyInSet(999))),
				entityPrimaryKeyInSet(1)
			)), "matched", 1);
			assertClass(evita, search(or(textMatches("zirconium "), entityPrimaryKeyInSet(1))), "noMatch", 1);
			assertClass(evita, search(not(textMatches("amber "))), "none", 1);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Classifies empty collections, missed index candidates, scoped text and reference text. Next to own text, an
	 * unevaluated reference source yields `unknown` only when the own text matches nothing in the result.
	 */
	@Test
	@DisplayName("Classifies empty results, scope-specific text and unevaluated reference text")
	void shouldClassifyEmptyScopedAndReferenceResults() throws IOException {
		final TestPaths paths = createTestPaths("text-match-scopes");
		try (final Evita evita = createEvita(newTestEvitaConfigurationBuilder(paths), true)) {
			assertClass(evita, query(collection(EMPTY), filterBy(entityLocaleEquals(Locale.ENGLISH),
				textMatches("amber "))), "noMatch", 0);
			assertClass(evita, query(collection(EMPTY)), "none", 0);
			assertClass(evita, search(referenceHaving(LINKS, entityPrimaryKeyInSet(999)), textMatches("amber ")),
				"noMatch", 0);
			assertClass(evita, search(referenceHaving(LINKS, entityPrimaryKeyInSet(999))), "none", 0);
			assertClass(evita, search(scope(LIVE, ARCHIVED), inScope(LIVE, textMatches("amber ")),
				inScope(ARCHIVED, textMatches("copper "))), "matched", 3);
			assertClass(evita, search(referenceHaving(LINKS, entityHaving(textMatches("silver ")))), "unknown", 2);
			assertClass(evita, search(referenceHaving(LINKS, entityHaving(textMatches("zirconium ")))),
				"noMatch", 0);
			assertClass(evita, search(or(textMatches("amber "), referenceHaving(LINKS,
				entityHaving(textMatches("silver "))))), "matched", 2);
			assertClass(evita, search(or(textMatches("zirconium "), referenceHaving(LINKS,
				entityHaving(textMatches("silver "))))), "unknown", 2);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** The root demand enables classification alongside both user-facing text records. */
	@Test
	@DisplayName("Publishes requested text and entity telemetry alongside the classification")
	void shouldCollectClassificationAndRequestedTelemetryTogether() throws IOException {
		final TestPaths paths = createTestPaths("text-match-telemetry");
		try (final Evita evita = createEvita(newTestEvitaConfigurationBuilder(paths), true)) {
			final Query base = search(textMatches("amber "));
			final Query withTelemetry = query(base.getCollection(), base.getFilterBy(), orderBy(relevanceText()),
				require(queryTelemetry(textMatching(expandedTerms(1)), textRanking(), explainMissingPrimaryKeys(1))));
			final List<RecordedEvent> events = record(() -> evita.queryCatalog(CATALOG, session -> {
				final QueryTelemetry telemetry = session.query(withTelemetry, EntityReference.class)
					.getExtraResult(QueryTelemetry.class);
				assertNotNull(telemetry);
				assertNotNull(telemetry.getTextMatching());
				assertTrue(telemetry.getSteps().stream().flatMap(step -> step.getSteps().stream())
					.anyMatch(step -> step.getRanking() != null));
				assertNotNull(telemetry.getExplainedEntities());
				assertEquals(1, telemetry.getExplainedEntities().entities().getFirst().primaryKey());
			}));
			assertEquals(List.of("matched"), classes(events));
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** The explicit root demand collects matching, ranking and named-key telemetry alongside classification. */
	@Test
	@DisplayName("Publishes matching, ranking and named-key telemetry with one classification for explicit demand")
	void shouldClassifyQueryWithExplicitDemand() throws IOException {
		final TestPaths paths = createTestPaths("text-match-explicit-telemetry");
		try (final Evita evita = createEvita(newTestEvitaConfigurationBuilder(paths), true)) {
			final Query base = search(textMatches("amber "));
			final Query withTelemetry = query(base.getCollection(), base.getFilterBy(), orderBy(relevanceText()),
				require(queryTelemetry()));
			final TextMatchesOccurrenceDemand demand = TextMatchesOccurrenceDemand
				.of(TEXT_MATCHING, RANKING, EXPLAINED_ENTITIES).withExpandedTermsLimit(1).withExplainedPrimaryKeys(1);
			final List<RecordedEvent> events = record(() -> evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = QueryPlanningTestSupport.context(
					evita, CATALOG, session, withTelemetry, demand
				);
				final QueryTelemetry telemetry = QueryPlanner.planQuery(context).execute()
					.getExtraResult(QueryTelemetry.class);
				assertNotNull(telemetry);
				assertNotNull(telemetry.getTextMatching());
				assertTrue(telemetry.getSteps().stream().flatMap(step -> step.getSteps().stream())
					.anyMatch(step -> step.getRanking() != null));
				final EntityExplanation explained = telemetry.getExplainedEntities();
				assertNotNull(explained);
				assertEquals(1, explained.entities().size());
				assertEquals(1, explained.entities().getFirst().primaryKey());
			}));
			assertEquals(List.of("matched"), classes(events));
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Checks that prefetch really runs and classification agrees with indexed execution. */
	@Test
	@DisplayName("Classifies the same result with prefetch and with an index scan")
	void shouldClassifyBothExecutionPaths() throws IOException {
		final TestPaths paths = createTestPaths("text-match-prefetch");
		try (final Evita evita = createEvita(newTestEvitaConfigurationBuilder(paths), true)) {
			final Query base = search(
				textMatches("amber "), attributeContains("code", "a"), entityPrimaryKeyInSet(1, 2)
			);
			final Query prefetched = query(
				head(base.getCollection(), label("execution", "prefetch")), base.getFilterBy(),
				require(debug(PREFER_PREFETCHING))
			);
			final Query indexed = query(
				head(base.getCollection(), label("execution", "index")), base.getFilterBy(),
				require(debug(PREFER_INDEX_SCAN))
			);
			final List<RecordedEvent> events = record(() -> {
				runQuery(evita, prefetched, 2);
				runQuery(evita, indexed, 2);
			});
			assertEquals(
				Map.of("execution=prefetch", "yes", "execution=index", "no"),
				finished(events).stream().collect(Collectors.toMap(
					event -> event.getString("labels"), event -> event.getString("prefetched")
				))
			);
			assertEquals(List.of("matched", "matched"), classes(events));
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Exercises both verification modes and counts logical classification events. */
	@Test
	@DisplayName("Emits one classification even when multiple plans execute during verification")
	void shouldClassifyOnlyTheLogicalQuery() throws IOException {
		final TestPaths paths = createTestPaths("text-match-verification");
		try (final Evita evita = createEvita(newTestEvitaConfigurationBuilder(paths), true)) {
			final Query base = search(textMatches("copper "), referenceHaving(LINKS, entityPrimaryKeyInSet(2)),
				entityPrimaryKeyBetween(2, 3));
			final Require verification =
				require(debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES));
			final Query verified = query(base.getCollection(), base.getFilterBy(), verification);
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = spy(context(evita, session, verified));
				final QueryPlanningContext keyFree = spy(context.createVerificationSibling());
				doReturn(keyFree).when(context).createVerificationSibling();
				final IndexSelectionVisitor selection = new IndexSelectionVisitor(context);
				selection.visit(verified.getFilterBy());
				assertEquals(2, selection.getTargetIndexes().stream()
					.filter(TargetIndexes::isEligibleForSeparateQueryPlan).count());
				assertTrue(context.isAlternativeIndexVerificationRequired());
				assertTrue(context.isFormulaSharingVerificationRequired());
				assertNull(QueryPlanner.planQuery(context(evita, session, base)).getFilter().getMemoizedResult());
				assertNotNull(QueryPlanner.planQuery(context).getFilter().getMemoizedResult());
				final ArgumentCaptor<Formula> filters = ArgumentCaptor.forClass(Formula.class);
				verify(context, times(2)).analyse(filters.capture());
				final List<Formula> candidates = filters.getAllValues();
				assertNotSame(candidates.getFirst(), candidates.getLast());
				assertNotNull(candidates.getFirst().getMemoizedResult(), "computed filter for first index candidate");
				assertNotNull(candidates.getLast().getMemoizedResult(), "computed filter for second index candidate");
				// The root runs the preferred and alternative index plans, then the preferred plan against its sibling.
				verify(context, times(3)).createExecutionContext(anyBoolean(), notNull());
				verify(keyFree).createExecutionContext(anyBoolean(), notNull());
			});
			final List<RecordedEvent> events = record(() -> runQuery(evita, verified, 1));
			assertEquals(1, finished(events).size());
			assertEquals(List.of("matched"), classes(events));
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Checks inactive planning and compares result and event shape with the switch on and off. */
	@Test
	@DisplayName("Inactive planning publishes the shared empty snapshot and preserves query and metric output")
	void shouldPreserveTheOrdinaryPath() throws IOException {
		final TestPaths paths = createTestPaths("text-match-parity");
		try (final Evita evita = createEvita(newTestEvitaConfigurationBuilder(paths), true)) {
			// A single posting has a stable impact view. Multiple-record views get a new identity on each lookup.
			final Query query = search(textMatches("quartz "));
			assertFalse(TextMatchClassifiedEvent.isRecordingEnabled());
			plan(evita, query, true);
			final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(CATALOG);
			final EvitaConfiguration enabled = evita.getConfiguration();
			final EvitaConfiguration disabled = EvitaConfiguration.builder(enabled).fulltext(new FulltextOptions())
				.build();
			final List<QueryPlan> plans = new ArrayList<>(2);
			final List<RecordedEvent> events = record(() -> {
				// Reuse the same index snapshot to compare membership under both metric settings.
				ReflectionUtils.setFieldValue(catalog, "evitaConfiguration", disabled);
				try {
					plans.add(plan(evita, query, true));
				} finally {
					ReflectionUtils.setFieldValue(catalog, "evitaConfiguration", enabled);
				}
				plans.add(plan(evita, query, false));
			});
			assertArrayEquals(plans.getFirst().getPrimaryKeys(), plans.getLast().getPrimaryKeys());
			assertEquals(plans.getFirst().getTotalRecordCount(), plans.getLast().getTotalRecordCount());
			assertArrayEquals(plans.getFirst().getFilter().compute().getArray(),
					plans.getLast().getFilter().compute().getArray());
			assertEquals(List.of("matched"), classes(events));
			final List<RecordedEvent> finished = finished(events);
			assertEquals(2, finished.size());
			final RecordedEvent before = finished.getFirst();
			final RecordedEvent after = finished.getLast();
			final RecordedEvent classified = classifications(events).getFirst();
			assertFalse(classified.getEndTime().isAfter(after.getEndTime()));
			assertEquals(
				before.getFields().stream().map(it -> it.getName() + "/" + it.getTypeName()).toList(),
				after.getFields().stream().map(it -> it.getName() + "/" + it.getTypeName()).toList()
			);
			for (final String field : List.of("catalogName", "entityType", "labels", "prefetched", "scanned",
				"returned", "found", "fetched", "fetchedSizeBytes", "estimatedComplexity", "realComplexity")) {
				final Object valueBefore = before.getValue(field);
				assertEquals(valueBefore, after.getValue(field), field);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** An invalid binding fails the logical query before it can commit either event. */
	@Test
	@DisplayName("Propagates a broken formula binding before either query event is committed")
	void shouldThrowExceptionWhenClassificationEvaluationFails() throws IOException {
		final TestPaths paths = createTestPaths("text-match-failure");
		try (final Evita evita = createEvita(newTestEvitaConfigurationBuilder(paths), true)) {
			final List<RecordedEvent> events = record(() -> evita.queryCatalog(CATALOG, session -> {
				final QueryPlan plan = QueryPlanner.planQuery(context(evita, session, search(textMatches("amber "))));
				final ScopeBinding brokenBinding = new ScopeBinding(
					LIVE, List.of(new ConstantFormula(new BaseBitmap(1))), List.of()
				);
				final TextMatchesOccurrences invalid = new TextMatchesOccurrences(
					plan.getTextMatchesOccurrences().occurrences(), Map.of(0, List.of(brokenBinding)), false, Map.of()
				);
				ReflectionUtils.setFieldValue(plan, "textMatchesOccurrences", invalid);
				final GenericEvitaInternalError failure = assertThrows(GenericEvitaInternalError.class, plan::execute);
				assertTrue(failure.getMessage().contains("ConstantFormula"), failure.getMessage());
			}));
			assertTrue(classes(events).isEmpty());
			assertTrue(finished(events).isEmpty());
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Runs the session query API and checks the full filtered result size. */
	private static void runQuery(@Nonnull Evita evita, @Nonnull Query query, int found) {
		evita.queryCatalog(CATALOG, session -> {
			assertEquals(found, session.query(query, EntityReference.class).getTotalRecordCount());
		});
	}

	/** Plans and executes via a root context, verifying publication before execution. */
	@Nonnull
	private static QueryPlan plan(@Nonnull Evita evita, @Nonnull Query query, boolean inactive) {
		return evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(evita, session, query);
			final QueryPlan plan = QueryPlanner.planQuery(context);
			if (inactive) {
				assertSame(TextMatchesOccurrenceDemand.NONE, context.getTextMatchesOccurrenceDemand());
				assertSame(TextMatchesOccurrences.EMPTY, plan.getTextMatchesOccurrences());
			} else {
				assertNotSame(TextMatchesOccurrences.EMPTY, plan.getTextMatchesOccurrences());
			}
			plan.execute();
			return plan;
		});
	}

	/** Creates the real root context with the collection's indexes and cache policy. */
	@Nonnull
	static QueryPlanningContext context(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query
	) {
		final EntityCollection collection = (EntityCollection) evita.getCatalogInstanceOrThrowException(CATALOG)
			.getCollectionForEntityOrThrowException(query.getCollection().getEntityType());
		final EvitaSessionContract actualSession = Proxy.isProxyClass(session.getClass()) ?
			ReflectionUtils.getFieldValue(Proxy.getInvocationHandler(session), "evitaSession") : session;
		return collection.createQueryContext(
			new EvitaRequest(query, OffsetDateTime.now(), EntityReference.class, null), actualSession
		);
	}

	/** Creates a small catalog with overlapping term sets, two scopes and an indexed reference. */
	@Nonnull
	static Evita createEvita(@Nonnull EvitaConfiguration.Builder builder, boolean enabled) {
		final Evita evita = new Evita(builder
			.fulltext(FulltextOptions.builder().textMatchMetric(enabled).build()).build());
		evita.defineCatalog(CATALOG);
		evita.updateCatalog(CATALOG, session -> {
			for (final String type : List.of(TARGET, EMPTY, ITEM)) {
				session.defineEntitySchema(type).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
					.withAttribute("name", String.class, attr -> attr.localized().searchableInScope(LIVE, ARCHIVED))
					.updateVia(session);
			}
			session.getEntitySchemaOrThrowException(ITEM).openForWrite()
				.withAttribute("code", String.class, attr -> attr.filterable())
				.withReferenceToEntity(LINKS, TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringAndPartitioning()
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(TARGET, 1).setAttribute("name", Locale.ENGLISH, "silver"));
			session.upsertEntity(session.createNewEntity(TARGET, 2).setAttribute("name", Locale.ENGLISH, "granite"));
			final List<String> names = List.of("amber copper quartz", "amber", "copper", "copper");
			for (int pk = 1; pk <= names.size(); pk++) {
				final EntityBuilder item = session.createNewEntity(ITEM, pk)
					.setScope(pk == 4 ? ARCHIVED : LIVE)
					.setAttribute("name", Locale.ENGLISH, names.get(pk - 1))
					.setAttribute("code", "sample");
				if (pk != 4) {
					item.setReference(LINKS, pk <= 2 ? 1 : 2);
				}
				session.upsertEntity(item);
			}
		});
		return evita;
	}

	/** Queries the item collection in English. */
	@Nonnull
	static Query search(@Nonnull FilterConstraint... filters) {
		final List<FilterConstraint> children = new ArrayList<>(filters.length + 1);
		children.add(entityLocaleEquals(Locale.ENGLISH));
		children.addAll(List.of(filters));
		return query(collection(ITEM), filterBy(children.toArray(FilterConstraint[]::new)));
	}

	/** Runs a single logical query with a subscriber and verifies its recorded classification. */
	private void assertClass(@Nonnull Evita evita, @Nonnull Query query, @Nonnull String expected, int found)
		throws IOException {
		assertEquals(List.of(expected), classes(record(() -> runQuery(evita, query, found))), query::toString);
	}

	/** Collects the two query events from a bounded recording. */
	@Nonnull
	private List<RecordedEvent> record(@Nonnull Runnable queries) throws IOException {
		final Path recordingFile = this.recordingDirectory.resolve("query.jfr");
		try (final Recording recording = new Recording()) {
			recording.enable(TextMatchClassifiedEvent.class);
			recording.enable(FinishedEvent.class);
			recording.start();
			queries.run();
			recording.stop();
			recording.dump(recordingFile);
			return RecordingFile.readAllEvents(recordingFile);
		}
	}

	/** Extracts the new metric's label from committed events. */
	@Nonnull
	private static List<String> classes(@Nonnull List<RecordedEvent> events) {
		return classifications(events).stream().map(it -> it.getString("textMatch")).toList();
	}

	/** Extracts committed classifications with their recording metadata. */
	@Nonnull
	private static List<RecordedEvent> classifications(@Nonnull List<RecordedEvent> events) {
		return events.stream().filter(it -> it.getEventType().getName().equals("io.evitadb.query.TextMatchClassified"))
			.toList();
	}

	/** Extracts the existing finished events for this catalog. */
	@Nonnull
	private static List<RecordedEvent> finished(@Nonnull List<RecordedEvent> events) {
		return events.stream().filter(it -> it.getEventType().getName().equals("io.evitadb.query.Finished"))
			.filter(it -> CATALOG.equals(it.getString("catalogName"))).toList();
	}
}
