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

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.exception.AttributeAlreadyPresentInEntitySchemaException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeFilterAccelerators;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaAcceleratedMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.UseGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.CatalogExpressionTriggerRegistry;
import io.evitadb.core.expression.trigger.DependencyType;
import io.evitadb.core.expression.trigger.ExpressionIndexTrigger;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.ArrayUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.function.Consumer;

import static io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement
	.attributeElement;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the source and all of its reflections when a single entity schema update is refused.
 */
@DisplayName("Reflected references after a refused entity schema change")
@Tag(ENGINE)
@Tag(REFERENCE)
@Tag(SCHEMA)
class ReflectedReferenceSchemaChangeRefusalTest implements EvitaTestSupport {

	/** Collection whose schema changes in each test. */
	private static final String PRODUCT = "product";
	/** Collection reflecting the grouped category reference. */
	private static final String CATEGORY = "category";
	/** Collection reflecting the other source reference. */
	private static final String SUPPLIER = "supplier";
	/** Grouped source reference on the product. */
	private static final String CATEGORIES = "categories";
	/** Source reference on the product with an independent reflection. */
	private static final String SUPPLIERS = "suppliers";
	/** Reflection name shared by the category and supplier collections. */
	private static final String PRODUCTS = "products";
	/** Managed group type before the product change. */
	private static final String OLD_GROUP = "oldGroup";
	/** Managed group type proposed by the product change. */
	private static final String NEW_GROUP = "newGroup";
	/** Filterable product attribute that cannot acquire an accelerator after insertion. */
	private static final String NAME = "name";
	/** Attribute available only after the first catalog mutation in the accelerator refusal batch. */
	private static final String GLOBAL_LABEL = "globalLabel";
	/** New inherited attribute whose name is free in the category reflection. */
	private static final String CATEGORY_LABEL = "categoryLabel";
	/** New inherited attribute that clashes with a compound only in the category reflection. */
	private static final String CATEGORY_ORDER = "categoryOrder";
	/** New inherited attribute whose name is free in the supplier reflection. */
	private static final String SUPPLIER_LABEL = "supplierLabel";

