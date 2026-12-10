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

package io.evitadb.core.query.extraResult.translator.histogram.producer;

import io.evitadb.api.query.require.HistogramBehavior;
import io.evitadb.api.requestResponse.EvitaResponseExtraResult;
import io.evitadb.api.requestResponse.extraResult.AttributeHistogram;
import io.evitadb.api.requestResponse.extraResult.Histogram;
import io.evitadb.api.requestResponse.extraResult.HistogramContract;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.attribute.AttributeFormula;
import io.evitadb.core.query.algebra.base.AndFormula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.OrFormula;
import io.evitadb.core.query.algebra.facet.UserFilterFormula;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.core.query.extraResult.ExtraResultProducer;
import io.evitadb.core.query.extraResult.translator.common.RangeCarrierGroup;
import io.evitadb.core.query.extraResult.translator.common.UserFilterRelaxer;
import io.evitadb.core.query.extraResult.translator.histogram.FilterFormulaAttributeOptimizeVisitor;
import io.evitadb.core.query.extraResult.translator.histogram.cache.CacheableHistogramContract;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.array.CompositeObjectArray;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.invertedIndex.ValueToRecord;
import io.evitadb.index.invertedIndex.ValueToRecordBitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.Functions;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static java.util.Optional.ofNullable;

/**
 * This class contains logic that creates single {@link AttributeHistogram} DTO containing {@link Histogram} for all
 * attributes requested by {@link io.evitadb.api.query.require.AttributeHistogram} require query in input query.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class AttributeHistogramProducer implements ExtraResultProducer {
	/**
	 * The query's filtering formula, from which the baseline of every requested histogram is derived by relaxing the
	 * attribute ranges in the user filter. It is not restricted to the scopes of a request: an attribute histogram is
	 * confined to its scopes by the filter indexes registered with the request.
	 */
	@Nonnull private final Formula filterFormula;
	/**
	 * Contains list of requests for attribute histograms. Requests contain all data necessary for histogram computation.
	 */
	private final Map<String, AttributeHistogramRequest> histogramRequests;
	/**
	 * Contains the processing scopes registered for each attribute, including attributes with no index data.
	 */
	private final Map<String, Set<Scope>> histogramRequestScopes;

	/**
	 * Method combines arrays of {@link ValueToRecord} (i.e. two-dimensional matrix) together so that in the output
	 * array the buckets are flattened to one-dimensional representation containing only distinct {@link ValueToRecord#getValue()}
	 * in a way that two or more {@link ValueToRecord} sharing same {@link ValueToRecord#getValue()} are combined
	 * into a single bucket.
	 *
	 * The bucket record ids are also filtered to match `filteringFormula` output (i.e. the bucket will not contain a
	 * record that is not part of the `filteringFormula` output). Empty buckets are discarded along the way.
	 */
	static ValueToRecordBitmap[] getCombinedAndFilteredBucketArray(
		@Nullable Formula filteringFormula,
		@Nonnull ValueToRecord[][] histogramBitmaps,
		@SuppressWarnings("rawtypes") @Nonnull Comparator comparator
	) {
		if (ArrayUtils.isEmpty(histogramBitmaps)) {
			return new ValueToRecordBitmap[0];
		}

		final PersistentRoaringBitmap filteredRecordIds;
		if (filteringFormula == null) {
			filteredRecordIds = null;
		} else {
			filteredRecordIds = RoaringBitmapBackedBitmap.getRoaringBitmap(filteringFormula.compute());
		}
		final CompositeObjectArray<ValueToRecordBitmap> finalBuckets = new CompositeObjectArray<>(ValueToRecordBitmap.class, false);

		if (histogramBitmaps.length > 1) {
			// per-input cursor into the ValueToRecordBitmap arrays; -1 marks exhausted
			final int[] indexes = new int[histogramBitmaps.length];
			// positions in `indexes` that must advance after the current iteration
			final int[] incIndexes = new int[histogramBitmaps.length];
			// buckets sharing the current minimum value, to be merged into one output bucket
			final ValueToRecord[] combinationPack = new ValueToRecord[histogramBitmaps.length];

			do {
				// last filled position in combinationPack / incIndexes
				int combinationPackPeek = 0;
				Serializable minValue = null;
				for (int i = 0; i < indexes.length; i++) {
					int index = indexes[i];
					if (index > -1) {
						final ValueToRecord examinedBucket = histogramBitmaps[i][index];
						final Serializable histogramValue = examinedBucket.getValue();

						//noinspection unchecked
						final int comparisonResult = minValue == null ? -1 : comparator.compare(histogramValue, minValue);
						if (comparisonResult < 0) {
							// new minimum — restart the combination pack
							combinationPackPeek = 0;
							minValue = examinedBucket.getValue();
							combinationPack[combinationPackPeek] = examinedBucket;
							incIndexes[combinationPackPeek] = i;
						} else if (comparisonResult == 0) {
							// tie with current minimum — append to the combination pack
							combinationPack[++combinationPackPeek] = examinedBucket;
							incIndexes[combinationPackPeek] = i;
						}
					}
				}
				if (combinationPackPeek == 0) {
					// single bucket with the distinct min value
					addBucket(filteredRecordIds, finalBuckets, combinationPack[0]);
					incrementBitmapIndex(histogramBitmaps, indexes, incIndexes[0]);
				} else {
					// multiple buckets share the min value and must be combined
					addBucket(filteredRecordIds, finalBuckets, Arrays.copyOfRange(combinationPack, 0, combinationPackPeek + 1));
					incrementBitmapIndex(histogramBitmaps, indexes, Arrays.copyOfRange(incIndexes, 0, combinationPackPeek + 1));
				}
			} while (endNotReached(indexes));
		} else if (histogramBitmaps.length == 1) {
			// single input — no merging needed
			for (ValueToRecord bucket : histogramBitmaps[0]) {
				addBucket(filteredRecordIds, finalBuckets, bucket);
			}
		}

		return finalBuckets.toArray();
	}

	/**
	 * End is reached when all indexes contain -1 value.
	 */
	private static boolean endNotReached(int[] indexes) {
		for (int index : indexes) {
			if (index > -1) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Method combines all `theBucket` into a single bucket with shared distinct {@link ValueToRecord#getValue()}.
	 * Record ids are combined by OR relation and then filtered by AND relation with `filteredRecordIds` (when
	 * `filteredRecordIds` is `null` the combined OR result is used as-is).
	 */
	private static void addBucket(
		@Nullable PersistentRoaringBitmap filteredRecordIds,
		@Nonnull CompositeObjectArray<ValueToRecordBitmap> finalBuckets,
		@Nonnull ValueToRecord[] theBucket
	) {
		final PersistentRoaringBitmap[] bucketBitmaps = new PersistentRoaringBitmap[theBucket.length];
		for (int i = 0; i < theBucket.length; i++) {
			bucketBitmaps[i] = RoaringBitmapBackedBitmap.getRoaringBitmap(theBucket[i].getRecordIds());
		}
		final PersistentRoaringBitmap combined = PersistentRoaringBitmap.or(bucketBitmaps);
		final BaseBitmap recordIds = new BaseBitmap(
			filteredRecordIds == null ? combined : PersistentRoaringBitmap.and(filteredRecordIds, combined)
		);
		if (!recordIds.isEmpty()) {
			finalBuckets.add(
				new ValueToRecordBitmap(
					theBucket[0].getValue(),
					recordIds
				)
			);
		}
	}

	/**
	 * Method filters out record ids of the {@link ValueToRecord} that are not part of `filteredRecordIds` and
	 * produces new bucket with filtered data.
	 */
	private static void addBucket(
		@Nullable PersistentRoaringBitmap filteredRecordIds,
		@Nonnull CompositeObjectArray<ValueToRecordBitmap> finalBuckets,
		@Nonnull ValueToRecord theBucket
	) {
		final Bitmap recordIds = filteredRecordIds == null ?
			theBucket.getRecordIds() :
			new BaseBitmap(
				PersistentRoaringBitmap.and(
					filteredRecordIds,
					RoaringBitmapBackedBitmap.getRoaringBitmap(theBucket.getRecordIds())
				)
			);

		if (!recordIds.isEmpty()) {
			finalBuckets.add(
				new ValueToRecordBitmap(
					theBucket.getValue(),
					recordIds
				)
			);
		}
	}

	/**
	 * Method increments indexes in `indexes` by one, if they match index in `bitmapIndexes` array. If the index exceeds
	 * the number of elements in respective `histogramBitmap`, the index is set to -1 which marks end of the stream.
	 */
	private static void incrementBitmapIndex(
		@Nonnull ValueToRecord[][] histogramBitmaps,
		@Nonnull int[] indexes,
		@Nonnull int[] bitmapIndexes
	) {
		for (int bitmapIndex : bitmapIndexes) {
			incrementBitmapIndex(histogramBitmaps, indexes, bitmapIndex);
		}
	}

	/**
	 * Method increment number (index) in `indexes` array on position `bitmapIndex` by one. If the index reaches number
	 * of available records in `histogramBitmap` on `bitmapIndex`, the index is set to -1 which marks end of the stream.
	 */
	private static void incrementBitmapIndex(
		@Nonnull ValueToRecord[][] histogramBitmaps,
		@Nonnull int[] indexes,
		int bitmapIndex
	) {
		if (histogramBitmaps[bitmapIndex].length == indexes[bitmapIndex] + 1) {
			indexes[bitmapIndex] = -1;
		} else {
			indexes[bitmapIndex]++;
		}
	}

	/**
	 * If we combine all records for the attribute in filter indexes with current filtering formula result - is there
	 * at least single entity primary key left?
	 */
	private static boolean hasSenseWithMandatoryFilter(
		@Nullable Formula filteringFormula,
		@Nonnull AttributeHistogramRequest request
	) {
		if (filteringFormula == null) {
			return true;
		}
		// collect all records from the filter indexes for this attribute
		final Bitmap[] histogramBitmaps = request
			.attributeIndexes()
			.stream()
			.map(FilterIndex::getAllRecords)
			.toArray(Bitmap[]::new);
		// filter out attributes that don't make sense even with mandatory filtering constraints
		final Formula histogramBitmapsFormula;
		if (histogramBitmaps.length == 0) {
			return false;
		} else if (histogramBitmaps.length == 1) {
			histogramBitmapsFormula = new ConstantFormula(histogramBitmaps[0]);
		} else {
			histogramBitmapsFormula = new OrFormula(histogramBitmaps);
		}
		final AndFormula finalFormula = new AndFormula(
			histogramBitmapsFormula,
			filteringFormula
		);
		return !finalFormula
			.compute()
			.isEmpty();
	}

	public AttributeHistogramProducer(@Nonnull Formula filterFormula) {
		this.filterFormula = filterFormula;
		this.histogramRequests = new HashMap<>();
		this.histogramRequestScopes = new HashMap<>();
	}

	/**
	 * Adds a request for histogram computation passing all data necessary for the computation.
	 * Method doesn't compute the histogram - just registers the requirement to be resolved later
	 * in {@link ExtraResultProducer#fabricate(QueryExecutionContext)}.
	 *
	 * A single producer serves every attribute histogram in the query. Each attribute has its own bucket count,
	 * behavior and processing scopes. Repeating an identical request leaves the registered request in place.
	 *
	 * @param attributeSchema  schema of the attribute the histogram is computed for
	 * @param bucketCount      number of buckets requested for this attribute
	 * @param behavior         histogram behaviour requested for this attribute
	 * @param comparator       comparator for the attribute values
	 * @param attributeIndexes filter indexes holding the values to compute the histogram from
	 * @param scopes           processing scopes for this attribute
	 * @throws EvitaInvalidUsageException when the attribute was already requested with different parameters or scopes
	 */
	public void addAttributeHistogramRequest(
		@Nonnull AttributeSchemaContract attributeSchema,
		int bucketCount,
		@Nonnull HistogramBehavior behavior,
		@SuppressWarnings("rawtypes") @Nonnull Comparator comparator,
		@Nonnull List<FilterIndex> attributeIndexes,
		@Nonnull Set<Scope> scopes
	) {
		final String attributeName = attributeSchema.getName();
		final AttributeHistogramRequest alreadyRegistered = this.histogramRequests.get(attributeName);
		if (alreadyRegistered == null) {
			this.histogramRequests.put(
				attributeName,
				new AttributeHistogramRequest(
					attributeSchema, bucketCount, behavior, comparator, attributeIndexes
				)
			);
			// an enum set keeps the declaration order, so a refusal message names the scopes alike on every run
			this.histogramRequestScopes.put(attributeName, Collections.unmodifiableSet(EnumSet.copyOf(scopes)));
		} else {
			final Set<Scope> registeredScopes = this.histogramRequestScopes.get(attributeName);
			if (!registeredScopes.equals(scopes)) {
				throw new EvitaInvalidUsageException(
					"Attribute histogram for attribute `" + attributeName + "` was requested for different " +
						"scope sets " + registeredScopes + " and " + scopes + "."
				);
			}
			if (alreadyRegistered.bucketCount() != bucketCount || alreadyRegistered.behavior() != behavior) {
				final String reason = "Attribute histogram for attribute `" + attributeName + "` was already " +
					"requested with a different bucket count or behavior - there may be only a single histogram " +
					"request for each attribute, even across different scopes";
				throw new EvitaInvalidUsageException(
					reason + ": " + alreadyRegistered.bucketCount() + "/" + alreadyRegistered.behavior() +
						" and " + bucketCount + "/" + behavior + ".",
					reason + "."
				);
			}
		}
	}

	@Nullable
	@Override
	public EvitaResponseExtraResult fabricate(@Nonnull QueryExecutionContext context) {
		// optimize for best reuse of memoized intermediate results
		final Formula optimizedFormula = FilterFormulaAttributeOptimizeVisitor.optimize(this.filterFormula, this.histogramRequests.keySet());

		// harvest requested-bucket predicates set by AttributeBetweenTranslator on BetweenAttributeFormula instances
		// — they feed the per-bucket `requested` flag on the output DTO; only histogram attributes are read back
		final Map<String, Predicate<BigDecimal>> userFilterFormulaPredicates = CollectionUtils.createHashMap(
			this.histogramRequests.size()
		);
		for (final UserFilterFormula userFilter : FormulaFinder.find(optimizedFormula, UserFilterFormula.class, LookUp.DEEP)) {
			for (final AttributeFormula attributeFormula : FormulaFinder.find(userFilter, AttributeFormula.class, LookUp.DEEP)) {
				ofNullable(attributeFormula.getRequestedPredicate())
					.ifPresent(it -> userFilterFormulaPredicates.put(attributeFormula.getAttributeName(), it));
			}
		}

		// peel attribute-range carriers from userFilter so the baseline does not contract under the user's own slider
		// picks; facet (FACET_IMPACT) and price-range (PRICE_HISTOGRAM) carriers stay, so the histogram still reflects
		// those narrowings. An EMPTY Optional means relaxation removed every carrier and nothing mandatory is left -
		// only that maps to `null`, the catalog-wide baseline. A relaxed tree that is itself empty means the opposite,
		// an unsatisfiable filter, and is passed through so `hasSenseWithMandatoryFilter` omits the histogram rather
		// than reporting the whole catalog for a query that matched nothing.
		final Formula histogramBaselineFormula = UserFilterRelaxer.relax(
			optimizedFormula, RangeCarrierGroup.ATTRIBUTE_HISTOGRAM
		).orElse(null);

		return new AttributeHistogram(
			this.histogramRequests.entrySet()
				.stream()
				.filter(entry -> hasSenseWithMandatoryFilter(histogramBaselineFormula, entry.getValue()))
				.map(entry -> {
					final AttributeHistogramRequest histogramRequest = entry.getValue();
					final AttributeHistogramComputer computer = new AttributeHistogramComputer(
						histogramRequest.getAttributeName(),
						histogramBaselineFormula, histogramRequest.bucketCount(), histogramRequest.behavior(),
						histogramRequest
					);
					// with the formula result cache the relaxed baseline must run under this execution context, so the
					// cache gate, the prefetch bypass
					// and a sampled recomputation's suspension reach its bound formulas;
					// without the cache the computer is left exactly as it was before the cache existed
					if (context.getQueryContext().isFormulaCacheEnabled()) {
						computer.initialize(context);
					}
					final CacheableHistogramContract optimalHistogram = context.analyse(computer).compute();
					if (optimalHistogram == CacheableHistogramContract.EMPTY) {
						return null;
					} else {
						return new AttributeHistogramWrapper(
							entry.getKey(),
							optimalHistogram.convertToHistogram(
								ofNullable(userFilterFormulaPredicates.get(entry.getKey()))
									.orElseGet(Functions::alwaysTrue)
							)
						);
					}
				})
				.filter(Objects::nonNull)
				.collect(
					Collectors.toMap(
						AttributeHistogramWrapper::attributeName,
						AttributeHistogramWrapper::histogram
					)
				)
		);
	}

	@Nonnull
	@Override
	public String getDescription() {
		if (this.histogramRequests.size() == 1) {
			return "attribute `" + this.histogramRequests.keySet().iterator().next() + "` histogram";
		} else {
			return "attributes " + this.histogramRequests.keySet().stream().map(it -> '`' + it + '`').collect(Collectors.joining(" ,")) + " histogram";
		}
	}

	/**
	 * DTO that aggregates all data necessary for computing histogram for single attribute.
	 *
	 * @param attributeSchema  Refers to attribute schema.
	 * @param bucketCount      Number of buckets requested for this particular attribute.
	 * @param behavior         Histogram behaviour requested for this particular attribute.
	 * @param comparator       Comparator to use for manipulation with {@link ValueToRecordBitmap#getValue()} values.
	 * @param attributeIndexes Refers to all filter indexes that map entity primary keys and their associated values for this attribute.
	 */
	public record AttributeHistogramRequest(
		@Nonnull AttributeSchemaContract attributeSchema,
		int bucketCount,
		@Nonnull HistogramBehavior behavior,
		@SuppressWarnings("rawtypes") @Nonnull Comparator comparator,
		@Nonnull List<FilterIndex> attributeIndexes
	) {
		/**
		 * Returns name of the attribute.
		 */
		@Nonnull
		public String getAttributeName() {
			return this.attributeSchema.getName();
		}

		/**
		 * Returns number of maximum decimal places allowed for this attribute.
		 */
		public int getDecimalPlaces() {
			return this.attributeSchema.getIndexedDecimalPlaces();
		}

	}

	/**
	 * Simple tuple for passing data in stream.
	 */

	private record AttributeHistogramWrapper(@Nonnull String attributeName, @Nonnull HistogramContract histogram) {
	}

}
