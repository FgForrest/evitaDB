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


package io.evitadb.api.functional.schema;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.exception.EntityTypeAlreadyPresentInCatalogSchemaException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.exception.SortableAttributeCompoundSchemaException;
import io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.SettledStateLatch;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.analysis.NormalizingAnalysisStep;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaNormalizedMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.UseGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.RemoveEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.
	CreateSortableAttributeCompoundSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.buffer.DataStoreMemoryBuffer;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.exception.CatalogUnpublishableException;
import io.evitadb.dataType.Predecessor;
import io.evitadb.dataType.Scope;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeNormalizationStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.schema.EntitySchemaStoragePart;
import io.evitadb.store.model.header.EntityCollectionFileHeader;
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
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static io.evitadb.api.CatalogState.ALIVE;
import static io.evitadb.api.CatalogState.INACTIVE;
import static io.evitadb.api.CatalogState.WARMING_UP;
import static io.evitadb.api.TransactionContract.CommitBehavior.WAIT_FOR_CHANGES_VISIBLE;
import static io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.activateWithConflictRetry;
import static io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier;
import static io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.subscribeToSettledState;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.attributeEquals;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.directRelation;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.hierarchyWithinRootSelf;
import static io.evitadb.api.query.QueryConstraints.referenceHaving;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.lowercase;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.normalizingStep;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.trim;
import static io.evitadb.test.Entities.BRAND;
import static io.evitadb.test.Entities.CATEGORY;
import static io.evitadb.test.Entities.PRODUCT;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.HIERARCHY;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.utils.ReflectionUtils.getNonnullFieldValue;
import static io.evitadb.test.utils.ReflectionUtils.setFieldValue;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises publication and normalization after refused catalog schema batches through real sessions. */
@DisplayName("Normalization after warm-up schema refusal")
@Tag(ENGINE)
@Tag(SCHEMA)
class NormalizationAfterWarmUpSchemaRefusalTest implements EvitaTestSupport {

	private TestPaths paths;
	private Evita evita;

