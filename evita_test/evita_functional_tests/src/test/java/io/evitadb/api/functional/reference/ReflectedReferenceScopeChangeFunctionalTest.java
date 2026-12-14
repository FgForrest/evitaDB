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
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.ApplyDeltaAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.AttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies that an upsert changing the scope of a product and an attribute of its existing reference leaves both ends
 * of the reflected reference with the same values as the same upsert without the scope change, in both directions,
 * and that a mirror recreated by the scope change carries the attribute edited in the same upsert.
 */
@DisplayName("A reference attribute changed together with a scope change reaches the reflected reference")
@Tag(CONTRACT)
@Tag(REFERENCE)
class ReflectedReferenceScopeChangeFunctionalTest implements EvitaTestSupport {

	private static final String ENTITY_PRODUCT = "product";
	private static final String ENTITY_BRAND = "brand";
	private static final String REFERENCE_BRAND = "brand";
	private static final String REFLECTION_PRODUCTS = "products";
	private static final String CONTROL_CATALOG = "control";
	private static final String ATTRIBUTE_WEIGHT = "weight";
	private static final Scope[] ALL_SCOPES = {Scope.LIVE, Scope.ARCHIVED};
	private static final int PRODUCT_PK = 1;
	private static final int BRAND_PK = 10;
	private static final int NEW_BRAND_PK = 11;
	private static final int INSERTED_WEIGHT = 13;
	private static final int DEFAULT_WEIGHT = 5;

	/**
	 * Provides each attribute change in both catalog states and both scope directions, with the expected weights of
	 * the existing and new rows. Each row holds the catalog state, the scope the product starts in, the change label,
	 * the schema default of `weight` (or null), the mutation applied to the existing reference (or null), the weight
	 * expected on the existing reference afterwards, and the weight set explicitly on the new reference (or null when
	 * it takes the default).
	 *
	 * @return the attribute mutations, schema defaults and expected owner and reflected weights
	 */
	@Nonnull
	static Stream<Arguments> attributeChanges() {
		return Stream.of(CatalogState.WARMING_UP, CatalogState.ALIVE).flatMap(
			state -> Stream.of(Scope.LIVE, Scope.ARCHIVED).flatMap(
				initialScope -> Stream.of(
					Arguments.of(
						state, initialScope, "delta", DEFAULT_WEIGHT,
						new ApplyDeltaAttributeMutation<>(ATTRIBUTE_WEIGHT, 3), 10, null
					),
					Arguments.of(
						state, initialScope, "upsert", DEFAULT_WEIGHT,
						new UpsertAttributeMutation(ATTRIBUTE_WEIGHT, 12), 12, INSERTED_WEIGHT
					),
					Arguments.of(
						state, initialScope, "removal", null,
						new RemoveAttributeMutation(ATTRIBUTE_WEIGHT), null, INSERTED_WEIGHT
					),
					Arguments.of(
						state, initialScope, "removal with default", DEFAULT_WEIGHT,
						new RemoveAttributeMutation(ATTRIBUTE_WEIGHT), DEFAULT_WEIGHT, null
					),
					Arguments.of(state, initialScope, "insertion only", DEFAULT_WEIGHT, null, 7, INSERTED_WEIGHT)
				)
			)
		);
	}

	/**
	 * Provides the edits applied to the existing reference while the restore recreates its mirror, in both catalog
	 * states. Each row holds the catalog state, the change label, the mutation and the weight both ends must hold.
	 *
	 * @return the attribute mutations and the expected weights
	 */
	@Nonnull
	static Stream<Arguments> editsOfRecreatedMirror() {
		return Stream.of(CatalogState.WARMING_UP, CatalogState.ALIVE).flatMap(
			state -> Stream.of(
				Arguments.of(state, "delta", new ApplyDeltaAttributeMutation<>(ATTRIBUTE_WEIGHT, 3), 10),
				Arguments.of(state, "upsert", new UpsertAttributeMutation(ATTRIBUTE_WEIGHT, 12), 12)
			)
		);
	}

