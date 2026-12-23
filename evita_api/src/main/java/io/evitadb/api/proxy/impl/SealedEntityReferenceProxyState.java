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

import io.evitadb.api.proxy.EditorWriteOutcome;
import io.evitadb.api.proxy.SealedEntityProxy;
import io.evitadb.api.proxy.SealedEntityReferenceProxy;
import io.evitadb.api.proxy.impl.ProxycianFactory.ProxyEntityCacheKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceEditor.ReferenceBuilder;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.EntityReferenceWithAssignedPrimaryKeys;
import io.evitadb.api.requestResponse.data.structure.ExistingReferenceBuilder;
import io.evitadb.api.requestResponse.data.structure.ReferenceDecorator;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceAttributeValueSerializablePredicate;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceContractSerializablePredicate;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.utils.ReflectionLookup;
import lombok.EqualsAndHashCode;
import one.edee.oss.proxycian.recipe.ProxyRecipe;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static java.util.Optional.ofNullable;

/**
 * Proxy state for proxies that wrap sealed entity reference.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
@EqualsAndHashCode(of = {"reference"}, callSuper = true)
public class SealedEntityReferenceProxyState
	extends AbstractEntityProxyState
	implements SealedEntityReferenceProxy {
	@Serial private static final long serialVersionUID = -5500682675941081034L;
	/**
	 * Supplier of the wrapped entity primary key that might be assigned later when {@link SealedEntityProxy} is persisted.
	 */
	@Nonnull private final Supplier<Integer> entityPrimaryKeySupplier;
	/** Initial reference used for proxy equality. */
	@Nonnull private final ReferenceContract reference;
	/** Editing state backing this contract. */
	@Nonnull private ReferenceEditingState editingState;
	/**
	 * Proxy class of the main entity class this reference proxy belongs to.
	 */
	@Nonnull private final Class<?> entityProxyClass;
	/**
	 * Map of attribute types for the reference shared for all references of the same type.
	 */
	@Nonnull private final Map<String, AttributeSchemaContract> attributeTypes;

	public SealedEntityReferenceProxyState(
		@Nonnull EntityContract entity,
		@Nonnull Supplier<Integer> entityPrimaryKeySupplier,
		@Nonnull Map<String, EntitySchemaContract> referencedEntitySchemas,
		@Nonnull ReferenceContract reference,
		@Nonnull Map<String, AttributeSchemaContract> attributeTypes,
		@Nonnull Class<?> entityProxyClass,
		@Nonnull Class<?> proxyClass,
		@Nonnull Map<ProxyEntityCacheKey, ProxyRecipe> recipes,
		@Nonnull Map<ProxyEntityCacheKey, ProxyRecipe> collectedRecipes,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull Map<ProxyInstanceCacheKey, ProxyWithUpsertCallback> entityInstanceCache
	) {
		super(entity, referencedEntitySchemas, proxyClass, recipes, collectedRecipes, reflectionLookup, entityInstanceCache);
		this.entityProxyClass = entityProxyClass;
		this.entityPrimaryKeySupplier = entityPrimaryKeySupplier;
		this.reference = reference;
		this.editingState = new ReferenceEditingState(reference);
		this.attributeTypes = attributeTypes;
	}

	/**
	 * Returns the editing state used by this contract.
	 *
	 * @return the editing state
	 */
	@Nonnull
	ReferenceEditingState editingState() {
		return this.editingState;
	}

	/**
	 * Binds this contract to the owner's editing state and applies any changes it made separately.
	 *
	 * @param ownerState the editing state of the owner
	 * @param reset whether the owner is replacing the reference content
	 */
	void useEditingState(@Nonnull ReferenceEditingState ownerState, boolean reset) {
		if (this.editingState != ownerState) {
			final ReferenceBuilder separate = getReferenceBuilderForUpsert().orElse(null);
			this.editingState = ownerState;
			if (!reset && separate != null && separate.hasChanges()) {
				applyReferenceChanges(separate, getReferenceBuilder());
			}
		}
	}

	/**
	 * Keeps pending edits under the key assigned by a write that omitted them.
	 *
	 * @param key the assigned key
	 */
	void rekeyReference(@Nonnull ReferenceKey key) {
		final ReferenceBuilder pending = this.editingState.builder;
		this.editingState.reference = SealedEntityProxyState.withAssignedReferenceKey(
			this.editingState.reference, key, getEntitySchema()
		);
		if (pending != null) {
			this.editingState.builder = null;
			applyReferenceChanges(pending, getReferenceBuilder());
		}
	}

	/**
	 * Applies the pending changes of one reference builder to another.
	 *
	 * @param source the builder with the pending changes
	 * @param target the builder that receives the changes
	 */
	static void applyReferenceChanges(@Nonnull ReferenceBuilder source, @Nonnull ReferenceBuilder target) {
		source.buildChangeSet().forEach(mutation -> {
			// Only the initial builder emits an insert. The target already represents that reference.
			if (mutation instanceof InsertReferenceMutation) {
				return;
			}
			// Otherwise both builders emit only attribute and group changes.
			if (mutation instanceof ReferenceAttributeMutation attribute) {
				final AttributeKey key = attribute.getAttributeMutation().getAttributeKey();
				final Serializable value = source.getAttributeValue(key).filter(AttributeValue::exists)
					.map(AttributeValue::valueOrThrowException).orElse(null);
				if (key.localized()) {
					target.setAttribute(key.attributeName(), key.localeOrThrowException(), value);
				} else {
					target.setAttribute(key.attributeName(), value);
				}
			} else if (mutation instanceof SetReferenceGroupMutation) {
				source.getGroup().ifPresent(group -> target.setGroup(group.getType(), group.getPrimaryKey()));
			} else if (mutation instanceof RemoveReferenceGroupMutation) {
				if (target.getGroup().isPresent()) {
					target.removeGroup();
				}
			} else {
				throw new EvitaInvalidUsageException("Unsupported mutation type: " + mutation.getClass().getName());
			}
		});
	}

	/**
	 * Captures a reference's values and fetched bodies independently of its builder. The copy still reports attributes
	 * that were neither fetched nor written.
	 *
	 * @param reference the reference to capture
	 * @return an immutable reference or a view of it with the fetched bodies
	 */
	@Nonnull
	public static ReferenceContract copyReference(@Nonnull ReferenceContract reference) {
		if (reference instanceof ExistingReferenceBuilder builder) {
			final ReferenceContract built = builder.build();
			if (built == builder.getBaseReference()) {
				return built;
			}
			return new ReferenceDecorator(
				built, builder.getReferencedEntity().orElse(null), builder.getGroupEntity().orElse(null),
				getAttributePredicate(builder)
			);
		}
		if (reference instanceof ReferenceBuilder builder) {
			return builder.build();
		}
		return reference;
	}

	/**
	 * Returns the predicate accepting the attributes that were fetched with the edited reference or written since.
	 *
	 * @param builder the editor of the reference
	 * @return the predicate of the known attributes
	 */
	@Nonnull
	private static ReferenceAttributeValueSerializablePredicate getAttributePredicate(
		@Nonnull ExistingReferenceBuilder builder
	) {
		if (builder.getBaseReference() instanceof ReferenceDecorator fetched) {
			return fetched.getAttributePredicate().including(
				builder.buildChangeSet()
					.filter(ReferenceAttributeMutation.class::isInstance)
					.map(it -> ((ReferenceAttributeMutation) it).getAttributeMutation().getAttributeKey())
					.toList()
			);
		}
		return ReferenceContractSerializablePredicate.DEFAULT_INSTANCE.getAllAttributePredicate();
	}

	@Nonnull
	@Override
	public EntityClassifier getEntityClassifier() {
		return new EntityReference(getType(), getPrimaryKeyOrThrowException());
	}

	/**
	 * Method returns reference schema of the wrapped sealed entity reference.
	 * @return reference schema
	 */
	@Nonnull
	public ReferenceSchemaContract getReferenceSchema() {
		return getReference().getReferenceSchemaOrThrow();
	}

	@Nonnull
	public ReferenceBuilder getReferenceBuilderWithMutations(@Nonnull Collection<LocalMutation<?, ?>> mutations) {
		if (this.editingState.builder == null && !(this.editingState.reference instanceof ReferenceBuilder)) {
			this.editingState.builder = new ExistingReferenceBuilder(
				this.editingState.reference, getEntitySchema(), mutations, this.attributeTypes
			);
		} else {
			final ReferenceBuilder builder = getReferenceBuilder();
			for (final LocalMutation<?, ?> mutation : mutations) {
				if (mutation instanceof ReferenceAttributeMutation attribute) {
					builder.mutateAttribute(attribute.getAttributeMutation());
				} else if (mutation instanceof SetReferenceGroupMutation group) {
					builder.setGroup(group.getGroupType(), group.getGroupPrimaryKey());
				} else if (mutation instanceof RemoveReferenceGroupMutation) {
					builder.removeGroup();
				} else {
					throw new EvitaInvalidUsageException("Unsupported mutation type: " + mutation.getClass().getName());
				}
			}
		}
		return this.editingState.builder;
	}

	@Override
	@Nonnull
	public ReferenceBuilder getReferenceBuilder() {
		if (this.editingState.builder == null) {
			if (this.editingState.reference instanceof ReferenceBuilder theBuilder) {
				this.editingState.builder = theBuilder;
			} else {
				this.editingState.builder = new ExistingReferenceBuilder(
					this.editingState.reference, getEntitySchema(), this.attributeTypes
				);
			}
		}
		return this.editingState.builder;
	}

	@Override
	public void notifyBuilderUpserted(
		@Nonnull EntityReferenceContract entityReference, @Nullable EditorWriteOutcome outcome
	) {
		notifyBuilderUpserted(entityReference, outcome, true);
	}

	/**
	 * Rebases the editor on the written reference.
	 *
	 * @param entityReference the written owner with any assigned keys
	 * @param outcome the outcome of the write
	 * @param standalone whether the owner still holds the editor's earlier contributions
	 */
	void notifyBuilderUpserted(
		@Nonnull EntityReferenceContract entityReference, @Nullable EditorWriteOutcome outcome, boolean standalone
	) {
		final ReferenceBuilder builder = this.editingState.builder;
		final ReferenceKey original = getReference().getReferenceKey();
		final ReferenceKey assigned = entityReference instanceof EntityReferenceWithAssignedPrimaryKeys keys ?
			keys.findReferenceKeysWithReassignedPrimaryKey(original) : null;
		if (assigned != null) {
			rekeyPendingReferenceGroup(original, assigned);
		}
		if (builder != null) {
			if (builder.hasChanges()) {
				this.editingState.writeOutcome = outcome;
			}
			final ReferenceContract reference = SealedEntityProxyState.withAssignedReferenceKey(
				copyReference(builder), assigned == null ? original : assigned, getEntitySchema()
			);
			this.editingState.reference = reference;
			if (
				standalone && original.isKnownInternalPrimaryKey() &&
					builder instanceof ExistingReferenceBuilder existing
			) {
				this.editingState.builder = existing.reopen(reference);
			} else {
				this.editingState.builder = new ExistingReferenceBuilder(
					reference, getEntitySchema(), this.attributeTypes
				);
			}
		} else if (assigned != null) {
			rekeyReference(assigned);
		}
	}

	@Nonnull
	@Override
	public Optional<ReferenceBuilder> getReferenceBuilderIfPresent() {
		return ofNullable(this.editingState.builder);
	}

	@Nonnull
	@Override
	public Optional<ReferenceBuilder> getReferenceBuilderForUpsert() {
		if (this.editingState.writeOutcome != null) {
			this.editingState.writeOutcome.checkReusable();
		}
		return getReferenceBuilderIfPresent();
	}

	@Override
	@Nonnull
	public ReferenceContract getReference() {
		return this.editingState.currentReference();
	}

	/**
	 * Returns map of attribute types for the reference shared for all references of the same type.
	 *
	 * @return map of attribute types for the reference shared for all references of the same type
	 */
	@Nonnull
	public Map<String, AttributeSchemaContract> getReferenceAttributeTypes() {
		return this.attributeTypes;
	}

	@Nonnull
	@Override
	public String getType() {
		return this.entity.getType();
	}

	@Nullable
	@Override
	public Integer getPrimaryKey() {
		return ofNullable(this.entity.getPrimaryKey())
			.orElseGet(this.entityPrimaryKeySupplier);
	}

	/**
	 * Returns proxy class of the main entity class this reference proxy belongs to.
	 * @return proxy class of the entity proxy
	 */
	@Nonnull
	public Class<?> getEntityProxyClass() {
		return this.entityProxyClass;
	}

	@Override
	public String toString() {
		return this.editingState.reference instanceof ReferenceBuilder rb ?
			rb.build().toString() : this.editingState.reference.toString();
	}
}
