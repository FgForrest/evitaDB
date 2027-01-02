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

import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.core.Evita;
import io.evitadb.core.cache.FormulaCacheTestSessions;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.OrFormula;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.PriceBetweenFormula;
import io.evitadb.core.query.algebra.price.termination.PriceFilteringEnvelopeContainer;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric.PREFETCHED;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares admitting-arm price order and computed filter nodes with and without the formula cache.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Formula cache keeps price ordering on the admitting `or` arm")
@Tag(ENGINE)
@Tag(CACHE)
@Tag(QUERY)
@Tag(PRICE)
class FormulaCachePriceArmSortingTest extends FormulaCacheScenarioSupport {
	/** Catalog populated identically in both engines. */
	private static final String CATALOG = "priceArms";
	/** Number of executions per shape, order and hit verification rate on the cache-enabled engine. */
	private static final int RUNS = 3;
	/** Products the arms admit: the multiples of three up to 200. */
	private static final int ADMITTED = 66;

	/**
	 * Compares order and memo presence after each run, including the first execution that can use warmed entries.
	 *
	 * @param shape shape of the filter and execution route
	 * @param order price ordering to compare
	 * @param sampling cache hit verification rate: zero disables sampling, one verifies every hit
	 */
	@DisplayName("cached runs match the ordered keys and computed plan nodes")
	@ParameterizedTest(name = "{0}, {1}, hit verification {2}")
	@MethodSource("scenarios")
	void shouldMatchUncachedPriceOrderAndComputedPlan(
		@Nonnull Shape shape, @Nonnull OrderConstraint order, int sampling
	) {
		start(sampling);
		populatePriceArms(shape);
		final Query query = Query.query(
			collection("product"), filterBy(arms(shape)), orderBy(order),
			require(
				page(1, 1000), queryTelemetry(plan()),
				debug(shape.bodyCount > 0 ? DebugMode.PREFER_PREFETCHING : DebugMode.PREFER_INDEX_SCAN)
			)
		);
		final Set<Integer> sources = new LinkedHashSet<>();
		final Set<Integer> sorterReads = new LinkedHashSet<>();
		final Execution expected = execute(this.disabled, query, shape);
		final Map<String, FormulaPlan> expectedNodes = expected.nodes();
		findSorterReads(expected.filter(), expectedNodes.get("root"), expectedNodes, List.of(),
			false, sources, sorterReads);
		final int[] expectedKeys = expected.orderedKeys();
		assertEquals(
			shape == Shape.ALL_BODIES ? 2 : ADMITTED, expectedKeys.length,
			() -> "Unexpected admitted keys: " + Arrays.toString(expectedKeys)
		);
		if (order.getName().equals("priceNatural")) {
			// Product 102 sells at its vip price (182), ahead of product 99 at its basic price (199).
			final List<Integer> positions = Arrays.stream(expectedKeys).boxed().toList();
			assertTrue(positions.indexOf(102) < positions.indexOf(99), "The oracle did not use the admitting arm");
		}
		assertShape(shape, expectedNodes);
		assertTrue(sources.size() > 1, "The fixture must exercise multiple selling sources");
		assertTrue(sorterReads.size() > sources.size(), "The fixture must exercise enclosing arm reads");

		final List<Executable> observations = new ArrayList<>();
		for (int run = 1; run <= RUNS; run++) {
			final int execution = run;
			observations.add(() -> {
				final long hitsBefore = cacheStatistics().hits();
				final Execution actual = execute(this.enabled, query, shape);
				final long hitsAfter = cacheStatistics().hits();
				assertAll(
					"run " + execution,
					() -> assertArrayEquals(expectedKeys, actual.orderedKeys(), "ordered keys"),
					() -> assertMemoPresence(expectedNodes, actual.nodes(), sorterReads, sources,
						sampling == 0 && execution > 1),
					() -> {
						if (execution > 1) {
							assertTrue(hitsAfter > hitsBefore, "the warmed run did not hit the cache");
						}
					}
				);
			});
		}
		observations.add(() -> assertEquals(0, cacheStatistics().mismatches(), "A verified hit differed"));
		assertAll(observations);
	}

