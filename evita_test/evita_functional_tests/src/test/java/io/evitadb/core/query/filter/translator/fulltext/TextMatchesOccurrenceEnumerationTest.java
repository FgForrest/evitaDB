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

package io.evitadb.core.query.filter.translator.fulltext;

import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence.Role;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence.RouteHop;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrences;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import javax.annotation.Nonnull;

import java.util.List;

import static io.evitadb.api.index.EntityIndexType.REFERENCED_ENTITY_TYPE;
import static io.evitadb.api.index.EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.core.query.filter.ReferenceTextPlaceKind.DIRECT_REFERENCE_TEXT;
import static io.evitadb.core.query.filter.ReferenceTextPlaceKind.NESTED_REFERENCE_TEXT;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence.Role.NEGATED;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence.Role.SUMMARY_SOURCE;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence.Role.SEGMENT_PREDICATE;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises positional identities independently of the schema, index selection and formula construction. */
@DisplayName("Text occurrence enumeration")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FILTER)
@Tag(FULLTEXT)
class TextMatchesOccurrenceEnumerationTest {

	/** Reuses the main walk's exclusion and route rules while appending predicate ids across containers. */
	@Test
	@Tag(ORDER)
	@Tag(REFERENCE)
	@DisplayName("Appends predicate text across segment containers with relative paths and negation")
	void shouldAppendPredicateIdsWhenTextAppearsAcrossSegmentContainers() {
		final List<TextMatchesOccurrence> main = TextMatchesOccurrence.enumerate(
			filterBy(textMatches("amber"), not(textMatches("green")))
		);
		final OrderBy ordering = orderBy(inScope(LIVE, segments(
			segment(entityHaving(or(userFilter(or(textMatches("excluded"), entityPrimaryKeyInSet(1))),
				not(referenceHaving("labels", entityHaving(textMatches("blue")))))),
				orderBy(relevanceText())),
			segment(orderBy(relevanceText()))
		)), segments(segment(entityHaving(referenceHaving("labels", not(not(textMatches("silver"))))),
			orderBy(relevanceText())), segment(orderBy(relevanceText()))));

		final OrderingOccurrences found = OrderingOccurrences.enumerateOrderings(ordering, main.size());
		final SegmentPredicateOccurrences first = found.getSegmentPredicateOccurrences(0);
		assertArrayEquals(new int[]{0, 0, 0}, first.positions());
		assertEquals(1, first.occurrences().size());
		final TextMatchesOccurrence blue = first.occurrences().getFirst();
		assertPosition(blue, 2, 0, 1, 0, 0, 0);
		assertTrue(blue.negated());
		assertEquals(SEGMENT_PREDICATE, blue.role());
		assertEquals(List.of(new RouteHop("labels", NESTED_REFERENCE_TEXT, REFERENCED_ENTITY_TYPE)), blue.route());

		assertTrue(found.getSegmentPredicateOccurrences(1).occurrences().isEmpty());
		final SegmentPredicateOccurrences second = found.getSegmentPredicateOccurrences(2);
		assertEquals(2, second.segment());
		assertArrayEquals(new int[]{1, 0}, second.positions());
		final TextMatchesOccurrence silver = second.occurrences().getFirst();
		assertPosition(silver, 3, 0, 0, 0, 0);
		assertFalse(silver.negated());
		assertEquals(SEGMENT_PREDICATE, silver.role());
		assertEquals(List.of(new RouteHop("labels", DIRECT_REFERENCE_TEXT, null)), silver.route());
	}

	/** Walks one branch fully before visiting its following siblings. */
	@Test
	@DisplayName("Numbers nested filters in depth-first document order")
	void shouldNumberOccurrencesInDocumentOrderWhenFilterIsNested() {
		final TextMatches first = textMatches("amber");
		final TextMatches second = textMatches("green");
		final TextMatches third = textMatches("blue");
		final List<TextMatchesOccurrence> occurrences = TextMatchesOccurrence.enumerate(
			filterBy(entityPrimaryKeyInSet(1), or(first, and(attributeEquals("enabled", true), second)), third)
		);
		assertEquals(
			List.of(first, second, third), occurrences.stream().map(TextMatchesOccurrence::constraint).toList()
		);
		assertPosition(occurrences.get(0), 0, 1, 0);
		assertPosition(occurrences.get(1), 1, 1, 1, 1);
		assertPosition(occurrences.get(2), 2, 2);
		assertTrue(occurrences.getFirst().route().isEmpty());
	}

