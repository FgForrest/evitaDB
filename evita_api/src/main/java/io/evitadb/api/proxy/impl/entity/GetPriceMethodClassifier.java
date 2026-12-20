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

package io.evitadb.api.proxy.impl.entity;

import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.exception.UnexpectedResultCountException;
import io.evitadb.api.proxy.impl.ProxyUtils;
import io.evitadb.api.proxy.impl.ProxyUtils.OptionalProducingOperator;
import io.evitadb.api.proxy.impl.ProxyUtils.ResultWrapper;
import io.evitadb.api.proxy.impl.SealedEntityProxyState;
import io.evitadb.api.query.require.AccompanyingPriceContent;
import io.evitadb.api.requestResponse.data.Droppable;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PricesContract;
import io.evitadb.api.requestResponse.data.annotation.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.annotation.CreateWhenMissing;
import io.evitadb.api.requestResponse.data.annotation.Price;
import io.evitadb.api.requestResponse.data.annotation.PriceForSale;
import io.evitadb.api.requestResponse.data.annotation.PriceForSaleRef;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.function.ExceptionRethrowingFunction;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.CollectorUtils;
import io.evitadb.utils.NumberUtils;
import io.evitadb.utils.ReflectionLookup;
import one.edee.oss.proxycian.CurriedMethodContextInvocationHandler;
import one.edee.oss.proxycian.DirectMethodClassification;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Currency;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.api.proxy.impl.ProxyUtils.getResolvedTypes;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * Identifies methods that are used to get prices from an sealed entity and provides their implementation.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class GetPriceMethodClassifier extends DirectMethodClassification<Object, SealedEntityProxyState> {
	/**
	 * We may reuse singleton instance since advice is stateless.
	 */
	public static final GetPriceMethodClassifier INSTANCE = new GetPriceMethodClassifier();

	/**
	 * Tries to identify price from the class field related to the constructor parameter.
	 *
	 * @param expectedType     class the constructor belongs to
	 * @param parameter        constructor parameter
	 * @param reflectionLookup reflection lookup
	 * @return attribute name derived from the annotation if found
	 */
	@Nullable
	public static <T> ExceptionRethrowingFunction<EntityContract, Object> getExtractorIfPossible(
		@Nonnull Class<T> expectedType,
		@Nonnull Parameter parameter,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull EntitySchemaContract schema
	) {
		final String parameterName = parameter.getName();
		final Class<?>[] resolvedTypes = getResolvedTypes(parameter, expectedType);
		final Class<?> parameterType = resolvedTypes[0];
		final Class<?> specificType = resolvedTypes.length == 2 ? resolvedTypes[1] : parameterType.getComponentType();

		if (!(PriceContract.class.equals(parameterType) || PriceContract.class.equals(specificType))) {
			return null;
		}

		final PriceForSale selling =
			reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, PriceForSale.class);
		final PriceForSaleRef sellingRef =
			reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, PriceForSaleRef.class);
		final boolean sellingPrice = selling != null || sellingRef != null;
		final Price price = reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, Price.class);
		if (!sellingPrice && price == null) {
			return null;
		}
		final String priceList = price == null || price.priceList().isBlank() ? null : price.priceList();
		if (parameterType == PriceContract.class) {
			return sellingPrice ?
				entity -> entity.isPriceForSaleContextAvailable() ? entity.getPriceForSale().orElse(null) : null :
				entity -> entity.pricesAvailable() ? prices(entity, priceList).findFirst().orElse(null) : null;
		}
		if (!parameterType.isArray() && parameterType != Set.class &&
			parameterType != List.class && parameterType != Collection.class) {
			throw new EntityClassInvalidException(
				expectedType,
				"Unsupported data type `" + parameterType + "` for price in entity `" + schema.getName() +
					"` related to constructor parameter `" + parameterName + "`!"
			);
		}
		return entity -> {
			final boolean available = sellingPrice ? entity.isPriceForSaleContextAvailable() : entity.pricesAvailable();
			if (!available && parameterType.isArray()) {
				return null;
			}
			final Stream<PriceContract> values = !available ? Stream.empty() :
				sellingPrice ? entity.getAllPricesForSale().stream() : prices(entity, priceList);
			return collectPrices(values, parameterType);
		};
	}

	/**
	 * @param entity source of fetched prices
	 * @param priceList optional restriction from the annotation
	 * @return existing prices matching the restriction
	 */
	@Nonnull
	private static Stream<PriceContract> prices(@Nonnull EntityContract entity, @Nullable String priceList) {
		final Stream<PriceContract> prices = entity.getPrices().stream().filter(Droppable::exists);
		return priceList == null ? prices : prices.filter(it -> priceList.equals(it.priceList()));
	}

	/**
	 * @param prices prices matching all restrictions
	 * @param type array or collection declared by the contract
	 * @return prices in encounter order
	 */
	@Nonnull
	private static Object collectPrices(@Nonnull Stream<PriceContract> prices, @Nonnull Class<?> type) {
		if (type.isArray()) {
			return prices.toArray(PriceContract[]::new);
		}
		return Set.class.isAssignableFrom(type) ?
			prices.collect(CollectorUtils.toUnmodifiableLinkedHashSet()) : prices.toList();
	}

	/**
	 * @param prices prices matching all restrictions
	 * @return the only matching price or null
	 * @throws UnexpectedResultCountException if several prices match
	 */
	@Nullable
	private static PriceContract singlePrice(@Nonnull Stream<PriceContract> prices) {
		final Iterator<PriceContract> iterator = prices.iterator();
		if (!iterator.hasNext()) {
			return null;
		}
		final PriceContract first = iterator.next();
		int count = 1;
		while (iterator.hasNext()) {
			iterator.next();
			count++;
		}
		if (count > 1) {
			throw new UnexpectedResultCountException(count);
		}
		return first;
	}

	/**
	 * @param proxyClass contract declaring the getter
	 * @param method getter to analyze
	 * @param annotation price annotation for diagnostics
	 * @return argument readers keyed by normalized filter type
	 */
	@Nonnull
	private static Map<Class<?>, Function<Object[], Object>> collectPriceArgumentFetchers(
		@Nonnull Class<?> proxyClass,
		@Nonnull Method method,
		@Nonnull Class<? extends Annotation> annotation
	) {
		final Class<?>[] types = method.getParameterTypes();
		final Map<Class<?>, Function<Object[], Object>> readers = CollectionUtils.createHashMap(types.length);
		for (int i = 0; i < types.length; i++) {
			final int index = i;
			final Class<?> type = types[i];
			final Class<?> key;
			final Function<Object[], Object> reader;
			if (type == String.class || type == String[].class) {
				key = String[].class;
				reader = type == String.class ? args -> new String[]{(String) args[index]} : args -> args[index];
			} else if (type == OffsetDateTime.class || type == Currency.class) {
				key = type;
				reader = args -> args[index];
			} else if (NumberUtils.isIntConvertibleNumber(type)) {
				key = int.class;
				reader = args -> EvitaDataTypes.toTargetType((Serializable) args[index], int.class);
			} else {
				throw new EntityClassInvalidException(
					proxyClass, "Method `" + method + "` annotated with @" + annotation.getSimpleName() +
						" contains unsupported argument type `" + type + "`!"
				);
			}
			if (readers.putIfAbsent(key, reader) != null) {
				throw new EntityClassInvalidException(
					proxyClass, "Method `" + method + "` annotated with @" + annotation.getSimpleName() +
						" contains multiple arguments for the same price filter `" + key.getSimpleName() + "`!"
				);
			}
		}
		return readers;
	}

	/**
	 * @param prices prices selected by the annotation
	 * @param readers normalized argument readers
	 * @param args actual getter arguments
	 * @return prices satisfying all supplied filters
	 */
	@Nonnull
	private static Stream<PriceContract> filterPrices(
		@Nonnull Stream<PriceContract> prices,
		@Nonnull Map<Class<?>, Function<Object[], Object>> readers,
		@Nonnull Object[] args
	) {
		if (readers.isEmpty()) {
			return prices;
		}
		final Integer id = (Integer) ofNullable(readers.get(int.class)).map(it -> it.apply(args)).orElse(null);
		final Currency currency = (Currency) ofNullable(readers.get(Currency.class))
			.map(it -> it.apply(args)).orElse(null);
		final OffsetDateTime moment = (OffsetDateTime) ofNullable(readers.get(OffsetDateTime.class))
			.map(it -> it.apply(args)).orElse(null);
		final String[] lists = (String[]) ofNullable(readers.get(String[].class))
			.map(it -> it.apply(args)).orElse(null);
		final Set<String> allowed = ArrayUtils.isEmpty(lists) ? null : CollectionUtils.createHashSet(lists.length);
		if (allowed != null) {
			Collections.addAll(allowed, lists);
		}
		return prices.filter(price ->
			(id == null || id.equals(price.priceId())) &&
			(currency == null || currency.equals(price.currency())) &&
			(moment == null || price.validAt(moment)) &&
			(allowed == null || allowed.contains(price.priceList()))
		);
	}

	/**
	 * Creates an implementation of the method returning a single price for sale that matches either original query
	 * when the entity was fetched or matches the context passed in the method call arguments.
	 */
	@Nonnull
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> singlePriceForSaleResult(
		@Nonnull Class<?> proxyClass,
		@Nonnull Method method,
		@Nonnull Function<EntityContract, PriceContract> priceForSaleSupplier,
		@Nonnull ResultWrapper resultWrapper
	) {
		if (method.getParameterCount() == 0) {
			return (entityClassifier, theMethod, args, theState, invokeSuper) -> resultWrapper.wrap(
				() -> priceForSaleSupplier.apply(theState.entity())
			);
		} else {
			final Map<Class<?>, Function<Object[], Object>> argumentFetchers =
				collectPriceArgumentFetchers(proxyClass, method, PriceForSale.class);
			final boolean singlePriceList = Arrays.asList(method.getParameterTypes()).contains(String.class);
			return (entityClassifier, theMethod, args, theState, invokeSuper) -> {
				final String[] priceLists = ofNullable(argumentFetchers.get(String[].class))
					.map(it -> (String[]) it.apply(args))
					.orElseThrow();
				final Currency currency = ofNullable(argumentFetchers.get(Currency.class))
					.map(it -> (Currency) it.apply(args))
					.orElseThrow();
				final OffsetDateTime moment = ofNullable(argumentFetchers.get(OffsetDateTime.class))
					.map(it -> (OffsetDateTime) it.apply(args))
					.orElse(null);
				return resultWrapper.wrap(
					() -> {
						final EntityContract entity = theState.entity();
						if (!singlePriceList) {
							return entity.getPriceForSale(currency, moment, priceLists).orElse(null);
						}
						if (entity instanceof EntityDecorator decorator) {
							decorator.getPricePredicate().checkFetched(currency, priceLists);
						}
						return PricesContract.computePriceForSale(
							entity.getPrices(), entity.getPriceInnerRecordHandling(), currency, moment,
							priceLists, Objects::nonNull, entity.getQueryPriceMode()
						).orElse(null);
					}
				);
			};
		}
	}

	public GetPriceMethodClassifier() {
		super(
			"getPrices",
			(method, proxyState) -> {
				final ReflectionLookup reflectionLookup = proxyState.getReflectionLookup();
				final PriceForSale priceForSale = reflectionLookup.getAnnotationInstanceForProperty(method, PriceForSale.class);
				final PriceForSaleRef priceForSaleRef = reflectionLookup.getAnnotationInstanceForProperty(method, PriceForSaleRef.class);
				final AccompanyingPrice accompanyingPrice = reflectionLookup.getAnnotationInstanceForProperty(method, AccompanyingPrice.class);
				final Price price = reflectionLookup.getAnnotationInstanceForProperty(method, Price.class);

				if (
					priceForSale == null && priceForSaleRef == null && accompanyingPrice == null && price == null ||
						method.isAnnotationPresent(CreateWhenMissing.class) ||
						method.isAnnotationPresent(RemoveWhenExists.class)
				) {
					return null;
				}

				// now we need to identify the return type
				final Class<?> returnType = method.getReturnType();
				final Class<?>[] resolvedTypes = getResolvedTypes(method, proxyState.getProxyClass());
				final ResultWrapper resultWrapper = ProxyUtils.createMultiValueWrapper(method, resolvedTypes);
				final int index = Optional.class.isAssignableFrom(resolvedTypes[0]) ? 1 : 0;

				final Class<?> collectionType;
				final Class<?> itemType;
				if (resolvedTypes[index] == Collection.class || List.class.isAssignableFrom(resolvedTypes[index]) ||
					Set.class.isAssignableFrom(resolvedTypes[index])) {
					collectionType = resolvedTypes[index];
					itemType = resolvedTypes.length > index + 1 ? resolvedTypes[index + 1] : PriceContract.class;
				} else if (resolvedTypes[index].isArray()) {
					collectionType = resolvedTypes[index];
					itemType = resolvedTypes[index].getComponentType();
				} else {
					collectionType = null;
					itemType = resolvedTypes[index];
				}

				// and verify that the return type is valid
				if (void.class.equals(itemType) || proxyState.getProxyClass().equals(itemType)) {
					// the method probably represents a mutation (setter)
					return null;
				} else {
					Assert.isTrue(
						PriceContract.class.isAssignableFrom(itemType),
						() -> new EntityClassInvalidException(
							proxyState.getProxyClass(),
							"Entity class type `" + proxyState.getProxyClass() + "` method `" + method + "` is annotated " +
								"with price annotation, but the return class `" + returnType + "`. Only PriceContract return " +
								"type is supported!"
						)
					);
				}

				if (priceForSale != null || priceForSaleRef != null) {

					// if the method is annotated with @PriceForSale or @PriceForSaleRef, then we need to return
					// the price for sale in the requested form
					if (collectionType == null) {
						return singlePriceForSaleResult(
							proxyState.getProxyClass(), method,
							sealedEntity -> resultWrapper instanceof OptionalProducingOperator ?
								sealedEntity.getPriceForSaleIfAvailable().orElse(null) :
								sealedEntity.getPriceForSale().orElse(null),
							resultWrapper
						);
					}
					final Map<Class<?>, Function<Object[], Object>> readers =
						collectPriceArgumentFetchers(proxyState.getProxyClass(), method, PriceForSale.class);
					return (proxy, invokedMethod, args, state, invokeSuper) -> resultWrapper.wrap(() -> {
						final EntityContract entity = state.entity();
						if (resultWrapper instanceof OptionalProducingOperator &&
							(!entity.pricesAvailable() || !entity.isPriceForSaleContextAvailable())) {
							return null;
						}
						return collectPrices(
							filterPrices(entity.getAllPricesForSale().stream(), readers, args), collectionType
						);
					});
				} else if (accompanyingPrice != null) {
					// we need to provide access to the price that is marked as accompanying price
					final String accompanyingPriceName = accompanyingPrice.name().isBlank() ?
						AccompanyingPriceContent.DEFAULT_ACCOMPANYING_PRICE : accompanyingPrice.name();
					return singlePriceForSaleResult(
						proxyState.getProxyClass(), method,
						sealedEntity -> resultWrapper instanceof OptionalProducingOperator ?
							sealedEntity.getAccompanyingPriceIfAvailable(accompanyingPriceName).orElse(null) :
							sealedEntity.getAccompanyingPrice(accompanyingPriceName).orElse(null),
						resultWrapper
					);
				} else {
					// otherwise we need to provide access to all prices in the entity
					final String priceList = price.priceList().isBlank() ?
						null : price.priceList();

					final Map<Class<?>, Function<Object[], Object>> readers =
						collectPriceArgumentFetchers(proxyState.getProxyClass(), method, Price.class);
					return (proxy, invokedMethod, args, state, invokeSuper) -> resultWrapper.wrap(() -> {
						final EntityContract entity = state.entity();
						if (resultWrapper instanceof OptionalProducingOperator && !entity.pricesAvailable()) {
							return null;
						}
						final Stream<PriceContract> matches = filterPrices(prices(entity, priceList), readers, args);
						return collectionType == null ? singlePrice(matches) : collectPrices(matches, collectionType);
					});
				}
			}
		);
	}
}
