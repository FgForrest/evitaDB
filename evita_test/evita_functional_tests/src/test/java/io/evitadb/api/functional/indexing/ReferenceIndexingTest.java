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

package io.evitadb.api.functional.indexing;

import io.evitadb.api.CatalogContract;
import io.evitadb.api.EntityCollectionContract;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.exception.ConflictingCatalogMutationException;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException;
import io.evitadb.api.exception.ReferenceCardinalityViolatedException;
import io.evitadb.api.exception.UniqueValueViolationException;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceEditMode;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.mutation.conflict.CatalogConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictGenerationContext;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.conflict.ReferenceCardinalityConflictKey;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaEditor;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;
import io.evitadb.core.transaction.stage.mutation.ServerEntityUpsertMutation;
import io.evitadb.externalApi.grpc.requestResponse.data.EntityConverter;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.facet.FacetGroupIndex;
import io.evitadb.index.facet.FacetIdIndex;
import io.evitadb.index.facet.FacetReferenceIndex;
import io.evitadb.index.mutation.ConsistencyCheckingLocalMutationExecutor.ImplicitMutationBehavior;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.EvitaTestSupport.TestPaths;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;

import static io.evitadb.api.functional.indexing.IndexingTestSupport.*;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.store.catalog.OfflineCatalogImages.withOfflineCatalog;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;

