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

package io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound;

import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.EntitySortableAttributeCompoundSchema;
import io.evitadb.api.requestResponse.schema.dto.SortableAttributeCompoundSchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.utils.Assert;
import io.evitadb.utils.NamingConvention;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.Immutable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serial;

/**
 * Mutation is responsible for renaming an existing {@link SortableAttributeCompoundSchema} in {@link EntitySchemaContract}.
 * Mutation can be used for altering also the existing {@link SortableAttributeCompoundSchema} alone.
 * The mutation never combines with another one: a renamed name stands for two compounds in one pipeline, and a
 * second rename of the same name addresses a compound that no longer has it.
 *
 * The rename moves the compound to the new name and frees the old name. The renamed compound
 * gets the variants of its new name. The rename is refused with `InvalidSchemaMutationException` if the new name
 * or one of its variants conflicts with another compound of the entity or reference. A conflict with an attribute is
 * not judged here, because the mutation is also replayed: the session that applies the update refuses it with the
 * builder's error.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@ThreadSafe
@Immutable
@EqualsAndHashCode(callSuper = true)
public class ModifySortableAttributeCompoundSchemaNameMutation
	extends AbstractSortableAttributeCompoundSchemaMutation
	implements LocalEntitySchemaMutation, ReferenceSortableAttributeCompoundSchemaMutation {
	@Serial private static final long serialVersionUID = 836864915349561680L;
	@Getter @Nonnull private final String newName;

	public ModifySortableAttributeCompoundSchemaNameMutation(@Nonnull String name, @Nonnull String newName) {
		super(name);
		this.newName = newName;
	}

	/**
	 * Builds the compound with its new name and corresponding naming variants.
	 *
	 * @param entitySchema the entity owning the compound or the reference
	 * @param referenceSchema the reference owning the compound, or `null` for an entity compound
	 * @param existingSchema the compound being renamed
	 * @param <T> the compound schema type
	 * @return the compound under its new name
	 * @throws io.evitadb.exception.GenericEvitaInternalError when the existing compound is missing
	 */
	@Nullable
	@Override
	public <T extends SortableAttributeCompoundSchemaContract> T mutate(
		@Nonnull EntitySchemaContract entitySchema,
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nullable T existingSchema
	) {
		Assert.isPremiseValid(existingSchema != null, "Sortable attribute compound schema is mandatory!");
		if (referenceSchema == null) {
			//noinspection unchecked
			return (T) EntitySortableAttributeCompoundSchema._internalBuild(
				this.newName,
				NamingConvention.generate(this.newName),
				existingSchema.getDescription(),
				existingSchema.getDeprecationNotice(),
				existingSchema.getIndexedInScopes(),
				existingSchema.getAttributeElements()
			);
		} else {
			//noinspection unchecked
			return (T) SortableAttributeCompoundSchema._internalBuild(
				this.newName,
				NamingConvention.generate(this.newName),
				existingSchema.getDescription(),
				existingSchema.getDeprecationNotice(),
				existingSchema.getIndexedInScopes(),
				existingSchema.getAttributeElements()
			);
		}
	}

	@Nonnull
	@Override
	public EntitySchemaContract mutate(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nullable EntitySchemaContract entitySchema
	) {
		return mutateEntitySchema(entitySchema);
	}

	@Nullable
	@Override
	public ReferenceSchemaContract mutate(
		@Nonnull EntitySchemaContract entitySchema,
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nonnull ConsistencyChecks consistencyChecks
	) {
		return mutateReferenceSchema(entitySchema, referenceSchema);
	}

	@Nonnull
	@Override
	public Operation operation() {
		return Operation.UPSERT;
	}

	@Override
	public String toString() {
		return "Modify sortable attribute compound `" + this.name + "` schema: " +
			"newName='" + this.newName + '\'';
	}
}
