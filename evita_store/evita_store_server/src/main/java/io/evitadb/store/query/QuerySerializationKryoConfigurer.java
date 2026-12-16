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

package io.evitadb.store.query;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.serializers.DefaultSerializers.EnumSerializer;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.filter.*;
import io.evitadb.api.query.head.Collection;
import io.evitadb.api.query.head.Head;
import io.evitadb.api.query.head.Label;
import io.evitadb.api.query.order.*;
import io.evitadb.api.query.require.*;
import io.evitadb.dataType.Scope;
import io.evitadb.store.entity.serializer.SerialVersionBasedSerializer;
import io.evitadb.store.query.serializer.QuerySerializer;
import io.evitadb.store.query.serializer.filter.*;
import io.evitadb.store.query.serializer.head.CollectionSerializer;
import io.evitadb.store.query.serializer.head.HeadSerializer;
import io.evitadb.store.query.serializer.head.LabelSerializer;
import io.evitadb.store.query.serializer.orderBy.*;
import io.evitadb.store.query.serializer.require.*;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.util.function.Consumer;

/**
 * This {@link Consumer} implementation takes default Kryo instance and registers additional serializers that are
 * required to (de)serialize {@link Query}.
 *
 * Registration IDs are positional. Append new registrations at the tail.
 * Keep each registration in the literal {@code new SerialVersionBasedSerializer<>(new XSerializer(), X.class)} form,
 * without helper methods or loops, because the `kryo-bwc-audit` backward-compatibility audit parses it.
 * For a payload change, bump the class's `serialVersionUID` and register the previous serializer as a read-only
 * snapshot named `XSerializer_YYYY_M` using `.addBackwardCompatibleSerializer(<oldUid>L, ...)`.
 * The snapshot's `write` method must throw.
 * Enum constants travel as ordinals. Append new constants after the existing ones.
 */
@SuppressWarnings("deprecation")
public class QuerySerializationKryoConfigurer implements Consumer<Kryo> {
	private static final int QUERY_BASE = 1000;
	public static final QuerySerializationKryoConfigurer INSTANCE = new QuerySerializationKryoConfigurer();

