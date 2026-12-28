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
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.ReferenceProperty;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.FacetStatisticsDepth;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.test.Entities;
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
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.and;
import static io.evitadb.api.query.QueryConstraints.attributeContent;
import static io.evitadb.api.query.QueryConstraints.attributeNatural;
import static io.evitadb.api.query.QueryConstraints.attributeStartsWith;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.debug;
import static io.evitadb.api.query.QueryConstraints.entityFetch;
import static io.evitadb.api.query.QueryConstraints.entityGroupProperty;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.entityProperty;
import static io.evitadb.api.query.QueryConstraints.facetSummaryOfReference;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.fromRoot;
import static io.evitadb.api.query.QueryConstraints.hierarchyOfSelf;
import static io.evitadb.api.query.QueryConstraints.orderBy;
import static io.evitadb.api.query.QueryConstraints.plan;
import static io.evitadb.api.query.QueryConstraints.queryTelemetry;
import static io.evitadb.api.query.QueryConstraints.referenceContent;
import static io.evitadb.api.query.QueryConstraints.referenceHaving;
import static io.evitadb.api.query.QueryConstraints.referenceProperty;
import static io.evitadb.api.query.QueryConstraints.require;
import static io.evitadb.api.query.QueryConstraints.traverseByEntityProperty;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.DebugMode.VERIFY_POSSIBLE_CACHING_TREES;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.REQUIRE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the *shape* of the {@link QueryTelemetry} tree that a client actually receives - specifically that the tree
 * handed to the client is rooted at {@link QueryPhase#OVERALL} and therefore still carries the whole
 * {@link QueryPhase#PLANNING} subtree.
 *
 * This is deliberately separate from asserting that some phase exists *somewhere* in the tree. A tree-walking
 * `containsPhase` check - the shape used by {@link PreferIndexScanDebugModeFunctionalTest} - cannot see this class of
 * defect: when the root is truncated to the `EXECUTION` node, every execution-phase step it looks for is still
 * reachable below that node, so the walk keeps succeeding while the planning half of the tree has silently vanished
 * from the response. The planning half is the part that carries the index-selection decision and its estimated costs,
 * which is the most valuable diagnostic the telemetry produces, so its loss is invisible exactly where it matters.
 *
 * The three assertions about the root are not redundant. The first catches a truncated root directly. The second
 * catches the *reachability* regression - a future refactor could hand back an `OVERALL`-labelled node that is not the
 * real root, which the first assertion alone would not notice. The third pins the payload the planning subtree exists
 * to deliver.
 *
 * The plan verification debug modes run the query again through dry executions, and the nested
 * `AlternativePlanVerification` group pins that the delivered tree still holds exactly one `EXECUTION` step - the
 * live one - carrying only the live run's sort spans and tallies.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Query telemetry is delivered rooted at the OVERALL phase with a single live execution")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(QUERY)
@Tag(REQUIRE)
class QueryTelemetryRootFunctionalTest implements EvitaTestSupport {

	/** Shared read-only catalog for the telemetry queries. */
	private static final String TELEMETRY_DATA = "QueryTelemetryRoot";
	/** Reference from products to brands used by the ordered reference-fetch query. */
	private static final String ORDERED_BRANDS = "orderedBrands";
	/** Reference from products to brands grouped by stores, used by the group-ordered reference-fetch query. */
	private static final String GROUPED_BRANDS = "groupedBrands";
	/** Reference whose target codes determine the traversal order. */
	private static final String STORES = "stores";
	/** Sortable attribute on the brand-to-store reference. */
	private static final String POSITION = "position";
	private static final String ATTRIBUTE_CODE = "code";
	private static final int PRODUCT_COUNT = 4;
	/**
	 * `SelectionFormula#toString()`, which is what the plan reports as that node's description. Kept here rather
	 * than referenced from the engine class so that a change to the wording surfaces as a failure in the test that
	 * documents the behaviour, rather than silently following it.
	 */
	private static final String PREFETCH_FORMULA_DESCRIPTION = "APPLY PREDICATE ON PREFETCHED ENTITIES IF POSSIBLE";
	/** Phases of the sort spans a verification dry run must not add to the delivered tree. */
	private static final Set<QueryPhase> SORT_PHASES = EnumSet.of(
		QueryPhase.PLANNING_SORT, QueryPhase.PLANNING_SORT_ALTERNATIVE, QueryPhase.EXECUTION_SORT_AND_SLICE
	);

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("the root node reports the OVERALL phase")
	void shouldRootTelemetryAtOverallPhase(@Nonnull Evita evita) {
		final QueryTelemetry telemetry = queryTelemetryOf(evita);
		assertEquals(
			QueryPhase.OVERALL, telemetry.getOperation(),
			"The telemetry handed to the client must be the root of the tree - a node reporting `" +
				telemetry.getOperation() + "` means the response carries only a subtree!"
		);

		// the root is captured while it is still open - `fabricateExtraResults` runs before the telemetry is
		// finalized - so its duration is only ever written by the later `finalizeTelemetry()` pass mutating the
		// already-handed-out object. A zero here would mean the client gets the tree without its total time
		assertTrue(
			telemetry.getSpentTime() > 0,
			"The root step must report a duration - the client reads it as the total query time!"
		);
	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("the root node is stamped with the wall-clock instant the query began")
	void shouldStampRootTelemetryWithWallClockStart(@Nonnull Evita evita) {
		final OffsetDateTime before = OffsetDateTime.now();
		final QueryTelemetry telemetry = queryTelemetryOf(evita);
		final OffsetDateTime after = OffsetDateTime.now();

		final OffsetDateTime startedAt = telemetry.getStartedAt();
		assertNotNull(
			startedAt,
			"The root step must carry the wall-clock instant of the query start - it is what anchors the whole " +
				"telemetry tree in time!"
		);
		assertFalse(
			startedAt.isBefore(before) || startedAt.isAfter(after),
			"The wall-clock stamp must be taken while the query runs, but " + startedAt + " lies outside <" +
				before + ", " + after + ">!"
		);

		// only the root anchors the tree - inner steps derive their position from `startedAt` plus their own offset
		for (final QueryTelemetry step : telemetry.getSteps()) {
			assertNull(step.getStartedAt(), "Only the root step may carry the wall-clock stamp!");
		}
	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("the planning subtree survives into the delivered tree")
	void shouldExposePlanningSubtreeInTelemetry(@Nonnull Evita evita) {
		final QueryTelemetry telemetry = queryTelemetryOf(evita);
		assertTrue(
			containsPhase(telemetry, QueryPhase.PLANNING),
			"The `PLANNING` step must be reachable from the delivered telemetry root!"
		);
		assertTrue(
			containsPhase(telemetry, QueryPhase.PLANNING_INDEX_USAGE),
			"The `PLANNING_INDEX_USAGE` step must be reachable - it records which indexes the planner considered!"
		);
		// asserting the planning half alone would still pass on a node that merely *looks* like the root, so pin
		// the execution half too - only the genuine root parents both
		assertTrue(
			containsPhase(telemetry, QueryPhase.EXECUTION),
			"The `EXECUTION` step must be reachable from the same root that carries `PLANNING`!"
		);
	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("the selected index and its estimated cost reach the client")
	void shouldExposeSelectedIndexArgumentInTelemetry(@Nonnull Evita evita) {
		final QueryTelemetry telemetry = queryTelemetryOf(evita);
		final QueryTelemetry planningFilter = findPhase(telemetry, QueryPhase.PLANNING_FILTER);
		assertNotNull(planningFilter, "The `PLANNING_FILTER` step must be reachable from the delivered root!");

		// this argument is written when the step is *finished* (`popStep(message)`), so it is the one piece of
		// planner reasoning - the chosen index plus its estimated cost - that escapes the engine to the client
		final String[] arguments = planningFilter.getArguments();
		assertEquals(
			1, arguments.length,
			"The `PLANNING_FILTER` step must carry exactly one argument naming the selected index!"
		);
		assertTrue(
			arguments[0].startsWith("Selected index:"),
			"The `PLANNING_FILTER` argument must name the selected index but was `" + arguments[0] + "`!"
		);
	}

	/**
	 * Telemetry produced while the planner verifies alternative execution paths.
	 */
	@Nested
	@DisplayName("Alternative plan verification")
	class AlternativePlanVerification {

		/**
		 * Checks the delivered telemetry when both verification modes run together.
		 */
		@UseDataSet(TELEMETRY_DATA)
		@Test
		@DisplayName("both verification modes together still leave one live execution")
		void shouldKeepOneExecutionStepWhenBothVerificationModesAreEnabled(@Nonnull Evita evita) {
			try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
				final QueryTelemetry telemetry = session.query(
					Query.query(
						collection(Entities.PRODUCT),
						filterBy(attributeStartsWith(ATTRIBUTE_CODE, "garmin")),
						require(
							queryTelemetry(), debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)
						)
					),
					EntityReference.class
				).getExtraResult(QueryTelemetry.class);
				assertSingleExecution(telemetry, "verified in both modes");
			}
		}

		/**
		 * Checks that only the live execution and its sort tally appear in the telemetry tree.
		 *
		 * @param verificationMode the verification mode that triggers the dry run
		 * @param evita the shared fixture
		 */
		@UseDataSet(TELEMETRY_DATA)
		@ParameterizedTest
		@EnumSource(
			value = DebugMode.class, names = {"VERIFY_ALTERNATIVE_INDEX_RESULTS", "VERIFY_POSSIBLE_CACHING_TREES"}
		)
		@DisplayName("only the live execution adds an execution step and sort tally")
		void shouldKeepOneExecutionStepWhenAlternativePlansAreVerified(
			@Nonnull DebugMode verificationMode, @Nonnull Evita evita
		) {
			final FilterBy filter = filterBy(attributeStartsWith(ATTRIBUTE_CODE, "garmin"));
			final OrderBy order = orderBy(attributeNatural(ATTRIBUTE_CODE));
			try (final EvitaSessionContract session =
				     evita.createReadOnlySession(TEST_CATALOG)) {
				final QueryTelemetry unverified = session.query(
					Query.query(collection(Entities.PRODUCT), filter, order, require(queryTelemetry())),
					EntityReference.class
				).getExtraResult(QueryTelemetry.class);
				final EvitaResponse<EntityReference> response = session.query(
					Query.query(
						collection(Entities.PRODUCT), filter, order, require(queryTelemetry(), debug(verificationMode))
					),
					EntityReference.class
				);
				final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
				final QueryTelemetry execution = assertSingleExecution(telemetry, "verified");
				final QueryTelemetry unverifiedExecution = assertSingleExecution(unverified, "unverified");
				final QueryTelemetry planning = directStep(telemetry, QueryPhase.PLANNING);
				assertAll(
					() -> assertFalse(hasSortResolution(planning), "The dry run should leave planning arguments alone"),
					() -> assertTrue(
						hasSortResolution(directStep(execution, QueryPhase.EXECUTION_SORT_AND_SLICE)),
						"The live execution should annotate its sort step"
					),
					() -> assertEquals(
						phasePaths(unverifiedExecution, List.of()).toList(),
						phasePaths(execution, List.of()).toList(),
						"Verification must leave the live EXECUTION steps in the order and nesting of an unverified run"
					)
				);
			}
		}

		/**
		 * Forces prefetch on a query with alternative index plans and checks the live execution's prefetch step.
		 */
		@UseDataSet(TELEMETRY_DATA)
		@Test
		@DisplayName("verification with preferred prefetch still records a single live execution")
		void shouldKeepOneExecutionStepWhenVerificationPrefersPrefetching(@Nonnull Evita evita) {
			try (final EvitaSessionContract session =
				     evita.createReadOnlySession(TEST_CATALOG)) {
				final EvitaResponse<SealedEntity> response = session.query(
					Query.query(
						collection(Entities.PRODUCT),
						filterBy(
							entityPrimaryKeyInSet(2, 4),
							attributeStartsWith(ATTRIBUTE_CODE, "garmin"),
							referenceHaving(Entities.BRAND, entityPrimaryKeyInSet(1))
						),
						require(
							queryTelemetry(plan()), entityFetch(attributeContent(ATTRIBUTE_CODE)),
							debug(DebugMode.PREFER_PREFETCHING, VERIFY_ALTERNATIVE_INDEX_RESULTS)
						)
					),
					SealedEntity.class
				);
				final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
				final QueryTelemetry execution = assertSingleExecution(telemetry, "verified");
				final QueryTelemetry planning = directStep(telemetry, QueryPhase.PLANNING);
				assertTrue(
					stepsOfPhase(planning, QueryPhase.PLANNING_FILTER_ALTERNATIVE)
						.filter(step -> step.getPlan() != null)
						.count() > 1,
					"Verification needs a second built plan, not just another index candidate"
				);
				directStep(execution, QueryPhase.EXECUTION_PREFETCH);
				assertEquals(1L, telemetry.getMetric(StepMetric.PREFETCHED).orElseThrow());
			}
		}

		/**
		 * Compares a sorted hierarchy with and without verification.
		 *
		 * @param verificationMode the verification mode exercised
		 * @param evita the shared fixture
		 */
		@UseDataSet(TELEMETRY_DATA)
		@ParameterizedTest
		@EnumSource(names = {"VERIFY_ALTERNATIVE_INDEX_RESULTS", "VERIFY_POSSIBLE_CACHING_TREES"})
		@DisplayName("only the live hierarchy sort contributes telemetry")
		void shouldKeepOnlyTheLiveNestedSortStepWhenVerifyingHierarchy(
			@Nonnull DebugMode verificationMode, @Nonnull Evita evita
		) {
			assertNestedSortTelemetry(
				evita, Entities.BRAND, verificationMode,
				hierarchyOfSelf(orderBy(attributeNatural(ATTRIBUTE_CODE)), fromRoot("tree"))
			);
		}

		/**
		 * Compares a facet summary ordered by the referenced entities' codes with and without verification.
		 *
		 * @param verificationMode the verification mode exercised
		 * @param evita the shared fixture
		 */
		@UseDataSet(TELEMETRY_DATA)
		@ParameterizedTest
		@EnumSource(names = {"VERIFY_ALTERNATIVE_INDEX_RESULTS", "VERIFY_POSSIBLE_CACHING_TREES"})
		@DisplayName("only the live facet sort contributes telemetry")
		void shouldKeepOnlyTheLiveNestedSortStepWhenVerifyingFacetSummary(
			@Nonnull DebugMode verificationMode, @Nonnull Evita evita
		) {
			assertNestedSortTelemetry(
				evita, Entities.PRODUCT, verificationMode,
				facetSummaryOfReference(
					Entities.BRAND, FacetStatisticsDepth.COUNTS, orderBy(attributeNatural(ATTRIBUTE_CODE))
				)
			);
		}

		/**
		 * Exercises order translation while fetching a reference from a verifying query.
		 *
		 * @param verificationMode the verification mode exercised
		 * @param evita the shared fixture
		 */
		@UseDataSet(TELEMETRY_DATA)
		@ParameterizedTest
		@EnumSource(names = {"VERIFY_ALTERNATIVE_INDEX_RESULTS", "VERIFY_POSSIBLE_CACHING_TREES"})
		@DisplayName("reference-fetch order translation keeps only the live traversal telemetry")
		void shouldKeepOnlyLiveTraversalTelemetryWhenVerifyingReferenceFetch(
			@Nonnull DebugMode verificationMode, @Nonnull Evita evita
		) {
			final RequireConstraint fetch = entityFetch(
				referenceContent(ORDERED_BRANDS, orderBy(entityProperty(traversal())))
			);
			try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
				final QueryTelemetry live = session.query(
					Query.query(collection(Entities.PRODUCT), require(queryTelemetry(), fetch)), SealedEntity.class
				).getExtraResult(QueryTelemetry.class);
				final QueryTelemetry verified = session.query(
					Query.query(
						collection(Entities.PRODUCT), require(queryTelemetry(), debug(verificationMode), fetch)
					), SealedEntity.class
				).getExtraResult(QueryTelemetry.class);
				assertLiveSortTelemetry(live, verified, QueryPhase.EXECUTION);
			}
		}

		/**
		 * Orders fetched references by their group, whose nested sort runs again in every verification dry run.
		 *
		 * The group sorters run without a sort step of their own, so their tally lands on the step open during the
		 * fetch rather than on an `EXECUTION_SORT_AND_SLICE` step.
		 *
		 * @param verificationMode the verification mode exercised
		 * @param evita the shared fixture
		 */
		@UseDataSet(TELEMETRY_DATA)
		@ParameterizedTest
		@EnumSource(names = {"VERIFY_ALTERNATIVE_INDEX_RESULTS", "VERIFY_POSSIBLE_CACHING_TREES"})
		@DisplayName("reference-fetch group ordering keeps only the live sort telemetry")
		void shouldKeepOnlyLiveSortTelemetryWhenVerifyingGroupedReferenceFetch(
			@Nonnull DebugMode verificationMode, @Nonnull Evita evita
		) {
			final RequireConstraint fetch = entityFetch(
				referenceContent(GROUPED_BRANDS, orderBy(entityGroupProperty(attributeNatural(ATTRIBUTE_CODE))))
			);
			try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
				final QueryTelemetry unverified = session.query(
					Query.query(collection(Entities.PRODUCT), require(queryTelemetry(), fetch)), SealedEntity.class
				).getExtraResult(QueryTelemetry.class);
				final EvitaResponse<SealedEntity> response = session.query(
					Query.query(
						collection(Entities.PRODUCT), require(queryTelemetry(), debug(verificationMode), fetch)
					), SealedEntity.class
				);
				// brand 2 belongs to the store whose code sorts first
				assertEquals(
					List.of(2, 1),
					response.getRecordData().getFirst().getReferences(GROUPED_BRANDS).stream()
						.map(ReferenceContract::getReferencedPrimaryKey)
						.toList(),
					"The references must follow the codes of their groups"
				);
				final QueryTelemetry verified = response.getExtraResult(QueryTelemetry.class);
				assertSingleExecution(verified, "verified");
				assertTrue(
					subtree(assertSingleExecution(unverified, "unverified")).anyMatch(
						QueryTelemetryRootFunctionalTest::hasSortResolution
					),
					"The live group ordering must record its sort tally"
				);
				assertEquals(
					sortTelemetry(unverified, List.of()).toList(), sortTelemetry(verified, List.of()).toList(),
					"Only live sort spans and tallies should reach telemetry"
				);
			}
		}

		/**
		 * Uses a cacheable prefix filter and compares the sort translated while building verification variants.
		 *
		 * @param evita the shared fixture
		 */
		@UseDataSet(TELEMETRY_DATA)
		@Test
		@DisplayName("a cacheable variant contributes no traversal telemetry")
		void shouldKeepOnlyPreferredTraversalTelemetryWhenVerifyingCacheableVariants(@Nonnull Evita evita) {
			final OrderBy order = orderBy(traversal());
			try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
				final QueryTelemetry live = session.query(
					Query.query(
						collection(Entities.BRAND), filterBy(attributeStartsWith(ATTRIBUTE_CODE, "garmin")),
						order, require(queryTelemetry())
					), EntityReference.class
				).getExtraResult(QueryTelemetry.class);
				final QueryTelemetry verified = session.query(
					Query.query(
						collection(Entities.BRAND), filterBy(attributeStartsWith(ATTRIBUTE_CODE, "garmin")),
						order, require(queryTelemetry(), debug(DebugMode.VERIFY_POSSIBLE_CACHING_TREES))
					), EntityReference.class
				).getExtraResult(QueryTelemetry.class);
				assertLiveSortTelemetry(live, verified, QueryPhase.PLANNING);
			}
		}

		/**
		 * Compares the complete sort telemetry to the same extra result without verification.
		 *
		 * @param evita the shared fixture
		 * @param entityType collection queried by both runs
		 * @param verificationMode the verification mode exercised
		 * @param sortedExtraResult requirement that performs the nested sort
		 */
		private void assertNestedSortTelemetry(
			@Nonnull Evita evita, @Nonnull String entityType, @Nonnull DebugMode verificationMode,
			@Nonnull RequireConstraint sortedExtraResult
		) {
			try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
				final QueryTelemetry baseline = session.query(
					Query.query(collection(entityType), require(queryTelemetry(), sortedExtraResult)),
					EntityReference.class
				).getExtraResult(QueryTelemetry.class);
				final QueryTelemetry verified = session.query(
					Query.query(
						collection(entityType),
						require(queryTelemetry(), debug(verificationMode), sortedExtraResult)
					), EntityReference.class
				).getExtraResult(QueryTelemetry.class);
				assertLiveSortTelemetry(baseline, verified, QueryPhase.PLANNING);
			}
		}

	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("the query level metrics reach the client on the root node")
	void shouldExposeQueryMetricsOnTelemetryRoot(@Nonnull Evita evita) {
		final QueryTelemetry telemetry = queryTelemetryOf(evita);

		// This is what pins the mutation window, and it is the reason this test lives here rather than beside the
		// unit tests. The metrics are recorded onto the root *after* `fabricateExtraResults` has already put that
		// root into the response - so the assertion can only pass because what travelled into the response is a
		// reference to the very node the engine keeps writing into, exactly as the root's `spentTime` relies on.
		// A well-meaning "return an immutable telemetry tree" refactor would empty every one of these while every
		// other test in this class kept passing.
		assertEquals(
			PRODUCT_COUNT, telemetry.getMetric(StepMetric.ACTUAL_CARDINALITY).orElseThrow(
				() -> new AssertionError("The root step must report how many records the filter matched!")
			),
			"All seeded products match the filter, so the actual cardinality must be the whole collection!"
		);
		assertEquals(
			PRODUCT_COUNT, telemetry.getMetric(StepMetric.RECORDS_RETURNED).orElseThrow(
				() -> new AssertionError("The root step must report how many records were handed back!")
			),
			"The result fits in a single page, so every matching record must have been returned!"
		);

		// the remaining values are real measurements whose exact magnitude depends on the data and the plan, so
		// only their presence is pinned - an unrecorded metric here would mean the engine stopped publishing it
		for (final StepMetric metric : StepMetric.values()) {
			assertTrue(
				telemetry.getMetric(metric).isPresent(),
				"The root step must report `" + metric + "` - every query level metric is computed either way!"
			);
		}
	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("metrics stay on the root and are not repeated down the tree")
	void shouldNotRepeatQueryMetricsOnInnerSteps(@Nonnull Evita evita) {
		assertOnlyRootCarriesMetrics(queryTelemetryOf(evita));
	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("a nested query does not attach its own metrics to the step that spawned it")
	void shouldNotRecordMetricsForNestedQueries(@Nonnull Evita evita) {
		// This is the one place the "root only" contract could plausibly break. A nested query gets its own
		// `QueryPlanningContext`, and `EntityCollection#createQueryContext` seeds that context with the *current
		// step* rather than the tree root - so `getTelemetryRoot()` on a nested context returns an inner node. The
		// contract survives only because nested queries are planned through `QueryPlanner#planNestedQuery` and
		// never reach `QueryPlan#execute`, which is where metrics are recorded. That is a non-local fact spread
		// over three classes, so it is pinned here rather than reasoned about: a nested query really does run.
		final QueryTelemetry telemetry = queryTelemetryOfQueryWithNestedQuery(evita);
		assertTrue(
			containsPhase(telemetry, QueryPhase.FETCHING_REFERENCES),
			"The query must actually fetch referenced entities, or it does not exercise a nested query at all!"
		);
		assertOnlyRootCarriesMetrics(telemetry);
	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("no formula plan is built for a query that did not ask for one")
	void shouldNotBuildFormulaPlanUnlessRequested(@Nonnull Evita evita) {
		// the zero-cost guarantee for this feature, stated as an observable: plain `queryTelemetry()` walks no
		// formula tree and allocates no plan, anywhere in the profile
		assertNoPlanInSubtree(queryTelemetryOf(evita));
	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("the executed formula plan reaches the client on the root node")
	void shouldDeliverExecutedFormulaPlanOnRoot(@Nonnull Evita evita) {
		final FormulaPlan plan = queryTelemetryWithPlanOf(evita).getPlan();
		assertNotNull(plan, "The root must carry the plan that was actually executed!");
		assertNotNull(plan.description(), "The described occurrence of a formula must say what it is!");
		assertNull(plan.refTo(), "The plan root can never be a back-reference - nothing precedes it!");
		// the winning plan is rendered after execution, so unlike the alternatives below it really has run
		assertNotNull(plan.actualCost(), "The executed plan must report the cost it really incurred!");
		assertNotNull(plan.resultCount(), "The executed plan must report how many records it produced!");
	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("a rejected plan alternative is described but never executed")
	void shouldDescribeRejectedAlternativesWithoutExecutingThem(@Nonnull Evita evita) {
		// This is the assertion the whole non-forcing renderer exists for. The planner builds and costs one formula
		// per candidate index but executes only the winner; a renderer that called `compute()` to fill in the
		// numbers would make asking for a profile run the plans the engine had deliberately decided to skip -
		// telemetry would stop observing the query and start changing it. An alternative reporting a null
		// `actualCost` is the observable proof that never happened.
		final QueryTelemetry alternative = findPhase(
			queryTelemetryWithPlanOf(evita), QueryPhase.PLANNING_FILTER_ALTERNATIVE
		);
		assertNotNull(
			alternative,
			"The query must actually consider an index alternative, or this test asserts nothing!"
		);
		final FormulaPlan plan = alternative.getPlan();
		assertNotNull(plan, "A considered alternative must carry the candidate formula it was costed on!");
		assertNotNull(plan.description(), "The candidate must say what it is, even though it never ran!");
		// the estimate exists without running anything - it is what the candidate was ranked on
		assertNull(plan.actualCost(), "A plan rendered during planning cannot have a real cost - nothing has run!");
		assertNull(plan.resultCount(), "A plan rendered during planning cannot have a result count!");
	}

	@UseDataSet(TELEMETRY_DATA)
	@Test
	@DisplayName("a plan filtered over prefetched bodies reports its index branch as never executed")
	void shouldReportTheIndexBranchAsUnexecutedWhenFilteringOverPrefetchedBodies(@Nonnull Evita evita) {
		// The second way a node of the *winning* plan legitimately reports no outcome numbers, and the one most
		// likely to be misread. When the planner decides it is cheaper to fetch a handful of entity bodies and
		// filter over those, `SelectionFormula` evaluates its alternative and never computes its delegate - so
		// the entire index sub-tree below it is honestly reported as never having run, in a plan that did run.
		// Read against the `PREFETCHED` metric, which is what says why: without it this is indistinguishable
		// from a rejected alternative at a glance.
		final QueryTelemetry telemetry = queryTelemetryOfPrefetchedQuery(evita);

		assertEquals(
			1L, telemetry.getMetric(StepMetric.PREFETCHED).orElseThrow(
				() -> new AssertionError("The root step must report whether the query filtered over prefetched bodies!")
			),
			"This query must actually take the prefetch path, or the assertions below assert nothing!"
		);

		final FormulaPlan plan = telemetry.getPlan();
		assertNotNull(plan, "The root must carry the plan that was actually executed!");

		final FormulaPlan prefetchNode = findPlanNodeByDescription(plan, PREFETCH_FORMULA_DESCRIPTION);
		assertNotNull(
			prefetchNode,
			"The executed plan must contain the prefetch-capable node, or the query did not take that path!"
		);
		// the node itself ran - it produced the result the query was answered from
		assertNotNull(prefetchNode.actualCost(), "The prefetch node itself really ran and must report its cost!");
		assertNotNull(prefetchNode.resultCount(), "The prefetch node itself really ran and must report a count!");

		// ...and everything below it did not, because the alternative answered the query instead
		assertFalse(
			prefetchNode.children().isEmpty(),
			"The prefetch node must still describe the index branch it skipped - structure is not outcome!"
		);
		for (final FormulaPlan skipped : prefetchNode.children()) {
			assertNull(
				skipped.actualCost(),
				"The index branch was skipped in favour of prefetched bodies and cannot have a real cost!"
			);
			assertNull(
				skipped.resultCount(),
				"The index branch was skipped in favour of prefetched bodies and cannot have a result count!"
			);
			assertNotNull(
				skipped.description(),
				"A skipped branch must still say what it would have done - that is the point of describing it!"
			);
		}
	}

	/**
	 * Asserts that no step anywhere in the passed tree carries a formula plan.
	 *
	 * @param step root of the subtree to check
	 */
	private static void assertNoPlanInSubtree(@Nonnull QueryTelemetry step) {
		assertNull(
			step.getPlan(),
			"Step " + step.getOperation() + " built a formula plan for a query that never asked for one!"
		);
		for (final QueryTelemetry innerStep : step.getSteps()) {
			assertNoPlanInSubtree(innerStep);
		}
	}

	/**
	 * Asserts that the passed tree carries query level metrics on its root and nowhere else, at any depth.
	 *
	 * The recursion is the point. Metrics describe the query as a whole, so a copy landing on an inner step would
	 * attribute the whole query's cardinality to whichever phase happened to be looked at - and the steps that could
	 * plausibly acquire one, through a nested query's own planning context, sit several levels down where a
	 * direct-children check could never see them.
	 *
	 * @param telemetry root of the tree to check
	 */
	private static void assertOnlyRootCarriesMetrics(@Nonnull QueryTelemetry telemetry) {
		assertTrue(telemetry.hasMetrics(), "The root step must carry the query level metrics!");
		for (final QueryTelemetry step : telemetry.getSteps()) {
			assertNoMetricsInSubtree(step);
		}
	}

	/**
	 * Asserts that neither the passed step nor anything nested below it carries metrics.
	 *
	 * @param step subtree to check
	 */
	private static void assertNoMetricsInSubtree(@Nonnull QueryTelemetry step) {
		assertFalse(
			step.hasMetrics(),
			"Only the root step may carry query level metrics, but `" + step.getOperation() + "` carries some!"
		);
		for (final QueryTelemetry child : step.getSteps()) {
			assertNoMetricsInSubtree(child);
		}
	}

	/**
	 * Builds the shared products, sortable hierarchy, traversal targets and store-grouped brand references.
	 *
	 * @param evita the engine supplied by the test extension
	 */
	@DataSet(TELEMETRY_DATA)
	void seed(@Nonnull Evita evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				// the brand collection exists so that a `referenceContent` query has somewhere to fetch from, which
				// is what makes the engine plan and run a genuinely nested query
				session.defineEntitySchema(Entities.STORE)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_CODE, String.class, editor -> editor.sortable())
					.updateVia(session);
				session.defineEntitySchema(Entities.BRAND)
					.withoutGeneratedPrimaryKey()
					.withHierarchy()
					.withAttribute(ATTRIBUTE_CODE, String.class, editor -> editor.filterable().sortable())
					.withReferenceToEntity(
						STORES, Entities.STORE, Cardinality.ZERO_OR_MORE,
						editor -> editor.indexedForFilteringAndPartitioning()
							.withAttribute(POSITION, Integer.class, attribute -> attribute.sortable())
					)
					.updateVia(session);

				session.defineEntitySchema(Entities.PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_CODE, String.class, editor -> editor.filterable().sortable())
					.withReferenceToEntity(
						Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_ONE,
						editor -> editor.indexedForFilteringAndPartitioning().faceted()
					)
					.withReferenceToEntity(
						ORDERED_BRANDS, Entities.BRAND, Cardinality.ZERO_OR_MORE, editor -> editor.indexed()
					)
					.withReferenceToEntity(
						GROUPED_BRANDS, Entities.BRAND, Cardinality.ZERO_OR_MORE,
						editor -> editor.withGroupTypeRelatedToEntity(Entities.STORE).indexed()
					)
					.updateVia(session);

				session.upsertEntity(session.createNewEntity(Entities.STORE, 1).setAttribute(ATTRIBUTE_CODE, "z"));
				session.upsertEntity(session.createNewEntity(Entities.STORE, 2).setAttribute(ATTRIBUTE_CODE, "a"));

				session.upsertEntity(
					session.createNewEntity(Entities.BRAND, 1)
						.setAttribute(ATTRIBUTE_CODE, "garmin-2")
						.setReference(STORES, 1, reference -> reference.setAttribute(POSITION, 2))
				);
				session.upsertEntity(
					session.createNewEntity(Entities.BRAND, 2)
						.setAttribute(ATTRIBUTE_CODE, "garmin-1")
						.setReference(STORES, 2, reference -> reference.setAttribute(POSITION, 1))
				);
				session.upsertEntity(
					session.createNewEntity(Entities.BRAND, 3)
						.setAttribute(ATTRIBUTE_CODE, "garmin-3")
						.setParent(1)
				);

				for (int pk = 1; pk <= PRODUCT_COUNT; pk++) {
					session.upsertEntity(
						session.createNewEntity(Entities.PRODUCT, pk)
							.setAttribute(ATTRIBUTE_CODE, "garmin-" + pk)
							.setReference(Entities.BRAND, 1 + pk % 2)
							.setReference(ORDERED_BRANDS, 1)
							.setReference(ORDERED_BRANDS, 2)
							.setReference(GROUPED_BRANDS, 1, reference -> reference.setGroup(1))
							.setReference(GROUPED_BRANDS, 2, reference -> reference.setGroup(2))
					);
				}
			}
		);
	}

	/**
	 * Runs a query that forces a real index selection and returns the telemetry it produced.
	 *
	 * @param evita the engine supplied by the test extension
	 * @return the telemetry extra result of the executed query
	 */
	@Nonnull
	private QueryTelemetry queryTelemetryOf(@Nonnull Evita evita) {
		try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
			final EvitaResponse<EntityReference> response = session.query(
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(attributeStartsWith(ATTRIBUTE_CODE, "garmin")),
					require(queryTelemetry())
				),
				EntityReference.class
			);
			final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
			assertNotNull(telemetry, "Query telemetry must be present - it is the observable this test reads!");
			return telemetry;
		}
	}

	/**
	 * Runs a query that pulls in referenced entity bodies, which makes the engine plan and run a nested query, and
	 * returns the telemetry it produced.
	 *
	 * @param evita the engine supplied by the test extension
	 * @return the telemetry extra result of the executed query
	 */
	@Nonnull
	private QueryTelemetry queryTelemetryOfQueryWithNestedQuery(@Nonnull Evita evita) {
		try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
			final EvitaResponse<SealedEntity> response = session.query(
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(attributeStartsWith(ATTRIBUTE_CODE, "garmin")),
					require(
						entityFetch(referenceContent(Entities.BRAND, entityFetch(attributeContent(ATTRIBUTE_CODE)))),
						queryTelemetry()
					)
				),
				SealedEntity.class
			);
			final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
			assertNotNull(telemetry, "Query telemetry must be present - it is the observable this test reads!");
			return telemetry;
		}
	}

	/**
	 * Runs a query the planner answers by prefetching entity bodies rather than by consulting indexes: a small,
	 * conjunctive primary-key set combined with a body requirement is the shape that makes prefetching
	 * worthwhile, which is what puts a `SelectionFormula` into the plan and leaves its delegate uncomputed.
	 *
	 * @param evita the engine supplied by the test extension
	 * @return the telemetry extra result of the executed query
	 */
	@Nonnull
	private QueryTelemetry queryTelemetryOfPrefetchedQuery(@Nonnull Evita evita) {
		try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
			final EvitaResponse<SealedEntity> response = session.query(
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(
						and(
							entityPrimaryKeyInSet(1, 2),
							attributeStartsWith(ATTRIBUTE_CODE, "garmin")
						)
					),
					require(
						// the cost-based selector would not bother prefetching for a catalog this small, so the
						// path is forced rather than coaxed - the point of the test is the shape of the plan on
						// that path, not the heuristic that picks it
						debug(DebugMode.PREFER_PREFETCHING),
						entityFetch(attributeContent(ATTRIBUTE_CODE)),
						queryTelemetry(plan())
					)
				),
				SealedEntity.class
			);
			final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
			assertNotNull(telemetry, "Query telemetry must be present - it is the observable this test reads!");
			return telemetry;
		}
	}

	/**
	 * Walks a formula plan depth-first and returns the first node whose description matches exactly.
	 *
	 * @param plan        the plan node to start from
	 * @param description the description to look for
	 * @return the matching node, or `null` when the plan contains none
	 */
	@Nullable
	private static FormulaPlan findPlanNodeByDescription(@Nonnull FormulaPlan plan, @Nonnull String description) {
		if (description.equals(plan.description())) {
			return plan;
		}
		for (final FormulaPlan child : plan.children()) {
			final FormulaPlan found = findPlanNodeByDescription(child, description);
			if (found != null) {
				return found;
			}
		}
		return null;
	}

	/**
	 * Runs the same query as {@link #queryTelemetryOf(Evita)} but additionally asking for the formula plan.
	 *
	 * @param evita the engine supplied by the test extension
	 * @return the telemetry extra result of the executed query
	 */
	@Nonnull
	private QueryTelemetry queryTelemetryWithPlanOf(@Nonnull Evita evita) {
		try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
			final EvitaResponse<EntityReference> response = session.query(
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(attributeStartsWith(ATTRIBUTE_CODE, "garmin")),
					require(queryTelemetry(plan()))
				),
				EntityReference.class
			);
			final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
			assertNotNull(telemetry, "Query telemetry must be present - it is the observable this test reads!");
			return telemetry;
		}
	}

	/**
	 * Walks the telemetry tree looking for a step of the given phase.
	 *
	 * @param telemetry the telemetry node to start from
	 * @param phase     the phase to look for
	 * @return true when the phase is present anywhere in the tree
	 */
	private static boolean containsPhase(@Nonnull QueryTelemetry telemetry, @Nonnull QueryPhase phase) {
		return findPhase(telemetry, phase) != null;
	}

	/**
	 * Checks that only one execution step exists and returns it from the root's direct children.
	 *
	 * @param telemetry root of the subtree to visit
	 * @param run which of the compared runs delivered the telemetry, named by every failure message
	 * @return the live execution step
	 */
	@Nonnull
	private static QueryTelemetry assertSingleExecution(@Nullable QueryTelemetry telemetry, @Nonnull String run) {
		assertNotNull(telemetry, "The " + run + " query must deliver its telemetry");
		assertEquals(
			QueryPhase.OVERALL, telemetry.getOperation(), "The " + run + " telemetry must be rooted at OVERALL"
		);
		assertEquals(
			1, stepsOfPhase(telemetry, QueryPhase.EXECUTION).count(),
			"Only the live run may add EXECUTION to the " + run + " telemetry"
		);
		return directStep(telemetry, QueryPhase.EXECUTION);
	}

	/**
	 * Builds the reference ordering used in both runtime fetch translation and cacheable variant translation.
	 *
	 * @return the reference traversal order
	 */
	@Nonnull
	private static ReferenceProperty traversal() {
		return referenceProperty(
			STORES, traverseByEntityProperty(attributeNatural(ATTRIBUTE_CODE)), attributeNatural(POSITION)
		);
	}

	/**
	 * Checks the complete telemetry tree against the live-only sort spans and annotations.
	 *
	 * @param live telemetry without verification
	 * @param verified telemetry with verification
	 * @param owner live root child which owns the nested sort
	 */
	private static void assertLiveSortTelemetry(
		@Nullable QueryTelemetry live, @Nullable QueryTelemetry verified, @Nonnull QueryPhase owner
	) {
		assertSingleExecution(live, "unverified");
		assertSingleExecution(verified, "verified");
		assertTrue(
			stepsOfPhase(directStep(live, owner), QueryPhase.EXECUTION_SORT_AND_SLICE)
				.anyMatch(QueryTelemetryRootFunctionalTest::hasSortResolution),
			"The live query must perform the nested sort and record its tally"
		);
		assertEquals(
			sortTelemetry(live, List.of()).toList(), sortTelemetry(verified, List.of()).toList(),
			"Only live sort spans and tallies should reach telemetry"
		);
	}

	/**
	 * Captures planning and execution sort spans and tally-bearing steps across all subtrees in tree order, so that
	 * a sort translated only by a dry run shows up even when it records no tally.
	 *
	 * @param step current telemetry step
	 * @param parents the phase path to its parent
	 * @return sort telemetry without timings
	 */
	@Nonnull
	private static Stream<SortTelemetry> sortTelemetry(
		@Nonnull QueryTelemetry step, @Nonnull List<QueryPhase> parents
	) {
		final List<QueryPhase> path = new ArrayList<>(parents);
		path.add(step.getOperation());
		final Stream<SortTelemetry> childSorts = step.getSteps().stream().flatMap(child -> sortTelemetry(child, path));
		return SORT_PHASES.contains(step.getOperation()) || hasSortResolution(step) ?
			Stream.concat(Stream.of(new SortTelemetry(path, List.of(step.getArguments()))), childSorts) : childSorts;
	}

	/**
	 * Lists the phase path of every step of a subtree in tree order, without timings or arguments, so that two trees
	 * compare by their steps, order and nesting alone.
	 *
	 * @param step current telemetry step
	 * @param parents the phase path to its parent
	 * @return the phase paths of the step and all steps below it
	 */
	@Nonnull
	private static Stream<List<QueryPhase>> phasePaths(
		@Nonnull QueryTelemetry step, @Nonnull List<QueryPhase> parents
	) {
		final List<QueryPhase> path = new ArrayList<>(parents);
		path.add(step.getOperation());
		return Stream.concat(Stream.of(path), step.getSteps().stream().flatMap(child -> phasePaths(child, path)));
	}

	/**
	 * Lists a subtree in tree order, including its root.
	 *
	 * @param telemetry root of the subtree to visit
	 * @return the steps of the subtree
	 */
	@Nonnull
	private static Stream<QueryTelemetry> subtree(@Nonnull QueryTelemetry telemetry) {
		return Stream.concat(
			Stream.of(telemetry), telemetry.getSteps().stream().flatMap(QueryTelemetryRootFunctionalTest::subtree)
		);
	}

	/**
	 * Identifies a sort span or tally by its phases and complete argument list.
	 *
	 * @param path phases from the root to the recorded step
	 * @param arguments descriptions and tallies on the step
	 */
	private record SortTelemetry(@Nonnull List<QueryPhase> path, @Nonnull List<String> arguments) {}

	/**
	 * Finds a phase among the immediate children of a telemetry step.
	 *
	 * @param parent step whose children are searched
	 * @param phase required child phase
	 * @return the child bearing the requested phase
	 */
	@Nonnull
	private static QueryTelemetry directStep(@Nonnull QueryTelemetry parent, @Nonnull QueryPhase phase) {
		return parent.getSteps().stream()
			.filter(step -> step.getOperation() == phase)
			.findFirst()
			.orElseThrow(() -> new AssertionError(parent.getOperation() + " should have a direct " + phase + " step"));
	}

	/**
	 * Finds all steps of the requested phase in a subtree, including its root.
	 *
	 * @param telemetry root of the subtree to visit
	 * @param phase phase to match
	 * @return matching steps in tree order
	 */
	@Nonnull
	private static Stream<QueryTelemetry> stepsOfPhase(@Nonnull QueryTelemetry telemetry, @Nonnull QueryPhase phase) {
		return Stream.concat(
			telemetry.getOperation() == phase ? Stream.of(telemetry) : Stream.empty(),
			telemetry.getSteps().stream().flatMap(step -> stepsOfPhase(step, phase))
		);
	}

	/**
	 * Checks whether a telemetry step has an argument naming at least one sort resolution strategy.
	 *
	 * @param step telemetry step whose arguments are checked
	 * @return true when the step carries a sort resolution tally
	 */
	private static boolean hasSortResolution(@Nonnull QueryTelemetry step) {
		return Arrays.stream(step.getArguments()).anyMatch(argument -> argument.matches("sortResolution=.+"));
	}

	/**
	 * Walks the telemetry tree and returns the first step of the given phase.
	 *
	 * @param telemetry the telemetry node to start from
	 * @param phase     the phase to look for
	 * @return the first matching step, or `null` when the phase is absent from the tree
	 */
	@Nullable
	private static QueryTelemetry findPhase(@Nonnull QueryTelemetry telemetry, @Nonnull QueryPhase phase) {
		if (telemetry.getOperation() == phase) {
			return telemetry;
		}
		for (final QueryTelemetry step : telemetry.getSteps()) {
			final QueryTelemetry found = findPhase(step, phase);
			if (found != null) {
				return found;
			}
		}
		return null;
	}

}
