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
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.schema.dto.AttributeSchema;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.extraResult.translator.histogram.cache.CacheableHistogramContract.CacheableBucket;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.attribute.OwnerFilterIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.invertedIndex.InvertedIndex;
import io.evitadb.index.range.RangeIndex;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexKey;
import io.evitadb.index.invertedIndex.ValueToRecord;
import io.evitadb.index.invertedIndex.ValueToRecordBitmap;
import io.evitadb.index.invertedIndex.ValueToRecordPrimitive;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.ToIntFunction;

import org.junit.jupiter.api.Tag;

import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * This test verifies {@link AttributeHistogramProducer} contract.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@Tag(ENGINE)
@Tag(QUERY)
@Tag(HISTOGRAM)
@Tag(ATTRIBUTE)
class AttributeHistogramProducerTest {
	private static final String ATTRIBUTE_NAME = "whatever";

	@Test
	void shouldReturnSimpleBuckets() {
		final ValueToRecordBitmap[] input = {
			new ValueToRecordBitmap(1, 1),
			new ValueToRecordBitmap(2, 2),
			new ValueToRecordBitmap(3, 3)
		};
		final ValueToRecordBitmap[] output = AttributeHistogramProducer.getCombinedAndFilteredBucketArray(
			new ConstantFormula(new BaseBitmap(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)),
			new ValueToRecordBitmap[][]{
				input
			},
			Comparator.naturalOrder()
		);
		assertArrayEquals(input, output);
	}

	@Test
	void shouldReturnFilteredSimpleBuckets() {
		final ValueToRecordBitmap[] output = AttributeHistogramProducer.getCombinedAndFilteredBucketArray(
			new ConstantFormula(new BaseBitmap(2, 4, 6, 8, 10)),
			new ValueToRecordBitmap[][]{
				new ValueToRecordBitmap[]{
					new ValueToRecordBitmap(1, 1, 2, 3),
					new ValueToRecordBitmap(2, 4, 5, 6),
					new ValueToRecordBitmap(3, 7, 8, 9)
				}
			},
			Comparator.naturalOrder()
		);
		assertArrayEquals(
			new ValueToRecordBitmap[]{
				new ValueToRecordBitmap(1, 2),
				new ValueToRecordBitmap(2, 4, 6),
				new ValueToRecordBitmap(3, 8)
			},
			output
		);
	}

	@Test
	void shouldReturnCombinedBuckets() {
		final ValueToRecordBitmap[] output = AttributeHistogramProducer.getCombinedAndFilteredBucketArray(
			new ConstantFormula(new BaseBitmap(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)),
			new ValueToRecordBitmap[][]{
				new ValueToRecordBitmap[]{
					new ValueToRecordBitmap(1, 1, 3),
					new ValueToRecordBitmap(3, 8, 9)
				},
				new ValueToRecordBitmap[]{
					new ValueToRecordBitmap(1, 1),
					new ValueToRecordBitmap(2, 6)
				},
				new ValueToRecordBitmap[]{
					new ValueToRecordBitmap(1, 2),
					new ValueToRecordBitmap(2, 6),
					new ValueToRecordBitmap(3, 7)
				},
				new ValueToRecordBitmap[]{
					new ValueToRecordBitmap(2, 4, 5)
				}
			},
			Comparator.naturalOrder()
		);
		assertArrayEquals(
			new ValueToRecordBitmap[]{
				new ValueToRecordBitmap(1, 1, 2, 3),
				new ValueToRecordBitmap(2, 4, 5, 6),
				new ValueToRecordBitmap(3, 7, 8, 9)
			},
			output
		);
	}

