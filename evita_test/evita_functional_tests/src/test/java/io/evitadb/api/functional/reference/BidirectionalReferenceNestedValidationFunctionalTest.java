/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \ \ / __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaFilterableMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.exception.AttributeNotFilterableException;
import io.evitadb.core.exception.ReferenceNotFacetedException;
import io.evitadb.dataType.Scope;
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

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies nested entity filter checks for populated and empty rewrite plans and empty target collections.
 */
@DisplayName("Nested filter validation in bidirectional reference rewrites")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(QUERY)
@Tag(REFERENCE)
class BidirectionalReferenceNestedValidationFunctionalTest {
	private static final String LIVE_OWNER = "liveOwner";
	private static final String ARCHIVED_OWNER = "archivedOwner";
	private static final String EMPTY_LABELS = "emptyLabels";
	private static final String ENTITY_OWNER = "owner";
	private static final String ENTITY_TARGET = "target";
	private static final String ENTITY_LABEL = "label";
	private static final String ENTITY_MARKER = "marker";
	private static final String REF_TARGETS = "targets";
	private static final String REF_OWNERS = "owners";
	private static final String REF_LABELS = "labels";
	private static final String REF_MARKERS = "markers";
	private static final String ATTRIBUTE_NOTE = "note";
	private static final String ATTRIBUTE_OWNER_NOTE = "ownerNote";
	private static final String ATTRIBUTE_CODE = "code";
	private static final String ATTRIBUTE_MIXED_CODE = "mixedCode";
	private static final int LINKED_OWNER_PK = 1;
	private static final int OTHER_OWNER_PK = 2;
	private static final int TARGET_PK = 1;
	private static final Query REFUSED_QUERY = liveOwnersWithNestedFilter(attributeEquals(ATTRIBUTE_NOTE, "x"));
	private static final Query VALID_QUERY = liveOwnersWithNestedFilter(attributeEquals(ATTRIBUTE_CODE, "x"));

	/**
	 * Builds the control catalog with the linked owner in the requested scope.
	 */
	@DataSet(value = LIVE_OWNER, destroyAfterClass = true)
	void setUpLiveOwner(@Nonnull Evita evita) {
		setUpDataSet(evita, false, true);
	}

	/**
	 * Builds the witness catalog with the linked owner outside the requested scope.
	 */
	@DataSet(value = ARCHIVED_OWNER, destroyAfterClass = true)
	void setUpArchivedOwner(@Nonnull Evita evita) {
		setUpDataSet(evita, true, true);
	}

	/**
	 * Builds a catalog with an empty label collection and a unidirectional owner-to-target reference.
	 */
	@DataSet(value = EMPTY_LABELS, destroyAfterClass = true)
	void setUpEmptyLabels(@Nonnull Evita evita) {
		setUpDataSet(evita, false, false);
	}

	/**
	 * Covers schema refusals at each depth and in the scopes selected by the nested filter.
	 */
	@Nested
	@DisplayName("Schema refusals")
	class SchemaRefusals {

		/**
		 * Confirms that the target schema refuses the nested attribute filter when the linked owner is live.
		 */
		@Test
		@UseDataSet(LIVE_OWNER)
		@DisplayName("Rejects a non-filterable target attribute with a live candidate owner")
		void shouldRejectNestedFilterWhenCandidateOwnerIsLive(@Nonnull Evita evita) {
			assertAttributeRefused(evita, REFUSED_QUERY, ATTRIBUTE_NOTE);
		}

		/**
		 * Expects the same schema check when scope narrowing removes every announced owner.
		 */
		@Test
		@UseDataSet(ARCHIVED_OWNER)
		@DisplayName("Rejects the same nested filter when the rewrite has no live candidate owners")
		void shouldRejectNestedFilterWhenNoCandidateOwnerIsLive(@Nonnull Evita evita) {
			assertAttributeRefused(evita, REFUSED_QUERY, ATTRIBUTE_NOTE);
		}