/**
 * Tests for reference indexing operations in evitaDB, verifying cardinality validation,
 * data propagation to reduced indexes, non-indexed references, and hierarchy operations.
 *
 * @author Jan Novotny (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@DisplayName("Reference indexing operations")
@Tag(CONTRACT)
@Tag(INDEXING)
@Tag(REFERENCE)
class ReferenceIndexingTest implements EvitaTestSupport, IndexingTestSupport {

	private TestPaths paths;
	private Evita evita;

	private static int countProductsWithPriceListCurrencyCombination(
		@Nonnull EvitaSessionContract session, @Nonnull String priceList, @Nonnull Currency currency
	) {
		return session.query(
				query(
					collection(Entities.PRODUCT),
					filterBy(
						and(
							priceInPriceLists(priceList),
							priceInCurrency(currency)
						)
					)
				),
				EntityReferenceContract.class
			)
			.getTotalRecordCount();
	}

	private static int[] getAllCategories(@Nonnull EvitaSessionContract session) {
		return session.query(
				query(
					collection(Entities.CATEGORY)
				),
				EntityReferenceContract.class
			)
			.getRecordData()
			.stream()
			.mapToInt(EntityReferenceContract::getPrimaryKey)
			.toArray();
	}

	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("ReferenceIndexingTest");
		this.evita = new Evita(
			getEvitaConfiguration()
		);
		this.evita.defineCatalog(TEST_CATALOG);
	}

	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	@Nonnull
	private EvitaConfiguration getEvitaConfiguration() {
		return newTestEvitaConfigurationBuilder(this.paths)
			.server(
				ServerOptions.builder()
					.closeSessionsAfterSecondsOfInactivity(-1)
					.build()
			)
			.build();
	}

	/**
	 * Exercises the server's cardinality checks after all local mutations have been applied.
	 */
	@Nested
	@DisplayName("Server reference cardinality validation")
	class ServerReferenceCardinalityTest {
		private static final String PARAMETERS = "parameters";
		private static final String PARAMETER = "parameter";
		private static final String PRIORITY = "priority";
		private static final String PRODUCTS = "products";

		/**
		 * Refuses excess targets and duplicate rows, even when the schema can evolve.
		 *
		 * @param existing whether the first reference is already stored
		 * @param duplicate whether both rows point to the same target
		 */
		@ParameterizedTest(name = "existing entity: {0}, duplicate target: {1}")
		@CsvSource({"false, false", "true, false", "false, true", "true, true"})
		@DisplayName("Refuses a raw insert that exceeds the unchanged schema")
		void shouldRefuseRawReferenceInsertWhenCardinalityIsViolated(boolean existing, boolean duplicate) {
			final Cardinality cardinality = duplicate ? Cardinality.ZERO_OR_MORE : Cardinality.ZERO_OR_ONE;
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, cardinality, false);
				if (existing) {
					session.createNewEntity(Entities.PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);
				}

				final InsertReferenceMutation extra = new InsertReferenceMutation(
					new ReferenceKey(PARAMETERS, duplicate ? 1 : 2, -2)
				);
				final EntityUpsertMutation mutation = existing ?
					new EntityUpsertMutation(Entities.PRODUCT, 1, EntityExistence.MUST_EXIST, extra) :
					new EntityUpsertMutation(
						Entities.PRODUCT, 1, EntityExistence.MUST_NOT_EXIST,
						new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 1, -1)), extra
					);
				final ReferenceCardinalityViolatedException exception = assertThrows(
					ReferenceCardinalityViolatedException.class, () -> session.upsertEntity(mutation)
				);
				assertTrue(exception.getMessage().contains(PARAMETERS));
				assertEquals(
					existing ? List.of(1) : List.of(),
					session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent())
						.map(this::referencedIds).orElseGet(List::of)
				);
				assertEquals(cardinality, parameterCardinality(session));
			});
		}

		/** A removal and insertion in the same mutation can replace the only reference. */
		@Test
		@DisplayName("Accepts replacing a single reference in one raw upsert")
		void shouldAcceptReplacingOnlyReferenceWhenRemovalAndInsertShareAnUpsert() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, true);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);
				final ReferenceKey storedKey = product(session, 1).getReference(PARAMETERS, 1)
					.orElseThrow().getReferenceKey();

				session.upsertEntity(new EntityUpsertMutation(
					Entities.PRODUCT, 1, EntityExistence.MUST_EXIST,
					new RemoveReferenceMutation(storedKey),
					new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 2, -1))
				));
				assertEquals(List.of(2), referencedIds(product(session, 1)));
			});
		}

		/** An entity with more stored references than allowed stays editable through unrelated mutations. */
		@Test
		@DisplayName("Accepts an attribute update on an entity with too many stored references")
		void shouldAcceptAttributeUpdateWhenExistingReferencesAreUntouched() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, true);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);
				applyWithoutVerification(session, new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 2, -1)));

				product(session, 1).openForWrite().setAttribute(PRIORITY, 10L).upsertVia(session);

				final SealedEntity updated = product(session, 1);
				assertEquals(10L, updated.<Long>getAttribute(PRIORITY));
				assertEquals(List.of(1, 2), referencedIds(updated));
			});
		}

		/** An edit can be prepared on a strict builder before the excess row is removed. */
		@Test
		@DisplayName("Builds a reference edit before repairing an overfull reference")
		void shouldBuildReferenceEditWhenStoredRowsExceedLimit() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, true);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);
				applyWithoutVerification(session, new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 2, -1)));

				final EntityBuilder builder = product(session, 1).openForWrite()
					.updateReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L));
				assertTrue(builder.toMutation().isPresent());
				builder.removeReference(PARAMETERS, 2).upsertVia(session);
				final SealedEntity updated = product(session, 1);
				assertEquals(List.of(1), referencedIds(updated));
				assertEquals(10L, updated.getReference(PARAMETERS, 1).orElseThrow().<Long>getAttribute(PRIORITY));
			});
		}

		/** An explicit cardinality in a raw mutation can widen the schema. */
		@Test
		@DisplayName("Accepts a raw insert that widens the schema")
		void shouldAcceptRawReferenceInsertWhenMutationWidensCardinality() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, false);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);

				session.upsertEntity(new EntityUpsertMutation(
					Entities.PRODUCT, 1, EntityExistence.MUST_EXIST,
					new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 2, -1), Cardinality.ZERO_OR_MORE, null)
				));
				assertEquals(List.of(1, 2), referencedIds(product(session, 1)));
				assertEquals(Cardinality.ZERO_OR_MORE, session.getEntitySchemaOrThrowException(Entities.PRODUCT)
					.getReferenceOrThrowException(PARAMETERS).getCardinality());
			});
		}

		/**
		 * Exercises both orderings of a raw widening against the schema seen by the server.
		 *
		 * @param live whether writes use a live catalog
		 * @param duplicate whether both rows address one target
		 * @param widerFirst whether the first insert carries the wider cardinality
		 */
		@ParameterizedTest(name = "live: {0}, duplicate target: {1}, wider first: {2}")
		@CsvSource({
			"false, false, false", "false, false, true", "false, true, false", "false, true, true",
			"true, false, false", "true, false, true", "true, true, false", "true, true, true"
		})
		@DisplayName("Honours a raw widening on either insert")
		void shouldHonorRawWideningInEitherInsertOrder(boolean live, boolean duplicate, boolean widerFirst) {
			final Cardinality declared = duplicate ? Cardinality.ZERO_OR_MORE : Cardinality.ZERO_OR_ONE;
			final Cardinality widened = duplicate ? Cardinality.ZERO_OR_MORE_WITH_DUPLICATES : Cardinality.ZERO_OR_MORE;
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, declared, false);
				if (live) {
					session.goLiveAndClose();
				}
			});
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final ReferenceKey first = new ReferenceKey(PARAMETERS, 1, -1);
				final ReferenceKey second = new ReferenceKey(PARAMETERS, duplicate ? 1 : 2, -2);
				session.upsertEntity(new EntityUpsertMutation(
					Entities.PRODUCT, 1, EntityExistence.MUST_NOT_EXIST,
					new InsertReferenceMutation(first, widerFirst ? widened : null, null),
					new InsertReferenceMutation(second, widerFirst ? declared : widened, null),
					new ReferenceAttributeMutation(first, new UpsertAttributeMutation(PRIORITY, 10L)),
					new ReferenceAttributeMutation(second, new UpsertAttributeMutation(PRIORITY, 20L))
				));
				assertEquals(duplicate ? List.of(1, 1) : List.of(1, 2), referencedIds(product(session, 1)));
				assertEquals(widened, parameterCardinality(session));
			});
		}

		/**
		 * All inserts are widened from the final row count, including earlier inserts to other targets.
		 *
		 * @param duplicate whether the new rows share a single target
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Widens every insert based on all new rows of the reference")
		void shouldWidenEveryInsertWhenExistingEntityGetsMultipleRows(boolean duplicate) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, false);
				session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
				final EntityBuilder builder = product(session, 1).openForWrite()
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L))
					.setReference(PARAMETERS, 2, ref -> ref.setAttribute(PRIORITY, 20L));
				if (duplicate) {
					builder.setOrUpdateReference(
						PARAMETERS, 1, ref -> false, ref -> ref.setAttribute(PRIORITY, 30L)
					);
				}
				final Cardinality widened = duplicate ?
					Cardinality.ZERO_OR_MORE_WITH_DUPLICATES : Cardinality.ZERO_OR_MORE;
				assertEquals(duplicate ? List.of(widened, widened, widened) : List.of(widened, widened),
					insertCardinalities(builder));
				builder.upsertVia(session);
				assertEquals(duplicate ? List.of(1, 1, 2) : List.of(1, 2), referencedIds(product(session, 1)));
				assertEquals(widened, parameterCardinality(session));
			});
		}

		/**
		 * A staged second row does not require duplicates when it replaces the original row.
		 *
		 * @param existing whether the original row is stored
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps the schema when removing a temporary duplicate")
		void shouldKeepCardinalityWhenDuplicateIsTemporary(boolean existing) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_MORE, false);
				final EntityBuilder initial = session.createNewEntity(Entities.PRODUCT, 1)
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L));
				if (existing) {
					initial.upsertVia(session);
				}
				final EntityBuilder builder = existing ? product(session, 1).openForWrite() : initial;
				final ReferenceKey original = builder.getReference(PARAMETERS, 1).orElseThrow().getReferenceKey();
				builder.setOrUpdateReference(PARAMETERS, 1, ref -> false, ref -> ref.setAttribute(PRIORITY, 20L))
					.removeReference(original);
				assertEquals(List.of(Cardinality.ZERO_OR_MORE), insertCardinalities(builder));
				builder.upsertVia(session);
				final ReferenceContract retained = product(session, 1).getReference(PARAMETERS, 1).orElseThrow();
				assertEquals(20L, retained.<Long>getAttribute(PRIORITY));
				assertEquals(Cardinality.ZERO_OR_MORE, parameterCardinality(session));
			});
		}

		/** Reinstating a stored row contributes to the final count even when it emits no insert itself. */
		@Test
		@DisplayName("Widens the insert when the removed original row is reinstated")
		void shouldWidenInsertWhenRemovedRowIsReinstated() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, false);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);
				final EntityBuilder builder = product(session, 1).openForWrite()
					.removeReference(PARAMETERS, 1).setReference(PARAMETERS, 2).setReference(PARAMETERS, 1);
				assertEquals(List.of(Cardinality.ZERO_OR_MORE), insertCardinalities(builder));
				builder.upsertVia(session);
				assertEquals(List.of(1, 2), referencedIds(product(session, 1)));
				assertEquals(Cardinality.ZERO_OR_MORE, parameterCardinality(session));
			});
		}

		/**
		 * A caller may explicitly relax more than the current rows require.
		 *
		 * @param existing whether the owner already exists
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps explicit widening for a single row")
		void shouldKeepWiderCardinalityWhenRawInsertRequestsIt(boolean existing) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, false);
				final EntityBuilder initial = session.createNewEntity(Entities.PRODUCT, 1);
				if (existing) {
					initial.upsertVia(session);
				}
				final EntityBuilder builder = existing ? product(session, 1).openForWrite() : initial;
				final Cardinality wider = Cardinality.ZERO_OR_MORE_WITH_DUPLICATES;
				builder.mutateReference(new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 1, -1), wider, null));
				assertEquals(List.of(wider), insertCardinalities(builder));
				builder.upsertVia(session);
				assertEquals(List.of(1), referencedIds(product(session, 1)));
				assertEquals(wider, parameterCardinality(session));
			});
		}

		/**
		 * Removes the original row after an edit, before inserting its replacement.
		 *
		 * @param reflected whether the owner is the reflected side
		 * @param edit how the old row is edited before removal, or null for a direct replacement
		 */
		@ParameterizedTest(name = "reflected: {0}, edit: {1}")
		@CsvSource({"false, UPDATE_ONLY", "false, RESET", "true, UPDATE_ONLY", "true, RESET", "false,"})
		@DisplayName("Accepts replacing the only reference with or without a preceding edit")
		void shouldAcceptReplacementWhenOldReferenceIsRemoved(boolean reflected, ReferenceEditMode edit) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final String owner = reflected ? Entities.BRAND : Entities.PRODUCT;
				final String name = reflected ? PRODUCTS : PARAMETERS;
				if (reflected) {
					defineBrands(session, false);
					session.createNewEntity(Entities.PRODUCT, 1).setReference(Entities.BRAND, 1).upsertVia(session);
					session.createNewEntity(Entities.PRODUCT, 2).upsertVia(session);
				} else {
					defineParameters(session, Cardinality.ZERO_OR_ONE, true);
					session.createNewEntity(Entities.PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);
				}
				final EntityBuilder builder = session.getEntity(owner, 1, entityFetchAllContent())
					.orElseThrow().openForWrite();
				if (edit == ReferenceEditMode.RESET) {
					builder.setReference(name, 1);
				} else if (edit == ReferenceEditMode.UPDATE_ONLY) {
					builder.updateReference(name, 1, ref -> {});
				}
				builder.removeReference(name, 1).setReference(name, 2).upsertVia(session);
				assertEquals(List.of(2), session.getEntity(owner, 1, entityFetchAllContent()).orElseThrow()
					.getReferences(name).stream().map(ReferenceContract::getReferencedPrimaryKey).toList());
			});
		}

		/**
		 * A raw removal can identify the only stored row by its business key.
		 *
		 * @param strict whether schema evolution is disabled
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps the limit when a raw removal and a setter replace the only row")
		void shouldKeepCardinalityWhenRawRemovalUsesBusinessKey(boolean strict) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, strict);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);
				final EntityBuilder builder = product(session, 1).openForWrite()
					.mutateReference(new RemoveReferenceMutation(PARAMETERS, 1))
					.setReference(PARAMETERS, 2);
				assertEquals(List.of(Cardinality.ZERO_OR_ONE), insertCardinalities(builder));
				builder.upsertVia(session);
				assertEquals(List.of(2), referencedIds(product(session, 1)));
				assertEquals(Cardinality.ZERO_OR_ONE, parameterCardinality(session));
			});
		}

		/**
		 * Reads each duplicate on its own page and another target on the following page.
		 *
		 * @param duplicatesAllowed whether both rows are permitted by the schema
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Keeps exactly the rows on each page in the named, keyed, and gRPC views")
		void shouldKeepVisibleRowsWhenReferencePageSplitsDuplicates(boolean duplicatesAllowed) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				seedPagedReferences(session, duplicatesAllowed);
				final Set<Long> duplicatePriorities = new HashSet<>();
				for (int pageNumber = 1; pageNumber <= 3; pageNumber++) {
					final SealedEntity page = session.getEntity(
						Entities.PRODUCT, 1, referenceContentWithAttributes(PARAMETERS, page(pageNumber, 1))
					).orElseThrow();
					final List<ReferenceContract> chunk = page.getReferenceChunk(PARAMETERS).getData();
					assertEquals(1, chunk.size());
					assertEquals(pageNumber == 3 ? 2 : 1, chunk.getFirst().getReferencedPrimaryKey());
					if (pageNumber == 1) {
						assertEquals(1, EntityConverter.toGrpcSealedEntity(page).getReferencesCount());
					}
					assertEquals(chunk, List.copyOf(page.getReferences()));
					assertEquals(pageNumber < 3 ? chunk : List.of(), page.getReferences(PARAMETERS, 1));
					if (pageNumber < 3) {
						duplicatePriorities.add(chunk.getFirst().getAttribute(PRIORITY));
					}
				}
				assertEquals(Set.of(10L, 20L), duplicatePriorities);
			});
		}

		/**
		 * Fetches a related body after reading the reference rows without it.
		 *
		 * @param group whether to fetch the group body instead of the target body
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Enriches both duplicate rows with the same target or group body")
		void shouldEnrichBothRowsWhenTheyShareTargetOrGroup(boolean group) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				seedPagedReferences(session, true);
				final SealedEntity plain = session.getEntity(
					Entities.PRODUCT, 1, referenceContent(PARAMETERS)
				).orElseThrow();
				final SealedEntity enriched = session.enrichEntity(
					plain, group ? referenceContent(PARAMETERS, entityGroupFetchAll()) :
						referenceContent(PARAMETERS, entityFetchAll())
				);
				final List<ReferenceContract> rows = enriched.getReferences(PARAMETERS, 1);
				assertEquals(2, rows.size());
				for (final ReferenceContract row : rows) {
					assertEquals(group ? 3 : 1, (group ? row.getGroupEntity() : row.getReferencedEntity())
						.orElseThrow().getPrimaryKey());
				}
			});
		}

		/**
		 * Creates two rows to target one and a row to target two.
		 *
		 * @param session writer session
		 * @param duplicatesAllowed whether the schema permits both rows to target one
		 */
		private void seedPagedReferences(@Nonnull EvitaSessionContract session, boolean duplicatesAllowed) {
			defineParameters(
				session, duplicatesAllowed ? Cardinality.ZERO_OR_MORE_WITH_DUPLICATES : Cardinality.ZERO_OR_MORE, false
			);
			final EntityBuilder builder = session.createNewEntity(Entities.PRODUCT, 1)
				.setOrUpdateReference(
					PARAMETERS, 1, ref -> false, ref -> ref.setGroup(3).setAttribute(PRIORITY, 10L)
				)
				.setOrUpdateReference(PARAMETERS, 2, ref -> false, ref -> ref.setAttribute(PRIORITY, 30L));
			if (duplicatesAllowed) {
				builder.setOrUpdateReference(
					PARAMETERS, 1, ref -> false, ref -> ref.setGroup(3).setAttribute(PRIORITY, 20L)
				).upsertVia(session);
			} else {
				builder.upsertVia(session);
				final ReferenceKey duplicate = new ReferenceKey(PARAMETERS, 1, -1);
				applyWithoutVerification(
					session, new InsertReferenceMutation(duplicate),
					new SetReferenceGroupMutation(duplicate, PARAMETER, 3),
					new ReferenceAttributeMutation(duplicate, new UpsertAttributeMutation(PRIORITY, 20L))
				);
			}
		}

		/**
		 * Reads the currently declared cardinality of the parameters reference.
		 *
		 * @param session the active session
		 * @return the reference cardinality
		 */
		@Nonnull
		private Cardinality parameterCardinality(@Nonnull EvitaSessionContract session) {
			return session.getEntitySchemaOrThrowException(Entities.PRODUCT)
				.getReferenceOrThrowException(PARAMETERS).getCardinality();
		}

		/**
		 * Extracts cardinalities from the actual inserts that the builder hands over.
		 *
		 * @param builder the owner builder
		 * @return cardinality of each emitted insert
		 */
		@Nonnull
		private List<Cardinality> insertCardinalities(@Nonnull EntityBuilder builder) {
			return builder.toMutation().orElseThrow().getLocalMutations().stream()
				.filter(InsertReferenceMutation.class::isInstance)
				.map(InsertReferenceMutation.class::cast)
				.map(InsertReferenceMutation::getReferenceCardinality)
				.toList();
		}

		/**
		 * Widening is recorded and applied before validation for each combination of builder and catalog state.
		 *
		 * @param live whether the catalog has gone live
		 * @param existing whether the first reference is already stored
		 * @param duplicate whether the new row shares the target of the first row
		 */
		@ParameterizedTest(name = "live: {0}, existing entity: {1}, duplicate target: {2}")
		@CsvSource({
			"false, false, false", "false, true, false", "false, false, true", "false, true, true",
			"true, false, false", "true, true, false", "true, false, true", "true, true, true"
		})
		@DisplayName("Accepts widening requested by either builder")
		void shouldAcceptBuilderReferenceInsertWhenBuilderWidensCardinality(
			boolean live, boolean existing, boolean duplicate
		) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, false);
				if (existing) {
					session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L))
						.upsertVia(session);
				}
				if (live) {
					session.goLiveAndClose();
				}
			});
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder builder = existing ?
					product(session, 1).openForWrite() :
					session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L));
				if (duplicate) {
					builder.setOrUpdateReference(
						PARAMETERS, 1, ref -> false, ref -> ref.setAttribute(PRIORITY, 20L)
					);
				} else {
					builder.setReference(PARAMETERS, 2);
				}
				builder.upsertVia(session);
			});
			ReferenceIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				assertEquals(duplicate ? List.of(1, 1) : List.of(1, 2), referencedIds(product(session, 1)));
				final Cardinality expected = duplicate ?
					Cardinality.ZERO_OR_MORE_WITH_DUPLICATES : Cardinality.ZERO_OR_MORE;
				assertEquals(expected, session.getEntitySchemaOrThrowException(Entities.PRODUCT)
					.getReferenceOrThrowException(PARAMETERS).getCardinality());
				return null;
			});
		}

		/** Even when the entity body can carry stored duplicates, strict builders reject new duplicates. */
		@Test
		@DisplayName("Both builders reject duplicate inserts under a strict schema")
		void shouldRefuseDuplicateInsertsWhenBuildersUseStrictSchema() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_MORE, true);
				session.createNewEntity(Entities.PRODUCT, 1)
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L))
					.upsertVia(session);
				final EntityBuilder initial = session.createNewEntity(Entities.PRODUCT, 2)
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L));
				final EntityBuilder existing = product(session, 1).openForWrite();

				for (final EntityBuilder builder : List.of(initial, existing)) {
					assertThrows(InvalidMutationException.class, () -> builder
						.setOrUpdateReference(PARAMETERS, 1, ref -> false, ref -> ref.setAttribute(PRIORITY, 20L))
						.toMutation());
				}
			});
		}

		/** A raw row queued through a strict builder is checked when the builder emits the upsert. */
		@Test
		@DisplayName("Refuses a raw duplicate when the builder emits the upsert")
		void shouldRefuseDuplicateWhenStrictBuilderEmitsRawInsert() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_MORE, true);
				session.createNewEntity(Entities.PRODUCT, 1)
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L)).upsertVia(session);

				final EntityBuilder existing = product(session, 1).openForWrite()
					.mutateReference(new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 1, -1)));
				assertThrows(ReferenceCardinalityViolatedException.class, existing::toMutation);
			});
		}

		/**
		 * A filtered fetch gives the builder an incomplete view of the stored relations.
		 *
		 * @param duplicate whether the attempted insert repeats the hidden target
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Refuses an insert that conflicts with a hidden reference")
		void shouldRefuseInsertWhenFilteredFetchHidesConflictingReference(boolean duplicate) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, duplicate ? Cardinality.ZERO_OR_MORE : Cardinality.ZERO_OR_ONE, true);
				seedProducts(session, duplicate);

				final EntityBuilder builder = session.getEntity(
					Entities.PRODUCT, 1, referenceContent(PARAMETERS, filterBy(entityPrimaryKeyInSet(2)))
				).orElseThrow().openForWrite();
				builder.setReference(PARAMETERS, duplicate ? 1 : 3, ref -> ref.setAttribute(PRIORITY, 99L));
				assertThrows(ReferenceCardinalityViolatedException.class, () -> builder.upsertVia(session));

				assertEquals(duplicate ? List.of(1, 2) : List.of(1), referencedIds(product(session, 1)));
				assertEquals(
					List.of(1, 2), findProducts(session, userFilter(facetHaving(PARAMETERS, entityPrimaryKeyInSet(1))))
				);
				assertEquals(
					List.of(1, 2), findProducts(session, referenceHaving(PARAMETERS, entityPrimaryKeyInSet(1)))
				);
				assertTrue(session.deleteEntity(Entities.PRODUCT, 1));
			});
		}

		/**
		 * Stored duplicates that would be refused on insert can still be read, repaired, and deleted.
		 *
		 * @param strict whether cardinality evolution is disabled
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Reads, repairs, and deletes an entity with stored duplicates")
		void shouldReadRepairAndDeleteEntityWhenStoredReferencesViolateDuplicatePolicy(boolean strict) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_MORE, strict);
				seedProducts(session, true);
				plantDuplicate(session);

				assertEquals(
					2, session.queryListOfSealedEntities(
						query(collection(Entities.PRODUCT), require(entityFetch(referenceContentAll())))
					).size()
				);
				final SealedEntity damaged = product(session, 1);
				assertEquals(List.of(1, 1, 2), referencedIds(damaged));
				assertEquals(3, damaged.getReferences().size());
				assertEquals(2, damaged.getReferences(PARAMETERS, 1).size());
				damaged.openForWrite()
					.removeReferences(PARAMETERS, ref -> Long.valueOf(99L).equals(ref.getAttribute(PRIORITY)))
					.upsertVia(session);
				assertEquals(List.of(1, 2), referencedIds(product(session, 1)));
				assertTrue(session.deleteEntity(Entities.PRODUCT, 1));
			});
		}

		/**
		 * Verifies that an instance can retain stored duplicates, while a new duplicate still fails.
		 *
		 * @param storedDuplicate whether to plant a duplicate before editing the entity
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Builds an instance with stored duplicates and refuses a new duplicate")
		void shouldBuildInstanceWhenStoredDuplicatesAreUntouched(boolean storedDuplicate) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_MORE, true);
				seedProducts(session, true);
				if (storedDuplicate) {
					plantDuplicate(session);
					final SealedEntity instance = product(session, 1).openForWrite()
						.updateReference(PARAMETERS, 2, ref -> ref.setAttribute(PRIORITY, 9L))
						.toInstance();
					assertEquals(List.of(1, 1, 2), referencedIds(instance));
					assertEquals(9L, instance.getReference(PARAMETERS, 2).orElseThrow().<Long>getAttribute(PRIORITY));
				} else {
					final EntityBuilder builder = product(session, 1).openForWrite()
						.mutateReference(new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 1, -1)));
					assertThrows(ReferenceAllowsDuplicatesException.class, builder::toInstance);
				}
			});
		}

		/**
		 * Reads the replacement row on both sides and through the reflected side's builder.
		 *
		 * @param strict whether schema evolution is disabled
		 * @param live whether writes use a live catalog
		 */
		@ParameterizedTest(name = "strict: {0}, live: {1}")
		@CsvSource({"false, false", "true, false", "false, true", "true, true"})
		@DisplayName("Reads the single live row when a reference is replaced in one upsert")
		void shouldReturnSingleReferenceWhenRowIsReplacedInOneUpsert(boolean strict, boolean live) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineBrandsWithInheritedPriority(session, Cardinality.ZERO_OR_MORE, null);
				if (strict) {
					session.defineEntitySchema(Entities.BRAND).verifySchemaStrictly().updateVia(session);
					session.defineEntitySchema(Entities.PRODUCT).verifySchemaStrictly().updateVia(session);
				}
				session.createNewEntity(Entities.PRODUCT, 1)
					.setReference(Entities.BRAND, 1, ref -> ref.setAttribute(PRIORITY, 1L)).upsertVia(session);
				if (live) {
					session.goLiveAndClose();
				}
			});
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final ReferenceKey original = product(session, 1).getReference(Entities.BRAND, 1)
					.orElseThrow().getReferenceKey();
				final SealedEntity updated = session.upsertAndFetchEntity(
					new EntityUpsertMutation(
						Entities.PRODUCT, 1, EntityExistence.MUST_EXIST, new RemoveReferenceMutation(original),
						new InsertReferenceMutation(new ReferenceKey(Entities.BRAND, 1, -1))
					),
					entityFetchAllContent()
				);
				final ReferenceKey replacement = updated.getReference(Entities.BRAND, 1)
					.orElseThrow().getReferenceKey();
				assertNotEquals(original.internalPrimaryKey(), replacement.internalPrimaryKey());
				assertEquals(1, updated.getReferences(Entities.BRAND).size());

				final SealedEntity brand = session.getEntity(Entities.BRAND, 1, entityFetchAllContent())
					.orElseThrow();
				assertTrue(brand.getReference(PRODUCTS, 1).orElseThrow().exists());
				assertEquals(1, brand.getReferences(PRODUCTS).size());
				final EntityBuilder builder = brand.openForWrite()
					.updateReference(PRODUCTS, 1, ref -> ref.setAttribute(PRIORITY, 7L));
				assertEquals(7L, builder.getReference(PRODUCTS, 1).orElseThrow().<Long>getAttribute(PRIORITY));
			});
		}

		/** A strict entity can also be deleted directly while its duplicate still exists. */
		@Test
		@DisplayName("Deletes a strict entity with an unrepaired duplicate")
		void shouldDeleteEntityWhenStoredDuplicateHasNotBeenRepaired() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_MORE, true);
				seedProducts(session, true);
				plantDuplicate(session);

				assertTrue(session.deleteEntity(Entities.PRODUCT, 1));
				assertTrue(session.getEntity(Entities.PRODUCT, 1).isEmpty());
			});
		}

		/**
		 * An inherited inverse cardinality permits several products to point to a brand. An explicit cap applies.
		 *
		 * @param inherited whether the reflected cardinality is inherited
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Enforces the cap only when the reflected cardinality is declared")
		void shouldAcceptSecondProductOnlyWhenReflectedCardinalityIsInherited(boolean inherited) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineBrands(session, inherited);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(Entities.BRAND, 1).upsertVia(session);
				final EntityBuilder second = session.createNewEntity(Entities.PRODUCT, 2)
					.setReference(Entities.BRAND, 1);
				if (inherited) {
					second.upsertVia(session);
				} else {
					final ReferenceCardinalityViolatedException exception = assertThrows(
						ReferenceCardinalityViolatedException.class, () -> second.upsertVia(session)
					);
					assertTrue(exception.getMessage().contains(PRODUCTS));
					assertTrue(session.getEntity(Entities.PRODUCT, 2).isEmpty());
				}
				assertEquals(inherited ? List.of(1, 2) : List.of(1), brandProductIds(session, 1));
			});
		}

		/**
		 * Checks the reflected upper limit and duplicate policy on both entity builders.
		 *
		 * @param existing  whether the brand and its first product reference are already stored
		 * @param strict    whether both schemas disallow evolution
		 * @param inherited whether the reflected cardinality is inherited
		 * @param duplicate whether the second reference repeats the first product
		 */
		@ParameterizedTest
		@CsvSource({
			"false, true,  true,  false", "true, true,  true,  false",
			"false, false, true,  false", "true, false, true,  false",
			"false, true,  false, false", "true, true,  false, false",
			"false, false, false, false", "true, false, false, false",
			"false, true,  true,  true",  "true, true,  true,  true",
			"false, false, true,  true",  "true, false, true,  true"
		})
		@DisplayName("Builders enforce reflected cardinality without evolving either schema")
		void shouldEnforceReflectedCardinalityWhenBuildingBrand(
			boolean existing, boolean strict, boolean inherited, boolean duplicate
		) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineBrandSchemas(session, inherited);
				if (strict) {
					session.defineEntitySchema(Entities.BRAND).verifySchemaStrictly().updateVia(session);
					session.defineEntitySchema(Entities.PRODUCT).verifySchemaStrictly().updateVia(session);
				}
				final EntitySchemaContract brandSchema = session.getEntitySchemaOrThrowException(Entities.BRAND);
				final EntitySchemaContract productSchema = session.getEntitySchemaOrThrowException(Entities.PRODUCT);
				session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
				session.createNewEntity(Entities.PRODUCT, 2).upsertVia(session);

				final EntityBuilder initial = session.createNewEntity(Entities.BRAND, 1).setReference(PRODUCTS, 1);
				final EntityBuilder builder;
				if (existing) {
					initial.upsertVia(session);
					builder = session.getEntity(Entities.BRAND, 1, entityFetchAllContent())
						.orElseThrow().openForWrite();
				} else {
					builder = initial;
				}
				if (duplicate) {
					assertThrows(
						ReferenceCardinalityViolatedException.class,
						() -> builder.setOrUpdateReference(PRODUCTS, 1, ref -> false, ref -> {})
					);
				} else if (inherited) {
					builder.setReference(PRODUCTS, 2);
				} else {
					assertThrows(
						ReferenceCardinalityViolatedException.class,
						() -> builder.setReference(PRODUCTS, 2)
					);
				}
				builder.upsertVia(session);

				final boolean acceptsSecond = inherited && !duplicate;
				assertEquals(acceptsSecond ? List.of(1, 2) : List.of(1), brandProductIds(session, 1));
				assertTrue(product(session, 1).getReference(Entities.BRAND, 1).isPresent());
				assertEquals(acceptsSecond, product(session, 2).getReference(Entities.BRAND, 1).isPresent());
				final EntitySchemaContract storedBrandSchema = session.getEntitySchemaOrThrowException(Entities.BRAND);
				final EntitySchemaContract storedProductSchema =
					session.getEntitySchemaOrThrowException(Entities.PRODUCT);
				assertEquals(brandSchema, storedBrandSchema);
				assertEquals(productSchema, storedProductSchema);
				assertEquals(
					brandSchema.getReferenceOrThrowException(PRODUCTS),
					storedBrandSchema.getReferenceOrThrowException(PRODUCTS)
				);
				assertEquals(
					productSchema.getReferenceOrThrowException(Entities.BRAND),
					storedProductSchema.getReferenceOrThrowException(Entities.BRAND)
				);
			});
		}

		/**
		 * Accepts a wider request on either reflected insert without changing either schema.
		 *
		 * @param live whether writes use a live catalog
		 * @param widerFirst whether the first insert requests the wider cardinality
		 */
		@ParameterizedTest(name = "live: {0}, wider first: {1}")
		@CsvSource({"false, false", "false, true", "true, false", "true, true"})
		@DisplayName("Accepts repeated reflected inserts without widening either schema")
		void shouldKeepSchemasWhenRepeatedReflectedInsertRequestsWidening(boolean live, boolean widerFirst) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineBrands(session, true);
				session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
				session.createNewEntity(Entities.PRODUCT, 2).upsertVia(session);
				if (live) {
					session.goLiveAndClose();
				}
			});
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final EntitySchemaContract brandSchema = session.getEntitySchemaOrThrowException(Entities.BRAND);
				final EntitySchemaContract productSchema = session.getEntitySchemaOrThrowException(Entities.PRODUCT);
				session.upsertEntity(new EntityUpsertMutation(
					Entities.BRAND, 1, EntityExistence.MUST_EXIST,
					new InsertReferenceMutation(
						new ReferenceKey(PRODUCTS, 1, -1),
						widerFirst ? Cardinality.ZERO_OR_MORE : Cardinality.ZERO_OR_ONE, Entities.PRODUCT
					),
					new InsertReferenceMutation(
						new ReferenceKey(PRODUCTS, 2, -2),
						widerFirst ? Cardinality.ZERO_OR_ONE : Cardinality.ZERO_OR_MORE, Entities.PRODUCT
					)
				));
				assertEquals(List.of(1, 2), brandProductIds(session, 1));
				assertEquals(brandSchema, session.getEntitySchemaOrThrowException(Entities.BRAND));
				assertEquals(productSchema, session.getEntitySchemaOrThrowException(Entities.PRODUCT));
			});
		}

		/**
		 * Repairs or edits surplus reflected rows through writes to their original side.
		 *
		 * @param cardinality cardinality of the original brand reference
		 * @param operation change to apply to the third product
		 */
		@ParameterizedTest(name = "{0}, {1}")
		@CsvSource({
			"ZERO_OR_ONE, delete", "ZERO_OR_ONE, archive", "ZERO_OR_ONE, move",
			"ZERO_OR_ONE, remove", "ZERO_OR_ONE, edit",
			"EXACTLY_ONE, delete", "EXACTLY_ONE, archive", "EXACTLY_ONE, move",
			"EXACTLY_ONE, remove", "EXACTLY_ONE, edit"
		})
		@DisplayName("Allows changes to products while their brand exceeds its limit")
		void shouldAllowProductChangesWhenReflectedRowsExceedLimit(
			@Nonnull Cardinality cardinality, @Nonnull String operation
		) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineBrandsWithInheritedPriority(session, cardinality, Cardinality.ZERO_OR_ONE);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(Entities.BRAND, 1).upsertVia(session);
				for (int i = 2; i <= 3; i++) {
					session.upsertEntity(new ServerEntityUpsertMutation(
						Entities.PRODUCT, i, EntityExistence.MUST_NOT_EXIST,
						EnumSet.allOf(ImplicitMutationBehavior.class), false, false,
						new InsertReferenceMutation(new ReferenceKey(Entities.BRAND, 1, -1))
					));
				}
				assertEquals(List.of(1, 2, 3), brandProductIds(session, 1));
				assertThrows(ReferenceCardinalityViolatedException.class, () -> session
					.createNewEntity(Entities.PRODUCT, 4).setReference(Entities.BRAND, 1).upsertVia(session));
				assertTrue(session.getEntity(Entities.PRODUCT, 4).isEmpty());

				final EntityBuilder third = product(session, 3).openForWrite();
				final List<Integer> brandsReferencingThird;
				switch (operation) {
					case "delete" -> {
						assertTrue(session.deleteEntity(Entities.PRODUCT, 3));
						brandsReferencingThird = List.of();
					}
					case "archive" -> {
						assertTrue(session.archiveEntity(Entities.PRODUCT, 3));
						brandsReferencingThird = List.of();
					}
					case "move" -> {
						third.removeReference(Entities.BRAND, 1).setReference(Entities.BRAND, 2).upsertVia(session);
						brandsReferencingThird = List.of(2);
					}
					case "remove" -> {
						third.removeReference(Entities.BRAND, 1);
						if (cardinality.getMin() == 0) {
							third.upsertVia(session);
							brandsReferencingThird = List.of();
						} else {
							final ReferenceCardinalityViolatedException exception = assertThrows(
								ReferenceCardinalityViolatedException.class, () -> third.upsertVia(session)
							);
							assertTrue(exception.getMessage().contains("`" + Entities.BRAND + "`"));
							brandsReferencingThird = List.of(1);
						}
					}
					case "edit" -> {
						third.updateReference(Entities.BRAND, 1, ref -> ref.setAttribute(PRIORITY, 9L))
							.upsertVia(session);
						final SealedEntity brand = session.getEntity(Entities.BRAND, 1, entityFetchAllContent())
							.orElseThrow();
						assertEquals(9L, brand.getReference(PRODUCTS, 3).orElseThrow().<Long>getAttribute(PRIORITY));
						brandsReferencingThird = List.of(1);
					}
					default -> throw new AssertionError(operation);
				}
				assertEquals(
					brandsReferencingThird.contains(1) ? List.of(1, 2, 3) : List.of(1, 2),
					brandProductIds(session, 1)
				);
				assertEquals(brandsReferencingThird, session.queryListOfEntityReferences(query(
					collection(Entities.BRAND), filterBy(referenceHaving(PRODUCTS, entityPrimaryKeyInSet(3)))
				)).stream().map(EntityReferenceContract::getPrimaryKey).sorted().toList());
			});
		}

		/** Removes and edits excess rows and checks the final state of a write that adds a row. */
		@Test
		@DisplayName("Repairs excess references on the entity that stores them")
		void shouldRepairStoredRowsWhenReferenceExceedsLimit() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_ONE, true);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);
				applyWithoutVerification(
					session, new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 2, -1)),
					new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 3, -2))
				);
				product(session, 1).openForWrite().removeReference(PARAMETERS, 1).upsertVia(session);
				assertEquals(List.of(2, 3), referencedIds(product(session, 1)));
				product(session, 1).openForWrite()
					.updateReference(PARAMETERS, 2, ref -> ref.setAttribute(PRIORITY, 9L)).upsertVia(session);
				assertEquals(9L, product(session, 1).getReference(PARAMETERS, 2).orElseThrow()
					.<Long>getAttribute(PRIORITY));

				final InsertReferenceMutation insert = new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 1, -1));
				assertThrows(ReferenceCardinalityViolatedException.class, () -> session.upsertEntity(
					new EntityUpsertMutation(Entities.PRODUCT, 1, EntityExistence.MUST_EXIST, insert)
				));
				assertEquals(List.of(2, 3), referencedIds(product(session, 1)));
				session.upsertEntity(new EntityUpsertMutation(
					Entities.PRODUCT, 1, EntityExistence.MUST_EXIST, insert,
					new RemoveReferenceMutation(PARAMETERS, 2), new RemoveReferenceMutation(PARAMETERS, 3)
				));
				assertEquals(List.of(1), referencedIds(product(session, 1)));
				assertEquals(List.of(1), findProducts(session, referenceHaving(PARAMETERS, entityPrimaryKeyInSet(1))));
				assertEquals(
					List.of(), findProducts(session, referenceHaving(PARAMETERS, entityPrimaryKeyInSet(2, 3)))
				);
			});
		}

		/** Repairs stored duplicates and checks that another insert still triggers validation. */
		@Test
		@DisplayName("Repairs stored duplicates while still refusing inserts that preserve them")
		void shouldRepairStoredDuplicatesWhenReferenceForbidsDuplicates() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineParameters(session, Cardinality.ZERO_OR_MORE, true);
				seedProducts(session, true);
				plantDuplicate(session);
				assertThrows(ReferenceCardinalityViolatedException.class, () -> session.upsertEntity(
					new EntityUpsertMutation(
						Entities.PRODUCT, 1, EntityExistence.MUST_EXIST,
						new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 3, -1))
					)
				));
				product(session, 1).openForWrite()
					.updateReference(PARAMETERS, 2, ref -> ref.setAttribute(PRIORITY, 9L)).upsertVia(session);
				assertEquals(List.of(1, 1, 2), referencedIds(product(session, 1)));
				product(session, 1).openForWrite()
					.removeReferences(PARAMETERS, ref -> Long.valueOf(99L).equals(ref.getAttribute(PRIORITY)))
					.upsertVia(session);
				assertEquals(List.of(1, 2), referencedIds(product(session, 1)));
				assertEquals(List.of(1), findProducts(session, referenceHaving(
					PARAMETERS, entityPrimaryKeyInSet(2), attributeEquals(PRIORITY, 9L)
				)));
				assertEquals(
					List.of(1, 2), findProducts(session, referenceHaving(PARAMETERS, entityPrimaryKeyInSet(1)))
				);
				assertEquals(List.of(1, 2), findProducts(session, referenceHaving(
					PARAMETERS, entityPrimaryKeyInSet(1), attributeEquals(PRIORITY, 10L)
				)));
				assertEquals(List.of(), findProducts(session, referenceHaving(
					PARAMETERS, entityPrimaryKeyInSet(1), attributeEquals(PRIORITY, 99L)
				)));
				assertEquals(
					List.of(1, 2), findProducts(session, userFilter(facetHaving(PARAMETERS, entityPrimaryKeyInSet(1))))
				);
				product(session, 1).openForWrite().removeReference(PARAMETERS, 1).upsertVia(session);
				assertEquals(List.of(2), findProducts(session, referenceHaving(PARAMETERS, entityPrimaryKeyInSet(1))));
				assertEquals(
					List.of(2), findProducts(session, userFilter(facetHaving(PARAMETERS, entityPrimaryKeyInSet(1))))
				);
			});
		}

		/**
		 * A shared facet and the surviving attribute value remain indexed when either duplicate is removed.
		 *
		 * @param removedPriority priority of the first or the second row sharing a target and a group
		 */
		@ParameterizedTest
		@ValueSource(longs = {10L, 20L})
		@DisplayName("Keeps the shared facet and the remaining row when removing either duplicate")
		void shouldKeepSharedFacetWhenRemovingStoredDuplicate(long removedPriority) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				seedPagedReferences(session, false);
				product(session, 1).openForWrite()
					.removeReferences(
						PARAMETERS, ref -> Long.valueOf(removedPriority).equals(ref.getAttribute(PRIORITY))
					)
					.upsertVia(session);
				assertEquals(
					List.of(1), findProducts(session, userFilter(facetHaving(PARAMETERS, entityPrimaryKeyInSet(1))))
				);
				assertEquals(List.of(1), findProducts(session, referenceHaving(
					PARAMETERS, entityPrimaryKeyInSet(1), attributeEquals(PRIORITY, removedPriority == 10L ? 20L : 10L)
				)));
				assertEquals(List.of(), findProducts(session, referenceHaving(
					PARAMETERS, entityPrimaryKeyInSet(1), attributeEquals(PRIORITY, removedPriority)
				)));
			});
		}

		/**
		 * Removing one of two identical stored rows must keep their common value until the last removal.
		 *
		 * @param partitioned whether the reference replicates owner data into its partition
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps a shared attribute value until the last stored duplicate is removed")
		void shouldKeepSharedAttributeWhenRemovingStoredDuplicate(boolean partitioned) {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey()
					.withReferenceTo(PARAMETERS, PARAMETER, Cardinality.ZERO_OR_MORE, ref -> {
						if (partitioned) {
							ref.indexedForFilteringAndPartitioning();
						} else {
							ref.indexedForFiltering();
						}
						ref.withAttribute(PRIORITY, Long.class, attr -> attr.nullable().filterable());
					})
					.verifySchemaStrictly()
					.updateVia(session);
				session.createNewEntity(Entities.PRODUCT, 1)
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 99L))
					.upsertVia(session);
				plantDuplicate(session);
				final SealedEntity damaged = product(session, 1);
				final List<ReferenceContract> duplicates = damaged.getReferences(PARAMETERS, 1);
				assertEquals(2, duplicates.size());
				final ReferenceKey removed = duplicates.getFirst().getReferenceKey();
				damaged.openForWrite().removeReferences(PARAMETERS, ref -> removed.equals(ref.getReferenceKey()))
					.upsertVia(session);
				final FilterConstraint byPriority = referenceHaving(
					PARAMETERS, entityPrimaryKeyInSet(1), attributeEquals(PRIORITY, 99L)
				);
				assertEquals(List.of(1), findProducts(session, byPriority));
				product(session, 1).openForWrite().removeReference(PARAMETERS, 1).upsertVia(session);
				assertTrue(findProducts(session, byPriority).isEmpty());
			});
		}

		/** The replay path preserves an accepted write and the over-capacity reflected relation it generates. */
		@Test
		@DisplayName("Replays a write that exceeds the declared cap on a generated reference")
		void shouldKeepGeneratedReferenceWhenRootMutationSkipsVerification() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineBrands(session, false);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(Entities.BRAND, 1).upsertVia(session);
				session.upsertEntity(new ServerEntityUpsertMutation(
					Entities.PRODUCT, 2, EntityExistence.MUST_NOT_EXIST,
					EnumSet.allOf(ImplicitMutationBehavior.class), false, false,
					new InsertReferenceMutation(new ReferenceKey(Entities.BRAND, 1, -1))
				));

				assertEquals(List.of(1, 2), brandProductIds(session, 1));
				assertTrue(product(session, 2).getReference(Entities.BRAND, 1).isPresent());
			});
		}

		/** A generated self reference on the same executor obeys the replay flag too. */
		@Test
		@DisplayName("Replays a write that exceeds the cap on a generated self reference")
		void shouldKeepGeneratedSelfReferenceWhenRootMutationSkipsVerification() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey()
					.withReferenceToEntity(
						"parent", Entities.PRODUCT, Cardinality.ZERO_OR_ONE,
						ref -> ref.indexedForFilteringAndPartitioning()
					)
					.withReflectedReferenceToEntity(
						"children", Entities.PRODUCT, "parent", ref -> ref.withCardinality(Cardinality.ZERO_OR_ONE)
					)
					.updateVia(session);
				session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
				session.createNewEntity(Entities.PRODUCT, 2).setReference("parent", 1).upsertVia(session);

				applyWithoutVerification(session, new InsertReferenceMutation(new ReferenceKey("parent", 1, -1)));

				assertEquals(List.of(1, 2), product(session, 1).getReferences("children").stream()
					.map(ReferenceContract::getReferencedPrimaryKey).sorted().toList());
			});
		}

		/** The startup replay recreates an accepted inverse relation from an unincorporated transaction. */
		@Test
		@DisplayName("Opens a catalog whose WAL contains a write that exceeds a generated reference cap")
		void shouldOpenCatalogWhenUnincorporatedWriteExceedsReflectedCap() {
			final EvitaConfiguration configuration = getEvitaConfiguration();
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineBrands(session, false);
				session.goLiveAndClose();
			});
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(Entities.PRODUCT, 1).setReference(Entities.BRAND, 1).upsertVia(session);
			});
			final CatalogSchemaContract catalogSchema = ReferenceIndexingTest.this.evita.queryCatalog(
				TEST_CATALOG, EvitaSessionContract::getCatalogSchema
			);
			final EntitySchemaContract productSchema = ReferenceIndexingTest.this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					return session.getEntitySchemaOrThrowException(Entities.PRODUCT);
				}
			);
			ReferenceIndexingTest.this.evita.close();

			withOfflineCatalog(configuration, TEST_CATALOG, service -> {
				final long version = service.getLastCatalogVersion();
				assertEquals(version, service.getLastCatalogVersionInMutationStream());
				final UUID transactionId = UUIDUtil.randomUUID();
				try (final IsolatedWalPersistenceService log = service.createIsolatedWalPersistenceService(
					transactionId, catalogSchema, name -> Entities.PRODUCT.equals(name) ? productSchema : null
				)) {
					log.write(version, new EntityUpsertMutation(
						Entities.PRODUCT, 2, EntityExistence.MUST_NOT_EXIST,
						new InsertReferenceMutation(new ReferenceKey(Entities.BRAND, 1, -1))
					));
					service.appendWalAndDiscardDeferringSync(
						version,
						new TransactionMutation(
							transactionId, version + 1, log.getMutationCount(), log.getMutationSizeInBytes(),
							OffsetDateTime.now()
						),
						log.getWalReference()
					);
				}
				service.syncWal();
				assertEquals(version, service.getLastCatalogVersion());
				return null;
			});

			ReferenceIndexingTest.this.evita = new Evita(configuration);
			ReferenceIndexingTest.this.evita.waitUntilFullyInitialized();
			assertEquals(List.of(1, 2), ReferenceIndexingTest.this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					return brandProductIds(session, 1);
				}
			));
		}

		/** Writing from the reflected side still validates the original relation and rolls back both rows. */
		@Test
		@DisplayName("Rolls back both sides when a reflected write exceeds the original cap")
		void shouldRefuseReflectedUpsertWhenOriginalSideWouldExceedItsLimit() {
			ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				defineBrands(session, true);
				session.createNewEntity(Entities.PRODUCT, 1).setReference(Entities.BRAND, 1).upsertVia(session);

				final ReferenceCardinalityViolatedException exception = assertThrows(
					ReferenceCardinalityViolatedException.class,
					() -> session.upsertEntity(new EntityUpsertMutation(
						Entities.BRAND, 2, EntityExistence.MUST_EXIST,
						new InsertReferenceMutation(new ReferenceKey(PRODUCTS, 1, -1))
					))
				);
				assertTrue(exception.getMessage().contains(Entities.BRAND));
				assertEquals(List.of(1), brandProductIds(session, 1));
				assertEquals(List.of(), brandProductIds(session, 2));
				final SealedEntity product = product(session, 1);
				assertEquals(1, product.getReferences(Entities.BRAND).size());
				assertTrue(product.getReference(Entities.BRAND, 1).isPresent());
			});
		}

		/**
		 * Exercises commit admission for reflected reference inserts and their interaction with conflict policies.
		 */
		@Nested
		@DisplayName("Parallel writes to reflected references")
		class ParallelReflectedReferenceTest {

			/**
			 * Checks the declared inverse limit under each coarse policy.
			 *
			 * @param policy catalog conflict policy
			 */
			@ParameterizedTest
			@EnumSource(ConflictPolicy.class)
			@DisplayName("Refuses a second product for a limited brand")
			void shouldRefuseSecondProductWhenBrandHasAnUpperLimit(@Nonnull ConflictPolicy policy) {
				seedParallelReferences(policy, Cardinality.ZERO_OR_ONE, Scope.LIVE);
				final ConflictingCatalogMutationException conflict = assertThrows(
					ConflictingCatalogMutationException.class,
					() -> commitParallelWrites(first -> linkProduct(first, 1, 1), second -> linkProduct(second, 2, 1))
				);
				if (policy == ConflictPolicy.NONE || policy == ConflictPolicy.ENTITY) {
					assertTrue(conflict.getConflictKey().toString().contains(PRODUCTS));
				}
				ReferenceIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(List.of(1), brandProductIds(session, 1));
					assertTrue(product(session, 1).getReference(Entities.BRAND, 1).isPresent());
					assertTrue(product(session, 2).getReferences(Entities.BRAND).isEmpty());
					return null;
				});
			}

			/**
			 * Checks the schema claims produced even when an ordinary policy would already refuse a commit.
			 *
			 * @param policy catalog conflict policy
			 */
			@ParameterizedTest
			@EnumSource(ConflictPolicy.class)
			@DisplayName("Claims both limited ends only for reference inserts")
			void shouldClaimBothLimitedEndsWhenCollectingInsertKeys(@Nonnull ConflictPolicy policy) {
				seedParallelReferences(policy, Cardinality.ZERO_OR_ONE, Scope.LIVE);
				ReferenceIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					final ConflictGenerationContext context = new ConflictGenerationContext(
						new ConflictResolution(policy),
						session.getCatalogSchema(),
						type -> session.getEntitySchema(type).orElse(null)
					);
					final ReferenceKey brandKey = new ReferenceKey(Entities.BRAND, 2);
					final Set<ReferenceCardinalityConflictKey> expected = Set.of(
						new ReferenceCardinalityConflictKey(Entities.BRAND, 2, PRODUCTS),
						new ReferenceCardinalityConflictKey(Entities.PRODUCT, 1, Entities.BRAND)
					);
					assertEquals(expected, cardinalityKeys(
						context, Entities.PRODUCT, 1, new InsertReferenceMutation(brandKey)
					));
					assertEquals(expected, cardinalityKeys(
						context, Entities.BRAND, 2, new InsertReferenceMutation(new ReferenceKey(PRODUCTS, 1))
					));
					assertTrue(cardinalityKeys(
						context, Entities.PRODUCT, 1, new RemoveReferenceMutation(brandKey)
					).isEmpty());
					assertTrue(cardinalityKeys(
						context, Entities.PRODUCT, 1, new SetEntityScopeMutation(Scope.ARCHIVED)
					).isEmpty());
					return null;
				});
			}

			/**
			 * Collects just the schema constraint keys for one upsert.
			 *
			 * @param context schema-aware context for the upsert
			 * @param type collection of the changed entity
			 * @param primaryKey identifier of the changed entity
			 * @param mutation reference or scope edit
			 * @return the set of cardinality claims
			 */
			@Nonnull
			private Set<ReferenceCardinalityConflictKey> cardinalityKeys(
				@Nonnull ConflictGenerationContext context,
				@Nonnull String type,
				int primaryKey,
				@Nonnull LocalMutation<?, ?> mutation
			) {
				return context.withCatalogName(
					TEST_CATALOG,
					catalogContext -> new EntityUpsertMutation(type, primaryKey, EntityExistence.MUST_EXIST, mutation)
						.collectConflictKeys(catalogContext)
						.filter(ReferenceCardinalityConflictKey.class::isInstance)
						.map(ReferenceCardinalityConflictKey.class::cast)
						.collect(Collectors.toSet())
				);
			}

			/**
			 * Checks the limit on the product when both writes start from brands.
			 */
			@Test
			@DisplayName("Refuses a second brand for a limited product when writing from the brand")
			void shouldRefuseSecondBrandWhenWritingFromTheBrand() {
				seedParallelReferences(ConflictPolicy.NONE, Cardinality.ZERO_OR_MORE, Scope.LIVE);
				assertThrows(
					ConflictingCatalogMutationException.class,
					() -> commitParallelWrites(first -> linkBrand(first, 1, 1), second -> linkBrand(second, 2, 1))
				);
			}

			/**
			 * Checks that the two write directions claim the same limited reference.
			 */
			@Test
			@DisplayName("Refuses competing writes from opposite ends of a reflected relation")
			void shouldRefuseSecondWriteWhenTransactionsWriteOppositeEnds() {
				seedParallelReferences(ConflictPolicy.NONE, Cardinality.ZERO_OR_ONE, Scope.LIVE);
				assertThrows(
					ConflictingCatalogMutationException.class,
					() -> commitParallelWrites(first -> linkProduct(first, 1, 1), second -> linkBrand(second, 1, 2))
				);
			}

			/**
			 * Checks that target identity distinguishes two constrained references.
			 */
			@Test
			@DisplayName("Accepts links to different limited brands")
			void shouldAcceptLinksWhenBrandsDiffer() {
				seedParallelReferences(ConflictPolicy.ENTITY, Cardinality.ZERO_OR_ONE, Scope.LIVE);
				commitParallelWrites(first -> linkProduct(first, 1, 1), second -> linkProduct(second, 2, 2));
				ReferenceIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(List.of(1), brandProductIds(session, 1));
					assertEquals(List.of(2), brandProductIds(session, 2));
					return null;
				});
			}

			/**
			 * Checks coexistence with a policy key for a brand attribute write or with removal of a link.
			 *
			 * @param remove whether to remove a previously committed link
			 */
			@ParameterizedTest
			@ValueSource(booleans = {false, true})
			@DisplayName("Accepts a brand rename in parallel with a link insert or removal")
			void shouldAcceptBrandRenameWhenAnotherTransactionEditsTheLink(boolean remove) {
				seedParallelReferences(ConflictPolicy.ENTITY, Cardinality.ZERO_OR_ONE, Scope.LIVE);
				if (remove) {
					commitProductLink(1);
				}
				commitParallelWrites(
					session -> {
						if (remove) {
							product(session, 1).openForWrite().removeReference(Entities.BRAND, 1).upsertVia(session);
						} else {
							linkProduct(session, 1, 1);
						}
					},
					this::renameBrand
				);
				ReferenceIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals("Renamed", brand(session, 1).getAttribute("name", String.class));
					assertEquals(remove ? List.of() : List.of(1), brandProductIds(session, 1));
					return null;
				});
			}

			/**
			 * Checks that an unlimited inverse accepts several parallel inserts.
			 *
			 * @param policy effective conflict policy
			 * @param reflected cardinality to declare, or null to inherit it
			 */
			@ParameterizedTest
			@CsvSource({"ENTITY, ZERO_OR_MORE", "ENTITY,", "NONE,"})
			@DisplayName("Accepts several parallel product links to an unlimited brand")
			void shouldAcceptParallelLinksWhenBrandHasNoUpperLimit(
				@Nonnull ConflictPolicy policy, @Nullable Cardinality reflected
			) {
				seedParallelReferences(policy, reflected, Scope.LIVE);
				final Evita engine = ReferenceIndexingTest.this.evita;
				try (
					final EvitaSessionContract third = engine.createReadWriteSession(TEST_CATALOG);
					final EvitaSessionContract second = engine.createReadWriteSession(TEST_CATALOG);
					final EvitaSessionContract first = engine.createReadWriteSession(TEST_CATALOG)
				) {
					linkProduct(first, 1, 1);
					linkProduct(second, 2, 1);
					linkProduct(third, 3, 1);
				}
				ReferenceIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(List.of(1, 2, 3), brandProductIds(session, 1));
					return null;
				});
			}


			/**
			 * An inherited inverse limit leaves the product's own limit in force.
			 *
			 * @param policy effective conflict policy
			 */
			@ParameterizedTest
			@EnumSource(value = ConflictPolicy.class, names = {"ENTITY", "NONE"})
			@DisplayName("Refuses two brands for one product when the inverse inherits its cardinality")
			void shouldRefuseSecondBrandWhenTheInverseInheritsCardinality(@Nonnull ConflictPolicy policy) {
				seedParallelReferences(policy, null, Scope.LIVE);
				assertThrows(
					ConflictingCatalogMutationException.class,
					() -> commitParallelWrites(first -> linkBrand(first, 1, 1), second -> linkBrand(second, 2, 1))
				);
			}

			/**
			 * Creating the brand reflects existing links that were waiting for it.
			 *
			 * @param policy effective conflict policy
			 */
			@ParameterizedTest
			@EnumSource(value = ConflictPolicy.class, names = {"ENTITY", "NONE"})
			@DisplayName("Refuses a competing link when creating a brand populates its limited reflection")
			void shouldRefuseLinkWhenCreatingTheBrandReflectsAnExistingLink(@Nonnull ConflictPolicy policy) {
				seedParallelReferences(policy, Cardinality.ZERO_OR_ONE, Scope.LIVE, false);
				assertThrows(
					ConflictingCatalogMutationException.class,
					() -> commitParallelWrites(
						first -> first.createNewEntity(Entities.BRAND, 1).upsertVia(first),
						second -> linkProduct(second, 2, 1)
					)
				);
				ReferenceIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(List.of(1), brandProductIds(session, 1));
					return null;
				});
			}

			/**
			 * Checks that a retry sees the current cardinality and can proceed after the slot is freed.
			 */
			@Test
			@DisplayName("Checks the limit on retry and accepts the link once the slot is free")
			void shouldAcceptRetryWhenTheWinningLinkHasBeenRemoved() {
				seedParallelReferences(ConflictPolicy.NONE, Cardinality.ZERO_OR_ONE, Scope.LIVE);
				assertThrows(
					ConflictingCatalogMutationException.class,
					() -> commitParallelWrites(first -> linkProduct(first, 1, 1), second -> linkProduct(second, 2, 1))
				);
				final ReferenceCardinalityViolatedException limit = assertThrows(
					ReferenceCardinalityViolatedException.class,
					() -> commitProductLink(2)
				);
				assertTrue(limit.getMessage().contains(PRODUCTS));
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG, session -> {
						product(session, 1).openForWrite().removeReference(Entities.BRAND, 1).upsertVia(session);
					}
				);
				commitProductLink(2);
				ReferenceIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(List.of(2), brandProductIds(session, 1));
					return null;
				});
			}

			/**
			 * Checks that the original schema policy still applies alongside the constraint key.
			 */
			@Test
			@DisplayName("Retains a catalog-wide conflict for a reference insert")
			void shouldRetainCatalogFallbackWhenInsertEmitsCardinalityKeys() {
				seedParallelReferences(ConflictPolicy.CATALOG, Cardinality.ZERO_OR_ONE, Scope.LIVE);
				final ConflictingCatalogMutationException conflict = assertThrows(
					ConflictingCatalogMutationException.class,
					() -> commitParallelWrites(first -> linkProduct(first, 1, 1), this::renameBrand)
				);
				assertInstanceOf(CatalogConflictKey.class, conflict.getConflictKey());
			}

			/**
			 * Checks admission after the exact key has been evicted from a two-slot ring.
			 */
			@Test
			@DisplayName("Recovers a limited reference key from the write-ahead log")
			void shouldRefuseParallelLinkWhenWinningKeyHasAgedOut() {
				ReferenceIndexingTest.this.evita.close();
				final EvitaConfiguration.Builder builder =
					newTestEvitaConfigurationBuilder(ReferenceIndexingTest.this.paths);
				final TransactionOptions options = TransactionOptions.builder(builder.build().transaction())
					.conflictRingBufferSize(2).build();
				ReferenceIndexingTest.this.evita = new Evita(builder.transaction(options).build());
				ReferenceIndexingTest.this.evita.waitUntilFullyInitialized();
				seedParallelReferences(ConflictPolicy.ENTITY, Cardinality.ZERO_OR_ONE, Scope.LIVE);

				assertThrows(ConflictingCatalogMutationException.class, () -> {
					try (final EvitaSessionContract late =
							     ReferenceIndexingTest.this.evita.createReadWriteSession(TEST_CATALOG)) {
						linkProduct(late, 2, 1);
						commitProductLink(1);
						ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
							// Three ordinary keys evict the earlier transaction even from a full ring.
							for (int i = 3; i <= 5; i++) {
								session.createNewEntity(Entities.BRAND, i).upsertVia(session);
							}
						});
					}
				});
			}

			/**
			 * Checks the documented scope-move exception for parallel admission.
			 */
			@Test
			@DisplayName("Accepts two parallel scope restores for the same limited brand")
			void shouldAcceptParallelRestoresWhenExistingLinksBecomeVisible() {
				seedParallelReferences(ConflictPolicy.ENTITY, Cardinality.ZERO_OR_ONE, Scope.ARCHIVED);
				// The limit is checked within each restoring transaction.
				commitParallelWrites(
					first -> assertTrue(first.restoreEntity(Entities.PRODUCT, 1)),
					second -> assertTrue(second.restoreEntity(Entities.PRODUCT, 2))
				);
				ReferenceIndexingTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(List.of(1, 2), brandProductIds(session, 1));
					return null;
				});
			}

			/**
			 * Seeds two brands and three products, with stored links only for the archived fixture.
			 *
			 * @param policy policy in effect after publishing the catalog
			 * @param reflected cardinality of the brand's reflected reference, or null to inherit it
			 * @param productScope scope to assign to each product
			 */
			private void seedParallelReferences(
				@Nonnull ConflictPolicy policy, @Nullable Cardinality reflected, @Nonnull Scope productScope
			) {
				seedParallelReferences(policy, reflected, productScope, true);
			}

			/**
			 * Seeds the reference schema and optionally leaves the first brand absent with a waiting link.
			 *
			 * @param policy policy in effect after publishing the catalog
			 * @param reflected cardinality to declare, or null to inherit it
			 * @param productScope scope to assign to each product
			 * @param createFirstBrand whether to populate the first brand
			 */
			private void seedParallelReferences(
				@Nonnull ConflictPolicy policy,
				@Nullable Cardinality reflected,
				@Nonnull Scope productScope,
				boolean createFirstBrand
			) {
				ReferenceIndexingTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(
						session.getCatalogSchema().openForWrite()
							.withConflictResolution(new ConflictResolution(policy))
					);
					defineBrandSchemas(session, reflected == null);
					final EntitySchemaBuilder brandSchema = session.defineEntitySchema(Entities.BRAND)
						.withAttribute("name", String.class, AttributeSchemaEditor::nullable);
					if (reflected != null) {
						brandSchema.withReflectedReferenceToEntity(
							PRODUCTS, Entities.PRODUCT, Entities.BRAND, ref -> ref.withCardinality(reflected)
						);
					}
					brandSchema.updateVia(session);
					if (createFirstBrand) {
						session.createNewEntity(Entities.BRAND, 1).upsertVia(session);
					}
					session.createNewEntity(Entities.BRAND, 2).upsertVia(session);
					for (int i = 1; i <= 3; i++) {
						final EntityBuilder builder = session.createNewEntity(Entities.PRODUCT, i)
							.setScope(productScope);
						if (productScope == Scope.ARCHIVED || (!createFirstBrand && i == 1)) {
							builder.setReference(Entities.BRAND, 1);
						}
						builder.upsertVia(session);
					}
					session.goLiveAndClose();
				});
			}

			/**
			 * Commits the first write after both have been staged against the same snapshot.
			 *
			 * @param firstWrite write to commit first
			 * @param secondWrite write to commit second
			 */
			private void commitParallelWrites(
				@Nonnull Consumer<EvitaSessionContract> firstWrite, @Nonnull Consumer<EvitaSessionContract> secondWrite
			) {
				final Evita engine = ReferenceIndexingTest.this.evita;
				try (
					final EvitaSessionContract second = engine.createReadWriteSession(TEST_CATALOG);
					final EvitaSessionContract first = engine.createReadWriteSession(TEST_CATALOG)
				) {
					firstWrite.accept(first);
					secondWrite.accept(second);
				}
			}

			/**
			 * Commits a link to the first brand.
			 *
			 * @param productId primary key of the product
			 */
			private void commitProductLink(int productId) {
				try (final EvitaSessionContract session =
					     ReferenceIndexingTest.this.evita.createReadWriteSession(TEST_CATALOG)) {
					linkProduct(session, productId, 1);
				}
			}

			/**
			 * Inserts a link from the product.
			 *
			 * @param session writer holding the product
			 * @param productId primary key of the product
			 * @param brandId primary key of the target brand
			 */
			private void linkProduct(@Nonnull EvitaSessionContract session, int productId, int brandId) {
				product(session, productId).openForWrite().setReference(Entities.BRAND, brandId).upsertVia(session);
			}

			/**
			 * Inserts a link from the brand.
			 *
			 * @param session writer holding the brand
			 * @param brandId primary key of the brand
			 * @param productId primary key of the target product
			 */
			private void linkBrand(@Nonnull EvitaSessionContract session, int brandId, int productId) {
				brand(session, brandId).openForWrite().setReference(PRODUCTS, productId).upsertVia(session);
			}

			/**
			 * Renames the first brand.
			 *
			 * @param session writer holding the brand
			 */
			private void renameBrand(@Nonnull EvitaSessionContract session) {
				brand(session, 1).openForWrite().setAttribute("name", "Renamed").upsertVia(session);
			}

			/**
			 * Reads a brand with its attributes and references.
			 *
			 * @param session reader holding the brand
			 * @param brandId primary key of the brand
			 * @return the fetched brand
			 */
			@Nonnull
			private SealedEntity brand(@Nonnull EvitaSessionContract session, int brandId) {
				return session.getEntity(Entities.BRAND, brandId, entityFetchAllContent()).orElseThrow();
			}
		}


		/**
		 * Defines the indexed reference used in the write and repair scenarios.
		 *
		 * @param session schema editor session
		 * @param cardinality cardinality of the parameters reference
		 * @param strict whether schema evolution is disabled
		 */
		private void defineParameters(
			@Nonnull EvitaSessionContract session, @Nonnull Cardinality cardinality, boolean strict
		) {
			session.defineEntitySchema(PARAMETER).withoutGeneratedPrimaryKey().updateVia(session);
			final EntitySchemaBuilder product = session.defineEntitySchema(Entities.PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withAttribute(PRIORITY, Long.class, AttributeSchemaEditor::nullable)
				.withReferenceToEntity(PARAMETERS, PARAMETER, cardinality, ref -> ref
					.faceted().indexedForFilteringAndPartitioning()
					.withGroupTypeRelatedToEntity(PARAMETER)
					.withAttribute(PRIORITY, Long.class, attr -> attr.nullable().filterable().representative())
				);
			if (strict) {
				product.verifySchemaStrictly();
			}
			product.updateVia(session);
			for (int i = 1; i <= 3; i++) {
				session.createNewEntity(PARAMETER, i).upsertVia(session);
			}
		}

		/**
		 * Creates two products that point to the same parameter and facet group.
		 *
		 * @param session writer session
		 * @param multipleTargets whether the first product also points to a second parameter
		 */
		private void seedProducts(@Nonnull EvitaSessionContract session, boolean multipleTargets) {
			final EntityBuilder first = session.createNewEntity(Entities.PRODUCT, 1)
				.setReference(PARAMETERS, 1, ref -> ref.setGroup(3).setAttribute(PRIORITY, 10L));
			if (multipleTargets) {
				first.setReference(PARAMETERS, 2);
			}
			first.upsertVia(session);
			session.createNewEntity(Entities.PRODUCT, 2)
				.setReference(PARAMETERS, 1, ref -> ref.setGroup(3).setAttribute(PRIORITY, 10L))
				.upsertVia(session);
		}

		/**
		 * Creates two brands with the requested reflected cardinality.
		 *
		 * @param session schema editor session
		 * @param inherited whether the reflected cardinality is inherited
		 */
		private void defineBrands(@Nonnull EvitaSessionContract session, boolean inherited) {
			defineBrandSchemas(session, inherited);
			session.createNewEntity(Entities.BRAND, 1).upsertVia(session);
			session.createNewEntity(Entities.BRAND, 2).upsertVia(session);
		}

		/**
		 * Defines an original reference and its optional inverse cap.
		 *
		 * @param session schema editor session
		 * @param inherited whether the reflected cardinality is inherited
		 */
		private void defineBrandSchemas(@Nonnull EvitaSessionContract session, boolean inherited) {
			session.defineEntitySchema(Entities.BRAND).withoutGeneratedPrimaryKey().updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey()
				.withReferenceToEntity(
					Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning()
				)
				.updateVia(session);
			session.defineEntitySchema(Entities.BRAND)
				.withReflectedReferenceToEntity(PRODUCTS, Entities.PRODUCT, Entities.BRAND, ref -> {
					if (!inherited) {
						ref.withCardinality(Cardinality.ZERO_OR_ONE);
					}
				})
				.updateVia(session);
		}

		/**
		 * Defines two brands whose reflected product references inherit the priority attribute.
		 *
		 * @param session schema editor session
		 * @param original cardinality of the product's brand reference
		 * @param reflected cardinality of the brand's products reference, or null to inherit it
		 */
		private void defineBrandsWithInheritedPriority(
			@Nonnull EvitaSessionContract session, @Nonnull Cardinality original, @Nullable Cardinality reflected
		) {
			session.defineEntitySchema(Entities.BRAND).withoutGeneratedPrimaryKey().updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey()
				.withReferenceToEntity(Entities.BRAND, Entities.BRAND, original, ref -> ref
					.indexedForFilteringAndPartitioning()
					.withAttribute(PRIORITY, Long.class, attr -> attr.nullable().representative())
				)
				.updateVia(session);
			session.defineEntitySchema(Entities.BRAND)
				.withReflectedReferenceToEntity(PRODUCTS, Entities.PRODUCT, Entities.BRAND, ref -> {
					ref.withAttributesInherited();
					if (reflected != null) {
						ref.withCardinality(reflected);
					}
				})
				.updateVia(session);
			session.createNewEntity(Entities.BRAND, 1).upsertVia(session);
			session.createNewEntity(Entities.BRAND, 2).upsertVia(session);
		}

		/**
		 * Writes a duplicate with a distinct priority using the same flags as WAL replay.
		 *
		 * @param session writer session
		 */
		private void plantDuplicate(@Nonnull EvitaSessionContract session) {
			final ReferenceKey duplicateKey = new ReferenceKey(PARAMETERS, 1, -1);
			applyWithoutVerification(
				session, new InsertReferenceMutation(duplicateKey),
				new ReferenceAttributeMutation(duplicateKey, new UpsertAttributeMutation(PRIORITY, 99L))
			);
		}

		/**
		 * Applies previously accepted mutations to the first product.
		 *
		 * @param session writer session
		 * @param mutations local mutations to apply
		 */
		private void applyWithoutVerification(
			@Nonnull EvitaSessionContract session, @Nonnull LocalMutation<?, ?>... mutations
		) {
			session.upsertEntity(new ServerEntityUpsertMutation(
				Entities.PRODUCT, 1, EntityExistence.MUST_EXIST,
				EnumSet.allOf(ImplicitMutationBehavior.class), false, false, mutations
			));
		}

		/**
		 * Fetches a product with all its references and attributes.
		 *
		 * @param session reader session
		 * @param primaryKey product primary key
		 * @return the fetched product
		 */
		@Nonnull
		private SealedEntity product(@Nonnull EvitaSessionContract session, int primaryKey) {
			return session.getEntity(Entities.PRODUCT, primaryKey, entityFetchAllContent()).orElseThrow();
		}

		/**
		 * Returns the sorted target IDs of a product's parameter references.
		 *
		 * @param product fetched product
		 * @return sorted parameter IDs
		 */
		@Nonnull
		private List<Integer> referencedIds(@Nonnull SealedEntity product) {
			return product.getReferences(PARAMETERS).stream().map(ReferenceContract::getReferencedPrimaryKey)
				.sorted().toList();
		}

		/**
		 * Returns product IDs stored in the inverse reference.
		 *
		 * @param session reader session
		 * @param primaryKey brand primary key
		 * @return sorted referenced product IDs
		 */
		@Nonnull
		private List<Integer> brandProductIds(@Nonnull EvitaSessionContract session, int primaryKey) {
			return session.getEntity(Entities.BRAND, primaryKey, entityFetchAllContent()).orElseThrow()
				.getReferences(PRODUCTS).stream().map(ReferenceContract::getReferencedPrimaryKey).sorted().toList();
		}

		/**
		 * Finds product primary keys matching the supplied filter.
		 *
		 * @param session reader session
		 * @param filter query filter
		 * @return sorted matching product IDs
		 */
		@Nonnull
		private List<Integer> findProducts(@Nonnull EvitaSessionContract session, @Nonnull FilterConstraint filter) {
			return session.queryListOfEntityReferences(query(collection(Entities.PRODUCT), filterBy(filter)))
				.stream().map(EntityReferenceContract::getPrimaryKey).sorted().toList();
		}
	}

	@Nested
	@DisplayName("Reference cardinality validation")
	class ReferenceCardinalityValidationTest {

		@Test
		@DisplayName("Should fail to violate ZERO_OR_ONE cardinality on new entity")
		void shouldFailToViolateReferenceCardinalityExactlyZeroOrOne() {
			try {
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session
							.defineEntitySchema(Entities.PRODUCT)
							.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_ONE)
							.verifySchemaStrictly()
							.updateVia(session);

						session.createNewEntity(Entities.PRODUCT, 1)
							.setReference(Entities.BRAND, 1)
							.setReference(Entities.BRAND, 2)
							.upsertVia(session);
					}
				);

				fail("ReferenceCardinalityViolatedException is expected to be thrown");

			} catch (ReferenceCardinalityViolatedException ex) {
				assertEquals(
					"Expected reference cardinalities are violated in entity `PRODUCT`: reference `BRAND` is " +
						"expected to be `ZERO_OR_ONE` - but entity contains 2 references.",
					ex.getMessage()
				);
			}
		}

		@Test
		@DisplayName("Should fail to violate ZERO_OR_ONE cardinality on existing entity")
		void shouldFailToViolateReferenceCardinalityExactlyZeroOrOneOnExistingEntity() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session
						.defineEntitySchema(Entities.PRODUCT)
						.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_ONE)
						.verifySchemaStrictly()
						.updateVia(session);

					final EntityBuilder product = session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(Entities.BRAND, 1);
					session.upsertEntity(product);
				}
			);

			try {
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.getEntity(Entities.PRODUCT, 1, referenceContentAll())
							.orElseThrow()
							.openForWrite()
							.setReference(Entities.BRAND, 2)
							.upsertVia(session);
					}
				);

				fail("ReferenceCardinalityViolatedException is expected to be thrown");

			} catch (ReferenceCardinalityViolatedException ex) {
				assertEquals(
					"Expected reference cardinalities are violated in entity `PRODUCT`: reference `BRAND` is " +
						"expected to be `ZERO_OR_ONE` - but entity contains 2 references.",
					ex.getMessage()
				);
			}
		}

		@Test
		@DisplayName("Should fail to violate EXACTLY_ONE cardinality on new entity")
		void shouldFailToViolateReferenceCardinalityExactlyOne() {
			try {
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session
							.defineEntitySchema(Entities.PRODUCT)
							.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.EXACTLY_ONE)
							.verifySchemaStrictly()
							.updateVia(session);

						final EntityBuilder product = session.createNewEntity(Entities.PRODUCT, 1);
						session.upsertEntity(product);
					}
				);

				fail("ReferenceCardinalityViolatedException is expected to be thrown");

			} catch (ReferenceCardinalityViolatedException ex) {
				assertEquals(
					"Expected reference cardinalities are violated in entity `PRODUCT`: reference `BRAND` is " +
						"expected to be `EXACTLY_ONE` - but entity contains 0 references.",
					ex.getMessage()
				);
			}
		}

		@Test
		@DisplayName("Should fail to violate EXACTLY_ONE cardinality on existing entity")
		void shouldFailToViolateReferenceCardinalityExactlyOneOnExistingEntity() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session
						.defineEntitySchema(Entities.PRODUCT)
						.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.EXACTLY_ONE)
						.verifySchemaStrictly()
						.updateVia(session);

					final EntityBuilder product = session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(Entities.BRAND, 1);
					session.upsertEntity(product);
				}
			);

			try {
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.getEntity(Entities.PRODUCT, 1, referenceContentAll())
							.orElseThrow()
							.openForWrite()
							.removeReference(Entities.BRAND, 1)
							.upsertVia(session);
					}
				);

				fail("ReferenceCardinalityViolatedException is expected to be thrown");

			} catch (ReferenceCardinalityViolatedException ex) {
				assertEquals(
					"Expected reference cardinalities are violated in entity `PRODUCT`: reference `BRAND` is " +
						"expected to be `EXACTLY_ONE` - but entity contains 0 references.",
					ex.getMessage()
				);
			}
		}

		@Test
		@DisplayName("Should fail to violate ONE_OR_MORE cardinality on new entity")
		void shouldFailToViolateReferenceCardinalityExactlyOneOrMore() {
			try {
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session
							.defineEntitySchema(Entities.PRODUCT)
							.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.ONE_OR_MORE)
							.updateVia(session);

						final EntityBuilder product = session.createNewEntity(Entities.PRODUCT, 1);
						session.upsertEntity(product);
					}
				);

				fail("ReferenceCardinalityViolatedException is expected to be thrown");

			} catch (ReferenceCardinalityViolatedException ex) {
				assertEquals(
					"Expected reference cardinalities are violated in entity `PRODUCT`: reference `BRAND` is " +
						"expected to be `ONE_OR_MORE` - but entity contains 0 references.",
					ex.getMessage()
				);
			}
		}

		@Test
		@DisplayName("Should fail to violate ONE_OR_MORE cardinality on existing entity")
		void shouldFailToViolateReferenceCardinalityExactlyOneOrMoreOnExistingEntity() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session
						.defineEntitySchema(Entities.PRODUCT)
						.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.ONE_OR_MORE)
						.updateVia(session);

					final EntityBuilder product = session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(Entities.BRAND, 1);
					session.upsertEntity(product);
				}
			);

			try {
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.getEntity(Entities.PRODUCT, 1, referenceContentAll())
							.orElseThrow()
							.openForWrite()
							.removeReference(Entities.BRAND, 1)
							.upsertVia(session);
					}
				);

				fail("ReferenceCardinalityViolatedException is expected to be thrown");

			} catch (ReferenceCardinalityViolatedException ex) {
				assertEquals(
					"Expected reference cardinalities are violated in entity `PRODUCT`: reference `BRAND` is " +
						"expected to be `ONE_OR_MORE` - but entity contains 0 references.",
					ex.getMessage()
				);
			}
		}

		@Test
		@DisplayName("Should accept entity with references of multiple names and cardinalities")
		void shouldAcceptEntityWithReferencesOfMultipleNames() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session
						.defineEntitySchema(Entities.PRODUCT)
						.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.EXACTLY_ONE)
						.withReferenceTo(Entities.CATEGORY, Entities.CATEGORY, Cardinality.ZERO_OR_MORE)
						.withReferenceTo(Entities.STORE, Entities.STORE, Cardinality.ONE_OR_MORE)
						.verifySchemaStrictly()
						.updateVia(session);

					session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(Entities.BRAND, 1)
						.setReference(Entities.CATEGORY, 1)
						.setReference(Entities.CATEGORY, 2)
						.setReference(Entities.CATEGORY, 3)
						.setReference(Entities.STORE, 1)
						.setReference(Entities.STORE, 2)
						.upsertVia(session);
				}
			);

			ReferenceIndexingTest.this.evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					final SealedEntity product = session.getEntity(Entities.PRODUCT, 1, referenceContentAll())
						.orElseThrow();
					assertEquals(1, product.getReferences(Entities.BRAND).size());
					assertEquals(3, product.getReferences(Entities.CATEGORY).size());
					assertEquals(2, product.getReferences(Entities.STORE).size());
				}
			);
		}

		@Test
		@DisplayName("Should fail to violate mandatory cardinality when references of other names are present")
		void shouldFailToViolateMandatoryReferenceCardinalityWhenOtherReferencesArePresent() {
			try {
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session
							.defineEntitySchema(Entities.PRODUCT)
							.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE)
							.withReferenceTo(Entities.CATEGORY, Entities.CATEGORY, Cardinality.ZERO_OR_MORE)
							.withReferenceTo(Entities.STORE, Entities.STORE, Cardinality.EXACTLY_ONE)
							.verifySchemaStrictly()
							.updateVia(session);

						session.createNewEntity(Entities.PRODUCT, 1)
							.setReference(Entities.BRAND, 1)
							.setReference(Entities.BRAND, 2)
							.setReference(Entities.CATEGORY, 1)
							.upsertVia(session);
					}
				);

				fail("ReferenceCardinalityViolatedException is expected to be thrown");

			} catch (ReferenceCardinalityViolatedException ex) {
				assertEquals(
					"Expected reference cardinalities are violated in entity `PRODUCT`: reference `STORE` is " +
						"expected to be `EXACTLY_ONE` - but entity contains 0 references.",
					ex.getMessage()
				);
			}
		}

		@Test
		@DisplayName("Should report all mandatory references that are missing on the entity")
		void shouldReportAllMissingMandatoryReferences() {
			try {
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session
							.defineEntitySchema(Entities.PRODUCT)
							.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.EXACTLY_ONE)
							.withReferenceTo(Entities.CATEGORY, Entities.CATEGORY, Cardinality.ZERO_OR_MORE)
							.withReferenceTo(Entities.STORE, Entities.STORE, Cardinality.ONE_OR_MORE)
							.verifySchemaStrictly()
							.updateVia(session);

						session.createNewEntity(Entities.PRODUCT, 1)
							.setReference(Entities.CATEGORY, 1)
							.setReference(Entities.CATEGORY, 2)
							.upsertVia(session);
					}
				);

				fail("ReferenceCardinalityViolatedException is expected to be thrown");

			} catch (ReferenceCardinalityViolatedException ex) {
				// both missing references must be reported in a single exception - the order of the violations
				// follows the iteration order of the schema reference index and is not asserted on purpose
				assertTrue(
					ex.getMessage().startsWith("Expected reference cardinalities are violated in entity `PRODUCT`: "),
					ex.getMessage()
				);
				assertTrue(
					ex.getMessage().contains(
						"reference `BRAND` is expected to be `EXACTLY_ONE` - but entity contains 0 references"
					),
					ex.getMessage()
				);
				assertTrue(
					ex.getMessage().contains(
						"reference `STORE` is expected to be `ONE_OR_MORE` - but entity contains 0 references"
					),
					ex.getMessage()
				);
			}
		}

		@Test
		@DisplayName("Should fail to violate mandatory cardinality when the last reference of the name is removed")
		void shouldFailToViolateMandatoryReferenceCardinalityWhenLastReferenceOfNameIsRemoved() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session
						.defineEntitySchema(Entities.PRODUCT)
						.withReferenceTo(Entities.BRAND, Entities.BRAND, Cardinality.EXACTLY_ONE)
						.withReferenceTo(Entities.CATEGORY, Entities.CATEGORY, Cardinality.ZERO_OR_MORE)
						.verifySchemaStrictly()
						.updateVia(session);

					session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(Entities.BRAND, 1)
						.setReference(Entities.CATEGORY, 1)
						.setReference(Entities.CATEGORY, 2)
						.upsertVia(session);
				}
			);

			try {
				ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.getEntity(Entities.PRODUCT, 1, referenceContentAll())
							.orElseThrow()
							.openForWrite()
							.removeReference(Entities.BRAND, 1)
							.upsertVia(session);
					}
				);

				fail("ReferenceCardinalityViolatedException is expected to be thrown");

			} catch (ReferenceCardinalityViolatedException ex) {
				assertEquals(
					"Expected reference cardinalities are violated in entity `PRODUCT`: reference `BRAND` is " +
						"expected to be `EXACTLY_ONE` - but entity contains 0 references.",
					ex.getMessage()
				);
			}
		}
	}

	@Nested
	@DisplayName("Data propagation to reduced indexes")
	class DataPropagationToReducedIndexesTest {

		@Test
		@DisplayName("Should index attributes and prices after reference to hierarchical entity is set")
		void shouldIndexAllAttributesAndPricesAfterReferenceToHierarchicalEntityIsSet() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session
						.defineEntitySchema(Entities.CATEGORY)
						.withHierarchy()
						.updateVia(session);

					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 1));

					session
						.defineEntitySchema(Entities.BRAND);

					session.upsertEntity(session.createNewEntity(Entities.BRAND, 1));

					session
						.defineEntitySchema(Entities.PRODUCT)
						.withAttribute(ATTRIBUTE_EAN, String.class, thatIs -> thatIs.unique().sortable())
						.withPrice()
						.withReferenceToEntity(
							Entities.CATEGORY,
							Entities.CATEGORY,
							Cardinality.ZERO_OR_MORE,
							whichIs -> whichIs.indexedForFilteringAndPartitioning().faceted()
						)
						.withReferenceToEntity(
							Entities.BRAND,
							Entities.BRAND,
							Cardinality.ZERO_OR_ONE,
							whichIs -> whichIs.indexedForFilteringAndPartitioning().faceted()
						)
						.updateVia(session);

					final EntityBuilder product = session.createNewEntity(Entities.PRODUCT, 1)
						.setPriceInnerRecordHandling(PriceInnerRecordHandling.NONE)
						.setPrice(
							1, PRICE_LIST_BASIC, CURRENCY_CZK,
							BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, true
						)
						.setPrice(
							2, PRICE_LIST_BASIC, CURRENCY_EUR,
							BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, false
						)
						.setAttribute(ATTRIBUTE_EAN, "123_ABC");

					// first create entity without references
					session.upsertEntity(product);

					// check there are no specialized entity indexes
					final CatalogContract catalog = ReferenceIndexingTest.this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
					final EntityCollectionContract productCollection =
						catalog.getCollectionForEntity(Entities.PRODUCT).orElseThrow();

					assertNull(getReferencedEntityIndex(productCollection, Entities.CATEGORY, 1));
					assertNull(getReferencedEntityIndex(productCollection, Entities.BRAND, 1));

					// load it and add references
					session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent())
						.orElseThrow()
						.openForWrite()
						.setReference(Entities.BRAND, 1)
						.setReference(Entities.CATEGORY, 1)
						.upsertVia(session);

					// assert data from global index were propagated
					assertNotNull(getReferencedEntityIndex(productCollection, Entities.CATEGORY, 1));
					final EntityIndex categoryIndex =
						getReferencedEntityIndex(productCollection, Entities.CATEGORY, 1);
					assertDataWasPropagated(categoryIndex, 1, "123_ABC");

					assertNotNull(getReferencedEntityIndex(productCollection, Entities.BRAND, 1));
					final EntityIndex brandIndex =
						getReferencedEntityIndex(productCollection, Entities.BRAND, 1);
					assertDataWasPropagated(brandIndex, 1, "123_ABC");

					// load it and remove references
					session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent())
						.orElseThrow()
						.openForWrite()
						.removeReference(Entities.BRAND, 1)
						.removeReference(Entities.CATEGORY, 1)
						.upsertVia(session);

					// assert indexes were emptied and removed
					assertNull(getReferencedEntityIndex(productCollection, Entities.CATEGORY, 1));
					assertNull(getReferencedEntityIndex(productCollection, Entities.BRAND, 1));
				}
			);
		}

		@Test
		@DisplayName("Should create, delete and recreate referenced entity with same attribute")
		void shouldCreateDeleteAndRecreateReferencedEntityWithSameAttribute() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.CATEGORY);
					session.defineEntitySchema(Entities.PRODUCT)
						.withReferenceTo(
							Entities.CATEGORY,
							"externalCategory",
							Cardinality.ZERO_OR_MORE,
							whichIs -> whichIs
								.indexedForFilteringAndPartitioning()
								.withAttribute(
									ATTRIBUTE_CATEGORY_PRIORITY,
									Long.class,
									AttributeSchemaEditor::sortable
								)
						).updateVia(session);

					final EntityBuilder product = session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(
							Entities.CATEGORY, 1,
							thatIs -> thatIs.setAttribute(ATTRIBUTE_CATEGORY_PRIORITY, 1L)
						);

					session.upsertEntity(product);

					session.upsertEntity(
						session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent())
							.orElseThrow()
							.openForWrite()
							.removeReference(Entities.CATEGORY, 1)
					);

					session.upsertEntity(
						session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent())
							.orElseThrow()
							.openForWrite()
							.setReference(
								Entities.CATEGORY, 8,
								thatIs -> thatIs.setAttribute(ATTRIBUTE_CATEGORY_PRIORITY, 5L)
							)
					);

					final SealedEntity loadedEntity =
						session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent()).orElseThrow();

					assertNull(
						loadedEntity.getReference(Entities.CATEGORY, 1).orElse(null)
					);
					assertEquals(
						5L,
						(Long) loadedEntity
							.getReference(Entities.CATEGORY, 8)
							.orElseThrow()
							.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY)
					);
				}
			);
		}

		@Test
		@DisplayName("Should create, delete and recreate sortable attribute for referenced entity")
		void shouldCreateDeleteAndRecreateSortableAttributeForReferencedEntity() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {

					session.defineEntitySchema(Entities.CATEGORY);

					session
						.defineEntitySchema(Entities.PRODUCT)
						.withReferenceTo(
							Entities.CATEGORY,
							"externalCategory",
							Cardinality.ZERO_OR_MORE,
							whichIs -> whichIs
								.indexedForFilteringAndPartitioning()
								.withAttribute(
									ATTRIBUTE_CATEGORY_PRIORITY,
									Long.class,
									thatIs -> thatIs.sortable().nullable()
								)
						)
						.updateVia(session);

					final EntityBuilder product = session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(
							Entities.CATEGORY, 1,
							thatIs -> thatIs.setAttribute(ATTRIBUTE_CATEGORY_PRIORITY, 1L)
						);

					session.upsertEntity(product);

					session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent())
						.orElseThrow()
						.openForWrite()
						.setReference(
							Entities.CATEGORY, 1,
							thatIs -> thatIs.removeAttribute(ATTRIBUTE_CATEGORY_PRIORITY)
						)
						.upsertVia(session);

					session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent())
						.orElseThrow()
						.openForWrite()
						.setReference(
							Entities.CATEGORY, 1,
							thatIs -> thatIs.setAttribute(ATTRIBUTE_CATEGORY_PRIORITY, 5L)
						)
						.upsertVia(session);

					final SealedEntity loadedEntity =
						session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent()).orElseThrow();

					assertEquals(
						5L,
						(Long) loadedEntity
							.getReference(Entities.CATEGORY, 1).orElseThrow()
							.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY)
					);
				}
			);
		}
	}

	@Nested
	@DisplayName("Non-indexed references")
	class NonIndexedReferencesTest {

		@Test
		@DisplayName("Should avoid creating indexes for non-indexed references")
		void shouldAvoidCreatingIndexesForNonIndexedReferences() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session
						.defineEntitySchema(Entities.CATEGORY)
						.withHierarchy()
						.updateVia(session);

					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 1));

					session.defineEntitySchema(Entities.BRAND);

					session.upsertEntity(session.createNewEntity(Entities.BRAND, 1));

					session
						.defineEntitySchema(Entities.PRODUCT)
						.withAttribute(ATTRIBUTE_EAN, String.class, thatIs -> thatIs.unique().sortable())
						.withPrice()
						.withReferenceToEntity(
							Entities.CATEGORY,
							Entities.CATEGORY,
							Cardinality.ZERO_OR_MORE,
							thatIs -> thatIs.withAttribute(ATTRIBUTE_CATEGORY_PRIORITY, Long.class)
						)
						.withReferenceToEntity(
							Entities.BRAND,
							Entities.BRAND,
							Cardinality.ZERO_OR_ONE
						)
						.updateVia(session);

					final EntityBuilder product = session.createNewEntity(Entities.PRODUCT, 1)
						.setPriceInnerRecordHandling(PriceInnerRecordHandling.NONE)
						.setPrice(
							1, PRICE_LIST_BASIC, CURRENCY_CZK,
							BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, true
						)
						.setPrice(
							2, PRICE_LIST_BASIC, CURRENCY_EUR,
							BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, false
						)
						.setAttribute(ATTRIBUTE_EAN, "123_ABC")
						.setReference(Entities.BRAND, 1)
						.setReference(
							Entities.CATEGORY, 1,
							thatIs -> thatIs.setAttribute(ATTRIBUTE_CATEGORY_PRIORITY, 1L)
						);

					// create entity with non-indexed references
					session.upsertEntity(product);

					// verify no reduced indexes are created for non-indexed references
					final CatalogContract catalog = ReferenceIndexingTest.this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
					final EntityCollectionContract productCollection =
						catalog.getCollectionForEntity(Entities.PRODUCT).orElseThrow();

					assertNull(getReferencedEntityIndex(productCollection, Entities.CATEGORY, 1));
					assertNull(getReferencedEntityIndex(productCollection, Entities.BRAND, 1));
				}
			);
		}
	}

	@Nested
	@DisplayName("Unique reference attributes")
	class UniqueReferenceAttributesTest {

		/**
		 * Representative attribute telling apart two references of one entity to the same target.
		 */
		private static final String ATTRIBUTE_ROLE = "role";

		@Test
		@DisplayName("Should refuse one entity repeating a unique value on two references to the same target")
		void shouldRefuseRepeatingUniqueValueOnDuplicateReferencesToOneTarget() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.CATEGORY).updateVia(session);
					session.defineEntitySchema(Entities.PRODUCT)
						.withReferenceToEntity(
							Entities.CATEGORY, Entities.CATEGORY, Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
							whichIs -> whichIs
								.indexedForFilteringAndPartitioning()
								.withAttribute(
									ATTRIBUTE_ROLE, String.class, thatIs -> thatIs.filterable().representative()
								)
								.withAttribute(ATTRIBUTE_CODE, String.class, AttributeSchemaEditor::unique)
						)
						.updateVia(session);
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 10));
				}
			);

			assertThrows(
				UniqueValueViolationException.class,
				() -> ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.createNewEntity(Entities.PRODUCT, 1)
							.setOrUpdateReference(
								Entities.CATEGORY, 10,
								ref -> "a".equals(ref.getAttribute(ATTRIBUTE_ROLE)),
								whichIs -> whichIs.setAttribute(ATTRIBUTE_ROLE, "a").setAttribute(ATTRIBUTE_CODE, "X")
							)
							.setOrUpdateReference(
								Entities.CATEGORY, 10,
								ref -> "b".equals(ref.getAttribute(ATTRIBUTE_ROLE)),
								whichIs -> whichIs.setAttribute(ATTRIBUTE_ROLE, "b").setAttribute(ATTRIBUTE_CODE, "X")
							)
							.upsertVia(session);
					}
				)
			);
		}

		@Test
		@DisplayName("Should refuse one entity repeating a unique value on two references sharing one group")
		void shouldRefuseRepeatingUniqueValueOnReferencesSharingOneGroup() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.BRAND).updateVia(session);
					session.defineEntitySchema(Entities.CATEGORY).updateVia(session);
					session.defineEntitySchema(Entities.PRODUCT)
						.withReferenceToEntity(
							Entities.CATEGORY, Entities.CATEGORY, Cardinality.ZERO_OR_MORE,
							whichIs -> whichIs
								.indexedWithComponents(
									ReferenceIndexedComponents.REFERENCED_ENTITY,
									ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
								)
								.withGroupTypeRelatedToEntity(Entities.BRAND)
								.withAttribute(ATTRIBUTE_CODE, String.class, AttributeSchemaEditor::unique)
						)
						.updateVia(session);
					session.upsertEntity(session.createNewEntity(Entities.BRAND, 100));
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 10));
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 11));
				}
			);

			// in the group type index both references resolve to the one group partition, i.e. to the same record -
			// and a reference is never indexed by its group alone, so the per-target partitions see the repeat too
			assertThrows(
				UniqueValueViolationException.class,
				() -> ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.createNewEntity(Entities.PRODUCT, 1)
							.setReference(
								Entities.CATEGORY, 10,
								whichIs -> whichIs.setGroup(Entities.BRAND, 100).setAttribute(ATTRIBUTE_CODE, "X")
							)
							.setReference(
								Entities.CATEGORY, 11,
								whichIs -> whichIs.setGroup(Entities.BRAND, 100).setAttribute(ATTRIBUTE_CODE, "X")
							)
							.upsertVia(session);
					}
				)
			);
		}

		@Test
		@DisplayName("Should name the reference, not internal keys, when two owners repeat a unique reference value")
		void shouldNameTheReferenceWhenTwoOwnersRepeatUniqueValueOnDifferentTargets() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.CATEGORY).updateVia(session);
					session.defineEntitySchema(Entities.PRODUCT)
						.withReferenceToEntity(
							Entities.CATEGORY, Entities.CATEGORY, Cardinality.ZERO_OR_MORE,
							whichIs -> whichIs
								.indexedForFilteringAndPartitioning()
								.withAttribute(ATTRIBUTE_CODE, String.class, AttributeSchemaEditor::unique)
						)
						.updateVia(session);
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 10));
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 11));
					session.createNewEntity(Entities.PRODUCT, 1)
						.setReference(Entities.CATEGORY, 10, whichIs -> whichIs.setAttribute(ATTRIBUTE_CODE, "X"))
						.upsertVia(session);
				}
			);

			// the two values sit in different per-target partitions, so only the type-level index sees both - and its
			// records are partitions, not products, so the message must not present them as primary keys
			final UniqueValueViolationException ex = assertThrows(
				UniqueValueViolationException.class,
				() -> ReferenceIndexingTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.createNewEntity(Entities.PRODUCT, 2)
							.setReference(Entities.CATEGORY, 11, whichIs -> whichIs.setAttribute(ATTRIBUTE_CODE, "X"))
							.upsertVia(session);
					}
				)
			);
			assertEquals(
				"Unique constraint violation: attribute `" + ATTRIBUTE_CODE + "` of reference `" + Entities.CATEGORY +
					"` value `X` is already used by another `" + Entities.CATEGORY + "` reference of an entity `" +
					Entities.PRODUCT + "`!",
				ex.getMessage()
			);
			assertNull(ex.getExistingRecordId());
			assertNull(ex.getNewRecordId());
		}
	}

	@Nested
	@DisplayName("Hierarchy operations")
	class HierarchyOperationsTest {

		@Test
		@DisplayName("Should remove deep structure of hierarchical entity")
		void shouldRemoveDeepStructureOfHierarchicalEntity() {
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session
						.defineEntitySchema(Entities.CATEGORY)
						.withHierarchy()
						.updateVia(session);

					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 1));
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 2));
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 3).setParent(1));
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 4).setParent(1));
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 5).setParent(3));
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 6).setParent(3));

					assertArrayEquals(new int[]{1, 2, 3, 4, 5, 6}, getAllCategories(session));
					session.deleteEntityAndItsHierarchy(Entities.CATEGORY, 3);
					assertArrayEquals(new int[]{1, 2, 4}, getAllCategories(session));
					session.deleteEntityAndItsHierarchy(Entities.CATEGORY, 1);
					assertArrayEquals(new int[]{2}, getAllCategories(session));
				}
			);
		}
	}

	@Nested
	@DisplayName("Cross-reference facet propagation")
	class CrossReferenceFacetPropagationTest {

		/**
		 * Asserts that the facet of `facetReferenceName`/`facetPK` is registered for `ownerPK` in the passed index.
		 *
		 * @param index              the index to inspect - deliberately any index, not only the global one
		 * @param facetReferenceName name of the reference the facet belongs to
		 * @param facetPK            primary key of the faceted entity
		 * @param ownerPK            primary key of the entity owning the reference
		 */
		private void assertFacetPresent(
			@Nonnull EntityIndex index,
			@Nonnull String facetReferenceName,
			int facetPK,
			int ownerPK
		) {
			final FacetReferenceIndex facetReferenceIndex = index.getFacetingEntities().get(facetReferenceName);
			assertNotNull(
				facetReferenceIndex,
				"FacetReferenceIndex for `" + facetReferenceName + "` must exist in " + index.getIndexKey()
			);
			final FacetGroupIndex facetGroupIndex = facetReferenceIndex.getFacetsInGroup(null);
			assertNotNull(facetGroupIndex, "Ungrouped FacetGroupIndex must exist in " + index.getIndexKey());
			final FacetIdIndex facetIdIndex = facetGroupIndex.getFacetIdIndex(facetPK);
			assertNotNull(
				facetIdIndex,
				"FacetIdIndex for facet PK " + facetPK + " must exist in " + index.getIndexKey()
			);
			assertTrue(
				facetIdIndex.getRecords().contains(ownerPK),
				"Entity " + ownerPK + " must be registered as a facet of `" + facetReferenceName + ":" + facetPK +
					"` in " + index.getIndexKey()
			);
		}

		/**
		 * Asserts that no facet of `facetReferenceName` is registered in the passed index at all.
		 *
		 * @param index              the index to inspect
		 * @param facetReferenceName name of the reference that must not be faceted
		 */
		private void assertNoFacetOfReference(@Nonnull EntityIndex index, @Nonnull String facetReferenceName) {
			assertNull(
				index.getFacetingEntities().get(facetReferenceName),
				"Reference `" + facetReferenceName + "` is not faceted and must not be registered in "
					+ index.getIndexKey()
			);
		}

		@Test
		@DisplayName("Should index faceted reference into reduced index of its non-faceted sibling")
		void shouldIndexFacetedReferenceIntoReducedIndexOfNonFacetedSibling() {
			// This pins the cross-reference fan-out for the one entity shape nothing else in the suite covers:
			// an indexed but *non-faceted* reference living next to an indexed *faceted* one. The fan-out is what
			// carries the faceted `category` into the reduced index of the non-faceted `brand`, and it is skipped
			// whenever the mutated reference cannot be faceted at all - so this asserts the skip does not reach
			// the case where the mutated reference *is* faceted.
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.CATEGORY).updateVia(session);
					session.defineEntitySchema(Entities.BRAND).updateVia(session);
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 1));
					session.upsertEntity(session.createNewEntity(Entities.BRAND, 1));

					session
						.defineEntitySchema(Entities.PRODUCT)
						// indexed, but deliberately NOT faceted
						.withReferenceToEntity(
							Entities.BRAND,
							Entities.BRAND,
							Cardinality.ZERO_OR_ONE,
							ReferenceSchemaEditor::indexedForFilteringAndPartitioning
						)
						// indexed AND faceted sibling sitting on the very same entity
						.withReferenceToEntity(
							Entities.CATEGORY,
							Entities.CATEGORY,
							Cardinality.ZERO_OR_MORE,
							whichIs -> whichIs.indexedForFilteringAndPartitioning().faceted()
						)
						.updateVia(session);

					// establish the non-faceted sibling first, so that it is already present in the reference
					// container by the time the faceted reference is inserted and fans out across it
					session.upsertEntity(
						session.createNewEntity(Entities.PRODUCT, 1).setReference(Entities.BRAND, 1)
					);
					session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent())
						.orElseThrow()
						.openForWrite()
						.setReference(Entities.CATEGORY, 1)
						.upsertVia(session);

					final CatalogContract catalog =
						ReferenceIndexingTest.this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
					final EntityCollectionContract productCollection =
						catalog.getCollectionForEntity(Entities.PRODUCT).orElseThrow();

					final EntityIndex brandIndex = getReferencedEntityIndex(productCollection, Entities.BRAND, 1);
					assertNotNull(brandIndex, "Reduced index of the non-faceted `brand` reference must exist");
					// the faceted category must have been propagated into the non-faceted sibling's reduced index
					assertFacetPresent(brandIndex, Entities.CATEGORY, 1, 1);
					// ...while the non-faceted brand itself must not be registered as a facet anywhere
					assertNoFacetOfReference(brandIndex, Entities.BRAND);

					final EntityIndex categoryIndex =
						getReferencedEntityIndex(productCollection, Entities.CATEGORY, 1);
					assertNotNull(categoryIndex, "Reduced index of the faceted `category` reference must exist");
					assertNoFacetOfReference(categoryIndex, Entities.BRAND);

					// the global index keeps the faceted reference and only that one
					final EntityIndex globalIndex = getGlobalIndex(productCollection);
					assertNotNull(globalIndex);
					assertFacetPresent(globalIndex, Entities.CATEGORY, 1, 1);
					assertNoFacetOfReference(globalIndex, Entities.BRAND);
				}
			);
		}

		@Test
		@DisplayName("Should back-fill an existing faceted reference into a later non-faceted sibling's index")
		void shouldBackFillExistingFacetedReferenceIntoLaterNonFacetedSiblingIndex() {
			// The reverse order of the test above, and it exercises a different mechanism. Here the faceted
			// `category` already exists when the non-faceted `brand` is added, so the brand's reduced index is
			// created *after* the facet — and it is `ReferenceIndexMutator#indexAllFacets`, reached from the
			// direct path via `indexAllExistingData`, that has to back-fill the existing category facet into it.
			// That scan is skipped when the entity schema declares no faceted reference at all, so this pins that
			// the skip does not reach the case where one does.
			ReferenceIndexingTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.CATEGORY).updateVia(session);
					session.defineEntitySchema(Entities.BRAND).updateVia(session);
					session.upsertEntity(session.createNewEntity(Entities.CATEGORY, 1));
					session.upsertEntity(session.createNewEntity(Entities.BRAND, 1));

					session
						.defineEntitySchema(Entities.PRODUCT)
						.withReferenceToEntity(
							Entities.BRAND,
							Entities.BRAND,
							Cardinality.ZERO_OR_ONE,
							ReferenceSchemaEditor::indexedForFilteringAndPartitioning
						)
						.withReferenceToEntity(
							Entities.CATEGORY,
							Entities.CATEGORY,
							Cardinality.ZERO_OR_MORE,
							whichIs -> whichIs.indexedForFilteringAndPartitioning().faceted()
						)
						.updateVia(session);

					// faceted reference first - the brand's reduced index does not exist yet
					session.upsertEntity(
						session.createNewEntity(Entities.PRODUCT, 1).setReference(Entities.CATEGORY, 1)
					);
					final CatalogContract catalog =
						ReferenceIndexingTest.this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
					final EntityCollectionContract productCollection =
						catalog.getCollectionForEntity(Entities.PRODUCT).orElseThrow();
					assertNull(
						getReferencedEntityIndex(productCollection, Entities.BRAND, 1),
						"Brand reduced index must not exist before the brand reference is added"
					);

					// adding the non-faceted sibling creates its reduced index, which must be back-filled
					session.getEntity(Entities.PRODUCT, 1, entityFetchAllContent())
						.orElseThrow()
						.openForWrite()
						.setReference(Entities.BRAND, 1)
						.upsertVia(session);

					final EntityIndex brandIndex = getReferencedEntityIndex(productCollection, Entities.BRAND, 1);
					assertNotNull(brandIndex, "Reduced index of the non-faceted `brand` reference must exist");
					assertFacetPresent(brandIndex, Entities.CATEGORY, 1, 1);
					assertNoFacetOfReference(brandIndex, Entities.BRAND);
				}
			);
		}
	}
}
