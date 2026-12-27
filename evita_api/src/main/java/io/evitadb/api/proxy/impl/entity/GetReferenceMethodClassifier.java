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

import io.evitadb.api.exception.AmbiguousReferenceException;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.proxy.ProxyReferenceFactory;
import io.evitadb.api.proxy.impl.ProxyUtils;
import io.evitadb.api.proxy.impl.ProxyUtils.OptionalProducingOperator;
import io.evitadb.api.proxy.impl.ProxyUtils.ResultWrapper;
import io.evitadb.api.proxy.impl.ReferencedObjectType;
import io.evitadb.api.proxy.impl.SealedEntityProxyState;
import io.evitadb.api.proxy.impl.SealedEntityProxyState.ProxyInput;
import io.evitadb.api.proxy.impl.entityBuilder.SetReferenceMethodClassifier.ResolvedParameter;
import io.evitadb.api.proxy.impl.reference.ReferenceAttributePredicate;
import io.evitadb.api.requestResponse.data.Droppable;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract.GroupEntityReference;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.CreateWhenMissing;
import io.evitadb.api.requestResponse.data.annotation.Entity;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.Reference;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.annotation.ReflectedReference;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.ReferenceDecorator;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.map.LazyHashMap;
import io.evitadb.function.ExceptionRethrowingFunction;
import io.evitadb.function.TriFunction;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ClassUtils;
import io.evitadb.utils.CollectorUtils;
import io.evitadb.utils.NamingConvention;
import io.evitadb.utils.NumberUtils;
import io.evitadb.utils.ReflectionLookup;
import one.edee.oss.proxycian.CurriedMethodContextInvocationHandler;
import one.edee.oss.proxycian.DirectMethodClassification;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static io.evitadb.api.proxy.impl.reference.ReferenceAttributePredicate.combinePredicates;
import static io.evitadb.api.proxy.impl.ProxyUtils.getResolvedTypes;
import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * Identifies methods that are used to get reference from a sealed entity and provides their implementation.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class GetReferenceMethodClassifier extends DirectMethodClassification<Object, SealedEntityProxyState> {
	/**
	 * We may reuse singleton instance since advice is stateless.
	 */
	public static final GetReferenceMethodClassifier INSTANCE = new GetReferenceMethodClassifier();

	/**
	 * Ensures that retrieving a single result is possible based on the provided reference schema and context availability.
	 * Throws an AmbiguousReferenceException if the cardinality of the reference schema allows more than one result and
	 * no further context is available to determine a single specific result.
	 *
	 * @param referenceSchema a non-null reference schema contract that provides information about the reference cardinality.
	 * @param noFurtherContextAvailable a boolean indicating whether any additional context is available to resolve ambiguity.
	 *                                   If true and the reference schema's cardinality allows more than one result, an exception will be thrown.
	 */
	private static void assertSingleResultPossible(
		@Nonnull ReferenceSchemaContract referenceSchema,
		boolean noFurtherContextAvailable
	) {
		if (noFurtherContextAvailable && referenceSchema.getCardinality().getMax() > 1) {
			throw new AmbiguousReferenceException(
				referenceSchema.getName(),
				referenceSchema.getCardinality()
			);
		}
	}

	/**
	 * Tries to identify parent from the class field related to the constructor parameter.
	 *
	 * @param expectedType     class the constructor belongs to
	 * @param parameter        constructor parameter
	 * @param reflectionLookup reflection lookup
	 * @return attribute name derived from the annotation if found
	 */
	@Nullable
	public static <T> ExceptionRethrowingFunction<EntityContract, Object> getExtractorIfPossible(
		@Nonnull EntitySchemaContract schema,
		@Nonnull Map<String, EntitySchemaContract> referencedEntitySchemas,
		@Nonnull Class<T> expectedType,
		@Nonnull Parameter parameter,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull BiFunction<Class<?>, EntityContract, Object> proxyFactory,
		@Nonnull ProxyReferenceFactory proxyReferenceFactory
	) {
		// now we need to identify reference schema that is being requested
		final ReferenceSchemaContract referenceSchema = getReferenceSchema(
			expectedType, parameter, reflectionLookup, schema
		);
		// if not found, this method is not classified by this implementation
		if (referenceSchema == null) {
			return null;
		} else {
			// finally provide implementation that will retrieve the reference or reference entity from the entity
			final String referenceName = referenceSchema.getName();
			// now we need to identify the return type
			@SuppressWarnings("rawtypes") final Class returnType = parameter.getType();
			final Class<?>[] resolvedTypes = getResolvedTypes(parameter, expectedType);

			@SuppressWarnings("rawtypes") final Class collectionType;
			@SuppressWarnings("rawtypes") final Class itemType;
			if (Collection.class.equals(resolvedTypes[0]) || List.class.isAssignableFrom(resolvedTypes[0]) || Set.class.isAssignableFrom(resolvedTypes[0])) {
				collectionType = resolvedTypes[0];
				itemType = resolvedTypes.length > 1 ? resolvedTypes[1] : EntityReference.class;
			} else if (resolvedTypes[0].isArray()) {
				collectionType = resolvedTypes[0];
				itemType = returnType.getComponentType();
			} else {
				collectionType = null;
				itemType = resolvedTypes[0];
			}

			// return the appropriate result
			final Entity entityInstance = reflectionLookup.getClassAnnotation(itemType, Entity.class);
			final EntityRef entityRefInstance = reflectionLookup.getClassAnnotation(itemType, EntityRef.class);
			final boolean pointer = EntityReferenceContract.class.isAssignableFrom(itemType);
			if (pointer || Number.class.isAssignableFrom(EvitaDataTypes.toWrappedForm(itemType))) {
				final Function<Stream<ReferenceContract>, Object> project = pointerProjection(
					referenceSchema, true, collectionType, pointer ? EntityReference.class : itemType
				);
				return entity -> project.apply(references(entity, referenceName));
			} else if (entityInstance != null) {
				return getReferencedEntity(schema, referenceSchema, entityInstance.name(), collectionType, itemType, proxyFactory);
			} else if (entityRefInstance != null) {
				return getReferencedEntity(schema, referenceSchema, entityRefInstance.value(), collectionType, itemType, proxyFactory);
			} else {
				return getReference(referencedEntitySchemas, referenceSchema, collectionType, expectedType, itemType, proxyReferenceFactory);
			}
		}
	}

	/**
	 * Retrieves appropriate reference schema from the annotations on the method. If no Evita annotation is found
	 * it tries to match the attribute name by the name of the method.
	 */
	@Nullable
	public static ReferenceSchemaContract getReferenceSchema(
		@Nonnull Method method,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull EntitySchemaContract entitySchema
	) {
		final Reference referenceInstance = reflectionLookup.getAnnotationInstanceForProperty(method, Reference.class);
		final ReferenceRef referenceRefInstance = reflectionLookup.getAnnotationInstanceForProperty(method, ReferenceRef.class);
		final ReflectedReference reflectedReferenceInstance = reflectionLookup.getAnnotationInstanceForProperty(method, ReflectedReference.class);
		if (referenceInstance != null) {
			return entitySchema.getReferenceOrThrowException(
				ofNullable(referenceInstance.name())
					.filter(it -> !it.isBlank())
					.orElseGet(() -> ReflectionLookup.getPropertyNameFromMethodName(method.getName()))
			);
		} else if (reflectedReferenceInstance != null) {
			return entitySchema.getReferenceOrThrowException(
				ofNullable(reflectedReferenceInstance.name())
					.filter(it -> !it.isBlank())
					.orElseGet(() -> ReflectionLookup.getPropertyNameFromMethodName(method.getName()))
			);
		} else if (referenceRefInstance != null) {
			return entitySchema.getReferenceOrThrowException(referenceRefInstance.value());
		} else if (!reflectionLookup.hasAnnotationForPropertyInSamePackage(method, Reference.class) && ClassUtils.isAbstract(method)) {
			final Optional<String> referenceName = ReflectionLookup.getPropertyNameFromMethodNameIfPossible(method.getName());
			return referenceName
				.flatMap(it -> entitySchema.getReferenceByName(it, NamingConvention.CAMEL_CASE))
				.orElse(null);
		} else {
			return null;
		}
	}

	/**
	 * Retrieves appropriate reference schema from the annotations on the parameter. If no Evita annotation is found
	 * it tries to match the attribute name by the name of the parameter.
	 */
	@Nullable
	private static ReferenceSchemaContract getReferenceSchema(
		@Nonnull Class<?> expectedType,
		@Nonnull Parameter parameter,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull EntitySchemaContract entitySchema
	) {
		final String parameterName = parameter.getName();
		final Reference referenceInstance = reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, Reference.class);
		final ReferenceRef referenceRefInstance = reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, ReferenceRef.class);
		final ReflectedReference reflectedReferenceInstance = reflectionLookup.getAnnotationInstanceForProperty(expectedType, parameterName, ReflectedReference.class);
		if (referenceInstance != null) {
			return entitySchema.getReferenceOrThrowException(
				referenceInstance.name().isBlank() ? parameterName : referenceInstance.name()
			);
		} else if (reflectedReferenceInstance != null) {
			return entitySchema.getReferenceOrThrowException(
				reflectedReferenceInstance.name().isBlank() ? parameterName : reflectedReferenceInstance.name()
			);
		} else if (referenceRefInstance != null) {
			return entitySchema.getReferenceOrThrowException(referenceRefInstance.value());
		} else {
			final Optional<String> referenceName = ReflectionLookup.getPropertyNameFromMethodNameIfPossible(parameter.getName());
			return referenceName
				.flatMap(it -> entitySchema.getReferenceByName(it, NamingConvention.CAMEL_CASE))
				.orElse(null);
		}
	}

	/**
	 * Method wraps passed {@link ReferenceContract} into a custom proxy instance of particular type.
	 */
	@Nullable
	private static Object createProxy(
		@Nonnull String entityName,
		@Nonnull String referenceName,
		@Nonnull Class<?> itemType,
		@Nonnull BiFunction<Class<?>, EntityContract, Object> proxyFactory,
		@Nonnull ReferenceContract reference,
		@Nonnull Function<ReferenceDecorator, Optional<SealedEntity>> entityExtractor
	) {
		Assert.isTrue(
			reference instanceof ReferenceDecorator,
			() -> ContextMissingException.referencedEntityContextMissing(entityName, referenceName)
		);
		final ReferenceDecorator referenceDecorator = (ReferenceDecorator) reference;
		return entityExtractor.apply(referenceDecorator)
			.map(it -> proxyFactory.apply(itemType, it))
			.orElse(null);
	}

	/**
	 * Selects the projection once for both proxy methods and constructor parameters. ID collections
	 * contain integer keys, while scalar and array results use the declared numeric type.
	 *
	 * @param schema reference whose cardinality constrains scalar results
	 * @param unfiltered whether the caller supplied no arguments
	 * @param container array or collection class, null for a scalar
	 * @param item numeric type or EntityReference
	 * @return projection accepting a null stream when the reference was not fetched
	 */
	@SuppressWarnings("unchecked")
	@Nonnull
	private static Function<Stream<ReferenceContract>, Object> pointerProjection(
		@Nonnull ReferenceSchemaContract schema, boolean unfiltered,
		@Nullable Class<?> container, @Nonnull Class<?> item
	) {
		if (container == null) {
			assertSingleResultPossible(schema, unfiltered);
		} else if (container.isArray() && item.isPrimitive()) {
			Assert.isTrue(
				item == int.class,
				() -> "Only array of integers (`int[]`) is supported, but method returns `" + item + "[]`!"
			);
			return refs -> refs == null ? null :
				refs.filter(Objects::nonNull).mapToInt(ReferenceContract::getReferencedPrimaryKey).toArray();
		}
		final Function<ReferenceContract, Object> project;
		if (item == EntityReference.class) {
			project = ref -> new EntityReference(ref.getReferencedEntityType(), ref.getReferencedPrimaryKey());
		} else if (container != null && !container.isArray()) {
			project = ReferenceContract::getReferencedPrimaryKey;
		} else {
			project = ref -> EvitaDataTypes.toTargetType(
				ref.getReferencedPrimaryKey(), (Class<? extends Serializable>) item
			);
		}
		if (container == null) {
			return refs -> refs == null ? null : refs.findFirst().map(project).orElse(null);
		}
		if (container.isArray() && item != EntityReference.class) {
			return refs -> collect(refs == null ? null : refs.filter(Objects::nonNull).map(project), container, item);
		}
		return refs -> collect(refs == null ? null : refs.map(project), container, item);
	}

	/**
	 * @param values projected results, null when the reference was not fetched
	 * @param container declared result container
	 * @param item array component type
	 * @return an ordered result, with null for an unavailable array and empty collections otherwise
	 */
	@Nullable
	private static Object collect(
		@Nullable Stream<?> values, @Nonnull Class<?> container, @Nonnull Class<?> item
	) {
		if (container.isArray()) {
			return values == null ? null : values.toArray(size -> (Object[]) Array.newInstance(item, size));
		}
		if (Set.class.isAssignableFrom(container)) {
			return values == null ? Collections.emptySet() :
				values.collect(CollectorUtils.toUnmodifiableLinkedHashSet());
		}
		return values == null ? Collections.emptyList() : values.toList();
	}

	/**
	 * @param entity source of a constructor argument
	 * @param name reference name
	 * @return surviving references in encounter order, or null for unfetched references
	 */
	@Nullable
	private static Stream<ReferenceContract> references(@Nonnull EntityContract entity, @Nonnull String name) {
		return entity.referencesAvailable(name) ?
			entity.getReferences(name).stream().filter(Droppable::exists) : null;
	}

	/**
	 * Creates an implementation of the method returning a single referenced entity wrapped into a custom proxy instance.
	 */
	@Nonnull
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> singleEntityResult(
		@Nonnull String entityName,
		@Nonnull String referenceName,
		@Nonnull Class<?> itemType,
		@Nonnull TriFunction<EntityContract, SealedEntityProxyState, Object[], Stream<ReferenceContract>> referenceExtractor,
		@Nonnull Function<ReferenceDecorator, Optional<SealedEntity>> entityExtractor,
		@Nonnull ResultWrapper resultWrapper,
		@Nonnull ReferencedObjectType referencedObjectType
	) {
		return (entityClassifier, theMethod, args, theState, invokeSuper) -> resultWrapper.wrap(
			() -> {
				final Stream<ReferenceContract> references = referenceExtractor.apply(theState.entity(), theState, args);
				if (references == null) {
					return null;
				} else {
					final Optional<ReferenceContract> firstReference = references.findFirst();
					if (firstReference.isEmpty()) {
						return theState.getPendingReferencedEntityObjectIfPresent(
							referenceName, itemType, referencedObjectType
						).orElse(null);
					} else {
						final ReferenceContract theReference = firstReference.get();
						final boolean group = referencedObjectType == ReferencedObjectType.GROUP;
						final int key;
						if (group) {
							final Optional<GroupEntityReference> membership = theReference.getGroup();
							if (membership.isEmpty()) {
								return null;
							}
							key = membership.get().getPrimaryKey();
						} else {
							key = theReference.getReferencedPrimaryKey();
						}
						final Optional<?> referencedInstance = theState.getReferencedEntityObjectIfPresent(
							referenceName, key, itemType, referencedObjectType
						);
						if (referencedInstance.isPresent()) {
							return referencedInstance.get();
						} else {
							final SealedEntity body = (theReference instanceof ReferenceDecorator decorator ?
								entityExtractor.apply(decorator) : Optional.<SealedEntity>empty())
								.orElseThrow(() -> group ?
									ContextMissingException.referencedEntityGroupContextMissing(
										entityName, referenceName
									) :
									ContextMissingException.referencedEntityContextMissing(entityName, referenceName)
								);
							return theState.getOrCreateReferencedEntityProxy(
								referenceName, itemType, body, referencedObjectType
							);
						}
					}
				}
			}
		);
	}

	/**
	 * Creates an implementation of the method returning a single referenced entity wrapped into a custom proxy instance.
	 */
	@Nonnull
	private static ExceptionRethrowingFunction<EntityContract, Object> singleEntityResult(
		@Nonnull String entityName,
		@Nonnull String referenceName,
		@Nonnull Class<?> itemType,
		@Nonnull Function<ReferenceDecorator, Optional<SealedEntity>> entityExtractor,
		@Nonnull BiFunction<Class<?>, EntityContract, Object> proxyFactory
	) {
		return sealedEntity -> {
			if (sealedEntity.referencesAvailable(referenceName)) {
				final Optional<ReferenceContract> firstReference = sealedEntity.getReferences(referenceName)
					.stream()
					.filter(Droppable::exists)
					.findFirst();
				//noinspection rawtypes,unchecked
				return firstReference
					.map(
						referenceContract -> createProxy(
							entityName, referenceName, itemType, proxyFactory, referenceContract, entityExtractor
						)
					)
					.orElse(null);
			} else {
				return null;
			}
		};
	}

	/**
	 * Converts the reference to the type requested by the method of an entity proxy. The {@link ReferenceContract}
	 * is returned as it is, any other type is a custom contract that needs a proxy.
	 *
	 * @param reference the reference to convert
	 * @param itemType  the requested type
	 * @param theState  the state of the entity proxy the reference belongs to
	 * @return the reference in the requested type
	 */
	@Nonnull
	private static Object toReferenceType(
		@Nonnull ReferenceContract reference,
		@Nonnull Class<?> itemType,
		@Nonnull SealedEntityProxyState theState
	) {
		return ReferenceContract.class.equals(itemType) ?
			reference :
			theState.getOrCreateEntityReferenceProxy(
				reference.getReferenceSchemaOrThrow(), itemType, reference, ProxyInput.READ_ONLY_REFERENCE
			);
	}

	/**
	 * Converts the reference to the type requested by the constructor parameter. The {@link ReferenceContract}
	 * is passed as it is, any other type is a custom contract that needs a proxy.
	 *
	 * @param reference               the reference to convert
	 * @param mainType                the class the constructor belongs to
	 * @param itemType                the requested type
	 * @param entity                  the entity the reference belongs to
	 * @param referencedEntitySchemas index of entity schemas the created proxy may need to resolve its references
	 * @param proxyReferenceFactory   factory creating the proxy of the reference
	 * @return the reference in the requested type
	 */
	@Nonnull
	private static Object toReferenceType(
		@Nonnull ReferenceContract reference,
		@Nonnull Class<?> mainType,
		@Nonnull Class<?> itemType,
		@Nonnull EntityContract entity,
		@Nonnull Map<String, EntitySchemaContract> referencedEntitySchemas,
		@Nonnull ProxyReferenceFactory proxyReferenceFactory
	) {
		return ReferenceContract.class.equals(itemType) ?
			reference :
			proxyReferenceFactory.createEntityReferenceProxy(
				mainType, itemType, entity, referencedEntitySchemas, reference, new LazyHashMap<>(4)
			);
	}

	/**
	 * Creates an implementation of the method returning a single reference wrapped into a custom proxy instance.
	 */
	@Nonnull
	private static ExceptionRethrowingFunction<EntityContract, Object> singleReferenceResult(
		@Nonnull String referenceName,
		@Nonnull Class<?> mainType,
		@Nonnull Class<?> itemType,
		@Nonnull ProxyReferenceFactory proxyReferenceFactory,
		@Nonnull Map<String, EntitySchemaContract> referencedEntitySchemas
	) {
		return sealedEntity -> {
			if (sealedEntity.referencesAvailable(referenceName)) {
				final Optional<ReferenceContract> firstReference = sealedEntity.getReferences(referenceName)
					.stream()
					.filter(Droppable::exists)
					.findFirst();
				return firstReference.map(
						referenceContract -> toReferenceType(
							referenceContract, mainType, itemType, sealedEntity, referencedEntitySchemas,
							proxyReferenceFactory
						)
					)
					.orElse(null);
			} else {
				return null;
			}
		};
	}

	/**
	 * Creates an implementation of the method returning a single reference wrapped into a custom proxy instance.
	 */
	@Nonnull
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> singleReferenceResult(
		@Nonnull Class<?> itemType,
		@Nonnull TriFunction<EntityContract, SealedEntityProxyState, Object[], Stream<ReferenceContract>> referenceExtractor,
		@Nonnull ResultWrapper resultWrapper
	) {
		return (entityClassifier, theMethod, args, theState, invokeSuper) -> resultWrapper.wrap(
			() -> {
				final EntityContract entity = theState.entity();
				final Stream<ReferenceContract> references = referenceExtractor.apply(entity, theState, args);

				if (references == null) {
					return null;
				} else {
					final ReferenceContract[] referencesAsArray = references.toArray(ReferenceContract[]::new);
					if (referencesAsArray.length > 1) {
						final ReferenceContract firstReference = referencesAsArray[0];
						throw new AmbiguousReferenceException(
							firstReference.getReferenceName(),
							firstReference.getReferenceCardinality()
						);
					} else if (referencesAsArray.length == 0) {
						return null;
					} else {
						final ReferenceContract ref = referencesAsArray[0];
						return toReferenceType(ref, itemType, theState);
					}
				}
			}
		);
	}

	/**
	 * Creates an implementation of the method returning a single reference by matching its primary key wrapped into
	 * a custom proxy instance.
	 */
	@Nonnull
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> singleReferenceResultById(
		@Nonnull ReferenceSchemaContract referenceSchema,
		boolean noFurtherContextAvailable,
		@Nonnull Class<?> itemType,
		@Nonnull TriFunction<EntityContract, String, Integer, Optional<ReferenceContract>> referenceExtractor,
		@Nonnull ResultWrapper resultWrapper
	) {
		final String referenceName = referenceSchema.getName();
		assertSingleResultPossible(referenceSchema, noFurtherContextAvailable);
		return (entityClassifier, theMethod, args, theState, invokeSuper) -> resultWrapper.wrap(
			() -> {
				final EntityContract entity = theState.entity();
				final Integer referencedId = Objects.requireNonNull(
					EvitaDataTypes.toTargetType((Serializable) args[0], int.class)
				);
				return referenceExtractor
					.apply(entity, referenceName, referencedId)
					.map(
						ref -> toReferenceType(ref, itemType, theState)
					)
					.orElse(null);
			}
		);
	}

	/**
	 * @param referenceSchema reference declaring the target and optional group
	 * @param targetEntityType entity requested by the contract
	 * @param itemType contract type used in error messages
	 * @return the managed side of the reference represented by the contract
	 */
	@Nonnull
	private static ReferencedObjectType resolveSide(
		@Nonnull ReferenceSchemaContract referenceSchema, @Nonnull String targetEntityType, @Nonnull Class<?> itemType
	) {
		final String referencedEntityType = referenceSchema.getReferencedEntityType();
		final String referencedGroupType = referenceSchema.getReferencedGroupType();

		if (targetEntityType.equals(referencedEntityType)) {
			Assert.isTrue(
				referenceSchema.isReferencedEntityTypeManaged(),
				() -> new EntityClassInvalidException(
					itemType,
					"Entity class type `" + itemType + "` reference `" +
						referenceSchema.getName() + "` relates to the entity type `" + referencedEntityType +
						"` which is not managed by evitaDB and cannot be wrapped into a proxy class!"
				)
			);
			return ReferencedObjectType.TARGET;
		} else if (targetEntityType.equals(referencedGroupType)) {
			Assert.isTrue(
				referenceSchema.isReferencedGroupTypeManaged(),
				() -> new EntityClassInvalidException(
					itemType,
					"Entity class type `" + itemType + "` reference `" +
						referenceSchema.getName() + "` relates to the group type `" + referencedGroupType +
						"` which is not managed by evitaDB and cannot be wrapped into a proxy class!"
				)
			);
			return ReferencedObjectType.GROUP;
		} else {
			throw new EntityClassInvalidException(
				itemType,
				"Entity class type `" + itemType + "` is not compatible with reference `" +
					referenceSchema.getName() + "` of entity type `" + referencedEntityType +
					"` or group type `" + referencedGroupType + "`!"
			);
		}
	}

	/**
	 * Method returns implementation of the method returning referenced entities in the simple or complex (custom type)
	 * form.
	 */
	@Nonnull
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> getReferencedEntity(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		boolean noFurtherContextAvailable,
		@Nonnull String targetEntityType,
		@Nullable Class<?> collectionType,
		@Nonnull Class<?> itemType,
		@Nonnull TriFunction<EntityContract, SealedEntityProxyState, Object[], Stream<ReferenceContract>> referenceExtractor,
		@Nonnull ResultWrapper resultWrapper
	) {
		final String entityName = entitySchema.getName();
		final String referenceName = referenceSchema.getName();
		final ReferencedObjectType side = resolveSide(referenceSchema, targetEntityType, itemType);
		final Function<ReferenceDecorator, Optional<SealedEntity>> extract = side == ReferencedObjectType.TARGET ?
			ReferenceDecorator::getReferencedEntity : ReferenceDecorator::getGroupEntity;
		if (collectionType == null) {
			if (side == ReferencedObjectType.TARGET) {
				assertSingleResultPossible(referenceSchema, noFurtherContextAvailable);
			}
			return singleEntityResult(
				entityName, referenceName, itemType, referenceExtractor, extract, resultWrapper, side
			);
		}
		return (proxy, method, args, state, invokeSuper) -> resultWrapper.wrap(() -> {
			final Stream<ReferenceContract> refs = referenceExtractor.apply(state.entity(), state, args);
			final BiFunction<Class<?>, EntityContract, Object> factory =
				(type, entity) -> state.getOrCreateReferencedEntityProxy(referenceName, type, entity, side);
			return collect(
				refs == null ? null : refs.map(ref ->
					createProxy(entityName, referenceName, itemType, factory, ref, extract)
				).filter(Objects::nonNull),
				collectionType, itemType
			);
		});
	}

	/**
	 * Method returns implementation of the method returning referenced entities in the simple or complex (custom type)
	 * form.
	 */
	@Nonnull
	private static ExceptionRethrowingFunction<EntityContract, Object> getReferencedEntity(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String targetEntityName,
		@Nullable Class<?> collectionType,
		@Nonnull Class<?> itemType,
		@Nonnull BiFunction<Class<?>, EntityContract, Object> proxyFactory
	) {
		// we return directly the referenced entity - either it or its group by matching the entity referenced name
		final String entityName = entitySchema.getName();
		final String referenceName = referenceSchema.getName();

		final ReferencedObjectType side = resolveSide(referenceSchema, targetEntityName, itemType);
		final Function<ReferenceDecorator, Optional<SealedEntity>> extract = side == ReferencedObjectType.TARGET ?
			ReferenceDecorator::getReferencedEntity : ReferenceDecorator::getGroupEntity;
		if (collectionType == null) {
			assertSingleResultPossible(referenceSchema, true);
			return singleEntityResult(entityName, referenceName, itemType, extract, proxyFactory);
		}
		return entity -> {
			// A record with no links has a null entity array, even when the reference was fetched.
			final Collection<ReferenceContract> links = entity.referencesAvailable(referenceName) ?
				entity.getReferences(referenceName) : Collections.emptyList();
			return collect(
				links.isEmpty() ? null : links.stream().filter(Droppable::exists)
					.map(ref -> createProxy(entityName, referenceName, itemType, proxyFactory, ref, extract))
					.filter(Objects::nonNull),
				collectionType, itemType
			);
		};
	}

	/**
	 * Method returns implementation of the method returning references entities in the form of custom proxied types.
	 */
	@Nonnull
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> getReference(
		@Nonnull ReferenceSchemaContract referenceSchema,
		boolean noFurtherContextAvailable,
		@Nullable Class<?> collectionType,
		@Nonnull TriFunction<EntityContract, SealedEntityProxyState, Object[], Stream<ReferenceContract>> referenceExtractor,
		@Nonnull Class<?> itemType,
		@Nonnull ResultWrapper resultWrapper
	) {
		if (collectionType == null) {
			assertSingleResultPossible(referenceSchema, noFurtherContextAvailable);
			return singleReferenceResult(itemType, referenceExtractor, resultWrapper);
		}
		return (proxy, method, args, state, invokeSuper) -> resultWrapper.wrap(() -> {
			final Stream<ReferenceContract> refs = referenceExtractor.apply(state.entity(), state, args);
			return collect(
				refs == null ? null : refs.map(ref -> toReferenceType(ref, itemType, state)), collectionType, itemType
			);
		});
	}

	/**
	 * Method returns implementation of the method returning references entities in the form of custom proxied types.
	 */
	@Nonnull
	private static ExceptionRethrowingFunction<EntityContract, Object> getReference(
		@Nonnull Map<String, EntitySchemaContract> referencedEntitySchemas,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Class<?> collectionType,
		@Nonnull Class<?> mainType,
		@Nonnull Class<?> itemType,
		@Nonnull ProxyReferenceFactory proxyReferenceFactory
	) {
		final String referenceName = referenceSchema.getName();
		if (collectionType == null) {
			assertSingleResultPossible(referenceSchema, true);
			return singleReferenceResult(referenceName, mainType, itemType, proxyReferenceFactory, referencedEntitySchemas);
		}
		return entity -> {
			final Stream<ReferenceContract> refs = references(entity, referenceName);
			return collect(
				refs == null ? null : refs.map(ref -> toReferenceType(
					ref, mainType, itemType, entity, referencedEntitySchemas, proxyReferenceFactory
				)),
				collectionType, itemType
			);
		};
	}

	public GetReferenceMethodClassifier() {
		super(
			"getReference",
			(method, proxyState) -> {
				@SuppressWarnings("rawtypes") final Class returnType = method.getReturnType();

				// we are interested only in abstract methods without parameters
				if (returnType.equals(proxyState.getProxyClass()) ||
					void.class.equals(returnType) ||
					method.isAnnotationPresent(CreateWhenMissing.class) ||
					Arrays.stream(method.getParameterAnnotations()).flatMap(Arrays::stream).anyMatch(CreateWhenMissing.class::isInstance) ||
					method.isAnnotationPresent(RemoveWhenExists.class) ||
					Arrays.stream(method.getParameterAnnotations()).flatMap(Arrays::stream).anyMatch(RemoveWhenExists.class::isInstance)
				) {
					return null;
				}

				// now we need to identify reference schema that is being requested
				final ReflectionLookup reflectionLookup = proxyState.getReflectionLookup();
				final EntitySchemaContract entitySchema = proxyState.getEntitySchema();
				final ReferenceSchemaContract referenceSchema = getReferenceSchema(
					method, reflectionLookup, entitySchema
				);
				// if not found, this method is not classified by this implementation
				if (referenceSchema == null) {
					return null;
				} else {
					// now we need to identify the return type
					final Class<?>[] resolvedTypes = getResolvedTypes(method, proxyState.getProxyClass());
					// OptionalInt and OptionalLong carry the primary key of the referenced entity
					final Class<?> primitiveIdType;
					if (OptionalInt.class.equals(resolvedTypes[0])) {
						primitiveIdType = int.class;
					} else if (OptionalLong.class.equals(resolvedTypes[0])) {
						primitiveIdType = long.class;
					} else {
						primitiveIdType = null;
					}
					final ResultWrapper resultWrapper = primitiveIdType == null ?
						ProxyUtils.createMultiValueWrapper(method, resolvedTypes) :
						ProxyUtils.createOptionalWrapper(method, primitiveIdType);
					final int index = Optional.class.isAssignableFrom(resolvedTypes[0]) ? 1 : 0;

					final Class<?> collectionType;
					final Class<?> itemType;
					if (Collection.class.equals(resolvedTypes[index]) || List.class.isAssignableFrom(resolvedTypes[index]) || Set.class.isAssignableFrom(resolvedTypes[index])) {
						collectionType = resolvedTypes[index];
						itemType = resolvedTypes.length > index + 1 ? resolvedTypes[index + 1] : EntityReference.class;
					} else if (resolvedTypes[index].isArray()) {
						collectionType = resolvedTypes[index];
						itemType = resolvedTypes[index].getComponentType();
					} else {
						collectionType = null;
						itemType = primitiveIdType == null ? resolvedTypes[index] : primitiveIdType;
					}

					final ParsedArguments parsedArguments = getParsedArguments(method, proxyState);
					final boolean noFurtherContextAvailable = method.getParameterCount() == 0;

					@Nonnull final TriFunction<EntityContract, SealedEntityProxyState, Object[], Stream<ReferenceContract>> referenceExtractor =
						parsedArguments.getReferenceExtractor(referenceSchema, resultWrapper);

					// return the appropriate result
					final Entity entityInstance = reflectionLookup.getClassAnnotation(itemType, Entity.class);
					final EntityRef entityRefInstance = reflectionLookup.getClassAnnotation(itemType, EntityRef.class);
					final boolean pointer = EntityReferenceContract.class.isAssignableFrom(itemType);
					if (pointer || Number.class.isAssignableFrom(EvitaDataTypes.toWrappedForm(itemType))) {
						final Function<Stream<ReferenceContract>, Object> project = pointerProjection(
							referenceSchema, noFurtherContextAvailable, collectionType,
							pointer ? EntityReference.class : itemType
						);
						return (proxy, invoked, args, state, invokeSuper) -> resultWrapper.wrap(
							() -> project.apply(referenceExtractor.apply(state.entity(), state, args))
						);
					} else if (entityInstance != null) {
						return getReferencedEntity(
							entitySchema, referenceSchema, noFurtherContextAvailable,
							entityInstance.name(), collectionType, itemType, referenceExtractor, resultWrapper
						);
					} else if (entityRefInstance != null) {
						return getReferencedEntity(
							entitySchema, referenceSchema, noFurtherContextAvailable,
							entityRefInstance.value(), collectionType, itemType, referenceExtractor, resultWrapper
						);
					} else if (method.getParameterCount() == 1 &&
						parsedArguments.referencedIdIndex().isPresent() && collectionType == null) {
						@Nonnull final TriFunction<EntityContract, String, Integer, Optional<ReferenceContract>> referenceByIdExtractor =
							resultWrapper instanceof OptionalProducingOperator ?
								(entity, theReferenceName, referencedEPK) -> entity.referencesAvailable(theReferenceName) ?
									entity.getReference(theReferenceName, referencedEPK).filter(Droppable::exists) : empty() :
								(theEntity, theRefName, referencedEPK) -> theEntity.getReference(theRefName, referencedEPK).filter(Droppable::exists);

						return singleReferenceResultById(
							referenceSchema, noFurtherContextAvailable, itemType, referenceByIdExtractor, resultWrapper
						);
					} else {
						return getReference(
							referenceSchema, noFurtherContextAvailable, collectionType, referenceExtractor, itemType, resultWrapper
						);
					}
				}
			}
		);
	}

	/**
	 * Parses the arguments for the given method and proxy state to determine their indices,
	 * types, and possible predicates in the context of the provided method implementation.
	 *
	 * @param method the method whose arguments are being inspected
	 * @param proxyState the proxy state associated with the sealed entity
	 * @return a ParsedArguments object containing information about the parsed arguments, such as indices of
	 *         referenced IDs, predicates, resolved parameter information, and constant predicates
	 */
	@Nonnull
	private static ParsedArguments getParsedArguments(
		@Nonnull Method method,
		@Nonnull SealedEntityProxyState proxyState
	) {
		OptionalInt referencedIdIndex = OptionalInt.empty();
		OptionalInt predicateIndex = OptionalInt.empty();
		Optional<ResolvedParameter> predicate = empty();
		ReferenceAttributePredicate constantPredicate = null;

		final Parameter[] parameters = method.getParameters();
		for (int i = 0; i < parameters.length; i++) {
			final Parameter parameter = parameters[i];
			final Class<?> parameterType = parameter.getType();
			final AttributeRef attributeRef = parameter.getAnnotation(AttributeRef.class);
			// A numeric attribute selector is not a target primary key.
			if (NumberUtils.isIntConvertibleNumber(parameterType) && attributeRef == null) {
				referencedIdIndex = OptionalInt.of(i);
			} else if (Predicate.class.isAssignableFrom(parameterType)) {
				predicateIndex = OptionalInt.of(i);
				predicate = of(ResolvedParameter.generic(parameter, proxyState.getProxyClass()));
			} else if (attributeRef != null) {
				constantPredicate = ReferenceAttributePredicate.append(
					method, i, attributeRef.value(), parameterType, true, constantPredicate
				);
			}
		}

		return new ParsedArguments(
			referencedIdIndex, predicateIndex, predicate, ofNullable(constantPredicate)
		);
	}

	/**
	 * ParsedArguments is a record class that represents the parsed arguments for a method call.
	 * It contains optional indexes for the referencedId and consumer, optional resolved type for the referencedType,
	 * a Class object for the return type, and an optional RecognizedContext object for the entityRecognizedIn.
	 *
	 * @param referencedIdIndex  the index of the referenced id parameter
	 * @param predicateIndex     the index of the predicate parameter
	 * @param predicateType      the resolved type of the predicate
	 * @param constantPredicate  the constant predicate if any
	 */
	private record ParsedArguments(
		@Nonnull OptionalInt referencedIdIndex,
		@Nonnull OptionalInt predicateIndex,
		@Nonnull Optional<ResolvedParameter> predicateType,
		@Nonnull Optional<ReferenceAttributePredicate> constantPredicate
	) {

		@SuppressWarnings("unchecked")
		@Nonnull
		public TriFunction<EntityContract, SealedEntityProxyState, Object[], Stream<ReferenceContract>> getReferenceExtractor(
			@Nonnull ReferenceSchemaContract referenceSchema,
			@Nonnull ResultWrapper resultWrapper
		) {
			final String referenceName = referenceSchema.getName();
			final TriFunction<EntityContract, SealedEntityProxyState, Object[], Stream<ReferenceContract>> retrievalFct;
			if (this.referencedIdIndex.isEmpty()) {
				retrievalFct = (entity, theState, args) ->
					entity.getReferences(referenceName).stream().filter(Droppable::exists);
			} else {
				final int index = this.referencedIdIndex.getAsInt();
				retrievalFct = (entity, theState, args) -> {
					final Number referencedEntityId = (Number) args[index];
					return entity.getReferences(referenceName, referencedEntityId.intValue())
						      .stream()
						      .filter(Droppable::exists);
				};
			}

			final TriFunction<EntityContract, SealedEntityProxyState, Object[], Stream<ReferenceContract>> finalRetrievalFct;
			if (this.predicateIndex.isPresent() || this.constantPredicate.isPresent()) {
				finalRetrievalFct = (entity, theState, args) -> {
					final Predicate<Object> predicate = this.predicateIndex.isPresent() ?
						(Predicate<Object>) args[this.predicateIndex.getAsInt()] : null;
					final Predicate<Object> combinedPredicate = combinePredicates(
						predicate, this.constantPredicate.orElse(null), args);
					return retrievalFct.apply(entity, theState, args)
						            .filter(reference -> {
							            final Object objectToTest;
							            if (predicateType().isPresent()) {
								            objectToTest = theState.getOrCreateEntityReferenceProxy(
									            referenceSchema,
									            this.predicateType().get().resolvedType(),
									            reference,
									            ProxyInput.READ_ONLY_REFERENCE
								            );
							            } else {
								            objectToTest = reference;
							            }
							            return combinedPredicate.test(objectToTest);
						            });
				};
			} else {
				finalRetrievalFct = retrievalFct;
			}

			if (resultWrapper instanceof OptionalProducingOperator) {
				return (theEntity, theState, args) ->
					theEntity.referencesAvailable(referenceName) ?
						finalRetrievalFct.apply(theEntity, theState, args) : null;
			} else {
				return finalRetrievalFct;
			}
		}
	}
}