		/**
		 * Ensures the check reaches the entity filter inside another reference filter.
		 */
		@Test
		@UseDataSet(ARCHIVED_OWNER)
		@DisplayName("Rejects a non-filterable attribute reached through a second reference")
		void shouldRejectDeeplyNestedFilterWhenNoCandidateOwnerIsLive(@Nonnull Evita evita) {
			final Query query = liveOwnersWithNestedFilter(
				referenceHaving(REF_OWNERS, entityHaving(attributeEquals(ATTRIBUTE_OWNER_NOTE, "x")))
			);
			assertAttributeRefused(evita, query, ATTRIBUTE_OWNER_NOTE);
		}

		/**
		 * Ensures an explicit nested scope is checked even when it lies outside the owner's scope.
		 */
		@Test
		@UseDataSet(ARCHIVED_OWNER)
		@DisplayName("Rejects a target attribute in the additional scope requested by the nested filter")
		void shouldRejectNestedFilterInExplicitlyRequestedArchive(@Nonnull Evita evita) {
			final Query query = liveOwnersWithNestedFilter(
				scope(Scope.LIVE, Scope.ARCHIVED),
				inScope(Scope.ARCHIVED, attributeEquals(ATTRIBUTE_CODE, "x"))
			);
			assertAttributeRefused(evita, query, ATTRIBUTE_CODE);
		}
	}

	/**
	 * Covers the result, telemetry and capability counts of a valid filter on each counterpart path.
	 */
	@Nested
	@DisplayName("Valid filters")
	class ValidFilters {

		/**
		 * Checks the same query on both datasets and compares every request count it moves on owner and target.
		 */
		@Test
		@DisplayName("Keeps an empty result and records the same capabilities when no candidate owner is live")
		void shouldReturnEmptyAndCountTheSameCapabilitiesWhenNoCandidateOwnerIsLive(
			@Nonnull @UseDataSet(LIVE_OWNER) Evita liveOwner,
			@Nonnull @UseDataSet(ARCHIVED_OWNER) Evita archivedOwner
		) {
			final Map<String, Map<SchemaCapabilityKey, Long>> populated = assertValidRewrite(
				liveOwner, List.of(LINKED_OWNER_PK)
			);
			final Map<String, Map<SchemaCapabilityKey, Long>> empty = assertValidRewrite(archivedOwner, List.of());
			assertEquals(
				Map.of(SchemaCapabilityKey.entityAttribute(ATTRIBUTE_CODE, Capability.FILTERABLE, Scope.LIVE), 1L),
				populated.get(ENTITY_TARGET)
			);
			assertEquals(populated, empty);
		}

		/**
		 * The branch processes live owners but still admits the archive in nested `inScope` containers.
		 */
		@Test
		@UseDataSet(ARCHIVED_OWNER)
		@DisplayName("Checks only the active branch scope and admits the other requested scope")
		void shouldCheckOnlyActiveScopeWhenRewriteIsInsideInScope(@Nonnull Evita evita) {
			final Query query = query(
				collection(ENTITY_OWNER),
				filterBy(
					scope(Scope.LIVE, Scope.ARCHIVED),
					inScope(
						Scope.LIVE,
						referenceHaving(
							REF_TARGETS,
							entityHaving(
								attributeEquals(ATTRIBUTE_CODE, "x"),
								inScope(Scope.ARCHIVED, attributeEquals(ATTRIBUTE_NOTE, "x"))
							)
						)
					)
				)
			);
			assertEquals(
				List.of(LINKED_OWNER_PK),
				evita.queryCatalog(
					TEST_CATALOG,
					session -> {
						return session.queryList(query, EntityReference.class)
							.stream()
							.map(EntityReference::getPrimaryKey)
							.toList();
					}
				),
				"The live filter leaves the archived owner unrestricted"
			);
		}
	}

	/**
	 * Compares nested scope validation over data, after candidate pruning and over an empty target collection.
	 */
	@Nested
	@DisplayName("Inherited scopes of a deeper entity filter")
	class InheritedScopes {

		/**
		 * Pins the diagnostic for the archived pass of the populated plan.
		 */
		@Test
		@UseDataSet(LIVE_OWNER)
		@DisplayName("Rejects a live-only facet in a populated archived scope")
		void shouldRejectFacetWhenArchivedLabelsArePopulated(@Nonnull Evita evita) {
			assertArchivedFacetRefused(evita);
		}

