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

package io.evitadb.driver;

import io.evitadb.api.CommitProgress;
import io.evitadb.api.EvitaContract;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SessionTraits;
import io.evitadb.api.SessionTraits.SessionFlags;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.exception.ReadOnlyException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.exception.TemporalDataNotAvailableException;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.DeletedHierarchy;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.SealedInstance;
import io.evitadb.api.requestResponse.data.annotation.Attribute;
import io.evitadb.api.requestResponse.data.annotation.CreateWhenMissing;
import io.evitadb.api.requestResponse.data.annotation.Entity;
import io.evitadb.api.requestResponse.data.annotation.ParentEntity;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKey;
import io.evitadb.api.requestResponse.data.annotation.Reference;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.annotation.ReferencedEntity;
import io.evitadb.api.requestResponse.data.annotation.ReferencedEntityGroup;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityRemoveMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaEditor.CatalogSchemaBuilder;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaEditor;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaEditor;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.api.query.QueryConstraints.entityFetchAll;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.api.query.QueryConstraints.entityGroupFetchAll;
import static io.evitadb.api.query.QueryConstraints.referenceContentAll;
import static io.evitadb.api.query.QueryConstraints.referenceContentAllWithAttributes;
import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.DRIVER;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.PROXY;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.SESSION;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that application code written against {@link EvitaContract} and {@link EvitaSessionContract} gets the same
 * answers from the Java driver as from the embedded database. The documentation promises that an application may use
 * the embedded database in development and switch to the remote one in production without changing its code.
 *
 * Every scenario runs twice with the very same assertions - first against the embedded instance, which confirms that
 * the assertions describe what the database does, and then through the driver connected to the same server. Each run
 * works with a catalog of its own, so the tests share one server.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Driver session answers like the embedded session")
@ExtendWith(EvitaParameterResolver.class)
@Tag(DRIVER)
@Tag(GRPC)
@Tag(SESSION)
class EvitaClientEmbeddedParityTest implements EvitaTestSupport {
	private static final String DATA_SET = "EvitaClientEmbeddedParityDataSet";
	private static final String ENTITY_BRAND = "Brand";
	private static final String ENTITY_CATEGORY = "Category";
	private static final String ENTITY_PARAMETER = "Parameter";
	private static final String ENTITY_PARAMETER_GROUP = "ParameterGroup";
	private static final String ENTITY_PRODUCT = "Product";
	private static final String ATTRIBUTE_CODE = "code";
	private static final String REFERENCE_BRAND = "brand";
	private static final String REFERENCE_PARAMETERS = "parameters";
	/**
	 * Upper bound of a wait for an answer that should come at once - a positive wait returns as soon as it arrives.
	 */
	private static final long AWAIT_TIMEOUT_SECONDS = 30L;
	/**
	 * Content requirements of a caller that passes the requirements it got from its own caller, who asked for none.
	 */
	private static final EntityContentRequire[] NO_CONTENT = new EntityContentRequire[0];
	/**
	 * Source of unique catalog names, so that the scenarios never see each other's catalogs.
	 */
	private static final AtomicInteger CATALOG_SEQUENCE = new AtomicInteger();