	@Test
	void shouldReturnFilteredAndCombinedBuckets() {
		final ValueToRecordBitmap[] output = AttributeHistogramProducer.getCombinedAndFilteredBucketArray(
			new ConstantFormula(new BaseBitmap(2, 4, 6, 8, 10)),
			new ValueToRecordBitmap[][]{
				new ValueToRecordBitmap[]{
					new ValueToRecordBitmap(1, 1, 3),
					new ValueToRecordBitmap(2, 6)
				},
				new ValueToRecordBitmap[]{
					new ValueToRecordBitmap(1, 1),
					new ValueToRecordBitmap(3, 8, 9)
				},
				new ValueToRecordBitmap[]{
					new ValueToRecordBitmap(1, 2),
					new ValueToRecordBitmap(2, 6),
					new ValueToRecordBitmap(3, 7)
				},
				new ValueToRecordBitmap[]{
					new ValueToRecordBitmap(2, 4, 5)
				}
			},
			Comparator.naturalOrder()
		);
		assertArrayEquals(
			new ValueToRecordBitmap[]{
				new ValueToRecordBitmap(1, 2),
				new ValueToRecordBitmap(2, 4, 6),
				new ValueToRecordBitmap(3, 8)
			},
			output
		);
	}

	/**
	 * Verifies the integer-domain histogram math for a `BigDecimal` attribute whose filter index now stores
	 * already-scaled `int` keys (a value with `indexDecimalPlaces = 2` is held as `value * 100`). The cruncher
	 * is wired exactly like {@link AttributeHistogramComputer} does for the `STANDARD` behaviour: an identity
	 * threshold retriever (the bucket value is already the integer-domain key) and a
	 * `BigDecimal.valueOf(scaledInt, places)` reconstruction. The user-facing thresholds / max must restore the
	 * original magnitudes 1.50 / 2.00 / 2.50.
	 */
	@Test
	void shouldReconstructBigDecimalBoundariesFromScaledIntegerBuckets() {
		final int places = 2;
		// scaled integer keys as stored by the filter index for BigDecimal values 1.50, 2.00, 2.50
		final ValueToRecordBitmap[] buckets = {
			new ValueToRecordBitmap(150, 1),
			new ValueToRecordBitmap(200, 2),
			new ValueToRecordBitmap(250, 3)
		};
		// identity converter: the bucket value is an already-scaled Integer in the integer domain
		final ToIntFunction<ValueToRecordBitmap> thresholdRetriever = bucket -> (Integer) bucket.getValue();

		final HistogramDataCruncher<ValueToRecordBitmap> cruncher = new HistogramDataCruncher<>(
			"test histogram",
			3,
			places,
			buckets,
			thresholdRetriever,
			bucket -> bucket.getRecordIds().size(),
			value -> BigDecimal.valueOf(value, places),
			value -> value.stripTrailingZeros().scaleByPowerOfTen(places).intValueExact()
		);

		final CacheableBucket[] histogram = cruncher.getHistogram();
		// the left bound of the first bucket is the restored minimum 1.50
		assertEquals(0, new BigDecimal("1.50").compareTo(histogram[0].threshold()));
		// the right bound of the last bucket is the restored maximum 2.50
		assertEquals(0, new BigDecimal("2.50").compareTo(cruncher.getMaxValue()));
	}

	@Test
	@DisplayName("getCombinedAndFilteredBucketArray handles single-record primitive buckets on the single-input path")
	void shouldCombineAndFilterPrimitiveBucketsWhenSingleInput() {
		final ValueToRecordBitmap[] output = AttributeHistogramProducer.getCombinedAndFilteredBucketArray(
			new ConstantFormula(new BaseBitmap(1, 2, 3)),
			new ValueToRecord[][]{
				new ValueToRecord[]{
					new ValueToRecordPrimitive(1, 1),
					new ValueToRecordPrimitive(2, 2),
					new ValueToRecordPrimitive(3, 3)
				}
			},
			Comparator.naturalOrder()
		);

		assertEquals(3, output.length);
		assertBucket(output[0], 1, 1);
		assertBucket(output[1], 2, 2);
		assertBucket(output[2], 3, 3);
	}

