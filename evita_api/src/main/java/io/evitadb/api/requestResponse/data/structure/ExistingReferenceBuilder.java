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

package io.evitadb.api.requestResponse.data.structure;

import io.evitadb.api.requestResponse.data.AttributesContract;
import io.evitadb.api.requestResponse.data.Droppable;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceEditor.ReferenceBuilder;
import io.evitadb.api.requestResponse.data.ReferencesEditor.ReferencesBuilder;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.ApplyDeltaAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.AttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.exception.EvitaInvalidUsageException;
import lombok.Getter;
import lombok.experimental.Delegate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * Builder that is used to alter existing {@link Reference}.
 *
 * The builder accumulates attribute and group mutations for an already existing reference and can
 * produce a new immutable {@link Reference} instance reflecting those changes. If no change is
 * staged, {@code build()} returns the original reference instance.
 *
 * Several editors can change the same reference. Each editor remembers the mutation instances it last handed
 * to the receiving builder. On the next hand-over it withdraws only those instances that are still pending.
 * If another editor replaced a mutation, its replacement survives until this editor explicitly writes that
 * value again. The editor records its new contribution only after the receiving builder accepts the changes.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class ExistingReferenceBuilder implements ReferenceBuilder, Serializable {
	@Serial private static final long serialVersionUID = 4611697377656713570L;
	/**
	 * Reference key of the reference being mutated.
	 */
	private final ReferenceKey referenceKey;
	/**
	 * Reference instance this builder wraps and mutates logically. Acts as the baseline state that
	 * mutations are applied against when producing the final {@link Reference} in {@code build()}.
	 */
	@Getter private final ReferenceContract baseReference;
	/**
	 * Entity schema of the owning entity. Used to resolve reference schemas and validate mutations.
	 */
	@Getter private final EntitySchemaContract entitySchema;
	/**
	 * Delegate that handles attribute mutations for this reference. Exposed via {@link AttributesContract}
	 * through Lombok {@code @Delegate} to provide attribute editing API.
	 */
	@Delegate(types = AttributesContract.class)
	private final ExistingReferenceAttributesBuilder attributesBuilder;
	/**
	 * Pending mutation changing the reference group (set/remove). When null, no group change is staged.
	 */
	private ReferenceMutation<?> referenceGroupMutation;
	/**
	 * The mutations this builder was opened with or last handed over to {@link #contributedTo}, which keeps them among
	 * its pending mutations. The next hand-over takes back those that are no longer wanted.
	 */
	@Nonnull private List<? extends LocalMutation<?, ?>> contributedMutations;
	/**
	 * The recipient is compared by identity only within the current edit. Serializing this editor must not
	 * pull in the recipient and its other references.
	 */
	@Nullable private transient ReferencesBuilder contributedTo;

	/**
	 * Creates a builder for an existing reference without any pre-applied mutations.
	 *
	 * The provided `attributeTypes` may speed up schema resolution of attributes for this
	 * reference; if empty, schemas may be created implicitly if allowed by the schema.
	 *
	 * @param baseReference  reference to wrap and mutate, must be non-null
	 * @param entitySchema   schema of the owning entity, must be non-null
	 * @param attributeTypes known attribute schemas by name for the reference, must be non-null
	 */
	public ExistingReferenceBuilder(
		@Nonnull ReferenceContract baseReference,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Map<String, AttributeSchemaContract> attributeTypes
	) {
		this(
			baseReference.getReferenceKey(),
			baseReference,
			entitySchema,
			Collections.emptyList(),
			attributeTypes
		);
	}

	/**
	 * Opens the written reference while retaining the contributions to the owner's pending changes.
	 *
	 * @param written the reference as written
	 * @return an editor of the written reference
	 */
	@Nonnull
	public ExistingReferenceBuilder reopen(@Nonnull ReferenceContract written) {
		final ExistingReferenceBuilder reopened = new ExistingReferenceBuilder(
			written, this.entitySchema, this.attributesBuilder.attributeTypes
		);
		reopened.contributedMutations = this.contributedMutations;
		reopened.contributedTo = this.contributedTo;
		return reopened;
	}

	/**
	 * Creates a builder for an existing reference without any pre-applied mutations.
	 *
	 * The provided `attributeTypes` may speed up schema resolution of attributes for this
	 * reference; if empty, schemas may be created implicitly if allowed by the schema.
	 *
	 * @param referenceKey  reference key of the reference to wrap and mutate, must be non-null
	 * @param baseReference reference to wrap and mutate, must be non-null
	 * @param entitySchema schema of the owning entity, must be non-null
	 * @param attributeTypes known attribute schemas by name for the reference, must be non-null
	 */
	public ExistingReferenceBuilder(
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceContract baseReference,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Map<String, AttributeSchemaContract> attributeTypes
	) {
		this(
			referenceKey,
			baseReference,
			entitySchema,
			Collections.emptyList(),
			attributeTypes
		);
	}

	/**
	 * Creates a builder initialized with an existing set of local mutations.
	 *
	 * Supported mutation types are:
	 * - {@link ReferenceAttributeMutation} for attribute changes on the reference
	 * - {@link SetReferenceGroupMutation} and {@link RemoveReferenceGroupMutation} for group changes
	 *
	 * Any other mutation type will cause an {@link EvitaInvalidUsageException}.
	 *
	 * @param baseReference  reference to wrap and mutate, must be non-null
	 * @param entitySchema   schema of the owning entity, must be non-null
	 * @param mutations      local mutations to apply, must be non-null
	 * @param attributeTypes known attribute schemas by name for the reference, must be non-null
	 */
	public ExistingReferenceBuilder(
		@Nonnull ReferenceContract baseReference,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Collection<? extends LocalMutation<?, ?>> mutations,
		@Nonnull Map<String, AttributeSchemaContract> attributeTypes
	) {
		this(
			baseReference.getReferenceKey(),
			baseReference,
			entitySchema,
			mutations,
			attributeTypes
		);
	}

	/**
	 * Creates a builder initialized with an existing set of local mutations.
	 *
	 * Supported mutation types are:
	 * - {@link ReferenceAttributeMutation} for attribute changes on the reference
	 * - {@link SetReferenceGroupMutation} and {@link RemoveReferenceGroupMutation} for group changes
	 *
	 * Any other mutation type will cause an {@link EvitaInvalidUsageException}.
	 *
	 * @param referenceKey  reference key of the reference to wrap and mutate, must be non-null
	 * @param baseReference  reference to wrap and mutate, must be non-null
	 * @param entitySchema   schema of the owning entity, must be non-null
	 * @param mutations      local mutations to apply, must be non-null
	 * @param attributeTypes known attribute schemas by name for the reference, must be non-null
	 */
	public ExistingReferenceBuilder(
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceContract baseReference,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Collection<? extends LocalMutation<?, ?>> mutations,
		@Nonnull Map<String, AttributeSchemaContract> attributeTypes
	) {
		this.referenceKey = referenceKey;
		this.baseReference = baseReference;
		this.entitySchema = entitySchema;
		this.contributedMutations = List.copyOf(mutations);
		final List<AttributeMutation> attributeMutations = new ArrayList<>(mutations.size());
		for (LocalMutation<?, ?> mutation : mutations) {
			if (mutation instanceof ReferenceAttributeMutation ram) {
				attributeMutations.add(ram.getAttributeMutation());
			} else if (mutation instanceof SetReferenceGroupMutation referenceMutation) {
				this.referenceGroupMutation = referenceMutation;
			} else if (mutation instanceof RemoveReferenceGroupMutation referenceMutation) {
				this.referenceGroupMutation = referenceMutation;
			} else {
				throw new EvitaInvalidUsageException("Unsupported mutation type: " + mutation.getClass().getName());
			}
		}
		this.attributesBuilder = new ExistingReferenceAttributesBuilder(
			entitySchema,
			baseReference.getReferenceSchema().orElseGet(
				() -> ReferencesBuilder.createImplicitSchema(
					entitySchema,
					baseReference.getReferenceName(),
					baseReference.getReferencedEntityType(),
					baseReference.getReferenceCardinality(),
					baseReference.getGroup().orElse(null)
				)
			),
			baseReference.getAttributeValues(),
			attributeTypes,
			attributeMutations
		);
	}

	@Override
	public boolean dropped() {
		return this.baseReference.dropped();
	}

	@Override
	public int version() {
		return this.baseReference.version();
	}

	@Nonnull
	@Override
	public ReferenceKey getReferenceKey() {
		return this.referenceKey;
	}

	@Nonnull
	@Override
	public Optional<SealedEntity> getReferencedEntity() {
		return this.baseReference.getReferencedEntity();
	}

	@Nonnull
	@Override
	public String getReferencedEntityType() {
		return this.baseReference.getReferencedEntityType();
	}

	@Nonnull
	@Override
	public Cardinality getReferenceCardinality() {
		return this.baseReference.getReferenceCardinality();
	}

	@Nonnull
	@Override
	public Optional<GroupEntityReference> getGroup() {
		final Optional<GroupEntityReference> group = this.baseReference.getGroup()
			.map(it -> ofNullable(this.referenceGroupMutation).map(
				fgm -> fgm.mutateLocal(this.entitySchema, this.baseReference).getGroup()).orElseGet(() -> of(it)))
			.orElseGet(() -> ofNullable(this.referenceGroupMutation).flatMap(
				fgm -> fgm.mutateLocal(this.entitySchema, this.baseReference).getGroup()));
		return group.filter(GroupEntityReference::exists);
	}

	@Nonnull
	@Override
	public Optional<SealedEntity> getGroupEntity() {
		return Objects.equals(
			getGroup().map(GroupEntityReference::getPrimaryKey).orElse(null),
			this.baseReference.getGroup().map(GroupEntityReference::getPrimaryKey).orElse(null)
		)
			? this.baseReference.getGroupEntity() : empty();
	}

	@Nonnull
	@Override
	public Optional<ReferenceSchemaContract> getReferenceSchema() {
		return this.entitySchema.getReference(this.baseReference.getReferenceName());
	}

	@Nonnull
	@Override
	public ReferenceSchemaContract getReferenceSchemaOrThrow() {
		return this.entitySchema.getReference(this.baseReference.getReferenceName())
			.orElseThrow(() -> new EvitaInvalidUsageException("Reference schema is not available!"));
	}

	@Nonnull
	@Override
	public ReferenceBuilder setGroup(int primaryKey) {
		this.referenceGroupMutation = new SetReferenceGroupMutation(
			this.getReferenceKey(),
			null, primaryKey
		);
		return this;
	}

	@Nonnull
	@Override
	public ReferenceBuilder setGroup(@Nullable String referencedEntity, int primaryKey) {
		this.referenceGroupMutation = new SetReferenceGroupMutation(
			this.getReferenceKey(),
			referencedEntity, primaryKey
		);
		return this;
	}

	@Nonnull
	@Override
	public ReferenceBuilder removeGroup() {
		if (
			this.referenceGroupMutation instanceof SetReferenceGroupMutation &&
				this.baseReference.getGroup().filter(GroupEntityReference::exists).isEmpty()
		) {
			// the group was assigned only in this edit, so there is nothing to remove from the base reference
			this.referenceGroupMutation = null;
		} else {
			this.referenceGroupMutation = new RemoveReferenceGroupMutation(
				this.getReferenceKey()
			);
		}
		return this;
	}

	@Nonnull
	@Override
	public ReferenceBuilder removeAttribute(@Nonnull String attributeName) {
		this.attributesBuilder.removeAttribute(attributeName);
		return this;
	}

	@Nonnull
	@Override
	public <T extends Serializable> ReferenceBuilder setAttribute(
		@Nonnull String attributeName, @Nullable T attributeValue) {
		this.attributesBuilder.setAttribute(attributeName, attributeValue);
		return this;
	}

	@Nonnull
	@Override
	public <T extends Serializable> ReferenceBuilder setAttribute(
		@Nonnull String attributeName, @Nullable T[] attributeValue) {
		this.attributesBuilder.setAttribute(attributeName, attributeValue);
		return this;
	}

	@Nonnull
	@Override
	public ReferenceBuilder removeAttribute(@Nonnull String attributeName, @Nonnull Locale locale) {
		this.attributesBuilder.removeAttribute(attributeName, locale);
		return this;
	}

	@Nonnull
	@Override
	public <T extends Serializable> ReferenceBuilder setAttribute(
		@Nonnull String attributeName, @Nonnull Locale locale, @Nullable T attributeValue) {
		this.attributesBuilder.setAttribute(attributeName, locale, attributeValue);
		return this;
	}

	@Nonnull
	@Override
	public <T extends Serializable> ReferenceBuilder setAttribute(
		@Nonnull String attributeName, @Nonnull Locale locale, @Nullable T[] attributeValue) {
		this.attributesBuilder.setAttribute(attributeName, locale, attributeValue);
		return this;
	}

	@Nonnull
	@Override
	public ReferenceBuilder mutateAttribute(@Nonnull AttributeMutation mutation) {
		this.attributesBuilder.mutateAttribute(mutation);
		return this;
	}

	/**
	 * Takes the previous contribution of this builder out of the pending mutations of its reference and returns
	 * the mutations that shall join them instead. The contribution is recognized by identity: when another edit of the
	 * same reference has replaced a contributed mutation, it stays replaced until this builder writes the value again.
	 * A value that this builder has set back to the one it was opened with is written again, unless it is the stored
	 * one. The earlier edit that made it has already been replaced by the contribution.
	 *
	 * The hand-over has no effect on this builder until {@link #completeHandOver(HandOver, ReferencesBuilder)}.
	 *
	 * @param pendingMutations the pending mutations of the reference, the previous contribution is removed from them
	 * @param storedReference the reference in its stored state, or `null` when it is not stored yet
	 * @param recipient the builder that owns the pending mutations
	 * @return the prepared hand-over
	 */
	@Nonnull
	HandOver prepareHandOver(
		@Nonnull List<ReferenceMutation<?>> pendingMutations,
		@Nullable ReferenceContract storedReference,
		@Nonnull ReferencesBuilder recipient
	) {
		final Map<LocalMutation<?, ?>, LocalMutation<?, ?>> replacedContributions = new IdentityHashMap<>();
		final List<LocalMutation<?, ?>> takenBack = new ArrayList<>(this.contributedMutations.size());
		for (final LocalMutation<?, ?> contributed : this.contributedMutations) {
			if (removeSameInstance(pendingMutations, contributed)) {
				takenBack.add(contributed);
			} else if (this.contributedTo == recipient) {
				replacedContributions.put(getWrittenMutation(contributed), contributed);
			}
		}
		final boolean addedReference = ExistingReferencesBuilder.insertsReference(pendingMutations);
		final List<ReferenceMutation<?>> newMutations = new ArrayList<>();
		final List<LocalMutation<?, ?>> contribution = new ArrayList<>();
		for (final ReferenceMutation<?> mutation : buildChangeSet().toList()) {
			final LocalMutation<?, ?> replaced = replacedContributions.get(getWrittenMutation(mutation));
			takenBack.removeIf(it -> writesSameValue(it, mutation));
			if (replaced == null) {
				final ReferenceMutation<?> newMutation =
					resolveDelta(mutation, addedReference, pendingMutations);
				newMutations.add(newMutation);
				contribution.add(newMutation);
			} else {
				contribution.add(replaced);
			}
		}
		for (final LocalMutation<?, ?> withdrawn : takenBack) {
			final ReferenceMutation<?> restoring = createRestoringMutation(withdrawn, storedReference);
			if (restoring != null) {
				newMutations.add(restoring);
				contribution.add(restoring);
			}
		}
		return new HandOver(newMutations, contribution);
	}

	/**
	 * Creates the mutation that brings back the value this builder was opened with after its own change was withdrawn.
	 *
	 * @param withdrawn the mutation this builder has taken back without a replacement
	 * @param storedReference the reference in its stored state, or `null` when it is not stored yet
	 * @return the mutation, or `null` when the value is the stored one
	 */
	@Nullable
	private ReferenceMutation<?> createRestoringMutation(
		@Nonnull LocalMutation<?, ?> withdrawn,
		@Nullable ReferenceContract storedReference
	) {
		if (storedReference == this.baseReference) {
			return null;
		}
		if (withdrawn instanceof ReferenceAttributeMutation attributeMutation) {
			final AttributeKey attributeKey = attributeMutation.getAttributeMutation().getAttributeKey();
			final Serializable openedValue = this.attributesBuilder.baseAttributes
				.getAttributeValueWithoutSchemaCheck(attributeKey)
				.filter(Droppable::exists).map(AttributeValue::value).orElse(null);
			Serializable storedValue = null;
			if (storedReference != null) {
				for (final AttributeValue attributeValue : storedReference.getAttributeValues()) {
					if (attributeValue.exists() && attributeValue.key().equals(attributeKey)) {
						storedValue = attributeValue.value();
					}
				}
			}
			if (openedValue == null) {
				return storedValue == null ?
					null : new ReferenceAttributeMutation(getReferenceKey(), new RemoveAttributeMutation(attributeKey));
			}
			return storedValue != null && !EvitaDataTypes.storedValueDiffers(storedValue, openedValue) ?
				null :
				new ReferenceAttributeMutation(
					getReferenceKey(), new UpsertAttributeMutation(attributeKey, openedValue)
				);
		}
		final boolean openedGroup = this.baseReference.getGroup().filter(Droppable::exists).isPresent();
		final boolean storedGroup = storedReference != null &&
			storedReference.getGroup().filter(Droppable::exists).isPresent();
		return storedGroup && !openedGroup ? new RemoveReferenceGroupMutation(getReferenceKey()) : null;
	}

	/**
	 * Checks whether two mutations change the same attribute, or both change the group.
	 *
	 * @param first the first mutation
	 * @param second the second mutation
	 * @return whether the later one of them replaces the other
	 */
	private static boolean writesSameValue(@Nonnull LocalMutation<?, ?> first, @Nonnull LocalMutation<?, ?> second) {
		if (first instanceof ReferenceAttributeMutation firstAttribute) {
			return second instanceof ReferenceAttributeMutation secondAttribute &&
				firstAttribute.getAttributeMutation().getAttributeKey()
					.equals(secondAttribute.getAttributeMutation().getAttributeKey());
		}
		return isGroupMutation(first) && isGroupMutation(second);
	}

	/**
	 * Checks whether a mutation changes the group of a reference.
	 *
	 * @param mutation the mutation to check
	 * @return whether it sets or removes the group
	 */
	private static boolean isGroupMutation(@Nonnull LocalMutation<?, ?> mutation) {
		return mutation instanceof SetReferenceGroupMutation || mutation instanceof RemoveReferenceGroupMutation;
	}

	/**
	 * Remembers the contribution after the recipient has accepted it.
	 *
	 * @param handOver the accepted hand-over
	 * @param recipient the builder that owns the pending mutations
	 */
	void completeHandOver(@Nonnull HandOver handOver, @Nonnull ReferencesBuilder recipient) {
		this.contributedMutations = handOver.contribution();
		this.contributedTo = recipient;
	}

	/**
	 * Keeps a delta relative to the stored value unless the reference is new or the attribute already has a
	 * pending change. In those cases the stored value cannot serve as the base for the delta.
	 *
	 * @param mutation the mutation of this builder
	 * @param addedReference whether this edit inserts the reference
	 * @param pendingMutations changes still pending after the previous contribution was withdrawn
	 * @return the same mutation, or an upsert of the resulting value for a delta
	 */
	@Nonnull
	private ReferenceMutation<?> resolveDelta(
		@Nonnull ReferenceMutation<?> mutation,
		boolean addedReference,
		@Nonnull List<ReferenceMutation<?>> pendingMutations
	) {
		if (mutation instanceof ReferenceAttributeMutation attributeMutation &&
			attributeMutation.getAttributeMutation() instanceof ApplyDeltaAttributeMutation<?> delta) {
			if (!addedReference) {
				boolean pendingValue = false;
				for (final ReferenceMutation<?> pending : pendingMutations) {
					if (writesSameValue(pending, mutation)) {
						pendingValue = true;
						break;
					}
				}
				if (!pendingValue) {
					return mutation;
				}
			}
			final AttributeKey attributeKey = delta.getAttributeKey();
			return new ReferenceAttributeMutation(
				getReferenceKey(),
				new UpsertAttributeMutation(
					attributeKey,
					this.attributesBuilder.getAttributeValue(attributeKey).orElseThrow().valueOrThrowException()
				)
			);
		}
		return mutation;
	}

	/**
	 * Returns the part of a mutation that stays the same instance over several change sets of this builder.
	 *
	 * @param mutation the mutation from a change set
	 * @return the attribute mutation, or the mutation itself when it changes the group
	 */
	@Nonnull
	private static LocalMutation<?, ?> getWrittenMutation(@Nonnull LocalMutation<?, ?> mutation) {
		return mutation instanceof ReferenceAttributeMutation attributeMutation ?
			attributeMutation.getAttributeMutation() : mutation;
	}

	/**
	 * Removes exactly the given instance from the list. Mutations of two editors may be equal.
	 *
	 * @param mutations the list to change
	 * @param mutation the instance to remove
	 * @return whether the list contained the instance
	 */
	private static boolean removeSameInstance(
		@Nonnull List<ReferenceMutation<?>> mutations,
		@Nonnull LocalMutation<?, ?> mutation
	) {
		for (int i = 0; i < mutations.size(); i++) {
			if (mutations.get(i) == mutation) {
				mutations.remove(i);
				return true;
			}
		}
		return false;
	}

	@Nonnull
	@Override
	public Stream<? extends ReferenceMutation<?>> buildChangeSet() {
		final AtomicReference<ReferenceContract> builtReference = new AtomicReference<>(this.baseReference);
		return Stream.concat(
				this.referenceGroupMutation == null ?
					Stream.empty() :
					Stream.of(this.referenceGroupMutation)
						.filter(it -> {
							final ReferenceContract existingValue = builtReference.get();
							final ReferenceContract newReference = this.referenceGroupMutation.mutateLocal(
								this.entitySchema, existingValue);
							builtReference.set(newReference);
							return existingValue == null || newReference.version() > existingValue.version();
						}),
				this.attributesBuilder
					.buildChangeSet()
					.map(it ->
						     new ReferenceAttributeMutation(
							     this.getReferenceKey(),
							     it
						     )
					)
			)
			.filter(Objects::nonNull);
	}

	@Override
	public boolean hasChanges() {
		return this.referenceGroupMutation != null || this.attributesBuilder.isThereAnyChangeInMutations();
	}

	@Nonnull
	@Override
	public ReferenceContract build() {
		final Optional<GroupEntityReference> newGroup = getGroup();
		final Attributes<AttributeSchemaContract> newAttributes = this.attributesBuilder.build();
		final boolean groupDiffers = this.baseReference.getGroup()
			.map(it -> it.differsFrom(newGroup.orElse(null)))
			.orElseGet(newGroup::isPresent);

		if (groupDiffers || this.attributesBuilder.isThereAnyChangeInMutations()) {
			return new Reference(
				this.baseReference.getReferenceSchemaOrThrow(),
				version() + 1,
				getReferenceKey(),
				newGroup.orElse(null),
				newAttributes,
				false
			);
		} else {
			return this.baseReference;
		}
	}

	/**
	 * Mutations prepared for the builder of the entity.
	 *
	 * @param newMutations the mutations to add to the pending ones
	 * @param contribution the mutations of this builder to look for at the next hand-over, including those that
	 *                     another edit has replaced
	 */
	record HandOver(
		@Nonnull List<ReferenceMutation<?>> newMutations,
		@Nonnull List<LocalMutation<?, ?>> contribution
	) {
	}

}
