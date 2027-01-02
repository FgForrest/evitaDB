/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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
import io.evitadb.api.proxy.impl.SealedEntityProxyState;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.schema.AssociatedDataSchemaContract;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.data.ComplexDataObjectConverter;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ReflectionLookup;
import one.edee.oss.proxycian.CurriedMethodContextInvocationHandler;
import one.edee.oss.proxycian.DirectMethodClassification;
import one.edee.oss.proxycian.utils.GenericsUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Function;

import static io.evitadb.api.proxy.impl.MethodArgumentsParser.parseArguments;
import static io.evitadb.api.proxy.impl.entity.GetAssociatedDataMethodClassifier.getAssociatedDataSchema;
import static io.evitadb.api.proxy.impl.entityBuilder.EntityBuilderAdvice.editorMutation;

/**
 * Identifies methods that are used to set entity associated data into an entity and provides their implementation.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class SetAssociatedDataMethodClassifier extends DirectMethodClassification<Object, SealedEntityProxyState> {
	/**
	 * We may reuse singleton instance since advice is stateless.
	 */
	public static final SetAssociatedDataMethodClassifier INSTANCE = new SetAssociatedDataMethodClassifier();

	/**
	 * Method returns conversion function for associated data.
	 *
	 * @param proxyClass           proxy class
	 * @param valueParameter       value parameter
	 * @param associatedSchemaType associated schema type
	 * @return conversion function
	 */
	@Nonnull
	private static Function<Serializable, Serializable> getConverterFunction(
		@Nonnull Class<?> proxyClass,
		@Nonnull Parameter valueParameter,
		@Nonnull Class<? extends Serializable> associatedSchemaType
	) {
		final Function<Serializable, Serializable> converterFct;
		if (ComplexDataObject.class.equals(associatedSchemaType)) {
			if (Collection.class.isAssignableFrom(valueParameter.getType())) {
				final Class<?> collectionType = GenericsUtils.getGenericTypeFromCollection(proxyClass, valueParameter.getParameterizedType());
				final Object[] exampleArray = (Object[]) Array.newInstance(collectionType, 0);
				converterFct = it -> {
					final Collection<?> argument = (Collection<?>) it;
					return ComplexDataObjectConverter.getSerializableForm(argument.toArray(exampleArray));
				};
			} else {
				converterFct = ComplexDataObjectConverter::getSerializableForm;
			}
		} else {
			converterFct = it -> EvitaDataTypes.toTargetType(it, associatedSchemaType);
		}
		return converterFct;
	}

	/**
	 * Sets the value of the specified associated data using a single value.
	 *
	 * @param associatedDataName The name of the associated data to be set.
	 * @param valueConverter     A function that converts the value to the target type.
	 * @param theState           The proxy state.
	 * @param value              The value to be set.
	 */
	private static void setAssociatedDataAsValue(
		@Nonnull String associatedDataName,
		@Nonnull Function<Serializable, Serializable> valueConverter,
		@Nonnull SealedEntityProxyState theState,
		@Nullable Object value
	) {
		final EntityBuilder entityBuilder = theState.entityBuilder();
		if (value == null) {
			entityBuilder.removeAssociatedData(associatedDataName);
		} else {
			entityBuilder.setAssociatedData(
				associatedDataName,
				valueConverter.apply((Serializable) value)
			);
		}
	}

	/**
	 * @param items values supplied by the editor
	 * @param type stored element type
	 * @param converter conversion for each element
	 * @return typed array as a single value so the builder treats an empty array as removal
	 */
	@Nonnull
	private static Serializable convertItems(
		@Nonnull Collection<?> items, @Nonnull Class<? extends Serializable> type,
		@Nonnull Function<Serializable, Serializable> converter
	) {
		final Serializable[] values = (Serializable[]) Array.newInstance(type, items.size());
		int index = 0;
		for (final Object item : items) {
			values[index++] = converter.apply((Serializable) item);
		}
		return values;
	}

	/**
	 * Sets the value of the specified associated data using an array value.
	 *
	 * @param associatedDataName The name of the associated data to be set.
	 * @param valueConverter     A function that converts the value to the target type.
	 * @param theState           The proxy state.
	 * @param value              The value to be set.
	 */
	private static void setAssociatedDataAsCollection(
		@Nonnull String associatedDataName,
		@Nonnull Function<Serializable, Serializable> valueConverter,
		@Nonnull Class<? extends Serializable> plainType,
		@Nonnull SealedEntityProxyState theState,
		@Nullable Object value
	) {
		final EntityBuilder entityBuilder = theState.entityBuilder();
		if (value == null) {
			entityBuilder.removeAssociatedData(associatedDataName);
		} else {
			entityBuilder.setAssociatedData(
				associatedDataName,
				convertItems((Collection<?>) value, plainType, valueConverter)
			);
		}
	}

	/**
	 * Sets the localized associated data value from a single value.
	 *
	 * @param valueParameterPosition  The index of the value parameter among the method parameters
	 * @param localeParameterPosition The index of the Locale parameter among the method parameters
	 * @param associatedDataName      The name of the associated data to be set
	 * @param valueConverter          The lambda function that converts the value to the target type
	 * @param args                    The array of method arguments
	 * @param theState                The SealedEntityProxyState object
	 */
	private static void setLocalizedAssociatedDataAsValue(
		int valueParameterPosition,
		int localeParameterPosition,
		@Nonnull String associatedDataName,
		@Nonnull Function<Serializable, Serializable> valueConverter,
		@Nonnull Object[] args,
		@Nonnull SealedEntityProxyState theState
	) {
		final Object value = args[valueParameterPosition];
		final Locale locale = (Locale) args[localeParameterPosition];
		Assert.notNull(locale, "Locale must not be null!");
		final EntityBuilder entityBuilder = theState.entityBuilder();
		if (value == null) {
			entityBuilder.removeAssociatedData(associatedDataName, locale);
		} else {
			entityBuilder.setAssociatedData(
				associatedDataName, locale,
				valueConverter.apply((Serializable) value)
			);
		}
	}

	/**
	 * Sets the localized associated data as a collection value and returns the proxy object.
	 *
	 * @param valueParameterPosition  The index of the value parameter among the method parameters.
	 * @param localeParameterPosition The index of the Locale parameter among the method parameters.
	 * @param associatedDataName      The name of the associated data to be set.
	 * @param valueConverter          A lambda function that converts the value to the target type.
	 * @param plainType               The expected type of the attribute.
	 * @param args                    The arguments passed to the method.
	 * @param theState                The SealedEntityProxyState object containing the entity state.
	 */
	private static void setLocalizedAssociatedDataAsCollection(
		int valueParameterPosition,
		int localeParameterPosition,
		@Nonnull String associatedDataName,
		@Nonnull Function<Serializable, Serializable> valueConverter,
		@Nonnull Class<? extends Serializable> plainType,
		@Nonnull Object[] args,
		@Nonnull SealedEntityProxyState theState
	) {
		final Object value = args[valueParameterPosition];
		final Locale locale = (Locale) args[localeParameterPosition];
		Assert.notNull(locale, "Locale must not be null!");
		final EntityBuilder entityBuilder = theState.entityBuilder();
		if (value == null) {
			entityBuilder.removeAssociatedData(associatedDataName, locale);
		} else {
			entityBuilder.setAssociatedData(
				associatedDataName, locale,
				convertItems((Collection<?>) value, plainType, valueConverter)
			);
		}
	}

	/**
	 * Removes localized associatedData from the entity.
	 *
	 * @param associatedDataName name of the associated data to be set
	 * @param args               method arguments
	 * @param theState           proxy state
	 */
	private static void removeLocalizedAssociatedData(
		@Nonnull String associatedDataName,
		@Nonnull Object[] args,
		@Nonnull SealedEntityProxyState theState
	) {
		final Locale locale = (Locale) args[0];
		Assert.notNull(locale, "Locale must not be null!");
		final EntityBuilder entityBuilder = theState.entityBuilder();
		entityBuilder.removeAssociatedData(associatedDataName, locale);
	}

	/**
	 * Removes localized associated data from the entity and returns its value.
	 *
	 * @param associatedDataName name of the associated data to be set
	 * @param args               method arguments
	 * @param theState           proxy state
	 */
	@Nullable
	private static Serializable removeLocalizedAssociatedDataAndReturnIt(
		@Nonnull String associatedDataName,
		@Nonnull Object[] args,
		@Nonnull SealedEntityProxyState theState
	) {
		final Locale locale = (Locale) args[0];
		Assert.notNull(locale, "Locale must not be null!");
		final EntityBuilder entityBuilder = theState.entityBuilder();
		final Serializable associatedDataToRemove = entityBuilder.getAssociatedData(associatedDataName, locale);
		if (associatedDataToRemove != null) {
			entityBuilder.removeAssociatedData(associatedDataName, locale);
			return associatedDataToRemove;
		} else {
			return null;
		}
	}

	/**
	 * Removes  associated data from the entity.
	 *
	 * @param associatedDataName name of the associated data to be set
	 * @param theState           proxy state
	 */
	private static void removeAssociatedData(
		@Nonnull String associatedDataName,
		@Nonnull SealedEntityProxyState theState
	) {
		final EntityBuilder entityBuilder = theState.entityBuilder();
		entityBuilder.removeAssociatedData(associatedDataName);
	}

	/**
	 * Removes  associated data from the entity and returns its value.
	 *
	 * @param associatedDataName name of the associated data to be set
	 * @param theState           proxy state
	 */
	@Nullable
	private static Serializable removeAssociatedDataAndReturnIt(
		@Nonnull String associatedDataName,
		@Nonnull SealedEntityProxyState theState
	) {
		final EntityBuilder entityBuilder = theState.entityBuilder();
		final Serializable associatedDataToRemove = entityBuilder.getAssociatedData(associatedDataName);
		if (associatedDataToRemove != null) {
			entityBuilder.removeAssociatedData(associatedDataName);
			return associatedDataToRemove;
		} else {
			return null;
		}
	}

	/** Classifies associated data setters and removals once per editor method. */
	public SetAssociatedDataMethodClassifier() {
		super(
			"setAssociatedData",
			(method, state) -> parseArguments(
				method,
				type -> Serializable.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type)
			).map(arguments -> classify(method, state, arguments)).orElse(null)
		);
	}

	/**
	 * Resolves the schema and validates the locale before selecting a handler.
	 *
	 * @param method editor method
	 * @param state editor supplying the schema
	 * @param arguments positions of the value and optional locale
	 * @return the handler, or null when the method does not refer to associated data
	 */
	@Nullable
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> classify(
		@Nonnull Method method, @Nonnull SealedEntityProxyState state, @Nonnull ParsedArguments arguments
	) {
		final AssociatedDataSchemaContract schema = getAssociatedDataSchema(
			method, state.getReflectionLookup(), state.getEntitySchema()
		);
		if (schema == null) {
			return null;
		}
		final String name = schema.getName();
		final boolean localized = schema.isLocalized();
		final boolean remove = method.isAnnotationPresent(RemoveWhenExists.class);
		if (localized) {
			Assert.isTrue(
				arguments.localeParameterPosition().isPresent(),
				"localized associated data `" + name + "` must have a locale parameter!"
			);
		} else {
			Assert.isTrue(
				method.getParameterCount() == (remove ? 0 : 1),
				"Non-localized associated data `" + name + "` must not have a locale parameter!"
			);
		}

		final Class<?> proxyClass = state.getProxyClass();
		final boolean fluent = method.getReturnType() == proxyClass;
		if (remove) {
			if (fluent || method.getReturnType() == void.class) {
				return localized ?
					editorMutation(fluent, (args, editor) -> removeLocalizedAssociatedData(name, args, editor)) :
					editorMutation(fluent, (args, editor) -> removeAssociatedData(name, editor));
			}
			final BiFunction<Serializable, ReflectionLookup, Object> convert = removalConverter(
				method, proxyClass, schema
			);
			return (proxy, invoked, args, editor, invokeSuper) -> {
				final Serializable removed = localized ?
					removeLocalizedAssociatedDataAndReturnIt(name, args, editor) :
					removeAssociatedDataAndReturnIt(name, editor);
				return removed == null ? null : convert.apply(removed, editor.getReflectionLookup());
			};
		}

		final int position = arguments.valueParameterPosition();
		final int locale = arguments.localeParameterPosition().orElse(-1);
		final Parameter parameter = method.getParameters()[position];
		final Class<? extends Serializable> type = schema.getPlainType();
		final Function<Serializable, Serializable> convert = getConverterFunction(proxyClass, parameter, type);
		if (Collection.class.isAssignableFrom(parameter.getType()) && type != ComplexDataObject.class) {
			return localized ?
				editorMutation(fluent, (args, editor) -> setLocalizedAssociatedDataAsCollection(
					position, locale, name, convert, type, args, editor
				)) :
				editorMutation(fluent, (args, editor) ->
					setAssociatedDataAsCollection(name, convert, type, editor, args[position])
				);
		}
		return localized ?
			editorMutation(fluent, (args, editor) ->
				setLocalizedAssociatedDataAsValue(position, locale, name, convert, args, editor)
			) :
			editorMutation(fluent, (args, editor) -> setAssociatedDataAsValue(name, convert, editor, args[position]));
	}

	/**
	 * Complex collections are stored as a single serialized array. Plain arrays need conversion per item.
	 *
	 * @param method removal method declaring the requested return type
	 * @param proxyClass editor resolving generic collection types
	 * @param schema associated data being removed
	 * @return conversion for a non-null removed value
	 */
	@SuppressWarnings({"rawtypes", "unchecked"})
	@Nonnull
	private static BiFunction<Serializable, ReflectionLookup, Object> removalConverter(
		@Nonnull Method method, @Nonnull Class<?> proxyClass, @Nonnull AssociatedDataSchemaContract schema
	) {
		final boolean complex = schema.getPlainType() == ComplexDataObject.class;
		final Class returnType = method.getReturnType();
		if (!Collection.class.isAssignableFrom(returnType)) {
			return complex ?
				(value, lookup) -> ComplexDataObjectConverter.getOriginalForm(value, returnType, lookup) :
				(value, lookup) -> EvitaDataTypes.toTargetType(value, returnType);
		}
		if (complex) {
			final Class arrayType = GenericsUtils.getGenericTypeFromCollection(
				proxyClass, method.getGenericReturnType()
			).arrayType();
			return (value, lookup) -> {
				final Object[] items = (Object[]) ComplexDataObjectConverter.getOriginalForm(value, arrayType, lookup);
				return Collections.unmodifiableList(Arrays.asList(items == value ? items.clone() : items));
			};
		}
		if (!schema.isLocalized()) {
			Assert.isTrue(
				schema.getType().isArray(),
				"Associated data `" + schema.getName() + "` must be an array to return a collection!"
			);
		}
		final Class itemType = GenericsUtils.getMethodReturnType(proxyClass, method);
		return (value, lookup) -> AttributeMutation.asList((Object[]) value, itemType);
	}
}
