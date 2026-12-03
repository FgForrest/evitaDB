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
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies that both ends of a reflected reference hold the same attribute values after one end removes an inherited
 * attribute that has a default value in the schema. The engine puts the default back on the end that removed the
 * value, so the other end must end with the default too. The values are read back through the entity bodies, in the
 * engine that applied the upsert and after the engine restarts on the stored data. No index takes part in the check.
 *
 * The fixture is a product with a primary reference `brand` and a brand with the reflected reference `products` that
 * inherits every attribute. Both are indexed in both scopes, so a scope change keeps the relation. The reference
 * carries `weight` (nullable, default 5), `label` (nullable, no default) and the localized `note` (nullable, default
 * "n/a").
 */
@DisplayName("An inherited reference attribute removed at one end falls back to its default at both ends")
@Tag(CONTRACT)
@Tag(REFERENCE)
class ReflectedReferenceDefaultAfterRemovalFunctionalTest implements EvitaTestSupport {

	private static final String ENTITY_PRODUCT = "product";
	private static final String ENTITY_BRAND = "brand";
	private static final String REFERENCE_BRAND = "brand";
	private static final String REFERENCE_PRODUCTS = "products";
	private static final String ATTRIBUTE_NAME = "name";
	private static final String ATTRIBUTE_WEIGHT = "weight";
	private static final String ATTRIBUTE_LABEL = "label";
	private static final String ATTRIBUTE_NOTE = "note";
	private static final String ATTRIBUTE_BADGE = "badge";
	private static final Scope[] ALL_SCOPES = {Scope.LIVE, Scope.ARCHIVED};
	private static final int PRODUCT_PK = 1;
	private static final int BRAND_PK = 10;
	private static final int SECOND_BRAND_PK = 11;
	private static final int DEFAULT_WEIGHT = 5;
	private static final String DEFAULT_NOTE = "n/a";
	private static final ReferenceKey BRAND_KEY = new ReferenceKey(REFERENCE_BRAND, BRAND_PK);
	private static final ReferenceKey SECOND_BRAND_KEY = new ReferenceKey(REFERENCE_BRAND, SECOND_BRAND_PK);
	private static final ReferenceKey PRODUCTS_KEY = new ReferenceKey(REFERENCE_PRODUCTS, PRODUCT_PK);

	/**
	 * Shapes where the removal leaves the key finally missing, so the default takes its place at the removing end.
	 */
	@Nested
	@DisplayName("when the removal leaves the key finally missing")
	class RemovalLeavingTheKeyMissing {