	/**
	 * Starts the server with the gRPC and system APIs; every scenario defines its own catalogs.
	 *
	 * @param evitaServer the started server
	 */
	@DataSet(
		value = DATA_SET, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE}, readOnly = false,
		destroyAfterClass = true
	)
	void setUp(@Nonnull EvitaServer evitaServer) {
		assertNotNull(evitaServer.getExternalApiServer());
	}

	/**
	 * Runs the scenario against the embedded database and then through the driver, each time with a fresh live
	 * catalog holding the collections of the model classes of this test and the parameter `1`.
	 *
	 * @param evitaServer the running server, whose embedded instance serves as the reference
	 * @param evitaClient the driver connected to the server
	 * @param scenario    the scenario with its assertions
	 */
	private static void assertSameBehaviour(
		@Nonnull EvitaServer evitaServer,
		@Nonnull EvitaClient evitaClient,
		@Nonnull Scenario scenario
	) {
		final int sequence = CATALOG_SEQUENCE.incrementAndGet();
		runScenario("embedded database", evitaServer.getEvita(), "embeddedParity" + sequence, scenario);
		runScenario("driver", evitaClient, "driverParity" + sequence, scenario);
	}

	/**
	 * Prepares the catalog and runs the scenario on one side.
	 *
	 * @param side        the name of the side, reported when the scenario fails
	 * @param evita       the side to run the scenario against
	 * @param catalogName the name of the catalog to create
	 * @param scenario    the scenario with its assertions
	 */
	private static void runScenario(
		@Nonnull String side,
		@Nonnull EvitaContract evita,
		@Nonnull String catalogName,
		@Nonnull Scenario scenario
	) {
		evita.defineCatalog(catalogName);
		evita.updateCatalog(
			catalogName,
			session -> {
				session.defineEntitySchemaFromModelClass(Brand.class);
				session.defineEntitySchemaFromModelClass(Parameter.class);
				session.defineEntitySchemaFromModelClass(ParameterGroup.class);
				session.defineEntitySchemaFromModelClass(Product.class);
				session.createNewEntity(ENTITY_PARAMETER, 1).setAttribute(ATTRIBUTE_CODE, "colour").upsertVia(session);
				session.goLiveAndClose();
			}
		);
		try {
			scenario.run(evita, catalogName);
		} catch (Throwable ex) {
			throw new AssertionError("The scenario failed on the side of the " + side + ": " + ex.getMessage(), ex);
		}
	}

	/**
	 * Tells whether the entity is visible to a new session.
	 *
	 * @param evita       the side to ask
	 * @param catalogName the name of the catalog
	 * @param entityType  the type of the entity
	 * @param primaryKey  the primary key of the entity
	 * @return true when the entity exists
	 */
	private static boolean isStored(
		@Nonnull EvitaContract evita,
		@Nonnull String catalogName,
		@Nonnull String entityType,
		int primaryKey
	) {
		return evita.queryCatalog(
			catalogName,
			session -> {
				return session.getEntity(entityType, primaryKey).isPresent();
			}
		);
	}

	/**
	 * Reads the product with everything the tests assert.
	 *
	 * @param session    the session to read in
	 * @param primaryKey the primary key of the product
	 * @return the product including the bodies of the entities it references
	 */
	@Nonnull
	private static Product readProduct(@Nonnull EvitaSessionContract session, int primaryKey) {
		return session.getEntity(
			Product.class, primaryKey,
			attributeContentAll(), referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll())
		).orElseThrow();
	}

	/**
	 * Writing entities through the custom contracts of the application.
	 */
	@Nested
	@DisplayName("Custom contracts")
	@Tag(PROXY)
	class CustomContracts {

		/**
		 * The referenced entities have to be stored first, because only their assigned keys complete the references.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should store the product together with the entities created along with it")
		void shouldStoreCreatedEntitiesWhenUpsertedDeeply(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					final int productKey = evita.updateCatalog(
						catalogName,
						session -> {
							final ProductEditor product = session.createNewEntity(ProductEditor.class)
								.setCode("phone")
								.setNewBrand(brand -> brand.setCode("acme"))
								.setParameter(1, parameter -> parameter.setPriority(5L));
							final List<EntityReferenceContract> stored = product.upsertDeeplyVia(session);

							assertEquals(
								List.of(ENTITY_BRAND, ENTITY_PRODUCT),
								stored.stream().map(EntityReferenceContract::getType).toList()
							);
							// the instance the application holds learns the key the database assigned
							assertEquals(stored.get(1).getPrimaryKey(), product.getId());

							// the link to a parameter is an entity reference with its own life cycle
							readProduct(session, product.getId()).getParameter(1)
								.openForWrite()
								.setPriority(9L)
								.setNewGroup(group -> group.setCode("design"))
								.upsertDeeplyVia(session);
							return product.getId();
						}
					);

					evita.queryCatalog(
						catalogName,
						session -> {
							final Product product = readProduct(session, productKey);
							assertEquals("phone", product.getCode());
							assertEquals("acme", product.getBrand().getCode());
							final ProductParameter parameter = product.getParameter(1);
							assertEquals(Long.valueOf(9L), parameter.getPriority());
							assertEquals("colour", parameter.getParameter().getCode());
							assertEquals("design", parameter.getGroup().getCode());
						}
					);
				}
			);
		}

		/**
		 * The documentation warns that a simple upsert loses the entities created along with the stored one.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should leave out the entities created along with the product in a simple upsert")
		void shouldLeaveOutCreatedEntitiesWhenUpsertedSimply(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						final int productKey = session.createNewEntity(ProductEditor.class)
							.setCode("phone")
							.setNewBrand(brand -> brand.setCode("acme"))
							.upsertVia(session)
							.getPrimaryKeyOrThrowException();

						assertEquals(0, session.getEntityCollectionSize(ENTITY_BRAND));
						assertTrue(
							session.getEntity(ENTITY_PRODUCT, productKey, referenceContentAll())
								.orElseThrow()
								.getReferences(REFERENCE_BRAND)
								.isEmpty(),
							"A reference to a brand nobody stored must not be kept."
						);
					}
				)
			);
		}

		/**
		 * The sealed / open principle: a read instance may be shared, only the opened copy changes.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should change only the opened copy and store nothing when nothing was changed")
		void shouldStoreChangesOfOpenedCopyOnly(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						final int brandKey = session.createNewEntity(BrandEditor.class)
							.setCode("original")
							.upsertVia(session)
							.getPrimaryKeyOrThrowException();
						final Brand sealed = session.getEntity(Brand.class, brandKey, entityFetchAllContent())
							.orElseThrow();

						final EntityReferenceContract untouched = sealed.openForWrite().upsertVia(session);
						assertEquals(brandKey, untouched.getPrimaryKey());
						assertEquals(1, session.getEntity(ENTITY_BRAND, brandKey).orElseThrow().version());

						sealed.openForWrite().setCode("changed").upsertVia(session);
						assertEquals("original", sealed.getCode());
						final SealedEntity changed = session.getEntity(ENTITY_BRAND, brandKey, attributeContentAll())
							.orElseThrow();
						assertEquals("changed", changed.getAttribute(ATTRIBUTE_CODE));
						assertEquals(2, changed.version());
					}
				)
			);
		}

	}

	/**
	 * Calls addressing a single entity.
	 */
	@Nested
	@DisplayName("Single entity calls")
	class SingleEntityCalls {

		/**
		 * The requirements are optional - an entity fetched without any is still an entity, not a missing one.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should return the stored entity when no content is requested")
		void shouldReturnStoredEntityWhenNoContentIsRequested(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						final SealedEntity stored = session.upsertAndFetchEntity(
							session.createNewEntity(ENTITY_PARAMETER, 2).setAttribute(ATTRIBUTE_CODE, "size")
						);
						assertEquals(ENTITY_PARAMETER, stored.getType());
						assertEquals(2, stored.getPrimaryKey());
						assertFalse(stored.attributesAvailable(), "Nobody asked for the attributes.");
					}
				)
			);
		}

		/**
		 * An empty result means there was no such entity, so it must not be returned for one that was just changed.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should return the archived, restored and deleted entity when no content is requested")
		void shouldReturnAffectedEntityWhenNoContentIsRequested(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						assertEquals(
							Integer.valueOf(1),
							session.archiveEntity(ENTITY_PARAMETER, 1, NO_CONTENT).orElseThrow().getPrimaryKey()
						);
						assertEquals(
							Integer.valueOf(1),
							session.restoreEntity(ENTITY_PARAMETER, 1, NO_CONTENT).orElseThrow().getPrimaryKey()
						);
						assertEquals(
							Integer.valueOf(1),
							session.deleteEntity(ENTITY_PARAMETER, 1, NO_CONTENT).orElseThrow().getPrimaryKey()
						);
						assertTrue(session.deleteEntity(ENTITY_PARAMETER, 1, NO_CONTENT).isEmpty());
					}
				)
			);
		}

		/**
		 * A delete finds no entity in a collection that does not exist, and it must not create the collection.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Finds no entity and creates no collection when deleting from an unknown collection")
		void shouldDeleteNothingWhenCollectionDoesNotExist(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					evita.updateCatalog(catalogName, session -> {
						assertFalse(session.deleteEntity(ENTITY_CATEGORY, 1));
						assertTrue(session.deleteEntity(ENTITY_CATEGORY, 1, attributeContentAll()).isEmpty());
						assertEquals(0, session.deleteEntityAndItsHierarchy(ENTITY_CATEGORY, 1));
						final DeletedHierarchy<SealedEntity> deleted = session.deleteEntityAndItsHierarchy(
							ENTITY_CATEGORY, 1, attributeContentAll()
						);
						assertEquals(0, deleted.deletedEntities());
						assertEquals(null, deleted.deletedRootEntity());
					});
					evita.queryCatalog(catalogName, session -> {
						assertFalse(session.getAllEntityTypes().contains(ENTITY_CATEGORY));
					});
				}
			);
		}

		/**
		 * A caller that works with custom contracts gets the last content of the entity in the same form.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should return the archived, restored and deleted entity as the custom contract")
		@Tag(PROXY)
		void shouldReturnAffectedEntityAsCustomContract(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						final Parameter archived = session.archiveEntity(Parameter.class, 1, attributeContentAll())
							.orElseThrow();
						assertEquals("colour", archived.getCode());
						final Parameter restored = session.restoreEntity(Parameter.class, 1, attributeContentAll())
							.orElseThrow();
						assertEquals("colour", restored.getCode());
						final Parameter deleted = session.deleteEntity(Parameter.class, 1, attributeContentAll())
							.orElseThrow();
						assertEquals("colour", deleted.getCode());

						session.defineEntitySchemaFromModelClass(Category.class);
						session.createNewEntity(ENTITY_CATEGORY, 1)
							.setAttribute(ATTRIBUTE_CODE, "root")
							.upsertVia(session);
						session.createNewEntity(ENTITY_CATEGORY, 2).setParent(1).upsertVia(session);
						final DeletedHierarchy<Category> deletedTree = session.deleteEntityAndItsHierarchy(
							Category.class, 1, attributeContentAll()
						);
						assertEquals(2, deletedTree.deletedEntities());
						assertArrayEquals(new int[]{1, 2}, deletedTree.deletedEntityPrimaryKeys());
						final Category deletedRoot = deletedTree.deletedRootEntity();
						assertNotNull(deletedRoot);
						assertEquals("root", deletedRoot.getCode());
					}
				)
			);
		}

		/**
		 * The calls that take a model class only resolve the entity type from it.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should tell whether the entity addressed by its model class was affected")
		void shouldTellWhetherEntityOfModelClassWasAffected(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						assertTrue(session.archiveEntity(Parameter.class, 1));
						assertTrue(session.getEntity(Parameter.class, 1).isEmpty(), "Archived entity is not live.");
						assertFalse(session.archiveEntity(Parameter.class, 1), "The entity is archived already.");

						assertTrue(session.restoreEntity(Parameter.class, 1));
						assertTrue(session.getEntity(Parameter.class, 1).isPresent(), "Restored entity is live.");
						assertFalse(session.restoreEntity(Parameter.class, 1), "The entity is live already.");

						assertTrue(session.deleteEntity(Parameter.class, 1));
						assertFalse(session.deleteEntity(Parameter.class, 1), "The entity is gone already.");
					}
				)
			);
		}

		/**
		 * A mutation replayed from another evitaDB instance is applied, or refused when its precondition is not met.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should apply entity mutations and refuse the one whose precondition is not met")
		void shouldApplyEntityMutations(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					final EntityUpsertMutation creation = new EntityUpsertMutation(
						ENTITY_PARAMETER, 2, EntityExistence.MUST_NOT_EXIST,
						new UpsertAttributeMutation(ATTRIBUTE_CODE, "size")
					);
					evita.updateCatalog(
						catalogName,
						session -> {
							session.applyMutation(creation);
							assertThrows(EvitaInvalidUsageException.class, () -> session.applyMutation(creation));
							assertFalse(session.isRollbackOnly());
							session.applyMutation(new EntityRemoveMutation(ENTITY_PARAMETER, 1));
						}
					);
					assertFalse(isStored(evita, catalogName, ENTITY_PARAMETER, 1));
					assertTrue(isStored(evita, catalogName, ENTITY_PARAMETER, 2));
				}
			);
		}

	}

	/**
	 * Rolling the transaction back on request.
	 */
	@Nested
	@DisplayName("Rollback on request")
	@Tag(TRANSACTION)
	class RollbackOnRequest {

		/**
		 * Verifies that a deep upsert is refused when an editor on its way belongs to a rolled back update.
		 *
		 * @param asynchronous whether to wait for the asynchronous update to roll back
		 * @param server the running server
		 * @param client the connected driver
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a deep upsert after a catalog update rolls back")
		void shouldRefuseDeepUpsertWhenUpdateRollsBack(
			boolean asynchronous, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehaviour(server, client, (evita, catalog) -> {
				final AtomicReference<ProductEditor> saved = new AtomicReference<>();
				final Consumer<EvitaSessionContract> write = session -> {
					final ProductEditor product = session.createNewEntity(ProductEditor.class);
					product.setNewBrand(brand -> {
						brand.setCode("brand");
						if (asynchronous) {
							brand.upsertVia(session);
						}
					});
					saved.set(product);
					if (asynchronous) {
						session.setRollbackOnly();
					} else {
						product.upsertDeeplyVia(session);
						throw new IllegalStateException();
					}
				};
				if (asynchronous) {
					assertThrows(CompletionException.class, () -> evita.updateCatalogAsync(catalog, write)
						.onChangesVisible().toCompletableFuture().orTimeout(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
						.join());
				} else {
					assertThrows(IllegalStateException.class, () -> evita.updateCatalog(catalog, write));
				}
				evita.updateCatalog(catalog, session -> {
					final ProductEditor product = saved.get();
					assertThrows(EvitaInvalidUsageException.class, () -> product.upsertDeeplyVia(session));
					product.setCode("retry");
					assertEquals("retry", product.getCode());
					assertEquals(0, session.getEntityCollectionSize(ENTITY_PRODUCT));
					assertEquals(0, session.getEntityCollectionSize(ENTITY_BRAND));
				});
			});
		}

		/**
		 * Verifies that an owner is refused when only the editor of its reference was stored and rolled back.
		 *
		 * @param server the running server
		 * @param client the connected driver
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses the owner of a reference editor that was stored on its own and rolled back")
		void shouldRefuseOwnerWhenReferenceEditorRollsBack(
			@Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehaviour(server, client, (evita, catalog) -> {
				final int id = evita.updateCatalog(catalog, session -> {
					return session.createNewEntity(ENTITY_PRODUCT)
						.setReference(REFERENCE_PARAMETERS, 1).upsertVia(session).getPrimaryKeyOrThrowException();
				});
				final AtomicReference<ProductEditor> owner = new AtomicReference<>();
				assertThrows(RuntimeException.class, () -> evita.updateCatalog(catalog, session -> {
					final ProductEditor product = session.getEntity(
						Product.class, id, attributeContentAll(), referenceContentAllWithAttributes()
					).orElseThrow().openForWrite();
					product.setParameter(1, link -> {
						link.setPriority(15L);
						session.upsertEntityDeeply(link);
					});
					owner.set(product);
					session.setRollbackOnly();
				}));
				evita.updateCatalog(catalog, session -> {
					final ProductEditor product = owner.get().setCode("retry");
					assertThrows(EvitaInvalidUsageException.class, () -> product.upsertDeeplyVia(session));
					assertThrows(EvitaInvalidUsageException.class, () -> product.upsertVia(session));
				});
			});
		}

		/**
		 * Verifies that neither a rollback nor a dry run leaves a reusable editor behind.
		 *
		 * @param behavior the commit milestone requested at close
		 * @param server the running server
		 * @param client the connected driver
		 */
		@ParameterizedTest
		@EnumSource(CommitBehavior.class)
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses editors from rollback and dry-run sessions at each close milestone")
		void shouldRefuseEditorWhenCloseNowRollsBack(
			@Nonnull CommitBehavior behavior, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			for (final boolean dryRun : List.of(false, true)) {
				assertSameBehaviour(server, client, (evita, catalog) -> {
					final EvitaSessionContract session = dryRun ?
						evita.createSession(new SessionTraits(
							catalog, behavior, SessionFlags.READ_WRITE, SessionFlags.DRY_RUN
						)) :
						evita.createReadWriteSession(catalog);
					final BrandEditor brand = session.createNewEntity(BrandEditor.class).setCode("brand");
					brand.upsertVia(session);
					if (!dryRun) {
						session.setRollbackOnly();
					}
					assertThrows(CompletionException.class, () -> session.closeNow(behavior).toCompletableFuture()
						.orTimeout(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS).join());
					evita.updateCatalog(catalog, retry -> {
						assertThrows(EvitaInvalidUsageException.class, () -> brand.upsertVia(retry));
					});
				});
			}
		}

		/**
		 * Verifies that an unchanged upsert has no effect on a committed editor's reuse.
		 *
		 * @param server the running server
		 * @param client the connected driver
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Reuses a committed editor after an unchanged upsert rolls back")
		void shouldReuseEditorWhenUnchangedUpsertRollsBack(
			@Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehaviour(server, client, (evita, catalog) -> {
				final BrandEditor editor = evita.updateCatalog(catalog, session -> {
					final BrandEditor brand = session.createNewEntity(BrandEditor.class).setCode("first");
					brand.upsertVia(session);
					return brand;
				});
				final EvitaSessionContract rollback = evita.createReadWriteSession(catalog);
				rollback.createNewEntity(BrandEditor.class).setCode("discarded").upsertVia(rollback);
				final int id = editor.upsertVia(rollback).getPrimaryKeyOrThrowException();
				rollback.setRollbackOnly();
				assertThrows(CompletionException.class, () -> rollback.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE)
					.toCompletableFuture().orTimeout(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS).join());
				evita.updateCatalog(catalog, session -> {
					editor.setCode("second").upsertVia(session);
				});
				evita.queryCatalog(catalog, session -> {
					assertEquals("second", session.getEntity(Brand.class, id, attributeContentAll())
						.orElseThrow().getCode());
				});
			});
		}

		/**
		 * Verifies that the retry after a conflict needs an editor of the current entity.
		 *
		 * @param server the running server
		 * @param client the connected driver
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses the editor from a transaction that conflicts at close")
		void shouldRefuseEditorWhenCommitConflicts(@Nonnull EvitaServer server, @Nonnull EvitaClient client) {
			assertSameBehaviour(server, client, (evita, catalog) -> {
				final int id = evita.updateCatalog(catalog, session -> {
					return session.createNewEntity(ENTITY_BRAND).upsertVia(session).getPrimaryKeyOrThrowException();
				});
				final EvitaSessionContract second = evita.createReadWriteSession(catalog);
				try {
					final BrandEditor editor = second.getEntity(Brand.class, id, attributeContentAll())
						.orElseThrow().openForWrite().setCode("second");
					editor.upsertVia(second);
					evita.updateCatalog(catalog, first -> {
						first.getEntity(ENTITY_BRAND, id, attributeContentAll()).orElseThrow().openForWrite()
							.setAttribute(ATTRIBUTE_CODE, "first").upsertVia(first);
					});
					assertThrows(RuntimeException.class, second::close);
					evita.updateCatalog(catalog, session -> {
						assertEquals("first", session.getEntity(Brand.class, id, attributeContentAll())
							.orElseThrow().getCode());
						assertThrows(EvitaInvalidUsageException.class, () -> editor.upsertVia(session));
					});
				} finally {
					if (second.isActive()) {
						second.close();
					}
				}
			});
		}

		/**
		 * A library called inside the update block decides by these flags whether it may still write.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should report the open transaction and its rollback flag inside the update block")
		void shouldReportTransactionInsideUpdateBlock(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> assertThrows(
					RuntimeException.class,
					() -> evita.updateCatalog(
						catalogName,
						session -> {
							assertTrue(session.isTransactionOpen());
							assertFalse(session.isRollbackOnly());
							final Optional<UUID> transactionId = session.getOpenedTransactionId();
							session.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(session);
							assertEquals(transactionId, session.getOpenedTransactionId());

							session.setRollbackOnly();
							assertTrue(session.isRollbackOnly());
							assertTrue(session.isTransactionOpen(), "The transaction ends with the session.");
						}
					)
				)
			);
		}

		/**
		 * The update block may close the session itself, for example to wait for another commit phase than its caller.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should discard the changes when the update block closes the session marked for rollback")
		void shouldDiscardChangesWhenUpdateBlockClosesSession(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					assertThrows(
						RuntimeException.class,
						() -> evita.updateCatalog(
							catalogName,
							session -> {
								session.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(session);
								session.setRollbackOnly();
								session.closeWhen(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
							}
						),
						"The caller has to learn that the changes were not committed."
					);
					assertFalse(isStored(evita, catalogName, ENTITY_PARAMETER, 2));
				}
			);
		}

		/**
		 * A failed close awaited by the updater remains the failure of the update.
		 *
		 * @param returnsValue whether the updater has a result
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("An update reports the rollback when the updater awaits its own close")
		void shouldReportRollbackWhenUpdaterAwaitsOwnClose(
			boolean returnsValue, @Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, catalogName) -> {
				final Function<EvitaSessionContract, Void> updater = session -> {
					session.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(session);
					session.setRollbackOnly();
					session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture().join();
					return null;
				};
				assertThrows(RollbackException.class, () -> {
					if (returnsValue) {
						evita.updateCatalog(catalogName, updater);
					} else {
						evita.updateCatalog(catalogName, (Consumer<EvitaSessionContract>) updater::apply);
					}
				});
				assertFalse(isStored(evita, catalogName, ENTITY_PARAMETER, 2));
			});
		}

		/**
		 * Implicit close is quiet for a dry run even after a successful write.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Closing a dry-run session quietly discards its changes")
		void shouldQuietlyCloseWhenSessionIsDryRun(@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, catalogName) -> {
				assertDoesNotThrow(() -> {
					try (final EvitaSessionContract session = evita.createSession(
						new SessionTraits(catalogName, SessionFlags.READ_WRITE, SessionFlags.DRY_RUN)
					)) {
						session.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(session);
					}
				});
				assertFalse(isStored(evita, catalogName, ENTITY_PARAMETER, 2));
			});
		}

		/**
		 * Both synchronous update forms report the rollback of a dry run.
		 *
		 * @param returnsValue whether the updater has a result
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("A dry-run update reports that it rolled back")
		void shouldReportRollbackWhenUpdateIsDryRun(
			boolean returnsValue, @Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, catalogName) -> {
				assertThrows(RollbackException.class, () -> {
					if (returnsValue) {
						evita.updateCatalog(catalogName, session -> {
							return session.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(session);
						}, SessionFlags.DRY_RUN);
					} else {
						evita.updateCatalog(catalogName, session -> {
							session.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(session);
						}, SessionFlags.DRY_RUN);
					}
				});
				assertFalse(isStored(evita, catalogName, ENTITY_PARAMETER, 2));
			});
		}

		/**
		 * A refused schema mutation reports rollback-only according to its transaction nesting.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A refused write marks a direct transaction for rollback")
		void shouldReportRollbackOnlyWhenDirectWriteIsRefused(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, catalogName) -> {
				final EvitaSessionContract session = evita.createReadWriteSession(catalogName);
				try {
					assertFalse(session.isRollbackOnly());
					assertThrows(EvitaInvalidUsageException.class, () -> session.updateEntitySchema(
						new ModifyEntitySchemaMutation(
							ENTITY_PARAMETER, new ModifyAttributeSchemaNameMutation("missing", "renamed")
						)
					));
					assertTrue(session.isRollbackOnly());
				} finally {
					session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture()
						.handle((versions, failure) -> null).get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				}

				assertThrows(RollbackException.class, () -> evita.updateCatalog(catalogName, updateSession -> {
					updateSession.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(updateSession);
					assertThrows(EvitaInvalidUsageException.class, () -> updateSession.updateEntitySchema(
						new ModifyEntitySchemaMutation(
							ENTITY_PARAMETER, new ModifyAttributeSchemaNameMutation("missing", "renamed")
						)
					));
					assertTrue(updateSession.isRollbackOnly());
				}));
				assertFalse(isStored(evita, catalogName, ENTITY_PARAMETER, 2));
			});
		}

		/**
		 * The transaction of a session opened directly spans the whole session, so it can be marked at any time.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should discard the changes when the session is marked for rollback before its first write")
		void shouldDiscardChangesWhenMarkedBeforeFirstWrite(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					final EvitaSessionContract session = evita.createReadWriteSession(catalogName);
					assertTrue(session.isTransactionOpen());
					session.setRollbackOnly();
					session.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(session);
					assertTrue(session.isRollbackOnly());
					assertThrows(RuntimeException.class, session::close);

					assertFalse(isStored(evita, catalogName, ENTITY_PARAMETER, 2));
				}
			);
		}

		/**
		 * A dry-run session validates the writes and shows their effect, but never persists them.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should show the changes of a dry-run session only to that session")
		void shouldKeepChangesOfDryRunSessionPrivate(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					final EvitaSessionContract session = evita.createSession(
						new SessionTraits(catalogName, SessionFlags.READ_WRITE, SessionFlags.DRY_RUN)
					);
					assertTrue(session.isDryRun());
					assertTrue(session.isRollbackOnly());
					session.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(session);
					assertTrue(session.getEntity(ENTITY_PARAMETER, 2).isPresent());
					// the stage reports the rollback, which is the expected outcome here
					session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE)
						.toCompletableFuture()
						.handle((versions, rollback) -> null)
						.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);

					assertFalse(isStored(evita, catalogName, ENTITY_PARAMETER, 2));
				}
			);
		}

	}

	/**
	 * Access and update outcomes shared by the embedded and remote APIs.
	 */
	@Nested
	@DisplayName("Session access and updates")
	class SessionUpdates {

		/**
		 * Reads and empty schema updates can run in a warm-up session without opening a transaction.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to the server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Warm-up readers can use schema operations that make no changes")
		void shouldAllowSchemaNoOpsWhenReadOnlyCatalogIsWarmingUp(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			for (final EvitaContract evita : List.of(evitaServer.getEvita(), evitaClient)) {
				final String catalog = "readOnlyWarmUp" + CATALOG_SEQUENCE.incrementAndGet();
				evita.defineCatalog(catalog);
				evita.updateCatalog(catalog, session -> {
					session.defineEntitySchema(ENTITY_PRODUCT).updateVia(session);
				});
				try (final EvitaSessionContract reader = evita.createReadOnlySession(catalog)) {
					final SealedCatalogSchema schema = reader.getCatalogSchema();
					assertAll(
						() -> assertEquals(ENTITY_PRODUCT, reader.defineEntitySchema(ENTITY_PRODUCT).getName()),
						() -> assertFalse(reader.deleteCollection("Missing")),
						() -> assertEquals(0, reader.updateCatalogSchema()),
						() -> assertEquals(schema.version(), reader.updateAndFetchCatalogSchema().version())
					);
				}
			}
		}

		/**
		 * Writes require a read-write session.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A write in a read-only session reports that the session is read-only")
		void shouldReportReadOnlyWhenWriteIsAttempted(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, catalogName) -> {
				try (final EvitaSessionContract reader = evita.createReadOnlySession(catalogName)) {
					assertThrows(ReadOnlyException.class, () -> reader.updateCatalogSchema(
						new ModifyCatalogSchemaDescriptionMutation("Description")
					));
				}
			});
		}

		/**
		 * A schema refusal at commit is surfaced as a rollback.
		 *
		 * @param returnsValue whether the updater has a result
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("An update whose commit is refused reports a rollback")
		void shouldReportRollbackWhenCommitIsRefused(
			boolean returnsValue, @Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, catalogName) -> {
				final Function<EvitaSessionContract, Integer> updater = session -> {
					return session.defineEntitySchema(ENTITY_PARAMETER)
						.withReferenceToEntity("missing", "Missing", Cardinality.ZERO_OR_MORE)
						.updateVia(session);
				};
				assertThrows(RollbackException.class, () -> {
					if (returnsValue) {
						evita.updateCatalog(catalogName, updater);
					} else {
						evita.updateCatalog(catalogName, (Consumer<EvitaSessionContract>) updater::apply);
					}
				});
			});
		}

		/**
		 * A failing asynchronous consumer leaves its exception on the returned progress.
		 *
		 * @param warmingUp whether the catalog has yet to go live
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("An asynchronous consumer returns failed progress when the updater throws")
		void shouldReturnFailedProgressWhenConsumerThrows(
			boolean warmingUp, @Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, liveCatalog) -> {
				final String catalogName = warmingUp ? liveCatalog + "WarmUp" : liveCatalog;
				if (warmingUp) {
					evita.defineCatalog(catalogName);
				}
				final EvitaInvalidUsageException expected = new EvitaInvalidUsageException("Update refused.");
				final CommitProgress progress = evita.updateCatalogAsync(
					catalogName,
					(Consumer<EvitaSessionContract>) session -> {
						session.defineEntitySchema("NewCollection").updateVia(session);
						throw expected;
					}
				);
				for (final CommitBehavior behavior : CommitBehavior.values()) {
					final ExecutionException failure = assertThrows(ExecutionException.class, () ->
						progress.on(behavior).toCompletableFuture().get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
					);
					assertSame(expected, failure.getCause());
				}
				assertEquals(warmingUp, evita.queryCatalog(catalogName, session -> {
					return session.getEntitySchema("NewCollection").isPresent();
				}));
			});
		}

		/**
		 * The updater may close its session and fail in the work that follows. The stored change then stays stored.
		 *
		 * @param behavior the milestone the updater waits for
		 * @param warmingUp whether the catalog has yet to go live
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@ParameterizedTest
		@CsvSource({
			"WAIT_FOR_WAL_PERSISTENCE,false", "WAIT_FOR_CHANGES_VISIBLE,false",
			"WAIT_FOR_WAL_PERSISTENCE,true", "WAIT_FOR_CHANGES_VISIBLE,true"
		})
		@UseDataSet(DATA_SET)
		@DisplayName("A milestone reached by the consumer's own close stays reached when the consumer fails")
		void shouldKeepReachedMilestoneWhenConsumerFailsAfterOwnClose(
			@Nonnull CommitBehavior behavior, boolean warmingUp,
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, liveCatalog) -> {
				final String catalogName = warmingUp ? liveCatalog + "WarmUp" : liveCatalog;
				if (warmingUp) {
					evita.defineCatalog(catalogName);
				}
				final CommitProgress progress = evita.updateCatalogAsync(
					catalogName,
					(Consumer<EvitaSessionContract>) session -> {
						session.defineEntitySchema("NewCollection").updateVia(session);
						session.closeWhen(behavior);
						throw new EvitaInvalidUsageException("Update refused.");
					}
				);

				assertNotNull(progress.onConflictResolved().toCompletableFuture()
					.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS));
				assertNotNull(progress.on(behavior).toCompletableFuture()
					.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS));
			});
		}

		/**
		 * Neither going live nor a successful close of the updater may hide that the updater has failed.
		 *
		 * @param goesLive whether the updater takes the catalog live, otherwise it only closes its session
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("A warm-up update reports the failure of an updater that has closed its session")
		void shouldReportFailureWhenUpdaterFailsAfterOwnCloseInWarmUp(
			boolean goesLive, @Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, liveCatalog) -> {
				final String catalogName = liveCatalog + "WarmUp";
				evita.defineCatalog(catalogName);
				final EvitaInvalidUsageException expected = new EvitaInvalidUsageException("Update refused.");
				final Function<EvitaSessionContract, Void> updater = session -> {
					if (goesLive) {
						session.goLiveAndClose();
					} else {
						session.closeWhen(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
					}
					throw expected;
				};
				final CompletionStage<?> result = goesLive ?
					evita.updateCatalogAsync(catalogName, (Consumer<EvitaSessionContract>) updater::apply)
						.onChangesVisible() :
					evita.updateCatalogAsync(catalogName, updater, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);

				final ExecutionException failure = assertThrows(ExecutionException.class, () ->
					result.toCompletableFuture().get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
				);
				assertSame(expected, failure.getCause());
			});
		}

		/**
		 * A failed function throws immediately in a live catalog and fails its stage after a warm-up flush.
		 *
		 * @param warmingUp whether the catalog has yet to go live
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("An asynchronous function reports failure after the warm-up flush or throws in a live catalog")
		void shouldReportFunctionFailureAccordingToCatalogState(
			boolean warmingUp, @Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, liveCatalog) -> {
				final String catalogName = warmingUp ? liveCatalog + "WarmUp" : liveCatalog;
				if (warmingUp) {
					evita.defineCatalog(catalogName);
				}
				final EvitaInvalidUsageException expected = new EvitaInvalidUsageException("Update refused.");
				final Function<EvitaSessionContract, Void> updater = session -> {
					if (warmingUp) {
						session.defineEntitySchema("NewCollection").updateVia(session);
					}
					throw expected;
				};
				if (warmingUp) {
					final CompletionStage<Void> result = evita.updateCatalogAsync(
						catalogName, updater, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
					);
					final ExecutionException failure = assertThrows(ExecutionException.class, () ->
						result.toCompletableFuture().get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
					);
					assertSame(expected, failure.getCause());
					assertTrue(evita.<Boolean>queryCatalog(catalogName, session -> {
						return session.getEntitySchema("NewCollection").isPresent();
					}));
				} else {
					assertSame(expected, assertThrows(EvitaInvalidUsageException.class, () ->
						evita.updateCatalogAsync(catalogName, updater, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE)
					));
				}
			});
		}
	}

	/**
	 * Changing and reading the schema within one session.
	 */
	@Nested
	@DisplayName("Schema changes")
	@Tag(SCHEMA)
	class SchemaChanges {

		/**
		 * Catalog builders must target the catalog they came from.
		 *
		 * @param fetch whether the update fetches the schema
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("Both catalog schema update forms refuse a builder from another catalog")
		void shouldRefuseUpdateWhenBuilderTargetsAnotherCatalog(
			boolean fetch, @Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, catalogName) -> {
				final CatalogSchemaBuilder foreign = evita.defineCatalog(catalogName + "Other")
					.withAttribute("address", String.class, AttributeSchemaEditor::nullable);
				evita.updateCatalog(catalogName, session -> {
					assertThrows(EvitaInvalidUsageException.class, () -> {
						if (fetch) {
							session.updateAndFetchCatalogSchema(foreign);
						} else {
							session.updateCatalogSchema(foreign);
						}
					});
					assertTrue(session.getCatalogSchema().getAttribute("address").isEmpty());
				});
			});
		}

		/**
		 * The returned version is the version of the altered schema, or the current one when nothing changed.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should return and show the altered catalog schema after every kind of update")
		void shouldReturnAlteredCatalogSchema(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						final int initialVersion = session.getCatalogSchema().version();
						assertEquals(
							initialVersion, session.updateCatalogSchema(session.getCatalogSchema().openForWrite())
						);

						final int firstVersion = session.updateCatalogSchema(
							session.getCatalogSchema()
								.openForWrite()
								.withAttribute("url", String.class, AttributeSchemaEditor::nullable)
						);
						assertTrue(firstVersion > initialVersion);
						assertEquals(firstVersion, session.getCatalogSchema().version());
						assertTrue(session.getCatalogSchema().getAttribute("url").isPresent());

						final SealedCatalogSchema second = session.updateAndFetchCatalogSchema(
							session.getCatalogSchema()
								.openForWrite()
								.withAttribute("ean", String.class, AttributeSchemaEditor::nullable)
						);
						assertTrue(second.version() > firstVersion);
						assertTrue(second.getAttribute("url").isPresent());
						assertTrue(second.getAttribute("ean").isPresent());
						assertEquals(second.version(), session.getCatalogSchema().version());

						final SealedCatalogSchema third = session.updateAndFetchCatalogSchema(
							new ModifyCatalogSchemaDescriptionMutation("All the goods.")
						);
						assertTrue(third.version() > second.version());
						assertEquals("All the goods.", third.getDescription());
						assertEquals("All the goods.", session.getCatalogSchema().getDescription());
					}
				)
			);
		}

		/**
		 * The schema returned by the update and the one read afterwards agree, and a deleted collection has none.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should return the altered entity schema and forget the one of a deleted collection")
		void shouldReturnAlteredEntitySchema(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						final SealedEntitySchema initial = session.getEntitySchemaOrThrowException(Product.class);
						final SealedEntitySchema altered = session.updateAndFetchEntitySchema(
							initial.openForWrite().withAttribute("ean", String.class, AttributeSchemaEditor::nullable)
						);
						assertTrue(altered.version() > initial.version());
						assertTrue(altered.getAttribute("ean").isPresent());
						final SealedEntitySchema current = session.getEntitySchemaOrThrowException(Product.class);
						assertEquals(altered.version(), current.version());
						assertTrue(current.getAttribute("ean").isPresent());

						assertTrue(session.deleteCollection(Product.class));
						assertFalse(session.deleteCollection(Product.class), "The collection is gone already.");
						assertTrue(session.getEntitySchema(Product.class).isEmpty());
						assertFalse(session.getAllEntityTypes().contains(ENTITY_PRODUCT));
					}
				)
			);
		}

		/**
		 * The strict mode protects the catalog from collections created by a typo in the entity type.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should switch the creation of unknown collections off and on")
		void shouldSwitchCreationOfUnknownCollections(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						session.getCatalogSchema().openForWrite().verifyCatalogSchemaStrictly().updateVia(session);
						assertTrue(session.getCatalogSchema().getCatalogEvolutionMode().isEmpty());
						assertThrows(
							EvitaInvalidUsageException.class,
							() -> session.createNewEntity("Porduct", 1).upsertVia(session)
						);

						session.getCatalogSchema()
							.openForWrite()
							.verifyCatalogSchemaButCreateOnTheFly()
							.updateVia(session);
						session.createNewEntity("Prototype", 1).upsertVia(session);
						assertTrue(session.getAllEntityTypes().contains("Prototype"));
						assertFalse(session.getAllEntityTypes().contains("Porduct"));
					}
				)
			);
		}

		/**
		 * The session was opened before the other one stored its entity, and the two changes do not conflict.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should define a collection after another session has stored an entity")
		void shouldDefineCollectionWhenAnotherSessionHasStoredEntity(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, catalogName) -> {
				final EvitaSessionContract older = evita.createReadWriteSession(catalogName);
				evita.updateCatalog(catalogName, session -> {
					session.createNewEntity(ENTITY_PARAMETER, 2).upsertVia(session);
				});

				older.defineEntitySchema("Store")
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_CODE, String.class, AttributeSchemaEditor::nullable)
					.updateVia(older);
				assertTrue(
					older.getEntitySchemaOrThrowException("Store").getAttribute(ATTRIBUTE_CODE).isPresent()
				);
				older.createNewEntity("Store", 1).setAttribute(ATTRIBUTE_CODE, "prague").upsertVia(older);
				older.close();

				assertTrue(isStored(evita, catalogName, "Store", 1));
				assertTrue(isStored(evita, catalogName, ENTITY_PARAMETER, 2));
			});
		}

		/**
		 * Both sessions change the schema of the same collection, so only the first commit may succeed.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should refuse the later commit of two sessions that changed the same collection schema")
		void shouldRefuseLaterCommitWhenTwoSessionsChangedSameCollectionSchema(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(evitaServer, evitaClient, (evita, catalogName) -> {
				final EvitaSessionContract older = evita.createReadWriteSession(catalogName);
				evita.updateCatalog(catalogName, session -> {
					session.getEntitySchemaOrThrowException(ENTITY_PARAMETER).openForWrite()
						.withAttribute("first", String.class, AttributeSchemaEditor::nullable).updateVia(session);
				});

				older.getEntitySchemaOrThrowException(ENTITY_PARAMETER).openForWrite()
					.withAttribute("second", String.class, AttributeSchemaEditor::nullable).updateVia(older);
				assertThrows(RuntimeException.class, older::close);

				evita.queryCatalog(catalogName, session -> {
					final SealedEntitySchema schema = session.getEntitySchemaOrThrowException(ENTITY_PARAMETER);
					assertTrue(schema.getAttribute("first").isPresent());
					assertTrue(schema.getAttribute("second").isEmpty());
				});
			});
		}

		/**
		 * A rolled back schema change is absent from the schema seen by a new session.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A rolled back schema change is absent from the schema")
		void shouldForgetSchemaWhenTransactionRollsBack(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					assertThrows(
						IllegalStateException.class,
						() -> evita.updateCatalog(
							catalogName,
							(Consumer<EvitaSessionContract>) session -> {
								session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
									.openForWrite()
									.withAttribute("barcode", String.class, AttributeSchemaEditor::nullable)
									.updateVia(session);
								assertTrue(
									session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
										.getAttribute("barcode")
										.isPresent()
								);
								throw new IllegalStateException("The application failed after changing the schema.");
							}
						)
					);
					evita.queryCatalog(
						catalogName,
						session -> {
							assertTrue(
								session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
									.getAttribute("barcode")
									.isEmpty()
							);
						}
					);
				}
			);
		}

		/**
		 * Renaming a collection changes also the schemas of the collections that refer to it.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should refer to the renamed collection by its new name")
		void shouldRefreshReferencesWhenCollectionIsRenamed(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						assertEquals(
							ENTITY_BRAND,
							session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
								.getReferenceOrThrowException(REFERENCE_BRAND)
								.getReferencedEntityType()
						);
						assertTrue(session.renameCollection(ENTITY_BRAND, "Producer"));
						assertEquals(
							"Producer",
							session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
								.getReferenceOrThrowException(REFERENCE_BRAND)
								.getReferencedEntityType()
						);
					}
				)
			);
		}

		/**
		 * A reflected reference inherits its attributes from the reference it reflects, which lives in another schema.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should contain the attributes a reflected reference inherits from a changed reference")
		void shouldRefreshReflectedAttributesWhenTargetSchemaChanges(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
							.openForWrite()
							.withReferenceToEntity(
								REFERENCE_BRAND, ENTITY_BRAND, Cardinality.ZERO_OR_ONE,
								ReferenceSchemaEditor::indexedForFilteringAndPartitioning
							)
							.updateVia(session);
						session.getEntitySchemaOrThrowException(ENTITY_BRAND)
							.openForWrite()
							.withReflectedReferenceToEntity(
								"products", ENTITY_PRODUCT, REFERENCE_BRAND,
								ReflectedReferenceSchemaEditor::withAttributesInherited
							)
							.updateVia(session);
						assertTrue(
							session.getEntitySchemaOrThrowException(ENTITY_BRAND)
								.getReferenceOrThrowException("products")
								.getAttributes()
								.isEmpty()
						);
						session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
							.openForWrite()
							.withReferenceToEntity(
								REFERENCE_BRAND, ENTITY_BRAND, Cardinality.ZERO_OR_ONE,
								whichIs -> whichIs.withAttribute(
									"since", Integer.class, AttributeSchemaEditor::nullable
								)
							)
							.updateVia(session);
						assertTrue(
							session.getEntitySchemaOrThrowException(ENTITY_BRAND)
								.getReferenceOrThrowException("products")
								.getAttribute("since")
								.isPresent()
						);
					}
				)
			);
		}

		/**
		 * A change of a global attribute changes the schema of every collection that uses it.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should contain the changed definition of a global attribute")
		void shouldRefreshEntitySchemaWhenGlobalAttributeChanges(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> evita.updateCatalog(
					catalogName,
					session -> {
						session.getCatalogSchema()
							.openForWrite()
							.withAttribute("url", String.class, AttributeSchemaEditor::nullable)
							.updateVia(session);
						session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
							.openForWrite()
							.withGlobalAttribute("url")
							.updateVia(session);
						assertTrue(
							session.getEntitySchemaOrThrowException(ENTITY_PRODUCT).getAttribute("url").isPresent()
						);
						session.getCatalogSchema()
							.openForWrite()
							.withAttribute(
								"url", String.class, whichIs -> whichIs.withDescription("Address of the page.")
							)
							.updateVia(session);
						assertEquals(
							"Address of the page.",
							session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
								.getAttribute("url")
								.orElseThrow()
								.getDescription()
						);
					}
				)
			);
		}

		/**
		 * A reader can fetch the old schema while a global attribute change is awaiting commit.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Readers see the committed global attribute definition")
		void shouldRefreshEntitySchemaWhenGlobalAttributeCommitsAfterRead(
			@Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					evita.updateCatalog(
						catalogName,
						session -> {
							session.getCatalogSchema().openForWrite()
								.withAttribute("url", String.class, whichIs -> whichIs.withDescription("Old address"))
								.updateVia(session);
							session.getEntitySchemaOrThrowException(ENTITY_PRODUCT).openForWrite()
								.withGlobalAttribute("url")
								.updateVia(session);
						}
					);
					try (final EvitaSessionContract writer = evita.createReadWriteSession(catalogName)) {
						writer.getCatalogSchema().openForWrite()
							.withAttribute("url", String.class, whichIs -> whichIs.withDescription("New address"))
							.updateVia(writer);
						try (final EvitaSessionContract reader = evita.createReadOnlySession(catalogName)) {
							final SealedEntitySchema schema = reader.getEntitySchemaOrThrowException(ENTITY_PRODUCT);
							assertEquals("Old address", schema.getAttribute("url").orElseThrow().getDescription());
						}
					}
					try (final EvitaSessionContract reader = evita.createReadOnlySession(catalogName)) {
						final SealedEntitySchema schema = reader.getEntitySchemaOrThrowException(ENTITY_PRODUCT);
						assertEquals("New address", schema.getAttribute("url").orElseThrow().getDescription());
					}
				}
			);
		}
	}

	/**
	 * Reading the history of the catalog.
	 */
	@Nested
	@DisplayName("Catalog history")
	@Tag(CDC)
	class CatalogHistory {

		/**
		 * Requests a version before the catalog existed using either session implementation.
		 *
		 * @param remote whether to use the driver
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("An older moment reports the start of the available history")
		void shouldReportOldestDataWhenMomentPredatesCatalog(
			boolean remote, @Nonnull EvitaServer evitaServer, @Nonnull EvitaClient evitaClient
		) {
			final OffsetDateTime moment = OffsetDateTime.now().minusDays(1);
			final EvitaContract evita = remote ? evitaClient : evitaServer.getEvita();
			final String catalog = "catalogHistory" + CATALOG_SEQUENCE.incrementAndGet();
			runScenario(
				remote ? "driver" : "embedded database", evita, catalog,
				(engine, catalogName) -> engine.queryCatalog(
					catalogName,
					session -> {
						final TemporalDataNotAvailableException failure = assertThrows(
							TemporalDataNotAvailableException.class, () -> session.getLastCatalogVersionBefore(moment)
						);
						assertNotNull(failure.getOffsetDateTime());
						assertTrue(failure.getOffsetDateTime().isAfter(moment));
					}
				)
			);
		}

		/**
		 * Both calls are used to pick the version for a point-in-time backup, so the two sides of the moment must not
		 * be mixed up.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should find the version before and after the moment")
		void shouldFindVersionOnBothSidesOfMoment(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					commitParameter(evita, catalogName, 2);
					evita.queryCatalog(
						catalogName,
						session -> {
							// a moment nothing was committed after is answered by the newest version
							final MaterializedVersionBlock newest =
								session.getFirstCatalogVersionAfter(OffsetDateTime.now());
							final OffsetDateTime moment = newest.introducedAt().minusNanos(1_000_000L);

							final MaterializedVersionBlock following = session.getFirstCatalogVersionAfter(moment);
							assertEquals(newest.startVersion(), following.startVersion());
							final MaterializedVersionBlock preceding = session.getLastCatalogVersionBefore(moment);
							assertTrue(preceding.endVersion() < newest.startVersion());
							assertFalse(preceding.introducedAt().isAfter(moment));
						}
					);
				}
			);
		}

		/**
		 * Code reading the history by pages asks for the next record after it has met the end; the answer has to be
		 * the same again, not a thread waiting for a record that will never come.
		 *
		 * @param evitaServer the running server
		 * @param evitaClient the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should report the end of the history as many times as asked")
		void shouldReportEndOfHistoryRepeatedly(EvitaServer evitaServer, EvitaClient evitaClient) {
			assertSameBehaviour(
				evitaServer, evitaClient,
				(evita, catalogName) -> {
					commitParameter(evita, catalogName, 2);
					final ExecutorService reader = Executors.newSingleThreadExecutor();
					try {
						final boolean moreAfterEnd = reader.submit(
							() -> evita.queryCatalog(
								catalogName,
								session -> {
									try (
										final Stream<ChangeCatalogCapture> history = session.getMutationsHistoryForward(
											ChangeCatalogCaptureRequest.builder().build()
										)
									) {
										final Iterator<ChangeCatalogCapture> iterator = history.iterator();
										assertTrue(iterator.hasNext());
										while (iterator.hasNext()) {
											iterator.next();
										}
										return iterator.hasNext();
									}
								}
							)
						).get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
						assertFalse(moreAfterEnd);
					} finally {
						reader.shutdownNow();
					}
				}
			);
		}

		/**
		 * Stores a parameter in a transaction of its own.
		 *
		 * @param evita       the side to write to
		 * @param catalogName the name of the catalog
		 * @param primaryKey  the primary key of the parameter
		 */
		private static void commitParameter(
			@Nonnull EvitaContract evita,
			@Nonnull String catalogName,
			int primaryKey
		) {
			evita.updateCatalog(
				catalogName,
				session -> {
					session.createNewEntity(ENTITY_PARAMETER, primaryKey).upsertVia(session);
				}
			);
		}

	}

	/**
	 * Application code with assertions that must hold for the embedded database and for the driver alike.
	 */
	@FunctionalInterface
	private interface Scenario {

		/**
		 * Runs the scenario.
		 *
		 * @param evita       the embedded database or the driver
		 * @param catalogName the name of the live catalog prepared for the scenario
		 * @throws Exception when the scenario fails
		 */
		void run(@Nonnull EvitaContract evita, @Nonnull String catalogName) throws Exception;

	}

	/**
	 * Read contract of a brand, whose key is assigned by the database.
	 */
	@Entity(name = ENTITY_BRAND)
	public interface Brand extends SealedInstance<Brand, BrandEditor>, Serializable {

		@PrimaryKey(autoGenerate = true)
		int getId();

		@Attribute(name = ATTRIBUTE_CODE, nullable = true)
		@Nullable
		String getCode();

	}

	/**
	 * Write contract of a brand.
	 */
	public interface BrandEditor extends Brand, InstanceEditor<Brand> {

		@Nonnull
		BrandEditor setCode(@Nonnull String code);

	}

	/**
	 * Read contract of a category, which may be placed in a tree.
	 */
	@Entity(name = ENTITY_CATEGORY)
	public interface Category extends Serializable {

		@PrimaryKey(autoGenerate = false)
		int getId();

		@ParentEntity
		@Nullable
		Integer getParentId();

		@Attribute(name = ATTRIBUTE_CODE, nullable = true)
		@Nullable
		String getCode();

	}

	/**
	 * Read contract of a parameter, whose key is assigned by the application.
	 */
	@Entity(name = ENTITY_PARAMETER)
	public interface Parameter extends Serializable {

		@PrimaryKey(autoGenerate = false)
		int getId();

		@Attribute(name = ATTRIBUTE_CODE, nullable = true)
		@Nullable
		String getCode();

	}

	/**
	 * Read contract of a parameter group, whose key is assigned by the database.
	 */
	@Entity(name = ENTITY_PARAMETER_GROUP)
	public interface ParameterGroup extends Serializable {

		@PrimaryKey(autoGenerate = true)
		int getId();

		@Attribute(name = ATTRIBUTE_CODE, nullable = true)
		@Nullable
		String getCode();

	}

	/**
	 * Write contract of a parameter group.
	 */
	public interface ParameterGroupEditor extends ParameterGroup {

		@Nonnull
		ParameterGroupEditor setCode(@Nonnull String code);

	}

	/**
	 * Read contract of the reference from a product to a parameter.
	 */
	public interface ProductParameter extends SealedInstance<ProductParameter, ProductParameterEditor>, Serializable {

		@ReferencedEntity
		int getParameterId();

		@Attribute(name = "priority", nullable = true)
		@Nullable
		Long getPriority();

		@ReferencedEntity
		@Nullable
		Parameter getParameter();

		@ReferencedEntityGroup
		@Nullable
		ParameterGroup getGroup();

	}

	/**
	 * Write contract of the reference from a product to a parameter.
	 */
	public interface ProductParameterEditor extends ProductParameter, InstanceEditor<ProductParameter> {

		@Nonnull
		ProductParameterEditor setPriority(@Nonnull Long priority);

		@ReferencedEntityGroup
		@CreateWhenMissing
		@Nonnull
		ProductParameterEditor setNewGroup(@Nonnull Consumer<ParameterGroupEditor> group);

	}

	/**
	 * Read contract of a product, whose key is assigned by the database.
	 */
	@Entity(name = ENTITY_PRODUCT)
	public interface Product extends SealedInstance<Product, ProductEditor>, Serializable {

		@PrimaryKey(autoGenerate = true)
		int getId();

		@Attribute(name = ATTRIBUTE_CODE, nullable = true)
		@Nullable
		String getCode();

		@Reference(name = REFERENCE_BRAND, allowEmpty = true)
		@Nullable
		Brand getBrand();

		@Reference(name = REFERENCE_PARAMETERS, allowEmpty = true)
		@Nonnull
		List<ProductParameter> getParameters();

		@ReferenceRef(REFERENCE_PARAMETERS)
		@Nullable
		ProductParameter getParameter(int parameterId);

	}

	/**
	 * Write contract of a product.
	 */
	public interface ProductEditor extends Product, InstanceEditor<Product> {

		@Nonnull
		ProductEditor setCode(@Nonnull String code);

		@ReferenceRef(REFERENCE_BRAND)
		@Nonnull
		ProductEditor setNewBrand(@CreateWhenMissing @Nonnull Consumer<BrandEditor> brand);

		@ReferenceRef(REFERENCE_PARAMETERS)
		@Nonnull
		ProductEditor setParameter(int parameterId, @CreateWhenMissing @Nonnull Consumer<ProductParameterEditor> link);

	}

}
