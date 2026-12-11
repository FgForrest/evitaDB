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

package io.evitadb.api.functional.reference;

import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.query.filter.GroupHaving;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.core.Evita;
import io.evitadb.core.exception.ReferenceComponentNotIndexedException;
import io.evitadb.core.exception.ReferenceNotIndexedException;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.api.SessionTraits.SessionFlags.DRY_RUN;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.FacetStatisticsDepth.COUNTS;
import static io.evitadb.api.query.require.StatisticsType.CHILDREN_COUNT;
import static io.evitadb.api.query.require.StatisticsType.QUERIED_ENTITY_COUNT;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FACET;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies schema refusals and scoped histogram slots for empty and populated owner collections.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(FACET)
class EmptyQueryReferenceValidationFunctionalTest {
	/** Dataset without owner rows. */
	private static final String EMPTY = "emptyOwnersForReferenceValidation";
	/** Dataset with matching owner rows. */
	private static final String POPULATED = "populatedOwnersForReferenceValidation";
	/** Refusal for the hierarchy reference without an index in the live scope. */
	private static final String UNINDEXED_TREE_MESSAGE =
		"Reference with name `badTree` in entity `Leaf` is not indexed in scope `LIVE` and cannot be " +
			"filtered by. Filtering by without index would be slow.";

	/**
	 * Defines all schemas and target rows without adding owner rows.
	 *
	 * @param evita database for the empty fixture
	 */
	@DataSet(value = EMPTY, destroyAfterClass = true)
	void setUpEmpty(@Nonnull Evita evita) {
		setUp(evita, false);
	}

	/**
	 * Adds matching owners to the same target fixture.
	 *
	 * @param evita database for the populated fixture
	 */
	@DataSet(value = POPULATED, destroyAfterClass = true)
	void setUpPopulated(@Nonnull Evita evita) {
		setUp(evita, true);
	}

	/**
	 * Index selection in the nested leaf query must refuse its unindexed hierarchy reference.
	 *
	 * @param surface query clause containing the nested predicate
	 * @param empty database without owner rows
	 * @param populated database with matching owner rows
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {
		"summary", "summary group", "facet declaration", "segment", "summary order", "hierarchy parent",
		"hierarchy root", "hierarchy statistics", "hierarchy content", "histogram selector",
		"traversal ordering", "pick-first predicate", "summary group order"
	})
	void shouldRefuseNestedUnindexedHierarchy(
		@Nonnull String surface,
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final FilterConstraint invalid = hierarchyWithinRoot("badTree");
		final FilterConstraint valid = hierarchyWithinRoot("goodTree");
		final Query control = surfaceQuery(surface, valid);
		assertEquals(0, execute(empty, control).getTotalRecordCount());
		assertTrue(execute(populated, control).getTotalRecordCount() > 0);
		final Query query = surfaceQuery(surface, invalid);
		final ReferenceNotIndexedException populatedRefusal = assertThrowsExactly(
			ReferenceNotIndexedException.class, () -> execute(populated, query)
		);
		assertEquals(UNINDEXED_TREE_MESSAGE, populatedRefusal.getMessage());
		final ReferenceNotIndexedException emptyRefusal = assertThrowsExactly(
			ReferenceNotIndexedException.class, () -> execute(empty, query)
		);
		assertEquals(UNINDEXED_TREE_MESSAGE, emptyRefusal.getMessage());
	}

	/**
	 * An empty owner's histogram must report the same missing schema component.
	 *
	 * @param empty database without owner rows
	 * @param populated database with matching owner rows
	 */
	@Test
	void shouldKeepHistogramGroupComponentRefusal(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final Query query = query(collection("Product"), filterBy(
			referenceHaving("brand", entityPrimaryKeyInSet(1, 2)),
			histogramHaving(
				"componentCheckedHistogram", "score", 1, 10, groupHaving(attributeEquals("slot", "same"))
			)
		), require(entityFetch()));
		assertEquals(0, execute(empty, query).getTotalRecordCount());
		assertEquals(2, execute(populated, query).getTotalRecordCount());
		final String populatedMessage = histogramRefusalWithoutGroupComponent(populated, query);
		assertTrue(populatedMessage.contains("`groupHaving(entityPrimaryKeyInSet(7))`"));
		assertTrue(populatedMessage.contains("REFERENCED_GROUP_ENTITY"));
		assertEquals(populatedMessage, histogramRefusalWithoutGroupComponent(empty, query));
	}

