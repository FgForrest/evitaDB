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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.proxy.EditorWriteOutcome;
import io.evitadb.api.proxy.SealedEntityProxy;
import io.evitadb.api.proxy.SealedEntityReferenceProxy;
import io.evitadb.api.proxy.impl.ProxycianFactory.ProxyEntityCacheKey;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.Entity;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.EntityReferenceWithAssignedPrimaryKeys;
import io.evitadb.api.requestResponse.data.structure.ExistingEntityBuilder;
import io.evitadb.api.requestResponse.data.structure.InitialEntityBuilder;
import io.evitadb.api.requestResponse.data.structure.InitialReferenceBuilder;
import io.evitadb.api.requestResponse.data.structure.InternalEntityBuilder;
import io.evitadb.api.requestResponse.data.structure.Reference;
import io.evitadb.api.requestResponse.data.structure.References;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.ReflectionLookup;
import one.edee.oss.proxycian.recipe.ProxyRecipe;
import one.edee.oss.proxycian.trait.ProxyStateAccessor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.util.Optional.ofNullable;

/**
 * Proxy state for proxies that wrap sealed entity.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class SealedEntityProxyState
	extends AbstractEntityProxyState
	implements SealedEntityProxy {
	@Serial private static final long serialVersionUID = 586508293856395550L;
	/**
	 * Optional reference to the {@link EntityBuilder} that is created on demand by calling {@link SealedEntity#openForWrite()}
	 * from internally wrapped entity {@link #entity()}.
	 */
	@Nullable protected InternalEntityBuilder entityBuilder;
	/**
	 * Optional information about the last {@link EntityReference} returned from {@link EvitaSessionContract#upsertEntity(EntityMutation)},
	 * it may contain newly assigned {@link EntityContract#getPrimaryKey()} that is not available in the wrapped entity.
	 */
	@Nullable private EntityReferenceContract entityReference;
	/** A link has already captured this editor's primary key. */
	private boolean primaryKeyLocked;
	/** Links a newly stored entity to the editor that created it. */
	@Nullable private transient Consumer<EntityReferenceContract> firstUpsertCallback;

	/** Outcome of the session that made the last write, null when nothing was stored in a transaction. */
	@Nullable private transient EditorWriteOutcome writeOutcome;

	public SealedEntityProxyState(
		@Nonnull EntityContract entity,
		@Nonnull Map<String, EntitySchemaContract> referencedEntitySchemas,
		@Nonnull Class<?> proxyClass,
		@Nonnull Map<ProxyEntityCacheKey, ProxyRecipe> recipes,
		@Nonnull Map<ProxyEntityCacheKey, ProxyRecipe> collectedRecipes,
		@Nonnull ReflectionLookup reflectionLookup
	) {
		super(entity, referencedEntitySchemas, proxyClass, recipes, collectedRecipes, reflectionLookup);
	}

	@Nonnull
	@Override
	public String getType() {
		return this.entity.getType();
	}

	@Nullable
	@Override
	public Integer getPrimaryKey() {
		if (this.entityReference != null) {
			return this.entityReference.getPrimaryKey();
		}
		return this.entityBuilder == null ? this.entity.getPrimaryKey() : this.entityBuilder.getPrimaryKey();
	}

	/**
	 * Sets the key of an unlinked draft or checks that a linked or stored entity keeps its key.
	 *
	 * @param primaryKey the key requested by the caller
	 */
	public void setPrimaryKey(int primaryKey) {
		if (this.entityReference == null && this.entity instanceof InitialEntityBuilder initial) {
			final Integer current = initial.getPrimaryKey();
			Assert.isTrue(
				!this.primaryKeyLocked || Integer.valueOf(primaryKey).equals(current),
				() -> "Cannot change the primary key of linked entity `" + getType() + "` with key `" + current +
					"`. Set the primary key before linking the entity."
			);
			initial.setPrimaryKey(primaryKey);
			this.entityBuilder = initial;
		} else {
			Assert.isTrue(
				Integer.valueOf(primaryKey).equals(getPrimaryKey()),
				"Cannot change the primary key of an existing entity!"
			);
		}
	}

	/**
	 * Protects the key captured by a link when the supplied object is an entity editor.
	 *
	 * @param entity the entity supplied to the link setter
	 */
	public static void lockPrimaryKey(@Nonnull Object entity) {
		if (entity instanceof ProxyStateAccessor accessor &&
			accessor.getProxyState() instanceof SealedEntityProxyState state) {
			state.primaryKeyLocked = true;
		}
	}

	/**
	 * Publishes the link now if the initializer stored the entity, or when the entity is first stored.
	 *
	 * @param callback links the assigned primary key to the creating editor
	 */
	void onFirstUpsert(@Nonnull Consumer<EntityReferenceContract> callback) {
		if (this.entityReference == null) {
			this.firstUpsertCallback = callback;
		} else {
			callback.accept(this.entityReference);
		}
	}

	@Nonnull
	@Override
	public EntityContract entity() {
		return entityBuilderIfPresent()
			.map(EntityContract.class::cast)
			.orElse(this.entity);
	}

	@Nonnull
	@Override
	public Optional<EntityBuilderWithCallback> getEntityBuilderWithCallback(@Nonnull Propagation propagation) {
		propagateReferenceMutationsForUpsert(propagation);
		return Optional
			.ofNullable(this.entityBuilder)
			.map(
				it -> new EntityBuilderWithCallback(
					it,
					(EntityUpsertCallback) (entityReference, outcome) -> {
						// nothing was written for an editor without a change, so the last write stays the decisive one
						if (!(it instanceof ExistingEntityBuilder existing) || existing.hasChanges()) {
							this.writeOutcome = outcome;
						}
						this.entityReference = entityReference;
						final Entity snapshot = it instanceof InitialEntityBuilder initial ?
							initial.toInstanceWithPrimaryKey(entityReference.getPrimaryKeyOrThrowException()) :
							(Entity) it.toInstance();
						final Entity assignedSnapshot =
							entityReference instanceof EntityReferenceWithAssignedPrimaryKeys assigned ?
								withAssignedReferenceKeys(snapshot, assigned, propagation) : snapshot;
						this.entityBuilder = it instanceof ExistingEntityBuilder existing ?
							existing.reopen(assignedSnapshot) : new ExistingEntityBuilder(assignedSnapshot);
						final Consumer<EntityReferenceContract> callback = this.firstUpsertCallback;
						if (callback != null) {
							callback.accept(entityReference);
							this.firstUpsertCallback = null;
						}
						// we need to mark all references as upserted, since they were persisted along with the entity
						this.generatedProxyObjects
							.entrySet()
							.stream()
							.filter(goEntry -> goEntry.getKey() instanceof ReferenceProxyCacheKey)
							.forEach(entry ->
								entry.getValue().referenceUpserted(propagation, entityReference, outcome)
							);
					}
				)
			);
	}

	/**
	 * Uses the persisted reference keys in the refreshed builder so later writes address the stored links.
	 *
	 * @param snapshot the materialized entity just written
	 * @param assigned the persisted keys reported by the upsert
	 * @param propagation the editors whose changes were stored
	 * @return the entity with the persisted reference keys
	 */
	@Nonnull
	private Entity withAssignedReferenceKeys(
		@Nonnull Entity snapshot,
		@Nonnull EntityReferenceWithAssignedPrimaryKeys assigned,
		@Nonnull Propagation propagation
	) {
		if (assigned.reassignedReferenceKeys().isEmpty()) {
			return snapshot;
		}
		final ReferenceContract[] references = snapshot.getUnsafeReferencesArray().clone();
		final EntitySchemaContract schema = snapshot.getSchema();
		for (int i = 0; i < references.length; i++) {
			final ReferenceContract reference = references[i];
			final ReferenceKey original = reference.getReferenceKey();
			final ReferenceKey key = assigned.findReferenceKeysWithReassignedPrimaryKey(original);
			if (key != null) {
				rekeyPendingReferenceGroup(original, key);
				final ProxyWithUpsertCallback holder =
					this.generatedProxyObjects.remove(new ReferenceProxyCacheKey(original));
				if (holder != null) {
					if (propagation == Propagation.SHALLOW) {
						holder.rekeySeparateReferenceEditors(key);
					}
					this.generatedProxyObjects.put(new ReferenceProxyCacheKey(key), holder);
				}
				references[i] = withAssignedReferenceKey(reference, key, schema);
			}
		}
		Arrays.sort(references, ReferenceContract.FULL_COMPARATOR);
		return Entity._internalBuild(
			snapshot, snapshot.getPrimaryKeyOrThrowException(), snapshot.version(), schema, null,
			new References(schema, references, snapshot.getReferenceNames(), References.DEFAULT_CHUNK_TRANSFORMER),
			null, null, null, null, snapshot.getScope(), snapshot.dropped()
		);
	}

	/**
	 * Materializes the reference under its assigned key when the key has changed.
	 *
	 * @param reference the reference to rekey
	 * @param key the key of the stored reference
	 * @param schema the schema of the owner
	 * @return the reference under its assigned key
	 */
	@Nonnull
	static ReferenceContract withAssignedReferenceKey(
		@Nonnull ReferenceContract reference, @Nonnull ReferenceKey key, @Nonnull EntitySchemaContract schema
	) {
		if (key.internalPrimaryKey() == reference.getReferenceKey().internalPrimaryKey()) {
			return reference;
		}
		return reference instanceof Reference plain ?
			new Reference(key.internalPrimaryKey(), plain) :
			new Reference(schema, reference.getReferenceSchemaOrThrow(), key.internalPrimaryKey(), reference);
	}

	@Nonnull
	public EntityBuilder getEntityBuilderWithMutations(@Nonnull Collection<LocalMutation<?, ?>> mutations) {
		Assert.isPremiseValid(this.entityBuilder == null, "Entity builder already created!");
		if (this.entity instanceof EntityDecorator entityDecorator) {
			this.entityBuilder = new ExistingEntityBuilder(entityDecorator, mutations);
		} else if (this.entity instanceof Entity theEntity) {
			this.entityBuilder = new ExistingEntityBuilder(theEntity, mutations);
		} else if (this.entity instanceof EntityBuilder) {
			throw new GenericEvitaInternalError("Entity builder already created!");
		} else {
			throw new GenericEvitaInternalError("Unexpected entity type: " + this.entity.getClass().getName());
		}
		return this.entityBuilder;
	}

	@Nonnull
	public InternalEntityBuilder entityBuilder() {
		if (this.entityBuilder == null) {
			if (this.entity instanceof EntityDecorator entityDecorator) {
				this.entityBuilder = new ExistingEntityBuilder(entityDecorator);
			} else if (this.entity instanceof Entity theEntity) {
				this.entityBuilder = new ExistingEntityBuilder(theEntity);
			} else if (this.entity instanceof InternalEntityBuilder theBuilder) {
				this.entityBuilder = theBuilder;
			} else {
				throw new GenericEvitaInternalError("Unexpected entity type: " + this.entity.getClass().getName());
			}
		}
		return this.entityBuilder;
	}

	@Nonnull
	public Optional<EntityBuilder> entityBuilderIfPresent() {
		return ofNullable(this.entityBuilder);
	}

	/**
	 * Creates a proxy for an entity reference based on the specified parameters. The proxy will represent the entity’s
	 * reference and manage its interaction with the system. If the reference already exists, the proxy handles the
	 * existing instance; otherwise, a new reference is created and initialized.
	 *
	 * @param referenceSchema the schema of the reference to be proxied
	 * @param expectedType    the expected type of the proxy to be created, defining the contract it should implement
	 * @param reference       the reference contract instance representing the entity reference
	 * @param <T>             the type of the proxy that will be returned
	 * @return a proxy instance implementing the specified contract for the reference
	 * @throws EntityClassInvalidException if the entity class or its schema configurations are invalid or incompatible
	 */
	@Nonnull
	public <T> T getOrCreateEntityReferenceProxy(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Class<T> expectedType,
		@Nonnull ReferenceContract reference,
		@Nonnull ProxyInput proxyInput
	) throws EntityClassInvalidException {
		return getOrCreateEntityReferenceProxy(
			referenceSchema,
			expectedType,
			reference.getReferenceKey(),
			reference,
			proxyInput
		);
	}

	/**
	 * Creates a proxy for an entity reference based on the specified parameters. The proxy will represent the entity’s
	 * reference and manage its interaction with the system. If the reference already exists, the proxy handles the
	 * existing instance; otherwise, a new reference is created and initialized.
	 *
	 * @param referenceSchema the schema of the reference to be proxied
	 * @param expectedType    the expected type of the proxy to be created, defining the contract it should implement
	 * @param referenceKey    the unique key associated with the reference, including its name, primary key, and potentially
	 *                        an internal identifier
	 * @param <T>             the type of the proxy that will be returned
	 * @return a proxy instance implementing the specified contract for the reference
	 * @throws EntityClassInvalidException if the entity class or its schema configurations are invalid or incompatible
	 */
	@Nonnull
	public <T> T getOrCreateEntityReferenceProxy(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Class<T> expectedType,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ProxyInput proxyInput
	) throws EntityClassInvalidException {
		return getOrCreateEntityReferenceProxy(
			referenceSchema,
			expectedType,
			referenceKey,
			null,
			proxyInput
		);
	}

	/**
	 * Creates a proxy for an entity reference based on the specified parameters. The proxy will represent the entity’s
	 * reference and manage its interaction with the system. If the reference already exists, the proxy handles the
	 * existing instance; otherwise, a new reference is created and initialized.
	 *
	 * @param referenceSchema the schema of the reference to be proxied
	 * @param expectedType    the expected type of the proxy to be created, defining the contract it should implement
	 * @param referenceKey    the unique key associated with the reference, including its name, primary key, and potentially
	 *                        an internal identifier
	 * @param <T>             the type of the proxy that will be returned
	 * @return a proxy instance implementing the specified contract for the reference
	 * @throws EntityClassInvalidException if the entity class or its schema configurations are invalid or incompatible
	 */
	@Nonnull
	public <T> T getOrCreateEntityReferenceProxy(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Class<T> expectedType,
		@Nonnull ReferenceKey referenceKey,
		@Nullable ReferenceContract reference,
		@Nonnull ProxyInput proxyInput
	) throws EntityClassInvalidException {
		final EntityContract theEntity = entityBuilderIfPresent()
			.map(EntityContract.class::cast)
			.orElse(this.entity);
		final Optional<ReferenceContract> existingReference = reference == null ?
			theEntity.getReference(referenceKey) : Optional.of(reference);
		final ReferenceKey resolvedReferenceKey = existingReference
			.map(ReferenceContract::getReferenceKey)
			.orElseGet(() -> new ReferenceKey(referenceKey.referenceName(), referenceKey.primaryKey(), entityBuilder().getNextReferenceInternalId()));

		final ReferenceProxyCacheKey cacheKey = new ReferenceProxyCacheKey(resolvedReferenceKey);
		final Supplier<ReferenceContract> emptyReference = () -> new InitialReferenceBuilder(
			getEntitySchema(), referenceSchema, referenceSchema.getName(),
			referenceKey.primaryKey(), resolvedReferenceKey.internalPrimaryKey(),
			getAttributeTypesForReference(referenceSchema.getName())
		);
		if (expectedType.isRecord()) {
			// a record is a plain value, so each read creates it from the current state of the reference
			final ReferenceContract current = ofNullable(this.generatedProxyObjects.get(cacheKey))
				.flatMap(ProxyWithUpsertCallback::sharedReference)
				.or(() -> existingReference)
				.orElseGet(emptyReference);
			return createNewReferenceProxy(
				this.getProxyClass(), expectedType, this.entity, SealedEntityReferenceProxyState.copyReference(current),
				getAttributeTypesForReference(referenceSchema.getName())
			);
		}
		final ProxyWithUpsertCallback holder = this.generatedProxyObjects.computeIfAbsent(
			cacheKey, key -> new ProxyWithUpsertCallback()
		);
		final boolean reset = proxyInput == ProxyInput.INITIAL_REFERENCE_BUILDER;
		if (reset) {
			holder.resetReference(emptyReference.get());
		}
		final Supplier<ProxyWithUpsertCallback> instanceSupplier = () -> {
			final ReferenceContract input = holder.sharedReference()
				.or(() -> existingReference.filter(ref ->
					!(theEntity instanceof ExistingEntityBuilder existing) || existing.isPresentInBaseEntity(ref)
				))
				.orElseGet(emptyReference);
			return getOrCreateEntityReferenceProxy(
				expectedType, getAttributeTypesForReference(referenceSchema.getName()), input
			);
		};

		final T proxy = holder.proxy(expectedType, instanceSupplier);
		holder.handOutReference(proxy, reset);
		return proxy;
	}

	/**
	 * Creates a proxy for an entity reference, allowing for upserts (insert or update) when interacting with
	 * the referenced entity and its associated attributes.
	 *
	 * @param expectedType the expected type of the proxy to be created, which defines the contract the proxy should implement
	 * @param attributeTypesForReference a map of attribute names to their respective schema details for the reference
	 * @param reference the reference contract instance representing the entity reference
	 * @param <T> the type of the proxy to be created
	 * @return a {@code ProxyWithUpsertCallback} instance representing the proxy for the specified entity reference
	 */
	private <T> @Nonnull ProxyWithUpsertCallback getOrCreateEntityReferenceProxy(
		@Nonnull Class<T> expectedType,
		@Nonnull Map<String, AttributeSchemaContract> attributeTypesForReference,
		@Nonnull ReferenceContract reference
	) {
		return new ProxyWithUpsertCallback(
			ProxycianFactory.createEntityReferenceProxy(
				this.getProxyClass(), expectedType,
				this.recipes,
				this.collectedRecipes,
				this.entity,
				this::getPrimaryKey,
				this.referencedEntitySchemas,
				reference,
				attributeTypesForReference,
				getReflectionLookup(),
				this.generatedProxyObjects
			)
		);
	}

	/**
	 * Retrieves or initializes a map of attribute types for the specified reference schema.
	 * This method ensures that the attribute types are stored in a local data store
	 * associated with the given reference schema.
	 *
	 * @param referenceName the name of the reference schema
	 * @return a map where the keys are attribute names and the values are attribute schema contracts for the reference schema
	 */
	@SuppressWarnings("unchecked")
	@Nonnull
	public Map<String, AttributeSchemaContract> getAttributeTypesForReference(@Nonnull String referenceName) {
		return (Map<String, AttributeSchemaContract>)
			getOrCreateLocalDataStore()
				.computeIfAbsent(
					"__referenceAttributes_" + referenceName,
					k -> CollectionUtils.createHashMap(4)
				);
	}

	/**
	 * Merges each reference's shared builder into the entity builder after applying any separate edits.
	 *
	 * @param propagation selects the proxies of each reference
	 */
	public void propagateReferenceMutations(@Nonnull Propagation propagation) {
		final InternalEntityBuilder theEntityBuilder = entityBuilder();
		this.generatedProxyObjects
			.entrySet()
			.stream()
			.filter(it -> it.getKey() instanceof ReferenceProxyCacheKey)
			.map(Map.Entry::getValue)
			.forEach(holder -> {
				if (propagation == Propagation.DEEP) {
					holder.mergeSeparateReferenceEditors();
				}
				holder.getSealedEntityReferenceProxies(Propagation.SHALLOW)
					.flatMap(proxy -> proxy.getReferenceBuilderIfPresent().stream())
					.forEach(builder -> theEntityBuilder.addOrReplaceReferenceMutations(builder, false));
			});
	}

	/**
	 * Propagates the mutations in reference proxies to the {@link #entityBuilder()} before it is written. An entity is
	 * refused when its own last write, or the last write of one of its references, was not committed, because the
	 * changes of that write would be missing in the new one.
	 *
	 * @param propagation selects the proxies of each reference
	 * @throws EvitaInvalidUsageException when one of the writes did not commit
	 */
	public void propagateReferenceMutationsForUpsert(@Nonnull Propagation propagation) {
		if (this.writeOutcome != null) {
			this.writeOutcome.checkReusable();
		}
		// all editors are checked, also the separately opened ones that a shallow propagation leaves out
		this.generatedProxyObjects
			.entrySet()
			.stream()
			.filter(it -> it.getKey() instanceof ReferenceProxyCacheKey)
			.flatMap(it -> it.getValue().getSealedEntityReferenceProxies(Propagation.DEEP))
			.forEach(SealedEntityReferenceProxy::getReferenceBuilderForUpsert);
		propagateReferenceMutations(propagation);
	}

	@Override
	public String toString() {
		return this.entity instanceof EntityBuilder eb ?
			eb.toInstance().toString() : this.entity.toString();
	}

	/**
	 * Enum `ProxyInput` defines the mechanisms used to create or initialize a proxy for an entity reference.
	 * It determines how a reference proxy interacts with an existing reference or builds a new one.
	 */
	public enum ProxyInput {

		/**
		 * Reference proxy will be created with access to the existing reference only.
		 */
		READ_ONLY_REFERENCE,
		/**
		 * Reference proxy will be created with access to the initial reference builder, even if the reference already
		 * exists.
		 */
		INITIAL_REFERENCE_BUILDER,
		/**
		 * Reference proxy will be created with access to the existing reference builder, if the reference exists.
		 */
		EXISTING_REFERENCE_BUILDER

	}

}
