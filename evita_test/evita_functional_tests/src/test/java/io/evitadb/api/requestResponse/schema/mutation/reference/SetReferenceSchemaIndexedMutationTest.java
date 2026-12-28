/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.api.requestResponse.schema.mutation.reference;

import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.api.requestResponse.mutation.conflict.CollectionConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictGenerationContext;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.FulltextAnalyzerSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.builder.InternalSchemaBuilderHelper.MutationCombinationResult;
import io.evitadb.api.requestResponse.schema.dto.AttributeSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.ReferenceSchemaMutator.ConsistencyChecks;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeUniquenessType;
import io.evitadb.dataType.Scope;
import io.evitadb.utils.NamingConvention;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.evitadb.api.requestResponse.schema.ReferenceSchemaContract.DEFAULT_SEARCHABLE_THROUGH_WEIGHT;
import static io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutationTest.REFERENCE_NAME;
import static io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutationTest.createExistingReferenceSchema;
import static io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutationTest.createExistingReflectedReferenceSchema;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static java.util.Optional.of;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link SetReferenceSchemaIndexedMutation} verifying indexed flag mutations,
 * combination with same-type mutations, and entity schema mutation.
 *
 * @author Jan Novotny (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@DisplayName("SetReferenceSchemaIndexedMutation")
@Tag(CONTRACT)
@Tag(SCHEMA)
@Tag(REFERENCE)
class SetReferenceSchemaIndexedMutationTest {

	@Nested
	@DisplayName("Combine with other mutations")
	class CombineWith {

		@Test
		@DisplayName("should merge indexed scopes when names match")
		void shouldOverrideIndexedFlagOfPreviousMutationIfNamesMatch() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.LIVE, ReferenceIndexType.NONE
						),
						new ScopedReferenceIndexType(
							Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING
						)
					}
				);
			final SetReferenceSchemaIndexedMutation existingMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.LIVE, ReferenceIndexType.FOR_FILTERING
						)
					}
				);
			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(entitySchema.getReference(REFERENCE_NAME))
				.thenReturn(of(createExistingReferenceSchema()));

			final MutationCombinationResult<LocalEntitySchemaMutation> result =
				mutation.combineWith(
					Mockito.mock(CatalogSchemaContract.class), entitySchema, existingMutation
				);

			assertNotNull(result);
			assertNull(result.origin());
			assertNotNull(result.current());
			assertInstanceOf(SetReferenceSchemaIndexedMutation.class, result.current()[0]);
			assertArrayEquals(
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.NONE),
					new ScopedReferenceIndexType(
						Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING
					)
				},
				((SetReferenceSchemaIndexedMutation) result.current()[0]).getIndexedInScopes()
			);
		}

		@Test
		@DisplayName("should not throw NPE when this.indexedInScopes is null but existing is non-null")
		void shouldNotThrowNpeWhenThisIndexedInScopesIsNullButExistingIsNonNull() {
			// declaring no components, the mutation determines the components on its own and replaces the existing one
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME, null, ScopedReferenceIndexedComponents.EMPTY
				);
			final SetReferenceSchemaIndexedMutation existingMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.LIVE, ReferenceIndexType.FOR_FILTERING
						)
					}
				);

			final MutationCombinationResult<LocalEntitySchemaMutation> result =
				mutation.combineWith(
					Mockito.mock(CatalogSchemaContract.class),
					Mockito.mock(EntitySchemaContract.class),
					existingMutation
				);

			assertNotNull(result);
			assertNull(result.origin());
			assertNotNull(result.current());
			assertInstanceOf(SetReferenceSchemaIndexedMutation.class, result.current()[0]);
			// null (inherited) takes precedence as the latest mutation
			assertNull(
				((SetReferenceSchemaIndexedMutation) result.current()[0]).getIndexedInScopes()
			);
		}

		@Test
		@DisplayName("should keep only the components of a mutation setting them when one leaving components follows")
		void shouldKeepOnlyComponentsOfMutationOverriddenByOneLeavingComponents() {
			// inheriting the index types without components leaves the components as the existing mutation makes
			// them; its index types are overridden, but they would still merge into a later index declaration
			final SetReferenceSchemaIndexedMutation leavingComponents =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, (ScopedReferenceIndexType[]) null);
			final SetReferenceSchemaIndexedMutation declaringComponents = new SetReferenceSchemaIndexedMutation(
				REFERENCE_NAME,
				new ScopedReferenceIndexType[]{new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)},
				new ScopedReferenceIndexedComponents[]{
					new ScopedReferenceIndexedComponents(
						Scope.LIVE,
						new ReferenceIndexedComponents[]{
							ReferenceIndexedComponents.REFERENCED_ENTITY, ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
						}
					)
				}
			);

			final MutationCombinationResult<LocalEntitySchemaMutation> result = leavingComponents.combineWith(
				Mockito.mock(CatalogSchemaContract.class), Mockito.mock(EntitySchemaContract.class), declaringComponents
			);

			assertNotNull(result);
			assertEquals(
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					null,
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(
							Scope.LIVE,
							new ReferenceIndexedComponents[]{
								ReferenceIndexedComponents.REFERENCED_ENTITY,
								ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
							}
						)
					}
				),
				result.origin()
			);
			assertArrayEquals(new LocalEntitySchemaMutation[]{leavingComponents}, result.current());
			// the rewritten mutation declares no index types and is left as it is, so the two do not meet forever
			assertNull(
				leavingComponents.combineWith(
					Mockito.mock(CatalogSchemaContract.class), Mockito.mock(EntitySchemaContract.class), result.origin()
				)
			);
		}

		@Test
		@DisplayName("should make a mutation declaring index types declare none when one leaving components follows")
		void shouldDeclareNoIndexTypesInMutationOverriddenByOneLeavingComponents() {
			// the index types of the existing mutation are overridden, but they would still merge into a later index
			// declaration - only the components it makes inherited outlive them, which takes declared index types
			final SetReferenceSchemaIndexedMutation leavingComponents =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, (ScopedReferenceIndexType[]) null);
			final SetReferenceSchemaIndexedMutation inheritingComponents = new SetReferenceSchemaIndexedMutation(
				REFERENCE_NAME,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				}
			);

			final MutationCombinationResult<LocalEntitySchemaMutation> result = leavingComponents.combineWith(
				Mockito.mock(CatalogSchemaContract.class),
				Mockito.mock(EntitySchemaContract.class),
				inheritingComponents
			);

			assertNotNull(result);
			assertEquals(
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, ScopedReferenceIndexType.EMPTY, null),
				result.origin()
			);
			assertArrayEquals(new LocalEntitySchemaMutation[]{leavingComponents}, result.current());
			// the rewritten mutation declares no index types and is left as it is, so the two do not meet forever
			assertNull(
				leavingComponents.combineWith(
					Mockito.mock(CatalogSchemaContract.class), Mockito.mock(EntitySchemaContract.class), result.origin()
				)
			);
		}

		@Test
		@DisplayName("should replace a mutation leaving the components with a later one setting them")
		void shouldReplaceMutationLeavingComponentsWithLaterOneSettingThem() {
			// the later mutation declares the index types, so nothing the existing one leaves outlives it
			final SetReferenceSchemaIndexedMutation leavingComponents =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, (ScopedReferenceIndexType[]) null);
			final ScopedReferenceIndexType[] liveIndexType = {
				new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
			};
			final SetReferenceSchemaIndexedMutation declaringComponents = new SetReferenceSchemaIndexedMutation(
				REFERENCE_NAME,
				liveIndexType,
				new ScopedReferenceIndexedComponents[]{
					new ScopedReferenceIndexedComponents(
						Scope.LIVE, new ReferenceIndexedComponents[]{ReferenceIndexedComponents.REFERENCED_ENTITY}
					)
				}
			);
			final SetReferenceSchemaIndexedMutation inheritingComponents =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, liveIndexType);

			for (SetReferenceSchemaIndexedMutation laterMutation : List.of(declaringComponents, inheritingComponents)) {
				final MutationCombinationResult<LocalEntitySchemaMutation> result = laterMutation.combineWith(
					Mockito.mock(CatalogSchemaContract.class),
					Mockito.mock(EntitySchemaContract.class),
					leavingComponents
				);

				assertNotNull(result, laterMutation.toString());
				assertNull(result.origin(), laterMutation.toString());
				assertArrayEquals(new LocalEntitySchemaMutation[]{laterMutation}, result.current());
			}
		}

		@Test
		@DisplayName("should replace an equal mutation leaving the components")
		void shouldReplaceEqualMutationLeavingComponents() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, (ScopedReferenceIndexType[]) null);
			final SetReferenceSchemaIndexedMutation existingMutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, (ScopedReferenceIndexType[]) null);

			final MutationCombinationResult<LocalEntitySchemaMutation> result = mutation.combineWith(
				Mockito.mock(CatalogSchemaContract.class), Mockito.mock(EntitySchemaContract.class), existingMutation
			);

			assertNotNull(result);
			assertNull(result.origin());
			assertNotNull(result.current());
			assertSame(mutation, result.current()[0]);
		}

		@Test
		@DisplayName("should not combine when reference names differ")
		void shouldLeaveBothMutationsIfTheNameOfNewMutationDoesntMatch() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, Scope.NO_SCOPE);
			final SetReferenceSchemaIndexedMutation existingMutation =
				new SetReferenceSchemaIndexedMutation("differentName", true);

			assertNull(
				mutation.combineWith(
					Mockito.mock(CatalogSchemaContract.class),
					Mockito.mock(EntitySchemaContract.class),
					existingMutation
				)
			);
		}

		@Test
		@DisplayName("should return null for unrelated mutation type")
		void shouldReturnNullForUnrelatedMutation() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, true);
			final LocalEntitySchemaMutation unrelatedMutation =
				new SetReferenceSchemaFacetedMutation(REFERENCE_NAME, Scope.DEFAULT_SCOPES);

			final MutationCombinationResult<LocalEntitySchemaMutation> result =
				mutation.combineWith(
					Mockito.mock(CatalogSchemaContract.class),
					Mockito.mock(EntitySchemaContract.class),
					unrelatedMutation
				);

			assertNull(result);
		}
	}

	@Nested
	@DisplayName("Mutate reference schema")
	class MutateReferenceSchema {

		@Test
		@DisplayName("should set indexed scopes on reference")
		void shouldMutateReferenceSchema() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, Scope.DEFAULT_SCOPES);

			final ReferenceSchemaContract mutatedSchema =
				mutation.mutate(
					Mockito.mock(EntitySchemaContract.class),
					createExistingReferenceSchema(false)
				);

			assertNotNull(mutatedSchema);
			assertArrayEquals(
				Scope.DEFAULT_SCOPES,
				mutatedSchema.getIndexedInScopes().toArray(Scope[]::new)
			);
		}

		@Test
		@DisplayName("should return same schema when indexed scopes are unchanged")
		void shouldReturnSameSchemaWhenIndexedScopesUnchanged() {
			final ReferenceSchemaContract existingSchema = createExistingReferenceSchema(true);
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					existingSchema.getReferenceIndexTypeInScopes()
						.entrySet()
						.stream()
						.map(
							e -> new ScopedReferenceIndexType(e.getKey(), e.getValue())
						)
						.toArray(ScopedReferenceIndexType[]::new)
				);

			final ReferenceSchemaContract mutatedSchema =
				mutation.mutate(Mockito.mock(EntitySchemaContract.class), existingSchema);

			assertSame(existingSchema, mutatedSchema);
		}

		@Test
		@DisplayName("should handle reflected reference schema")
		void shouldHandleReflectedReferenceSchema() {
			final ReflectedReferenceSchema reflectedSchema =
				createExistingReflectedReferenceSchema();
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, Scope.NO_SCOPE);

			final ReferenceSchemaContract mutatedSchema =
				mutation.mutate(
					Mockito.mock(EntitySchemaContract.class), reflectedSchema
				);

			assertNotNull(mutatedSchema);
			assertInstanceOf(ReflectedReferenceSchemaContract.class, mutatedSchema);
		}

		@Test
		@DisplayName("should throw when schema has filterable attribute in non-indexed scope")
		void shouldThrowWhenSchemaHasFilterableAttributeInNonIndexedScope() {
			// Create a reference schema that is NOT indexed but has a filterable
			// attribute (intentionally invalid state created via _internalBuild)
			final ReferenceSchemaContract referenceWithFilterable =
				ReferenceSchema._internalBuild(
					REFERENCE_NAME,
					NamingConvention.generate(REFERENCE_NAME),
					"description", "deprecationNotice",
					Cardinality.ZERO_OR_MORE,
					"category",
					NamingConvention.generate("category"),
					false,
					null,
					Collections.emptyMap(),
					false,
					Collections.emptyMap(),
					Collections.emptyMap(),
					Collections.emptySet(),
					Collections.emptyMap(),
					Collections.emptyMap(),
					Collections.emptyMap(),
					Map.of(
						"filterableAttr",
						AttributeSchema._internalBuild(
							"filterableAttr",
							null, null,
							new ScopedAttributeUniquenessType[]{
								new ScopedAttributeUniquenessType(
									Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE
								)
							},
							new Scope[]{Scope.LIVE},
							null,
							null,
							Scope.NO_SCOPE,
							false, false, false,
							Integer.class, null, 0,
							ConflictResolutionOverride.INHERITED,
							null,
							FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
							AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
						)
					),
					Collections.emptyMap(),
					ConflictResolutionOverride.INHERITED,
					null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
				);
			// Mutate with different indexed scopes to trigger verification
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING
						)
					}
				);
			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(entitySchema.getName()).thenReturn("product");

			final InvalidSchemaMutationException exception = assertThrows(
				InvalidSchemaMutationException.class,
				() -> mutation.mutate(
					entitySchema, referenceWithFilterable, ConsistencyChecks.APPLY
				)
			);
			assertTrue(
				exception.getMessage().contains("non-indexed"),
				"Exception message should contain 'non-indexed'"
			);
			assertTrue(
				exception.getMessage().contains("filterableAttr"),
				"Exception message should contain the attribute name"
			);
		}

		@Test
		@DisplayName("should throw when mutation changes indexed scope to NONE with filterable attribute")
		void shouldThrowWhenMutationChangesIndexedScopeToNoneWithFilterableAttribute() {
			// Create a reference that IS indexed in LIVE with a filterable attribute
			// (valid initial state — indexed + filterable is allowed)
			final ReferenceSchemaContract indexedReferenceWithFilterable =
				ReferenceSchema._internalBuild(
					REFERENCE_NAME,
					NamingConvention.generate(REFERENCE_NAME),
					"description", null,
					Cardinality.ZERO_OR_MORE,
					"category",
					NamingConvention.generate("category"),
					false,
					null,
					Collections.emptyMap(),
					false,
					Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
					ReferenceSchema.defaultIndexedComponents(
						Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
					),
					Collections.emptySet(),
					Collections.emptyMap(),
					Collections.emptyMap(),
					Collections.emptyMap(),
					Map.of(
						"filterableAttr",
						AttributeSchema._internalBuild(
							"filterableAttr",
							null, null,
							new ScopedAttributeUniquenessType[]{
								new ScopedAttributeUniquenessType(
									Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE
								)
							},
							new Scope[]{Scope.LIVE},
							null,
							null,
							Scope.NO_SCOPE,
							false, false, false,
							Integer.class, null, 0,
							ConflictResolutionOverride.INHERITED,
							null,
							FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
							AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
						)
					),
					Collections.emptyMap(),
					ConflictResolutionOverride.INHERITED,
					null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
				);
			// Mutation changes LIVE from FOR_FILTERING to NONE — should reject because
			// the NEW state has NONE for LIVE but a filterable attribute exists there
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.LIVE, ReferenceIndexType.NONE
						)
					}
				);
			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(entitySchema.getName()).thenReturn("product");

			final InvalidSchemaMutationException exception = assertThrows(
				InvalidSchemaMutationException.class,
				() -> mutation.mutate(
					entitySchema, indexedReferenceWithFilterable, ConsistencyChecks.APPLY
				)
			);
			assertTrue(
				exception.getMessage().contains("non-indexed"),
				"Exception message should contain 'non-indexed', got: " + exception.getMessage()
			);
			assertTrue(
				exception.getMessage().contains("filterableAttr"),
				"Exception message should contain 'filterableAttr', got: " + exception.getMessage()
			);
		}

		@Test
		@DisplayName("should throw when mutation changes indexed scope to NONE with searchable attribute")
		@Tag(FULLTEXT)
		void shouldThrowWhenMutationChangesIndexedScopeToNoneWithSearchableAttribute() {
			// a reference indexed in LIVE with a searchable attribute there - a valid state, like the filterable one
			final ReferenceSchemaContract indexedReferenceWithSearchable =
				ReferenceSchema._internalBuild(
					REFERENCE_NAME,
					NamingConvention.generate(REFERENCE_NAME),
					"description", null,
					Cardinality.ZERO_OR_MORE,
					"category",
					NamingConvention.generate("category"),
					false,
					null,
					Collections.emptyMap(),
					false,
					Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
					ReferenceSchema.defaultIndexedComponents(
						Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
					),
					Collections.emptySet(),
					Collections.emptyMap(),
					Collections.emptyMap(),
					Collections.emptyMap(),
					Map.of(
						"searchableAttr",
						AttributeSchema._internalBuild(
							"searchableAttr",
							null, null,
							null,
							Scope.NO_SCOPE,
							null,
							new Scope[]{Scope.LIVE},
							Scope.NO_SCOPE,
							true, true, false,
							String.class, null, 0,
							ConflictResolutionOverride.INHERITED,
							null,
							FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
							AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
						)
					),
					Collections.emptyMap(),
					ConflictResolutionOverride.INHERITED,
					null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
				);
			// a reference that is not indexed keeps no fulltext data, so withdrawing the index in LIVE is refused
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.LIVE, ReferenceIndexType.NONE
						)
					}
				);
			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(entitySchema.getName()).thenReturn("product");

			final InvalidSchemaMutationException exception = assertThrows(
				InvalidSchemaMutationException.class,
				() -> mutation.mutate(
					entitySchema, indexedReferenceWithSearchable, ConsistencyChecks.APPLY
				)
			);
			assertTrue(
				exception.getMessage().contains("single searchable attribute in scope `LIVE`"),
				"Exception message should name the searchable attribute kind, got: " + exception.getMessage()
			);
			assertTrue(
				exception.getMessage().contains("searchableAttr"),
				"Exception message should contain 'searchableAttr', got: " + exception.getMessage()
			);
		}

		@Test
		@DisplayName("should not throw when consistency checks are skipped")
		void shouldNotThrowWhenConsistencyChecksSkipped() {
			// Same invalid-state setup: non-indexed with filterable attribute
			final ReferenceSchemaContract referenceWithFilterable =
				ReferenceSchema._internalBuild(
					REFERENCE_NAME,
					NamingConvention.generate(REFERENCE_NAME),
					"description", "deprecationNotice",
					Cardinality.ZERO_OR_MORE,
					"category",
					NamingConvention.generate("category"),
					false,
					null,
					Collections.emptyMap(),
					false,
					Collections.emptyMap(),
					Collections.emptyMap(),
					Collections.emptySet(),
					Collections.emptyMap(),
					Collections.emptyMap(),
					Collections.emptyMap(),
					Map.of(
						"filterableAttr",
						AttributeSchema._internalBuild(
							"filterableAttr",
							null, null,
							new ScopedAttributeUniquenessType[]{
								new ScopedAttributeUniquenessType(
									Scope.LIVE, AttributeUniquenessType.NOT_UNIQUE
								)
							},
							new Scope[]{Scope.LIVE},
							null,
							null,
							Scope.NO_SCOPE,
							false, false, false,
							Integer.class, null, 0,
							ConflictResolutionOverride.INHERITED,
							null,
							FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
							AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
						)
					),
					Collections.emptyMap(),
					ConflictResolutionOverride.INHERITED,
					null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
				);
			// Same mutation but with SKIP — should NOT throw
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING
						)
					}
				);

			final ReferenceSchemaContract result = mutation.mutate(
				Mockito.mock(EntitySchemaContract.class),
				referenceWithFilterable,
				ConsistencyChecks.SKIP
			);

			assertNotNull(result);
		}
	}

	@Nested
	@DisplayName("Mutate entity schema")
	class MutateEntitySchema {

		@Test
		@DisplayName("should update indexed in entity schema")
		void shouldMutateEntitySchema() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, Scope.DEFAULT_SCOPES);
			final EntitySchemaContract entitySchema = Mockito.mock(EntitySchemaContract.class);
			Mockito.when(entitySchema.getReference(REFERENCE_NAME))
				.thenReturn(of(createExistingReferenceSchema(false)));
			Mockito.when(entitySchema.version()).thenReturn(1);

			final EntitySchemaContract newEntitySchema = mutation.mutate(
				Mockito.mock(CatalogSchemaContract.class), entitySchema
			);

			assertEquals(2, newEntitySchema.version());
			final ReferenceSchemaContract newReferenceSchema =
				newEntitySchema.getReference(REFERENCE_NAME).orElseThrow();
			assertArrayEquals(
				Scope.DEFAULT_SCOPES,
				newReferenceSchema.getIndexedInScopes().toArray(Scope[]::new)
			);
		}

		@Test
		@DisplayName("should throw when reference does not exist")
		void shouldThrowExceptionWhenMutatingEntitySchemaWithNonExistingReference() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, Scope.NO_SCOPE);

			assertThrows(
				InvalidSchemaMutationException.class,
				() -> mutation.mutate(
					Mockito.mock(CatalogSchemaContract.class),
					Mockito.mock(EntitySchemaContract.class)
				)
			);
		}
	}

	@Nested
	@DisplayName("Indexed components")
	class IndexedComponents {

		@Test
		@DisplayName("should mutate reference schema with indexed components")
		void shouldMutateWithIndexedComponents() {
			final ScopedReferenceIndexedComponents[] components = new ScopedReferenceIndexedComponents[]{
				new ScopedReferenceIndexedComponents(
					Scope.DEFAULT_SCOPE,
					new ReferenceIndexedComponents[]{
						ReferenceIndexedComponents.REFERENCED_ENTITY,
						ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
					}
				)
			};
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.DEFAULT_SCOPE, ReferenceIndexType.FOR_FILTERING)
					},
					components
				);

			final ReferenceSchemaContract mutatedSchema =
				mutation.mutate(
					Mockito.mock(EntitySchemaContract.class),
					createExistingReferenceSchema()
				);

			assertNotNull(mutatedSchema);
			final Set<ReferenceIndexedComponents> result = mutatedSchema.getIndexedComponents(Scope.DEFAULT_SCOPE);
			assertEquals(2, result.size());
			assertTrue(result.contains(ReferenceIndexedComponents.REFERENCED_ENTITY));
			assertTrue(result.contains(ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY));
		}

		@Test
		@DisplayName("should default components for an indexed scope the supplied array omits")
		void shouldDefaultComponentsForIndexedScopeMissingFromSuppliedArray() {
			// The components array is all-or-nothing today: `null` makes the mutation derive defaults for every
			// indexed scope, while a non-null array is taken verbatim and any indexed scope it does not name ends
			// up with NO components. That state is not merely cosmetic - indexed components are what decide
			// whether reduced indexes are built at all, so the reference comes out claiming to be indexed in LIVE
			// while silently indexing nothing there.
			//
			// The array below names ARCHIVED only, exactly as the builder forwards it when a reference that is
			// already indexed somewhere gains a further scope.
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
						),
						new ScopedReferenceIndexType(
							Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
						)
					},
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(
							Scope.ARCHIVED,
							new ReferenceIndexedComponents[]{ReferenceIndexedComponents.REFERENCED_ENTITY}
						)
					}
				);

			final ReferenceSchemaContract mutatedSchema =
				mutation.mutate(
					Mockito.mock(EntitySchemaContract.class),
					createExistingReferenceSchema()
				);

			assertNotNull(mutatedSchema);
			assertEquals(
				ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING,
				mutatedSchema.getReferenceIndexType(Scope.LIVE),
				"LIVE must carry the index type the mutation set"
			);
			assertFalse(
				mutatedSchema.getIndexedComponents(Scope.LIVE).isEmpty(),
				"LIVE is indexed, so it must carry indexed components - an indexed scope with none indexes "
					+ "nothing, and the reference then reports itself indexed while no data reaches an index"
			);
			assertTrue(
				mutatedSchema.getIndexedComponents(Scope.LIVE)
					.contains(ReferenceIndexedComponents.REFERENCED_ENTITY),
				"the omitted scope must fall back to the same default an absent array would have produced"
			);
			assertEquals(
				Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY),
				mutatedSchema.getIndexedComponents(Scope.ARCHIVED),
				"the scope the array did name must be left exactly as supplied"
			);
		}

		@Test
		@DisplayName("should restore components when a withdrawn scope is indexed again")
		void shouldRestoreComponentsWhenWithdrawnScopeIsIndexedAgain() {
			// The sequence a client actually performs, in the two mutations the builder emits for it: a reference
			// indexed in both scopes has LIVE withdrawn, then given back. The second mutation forwards whatever
			// components survived the first - which is ARCHIVED's only - so LIVE returns with an index type and
			// an empty component set. Old partitions stay queryable and new writes are silently not indexed,
			// which is what makes this quiet enough to ship.
			//
			// Built from the un-faceted fixture on purpose: a faceted scope must also be an indexed one, so
			// withdrawing LIVE from the faceted default fixture would be refused before it could demonstrate
			// anything about components.
			final ReferenceSchemaContract bothScopes =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
						),
						new ScopedReferenceIndexType(
							Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
						)
					}
				).mutate(Mockito.mock(EntitySchemaContract.class), createExistingReferenceSchema(false));
			assertNotNull(bothScopes);
			assertFalse(
				bothScopes.getIndexedComponents(Scope.LIVE).isEmpty(),
				"both scopes must start out with components, or this test proves nothing"
			);

			// LIVE withdrawn - ARCHIVED alone keeps the reference indexed somewhere
			final ReferenceSchemaContract archivedOnly =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
						)
					},
					toScopedComponents(bothScopes, Scope.ARCHIVED)
				).mutate(Mockito.mock(EntitySchemaContract.class), bothScopes);
			assertNotNull(archivedOnly);
			assertTrue(
				archivedOnly.getIndexedComponents(Scope.LIVE).isEmpty(),
				"a withdrawn scope must hold no components"
			);

			// ... and given back, forwarding the components that survived, exactly as the builder does
			final ReferenceSchemaContract restored =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
						),
						new ScopedReferenceIndexType(
							Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
						)
					},
					toScopedComponents(archivedOnly, Scope.ARCHIVED)
				).mutate(Mockito.mock(EntitySchemaContract.class), archivedOnly);

			assertNotNull(restored);
			assertEquals(
				ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING,
				restored.getReferenceIndexType(Scope.LIVE),
				"LIVE must be indexed again"
			);
			assertFalse(
				restored.getIndexedComponents(Scope.LIVE).isEmpty(),
				"LIVE must carry components again - restoring the index type without them leaves the reference "
					+ "indexed in name only, and every write after the restoration goes unindexed"
			);
		}

		/**
		 * Renders one scope's indexed components as the array a builder would forward into the next mutation.
		 *
		 * @param schema the schema to read the components from
		 * @param scope  the scope whose components are forwarded
		 * @return the components array, carrying that one scope
		 */
		@Nonnull
		private static ScopedReferenceIndexedComponents[] toScopedComponents(
			@Nonnull ReferenceSchemaContract schema,
			@Nonnull Scope scope
		) {
			return new ScopedReferenceIndexedComponents[]{
				new ScopedReferenceIndexedComponents(
					scope,
					schema.getIndexedComponents(scope).toArray(ReferenceIndexedComponents.EMPTY)
				)
			};
		}

		@Test
		@DisplayName("should leave the declared components of a reflected reference that inherits its index types again")
		void shouldLeaveDeclaredComponentsWhenIndexTypesBecomeInherited() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, (ScopedReferenceIndexType[]) null);

			final ReflectedReferenceSchemaContract result = (ReflectedReferenceSchemaContract) mutation.mutate(
				Mockito.mock(EntitySchemaContract.class), reflectedReferenceDeclaringEntityAndGroupComponents()
			);

			assertNull(mutation.getIndexedComponentsInScopes());
			assertTrue(result.isIndexedInherited());
			assertFalse(result.isIndexedComponentsInherited());
			assertEquals(
				Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY, ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY),
				result.getIndexedComponents(Scope.LIVE)
			);
		}

		@Test
		@DisplayName("should declare no components when inheriting the index types with an empty array, as the WAL holds it")
		void shouldDeclareNoComponentsWhenIndexTypesBecomeInheritedWithEmptyComponents() {
			// the form every mutation inheriting the index types had until null components got a meaning of their own;
			// replaying it must give what it gave when it was written: the declaration cleared, the default restored
			final SetReferenceSchemaIndexedMutation mutation = new SetReferenceSchemaIndexedMutation(
				REFERENCE_NAME, null, ScopedReferenceIndexedComponents.EMPTY
			);

			final ReflectedReferenceSchemaContract result = (ReflectedReferenceSchemaContract) mutation.mutate(
				Mockito.mock(EntitySchemaContract.class), reflectedReferenceDeclaringEntityAndGroupComponents()
			);

			assertTrue(result.isIndexedInherited());
			assertFalse(result.isIndexedComponentsInherited());
			assertEquals(Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY), result.getIndexedComponents(Scope.LIVE));
		}

		/**
		 * Returns a reflected reference bound to its original, both indexed for filtering in `LIVE`, that declares its
		 * own indexing and the entity and group components.
		 */
		@Nonnull
		private static ReflectedReferenceSchema reflectedReferenceDeclaringEntityAndGroupComponents() {
			final Map<Scope, ReferenceIndexType> liveScope = Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING);
			final Map<Scope, Set<ReferenceIndexedComponents>> entityAndGroup = Map.of(
				Scope.LIVE,
				Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY, ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)
			);
			final ReferenceSchema original = ReferenceSchema._internalBuild(
				"originalRef", NamingConvention.generate("originalRef"),
				null, null,
				Cardinality.ZERO_OR_MORE,
				"category", Collections.emptyMap(), true,
				"categoryGroup", NamingConvention.generate("categoryGroup"), false,
				liveScope,
				entityAndGroup,
				Collections.emptySet(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				ConflictResolutionOverride.INHERITED,
				Map.of(), DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);
			return ReflectedReferenceSchema._internalBuild(
				REFERENCE_NAME, NamingConvention.generate(REFERENCE_NAME),
				null, null,
				"category", "originalRef",
				null,
				liveScope, entityAndGroup,
				null, null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				null,
				null, DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			).withReferencedSchema(original);
		}

		@Test
		@DisplayName("should default to REFERENCED_ENTITY when no components specified in constructor")
		void shouldDefaultToReferencedEntityWhenNoComponents() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, Scope.DEFAULT_SCOPES);

			assertNull(mutation.getIndexedComponentsInScopes());

			final ReferenceSchemaContract mutatedSchema =
				mutation.mutate(
					Mockito.mock(EntitySchemaContract.class),
					createExistingReferenceSchema(false)
				);

			assertNotNull(mutatedSchema);
			// should default to REFERENCED_ENTITY
			final Set<ReferenceIndexedComponents> result = mutatedSchema.getIndexedComponents(Scope.DEFAULT_SCOPE);
			assertFalse(result.isEmpty());
			assertTrue(result.contains(ReferenceIndexedComponents.REFERENCED_ENTITY));
		}

		@Test
		@DisplayName("should handle reflected reference schema with indexed components")
		void shouldHandleReflectedReferenceSchemaWithComponents() {
			final ReflectedReferenceSchema reflectedSchema = createExistingReflectedReferenceSchema();
			final ScopedReferenceIndexedComponents[] components = new ScopedReferenceIndexedComponents[]{
				new ScopedReferenceIndexedComponents(
					Scope.DEFAULT_SCOPE,
					new ReferenceIndexedComponents[]{ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY}
				)
			};
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.DEFAULT_SCOPE, ReferenceIndexType.FOR_FILTERING)
					},
					components
				);

			final ReferenceSchemaContract mutatedSchema =
				mutation.mutate(
					Mockito.mock(EntitySchemaContract.class), reflectedSchema
				);

			assertNotNull(mutatedSchema);
			assertInstanceOf(ReflectedReferenceSchemaContract.class, mutatedSchema);
			final ReflectedReferenceSchemaContract reflected =
				(ReflectedReferenceSchemaContract) mutatedSchema;
			assertFalse(reflected.isIndexedComponentsInherited());
		}

		/**
		 * A reflected reference that was never bound to the reference it reflects cannot resolve its inherited scopes
		 * - asking throws - and it cannot have indexed anything yet, so there is no stored empty scope to preserve.
		 * The mutation making its scopes and components explicit must therefore default the scope its components
		 * leave uncovered without consulting the previous shape.
		 */
		@Test
		@DisplayName("should default an uncovered scope of a reflected reference that is not bound yet")
		void shouldDefaultAnUncoveredScopeOfANotYetBoundReflectedReference() {
			final ReflectedReferenceSchema unbound = ReflectedReferenceSchema._internalBuild(
				REFERENCE_NAME, NamingConvention.generate(REFERENCE_NAME),
				null, null,
				"Product", "categories",
				null,
				// scopes and components both inherited
				null, null, null, null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);
			assertFalse(unbound.isReflectedReferenceAvailable(), "The premise is a reflected reference not bound yet");
			assertTrue(unbound.isIndexedInherited(), "The premise is a reflected reference inheriting its scopes");

			final SetReferenceSchemaIndexedMutation mutation = new SetReferenceSchemaIndexedMutation(
				REFERENCE_NAME,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
					new ScopedReferenceIndexType(Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING)
				},
				new ScopedReferenceIndexedComponents[]{
					new ScopedReferenceIndexedComponents(
						Scope.LIVE, new ReferenceIndexedComponents[]{ReferenceIndexedComponents.REFERENCED_ENTITY}
					)
				}
			);

			final ReferenceSchemaContract mutatedSchema = assertDoesNotThrow(
				() -> mutation.mutate(EntitySchema._internalBuild("Category"), unbound)
			);

			assertEquals(
				Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY),
				mutatedSchema.getIndexedComponents(Scope.ARCHIVED),
				"The scope the explicit components leave uncovered must get the default component"
			);
		}

		@Test
		@DisplayName("should merge components across different scopes when combining")
		void shouldMergeComponentsAcrossScopesWhenCombining() {
			// Mutation1: LIVE scope with ENTITY and GROUP components
			final SetReferenceSchemaIndexedMutation existingMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
					},
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(
							Scope.LIVE,
							new ReferenceIndexedComponents[]{
								ReferenceIndexedComponents.REFERENCED_ENTITY,
								ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
							}
						)
					}
				);
			// Mutation2: ARCHIVED scope with ENTITY component only
			final SetReferenceSchemaIndexedMutation newMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING)
					},
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(
							Scope.ARCHIVED,
							new ReferenceIndexedComponents[]{
								ReferenceIndexedComponents.REFERENCED_ENTITY
							}
						)
					}
				);

			final MutationCombinationResult<LocalEntitySchemaMutation> result =
				newMutation.combineWith(
					Mockito.mock(CatalogSchemaContract.class),
					Mockito.mock(EntitySchemaContract.class),
					existingMutation
				);

			assertNotNull(result);
			assertNotNull(result.current());
			final SetReferenceSchemaIndexedMutation combined =
				(SetReferenceSchemaIndexedMutation) result.current()[0];

			// both scopes' components must be present after combining
			assertNotNull(combined.getIndexedComponentsInScopes());
			assertEquals(2, combined.getIndexedComponentsInScopes().length);

			// verify LIVE components preserved from existing mutation
			final ScopedReferenceIndexedComponents[] components =
				combined.getIndexedComponentsInScopes();
			boolean foundLive = false;
			boolean foundArchived = false;
			for (final ScopedReferenceIndexedComponents component : components) {
				if (component.scope() == Scope.LIVE) {
					foundLive = true;
					assertArrayEquals(
						new ReferenceIndexedComponents[]{
							ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
						},
						component.indexedComponents()
					);
				} else if (component.scope() == Scope.ARCHIVED) {
					foundArchived = true;
					assertArrayEquals(
						new ReferenceIndexedComponents[]{
							ReferenceIndexedComponents.REFERENCED_ENTITY
						},
						component.indexedComponents()
					);
				}
			}
			assertTrue(foundLive, "LIVE scope components should be present");
			assertTrue(foundArchived, "ARCHIVED scope components should be present");
		}

		@Test
		@DisplayName("should override components in same scope when combining")
		void shouldOverrideComponentsInSameScopeWhenCombining() {
			// Mutation1: LIVE with ENTITY only
			final SetReferenceSchemaIndexedMutation existingMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
					},
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(
							Scope.LIVE,
							new ReferenceIndexedComponents[]{
								ReferenceIndexedComponents.REFERENCED_ENTITY
							}
						)
					}
				);
			// Mutation2: LIVE with ENTITY and GROUP (overrides)
			final SetReferenceSchemaIndexedMutation newMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
					},
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(
							Scope.LIVE,
							new ReferenceIndexedComponents[]{
								ReferenceIndexedComponents.REFERENCED_ENTITY,
								ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
							}
						)
					}
				);

			final MutationCombinationResult<LocalEntitySchemaMutation> result =
				newMutation.combineWith(
					Mockito.mock(CatalogSchemaContract.class),
					Mockito.mock(EntitySchemaContract.class),
					existingMutation
				);

			assertNotNull(result);
			assertNotNull(result.current());
			final SetReferenceSchemaIndexedMutation combined =
				(SetReferenceSchemaIndexedMutation) result.current()[0];

			// LIVE scope should have both components from the newer mutation
			assertNotNull(combined.getIndexedComponentsInScopes());
			assertEquals(1, combined.getIndexedComponentsInScopes().length);
			assertEquals(Scope.LIVE, combined.getIndexedComponentsInScopes()[0].scope());
			assertArrayEquals(
				new ReferenceIndexedComponents[]{
					ReferenceIndexedComponents.REFERENCED_ENTITY,
					ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
				},
				combined.getIndexedComponentsInScopes()[0].indexedComponents()
			);
		}

		@Test
		@DisplayName("should strip indexed components for scopes set to NONE during combine")
		void shouldStripComponentsForNoneScopesDuringCombine() {
			// Mutation1: LIVE with FOR_FILTERING and explicit components
			final SetReferenceSchemaIndexedMutation existingMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
					},
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(
							Scope.LIVE,
							new ReferenceIndexedComponents[]{
								ReferenceIndexedComponents.REFERENCED_ENTITY,
								ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
							}
						)
					}
				);
			// Mutation2: sets LIVE to NONE with empty components array
			final SetReferenceSchemaIndexedMutation newMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.NONE)
					},
					ScopedReferenceIndexedComponents.EMPTY
				);

			final MutationCombinationResult<LocalEntitySchemaMutation> result =
				newMutation.combineWith(
					Mockito.mock(CatalogSchemaContract.class),
					Mockito.mock(EntitySchemaContract.class),
					existingMutation
				);

			assertNotNull(result);
			assertNotNull(result.current());
			final SetReferenceSchemaIndexedMutation combined =
				(SetReferenceSchemaIndexedMutation) result.current()[0];

			// LIVE components should be stripped because LIVE is now NONE
			final ScopedReferenceIndexedComponents[] components =
				combined.getIndexedComponentsInScopes();
			assertNotNull(components);
			assertEquals(0, components.length);
			// index types should reflect the merged LIVE=NONE
			final ScopedReferenceIndexType[] indexTypes = combined.getIndexedInScopes();
			assertNotNull(indexTypes);
			assertEquals(1, indexTypes.length);
			assertEquals(Scope.LIVE, indexTypes[0].scope());
			assertEquals(ReferenceIndexType.NONE, indexTypes[0].indexType());
		}

		@Test
		@DisplayName("should strip components for NONE scopes during mutate on non-reflected reference")
		void shouldStripComponentsForNoneScopesDuringMutateNonReflected() {
			// Build a non-faceted but indexed reference (faceted would conflict with NONE)
			final ReferenceSchemaContract nonFacetedIndexed = ReferenceSchema._internalBuild(
				REFERENCE_NAME,
				NamingConvention.generate(REFERENCE_NAME),
				"description", null,
				Cardinality.ZERO_OR_MORE,
				"category",
				NamingConvention.generate("category"),
				false,
				null,
				Collections.emptyMap(),
				false,
				Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
				ReferenceSchema.defaultIndexedComponents(
					Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				),
				Collections.emptySet(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(), Collections.emptyMap(),
				ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);
			// mutation sets LIVE to NONE but carries explicit LIVE components
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.NONE)
					},
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(
							Scope.LIVE,
							new ReferenceIndexedComponents[]{
								ReferenceIndexedComponents.REFERENCED_ENTITY,
								ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
							}
						)
					}
				);

			final ReferenceSchemaContract mutatedSchema =
				mutation.mutate(
					Mockito.mock(EntitySchemaContract.class),
					nonFacetedIndexed
				);

			assertNotNull(mutatedSchema);
			// LIVE is NONE, so components should be stripped (empty set)
			assertTrue(
				mutatedSchema.getIndexedComponents(Scope.LIVE).isEmpty(),
				"LIVE scope components should be stripped when index type is NONE"
			);
		}

		@Test
		@DisplayName("should strip components for NONE scopes during mutate on reflected reference")
		void shouldStripComponentsForNoneScopesDuringMutateReflected() {
			// Build a non-faceted reflected reference (faceted LIVE would conflict with NONE)
			final ReflectedReferenceSchema reflectedSchema =
				ReflectedReferenceSchema._internalBuild(
					REFERENCE_NAME,
					"reflectedDescription", null,
					"category", "originalRef",
					Cardinality.ZERO_OR_MORE,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(
							Scope.LIVE, ReferenceIndexType.FOR_FILTERING
						)
					},
					null,
					Scope.NO_SCOPE,
					null, null, null,
					Collections.emptyMap(), Collections.emptyMap(),
					ReflectedReferenceSchemaContract.AttributeInheritanceBehavior
						.INHERIT_ONLY_SPECIFIED,
					null,
					null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
				);
			// mutation sets LIVE to NONE — components should be stripped even though
			// the mutation's components are the same as the schema's defaults
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.NONE)
					}
				);

			final ReferenceSchemaContract mutatedSchema =
				mutation.mutate(
					Mockito.mock(EntitySchemaContract.class), reflectedSchema
				);

			assertNotNull(mutatedSchema);
			assertInstanceOf(ReflectedReferenceSchemaContract.class, mutatedSchema);
			// LIVE is NONE, so components should be empty for LIVE scope
			assertTrue(
				mutatedSchema.getIndexedComponents(Scope.LIVE).isEmpty(),
				"LIVE scope components should be stripped when index type is NONE"
			);
		}

		@Test
		@DisplayName("should throw when _internalBuild has components for NONE-indexed scope")
		void shouldThrowWhenInternalBuildHasComponentsForNoneScope() {
			assertThrows(
				InvalidSchemaMutationException.class,
				() -> ReferenceSchema._internalBuild(
					REFERENCE_NAME,
					NamingConvention.generate(REFERENCE_NAME),
					"description", "deprecationNotice",
					"category",
					NamingConvention.generate("category"),
					false,
					Cardinality.ZERO_OR_MORE,
					null,
					Collections.emptyMap(),
					false,
					// LIVE is NONE
					ScopedReferenceIndexType.EMPTY,
					// but explicit components declared for LIVE
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(
							Scope.LIVE,
							new ReferenceIndexedComponents[]{
								ReferenceIndexedComponents.REFERENCED_ENTITY
							}
						)
					},
					Scope.NO_SCOPE,
					null,
					null, null,
					Collections.emptyMap(), Collections.emptyMap(),
					ConflictResolutionOverride.INHERITED,
					null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
				)
			);
		}

		@Test
		@DisplayName("should succeed when _internalBuild components match indexed scopes")
		void shouldSucceedWhenInternalBuildComponentsMatchIndexedScopes() {
			final ReferenceSchemaContract schema = ReferenceSchema._internalBuild(
				REFERENCE_NAME,
				NamingConvention.generate(REFERENCE_NAME),
				"description", "deprecationNotice",
				"category",
				NamingConvention.generate("category"),
				false,
				Cardinality.ZERO_OR_MORE,
				null,
				Collections.emptyMap(),
				false,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				new ScopedReferenceIndexedComponents[]{
					new ScopedReferenceIndexedComponents(
						Scope.LIVE,
						new ReferenceIndexedComponents[]{
							ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
						}
					)
				},
				Scope.NO_SCOPE,
				null,
				null, null,
				Collections.emptyMap(), Collections.emptyMap(),
				ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertNotNull(schema);
			final Set<ReferenceIndexedComponents> liveComponents =
				schema.getIndexedComponents(Scope.LIVE);
			assertEquals(2, liveComponents.size());
			assertTrue(liveComponents.contains(ReferenceIndexedComponents.REFERENCED_ENTITY));
			assertTrue(liveComponents.contains(ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY));
		}

		@Test
		@DisplayName("should switch to inherited components when new mutation has null components")
		void shouldSwitchToInheritedComponentsWhenNewMutationHasNull() {
			// Mutation1: has explicit components for LIVE scope
			final ScopedReferenceIndexedComponents[] existingComponents =
				new ScopedReferenceIndexedComponents[]{
					new ScopedReferenceIndexedComponents(
						Scope.LIVE,
						new ReferenceIndexedComponents[]{
							ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
						}
					)
				};
			final SetReferenceSchemaIndexedMutation existingMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
					},
					existingComponents
				);
			// Mutation2: has null components (inherited) — should override explicit with inherited
			final SetReferenceSchemaIndexedMutation newMutation =
				new SetReferenceSchemaIndexedMutation(
					REFERENCE_NAME,
					new ScopedReferenceIndexType[]{
						new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
					},
					null
				);

			final MutationCombinationResult<LocalEntitySchemaMutation> result =
				newMutation.combineWith(
					Mockito.mock(CatalogSchemaContract.class),
					Mockito.mock(EntitySchemaContract.class),
					existingMutation
				);

			assertNotNull(result);
			assertNotNull(result.current());
			final SetReferenceSchemaIndexedMutation combined =
				(SetReferenceSchemaIndexedMutation) result.current()[0];

			// null components in the newer mutation means "switch to inherited" — overrides explicit
			assertNull(combined.getIndexedComponentsInScopes());
		}
	}

	@Nested
	@DisplayName("Contract methods")
	class Metadata {

		@Test
		@DisplayName("should return UPSERT operation")
		void shouldReturnUpsertOperation() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, true);

			assertEquals(Operation.UPSERT, mutation.operation());
		}

		@Test
		@DisplayName("should return collection conflict key")
		void shouldReturnCollectionConflictKey() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, true);
			final List<ConflictKey> keys = new ConflictGenerationContext(new ConflictResolution(ConflictPolicy.NONE)).withEntityType(
				"testEntity", null,
				ctx -> mutation.collectConflictKeys(ctx).toList()
			);

			assertEquals(1, keys.size());
			assertInstanceOf(CollectionConflictKey.class, keys.getFirst());
		}

		@Test
		@DisplayName("should produce readable toString output")
		void shouldProduceReadableToString() {
			final SetReferenceSchemaIndexedMutation mutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, Scope.DEFAULT_SCOPES);

			final String result = mutation.toString();

			assertTrue(result.contains("Set entity reference"));
			assertTrue(result.contains(REFERENCE_NAME));
			assertTrue(result.contains("indexed"));
		}

		@Test
		@DisplayName("should return correct getIndexed for Boolean constructor variants")
		void shouldReturnCorrectGetIndexedForBooleanConstructors() {
			final SetReferenceSchemaIndexedMutation trueMutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, true);
			final SetReferenceSchemaIndexedMutation falseMutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, false);
			final SetReferenceSchemaIndexedMutation nullMutation =
				new SetReferenceSchemaIndexedMutation(REFERENCE_NAME, (Boolean) null);

			assertEquals(true, trueMutation.getIndexed());
			assertEquals(false, falseMutation.getIndexed());
			assertNull(nullMutation.getIndexed());
		}
	}
}