	/**
	 * One selector can address two distinct histogram slots when evaluated in separate scopes.
	 *
	 * @param empty database without owner rows
	 * @param populated database with matching owner rows
	 */
	@Test
	void shouldAcceptSameHistogramGroupSelectorForDifferentScopedGroups(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final GroupHaving group = groupHaving(attributeEquals("slot", "same"));
		final Query query = query(collection("Product"), filterBy(
			scope(Scope.LIVE, Scope.ARCHIVED),
			referenceHaving("scopedHistogram", attributeBetween("scopedValue", 0, 10)),
			inScope(Scope.LIVE, histogramHaving("scopedHistogram", "value", 1, 6, group)),
			inScope(Scope.ARCHIVED, histogramHaving("scopedHistogram", "value", 8, 10, group))
		), require(entityFetch(), referenceSummaryOfReferenceWithHistograms(
			"scopedHistogram", COUNTS, null, null, histogramStatistics(5, "value")
		)));
		final EvitaResponse<SealedEntity> populatedAnswer = execute(populated, query);
		assertEquals(List.of(10, 11, 12), populatedAnswer.getRecordData().stream()
			.map(SealedEntity::getPrimaryKey).toList());
		final ReferenceSummary summary = populatedAnswer.getExtraResult(ReferenceSummary.class);
		assertNotNull(summary);
		assertEquals(2, summary.getReferenceGroupStatistics("scopedHistogram", 7)
			.getHistogramStatistics("value").getOverallCount());
		assertEquals(1, summary.getReferenceGroupStatistics("scopedHistogram", 8)
			.getHistogramStatistics("value").getOverallCount());
		assertEquals(0, execute(empty, query).getTotalRecordCount());
	}

	/**
	 * Refuses a hierarchy reference used in an explicitly admitted scope in which it lacks an index.
	 *
	 * @param empty database without owner rows
	 * @param populated database with matching owner rows
	 */
	@Test
	void shouldRefuseNestedHierarchyInUnindexedScope(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final FilterConstraint nested = referenceHaving("leaf", entityHaving(
			scope(Scope.LIVE, Scope.ARCHIVED), inScope(Scope.ARCHIVED, hierarchyWithinRoot("goodTree"))
		));
		final Query query = query(collection("Product"),
			filterBy(referenceHaving("brand", entityPrimaryKeyInSet(1, 2))),
			require(entityFetch(), referenceSummaryOfReference("brand", COUNTS, filterBy(nested))));
		final String expected = UNINDEXED_TREE_MESSAGE.replace("badTree", "goodTree").replace("LIVE", "ARCHIVED");
		assertEquals(expected, assertThrowsExactly(ReferenceNotIndexedException.class,
			() -> execute(populated, query)).getMessage());
		assertEquals(expected, assertThrowsExactly(ReferenceNotIndexedException.class,
			() -> execute(empty, query)).getMessage());
	}

	/**
	 * Two equal selectors in one scope address the same histogram slot.
	 *
	 * @param empty database without owner rows
	 * @param populated database with matching owner rows
	 */
	@Test
	void shouldRefuseDuplicateHistogramGroupSelectorsInSameScope(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final GroupHaving group = groupHaving(attributeEquals("slot", "same"));
		final Query query = query(collection("Product"), filterBy(
			scope(Scope.LIVE, Scope.ARCHIVED),
			referenceHaving("scopedHistogram", attributeBetween("scopedValue", 0, 10)),
			inScope(Scope.LIVE, histogramHaving("scopedHistogram", "value", 1, 6, group)),
			inScope(Scope.LIVE, histogramHaving("scopedHistogram", "value", 3, 5, group))
		), require(entityFetch(), referenceSummaryOfReferenceWithHistograms(
			"scopedHistogram", COUNTS, null, null, histogramStatistics(5, "value")
		)));
		final String expected = assertThrowsExactly(
			EvitaInvalidUsageException.class, () -> execute(populated, query)
		).getMessage();
		assertTrue(expected.contains("multiple `histogramHaving` siblings addressing the same group slot"));
		assertEquals(expected, assertThrowsExactly(
			EvitaInvalidUsageException.class, () -> execute(empty, query)
		).getMessage());
	}

