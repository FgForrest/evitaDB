/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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


import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException;
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException.Operation;
import io.evitadb.api.exception.ReferenceCardinalityViolatedException;
import io.evitadb.api.exception.ReferenceNotFoundException;
import io.evitadb.api.exception.ReferenceNotKnownException;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.Droppable;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract.GroupEntityReference;
import io.evitadb.api.requestResponse.data.ReferenceEditMode;
import io.evitadb.api.requestResponse.data.ReferenceEditor.ReferenceBuilder;
import io.evitadb.api.requestResponse.data.ReferencesEditor.ReferencesBuilder;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.attribute.AttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.structure.ExistingReferenceBuilder.HandOver;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceAttributeValueSerializablePredicate;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceContractSerializablePredicate;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.RepresentativeAttributeDefinition;
import io.evitadb.dataType.DataChunk;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.PlainChunk;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.util.*;
import java.util.Map.Entry;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.requestResponse.data.structure.InitialReferencesBuilder.assertReferenceSchemaCompatibility;
import static io.evitadb.api.requestResponse.data.structure.InitialReferencesBuilder.canWidenCardinality;
import static io.evitadb.api.requestResponse.data.structure.InitialReferencesBuilder.hasReferenceUpperLimit;
import static io.evitadb.api.requestResponse.data.structure.InitialReferencesBuilder.resolveInsertCardinality;
import static java.util.Optional.empty;
import static java.util.Optional.ofNullable;