	@Override
	public void accept(@Nonnull Kryo kryo) {
		int index = QUERY_BASE;

		kryo.register(Query.class, new SerialVersionBasedSerializer<>(new QuerySerializer(), Query.class), index++);

		kryo.register(AttributeSpecialValue.class, new EnumSerializer(AttributeSpecialValue.class), index++);
		kryo.register(DebugMode.class, new EnumSerializer(DebugMode.class), index++);
		kryo.register(EmptyHierarchicalEntityBehaviour.class, new EnumSerializer(EmptyHierarchicalEntityBehaviour.class), index++);
		kryo.register(FacetStatisticsDepth.class, new EnumSerializer(FacetStatisticsDepth.class), index++);
		kryo.register(HistogramBehavior.class, new EnumSerializer(HistogramBehavior.class), index++);
		kryo.register(OrderDirection.class, new EnumSerializer(OrderDirection.class), index++);
		kryo.register(PriceContentMode.class, new EnumSerializer(PriceContentMode.class), index++);
		kryo.register(QueryPriceMode.class, new EnumSerializer(QueryPriceMode.class), index++);
		kryo.register(StatisticsBase.class, new EnumSerializer(StatisticsBase.class), index++);
		kryo.register(StatisticsType.class, new EnumSerializer(StatisticsType.class), index++);
		kryo.register(Scope.class, new EnumSerializer(Scope.class), index++);
		kryo.register(FacetRelationType.class, new EnumSerializer(FacetRelationType.class), index++);
		kryo.register(FacetGroupRelationLevel.class, new EnumSerializer(FacetGroupRelationLevel.class), index++);
		kryo.register(TraversalMode.class, new EnumSerializer(TraversalMode.class), index++);

		index = QUERY_BASE + 100;
		kryo.register(Head.class, new SerialVersionBasedSerializer<>(new HeadSerializer(), Head.class), index++);
		kryo.register(
			Collection.class,
			new SerialVersionBasedSerializer<>(new CollectionSerializer(), Collection.class),
			index++
		);
		kryo.register(Label.class, new SerialVersionBasedSerializer<>(new LabelSerializer(), Label.class), index++);

		index = QUERY_BASE + 200;
		kryo.register(And.class, new SerialVersionBasedSerializer<>(new AndSerializer(), And.class), index++);
		kryo.register(
			AttributeBetween.class,
			new SerialVersionBasedSerializer<>(new AttributeBetweenSerializer<>(), AttributeBetween.class),
			index++
		);
		kryo.register(
			AttributeContains.class,
			new SerialVersionBasedSerializer<>(new AttributeContainsSerializer(), AttributeContains.class),
			index++
		);
		kryo.register(
			HierarchyDirectRelation.class,
			new SerialVersionBasedSerializer<>(new HierarchyDirectRelationSerializer(), HierarchyDirectRelation.class),
			index++
		);
		kryo.register(
			AttributeEndsWith.class,
			new SerialVersionBasedSerializer<>(new AttributeEndsWithSerializer(), AttributeEndsWith.class),
			index++
		);
		kryo.register(
			AttributeEquals.class,
			new SerialVersionBasedSerializer<>(new AttributeEqualsSerializer<>(), AttributeEquals.class),
			index++
		);
		kryo.register(
			HierarchyHaving.class,
			new SerialVersionBasedSerializer<>(new HierarchyHavingSerializer(), HierarchyHaving.class),
			index++
		);
		kryo.register(
			HierarchyExcluding.class,
			new SerialVersionBasedSerializer<>(new HierarchyExcludingSerializer(), HierarchyExcluding.class),
			index++
		);
		kryo.register(
			HierarchyExcludingRoot.class,
			new SerialVersionBasedSerializer<>(new HierarchyExcludingRootSerializer(), HierarchyExcludingRoot.class),
			index++
		);
		kryo.register(
			FacetHaving.class,
			new SerialVersionBasedSerializer<>(new FacetHavingSerializer(), FacetHaving.class),
			index++
		);
		kryo.register(
			FilterBy.class,
			new SerialVersionBasedSerializer<>(new FilterBySerializer(), FilterBy.class),
			index++
		);
		kryo.register(
			FilterGroupBy.class,
			new SerialVersionBasedSerializer<>(new FilterGroupBySerializer(), FilterGroupBy.class),
			index++
		);
		kryo.register(
			AttributeGreaterThan.class,
			new SerialVersionBasedSerializer<>(new AttributeGreaterThanSerializer<>(), AttributeGreaterThan.class),
			index++
		);
		kryo.register(
			AttributeGreaterThanEquals.class,
			new SerialVersionBasedSerializer<>(
				new AttributeGreaterThanEqualsSerializer<>(), AttributeGreaterThanEquals.class
			),
			index++
		);
		kryo.register(
			AttributeInRange.class,
			new SerialVersionBasedSerializer<>(new AttributeInRangeSerializer(), AttributeInRange.class),
			index++
		);
		kryo.register(
			AttributeInSet.class,
			new SerialVersionBasedSerializer<>(new AttributeInSetSerializer<>(), AttributeInSet.class),
			index++
		);
		kryo.register(
			AttributeIs.class,
			new SerialVersionBasedSerializer<>(new AttributeIsSerializer(), AttributeIs.class),
			index++
		);
		kryo.register(
			EntityLocaleEquals.class,
			new SerialVersionBasedSerializer<>(new EntityLocaleEqualsSerializer(), EntityLocaleEquals.class),
			index++
		);
		kryo.register(
			EntityHaving.class,
			new SerialVersionBasedSerializer<>(new EntityHavingSerializer(), EntityHaving.class),
			index++
		);
		kryo.register(
			AttributeLessThan.class,
			new SerialVersionBasedSerializer<>(new AttributeLessThanSerializer<>(), AttributeLessThan.class),
			index++
		);
		kryo.register(
			AttributeLessThanEquals.class,
			new SerialVersionBasedSerializer<>(
				new AttributeLessThanEqualsSerializer<>(), AttributeLessThanEquals.class
			),
			index++
		);
		kryo.register(Not.class, new SerialVersionBasedSerializer<>(new NotSerializer(), Not.class), index++);
		kryo.register(Or.class, new SerialVersionBasedSerializer<>(new OrSerializer(), Or.class), index++);
		kryo.register(
			PriceBetween.class,
			new SerialVersionBasedSerializer<>(new PriceBetweenSerializer(), PriceBetween.class),
			index++
		);
		kryo.register(
			PriceInCurrency.class,
			new SerialVersionBasedSerializer<>(new PriceInCurrencySerializer(), PriceInCurrency.class),
			index++
		);
		kryo.register(
			PriceInPriceLists.class,
			new SerialVersionBasedSerializer<>(new PriceInPriceListsSerializer(), PriceInPriceLists.class),
			index++
		);
		kryo.register(
			PriceValidIn.class,
			new SerialVersionBasedSerializer<>(new PriceValidInSerializer(), PriceValidIn.class),
			index++
		);
		kryo.register(
			EntityPrimaryKeyInSet.class,
			new SerialVersionBasedSerializer<>(new EntityPrimaryKeyInSetSerializer(), EntityPrimaryKeyInSet.class),
			index++
		);
		kryo.register(
			ReferenceHaving.class,
			new SerialVersionBasedSerializer<>(new ReferenceHavingSerializer(), ReferenceHaving.class),
			index++
		);
		kryo.register(
			AttributeStartsWith.class,
			new SerialVersionBasedSerializer<>(new AttributeStartsWithSerializer(), AttributeStartsWith.class),
			index++
		);
		kryo.register(
			UserFilter.class,
			new SerialVersionBasedSerializer<>(new UserFilterSerializer(), UserFilter.class),
			index++
		);
		kryo.register(
			HierarchyWithin.class,
			new SerialVersionBasedSerializer<>(new HierarchyWithinSerializer(), HierarchyWithin.class),
			index++
		);
		kryo.register(
			HierarchyWithinRoot.class,
			new SerialVersionBasedSerializer<>(new HierarchyWithinRootSerializer(), HierarchyWithinRoot.class),
			index++
		);
		kryo.register(
			EntityScope.class,
			new SerialVersionBasedSerializer<>(new EntityScopeSerializer(), EntityScope.class),
			index++
		);
		kryo.register(
			FilterInScope.class,
			new SerialVersionBasedSerializer<>(new FilterInScopeSerializer(), FilterInScope.class),
			index++
		);
		kryo.register(
			HierarchyAnyHaving.class,
			new SerialVersionBasedSerializer<>(new HierarchyAnyHavingSerializer(), HierarchyAnyHaving.class),
			index++
		);
		kryo.register(
			GroupHaving.class,
			new SerialVersionBasedSerializer<>(new GroupHavingSerializer(), GroupHaving.class),
			index++
		);

		index = QUERY_BASE + 300;
		kryo.register(
			AttributeNatural.class,
			new SerialVersionBasedSerializer<>(new AttributeNaturalSerializer(), AttributeNatural.class),
			index++
		);
		kryo.register(
			AttributeSetInFilter.class,
			new SerialVersionBasedSerializer<>(new AttributeSetInFilterSerializer(), AttributeSetInFilter.class),
			index++
		);
		kryo.register(
			AttributeSetExact.class,
			new SerialVersionBasedSerializer<>(new AttributeSetExactSerializer(), AttributeSetExact.class),
			index++
		);
		kryo.register(
			EntityPrimaryKeyInFilter.class,
			new SerialVersionBasedSerializer<>(
				new EntityPrimaryKeyInFilterSerializer(), EntityPrimaryKeyInFilter.class
			),
			index++
		);
		kryo.register(
			EntityPrimaryKeyExact.class,
			new SerialVersionBasedSerializer<>(new EntityPrimaryKeyExactSerializer(), EntityPrimaryKeyExact.class),
			index++
		);
		kryo.register(
			EntityPrimaryKeyNatural.class,
			new SerialVersionBasedSerializer<>(new EntityPrimaryKeyNaturalSerializer(), EntityPrimaryKeyNatural.class),
			index++
		);
		kryo.register(
			OrderBy.class,
			new SerialVersionBasedSerializer<>(new OrderBySerializer(), OrderBy.class),
			index++
		);
		kryo.register(
			OrderGroupBy.class,
			new SerialVersionBasedSerializer<>(new OrderGroupBySerializer(), OrderGroupBy.class),
			index++
		);
		kryo.register(
			PriceNatural.class,
			new SerialVersionBasedSerializer<>(new PriceNaturalSerializer(), PriceNatural.class),
			index++
		);
		kryo.register(
			PriceDiscount.class,
			new SerialVersionBasedSerializer<>(new PriceDiscountSerializer(), PriceDiscount.class),
			index++
		);
		kryo.register(Random.class, new SerialVersionBasedSerializer<>(new RandomSerializer(), Random.class), index++);
		kryo.register(
			ReferenceProperty.class,
			new SerialVersionBasedSerializer<>(new ReferencePropertySerializer(), ReferenceProperty.class),
			index++
		);
		kryo.register(
			OrderInScope.class,
			new SerialVersionBasedSerializer<>(new OrderInScopeSerializer(), OrderInScope.class),
			index++
		);
		kryo.register(
			Segments.class,
			new SerialVersionBasedSerializer<>(new SegmentsSerializer(), Segments.class),
			index++
		);
		kryo.register(
			Segment.class,
			new SerialVersionBasedSerializer<>(new SegmentSerializer(), Segment.class),
			index++
		);
		kryo.register(
			SegmentLimit.class,
			new SerialVersionBasedSerializer<>(new SegmentLimitSerializer(), SegmentLimit.class),
			index++
		);
		kryo.register(
			EntityGroupProperty.class,
			new SerialVersionBasedSerializer<>(new EntityGroupPropertySerializer(), EntityGroupProperty.class),
			index++
		);
		kryo.register(
			EntityProperty.class,
			new SerialVersionBasedSerializer<>(new EntityPropertySerializer(), EntityProperty.class),
			index++
		);
		kryo.register(
			PickFirstByEntityProperty.class,
			new SerialVersionBasedSerializer<>(
				new PickFirstByEntityPropertySerializer(), PickFirstByEntityProperty.class
			),
			index++
		);
		kryo.register(
			TraverseByEntityProperty.class,
			new SerialVersionBasedSerializer<>(
				new TraverseByEntityPropertySerializer(), TraverseByEntityProperty.class
			),
			index++
		);

		index = QUERY_BASE + 400;
		kryo.register(
			AssociatedDataContent.class,
			new SerialVersionBasedSerializer<>(new AssociatedDataContentSerializer(), AssociatedDataContent.class),
			index++
		);
		kryo.register(
			AttributeHistogram.class,
			new SerialVersionBasedSerializer<>(new AttributeHistogramSerializer(), AttributeHistogram.class),
			index++
		);
		kryo.register(
			DataInLocales.class,
			new SerialVersionBasedSerializer<>(new DataInLocalesSerializer(), DataInLocales.class),
			index++
		);
		kryo.register(
			EntityFetch.class,
			new SerialVersionBasedSerializer<>(new EntityFetchSerializer(), EntityFetch.class),
			index++
		);
		kryo.register(
			EntityGroupFetch.class,
			new SerialVersionBasedSerializer<>(new EntityGroupFetchSerializer(), EntityGroupFetch.class),
			index++
		);
		kryo.register(
			FacetGroupsConjunction.class,
			new SerialVersionBasedSerializer<>(new FacetGroupsConjunctionSerializer(), FacetGroupsConjunction.class),
			index++
		);
		kryo.register(
			FacetGroupsDisjunction.class,
			new SerialVersionBasedSerializer<>(new FacetGroupsDisjunctionSerializer(), FacetGroupsDisjunction.class),
			index++
		);
		kryo.register(
			FacetGroupsNegation.class,
			new SerialVersionBasedSerializer<>(new FacetGroupsNegationSerializer(), FacetGroupsNegation.class),
			index++
		);
		kryo.register(
			FacetGroupsExclusivity.class,
			new SerialVersionBasedSerializer<>(new FacetGroupsExclusivitySerializer(), FacetGroupsExclusivity.class),
			index++
		);
		kryo.register(
			FacetCalculationRules.class,
			new SerialVersionBasedSerializer<>(new FacetCalculationRulesSerializer(), FacetCalculationRules.class),
			index++
		);
		kryo.register(
			FacetSummary.class,
			new SerialVersionBasedSerializer<>(new FacetSummarySerializer(), FacetSummary.class),
			index++
		);
		kryo.register(
			FacetSummaryOfReference.class,
			new SerialVersionBasedSerializer<>(new FacetSummaryOfReferenceSerializer(), FacetSummaryOfReference.class),
			index++
		);
		kryo.register(
			HierarchyOfSelf.class,
			new SerialVersionBasedSerializer<>(new HierarchyOfSelfSerializer(), HierarchyOfSelf.class),
			index++
		);
		kryo.register(Page.class, new SerialVersionBasedSerializer<>(new PageSerializer(), Page.class), index++);
		kryo.register(
			HierarchyOfSelf.class,
			new SerialVersionBasedSerializer<>(new HierarchyOfSelfSerializer(), HierarchyOfSelf.class),
			index++
		);
		kryo.register(
			HierarchyOfReference.class,
			new SerialVersionBasedSerializer<>(new HierarchyOfReferenceSerializer(), HierarchyOfReference.class),
			index++
		);
		kryo.register(
			HierarchyChildren.class,
			new SerialVersionBasedSerializer<>(new HierarchyChildrenSerializer(), HierarchyChildren.class),
			index++
		);
		kryo.register(
			HierarchyDistance.class,
			new SerialVersionBasedSerializer<>(new HierarchyDistanceSerializer(), HierarchyDistance.class),
			index++
		);
		kryo.register(
			HierarchyFromNode.class,
			new SerialVersionBasedSerializer<>(new HierarchyFromNodeSerializer(), HierarchyFromNode.class),
			index++
		);
		kryo.register(
			HierarchyFromRoot.class,
			new SerialVersionBasedSerializer<>(new HierarchyFromRootSerializer(), HierarchyFromRoot.class),
			index++
		);
		kryo.register(
			HierarchyLevel.class,
			new SerialVersionBasedSerializer<>(new HierarchyLevelSerializer(), HierarchyLevel.class),
			index++
		);
		kryo.register(
			HierarchyNode.class,
			new SerialVersionBasedSerializer<>(new HierarchyNodeSerializer(), HierarchyNode.class),
			index++
		);
		kryo.register(
			HierarchyParents.class,
			new SerialVersionBasedSerializer<>(new HierarchyParentsSerializer(), HierarchyParents.class),
			index++
		);
		kryo.register(
			HierarchyStopAt.class,
			new SerialVersionBasedSerializer<>(new HierarchyStopAtSerializer(), HierarchyStopAt.class),
			index++
		);
		kryo.register(
			HierarchySiblings.class,
			new SerialVersionBasedSerializer<>(new HierarchySiblingsSerializer(), HierarchySiblings.class),
			index++
		);
		kryo.register(
			HierarchyStopAt.class,
			new SerialVersionBasedSerializer<>(new HierarchyStopAtSerializer(), HierarchyStopAt.class),
			index++
		);
		kryo.register(
			HierarchyStatistics.class,
			new SerialVersionBasedSerializer<>(new HierarchyStatisticsSerializer(), HierarchyStatistics.class),
			index++
		);
		kryo.register(
			PriceHistogram.class,
			new SerialVersionBasedSerializer<>(new PriceHistogramSerializer(), PriceHistogram.class),
			index++
		);
		kryo.register(
			PriceContent.class,
			new SerialVersionBasedSerializer<>(new PriceContentSerializer(), PriceContent.class),
			index++
		);
		kryo.register(
			ReferenceContent.class,
			new SerialVersionBasedSerializer<>(new ReferenceContentSerializer(), ReferenceContent.class),
			index++
		);
		kryo.register(
			HierarchyContent.class,
			new SerialVersionBasedSerializer<>(new HierarchyContentSerializer(), HierarchyContent.class),
			index++
		);
		kryo.register(
			Require.class,
			new SerialVersionBasedSerializer<>(new RequireSerializer(), Require.class),
			index++
		);
		kryo.register(Strip.class, new SerialVersionBasedSerializer<>(new StripSerializer(), Strip.class), index++);
		kryo.register(
			PriceType.class,
			new SerialVersionBasedSerializer<>(new PriceTypeSerializer(), PriceType.class),
			index++
		);
		kryo.register(
			AttributeContent.class,
			new SerialVersionBasedSerializer<>(new AttributeContentSerializer(), AttributeContent.class),
			index++
		);
		kryo.register(
			QueryTelemetry.class,
			new SerialVersionBasedSerializer<>(new QueryTelemetrySerializer(), QueryTelemetry.class),
			index++
		);
		kryo.register(Debug.class, new SerialVersionBasedSerializer<>(new DebugSerializer(), Debug.class), index++);
		kryo.register(
			RequireInScope.class,
			new SerialVersionBasedSerializer<>(new RequireInScopeSerializer(), RequireInScope.class),
			index++
		);

		kryo.register(
			Segments.class,
			new SerialVersionBasedSerializer<>(new SegmentsSerializer(), Segments.class),
			index++
		);
		kryo.register(
			Segment.class,
			new SerialVersionBasedSerializer<>(new SegmentSerializer(), Segment.class),
			index++
		);
		kryo.register(
			SegmentLimit.class,
			new SerialVersionBasedSerializer<>(new SegmentLimitSerializer(), SegmentLimit.class),
			index++
		);

		kryo.register(
			FacetIncludingChildren.class,
			new SerialVersionBasedSerializer<>(new FacetIncludingChildrenSerializer(), FacetIncludingChildren.class),
			index++
		);
		kryo.register(
			FacetIncludingChildrenExcept.class,
			new SerialVersionBasedSerializer<>(
				new FacetIncludingChildrenExceptSerializer(), FacetIncludingChildrenExcept.class
			),
			index++
		);

		kryo.register(
			DefaultAccompanyingPriceLists.class,
			new SerialVersionBasedSerializer<>(
				new DefaultAccompanyingPriceSerializer(), DefaultAccompanyingPriceLists.class
			),
			index++
		);
		kryo.register(
			AccompanyingPriceContent.class,
			new SerialVersionBasedSerializer<>(
				new AccompanyingPriceContentSerializer(), AccompanyingPriceContent.class
			),
			index++
		);

		kryo.register(
			EntityPrimaryKeyGreaterThan.class,
			new SerialVersionBasedSerializer<>(
				new EntityPrimaryKeyGreaterThanSerializer(), EntityPrimaryKeyGreaterThan.class
			),
			index++
		);
		kryo.register(
			EntityPrimaryKeyGreaterThanEquals.class,
			new SerialVersionBasedSerializer<>(
				new EntityPrimaryKeyGreaterThanEqualsSerializer(), EntityPrimaryKeyGreaterThanEquals.class
			),
			index++
		);
		kryo.register(
			EntityPrimaryKeyLessThan.class,
			new SerialVersionBasedSerializer<>(
				new EntityPrimaryKeyLessThanSerializer(), EntityPrimaryKeyLessThan.class
			),
			index++
		);
		kryo.register(
			EntityPrimaryKeyLessThanEquals.class,
			new SerialVersionBasedSerializer<>(
				new EntityPrimaryKeyLessThanEqualsSerializer(), EntityPrimaryKeyLessThanEquals.class
			),
			index++
		);
		kryo.register(
			EntityPrimaryKeyBetween.class,
			new SerialVersionBasedSerializer<>(new EntityPrimaryKeyBetweenSerializer(), EntityPrimaryKeyBetween.class),
			index++
		);

		kryo.register(
			HistogramHaving.class,
			new SerialVersionBasedSerializer<>(new HistogramHavingSerializer(), HistogramHaving.class),
			index++
		);

		kryo.register(
			ReferenceHistogramStatistics.class,
			new SerialVersionBasedSerializer<>(
				new ReferenceHistogramStatisticsSerializer(), ReferenceHistogramStatistics.class
			),
			index++
		);
		kryo.register(
			ReferenceSummary.class,
			new SerialVersionBasedSerializer<>(new ReferenceSummarySerializer(), ReferenceSummary.class),
			index++
		);
		kryo.register(
			ReferenceSummaryOfReference.class,
			new SerialVersionBasedSerializer<>(
				new ReferenceSummaryOfReferenceSerializer(), ReferenceSummaryOfReference.class
			),
			index++
		);

		// appended rather than inserted: ids are assigned positionally, so a registration added anywhere higher
		// renumbers every one below it
		kryo.register(ManagedReferencesBehaviour.class, new EnumSerializer(ManagedReferencesBehaviour.class), index++);

		// likewise appended at the very tail, so that nothing registered above shifts. The gap is listed before
		// the container that holds it only because the payload nests that way - Kryo resolves both through the
		// explicit ids given here, never through the order they were declared in
		kryo.register(
			SpacingGap.class,
			new SerialVersionBasedSerializer<>(new SpacingGapSerializer(), SpacingGap.class),
			index++
		);
		kryo.register(
			Spacing.class,
			new SerialVersionBasedSerializer<>(new SpacingSerializer(), Spacing.class),
			index++
		);

		// appended at the very tail for the same reason as everything above it: ids are assigned positionally, so
		// a registration added anywhere higher renumbers every one below it
		kryo.register(HierarchyParentsBehaviour.class, new EnumSerializer(HierarchyParentsBehaviour.class), index++);

		// appended at the very tail for the same reason as everything above it: ids are assigned positionally, so
		// a registration added anywhere higher renumbers every one below it
		kryo.register(
			QueryTelemetryPlan.class,
			new SerialVersionBasedSerializer<>(new QueryTelemetryPlanSerializer(), QueryTelemetryPlan.class),
			index++
		);

		// the fulltext constraints are appended at the very tail for the same reason as everything above them
		kryo.register(
			TextMatches.class,
			new SerialVersionBasedSerializer<>(new TextMatchesSerializer(), TextMatches.class),
			index++
		);
		kryo.register(
			AttributeIn.class,
			new SerialVersionBasedSerializer<>(new AttributeInSerializer(), AttributeIn.class),
			index++
		);
		kryo.register(
			RelevanceText.class,
			new SerialVersionBasedSerializer<>(new RelevanceTextSerializer(), RelevanceText.class),
			index++
		);

		kryo.register(
			AssociatedDataIn.class,
			new SerialVersionBasedSerializer<>(new AssociatedDataInSerializer(), AssociatedDataIn.class),
			index++
		);
		kryo.register(
			ReferenceIn.class,
			new SerialVersionBasedSerializer<>(new ReferenceInSerializer(), ReferenceIn.class),
			index++
		);
		kryo.register(
			EntityIn.class,
			new SerialVersionBasedSerializer<>(new EntityInSerializer(), EntityIn.class),
			index++
		);

		kryo.register(
			AttributeWeight.class,
			new SerialVersionBasedSerializer<>(new AttributeWeightSerializer(), AttributeWeight.class),
			index++
		);
		kryo.register(
			AssociatedDataWeight.class,
			new SerialVersionBasedSerializer<>(new AssociatedDataWeightSerializer(), AssociatedDataWeight.class),
			index++
		);
		kryo.register(
			ReferenceWeight.class,
			new SerialVersionBasedSerializer<>(new ReferenceWeightSerializer(), ReferenceWeight.class),
			index++
		);
		kryo.register(
			EntityWeight.class,
			new SerialVersionBasedSerializer<>(new EntityWeightSerializer(), EntityWeight.class),
			index++
		);
		// textMatching and its expandedTerms listing option
		kryo.register(
			QueryTelemetryTextMatching.class,
			new SerialVersionBasedSerializer<>(
				new QueryTelemetryTextMatchingSerializer(), QueryTelemetryTextMatching.class
			),
			index++
		);
		kryo.register(
			QueryTelemetryExpandedTerms.class,
			new SerialVersionBasedSerializer<>(
				new QueryTelemetryExpandedTermsSerializer(), QueryTelemetryExpandedTerms.class
			),
			index++
		);
		// textRanking is appended so all previous registration ids stay in place
		kryo.register(
			QueryTelemetryTextRanking.class,
			new SerialVersionBasedSerializer<>(
				new QueryTelemetryTextRankingSerializer(), QueryTelemetryTextRanking.class
			),
			index++
		);
		// explainMissingPrimaryKeys is appended so all previous registration ids stay in place
		kryo.register(
			QueryTelemetryExplainMissingPrimaryKeys.class,
			new SerialVersionBasedSerializer<>(
				new QueryTelemetryExplainMissingPrimaryKeysSerializer(), QueryTelemetryExplainMissingPrimaryKeys.class
			),
			index++
		);

		Assert.isPremiseValid(index < 2000, "Index count overflow.");
	}

}
