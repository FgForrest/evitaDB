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
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.SortableAttributeCompoundSchema;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound
	.CreateSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound
	.RemoveSortableAttributeCompoundSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.NamingConvention;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.util.EnumMap;
import java.util.Map;

import static io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement
	.attributeElement;
import static io.evitadb.store.catalog.OfflineCatalogImages.assertCheckpointReached;
import static io.evitadb.store.catalog.OfflineCatalogImages.rewriteEntitySchema;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.utils.NamingConvention.CAMEL_CASE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the effective inherited compound when a raw update addresses a source with a stored name variant.
 */
@Tag(ENGINE)
@Tag(REFERENCE)
@Tag(SCHEMA)
class ReflectedReferenceSourceCompoundFunctionalTest implements EvitaTestSupport {

	/** Name of the collection declaring the ordinary reference. */
	private static final String PRODUCT = "product";
	/** Name of the collection reflecting the ordinary reference. */
	private static final String CATEGORY = "category";
	/** Name of the source reference. */
	private static final String CATEGORIES = "categories";
	/** Name of the reflected reference. */
	private static final String PRODUCTS = "products";
	/** Canonical compound name kept across the remove and create. */
	private static final String COMPOUND = "labelPriority";
	/** Stored camel-case name variant that differs from the generated variant. */
	private static final String STORED_VARIANT = "previousLabelPriority";

	/** Checks both the effective inherited variant and lookup before publication, after it and after restart. */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Rebinds the reflection when a raw source update regenerates a stored compound name variant")
	void shouldRefreshInheritedVariantWhenSourceCompoundIsRecreated(@Nonnull CatalogState state) {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, ReflectedReferenceSourceCompoundFunctionalTest::defineCollections);
			}
			rewriteEntitySchema(
				configuration, TEST_CATALOG, PRODUCT, ReflectedReferenceSourceCompoundFunctionalTest::storeLegacyVariant
			);
			final long version;
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				if (state == CatalogState.ALIVE) {
					evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				}
				assertEquals(state, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertCompoundVariant(session, STORED_VARIANT);
					session.updateEntitySchema(recreateSourceCompound());
					assertCompoundVariant(session, COMPOUND);
				});
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertCompoundVariant(session, COMPOUND);
				});
				version = evita.getCatalogInstance(TEST_CATALOG).orElseThrow().getVersion();
			}
			// In warm-up, the reopened schema below proves publication because the catalog version can stay at zero.
			assertCheckpointReached(configuration, TEST_CATALOG, version);
			try (Evita reopened = new Evita(configuration)) {
				reopened.waitUntilFullyInitialized();
				assertEquals(state, reopened.getCatalogState(TEST_CATALOG).orElseThrow());
				reopened.queryCatalog(TEST_CATALOG, session -> {
					assertCompoundVariant(session, COMPOUND);
				});
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Defines an indexed reference and a reflection that inherits its compound. */
	private static void defineCollections(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(CATEGORY).updateVia(session);
		session.defineEntitySchema(PRODUCT)
			.withReferenceToEntity(CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE, ref -> ref.indexedForFiltering()
				.withAttribute("label", String.class, attr -> attr.nullable())
				.withAttribute("priority", Integer.class, attr -> attr.nullable())
				.withSortableAttributeCompound(COMPOUND, attributeElement("label"), attributeElement("priority")))
			.updateVia(session);
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withReflectedReferenceToEntity(PRODUCTS, PRODUCT, CATEGORIES, ref -> ref.withAttributesInherited())
			.updateVia(session);
	}

	/** Rewrites just the persisted camel-case variant while preserving the compound's definition. */
	@Nonnull
	private static EntitySchema storeLegacyVariant(@Nonnull EntitySchema schema) {
		final ReferenceSchemaContract source = schema.getReferenceOrThrowException(CATEGORIES);
		final SortableAttributeCompoundSchemaContract compound = source.getSortableAttributeCompound(COMPOUND)
			.orElseThrow();
		final Map<NamingConvention, String> variants = new EnumMap<>(NamingConvention.generate(COMPOUND));
		variants.put(CAMEL_CASE, STORED_VARIANT);
		final SortableAttributeCompoundSchema legacy = SortableAttributeCompoundSchema._internalBuild(
			COMPOUND, variants, compound.getDescription(), compound.getDeprecationNotice(),
			compound.getIndexedInScopes(), compound.getAttributeElements()
		);
		return schema.withReplacedReferenceSchema(ReferenceSchema._internalBuild(
			CATEGORIES, source.getNameVariants(), source.getDescription(), source.getDeprecationNotice(),
			source.getCardinality(), CATEGORY, Map.of(), true, null, Map.of(), false,
			source.getReferenceIndexTypeInScopes(), source.getIndexedComponentsInScopes(), source.getFacetedInScopes(),
			source.getFacetedPartiallyInScopes(), source.getAllHistogramIndexDefinitions(),
			source.getBucketedPartiallyInScopes(), source.getAttributes(), Map.of(COMPOUND, legacy),
			source.getConflictResolutionOverride(),
			null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		));
	}

	/** Builds the raw remove and create so the schema builder cannot combine them into a no-op. */
	@Nonnull
	private static ModifyEntitySchemaMutation recreateSourceCompound() {
		return new ModifyEntitySchemaMutation(
			PRODUCT,
			new ModifyReferenceSortableAttributeCompoundSchemaMutation(
				CATEGORIES, new RemoveSortableAttributeCompoundSchemaMutation(COMPOUND)
			),
			new ModifyReferenceSortableAttributeCompoundSchemaMutation(
				CATEGORIES, new CreateSortableAttributeCompoundSchemaMutation(
					COMPOUND, null, null, new Scope[]{Scope.LIVE},
					attributeElement("label"), attributeElement("priority")
				)
			)
		);
	}

	/** Checks the source and reflection each expose and resolve exactly the expected camel-case variant. */
	private static void assertCompoundVariant(@Nonnull EvitaSessionContract session, @Nonnull String expected) {
		assertCompoundVariant(session.getEntitySchemaOrThrowException(PRODUCT), CATEGORIES, expected);
		assertCompoundVariant(session.getEntitySchemaOrThrowException(CATEGORY), PRODUCTS, expected);
	}

	/** Checks the stored variant map, successful variant lookup and disappearance of the other variant. */
	private static void assertCompoundVariant(
		@Nonnull EntitySchemaContract schema,
		@Nonnull String referenceName,
		@Nonnull String expected
	) {
		final ReferenceSchemaContract reference = schema.getReferenceOrThrowException(referenceName);
		assertEquals(expected, reference.getSortableAttributeCompound(COMPOUND).orElseThrow().getNameVariants()
			.get(CAMEL_CASE), referenceName);
		assertEquals(COMPOUND, reference.getSortableAttributeCompoundByName(expected, CAMEL_CASE)
			.orElseThrow().getName(), referenceName);
		final String otherVariant = COMPOUND.equals(expected) ? STORED_VARIANT : COMPOUND;
		assertTrue(reference.getSortableAttributeCompoundByName(otherVariant, CAMEL_CASE).isEmpty(), referenceName);
	}
}
