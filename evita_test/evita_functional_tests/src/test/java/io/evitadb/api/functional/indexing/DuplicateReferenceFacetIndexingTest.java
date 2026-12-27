/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.api.functional.indexing;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EntityCollectionContract;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.parent.RemoveParentMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.FacetStatistics;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.ReferenceGroupStatistics;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.core.Evita;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.dataType.Scope;
import io.evitadb.index.AbstractReducedEntityIndex;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.facet.FacetGroupIndex;
import io.evitadb.index.facet.FacetReferenceIndex;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;

import static io.evitadb.api.functional.indexing.IndexingTestSupport.*;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.schema.Cardinality.ZERO_OR_MORE_WITH_DUPLICATES;
import static io.evitadb.api.requestResponse.schema.Cardinality.ZERO_OR_ONE;
import static io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents.REFERENCED_ENTITY;
import static io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY;
import static io.evitadb.test.Entities.CATEGORY;
import static io.evitadb.test.Entities.PRODUCT;
import static io.evitadb.test.TestTags.FACET;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.utils.CollectionUtils.createHashMap;
import static io.evitadb.utils.CollectionUtils.createHashSet;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies facet membership when multiple reference rows share a target.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Facet indexing of duplicate references")
@Tag(INDEXING)
@Tag(FACET)
@Tag(REFERENCE)
class DuplicateReferenceFacetIndexingTest implements EvitaTestSupport, IndexingTestSupport {
	private static final String PARAMETERS = "parameters";
	private static final String PARAMETER = "Parameter";
	private static final String PRIORITY = "priority";
	private static final String ENABLED = "facetEnabled";
	private static final String DIVISOR = "divisor";
	private static final int UNGROUPED = 0;

	private TestPaths paths;
	private Evita evita;

