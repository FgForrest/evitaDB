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

package io.evitadb.core.query.sort.price;

import com.carrotsearch.hppc.IntIntHashMap;
import com.carrotsearch.hppc.IntIntMap;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.order.PriceNatural;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordsLookupResult;
import io.evitadb.core.query.algebra.price.termination.SumPriceTerminationFormula;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.price.model.priceRecord.PriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.utils.Assert;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/**
 * This sorter implementation executes sorting by price according to passed {@link PriceNatural} and {@link QueryPriceMode}.
 * Unfortunately there is no way how to use presorted datasets because the inner workings of the prices is too complicated
 * (there may be multiple prices for the same entity even in the same price list - for example with different time validity,
 * and correct price matters). The sorter also works with "virtual" prices that get created by {@link SumPriceTerminationFormula}
 * and contain accumulated price for all inner records. This is the second argument why pre-sorted prices are problematic
 * to be used.
 *
 * Sorter outputs set of entity ids sorted by price.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class FilteredPricesSorter implements Sorter {
	/**
	 * Comparator sorts {@link PriceRecord} by price with tax in ascending order.
	 */
	protected static final Comparator<PriceRecordContract> ASC_PRICE_WITH_TAX = Comparator.comparingInt(PriceRecordContract::priceWithTax);
	/**
	 * Comparator sorts {@link PriceRecord} by price without tax in ascending order.
	 */
	protected static final Comparator<PriceRecordContract> ASC_PRICE_WITHOUT_TAX = Comparator.comparingInt(PriceRecordContract::priceWithoutTax);
	/**
	 * Comparator sorts {@link PriceRecord} by price with tax in descending order.
	 */
	protected static final Comparator<PriceRecordContract> DESC_PRICE_WITH_TAX = (o1, o2) -> Integer.compare(o2.priceWithTax(), o1.priceWithTax());
	/**
	 * Comparator sorts {@link PriceRecord} by price without tax in descending order.
	 */
	protected static final Comparator<PriceRecordContract> DESC_PRICE_WITHOUT_TAX = (o1, o2) -> Integer.compare(o2.priceWithoutTax(), o1.priceWithoutTax());
	/**
	 * Breaks ties between equally priced records of the same entity.
	 */
	private static final Comparator<PriceRecordContract> PRICE_ID_ORDER =
		Comparator.comparingInt(PriceRecordContract::priceId).thenComparingInt(PriceRecordContract::internalPriceId);
	/**
	 * Ordered price contributors from the filtering formula.
	 */
	private final PriceSortingSources priceSources;
	/**
	 * Comparator used to sort the selected records.
	 */
	private final Comparator<PriceRecordContract> priceRecordComparator;

	/**
	 * Creates a sorter by selling amount.
	 *
	 * @param sortOrder direction of price ordering
	 * @param queryPriceMode amount to use for comparing records
	 * @param priceSources selling-price contributors of the filter
	 */
	public FilteredPricesSorter(
		@Nonnull OrderDirection sortOrder,
		@Nonnull QueryPriceMode queryPriceMode,
		@Nonnull PriceSortingSources priceSources
	) {
		this(getPriceRecordComparator(sortOrder, queryPriceMode), priceSources);
	}

	/**
	 * Creates a sorter with a comparator that can use the selected selling record and its source.
	 *
	 * @param priceRecordComparator comparator used to order the selected records
	 * @param priceSources selling-price contributors of the filter
	 */
	public FilteredPricesSorter(
		@Nonnull Comparator<PriceRecordContract> priceRecordComparator,
		@Nonnull PriceSortingSources priceSources
	) {
		this.priceRecordComparator = priceRecordComparator;
		this.priceSources = priceSources;
		Assert.isTrue(!priceSources.isEmpty(), "Price translate formulas must not be empty!");
	}

	/**
	 * Builds the shared price-record check for a query with price filters under OR or NOT.
	 *
	 * @param context context translating the sorted entities to query keys
	 * @param priceSources sources used by the index sorter
	 * @return the prefetch record check, or `null` when there is no prefetch price filter
	 */
	@Nullable
	public static Predicate<EntityContract> getPrefetchedPriceRecordCheck(
		@Nonnull QueryPlanningContext context,
		@Nonnull PriceSortingSources priceSources
	) {
		final Collection<FilteredPriceRecordAccessor> sellingPriceAccessors = priceSources.getAccessors();
		final List<SelectionFormula> priceFilters = new ArrayList<>(sellingPriceAccessors.size());
		for (final FilteredPriceRecordAccessor accessor : sellingPriceAccessors) {
			if (accessor instanceof SelectionFormula selection && selection.hasPrefetchedPriceRecordAccessor()) {
				priceFilters.add(selection);
			}
		}
		return priceFilters.isEmpty() ? null : new Predicate<>() {
			/**
			 * Union of the keys matched by the prefetch price filters, resolved on first use.
			 */
			@Nullable private Bitmap matchingRecords;

			/**
			 * @param entity the entity being sorted
			 * @return whether any of the prefetch price filters matched the entity
			 */
			@Override
			public boolean test(@Nonnull EntityContract entity) {
				if (this.matchingRecords == null) {
					if (priceFilters.size() == 1) {
						this.matchingRecords = priceFilters.getFirst().getPrefetchedPriceFilterBitmap();
					} else {
						final BaseBitmap union = new BaseBitmap();
						for (final SelectionFormula filter : priceFilters) {
							union.addAll(filter.getPrefetchedPriceFilterBitmap());
						}
						this.matchingRecords = union;
					}
				}
				return this.matchingRecords.contains(context.translateEntity(entity));
			}
		};
	}

	/**
	 * Reads the selling record that the prefetch price filter stored on the entity.
	 *
	 * @param entity entity being sorted
	 * @return the selling record already emitted by the prefetch filter, or `null` when there is none
	 */
	@Nullable
	public static PriceRecordContract getPrefetchedSellingPriceRecord(@Nonnull EntityContract entity) {
		return entity instanceof ServerEntityDecorator decorator ? decorator.getPrefetchedSellingPriceRecord() : null;
	}

	/**
	 * Orders and slices the entities by the representative price record selected for each entity.
	 *
	 * @param sortingContext candidate entities and pagination window
	 * @param result destination for sorted entity keys
	 * @param skippedRecordsConsumer optional consumer of keys skipped before the window
	 * @return the sorting state with the written and skipped counts and any unsortable keys
	 */
	@Nonnull
	@Override
	public SortingContext sortAndSlice(
		@Nonnull SortingContext sortingContext,
		@Nonnull int[] result,
		@Nullable IntConsumer skippedRecordsConsumer
	) {
		// compute entire set of entity pks that needs to be sorted
		final PersistentRoaringBitmap computeResultBitmap = RoaringBitmapBackedBitmap.getRoaringBitmap(sortingContext.nonSortedKeys());
		// collect price records from the filtering formulas
		final QueryExecutionContext queryContext = sortingContext.queryContext();
		final PriceRecordsLookupResultAware lookupAware =
			this.priceRecordComparator instanceof PriceRecordsLookupResultAware aware ? aware : null;
		final IntIntMap sourceByEntity = lookupAware != null && this.priceSources.hasIndividualSources(queryContext) ?
			new IntIntHashMap(128) : null;
		final Collection<FilteredPriceRecordAccessor> accessors =
			this.priceSources.forSorting(queryContext, sourceByEntity);
		final FilteredPriceRecordsLookupResult priceRecordsLookupResult = selectPriceRecordsForSorting(
			new FilteredPriceRecordsCollector(
				computeResultBitmap, accessors, queryContext
			).getResult(),
			queryContext.getQueryPriceMode()
		);

		// initialize the comparator with the lookup result
		if (lookupAware != null) {
			lookupAware.setPriceRecordsLookupResult(
				queryContext, computeResultBitmap, priceRecordsLookupResult,
				sourceByEntity != null && this.priceSources.usesIndividualSources(accessors) ? sourceByEntity : null
			);
		}

		// now sort filtered prices by passed comparator
		final PriceRecordContract[] translatedResult = priceRecordsLookupResult.getPriceRecords();
		Arrays.sort(translatedResult, getPriceRecordComparator());

		// determine the count and set of non-found (not-sorted) entities - the entities without any price record are
		// not among the sorted price records at all, the ones the comparator cannot sort are sorted after the others
		final Bitmap entitiesWithoutPrice = priceRecordsLookupResult.getNotFoundEntities();
		Bitmap notFoundEntities = entitiesWithoutPrice;
		if (this.priceRecordComparator instanceof NonSortedRecordsProvider notSortedRecordsProvider && notSortedRecordsProvider.getNonSortedRecords() != null) {
			if (notFoundEntities == null) {
				notFoundEntities = notSortedRecordsProvider.getNonSortedRecords();
			} else {
				notFoundEntities = new BaseBitmap(
					PersistentRoaringBitmap.or(
						RoaringBitmapBackedBitmap.getRoaringBitmap(notFoundEntities),
						RoaringBitmapBackedBitmap.getRoaringBitmap(notSortedRecordsProvider.getNonSortedRecords())
					)
				);
			}
		}
		final int notFoundEntitiesLength = notFoundEntities == null ? 0 : notFoundEntities.size();
		// only the comparator's non-sorted entities occupy the tail of the sorted price records
		final int sortedRecords = translatedResult.length - notFoundEntitiesLength +
			(entitiesWithoutPrice == null ? 0 : entitiesWithoutPrice.size());

		final int recomputedStartIndex = sortingContext.recomputedStartIndex();
		final int recomputedEndIndex = sortingContext.recomputedEndIndex();

		// slice the output and cut appropriate page from it
		final int peak = sortingContext.peak();
		final int pageSize = Math.min(recomputedEndIndex - recomputedStartIndex, sortedRecords - recomputedStartIndex);
		int writtenRecords = 0;
		int skippedRecords = 0;
		for (int i = 0; i < recomputedStartIndex + pageSize; i++) {
			if (i < recomputedStartIndex) {
				skippedRecords++;
				if (skippedRecordsConsumer != null) {
					skippedRecordsConsumer.accept(translatedResult[i].entityPrimaryKey());
				}
			} else {
				result[peak + writtenRecords++] = translatedResult[i].entityPrimaryKey();
			}
		}

		return sortingContext.createResultContext(
			notFoundEntitiesLength == 0 ?
				EmptyBitmap.INSTANCE : new BaseBitmap(notFoundEntities),
			writtenRecords,
			skippedRecords
		);
	}

	/**
	 * Keeps the least expensive record of each entity in the query price mode, breaking ties by the lower price ID and
	 * then the lower internal price ID. The collector supplies consecutive records from the first admitting accessor
	 * with records for the entity. The source is indexed by entity key, so it survives compaction. Compaction
	 * preserves entity-key order for comparator initialization and reuses the lookup result when every entity
	 * already has a single record. Otherwise it compacts the array of the passed lookup result in place, so only the
	 * returned result may be used afterwards.
	 *
	 * @param lookupResult collected records in entity-key order and the keys without prices
	 * @param queryPriceMode amount to use when choosing the representative
	 * @return lookup result containing one record per priced entity
	 */
	@Nonnull
	private static FilteredPriceRecordsLookupResult selectPriceRecordsForSorting(
		@Nonnull FilteredPriceRecordsLookupResult lookupResult,
		@Nonnull QueryPriceMode queryPriceMode
	) {
		final PriceRecordContract[] prices = lookupResult.getPriceRecords();
		final Comparator<PriceRecordContract> amountOrder =
			getPriceRecordComparator(OrderDirection.ASC, queryPriceMode);
		int selectedCount = 0;
		for (int i = 0; i < prices.length; i++) {
			final PriceRecordContract candidate = prices[i];
			if (selectedCount > 0 && prices[selectedCount - 1].entityPrimaryKey() == candidate.entityPrimaryKey()) {
				// another record of the entity selected last - it replaces the selected one only when preferred
				if (isPreferred(candidate, prices[selectedCount - 1], amountOrder)) {
					prices[selectedCount - 1] = candidate;
				}
			} else {
				// the first record of the next entity moves right behind the record selected for the previous one
				if (selectedCount < i) {
					prices[selectedCount] = candidate;
				}
				selectedCount++;
			}
		}
		if (selectedCount == prices.length) {
			return lookupResult;
		}
		final PriceRecordContract[] selectedPrices = Arrays.copyOf(prices, selectedCount);
		final Bitmap entitiesWithoutPrice = lookupResult.getNotFoundEntities();
		return entitiesWithoutPrice == null ?
			new FilteredPriceRecordsLookupResult(selectedPrices) :
			new FilteredPriceRecordsLookupResult(selectedPrices, entitiesWithoutPrice);
	}

	/**
	 * Decides whether another record of the same entity replaces the record selected for it so far. The lower amount
	 * in the query price mode wins; equal amounts go to the lower price ID and then to the lower internal price ID.
	 *
	 * @param candidate the record examined now
	 * @param selected the record selected for the same entity so far
	 * @param amountOrder ascending order of the amounts in the query price mode
	 * @return `true` when the candidate replaces the selected record
	 */
	private static boolean isPreferred(
		@Nonnull PriceRecordContract candidate,
		@Nonnull PriceRecordContract selected,
		@Nonnull Comparator<PriceRecordContract> amountOrder
	) {
		final int amountComparison = amountOrder.compare(candidate, selected);
		return amountComparison < 0 || (amountComparison == 0 && PRICE_ID_ORDER.compare(candidate, selected) < 0);
	}

	/**
	 * Creates {@link PriceRecord} comparator for sorting according to input `sortOrder` and `queryPriceMode`.
	 */
	private static Comparator<PriceRecordContract> getPriceRecordComparator(OrderDirection sortOrder, QueryPriceMode queryPriceMode) {
		return switch (sortOrder) {
			case ASC -> queryPriceMode == QueryPriceMode.WITH_TAX ? ASC_PRICE_WITH_TAX : ASC_PRICE_WITHOUT_TAX;
			case DESC -> queryPriceMode == QueryPriceMode.WITH_TAX ? DESC_PRICE_WITH_TAX : DESC_PRICE_WITHOUT_TAX;
		};
	}

	/**
	 * Provides a comparator used for sorting {@link PriceRecordContract} instances.
	 *
	 * @return A comparator for sorting {@link PriceRecordContract} objects.
	 */
	@Nonnull
	private Comparator<PriceRecordContract> getPriceRecordComparator() {
		return this.priceRecordComparator;
	}

	/**
	 * Interface that can be implemented by {@link FilteredPricesSorter#priceRecordComparator} that needs to be informed
	 * about the data internally calculated in the sorter prior to actual sorting starts.
	 */
	@SuppressWarnings("InterfaceWithOnlyOneDirectInheritor")
	public interface PriceRecordsLookupResultAware {

		/**
		 * Initializes the comparator with internally calculated data.
		 * Method is called before the comparator is used for the first time.
		 *
		 * @param queryContext The context of the query execution.
		 * @param filteredEntityPrimaryKeys The primary keys of the filtered entities.
		 * @param priceRecordsLookupResult The result of the filtered price records lookup.
		 * @param sourceByEntity position of the reference context that supplied each priced key's selling record, or
		 *                       null when the reference contexts are searched in filter order
		 */
		void setPriceRecordsLookupResult(
			@Nonnull QueryExecutionContext queryContext,
			@Nonnull PersistentRoaringBitmap filteredEntityPrimaryKeys,
			@Nonnull FilteredPriceRecordsLookupResult priceRecordsLookupResult,
			@Nullable IntIntMap sourceByEntity
		);

	}

	/**
	 * Interface that can be implemented by {@link FilteredPricesSorter#priceRecordComparator} that produces its own
	 * set of non-sorted records that should be appended to the result of the sorting.
	 */
	@SuppressWarnings("InterfaceWithOnlyOneDirectInheritor")
	public interface NonSortedRecordsProvider {

		/**
		 * Returns an array of non-sorted entity primary keys. These keys will be appended to the unsorted records
		 * and passed to next sorter in the chain.
		 *
		 * @return an array of integers representing non-sorted record identifiers or null if no such records exist
		 */
		@Nullable
		Bitmap getNonSortedRecords();

	}

}