	/** A later refusal on the product must leave its category reflection unchanged. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Preserves the category reflection when a populated product refuses an accelerator")
	void shouldKeepReflectionWhenSourceSchemaRefusesAccelerator(@Nonnull CatalogState state) {
		runRefusalAndRestart(state, ReflectedReferenceSchemaChangeRefusalTest::refuseAccelerator);
	}

	/** One refused reflection prevents the bindings of both consumers from changing. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Preserves both reflections when only one has a namespace clash")
	void shouldKeepBothReflectionsWhenOneRefusesInheritedAttribute(@Nonnull CatalogState state) {
		runRefusalAndRestart(state, session -> {
			final ModifyEntitySchemaMutation change = session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
				.withReferenceToEntity(CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE,
					reference -> reference.withAttribute(
						CATEGORY_ORDER, String.class, attribute -> attribute.nullable()
					))
				.withReferenceToEntity(SUPPLIERS, SUPPLIER, Cardinality.ZERO_OR_MORE,
					reference -> reference.withAttribute(
						SUPPLIER_LABEL, String.class, attribute -> attribute.nullable()
					))
				.toMutation().orElseThrow();
			final AttributeAlreadyPresentInEntitySchemaException refusal = assertThrows(
				AttributeAlreadyPresentInEntitySchemaException.class, () -> session.updateEntitySchema(change)
			);
			assertTrue(refusal.getMessage().contains(CATEGORY_ORDER), refusal::getMessage);
		});
	}

	/** The refused group change must leave facet routing intact, and the next update can change that routing. */
	@Test
	@DisplayName("Keeps conditional facet triggers aligned with the reflection after a warm-up refusal")
	void shouldKeepFacetTriggersAlignedAndAcceptNextChange() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try (Evita evita = new Evita(configuration)) {
			evita.defineCatalog(TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, ReflectedReferenceSchemaChangeRefusalTest::defineFixture);
			assertAll(
				() -> {
					try (EvitaSessionContract session = evita.createReadWriteSession(TEST_CATALOG)) {
						assertFacetRouting(evita, session, OLD_GROUP, NEW_GROUP);
						refuseAccelerator(session);
						assertFacetRouting(evita, session, OLD_GROUP, NEW_GROUP);
					}
				},
				() -> evita.queryCatalog(TEST_CATALOG, session -> {
					assertFacetRouting(evita, session, OLD_GROUP, NEW_GROUP);
				}),
				() -> evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateEntitySchema(new ModifyEntitySchemaMutation(PRODUCT, changeCategorySource(session)));
					assertFacetRouting(evita, session, NEW_GROUP, OLD_GROUP);
					assertTrue(session.getEntitySchemaOrThrowException(CATEGORY).getReferenceOrThrowException(PRODUCTS)
						.getAttribute(CATEGORY_LABEL).isPresent());
				})
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Defines two populated-product reference targets and a conditional facet on the category's reflection. */
	private static void defineFixture(@Nonnull EvitaSessionContract session) {
		for (final String group : List.of(OLD_GROUP, NEW_GROUP)) {
			session.defineEntitySchema(group)
				.withAttribute("active", Boolean.class, attribute -> attribute.filterable().nullable())
				.updateVia(session);
		}
		session.defineEntitySchema(CATEGORY).updateVia(session);
		session.defineEntitySchema(SUPPLIER).updateVia(session);
		session.defineEntitySchema(PRODUCT)
			.withoutGeneratedPrimaryKey()
			.withAttribute(NAME, String.class, attribute -> attribute.filterable().nullable())
			.withReferenceToEntity(CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE,
				reference -> reference.withGroupTypeRelatedToEntity(OLD_GROUP).indexedForFiltering())
			.withReferenceToEntity(SUPPLIERS, SUPPLIER, Cardinality.ZERO_OR_MORE,
				reference -> reference.indexedForFiltering())
			.updateVia(session);
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withReflectedReferenceToEntity(
				PRODUCTS, PRODUCT, CATEGORIES, reference -> reference.withAttributesInherited()
					.faceted().facetedPartially(ExpressionFactory.parse(
						"($reference.groupEntity?.attributes['active'] ?? false) == true"
					))
					.withAttribute("rank", Integer.class, attribute -> attribute.nullable())
					.withAttribute("priority", Integer.class, attribute -> attribute.nullable())
			)
			.updateVia(session);
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withReflectedReferenceToEntity(
				PRODUCTS, PRODUCT, CATEGORIES, reference -> reference.withSortableAttributeCompound(
						CATEGORY_ORDER, attributeElement("rank"), attributeElement("priority")
				)
			)
			.updateVia(session);
		session.getEntitySchemaOrThrowException(SUPPLIER).openForWrite()
			.withReflectedReferenceToEntity(
				PRODUCTS, PRODUCT, SUPPLIERS, reference -> reference.withAttributesInherited()
			)
			.updateVia(session);
		session.createNewEntity(PRODUCT, 1).setAttribute(NAME, "original product").upsertVia(session);
	}

	/** Checks that a group change and a new inherited attribute are refused by the late accelerator check. */
	private static void refuseAccelerator(@Nonnull EvitaSessionContract session) {
		final InvalidSchemaMutationException refusal = assertThrows(InvalidSchemaMutationException.class, () ->
			session.updateCatalogSchema(
				new CreateGlobalAttributeSchemaMutation(
					GLOBAL_LABEL, null, null, AttributeUniquenessType.NOT_UNIQUE,
					GlobalAttributeUniquenessType.NOT_UNIQUE, false, false, false, true, false,
					String.class, null, 0
				),
				new ModifyEntitySchemaMutation(
					PRODUCT,
					ArrayUtils.mergeArrays(
						new LocalEntitySchemaMutation[]{new UseGlobalAttributeSchemaMutation(GLOBAL_LABEL)},
						changeCategorySource(session),
						new LocalEntitySchemaMutation[]{
							new SetAttributeSchemaAcceleratedMutation(
								NAME, new ScopedAttributeFilterAccelerators(
									Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH
								)
							)
						}
					)
				)
			)
		);
		assertTrue(refusal.getMessage().contains(AttributeFilterAccelerator.SUBSTRING_SEARCH.name()),
			refusal::getMessage);
	}

	/** Builds the same source change for the refused batch and for the accepted update that follows it. */
	@Nonnull
	private static LocalEntitySchemaMutation[] changeCategorySource(@Nonnull EvitaSessionContract session) {
		return session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
			.withReferenceToEntity(CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE,
				reference -> reference.withGroupTypeRelatedToEntity(NEW_GROUP)
					.withAttribute(CATEGORY_LABEL, String.class, attribute -> attribute.nullable()))
			.toMutation().orElseThrow().getSchemaMutations();
	}