	/**
	 * Defines the reference chains and histogram groups used by both owner fixtures.
	 *
	 * @param evita database to populate
	 * @param withOwners whether to insert owner rows
	 */
	private static void setUp(@Nonnull Evita evita, boolean withOwners) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema("Tree").withoutGeneratedPrimaryKey().withHierarchy().updateVia(session);
			session.upsertEntity(session.createNewEntity("Tree", 1));
			session.defineEntitySchema("Leaf").withoutGeneratedPrimaryKey()
				.withReferenceToEntity("badTree", "Tree", Cardinality.ZERO_OR_ONE)
				.withReferenceToEntity("goodTree", "Tree", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("Leaf", 1)
				.setReference("goodTree", 1).setReference("badTree", 1));
			session.defineEntitySchema("Brand").withoutGeneratedPrimaryKey().withHierarchyIndexedInScope(Scope.values())
				.withAttribute("score", Integer.class, attr -> attr.filterable().sortable())
				.withReferenceToEntity("leaf", "Leaf", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("Brand", 1).setAttribute("score", 8)
				.setReference("leaf", 1));
			session.upsertEntity(session.createNewEntity("Brand", 2).setParent(1).setAttribute("score", 5)
				.setReference("leaf", 1));
			session.defineEntitySchema("Group").withoutGeneratedPrimaryKey()
				.withAttribute("slot", String.class, attr -> attr.filterableInScope(Scope.values()))
				.withReferenceToEntity("leaf", "Leaf", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("Group", 7).setAttribute("slot", "same")
				.setReference("leaf", 1));
			session.upsertEntity(session.createNewEntity("Group", 8).setAttribute("slot", "same"));
			session.defineEntitySchema("Product").withoutGeneratedPrimaryKey()
				.withReferenceToEntity("brand", "Brand", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values())
						.indexedWithComponents(ReferenceIndexedComponents.values()).faceted()
						.withGroupTypeRelatedToEntity("Group")
						.bucketed("score", ExpressionFactory.parse("$reference.referencedEntity?.attributes['score']"))
						.withAttribute("rank", Integer.class, attr -> attr.sortable()))
				.withReferenceToEntity("scopedHistogram", "Brand", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values())
						.indexedWithComponentsInScope(Scope.LIVE, ReferenceIndexedComponents.values())
						.indexedWithComponentsInScope(Scope.ARCHIVED, ReferenceIndexedComponents.values())
						.facetedInScope(Scope.values()).withGroupTypeRelatedToEntity("Group")
						.withAttribute("scopedValue", Integer.class, attr -> attr.filterableInScope(Scope.values()))
						.bucketedInScope(Scope.LIVE, "value",
							ExpressionFactory.parse("$reference.attributes['scopedValue']"))
						.bucketedInScope(Scope.ARCHIVED, "value",
							ExpressionFactory.parse("$reference.attributes['scopedValue']")))
				.withReferenceToEntity("componentCheckedHistogram", "Brand", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning()
						.indexedWithComponents(ReferenceIndexedComponents.values())
						.withGroupTypeRelatedToEntity("Group")
						.bucketed("score", ExpressionFactory.parse("$reference.referencedEntity?.attributes['score']")))
				.updateVia(session);
			if (withOwners) {
				session.upsertEntity(session.createNewEntity("Product", 10)
					.setReference("brand", 1, ref -> ref.setGroup("Group", 7).setAttribute("rank", 2))
					.setReference("componentCheckedHistogram", 1, ref -> ref.setGroup("Group", 7))
					.setReference("scopedHistogram", 1,
						ref -> ref.setGroup("Group", 7).setAttribute("scopedValue", 4)));
				session.upsertEntity(session.createNewEntity("Product", 11)
					.setReference("brand", 2, ref -> ref.setGroup("Group", 7).setAttribute("rank", 1))
					.setReference("componentCheckedHistogram", 2, ref -> ref.setGroup("Group", 7))
					.setReference("scopedHistogram", 2,
						ref -> ref.setGroup("Group", 7).setAttribute("scopedValue", 5)));
				session.upsertEntity(session.createNewEntity("Product", 12)
					.setReference("scopedHistogram", 1,
						ref -> ref.setGroup("Group", 8).setAttribute("scopedValue", 9)));
				session.archiveEntity("Product", 12);
			}
			session.archiveEntity("Group", 8);
		});
	}

	/**
	 * Places a nested leaf predicate in the selected query clause.
	 *
	 * @param surface query clause containing the nested predicate
	 * @param leafPredicate filter of the leaf entity
	 * @return owner query
	 */
	@Nonnull
	private static Query surfaceQuery(@Nonnull String surface, @Nonnull FilterConstraint leafPredicate) {
		final FilterConstraint nested = referenceHaving("leaf", entityHaving(leafPredicate));
		final FilterConstraint mandatory = referenceHaving("brand", entityPrimaryKeyInSet(1, 2));
		final FilterConstraint extraFilter = switch (surface) {
			case "hierarchy parent" -> or(hierarchyWithin("brand", nested, having(nested)), entityPrimaryKeyInSet(99));
			case "hierarchy root" -> or(hierarchyWithinRoot("brand", having(nested)), entityPrimaryKeyInSet(99));
			case "histogram selector" -> histogramHaving("brand", "score", 1, 10, groupHaving(nested));
			default -> null;
		};
		final OrderConstraint order = switch (surface) {
			case "segment" -> segmentedBy(referenceHaving("brand", entityHaving(nested)));
			case "traversal ordering" -> referenceProperty("brand", traverseByEntityProperty(segmentedBy(nested)),
				attributeNatural("rank"));
			case "pick-first predicate" -> referenceProperty("brand", pickFirstByEntityProperty(segmentedBy(nested)),
				attributeNatural("rank"));
			default -> null;
		};
		final RequireConstraint extra = switch (surface) {
			case "summary" -> referenceSummaryOfReference("brand", COUNTS, filterBy(nested));
			case "summary group" -> referenceSummaryOfReference("brand", COUNTS, filterGroupBy(nested));
			case "facet declaration" -> facetGroupsConjunction("brand", filterBy(nested));
			case "summary order" -> referenceSummaryOfReference("brand", COUNTS, orderBy(segmentedBy(nested)));
			case "summary group order" ->
				referenceSummaryOfReference("brand", COUNTS, orderGroupBy(segmentedBy(nested)));
			case "hierarchy statistics" ->
				hierarchyOfReference("brand", fromRoot("branches", stopAt(node(filterBy(nested))),
					statistics(CHILDREN_COUNT, QUERIED_ENTITY_COUNT)));
			case "histogram selector" -> referenceSummaryOfReferenceWithHistograms(
				"brand", COUNTS, null, null, histogramStatistics(5, "score")
			);
			default -> null;
		};
		final RequireConstraint fetch = "hierarchy content".equals(surface) ?
			entityFetch(referenceContent("brand", entityFetch(hierarchyContent(stopAt(node(filterBy(nested))))))) :
			entityFetch();
		return query(collection("Product"), filterBy(mandatory, extraFilter), orderBy(order), require(fetch, extra));
	}

	/**
	 * Defines an explicit segment and a fallback with a different order.
	 *
	 * @param predicate filter defining membership in the first segment
	 * @return ordering across both segments
	 */
	@Nonnull
	private static OrderConstraint segmentedBy(@Nonnull FilterConstraint predicate) {
		return segments(
			segment(entityHaving(predicate), orderBy(entityPrimaryKeyNatural(OrderDirection.DESC))),
			segment(orderBy(entityPrimaryKeyNatural(OrderDirection.ASC)))
		);
	}

	/**
	 * Reads records and extra results via the public session.
	 *
	 * @param evita database to query
	 * @param query owner query
	 * @return query response
	 */
	@Nonnull
	private static EvitaResponse<SealedEntity> execute(@Nonnull Evita evita, @Nonnull Query query) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(query, SealedEntity.class);
		});
	}

	/**
	 * Reads the refusal after removing the group index component in a dry-run transaction.
	 *
	 * @param evita database with the original reference schema
	 * @param query owner query using the histogram
	 * @return message from the missing group component refusal
	 */
	@Nonnull
	private static String histogramRefusalWithoutGroupComponent(@Nonnull Evita evita, @Nonnull Query query) {
		final AtomicReference<ReferenceComponentNotIndexedException> refusal = new AtomicReference<>();
		assertThrowsExactly(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
			assertTrue(session.isTransactionOpen());
			session.defineEntitySchema("Product")
				.withReferenceToEntity("componentCheckedHistogram", "Brand", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY))
				.updateVia(session);
			final ReferenceSchemaContract schema = session.getEntitySchemaOrThrowException("Product")
				.getReferenceOrThrowException("componentCheckedHistogram");
			assertNotNull(schema.getHistogramIndexDefinition(Scope.LIVE, "score"));
			assertFalse(schema.getIndexedComponents(Scope.LIVE)
				.contains(ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY));
			refusal.set(assertThrowsExactly(ReferenceComponentNotIndexedException.class,
				() -> session.query(query, SealedEntity.class)));
		}, DRY_RUN));
		assertNotNull(refusal.get());
		return refusal.get().getMessage();
	}
}
