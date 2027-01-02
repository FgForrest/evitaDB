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
import io.evitadb.api.proxy.impl.ProxyUtils.OptionalProducingOperator;
import io.evitadb.api.proxy.impl.SealedEntityProxyState;
import io.evitadb.api.requestResponse.data.AssociatedDataContract.AssociatedDataValue;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.annotation.AssociatedData;
import io.evitadb.api.requestResponse.data.annotation.AssociatedDataRef;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.schema.AssociatedDataSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.function.ExceptionRethrowingFunction;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ClassUtils;
import io.evitadb.utils.NamingConvention;
import io.evitadb.utils.ReflectionLookup;
import one.edee.oss.proxycian.DirectMethodClassification;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.evitadb.dataType.data.ComplexDataObjectConverter.getOriginalForm;
import static java.util.Optional.ofNullable;

/**
 * Identifies methods that are used to get associated data from an entity and provides their implementation.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class GetAssociatedDataMethodClassifier extends DirectMethodClassification<Object, SealedEntityProxyState> {
	/**
	 * We may reuse singleton instance since advice is stateless.
	 */
	public static final GetAssociatedDataMethodClassifier INSTANCE = new GetAssociatedDataMethodClassifier();

	/**
	 * @param data fetched data, possibly removed by a pending edit
	 * @param type type requested by the contract
	 * @param lookup reflection metadata for complex objects
	 * @return converted value, or the primitive boolean default when absent
	 */
	@Nullable
	private static Serializable readValue(
		@Nullable AssociatedDataValue data, @Nonnull Class<? extends Serializable> type,
		@Nonnull ReflectionLookup lookup
	) {
		final Serializable value = data != null && data.exists() ? data.value() : null;
		final Serializable converted = value == null ? null : convertValue(value, type, lookup);
		return converted == null && type == boolean.class ? Boolean.FALSE : converted;
	}

	/**
	 * Tries to identify associated data name from the class field related to the constructor parameter.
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
		final Class<?> parameterType = parameter.getType();

		final AssociatedDataSchemaContract dataSchema =
			getAssociatedDataSchema(expectedType, parameter, reflectionLookup, schema);
		if (dataSchema == null) {
			return null;
		}
		final String name = dataSchema.getName();
		final boolean localized = dataSchema.isLocalized();
		final boolean collection = dataSchema.getType().isArray() && !parameterType.isArray();
		if (collection && parameterType != Set.class && parameterType != List.class &&
			parameterType != Collection.class) {
			throw new EntityClassInvalidException(
				expectedType, "Unsupported type `" + parameterType + "` for associated data `" + name +
					"` in entity `" + schema.getName() + "` related to constructor parameter `" + parameterName + "`!"
			);
		}
		if (parameterType.isEnum()) {
			return localized ?
				entity -> getLocalizedAssociateDataAsEnum(entity, name, parameterType, reflectionLookup) :
				entity -> getAssociateDataAsEnum(entity, name, parameterType, reflectionLookup);
		}
		return entity -> {
			final Serializable value = localized ?
				getLocalizedAssociatedDataAsSingleValue(entity, name, parameterType, reflectionLookup) :
				getAssociatedDataAsSingleValue(entity, name, parameterType, reflectionLookup);
			return collection ? GetterResult.asCollection(parameterType, (Object[]) value) : value;
		};
	}

	/**
	 * Retrieves appropriate associated data schema from the annotations on the method. If no Evita annotation is found
	 * it tries to match the associated data name by the name of the method.
	 */
	@Nullable
	public static AssociatedDataSchemaContract getAssociatedDataSchema(
		@Nonnull Method method,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull EntitySchemaContract entitySchema
	) {
		final AssociatedData associatedDataInstance = reflectionLookup.getAnnotationInstanceForProperty(method, AssociatedData.class);
		final AssociatedDataRef associatedDataRefInstance = reflectionLookup.getAnnotationInstanceForProperty(method, AssociatedDataRef.class);
		if (associatedDataInstance != null) {
			return entitySchema.getAssociatedDataOrThrowException(
				ofNullable(associatedDataInstance.name())
					.filter(it -> !it.isBlank())
					.orElseGet(() -> ReflectionLookup.getPropertyNameFromMethodName(method.getName()))
			);
		} else if (associatedDataRefInstance != null) {
			return entitySchema.getAssociatedDataOrThrowException(associatedDataRefInstance.value());
		} else if (!reflectionLookup.hasAnnotationForPropertyInSamePackage(method, AssociatedData.class) && ClassUtils.isAbstract(method)) {
			return ReflectionLookup.getPropertyNameFromMethodNameIfPossible(method.getName())
				.flatMap(
					associatedDataName -> entitySchema.getAssociatedDataByName(
						associatedDataName,
						NamingConvention.CAMEL_CASE
					)
				)
				.orElse(null);
		} else {
			return null;
		}
	}

	/**
	 * Retrieves appropriate associated data schema from the annotations on the method. If no Evita annotation is found
	 * it tries to match the associated data name by the name of the method.
	 */
	@Nullable
	private static AssociatedDataSchemaContract getAssociatedDataSchema(
		@Nonnull Class<?> expectedType,
		@Nonnull Parameter parameter,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull EntitySchemaContract entitySchema
	) {
		final String parameterName = parameter.getName();
		final AssociatedData associatedDataInstance = reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, AssociatedData.class);
		final AssociatedDataRef associatedDataRefInstance = reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, AssociatedDataRef.class);
		if (associatedDataInstance != null) {
			return entitySchema.getAssociatedDataOrThrowException(associatedDataInstance.name().isBlank() ? parameterName : associatedDataInstance.name());
		} else if (associatedDataRefInstance != null) {
			return entitySchema.getAssociatedDataOrThrowException(associatedDataRefInstance.value().isBlank() ? parameterName : associatedDataRefInstance.value());
		} else if (!reflectionLookup.hasAnnotationInSamePackage(expectedType, parameter, AssociatedData.class)) {
			return entitySchema.getAssociatedDataOrThrowException(parameterName);
		} else {
			return null;
		}
	}

	/**
	 * Converts scalar numbers and enums before falling back to deserialization of complex values.
	 *
	 * @param value the stored associated data
	 * @param type the type declared in the read contract
	 * @param reflectionLookup reflection metadata for complex values
	 * @return the value in the form requested by the contract
	 */
	@Nonnull
	private static Serializable convertValue(
		@Nonnull Serializable value,
		@Nonnull Class<? extends Serializable> type,
		@Nonnull ReflectionLookup reflectionLookup
	) {
		if (type.isEnum() ||
			value instanceof Number && EvitaDataTypes.isNumericType(EvitaDataTypes.toWrappedForm(type))) {
			return EvitaDataTypes.toTargetType(value, type);
		}
		return getOriginalForm(value, type, reflectionLookup);
	}

	/**
	 * Returns associated data as an enum.
	 *
	 * @param entity             entity
	 * @param associatedDataName name of the associated data
	 * @param enumType           type of the enum
	 * @param reflectionLookup   reflection lookup
	 * @return enum value
	 */
	@SuppressWarnings({"rawtypes", "unchecked"})
	@Nullable
	private static Enum<?> getAssociateDataAsEnum(
		@Nonnull EntityContract entity,
		@Nonnull String associatedDataName,
		@Nonnull Class enumType,
		@Nonnull ReflectionLookup reflectionLookup
	) {
		if (entity.associatedDataAvailable(associatedDataName)) {
			final AssociatedDataValue data = entity.getAssociatedDataValue(associatedDataName).orElse(null);
			final String name = data != null && data.exists() && data.value() != null ?
				getOriginalForm(data.value(), String.class, reflectionLookup) : null;
			return name == null ? null : Enum.valueOf(enumType, name);
		} else {
			return null;
		}
	}

	/**
	 * Returns localized associated data as an enum.
	 *
	 * @param entity             entity
	 * @param associatedDataName name of the associated data
	 * @param enumType           type of the enum
	 * @param reflectionLookup   reflection lookup
	 * @return enum value
	 */
	@SuppressWarnings({"rawtypes"})
	@Nullable
	private static Enum<?> getLocalizedAssociateDataAsEnum(
		@Nonnull EntityContract entity,
		@Nonnull String associatedDataName,
		@Nonnull Class enumType,
		@Nonnull ReflectionLookup reflectionLookup
	) {
		if (entity.associatedDataAvailable(associatedDataName)) {
			final EntityDecorator entityDecorator = (EntityDecorator) entity;
			final Locale locale = entityDecorator.getRequestedLocale();
			if (locale == null && entityDecorator.isMultipleLocalesRequested()) {
				throw new EvitaInvalidUsageException(
					"Cannot initialize associated data `" + associatedDataName + "` in a constructor as a single enum value since " +
						"it could be localized to multiple locales and none or multiple locales was requested when fetching the entity!"
				);
			} else if (locale != null) {
				//noinspection unchecked
				final AssociatedDataValue data = entity.getAssociatedDataValue(associatedDataName, locale).orElse(null);
				final String name = data != null && data.exists() && data.value() != null ?
					getOriginalForm(data.value(), String.class, reflectionLookup) : null;
				return name == null ? null : Enum.valueOf(enumType, name);
			} else {
				return null;
			}
		} else {
			return null;
		}
	}

	/**
	 * Returns associated data as a single value of desired type.
	 *
	 * @param entity             entity
	 * @param associatedDataName name of the associated data
	 * @param requestedType      desired type
	 * @param reflectionLookup   reflection lookup
	 * @return associated data value
	 */
	@SuppressWarnings({"rawtypes", "unchecked"})
	@Nullable
	private static Serializable getAssociatedDataAsSingleValue(
		@Nonnull EntityContract entity,
		@Nonnull String associatedDataName,
		@Nonnull Class requestedType,
		@Nonnull ReflectionLookup reflectionLookup
	) {
		if (entity.associatedDataAvailable(associatedDataName)) {
			return readValue(
				entity.getAssociatedDataValue(associatedDataName).orElse(null), requestedType, reflectionLookup
			);
		} else {
			return requestedType == boolean.class ? Boolean.FALSE : null;
		}
	}

	/**
	 * Returns localized associated data as a single value of desired type.
	 *
	 * @param entity             entity
	 * @param associatedDataName name of the associated data
	 * @param requestedType      desired type
	 * @param reflectionLookup   reflection lookup
	 * @return associated data value
	 */
	@SuppressWarnings({"rawtypes"})
	@Nullable
	private static Serializable getLocalizedAssociatedDataAsSingleValue(
		@Nonnull EntityContract entity,
		@Nonnull String associatedDataName,
		@Nonnull Class requestedType,
		@Nonnull ReflectionLookup reflectionLookup
	) {
		if (entity.associatedDataAvailable(associatedDataName)) {
			final EntityDecorator entityDecorator = (EntityDecorator) entity;
			final Locale locale = entityDecorator.getRequestedLocale();
			if (locale == null && entityDecorator.isMultipleLocalesRequested()) {
				if (requestedType.isArray()) {
					final Set<Locale> locales = entity.getAssociatedDataLocales();
					final Class<? extends Serializable> component = requestedType.getComponentType();
					final Serializable[] values = (Serializable[]) Array.newInstance(component, locales.size());
					int index = 0;
					for (final Locale translation : locales) {
						if (entityDecorator.isLocaleRequested(translation)) {
							final AssociatedDataValue data =
								entity.getAssociatedDataValue(associatedDataName, translation).orElse(null);
							final Serializable value = data != null && data.exists() && data.value() != null ?
								getOriginalForm(data.value(), component, reflectionLookup) : null;
							// Preserve a slot for each requested translation, even for an incompatible array.
							values[index++] = component.isInstance(value) ? value : null;
						}
					}
					return index == values.length ? values : Arrays.copyOf(values, index);
				} else {
					throw new EvitaInvalidUsageException(
						"Cannot initialize associated data `" + associatedDataName + "` in a constructor " +
							"because multiple translations were fetched. Request a single locale."
					);
				}
			} else if (locale != null) {
				//noinspection unchecked
				return readValue(
					entity.getAssociatedDataValue(associatedDataName, locale).orElse(null),
					requestedType, reflectionLookup
				);
			} else {
				return requestedType == boolean.class ? Boolean.FALSE : null;
			}
		} else {
			return requestedType == boolean.class ? Boolean.FALSE : null;
		}
	}

	public GetAssociatedDataMethodClassifier() {
		super(
			"getAssociatedData",
			(method, proxyState) -> {
				if (!GetterResult.accepts(method)) {
					return null;
				}
				final AssociatedDataSchemaContract associatedDataSchema = getAssociatedDataSchema(
					method, proxyState.getReflectionLookup(), proxyState.getEntitySchema()
				);
				// if not found, this method is not classified by this implementation
				if (associatedDataSchema == null) {
					return null;
				}
				final GetterResult result = GetterResult.resolve(method, proxyState.getProxyClass());
				final boolean takesLocale = method.getParameterCount() == 1;
				final boolean optional = result.wrapper() instanceof OptionalProducingOperator;
				final String name = associatedDataSchema.getName();
				Assert.isTrue(
					associatedDataSchema.isLocalized() || !takesLocale,
					"Non-localized associated data `" + name + "` must not have a locale parameter!"
				);
				return (proxy, invokedMethod, args, state, invokeSuper) -> result.wrapper().wrap(() -> {
					final EntityContract entity = state.entity();
					final Locale locale = takesLocale ? (Locale) args[0] : null;
					if (optional && !(takesLocale ?
						entity.associatedDataAvailable(name, locale) : entity.associatedDataAvailable(name))) {
						return null;
					}
					final AssociatedDataValue data = (takesLocale ?
						entity.getAssociatedDataValue(name, locale) : entity.getAssociatedDataValue(name)).orElse(null);
					return result.adapt(readValue(data, result.valueType(), state.getReflectionLookup()));
				});
			}
		);
	}
}