/**
 * Builder that is used to alter existing {@link References}. References is immutable object so there is need for
 * another object that would simplify the process of updating its contents. This is why the builder class exists.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
public class ExistingReferencesBuilder implements ReferencesBuilder {
	@Serial private static final long serialVersionUID = -3943068011659070539L;
	/**
	 * Entity schema if available.
	 */
	private final EntitySchemaContract entitySchema;
	/**
	 * Initial set of references that is going to be modified by this builder.
	 */
	private final References baseReferences;
	/**
	 * This predicate filters out references that were not fetched in query.
	 */
	@Getter private final ReferenceContractSerializablePredicate referencePredicate;
	/**
	 * Function, that allows accessing rich form of references from an {@link EntityDecorator} if available.
	 */
	private final Function<ReferenceKey, Optional<ReferenceContract>> richReferenceFetcher;
	/**
	 * Helper associated object tracking duplicates.
	 */
	@Nullable private Map<String, BuilderReferenceBundle> referenceBundles;
	/**
	 * Collected reference mutations grouped by business {@link ReferenceKey} and disambiguated
	 * by internal primary key. The outer key never contains the internal primary key.
	 */
	@Nullable private Map<ReferenceKey, Map<Integer, List<ReferenceMutation<?>>>> referenceMutations;
	/**
	 * Contains reference schemas resolved locally for names missing from the entity schema.
	 */
	@Nullable private Map<String, ReferenceSchemaContract> localReferenceSchemas;
	/**
	 * Contains memoized result of {@link #getReferences()} to avoid multiple evaluations of the same
	 * potentially expensive operation.
	 */
	@Nullable private Collection<ReferenceContract> memoizedReferences;
	/**
	 * Tracks internal primary keys of references removed during this build session to allow
	 * proper merging semantics when a previously removed reference is upserted again.
	 */
	private Set<FullyComparableReferenceKey> removedReferences;
	/**
	 * Internal sequence that is used to generate unique negative reference ids for references that
	 * don't have it assigned yet.
	 */
	private int lastLocallyAssignedReferenceId = 0;

	/**
	 * This method upserts a new mutation into an existing list of reference mutations.
	 * The logic ensures that the new mutation either replaces or coexists with compatible
	 * mutations based on specific rules. If necessary, certain mutations in the existing
	 * list are removed to maintain coherence with the new mutation.
	 *
	 * @param existingChangeSet A list of {@link ReferenceMutation} objects representing
	 *                          the current state of mutations. This list may be modified
	 *                          by the method, with elements added, replaced, or removed
	 *                          based on the logic provided.
	 * @param newMutation       A {@link ReferenceMutation} object representing the new mutation
	 *                          to be added to the existing change set. The new mutation
	 *                          is evaluated relative to the existing list to determine
	 *                          if it should replace or coexist with other mutations.
	 */
	private static void upsertModification(
		@Nonnull List<ReferenceMutation<?>> existingChangeSet,
		@Nonnull ReferenceMutation<?> newMutation
	) {
		boolean addNewMutation = true;
		// a stored row removed and inserted again needs both mutations
		final boolean insertedRow = insertsReference(existingChangeSet);
		final Iterator<ReferenceMutation<?>> it = existingChangeSet.iterator();
		while (it.hasNext()) {
			final ReferenceMutation<?> existingMutation = it.next();
			if (existingMutation instanceof InsertReferenceMutation) {
				Assert.isPremiseValid(
					!(newMutation instanceof RemoveReferenceMutation),
					"Unexpected new mutation!"
				);
			} else if (existingMutation instanceof SetReferenceGroupMutation) {
				if (newMutation instanceof SetReferenceGroupMutation) {
					it.remove();
				} else if (newMutation instanceof RemoveReferenceGroupMutation) {
					it.remove();
					addNewMutation = false;
				}
			} else if (existingMutation instanceof RemoveReferenceGroupMutation) {
				if (newMutation instanceof SetReferenceGroupMutation || newMutation instanceof RemoveReferenceGroupMutation) {
					it.remove();
				}
			} else if (existingMutation instanceof ReferenceAttributeMutation existingRam) {
				if (newMutation instanceof ReferenceAttributeMutation newRam) {
					final AttributeKey existingKey = existingRam.getAttributeMutation().getAttributeKey();
					final AttributeKey newKey = newRam.getAttributeMutation().getAttributeKey();
					if (existingKey.equals(newKey)) {
						it.remove();
					}
				}
			} else if (existingMutation instanceof RemoveReferenceMutation) {
				if (!insertedRow) {
					it.remove();
				}
			} else {
				throw new GenericEvitaInternalError("Unexpected mutation type: " + existingMutation.getClass());
			}
		}
		// when we are reinserting or removing the reference - all previous mutations are irrelevant
		if (newMutation instanceof InsertReferenceMutation || newMutation instanceof RemoveReferenceMutation) {
			existingChangeSet.clear();
		}
		if (addNewMutation) {
			existingChangeSet.add(newMutation);
		}
	}

	/**
	 * Merges the configurator-produced mutations (`changeSet`) with the projected working
	 * state of the reference, emitting only the minimal set of mutations needed to bring
	 * the working layer from its current effective state to the desired state.
	 *
	 * The effective working state is `refInBase` overlaid with `priorMutations` — i.e.
	 * any already-queued mutations from earlier in-session setReference calls. Comparing
	 * the configurator's intent against this projection (rather than against the frozen
	 * `refInBase` snapshot alone) is required for two correctness properties:
	 *
	 * 1. **Filter only genuinely redundant upserts.** If an earlier in-session call
	 *    removed an attribute, `refInBase` still reports the pre-transaction value; a
	 *    naive filter against `refInBase` would drop the re-add and leave working-layer
	 *    indexes stuck on the prior remove. A value that is effective only thanks to
	 *    a prior mutation is not redundant either, because the result replaces the queue.
	 *
	 * 2. **Emit removes for all attributes omitted by the current call.** RESET-mode
	 *    semantics say the configurator describes the complete attribute set. That covers
	 *    the attributes of `refInBase`, also those a prior call has already removed, and
	 *    the attributes a prior call has added.
	 *
	 * @param changeSet       the new builder's mutations (post-`upsertModification`),
	 *                        which describe the desired complete state in RESET mode
	 * @param priorMutations  snapshot of the queue *before* the new builder's mutations
	 *                        were merged in; used to project effective working state
	 * @param refInBase       the base reference state (frozen at builder construction)
	 * @param referenceKey    the key that identifies the reference being mutated
	 * @param referenceSchema the schema (for default-value handling on attribute removal)
	 * @return minimal merged list of mutations producing the desired working-layer state
	 */
	@Nonnull
	static List<ReferenceMutation<?>> collectMergedReferenceMutations(
		@Nonnull List<ReferenceMutation<?>> changeSet,
		@Nonnull List<ReferenceMutation<?>> priorMutations,
		@Nonnull ReferenceContract refInBase,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		// Merge required: we need to restore removals for group/attributes that weren't upserted after previous removal
		boolean groupUpserted = false;
		Set<AttributeKey> attributesUpsertedOrRemoved = null;

		// Scan changeSet once to gather upsert info
		for (final ReferenceMutation<?> rm : changeSet) {
			if (rm instanceof SetReferenceGroupMutation) {
				groupUpserted = true;
			} else if (rm instanceof ReferenceAttributeMutation ram) {
				final AttributeMutation am = ram.getAttributeMutation();
				if (am instanceof UpsertAttributeMutation || am instanceof RemoveAttributeMutation) {
					if (attributesUpsertedOrRemoved == null) {
						attributesUpsertedOrRemoved = new HashSet<>(8);
					}
					attributesUpsertedOrRemoved.add(am.getAttributeKey());
				}
			}
		}

		final Set<AttributeKey> finalAttributesUpsertedOrRemoved =
			attributesUpsertedOrRemoved != null ? attributesUpsertedOrRemoved : Collections.emptySet();

		// Build the projection map ONLY when there are prior in-session mutations on this
		// reference. With an empty queue, `refInBase` IS the effective working state and is
		// consulted directly below — no HashMap allocation, no per-upsert linear rescan.
		final Map<AttributeKey, Serializable> projectedState = priorMutations.isEmpty()
			? null
			: projectEffectiveState(refInBase, priorMutations);

		// Build merged mutation list with minimal allocations
		// Heuristic capacity: original + possible removals
		final List<ReferenceMutation<?>> merged = new ArrayList<>(changeSet.size() + 8);

		// If group was NOT upserted, add removal of previous group (if any)
		if (!groupUpserted) {
			final Optional<? extends Droppable> groupOpt = refInBase.getGroup();
			if (groupOpt.isPresent()) {
				final Droppable group = groupOpt.get();
				if (group.exists()) {
					merged.add(new RemoveReferenceGroupMutation(referenceKey));
				}
			}
		}

		// For attributes that are stored but not re-asserted by this RESET's configurator, emit a removal
		// (or an upsert-to-default if the schema has one). A removal queued by a prior mutation is queued
		// again, because the result replaces the queue.
		final Set<AttributeKey> storedAttributes = projectedState == null ?
			null : CollectionUtils.createHashSet(projectedState.size());
		for (final AttributeValue av : refInBase.getAttributeValues()) {
			if (av.exists()) {
				if (!finalAttributesUpsertedOrRemoved.contains(av.key())) {
					appendRemoveOrDefault(merged, referenceKey, referenceSchema, av.key());
				}
				if (storedAttributes != null) {
					storedAttributes.add(av.key());
				}
			}
		}
		// Attributes that only a prior mutation has added must disappear as well.
		if (storedAttributes != null) {
			for (final AttributeKey key : projectedState.keySet()) {
				if (!storedAttributes.contains(key) && !finalAttributesUpsertedOrRemoved.contains(key)) {
					appendRemoveOrDefault(merged, referenceKey, referenceSchema, key);
				}
			}
		}

		// Append filtered original changeSet (skip redundant ops)
		for (final ReferenceMutation<?> rm : changeSet) {
			// Skip InsertReferenceMutation - the reference existed before the removal
			if (rm instanceof InsertReferenceMutation) {
				continue;
			}

			// Skip redundant SetReferenceGroupMutation if group remains the same
			if (rm instanceof SetReferenceGroupMutation srgm) {
				boolean sameAsBefore = false;
				final Optional<GroupEntityReference> groupOpt = refInBase.getGroup();
				if (groupOpt.isPresent()) {
					final GroupEntityReference group = groupOpt.get();
					final Integer existingPk = group.getPrimaryKey();
					final Integer newPk = srgm.getGroupPrimaryKey();
					sameAsBefore = Objects.equals(existingPk, newPk);
				}
				if (sameAsBefore) {
					continue;
				}
			}

			// Skip an attribute upsert only when the very same value is stored in `refInBase` and no prior
			// mutation has changed it. The result replaces the queue, so a value that is effective
			// only thanks to a prior mutation has to be queued again.
			if (rm instanceof ReferenceAttributeMutation ram
				&& ram.getAttributeMutation() instanceof UpsertAttributeMutation upsert) {
				final AttributeKey aKey = upsert.getAttributeKey();
				// Schema check preserves the original behaviour: only filter against a
				// known-schema attribute (avoid comparing locally-implicit attribute types).
				if (refInBase.getAttributeSchema(aKey.attributeName()).isPresent()) {
					final Serializable newValue = upsert.getAttributeValue();
					final AttributeValue stored = refInBase.getAttributeValue(aKey).orElse(null);
					if (
						stored != null && stored.exists() &&
							!EvitaDataTypes.storedValueDiffers(stored.value(), newValue)
					) {
						// O(1) lookup against the prebuilt projection (null = removed by a prior mutation).
						final Serializable effective =
							projectedState == null ? stored.value() : projectedState.get(aKey);
						if (effective != null && !EvitaDataTypes.storedValueDiffers(effective, newValue)) {
							continue;
						}
					}
				}
			}

			merged.add(rm);
		}
		return merged;
	}

	/**
	 * Emits the trailing-mutation for an attribute that was effective on the reference but
	 * not re-asserted by the current RESET configurator. If the schema defines a default
	 * value, falls back to upserting that default; otherwise emits an outright remove.
	 */
	private static void appendRemoveOrDefault(
		@Nonnull List<ReferenceMutation<?>> merged,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AttributeKey attributeKey
	) {
		final Serializable defaultValue = referenceSchema
			.getAttribute(attributeKey.attributeName())
			.map(AttributeSchemaContract::getDefaultValue)
			.orElse(null);
		if (defaultValue == null) {
			merged.add(
				new ReferenceAttributeMutation(referenceKey, new RemoveAttributeMutation(attributeKey))
			);
		} else {
			merged.add(
				new ReferenceAttributeMutation(
					referenceKey,
					new UpsertAttributeMutation(attributeKey, defaultValue)
				)
			);
		}
	}

	/**
	 * Projects the effective working state of the reference — `refInBase` overlaid with all
	 * already-queued mutations from earlier in-session calls — into a single map. Returned
	 * map contains only currently-present attributes (`UpsertAttributeMutation` puts, base
	 * values seed, `RemoveAttributeMutation` evicts), so iterating its key set yields the
	 * effective key set and `get(key)` yields the effective value (or `null` if absent).
	 *
	 * Linear walk in mutation order — the latest matching op on this `(refKey, attrKey)` wins.
	 * Called only when `priorMutations` is non-empty; the empty case is handled inline by the
	 * caller against `refInBase` directly to avoid any intermediate allocation.
	 */
	@Nonnull
	private static Map<AttributeKey, Serializable> projectEffectiveState(
		@Nonnull ReferenceContract refInBase,
		@Nonnull List<ReferenceMutation<?>> priorMutations
	) {
		final Collection<AttributeValue> baseAttrs = refInBase.getAttributeValues();
		final Map<AttributeKey, Serializable> state = CollectionUtils.createHashMap(
			baseAttrs.size() + priorMutations.size()
		);
		for (final AttributeValue av : baseAttrs) {
			if (av.exists()) {
				state.put(av.key(), av.value());
			}
		}
		for (final ReferenceMutation<?> rm : priorMutations) {
			if (rm instanceof ReferenceAttributeMutation ram) {
				final AttributeMutation am = ram.getAttributeMutation();
				if (am instanceof UpsertAttributeMutation upsert) {
					state.put(upsert.getAttributeKey(), upsert.getAttributeValue());
				} else if (am instanceof RemoveAttributeMutation) {
					state.remove(am.getAttributeKey());
				}
			}
		}
		return state;
	}

	@Nonnull
	@Override
	public EntitySchemaContract getSchema() {
		return this.entitySchema;
	}

	ExistingReferencesBuilder(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull References baseReferences,
		@Nonnull ReferenceContractSerializablePredicate referencePredicate,
		@Nonnull Function<ReferenceKey, Optional<ReferenceContract>> richReferenceFetcher
	) {
		this.entitySchema = entitySchema;
		this.baseReferences = baseReferences;
		this.referencePredicate = referencePredicate;
		this.richReferenceFetcher = richReferenceFetcher;
		this.referenceBundles = null;
	}

	@Override
	public boolean referencesAvailable() {
		return this.baseReferences.referencesAvailable();
	}

	@Override
	public boolean referencesAvailable(@Nonnull String referenceName) {
		return this.baseReferences.referencesAvailable(referenceName);
	}

	@Nonnull
	@Override
	public Collection<ReferenceContract> getReferences() {
		if (this.memoizedReferences == null) {
			if (!referencesAvailable()) {
				throw ContextMissingException.referenceContextMissing();
			}

			final Collection<ReferenceContract> references = this.baseReferences.getReferences();
			final List<ReferenceContract> result = new ArrayList<>(
				Math.max(16, references.size()));

			for (ReferenceContract baseRef : references) {
				if (!baseRef.exists()) {
					continue;
				}

				ReferenceContract toAdd = baseRef;

				// mutations by internal PK for the business-key (name + PK) of this reference
				final Map<Integer, List<ReferenceMutation<?>>> byIpk = ofNullable(this.referenceMutations)
					.map(it -> it.get(baseRef.getReferenceKey()))
					.orElseGet(Map::of);

				// get all mutations affecting this concrete reference (same as original getReferenceMutationsByReferenceKey call)
				final List<ReferenceMutation<?>> mutations = getReferenceMutationsByReferenceKey(
					baseRef.getReferenceKey(), byIpk, Operation.READ
				);
				if (!mutations.isEmpty()) {
					final ReferenceContract mutated = evaluateReferenceMutations(baseRef, mutations);
					if (mutated != null && mutated.differsFrom(baseRef)) {
						toAdd = mutated;
					}
				}

				if (this.referencePredicate.test(toAdd)) {
					result.add(
						retainRichDataIfPossible(toAdd)
					);
				}
			}

			// Handle references that exist only in queued mutations (i.e., not present on base entity)
			if (this.referenceMutations != null) {
				for (Map.Entry<ReferenceKey, Map<Integer, List<ReferenceMutation<?>>>> entry : this.referenceMutations.entrySet()) {
					final ReferenceKey refKey = entry.getKey(); // business key (name + PK), internal PK is always 0
					final Map<Integer, List<ReferenceMutation<?>>> byIpk = entry.getValue();

					final Set<String> baseReferenceNames = this.baseReferences.getReferenceNames();
					for (Map.Entry<Integer, List<ReferenceMutation<?>>> ipkEntry : byIpk.entrySet()) {
						final int ipk = ipkEntry.getKey();
						// we derive an exact reference key from the internal primary keys of the internal map
						// that collects mutations for a particular reference
						final ReferenceKey exactKey = new ReferenceKey(
							refKey.referenceName(), refKey.primaryKey(), ipk);

						// now we check that the base entity doesn't have a reference with such a particular internal primary key
						// because this was already handled in the previous loop
						if (
							baseReferenceNames.contains(exactKey.referenceName()) &&
								this.baseReferences.getReference(exactKey)
								                   .filter(Droppable::exists)
								                   .isPresent()) {
							continue;
						}

						final List<ReferenceMutation<?>> mutations = ipkEntry.getValue();
						if (mutations == null || mutations.isEmpty()) {
							continue;
						}

						final ReferenceContract created = evaluateReferenceMutations(null, mutations);
						if (created != null && this.referencePredicate.test(created)) {
							result.add(created);
						}
					}
				}
			}

			this.memoizedReferences = result;
			return result;
		}
		return this.memoizedReferences;
	}

	/**
	 * Attempts to enrich the given {@link ReferenceContract} with additional data if possible, such as the referenced entity
	 * or the entity group, ensuring data consistency based on primary key validation. If the referenced entity or group
	 * does not match the provided reference's primary key or group, the original reference is returned unmodified.
	 *
	 * @param reference the reference that needs to be checked and potentially enriched with additional rich data
	 * @return a possibly enhanced {@link ReferenceContract} enriched with additional data if validation is successful,
	 * or the original reference if enrichment is not possible
	 */
	@Nonnull
	private ReferenceDecorator retainRichDataIfPossible(@Nonnull ReferenceContract reference) {
		final Optional<ReferenceContract> originalReference =
			reference.getReferenceKey().isKnownInternalPrimaryKey() ?
				this.richReferenceFetcher.apply(reference.getReferenceKey()) : empty();
		final Optional<SealedEntity> originalReferencedEntity = originalReference
			.flatMap(ReferenceContract::getReferencedEntity);
		final Optional<SealedEntity> originalReferencedEntityGroup = originalReference
			.flatMap(ReferenceContract::getGroupEntity);
		final Boolean entityValid = originalReferencedEntity
			.map(EntityContract::getPrimaryKey)
			.map(it -> it == reference.getReferencedPrimaryKey())
			.orElse(false);
		final Boolean entityGroupValid = originalReferencedEntityGroup
			.map(EntityContract::getPrimaryKey)
			.map(
				it -> reference.getGroup()
				                  .map(group -> Objects.equals(it, group.getPrimaryKey()))
				                  .orElse(false)
			)
			.orElse(false);
		if (entityValid || entityGroupValid) {
			return new ReferenceDecorator(
				reference,
				entityValid ? originalReferencedEntity.get() : null,
				entityGroupValid ? originalReferencedEntityGroup.get() : null,
				reference.getReferenceKey().isKnownInternalPrimaryKey() ?
					this.referencePredicate.getAttributePredicate(reference.getReferenceName()) :
					this.referencePredicate.getAllAttributePredicate()
			);
		} else if (reference instanceof ReferenceDecorator referenceDecorator) {
			return referenceDecorator;
		} else {
			return new ReferenceDecorator(
				reference, null, null,
				reference.getReferenceKey().isKnownInternalPrimaryKey() ?
					this.referencePredicate.getAttributePredicate(reference.getReferenceName()) :
					this.referencePredicate.getAllAttributePredicate()
			);
		}
	}

	@Nonnull
	@Override
	public Set<String> getReferenceNames() {
		return getReferences()
			.stream()
			.map(ReferenceContract::getReferenceName)
			.collect(Collectors.toCollection(TreeSet::new));
	}

	@Nonnull
	@Override
	public Collection<ReferenceContract> getReferences(@Nonnull String referenceName) {
		if (!referencesAvailable(referenceName)) {
			throw ContextMissingException.referenceContextMissing(referenceName);
		}
		return getReferences()
			.stream()
			.filter(it -> Objects.equals(referenceName, it.getReferenceName()))
			.collect(Collectors.toList());
	}

	@Nonnull
	@Override
	public Optional<ReferenceContract> getReference(@Nonnull String referenceName, int referencedEntityId) {
		return getReference(new ReferenceKey(referenceName, referencedEntityId));
	}

	@Nonnull
	@Override
	public Optional<ReferenceContract> getReference(
		@Nonnull ReferenceKey referenceKey
	) throws ContextMissingException, ReferenceNotFoundException {
		final String referenceName = referenceKey.referenceName();
		assertReferenceAvailableAndMatchPredicate(referenceName);

		if (referenceKey.isUnknownReference() &&
			getReferenceSchemaContract(referenceName)
				.map(ReferenceSchemaContract::getCardinality)
				.map(Cardinality::allowsDuplicates)
				.orElse(false)) {
			throw new ReferenceAllowsDuplicatesException(referenceName, this.entitySchema, Operation.READ);
		}
		final Optional<ReferenceContract> reference = this.baseReferences
			.getReferenceWithoutSchemaCheck(referenceKey)
			.map(
				it -> ofNullable(this.referenceMutations)
					.map(mutations -> mutations.get(referenceKey))
					.map(mutations -> getReferenceMutationsByReferenceKey(referenceKey, mutations, Operation.READ))
					.map(mutations -> {
						final ReferenceContract mutatedReference = evaluateReferenceMutations(it, mutations);
						if (mutatedReference == null) {
							return null;
						} else {
							return (ReferenceContract) retainRichDataIfPossible(mutatedReference);
						}
					})
					.orElseGet(() -> this.richReferenceFetcher.apply(referenceKey).orElse(it))
			)
			.or(
				() -> ofNullable(this.referenceMutations)
					.map(mutations -> mutations.get(referenceKey))
					.map(mutations -> getReferenceMutationsByReferenceKey(referenceKey, mutations, Operation.READ))
					.map(mutations -> evaluateReferenceMutations(null, mutations))
			);
		return reference.filter(this.referencePredicate);
	}

	@Nonnull
	@Override
	public List<ReferenceContract> getReferences(
		@Nonnull String referenceName,
		int referencedEntityId
	) throws ContextMissingException, ReferenceNotFoundException {
		return getReferences(new ReferenceKey(referenceName, referencedEntityId));
	}

	@Nonnull
	@Override
	public List<ReferenceContract> getReferences(
		@Nonnull ReferenceKey referenceKey
	) throws ContextMissingException, ReferenceNotFoundException {
		return getReferencesInternal(referenceKey, true);
	}

	@Nonnull
	@Override
	public DataChunk<ReferenceContract> getReferenceChunk(
		@Nonnull String referenceName
	) throws ContextMissingException {
		return new PlainChunk<>(this.getReferences(referenceName));
	}

	@Nonnull
	@Override
	public ReferencesBuilder updateReferences(
		@Nonnull Predicate<ReferenceContract> filter,
		@Nonnull Consumer<ReferenceBuilder> whichIs
	) {
		if (!referencesAvailable()) {
			throw ContextMissingException.referenceContextMissing();
		}
		for (ReferenceContract reference : getReferences()) {
			if (filter.test(reference)) {
				final ExistingReferenceBuilder builder = openReference(reference);
				whichIs.accept(builder);
				addOrReplaceReferenceMutations(builder, true);
			}
		}
		return this;
	}

	@Nonnull
	@Override
	public ReferencesBuilder setReference(
		@Nonnull String referenceName,
		int referencedPrimaryKey
	) {
		return setUniqueReferenceInternal(
			getReferenceSchemaOrThrowException(referenceName),
			new ReferenceKey(referenceName, referencedPrimaryKey),
			null,
			null,
			ReferenceEditMode.RESET,
			null
		);
	}

	@Nonnull
	@Override
	public ReferencesBuilder setReference(
		@Nonnull String referenceName,
		int referencedPrimaryKey,
		@Nullable Consumer<ReferenceBuilder> whichIs
	) {
		return setUniqueReferenceInternal(
			getReferenceSchemaOrThrowException(referenceName),
			new ReferenceKey(referenceName, referencedPrimaryKey),
			null,
			null,
			ReferenceEditMode.RESET,
			whichIs
		);
	}

	@Nonnull
	@Override
	public ReferencesBuilder updateReference(
		@Nonnull String referenceName,
		int referencedPrimaryKey,
		@Nonnull Consumer<ReferenceBuilder> whichIs
	) throws ReferenceNotKnownException {
		return setUniqueReferenceInternal(
			getReferenceSchemaOrThrowException(referenceName),
			new ReferenceKey(referenceName, referencedPrimaryKey),
			null,
			null,
			ReferenceEditMode.UPDATE_ONLY,
			whichIs
		);
	}

	@Nonnull
	@Override
	public ReferencesBuilder setOrUpdateReference(
		@Nonnull String referenceName,
		int referencedPrimaryKey,
		@Nonnull Predicate<ReferenceContract> filter,
		@Nonnull Consumer<ReferenceBuilder> whichIs
	) {
		final ReferenceSchemaContract referenceSchema = getReferenceSchemaOrThrowException(referenceName);
		return setOrUpdateReference(
			referenceName,
			referenceSchema.getReferencedEntityType(),
			referenceSchema.getCardinality(),
			referencedPrimaryKey,
			filter,
			whichIs
		);
	}

	@Nonnull
	@Override
	public ReferencesBuilder setReference(
		@Nonnull String referenceName,
		@Nonnull String referencedEntityType,
		@Nonnull Cardinality cardinality,
		int referencedPrimaryKey
	) {
		return setUniqueReferenceInternal(
			getReferenceSchemaOrCreateImplicit(referenceName, referencedEntityType, cardinality),
			new ReferenceKey(referenceName, referencedPrimaryKey),
			referencedEntityType,
			cardinality,
			ReferenceEditMode.RESET,
			null
		);
	}

	@Nonnull
	@Override
	public ReferencesBuilder setReference(
		@Nonnull String referenceName,
		@Nonnull String referencedEntityType,
		@Nonnull Cardinality cardinality,
		int referencedPrimaryKey,
		@Nullable Consumer<ReferenceBuilder> whichIs
	) {
		return setUniqueReferenceInternal(
			getReferenceSchemaOrCreateImplicit(referenceName, referencedEntityType, cardinality),
			new ReferenceKey(referenceName, referencedPrimaryKey),
			referencedEntityType,
			cardinality,
			ReferenceEditMode.RESET,
			whichIs
		);
	}

	@Nonnull
	@Override
	public ReferencesBuilder updateReference(
		@Nonnull String referenceName,
		@Nonnull String referencedEntityType,
		@Nonnull Cardinality cardinality,
		int referencedPrimaryKey,
		@Nullable Consumer<ReferenceBuilder> whichIs
	) {
		return setUniqueReferenceInternal(
			getReferenceSchemaOrCreateImplicit(referenceName, referencedEntityType, cardinality),
			new ReferenceKey(referenceName, referencedPrimaryKey),
			referencedEntityType,
			cardinality,
			ReferenceEditMode.UPDATE_ONLY,
			whichIs
		);
	}

	@Nonnull
	@Override
	public ReferencesBuilder setOrUpdateReference(
		@Nonnull String referenceName,
		@Nullable String referencedEntityType,
		@Nullable Cardinality cardinality,
		int referencedPrimaryKey,
		@Nonnull Predicate<ReferenceContract> filter,
		@Nonnull Consumer<ReferenceBuilder> whichIs
	) {
		assertReferenceAvailableAndMatchPredicate(referenceName);

		final Optional<ReferenceSchemaContract> referenceSchema = getReferenceSchemaContract(referenceName);
		referenceSchema.ifPresent(
			theRefSchema -> assertReferenceSchemaCompatibility(theRefSchema, referencedEntityType, cardinality)
		);

		final ReferenceKey referenceKey = new ReferenceKey(referenceName, referencedPrimaryKey);
		final EntitySchemaContract schema = this.entitySchema;
		final List<ReferenceContract> existingReferences = getReferencesInternal(referenceKey, false);
		ReferenceContract selectedReference = null;
		for (ReferenceContract existingReference : existingReferences) {
			if (filter.test(existingReference)) {
				Assert.isTrue(
					selectedReference == null,
					() -> new ReferenceAllowsDuplicatesException(referenceName, schema, Operation.WRITE_MULTIPLE_MATCHES)
				);
				selectedReference = existingReference;
			}
		}
		final ReferenceBuilder referenceBuilder;
		if (selectedReference == null) {
			referenceBuilder = new InitialReferenceBuilder(
				schema,
				getReferenceSchemaOrCreateImplicit(referenceName, referencedEntityType, cardinality),
				referenceName, referencedPrimaryKey,
				getNextReferenceInternalId(),
				getReferenceBundleForUpdate(referenceName, 8)
					.getAttributeTypes()
			);
		} else {
			referenceBuilder = openReference(selectedReference);
		}
		whichIs.accept(referenceBuilder);
		addOrReplaceReferenceMutations(referenceBuilder, true);
		return this;
	}

	@Nonnull
	@Override
	public ReferencesBuilder removeReference(@Nonnull String referenceName, int referencedPrimaryKey) {
		return removeReference(new ReferenceKey(referenceName, referencedPrimaryKey));
	}

	@Nonnull
	@Override
	public ReferencesBuilder removeReference(@Nonnull ReferenceKey referenceKey) throws ReferenceNotKnownException {
		checkReferenceRemoval(referenceKey, false);
		removeReferenceInternal(referenceKey);
		return this;
	}

	@Nonnull
	@Override
	public ReferencesBuilder removeReferences(@Nonnull String referenceName, int referencedPrimaryKey) {
		final ReferenceKey referenceKey = new ReferenceKey(referenceName, referencedPrimaryKey);
		checkReferenceRemoval(referenceKey, true);
		removeReferenceInternal(referenceKey);
		return this;
	}

	@Nonnull
	@Override
	public ReferencesBuilder removeReferences(@Nonnull String referenceName) {
		assertReferenceAvailableAndMatchPredicate(referenceName);
		return removeReferences(ref -> Objects.equals(referenceName, ref.getReferenceName()));
	}

	@Nonnull
	@Override
	public ReferencesBuilder removeReferences(
		@Nonnull String referenceName,
		@Nonnull Predicate<ReferenceContract> filter
	) {
		assertReferenceAvailableAndMatchPredicate(referenceName);
		final Predicate<ReferenceContract> combinedFilter = ref ->
			Objects.equals(referenceName, ref.getReferenceName()) && filter.test(ref);
		return removeReferences(combinedFilter);
	}

	@Nonnull
	@Override
	public ReferencesBuilder removeReferences(@Nonnull Predicate<ReferenceContract> filter) {
		if (!referencesAvailable()) {
			throw ContextMissingException.referenceContextMissing();
		}
		final Collection<ReferenceContract> currentReferences = getReferences();
		// Temporary keys can compare equal to other keys for the same target.
		final List<ReferenceKey> keysToRemove = new ArrayList<>(currentReferences.size());
		for (final ReferenceContract currentReference : currentReferences) {
			if (filter.test(currentReference)) {
				keysToRemove.add(currentReference.getReferenceKey());
			}
		}

		// A row supplied by a raw insert may still have an incomplete key.
		for (final ReferenceKey referenceKey : keysToRemove) {
			checkReferenceRemoval(referenceKey, false);
		}
		for (final ReferenceKey referenceKey : keysToRemove) {
			removeReferenceInternal(referenceKey);
		}

		return this;
	}

	/**
	 * Adds a new mutation to the collection of reference mutations.
	 *
	 * @param referenceMutation the mutation to be added, which defines changes to a specific reference.
	 *                          The mutation includes details such as the reference key and any required
	 *                          updates or additions to the reference schema.
	 */
    @Nonnull
    @Override
	public ExistingReferencesBuilder mutateReference(@Nonnull ReferenceMutation<?> referenceMutation) {
		if (referenceMutation instanceof InsertReferenceMutation irs) {
			// we need to resolve the referenced entity type and cardinality from schema
			if (irs.getReferencedEntityType() == null || irs.getReferenceCardinality() == null) {
				final ReferenceSchemaContract referenceSchema = getReferenceSchemaOrThrowException(
					referenceMutation.getReferenceKey().referenceName()
				);
				referenceMutation = irs.withReferenceTo(
					Objects.requireNonNullElse(
						irs.getReferencedEntityType(), referenceSchema.getReferencedEntityType()
					),
					Objects.requireNonNullElse(irs.getReferenceCardinality(), referenceSchema.getCardinality())
				);
			} else {
				// check we have access to the reference
				getReferenceSchemaOrCreateImplicit(
					referenceMutation.getReferenceKey().referenceName(),
					irs.getReferencedEntityType(),
					irs.getReferenceCardinality()
				);
			}
		}
		getReferenceMutationsForKey(referenceMutation.getReferenceKey())
			.computeIfAbsent(
				referenceMutation.getReferenceKey().internalPrimaryKey(),
				k -> new ArrayList<>(8)
			).add(referenceMutation);
		this.memoizedReferences = null;
        return this;
	}

	/**
	 * Returns the raw, unfiltered mutation queues indexed by the business reference key and the internal
	 * primary key of the reference they target. Unlike {@link #buildChangeSet()} these queues are not narrowed
	 * by version checks or draft cancellations. The working layer indexes consume the queues eagerly during
	 * the session, before the effective change set is built.
	 *
	 * @return the mutation queues, empty when nothing is pending
	 */
	@Nonnull
	Map<ReferenceKey, Map<Integer, List<ReferenceMutation<?>>>> getRawReferenceMutations() {
		return this.referenceMutations == null ? Map.of() : this.referenceMutations;
	}

	/**
	 * Builds the effective change set, resolving the cardinality of inserts from the final rows.
	 * Cancels the mutations of a row added and removed under a temporary key in the same edit.
	 * Verifies representative values of touched duplicate groups when those values were fetched.
	 *
	 * @return the mutations that change the base entity
	 * @throws InvalidMutationException when surviving duplicates have the same representative values
	 * @throws ReferenceCardinalityViolatedException when an addition exceeds a cardinality that cannot widen
	 */
	@Nonnull
	@Override
	public Stream<? extends ReferenceMutation<?>> buildChangeSet() {
		if (this.referenceMutations == null || this.referenceMutations.isEmpty()) {
			return Stream.empty();
		} else {
			// Pre-size the result list by summing sizes of inner mutation lists.
			// This walks only the maps and list sizes (O(number of lists)), not the mutations themselves.
			int totalCapacity = 0;
			for (Map.Entry<ReferenceKey, Map<Integer, List<ReferenceMutation<?>>>> bulkEntry : this.referenceMutations.entrySet()) {
				final Map<Integer, List<ReferenceMutation<?>>> byInternalId = bulkEntry.getValue();
				for (List<ReferenceMutation<?>> bucket : byInternalId.values()) {
					totalCapacity += bucket.size();
				}
			}

			// presize the result list to avoid multiple resizes
			final List<ReferenceMutation<?>> filtered = new ArrayList<>(totalCapacity);

			// Second pass: actual processing
			for (Map.Entry<ReferenceKey, Map<Integer, List<ReferenceMutation<?>>>> bulkEntry : this.referenceMutations.entrySet()) {
				final ReferenceKey referenceKey = bulkEntry.getKey();
				final Map<Integer, List<ReferenceMutation<?>>> mutationsByInternalId = bulkEntry.getValue();
				final Map<Integer, ReferenceContract> duplicateGroup = collectDuplicateGroup(
					referenceKey, mutationsByInternalId.size()
				);

				boolean insertsRow = false;
				// handle each reference one by one
				for (Map.Entry<Integer, List<ReferenceMutation<?>>> entry : mutationsByInternalId.entrySet()) {
					final int internalId = entry.getKey();
					// create the complete reference key - the reference key in the map never has internalPrimaryKey set
					final ReferenceKey composedReferenceKey = new ReferenceKey(
						referenceKey.referenceName(),
						referenceKey.primaryKey(),
						internalId
					);

					// retrieve to base reference if it exists to start mutation from it
					ReferenceContract updatedReference = duplicateGroup == null ?
						this.baseReferences.getReferenceWithoutSchemaCheck(composedReferenceKey).orElse(null) :
						duplicateGroup.get(internalId);
					if (duplicateGroup != null && updatedReference == null &&
						composedReferenceKey.isUnknownReference()) {
						updatedReference = this.baseReferences.getReferenceWithoutSchemaCheck(composedReferenceKey)
							.orElse(null);
					}

					// Known and incomplete keys can target stored rows that were not fetched.
					final boolean canCancelRow = updatedReference == null && composedReferenceKey.isNewReference();
					final int rowStart = filtered.size();
					boolean insertsCurrentRow = false;
					// apply all mutations in the order they were added
					final List<ReferenceMutation<?>> mutations = entry.getValue();
					for (final ReferenceMutation<?> mutation : mutations) {
						final ReferenceKey mutationKey = mutation.getReferenceKey();

						// sanity check - all mutations must target the same reference
						Assert.isPremiseValid(
							composedReferenceKey.equals(mutationKey)
								&& composedReferenceKey.internalPrimaryKey() == mutationKey.internalPrimaryKey(),
							"All mutations must target the same reference!"
						);

						// apply mutation
						final ReferenceContract newReference = mutation.mutateLocal(
							this.entitySchema,
							updatedReference,
							getReferenceBundleForUpdate(mutationKey.referenceName(), 8)
								.getAttributeTypes()
						);

						if (canCancelRow && mutation instanceof RemoveReferenceMutation) {
							filtered.subList(rowStart, filtered.size()).clear();
							updatedReference = null;
							insertsCurrentRow = false;
						} else if (updatedReference == null || newReference.version() > updatedReference.version()) {
							filtered.add(mutation);
							updatedReference = newReference;
							insertsCurrentRow |= mutation instanceof InsertReferenceMutation;
						}
					}
					insertsRow |= insertsCurrentRow;
					if (duplicateGroup != null && updatedReference != null) {
						duplicateGroup.put(updatedReference.getReferenceKey().internalPrimaryKey(), updatedReference);
					}
				}

				verifyFinalDuplicateGroup(referenceKey, duplicateGroup, insertsRow);
			}

			final Map<String, ReferenceCardinalityState> cardinalities = new HashMap<>();
			for (final ReferenceMutation<?> mutation : filtered) {
				if (mutation instanceof InsertReferenceMutation insert) {
					cardinalities.computeIfAbsent(insert.getReferenceKey().referenceName(), this::countUntouchedRows);
				}
			}
			countChangedTargets(cardinalities);
			final ListIterator<ReferenceMutation<?>> iterator = filtered.listIterator();
			while (iterator.hasNext()) {
				if (iterator.next() instanceof InsertReferenceMutation insert) {
					final String name = insert.getReferenceKey().referenceName();
					final ReferenceSchemaContract schema = getReferenceSchemaOrThrowException(name);
					final ReferenceCardinalityState state = cardinalities.get(name);
					if (state.added) {
						final Cardinality cardinality = resolveInsertCardinality(
							this.entitySchema, schema, insert.getReferenceCardinality(),
							state.count, state.duplicates
						);
						if (cardinality != insert.getReferenceCardinality()) {
							iterator.set(insert.withCardinality(cardinality));
						}
					}
				}
			}
			return filtered.stream();
		}
	}

	/**
	 * Counts visible rows of untouched targets in their stored key order. All rows of a changed target
	 * are accounted for together when its mutations are applied, including siblings that stay unchanged.
	 *
	 * @param name reference name to count
	 * @return counts before including changed targets
	 */
	@Nonnull
	private ReferenceCardinalityState countUntouchedRows(@Nonnull String name) {
		final ReferenceCardinalityState state = new ReferenceCardinalityState();
		if (this.baseReferences.getReferenceNames().contains(name)) {
			ReferenceKey previous = null;
			for (final ReferenceContract row : this.baseReferences.getReferences(name)) {
				final ReferenceKey key = row.getReferenceKey();
				if (!this.referenceMutations.containsKey(key) && this.referencePredicate.test(row)) {
					state.count++;
					state.duplicates |= previous != null && previous.primaryKey() == key.primaryKey();
					previous = key;
				}
			}
		}
		return state;
	}

	/**
	 * Visits the mutation index once for all names that require a final cardinality check.
	 *
	 * @param states running totals by reference name
	 */
	private void countChangedTargets(@Nonnull Map<String, ReferenceCardinalityState> states) {
		if (!states.isEmpty()) {
			for (final Entry<ReferenceKey, Map<Integer, List<ReferenceMutation<?>>>> entry :
				this.referenceMutations.entrySet()) {
				final ReferenceKey target = entry.getKey();
				final ReferenceCardinalityState state = states.get(target.referenceName());
				if (state != null) {
					countTarget(state, target, entry.getValue(), null);
				}
			}
		}
	}

	/**
	 * Checks a proposed setter row. Only a bounded reference needs counts from other targets.
	 * The caller has already registered the candidate's business key in the mutation index.
	 *
	 * @param schema reference schema
	 * @param candidate row proposed by the setter
	 * @return counts including the candidate, with added indicating whether the candidate itself is new
	 */
	@Nonnull
	private ReferenceCardinalityState getReferenceCardinalityState(
		@Nonnull ReferenceSchemaContract schema, @Nonnull ReferenceKey candidate
	) {
		final String name = schema.getName();
		final ReferenceCardinalityState state;
		if (hasReferenceUpperLimit(schema)) {
			state = countUntouchedRows(name);
			for (final Entry<ReferenceKey, Map<Integer, List<ReferenceMutation<?>>>> entry :
				this.referenceMutations.entrySet()) {
				final ReferenceKey target = entry.getKey();
				if (name.equals(target.referenceName()) && target.primaryKey() != candidate.primaryKey()) {
					countTarget(state, target, entry.getValue(), null);
				}
			}
			state.added = false;
		} else {
			state = new ReferenceCardinalityState();
		}
		countTarget(
			state, new ReferenceKey(name, candidate.primaryKey()), this.referenceMutations.get(candidate), candidate
		);
		return state;
	}

	/**
	 * Counts one business key. New targets already have their rows grouped by internal id in the mutation
	 * index. Only an existing target needs a working set to merge stored rows with raw mutations.
	 *
	 * @param state totals for the reference name
	 * @param target business key without an internal id
	 * @param mutations queued changes by internal id
	 * @param candidate proposed setter row, or null when counting queued changes alone
	 */
	private void countTarget(
		@Nonnull ReferenceCardinalityState state,
		@Nonnull ReferenceKey target,
		@Nonnull Map<Integer, List<ReferenceMutation<?>>> mutations,
		@Nullable ReferenceKey candidate
	) {
		final List<ReferenceContract> base = this.baseReferences.getReferencesWithoutSchemaCheck(target);
		if (base.isEmpty() && (candidate == null || mutations.isEmpty())) {
			int count = candidate == null ? 0 : 1;
			for (final List<ReferenceMutation<?>> changes : mutations.values()) {
				for (int i = changes.size() - 1; i >= 0; i--) {
					final ReferenceMutation<?> change = changes.get(i);
					if (change instanceof InsertReferenceMutation) {
						count++;
						break;
					} else if (change instanceof RemoveReferenceMutation) {
						break;
					}
				}
			}
			state.count += count;
			state.duplicates |= count > 1;
			state.added |= count > 0;
			return;
		}
		final Map<Integer, Boolean> rows = CollectionUtils.createHashMap(base.size() + mutations.size());
		for (final ReferenceContract row : base) {
			if (this.referencePredicate.test(row)) {
				rows.put(row.getReferenceKey().internalPrimaryKey(), false);
			}
		}
		for (final Entry<Integer, List<ReferenceMutation<?>>> row : mutations.entrySet()) {
			final Integer id = row.getKey() == 0 && !rows.containsKey(0) ?
				this.baseReferences.getReferenceWithoutSchemaCheck(target)
					.map(it -> it.getReferenceKey().internalPrimaryKey()).orElse(0) : row.getKey();
			for (final ReferenceMutation<?> mutation : row.getValue()) {
				if (mutation instanceof InsertReferenceMutation) {
					rows.putIfAbsent(id, true);
				} else if (mutation instanceof RemoveReferenceMutation) {
					rows.remove(id);
				}
			}
		}
		state.added |= candidate == null ? rows.containsValue(true) :
			rows.putIfAbsent(candidate.internalPrimaryKey(), true) == null;
		state.count += rows.size();
		state.duplicates |= rows.size() > 1;
	}

	/** Running totals for one reference name during a single builder operation. */
	private static final class ReferenceCardinalityState {
		private int count;
		private boolean duplicates;
		private boolean added;
	}

	/**
	 * Seeds the group with base references, including siblings that the mutation does not change.
	 *
	 * @param referenceKey business key of the touched reference group
	 * @param mutationBucketCount upper bound on the number of new references
	 * @return references keyed by internal primary key, or null when the group cannot contain duplicates
	 */
	@Nullable
	private Map<Integer, ReferenceContract> collectDuplicateGroup(
		@Nonnull ReferenceKey referenceKey,
		int mutationBucketCount
	) {
		final ReferenceSchemaContract schema = getReferenceSchemaOrThrowException(referenceKey.referenceName());
		if (!schema.getCardinality().allowsDuplicates() && !canWidenCardinality(this.entitySchema, schema)) {
			return null;
		}
		final List<ReferenceContract> base = this.baseReferences.getReferencesWithoutSchemaCheck(referenceKey);
		final int maxSize = base.size() + mutationBucketCount;
		if (maxSize < 2) {
			return null;
		}
		final Map<Integer, ReferenceContract> group = CollectionUtils.createHashMap(maxSize);
		for (final ReferenceContract reference : base) {
			group.put(reference.getReferenceKey().internalPrimaryKey(), reference);
		}
		return group;
	}

	/**
	 * Verifies representative values when at least two rows survive and their values were fetched.
	 * When the schema forbids duplicates, this check runs only if the write inserts a row into the group.
	 *
	 * @param referenceKey business key of the touched reference group
	 * @param duplicateGroup final references of the group keyed by internal primary key, or null when the group
	 *                       cannot contain duplicates
	 * @param insertsRow whether the change adds a row to the group
	 * @throws InvalidMutationException when surviving duplicates have the same representative values
	 */
	private void verifyFinalDuplicateGroup(
		@Nonnull ReferenceKey referenceKey,
		@Nullable Map<Integer, ReferenceContract> duplicateGroup,
		boolean insertsRow
	) {
		if (duplicateGroup == null || duplicateGroup.size() < 2) {
			return;
		}
		if (!insertsRow &&
			!getReferenceSchemaOrThrowException(referenceKey.referenceName()).getCardinality().allowsDuplicates()) {
			return;
		}
		final Collection<ReferenceContract> finalReferences = duplicateGroup.values();
		final RepresentativeAttributeDefinition definition =
			getReferenceBundleForUpdate(referenceKey.referenceName(), 8)
				.getInitializedRepresentativeAttributeDefinition(finalReferences.iterator().next());
		// a value the client did not fetch reads as missing and fakes a collision - the engine checks then
		if (areRepresentativeValuesFetched(referenceKey.referenceName(), definition)) {
			RepresentativeReferenceKey.verifyDistinct(finalReferences, definition);
		}
	}

	/**
	 * Tells whether the base entity carries every representative value of the reference. A builder over a raw
	 * entity sees all of them, while a builder over a fetched entity sees only the reference attributes the query
	 * requested - an unrequested one is absent on the client and would make distinct duplicates look equal.
	 *
	 * @param referenceName the name of the reference
	 * @param definition the representative attributes of the reference
	 * @return true when the final state of a duplicate group can be verified on the client
	 */
	private boolean areRepresentativeValuesFetched(
		@Nonnull String referenceName,
		@Nonnull RepresentativeAttributeDefinition definition
	) {
		if (this.referencePredicate == ReferenceContractSerializablePredicate.DEFAULT_INSTANCE) {
			return true;
		}
		final ReferenceAttributeValueSerializablePredicate attributePredicate =
			this.referencePredicate.getAttributePredicate(referenceName);
		for (final String attributeName : definition.getAttributeNames()) {
			if (!attributePredicate.wasFetched(attributeName)) {
				return false;
			}
		}
		return true;
	}

	@Override
	public int getNextReferenceInternalId() {
		if (this.lastLocallyAssignedReferenceId == 0) {
			// take lowest negative internal PK from existing references
			this.lastLocallyAssignedReferenceId = Math.min(
				0,
				getReferences()
					.stream()
					.mapToInt(it -> it.getReferenceKey().internalPrimaryKey())
					.min()
					.orElse(0)
			);
		}
		return --this.lastLocallyAssignedReferenceId;
	}

	@Nonnull
	@Override
	public ReferenceKey createReference(@Nonnull String referenceName, int referencedEntityPrimaryKey) {
		final InitialReferenceBuilder referenceBuilder = new InitialReferenceBuilder(
			this.entitySchema,
			getReferenceSchemaOrThrowException(referenceName),
			referenceName, referencedEntityPrimaryKey,
			getNextReferenceInternalId(),
			getReferenceBundleForUpdate(referenceName, 8)
				.getAttributeTypes()
		);
		addOrReplaceReferenceMutations(referenceBuilder, true);
		return referenceBuilder.getReferenceKey();
	}

	@Override
	public void addOrReplaceReferenceMutations(
		@Nonnull ReferenceBuilder referenceBuilder,
		boolean methodAllowsDuplicates
	) {
		// Preconditions
		final String referenceName = referenceBuilder.getReferenceName();
		if (!referencesAvailable(referenceName)) {
			throw ContextMissingException.referenceContextMissing(referenceName);
		}

		// if the reference is new - we need to adapt its internal key to the one assigned here
		if (!methodAllowsDuplicates && referenceBuilder instanceof InitialReferenceBuilder irb) {
			irb.remapInternalKeyUsing(referenceKey -> {
				// try to find new reference with the same business key in this builder
				final Map<Integer, List<ReferenceMutation<?>>> existingMutations = this.referenceMutations == null ?
					null : this.referenceMutations.get(referenceKey);
				if (existingMutations != null && existingMutations.size() == 1) {
					return new ReferenceKey(
						referenceKey.referenceName(),
						referenceKey.primaryKey(),
						existingMutations.keySet().iterator().next()
					);
				} else {
					return null;
				}
			});
		}

		final ReferenceKey referenceKey = referenceBuilder.getReferenceKey();
		final int internalReferenceKey = referenceKey.internalPrimaryKey();
		Assert.isPremiseValid(
			internalReferenceKey != 0 ||
				// Only a reflected reference may arrive here without an internal primary key.
				getReferenceSchemaOrThrowException(referenceName) instanceof ReflectedReferenceSchemaContract,
			"Internal primary key must be known or locally assigned here!"
		);

		final Optional<ReferenceContract> existingReferenceOpt =
			this.baseReferences.getReferenceWithoutSchemaCheck(referenceKey);

		final Map<Integer, List<ReferenceMutation<?>>> referenceMutationsIndex = getReferenceMutationsForKey(
			referenceKey
		);
		final List<ReferenceMutation<?>> changeSet = ofNullable(referenceMutationsIndex)
			.map(it -> it.get(referenceKey.internalPrimaryKey()))
			.map(ArrayList::new)
			.orElseGet(() -> new ArrayList<>(16));
		// Snapshot the queue BEFORE the new builder's mutations are merged in. The merge path
		// needs this to project the effective working state (refInBase + queued earlier-in-session
		// mutations) so it can both: (1) filter genuinely redundant upserts and (2) emit removes
		// for attributes added by prior in-session RESET calls that the current call omits.
		final List<ReferenceMutation<?>> priorMutationsSnapshot = changeSet.isEmpty()
			? List.of()
			: List.copyOf(changeSet);
		final HandOver handOver;
		if (referenceBuilder instanceof ExistingReferenceBuilder existingBuilder) {
			handOver = existingBuilder.prepareHandOver(changeSet, this);
			if (handOver.newMutations().isEmpty() && changeSet.size() == priorMutationsSnapshot.size()) {
				// nothing new and nothing to take back, the reference may even have been removed in the meantime
				if (referenceMutationsIndex.isEmpty()) {
					this.referenceMutations.remove(referenceKey);
				}
				return;
			}
			handOver.newMutations().forEach(mutation -> upsertModification(changeSet, mutation));
		} else {
			handOver = null;
			referenceBuilder.buildChangeSet().forEach(mutation -> upsertModification(changeSet, mutation));
		}

		final BuilderReferenceBundle referenceBundle = getReferenceBundleForUpdate(
			referenceKey.referenceName(), 8
		);

		final ReferenceSchemaContract referenceSchema = getReferenceSchemaOrThrowException(referenceName);
		if (!referenceSchema.getCardinality().allowsDuplicates() &&
			!canWidenCardinality(this.entitySchema, referenceSchema)) {
			final ReferenceCardinalityState state = getReferenceCardinalityState(referenceSchema, referenceKey);
			if (state.added) {
				resolveInsertCardinality(this.entitySchema, referenceSchema, null, state.count, state.duplicates);
			}
		}

		// Once a row enters the bundle, removal must update the bundle even if this was the first edit.
		referenceBundle.initializeBundleIfNecessary(
			theBundle -> initReferenceBundle(referenceName, theBundle, ref -> isNotReferenceLocallyRemoved(
				ref.getReferenceKey()
			))
		);
		final ReferenceContract refInBase = existingReferenceOpt.filter(Droppable::exists).orElse(null);
		final List<ReferenceMutation<?>> effectiveChanges;
		if (refInBase != null && this.removedReferences != null &&
			this.removedReferences.remove(new FullyComparableReferenceKey(referenceKey))) {
			effectiveChanges = collectMergedReferenceMutations(
				changeSet, priorMutationsSnapshot, refInBase, referenceKey, referenceSchema
			);
		} else {
			effectiveChanges = changeSet;
		}
		replaceChangeSet(
			internalReferenceKey, referenceBuilder, referenceBundle, referenceMutationsIndex, effectiveChanges
		);
		if (referenceBuilder instanceof ExistingReferenceBuilder existingBuilder) {
			existingBuilder.completeHandOver(handOver, this);
		}

		this.memoizedReferences = null;
	}

	@Nonnull
	@Override
	public References build() {
		if (isThereAnyChangeInMutations()) {
			verifyAddedRowsKeepTargetsUnique();
			// New rows follow the base rows, but References indexes duplicates in contiguous runs.
			final ReferenceContract[] references = getReferences().toArray(ReferenceContract[]::new);
			Arrays.sort(references, ReferenceContract.FULL_COMPARATOR);
			return new References(
				this.entitySchema,
				references,
				getReferenceNames(),
				this.baseReferences.getReferenceChunkTransformer()
			);
		} else {
			return this.baseReferences;
		}
	}

	/**
	 * Refuses a reference name that gained a row in this builder and has several rows for one target, when its schema
	 * forbids duplicates and cannot be widened. Duplicates that were stored before do not block other changes.
	 *
	 * @throws ReferenceAllowsDuplicatesException when the change leaves a duplicate the schema forbids
	 */
	private void verifyAddedRowsKeepTargetsUnique() {
		final Map<String, ReferenceCardinalityState> states = new HashMap<>();
		final Set<String> checkedNames = new HashSet<>();
		for (final ReferenceKey key : this.referenceMutations.keySet()) {
			final String name = key.referenceName();
			if (checkedNames.add(name)) {
				final ReferenceSchemaContract schema = getReferenceSchemaOrThrowException(name);
				if (!schema.getCardinality().allowsDuplicates() && !canWidenCardinality(this.entitySchema, schema)) {
					states.put(name, countUntouchedRows(name));
				}
			}
		}
		countChangedTargets(states);
		for (final Entry<String, ReferenceCardinalityState> entry : states.entrySet()) {
			final ReferenceCardinalityState state = entry.getValue();
			if (state.added && state.duplicates) {
				throw new ReferenceAllowsDuplicatesException(entry.getKey(), this.entitySchema, Operation.CREATE);
			}
		}
	}

	/**
	 * Checks if there are any changes in the mutations by determining
	 * whether the reference mutations list is non-null and not empty.
	 *
	 * @return true if the reference mutations list is not null and not empty;
	 * false otherwise.
	 */
	public boolean isThereAnyChangeInMutations() {
		return this.referenceMutations != null && !this.referenceMutations.isEmpty();
	}

	/**
	 * Registers the reference and replaces its queued mutations. An edit of an existing reference may share its
	 * representative key with another reference until {@link #buildChangeSet()} verifies the final state.
	 *
	 * @param internalReferenceKey the internal primary key of the reference
	 * @param reference the reference to insert or update
	 * @param referenceBundle the bundle tracking registrations of the reference name
	 * @param referenceMutationsIndex the queued mutations keyed by internal primary key
	 * @param changeSet the new queue for this reference
	 */
	private void replaceChangeSet(
		int internalReferenceKey,
		@Nonnull ReferenceContract reference,
		@Nonnull BuilderReferenceBundle referenceBundle,
		@Nonnull Map<Integer, List<ReferenceMutation<?>>> referenceMutationsIndex,
		@Nonnull List<ReferenceMutation<?>> changeSet
	) {
		referenceBundle.upsertWithDuplicateReferenceConversion(
			reference,
			rk -> getReference(rk)
				.orElseThrow(() -> new GenericEvitaInternalError("Reference disappeared!")),
			reference instanceof ExistingReferenceBuilder
		);

		referenceMutationsIndex.put(internalReferenceKey, changeSet);
	}

	/**
	 * Retrieves a list of references associated with the specified `ReferenceKey`,
	 * applying optional schema validation and filtering based on a predicate.
	 * The method processes both base references and those created or altered through mutations.
	 *
	 * @param referenceKey the key that identifies the references to retrieve.
	 * @param schemaCheck  a flag indicating whether schema validation should be performed.
	 *                     If true, base references will be validated against the schema.
	 * @return an ArrayList of `ReferenceContract` objects, representing the references
	 * associated with the specified key. May include references created solely
	 * by mutations, provided they pass the predicate filter.
	 * @throws ContextMissingException if the reference context is unavailable for the given reference name.
	 */
	@Nonnull
	private ArrayList<ReferenceContract> getReferencesInternal(
		@Nonnull ReferenceKey referenceKey,
		boolean schemaCheck
	) {
		final String referenceName = referenceKey.referenceName();
		assertReferenceAvailableAndMatchPredicate(referenceName);

		if (!referencesAvailable(referenceName)) {
			throw ContextMissingException.referenceContextMissing(referenceName);
		}

		// collect base references for the business key
		final List<ReferenceContract> baseReferences = schemaCheck ?
			this.baseReferences.getReferences(referenceKey) :
			this.baseReferences.getReferencesWithoutSchemaCheck(referenceKey);

		// build a set of known internal PKs for fast membership checks (only for known positive internal PKs)
		final int baseSize = baseReferences.size();
		final HashSet<Integer> knownInternalPks = CollectionUtils.createHashSet(baseSize);

		// fetch relevant mutation bulk only once
		final Map<Integer, List<ReferenceMutation<?>>> mutationBulk =
			this.referenceMutations == null ?
				Map.of() : this.referenceMutations.get(referenceKey);

		// estimate result capacity (upper bound: all base + all new-from-mutations)
		final int mutationCount = mutationBulk != null ? mutationBulk.size() : 0;
		final ArrayList<ReferenceContract> result = new ArrayList<>(baseSize + mutationCount);

		// process existing base references first
		for (int i = 0; i < baseSize; i++) {
			final ReferenceContract baseRef = baseReferences.get(i);
			if (mutationBulk != null) {
				final ReferenceKey baseRefKey = baseRef.getReferenceKey();
				final int ipk = baseRefKey.internalPrimaryKey();
				if (!baseRefKey.isUnknownReference()) {
					knownInternalPks.add(ipk);
				}

				final List<ReferenceMutation<?>> mutationsForRef = mutationBulk.get(ipk);
				if (mutationsForRef != null) {
					final ReferenceContract mutatedReference = evaluateReferenceMutations(baseRef, mutationsForRef);
					if (mutatedReference != null && this.referencePredicate.test(mutatedReference)) {
						result.add(retainRichDataIfPossible(mutatedReference));
					}
					continue;
				}
			}
			// no mutations for this reference – prefer decorated instance if available
			if (this.referencePredicate.test(baseRef)) {
				result.add(this.richReferenceFetcher.apply(baseRef.getReferenceKey()).orElse(baseRef));
			}
		}

		// now add references created solely by mutations (not tied to existing base references)
		if (mutationBulk != null && !mutationBulk.isEmpty()) {
			for (Entry<Integer, List<ReferenceMutation<?>>> e : mutationBulk.entrySet()) {
				final int internalPkFromMutation = e.getKey();
				// skip those already present in base (we processed them above)
				if (knownInternalPks.contains(internalPkFromMutation)) {
					continue;
				}
				final List<ReferenceMutation<?>> mutations = e.getValue();
				// create new reference from NULL input and evaluate predicate
				final ReferenceContract created = evaluateReferenceMutations(null, mutations);
				if (created != null && this.referencePredicate.test(created)) {
					result.add(created);
				}
			}
		}

		return result;
	}

	/**
	 * Sets a unique reference and checks whether a new row fits the schema.
	 * The change set resolves any required cardinality widening.
	 *
	 * @param referenceSchema      the schema associated with the reference, used to validate its properties and constraints
	 * @param referenceKey         the unique key identifying the referenced entity; this includes the primary key and internal key
	 * @param referencedEntityType the type of the referenced entity; must match the schema-defined type, if provided
	 * @param cardinality          the cardinality of the reference; if provided, must match the schema-defined cardinality
	 * @param editMode             the mode of reference editing; UPDATE_ONLY or UPDATE_OR_CREATE
	 * @param whichIs              an optional consumer for setting additional properties of the reference during its building process
	 * @return the updated instance of InternalEntityBuilder that includes the newly added or updated reference
	 */
	@Nonnull
	private ReferencesBuilder setUniqueReferenceInternal(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nullable String referencedEntityType,
		@Nullable Cardinality cardinality,
		@Nonnull ReferenceEditMode editMode,
		@Nullable Consumer<ReferenceBuilder> whichIs
	) {
		final String referenceName = referenceKey.referenceName();
		final int referencedPrimaryKey = referenceKey.primaryKey();

		assertReferenceAvailableAndMatchPredicate(referenceName);
		assertReferenceSchemaCompatibility(referenceSchema, referencedEntityType, cardinality);

		// this method cannot be used when duplicates are allowed by schema
		final EntitySchemaContract entitySchema = this.entitySchema;
		final Cardinality schemaCardinality = referenceSchema.getCardinality();
		if (schemaCardinality.allowsDuplicates()) {
			throw new ReferenceAllowsDuplicatesException(referenceName, entitySchema, Operation.WRITE);
		}

		final Optional<ReferenceContract> existingReference =
			this.baseReferences.getReferenceWithoutSchemaCheck(referenceKey);
		final Map<Integer, List<ReferenceMutation<?>>> pending = this.referenceMutations == null ?
			null : this.referenceMutations.get(referenceKey);
		existingReference.ifPresent(it -> assignMutationsWithoutInternalId(it.getReferenceKey(), pending));
		final boolean storedReferenceKept = existingReference
			.filter(it -> isStoredReferenceKept(it, pending))
			.isPresent();
		final ReferenceContract addedReference = getOnlyAddedReference(
			referenceName, existingReference.orElse(null), pending
		);
		if (storedReferenceKept && addedReference != null) {
			throw new ReferenceAllowsDuplicatesException(referenceName, entitySchema, Operation.WRITE);
		}

		final ReferenceBuilder referenceBuilder;
		if (editMode == ReferenceEditMode.RESET) {
			referenceBuilder = new InitialReferenceBuilder(
				entitySchema, referenceSchema, referenceName, referencedPrimaryKey,
				existingReference.or(() -> ofNullable(addedReference))
					.map(it -> it.getReferenceKey().internalPrimaryKey())
					.orElseGet(this::getNextReferenceInternalId),
				getReferenceBundleForUpdate(referenceName, 8).getAttributeTypes()
			);
		} else if (storedReferenceKept) {
			// the stored row is used directly, because its attributes may not have been fetched
			referenceBuilder = new ExistingReferenceBuilder(
				existingReference.get(), entitySchema,
				pending == null ?
					List.of() :
					pending.getOrDefault(existingReference.get().getReferenceKey().internalPrimaryKey(), List.of()),
				getReferenceBundleForUpdate(referenceName, 8).getAttributeTypes()
			);
		} else if (addedReference != null) {
			referenceBuilder = openReference(addedReference);
		} else {
			// no action happens - reference does not exist
			return this;
		}

		ofNullable(whichIs).ifPresent(it -> it.accept(referenceBuilder));
		if (editMode == ReferenceEditMode.RESET) {
			if (existingReference.isPresent() && addedReference != null) {
				// the stored row was removed and another one was added in its place, the new content replaces both
				removeReferenceInternal(referenceKey);
			}
			existingReference.map(ReferenceContract::getReferenceKey).ifPresent(this::addReferenceToRemoved);
		}
		addOrReplaceReferenceMutations(referenceBuilder, false);
		return this;
	}

	/**
	 * Moves the pending mutations that name only the target to the stored row they belong to. Otherwise the next edit
	 * of the row would miss them or hand them over for the second time.
	 *
	 * @param storedKey the complete key of the only stored row of the target
	 * @param pending the pending mutations of the target by internal id, or `null`
	 */
	private static void assignMutationsWithoutInternalId(
		@Nonnull ReferenceKey storedKey,
		@Nullable Map<Integer, List<ReferenceMutation<?>>> pending
	) {
		final List<ReferenceMutation<?>> unassigned = pending == null || storedKey.isUnknownReference() ?
			null : pending.get(0);
		if (unassigned != null && !addsOrRemovesReference(unassigned)) {
			pending.remove(0);
			final List<ReferenceMutation<?>> assigned = new ArrayList<>(unassigned);
			assigned.addAll(pending.getOrDefault(storedKey.internalPrimaryKey(), List.of()));
			pending.put(storedKey.internalPrimaryKey(), assigned);
		}
	}

	/**
	 * Checks whether the mutations insert their row.
	 *
	 * @param mutations the mutations of one row
	 * @return whether one of them inserts the row
	 */
	static boolean insertsReference(@Nonnull List<ReferenceMutation<?>> mutations) {
		for (final ReferenceMutation<?> mutation : mutations) {
			if (mutation instanceof InsertReferenceMutation) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Checks whether the pending mutations add or remove their row and not only change its content.
	 *
	 * @param mutations the pending mutations of one row
	 * @return whether the row is added or removed
	 */
	private static boolean addsOrRemovesReference(@Nonnull List<ReferenceMutation<?>> mutations) {
		for (final ReferenceMutation<?> mutation : mutations) {
			if (mutation instanceof InsertReferenceMutation || mutation instanceof RemoveReferenceMutation) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Checks whether a stored row is visible and none of the earlier edits has removed it.
	 *
	 * @param storedReference the stored row
	 * @param pending the pending mutations of its target by internal id, or `null`
	 * @return whether the stored row still exists in this builder
	 */
	private boolean isStoredReferenceKept(
		@Nonnull ReferenceContract storedReference,
		@Nullable Map<Integer, List<ReferenceMutation<?>>> pending
	) {
		final ReferenceKey storedKey = storedReference.getReferenceKey();
		return this.referencePredicate.test(storedReference) && isNotReferenceLocallyRemoved(storedKey) &&
			(
				pending == null ||
					!addsOrRemovesReference(pending.getOrDefault(storedKey.internalPrimaryKey(), List.of())) &&
						!addsOrRemovesReference(pending.getOrDefault(0, List.of()))
			);
	}

	/**
	 * Returns the row that the earlier edits have added for a target, in its current state. It may also be the stored
	 * row removed and inserted again.
	 *
	 * @param referenceName the name of the reference
	 * @param storedReference the stored row of the target, or `null` when there is none
	 * @param pending the pending mutations of the target by internal id, or `null`
	 * @return the added row, or `null` when there is none
	 * @throws ReferenceAllowsDuplicatesException when more than one row was added
	 */
	@Nullable
	private ReferenceContract getOnlyAddedReference(
		@Nonnull String referenceName,
		@Nullable ReferenceContract storedReference,
		@Nullable Map<Integer, List<ReferenceMutation<?>>> pending
	) {
		ReferenceContract addedReference = null;
		if (pending != null) {
			for (final Entry<Integer, List<ReferenceMutation<?>>> entry : pending.entrySet()) {
				final List<ReferenceMutation<?>> mutations = entry.getValue();
				if (insertsReference(mutations)) {
					final ReferenceContract added = evaluateReferenceMutations(
						storedReference != null &&
							storedReference.getReferenceKey().internalPrimaryKey() == entry.getKey() ?
							storedReference : null,
						mutations
					);
					if (added != null && added.exists() && this.referencePredicate.test(added)) {
						if (addedReference != null) {
							throw new ReferenceAllowsDuplicatesException(
								referenceName, this.entitySchema, Operation.WRITE
							);
						}
						addedReference = added;
					}
				}
			}
		}
		return addedReference;
	}

	/**
	 * Opens a row for another edit. A stored row with pending mutations is opened in its stored state together with
	 * these mutations, so the result describes the difference from the stored row. A row added by this builder is
	 * opened in its current state.
	 *
	 * @param currentReference the row with its pending mutations applied
	 * @return the builder of the row
	 */
	@Nonnull
	private ExistingReferenceBuilder openReference(@Nonnull ReferenceContract currentReference) {
		final ReferenceKey key = currentReference.getReferenceKey();
		final List<ReferenceMutation<?>> pending = ofNullable(this.referenceMutations)
			.map(it -> it.get(key))
			.map(it -> it.get(key.internalPrimaryKey()))
			.orElseGet(List::of);
		final ReferenceContract stored = pending.isEmpty() || addsOrRemovesReference(pending) ? null :
			this.baseReferences.getReferenceWithoutSchemaCheck(key).filter(Droppable::exists).orElse(null);
		return new ExistingReferenceBuilder(
			stored == null ? currentReference : stored, this.entitySchema, stored == null ? List.of() : pending,
			getReferenceBundleForUpdate(key.referenceName(), 8).getAttributeTypes()
		);
	}

	/**
	 * Checks if a given reference is not locally removed.
	 *
	 * @param referenceKey the key of the reference to check
	 * @return true if the reference does not exist in the set of locally removed references, or if the set of removed references is null; false otherwise
	 */
	private boolean isNotReferenceLocallyRemoved(@Nonnull ReferenceKey referenceKey) {
		return this.removedReferences == null ||
			!this.removedReferences.contains(new FullyComparableReferenceKey(referenceKey));
	}

	/**
	 * Initializes a reference bundle by processing both duplicated and non-duplicated references
	 * associated with a specific reference name.
	 *
	 * @param referenceName   The name of the reference to be processed. Must not be null.
	 * @param referenceBundle The builder reference bundle where the references are upserted
	 *                        based on their duplicated or non-duplicated status. Must not be null.
	 * @param shouldIncludeReference additional condition for whether a reference belongs in the bundle
	 */
	private void initReferenceBundle(
		@Nonnull String referenceName,
		@Nonnull BuilderReferenceBundle referenceBundle,
		@Nonnull Predicate<ReferenceContract> shouldIncludeReference
	) {
		final Predicate<ReferenceContract> combinedPredicate =
			reference -> this.referencePredicate.test(reference) &&
				// the reference might have been already added / updated by some previous mutation
				!referenceBundle.containsReference(reference) &&
				// the reference might have been already removed locally
				shouldIncludeReference.test(reference);
		final Iterator<List<ReferenceContract>> it = this.baseReferences
			.getDuplicatedReferences(referenceName)
			.iterator();
		while (it.hasNext()) {
			final List<ReferenceContract> references = it.next();
			ReferenceContract firstReference = null;
			boolean converted = false;
			for (ReferenceContract reference : references) {
				if (combinedPredicate.test(reference)) {
					if (converted) {
						referenceBundle.upsertDuplicateReference(reference, true);
					} else if (firstReference == null) {
						firstReference = reference;
						referenceBundle.upsertWithDuplicateReferenceConversion(
							reference, rk -> getReference(rk).orElseThrow(), true
						);
					} else {
						// we have more than one reference - we need to convert the first one as well
						referenceBundle.convertToDuplicateReference(reference, firstReference, true);
						converted = true;
					}
				}
			}
		}
		this.baseReferences.getNonDuplicatedReferences(referenceName)
			.filter(combinedPredicate)
			.forEach(referenceBundle::upsertNonDuplicateReference);
	}

	/**
	 * Resolves the list of mutations for a reference identified by the given business {@link ReferenceKey}.
	 *
	 * The top-level mutation index groups mutations by business key, while the inner map disambiguates
	 * duplicates using an internal primary key. This helper selects the correct inner list using the
	 * following rules:
	 * - If the reference key already contains a known internal primary key, the corresponding bucket is returned.
	 * - If the internal primary key is unknown but there is exactly one bucket, that single bucket is returned.
	 * - Otherwise, the reference allows duplicates and the target bucket cannot be uniquely determined, so a
	 * {@link ReferenceAllowsDuplicatesException} is thrown.
	 *
	 * @param referenceKey non-null business reference key (may or may not contain internal primary key)
	 * @param mutations    non-null map of buckets keyed by internal primary key
	 * @return non-null list of mutations for the resolved reference instance
	 * @throws ReferenceAllowsDuplicatesException when multiple candidates exist and no internal primary key
	 *                                            is available to disambiguate
	 */
	@Nonnull
	private List<ReferenceMutation<?>> getReferenceMutationsByReferenceKey(
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Map<Integer, List<ReferenceMutation<?>>> mutations,
		@Nonnull Operation operation
	) {
		if (referenceKey.isUnknownReference()) {
			if (mutations.size() == 1) {
				return mutations.values().iterator().next();
			} else {
				throw new ReferenceAllowsDuplicatesException(
					referenceKey.referenceName(), this.entitySchema, operation);
			}
		} else {
			final List<ReferenceMutation<?>> foundChangeSet = mutations.get(referenceKey.internalPrimaryKey());
			return foundChangeSet == null ? Collections.emptyList() : foundChangeSet;
		}
	}

	/**
	 * Retrieves or creates a map containing lists of reference mutations associated with the given reference key.
	 * If the reference key contains an internal primary key, a new key without the internal primary key is used.
	 *
	 * @param referenceKey the reference key for which mutations are being fetched or initialized
	 * @return a map containing lists of reference mutations associated with the provided or derived reference key
	 */
	@Nonnull
	private Map<Integer, List<ReferenceMutation<?>>> getReferenceMutationsForKey(@Nonnull ReferenceKey referenceKey) {
		if (this.referenceMutations == null) {
			this.referenceMutations = CollectionUtils.createHashMap(16);
		}
		// the top level index must contain ReferenceKeys without internalPrimaryKey
		return this.referenceMutations.computeIfAbsent(
			referenceKey.isUnknownReference() ?
				referenceKey :
				new ReferenceKey(referenceKey.referenceName(), referenceKey.primaryKey()),
			k -> CollectionUtils.createHashMap(16)
		);
	}

	/**
	 * Checks whether the removal can identify the intended rows before changing pending mutations.
	 *
	 * @param referenceKey the key of the reference to be removed
	 * @param allowRemovingAllDuplicates whether an incomplete key may remove every matching row
	 * @throws ContextMissingException if the reference context is missing
	 * @throws ReferenceAllowsDuplicatesException if the removal requires a complete key
	 */
	private void checkReferenceRemoval(@Nonnull ReferenceKey referenceKey, boolean allowRemovingAllDuplicates) {
		final String referenceName = referenceKey.referenceName();
		assertReferenceAvailableAndMatchPredicate(referenceName);

		if (!allowRemovingAllDuplicates && referenceKey.isUnknownReference()) {
			final boolean schemaAllowsDuplicates = getReferenceSchemaContract(referenceName)
				.map(ReferenceSchemaContract::getCardinality)
				.map(Cardinality::allowsDuplicates)
				.orElse(false);
			final Map<Integer, List<ReferenceMutation<?>>> pending = this.referenceMutations == null ?
				null : this.referenceMutations.get(referenceKey);
			if (schemaAllowsDuplicates || (pending != null && pending.size() > 1)) {
				throw new ReferenceAllowsDuplicatesException(referenceName, this.entitySchema, Operation.WRITE);
			}
		}
	}

	/**
	 * Removes matching rows and their pending edits after the caller validates the removal.
	 *
	 * @param referenceKey the validated key of the reference to be removed
	 */
	private void removeReferenceInternal(@Nonnull ReferenceKey referenceKey) {
		final String referenceName = referenceKey.referenceName();
		final int referencedPrimaryKey = referenceKey.primaryKey();
		final ReferenceKey genericReferenceKey = referenceKey.isUnknownReference() ?
			referenceKey : new ReferenceKey(referenceName, referencedPrimaryKey);

		final Map<Integer, List<ReferenceMutation<?>>> pending = this.referenceMutations == null ?
			null : this.referenceMutations.get(genericReferenceKey);
		Map<Integer, List<ReferenceMutation<?>>> discardedMutations = null;
		if (pending != null && !pending.isEmpty()) {
			if (referenceKey.isUnknownReference()) {
				discardedMutations = this.referenceMutations.remove(genericReferenceKey);
			} else {
				final int internalPrimaryKey = referenceKey.internalPrimaryKey();
				final List<ReferenceMutation<?>> singleReferenceMutations = pending.remove(internalPrimaryKey);
				if (singleReferenceMutations != null && !singleReferenceMutations.isEmpty()) {
					discardedMutations = Map.of(internalPrimaryKey, singleReferenceMutations);
				}
			}
		}
		boolean removed = discardedMutations != null;

		// an incomplete reference key may match multiple duplicates of the very same business key
		List<ReferenceContract> formerReferences = null;
		for (ReferenceContract theReference : this.baseReferences.getReferencesWithoutSchemaCheck(referenceKey)) {
			if (
				theReference.exists() &&
					this.referencePredicate.test(theReference) &&
					(
						referenceKey.isUnknownReference() ||
							referenceKey.internalPrimaryKey() == theReference.getReferenceKey().internalPrimaryKey()
					)
			) {
				if (formerReferences == null) {
					formerReferences = new ArrayList<>(2);
				}
				formerReferences.add(theReference);
				// if the reference was part of the previous entity version we build upon, remove it as-well
				final ReferenceKey completeReferenceKey = theReference.getReferenceKey();
				getReferenceMutationsForKey(referenceKey)
					.put(
						completeReferenceKey.internalPrimaryKey(),
						Collections.singletonList(
							new RemoveReferenceMutation(completeReferenceKey)
						)
					);
				addReferenceToRemoved(completeReferenceKey);
				removed = true;
			}
		}

		// we need to update reference bundle keys as-well
		if (removed) {
			this.memoizedReferences = null;
			final BuilderReferenceBundle referenceBundle = getReferenceBundleForUpdate(referenceName, 8);
			if (referenceBundle.isInitialized()) {
				boolean bundleUpdated = false;
				if (discardedMutations != null) {
					for (Entry<Integer, List<ReferenceMutation<?>>> discarded : discardedMutations.entrySet()) {
						// each discarded queue either updates one of the removed base references, or creates
						// a brand-new reference that has no counterpart in the base entity at all
						removeReferenceFromBundle(
							referenceBundle,
							applyDiscardedMutations(
								referenceBundle,
								discarded.getValue(),
								findByInternalPrimaryKey(formerReferences, discarded.getKey())
							)
						);
						bundleUpdated = true;
					}
				}
				if (formerReferences != null) {
					for (ReferenceContract formerReference : formerReferences) {
						// references with a discarded queue were already removed in their mutated state above
						if (
							discardedMutations == null ||
								!discardedMutations.containsKey(
									formerReference.getReferenceKey().internalPrimaryKey()
								)
						) {
							removeReferenceFromBundle(referenceBundle, formerReference);
							bundleUpdated = true;
						}
					}
				}
				// every removed reference must disappear from the bundle - otherwise its representative
				// attributes keep occupying the slot and the very same reference cannot be added again
				Assert.isPremiseValid(
					bundleUpdated,
					"The reference bundle must be updated whenever a reference was removed!"
				);
			}
		} else {
			throw new InvalidMutationException(
				"There's no reference of a type `" + referenceName + "` and primary key `" + referencedPrimaryKey + "`!"
			);
		}
	}

	/**
	 * Applies the discarded mutations to resolve the row's complete key for removal.
	 *
	 * @param referenceBundle    the bundle providing the attribute types the mutations are evaluated against
	 * @param discardedMutations the mutation queue of a single reference discarded by the removal,
	 *                           must not be null
	 * @param formerReference    the reference the mutations were built upon, null when the mutations created
	 *                           a brand-new reference that has no counterpart in the base entity
	 * @return the reference after applying the discarded mutations
	 */
	@Nonnull
	private ReferenceContract applyDiscardedMutations(
		@Nonnull BuilderReferenceBundle referenceBundle,
		@Nonnull List<ReferenceMutation<?>> discardedMutations,
		@Nullable ReferenceContract formerReference
	) {
		ReferenceContract updatedReference = formerReference;
		for (ReferenceMutation<?> discardedMutation : discardedMutations) {
			updatedReference = discardedMutation.mutateLocal(
				this.entitySchema, updatedReference, referenceBundle.getAttributeTypes()
			);
		}
		Assert.isPremiseValid(
			updatedReference != null,
			"We always expect updated reference to be non-null after applying discarded mutations!"
		);
		return updatedReference;
	}

	/**
	 * Looks up the reference carrying the passed internal primary key among the references the removal
	 * matched in the base entity.
	 *
	 * @param references         the matched base references, null when the removal matched none of them
	 * @param internalPrimaryKey the internal primary key to look for
	 * @return the matching reference, or null when the key belongs to a reference that was created solely
	 * by this builder and thus has no counterpart in the base entity
	 */
	@Nullable
	private static ReferenceContract findByInternalPrimaryKey(
		@Nullable List<ReferenceContract> references,
		int internalPrimaryKey
	) {
		if (references != null) {
			for (int i = 0; i < references.size(); i++) {
				final ReferenceContract reference = references.get(i);
				if (reference.getReferenceKey().internalPrimaryKey() == internalPrimaryKey) {
					return reference;
				}
			}
		}
		return null;
	}

	/**
	 * Removes a registered row from the bundle using its internal key.
	 *
	 * @param referenceBundle the bundle to remove the reference from, must not be null
	 * @param reference       the reference to remove, must not be null
	 */
	private static void removeReferenceFromBundle(
		@Nonnull BuilderReferenceBundle referenceBundle,
		@Nonnull ReferenceContract reference
	) {
		referenceBundle.removeRowIfPresent(reference.getReferenceKey());
	}

	/**
	 * Adds a given reference key to the collection of removed references.
	 *
	 * @param referenceKey the reference key to be added to the removed references collection; must not be null
	 */
	private void addReferenceToRemoved(@Nonnull ReferenceKey referenceKey) {
		if (this.removedReferences == null) {
			this.removedReferences = new HashSet<>(4);
		}
		this.removedReferences.add(
			new FullyComparableReferenceKey(referenceKey)
		);
	}

	/**
	 * Applies queued mutations to a reference for a local read.
	 * For an undeclared reference, it resolves the insert cardinality from the rows in the local bundle.
	 *
	 * @param reference The original reference to be mutated, can be null.
	 * @param mutations The list of mutations to be applied to the reference, must not be null.
	 * @return The mutated reference, potentially wrapped in a decorator if validation occurs and passes.
	 * May return null if the input reference is null and no valid reference is created.
	 */
	@Nullable
	private ReferenceContract evaluateReferenceMutations(
		@Nullable ReferenceContract reference,
		@Nonnull List<ReferenceMutation<?>> mutations
	) {
		ReferenceContract mutatedReference = reference;
		BuilderReferenceBundle referenceBundle = null;
		String lastReferenceName = null;
		for (ReferenceMutation<?> mutation : mutations) {
			final String mutationReferenceName = mutation.getReferenceKey().referenceName();
			referenceBundle = referenceBundle == null || !Objects.equals(lastReferenceName, mutationReferenceName) ?
				getReferenceBundleForUpdate(mutationReferenceName, 8) :
				referenceBundle;
			lastReferenceName = mutationReferenceName;
			final ReferenceMutation<?> lookupMutation;
			if (mutation instanceof InsertReferenceMutation insert &&
				this.entitySchema.getReference(mutationReferenceName).isEmpty()) {
				// A local read needs the cardinality the insert will carry for this undeclared reference.
				final ReferenceSchemaContract schema = getReferenceSchemaOrThrowException(mutationReferenceName);
				final Cardinality declared = insert.getReferenceCardinality();
				final Cardinality lookup = canWidenCardinality(this.entitySchema, schema) ?
					resolveInsertCardinality(
						this.entitySchema, schema, declared, referenceBundle.count(), referenceBundle.hasDuplicates()
					) : declared;
				lookupMutation = lookup != null && lookup != declared ? insert.withCardinality(lookup) : insert;
			} else {
				lookupMutation = mutation;
			}
			mutatedReference = lookupMutation.mutateLocal(
				this.entitySchema, mutatedReference, referenceBundle.getAttributeTypes());
		}
		return mutatedReference != null && mutatedReference.differsFrom(reference) ?
			mutatedReference :
			reference;
	}

	/**
	 * Retrieves the reference schema associated with the specified reference name.
	 * If the schema is not found, an exception is thrown.
	 *
	 * @param referenceName the name of the reference whose schema is to be retrieved
	 * @return the reference schema associated with the given reference name
	 * @throws ReferenceNotKnownException if no reference schema is found for the specified reference name
	 */
	@Nonnull
	private ReferenceSchemaContract getReferenceSchemaOrThrowException(@Nonnull String referenceName) {
		return getReferenceSchemaContract(referenceName)
			.orElseThrow(() -> new ReferenceNotKnownException(referenceName));
	}

	/**
	 * Retrieves an existing ReferenceSchemaContract for the specified reference name, or creates
	 * an implicit schema if none exists.
	 *
	 * @param referenceName        the name of the reference to retrieve or create the schema for; must not be null
	 * @param referencedEntityType the type of the entity being referenced; must not be null
	 * @param cardinality          the cardinality that defines the relationship; must not be null
	 * @return the existing ReferenceSchemaContract or a newly created implicit schema
	 * @throws ReferenceNotKnownException if the reference cannot be located and cannot be created implicitly
	 */
	@Nonnull
	private ReferenceSchemaContract getReferenceSchemaOrCreateImplicit(
		@Nonnull String referenceName,
		@Nullable String referencedEntityType,
		@Nullable Cardinality cardinality
	) throws ReferenceNotKnownException {
		return getReferenceSchemaContract(referenceName)
			.orElseGet(
				() -> {
					if (referencedEntityType == null || cardinality == null) {
						throw new ReferenceNotKnownException(referenceName);
					}
					final ReferenceSchema implicit = ReferencesBuilder.createImplicitSchema(
						this.entitySchema, referenceName, referencedEntityType, cardinality, null
					);
					cacheLocalSchema(referenceName, implicit);
					return implicit;
				}
			);
	}

	/**
	 * Caches the provided reference schema locally by its reference name.
	 *
	 * @param referenceName   the unique name identifying the reference schema; must not be null
	 * @param referenceSchema the reference schema contract to be cached; must not be null
	 */
	private void cacheLocalSchema(
		@Nonnull String referenceName,
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		if (this.localReferenceSchemas == null) {
			this.localReferenceSchemas = new HashMap<>(4);
		}
		this.localReferenceSchemas.put(referenceName, referenceSchema);
	}

	/**
	 * Retrieves or initializes an {@link BuilderReferenceBundle} for a given reference name.
	 * If the reference bundle for the specified reference name does not already exist, it creates
	 * a new one with the provided expected count and stores it in the map.
	 *
	 * @param referenceName the name of the reference to retrieve or initialize the bundle for
	 * @param expectedCount the initial count expected for the reference bundle, used if creating a new bundle
	 * @return the {@link BuilderReferenceBundle} associated with the specified reference name
	 */
	@Nonnull
	private BuilderReferenceBundle getReferenceBundleForUpdate(@Nonnull String referenceName, int expectedCount) {
		if (this.referenceBundles == null) {
			this.referenceBundles = CollectionUtils.createHashMap(
				Math.max(8, this.entitySchema.getReferences().size()));
		}
		return this.referenceBundles.computeIfAbsent(
			referenceName,
			k -> new BuilderReferenceBundle(expectedCount)
		);
	}

	/**
	 * Retrieves the reference schema associated with the given reference name.
	 *
	 * @param referenceName The name of the reference for which the schema is requested. Must not be null.
	 * @return An {@link Optional} containing the {@link ReferenceSchemaContract} if found, or an empty {@link Optional} if not found.
	 */
	@Nonnull
	private Optional<ReferenceSchemaContract> getReferenceSchemaContract(@Nonnull String referenceName) {
		return Optional
			.ofNullable(this.localReferenceSchemas)
			.map(it -> it.get(referenceName))
			.or(() -> this.entitySchema.getReference(referenceName))
			.or(
				() -> {
					final Collection<ReferenceContract> references = this.baseReferences.getReferences();
					for (ReferenceContract reference : references) {
						if (reference.exists() && reference.getReferenceName().equals(
							referenceName)) {
							cacheLocalSchema(referenceName, reference.getReferenceSchemaOrThrow());
							return reference.getReferenceSchema();
						}
					}
					return empty();
				}
			);
	}

	/**
	 * Ensures that the specified reference is available and satisfies the predicate condition.
	 * Throws an exception if the reference is not available or does not match the expected criteria.
	 *
	 * @param referenceName the name of the reference to be validated; must not be null
	 */
	private void assertReferenceAvailableAndMatchPredicate(@Nonnull String referenceName) {
		if (!referencesAvailable(referenceName)) {
			throw ContextMissingException.referenceContextMissing(referenceName);
		}
		Assert.isTrue(
			this.referencePredicate.isReferenceRequested(referenceName),
			"References were not fetched and cannot be updated. Please enrich the entity first or load it with the references."
		);
	}

	/**
	 * Represents alternative to {@link ReferenceKey} that implements full comparison including internalPrimaryKey.
	 *
	 * @param referenceName      the name of the reference to be validated; must not be null
	 * @param primaryKey         the primary key of the referenced entity; must not be negative
	 * @param internalPrimaryKey the internal primary key of the referenced entity; must not be negative
	 */
	private record FullyComparableReferenceKey(
		@Nonnull String referenceName,
		int primaryKey,
		int internalPrimaryKey
	) {

		private FullyComparableReferenceKey(@Nonnull ReferenceKey referenceKey) {
			this(referenceKey.referenceName(), referenceKey.primaryKey(), referenceKey.internalPrimaryKey());
			Assert.isPremiseValid(!referenceKey.isUnknownReference(), "The primary key must be known!");
		}

	}

}