	@Test
	@DisplayName("getCombinedAndFilteredBucketArray merges a primitive bucket with a bitmap bucket of the same value")
	void shouldMergePrimitiveAndBitmapBucketsSharingValueWhenMultipleInputs() {
		final ValueToRecordBitmap[] output = AttributeHistogramProducer.getCombinedAndFilteredBucketArray(
			new ConstantFormula(new BaseBitmap(1, 2, 3, 9)),
			new ValueToRecord[][]{
				new ValueToRecord[]{
					new ValueToRecordPrimitive(1, 1)
				},
				new ValueToRecord[]{
					new ValueToRecordBitmap(1, 2, 3),
					new ValueToRecordBitmap(2, 9)
				}
			},
			Comparator.naturalOrder()
		);

		// the shared value 1 folds the primitive's record 1 together with the bitmap's records 2 and 3
		assertEquals(2, output.length);
		assertBucket(output[0], 1, 1, 2, 3);
		assertBucket(output[1], 2, 9);
	}

	@Test
	@DisplayName("getCombinedAndFilteredBucketArray drops a primitive bucket whose only record fails the filter")
	void shouldFilterOutPrimitiveBucketWhoseRecordIsExcluded() {
		final ValueToRecordBitmap[] output = AttributeHistogramProducer.getCombinedAndFilteredBucketArray(
			// filter excludes record 5 (the primitive's only record) but keeps record 7
			new ConstantFormula(new BaseBitmap(7)),
			new ValueToRecord[][]{
				new ValueToRecord[]{
					new ValueToRecordPrimitive(2, 5),
					new ValueToRecordBitmap(3, 7)
				}
			},
			Comparator.naturalOrder()
		);

		// only the retained value-3 bucket survives; the value-2 primitive is filtered out entirely
		assertEquals(1, output.length);
		assertBucket(output[0], 3, 7);
	}

	@Test
	@DisplayName("one attribute occupies one result slot, so two different bucket counts are refused")
	void shouldRefuseOneAttributeRequestedWithTwoBucketCounts() {
		final AttributeHistogramProducer producer = producer();
		register(producer, 20, HistogramBehavior.STANDARD, filterIndex());

		assertThrows(
			EvitaInvalidUsageException.class,
			() -> register(producer, 3, HistogramBehavior.STANDARD, filterIndex())
		);
	}

	@Test
	@DisplayName("one attribute requested twice with two behaviours is refused for the same reason")
	void shouldRefuseOneAttributeRequestedWithTwoBehaviours() {
		final AttributeHistogramProducer producer = producer();
		register(producer, 20, HistogramBehavior.STANDARD, filterIndex());

		assertThrows(
			EvitaInvalidUsageException.class,
			() -> register(producer, 20, HistogramBehavior.OPTIMIZED, filterIndex())
		);
	}

	/**
	 * Verifies that the scope set alone decides the refusal: both repeats ask for the same bucket count and behavior.
	 */
	@Test
	@DisplayName("one attribute requested for two different scope sets is refused, even with equal parameters")
	void shouldRefuseOneAttributeRequestedWithDifferentScopeSets() {
		final AttributeHistogramProducer producer = producer();
		register(producer, 20, HistogramBehavior.STANDARD, Set.of(Scope.LIVE), filterIndex());

		final EvitaInvalidUsageException archived = assertThrows(
			EvitaInvalidUsageException.class,
			() -> register(producer, 20, HistogramBehavior.STANDARD, Set.of(Scope.ARCHIVED), filterIndex())
		);
		final EvitaInvalidUsageException both = assertThrows(
			EvitaInvalidUsageException.class,
			() -> register(producer, 20, HistogramBehavior.STANDARD, Set.of(Scope.values()), filterIndex())
		);

		assertTrue(archived.getMessage().contains(ATTRIBUTE_NAME), archived::getMessage);
		assertTrue(archived.getMessage().contains("[LIVE]"), archived::getMessage);
		assertTrue(archived.getMessage().contains("[ARCHIVED]"), archived::getMessage);
		assertTrue(both.getMessage().contains("[LIVE]"), both::getMessage);
	}

