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

import io.evitadb.api.exception.AttributeNotFoundException;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.proxy.impl.ProxyUtils;
import io.evitadb.api.proxy.impl.ProxyUtils.OptionalProducingOperator;
import io.evitadb.api.proxy.impl.ProxyUtils.ResultWrapper;
import io.evitadb.api.proxy.impl.SealedEntityProxyState;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.annotation.Attribute;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.data.structure.ExistingEntityBuilder;
import io.evitadb.api.requestResponse.data.structure.predicate.AttributeValueSerializablePredicate;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.function.ExceptionRethrowingFunction;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ClassUtils;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.NamingConvention;
import io.evitadb.utils.ReflectionLookup;
import one.edee.oss.proxycian.DirectMethodClassification;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import static io.evitadb.api.proxy.impl.ProxyUtils.getResolvedTypes;
import static io.evitadb.dataType.EvitaDataTypes.toTargetType;
import static java.util.Optional.ofNullable;

/**
 * Identifies methods that are used to get attributes from an entity and provides their implementation.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class GetAttributeMethodClassifier extends DirectMethodClassification<Object, SealedEntityProxyState> {
	/**
	 * We may reuse singleton instance since advice is stateless.
	 */
	public static final GetAttributeMethodClassifier INSTANCE = new GetAttributeMethodClassifier();

	/**
	 * @param attribute fetched attribute, possibly removed by a pending edit
	 * @return the stored value or null so the schema default can apply
	 */
	@Nullable
	private static Serializable existingValue(@Nullable AttributeValue attribute) {
		return attribute != null && attribute.exists() ? attribute.value() : null;
	}

	/**
	 * Provides default value (according to a schema or implicit rules) instead of null.
	 */
	@Nonnull
	public static UnaryOperator<Serializable> createDefaultValueProvider(@Nonnull AttributeSchemaContract attributeSchema, @Nonnull Class<?> returnType) {
		final Serializable defaultValue = attributeSchema.getDefaultValue() == null && returnType == boolean.class ?
			Boolean.FALSE : attributeSchema.getDefaultValue();
		return defaultValue == null ? UnaryOperator.identity() : value -> value == null ? defaultValue : value;
	}

	/**
	 * Tries to identify attribute name from the class field related to the constructor parameter.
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

		@SuppressWarnings("unchecked")
		final Class<? extends Serializable> itemType =
			(Class<? extends Serializable>) (resolvedTypes.length > 1 ? resolvedTypes[1] : resolvedTypes[0]);
		final AttributeSchemaContract attributeSchema = getAttributeSchema(
			expectedType, parameter,
			itemType,
			reflectionLookup,
			schema
		);

		if (attributeSchema == null) {
			return null;
		}
		final String name = attributeSchema.getName();
		final int decimalPlaces = attributeSchema.getIndexedDecimalPlaces();
		final UnaryOperator<Serializable> defaults = createDefaultValueProvider(attributeSchema, itemType);
		final boolean localized = attributeSchema.isLocalized();
		final boolean array = attributeSchema.getType().isArray();
		if (array && !parameterType.isArray()) {
			if (parameterType != Set.class && parameterType != List.class && parameterType != Collection.class) {
				throw new EntityClassInvalidException(
					expectedType, "Unsupported type `" + parameterType + "` for array attribute `" + name +
						"` in entity `" + schema.getName() + "` for parameter `" + parameterName + "`!"
				);
			}
			Assert.isTrue(
				resolvedTypes.length == 2,
				"Parameter `" + parameterName + "` in constructor class `" + expectedType + "` requires a generic type!"
			);
			return entity -> {
				if (localized) {
					requireLocaleForLocalizedArray(entity, name);
				}
				final Locale locale = localized ? getRequestedLocale(entity) : null;
				final boolean available = localized ?
					locale != null && entity.attributeAvailable(name, locale) : entity.attributeAvailable(name);
				if (!available) {
					return GetterResult.asCollection(parameterType, null);
				}
				final Optional<AttributeValue> attribute = localized ?
					entity.getAttributeValue(name, locale) : entity.getAttributeValue(name);
				final Serializable[] values = (Serializable[]) defaults.apply(
					existingValue(attribute.orElse(null))
				);
				if (values == null) {
					return GetterResult.asCollection(parameterType, null);
				}
				if (parameterType == Set.class) {
					final Set<Serializable> converted = CollectionUtils.createHashSet(values.length);
					for (final Serializable value : values) {
						converted.add(toTargetType(value, itemType, decimalPlaces));
					}
					return converted;
				}
				final List<Serializable> converted = new ArrayList<>(values.length);
				for (final Serializable value : values) {
					converted.add(toTargetType(value, itemType, decimalPlaces));
				}
				return Collections.unmodifiableList(converted);
			};
		}
		if (parameterType.isEnum()) {
			return localized ?
				entity -> getLocalizedAttributeAsAnEnum(entity, name, parameterType, defaults) :
				entity -> getAttributeAsAnEnum(entity, name, parameterType, defaults);
		}
		if (!localized) {
			return entity -> getAttributeAsSingleValue(entity, name, parameterType, decimalPlaces, defaults);
		}
		return entity -> {
			if (array) {
				requireLocaleForLocalizedArray(entity, name);
			}
			return getLocalizedAttributeAsSingleValue(entity, name, parameterType, decimalPlaces, defaults);
		};
	}

	/**
	 * Retrieves appropriate attribute schema from the annotations on the method. If no Evita annotation is found
	 * it tries to match the attribute name by the name of the method.
	 */
	@Nullable
	public static AttributeSchemaContract getAttributeSchema(
		@Nonnull Method method,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull EntitySchemaContract entitySchema
	) {
		final Attribute attributeInstance = reflectionLookup.getAnnotationInstanceForProperty(method, Attribute.class);
		final AttributeRef attributeRefInstance = reflectionLookup.getAnnotationInstanceForProperty(method, AttributeRef.class);
		final Function<String, AttributeSchemaContract> schemaLocator = attributeName -> entitySchema.getAttribute(attributeName)
			.orElseThrow(() -> new AttributeNotFoundException(attributeName, entitySchema));
		if (attributeInstance != null) {
			return schemaLocator.apply(
				ofNullable(attributeInstance.name())
					.filter(it -> !it.isBlank())
					.orElseGet(() -> ReflectionLookup.getPropertyNameFromMethodName(method.getName()))
			);
		} else if (attributeRefInstance != null) {
			return schemaLocator.apply(
				ofNullable(attributeRefInstance.value())
					.filter(it -> !it.isBlank())
					.orElseGet(() -> ReflectionLookup.getPropertyNameFromMethodName(method.getName()))
			);
		} else if (!reflectionLookup.hasAnnotationForPropertyInSamePackage(method, Attribute.class) && ClassUtils.isAbstract(method)) {
			final Optional<String> attributeName = ReflectionLookup.getPropertyNameFromMethodNameIfPossible(method.getName());
			return attributeName
				.flatMap(attrName -> entitySchema.getAttributeByName(attrName, NamingConvention.CAMEL_CASE))
				.orElse(null);
		} else {
			return null;
		}
	}

	/**
	 * Retrieves appropriate attribute schema from the annotations on the method. If no Evita annotation is found
	 * it tries to match the attribute name by the name of the method.
	 */
	@Nullable
	private static AttributeSchemaContract getAttributeSchema(
		@Nonnull Class<?> expectedType,
		@Nonnull Parameter parameter,
		@Nonnull Class<?> itemType,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull EntitySchemaContract entitySchema
	) {
		final String parameterName = parameter.getName();
		final Attribute attributeInstance = reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, Attribute.class);
		final AttributeRef attributeRefInstance = reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, AttributeRef.class);
		final Function<String, AttributeSchemaContract> schemaLocator = attributeName -> entitySchema.getAttribute(attributeName)
			.orElse(null);
		if (attributeInstance != null) {
			return schemaLocator.apply(attributeInstance.name().isBlank() ? parameterName : attributeInstance.name());
		} else if (attributeRefInstance != null) {
			return schemaLocator.apply(
				attributeRefInstance.value().isBlank() ? parameterName : attributeRefInstance.value()
			);
		} else if (!reflectionLookup.hasAnnotationInSamePackage(expectedType, parameter, Attribute.class) &&
			(EvitaDataTypes.isSupportedTypeOrItsArray(itemType) || itemType.isEnum())) {
			return schemaLocator.apply(parameterName);
		} else {
			return null;
		}
	}

	/**
	 * Retrieves the requested locale from the given entity, if applicable.
	 *
	 * @param entity the entity from which the requested locale is to be retrieved;
	 *               must not be null
	 * @return the requested locale if available, or null if the entity does not have a requested locale
	 */
	@Nullable
	private static Locale getRequestedLocale(@Nonnull EntityContract entity) {
		if (entity instanceof EntityDecorator entityDecorator) {
			return entityDecorator.getRequestedLocale();
		} else if (entity instanceof ExistingEntityBuilder entityBuilder) {
			return entityBuilder.getRequestedLocale();
		}
		return null;
	}

	/**
	 * Checks whether an optional getter can read its attribute in the requested context.
	 *
	 * @param entity the entity being read
	 * @param attributeName the attribute to read
	 * @param locale the locale to read, or null for a non-localized lookup
	 * @return whether the read can use the fetched attribute data
	 */
	private static boolean attributeAvailable(
		@Nonnull EntityContract entity,
		@Nonnull String attributeName,
		@Nullable Locale locale
	) {
		if (locale == null) {
			return entity.attributeAvailable(attributeName);
		}
		if (entity.attributeAvailable(attributeName, locale)) {
			return true;
		}
		// The decorator also accepts its resolved locale for reads.
		final AttributeValueSerializablePredicate predicate =
			entity instanceof EntityDecorator decorator ? decorator.getAttributePredicate() :
				entity instanceof ExistingEntityBuilder builder ? builder.getAttributePredicate() : null;
		return predicate != null && locale.equals(predicate.getLocale()) && entity.attributeAvailable(attributeName);
	}

	/**
	 * Reports missing context when a localized getter cannot choose a translation.
	 *
	 * @param entity the entity being read
	 * @param attributeName the localized attribute
	 * @param declaresMissingContext whether the getter expects missing context to be reported
	 * @param resultWrapper the wrapper for the getter's empty value
	 * @return the getter's empty value when it does not declare missing context
	 * @throws ContextMissingException when the getter declares it
	 */
	@Nullable
	private static Object readWithoutLocale(
		@Nonnull EntityContract entity,
		@Nonnull String attributeName,
		boolean declaresMissingContext,
		@Nonnull ResultWrapper resultWrapper
	) {
		if (declaresMissingContext) {
			throw entity.attributeAvailable(attributeName) ?
				ContextMissingException.localeForAttributeContextMissing(attributeName) :
				ContextMissingException.attributeContextMissing(attributeName);
		}
		return resultWrapper.wrap(() -> null);
	}

	/**
	 * Determines if multiple locales are requested for the given entity.
	 *
	 * @param entity the entity to check, must not be null
	 * @return true if multiple locales are requested, false otherwise
	 */
	private static boolean isMultipleLocalesRequested(@Nonnull EntityContract entity) {
		if (entity instanceof EntityDecorator entityDecorator) {
			return entityDecorator.isMultipleLocalesRequested();
		} else if (entity instanceof ExistingEntityBuilder entityBuilder) {
			return entityBuilder.isMultipleLocalesRequested();
		}
		return false;
	}

	/**
	 * Rejects collapsing translations of an array attribute into a single array or collection.
	 *
	 * @param entity the entity being read
	 * @param attributeName the localized array attribute
	 */
	private static void requireLocaleForLocalizedArray(@Nonnull EntityContract entity, @Nonnull String attributeName) {
		if (getRequestedLocale(entity) == null && isMultipleLocalesRequested(entity) &&
			entity.attributeAvailable(attributeName)) {
			throw new EvitaInvalidUsageException(
				"Cannot initialize array attribute `" + attributeName + "` in a constructor because concatenating " +
					"arrays from multiple locales would lose their associated locale!"
			);
		}
	}

	/**
	 * Returns an attribute value converted to a requestedType.
	 *
	 * @param entity               entity
	 * @param attributeName        attribute name
	 * @param requestedType        requested type
	 * @param indexedDecimalPlaces indexed decimal places
	 * @param defaultValueProvider default value provider
	 * @return attribute value converted to a requestedType
	 */
	@SuppressWarnings("rawtypes")
	@Nullable
	private static Serializable getAttributeAsSingleValue(
		@Nonnull EntityContract entity,
		@Nonnull String attributeName,
		@Nonnull Class requestedType,
		int indexedDecimalPlaces,
		@Nonnull UnaryOperator<Serializable> defaultValueProvider
	) {
		if (entity.attributeAvailable(attributeName)) {
			//noinspection unchecked
			return EvitaDataTypes.toTargetType(
				defaultValueProvider.apply(
					existingValue(entity.getAttributeValue(attributeName).orElse(null))
				),
				requestedType,
				indexedDecimalPlaces
			);
		} else {
			// Apply the schema default only after reading a fetched attribute.
			return boolean.class.equals(requestedType) ? false : null;
		}
	}

	/**
	 * Returns a localized attribute value converted to a requestedType.
	 *
	 * @param entity               entity
	 * @param attributeName        attribute name
	 * @param requestedType        requested type
	 * @param indexedDecimalPlaces indexed decimal places
	 * @param defaultValueProvider default value provider
	 * @return attribute value converted to a requestedType
	 */
	@SuppressWarnings("rawtypes")
	@Nullable
	private static Serializable getLocalizedAttributeAsSingleValue(
		@Nonnull EntityContract entity,
		@Nonnull String attributeName,
		@Nonnull Class requestedType,
		int indexedDecimalPlaces,
		@Nonnull UnaryOperator<Serializable> defaultValueProvider
	) {
		final Locale locale = getRequestedLocale(entity);
		if (locale == null && isMultipleLocalesRequested(entity) && entity.attributeAvailable(attributeName)) {
			if (requestedType.isArray()) {
				final Set<Locale> locales = entity.getAttributeLocales();
				final Class<? extends Serializable> component = requestedType.getComponentType();
				final Serializable[] values = (Serializable[]) Array.newInstance(component, locales.size());
				int index = 0;
				for (final Locale translation : locales) {
					final AttributeValue attribute = entity.getAttributeValue(attributeName, translation).orElse(null);
					final Serializable value = existingValue(attribute);
					values[index++] = toTargetType(defaultValueProvider.apply(value), component, indexedDecimalPlaces);
				}
				return values;
			} else {
				throw new EvitaInvalidUsageException(
					"Cannot initialize attribute `" + attributeName + "` in a constructor as a single value since " +
						"it could be localized to multiple locales and no locale was requested when fetching the entity!"
				);
			}
		} else if (locale != null && entity.attributeAvailable(attributeName, locale)) {
			//noinspection unchecked
			return toTargetType(
				defaultValueProvider.apply(
					existingValue(entity.getAttributeValue(attributeName, locale).orElse(null))
				),
				requestedType,
				indexedDecimalPlaces
			);
		} else {
			// Apply the schema default only after reading a fetched attribute.
			return boolean.class.equals(requestedType) ? false : null;
		}
	}

	/**
	 * Returns an attribute value converted to a requested enum.
	 *
	 * @param entity               entity
	 * @param attributeName        attribute name
	 * @param parameterType        requested enum type
	 * @param defaultValueProvider default value provider
	 * @return attribute value converted to a requested enum
	 */
	@SuppressWarnings({"rawtypes", "unchecked"})
	@Nullable
	private static Enum<?> getAttributeAsAnEnum(
		@Nonnull EntityContract entity,
		@Nonnull String attributeName,
		@Nonnull Class parameterType,
		@Nonnull UnaryOperator<Serializable> defaultValueProvider
	) {
		if (entity.attributeAvailable(attributeName)) {
			final String enumName = (String) defaultValueProvider.apply(
				existingValue(entity.getAttributeValue(attributeName).orElse(null))
			);
			return enumName == null ? null : Enum.valueOf(parameterType, enumName);
		} else {
			return null;
		}
	}

	/**
	 * Returns a localized attribute value converted to a requested enum.
	 *
	 * @param entity               entity
	 * @param attributeName        attribute name
	 * @param parameterType        requested enum type
	 * @param defaultValueProvider default value provider
	 * @return attribute value converted to a requested enum
	 */
	@SuppressWarnings({"rawtypes", "unchecked"})
	@Nullable
	private static Enum<?> getLocalizedAttributeAsAnEnum(
		@Nonnull EntityContract entity,
		@Nonnull String attributeName,
		@Nonnull Class parameterType,
		@Nonnull UnaryOperator<Serializable> defaultValueProvider
	) {
		final Locale locale = getRequestedLocale(entity);
		if (locale == null && isMultipleLocalesRequested(entity) && entity.attributeAvailable(attributeName)) {
			throw new EvitaInvalidUsageException(
				"Cannot initialize attribute `" + attributeName + "` in a constructor as a single enum value since " +
					"it could be localized to multiple locales, and none or multiple locales was requested when fetching the entity!"
			);
		} else if (locale != null && entity.attributeAvailable(attributeName, locale)) {
			final String enumName = (String) defaultValueProvider.apply(
				existingValue(entity.getAttributeValue(attributeName, locale).orElse(null))
			);
			return enumName == null ? null : Enum.valueOf(parameterType, enumName);
		} else {
			return null;
		}
	}

	public GetAttributeMethodClassifier() {
		super(
			"getAttribute",
			(method, proxyState) -> {
				if (!GetterResult.accepts(method)) {
					return null;
				}
				final AttributeSchemaContract attributeSchema = getAttributeSchema(
					method, proxyState.getReflectionLookup(),
					proxyState.getEntitySchema()
				);
				// if not found, this method is not classified by this implementation
				if (attributeSchema == null) {
					return null;
				}
				final GetterResult result = GetterResult.resolve(method, proxyState.getProxyClass());
				final boolean takesLocale = method.getParameterCount() == 1;
				final boolean optional = result.wrapper() instanceof OptionalProducingOperator;
				final String name = attributeSchema.getName();
				final int decimalPlaces = attributeSchema.getIndexedDecimalPlaces();
				final UnaryOperator<Serializable> defaults =
					createDefaultValueProvider(attributeSchema, method.getReturnType());
				final boolean localized = attributeSchema.isLocalized();
				Assert.isTrue(
					localized || !takesLocale,
					"Non-localized attribute `" + name + "` must not have a locale parameter!"
				);
				final boolean declaresMissingContext = ProxyUtils.declaresMissingContext(method);
				return (proxy, invokedMethod, args, state, invokeSuper) -> {
					final EntityContract entity = state.entity();
					final Locale locale = takesLocale ? (Locale) args[0] :
						localized ? getRequestedLocale(entity) : null;
					if (localized && !takesLocale && locale == null) {
						return readWithoutLocale(entity, name, declaresMissingContext, result.wrapper());
					}
					return result.wrapper().wrap(() -> {
						if (optional && !attributeAvailable(entity, name, locale)) {
							return null;
						}
						final Serializable value = localized ? entity.getAttribute(name, locale) :
							existingValue(entity.getAttributeValue(name).orElse(null));
						return result.adapt(toTargetType(defaults.apply(value), result.valueType(), decimalPlaces));
					});
				};
			}
		);
	}
}
