/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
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

package io.evitadb.core.query.algebra.facet;

import io.evitadb.index.bitmap.Bitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Builds a {@link FacetGroupFormula} from the facets of one group and the entities that reference them.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@FunctionalInterface
public interface FacetGroupFormulaFactory {

	/**
	 * Creates the formula for a set of facets that share a group.
	 *
	 * @param facetGroupId   the group id, or `null` for facets referenced without a group
	 * @param facetIds       the ids of the facets in the formula
	 * @param facetEntityIds the referencing entity ids for each facet, in the order of `facetIds`
	 * @return the formula for the supplied facets
	 */
	@Nonnull
	FacetGroupFormula create(
		@Nullable Integer facetGroupId,
		@Nonnull Bitmap facetIds,
		@Nonnull Bitmap[] facetEntityIds
	);
}
