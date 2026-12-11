/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026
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

package io.evitadb.api.functional.indexing;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.exception.SchemaAlteringException;
import io.evitadb.api.exception.SortableAttributeCompoundSchemaException;
import io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntityAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaProvider;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaTypeMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeFilterAccelerators;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaAcceleratedMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.UseGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.SetEntitySchemaWithHierarchyMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.
	ModifyReflectedReferenceAttributeInheritanceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.
	CreateSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.
	ModifySortableAttributeCompoundSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.
	RemoveSortableAttributeCompoundSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Predecessor;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndex;
import io.evitadb.store.catalog.OfflineCatalogImages;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.api.query.QueryConstraints.referenceContentWithAttributes;
import static io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator.SUBSTRING_SEARCH;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.INDEXING;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies sortable compound element types at schema definition time.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Sortable compound element types")
@Tag(CONTRACT)
@Tag(INDEXING)
class SortableCompoundWithNonComparableElementTest implements EvitaTestSupport, IndexingTestSupport {
	private static final String ATTRIBUTE_ORDER = "order";
	private static final String ATTRIBUTE_ORIGINAL_ORDER = "originalOrder";
	private static final String COMPOUND_CODE_ORDER = "codeOrder";

	private TestPaths paths;
	private Evita evita;

	/** Starts a fresh catalog for a schema update. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("SortableCompoundWithNonComparableElementTest");
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths)
				.server(ServerOptions.builder().closeSessionsAfterSecondsOfInactivity(-1).build())
				.build()
		);
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/** Closes the catalog and removes its test files. */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/** Declarations through the schema builder. */
	@Nested
	@DisplayName("Schema builder")
	class BuilderRefusalTest {

		/** Verifies refusal when the compound would contain an unsupported element. */
		@Test
		@DisplayName("Entity builder refuses a compound with a Predecessor element")
		void shouldRefuseEntityCompoundInBuilderWithPredecessor() {
			refuseEntityCompoundInBuilder(Predecessor.class);
		}

		/** Verifies refusal when the compound would contain an unsupported element. */
		@Test
		@DisplayName("Reference builder refuses a compound with a Predecessor element")
		void shouldRefuseReferenceCompoundInBuilderWithPredecessor() {
			refuseReferenceCompoundInBuilder(Predecessor.class);
		}

		/** Verifies refusal when the compound would contain an unsupported element. */
		@Test
		@DisplayName("Reference builder refuses a compound with a ReferencedEntityPredecessor element")
		void shouldRefuseReferenceCompoundInBuilderWithReferencedEntityPredecessor() {
			refuseReferenceCompoundInBuilder(ReferencedEntityPredecessor.class);
		}
	}

	/** Definitions and type changes sent as raw schema mutations that bypass the builder. */
	@Nested
	@DisplayName("Raw schema mutations")
	class RawMutationRefusalTest {

		/** Verifies refusal when the compound would contain an unsupported element. */
		@Test
		@DisplayName("Raw entity compound definition is refused with a Predecessor element")
		void shouldRefuseRawEntityCompoundWithPredecessor() {
			refuseRawEntityCompound(Predecessor.class);
		}

		/** Verifies refusal when the compound would contain an unsupported element. */
		@Test
		@DisplayName("Raw reference compound definition is refused with a Predecessor element")
		void shouldRefuseRawReferenceCompoundWithPredecessor() {
			refuseRawReferenceCompound(Predecessor.class);
		}

		/** Verifies refusal when the compound would contain an unsupported element. */
		@Test
		@DisplayName("Raw reference compound definition is refused with a ReferencedEntityPredecessor element")
		void shouldRefuseRawReferenceCompoundWithReferencedEntityPredecessor() {
			refuseRawReferenceCompound(ReferencedEntityPredecessor.class);
		}

		/** Verifies refusal when the compound would contain an unsupported element. */
		@Test
		@DisplayName("Raw update refuses an unsupported element declared after its entity compound")
		void shouldRefuseRawCompoundDeclaredBeforeElementWithEntity() {
			refuseRawCompoundDeclaredBeforeElement(false);
		}

		/** Verifies refusal when the compound would contain an unsupported element. */
		@Test
		@DisplayName("Raw update refuses an unsupported element declared after its reference compound")
		void shouldRefuseRawCompoundDeclaredBeforeElementWithReference() {
			refuseRawCompoundDeclaredBeforeElement(true);
		}