	/**
	 * Executes the normal planner and captures types from the same filter that emits the telemetry.
	 *
	 * @param engine engine serving the query
	 * @param query query to execute
	 * @param shape shape that determines the expected number of prefetched bodies
	 * @return ordered keys and the filter paired with its telemetry positions
	 */
	@Nonnull
	private static Execution execute(@Nonnull Evita engine, @Nonnull Query query, @Nonnull Shape shape) {
		final Catalog catalog = (Catalog) engine.getCatalogInstanceOrThrowException(CATALOG);
		try (final EvitaSession session = FormulaCacheTestSessions.readOnly(engine, CATALOG)) {
			final QueryPlan plan = QueryPlanner.planQuery(
				catalog.getCollectionForEntityInternal("product").orElseThrow().createQueryContext(
					new EvitaRequest(query.normalizeQuery(), MOMENT, EntityReference.class, null), session
				)
			);
			final EvitaResponse<EntityReference> response = plan.execute(
				null, count -> assertEquals(shape.bodyCount, count, "prefetched body count")
			);
			return new Execution(response.getPrimaryKeys(), plan.getFilter(), planPositions(response, shape));
		}
	}

	/**
	 * Supplies the price orders and both cache verification rates for each supported fixture.
	 *
	 * @return the test cases
	 */
	@Nonnull
	private static Stream<Arguments> scenarios() {
		return Arrays.stream(Shape.values()).flatMap(shape ->
			(shape == Shape.ONE_BODY ?
				Stream.<OrderConstraint>of(priceNatural(ASC)) :
				Stream.<OrderConstraint>of(priceNatural(ASC), priceDiscount(ASC, "reference"))
			).flatMap(order -> Stream.of(Arguments.of(shape, order, 0), Arguments.of(shape, order, 1)))
		);
	}

	/**
	 * Loads the common products and any extra state needed to produce the designated plan.
	 *
	 * @param shape filter shape whose price indexes or unique attribute are needed
	 */
	private void populatePriceArms(@Nonnull Shape shape) {
		if (shape != Shape.EMPTY_SUPERSET && shape.bodyCount == 0) {
			populate(CATALOG, true);
			return;
		}
		populate(CATALOG, false);
		change(CATALOG, session -> {
			if (shape == Shape.EMPTY_SUPERSET) {
				session.upsertEntity(
					session.getEntity("product", 3, priceContentAll()).orElseThrow().openForWrite()
						.setPrice(
							100, "expired", CZK, null, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN,
							DateTimeRange.between(MOMENT.minusDays(8), MOMENT.minusDays(7)), true
						)
				);
			} else {
				session.getCatalogSchema().openForWrite()
					.withAttribute("lookup", Integer.class, attr -> attr.uniqueGlobally().nullable())
					.updateVia(session);
				session.defineEntitySchema("product").withGlobalAttribute("lookup").updateVia(session);
				// The dated arm sees only the basic prices of these two rows. The list-priority arm can
				// still select the undated query's vip price for product 102.
				final DateTimeRange expired = DateTimeRange.between(MOMENT.minusDays(8), MOMENT.minusDays(7));
				for (final int key : new int[]{99, 102}) {
					final SealedEntity existing = session.getEntity("product", key, priceContentAll()).orElseThrow();
					final EntityBuilder product = existing.openForWrite();
					for (final PriceContract price : existing.getPrices(CZK)) {
						if (!"basic".equals(price.priceList())) {
							product.setPrice(
								price.priceId(), price.priceList(), price.currency(), price.innerRecordId(),
								price.priceWithoutTax(), price.taxRate(), price.priceWithTax(), expired, true
							);
						}
					}
					session.upsertEntity(product);
				}
				for (int key : shape == Shape.ONE_BODY ? new int[]{3} : new int[]{99, 102}) {
					session.upsertEntity(
						session.getEntity("product", key, attributeContentAll()).orElseThrow().openForWrite()
							.setAttribute("lookup", key)
					);
				}
			}
			session.goLiveAndClose();
		});
	}

