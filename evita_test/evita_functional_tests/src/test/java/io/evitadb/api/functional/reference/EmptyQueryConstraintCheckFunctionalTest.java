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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SessionTraits;
import io.evitadb.api.exception.EntityCollectionRequiredException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.require.FacetGroupRelationLevel;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.extraResult.Hierarchy;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.exception.AttributeNotFilterableException;
import io.evitadb.core.exception.AttributeNotSortableException;
import io.evitadb.core.exception.ReferenceNotIndexedException;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.usage.SchemaCapabilityKey;
import io.evitadb.index.usage.SchemaCapabilityUsageRegistry.UsageEntry;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.verification.VerificationMode;

import javax.annotation.Nonnull;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.evitadb.api.SessionTraits.SessionFlags.DRY_RUN;
import static io.evitadb.api.SessionTraits.SessionFlags.READ_WRITE;
import static io.evitadb.api.functional.reference.EmptyQueryTestSupport.assertSameRefusal;
import static io.evitadb.api.functional.reference.EmptyQueryTestSupport.execute;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY;
import static io.evitadb.api.query.require.FacetStatisticsDepth.COUNTS;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD;
import static org.mockito.Mockito.*;

/**
 * Exercises schema checks of the same reference chain with and without owner rows. The target collections always
 * contain a live brand, tag and marker linked in that order. The populated fixture adds a linked live product and an
 * archived product without reference rows.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Constraint checking for queries with no matches")
@ExtendWith(EvitaParameterResolver.class)
@Execution(SAME_THREAD)
@Tag(ENGINE)
@Tag(REFERENCE)
class EmptyQueryConstraintCheckFunctionalTest {
	private static final String EMPTY = "emptyProducts";
	private static final String POPULATED = "populatedProducts";
	private static final String PRODUCT = "product";
	private static final String BRAND = "brand";
	private static final String TAG = "tag";
	private static final String MARKER = "marker";
	private static final String UNUSED_BRAND = "unusedBrand";
	private static final String UNINDEXED_BRAND = "unindexedBrand";
	private static final String CODE = "code";
	private static final String NOTE = "note";
	private static final String SCORE = "score";
	private static final String CATALOG_REGISTRY = "catalog";
	private static final String MATCH = "match";
	private static final List<String> ENTITY_TYPES = List.of(PRODUCT, BRAND, TAG, MARKER);

	/**
	 * Creates the reference-chain fixture with an empty product collection.
	 */
	@DataSet(value = EMPTY, destroyAfterClass = true)
	void setUpEmptyProducts(@Nonnull Evita evita) {
		setUpCatalog(evita, false);
	}

	/**
	 * Creates the same schemas and reference targets, along with two products.
	 */
	@DataSet(value = POPULATED, destroyAfterClass = true)
	void setUpPopulatedProducts(@Nonnull Evita evita) {
		setUpCatalog(evita, true);
	}

	/**
	 * Verifies the nested translations observable in query telemetry.
	 */
	@Nested
	@DisplayName("Nested planning and execution")
	class Telemetry {

		/**
		 * Requires one schema check for both index selection and the empty pass, with a matching query as a control.
		 *
		 * @param empty catalog with no product rows
		 * @param populated catalog with a matching product
		 */
		@Test
		@DisplayName("Checks a nested filter for empty products without planning or executing it over data")
		void shouldOnlyCheckEntityFilterWhenOwnerCollectionIsEmpty(
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			final Query query = query(
				collection(PRODUCT),
				filterBy(scope(Scope.LIVE), referenceHaving(BRAND, brandHierarchyFilter())),
				require(entityFetch(), queryTelemetry())
			);

			final QueryTelemetry emptyTelemetry = emptyPlanTelemetry(execute(empty, query));
			assertNoNestedDataWork(emptyTelemetry);
			assertTrue(hasPhase(step(emptyTelemetry, QueryPhase.PLANNING_INDEX_USAGE),
				QueryPhase.PLANNING_FILTER_NESTED_QUERY), emptyTelemetry::toString);
			assertFalse(hasPhase(emptyAlternative(emptyTelemetry), QueryPhase.PLANNING_FILTER_NESTED_QUERY),
				emptyTelemetry::toString);

			final EvitaResponse<SealedEntity> populatedResponse = execute(populated, query);
			assertEquals(1, populatedResponse.getTotalRecordCount());
			final QueryTelemetry populatedTelemetry = telemetry(populatedResponse);
			assertTrue(hasPhase(populatedTelemetry, QueryPhase.PLANNING_NESTED_QUERY), populatedTelemetry::toString);
			assertTrue(hasPhase(populatedTelemetry, QueryPhase.EXECUTION_FILTER_NESTED_QUERY),
				populatedTelemetry::toString);
		}

		/**
		 * Hides the nested constraint from index selection and proves the empty pass checks it even though its
		 * reference has real rows. The mandatory unused reference gives index selection an empty candidate.
		 */
		@Test
		@DisplayName("Checks a nested filter of an indexed reference in a discarded plan")
		void shouldOnlyCheckEntityFilterWhenAnotherReferenceProvesTheQueryEmpty(
			@Nonnull @UseDataSet(POPULATED) Evita evita
		) {
			final Query query = query(
				collection(PRODUCT),
				filterBy(
					scope(Scope.LIVE),
					referenceHaving(UNUSED_BRAND, entityPrimaryKeyInSet(1)),
					or(entityPrimaryKeyInSet(2), referenceHaving(BRAND, brandHierarchyFilter()))
				),
				require(entityFetch(), queryTelemetry())
			);
			final QueryTelemetry telemetry = emptyPlanTelemetry(execute(evita, query));
			assertTrue(hasPhase(emptyAlternative(telemetry),
				QueryPhase.PLANNING_FILTER_NESTED_QUERY), telemetry::toString);
			assertNoNestedDataWork(telemetry);
		}

		/**
		 * Verifies that extra-result planning still reaches the row filter and checks it against the populated target.
		 */
		@Test
		@DisplayName("Checks the nested row filter of fetched references on empty products")
		void shouldOnlyCheckReferenceContentFilterWhenOwnerCollectionIsEmpty(
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			final Query query = query(
				collection(PRODUCT),
				filterBy(scope(Scope.LIVE), referenceHaving(BRAND, entityPrimaryKeyInSet(1))),
				require(entityFetch(referenceContent(BRAND, filterBy(brandHierarchyFilter()))), queryTelemetry())
			);
			final QueryTelemetry telemetry = emptyPlanTelemetry(execute(empty, query));
			assertTrue(hasPhase(step(telemetry, QueryPhase.PLANNING_EXTRA_RESULT_FABRICATION),
				QueryPhase.PLANNING_FILTER_NESTED_QUERY), telemetry::toString);
			assertNoNestedDataWork(telemetry);

			final EvitaResponse<SealedEntity> populatedResponse = execute(populated, query);
			assertEquals(1, populatedResponse.getTotalRecordCount());
			final QueryTelemetry populatedTelemetry = telemetry(populatedResponse);
			assertTrue(hasPhase(populatedTelemetry, QueryPhase.PLANNING_NESTED_QUERY), populatedTelemetry::toString);
		}

		/**
		 * The summary's nested tag filter names the archive, which has no tags. Its checked reference filter still
		 * reaches a live marker, and the marker filter must also be checked without a data plan. The query over product
		 * rows plans no nested data query for this filter either - the archive holds no tag index to plan over - so
		 * there is no data-path counterpart to compare with; the test pins that a level below a checked one is never
		 * planned over data.
		 */
		@Test
		@DisplayName("Checks the nested filter of a reference summary through a scope without rows")
		void shouldOnlyCheckSummaryFilterWhenNestedTargetScopeIsEmpty(@Nonnull @UseDataSet(EMPTY) Evita evita) {
			final FilterBy summaryFilter = filterBy(
				referenceHaving(
					TAG,
					entityHaving(
						scope(Scope.ARCHIVED),
						referenceHaving(MARKER, entityHaving(scope(Scope.LIVE), attributeEquals(CODE, MATCH)))
					)
				)
			);
			final Query query = query(
				collection(PRODUCT),
				filterBy(scope(Scope.LIVE), referenceHaving(BRAND, entityPrimaryKeyInSet(1))),
				require(entityFetch(), referenceSummary(summaryFilter), queryTelemetry())
			);
			final QueryTelemetry telemetry = emptyPlanTelemetry(execute(evita, query));
			assertTrue(hasPhase(step(telemetry, QueryPhase.PLANNING_EXTRA_RESULT_FABRICATION),
				QueryPhase.PLANNING_FILTER_NESTED_QUERY), telemetry::toString);
			assertNoNestedDataWork(telemetry);
		}

		/**
		 * Exercises predicates on populated targets reached from filter, ordering and require translations.
		 *
		 * @param surface query clause containing the nested predicate
		 * @param empty catalog with no product rows
		 * @param populated catalog with a matching product
		 */
		@ParameterizedTest
		@ValueSource(strings = {
			"summary", "summary group", "facet relation", "segment", "hierarchy node", "hierarchy content",
			"hierarchy parent filter", "hierarchy root filter", "histogram group", "summary order"
		})
		@DisplayName("Checks predicates without planning or executing nested data queries")
		void shouldOnlyCheckPredicateWhenOwnerCollectionIsEmpty(
			@Nonnull String surface,
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			final Query query = predicateQuery(surface, CODE);
			final Map<String, Map<SchemaCapabilityKey, Long>> emptyBefore = requestedCounts(empty);
			final Map<String, Map<SchemaCapabilityKey, Long>> populatedBefore = requestedCounts(populated);
			final QueryTelemetry emptyTelemetry = emptyPlanTelemetry(execute(empty, query));
			assertNoNestedDataWork(emptyTelemetry);

			final EvitaResponse<SealedEntity> populatedResponse = execute(populated, query);
			assertEquals(1, populatedResponse.getTotalRecordCount());
			final QueryTelemetry populatedTelemetry = telemetry(populatedResponse);
			assertTrue(hasPhase(populatedTelemetry, QueryPhase.PLANNING_NESTED_QUERY), populatedTelemetry::toString);
			assertEquals(requestedCountsSince(populated, populatedBefore), requestedCountsSince(empty, emptyBefore));
		}

		/**
		 * Requires a discarded check to expose its telemetry span without exposing an executable formula tree.
		 *
		 * @param empty catalog with no product rows
		 * @param populated catalog with a matching product
		 */
		@Test
		@DisplayName("Records a formula plan only for data alternatives")
		void shouldOmitFormulaPlanWhenAlternativeOnlyChecksConstraints(
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			final Query query = query(
				collection(PRODUCT),
				filterBy(referenceHaving(BRAND, entityPrimaryKeyInSet(1))),
				require(entityFetch(), queryTelemetry(plan()))
			);
			assertNull(emptyAlternative(emptyPlanTelemetry(execute(empty, query))).getPlan());
			assertTrue(steps(telemetry(execute(populated, query))).anyMatch(
				step -> step.getOperation() == QueryPhase.PLANNING_FILTER_ALTERNATIVE && step.getPlan() != null
			));
		}
	}


	/**
	 * Observes index reads separately from nested-query telemetry.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Tree and partition reads")
	class IndexReads {

		/**
		 * Uses a mandatory unlinked reference to force a check over a populated owner, whose other reference
		 * still has a real partition and a populated target.
		 *
		 * @param surface query clause whose index reads are measured
		 * @param evita catalog holding the matching owner and its reference targets
		 */
		@ParameterizedTest
		@ValueSource(strings = {
			"hierarchy filter", "hierarchy statistics", "hierarchy content", "traversal order", "pick-first order",
			"summary order"
		})
		@DisplayName("Leaves target trees and reference partitions unread during the check")
		void shouldAvoidIndexReadsWhenOwnerFilterCannotMatch(
			@Nonnull String surface,
			@Nonnull @UseDataSet(POPULATED) Evita evita
		) {
			verifyPlanningIndexReads(evita, surface, true, never());
			verifyPlanningIndexReads(evita, surface, false, atLeastOnce());
		}
	}

	/**
	 * Uses the regular planner with a context and target collection that count the measured lookups.
	 *
	 * @param evita catalog holding the collections
	 * @param surface query clause using the target index
	 * @param discard whether a mandatory unlinked reference makes the query enter the empty pass
	 * @param reads expected access count for the target index
	 */
	private static void verifyPlanningIndexReads(
		@Nonnull Evita evita, @Nonnull String surface, boolean discard, @Nonnull VerificationMode reads
	) {
		final FilterConstraint emptyFilter = discard ? referenceHaving(UNUSED_BRAND, entityPrimaryKeyInSet(1)) : null;
		final FilterConstraint hierarchy = "hierarchy filter".equals(surface) ?
			or(hierarchyWithin(BRAND, entityPrimaryKeyInSet(1)), entityPrimaryKeyInSet(99)) : null;
		final OrderConstraint pkOrder = entityPrimaryKeyNatural(OrderDirection.ASC);
		final OrderConstraint order = switch (surface) {
			case "traversal order" -> referenceProperty(
				BRAND, traverseByEntityProperty(pkOrder), entityProperty(pkOrder)
			);
			case "pick-first order" -> referenceProperty(
				BRAND, pickFirstByEntityProperty(pkOrder), entityProperty(pkOrder)
			);
			default -> null;
		};
		final RequireConstraint extra = switch (surface) {
			case "hierarchy statistics" -> hierarchyOfReference(BRAND, fromRoot("tree"));
			case "hierarchy content" -> entityFetch(referenceContent(BRAND, entityFetch(hierarchyContent(
				stopAt(node(filterBy(attributeEquals(CODE, MATCH))))
			))));
			case "summary order" -> referenceSummaryOfReference(BRAND, COUNTS, orderBy(pkOrder));
			default -> null;
		};
		final Query query = query(
			collection(PRODUCT), filterBy(emptyFilter, hierarchy), orderBy(order), require(extra, queryTelemetry())
		);
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		inEngineSession(evita, session -> {
			final EntityCollection target = spy(catalog.getCollectionForEntityInternal(BRAND).orElseThrow());
			final QueryPlanningContext context = spy(planningContext(catalog, query, session));
			doReturn(Optional.of(target)).when(context).getEntityCollection(BRAND);
			QueryPlanner.planQuery(context);
			if (discard) {
				emptyAlternative(context.getTelemetryRoot());
			}

			switch (surface) {
				case "hierarchy filter" -> verify(context, reads).resolvePartitionsOfTargetsForRead(
					any(), any(), eq(Set.of(Scope.LIVE)), any()
				);
				case "traversal order" -> verify(context, reads).splitPartitionsForRead(
					eq(PRODUCT), eq(BRAND), any(), eq(Scope.LIVE)
				);
				case "pick-first order" -> verify(context, reads).getIndexIfExists(
					new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.LIVE, BRAND),
					ReferencedTypeEntityIndex.class
				);
				case "hierarchy statistics", "hierarchy content", "summary order" -> verify(target, reads)
					.getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL, Scope.LIVE));
				default -> throw new IllegalArgumentException("Unsupported query clause " + surface);
			}
		});
	}


	/**
	 * Confirms that checking the predicate of a histogram group does not evaluate its match count.
	 *
	 * @param empty catalog with no product rows
	 * @param populated catalog with a matching product
	 */
	@Test
	@DisplayName("Evaluates the group match count only when planning over data")
	void shouldCheckHistogramGroupWithoutCountingMatchesWhenOwnerCollectionIsEmpty(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final Query query = query(
			collection(PRODUCT),
			filterBy(
				referenceHaving(BRAND, entityPrimaryKeyInSet(1)),
				histogramHaving(BRAND, SCORE, 1, 10, groupHaving(attributeEquals(CODE, "missing")))
			),
			require(entityFetch(), queryTelemetry())
		);
		assertNoNestedDataWork(emptyPlanTelemetry(execute(empty, query)));
		final EvitaInvalidUsageException exception = assertThrowsExactly(
			EvitaInvalidUsageException.class, () -> execute(populated, query)
		);
		assertTrue(exception.getMessage().contains("(got 0 matches)"), exception::getMessage);
	}

	/**
	 * Confirms that two identical selectors still conflict without resolving either one to a group key.
	 *
	 * @param empty catalog with no product rows
	 * @param populated catalog with a matching product
	 */
	@Test
	@DisplayName("Refuses duplicate histogram group selectors without reading the matching group")
	void shouldRefuseDuplicateHistogramGroupSelectorsWhenOwnerCollectionIsEmpty(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final Query query = query(
			collection(PRODUCT),
			filterBy(
				referenceHaving(BRAND, entityPrimaryKeyInSet(1)),
				histogramHaving(BRAND, SCORE, 1, 6, groupHaving(attributeEquals(CODE, MATCH))),
				histogramHaving(BRAND, SCORE, 4, 10, groupHaving(attributeEquals(CODE, MATCH)))
			),
			require(referenceSummaryOfReferenceWithHistograms(BRAND, COUNTS, null, null, histogramStatistics(5, SCORE)))
		);
		assertSameRefusal(
			empty, populated, query, EvitaInvalidUsageException.class, "multiple `histogramHaving` siblings"
		);
	}

	/**
	 * Asks for a hierarchy that is returned independently of whether the owner collection holds rows.
	 *
	 * @param empty catalog whose product collection has no index key
	 */
	@Test
	@DisplayName("Returns the requested hierarchy for a collection without any entity index")
	void shouldReturnHierarchyWhenOwnerCollectionHasNoGlobalIndex(@Nonnull @UseDataSet(EMPTY) Evita empty) {
		final Query query = query(
			collection(PRODUCT),
			filterBy(entityPrimaryKeyInSet(99)),
			require(entityFetch(), hierarchyOfReference(BRAND, LEAVE_EMPTY, fromRoot("tree")), queryTelemetry())
		);
		final Catalog catalog = (Catalog) empty.getCatalogInstanceOrThrowException(TEST_CATALOG);
		inEngineSession(empty, session -> {
			assertFalse(planningContext(catalog, query, session).hasEntityGlobalIndex());
		});
		final EvitaResponse<SealedEntity> response = execute(empty, query);
		assertEquals(0, response.getTotalRecordCount());
		final Hierarchy hierarchy = response.getExtraResult(Hierarchy.class);
		assertNotNull(hierarchy);
		assertEquals(1, hierarchy.getReferenceHierarchy(BRAND, "tree").size());
	}

	/**
	 * The facet relations are memoized in a map that a check does not suspend, so a relation resolved during a check
	 * would decide the relations of a later plan over data in the same context. Both lookups fail in check mode, and
	 * the same lookups outside the check still answer.
	 *
	 * @param evita catalog holding the product collection
	 */
	@Test
	@DisplayName("Refuses to resolve facet relations in check mode")
	void shouldRefuseFacetRelationResolutionInCheckMode(@Nonnull @UseDataSet(POPULATED) Evita evita) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		inEngineSession(evita, session -> {
			final QueryPlanningContext context = planningContext(catalog, query(collection(PRODUCT)), session);
			final ReferenceSchemaContract brand = context.getSchema().getReferenceOrThrowException(BRAND);
			final FacetGroupRelationLevel level = FacetGroupRelationLevel.WITH_DIFFERENT_GROUPS;
			assertThrows(
				GenericEvitaInternalError.class,
				() -> context.runInConstraintCheckMode(() -> context.getFacetRelationType(brand, null, level))
			);
			assertThrows(
				GenericEvitaInternalError.class,
				() -> context.runInConstraintCheckMode(() -> context.isFacetGroupConjunction(brand, null, level))
			);
			assertNotNull(context.getFacetRelationType(brand, null, level));
			assertDoesNotThrow(() -> context.isFacetGroupConjunction(brand, null, level));
		});
	}

	/**
	 * Runs the logic in the engine's own session, which a planning context requires. Only the transaction callback of
	 * a read-write session hands it over, so the session runs dry and keeps nothing.
	 *
	 * @param evita catalog to open the session on
	 * @param logic code planning queries in the session
	 */
	private static void inEngineSession(@Nonnull Evita evita, @Nonnull Consumer<EvitaSessionContract> logic) {
		try (final EvitaSessionContract dryRun = evita.createSession(
			new SessionTraits(TEST_CATALOG, READ_WRITE, DRY_RUN)
		)) {
			((EvitaInternalSessionContract) dryRun).execute(logic);
		}
	}

	/**
	 * Creates a planning context with the collection's real indexes.
	 *
	 * @param catalog catalog supplying the collection and indexes
	 * @param query query whose plan is inspected
	 * @param session open session the context plans in
	 * @return the planning context of the product collection
	 */
	@Nonnull
	private static QueryPlanningContext planningContext(
		@Nonnull Catalog catalog, @Nonnull Query query, @Nonnull EvitaSessionContract session
	) {
		return catalog.getCollectionForEntityInternal(PRODUCT).orElseThrow().createQueryContext(
			new EvitaRequest(query.normalizeQuery(), OffsetDateTime.now(), SealedEntity.class, null), session
		);
	}

	/**
	 * Checks refusal parity in collection filters, reference fetch filters and nested ordering.
	 */
	@Nested
	@DisplayName("Schema refusals")
	class Refusals {

		/**
		 * Checks that removing a managed target inside a transaction causes the same refusal for both owner fixtures.
		 */
		@Test
		@DisplayName("Refuses primary-key filtering after a managed reference target is removed")
		void shouldRefuseManagedPrimaryKeysAfterTargetRemoval(
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			final Query query = query(
				collection(PRODUCT),
				filterBy(referenceHaving(BRAND, entityPrimaryKeyInSet(1))),
				require(entityFetch())
			);
			assertEquals(0, execute(empty, query).getTotalRecordCount());
			assertEquals(1, execute(populated, query).getTotalRecordCount());
			final String populatedMessage = refusalAfterTargetRemoval(populated, query);
			assertEquals(
				"Collection type is required in query in order to compute access entity index!", populatedMessage
			);
			assertEquals(populatedMessage, refusalAfterTargetRemoval(empty, query));
		}

		/**
		 * Checks class and message at each entity filter level.
		 */
		@ParameterizedTest
		@ValueSource(ints = {1, 2, 3})
		@DisplayName("Refuses a non-filterable attribute at the same depth in an empty query")
		void shouldRefuseNestedFilterEquallyWhenOwnerCollectionIsEmpty(
			int depth,
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			assertSameRefusal(
				empty, populated,
				query(
					collection(PRODUCT),
					filterBy(scope(Scope.LIVE), referenceHaving(BRAND, nestedEntityFilter(depth, NOTE))),
					require(entityFetch())
				),
				AttributeNotFilterableException.class, "entity `" + ENTITY_TYPES.get(depth) + "`"
			);
		}

		/**
		 * Checks the same three levels when the reference is filtered as part of a fetch.
		 */
		@ParameterizedTest
		@ValueSource(ints = {1, 2, 3})
		@DisplayName("Refuses a non-filterable attribute at the same depth in a fetched reference")
		void shouldRefuseNestedReferenceContentFilterEquallyWhenOwnerCollectionIsEmpty(
			int depth,
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			assertSameRefusal(
				empty, populated,
				query(
					collection(PRODUCT),
					filterBy(scope(Scope.LIVE), referenceHaving(BRAND, entityPrimaryKeyInSet(1))),
					require(entityFetch(referenceContent(BRAND, filterBy(nestedEntityFilter(depth, NOTE)))))
				),
				AttributeNotFilterableException.class, "entity `" + ENTITY_TYPES.get(depth) + "`"
			);
		}

		/**
		 * Checks that selecting a nested reference by an unsortable target attribute still fails.
		 */
		@Test
		@DisplayName("Refuses an unsortable attribute used to select a nested reference")
		void shouldRefuseNestedOrderingEquallyWhenOwnerCollectionIsEmpty(
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			assertSameRefusal(
				empty, populated,
				query(
					collection(PRODUCT),
					filterBy(scope(Scope.LIVE), referenceHaving(BRAND, entityPrimaryKeyInSet(1))),
					require(
						entityFetch(
							referenceContent(
								BRAND,
								orderBy(
									entityProperty(
										referenceProperty(
											TAG,
											pickFirstByEntityProperty(attributeNatural(NOTE)),
											entityProperty(entityPrimaryKeyNatural(OrderDirection.ASC))
										)
									)
								)
							)
						)
					)
				),
				AttributeNotSortableException.class, "entity `" + TAG + "`"
			);
		}


		/**
		 * Records the refusal produced before the filter visitor would reach the invalid owner attribute.
		 *
		 * @param empty catalog whose product collection has no entity index
		 * @param populated catalog with a matching product
		 */
		@Test
		@DisplayName("Refuses the unindexed hierarchy option before translating the owner attribute")
		void shouldRefuseUnindexedHierarchyOptionBeforeOwnerAttribute(
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			final Query query = query(
				collection(PRODUCT),
				filterBy(attributeEquals(NOTE, MATCH), hierarchyWithin(UNINDEXED_BRAND, entityPrimaryKeyInSet(1))),
				require(entityFetch())
			);
			assertSameRefusal(
				empty, populated, query, ReferenceNotIndexedException.class,
				"Reference with name `" + UNINDEXED_BRAND + "` in entity `" + PRODUCT + "` is not indexed"
			);
		}

		/**
		 * Verifies that every predicate still reaches the schema of its nested target.
		 *
		 * @param surface query clause containing the invalid predicate
		 * @param empty catalog with no product rows
		 * @param populated catalog with matching owners
		 */
		@ParameterizedTest
		@ValueSource(strings = {
			"summary", "summary group", "facet relation", "segment", "hierarchy node", "hierarchy content",
			"hierarchy parent filter", "hierarchy root filter", "histogram group", "summary order"
		})
		@DisplayName("Refuses a non-filterable attribute inside a checked predicate")
		void shouldRefuseInvalidPredicateWhenOwnerCollectionIsEmpty(
			@Nonnull String surface,
			@Nonnull @UseDataSet(EMPTY) Evita empty,
			@Nonnull @UseDataSet(POPULATED) Evita populated
		) {
			assertSameRefusal(
				empty, populated, predicateQuery(surface, NOTE), AttributeNotFilterableException.class,
				"Attribute with name `" + NOTE + "` in entity `" + predicateTarget(surface) + "`"
			);
		}

	}

	/**
	 * Verifies the complete per-collection delta when the same nested filter is used for selection and fetching.
	 */
	@Test
	@DisplayName("Records the same requested capabilities on every collection with and without product rows")
	void shouldCountNestedCapabilitiesEquallyWhenOwnerCollectionIsEmpty(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final FilterConstraint nestedFilter = entityHaving(
			attributeEquals(CODE, MATCH),
			referenceHaving(
				TAG,
				entityHaving(
					attributeEquals(CODE, MATCH), referenceHaving(MARKER, entityHaving(attributeEquals(CODE, MATCH)))
				)
			)
		);
		final Query query = query(
			collection(PRODUCT),
			filterBy(scope(Scope.LIVE), attributeEquals(CODE, MATCH), referenceHaving(BRAND, nestedFilter)),
			require(entityFetch(referenceContent(BRAND, filterBy(nestedFilter))), queryTelemetry())
		);
		final Map<String, Map<SchemaCapabilityKey, Long>> emptyBefore = requestedCounts(empty);
		final Map<String, Map<SchemaCapabilityKey, Long>> populatedBefore = requestedCounts(populated);
		final EvitaResponse<SealedEntity> emptyResponse = execute(empty, query);
		final EvitaResponse<SealedEntity> populatedResponse = execute(populated, query);

		assertEquals(1, populatedResponse.getTotalRecordCount());
		final Map<String, Map<SchemaCapabilityKey, Long>> populatedDelta =
			requestedCountsSince(populated, populatedBefore);
		for (final String entityType : ENTITY_TYPES) {
			assertEquals(1L, populatedDelta.get(entityType).get(
				SchemaCapabilityKey.entityAttribute(CODE, Capability.FILTERABLE, Scope.LIVE)
			), entityType);
		}
		assertEquals(populatedDelta, requestedCountsSince(empty, emptyBefore));
		assertNoNestedDataWork(emptyPlanTelemetry(emptyResponse));
	}


	/**
	 * Compares whole registry deltas for one and three occurrences of the same nested filter in both catalogs.
	 *
	 * @param empty catalog with no product rows
	 * @param populated catalog with a matching product
	 */
	@Test
	@DisplayName("Checks repeated nested filters once and records the same capabilities")
	void shouldCheckRepeatedNestedFilterOnce(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final FilterConstraint nested = entityHaving(attributeEquals(CODE, MATCH));
		final Query once = query(
			collection(PRODUCT), filterBy(referenceHaving(BRAND, nested)), require(entityFetch(), queryTelemetry())
		);
		final Query repeated = query(
			collection(PRODUCT),
			filterBy(
				referenceHaving(BRAND, nested),
				referenceHaving(BRAND, entityPrimaryKeyInSet(1, 2), nested),
				referenceHaving(BRAND, entityPrimaryKeyInSet(1, 3), nested)
			),
			require(entityFetch(), queryTelemetry())
		);
		final Map<String, Map<SchemaCapabilityKey, Long>> expected = capabilityDelta(populated, once, 1);
		assertEquals(1L, expected.get(BRAND).get(
			SchemaCapabilityKey.entityAttribute(CODE, Capability.FILTERABLE, Scope.LIVE)
		));
		assertEquals(expected, capabilityDelta(populated, repeated, 1));
		assertEquals(expected, capabilityDelta(empty, once, 0));
		final Map<String, Map<SchemaCapabilityKey, Long>> before = requestedCounts(empty);
		final QueryTelemetry telemetry = emptyPlanTelemetry(execute(empty, repeated));
		assertEquals(expected, requestedCountsSince(empty, before));
		assertEquals(1, steps(telemetry).filter(
			step -> step.getOperation() == QueryPhase.PLANNING_FILTER_NESTED_QUERY
		).count(), telemetry::toString);
	}

	/**
	 * Runs a query and records the whole change in requested capability counters.
	 *
	 * @param evita catalog to query
	 * @param query query whose capabilities are measured
	 * @param expectedCount expected number of matching owners
	 * @return all nonzero deltas per registry
	 */
	@Nonnull
	private static Map<String, Map<SchemaCapabilityKey, Long>> capabilityDelta(
		@Nonnull Evita evita, @Nonnull Query query, int expectedCount
	) {
		final Map<String, Map<SchemaCapabilityKey, Long>> before = requestedCounts(evita);
		assertEquals(expectedCount, execute(evita, query).getTotalRecordCount());
		return requestedCountsSince(evita, before);
	}

	/**
	 * Uses one reference filter instance in both scopes. Its explicit live target scope gives the check and the real
	 * plan the same nested filter over the same target scope. The archive has an owner but no rows of that reference.
	 */
	@Test
	@DisplayName("A checked reference filter leaves the real translation of the same filter intact")
	void shouldReturnSameOwnersWhenCheckedReferenceFilterPrecedesRealPlan(
		@Nonnull @UseDataSet(POPULATED) Evita evita
	) {
		final FilterConstraint shared = referenceHaving(
			BRAND, entityHaving(scope(Scope.LIVE), attributeEquals(CODE, MATCH))
		);
		final Query query = query(
			collection(PRODUCT),
			filterBy(scope(Scope.ARCHIVED, Scope.LIVE), inScope(Scope.ARCHIVED, shared), inScope(Scope.LIVE, shared)),
			require(entityFetch(), queryTelemetry())
		);
		final Query control = query(
			collection(PRODUCT),
			filterBy(
				scope(Scope.ARCHIVED, Scope.LIVE),
				inScope(Scope.ARCHIVED, entityPrimaryKeyInSet(99)),
				inScope(Scope.LIVE, shared)
			),
			require(entityFetch())
		);
		final EvitaResponse<SealedEntity> response = execute(evita, query);
		final List<Integer> controlKeys = execute(evita, control).getRecordData().stream()
			.map(SealedEntity::getPrimaryKey).toList();
		assertEquals(List.of(1), controlKeys);
		assertEquals(controlKeys, response.getRecordData().stream().map(SealedEntity::getPrimaryKey).toList());
		final QueryTelemetry indexUsage = step(telemetry(response), QueryPhase.PLANNING_INDEX_USAGE);
		assertEquals(
			List.of(QueryPhase.PLANNING_FILTER_NESTED_QUERY, QueryPhase.PLANNING_NESTED_QUERY),
			indexUsage.getSteps().stream().map(QueryTelemetry::getOperation).toList(),
			indexUsage::toString
		);
	}

	/**
	 * Defines the reference-chain schemas and populates the target collections in both fixtures.
	 *
	 * @param evita catalog to initialize
	 * @param withProducts whether to populate the product collection
	 */
	private static void setUpCatalog(@Nonnull Evita evita, boolean withProducts) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(MARKER)
				.withoutGeneratedPrimaryKey()
				.withAttribute(CODE, String.class, attr -> attr.filterableInScope(Scope.values()))
				.withAttribute(NOTE, String.class, AttributeSchemaEditor::nullable)
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(MARKER, 1).setAttribute(CODE, MATCH));

			session.defineEntitySchema(TAG)
				.withoutGeneratedPrimaryKey()
				.withAttribute(CODE, String.class, attr -> attr.filterableInScope(Scope.values()))
				.withAttribute(NOTE, String.class, AttributeSchemaEditor::nullable)
				.withReferenceToEntity(MARKER, MARKER, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values()))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(TAG, 1).setAttribute(CODE, MATCH).setReference(MARKER, 1));

			session.defineEntitySchema(BRAND)
				.withoutGeneratedPrimaryKey()
				.withHierarchyIndexedInScope(Scope.values())
				.withAttribute(SCORE, Integer.class, AttributeSchemaEditor::filterable)
				.withAttribute(CODE, String.class, attr -> attr.filterableInScope(Scope.values()))
				.withAttribute(NOTE, String.class, AttributeSchemaEditor::nullable)
				.withReferenceToEntity(TAG, TAG, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values()))
				.updateVia(session);
			session.upsertEntity(
				session.createNewEntity(BRAND, 1).setAttribute(CODE, MATCH).setAttribute(SCORE, 5).setReference(TAG, 1)
			);

			session.defineEntitySchema(PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withAttribute(CODE, String.class, attr -> attr.filterableInScope(Scope.values()))
				.withReferenceToEntity(BRAND, BRAND, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values())
						.indexedWithComponents(ReferenceIndexedComponents.values())
						.facetedInScope(Scope.LIVE)
						.withGroupTypeRelatedToEntity(TAG)
						.bucketed(SCORE, ExpressionFactory.parse("$reference.referencedEntity?.attributes['score']"))
				)
				.withReferenceToEntity(UNINDEXED_BRAND, BRAND, Cardinality.ZERO_OR_ONE)
				.withReferenceToEntity(UNUSED_BRAND, BRAND, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values()))
				.updateVia(session);
			if (withProducts) {
				session.upsertEntity(
					session.createNewEntity(PRODUCT, 1).setAttribute(CODE, MATCH)
						.setReference(BRAND, 1, ref -> ref.setGroup(TAG, 1))
				);
				session.upsertEntity(session.createNewEntity(PRODUCT, 2).setAttribute(CODE, MATCH));
				session.archiveEntity(PRODUCT, 2);
			}
		});
	}


	/**
	 * Places the same kind of nested predicate in the requested query clause.
	 *
	 * @param surface query clause where the predicate is evaluated
	 * @param attribute leaf attribute in the nested filter
	 * @return query matching one owner when the predicate is valid
	 */
	@Nonnull
	private static Query predicateQuery(@Nonnull String surface, @Nonnull String attribute) {
		final FilterConstraint tagFilter = referenceHaving(TAG, entityHaving(attributeEquals(attribute, MATCH)));
		final FilterConstraint markerFilter = referenceHaving(
			MARKER, entityHaving(attributeEquals(attribute, MATCH))
		);
		final FilterConstraint ownerFilter = referenceHaving(BRAND, entityHaving(attributeEquals(attribute, MATCH)));
		final FilterConstraint mandatory = referenceHaving(BRAND, entityPrimaryKeyInSet(1));
		final FilterConstraint extraFilter = switch (surface) {
			case "hierarchy parent filter" -> or(hierarchyWithin(BRAND, tagFilter), entityPrimaryKeyInSet(99));
			case "hierarchy root filter" -> or(
				hierarchyWithinRoot(BRAND, having(tagFilter)), entityPrimaryKeyInSet(99)
			);
			case "histogram group" -> histogramHaving(BRAND, SCORE, 1, 10, groupHaving(markerFilter));
			default -> null;
		};
		final OrderConstraint order = "segment".equals(surface) ? segmentedBy(ownerFilter) : null;
		final RequireConstraint extra = switch (surface) {
			case "summary" -> referenceSummary(filterBy(tagFilter));
			case "summary group" -> referenceSummaryOfReference(BRAND, COUNTS, filterGroupBy(markerFilter));
			case "facet relation" -> facetGroupsConjunction(BRAND, filterBy(markerFilter));
			case "hierarchy node" -> hierarchyOfReference(BRAND, fromNode("branch", node(filterBy(tagFilter))));
			case "histogram group" -> referenceSummaryOfReferenceWithHistograms(
				BRAND, COUNTS, null, null, histogramStatistics(5, SCORE)
			);
			case "summary order" -> referenceSummaryOfReference(BRAND, COUNTS, orderBy(segmentedBy(tagFilter)));
			default -> null;
		};
		final RequireConstraint fetch = "hierarchy content".equals(surface) ?
			entityFetch(referenceContent(BRAND, entityFetch(hierarchyContent(stopAt(node(filterBy(tagFilter))))))) :
			entityFetch();
		return query(
			collection(PRODUCT), filterBy(mandatory, extraFilter), orderBy(order),
			require(fetch, extra, queryTelemetry())
		);
	}

	/**
	 * Names the entity whose attribute the predicate placed by {@link #predicateQuery(String, String)} filters.
	 *
	 * @param surface query clause where the predicate is evaluated
	 * @return the entity type the clause's predicate reaches
	 */
	@Nonnull
	private static String predicateTarget(@Nonnull String surface) {
		return switch (surface) {
			case "summary", "hierarchy node", "hierarchy content", "hierarchy parent filter", "hierarchy root filter",
				"summary order" -> TAG;
			case "summary group", "facet relation", "histogram group" -> MARKER;
			case "segment" -> BRAND;
			default -> throw new IllegalArgumentException("Unsupported query clause " + surface);
		};
	}

	/**
	 * Orders the matching segment first and keeps the remaining owners sortable by their keys.
	 *
	 * @param predicate filter selecting the first segment
	 * @return ordering split into two segments
	 */
	@Nonnull
	private static OrderConstraint segmentedBy(@Nonnull FilterConstraint predicate) {
		return segments(
			segment(entityHaving(predicate), orderBy(entityPrimaryKeyNatural(OrderDirection.ASC))),
			segment(orderBy(entityPrimaryKeyNatural(OrderDirection.DESC)))
		);
	}

	/**
	 * Builds an entity filter whose attribute leaf is on the given level of the reference chain.
	 */
	@Nonnull
	private static FilterConstraint nestedEntityFilter(int depth, @Nonnull String attribute) {
		final FilterConstraint leaf = attributeEquals(attribute, MATCH);
		return switch (depth) {
			case 1 -> entityHaving(leaf);
			case 2 -> entityHaving(referenceHaving(TAG, entityHaving(leaf)));
			case 3 -> entityHaving(referenceHaving(TAG, entityHaving(referenceHaving(MARKER, entityHaving(leaf)))));
			default -> throw new IllegalArgumentException("Invalid filter depth " + depth);
		};
	}

	/**
	 * Returns a filter whose hierarchy node predicate records nested execution when evaluated over data.
	 */
	@Nonnull
	private static FilterConstraint brandHierarchyFilter() {
		return entityHaving(hierarchyWithinRootSelf(having(attributeEquals(CODE, MATCH))));
	}

	/**
	 * Reads the query refusal from the dry-run transaction and verifies that rolling back restores the collection.
	 */
	@Nonnull
	private static String refusalAfterTargetRemoval(@Nonnull Evita evita, @Nonnull Query query) {
		final AtomicReference<EntityCollectionRequiredException> refusal = new AtomicReference<>();
		assertThrowsExactly(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
			assertTrue(session.isTransactionOpen());
			assertTrue(session.deleteCollection(BRAND));
			assertFalse(session.getAllEntityTypes().contains(BRAND));
			assertTrue(session.getEntitySchemaOrThrowException(PRODUCT).getReferenceOrThrowException(BRAND)
				.isReferencedEntityTypeManaged());
			try {
				session.query(query, SealedEntity.class);
			} catch (EntityCollectionRequiredException exception) {
				refusal.set(exception);
			}
		}, DRY_RUN));
		assertTrue(evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getCollectionForEntity(BRAND).isPresent());
		final EntityCollectionRequiredException exception = refusal.get();
		assertNotNull(exception, "Expected the query to refuse a missing managed target collection");
		assertEquals(EntityCollectionRequiredException.class, exception.getClass());
		return exception.getMessage();
	}

	/**
	 * Reads the requested capability counters for the catalog and its collections.
	 *
	 * @param evita catalog whose registries are inspected
	 * @return the counters grouped by registry
	 */
	@Nonnull
	private static Map<String, Map<SchemaCapabilityKey, Long>> requestedCounts(@Nonnull Evita evita) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final Map<String, Map<SchemaCapabilityKey, Long>> counts = new HashMap<>();
		final Map<SchemaCapabilityKey, Long> catalogCounts = new HashMap<>();
		for (final UsageEntry entry : catalog.getUsageRegistry().listUsages()) {
			catalogCounts.put(entry.key(), entry.usage().getRequestedCount());
		}
		counts.put(CATALOG_REGISTRY, catalogCounts);
		for (final String entityType : ENTITY_TYPES) {
			final Map<SchemaCapabilityKey, Long> registryCounts = new HashMap<>();
			for (final UsageEntry entry : catalog.getCollectionForEntityInternal(entityType).orElseThrow()
				.getUsageRegistry().listUsages()) {
				registryCounts.put(entry.key(), entry.usage().getRequestedCount());
			}
			counts.put(entityType, registryCounts);
		}
		return counts;
	}

	/**
	 * Returns every nonzero counter delta, keeping a map for each collection.
	 */
	@Nonnull
	private static Map<String, Map<SchemaCapabilityKey, Long>> requestedCountsSince(
		@Nonnull Evita evita,
		@Nonnull Map<String, Map<SchemaCapabilityKey, Long>> before
	) {
		final Map<String, Map<SchemaCapabilityKey, Long>> counts = requestedCounts(evita);
		counts.forEach((entityType, current) -> {
			current.replaceAll((key, count) -> count - before.get(entityType).getOrDefault(key, 0L));
			current.values().removeIf(count -> count == 0L);
		});
		return counts;
	}

	/**
	 * Returns the required telemetry and proves that index selection triggered the empty pass.
	 */
	@Nonnull
	private static QueryTelemetry emptyPlanTelemetry(@Nonnull EvitaResponse<SealedEntity> response) {
		assertEquals(0, response.getTotalRecordCount());
		final QueryTelemetry telemetry = telemetry(response);
		emptyAlternative(telemetry);
		return telemetry;
	}

	/**
	 * Locates the outer empty-pass alternative even when index selection recorded nested data alternatives.
	 */
	@Nonnull
	private static QueryTelemetry emptyAlternative(@Nonnull QueryTelemetry telemetry) {
		return steps(telemetry)
			.filter(it -> it.getOperation() == QueryPhase.PLANNING_FILTER_ALTERNATIVE)
			.filter(it -> Arrays.stream(it.getArguments())
				.anyMatch(description -> description.contains(QueryPlanner.CONSTRAINT_CHECK_INDEX_DESCRIPTION)))
			.findFirst()
			.orElseThrow(() -> new AssertionError(telemetry.toString()));
	}

	/**
	 * Returns the telemetry explicitly requested by the query.
	 */
	@Nonnull
	private static QueryTelemetry telemetry(@Nonnull EvitaResponse<SealedEntity> response) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		return telemetry;
	}

	/**
	 * Finds the first telemetry step with the requested operation.
	 */
	@Nonnull
	private static QueryTelemetry step(@Nonnull QueryTelemetry telemetry, @Nonnull QueryPhase phase) {
		return steps(telemetry).filter(it -> it.getOperation() == phase).findFirst().orElseThrow();
	}

	/**
	 * Checks whether a telemetry step or any of its descendants records the operation.
	 */
	private static boolean hasPhase(@Nonnull QueryTelemetry telemetry, @Nonnull QueryPhase phase) {
		return steps(telemetry).anyMatch(it -> it.getOperation() == phase);
	}

	/**
	 * Traverses a telemetry subtree in the order its steps were started.
	 */
	@Nonnull
	private static Stream<QueryTelemetry> steps(@Nonnull QueryTelemetry telemetry) {
		return Stream.concat(Stream.of(telemetry), telemetry.getSteps().stream().flatMap(
			EmptyQueryConstraintCheckFunctionalTest::steps
		));
	}

	/**
	 * Requires both nested data-planning and execution steps to be absent in the supplied telemetry tree.
	 */
	private static void assertNoNestedDataWork(@Nonnull QueryTelemetry telemetry) {
		assertFalse(hasPhase(telemetry, QueryPhase.PLANNING_NESTED_QUERY), telemetry::toString);
		assertFalse(hasPhase(telemetry, QueryPhase.EXECUTION_FILTER_NESTED_QUERY), telemetry::toString);
	}
}
