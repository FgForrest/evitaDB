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

package io.evitadb.core.query;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.DebugMode.PREFER_INDEX_SCAN;
import static io.evitadb.api.query.require.DebugMode.PREFER_PREFETCHING;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises forced route verification through ordinary queries using a shared item fixture and its category hierarchy.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Forced prefetch-route verification")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag(ENGINE)
@Tag(QUERY)
class PrefetchRouteVerificationTest implements EvitaTestSupport {
	private static final String CATALOG = "prefetchRouteVerification";
	private static final String ITEM = "Item";
	private static final String AMOUNT = "amount";
	private static final String SKU = "sku";
	private static final String RELATED = "related";
	private static final String CATEGORY = "Category";
	private static final String CATEGORIES = "categories";
	private static final String RANK = "rank";
	private static final String VERIFICATION_NOTE = "Compared forced plan";
	private static final String FORCED_PLAN = VERIFICATION_NOTE + " (prefetch order)";
	private static final String GLOBAL_INDEX = " [Live index: GLOBAL]";
	private static final String NO_PREFETCH = " against denied plan (no prefetch order)";
	private static final String REQUIRED_PREFETCH = " against denied plan (required-body prefetch order)";
	private static final String FILTER_EVALUATED = "Body-side filter evaluation observed.";
	private static final String FILTER_NOT_EVALUATED = "No body-side filter evaluation observed.";
	private TestPaths paths;
	private Evita evita;

