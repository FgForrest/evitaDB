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

import io.evitadb.api.query.ConstraintContainer;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;

/** Renders a path of filter child slots using EvitaQL constraint names. */
public final class FilterConstraintPath {

	/** Utility class with no instances. */
	private FilterConstraintPath() {
	}

	/**
	 * Describes a path relative to the filter root, adding zero-based ordinals for siblings of the same name.
	 *
	 * @param root filter whose children the positions address
	 * @param positions child slots from the filter root
	 * @return named path starting at the filter root
	 */
	@Nonnull
	public static String describe(@Nonnull FilterBy root, @Nonnull int[] positions) {
		final StringBuilder path = new StringBuilder(64);
		path.append(root.getName());
		FilterConstraint current = root;
		for (final int position : positions) {
			Assert.isPremiseValid(current instanceof ConstraintContainer<?>, "Filter path descends beyond a leaf.");
			final FilterConstraint[] children = (FilterConstraint[]) ((ConstraintContainer<?>) current).getChildren();
			Assert.isPremiseValid(position >= 0 && position < children.length, "Invalid filter child slot.");
			current = children[position];
			final String name = current.getName();
			path.append(" › ").append(name);
			appendOrdinal(path, children, position, name);
		}
		return path.toString();
	}

	/**
	 * Appends the zero-based ordinal of a child among the siblings that share its name; a child whose name is unique
	 * among its siblings gets none.
	 *
	 * @param path path rendered so far, ending with the child's name
	 * @param children every child of the child's parent
	 * @param position slot of the child within `children`
	 * @param name constraint name of the child
	 */
	private static void appendOrdinal(
		@Nonnull StringBuilder path, @Nonnull FilterConstraint[] children, int position, @Nonnull String name
	) {
		int ordinal = 0;
		int count = 0;
		for (int i = 0; i < children.length; i++) {
			if (name.equals(children[i].getName())) {
				count++;
				if (i < position) {
					ordinal++;
				}
			}
		}
		if (count > 1) {
			path.append('[').append(ordinal).append(']');
		}
	}
}
