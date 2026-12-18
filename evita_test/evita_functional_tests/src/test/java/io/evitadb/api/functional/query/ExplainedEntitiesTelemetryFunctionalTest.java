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
import io.evitadb.api.configuration.CacheOptions;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.require.PriceType;
import io.evitadb.api.query.require.QueryTelemetryExplainMissingPrimaryKeys;
import io.evitadb.api.query.require.QueryTelemetryRequireConstraint;
import io.evitadb.api.query.require.Require;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.annotation.Entity;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.AttributeHistogram;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExcludingConstraint;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExplainedEntity;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.core.cache.FormulaCacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.QueryPlanningTestSupport;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.indexSelection.IndexSelectionVisitor;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.fulltext.RankingCollector;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.Index;
import io.evitadb.index.IndexActivity;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.QueryUtils.findRequire;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.query.require.DebugMode.PREFER_INDEX_SCAN;
import static io.evitadb.api.query.require.DebugMode.PREFER_PREFETCHING;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.QueryPriceMode.WITHOUT_TAX;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState.*;
import static io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents.REFERENCED_ENTITY;
import static io.evitadb.core.query.QueryPlanningTestSupport.*;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.NONE;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.EXPLAINED_ENTITIES;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.TEXT_MATCHING;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.utils.ReflectionUtils.setFieldValue;
import static io.evitadb.utils.ArrayUtils.EMPTY_INT_ARRAY;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises named-key explanations over real global, reduced and prefetch paths. */
@ExtendWith(EvitaParameterResolver.class)
@DisplayName("Explained entities telemetry")
@Tag(ENGINE)
@Tag(QUERY)
class ExplainedEntitiesTelemetryFunctionalTest {
	/** Catalog of the test datasets. */
	private static final String CATALOG = "testCatalog";
	/** Shared searchable fixture. */
	private static final String SHARED_DATA = "explainedEntitiesSearch";
	/** Fixture with a partitioned hierarchical reference and filterable availability. */
	private static final String HIERARCHY_DATA = "explainedEntitiesHierarchy";
	/** Fixture with localized and priced entities for derived filtering. */
	private static final String DERIVED_DATA = "explainedEntitiesDerived";
	/** Two searchable products with numeric sizes and globally unique codes. */
	private static final String PUBLIC_QUERY_DATA = "explainedEntitiesPublicQuery";
	/** Currency of the derived request and its selling prices. */
	private static final Currency EUR = Currency.getInstance("EUR");
	/** Selling price list of the derived request. */
	private static final String PRICE_LIST = "basic";
	/** Collection queried through the hierarchy. */
	private static final String PRODUCT = "Product";
	/** Collection containing the hierarchy nodes. */
	private static final String CATEGORY = "Category";
	/** Reference joining products to their categories. */
	private static final String CATEGORY_REFERENCE = "category";
	/** Attribute used to distinguish filter and hierarchy failures. */
	private static final String AVAILABLE = "available";

	/** Creates the shared searchable dataset in both scopes. */
	@DataSet(SHARED_DATA)
	void createSearchDataSet(@Nonnull Evita evita) {
		QueryPlanningTestSupport.createDataSet(evita, CATALOG);
	}

