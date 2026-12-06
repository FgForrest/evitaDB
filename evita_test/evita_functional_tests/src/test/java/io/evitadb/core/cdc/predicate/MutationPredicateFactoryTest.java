/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.core.cdc.predicate;

import io.evitadb.api.requestResponse.cdc.CaptureArea;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureCriteria;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCaptureCriteria;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCaptureRequest;
import io.evitadb.api.requestResponse.cdc.DataSite;
import io.evitadb.api.requestResponse.cdc.HostSystemEvent;
import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.api.requestResponse.cdc.SchemaSite;
import io.evitadb.api.requestResponse.cdc.SystemCaptureArea;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.parent.SetParentMutation;
import io.evitadb.api.requestResponse.mutation.MutationPredicate;
import io.evitadb.api.requestResponse.mutation.MutationPredicateContext;
import io.evitadb.api.requestResponse.mutation.StreamDirection;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.dataType.ContainerType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.CDC;

/**
 * This test class verifies the functionality of the {@link MutationPredicateFactory} which is responsible for creating
 * predicate chains that filter mutations based on various criteria.
 *
 * The tests cover the following scenarios:
 * - Creating predicates for forward and reverse change catalog capture
 * - Creating predicates based on specific criteria (area, site)
 * - Creating predicates with version and index constraints
 * - Testing the behavior of combined predicates (AND, OR)
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@DisplayName("MutationPredicateFactory should")
@Tag(ENGINE)
@Tag(CDC)
class MutationPredicateFactoryTest {

    /**
     * Tests the {@link MutationPredicateFactory#createChangeCatalogCapturePredicate(ChangeCatalogCaptureRequest, UUID)} method
     * with a request that specifies a version.
     *
     * Verifies that the created predicate correctly filters mutations based on the specified version.
     */
    @Test
    @DisplayName("create predicate that filters mutations by version")
    void shouldCreateChangeCatalogCapturePredicateWithVersion() {
        // Create a request with a specific version
        ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder()
            .sinceVersion(100L)
            .content(ChangeCaptureContent.HEADER)
            .build();

        // Create the predicate
        MutationPredicate predicate = MutationPredicateFactory.createChangeCatalogCapturePredicate(request, null);

        // Verify the predicate is not null
        assertNotNull(predicate);

        // Create a transaction mutation with version 101
        TransactionMutation mutation = new TransactionMutation(
            UUID.randomUUID(), 101L, 10, 100L, OffsetDateTime.now()
        );

        // The predicate should accept mutations with version > 100
	    predicate.getContext().setVersion(mutation.getVersion(), mutation.getMutationCount(), mutation.getCommitTimestamp());
        assertTrue(predicate.test(mutation));

        // Create a transaction mutation with version 99
        TransactionMutation olderMutation = new TransactionMutation(
            UUID.randomUUID(), 99L, 10, 100L, OffsetDateTime.now()
        );

        // The predicate should reject mutations with version < 100
	    predicate.getContext().setVersion(olderMutation.getVersion(), olderMutation.getMutationCount(), mutation.getCommitTimestamp());
        assertFalse(predicate.test(olderMutation));
    }

    /**
     * Tests the {@link MutationPredicateFactory#createChangeCatalogCapturePredicate(ChangeCatalogCaptureRequest, UUID)} method
     * with a request that specifies both version and index.
     *
     * Verifies that the created predicate correctly filters mutations based on both version and index.
     */
    @Test
    @DisplayName("create predicate that filters mutations by version and index")
    void shouldCreateChangeCatalogCapturePredicateWithVersionAndIndex() {
        // Create a request with a specific version and index
        ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder()
            .sinceVersion(100L)
            .sinceIndex(5)
            .content(ChangeCaptureContent.HEADER)
            .build();

        // Create the predicate
        MutationPredicate predicate = MutationPredicateFactory.createChangeCatalogCapturePredicate(request, null);

        // Verify the predicate is not null
        assertNotNull(predicate);

		// create work mutation
	    EntityUpsertMutation entityMutation = new EntityUpsertMutation("product", 1, EntityExistence.MAY_EXIST);

	    // Create a transaction mutation with version 99
	    // The context will track the index as mutations are processed
	    TransactionMutation olderMutation = new TransactionMutation(
		    UUID.randomUUID(), 99L, 5, 100L, OffsetDateTime.now()
	    );

	    // The predicate should reject mutations with version = 100 and index < 5
	    assertFalse(predicate.test(olderMutation));

	    for (int i = 0; i < 5; i++) {
	        // The predicate should reject all mutations in this transaction
		    assertFalse(predicate.test(entityMutation));
	    }

        // Create a transaction mutation with version 100
        // The context will track the index as mutations are processed
        TransactionMutation correctTransaction = new TransactionMutation(
            UUID.randomUUID(), 100L, 10, 100L, OffsetDateTime.now()
        );

	    // The predicate should reject transaction mutation with correct version (bad index)
	    predicate.getContext()  .setVersion(correctTransaction.getVersion(), correctTransaction.getMutationCount(), correctTransaction.getCommitTimestamp());
	    assertFalse(predicate.test(correctTransaction));
        for (int i = 0; i < 4; i++) {
	        // The predicate should reject mutations with version = 100 and index < 5
	        predicate.getContext().advance();
	        assertFalse(predicate.test(entityMutation));
        }

		// but the fifth and subsequent mutations should be accepted
	    for (int i = 0; i < 5; i++) {
		    predicate.getContext().advance();
		    assertTrue(predicate.test(entityMutation));
	    }

        // Create a transaction mutation with version 101
        TransactionMutation newerMutation = new TransactionMutation(
            UUID.randomUUID(), 101L, 10, 100L, OffsetDateTime.now()
        );

        // The predicate should accept mutations with version > 100 regardless of index
	    predicate.getContext().setVersion(newerMutation.getVersion(), newerMutation.getMutationCount(), newerMutation.getCommitTimestamp());
        assertTrue(predicate.test(newerMutation));
    }

	/**
	 * Tests the {@link MutationPredicateFactory#createReversedChangeCatalogCapturePredicate(ChangeCatalogCaptureRequest, UUID)} method
	 * with a request that specifies both version and index.
	 *
	 * Verifies that the created predicate correctly filters mutations in reverse order based on both version and index.
	 */
	@Test
	@DisplayName("create reversed predicate that filters mutations by version and index")
	void shouldCreateReversedChangeCatalogCapturePredicateWithVersionAndIndex() {
		// Create a request with a specific version and index
		ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder()
			.sinceVersion(100L)
			.sinceIndex(5)
			.content(ChangeCaptureContent.HEADER)
			.build();

		// Create the predicate
		MutationPredicate predicate = MutationPredicateFactory.createReversedChangeCatalogCapturePredicate(request, null);

		// Verify the predicate is not null
		assertNotNull(predicate);

		// create work mutation
		EntityUpsertMutation entityMutation = new EntityUpsertMutation("product", 1, EntityExistence.MAY_EXIST);

		// Create a transaction mutation with version 101
		TransactionMutation newerMutation = new TransactionMutation(
			UUID.randomUUID(), 101L, 10, 100L, OffsetDateTime.now()
		);

		// The predicate should reject mutations with version > 100 regardless of index
		predicate.getContext().setVersion(newerMutation.getVersion(), newerMutation.getMutationCount(), newerMutation.getCommitTimestamp());
		assertFalse(predicate.test(newerMutation));
		for (int i = 0; i < 10; i++) {
			predicate.getContext().advance();
			// The predicate should reject all mutations in this transaction
			assertFalse(predicate.test(entityMutation));
		}

		// Create a transaction mutation with version 100
		TransactionMutation correctTransaction = new TransactionMutation(
			UUID.randomUUID(), 100L, 10, 100L, OffsetDateTime.now()
		);

		// The predicate should accept transaction mutation with correct version
		predicate.getContext().setVersion(correctTransaction.getVersion(), correctTransaction.getMutationCount(), correctTransaction.getCommitTimestamp());
		assertTrue(predicate.test(correctTransaction));
		for (int i = 0; i < 5; i++) {
			predicate.getContext().advance();
			// The predicate should reject mutations with version = 100 and index < 5
			assertFalse(predicate.test(entityMutation));
		}
		// but the fifth and subsequent mutations should be rejected
		for (int i = 0; i < 5; i++) {
			predicate.getContext().advance();
			assertTrue(predicate.test(entityMutation));
		}

		// Create a transaction mutation with version 99
		// The context will track the index as mutations are processed
		TransactionMutation olderMutation = new TransactionMutation(
			UUID.randomUUID(), 99L, 10, 100L, OffsetDateTime.now()
		);

		// The predicate should accept mutations with version < 100 regardless of index
		predicate.getContext().setVersion(olderMutation.getVersion(), olderMutation.getMutationCount(), olderMutation.getCommitTimestamp());
		assertTrue(predicate.test(olderMutation));
		for (int i = 0; i < 10; i++) {
			predicate.getContext().advance();
			// The predicate should accept all mutations in this transaction
			assertTrue(predicate.test(entityMutation));
		}
	}

    /**
     * Tests the {@link MutationPredicateFactory#createReversedChangeCatalogCapturePredicate(ChangeCatalogCaptureRequest, UUID)} method
     * with a request that specifies a version.
     *
     * Verifies that the created predicate correctly filters mutations in reverse order based on the specified version.
     */
   	@Test
   	@DisplayName("create reversed predicate for catalog capture")
   	void shouldCreateReversedChangeCatalogCapturePredicate() {
        // Create a request with a specific version
        ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder()
            .sinceVersion(100L)
            .content(ChangeCaptureContent.HEADER)
            .build();

        // Create the predicate
        MutationPredicate predicate = MutationPredicateFactory.createReversedChangeCatalogCapturePredicate(request, null);

        // Verify the predicate is not null
        assertNotNull(predicate);

        // Create a transaction mutation with version 99
        TransactionMutation mutation = new TransactionMutation(
            UUID.randomUUID(), 99L, 10, 100L, OffsetDateTime.now()
        );

        // The predicate should accept mutations with version < 100 in reverse order
        assertTrue(predicate.test(mutation));

        // Create a transaction mutation with version 101
        TransactionMutation newerMutation = new TransactionMutation(
            UUID.randomUUID(), 101L, 10, 100L, OffsetDateTime.now()
        );

        // The predicate should reject mutations with version > 100 in reverse order
	    predicate.getContext().setVersion(newerMutation.getVersion(), newerMutation.getMutationCount(), newerMutation.getCommitTimestamp());
        assertFalse(predicate.test(newerMutation));
    }

	/**
     * Tests the {@link MutationPredicateFactory#createCriteriaPredicate(ChangeCatalogCaptureCriteria, MutationPredicateContext)} method
     * with criteria that specifies a schema area.
     *
     * Verifies that the created predicate correctly filters mutations based on the schema area.
     */
    @Test
    @DisplayName("create criteria predicate for schema area")
    void shouldCreateCriteriaPredicateForSchemaArea() {
        // Create a context
        MutationPredicateContext context = new MutationPredicateContext(StreamDirection.FORWARD);

        // Create criteria for schema area
        ChangeCatalogCaptureCriteria criteria = ChangeCatalogCaptureCriteria.builder()
            .area(CaptureArea.SCHEMA)
            .site(SchemaSite.builder()
                .entityType("product")
                .operation(Operation.UPSERT)
                .build())
            .build();

        // Create the predicate
        MutationPredicate predicate = MutationPredicateFactory.createCriteriaPredicate(criteria, context);

        // Verify the predicate is not null
        assertNotNull(predicate);

	    final CreateAttributeSchemaMutation attributeCreation = new CreateAttributeSchemaMutation(
			"name", null, null, null,
		    true, false, false, false, false,
		    String.class, null, 0
	    );

	    // Create a matching schema mutation for product entity type
	    ModifyEntitySchemaMutation matchingMutation = new ModifyEntitySchemaMutation(
		    "product",
		    attributeCreation
	    );

	    // Create a non-matching schema mutation for different entity type
	    ModifyEntitySchemaMutation wrongTypeMutation = new ModifyEntitySchemaMutation(
		    "category",
		    attributeCreation
	    );

		// The capture traversal sets the collection scope before applying the predicate.
		context.setEntityType(matchingMutation.getName());
		assertTrue(predicate.test(matchingMutation));
		context.setEntityType(wrongTypeMutation.getName());
		assertFalse(predicate.test(wrongTypeMutation));
    }

	/**
	 * Tests that a schema criterion for an entity type reads the collection scope the capture traversal assigned and
	 * neither derives it from the tested mutation nor clears it.
	 */
	@Test
	@DisplayName("match the assigned schema collection scope without changing it")
	void shouldMatchSchemaScopeWithoutChangingIt() {
		final MutationPredicateContext context = new MutationPredicateContext(StreamDirection.FORWARD);
		final MutationPredicate predicate = MutationPredicateFactory.createCriteriaPredicate(
			ChangeCatalogCaptureCriteria.builder()
				.area(CaptureArea.SCHEMA)
				.site(SchemaSite.builder().entityType("product").build())
				.build(),
			context
		);
		final ModifyCatalogSchemaDescriptionMutation catalogMutation =
			new ModifyCatalogSchemaDescriptionMutation("Catalog description");
		final ModifyEntitySchemaMutation productMutation = new ModifyEntitySchemaMutation("product");

		context.setEntityType("product");
		final boolean catalogMutationMatchesProductScope = predicate.test(catalogMutation);
		final String scopeAfterCatalogMutation = context.getEntityType();
		context.resetEntityType();
		final boolean productMutationMatchesCatalogScope = predicate.test(productMutation);

		assertTrue(catalogMutationMatchesProductScope);
		assertEquals("product", scopeAfterCatalogMutation);
		assertFalse(productMutationMatchesCatalogScope);
		assertNull(context.getEntityType());
	}

	/**
	 * Checks that a schema wrapper is filtered by its collection name and its children are filtered separately, for
	 * the one-name and the two-name filter.
	 */
	@ParameterizedTest(name = "include second name = {0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("match schema wrappers by their own container name")
	void shouldMatchSchemaWrapperByItsOwnContainerName(boolean includeSecondName) {
		final String[] names = includeSecondName ? new String[]{"description", "other"} : new String[]{"description"};
		final MutationPredicate predicate = MutationPredicateFactory.createCriteriaPredicate(
			ChangeCatalogCaptureCriteria.builder()
				.schemaArea(site -> site.containerName(names))
				.build(),
			new MutationPredicateContext(StreamDirection.FORWARD)
		);
		final ModifyAttributeSchemaDescriptionMutation child =
			new ModifyAttributeSchemaDescriptionMutation("description", "Full text");

		assertAll(
			() -> assertTrue(predicate.test(child), "The matching child passes independently"),
			() -> assertFalse(predicate.test(new ModifyEntitySchemaMutation("Product", child))),
			() -> assertEquals(
				includeSecondName,
				predicate.test(new ModifyEntitySchemaMutation("other")),
				"The wrapper named by the second name passes only when that name is listed"
			)
		);
	}

    /**
     * Tests the {@link MutationPredicateFactory#createCriteriaPredicate(ChangeCatalogCaptureCriteria, MutationPredicateContext)} method
     * with criteria that specifies a data area.
     *
     * Verifies that the created predicate correctly filters mutations based on the data area.
     */
    @Test
    @DisplayName("create criteria predicate for data area")
    void shouldCreateCriteriaPredicateForDataArea() {
        // Create a context
        MutationPredicateContext context = new MutationPredicateContext(StreamDirection.FORWARD);

        // Create criteria for data area
        ChangeCatalogCaptureCriteria criteria = ChangeCatalogCaptureCriteria.builder()
            .area(CaptureArea.DATA)
            .site(DataSite.builder()
                .entityType("product")
                .entityPrimaryKey(1)
                .operation(Operation.UPSERT)
                .build())
            .build();

        // Create the predicate
        MutationPredicate predicate = MutationPredicateFactory.createCriteriaPredicate(criteria, context);

        // Verify the predicate is not null
        assertNotNull(predicate);

	    // Create a matching mutation for product entity type with ID 1
	    final EntityUpsertMutation matchingMutation = new EntityUpsertMutation("product", 1, EntityExistence.MAY_EXIST);

	    // Create a non-matching mutation with different entity type
	    final EntityUpsertMutation wrongTypeMutation = new EntityUpsertMutation("category", 1, EntityExistence.MAY_EXIST);

	    // Create a non-matching mutation with different primary key
	    final EntityUpsertMutation wrongIdMutation = new EntityUpsertMutation("product", 2, EntityExistence.MAY_EXIST);

	    // The predicate should accept mutations matching the criteria
	    assertTrue(predicate.test(matchingMutation));
	    // The predicate should reject mutations with wrong entity type
	    assertFalse(predicate.test(wrongTypeMutation));
	    // The predicate should reject mutations with wrong primary key
	    assertFalse(predicate.test(wrongIdMutation));
    }

	/**
	 * Checks exact matching and upsert admission independently for the one-name and two-name filters, and that the
	 * second name of the two-name filter is matched too.
	 */
	@ParameterizedTest(name = "include second name = {0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("match data mutations by exact name or through a matching local mutation")
	void shouldMatchDataContainersByExactName(boolean includeSecondName) {
		final String[] names = includeSecondName ? new String[]{"description", "other"} : new String[]{"description"};
		final MutationPredicate predicate = MutationPredicateFactory.createCriteriaPredicate(
			ChangeCatalogCaptureCriteria.builder()
				.dataArea(site -> site.containerName(names))
				.build(),
			new MutationPredicateContext(StreamDirection.FORWARD)
		);
		final UpsertAttributeMutation exact = new UpsertAttributeMutation("description", "Full text");
		final UpsertAttributeMutation substring = new UpsertAttributeMutation("desc", "Short text");
		final UpsertAttributeMutation second = new UpsertAttributeMutation("other", "Other text");
		final SetParentMutation placement = new SetParentMutation(1);

		assertAll(
			() -> assertTrue(predicate.test(exact), "The exact name passes"),
			() -> assertEquals(includeSecondName, predicate.test(second), "The second name passes only when listed"),
			() -> assertEquals(
				includeSecondName,
				predicate.test(new EntityUpsertMutation("Product", 2, EntityExistence.MAY_EXIST, substring, second)),
				"The upsert with a local mutation of the second name passes only when that name is listed"
			),
			() -> assertFalse(predicate.test(substring), "The substring is rejected"),
			() -> assertTrue(
				predicate.test(new EntityUpsertMutation("Product", 2, EntityExistence.MAY_EXIST, substring, exact)),
				"The upsert with a matching local mutation passes"
			),
			() -> assertFalse(
				predicate.test(new EntityUpsertMutation("Product", 2, EntityExistence.MAY_EXIST, substring, placement)),
				"The upsert without a matching local mutation is rejected"
			),
			() -> assertFalse(predicate.test(placement), "The unnamed local mutation is rejected")
		);
	}

    /**
     * Tests the {@link MutationPredicateFactory#createPredicateUsingComparator(UUID, Long, Integer, ChangeCatalogCaptureCriteria[], Comparator, Comparator, StreamDirection)}
     * method with an array of criteria.
     *
     * Verifies that the created predicate correctly combines multiple criteria with OR logic.
     */
    @Test
    @DisplayName("create predicate combining multiple criteria with OR logic")
    void shouldCreatePredicateUsingComparatorWithCriteriaArray() {
        // Create criteria for data area with PK 1
	    ChangeCatalogCaptureCriteria dataCriteria1 = ChangeCatalogCaptureCriteria.builder()
		    .area(CaptureArea.DATA)
		    .site(DataSite.builder()
			    .entityType("product")
			    .entityPrimaryKey(1)
			    .operation(Operation.UPSERT)
			    .build())
		    .build();

	    // Create criteria for data area with PK 2
	    ChangeCatalogCaptureCriteria dataCriteria2 = ChangeCatalogCaptureCriteria.builder()
		    .area(CaptureArea.DATA)
		    .site(DataSite.builder()
			    .entityType("product")
			    .entityPrimaryKey(2)
			    .operation(Operation.UPSERT)
			    .build())
		    .build();

        // Create the predicate with both criteria
        MutationPredicate predicate = MutationPredicateFactory.createPredicateUsingComparator(
			null, null, null,
            new ChangeCatalogCaptureCriteria[]{dataCriteria2, dataCriteria1},
            Comparator.naturalOrder(), Comparator.naturalOrder(),
	        StreamDirection.FORWARD
        );

	    // Create a matching data mutation 1
	    final EntityUpsertMutation dataMutation1 = new EntityUpsertMutation("product", 1, EntityExistence.MAY_EXIST);
	    // Create a matching data mutation 2
	    final EntityUpsertMutation dataMutation2 = new EntityUpsertMutation("product", 2, EntityExistence.MAY_EXIST);
	    // Create a non-matching data mutation 3
	    final EntityUpsertMutation dataMutation3 = new EntityUpsertMutation("product", 3, EntityExistence.MAY_EXIST);
	    // Create a non-matching mutation
	    final EntityUpsertMutation wrongMutation = new EntityUpsertMutation("category", 2, EntityExistence.MAY_EXIST);

	    // The predicate should accept mutations matching data criteria with PK 1 or 2
	    assertTrue(predicate.test(dataMutation1));
	    assertTrue(predicate.test(dataMutation2));
	    // The predicate should reject mutations not matching data criteria
	    assertFalse(predicate.test(dataMutation3));
	    // The predicate should reject mutations not matching any criteria
	    assertFalse(predicate.test(wrongMutation));

    }

    /**
     * Tests the {@link MutationPredicateFactory#createPredicateUsingComparator(UUID, Long, Integer, ChangeCatalogCaptureCriteria[], Comparator, Comparator, StreamDirection)}
     * method with null criteria.
     *
     * Verifies that the created predicate is a TruePredicate that accepts all mutations.
     */
    @Test
    @DisplayName("create true predicate when criteria is null")
    void shouldCreatePredicateUsingComparatorWithNullCriteria() {
        // Create the predicate with null criteria
        MutationPredicate predicate = MutationPredicateFactory.createPredicateUsingComparator(
			null, null, null, null,
	        Comparator.naturalOrder(), Comparator.naturalOrder(),
	        StreamDirection.FORWARD
        );

        // Verify the predicate is not null
        assertNotNull(predicate);

        // Create a transaction mutation
        TransactionMutation mutation = new TransactionMutation(
            UUID.randomUUID(), 100L, 10, 100L, OffsetDateTime.now()
        );

        // The predicate should accept all mutations (TruePredicate)
        assertTrue(predicate.test(mutation));
    }

    /**
     * Tests the {@link MutationPredicateFactory#createChangeCatalogCapturePredicate(ChangeCatalogCaptureRequest, UUID)} method
     * with a request that specifies criteria.
     *
     * Verifies that the created predicate correctly filters mutations based on the specified criteria.
     */
    @Test
    @DisplayName("create predicate that filters mutations by criteria")
    void shouldCreateChangeCatalogCapturePredicateWithCriteria() {
        // Create criteria for schema area
        ChangeCatalogCaptureCriteria dataCriteria = ChangeCatalogCaptureCriteria.builder()
            .area(CaptureArea.DATA)
            .site(DataSite.builder()
                .entityType("product")
                .operation(Operation.UPSERT)
	            .entityPrimaryKey(1)
                .containerType(ContainerType.ATTRIBUTE)
                .build())
            .build();

        // Create a request with criteria
        ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder()
            .sinceVersion(100L)
            .content(ChangeCaptureContent.HEADER)
            .criteria(dataCriteria)
            .build();

        // Create the predicate
        MutationPredicate predicate = MutationPredicateFactory.createChangeCatalogCapturePredicate(request, null);

        // Verify the predicate is not null
        assertNotNull(predicate);
    }

	/**
	 * G6: the host-event predicate produced by
	 * {@link MutationPredicateFactory#createHostEventPredicate(ChangeSystemCaptureRequest)} must
	 * accept a {@link HostSystemEvent.CatalogSchemaUpdated} when the request opts into the HOST
	 * area. The predicate is variant-agnostic — it returns the same boolean for every
	 * `HostSystemEvent` subtype — but locking down the new variant explicitly guards against a
	 * future regression where a variant-specific dispatch path could be introduced and the new
	 * record forgotten.
	 */
	@Test
	@DisplayName("match CatalogSchemaUpdated when criteria opts into HOST area")
	void shouldMatchCatalogSchemaUpdatedWithHostAreaPredicate() {
		final ChangeSystemCaptureRequest request = new ChangeSystemCaptureRequest(
			null, null,
			new ChangeSystemCaptureCriteria[] { new ChangeSystemCaptureCriteria(SystemCaptureArea.HOST) },
			ChangeCaptureContent.BODY
		);

		final Predicate<HostSystemEvent> predicate = MutationPredicateFactory.createHostEventPredicate(request);
		final HostSystemEvent.CatalogSchemaUpdated event =
			new HostSystemEvent.CatalogSchemaUpdated("g6Catalog", 7, 99L);

		assertNotNull(predicate);
		assertTrue(
			predicate.test(event),
			"HOST-area request must accept CatalogSchemaUpdated host events"
		);
	}

	/**
	 * G6: a request opting into the ENGINE area only must REJECT every host event
	 * including the new {@link HostSystemEvent.CatalogSchemaUpdated} variant. This is the
	 * symmetric guard for the host-event predicate's "opt-in required" contract — the legacy
	 * engine-only flow must not silently start delivering host events.
	 */
	@Test
	@DisplayName("not match CatalogSchemaUpdated when criteria opts into ENGINE area only")
	void shouldNotMatchCatalogSchemaUpdatedWithEngineAreaPredicate() {
		final ChangeSystemCaptureRequest request = new ChangeSystemCaptureRequest(
			null, null,
			new ChangeSystemCaptureCriteria[] { new ChangeSystemCaptureCriteria(SystemCaptureArea.ENGINE) },
			ChangeCaptureContent.BODY
		);

		final Predicate<HostSystemEvent> predicate = MutationPredicateFactory.createHostEventPredicate(request);
		final HostSystemEvent.CatalogSchemaUpdated event =
			new HostSystemEvent.CatalogSchemaUpdated("g6Catalog", 7, 99L);

		assertFalse(
			predicate.test(event),
			"ENGINE-only request must reject CatalogSchemaUpdated host events"
		);
	}
}
