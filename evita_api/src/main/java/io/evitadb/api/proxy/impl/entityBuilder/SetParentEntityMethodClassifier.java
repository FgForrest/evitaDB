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

package io.evitadb.api.proxy.impl.entityBuilder;

import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.proxy.impl.SealedEntityProxyState;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityClassifierWithParent;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.annotation.Entity;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.ParentEntity;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.data.structure.ExistingEntityBuilder;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.utils.Assert;
import io.evitadb.utils.NumberUtils;
import io.evitadb.utils.ReflectionLookup;
import one.edee.oss.proxycian.CurriedMethodContextInvocationHandler;
import one.edee.oss.proxycian.DirectMethodClassification;
import one.edee.oss.proxycian.utils.GenericsUtils;
import one.edee.oss.proxycian.utils.GenericsUtils.GenericBundle;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.evitadb.api.proxy.impl.entityBuilder.EntityBuilderAdvice.editorMutation;

/**
 * Identifies methods that are used to set entity parent into an entity and provides their implementation.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class SetParentEntityMethodClassifier extends DirectMethodClassification<Object, SealedEntityProxyState> {
	/**
	 * Removes the parent together with a parent that was created by this editor and has not been stored yet.
	 *
	 * @param entityBuilder the builder of the child
	 * @param theState the state of the editor that owns the pending parent
	 */
	private static void removeParent(@Nonnull EntityBuilder entityBuilder, @Nonnull SealedEntityProxyState theState) {
		entityBuilder.removeParent();
		theState.discardPendingParent(null);
	}

	/**
	 * Sets the parent in place of a parent that was created by this editor and has not been stored yet.
	 *
	 * @param entityBuilder the builder of the child
	 * @param theState the state of the editor that owns the pending parent
	 * @param parentId the primary key of the parent
	 */
	private static void setParent(
		@Nonnull EntityBuilder entityBuilder, @Nonnull SealedEntityProxyState theState, int parentId
	) {
		entityBuilder.setParent(parentId);
		theState.discardPendingParent(parentId);
	}

	/**
	 * We may reuse singleton instance since advice is stateless.
	 */
	public static final SetParentEntityMethodClassifier INSTANCE = new SetParentEntityMethodClassifier();

	/**
	 * Asserts that the entity annotation on the referenced class is consistent with the entity type of the parent.
	 *
	 * @param reflectionLookup the reflection lookup
	 * @param entityType       expected entity type of the parent
	 * @param parameterType    the parameter type to look for the annotation on
	 * @param consumerType     the return type to look for the annotation on
	 */
	@Nonnull
	private static Optional<EntityRecognizedIn> assertEntityAnnotationOnReferencedClassIsConsistent(
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull String entityType,
		@Nonnull Class<?> parameterType,
		@Nullable Class<?> consumerType
	) {
		final Entity parameterEntityInstance = reflectionLookup.getClassAnnotation(parameterType, Entity.class);
		final EntityRef parameterEntityRefInstance = reflectionLookup.getClassAnnotation(parameterType, EntityRef.class);
		final Entity consumerTypeEntityInstance = consumerType == null ? null : reflectionLookup.getClassAnnotation(consumerType, Entity.class);
		final EntityRef consumerTypeEntityRefInstance = consumerType == null ? null : reflectionLookup.getClassAnnotation(consumerType, EntityRef.class);

		final Optional<String> referencedEntityType = Stream.concat(
				Stream.of(parameterEntityInstance, consumerTypeEntityInstance).filter(Objects::nonNull).map(Entity::name),
				Stream.of(parameterEntityRefInstance, consumerTypeEntityRefInstance).filter(Objects::nonNull).map(EntityRef::value)
			)
			.findFirst();

		Assert.isTrue(
			referencedEntityType.map(it -> Objects.equals(it, entityType)).orElse(true),
			() -> {
				final Optional<Class<?>> problemType = Stream.concat(
						Stream.of(parameterEntityRefInstance, parameterEntityInstance).filter(Objects::nonNull).map(it -> parameterType),
						Stream.of(consumerTypeEntityRefInstance, consumerTypeEntityInstance).filter(Objects::nonNull).map(it -> consumerType)
					)
					.findFirst();
				return new EntityClassInvalidException(
					parameterType,
					"Referenced parent class type `" + problemType + "` must represent same entity type, " +
						" but the class `" + parameterType + "` is annotated with @Entity referencing `" +
						referencedEntityType.orElse("N/A") + "` entity type!"
				);
			}
		);

		return referencedEntityType
			.map(it -> {
				if (parameterEntityInstance != null || parameterEntityRefInstance != null) {
					return EntityRecognizedIn.PARAMETER;
				} else if (consumerTypeEntityInstance != null || consumerTypeEntityRefInstance != null) {
					return EntityRecognizedIn.CONSUMER;
				} else {
					return null;
				}
			});
	}

	/**
	 * @param parent new parent, null to clear it
	 * @param expectedType required type for a generic classifier, null for a validated contract
	 * @param theState current editor state
	 */
	private static void setParentEntity(
		@Nullable EntityClassifier parent, @Nullable String expectedType, @Nonnull SealedEntityProxyState theState
	) {
		final EntityBuilder entityBuilder = theState.entityBuilder();
		if (parent == null) {
			removeParent(entityBuilder, theState);
		} else {
			Assert.isTrue(
				expectedType == null || expectedType.equals(parent.getType()),
				() -> new EntityClassInvalidException(
					theState.getProxyClass(),
					"Entity class type `" + theState.getProxyClass() + "` parent must represent same entity type, " +
						" but the parameter object refers to `" + parent.getType() + "` entity type!"
				)
			);
			final int pk = parent.getPrimaryKeyOrThrowException();
			setParent(entityBuilder, theState, pk);
			theState.registerReferencedParentObject(pk, parent);
		}
	}

	/**
	 * Creates a parent entity and sets it as the parent of the proxy object.
	 *
	 * @param expectedType the type of the wrapped parent object
	 * @param args         the arguments passed to the method
	 * @param theState     the state of the proxy object
	 */
	private static void createParentEntity(
		@Nonnull Class<?> expectedType,
		@Nonnull Object[] args,
		@Nonnull SealedEntityProxyState theState
	) {
		//noinspection unchecked
		final Serializable referencedEntityInstance = theState.getOrCreateParentEntityProxyWithCallback(
			theState.getEntitySchema(),
			(Class<? extends Serializable>) expectedType,
			entityReference -> theState.entityBuilder().setParent(entityReference.getPrimaryKeyOrThrowException())
		);
		//noinspection unchecked
		final Consumer<Serializable> consumer = (Consumer<Serializable>) args[0];
		consumer.accept(referencedEntityInstance);
	}

	/**
	 * Creates a parent entity by its ID and sets it on the proxy.
	 *
	 * @param expectedType     the type of the wrapped parent object
	 * @param parentIdLocation the index of the parent ID in the args array
	 * @param consumerLocation the index of the consumer in the args array
	 * @param args             the arguments passed to the method
	 * @param theState         the current state of the proxy
	 */
	private static void createParentEntityById(
		@Nonnull Class<?> expectedType,
		int parentIdLocation,
		int consumerLocation,
		@Nonnull Object[] args,
		@Nonnull SealedEntityProxyState theState
	) {
		final EntityBuilder entityBuilder = theState.entityBuilder();
		final int parentId = Objects.requireNonNull(
			EvitaDataTypes.toTargetType((Serializable) args[parentIdLocation], int.class)
		);
		//noinspection unchecked
		final Class<? extends Serializable> contract = (Class<? extends Serializable>) expectedType;
		final Optional<? extends Serializable> cachedParent =
			theState.getParentEntityProxyIfPresent(contract, parentId);
		final Serializable referencedEntityInstance;
		if (cachedParent.isPresent() && entityBuilder.parentAvailable() &&
			entityBuilder.getParentEntity()
				.filter(parent -> parent.getPrimaryKeyOrThrowException() == parentId)
				.isPresent()
		) {
			referencedEntityInstance = cachedParent.get();
		} else {
			final EntityContract parent = entityBuilder instanceof ExistingEntityBuilder existing ?
				existing.getParentForEdit(parentId).orElse(null) : null;
			if (parent != null) {
				referencedEntityInstance = theState.getOrCreateParentEntityProxy(contract, parent);
			} else {
				referencedEntityInstance = theState.getOrCreateParentEntityProxy(
					theState.getEntitySchema(), contract, parentId
				);
				entityBuilder.setParent(parentId);
			}
		}
		theState.discardPendingParent(parentId);
		SealedEntityProxyState.lockPrimaryKey(referencedEntityInstance);
		//noinspection unchecked
		final Consumer<Serializable> consumer = (Consumer<Serializable>) args[consumerLocation];
		consumer.accept(referencedEntityInstance);
	}

	/**
	 * Returns method implementation that removes the parent entity and returns the primary key of removed parent.
	 *
	 * @return the method implementation
	 */
	@SuppressWarnings({"rawtypes", "unchecked"})
	@Nonnull
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> removeParentEntityWithParentIdResult(
		@Nonnull Class returnType
	) {
		return (proxy, theMethod, args, theState, invokeSuper) -> {
			final EntityBuilder entityBuilder = theState.entityBuilder();
			final Optional<EntityClassifierWithParent> parentEntity = entityBuilder.getParentEntity();
			theState.discardPendingParent(null);
			if (parentEntity.isPresent()) {
				entityBuilder.removeParent();
				return EvitaDataTypes.toTargetType(parentEntity.get().getPrimaryKey(), returnType);
			} else {
				return null;
			}
		};
	}

	/**
	 * Returns method implementation that removes the parent entity and returns the TRUE if parent was removed.
	 *
	 * @return the method implementation
	 */
	@Nonnull
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> removeParentEntityWithBooleanResult() {
		return (proxy, theMethod, args, theState, invokeSuper) -> {
			final EntityBuilder entityBuilder = theState.entityBuilder();
			final Optional<EntityClassifierWithParent> parentEntity = entityBuilder.getParentEntity();
			theState.discardPendingParent(null);
			if (parentEntity.isPresent()) {
				entityBuilder.removeParent();
				return true;
			} else {
				return false;
			}
		};
	}

	/**
	 * Returns method implementation that removes the parent entity and returns the entity proxy of this parent.
	 *
	 * @return the method implementation
	 */
	@SuppressWarnings({"unchecked", "rawtypes"})
	@Nonnull
	private static CurriedMethodContextInvocationHandler<Object, SealedEntityProxyState> removeParentEntityWithParentEntityResult(
		@Nonnull Class expectedType
	) {
		return (proxy, theMethod, args, theState, invokeSuper) -> {
			final EntityBuilder entityBuilder = theState.entityBuilder();
			final Optional<EntityClassifierWithParent> parentEntity = entityBuilder.getParentEntity();
			if (parentEntity.isPresent()) {
				final Optional<Object> referencedEntityObject = theState.getParentEntityProxyIfPresent(
					expectedType,
					parentEntity.get().getPrimaryKeyOrThrowException()
				);
				final Object result = referencedEntityObject
					.orElseGet(() -> {
						if (parentEntity.get() instanceof EntityContract entityContract) {
							return theState.createReferencedEntityProxy(expectedType, entityContract);
						} else {
							throw ContextMissingException.hierarchyEntityContextMissing();
						}
					});
				removeParent(entityBuilder, theState);
				return result;
			} else {
				theState.discardPendingParent(null);
				return null;
			}
		};
	}

	/**
	 * Returns parsed arguments based on the method parameters.
	 *
	 * @param method           the method for which arguments need to be parsed
	 * @param proxyState       the state of the proxy
	 * @param parameterCount   the number of parameters in the method
	 * @param reflectionLookup the reflection lookup object
	 * @return the parsed arguments object
	 */
	@Nonnull
	private static ParsedArguments getParsedArguments(
		@Nonnull Method method,
		@Nonnull SealedEntityProxyState proxyState,
		int parameterCount,
		@Nonnull ReflectionLookup reflectionLookup
	) {
		OptionalInt parentIdIndex = OptionalInt.empty();
		OptionalInt consumerIndex = OptionalInt.empty();
		Optional<Class<?>> consumerType = Optional.empty();
		for (int i = 0; i < parameterCount; i++) {
			final Class<?> parameterType = method.getParameterTypes()[i];
			if (NumberUtils.isIntConvertibleNumber(parameterType)) {
				parentIdIndex = OptionalInt.of(i);
			} else if (Consumer.class.isAssignableFrom(parameterType)) {
				consumerIndex = OptionalInt.of(i);
				final List<GenericBundle> genericType = GenericsUtils.getGenericType(proxyState.getProxyClass(), method.getGenericParameterTypes()[i]);
				consumerType = Optional.of(genericType.get(0).getResolvedType());
			}
		}

		final String entityType = proxyState.getEntitySchema().getName();
		@SuppressWarnings("rawtypes") final Class parameterType = method.getParameterTypes()[0];

		final Optional<EntityRecognizedIn> entityRecognizedIn = assertEntityAnnotationOnReferencedClassIsConsistent(
			reflectionLookup, entityType,
			parameterType,
			consumerType.orElse(null)
		);
		return new ParsedArguments(parentIdIndex, consumerIndex, consumerType, entityType, parameterType, entityRecognizedIn);
	}

	public SetParentEntityMethodClassifier() {
		super(
			"setParentEntity",
			(method, proxyState) -> {
				// first we need to identify whether the method returns a parent entity
				final ReflectionLookup reflectionLookup = proxyState.getReflectionLookup();
				final ParentEntity parentEntity = reflectionLookup.getAnnotationInstanceForProperty(method, ParentEntity.class);
				if (parentEntity == null || !proxyState.getEntitySchema().isWithHierarchy()) {
					return null;
				}

				@SuppressWarnings("rawtypes") final Class returnType = method.getReturnType();
				final int parameterCount = method.getParameterCount();
				final boolean fluent = returnType == proxyState.getProxyClass();
				if (parameterCount == 0 && method.isAnnotationPresent(RemoveWhenExists.class)) {
					if (fluent || returnType == void.class) {
						return editorMutation(fluent, (args, state) -> removeParent(state.entityBuilder(), state));
					}
					if (returnType == Boolean.class || returnType == boolean.class) {
						return removeParentEntityWithBooleanResult();
					}
					return NumberUtils.isIntConvertibleNumber(returnType) ?
						removeParentEntityWithParentIdResult(returnType) :
						removeParentEntityWithParentEntityResult(returnType);
				}

				final ParsedArguments parsed = getParsedArguments(method, proxyState, parameterCount, reflectionLookup);
				final EntityRecognizedIn recognized = parsed.entityRecognizedIn().orElse(null);
				if (parameterCount == 1 && recognized == null && parsed.parentIdIndex().isPresent()) {
					return editorMutation(fluent, (args, state) -> {
						final EntityBuilder builder = state.entityBuilder();
						final Serializable id = (Serializable) args[0];
						if (id == null) {
							removeParent(builder, state);
						} else {
							final Integer key = EvitaDataTypes.toTargetType(id, int.class);
							setParent(builder, state, Objects.requireNonNull(key));
						}
					});
				}
				if (parameterCount == 1 && (recognized == EntityRecognizedIn.PARAMETER ||
					(recognized == null && EntityClassifier.class.isAssignableFrom(parsed.parameterType())))) {
					final String expectedType = recognized == null ? parsed.entityType() : null;
					return editorMutation(fluent, (args, state) ->
						setParentEntity((EntityClassifier) args[0], expectedType, state)
					);
				}
				if (recognized == EntityRecognizedIn.CONSUMER && parsed.consumerType().isPresent()) {
					final Class<?> type = parsed.consumerType().get();
					if (parameterCount == 1) {
						return editorMutation(fluent, (args, state) -> createParentEntity(type, args, state));
					}
					if (parameterCount == 2 && parsed.parentIdIndex().isPresent()) {
						final int id = parsed.parentIdIndex().getAsInt();
						final int consumer = parsed.consumerIndex().orElseThrow();
						return editorMutation(fluent, (args, state) ->
							createParentEntityById(type, id, consumer, args, state)
						);
					}
				}
				return null;
			}
		);
	}

	/**
	 * Represents identification of the place which has been recognized as parent representation.
	 */
	private enum EntityRecognizedIn {
		PARAMETER,
		CONSUMER
	}

	/**
	 * Represents the parsed arguments from method signature for the sake of parent mutation.
	 *
	 * @param parentIdIndex      the index of the parent ID in the args array
	 * @param consumerIndex      the index of the consumer in the args array
	 * @param consumerType       the type of the consumer argument
	 * @param entityType         the type of the entity
	 * @param parameterType      the type of the parameter
	 * @param entityRecognizedIn the place where the entity was recognized
	 */
	private record ParsedArguments(
		@Nonnull OptionalInt parentIdIndex,
		@Nonnull OptionalInt consumerIndex,
		@Nonnull Optional<Class<?>> consumerType,
		@Nonnull String entityType,
		@Nonnull Class<?> parameterType,
		@Nonnull Optional<EntityRecognizedIn> entityRecognizedIn
	) {
	}

}