	/** Creates two materialized partitions with a small branch and a larger branch. */
	@DataSet(HIERARCHY_DATA)
	void createHierarchyDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey().withHierarchy().updateVia(session);
			session.defineEntitySchema(PRODUCT).withoutGeneratedPrimaryKey()
				.withAttribute(AVAILABLE, Boolean.class, attr -> attr.filterable())
				.withReferenceToEntity(CATEGORY_REFERENCE, CATEGORY, Cardinality.EXACTLY_ONE,
					ref -> ref.indexedForFilteringAndPartitioning().indexedWithComponents(REFERENCED_ENTITY))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(CATEGORY, 1));
			session.upsertEntity(session.createNewEntity(CATEGORY, 2).setParent(1));
			session.upsertEntity(session.createNewEntity(CATEGORY, 3));
			for (int key = 1; key <= 24; key++) {
				session.upsertEntity(session.createNewEntity(PRODUCT, key)
					.setAttribute(AVAILABLE, key != 2)
					.setReference(CATEGORY_REFERENCE, key <= 2 ? 2 : 3));
			}
		});
	}

	/** Creates entities that distinguish locale, tax mode, and scope admission in a derived filter. */
	@DataSet(DERIVED_DATA)
	void createDerivedDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(PRODUCT).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized().filterable())
				.withPriceInCurrencyIndexedInScope(2, new Currency[]{EUR}, LIVE)
				.updateVia(session);
			for (int key = 1; key <= 4; key++) {
				final BigDecimal net = BigDecimal.valueOf(key == 3 ? 8L : 10L);
				session.upsertEntity(session.createNewEntity(PRODUCT, key)
					.setScope(key == 4 ? ARCHIVED : LIVE)
					.setAttribute("name", Locale.ENGLISH, key == 2 ? "jade" : "amber")
					.setPrice(key, PRICE_LIST, EUR, net, BigDecimal.valueOf(25L),
						net.multiply(new BigDecimal("1.25")), true));
			}
		});
	}

	/** Creates two products that match the text filter and produce a size histogram. */
	@DataSet(PUBLIC_QUERY_DATA)
	void createPublicQueryDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withAttribute("code", String.class, attr -> attr.uniqueGlobally())
				.updateVia(session);
			session.defineEntitySchema(PRODUCT).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withGlobalAttribute("code")
				.withAttribute("name", String.class, attr -> attr.localized().searchable())
				.withAttribute("size", Integer.class, attr -> attr.filterable())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(PRODUCT, 1)
				.setAttribute("code", "p1").setAttribute("name", Locale.ENGLISH, "amber").setAttribute("size", 10));
			session.upsertEntity(session.createNewEntity(PRODUCT, 2)
				.setAttribute("code", "p2").setAttribute("name", Locale.ENGLISH, "amber green")
				.setAttribute("size", 20));
		});
	}

	/** Checks the evidence attached to failed predicates. */
	@Nested
	@DisplayName("Filter exclusions")
	class FilterExclusions {

		/** A failing predicate is rendered with its EvitaQL text and path from the root. */
		@Test
		@UseDataSet(HIERARCHY_DATA)
		@DisplayName("Names the availability constraint that excluded the entity")
		void shouldExplainAttributeExclusion(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint constraint = attributeEquals(AVAILABLE, true);
				final Query query = search(PRODUCT, filterBy(constraint));
				assertEquals(
					new ExplainedEntity(2, EXCLUDED_BY_FILTER, LIVE, null, List.of(
						new ExcludingConstraint("filterBy › attributeEquals", "attributeEquals('available',true)")
					), null, List.of(), List.of(), List.of()),
					explanation(execute(evita, session, query, 2)).entities().getFirst()
				);
			});
		}

		/** Outside the selected partition, a matching availability predicate must escape blame. */
		@Test
		@UseDataSet(HIERARCHY_DATA)
		@DisplayName("Names the hierarchy constraint when the executed plan used a reduced hierarchy index")
		void shouldExplainHierarchyExclusionUsingGlobalIndexes(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint hierarchy = hierarchyWithin(CATEGORY_REFERENCE, entityPrimaryKeyInSet(1));
				final Query query = search(PRODUCT, filterBy(hierarchy, attributeEquals(AVAILABLE, true)));
				final QueryPlan plan = QueryPlanner.planQuery(context(evita, CATALOG, session, query, demand(1, 2, 3)));
				assertTrue(plan.getDescription().contains("REFERENCED_ENTITY composed of 2 indexes"),
					plan::getDescription);
				final EvitaResponse<?> response = plan.execute();
				assertArrayEquals(new int[]{1}, response.getPrimaryKeys());
				assertEquals(List.of(
					new ExplainedEntity(1, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(2, EXCLUDED_BY_FILTER, LIVE, null, List.of(
						new ExcludingConstraint("filterBy › attributeEquals", "attributeEquals('available',true)")
					), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(3, EXCLUDED_BY_FILTER, LIVE, null, List.of(
						new ExcludingConstraint("filterBy › hierarchyWithin", hierarchy.toString())
					), null, List.of(), List.of(), List.of())
				), explanation(response).entities());
			});
		}

		/** A disjunction reports both branches, and a negation names its matching argument. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Reports every failing disjunction branch and the matching argument of a failed negation")
		void shouldExplainDisjunctionAndNegation(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint first = attributeEquals("size", 20);
				final FilterConstraint repeated = or(first, first);
				final FilterConstraint matched = and(attributeEquals("size", 10), entityPrimaryKeyInSet(1));
				final Query query = search(TARGET, filterBy(and(userFilter(repeated), not(matched))));
				assertEquals(List.of(
					new ExcludingConstraint("filterBy › and › userFilter › or › attributeEquals[0]", first.toString()),
					new ExcludingConstraint("filterBy › and › userFilter › or › attributeEquals[1]", first.toString()),
					new ExcludingConstraint("filterBy › and › not › and", matched.toString())
				), explanation(execute(evita, session, query, 1)).entities().getFirst().excludedBy());
			});
		}

		/** The scope container restricts only its own scope and is reported as a single predicate. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Reports a scoped predicate without blaming it for a match in the other scope")
		void shouldExplainScopedContainers(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint scoped = inScope(LIVE, attributeEquals("size", -1));
				final Query query = search(TARGET, filterBy(scope(LIVE, ARCHIVED), scoped));
				assertEquals(List.of(
					new ExplainedEntity(1, EXCLUDED_BY_FILTER, LIVE, null, List.of(
						new ExcludingConstraint("filterBy › inScope", scoped.toString())
					), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(101, ON_PAGE, ARCHIVED, 1, List.of(), null, List.of(), List.of(), List.of())
				), explanation(execute(evita, session, query, 101, 1)).entities());
			});
		}

		/** Target primary keys inside a self-traversing reference remain outside the owner key walk. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Names the owner-side reference constraint as a whole")
		void shouldExplainReferenceHavingAsLeaf(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint reference = referenceHaving(LINKED, entityPrimaryKeyInSet(1));
				final Query query = search(OWNER, filterBy(reference));
				assertEquals(List.of(new ExcludingConstraint("filterBy › referenceHaving", reference.toString())),
					explanation(execute(evita, session, query, 2)).entities().getFirst().excludedBy());
			});
		}
	}

	/** Checks existence and position independently of filter exclusions. */
	@Nested
	@DisplayName("Existence and placement")
	class ExistenceAndPlacement {

		/** An archived entity exists outside a live query and is distinguished from a missing key. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Distinguishes an archived entity from a key absent in every scope")
		void shouldExplainUnavailableScopesAndKeys(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(OWNER, filterBy(scope(LIVE)));
				assertEquals(List.of(
					new ExplainedEntity(
						4, NOT_IN_SCOPE, ARCHIVED, null, List.of(), null, List.of(), List.of(), List.of()
					),
					new ExplainedEntity(
						999, PRIMARY_KEY_ABSENT, null, null, List.of(), null, List.of(), List.of(), List.of()
					)
				), explanation(execute(evita, session, query, 999, 4, 4)).entities());
			});
		}

		/** A live entity is outside a query of the archived scope, which holds no entity of the type. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Reports a live entity outside a query of an empty archived scope")
		void shouldExplainLiveEntityOutsideArchivedOnlyQuery(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query emptyScope = search(GROUP, filterBy(scope(ARCHIVED)));
				assertEquals(new ExplainedEntity(1, NOT_IN_SCOPE, LIVE, null, List.of(), null, List.of(), List.of(),
				List.of()),
					explanation(execute(evita, session, emptyScope, 1)).entities().getFirst());
			});
		}

		/** An entity with only English values is missing from a French query before leaf diagnosis. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Reports an existing entity with no values in the query locale")
		void shouldExplainMissingLocaleValues(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(OWNER, filterBy(entityLocaleEquals(Locale.FRENCH)));
				assertEquals(new ExplainedEntity(
					1, NO_VALUES_IN_LOCALE, LIVE, null, List.of(), null, List.of(), List.of(), List.of()),
					explanation(execute(evita, session, query, 1)).entities().getFirst());
			});
		}

		/** The request locale restricts nothing under a disjunction, a negation or another scope's container. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Places a matched entity whose locale values the filter did not require")
		void shouldPlaceMatchedEntityWhenLocaleDoesNotRestrictResult(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint french = entityLocaleEquals(Locale.FRENCH);
				assertAll(
					() -> {
						final EvitaResponse<?> disjunction = execute(evita, session,
							search(OWNER, filterBy(or(french, entityPrimaryKeyInSet(1)))), 1);
						assertArrayEquals(new int[]{1}, disjunction.getPrimaryKeys());
						assertEquals(new ExplainedEntity(1, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(),
						List.of()),
							explanation(disjunction).entities().getFirst());
					},
					() -> {
						final EvitaResponse<?> negation = execute(evita, session,
							search(OWNER, filterBy(not(french))), 1);
						assertArrayEquals(new int[]{1, 2, 3}, negation.getPrimaryKeys());
						assertEquals(new ExplainedEntity(1, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(),
						List.of()),
							explanation(negation).entities().getFirst());
					},
					() -> {
						final EvitaResponse<?> otherScope = execute(evita, session,
							search(OWNER, filterBy(scope(LIVE, ARCHIVED), inScope(LIVE, french))), 4);
						assertArrayEquals(new int[]{4}, otherScope.getPrimaryKeys());
						assertEquals(new ExplainedEntity(
							4, ON_PAGE, ARCHIVED, 1, List.of(), null, List.of(), List.of(), List.of()),
							explanation(otherScope).entities().getFirst());
					}
				);
			});
		}

		/** Positions advance with the response offset and matching keys outside the page stay unranked. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Reports one-based positions across two pages and matching keys outside each page")
		void shouldExplainPositionsAcrossPages(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				for (int pageNumber = 1; pageNumber <= 2; pageNumber++) {
					final Query query = search(TARGET, null, page(pageNumber, 3));
					final EvitaResponse<?> response = execute(evita, session, query, 1, 2, 3, 4, 5, 6);
					final PaginatedList<?> page = assertInstanceOf(PaginatedList.class, response.getRecordPage());
					final EntityExplanation explanation = explanation(response);
					final int[] pageKeys = response.getPrimaryKeys();
					assertEquals(3, pageKeys.length);
					for (int i = 0; i < pageKeys.length; i++) {
						assertEquals(
							new ExplainedEntity(pageKeys[i], ON_PAGE, LIVE, page.getFirstPageItemNumber() + i + 1,
								List.of(), null, List.of(), List.of(), List.of()),
							explanation.entities().get(pageKeys[i] - 1)
						);
					}
					final int offPageKey = pageNumber == 1 ? 4 : 1;
					assertEquals(new ExplainedEntity(
						offPageKey, IN_RESULT_OFF_PAGE, LIVE, null, List.of(), null, List.of(), List.of(), List.of()),
						explanation.entities().get(offPageKey - 1));
				}
			});
		}

		/** The fallback page starts at the offset the response used. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Uses the returned page offset when a requested page is out of range")
		void shouldUseActualOffsetForOutOfRangePage(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<?> response = execute(evita, session, search(TARGET, null, page(99, 3)), 1);
				assertArrayEquals(new int[]{1, 2, 3}, response.getPrimaryKeys());
				assertEquals(1, explanation(response).entities().getFirst().position());
			});
		}
	}

	/** Checks the guarded execution path and its interaction with the main plan. */
	@Nested
	@Tag(FULLTEXT)
	@DisplayName("Diagnostic execution")
	class DiagnosticExecution implements EvitaTestSupport {

		/** The unprefetched diagnostic filter still tests entities outside the prefetch set. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Produces the same explanation when the executed plan filters prefetched bodies")
		void shouldPreserveExplanationWhenPrefetching(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint primaryKeys = entityPrimaryKeyInSet(1, 2);
				final FilterConstraint size = attributeGreaterThan("size", 10);
				final FilterBy filter = filterBy(primaryKeys, size);
				final EvitaResponse<?> indexed =
					execute(evita, session, search(TARGET, filter, debug(PREFER_INDEX_SCAN)), 1, 2, 3);
				final EvitaResponse<?> prefetched =
					execute(evita, session, search(TARGET, filter, debug(PREFER_PREFETCHING)), 1, 2, 3);
				assertEquals(0L, telemetry(indexed).getMetric(StepMetric.PREFETCHED).orElseThrow());
				assertEquals(1L, telemetry(prefetched).getMetric(StepMetric.PREFETCHED).orElseThrow());
				assertEquals(explanation(indexed), explanation(prefetched));
				assertEquals(List.of(
					new ExplainedEntity(1, EXCLUDED_BY_FILTER, LIVE, null, List.of(
						new ExcludingConstraint("filterBy › attributeGreaterThan", size.toString())
					), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(2, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(3, EXCLUDED_BY_FILTER, LIVE, null, List.of(
						new ExcludingConstraint("filterBy › entityPrimaryKeyInSet", primaryKeys.toString())
					), null, List.of(), List.of(), List.of())
				), explanation(prefetched).entities());
			});
		}

		/** Alternative verification runs first and leaves the one live root record and tree untouched. */
		@Test
		@UseDataSet(HIERARCHY_DATA)
		@DisplayName("Adds one record and no telemetry steps after verifying alternative indexes")
		void shouldWriteOnlyAfterVerifiedExecution(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(PRODUCT,
					filterBy(hierarchyWithin(CATEGORY_REFERENCE, entityPrimaryKeyInSet(1))),
					debug(VERIFY_ALTERNATIVE_INDEX_RESULTS));
				final QueryPlanningContext baseline = context(evita, CATALOG, session, query, null);
				final QueryPlanningContext diagnostic = context(evita, CATALOG, session, query, demand(1, 3));
				final QueryPlan baselinePlan = QueryPlanner.planQuery(baseline);
				final QueryPlan diagnosticPlan = QueryPlanner.planQuery(diagnostic);
				assertNull(diagnostic.getTelemetryRoot().getExplainedEntities());
				assertEquals(0, phases(diagnostic.getTelemetryRoot()).stream()
					.filter(phase -> phase == QueryPhase.EXECUTION).count());
				assertEquals(2, phases(diagnostic.getTelemetryRoot()).stream()
					.filter(phase -> phase == QueryPhase.PLANNING_FILTER_ALTERNATIVE).count());

				final EvitaResponse<?> ordinary = baselinePlan.execute();
				final EvitaResponse<?> explained = diagnosticPlan.execute();
				assertArrayEquals(ordinary.getPrimaryKeys(), explained.getPrimaryKeys());
				assertEquals(ordinary.getTotalRecordCount(), explained.getTotalRecordCount());
				assertArrayEquals(baselinePlan.getFilter().compute().getArray(),
					diagnosticPlan.getFilter().compute().getArray());
				assertEquals(phases(telemetry(ordinary)), phases(telemetry(explained)));
				assertEquals(1, phases(telemetry(explained)).stream().filter(phase -> phase == QueryPhase.EXECUTION)
					.count());
				assertEquals(2, explanation(explained).entities().size());
				assertEquals(1L, telemetry(explained).toString().lines()
					.filter(line -> line.contains("· explainedEntities:")).count());
			});
		}

		/** An ordinary engine derivation retains scope admission, locale, tax mode and telemetry presence. */
		@Test
		@UseDataSet(DERIVED_DATA)
		@DisplayName("Explains a derived request using its admitted scopes, inherited locale and tax mode")
		void shouldExplainDerivedScopeLocaleAndPriceMode(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint name = attributeEquals("name", "amber");
				final FilterConstraint price = priceBetween(BigDecimal.valueOf(9L), BigDecimal.valueOf(11L));
				final FilterConstraint currency = priceInCurrency(EUR);
				final FilterConstraint priceList = priceInPriceLists(PRICE_LIST);
				final EvitaRequest source = new EvitaRequest(
					query(collection(PRODUCT),
						filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), currency, priceList),
						require(entityFetch(), priceType(WITHOUT_TAX), queryTelemetry())),
					OffsetDateTime.now(), SealedEntity.class, null
				);
				assertNotNull(source.getEntityRequirement());
				assertTrue(source.isQueryTelemetryRequested());
				final FilterBy filter = filterBy(
					inScope(ARCHIVED, entityPrimaryKeyInSet(4)), name, currency, priceList, price
				);
				final EvitaRequest derived = source.deriveCopyWith(
					PRODUCT, filter, null, null, Set.of(LIVE), Set.of(LIVE, ARCHIVED)
				);
				assertEquals(Set.of(LIVE), derived.getScopes());
				assertEquals(Set.of(LIVE, ARCHIVED), derived.getRequestedScopes());
				assertEquals(Locale.ENGLISH, derived.getLocale());
				assertEquals(WITHOUT_TAX, derived.getQueryPriceMode());
				assertNull(findRequire(derived.getQuery(), PriceType.class));
				assertTrue(derived.isQueryTelemetryRequested());

				final QueryPlanningContext context = context(evita, CATALOG, session, derived, demand(1, 2, 3, 4));
				final EvitaResponse<?> response = QueryPlanner.planQuery(context).execute();
				assertArrayEquals(new int[]{1}, response.getPrimaryKeys());
				assertEquals(List.of(
					new ExplainedEntity(1, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(2, EXCLUDED_BY_FILTER, LIVE, null, List.of(
						new ExcludingConstraint("filterBy › attributeEquals", name.toString())
					), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(3, EXCLUDED_BY_FILTER, LIVE, null, List.of(
						new ExcludingConstraint("filterBy › priceBetween", price.toString())
					), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(
						4, NOT_IN_SCOPE, ARCHIVED, null, List.of(), null, List.of(), List.of(), List.of()
					)
				), explanation(response).entities());
			});
		}

		/** A query with plain telemetry resolves no demand, publishes no occurrences and attaches no record. */
		@Test
		@UseDataSet(HIERARCHY_DATA)
		@DisplayName("Leaves the ordinary demand and telemetry free of explanation state")
		void shouldSkipUnrequestedEntityDiagnostics(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(PRODUCT, filterBy(attributeEquals(AVAILABLE, true)));
				final QueryPlanningContext ordinary = context(evita, CATALOG, session, query, null);
				assertSame(NONE, ordinary.getTextMatchesOccurrenceDemand());

				final QueryPlan plan = QueryPlanner.planQuery(ordinary);
				final QueryTelemetry telemetry = telemetry(plan.execute());
				assertNull(telemetry.getExplainedEntities());
				assertSame(TextMatchesOccurrences.EMPTY, plan.getTextMatchesOccurrences());
			});
		}

		/** The diagnostic filter prepares an unread text leaf without modifying either root memo. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Keeps the main formula and evidence memos unchanged when diagnostics evaluate a skipped leaf")
		@Tag(FULLTEXT)
		void shouldIsolateEntityDiagnosticPreparation(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint text = textMatches("amber ", inAttribute("name"));
				final Query query = search(TARGET,
					filterBy(entityLocaleEquals(Locale.ENGLISH), attributeEquals("size", -1), text));
				final QueryPlanningContext baseline = context(
					evita, CATALOG, session, query, TextMatchesOccurrenceDemand.of(TEXT_MATCHING)
				);
				final QueryPlan baselinePlan = QueryPlanner.planQuery(baseline);
				final Formula unusedPreparation = preparation(baseline);
				final EvitaResponse<?> baselineResponse = baselinePlan.execute();
				assertNull(unusedPreparation.getMemoizedResult());

				final QueryPlanningContext diagnostic = context(
					evita, CATALOG, session, query,
					TextMatchesOccurrenceDemand.of(TEXT_MATCHING, EXPLAINED_ENTITIES).withExplainedPrimaryKeys(1, 2)
				);
				final QueryPlan diagnosticPlan = QueryPlanner.planQuery(diagnostic);
				final Formula prepared = preparation(diagnostic);
				final Map<?, ?> formulas = Map.copyOf(field(diagnostic, "internalCache"));
				final Map<?, FulltextPreparationEvidence> evidence =
					Map.copyOf(field(diagnostic, "fulltextPreparationEvidence"));
				final List<?> evidenceBefore = evidence.values().stream()
					.map(this::evidenceContents)
					.toList();
				final Map<?, ?> baselineFormulas = field(baseline, "internalCache");
				final Map<?, ?> baselineEvidence = field(baseline, "fulltextPreparationEvidence");
				assertEquals(baselineFormulas.keySet(), formulas.keySet());
				assertEquals(baselineEvidence.keySet(), evidence.keySet());
				assertFalse(evidence.isEmpty());
				assertNull(prepared.getMemoizedResult());

				final EvitaResponse<?> response = diagnosticPlan.execute();
				assertSame(prepared, preparation(diagnostic));
				assertNull(prepared.getMemoizedResult());
				assertEquals(formulas, field(diagnostic, "internalCache"));
				assertEquals(evidence, field(diagnostic, "fulltextPreparationEvidence"));
				assertEquals(evidenceBefore, evidence.values().stream().map(this::evidenceContents).toList());
				assertEquals(telemetry(baselineResponse).getTextMatching(), telemetry(response).getTextMatching());
				assertArrayEquals(baselineResponse.getPrimaryKeys(), response.getPrimaryKeys());
				assertEquals(baselineResponse.getTotalRecordCount(), response.getTotalRecordCount());
				assertArrayEquals(baselinePlan.getFilter().compute().getArray(),
					diagnosticPlan.getFilter().compute().getArray());
				assertEquals(List.of(
					new ExcludingConstraint("filterBy › attributeEquals", "attributeEquals('size',-1)"),
					new ExcludingConstraint("filterBy › textMatches", text.toString())
				), explanation(response).entities().getLast().excludedBy());
			});
		}

		/** Snapshots every evidence field, including the immutable collections and nullable reason and groups. */
		@Nonnull
		private List<?> evidenceContents(@Nonnull FulltextPreparationEvidence evidence) {
			return Arrays.asList(
				evidence.isFilled(), evidence.emptyReason(), evidence.groups(), evidence.places(), evidence.words(),
				evidence.originalWordByCompactedIndex()
			);
		}

		/** The diagnostic filter's capability guard runs before the plan builder can drain any holders. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Leaves the diagnostic capability accumulator empty before building a plan")
		void shouldSkipDiagnosticCapabilityResolutionBeforePlanBuild(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterBy filter = filterBy(attributeEquals("size", 10));
				final QueryPlanningContext ordinary =
					context(evita, CATALOG, session, search(TARGET, filter), demand(1));
				final QueryPlanningContext diagnostic = diagnosticContextOf(ordinary);
				final TargetIndexes<? extends Index<?>> global =
					new IndexSelectionVisitor(ordinary).getTargetIndexes().getFirst();
				ordinaryVisitor(ordinary, global).visit(filter);
				final List<?> requestedCapabilities = field(ordinary, "requestedCapabilities");
				assertNotNull(requestedCapabilities);
				assertFalse(requestedCapabilities.isEmpty());

				final FilterByVisitor visitor = ordinaryVisitor(diagnostic, global);
				visitor.visit(filter);
				assertNotNull(visitor.getFormula());
				assertNull(field(diagnostic, "requestedCapabilities"));
			});
		}

		/** A nested target's cache, index and capability counts change by the same amount with diagnostics. */
		@Test
		@DisplayName("Keeps nested target cache, index activity and capability counts equal to the baseline")
		void shouldLeaveNestedEntityDiagnosticStatisticsUnchanged() {
			final TestPaths paths = createTestPaths("explainedEntitiesStatistics");
			try (final Evita evita = newNestedQueryCacheEngine(paths)) {
				publishNestedQueryData(evita);
				evita.queryCatalog(CATALOG, session -> {
					final FilterConstraint constraint = nestedQueryCacheFilter();
					final Query query = search(
						OWNER, filterBy(entityPrimaryKeyBetween(1, 3), constraint), debug(PREFER_INDEX_SCAN)
					);
					final QueryPlanningContext baseline = context(evita, CATALOG, session, query, null);
					final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(CATALOG);
					final EntityCollection target =
						(EntityCollection) catalog.getCollectionForEntityOrThrowException(TARGET);
					final IndexActivity activity = baseline.getGlobalEntityIndexIfExists(TARGET, LIVE).orElseThrow()
						.getActivity();
					assertNotNull(activity);
					final FormulaCacheSupervisor cache = assertInstanceOf(
						FormulaCacheSupervisor.class, field(target, "cacheSupervisor")
					);
					assertTrue(baseline.isFormulaCacheEnabled());
					// Use a warm cache for both executions. A cached parent can skip lookups by its children.
					QueryPlanner.planQuery(context(evita, CATALOG, session, query, null)).execute();
					final long indexBefore = activity.getQueryCount();
					final long capabilityBefore = sizeCapabilityRequests(target);
					final FormulaCacheSupervisor.Statistics cacheBefore = cache.getStatistics();
					final EvitaResponse<?> baselineResponse = QueryPlanner.planQuery(baseline).execute();
					assertArrayEquals(new int[]{1, 2}, baselineResponse.getPrimaryKeys());
					final long indexAfterBaseline = activity.getQueryCount();
					final long capabilityAfterBaseline = sizeCapabilityRequests(target);
					final FormulaCacheSupervisor.Statistics cacheAfterBaseline = cache.getStatistics();
					assertTrue(indexAfterBaseline > indexBefore);
					assertTrue(capabilityAfterBaseline > capabilityBefore);
					assertTrue(cacheAfterBaseline.hits() > cacheBefore.hits());

					final QueryPlanningContext diagnostic = context(evita, CATALOG, session, query, demand(1, 3));
					final QueryPlan diagnosticPlan = QueryPlanner.planQuery(diagnostic);
					assertTrue(diagnostic.getTextMatchesOccurrenceDemand().needsPreparationEvidence());
					assertNull(field(diagnostic, "orderingOccurrenceEnumeration"));
					assertSame(TextMatchesOccurrences.EMPTY, diagnosticPlan.getTextMatchesOccurrences());
					final EvitaResponse<?> response = diagnosticPlan.execute();
					assertArrayEquals(baselineResponse.getPrimaryKeys(), response.getPrimaryKeys());
					assertEquals(List.of(
						new ExcludingConstraint("filterBy › referenceHaving", constraint.toString())
					), explanation(response).entities().getLast().excludedBy());
					assertEquals(indexAfterBaseline - indexBefore, activity.getQueryCount() - indexAfterBaseline);
					assertEquals(capabilityAfterBaseline - capabilityBefore,
						sizeCapabilityRequests(target) - capabilityAfterBaseline);
					final FormulaCacheSupervisor.Statistics cacheAfterDiagnostics = cache.getStatistics();
					assertEquals(cacheAfterBaseline.hits() - cacheBefore.hits(),
						cacheAfterDiagnostics.hits() - cacheAfterBaseline.hits());
					assertEquals(cacheAfterBaseline.misses() - cacheBefore.misses(),
						cacheAfterDiagnostics.misses() - cacheAfterBaseline.misses());
					assertEquals(cacheAfterBaseline.admissions() - cacheBefore.admissions(),
						cacheAfterDiagnostics.admissions() - cacheAfterBaseline.admissions());
				});
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/** A named-key diagnostic must leave the same cache activity on its first execution. */
		@Test
		@DisplayName("Keeps nested target cache hits, misses and admissions equal on independently cold reads")
		void shouldLeaveColdNestedEntityDiagnosticCacheStatisticsUnchanged() {
			final Query query = search(
				OWNER, filterBy(entityPrimaryKeyBetween(1, 3), nestedQueryCacheFilter()), debug(PREFER_INDEX_SCAN)
			);
			final FormulaCacheSupervisor.Statistics ordinary = executeWithColdCache(query, null);
			final FormulaCacheSupervisor.Statistics diagnostic = executeWithColdCache(query, demand(1, 3));
			assertTrue(ordinary.misses() > 0);
			assertTrue(ordinary.admissions() > 0);
			assertEquals(ordinary.hits(), diagnostic.hits());
			assertEquals(ordinary.misses(), diagnostic.misses());
			assertEquals(ordinary.admissions(), diagnostic.admissions());
		}

		/** Reads the nested query once on a newly published catalog with an empty engine cache. */
		@Nonnull
		private FormulaCacheSupervisor.Statistics executeWithColdCache(
			@Nonnull Query query, @Nullable TextMatchesOccurrenceDemand diagnosticDemand
		) {
			final TestPaths paths = createTestPaths("explainedEntitiesColdCache");
			try (final Evita evita = newNestedQueryCacheEngine(paths)) {
				publishNestedQueryData(evita);
				final FormulaCacheSupervisor cache = assertInstanceOf(
					FormulaCacheSupervisor.class, field(evita, "cacheSupervisor")
				);
				final FormulaCacheSupervisor.Statistics before = cache.getStatistics();
				assertEquals(0, before.entries());
				assertEquals(0, before.hits());
				assertEquals(0, before.misses());
				assertEquals(0, before.admissions());
				evita.queryCatalog(CATALOG, session -> {
					final QueryPlanningContext context = context(evita, CATALOG, session, query, diagnosticDemand);
					assertTrue(context.isFormulaCacheEnabled());
					final EvitaResponse<?> response = QueryPlanner.planQuery(context).execute();
					assertArrayEquals(new int[]{1, 2}, response.getPrimaryKeys());
				});
				return cache.getStatistics();
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/** Opens an engine with the same cache options for the warm and cold comparisons. */
		@Nonnull
		private Evita newNestedQueryCacheEngine(@Nonnull TestPaths paths) {
			return new Evita(newTestEvitaConfigurationBuilder(paths)
				.cache(CacheOptions.builder()
					.enabled(true).minimalComplexityThreshold(1).dropEntriesAfterSecondsOfInactivity(0)
					.cacheSizeInBytes(1_000_000L).build())
				.build());
		}

		/** Publishes the fixture without running a cacheable read. */
		private void publishNestedQueryData(@Nonnull Evita evita) {
			evita.defineCatalog(CATALOG);
			QueryPlanningTestSupport.createDataSet(evita, CATALOG);
			evita.updateCatalog(CATALOG, EvitaSessionContract::goLiveAndClose);
		}

		/** Selects owners through the target's size index in both comparisons. */
		@Nonnull
		private FilterConstraint nestedQueryCacheFilter() {
			return referenceHaving(LABELS, entityHaving(or(attributeEquals("size", 10), attributeEquals("size", 30))));
		}

		/** Reads the target size attribute's counters from the actual schema usage registry. */
		private long sizeCapabilityRequests(@Nonnull EntityCollection target) {
			return target.getUsageRegistry().listUsages().stream()
				.filter(entry -> entry.key().elementName().equals("size"))
				.mapToLong(entry -> entry.usage().getRequestedCount())
				.sum();
		}

		/** A broken diagnostic input fails the query that requested it. */
		@Test
		@Tag(FULLTEXT)
		@UseDataSet(SHARED_DATA)
		@DisplayName("Fails the query if the requested explanation cannot be produced")
		void shouldPropagateEntityExplanationFailure(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(TARGET, null, page(1, 3));
				final QueryPlanningContext context = context(
					evita, CATALOG, session, query, TextMatchesOccurrenceDemand.of(EXPLAINED_ENTITIES)
				);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				assertEquals("Explained entities require at least one primary key.",
					assertThrows(GenericEvitaInternalError.class, plan::execute).getMessage());
			});
		}
	}

	/** Exercises the public request with the existing search and hierarchy fixtures. */
	@Nested
	@Tag(FULLTEXT)
	@DisplayName("Explaining primary keys requested by the query")
	class RequestedExplanations {

		/** Untyped catalog-wide lookups allow plain telemetry and require a collection for named keys. */
		@Test
		@UseDataSet(PUBLIC_QUERY_DATA)
		@DisplayName("Rejects named keys in an untyped catalog-wide lookup")
		void shouldRejectExplainedKeysWhenCollectionIsUnresolved(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterBy filter = filterBy(attributeEquals("code", "p1"));
				final Query plain = query(filter, require(queryTelemetry()));
				final List<EntityReference> expected = List.of(new EntityReference(PRODUCT, 1));
				assertEquals(expected, session.query(plain, EntityReference.class).getRecordData());

				final Require requirement = require(queryTelemetry(explainMissingPrimaryKeys(1)));
				final Query catalogWide = query(filter, requirement);
				final EvitaInvalidUsageException exception = assertThrows(
					EvitaInvalidUsageException.class, () -> session.query(catalogWide, EntityReference.class)
				);
				assertEquals("`explainMissingPrimaryKeys` requires `collection(...)` in the query header.",
					exception.getMessage());

				final EvitaResponse<EntityReference> scoped =
					session.query(query(collection(PRODUCT), filter, requirement), EntityReference.class);
				assertEquals(expected, scoped.getRecordData());
				assertEquals(
					List.of(new ExplainedEntity(1, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(), List.of())),
					explanation(scoped).entities()
				);
			});
		}

		/** The embedded session can resolve the collection from either proxy annotation. */
		@ParameterizedTest(name = "{0}")
		@ValueSource(classes = {ProductEntity.class, ProductReference.class})
		@UseDataSet(PUBLIC_QUERY_DATA)
		@DisplayName("Explains keys when the result type supplies the collection")
		void shouldExplainKeysWhenCollectionIsInferred(
			@Nonnull Class<? extends ProductPrimaryKey> resultType, @Nonnull Evita evita
		) {
			final Query query = query(
				filterBy(entityPrimaryKeyInSet(1)),
				require(entityFetch(), queryTelemetry(explainMissingPrimaryKeys(1)))
			);
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<? extends ProductPrimaryKey> response = session.query(query, resultType);
				assertEquals(List.of(1), response.getRecordData().stream().map(ProductPrimaryKey::getId).toList());
				assertEquals(
					List.of(new ExplainedEntity(1, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(), List.of())),
					explanation(response).entities()
				);
				assertEquals(1, session.queryOne(query, resultType).orElseThrow().getId());
				assertEquals(List.of(1), session.queryList(query, resultType).stream()
					.map(ProductPrimaryKey::getId).toList());
			});
		}

		/** The public response retains its second page and every ordinary extra result. */
		@ParameterizedTest(name = "text filter {0}, relevance ordering {1}")
		@CsvSource({"false, false", "false, true", "true, false", "true, true"})
		@UseDataSet(PUBLIC_QUERY_DATA)
		@DisplayName("Keeps records, the second page and extra results when explaining keys")
		void shouldPreserveTheResponseWhenExplainingKeys(
			boolean textFilter, boolean relevanceOrdering, @Nonnull Evita evita
		) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterBy filter = filterBy(entityLocaleEquals(Locale.ENGLISH),
					textFilter ? textMatches("amber ") : null);
				final OrderBy order = orderBy(relevanceOrdering ? relevanceText() : entityPrimaryKeyNatural(DESC));
				final EvitaResponse<EntityReference> plain = session.query(query(
					collection(PRODUCT), filter, order,
					require(page(2, 1), attributeHistogram(4, "size"), queryTelemetry())
				), EntityReference.class);
				final EvitaResponse<EntityReference> requested = session.query(query(
					collection(PRODUCT), filter, order,
					require(page(2, 1), attributeHistogram(4, "size"), queryTelemetry(explainMissingPrimaryKeys(1)))
				), EntityReference.class);

				assertEquals(2, plain.getTotalRecordCount());
				assertEquals(1, plain.getRecordData().size());
				assertEquals(2, assertInstanceOf(PaginatedList.class, plain.getRecordPage()).getPageNumber());
				assertNotNull(plain.getExtraResult(AttributeHistogram.class).getHistogram("size"));
				assertEquals(plain.getRecordData(), requested.getRecordData());
				assertEquals(plain.getTotalRecordCount(), requested.getTotalRecordCount());
				assertEquals(plain.getRecordPage(), requested.getRecordPage());
				// Response equality also compares all extra results other than query telemetry.
				assertEquals(plain, requested);
				assertNull(telemetry(plain).getExplainedEntities());
				assertEquals(1, explanation(requested).entities().getFirst().primaryKey());
			});
		}

		/**
		 * One query distinguishes a filter exclusion, a returned entity and an absent key.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(HIERARCHY_DATA)
		void shouldExplainNamedKeysWithoutATextFilter(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> response =
					session.query(availabilityQuery(explainMissingPrimaryKeys(2, 1, 25)), EntityReference.class);

				assertEquals(List.of(
					new ExplainedEntity(1, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(2, EXCLUDED_BY_FILTER, LIVE, null, List.of(
						new ExcludingConstraint("filterBy › attributeEquals", "attributeEquals('available',true)")
					), null, List.of(), List.of(), List.of()),
					new ExplainedEntity(
						25, PRIMARY_KEY_ABSENT, null, null, List.of(), null, List.of(), List.of(), List.of()
					)
				), explanation(response).entities());
			});
		}

		/**
		 * Signed keys are reported once each in ascending order, including absent keys.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(HIERARCHY_DATA)
		void shouldExplainSignedKeysAndCollapseDuplicates(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = availabilityQuery(explainMissingPrimaryKeys(2, 1, 25, -5, 2, 0));
				final List<ExplainedEntity> entities =
					explanation(session.query(query, EntityReference.class)).entities();

				assertEquals(List.of(-5, 0, 1, 2, 25), entities.stream().map(ExplainedEntity::primaryKey).toList());
				assertEquals(PRIMARY_KEY_ABSENT, entities.get(0).state());
				assertEquals(PRIMARY_KEY_ABSENT, entities.get(1).state());
				assertEquals(ON_PAGE, entities.get(2).state());
				assertEquals(EXCLUDED_BY_FILTER, entities.get(3).state());
			});
		}

		/**
		 * Observes the executed relevance sorter capturing the named key and compares the actual page.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(SHARED_DATA)
		void shouldCaptureTheNamedRankWithoutChangingThePage(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = relevanceQuery(explainMissingPrimaryKeys(1));
				final QueryPlan plan = QueryPlanner.planQuery(context(evita, CATALOG, session, query, null));
				final AtomicReference<RankingCollector> captured = new AtomicReference<>();
				setFieldValue(plan, "sorters", plan.getSorters().stream().map(
					sorter -> (Sorter) (sortingContext, result, skipped) -> {
						captured.set(sortingContext.queryContext().getRankingCollector());
						return sorter.sortAndSlice(sortingContext, result, skipped);
					}
				).toList());

				final EvitaResponse<EntityReference> requested = plan.execute();
				final EvitaResponse<EntityReference> plain = session.query(relevanceQuery(), EntityReference.class);
				assertTrue(plain.getRecordData().size() > 1);
				assertEquals(plain.getRecordData(), requested.getRecordData());
				assertEquals(plain.getTotalRecordCount(), requested.getTotalRecordCount());
				assertEquals(ON_PAGE, explanation(requested).entities().getFirst().state());
				final RankingCollector collector = captured.get();
				assertNotNull(collector);
				assertNotNull(collector.getNamedKeyRankings(1).getFirst().localRank());
			});
		}

		/**
		 * Adding entity explanations keeps the ranking record equal to the one requested alone.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(SHARED_DATA)
		void shouldKeepRankingTelemetryWhenExplainingKeys(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> rankingOnly =
					session.query(relevanceQuery(textRanking()), EntityReference.class);
				final EvitaResponse<EntityReference> combined = session.query(
					relevanceQuery(textRanking(), explainMissingPrimaryKeys(1)), EntityReference.class
				);
				assertEquals(ranking(rankingOnly), ranking(combined));
				assertEquals(1, explanation(combined).entities().getFirst().primaryKey());
			});
		}

		/**
		 * Adding entity explanations keeps the text-matching record equal to the one requested alone.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(SHARED_DATA)
		void shouldKeepTextMatchingTelemetryWhenExplainingKeys(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> matchingOnly =
					session.query(relevanceQuery(textMatching()), EntityReference.class);
				final EvitaResponse<EntityReference> combined = session.query(
					relevanceQuery(textMatching(), explainMissingPrimaryKeys(1)), EntityReference.class
				);
				final TextMatchingExplanation expected = telemetry(matchingOnly).getTextMatching();
				assertNotNull(expected);
				assertEquals(expected, telemetry(combined).getTextMatching());
				assertEquals(1, explanation(combined).entities().getFirst().primaryKey());
			});
		}

		/**
		 * Plain telemetry and an explanation outside its container both leave the demand and record disabled.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(HIERARCHY_DATA)
		void shouldSkipEntityDiagnosticsWithoutADirectPart(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				for (final Query query : List.of(
					availabilityQuery(),
					search(PRODUCT, filterBy(attributeEquals(AVAILABLE, true)), explainMissingPrimaryKeys(1))
				)) {
					final QueryPlanningContext context = context(evita, CATALOG, session, query, null);
					assertSame(NONE, context.getTextMatchesOccurrenceDemand());
					final QueryPlan plan = QueryPlanner.planQuery(context);
					assertSame(TextMatchesOccurrences.EMPTY, plan.getTextMatchesOccurrences());
					assertNull(telemetry(plan.execute()).getExplainedEntities());
				}
			});
		}

		/**
		 * Rejects a query with 21 distinct named keys during construction.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(HIERARCHY_DATA)
		void shouldRejectTooManyKeysBeforeExecution(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final int[] keys = IntStream.rangeClosed(1, 21).toArray();
				final EvitaInvalidUsageException exception = assertThrows(
					EvitaInvalidUsageException.class,
					() -> session.query(availabilityQuery(explainMissingPrimaryKeys(keys)), EntityReference.class)
				);
				assertTrue(exception.getMessage().contains("at most 20 distinct primary keys, but received 21"));
			});
		}

		/** Planning rejects a constraint whose argument array was changed after construction. */
		@Test
		@UseDataSet(HIERARCHY_DATA)
		@DisplayName("Rejects more than 20 distinct keys in the engine after argument mutation")
		void shouldRejectTooManyKeysWhenArgumentsAreMutated(@Nonnull Evita evita) {
			final int[] keys = IntStream.rangeClosed(1, 21).map(key -> Math.min(key, 20)).toArray();
			final QueryTelemetryExplainMissingPrimaryKeys part = explainMissingPrimaryKeys(keys);
			part.getArguments()[20] = 21;
			evita.queryCatalog(CATALOG, session -> {
				final Query query = availabilityQuery(part);
				final EvitaInvalidUsageException exception = assertThrows(
					EvitaInvalidUsageException.class, () -> session.query(query, EntityReference.class)
				);
				assertTrue(exception.getMessage().contains("at most 20 distinct primary keys, but received 21"));
			});
		}

		/**
		 * Builds the availability query with optional telemetry parts and no text filter.
		 *
		 * @param parts telemetry parts requested by the query
		 * @return the availability query
		 */
		@Nonnull
		private Query availabilityQuery(@Nonnull QueryTelemetryRequireConstraint... parts) {
			return query(collection(PRODUCT), filterBy(attributeEquals(AVAILABLE, true)),
				require(queryTelemetry(parts)));
		}

		/**
		 * Builds a relevance query that puts entity 1 on the first page.
		 *
		 * @param parts telemetry parts requested by the query
		 * @return the relevance query
		 */
		@Nonnull
		private Query relevanceQuery(@Nonnull QueryTelemetryRequireConstraint... parts) {
			return query(
				collection(TARGET),
				filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber ")),
				orderBy(relevanceText()),
				require(queryTelemetry(parts))
			);
		}

		/**
		 * Obtains the ranking record on the actual sort step.
		 *
		 * @param response query response containing ranking telemetry
		 * @return the ranking record
		 */
		@Nonnull
		private RankingExplanation ranking(@Nonnull EvitaResponse<?> response) {
			return telemetry(response).getSteps().stream()
				.flatMap(step -> step.getSteps().stream())
				.filter(step -> step.getOperation() == QueryPhase.EXECUTION_SORT_AND_SLICE)
				.map(QueryTelemetry::getRanking)
				.findFirst()
				.orElseThrow();
		}
	}

	/** Covers the demand inputs and text representation. */
	@Nested
	@DisplayName("Record and demand")
	class RecordAndDemand {

		/** Demand copies its input and shares an ordered read-only array across readers and listing limits. */
		@Test
		@DisplayName("Keeps named keys sorted, distinct and independent of caller-owned arrays")
		void shouldKeepExplainedKeysSortedAndDistinct() {
			final int[] keys = {4, -2, 4, 1, 0};
			final TextMatchesOccurrenceDemand demand = TextMatchesOccurrenceDemand.of(EXPLAINED_ENTITIES, TEXT_MATCHING)
				.withExpandedTermsLimit(12).withExplainedPrimaryKeys(keys);
			keys[0] = 99;
			final int[] returned = demand.getExplainedPrimaryKeys();
			assertArrayEquals(new int[]{-2, 0, 1, 4}, returned);
			assertSame(returned, demand.getExplainedPrimaryKeys());
			assertSame(returned, demand.withExpandedTermsLimit(3).getExplainedPrimaryKeys());
			assertEquals(12, demand.getExpandedTermsLimit());
			assertSame(EMPTY_INT_ARRAY, NONE.getExplainedPrimaryKeys());
			assertEquals("Named keys require the explained-entities output!", assertThrows(
				GenericEvitaInternalError.class, () -> NONE.withExplainedPrimaryKeys(1)
			).getMessage());
			assertEquals("At least one primary key must be named for explanation!", assertThrows(
				GenericEvitaInternalError.class, demand::withExplainedPrimaryKeys
			).getMessage());
		}

		/** A multi-line constraint stays on one line, and later changes to the caller's lists miss the record. */
		@Test
		@DisplayName("Escapes line breaks, detaches from the caller's lists and prints without a text matching block")
		void shouldEscapeLineBreaksAndCopyCallerLists() {
			final List<ExcludingConstraint> exclusions =
				new ArrayList<>(List.of(new ExcludingConstraint("filterBy › attributeEquals", "a\r\nb")));
			final List<ExplainedEntity> entities =
				new ArrayList<>(List.of(new ExplainedEntity(
					7, EXCLUDED_BY_FILTER, LIVE, null, exclusions, null, List.of(), List.of(), List.of()
				)));
			final EntityExplanation explanation = new EntityExplanation(entities);
			exclusions.clear();
			entities.clear();

			assertEquals(List.of(new ExplainedEntity(7, EXCLUDED_BY_FILTER, LIVE, null, List.of(
				new ExcludingConstraint("filterBy › attributeEquals", "a\r\nb")
			), null, List.of(), List.of(), List.of())), explanation.entities());
			assertEquals("#7 EXCLUDED_BY_FILTER · scope LIVE · filterBy › attributeEquals: a\\r\\nb\n",
				explanation.toString());
			assertEquals("""
				OVERALL: 0
				   · explainedEntities:
				     #7 EXCLUDED_BY_FILTER · scope LIVE · filterBy › attributeEquals: a\\r\\nb
				""", QueryTelemetry.root(QueryPhase.OVERALL).recordExplainedEntities(explanation).toString());
		}

		/** Golden text covers the actual record and its indentation after a text-matching block. */
		@Test
		@UseDataSet(SHARED_DATA)
		@DisplayName("Prints a real record and its indented telemetry block")
		@Tag(FULLTEXT)
		void shouldRenderExplainedEntityTelemetry(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(TARGET, filterBy(not(attributeEquals("size", 20))), page(1, 1));
				final EntityExplanation explanation = explanation(execute(evita, session, query, 101, 3, 2, 1, 999));
				assertEquals("""
					#1 ON_PAGE · scope LIVE · position 1
					#2 EXCLUDED_BY_FILTER · scope LIVE · filterBy › not › attributeEquals: attributeEquals('size',20)
					#3 IN_RESULT_OFF_PAGE · scope LIVE
					#101 NOT_IN_SCOPE · scope ARCHIVED
					#999 PRIMARY_KEY_ABSENT
					""", explanation.toString());
				final QueryTelemetry root = QueryTelemetry.root(QueryPhase.OVERALL)
					.recordTextMatching(new TextMatchingExplanation(List.of())).recordExplainedEntities(explanation);
				assertSame(explanation, root.getExplainedEntities());
				assertEquals("""
					OVERALL: 0
					   · textMatching:
					     no text searched
					   · explainedEntities:
					     #1 ON_PAGE · scope LIVE · position 1
					     #2 EXCLUDED_BY_FILTER · scope LIVE · filterBy › not › attributeEquals: \
					attributeEquals('size',20)
					     #3 IN_RESULT_OFF_PAGE · scope LIVE
					     #101 NOT_IN_SCOPE · scope ARCHIVED
					     #999 PRIMARY_KEY_ABSENT
					""", root.toString());
				assertThrows(UnsupportedOperationException.class, () -> explanation.entities().clear());
				assertThrows(UnsupportedOperationException.class, () -> explanation.entities().get(1).excludedBy()
					.clear());
			});
		}
	}

	/** Makes a request whose telemetry root the explicit planning demand can populate. */
	@Nonnull
	private static Query search(
		@Nonnull String entityType, @Nullable FilterBy filter, @Nonnull RequireConstraint... extra
	) {
		final List<RequireConstraint> requirements = new ArrayList<>(extra.length + 1);
		requirements.add(queryTelemetry());
		requirements.addAll(List.of(extra));
		return query(collection(entityType), filter, require(requirements.toArray(RequireConstraint[]::new)));
	}

	/** Resolves the demand directly, independently of request parsing. */
	@Nonnull
	private static TextMatchesOccurrenceDemand demand(@Nonnull int... keys) {
		return TextMatchesOccurrenceDemand.of(EXPLAINED_ENTITIES).withExplainedPrimaryKeys(keys);
	}

	/** Plans and executes against the actual collection and requested global context. */
	@Nonnull
	private static EvitaResponse<?> execute(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query, @Nonnull int... keys
	) {
		return QueryPlanner.planQuery(context(evita, CATALOG, session, query, demand(keys))).execute();
	}

	/** Reads the searchable field's prepared formula directly from the root's preparation memo. */
	@Nonnull
	private static Formula preparation(@Nonnull QueryPlanningContext context) {
		final Map<?, ?> memo = field(context, "internalCache");
		assertNotNull(memo);
		assertEquals(1, memo.size());
		return assertInstanceOf(FulltextFormula.class, memo.values().iterator().next());
	}

	/** Creates the ordinary, capture-disabled visitor with its candidate type inferred. */
	@Nonnull
	private static <T extends Index<?>> FilterByVisitor ordinaryVisitor(
		@Nonnull QueryPlanningContext context, @Nonnull TargetIndexes<T> candidate
	) {
		return new FilterByVisitor(context, List.of(candidate), candidate);
	}

	/** Reads the root telemetry from the returned response. */
	@Nonnull
	private static QueryTelemetry telemetry(@Nonnull EvitaResponse<?> response) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		return telemetry;
	}

	/** Requires a complete explanation on the returned telemetry root. */
	@Nonnull
	private static EntityExplanation explanation(@Nonnull EvitaResponse<?> response) {
		final EntityExplanation explanation = telemetry(response).getExplainedEntities();
		assertNotNull(explanation);
		return explanation;
	}

	/** Lists telemetry phases in tree order so extra planning and execution steps are observable. */
	@Nonnull
	private static List<QueryPhase> phases(@Nonnull QueryTelemetry telemetry) {
		final List<QueryPhase> phases = new ArrayList<>();
		phases.add(telemetry.getOperation());
		for (final QueryTelemetry child : telemetry.getSteps()) {
			phases.addAll(phases(child));
		}
		return phases;
	}

	/** The primary key exposed by both typed product proxies. */
	public interface ProductPrimaryKey extends Serializable {
		/** Returns the product's primary key. */
		@PrimaryKeyRef
		int getId();
	}

	/** Resolves the product collection through the entity annotation. */
	@Entity(name = PRODUCT)
	public interface ProductEntity extends ProductPrimaryKey {
	}

	/** Resolves the product collection through the entity reference annotation. */
	@EntityRef(PRODUCT)
	public interface ProductReference extends ProductPrimaryKey {
	}
}
