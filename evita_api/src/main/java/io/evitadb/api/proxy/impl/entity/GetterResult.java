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

package io.evitadb.api.proxy.impl.entity;

import io.evitadb.api.proxy.impl.ProxyUtils;
import io.evitadb.api.proxy.impl.ProxyUtils.ResultWrapper;
import io.evitadb.api.requestResponse.data.annotation.CreateWhenMissing;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Resolves the return type once when classifying an attribute or associated data getter.
 * Collections are read as arrays and adapted before applying the method's missing-context policy.
 *
 * @param valueType type passed to the value converter
 * @param collectionType requested collection, or null for a scalar or an array
 * @param wrapper handles optional results and missing context
 */
public record GetterResult(
	@Nonnull Class<? extends Serializable> valueType,
	@Nullable Class<?> collectionType,
	@Nonnull ResultWrapper wrapper
) {
	/**
	 * @param method candidate read method
	 * @return true for a getter with at most a locale argument and no mutation annotations
	 */
	public static boolean accepts(@Nonnull Method method) {
		final int count = method.getParameterCount();
		return (count == 0 || count == 1 && method.getParameterTypes()[0] == Locale.class) &&
			!hasMutationAnnotation(method);
	}

	/**
	 * @param method candidate getter
	 * @return whether the method or any parameter declares a mutation
	 */
	static boolean hasMutationAnnotation(@Nonnull Method method) {
		if (method.isAnnotationPresent(CreateWhenMissing.class) || method.isAnnotationPresent(RemoveWhenExists.class)) {
			return true;
		}
		if (method.getParameterCount() > 0) {
			for (final Annotation[] parameter : method.getParameterAnnotations()) {
				for (final Annotation annotation : parameter) {
					if (annotation instanceof CreateWhenMissing || annotation instanceof RemoveWhenExists) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/**
	 * @param method getter to implement
	 * @param owner contract providing generic type arguments
	 * @return conversion and wrapping rules for this method
	 */
	@Nonnull
	@SuppressWarnings("unchecked")
	public static GetterResult resolve(@Nonnull Method method, @Nonnull Class<?> owner) {
		final Class<?>[] types = ProxyUtils.getResolvedTypes(method, owner);
		final int index = types[0] == Optional.class ? 1 : 0;
		final Class<?> type = types[index];
		if (type == Collection.class || List.class.isAssignableFrom(type) || Set.class.isAssignableFrom(type)) {
			final Class<?> element = types.length > index + 1 ? types[index + 1] : Object.class;
			return new GetterResult(
				(Class<? extends Serializable>) element.arrayType(), type,
				ProxyUtils.createCollectionWrapper(method, types)
			);
		}
		if (type == OptionalInt.class || type == OptionalLong.class) {
			final Class<?> primitive = type == OptionalInt.class ? int.class : long.class;
			return new GetterResult(
				(Class<? extends Serializable>) primitive, null, ProxyUtils.createOptionalWrapper(method, primitive)
			);
		}
		final Class<?> optionalType = index == 1 ? Optional.class : null;
		return new GetterResult(
			(Class<? extends Serializable>) type, null, ProxyUtils.createOptionalWrapper(method, optionalType)
		);
	}

	/**
	 * @param value converted scalar or array
	 * @return value in the form declared by the getter, before optional wrapping
	 */
	@Nullable
	public Object adapt(@Nullable Serializable value) {
		if (this.collectionType == null) {
			return value;
		}
		return asCollection(this.collectionType, (Object[]) value);
	}

	/**
	 * @param type declared collection type of a method or constructor parameter
	 * @param items converted values in storage order, or null when absent
	 * @return the corresponding collection, empty for an absent value
	 */
	@Nonnull
	public static Collection<?> asCollection(@Nonnull Class<?> type, @Nullable Object[] items) {
		if (Set.class.isAssignableFrom(type)) {
			if (items == null) {
				return Collections.emptySet();
			}
			final Set<Object> result = CollectionUtils.createHashSet(items.length);
			Collections.addAll(result, items);
			return result;
		}
		return items == null ? Collections.emptyList() : List.of(items);
	}
}
