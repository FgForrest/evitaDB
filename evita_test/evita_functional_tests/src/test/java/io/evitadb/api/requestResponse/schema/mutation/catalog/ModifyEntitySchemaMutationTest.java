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

import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.api.requestResponse.mutation.conflict.CollectionConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.CollectionNameVariantConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictGenerationContext;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.EntitySchemaConflictKey;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaEditor.CatalogSchemaBuilder;
import io.evitadb.api.requestResponse.schema.EntityAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.builder.InternalCatalogSchemaBuilder;
import io.evitadb.api.requestResponse.schema.builder.InternalSchemaBuilderHelper.MutationCombinationResult;
import io.evitadb.api.requestResponse.schema.dto.AttributeSchema;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.FulltextAnalyzerSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntityAttributeSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchemaProvider;
import io.evitadb.api.requestResponse.schema.mutation.CatalogSchemaMutation.CatalogSchemaWithImpactOnEntitySchemas;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaFilterableMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaUniqueMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.ModifyCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaRelatedEntityGroupMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaRelatedEntityMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaBucketedMutation;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.NamingConvention;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Tag;

import static java.util.Optional.of;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.SCHEMA;

/**
 * This test verifies {@link ModifyEntitySchemaMutation} class.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@DisplayName("ModifyEntitySchemaMutation")
@Tag(CONTRACT)
@Tag(SCHEMA)
class ModifyEntitySchemaMutationTest {

	@Nested
	@DisplayName("Combine with other mutations")
	class CombineWith {

		@Test
		@DisplayName("should combine with another mutation to same schema, keeping the existing changes first")
		void shouldCombineWithAnotherMutationToSameSchema() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"entityName",
				new SetAttributeSchemaUniqueMutation("someAttribute", AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION)
			);

			final CatalogSchemaContract catalogSchema = Mockito.mock(CatalogSchema.class);
			final MutationCombinationResult<LocalCatalogSchemaMutation> result = mutation.combineWith(
				catalogSchema,
				new ModifyEntitySchemaMutation(
					"entityName",
					new SetAttributeSchemaFilterableMutation("someAttribute", true)
				)
			);

			assertNull(result.origin());
			assertNotNull(result.current());
			assertEquals(1, result.current().length);

			// the existing mutation was collected first, so its changes stay first and the new ones apply after them
			final ModifyEntitySchemaMutation entitySchemaMutation = (ModifyEntitySchemaMutation) result.current()[0];
			assertEquals(2, entitySchemaMutation.getSchemaMutations().length);
			// the existing mutation was collected first, so its statement stays first
			assertInstanceOf(
				SetAttributeSchemaFilterableMutation.class, entitySchemaMutation.getSchemaMutations()[0]
			);
			assertInstanceOf(
				SetAttributeSchemaUniqueMutation.class, entitySchemaMutation.getSchemaMutations()[1]
			);
		}

		@Test
		@DisplayName("should keep the newer of two combined changes of the same property")
		void shouldKeepNewerOfTwoCombinedChangesOfSameProperty() {
			final EntitySchema entitySchema = EntitySchema._internalBuild("entityName");
			final CatalogSchema catalogSchema = CatalogSchema._internalBuild(
				"testCatalog",
				NamingConvention.generate("testCatalog"),
				null,
				EnumSet.allOf(CatalogEvolutionMode.class),
				new EntitySchemaProvider() {
					@Nonnull
					@Override
					public Collection<EntitySchemaContract> getEntitySchemas() {
						return List.of(entitySchema);
					}

					@Nonnull
					@Override
					public Optional<EntitySchemaContract> getEntitySchema(@Nonnull String entityType) {
						return entitySchema.getName().equals(entityType) ? Optional.of(entitySchema) : Optional.empty();
					}
				}
			);

			final CatalogSchemaBuilder builder = new InternalCatalogSchemaBuilder(catalogSchema)
				.withEntitySchema("entityName", entity -> entity.withDescription("first"))
				.withEntitySchema("entityName", entity -> entity.withDescription("second"));

			final LocalCatalogSchemaMutation[] emitted = builder.toMutation()
				.map(ModifyCatalogSchemaMutation::getSchemaMutations)
				.orElseThrow();
			assertEquals(1, emitted.length);
			// the server applies the emitted modification to the stored entity schema
			final EntitySchemaContract appliedSchema = ((ModifyEntitySchemaMutation) emitted[0]).mutate(
				catalogSchema, entitySchema
			);
			assertNotNull(appliedSchema);
			assertEquals("second", appliedSchema.getDescription());
		}

		@Test
		@DisplayName("should not combine with mutation to different schema")
		void shouldNotCombineWithAnotherMutationToDifferentSchema() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"entityName",
				new SetAttributeSchemaUniqueMutation("someAttribute", AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION)
			);

			final CatalogSchemaContract catalogSchema = Mockito.mock(CatalogSchema.class);
			final MutationCombinationResult<LocalCatalogSchemaMutation> result = mutation.combineWith(
				catalogSchema,
				new ModifyEntitySchemaMutation(
					"differentEntityName",
					new SetAttributeSchemaFilterableMutation("someAttribute", true)
				)
			);

			assertNull(result);
		}

		@Test
		@DisplayName("should not combine with different mutation type")
		void shouldNotCombineWithDifferentMutationType() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"entityName",
				new SetAttributeSchemaUniqueMutation("someAttribute", AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION)
			);
			final CatalogSchemaContract catalogSchema = Mockito.mock(CatalogSchema.class);
			final MutationCombinationResult<LocalCatalogSchemaMutation> result = mutation.combineWith(
				catalogSchema,
				new CreateEntitySchemaMutation("entityName")
			);
			assertNull(result);
		}
	}

	@Nested
	@DisplayName("Mutate catalog schema")
	class MutateCatalogSchema {

		/** Rebuilds an entity through the accessor with valid decimal ranking defaults. */
		@Test
		@DisplayName("should mutate entity via schema accessor")
		void shouldMutateCatalogSchema() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"entityName",
				new SetAttributeSchemaUniqueMutation("someAttribute", AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION)
			);
			final CatalogSchemaContract catalogSchema = Mockito.mock(CatalogSchema.class);
			Mockito.when(catalogSchema.version()).thenReturn(1);

			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchema.class);
			final EntityAttributeSchema attribute = Mockito.mock(EntityAttributeSchema.class);
			// the replacement takes the attribute out by its own name, which the contract never leaves null
			Mockito.doReturn("someAttribute").when(attribute).getName();
			Mockito.doReturn(Integer.class).when(attribute).getType();
			Mockito.doReturn(FulltextAnalyzerSchemaContract.TEXT).when(attribute).getAnalyzer();
			Mockito.doReturn(AttributeSchemaContract.DEFAULT_LENGTH_PIVOT).when(attribute).getLengthPivot();
			Mockito.doReturn(AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT).when(attribute).getSearchWeight();
			Mockito.doReturn(
				AttributeSchema.toUniquenessEnumMap(
					new ScopedAttributeUniquenessType[]{
						new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE)
					}
				)
			).when(attribute).getUniquenessTypeInScopes();

			Mockito.when(entitySchema.getAttribute("someAttribute")).thenReturn(of(attribute));
			Mockito.when(entitySchema.getName()).thenReturn("entityName");
			Mockito.when(entitySchema.version()).thenReturn(1);
			Mockito.when(catalogSchema.getEntitySchema("entityName")).thenReturn(of(entitySchema));

			final MutationEntitySchemaAccessor entitySchemaAccessor =
				new MutationEntitySchemaAccessor(catalogSchema);
			final CatalogSchemaWithImpactOnEntitySchemas result =
				mutation.mutate(catalogSchema, entitySchemaAccessor);
			final CatalogSchemaContract newCatalogSchema = result.updatedCatalogSchema();
			assertEquals(1, newCatalogSchema.version());

			final EntitySchemaContract updatedSchema =
				entitySchemaAccessor.getEntitySchema("entityName").orElseThrow();
			final EntityAttributeSchemaContract updatedAttribute =
				updatedSchema.getAttribute("someAttribute").orElseThrow();
			assertEquals(2, updatedSchema.version());
			assertEquals(
				AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION, updatedAttribute.getUniquenessType()
			);
		}

		@Test
		@DisplayName("should throw when entity schema not found")
		void shouldThrowWhenEntitySchemaNotFound() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"nonExistent",
				new SetAttributeSchemaFilterableMutation("attr", true)
			);
			final CatalogSchemaContract catalogSchema = Mockito.mock(CatalogSchema.class);
			final MutationEntitySchemaAccessor entitySchemaAccessor =
				new MutationEntitySchemaAccessor(catalogSchema);

			assertThrows(
				GenericEvitaInternalError.class,
				() -> mutation.mutate(catalogSchema, entitySchemaAccessor)
			);
		}
	}

	@Nested
	@DisplayName("Mutate entity schema")
	class MutateEntitySchema {

		/** Applies uniqueness changes to an entity whose attribute retains its decimal ranking default. */
		@Test
		@DisplayName("should apply schema mutations to entity schema")
		void shouldMutateEntitySchema() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"entityName",
				new SetAttributeSchemaUniqueMutation("someAttribute", AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION)
			);

			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchema.class);
			final EntityAttributeSchema attribute = Mockito.mock(EntityAttributeSchema.class);
			// the replacement takes the attribute out by its own name, which the contract never leaves null
			Mockito.doReturn("someAttribute").when(attribute).getName();
			Mockito.doReturn(Integer.class).when(attribute).getType();
			Mockito.doReturn(FulltextAnalyzerSchemaContract.TEXT).when(attribute).getAnalyzer();
			Mockito.doReturn(AttributeSchemaContract.DEFAULT_LENGTH_PIVOT).when(attribute).getLengthPivot();
			Mockito.doReturn(AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT).when(attribute).getSearchWeight();
			Mockito.doReturn(
				AttributeSchema.toUniquenessEnumMap(
					new ScopedAttributeUniquenessType[]{
						new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE)
					}
				)
			).when(attribute).getUniquenessTypeInScopes();

			Mockito.when(entitySchema.getAttribute("someAttribute")).thenReturn(of(attribute));
			Mockito.when(entitySchema.getName()).thenReturn("entityName");
			Mockito.when(entitySchema.version()).thenReturn(1);

			final EntitySchemaContract updatedSchema =
				mutation.mutate(Mockito.mock(CatalogSchema.class), entitySchema);
			final EntityAttributeSchemaContract updatedAttribute =
				updatedSchema.getAttribute("someAttribute").orElseThrow();
			assertEquals(2, updatedSchema.version());
			assertEquals(
				AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION, updatedAttribute.getUniquenessType()
			);
		}
	}

	@Nested
	@DisplayName("Contract methods")
	class ContractMethods {

		@Test
		@DisplayName("should return UPSERT operation")
		void shouldReturnUpsertOperation() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"entityName", new SetAttributeSchemaFilterableMutation("attr", true)
			);
			assertEquals(Operation.UPSERT, mutation.operation());
		}

		@Test
		@DisplayName("should return entity name as container name")
		void shouldReturnEntityNameAsContainerName() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"entityName", new SetAttributeSchemaFilterableMutation("attr", true)
			);
			assertEquals("entityName", mutation.containerName());
		}

		@Test
		@DisplayName("should return entity name via getName")
		void shouldReturnEntityNameViaGetName() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"entityName", new SetAttributeSchemaFilterableMutation("attr", true)
			);
			assertEquals("entityName", mutation.getName());
		}

		@Test
		@DisplayName("should return collection conflict key")
		void shouldReturnCollectionConflictKey() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"product", new SetAttributeSchemaFilterableMutation("attr", true)
			);
			final List<ConflictKey> keys = new ConflictGenerationContext(new ConflictResolution(ConflictPolicy.NONE)).withEntityType(
				"product", null,
				ctx -> mutation.collectConflictKeys(ctx).toList()
			);
			assertEquals(new CollectionConflictKey("product"), keys.getFirst());
			assertEquals(
				NamingConvention.generate("product").entrySet().stream()
					.map(it -> new CollectionNameVariantConflictKey(it.getKey(), it.getValue())).toList(),
				keys.subList(1, keys.size())
			);
		}

		@Test
		@DisplayName("should add the schema key of the source collection when creating a reflected reference")
		void shouldEmitSchemaConflictKeyOfSourceWhenCreatingReflectedReference() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"alpha", createReflectionOf("outer", "beta")
			);

			final List<ConflictKey> keys = collectConflictKeys(mutation);

			assertEquals(List.of(new CollectionConflictKey("alpha"), new EntitySchemaConflictKey("beta")), keys);
		}

		@Test
		@DisplayName("should add no schema key when the reflected reference reflects its own collection")
		void shouldNotEmitSchemaConflictKeyWhenReflectionSourceIsOwnCollection() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"alpha", createReflectionOf("back", "alpha")
			);

			final List<ConflictKey> keys = collectConflictKeys(mutation);

			assertEquals(List.of(new CollectionConflictKey("alpha")), keys);
		}

		@Test
		@DisplayName("should add one schema key per distinct source collection")
		void shouldEmitOneSchemaConflictKeyPerDistinctSource() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"alpha",
				createReflectionOf("first", "beta"),
				new SetAttributeSchemaFilterableMutation("attr", true),
				createReflectionOf("second", "gamma"),
				createReflectionOf("third", "beta")
			);

			final List<ConflictKey> keys = collectConflictKeys(mutation);

			assertEquals(
				List.of(
					new CollectionConflictKey("alpha"),
					new EntitySchemaConflictKey("beta"),
					new EntitySchemaConflictKey("gamma")
				),
				keys
			);
		}

		@Test
		@DisplayName("A histogram on an existing reference depends on its managed target and group")
		void shouldCollectTargetAndGroupWhenChangingHistogram() {
			final ReferenceSchemaContract reference = Mockito.mock(ReferenceSchemaContract.class);
			Mockito.when(reference.isReferencedEntityTypeManaged()).thenReturn(true);
			Mockito.when(reference.getReferencedEntityType()).thenReturn("beta");
			Mockito.when(reference.isReferencedGroupTypeManaged()).thenReturn(true);
			Mockito.when(reference.getReferencedGroupType()).thenReturn("gamma");
			assertManagedDependencies(
				new ModifyEntitySchemaMutation("alpha", new SetReferenceSchemaBucketedMutation("first", null)),
				reference, null
			);
		}

		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("A reflection depends on its managed group before and after binding")
		void shouldCollectGroupWhenChangingReflection(boolean bound) {
			final ReflectedReferenceSchemaContract reflection = Mockito.mock(ReflectedReferenceSchemaContract.class);
			Mockito.when(reflection.isReferencedEntityTypeManaged()).thenReturn(true);
			Mockito.when(reflection.getReferencedEntityType()).thenReturn("beta");
			Mockito.when(reflection.getReflectedReferenceName()).thenReturn("middle");
			Mockito.when(reflection.isReflectedReferenceAvailable()).thenReturn(bound);
			final ReferenceSchemaContract source = Mockito.mock(ReferenceSchemaContract.class);
			final ReferenceSchemaContract groupOwner = bound ? reflection : source;
			Mockito.when(groupOwner.isReferencedGroupTypeManaged()).thenReturn(true);
			Mockito.when(groupOwner.getReferencedGroupType()).thenReturn("gamma");
			assertManagedDependencies(
				new ModifyEntitySchemaMutation("alpha", new ModifyReferenceSchemaDescriptionMutation("first", "new")),
				reflection, source
			);
		}

		/**
		 * Checks the exact schema dependencies of a change to an existing reference.
		 *
		 * @param mutation change to the reference
		 * @param reference current declaration on the edited collection
		 * @param source original reference on the other collection, or null for a regular reference
		 */
		private static void assertManagedDependencies(
			@Nonnull ModifyEntitySchemaMutation mutation,
			@Nonnull ReferenceSchemaContract reference,
			@Nullable ReferenceSchemaContract source
		) {
			final EntitySchemaContract owner = Mockito.mock(EntitySchemaContract.class);
			final EntitySchemaContract target = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(owner.getReference("first")).thenReturn(of(reference));
			Mockito.when(target.getReference("middle")).thenReturn(Optional.ofNullable(source));
			final ConflictGenerationContext context = new ConflictGenerationContext(
				new ConflictResolution(ConflictPolicy.NONE), Mockito.mock(CatalogSchemaContract.class),
				type -> switch (type) {
					case "alpha" -> owner;
					case "beta" -> target;
					default -> null;
				}
			);
			assertEquals(
				List.of(new EntitySchemaConflictKey("beta"), new EntitySchemaConflictKey("gamma")),
				mutation.collectConflictKeys(context).filter(EntitySchemaConflictKey.class::isInstance).toList()
			);
		}

		/** A retargeting reserves the new managed target and group schema. */
		@Test
		@DisplayName("Changing a managed target or group reserves the new collection schema")
		void shouldEmitSchemaKeysWhenManagedTargetsChange() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"alpha",
				new ModifyReferenceSchemaRelatedEntityMutation("first", "beta", true),
				new ModifyReferenceSchemaRelatedEntityGroupMutation("first", "gamma", true)
			);
			assertEquals(
				List.of(
					new CollectionConflictKey("alpha"),
					new EntitySchemaConflictKey("beta"),
					new EntitySchemaConflictKey("gamma")
				),
				collectConflictKeys(mutation)
			);
		}

		/** Unmanaged and absent destinations, and the edited collection, need no schema dependencies. */
		@Test
		@DisplayName("Changes to unmanaged or same-collection targets emit no schema dependency")
		void shouldSkipSchemaKeysWhenTargetsAreUnmanagedOrOwnCollection() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"alpha",
				new ModifyReferenceSchemaRelatedEntityMutation("first", "beta", false),
				new ModifyReferenceSchemaRelatedEntityGroupMutation("first", "gamma", false),
				new ModifyReferenceSchemaRelatedEntityMutation("second", "alpha", true),
				new ModifyReferenceSchemaRelatedEntityGroupMutation("second", "alpha", true),
				new ModifyReferenceSchemaRelatedEntityGroupMutation("third", null, false),
				new CreateReferenceSchemaMutation("fourth", null, null, null, "alpha", true, null, true, false, false)
			);
			assertEquals(List.of(new CollectionConflictKey("alpha")), collectConflictKeys(mutation));
		}

		/**
		 * Collects the conflict keys of the mutation under the policy the other conflict-key tests use.
		 *
		 * @param mutation the mutation whose keys are collected
		 * @return the keys in the order the mutation emits them
		 */
		@Nonnull
		private List<ConflictKey> collectConflictKeys(@Nonnull ModifyEntitySchemaMutation mutation) {
			return new ConflictGenerationContext(new ConflictResolution(ConflictPolicy.NONE)).withEntityType(
				mutation.getName(), null,
				ctx -> mutation.collectConflictKeys(ctx)
					.filter(key -> !(key instanceof CollectionNameVariantConflictKey)).toList()
			);
		}

		/**
		 * Creates the raw mutation that declares a reflection of the `middle` reference of the source collection.
		 *
		 * @param name the name of the new reflected reference
		 * @param source the collection holding the reflected reference's source
		 * @return the create mutation
		 */
		@Nonnull
		private CreateReflectedReferenceSchemaMutation createReflectionOf(
			@Nonnull String name, @Nonnull String source
		) {
			return new CreateReflectedReferenceSchemaMutation(
				name, null, null, null, source, "middle", null, AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
			);
		}

		@Test
		@DisplayName("should produce readable toString output")
		void shouldProduceReadableToString() {
			final ModifyEntitySchemaMutation mutation = new ModifyEntitySchemaMutation(
				"entityName", new SetAttributeSchemaFilterableMutation("attr", true)
			);
			final String result = mutation.toString();
			assertTrue(result.contains("entityName"));
			assertTrue(result.contains("Modify"));
		}

		@Test
		@DisplayName("should be equal to mutation with same parameters")
		void shouldBeEqualToMutationWithSameParameters() {
			final ModifyEntitySchemaMutation mutation1 = new ModifyEntitySchemaMutation(
				"entityName", new SetAttributeSchemaFilterableMutation("attr", true)
			);
			final ModifyEntitySchemaMutation mutation2 = new ModifyEntitySchemaMutation(
				"entityName", new SetAttributeSchemaFilterableMutation("attr", true)
			);
			assertEquals(mutation1, mutation2);
			assertEquals(mutation1.hashCode(), mutation2.hashCode());
		}

		@Test
		@DisplayName("should not be equal to mutation with different name")
		void shouldNotBeEqualToMutationWithDifferentName() {
			final ModifyEntitySchemaMutation mutation1 = new ModifyEntitySchemaMutation(
				"entity1", new SetAttributeSchemaFilterableMutation("attr", true)
			);
			final ModifyEntitySchemaMutation mutation2 = new ModifyEntitySchemaMutation(
				"entity2", new SetAttributeSchemaFilterableMutation("attr", true)
			);
			assertNotEquals(mutation1, mutation2);
		}
	}
}
