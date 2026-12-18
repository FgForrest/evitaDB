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

package io.evitadb.api.requestResponse.schema.mutation.attribute;

import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntityAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.builder.InternalSchemaBuilderHelper.MutationCombinationResult;
import io.evitadb.api.requestResponse.schema.dto.AttributeSchema;
import io.evitadb.api.requestResponse.schema.dto.EntityAttributeSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchemaProvider;
import io.evitadb.api.requestResponse.schema.dto.GlobalAttributeSchema;
import io.evitadb.api.requestResponse.schema.mutation.AttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.CatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.CombinableCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.CombinableLocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.utils.Assert;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.Immutable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serial;
import java.io.Serializable;

import static java.util.Optional.ofNullable;

/**
 * Mutation is responsible for setting value to a {@link AttributeSchemaContract#getType()}
 * in {@link EntitySchemaContract}.
 * Mutation can be used for altering also the existing {@link AttributeSchemaContract} or
 * {@link GlobalAttributeSchemaContract} alone.
 * Mutation implements {@link CombinableLocalEntitySchemaMutation} allowing to resolve conflicts with the same mutation
 * if the mutation is placed twice in the mutation pipeline.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@ThreadSafe
@Immutable
@EqualsAndHashCode(callSuper = true)
public class ModifyAttributeSchemaTypeMutation
	extends AbstractAttributeSchemaMutation
	implements EntityAttributeSchemaMutation, GlobalAttributeSchemaMutation, ReferenceAttributeSchemaMutation,
	CombinableLocalEntitySchemaMutation, CombinableCatalogSchemaMutation, CatalogSchemaMutation {
	@Serial private static final long serialVersionUID = -4704241145075202389L;
	@Nonnull @Getter private final Class<? extends Serializable> type;
	@Getter private final int indexedDecimalPlaces;

	/**
	 * Creates a mutation that changes an attribute's type and indexed decimal places.
	 *
	 * @param name the attribute name
	 * @param type the requested attribute type
	 * @param indexedDecimalPlaces the number of decimal places to index
	 * @throws InvalidSchemaMutationException when the requested type is unsupported
	 */
	public ModifyAttributeSchemaTypeMutation(
		@Nonnull String name,
		@Nonnull Class<? extends Serializable> type,
		int indexedDecimalPlaces
	) {
		super(name);
		if (!EvitaDataTypes.isSupportedAttributeType(type)) {
			throw new InvalidSchemaMutationException(
				"For attribute `" + name + "`, `" + type.getSimpleName() + "` is not a supported attribute type!"
			);
		}
		this.type = type;
		this.indexedDecimalPlaces = indexedDecimalPlaces;
	}

	@Nullable
	@Override
	public MutationCombinationResult<LocalCatalogSchemaMutation> combineWith(@Nonnull CatalogSchemaContract currentCatalogSchema, @Nonnull LocalCatalogSchemaMutation existingMutation) {
		if (existingMutation instanceof AttributeSchemaMutation theExistingMutation && this.name.equals(theExistingMutation.getName())) {
			if (existingMutation instanceof ModifyAttributeSchemaTypeMutation) {
				return new MutationCombinationResult<>(null, this);
			} else if (
				existingMutation instanceof SetAttributeSchemaFilterableMutation ||
					existingMutation instanceof SetAttributeSchemaSearchableMutation ||
					existingMutation instanceof SetAttributeSchemaSortableMutation
			) {
				// swap operations
				return new MutationCombinationResult<>(this, existingMutation);
			} else {
				return null;
			}
		} else {
			return null;
		}
	}

	@Nullable
	@Override
	public MutationCombinationResult<LocalEntitySchemaMutation> combineWith(
		@Nonnull CatalogSchemaContract currentCatalogSchema,
		@Nonnull EntitySchemaContract currentEntitySchema,
		@Nonnull LocalEntitySchemaMutation existingMutation
	) {
		if (existingMutation instanceof AttributeSchemaMutation theExistingMutation && this.name.equals(theExistingMutation.getName())) {
			if (existingMutation instanceof ModifyAttributeSchemaTypeMutation) {
				return new MutationCombinationResult<>(null, this);
			} else if (
				existingMutation instanceof SetAttributeSchemaFilterableMutation ||
					existingMutation instanceof SetAttributeSchemaSearchableMutation ||
					existingMutation instanceof SetAttributeSchemaSortableMutation ||
					existingMutation instanceof SetAttributeSchemaUniqueMutation ||
					existingMutation instanceof SetAttributeSchemaRepresentativeMutation
			) {
				// swap operations
				return new MutationCombinationResult<>(this, existingMutation);
			} else {
				return null;
			}
		} else {
			return null;
		}
	}

	@Nonnull
	@Override
	public <S extends AttributeSchemaContract> S mutate(@Nullable CatalogSchemaContract catalogSchema, @Nullable S attributeSchema, @Nonnull Class<S> schemaType) {
		Assert.isPremiseValid(attributeSchema != null, "Attribute schema is mandatory!");
		@SuppressWarnings("rawtypes")
		final Class newType = EvitaDataTypes.toWrappedForm(this.type);
		// the rebuild branches below carry the existing accelerators over verbatim, so the new type has to be checked
		// against them here - otherwise changing a `String` attribute that declares SUBSTRING to `Integer` would
		// silently produce a schema the accelerator's own contract forbids. A type change adds no accelerator, so no
		// check that looks at the accelerators a schema change adds would ever see the new type.
		verifyAcceleratorsApplicableToType(
			this.name, newType, attributeSchema.getAcceleratorsInScopes()
		);
		if (newType.equals(attributeSchema.getType()) && this.indexedDecimalPlaces == attributeSchema.getIndexedDecimalPlaces()) {
			return attributeSchema;
		} else if (attributeSchema instanceof GlobalAttributeSchemaContract globalAttributeSchema) {
			//noinspection unchecked
			return (S) GlobalAttributeSchema._internalBuild(
				this.name,
				globalAttributeSchema.getNameVariants(),
				globalAttributeSchema.getDescription(),
				globalAttributeSchema.getDeprecationNotice(),
				globalAttributeSchema.getUniquenessTypeInScopes(),
				globalAttributeSchema.getGlobalUniquenessTypeInScopes(),
				globalAttributeSchema.getFilterableInScopes(),
				globalAttributeSchema.getAcceleratorsInScopes(),
				globalAttributeSchema.getSearchableInScopes(),
				globalAttributeSchema.getSortableInScopes(),
				globalAttributeSchema.isLocalized(),
				globalAttributeSchema.isNullable(),
				globalAttributeSchema.isRepresentative(),
				newType,
				ofNullable(globalAttributeSchema.getDefaultValue())
					.map(it -> EvitaDataTypes.toTargetType(it, newType))
					.orElse(null),
				this.indexedDecimalPlaces,
				globalAttributeSchema.getConflictResolutionOverride(),
				globalAttributeSchema.getNormalization(),
				globalAttributeSchema.getAnalyzer(), globalAttributeSchema.getLengthPivot(),
				globalAttributeSchema.getSearchWeight()
			);
		} else if (attributeSchema instanceof EntityAttributeSchemaContract entityAttributeSchema) {
			//noinspection unchecked
			return (S) EntityAttributeSchema._internalBuild(
				this.name,
				entityAttributeSchema.getNameVariants(),
				entityAttributeSchema.getDescription(),
				entityAttributeSchema.getDeprecationNotice(),
				entityAttributeSchema.getUniquenessTypeInScopes(),
				entityAttributeSchema.getFilterableInScopes(),
				entityAttributeSchema.getAcceleratorsInScopes(),
				entityAttributeSchema.getSearchableInScopes(),
				entityAttributeSchema.getSortableInScopes(),
				entityAttributeSchema.isLocalized(),
				entityAttributeSchema.isNullable(),
				entityAttributeSchema.isRepresentative(),
				newType,
				ofNullable(entityAttributeSchema.getDefaultValue())
					.map(it -> EvitaDataTypes.toTargetType(it, newType))
					.orElse(null),
				this.indexedDecimalPlaces,
				entityAttributeSchema.getConflictResolutionOverride(),
				entityAttributeSchema.getNormalization(),
				entityAttributeSchema.getAnalyzer(), entityAttributeSchema.getLengthPivot(),
				entityAttributeSchema.getSearchWeight()
			);
		} else  {
			//noinspection unchecked
			return (S) AttributeSchema._internalBuild(
				this.name,
				attributeSchema.getNameVariants(),
				attributeSchema.getDescription(),
				attributeSchema.getDeprecationNotice(),
				attributeSchema.getUniquenessTypeInScopes(),
				attributeSchema.getFilterableInScopes(),
				attributeSchema.getAcceleratorsInScopes(),
				attributeSchema.getSearchableInScopes(),
				attributeSchema.getSortableInScopes(),
				attributeSchema.isLocalized(),
				attributeSchema.isNullable(),
				attributeSchema.isRepresentative(),
				newType,
				ofNullable(attributeSchema.getDefaultValue())
					.map(it -> EvitaDataTypes.toTargetType(it, newType))
					.orElse(null),
				this.indexedDecimalPlaces,
				attributeSchema.getConflictResolutionOverride(),
				attributeSchema.getNormalization(),
				attributeSchema.getAnalyzer(), attributeSchema.getLengthPivot(), attributeSchema.getSearchWeight()
			);
		}
	}

	@Nullable
	@Override
	public CatalogSchemaWithImpactOnEntitySchemas mutate(
		@Nonnull CatalogSchemaContract catalogSchema, @Nonnull EntitySchemaProvider entitySchemaAccessor
	) {
		return mutateGlobalAttributeSchema(catalogSchema, entitySchemaAccessor, this);
	}

	@Nonnull
	@Override
	public Operation operation() {
		return Operation.UPSERT;
	}

	@Override
	public String toString() {
		return "Modify attribute `" + this.name + "` schema: " +
			"type=" + this.type +
			", indexedDecimalPlaces=" + this.indexedDecimalPlaces;
	}

}