	/**
	 * Creates items with sortable amounts, globally unique codes, a self-reference and a category hierarchy.
	 */
	@BeforeAll
	void setUp() {
		this.paths = createTestPaths("PrefetchRouteVerificationTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(CATALOG)
			.withAttribute(SKU, String.class, attribute -> attribute.uniqueGloballyInScope(Scope.LIVE))
			.updateViaNewSession(this.evita);
		this.evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey().withHierarchy().updateVia(session);
			session.upsertEntity(session.createNewEntity(CATEGORY, 1));
			session.upsertEntity(session.createNewEntity(CATEGORY, 2).setParent(1));
			session.upsertEntity(session.createNewEntity(CATEGORY, 3).setParent(1));
			session.defineEntitySchema(ITEM).withoutGeneratedPrimaryKey().withGlobalAttribute(SKU)
				.withLocale(Locale.ENGLISH)
				.withAttribute(RANK, Integer.class, attribute -> attribute.sortable().nullable())
				.withAttribute(AMOUNT, Integer.class,
					attribute -> attribute.filterable().sortableInScope(Scope.LIVE, Scope.ARCHIVED))
				.withReferenceToEntity(RELATED, ITEM, Cardinality.ZERO_OR_MORE,
					reference -> reference.indexedForFilteringAndPartitioningInScope(Scope.LIVE))
				.withReferenceToEntity(CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE,
					reference -> reference.indexedForFilteringAndPartitioningInScope(Scope.LIVE)
						.withAttribute(RANK, Integer.class, attribute -> attribute.sortable()))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(ITEM, 1)
				.setAttribute(SKU, "one").setAttribute(AMOUNT, 30).setReference(RELATED, 2)
				.setReference(CATEGORIES, 2, reference -> reference.setAttribute(RANK, 10)));
			session.upsertEntity(session.createNewEntity(ITEM, 2)
				.setAttribute(SKU, "two").setAttribute(AMOUNT, 10)
				.setReference(CATEGORIES, 3, reference -> reference.setAttribute(RANK, 20)));
			session.upsertEntity(session.createNewEntity(ITEM, 3)
				.setAttribute(SKU, "three").setAttribute(AMOUNT, 20).setReference(RELATED, 1));
			IntStream.rangeClosed(4, 1001).forEach(id -> session.upsertEntity(
				session.createNewEntity(ITEM, id).setAttribute(SKU, "sku-" + id).setAttribute(AMOUNT, 50)
			));
		});
	}

	/**
	 * Uses the next ordering for every row when no row has a value for the exact ordering.
	 */
	@Test
	@DisplayName("Uses the next ordering when a sortable attribute has no stored values")
	void shouldUseNextOrderingWhenExactAttributeHasNoValues() {
		try (final EvitaSessionContract session = this.evita.createReadOnlySession(CATALOG)) {
			assertEquals(
				List.of(2, 1),
				session.queryListOfEntityReferences(Query.query(
					collection(ITEM),
					filterBy(entityPrimaryKeyInSet(1, 2)),
					orderBy(attributeSetExact(RANK, 1), entityPrimaryKeyNatural(OrderDirection.DESC)),
					require(debug(PREFER_INDEX_SCAN))
				)).stream().map(EntityReferenceContract::getPrimaryKey).toList()
			);
		}
	}

	/**
	 * Closes the engine and deletes its test storage.
	 */
	@AfterAll
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Runs the sort-only fixture query with an optional slice requirement.
	 *
	 * @param slice requested slice, or null to use the default page
	 * @return the materialized response with telemetry
	 */
	@Nonnull
	private EvitaResponse<EntityReference> queryOrderedByAmount(@Nullable RequireConstraint slice) {
		try (final EvitaSessionContract session = this.evita.createReadOnlySession(CATALOG)) {
			return session.query(
				Query.query(
					collection(ITEM), filterBy(entityPrimaryKeyInSet(1, 2, 3)), orderBy(attributeNatural(AMOUNT)),
					require(slice, queryTelemetry(), debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING))
				),
				EntityReference.class
			);
		}
	}

	/**
	 * Checks the result and planning annotation when both routes are compared.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Completed comparisons")
	class RouteComparisons {
		/**
		 * A traversal with a prefetch order runs the comparison. The shared seed keeps the first page consistent
		 * when random ordering places target blocks during planning.
		 */
		@DisplayName("Shares randomness when traversal orders target blocks during planning")
		@RepeatedTest(20)
		void shouldCompareWhenReferenceTraversalOrdersTargetBlocksRandomly() {
			try (
				final EvitaSessionContract session =
					PrefetchRouteVerificationTest.this.evita.createReadOnlySession(CATALOG)
			) {
				final EvitaResponse<EntityReference> response = session.query(
					Query.query(
						collection(ITEM), filterBy(entityPrimaryKeyInSet(1, 2)),
						orderBy(referenceProperty(
							CATEGORIES, traverseByEntityProperty(random()), attributeNatural(RANK)
						)),
						require(
							page(1, 1), queryTelemetry(), debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING)
						)
					),
					EntityReference.class
				);
				assertEquals(2, response.getTotalRecordCount());
				assertEquals(1, response.getPrimaryKeys().length);
				assertTrue(response.getPrimaryKeys()[0] == 1 || response.getPrimaryKeys()[0] == 2);
				assertEquals(
					FORCED_PLAN + GLOBAL_INDEX + NO_PREFETCH + GLOBAL_INDEX +
						". Prefetched 2 bodies before filtering. " + FILTER_NOT_EVALUATED,
					verificationNote(response)
				);
			}
		}

		/**
		 * A forced order supplies three bodies to the body-side filter. The note records the comparison and
		 * the returned plan also records its own prefetch step.
		 */
		@DisplayName("Compares the prefetch route with the index route for a body-side filter")
		@Test
		void shouldCompareWhenForcedPrefetchSuppliesABodySideFilter() {
			final EvitaResponse<EntityReference> response = query(
				filterBy(entityPrimaryKeyInSet(1, 2, 3), attributeBetween(AMOUNT, 10, 20)),
				VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING
			);
			assertArrayEquals(new int[]{2, 3}, response.getPrimaryKeys());
			assertTrue(PlanPreference.prefetched(response));
			assertEquals(
				FORCED_PLAN + GLOBAL_INDEX + NO_PREFETCH + GLOBAL_INDEX +
					". Prefetched 3 bodies before filtering. " + FILTER_EVALUATED,
				verificationNote(response)
			);
		}

		/**
		 * Output content supplies a prefetch order for comparison. The exact order has no archived index,
		 * so descending primary key determines the page.
		 */
		@DisplayName("Compares plans when the scope of the exact order has no index")
		@Test
		void shouldCompareWhenScopedExactOrderHasNoIndex() {
			try (
				final EvitaSessionContract session =
					PrefetchRouteVerificationTest.this.evita.createReadOnlySession(CATALOG)
			) {
				final EvitaResponse<SealedEntity> response = session.query(
					Query.query(
						collection(ITEM), filterBy(entityPrimaryKeyInSet(1, 2), scope(Scope.LIVE, Scope.ARCHIVED)),
						orderBy(inScope(Scope.ARCHIVED, attributeSetExact(AMOUNT, 30, 10)),
							entityPrimaryKeyNatural(OrderDirection.DESC)),
						require(entityFetch(attributeContent(SKU)), queryTelemetry(),
							debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING))
					),
					SealedEntity.class
				);
				assertArrayEquals(new int[]{2, 1}, response.getPrimaryKeys());
				assertEquals("two", response.getRecordData().getFirst().getAttribute(SKU));
				assertEquals(
					FORCED_PLAN + GLOBAL_INDEX + NO_PREFETCH + GLOBAL_INDEX +
						". Prefetched 2 bodies before filtering. " + FILTER_NOT_EVALUATED,
					verificationNote(response)
				);
			}
		}

		/**
		 * Attribute ordering supplies a prefetch order for comparison with only a primary-key filter.
		 */
		@DisplayName("Compares the routes when only the ordering reads prefetched bodies")
		@Test
		void shouldVerifyWhenOnlySortingUsesOptionalPrefetch() {
			final EvitaResponse<EntityReference> response = queryOrderedByAmount(null);
			assertArrayEquals(new int[]{2, 3, 1}, response.getPrimaryKeys());
			assertTrue(PlanPreference.prefetched(response));
			assertEquals(
				FORCED_PLAN + GLOBAL_INDEX + NO_PREFETCH + GLOBAL_INDEX +
					". Prefetched 3 bodies before filtering. " + FILTER_NOT_EVALUATED,
				verificationNote(response)
			);
		}

		/**
		 * The attribute ordering supplies a prefetch order even when the requested strip is empty.
		 */
		@DisplayName("Compares the plans for an out-of-range strip")
		@Test
		void shouldVerifyWhenStripIsPastTheLastMatch() {
			final EvitaResponse<EntityReference> response = queryOrderedByAmount(strip(3, 1));
			assertEquals(3, response.getTotalRecordCount());
			assertEquals(0, response.getPrimaryKeys().length);
			assertEquals(
				FORCED_PLAN + GLOBAL_INDEX + NO_PREFETCH + GLOBAL_INDEX +
					". Prefetched 3 bodies before filtering. " + FILTER_NOT_EVALUATED,
				verificationNote(response)
			);
		}

		/**
		 * Output content alone supplies a prefetch order, so the comparison runs.
		 */
		@DisplayName("Compares plans when prefetch supplies only output content")
		@Test
		void shouldCompareWhenOptionalPrefetchOnlySuppliesOutput() {
			try (
				final EvitaSessionContract session =
					PrefetchRouteVerificationTest.this.evita.createReadOnlySession(CATALOG)
			) {
				final EvitaResponse<SealedEntity> response = session.query(
					Query.query(collection(ITEM), filterBy(entityPrimaryKeyInSet(1)),
						require(entityFetch(attributeContent(AMOUNT)), queryTelemetry(),
							debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING))),
					SealedEntity.class
				);
				assertArrayEquals(new int[]{1}, response.getPrimaryKeys());
				assertEquals(30, response.getRecordData().getFirst().<Integer>getAttribute(AMOUNT));
				assertTrue(PlanPreference.prefetched(response));
				assertEquals(
					FORCED_PLAN + GLOBAL_INDEX + NO_PREFETCH + GLOBAL_INDEX +
						". Prefetched 1 body before filtering. " + FILTER_NOT_EVALUATED,
					verificationNote(response)
				);
			}
		}

		/**
		 * The catalog-wide globally unique lookup supplies a required prefetch order to both plans,
		 * which still run the comparison.
		 */
		@DisplayName("Compares two plans with required-only prefetch")
		@Test
		void shouldCompareWhenBothPlansHaveRequiredOnlyPrefetch() {
			try (
				final EvitaSessionContract session =
					PrefetchRouteVerificationTest.this.evita.createReadOnlySession(CATALOG)
			) {
				final EvitaResponse<SealedEntity> response = session.query(
					Query.query(filterBy(attributeEquals(SKU, "one")),
						require(entityFetch(attributeContent(SKU)), queryTelemetry(),
							debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING))),
					SealedEntity.class
				);
				assertArrayEquals(new int[]{1}, response.getPrimaryKeys());
				assertEquals("one", response.getRecordData().getFirst().getAttribute(SKU));
				assertTrue(PlanPreference.prefetched(response));
				assertEquals(
					FORCED_PLAN + " [Live catalog index]" + REQUIRED_PREFETCH + " [Live catalog index]. " +
						"Prefetched 1 body before filtering. " + FILTER_NOT_EVALUATED,
					verificationNote(response)
				);
			}
		}

		/**
		 * Both forced plans have a prefetch order, so both compare even when the optional candidates add no body.
		 *
		 * @param addsCandidate whether the primary-key filter includes an item besides the required SKU match
		 */
		@DisplayName("Compares mixed prefetch orders with and without an additional body")
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		void shouldCompareWhenPrefetchMixesRequiredAndOptionalCandidates(boolean addsCandidate) {
			final int[] candidates = addsCandidate ? new int[]{1, 2} : new int[]{1};
			try (
				final EvitaSessionContract session =
					PrefetchRouteVerificationTest.this.evita.createReadOnlySession(CATALOG)
			) {
				final EvitaResponse<EntityReference> response = session.query(
					Query.query(
						collection(ITEM), filterBy(attributeEquals(SKU, "one"), entityPrimaryKeyInSet(candidates)),
						orderBy(attributeNatural(AMOUNT)),
						require(queryTelemetry(), debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING))
					),
					EntityReference.class
				);
				assertArrayEquals(new int[]{1}, response.getPrimaryKeys());
				assertTrue(PlanPreference.prefetched(response));
				final String bodyCount = addsCandidate ? "2 bodies" : "1 body";
				assertEquals(
					FORCED_PLAN + GLOBAL_INDEX + REQUIRED_PREFETCH + GLOBAL_INDEX +
						". Prefetched " + bodyCount + " before filtering. " + FILTER_NOT_EVALUATED,
					verificationNote(response)
				);
			}
		}

		/**
		 * The globally unique lookup supplies a required body even above the optional candidate cap.
		 * The comparison runs and the amount filter remains on the indexes.
		 */
		@DisplayName("Compares required prefetch with indexed filtering above the optional candidate cap")
		@Test
		void shouldCompareWhenOptionalCandidatesExceedTheCapAndARequiredBodyIsAvailable() {
			final int[] candidates = IntStream.rangeClosed(1, 1001).toArray();
			try (
				final EvitaSessionContract session =
					PrefetchRouteVerificationTest.this.evita.createReadOnlySession(CATALOG)
			) {
				final EvitaResponse<SealedEntity> response = session.query(
					Query.query(
						collection(ITEM),
						filterBy(attributeEquals(SKU, "one"), entityPrimaryKeyInSet(candidates),
							attributeBetween(AMOUNT, 20, 40)),
						require(entityFetch(attributeContent(AMOUNT)), queryTelemetry(),
							debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING))
					),
					SealedEntity.class
				);
				assertArrayEquals(new int[]{1}, response.getPrimaryKeys());
				assertEquals(30, response.getRecordData().getFirst().<Integer>getAttribute(AMOUNT));
				assertEquals(
					FORCED_PLAN + GLOBAL_INDEX + REQUIRED_PREFETCH + GLOBAL_INDEX +
						". Prefetched 1 body before filtering. " + FILTER_NOT_EVALUATED,
					verificationNote(response)
				);
			}
		}

		/**
		 * The segment membership filter supplies reference content for a prefetch order.
		 * The comparison checks the segment-first page and records the body-side filter observation.
		 */
		@DisplayName("Compares plans with reference content registered during segment ordering")
		@Test
		void shouldCompareWhenSegmentFilterRegistersPrefetchContent() {
			try (
				final EvitaSessionContract session =
					PrefetchRouteVerificationTest.this.evita.createReadOnlySession(CATALOG)
			) {
				final EvitaResponse<EntityReference> response = session.query(
					Query.query(
						collection(ITEM), filterBy(entityPrimaryKeyInSet(1, 3)),
						orderBy(segments(segment(
							entityHaving(referenceHaving(RELATED, entityPrimaryKeyInSet(1))),
							orderBy(entityPrimaryKeyNatural(OrderDirection.DESC))
						))),
						require(queryTelemetry(), debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING))
					),
					EntityReference.class
				);
				assertArrayEquals(new int[]{3, 1}, response.getPrimaryKeys());
				assertEquals(
					FORCED_PLAN + GLOBAL_INDEX + NO_PREFETCH + GLOBAL_INDEX +
						". Prefetched 2 bodies before filtering. " + FILTER_NOT_EVALUATED,
					verificationNote(response)
				);
			}
		}
	}

	/**
	 * Checks ordinary query behavior when the route comparison is skipped.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Skipped comparisons")
	class SkippedComparisons {
		/**
		 * The optimizer folds the selection with the empty locale delegate. The forced plan has no prefetch order,
		 * so the comparison is skipped.
		 */
		@DisplayName("Skips the comparison when the optimizer folds the absent-locale selection")
		@Test
		void shouldSkipWhenLocaleSelectionFoldsAway() {
			final EvitaResponse<EntityReference> response = query(
				filterBy(entityPrimaryKeyInSet(1), entityLocaleEquals(Locale.ENGLISH)),
				VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING
			);
			assertArrayEquals(new int[0], response.getPrimaryKeys());
			assertNoVerification(response);
		}

		/**
		 * Each flag alone skips the comparison even for a filter that can use optional prefetch.
		 *
		 * @param mode the sole debug mode in the query
		 */
		@DisplayName("Leaves the comparison off when only one of the two flags is set")
		@ParameterizedTest
		@EnumSource(value = DebugMode.class, names = {"VERIFY_ALTERNATIVE_INDEX_RESULTS", "PREFER_PREFETCHING"})
		void shouldSkipWhenOnlyOneFlagIsSet(@Nonnull DebugMode mode) {
			final FilterBy filter = filterBy(entityPrimaryKeyInSet(1, 2, 3), attributeBetween(AMOUNT, 10, 20));
			final EvitaResponse<EntityReference> response = query(filter, mode);
			assertArrayEquals(new int[]{2, 3}, response.getPrimaryKeys());
			assertNoVerification(response);
			if (mode == PREFER_PREFETCHING) {
				assertTrue(PlanPreference.prefetched(response));
			} else {
				assertEquals(PlanPreference.prefetched(query(filter)), PlanPreference.prefetched(response));
			}
		}

		/**
		 * The filter has no conjunctive candidates, so the forced plan has no prefetch order to compare.
		 */
		@DisplayName("Leaves the comparison off without conjunctive primary keys")
		@Test
		void shouldSkipWhenThereAreNoConjunctiveCandidates() {
			final EvitaResponse<EntityReference> response = query(
				filterBy(attributeBetween(AMOUNT, 10, 20)), VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING
			);
			assertArrayEquals(new int[]{2, 3}, response.getPrimaryKeys());
			assertFalse(PlanPreference.prefetched(response));
			assertNoVerification(response);
		}

		/**
		 * The nested reference filter has conjunctive candidates. The outer disjunction keeps the matching
		 * owner keys out of a conjunctive scope, so the outer plan has no prefetch order.
		 */
		@DisplayName("Starts no comparison for a nested query")
		@Test
		void shouldSkipWhenOnlyTheNestedQueryHasConjunctiveCandidates() {
			final EvitaResponse<EntityReference> response = query(
				filterBy(or(
					referenceHaving(RELATED, entityHaving(and(
						entityPrimaryKeyInSet(1, 2, 3), attributeBetween(AMOUNT, 10, 20)
					))),
					attributeBetween(AMOUNT, 20, 20)
				)),
				VERIFY_ALTERNATIVE_INDEX_RESULTS, PREFER_PREFETCHING
			);
			assertArrayEquals(new int[]{1, 3}, response.getPrimaryKeys());
			assertTrue(steps(response.getExtraResult(QueryTelemetry.class))
				.anyMatch(step -> step.getOperation() == QueryPhase.PLANNING_NESTED_QUERY));
			assertFalse(PlanPreference.prefetched(response));
			assertNoVerification(response);
		}
	}

	/**
	 * Runs a reference response query against the fixture, with telemetry.
	 *
	 * @param filter filter tree targeting the fixture
	 * @param modes debug options supplied to the request
	 * @return the materialized response with telemetry
	 */
	@Nonnull
	private EvitaResponse<EntityReference> query(@Nonnull FilterBy filter, @Nonnull DebugMode... modes) {
		try (final EvitaSessionContract session = this.evita.createReadOnlySession(CATALOG)) {
			return session.query(Query.query(collection(ITEM), filter, require(queryTelemetry(), debug(modes))),
				EntityReference.class);
		}
	}

	/**
	 * Reads the completed route comparison note from the top-level planning phase.
	 *
	 * @param response the response containing the query's telemetry
	 * @return the comparison annotation, including the indexes and forced arm's prefetch details
	 */
	@Nonnull
	private static String verificationNote(@Nonnull EvitaResponse<?> response) {
		final QueryTelemetry planning = response.getExtraResult(QueryTelemetry.class).getSteps().stream()
			.filter(step -> step.getOperation() == QueryPhase.PLANNING).findFirst().orElseThrow();
		return Arrays.stream(planning.getArguments()).filter(argument -> argument.startsWith(VERIFICATION_NOTE))
			.findFirst().orElseThrow(() -> new AssertionError(planning));
	}

	/**
	 * Checks that no planning node carries a route comparison note.
	 *
	 * @param response the response containing the query's telemetry
	 */
	private static void assertNoVerification(@Nonnull EvitaResponse<?> response) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertFalse(steps(telemetry).flatMap(step -> Arrays.stream(step.getArguments()))
			.anyMatch(argument -> argument.startsWith(VERIFICATION_NOTE)), telemetry::toString);
	}

	/**
	 * Flattens the telemetry tree, including its root.
	 *
	 * @param telemetry the root of the subtree to visit
	 * @return all steps in the subtree in preorder
	 */
	@Nonnull
	private static Stream<QueryTelemetry> steps(@Nonnull QueryTelemetry telemetry) {
		return Stream.concat(Stream.of(telemetry), telemetry.getSteps().stream()
			.flatMap(PrefetchRouteVerificationTest::steps));
	}
}
