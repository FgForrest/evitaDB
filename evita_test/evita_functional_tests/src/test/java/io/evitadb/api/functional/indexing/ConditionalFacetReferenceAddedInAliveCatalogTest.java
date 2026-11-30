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
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.FacetStatistics;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.ReferenceGroupStatistics;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.CatalogExpressionTriggerRegistry;
import io.evitadb.core.expression.trigger.DependencyType;
import io.evitadb.dataType.Scope;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.store.catalog.model.CatalogBootstrap;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.facetHaving;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.referenceSummaryOfReference;
import static io.evitadb.api.query.QueryConstraints.require;
import static io.evitadb.api.query.QueryConstraints.userFilter;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.store.catalog.OfflineCatalogImages.withOfflineCatalog;
import static io.evitadb.test.TestTags.FACET;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.WAL;
import static io.evitadb.utils.CollectionUtils.createLinkedHashMap;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A `facetedPartially` reference must facet an owner exactly while its expression holds, however the reference came
 * into the schema. The expression here reads an attribute of the referenced entity, so it is evaluated when the
 * reference is written and re-evaluated whenever the referenced entity changes.
 *
 * Every history starts from the same data - products `1` to `3` and categories `1` to `3` - and then adds the
 * conditionally faceted reference by a schema change of its own, after the data exist:
 *
 * - {@link History#WARMING_UP} - the change and every later write happen while the catalog warms up;
 * - {@link History#ALIVE} - the catalog goes live first, so the change and every later write are transactional;
 * - {@link History#ALIVE_AFTER_RESTART} - as {@link History#ALIVE}, with the engine restarted between the change and
 *   the first write of the reference;
 * - {@link History#ALIVE_RECOVERED_FROM_WAL} - the change is appended to the write-ahead log while the engine is
 *   stopped and applied during startup replay.
 *
 * All four histories use the same data and expression and must return the same facets.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("A conditionally faceted reference added by a schema change after the data exist")
@Tag(INDEXING)
@Tag(FACET)
@Tag(SCHEMA)
@Tag(WAL)
class ConditionalFacetReferenceAddedInAliveCatalogTest implements EvitaTestSupport {
	private static final String ENTITY_PRODUCT = "product";
	private static final String ENTITY_CATEGORY = "category";
	private static final String REFERENCE_LABELS = "labels";
	private static final String ATTRIBUTE_TITLE = "title";
	/**
	 * The category title {@link #SHOWN_WHEN} accepts.
	 */
	private static final String TITLE_SHOWN = "SHOWN";
	/**
	 * Names both the weight attribute of a category and the histogram of {@link #REFERENCE_LABELS} that buckets
	 * owners by the weight of the referenced category.
	 */
	private static final String HISTOGRAM_WEIGHT = "weight";
	/**
	 * The weight of category `1`; product `1` is looked up in the histogram bucket of this value.
	 */
	private static final int WEIGHT = 10;
	/**
	 * The expression {@link #REFERENCE_LABELS} is faceted by - a referenced category titled {@link #TITLE_SHOWN}.
	 */
	private static final String SHOWN_WHEN = "($reference.referencedEntity.attributes['title'] ?? '') == 'SHOWN'";
	/**
	 * Categories `1` (titled {@link #TITLE_SHOWN}), `2` (titled `HIDDEN`) and `3` (no title at all).
	 */
	private static final int CATEGORY_COUNT = 3;
	/**
	 * What {@link #describeTriggers()} reports while the registry holds both triggers of {@link #SHOWN_WHEN}.
	 */
	private static final String TRIGGERS_OF_THE_EXPRESSION =
		"local trigger present: true, triggers on the referenced category: 1";
	/**
	 * What {@link #describeTriggers()} reports once both triggers are gone: no local trigger and no trigger on the
	 * referenced category.
	 */
	private static final String NO_TRIGGERS =
		"local trigger present: false, triggers on the referenced category: 0";

	private TestPaths paths;
	/**
	 * The engine under test; {@link #restartEngine(EvitaConfiguration)} replaces the instance, so always read the
	 * field rather than keep a reference.
	 */
	private Evita evita;

	/**
	 * When the conditionally faceted reference enters the schema relative to the catalog going live.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private enum History {
		/**
		 * The reference is added and written while the catalog warms up.
		 */
		WARMING_UP,
		/**
		 * The reference is added and written in a live catalog.
		 */
		ALIVE,
		/**
		 * The reference is added in a live catalog and written after the engine restarted.
		 */
		ALIVE_AFTER_RESTART,
		/**
		 * The reference is added by replaying the write-ahead log when the engine starts.
		 */
		ALIVE_RECOVERED_FROM_WAL
	}

	/**
	 * Starts an engine with an empty catalog.
	 */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths(getClass().getSimpleName());
		this.evita = new Evita(getEvitaConfiguration());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/**
	 * Shuts down the engine and removes its test directories.
	 */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Verifies facet membership and counts as category titles change.
	 *
	 * @param history how the reference is added
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(History.class)
	@DisplayName("facets an owner only while the referenced entity satisfies the expression")
	void shouldFacetOwnerOnlyWhileReferencedEntitySatisfiesExpression(@Nonnull History history) {
		prepare(history);

		final Map<String, String> observed = createLinkedHashMap(4);
		// product 1 -> category 3 (no title), product 2 -> category 1 (SHOWN), product 3 -> category 2 (HIDDEN)
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				labelProduct(session, 1, 3);
				labelProduct(session, 2, 1);
				labelProduct(session, 3, 2);
			}
		);
		observed.put("references written", observeFacets());

		// the expression of product 1 stays false
		this.evita.updateCatalog(TEST_CATALOG, retitleCategory(3, "STILL HIDDEN"));
		observed.put("category 3 retitled, still not shown", observeFacets());

		// the expression of product 3 turns true
		this.evita.updateCatalog(TEST_CATALOG, retitleCategory(2, TITLE_SHOWN));
		observed.put("category 2 retitled to SHOWN", observeFacets());

		// the expression of product 2 turns false
		this.evita.updateCatalog(TEST_CATALOG, retitleCategory(1, "HIDDEN"));
		observed.put("category 1 retitled to HIDDEN", observeFacets());

		final Map<String, String> expected = createLinkedHashMap(4);
		expected.put("references written", "owners by facet {1=[2], 2=[], 3=[]}, summary {1=1}");
		expected.put("category 3 retitled, still not shown", "owners by facet {1=[2], 2=[], 3=[]}, summary {1=1}");
		expected.put("category 2 retitled to SHOWN", "owners by facet {1=[2], 2=[3], 3=[]}, summary {1=1, 2=1}");
		expected.put("category 1 retitled to HIDDEN", "owners by facet {1=[], 2=[3], 3=[]}, summary {2=1}");
		assertEquals(expected, observed, history + ": the faceted owners differ from what the expression allows");
	}

	/**
	 * Verifies that the local and cross-entity triggers remain available after the schema change.
	 *
	 * @param history how the reference is added
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(History.class)
	@DisplayName("keeps the expression triggers of the added reference once the schema change is committed")
	void shouldKeepExpressionTriggersOfAddedReferenceAfterCommit(@Nonnull History history) {
		final Map<String, String> observed = prepare(history);
		observed.put("after the schema change", describeTriggers());

		final Map<String, String> expected = createLinkedHashMap(2);
		if (history != History.ALIVE_RECOVERED_FROM_WAL) {
			expected.put("inside the session of the schema change", TRIGGERS_OF_THE_EXPRESSION);
		}
		expected.put("after the schema change", TRIGGERS_OF_THE_EXPRESSION);
		assertEquals(expected, observed, history + ": the trigger registry does not know the added expression");
	}

	/**
	 * Verifies that removing a conditional reference drops both triggers before the next category write.
	 */
	@Test
	@DisplayName("removes the expression triggers when the reference is removed in a live catalog")
	void shouldRemoveExpressionTriggersAfterReferenceRemoval() {
		prepare(History.WARMING_UP);
		this.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
		assertEquals(TRIGGERS_OF_THE_EXPRESSION, describeTriggers());

		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
				.openForWrite()
				.withoutReferenceTo(REFERENCE_LABELS)
				.updateVia(session);
		});

		assertAll(
			() -> assertEquals(NO_TRIGGERS, describeTriggers()),
			() -> assertDoesNotThrow(() -> this.evita.updateCatalog(TEST_CATALOG, retitleCategory(1, "HIDDEN")))
		);
	}

	/**
	 * Verifies that deleting the owner collection drops both triggers before the next category write.
	 */
	@Test
	@DisplayName("removes the expression triggers when the owner collection is deleted in a live catalog")
	void shouldRemoveExpressionTriggersAfterOwnerCollectionDeletion() {
		prepare(History.WARMING_UP);
		this.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
		assertEquals(TRIGGERS_OF_THE_EXPRESSION, describeTriggers());

		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.deleteCollection(ENTITY_PRODUCT);
		});

		assertAll(
			() -> assertEquals(NO_TRIGGERS, describeTriggers()),
			() -> assertDoesNotThrow(() -> this.evita.updateCatalog(TEST_CATALOG, retitleCategory(1, "HIDDEN")))
		);
	}

	/**
	 * Verifies that an expression-based histogram added in a live catalog follows a category title change. Category `1`
	 * gets its weight before the histogram reference enters the schema by a change of its own, so - like the faceted
	 * reference - the reference is added after the data exist.
	 */
	@Test
	@Tag(HISTOGRAM)
	@DisplayName("re-evaluates the condition of a histogram added in a live catalog")
	void shouldReevaluateHistogramAddedInAliveCatalog() {
		prepareFixture(History.ALIVE);
		assertEquals(
			CatalogState.ALIVE, this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getCatalogState()
		);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(ENTITY_CATEGORY)
				.openForWrite()
				.withAttribute(HISTOGRAM_WEIGHT, Integer.class, attribute -> attribute.filterable().nullable())
				.updateVia(session);
			session.getEntity(ENTITY_CATEGORY, 1, entityFetchAllContent())
				.orElseThrow()
				.openForWrite()
				.setAttribute(HISTOGRAM_WEIGHT, WEIGHT)
				.upsertVia(session);
		});
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(ENTITY_PRODUCT)
				.openForWrite()
				.withReferenceToEntity(
					REFERENCE_LABELS, ENTITY_CATEGORY, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs
						.indexedForFilteringAndPartitioning()
						.bucketed(
							HISTOGRAM_WEIGHT,
							ExpressionFactory.parse("$reference.referencedEntity.attributes['weight']")
						)
						.bucketedPartially(ExpressionFactory.parse(SHOWN_WHEN))
				)
				.updateVia(session);
		});
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			labelProduct(session, 1, 1);
		});
		final boolean beforeRetitle = isOwnerInHistogramBucket();
		this.evita.updateCatalog(TEST_CATALOG, retitleCategory(1, "HIDDEN"));
		assertEquals(
			List.of(true, false), List.of(beforeRetitle, isOwnerInHistogramBucket()),
			"whether product 1 is in the bucket of its category's weight before and after the category is retitled"
		);
	}

	/**
	 * Looks for product 1 in the histogram bucket for the referenced category's weight.
	 *
	 * @return whether product 1 is in the bucket
	 */
	private boolean isOwnerInHistogramBucket() {
		final ReferencedTypeEntityIndex index = (ReferencedTypeEntityIndex) IndexingTestSupport
			.getReferencedEntityTypeIndex(
				this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow()
					.getCollectionForEntity(ENTITY_PRODUCT).orElseThrow(),
				Scope.LIVE, REFERENCE_LABELS
			);
		final FilterIndex bucketIndex = index == null ? null : index.getHistogramFilterIndex(HISTOGRAM_WEIGHT, null);
		return bucketIndex != null && bucketIndex.getRecordsEqualTo(WEIGHT).contains(1);
	}

	/**
	 * Defines the fixture and adds the conditionally faceted reference in the specified history.
	 *
	 * @param history how the reference is added
	 * @return a map containing the trigger observation if the change was applied in a session
	 */
	@Nonnull
	private Map<String, String> prepare(@Nonnull History history) {
		prepareFixture(history);
		final Map<String, String> observations = createLinkedHashMap(2);
		if (history == History.ALIVE_RECOVERED_FROM_WAL) {
			recoverSchemaChangeFromWal();
		} else {
			final String insideSchemaChange = this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					addFacetedReference(session.getEntitySchemaOrThrowException(ENTITY_PRODUCT))
						.updateVia(session);
					return describeTriggers();
				}
			);
			observations.put("inside the session of the schema change", insideSchemaChange);
			if (history == History.ALIVE_AFTER_RESTART) {
				this.evita.close();
				restartEngine(getEvitaConfiguration());
			}
		}
		assertEquals(
			history == History.WARMING_UP ? CatalogState.WARMING_UP : CatalogState.ALIVE,
			this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getCatalogState()
		);
		return observations;
	}

	/**
	 * Creates the schemas, categories `1` and `3` and products `1` to `3` while warming up and goes live if the history
	 * requires it; category `2` follows in a session of its own.
	 *
	 * @param history when the catalog should go live
	 */
	private void prepareFixture(@Nonnull History history) {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(ENTITY_CATEGORY)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_TITLE, String.class, whichIs -> whichIs.filterable().nullable())
					.updateVia(session);
				session.defineEntitySchema(ENTITY_PRODUCT)
					.withoutGeneratedPrimaryKey()
					.updateVia(session);
				session.createNewEntity(ENTITY_CATEGORY, 1)
					.setAttribute(ATTRIBUTE_TITLE, TITLE_SHOWN)
					.upsertVia(session);
				session.createNewEntity(ENTITY_CATEGORY, 3).upsertVia(session);
				for (int pk = 1; pk <= 3; pk++) {
					session.createNewEntity(ENTITY_PRODUCT, pk).upsertVia(session);
				}
				if (history != History.WARMING_UP) {
					session.goLiveAndClose();
				}
			}
		);
		// Initialize the live WAL with a data transaction before appending a schema change offline.
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(ENTITY_CATEGORY, 2).setAttribute(ATTRIBUTE_TITLE, "HIDDEN").upsertVia(session);
		});
	}

	/**
	 * Prepares the same reference definition for a session update or an offline WAL append.
	 *
	 * @param productSchema the current product schema
	 * @return the builder with the new reference
	 */
	@Nonnull
	private static EntitySchemaBuilder addFacetedReference(@Nonnull SealedEntitySchema productSchema) {
		return productSchema.openForWrite().withReferenceToEntity(
			REFERENCE_LABELS, ENTITY_CATEGORY, Cardinality.ZERO_OR_MORE,
			whichIs -> whichIs.indexedForFiltering().faceted().facetedPartially(ExpressionFactory.parse(SHOWN_WHEN))
		);
	}

	/**
	 * Captures the schema mutation without applying it, appends it with the engine stopped, then replays the WAL.
	 */
	private void recoverSchemaChangeFromWal() {
		final CatalogSchemaContract catalogSchema;
		final SealedEntitySchema productSchema;
		final ModifyEntitySchemaMutation mutation;
		try (EvitaSessionContract session = this.evita.createReadOnlySession(TEST_CATALOG)) {
			catalogSchema = session.getCatalogSchema();
			productSchema = session.getEntitySchemaOrThrowException(ENTITY_PRODUCT);
			mutation = addFacetedReference(productSchema).toMutation().orElseThrow();
		}
		this.evita.close();
		final EvitaConfiguration configuration = getEvitaConfiguration();
		final long appendedVersion = appendSchemaChangeToWal(configuration, catalogSchema, productSchema, mutation);
		final CatalogBootstrap beforeStart = lastBootstrap(configuration, TEST_CATALOG);
		assertTrue(
			beforeStart.catalogVersion() < appendedVersion,
			"the appended transaction must be beyond the published version " + beforeStart.catalogVersion()
		);
		restartEngine(configuration);
	}

	/**
	 * Starts the engine and waits for catalog loading and replay to finish.
	 *
	 * @param configuration the configuration over the existing catalog directories
	 */
	private void restartEngine(@Nonnull EvitaConfiguration configuration) {
		this.evita = new Evita(configuration);
		this.evita.waitUntilFullyInitialized();
	}

	/**
	 * Appends and synchronizes one committed schema transaction while the engine is stopped.
	 *
	 * @param configuration the configuration over the stored catalog
	 * @param catalogSchema the schema of the stored catalog
	 * @param productSchema the schema of the transaction's owner type
	 * @param mutation the unapplied reference schema change
	 * @return the catalog version of the appended transaction
	 */
	private static long appendSchemaChangeToWal(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntitySchemaContract productSchema,
		@Nonnull ModifyEntitySchemaMutation mutation
	) {
		return withOfflineCatalog(
			configuration, TEST_CATALOG,
			service -> {
				final long catalogVersion = service.getLastCatalogVersion();
				assertEquals(
					catalogVersion, service.getLastCatalogVersionInMutationStream(),
					"the stored catalog must have incorporated its whole log"
				);
				final long nextVersion = catalogVersion + 1;
				final UUID transactionId = UUIDUtil.randomUUID();
				try (IsolatedWalPersistenceService transactionLog = service.createIsolatedWalPersistenceService(
					transactionId, catalogSchema,
					entityType -> ENTITY_PRODUCT.equals(entityType) ? productSchema : null
				)) {
					transactionLog.write(catalogVersion, mutation);
					service.appendWalAndDiscardDeferringSync(
						catalogVersion,
						new TransactionMutation(
							transactionId, nextVersion, transactionLog.getMutationCount(),
							transactionLog.getMutationSizeInBytes(), OffsetDateTime.now()
						),
						transactionLog.getWalReference()
					);
				}
				service.syncWal();
				return nextVersion;
			}
		);
	}

	/**
	 * Describes what the expression trigger registry of the catalog, as the calling thread sees it, knows about
	 * {@link #REFERENCE_LABELS}: whether the reference has a local trigger evaluating its expression when an owner is
	 * written, and how many triggers re-evaluate an expression when an attribute of a category changes.
	 *
	 * @return the description
	 */
	@Nonnull
	private String describeTriggers() {
		final CatalogExpressionTriggerRegistry registry = ((Catalog) this.evita.getCatalogInstance(TEST_CATALOG)
			.orElseThrow())
			.getExpressionTriggerRegistry();
		return "local trigger present: " +
			(registry.getLocalTrigger(ENTITY_PRODUCT, REFERENCE_LABELS, Scope.LIVE) != null) +
			", triggers on the referenced category: " +
			registry.getTriggersFor(ENTITY_CATEGORY, DependencyType.REFERENCED_ENTITY_ATTRIBUTE).size();
	}

	/**
	 * Describes the faceting of {@link #REFERENCE_LABELS}: the products a `facetHaving` of each category returns, and
	 * the count of every facet the reference summary lists.
	 *
	 * @return the description
	 */
	@Nonnull
	private String observeFacets() {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				final SortedMap<Integer, List<Integer>> ownersByFacet = new TreeMap<>();
				for (int category = 1; category <= CATEGORY_COUNT; category++) {
					ownersByFacet.put(
						category,
						session.query(
								query(
									collection(ENTITY_PRODUCT),
									filterBy(userFilter(facetHaving(REFERENCE_LABELS, entityPrimaryKeyInSet(category))))
								),
								EntityReferenceContract.class
							)
							.getRecordData()
							.stream()
							.map(EntityReferenceContract::getPrimaryKey)
							.toList()
					);
				}
				final ReferenceSummary summary = session.query(
						query(collection(ENTITY_PRODUCT), require(referenceSummaryOfReference(REFERENCE_LABELS))),
						EntityReferenceContract.class
					)
					.getExtraResult(ReferenceSummary.class);
				final SortedMap<Integer, Integer> countByFacet = new TreeMap<>();
				final ReferenceGroupStatistics statistics = summary == null ?
					null : summary.getReferenceGroupStatistics(REFERENCE_LABELS);
				if (statistics != null) {
					for (FacetStatistics facet : statistics.getFacetStatistics()) {
						countByFacet.put(facet.getFacetEntity().getPrimaryKey(), facet.getCount());
					}
				}
				return "owners by facet " + ownersByFacet + ", summary " + countByFacet;
			}
		);
	}

	/**
	 * Adds a reference of {@link #REFERENCE_LABELS} to a product.
	 *
	 * @param session  the session
	 * @param product  the product primary key
	 * @param category the referenced category primary key
	 */
	private static void labelProduct(@Nonnull EvitaSessionContract session, int product, int category) {
		session.getEntity(ENTITY_PRODUCT, product, entityFetchAllContent())
			.orElseThrow()
			.openForWrite()
			.setReference(REFERENCE_LABELS, category)
			.upsertVia(session);
	}

	/**
	 * Creates a write changing the title of a category.
	 *
	 * @param category the category primary key
	 * @param title    the new title
	 * @return the write
	 */
	@Nonnull
	private static Consumer<EvitaSessionContract> retitleCategory(int category, @Nonnull String title) {
		return session -> session.getEntity(ENTITY_CATEGORY, category, entityFetchAllContent())
			.orElseThrow()
			.openForWrite()
			.setAttribute(ATTRIBUTE_TITLE, title)
			.upsertVia(session);
	}

	/**
	 * Builds the configuration of an engine over the test directories.
	 *
	 * @return the configuration
	 */
	@Nonnull
	private EvitaConfiguration getEvitaConfiguration() {
		return newTestEvitaConfigurationBuilder(this.paths)
			.server(ServerOptions.builder().closeSessionsAfterSecondsOfInactivity(-1).build())
			.build();
	}
}
