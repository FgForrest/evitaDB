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

package io.evitadb.externalApi.rest.api.catalog;

import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.catalog.dataApi.model.entity.attribute.AttributesDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.AttributeSchemasDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ReferenceSchemaDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.SortableAttributeCompoundSchemasDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.SortableAttributeCompoundsSchemaProviderDescriptor;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.rest.api.catalog.dataApi.model.entity.GlobalAttributesDescriptor;
import io.evitadb.externalApi.rest.configuration.RestOptions;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Set;

import static io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement.attributeElement;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.REST;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies that the catalog OpenAPI document describes a reference's attributes and sortable attribute compounds
 * with the reference's own schemas, not with those of the entity that owns the reference.
 *
 * The fixture gives the entity and its references disjoint attribute and compound names, so a reference object
 * filled from the wrong schema is told apart by its property names alone.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@ExtendWith(EvitaParameterResolver.class)
@Tag(REST)
@Tag(EXTERNAL_API)
@Tag(SCHEMA)
@Tag(REFERENCE)
@DisplayName("REST OpenAPI objects of entity references")
class CatalogRestReferenceObjectsTest {

	private static final String REFERENCE_OBJECTS = "CatalogRestReferenceObjects";
	private static final String ENTITY_PRODUCT = "product";
	private static final String REFERENCE_BRAND = "brand";
	private static final String REFERENCE_STORE = "store";
	private static final String ATTRIBUTE_CODE = "code";
	private static final String ATTRIBUTE_NAME = "name";
	private static final String ATTRIBUTE_MARKET_SHARE = "marketShare";
	private static final String ATTRIBUTE_FOUNDED = "founded";
	private static final String ATTRIBUTE_CAPACITY = "capacity";
	private static final String COMPOUND_CODE_NAME = "codeName";
	private static final String COMPOUND_FOUNDED_MARKET_SHARE = "foundedMarketShare";