	/**
	 * Compares a scope-changing upsert against an upsert that leaves the scope alone, including the newly inserted
	 * reference and its single mirror. Checks both entity bodies before and after a restart.
	 *
	 * @param state catalog state during the upsert
	 * @param initialScope scope the product has before the upsert; the upsert moves it to the other scope
	 * @param change description of the attribute mutation
	 * @param defaultWeight schema default for the weight, if any
	 * @param attributeMutation mutation applied to the existing reference, if any
	 * @param expectedWeight expected weight after updating the existing reference
	 * @param explicitNewWeight weight explicitly set on the new reference, or null to use the default
	 * @throws AssertionError if the scope, reference counts or attribute values differ from expectations
	 */
	@ParameterizedTest(name = "{0}, {1}, {2}")
	@MethodSource("attributeChanges")
	@DisplayName("both ends of the reflected reference match the same upsert without the scope change")
	void shouldMatchControlWhenScopeChangeAlsoUpdatesReflectedReferences(
		@Nonnull CatalogState state,
		@Nonnull Scope initialScope,
		@Nonnull String change,
		@Nullable Integer defaultWeight,
		@Nullable AttributeMutation attributeMutation,
		@Nullable Integer expectedWeight,
		@Nullable Integer explicitNewWeight
	) {
		final Scope targetScope = initialScope == Scope.LIVE ? Scope.ARCHIVED : Scope.LIVE;
		final TestPaths paths = createTestPaths(
			"reflectedReferenceScope_" + state + "_" + initialScope + "_" + change.replace(' ', '_')
		);
		final Integer expectedNewWeight = explicitNewWeight == null ? defaultWeight : explicitNewWeight;
		final List<Integer> expected = Arrays.asList(
			expectedWeight, expectedNewWeight, expectedWeight, expectedNewWeight
		);
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		final List<Executable> checks = new ArrayList<>();
		try {
			try (final Evita evita = new Evita(configuration)) {
				for (final String catalog : List.of(TEST_CATALOG, CONTROL_CATALOG)) {
					evita.defineCatalog(catalog);
					evita.updateCatalog(catalog, session -> {
						setUpCatalog(session, defaultWeight, ALL_SCOPES);
						session.createNewEntity(ENTITY_BRAND, NEW_BRAND_PK).upsertVia(session);
						session.getEntity(ENTITY_PRODUCT, PRODUCT_PK, entityFetchAllContent()).orElseThrow()
							.openForWrite().setReference(REFERENCE_BRAND, BRAND_PK,
								ref -> ref.setAttribute(ATTRIBUTE_WEIGHT, 7)).upsertVia(session);
						if (initialScope == Scope.ARCHIVED) {
							session.archiveEntity(ENTITY_PRODUCT, PRODUCT_PK);
						}
						if (state == CatalogState.ALIVE) {
							session.goLiveAndClose();
						}
					});
					evita.updateCatalog(catalog, session -> {
						final List<LocalMutation<?, ?>> mutations = new ArrayList<>();
						if (catalog.equals(TEST_CATALOG)) {
							mutations.add(new SetEntityScopeMutation(targetScope));
						}
						final ReferenceKey newReference = explicitNewWeight == null ?
							new ReferenceKey(REFERENCE_BRAND, NEW_BRAND_PK) :
							new ReferenceKey(REFERENCE_BRAND, NEW_BRAND_PK, -1);
						mutations.add(new InsertReferenceMutation(newReference));
						if (explicitNewWeight != null) {
							mutations.add(new ReferenceAttributeMutation(
								newReference, new UpsertAttributeMutation(ATTRIBUTE_WEIGHT, explicitNewWeight)
							));
						}
						if (attributeMutation != null) {
							mutations.add(new ReferenceAttributeMutation(
								new ReferenceKey(REFERENCE_BRAND, BRAND_PK), attributeMutation
							));
						}
						session.upsertEntity(new EntityUpsertMutation(ENTITY_PRODUCT, PRODUCT_PK,
							EntityExistence.MUST_EXIST, mutations.toArray(LocalMutation[]::new)));
					});
				}
				recordReflectedReferences(evita, "in memory", expected, initialScope, targetScope, checks);
			}
			try (final Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				recordReflectedReferences(evita, "after restart", expected, initialScope, targetScope, checks);
			}
		} finally {
			cleanupTestPaths(paths);
		}
		assertAll(checks);
	}

