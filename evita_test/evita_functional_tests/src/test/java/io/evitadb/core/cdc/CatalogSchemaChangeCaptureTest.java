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

package io.evitadb.core.cdc;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.requestResponse.cdc.CaptureArea;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureCriteria;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.cdc.DataSite;
import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.api.requestResponse.cdc.SchemaSite;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.NamedLocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.parent.SetParentMutation;
import io.evitadb.api.requestResponse.data.mutation.price.SetPriceInnerRecordHandlingMutation;
import io.evitadb.api.requestResponse.data.mutation.price.UpsertPriceMutation;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.mutation.NamedSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.RemoveAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.RemoveEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies collection scope and container filtering on captures from a live publisher and from WAL history.
 */
@DisplayName("Collection scope and container filtering in catalog captures")
@Tag(ENGINE)
@Tag(CDC)
@Tag(SCHEMA)
class CatalogSchemaChangeCaptureTest implements EvitaTestSupport {

	/** Test storage for the catalog. */
	private TestPaths paths;
	/** Engine accessed through the public session API. */
	private Evita evita;

	/** Creates an empty catalog in warm-up mode. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("CatalogSchemaChangeCaptureTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/** Closes the engine and removes its test storage. */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/** The same attribute mutation has catalog scope or collection scope depending on its position. */
	@Test
	@DisplayName("Should distinguish a global attribute edit from a local edit in the same batch")
	void shouldDistinguishGlobalAndLocalAttributeEdits() throws InterruptedException {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite().withAttribute("code", String.class).updateVia(session);
			session.defineEntitySchema("Local").withAttribute("localCode", String.class).updateVia(session);
			session.goLiveAndClose();
		});

		assertCaptures(
			() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(
					new CreateEntitySchemaMutation("A"),
					new ModifyAttributeSchemaDescriptionMutation("code", "Global description"),
					new ModifyEntitySchemaMutation(
						"Local", new ModifyAttributeSchemaDescriptionMutation("localCode", "Local description")
					),
					new CreateEntitySchemaMutation("B")
				);
			}),
			List.of(
				new SchemaEvent(CreateEntitySchemaMutation.class.getSimpleName(), "A"),
				new SchemaEvent(ModifyAttributeSchemaDescriptionMutation.class.getSimpleName(), null),
				new SchemaEvent(ModifyEntitySchemaMutation.class.getSimpleName(), "Local"),
				new SchemaEvent(ModifyAttributeSchemaDescriptionMutation.class.getSimpleName(), "Local"),
				new SchemaEvent(CreateEntitySchemaMutation.class.getSimpleName(), "B")
			)
		);
	}

	/** Both a standalone rename and one following another collection's edit carry their own source name. */
	@Test
	@DisplayName("Should label standalone and batched renames with their source names")
	void shouldLabelRenamesWithSourceNames() throws InterruptedException {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema("A").updateVia(session);
			session.defineEntitySchema("B").updateVia(session);
			session.goLiveAndClose();
		});

		assertCaptures(
			() -> {
				this.evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.renameCollection("B", "C"));
				});
				this.evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(
						new ModifyEntitySchemaMutation("A", new ModifyEntitySchemaDescriptionMutation("Edited A")),
						new ModifyEntitySchemaNameMutation("C", "D", false)
					);
				});
			},
			List.of(
				new SchemaEvent(ModifyEntitySchemaNameMutation.class.getSimpleName(), "B"),
				new SchemaEvent(ModifyEntitySchemaMutation.class.getSimpleName(), "A"),
				new SchemaEvent(ModifyEntitySchemaDescriptionMutation.class.getSimpleName(), "A"),
				new SchemaEvent(ModifyEntitySchemaNameMutation.class.getSimpleName(), "C")
			)
		);
	}

	/**
	 * Schema records carry the collection without a key, data records carry their collection and key, and a
	 * transaction delimiter that follows them carries neither.
	 */
	@Test
	@DisplayName("Should keep the data record key and leave the following transaction delimiter unscoped")
	void shouldScopeDataRecordsAndLeaveFollowingDelimiterUnscoped() throws InterruptedException {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema("A")
				.withoutGeneratedPrimaryKey()
				.withAttribute("code", String.class)
				.updateVia(session);
			session.goLiveAndClose();
		});
		final List<CaptureEvent> delimiter = List.of(
			new CaptureEvent(CaptureArea.INFRASTRUCTURE, TransactionMutation.class.getSimpleName(), null, null)
		);
		final List<CaptureEvent> first = editAndUpsertCapturesOfA(1);
		final List<CaptureEvent> second = editAndUpsertCapturesOfA(2);

		// a delimiter leads its own transaction in both directions, so only the second one follows scoped records
		assertCaptures(
			() -> {
				editAndUpsertA(1);
				editAndUpsertA(2);
			},
			CatalogSchemaChangeCaptureTest::captureEvents,
			Stream.of(delimiter, first, delimiter, second).flatMap(List::stream).toList(),
			Stream.of(delimiter, second.reversed(), delimiter, first.reversed()).flatMap(List::stream).toList(),
			schemaForA(),
			ChangeCatalogCaptureCriteria.builder()
				.area(CaptureArea.DATA)
				.site(DataSite.builder().entityType("A").build())
				.build(),
			ChangeCatalogCaptureCriteria.builder().area(CaptureArea.INFRASTRUCTURE).build()
		);
	}

	/** Checks that a subscriber filtered by collection receives every matching schema event. */
	@Nested
	@DisplayName("Subscriptions filtered by collection")
	class EntityTypeFilter {

		/** A local attribute edit and its following reference sibling both match the collection filter. */
		@Test
		@DisplayName("Should deliver both matching children and exclude other schema changes")
		void shouldDeliverBothMatchingChildren() throws InterruptedException {
			final Evita engine = CatalogSchemaChangeCaptureTest.this.evita;
			engine.updateCatalog(TEST_CATALOG, session -> {
				session.getCatalogSchema().openForWrite().withAttribute("code", String.class).updateVia(session);
				session.defineEntitySchema("A").withAttribute("localCode", String.class).updateVia(session);
				session.defineEntitySchema("B")
					.withReferenceToEntity(
						"targets", "A", Cardinality.ZERO_OR_MORE,
						reference -> reference.indexedForFilteringAndPartitioning()
					)
					.updateVia(session);
				session.goLiveAndClose();
			});

			assertCaptures(
				() -> engine.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(
						new ModifyEntitySchemaMutation("B", new ModifyEntitySchemaDescriptionMutation("Edited B")),
						new ModifyEntitySchemaMutation(
							"A",
							new ModifyAttributeSchemaDescriptionMutation("localCode", "Local description"),
							new CreateReflectedReferenceSchemaMutation(
								"sources", null, null, null, "B", "targets", null,
								AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
							)
						),
						new ModifyAttributeSchemaDescriptionMutation("code", "Global description")
					);
				}),
				List.of(
					new SchemaEvent(ModifyEntitySchemaMutation.class.getSimpleName(), "A"),
					new SchemaEvent(ModifyAttributeSchemaDescriptionMutation.class.getSimpleName(), "A"),
					new SchemaEvent(CreateReflectedReferenceSchemaMutation.class.getSimpleName(), "A")
				),
				schemaForA(), ChangeCatalogCaptureCriteria.builder().area(CaptureArea.INFRASTRUCTURE).build()
			);
		}

		/** Creating and dropping A still match the filter when B changes in the same transaction. */
		@Test
		@DisplayName("Should deliver collection creation and removal only for the requested collection")
		void shouldDeliverMatchingCollectionCreationAndRemoval() throws InterruptedException {
			final Evita engine = CatalogSchemaChangeCaptureTest.this.evita;
			engine.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);

			assertCaptures(
				() -> {
					engine.updateCatalog(TEST_CATALOG, session -> {
						session.updateCatalogSchema(
							new CreateEntitySchemaMutation("A"), new CreateEntitySchemaMutation("B")
						);
					});
					engine.updateCatalog(TEST_CATALOG, session -> {
						assertTrue(session.deleteCollection("A"));
						assertTrue(session.deleteCollection("B"));
					});
				},
				List.of(
					new SchemaEvent(CreateEntitySchemaMutation.class.getSimpleName(), "A"),
					new SchemaEvent(RemoveEntitySchemaMutation.class.getSimpleName(), "A")
				),
				schemaForA(), ChangeCatalogCaptureCriteria.builder().area(CaptureArea.INFRASTRUCTURE).build()
			);
		}

		/** A removal filter keeps the attribute removal of A although its collection wrapper is an upsert. */
		@Test
		@DisplayName("Should deliver a matching child removal when the wrapper operation is filtered out")
		void shouldDeliverChildRemovalWhenWrapperOperationIsFilteredOut() throws InterruptedException {
			final Evita engine = CatalogSchemaChangeCaptureTest.this.evita;
			engine.updateCatalog(TEST_CATALOG, session -> {
				session.getCatalogSchema().openForWrite().withAttribute("code", String.class).updateVia(session);
				session.defineEntitySchema("A")
					.withAttribute("localCode", String.class)
					.withAttribute("other", String.class)
					.updateVia(session);
				session.defineEntitySchema("B").withAttribute("localCode", String.class).updateVia(session);
				session.goLiveAndClose();
			});

			assertCaptures(
				() -> engine.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(
						new ModifyEntitySchemaMutation("B", new RemoveAttributeSchemaMutation("localCode")),
						new ModifyEntitySchemaMutation(
							"A",
							new ModifyAttributeSchemaDescriptionMutation("other", "Other description"),
							new RemoveAttributeSchemaMutation("localCode")
						),
						new RemoveAttributeSchemaMutation("code")
					);
				}),
				List.of(new SchemaEvent(RemoveAttributeSchemaMutation.class.getSimpleName(), "A")),
				ChangeCatalogCaptureCriteria.builder()
					.area(CaptureArea.SCHEMA)
					.site(SchemaSite.builder().entityType("A").operation(Operation.REMOVE).build())
					.build(),
				ChangeCatalogCaptureCriteria.builder().area(CaptureArea.INFRASTRUCTURE).build()
			);
		}
	}

	/** Checks container-name filtering from live subscriptions and WAL history. */
	@Nested
	@DisplayName("Subscriptions filtered by container name")
	class ContainerNameFilter {

		/** A matching attribute admits its upsert, while unrelated upserts, prices and placement are filtered out. */
		@ParameterizedTest(name = "{0} container names")
		@ValueSource(ints = {0, 1, 2})
		@DisplayName("Should deliver only data mutations matching an exact container name")
		void shouldDeliverMatchingDataMutations(int nameCount) throws InterruptedException {
			CatalogSchemaChangeCaptureTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("Product")
					.withoutGeneratedPrimaryKey()
					.withHierarchy()
					.withPrice()
					.withAttribute("desc", String.class, AttributeSchemaEditor::nullable)
					.withAttribute("description", String.class, AttributeSchemaEditor::nullable)
					.updateVia(session);
				session.goLiveAndClose();
			});

			final ContainerEvent matchingUpsert = new ContainerEvent(EntityUpsertMutation.class, null, 2);
			final ContainerEvent matchingAttribute =
				new ContainerEvent(UpsertAttributeMutation.class, "description", 2);
			final List<ContainerEvent> expected = nameCount == 0 ? List.of(
				new ContainerEvent(EntityUpsertMutation.class, null, 1),
				new ContainerEvent(UpsertAttributeMutation.class, "desc", 1),
				matchingUpsert,
				matchingAttribute,
				new ContainerEvent(EntityUpsertMutation.class, null, 3),
				new ContainerEvent(SetPriceInnerRecordHandlingMutation.class, null, 3),
				new ContainerEvent(UpsertPriceMutation.class, null, 3),
				new ContainerEvent(EntityUpsertMutation.class, null, 4),
				new ContainerEvent(SetParentMutation.class, null, 4)
			) : List.of(matchingUpsert, matchingAttribute);

			assertContainerCaptures(
				() -> CatalogSchemaChangeCaptureTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity("Product", 1).setAttribute("desc", "Short text").upsertVia(session);
					session.createNewEntity("Product", 2).setAttribute("description", "Full text").upsertVia(session);
					session.createNewEntity("Product", 3)
						.setPrice(
							1, "basic", Currency.getInstance("USD"),
							BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, true
						)
						.upsertVia(session);
					session.createNewEntity("Product", 4).setParent(1).upsertVia(session);
				}),
				expected,
				ChangeCatalogCaptureCriteria.builder()
					.dataArea(site -> site.containerName(containerNames(nameCount)))
					.build()
			);
		}

		/** The matching schema child is delivered independently of its enclosing collection mutation. */
		@ParameterizedTest(name = "{0} container names")
		@ValueSource(ints = {0, 1, 2})
		@DisplayName("Should deliver only schema mutations matching an exact container name")
		void shouldDeliverMatchingSchemaChildren(int nameCount) throws InterruptedException {
			CatalogSchemaChangeCaptureTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("Product")
					.withAttribute("desc", String.class)
					.withAttribute("description", String.class)
					.updateVia(session);
				session.goLiveAndClose();
			});

			final ContainerEvent matchingAttribute =
				new ContainerEvent(ModifyAttributeSchemaDescriptionMutation.class, "description", null);
			final List<ContainerEvent> expected = nameCount == 0 ? List.of(
				new ContainerEvent(ModifyEntitySchemaMutation.class, "Product", null),
				new ContainerEvent(ModifyAttributeSchemaDescriptionMutation.class, "desc", null),
				matchingAttribute,
				new ContainerEvent(ModifyEntitySchemaDescriptionMutation.class, null, null)
			) : List.of(matchingAttribute);

			assertContainerCaptures(
				() -> CatalogSchemaChangeCaptureTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(
						new ModifyEntitySchemaMutation(
							"Product",
							new ModifyAttributeSchemaDescriptionMutation("desc", "Short text"),
							new ModifyAttributeSchemaDescriptionMutation("description", "Full text"),
							new ModifyEntitySchemaDescriptionMutation("Product text")
						)
					);
				}),
				expected,
				ChangeCatalogCaptureCriteria.builder()
					.schemaArea(site -> site.containerName(containerNames(nameCount)))
					.build()
			);
		}

		/** Supplies the same target name for the single-name and two-name filters. */
		@Nonnull
		private static String[] containerNames(int nameCount) {
			return switch (nameCount) {
				case 0 -> new String[0];
				case 1 -> new String[]{"description"};
				case 2 -> new String[]{"description", "other"};
				default -> throw new IllegalArgumentException("Unexpected number of container names: " + nameCount);
			};
		}

		/** Checks every delivered data or schema event, omitting the infrastructure delimiters used for waiting. */
		private void assertContainerCaptures(
			@Nonnull Runnable writeChanges,
			@Nonnull List<ContainerEvent> expected,
			@Nonnull ChangeCatalogCaptureCriteria criteria
		) throws InterruptedException {
			assertCaptures(
				writeChanges,
				captures -> captures
					.filter(it -> it.area() != CaptureArea.INFRASTRUCTURE)
					.map(ContainerEvent::fromCapture)
					.toList(),
				expected,
				expected.reversed(),
				criteria,
				ChangeCatalogCaptureCriteria.builder().area(CaptureArea.INFRASTRUCTURE).build()
			);
		}
	}

	/** Identifies each mutation in the ordered sequence delivered by a container-name subscription. */
	private record ContainerEvent(
		@Nonnull Class<? extends Mutation> mutationType,
		@Nullable String containerName,
		@Nullable Integer primaryKey
	) {

		/** Reads the body type, container name and entity key from a delivered capture. */
		@Nonnull
		private static ContainerEvent fromCapture(@Nonnull ChangeCatalogCapture capture) {
			final Mutation body = capture.body();
			assertNotNull(body, "Capture has no body");
			final String name = switch (body) {
				case NamedLocalMutation<?, ?> localMutation -> localMutation.containerName();
				case NamedSchemaMutation schemaMutation -> schemaMutation.containerName();
				default -> null;
			};
			return new ContainerEvent(body.getClass(), name, capture.entityPrimaryKey());
		}
	}

	/** Builds the schema criterion for collection A. */
	@Nonnull
	private static ChangeCatalogCaptureCriteria schemaForA() {
		return ChangeCatalogCaptureCriteria.builder()
			.area(CaptureArea.SCHEMA)
			.site(SchemaSite.builder().entityType("A").build())
			.build();
	}

	/** Edits the description of collection A and upserts its entity `primaryKey` in one transaction. */
	private void editAndUpsertA(int primaryKey) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateCatalogSchema(
				new ModifyEntitySchemaMutation("A", new ModifyEntitySchemaDescriptionMutation("Edit " + primaryKey))
			);
			session.createNewEntity("A", primaryKey).setAttribute("code", "code-" + primaryKey).upsertVia(session);
		});
	}

	/** Lists the captures of one {@link #editAndUpsertA(int)} transaction after its delimiter, in write order. */
	@Nonnull
	private static List<CaptureEvent> editAndUpsertCapturesOfA(int primaryKey) {
		return List.of(
			new CaptureEvent(CaptureArea.SCHEMA, ModifyEntitySchemaMutation.class.getSimpleName(), "A", null),
			new CaptureEvent(
				CaptureArea.SCHEMA, ModifyEntitySchemaDescriptionMutation.class.getSimpleName(), "A", null
			),
			new CaptureEvent(CaptureArea.DATA, EntityUpsertMutation.class.getSimpleName(), "A", primaryKey),
			new CaptureEvent(CaptureArea.DATA, UpsertAttributeMutation.class.getSimpleName(), "A", primaryKey)
		);
	}

	/** Compares complete ordered schema event lists for the same commits on the live and history paths. */
	private void assertCaptures(
		@Nonnull Runnable writeChanges,
		@Nonnull List<SchemaEvent> expected,
		@Nonnull ChangeCatalogCaptureCriteria... criteria
	) throws InterruptedException {
		assertCaptures(
			writeChanges, CatalogSchemaChangeCaptureTest::schemaEvents, expected, expected.reversed(), criteria
		);
	}

	/**
	 * Compares the complete ordered projection of the same commits on the live path and the forward WAL history
	 * with `expectedForward`, and on the reverse WAL history with `expectedReverse`.
	 */
	private <T> void assertCaptures(
		@Nonnull Runnable writeChanges,
		@Nonnull Function<Stream<ChangeCatalogCapture>, List<T>> projection,
		@Nonnull List<T> expectedForward,
		@Nonnull List<T> expectedReverse,
		@Nonnull ChangeCatalogCaptureCriteria... criteria
	) throws InterruptedException {
		final long firstVersion = this.evita.queryCatalog(TEST_CATALOG, EvitaSessionContract::getCatalogVersion) + 1;
		final ChangeCatalogCaptureRequest.Builder request = ChangeCatalogCaptureRequest.builder()
			.criteria(criteria)
			.content(ChangeCaptureContent.BODY);
		final AwaitableCaptureSubscriber<ChangeCatalogCapture> subscriber = AwaitableCaptureSubscriber.unbounded();
		try (
			final ChangeCapturePublisher<ChangeCatalogCapture> publisher = this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					return session.registerChangeCatalogCapture(request.build());
				}
			)
		) {
			publisher.subscribe(subscriber);
			writeChanges.run();
			final long lastVersion = this.evita.queryCatalog(TEST_CATALOG, EvitaSessionContract::getCatalogVersion);

			// A later transaction delimiter proves the live stream has passed every schema event under test.
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(new CreateEntitySchemaMutation("Fence"));
			});
			final boolean reachedEnd = subscriber.awaitUntil(
				items -> items.stream().anyMatch(
					it -> it.area() == CaptureArea.INFRASTRUCTURE && it.version() > lastVersion
				),
				30, TimeUnit.SECONDS
			);
			assertNull(subscriber.getError(), "The live subscription failed");
			assertTrue(reachedEnd, "The live subscription did not reach the next transaction");

			try (
				final EvitaSessionContract session = this.evita.createReadOnlySession(TEST_CATALOG);
				final Stream<ChangeCatalogCapture> forward =
					session.getMutationsHistoryForward(request.sinceVersion(firstVersion).build());
				final Stream<ChangeCatalogCapture> reverse =
					session.getMutationsHistoryReversed(request.sinceVersion(lastVersion).build())
			) {
				assertAll(
					() -> assertEquals(
						expectedForward,
						projection.apply(subscriber.getItems().stream().takeWhile(it -> it.version() <= lastVersion)),
						"Live events"
					),
					() -> assertEquals(
						expectedForward,
						projection.apply(forward.takeWhile(it -> it.version() <= lastVersion)),
						"Forward WAL history events"
					),
					() -> assertEquals(
						expectedReverse,
						projection.apply(reverse.takeWhile(it -> it.version() >= firstVersion)),
						"Reverse WAL history events"
					)
				);
			}
		}
	}

	/** Extracts the mutation name and exact entity type from every schema capture in the test window. */
	@Nonnull
	private static List<SchemaEvent> schemaEvents(@Nonnull Stream<ChangeCatalogCapture> captures) {
		return captures
			.filter(it -> it.area() == CaptureArea.SCHEMA)
			.map(it -> {
				assertNotNull(it.body(), "Schema capture has no body");
				return new SchemaEvent(it.body().getClass().getSimpleName(), it.entityType());
			})
			.toList();
	}

	/** Extracts the area, mutation name, exact entity type and exact primary key from every capture in the window. */
	@Nonnull
	private static List<CaptureEvent> captureEvents(@Nonnull Stream<ChangeCatalogCapture> captures) {
		return captures
			.map(it -> {
				assertNotNull(it.body(), "Capture has no body");
				return new CaptureEvent(
					it.area(), it.body().getClass().getSimpleName(), it.entityType(), it.entityPrimaryKey()
				);
			})
			.toList();
	}

	/** Identifies the schema mutation and its collection, if one is present. */
	private record SchemaEvent(@Nonnull String mutation, @Nullable String entityType) {
	}

	/** Identifies a capture of any area with the collection and entity key it carries, if present. */
	private record CaptureEvent(
		@Nonnull CaptureArea area,
		@Nonnull String mutation,
		@Nullable String entityType,
		@Nullable Integer entityPrimaryKey
	) {
	}
}
