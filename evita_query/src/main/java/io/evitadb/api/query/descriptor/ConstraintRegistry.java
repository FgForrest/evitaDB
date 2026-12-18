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

package io.evitadb.api.query.descriptor;

import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.descriptor.annotation.ConstraintDefinition;
import io.evitadb.api.query.filter.*;
import io.evitadb.api.query.head.Collection;
import io.evitadb.api.query.head.Head;
import io.evitadb.api.query.head.Label;
import io.evitadb.api.query.order.*;
import io.evitadb.api.query.require.*;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.util.Set;

/**
 * Simple class to gather all registered constraint classes.
 * To register new constraint, simply put its class into a list of registered classes.
 * Actual processing and serving of registered classes is done in {@link ConstraintDescriptorProvider}.
 * <p>
 * <b>Note:</b> This exists because Java reflection does not support listing classes annotated by some annotation and
 * annotation processor cannot access specific types and is unnecessarily complex to set up for simple listing of
 * classes where we know all the classes upfront.
 *
 * @see ConstraintDescriptorProvider
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2022
 */
@SuppressWarnings("deprecation")
@NoArgsConstructor(access = AccessLevel.PRIVATE)
class ConstraintRegistry {

	/**
	 * List to register annotated constraints for later descriptor processing.
	 * <p>
	 * Also, constraints have to be annotated with {@link ConstraintDefinition} in
	 * order to be truly processed.
	 */
	static final Set<Class<? extends Constraint<?>>> REGISTERED_CONSTRAINTS = Set.of(
		// --- head constraints ---
		Head.class,
		Collection.class,
		Label.class,

		// --- filter constraints ---
		// generic
		FilterBy.class,
		FilterGroupBy.class,
		And.class,
		Not.class,
		Or.class,
		UserFilter.class,
		EntityScope.class,
		FilterInScope.class,
		TextMatches.class,
		AttributeIn.class,
		AssociatedDataIn.class,
		ReferenceIn.class,
		EntityIn.class,
		// entity
		EntityPrimaryKeyInSet.class,
		EntityPrimaryKeyGreaterThan.class,
		EntityPrimaryKeyGreaterThanEquals.class,
		EntityPrimaryKeyLessThan.class,
		EntityPrimaryKeyLessThanEquals.class,
		EntityPrimaryKeyBetween.class,
		EntityLocaleEquals.class,
		EntityHaving.class,
		GroupHaving.class,
		// attribute
		AttributeBetween.class,
		AttributeContains.class,
		AttributeEndsWith.class,
		AttributeEquals.class,
		AttributeGreaterThan.class,
		AttributeGreaterThanEquals.class,
		AttributeInRange.class,
		AttributeInSet.class,
		AttributeIs.class,
		AttributeLessThan.class,
		AttributeLessThanEquals.class,
		AttributeStartsWith.class,
		// price
		PriceBetween.class,
		PriceInCurrency.class,
		PriceInPriceLists.class,
		PriceValidIn.class,
		// reference
		ReferenceHaving.class,
		PickFirstByEntityProperty.class,
		TraverseByEntityProperty.class,
		// hierarchy
		HierarchyDirectRelation.class,
		HierarchyExcluding.class,
		HierarchyExcludingRoot.class,
		HierarchyHaving.class,
		HierarchyAnyHaving.class,
		HierarchyWithin.class,
		HierarchyWithinRoot.class,
		// facet
		FacetHaving.class,
		HistogramHaving.class,
		FacetIncludingChildren.class,
		FacetIncludingChildrenExcept.class,

		// --- order constraints ---
		// generic
		OrderBy.class,
		OrderGroupBy.class,
		Random.class,
		OrderInScope.class,
		RelevanceText.class,
		AttributeWeight.class,
		AssociatedDataWeight.class,
		ReferenceWeight.class,
		EntityWeight.class,
		// entity
		EntityPrimaryKeyExact.class,
		EntityPrimaryKeyInFilter.class,
		EntityPrimaryKeyNatural.class,
		EntityProperty.class,
		EntityGroupProperty.class,
		// attribute
		AttributeNatural.class,
		AttributeSetExact.class,
		AttributeSetInFilter.class,
		// price
		PriceNatural.class,
		PriceDiscount.class,
		// reference
		ReferenceProperty.class,
		// segments
		Segments.class,
		Segment.class,
		SegmentLimit.class,

		// --- require constraints ---
		// generic
		Require.class,
		Page.class,
		Strip.class,
		DataInLocales.class,
		QueryTelemetry.class,
		QueryTelemetryPlan.class,
		QueryTelemetryTextMatching.class,
		QueryTelemetryExpandedTerms.class,
		QueryTelemetryTextRanking.class,
		QueryTelemetryExplainMissingPrimaryKeys.class,
		RequireInScope.class,
		// spacing,
		Spacing.class,
		SpacingGap.class,
		// entity
		EntityFetch.class,
		EntityGroupFetch.class,
		// attribute
		AttributeHistogram.class,
		AttributeContent.class,
		// associated data
		AssociatedDataContent.class,
		// price
		PriceHistogram.class,
		PriceContent.class,
		AccompanyingPriceContent.class,
		PriceType.class,
		DefaultAccompanyingPriceLists.class,
		// references
		ReferenceContent.class,
		ReferenceSummary.class,
		ReferenceSummaryOfReference.class,
		ReferenceHistogramStatistics.class,
		// hierarchy
		HierarchyContent.class,
		HierarchyChildren.class,
		HierarchyDistance.class,
		HierarchyFromNode.class,
		HierarchyFromRoot.class,
		HierarchyLevel.class,
		HierarchyNode.class,
		HierarchyOfReference.class,
		HierarchyOfSelf.class,
		HierarchyParents.class,
		HierarchySiblings.class,
		HierarchyStatistics.class,
		HierarchyStopAt.class,
		// facet
		FacetGroupsConjunction.class,
		FacetGroupsDisjunction.class,
		FacetGroupsNegation.class,
		FacetGroupsExclusivity.class,
		FacetCalculationRules.class,
		FacetSummary.class,
		FacetSummaryOfReference.class
	);
}