	/**
	 * Restores an archived product whose reflection is indexed only in the live scope, so the restore recreates the
	 * mirror the archive discarded, and edits the attribute of the reference in the same upsert. The recreated mirror
	 * must carry the edited value, applied once. Checks both entity bodies before and after a restart.
	 *
	 * @param state catalog state during the upsert
	 * @param change description of the attribute mutation
	 * @param attributeMutation mutation applied to the existing reference
	 * @param expectedWeight weight both ends must hold after the restore
	 * @throws AssertionError if the mirror exists before the restore, or the scope or weights differ afterwards
	 */
	@ParameterizedTest(name = "{0}, {1}")
	@MethodSource("editsOfRecreatedMirror")
	@DisplayName("a mirror recreated by the restore carries the attribute edited in the same upsert")
	void shouldRecreateMirrorWithEditedValueWhenRestoreAlsoUpdatesReference(
		@Nonnull CatalogState state,
		@Nonnull String change,
		@Nonnull AttributeMutation attributeMutation,
		int expectedWeight
	) {
		final TestPaths paths = createTestPaths("reflectedReferenceRecreated_" + state + "_" + change);
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		final List<Executable> checks = new ArrayList<>(8);
		try {
			try (final Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					setUpCatalog(session, DEFAULT_WEIGHT, Scope.LIVE);
					session.getEntity(ENTITY_PRODUCT, PRODUCT_PK, entityFetchAllContent()).orElseThrow()
						.openForWrite().setReference(REFERENCE_BRAND, BRAND_PK,
							ref -> ref.setAttribute(ATTRIBUTE_WEIGHT, 7)).upsertVia(session);
					session.archiveEntity(ENTITY_PRODUCT, PRODUCT_PK);
					if (state == CatalogState.ALIVE) {
						session.goLiveAndClose();
					}
				});
				final int mirrorsBeforeRestore = evita.queryCatalog(TEST_CATALOG, session -> {
					return session.getEntity(ENTITY_BRAND, BRAND_PK, ALL_SCOPES, entityFetchAllContent())
						.orElseThrow().getReferences(REFLECTION_PRODUCTS).size();
				});
				checks.add(() -> assertEquals(0, mirrorsBeforeRestore, "mirrors of the archived product"));
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.upsertEntity(new EntityUpsertMutation(ENTITY_PRODUCT, PRODUCT_PK,
						EntityExistence.MUST_EXIST,
						new SetEntityScopeMutation(Scope.LIVE),
						new ReferenceAttributeMutation(new ReferenceKey(REFERENCE_BRAND, BRAND_PK), attributeMutation)
					));
				});
				recordRecreatedMirror(evita, "in memory", expectedWeight, checks);
			}
			try (final Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				recordRecreatedMirror(evita, "after restart", expectedWeight, checks);
			}
		} finally {
			cleanupTestPaths(paths);
		}
		assertAll(checks);
	}

	/**
	 * Records comparisons for the given lifecycle stage.
	 *
	 * @param evita engine holding both catalogs
	 * @param stage lifecycle stage included in assertion messages
	 * @param expected weights expected in both catalogs: the existing and the new owner reference, then their mirrors
	 * @param initialScope scope the control catalog keeps the product in
	 * @param targetScope scope the scope-changing upsert moves the product to
	 * @param checks assertions to run after both stages
	 * @throws AssertionError if the scope or reference counts differ from expectations
	 */
	private static void recordReflectedReferences(
		@Nonnull Evita evita,
		@Nonnull String stage,
		@Nonnull List<Integer> expected,
		@Nonnull Scope initialScope,
		@Nonnull Scope targetScope,
		@Nonnull List<Executable> checks
	) {
		final List<Integer> control = readReflectedReferences(evita, CONTROL_CATALOG, initialScope);
		final List<Integer> changed = readReflectedReferences(evita, TEST_CATALOG, targetScope);
		checks.add(() -> assertEquals(expected, control, stage + ": same-scope control"));
		checks.add(() -> assertEquals(expected, changed, stage + ": owner and reflected values after scope change"));
	}

	/**
	 * Reads the weight from the owner for each brand, followed by the weight from each reflected reference.
	 *
	 * @param evita engine holding the catalog
	 * @param catalog name of the catalog to read
	 * @param expectedScope scope the product must be in
	 * @return owner weights followed by reflected weights, each in brand primary key order
	 * @throws AssertionError if the scope or reference counts differ from expectations
	 */
	@Nonnull
	private static List<Integer> readReflectedReferences(
		@Nonnull Evita evita,
		@Nonnull String catalog,
		@Nonnull Scope expectedScope
	) {
		return evita.queryCatalog(catalog, session -> {
			final List<Integer> weights = new ArrayList<>(4);
			final SealedEntity product = session.getEntity(ENTITY_PRODUCT, PRODUCT_PK, ALL_SCOPES,
				entityFetchAllContent()).orElseThrow();
			assertEquals(expectedScope, product.getScope());
			assertEquals(2, product.getReferences(REFERENCE_BRAND).size());
			for (final int brand : new int[]{BRAND_PK, NEW_BRAND_PK}) {
				weights.add(product.getReference(REFERENCE_BRAND, brand).orElseThrow()
					.getAttribute(ATTRIBUTE_WEIGHT, Integer.class));
			}
			for (final int brand : new int[]{BRAND_PK, NEW_BRAND_PK}) {
				final SealedEntity target = session.getEntity(ENTITY_BRAND, brand, ALL_SCOPES,
					entityFetchAllContent()).orElseThrow();
				assertEquals(1, target.getReferences(REFLECTION_PRODUCTS).size());
				weights.add(target.getReference(REFLECTION_PRODUCTS, PRODUCT_PK).orElseThrow()
					.getAttribute(ATTRIBUTE_WEIGHT, Integer.class));
			}
			return weights;
		});
	}

	/**
	 * Records the scope of the restored product and the weights at both ends of its reference to the brand; a
	 * missing mirror reads as a null weight.
	 *
	 * @param evita engine holding the catalog
	 * @param stage lifecycle stage included in assertion messages
	 * @param expectedWeight weight both ends must hold
	 * @param checks assertions to run after both stages
	 */
	private static void recordRecreatedMirror(
		@Nonnull Evita evita,
		@Nonnull String stage,
		int expectedWeight,
		@Nonnull List<Executable> checks
	) {
		evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity product = session.getEntity(ENTITY_PRODUCT, PRODUCT_PK, ALL_SCOPES,
				entityFetchAllContent()).orElseThrow();
			final SealedEntity brand = session.getEntity(ENTITY_BRAND, BRAND_PK, ALL_SCOPES,
				entityFetchAllContent()).orElseThrow();
			final Scope productScope = product.getScope();
			final List<Integer> weights = Arrays.asList(
				product.getReference(REFERENCE_BRAND, BRAND_PK).orElseThrow()
					.getAttribute(ATTRIBUTE_WEIGHT, Integer.class),
				brand.getReference(REFLECTION_PRODUCTS, PRODUCT_PK)
					.map(mirror -> mirror.getAttribute(ATTRIBUTE_WEIGHT, Integer.class))
					.orElse(null)
			);
			checks.add(() -> assertEquals(Scope.LIVE, productScope, stage + ": product scope"));
			checks.add(() -> assertEquals(
				Arrays.asList(expectedWeight, expectedWeight), weights, stage + ": owner and recreated mirror weight"
			));
			return null;
		});
	}

	/**
	 * Creates the reflected reference schema and the initial brand and product.
	 *
	 * @param session session used to set up the catalog
	 * @param defaultWeight schema default for the weight, if any
	 * @param reflectionScopes scopes the reflected reference is indexed in
	 */
	private static void setUpCatalog(
		@Nonnull EvitaSessionContract session,
		@Nullable Integer defaultWeight,
		@Nonnull Scope... reflectionScopes
	) {
		session.defineEntitySchema(ENTITY_BRAND).withoutGeneratedPrimaryKey().updateVia(session);
		session.defineEntitySchema(ENTITY_PRODUCT)
			.withoutGeneratedPrimaryKey()
			.withReferenceToEntity(
				REFERENCE_BRAND, ENTITY_BRAND, Cardinality.ZERO_OR_MORE,
				whichIs -> whichIs
					.indexedForFilteringInScope(ALL_SCOPES)
					.withAttribute(
						ATTRIBUTE_WEIGHT, Integer.class, thatIs -> thatIs.nullable().withDefaultValue(defaultWeight)
					)
			)
			.updateVia(session);
		session.getEntitySchema(ENTITY_BRAND).orElseThrow().openForWrite()
			.withReflectedReferenceToEntity(
				REFLECTION_PRODUCTS, ENTITY_PRODUCT, REFERENCE_BRAND,
				ref -> ref.indexedForFilteringInScope(reflectionScopes).withAttributesInherited()
			)
			.updateVia(session);
		session.upsertEntity(session.createNewEntity(ENTITY_BRAND, BRAND_PK));
		session.upsertEntity(session.createNewEntity(ENTITY_PRODUCT, PRODUCT_PK));
	}

}
