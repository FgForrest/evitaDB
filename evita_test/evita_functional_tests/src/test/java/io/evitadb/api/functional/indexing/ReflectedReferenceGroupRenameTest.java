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
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract.GroupEntityReference;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.NamingConvention;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static io.evitadb.api.query.QueryConstraints.entityGroupFetch;
import static io.evitadb.api.query.QueryConstraints.referenceContent;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.store.catalog.OfflineCatalogImages.rewriteEntitySchema;
import static io.evitadb.store.catalog.OfflineCatalogImages.withOfflineCatalog;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers inherited managed groups when a collection is renamed or replaced, through queries, checkpoints and WAL
 * recovery. Swapping the source and reflection owners exercises both orders of the catalog's relabel planning.
 */
@DisplayName("Renaming the managed group of a reflected reference")
@Tag(INDEXING)
@Tag(REFERENCE)
@Tag(SCHEMA)
class ReflectedReferenceGroupRenameTest implements EvitaTestSupport {
	/** Collection that owns the source reference in the ordinary fixture. */
	private static final String PRODUCT = "product";
	/** Collection that owns the reflection in the ordinary fixture. */
	private static final String CATEGORY = "category";
	/** Name of the reference on the source owner. */
	private static final String SOURCE_REFERENCE = "category";
	/** Name of the reference on the reflection owner. */
	private static final String PRODUCTS = "products";
	/** Original name of the managed group collection. */
	private static final String CATEGORY_GROUP = "categoryGroup";
	/** Destination name for the rename and replacement. */
	private static final String LABEL_GROUP = "labelGroup";
	/** Primary key of the group entity carried over to the destination collection. */
	private static final int GROUP_PK = 7;