		/**
		 * Requires the same diagnostic when the outer rewrite enters check-only translation.
		 */
		@Test
		@UseDataSet(ARCHIVED_OWNER)
		@DisplayName("Rejects the same facet when the rewrite has no candidate owners")
		void shouldRejectFacetWhenNoCandidateOwnerIsLive(@Nonnull Evita evita) {
			assertArchivedFacetRefused(evita);
		}

		/**
		 * Requires the same diagnostic when the ordinary planner finds neither label index.
		 */
		@Test
		@UseDataSet(EMPTY_LABELS)
		@DisplayName("Rejects the same facet when both label scopes are empty")
		void shouldRejectFacetWhenBothLabelScopesAreEmpty(@Nonnull Evita evita) {
			assertArchivedFacetRefused(evita);
		}

		/**
		 * Pins the result for an owner without matching labels when both label indexes exist.
		 */
		@Test
		@UseDataSet(LIVE_OWNER)
		@DisplayName("Accepts different attribute indexes in the two populated scopes")
		void shouldAcceptMixedAttributeWhenBothLabelScopesArePopulated(@Nonnull Evita evita) {
			assertMixedAttributeReturnsEmpty(evita);
		}

		/**
		 * Requires an empty result from the same query when the outer rewrite has no candidate owners.
		 */
		@Test
		@UseDataSet(ARCHIVED_OWNER)
		@DisplayName("Accepts the same attribute when the rewrite has no candidate owners")
		void shouldAcceptMixedAttributeWhenNoCandidateOwnerIsLive(@Nonnull Evita evita) {
			assertMixedAttributeReturnsEmpty(evita);
		}

		/**
		 * Requires an empty result from the same query when the ordinary planner finds neither label index.
		 */
		@Test
		@UseDataSet(EMPTY_LABELS)
		@DisplayName("Accepts the same attribute when both label scopes are empty")
		void shouldAcceptMixedAttributeWhenBothLabelScopesAreEmpty(@Nonnull Evita evita) {
			assertMixedAttributeReturnsEmpty(evita);
		}

		/**
		 * Confirms both checking paths request the same label capabilities as the populated per-scope plans.
		 */
		@Test
		@DisplayName("Counts one label attribute request in each inherited scope")
		void shouldCountTheSameLabelCapabilitiesWhenBothScopesAreChecked(
			@Nonnull @UseDataSet(LIVE_OWNER) Evita liveOwner,
			@Nonnull @UseDataSet(ARCHIVED_OWNER) Evita archivedOwner,
			@Nonnull @UseDataSet(EMPTY_LABELS) Evita emptyLabels
		) {
			final Query query = liveOwnersWithLabelFilter(attributeEquals(ATTRIBUTE_MIXED_CODE, "x"), null);
			final Map<SchemaCapabilityKey, Long> before = requestedCounts(liveOwner, ENTITY_LABEL);
			final QueryTelemetry populated = assertOwnerResult(liveOwner, query, List.of(LINKED_OWNER_PK));
			assertCounterpartRewrite(populated);
			assertTrue(containsPhase(populated, QueryPhase.PLANNING_NESTED_QUERY));
			final Map<SchemaCapabilityKey, Long> expectedCounts = Map.of(
				SchemaCapabilityKey.entityAttribute(ATTRIBUTE_MIXED_CODE, Capability.FILTERABLE, Scope.LIVE), 1L,
				SchemaCapabilityKey.entityAttribute(ATTRIBUTE_MIXED_CODE, Capability.FILTERABLE, Scope.ARCHIVED), 1L
			);
			assertEquals(expectedCounts, requestedCountsSince(liveOwner, ENTITY_LABEL, before));

			final Map<SchemaCapabilityKey, Long> archivedBefore = requestedCounts(archivedOwner, ENTITY_LABEL);
			final QueryTelemetry zeroCandidates = assertOwnerResult(archivedOwner, query, List.of());
			assertCounterpartRewrite(zeroCandidates);
			assertFalse(containsPhase(zeroCandidates, QueryPhase.PLANNING_NESTED_QUERY));
			assertTrue(containsNestedFilterStep(zeroCandidates, "check nested filter of reference `targets`"));
			assertEquals(expectedCounts, requestedCountsSince(archivedOwner, ENTITY_LABEL, archivedBefore));

			final Map<SchemaCapabilityKey, Long> emptyBefore = requestedCounts(emptyLabels, ENTITY_LABEL);
			final QueryTelemetry noLabels = assertOwnerResult(emptyLabels, query, List.of());
			assertTrue(containsPhase(noLabels, QueryPhase.PLANNING_NESTED_QUERY));
			assertTrue(containsNestedFilterStep(noLabels, "filtering reference `labels` by entity `label`"));
			assertEquals(expectedCounts, requestedCountsSince(emptyLabels, ENTITY_LABEL, emptyBefore));
		}
	}

