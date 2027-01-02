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

package io.evitadb.core.query.filter.translator.histogram;

import io.evitadb.api.query.filter.GroupHaving;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.Scope;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.Set;

/**
 * Plan-time resolution of a single `histogramHaving` request produced by {@link HistogramHavingTranslator}
 * during filter translation and consumed by `ReferenceHistogramStatisticsTranslator` during extra-result
 * planning. Storing the tuple on the filter visitor lets the histogram planner reuse its slot and range.
 * A schema-only check keeps the group selector and its scopes so identical scoped selectors can still be detected.
 *
 * All fields are final, materialised at the moment of translation, and independent of any further filter
 * manipulation performed downstream.
 *
 * @param referenceName the reference hosting the histogram slot
 * @param histogramName the resolved histogram name — the single-histogram shorthand has already been
 *                      resolved to the concrete name, so this is never null
 * @param groupPk       the resolved group primary key, or {@link #NON_GROUPED_SENTINEL} when no key was resolved
 * @param checkedGroupSelector schema-checked selector and searched scopes, NULL for an ungrouped or resolved slot
 * @param from          inclusive lower bound in {@link BigDecimal} form; `null` means "no lower bound"
 * @param to            inclusive upper bound in {@link BigDecimal} form; `null` means "no upper bound"
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public record ResolvedHistogramHaving(
	@Nonnull String referenceName,
	@Nonnull String histogramName,
	int groupPk,
	@Nullable CheckedGroupSelector checkedGroupSelector,
	@Nullable BigDecimal from,
	@Nullable BigDecimal to
) {

	/**
	 * Sentinel group primary key used when a `histogramHaving` omits its `groupSelector`. Kept in sync with
	 * {@code ReferenceSummaryProducer.HistogramRequest#NON_GROUPED_SENTINEL}; both derive from
	 * {@link EvitaDataTypes#RESERVED_PRIMARY_KEY}, the primary key evitaDB never assigns to a real entity, which
	 * is what makes it usable as a sentinel here. Client-supplied primary keys (which may otherwise be any `int`,
	 * including negatives) must never be the reserved value when used as a group entity PK, and the accumulator
	 * enforces this with a hard throw.
	 */
	public static final int NON_GROUPED_SENTINEL = EvitaDataTypes.RESERVED_PRIMARY_KEY;

	/**
	 * Identifies equal group selectors only when they search the same scopes.
	 *
	 * @param selector group filter whose schema was checked
	 * @param scopes scopes searched by the selector
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	public record CheckedGroupSelector(@Nonnull GroupHaving selector, @Nonnull Set<Scope> scopes) {

		/**
		 * Captures the scopes in effect at the point where the group filter was checked.
		 *
		 * @param selector group filter whose schema was checked
		 * @param scopes scopes searched by the selector
		 */
		public CheckedGroupSelector {
			scopes = Set.copyOf(scopes);
		}
	}

}
