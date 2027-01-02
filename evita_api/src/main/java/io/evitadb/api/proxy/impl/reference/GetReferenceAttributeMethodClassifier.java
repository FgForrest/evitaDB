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

package io.evitadb.api.proxy.impl.reference;

import io.evitadb.api.exception.AttributeNotFoundException;
import io.evitadb.api.proxy.impl.SealedEntityReferenceProxyState;
import io.evitadb.api.proxy.impl.entity.GetterResult;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.annotation.Attribute;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.data.structure.ExistingReferenceBuilder;
import io.evitadb.api.requestResponse.data.structure.ReferenceDecorator;
import io.evitadb.api.requestResponse.data.structure.predicate.LocaleSerializablePredicate;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.function.ExceptionRethrowingBiFunction;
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
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import static io.evitadb.api.proxy.impl.ProxyUtils.getResolvedTypes;
import static io.evitadb.api.proxy.impl.entity.GetAttributeMethodClassifier.createDefaultValueProvider;
import static io.evitadb.dataType.EvitaDataTypes.toTargetType;
import static java.util.Optional.ofNullable;

/**
 * Identifies methods that are used to get attributes from an reference and provides their implementation.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class GetReferenceAttributeMethodClassifier extends DirectMethodClassification<Object, SealedEntityReferenceProxyState> {
	/**
	 * We may reuse singleton instance since advice is stateless.
	 */
	public static final GetReferenceAttributeMethodClassifier INSTANCE = new GetReferenceAttributeMethodClassifier();

	/**
	 * Tries to identify reference attribute request from the class field related to the constructor parameter.
	 *
	 * @param expectedType     class the constructor belongs to
	 * @param parameter        constructor parameter
	 * @param reflectionLookup reflection lookup
	 * @param entitySchema     entity schema
	 * @param referenceSchema  reference schema
	 * @return attribute name derived from the annotation if found
	 */
	@Nullable
	public static <T> ExceptionRethrowingBiFunction<EntityContract, ReferenceContract, Object> getExtractorIfPossible(
		@Nonnull Class<T> expectedType,
		@Nonnull Parameter parameter,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		// now we need to identify attribute schema that is being requested
		final AttributeSchemaContract attributeSchema = getAttributeSchema(
			expectedType, parameter, reflectionLookup, entitySchema, referenceSchema
		);
		// if not found, this method is not classified by this implementation
		if (attributeSchema == null) {
			return null;
		}
		final String name = attributeSchema.getName();
		final int decimalPlaces = attributeSchema.getIndexedDecimalPlaces();
		final Class<?>[] types = getResolvedTypes(parameter, expectedType);
		final Class<?> type = types[0];
		final UnaryOperator<Serializable> defaults = createDefaultValueProvider(attributeSchema, parameter.getType());
		final boolean collection = type == Collection.class || List.class.isAssignableFrom(type) ||
			Set.class.isAssignableFrom(type);
		final Class<?> element = types.length > 1 ? types[1] : Object.class;
		@SuppressWarnings("unchecked")
		final Class<? extends Serializable> valueType =
			(Class<? extends Serializable>) (collection ? element.arrayType() : type);
		final ExceptionRethrowingBiFunction<SealedEntity, ReferenceContract, Object> extractor;
		if (!attributeSchema.isLocalized()) {
			extractor = (entity, reference) ->
				toTargetType(defaults.apply(reference.getAttribute(name)), valueType, decimalPlaces);
		} else if (collection) {
			extractor = (entity, reference) -> getLocalizedAttributeAsObjectArray(
				name, valueType, decimalPlaces, defaults, entity, reference
			);
		} else {
			extractor = singleLocalizedResult(name, valueType, decimalPlaces, defaults);
		}
		return (entity, reference) -> {
			final boolean unavailable = !attributeAvailable(reference, name, null);
			final Object value = unavailable ?
				(type == boolean.class ? Boolean.FALSE : null) : extractor.apply((SealedEntity) entity, reference);
			return collection ? GetterResult.asCollection(type, (Object[]) value) : value;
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
		@Nonnull EntitySchemaContract entitySchema,
		@Nullable ReferenceSchemaContract referenceSchema
	) {
		final Attribute attributeInstance = reflectionLookup.getAnnotationInstanceForProperty(method, Attribute.class);
		final AttributeRef attributeRefInstance = reflectionLookup.getAnnotationInstanceForProperty(method, AttributeRef.class);
		final Function<String, AttributeSchemaContract> schemaLocator =
			attributeName -> ofNullable(referenceSchema)
				.flatMap(it -> it.getAttribute(attributeName))
				.orElseThrow(
					() -> referenceSchema == null ?
						new AttributeNotFoundException(attributeName, entitySchema) :
						new AttributeNotFoundException(attributeName, referenceSchema, entitySchema)
				);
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
		} else if (referenceSchema != null && !reflectionLookup.hasAnnotationInSamePackage(method, Attribute.class) && ClassUtils.isAbstract(method)) {
			final Optional<String> attributeName = ReflectionLookup.getPropertyNameFromMethodNameIfPossible(method.getName());
			return attributeName
				.flatMap(attrName -> referenceSchema.getAttributeByName(attrName, NamingConvention.CAMEL_CASE))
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
		@Nonnull Class<?> expectedClass,
		@Nonnull Parameter parameter,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull EntitySchemaContract entitySchema,
		@Nullable ReferenceSchemaContract referenceSchema
	) {
		final String parameterName = parameter.getName();
		final Attribute attributeInstance = reflectionLookup.getAnnotationInstanceForProperty(expectedClass, parameterName, Attribute.class);
		final AttributeRef attributeRefInstance = reflectionLookup.getAnnotationInstanceForProperty(expectedClass, parameterName, AttributeRef.class);
		final Function<String, AttributeSchemaContract> schemaLocator =
			attributeName -> ofNullable(referenceSchema)
				.flatMap(it -> it.getAttribute(attributeName))
				.orElseThrow(() -> referenceSchema == null ?
					new AttributeNotFoundException(attributeName, entitySchema) :
					new AttributeNotFoundException(attributeName, referenceSchema, entitySchema)
				);
		if (attributeInstance != null) {
			return schemaLocator.apply(
				attributeInstance.name().isBlank() ? parameterName : attributeInstance.name()
			);
		} else if (attributeRefInstance != null) {
			return schemaLocator.apply(
				attributeRefInstance.value().isBlank() ? parameterName : attributeRefInstance.value()
			);
		} else if (referenceSchema != null) {
			return referenceSchema.getAttributeByName(parameterName, NamingConvention.CAMEL_CASE)
				.orElse(null);
		} else {
			return null;
		}
	}

	/**
	 * Creates an implementation of the method returning an attribute as a requested type.
	 */
	@Nonnull
	private static ExceptionRethrowingBiFunction<SealedEntity, ReferenceContract, Object> singleLocalizedResult(
		@Nonnull String attributeName,
		@Nonnull Class<? extends Serializable> itemType,
		int indexedDecimalPlaces,
		@Nonnull UnaryOperator<Serializable> defaultValueProvider
	) {
		@SuppressWarnings("unchecked")
		final Class<? extends Serializable> requestedType = itemType.isArray() ?
			(Class<? extends Serializable>) itemType.getComponentType() : itemType;
		return (sealedEntity, reference) -> {
			final LocaleSerializablePredicate localePredicate = ((EntityDecorator) sealedEntity).getLocalePredicate();
			final Set<Locale> locales = localePredicate.getLocales();
			final Locale locale = locales != null && locales.size() == 1 ? locales.iterator().next() : localePredicate.getImplicitLocale();

			if (locale == null && locales != null && locales.isEmpty()) {
				if (itemType.isArray()) {
					final Set<Locale> translations = sealedEntity.getAttributeLocales();
					final Serializable[] values =
						(Serializable[]) Array.newInstance(requestedType, translations.size());
					int index = 0;
					for (final Locale translation : translations) {
						final Serializable value = reference.getAttribute(attributeName, translation, requestedType);
						values[index++] = toTargetType(
							defaultValueProvider.apply(value), requestedType, indexedDecimalPlaces
						);
					}
					return values;
				} else {
					throw new EvitaInvalidUsageException(
						"Cannot initialize reference `" + reference.getReferenceName() + "` attribute `" + attributeName + "` " +
							"in a constructor as a single value since " +
							"it could localized to multiple locales and no locale was requested when fetching the entity!"
					);
				}
			} else if (locale != null) {
				// noinspection unchecked
				return toTargetType(
					reference.getAttribute(
						attributeName,
						locale,
						requestedType
					),
					requestedType,
					indexedDecimalPlaces
				);
			} else {
				return itemType == boolean.class ? Boolean.FALSE : null;
			}
		};
	}

	/**
	 * Resolves the used locale(s) and retrieves reference attribute as array of objects.
	 */
	@Nullable
	private static Object[] getLocalizedAttributeAsObjectArray(
		@Nonnull String attributeName,
		@Nonnull Class<? extends Serializable> itemType,
		int indexedDecimalPlaces,
		@Nonnull UnaryOperator<Serializable> defaultValueProvider,
		@Nonnull SealedEntity sealedEntity,
		@Nonnull ReferenceContract reference
	) {
		final LocaleSerializablePredicate localePredicate = ((EntityDecorator) sealedEntity).getLocalePredicate();
		final Set<Locale> locales = localePredicate.getLocales();
		final Locale locale = locales != null && locales.size() == 1 ? locales.iterator().next() : localePredicate.getImplicitLocale();

		final Object[] resultValue;
		if (locale == null && locales != null && locales.isEmpty()) {
			if (itemType.isArray()) {
				final Set<Locale> translations = sealedEntity.getAttributeLocales();
				@SuppressWarnings("unchecked")
				final Class<? extends Serializable> component =
					(Class<? extends Serializable>) itemType.getComponentType();
				resultValue = (Serializable[]) Array.newInstance(component, translations.size());
				int index = 0;
				for (final Locale translation : translations) {
					final Serializable value = reference.getAttribute(attributeName, translation, component);
					resultValue[index++] = defaultValueProvider.apply(
						toTargetType(value, component, indexedDecimalPlaces)
					);
				}
			} else {
				throw new EvitaInvalidUsageException(
					"Cannot initialize reference `" + reference.getReferenceName() + "` attribute `" + attributeName + "` " +
						"in a constructor as a single value since " +
						"it could localized to multiple locales and no locale was requested when fetching the entity!"
				);
			}
		} else if (locale != null) {
			// noinspection rawtypes,unchecked
			resultValue = (Object[]) toTargetType(
				defaultValueProvider.apply(
					reference.getAttribute(
						attributeName,
						locale,
						(Class) itemType.getComponentType()
					)
				),
				(Class) itemType.getComponentType(),
				indexedDecimalPlaces
			);
		} else {
			return null;
		}
		return resultValue;
	}

	/**
	 * Checks whether a getter can read its reference attribute in the requested context.
	 *
	 * @param reference the reference being read
	 * @param attributeName the attribute to read
	 * @param locale the explicit locale, or null to use the reference's context
	 * @return whether the read can use the fetched attribute data
	 */
	private static boolean attributeAvailable(
		@Nonnull ReferenceContract reference,
		@Nonnull String attributeName,
		@Nullable Locale locale
	) {
		if (reference instanceof ExistingReferenceBuilder builder) {
			// the builder itself claims that all attributes are available
			return attributeAvailable(builder.getBaseReference(), attributeName, locale) ||
				attributeAvailable(SealedEntityReferenceProxyState.copyReference(builder), attributeName, locale);
		}
		if (locale == null) {
			return reference.attributeAvailable(attributeName);
		}
		if (reference.attributeAvailable(attributeName, locale)) {
			return true;
		}
		// The decorator also accepts its resolved locale for reads.
		return reference instanceof ReferenceDecorator decorator &&
			locale.equals(decorator.getAttributePredicate().getLocale()) &&
			reference.attributeAvailable(attributeName);
	}

	public GetReferenceAttributeMethodClassifier() {
		super(
			"getReferencedAttribute",
			(method, proxyState) -> {
				if (!GetterResult.accepts(method)) {
					return null;
				}
				final ReferenceSchemaContract referenceSchema = proxyState.getReferenceSchema();
				final AttributeSchemaContract attributeSchema = getAttributeSchema(
					method, proxyState.getReflectionLookup(),
					proxyState.getEntitySchema(),
					referenceSchema
				);
				// if not found, this method is not classified by this implementation
				if (attributeSchema == null) {
					return null;
				}
				final GetterResult result = GetterResult.resolve(method, proxyState.getProxyClass());
				final boolean takesLocale = method.getParameterCount() == 1;
				final String name = attributeSchema.getName();
				final int decimalPlaces = attributeSchema.getIndexedDecimalPlaces();
				final UnaryOperator<Serializable> defaults =
					createDefaultValueProvider(attributeSchema, method.getReturnType());
				final boolean localized = attributeSchema.isLocalized();
				Assert.isTrue(
					localized || !takesLocale,
					"Non-localized attribute `" + name + "`" +
						(referenceSchema == null ? "" : " of reference `" + referenceSchema.getName() + "`") +
						" must not have a locale parameter!"
				);
				return (proxy, invokedMethod, args, state, invokeSuper) -> result.wrapper().wrap(() -> {
					final ReferenceContract reference = state.getReference();
					final Locale locale = takesLocale ? (Locale) args[0] : null;
					if (!attributeAvailable(reference, name, locale)) {
						// Let the fetched reference report the missing context to the result wrapper.
						final ReferenceContract fetched = SealedEntityReferenceProxyState.copyReference(reference);
						return locale == null ? fetched.getAttribute(name) : fetched.getAttribute(name, locale);
					}
					final Serializable value = takesLocale ?
						reference.getAttribute(name, locale) : reference.getAttribute(name);
					return result.adapt(toTargetType(defaults.apply(value), result.valueType(), decimalPlaces));
				});
			}
		);
	}
}
