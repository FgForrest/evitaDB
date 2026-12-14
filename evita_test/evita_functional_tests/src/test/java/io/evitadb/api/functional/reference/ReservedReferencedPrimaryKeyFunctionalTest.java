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

package io.evitadb.api.functional.reference;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaEditor.ReferenceSchemaBuilder;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.referenceContentAll;
import static io.evitadb.api.query.QueryConstraints.referenceContentWithAttributes;
import static io.evitadb.dataType.EvitaDataTypes.RESERVED_PRIMARY_KEY;
import static io.evitadb.test.EvitaTestSupport.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises zero-target writes through the public builder and mutation APIs with a real evitaDB instance.
 */
@DisplayName("Writing a reference to the reserved primary key")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(REFERENCE)
class ReservedReferencedPrimaryKeyFunctionalTest {

	/** The writable catalog shared by all cases. */
	private static final String DATA_SET = "reservedReferencedPrimaryKey";
	/** The writable catalog used to edit and remove a legacy zero-target reference. */
	private static final String LEGACY_DATA_SET = "legacyZeroTargetReference";
	/**
	 * The writable catalog kept in warm-up: with no transaction to roll a refused upsert back, a check made in a
	 * later session sees exactly what the refused upsert left behind.
	 */
	private static final String WARM_UP_DATA_SET = "reservedReferencedPrimaryKeyWarmUp";
	/** The entity type receiving the reference. */
	private static final String OWNER = "ReferenceOwner";
	/** The managed target entity type. */
	private static final String MANAGED_TARGET = "ManagedTarget";
	/** The external target type, which has no collection. */
	private static final String EXTERNAL_TARGET = "ExternalTarget";
	/** The reference used in the legacy cases. */
	private static final String LEGACY_REFERENCE = "legacyTarget";
	/** The editable attribute of the legacy reference. */
	private static final String LABEL = "label";
	/** The owner every refused upsert would create - the refusal stores nothing, so all cases can share it. */
	private static final int REFUSED_OWNER = 1;
	/** The legacy owner whose zero-target reference is edited and then removed. */
	private static final int CLEANED_UP_OWNER = 1;
	/** The legacy owner whose zero-target reference is set again through the builder. */
	private static final int RESET_OWNER = 2;
	/** The reference the warm-up owner already holds. */
	private static final String EXISTING_REFERENCE = "existingTarget";
	/** The non-zero target of the warm-up owner's existing reference. */
	private static final int EXISTING_TARGET_KEY = 7;
	/** The warm-up owner stored before any refused upsert. */
	private static final int EXISTING_OWNER = 1;
	/** A reference the warm-up schema does not define, so a successful upsert would add it to the schema. */
	private static final String UNDEFINED_REFERENCE = "undefinedTarget";
	/** The warm-up owner the refused upsert would create together with the undefined reference. */
	private static final int NEW_OWNER = 2;

	/**
	 * Combines each public write route with managed and external targets at all reference indexing levels.
	 *
	 * @return the write cases
	 */
	@Nonnull
	static Stream<Arguments> zeroTargetWrites() {
		return Stream.of(true, false)
			.flatMap(managed -> Arrays.stream(ReferenceIndexType.values())
				.flatMap(indexType -> Arrays.stream(WriteRoute.values())
					.map(route -> Arguments.of(managed, indexType, route))
				)
			);
	}

	/**
	 * Derives a distinct schema name for every target management and indexing combination.
	 *
	 * @param managed whether the reference target is managed
	 * @param indexType the configured indexing level
	 * @return the reference name
	 */
	@Nonnull
	private static String referenceName(boolean managed, @Nonnull ReferenceIndexType indexType) {
		final String prefix = managed ? "managed" : "external";
		return prefix + switch (indexType) {
			case NONE -> "Unindexed";
			case FOR_FILTERING -> "Filtering";
			case FOR_FILTERING_AND_PARTITIONING -> "Partitioned";
		};
	}

	/**
	 * Retrieves a legacy owner with all the reference data needed to edit it.
	 *
	 * @param session the active session
	 * @param primaryKey the primary key of the legacy owner
	 * @return the legacy owner
	 */
	@Nonnull
	private static SealedEntity getLegacyOwner(@Nonnull EvitaSessionContract session, int primaryKey) {
		return session.getEntity(OWNER, primaryKey, referenceContentWithAttributes(LEGACY_REFERENCE)).orElseThrow();
	}