	/**
	 * Defines a product whose entity attributes and compound differ from those of its `brand` reference, plus a
	 * `store` reference that has attributes but no compound, and builds the catalog OpenAPI document without a server.
	 *
	 * @param evita the evitaDB instance holding the test catalog
	 * @return the built OpenAPI document and the product schema it was built from
	 */
	@DataSet(value = REFERENCE_OBJECTS, destroyAfterClass = true)
	@Nonnull
	DataCarrier setUp(@Nonnull Evita evita) {
		final EntitySchemaContract productSchema = evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(ENTITY_PRODUCT)
					.withAttribute(ATTRIBUTE_CODE, String.class, whichIs -> whichIs.sortable())
					.withAttribute(ATTRIBUTE_NAME, String.class, whichIs -> whichIs.sortable())
					.withSortableAttributeCompound(
						COMPOUND_CODE_NAME, attributeElement(ATTRIBUTE_CODE), attributeElement(ATTRIBUTE_NAME)
					)
					.withReferenceTo(
						REFERENCE_BRAND, "brand", Cardinality.ZERO_OR_ONE,
						whichIs -> whichIs
							.indexed()
							.withAttribute(ATTRIBUTE_MARKET_SHARE, BigDecimal.class, thatIs -> thatIs.sortable())
							.withAttribute(ATTRIBUTE_FOUNDED, OffsetDateTime.class, thatIs -> thatIs.sortable())
							.withSortableAttributeCompound(
								COMPOUND_FOUNDED_MARKET_SHARE,
								attributeElement(ATTRIBUTE_FOUNDED),
								attributeElement(ATTRIBUTE_MARKET_SHARE)
							)
					)
					.withReferenceTo(
						REFERENCE_STORE, "store", Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs.withAttribute(ATTRIBUTE_CAPACITY, Long.class)
					)
					.updateVia(session);
				return session.getEntitySchemaOrThrowException(ENTITY_PRODUCT);
			}
		);

		final OpenAPI openApi = new CatalogRestBuilder(
			new RestOptions("localhost:5555"),
			HeaderOptions.builder().build(),
			evita,
			evita.getCatalogInstanceOrThrowException(TEST_CATALOG)
		).build().openApi();

		return new DataCarrier("openApi", openApi, "productSchema", productSchema);
	}

	/**
	 * Covers the objects the schema API describes a reference schema with.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Schema API")
	class SchemaApi {

		/**
		 * The reference's compounds object must list the reference's compound, never the entity's.
		 *
		 * @param openApi       the catalog OpenAPI document
		 * @param productSchema the schema of the entity owning the reference
		 */
		@Test
		@UseDataSet(REFERENCE_OBJECTS)
		@DisplayName("Should declare the reference's compounds when the entity has different compounds")
		void shouldDeclareReferenceCompoundsWhenEntityHasDifferentCompounds(
			@Nonnull OpenAPI openApi,
			@Nonnull EntitySchemaContract productSchema
		) {
			final ReferenceSchemaContract brand = productSchema.getReferenceOrThrowException(REFERENCE_BRAND);
			final Schema<?> compounds = getComponent(
				openApi, SortableAttributeCompoundSchemasDescriptor.THIS.name(productSchema, brand)
			);

			assertDeclaresExactly(compounds, Set.of(COMPOUND_FOUNDED_MARKET_SHARE));
		}

		/**
		 * The reference's attributes object must list the reference's attributes, never the entity's.
		 *
		 * @param openApi       the catalog OpenAPI document
		 * @param productSchema the schema of the entity owning the reference
		 */
		@Test
		@UseDataSet(REFERENCE_OBJECTS)
		@DisplayName("Should declare the reference's attributes when the entity has different attributes")
		void shouldDeclareReferenceAttributesWhenEntityHasDifferentAttributes(
			@Nonnull OpenAPI openApi,
			@Nonnull EntitySchemaContract productSchema
		) {
			final ReferenceSchemaContract brand = productSchema.getReferenceOrThrowException(REFERENCE_BRAND);
			final Schema<?> attributes = getComponent(
				openApi, AttributeSchemasDescriptor.THIS.name(productSchema, brand)
			);

			assertDeclaresExactly(attributes, Set.of(ATTRIBUTE_MARKET_SHARE, ATTRIBUTE_FOUNDED));
		}

		/**
		 * A reference without compounds gets no compounds property, whatever compounds the entity has.
		 *
		 * @param openApi       the catalog OpenAPI document
		 * @param productSchema the schema of the entity owning the reference
		 */
		@Test
		@UseDataSet(REFERENCE_OBJECTS)
		@DisplayName("Should omit the compounds property when only the entity has compounds")
		void shouldOmitCompoundsPropertyWhenOnlyEntityHasCompounds(
			@Nonnull OpenAPI openApi,
			@Nonnull EntitySchemaContract productSchema
		) {
			final ReferenceSchemaContract store = productSchema.getReferenceOrThrowException(REFERENCE_STORE);
			final Schema<?> storeReference = getComponent(
				openApi, ReferenceSchemaDescriptor.THIS_SPECIFIC.name(productSchema, store)
			);

			assertFalse(
				getPropertyNames(storeReference)
					.contains(SortableAttributeCompoundsSchemaProviderDescriptor.SORTABLE_ATTRIBUTE_COMPOUNDS.name()),
				"A reference without compounds must not declare a compounds property"
			);
			final String storeCompoundsName =
				SortableAttributeCompoundSchemasDescriptor.THIS.name(productSchema, store);
			assertNull(
				openApi.getComponents().getSchemas().get(storeCompoundsName),
				"A reference without compounds must not register a compounds object"
			);
		}
	}

	/**
	 * Covers the objects the data API describes the attributes of a fetched reference with.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Data API")
	class DataApi {

		/**
		 * In the single-locale entity variant, the reference's attributes object must list the reference's attributes.
		 *
		 * @param openApi       the catalog OpenAPI document
		 * @param productSchema the schema of the entity owning the reference
		 */
		@Test
		@UseDataSet(REFERENCE_OBJECTS)
		@DisplayName("Should declare the reference's attributes in the localized entity when the entity's differ")
		void shouldDeclareReferenceAttributesInLocalizedEntityWhenEntityHasDifferentAttributes(
			@Nonnull OpenAPI openApi,
			@Nonnull EntitySchemaContract productSchema
		) {
			final ReferenceSchemaContract brand = productSchema.getReferenceOrThrowException(REFERENCE_BRAND);
			final Schema<?> attributes = getComponent(
				openApi, AttributesDescriptor.THIS.name(productSchema, brand)
			);

			assertDeclaresExactly(attributes, Set.of(ATTRIBUTE_MARKET_SHARE, ATTRIBUTE_FOUNDED));
		}

		/**
		 * In the sectioned entity variant, the global section of the reference's attributes must list the reference's
		 * non-localized attributes.
		 *
		 * @param openApi       the catalog OpenAPI document
		 * @param productSchema the schema of the entity owning the reference
		 */
		@Test
		@UseDataSet(REFERENCE_OBJECTS)
		@DisplayName("Should declare the reference's attributes in the sectioned entity when the entity's differ")
		void shouldDeclareReferenceAttributesInSectionedEntityWhenEntityHasDifferentAttributes(
			@Nonnull OpenAPI openApi,
			@Nonnull EntitySchemaContract productSchema
		) {
			final ReferenceSchemaContract brand = productSchema.getReferenceOrThrowException(REFERENCE_BRAND);
			final Schema<?> globalAttributes = getComponent(
				openApi, GlobalAttributesDescriptor.THIS.name(productSchema, brand)
			);

			assertDeclaresExactly(globalAttributes, Set.of(ATTRIBUTE_MARKET_SHARE, ATTRIBUTE_FOUNDED));
		}
	}

	/**
	 * Returns a component schema of the document, failing when it is not registered.
	 *
	 * @param openApi the OpenAPI document
	 * @param name    the component name
	 * @return the registered component schema
	 */
	@Nonnull
	private static Schema<?> getComponent(@Nonnull OpenAPI openApi, @Nonnull String name) {
		final Schema<?> schema = openApi.getComponents().getSchemas().get(name);
		assertNotNull(schema, "Component `" + name + "` must be registered");
		return schema;
	}

	/**
	 * Asserts that the object declares exactly the expected properties.
	 *
	 * @param object   the object schema
	 * @param expected the expected property names
	 */
	private static void assertDeclaresExactly(@Nonnull Schema<?> object, @Nonnull Set<String> expected) {
		assertEquals(expected, getPropertyNames(object), "Declared properties of `" + object.getName() + "`");
	}

	/**
	 * Returns the names of the properties the object declares.
	 *
	 * @param object the object schema
	 * @return the declared property names, empty when it declares none
	 */
	@Nonnull
	private static Set<String> getPropertyNames(@Nonnull Schema<?> object) {
		return object.getProperties() == null ? Set.of() : Set.copyOf(object.getProperties().keySet());
	}
}
