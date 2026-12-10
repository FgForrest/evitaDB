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

package io.evitadb.index.hierarchy;

import io.evitadb.api.query.order.TraversalMode;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.deferred.DeferredFormula;
import io.evitadb.core.transaction.memory.WarmUpSavepoint;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.hierarchy.predicate.HierarchyFilteringPredicate;
import io.evitadb.index.hierarchy.predicate.MatchNodeIdHierarchyFilteringPredicate;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.HierarchyIndexStoragePart;
import io.evitadb.test.duration.TimeBoundedTestSupport;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.UnaryOperator;

import static io.evitadb.utils.AssertionUtils.assertStateAfterCommit;
import static io.evitadb.utils.AssertionUtils.assertStateAfterRollback;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.HIERARCHY;

/**
 * This test verifies contract of {@link HierarchyIndex} class.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Tag(INDEXING)
@Tag(HIERARCHY)
class HierarchyIndexTest implements TimeBoundedTestSupport {
	private HierarchyIndex hierarchyIndex;

	/**
	 * Creates base tree of following structure:
	 *
	 * 6/
	 * ├─ 3/
	 * │  ├─ 1/
	 * │  ├─ 2/
	 * ├─ 8/
	 * │  ├─ 9/
	 * │  │  ├─ 10/
	 * │  │  ├─ 11/
	 * │  │  ├─ 12/
	 * 7/
	 * ├─ 4/
	 * ├─ 5/
	 * │  ├─ 0/
	 */
	@BeforeEach
	void setUp() {
		this.hierarchyIndex = new HierarchyIndex();
		this.hierarchyIndex.addNode(0, 5);
		this.hierarchyIndex.addNode(1, 3);
		this.hierarchyIndex.addNode(2, 3);
		this.hierarchyIndex.addNode(3, 6);
		this.hierarchyIndex.addNode(4, 7);
		this.hierarchyIndex.addNode(5, 7);
		this.hierarchyIndex.addNode(6, null);
		this.hierarchyIndex.addNode(7, null);
		this.hierarchyIndex.addNode(8, 6);
		this.hierarchyIndex.addNode(9, 8);
		this.hierarchyIndex.addNode(10, 9);
		this.hierarchyIndex.addNode(11, 9);
		this.hierarchyIndex.addNode(12, 9);
	}

	@Nested
	@DisplayName("Ordered listing from roots")
	class TraversalOrderListingTest {

		@Test
		void shouldListEntireTree() {
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromRoot();
			assertArrayEquals(
				new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12},
				nodeIds.getArray()
			);
		}

		@Test
		void shouldReturnBreadthFirstArray() {
			assertArrayEquals(
				new int[] {6, 7, 3, 8, 4, 5, 1, 2, 9, 0, 10, 11, 12},
				HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromRoot(TraversalMode.BREADTH_FIRST, UnaryOperator.identity()).getArray()
			);
		}

		@Test
		void shouldReturnDepthFirstArray() {
			assertArrayEquals(
				new int[] {6, 3, 1, 2, 8, 9, 10, 11, 12, 7, 4, 5, 0},
				HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromRoot(TraversalMode.DEPTH_FIRST, UnaryOperator.identity()).getArray()
			);
		}

		@Test
		void shouldReturnBreadthFirstArrayReversed() {
			assertArrayEquals(
				new int[] {7, 6, 5, 4, 8, 3, 0, 9, 2, 1, 12, 11, 10},
				HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromRoot(TraversalMode.BREADTH_FIRST, ArrayUtils::reverse).getArray()
			);
		}

		@Test
		void shouldReturnDepthFirstArrayReversed() {
			assertArrayEquals(
				new int[] {7, 5, 0, 4, 6, 8, 9, 12, 11, 10, 3, 2, 1},
				HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromRoot(TraversalMode.DEPTH_FIRST, ArrayUtils::reverse).getArray()
			);
		}
	}

	@Nested
	@DisplayName("Node navigation")
	class NodeNavigationTest {

		@Test
		void shouldComputeAllHierarchyNodesExceptOrphans() {
			HierarchyIndexTest.this.hierarchyIndex.addNode(100, 1000);
			HierarchyIndexTest.this.hierarchyIndex.addNode(101, 1000);
			HierarchyIndexTest.this.hierarchyIndex.addNode(103, 999);

			final Formula allNodesFormula = HierarchyIndexTest.this.hierarchyIndex.getAllHierarchyNodesFormula();
			assertArrayEquals(
				new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12},
				allNodesFormula.compute().getArray()
			);
		}

		@Test
		void shouldFindParentNode() {
			assertEquals(6, HierarchyIndexTest.this.hierarchyIndex.getParentNode(3).getAsInt());
			assertTrue(HierarchyIndexTest.this.hierarchyIndex.getParentNode(6).isEmpty());
			assertThrows(EvitaInvalidUsageException.class, () -> HierarchyIndexTest.this.hierarchyIndex.getParentNode(99));
		}
	}

	@Nested
	@DisplayName("Visitor traversal")
	class VisitorTraversalTest {

		@Test
		void shouldTraverseRootNodes() {
			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchy(
				(node, level, distance, childrenTraverser) -> {
					nodeIds.append(node.entityPrimaryKey()).append("|");
					levels.append(level).append("|");
					distances.append(distance).append("|");
				}
			);
			assertEquals("|6|7|", nodeIds.toString());
			assertEquals("|1|1|", levels.toString());
			assertEquals("|1|1|", distances.toString());
		}

		@Test
		void shouldTraverseEntireTreeTopDown() {
			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchy(
				(node, level, distance, childrenTraverser) -> {
					nodeIds.append(node.entityPrimaryKey()).append("|");
					levels.append(level).append("|");
					distances.append(distance).append("|");
					childrenTraverser.run();
				}
			);
			assertEquals("|6|3|1|2|8|9|10|11|12|7|4|5|0|", nodeIds.toString());
			assertEquals("|1|2|3|3|2|3|4|4|4|1|2|2|3|", levels.toString());
			assertEquals("|1|2|3|3|2|3|4|4|4|1|2|2|3|", distances.toString());
		}

		@Test
		void shouldTraverseEntireTreeBottomUp() {
			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchy(
				(node, level, distance, childrenTraverser) -> {
					childrenTraverser.run();
					nodeIds.append(node.entityPrimaryKey()).append("|");
					levels.append(level).append("|");
					distances.append(distance).append("|");
				}
			);
			assertEquals("|1|2|3|10|11|12|9|8|6|4|0|5|7|", nodeIds.toString());
			assertEquals("|3|3|2|4|4|4|3|2|1|2|3|2|1|", levels.toString());
			assertEquals("|3|3|2|4|4|4|3|2|1|2|3|2|1|", distances.toString());
		}

		@Test
		void shouldTraverseSubTreeExcludingInnerSubTree() {
			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyFromNode(
				(node, level, distance, childrenTraverser) -> {
					childrenTraverser.run();
					nodeIds.append(node.entityPrimaryKey()).append("|");
					levels.append(level).append("|");
					distances.append(distance).append("|");
				},
				6, false, new MatchNodeIdHierarchyFilteringPredicate(9).negate()
			);
			assertEquals("|1|2|3|8|6|", nodeIds.toString());
			assertEquals("|3|3|2|2|1|", levels.toString());
			assertEquals("|2|2|1|1|0|", distances.toString());
		}

		@Test
		void shouldTraverseEntireTreeFromParent() {
			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyFromNode(
				(node, level, distance, childrenTraverser) -> {
					childrenTraverser.run();
					nodeIds.append(node.entityPrimaryKey()).append("|");
					levels.append(level).append("|");
					distances.append(distance).append("|");
				},
				9, false
			);
			assertEquals("|10|11|12|9|", nodeIds.toString());
			assertEquals("|4|4|4|3|", levels.toString());
			assertEquals("|1|1|1|0|", distances.toString());
		}

		@Test
		void shouldTraverseEntireTreeToRoot() {
			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyToRoot(
				(node, level, distance, childrenTraverser) -> {
					childrenTraverser.run();
					nodeIds.append(node.entityPrimaryKey()).append("|");
					levels.append(level).append("|");
					distances.append(distance).append("|");
				},
				12
			);
			assertEquals("|6|8|9|12|", nodeIds.toString());
			assertEquals("|1|2|3|4|", levels.toString());
			assertEquals("|3|2|1|0|", distances.toString());
		}

		@Test
		void shouldTraverseEntireTreeFromParentExcludingIt() {
			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyFromNode(
				(node, level, distance, childrenTraverser) -> {
					childrenTraverser.run();
					nodeIds.append(node.entityPrimaryKey()).append("|");
					levels.append(level).append("|");
					distances.append(distance).append("|");
				},
				9, true
			);
			assertEquals("|10|11|12|", nodeIds.toString());
			assertEquals("|3|3|3|", levels.toString());
			assertEquals("|1|1|1|", distances.toString());
		}
	}

	@Nested
	@DisplayName("Filtered listing from roots and ancestor traversal")
	class FilteredListingTest {

		@Test
		void shouldListEntireTreeExcludingParts() {
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromRoot(
				new MatchNodeIdHierarchyFilteringPredicate(9)
					.or(new MatchNodeIdHierarchyFilteringPredicate(5))
					.negate()
			);
			assertArrayEquals(
				new int[]{1, 2, 3, 4, 6, 7, 8},
				nodeIds.getArray()
			);
		}

		@Test
		void shouldListNodesIncludingParents() {
			// Create a bitmap with nodes 1, 10, and 0
			final Bitmap inputNodes = new BaseBitmap(1, 10, 0);

			// Call the method being tested
			final Bitmap resultNodes = HierarchyIndexTest.this.hierarchyIndex.listNodesIncludingParents(inputNodes);

			// Verify the result contains all the expected nodes
			// Node 1 and its parent 3 and grandparent 6
			// Node 10 and its parent 9, grandparent 8, and great-grandparent 6
			// Node 0 and its parent 5 and grandparent 7
			assertArrayEquals(
				new int[]{0, 1, 3, 5, 6, 7, 8, 9, 10},
				resultNodes.getArray()
			);
		}
	}

	@Nested
	@DisplayName("Subtree listing")
	class SubTreeListingTest {

		@Test
		void shouldListSubTreeIncludingItself() {
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentIncludingItself(8);
			assertArrayEquals(
				new int[]{8, 9, 10, 11, 12},
				nodeIds.getArray()
			);
		}

		@Test
		void shouldListSubTreeIncludingItselfExcludingSubTrees() {
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentIncludingItself(
				6,
				new MatchNodeIdHierarchyFilteringPredicate(3)
					.or(new MatchNodeIdHierarchyFilteringPredicate(9))
					.negate()
			);
			assertArrayEquals(
				new int[]{6, 8},
				nodeIds.getArray()
			);
		}

		@Test
		void shouldListSubTree() {
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParent(8);
			assertArrayEquals(
				new int[]{9, 10, 11, 12},
				nodeIds.getArray()
			);
		}

		@Test
		void shouldListSubTreeExcludingSubTrees() {
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParent(
				6,
				new MatchNodeIdHierarchyFilteringPredicate(3)
					.or(new MatchNodeIdHierarchyFilteringPredicate(9))
					.negate()
			);
			assertArrayEquals(
				new int[]{8},
				nodeIds.getArray()
			);
		}
	}

	@Nested
	@DisplayName("Mutation")
	class MutationTest {

		@Test
		void shouldInsertNewNode() {
			HierarchyIndexTest.this.hierarchyIndex.addNode(20, 9);
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentDownTo(9, 1);
			assertArrayEquals(
				new int[]{10, 11, 12, 20},
				nodeIds.getArray()
			);
		}

		@Test
		void shouldInsertNewOrphanNodeAndThenInterleavingParentNode() {
			HierarchyIndexTest.this.hierarchyIndex.addNode(30, 20);
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParent(9);
			assertArrayEquals(
				new int[]{10, 11, 12},
				nodeIds.getArray()
			);
			HierarchyIndexTest.this.hierarchyIndex.addNode(20, 9);
			final Bitmap nodeIdsAgain = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParent(9);
			assertArrayEquals(
				new int[]{10, 11, 12, 20, 30},
				nodeIdsAgain.getArray()
			);
		}

		@Test
		void shouldMoveExistingNodeWithSubTree() {
			HierarchyIndexTest.this.hierarchyIndex.addNode(9, 5);
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentIncludingItself(8);
			assertArrayEquals(
				new int[]{8},
				nodeIds.getArray()
			);
			final Bitmap nodeIdsFromDifferentTreePart = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentIncludingItself(5);
			assertArrayEquals(
				new int[]{0, 5, 9, 10, 11, 12},
				nodeIdsFromDifferentTreePart.getArray()
			);
		}

		@Test
		void shouldRemoveNodeAndLeaveOrphans() {
			HierarchyIndexTest.this.hierarchyIndex.removeNode(9);
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentIncludingItself(8);
			assertArrayEquals(
				new int[]{8},
				nodeIds.getArray()
			);
			final Bitmap orphanNodes = HierarchyIndexTest.this.hierarchyIndex.getOrphanHierarchyNodes();
			assertArrayEquals(
				new int[]{10, 11, 12},
				orphanNodes.getArray()
			);
		}

		@Test
		void shouldRelocateOrphan() {
			HierarchyIndexTest.this.hierarchyIndex.removeNode(9);
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentIncludingItself(8);
			assertArrayEquals(
				new int[]{8},
				nodeIds.getArray()
			);
			HierarchyIndexTest.this.hierarchyIndex.addNode(10, 3);
			final Bitmap nodeIdsFromDifferentTreePart = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentIncludingItself(3);
			assertArrayEquals(
				new int[]{1, 2, 3, 10},
				nodeIdsFromDifferentTreePart.getArray()
			);
			final Bitmap orphanNodes = HierarchyIndexTest.this.hierarchyIndex.getOrphanHierarchyNodes();
			assertArrayEquals(
				new int[]{11, 12},
				orphanNodes.getArray()
			);
		}

		@Test
		void shouldDetectAndAvoidCircularReferences() {
			// original dependency chain was 6 <- 8 <- 9 <- 10
			HierarchyIndexTest.this.hierarchyIndex.addNode(8, 10);
			// now we should be able to safely list node 6 without node 8 which becomes orphan
			final Bitmap nodeIds = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentIncludingItself(6);
			assertArrayEquals(
				new int[]{1, 2, 3, 6},
				nodeIds.getArray()
			);
			// now let's attach 9 to 6 again
			HierarchyIndexTest.this.hierarchyIndex.addNode(9, 6);
			final Bitmap nodeIdsAgain = HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromParentIncludingItself(6);
			assertArrayEquals(
				new int[]{1, 2, 3, 6, 8, 9, 10, 11, 12},
				nodeIdsAgain.getArray()
			);
		}

		/**
		 * Removing a root that has children orphans its entire subtree and drops the root from both the
		 * root set and the item index. The index has always behaved this way and the mutation layer now
		 * matches it, so {@link HierarchyIndex#removeNode} is reached for a removed root as well.
		 *
		 * The last assertion pins the state every broken-chain case depends on: an orphaned child keeps
		 * its dangling parent pointer, so 3 still reports 6 as its parent although 6 is gone from the
		 * item index.
		 */
		@Test
		@DisplayName("removing a root orphans its whole subtree and drops the root from the index")
		void shouldRemoveRootNodeAndOrphanItsSubtree() {
			// node 6 is a root holding the subtree 3/1/2 and 8/9/10/11/12
			assertNull(HierarchyIndexTest.this.hierarchyIndex.removeNode(6));

			assertArrayEquals(
				new int[]{7},
				HierarchyIndexTest.this.hierarchyIndex.getRootHierarchyNodes().getArray()
			);
			assertArrayEquals(
				new int[]{1, 2, 3, 8, 9, 10, 11, 12},
				HierarchyIndexTest.this.hierarchyIndex.getOrphanHierarchyNodes().getArray()
			);
			assertArrayEquals(
				new int[]{0, 4, 5, 7},
				HierarchyIndexTest.this.hierarchyIndex.listHierarchyNodesFromRoot().getArray()
			);
			// the removed root is gone from the item index as well
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> HierarchyIndexTest.this.hierarchyIndex.getParentNode(6)
			);
			assertEquals("The node `6` is not present in the index!", exception.getMessage());
			// the orphaned child still points at the primary key that has just disappeared
			assertEquals(OptionalInt.of(6), HierarchyIndexTest.this.hierarchyIndex.getParentNode(3));
		}
	}

	/**
	 * Pins how {@link HierarchyIndex#traverseHierarchyToRoot} behaves when the ancestor chain is
	 * broken, i.e. when a node still references a parent primary key that is no longer registered. One
	 * rule covers every depth: the walk reports the start node and every ancestor the item index still
	 * holds, passing through registered orphans on the way, and stops silently at the first primary key
	 * it cannot resolve. A parent it can resolve but has already visited counts as the very same break,
	 * which is what bounds the two ring cases below - a ring has no top, so nothing above the node the
	 * walk would revisit is reported. Distances keep counting from the start node, and every node of a
	 * fragment whose walk ended at a break or at a ring reports level -1 - the depth of such a fragment
	 * inside the whole tree cannot be known, and -1 is the same "not part of the tree" answer the downward
	 * traversals already report for such a node. These cases belong to issue #1365 - see
	 * `documentation/adr/2026-08-03-hierarchy-content-parents-behaviour.md`.
	 *
	 * The first case asserts that nothing is visited, which on its own would also hold if the traversal
	 * had become a no-op. The positive control that rules that out is
	 * {@link VisitorTraversalTest#shouldTraverseEntireTreeToRoot}, which pins the visited node ids,
	 * levels and distances for an intact chain built by the very same fixture.
	 */
	@Nested
	@DisplayName("Broken chain traversal to root")
	class BrokenChainTraversalTest {

		/**
		 * Depth one - the node the traversal starts from is itself absent from the item index. The
		 * traversal is skipped silently and the visitor is never called. This is the index level of
		 * matrix row K3, and it deliberately re-covers the guard that
		 * {@link EdgeCaseTest#shouldSilentlySkipTraverseToRootForAbsentNode} already exercises, by the
		 * removal route rather than by a node that was never registered.
		 */
		@Test
		@DisplayName("start node absent from the index visits nothing")
		void shouldSkipTraversalSilentlyWhenStartNodeIsAbsent() {
			// removing 9 leaves 10, 11 and 12 as orphans and takes 9 itself out of the item index
			HierarchyIndexTest.this.hierarchyIndex.removeNode(9);
			// the start node really is gone from the item index, so the silent skip cannot come from 9
			// having survived as an orphan
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> HierarchyIndexTest.this.hierarchyIndex.getParentNode(9)
			);

			final StringBuilder visited = new StringBuilder(128);
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyToRoot(
				(node, level, distance, childrenTraverser) -> visited.append(node.entityPrimaryKey()).append('|'),
				9
			);
			assertEquals("", visited.toString(), "Visitor must never be called for an absent start node");
		}

		/**
		 * Depth two - the start node is present as an orphan and its own parent is absent from the item
		 * index. The reachable fragment is the start node alone, so nothing above it is visited and the
		 * one node reported carries the unknown level -1. This is the index level of matrix row K4.
		 */
		@Test
		@DisplayName("start node whose parent is absent is visited alone at an unknown level")
		void shouldVisitStartNodeAloneWhenItsParentIsAbsent() {
			// 10 stays in the item index as an orphan, while its parent 9 is gone entirely
			HierarchyIndexTest.this.hierarchyIndex.removeNode(9);

			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyToRoot(
				(node, level, distance, childrenTraverser) -> {
					childrenTraverser.run();
					nodeIds.append(node.entityPrimaryKey()).append("|");
					levels.append(level).append("|");
					distances.append(distance).append("|");
				},
				10
			);
			assertEquals("|10|", nodeIds.toString());
			// the walk ended at a break, so how deep the fragment sits in the tree is not knowable
			assertEquals("|-1|", levels.toString());
			assertEquals("|0|", distances.toString());
		}

		/**
		 * Depth three - the start node's parent is present in the item index but registered as an orphan,
		 * and the break sits one node further up. The walk passes straight through the orphan and stops at
		 * the absent node above it, so both reachable nodes are reported. This is the index level of
		 * matrix row K5.
		 */
		@Test
		@DisplayName("walk passes through a registered orphan and stops at the absent node above it")
		void shouldWalkThroughRegisteredOrphanAndStopAtAbsentNodeAboveIt() {
			HierarchyIndexTest.this.hierarchyIndex.removeNode(9);
			// 20 hangs below the orphan 10, so it becomes an orphan itself
			HierarchyIndexTest.this.hierarchyIndex.addNode(20, 10);

			// 20 must really reach the orphan branch rather than the absent-start-node branch above: it
			// is registered, its parent is 10, and 10 itself is a registered orphan
			assertEquals(OptionalInt.of(10), HierarchyIndexTest.this.hierarchyIndex.getParentNode(20));
			assertTrue(
				HierarchyIndexTest.this.hierarchyIndex.getOrphanHierarchyNodes().contains(10),
				"Node 10 was expected to be registered as an orphan."
			);

			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyToRoot(
				(node, level, distance, childrenTraverser) -> {
					childrenTraverser.run();
					nodeIds.append(node.entityPrimaryKey()).append("|");
					levels.append(level).append("|");
					distances.append(distance).append("|");
				},
				20
			);
			// 9 is the first primary key the index cannot resolve, so the walk ends at the orphan 10
			assertEquals("|10|20|", nodeIds.toString());
			// both reachable nodes sit under a break, so neither of them has a knowable level
			assertEquals("|-1|-1|", levels.toString());
			assertEquals("|1|0|", distances.toString());
		}

		/**
		 * A ring - the chain leads back to a node the walk has already visited instead of ever reaching a
		 * top. Re-pointing a root at one of its own descendants detaches the whole fragment and leaves it
		 * closing on itself, so this is a state the index legitimately holds rather than a corrupted one.
		 * The walk has to treat the return to an already visited node as a break: both ring members are
		 * reported exactly once and the traversal terminates instead of following the ring forever.
		 */
		@Test
		@DisplayName("ring of orphans terminates and visits each of its nodes once")
		void shouldTerminateOnRingOfOrphansVisitingEachNodeOnce() {
			// 30 starts out as a root with 31 below it and is then re-pointed at 31, which detaches both of
			// them and leaves the ring 30 -> 31 -> 30
			HierarchyIndexTest.this.hierarchyIndex.addNode(30, null);
			HierarchyIndexTest.this.hierarchyIndex.addNode(31, 30);
			HierarchyIndexTest.this.hierarchyIndex.addNode(30, 31);

			// both ring members really are registered orphans pointing at each other
			assertEquals(OptionalInt.of(31), HierarchyIndexTest.this.hierarchyIndex.getParentNode(30));
			assertEquals(OptionalInt.of(30), HierarchyIndexTest.this.hierarchyIndex.getParentNode(31));
			final Bitmap orphanNodes = HierarchyIndexTest.this.hierarchyIndex.getOrphanHierarchyNodes();
			assertTrue(
				orphanNodes.contains(30) && orphanNodes.contains(31),
				"Both members of the ring were expected to be registered as orphans."
			);

			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			// the timeout is the point of this case - a walk that follows the ring never returns at all. The
			// bound is deliberately generous: it costs nothing on a passing run, because the walk returns the
			// instant it terminates, and the counterfactual it guards against is an infinite loop that no
			// smaller bound would catch any better on a contended surefire fork
			assertTimeoutPreemptively(
				Duration.ofSeconds(30),
				() -> HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyToRoot(
					(node, level, distance, childrenTraverser) -> {
						childrenTraverser.run();
						nodeIds.append(node.entityPrimaryKey()).append("|");
						levels.append(level).append("|");
						distances.append(distance).append("|");
					},
					30
				)
			);
			// the walk stops where it would have to visit 30 a second time, so 31 tops the two node fragment
			assertEquals("|31|30|", nodeIds.toString());
			// a ring has no top at all, which makes the level of everything on it unknowable
			assertEquals("|-1|-1|", levels.toString());
			assertEquals("|1|0|", distances.toString());
		}

		/**
		 * The same ring entered from outside rather than from one of its own members. The existing ring
		 * case starts on the ring, so the node the walk would revisit is the start node itself and the
		 * guard is only ever proven for the first position of the chain. Hanging an orphan below the ring
		 * moves the revisited node into the middle of the walk, which is the general position every
		 * production caller reaches it in: the walk collects the start node, both ring members, and then
		 * stops where it would have to visit the first ring member a second time.
		 */
		@Test
		@DisplayName("ring entered from a node below it terminates and visits each node once")
		void shouldTerminateWhenTheWalkEntersARingFromOutside() {
			// the very same ring as the case above - 30 and 31 pointing at each other, both detached
			HierarchyIndexTest.this.hierarchyIndex.addNode(30, null);
			HierarchyIndexTest.this.hierarchyIndex.addNode(31, 30);
			HierarchyIndexTest.this.hierarchyIndex.addNode(30, 31);
			// 32 hangs below the ring, so the walk enters the ring instead of starting on it
			HierarchyIndexTest.this.hierarchyIndex.addNode(32, 30);

			// 32 really is outside the ring and really does point into it
			assertEquals(OptionalInt.of(30), HierarchyIndexTest.this.hierarchyIndex.getParentNode(32));
			assertTrue(
				HierarchyIndexTest.this.hierarchyIndex.getOrphanHierarchyNodes().contains(32),
				"Node 32 was expected to be registered as an orphan below the ring."
			);

			final StringBuilder nodeIds = new StringBuilder("|");
			final StringBuilder levels = new StringBuilder("|");
			final StringBuilder distances = new StringBuilder("|");
			// generous on purpose, for the same reason as the sibling case above
			assertTimeoutPreemptively(
				Duration.ofSeconds(30),
				() -> HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyToRoot(
					(node, level, distance, childrenTraverser) -> {
						childrenTraverser.run();
						nodeIds.append(node.entityPrimaryKey()).append("|");
						levels.append(level).append("|");
						distances.append(distance).append("|");
					},
					32
				)
			);
			// 30 is the node the walk would have to visit twice, so the fragment is three nodes long
			assertEquals("|31|30|32|", nodeIds.toString());
			// the start node hangs below a ring, so its own level is as unknowable as the ring's
			assertEquals("|-1|-1|-1|", levels.toString());
			assertEquals("|2|1|0|", distances.toString());
		}
	}

	@Nested
	@DisplayName("Root and parent group query")
	class RootAndParentGroupQueryTest {

		@Test
		void shouldReturnRootNodes() {
			final Bitmap rootNodes = HierarchyIndexTest.this.hierarchyIndex.getRootHierarchyNodes();
			assertArrayEquals(
				new int[]{6, 7},
				rootNodes.getArray()
			);
		}

		@Test
		void shouldReturnDirectChildrenOfParent() {
			final Bitmap children = HierarchyIndexTest.this.hierarchyIndex.getHierarchyNodesForParent(9);
			assertArrayEquals(
				new int[]{9, 10, 11, 12},
				children.getArray()
			);
		}
	}

	@Nested
	@DisplayName("Generational tests")
	class GenerationalTest {

		@Test
		void shouldGenerationalTest1() {
			final HierarchyIndex hierarchyIndex = new HierarchyIndex();
			final TestHierarchyNode testRoot = new TestHierarchyNode();
			setHierarchyFor(hierarchyIndex, testRoot, 4, null);
			setHierarchyFor(hierarchyIndex, testRoot, 52, 4);
			setHierarchyFor(hierarchyIndex, testRoot, 3, 52);

			setHierarchyFor(hierarchyIndex, testRoot, 3, null);
			setHierarchyFor(hierarchyIndex, testRoot, 41, 3);

			assertEquals(testRoot.toString(), hierarchyIndex.toString());
			testRoot.assertIdentical(hierarchyIndex, "Fuck");
		}

	}

	@Nested
	@DisplayName("STM commit behavior")
	class StmCommitTest {

		@Test
		@DisplayName("committed state reflects root-level addNode")
		void shouldCommitRootNodeAddition() {
			final HierarchyIndex original = new HierarchyIndex();
			assertStateAfterCommit(
				original,
				index -> {
					index.addNode(1, null);
					index.addNode(2, null);
				},
				(orig, committed) -> {
					assertNotSame(orig, committed);
					assertArrayEquals(
						new int[]{1, 2},
						committed.getRootHierarchyNodes().getArray()
					);
				}
			);
		}

		@Test
		@DisplayName("committed state reflects orphan creation")
		void shouldCommitOrphanCreation() {
			final HierarchyIndex original = new HierarchyIndex();
			assertStateAfterCommit(
				original,
				index -> {
					index.addNode(10, 99);
					index.addNode(11, 99);
				},
				(orig, committed) -> {
					assertNotSame(orig, committed);
					assertArrayEquals(
						new int[]{10, 11},
						committed.getOrphanHierarchyNodes().getArray()
					);
					assertEquals(0, committed.getHierarchySize());
				}
			);
		}

		@Test
		@DisplayName("committed state reflects node removal")
		void shouldCommitNodeRemoval() {
			assertStateAfterCommit(
				HierarchyIndexTest.this.hierarchyIndex,
				index -> index.removeNode(9),
				(orig, committed) -> {
					assertNotSame(orig, committed);
					// node 9 removed, its children become orphans
					assertArrayEquals(
						new int[]{8},
						committed.listHierarchyNodesFromParentIncludingItself(8).getArray()
					);
					assertArrayEquals(
						new int[]{10, 11, 12},
						committed.getOrphanHierarchyNodes().getArray()
					);
				}
			);
		}

		@Test
		@DisplayName("committed state reflects orphan adoption when parent is added")
		void shouldCommitOrphanAdoption() {
			final HierarchyIndex original = new HierarchyIndex();
			assertStateAfterCommit(
				original,
				index -> {
					// add orphans first (parent 50 does not exist)
					index.addNode(30, 50);
					index.addNode(31, 50);
					// now add the parent as root
					index.addNode(50, null);
				},
				(orig, committed) -> {
					assertNotSame(orig, committed);
					assertArrayEquals(
						new int[]{50},
						committed.getRootHierarchyNodes().getArray()
					);
					assertArrayEquals(
						new int[]{30, 31},
						committed.listHierarchyNodesFromParentDownTo(50, 1).getArray()
					);
					assertTrue(committed.getOrphanHierarchyNodes().isEmpty());
				}
			);
		}

		@Test
		@DisplayName("committed state reflects node re-parenting")
		void shouldCommitNodeReParenting() {
			assertStateAfterCommit(
				HierarchyIndexTest.this.hierarchyIndex,
				index -> {
					// move node 9 (child of 8) to be child of 7
					index.addNode(9, 7);
				},
				(orig, committed) -> {
					assertNotSame(orig, committed);
					// node 9 should now be under 7
					final Bitmap subtree7 = committed.listHierarchyNodesFromParent(7);
					assertTrue(Arrays.stream(subtree7.getArray()).anyMatch(id -> id == 9));
					// node 8 should have no children
					assertArrayEquals(
						new int[]{8},
						committed.listHierarchyNodesFromParentIncludingItself(8).getArray()
					);
				}
			);
		}

		@Test
		@DisplayName("not dirty index returns same instance from createCopyWithMergedTransactionalMemory")
		void shouldReturnSameInstanceWhenNotDirty() {
			final HierarchyIndex cleanIndex = new HierarchyIndex();
			assertStateAfterCommit(
				cleanIndex,
				index -> {
					// perform no modifications
				},
				Assertions::assertSame
			);
		}

		@Test
		@DisplayName("null layer path in createCopyWithMergedTransactionalMemory")
		void shouldHandleNullLayerPath() {
			// VoidTransactionMemoryProducer always passes null as layer
			// when no modifications done, dirty=false, returns this
			final HierarchyIndex index = new HierarchyIndex();
			assertStateAfterCommit(
				index,
				original -> {
					// no changes, verifying the null layer code path
				},
				Assertions::assertSame
			);
		}

		@Test
		@DisplayName("original unchanged after commit (explicit assertion)")
		void shouldLeaveOriginalUnchangedAfterCommit() {
			final HierarchyIndex original = new HierarchyIndex();
			original.addNode(1, null);
			original.addNode(2, 1);
			original.resetDirty();

			final int sizeBefore = original.getHierarchySize();
			final int[] rootsBefore = original.getRootHierarchyNodes().getArray();

			assertStateAfterCommit(
				original,
				index -> {
					index.addNode(99, null);
					index.addNode(100, 99);
				},
				(orig, committed) -> {
					// original data structures untouched
					assertEquals(sizeBefore, orig.getHierarchySize());
					assertArrayEquals(rootsBefore, orig.getRootHierarchyNodes().getArray());
					// committed has new data
					assertTrue(committed.getHierarchySize() > sizeBefore);
				}
			);
		}
	}

	@Nested
	@DisplayName("STM rollback behavior")
	class StmRollbackTest {

		@Test
		@DisplayName("rollback discards root-node addition")
		void shouldRollbackRootNodeAddition() {
			final HierarchyIndex original = new HierarchyIndex();
			assertStateAfterRollback(
				original,
				index -> {
					index.addNode(1, null);
					index.addNode(2, 1);
				},
				(orig, committed) -> {
					assertNull(committed);
					assertTrue(orig.isHierarchyIndexEmpty());
				}
			);
		}

		@Test
		@DisplayName("rollback discards orphan creation")
		void shouldRollbackOrphanCreation() {
			final HierarchyIndex original = new HierarchyIndex();
			assertStateAfterRollback(
				original,
				index -> index.addNode(10, 99),
				(orig, committed) -> {
					assertNull(committed);
					assertTrue(orig.isHierarchyIndexEmpty());
				}
			);
		}

		@Test
		@DisplayName("rollback discards node removal")
		void shouldRollbackNodeRemoval() {
			final int sizeBefore = HierarchyIndexTest.this.hierarchyIndex.getHierarchySize();
			assertStateAfterRollback(
				HierarchyIndexTest.this.hierarchyIndex,
				index -> index.removeNode(9),
				(orig, committed) -> {
					assertNull(committed);
					assertEquals(sizeBefore, orig.getHierarchySize());
					// node 9 should still be present
					assertArrayEquals(
						new int[]{10, 11, 12},
						orig.listHierarchyNodesFromParentDownTo(9, 1).getArray()
					);
				}
			);
		}

		@Test
		@DisplayName("rollback discards orphan promotion (parent added)")
		void shouldRollbackOrphanPromotion() {
			final HierarchyIndex original = new HierarchyIndex();
			original.addNode(30, 50);
			original.resetDirty();

			assertStateAfterRollback(
				original,
				index -> index.addNode(50, null),
				(orig, committed) -> {
					assertNull(committed);
					// node 30 is still orphan
					assertArrayEquals(
						new int[]{30},
						orig.getOrphanHierarchyNodes().getArray()
					);
				}
			);
		}
	}

	/**
	 * Identity follows committed hierarchy versions, including changes outside the attached tree.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("All-nodes formula identity freshness")
	class AllNodesIdentityTest {
		/** A clean commit preserves the owner version and its derived memo identity. */
		@Test
		@DisplayName("Keeps the key on a clean commit")
		void shouldKeepKeyAcrossCleanCommit() {
			final HierarchyIndex original = new HierarchyIndex();
			original.addNode(1, null);
			original.resetDirty();
			final Formula before = original.getAllHierarchyNodesFormula();
			assertStateAfterCommit(original, index -> { }, (orig, committed) -> {
				assertSame(orig, committed);
				assertEquals(before.getKey(), committed.getAllHierarchyNodesFormula().getKey());
			});
		}

		/** An orphan-only write changes the index version even when attached-node content stays equal. */
		@Test
		@DisplayName("Refreshes the key on an orphan-only commit")
		void shouldRefreshKeyAcrossOrphanOnlyCommit() {
			final HierarchyIndex original = new HierarchyIndex();
			original.addNode(1, null);
			original.resetDirty();
			final Formula before = original.getAllHierarchyNodesFormula();
			assertStateAfterCommit(original, index -> index.addNode(10, 99), (orig, committed) -> {
				assertArrayEquals(orig.getAllHierarchyNodes().getArray(), committed.getAllHierarchyNodes().getArray());
				assertNotEquals(orig.getId(), committed.getId());
				assertNotEquals(before.getKey(), committed.getAllHierarchyNodesFormula().getKey());
			});
		}

		/** Equal large trees from different index owners keep distinct exact memo identities. */
		@Test
		@DisplayName("Uses exact versioned identity for large all-nodes memos")
		void shouldKeepLargeMemoExactAndSeparateOwners() {
			final HierarchyIndex first = new HierarchyIndex();
			final HierarchyIndex second = new HierarchyIndex();
			for (int i = 1; i <= 1100; i++) {
				first.addNode(i, null);
				second.addNode(i, null);
			}
			final Formula formula = first.getAllHierarchyNodesFormula();
			assertFalse(formula.getKey().isQueryLocal());
			assertEquals(formula.getKey(), first.getAllHierarchyNodesFormula().getKey());
			assertNotEquals(formula.getKey(), second.getAllHierarchyNodesFormula().getKey());
		}
	}

	@Nested
	@DisplayName("STM removeLayer and identity")
	class StmRemoveLayerAndIdentityTest {

		@Test
		@DisplayName("getId() returns unique sequence value (field overrides VoidTransactionMemoryProducer default)")
		void shouldReturnUniqueIdFromSequence() {
			final HierarchyIndex index1 = new HierarchyIndex();
			final HierarchyIndex index2 = new HierarchyIndex();
			// each instance gets a unique id from TransactionalObjectVersion.SEQUENCE
			assertNotEquals(index1.getId(), index2.getId());
		}

		@Test
		@DisplayName("removeLayer cleans all nested producers by rolling back")
		void shouldRemoveLayerCleansNestedProducers() {
			// rollback internally calls removeLayer on all nested producers
			final HierarchyIndex original = new HierarchyIndex();
			original.addNode(1, null);
			original.resetDirty();

			assertStateAfterRollback(
				original,
				index -> {
					index.addNode(99, null);
					index.addNode(100, 99);
				},
				(orig, committed) -> {
					assertNull(committed);
					// original should still have only node 1
					assertEquals(1, orig.getHierarchySize());
					assertArrayEquals(
						new int[]{1},
						orig.getRootHierarchyNodes().getArray()
					);
				}
			);
		}
	}

	@Nested
	@DisplayName("Construction and initialization")
	class ConstructionTest {

		@Test
		@DisplayName("deserialization constructor produces identical query results")
		void shouldConstructFromDeserializationArgs() {
			// build an equivalent index using the (int[], Map, Map, int[]) constructor
			final Map<Integer, HierarchyNode> itemIndex = new HashMap<>(16);
			itemIndex.put(1, new HierarchyNode(1, 6));
			itemIndex.put(6, new HierarchyNode(6, null));
			itemIndex.put(2, new HierarchyNode(2, 6));
			itemIndex.put(10, new HierarchyNode(10, 99));

			final HierarchyIndexStoragePart.LevelIndex[] levelIndex = {
				new HierarchyIndexStoragePart.LevelIndex(6, new int[]{1, 2}),
				new HierarchyIndexStoragePart.LevelIndex(1, new int[]{}),
				new HierarchyIndexStoragePart.LevelIndex(2, new int[]{})
			};

			final HierarchyIndex fromDeserialization = new HierarchyIndex(
				new int[]{6},
				levelIndex,
				itemIndex,
				new int[]{10}
			);

			assertArrayEquals(
				new int[]{6},
				fromDeserialization.getRootHierarchyNodes().getArray()
			);
			assertArrayEquals(
				new int[]{1, 2},
				fromDeserialization.listHierarchyNodesFromParentDownTo(6, 1).getArray()
			);
			assertArrayEquals(
				new int[]{10},
				fromDeserialization.getOrphanHierarchyNodes().getArray()
			);
			assertEquals(3, fromDeserialization.getHierarchySize());
		}

		/** A rebuild on a new index registers the requested root keys. */
		@Test
		@DisplayName("rebuilds roots on an empty index")
		void shouldRebuildRootsOnEmptyIndex() {
			final HierarchyIndex index = new HierarchyIndex();
			index.rebuildRootNodes(new BaseBitmap(10, 20, 30));

			assertArrayEquals(
				new int[]{10, 20, 30},
				index.getRootHierarchyNodes().getArray()
			);
			assertEquals(3, index.getHierarchySize());
			assertFalse(index.isHierarchyIndexEmpty());
		}

		/** A rebuild makes newly seeded roots visible in the all-nodes bitmap and formula. */
		@Test
		@DisplayName("shows newly seeded roots in the all-nodes bitmap")
		void shouldSeeRebuiltRootsInTheAllNodesBitmap() {
			final HierarchyIndex index = new HierarchyIndex();

			index.rebuildRootNodes(new BaseBitmap(10, 20, 30));

			// the roots themselves did arrive
			assertArrayEquals(new int[]{10, 20, 30}, index.getRootHierarchyNodes().getArray());
			assertEquals(3, index.getHierarchySize());

			// and they must be visible through the all-nodes accessors as well - the empty bitmap the constructor
			// memoizes goes stale the moment the bootstrap registers a root, so the bootstrap has to discard it
			assertArrayEquals(new int[]{10, 20, 30}, index.getAllHierarchyNodes().getArray());
			final Formula allNodesFormula = index.getAllHierarchyNodesFormula();
			assertInstanceOf(ConstantFormula.class, allNodesFormula);
			assertArrayEquals(new int[]{10, 20, 30}, allNodesFormula.compute().getArray());
		}

		@Test
		@DisplayName("empty index state: isHierarchyIndexEmpty, getHierarchySize, getAllHierarchyNodesFormula")
		void shouldReportEmptyIndexState() {
			final HierarchyIndex emptyIndex = new HierarchyIndex();
			assertTrue(emptyIndex.isHierarchyIndexEmpty());
			assertEquals(0, emptyIndex.getHierarchySize());
			final Formula allNodes = emptyIndex.getAllHierarchyNodesFormula();
			assertInstanceOf(EmptyFormula.class, allNodes);
		}
	}

	/** Checks that rebuilding a populated hierarchy replaces its placements in each write mode. */
	@Nested
	@DisplayName("Rebuilding a populated hierarchy")
	class RebuildTest {

		/** A tree with one root, one reachable child and one orphan. */
		private HierarchyIndex index;

		/** Creates and verifies the original tree, populating the all-nodes memo before the rebuild. */
		@BeforeEach
		void setUpPopulatedTree() {
			this.index = new HierarchyIndex();
			this.index.addNode(1, null);
			this.index.addNode(2, 1);
			this.index.addNode(3, 99);
			this.index.resetDirty();
			assertOriginalTree(this.index);
		}

		/** Warm-up reads reflect only the requested roots as soon as the rebuild finishes. */
		@Test
		@DisplayName("replaces a populated tree with the requested roots during warm-up")
		void shouldRebuildOnlyRequestedRootsWhenTreeIsPopulated() {
			this.index.rebuildRootNodes(new BaseBitmap(1, 4));
			assertRebuiltRoots(this.index);
		}

		/** Clearing a populated store still invalidates its memo when there are no roots to seed. */
		@Test
		@DisplayName("clears the all-nodes bitmap when rebuilt with no roots during warm-up")
		void shouldClearMemoizedNodesWhenRebuiltWithoutRoots() {
			this.index.rebuildRootNodes(EmptyBitmap.INSTANCE);
			assertTrue(this.index.isHierarchyIndexEmpty());
			assertTrue(this.index.getRootHierarchyNodes().isEmpty());
			assertTrue(this.index.getOrphanHierarchyNodes().isEmpty());
			assertTrue(this.index.getAllHierarchyNodes().isEmpty());
		}

		/** Committing a rebuild also sweeps the original root's child array after the writer changes it. */
		@Test
		@DisplayName("commits rebuilt roots after modifying an existing root's child array")
		void shouldCommitRebuiltRootsAfterChangingExistingChildren() {
			assertStateAfterCommit(
				this.index,
				writer -> {
					writer.addNode(5, 1);
					assertArrayEquals(new int[]{2, 5}, writer.listHierarchyNodesFromParentDownTo(1, 1).getArray());
					writer.rebuildRootNodes(new BaseBitmap(1, 4));
					assertRebuiltRoots(writer);
				},
				(original, committed) -> {
					assertRebuiltRoots(committed);
					assertOriginalTree(original);
				}
			);
		}

		/** Rolling back a rebuild restores the original roots, children and orphans. */
		@Test
		@DisplayName("restores the original hierarchy when a rebuild rolls back")
		void shouldRestoreOriginalTreeWhenRebuildRollsBack() {
			assertStateAfterRollback(
				this.index,
				writer -> {
					writer.rebuildRootNodes(new BaseBitmap(1, 4));
					assertRebuiltRoots(writer);
				},
				(original, committed) -> {
					assertNull(committed);
					assertOriginalTree(original);
				}
			);
		}

		/** A warm-up savepoint rollback of a rebuild restores the original placements and all-nodes bitmap. */
		@Test
		@DisplayName("restores the original hierarchy when a warm-up savepoint rolls back a rebuild")
		void shouldRestoreOriginalTreeWhenWarmUpSavepointRollsBackRebuild() {
			final WarmUpSavepoint savepoint = WarmUpSavepoint.open();
			try {
				this.index.rebuildRootNodes(new BaseBitmap(1, 4));
				// the read memoizes the rebuilt nodes, so only the rollback's invalidation can bring the original back
				assertRebuiltRoots(this.index);
			} finally {
				savepoint.rollback();
			}
			assertOriginalTree(this.index);
		}

		/** Checks the original placements and all-nodes memo. */
		private static void assertOriginalTree(@Nonnull HierarchyIndex index) {
			assertArrayEquals(new int[]{1}, index.getRootHierarchyNodes().getArray());
			assertArrayEquals(new int[]{2}, index.listHierarchyNodesFromParentDownTo(1, 1).getArray());
			assertArrayEquals(new int[]{3}, index.getOrphanHierarchyNodes().getArray());
			assertArrayEquals(new int[]{1, 2}, index.getAllHierarchyNodes().getArray());
		}

		/** Checks the exact root keys and the absence of stale children, orphans and nodes. */
		private static void assertRebuiltRoots(@Nonnull HierarchyIndex index) {
			assertArrayEquals(new int[]{1, 4}, index.getRootHierarchyNodes().getArray());
			assertArrayEquals(new int[]{1, 4}, index.getAllHierarchyNodes().getArray());
			assertTrue(index.listHierarchyNodesFromParentDownTo(1, 1).isEmpty());
			assertTrue(index.getOrphanHierarchyNodes().isEmpty());
			assertEquals(2, index.getHierarchySizeIncludingOrphans());
		}
	}

	@Nested
	@DisplayName("Size-counting methods")
	class SizeCountingTest {

		@Test
		@DisplayName("getHierarchySize with mix of orphans and tree-reachable nodes")
		void shouldCountSizeExcludingOrphans() {
			final HierarchyIndex index = new HierarchyIndex();
			index.addNode(1, null);
			index.addNode(2, 1);
			index.addNode(3, 99); // orphan

			assertEquals(2, index.getHierarchySize());
			assertEquals(3, index.getHierarchySizeIncludingOrphans());
		}

		@Test
		@DisplayName("isHierarchyIndexEmpty true and false paths")
		void shouldReportEmptyAndNonEmpty() {
			final HierarchyIndex empty = new HierarchyIndex();
			assertTrue(empty.isHierarchyIndexEmpty());

			empty.addNode(1, null);
			assertFalse(empty.isHierarchyIndexEmpty());
		}

		@Test
		@DisplayName("getHierarchyNodeCountFromRootDownTo with levels=0, 1, MAX_VALUE")
		void shouldCountFromRootDownToVariousLevels() {
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			// levels=0: roots + their direct children (countRecursively with -1 still counts children)
			final int countLevel0 = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodeCountFromRootDownTo(0, acceptAll);
			// roots: 6, 7 (2) + countRecursively(levels=-1) counts children but no deeper
			// children of 6: 3, 8 (2); children of 7: 4, 5 (2) => 2 + 4 = 6
			assertEquals(6, countLevel0);

			// levels=1: roots + direct children
			final int countLevel1 = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodeCountFromRootDownTo(1, acceptAll);
			// roots: 6, 7; children of 6: 3, 8; children of 7: 4, 5
			assertEquals(6, countLevel1);

			// levels=MAX_VALUE: all nodes
			final int countAll = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodeCountFromRootDownTo(Integer.MAX_VALUE, acceptAll);
			assertEquals(13, countAll);
		}

		@Test
		@DisplayName("getHierarchyNodeCountFromParent")
		void shouldCountFromParent() {
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			// node 9 has children: 10, 11, 12
			final int count = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodeCountFromParent(9, acceptAll);
			assertEquals(3, count);
		}

		@Test
		@DisplayName("getHierarchyNodeCountFromParentDownTo + absent node guard")
		void shouldCountFromParentDownToAndThrowOnAbsent() {
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			// node 6 -> children: 3, 8
			final int count = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodeCountFromParentDownTo(6, 1, acceptAll);
			// children.getLength()=2 + countRecursively([3,8], levels=1):
			//   3: 1 + countRec([1,2],0) = 1+2 = 3; 8: 1 + countRec([9],0) = 1+1 = 2
			//   total recursive = 5 => 2 + 5 = 7
			assertEquals(7, count);

			// absent node
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> HierarchyIndexTest.this.hierarchyIndex
					.getHierarchyNodeCountFromParentDownTo(999, 1, acceptAll)
			);
		}

		@Test
		@DisplayName("getRootHierarchyNodeCount")
		void shouldCountRootNodes() {
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			assertEquals(
				2,
				HierarchyIndexTest.this.hierarchyIndex
					.getRootHierarchyNodeCount(acceptAll)
			);
		}

		@Test
		@DisplayName("getHierarchyNodeCountForParent -- leaf vs node with children")
		void shouldCountForParentLeafVsNonLeaf() {
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			// leaf node 1 has no children: returns self only = 1
			final int leafCount = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodeCountForParent(1, acceptAll);
			assertEquals(1, leafCount);

			// node 9 has children 10, 11, 12: returns 9 + 10, 11, 12 = 4
			final int parentCount = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodeCountForParent(9, acceptAll);
			assertEquals(4, parentCount);
		}
	}

	@Nested
	@DisplayName("Depth-limited listing")
	class DepthLimitedListingTest {

		@Test
		@DisplayName("listHierarchyNodesFromRootDownTo with levels=1, 2, MAX_VALUE")
		void shouldListFromRootDownToVariousLevels() {
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			// levels=1: roots + direct children
			final Bitmap level1 = HierarchyIndexTest.this.hierarchyIndex
				.listHierarchyNodesFromRootDownTo(1, acceptAll);
			assertArrayEquals(
				new int[]{3, 4, 5, 6, 7, 8},
				level1.getArray()
			);

			// levels=2: roots + 2 levels of children
			final Bitmap level2 = HierarchyIndexTest.this.hierarchyIndex
				.listHierarchyNodesFromRootDownTo(2, acceptAll);
			assertArrayEquals(
				new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9},
				level2.getArray()
			);

			// levels=MAX_VALUE: all nodes
			final Bitmap allNodes = HierarchyIndexTest.this.hierarchyIndex
				.listHierarchyNodesFromRootDownTo(Integer.MAX_VALUE, acceptAll);
			assertArrayEquals(
				new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12},
				allNodes.getArray()
			);
		}

		@Test
		@DisplayName("listHierarchyNodesFromParentIncludingItselfDownTo")
		void shouldListFromParentIncludingSelfDownTo() {
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			// node 6 with levels=1: 6 + direct children (3, 8)
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.listHierarchyNodesFromParentIncludingItselfDownTo(6, 1, acceptAll);
			assertArrayEquals(
				new int[]{3, 6, 8},
				result.getArray()
			);
		}

		@Test
		@DisplayName("listHierarchyNodesFromParentIncludingItselfDownTo for a parent that is in no hierarchy")
		void shouldNotReportAParentThatIsNotInTheIndex() {
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			final HierarchyIndex emptied = new HierarchyIndex();
			emptied.addNode(1, null);
			emptied.removeNode(1);

			final HierarchyIndex neverWritten = new HierarchyIndex();

			// a primary key the index does not hold is in no subtree of it, whatever the filtering predicate says
			assertArrayEquals(
				new int[0],
				HierarchyIndexTest.this.hierarchyIndex
					.listHierarchyNodesFromParentIncludingItselfDownTo(999, 1, acceptAll)
					.getArray()
			);
			assertArrayEquals(
				new int[0],
				emptied.listHierarchyNodesFromParentIncludingItselfDownTo(999, 1, acceptAll).getArray()
			);

			// and two hierarchies that hold exactly the same nothing answer it the same way
			assertArrayEquals(
				new int[0],
				neverWritten.listHierarchyNodesFromParentIncludingItselfDownTo(999, 1, acceptAll).getArray()
			);
		}

		@Test
		@DisplayName("listHierarchyNodesFromParentDownTo with predicate + absent node guard")
		void shouldListFromParentDownToWithPredicateAndGuard() {
			final HierarchyFilteringPredicate excludeNode9 =
				new MatchNodeIdHierarchyFilteringPredicate(9).negate();

			// node 8 children: 9; but 9 is excluded, so empty
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.listHierarchyNodesFromParentDownTo(8, 1, excludeNode9);
			assertArrayEquals(new int[]{}, result.getArray());

			// absent node
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> HierarchyIndexTest.this.hierarchyIndex
					.listHierarchyNodesFromParentDownTo(999, 1, excludeNode9)
			);
		}

		@Test
		@DisplayName("listHierarchyNodesFromParentDownTo with levels=0")
		void shouldListFromParentDownToWithZeroLevels() {
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			// levels=0 means direct children only (no recursion deeper)
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.listHierarchyNodesFromParentDownTo(6, 0, acceptAll);
			assertArrayEquals(
				new int[]{3, 8},
				result.getArray()
			);
		}
	}

	@Nested
	@DisplayName("Formula and DeferredFormula methods")
	class FormulaTest {

		@Test
		@DisplayName("getListHierarchyNodesFromRootFormula (no-arg)")
		void shouldReturnDeferredFormulaFromRoot() {
			final Formula formula = HierarchyIndexTest.this.hierarchyIndex
				.getListHierarchyNodesFromRootFormula();
			assertInstanceOf(DeferredFormula.class, formula);
			assertArrayEquals(
				new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12},
				formula.compute().getArray()
			);
		}

		@Test
		@DisplayName("getListHierarchyNodesFromRootFormula with predicate")
		void shouldReturnDeferredFormulaFromRootWithPredicate() {
			final HierarchyFilteringPredicate excludeNode9 =
				new MatchNodeIdHierarchyFilteringPredicate(9).negate();

			final Formula formula = HierarchyIndexTest.this.hierarchyIndex
				.getListHierarchyNodesFromRootFormula(excludeNode9);
			assertInstanceOf(DeferredFormula.class, formula);
			// node 9 and its children (10, 11, 12) excluded
			final int[] result = formula.compute().getArray();
			assertFalse(Arrays.stream(result).anyMatch(id -> id == 9));
		}

		@Test
		@DisplayName("getListHierarchyNodesFromParentIncludingItselfFormula")
		void shouldReturnDeferredFormulaFromParentIncludingSelf() {
			final Formula formulaNoArg = HierarchyIndexTest.this.hierarchyIndex
				.getListHierarchyNodesFromParentIncludingItselfFormula(8);
			assertInstanceOf(DeferredFormula.class, formulaNoArg);
			assertArrayEquals(
				new int[]{8, 9, 10, 11, 12},
				formulaNoArg.compute().getArray()
			);

			final HierarchyFilteringPredicate excludeNode9 =
				new MatchNodeIdHierarchyFilteringPredicate(9).negate();
			final Formula formulaWithPredicate = HierarchyIndexTest.this.hierarchyIndex
				.getListHierarchyNodesFromParentIncludingItselfFormula(8, excludeNode9);
			assertInstanceOf(DeferredFormula.class, formulaWithPredicate);
			assertArrayEquals(
				new int[]{8},
				formulaWithPredicate.compute().getArray()
			);
		}

		@Test
		@DisplayName("getListHierarchyNodesFromParentFormula")
		void shouldReturnDeferredFormulaFromParent() {
			final Formula formulaNoArg = HierarchyIndexTest.this.hierarchyIndex
				.getListHierarchyNodesFromParentFormula(8);
			assertInstanceOf(DeferredFormula.class, formulaNoArg);
			assertArrayEquals(
				new int[]{9, 10, 11, 12},
				formulaNoArg.compute().getArray()
			);

			final HierarchyFilteringPredicate excludeNode9 =
				new MatchNodeIdHierarchyFilteringPredicate(9).negate();
			final Formula formulaWithPredicate = HierarchyIndexTest.this.hierarchyIndex
				.getListHierarchyNodesFromParentFormula(8, excludeNode9);
			assertInstanceOf(DeferredFormula.class, formulaWithPredicate);
			assertArrayEquals(
				new int[]{},
				formulaWithPredicate.compute().getArray()
			);
		}

		@Test
		@DisplayName("getRootHierarchyNodesFormula")
		void shouldReturnDeferredFormulaForRootNodes() {
			final Formula formulaNoArg = HierarchyIndexTest.this.hierarchyIndex
				.getRootHierarchyNodesFormula();
			assertInstanceOf(DeferredFormula.class, formulaNoArg);
			assertArrayEquals(
				new int[]{6, 7},
				formulaNoArg.compute().getArray()
			);

			final HierarchyFilteringPredicate onlyNode6 =
				new MatchNodeIdHierarchyFilteringPredicate(6);
			final Formula formulaWithPredicate = HierarchyIndexTest.this.hierarchyIndex
				.getRootHierarchyNodesFormula(onlyNode6);
			assertInstanceOf(DeferredFormula.class, formulaWithPredicate);
			assertArrayEquals(
				new int[]{6},
				formulaWithPredicate.compute().getArray()
			);
		}

		@Test
		@DisplayName("getHierarchyNodesForParentFormula")
		void shouldReturnDeferredFormulaForParent() {
			final Formula formulaNoArg = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodesForParentFormula(9);
			assertInstanceOf(DeferredFormula.class, formulaNoArg);
			assertArrayEquals(
				new int[]{9, 10, 11, 12},
				formulaNoArg.compute().getArray()
			);

			final HierarchyFilteringPredicate excludeNode10 =
				new MatchNodeIdHierarchyFilteringPredicate(10).negate();
			final Formula formulaWithPredicate = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodesForParentFormula(9, excludeNode10);
			assertInstanceOf(DeferredFormula.class, formulaWithPredicate);
			final int[] result = formulaWithPredicate.compute().getArray();
			assertTrue(Arrays.stream(result).anyMatch(id -> id == 9));
			assertFalse(Arrays.stream(result).anyMatch(id -> id == 10));
		}

		@Test
		@DisplayName("getAllHierarchyNodesFormula memoizes the bitmap but never the formula")
		void shouldMemoizeAllNodesBitmapButHandOutFreshFormula() {
			final Formula first = HierarchyIndexTest.this.hierarchyIndex
				.getAllHierarchyNodesFormula();
			final Formula second = HierarchyIndexTest.this.hierarchyIndex
				.getAllHierarchyNodesFormula();
			// a formula node carries per-query state once a plan initializes it, so an index-lifetime structure
			// must never hand out the same instance twice - see HierarchyIndex#memoizedAllNodes
			assertNotSame(first, second);
			// the expensive part - the O(nodes) walk producing the bitmap - is still memoized
			final Bitmap memoizedNodes = HierarchyIndexTest.this.hierarchyIndex.getAllHierarchyNodes();
			assertSame(memoizedNodes, HierarchyIndexTest.this.hierarchyIndex.getAllHierarchyNodes());
			assertSame(memoizedNodes, ((ConstantFormula) first).getDelegate());
		}

		@Test
		@DisplayName("getAllHierarchyNodesFormula on empty index returns EmptyFormula")
		void shouldReturnEmptyFormulaForEmptyIndex() {
			final HierarchyIndex emptyIndex = new HierarchyIndex();
			final Formula formula = emptyIndex.getAllHierarchyNodesFormula();
			assertInstanceOf(EmptyFormula.class, formula);
		}

		@Test
		@DisplayName("getAllHierarchyNodesFormula dirty transaction returns fresh formula")
		void shouldBypassCacheInDirtyTransaction() {
			final HierarchyIndex index = new HierarchyIndex();
			index.addNode(1, null);
			index.resetDirty();

			final Formula before = index.getAllHierarchyNodesFormula();

			assertStateAfterCommit(
				index,
				original -> {
					original.addNode(2, null);
					// inside transaction with dirty flag, should create fresh formula
					final Formula duringTx = original.getAllHierarchyNodesFormula();
					// the formula computed during dirty transaction should include 2
					final int[] computed = duringTx.compute().getArray();
					assertTrue(
						Arrays.stream(computed).anyMatch(id -> id == 2),
						"Fresh formula should include newly added node 2"
					);
				},
				(original, committed) -> {
					// after commit, the memoized formula should be different
					assertNotNull(committed);
				}
			);
		}
	}

	@Nested
	@DisplayName("Non-transactional mode")
	class NonTransactionalModeTest {

		@Test
		@DisplayName("memoized bitmap reset after non-transactional addNode")
		void shouldResetMemoizedBitmapOnAdd() {
			final HierarchyIndex index = new HierarchyIndex();
			index.addNode(1, null);

			final Bitmap first = index.getAllHierarchyNodes();
			assertArrayEquals(new int[]{1}, first.getArray());

			// add another node outside transaction
			index.addNode(2, null);

			final Bitmap second = index.getAllHierarchyNodes();
			assertArrayEquals(new int[]{1, 2}, second.getArray());
			// the memoized bitmap should have been refreshed
			assertNotSame(first, second);
		}

		@Test
		@DisplayName("memoized bitmap reset after non-transactional removeNode")
		void shouldResetMemoizedBitmapOnRemove() {
			final HierarchyIndex index = new HierarchyIndex();
			index.addNode(1, null);
			index.addNode(2, 1);

			final Bitmap first = index.getAllHierarchyNodes();
			assertArrayEquals(new int[]{1, 2}, first.getArray());

			// remove node outside transaction
			index.removeNode(2);

			final Bitmap second = index.getAllHierarchyNodes();
			assertArrayEquals(new int[]{1}, second.getArray());
			assertNotSame(first, second);
		}
	}

	@Nested
	@DisplayName("Persistence")
	class PersistenceTest {

		@Test
		@DisplayName("createStoragePart returns null when not dirty")
		void shouldReturnNullStoragePartWhenNotDirty() {
			final HierarchyIndex index = new HierarchyIndex();
			index.addNode(1, null);
			index.resetDirty();

			final StoragePart storagePart = index.createStoragePart(42);
			assertNull(storagePart);
		}

		@Test
		@DisplayName("createStoragePart returns non-null HierarchyIndexStoragePart when dirty")
		void shouldReturnStoragePartWhenDirty() {
			final HierarchyIndex index = new HierarchyIndex();
			index.addNode(1, null);
			// dirty flag is set by addNode

			final StoragePart storagePart = index.createStoragePart(42);
			assertNotNull(storagePart);
			assertInstanceOf(HierarchyIndexStoragePart.class, storagePart);
		}

		@Test
		@DisplayName("resetDirty causes subsequent createStoragePart to return null")
		void shouldReturnNullAfterResetDirty() {
			final HierarchyIndex index = new HierarchyIndex();
			index.addNode(1, null);

			// before reset: should be non-null
			assertNotNull(index.createStoragePart(1));

			index.resetDirty();

			// after reset: should be null
			assertNull(index.createStoragePart(1));
		}
	}

	@Nested
	@DisplayName("Error paths")
	class ErrorPathTest {

		/**
		 * A node may not be its own parent. This guard is what bounds every ring case in
		 * {@link BrokenChainTraversalTest} at two nodes: a one-node ring cannot be built through this API
		 * at all, so the shortest ring the upward walk can ever meet is a pair of nodes pointing at each
		 * other. It says nothing about a self-parent node arriving through the storage-loading
		 * constructor, which does not route through this method.
		 */
		@Test
		@DisplayName("addNode where entityPK == parentPK throws")
		void shouldThrowOnSelfReference() {
			final HierarchyIndex index = new HierarchyIndex();
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> index.addNode(5, 5)
			);
			assertEquals(
				"Entity cannot refer to itself in a hierarchy placement!",
				exception.getMessage()
			);
		}

		@Test
		@DisplayName("removeNode on non-existent entity throws")
		void shouldThrowOnRemoveNonExistent() {
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> HierarchyIndexTest.this.hierarchyIndex.removeNode(999)
			);
		}

		@Test
		@DisplayName("listHierarchyNodesFromParentDownTo on absent node throws")
		void shouldThrowOnListFromAbsentParent() {
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> HierarchyIndexTest.this.hierarchyIndex
					.listHierarchyNodesFromParentDownTo(
						999, 1,
						HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE
					)
			);
		}

		@Test
		@DisplayName("listNodesIncludingParents with empty bitmap returns EmptyBitmap")
		void shouldReturnEmptyBitmapForEmptyInput() {
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.listNodesIncludingParents(EmptyBitmap.INSTANCE);
			assertInstanceOf(EmptyBitmap.class, result);
		}

		@Test
		@DisplayName("listNodesIncludingParents with node not in index throws")
		void shouldThrowWhenNodeNotInIndex() {
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> HierarchyIndexTest.this.hierarchyIndex
					.listNodesIncludingParents(new BaseBitmap(999))
			);
		}

		/**
		 * The upward walk of `listNodesIncludingParents` meets a chain broken above a registered orphan.
		 * It follows the same rule as the sibling walk {@link HierarchyIndex#traverseHierarchyToRoot}: a
		 * primary key the item index cannot resolve ends the walk silently, and it never reaches the
		 * output - the ancestor is resolved before it is collected, so an entity id that resolves to
		 * nothing cannot leak into a formula result.
		 *
		 * Two production callers reach this method with sets that may hold such orphans - the `anyChild`
		 * branch behind `stopAt(node(filterBy(...)))` and the reference-property ordering that traverses a
		 * referenced hierarchy - so an exception here would surface as a failed query on an index state
		 * that is entirely legitimate.
		 */
		@Test
		@DisplayName("listNodesIncludingParents stops at an ancestor above an orphan it cannot resolve")
		void shouldStopAtFirstUnresolvableAncestor() {
			// removing 9 leaves 10 registered as an orphan pointing at a primary key the index no longer holds
			HierarchyIndexTest.this.hierarchyIndex.removeNode(9);

			final Bitmap nodesIncludingParents = HierarchyIndexTest.this.hierarchyIndex
				.listNodesIncludingParents(new BaseBitmap(10));

			// only the start node survives, and in particular the unresolvable key 9 is not in the output
			assertArrayEquals(new int[]{10}, nodesIncludingParents.getArray());
		}

		/**
		 * The ring half of the same walk, which already behaves the way it should: `checkedAdd` returns
		 * `false` the moment the walk returns to a node it has already collected, which ends the loop. The
		 * case is a regression guard for the de-duplication that the ring and the shared-ancestor
		 * behaviour both rest on, and it holds the walk to a bound rather than letting it spin.
		 */
		@Test
		@DisplayName("listNodesIncludingParents terminates and de-duplicates on a ring of orphans")
		void shouldTerminateAndDeduplicateOnRingOfOrphans() {
			// 30 and 31 point at each other after 30 is re-pointed at its own child, which detaches both
			HierarchyIndexTest.this.hierarchyIndex.addNode(30, null);
			HierarchyIndexTest.this.hierarchyIndex.addNode(31, 30);
			HierarchyIndexTest.this.hierarchyIndex.addNode(30, 31);

			// generous on purpose - the counterfactual is a walk that follows the ring and never returns
			assertTimeoutPreemptively(
				Duration.ofSeconds(30),
				() -> assertArrayEquals(
					new int[]{30, 31},
					HierarchyIndexTest.this.hierarchyIndex
						.listNodesIncludingParents(new BaseBitmap(30))
						.getArray()
				)
			);
		}

		@Test
		@DisplayName("listNodesIncludingParents with shared ancestor de-duplicates")
		void shouldDeduplicateSharedAncestors() {
			// nodes 1 and 2 share parent 3, grandparent 6
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.listNodesIncludingParents(new BaseBitmap(1, 2));
			// result: 1, 2, 3, 6 (no duplicates)
			assertArrayEquals(
				new int[]{1, 2, 3, 6},
				result.getArray()
			);
		}
	}

	@Nested
	@DisplayName("Edge cases")
	class EdgeCaseTest {

		@Test
		@DisplayName("all query methods on empty index")
		void shouldHandleEmptyIndex() {
			final HierarchyIndex emptyIndex = new HierarchyIndex();
			final HierarchyFilteringPredicate acceptAll =
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE;

			assertTrue(emptyIndex.isHierarchyIndexEmpty());
			assertEquals(0, emptyIndex.getHierarchySize());
			assertEquals(0, emptyIndex.getRootHierarchyNodeCount(acceptAll));
			assertEquals(0, emptyIndex.getHierarchyNodeCountFromRootDownTo(1, acceptAll));

			final Bitmap roots = emptyIndex.getRootHierarchyNodes();
			assertInstanceOf(EmptyBitmap.class, roots);

			final Bitmap fromRoot = emptyIndex.listHierarchyNodesFromRoot();
			assertArrayEquals(new int[]{}, fromRoot.getArray());

			final Bitmap orphans = emptyIndex.getOrphanHierarchyNodes();
			assertArrayEquals(new int[]{}, orphans.getArray());
		}

		@Test
		@DisplayName("single root node with no children")
		void shouldHandleSingleRootNodeNoChildren() {
			final HierarchyIndex index = new HierarchyIndex();
			index.addNode(42, null);

			assertArrayEquals(
				new int[]{42},
				index.getRootHierarchyNodes().getArray()
			);
			assertArrayEquals(
				new int[]{42},
				index.listHierarchyNodesFromParentIncludingItself(42).getArray()
			);
			assertArrayEquals(
				new int[]{},
				index.listHierarchyNodesFromParent(42).getArray()
			);
			assertEquals(1, index.getHierarchySize());
		}

		@Test
		@DisplayName("leaf node for listHierarchyNodesFromParent returns empty bitmap")
		void shouldReturnEmptyForLeafNodeChildren() {
			// node 1 is a leaf
			final Bitmap children = HierarchyIndexTest.this.hierarchyIndex
				.listHierarchyNodesFromParent(1);
			assertArrayEquals(new int[]{}, children.getArray());
		}

		@Test
		@DisplayName("getHierarchyNodesForParent for leaf returns self only")
		void shouldReturnSelfOnlyForLeafParent() {
			// node 1 is a leaf with no children
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodesForParent(1);
			assertArrayEquals(new int[]{1}, result.getArray());
		}

		@Test
		@DisplayName("getRootHierarchyNodes with predicate excluding all roots returns empty bitmap")
		void shouldReturnEmptyWhenPredicateExcludesAllRoots() {
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.getRootHierarchyNodes(
					HierarchyFilteringPredicate.REJECT_ALL_NODES_PREDICATE
				);
			// when roots is non-empty but predicate rejects all, result is BaseBitmap with empty array
			assertTrue(result.isEmpty());
			assertArrayEquals(new int[]{}, result.getArray());
		}

		@Test
		@DisplayName("traverseHierarchyToRoot for node not in index skips silently")
		void shouldSilentlySkipTraverseToRootForAbsentNode() {
			final StringBuilder visited = new StringBuilder(128);
			// node 999 is not in the index
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyToRoot(
				(node, level, distance, childrenTraverser) -> visited.append(node.entityPrimaryKey()),
				999
			);
			assertEquals("", visited.toString(), "Visitor should never be called for absent node");
		}

		@Test
		@DisplayName("traverseHierarchyFromNode for absent rootNode traverses nothing")
		void shouldTraverseNothingForAbsentRootNode() {
			final StringBuilder visited = new StringBuilder(128);
			// node 999 does not exist
			HierarchyIndexTest.this.hierarchyIndex.traverseHierarchyFromNode(
				(node, level, distance, childrenTraverser) -> visited.append(node.entityPrimaryKey()),
				999, false,
				HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE
			);
			assertEquals("", visited.toString(), "Visitor should never be called for absent root node");
		}

		@Test
		@DisplayName("listHierarchyNodesFromParentIncludingItself for absent parent returns EmptyBitmap")
		void shouldReturnEmptyBitmapForAbsentParentIncludingSelf() {
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.listHierarchyNodesFromParentIncludingItself(999,
					HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE);
			assertInstanceOf(EmptyBitmap.class, result);
		}

		@Test
		@DisplayName("getHierarchyNodesForParent for absent parent returns EmptyBitmap")
		void shouldReturnEmptyBitmapForAbsentParentGroup() {
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.getHierarchyNodesForParent(999,
					HierarchyFilteringPredicate.ACCEPT_ALL_NODES_PREDICATE);
			assertInstanceOf(EmptyBitmap.class, result);
		}

		@Test
		@DisplayName("getParentNode for an orphan node returns the orphan's parent PK")
		void shouldReturnParentPkForOrphanNode() {
			// add an orphan whose parent (999) is not registered
			HierarchyIndexTest.this.hierarchyIndex.addNode(100, 999);
			// node 100 is an orphan but IS in itemIndex — getParentNode should return 999
			assertEquals(999, HierarchyIndexTest.this.hierarchyIndex.getParentNode(100).getAsInt());
		}

		@Test
		@DisplayName("listNodesIncludingParents for a root node returns only the root itself")
		void shouldReturnRootAloneWhenRootHasNoParent() {
			// node 6 is a root (no parent)
			final Bitmap result = HierarchyIndexTest.this.hierarchyIndex
				.listNodesIncludingParents(new BaseBitmap(6));
			assertArrayEquals(new int[]{6}, result.getArray());
		}
	}

	@Nested
	@DisplayName("toString output")
	class ToStringTest {

		@Test
		@DisplayName("toString on populated tree produces indented tree structure")
		void shouldListEntireTreeInProperOrder() {
			assertEquals("""
				6
				   3
				      1
				      2
				   8
				      9
				         10
				         11
				         12
				7
				   4
				   5
				      0
				Orphans: []""",
				HierarchyIndexTest.this.hierarchyIndex.toString()
			);
		}

		@Test
		@DisplayName("toString on empty index")
		void shouldPrintEmptyIndex() {
			final HierarchyIndex emptyIndex = new HierarchyIndex();
			final String output = emptyIndex.toString();
			assertEquals("Orphans: []", output);
		}

		@Test
		@DisplayName("toString with orphans in output")
		void shouldPrintWithOrphans() {
			final HierarchyIndex index = new HierarchyIndex();
			index.addNode(1, null);
			index.addNode(10, 99);
			index.addNode(11, 99);

			final String output = index.toString();
			assertTrue(output.contains("1"));
			assertTrue(output.contains("Orphans: [10, 11]"));
		}
	}

	private static void setHierarchyFor(
		HierarchyIndex hierarchyIndex, TestHierarchyNode testRoot, int entityPrimaryKey, Integer parent
	) {
		hierarchyIndex.addNode(entityPrimaryKey, parent);
		// first remove the node if already exists
		if (testRoot.find(entityPrimaryKey) != null) {
			testRoot.removeNode(entityPrimaryKey, testRoot);
		}
		if (parent == null) {
			testRoot.addChild(entityPrimaryKey, testRoot);
		} else {
			// now place it on the proper place
			final TestHierarchyNode parentNode = testRoot.find(parent);
			if (parentNode == null) {
				testRoot.addOrphan(entityPrimaryKey, parent);
			} else {
				parentNode.addChild(entityPrimaryKey, testRoot);
			}
		}
	}

	@RequiredArgsConstructor
	private static class TestHierarchyNode {
		@Getter private final int id;
		@Getter private final int parentId;
		@Getter private final List<TestHierarchyNode> children = new LinkedList<>();
		private final Map<Integer, TestHierarchyNode> orphans;

		public TestHierarchyNode() {
			this.id = Integer.MIN_VALUE;
			this.parentId = Integer.MIN_VALUE;
			this.orphans = new HashMap<>();
		}

		public TestHierarchyNode(int id, int parentId) {
			this.id = id;
			this.parentId = parentId;
			this.orphans = Collections.emptyMap();
		}

		public void addChild(int nodeId, TestHierarchyNode rootNode) {
			final TestHierarchyNode newNode = new TestHierarchyNode(nodeId, this.id);
			this.children.add(newNode);
			rootNode.orphans.remove(nodeId);
			placeOrphansRecursively(newNode, rootNode);
		}

		public void removeNode(int nodeId, TestHierarchyNode rootNode) {
			final TestHierarchyNode removedOrphan = rootNode.orphans.remove(nodeId);
			if (removedOrphan == null) {
				final TestHierarchyNode nodeInTree = find(nodeId);
				Assert.notNull(nodeInTree, "Node " + nodeId + " not found in the tree!");
				final TestHierarchyNode nodeParent = find(nodeInTree.getParentId());
				Assert.notNull(nodeParent, "Node parent " + nodeId + " not found in the tree!");
				nodeParent.children.removeIf(it -> it.getId() == nodeId);
				makeOrphansRecursively(nodeInTree, rootNode);
			}
		}

		@Nullable
		public TestHierarchyNode find(int nodeId) {
			if (this.id == nodeId) {
				return this;
			} else {
				for (TestHierarchyNode child : this.children) {
					final TestHierarchyNode foundNode = child.find(nodeId);
					if (foundNode != null) {
						return foundNode;
					}
				}
			}
			return null;
		}

		public void assertIdentical(HierarchyIndex theIndex, String errorMessage) {
			for (TestHierarchyNode child : this.children) {
				assertIdenticalChildrenRecursively(child, theIndex, errorMessage);
			}
			final int[] thisOrphans = this.orphans.keySet().stream().sorted().mapToInt(it -> it).toArray();
			final int[] thatOrphans = theIndex.getOrphanHierarchyNodes().getArray();
			assertArrayEquals(
				thisOrphans,
				thatOrphans,
				errorMessage
			);
		}

		@Override
		public String toString() {
			final StringBuilder sb = new StringBuilder(128);
			toStringChildrenRecursively(this.children, 0, sb);
			sb.append("Orphans: ").append(Arrays.toString(this.orphans.keySet().stream().mapToInt(it -> it).sorted().toArray()));
			return sb.toString();
		}

		public void addOrphan(int entityPrimaryKey, int parentPrimaryKey) {
			this.orphans.put(entityPrimaryKey, new TestHierarchyNode(entityPrimaryKey, parentPrimaryKey));
		}

		private static void assertIdenticalChildrenRecursively(
			TestHierarchyNode theNode, HierarchyIndex theIndex, String errorMessage) {
			final int[] thisChildrenIds = theNode.children.stream().mapToInt(TestHierarchyNode::getId).sorted().toArray();
			final int[] thatChildrenIds = theIndex.listHierarchyNodesFromParentDownTo(theNode.getId(), 0).getArray();
			assertArrayEquals(
				thisChildrenIds,
				thatChildrenIds,
				errorMessage
			);
			for (TestHierarchyNode child : theNode.children) {
				assertIdenticalChildrenRecursively(child, theIndex, errorMessage);
			}
		}

		private static void toStringChildrenRecursively(List<TestHierarchyNode> nodeIds, int indent, StringBuilder sb) {
			nodeIds
				.stream()
				.sorted(Comparator.comparingInt(TestHierarchyNode::getId))
				.forEach(node -> {
					sb.append(" ".repeat(3 * indent)).append(node.getId()).append("\n");
					toStringChildrenRecursively(node.children, indent + 1, sb);
				});
		}

		private static void makeOrphansRecursively(TestHierarchyNode nodeInTree, TestHierarchyNode rootNode) {
			nodeInTree.getChildren()
				.forEach(it -> {
					rootNode.orphans.put(it.getId(), new TestHierarchyNode(it.getId(), it.getParentId()));
					makeOrphansRecursively(it, rootNode);
				});

		}

		private static void placeOrphansRecursively(TestHierarchyNode newNode, TestHierarchyNode rootNode) {
			final Iterator<TestHierarchyNode> it = rootNode.orphans.values().iterator();
			while (it.hasNext()) {
				final TestHierarchyNode orphan = it.next();
				if (orphan.getParentId() == newNode.id) {
					it.remove();
					newNode.children.add(orphan);
				}
			}
			for (TestHierarchyNode child : newNode.children) {
				placeOrphansRecursively(child, rootNode);
			}
		}

	}

}
