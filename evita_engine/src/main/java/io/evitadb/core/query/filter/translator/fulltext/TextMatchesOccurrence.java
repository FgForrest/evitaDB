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

import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.ConstraintContainer;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.filter.*;
import io.evitadb.core.query.filter.ReferenceTextPlaceKind;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One position occupied by `textMatches` in the query being planned.
 *
 * @param id zero-based ordinal in document order
 * @param constraint original constraint at that position
 * @param positions child slots from the filter root
 * @param negated whether an odd number of `not` containers enclose the position
 * @param role whether this occurrence can supply a match summary
 * @param route reference hops from the owner to this occurrence, empty for own text
 */
public record TextMatchesOccurrence(
	int id,
	@Nonnull TextMatches constraint,
	@Nonnull int[] positions,
	boolean negated,
	@Nonnull Role role,
	@Nonnull List<RouteHop> route
) {

	/**
	 * Copies the structural metadata of a query occurrence.
	 *
	 * @param id zero-based ordinal in document order
	 * @param constraint original constraint at that position
	 * @param positions child slots from the filter root
	 * @param negated whether an odd number of `not` containers enclose the position
	 * @param role whether this occurrence can supply a match summary
	 * @param route reference hops from the owner
	 */
	public TextMatchesOccurrence {
		positions = positions.clone();
		route = List.copyOf(route);
	}

	/**
	 * Enumerates the main filter in depth-first document order. Subtrees with a separate purpose or domain are not
	 * entered - see {@link #excludesSubtree(FilterConstraint)} - and a `textMatches` ends the walk: its place
	 * selectors are not visited.
	 *
	 * @param filterBy normalized query's main filter, if present
	 * @return immutable list in id order, empty when the filter is absent or holds no text
	 */
	@Nonnull
	public static List<TextMatchesOccurrence> enumerate(@Nullable FilterBy filterBy) {
		if (filterBy == null) {
			return List.of();
		}
		final List<TextMatchesOccurrence> occurrences = new ArrayList<>();
		appendOccurrences(filterBy, new int[0], false, List.of(), occurrences, 0, Role.SUMMARY_SOURCE);
		return List.copyOf(occurrences);
	}

	/**
	 * Appends the text of one segment predicate after the main filter's id range and preceding segments.
	 *
	 * @param predicate synthetic filter used to translate the predicate
	 * @param mainFilterCount number of occurrences in the main filter
	 * @param occurrences destination containing text from earlier segment predicates
	 */
	public static void appendSegmentPredicateOccurrences(
		@Nonnull FilterBy predicate, int mainFilterCount, @Nonnull List<TextMatchesOccurrence> occurrences
	) {
		appendOccurrences(
			predicate, new int[0], false, List.of(), occurrences, mainFilterCount, Role.SEGMENT_PREDICATE
		);
	}

	/**
	 * Returns whether translation below the node is outside the occurrence tree. Text below such a node gets no id,
	 * and the binder treats every visit inside it as off-tree.
	 *
	 * @param constraint node under consideration
	 * @return true for `userFilter`, `hierarchyWithin`, `hierarchyWithinRoot`, `facetHaving` and `histogramHaving`
	 */
	static boolean excludesSubtree(@Nonnull FilterConstraint constraint) {
		return constraint instanceof UserFilter || constraint instanceof HierarchyFilterConstraint ||
			constraint instanceof FacetHaving || constraint instanceof HistogramHaving;
	}

	/**
	 * Appends occurrences to the current id space while carrying path, negation and reference context.
	 *
	 * @param constraint node being enumerated
	 * @param positions child slots from the filter root
	 * @param negated parity of the ancestors
	 * @param route hops inherited from the ancestors
	 * @param occurrences destination whose size supplies the offset from the id base
	 * @param idBase first id in the destination
	 * @param role role for positive main-filter text or all segment predicate text
	 */
	private static void appendOccurrences(
		@Nonnull FilterConstraint constraint,
		@Nonnull int[] positions,
		boolean negated,
		@Nonnull List<RouteHop> route,
		@Nonnull List<TextMatchesOccurrence> occurrences,
		int idBase,
		@Nonnull Role role
	) {
		if (constraint instanceof TextMatches textMatches) {
			occurrences.add(new TextMatchesOccurrence(
				idBase + occurrences.size(), textMatches, positions, negated,
				negated && role == Role.SUMMARY_SOURCE ? Role.NEGATED : role, route
			));
		} else if (constraint instanceof ConstraintContainer<?> container && !excludesSubtree(constraint)) {
			final List<RouteHop> childRoute = routeForChildren(constraint, route);
			final int[] childPositions = Arrays.copyOf(positions, positions.length + 1);
			final boolean childNegated = negated ^ constraint instanceof Not;
			final FilterConstraint[] children = (FilterConstraint[]) container.getChildren();
			for (int i = 0; i < children.length; i++) {
				childPositions[positions.length] = i;
				appendOccurrences(children[i], childPositions, childNegated, childRoute, occurrences, idBase, role);
			}
		}
	}

	/**
	 * Adds a reference hop or changes the current hop to the mapping used to reach a nested target.
	 *
	 * @param constraint node whose children will inherit the route
	 * @param route inherited reference hops
	 * @return route for the children
	 */
	@Nonnull
	private static List<RouteHop> routeForChildren(
		@Nonnull FilterConstraint constraint, @Nonnull List<RouteHop> route
	) {
		if (constraint instanceof ReferenceHaving reference) {
			final List<RouteHop> result = new ArrayList<>(route);
			result.add(new RouteHop(reference.getReferenceName(), ReferenceTextPlaceKind.DIRECT_REFERENCE_TEXT, null));
			return result;
		}
		final EntityIndexType mapping = targetMappingOf(constraint);
		if (mapping != null && !route.isEmpty()) {
			final List<RouteHop> result = new ArrayList<>(route);
			result.set(result.size() - 1, new RouteHop(
				route.getLast().referenceName(), ReferenceTextPlaceKind.NESTED_REFERENCE_TEXT, mapping
			));
			return result;
		}
		return route;
	}

	/**
	 * Resolves the type-level index through which a container filters the target of the current reference.
	 *
	 * @param constraint node whose children will inherit the route
	 * @return mapping of `entityHaving` or `groupHaving`, null for any other node
	 */
	@Nullable
	private static EntityIndexType targetMappingOf(@Nonnull FilterConstraint constraint) {
		if (constraint instanceof EntityHaving) {
			return EntityIndexType.REFERENCED_ENTITY_TYPE;
		} else if (constraint instanceof GroupHaving) {
			return EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE;
		}
		return null;
	}

	/**
	 * Returns a defensive copy of the position path.
	 *
	 * @return child slots from the filter root
	 */
	@Nonnull
	@Override
	public int[] positions() {
		return this.positions.clone();
	}

	/**
	 * Compares the position path by content, which the generated record equality would compare by reference.
	 *
	 * @param o object to compare with
	 * @return true when every component, the position path included, is equal
	 */
	@Override
	public boolean equals(@Nullable Object o) {
		if (this == o) {
			return true;
		}
		if (!(o instanceof TextMatchesOccurrence that)) {
			return false;
		}
		return this.id == that.id && this.negated == that.negated && this.role == that.role &&
			this.constraint.equals(that.constraint) && Arrays.equals(this.positions, that.positions) &&
			this.route.equals(that.route);
	}

	/**
	 * Hashes the position path by content, consistently with {@link #equals(Object)}.
	 *
	 * @return hash of all components
	 */
	@Override
	public int hashCode() {
		int result = Integer.hashCode(this.id);
		result = 31 * result + this.constraint.hashCode();
		result = 31 * result + Arrays.hashCode(this.positions);
		result = 31 * result + Boolean.hashCode(this.negated);
		result = 31 * result + this.role.hashCode();
		result = 31 * result + this.route.hashCode();
		return result;
	}

	/**
	 * Prints the position path by content, which the generated record rendering would print as an array identity.
	 *
	 * @return record-style rendering of all components
	 */
	@Nonnull
	@Override
	public String toString() {
		return "TextMatchesOccurrence[id=" + this.id + ", constraint=" + this.constraint +
			", positions=" + Arrays.toString(this.positions) + ", negated=" + this.negated +
			", role=" + this.role + ", route=" + this.route + "]";
	}

	/**
	 * Tests the positional identity inside the query.
	 *
	 * @param path child slots from the filter root
	 * @return true when the path locates this occurrence
	 */
	boolean isAt(@Nonnull int[] path) {
		return Arrays.equals(this.positions, path);
	}

	/**
	 * Tests whether the path leads to an ancestor of the occurrence.
	 *
	 * @param path child slots from the filter root
	 * @return true when the occurrence is strictly below the path
	 */
	boolean isBelow(@Nonnull int[] path) {
		return this.positions.length > path.length &&
			Arrays.equals(this.positions, 0, path.length, path, 0, path.length);
	}

	/** Role assigned by the query section and negation structure. */
	public enum Role {
		/** Enclosed by an even number of `not` containers, none included; can supply a match summary. */
		SUMMARY_SOURCE,
		/** Enclosed by an odd number of `not` containers; cannot supply a match summary. */
		NEGATED,
		/** Text of a segment predicate supplies scores for its orderings and cannot supply a match summary. */
		SEGMENT_PREDICATE
	}

	/**
	 * One reference traversal on the path from an owner to the text.
	 *
	 * @param referenceName reference on the current entity
	 * @param textKind direct reference text or a filter on its target
	 * @param mappingKind type-level target mapping, null for direct reference text
	 */
	public record RouteHop(
		@Nonnull String referenceName,
		@Nonnull ReferenceTextPlaceKind textKind,
		@Nullable EntityIndexType mappingKind
	) {
	}
}