		/**
		 * Removes `weight` from the primary reference; both ends must hold the default afterwards.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("the mirror gets the default when the primary end removes the value")
		void shouldDefaultMirrorWhenPrimaryEndRemovesValue(@Nonnull CatalogState state) {
			runCell(
				"primaryRemoves_" + state, state, 7,
				ENTITY_PRODUCT, PRODUCT_PK,
				List.of(new ReferenceAttributeMutation(BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_WEIGHT))),
				Arrays.asList(DEFAULT_WEIGHT, "x", "hello")
			);
		}

		/**
		 * Removes `weight` from the reflected reference; both ends must hold the default afterwards.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("the primary reference gets the default when the reflected end removes the value")
		void shouldDefaultPrimaryWhenReflectedEndRemovesValue(@Nonnull CatalogState state) {
			runCell(
				"reflectedRemoves_" + state, state, 7,
				ENTITY_BRAND, BRAND_PK,
				List.of(new ReferenceAttributeMutation(PRODUCTS_KEY, new RemoveAttributeMutation(ATTRIBUTE_WEIGHT))),
				Arrays.asList(DEFAULT_WEIGHT, "x", "hello")
			);
		}

		/**
		 * Archives the product and removes `weight` from its primary reference in one upsert; both ends must hold the
		 * default afterwards.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("the mirror gets the default when the removal comes with a scope change")
		void shouldDefaultMirrorWhenRemovalComesWithScopeChange(@Nonnull CatalogState state) {
			runCell(
				"primaryRemovesAndArchives_" + state, state, 7,
				ENTITY_PRODUCT, PRODUCT_PK,
				List.of(
					new SetEntityScopeMutation(Scope.ARCHIVED),
					new ReferenceAttributeMutation(BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_WEIGHT))
				),
				Arrays.asList(DEFAULT_WEIGHT, "x", "hello")
			);
		}

		/**
		 * Removes the English `note` from the primary reference; both ends must hold the localized default afterwards.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("the mirror gets the localized default when the primary end removes the localized value")
		void shouldDefaultMirrorWhenPrimaryEndRemovesLocalizedValue(@Nonnull CatalogState state) {
			runCell(
				"primaryRemovesLocalized_" + state, state, 7,
				ENTITY_PRODUCT, PRODUCT_PK,
				List.of(
					new ReferenceAttributeMutation(
						BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_NOTE, Locale.ENGLISH)
					)
				),
				Arrays.asList(7, "x", DEFAULT_NOTE)
			);
		}

		/**
		 * Removes `weight` from both references of the product in one upsert; each mirror must get the default that
		 * replaces the value on its own primary reference.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("each mirror gets the default when the primary end removes the value on two references")
		void shouldDefaultEachMirrorWhenPrimaryEndRemovesValueOnTwoReferences(@Nonnull CatalogState state) {
			runCell(
				"primaryRemovesOnTwoReferences_" + state, state, 7,
				ENTITY_PRODUCT, PRODUCT_PK,
				List.of(
					new ReferenceAttributeMutation(BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_WEIGHT)),
					new ReferenceAttributeMutation(SECOND_BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_WEIGHT))
				),
				Arrays.asList(DEFAULT_WEIGHT, "x", "hello"), Fixture.TWO_BRANDS
			);
		}

		/**
		 * Archives the brand and removes `weight` from its reflected reference in one upsert; the primary reference
		 * must get the default that replaces the value on the reflected end.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("the primary reference gets the default when the reflected end is archived and removes the value")
		void shouldDefaultPrimaryWhenReflectedEndRemovesValueWithScopeChange(@Nonnull CatalogState state) {
			runCell(
				"reflectedRemovesAndArchives_" + state, state, 7,
				ENTITY_BRAND, BRAND_PK,
				List.of(
					new SetEntityScopeMutation(Scope.ARCHIVED),
					new ReferenceAttributeMutation(PRODUCTS_KEY, new RemoveAttributeMutation(ATTRIBUTE_WEIGHT))
				),
				Arrays.asList(DEFAULT_WEIGHT, "x", "hello")
			);
		}

	}

	/**
	 * Shapes where the default does not decide what both ends hold: the removed value equals the default, an upsert
	 * later in the same batch replaces the removal, or the removed attribute has no default. Both ends must agree
	 * here as well.
	 */
	@Nested
	@DisplayName("when the default does not change the outcome of the removal")
	class Controls {

		/**
		 * Archives the product and removes a `weight` equal to the default in one upsert; both ends must keep the
		 * default and the product must end archived.
		 *
		 * @param state catalog state during the scope change
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("both ends keep the default when the removed value was the default and the scope changes")
		void shouldKeepDefaultWhenDefaultIsRemovedWithScopeChange(@Nonnull CatalogState state) {
			runCell(
				"defaultRemovedAndArchived_" + state, state, DEFAULT_WEIGHT,
				ENTITY_PRODUCT, PRODUCT_PK,
				List.of(
					new SetEntityScopeMutation(Scope.ARCHIVED),
					new ReferenceAttributeMutation(BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_WEIGHT))
				),
				Arrays.asList(DEFAULT_WEIGHT, "x", "hello")
			);
		}

		/**
		 * Removes `weight` and upserts it again later in the same batch; both ends must hold the upserted value.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("both ends get the new value when the removal is followed by an upsert")
		void shouldPropagateNewValueWhenRemovalIsFollowedByUpsert(@Nonnull CatalogState state) {
			runCell(
				"removedThenUpserted_" + state, state, 7,
				ENTITY_PRODUCT, PRODUCT_PK,
				List.of(
					new ReferenceAttributeMutation(BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_WEIGHT)),
					new ReferenceAttributeMutation(BRAND_KEY, new UpsertAttributeMutation(ATTRIBUTE_WEIGHT, 9))
				),
				Arrays.asList(9, "x", "hello")
			);
		}

		/**
		 * Removes `label`, which has no default; both ends must lose the value.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("both ends lose the value when the removed attribute has no default")
		void shouldRemoveAtBothEndsWhenAttributeHasNoDefault(@Nonnull CatalogState state) {
			runCell(
				"noDefaultRemoved_" + state, state, 7,
				ENTITY_PRODUCT, PRODUCT_PK,
				List.of(new ReferenceAttributeMutation(BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_LABEL))),
				Arrays.asList(7, null, "hello")
			);
		}

	}

	/**
	 * Checks that only the removed key follows the default resolution of the mutating end.
	 */
	@Nested
	@DisplayName("when the ends differ in locale ownership or schema")
	class AsymmetricReferences {

