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
import io.evitadb.api.exception.ReferencePartitionReindexRequiredException;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexType;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaIndexedMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.NumberUtils;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.util.Arrays;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.DebugMode.PREFER_PREFETCHING;
import static io.evitadb.core.query.indexSelection.TargetIndexes.EligibilityObstacle.NOT_PARTITIONED_INDEX;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.HIERARCHY;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises narrowed queries after a reference is raised to partitioning with surviving registry rows.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Narrowed queries after raising a reference to partitioning")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag(ENGINE)
@Tag(QUERY)
@Tag(REFERENCE)
class NarrowedPartitionPrefetchFunctionalTest implements EvitaTestSupport {
	private static final String CATALOG = "narrowedPartitionPrefetch";
	private static final String ITEM = "Item";
	private static final String CATEGORY = "Category";
	private static final String CATEGORIES = "categories";
	private static final String AMOUNT = "amount";
	private static final int CATEGORY_ROOT = 3;
	private static final int ARCHIVED_ITEM = 7;

	private TestPaths paths;
	private Evita evita;

	/**
	 * Retains a registry row in each scope and creates a live reduced index after raising the reference's index type.
	 */
	@BeforeAll
	void setUp() {
		this.paths = createTestPaths(this.getClass().getSimpleName());
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(CATALOG).updateViaNewSession(this.evita);
		this.evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey()
				.withHierarchyIndexedInScope(Scope.LIVE, Scope.ARCHIVED).updateVia(session);
			session.upsertEntity(session.createNewEntity(CATEGORY, CATEGORY_ROOT));
			session.upsertEntity(session.createNewEntity(CATEGORY, 1).setParent(CATEGORY_ROOT));
			session.upsertEntity(session.createNewEntity(CATEGORY, 2).setParent(CATEGORY_ROOT));
			session.defineEntitySchema(ITEM).withoutGeneratedPrimaryKey()
				.withAttribute(
					AMOUNT, Integer.class, attribute -> attribute.filterableInScope(Scope.LIVE, Scope.ARCHIVED)
				)
				.withReferenceToEntity(CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE,
					reference -> reference.indexedForFilteringInScope(Scope.LIVE, Scope.ARCHIVED))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(ITEM, 1)
				.setAttribute(AMOUNT, 10).setReference(CATEGORIES, 1));
			session.upsertEntity(session.createNewEntity(ITEM, ARCHIVED_ITEM).setScope(Scope.ARCHIVED)
				.setAttribute(AMOUNT, 10).setReference(CATEGORIES, 2));
		});
		this.evita.updateCatalog(CATALOG, session -> {
			session.updateEntitySchema(
				new ModifyEntitySchemaMutation(
					ITEM,
					new SetReferenceSchemaIndexedMutation(
						CATEGORIES,
						new ScopedReferenceIndexType[]{
							new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING),
							new ScopedReferenceIndexType(
								Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
							)
						}
					)
				)
			);
		});
		this.evita.updateCatalog(CATALOG, session -> {
			session.upsertEntity(session.createNewEntity(ITEM, 2)
				.setAttribute(AMOUNT, 10).setReference(CATEGORIES, 2));
			session.upsertEntity(session.createNewEntity(ITEM, 3)
				.setAttribute(AMOUNT, 30).setReference(CATEGORIES, 2));
			// Filler items keep the narrowed plan eligible by owner cardinality.
			for (int id = 4; id <= 6; id++) {
				session.upsertEntity(session.createNewEntity(ITEM, id).setAttribute(AMOUNT, 50));
			}
		});
		this.assertFixturePremises();
	}

	/**
	 * Closes the catalog and removes its test files.
	 */
	@AfterAll
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Checks the raised index type, both surviving registry rows and the owners of the live reduced index.
	 */
	private void assertFixturePremises() {
		final EntityCollection collection = (EntityCollection) this.evita
			.getCatalogInstance(CATALOG).orElseThrow()
			.getCollectionForEntity(ITEM).orElseThrow();
		for (final Scope scope : new Scope[]{Scope.LIVE, Scope.ARCHIVED}) {
			assertEquals(
				ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING,
				collection.getSchema().getReferenceOrThrowException(CATEGORIES).getReferenceIndexType(scope)
			);
		}
		final ReferencedTypeEntityIndex typeIndex = assertInstanceOf(
			ReferencedTypeEntityIndex.class,
			collection.getIndexByKeyIfExists(
				new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.LIVE, CATEGORIES)
			)
		);
		final int[] category1Partitions = typeIndex.getAllReferenceIndexes(1);
		assertEquals(1, category1Partitions.length);
		assertEquals(
			NumberUtils.pack(1, 1),
			typeIndex.getVirtualReferencePartitionIndex().getPartitionOwner(category1Partitions[0]).orElseThrow()
		);
		final ReferencedTypeEntityIndex archivedTypeIndex = assertInstanceOf(
			ReferencedTypeEntityIndex.class,
			collection.getIndexByKeyIfExists(
				new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.ARCHIVED, CATEGORIES)
			)
		);
		final int[] archivedCategory2Partitions = archivedTypeIndex.getAllReferenceIndexes(2);
		assertEquals(1, archivedCategory2Partitions.length);
		assertEquals(
			NumberUtils.pack(ARCHIVED_ITEM, 2),
			archivedTypeIndex.getVirtualReferencePartitionIndex()
				.getPartitionOwner(archivedCategory2Partitions[0]).orElseThrow()
		);

		final ReducedEntityIndex category2 = assertInstanceOf(
			ReducedEntityIndex.class,
			collection.getIndexByKeyIfExists(
				new EntityIndexKey(
					EntityIndexType.REFERENCED_ENTITY, Scope.LIVE,
					new RepresentativeReferenceKey(new ReferenceKey(CATEGORIES, 2))
				)
			)
		);
		assertArrayEquals(new int[]{2, 3}, category2.getAllPrimaryKeys().getArray());
	}

	/**
	 * Verifies that a reference filter for category 2 uses the narrowed target and returns item 2.
	 *
	 * @param mode the debug mode selecting the route
	 */
	@DisplayName("Returns item 2 when the reference filter targets the reduced index")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
	void shouldAnswerWhenReferenceFilterTargetsReducedIndex(@Nonnull DebugMode mode) {
		this.assertNarrowedAnswer(mode, referenceHaving(CATEGORIES, entityPrimaryKeyInSet(2)), 1);
	}

	/**
	 * Covers hierarchy filters over materialized and registry-backed partitions.
	 */
	@Nested
	@Tag(HIERARCHY)
	@DisplayName("Hierarchy filters")
	class HierarchyFilters {

		/**
		 * Verifies that selecting category 2 directly uses its reduced index and returns item 2.
		 *
		 * @param mode the debug mode selecting the route
		 */
		@DisplayName("Returns item 2 when the hierarchy selects only the node with an index object")
		@ParameterizedTest
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldAnswerWhenHierarchyTargetsOnlyIndexObject(@Nonnull DebugMode mode) {
			NarrowedPartitionPrefetchFunctionalTest.this.assertNarrowedAnswer(
				mode, hierarchyWithin(CATEGORIES, entityPrimaryKeyInSet(2)), 1
			);
		}

		/**
		 * Verifies that excluding category 1 leaves the root and category 2, whose reduced index answers the query.
		 *
		 * @param mode the debug mode selecting the route
		 */
		@DisplayName("Returns item 2 when the root traversal excludes the node with a registry row")
		@ParameterizedTest
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldAnswerWhenRootTraversalExcludesNodeWithRegistryRow(@Nonnull DebugMode mode) {
			NarrowedPartitionPrefetchFunctionalTest.this.assertNarrowedAnswer(
				mode, hierarchyWithinRoot(CATEGORIES, excluding(entityPrimaryKeyInSet(1))), 2
			);
		}

		/**
		 * Verifies that a registry row makes the reduced target ineligible and its owner still matches the query.
		 */
		@DisplayName("Includes the registry row's owner when the hierarchy selects both partitions")
		@Test
		void shouldIncludeRegistryRowOwnerWhenHierarchyTargetsBothPartitions() {
			final EvitaResponse<EntityReference> response = NarrowedPartitionPrefetchFunctionalTest.this.queryItems(
				PREFER_PREFETCHING, new int[]{1, 2, 3},
				hierarchyWithin(CATEGORIES, entityPrimaryKeyInSet(CATEGORY_ROOT))
			);
			assertArrayEquals(new int[]{1, 2}, response.getPrimaryKeys());
			assertReducedTargetIneligible(response);
		}

		/**
		 * Verifies that an archived row for a live node makes the reduced target ineligible and keeps its owner.
		 */
		@DisplayName("Includes the archived owner when the live hierarchy selects its target")
		@Test
		void shouldIncludeArchivedRegistryRowOwnerWhenLiveHierarchySelectsItsTarget() {
			final EvitaResponse<EntityReference> response = NarrowedPartitionPrefetchFunctionalTest.this.queryItems(
				PREFER_PREFETCHING, new int[]{2, 3, ARCHIVED_ITEM},
				hierarchyWithin(CATEGORIES, entityPrimaryKeyInSet(2)), Scope.LIVE, Scope.ARCHIVED
			);
			assertArrayEquals(new int[]{2, ARCHIVED_ITEM}, response.getPrimaryKeys());
			assertReducedTargetIneligible(response);
		}
	}

	/**
	 * Checks the answer, chosen reduced target and execution route.
	 *
	 * @param mode                the debug mode selecting the route
	 * @param categoryFilter      the filter that selects category 2's reduced index
	 * @param selectedTargetCount the number of reference candidates or hierarchy nodes in the target description
	 */
	private void assertNarrowedAnswer(
		@Nonnull DebugMode mode, @Nonnull FilterConstraint categoryFilter, int selectedTargetCount
	) {
		final EvitaResponse<EntityReference> response = this.queryItems(mode, new int[]{1, 2, 3}, categoryFilter);
		assertArrayEquals(new int[]{2}, response.getPrimaryKeys());
		final QueryTelemetry planning = getFilterPlanning(response);
		final String selectedTarget =
			"Selected index: Index type: REFERENCED_ENTITY composed of " + selectedTargetCount + " indexes,";
		assertTrue(
			Arrays.stream(planning.getArguments()).anyMatch(argument -> argument.startsWith(selectedTarget)),
			planning::toString
		);
		assertEquals(
			mode == PREFER_PREFETCHING, PlanPreference.prefetched(response),
			() -> response.getExtraResult(QueryTelemetry.class).toString()
		);
	}

	/**
	 * Checks that planning rejected the reduced target because it could not serve as a partitioned index.
	 *
	 * @param response the response whose planning telemetry records the alternatives
	 */
	private static void assertReducedTargetIneligible(@Nonnull EvitaResponse<?> response) {
		final QueryTelemetry planning = getFilterPlanning(response);
		assertTrue(
			planning.getSteps().stream()
				.filter(step -> step.getOperation() == QueryPhase.PLANNING_FILTER_ALTERNATIVE)
				.flatMap(step -> Arrays.stream(step.getArguments()))
				.anyMatch(argument -> argument.startsWith("Index type: REFERENCED_ENTITY composed of ") &&
					argument.contains(NOT_PARTITIONED_INDEX.name())),
			planning::toString
		);
	}

	/**
	 * Finds the top-level filter planning step, which records the selected index and its alternatives.
	 *
	 * @param response the query response containing telemetry
	 * @return the filter planning step
	 */
	@Nonnull
	private static QueryTelemetry getFilterPlanning(@Nonnull EvitaResponse<?> response) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry, "The query must collect telemetry");
		return telemetry.getSteps().stream()
			.filter(step -> step.getOperation() == QueryPhase.PLANNING)
			.flatMap(step -> step.getSteps().stream())
			.filter(step -> step.getOperation() == QueryPhase.PLANNING_FILTER)
			.findFirst()
			.orElseThrow(() -> new AssertionError("Missing filter planning step in " + telemetry));
	}

	/**
	 * Covers the planning-time reindex refusal when reference discovery selects a surviving registry row.
	 */
	@Nested
	@DisplayName("Public reindex refusal for reference filters")
	class ReindexRefusal {

		/**
		 * Verifies the public refusal when the query targets the row alone.
		 *
		 * @param mode the requested route, before planning refuses the query
		 */
		@DisplayName("Requires reindexing when only the registry row is targeted")
		@ParameterizedTest
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldRequireReindexingWhenOnlyRegistryRowIsTargeted(@Nonnull DebugMode mode) {
			assertReindexRequired(() -> NarrowedPartitionPrefetchFunctionalTest.this.queryItems(
				mode, new int[]{1}, referenceHaving(CATEGORIES, entityPrimaryKeyInSet(1))
			));
		}

		/**
		 * Verifies the public refusal when the query targets both partition representations.
		 *
		 * @param mode the requested route, before planning refuses the query
		 */
		@DisplayName("Requires reindexing when both partitions are targeted")
		@ParameterizedTest
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldRequireReindexingWhenBothPartitionsAreTargeted(@Nonnull DebugMode mode) {
			assertReindexRequired(() -> NarrowedPartitionPrefetchFunctionalTest.this.queryItems(
				mode, new int[]{1, 2, 3}, referenceHaving(CATEGORIES, entityPrimaryKeyInSet(1, 2))
			));
		}
	}

	/**
	 * Checks the public exception and the reference it identifies.
	 *
	 * @param query the query expected to require reindexing
	 */
	private static void assertReindexRequired(@Nonnull Runnable query) {
		final ReferencePartitionReindexRequiredException exception = assertThrows(
			ReferencePartitionReindexRequiredException.class, query::run
		);
		assertEquals(ITEM, exception.getEntityType());
		assertEquals(CATEGORIES, exception.getReferenceName());
		assertEquals(Scope.LIVE, exception.getScope());
	}

	/**
	 * Queries the supplied categories with an entity attribute filter that can run on prefetched bodies.
	 *
	 * @param mode           the debug mode selecting the route
	 * @param itemIds        item primary keys conjoined with the filters to make prefetch possible
	 * @param categoryFilter filter selecting the categories to target
	 * @param scopes         queried scopes, empty to use the default scope
	 * @return the response with results and query telemetry
	 */
	@Nonnull
	private EvitaResponse<EntityReference> queryItems(
		@Nonnull DebugMode mode, @Nonnull int[] itemIds, @Nonnull FilterConstraint categoryFilter,
		@Nonnull Scope... scopes
	) {
		try (final EvitaSessionContract session = this.evita.createReadOnlySession(CATALOG)) {
			return session.query(
				query(
					collection(ITEM),
					filterBy(
						scope(scopes),
						entityPrimaryKeyInSet(itemIds),
						categoryFilter,
						attributeBetween(AMOUNT, 10, 20)
					),
					require(queryTelemetry(), debug(mode))
				),
				EntityReference.class
			);
		}
	}
}