	/** Opens an empty catalog for each independent sequence of writes. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("DuplicateReferenceFacetIndexingTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/** Closes the catalog and removes its temporary files. */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/** Exercises insertion through the ordinary entity builder. */
	@Nested
	@DisplayName("Adding duplicate rows")
	class Insertion {
		/**
		 * @param live whether writes run in a transactional catalog
		 */
		@ParameterizedTest(name = "live={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps one group when adding a second row in a later write")
		void shouldKeepOneGroupWhenAddingSecondRow(boolean live) {
			start(live, false);
			seedOwner();
			check("before adding the second row", Map.of(3, List.of(1, 2)));
			edit(owner -> addRow(owner, 1, 20L, 3));
			check("after adding the second row", Map.of(3, List.of(1, 2)));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 */
		@ParameterizedTest(name = "live={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps one group when both rows are in the first write")
		void shouldKeepOneGroupWhenInsertingBothRows(boolean live) {
			start(live, false);
			check("before inserting the owner", Map.of(3, List.of(2)));
			write(session -> addRow(addRow(newProduct(session, 1), 1, 10L, 3), 1, 20L, 3).upsertVia(session));
			check("after inserting the owner", Map.of(3, List.of(1, 2)));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 */
		@ParameterizedTest(name = "live={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps both buckets when adding a row without a group")
		void shouldKeepBothBucketsWhenAddingUngroupedRow(boolean live) {
			start(live, false);
			seedOwner();
			check("before adding the ungrouped row", Map.of(3, List.of(1, 2)));
			edit(owner -> addRow(owner, 1, 20L, UNGROUPED));
			check("after adding the ungrouped row", Map.of(3, List.of(1, 2), UNGROUPED, List.of(1)));
		}
	}

	/** Exercises changes to a specific stored reference row. */
	@Nested
	@DisplayName("Editing duplicate rows")
	class Editing {
		/**
		 * @param live whether writes run in a transactional catalog
		 * @param priority representative value of the row to remove
		 */
		@ParameterizedTest(name = "live={0}, remove priority {1}")
		@CsvSource({"false, 10", "false, 20", "true, 10", "true, 20"})
		@DisplayName("Keeps the shared facet when removing either row")
		void shouldKeepSharedFacetWhenRemovingEitherRow(boolean live, long priority) {
			start(live, false);
			seedSharedGroup();
			check("before removing either row", Map.of(3, List.of(1, 2)));
			edit(owner -> removeRow(owner, priority));
			check("after removing priority " + priority, Map.of(3, List.of(1, 2)));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 * @param source original group of the second row
		 * @param target new group of the second row
		 */
		@ParameterizedTest(name = "live={0}, group {1} to {2}")
		@CsvSource({"false, 3, 4", "true, 3, 4", "false, 4, 5", "true, 4, 5", "false, 4, 3", "true, 4, 3"})
		@DisplayName("Updates only the affected memberships when moving a row")
		void shouldUpdateAffectedMembershipsWhenMovingRow(boolean live, int source, int target) {
			start(live, false);
			if (source == 3) {
				seedSharedGroup();
			} else {
				seedOwner();
				edit(owner -> addRow(owner, 1, 20L, source));
			}
			check("before moving the row", groupsWithSecondRowIn(source));
			edit(owner -> owner.updateReferences(ref -> hasPriority(ref, 20L), ref -> ref.setGroup(target)));
			check("after moving the row", groupsWithSecondRowIn(target));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 */
		@ParameterizedTest(name = "live={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps the group when removing the group from one row")
		void shouldKeepGroupWhenRemovingGroupFromOneRow(boolean live) {
			start(live, false);
			seedSharedGroup();
			check("before removing the group", Map.of(3, List.of(1, 2)));
			edit(owner -> owner.updateReferences(ref -> hasPriority(ref, 20L), ref -> ref.removeGroup()));
			check("after removing the group", groupsWithSecondRowIn(UNGROUPED));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 * @param priority representative value of the row to remove
		 */
		@ParameterizedTest(name = "live={0}, remove priority {1}")
		@CsvSource({"false, 10", "false, 20", "true, 10", "true, 20"})
		@DisplayName("Keeps only the surviving buckets when removing a grouped or ungrouped row")
		void shouldKeepSurvivingBucketsWhenRemovingMixedRows(boolean live, long priority) {
			start(live, false);
			seedOwner();
			edit(owner -> addRow(owner, 1, 20L, UNGROUPED));
			check("before removing a grouped or ungrouped row", groupsWithSecondRowIn(UNGROUPED));
			edit(owner -> removeRow(owner, priority));
			check("after removing priority " + priority, priority == 10L
				? Map.of(3, List.of(2), UNGROUPED, List.of(1))
				: Map.of(3, List.of(1, 2)));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 */
		@ParameterizedTest(name = "live={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps the other group when removing a row from a different group")
		void shouldKeepOtherGroupWhenRemovingRow(boolean live) {
			start(live, false);
			seedOwner();
			edit(owner -> addRow(owner, 1, 20L, 4));
			check("before removing the row in group four", groupsWithSecondRowIn(4));
			edit(owner -> removeRow(owner, 20L));
			check("after removing the row in group four", Map.of(3, List.of(1, 2)));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 */
		@ParameterizedTest(name = "live={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps the shared facet when changing a representative attribute")
		void shouldKeepSharedFacetWhenChangingRepresentativeAttribute(boolean live) {
			start(live, false);
			seedSharedGroup();
			check("before changing priority", Map.of(3, List.of(1, 2)));
			edit(owner -> owner.updateReferences(ref -> hasPriority(ref, 20L), ref -> ref.setAttribute(PRIORITY, 30L)));
			DuplicateReferenceFacetIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				assertEquals(List.of(10L, 30L), product(session, 1).getReferences(PARAMETERS).stream()
					.map(ref -> ref.<Long>getAttribute(PRIORITY)).sorted().toList());
			});
			check("after changing priority", Map.of(3, List.of(1, 2)));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 */
		@ParameterizedTest(name = "live={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps the shared facet when the group component is also indexed")
		void shouldKeepSharedFacetWhenIndexingGroups(boolean live) {
			start(live, true);
			seedSharedGroup();
			assertNotNull(products().getIndexByKeyIfExists(new EntityIndexKey(
				EntityIndexType.REFERENCED_GROUP_ENTITY, Scope.LIVE,
				new RepresentativeReferenceKey(new ReferenceKey(PARAMETERS, 3), new Long[]{20L})
			)));
			check("before removing a row with group indexing", Map.of(3, List.of(1, 2)));
			edit(owner -> removeRow(owner, 20L));
			check("after removing a row with group indexing", Map.of(3, List.of(1, 2)));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 */
		@ParameterizedTest(name = "live={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps supported facets in a group partition shared by another target")
		void shouldKeepSupportedFacetsInGroupPartitionSharedByAnotherTarget(boolean live) {
			start(live, true);
			seedSharedGroup();
			edit(owner -> addRow(owner, 2, 20L, 3));
			checkModel("before withdrawing a row from the shared partition", false);
			edit(owner -> owner.removeReferences(PARAMETERS, ref ->
				ref.getReferencedPrimaryKey() == 1 && hasPriority(ref, 20L)
			));
			checkModel("after removing a row from the shared partition", false);
			edit(owner -> addRow(owner, 1, 20L, 3));
			edit(owner -> owner.updateReferences(
				ref -> ref.getReferencedPrimaryKey() == 1 && hasPriority(ref, 20L),
				ref -> ref.setAttribute(PRIORITY, 30L)
			));
			checkModel("after migrating a row from the shared partition", false);
		}
	}

	/** Exercises the facet changes when an owner leaves or re-enters the live scope. */
	@Nested
	@DisplayName("Owner lifecycle")
	class Lifecycle {
		/**
		 * @param live whether writes run in a transactional catalog
		 * @param priority representative value of the row removed before deletion
		 */
		@ParameterizedTest(name = "live={0}, remove priority {1}")
		@CsvSource({"false, 10", "false, 20", "true, 10", "true, 20"})
		@DisplayName("Leaves the neighbour visible when deleting the owner after removing either row")
		void shouldKeepNeighbourWhenDeletingOwner(boolean live, long priority) {
			start(live, false);
			seedSharedGroup();
			edit(owner -> removeRow(owner, priority));
			check("after removing priority " + priority, Map.of(3, List.of(1, 2)));
			write(session -> assertTrue(session.deleteEntity(PRODUCT, 1)));
			check("after deleting the owner", Map.of(3, List.of(2)));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 * @param priority representative value of the row removed before deletion
		 */
		@ParameterizedTest(name = "live={0}, remove priority {1}")
		@CsvSource({"false, 10", "false, 20", "true, 10", "true, 20"})
		@DisplayName("Leaves the neighbour visible when deleting the owner from a clean index")
		void shouldKeepNeighbourWhenDeletingOwnerFromCleanIndex(boolean live, long priority) {
			start(live, false);
			seedSharedGroup();
			edit(owner -> removeRow(owner, priority));
			// Reassign the surviving row to establish a clean baseline immediately before deletion.
			final long survivingPriority = priority == 10L ? 20L : 10L;
			edit(owner -> owner.updateReferences(ref -> hasPriority(ref, survivingPriority), ref -> ref.setGroup(4)));
			edit(owner -> owner.updateReferences(ref -> hasPriority(ref, survivingPriority), ref -> ref.setGroup(3)));
			check("before deleting the owner", Map.of(3, List.of(1, 2)));
			write(session -> assertTrue(session.deleteEntity(PRODUCT, 1)));
			check("after deleting the owner", Map.of(3, List.of(2)));
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 */
		@ParameterizedTest(name = "live={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Removes and restores the shared facet when archiving and restoring the owner")
		void shouldRemoveAndRestoreFacetWhenArchivingAndRestoringOwner(boolean live) {
			start(live, false);
			seedSharedGroup();
			check("before archiving", Map.of(3, List.of(1, 2)));
			write(session -> assertTrue(session.archiveEntity(PRODUCT, 1)));
			check("after archiving and before restoring", Map.of(3, List.of(2)));
			write(session -> assertTrue(session.restoreEntity(PRODUCT, 1)));
			check("after restoring", Map.of(3, List.of(1, 2)));
		}
	}

	/** Exercises row-local conditions independently of the representative attributes. */
	@Nested
	@DisplayName("Conditional facets")
	class ConditionalFacets {
		/**
		 * @param live whether writes run in a transactional catalog
		 * @param secondGroup group of the second row
		 */
		@ParameterizedTest(name = "live={0}, second group={1}")
		@CsvSource({"false, 3", "true, 3", "false, 4", "true, 4"})
		@DisplayName("Indexes each group with a qualifying row after attribute changes and removals")
		void shouldKeepGroupsWithQualifyingRows(boolean live, int secondGroup) {
			start(live, true, 3, true);
			seedOwner();
			edit(owner -> addRow(owner, 1, 20L, secondGroup));
			final Map<Integer, List<Integer>> sharedGroup = Map.of(3, List.of(1, 2));
			final Map<Integer, List<Integer>> bothQualify = groupsWithSecondRowIn(secondGroup);
			check("only the first row qualifies", sharedGroup, true);
			edit(owner -> owner.updateReferences(ref -> hasPriority(ref, 20L), ref -> ref.setAttribute(ENABLED, true)));
			check("both rows qualify", bothQualify, true);
			edit(owner -> owner.updateReferences(
				ref -> hasPriority(ref, 10L), ref -> ref.setAttribute(ENABLED, false)
			));
			final Map<Integer, List<Integer>> onlySecondQualifies = secondGroup == 3 ?
				sharedGroup : Map.of(3, List.of(2), secondGroup, List.of(1));
			check("only the second row qualifies", onlySecondQualifies, true);
			edit(owner -> owner.updateReferences(ref -> hasPriority(ref, 10L), ref -> ref.setAttribute(ENABLED, true)));
			check("both rows qualify again", bothQualify, true);
			edit(owner -> removeRow(owner, 10L));
			check("after removing the first qualifying row", onlySecondQualifies, true);
			edit(owner -> removeRow(owner, 20L));
			check("after removing the last qualifying row", Map.of(3, List.of(2)), true);
		}

		/**
		 * @param live whether writes run in a transactional catalog
		 * @param removeFirst whether the duplicate row is removed before the scope change
		 */
		@ParameterizedTest(name = "live={0}, remove first={1}")
		@CsvSource({"false, true", "false, false", "true, true", "true, false"})
		@DisplayName("Keeps only the surviving row's facet when removing a duplicate and archiving its owner")
		void shouldKeepSurvivingFacetWhenRemovingDuplicateAndArchiving(boolean live, boolean removeFirst) {
			start(live, false, 3, 10L, "$reference.attributes['facetEnabled'] ?? false", true, true, true);
			seedOwner();
			edit(owner -> addRow(owner, 1, 30L, 4));
			write(session -> {
				assertEquals(
					Set.of(new Membership(1, 3, 1), new Membership(1, 4, 1)),
					storedMemberships(List.of(product(session, 1)), true)
				);
				final LocalMutation<?, ?> remove = new RemoveReferenceMutation(rowKey(session, 10L));
				final LocalMutation<?, ?> archive = new SetEntityScopeMutation(Scope.ARCHIVED);
				upsert(session, removeFirst ? List.of(remove, archive) : List.of(archive, remove));
			});

			final EntityCollection collection = products();
			assertAll(
				() -> assertEquals(Set.of(new Membership(1, 3, 2)), facetContent(getGlobalIndex(collection))),
				() -> assertEquals(Set.of(new Membership(1, 4, 1)), facetContent(collection.getIndexByKeyIfExists(
					new EntityIndexKey(EntityIndexType.GLOBAL, Scope.ARCHIVED)
				)))
			);
		}
	}

	/**
	 * @param groupIndex whether the group component is indexed
	 */
	@ParameterizedTest(name = "group indexing={0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("Reconciles sibling facets in the migrated partition during an interleaved upsert")
	void shouldFollowMigratedPartition(boolean groupIndex) {
		start(true, groupIndex, 5, false);
		seedOwner();
		edit(owner -> addRow(owner, 1, 20L, 4));
		write(session -> {
			final ReferenceKey a = rowKey(session, 10L);
			final ReferenceKey b = rowKey(session, 20L);
			upsert(session, List.of(
				new SetReferenceGroupMutation(a, 5),
				new SetReferenceGroupMutation(b, 3),
				new ReferenceAttributeMutation(a, new UpsertAttributeMutation(PRIORITY, 30L))
			));
		});
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			final Set<Membership> oldPartition = Set.of(new Membership(1, 5, 2));
			final Set<Membership> newPartition = Set.of(new Membership(1, 5, 1), new Membership(1, 3, 1));
			assertAll(
				() -> assertEquals(oldPartition, partitionFacets(EntityIndexType.REFERENCED_ENTITY, 1, 10L)),
				() -> assertEquals(newPartition, partitionFacets(EntityIndexType.REFERENCED_ENTITY, 1, 30L)),
				() -> assertEquals(groupIndex ? oldPartition : Set.of(),
					partitionFacets(EntityIndexType.REFERENCED_GROUP_ENTITY, 5, 10L)),
				() -> assertEquals(groupIndex ? newPartition : Set.of(),
					partitionFacets(EntityIndexType.REFERENCED_GROUP_ENTITY, 5, 30L)),
				() -> checkModel(session, "after interleaving group and representative edits", false)
			);
		});
	}

	/**
	 * Exercises every order in which the attribute edit precedes removal of its row.
	 *
	 * @param removalPosition position of the sibling removal in the ordered upsert
	 * @param sibling whether a sibling at the edited rank survives
	 * @param groupIndex whether the group component is indexed
	 */
	@ParameterizedTest(name = "sibling removal at {0}, surviving sibling={1}, group indexing={2}")
	@CsvSource({
		"0, false, false", "1, false, false", "2, false, false",
		"0, false, true", "1, false, true", "2, false, true",
		"0, true, false", "1, true, false", "2, true, false",
		"0, true, true", "1, true, true", "2, true, true"
	})
	@DisplayName("Removes an edited row and its sibling while preserving other partition members")
	void shouldRemoveEditedRow(int removalPosition, boolean sibling, boolean groupIndex) {
		start(true, groupIndex);
		seedOwner();
		write(session -> addRow(newProduct(session, 3), 1, 30L, 3).upsertVia(session));
		edit(owner -> addRow(owner, 1, 20L, 4));
		if (sibling) {
			edit(owner -> addRow(owner, 1, 30L, 3));
		}
		final List<ReferenceKey> survivors = this.evita.queryCatalog(TEST_CATALOG, session -> {
			return product(session, 1).getReferences(PARAMETERS).stream()
				.filter(row -> hasPriority(row, 30L)).map(ReferenceContract::getReferenceKey).toList();
		});
		write(session -> {
			final ReferenceKey a = rowKey(session, 10L);
			final List<LocalMutation<?, ?>> edits = new ArrayList<>(List.of(
				new ReferenceAttributeMutation(a, new UpsertAttributeMutation(PRIORITY, 30L)),
				new RemoveReferenceMutation(a)
			));
			edits.add(removalPosition, new RemoveReferenceMutation(rowKey(session, 20L)));
			upsert(session, edits);
		});
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			assertEquals(survivors, product(session, 1).getReferences(PARAMETERS).stream()
				.map(ReferenceContract::getReferenceKey).toList());
			checkModel(session, "after editing and removing rows", false);
		});
	}

	@Test
	@DisplayName("Withdraws facets when two rows pass through the same representative partition")
	void shouldWithdrawFacetsAfterTransientPartitionCollision() {
		start(true, false, 4, 20L, null, true, false);
		write(session -> addRow(newProduct(session, 1), 1, 10L, UNGROUPED).upsertVia(session));
		edit(owner -> addRow(owner, 1, 20L, UNGROUPED));
		write(session -> {
			final ReferenceKey a = rowKey(session, 10L);
			final ReferenceKey b = rowKey(session, 20L);
			upsert(session, List.of(
				new ReferenceAttributeMutation(a, new UpsertAttributeMutation(PRIORITY, 20L)),
				new SetReferenceGroupMutation(b, 3),
				new RemoveReferenceMutation(b),
				new RemoveReferenceMutation(a)
			));
		});
		check("after removing the colliding rows", Map.of(4, List.of(2)));
		assertEquals(Set.of(new Membership(1, 4, 2)), partitionFacets(EntityIndexType.REFERENCED_ENTITY, 1, 20L));
	}

	@ParameterizedTest(name = "delete owner={0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("Withdraws every row with a parent condition after removing the parent link")
	void shouldWithdrawRowsAfterRemovingParent(boolean deleteOwner) {
		start(true, true, UNGROUPED, 10L, "$entity.parentEntity.primaryKey > 0", true, true);
		write(session -> addRow(newProduct(session, 1).setParent(5), 1, 10L, UNGROUPED).upsertVia(session));
		edit(owner -> addRow(owner, 1, 20L, UNGROUPED));

		write(session -> {
			if (deleteOwner) {
				assertTrue(session.deleteEntity(PRODUCT, 1));
			} else {
				upsert(session, List.of(
					new RemoveParentMutation(),
					new RemoveReferenceMutation(rowKey(session, 10L)),
					new RemoveReferenceMutation(rowKey(session, 20L))
				));
				assertTrue(session.getEntity(PRODUCT, 1, hierarchyContent()).orElseThrow()
					.getParentEntity().isEmpty());
			}
		});
		check("after withdrawing the child rows", Map.of(UNGROUPED, List.of(2)));
		assertEquals(
			Set.of(new Membership(1, UNGROUPED, 2)), partitionFacets(EntityIndexType.REFERENCED_ENTITY, 1, 10L)
		);
		assertEquals(Set.of(), partitionFacets(EntityIndexType.REFERENCED_ENTITY, 1, 20L));
	}

	@ParameterizedTest(name = "insert={0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("Evaluates sibling conditions after a temporarily invalid value is restored")
	void shouldEvaluateSiblingsAfterRestoringAttribute(boolean insert) {
		start(true, false, UNGROUPED, 10L, "10 / ($reference.attributes['divisor'] ?? 1) > 0", false, true);
		write(session -> addRow(newProduct(session, 1), 1, 10L, UNGROUPED).upsertVia(session));
		edit(owner -> addRow(owner, 1, 20L, UNGROUPED));
		write(session -> {
			final ReferenceKey sibling = rowKey(session, 20L);
			final ReferenceKey edited = insert ? new ReferenceKey(PARAMETERS, 1, -1) : rowKey(session, 10L);
			final List<LocalMutation<?, ?>> edits = new ArrayList<>();
			edits.add(new ReferenceAttributeMutation(sibling, new UpsertAttributeMutation(DIVISOR, 0)));
			edits.add(insert ? new InsertReferenceMutation(edited) : new SetReferenceGroupMutation(edited, 3));
			edits.add(new ReferenceAttributeMutation(sibling, new UpsertAttributeMutation(DIVISOR, 1)));
			if (insert) {
				edits.add(new ReferenceAttributeMutation(edited, new UpsertAttributeMutation(PRIORITY, 30L)));
				edits.add(new ReferenceAttributeMutation(edited, new UpsertAttributeMutation(ENABLED, true)));
			} else {
				edits.add(new RemoveReferenceGroupMutation(edited));
			}
			upsert(session, edits);
		});
		check("after restoring the sibling's attribute", Map.of(UNGROUPED, List.of(1, 2)));
	}

	@Test
	@DisplayName("Withdraws a shared group once its only qualifying row is removed")
	void shouldWithdrawGroupWithOnlyNonqualifyingSibling() {
		start(true, true, 3, true);
		write(session -> addRow(newProduct(session, 1), 1, 20L, 3).upsertVia(session));
		edit(owner -> addRow(owner, 1, 10L, 3));
		check("before removing the qualifying row", Map.of(3, List.of(1, 2)), true);
		edit(owner -> removeRow(owner, 10L));
		check("after removing the qualifying row", Map.of(3, List.of(2)), true);
		assertEquals(Set.of(), partitionFacets(EntityIndexType.REFERENCED_ENTITY, 1, 20L));
		assertEquals(Set.of(), partitionFacets(EntityIndexType.REFERENCED_GROUP_ENTITY, 3, 20L));
	}

	/**
	 * @param session reader for the edited owner
	 * @param priority representative value identifying the row
	 * @return the row's stored identity
	 */
	@Nonnull
	private static ReferenceKey rowKey(@Nonnull EvitaSessionContract session, long priority) {
		return product(session, 1).getReferences(PARAMETERS).stream()
			.filter(row -> hasPriority(row, priority)).findFirst().orElseThrow().getReferenceKey();
	}

	/**
	 * @param session writer for the edited owner
	 * @param edits mutations in the order to apply them
	 */
	private static void upsert(@Nonnull EvitaSessionContract session, @Nonnull List<LocalMutation<?, ?>> edits) {
		session.upsertEntity(new EntityUpsertMutation(PRODUCT, 1, EntityExistence.MUST_EXIST, edits));
	}

	/**
	 * @param type referenced entity or group index type
	 * @param target primary key of the referenced entity or group
	 * @param priority representative value of the partition
	 * @return the partition's facet memberships, empty if the partition is absent
	 */
	@Nonnull
	private Set<Membership> partitionFacets(@Nonnull EntityIndexType type, int target, long priority) {
		return facetContent(products().getIndexByKeyIfExists(new EntityIndexKey(
			type, Scope.LIVE, new RepresentativeReferenceKey(new ReferenceKey(PARAMETERS, target), new Long[]{priority})
		)));
	}

	/**
	 * Sets up a shared category and an untouched product in group three.
	 *
	 * @param live whether to activate the catalog before product writes
	 * @param groupIndex whether to index the group component as well as the target component
	 */
	private void start(boolean live, boolean groupIndex) {
		start(live, groupIndex, 3, false);
	}

	/**
	 * @param live whether to activate the catalog before product writes
	 * @param groupIndex whether to index the group component
	 * @param neighbourGroup the untouched product's initial group, or zero for no group
	 * @param conditional whether the facet depends on the row attribute
	 */
	private void start(boolean live, boolean groupIndex, int neighbourGroup, boolean conditional) {
		start(live, groupIndex, neighbourGroup, 10L,
			conditional ? "$reference.attributes['facetEnabled'] ?? false" : null, true, true);
	}

	/**
	 * @param live whether to activate the catalog before product writes
	 * @param groupIndex whether to index the group component
	 * @param neighbourGroup the untouched product's initial group, or zero for no group
	 * @param priority representative value of the untouched product's row
	 * @param condition facet condition, or null for unconditional faceting
	 * @param partition whether to index parameters for partitioning
	 * @param filterPriority whether to index the priority attribute for filtering
	 */
	private void start(
		boolean live, boolean groupIndex, int neighbourGroup, long priority,
		@Nullable String condition, boolean partition, boolean filterPriority
	) {
		start(live, groupIndex, neighbourGroup, priority, condition, partition, filterPriority, false);
	}

	/**
	 * @param live whether to activate the catalog before product writes
	 * @param groupIndex whether to index the group component
	 * @param neighbourGroup the untouched product's initial group, or zero for no group
	 * @param priority representative value of the untouched product's row
	 * @param condition facet condition, or null for unconditional faceting
	 * @param partition whether to index parameters for partitioning
	 * @param filterPriority whether to index the priority attribute for filtering
	 * @param facetArchived whether to apply the facet condition in the archived scope too
	 */
	private void start(
		boolean live, boolean groupIndex, int neighbourGroup, long priority,
		@Nullable String condition, boolean partition, boolean filterPriority, boolean facetArchived
	) {
		final boolean hierarchical = condition != null && condition.contains("$entity.parentEntity");
		write(session -> {
			session.defineEntitySchema(CATEGORY).updateVia(session);
			session.defineEntitySchema(PARAMETER).updateVia(session);
			final EntitySchemaBuilder productSchema = session.defineEntitySchema(PRODUCT);
			if (hierarchical) {
				productSchema.withHierarchy();
			}
			productSchema
				.withReferenceToEntity(CATEGORY, CATEGORY, ZERO_OR_ONE, ref -> ref.indexedForFilteringAndPartitioning())
				.withReferenceToEntity(PARAMETERS, PARAMETER, ZERO_OR_MORE_WITH_DUPLICATES, ref -> {
					if (partition) {
						ref.indexedForFilteringAndPartitioning();
					} else {
						ref.indexedForFiltering();
					}
					ref.faceted().withGroupTypeRelatedToEntity(PARAMETER)
						.withAttribute(
							PRIORITY, Long.class, attr -> attr.filterable(() -> filterPriority).representative()
						)
						.withAttribute(ENABLED, Boolean.class)
						.withAttribute(DIVISOR, Integer.class, attr -> attr.nullable());
					if (condition != null) {
						ref.facetedPartially(ExpressionFactory.parse(condition));
						if (facetArchived) {
							ref.facetedPartiallyInScope(Scope.ARCHIVED, ExpressionFactory.parse(condition));
						}
					}
					if (groupIndex) {
						ref.indexedWithComponents(REFERENCED_ENTITY, REFERENCED_GROUP_ENTITY);
					}
				})
				.updateVia(session);
			session.createNewEntity(CATEGORY, 1).upsertVia(session);
			session.createNewEntity(CATEGORY, 2).upsertVia(session);
			for (int id = 1; id <= 5; id++) {
				session.createNewEntity(PARAMETER, id).upsertVia(session);
			}
		});
		if (live) {
			try (EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG)) {
				session.goLiveAndClose();
			}
		}
		assertEquals(live ? CatalogState.ALIVE : CatalogState.WARMING_UP,
			this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getCatalogState());
		write(session -> {
			final EntityBuilder neighbour = newProduct(session, 2);
			if (hierarchical) {
				session.createNewEntity(PRODUCT, 5).upsertVia(session);
				neighbour.setParent(5);
			}
			addRow(neighbour, 1, priority, neighbourGroup).upsertVia(session);
		});
	}

	/** Seeds the edited product with its first row. */
	private void seedOwner() {
		write(session -> addRow(newProduct(session, 1), 1, 10L, 3).upsertVia(session));
	}

	/** Establishes two rows sharing group three. */
	private void seedSharedGroup() {
		seedOwner();
		edit(owner -> addRow(owner, 1, 20L, 3));
	}

	/**
	 * @param group second row's group, or zero for no group
	 * @return all memberships for facet one with the first row and neighbour still in group three
	 */
	@Nonnull
	private static Map<Integer, List<Integer>> groupsWithSecondRowIn(int group) {
		return group == 3 ? Map.of(3, List.of(1, 2)) : Map.of(3, List.of(1, 2), group, List.of(1));
	}

	/**
	 * @param action catalog write to commit
	 */
	private void write(@Nonnull Consumer<EvitaSessionContract> action) {
		this.evita.updateCatalog(TEST_CATALOG, action);
	}

	/**
	 * @param action edit to apply to the current stored entity
	 */
	private void edit(@Nonnull Consumer<EntityBuilder> action) {
		write(session -> {
			final EntityBuilder owner = product(session, 1).openForWrite();
			action.accept(owner);
			owner.upsertVia(session);
		});
	}

	/**
	 * @param session writer session
	 * @param id product primary key
	 * @return builder belonging to the product's category partition
	 */
	@Nonnull
	private static EntityBuilder newProduct(@Nonnull EvitaSessionContract session, int id) {
		return session.createNewEntity(PRODUCT, id).setReference(CATEGORY, id == 3 ? 2 : 1);
	}

	/**
	 * @param session reader session
	 * @param id product primary key
	 * @return product with all stored reference rows
	 */
	@Nonnull
	private static SealedEntity product(@Nonnull EvitaSessionContract session, int id) {
		return session.getEntity(PRODUCT, id, entityFetchAllContent()).orElseThrow();
	}

	/**
	 * @param owner builder receiving the new row
	 * @param facet referenced parameter primary key
	 * @param priority representative value of the new row
	 * @param group group primary key, or zero for an ungrouped row
	 * @return the supplied builder
	 */
	@Nonnull
	private static EntityBuilder addRow(@Nonnull EntityBuilder owner, int facet, long priority, int group) {
		return owner.setOrUpdateReference(PARAMETERS, facet, ref -> false, ref -> {
			ref.setAttribute(PRIORITY, priority);
			ref.setAttribute(ENABLED, priority % 20L != 0);
			if (group != UNGROUPED) {
				ref.setGroup(group);
			}
		});
	}

	/**
	 * @param owner builder from which to remove the row
	 * @param priority representative value identifying the row
	 */
	private static void removeRow(@Nonnull EntityBuilder owner, long priority) {
		owner.removeReferences(PARAMETERS, ref -> hasPriority(ref, priority));
	}

	/**
	 * @param ref candidate row
	 * @param priority representative value to match
	 * @return whether the row is a parameter reference with this value
	 */
	private static boolean hasPriority(@Nonnull ReferenceContract ref, long priority) {
		return PARAMETERS.equals(ref.getReferenceName()) && Long.valueOf(priority).equals(ref.getAttribute(PRIORITY));
	}

	/**
	 * @return current product collection after the last write
	 */
	@Nonnull
	private EntityCollection products() {
		final EntityCollectionContract products = this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG)
			.getCollectionForEntity(PRODUCT).orElseThrow();
		return (EntityCollection) products;
	}

	/**
	 * Compares stored rows, global and category index memberships, facet selection and summary counts.
	 *
	 * @param phase write boundary being verified
	 * @param groups expected group memberships for facet one
	 */
	private void check(@Nonnull String phase, @Nonnull Map<Integer, List<Integer>> groups) {
		check(phase, groups, false);
	}

	/**
	 * Compares stored rows, global and category index memberships, facet selection and summary counts.
	 *
	 * @param phase write boundary being verified
	 * @param groups expected group memberships for facet one
	 * @param conditional whether to consider only qualifying rows
	 */
	private void check(@Nonnull String phase, @Nonnull Map<Integer, List<Integer>> groups, boolean conditional) {
		final EntityCollection collection = products();
		final List<Integer> hits = groups.values().stream().flatMap(List::stream).distinct().sorted()
			.filter(id -> groups.values().stream().allMatch(owners -> owners.contains(id))).toList();
		final Map<Integer, Integer> counts = createHashMap(groups.size());
		final Set<Membership> expected = createHashSet(4);
		groups.forEach((group, owners) -> {
			counts.put(group, owners.size());
			owners.forEach(owner -> expected.add(new Membership(1, group, owner)));
		});
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			assertEquals(expected, storedMemberships(storedProducts(session), conditional), phase + " stored rows");
			final EvitaResponse<EntityReferenceContract> response = session.query(
				query(collection(PRODUCT), filterBy(userFilter(facetHaving(PARAMETERS, entityPrimaryKeyInSet(1)))),
					require(referenceSummaryOfReference(PARAMETERS))),
				EntityReferenceContract.class
			);
			final List<Integer> actualHits = response.getRecordData().stream()
				.map(EntityReferenceContract::getPrimaryKey).sorted().toList();
			final Map<Integer, Integer> actualCounts = summaryCounts(response.getExtraResult(ReferenceSummary.class));
			assertAll(phase,
				() -> assertEquals(expected, facetContent(getGlobalIndex(collection)), "global memberships"),
				() -> assertEquals(expected,
					facetContent(getReferencedEntityIndex(collection, CATEGORY, 1)), "category memberships"),
				() -> assertEquals(hits, actualHits, "facet selection"),
				() -> assertEquals(counts, actualCounts, "reference summary counts")
			);
		});
	}

	/**
	 * @param summary query summary, possibly absent when there are no facet entries
	 * @return counts per group of facet one, using zero as the ungrouped key
	 */
	@Nonnull
	private static Map<Integer, Integer> summaryCounts(@Nullable ReferenceSummary summary) {
		final Map<Integer, Integer> counts = createHashMap(4);
		if (summary != null) {
			for (final ReferenceGroupStatistics group : summary.getReferenceStatistics()) {
				if (PARAMETERS.equals(group.getReferenceName())) {
					final FacetStatistics facet = group.getFacetStatistics(1);
					if (facet != null) {
						counts.put(group.getGroupEntity() == null ? UNGROUPED : group.getGroupEntity().getPrimaryKey(),
							facet.getCount());
					}
				}
			}
		}
		return counts;
	}

	/**
	 * @param index index to read, possibly absent when there are no owners
	 * @return distinct stored memberships, including entries for deleted owners if present
	 */
	@Nonnull
	private static Set<Membership> facetContent(@Nullable EntityIndex index) {
		final Set<Membership> result = createHashSet(16);
		final FacetReferenceIndex facets = index == null ? null : index.getFacetingEntities().get(PARAMETERS);
		if (facets != null) {
			readGroup(result, UNGROUPED, facets.getNotGroupedFacets());
			for (final FacetGroupIndex group : facets.getGroupedFacets()) {
				readGroup(result, group.getGroupId(), group);
			}
		}
		return result;
	}

	/**
	 * @param result destination for memberships
	 * @param group group primary key, or zero for the ungrouped bucket
	 * @param bucket facet bitmaps, possibly absent
	 */
	private static void readGroup(@Nonnull Set<Membership> result, int group, @Nullable FacetGroupIndex bucket) {
		if (bucket != null) {
			bucket.getAsMap().forEach((facet, owners) ->
				Arrays.stream(owners.getArray()).forEach(owner -> result.add(new Membership(facet, group, owner))));
		}
	}

	/** A single indexed facet membership. */
	private record Membership(int facet, int group, int owner) {}

	/**
	 * Compares every committed write with a model built from the stored reference rows.
	 *
	 * @param seed random sequence seed
	 * @param live whether writes run in a transactional catalog
	 * @param groupIndex whether the group component is indexed
	 * @param conditional whether the facet depends on the row attribute
	 */
	@ParameterizedTest(name = "seed={0}, live={1}, group indexing={2}, conditional={3}")
	@CsvSource({
		"19, false, false, false", "37, true, false, false", "81, true, true, false", "42, false, true, false",
		"19, false, false, true", "37, true, false, true", "59, true, true, true", "63, false, true, true"
	})
	@DisplayName("Matches stored rows after seeded edits to several owners")
	void shouldMatchStoredRowsAfterSeededEdits(long seed, boolean live, boolean groupIndex, boolean conditional) {
		final int initialGroup = groupIndex ? UNGROUPED : 3;
		start(live, groupIndex, initialGroup, conditional);
		write(session -> addRow(newProduct(session, 1), 1, 10L, initialGroup).upsertVia(session));
		write(session -> addRow(newProduct(session, 3), 2, 20L, groupIndex ? UNGROUPED : 4).upsertVia(session));
		checkModel("seed " + seed + ", step 0", conditional);
		final Random random = new Random(seed);
		final RandomEdit[] operations = RandomEdit.values();
		AssertionError firstMismatch = null;
		for (int step = 1; step <= 42; step++) {
			final int owner = random.nextInt(1, 4);
			final RandomEdit operation = operations[random.nextInt(operations.length)];
			final String phase = "seed " + seed + ", step " + step + ", owner " + owner + ", " + operation;
			write(session -> applyRandomEdit(session, random, owner, operation));
			try {
				checkModel(phase, conditional);
			} catch (AssertionError mismatch) {
				if (firstMismatch == null) {
					firstMismatch = mismatch;
				}
			}
		}
		if (firstMismatch != null) {
			throw firstMismatch;
		}
	}

	/**
	 * Applies one write, choosing existing rows from the builder so batched edits can share a target.
	 *
	 * @param session writer session
	 * @param random seeded random source
	 * @param owner edited product primary key
	 * @param operation edit to apply if the owner exists, otherwise the owner is recreated
	 */
	private static void applyRandomEdit(
		@Nonnull EvitaSessionContract session, @Nonnull Random random, int owner, @Nonnull RandomEdit operation
	) {
		final SealedEntity stored = session.getEntity(PRODUCT, owner, entityFetchAllContent()).orElse(null);
		if (stored == null) {
			addRow(newProduct(session, owner), random.nextInt(1, 4), 10L, random.nextInt(3, 6)).upsertVia(session);
		} else if (operation == RandomEdit.DELETE_OWNER) {
			assertTrue(session.deleteEntity(PRODUCT, owner));
		} else {
			final EntityBuilder builder = stored.openForWrite();
			final int edits = operation == RandomEdit.EDIT_MULTIPLE_ROWS ? 3 : 1;
			for (int i = 0; i < edits; i++) {
				editRandomRow(builder, random, operation == RandomEdit.EDIT_MULTIPLE_ROWS
					? RandomEdit.values()[random.nextInt(5)] : operation);
			}
			builder.upsertVia(session);
		}
	}

	/**
	 * @param builder current product, including any earlier edits in this write
	 * @param random seeded random source
	 * @param operation row edit selector
	 */
	private static void editRandomRow(
		@Nonnull EntityBuilder builder, @Nonnull Random random, @Nonnull RandomEdit operation
	) {
		final List<ReferenceContract> rows = List.copyOf(builder.getReferences(PARAMETERS));
		final List<ReferenceContract> candidates = switch (operation) {
			case SET_GROUP -> rows.stream().filter(row -> groupOf(row) == UNGROUPED).toList();
			case CHANGE_GROUP, REMOVE_GROUP -> rows.stream().filter(row -> groupOf(row) != UNGROUPED).toList();
			case ADD_ROW, REMOVE_ROW -> rows;
			default -> throw new IllegalArgumentException("Expected a row edit, got " + operation);
		};
		if (candidates.isEmpty() || operation == RandomEdit.ADD_ROW) {
			final long priority = rows.stream().mapToLong(ref -> ref.<Long>getAttribute(PRIORITY)).max().orElse(0) + 10;
			addRow(builder, random.nextInt(1, 4), priority, random.nextBoolean() ? UNGROUPED : random.nextInt(3, 6));
		} else {
			final ReferenceContract row = candidates.get(random.nextInt(candidates.size()));
			final long priority = row.getAttribute(PRIORITY);
			switch (operation) {
				case REMOVE_ROW -> removeRow(builder, priority);
				case REMOVE_GROUP ->
					builder.updateReferences(ref -> hasPriority(ref, priority), ref -> ref.removeGroup());
				case SET_GROUP, CHANGE_GROUP -> {
					final int group = operation == RandomEdit.SET_GROUP ? random.nextInt(3, 6)
						: 3 + (groupOf(row) - 3 + random.nextInt(1, 3)) % 3;
					builder.updateReferences(ref -> hasPriority(ref, priority), ref -> ref.setGroup(group));
				}
				default -> throw new IllegalArgumentException("Expected an edit to an existing row, got " + operation);
			}
		}
	}

	/** Edits sampled by the seeded model. The first five operate on a single row. */
	private enum RandomEdit {
		ADD_ROW, REMOVE_ROW, SET_GROUP, CHANGE_GROUP, REMOVE_GROUP, EDIT_MULTIPLE_ROWS, DELETE_OWNER
	}

	/**
	 * @param ref stored reference row
	 * @return its group primary key or zero when it has no live group
	 */
	private static int groupOf(@Nonnull ReferenceContract ref) {
		return ref.getGroup().filter(group -> group.exists()).map(EntityReferenceContract::getPrimaryKey)
			.orElse(UNGROUPED);
	}

	/**
	 * Compares index memberships to stored rows in a read session.
	 *
	 * @param phase assertion context
	 * @param conditional whether to consider only qualifying rows
	 */
	private void checkModel(@Nonnull String phase, boolean conditional) {
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			checkModel(session, phase, conditional);
		});
	}

	/**
	 * Compares the global index and every advertised reduced index to stored rows.
	 *
	 * @param session reader for the committed catalog
	 * @param phase assertion context including the seed and step
	 * @param conditional whether to consider only qualifying rows
	 */
	private void checkModel(@Nonnull EvitaSessionContract session, @Nonnull String phase, boolean conditional) {
		final EntityCollection collection = products();
		final List<SealedEntity> owners = storedProducts(session);
		final List<EntityIndex> typeIndexes = Arrays.asList(
			getReferencedEntityTypeIndex(collection, Scope.LIVE, CATEGORY),
			getReferencedEntityTypeIndex(collection, Scope.LIVE, PARAMETERS),
			getReferencedGroupEntityTypeIndex(collection, Scope.LIVE, PARAMETERS)
		);
		final List<EntityIndex> indexes = new ArrayList<>();
		indexes.add(getGlobalIndex(collection));
		for (final EntityIndex typeIndex : typeIndexes) {
			if (typeIndex instanceof ReferencedTypeEntityIndex type) {
				type.forEachReferenceIndexPrimaryKey(id -> {
					final EntityIndex index = collection.getIndexByPrimaryKeyIfExists(id);
					assertNotNull(index, phase + ", advertised index " + id);
					indexes.add(index);
				});
			}
		}
		if (!owners.isEmpty()) {
			assertTrue(indexes.size() > 1, phase + ": expected an advertised reduced index");
		}
		assertAll(phase, indexes.stream().map(index -> () -> {
			final List<SealedEntity> partitionOwners = index instanceof AbstractReducedEntityIndex reduced
				? owners.stream().filter(owner -> belongsTo(owner, reduced)).toList()
				: owners;
			assertEquals(
				storedMemberships(partitionOwners, conditional), facetContent(index),
				index == null ? "global index" : index.getIndexKey().toString()
			);
		}));
	}

	/**
	 * @param session reader for the committed catalog
	 * @return existing live products, loaded by primary key
	 */
	@Nonnull
	private static List<SealedEntity> storedProducts(@Nonnull EvitaSessionContract session) {
		final List<SealedEntity> owners = new ArrayList<>(3);
		for (int id = 1; id <= 3; id++) {
			session.getEntity(PRODUCT, id, entityFetchAllContent()).ifPresent(owners::add);
		}
		return owners;
	}

	/**
	 * @param owners stored products belonging to the scope or partition being checked
	 * @param conditional whether to consider only qualifying rows
	 * @return memberships supported by at least one stored row
	 */
	@Nonnull
	private static Set<Membership> storedMemberships(@Nonnull List<SealedEntity> owners, boolean conditional) {
		final Set<Membership> expected = createHashSet(16);
		for (final SealedEntity owner : owners) {
			for (final ReferenceContract row : owner.getReferences(PARAMETERS)) {
				if (row.exists() && (!conditional || Boolean.TRUE.equals(row.getAttribute(ENABLED)))) {
					expected.add(new Membership(row.getReferencedPrimaryKey(), groupOf(row), owner.getPrimaryKey()));
				}
			}
		}
		return expected;
	}

	/**
	 * @param owner stored product
	 * @param index reduced index with a category, representative target, or group discriminator
	 * @return whether a stored row makes the product a member of this partition
	 */
	private static boolean belongsTo(@Nonnull SealedEntity owner, @Nonnull AbstractReducedEntityIndex index) {
		final String reference = index.getReferenceKey().referenceName();
		final int key = index.getReferenceKey().primaryKey();
		final Object[] representativeValues = index.getRepresentativeReferenceKey().representativeAttributeValues();
		return owner.getReferences(reference).stream().filter(ReferenceContract::exists).anyMatch(row ->
			(index.getIndexKey().type() == EntityIndexType.REFERENCED_GROUP_ENTITY
				? groupOf(row) == key : row.getReferencedPrimaryKey() == key)
				&& (representativeValues.length == 0 || representativeValues[0].equals(row.getAttribute(PRIORITY)))
		);
	}
}
