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

package io.evitadb.core.query.filter.translator.price.alternative;

import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.core.query.algebra.price.predicate.PriceContractPredicate;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.dataType.Scope;
import io.evitadb.test.identity.ConstructionMode;
import io.evitadb.test.identity.IdentityFixture;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.Map;
import java.util.Set;

import static io.evitadb.api.query.QueryConstraints.*;

/**
 * Covers the filter factories for collection selling prices and catalog-wide lookups, including ambiguous
 * request pricing.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public class SellingPriceAvailableBitmapFilterIdentityFixture
	implements IdentityFixture<SellingPriceAvailableBitmapFilter> {
	/** Moment the fixture requests are created at. */
	private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-01-01T00:00:00Z");
	/** Czech crown, the currency of the base context. */
	private static final Currency CZK = Currency.getInstance("CZK");

	/**
	 * Covers request inputs and the catalog-wide lookup criteria independently.
	 *
	 * @return the construction modes and their identity variants
	 */
	@Nonnull
	@Override
	public Map<String, ConstructionMode<SellingPriceAvailableBitmapFilter>> modes() {
		final PriceContractPredicate between = new PricePredicate.PriceContractPredicate(
			BigDecimal.ONE, BigDecimal.TEN, QueryPriceMode.WITH_TAX, 2);
		final EvitaRequest catalogRequest = request(
			CZK, null, QueryPriceMode.WITH_TAX, new String[]{"reference"}, "basic"
		);
		return Map.of(
			"request context", new ConstructionMode<>(
				() -> captured("reference", PricePredicate.ALL_CONTRACT_FILTER, CZK, null, QueryPriceMode.WITH_TAX,
					"basic"),
				Map.of(
					"price lists", () -> captured("reference", PricePredicate.ALL_CONTRACT_FILTER, CZK, null,
						QueryPriceMode.WITH_TAX, "vip", "basic"),
					"currency", () -> captured("reference", PricePredicate.ALL_CONTRACT_FILTER,
						Currency.getInstance("EUR"), null, QueryPriceMode.WITH_TAX, "basic"),
					"validity", () -> captured("reference", PricePredicate.ALL_CONTRACT_FILTER, CZK, NOW,
						QueryPriceMode.WITH_TAX, "basic"),
					"price mode", () -> captured("reference", PricePredicate.ALL_CONTRACT_FILTER, CZK, null,
						QueryPriceMode.WITHOUT_TAX, "basic")
				),
				Map.of(), Map.of(), Map.of(), Set.of(
					"additionalPriceLists", "filter", "priceContext", "catalogWide",
					"constraintPriceLists", "constraintCurrency", "constraintValidIn"
				),
				Set.of("priceContext"), Set.of()),
			"additional lists and predicate", new ConstructionMode<>(
				() -> captured("reference", PricePredicate.ALL_CONTRACT_FILTER, CZK, null, QueryPriceMode.WITH_TAX,
					"basic"),
				Map.of(
					"additional lists", () -> captured("other", PricePredicate.ALL_CONTRACT_FILTER, CZK, null,
						QueryPriceMode.WITH_TAX, "basic"),
					"filter", () -> captured("reference", between, CZK, null, QueryPriceMode.WITH_TAX, "basic")
				),
				Map.of(), Map.of(), Map.of(), Set.of(
					"priceLists", "currency", "validIn", "queryPriceMode", "priceContext", "catalogWide",
					"constraintPriceLists", "constraintCurrency", "constraintValidIn"
				),
				Set.of("priceContext"), Set.of("request")),
			"catalog-wide lookup", new ConstructionMode<>(
				() -> catalogWide(catalogRequest, null, null, null),
				Map.of(
					"local lists", () -> catalogWide(catalogRequest, new String[]{"basic"}, null, null),
					"local currency", () -> catalogWide(catalogRequest, null, CZK, null),
					"local validity", () -> catalogWide(catalogRequest, null, null, NOW),
					"collection filter", () -> SellingPriceAvailableBitmapFilter.forRequest(
						catalogRequest, PricePredicate.ALL_CONTRACT_FILTER
					)
				),
				Map.of(), Map.of(), Map.of(), Set.of(
					"additionalPriceLists", "filter", "priceLists", "currency", "validIn", "queryPriceMode",
					"priceContext"
				), Set.of("priceContext"), Set.of("request")
			),
			"ambiguous request", new ConstructionMode<>(
				null, Map.of(),
				Map.of("scoped lists", () -> SellingPriceAvailableBitmapFilter.forRequest(
					ambiguousRequest(), PricePredicate.ALL_CONTRACT_FILTER
				)),
				Map.of(), Map.of(), Set.of(), Set.of(), Set.of()
			)
		);
	}

	/**
	 * Creates a request whose scopes have different selling-price contexts.
	 *
	 * @return the request with distinct price lists in its two scopes
	 */
	@Nonnull
	static EvitaRequest ambiguousRequest() {
		return new EvitaRequest(
			Query.query(
				collection("product"),
				filterBy(
					scope(Scope.LIVE, Scope.ARCHIVED),
					inScope(Scope.LIVE, priceInPriceLists("basic")),
					inScope(Scope.ARCHIVED, priceInPriceLists("vip"))
				)
			),
			NOW, EntityReference.class, null
		);
	}

	/**
	 * Creates a catalog-wide filter against an unchanged request-wide view of prices.
	 *
	 * @param request request supplying the visible prices and tax mode
	 * @param priceLists matching lists, or null for any list
	 * @param currency matching currency, or null for any currency
	 * @param validIn matching validity moment, or null for any validity
	 * @return the filter with the given local criteria
	 */
	@Nonnull
	static SellingPriceAvailableBitmapFilter catalogWide(
		@Nonnull EvitaRequest request,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn
	) {
		return SellingPriceAvailableBitmapFilter.forCatalogWideLookup(
			request, priceLists, currency, validIn, PricePredicate.ALL_CONTRACT_FILTER
		);
	}

	/**
	 * Creates the filter the way the translators do, from a request filtering by the given price-for-sale context.
	 */
	@Nonnull
	static SellingPriceAvailableBitmapFilter captured(
		@Nonnull String additionalPriceList,
		@Nonnull PriceContractPredicate filter,
		@Nonnull Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull QueryPriceMode priceMode,
		@Nonnull String... priceLists
	) {
		return SellingPriceAvailableBitmapFilter.forRequest(
			request(currency, validIn, priceMode, new String[]{additionalPriceList}, priceLists), filter
		);
	}

	/**
	 * Creates a request filtering by the given price-for-sale context and fetching prices that respect it.
	 */
	@Nonnull
	static EvitaRequest request(
		@Nonnull Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull QueryPriceMode priceMode,
		@Nonnull String[] additionalPriceLists,
		@Nonnull String... priceLists
	) {
		final FilterConstraint[] constraints = validIn == null ?
			new FilterConstraint[]{priceInCurrency(currency), priceInPriceLists(priceLists)} :
			new FilterConstraint[]{priceInCurrency(currency), priceInPriceLists(priceLists), priceValidIn(validIn)};
		return new EvitaRequest(
			Query.query(
				collection("product"),
				filterBy(and(constraints)),
				require(entityFetch(priceContentRespectingFilter(additionalPriceLists)), priceType(priceMode))
			),
			NOW, EntityReference.class, null
		);
	}
}