	/** Starts a real engine with an isolated, warming-up catalog. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("NormalizationAfterWarmUpSchemaRefusalTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/** Closes the engine and deletes its fixture. */
	@AfterEach
	void tearDown() {
		try {
			this.evita.close();
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/** Refusals after collection exchanges require recovery from the bootstrap. */
	@Nested
	@DisplayName("After a collection exchange")
	class LateRefusal {

		/** A later PRODUCT refusal preserves the last published schemas and actual filter behavior on activation. */
		@ParameterizedTest(name = "{0} accepted collection mutations")
		@ValueSource(ints = {1, 2, 3})
		@DisplayName("should deactivate and reload the published normalization after a late compound refusal")
		void shouldDeactivateAfterLateCompoundRefusal(int acceptedMutations) {
			publishInitialCollections();
			final Catalog original = catalog();
			final SortableAttributeCompoundSchemaException failure = assertRefusalRaisesTheBarrier(
				evita, TEST_CATALOG, SortableAttributeCompoundSchemaException.class,
				() -> evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(BRAND, 2).upsertVia(session);
					session.updateCatalogSchema(refusedBatch(acceptedMutations, true));
				})
			);
			assertEquals("codePosition", failure.getSortableAttributeCompoundSchema().getName());
			assertBarrierCause(original, failure);
			activateWithConflictRetry(evita, TEST_CATALOG);
			assertEquals(WARMING_UP, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertOriginalSchemas(session);
				assertTrue(session.getEntity(BRAND, 1).isPresent());
				assertTrue(session.getEntity(BRAND, 2).isEmpty(), "The refused writer's data must remain unpublished");
				writeAndCheckOriginalFilters(session);
			});
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertOriginalSchemas(session);
				assertOriginalFilters(session);
			});
		}

		/** Once the batch has exchanged a schema, the same refusal requires a reload from the bootstrap. */
		@Test
		@DisplayName("Reloads the published schemas when reflected rebind preflight is refused after an exchange")
		void shouldDeactivateAfterLateReflectedRebindPreflightRefusal() {
			publishReflectedNormalizationSchemas();
			final Catalog original = catalog();
			final InvalidSchemaMutationException failure = assertRefusalRaisesTheBarrier(
				evita, TEST_CATALOG, InvalidSchemaMutationException.class,
				() -> evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(
						new ModifyEntitySchemaMutation(
							PRODUCT, new ModifyAttributeSchemaDescriptionMutation("unrelated", "Accepted first")
						),
						refusedReflectedNormalization()
					);
				})
			);
			assertTrue(failure.getMessage().contains("not-installed"));
			assertBarrierCause(original, failure);
			activateWithConflictRetry(evita, TEST_CATALOG);
			assertNotSame(original, catalog());
			assertEquals(WARMING_UP, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertOriginalReflectedNormalizations(session);
				assertNull(session.getEntitySchemaOrThrowException(PRODUCT)
					.getAttribute("unrelated").orElseThrow().getDescription());
			});
		}

		/** A later refusal discards either a newly attached global attribute or a cascade renaming one. */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("should reload the published global declaration and attachment after a late refusal")
		void shouldReloadGlobalAttachmentAfterLateRefusal(boolean rename) {
			publishInitialCollections();
			if (rename) {
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.getCatalogSchema().openForWrite()
						.withAttribute("sharedCode", String.class,
							attribute -> attribute.filterable().nullable().normalized(trim()))
						.updateVia(session);
					session.defineEntitySchema(BRAND).withGlobalAttribute("sharedCode").updateVia(session);
				});
			}
			final Catalog original = catalog();
			final SortableAttributeCompoundSchemaException failure = assertRefusalRaisesTheBarrier(
				evita, TEST_CATALOG, SortableAttributeCompoundSchemaException.class,
				() -> evita.updateCatalog(TEST_CATALOG, session -> {
					final List<LocalCatalogSchemaMutation> mutations = new ArrayList<>();
					if (rename) {
						mutations.add(new ModifyAttributeSchemaNameMutation("sharedCode", "renamedCode"));
					} else {
						Collections.addAll(mutations, session.getCatalogSchema().openForWrite()
							.withAttribute("sharedCode", String.class,
								attribute -> attribute.filterable().nullable().normalized(trim()))
							.toMutation().orElseThrow().getSchemaMutations());
						mutations.add(new ModifyEntitySchemaMutation(
							BRAND, new UseGlobalAttributeSchemaMutation("sharedCode")
						));
					}
					Collections.addAll(mutations, refusedBatch(0, true));
					session.updateCatalogSchema(mutations.toArray(LocalCatalogSchemaMutation[]::new));
				})
			);
			assertBarrierCause(original, failure);
			activateWithConflictRetry(evita, TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, session -> {
				final SealedEntitySchema brand = session.getEntitySchemaOrThrowException(BRAND);
				assertEquals(rename, session.getCatalogSchema().getAttribute("sharedCode").isPresent());
				assertEquals(rename, brand.getAttribute("sharedCode").isPresent());
				assertTrue(session.getCatalogSchema().getAttribute("renamedCode").isEmpty());
				assertTrue(brand.getAttribute("renamedCode").isEmpty());
				if (rename) {
					assertEquals(List.of(trim()), brand.getAttribute("sharedCode").orElseThrow().getNormalization());
					session.createNewEntity(BRAND, 3).setAttribute("sharedCode", " MiXeD ").upsertVia(session);
					assertTrue(matchesAttribute(session, BRAND, "sharedCode", "MiXeD"));
					assertFalse(matchesAttribute(session, BRAND, "sharedCode", "mixed"));
				}
			});
		}

		/**
		 * A failure of a cascade applied right after its catalog mutation must reach the writer unchanged after
		 * unwinding through the nested cascade batch and the batch enclosing it.
		 */
		@Test
		@DisplayName("should preserve the first refusal when an ordered cascade exchanges collections")
		void shouldPreserveTheOriginalFailureFromTheCascade() {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.getCatalogSchema().openForWrite()
					.withAttribute("sharedCode", String.class,
						attribute -> attribute.filterable().normalized(trim()))
					.updateVia(session);
				for (final String type : List.of(BRAND, CATEGORY)) {
					session.defineEntitySchema(type).withGlobalAttribute("sharedCode").updateVia(session);
				}
			});

			final Catalog original = catalog();
			final InvalidSchemaMutationException injected = new InvalidSchemaMutationException("Cascade schema write");
			final AtomicInteger writes = new AtomicInteger();
			for (final String type : List.of(BRAND, CATEGORY)) {
				failSecondCascadeSchemaWrite(original, type, writes, injected);
			}
			final InvalidSchemaMutationException failure = assertRefusalRaisesTheBarrier(
				evita, TEST_CATALOG, InvalidSchemaMutationException.class,
				() -> evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(new SetAttributeSchemaNormalizedMutation("sharedCode", lowercase()));
				})
			);
			assertEquals(2, writes.get());
			assertSame(injected, failure);
			assertBarrierCause(original, failure);
			activateWithConflictRetry(evita, TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertEquals(List.of(trim()),
					session.getCatalogSchema().getAttribute("sharedCode").orElseThrow().getNormalization());
				for (final String type : List.of(BRAND, CATEGORY)) {
					assertEquals(List.of(trim()), session.getEntitySchemaOrThrowException(type)
						.getAttribute("sharedCode").orElseThrow().getNormalization());
					session.createNewEntity(type, 1).setAttribute("sharedCode", " MiXeD ").upsertVia(session);
					assertTrue(matchesAttribute(session, type, "sharedCode", "MiXeD"));
					assertFalse(matchesAttribute(session, type, "sharedCode", "mixed"));
				}
			});
		}
	}

	/** An idempotent declaration can change the built-with policy without exchanging a schema. */
	@Nested
	@DisplayName("Normalization-only changes")
	class PolicyOnlyRefusal {

		/** Reapplying the declaration after deleting its keys raises the barrier once the later create refuses. */
		@ParameterizedTest(name = "compacting inline flush={0}, nested cascade={1}")
		@CsvSource({"false, false", "true, false", "false, true"})
		@DisplayName("should deactivate after a late refusal when only the effective normalization policy changes")
		void shouldDeactivateAfterPolicyOnlyRefusal(boolean compact, boolean cascade) {
			prepareRetainedPolicy(compact, cascade);
			final Catalog original = catalog();
			final EntityCollection before = original.getCollectionForEntityOrThrowException(BRAND);
			final int generation = fileGeneration(before);
			final EntitySchema schema = before.getInternalSchema();
			assertRefusalWithoutExchangeRaisesTheBarrier(original, before, session -> {
				session.deleteEntity(BRAND, 1);
				if (compact) {
					createCompactionWaste(session);
				}
				final List<LocalCatalogSchemaMutation> mutations = new ArrayList<>();
				mutations.add(cascade ?
					new ModifyAttributeSchemaDescriptionMutation("shared", "Adopted description") :
					new ModifyEntitySchemaMutation(BRAND, new SetAttributeSchemaNormalizedMutation("code", lowercase()))
				);
				if (compact) {
					mutations.add(new RemoveEntitySchemaMutation("MissingCollection"));
				}
				mutations.add(new CreateEntitySchemaMutation(BRAND));
				session.updateCatalogSchema(mutations.toArray(LocalCatalogSchemaMutation[]::new));
			});

			activateWithConflictRetry(evita, TEST_CATALOG);
			final EntityCollection restored = catalog().getCollectionForEntityOrThrowException(BRAND);
			final int recoveredGeneration = fileGeneration(restored);
			assertEquals(compact, recoveredGeneration > generation, "Only the inline flush should compact");
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertEquals(!compact, session.getEntity(BRAND, 1).isPresent());
				assertEquals(schema.version(), session.getEntitySchemaOrThrowException(BRAND).version());
				session.createNewEntity(BRAND, 2).setAttribute("code", "MiXeD").upsertVia(session);
				assertTrue(matchesAttribute(session, BRAND, "code", "MiXeD"));
				assertEquals(compact, matchesAttribute(session, BRAND, "code", "mixed"));
			});
		}

		/** Reapplying a global declaration with no keys changes the adopter's effective policy without an exchange. */
		@Test
		@DisplayName("should deactivate after a refused batch changes a global row adopted by a collection")
		void shouldDeactivateAfterRefusalOfGlobalPolicyOnlyChange() {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.getCatalogSchema().openForWrite()
					.withAttribute("code", String.class, attr -> attr.filterable().nullable().normalized(trim()))
					.updateVia(session);
				session.defineEntitySchema(BRAND).withGlobalAttribute("code").updateVia(session);
				session.createNewEntity(BRAND, 1).setAttribute("code", " KeEp ").upsertVia(session);
				session.updateCatalogSchema(new SetAttributeSchemaNormalizedMutation("code", lowercase()));
				assertEquals(List.of(lowercase()),
					session.getCatalogSchema().getAttribute("code").orElseThrow().getNormalization());
				assertTrue(matchesAttribute(session, BRAND, "code", "KeEp"));
				assertFalse(matchesAttribute(session, BRAND, "code", "keep"));
			});

			final Catalog original = catalog();
			final EntityCollection brand = original.getCollectionForEntityOrThrowException(BRAND);
			assertEquals(List.of(trim()), original.getGlobalAttributeNormalizationRows().get("code"));
			assertRefusalWithoutExchangeRaisesTheBarrier(original, brand, session -> {
				session.deleteEntity(BRAND, 1);
				session.updateCatalogSchema(
					new SetAttributeSchemaNormalizedMutation("code", lowercase()),
					new CreateEntitySchemaMutation(BRAND)
				);
			});

			activateWithConflictRetry(evita, TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntity(BRAND, 1).isPresent());
				session.createNewEntity(BRAND, 2).setAttribute("code", " MiXeD ").upsertVia(session);
				assertTrue(matchesAttribute(session, BRAND, "code", "MiXeD"));
				assertFalse(matchesAttribute(session, BRAND, "code", "mixed"));
			});
		}

		/** A global row unused by every collection can be restored while the writer continues. */
		@Test
		@DisplayName("should keep the writer usable after a refused change to an unadopted global row")
		void shouldContinueAfterRefusalOfUnadoptedGlobalRowChange() {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.getCatalogSchema().openForWrite()
					.withAttribute("code", String.class, attr -> attr.filterable().nullable().normalized(trim()))
					.updateVia(session);
				session.defineEntitySchema(BRAND).updateVia(session);
			});
			final Catalog original = catalog();
			assertEquals(List.of(trim()), original.getGlobalAttributeNormalizationRows().get("code"));
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertThrows(EntityTypeAlreadyPresentInCatalogSchemaException.class, () -> session.updateCatalogSchema(
					new SetAttributeSchemaNormalizedMutation("code", lowercase()),
					new CreateEntitySchemaMutation(BRAND)
				));
				assertTrue(original.isPublishable());
				assertEquals(List.of(trim()), original.getGlobalAttributeNormalizationRows().get("code"));
				session.createNewEntity(BRAND, 1).upsertVia(session);
			});
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntity(BRAND, 1).isPresent());
				assertEquals(List.of(trim()),
					session.getCatalogSchema().getAttribute("code").orElseThrow().getNormalization());
			});
		}

		/** A compacted replacement with the same delegate and policy leaves the writer usable. */
		@Test
		@DisplayName("should keep the writer usable after compaction with an unchanged normalization policy")
		void shouldContinueAfterWrapperOnlyCompaction() {
			prepareRetainedPolicy(true, false);
			final Catalog original = catalog();
			final EntityCollection before = original.getCollectionForEntityOrThrowException(BRAND);
			evita.updateCatalog(TEST_CATALOG, session -> {
				createCompactionWaste(session);
				assertThrows(EntityTypeAlreadyPresentInCatalogSchemaException.class, () -> session.updateCatalogSchema(
					new RemoveEntitySchemaMutation("MissingCollection"), new CreateEntitySchemaMutation(BRAND)
				));
				final EntityCollection after = original.getCollectionForEntityOrThrowException(BRAND);
				assertNotSame(before, after, "The inline flush must install the compacted wrapper");
				assertSame(before.getInternalSchema(), after.getInternalSchema());
				assertEquals(before.getNormalizationPolicy(), after.getNormalizationPolicy());
				assertTrue(original.isPublishable());
				session.createNewEntity(BRAND, 2).setAttribute("code", " MiXeD ").upsertVia(session);
			});
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertTrue(matchesAttribute(session, BRAND, "code", "MiXeD"));
				assertFalse(matchesAttribute(session, BRAND, "code", "mixed"));
			});
		}
	}

	/** A hierarchy disabled again by the writer that enabled it can be enabled by a later writer. */
	@Nested
	@DisplayName("Hierarchy enablement")
	@Tag(HIERARCHY)
	class HierarchyEnablement {

		/** Publishes a disabled schema and then enables hierarchy again in a separate writer. */
		@ParameterizedTest(name = "live catalog: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("should publish a disabled schema after toggling hierarchy and allow a later enablement")
		void shouldReenableHierarchyAfterPublishingEnableThenDisable(boolean live) {
			publishNonHierarchicalCategories();
			if (live) {
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
			}
			evita.updateCatalog(TEST_CATALOG, session -> {
				enableCategoryHierarchy(session);
				session.getEntitySchemaOrThrowException(CATEGORY).openForWrite().withoutHierarchy().updateVia(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			if (!live) {
				reopenCatalog();
			}
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertEquals(live ? ALIVE : WARMING_UP, session.getCatalogState());
				assertFalse(session.getEntitySchemaOrThrowException(CATEGORY).isWithHierarchy());
				assertTrue(session.getEntity(CATEGORY, 1).isPresent());
				assertTrue(session.getEntity(CATEGORY, 3).isPresent());
			});
			evita.updateCatalog(
				TEST_CATALOG, NormalizationAfterWarmUpSchemaRefusalTest::enableCategoryHierarchy,
				WAIT_FOR_CHANGES_VISIBLE
			);
			evita.queryCatalog(TEST_CATALOG, NormalizationAfterWarmUpSchemaRefusalTest::assertCategoryHierarchyRoots);
		}
	}

	/** Ordinary refusals and transactional rollback preserve availability. */
	@Nested
	@DisplayName("Recoverable refusals")
	class RecoverableRefusal {

		/** A normalization refusal during preflight leaves the warm-up catalog writable. */
		@Test
		@DisplayName("Keeps the warm-up catalog active after a prospective reflected rebind is refused")
		void shouldStayPublishableAfterReflectedRebindPreflightRefusal() {
			publishReflectedNormalizationSchemas();
			final Catalog original = catalog();
			final InvalidSchemaMutationException failure = assertThrows(
				InvalidSchemaMutationException.class,
				() -> evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(refusedReflectedNormalization());
				})
			);
			assertTrue(failure.getMessage().contains("not-installed"));
			assertSame(original, catalog());
			assertEquals(WARMING_UP, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			assertTrue(original.isPublishable());
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertOriginalReflectedNormalizations(session);
				session.createNewEntity(CATEGORY, 1).upsertVia(session);
				session.createNewEntity(PRODUCT, 1)
					.setReference("categories", 1, reference -> reference.setAttribute("code", " MiXeD "))
					.upsertVia(session);
				assertTrue(matchesReflectedCode(session, "MiXeD"));
				assertFalse(matchesReflectedCode(session, "mixed"));
			});
		}

		/** The dry run must refuse before applying even an earlier valid mutation. */
		@Test
		@DisplayName("should keep the warm-up writer usable after a preflight refusal")
		void shouldContinueAfterPreflightRefusal() {
			publishInitialCollections();
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertThrows(
					SortableAttributeCompoundSchemaException.class,
					() -> session.updateCatalogSchema(refusedBatch(1, false))
				);
				// a refusal from the ordered pass would have exchanged BRAND first and raised the barrier
				assertTrue(catalog().isPublishable());
				assertOriginalSchemas(session);
				writeAndCheckOriginalFilters(session);
			});
			evita.queryCatalog(TEST_CATALOG, NormalizationAfterWarmUpSchemaRefusalTest::assertOriginalFilters);
		}

		/** The global attachment defers preflight, but PRODUCT refuses before its first collection exchange. */
		@Test
		@DisplayName("should keep the warm-up writer usable when the first collection refuses before exchange")
		void shouldContinueAfterOrderedRefusalBeforeFirstExchange() {
			publishInitialCollections();
			evita.updateCatalog(TEST_CATALOG, session -> {
				final SortableAttributeCompoundSchemaException failure = assertThrows(
					SortableAttributeCompoundSchemaException.class,
					() -> session.updateCatalogSchema(refusedBatch(0, true))
				);
				assertFalse(Arrays.stream(failure.getStackTrace()).anyMatch(frame ->
					frame.getMethodName().equals("verifyEntitySchemaMutationsApplicable")));
				assertTrue(catalog().isPublishable());
				assertOriginalSchemas(session);
				writeAndCheckOriginalFilters(session);
			});
			evita.queryCatalog(TEST_CATALOG, NormalizationAfterWarmUpSchemaRefusalTest::assertOriginalFilters);
		}

		/** A provider refusal leaves the roots empty and allows a corrected update in the same warm-up writer. */
		@Test
		@Tag(FULLTEXT)
		@Tag(HIERARCHY)
		@DisplayName("should initialize roots only on the corrected update in the same warm-up writer")
		void shouldRetryHierarchyAfterProviderRefusalInSameWriter() {
			publishNonHierarchicalCategories();
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertEquals(WARMING_UP, session.getCatalogState());
				assertHierarchyProviderRefused(session);
				assertTrue(catalog().isPublishable());
				assertAll(
					() -> assertEquals(List.of(), categoryRoots(), "Refused update left hierarchy roots"),
					() -> acceptHierarchyAndAssertRoots(session)
				);
			});
		}

		/** A later valid DDL flush and a session close must leave the reopened collection without roots. */
		@Test
		@Tag(FULLTEXT)
		@Tag(HIERARCHY)
		@DisplayName("should keep refused hierarchy roots out of later warm-up publications")
		void shouldNotPublishRefusedHierarchyRootsDuringWarmUp() {
			publishNonHierarchicalCategories();
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertHierarchyProviderRefused(session);
				assertTrue(catalog().isPublishable());
				// A later write enrolls CATEGORY's global index in the flush.
				session.createNewEntity(CATEGORY, 5).upsertVia(session);
				// Creating the collection requests the inline DDL flush while this writer is still open.
				session.defineEntitySchema(BRAND).updateVia(session);
			});

			reopenCatalog();
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertEquals(WARMING_UP, session.getCatalogState());
				assertEquals(Set.of(CATEGORY, BRAND), session.getAllEntityTypes());
				assertTrue(session.getEntity(CATEGORY, 1).isPresent());
				assertTrue(session.getEntity(CATEGORY, 3).isPresent());
				assertTrue(session.getEntity(CATEGORY, 5).isPresent());
				assertFalse(session.getEntitySchemaOrThrowException(CATEGORY).isWithHierarchy());
				assertEquals(List.of(), categoryRoots(), "Reopened schema has hierarchy disabled");
			});
		}

		/** Transaction rollback discards the refused hierarchy change and a new writer can enable it. */
		@Test
		@Tag(FULLTEXT)
		@Tag(HIERARCHY)
		@DisplayName("should discard refused hierarchy roots on live transaction rollback")
		void shouldDiscardHierarchyRootsAfterLiveProviderRefusal() {
			publishNonHierarchicalCategories();
			evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
			assertThrows(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
				assertEquals(ALIVE, session.getCatalogState());
				assertHierarchyProviderRefused(session);
				assertTrue(session.isRollbackOnly());
			}));
			assertTrue(catalog().isPublishable());
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertFalse(session.getEntitySchemaOrThrowException(CATEGORY).isWithHierarchy());
				assertEquals(List.of(), categoryRoots(), "Rolled-back update left hierarchy roots");
			});
			evita.updateCatalog(
				TEST_CATALOG, NormalizationAfterWarmUpSchemaRefusalTest::acceptHierarchyAndAssertRoots,
				WAIT_FOR_CHANGES_VISIBLE
			);
		}

		/** A failed policy write leaves root cleanup to rollback in live mode and undoes roots directly in warm-up. */
		@ParameterizedTest(name = "live catalog: {0}")
		@ValueSource(booleans = {false, true})
		@Tag(FULLTEXT)
		@Tag(HIERARCHY)
		@DisplayName("should clear rebuilt roots when policy persistence fails after seeding")
		void shouldClearRebuiltRootsWhenPolicyPersistenceFailsAfterSeeding(boolean live) {
			publishNonHierarchicalCategories();
			if (live) {
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
			}
			final InvalidSchemaMutationException injected =
				new InvalidSchemaMutationException("Normalization policy write");
			final AtomicReference<List<Integer>> rootsAtFailure = new AtomicReference<>();
			final AtomicReference<List<Integer>> rootsAtRestore = new AtomicReference<>();
			final EntityCollection category = catalog().getCollectionForEntityOrThrowException(CATEGORY);
			interceptCollectionBufferCalls(category, (method, args) -> {
				if ("update".equals(method) && args[1] instanceof AttributeNormalizationStoragePart &&
					rootsAtFailure.compareAndSet(null, categoryRoots())) {
					throw injected;
				}
				if ("removeByPrimaryKey".equals(method) && args[2] == AttributeNormalizationStoragePart.class) {
					rootsAtRestore.compareAndSet(null, categoryRoots());
				}
			});
			final Consumer<EvitaSessionContract> attempt = session -> {
				assertSame(injected, assertThrows(InvalidSchemaMutationException.class,
					() -> enableHierarchyWithNormalization(session, trim())));
				assertEquals(live, session.isRollbackOnly());
			};
			if (live) {
				assertThrows(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, attempt));
			} else {
				evita.updateCatalog(TEST_CATALOG, attempt);
			}
			assertEquals(List.of(1, 3), rootsAtFailure.get());
			assertEquals(live ? List.of(1, 3) : List.of(), rootsAtRestore.get());
			assertTrue(catalog().isPublishable());
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertFalse(session.getEntitySchemaOrThrowException(CATEGORY).isWithHierarchy());
				assertEquals(List.of(), categoryRoots());
			});
		}

		/** A failed write of a policy that changes without a schema exchange puts the previous policy back. */
		@Test
		@Tag(FULLTEXT)
		@DisplayName("should restore the normalization policy when a policy-only adoption fails")
		void shouldRestoreNormalizationPolicyWhenPolicyOnlyAdoptionFails() {
			prepareRetainedPolicy(false, false);
			final EntityCollection brand = catalog().getCollectionForEntityOrThrowException(BRAND);
			final EntitySchema schema = brand.getInternalSchema();
			final InvalidSchemaMutationException injected =
				new InvalidSchemaMutationException("Normalization policy write");
			final AtomicReference<EntitySchema> schemaAtFailure = new AtomicReference<>();
			interceptCollectionBufferCalls(brand, (method, args) -> {
				if ("update".equals(method) && args[1] instanceof AttributeNormalizationStoragePart &&
					schemaAtFailure.compareAndSet(null, brand.getInternalSchema())) {
					throw injected;
				}
			});
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.deleteEntity(BRAND, 1);
				final InvalidSchemaMutationException failure = assertThrows(
					InvalidSchemaMutationException.class,
					() -> session.updateCatalogSchema(new ModifyEntitySchemaMutation(
						BRAND, new SetAttributeSchemaNormalizedMutation("code", lowercase())
					))
				);
				assertSame(injected, failure);
				assertSame(schema, schemaAtFailure.get(), "The reapplied declaration must not exchange the schema");
				assertTrue(catalog().isPublishable());
				session.createNewEntity(BRAND, 2).setAttribute("code", "MiXeD").upsertVia(session);
				assertTrue(matchesAttribute(session, BRAND, "code", "MiXeD"));
				assertFalse(matchesAttribute(session, BRAND, "code", "mixed"));
			});
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertTrue(matchesAttribute(session, BRAND, "code", "MiXeD"));
				assertFalse(matchesAttribute(session, BRAND, "code", "mixed"));
			});
		}

		/** An ALIVE transaction discards the exchanged collection and subsequent writes without deactivation. */
		@Test
		@DisplayName("should keep the live catalog publishable and aligned after transaction rollback")
		void shouldRollBackLateRefusalInAliveCatalog() {
			publishInitialCollections();
			evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
			assertThrows(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
				assertThrows(SortableAttributeCompoundSchemaException.class,
					() -> session.updateCatalogSchema(refusedBatch(1, true)));
				assertEquals(List.of(lowercase()), session.getEntitySchemaOrThrowException(BRAND)
					.getAttribute("code").orElseThrow().getNormalization(), "BRAND exchanged before the refusal");
				assertTrue(session.isRollbackOnly());
			}));
			assertTrue(catalog().isPublishable());
			assertEquals(ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertOriginalSchemas(session);
				writeAndCheckOriginalFilters(session);
			}, WAIT_FOR_CHANGES_VISIBLE);
			evita.queryCatalog(TEST_CATALOG, NormalizationAfterWarmUpSchemaRefusalTest::assertOriginalFilters);
		}
	}

	/** Publishes a collection with two stored keys and hierarchy disabled. */
	private void publishNonHierarchicalCategories() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(CATEGORY).updateVia(session);
			session.createNewEntity(CATEGORY, 1).upsertVia(session);
			session.createNewEntity(CATEGORY, 3).upsertVia(session);
		});
	}

	/** Reopens the same catalog from its published bootstrap. */
	private void reopenCatalog() {
		this.evita.close();
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.waitUntilFullyInitialized();
	}

	/** Enables hierarchy without changing any other schema property or writing any entity. */
	private static void enableCategoryHierarchy(@Nonnull EvitaSessionContract session) {
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite().withHierarchy().updateVia(session);
	}

	/** Observes the real index because hierarchy queries require an enabled hierarchy in the schema. */
	@Nonnull
	private List<Integer> categoryRoots() {
		return Arrays.stream(catalog().getCollectionForEntityOrThrowException(CATEGORY)
			.getGlobalIndex().getRootHierarchyNodes().getArray()).boxed().toList();
	}

	/** Checks that the provider refused the combined update and the original schema is still visible. */
	private static void assertHierarchyProviderRefused(@Nonnull EvitaSessionContract session) {
		final InvalidSchemaMutationException refusal = assertThrows(InvalidSchemaMutationException.class,
			() -> enableHierarchyWithNormalization(session, normalizingStep("absent")));
		assertTrue(refusal.getMessage().contains("absent"), refusal::getMessage);
		final SealedEntitySchema schema = session.getEntitySchemaOrThrowException(CATEGORY);
		assertFalse(schema.isWithHierarchy());
		assertTrue(schema.getAttribute("code").isEmpty());
	}

	/** Retries with an installed provider and queries just the hierarchy's roots. */
	private static void acceptHierarchyAndAssertRoots(@Nonnull EvitaSessionContract session) {
		enableHierarchyWithNormalization(session, trim());
		assertCategoryHierarchyRoots(session);
	}

	/** Verifies that every stored category is a direct root through the public query API. */
	private static void assertCategoryHierarchyRoots(@Nonnull EvitaSessionContract session) {
		assertTrue(session.getEntitySchemaOrThrowException(CATEGORY).isWithHierarchy());
		assertEquals(
			List.of(1, 3),
			session.queryList(
				query(collection(CATEGORY), filterBy(hierarchyWithinRootSelf(directRelation()))), EntityReference.class
			).stream().map(EntityReference::getPrimaryKey).sorted().toList()
		);
	}

	/** Sends hierarchy enablement and the normalized attribute as one entity schema update. */
	private static void enableHierarchyWithNormalization(
		@Nonnull EvitaSessionContract session, @Nonnull NormalizingAnalysisStep step
	) {
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withHierarchy()
			.withAttribute("code", String.class, attribute -> attribute.filterable().nullable().normalized(step))
			.updateVia(session);
	}

	/**
	 * Publishes BRAND and CATEGORY with a filterable, unnormalized `code`, PRODUCT with a trimmed `code` and a
	 * `position` predecessor, and one BRAND entity without a `code`. No collection holds a `code` key, so a new
	 * normalization takes effect as soon as its schema is exchanged.
	 */
	private void publishInitialCollections() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			assertEquals(WARMING_UP, session.getCatalogState());
			for (final String type : List.of(BRAND, CATEGORY)) {
				session.defineEntitySchema(type)
					.withAttribute("code", String.class, attribute -> attribute.filterable().nullable())
					.updateVia(session);
			}
			session.defineEntitySchema(PRODUCT)
				.withAttribute("code", String.class, attribute -> attribute.filterable().normalized(trim()))
				.withAttribute("position", Predecessor.class, attribute -> attribute.nullable())
				.updateVia(session);
			session.createNewEntity(BRAND, 1).upsertVia(session);
		});
	}

	/** Reads the physical file generation from the embedded storage service's collection header. */
	private static int fileGeneration(@Nonnull EntityCollection collection) {
		return ((EntityCollectionFileHeader) collection.getEntityCollectionHeader()).entityTypeFileIndex();
	}

	/** Publishes a lowercase declaration whose populated filter index still uses trim. */
	private void prepareRetainedPolicy(boolean compact, boolean cascade) {
		if (compact) {
			final EvitaConfiguration base = newTestEvitaConfigurationBuilder(this.paths).build();
			this.evita.close();
			this.evita = new Evita(EvitaConfiguration.builder(base)
				.storage(StorageOptions.builder(base.storage())
					.fileSizeCompactionThresholdBytes(16_384)
					.minimalActiveRecordShare(0.9)
					.minCompactionIntervalMilliseconds(0)
					.build())
				.build());
			this.evita.waitUntilFullyInitialized();
		}
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(BRAND)
				.withAttribute("code", String.class, attribute -> attribute.filterable().nullable().normalized(trim()))
				.withAttribute("payload", String.class, attribute -> attribute.nullable())
				.updateVia(session);
			if (cascade) {
				session.getCatalogSchema().openForWrite()
					.withAttribute("shared", String.class, attribute -> attribute.nullable()).updateVia(session);
				session.getEntitySchemaOrThrowException(BRAND).openForWrite().withGlobalAttribute("shared")
					.updateVia(session);
				// The later catalog-level description mutation is idempotent on this adopter.
				session.updateEntitySchema(new ModifyEntitySchemaMutation(
					BRAND, new ModifyAttributeSchemaDescriptionMutation("shared", "Adopted description")
				));
			}
			session.createNewEntity(BRAND, 1).setAttribute("code", " KeEp ").upsertVia(session);
			session.updateCatalogSchema(new ModifyEntitySchemaMutation(
				BRAND, new SetAttributeSchemaNormalizedMutation("code", lowercase())
			));
			assertEquals(List.of(lowercase()), session.getEntitySchemaOrThrowException(BRAND)
				.getAttribute("code").orElseThrow().getNormalization());
			assertTrue(matchesAttribute(session, BRAND, "code", "KeEp"));
			assertFalse(matchesAttribute(session, BRAND, "code", "keep"));
		});
	}

	/** Writes incompressible payloads and deletes them so the next DDL flush compacts BRAND. */
	private static void createCompactionWaste(@Nonnull EvitaSessionContract session) {
		final Random random = new Random(1);
		for (int pk = 10; pk < 22; pk++) {
			final byte[] payload = new byte[8_192];
			random.nextBytes(payload);
			session.createNewEntity(BRAND, pk).setAttribute("payload", Base64.getEncoder().encodeToString(payload))
				.upsertVia(session);
			session.deleteEntity(BRAND, pk);
		}
	}

	/** Checks that the barrier holds the exact exception received by the writer and that deactivation settled. */
	private void assertBarrierCause(@Nonnull Catalog original, @Nonnull Throwable failure) {
		assertFalse(original.isPublishable());
		assertSame(failure, assertThrows(CatalogUnpublishableException.class, original::assertPublishable).getCause());
		assertEquals(INACTIVE, this.evita.getCatalogState(TEST_CATALOG).orElseThrow());
	}

	/**
	 * Runs a writer whose schema batch changes only a collection's effective normalization and is then refused by the
	 * re-creation of an existing collection, and checks that the batch kept the collection's schema delegate and still
	 * raised the barrier.
	 *
	 * @param original   the catalog the writer runs against
	 * @param collection the collection whose effective normalization the batch changes
	 * @param writer     the writer, refused with `EntityTypeAlreadyPresentInCatalogSchemaException`
	 */
	private void assertRefusalWithoutExchangeRaisesTheBarrier(
		@Nonnull Catalog original, @Nonnull EntityCollection collection, @Nonnull Consumer<EvitaSessionContract> writer
	) {
		final EntitySchema schema = collection.getInternalSchema();
		try (final SettledStateLatch inactive = subscribeToSettledState(this.evita, TEST_CATALOG, INACTIVE)) {
			final EntityTypeAlreadyPresentInCatalogSchemaException refusal = assertThrows(
				EntityTypeAlreadyPresentInCatalogSchemaException.class,
				() -> this.evita.updateCatalog(TEST_CATALOG, writer)
			);
			assertSame(schema, collection.getInternalSchema(), "The batch must keep the schema delegate");
			assertFalse(original.isPublishable(), "A changed effective normalization must raise the barrier");
			inactive.await();
			assertBarrierCause(original, refusal);
		}
	}

	/** Provides the catalog instance so the barrier can be checked after the engine replaces it. */
	@Nonnull
	private Catalog catalog() {
		return (Catalog) this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
	}

	/**
	 * Builds a catalog schema batch that sets lowercase normalization on the `code` of the first `acceptedMutations`
	 * of BRAND, CATEGORY and PRODUCT and then adds to PRODUCT a sortable compound over `code` and the `position`
	 * predecessor, which is refused.
	 *
	 * @param acceptedMutations how many of the collections are modified before the refused compound
	 * @param orderedRefusal    whether PRODUCT adopts, in the same modification as the compound, a global attribute
	 *                          the batch creates first, which keeps the up-front check of the batch from refusing it,
	 *                          so the refusal arises only once the preceding mutations have been applied
	 * @return the mutations of the batch
	 */
	@Nonnull
	private static LocalCatalogSchemaMutation[] refusedBatch(int acceptedMutations, boolean orderedRefusal) {
		final List<LocalCatalogSchemaMutation> mutations = new ArrayList<>(acceptedMutations + 2);
		for (final String type : List.of(BRAND, CATEGORY, PRODUCT).subList(0, acceptedMutations)) {
			mutations.add(new ModifyEntitySchemaMutation(type, new SetAttributeSchemaNormalizedMutation(
				"code", lowercase()
			)));
		}
		final CreateSortableAttributeCompoundSchemaMutation invalidCompound =
			new CreateSortableAttributeCompoundSchemaMutation(
				"codePosition", null, null, new Scope[] {Scope.LIVE},
				AttributeElement.attributeElement("code"), AttributeElement.attributeElement("position")
			);
		if (orderedRefusal) {
			mutations.add(new CreateGlobalAttributeSchemaMutation(
				"unrelated", null, null, AttributeUniquenessType.NOT_UNIQUE,
				GlobalAttributeUniquenessType.NOT_UNIQUE, false, false, false, true, false, String.class, null, 0
			));
			mutations.add(new ModifyEntitySchemaMutation(
				PRODUCT, new UseGlobalAttributeSchemaMutation("unrelated"), invalidCompound
			));
		} else {
			mutations.add(new ModifyEntitySchemaMutation(PRODUCT, invalidCompound));
		}
		return mutations.toArray(LocalCatalogSchemaMutation[]::new);
	}

	/** Verifies that neither the collection exchanges nor the global attachment were published. */
	private static void assertOriginalSchemas(@Nonnull EvitaSessionContract session) {
		assertEquals(Set.of(BRAND, CATEGORY, PRODUCT), session.getAllEntityTypes());
		assertTrue(session.getCatalogSchema().getAttribute("unrelated").isEmpty());
		for (final String type : List.of(BRAND, CATEGORY, PRODUCT)) {
			final SealedEntitySchema schema = session.getEntitySchemaOrThrowException(type);
			assertEquals(PRODUCT.equals(type) ? List.of(trim()) : List.of(),
				schema.getAttribute("code").orElseThrow().getNormalization());
			assertTrue(schema.getAttribute("unrelated").isEmpty());
			assertTrue(schema.getSortableAttributeCompound("codePosition").isEmpty());
		}
	}

	/** Writes mixed-case keys and checks their actual normalization through equality filters. */
	private static void writeAndCheckOriginalFilters(@Nonnull EvitaSessionContract session) {
		for (final String type : List.of(BRAND, CATEGORY, PRODUCT)) {
			session.createNewEntity(type, 3).setAttribute("code", " MiXeD ").upsertVia(session);
		}
		assertOriginalFilters(session);
	}

	/** Distinguishes exact, trimmed, and lowercased keys after the next session opens. */
	private static void assertOriginalFilters(@Nonnull EvitaSessionContract session) {
		for (final String type : List.of(BRAND, CATEGORY, PRODUCT)) {
			assertTrue(matchesAttribute(session, type, "code", PRODUCT.equals(type) ? "MiXeD" : " MiXeD "));
			assertFalse(matchesAttribute(session, type, "code", "mixed"));
		}
	}

	/** Publishes a source reference and an indexed reflection that inherits its normalization. */
	private void publishReflectedNormalizationSchemas() {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(CATEGORY).withReflectedReferenceToEntity(
				"products", PRODUCT, "categories", reference -> reference.withAttributesInheritedExcept()
			).updateVia(session);
			session.defineEntitySchema(PRODUCT)
				.withAttribute("unrelated", String.class, attribute -> attribute.nullable())
				.withReferenceToEntity("categories", CATEGORY, Cardinality.ZERO_OR_MORE,
					reference -> reference.indexedForFilteringAndPartitioning()
						.withAttribute("code", String.class,
							attribute -> attribute.filterable().normalized(trim())))
				.updateVia(session);
		});
	}

	/** Requests a dependent normalization change alongside an unavailable normalizer. */
	@Nonnull
	private ModifyEntitySchemaMutation refusedReflectedNormalization() {
		return new ModifyEntitySchemaMutation(PRODUCT,
			new ModifyReferenceAttributeSchemaMutation(
				"categories", new SetAttributeSchemaNormalizedMutation("code", lowercase())
			),
			new SetAttributeSchemaNormalizedMutation("unrelated", normalizingStep("not-installed"))
		);
	}

	/** Checks the normalization on both the source reference and its dependent reflection. */
	private void assertOriginalReflectedNormalizations(@Nonnull EvitaSessionContract session) {
		assertEquals(List.of(trim()), session.getEntitySchemaOrThrowException(PRODUCT)
			.getReference("categories").orElseThrow().getAttribute("code").orElseThrow().getNormalization());
		assertEquals(List.of(trim()), session.getEntitySchemaOrThrowException(CATEGORY)
			.getReference("products").orElseThrow().getAttribute("code").orElseThrow().getNormalization());
	}

	/** Checks an inherited reference attribute through the reflecting collection's query index. */
	private static boolean matchesReflectedCode(@Nonnull EvitaSessionContract session, @Nonnull String probe) {
		return session.queryOne(query(collection(CATEGORY), filterBy(referenceHaving("products",
			attributeEquals("code", probe)))), EntityReference.class).isPresent();
	}

	/** Checks an entity attribute through its query index. */
	private static boolean matchesAttribute(
		@Nonnull EvitaSessionContract session, @Nonnull String type, @Nonnull String attribute, @Nonnull String probe
	) {
		return session.queryOne(
			query(collection(type), filterBy(attributeEquals(attribute, probe))), EntityReference.class
		).isPresent();
	}

	/** Injects only the second adopter's schema-part write failure into a real cascade. */
	private static void failSecondCascadeSchemaWrite(
		@Nonnull Catalog catalog, @Nonnull String entityType, @Nonnull AtomicInteger writes,
		@Nonnull InvalidSchemaMutationException failure
	) {
		interceptCollectionBufferCalls(catalog.getCollectionForEntityOrThrowException(entityType), (method, args) -> {
			if ("update".equals(method) && args[1] instanceof EntitySchemaStoragePart &&
				writes.incrementAndGet() == 2) {
				throw failure;
			}
		});
	}

	/**
	 * Replaces the collection's `dataStoreBuffer` with a proxy that hands each call to `beforeCall` before forwarding
	 * it to the real buffer. An exception thrown by `beforeCall` aborts the intercepted call, so the real buffer never
	 * receives it.
	 *
	 * @param collection the collection whose buffer is replaced
	 * @param beforeCall receives the method name and the arguments of each call
	 */
	private static void interceptCollectionBufferCalls(
		@Nonnull EntityCollection collection, @Nonnull BiConsumer<String, Object[]> beforeCall
	) {
		final DataStoreMemoryBuffer original = getNonnullFieldValue(collection, "dataStoreBuffer");
		final DataStoreMemoryBuffer failing = (DataStoreMemoryBuffer) Proxy.newProxyInstance(
			DataStoreMemoryBuffer.class.getClassLoader(), new Class<?>[] { DataStoreMemoryBuffer.class },
			(proxy, method, args) -> {
				beforeCall.accept(method.getName(), args);
				try {
					return method.invoke(original, args);
				} catch (InvocationTargetException ex) {
					throw ex.getCause();
				}
			}
		);
		setFieldValue(collection, "dataStoreBuffer", failing);
	}
}
