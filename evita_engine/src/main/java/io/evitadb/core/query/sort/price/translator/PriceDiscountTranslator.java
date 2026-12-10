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

package io.evitadb.core.query.sort.price.translator;

import com.carrotsearch.hppc.IntCollection;
import com.carrotsearch.hppc.IntIntHashMap;
import com.carrotsearch.hppc.IntIntMap;
import com.carrotsearch.hppc.IntObjectMap;
import com.carrotsearch.hppc.cursors.IntObjectCursor;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.EntityHasNoPricesException;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.order.PriceDiscount;
import io.evitadb.api.query.require.PriceContent;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.PricesContract;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleComputationResult;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleContext;
import io.evitadb.api.requestResponse.data.PricesContract.SumPriceForDiscount;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.comparator.IntComparator;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordsLookupResult;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.core.query.algebra.price.termination.LowestPriceTerminationFormula;
import io.evitadb.core.query.algebra.price.termination.PriceFilteringEnvelopeContainer;
import io.evitadb.core.query.algebra.price.termination.SumPriceTerminationFormula;
import io.evitadb.core.query.algebra.price.termination.SumPriceTerminationFormula.SumPredicate;
import io.evitadb.core.query.algebra.utils.visitor.FormulaCloner;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.core.query.filter.translator.price.PriceInPriceListsTranslator;
import io.evitadb.core.query.filter.translator.price.PriceListCompositionTerminationVisitor;
import io.evitadb.core.query.filter.translator.price.PriceValidInTranslator;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.core.query.sort.EntityComparator;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.OrderByVisitor;
import io.evitadb.core.query.sort.ScopedSorter;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.generic.PrefetchedRecordsSorter;
import io.evitadb.core.query.sort.price.FilteredPriceRecordsCollector;
import io.evitadb.core.query.sort.price.FilteredPricesSorter;
import io.evitadb.core.query.sort.price.FilteredPricesSorter.NonSortedRecordsProvider;
import io.evitadb.core.query.sort.price.FilteredPricesSorter.PriceRecordsLookupResultAware;
import io.evitadb.core.query.sort.price.PriceSortingSources;
import io.evitadb.core.query.sort.translator.OrderingConstraintTranslator;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.array.CompositeObjectArray;
import io.evitadb.index.AbstractReducedEntityIndex;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.price.model.priceRecord.CumulatedVirtualPriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/**
 * Translates {@link PriceDiscount} into ordering by the reduction from the reference price to the selling
 * price in indexed units. The reference price comes from the requested reference lists and the selling price's
 * inner records. Entities without a discount amount can pass to subsequent sorters.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
public class PriceDiscountTranslator implements OrderingConstraintTranslator<PriceDiscount> {

	/**
	 * Key used by the index and the selling selection when a component has no inner record id.
	 */
	private static final Integer INNER_RECORD_KEY_WITHOUT_ID = 0;

	/**
	 * Computes the discount for the query in indexed units.
	 *
	 * @param sellingPrice indexed selling amount
	 * @param referencePrice indexed reference amount
	 * @return the positive difference, or zero when there is no reduction
	 */
	private static int calculateDiscount(int sellingPrice, int referencePrice) {
		return sellingPrice >= referencePrice ? 0 : referencePrice - sellingPrice;
	}

	/**
	 * Creates a formula for calculation and accessing a reference price for entities based on the provided parameters.
	 * Reference price will be used for calculating the discount.
	 *
	 * @param orderByVisitor                  the visitor to handle order by
	 * @param priceFilteringEnvelopeContainer the container with price filtering envelope
	 * @param priceLists                      the array of price lists to be used
	 * @param queryPriceMode                  the mode to query price
	 * @return the created Formula, never null
	 */
	@Nonnull
	private static Formula createReferencePriceFormula(
		@Nonnull OrderByVisitor orderByVisitor,
		@Nonnull PriceFilteringEnvelopeContainer priceFilteringEnvelopeContainer,
		@Nonnull String[] priceLists,
		@Nonnull QueryPriceMode queryPriceMode
	) {
		final Currency currency = priceFilteringEnvelopeContainer.getCurrency();
		final OffsetDateTime theMoment = priceFilteringEnvelopeContainer.getValidIn();
		// the LP built here is part of the SORT-side discount tree, not the filter tree — the histogram
		// walks only the filter tree, so this LP never participates in the per-inner-record collection
		return PriceListCompositionTerminationVisitor.translate(
			theMoment == null ?
				PriceInPriceListsTranslator.createFormula(orderByVisitor.getFilterByVisitor(), priceLists, currency) :
				PriceValidInTranslator.createFormula(orderByVisitor.getFilterByVisitor(), theMoment, priceLists, currency),
			priceLists, currency, theMoment, queryPriceMode, null,
			false
		);
	}

	/**
	 * Creates a comparator for {@link PriceRecordContract} based on the provided order direction and query price mode.
	 *
	 * @param orderDirection the direction of ordering, must not be null
	 * @param queryPriceMode the mode to query price, must not be null
	 * @param referencePriceFormulas reference lookups in shallow filter-context order
	 * @return a comparator for comparing {@link PriceRecordContract} objects based on price, never null
	 */
	@Nonnull
	private static Comparator<PriceRecordContract> createPriceComparator(
		@Nonnull OrderDirection orderDirection,
		@Nonnull QueryPriceMode queryPriceMode,
		@Nonnull Formula[] referencePriceFormulas
	) {
		final IntComparator priceComparator = orderDirection == OrderDirection.ASC ?
			Integer::compare : (o1, o2) -> Integer.compare(o2, o1);
		final ToIntFunction<PriceRecordContract> priceExtractor = queryPriceMode == QueryPriceMode.WITH_TAX ?
			PriceRecordContract::priceWithTax : PriceRecordContract::priceWithoutTax;
		return new DiscountIndexComparator(priceComparator, priceExtractor, referencePriceFormulas);
	}

	/**
	 * Creates sorters that order by the indexed discount. When arm admission is proven, the selling record's
	 * source determines the reference context. The mixed-arm prefetch sorter reads the reference from the body.
	 *
	 * @param priceDiscount direction and reference lists of the discount ordering
	 * @param orderByVisitor the query's price mode, filter tree and ordered scopes
	 * @return the sorters that apply the discount ordering to the selected scopes
	 */
	@Nonnull
	@Override
	public Stream<Sorter> createSorter(@Nonnull PriceDiscount priceDiscount, @Nonnull OrderByVisitor orderByVisitor) {
		if (orderByVisitor.isEntityTypeKnown()) {
			final EntitySchemaContract schema = orderByVisitor.getSchema();
			Assert.isTrue(
				schema.isWithPrice(),
				() -> new EntityHasNoPricesException(schema.getName())
			);
		}

		final String[] priceLists = priceDiscount.getInPriceLists();
		final QueryPriceMode queryPriceMode = orderByVisitor.getQueryPriceMode();

		// are filtered prices used in the filtering?
		final PriceSortingSources priceSources = new PriceSortingSources(
			orderByVisitor.getFilteringFormula(), orderByVisitor.getFilterByVisitor().hasNegatedPriceConstraint()
		);
		final PriceFilteringEnvelopeContainer firstEnvelope = priceSources.getFirstEnvelope();
		if (firstEnvelope == null) {
			// without a price filter there is no price for sale and so no discount to sort by on either route - the
			// prefetched entities carry no price context either, so no prefetch comparator is registered and no price
			// is prefetched; outside a segment every entity of the ordered scopes keeps its ascending primary key
			// order, a segment takes none of them
			return orderByVisitor.isWithinSegment() ?
				Stream.empty() : Stream.of(orderByVisitor.restrictToOrderedScopes(NoSorter.INSTANCE));
		}

		// if prefetch happens we need to prefetch prices so that the entity comparator can work
		orderByVisitor.addRequirementToPrefetch(PriceContent.respectingFilter());

		final Formula[] referencePriceFormulas = new Formula[priceSources.getEnvelopeCount()];
		if (referencePriceFormulas.length == 1) {
			referencePriceFormulas[0] =
				createReferencePriceFormula(orderByVisitor, firstEnvelope, priceLists, queryPriceMode);
		} else {
			int index = 0;
			for (final PriceFilteringEnvelopeContainer envelope : priceSources.getEnvelopes()) {
				referencePriceFormulas[index++] =
					createReferencePriceFormula(orderByVisitor, envelope, priceLists, queryPriceMode);
			}
		}
		final FilteredPricesSorter indexSorter = new FilteredPricesSorter(
			createPriceComparator(priceDiscount.getOrder(), queryPriceMode, referencePriceFormulas),
			priceSources
		);

		final Bitmap orderedScopeRecords =
			orderByVisitor.getRecordsOfNarrowedScopes(orderByVisitor.isScopedFetchedReferenceOrdering());
		final EntityPriceDiscountEntityComparator entityComparator = new EntityPriceDiscountEntityComparator(
			queryPriceMode, priceDiscount.getOrder(), priceLists,
			orderByVisitor.getPrefetchedPriceRecordCheck(priceSources),
			orderByVisitor.isWithinSegment() || orderedScopeRecords != null
		);

		// With the full price context, the prefetch sorter passes missing discounts to the next order constraint.
		final Sorter recordSorter = (sortingContext, result, skippedRecordsConsumer) -> {
			final QueryExecutionContext context = sortingContext.queryContext();
			final EvitaRequest request = context.getEvitaRequest();
			return context.getPrefetchedEntities() != null
				&& request.getRequiresCurrency() != null && request.isRequiresPriceLists() ?
				sortingContext : indexSorter.sortAndSlice(sortingContext, result, skippedRecordsConsumer);
		};
		final Sorter prefetchSorter = new PrefetchedRecordsSorter(entityComparator);
		if (orderByVisitor.isEntityTypeKnown() && priceSources.supportsPrefetchArmOrdering()) {
			final PriceFilteringEnvelopeContainer[] envelopes =
				priceSources.getEnvelopes().toArray(PriceFilteringEnvelopeContainer[]::new);
			// Capture the same indexes the reference formulas use, including any reduced indexes.
			final EntityIndex[] referenceIndexes = orderByVisitor.getFilterByVisitor().getEntityIndexStream()
				.filter(index -> index instanceof GlobalEntityIndex || index instanceof AbstractReducedEntityIndex)
				.toArray(EntityIndex[]::new);
			final OrderDirection direction = priceDiscount.getOrder();
			final Sorter dispatcher = indexSorter.withPrefetchArmOrdering(
				prefetchSorter, recordSorter,
				(context, sellingPrices, sourceByEntity) -> preparePrefetchedDiscounts(
					context, sellingPrices, sourceByEntity, envelopes, referenceIndexes,
					entityComparator.referencePriority, direction
				)
			);
			return Stream.of(
				orderedScopeRecords == null ? dispatcher : new ScopedSorter(orderedScopeRecords, dispatcher)
			);
		}
		return orderedScopeRecords == null ?
			Stream.of(prefetchSorter, recordSorter) :
			Stream.of(
				new ScopedSorter(orderedScopeRecords, prefetchSorter),
				new ScopedSorter(orderedScopeRecords, recordSorter)
			);
	}

	/**
	 * Classifies each compacted winner using its own prefetched prices and admitting envelope. The whole
	 * invocation falls back before slicing if a body, provenance, reference coverage or representative is unproven.
	 *
	 * @param context execution context with the prefetched bodies
	 * @param sellingPrices compacted selling records in ascending entity-key order
	 * @param sourceByEntity winning envelope position for every priced key
	 * @param envelopes selling contexts in source-position order
	 * @param referenceIndexes indexes used by the legacy reference formulas
	 * @param referencePriority rank of each requested reference list
	 * @param direction direction of the discount ordering
	 * @return the prepared comparator, or null to use the old chain
	 */
	@Nullable
	private static Comparator<PriceRecordContract> preparePrefetchedDiscounts(
		@Nonnull QueryExecutionContext context,
		@Nonnull PriceRecordContract[] sellingPrices,
		@Nonnull IntIntMap sourceByEntity,
		@Nonnull PriceFilteringEnvelopeContainer[] envelopes,
		@Nonnull EntityIndex[] referenceIndexes,
		@Nonnull Map<String, Integer> referencePriority,
		@Nonnull OrderDirection direction
	) {
		final PrefetchedDiscountComparator comparator = new PrefetchedDiscountComparator(direction);
		final QueryPriceMode mode = context.getQueryPriceMode();
		final String entityType = context.getQueryContext().getEntityType();
		final ReferencePriceSelector selector = new ReferencePriceSelector(referencePriority);
		for (final PriceRecordContract selling : sellingPrices) {
			final int key = selling.entityPrimaryKey();
			// Zero is a valid source position, so an absent key must be distinguishable from it.
			final int position = sourceByEntity.getOrDefault(key, -1);
			if (position < 0 || position >= envelopes.length ||
				!(context.translateToEntity(key) instanceof ServerEntityDecorator entity) ||
				!entity.getType().equals(entityType) || !entity.pricesAvailable() ||
				!hasReferenceIndexCoverage(entity, referenceIndexes)) {
				return null;
			}
			final PriceInnerRecordHandling handling = entity.getPriceInnerRecordHandling();
			final PriceFilteringEnvelopeContainer envelope = envelopes[position];
			final Currency currency = envelope.getCurrency();
			final CumulatedVirtualPriceRecord bundle =
				selling instanceof CumulatedVirtualPriceRecord cumulated ? cumulated : null;
			if (currency == null || handling == PriceInnerRecordHandling.UNKNOWN ||
				(handling == PriceInnerRecordHandling.SUM) != (bundle != null) ||
				(bundle != null && bundle.innerRecordPrices().isEmpty())) {
				return null;
			}
			final long discount = selector.discount(
				entity, selling, bundle, handling, currency, envelope.getValidIn(), mode
			);
			if (discount == ReferencePriceSelector.AMBIGUOUS_REFERENCE) {
				return null;
			}
			if (discount == ReferencePriceSelector.MISSING_REFERENCE) {
				comparator.missing.add(key);
			} else {
				comparator.discounts.put(key, (int) discount);
			}
		}
		return comparator;
	}

	/**
	 * Proves that the body and reference indexes describe the same indexed prices. A member of a reduced
	 * index carries the same indexed quotes as in the global index for its scope in this snapshot.
	 *
	 * @param entity prefetched entity whose references are needed
	 * @param referenceIndexes indexes used by the reference formulas
	 * @return whether the entity belongs to a price-indexed scope and to one of those indexes
	 */
	private static boolean hasReferenceIndexCoverage(
		@Nonnull ServerEntityDecorator entity, @Nonnull EntityIndex[] referenceIndexes
	) {
		final Scope scope = entity.getScope();
		if (entity.getSchema().isPriceIndexedInScope(scope)) {
			final int primaryKey = entity.getPrimaryKeyOrThrowException();
			for (final EntityIndex index : referenceIndexes) {
				if (index.getIndexKey().scope() == scope && index.isPrimaryKeyKnown(primaryKey)) {
					return true;
				}
			}
		}
		return false;
	}

	/** Invocation-local indexed discounts. Missing references are classified even for a singleton. */
	@RequiredArgsConstructor
	private static final class PrefetchedDiscountComparator
		implements Comparator<PriceRecordContract>, NonSortedRecordsProvider {
		@Nonnull private final OrderDirection direction;
		private final IntIntMap discounts = new IntIntHashMap(128);
		private final BaseBitmap missing = new BaseBitmap();

		/**
		 * @param first first compacted selling record
		 * @param second second compacted selling record
		 * @return discount comparison in the requested direction, with missing discounts last
		 */
		@Override
		public int compare(@Nonnull PriceRecordContract first, @Nonnull PriceRecordContract second) {
			final int firstKey = first.entityPrimaryKey();
			final int secondKey = second.entityPrimaryKey();
			final boolean firstMissing = this.missing.contains(firstKey);
			final boolean secondMissing = this.missing.contains(secondKey);
			if (firstMissing || secondMissing) {
				return Boolean.compare(firstMissing, secondMissing);
			}
			final int firstDiscount = this.discounts.get(firstKey);
			final int secondDiscount = this.discounts.get(secondKey);
			return this.direction == OrderDirection.ASC ?
				Integer.compare(firstDiscount, secondDiscount) : Integer.compare(secondDiscount, firstDiscount);
		}

		/**
		 * @return priced keys without an eligible reference, or null when every priced key has one
		 */
		@Nullable
		@Override
		public Bitmap getNonSortedRecords() {
			return this.missing.isEmpty() ? null : this.missing;
		}
	}

	/**
	 * Scans stored quotes once per selling record. It mirrors the `PricesContract` indexed candidate rules
	 * for list priority, currency, inclusive validity and normalized inner records without reselecting the
	 * selling price. The same scratch groups are reused across entities, bounded by the largest winning bundle.
	 */
	@RequiredArgsConstructor
	private static final class ReferencePriceSelector {
		/** Markers outside the range of an indexed discount. */
		private static final long MISSING_REFERENCE = Long.MIN_VALUE;
		private static final long AMBIGUOUS_REFERENCE = Long.MIN_VALUE + 1;

		@Nonnull private final Map<String, Integer> referencePriority;
		private final ReferenceGroup singleGroup = new ReferenceGroup();
		private final IntIntMap groupByInnerRecord = new IntIntHashMap();
		private final List<ReferenceGroup> componentGroups = new ArrayList<>();

		/**
		 * Uses the winning selling record as the only selling anchor. For a bundle, any component without a
		 * reference retains its indexed selling amount, and at least one component must have a reference.
		 *
		 * @param entity prefetched entity carrying all stored prices on its delegate
		 * @param selling compacted selling record
		 * @param bundle the bundle's winning components, or null for a single price
		 * @param handling inner-record handling of the entity
		 * @param currency currency of the admitting selling context
		 * @param moment validity of that context, or null to ignore validity
		 * @param mode the query price mode
		 * @return the discount, missing reference marker or ambiguous reference marker
		 */
		private long discount(
			@Nonnull ServerEntityDecorator entity,
			@Nonnull PriceRecordContract selling,
			@Nullable CumulatedVirtualPriceRecord bundle,
			@Nonnull PriceInnerRecordHandling handling,
			@Nonnull Currency currency,
			@Nullable OffsetDateTime moment,
			@Nonnull QueryPriceMode mode
		) {
			final int indexedPlaces = entity.getSchema().getIndexedPricePlaces();
			int groupCount = 0;
			if (bundle == null) {
				this.singleGroup.reset(0);
			} else {
				this.groupByInnerRecord.clear();
				for (final IntObjectCursor<PriceRecordContract> component : bundle.innerRecordPrices()) {
					if (groupCount == this.componentGroups.size()) {
						this.componentGroups.add(new ReferenceGroup());
					}
					this.groupByInnerRecord.put(component.key, groupCount);
					this.componentGroups.get(groupCount++).reset(PricePredicate.toIndexedPrice(component.value, mode));
				}
			}
			for (final PriceContract quote : entity.getDelegate().getPrices()) {
				if (!quote.exists() || !quote.indexed() || !currency.equals(quote.currency())) {
					continue;
				}
				final Integer rank = this.referencePriority.get(quote.priceList());
				final DateTimeRange validity = quote.validity();
				if (rank == null || (moment != null && validity != null && !validity.isValidFor(moment))) {
					continue;
				}
				final int innerId = normalizedInnerRecordId(quote);
				if (bundle != null) {
					final int groupIndex = this.groupByInnerRecord.getOrDefault(innerId, -1);
					if (groupIndex >= 0) {
						this.componentGroups.get(groupIndex).consider(quote, rank, indexedPlaces);
					}
				} else if (handling == PriceInnerRecordHandling.NONE || innerId == selling.innerRecordId()) {
					this.singleGroup.consider(quote, rank, indexedPlaces);
				}
			}

			// Judge ambiguity only after establishing the winning list for each relevant group. The legacy dated
			// lookup can select a different duplicate based on encounter or array order, so decline the whole sort.
			int referenceAmount = 0;
			boolean hasReference = false;
			for (int i = 0; i < Math.max(1, groupCount); i++) {
				final ReferenceGroup group = bundle == null ? this.singleGroup : this.componentGroups.get(i);
				if (group.quote == null) {
					referenceAmount += group.sellingAmount;
				} else if (moment != null && group.count > 1) {
					return AMBIGUOUS_REFERENCE;
				} else {
					referenceAmount += PricePredicate.toIndexedPrice(group.quote, indexedPlaces, mode);
					hasReference = true;
				}
			}
			return hasReference ?
				calculateDiscount(PricePredicate.toIndexedPrice(selling, mode), referenceAmount) : MISSING_REFERENCE;
		}

		/**
		 * @param quote stored price whose inner record group is needed
		 * @return the inner record ID, with absent IDs using the index's key zero
		 */
		private static int normalizedInnerRecordId(@Nonnull PriceContract quote) {
			final Integer innerId = quote.innerRecordId();
			return innerId == null ? 0 : innerId;
		}
	}

	/** The earliest eligible reference list and its representative for one inner record or a plain entity. */
	private static final class ReferenceGroup {
		@Nullable private PriceContract quote;
		private int sellingAmount;
		private int rank;
		private int count;
		private int indexedNet;

		/**
		 * Clears the group for another entity and stores the indexed fill amount for an unmatched component.
		 *
		 * @param sellingAmount indexed selling amount of the component, or zero for a non-bundle group
		 */
		private void reset(int sellingAmount) {
			this.quote = null;
			this.sellingAmount = sellingAmount;
			this.rank = Integer.MAX_VALUE;
			this.count = 0;
		}

		/**
		 * Updates the winning list and tracks whether it has multiple eligible quotes. Within that list
		 * the indexed net amount and the shared price-ID tie-break mirror the undated holder selection.
		 *
		 * @param candidate eligible stored quote
		 * @param candidateRank rank of the quote's reference list
		 * @param indexedPlaces schema's indexed precision
		 */
		private void consider(@Nonnull PriceContract candidate, int candidateRank, int indexedPlaces) {
			if (candidateRank > this.rank) {
				return;
			}
			final int net = PricePredicate.toIndexedPrice(candidate, indexedPlaces, QueryPriceMode.WITHOUT_TAX);
			final PriceContract current = this.quote;
			if (current == null || candidateRank < this.rank) {
				this.rank = candidateRank;
				this.count = 1;
			} else {
				this.count = 2;
				if (net > this.indexedNet || (net == this.indexedNet &&
					!PricesContract.isBetterByPriceIdThenInnerRecordId(
						candidate.priceId(), ReferencePriceSelector.normalizedInnerRecordId(candidate),
						current.priceId(), ReferencePriceSelector.normalizedInnerRecordId(current)
					))) {
					return;
				}
			}
			this.quote = candidate;
			this.indexedNet = net;
		}
	}

	/**
	 * Sorts prefetched entities using their indexed reference and selling amounts. Entities without a reference
	 * are passed to the next ordering constraint.
	 */
	private static class EntityPriceDiscountEntityComparator implements EntityComparator {
		/**
		 * Marker of an entity whose discount cannot be computed; no real discount is negative.
		 */
		private static final int MISSING_DISCOUNT = -1;

		/**
		 * Price mode selecting the with-tax or without-tax amounts the discount is computed from.
		 */
		private final QueryPriceMode queryPriceMode;
		/**
		 * Direction of the ordering.
		 */
		private final OrderDirection direction;
		/**
		 * Reference price lists mapped to their priority.
		 */
		private final Map<String, Integer> referencePriority;
		/**
		 * Membership check for a selling record emitted by the price filter, or `null` when every entity qualifies.
		 */
		@Nullable private final Predicate<EntityContract> hasPriceRecord;
		/**
		 * Whether a lone entity of a segment or narrowed scope must still prove it has a discount.
		 */
		private final boolean requiresDiscountForSingleton;
		/**
		 * Indexed discounts by entity primary key, reset for each selection.
		 */
		private final IntIntMap memoizedDiscounts = new IntIntHashMap(64);
		/**
		 * Entities found to have no discount, or `null` when none was found yet in this selection.
		 */
		@Nullable private CompositeObjectArray<EntityContract> nonSortedEntities;
		/**
		 * Whether the current selection holds a single entity that must be checked for a discount.
		 */
		private boolean checkSingletonDiscount;

		/**
		 * Creates a comparator that resolves reference prices from the given price lists.
		 *
		 * @param queryPriceMode selects the with-tax or without-tax amounts the discount is computed from
		 * @param direction direction of the discount ordering
		 * @param referencePriceLists price lists in priority order
		 * @param hasPriceRecord check for a selling record emitted by the price filter
		 * @param requiresDiscountForSingleton whether a lone entity can fall out of its segment or ordered scope
		 */
		private EntityPriceDiscountEntityComparator(
			@Nonnull QueryPriceMode queryPriceMode,
			@Nonnull OrderDirection direction,
			@Nonnull String[] referencePriceLists,
			@Nullable Predicate<EntityContract> hasPriceRecord,
			boolean requiresDiscountForSingleton
		) {
			this.queryPriceMode = queryPriceMode;
			this.direction = direction;
			this.referencePriority = PricesContract.getPriceListPriorityIndex(referencePriceLists);
			this.hasPriceRecord = hasPriceRecord;
			this.requiresDiscountForSingleton = requiresDiscountForSingleton;
		}

		/**
		 * Resets the memoized amounts and checks whether a segment or scope must classify a singleton.
		 *
		 * @param selectedRecordIds candidate records of the current sort
		 * @param context execution invoking the comparator
		 */
		@Override
		public void prepareForSelection(
			@Nonnull Bitmap selectedRecordIds, @Nonnull QueryExecutionContext context
		) {
			if (!this.memoizedDiscounts.isEmpty()) {
				this.memoizedDiscounts.clear();
			}
			this.nonSortedEntities = null;
			this.checkSingletonDiscount = this.requiresDiscountForSingleton && selectedRecordIds.size() == 1;
		}

		/**
		 * Accepts every entity, except that a lone entity in a segment or narrowed scope must have a discount to
		 * belong in that part of the ordering.
		 *
		 * @param entity the entity to classify
		 * @return whether to include the entity in the sortable collection
		 */
		@Override
		public boolean canSort(@Nonnull EntityContract entity) {
			return !this.checkSingletonDiscount || computeDiscount(entity) != MISSING_DISCOUNT;
		}

		/**
		 * Returns the entity's discount, computing and memoizing it on first use and noting entities without one.
		 *
		 * @param entity the entity whose discount is needed
		 * @return indexed discount, or the missing discount marker
		 */
		private int getDiscount(@Nonnull EntityContract entity) {
			final int primaryKey = entity.getPrimaryKeyOrThrowException();
			final int memoizedIndex = this.memoizedDiscounts.indexOf(primaryKey);
			if (memoizedIndex >= 0) {
				return this.memoizedDiscounts.indexGet(memoizedIndex);
			}
			final int discount = computeDiscount(entity);
			this.memoizedDiscounts.indexInsert(memoizedIndex, primaryKey, discount);
			if (discount == MISSING_DISCOUNT) {
				if (this.nonSortedEntities == null) {
					this.nonSortedEntities = new CompositeObjectArray<>(EntityContract.class);
				}
				this.nonSortedEntities.add(entity);
			}
			return discount;
		}

		/**
		 * Resolves the discount against the reference lists for the entity's inner-record strategy.
		 *
		 * @param prefetchedEntity the prefetched entity whose discount is needed, always a
		 *                         {@link ServerEntityDecorator}
		 * @return indexed discount, or the missing discount marker
		 */
		private int computeDiscount(@Nonnull EntityContract prefetchedEntity) {
			if (this.hasPriceRecord != null && !this.hasPriceRecord.test(prefetchedEntity)) {
				return MISSING_DISCOUNT;
			}
			final ServerEntityDecorator entity = (ServerEntityDecorator) prefetchedEntity;
			final PriceInnerRecordHandling handling = entity.getPriceInnerRecordHandling();
			if (handling == PriceInnerRecordHandling.SUM) {
				return computeSumDiscount(entity);
			}
			final PriceForSaleComputationResult selection = entity.getIndexedPriceForSale(null).orElse(null);
			if (selection == null) {
				return MISSING_DISCOUNT;
			}
			final PriceContract sellingPrice = selection.priceForSale();
			final PriceForSaleContext context =
				entity.getPriceForSaleContext().orElseThrow(ContextMissingException::new);
			final int indexedPricePlaces = entity.getSchema().getIndexedPricePlaces();
			final Collection<PriceContract> storedPrices = entity.getDelegate().getPrices();
			final PriceContract reference = PricesContract.getIndexedReferencePrice(
				sellingPrice, storedPrices, handling,
				context.currency().orElseThrow(ContextMissingException::new), context.atTheMoment().orElse(null),
				this.referencePriority, indexedPricePlaces
			);
			if (reference == null) {
				return MISSING_DISCOUNT;
			}
			final PriceRecordContract sellingRecord = FilteredPricesSorter.getPrefetchedSellingPriceRecord(entity);
			final int sellingAmount = sellingRecord == null ?
				PricePredicate.toIndexedPrice(sellingPrice, indexedPricePlaces, this.queryPriceMode) :
				PricePredicate.toIndexedPrice(sellingRecord, this.queryPriceMode);
			final int referenceAmount = reference == sellingPrice ? sellingAmount :
				PricePredicate.toIndexedPrice(reference, indexedPricePlaces, this.queryPriceMode);
			return calculateDiscount(sellingAmount, referenceAmount);
		}

		/**
		 * Selects index-equivalent selling and reference components in one pass through the bundle's stored prices.
		 *
		 * @param entity the bundle to sort
		 * @return indexed discount, or the missing discount marker
		 */
		private int computeSumDiscount(@Nonnull ServerEntityDecorator entity) {
			final PriceForSaleContext context = entity.getPriceForSaleContext().orElse(null);
			if (context == null) {
				return MISSING_DISCOUNT;
			}
			final int indexedPricePlaces = entity.getSchema().getIndexedPricePlaces();
			// The decorator can hide fetched prices, such as reference price lists outside the request's lists;
			// the delegate holds all of them.
			final Collection<PriceContract> storedPrices = entity.getDelegate().getPrices();
			final SumPriceForDiscount prices = PricesContract.computeSumPriceForDiscount(
				storedPrices, context.currency().orElseThrow(ContextMissingException::new),
				context.atTheMoment().orElse(null),
				context.priceListPriority().orElseThrow(ContextMissingException::new),
				this.referencePriority, this.queryPriceMode, indexedPricePlaces
			);
			if (prices == null) {
				return MISSING_DISCOUNT;
			}
			final PriceRecordContract sellingRecord = FilteredPricesSorter.getPrefetchedSellingPriceRecord(entity);
			final Map<Integer, PriceContract> sellingComponents = prices.sellingComponents();
			final int sellingAmount = sellingRecord == null ?
				PricePredicate.toIndexedPrice(sellingComponents.values(), indexedPricePlaces, this.queryPriceMode) :
				PricePredicate.toIndexedPrice(sellingRecord, this.queryPriceMode);
			int referenceAmount = 0;
			for (final PriceContract reference : prices.referenceComponents()) {
				final PriceRecordContract indexedReference;
				if (sellingRecord instanceof CumulatedVirtualPriceRecord bundle) {
					final Integer innerRecordId = reference.innerRecordId();
					final Integer innerKey = innerRecordId == null ? INNER_RECORD_KEY_WITHOUT_ID : innerRecordId;
					indexedReference = sellingComponents.get(innerKey) == reference ?
						bundle.innerRecordPrices().get(innerKey.intValue()) : null;
				} else {
					indexedReference = null;
				}
				referenceAmount += indexedReference == null ?
					PricePredicate.toIndexedPrice(reference, indexedPricePlaces, this.queryPriceMode) :
					PricePredicate.toIndexedPrice(indexedReference, this.queryPriceMode);
			}
			return calculateDiscount(sellingAmount, referenceAmount);
		}

		/**
		 * @return the entities that comparisons found to have no discount
		 */
		@Nonnull
		@Override
		public Iterable<EntityContract> getNonSortedEntities() {
			return this.nonSortedEntities == null ? List.of() : this.nonSortedEntities;
		}

		/**
		 * @param first first entity to compare
		 * @param second second entity to compare
		 * @return ordering by indexed discount, with missing discounts last
		 */
		@Override
		public int compare(@Nonnull EntityContract first, @Nonnull EntityContract second) {
			final int firstDiscount = getDiscount(first);
			final int secondDiscount = getDiscount(second);
			if (firstDiscount == MISSING_DISCOUNT || secondDiscount == MISSING_DISCOUNT) {
				return Boolean.compare(firstDiscount == MISSING_DISCOUNT, secondDiscount == MISSING_DISCOUNT);
			}
			return this.direction == OrderDirection.ASC ?
				Integer.compare(firstDiscount, secondDiscount) : Integer.compare(secondDiscount, firstDiscount);
		}
	}

	/**
	 * Comparator for entities based on their discounted price. The discounted price is calculated
	 * using a provided function to extract the price and a comparator to compare the extracted prices.
	 * The class supports memoization for performance optimization.
	 *
	 * This comparator is used for calculate the discount based on simplified information stored in the memory indexes.
	 */
	private static class DiscountIndexComparator
		implements Comparator<PriceRecordContract>,
		PriceRecordsLookupResultAware,
		NonSortedRecordsProvider,
		Serializable {
		@Serial private static final long serialVersionUID = 3931269515511851166L;
		/**
		 * Constant representing that the discount cannot be calculated.
		 */
		private static final int DISCOUNT_CANNOT_BE_CALCULATED = -1;
		/**
		 * Constant representing that the discount is zero. We cannot use the zero value as a constant because
		 * it is a default value for `int` type - i.e. for not yet calculated discounts.
		 */
		private static final int ZERO_DISCOUNT = -2;
		/**
		 * The formulas for calculating the reference price for entities.
		 */
		@Nonnull private final Formula[] referencePriceFormulas;
		/**
		 * The function to extract the price from the price record (sometimes the price with tax is used, sometimes
		 * the price without tax is used).
		 */
		@Nonnull private final ToIntFunction<PriceRecordContract> priceExtractor;
		/**
		 * The comparator to compare the prices (ASC/DESC).
		 */
		@Nonnull private final IntComparator priceComparator;
		/**
		 * Memoized discounts for the price records.
		 */
		private final IntIntMap memoizedDiscounts = new IntIntHashMap(128);
		/**
		 * Contains result of the matching algorithm that pairs {@link PriceRecord} of reference prices to entity
		 * primary keys visible in formula result.
		 */
		private PriceRecordContract[] referencePriceRecords;
		/**
		 * Contains array of entity primary keys for which no reference {@link PriceRecord} was found.
		 */
		@Nullable private Bitmap nonSortedEntities;

		/**
		 * Creates the comparator over the index records of the selling and reference prices.
		 *
		 * @param priceComparator compares two discounts in the requested direction
		 * @param priceExtractor reads the with-tax or without-tax amount from an indexed price record
		 * @param referencePriceFormulas reference lookups in selling-context order
		 */
		public DiscountIndexComparator(
			@Nonnull IntComparator priceComparator,
			@Nonnull ToIntFunction<PriceRecordContract> priceExtractor,
			@Nonnull Formula[] referencePriceFormulas
		) {
			this.priceComparator = priceComparator;
			this.priceExtractor = priceExtractor;
			this.referencePriceFormulas = referencePriceFormulas;
		}

		/**
		 * Resolves reference records in the context that supplied each selected selling record.
		 *
		 * @param queryContext the execution context for reference price collection
		 * @param filteredEntityPrimaryKeys the keys passed to the selling-price collector
		 * @param priceRecordsLookupResult the selling records, one per entity, in entity-key order
		 * @param sourceByEntity the position of the reference context that supplied each entity's selling record, or
		 *                       null to search the reference contexts in filter order
		 */
		@Override
		public void setPriceRecordsLookupResult(
			@Nonnull QueryExecutionContext queryContext,
			@Nonnull PersistentRoaringBitmap filteredEntityPrimaryKeys,
			@Nonnull FilteredPriceRecordsLookupResult priceRecordsLookupResult,
			@Nullable IntIntMap sourceByEntity
		) {
			final PriceRecordContract[] sellingPrices = priceRecordsLookupResult.getPriceRecords();
			if (sourceByEntity == null) {
				final Collection<FilteredPriceRecordAccessor> accessors;
				if (this.referencePriceFormulas.length == 1) {
					accessors = referenceAccessors(this.referencePriceFormulas[0], sellingPrices);
				} else {
					accessors = new ArrayList<>();
					for (final Formula formula : this.referencePriceFormulas) {
						accessors.addAll(referenceAccessors(formula, sellingPrices));
					}
				}
				final FilteredPriceRecordsLookupResult reference =
					new FilteredPriceRecordsCollector(filteredEntityPrimaryKeys, accessors, queryContext).getResult();
				this.referencePriceRecords = reference.getPriceRecords();
				this.nonSortedEntities = reference.getNotFoundEntities();
			} else {
				collectReferencesBySource(sellingPrices, sourceByEntity, queryContext);
			}
		}

		/**
		 * Groups the selected selling keys by the reference context of their selling record before resolving
		 * references for those keys.
		 *
		 * @param sellingPrices the selected records in entity-key order
		 * @param sourceByEntity the position of the reference context that supplied each entity's selling record
		 * @param queryContext the execution context for reference price collection
		 */
		private void collectReferencesBySource(
			@Nonnull PriceRecordContract[] sellingPrices,
			@Nonnull IntIntMap sourceByEntity,
			@Nonnull QueryExecutionContext queryContext
		) {
			final PersistentRoaringBitmap[] keysBySource =
				new PersistentRoaringBitmap[this.referencePriceFormulas.length];
			for (final PriceRecordContract sellingPrice : sellingPrices) {
				final int entityPk = sellingPrice.entityPrimaryKey();
				final int sourceIndex = sourceByEntity.get(entityPk);
				if (keysBySource[sourceIndex] == null) {
					keysBySource[sourceIndex] = new PersistentRoaringBitmap();
				}
				keysBySource[sourceIndex].add(entityPk);
			}

			final CompositeObjectArray<PriceRecordContract> records =
				new CompositeObjectArray<>(PriceRecordContract.class, false);
			final PersistentRoaringBitmap missing = new PersistentRoaringBitmap();
			for (int i = 0; i < keysBySource.length; i++) {
				final PersistentRoaringBitmap keys = keysBySource[i];
				if (keys != null) {
					final FilteredPriceRecordsLookupResult reference = new FilteredPriceRecordsCollector(
						keys, referenceAccessors(this.referencePriceFormulas[i], sellingPrices), queryContext
					).getResult();
					records.addAll(reference.getPriceRecords());
					final Bitmap notFound = reference.getNotFoundEntities();
					if (notFound != null) {
						missing.or(RoaringBitmapBackedBitmap.getRoaringBitmap(notFound));
					}
				}
			}
			this.referencePriceRecords = records.toArray();
			Arrays.sort(this.referencePriceRecords, FilteredPriceRecords.ENTITY_PK_COMPARATOR);
			this.nonSortedEntities = missing.isEmpty() ? null : new BaseBitmap(missing);
		}

		/**
		 * Prepares the reference lookup. Reference termination matches inner records against the selected
		 * selling record of each entity.
		 *
		 * @param formula reference formula built for a selling context
		 * @param sellingPrices selected records in entity-key order for inner-record matching
		 * @return reference accessors in first-match order within this context
		 */
		@Nonnull
		private Collection<FilteredPriceRecordAccessor> referenceAccessors(
			@Nonnull Formula formula,
			@Nonnull PriceRecordContract[] sellingPrices
		) {
			// the terminations get a predicate factory rather than one predicate, because the predicate advances a
			// cursor over the selling prices and every clone of a termination must start from the beginning; the
			// factories capture the records from this lookup for all of its clones
			final ToIntFunction<PriceRecordContract> priceExtractor = this.priceExtractor;
			final Formula referenceWithMatchingInnerRecords = Objects.requireNonNull(FormulaCloner.clone(
				formula,
				child -> {
					if (child instanceof SumPriceTerminationFormula sum) {
						return sum.withIndividualPricePredicateFactory(
							() -> new InnerRecordInSellingPricesMatchingPredicate(sellingPrices, priceExtractor)
						);
					} else if (child instanceof LowestPriceTerminationFormula lowest) {
						return lowest.withIndividualPricePredicateFactory(
							() -> new InnerRecordInSellingPricesMatchingPredicate(sellingPrices, priceExtractor)
						);
					}
					return child;
				}
			));
			return FormulaFinder.find(
				referenceWithMatchingInnerRecords, FilteredPriceRecordAccessor.class, LookUp.SHALLOW
			);
		}

		@Override
		public int compare(PriceRecordContract o1, PriceRecordContract o2) {
			final int priceDiscount1 = getDiscountFor(o1);
			final int priceDiscount2 = getDiscountFor(o2);
			if (DISCOUNT_CANNOT_BE_CALCULATED == priceDiscount1 && DISCOUNT_CANNOT_BE_CALCULATED == priceDiscount2) {
				return Integer.compare(o1.entityPrimaryKey(), o2.entityPrimaryKey());
			} else if (DISCOUNT_CANNOT_BE_CALCULATED == priceDiscount1) {
				return 1;
			} else if (DISCOUNT_CANNOT_BE_CALCULATED == priceDiscount2) {
				return -1;
			} else {
				return this.priceComparator.compare(priceDiscount1, priceDiscount2);
			}
		}

		@Nullable
		@Override
		public Bitmap getNonSortedRecords() {
			return this.nonSortedEntities;
		}

		/**
		 * Calculates the discount of the entity the passed record belongs to. The sorter passes one selling record per
		 * entity, so the record's own amount is the selling price, while the reference record is looked up by the
		 * entity's primary key. The result is memoized per entity.
		 *
		 * @param priceRecord the selling record of the entity
		 * @return the indexed discount, or the missing discount marker when no reference record exists
		 */
		private int getDiscountFor(@Nonnull PriceRecordContract priceRecord) {
			final int discount = this.memoizedDiscounts.get(priceRecord.entityPrimaryKey());
			if (discount != 0) {
				return discount == ZERO_DISCOUNT ? 0 : discount;
			} else {
				final int referencePriceIndex = ArrayUtils.binarySearch(
					this.referencePriceRecords,
					priceRecord,
					(p1, p2) -> Integer.compare(p1.entityPrimaryKey(), p2.entityPrimaryKey())
				);
				if (referencePriceIndex < 0) {
					this.memoizedDiscounts.put(priceRecord.entityPrimaryKey(), DISCOUNT_CANNOT_BE_CALCULATED);
					return DISCOUNT_CANNOT_BE_CALCULATED;
				} else {
					final int sellingPrice = this.priceExtractor.applyAsInt(priceRecord);
					final int referencePrice = this.priceExtractor.applyAsInt(this.referencePriceRecords[referencePriceIndex]);
					final int theDiscount = calculateDiscount(sellingPrice, referencePrice);
					this.memoizedDiscounts.put(priceRecord.entityPrimaryKey(), theDiscount == 0 ? ZERO_DISCOUNT : theDiscount);
					return theDiscount;
				}
			}
		}

		/**
		 * This predicate is used to filter out the prices that do not relate to the selling price of the entity during
		 * calculation of the reference price. When discount is calculated we always want to calculate the discount as
		 * the difference between the selling price and the reference price of the very same product. This gets complicated
		 * with {@link PriceInnerRecordHandling#LOWEST_PRICE} and {@link PriceInnerRecordHandling#SUM} where the selling
		 * price refers to only one inner product or is a virtual sum of multiple products.
		 *
		 * This predicate uses optimized way for searching the selling price records. It builds on the fact that the
		 * selling price records are sorted by entity primary key and that the examined records come in ascending order
		 * of their entity primary key too. The records of a single entity may come in any order - all of them are
		 * compared with the very same selling price record, so the iteration order of the per-entity hash map
		 * {@link SumPriceTerminationFormula} examines them in does not matter.
		 */
		private static class InnerRecordInSellingPricesMatchingPredicate implements SumPredicate<PriceRecordContract> {
			/**
			 * The array of selling price records.
			 */
			private final PriceRecordContract[] sellingPriceRecords;
			/**
			 * The function to extract the price from the price record (sometimes the price with tax is used, sometimes
			 * the price without tax is used).
			 */
			private final ToIntFunction<PriceRecordContract> priceExtractor;
			/**
			 * Precalculated length of the selling price records.
			 */
			private final int sellingPriceRecordsLength;
			/**
			 * The index of the last examined selling price record.
			 */
			private int lastIndex = 0;

			public InnerRecordInSellingPricesMatchingPredicate(
				@Nonnull PriceRecordContract[] sellingPriceRecords,
				@Nonnull ToIntFunction<PriceRecordContract> priceExtractor
			) {
				this.sellingPriceRecords = sellingPriceRecords;
				this.sellingPriceRecordsLength = sellingPriceRecords.length;
				this.priceExtractor = priceExtractor;
			}

			@Override
			public boolean test(PriceRecordContract examinedRecord) {
				// the last selling price record must be reachable too - it is compared with every record of its entity,
				// not only with the first one examined
				if (this.lastIndex < this.sellingPriceRecordsLength) {
					// use the last index to locate the selling price record for comparison
					PriceRecordContract priceRecord = this.sellingPriceRecords[this.lastIndex];
					// progress until we find the record with matching entity primary key or reach the end
					while (priceRecord.entityPrimaryKey() < examinedRecord.entityPrimaryKey() && this.lastIndex + 1 < this.sellingPriceRecordsLength) {
						priceRecord = this.sellingPriceRecords[++this.lastIndex];
					}
					// if we found the record with matching entity primary key, we can now compare the inner record ids
					if (priceRecord.entityPrimaryKey() == examinedRecord.entityPrimaryKey()) {
						return priceRecord.relatesTo(examinedRecord);
					}
				}
				// if we reached the end of the selling price records, we cannot find the matching record
				return false;
			}

			@Override
			public int getMissingComponentsPrice(@Nonnull IntCollection includedInnerRecordIds) {
				// use the last index to locate the selling price record for comparison
				final PriceRecordContract priceRecord = this.lastIndex < this.sellingPriceRecords.length ?
					this.sellingPriceRecords[this.lastIndex] : null;
				if (priceRecord instanceof CumulatedVirtualPriceRecord cumulatedPriceRecord) {
					final IntObjectMap<PriceRecordContract> sellingPrices = cumulatedPriceRecord.innerRecordPrices();
					int omittedPrice = 0;
					for (IntObjectCursor<PriceRecordContract> entry : sellingPrices) {
						if (!includedInnerRecordIds.contains(entry.key)) {
							omittedPrice += this.priceExtractor.applyAsInt(entry.value);
						}
					}
					return omittedPrice;
				} else {
					return 0;
				}
			}
		}
	}
}
