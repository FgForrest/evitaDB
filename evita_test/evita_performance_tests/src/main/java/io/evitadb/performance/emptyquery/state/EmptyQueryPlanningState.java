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

package io.evitadb.performance.emptyquery.state;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.performance.setup.EvitaCatalogSetup;
import lombok.Getter;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.core.query.QueryPlanner.CONSTRAINT_CHECK_INDEX_DESCRIPTION;

/**
 * Seeds two facet group collections with the same schema, one empty and one populated. Groups reference facets,
 * facets reach values through the bidirectional `facet` and `facetValues` references, and values reference items.
 * The query follows those references to filter groups by item and sorts the groups by `order`.
 *
 * {@link #target} chooses the owner collection and the item used by the filter.
 *
 * - `EMPTY_COLLECTION` queries the empty group collection with an item that matches facets.
 * - `EMPTY_RESULT` queries the populated group collection with an item that matches facets referenced by no group.
 * - `MATCHING` queries the populated group collection with an item that matches facets referenced by groups.
 *
 * {@link #referencedSize} controls the facet count. {@link #fetch} selects entity references or group and facet
 * content fetched through a filtered `referenceContent`. Trial setup uses `queryTelemetry()` once to check the
 * result count. For empty targets it requires a planning pass over empty indexes. It rejects nested query
 * planning and nested filter execution throughout `EMPTY_COLLECTION` telemetry and within that pass for
 * `EMPTY_RESULT`.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@State(org.openjdk.jmh.annotations.Scope.Benchmark)
public class EmptyQueryPlanningState implements EvitaCatalogSetup {
	private static final String CATALOG_NAME = "emptyQueryPlanning";
	public static final String ITEM = "Item";
	public static final String FACET = "Facet";
	public static final String FACET_VALUE = "FacetValue";
	/** Owner collection that holds no entity. */
	public static final String GROUP_EMPTY = "FacetGroup";
	/** Owner collection with the same schema, populated. */
	public static final String GROUP_POPULATED = "FacetGroupPopulated";
	private static final String REF_FACETS = "facets";
	private static final String REF_FACET = "facet";
	private static final String REF_FACET_VALUES = "facetValues";
	private static final String REF_ITEMS = "items";
	private static final String ATTR_VISIBLE = "visible";
	private static final String ATTR_ORDER = "order";
	/** Values per facet. */
	private static final int VALUES_PER_FACET = 2;
	/** Number of items available for facet values to reference in round-robin order. */
	private static final int ITEM_COUNT = 1_000;
	/** Owners in the populated collection. */
	private static final int GROUP_COUNT = 200;
	/** References to odd-numbered facets per group. */
	private static final int FACETS_PER_GROUP = 5;
	private static final String COUNTERPART = "counterpart rewrite of reference";

	@Param({"EMPTY_COLLECTION", "EMPTY_RESULT", "MATCHING"})
	public String target;

	/** Number of facets (the referenced collection the nested queries are planned over). */
	@Param({"1000", "100000"})
	public int referencedSize;

	@Param({"NONE", "REFERENCE_CONTENT"})
	public String fetch;

	private Evita evita;
	@Getter private EvitaSessionContract session;
	@Getter private Query query;

	/**
	 * Builds the catalog and prepares the measured query, then verifies this cell with telemetry.
	 */
	@Setup(Level.Trial)
	public void setUp() {
		this.evita = createEmptyEvitaInstance(CATALOG_NAME);
		this.evita.updateCatalog(CATALOG_NAME, session -> {
			session.defineEntitySchema(ITEM).withoutGeneratedPrimaryKey().updateVia(session);
			session.defineEntitySchema(FACET)
				.withoutGeneratedPrimaryKey()
				.withAttribute(ATTR_VISIBLE, Boolean.class, whichIs -> whichIs.filterableInScope(Scope.values()))
				.withAttribute(ATTR_ORDER, Integer.class, whichIs -> whichIs.sortableInScope(Scope.values()))
				.updateVia(session);
			session.defineEntitySchema(FACET_VALUE)
				.withoutGeneratedPrimaryKey()
				.withReferenceToEntity(
					REF_FACET, FACET, Cardinality.ZERO_OR_ONE,
					whichIs -> whichIs.indexedForFilteringAndPartitioningInScope(Scope.values())
				)
				.withReferenceToEntity(
					REF_ITEMS, ITEM, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs.indexedForFilteringAndPartitioningInScope(Scope.values())
				)
				.updateVia(session);
			session.defineEntitySchema(FACET)
				.withReflectedReferenceToEntity(
					REF_FACET_VALUES, FACET_VALUE, REF_FACET,
					whichIs -> whichIs.indexedForFilteringAndPartitioningInScope(Scope.values())
				)
				.updateVia(session);
			for (final String group : List.of(GROUP_EMPTY, GROUP_POPULATED)) {
				session.defineEntitySchema(group)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTR_ORDER, Integer.class, whichIs -> whichIs.sortableInScope(Scope.values()))
					.withReferenceToEntity(
						REF_FACETS, FACET, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs.indexedForFilteringAndPartitioningInScope(Scope.values())
					)
					.updateVia(session);
			}

			for (int item = 1; item <= ITEM_COUNT; item++) {
				session.createNewEntity(ITEM, item).upsertVia(session);
			}
			for (int facet = 1; facet <= this.referencedSize; facet++) {
				session.createNewEntity(FACET, facet)
					.setAttribute(ATTR_VISIBLE, true)
					.setAttribute(ATTR_ORDER, facet)
					.upsertVia(session);
			}
			int valuePk = 1;
			for (int facet = 1; facet <= this.referencedSize; facet++) {
				for (int v = 0; v < VALUES_PER_FACET; v++) {
					session.createNewEntity(FACET_VALUE, valuePk)
						.setReference(REF_FACET, facet)
						.setReference(REF_ITEMS, 1 + (valuePk - 1) % ITEM_COUNT)
						.upsertVia(session);
					valuePk++;
				}
			}
			// owners reference facets of odd primary key only, so that an item reached only through facets of even
			// primary key matches facets but no owner
			for (int group = 1; group <= GROUP_COUNT; group++) {
				final EntityBuilder builder = session.createNewEntity(GROUP_POPULATED, group)
					.setAttribute(ATTR_ORDER, group);
				for (int f = 0; f < FACETS_PER_GROUP; f++) {
					final int facet = 1 + 2 * (((group - 1) * FACETS_PER_GROUP + f) % (this.referencedSize / 2));
					builder.setReference(REF_FACETS, facet);
				}
				builder.upsertVia(session);
			}
		});

		this.session = this.evita.createReadOnlySession(CATALOG_NAME);
		this.query = createQuery(false);
		checkCell();
	}

	/**
	 * Closes the query session and the trial's embedded catalog.
	 */
	@TearDown(Level.Trial)
	public void tearDown() {
		try {
			if (this.session != null) {
				this.session.close();
			}
		} finally {
			if (this.evita != null) {
				this.evita.close();
			}
		}
	}

	/**
	 * Returns the item used by the filter. Item 1 first appears on facet 1, which groups reference. Item 3 first
	 * appears on facet 2, which no group references. Each additional value for the same item is `ITEM_COUNT` values
	 * away, so the facet primary key advances by an even number.
	 *
	 * @return primary key of the item for this cell
	 */
	private int itemPk() {
		return "EMPTY_RESULT".equals(this.target) ? 3 : 1;
	}

	/**
	 * @return group collection queried by this cell
	 */
	@Nonnull
	private String ownerCollection() {
		return switch (this.target) {
			case "EMPTY_COLLECTION" -> GROUP_EMPTY;
			case "EMPTY_RESULT", "MATCHING" -> GROUP_POPULATED;
			default -> throw new GenericEvitaInternalError("Unknown target `" + this.target + "`.");
		};
	}

	/**
	 * Builds the nested reference query for this cell.
	 *
	 * @param withTelemetry whether to collect query telemetry for the setup check
	 * @return query for this cell
	 */
	@Nonnull
	private Query createQuery(boolean withTelemetry) {
		final int itemPk = itemPk();
		final List<RequireConstraint> require = new ArrayList<>();
		if (withTelemetry) {
			require.add(queryTelemetry());
		}
		switch (this.fetch) {
			case "NONE" -> {
			}
			case "REFERENCE_CONTENT" -> require.add(
				entityFetch(
					attributeContent(ATTR_ORDER),
					referenceContent(
						REF_FACETS,
						filterBy(
							entityHaving(
								referenceHaving(
									REF_FACET_VALUES,
									entityHaving(referenceHaving(REF_ITEMS, entityPrimaryKeyInSet(itemPk)))
								)
							)
						),
						entityFetch(attributeContent(ATTR_ORDER))
					)
				)
			);
			default -> throw new GenericEvitaInternalError("Unknown fetch `" + this.fetch + "`.");
		}
		return query(
			collection(ownerCollection()),
			filterBy(
				referenceHaving(
					REF_FACETS,
					entityHaving(
						referenceHaving(
							REF_FACET_VALUES,
							entityHaving(
								and(
									referenceHaving(REF_FACET, entityHaving(attributeEquals(ATTR_VISIBLE, true))),
									referenceHaving(REF_ITEMS, entityPrimaryKeyInSet(itemPk))
								)
							)
						)
					)
				)
			),
			orderBy(attributeNatural(ATTR_ORDER)),
			require.isEmpty() ? null : require(require.toArray(RequireConstraint[]::new))
		);
	}

	/**
	 * Checks the cell's result and telemetry, and prints whether the counterpart rewrite occurred.
	 */
	private void checkCell() {
		final EvitaResponse<EntityClassifier> response = this.session.query(createQuery(true), EntityClassifier.class);
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		if (telemetry == null) {
			throw new GenericEvitaInternalError("The cell's query returned no telemetry.");
		}
		final String tree = telemetry.toString();
		final int total = response.getTotalRecordCount();
		final boolean emptyTarget = !"MATCHING".equals(this.target);
		final List<QueryTelemetry> emptyIndexPass = findEmptyIndexPass(telemetry);
		final boolean constraintCheck = !emptyIndexPass.isEmpty();
		final boolean counterpart = tree.contains(COUNTERPART);
		final int nestedPlans = countPhase(telemetry, QueryPhase.PLANNING_NESTED_QUERY);
		final int nestedExecutions = countPhase(telemetry, QueryPhase.EXECUTION_FILTER_NESTED_QUERY);
		final int nestedPlansInEmptyIndexPass = emptyIndexPass.stream()
			.mapToInt(step -> countPhase(step, QueryPhase.PLANNING_NESTED_QUERY))
			.sum();
		final int nestedExecutionsInEmptyIndexPass = emptyIndexPass.stream()
			.mapToInt(step -> countPhase(step, QueryPhase.EXECUTION_FILTER_NESTED_QUERY))
			.sum();
		final List<String> mismatches = new ArrayList<>();

		if (emptyTarget ? total != 0 : total <= 0) {
			mismatches.add("expected " + (emptyTarget ? "zero" : "a positive") + " total record count, got " + total);
		}
		if (emptyTarget) {
			if (!constraintCheck) {
				mismatches.add("missing plan over empty indexes");
			}
			final boolean emptyCollection = "EMPTY_COLLECTION".equals(this.target);
			final int checkedPlans = emptyCollection ? nestedPlans : nestedPlansInEmptyIndexPass;
			final int checkedExecutions = emptyCollection ? nestedExecutions : nestedExecutionsInEmptyIndexPass;
			final String scope = emptyCollection ? "in telemetry" : "in the pass over empty indexes";
			if (checkedPlans != 0) {
				mismatches.add("found " + checkedPlans + " PLANNING_NESTED_QUERY steps " + scope);
			}
			if (checkedExecutions != 0) {
				mismatches.add("found " + checkedExecutions + " EXECUTION_FILTER_NESTED_QUERY steps " + scope);
			}
		}
		System.out.println(
			"[EmptyQueryPlanningState] target=" + this.target + " owner=" + ownerCollection() +
				" referencedSize=" + this.referencedSize + " facetValues=" + this.referencedSize * VALUES_PER_FACET +
				" items=" + ITEM_COUNT + " populatedOwners=" + GROUP_COUNT + " fetch=" + this.fetch +
				" total=" + total + " constraintCheck=" + constraintCheck + " counterpart=" + counterpart +
				" nestedPlans=" + nestedPlans + " nestedExecutions=" + nestedExecutions +
				" nestedPlansInEmptyIndexPass=" + nestedPlansInEmptyIndexPass +
				" nestedExecutionsInEmptyIndexPass=" + nestedExecutionsInEmptyIndexPass
		);
		if (!mismatches.isEmpty()) {
			throw new GenericEvitaInternalError(
				"Cell " + this.target + "/" + this.referencedSize + "/" + this.fetch +
					" does not have its expected shape: " + String.join("; ", mismatches) + "\n" + tree
			);
		}
	}

	/**
	 * Finds the top-level constraint check. The planner marks the filter step and records the sort and extra-result
	 * planning immediately after it as siblings.
	 *
	 * @param telemetry root of the query telemetry
	 * @return the steps of the empty-index pass, or an empty list if no pass was recorded
	 */
	@Nonnull
	private static List<QueryTelemetry> findEmptyIndexPass(@Nonnull QueryTelemetry telemetry) {
		final List<QueryTelemetry> planningSteps = telemetry.getSteps().stream()
			.filter(step -> step.getOperation() == QueryPhase.PLANNING)
			.findFirst()
			.map(QueryTelemetry::getSteps)
			.orElse(List.of());
		final List<QueryTelemetry> pass = new ArrayList<>();
		for (final QueryTelemetry step : planningSteps) {
			final QueryPhase operation = step.getOperation();
			if (pass.isEmpty()) {
				if (operation == QueryPhase.PLANNING_FILTER &&
					Arrays.asList(step.getArguments()).contains(CONSTRAINT_CHECK_INDEX_DESCRIPTION)) {
					pass.add(step);
				}
			} else if (operation == QueryPhase.PLANNING_SORT ||
				operation == QueryPhase.PLANNING_EXTRA_RESULT_FABRICATION) {
				pass.add(step);
			} else {
				break;
			}
		}
		return pass;
	}

	/**
	 * Counts occurrences of a phase throughout a telemetry subtree.
	 *
	 * @param step current telemetry node
	 * @param phase phase to count
	 * @return number of matching steps
	 */
	private static int countPhase(@Nonnull QueryTelemetry step, @Nonnull QueryPhase phase) {
		int count = step.getOperation() == phase ? 1 : 0;
		for (final QueryTelemetry child : step.getSteps()) {
			count += countPhase(child, phase);
		}
		return count;
	}
}
