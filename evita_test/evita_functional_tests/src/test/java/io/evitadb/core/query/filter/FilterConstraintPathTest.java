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

package io.evitadb.core.query.filter;

import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FILTER;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Verifies paths through the filter's actual child slots. */
@DisplayName("Filter constraint paths")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FILTER)
class FilterConstraintPathTest {

	/** Covers path rendering and invalid positions. */
	@Nested
	@DisplayName("Path description")
	class PathDescription {
		/** A unique leaf uses its bare constraint name. */
		@Test
		@DisplayName("Names a lone leaf under the root")
		void shouldUseBareNameWhenLeafIsAlone() {
			assertEquals("filterBy › textMatches",
				FilterConstraintPath.describe(filterBy(textMatches("amber")), new int[]{0}));
		}

		/** Paths follow filter containers, without using reference arguments as path components. */
		@Test
		@DisplayName("Follows logical and reference containers")
		void shouldFollowChildSlotsWhenConstraintIsNested() {
			final FilterBy root = filterBy(and(entityPrimaryKeyInSet(1), or(
				entityPrimaryKeyInSet(2), not(referenceHaving("labels", entityHaving(textMatches("amber"))))
			)));
			assertEquals("filterBy › and › or › not › referenceHaving › entityHaving › textMatches",
				FilterConstraintPath.describe(root, new int[]{0, 1, 1, 0, 0, 0}));
		}

		/** Ordinals count only the siblings with the same constraint name. */
		@Test
		@DisplayName("Indexes same-named siblings and leaves other names bare")
		void shouldNumberOnlySameNamedSiblingsWhenKindsAreMixed() {
			final FilterBy root = filterBy(or(textMatches("amber"), entityPrimaryKeyInSet(1), textMatches("amber")));
			assertEquals("filterBy › or › textMatches[0]", FilterConstraintPath.describe(root, new int[]{0, 0}));
			assertEquals("filterBy › or › entityPrimaryKeyInSet", FilterConstraintPath.describe(root, new int[]{0, 1}));
			assertEquals("filterBy › or › textMatches[1]", FilterConstraintPath.describe(root, new int[]{0, 2}));
		}

		/** Ordinals count siblings within one parent, so a lone leaf under a later parent stays bare. */
		@Test
		@DisplayName("Numbers same-named siblings within their own parent only")
		void shouldNumberSiblingsPerParentWhenSameNameRepeatsUnderDifferentParents() {
			final FilterBy root = filterBy(or(
				and(textMatches("amber"), textMatches("green")), and(textMatches("blue"))
			));
			assertEquals("filterBy › or › and[0] › textMatches[1]",
				FilterConstraintPath.describe(root, new int[]{0, 0, 1}));
			assertEquals("filterBy › or › and[1] › textMatches",
				FilterConstraintPath.describe(root, new int[]{0, 1, 0}));
		}

		/** Invalid child slots and walking beyond a leaf are premise errors. */
		@Test
		@DisplayName("Refuses positions that do not resolve")
		void shouldThrowPremiseErrorWhenPositionDoesNotResolve() {
			final FilterBy root = filterBy(textMatches("amber"));
			assertThrows(GenericEvitaInternalError.class, () -> FilterConstraintPath.describe(root, new int[]{1}));
			assertThrows(GenericEvitaInternalError.class, () -> FilterConstraintPath.describe(root, new int[]{-1}));
			assertThrows(GenericEvitaInternalError.class, () -> FilterConstraintPath.describe(root, new int[]{0, 0}));
		}
	}

	/** Covers child slots through the ordering's actual containers. */
	@Nested
	@Tag(FULLTEXT)
	@DisplayName("Ordering paths")
	class OrderingPaths {
		/** A unique order uses its bare constraint name. */
		@Test
		@DisplayName("Names a relevance leaf under the ordering root")
		void shouldDescribeOrderWhenLeafIsAlone() {
			assertEquals("orderBy › relevanceText",
				FilterConstraintPath.describe(orderBy(relevanceText()), new int[]{0}));
		}

		/** A repeated scope container uses its sibling ordinal. */
		@Test
		@DisplayName("Numbers repeated ordering scopes")
		void shouldNumberOrderScopesWhenNamesRepeat() {
			assertEquals("orderBy › inScope[1] › relevanceText",
				FilterConstraintPath.describe(
					orderBy(inScope(Scope.LIVE, relevanceText()), inScope(Scope.ARCHIVED, relevanceText())),
					new int[]{1, 0}
				));
		}

		/** Segment ordering steps retain both order containers. */
		@Test
		@DisplayName("Follows a nested order in the second segment")
		void shouldFollowOrderWithinTheSecondSegment() {
			assertEquals("orderBy › segments › segment[1] › orderBy › relevanceText",
				FilterConstraintPath.describe(
					orderBy(segments(segment(orderBy(attributeNatural("code")), limit(2)),
						segment(orderBy(relevanceText())))), new int[]{0, 1, 0, 0}
				));
		}
	}
}
