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

import io.evitadb.api.exception.CollectionNotFoundException;
import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.proxy.EditorWriteOutcome;
import io.evitadb.api.proxy.ReferencedEntityBuilderProvider;
import io.evitadb.api.proxy.SealedEntityProxy;
import io.evitadb.api.proxy.SealedEntityProxy.EntityBuilderWithCallback;
import io.evitadb.api.proxy.SealedEntityProxy.Propagation;
import io.evitadb.api.proxy.SealedEntityReferenceProxy;
import io.evitadb.api.proxy.impl.ProxycianFactory.ProxyEntityCacheKey;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceEditor.ReferenceBuilder;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.InitialEntityBuilder;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ReflectionLookup;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import one.edee.oss.proxycian.recipe.ProxyRecipe;
import one.edee.oss.proxycian.trait.ProxyStateAccessor;
import one.edee.oss.proxycian.trait.localDataStore.LocalDataStore;
import one.edee.oss.proxycian.trait.localDataStore.LocalDataStoreProvider;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * Abstract parent class for all entity proxy states. It contains all the common fields and methods.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
@EqualsAndHashCode(of = {"entity", "proxyClass"})
abstract class AbstractEntityProxyState implements
	Serializable,
	LocalDataStoreProvider,
	EntityClassifier,
	ReferencedEntityBuilderProvider
{
	@Serial private static final long serialVersionUID = -6935480192166155348L;
	/**
	 * The sealed entity that is being proxied.
	 */
	@Nonnull protected final EntityContract entity;
	/**
	 * The class of the proxy was built upon.
	 */
	@Nonnull protected final Class<?> proxyClass;
	/**
	 * The map of recipes provided from outside that are used to build the proxy.
	 */
	@Nonnull protected final Map<ProxyEntityCacheKey, ProxyRecipe> recipes;
	/**
	 * The index of referenced entity schemas by their type at the time the proxy was built.
	 */
	@Getter
	@Nonnull protected final Map<String, EntitySchemaContract> referencedEntitySchemas;
	/**
	 * The merged map all recipes - the ones provided from outside and the ones created with default configuration on
	 * the fly during the proxy building.
	 */
	@Nonnull protected transient Map<ProxyEntityCacheKey, ProxyRecipe> collectedRecipes;
	/**
	 * The reflection lookup instance used to access the reflection data in a memoized fashion.
	 */
	@Nonnull protected transient ReflectionLookup reflectionLookup;
	/**
	 * Cache for the already generated proxies so that the same method call returns the same instance.
	 */
	@Nonnull protected transient Map<ProxyInstanceCacheKey, ProxyWithUpsertCallback> generatedProxyObjects;
	/**
	 * Whether {@link #generatedProxyObjects} may contain a draft of a referenced entity. An entity can have thousands
	 * of links, so adding a link must not search all generated proxies for drafts that most editors never create.
	 */
	private transient boolean referenceTargetsDrafted;
	/**
	 * The local data store that is used to store the data that are not part of the sealed entity.
	 */
	@Nullable private Map<String, Serializable> localDataStore;

	protected AbstractEntityProxyState(
		@Nonnull EntityContract entity,
		@Nonnull Map<String, EntitySchemaContract> referencedEntitySchemas,
		@Nonnull Class<?> proxyClass,
		@Nonnull Map<ProxyEntityCacheKey, ProxyRecipe> recipes,
		@Nonnull Map<ProxyEntityCacheKey, ProxyRecipe> collectedRecipes,
		@Nonnull ReflectionLookup reflectionLookup
	) {
		this.entity = entity;
		this.referencedEntitySchemas = referencedEntitySchemas;
		this.proxyClass = proxyClass;
		this.recipes = recipes;
		this.collectedRecipes = collectedRecipes;
		this.reflectionLookup = reflectionLookup;
		this.generatedProxyObjects = new ConcurrentHashMap<>();
	}

	protected AbstractEntityProxyState(
		@Nonnull EntityContract entity,
		@Nonnull Map<String, EntitySchemaContract> referencedEntitySchemas,
		@Nonnull Class<?> proxyClass,
		@Nonnull Map<ProxyEntityCacheKey, ProxyRecipe> recipes,
		@Nonnull Map<ProxyEntityCacheKey, ProxyRecipe> collectedRecipes,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull Map<ProxyInstanceCacheKey, ProxyWithUpsertCallback> externalProxyObjectsCache
	) {
		this.entity = entity;
		this.referencedEntitySchemas = referencedEntitySchemas;
		this.proxyClass = proxyClass;
		this.recipes = recipes;
		this.collectedRecipes = collectedRecipes;
		this.reflectionLookup = reflectionLookup;
		this.generatedProxyObjects = externalProxyObjectsCache;
	}

	/**
	 * Returns the sealed entity that is being proxied.
	 *
	 * @return the underlying sealed entity instance
	 */
	@Nonnull
	public EntityContract getEntity() {
		return this.entity;
	}

	/**
	 * Returns the primary key of the sealed entity that is being proxied or null.
	 *
	 * @return primary key of the entity if available, otherwise null
	 */
	@Override
	@Nullable
	public Integer getPrimaryKey() {
		return this.entity.getPrimaryKey();
	}

	/**
	 * Returns the primary key of the sealed entity that is being proxied or throws exception.
	 *
	 * @return primary key of the entity
	 */
	@Override
	public int getPrimaryKeyOrThrowException() {
		return EntityClassifier.super.getPrimaryKeyOrThrowException();
	}

	/**
	 * Returns the class of the proxy was built upon.
	 *
	 * @return the proxy interface/class this state was created for
	 */
	@Nonnull
	public Class<?> getProxyClass() {
		return this.proxyClass;
	}

	/**
	 * Returns the reflection lookup used by this proxy state for memoized reflection access.
	 *
	 * @return reflection lookup instance
	 */
	@Nonnull
	public ReflectionLookup getReflectionLookup() {
		return this.reflectionLookup;
	}

	/**
	 * Returns entity schema from the {@link #entity}.
	 *
	 * @return schema of the proxied entity
	 */
	@Nonnull
	public EntitySchemaContract getEntitySchema() {
		return this.entity.getSchema();
	}

	/**
	 * Returns entity schema for the passed entity type.
	 *
	 * @param entityType name of the entity type
	 * @return entity schema for the passed entity type or empty result
	 */
	@Nonnull
	public Optional<EntitySchemaContract> getEntitySchema(@Nonnull String entityType) {
		return ofNullable(this.referencedEntitySchemas.get(entityType));
	}

	/**
	 * Returns entity schema for the passed entity type.
	 *
	 * @param entityType name of the entity type
	 * @return entity schema for the passed entity type
	 * @throws CollectionNotFoundException when the collection (entity type) is unknown
	 */
	@Nonnull
	public EntitySchemaContract getEntitySchemaOrThrowException(@Nonnull String entityType)
		throws CollectionNotFoundException {
		return ofNullable(this.referencedEntitySchemas.get(entityType))
			.orElseThrow(() -> new CollectionNotFoundException(entityType));
	}

	/**
	 * Returns existing or creates new memory Map data store for data written by {@link LocalDataStore}.
	 *
	 * @return a non-null mutable map backing the local data store
	 */
	@Nonnull
	@Override
	public Map<String, Serializable> getOrCreateLocalDataStore() {
		if (this.localDataStore == null) {
			this.localDataStore = new ConcurrentHashMap<>(16);
		}
		return this.localDataStore;
	}

	/**
	 * Returns existing memory Map data store for data written by {@link LocalDataStore}. Might return null, if there
	 * are no data written yet.
	 *
	 * @return the local data store map if already created, otherwise null
	 */
	@Nullable
	@Override
	public Map<String, Serializable> getLocalDataStoreIfPresent() {
		return this.localDataStore;
	}

	/**
	 * Creates new or returns existing proxy for an external entity that is accessible via reference of current entity.
	 *
	 * This method should be used if the referenced entity is not known (doesn't exists) but its entity primary key is
	 * known upfront.
	 *
	 * @param entitySchema schema of the entity to be created
	 * @param referenceName name of the reference the entity is accessed through
	 * @param expectedType contract that the proxy should implement
	 * @param primaryKey   primary key of the referenced entity
	 * @param type type of the referenced object (entity vs. reference)
	 * @param <T>          type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 * @throws EntityClassInvalidException if the proxy contract is not valid
	 */
	@Nonnull
	public <T> T getOrCreateReferencedEntityProxy(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull String referenceName,
		@Nonnull Class<T> expectedType,
		int primaryKey,
		@Nonnull ReferencedObjectType type
	) throws EntityClassInvalidException {
		final Supplier<ProxyWithUpsertCallback> instanceSupplier = () -> new ProxyWithUpsertCallback(
			ProxycianFactory.createEntityProxy(
				expectedType, this.recipes, this.collectedRecipes,
				new InitialEntityBuilder(entitySchema, primaryKey),
				this.referencedEntitySchemas,
				getReflectionLookup()
			)
		);
		return this.generatedProxyObjects.computeIfAbsent(
				new ReferencedEntityProxyCacheKey(referenceName, primaryKey, type),
				key -> instanceSupplier.get()
			)
			.proxy(
				expectedType,
				instanceSupplier
			);
	}

	/**
	 * Creates new or returns existing proxy for an external entity that is accessible via parent of current entity.
	 *
	 * This method should be used if the referenced entity is known.
	 *
	 * @param expectedType            contract that the proxy should implement
	 * @param entity                  sealed entity to create proxy for
	 * @param <T>                     type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 */
	@Nonnull
	public <T> T getOrCreateParentEntityProxy(
		@Nonnull Class<T> expectedType,
		@Nonnull EntityContract entity
	) {
		final Supplier<ProxyWithUpsertCallback> instanceSupplier = () -> new ProxyWithUpsertCallback(
			createReferencedEntityProxy(expectedType, entity)
		);
		return this.generatedProxyObjects.computeIfAbsent(
			           new ParentProxyCacheKey(entity.getPrimaryKeyOrThrowException()),
			           key -> instanceSupplier.get()
		           ).proxy(expectedType, instanceSupplier);
	}

	/**
	 * Creates new or returns existing proxy for an external entity that is accessible via reference of current entity.
	 *
	 * This method should be used if the referenced entity is not known (doesn't exists) but its entity primary key is
	 * known upfront.
	 *
	 * @param entitySchema schema of the entity to be created
	 * @param expectedType contract that the proxy should implement
	 * @param primaryKey   primary key of the referenced entity
	 * @param <T>          type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 * @throws EntityClassInvalidException if the proxy contract is not valid
	 */
	@Nonnull
	public <T> T getOrCreateParentEntityProxy(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Class<T> expectedType,
		int primaryKey
	) throws EntityClassInvalidException {
		final Supplier<ProxyWithUpsertCallback> instanceSupplier = () -> new ProxyWithUpsertCallback(
			ProxycianFactory.createEntityProxy(
				expectedType, this.recipes, this.collectedRecipes,
				new InitialEntityBuilder(entitySchema, primaryKey),
				this.referencedEntitySchemas,
				getReflectionLookup()
			)
		);
		return this.generatedProxyObjects.computeIfAbsent(
			new ParentProxyCacheKey(primaryKey),
			key -> instanceSupplier.get()
		).proxy(
			expectedType,
			instanceSupplier
		);
	}

	/**
	 * Creates new or returns existing proxy for an external entity that is accessible via parent of current entity.
	 *
	 * This method should be used if the referenced entity is known.
	 *
	 * @param expectedType            contract that the proxy should implement
	 * @param primaryKey              primary key of the entity to get proxy for
	 * @param <T>                     type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 */
	@Nonnull
	public <T> Optional<T> getParentEntityProxyIfPresent(
		@Nonnull Class<T> expectedType,
		int primaryKey
	) {
		return ofNullable(
			this.generatedProxyObjects.get(
				new ParentProxyCacheKey(primaryKey)
			)
		).flatMap(it -> it.proxyIfPossible(expectedType));
	}

	/**
	 * Creates proxy instance of entity builder that implements `expectedType` contract and creates new entity builder.
	 *
	 * This method should be used if the referenced entity is not known (doesn't exists), and its primary key is also
	 * not known (the referenced entity needs to be persisted first).
	 *
	 * @param entitySchema schema of the entity to be created
	 * @param expectedType contract that the proxy should implement
	 * @param callback     callback that will be called when the entity is upserted
	 * @param <T>          type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 * @throws EntityClassInvalidException if the proxy contract is not valid
	 */
	@Nonnull
	public <T> T getOrCreateParentEntityProxyWithCallback(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Class<T> expectedType,
		@Nonnull Consumer<EntityReferenceContract> callback
	) throws EntityClassInvalidException {
		final PendingParentCacheKey pendingKey = PendingParentCacheKey.INSTANCE;
		final Supplier<ProxyWithUpsertCallback> instanceSupplier = () -> new ProxyWithUpsertCallback(
			ProxycianFactory.createEntityProxy(
				expectedType, this.recipes, this.collectedRecipes, new InitialEntityBuilder(entitySchema),
				this.referencedEntitySchemas, getReflectionLookup()
			), true
		);
		final ProxyWithUpsertCallback pending = this.generatedProxyObjects.get(pendingKey);
		final ProxyWithUpsertCallback holder = pending == null ? instanceSupplier.get() : pending;
		final T proxy = holder.proxy(expectedType, instanceSupplier);
		if (pending == null) {
			discardPendingParent(null);
			registerPendingDraft(pendingKey, () -> pendingKey, holder, (SealedEntityProxy) proxy, callback,
				key -> new ParentProxyCacheKey(key));
		}
		return proxy;
	}

	/**
	 * Creates new or returns existing proxy for an external entity that is accessible via reference of current entity.
	 *
	 * This method should be used if the referenced entity is known.
	 *
	 * @param expectedType            contract that the proxy should implement
	 * @param entity                  sealed entity to create proxy for
	 * @param <T>                     type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 */
	@Nonnull
	public <T> T getOrCreateReferencedEntityProxy(
		@Nonnull String referenceName,
		@Nonnull Class<T> expectedType,
		@Nonnull EntityContract entity,
		@Nonnull ReferencedObjectType type
	) {
		final Supplier<ProxyWithUpsertCallback> instanceSupplier = () -> new ProxyWithUpsertCallback(
			createReferencedEntityProxy(expectedType, entity)
		);
		return this.generatedProxyObjects.computeIfAbsent(
				new ReferencedEntityProxyCacheKey(referenceName, entity.getPrimaryKeyOrThrowException(), type),
				key -> instanceSupplier.get()
			)
			.proxy(expectedType, instanceSupplier);
	}

	/**
	 * Creates proxy instance of entity builder that implements `expectedType` contract and creates new entity builder.
	 *
	 * This method should be used if the referenced entity is not known (doesn't exists), and its primary key is also
	 * not known (the referenced entity needs to be persisted first).
	 *
	 * @param referenceName name of the reference
	 * @param primaryKey primary key of the referenced entity (if known)
	 * @param entitySchema schema of the entity to be created
	 * @param expectedType contract that the proxy should implement
	 * @param type type of the referenced object (reference vs. group)
	 * @param callback     callback that will be called when the entity is upserted
	 * @param <T>          type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 * @throws EntityClassInvalidException if the proxy contract is not valid
	 */
	@Nonnull
	public <T> T getOrCreateReferencedEntityProxyWithCallback(
		@Nonnull String referenceName,
		@Nullable Integer primaryKey,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Class<T> expectedType,
		@Nonnull ReferencedObjectType type,
		@Nonnull Consumer<EntityReferenceContract> callback
	) throws EntityClassInvalidException {
		return getOrCreateReferencedEntityProxyWithCallback(
			referenceName, primaryKey, entitySchema, expectedType, type, callback, null
		);
	}

	/**
	 * Returns the target registered under the key, or creates a pending one and registers it after the initializer
	 * succeeds. A new target of a single-valued reference supersedes another pending target.
	 *
	 * @param referenceName the reference to link
	 * @param primaryKey the supplied target key, or null when generated
	 * @param entitySchema the target schema
	 * @param expectedType the proxy contract
	 * @param type whether the proxy represents a target or group
	 * @param callback links the assigned key to the owner
	 * @param initializer changes the target before it is registered, or null when the caller gets it unchanged
	 * @param <T> the proxy contract type
	 * @return the registered or pending proxy
	 */
	@Nonnull
	public <T> T getOrCreateReferencedEntityProxyWithCallback(
		@Nonnull String referenceName,
		@Nullable Integer primaryKey,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Class<T> expectedType,
		@Nonnull ReferencedObjectType type,
		@Nonnull Consumer<EntityReferenceContract> callback,
		@Nullable Consumer<? super T> initializer
	) {
		final boolean target = type == ReferencedObjectType.TARGET;
		final ProxyInstanceCacheKey cacheKey = target ?
			new PendingReferenceTargetCacheKey(referenceName, primaryKey) : pendingReferenceGroupKey();
		final Supplier<ProxyWithUpsertCallback> instanceSupplier = () -> {
			final InitialEntityBuilder entityBuilder = primaryKey == null ?
				new InitialEntityBuilder(entitySchema) :
				new InitialEntityBuilder(entitySchema, primaryKey);
			final T proxy = ProxycianFactory.createEntityProxy(
				expectedType, this.recipes, this.collectedRecipes, entityBuilder,
				this.referencedEntitySchemas, getReflectionLookup()
			);
			return new ProxyWithUpsertCallback(proxy, true);
		};
		final ProxyWithUpsertCallback pending = this.generatedProxyObjects.get(cacheKey);
		// A target stored earlier is registered under its key, creating it again would be refused as a duplicate.
		final ProxyWithUpsertCallback registered = pending == null && target && primaryKey != null ?
			this.generatedProxyObjects.get(new ReferencedEntityProxyCacheKey(referenceName, primaryKey, type)) :
			pending;
		final ProxyWithUpsertCallback holder = registered == null ? instanceSupplier.get() : registered;
		final T proxy = holder.proxy(expectedType, instanceSupplier);
		if (initializer != null) {
			initializer.accept(proxy);
		}
		if (pending == null && target &&
			getEntitySchema().getReferenceOrThrowException(referenceName).getCardinality().getMax() == 1) {
			discardPendingReferenceTargets(referenceName, key -> true);
		}
		if (registered == null) {
			registerPendingDraft(
				cacheKey, () -> target ? cacheKey : pendingReferenceGroupKey(), holder, (SealedEntityProxy) proxy,
				callback, key -> new ReferencedEntityProxyCacheKey(referenceName, key, type)
			);
		}
		return proxy;
	}

	/**
	 * Publishes a draft's link only while its owner still holds the same registration.
	 *
	 * @param cacheKey the initial registration key
	 * @param currentKey locates the registration after a link key is assigned
	 * @param holder the registered draft
	 * @param proxy the draft editor
	 * @param callback links the stored draft to its owner
	 * @param storedKey computes the cache key for the stored entity
	 */
	private void registerPendingDraft(
		@Nonnull ProxyInstanceCacheKey cacheKey, @Nonnull Supplier<ProxyInstanceCacheKey> currentKey,
		@Nonnull ProxyWithUpsertCallback holder, @Nonnull SealedEntityProxy proxy,
		@Nonnull Consumer<EntityReferenceContract> callback,
		@Nonnull IntFunction<ProxyInstanceCacheKey> storedKey
	) {
		this.generatedProxyObjects.put(cacheKey, holder);
		this.referenceTargetsDrafted |= cacheKey instanceof PendingReferenceTargetCacheKey;
		final SealedEntityProxyState state = (SealedEntityProxyState) ((ProxyStateAccessor) proxy).getProxyState();
		state.onFirstUpsert(entityReference -> {
			final ProxyInstanceCacheKey key = currentKey.get();
			if (this.generatedProxyObjects.remove(key, holder)) {
				callback.accept(entityReference);
				this.generatedProxyObjects.put(
					storedKey.apply(entityReference.getPrimaryKeyOrThrowException()), holder
				);
			}
		});
	}

	/**
	 * Creates new proxy for an entity that is accessible via reference of current entity.
	 *
	 * @param expectedType            contract that the proxy should implement
	 * @param entity                  sealed entity to create proxy for
	 * @param <T>                     type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 */
	@Nonnull
	public <T> T createReferencedEntityProxy(
		@Nonnull Class<T> expectedType,
		@Nonnull EntityContract entity
	) {
		return ProxycianFactory.createEntityProxy(
			expectedType, this.recipes, this.collectedRecipes, entity, this.referencedEntitySchemas, getReflectionLookup()
		);
	}

	/**
	 * Creates new proxy for a reference.
	 *
	 * This method should be used if the reference is known.
	 *
	 * @param mainType                main contract of the outer entity proxy
	 * @param expectedType            contract that the proxy should implement
	 * @param entity                  sealed entity to create proxy for
	 * @param reference               reference instance to create proxy for
	 * @param referenceAttributeTypes attribute schema of the reference (by name)
	 * @param <T>                     type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 */
	@Nonnull
	public <T> T createNewReferenceProxy(
		@Nonnull Class<?> mainType,
		@Nonnull Class<T> expectedType,
		@Nonnull EntityContract entity,
		@Nonnull ReferenceContract reference,
		@Nonnull Map<String, AttributeSchemaContract> referenceAttributeTypes
	) {
		return ProxycianFactory.createEntityReferenceProxy(
			mainType, expectedType, this.recipes, this.collectedRecipes,
			entity, this::getPrimaryKey,
			this.referencedEntitySchemas,
			reference, referenceAttributeTypes,
			getReflectionLookup(),
			this.generatedProxyObjects
		);
	}

	/**
	 * Creates new proxy for a reference.
	 *
	 * This method should be used if the referenced entity is not known (doesn't exists), and its primary key is also
	 * not known (the referenced entity needs to be persisted first).
	 *
	 * @param expectedType            contract that the proxy should implement
	 * @param reference               reference instance to create proxy for
	 * @param attributeTypes          attribute schema of the reference (by name)
	 * @param <T>                     type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 */
	@Nonnull
	public <T> T getOrCreateEntityReferenceProxy(
		@Nonnull Class<T> expectedType,
		@Nonnull ReferenceContract reference,
		@Nonnull Map<String, AttributeSchemaContract> attributeTypes
	) {
		final Supplier<ProxyWithUpsertCallback> instanceSupplier = () -> new ProxyWithUpsertCallback(
			ProxycianFactory.createEntityReferenceProxy(
				this.getProxyClass(), expectedType, this.recipes, this.collectedRecipes,
				this.entity, this::getPrimaryKey,
				this.referencedEntitySchemas,
				SealedEntityReferenceProxyState.copyReference(reference),
				attributeTypes, getReflectionLookup(),
				this.generatedProxyObjects
			)
		);
		final ReferenceKey referenceKey = reference.getReferenceKey();
		Assert.isPremiseValid(
			!referenceKey.isUnknownReference(),
			"Cannot create reference proxy for reference without assigned primary key!"
		);
		return this.generatedProxyObjects.computeIfAbsent(
				new ReferenceProxyCacheKey(reference.getReferenceKey()),
				key -> instanceSupplier.get()
			)
			.proxy(
				expectedType,
				instanceSupplier
			);
	}

	/**
	 * Creates new proxy for an entity wrapped by this proxy using passed entity but sharing outer contract and recipes.
	 *
	 * @param entity entity to be wrapped
	 * @param <T>    type of contract that the proxy should implement
	 * @return proxy instance of sealed entity
	 */
	@Nonnull
	public <T> T cloneProxy(@Nonnull EntityContract entity) {
		// noinspection unchecked
		return (T) ProxycianFactory.createEntityProxy(
			getProxyClass(), this.recipes, this.collectedRecipes, entity, this.referencedEntitySchemas, getReflectionLookup(),
			stateClone -> {
				stateClone.registerReferencedInstancesObjects(this.generatedProxyObjects);
				this.generatedProxyObjects.forEach((key, holder) -> {
					if (key instanceof ReferenceProxyCacheKey) {
						stateClone.generatedProxyObjects.put(key, holder.referenceSnapshot());
					}
				});
			}
		);
	}

	/**
	 * Returns the registered proxy, matching the registration context in creation methods method.
	 *
	 * @param referenceName the {@link ReferenceSchemaContract#getName()} of the referenced entity type
	 * @param referencedPrimaryKey the {@link EntityContract#getPrimaryKey()} of the referenced entity
	 * @param expectedType         the expected class type of the proxy
	 * @param type the type of the referenced object
	 * @return optional containing the proxy if present and compatible, otherwise empty
	 */
	@Nonnull
	public <T> Optional<T> getReferencedEntityObjectIfPresent(
		@Nonnull String referenceName,
		int referencedPrimaryKey,
		@Nonnull Class<T> expectedType,
		@Nonnull ReferencedObjectType type
	) {
		return ofNullable(this.generatedProxyObjects.get(
			new ReferencedEntityProxyCacheKey(referenceName, referencedPrimaryKey, type)
		)).flatMap(it -> it.proxyIfPossible(expectedType));
	}

	/**
	 * Looks up a proxy for a referenced object whose primary key has yet to be assigned.
	 *
	 * @param referenceName the reference name
	 * @param expectedType the expected proxy contract
	 * @param type whether the proxy represents a target or group
	 * @param <T> the proxy contract type
	 * @return the pending proxy if available and compatible
	 */
	@Nonnull
	public <T> Optional<T> getPendingReferencedEntityObjectIfPresent(
		@Nonnull String referenceName, @Nonnull Class<T> expectedType, @Nonnull ReferencedObjectType type
	) {
		return type == ReferencedObjectType.TARGET ?
			ofNullable(this.generatedProxyObjects.get(new PendingReferenceTargetCacheKey(referenceName, null)))
				.flatMap(it -> it.proxyIfPossible(expectedType)) :
			empty();
	}

	/**
	 * Method registers created proxy object that was created by this proxy instance and relates to referenced objects
	 * accessed via it. We need to provide exactly the same instances of those objects when the same method is called
	 * or the logically same object is retrieved via different method with compatible type.
	 *
	 * @param referenceName the {@link ReferenceSchemaContract#getName()} of the referenced entity type
	 * @param referencedPrimaryKey the {@link EntityContract#getPrimaryKey()} of the referenced entity
	 * @param type the type of the referenced object
	 * @param proxy                the proxy object
	 */
	public void registerReferencedEntityObject(
		@Nonnull String referenceName,
		int referencedPrimaryKey,
		@Nonnull ReferencedObjectType type,
		@Nonnull Object proxy
	) {
		SealedEntityProxyState.lockPrimaryKey(proxy);
		this.generatedProxyObjects.put(
			new ReferencedEntityProxyCacheKey(referenceName, referencedPrimaryKey, type),
			new ProxyWithUpsertCallback(proxy)
		);
	}

	/**
	 * Registers a referenced parent object by associating it with its primary key
	 * in the generated proxy objects cache.
	 *
	 * @param primaryKey the primary key representing the parent object
	 * @param proxy the proxy object representing the referenced parent object, must not be null
	 */
	public void registerReferencedParentObject(
		int primaryKey,
		@Nonnull Object proxy
	) {
		SealedEntityProxyState.lockPrimaryKey(proxy);
		this.generatedProxyObjects.put(
			new ParentProxyCacheKey(primaryKey),
			new ProxyWithUpsertCallback(proxy)
		);
	}

	/**
	 * Method unregisters created proxy object that was created by this proxy instance and relates to reference
	 * accessed via it.
	 *
	 * @param referenceKey the {@link ReferenceKey} of the reference
	 */
	public void unregisterReferenceObject(@Nonnull ReferenceKey referenceKey) {
		this.generatedProxyObjects.remove(new ReferenceProxyCacheKey(referenceKey));
		this.generatedProxyObjects.remove(new PendingReferenceGroupCacheKey(referenceKey));
	}

	/**
	 * Uses the owning link's current key to locate its pending group.
	 *
	 * @return the cache key for the group's draft
	 */
	@Nonnull
	private PendingReferenceGroupCacheKey pendingReferenceGroupKey() {
		return new PendingReferenceGroupCacheKey(((SealedEntityReferenceProxyState) this).getReference()
			.getReferenceKey());
	}

	/**
	 * Keeps a pending group attached when its owning link receives a stored key.
	 *
	 * @param original the key previously used by the link
	 * @param assigned the key assigned to the link
	 */
	protected void rekeyPendingReferenceGroup(@Nonnull ReferenceKey original, @Nonnull ReferenceKey assigned) {
		final ProxyWithUpsertCallback group =
			this.generatedProxyObjects.remove(new PendingReferenceGroupCacheKey(original));
		if (group != null) {
			this.generatedProxyObjects.put(new PendingReferenceGroupCacheKey(assigned), group);
		}
	}

	/**
	 * Method unregisters created proxy object that was created by this proxy instance and relates to referenced objects
	 * accessed via it.
	 *
	 * @param referenceName the {@link ReferenceSchemaContract#getName()} of the referenced entity type
	 * @param referencedPrimaryKey the {@link EntityContract#getPrimaryKey()} of the referenced entity
	 * @param type the type of the referenced object
	 */
	public void unregisterReferencedEntityObject(
		@Nonnull String referenceName,
		int referencedPrimaryKey,
		@Nonnull ReferencedObjectType type
	) {
		this.generatedProxyObjects.remove(
			new ReferencedEntityProxyCacheKey(referenceName, referencedPrimaryKey, type)
		);
	}

	/**
	 * Forgets a superseded target before it can be collected by a deep upsert.
	 *
	 * @param referenceName the reference being changed
	 * @param discard selects draft keys to discard, including null for a draft without a key
	 */
	public void discardPendingReferenceTargets(
		@Nonnull String referenceName, @Nonnull Predicate<Integer> discard
	) {
		if (!this.referenceTargetsDrafted) {
			return;
		}
		discardPendingDrafts(
			entry -> entry.getKey() instanceof PendingReferenceTargetCacheKey target &&
				target.referenceName().equals(referenceName) &&
				discard.test(((SealedEntityProxy) entry.getValue().proxies.get(0)).entity().getPrimaryKey())
		);
	}

	/** Cancels the draft of the reference's group. */
	public void discardPendingReferenceGroup() {
		this.generatedProxyObjects.remove(pendingReferenceGroupKey());
	}

	/**
	 * Detaches unstored parents superseded by the child's choice.
	 *
	 * @param retainedKey the chosen key, or null when clearing the parent
	 */
	public void discardPendingParent(@Nullable Integer retainedKey) {
		discardPendingDrafts(entry -> entry.getKey() == PendingParentCacheKey.INSTANCE ||
			entry.getKey() instanceof ParentProxyCacheKey parent &&
				!Integer.valueOf(parent.entityPrimaryKey()).equals(retainedKey) &&
				entry.getValue().proxies.get(0) instanceof SealedEntityProxy proxy &&
				proxy.entity() instanceof InitialEntityBuilder);
	}

	/**
	 * Locks staged targets whose keys have been captured by reference rows.
	 *
	 * @param referenceName the owner's reference name
	 * @param selected matches the newly linked keys
	 */
	public void lockPendingReferenceTargets(@Nonnull String referenceName, @Nonnull Predicate<Integer> selected) {
		if (!this.referenceTargetsDrafted) {
			return;
		}
		this.generatedProxyObjects.forEach((key, holder) -> {
			if (key instanceof PendingReferenceTargetCacheKey pending &&
				pending.referenceName().equals(referenceName)) {
				final SealedEntityProxy proxy = (SealedEntityProxy) holder.proxies.get(0);
				if (selected.test(proxy.getPrimaryKey())) {
					SealedEntityProxyState.lockPrimaryKey(proxy);
				}
			}
		});
	}

	/**
	 * Removes draft registrations, which also disables their first-upsert callbacks.
	 *
	 * @param selection selects registrations to cancel
	 */
	private void discardPendingDrafts(
		@Nonnull Predicate<Map.Entry<ProxyInstanceCacheKey, ProxyWithUpsertCallback>> selection
	) {
		this.generatedProxyObjects.entrySet().removeIf(selection);
	}

	/**
	 * Returns a stream of entity builders with upsert callbacks for all referenced entities reachable
	 * from this proxy according to the provided propagation depth.
	 *
	 * - SHALLOW: only directly referenced entities/reference proxies created by this state
	 * - DEEP: recursively includes referenced entities of those referenced entities as well
	 *
	 * @param propagation controls whether referenced entities are traversed shallowly or deeply
	 * @return stream of entity builders with their associated upsert callbacks
	 */
	@Override
	@Nonnull
	public Stream<EntityBuilderWithCallback> getReferencedEntityBuildersWithCallback(@Nonnull Propagation propagation) {
		return getReferencedEntityBuildersWithCallback(propagation, null);
	}

	/**
	 * Lazily traverses descendants while retaining the ancestors of each branch.
	 *
	 * @param propagation the upsert propagation mode
	 * @param ancestors the active path leading to this state, or null at the root
	 * @return stream of builders in descendant-first order
	 */
	@Nonnull
	private Stream<EntityBuilderWithCallback> getReferencedEntityBuildersWithCallback(
		@Nonnull Propagation propagation, @Nullable UpsertPath ancestors
	) {
		for (UpsertPath ancestor = ancestors; ancestor != null; ancestor = ancestor.parent()) {
			if (ancestor.state() == this) {
				final List<String> entities = new ArrayList<>();
				entities.add(getType() + "[" + getPrimaryKey() + "]");
				for (UpsertPath edge = ancestors; edge != ancestor.parent(); edge = edge.parent()) {
					entities.add(edge.state().getType() + "[" + edge.state().getPrimaryKey() + "]");
				}
				Collections.reverse(entities);
				throw new EvitaInvalidUsageException("Cyclic entity dependency: " + String.join(" -> ", entities));
			}
		}
		final UpsertPath path = new UpsertPath(this, ancestors);
		// Link pending targets first so replacement can detach the old target before collecting its changes.
		return this.generatedProxyObjects.entrySet().stream()
			.filter(
				it -> it.getKey() instanceof ParentProxyCacheKey ||
					it.getKey() == PendingParentCacheKey.INSTANCE ||
					it.getKey() instanceof ReferencedEntityProxyCacheKey ||
					it.getKey() instanceof PendingReferenceTargetCacheKey ||
					it.getKey() instanceof PendingReferenceGroupCacheKey
			)
			.sorted(Comparator.comparing(it -> !(it.getKey() instanceof PendingReferenceTargetCacheKey)))
			.filter(it -> this.generatedProxyObjects.get(it.getKey()) == it.getValue())
			.flatMap(
				it -> Stream.concat(
					// we need first store the referenced entities of referenced entity (depth wise)
					it.getValue().getSealedEntityProxies()
						.flatMap(proxy -> {
							if (proxy instanceof ProxyStateAccessor accessor &&
								accessor.getProxyState() instanceof AbstractEntityProxyState state) {
								return state.getReferencedEntityBuildersWithCallback(propagation, path);
							}
							return proxy.getReferencedEntityBuildersWithCallback(propagation);
						}),
					// and then the referenced entity itself
					it.getValue().getSealedEntityProxies()
						.map(proxy -> proxy.getEntityBuilderWithCallback(propagation))
						.filter(Optional::isPresent)
						.map(Optional::get)
				)
			);
	}

	/**
	 * One step on the active path through the editor graph.
	 *
	 * @param state the actual proxy state at this step
	 * @param parent the previous step, or null for the starting editor
	 */
	private record UpsertPath(@Nonnull AbstractEntityProxyState state, @Nullable UpsertPath parent) {
	}

	/**
	 * Method propagates references to the referenced instances to the {@link #generatedProxyObjects} cache of this state.
	 *
	 * @param generatedProxyObjects from previous state
	 */
	void registerReferencedInstancesObjects(@Nonnull Map<ProxyInstanceCacheKey, ProxyWithUpsertCallback> generatedProxyObjects) {
		this.generatedProxyObjects.putAll(generatedProxyObjects);
		for (ProxyInstanceCacheKey key : generatedProxyObjects.keySet()) {
			if (key instanceof PendingReferenceTargetCacheKey) {
				this.referenceTargetsDrafted = true;
				break;
			}
		}
	}

	/**
	 * Method is called during Java (de)serialization process. It is used to initialize the transient fields.
	 *
	 * @param ois object input stream used by Java serialization
	 * @throws ClassNotFoundException when a class cannot be resolved during deserialization
	 * @throws IOException when the underlying stream fails
	 */
	@Serial
	private void readObject(@Nonnull ObjectInputStream ois) throws ClassNotFoundException, IOException {
		ois.defaultReadObject();
		this.reflectionLookup = ReflectionLookup.NO_CACHE_INSTANCE;
		this.collectedRecipes = new ConcurrentHashMap<>(this.recipes);
		this.generatedProxyObjects = new ConcurrentHashMap<>();
	}

	/**
	 * A cache key used for identifying a specific proxy instance of a referenced entity.
	 * This key uniquely represents a combination of a reference name, an entity's primary key,
	 * and the referenced object type, which together identify a proxy instance in the cache.
	 *
	 * This record implements the {@link ProxyInstanceCacheKey} interface, signifying its use
	 * as a key for caching generated proxy instances.
	 *
	 * @param referenceName The name of the reference associated with the proxy instance.
	 * @param entityPrimaryKey The primary key of the entity that the proxy instance represents.
	 * @param type The type of the referenced object associated with the proxy instance.
	 */
	protected record ReferencedEntityProxyCacheKey(
		@Nonnull String referenceName,
		int entityPrimaryKey,
		@Nonnull ReferencedObjectType type
	) implements ProxyInstanceCacheKey {

	}

	/**
	 * Identifies an entity draft before it has been linked to the owner.
	 *
	 * @param referenceName the reference to link
	 * @param primaryKey the supplied target key, or null when generated
	 */
	private record PendingReferenceTargetCacheKey(
		@Nonnull String referenceName,
		@Nullable Integer primaryKey
	) implements ProxyInstanceCacheKey {
	}

	/**
	 * Identifies a group draft by the link that will receive it.
	 *
	 * @param link the owning link, including the internal key of a duplicate
	 */
	private record PendingReferenceGroupCacheKey(@Nonnull ReferenceProxyCacheKey link)
		implements ProxyInstanceCacheKey {

		/**
		 * Uses the full link key to distinguish duplicates even before storage assigns their internal keys.
		 *
		 * @param referenceKey the owning link's current key
		 */
		private PendingReferenceGroupCacheKey(@Nonnull ReferenceKey referenceKey) {
			this(new ReferenceProxyCacheKey(referenceKey));
		}
	}

	/** Identifies a generated parent before it has a primary key. */
	private enum PendingParentCacheKey implements ProxyInstanceCacheKey {
		INSTANCE
	}

	/**
	 * Cache key for generated entity proxies of parent entities.
	 *
	 * @param entityPrimaryKey entity primary key
	 */
	protected record ParentProxyCacheKey(
		int entityPrimaryKey
	) implements ProxyInstanceCacheKey {

	}

	/**
	 * Cache key for generated entity proxies of references.
	 *
	 * @param referenceName name of the reference
	 * @param referencedEntityPrimaryKey primary key of the referenced entity
	 * @param internalPrimaryKey internal primary key of the referenced
	 */
	protected record ReferenceProxyCacheKey(
		@Nonnull String referenceName,
		int referencedEntityPrimaryKey,
		int internalPrimaryKey
	) implements ProxyInstanceCacheKey {

		/**
		 * Creates cache key from a {@link ReferenceKey} ensuring it represents a known reference.
		 *
		 * @param referenceKey composite key of the reference (name + referenced pk + internal pk)
		 */
		public ReferenceProxyCacheKey(@Nonnull ReferenceKey referenceKey) {
			this(
				referenceKey.referenceName(),
				referenceKey.primaryKey(),
				referenceKey.internalPrimaryKey()
			);
			Assert.isPremiseValid(
				!referenceKey.isUnknownReference(),
				"Cannot create cache key for reference without assigned primary key!"
			);
		}
	}

	/**
	 * Holds the proxy instances that represent the same entity or reference through different contracts.
	 */
	protected static class ProxyWithUpsertCallback {
		@Nonnull private final List<Object> proxies;
		private final boolean createsEntity;
		@Nullable private ReferenceEditingState referenceEditingState;

		/**
		 * Creates a holder for a proxy instance.
		 *
		 * @param proxy the proxy instance to register
		 */
		public ProxyWithUpsertCallback(@Nonnull Object proxy) {
			this(proxy, false);
		}

		/**
		 * Creates a holder for a proxy representing an entity that will be inserted.
		 *
		 * @param proxy the proxy instance to register
		 * @param createsEntity whether the proxy holds a new entity
		 */
		private ProxyWithUpsertCallback(@Nonnull Object proxy, boolean createsEntity) {
			this.proxies = new ArrayList<>(2);
			this.proxies.add(proxy);
			this.createsEntity = createsEntity;
		}

		/** Creates a reference holder before its first contract is requested. */
		ProxyWithUpsertCallback() {
			this.proxies = new ArrayList<>(2);
			this.createsEntity = false;
		}

		/**
		 * Returns the reference that a new contract will share.
		 *
		 * @return the shared reference, if a contract has been handed out
		 */
		@Nonnull
		Optional<ReferenceContract> sharedReference() {
			return ofNullable(this.referenceEditingState).map(ReferenceEditingState::currentReference);
		}

		/**
		 * Registers the editor as a contract of the owner.
		 *
		 * @param proxy the instance being handed out
		 * @param reset whether the owner is replacing the reference content
		 */
		void handOutReference(@Nonnull Object proxy, boolean reset) {
			if (proxy instanceof ProxyStateAccessor accessor &&
				accessor.getProxyState() instanceof SealedEntityReferenceProxyState state) {
				if (this.referenceEditingState == null) {
					this.referenceEditingState = state.editingState();
				} else {
					state.useEditingState(this.referenceEditingState, reset);
				}
			}
		}

		/**
		 * Replaces the reference content for all the owner's contracts.
		 *
		 * @param reference the empty replacement under the current reference key
		 */
		void resetReference(@Nonnull ReferenceContract reference) {
			if (this.referenceEditingState == null) {
				this.referenceEditingState = new ReferenceEditingState(reference);
			} else {
				this.referenceEditingState.reference = reference;
				this.referenceEditingState.builder = null;
			}
		}

		/**
		 * Captures the owner's reference in a holder independent of the live contracts.
		 *
		 * @return the reference holder for the snapshot
		 */
		@Nonnull
		private ProxyWithUpsertCallback referenceSnapshot() {
			final ProxyWithUpsertCallback snapshot = new ProxyWithUpsertCallback();
			sharedReference().map(SealedEntityReferenceProxyState::copyReference).ifPresent(snapshot::resetReference);
			return snapshot;
		}

		/**
		 * Applies separate edits to the shared builder in the order the editors were opened.
		 */
		void mergeSeparateReferenceEditors() {
			final SealedEntityReferenceProxy shared = sharedReferenceProxy();
			forEachSeparateReference(proxy -> {
				final ReferenceBuilder source = proxy.getReferenceBuilderIfPresent().orElse(null);
				if (source != null && source.hasChanges()) {
					if (shared == null) {
						throw new GenericEvitaInternalError(
							"Reference `" + source.getReferenceKey() + "` is edited, but its entity does not know it!"
						);
					}
					SealedEntityReferenceProxyState.applyReferenceChanges(source, shared.getReferenceBuilder());
				}
			});
		}

		/**
		 * Settles the shared state and refreshes the separate editors included in the write.
		 *
		 * @param propagation whether the separate editors were included
		 * @param entityReference the written owner with any assigned keys
		 * @param outcome the outcome of the write
		 */
		void referenceUpserted(
			@Nonnull Propagation propagation,
			@Nonnull EntityReferenceContract entityReference,
			@Nullable EditorWriteOutcome outcome
		) {
			final ReferenceEditingState shared = this.referenceEditingState;
			if (shared == null) {
				return;
			}
			final boolean changed = shared.builder != null && shared.builder.hasChanges();
			final SealedEntityReferenceProxy representative = sharedReferenceProxy();
			if (representative != null) {
				referenceProxyState(representative).notifyBuilderUpserted(entityReference, outcome, false);
			}
			if (propagation == Propagation.DEEP) {
				forEachSeparateReference(proxy -> {
					final ReferenceEditingState separate = referenceProxyState(proxy).editingState();
					if (changed || separate.builder != null && separate.builder.hasChanges()) {
						separate.writeOutcome = outcome;
					}
					separate.reference = shared.reference;
					separate.builder = null;
				});
			}
		}

		/**
		 * Returns the state behind a reference proxy.
		 *
		 * @param proxy the reference proxy
		 * @return the state passed to its methods
		 */
		@Nonnull
		private static SealedEntityReferenceProxyState referenceProxyState(@Nonnull SealedEntityReferenceProxy proxy) {
			return (SealedEntityReferenceProxyState) ((ProxyStateAccessor) proxy).getProxyState();
		}

		/**
		 * Returns a proxy instance implementing the requested contract. If such proxy is already stored,
		 * it is returned; otherwise a new proxy is created via the supplied factory and memoized.
		 *
		 * @param classToImplement the expected proxy contract
		 * @param newInstanceSupplier supplier that creates a new proxy holder when needed
		 * @param <T> concrete contract type of the requested proxy
		 * @return proxy instance implementing the requested contract
		 */
		@SuppressWarnings("unchecked")
		@Nonnull
		public <T> T proxy(@Nonnull Class<T> classToImplement, @Nonnull Supplier<ProxyWithUpsertCallback> newInstanceSupplier) {
			for (Object proxy : this.proxies) {
				if (classToImplement.isInstance(proxy)) {
					return (T) proxy;
				}
			}
			final ProxyWithUpsertCallback newInstance = newInstanceSupplier.get();
			Assert.isTrue(!newInstance.createsEntity,
				() -> "Cannot create another entity for proxy contract `" + classToImplement.getName() + "` " +
					"because an entity is already registered for this key.");
			final T proxy = newInstance.proxy(
				classToImplement,
				() -> {
					throw new GenericEvitaInternalError("Should not happen - the supplier should provide correct type!");
				}
			);
			this.proxies.add(proxy);
			return proxy;
		}

		/**
		 * Attempts to return a proxy implementing the requested contract if already present.
		 *
		 * @param classToImplement the expected proxy contract
		 * @param <T> concrete contract type of the requested proxy
		 * @return optional containing the proxy if available, otherwise empty
		 */
		@SuppressWarnings("unchecked")
		@Nonnull
		public <T> Optional<T> proxyIfPossible(@Nonnull Class<T> classToImplement) {
			for (Object proxy : this.proxies) {
				if (classToImplement.isInstance(proxy)) {
					return of((T) proxy);
				}
			}
			return empty();
		}

		/**
		 * Returns a stream of proxies that implement SealedEntityProxy interface.
		 *
		 * @return stream of sealed-entity proxies stored in this holder
		 */
		@Nonnull
		public Stream<SealedEntityProxy> getSealedEntityProxies() {
			return this.proxies.stream().filter(SealedEntityProxy.class::isInstance).map(SealedEntityProxy.class::cast);
		}

		/**
		 * Returns the shared representative for a shallow traversal or all contracts for a deep traversal.
		 *
		 * @param propagation whether to include every reference proxy
		 * @return the selected proxies
		 */
		@Nonnull
		public Stream<SealedEntityReferenceProxy> getSealedEntityReferenceProxies(@Nonnull Propagation propagation) {
			return propagation == Propagation.DEEP ? referenceProxies() : referenceProxies()
				.filter(proxy -> referenceProxyState(proxy).editingState() == this.referenceEditingState)
				.limit(1);
		}

		/**
		 * Rekeys editors whose pending changes are outside the shallow write.
		 *
		 * @param key the key of the persisted reference
		 */
		void rekeySeparateReferenceEditors(@Nonnull ReferenceKey key) {
			forEachSeparateReference(proxy -> referenceProxyState(proxy).rekeyReference(key));
		}

		/**
		 * @return the first proxy sharing the owner's editing state, or null if none exists
		 */
		@Nullable
		SealedEntityReferenceProxy sharedReferenceProxy() {
			for (final Object candidate : this.proxies) {
				if (candidate instanceof SealedEntityReferenceProxy proxy &&
					referenceProxyState(proxy).editingState() == this.referenceEditingState) {
					return proxy;
				}
			}
			return null;
		}

		/** Checks every editor before any of the reference changes are merged. */
		void checkReferenceEditorsForUpsert() {
			for (final Object candidate : this.proxies) {
				if (candidate instanceof SealedEntityReferenceProxy proxy) {
					proxy.getReferenceBuilderForUpsert();
				}
			}
		}

		/**
		 * @param action operation on independently opened editors in opening order
		 */
		private void forEachSeparateReference(@Nonnull Consumer<SealedEntityReferenceProxy> action) {
			for (final Object candidate : this.proxies) {
				if (candidate instanceof SealedEntityReferenceProxy proxy &&
					referenceProxyState(proxy).editingState() != this.referenceEditingState) {
					action.accept(proxy);
				}
			}
		}

		/**
		 * Returns the reference proxies in this holder.
		 *
		 * @return the reference proxies
		 */
		@Nonnull
		private Stream<SealedEntityReferenceProxy> referenceProxies() {
			return this.proxies.stream()
				.filter(SealedEntityReferenceProxy.class::isInstance)
				.map(SealedEntityReferenceProxy.class::cast);
		}

	}

}