	/**
	 * Renames the group to a free name with the source owner visited before the reflection owner.
	 */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Retargets the source and reflected schemas when the source owner is visited first")
	void shouldRetargetManagedGroupInheritedByReflection(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> defineGroupedReflection(session, PRODUCT, CATEGORY),
			session -> renameGroupWithCollectionOrder(session, PRODUCT, CATEGORY),
			session -> assertGroupSchemas(session, PRODUCT, CATEGORY, LABEL_GROUP)
		);
	}

	/**
	 * Renames the group with the same collection names assigned to the opposite reference roles.
	 */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Retargets the source and reflected schemas when the reflection owner is notified first")
	void shouldRetargetManagedGroupWhenReflectionOwnerIsVisitedFirst(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> defineGroupedReflection(session, CATEGORY, PRODUCT),
			session -> renameGroupWithCollectionOrder(session, CATEGORY, PRODUCT),
			session -> assertGroupSchemas(session, CATEGORY, PRODUCT, LABEL_GROUP)
		);
	}

	/**
	 * Fetches grouped reflected reference rows and their group bodies after a rename.
	 */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Fetches the renamed groups on existing reflected references")
	void shouldFetchRenamedGroupOnReflectedReferences(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> {
				defineGroupedReflection(session, PRODUCT, CATEGORY);
				session.createNewEntity(CATEGORY_GROUP, GROUP_PK).upsertVia(session);
				session.createNewEntity(CATEGORY, 1).upsertVia(session);
				for (int productPk : new int[]{1, 2}) {
					session.createNewEntity(PRODUCT, productPk)
						.setReference(SOURCE_REFERENCE, 1, ref -> ref.setGroup(CATEGORY_GROUP, GROUP_PK))
						.upsertVia(session);
				}

				// Group assignments belong to the individual rows. The automatically created reflections
				// inherit the group type, and their group primary keys are set on the reflected side.
				session.getEntity(CATEGORY, 1, referenceContent(PRODUCTS)).orElseThrow().openForWrite()
					.setReference(PRODUCTS, 1, ref -> ref.setGroup(CATEGORY_GROUP, GROUP_PK))
					.setReference(PRODUCTS, 2, ref -> ref.setGroup(CATEGORY_GROUP, GROUP_PK))
					.upsertVia(session);
			},
			session -> {
				assertReflectedGroups(session, CATEGORY_GROUP);
				assertTrue(session.renameCollection(CATEGORY_GROUP, LABEL_GROUP), "The group rename must succeed");
			},
			session -> {
				assertGroupSchemas(session, PRODUCT, CATEGORY, LABEL_GROUP);
				assertReflectedGroups(session, LABEL_GROUP);
			}
		);
	}

	/**
	 * Moves the old group collection onto an occupied name and checks that the original group entity survives.
	 */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Retargets inherited groups when their collection replaces an occupied name")
	void shouldRetargetManagedGroupWhenReplacingOccupiedCollection(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> {
				defineGroupedReflection(session, PRODUCT, CATEGORY);
				session.defineEntitySchema(LABEL_GROUP).updateVia(session);
				session.defineEntitySchema("item")
					.withReferenceToEntity("label", LABEL_GROUP, Cardinality.ZERO_OR_MORE,
						reference -> reference.withGroupTypeRelatedToEntity(CATEGORY_GROUP).indexedForFiltering())
					.updateVia(session);
				session.getEntitySchemaOrThrowException(LABEL_GROUP).openForWrite()
					.withReflectedReferenceToEntity("items", "item", "label")
					.updateVia(session);
				session.createNewEntity(CATEGORY_GROUP, GROUP_PK).upsertVia(session);
				session.createNewEntity(LABEL_GROUP, GROUP_PK + 1).upsertVia(session);
			},
			session -> assertTrue(
				session.replaceCollection(LABEL_GROUP, CATEGORY_GROUP), "The group replacement must succeed"
			),
			session -> {
				assertGroupSchemas(session, PRODUCT, CATEGORY, LABEL_GROUP);
				assertFalse(session.getAllEntityTypes().contains(CATEGORY_GROUP), "The old group name must be gone");
				assertTrue(
					session.getEntitySchemaOrThrowException(LABEL_GROUP).getReferences().isEmpty(),
					"The discarded destination's reflected declaration must be gone"
				);
				assertTrue(session.getEntity(LABEL_GROUP, GROUP_PK).isPresent(), "The incoming group must survive");
				assertTrue(
					session.getEntity(LABEL_GROUP, GROUP_PK + 1).isEmpty(), "The replaced collection must be discarded"
				);
			}
		);
	}

	/**
	 * Starts from a live checkpoint with a rename present only in the WAL, then checks the recovered checkpoint.
	 */
	@Test
	@Tag(WAL)
	@DisplayName("Retargets inherited groups during startup WAL replay")
	void shouldRetargetManagedGroupWhenReplayingRenameFromWal() {
		runAndReplay(
			session -> defineGroupedReflection(session, PRODUCT, CATEGORY),
			CATEGORY_GROUP, LABEL_GROUP,
			session -> assertGroupSchemas(session, PRODUCT, CATEGORY, LABEL_GROUP)
		);
	}

	/** Looks up managed group variants through a new session before any rename. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Exposes inherited group name variants before renaming")
	void shouldExposeInheritedGroupNameVariantsBeforeRename(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> defineGroupedReflection(session, PRODUCT, CATEGORY),
			session -> assertGroupNameVariants(session, CATEGORY, PRODUCTS, CATEGORY_GROUP),
			session -> assertGroupNameVariants(session, CATEGORY, PRODUCTS, CATEGORY_GROUP)
		);
	}

	/** Relabels the group or either participating collection in a stored reflection chain. */
	@ParameterizedTest
	@CsvSource({
		"WARMING_UP, categoryGroup", "ALIVE, categoryGroup",
		"WARMING_UP, product", "ALIVE, product",
		"WARMING_UP, category", "ALIVE, category"
	})
	@DisplayName("Retargets a stored legacy chain when its group or a participant is renamed")
	void shouldRetargetStoredLegacyChain(@Nonnull CatalogState state, @Nonnull String oldName) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, ReflectedReferenceGroupRenameTest::defineLegacyChainFixture);
				if (state == CatalogState.ALIVE) {
					evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				}
			}
			storeLegacyChain(configuration);
			final long version;
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertEquals(CATEGORY_GROUP, session.getEntitySchemaOrThrowException(PRODUCT)
						.getReferenceOrThrowException("outer").getReferencedGroupType());
					assertTrue(session.renameCollection(oldName, LABEL_GROUP));
					assertRenamedChain(session, oldName);
				});
				version = evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getVersion();
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertRenamedChain(session, oldName);
				});
			}
			assertCheckpointReached(configuration, state, version);
			assertRestartedCatalog(configuration, state, session -> assertRenamedChain(session, oldName));
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Replays the rename of either participant in a chain that is present in the published legacy schema. */
	@ParameterizedTest
	@ValueSource(strings = {PRODUCT, CATEGORY})
	@Tag(WAL)
	@DisplayName("Retargets a stored legacy chain when WAL replay renames either participant")
	void shouldRetargetStoredLegacyChainWhenReplayingParticipantRename(@Nonnull String oldName) {
		runAndReplay(
			ReflectedReferenceGroupRenameTest::defineLegacyChainFixture,
			oldName, LABEL_GROUP, session -> assertRenamedChain(session, oldName),
			ReflectedReferenceGroupRenameTest::storeLegacyChain
		);
	}

	/** Defines a valid catalog whose outer reference can be rewritten as a legacy reflection. */
	private static void defineLegacyChainFixture(@Nonnull EvitaSessionContract session) {
		defineGroupedReflection(session, PRODUCT, CATEGORY);
		session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
			.withReferenceToEntity("outer", CATEGORY, Cardinality.ZERO_OR_MORE,
				reference -> reference.indexedForFiltering())
			.updateVia(session);
	}

	/** Stores the outer reflection offline so the fixture predates the refusal to create a new chain. */
	private static void storeLegacyChain(@Nonnull EvitaConfiguration configuration) {
		rewriteEntitySchema(configuration, TEST_CATALOG, PRODUCT, schema -> schema.withReplacedReferenceSchema(
			new CreateReflectedReferenceSchemaMutation(
				"outer", null, null, null, CATEGORY, PRODUCTS, null,
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
			).mutate(schema, null)
		));
	}

	/** Checks that renaming the reflection owner also refreshes the source's retargeted declaration. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Refreshes the binding when the reflection owner is renamed")
	void shouldRebindAfterRenamingReflectionOwner(@Nonnull CatalogState state) {
		runAndRestart(
			state,
			session -> defineGroupedReflection(session, PRODUCT, CATEGORY),
			session -> {
				assertTrue(session.renameCollection(CATEGORY, "label"));
				assertGroupedBinding(session, PRODUCT, SOURCE_REFERENCE, "label", PRODUCTS);
			},
			session -> assertGroupedBinding(session, PRODUCT, SOURCE_REFERENCE, "label", PRODUCTS)
		);
	}

	/** Replays an owner relabel for each way the renamed collection participates in a reflection. */
	@ParameterizedTest
	@EnumSource(ReflectionOwnerRename.class)
	@Tag(WAL)
	@DisplayName("Refreshes the binding when replay renames a reflection participant")
	void shouldRebindRenamedOwnersWhenReplayingWal(@Nonnull ReflectionOwnerRename rename) {
		final boolean self = rename == ReflectionOwnerRename.SELF;
		final String originalReflectionOwner = self ? PRODUCT : CATEGORY;
		final String renamedOwner = rename == ReflectionOwnerRename.REFLECTION ? CATEGORY : PRODUCT;
		final String sourceOwner = rename == ReflectionOwnerRename.REFLECTION ? PRODUCT : "label";
		final String reflectionOwner = rename == ReflectionOwnerRename.SOURCE ? CATEGORY : "label";
		runAndReplay(
			session -> defineGroupedReflection(session, PRODUCT, originalReflectionOwner),
			renamedOwner, "label",
			session -> assertGroupedBinding(session, sourceOwner, SOURCE_REFERENCE, reflectionOwner, PRODUCTS)
		);
	}

	/** Identifies the participating collection renamed in the WAL fixture. */
	private enum ReflectionOwnerRename {
		/** The owner of a declared source reference. */
		SOURCE,
		/** The owner of a reflected reference to another collection. */
		REFLECTION,
		/** A collection with both the declared and reflected references. */
		SELF
	}

	/** Checks the surviving names and both bindings, including the group inherited through the chain. */
	private static void assertRenamedChain(@Nonnull EvitaSessionContract session, @Nonnull String oldName) {
		final String product = PRODUCT.equals(oldName) ? LABEL_GROUP : PRODUCT;
		final String category = CATEGORY.equals(oldName) ? LABEL_GROUP : CATEGORY;
		final String group = CATEGORY_GROUP.equals(oldName) ? LABEL_GROUP : CATEGORY_GROUP;
		assertFalse(session.getAllEntityTypes().contains(oldName));
		assertGroupSchemas(session, product, category, group);
		final ReflectedReferenceSchema outer = assertInstanceOf(
			ReflectedReferenceSchema.class, session.getEntitySchemaOrThrowException(product)
				.getReferenceOrThrowException("outer")
		);
		assertEquals(category, outer.getReferencedEntityType());
		assertTrue(outer.isBoundTo(session.getEntitySchemaOrThrowException(category)
			.getReferenceOrThrowException(PRODUCTS)));
		assertEquals(group, outer.getReferencedGroupType());
		assertGroupNameVariants(session, product, "outer", group);
	}

	/** Appends a rename beyond the published checkpoint, then verifies replay and a subsequent clean restart. */
	private void runAndReplay(
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull String oldName,
		@Nonnull String newName,
		@Nonnull Consumer<EvitaSessionContract> verify
	) {
		runAndReplay(fixture, oldName, newName, verify, null);
	}

	/** Allows a stored legacy fixture to adjust the published schema before appending the rename. */
	private void runAndReplay(
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull String oldName,
		@Nonnull String newName,
		@Nonnull Consumer<EvitaSessionContract> verify,
		@Nullable Consumer<EvitaConfiguration> updateStoredFixture
	) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final CatalogSchemaContract catalogSchema;
			final EntitySchemaContract renamedSchema;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, fixture);
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				// Initialize the live WAL before appending the separate schema transaction offline.
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(CATEGORY_GROUP, GROUP_PK).upsertVia(session);
				});
				try (EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
					catalogSchema = session.getCatalogSchema();
					renamedSchema = session.getEntitySchemaOrThrowException(oldName);
				}
			}

			if (updateStoredFixture != null) {
				updateStoredFixture.accept(configuration);
			}
			final long appendedVersion = appendRenameToWal(configuration, catalogSchema, renamedSchema, newName);
			assertTrue(
				lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < appendedVersion,
				"The rename must be beyond the published checkpoint"
			);
			final long replayedVersion;
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				replayedVersion = evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getVersion();
				assertTrue(replayedVersion >= appendedVersion, "Startup must replay the rename");
				evita.queryCatalog(TEST_CATALOG, verify);
			}

			assertCheckpointReached(configuration, CatalogState.ALIVE, replayedVersion);
			assertRestartedCatalog(configuration, CatalogState.ALIVE, verify);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Defines an indexed reference and its reflection, with the managed group declared on the source only.
	 */
	private static void defineGroupedReflection(
		@Nonnull EvitaSessionContract session, @Nonnull String sourceOwner, @Nonnull String reflectionOwner
	) {
		session.defineEntitySchema(CATEGORY_GROUP).updateVia(session);
		session.defineEntitySchema(sourceOwner)
			.withReferenceToEntity(
				SOURCE_REFERENCE, reflectionOwner, Cardinality.ZERO_OR_MORE,
				reference -> reference.withGroupTypeRelatedToEntity(CATEGORY_GROUP).indexedForFiltering()
					.withDescription("Categorization")
					.withAttribute("priority", Integer.class, attribute -> attribute.nullable())
			)
			.updateVia(session);
		session.defineEntitySchema(reflectionOwner)
			.withReflectedReferenceToEntity(PRODUCTS, sourceOwner, SOURCE_REFERENCE,
				reference -> reference.withAttributesInherited())
			.updateVia(session);
	}

	/**
	 * Checks the two owners' relative order in the collection map before renaming their group.
	 */
	private static void renameGroupWithCollectionOrder(
		@Nonnull EvitaSessionContract session, @Nonnull String sourceOwner, @Nonnull String reflectionOwner
	) {
		final List<String> order = List.copyOf(session.getAllEntityTypes());
		assertTrue(
			order.indexOf(PRODUCT) < order.indexOf(CATEGORY),
			() -> "Expected product to precede category in the collection map, but the order was " + order
		);
		final ReferenceSchemaContract reflection = session.getEntitySchemaOrThrowException(reflectionOwner)
			.getReferenceOrThrowException(PRODUCTS);
		assertEquals(
			CATEGORY_GROUP, reflection.getReferencedGroupType(), "The reflection must start with the old group"
		);
		assertTrue(session.renameCollection(CATEGORY_GROUP, LABEL_GROUP), "The group rename must succeed");
	}

	/**
	 * Compares the declared and inherited group types with the managed collection visible to this session.
	 */
	private static void assertGroupSchemas(
		@Nonnull EvitaSessionContract session,
		@Nonnull String sourceOwner,
		@Nonnull String reflectionOwner,
		@Nonnull String expectedGroup
	) {
		final ReferenceSchemaContract source = session.getEntitySchemaOrThrowException(sourceOwner)
			.getReferenceOrThrowException(SOURCE_REFERENCE);
		final ReflectedReferenceSchemaContract reflection = assertInstanceOf(
			ReflectedReferenceSchemaContract.class,
			session.getEntitySchemaOrThrowException(reflectionOwner).getReferenceOrThrowException(PRODUCTS)
		);
		assertEquals(expectedGroup, source.getReferencedGroupType(), "The source must use the current group type");
		assertTrue(source.isReferencedGroupTypeManaged(), "The source group must stay managed");
		assertEquals(expectedGroup, reflection.getReferencedGroupType(), "The reflection must inherit the group type");
		assertTrue(reflection.isReferencedGroupTypeManaged(), "The inherited group must stay managed");
		assertGroupNameVariants(session, reflectionOwner, PRODUCTS, expectedGroup);
	}

	/** Compares a grouped reflection and its inherited metadata with the source currently in the catalog. */
	static void assertGroupedBinding(
		@Nonnull EvitaSessionContract session,
		@Nonnull String sourceOwner,
		@Nonnull String sourceReference,
		@Nonnull String reflectionOwner,
		@Nonnull String reflectionName
	) {
		final ReferenceSchemaContract source = session.getEntitySchemaOrThrowException(sourceOwner)
			.getReferenceOrThrowException(sourceReference);
		final ReflectedReferenceSchema reflection = assertInstanceOf(
			ReflectedReferenceSchema.class,
			session.getEntitySchemaOrThrowException(reflectionOwner).getReferenceOrThrowException(reflectionName)
		);
		assertAll(
			() -> assertEquals(sourceOwner, reflection.getReferencedEntityType()),
			() -> assertEquals(reflectionOwner, source.getReferencedEntityType()),
			() -> assertEquals(sourceReference, reflection.getReflectedReferenceName()),
			() -> assertTrue(reflection.isBoundTo(source), "The binding must use the current source declaration"),
			() -> assertEquals(source.getDescription(), reflection.getDescription()),
			() -> assertEquals(source.getIndexedComponentsInScopes(), reflection.getIndexedComponentsInScopes()),
			() -> assertEquals(source.getAttributes(), reflection.getAttributes()),
			() -> assertEquals(CATEGORY_GROUP, reflection.getReferencedGroupType()),
			() -> assertTrue(reflection.isReferencedGroupTypeManaged()),
			() -> assertGroupNameVariants(session, reflectionOwner, reflectionName, CATEGORY_GROUP)
		);
	}

	/** Looks up the inherited name variants using the managed collection visible in this session. */
	private static void assertGroupNameVariants(
		@Nonnull EvitaSessionContract session,
		@Nonnull String reflectionOwner,
		@Nonnull String reflectionName,
		@Nonnull String groupName
	) {
		final ReferenceSchemaContract reflection = session.getEntitySchemaOrThrowException(reflectionOwner)
			.getReferenceOrThrowException(reflectionName);
		assertEquals(
			NamingConvention.generate(groupName),
			reflection.getGroupTypeNameVariants(session::getEntitySchemaOrThrowException)
		);
		assertEquals(
			NamingConvention.generate(groupName).get(NamingConvention.PASCAL_CASE),
			reflection.getReferencedGroupTypeNameVariant(
				NamingConvention.PASCAL_CASE, session::getEntitySchemaOrThrowException
			)
		);
	}

	/**
	 * Reads both reflected rows, their group references and their fetched group entities.
	 */
	private static void assertReflectedGroups(@Nonnull EvitaSessionContract session, @Nonnull String expectedGroup) {
		final SealedEntity category = session.getEntity(CATEGORY, 1, referenceContent(PRODUCTS, entityGroupFetch()))
			.orElseThrow(() -> new AssertionError("The category must exist"));
		final Collection<ReferenceContract> products = category.getReferences(PRODUCTS);
		assertEquals(2, products.size(), "Both reflected rows must be returned");
		assertEquals(
			List.of(1, 2), products.stream().map(ReferenceContract::getReferencedPrimaryKey).sorted().toList()
		);
		for (final ReferenceContract product : products) {
			final GroupEntityReference group = product.getGroup()
				.orElseThrow(() -> new AssertionError("The reflected row must have a group reference"));
			assertEquals(expectedGroup, group.getType(), "The group reference must use the current collection name");
			assertEquals(GROUP_PK, group.getPrimaryKeyOrThrowException());
			final SealedEntity groupEntity = product.getGroupEntity()
				.orElseThrow(() -> new AssertionError("The reflected row must have its group entity fetched"));
			assertEquals(expectedGroup, groupEntity.getType(), "The group body must come from the current collection");
			assertEquals(GROUP_PK, groupEntity.getPrimaryKeyOrThrowException());
		}
	}

	/**
	 * Applies the relabel through a session, then verifies it in new sessions before and after a checkpoint restart.
	 */
	private void runAndRestart(
		@Nonnull CatalogState state,
		@Nonnull Consumer<EvitaSessionContract> fixture,
		@Nonnull Consumer<EvitaSessionContract> relabel,
		@Nonnull Consumer<EvitaSessionContract> verify
	) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final long versionBeforeClose;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, fixture);
				if (state == CatalogState.ALIVE) {
					evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				}
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow(), "Catalog state before relabel");
				evita.updateCatalog(TEST_CATALOG, relabel);
				versionBeforeClose = evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getVersion();
				evita.queryCatalog(TEST_CATALOG, verify);
			}

			assertCheckpointReached(configuration, state, versionBeforeClose);
			assertRestartedCatalog(configuration, state, verify);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Checks that a live restart will read a published checkpoint that includes the relabel.
	 */
	private static void assertCheckpointReached(
		@Nonnull EvitaConfiguration configuration, @Nonnull CatalogState state, long committedVersion
	) {
		if (state == CatalogState.ALIVE) {
			final long publishedVersion = lastBootstrap(configuration, TEST_CATALOG).catalogVersion();
			assertTrue(
				publishedVersion >= committedVersion,
				() -> "Expected a checkpoint at version " + committedVersion + " or later, but was " + publishedVersion
			);
		}
	}

	/**
	 * Reopens the catalog and verifies the relabel from a new read session.
	 */
	private static void assertRestartedCatalog(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull CatalogState state,
		@Nonnull Consumer<EvitaSessionContract> verify
	) {
		try (Evita evita = new Evita(configuration)) {
			evita.waitUntilFullyInitialized();
			assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow(), "Catalog state after restart");
			evita.queryCatalog(TEST_CATALOG, verify);
		}
	}

	/**
	 * Appends and syncs a single rename transaction after the engine that produced the checkpoint has closed.
	 */
	private static long appendRenameToWal(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntitySchemaContract renamedSchema,
		@Nonnull String newName
	) {
		return withOfflineCatalog(configuration, TEST_CATALOG, service -> {
			final long version = service.getLastCatalogVersion();
			assertEquals(version, service.getLastCatalogVersionInMutationStream(), "The fixture must be checkpointed");
			final long renameVersion = version + 1;
			final UUID transactionId = UUIDUtil.randomUUID();
			try (IsolatedWalPersistenceService log = service.createIsolatedWalPersistenceService(
				transactionId, catalogSchema, name -> renamedSchema.getName().equals(name) ? renamedSchema : null
			)) {
				log.write(version, new ModifyEntitySchemaNameMutation(renamedSchema.getName(), newName, false));
				service.appendWalAndDiscardDeferringSync(
					version,
					new TransactionMutation(
						transactionId, renameVersion, log.getMutationCount(), log.getMutationSizeInBytes(),
						OffsetDateTime.now()
					),
					log.getWalReference()
				);
			}
			service.syncWal();
			return renameVersion;
		});
	}
}
