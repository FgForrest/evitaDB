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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static io.evitadb.api.proxy.impl.ProxyUtils.getResolvedTypes;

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
				entity -> {
					if (entity.pricesAvailable()) {
						for (final PriceContract candidate : entity.getPrices()) {
							if (candidate.exists() && (priceList == null || priceList.equals(candidate.priceList()))) {
								return candidate;
							}
						}
					}
					return null;
				};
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
			final Collection<PriceContract> values = !available ? List.of() :
				sellingPrice ? entity.getAllPricesForSale() : entity.getPrices();
			return collectPrices(
				values, parameterType, sellingPrice ? null : priceList, sellingPrice, PriceArguments.NONE, null
			);
		};
	}

	/**
	 * Scans prices once. Scalar getters count every match for the ambiguity diagnostic.
	 *
	 * @param prices prices in encounter order
	 * @param type array or collection type, or null for a scalar
	 * @param priceList fixed price list from the annotation
	 * @param sellingPrice whether the entity has already selected selling prices
	 * @param readers argument positions resolved during classification
	 * @param args getter arguments, absent for constructor parameters
	 * @return matching prices or null for a missing scalar
	 */
	@Nullable
	private static Object collectPrices(
		@Nonnull Collection<PriceContract> prices,
		@Nullable Class<?> type,
		@Nullable String priceList,
		boolean sellingPrice,
		@Nonnull PriceArguments readers,
		@Nullable Object[] args
	) {
		final Integer id = readers.id < 0 ? null :
			EvitaDataTypes.toTargetType((Serializable) args[readers.id], int.class);
		final Currency currency = readers.currency < 0 ? null : (Currency) args[readers.currency];
		final OffsetDateTime moment = readers.moment < 0 ? null : (OffsetDateTime) args[readers.moment];
		final Object lists = readers.lists < 0 ? null : args[readers.lists];
		final String[] names = lists instanceof String[] array ? array : null;
		final boolean filterLists = !ArrayUtils.isEmpty(names);
		// Avoid hashing short argument lists. Bound the work for large lists and many prices.
		final Set<String> allowed;
		if (names != null && names.length > 8 && prices.size() > 8) {
			allowed = CollectionUtils.createHashSet(names.length);
			Collections.addAll(allowed, names);
		} else {
			allowed = null;
		}

		final boolean array = type != null && type.isArray();
		final boolean set = type != null && Set.class.isAssignableFrom(type);
		final int capacity = readers == PriceArguments.NONE && priceList == null ?
			prices.size() : Math.min(prices.size(), 8);
		final Set<PriceContract> unique = set ? CollectionUtils.createLinkedHashSet(capacity) : null;
		final List<PriceContract> values = type != null && !set && !array ? new ArrayList<>(capacity) : null;
		PriceContract[] matches = array ? new PriceContract[capacity] : null;
		PriceContract match = null;
		int count = 0;
		for (final PriceContract price : prices) {
			if ((!sellingPrice && !price.exists()) ||
				(priceList != null && !priceList.equals(price.priceList())) ||
				(id != null && id != price.priceId()) ||
				(currency != null && !currency.equals(price.currency())) ||
				(moment != null && !price.validAt(moment)) ||
				(readers.singleList && !price.priceList().equals(lists)) ||
				(filterLists && (allowed == null ?
					!ArrayUtils.contains(names, price.priceList()) : !allowed.contains(price.priceList())))) {
				continue;
			}
			if (matches != null) {
				if (count == matches.length) {
					matches = Arrays.copyOf(matches, Math.min(prices.size(), count * 2));
				}
				matches[count++] = price;
			} else if (unique != null) {
				unique.add(price);
			} else if (values != null) {
				values.add(price);
			} else {
				match = price;
				count++;
			}
		}
		if (matches != null) {
			return count == matches.length ? matches : Arrays.copyOf(matches, count);
		}
		if (unique != null) {
			return Collections.unmodifiableSet(unique);
		}
		if (values != null) {
			return Collections.unmodifiableList(values);
		}
		if (count > 1) {
			throw new UnexpectedResultCountException(count);
		}
		return match;
	}

	/** Getter argument positions resolved once per method. Missing filters have index -1. */
	private record PriceArguments(int id, int currency, int moment, int lists, boolean singleList) {
		private static final PriceArguments NONE = new PriceArguments(-1, -1, -1, -1, false);
	}

	/**
	 * @param proxyClass contract declaring the getter
	 * @param method getter to analyze
	 * @param annotation price annotation for diagnostics
	 * @return argument positions by normalized filter type
	 */
	@Nonnull
	private static PriceArguments resolvePriceArguments(
		@Nonnull Class<?> proxyClass,
		@Nonnull Method method,
		@Nonnull Class<? extends Annotation> annotation
	) {
		final Class<?>[] types = method.getParameterTypes();
		if (types.length == 0) {
			return PriceArguments.NONE;
		}
		final Map<Class<?>, Integer> positions = CollectionUtils.createHashMap(types.length);
		for (int i = 0; i < types.length; i++) {
			final Class<?> type = types[i];
			final Class<?> key;
			if (type == String.class || type == String[].class) {
				key = String[].class;
			} else if (type == OffsetDateTime.class || type == Currency.class) {
				key = type;
			} else if (NumberUtils.isIntConvertibleNumber(type)) {
				key = int.class;
			} else {
				throw new EntityClassInvalidException(
					proxyClass, "Method `" + method + "` annotated with @" + annotation.getSimpleName() +
						" contains unsupported argument type `" + type + "`!"
				);
			}
			if (positions.putIfAbsent(key, i) != null) {
				throw new EntityClassInvalidException(
					proxyClass, "Method `" + method + "` annotated with @" + annotation.getSimpleName() +
						" contains multiple arguments for the same price filter `" + key.getSimpleName() + "`!"
				);
			}
		}
		final int lists = positions.getOrDefault(String[].class, -1);
		return new PriceArguments(
			positions.getOrDefault(int.class, -1), positions.getOrDefault(Currency.class, -1),
			positions.getOrDefault(OffsetDateTime.class, -1), lists, lists >= 0 && types[lists] == String.class
		);
	}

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
			final PriceArguments readers = resolvePriceArguments(proxyClass, method, PriceForSale.class);
			return (entityClassifier, theMethod, args, theState, invokeSuper) -> {
				if (readers.lists < 0 || readers.currency < 0 || args[readers.currency] == null ||
					(!readers.singleList && args[readers.lists] == null)) {
					throw new NoSuchElementException("No value present");
				}
				final String[] priceLists = readers.singleList ?
					new String[]{(String) args[readers.lists]} : (String[]) args[readers.lists];
				final Currency currency = (Currency) args[readers.currency];
				final OffsetDateTime moment = readers.moment < 0 ? null : (OffsetDateTime) args[readers.moment];
				return resultWrapper.wrap(
					() -> {
						final EntityContract entity = theState.entity();
						if (!readers.singleList) {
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
					final PriceArguments readers =
						resolvePriceArguments(proxyState.getProxyClass(), method, PriceForSale.class);
					return (proxy, invokedMethod, args, state, invokeSuper) -> resultWrapper.wrap(() -> {
						final EntityContract entity = state.entity();
						if (resultWrapper instanceof OptionalProducingOperator &&
							(!entity.pricesAvailable() || !entity.isPriceForSaleContextAvailable())) {
							return null;
						}
						return collectPrices(
							entity.getAllPricesForSale(), collectionType, null, true, readers, args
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

					final PriceArguments readers =
						resolvePriceArguments(proxyState.getProxyClass(), method, Price.class);
					return (proxy, invokedMethod, args, state, invokeSuper) -> resultWrapper.wrap(() -> {
						final EntityContract entity = state.entity();
						if (resultWrapper instanceof OptionalProducingOperator && !entity.pricesAvailable()) {
							return null;
						}
						return collectPrices(entity.getPrices(), collectionType, priceList, false, readers, args);
					});
				}
			}
		);
	}
}
