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

package io.evitadb.api.requestResponse.data.mutation;

import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.requestResponse.data.mutation.associatedData.UpsertAssociatedDataMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.structure.Entity;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.mutation.conflict.CollectionConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictGenerationContext;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.EntityConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.EntityResidualConflictKey;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.Immutable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serializable;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Mutations implementing this interface are top-level mutations that group all {@link LocalMutation} that target same
 * entity. This mutation atomically updates single {@link Entity} in evitaDB.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Immutable
@ThreadSafe
public non-sealed interface EntityMutation extends CatalogBoundMutation {

	/**
	 * Default implementation of the entity builder retrieves all local mutations, filters those that implement
	 * {@link SchemaEvolvingLocalMutation} and calls back their implementation of
	 * {@link SchemaEvolvingLocalMutation#verifyOrEvolveSchema(CatalogSchemaContract, EntitySchemaBuilder)}.
	 *
	 * Because there may be multiple mutations that target the same schema settings, concept of skipToken is introduced
	 * that allows repeated schema checks to be skipped. Attribute and associated data upserts verify every value,
	 * including mutations that share the same token. A repeated reference insert is verified again
	 * when it requests a wider cardinality than the current schema.
	 *
	 * @param catalogSchema the catalog schema used for validation
	 * @param entitySchema the entity schema used for validation
	 * @param localMutations the local mutations to verify
	 * @return the required schema mutations, or empty when the schema needs no change
	 * @throws InvalidMutationException when a mutation violates the schema
	 */
	@Nonnull
	static Optional<LocalEntitySchemaMutation[]> verifyOrEvolveSchema(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull SealedEntitySchema entitySchema,
		@Nonnull Collection<? extends LocalMutation<?, ?>> localMutations
	) throws InvalidMutationException {
		final Set<Serializable> skipList = new HashSet<>(16);
		final EntitySchemaBuilder entitySchemaBuilder = entitySchema.openForWrite();
		for (LocalMutation<?, ?> localMutation : localMutations) {
			if (localMutation instanceof final SchemaEvolvingLocalMutation<?, ?> evolvingMutation) {
				final Serializable skipToken = evolvingMutation.getSkipToken(catalogSchema, entitySchemaBuilder);
				if (skipList.add(skipToken) ||
					evolvingMutation instanceof UpsertAssociatedDataMutation ||
					evolvingMutation instanceof UpsertAttributeMutation) {
					evolvingMutation.verifyOrEvolveSchema(catalogSchema, entitySchemaBuilder);
				} else if (evolvingMutation instanceof InsertReferenceMutation insert) {
					// A later insert can widen the same reference even when its skip token has already been seen.
					final Cardinality requested = insert.getReferenceCardinality();
					if (requested != null) {
						final ReferenceSchemaContract referenceSchema = entitySchemaBuilder
							.getReferenceOrThrowException(insert.getReferenceKey().referenceName());
						if (requested.isWiderThan(referenceSchema.getCardinality())) {
							insert.verifyOrEvolveSchema(catalogSchema, entitySchemaBuilder);
						}
					}
				}
			}
		}
		return entitySchemaBuilder.toMutation()
			.map(ModifyEntitySchemaMutation::getSchemaMutations);
	}

	/**
	 * Generates a stream of {@link ConflictKey} objects based on the provided parameters. The method collects
	 * conflict keys from the specified local mutations and appends additional conflict keys if any mutation fails
	 * to produce a key and relevant conflict policies are applied. Under {@link ConflictPolicy#ENTITY} the
	 * appended key is not always the full {@link EntityConflictKey}: a forced creation emits the full key (it
	 * contends on the entity's very existence, which subsumes every carved-out item), while a missing granular
	 * key on its own only emits the finer {@link EntityResidualConflictKey} for the entity's shared surface.
	 *
	 * @param entityType       the type of the entity for which the conflict keys are generated, must not be null
	 * @param entityPrimaryKey the primary key of the entity, may be null
	 * @param localMutations   the list of local mutations to process, must not be null
	 * @param expects          the entity-existence expectation of the owning mutation; a forced creation
	 *                         ({@link EntityExistence#MUST_NOT_EXIST}) contends on the entity's very
	 *                         existence and therefore always emits the coarse entity/collection key
	 * @param context          the conflict generation context to use during processing, must not be null
	 * @return a stream of {@link ConflictKey} objects representing the resolved conflict keys
	 */
	@Nonnull
	static Stream<ConflictKey> getConflictKeyStream(
		@Nonnull String entityType,
		@Nullable Integer entityPrimaryKey,
		@Nonnull List<? extends LocalMutation<?, ?>> localMutations,
		@Nonnull EntityExistence expects,
		@Nonnull ConflictGenerationContext context
	) {
		final Stream.Builder<ConflictKey> keys = Stream.builder();
		boolean atLeastOneKeyMissing = false;

		for (LocalMutation<?, ?> localMutation : localMutations) {
			boolean keyAdded = false;

			// Avoid lambda and AtomicBoolean: iterate directly
			final Iterator<ConflictKey> it = localMutation.collectConflictKeys(context).iterator();
			while (it.hasNext()) {
				keys.add(it.next());
				keyAdded = true;
			}

			atLeastOneKeyMissing = atLeastOneKeyMissing || !keyAdded;
			// Collect schema claims after deciding whether the write needs a policy fallback.
			if (localMutation instanceof InsertReferenceMutation insert) {
				context.collectReferenceCardinalityKeys(insert.getReferenceKey(), keys);
			}
		}

		// Add the coarse fallback key when either (a) some mutation produced no granular key, or
		// (b) this is a forced creation (MUST_NOT_EXIST): two concurrent creations of the same
		// primary key contend on the entity's very existence even when they touch disjoint fields
		// and each emit only granular keys, so a fully-granular creation must still surface the
		// entity-level conflict. NONE policy still emits nothing (coarsePolicy yields neither ENTITY nor COLLECTION),
		// preserving the opt-out. Under ENTITY policy the fallback key itself is split: a forced creation
		// contends on the entity's very existence, which already subsumes every carved-out item, so the full
		// entity key is emitted; otherwise the fallback is triggered solely by a missing granular key, meaning
		// some mutation only touched the entity's shared, non-carved-out surface, so the finer residual key is
		// emitted instead — it still conflicts with another shared-surface writer, but no longer with a writer
		// of a disjoint carved-out item.
		if (atLeastOneKeyMissing || expects == EntityExistence.MUST_NOT_EXIST) {
			final ConflictPolicy coarsePolicy = context.coarsePolicy();
			if (entityPrimaryKey == null) {
				if (coarsePolicy == ConflictPolicy.COLLECTION) {
					keys.add(new CollectionConflictKey(entityType));
				}
			} else if (coarsePolicy == ConflictPolicy.ENTITY) {
				if (expects == EntityExistence.MUST_NOT_EXIST) {
					keys.add(new EntityConflictKey(entityType, entityPrimaryKey));
				} else {
					keys.add(new EntityResidualConflictKey(entityType, entityPrimaryKey));
				}
			} else if (coarsePolicy == ConflictPolicy.COLLECTION) {
				keys.add(new CollectionConflictKey(entityType));
			}
		}

		if (expects != EntityExistence.MUST_EXIST) {
			context.collectCreationCardinalityKeys(keys);
		}
		return keys.build();
	}

	/**
	 * Returns {@link Entity#getType()} of the entity this mutation targets.
	 */
	@Nonnull
	String getEntityType();

	/**
	 * Returns {@link Entity#getPrimaryKey()} of the entity this mutation targets.
	 *
	 * @return may return NULL only in case mutation can setup brand new entity
	 */
	@Nullable
	Integer getEntityPrimaryKey();

	/**
	 * Returns enum value represents expectations whether the entity should already exist.
	 */
	@Nonnull
	EntityExistence expects();

	/**
	 * Entity mutation is expected to apply changes in the schema that are required by {@link SchemaEvolvingLocalMutation}
	 * present in this entity mutation.
	 *
	 * @param catalogSchema to check entity against
	 * @param entitySchema to check entity against
	 * @param entityCollectionEmpty TRUE if entire collection is empty
	 */
	@Nonnull
	Optional<LocalEntitySchemaMutation[]> verifyOrEvolveSchema(
		@Nonnull SealedCatalogSchema catalogSchema,
		@Nonnull SealedEntitySchema entitySchema,
		boolean entityCollectionEmpty
	);

	/**
	 * Returns entity with applied mutation.
	 */
	@Nonnull
	Entity mutate(@Nonnull EntitySchemaContract entitySchema, @Nullable Entity entity);

	/**
	 * Returns collection of all local mutations that modify this entity.
	 */
	@Nonnull
	List<? extends LocalMutation<?, ?>> getLocalMutations();

	/**
	 * Contains set of all possible expected states for the entity.
	 */
	enum EntityExistence {
		MUST_NOT_EXIST,
		MAY_EXIST,
		MUST_EXIST
	}
}
