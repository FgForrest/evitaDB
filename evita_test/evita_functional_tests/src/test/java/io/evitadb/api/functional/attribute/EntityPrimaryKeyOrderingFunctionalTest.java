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

package io.evitadb.api.functional.attribute;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.require.FacetStatisticsDepth;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.FacetSummary;
import io.evitadb.api.requestResponse.extraResult.Hierarchy;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.core.Evita;
import io.evitadb.core.cache.NoCacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.dataType.Scope;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.ORDER;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the position of an entity primary-key order on the index and prefetch paths with paginated results.
 */
@DisplayName("Entity primary-key ordering in a sorter chain")
@Tag(ENGINE)
@Tag(ORDER)
@ExtendWith(EvitaParameterResolver.class)
class EntityPrimaryKeyOrderingFunctionalTest implements EvitaTestSupport {

	/** The shared fixture used by the product, hierarchy and reference ordering tests. */
	private static final String DATA_SET = "primaryKeyOrdering";
	/** Mixed-scope catalog fixture with a globally unique code. */
	private static final String CATALOG_DATA_SET = "catalogPrimaryKeyOrdering";
	/** Product fixture with ties both within and across scopes. */
	private static final String TIE_DATA_SET = "attributeTieOrdering";
	/** The collection whose primary keys the queries return. */
	private static final String PRODUCT = "product";
	/** The collection of referenced entities. */
	private static final String BRAND = "brand";
	/** The group collection for brand references. */
	private static final String BRAND_GROUP = "brandGroup";
	/** Owners used by the nested reference and facet orderings. */
	private static final String OWNER = "owner";
	/** The two sibling nodes used by hierarchy ordering. */
	private static final String CATEGORY = "category";
	/** Sortable product attribute with ties and a different order from the product keys. */
	private static final String CODE = "code";
	/** Sortable reference attribute with a different order from both product and brand keys. */
	private static final String RANK = "rank";
	/** Sortable compound of the product code and rank. */
	private static final String CODE_AND_RANK = "codeAndRank";
	/** Every product key, supplied to the prefetch plan to make the candidates known. */
	private static final int[] PRODUCT_KEYS = {1, 2, 3, 4, 5, 6};
	/** Page and strip size used by the product queries. */
	private static final int PAGE_SIZE = 2;