		/**
		 * Checks the persisted values before and after restart.
		 *
		 * @param state catalog state during the removal
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("the mirror loses the note when removal drops the primary entity's locale")
		void shouldRemoveMirrorNoteWhenPrimaryLosesLocale(@Nonnull CatalogState state) {
			runLocalizedRemoval(state, Fixture.BRAND_NAME_ONLY, null);
		}

		/**
		 * Checks the persisted values before and after restart.
		 *
		 * @param state catalog state during the removal
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("the mirror gets the default when only the primary entity has other English content")
		void shouldDefaultMirrorNoteWhenPrimaryKeepsLocale(@Nonnull CatalogState state) {
			runLocalizedRemoval(state, Fixture.PRODUCT_NAME_ONLY, DEFAULT_NOTE);
		}

		/**
		 * Checks the persisted values before and after restart.
		 *
		 * @param state catalog state during the removal
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("an unrelated defaulted attribute added to the mirror stays absent")
		void shouldLeaveUnrelatedMirrorDefaultAbsent(@Nonnull CatalogState state) {
			runCell(
				"lateBadge_" + state, state, 7, ENTITY_PRODUCT, PRODUCT_PK,
				List.of(new ReferenceAttributeMutation(BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_LABEL))),
				Arrays.asList(7, null, "hello"), Fixture.LATE_BADGE
			);
		}

		/**
		 * Removes the inherited English note from the primary reference.
		 *
		 * @param state catalog state during the removal
		 * @param fixture which entity has an English name
		 * @param expectedNote note expected at both ends after the removal
		 */
		private void runLocalizedRemoval(
			@Nonnull CatalogState state,
			@Nonnull Fixture fixture,
			@Nullable String expectedNote
		) {
			runCell(
				fixture.name() + "_" + state, state, 7, ENTITY_PRODUCT, PRODUCT_PK,
				List.of(new ReferenceAttributeMutation(
					BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_NOTE, Locale.ENGLISH)
				)),
				Arrays.asList(7, "x", expectedNote), fixture
			);
		}
	}

	/**
	 * Batches that edit the reference by its generic key and then remove it and insert it again under a new key, so
	 * the generic key matches a dropped and a live row once the batch is applied.
	 */
	@Nested
	@DisplayName("when the batch re-inserts the edited reference under a new key")
	class ReinsertedReference {