	/**
	 * Verifies that an identical repeat is accepted and that the scope sets compare by value, not by their type.
	 */
	@Test
	@DisplayName("one attribute requested twice for an equal scope set and equal parameters is accepted")
	void shouldAcceptOneAttributeRequestedTwiceWithEqualScopeSets() {
		final AttributeHistogramProducer producer = producer();
		register(producer, 20, HistogramBehavior.STANDARD, Set.of(Scope.LIVE, Scope.ARCHIVED), filterIndex());

		assertDoesNotThrow(
			() -> register(
				producer, 20, HistogramBehavior.STANDARD, EnumSet.of(Scope.ARCHIVED, Scope.LIVE), filterIndex()
			)
		);
	}

	@Nonnull
	private static AttributeHistogramProducer producer() {
		return new AttributeHistogramProducer(new ConstantFormula(new BaseBitmap(1, 2, 3)));
	}

	@Nonnull
	private static FilterIndex filterIndex() {
		return OwnerFilterIndex.fromPersistedPages(
			new AttributeIndexKey(null, ATTRIBUTE_NAME, null), new InvertedIndex(
				Integer.class, new ValueToRecordBitmap[]{new ValueToRecordBitmap(1, 1)},
					FilterIndex.getNormalizer(Integer.class, 0),
				FilterIndex.getComparator(new AttributeIndexKey(null, ATTRIBUTE_NAME, null), Integer.class), 0
			), new RangeIndex(), Integer.class, 0
		);
	}

	/**
	 * Registers a histogram request for the test attribute in the live scope.
	 *
	 * @param producer    the producer to register the request with
	 * @param bucketCount the requested bucket count
	 * @param behavior    the requested histogram behavior
	 * @param indexes     the filter indexes holding the attribute values
	 */
	private static void register(
		@Nonnull AttributeHistogramProducer producer,
		int bucketCount,
		@Nonnull HistogramBehavior behavior,
		@Nonnull FilterIndex... indexes
	) {
		register(producer, bucketCount, behavior, Set.of(Scope.LIVE), indexes);
	}

	/**
	 * Registers a histogram request for the test attribute in the given scopes.
	 *
	 * @param producer    the producer to register the request with
	 * @param bucketCount the requested bucket count
	 * @param behavior    the requested histogram behavior
	 * @param scopes      the processing scopes of the request
	 * @param indexes     the filter indexes holding the attribute values
	 */
	@SuppressWarnings("unchecked")
	private static void register(
		@Nonnull AttributeHistogramProducer producer,
		int bucketCount,
		@Nonnull HistogramBehavior behavior,
		@Nonnull Set<Scope> scopes,
		@Nonnull FilterIndex... indexes
	) {
		producer.addAttributeHistogramRequest(
			AttributeSchema._internalBuild(
				ATTRIBUTE_NAME, Integer.class, false, ConflictResolutionOverride.INHERITED,
				null
			),
			bucketCount,
			behavior,
			Comparator.naturalOrder(),
			List.of(indexes),
			scopes
		);
	}

	/**
	 * Asserts a combined output bucket carries the expected value and exactly the expected record ids, reading the
	 * record ids through the materialized {@link ValueToRecordBitmap#getRecordIds()} bitmap.
	 *
	 * @param bucket            the produced bucket to inspect
	 * @param expectedValue     the value the bucket must represent
	 * @param expectedRecordIds the record ids the bucket must contain, in ascending order
	 */
	private static void assertBucket(
		@Nonnull ValueToRecordBitmap bucket,
		int expectedValue,
		@Nonnull int... expectedRecordIds
	) {
		assertEquals(expectedValue, bucket.getValue());
		assertArrayEquals(expectedRecordIds, bucket.getRecordIds().getArray());
	}

}