		/**
		 * Verifies that compound validation sees attributes declared on a reflected reference before binding.
		 *
		 * @throws AssertionError when the unsupported declared element is accepted
		 */
		@Test
		@DisplayName("An unbound reflected reference's declared compound is checked")
		void shouldRefuseUnsupportedElementDeclaredOnUnboundReflectedReference() {
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(Entities.PRODUCT).updateVia(session);
			});
			final String source = "source";
			final String reflected = "reflected";
			assertCompoundRefused(Predecessor.class, session -> session.updateEntitySchema(
				new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					new CreateReflectedReferenceSchemaMutation(
						reflected, null, null, Cardinality.ZERO_OR_MORE, Entities.PRODUCT, source, null,
						AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
					),
					new ModifyReferenceAttributeSchemaMutation(reflected, new CreateAttributeSchemaMutation(
						ATTRIBUTE_CODE, null, null, null, null, null, false, true, false, String.class, null, 0
					)),
					new ModifyReferenceAttributeSchemaMutation(reflected, new CreateAttributeSchemaMutation(
						ATTRIBUTE_ORDER, null, null, null, null, null, false, true, false, Predecessor.class, null, 0
					)),
					new ModifyReferenceSortableAttributeCompoundSchemaMutation(reflected, createCompoundMutation()),
					new CreateReferenceSchemaMutation(
						source, null, null, Cardinality.ZERO_OR_MORE, Entities.PRODUCT, true, null, false, true, false
					)
				)
			));
		}

		/** Verifies that a refused raw entity type change leaves the stored schema intact. */
		@Test
		@DisplayName("Raw mutation refuses to change an entity compound element to Predecessor")
		void shouldRefuseRawEntityElementTypeChange() {
			defineEntityCompound();
			final SealedEntitySchema before = readProductSchema();
			assertCompoundRefused(Predecessor.class, session -> session.updateEntitySchema(
				new ModifyEntitySchemaMutation(
					Entities.PRODUCT, new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Predecessor.class, 0)
				)
			));
			assertEquals(before, readProductSchema());
		}

		/** Verifies that a refused raw reference type change leaves the stored schema intact. */
		@Test
		@DisplayName("Raw mutation refuses to change a reference compound element to Predecessor")
		void shouldRefuseRawReferenceElementTypeChange() {
			defineReference(Integer.class, true);
			final SealedEntitySchema before = readProductSchema();
			assertCompoundRefused(Predecessor.class, session -> session.updateEntitySchema(
				new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					new ModifyReferenceAttributeSchemaMutation(
						Entities.BRAND, new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Predecessor.class, 0)
					)
				)
			));
			assertEquals(before, readProductSchema());
		}
	}

	/** Updates whose intermediate steps fill a compound slot, rename into it or retype it. */
	@Nested
	@DisplayName("Multi-step schema updates")
	class MultiStepUpdateTest {

		/**
		 * Verifies that attaching an unsupported global attribute leaves the entity schema intact.
		 *
		 * @throws AssertionError if the attachment is accepted or the stored schema changes
		 */
		@Test
		@DisplayName("Raw update refuses an unsupported global attribute attached after its compound")
		void shouldRefuseDeferredGlobalAttributeAttachment() {
			final ModifyEntitySchemaMutation mutation = prepareDeferredGlobalAttributeAttachment(Predecessor.class);
			final SealedEntitySchema before = readProductSchema();
			assertCompoundRefused(Predecessor.class, session -> session.updateEntitySchema(mutation));
			assertEquals(before, readProductSchema());
		}

		/**
		 * Verifies that a comparable global attribute can fill the deferred slot.
		 *
		 * @throws AssertionError if the stored schema lacks the compound or the comparable attribute
		 */
		@Test
		@DisplayName("Raw update attaches a comparable global attribute after its compound")
		void shouldAttachComparableGlobalAttributeToDeferredSlot() {
			final ModifyEntitySchemaMutation mutation = prepareDeferredGlobalAttributeAttachment(Integer.class);
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(mutation);
			});
			final SealedEntitySchema schema = readProductSchema();
			assertEquals(Integer.class, schema.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
			assertTrue(schema.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
		}

		/**
		 * Verifies that renaming an unsupported attribute into the deferred slot leaves the schema intact.
		 *
		 * @param reference whether to apply the update to a reference instead of the entity
		 * @throws AssertionError if the rename is accepted or the stored schema changes
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Raw update refuses to rename an unsupported attribute into a deferred compound slot")
		void shouldRefuseDeferredAttributeRename(boolean reference) {
			final ModifyEntitySchemaMutation mutation = prepareDeferredRename(Predecessor.class, reference);
			final SealedEntitySchema before = readProductSchema();
			assertCompoundRefused(Predecessor.class, session -> session.updateEntitySchema(mutation));
			assertEquals(before, readProductSchema());
		}

		/**
		 * Verifies that a comparable attribute can be renamed into the deferred slot.
		 *
		 * @param reference whether to apply the update to a reference instead of the entity
		 * @throws AssertionError if the stored schema does not contain the expected rename and compound
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Raw update renames a comparable attribute into a deferred compound slot")
		void shouldRenameComparableAttributeToDeferredSlot(boolean reference) {
			final ModifyEntitySchemaMutation mutation = prepareDeferredRename(Integer.class, reference);
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(mutation);
			});
			final SealedEntitySchema schema = readProductSchema();
			if (reference) {
				final ReferenceSchemaContract referenceSchema = schema.getReference(Entities.BRAND).orElseThrow();
				assertTrue(referenceSchema.getAttribute(ATTRIBUTE_ORIGINAL_ORDER).isEmpty());
				assertEquals(Integer.class, referenceSchema.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
				assertTrue(referenceSchema.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
			} else {
				assertTrue(schema.getAttribute(ATTRIBUTE_ORIGINAL_ORDER).isEmpty());
				assertEquals(Integer.class, schema.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
				assertTrue(schema.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
			}
		}

		/**
		 * Verifies that compound validation sees the comparable type assigned after a rename in the same mutation.
		 *
		 * @param reference whether to apply the update to a reference instead of the entity
		 * @throws AssertionError when the rename, retype or compound is absent from the finished schema
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("An attribute renamed into a compound can become comparable within the same mutation")
		void shouldAcceptDeferredRenameFollowedByRetype(boolean reference) {
			final LocalEntitySchemaMutation[] rename =
				prepareDeferredRename(Predecessor.class, reference).getSchemaMutations();
			final LocalEntitySchemaMutation[] mutations = Arrays.copyOf(rename, rename.length + 1);
			final ModifyAttributeSchemaTypeMutation retype =
				new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Integer.class, 0);
			mutations[rename.length] = reference ?
				new ModifyReferenceAttributeSchemaMutation(Entities.BRAND, retype) : retype;
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(Entities.PRODUCT, mutations));
			});
			final SealedEntitySchema schema = readProductSchema();
			if (reference) {
				final ReferenceSchemaContract referenceSchema = schema.getReference(Entities.BRAND).orElseThrow();
				assertEquals(Integer.class, referenceSchema.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
				assertTrue(referenceSchema.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
			} else {
				assertEquals(Integer.class, schema.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
				assertTrue(schema.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
			}
		}

		/**
		 * Verifies that removing a compound in the same mutation permits retyping one of its former elements.
		 *
		 * @throws AssertionError when the finished schema still holds the compound or the original type
		 */
		@Test
		@DisplayName("Retyping an element is allowed when the same mutation removes its compound")
		void shouldAcceptRetypeFollowedByCompoundRemoval() {
			defineEntityCompound();
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Predecessor.class, 0),
					new RemoveSortableAttributeCompoundSchemaMutation(COMPOUND_CODE_ORDER)
				));
			});
			final SealedEntitySchema schema = readProductSchema();
			assertEquals(Predecessor.class, schema.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
			assertFalse(schema.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
		}
	}

	/** Catalog-level type changes and batches checked by the catalog preflight and the ordered pass. */
	@Nested
	@DisplayName("Global type changes and catalog batches")
	class CatalogBatchTest {

		/**
		 * Verifies that a warm-up catalog retains the original type in the catalog and both consumers.
		 *
		 * @throws AssertionError if the change is accepted or any schema changes type
		 */
		@Test
		@DisplayName("Warm-up refuses the global type change before updating either consumer")
		void shouldPreserveGlobalAttributeTypesWhenWarmingUp() {
			assertGlobalTypeChangeRefused(Predecessor.class, CatalogState.WARMING_UP);
		}

		/**
		 * Verifies that a transactional catalog retains the original type in the catalog and both consumers.
		 *
		 * @throws AssertionError if the change is accepted or any schema changes type
		 */
		@Test
		@DisplayName("An alive catalog refuses the global type change and preserves both consumers")
		void shouldPreserveGlobalAttributeTypesWhenAlive() {
			assertGlobalTypeChangeRefused(Predecessor.class, CatalogState.ALIVE);
		}

		/**
		 * Verifies that the cascade sees a consumer's changed type even when the global type stays the same.
		 *
		 * @throws AssertionError when the refusal changes any consumer or the catalog attribute
		 */
		@Test
		@DisplayName("Warm-up refuses a global type mutation when a consumer's copy has a different type")
		void shouldPreserveDivergedConsumerWhenGlobalTypeIsUnchanged() {
			final List<SealedEntitySchema> before =
				SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
					session.getCatalogSchema().openForWrite()
						.withAttribute(ATTRIBUTE_ORDER, Predecessor.class).updateVia(session);
					for (final String entityType : List.of(Entities.PRODUCT, Entities.BRAND)) {
						session.defineEntitySchema(entityType)
							.withAttribute(ATTRIBUTE_CODE, String.class)
							.withGlobalAttribute(ATTRIBUTE_ORDER)
							.updateVia(session);
					}
					final List<String> cascadeOrder = session.getCatalogSchema().getEntitySchemas().stream()
						.map(EntitySchemaContract::getName)
						.toList();
					session.updateEntitySchema(new ModifyEntitySchemaMutation(
						cascadeOrder.getLast(),
						new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Integer.class, 0),
						createCompoundMutation()
					));
					return cascadeOrder.stream().map(session::getEntitySchemaOrThrowException).toList();
				});
			assertCompoundRefused(Predecessor.class, session -> session.updateCatalogSchema(
				new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Predecessor.class, 1)
			));
			SortableCompoundWithNonComparableElementTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				assertEquals(CatalogState.WARMING_UP, session.getCatalogState());
				assertEquals(0, session.getCatalogSchema().getAttribute(ATTRIBUTE_ORDER).orElseThrow()
					.getIndexedDecimalPlaces());
				for (final SealedEntitySchema consumer : before) {
					assertEquals(consumer, session.getEntitySchemaOrThrowException(consumer.getName()));
				}
				return null;
			});
		}

		/**
		 * Verifies that the dry run raises a compound refusal before an independent earlier change is exchanged.
		 *
		 * @throws AssertionError when the compound is accepted or the earlier collection changes
		 */
		@Test
		@DisplayName("A compound refusal during catalog preflight leaves an earlier collection unchanged")
		void shouldPreflightCompoundRefusalBeforeExchangingAnyCollection() {
			final ModifyEntitySchemaMutation attachment = prepareDeferredGlobalAttributeAttachment(Predecessor.class);
			final ModifyEntitySchemaMutation earlier = prepareEarlierCollectionUpdate();
			final String unrelated = "unrelated";
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.getCatalogSchema().openForWrite().withAttribute(unrelated, Integer.class).updateVia(session);
				session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
					.withGlobalAttribute(unrelated).updateVia(session);
			});
			final SealedEntitySchema productBefore = readProductSchema();
			assertCompoundRefused(Predecessor.class, session -> session.updateCatalogSchema(
				new ModifyAttributeSchemaTypeMutation(unrelated, Long.class, 0), earlier, attachment
			));
			assertNull(readBrandSchema().getDescription());
			assertEquals(productBefore, readProductSchema());
		}

		/**
		 * Verifies that an old global type in the dry run raises no spurious compound refusal, so the batch reaches its
		 * ordered pass, where the earlier global change makes the compound valid and a filter accelerator declared over
		 * stored entities is accepted: it stays dormant, see
		 * `EntityCollection#warnAboutAcceleratorsAddedOverStoredEntities`.
		 *
		 * @throws AssertionError when the batch is refused or one of its changes is missing afterwards
		 */
		@Test
		@DisplayName("A stale global type in preflight refuses neither the compound nor a dormant accelerator")
		void shouldAcceptAcceleratorWhenEarlierGlobalMutationMakesCompoundValid() {
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.getCatalogSchema().openForWrite()
					.withAttribute(ATTRIBUTE_ORDER, Predecessor.class).updateVia(session);
				session.defineEntitySchema(Entities.PRODUCT)
					.withAttribute(ATTRIBUTE_CODE, String.class, whichIs -> whichIs.filterable())
					.updateVia(session);
				session.createNewEntity(Entities.PRODUCT, 1).setAttribute(ATTRIBUTE_CODE, "A").upsertVia(session);
			});
			final ModifyEntitySchemaMutation earlier = prepareEarlierCollectionUpdate();
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(
					new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Integer.class, 0),
					earlier,
					new ModifyEntitySchemaMutation(
						Entities.PRODUCT,
						createCompoundMutation(),
						new UseGlobalAttributeSchemaMutation(ATTRIBUTE_ORDER),
						new SetAttributeSchemaAcceleratedMutation(
							ATTRIBUTE_CODE, new ScopedAttributeFilterAccelerators(Scope.LIVE, SUBSTRING_SEARCH)
						)
					)
				);
			});
			assertEquals("Updated description", readBrandSchema().getDescription());
			final SealedEntitySchema schema = readProductSchema();
			assertEquals(Integer.class, schema.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
			assertTrue(schema.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
			assertEquals(
				Set.of(SUBSTRING_SEARCH),
				schema.getAttribute(ATTRIBUTE_CODE).orElseThrow().getAcceleratorsInScope(Scope.LIVE)
			);
		}

		/**
		 * Verifies that an earlier catalog mutation can make the compound valid by the time its entity change runs.
		 *
		 * @throws AssertionError when the attachment or its compound is missing from the finished schema
		 */
		@Test
		@DisplayName("An earlier catalog mutation can make an attachment valid for a compound")
		void shouldAcceptCompoundAtItsBatchPositionWhenEarlierGlobalMutationMakesItValid() {
			final ModifyEntitySchemaMutation attachment = prepareDeferredGlobalAttributeAttachment(Predecessor.class);
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(
					new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Integer.class, 0), attachment
				);
			});
			final SealedEntitySchema schema = readProductSchema();
			assertEquals(Integer.class, schema.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
			assertTrue(schema.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
		}

		/**
		 * Shows that the pre-batch catalog snapshot cannot predict a refusal caused by an earlier global type change.
		 *
		 * @throws AssertionError when the compound is accepted or the preceding exchange reaches publication
		 */
		@Test
		@DisplayName("A compound made invalid by an earlier catalog mutation is refused in the ordered pass")
		void shouldRefuseCompoundAtItsBatchPositionWhenEarlierGlobalMutationMakesItInvalid() {
			final ModifyEntitySchemaMutation attachment = prepareDeferredGlobalAttributeAttachment(Integer.class);
			final ModifyEntitySchemaMutation earlier = prepareEarlierCollectionUpdate();
			final SealedEntitySchema productBefore = readProductSchema();
			final Evita engine = SortableCompoundWithNonComparableElementTest.this.evita;
			final SortableAttributeCompoundSchemaException refusal =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					engine, TEST_CATALOG, SortableAttributeCompoundSchemaException.class,
					() -> engine.updateCatalog(TEST_CATALOG, session -> {
						session.updateCatalogSchema(
							new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Predecessor.class, 0),
							earlier, attachment
						);
					})
				);
			assertCompoundRefusalDetails(Predecessor.class, refusal);
			CatalogUnpublishableBarrierAssertions.activateWithConflictRetry(engine, TEST_CATALOG);
			assertNull(readBrandSchema().getDescription());
			assertEquals(productBefore, readProductSchema());
			assertEquals(Integer.class, engine.getCatalogInstanceOrThrowException(TEST_CATALOG)
				.getSchema().getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
		}
	}

	/** Compounds published before the check existed, and renames that carry a compound. */
	@Nested
	@DisplayName("Stored legacy compounds and renames")
	class LegacyCompoundTest {

		/**
		 * Loads a checkpointed schema containing a legacy compound and applies an unrelated schema change.
		 *
		 * @throws AssertionError when the catalog fails to load or the unrelated update fails to preserve the compound
		 */
		@Test
		@DisplayName("A stored legacy compound survives startup and an unrelated attribute addition")
		void shouldPreserveLegacyCompoundDuringUnrelatedSchemaUpdate() {
			loadLegacyCompounds();
			final SealedEntitySchema before = readProductSchema();
			final String addedAttribute = "unrelated";
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
					.withAttribute(addedAttribute, String.class, whichIs -> whichIs.nullable())
					.updateVia(session);
			});
			final SealedEntitySchema after = readProductSchema();
			assertTrue(after.getAttribute(addedAttribute).isPresent());
			assertTrue(before.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
			assertEquals(before.getSortableAttributeCompound(COMPOUND_CODE_ORDER),
				after.getSortableAttributeCompound(COMPOUND_CODE_ORDER));
		}

		/**
		 * Replaces an inherited legacy compound with an identical local declaration and renames it in one update.
		 *
		 * @throws AssertionError when the local compound is accepted or the refusal identifies a different compound
		 */
		@Test
		@DisplayName("A new local compound cannot use the rename exemption of an inherited legacy compound")
		void shouldRefuseRenamingNewLocalCompoundThatMatchesInheritedCompound() {
			defineEntityCompound();
			defineReference(Integer.class, true);
			final String reflected = "products";
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException(Entities.BRAND).openForWrite()
					.withReflectedReferenceToEntity(reflected, Entities.PRODUCT, Entities.BRAND, whichIs -> whichIs
						.withAttributesInherited(COMPOUND_CODE_ORDER)
						.withAttribute(ATTRIBUTE_CODE, String.class)
						.withAttribute(ATTRIBUTE_ORDER, Predecessor.class))
					.updateVia(session);
			});
			reloadWithLegacyCompounds();
			final ReflectedReferenceSchema original =
				(ReflectedReferenceSchema) readBrandSchema().getReferenceOrThrowException(reflected);
			assertTrue(original.isReflectedReferenceAvailable());
			assertTrue(original.getSortableAttributeCompounds().containsKey(COMPOUND_CODE_ORDER));
			assertTrue(original.getDeclaredSortableAttributeCompounds().isEmpty());

			final String newName = "newOrder";
			final SortableAttributeCompoundSchemaException exception = assertThrows(
				SortableAttributeCompoundSchemaException.class,
				() -> SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateEntitySchema(new ModifyEntitySchemaMutation(
						Entities.BRAND,
						new ModifyReflectedReferenceAttributeInheritanceSchemaMutation(
							reflected, AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED
						),
						new ModifyReferenceSortableAttributeCompoundSchemaMutation(reflected, createCompoundMutation()),
						new ModifyReferenceSortableAttributeCompoundSchemaMutation(
							reflected,
							new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, newName)
						)
					));
				})
			);
			assertTrue(exception.getMessage().contains("`" + newName + "`"), exception::getMessage);
			assertTrue(exception.getMessage().contains("`" + ATTRIBUTE_ORDER + "`"), exception::getMessage);
			assertTrue(exception.getMessage().contains(Predecessor.class.getSimpleName()), exception::getMessage);
			assertEquals(original, readBrandSchema().getReferenceOrThrowException(reflected));
		}

		/**
		 * Renames a stored legacy compound that a bound reflected reference declares itself.
		 *
		 * @throws AssertionError when the rename is refused or the renamed compound's elements change
		 */
		@Test
		@DisplayName("A stored legacy compound declared on a reflected reference can be renamed")
		void shouldRenameLegacyCompoundDeclaredOnReflectedReference() {
			defineReference(Integer.class, false);
			final String reflected = "products";
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException(Entities.BRAND).openForWrite()
					.withReflectedReferenceToEntity(reflected, Entities.PRODUCT, Entities.BRAND, whichIs -> whichIs
						.withoutAttributesInherited()
						.withAttribute(ATTRIBUTE_CODE, String.class)
						.withAttribute(ATTRIBUTE_ORDER, Integer.class)
						.withSortableAttributeCompound(
							COMPOUND_CODE_ORDER,
							AttributeElement.attributeElement(ATTRIBUTE_CODE),
							AttributeElement.attributeElement(ATTRIBUTE_ORDER)
						))
					.updateVia(session);
			});
			reloadWithLegacyReflectedCompound(reflected);
			final ReflectedReferenceSchema original =
				(ReflectedReferenceSchema) readBrandSchema().getReferenceOrThrowException(reflected);
			assertTrue(original.isReflectedReferenceAvailable());
			assertTrue(original.getDeclaredSortableAttributeCompounds().containsKey(COMPOUND_CODE_ORDER));
			assertEquals(Predecessor.class, original.getDeclaredAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());

			final String newName = "renamedOrder";
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(
					Entities.BRAND,
					new ModifyReferenceSortableAttributeCompoundSchemaMutation(
						reflected, new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, newName)
					)
				));
			});

			final ReflectedReferenceSchema updated =
				(ReflectedReferenceSchema) readBrandSchema().getReferenceOrThrowException(reflected);
			assertEquals(
				List.of(
					AttributeElement.attributeElement(ATTRIBUTE_CODE),
					AttributeElement.attributeElement(ATTRIBUTE_ORDER)
				),
				updated.getDeclaredSortableAttributeCompound(newName).orElseThrow().getAttributeElements()
			);
		}

		/**
		 * Renames a reference carrying a compound that was written with an unsupported element type.
		 *
		 * @throws AssertionError when the rename fails to preserve the compound
		 */
		@Test
		@DisplayName("A reference rename preserves its stored legacy compound")
		void shouldRenameReferenceWithLegacyCompound() {
			loadLegacyCompounds();
			final String newName = "maker";
			final ReferenceSchemaContract original = readProductSchema().getReference(Entities.BRAND).orElseThrow();
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(new ModifyEntitySchemaMutation(
					Entities.PRODUCT, new ModifyReferenceSchemaNameMutation(Entities.BRAND, newName)
				));
			});
			final SealedEntitySchema updated = readProductSchema();
			assertTrue(updated.getReference(Entities.BRAND).isEmpty());
			assertEquals(
				original.getSortableAttributeCompounds(),
				updated.getReference(newName).orElseThrow().getSortableAttributeCompounds()
			);
		}

		/**
		 * Renames a stored legacy compound in each supported scope.
		 *
		 * @param reference whether the compound belongs to a reference
		 * @throws AssertionError when the renamed compound is missing or its elements change
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("A stored legacy compound can be renamed")
		void shouldRenameLegacyCompound(boolean reference) {
			loadLegacyCompounds();
			final String newName = "renamedOrder";
			final ModifySortableAttributeCompoundSchemaNameMutation rename =
				new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, newName);
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					reference
						? new ModifyReferenceSortableAttributeCompoundSchemaMutation(Entities.BRAND, rename)
						: rename
				));
			});
			final SealedEntitySchema updated = readProductSchema();
			final SortableAttributeCompoundSchemaProvider<?, ?> owner =
				reference ? updated.getReference(Entities.BRAND).orElseThrow() : updated;
			assertEquals(
				List.of(
					AttributeElement.attributeElement(ATTRIBUTE_CODE),
					AttributeElement.attributeElement(ATTRIBUTE_ORDER)
				),
				owner.getSortableAttributeCompound(newName).orElseThrow().getAttributeElements()
			);
		}

		/**
		 * Verifies that a new compound at a freed name must have comparable elements.
		 *
		 * @throws AssertionError when the recreated compound is accepted or the stored schema changes
		 */
		@Test
		@DisplayName("Recreating a legacy compound after renaming it requires comparable elements")
		void shouldRefuseRecreatingLegacyCompoundWhenRenameFreesItsName() {
			loadLegacyCompounds();
			final SealedEntitySchema before = readProductSchema();
			final String newName = "renamedOrder";

			final SortableAttributeCompoundSchemaException exception = assertThrows(
				SortableAttributeCompoundSchemaException.class,
				() -> SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateEntitySchema(new ModifyEntitySchemaMutation(
						Entities.PRODUCT,
						new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, newName),
						createCompoundMutation()
					));
				})
			);
			assertTrue(exception.getMessage().contains("`" + COMPOUND_CODE_ORDER + "`"), exception::getMessage);
			assertTrue(exception.getMessage().contains(Predecessor.class.getSimpleName()), exception::getMessage);
			assertEquals(before, readProductSchema());
		}

		/**
		 * Renames a stored legacy entity compound twice within one update.
		 *
		 * @throws AssertionError when the chained rename is refused or the final compound's elements change
		 */
		@Test
		@DisplayName("A stored legacy compound can be renamed twice in one update")
		void shouldRenameLegacyCompoundWhenRenamesAreChained() {
			loadLegacyCompounds();
			final String intermediateName = "renamedOrder";
			final String finalName = "finalOrder";
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, intermediateName),
					new ModifySortableAttributeCompoundSchemaNameMutation(intermediateName, finalName)
				));
			});

			assertEquals(
				List.of(
					AttributeElement.attributeElement(ATTRIBUTE_CODE),
					AttributeElement.attributeElement(ATTRIBUTE_ORDER)
				),
				readProductSchema().getSortableAttributeCompound(finalName).orElseThrow().getAttributeElements()
			);
		}

		/**
		 * Renames a reference carrying a stored legacy compound and renames it back within one update.
		 *
		 * @throws AssertionError when the update is refused or the reference's compounds change
		 */
		@Test
		@DisplayName("A reference renamed back in one update keeps its stored legacy compound")
		void shouldKeepLegacyCompoundWhenReferenceIsRenamedBack() {
			loadLegacyCompounds();
			final String temporaryName = "maker";
			final ReferenceSchemaContract original = readProductSchema().getReference(Entities.BRAND).orElseThrow();
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					new ModifyReferenceSchemaNameMutation(Entities.BRAND, temporaryName),
					new ModifyReferenceSchemaNameMutation(temporaryName, Entities.BRAND)
				));
			});

			assertEquals(
				original.getSortableAttributeCompounds(),
				readProductSchema().getReference(Entities.BRAND).orElseThrow().getSortableAttributeCompounds()
			);
		}

		/**
		 * Changes the element type while renaming both the reference and the compound.
		 *
		 * @throws AssertionError when the finished compound is accepted or the schema changes after refusal
		 */
		@Test
		@DisplayName("A rename still refuses a newly non-comparable compound element")
		void shouldRefuseRenamedCompoundWithNewlyNonComparableElement() {
			defineReference(Integer.class, true);
			final SealedEntitySchema before = readProductSchema();
			final String newReferenceName = "maker";
			final String newCompoundName = "renamedOrder";
			final SortableAttributeCompoundSchemaException exception = assertThrows(
				SortableAttributeCompoundSchemaException.class,
				() -> SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(new ModifyEntitySchemaMutation(
						Entities.PRODUCT,
						new ModifyReferenceSortableAttributeCompoundSchemaMutation(
							Entities.BRAND,
							new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, newCompoundName)
						),
						new ModifyReferenceSchemaNameMutation(Entities.BRAND, newReferenceName),
						new ModifyReferenceAttributeSchemaMutation(
							newReferenceName,
							new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Predecessor.class, 0)
						)
					));
				})
			);
			assertTrue(exception.getMessage().contains(newCompoundName));
			assertTrue(exception.getMessage().contains(Predecessor.class.getSimpleName()));
			assertEquals(before, readProductSchema());
		}

		/**
		 * Repeats an unchanged compound declaration while adding an unrelated attribute.
		 *
		 * @param reference whether to re-declare the reference compound
		 * @throws AssertionError when the compound changes or the unrelated attribute is missing
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("The builder accepts an unchanged declaration of a stored legacy compound")
		void shouldRedeclareUnchangedLegacyCompound(boolean reference) {
			loadLegacyCompounds();
			final SealedEntitySchema before = readProductSchema();
			final String addedAttribute = "unrelated";
			final AttributeElement[] elements = {
				AttributeElement.attributeElement(ATTRIBUTE_CODE), AttributeElement.attributeElement(ATTRIBUTE_ORDER)
			};
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final EntitySchemaBuilder builder =
					session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite();
				builder.withAttribute(addedAttribute, String.class, whichIs -> whichIs.nullable());
				if (reference) {
					builder.withReferenceToEntity(
						Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs.withSortableAttributeCompound(COMPOUND_CODE_ORDER, elements)
					);
				} else {
					builder.withSortableAttributeCompound(COMPOUND_CODE_ORDER, elements);
				}
				builder.updateVia(session);
			});
			final SealedEntitySchema after = readProductSchema();
			assertTrue(after.getAttribute(addedAttribute).isPresent());
			assertEquals(before.getSortableAttributeCompounds(), after.getSortableAttributeCompounds());
			assertEquals(
				before.getReference(Entities.BRAND).orElseThrow().getSortableAttributeCompounds(),
				after.getReference(Entities.BRAND).orElseThrow().getSortableAttributeCompounds()
			);
		}

		/**
		 * Replaces the compound with a different element order that still includes the unsupported attribute.
		 *
		 * @param reference whether to replace the reference compound
		 * @throws AssertionError when the changed declaration is accepted or the stored schema changes
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("The builder refuses a changed legacy compound declaration")
		void shouldRefuseRedeclaringLegacyCompoundWithChangedElements(boolean reference) {
			loadLegacyCompounds();
			final SealedEntitySchema before = readProductSchema();
			final AttributeElement[] elements = {
				AttributeElement.attributeElement(ATTRIBUTE_ORDER), AttributeElement.attributeElement(ATTRIBUTE_CODE)
			};
			assertCompoundRefused(Predecessor.class, session -> {
				final EntitySchemaBuilder builder =
					session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite();
				if (reference) {
					builder.withReferenceToEntity(
						Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs.withoutSortableAttributeCompound(COMPOUND_CODE_ORDER)
							.withSortableAttributeCompound(COMPOUND_CODE_ORDER, elements)
					);
				} else {
					builder.withoutSortableAttributeCompound(COMPOUND_CODE_ORDER)
						.withSortableAttributeCompound(COMPOUND_CODE_ORDER, elements);
				}
			});
			assertEquals(before, readProductSchema());
		}

		/**
		 * Removes a stored legacy compound, which is the way to repair a schema that holds one.
		 *
		 * @param reference whether to remove the reference compound
		 * @param builder whether to remove it through the schema builder instead of a raw mutation
		 * @throws AssertionError when the removal is refused, the compound stays, or a write into its former elements
		 *                        fails
		 */
		@ParameterizedTest
		@CsvSource({"false, false", "false, true", "true, false", "true, true"})
		@DisplayName("A stored legacy compound can be removed")
		void shouldRemoveLegacyCompound(boolean reference, boolean builder) {
			loadLegacyCompounds();
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				if (builder) {
					final EntitySchemaBuilder schemaBuilder =
						session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite();
					if (reference) {
						schemaBuilder.withReferenceToEntity(
							Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
							whichIs -> whichIs.withoutSortableAttributeCompound(COMPOUND_CODE_ORDER)
						);
					} else {
						schemaBuilder.withoutSortableAttributeCompound(COMPOUND_CODE_ORDER);
					}
					schemaBuilder.updateVia(session);
				} else {
					final RemoveSortableAttributeCompoundSchemaMutation removal =
						new RemoveSortableAttributeCompoundSchemaMutation(COMPOUND_CODE_ORDER);
					session.updateEntitySchema(new ModifyEntitySchemaMutation(
						Entities.PRODUCT,
						reference
							? new ModifyReferenceSortableAttributeCompoundSchemaMutation(Entities.BRAND, removal)
							: removal
					));
				}
			});
			final SealedEntitySchema updated = readProductSchema();
			final SortableAttributeCompoundSchemaProvider<?, ?> owner =
				reference ? updated.getReference(Entities.BRAND).orElseThrow() : updated;
			assertFalse(owner.getSortableAttributeCompound(COMPOUND_CODE_ORDER).isPresent());
			assertEquals(Predecessor.class, owner.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				if (reference) {
					session.createNewEntity(Entities.BRAND, 1).upsertVia(session);
					session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(Entities.BRAND, 1, whichIs -> whichIs
							.setAttribute(ATTRIBUTE_CODE, "A")
							.setAttribute(ATTRIBUTE_ORDER, Predecessor.HEAD))
						.upsertVia(session);
				} else {
					session.createNewEntity(Entities.PRODUCT, 1)
						.setAttribute(ATTRIBUTE_CODE, "A")
						.setAttribute(ATTRIBUTE_ORDER, Predecessor.HEAD)
						.upsertVia(session);
				}
			});
			final SealedEntity product = SortableCompoundWithNonComparableElementTest.this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					return session.getEntity(
						Entities.PRODUCT, 1, attributeContentAll(), referenceContentWithAttributes(Entities.BRAND)
					).orElseThrow();
				}
			);
			if (reference) {
				final ReferenceContract brand = product.getReference(Entities.BRAND, 1).orElseThrow();
				assertEquals("A", brand.getAttribute(ATTRIBUTE_CODE));
				assertEquals(Predecessor.HEAD, brand.getAttribute(ATTRIBUTE_ORDER));
			} else {
				assertEquals("A", product.getAttribute(ATTRIBUTE_CODE));
				assertEquals(Predecessor.HEAD, product.getAttribute(ATTRIBUTE_ORDER));
			}
		}

		/**
		 * Retypes the unsupported element of a stored legacy compound to a comparable type.
		 *
		 * @param reference whether to retype the element of the reference compound
		 * @throws AssertionError when the retype is refused or the compound's elements change
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Retyping the unsupported element of a stored legacy compound to a comparable type is accepted")
		void shouldAcceptRetypingLegacyCompoundElementToComparableType(boolean reference) {
			loadLegacyCompounds();
			final SortableAttributeCompoundSchemaContract originalCompound = (
				reference ? readProductSchema().getReference(Entities.BRAND).orElseThrow() : readProductSchema()
			).getSortableAttributeCompound(COMPOUND_CODE_ORDER).orElseThrow();
			final ModifyAttributeSchemaTypeMutation retype =
				new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Integer.class, 0);
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					reference ? new ModifyReferenceAttributeSchemaMutation(Entities.BRAND, retype) : retype
				));
			});
			final SealedEntitySchema updated = readProductSchema();
			final SortableAttributeCompoundSchemaProvider<?, ?> owner =
				reference ? updated.getReference(Entities.BRAND).orElseThrow() : updated;
			assertEquals(Integer.class, owner.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
			assertEquals(
				originalCompound.getAttributeElements(),
				owner.getSortableAttributeCompound(COMPOUND_CODE_ORDER).orElseThrow().getAttributeElements()
			);
		}
	}

	/** Hierarchy root initialization in the same schema update as the compound check. */
	@Nested
	@DisplayName("Hierarchy initialization")
	class HierarchyInitializationTest {

		/**
		 * Enables hierarchy in an update that the finished-schema compound check refuses in the ordered pass, then
		 * enables it again on its own. The global attribute the batch creates and the entity attaches makes the
		 * preflight dry run give up, so the refusal happens after the mutation loop that enabled the hierarchy.
		 *
		 * @throws AssertionError when the refused update leaves root nodes behind or the later enable fails
		 */
		@Test
		@DisplayName("A refused update that enables hierarchy leaves no root nodes behind")
		void shouldNotInitializeHierarchyWhenSchemaUpdateIsRefusedAfterEnablingIt() {
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(Entities.PRODUCT)
					.withAttribute(ATTRIBUTE_CODE, String.class, whichIs -> whichIs.filterable())
					.withAttribute(ATTRIBUTE_ORDER, Predecessor.class, whichIs -> whichIs.nullable())
					.updateVia(session);
				session.createNewEntity(Entities.PRODUCT, 1).setAttribute(ATTRIBUTE_CODE, "A").upsertVia(session);
			});
			final String unrelated = "unrelated";
			final SetEntitySchemaWithHierarchyMutation enable =
				new SetEntitySchemaWithHierarchyMutation(true, new Scope[] {Scope.LIVE});
			assertCompoundRefused(Predecessor.class, session -> session.updateCatalogSchema(
				new CreateGlobalAttributeSchemaMutation(
					unrelated, null, null, AttributeUniquenessType.NOT_UNIQUE,
					GlobalAttributeUniquenessType.NOT_UNIQUE, false, false, false, true, false, String.class,
					null, 0
				),
				new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					new UseGlobalAttributeSchemaMutation(unrelated),
					enable,
					createCompoundMutation()
				)
			));
			assertFalse(readProductSchema().isWithHierarchy());
			assertArrayEquals(new int[0], readProductGlobalIndex().getRootHierarchyNodes().getArray());

			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(Entities.PRODUCT, enable));
			});

			assertTrue(readProductSchema().isWithHierarchy());
			assertArrayEquals(new int[] {1}, readProductGlobalIndex().getRootHierarchyNodes().getArray());
		}

		/**
		 * Applies a transient hierarchy enable and then a separate enable on a populated collection.
		 *
		 * @throws AssertionError when either update leaves the root nodes inconsistent with the schema
		 */
		@Test
		@DisplayName("Hierarchy roots are initialized only when the finished schema enables hierarchy")
		void shouldInitializeHierarchyOnlyWhenFinishedSchemaEnablesIt() {
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(Entities.PRODUCT).updateVia(session);
				session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
			});
			final SetEntitySchemaWithHierarchyMutation enable =
				new SetEntitySchemaWithHierarchyMutation(true, new Scope[] {Scope.LIVE});
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(
					Entities.PRODUCT, enable, new SetEntitySchemaWithHierarchyMutation(false, null)
				));
			});
			assertFalse(readProductSchema().isWithHierarchy());
			assertArrayEquals(new int[0], readProductGlobalIndex().getRootHierarchyNodes().getArray());

			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(Entities.PRODUCT, enable));
			});

			assertTrue(readProductSchema().isWithHierarchy());
			assertArrayEquals(new int[] {1}, readProductGlobalIndex().getRootHierarchyNodes().getArray());
		}
	}

	/** Element types the compound sort index can compare. */
	@Nested
	@DisplayName("Supported element types")
	class SupportedElementTypesTest {

		/**
		 * Writes a value for every supported kind of comparator in a compound index and reads the entity back.
		 *
		 * @throws AssertionError when the compound loses an element or the entity does not keep its values
		 */
		@Test
		@DisplayName("A compound of comparable and specially supported types remains writable")
		void shouldWriteCompoundWithSupportedElementTypes() {
			SortableCompoundWithNonComparableElementTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(Entities.PRODUCT)
					.withAttribute(ATTRIBUTE_CODE, String.class)
					.withAttribute(ATTRIBUTE_ORDER, Integer.class)
					.withAttribute("currency", Currency.class)
					.withAttribute("language", Locale.class)
					.withAttribute("rank", long.class)
					.withSortableAttributeCompound(
						COMPOUND_CODE_ORDER,
						AttributeElement.attributeElement(ATTRIBUTE_CODE),
						AttributeElement.attributeElement(ATTRIBUTE_ORDER),
						AttributeElement.attributeElement("currency"),
						AttributeElement.attributeElement("language"),
						AttributeElement.attributeElement("rank")
					)
					.updateVia(session);
				session.createNewEntity(Entities.PRODUCT, 1)
					.setAttribute(ATTRIBUTE_CODE, "A")
					.setAttribute(ATTRIBUTE_ORDER, 1)
					.setAttribute("currency", Currency.getInstance("EUR"))
					.setAttribute("language", Locale.ENGLISH)
					.setAttribute("rank", 2L)
					.upsertVia(session);
			});

			assertEquals(
				List.of(
					AttributeElement.attributeElement(ATTRIBUTE_CODE),
					AttributeElement.attributeElement(ATTRIBUTE_ORDER),
					AttributeElement.attributeElement("currency"),
					AttributeElement.attributeElement("language"),
					AttributeElement.attributeElement("rank")
				),
				readProductSchema().getSortableAttributeCompound(COMPOUND_CODE_ORDER).orElseThrow()
					.getAttributeElements()
			);
			final SealedEntity product = SortableCompoundWithNonComparableElementTest.this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					return session.getEntity(Entities.PRODUCT, 1, attributeContentAll()).orElseThrow();
				}
			);
			assertEquals("A", product.getAttribute(ATTRIBUTE_CODE));
			assertEquals(Integer.valueOf(1), product.getAttribute(ATTRIBUTE_ORDER));
			assertEquals(Currency.getInstance("EUR"), product.getAttribute("currency"));
			assertEquals(Locale.ENGLISH, product.getAttribute("language"));
			assertEquals(Long.valueOf(2L), product.getAttribute("rank"));
		}
	}

	/**
	 * Verifies that the entity builder rejects an unsupported compound during definition.
	 *
	 * @param type the unsupported compound element type
	 * @throws AssertionError when the builder accepts the compound or the refusal identifies the wrong element
	 */
	private void refuseEntityCompoundInBuilder(@Nonnull Class<? extends Serializable> type) {
		assertCompoundRefused(
			type,
			session -> session.defineEntitySchema(Entities.PRODUCT)
				.withAttribute(ATTRIBUTE_CODE, String.class, whichIs -> whichIs.nullable())
				.withAttribute(ATTRIBUTE_ORDER, type, whichIs -> whichIs.nullable())
				.withSortableAttributeCompound(
					COMPOUND_CODE_ORDER,
					AttributeElement.attributeElement(ATTRIBUTE_CODE),
					AttributeElement.attributeElement(ATTRIBUTE_ORDER)
				)
		);
	}

	/**
	 * Verifies that the reference builder rejects an unsupported compound during definition.
	 *
	 * @param type the unsupported compound element type
	 * @throws AssertionError when the builder accepts the compound or the refusal identifies the wrong element
	 */
	private void refuseReferenceCompoundInBuilder(@Nonnull Class<? extends Serializable> type) {
		assertCompoundRefused(type, session -> {
			session.defineEntitySchema(Entities.BRAND).updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT)
				.withReferenceToEntity(
					Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs.indexedForFilteringAndPartitioning()
						.withAttribute(ATTRIBUTE_CODE, String.class, thatIs -> thatIs.nullable())
						.withAttribute(ATTRIBUTE_ORDER, type, thatIs -> thatIs.nullable())
						.withSortableAttributeCompound(
							COMPOUND_CODE_ORDER,
							AttributeElement.attributeElement(ATTRIBUTE_CODE),
							AttributeElement.attributeElement(ATTRIBUTE_ORDER)
						)
				);
		});
	}

	/**
	 * Verifies refusal when a raw mutation defines an entity compound.
	 *
	 * @param type the unsupported compound element type
	 * @throws AssertionError when the definition is accepted or the stored schema changes
	 */
	private void refuseRawEntityCompound(@Nonnull Class<? extends Serializable> type) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT)
				.withAttribute(ATTRIBUTE_CODE, String.class)
				.withAttribute(ATTRIBUTE_ORDER, type)
				.updateVia(session);
		});
		final SealedEntitySchema before = readProductSchema();
		assertCompoundRefused(type, session -> session.updateEntitySchema(
			new ModifyEntitySchemaMutation(Entities.PRODUCT, createCompoundMutation())
		));
		assertEquals(before, readProductSchema());
	}

	/**
	 * Verifies refusal when a raw mutation defines a reference compound.
	 *
	 * @param type the unsupported compound element type
	 * @throws AssertionError when the definition is accepted or the stored schema changes
	 */
	private void refuseRawReferenceCompound(@Nonnull Class<? extends Serializable> type) {
		defineReference(type, false);
		final SealedEntitySchema before = readProductSchema();
		assertCompoundRefused(type, session -> session.updateEntitySchema(
			new ModifyEntitySchemaMutation(
				Entities.PRODUCT,
				new ModifyReferenceSortableAttributeCompoundSchemaMutation(Entities.BRAND, createCompoundMutation())
			)
		));
		assertEquals(before, readProductSchema());
	}

	/**
	 * Verifies refusal when a raw update declares the compound before one of its elements.
	 *
	 * @param reference whether to apply the mutations to a reference instead of the entity
	 */
	private void refuseRawCompoundDeclaredBeforeElement(boolean reference) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.BRAND).updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT)
				.withAttribute(ATTRIBUTE_CODE, String.class)
				.withReferenceToEntity(
					Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs.indexedForFilteringAndPartitioning()
						.withAttribute(ATTRIBUTE_CODE, String.class)
				)
				.updateVia(session);
		});
		final CreateAttributeSchemaMutation element = new CreateAttributeSchemaMutation(
			ATTRIBUTE_ORDER, null, null, null, null, null,
			false, true, false, Predecessor.class, null, 0
		);
		final ModifyEntitySchemaMutation mutation = reference
			? new ModifyEntitySchemaMutation(
				Entities.PRODUCT,
				new ModifyReferenceSortableAttributeCompoundSchemaMutation(Entities.BRAND, createCompoundMutation()),
				new ModifyReferenceAttributeSchemaMutation(Entities.BRAND, element)
			)
			: new ModifyEntitySchemaMutation(Entities.PRODUCT, createCompoundMutation(), element);
		assertCompoundRefused(Predecessor.class, session -> session.updateEntitySchema(mutation));
	}

	/**
	 * Puts the compound on the second consumer in cascade order and checks all three stored types after refusal.
	 *
	 * @param type the unsupported type to request
	 * @param catalogState the state in which to attempt the change
	 * @throws SortableAttributeCompoundSchemaException if setup unexpectedly refuses the compound
	 * @throws AssertionError if the refusal or stored schemas differ from what is expected
	 */
	private void assertGlobalTypeChangeRefused(
		@Nonnull Class<? extends Serializable> type,
		@Nonnull CatalogState catalogState
	) {
		final List<String> consumers = this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite().withAttribute(ATTRIBUTE_ORDER, Integer.class).updateVia(session);
			for (final String entityType : List.of(Entities.PRODUCT, Entities.BRAND)) {
				session.defineEntitySchema(entityType)
					.withAttribute(ATTRIBUTE_CODE, String.class)
					.withGlobalAttribute(ATTRIBUTE_ORDER)
					.updateVia(session);
			}
			final List<String> cascadeOrder = session.getCatalogSchema().getEntitySchemas().stream()
				.map(EntitySchemaContract::getName)
				.toList();
			session.updateEntitySchema(
				new ModifyEntitySchemaMutation(cascadeOrder.getLast(), createCompoundMutation())
			);
			if (catalogState == CatalogState.ALIVE) {
				session.goLiveAndClose();
			}
			return cascadeOrder;
		});

		this.evita.queryCatalog(TEST_CATALOG, session -> {
			assertEquals(catalogState, session.getCatalogState());
			assertEquals(consumers, session.getCatalogSchema().getEntitySchemas().stream()
				.map(EntitySchemaContract::getName)
				.toList());
			return null;
		});
		assertCompoundRefused(type, session -> session.updateCatalogSchema(
			new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, type, 0)
		));
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			assertAll(
				() -> assertEquals(
					Integer.class, session.getCatalogSchema().getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType(),
					"Catalog attribute"
				),
				() -> assertEquals(Integer.class, session.getEntitySchemaOrThrowException(consumers.getFirst())
					.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType(), "First consuming collection"),
				() -> assertEquals(Integer.class, session.getEntitySchemaOrThrowException(consumers.getLast())
					.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType(), "Second consuming collection")
			);
			return null;
		});
	}

	/**
	 * Defines the global attribute and prepares a batch that declares a compound before attaching it.
	 *
	 * @param type the global attribute type
	 * @return the batch to apply to the entity
	 * @throws SchemaAlteringException if the fixture schemas are refused
	 */
	@Nonnull
	private ModifyEntitySchemaMutation prepareDeferredGlobalAttributeAttachment(
		@Nonnull Class<? extends Serializable> type
	) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite().withAttribute(ATTRIBUTE_ORDER, type).updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT).withAttribute(ATTRIBUTE_CODE, String.class).updateVia(session);
		});
		return new ModifyEntitySchemaMutation(
			Entities.PRODUCT, createCompoundMutation(), new UseGlobalAttributeSchemaMutation(ATTRIBUTE_ORDER)
		);
	}

	/**
	 * Defines the original attribute and prepares a batch that declares its future compound before the rename.
	 *
	 * @param type the existing attribute type
	 * @param reference whether to apply the update to a reference instead of the entity
	 * @return the batch to apply to the entity
	 * @throws SchemaAlteringException if the fixture schemas are refused
	 */
	@Nonnull
	private ModifyEntitySchemaMutation prepareDeferredRename(
		@Nonnull Class<? extends Serializable> type, boolean reference
	) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.BRAND).updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT)
				.withAttribute(ATTRIBUTE_CODE, String.class)
				.withAttribute(ATTRIBUTE_ORIGINAL_ORDER, type)
				.withReferenceToEntity(
					Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs.indexedForFilteringAndPartitioning()
						.withAttribute(ATTRIBUTE_CODE, String.class)
						.withAttribute(ATTRIBUTE_ORIGINAL_ORDER, type)
				)
				.updateVia(session);
		});
		final ModifyAttributeSchemaNameMutation rename =
			new ModifyAttributeSchemaNameMutation(ATTRIBUTE_ORIGINAL_ORDER, ATTRIBUTE_ORDER);
		return reference
			? new ModifyEntitySchemaMutation(
				Entities.PRODUCT,
				new ModifyReferenceSortableAttributeCompoundSchemaMutation(Entities.BRAND, createCompoundMutation()),
				new ModifyReferenceAttributeSchemaMutation(Entities.BRAND, rename)
			)
			: new ModifyEntitySchemaMutation(Entities.PRODUCT, createCompoundMutation(), rename);
	}

	/**
	 * Publishes legacy entity and reference compounds with unsupported element types and reloads the catalog.
	 *
	 * @throws AssertionError when either legacy type is missing after startup
	 */
	private void loadLegacyCompounds() {
		defineEntityCompound();
		defineReference(Integer.class, true);
		reloadWithLegacyCompounds();
	}

	/**
	 * Rewrites the product schema offline and reopens the existing catalog.
	 *
	 * @throws AssertionError when either legacy type is missing after startup
	 */
	private void reloadWithLegacyCompounds() {
		final EvitaConfiguration configuration = this.evita.getConfiguration();
		final CatalogSchemaContract catalogSchema =
			this.evita.queryCatalog(TEST_CATALOG, session -> {
				return session.getCatalogSchema();
			});
		this.evita.close();
		OfflineCatalogImages.rewriteEntitySchema(
			configuration, TEST_CATALOG, Entities.PRODUCT,
			stored -> {
				final Map<String, EntityAttributeSchemaContract> attributes =
					new LinkedHashMap<>(stored.getAttributes());
				final EntityAttributeSchemaContract legacyAttribute =
					new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Predecessor.class, 0)
						.mutate(catalogSchema, attributes.get(ATTRIBUTE_ORDER), EntityAttributeSchemaContract.class);
				attributes.put(ATTRIBUTE_ORDER, legacyAttribute);
				return (EntitySchema) new ModifyReferenceAttributeSchemaMutation(
					Entities.BRAND, new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Predecessor.class, 0)
				).mutate(
					catalogSchema, EntitySchema._internalBuildWithAttributes(stored, stored.version() + 1, attributes)
				);
			}
		);
		this.evita = new Evita(configuration);
		this.evita.waitUntilFullyInitialized();
		final SealedEntitySchema schema = readProductSchema();
		assertEquals(Predecessor.class, schema.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType());
		assertEquals(
			Predecessor.class, schema.getReference(Entities.BRAND).orElseThrow()
				.getAttribute(ATTRIBUTE_ORDER).orElseThrow().getType()
		);
	}

	/**
	 * Rewrites the order attribute that a reflected reference of the brand schema declares to `Predecessor` offline
	 * and reopens the existing catalog.
	 *
	 * @param reflected the name of the reflected reference declaring the attribute
	 */
	private void reloadWithLegacyReflectedCompound(@Nonnull String reflected) {
		final EvitaConfiguration configuration = this.evita.getConfiguration();
		final CatalogSchemaContract catalogSchema =
			this.evita.queryCatalog(TEST_CATALOG, session -> {
				return session.getCatalogSchema();
			});
		this.evita.close();
		OfflineCatalogImages.rewriteEntitySchema(
			configuration, TEST_CATALOG, Entities.BRAND,
			stored -> (EntitySchema) new ModifyReferenceAttributeSchemaMutation(
				reflected, new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_ORDER, Predecessor.class, 0)
			).mutate(catalogSchema, stored)
		);
		this.evita = new Evita(configuration);
		this.evita.waitUntilFullyInitialized();
	}

	/**
	 * Creates the independent collection and builds a description change to put before the mutation under test.
	 *
	 * @return the mutation for the earlier collection
	 */
	@Nonnull
	private ModifyEntitySchemaMutation prepareEarlierCollectionUpdate() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.BRAND).updateVia(session);
		});
		return new ModifyEntitySchemaMutation(
			Entities.BRAND, new ModifyEntitySchemaDescriptionMutation("Updated description")
		);
	}

	/**
	 * Reads the current schema of the independent collection.
	 *
	 * @return the stored brand schema
	 */
	@Nonnull
	private SealedEntitySchema readBrandSchema() {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			return session.getEntitySchemaOrThrowException(Entities.BRAND);
		});
	}

	/** Creates a compound over optional entity attributes. */
	private void defineEntityCompound() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT)
				.withAttribute(ATTRIBUTE_CODE, String.class, whichIs -> whichIs.nullable())
				.withAttribute(ATTRIBUTE_ORDER, Integer.class, whichIs -> whichIs.nullable())
				.withSortableAttributeCompound(
					COMPOUND_CODE_ORDER,
					AttributeElement.attributeElement(ATTRIBUTE_CODE),
					AttributeElement.attributeElement(ATTRIBUTE_ORDER)
				)
				.updateVia(session);
		});
	}

	/**
	 * Defines the reference attributes before a raw schema update.
	 *
	 * @param type the type of the order attribute
	 * @param withCompound whether to define the compound during setup
	 */
	private void defineReference(@Nonnull Class<? extends Serializable> type, boolean withCompound) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.BRAND).updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT)
				.withReferenceToEntity(
					Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
					whichIs -> {
						whichIs.indexedForFilteringAndPartitioning()
							.withAttribute(ATTRIBUTE_CODE, String.class)
							.withAttribute(ATTRIBUTE_ORDER, type);
						if (withCompound) {
							whichIs.withSortableAttributeCompound(
								COMPOUND_CODE_ORDER,
								AttributeElement.attributeElement(ATTRIBUTE_CODE),
								AttributeElement.attributeElement(ATTRIBUTE_ORDER)
							);
						}
					}
				)
				.updateVia(session);
		});
	}

	/**
	 * Creates the raw mutation for both entity and reference compounds.
	 *
	 * @return the compound creation mutation
	 */
	@Nonnull
	private static CreateSortableAttributeCompoundSchemaMutation createCompoundMutation() {
		return new CreateSortableAttributeCompoundSchemaMutation(
			COMPOUND_CODE_ORDER, null, null, new Scope[] {Scope.LIVE},
			AttributeElement.attributeElement(ATTRIBUTE_CODE),
			AttributeElement.attributeElement(ATTRIBUTE_ORDER)
		);
	}

	/**
	 * Reads the current schema in a new session.
	 *
	 * @return the stored product schema
	 */
	@Nonnull
	private SealedEntitySchema readProductSchema() {
		return this.evita.queryCatalog(
			TEST_CATALOG, session -> {
				return session.getEntitySchemaOrThrowException(Entities.PRODUCT);
			}
		);
	}

	/**
	 * Reads the global index of the product collection held by the current catalog instance.
	 *
	 * @return the product global index
	 * @throws NullPointerException when the collection has no global index
	 */
	@Nonnull
	private EntityIndex readProductGlobalIndex() {
		return Objects.requireNonNull(IndexingTestSupport.getGlobalIndex(
			this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG)
				.getCollectionForEntityOrThrowException(Entities.PRODUCT)
		));
	}

	/**
	 * Asserts that a schema definition identifies the offending compound element.
	 *
	 * @param type the unsupported compound element type
	 * @param update the schema update to perform
	 */
	private void assertCompoundRefused(
		@Nonnull Class<? extends Serializable> type,
		@Nonnull Consumer<EvitaSessionContract> update
	) {
		final SortableAttributeCompoundSchemaException exception = assertThrows(
			SortableAttributeCompoundSchemaException.class,
			() -> this.evita.updateCatalog(TEST_CATALOG, update)
		);
		assertCompoundRefusalDetails(type, exception);
	}

	/** Checks that the original refusal identifies the offending compound and element type. */
	private static void assertCompoundRefusalDetails(
		@Nonnull Class<? extends Serializable> type, @Nonnull SortableAttributeCompoundSchemaException exception
	) {
		assertTrue(exception.getMessage().contains(COMPOUND_CODE_ORDER));
		assertTrue(exception.getMessage().contains("`" + ATTRIBUTE_ORDER + "`"));
		assertTrue(exception.getMessage().contains(type.getSimpleName()));
	}
}