		/**
		 * Removes `label` by the generic key before the reference is removed and inserted again; the upsert must be
		 * accepted and both ends must hold the defaults of the inserted reference.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("a generic-key removal followed by removing and re-inserting the reference is accepted")
		void shouldAcceptGenericKeyRemovalWhenReferenceIsReinserted(@Nonnull CatalogState state) {
			runCell(
				"genericRemovalReinserted_" + state, state, 7, ENTITY_PRODUCT, PRODUCT_PK,
				List.of(
					new ReferenceAttributeMutation(BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_LABEL)),
					new RemoveReferenceMutation(new ReferenceKey(REFERENCE_BRAND, BRAND_PK, 1)),
					new InsertReferenceMutation(new ReferenceKey(REFERENCE_BRAND, BRAND_PK, -1))
				),
				Arrays.asList(DEFAULT_WEIGHT, null, DEFAULT_NOTE)
			);
		}

		/**
		 * Upserts `label` by the generic key before the reference is removed and inserted again, while the same upsert
		 * removes every attribute of the second brand's reference; the upsert must be accepted, the re-inserted
		 * reference must hold its defaults and the second reference the defaults that replace the removed values.
		 *
		 * @param state catalog state during the upsert
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("a generic-key upsert in a batch with a removal is accepted when the reference is re-inserted")
		void shouldAcceptGenericKeyUpsertWhenReferenceIsReinsertedWithRemoval(@Nonnull CatalogState state) {
			runCell(
				"genericUpsertReinserted_" + state, state, 7, ENTITY_PRODUCT, PRODUCT_PK,
				List.of(
					new ReferenceAttributeMutation(BRAND_KEY, new UpsertAttributeMutation(ATTRIBUTE_LABEL, "y")),
					new RemoveReferenceMutation(new ReferenceKey(REFERENCE_BRAND, BRAND_PK, 1)),
					new InsertReferenceMutation(new ReferenceKey(REFERENCE_BRAND, BRAND_PK, -1)),
					new ReferenceAttributeMutation(SECOND_BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_WEIGHT)),
					new ReferenceAttributeMutation(SECOND_BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_LABEL)),
					new ReferenceAttributeMutation(
						SECOND_BRAND_KEY, new RemoveAttributeMutation(ATTRIBUTE_NOTE, Locale.ENGLISH)
					)
				),
				Arrays.asList(DEFAULT_WEIGHT, null, DEFAULT_NOTE), Fixture.TWO_BRANDS
			);
		}

	}

	/**
	 * Variations in the seed data and reflected schema.
	 */
	private enum Fixture {
		/**
		 * The product and the brand both have an English name.
		 */
		BOTH_NAMES,
		/**
		 * Only the brand has an English name, so removing the English note leaves the product without the English
		 * locale.
		 */
		BRAND_NAME_ONLY,
		/**
		 * Only the product has an English name, so the product keeps the English locale when the note is removed.
		 */
		PRODUCT_NAME_ONLY,
		/**
		 * Both entities have an English name, and the reflected reference gains the defaulted `badge` attribute after
		 * the data is written.
		 */
		LATE_BADGE,
		/**
		 * Both entities have an English name, and the product references a second brand with the same seed values.
		 */
		TWO_BRANDS
	}

	/**
	 * Runs an upsert on the fixture with English names on both entities ({@link Fixture#BOTH_NAMES}) and checks both
	 * ends before and after a restart.
	 *
	 * @param folder name of the test folder
	 * @param state catalog state during the upsert
	 * @param initialWeight initial weight at both ends
	 * @param entityType type of the entity being updated
	 * @param primaryKey primary key of the entity being updated
	 * @param mutations local mutations of the upsert
	 * @param expected expected weight, label and English note at both ends
	 */
	private void runCell(
		@Nonnull String folder,
		@Nonnull CatalogState state,
		int initialWeight,
		@Nonnull String entityType,
		int primaryKey,
		@Nonnull List<LocalMutation<?, ?>> mutations,
		@Nonnull List<Serializable> expected
	) {
		runCell(folder, state, initialWeight, entityType, primaryKey, mutations, expected, Fixture.BOTH_NAMES);
	}