	/**
	 * Creates differently priced arms and any additional predicate needed by the shape.
	 *
	 * @param shape filter shape to build
	 * @return the disjunction of the priced arms and optional unique lookup
	 */
	@Nonnull
	private static FilterConstraint arms(@Nonnull Shape shape) {
		if (shape == Shape.ALL_BODIES) {
			// Even when the lookup loads both matching bodies, it does not supply a conjunctive filter superset.
			return or(
				and(attributeEquals("rank", 99L), priceInCurrency(CZK), priceValidIn(MOMENT)),
				and(attributeEquals("rank", 102L), priceInCurrency(CZK), priceInPriceLists("vip", "basic")),
				attributeInSet("lookup", 99, 102)
			);
		}
		if (shape == Shape.ONE_BODY) {
			// The required lookup loads one body; the index sort still has to order all admitted rows.
			return or(
				and(rankInArm(1, 100), priceInCurrency(CZK), priceValidIn(MOMENT)),
				and(rankInArm(101, 200), priceInCurrency(CZK), priceInPriceLists("vip", "basic")),
				attributeEquals("lookup", 3)
			);
		}
		final String[] preferredLists = switch (shape) {
			case EMPTY_DIFFERENCE -> new String[]{"vip", "basic", "reference"};
			case EMPTY_SUPERSET -> new String[]{"vip", "basic", "expired"};
			default -> new String[]{"vip", "basic"};
		};
		final FilterConstraint preferred = arm(101, 200, preferredLists);
		if (shape == Shape.SHARED_SOURCE) {
			return or(arm(1, 49, "basic"), arm(50, 100, "basic"), preferred);
		}
		return or(arm(1, 100, "basic"), preferred);
	}

	/**
	 * Builds a priced arm over products with a single ordinary price per list.
	 *
	 * @param from first candidate key, inclusive
	 * @param to last candidate key, inclusive
	 * @param lists price lists in selling priority order
	 * @return the product key and price predicates for the arm
	 */
	@Nonnull
	private static FilterConstraint arm(int from, int to, @Nonnull String... lists) {
		return and(
			entityPrimaryKeyInSet(multiplesOfThree(from, to)), priceInCurrency(CZK), priceInPriceLists(lists),
			priceValidIn(MOMENT)
		);
	}

	/**
	 * Selects the same candidates as a priced arm without registering a primary key prefetch superset.
	 *
	 * @param from first candidate key, inclusive
	 * @param to last candidate key, inclusive
	 * @return the indexed rank predicate
	 */
	@Nonnull
	private static FilterConstraint rankInArm(int from, int to) {
		final Long[] ranks = Arrays.stream(multiplesOfThree(from, to)).map(Integer::longValue).toArray(Long[]::new);
		return attributeInSet("rank", ranks);
	}