	/** Visits repeated references to one object separately. */
	@Test
	@DisplayName("Gives every slot an id when slots share one constraint instance")
	void shouldGiveEachSlotItsOwnIdWhenSameInstanceIsReused() {
		final TextMatches shared = textMatches("amber");
		final List<TextMatchesOccurrence> occurrences = TextMatchesOccurrence.enumerate(filterBy(or(shared, shared)));
		assertEquals(2, occurrences.size());
		assertSame(shared, occurrences.get(0).constraint());
		assertSame(shared, occurrences.get(1).constraint());
		assertPosition(occurrences.get(0), 0, 0, 0);
		assertPosition(occurrences.get(1), 1, 0, 1);
	}

	/** Preserves both positions occupied by separately constructed equal constraints. */
	@Test
	@DisplayName("Gives every slot an id when constraint values are equal")
	void shouldGiveEachSlotItsOwnIdWhenValuesAreEqual() {
		final TextMatches first = textMatches("amber");
		final TextMatches second = textMatches("amber");
		assertEquals(first, second);
		assertNotSame(first, second);
		final List<TextMatchesOccurrence> occurrences = TextMatchesOccurrence.enumerate(filterBy(first, second));
		assertPosition(occurrences.get(0), 0, 0);
		assertPosition(occurrences.get(1), 1, 1);
	}

	/** Carries negation across owner and body scopes. */
	@Test
	@Tag(REFERENCE)
	@DisplayName("Marks the reference text negated when its enclosing filter negates the reference")
	void shouldMarkNegatedWhenUnderOddNegationAcrossReferenceBody() {
		final TextMatchesOccurrence occurrence = TextMatchesOccurrence.enumerate(
			filterBy(not(referenceHaving("labels", textMatches("amber"))))
		).getFirst();
		assertTrue(occurrence.negated());
		assertEquals(NEGATED, occurrence.role());
	}

	/** Cancels negations even when a reference separates them. */
	@Test
	@Tag(REFERENCE)
	@DisplayName("Marks a source when two negations cancel across the reference boundary")
	void shouldMarkSourceWhenUnderDoubleNegation() {
		final TextMatchesOccurrence occurrence = TextMatchesOccurrence.enumerate(
			filterBy(not(referenceHaving("labels", not(textMatches("amber")))))
		).getFirst();
		assertFalse(occurrence.negated());
		assertEquals(SUMMARY_SOURCE, occurrence.role());
	}

	/** Carries the reference and the target mapping at each hop. */
	@Test
	@Tag(REFERENCE)
	@DisplayName("Records direct, entity and group routes through successive references")
	void shouldRecordRouteHopsWhenTextIsInReferenceEntityOrGroupHaving() {
		final List<TextMatchesOccurrence> occurrences = TextMatchesOccurrence.enumerate(filterBy(
			referenceHaving("labels",
				textMatches("amber"),
				entityHaving(textMatches("green"), referenceHaving("links", textMatches("blue"))),
				groupHaving(textMatches("silver")))
		));
		final RouteHop direct = new RouteHop("labels", DIRECT_REFERENCE_TEXT, null);
		final RouteHop entity = new RouteHop("labels", NESTED_REFERENCE_TEXT, REFERENCED_ENTITY_TYPE);
		final RouteHop group = new RouteHop("labels", NESTED_REFERENCE_TEXT, REFERENCED_GROUP_ENTITY_TYPE);
		assertEquals(List.of(direct), occurrences.get(0).route());
		assertEquals(List.of(entity), occurrences.get(1).route());
		assertEquals(List.of(entity, new RouteHop("links", DIRECT_REFERENCE_TEXT, null)), occurrences.get(2).route());
		assertEquals(List.of(group), occurrences.get(3).route());
	}

	/** Leaves excluded structures opaque even if they contain text. */
	@Test
	@Tag(REFERENCE)
	@DisplayName("Skips hierarchy, facet, histogram and user filter descendants")
	void shouldSkipTextWhenUnderHierarchyFacetHistogramOrUserFilter() {
		final TextMatches excluded = textMatches("excluded");
		final TextMatches included = textMatches("included");
		final List<TextMatchesOccurrence> occurrences = TextMatchesOccurrence.enumerate(filterBy(
			hierarchyWithin("tree", excluded, having(excluded), excluding(excluded), anyHaving(excluded)),
			hierarchyWithinRoot("tree", having(excluded)),
			facetHaving("labels", entityHaving(excluded)),
			histogramHaving("labels", 1, 2, groupHaving(excluded)),
			userFilter(or(excluded, entityPrimaryKeyInSet(1))),
			included
		));
		assertEquals(1, occurrences.size());
		assertSame(included, occurrences.getFirst().constraint());
		assertPosition(occurrences.getFirst(), 0, 5);
	}