	/**
	 * Builds the fixture, applies one upsert and checks both ends before and after restart.
	 *
	 * @param folder        name of the test folder
	 * @param state         catalog state in which the upsert is applied
	 * @param initialWeight value of `weight` both ends hold before the upsert
	 * @param entityType    type of the entity the upsert targets
	 * @param primaryKey    primary key of the entity the upsert targets
	 * @param mutations     local mutations of the upsert
	 * @param expected      expected `weight`, `label` and English `note` of both ends
	 * @param fixture       seed data and schema variation
	 */
	private void runCell(
		@Nonnull String folder,
		@Nonnull CatalogState state,
		int initialWeight,
		@Nonnull String entityType,
		int primaryKey,
		@Nonnull List<LocalMutation<?, ?>> mutations,
		@Nonnull List<Serializable> expected,
		@Nonnull Fixture fixture
	) {
		final TestPaths paths = createTestPaths("reflectedDefaultAfterRemoval_" + folder);
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		final List<Executable> checks = new ArrayList<>(24);
		final Scope targetScope = mutations.stream().anyMatch(SetEntityScopeMutation.class::isInstance)
			? Scope.ARCHIVED : Scope.LIVE;
		final Scope expectedProductScope = ENTITY_PRODUCT.equals(entityType) ? targetScope : Scope.LIVE;
		final Scope expectedBrandScope = ENTITY_BRAND.equals(entityType) ? targetScope : Scope.LIVE;
		try {
			try (final Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					setUpCatalog(session, initialWeight, fixture);
					if (state == CatalogState.ALIVE) {
						session.goLiveAndClose();
					}
				});
				final List<Serializable> initial = Arrays.asList(initialWeight, "x", "hello");
				recordBothEnds(evita, "fixture", initial, Scope.LIVE, Scope.LIVE, fixture, checks);
				evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.upsertEntity(
							new EntityUpsertMutation(
								entityType, primaryKey, EntityExistence.MUST_EXIST,
								mutations.toArray(LocalMutation[]::new)
							)
						);
					}
				);
				recordBothEnds(
					evita, "in memory", expected, expectedProductScope, expectedBrandScope, fixture, checks
				);
			}
			try (final Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				recordBothEnds(
					evita, "after restart", expected, expectedProductScope, expectedBrandScope, fixture, checks
				);
			}
		} finally {
			cleanupTestPaths(paths);
		}
		assertAll(checks);
	}

	/**
	 * Records the comparison of both ends with the expected values.
	 *
	 * @param evita         engine to read from
	 * @param stage         name of the stage used in failure messages
	 * @param expected             expected `weight`, `label` and English `note`
	 * @param expectedProductScope scope of the product
	 * @param expectedBrandScope   scope of every brand
	 * @param fixture              seed data and schema variation
	 * @param checks               list the checks are added to
	 */
	private static void recordBothEnds(
		@Nonnull Evita evita,
		@Nonnull String stage,
		@Nonnull List<Serializable> expected,
		@Nonnull Scope expectedProductScope,
		@Nonnull Scope expectedBrandScope,
		@Nonnull Fixture fixture,
		@Nonnull List<Executable> checks
	) {
		evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity product = session.getEntity(
				ENTITY_PRODUCT, PRODUCT_PK, ALL_SCOPES, entityFetchAllContent()
			).orElseThrow();
			final Scope productScope = product.getScope();
			checks.add(() -> assertEquals(expectedProductScope, productScope, stage + ": product scope"));
			final int[] brandPks = fixture == Fixture.TWO_BRANDS ?
				new int[]{BRAND_PK, SECOND_BRAND_PK} : new int[]{BRAND_PK};
			for (final int brandPk : brandPks) {
				final SealedEntity brand = session.getEntity(
					ENTITY_BRAND, brandPk, ALL_SCOPES, entityFetchAllContent()
				).orElseThrow();
				final Scope brandScope = brand.getScope();
				checks.add(() -> assertEquals(
					expectedBrandScope, brandScope, stage + ": brand/" + brandPk + " scope"
				));
				final List<Serializable> primary =
					readReference(product.getReference(REFERENCE_BRAND, brandPk).orElseThrow());
				final ReferenceContract mirror = brand.getReference(REFERENCE_PRODUCTS, PRODUCT_PK).orElseThrow();
				final List<Serializable> reflected = readReference(mirror);
				checks.add(() -> assertEquals(
					expected, primary, stage + ": primary reference product/1 -> brand/" + brandPk
				));
				checks.add(() -> assertEquals(
					expected, reflected, stage + ": reflected reference brand/" + brandPk + " -> product/1"
				));
				if (fixture == Fixture.LATE_BADGE) {
					final String badge = mirror.getAttribute(ATTRIBUTE_BADGE, String.class);
					checks.add(() -> assertNull(badge, stage + ": unrelated reflected badge"));
				}
			}
			return null;
		});
	}

	/**
	 * Reads `weight`, `label` and the English `note` of one reference; a missing value is NULL.
	 *
	 * @param reference reference to read
	 * @return the three values
	 */
	@Nonnull
	private static List<Serializable> readReference(@Nonnull ReferenceContract reference) {
		return Arrays.asList(
			reference.getAttribute(ATTRIBUTE_WEIGHT, Integer.class),
			reference.getAttribute(ATTRIBUTE_LABEL, String.class),
			reference.getAttribute(ATTRIBUTE_NOTE, Locale.ENGLISH, String.class)
		);
	}

	/**
	 * Defines the schemas and stores the brand and the product with its reference and fixture-specific English names.
	 *
	 * @param session       session of the catalog in warm-up
	 * @param initialWeight value of `weight` the reference is stored with
	 * @param fixture       seed data and schema variation
	 */
	private static void setUpCatalog(
		@Nonnull EvitaSessionContract session,
		int initialWeight,
		@Nonnull Fixture fixture
	) {
		session.defineEntitySchema(ENTITY_BRAND)
			.withoutGeneratedPrimaryKey()
			.withLocale(Locale.ENGLISH)
			.withAttribute(ATTRIBUTE_NAME, String.class, thatIs -> thatIs.localized().nullable())
			.updateVia(session);
		session.defineEntitySchema(ENTITY_PRODUCT)
			.withoutGeneratedPrimaryKey()
			.withLocale(Locale.ENGLISH)
			.withAttribute(ATTRIBUTE_NAME, String.class, thatIs -> thatIs.localized().nullable())
			.withReferenceToEntity(
				REFERENCE_BRAND, ENTITY_BRAND, Cardinality.ZERO_OR_MORE,
				whichIs -> whichIs
					.indexedForFilteringInScope(ALL_SCOPES)
					.withAttribute(
						ATTRIBUTE_WEIGHT, Integer.class, thatIs -> thatIs.nullable().withDefaultValue(DEFAULT_WEIGHT)
					)
					.withAttribute(ATTRIBUTE_LABEL, String.class, thatIs -> thatIs.nullable())
					.withAttribute(
						ATTRIBUTE_NOTE, String.class,
						thatIs -> thatIs.localized().nullable().withDefaultValue(DEFAULT_NOTE)
					)
			)
			.updateVia(session);
		session.getEntitySchema(ENTITY_BRAND).orElseThrow().openForWrite()
			.withReflectedReferenceToEntity(
				REFERENCE_PRODUCTS, ENTITY_PRODUCT, REFERENCE_BRAND,
				whichIs -> whichIs.indexedForFilteringInScope(ALL_SCOPES).withAttributesInherited()
			)
			.updateVia(session);
		final int[] brandPks = fixture == Fixture.TWO_BRANDS ?
			new int[]{BRAND_PK, SECOND_BRAND_PK} : new int[]{BRAND_PK};
		final EntityBuilder product = session.createNewEntity(ENTITY_PRODUCT, PRODUCT_PK);
		if (fixture != Fixture.BRAND_NAME_ONLY) {
			product.setAttribute(ATTRIBUTE_NAME, Locale.ENGLISH, "product");
		}
		for (final int brandPk : brandPks) {
			final EntityBuilder brand = session.createNewEntity(ENTITY_BRAND, brandPk);
			if (fixture != Fixture.PRODUCT_NAME_ONLY) {
				brand.setAttribute(ATTRIBUTE_NAME, Locale.ENGLISH, "brand");
			}
			brand.upsertVia(session);
			product.setReference(
				REFERENCE_BRAND, brandPk,
				whichIs -> whichIs
					.setAttribute(ATTRIBUTE_WEIGHT, initialWeight)
					.setAttribute(ATTRIBUTE_LABEL, "x")
					.setAttribute(ATTRIBUTE_NOTE, Locale.ENGLISH, "hello")
			);
		}
		product.upsertVia(session);
		if (fixture == Fixture.LATE_BADGE) {
			session.getEntitySchema(ENTITY_BRAND).orElseThrow().openForWrite()
				.withReflectedReferenceToEntity(
					REFERENCE_PRODUCTS, ENTITY_PRODUCT, REFERENCE_BRAND,
					whichIs -> whichIs.withAttribute(
						ATTRIBUTE_BADGE, String.class, attr -> attr.nullable().withDefaultValue("new")
					)
				)
				.updateVia(session);
		}
	}

}
