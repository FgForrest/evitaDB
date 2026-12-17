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

package io.evitadb.api.requestResponse.schema.mutation.catalog;

import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.api.requestResponse.mutation.MutationPredicate;
import io.evitadb.api.requestResponse.mutation.conflict.CatalogConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.CollectionConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictGenerationContext;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.EntitySchemaConflictKey;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.builder.InternalSchemaBuilderHelper;
import io.evitadb.api.requestResponse.schema.dto.EntitySchemaProvider;
import io.evitadb.api.requestResponse.schema.mutation.CatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.CombinableCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.EntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.NamedSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.ReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaRelatedEntityGroupMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaRelatedEntityMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaBucketedMutation;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.CollectionUtils;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.Immutable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serial;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Mutation is a holder for a set of {@link EntitySchemaMutation} that affect a single entity schema within
 * the {@link CatalogSchemaContract}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@ThreadSafe
@Immutable
@EqualsAndHashCode
public class ModifyEntitySchemaMutation
	implements CombinableCatalogSchemaMutation, EntitySchemaMutation, InternalSchemaBuilderHelper,
	CatalogSchemaMutation, NamedSchemaMutation {
	@Serial private static final long serialVersionUID = 7843689721519035513L;
	/**
	 * Name of the entity type (i.e., the entity schema name) that is affected by this mutation.
	 */
	@Getter @Nonnull private final String name;
	@Nonnull @Getter private final LocalEntitySchemaMutation[] schemaMutations;

	public ModifyEntitySchemaMutation(@Nonnull String name, @Nonnull LocalEntitySchemaMutation... schemaMutations) {
		this.name = name;
		this.schemaMutations = schemaMutations;
	}

	@Nullable
	@Override
	public MutationCombinationResult<LocalCatalogSchemaMutation> combineWith(
		@Nonnull CatalogSchemaContract currentCatalogSchema, @Nonnull LocalCatalogSchemaMutation existingMutation
	) {
		if (existingMutation instanceof ModifyEntitySchemaMutation modifyEntitySchemaMutation &&
			this.name.equals(modifyEntitySchemaMutation.getName())
		) {
			// the existing mutation was collected first - its changes are the base the newer changes combine with
			final LocalEntitySchemaMutation[] existingSchemaMutations = modifyEntitySchemaMutation.getSchemaMutations();
			final List<LocalEntitySchemaMutation> mutations = new ArrayList<>(
				existingSchemaMutations.length + this.schemaMutations.length
			);
			mutations.addAll(Arrays.asList(existingSchemaMutations));
			final MutationImpact updated = addMutations(
				currentCatalogSchema,
				currentCatalogSchema.getEntitySchemaOrThrowException(this.name),
				mutations,
				this.schemaMutations
			);
			if (updated != MutationImpact.NO_IMPACT) {
				final ModifyEntitySchemaMutation combinedMutation = new ModifyEntitySchemaMutation(
					this.name, mutations.toArray(LocalEntitySchemaMutation[]::new)
				);
				return new MutationCombinationResult<>(null, combinedMutation);
			} else {
				return null;
			}
		} else {
			return null;
		}
	}

	@Nullable
	@Override
	public CatalogSchemaWithImpactOnEntitySchemas mutate(
		@Nonnull CatalogSchemaContract catalogSchema, @Nonnull EntitySchemaProvider entitySchemaAccessor) {
		if (entitySchemaAccessor instanceof MutationEntitySchemaAccessor mutationEntitySchemaAccessor) {
			mutationEntitySchemaAccessor
				.getEntitySchema(this.name)
				.map(it -> mutate(catalogSchema, it))
				.ifPresentOrElse(
					mutationEntitySchemaAccessor::addUpsertedEntitySchema,
					() -> {
						throw new GenericEvitaInternalError("Entity schema not found: " + this.name);
					}
				);
		}
		// do nothing - we alter only the entity schema
		return new CatalogSchemaWithImpactOnEntitySchemas(
			catalogSchema
		);
	}

	@Nullable
	@Override
	public EntitySchemaContract mutate(
		@Nonnull CatalogSchemaContract catalogSchema, @Nullable EntitySchemaContract entitySchema
	) {
		EntitySchemaContract alteredSchema = entitySchema;
		for (EntitySchemaMutation schemaMutation : this.schemaMutations) {
			alteredSchema = schemaMutation.mutate(catalogSchema, alteredSchema);
		}
		return alteredSchema;
	}

	@Nonnull
	@Override
	public Operation operation() {
		return Operation.UPSERT;
	}

	@Nonnull
	@Override
	public String containerName() {
		return this.name;
	}

	/** Captures the collection edit and traverses its children under the same collection name. */
	@Nonnull
	@Override
	public Stream<ChangeCatalogCapture> toChangeCatalogCapture(
		@Nonnull MutationPredicate predicate,
		@Nonnull ChangeCaptureContent content,
		@Nullable String enclosingEntityType
	) {
		return CatalogSchemaMutation.concatWithChildMutations(
			CombinableCatalogSchemaMutation.super.toChangeCatalogCapture(predicate, content, enclosingEntityType),
			this.schemaMutations, this.name, predicate, content
		);
	}

	@Nonnull
	@Override
	public Stream<ConflictKey> collectConflictKeys(
		@Nonnull ConflictGenerationContext context
	) {
		// The mutation is applied again on the newest catalog, which may contain changes this transaction has not seen.
		// A concurrent change of a schema the mutation depends on must therefore conflict before WAL admission.
		final Stream.Builder<ConflictKey> keys = Stream.builder();
		keys.add(new CollectionConflictKey(this.name));
		CreateEntitySchemaMutation.nameVariantConflictKeys(this.name).forEach(keys);
		// Names of the references before this mutation, by the names given to them by its steps. References that are
		// created or removed on the way map to `null`.
		final Map<String, String> referenceOrigins = CollectionUtils.createHashMap(0);
		final Set<String> entityTypes = CollectionUtils.createLinkedHashSet(0);
		boolean dependencyUnknown = false;
		for (final LocalEntitySchemaMutation mutation : this.schemaMutations) {
			if (mutation instanceof ReferenceSchemaMutation referenceMutation) {
				final String referenceName = referenceMutation.getName();
				final String origin = referenceOrigins.getOrDefault(referenceName, referenceName);
				final ReferenceSchemaContract reference =
					origin == null ? null : context.findReferenceSchema(this.name, origin);
				collectSchemaDependencies(mutation, reference, context, entityTypes::add);
				if (mutation instanceof ModifyReferenceSchemaNameMutation rename) {
					referenceOrigins.put(referenceName, null);
					referenceOrigins.put(rename.getNewName(), origin);
				} else if (mutation instanceof CreateReferenceSchemaMutation ||
					mutation instanceof CreateReflectedReferenceSchemaMutation ||
					mutation instanceof RemoveReferenceSchemaMutation) {
					referenceOrigins.put(referenceName, null);
				} else if (!(mutation instanceof ModifyReferenceSchemaRelatedEntityMutation) &&
					!(mutation instanceof ModifyReferenceSchemaRelatedEntityGroupMutation)) {
					// those two name the collection themselves, any other change takes it from the reference
					dependencyUnknown |= origin != null && reference == null;
				}
			}
		}
		entityTypes.remove(this.name);
		for (final String entityType : entityTypes) {
			keys.add(new EntitySchemaConflictKey(entityType));
		}
		if (dependencyUnknown) {
			// The mutation comes from the write-ahead log and its reference has been renamed or removed since. The
			// collections it depended on cannot be determined any more, so it conflicts with everything.
			keys.add(new CatalogConflictKey(context.getCatalogName()));
		}
		return keys.build();
	}

	/**
	 * Names the managed collections whose schemas decide whether the mutation can be applied: the target and the group
	 * of a reference that is introduced or changed, and those of an existing reference that reads their attributes.
	 *
	 * @param mutation    one change of the schema of this collection
	 * @param reference   the original reference, if present before the batch
	 * @param context     gives access to the source of a reflected reference
	 * @param entityTypes receives the entity types, possibly repeatedly and including the changed collection
	 */
	private void collectSchemaDependencies(
		@Nonnull LocalEntitySchemaMutation mutation,
		@Nullable ReferenceSchemaContract reference,
		@Nonnull ConflictGenerationContext context,
		@Nonnull Consumer<String> entityTypes
	) {
		if (mutation instanceof CreateReflectedReferenceSchemaMutation reflection) {
			entityTypes.accept(reflection.getReferencedEntityType());
		} else if (mutation instanceof CreateReferenceSchemaMutation creation) {
			if (creation.isReferencedEntityTypeManaged()) {
				entityTypes.accept(creation.getReferencedEntityType());
			}
			if (creation.isReferencedGroupTypeManaged() && creation.getReferencedGroupType() != null) {
				entityTypes.accept(creation.getReferencedGroupType());
			}
		} else if (mutation instanceof ModifyReferenceSchemaRelatedEntityMutation target &&
			target.isReferencedEntityTypeManaged()) {
			entityTypes.accept(target.getReferencedEntityType());
		} else if (mutation instanceof ModifyReferenceSchemaRelatedEntityGroupMutation group &&
			group.isReferencedGroupTypeManaged()) {
			entityTypes.accept(group.getReferencedGroupType());
		} else if (!(mutation instanceof RemoveReferenceSchemaMutation) &&
			(reference instanceof ReflectedReferenceSchemaContract ||
				reference != null && mutation instanceof SetReferenceSchemaBucketedMutation)) {
			collectReferencedCollections(reference, context, entityTypes);
		}
	}

	/**
	 * Names the managed target and group of an existing reference.
	 *
	 * @param reference   the reference being changed
	 * @param context     gives access to the source of a reflected reference
	 * @param entityTypes receives the entity types
	 */
	private static void collectReferencedCollections(
		@Nonnull ReferenceSchemaContract reference,
		@Nonnull ConflictGenerationContext context,
		@Nonnull Consumer<String> entityTypes
	) {
		if (reference.isReferencedEntityTypeManaged()) {
			entityTypes.accept(reference.getReferencedEntityType());
		}
		// the group of a reflected reference is known only from its source until both are bound
		final ReferenceSchemaContract groupSource = isUnboundReflection(reference) ?
			context.findReferenceSchema(
				reference.getReferencedEntityType(),
				((ReflectedReferenceSchemaContract) reference).getReflectedReferenceName()
			) : reference;
		if (groupSource != null && !isUnboundReflection(groupSource) &&
			groupSource.isReferencedGroupTypeManaged() && groupSource.getReferencedGroupType() != null) {
			entityTypes.accept(groupSource.getReferencedGroupType());
		}
	}

	/**
	 * Tells whether the reference is a reflected one that is not bound to its source.
	 *
	 * @param reference the reference to examine
	 * @return true when its inherited properties cannot be read
	 */
	private static boolean isUnboundReflection(@Nonnull ReferenceSchemaContract reference) {
		return reference instanceof ReflectedReferenceSchemaContract reflection &&
			!reflection.isReflectedReferenceAvailable();
	}

	@Nonnull
	@Override
	public String toString() {
		return "Modify entity `" + this.name + "` schema:\n" +
			Arrays.stream(this.schemaMutations)
				.map(Object::toString)
				.collect(Collectors.joining(",\n"));
	}
}
