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

import io.evitadb.api.exception.EntityCollectionRequiredException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.exception.AttributeNotFilterableException;
import io.evitadb.core.exception.AttributeNotSortableException;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static io.evitadb.api.SessionTraits.SessionFlags.DRY_RUN;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises schema checks of the same reference chain with and without owner rows. The target collections always
 * contain a live brand, tag and marker linked in that order. The populated fixture adds a linked live product and an
 * archived product without reference rows.
 */
@DisplayName("Constraint checking for queries with no matches")
@ExtendWith(EvitaParameterResolver.class)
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
	private static final String CODE = "code";
	private static final String NOTE = "note";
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
		 * Requires a schema check in index selection and in the empty pass, with a matching query as a control.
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
			assertTrue(hasPhase(emptyAlternative(emptyTelemetry),
				QueryPhase.PLANNING_FILTER_NESTED_QUERY), emptyTelemetry::toString);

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
		void shouldOnlyCheckReferenceContentFilterWhenOwnerCollectionIsEmpty(@Nonnull @UseDataSet(EMPTY) Evita evita) {
			final Query query = query(
				collection(PRODUCT),
				filterBy(scope(Scope.LIVE), referenceHaving(BRAND, entityPrimaryKeyInSet(1))),
				require(entityFetch(referenceContent(BRAND, filterBy(brandHierarchyFilter()))), queryTelemetry())
			);
			final QueryTelemetry telemetry = emptyPlanTelemetry(execute(evita, query));
			assertTrue(hasPhase(step(telemetry, QueryPhase.PLANNING_EXTRA_RESULT_FABRICATION),
				QueryPhase.PLANNING_FILTER_NESTED_QUERY), telemetry::toString);
			assertNoNestedDataWork(telemetry);
		}

		/**
		 * The summary's nested tag filter names the archive, which has no tags. Its checked reference filter still
		 * reaches a live marker, and the marker filter must also be checked without a data plan.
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
				AttributeNotFilterableException.class, ENTITY_TYPES.get(depth)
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
				AttributeNotFilterableException.class, ENTITY_TYPES.get(depth)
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
				AttributeNotSortableException.class, TAG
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
				.withAttribute(CODE, String.class, attr -> attr.filterableInScope(Scope.values()))
				.withAttribute(NOTE, String.class, AttributeSchemaEditor::nullable)
				.withReferenceToEntity(TAG, TAG, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values()))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(BRAND, 1).setAttribute(CODE, MATCH).setReference(TAG, 1));

			session.defineEntitySchema(PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withAttribute(CODE, String.class, attr -> attr.filterableInScope(Scope.values()))
				.withReferenceToEntity(BRAND, BRAND, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values()).facetedInScope(Scope.LIVE))
				.withReferenceToEntity(UNUSED_BRAND, BRAND, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values()))
				.updateVia(session);
			if (withProducts) {
				session.upsertEntity(
					session.createNewEntity(PRODUCT, 1).setAttribute(CODE, MATCH).setReference(BRAND, 1)
				);
				session.upsertEntity(session.createNewEntity(PRODUCT, 2).setAttribute(CODE, MATCH));
				session.archiveEntity(PRODUCT, 2);
			}
		});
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
	 * Executes a query including its entity fetch and extra results.
	 */
	@Nonnull
	private static EvitaResponse<SealedEntity> execute(@Nonnull Evita evita, @Nonnull Query query) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(query, SealedEntity.class);
		});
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
	 * Compares the exact exception type and message and verifies that the named schema is the intended target.
	 */
	private static void assertSameRefusal(
		@Nonnull Evita empty,
		@Nonnull Evita populated,
		@Nonnull Query query,
		@Nonnull Class<? extends EvitaInvalidUsageException> type,
		@Nonnull String entityType
	) {
		final String populatedMessage = assertThrowsExactly(type, () -> execute(populated, query)).getMessage();
		assertTrue(populatedMessage.contains("entity `" + entityType + "`"), populatedMessage);
		assertEquals(populatedMessage, assertThrowsExactly(type, () -> execute(empty, query)).getMessage());
	}

	/**
	 * Returns the requested capability counter of every registry entry in each fixture collection.
	 */
	@Nonnull
	private static Map<String, Map<SchemaCapabilityKey, Long>> requestedCounts(@Nonnull Evita evita) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final Map<String, Map<SchemaCapabilityKey, Long>> counts = new HashMap<>();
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
