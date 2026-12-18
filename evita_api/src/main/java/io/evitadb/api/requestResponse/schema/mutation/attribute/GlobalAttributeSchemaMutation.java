/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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
import io.evitadb.api.exception.SortableAttributeCompoundSchemaException;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaValidator;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchemaProvider;
import io.evitadb.api.requestResponse.schema.mutation.AttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.CatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Interface with default method implementation, that contains shared logic for attribute schema modifications.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public interface GlobalAttributeSchemaMutation extends AttributeSchemaMutation, CatalogSchemaMutation {

	/**
	 * Looks up the existing global attribute in the catalog schema, applies the attribute-level mutation via
	 * {@link AttributeSchemaMutation#mutate(CatalogSchemaContract, AttributeSchemaContract, Class)}, and replaces
	 * the attribute in the catalog schema if it changed.
	 *
	 * The `entitySchemaMutation` parameter is propagated to entity schemas that reference the modified global
	 * attribute, ensuring they stay in sync with the catalog-level change.
	 *
	 * This helper cannot be a direct default for `mutate(CatalogSchemaContract, EntitySchemaProvider)` because
	 * `GlobalAttributeSchemaMutation` and `LocalCatalogSchemaMutation` are unrelated interfaces — implementing
	 * classes would get a compile error from inheriting conflicting defaults. Instead, standard implementations
	 * delegate to this helper in a one-liner.
	 */
	@Nullable
	default CatalogSchemaWithImpactOnEntitySchemas mutateGlobalAttributeSchema(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntitySchemaProvider entitySchemaAccessor,
		@Nonnull EntityAttributeSchemaMutation entitySchemaMutation
	) {
		Assert.isPremiseValid(catalogSchema != null, "Catalog schema is mandatory!");
		final GlobalAttributeSchemaContract existingAttributeSchema = catalogSchema.getAttribute(getName())
			.orElseThrow(() -> new InvalidSchemaMutationException(
				"The attribute `" + getName() + "` is not defined in catalog `" + catalogSchema.getName() + "` schema!"
			));

		final GlobalAttributeSchemaContract updatedAttributeSchema = Objects.requireNonNull(
			mutate(catalogSchema, existingAttributeSchema, GlobalAttributeSchemaContract.class)
		);
		return replaceAttributeIfDifferent(
			catalogSchema, existingAttributeSchema, updatedAttributeSchema, entitySchemaAccessor, entitySchemaMutation
		);
	}

	/**
	 * Replaces existing attribute schema with updated one but only when those schemas differ. Otherwise,
	 * the non-changed, original catalog schema is returned.
	 *
	 * The existing attribute is taken out by its own name, so a rename moves the attribute to the new name rather
	 * than adding it next to the original. A rename to a name another global attribute holds is refused, and so is a
	 * rename any entity schema using the attribute refuses - verified for all of them before the catalog schema
	 * changes. A type mutation is checked against every consumer's actual type before creating the cascade.
	 *
	 * @param catalogSchema the catalog schema containing the global attribute
	 * @param existingAttributeSchema the current global attribute
	 * @param updatedAttributeSchema the updated global attribute
	 * @param entitySchemaAccessor the provider of entity schemas using the attribute
	 * @param attributeSchemaMutation the mutation to propagate to those entity schemas
	 * @return the resulting catalog schema and any entity mutations it requires
	 * @throws InvalidSchemaMutationException when a rename is refused by the catalog or a consuming entity
	 * @throws SortableAttributeCompoundSchemaException when a consuming entity's compound cannot compare the new type
	 */
	@Nonnull
	default CatalogSchemaWithImpactOnEntitySchemas replaceAttributeIfDifferent(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull GlobalAttributeSchemaContract existingAttributeSchema,
		@Nonnull GlobalAttributeSchemaContract updatedAttributeSchema,
		@Nonnull EntitySchemaProvider entitySchemaAccessor,
		@Nonnull EntityAttributeSchemaMutation attributeSchemaMutation
	) {
		if (existingAttributeSchema.equals(updatedAttributeSchema)) {
			// we don't need to update entity schema - the attribute already contains the requested change
			return new CatalogSchemaWithImpactOnEntitySchemas(catalogSchema);
		} else {
			final String existingName = existingAttributeSchema.getName();
			final List<EntitySchemaContract> usingEntitySchemas =
				AttributeSchemaMutationVerifier.entitySchemasUsingGlobalAttribute(entitySchemaAccessor, existingName);
			if (!existingName.equals(updatedAttributeSchema.getName())) {
				AttributeSchemaMutationVerifier.verifyRenameInCatalog(
					catalogSchema, usingEntitySchemas, existingName, updatedAttributeSchema.getName()
				);
			} else if (attributeSchemaMutation instanceof ModifyAttributeSchemaTypeMutation) {
				for (final EntitySchemaContract entitySchema : usingEntitySchemas) {
					SortableAttributeCompoundSchemaValidator.checkGlobalTypeChange(
						entitySchema, existingName, updatedAttributeSchema.getType()
					);
				}
			}
			final ModifyEntitySchemaMutation[] entitySchemaMutations =
				new ModifyEntitySchemaMutation[usingEntitySchemas.size()];
			for (int i = 0; i < entitySchemaMutations.length; i++) {
				entitySchemaMutations[i] = new ModifyEntitySchemaMutation(
					usingEntitySchemas.get(i).getName(), attributeSchemaMutation
				);
			}
			return new CatalogSchemaWithImpactOnEntitySchemas(
				CatalogSchema._internalBuild(
					catalogSchema.version() + 1,
					catalogSchema.getName(),
					catalogSchema.getNameVariants(),
					catalogSchema.getDescription(),
					catalogSchema.getConflictResolution().orElse(null),
					catalogSchema.getCatalogEvolutionMode(),
					Stream.concat(
							catalogSchema.getAttributes()
								.values()
								.stream()
								.filter(it -> !existingName.equals(it.getName())),
							Stream.of(updatedAttributeSchema)
						)
						.collect(
							Collectors.toMap(
								AttributeSchemaContract::getName,
								Function.identity()
							)
						),
					catalogSchema.getFulltextLanguages(),
					catalogSchema.getFulltextResources(),
					catalogSchema.getFulltextAnalyzers(),
					entitySchemaAccessor
				),
				entitySchemaMutations
			);
		}
	}

}