	/** Checks the same-session view, a new session and the schema loaded from a clean checkpoint. */
	private void runRefusalAndRestart(@Nonnull CatalogState state, @Nonnull Consumer<EvitaSessionContract> refuse) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final List<EntitySchemaContract> before;
			final List<EntitySchemaContract> sameSession;
			final List<EntitySchemaContract> newSession;
			final long version;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, ReflectedReferenceSchemaChangeRefusalTest::defineFixture);
				if (state == CatalogState.ALIVE) {
					evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				}
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				final EvitaSessionContract refusedSession = evita.createReadWriteSession(TEST_CATALOG);
				try {
					before = schemas(refusedSession);
					refuse.accept(refusedSession);
					sameSession = schemas(refusedSession);
				} finally {
					if (refusedSession.isRollbackOnly()) {
						assertThrows(RollbackException.class, refusedSession::close);
					} else {
						refusedSession.close();
					}
				}
				newSession = evita.queryCatalog(TEST_CATALOG, ReflectedReferenceSchemaChangeRefusalTest::schemas);
				// Give pending writes an opportunity to reach storage before the engine closes.
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(PRODUCT, 2).upsertVia(session);
				});
				version = getCatalog(evita).getVersion();
			}
			if (state == CatalogState.ALIVE) {
				assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() >= version);
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				final List<EntitySchemaContract> restarted =
					evita.queryCatalog(TEST_CATALOG, ReflectedReferenceSchemaChangeRefusalTest::schemas);
				assertAll(
					() -> assertUnchanged(before, sameSession, "same session"),
					() -> assertUnchanged(before, newSession, "new session"),
					() -> assertUnchanged(before, restarted, "after restart"),
					() -> evita.queryCatalog(TEST_CATALOG, session -> {
						assertFacetRouting(evita, session, OLD_GROUP, NEW_GROUP);
					})
				);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Captures the source and two reflecting schemas exposed by a session. */
	@Nonnull
	private static List<EntitySchemaContract> schemas(@Nonnull EvitaSessionContract session) {
		return List.of(
			session.getEntitySchemaOrThrowException(PRODUCT),
			session.getEntitySchemaOrThrowException(CATEGORY),
			session.getEntitySchemaOrThrowException(SUPPLIER)
		);
	}

	/** Checks declarations and effective inheritance even when the collection schema version stays the same. */
	private static void assertUnchanged(
		@Nonnull List<EntitySchemaContract> before,
		@Nonnull List<EntitySchemaContract> after,
		@Nonnull String phase
	) {
		for (int index = 0; index < before.size(); index++) {
			final EntitySchemaContract original = before.get(index);
			final EntitySchemaContract actual = after.get(index);
			assertFalse(original.differsFrom(actual), phase + ": " + original.getName() + " declarations changed");
			for (final ReferenceSchemaContract reference : original.getReferences().values()) {
				final ReferenceSchemaContract current = actual.getReferenceOrThrowException(reference.getName());
				final String label = phase + ": " + original.getName() + "." + reference.getName();
				assertAll(
					() -> assertEquals(reference.getAttributes().keySet(), current.getAttributes().keySet(), label),
					() -> assertEquals(reference.getReferencedGroupType(), current.getReferencedGroupType(), label)
				);
			}
		}
	}

	/** Checks that the reflection's group and the registered dependency agree in both group types. */
	private static void assertFacetRouting(
		@Nonnull Evita evita,
		@Nonnull EvitaSessionContract session,
		@Nonnull String expectedGroup,
		@Nonnull String otherGroup
	) {
		final CatalogExpressionTriggerRegistry registry = getCatalog(evita).getExpressionTriggerRegistry();
		final String schemaGroup = session.getEntitySchemaOrThrowException(CATEGORY)
			.getReferenceOrThrowException(PRODUCTS).getReferencedGroupType();
		assertAll(
			() -> assertEquals(expectedGroup, schemaGroup, "The reflection's group"),
			() -> assertEquals(List.of(CATEGORY), groupTriggerOwners(registry, schemaGroup),
				"The reflection's current group must trigger the category"),
			() -> assertTrue(groupTriggerOwners(registry, otherGroup).isEmpty(),
				"The other group must have no triggers")
		);
	}

	/** Finds the owners of the conditional facets triggered by writes to the group type. */
	@Nonnull
	private static List<String> groupTriggerOwners(
		@Nonnull CatalogExpressionTriggerRegistry registry,
		@Nonnull String group
	) {
		return registry.getTriggersFor(group, DependencyType.GROUP_ENTITY_ATTRIBUTE)
			.stream().map(ExpressionIndexTrigger::getOwnerEntityType).toList();
	}

	/** Gets the catalog for checkpoint and trigger assertions. */
	@Nonnull
	private static Catalog getCatalog(@Nonnull Evita evita) {
		return (Catalog) evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
	}
}
