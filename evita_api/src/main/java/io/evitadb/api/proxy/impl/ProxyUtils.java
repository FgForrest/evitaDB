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

package io.evitadb.api.proxy.impl;

import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.utils.ArrayUtils;
import one.edee.oss.proxycian.utils.GenericsUtils.GenericBundle;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;

import static one.edee.oss.proxycian.utils.GenericsUtils.getGenericType;
import static one.edee.oss.proxycian.utils.GenericsUtils.getMethodReturnType;
import static one.edee.oss.proxycian.utils.GenericsUtils.getNestedMethodReturnTypes;

/**
 * Class contains utility methods for working with generics.
 *
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class ProxyUtils {

	/**
	 * Returns the wrapped generic type of the method if it is an Optional or OptionalInt or OptionalLong.
	 */
	@Nullable
	public static Class<?> getWrappedGenericType(
		@Nonnull Method method,
		@Nonnull Class<?> ownerClass
	) {
		final Class<?> returnType = method.getReturnType();
		final Class<?> wrappedType;
		if (Optional.class.isAssignableFrom(returnType)) {
			wrappedType = getMethodReturnType(ownerClass, method);
		} else if (OptionalInt.class.isAssignableFrom(returnType)) {
			wrappedType = int.class;
		} else if (OptionalLong.class.isAssignableFrom(returnType)) {
			wrappedType = long.class;
		} else {
			wrappedType = null;
		}
		return wrappedType;
	}

	/**
	 * Returns resolved generic type chain for the method's return type, starting from the outermost
	 * type and recursively unwrapping nested generics.
	 *
	 * @param method the method whose return type chain to resolve
	 * @param ownerClass the declaring class used for generic type resolution
	 * @return array of resolved types from outermost to innermost generic parameter
	 */
	@Nonnull
	public static Class<?>[] getResolvedTypes(
		@Nonnull Method method,
		@Nonnull Class<?> ownerClass
	) {
		final List<Class<?>> collectedTypes = new LinkedList<>();
		collectedTypes.add(method.getReturnType());

		List<GenericBundle> nestedMethodReturnTypes = getNestedMethodReturnTypes(ownerClass, method);
		while (!nestedMethodReturnTypes.isEmpty()) {
			collectedTypes.add(nestedMethodReturnTypes.get(0).getResolvedType());
			final GenericBundle[] genericTypes = nestedMethodReturnTypes.get(0).getGenericTypes();
			nestedMethodReturnTypes = ArrayUtils.isEmpty(genericTypes) ? Collections.emptyList() : Arrays.asList(genericTypes);
		}

		return collectedTypes.toArray(Class[]::new);
	}

	/**
	 * Returns resolved generic type chain for the parameter's type, starting from the outermost
	 * type and recursively unwrapping nested generics.
	 *
	 * @param parameter the parameter whose type chain to resolve
	 * @param ownerClass the declaring class used for generic type resolution
	 * @return array of resolved types from outermost to innermost generic parameter
	 */
	@Nonnull
	public static Class<?>[] getResolvedTypes(
		@Nonnull Parameter parameter,
		@Nonnull Class<?> ownerClass
	) {
		final List<Class<?>> collectedTypes = new LinkedList<>();
		collectedTypes.add(parameter.getType());

		List<GenericBundle> nestedMethodReturnTypes = getNestedParameterTypes(ownerClass, parameter);
		while (!nestedMethodReturnTypes.isEmpty()) {
			collectedTypes.add(nestedMethodReturnTypes.get(0).getResolvedType());
			final GenericBundle[] genericTypes = nestedMethodReturnTypes.get(0).getGenericTypes();
			nestedMethodReturnTypes = ArrayUtils.isEmpty(genericTypes) ? Collections.emptyList() : Arrays.asList(genericTypes);
		}

		return collectedTypes.toArray(Class[]::new);
	}

	/**
	 * Checks whether the getter declares missing context or a supertype of that exception.
	 *
	 * @param method the getter being classified
	 * @return whether the getter declares missing context
	 */
	public static boolean declaresMissingContext(@Nonnull Method method) {
		for (final Class<?> type : method.getExceptionTypes()) {
			if (type.isAssignableFrom(ContextMissingException.class)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Wraps the result and supplies the method's empty value when it does not declare missing context.
	 *
	 * @param method the getter declaring the return type and applicable exceptions
	 * @param optionalType null for a direct result, `int` or `long` for a primitive optional,
	 *                     or another type for {@link Optional}
	 * @return the wrapper for the getter
	 */
	@Nonnull
	public static ResultWrapper createOptionalWrapper(@Nonnull Method method, @Nullable Class<?> optionalType) {
		final boolean declaresMissingContext = declaresMissingContext(method);
		if (optionalType == null) {
			if (declaresMissingContext) {
				return Supplier::get;
			}
			if (method.getReturnType() == boolean.class) {
				return producer -> {
					final Object result = UnaryResultWrapperSwallowing.INSTANCE.wrap(producer);
					return result == null ? Boolean.FALSE : result;
				};
			}
			return UnaryResultWrapperSwallowing.INSTANCE;
		} else if (int.class == optionalType) {
			return declaresMissingContext ?
				OptionalIntUnaryResultWrapperRethrowing.INSTANCE : OptionalIntUnaryResultWrapperSwallowing.INSTANCE;
		} else if (long.class == optionalType) {
			return declaresMissingContext ?
				OptionalLongUnaryResultWrapperRethrowing.INSTANCE : OptionalLongUnaryResultWrapperSwallowing.INSTANCE;
		} else {
			return declaresMissingContext ?
				OptionalUnaryResultWrapperRethrowing.INSTANCE : OptionalUnaryResultWrapperSwallowing.INSTANCE;
		}
	}

	/**
	 * Creates a function that wraps the prices or references of an entity into the type declared by the method.
	 * An entity without any of them produces an empty array or collection. When the method wraps it into an
	 * {@link Optional}, the optional is empty as well - no matter whether the items are in an array or a collection.
	 *
	 * @param method        the method whose result is wrapped
	 * @param resolvedTypes return type of the method followed by its generic types, see
	 *                      {@link #getResolvedTypes(Method, Class)}
	 * @return the wrapper matching the return type of the method
	 */
	@Nonnull
	public static ResultWrapper createMultiValueWrapper(@Nonnull Method method, @Nonnull Class<?>[] resolvedTypes) {
		if (Collection.class.isAssignableFrom(resolvedTypes[0])) {
			return createCollectionWrapper(method, resolvedTypes);
		} else if (!Optional.class.isAssignableFrom(resolvedTypes[0])) {
			return createOptionalWrapper(method, null);
		}
		final ResultWrapper optionalWrapper = createOptionalWrapper(method, Optional.class);
		return resolvedTypes.length > 1 && resolvedTypes[1].isArray() ?
			resultProducer -> optionalWrapper.wrap(
				() -> {
					final Object array = resultProducer.get();
					return array == null || Array.getLength(array) == 0 ? null : array;
				}
			) :
			optionalWrapper;
	}

	/**
	 * Wraps data read as a collection. A getter without a missing-context declaration returns an empty collection
	 * when the query omitted the data.
	 *
	 * @param method        the method whose result is wrapped
	 * @param resolvedTypes return type of the method followed by its generic types, see
	 *                      {@link #getResolvedTypes(Method, Class)}
	 * @return the wrapper matching the return type of the method
	 */
	@Nonnull
	public static ResultWrapper createCollectionWrapper(@Nonnull Method method, @Nonnull Class<?>[] resolvedTypes) {
		if (Optional.class.isAssignableFrom(resolvedTypes[0])) {
			return createOptionalWrapper(method, Optional.class);
		}
		final ResultWrapper directWrapper = createOptionalWrapper(method, null);
		final Collection<?> emptyCollection = Set.class.isAssignableFrom(resolvedTypes[0]) ?
			Collections.emptySet() : Collections.emptyList();
		return resultProducer -> {
			final Object result = directWrapper.wrap(resultProducer);
			return result == null ? emptyCollection : result;
		};
	}

	/**
	 * Returns generic types used in the parameter of the method or constructor.
	 *
	 * @param mainClass class that contains the method or constructor
	 * @param parameter parameter of the method or constructor
	 * @return list of generic types
	 */
	@Nonnull
	public static List<GenericBundle> getNestedParameterTypes(@Nonnull Class<?> mainClass, @Nonnull Parameter parameter) {
		final Type genericReturnType = parameter.getParameterizedType();
		final Class<?> returnType = parameter.getType();
		if (genericReturnType == returnType) {
			return Collections.emptyList();
		} else {
			if (!(genericReturnType instanceof Class)) {
				final List<GenericBundle> resolvedTypes = getGenericType(mainClass, genericReturnType);
				if (!resolvedTypes.isEmpty()) {
					return resolvedTypes;
				}
			}

			return Collections.emptyList();
		}
	}

	/**
	 * Marks {@link ResultWrapper} operators that wrap the value to an optional wrapper and answer with the empty one
	 * when the query omitted the data. A classifier can skip the read for these getters. Getters declaring
	 * {@link ContextMissingException} use a wrapper that propagates the exception from the read.
	 */
	public interface OptionalProducingOperator {

	}

	/**
	 * The interface is used to wrap the result of the method call into an optional wrapper. Implementation might also
	 * decide to swallow or rethrow possible exception that might occur during the {@link Supplier#get()} method call.
	 */
	public interface ResultWrapper {

		/**
		 * Implementation might (or may not) wrap the result of the method call into an optional wrapper.
		 * @param resultProducer supplier that produces the result of the method call
		 * @return wrapped result
		 */
		@Nullable
		Object wrap(@Nonnull Supplier<Object> resultProducer);

	}

	/**
	 * Returns the supplied result directly and represents missing context as null.
	 */
	private record UnaryResultWrapperSwallowing() implements ResultWrapper {
		private static final UnaryResultWrapperSwallowing INSTANCE = new UnaryResultWrapperSwallowing();

		@Nullable
		@Override
		public Object wrap(@Nonnull Supplier<Object> resultProducer) {
			try {
				return resultProducer.get();
			} catch (ContextMissingException ex) {
				return null;
			}
		}
	}

	/**
	 * Wraps the supplied result and represents missing context as an empty {@link OptionalInt}.
	 */
	private record OptionalIntUnaryResultWrapperSwallowing() implements ResultWrapper, OptionalProducingOperator {
		private static final OptionalIntUnaryResultWrapperSwallowing INSTANCE = new OptionalIntUnaryResultWrapperSwallowing();

		@Nonnull
		@Override
		public Object wrap(@Nonnull Supplier<Object> resultProducer) {
			try {
				final Object value = resultProducer.get();
				return value == null ? OptionalInt.empty() : OptionalInt.of((Integer) value);
			} catch (ContextMissingException ex) {
				return OptionalInt.empty();
			}
		}
	}

	/** Wraps a result in {@link OptionalInt} and propagates missing context. */
	private record OptionalIntUnaryResultWrapperRethrowing() implements ResultWrapper {
		private static final OptionalIntUnaryResultWrapperRethrowing INSTANCE =
			new OptionalIntUnaryResultWrapperRethrowing();

		@Nonnull
		@Override
		public Object wrap(@Nonnull Supplier<Object> resultProducer) {
			final Object value = resultProducer.get();
			return value == null ? OptionalInt.empty() : OptionalInt.of((Integer) value);
		}
	}

	/**
	 * Wraps the supplied result and represents missing context as an empty {@link OptionalLong}.
	 */
	private record OptionalLongUnaryResultWrapperSwallowing() implements ResultWrapper, OptionalProducingOperator {
		private static final OptionalLongUnaryResultWrapperSwallowing INSTANCE = new OptionalLongUnaryResultWrapperSwallowing();

		@Nonnull
		@Override
		public Object wrap(@Nonnull Supplier<Object> resultProducer) {
			try {
				final Object value = resultProducer.get();
				return value == null ? OptionalLong.empty() : OptionalLong.of((Long) value);
			} catch (ContextMissingException ex) {
				return OptionalLong.empty();
			}
		}
	}

	/** Wraps a result in {@link OptionalLong} and propagates missing context. */
	private record OptionalLongUnaryResultWrapperRethrowing() implements ResultWrapper {
		private static final OptionalLongUnaryResultWrapperRethrowing INSTANCE =
			new OptionalLongUnaryResultWrapperRethrowing();

		@Nonnull
		@Override
		public Object wrap(@Nonnull Supplier<Object> resultProducer) {
			final Object value = resultProducer.get();
			return value == null ? OptionalLong.empty() : OptionalLong.of((Long) value);
		}
	}

	/**
	 * Wraps the supplied result and represents missing context as an empty {@link Optional}.
	 */
	private record OptionalUnaryResultWrapperSwallowing() implements ResultWrapper, OptionalProducingOperator {
		private static final OptionalUnaryResultWrapperSwallowing INSTANCE = new OptionalUnaryResultWrapperSwallowing();

		@Nonnull
		@Override
		public Object wrap(@Nonnull Supplier<Object> resultProducer) {
			try {
				final Object value = resultProducer.get();
				// collections are not allowed in the evitaDB values, but may be present on proxied interfaces
				// when an empty collection is returned, the value is null and we need to return Optional.empty()
				if (value instanceof Collection<?> collection) {
					return collection.isEmpty() ? Optional.empty() : Optional.of(collection);
				} else {
					return Optional.ofNullable(value);
				}
			} catch (ContextMissingException ex) {
				return Optional.empty();
			}
		}
	}

	/** Wraps a result in {@link Optional} and propagates missing context. */
	private record OptionalUnaryResultWrapperRethrowing() implements ResultWrapper {
		private static final OptionalUnaryResultWrapperRethrowing INSTANCE =
			new OptionalUnaryResultWrapperRethrowing();

		@Nonnull
		@Override
		public Object wrap(@Nonnull Supplier<Object> resultProducer) {
			final Object value = resultProducer.get();
			// collections are not allowed in the evitaDB values, but may be present on proxied interfaces
			// when an empty collection is returned, the value is null and we need to return Optional.empty()
			if (value instanceof Collection<?> collection) {
				return collection.isEmpty() ? Optional.empty() : Optional.of(collection);
			} else {
				return Optional.ofNullable(value);
			}
		}
	}

}
