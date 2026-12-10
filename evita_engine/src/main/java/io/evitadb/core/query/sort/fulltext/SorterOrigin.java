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

package io.evitadb.core.query.sort.fulltext;

import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.order.AttributeNatural;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.attribute.sorter.PreSortedRecordsSorter;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Origin of one sorter at its position in the plan's sorter list. Readers identifying the data being ordered
 * must check the origin constraint and sorter type as well as the reference marker. Reference traversal can
 * publish a `referenceProperty` origin with no inline reference marker.
 *
 * @param sorter planned list element, including any scope wrapper
 * @param origin constraint that emitted the sorter, null for default order
 * @param referenceName reference name for an inline pick-first ordering, null when that marker is absent
 * @param ordering query id of a captured relevance sorter, null for other sorters
 */
public record SorterOrigin(
	@Nonnull Sorter sorter, @Nullable OrderConstraint origin, @Nullable String referenceName, @Nullable Integer ordering
) {
	/**
	 * Plain attribute types whose stored sort keys can be reported directly.
	 */
	private static final Set<Class<?>> REPORTABLE_ATTRIBUTE_TYPES = Set.of(
		String.class, Byte.class, Short.class, Integer.class, Long.class, Boolean.class, Character.class,
		LocalDate.class, UUID.class
	);

	/**
	 * Reads comparison keys for a page placement made by an index-backed natural order on an entity attribute.
	 * Strings are reported as stored, in NFD form or as the output of the declared normalization.
	 *
	 * Keys come from the providers the sorter resolved in its last execution, through forward seekers it shares with
	 * sorting, so call this after the query executed and never while it sorts. A sorter that has not resolved its
	 * providers reports every entry as `null`.
	 *
	 * Prefetched orders read entity bodies. Inline reference orders sort reference attributes, which can share a
	 * name with an entity attribute. Both are excluded, as are all constraints other than natural attribute order.
	 *
	 * Conversion of other key types is deferred. `BigDecimal` and `BigDecimalNumberRange` keys are scaled.
	 * `OffsetDateTime`, `LocalDateTime` and `LocalTime` keys are normalized. `Locale` and `Currency` keys are wrapped.
	 * Predecessors use chain order. Compounds take precedence over same-named attributes and use
	 * `ComparableArray` keys that have no portable form yet.
	 *
	 * @param placedKeys page keys in this sorter's placement range
	 * @param entitySchema schema of the ordered entities
	 * @return stored keys aligned with `placedKeys`, with null entries where no value is reportable
	 * @throws io.evitadb.exception.GenericEvitaInternalError when the attribute of an index-backed sorter is missing
	 *                                                        in the entity schema
	 */
	@Nonnull
	public Serializable[] findAttributeValues(@Nonnull int[] placedKeys, @Nonnull EntitySchemaContract entitySchema) {
		if (!(this.origin instanceof AttributeNatural attribute) || this.referenceName != null ||
			!(this.sorter instanceof PreSortedRecordsSorter indexSorter)) {
			return new Serializable[placedKeys.length];
		}
		final String attributeName = attribute.getAttributeName();
		if (entitySchema.getSortableAttributeCompound(attributeName).isPresent()) {
			return new Serializable[placedKeys.length];
		}
		final AttributeSchemaContract attributeSchema = entitySchema.getAttribute(attributeName).orElse(null);
		Assert.isPremiseValid(attributeSchema != null,
			() -> "Indexed sorter for attribute " + attributeName + " has no attribute in entity schema " +
				entitySchema.getName() + ".");
		if (!REPORTABLE_ATTRIBUTE_TYPES.contains(attributeSchema.getPlainType())) {
			return new Serializable[placedKeys.length];
		}
		return indexSorter.findSortValues(placedKeys);
	}
}
