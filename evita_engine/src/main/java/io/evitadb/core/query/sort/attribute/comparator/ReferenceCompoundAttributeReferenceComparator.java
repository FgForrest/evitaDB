/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2025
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

package io.evitadb.core.query.sort.attribute.comparator;


import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.requestResponse.data.AttributesContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.ReferenceComparator;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.dataType.Scope;
import io.evitadb.index.attribute.SortIndex.ComparableArray;
import io.evitadb.index.attribute.SortIndex.ComparatorSource;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.io.Serial;
import java.io.Serializable;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import static io.evitadb.index.attribute.SortIndex.createCombinedComparatorFor;

/**
 * Comparator for sorting entities according to a sortable compound attribute value set on particular reference.
 * Every tuple participates in the ordering, including tuples whose elements are all null.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@NotThreadSafe
public class ReferenceCompoundAttributeReferenceComparator implements ReferenceComparator, Serializable {
	@Serial private static final long serialVersionUID = 3531363761422177481L;
	/**
	 * Function for fetching the attribute value from the entity.
	 */
	@Nonnull private final BiFunction<ReferenceContract, String, Serializable> attributeValueFetcher;
	/**
	 * Function for normalizing the attribute values (such as string values or BigDecimals).
	 */
	@Nonnull private final UnaryOperator<Serializable> normalizer;
	/**
	 * Comparator for comparing the normalized attribute values.
	 */
	@Nonnull private final Comparator<Serializable> comparator;
	/**
	 * Comparator sources for each attribute element.
	 */
	@Nonnull private final ComparatorSource[] comparatorSource;
	/**
	 * Comparator for comparing the normalized attribute values.
	 */
	@Nonnull private final AttributeElement[] attributeElements;
	/**
	 * Memoized normalized value arrays for the entities. Memoization is used because the very same entity may occur
	 * in compare method multiple times.
	 */
	@Nonnull private final Map<ReferenceKey, ComparableArray> memoizedValues = CollectionUtils.createHashMap(128);

	/**
	 * Creates a compound comparator with the effective key function bound separately for every element.
	 * Non-localized elements fold by root even when the compound is localized.
	 *
	 * @param compoundSchemaContract the compound whose element order and directions are compared
	 * @param locale the schema-masked read and collation locale of the compound
	 * @param attributeSchemaExtractor resolves each element's type and decimal scale
	 * @param orderDirection direction of the overall compound ordering
	 * @param normalizer the bound compound key function; raw tuples are passed through it once
	 */
	public ReferenceCompoundAttributeReferenceComparator(
		@Nonnull SortableAttributeCompoundSchemaContract compoundSchemaContract,
		@Nullable Locale locale,
		@Nonnull Function<String, AttributeSchemaContract> attributeSchemaExtractor,
		@Nonnull OrderDirection orderDirection,
		@Nonnull UnaryOperator<Serializable> normalizer
	) {
		final List<AttributeElement> attributeElements = compoundSchemaContract
			.getAttributeElements();
		this.comparatorSource = attributeElements
			.stream()
			.map(attributeElement -> new ComparatorSource(
				attributeSchemaExtractor.apply(attributeElement.attributeName()).getPlainType(),
				attributeElement.direction(),
				attributeElement.behaviour()
			))
			.toArray(ComparatorSource[]::new);

		this.normalizer = normalizer;
		//noinspection rawtypes
		final Comparator baseComparator = createCombinedComparatorFor(locale, this.comparatorSource);
		//noinspection unchecked
		this.comparator = orderDirection == OrderDirection.ASC ?
			baseComparator : (o1, o2) -> baseComparator.compare(o2, o1);
		this.attributeValueFetcher = locale == null ?
			AttributesContract::getAttribute :
			(referenceContract, attributeName) -> referenceContract.getAttribute(attributeName, locale);
		this.attributeElements = attributeElements.toArray(new AttributeElement[0]);
	}

	/**
	 * Clears memoized tuples from the previous owner's references.
	 *
	 * @param ownerPrimaryKey primary key of the owner
	 * @param ownerScope scope of the owner
	 */
	@Override
	public void prepareOwner(int ownerPrimaryKey, @Nonnull Scope ownerScope) {
		this.memoizedValues.clear();
	}

	/**
	 * Compares the reference tuples using the compound schema's null policies.
	 *
	 * @param o1 first row
	 * @param o2 second row
	 * @return the order of the tuples
	 */
	@Override
	public int compare(@Nonnull ReferenceContract o1, @Nonnull ReferenceContract o2) {
		final ComparableArray valueToCompare1 = getAndMemoizeValue(o1);
		final ComparableArray valueToCompare2 = getAndMemoizeValue(o2);
		return this.comparator.compare(valueToCompare1, valueToCompare2);
	}

	/**
	 * Retrieves and memoizes the comparable value array for the given entity reference.
	 * If the value is already memoized, it returns the memoized value.
	 * Otherwise, computes the value, memoizes it, and then returns it.
	 *
	 * @param reference the entity for which the value is to be memoized, must not be null.
	 * @return the memoized comparable array value for the entity, never null.
	 */
	@Nonnull
	private ComparableArray getAndMemoizeValue(@Nonnull ReferenceContract reference) {
		ComparableArray value = this.memoizedValues.get(reference.getReferenceKey());
		if (value == null) {
			final Serializable[] valueArray = new Serializable[this.attributeElements.length];
			for (int i = 0; i < this.attributeElements.length; i++) {
				final AttributeElement attributeElement = this.attributeElements[i];
				valueArray[i] = this.attributeValueFetcher.apply(reference, attributeElement.attributeName());
			}
			value = new ComparableArray(
				this.comparatorSource,
				(Serializable[]) this.normalizer.apply(valueArray)
			);
			this.memoizedValues.put(reference.getReferenceKey(), value);
		}
		return value;
	}

}