	/** Keeps the slots of equal parent containers and does not expose mutable paths. */
	@Test
	@DisplayName("Uses the entire position path through structurally equal branches")
	void shouldIdentifyByPositionsWhenTreeHasEqualSubtrees() {
		final FilterConstraint one = and(textMatches("amber"), textMatches("green"));
		final FilterConstraint two = and(textMatches("amber"), textMatches("green"));
		assertEquals(one, two);
		final List<TextMatchesOccurrence> occurrences = TextMatchesOccurrence.enumerate(filterBy(or(one, two)));
		assertPosition(occurrences.get(0), 0, 0, 0, 0);
		assertPosition(occurrences.get(1), 1, 0, 0, 1);
		assertPosition(occurrences.get(2), 2, 0, 1, 0);
		assertPosition(occurrences.get(3), 3, 0, 1, 1);
		occurrences.get(0).positions()[0] = 9;
		assertPosition(occurrences.get(0), 0, 0, 0, 0);
		assertThrows(UnsupportedOperationException.class, () -> occurrences.removeFirst());
	}

	/** Two enumerations of one filter describe the same positions, so their occurrences must be interchangeable. */
	@Test
	@DisplayName("Compares occurrences by value, including the position path")
	void shouldCompareOccurrencesByValueWhenEnumeratedTwice() {
		final FilterBy filter = filterBy(or(textMatches("amber "), textMatches("onyx ")));

		final List<TextMatchesOccurrence> first = TextMatchesOccurrence.enumerate(filter);
		final List<TextMatchesOccurrence> second = TextMatchesOccurrence.enumerate(filter);

		assertEquals(first, second);
		assertEquals(first.get(0).hashCode(), second.get(0).hashCode());
		assertNotEquals(first.get(0), first.get(1));
		assertTrue(first.get(0).toString().contains("positions=[0, 0]"), first.get(0).toString());
	}

	/** Finds nothing when there is no filter to walk or the filter holds no text. */
	@Test
	@DisplayName("Returns no occurrences for a missing filter and for a filter without text")
	void shouldReturnEmptyListWhenFilterIsNullOrHasNoText() {
		assertEquals(List.of(), TextMatchesOccurrence.enumerate(null));
		assertEquals(List.of(), TextMatchesOccurrence.enumerate(
			filterBy(entityPrimaryKeyInSet(1), or(attributeEquals("enabled", true)))
		));
	}

	/** Derives negation from each position's own ancestors, so it never leaks into following siblings. */
	@Test
	@DisplayName("Marks own text negated only under an odd number of enclosing negations")
	void shouldMarkOnlyTextUnderNotAsNegatedWhenSiblingsFollow() {
		final List<TextMatchesOccurrence> occurrences = TextMatchesOccurrence.enumerate(filterBy(
			not(textMatches("amber")),
			textMatches("green"),
			not(not(textMatches("blue"))),
			not(and(textMatches("silver"), not(textMatches("copper")))),
			inScope(LIVE, textMatches("onyx"))
		));

		assertEquals(6, occurrences.size());
		assertNegation(occurrences.get(0), true, NEGATED);
		assertNegation(occurrences.get(1), false, SUMMARY_SOURCE);
		assertNegation(occurrences.get(2), false, SUMMARY_SOURCE);
		assertNegation(occurrences.get(3), true, NEGATED);
		assertNegation(occurrences.get(4), false, SUMMARY_SOURCE);
		assertNegation(occurrences.get(5), false, SUMMARY_SOURCE);
		assertPosition(occurrences.get(0), 0, 0, 0);
		assertPosition(occurrences.get(1), 1, 1);
		assertPosition(occurrences.get(2), 2, 2, 0, 0);
		assertPosition(occurrences.get(3), 3, 3, 0, 0);
		assertPosition(occurrences.get(4), 4, 3, 0, 1, 0);
		assertPosition(occurrences.get(5), 5, 4, 0);
		assertTrue(occurrences.stream().allMatch(occurrence -> occurrence.route().isEmpty()));
	}

	/** Checks the ordinal and the original child slots. */
	private static void assertPosition(@Nonnull TextMatchesOccurrence occurrence, int id, @Nonnull int... positions) {
		assertEquals(id, occurrence.id());
		assertArrayEquals(positions, occurrence.positions());
	}

	/** Checks the negation parity and the role it assigns. */
	private static void assertNegation(@Nonnull TextMatchesOccurrence occurrence, boolean negated, @Nonnull Role role) {
		assertEquals(negated, occurrence.negated(), occurrence.constraint().toString());
		assertEquals(role, occurrence.role(), occurrence.constraint().toString());
	}
}
