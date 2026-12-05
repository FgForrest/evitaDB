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

package io.evitadb.core.query.algebra.price.predicate;

import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.structure.CumulatedPrice;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate.NoPriceContractPredicate;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate.NoPriceRecordPredicate;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate.PriceContractPredicate;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate.PriceRecordPredicate;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.utils.NumberUtils;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * This class extends standard Java {@link Predicate} with custom {@link #toString()} implementation that is set from
 * outside. This text describes the logic hidden in the predicate so that it could be used in generic price formulas
 * {@link Formula} toString methods.
 */
@RequiredArgsConstructor
public sealed abstract class PricePredicate implements PricePredicateContract
	permits NoPriceContractPredicate, NoPriceRecordPredicate, PriceContractPredicate, PriceRecordPredicate {
	public static final io.evitadb.core.query.algebra.price.predicate.PriceContractPredicate ALL_CONTRACT_FILTER = new NoPriceContractPredicate();
	public static final io.evitadb.core.query.algebra.price.predicate.PriceRecordPredicate ALL_RECORD_FILTER = new NoPriceRecordPredicate();
	/**
	 * Exactly representable powers of ten for compact decimal amounts.
	 */
	private static final double[] POWERS_OF_TEN = {
		1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11,
		1e12, 1e13, 1e14, 1e15, 1e16, 1e17, 1e18, 1e19, 1e20, 1e21, 1e22
	};

	/**
	 * Contains brief description of what predicate does.
	 */
	private final String description;
	@Getter private final QueryPriceMode queryPriceMode;
	@Getter private final BigDecimal from;
	@Getter private final BigDecimal to;
	@Getter private final int indexedPricePlaces;
	private final int fromAsInt;
	private final int toAsInt;
	protected final ToIntFunction<PriceRecordContract> priceRecordExtractor;
	protected final PriceAmountPredicate amountPredicate;
	protected final IntPredicate intAmountPredicate;

	/**
	 * @param from inclusive lower bound, or `null` for no lower bound
	 * @param to inclusive upper bound, or `null` for no upper bound
	 * @param queryPriceMode amount tested by the predicate, or `null` for an unconditional predicate
	 * @param indexedPricePlaces decimal places in the indexed amounts
	 */
	protected PricePredicate(
		@Nullable BigDecimal from,
		@Nullable BigDecimal to,
		@Nullable QueryPriceMode queryPriceMode,
		int indexedPricePlaces
	) {
		this.queryPriceMode = queryPriceMode;
		this.fromAsInt = from == null ? Integer.MIN_VALUE : NumberUtils.convertExternalNumberToInt(from, indexedPricePlaces);
		this.toAsInt = to == null ? Integer.MAX_VALUE : NumberUtils.convertExternalNumberToInt(to, indexedPricePlaces);
		this.indexedPricePlaces = indexedPricePlaces;
		if (queryPriceMode == null) {
			this.description = "NO FILTER PREDICATE";
			this.priceRecordExtractor = value -> 0;
		} else {
			switch (queryPriceMode) {
				case WITH_TAX:
					this.description = "ENTITY PRICE WITH TAX BETWEEN " + from + " AND " + to;
					this.priceRecordExtractor = PriceRecordContract::priceWithTax;
					break;
				case WITHOUT_TAX:
					this.description = "ENTITY PRICE WITHOUT TAX BETWEEN " + from + " AND " + to;
					this.priceRecordExtractor = PriceRecordContract::priceWithoutTax;
					break;
				default:
					throw new GenericEvitaInternalError(
						"Unsupported query price mode: " + queryPriceMode,
						"Unsupported query price mode."
					);
			}
		}
		this.from = from;
		this.to = to;
		this.amountPredicate = new PriceAmountPredicate(
			queryPriceMode, from, to, indexedPricePlaces,
			amount ->  {
				final int amountAsInt = NumberUtils.convertExternalNumberToInt(amount, indexedPricePlaces);
				return amountAsInt >= this.fromAsInt && amountAsInt <= this.toAsInt;
			}
		);
		this.intAmountPredicate = amount -> amount >= this.fromAsInt && amount <= this.toAsInt;
	}

	/**
	 * Converts a selling price to the units used by the index. A bundle adds its already rounded components.
	 *
	 * @param price a stored price or a bundle
	 * @param indexedPricePlaces the schema's price precision
	 * @param queryPriceMode the amount to convert
	 * @return the indexed amount
	 */
	public static int toIndexedPrice(
		@Nonnull PriceContract price,
		int indexedPricePlaces,
		@Nonnull QueryPriceMode queryPriceMode
	) {
		if (price instanceof CumulatedPrice cumulatedPrice) {
			return toIndexedPrice(cumulatedPrice.innerRecordPrices().values(), indexedPricePlaces, queryPriceMode);
		}
		return toIndexedStoredPrice(price, indexedPricePlaces, queryPriceMode);
	}

	/**
	 * Adds the rounded amounts of stored selling or reference components.
	 *
	 * @param components selected bundle components
	 * @param indexedPricePlaces the schema's price precision
	 * @param queryPriceMode the amount to convert
	 * @return the indexed bundle total
	 */
	public static int toIndexedPrice(
		@Nonnull Collection<PriceContract> components,
		int indexedPricePlaces,
		@Nonnull QueryPriceMode queryPriceMode
	) {
		int sum = 0;
		for (final PriceContract component : components) {
			sum += toIndexedStoredPrice(component, indexedPricePlaces, queryPriceMode);
		}
		return sum;
	}

	/**
	 * Reads an already indexed amount in the query price mode.
	 *
	 * @param record indexed selling or reference record
	 * @param mode the amount to read
	 * @return the indexed amount
	 */
	public static int toIndexedPrice(@Nonnull PriceRecordContract record, @Nonnull QueryPriceMode mode) {
		return mode == QueryPriceMode.WITH_TAX ? record.priceWithTax() : record.priceWithoutTax();
	}

	/**
	 * @param price a stored amount
	 * @param indexedPricePlaces the schema's price precision
	 * @param queryPriceMode the amount to convert
	 * @return the indexed amount for one price
	 */
	private static int toIndexedStoredPrice(
		@Nonnull PriceContract price,
		int indexedPricePlaces,
		@Nonnull QueryPriceMode queryPriceMode
	) {
		// Keep in sync with NumberUtils.convertExternalNumberToInt, the price index's half-up conversion
		// at the schema's indexed places.
		final BigDecimal amount = queryPriceMode == QueryPriceMode.WITH_TAX ?
			price.priceWithTax() : price.priceWithoutTax();
		final int scale = amount.scale();
		if (scale <= indexedPricePlaces && scale > -POWERS_OF_TEN.length && indexedPricePlaces >= 0
			&& indexedPricePlaces < POWERS_OF_TEN.length && amount.precision() <= 10) {
			// The scaled amount is integral. Within the int range, the error from the compact decimal's
			// double conversion and multiplication is less than one millionth of an indexed unit.
			final long indexed = Math.round(amount.doubleValue() * POWERS_OF_TEN[indexedPricePlaces]);
			if (indexed >= Integer.MIN_VALUE && indexed <= Integer.MAX_VALUE) {
				return (int) indexed;
			}
		}
		return NumberUtils.convertExternalNumberToInt(amount, indexedPricePlaces);
	}

	@Override
	@Nonnull
	public PriceAmountPredicate getRequestedPredicate() {
		return this.amountPredicate;
	}

	@Override
	public long computeHash(@Nonnull LongHashFunction hashFunction) {
		return hashFunction.hashInts(
			new int[] {
				this.queryPriceMode == null ? 0 : this.queryPriceMode.ordinal(),
				this.indexedPricePlaces,
				this.fromAsInt,
				this.toAsInt
			}
		);
	}

	@Override
	public String toString() {
		return this.description;
	}

	/**
	 * A private static class that represents a predicate for filtering {@link PriceRecordContract} that always returns
	 * true - which effectively fiters out no records.
	 */
	static final class NoPriceRecordPredicate extends PricePredicate implements io.evitadb.core.query.algebra.price.predicate.PriceRecordPredicate {

		public NoPriceRecordPredicate() {
			super(null, null, null, 0);
		}

		@Override
		public boolean test(PriceRecordContract priceRecordContract) {
			return true;
		}
	}

	/**
	 * A private static class that represents a predicate for filtering {@link PriceRecordContract} that always returns
	 * true - which effectively fiters out no records.
	 */
	static final class NoPriceContractPredicate extends PricePredicate implements io.evitadb.core.query.algebra.price.predicate.PriceContractPredicate {

		public NoPriceContractPredicate() {
			super(null, null, null, 0);
		}

		@Override
		public boolean test(PriceContract priceRecordContract) {
			return true;
		}

		/**
		 * @param components stored selling components
		 * @return true for every bundle with a selling selection
		 */
		@Override
		public boolean testSum(@Nonnull Collection<PriceContract> components) {
			return true;
		}
	}

	/**
	 * This implementation provides a predicate for filtering {@link PriceContract} based on the price amount.
	 */
	public static final class PriceContractPredicate extends PricePredicate implements io.evitadb.core.query.algebra.price.predicate.PriceContractPredicate {

		/**
		 * @param from inclusive lower bound, or `null` for no lower bound
		 * @param to inclusive upper bound, or `null` for no upper bound
		 * @param queryPriceMode amount tested by the predicate
		 * @param indexedPricePlaces decimal places in the indexed amounts
		 */
		public PriceContractPredicate(
			@Nullable BigDecimal from,
			@Nullable BigDecimal to,
			@Nonnull QueryPriceMode queryPriceMode,
			int indexedPricePlaces
		) {
			super(from, to, queryPriceMode, indexedPricePlaces);
		}

		/**
		 * Tests a stored price or a bundle sum at the precision used by the price index.
		 *
		 * @param priceContract selling price to test
		 * @return whether the indexed amount is within the requested bounds
		 */
		@Override
		public boolean test(@Nonnull PriceContract priceContract) {
			return this.intAmountPredicate.test(
				toIndexedPrice(priceContract, getIndexedPricePlaces(), getQueryPriceMode())
			);
		}

		/**
		 * @param components stored selling components
		 * @return whether their indexed total is within the requested bounds
		 */
		@Override
		public boolean testSum(@Nonnull Collection<PriceContract> components) {
			return this.intAmountPredicate.test(
				toIndexedPrice(components, getIndexedPricePlaces(), getQueryPriceMode())
			);
		}

	}

	/**
	 * This implementation provides a predicate for filtering {@link PriceRecordContract} based on the price amount.
	 */
	public static final class PriceRecordPredicate extends PricePredicate implements io.evitadb.core.query.algebra.price.predicate.PriceRecordPredicate {

		public PriceRecordPredicate(
			@Nullable BigDecimal from,
			@Nullable BigDecimal to,
			@Nonnull QueryPriceMode queryPriceMode,
			int indexedPricePlaces
		) {
			super(from, to, queryPriceMode, indexedPricePlaces);
		}

		@Override
		public boolean test(PriceRecordContract priceRecordContract) {
			return this.intAmountPredicate.test(this.priceRecordExtractor.applyAsInt(priceRecordContract));
		}

	}

}
