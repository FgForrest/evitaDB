/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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

package io.evitadb.api.proxy.impl.entityBuilder;

import io.evitadb.api.proxy.impl.MethodArgumentsParser.ParsedArguments;
import io.evitadb.api.requestResponse.data.AttributesEditor;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import one.edee.oss.proxycian.CurriedMethodContextInvocationHandler;
import one.edee.oss.proxycian.utils.GenericsUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import static io.evitadb.api.proxy.impl.MethodArgumentsParser.parseArguments;

/** Shared implementation of attribute setters and removals on entity and reference editors. */
public final class AttributeMutation {
	/** Static factory only. */
	private AttributeMutation() {
	}

	/**
	 * Parses the signature before looking up the schema. Only the editor accessor is cached with the handler.
	 *
	 * @param method editor method to classify
	 * @param proxyClass contract declaring the fluent return type
	 * @param lookup schema lookup for the owning entity or reference
	 * @param editor accessor for the editor of the current invocation
	 * @param <S> proxy state type
	 * @return the handler, or null for a different property or unsupported signature
	 */
	@Nullable
	public static <S> CurriedMethodContextInvocationHandler<Object, S> classify(
		@Nonnull Method method, @Nonnull Class<?> proxyClass, @Nonnull Supplier<AttributeSchemaContract> lookup,
		@Nonnull Function<S, AttributesEditor<?, ?>> editor
	) {
		final ParsedArguments arguments = parseArguments(
			method, type -> EvitaDataTypes.isSupportedTypeOrItsArrayOrEnum(type) ||
				EvitaDataTypes.isEnumOrArrayOfEnums(type) || Collection.class.isAssignableFrom(type)
		).orElse(null);
		if (arguments == null) {
			return null;
		}
		final AttributeSchemaContract schema = lookup.get();
		if (schema == null) {
			return null;
		}
		final String name = schema.getName();
		final boolean remove = method.isAnnotationPresent(RemoveWhenExists.class);
		final boolean fluent = method.getReturnType() == proxyClass;
		final int localeIndex = arguments.localeParameterPosition().orElse(-1);
		if (schema.isLocalized()) {
			Assert.isTrue(localeIndex >= 0, "Localized attribute `" + name + "` must have a locale parameter!");
		} else {
			Assert.isTrue(
				method.getParameterCount() == (remove ? 0 : 1),
				"Non-localized attribute `" + name + "` must not have a locale parameter!"
			);
		}
		if (remove && !fluent && method.getReturnType() != void.class) {
			final Function<Serializable, Object> convert = removalConverter(method, proxyClass, schema);
			return (proxy, invoked, args, state, invokeSuper) -> {
				final Locale locale = locale(args, localeIndex);
				final AttributesEditor<?, ?> builder = editor.apply(state);
				final Serializable value = locale == null ?
					builder.getAttribute(name) : builder.getAttribute(name, locale);
				if (value != null) {
					removeAttribute(builder, name, locale);
				}
				return convert.apply(value);
			};
		}

		final int valueIndex = remove ? -1 : arguments.valueParameterPosition();
		final boolean collection = !remove && Collection.class.isAssignableFrom(method.getParameterTypes()[valueIndex]);
		final Class<? extends Serializable> type = schema.getPlainType();
		return (proxy, invoked, args, state, invokeSuper) -> {
			final Locale locale = locale(args, localeIndex);
			final AttributesEditor<?, ?> builder = editor.apply(state);
			final Object value = remove ? null : args[valueIndex];
			if (value == null) {
				// Void and fluent removals work even when the previous value was not fetched.
				removeAttribute(builder, name, locale);
			} else if (collection) {
				final Collection<?> values = (Collection<?>) value;
				final Serializable[] array = (Serializable[]) Array.newInstance(type, values.size());
				int index = 0;
				for (final Object item : values) {
					array[index++] = EvitaDataTypes.toTargetType((Serializable) item, type);
				}
				if (locale == null) {
					builder.setAttribute(name, array);
				} else {
					builder.setAttribute(name, locale, array);
				}
			} else {
				final Serializable converted = EvitaDataTypes.toTargetType((Serializable) value, type);
				if (locale == null) {
					builder.setAttribute(name, converted);
				} else {
					builder.setAttribute(name, locale, converted);
				}
			}
			return fluent ? proxy : null;
		};
	}

	/**
	 * @param args current invocation arguments
	 * @param index locale position, negative for global attributes
	 * @return null only for global attributes
	 */
	@Nullable
	private static Locale locale(@Nonnull Object[] args, int index) {
		if (index < 0) {
			return null;
		}
		final Locale locale = (Locale) args[index];
		Assert.notNull(locale, "Locale must not be null!");
		return locale;
	}

	/**
	 * @param editor owner of the attribute
	 * @param name attribute name
	 * @param locale locale to remove, null for a global attribute
	 */
	private static void removeAttribute(
		@Nonnull AttributesEditor<?, ?> editor, @Nonnull String name, @Nullable Locale locale
	) {
		if (locale == null) {
			editor.removeAttribute(name);
		} else {
			editor.removeAttribute(name, locale);
		}
	}

	/**
	 * @param method removal method declaring the requested result
	 * @param proxyClass editor type resolving generic collection elements
	 * @param schema attribute to remove
	 * @return conversion from the stored value to the declared return type
	 */
	@SuppressWarnings("unchecked")
	@Nonnull
	private static Function<Serializable, Object> removalConverter(
		@Nonnull Method method, @Nonnull Class<?> proxyClass, @Nonnull AttributeSchemaContract schema
	) {
		final Class<?> result = method.getReturnType();
		if (!Collection.class.isAssignableFrom(result)) {
			return value -> EvitaDataTypes.toTargetType(value, (Class<? extends Serializable>) result);
		}
		Assert.isTrue(
			schema.getType().isArray(),
			"Attribute `" + schema.getName() + "` must be an array to return a collection!"
		);
		final Class<? extends Serializable> type =
			(Class<? extends Serializable>) GenericsUtils.getMethodReturnType(proxyClass, method);
		return value -> {
			if (value == null) {
				return null;
			}
			final Object[] items = (Object[]) value;
			if (result == Set.class) {
				final Set<Serializable> converted = CollectionUtils.createHashSet(items.length);
				for (final Object item : items) {
					converted.add(EvitaDataTypes.toTargetType((Serializable) item, type));
				}
				return converted;
			}
			return asList(items, type);
		};
	}

	/**
	 * @param items previous attribute or associated data array
	 * @param type declared element type
	 * @return converted values in original order, including nulls
	 */
	@Nonnull
	static List<Serializable> asList(@Nonnull Object[] items, @Nonnull Class<? extends Serializable> type) {
		final List<Serializable> converted = new ArrayList<>(items.length);
		for (final Object item : items) {
			converted.add(EvitaDataTypes.toTargetType((Serializable) item, type));
		}
		return Collections.unmodifiableList(converted);
	}
}