	/**
	 * Inserts a legacy zero-target reference through the same internal entry point used for committed WAL
	 * mutations, which the session-path refusal does not apply to.
	 *
	 * @param evita the engine hosting the dataset
	 * @param session the dataset setup session
	 * @param primaryKey the primary key of the legacy owner
	 */
	private static void insertLegacyOwner(
		@Nonnull Evita evita,
		@Nonnull EvitaSessionContract session,
		int primaryKey
	) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(session.getCatalogName());
		catalog.applyMutation(
			evita,
			session.createNewEntity(OWNER, primaryKey)
				.setReference(LEGACY_REFERENCE, RESERVED_PRIMARY_KEY, ref -> ref.setAttribute(LABEL, "old"))
				.toMutation().orElseThrow()
		);
	}

	/**
	 * Defines one managed and one external reference at each indexing level.
	 *
	 * @param session the dataset setup session
	 */
	@DataSet(value = DATA_SET, readOnly = false, destroyAfterClass = true)
	void setUp(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(MANAGED_TARGET).updateVia(session);
		final EntitySchemaBuilder owner = session.defineEntitySchema(OWNER).withoutGeneratedPrimaryKey();
		for (ReferenceIndexType indexType : ReferenceIndexType.values()) {
			final Consumer<ReferenceSchemaBuilder> indexing = switch (indexType) {
				case NONE -> null;
				case FOR_FILTERING -> ReferenceSchemaBuilder::indexedForFiltering;
				case FOR_FILTERING_AND_PARTITIONING -> ReferenceSchemaBuilder::indexedForFilteringAndPartitioning;
			};
			owner.withReferenceToEntity(
				referenceName(true, indexType), MANAGED_TARGET, Cardinality.ZERO_OR_MORE, indexing
			).withReferenceTo(referenceName(false, indexType), EXTERNAL_TARGET, Cardinality.ZERO_OR_MORE, indexing);
		}
		owner.updateVia(session);
	}

	/**
	 * Seeds two owners with an indexed zero-target row each, one per legacy case, so neither case sees the other's
	 * edits.
	 *
	 * @param evita the engine hosting the dataset
	 * @param session the dataset setup session
	 */
	@DataSet(value = LEGACY_DATA_SET, readOnly = false, destroyAfterClass = true)
	void setUpLegacy(@Nonnull Evita evita, @Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(OWNER).withoutGeneratedPrimaryKey()
			.withReferenceTo(LEGACY_REFERENCE, EXTERNAL_TARGET, Cardinality.ZERO_OR_MORE, ref -> ref
				.indexedForFilteringAndPartitioning()
				.withAttribute(LABEL, String.class)
			)
			.updateVia(session);
		insertLegacyOwner(evita, session, CLEANED_UP_OWNER);
		insertLegacyOwner(evita, session, RESET_OWNER);
	}

	/**
	 * Defines an owner schema that evolves on the fly and stores one owner with a non-zero reference, in a catalog
	 * that stays in warm-up.
	 *
	 * @param session the dataset setup session
	 */
	@DataSet(
		value = WARM_UP_DATA_SET, readOnly = false, destroyAfterClass = true,
		expectedCatalogState = CatalogState.WARMING_UP
	)
	void setUpWarmUp(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(OWNER).withoutGeneratedPrimaryKey()
			.withReferenceTo(EXISTING_REFERENCE, EXTERNAL_TARGET, Cardinality.ZERO_OR_MORE)
			.updateVia(session);
		session.createNewEntity(OWNER, EXISTING_OWNER)
			.setReference(EXISTING_REFERENCE, EXISTING_TARGET_KEY)
			.upsertVia(session);
	}

	/**
	 * Checks that each write fails with a client error identifying the reference and the reserved primary key.
	 *
	 * @param managed whether the reference target is managed
	 * @param indexType the reference indexing level
	 * @param route the public write route
	 * @param evita the engine hosting the dataset
	 */
	@DisplayName("refuses creating the reference during an entity upsert")
	@UseDataSet(DATA_SET)
	@ParameterizedTest(name = "managed={0}, index={1}, route={2}")
	@MethodSource("zeroTargetWrites")
	void shouldRefuseZeroTargetWhenUpserting(
		boolean managed,
		@Nonnull ReferenceIndexType indexType,
		@Nonnull WriteRoute route,
		@Nonnull Evita evita
	) {
		final String reference = referenceName(managed, indexType);
		final String targetType = managed ? MANAGED_TARGET : EXTERNAL_TARGET;
		final InvalidMutationException exception = assertThrows(
			InvalidMutationException.class,
			() -> evita.updateCatalog(TEST_CATALOG, session -> {
				final ReferenceSchemaContract schema = session.getEntitySchemaOrThrowException(OWNER)
					.getReferenceOrThrowException(reference);
				assertEquals(managed, schema.isReferencedEntityTypeManaged());
				assertEquals(indexType, schema.getIndexType());
				return switch (route) {
					case NAME_ONLY -> session.createNewEntity(OWNER, REFUSED_OWNER)
						.setReference(reference, RESERVED_PRIMARY_KEY)
						.upsertVia(session);
					case EXPLICIT_TYPE -> session.createNewEntity(OWNER, REFUSED_OWNER)
						.setReference(reference, targetType, Cardinality.ZERO_OR_MORE, RESERVED_PRIMARY_KEY, null)
						.upsertVia(session);
					case MUTATION -> session.upsertEntity(new EntityUpsertMutation(
						OWNER, REFUSED_OWNER, EntityExistence.MUST_NOT_EXIST,
						new InsertReferenceMutation(new ReferenceKey(reference, RESERVED_PRIMARY_KEY))
					));
				};
			})
		);
		final String message = exception.getPublicMessage();
		assertTrue(message.contains("`" + reference + "`"), message);
		assertTrue(message.contains("`0`"), message);
		assertTrue(message.contains("no entity"), message);
		assertTrue(message.contains("non-zero primary key"), message);
	}

	/**
	 * Checks that the reserved key is refused as the entity's own primary key with a message naming the entity type.
	 *
	 * @param evita the engine hosting the dataset
	 */
	@Test
	@UseDataSet(DATA_SET)
	@DisplayName("refuses the reserved key as the primary key of the entity itself")
	void shouldRefuseReservedKeyWhenAssignedToEntity(@Nonnull Evita evita) {
		final InvalidMutationException exception = assertThrows(
			InvalidMutationException.class,
			() -> evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(OWNER, RESERVED_PRIMARY_KEY).upsertVia(session);
			})
		);

		final String message = exception.getPublicMessage();
		assertTrue(message.contains("`" + OWNER + "`"), message);
		assertTrue(message.contains("non-zero primary key"), message);
	}

	/**
	 * Checks that both a builder and a raw mutation adding a zero-target reference to a stored owner are refused,
	 * and that the owner keeps exactly its earlier reference - including when the raw mutation inserts a valid
	 * reference ahead of the zero-target one.
	 *
	 * @param evita the engine hosting the warm-up dataset
	 */
	@Test
	@UseDataSet(WARM_UP_DATA_SET)
	@DisplayName("refuses adding the reference to a stored owner and leaves the owner unchanged")
	void shouldLeaveOwnerUnchangedWhenZeroTargetIsAddedToIt(@Nonnull Evita evita) {
		assertThrows(
			InvalidMutationException.class,
			() -> evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntity(OWNER, EXISTING_OWNER, referenceContentAll()).orElseThrow()
					.openForWrite()
					.setReference(EXISTING_REFERENCE, RESERVED_PRIMARY_KEY)
					.upsertVia(session);
			})
		);
		assertThrows(
			InvalidMutationException.class,
			() -> evita.updateCatalog(TEST_CATALOG, session -> {
				session.upsertEntity(new EntityUpsertMutation(
					OWNER, EXISTING_OWNER, EntityExistence.MUST_EXIST,
					new InsertReferenceMutation(new ReferenceKey(EXISTING_REFERENCE, EXISTING_TARGET_KEY + 1)),
					new InsertReferenceMutation(new ReferenceKey(EXISTING_REFERENCE, RESERVED_PRIMARY_KEY))
				));
			})
		);

		evita.queryCatalog(TEST_CATALOG, session -> {
			assertEquals(CatalogState.WARMING_UP, session.getCatalogState());
			final SealedEntity owner = session.getEntity(OWNER, EXISTING_OWNER, referenceContentAll()).orElseThrow();
			assertEquals(
				List.of(EXISTING_TARGET_KEY),
				owner.getReferences().stream().map(ReferenceContract::getReferencedPrimaryKey).toList()
			);
		});
	}

	/**
	 * Checks that a refused upsert of a new owner with an undefined reference stores neither the owner nor the
	 * reference schema, while the same upsert with a non-zero target adds both - so only the refusal kept the
	 * schema from evolving.
	 *
	 * @param evita the engine hosting the warm-up dataset
	 */
	@Test
	@UseDataSet(WARM_UP_DATA_SET)
	@DisplayName("refuses the reference before the schema evolves to define it")
	void shouldNotEvolveSchemaWhenZeroTargetIsRefused(@Nonnull Evita evita) {
		assertThrows(
			InvalidMutationException.class,
			() -> evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(OWNER, NEW_OWNER)
					.setReference(
						UNDEFINED_REFERENCE, EXTERNAL_TARGET, Cardinality.ZERO_OR_MORE, RESERVED_PRIMARY_KEY, null
					)
					.upsertVia(session);
			})
		);

		evita.queryCatalog(TEST_CATALOG, session -> {
			assertEquals(CatalogState.WARMING_UP, session.getCatalogState());
			assertTrue(session.getEntitySchemaOrThrowException(OWNER).getReference(UNDEFINED_REFERENCE).isEmpty());
			assertTrue(session.getEntity(OWNER, NEW_OWNER).isEmpty());
		});

		evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(OWNER, NEW_OWNER)
				.setReference(UNDEFINED_REFERENCE, EXTERNAL_TARGET, Cardinality.ZERO_OR_MORE, EXISTING_TARGET_KEY, null)
				.upsertVia(session);
		});
		evita.queryCatalog(TEST_CATALOG, session -> {
			assertTrue(session.getEntitySchemaOrThrowException(OWNER).getReference(UNDEFINED_REFERENCE).isPresent());
			assertTrue(session.getEntity(OWNER, NEW_OWNER).isPresent());
		});
	}

	/**
	 * Verifies that the stored row loads and that separate public writes can edit its attribute and then remove it.
	 *
	 * @param evita the engine hosting the legacy dataset
	 */
	@Test
	@UseDataSet(LEGACY_DATA_SET)
	@DisplayName("loads and cleans up an existing zero-target reference")
	void shouldUpdateAndRemoveZeroTargetWhenItAlreadyExists(@Nonnull Evita evita) {
		evita.deactivateCatalog(TEST_CATALOG);
		evita.activateCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = getLegacyOwner(session, CLEANED_UP_OWNER);
			assertEquals("old", owner.getReference(LEGACY_REFERENCE, RESERVED_PRIMARY_KEY).orElseThrow()
				.getAttribute(LABEL, String.class));
			owner.openForWrite()
				.updateReference(LEGACY_REFERENCE, RESERVED_PRIMARY_KEY, ref -> ref.setAttribute(LABEL, "updated"))
				.upsertVia(session);
		});
		evita.updateCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = getLegacyOwner(session, CLEANED_UP_OWNER);
			assertEquals("updated", owner.getReference(LEGACY_REFERENCE, RESERVED_PRIMARY_KEY).orElseThrow()
				.getAttribute(LABEL, String.class));
			owner.openForWrite().removeReference(LEGACY_REFERENCE, RESERVED_PRIMARY_KEY).upsertVia(session);
		});
		evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = getLegacyOwner(session, CLEANED_UP_OWNER);
			assertTrue(owner.getReference(LEGACY_REFERENCE, RESERVED_PRIMARY_KEY).isEmpty());
		});
	}

	/**
	 * Verifies that setting an existing zero-target reference again through the builder is an edit of the stored
	 * row rather than a new reference, so the refusal does not apply and the new attribute value is kept.
	 *
	 * @param evita the engine hosting the legacy dataset
	 */
	@Test
	@UseDataSet(LEGACY_DATA_SET)
	@DisplayName("edits an existing zero-target reference set again through the builder")
	void shouldEditZeroTargetWhenBuilderSetsItAgain(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			getLegacyOwner(session, RESET_OWNER).openForWrite()
				.setReference(LEGACY_REFERENCE, RESERVED_PRIMARY_KEY, ref -> ref.setAttribute(LABEL, "reset"))
				.upsertVia(session);
		});

		evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = getLegacyOwner(session, RESET_OWNER);
			assertEquals("reset", owner.getReference(LEGACY_REFERENCE, RESERVED_PRIMARY_KEY).orElseThrow()
				.getAttribute(LABEL, String.class));
		});
	}

	/** Public API forms that can submit an insert reference mutation. */
	private enum WriteRoute {
		/** A builder using an already defined reference schema. */
		NAME_ONLY,
		/** A builder that also supplies the target type and cardinality. */
		EXPLICIT_TYPE,
		/** An upsert submitted directly as an entity mutation. */
		MUTATION
	}
}