	/**
	 * Checks facet validation in a nested disjunct of a reference fetch filter.
	 */
	@Nested
	@DisplayName("Nested facets in reference fetch filters")
	class ReferenceFetchFilters {

		/**
		 * Checks the archived label scope even when the primary key disjunct admits the target.
		 *
		 * @param evita the test engine with labels in both scopes
		 */
		@Test
		@UseDataSet(LIVE_OWNER)
		@DisplayName("Rejects a live-only facet when labels span both scopes")
		void shouldRejectNestedFacetWhenLabelsSpanBothScopes(@Nonnull Evita evita) {
			assertReferenceContentFacetRefused(evita);
		}

		/**
		 * Checks the archived label scope even when there are no label entities to evaluate.
		 *
		 * @param evita the test engine with an empty label collection
		 */
		@Test
		@UseDataSet(EMPTY_LABELS)
		@DisplayName("Rejects the same facet when the label collection is empty")
		void shouldRejectNestedFacetWhenLabelCollectionIsEmpty(@Nonnull Evita evita) {
			assertReferenceContentFacetRefused(evita);
		}

		/**
		 * Fetches the target when the nested facet is checked only in the live label scope.
		 *
		 * @param evita the test engine with labels in both scopes
		 */
		@Test
		@UseDataSet(LIVE_OWNER)
		@DisplayName("Fetches the target when the label filter explicitly requests only the live scope")
		void shouldFetchTargetWhenLabelFilterIsLiveOnly(@Nonnull Evita evita) {
			final Query query = ownerWithFilteredTargets(scope(Scope.LIVE));
			final SealedEntity owner = evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					return session.queryOne(query, SealedEntity.class).orElseThrow();
				}
			);
			assertEquals(
				List.of(TARGET_PK),
				owner.getReferences(REF_TARGETS).stream().map(ReferenceContract::getReferencedPrimaryKey).toList()
			);
		}
	}

	/**
	 * Builds the owner fetch with a primary key disjunct and a nested facet disjunct in the reference row filter.
	 *
	 * @param labelScope the explicit scope of the label filter, or `null` to inherit both row filter scopes
	 * @return the owner fetch query
	 */
	@Nonnull
	private static Query ownerWithFilteredTargets(@Nullable FilterConstraint labelScope) {
		return query(
			collection(ENTITY_OWNER),
			filterBy(scope(Scope.LIVE), entityPrimaryKeyInSet(LINKED_OWNER_PK)),
			require(entityFetch(referenceContent(
				REF_TARGETS,
				filterBy(
					scope(Scope.LIVE, Scope.ARCHIVED),
					or(
						entityPrimaryKeyInSet(TARGET_PK),
						entityHaving(referenceHaving(REF_LABELS, entityHaving(
							labelScope,
							facetHaving(REF_MARKERS, entityPrimaryKeyInSet(1))
						)))
					)
				)
			)))
		);
	}

	/**
	 * Asserts the exact refusal type and named reference when the label filter inherits both scopes.
	 *
	 * @param evita the test engine with the live-only facet schema
	 */
	private static void assertReferenceContentFacetRefused(@Nonnull Evita evita) {
		final Query query = ownerWithFilteredTargets(null);
		evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				final ReferenceNotFacetedException exception = assertThrowsExactly(
					ReferenceNotFacetedException.class, () -> session.queryOne(query, SealedEntity.class)
				);
				assertTrue(exception.getMessage().contains("`" + REF_MARKERS + "`"), exception::getMessage);
			}
		);
	}

	/**
	 * Builds the populated rewrite fixtures or the ordinary-planner fixture with an empty label collection.
	 *
	 * @param evita              the test engine
	 * @param archiveLinkedOwner whether the owner linked to the existing target is archived
	 * @param withLabelData      whether to add labels in both scopes and enable the counterpart rewrite
	 */
	private static void setUpDataSet(@Nonnull Evita evita, boolean archiveLinkedOwner, boolean withLabelData) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(ENTITY_MARKER).withoutGeneratedPrimaryKey().updateVia(session);
				session.defineEntitySchema(ENTITY_LABEL)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_MIXED_CODE, String.class, attr -> attr.uniqueInScope(Scope.LIVE))
					.withReferenceToEntity(
						REF_MARKERS, ENTITY_MARKER, Cardinality.ZERO_OR_MORE,
						ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values()).facetedInScope(Scope.LIVE)
					)
					.updateVia(session);
				session.updateEntitySchema(
					new ModifyEntitySchemaMutation(
						ENTITY_LABEL,
						new SetAttributeSchemaFilterableMutation(ATTRIBUTE_MIXED_CODE, new Scope[]{Scope.ARCHIVED})
					)
				);
				session.defineEntitySchema(ENTITY_TARGET)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_NOTE, String.class)
					.withAttribute(ATTRIBUTE_CODE, String.class, attr -> attr.filterableInScope(Scope.LIVE))
					.withReferenceToEntity(
						REF_LABELS, ENTITY_LABEL, Cardinality.ZERO_OR_MORE,
						ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values())
					)
					.updateVia(session);
				session.defineEntitySchema(ENTITY_OWNER)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_OWNER_NOTE, String.class, attr -> attr.nullable())
					.withReferenceToEntity(
						REF_TARGETS, ENTITY_TARGET, Cardinality.ZERO_OR_MORE,
						ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values())
					)
					.updateVia(session);
				if (withLabelData) {
					session.defineEntitySchema(ENTITY_TARGET)
						.withReflectedReferenceToEntity(
							REF_OWNERS, ENTITY_OWNER, REF_TARGETS,
							ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values())
						)
						.updateVia(session);
					session.createNewEntity(ENTITY_MARKER, 1).upsertVia(session);
					session.createNewEntity(ENTITY_LABEL, 1)
						.setAttribute(ATTRIBUTE_MIXED_CODE, "x")
						.setReference(REF_MARKERS, 1)
						.upsertVia(session);
					session.createNewEntity(ENTITY_LABEL, 2)
						.setAttribute(ATTRIBUTE_MIXED_CODE, "y")
						.setReference(REF_MARKERS, 1)
						.upsertVia(session);
					session.archiveEntity(ENTITY_LABEL, 2);
				}
				session.upsertEntity(
					session.createNewEntity(ENTITY_TARGET, TARGET_PK)
						.setAttribute(ATTRIBUTE_NOTE, "x")
						.setAttribute(ATTRIBUTE_CODE, "x")
						.setReference(REF_LABELS, 1)
						.setReference(REF_LABELS, 2)
				);
				session.upsertEntity(
					session.createNewEntity(ENTITY_OWNER, LINKED_OWNER_PK).setReference(REF_TARGETS, TARGET_PK)
				);
				if (archiveLinkedOwner) {
					session.archiveEntity(ENTITY_OWNER, LINKED_OWNER_PK);
				}

				// Absent targets supply eight live owner-side buckets. The counterpart announces only owner 1.
				final EntityBuilder otherOwner = session.createNewEntity(ENTITY_OWNER, OTHER_OWNER_PK);
				for (int targetPk = 2; targetPk <= 9; targetPk++) {
					otherOwner.setReference(REF_TARGETS, targetPk);
				}
				session.upsertEntity(otherOwner);
			}
		);
	}

	/**
	 * Builds a query where labels inherit both scopes requested by their parent target filter.
	 */
	@Nonnull
	private static Query liveOwnersWithLabelFilter(
		@Nonnull FilterConstraint labelFilter,
		@Nullable FilterConstraint ownerFilter
	) {
		return query(
			collection(ENTITY_OWNER),
			filterBy(
				scope(Scope.LIVE),
				ownerFilter,
				referenceHaving(
					REF_TARGETS,
					entityHaving(
						scope(Scope.LIVE, Scope.ARCHIVED),
						referenceHaving(REF_LABELS, entityHaving(labelFilter))
					)
				)
			),
			require(queryTelemetry())
		);
	}

	/**
	 * Pins the exact type and message of the archived label facet refusal.
	 */
	private static void assertArchivedFacetRefused(@Nonnull Evita evita) {
		final Query query = liveOwnersWithLabelFilter(facetHaving(REF_MARKERS, entityPrimaryKeyInSet(1)), null);
		evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				final ReferenceNotFacetedException exception = assertThrowsExactly(
					ReferenceNotFacetedException.class, () -> session.query(query, EntityReference.class)
				);
				assertEquals(
					"Reference with name `markers` in entity `label` is not faceted and cannot be part of the facet " +
						"summary.",
					exception.getMessage()
				);
			}
		);
	}

	/**
	 * Runs the mixed-index filter for the same non-matching owner in all three catalogs.
	 */
	private static void assertMixedAttributeReturnsEmpty(@Nonnull Evita evita) {
		final Query query = liveOwnersWithLabelFilter(
			attributeEquals(ATTRIBUTE_MIXED_CODE, "x"), entityPrimaryKeyInSet(OTHER_OWNER_PK)
		);
		assertOwnerResult(evita, query, List.of());
	}

	/**
	 * Checks the exact owner primary keys and returns the query telemetry.
	 */
	@Nonnull
	private static QueryTelemetry assertOwnerResult(
		@Nonnull Evita evita, @Nonnull Query query, @Nonnull List<Integer> expectedOwnerPrimaryKeys
	) {
		final EvitaResponse<EntityReference> response = evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.query(query, EntityReference.class);
			}
		);
		assertEquals(
			expectedOwnerPrimaryKeys,
			response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList()
		);
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry, "The query must collect telemetry");
		return telemetry;
	}

	/**
	 * Returns whether a nested filter translation step has the given description prefix.
	 */
	private static boolean containsNestedFilterStep(@Nonnull QueryTelemetry telemetry, @Nonnull String description) {
		return (telemetry.getOperation() == QueryPhase.PLANNING_FILTER_NESTED_QUERY &&
			Arrays.stream(telemetry.getArguments()).anyMatch(it -> it.startsWith(description))) ||
			telemetry.getSteps().stream().anyMatch(it -> containsNestedFilterStep(it, description));
	}

	/**
	 * Builds a query of live owners that evaluates the given filter against their referenced targets.
	 */
	@Nonnull
	private static Query liveOwnersWithNestedFilter(@Nonnull FilterConstraint... nestedFilter) {
		return query(
			collection(ENTITY_OWNER),
			filterBy(scope(Scope.LIVE), referenceHaving(REF_TARGETS, entityHaving(nestedFilter))),
			require(queryTelemetry())
		);
	}

	/**
	 * Asserts the query is refused for the named attribute.
	 */
	private static void assertAttributeRefused(
		@Nonnull Evita evita,
		@Nonnull Query query,
		@Nonnull String attribute
	) {
		evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				final AttributeNotFilterableException exception = assertThrowsExactly(
					AttributeNotFilterableException.class, () -> session.query(query, EntityReference.class)
				);
				assertTrue(exception.getMessage().contains("`" + attribute + "`"), exception::getMessage);
			}
		);
	}

	/**
	 * Asserts the counterpart path and result of the valid query, then returns the request count deltas by collection.
	 */
	@Nonnull
	private static Map<String, Map<SchemaCapabilityKey, Long>> assertValidRewrite(
		@Nonnull Evita evita,
		@Nonnull List<Integer> expectedOwnerPrimaryKeys
	) {
		final Map<SchemaCapabilityKey, Long> ownersBefore = requestedCounts(evita, ENTITY_OWNER);
		final Map<SchemaCapabilityKey, Long> targetsBefore = requestedCounts(evita, ENTITY_TARGET);
		final QueryTelemetry telemetry = assertOwnerResult(evita, VALID_QUERY, expectedOwnerPrimaryKeys);
		assertCounterpartRewrite(telemetry);
		assertEquals(
			!expectedOwnerPrimaryKeys.isEmpty(),
			containsPhase(telemetry, QueryPhase.PLANNING_NESTED_QUERY),
			"The nested query is planned over data only when there is a candidate owner"
		);
		return Map.of(
			ENTITY_OWNER, requestedCountsSince(evita, ENTITY_OWNER, ownersBefore),
			ENTITY_TARGET, requestedCountsSince(evita, ENTITY_TARGET, targetsBefore)
		);
	}

	/**
	 * Snapshots the requested counts of the registry belonging to the given collection.
	 */
	@Nonnull
	private static Map<SchemaCapabilityKey, Long> requestedCounts(@Nonnull Evita evita, @Nonnull String entityType) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final Map<SchemaCapabilityKey, Long> counts = new HashMap<>();
		for (final UsageEntry entry : catalog.getCollectionForEntityInternal(entityType).orElseThrow()
			.getUsageRegistry().listUsages()) {
			counts.put(entry.key(), entry.usage().getRequestedCount());
		}
		return counts;
	}

	/**
	 * Reports the change in each request count since the snapshot and omits entries the query left untouched.
	 */
	@Nonnull
	private static Map<SchemaCapabilityKey, Long> requestedCountsSince(
		@Nonnull Evita evita,
		@Nonnull String entityType,
		@Nonnull Map<SchemaCapabilityKey, Long> before
	) {
		final Map<SchemaCapabilityKey, Long> counts = requestedCounts(evita, entityType);
		counts.replaceAll((key, count) -> count - before.getOrDefault(key, 0L));
		counts.values().removeIf(count -> count == 0L);
		return counts;
	}

	/**
	 * Verifies that index selection skipped owner-side reference discovery.
	 */
	private static void assertCounterpartRewrite(@Nonnull QueryTelemetry telemetry) {
		final List<String> alternatives = new ArrayList<>();
		collectFilterAlternatives(telemetry, alternatives);
		assertTrue(
			alternatives.stream().anyMatch(it -> it.startsWith("Index type: Live index: GLOBAL")),
			() -> "Expected normal filter planning over the owner global index: " + alternatives
		);
		assertFalse(
			alternatives.stream().anyMatch(it -> it.startsWith("Index type: REFERENCED_ENTITY composed of ")),
			() -> "The rewrite must skip the owner-side reference alternative: " + alternatives
		);
	}

	/**
	 * Returns whether the telemetry tree contains the given query phase.
	 */
	private static boolean containsPhase(@Nonnull QueryTelemetry telemetry, @Nonnull QueryPhase phase) {
		return telemetry.getOperation() == phase ||
			telemetry.getSteps().stream().anyMatch(it -> containsPhase(it, phase));
	}

	/**
	 * Collects descriptions of the outer query's filter alternatives.
	 */
	private static void collectFilterAlternatives(
		@Nonnull QueryTelemetry telemetry,
		@Nonnull List<String> alternatives
	) {
		if (telemetry.getOperation() == QueryPhase.PLANNING_NESTED_QUERY ||
			telemetry.getOperation() == QueryPhase.PLANNING_FILTER_NESTED_QUERY) {
			return;
		}
		if (telemetry.getOperation() == QueryPhase.PLANNING_FILTER_ALTERNATIVE) {
			Collections.addAll(alternatives, telemetry.getArguments());
		}
		for (final QueryTelemetry step : telemetry.getSteps()) {
			collectFilterAlternatives(step, alternatives);
		}
	}
}