	/**
	 * Creates the product pagination fixture and the conflicting orders for the hierarchy, facet and reference tests.
	 *
	 * @param session the fixture writer
	 */
	@DataSet(DATA_SET)
	void setUp(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(BRAND)
			.withAttribute(CODE, String.class, attr -> attr.sortable().nullable())
			.updateVia(session);
		session.defineEntitySchema(PRODUCT)
			.withAttribute(
				CODE, String.class, attr -> attr.filterableInScope(Scope.values()).sortableInScope(Scope.values())
			)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.EXACTLY_ONE,
				ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values())
					.withAttribute(RANK, Integer.class, attr -> attr.sortableInScope(Scope.values()))
			)
			.updateVia(session);
		for (int brandKey : new int[]{10, 20, 30}) {
			session.createNewEntity(BRAND, brandKey).upsertVia(session);
		}
		final String[] codes = {"C", "A", "B", "A", "C", "D"};
		final int[] brandKeys = {30, 10, 20, 10, 30, 20};
		for (int productKey : PRODUCT_KEYS) {
			session.createNewEntity(PRODUCT, productKey)
				.setAttribute(CODE, codes[productKey - 1])
				.setReference(BRAND, brandKeys[productKey - 1], ref -> ref.setAttribute(RANK, 7 - productKey))
				.upsertVia(session);
		}
		session.archiveEntity(PRODUCT, 2);
		session.archiveEntity(PRODUCT, 5);
		setUpNestedOrders(session);
	}

	/**
	 * Creates two collections whose globally unique codes and original primary keys order differently.
	 *
	 * @param evita the fixture engine
	 */
	@DataSet(CATALOG_DATA_SET)
	void setUpCatalogOrder(@Nonnull Evita evita) {
		evita.defineCatalog(TEST_CATALOG)
			.withAttribute(
				CODE, String.class, attr -> attr.uniqueGloballyInScope(Scope.values()).sortableInScope(Scope.values())
			)
			.updateViaNewSession(evita);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(PRODUCT).withGlobalAttribute(CODE).updateVia(session);
			session.defineEntitySchema(CATEGORY).withGlobalAttribute(CODE).updateVia(session);
			session.createNewEntity(PRODUCT, 9).setAttribute(CODE, "A").upsertVia(session);
			session.createNewEntity(CATEGORY, 1).setAttribute(CODE, "Z").upsertVia(session);
			session.archiveEntity(CATEGORY, 1);
		});
	}

	/**
	 * Creates two groups tied by code, with ranks that distinguish a secondary sort from a primary-key tie-break.
	 * Some products also have the same rank within a code, so the compound has ties of its own.
	 *
	 * @param session the fixture writer
	 */
	@DataSet(TIE_DATA_SET)
	void setUpAttributeTies(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(PRODUCT)
			.withAttribute(CODE, String.class, attr -> attr.sortableInScope(Scope.values()))
			.withAttribute(RANK, Integer.class, attr -> attr.sortableInScope(Scope.values()))
			.withSortableAttributeCompound(
				CODE_AND_RANK,
				new AttributeElement[]{
					AttributeElement.attributeElement(CODE), AttributeElement.attributeElement(RANK)
				},
				compound -> compound.indexedInScope(Scope.values())
			)
			.updateVia(session);
		// In LIVE, rank falls as the key rises for code A and rises for code B.
		final int[] ranks = {2, 3, 2, 1, 3, 1};
		for (int key : PRODUCT_KEYS) {
			session.createNewEntity(PRODUCT, key)
				.setAttribute(CODE, key % 2 == 0 ? "A" : "B")
				.setAttribute(RANK, ranks[key - 1])
				.upsertVia(session);
		}
		session.archiveEntity(PRODUCT, 4);
	}

	/**
	 * Creates root siblings, live and archived brands and groups, and owners whose reference ranks distinguish
	 * the nested ordering cases.
	 *
	 * @param session the fixture writer
	 */
	private static void setUpNestedOrders(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(CATEGORY).withHierarchy()
			.withAttribute(CODE, String.class, attr -> attr.sortable())
			.updateVia(session);
		session.createNewEntity(CATEGORY, 1).setAttribute(CODE, "Z").upsertVia(session);
		session.createNewEntity(CATEGORY, 2).setAttribute(CODE, "A").upsertVia(session);
		session.defineEntitySchema(BRAND_GROUP)
			.withAttribute(CODE, String.class, attr -> attr.sortable())
			.updateVia(session);
		for (String type : List.of(BRAND, BRAND_GROUP)) {
			session.createNewEntity(type, 1).setAttribute(CODE, "A").upsertVia(session);
			session.createNewEntity(type, 2).setAttribute(CODE, "B").upsertVia(session);
			session.createNewEntity(type, 6).setAttribute(CODE, "A").upsertVia(session);
			session.createNewEntity(type, 7).setAttribute(CODE, "B").upsertVia(session);
			session.createNewEntity(type, 8).setAttribute(CODE, "C").upsertVia(session);
		}
		session.defineEntitySchema(OWNER)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_MORE,
				ref -> ref.withGroupTypeRelatedToEntity(BRAND_GROUP).indexedForFilteringAndPartitioning().faceted()
					.withAttribute(RANK, Integer.class, attr -> attr.sortable())
			)
			.updateVia(session);
		session.createNewEntity(OWNER, 2)
			.setReference(BRAND, 1, ref -> ref.setGroup(1).setAttribute(RANK, 1))
			.setReference(BRAND, 2, ref -> ref.setGroup(2).setAttribute(RANK, 2))
			.upsertVia(session);
		session.createNewEntity(OWNER, 3)
			.setReference(BRAND, 2, ref -> ref.setGroup(2).setAttribute(RANK, 2))
			.upsertVia(session);
		session.createNewEntity(OWNER, 4)
			.setReference(BRAND, 1, ref -> ref.setGroup(1).setAttribute(RANK, 1))
			.setReference(BRAND, 2, ref -> ref.setGroup(2).setAttribute(RANK, 3))
			.upsertVia(session);
		session.createNewEntity(OWNER, 5)
			.setReference(BRAND, 1, ref -> ref.setAttribute(RANK, 1))
			.setReference(BRAND, 2, ref -> ref.setAttribute(RANK, 2))
			.upsertVia(session);
		session.createNewEntity(OWNER, 6)
			.setReference(BRAND, 6, ref -> ref.setGroup(6).setAttribute(RANK, 1))
			.setReference(BRAND, 7, ref -> ref.setGroup(7).setAttribute(RANK, 3))
			.setReference(BRAND, 8, ref -> ref.setGroup(8).setAttribute(RANK, 4))
			.upsertVia(session);
		session.createNewEntity(OWNER, 7)
			.setReference(BRAND, 7, ref -> ref.setGroup(7).setAttribute(RANK, 2))
			.upsertVia(session);
		session.createNewEntity(OWNER, 8)
			.setReference(BRAND, 1, ref -> ref.setAttribute(RANK, 1))
			.setReference(BRAND, 2, ref -> ref.setAttribute(RANK, 2))
			.setReference(BRAND, 6, ref -> ref.setAttribute(RANK, 6))
			.setReference(BRAND, 7, ref -> ref.setAttribute(RANK, 7))
			.setReference(BRAND, 8, ref -> ref.setAttribute(RANK, 8))
			.upsertVia(session);
		for (String type : List.of(BRAND, BRAND_GROUP)) {
			session.archiveEntity(type, 6);
			session.archiveEntity(type, 8);
		}
	}

	/**
	 * Checks the execution path on every page, then compares the concatenated pages with the expected order.
	 *
	 * @param evita the engine serving the shared fixture
	 * @param route the required execution path
	 * @param expected the expected product keys in order
	 * @param ordering the constraints under `orderBy`
	 */
	private static void assertOrder(
		@Nonnull Evita evita,
		@Nonnull PlanPreference route,
		@Nonnull List<Integer> expected,
		@Nonnull OrderConstraint... ordering
	) {
		assertOrder(
			evita, route, expected,
			route.filter(PRODUCT_KEYS, scope(Scope.values()), attributeInSet(CODE, "A", "B", "C", "D")),
			ordering
		);
	}

	/**
	 * Checks every page of the requested product subset, including a partial last page.
	 *
	 * @param evita the engine serving the shared fixture
	 * @param route the required execution path
	 * @param expected the expected product keys in order
	 * @param filters the filters selecting the product subset and steering the plan
	 * @param ordering the constraints under `orderBy`
	 */
	private static void assertOrder(
		@Nonnull Evita evita,
		@Nonnull PlanPreference route,
		@Nonnull List<Integer> expected,
		@Nonnull FilterConstraint[] filters,
		@Nonnull OrderConstraint... ordering
	) {
		evita.queryCatalog(TEST_CATALOG, session -> {
			final List<Integer> actual = new ArrayList<>(expected.size());
			for (int offset = 0; offset < expected.size(); offset += PAGE_SIZE) {
				final EvitaResponse<EntityReference> response = session.query(
					query(
						collection(PRODUCT),
						filterBy(filters),
						orderBy(ordering),
						require(page(1 + offset / PAGE_SIZE, PAGE_SIZE), queryTelemetry(), route.debug())
					),
					EntityReference.class
				);
				route.assertTaken(response);
				assertEquals(expected.size(), response.getTotalRecordCount());
				assertEquals(Math.min(PAGE_SIZE, expected.size() - offset), response.getRecordData().size());
				response.getRecordData().forEach(entity -> actual.add(entity.getPrimaryKey()));
			}
			assertEquals(expected, actual, route.name());
			return null;
		});
	}

	/** Covers primary-key tie-breaking within and across scopes. */
	@Nested
	@DisplayName("Primary-key ties in natural attribute ordering")
	class AttributeTieOrderTest {

		/** A single attribute breaks ties by primary key in the requested direction. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(TIE_DATA_SET)
		@DisplayName("Equal attribute values follow the ordering direction")
		void shouldOrderEqualAttributeValuesByPrimaryKey(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertTieOrder(
				evita, route, List.of(2, 6, 1, 3, 5), List.of(2, 4, 6, 1, 3, 5), attributeNatural(CODE, ASC)
			);
			assertTieOrder(
				evita, route, List.of(5, 3, 1, 6, 2), List.of(5, 3, 1, 6, 4, 2), attributeNatural(CODE, DESC)
			);
		}

		/** A second attribute in the sorter chain leaves the first attribute's ties in primary-key order. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(TIE_DATA_SET)
		@DisplayName("The first attribute's direction decides ties with a second attribute present")
		void shouldIgnoreSecondAttributeWhenFirstTies(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertTieOrder(
				evita, route, List.of(2, 6, 1, 3, 5), List.of(2, 4, 6, 1, 3, 5),
				attributeNatural(CODE, ASC), attributeNatural(RANK, ASC)
			);
			assertTieOrder(
				evita, route, List.of(5, 3, 1, 6, 2), List.of(5, 3, 1, 6, 4, 2),
				attributeNatural(CODE, DESC), attributeNatural(RANK, DESC)
			);
		}

		/** A compound uses all its elements before breaking a tie by primary key. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(TIE_DATA_SET)
		@DisplayName("Equal compound tuples follow the ordering direction")
		void shouldOrderEqualCompoundValuesByPrimaryKey(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertTieOrder(
				evita, route, List.of(6, 2, 1, 3, 5), List.of(4, 6, 2, 1, 3, 5),
				attributeNatural(CODE_AND_RANK, ASC)
			);
			assertTieOrder(
				evita, route, List.of(5, 3, 1, 2, 6), List.of(5, 3, 1, 2, 6, 4),
				attributeNatural(CODE_AND_RANK, DESC)
			);
		}

		/**
		 * Verifies the complete order first in the live scope and then when both scopes contribute records.
		 *
		 * @param evita the fixture engine
		 * @param route the required execution path
		 * @param liveExpected expected product keys in the live scope
		 * @param allExpected expected product keys across both scopes
		 * @param ordering the constraints under `orderBy`
		 */
		private void assertTieOrder(
			@Nonnull Evita evita,
			@Nonnull PlanPreference route,
			@Nonnull List<Integer> liveExpected,
			@Nonnull List<Integer> allExpected,
			@Nonnull OrderConstraint... ordering
		) {
			assertOrder(evita, route, liveExpected, route.filter(PRODUCT_KEYS, scope(Scope.LIVE)), ordering);
			assertOrder(evita, route, allExpected, route.filter(PRODUCT_KEYS, scope(Scope.values())), ordering);
		}
	}

	/** Checks whether the ascending sorter can use original keys in a query with no collection. */
	@Nested
	@DisplayName("Mixed-scope catalog ordering")
	class CatalogOrderTest {

		/** A leading key limited to live records must leave the archived record behind the live product. */
		@Test
		@UseDataSet(CATALOG_DATA_SET)
		@DisplayName("Scoped ascending key keeps the live product ahead of the archived category")
		void shouldKeepCatalogScopeBeforeSecondaryCode(@Nonnull Evita evita) {
			assertEquals(
				List.of(new EntityReference(PRODUCT, 9), new EntityReference(CATEGORY, 1)),
				queryCatalogOrder(evita, inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC)))
			);
		}

		/** The unscoped key orders by original keys, reversing the masked order assigned to A and then Z. */
		@Test
		@UseDataSet(CATALOG_DATA_SET)
		@DisplayName("Unscoped ascending key orders the original keys across collections")
		void shouldOrderCatalogEntitiesByOriginalKey(@Nonnull Evita evita) {
			assertEquals(
				List.of(new EntityReference(CATEGORY, 1), new EntityReference(PRODUCT, 9)),
				queryCatalogOrder(evita, entityPrimaryKeyNatural(ASC))
			);
		}
	}

	/**
	 * Queries the mixed-scope catalog by its two globally unique codes.
	 *
	 * @param evita the engine serving the catalog fixture
	 * @param keyOrder the scoped or unscoped key order
	 * @return the ordered catalog references
	 */
	@Nonnull
	private static List<EntityReference> queryCatalogOrder(@Nonnull Evita evita, @Nonnull OrderConstraint keyOrder) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(
				query(
					filterBy(scope(Scope.LIVE, Scope.ARCHIVED), attributeInSet(CODE, "A", "Z")),
					orderBy(keyOrder, attributeNatural(CODE))
				),
				EntityReference.class
			).getRecordData();
		});
	}

	/**
	 * Plans the supplied orders over the live products of the fixture and returns the sorter types in chain order.
	 *
	 * @param evita the engine serving the shared fixture
	 * @param query the product query to plan
	 * @return the simple names of the planned sorter types
	 */
	@Nonnull
	private static List<String> plannedSorterNames(@Nonnull Evita evita, @Nonnull Query query) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final EntityCollection products = catalog.getCollectionForEntityInternal(PRODUCT).orElseThrow();
		final GlobalEntityIndex live = products.getGlobalIndex();
		final GlobalEntityIndex archived = products.getGlobalArchiveIndexIfExists().orElseThrow();
		final QueryPlanningContext context = new QueryPlanningContext(
			catalog, products, null,
			new EvitaRequest(query.normalizeQuery(), OffsetDateTime.now(), EntityReference.class, null),
			Map.of(live.getIndexKey(), live, archived.getIndexKey(), archived),
			Map.of(live.getPrimaryKey(), live, archived.getPrimaryKey(), archived),
			NoCacheSupervisor.INSTANCE
		);
		return QueryPlanner.planQuery(context).getSorters().stream()
			.map(sorter -> sorter.getClass().getSimpleName())
			.toList();
	}

	/** Checks when an ascending product key can be handled by the existing default sorter. */
	@Nested
	@DisplayName("Planned sorter types")
	class SorterPlanTest {

		/** A terminal key uses the default sorter whether it stands alone or follows an attribute. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Terminal ascending keys reuse the existing default sorter")
		void shouldReuseDefaultSorterForTerminalAscendingKey(@Nonnull Evita evita) {
			assertEquals(List.of("NoSorter"), plannedSorterNames(evita, query(collection(PRODUCT))));
			assertEquals(
				List.of("NoSorter"),
				plannedSorterNames(evita, query(collection(PRODUCT), orderBy(entityPrimaryKeyNatural(ASC))))
			);
			assertEquals(
				List.of("PrefetchedRecordsSorter", "PreSortedRecordsSorter", "NoSorter"),
				plannedSorterNames(evita, query(collection(PRODUCT), orderBy(
					attributeNatural(CODE), entityPrimaryKeyNatural(ASC)
				)))
			);
		}

		/** A key before an attribute occupies the first position of the chain without a second default sorter. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A leading ascending key is the first sorter")
		void shouldPlanAscendingKeyAtItsDeclaredPosition(@Nonnull Evita evita) {
			final List<String> expected = List.of(
				"AscendingPrimaryKeySorter", "PrefetchedRecordsSorter", "PreSortedRecordsSorter"
			);
			assertEquals(expected, plannedSorterNames(evita, query(collection(PRODUCT), orderBy(
				entityPrimaryKeyNatural(ASC), attributeNatural(CODE)
			))));
			assertEquals(expected, plannedSorterNames(evita, query(collection(PRODUCT), orderBy(
				inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC)), attributeNatural(CODE)
			))));
			assertEquals(expected, plannedSorterNames(evita, query(collection(PRODUCT), orderBy(
				inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC), attributeNatural(CODE))
			))));
		}

		/** A key ending the chain stays terminal in a scope container, with the preceding order inside or outside. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A terminal ascending key inside a scope container reuses the default sorter")
		void shouldReuseDefaultSorterForTerminalKeyInScopeContainer(@Nonnull Evita evita) {
			final List<String> expected = List.of("PrefetchedRecordsSorter", "PreSortedRecordsSorter", "NoSorter");
			assertEquals(expected, plannedSorterNames(evita, query(collection(PRODUCT), orderBy(
				attributeNatural(CODE), inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC))
			))));
			assertEquals(expected, plannedSorterNames(evita, query(collection(PRODUCT), orderBy(
				inScope(Scope.LIVE, attributeNatural(CODE), entityPrimaryKeyNatural(ASC))
			))));
		}

		/** Scoped and segmented orders can leave matches for the outer default sorter. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Scoped and segmented ascending keys keep the outer default sorter")
		void shouldKeepDefaultAfterScopedOrSegmentedKey(@Nonnull Evita evita) {
			assertEquals(List.of("ScopedSorter", "NoSorter"), plannedSorterNames(evita, query(
				collection(PRODUCT), filterBy(scope(Scope.values())),
				orderBy(inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC)))
			)));
			assertEquals(List.of("SegmentSorter", "NoSorter"), plannedSorterNames(evita, query(
				collection(PRODUCT), orderBy(segments(segment(orderBy(entityPrimaryKeyNatural(ASC)), limit(2))))
			)));
		}
	}

	/** Checks ascending key precedence in the shared nested sorting paths. */
	@Nested
	@DisplayName("Order precedence in nested queries")
	class NestedOrderTest {

		/** Root siblings have codes in the opposite order from their keys. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Hierarchy siblings use the leading key")
		void shouldOrderHierarchySiblingsByLeadingKey(@Nonnull Evita evita) {
			final List<Integer> keys = evita.queryCatalog(TEST_CATALOG, session -> {
				final EvitaResponse<EntityReference> response = session.query(
					query(
						collection(CATEGORY),
						require(hierarchyOfSelf(
							orderBy(entityPrimaryKeyNatural(ASC), attributeNatural(CODE)), fromRoot("tree")
						))
					),
					EntityReference.class
				);
				return Objects.requireNonNull(response.getExtraResult(Hierarchy.class))
					.getSelfHierarchy("tree").stream()
					.map(level -> level.entity().getPrimaryKeyOrThrowException())
					.toList();
			});
			assertEquals(List.of(1, 2), keys);
		}

		/** A facet's reverse code order would swap both facets if the leading key were ignored. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Facet summary uses the leading key")
		@SuppressWarnings("removal")
		void shouldOrderFacetsByLeadingKey(@Nonnull Evita evita) {
			final List<Integer> keys = evita.queryCatalog(TEST_CATALOG, session -> {
				final EvitaResponse<EntityReference> response = session.query(
					query(
						collection(OWNER),
						filterBy(entityPrimaryKeyInSet(5)),
						require(facetSummaryOfReference(
							BRAND, FacetStatisticsDepth.COUNTS,
							orderBy(entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC))
						))
					),
					EntityReference.class
				);
				return Objects.requireNonNull(response.getExtraResult(FacetSummary.class))
					.getReferenceGroupStatistics(BRAND).getFacetStatistics().stream()
					.map(facet -> facet.getFacetEntity().getPrimaryKeyOrThrowException())
					.toList();
			});
			assertEquals(List.of(1, 2), keys);
		}

		/** Owner 4 sorts before owner 3 only when brand 1 supplies its rank of 1 in place of brand 2's rank of 3. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Pick-first target selection uses the leading key")
		void shouldPickTargetByLeadingKey(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			final List<Integer> keys = evita.queryCatalog(TEST_CATALOG, session -> {
				final EvitaResponse<EntityReference> response = session.query(
					query(
						collection(OWNER),
						filterBy(route.filter(new int[]{3, 4}, entityPrimaryKeyInSet(3, 4))),
						orderBy(referenceProperty(
							BRAND,
							pickFirstByEntityProperty(entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)),
							attributeNatural(RANK)
						)),
						require(queryTelemetry(), route.debug())
					),
					EntityReference.class
				);
				route.assertTaken(response);
				return response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList();
			});
			assertEquals(List.of(4, 3), keys, route.name());
		}

		/**
		 * The leading key visits the block of brand 1, which only owner 4 of the two queried owners references, first;
		 * brand 2's higher code would put owner 3, whose rank in that block is lower, first if the key were ignored.
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Traversal block order uses the leading key")
		void shouldTraverseTargetsByLeadingKey(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			final List<Integer> keys = evita.queryCatalog(TEST_CATALOG, session -> {
				final EvitaResponse<EntityReference> response = session.query(
					query(
						collection(OWNER),
						filterBy(route.filter(new int[]{3, 4}, entityPrimaryKeyInSet(3, 4))),
						orderBy(referenceProperty(
							BRAND,
							traverseByEntityProperty(entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)),
							attributeNatural(RANK)
						)),
						require(queryTelemetry(), route.debug())
					),
					EntityReference.class
				);
				route.assertTaken(response);
				return response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList();
			});
			assertEquals(List.of(4, 3), keys, route.name());
		}

		/** The entity order must rank both rows before the descending reference rank is considered. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Fetched references rank both rows by the scoped entity key")
		void shouldRankFetchedReferencesByScopedEntityKey(@Nonnull Evita evita) {
			assertFetchedReferenceOrder(
				evita, 2, List.of(1, 2),
				entityProperty(inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)))
			);
		}

		/** The group order also ranks both groups before the descending reference rank is considered. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Fetched references rank both rows by the scoped group key")
		void shouldRankFetchedReferencesByScopedGroupKey(@Nonnull Evita evita) {
			assertFetchedReferenceOrder(
				evita, 2, List.of(1, 2),
				entityGroupProperty(inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)))
			);
		}

		/** Group 2's higher code and its row's higher rank would put it first if the group key were ignored. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Fetched references rank both rows by the group key")
		void shouldRankFetchedReferencesByUnscopedGroupKey(@Nonnull Evita evita) {
			assertFetchedReferenceOrder(
				evita, 2, List.of(1, 2),
				entityGroupProperty(entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC))
			);
		}

		/** The two archived targets fall through to their descending reference ranks. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A live target key only ranks the live target")
		void shouldLeaveArchivedTargetForReferenceRank(@Nonnull Evita evita) {
			assertFetchedReferenceOrder(
				evita, 6, List.of(7, 8, 6),
				entityProperty(inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)))
			);
		}

		/** The two archived groups fall through to the descending reference ranks of their rows. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A live group key only ranks the live group")
		void shouldLeaveArchivedGroupForReferenceRank(@Nonnull Evita evita) {
			assertFetchedReferenceOrder(
				evita, 6, List.of(7, 8, 6),
				entityGroupProperty(inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)))
			);
		}

		/**
		 * The key places only the live brands at its position, so the archived brands 6 and 8 do not interleave with
		 * them. An order by the entity key counts every row as ranked, so the archived brands follow in key order and
		 * the descending reference rank never applies.
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A leading entity key ranks the live targets ahead of the archived ones")
		void shouldRankLiveTargetsByLeadingEntityKeyAheadOfArchivedOnes(@Nonnull Evita evita) {
			assertFetchedReferenceOrder(
				evita, 8, List.of(1, 2, 7, 6, 8),
				entityProperty(entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC))
			);
		}

		/** The exact key places brand 7, and archived brands 6 and 8 still reach descending reference rank. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("An ascending middle key ranks the remaining live references by key")
		void shouldRankRemainingFetchedReferencesByMiddleAscendingKey(@Nonnull Evita evita) {
			assertFetchedReferenceOrder(
				evita, 8, List.of(7, 1, 2, 8, 6),
				entityProperty(inScope(
					Scope.LIVE, entityPrimaryKeyExact(7), entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)
				))
			);
		}

		/** Owner 6 gets rank 3 from its live brand and rank 1 if its archived brand is picked instead. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Pick-first target selection leaves the archived target after the live target")
		void shouldPreferLiveTargetWithLeadingKey(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			final List<Integer> keys = evita.queryCatalog(TEST_CATALOG, session -> {
				final EvitaResponse<EntityReference> response = session.query(
					query(
						collection(OWNER),
						filterBy(route.filter(new int[]{6, 7}, entityPrimaryKeyInSet(6, 7))),
						orderBy(referenceProperty(
							BRAND,
							pickFirstByEntityProperty(entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)),
							attributeNatural(RANK)
						)),
						require(queryTelemetry(), route.debug())
					),
					EntityReference.class
				);
				route.assertTaken(response);
				return response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList();
			});
			assertEquals(List.of(7, 6), keys, route.name());
		}
	}

	/**
	 * Fetches one live owner's brand references with a descending reference rank as the secondary order.
	 *
	 * @param evita the engine serving the shared fixture
	 * @param ownerKey the primary key of the live owner to fetch
	 * @param expected the brand keys in the expected order
	 * @param keyOrder the scoped entity or group key order
	 */
	private static void assertFetchedReferenceOrder(
		@Nonnull Evita evita,
		int ownerKey,
		@Nonnull List<Integer> expected,
		@Nonnull OrderConstraint keyOrder
	) {
		final List<Integer> keys = evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = session.queryOneSealedEntity(query(
				collection(OWNER),
				filterBy(entityPrimaryKeyInSet(ownerKey)),
				require(entityFetch(referenceContent(BRAND, orderBy(keyOrder, attributeNatural(RANK, DESC)))))
			)).orElseThrow();
			return owner.getReferences(BRAND).stream().map(ReferenceContract::getReferencedPrimaryKey).toList();
		});
		assertEquals(expected, keys);
	}

	/** Checks slices using offsets into the filtered result and into the default fallback. */
	@Nested
	@DisplayName("Filtered strips")
	class FilteredStripTest {

		/** Offsets count only keys matching the filter, including at the tail and just past it. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Leading ascending key slices the matched keys")
		void shouldSliceFilteredAscendingKeys(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			final OrderConstraint key = entityPrimaryKeyNatural(ASC);
			final OrderConstraint code = attributeNatural(CODE);
			assertStrip(evita, route, 1, List.of(2, 4), key, code);
			assertStrip(evita, route, 3, List.of(5), key, code);
			assertStrip(evita, route, 4, List.of(), key, code);
		}

		/** The default sorter receives the archived matches and the offset left by the two live keys. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Scoped ascending key leaves the archived tail to the default sorter")
		void shouldSlicePastScopedAscendingKeys(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			final OrderConstraint scopedKey = inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC));
			assertStrip(evita, route, 1, List.of(4, 2), scopedKey);
			assertStrip(evita, route, 3, List.of(5), scopedKey);
		}
	}

	/**
	 * Checks a strip of size two over the four products with codes A or C, including both scopes.
	 *
	 * @param evita the engine serving the shared fixture
	 * @param route the required execution path
	 * @param offset the zero-based start of the strip
	 * @param expected the expected product keys in the strip
	 * @param ordering the constraints under `orderBy`
	 */
	private static void assertStrip(
		@Nonnull Evita evita,
		@Nonnull PlanPreference route,
		int offset,
		@Nonnull List<Integer> expected,
		@Nonnull OrderConstraint... ordering
	) {
		final EvitaResponse<EntityReference> response = evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(
				query(
					collection(PRODUCT),
					filterBy(route.filter(PRODUCT_KEYS, scope(Scope.values()), attributeInSet(CODE, "A", "C"))),
					orderBy(ordering),
					require(strip(offset, PAGE_SIZE), queryTelemetry(), route.debug())
				),
				EntityReference.class
			);
		});
		route.assertTaken(response);
		assertEquals(4, response.getTotalRecordCount());
		assertEquals(expected, response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList());
	}

	/** Covers entity primary-key ordering before, after and independently of other orders. */
	@Nested
	@DisplayName("Order precedence across pages")
	class OrderPrecedenceTest {

		/** The exact key places product 3, then the ascending key ranks the remaining live products. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("An ascending middle key orders the remaining live products")
		void shouldOrderRemainingProductsByMiddleAscendingKey(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			final int[] keys = {1, 3, 6};
			assertOrder(
				evita, route, List.of(3, 1, 6),
				route.filter(keys, scope(Scope.LIVE), entityPrimaryKeyInSet(keys)),
				entityPrimaryKeyExact(3), entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)
			);
		}

		/** The ascending key serves the rest of the live scope and leaves archived keys for descending code order. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("An ascending middle key ranks only the live products within an ordering scope")
		void shouldOrderRemainingProductsByScopedMiddleKey(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertOrder(
				evita, route, List.of(3, 1, 4, 6, 5, 2),
				inScope(
					Scope.LIVE, entityPrimaryKeyExact(3), entityPrimaryKeyNatural(ASC), attributeNatural(CODE, DESC)
				),
				attributeNatural(CODE, DESC)
			);
		}

		/** The scoped key fills the first segment with live records and leaves archived keys for the next segment. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("A scoped ascending middle key preserves the segment boundary")
		void shouldKeepSegmentBoundaryWithScopedMiddleKey(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertOrder(
				evita, route, List.of(3, 1, 4, 6, 5, 2),
				segments(
					segment(
						orderBy(
							entityPrimaryKeyExact(3),
							inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC)),
							attributeNatural(CODE, DESC)
						),
						limit(4)
					),
					segment(orderBy(entityPrimaryKeyNatural(DESC)))
				)
			);
		}

		/** A leading ascending key accounts for every product before the attribute can sort. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Ascending key before an attribute")
		void shouldKeepAscendingKeyBeforeAttribute(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertOrder(evita, route, List.of(1, 2, 3, 4, 5, 6), entityPrimaryKeyNatural(ASC), attributeNatural(CODE));
		}

		/** A following reference order must also leave every product in ascending key order. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Ascending key before a reference order")
		void shouldKeepAscendingKeyBeforeReferenceOrder(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertOrder(
				evita, route, List.of(1, 2, 3, 4, 5, 6),
				entityPrimaryKeyNatural(ASC), referenceProperty(BRAND, attributeNatural(RANK))
			);
		}

		/** The scope-narrowed key takes precedence for live products and leaves archived products for the fallback. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Ascending key before an attribute within the live scope")
		void shouldKeepAscendingKeyBeforeScopedAttribute(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertOrder(
				evita, route, List.of(1, 3, 4, 6, 5, 2),
				inScope(Scope.LIVE, entityPrimaryKeyNatural(ASC), attributeNatural(CODE)),
				entityPrimaryKeyNatural(DESC)
			);
		}

		/** A single ascending key order uses the default ascending result. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Ascending key alone")
		void shouldOrderByAscendingKeyAlone(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertOrder(evita, route, List.of(1, 2, 3, 4, 5, 6), entityPrimaryKeyNatural(ASC));
		}

		/** A trailing ascending key retains the attribute's precedence and the ascending order of its ties. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Attribute before the ascending key")
		void shouldKeepAttributeBeforeAscendingKey(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertOrder(evita, route, List.of(2, 4, 3, 1, 5, 6), attributeNatural(CODE), entityPrimaryKeyNatural(ASC));
		}

		/** A descending key already accounts for every product ahead of the attribute order. */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Descending key before an attribute")
		void shouldKeepDescendingKeyBeforeAttribute(@Nonnull PlanPreference route, @Nonnull Evita evita) {
			assertOrder(evita, route, List.of(6, 5, 4, 3, 2, 1), entityPrimaryKeyNatural(DESC), attributeNatural(CODE));
		}

		/**
		 * Ordering by the referenced key uses the brand keys and preserves the owner-key order of each block. Every
		 * product references a brand, so the referenced key places all of them and the rank order after it places
		 * none: a later order receives only the entities the earlier ones could not place and never refines their ties.
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PlanPreference.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Ascending referenced key before a reference attribute")
		void shouldKeepAscendingReferencedKeyBeforeReferenceAttribute(
			@Nonnull PlanPreference route, @Nonnull Evita evita
		) {
			assertOrder(
				evita, route, List.of(2, 4, 3, 6, 1, 5),
				referenceProperty(BRAND, entityPrimaryKeyNatural(ASC), attributeNatural(RANK))
			);
		}
	}
}