	/**
	 * Checks body loading separately from the index-filtering route and indexes the executed plan by child position.
	 *
	 * @param response result carrying the executed formula plan
	 * @param shape shape that determines whether entity bodies are required
	 * @return nodes by their path from the root, including back-reference positions
	 */
	@Nonnull
	private static Map<String, FormulaPlan> planPositions(
		@Nonnull EvitaResponse<EntityReference> response, @Nonnull Shape shape
	) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry, "The query must return telemetry");
		assertEquals(shape.bodyCount > 0, PlanPreference.prefetched(response), "EXECUTION_PREFETCH phase");
		assertEquals(OptionalLong.of(0L), telemetry.getMetric(PREFETCHED), "The filter must run on indexes");
		final FormulaPlan root = telemetry.getPlan();
		assertNotNull(root, "The query must publish the executed filter plan");
		final Map<String, FormulaPlan> positions = new LinkedHashMap<>();
		putPositions(root, "root", positions);
		return positions;
	}

	/**
	 * Records the path to each telemetry node without expanding shared nodes a second time.
	 *
	 * @param node node occupying the current position
	 * @param path path of zero-based child indices from the root
	 * @param positions destination keyed by path
	 */
	private static void putPositions(
		@Nonnull FormulaPlan node, @Nonnull String path, @Nonnull Map<String, FormulaPlan> positions
	) {
		positions.put(path, node);
		for (int i = 0; i < node.children().size(); i++) {
			putPositions(node.children().get(i), path + "/" + i, positions);
		}
	}

	/**
	 * Finds source reads and the roots of their enclosing Boolean arms using the executed formula types.
	 * The price envelope's inner disjunctions implement price priority and do not create Boolean arms.
	 *
	 * @param formula typed node at the current position
	 * @param position corresponding telemetry node or back reference
	 * @param positions all positions for resolving shared nodes
	 * @param arms IDs of the enclosing Boolean arm roots
	 * @param inEnvelope whether discovery is inside a price envelope
	 * @param sources IDs of the shallow selling-price sources
	 * @param reads IDs of the nodes whose memos the sorter reads
	 */
	private static void findSorterReads(
		@Nonnull Formula formula, @Nonnull FormulaPlan position, @Nonnull Map<String, FormulaPlan> positions,
		@Nonnull List<Integer> arms, boolean inEnvelope, @Nonnull Set<Integer> sources, @Nonnull Set<Integer> reads
	) {
		final FormulaPlan node = resolve(position, positions);
		if (formula instanceof FilteredPriceRecordAccessor) {
			if (inEnvelope) {
				sources.add(node.id());
				reads.add(node.id());
				reads.addAll(arms);
			} else if (formula instanceof SelectionFormula selection) {
				final Formula delegate = selection.getDelegate();
				final Formula envelope = delegate instanceof PriceBetweenFormula ?
					delegate.getInnerFormulas()[0] : delegate;
				if (envelope instanceof PriceFilteringEnvelopeContainer) {
					sources.add(node.id());
					reads.add(node.id());
					reads.add(node.children().getFirst().id());
					reads.addAll(arms);
				}
			}
			return;
		}
		final boolean withinEnvelope = inEnvelope || formula instanceof PriceFilteringEnvelopeContainer;
		final Formula[] children = formula.getInnerFormulas();
		assertEquals(children.length, node.children().size(), "children at plan node " + node.id());
		for (int i = 0; i < children.length; i++) {
			final FormulaPlan child = node.children().get(i);
			final List<Integer> childArms;
			if (!withinEnvelope && formula instanceof OrFormula) {
				childArms = new ArrayList<>(arms);
				childArms.add(child.id());
			} else {
				childArms = arms;
			}
			findSorterReads(children[i], child, positions, childArms, withinEnvelope, sources, reads);
		}
	}

	/**
	 * Compares sorter-visible memos and accounts for every skipped computation below a restored node.
	 *
	 * @param expected nodes from the cache-disabled plan
	 * @param actual nodes from the cache-enabled plan
	 * @param reads IDs of the arm roots, sources and selection delegates inspected by sorting
	 * @param sources IDs of the price sources where replay must end
	 * @param requireSavings whether this is a warmed run without hit verification
	 */
	private static void assertMemoPresence(
		@Nonnull Map<String, FormulaPlan> expected, @Nonnull Map<String, FormulaPlan> actual,
		@Nonnull Set<Integer> reads, @Nonnull Set<Integer> sources, boolean requireSavings
	) {
		assertEquals(expected.keySet(), actual.keySet(), "filter plan positions");
		final Set<Integer> belowRestored = new HashSet<>();
		final Set<Integer> belowRestoredSource = new HashSet<>();
		for (final FormulaPlan node : actual.values()) {
			if (node.resultCount() != null && Objects.equals(node.actualCost(), 0L)) {
				final Set<Integer> descendants = sources.contains(node.id()) ? belowRestoredSource : belowRestored;
				for (final FormulaPlan child : node.children()) {
					collectDescendants(child, actual, descendants);
				}
			}
		}
		belowRestored.addAll(belowRestoredSource);

		final List<String> unexpected = new ArrayList<>();
		final List<String> differentReads = new ArrayList<>();
		final List<String> unexplained = new ArrayList<>();
		final List<String> savedBelowSources = new ArrayList<>();
		expected.forEach((position, node) -> {
			final FormulaPlan other = actual.get(position);
			assertEquals(node.description(), other.description(), "formula at " + position);
			assertEquals(node.id(), other.id(), "instance at " + position);
			assertEquals(node.refTo(), other.refTo(), "back reference at " + position);
			if (node.isReference() || (node.resultCount() == null) == (other.resultCount() == null)) {
				return;
			}
			final String label = position + " " + node.description();
			if (node.resultCount() == null) {
				unexpected.add(label);
			} else {
				if (!belowRestored.contains(node.id())) {
					unexplained.add(label);
				}
				if (belowRestoredSource.contains(node.id())) {
					savedBelowSources.add(label);
				}
			}
			if (reads.contains(node.id())) {
				differentReads.add(label);
			}
		});
		assertAll(
			() -> assertTrue(unexpected.isEmpty(), () -> "unexpected computations: " + unexpected),
			() -> assertTrue(differentReads.isEmpty(), () -> "sorter memo presence differs: " + differentReads),
			() -> assertTrue(unexplained.isEmpty(), () -> "missing outside restored subtrees: " + unexplained),
			() -> assertTrue(!requireSavings || !savedBelowSources.isEmpty(), "no work saved below a restored source")
		);
	}

	/**
	 * Records the reachable formula identities, following back references without revisiting shared subtrees.
	 *
	 * @param position root of the subtree to record
	 * @param positions all positions in this telemetry plan
	 * @param descendants destination for the subtree's formula IDs
	 */
	private static void collectDescendants(
		@Nonnull FormulaPlan position, @Nonnull Map<String, FormulaPlan> positions, @Nonnull Set<Integer> descendants
	) {
		final FormulaPlan node = resolve(position, positions);
		if (descendants.add(node.id())) {
			for (final FormulaPlan child : node.children()) {
				collectDescendants(child, positions, descendants);
			}
		}
	}

	/**
	 * Confirms that the oracle actually contains the intended subtraction or shared price source.
	 *
	 * @param shape expected plan shape
	 * @param positions nodes of the uncached plan by position
	 */
	private static void assertShape(@Nonnull Shape shape, @Nonnull Map<String, FormulaPlan> positions) {
		if (shape == Shape.EMPTY_DIFFERENCE || shape == Shape.EMPTY_SUPERSET) {
			final String fallback = shape == Shape.EMPTY_DIFFERENCE ? "basic" : "expired";
			final FormulaPlan difference = positions.values().stream()
				.filter(node -> node.description() != null &&
					node.description().startsWith("WITH PRICE IN " + fallback + " WHEN NO PRICE EXISTS"))
				.filter(node -> Objects.equals(0, node.resultCount()))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Missing computed empty price difference for " + fallback));
			final FormulaPlan superset = resolve(difference.children().get(1), positions);
			assertNotNull(superset.resultCount(), "The fallback superset ran first");
			if (shape == Shape.EMPTY_SUPERSET) {
				assertEquals(0, superset.resultCount(), "The empty fallback must skip the higher-priority operand");
			} else {
				assertTrue(superset.resultCount() > 0, "The fallback superset must be non-empty");
				assertNotNull(
					resolve(difference.children().getFirst(), positions).resultCount(),
					"The higher-priority operand must also be computed"
				);
			}
		} else if (shape == Shape.SHARED_SOURCE) {
			assertTrue(
				positions.values().stream().filter(FormulaPlan::isReference)
					.map(node -> resolve(node, positions))
					.anyMatch(node -> "TRANSLATE PRICE ID TO ENTITY ID".equals(node.description()) &&
						node.resultCount() != null),
				"The filter must reuse a computed selling source under more than one parent"
			);
		}
	}

	/**
	 * Resolves the canonical telemetry node for an operand that may be shared.
	 *
	 * @param node operand as emitted under its parent
	 * @param positions all positions in the same telemetry plan
	 * @return the node that carries the operand's memo state
	 */
	@Nonnull
	private static FormulaPlan resolve(@Nonnull FormulaPlan node, @Nonnull Map<String, FormulaPlan> positions) {
		return node.isReference() ?
			positions.values().stream().filter(it -> !it.isReference() && it.id() == node.refTo())
				.findFirst().orElseThrow() : node;
	}

	/**
	 * An executed query paired with the filter that emitted its telemetry.
	 *
	 * @param orderedKeys primary keys in the sorted response
	 * @param filter typed root of the executed filter
	 * @param nodes telemetry nodes by child position
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	private record Execution(
		@Nonnull int[] orderedKeys, @Nonnull Formula filter, @Nonnull Map<String, FormulaPlan> nodes
	) {}

	/**
	 * Price ordering scenarios compared with the uncached engine.
	 *
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	private enum Shape {
		TWO_ARMS(0), EMPTY_DIFFERENCE(0), EMPTY_SUPERSET(0), SHARED_SOURCE(0), ONE_BODY(1), ALL_BODIES(2);

		/** Number of bodies the required prefetch order loads before filtering. */
		private final int bodyCount;

		/**
		 * Defines the body loading expectation for the scenario.
		 *
		 * @param bodyCount expected number of bodies loaded before filtering
		 */
		Shape(int bodyCount) {
			this.bodyCount = bodyCount;
		}
	}

	/**
	 * Lists the multiples of three in a range; the fixture gives those products one price per list.
	 *
	 * @param from first candidate key, inclusive
	 * @param to last candidate key, inclusive
	 * @return the multiples of three between both bounds
	 */
	@Nonnull
	private static Integer[] multiplesOfThree(int from, int to) {
		final List<Integer> keys = new ArrayList<>();
		for (int key = from; key <= to; key++) {
			if (key % 3 == 0) {
				keys.add(key);
			}
		}
		return keys.toArray(Integer[]::new);
	}
}
