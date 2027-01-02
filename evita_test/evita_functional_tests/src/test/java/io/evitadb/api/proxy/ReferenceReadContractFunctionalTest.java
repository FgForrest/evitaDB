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

package io.evitadb.api.proxy;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.annotation.Attribute;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.ParentEntity;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.data.annotation.Reference;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.annotation.ReferencedEntity;
import io.evitadb.api.requestResponse.data.annotation.ReferencedEntityGroup;
import io.evitadb.api.requestResponse.data.annotation.ReflectedReference;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaEditor;
import io.evitadb.core.Evita;
import io.evitadb.test.Entities;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PROXY;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies what a custom read contract returns for the references of an entity: the references themselves, their
 * attributes, the referenced entity and its group, and the parent entity.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("References read through a custom contract")
@ExtendWith(EvitaParameterResolver.class)
@Tag(CONTRACT)
@Tag(PROXY)
@Tag(REFERENCE)
class ReferenceReadContractFunctionalTest {
	private static final String DATA_SET = "referenceReadContract";
	private static final String CODE = "code";
	private static final String BRAND = "brand";
	private static final String PRODUCTS = "products";
	private static final String PARAMETERS = "parameters";
	private static final String SUPPLIER_ITEM = "supplierItem";
	private static final String MANUFACTURER = "manufacturer";
	private static final String REGION = "region";
	private static final String PRIORITY = "priority";
	private static final String POSITION = "position";
	private static final String STATE = "state";
	private static final String ALIASES = "aliases";
	private static final String LABEL = "label";
	private static final String HINTS = "hints";
	/**
	 * Product with all references. The reference to the first parameter has a group and all attributes, the one to
	 * the second parameter has neither.
	 */
	private static final int LINKED_PRODUCT = 1;
	/**
	 * Product without any reference.
	 */
	private static final int UNLINKED_PRODUCT = 2;
	/**
	 * Fetches the references with their attributes in English, without the bodies of the referenced entities.
	 */
	private static final EntityContentRequire[] REFERENCES_ONLY = {
		referenceContentAllWithAttributes(), dataInLocales(Locale.ENGLISH)
	};
	/**
	 * Fetches the references with their attributes in all locales and the bodies of the referenced entities.
	 */
	private static final EntityContentRequire[] REFERENCES_WITH_BODIES = {
		referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()), dataInLocalesAll()
	};

	/**
	 * Stores the products and the entities they refer to.
	 *
	 * @param evita the evitaDB instance
	 * @return empty carrier, the tests know the stored values
	 */
	@DataSet(DATA_SET)
	@Nonnull
	DataCarrier setUp(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			for (final String type : List.of(Entities.BRAND, Entities.PARAMETER, Entities.PARAMETER_GROUP)) {
				session.defineEntitySchema(type)
					.withoutGeneratedPrimaryKey()
					.withAttribute(CODE, String.class)
					.updateVia(session);
			}
			session.defineEntitySchema(Entities.CATEGORY)
				.withoutGeneratedPrimaryKey()
				.withHierarchy()
				.withAttribute(CODE, String.class)
				.updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withLocale(Locale.ENGLISH, Locale.GERMAN)
				.withReferenceToEntity(
					BRAND, Entities.BRAND, Cardinality.ZERO_OR_ONE, ReferenceSchemaEditor::indexedForFiltering
				)
				.withReferenceToEntity(
					PARAMETERS, Entities.PARAMETER, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs
						.withGroupTypeRelatedToEntity(Entities.PARAMETER_GROUP)
						.withAttribute(PRIORITY, Long.class, AttributeSchemaEditor::nullable)
						.withAttribute(POSITION, Integer.class, AttributeSchemaEditor::nullable)
						.withAttribute("rank", Integer.class, it -> it.nullable().withDefaultValue(100))
						.withAttribute(STATE, String.class, AttributeSchemaEditor::nullable)
						.withAttribute(ALIASES, String[].class, AttributeSchemaEditor::nullable)
						.withAttribute(LABEL, String.class, thatIs -> thatIs.localized().nullable())
						.withAttribute(HINTS, String[].class, thatIs -> thatIs.localized().nullable())
				)
				// the supplier items live outside evitaDB, only their groups are stored in it
				.withReferenceTo(
					SUPPLIER_ITEM, SUPPLIER_ITEM, Cardinality.ZERO_OR_ONE,
					whichIs -> whichIs.withGroupTypeRelatedToEntity(Entities.PARAMETER_GROUP)
				)
				// the opposite case: the manufacturers are stored in evitaDB, the regions they belong to are not
				.withReferenceToEntity(
					MANUFACTURER, Entities.BRAND, Cardinality.ZERO_OR_ONE, whichIs -> whichIs.withGroupType(REGION)
				)
				.updateVia(session);
			session.defineEntitySchema(Entities.BRAND)
				.withReflectedReferenceToEntity(PRODUCTS, Entities.PRODUCT, BRAND)
				.updateVia(session);
			session.createNewEntity(Entities.BRAND, 1).setAttribute(CODE, "acme").upsertVia(session);
			session.createNewEntity(Entities.PARAMETER_GROUP, 1).setAttribute(CODE, "size").upsertVia(session);
			session.createNewEntity(Entities.PARAMETER_GROUP, 2).setAttribute(CODE, "material").upsertVia(session);
			session.createNewEntity(Entities.PARAMETER, 3).setAttribute(CODE, "depth").upsertVia(session);
			session.createNewEntity(Entities.PARAMETER, 1).setAttribute(CODE, "width").upsertVia(session);
			session.createNewEntity(Entities.PARAMETER, 2).setAttribute(CODE, "height").upsertVia(session);
			session.createNewEntity(Entities.CATEGORY, 1).setAttribute(CODE, "root").upsertVia(session);
			session.createNewEntity(Entities.CATEGORY, 2).setParent(1).setAttribute(CODE, "child").upsertVia(session);
			session.createNewEntity(Entities.PRODUCT, LINKED_PRODUCT)
				.setReference(BRAND, 1)
				.setReference(SUPPLIER_ITEM, 77, whichIs -> whichIs.setGroup(1))
				.setReference(MANUFACTURER, 1, whichIs -> whichIs.setGroup(33))
				.setReference(
					PARAMETERS, 1,
					whichIs -> whichIs
						.setGroup(1)
						.setAttribute(PRIORITY, 10L)
						.setAttribute(POSITION, 4)
						.setAttribute(STATE, State.APPROVED.name())
						.setAttribute(ALIASES, new String[]{"w", "wide"})
						.setAttribute(LABEL, Locale.ENGLISH, "Width")
						.setAttribute(LABEL, Locale.GERMAN, "Breite")
						.setAttribute(HINTS, Locale.ENGLISH, new String[]{"in", "ft"})
						.setAttribute(HINTS, Locale.GERMAN, new String[]{"mm", "cm"})
				)
				.setReference(PARAMETERS, 2)
				.upsertVia(session);
			session.createNewEntity(Entities.PRODUCT, UNLINKED_PRODUCT).upsertVia(session);
			session.createNewEntity(Entities.PRODUCT, 30)
				.setReference(PARAMETERS, 3, link -> link.setGroup(1))
				.setReference(PARAMETERS, 1, link -> link.setGroup(2))
				.setReference(PARAMETERS, 2)
				.upsertVia(session);
		});
		return new DataCarrier();
	}

	/**
	 * Loads an entity as the given contract.
	 *
	 * @param session      the session to read in
	 * @param contractType the custom contract
	 * @param primaryKey   the primary key of the entity
	 * @param content      the content to fetch
	 * @param <T>          type of the contract
	 * @return the entity
	 */
	@Nonnull
	private static <T extends Serializable> T fetch(
		@Nonnull EvitaSessionContract session,
		@Nonnull Class<T> contractType,
		int primaryKey,
		@Nonnull EntityContentRequire... content
	) {
		return session.getEntity(contractType, primaryKey, content).orElseThrow();
	}

	/**
	 * Loads the reference of the linked product to one of its parameters.
	 *
	 * @param session     the session to read in
	 * @param parameterId the primary key of the parameter
	 * @param content     the content to fetch
	 * @return the reference
	 */
	@Nonnull
	private static ProductParameter fetchParameter(
		@Nonnull EvitaSessionContract session,
		int parameterId,
		@Nonnull EntityContentRequire... content
	) {
		return fetch(session, ProductContract.class, LINKED_PRODUCT, content)
			.getParameters()
			.stream()
			.filter(it -> it.getPrimaryKey() == parameterId)
			.findFirst()
			.orElseThrow();
	}

	@Nested
	@DisplayName("References of an entity")
	class ReferencesTest {

		/**
		 * The contract chooses how much of the reference it wants to see.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the reference in every documented return type")
		@UseDataSet(DATA_SET)
		void shouldReturnReferenceWhenReadInEveryDocumentedReturnType(@Nonnull EvitaSessionContract session) {
			final ProductContract product = fetch(
				session, ProductContract.class, LINKED_PRODUCT, REFERENCES_WITH_BODIES
			);

			assertEquals("acme", product.getBrandIfPresent().orElseThrow().getCode());
			assertEquals(new EntityReference(Entities.BRAND, 1), product.getBrandReference());
			assertEquals(1, product.getBrandReferenceContract().getReferencedPrimaryKey());
			assertEquals(BRAND, product.getBrandReferenceContract().getReferenceName());
			assertEquals(1, product.getBrandId());
			assertEquals(OptionalInt.of(1), product.getBrandIdIfPresent());
			assertEquals(OptionalLong.of(1L), product.getBrandIdAsLongIfPresent());
			assertEquals(1L, product.getBrandIdAsLong());
			assertArrayEquals(new int[]{1, 2}, product.getParameterIdsIfPresent().orElseThrow());
			assertEquals(2, product.getParametersAsArrayIfPresent().orElseThrow().length);
			assertEquals(1, product.getParametersAsArrayIfPresent().orElseThrow()[0].getPrimaryKey());
		}

		/**
		 * The references were fetched, so the entity is known to have none.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return null or an empty wrapper when there is no reference")
		@UseDataSet(DATA_SET)
		void shouldReturnNullOrEmptyWhenEntityHasNoReference(@Nonnull EvitaSessionContract session) {
			final ProductContract product = fetch(session, ProductContract.class, UNLINKED_PRODUCT, REFERENCES_ONLY);

			assertEquals(Optional.empty(), product.getBrandIfPresent());
			assertNull(product.getBrandReference());
			assertNull(product.getBrandId());
			assertEquals(OptionalInt.empty(), product.getBrandIdIfPresent());
			assertEquals(OptionalLong.empty(), product.getBrandIdAsLongIfPresent());
			assertEquals(List.of(), product.getParameters());
			assertEquals(Optional.empty(), product.getParameterIdsIfPresent());
			assertEquals(Optional.empty(), product.getParametersAsArrayIfPresent());
		}

		/**
		 * An entity with references must not look like an entity without them.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should tell missing references from references that were not fetched")
		@UseDataSet(DATA_SET)
		void shouldReportMissingContextWhenReferencesWereNotFetched(@Nonnull EvitaSessionContract session) {
			final ProductContract product = fetch(session, ProductContract.class, LINKED_PRODUCT);

			assertThrows(ContextMissingException.class, product::getParameters);
			assertAll(
				() -> assertThrows(ContextMissingException.class, product::getBrandReference),
				() -> assertThrows(ContextMissingException.class, product::getBrandIfPresentOrThrow)
			);
			assertThrows(ContextMissingException.class, product::getBrandIdIfPresentOrThrow);
			assertEquals(Optional.empty(), product.getBrandIfPresent());
			assertNull(product.getBrandId());
			assertEquals(OptionalInt.empty(), product.getBrandIdIfPresent());
			assertEquals(Optional.empty(), product.getParameterIdsIfPresent());
			assertEquals(Optional.empty(), product.getParametersAsArrayIfPresent());
		}

	}

	@Nested
	@DisplayName("Attributes of a reference")
	class ReferenceAttributesTest {

		/**
		 * The rules are the same as for the attributes of an entity.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the same attribute value in every documented return type")
		@UseDataSet(DATA_SET)
		void shouldReturnSameAttributeValueWhenReadInEveryDocumentedReturnType(
			@Nonnull EvitaSessionContract session
		) {
			final ProductParameter parameter = fetchParameter(session, 1, REFERENCES_ONLY);

			assertEquals(10, parameter.getPriorityAsInteger());
			assertEquals(Optional.of(10L), parameter.getPriorityIfPresent());
			assertEquals(OptionalInt.of(4), parameter.getPositionIfPresent());
			assertEquals(State.APPROVED, parameter.getState());
			assertEquals(Optional.of(State.APPROVED), parameter.getStateIfPresent());
			assertArrayEquals(new String[]{"w", "wide"}, parameter.getAliases());
			assertEquals(List.of("w", "wide"), parameter.getAliasesAsList());
			assertEquals(List.of("w", "wide"), List.copyOf(parameter.getAliasesAsCollection()));
			assertEquals(Set.of("w", "wide"), parameter.getAliasesAsSet());
			assertEquals(Optional.of(List.of("w", "wide")), parameter.getAliasesIfPresent());
			assertArrayEquals(new String[]{"in", "ft"}, parameter.getHints());
			assertEquals(List.of("in", "ft"), parameter.getHintsAsList());
			assertEquals(Set.of("in", "ft"), parameter.getHintsAsSet());
			assertEquals(Optional.empty(), parameter.getHintsAsSetIfPresent(Locale.GERMAN));
		}

		/**
		 * With several fetched locales the argument chooses the translation in every return type.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the translation in the passed locale when several locales were fetched")
		@UseDataSet(DATA_SET)
		void shouldReturnTranslationInPassedLocaleWhenSeveralLocalesWereFetched(
			@Nonnull EvitaSessionContract session
		) {
			final ProductParameter parameter = fetchParameter(session, 1, REFERENCES_WITH_BODIES);

			assertEquals(Optional.of("Width"), parameter.getLabelIfPresent(Locale.ENGLISH));
			assertEquals(Optional.of("Breite"), parameter.getLabelIfPresent(Locale.GERMAN));
			assertArrayEquals(new String[]{"mm", "cm"}, parameter.getHints(Locale.GERMAN));
			assertEquals(List.of("mm", "cm"), parameter.getHintsAsList(Locale.GERMAN));
			assertEquals(Set.of("mm", "cm"), parameter.getHintsAsSet(Locale.GERMAN));
			assertEquals(Optional.of(Set.of("mm", "cm")), parameter.getHintsAsSetIfPresent(Locale.GERMAN));
		}

		/**
		 * The attributes were fetched, so the reference is known to have none.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return null or an empty wrapper when the attribute is not set")
		@UseDataSet(DATA_SET)
		void shouldReturnNullOrEmptyWhenAttributeIsNotSet(@Nonnull EvitaSessionContract session) {
			final ProductParameter parameter = fetchParameter(session, 2, REFERENCES_ONLY);

			assertNull(parameter.getPriorityAsInteger());
			assertEquals(Optional.empty(), parameter.getPriorityIfPresent());
			assertEquals(OptionalInt.empty(), parameter.getPositionIfPresent());
			assertNull(parameter.getState());
			assertNull(parameter.getAliases());
			assertEquals(List.of(), parameter.getAliasesAsList());
			assertEquals(Set.of(), parameter.getAliasesAsSet());
			assertEquals(Optional.empty(), parameter.getAliasesIfPresent());
			assertEquals(List.of(), parameter.getHintsAsList());
			assertEquals(Set.of(), parameter.getHintsAsSet());
		}

		/**
		 * The reference itself was fetched without its attributes.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should tell a missing attribute from an attribute that was not fetched")
		@UseDataSet(DATA_SET)
		void shouldReportMissingContextWhenAttributesWereNotFetched(@Nonnull EvitaSessionContract session) {
			final ProductParameter parameter = fetchParameter(session, 1, referenceContentAll());

			assertThrows(ContextMissingException.class, parameter::getLabelOrThrow);
			assertNull(parameter.getPriorityAsInteger());
			assertEquals(Optional.empty(), parameter.getPriorityIfPresent());
			assertEquals(OptionalInt.empty(), parameter.getPositionIfPresent());
			assertNull(parameter.getAliases());
			assertAll(
				() -> assertEquals(Optional.empty(), parameter.getAliasesIfPresent()),
				() -> assertEquals(List.of(), parameter.getAliasesAsList()),
				() -> assertEquals(Set.of(), parameter.getAliasesAsSet()),
				() -> assertEquals(Optional.empty(), parameter.getRank()),
				() -> assertThrows(ContextMissingException.class, parameter::getPositionIfPresentOrThrow)
			);
		}

	}

	@Nested
	@DisplayName("Referenced entity and its group")
	class ReferencedEntityTest {

		/**
		 * The same two entities as a primary key, a pointer and a body.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the referenced entity and its group in every documented form")
		@UseDataSet(DATA_SET)
		void shouldReturnReferencedEntityAndGroupWhenReadInEveryDocumentedForm(
			@Nonnull EvitaSessionContract session
		) {
			final ProductParameter parameter = fetchParameter(session, 1, REFERENCES_WITH_BODIES);

			assertEquals(new EntityReference(Entities.PARAMETER, 1), parameter.getParameterClassifier());
			assertEquals("width", parameter.getParameter().getCode());
			assertEquals(1, parameter.getGroupId());
			assertEquals(1, parameter.getGroupClassifier().orElseThrow().getPrimaryKey());
			assertEquals("size", parameter.getGroup().getCode());
			assertEquals("size", parameter.getGroupIfPresent().orElseThrow().getCode());
		}

		/**
		 * The reference says whether there is a group, so a missing group is not missing context.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should tell a missing group from a group whose body was not fetched")
		@UseDataSet(DATA_SET)
		void shouldReportMissingContextOnlyWhenGroupExists(@Nonnull EvitaSessionContract session) {
			final ProductParameter withGroup = fetchParameter(session, 1, REFERENCES_ONLY);
			final ProductParameter withoutGroup = fetchParameter(session, 2, REFERENCES_ONLY);

			assertEquals(1, withGroup.getGroupId());
			assertThrows(ContextMissingException.class, withGroup::getGroup);
			assertEquals(Optional.empty(), withGroup.getGroupIfPresent());
			assertThrows(ContextMissingException.class, withGroup::getParameter);

			assertNull(withoutGroup.getGroupId());
			assertEquals(Optional.empty(), withoutGroup.getGroupClassifier());
			assertNull(withoutGroup.getGroup());
			assertEquals(Optional.empty(), withoutGroup.getGroupIfPresent());
		}

		/**
		 * Fetching a group body provides enough context for a direct group getter.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Reads the group directly when only the group body was fetched")
		@UseDataSet(DATA_SET)
		void shouldReturnGroupDirectlyWhenReferencedEntityBodyWasNotFetched(@Nonnull EvitaSessionContract session) {
			final ProductContract product = fetch(
				session, ProductContract.class, LINKED_PRODUCT, referenceContent(SUPPLIER_ITEM, entityGroupFetchAll())
			);
			assertEquals("size", product.getSupplierGroup().getCode());
		}

		/**
		 * Reads groups when their keys also identify targets on other links.
		 *
		 * @param session the active session
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Resolves group membership before reading a cached group")
		void shouldResolveGroupByItsOwnKey(@Nonnull EvitaSessionContract session) {
			final ProductContract product = fetch(
				session, ProductContract.class, 30, referenceContent(PARAMETERS, entityGroupFetchAll())
			);
			assertEquals("size", product.getParameterGroup(3).getCode());
			assertEquals("material", product.getParameterGroup(1).getCode());

			final ProductContract another = fetch(
				session, ProductContract.class, 30, referenceContent(PARAMETERS, entityGroupFetchAll())
			);
			assertEquals("material", another.getParameterGroup(1).getCode());
			assertNull(another.getParameterGroup(2));
		}

		/**
		 * Lists of bodies read the available bodies, while a single body can report missing context.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Returns an empty list when reference bodies were omitted")
		@UseDataSet(DATA_SET)
		void shouldReturnEmptyListWhenOnlyReferencePointersWereFetched(@Nonnull EvitaSessionContract session) {
			final ProductContract product = fetch(
				session, ProductContract.class, LINKED_PRODUCT, referenceContentAll()
			);
			assertEquals(List.of(), product.getParameterBodies());
			assertThrows(ContextMissingException.class, product::getBrandOrThrow);
		}

		/**
		 * The group is stored in evitaDB even though the referenced entity is not.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the group when only the group is managed by evitaDB")
		@UseDataSet(DATA_SET)
		void shouldReturnGroupWhenReferencedEntityIsNotManaged(@Nonnull EvitaSessionContract session) {
			final SupplierItem supplierItem = fetch(
				session, ProductContract.class, LINKED_PRODUCT, REFERENCES_WITH_BODIES
			).getSupplierItem();

			assertEquals(77, supplierItem.getItemId());
			assertEquals("size", supplierItem.getGroup().getCode());
		}

		/**
		 * The body of the group can never be fetched, but the contract that mentions it must stay readable.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should keep the rest of the reference readable when only the group is not managed by evitaDB")
		@UseDataSet(DATA_SET)
		void shouldKeepRestOfReferenceReadableWhenGroupIsNotManaged(@Nonnull EvitaSessionContract session) {
			final Manufacturer manufacturer = fetch(
				session, ProductContract.class, LINKED_PRODUCT, REFERENCES_WITH_BODIES
			).getManufacturer();
			final ManufacturerRecord manufacturerRecord = fetch(
				session, ManufacturedProductRecord.class, LINKED_PRODUCT, REFERENCES_WITH_BODIES
			).manufacturer();

			assertEquals("acme", manufacturer.getBrand().getCode());
			assertEquals(33, manufacturer.getRegionId());
			assertNull(manufacturer.getRegion());
			assertEquals(33, manufacturerRecord.regionId());
			assertNull(manufacturerRecord.region());
		}

	}

	@Nested
	@DisplayName("References passed to a record")
	class RecordTest {

		/**
		 * The record sees the same reference as the interface.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should fill a record with the reference, its attributes and the referenced bodies")
		@UseDataSet(DATA_SET)
		void shouldFillRecordWithReference(@Nonnull EvitaSessionContract session) {
			final ProductRecord product = fetch(
				session, ProductRecord.class, LINKED_PRODUCT,
				referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()),
				dataInLocales(Locale.GERMAN)
			);

			assertEquals(new CodeRecord(1, "acme"), product.brand());
			assertEquals(1L, product.brandId());
			assertEquals(1, product.brandReference().getReferencedPrimaryKey());
			final ParameterRecord parameter = product.parameters().get(0);
			assertEquals(1, parameter.id());
			assertEquals(10L, parameter.priority());
			assertEquals(State.APPROVED, parameter.state());
			assertArrayEquals(new String[]{"w", "wide"}, parameter.aliases());
			assertEquals(List.of("w", "wide"), parameter.aliasesAsList());
			assertEquals(Set.of("w", "wide"), parameter.aliasesAsSet());
			assertEquals("Breite", parameter.label());
			assertArrayEquals(new String[]{"mm", "cm"}, parameter.hints());
			assertEquals(List.of("mm", "cm"), parameter.hintsAsList());
			assertEquals(Set.of("mm", "cm"), parameter.hintsAsSet());
			assertEquals(1, parameter.groupId());
			assertEquals(new EntityReference(Entities.PARAMETER_GROUP, 1), parameter.groupClassifier());
			assertEquals(new GroupRecord(1, "size"), parameter.group());
		}

		/**
		 * A record has no other way to say "not fetched" than null or an empty collection.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should create a record of the reference when its attributes were not fetched")
		@UseDataSet(DATA_SET)
		void shouldCreateRecordWhenReferenceAttributesWereNotFetched(@Nonnull EvitaSessionContract session) {
			final ProductRecord product = fetch(session, ProductRecord.class, LINKED_PRODUCT, referenceContentAll());

			assertNull(product.brand());
			final ParameterRecord parameter = product.parameters().get(0);
			assertEquals(1, parameter.id());
			assertNull(parameter.priority());
			assertNull(parameter.state());
			assertNull(parameter.aliases());
			assertEquals(List.of(), parameter.aliasesAsList());
			assertEquals(Set.of(), parameter.aliasesAsSet());
			assertNull(parameter.label());
			assertNull(parameter.hints());
			assertEquals(List.of(), parameter.hintsAsList());
			assertEquals(Set.of(), parameter.hintsAsSet());
			assertEquals(1, parameter.groupId());
			assertNull(parameter.group());
		}

		/**
		 * Unfetched translations leave the localized record components empty.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Leaves localized record components empty when no locale was fetched")
		@UseDataSet(DATA_SET)
		void shouldLeaveReferenceRecordAttributesEmptyWhenNoLocaleWasFetched(@Nonnull EvitaSessionContract session) {
			final ProductRecord product = fetch(
				session, ProductRecord.class, LINKED_PRODUCT, referenceContentAllWithAttributes()
			);
			final ParameterRecord reference = product.parameters().get(0);
			assertNull(reference.label());
			assertNull(reference.hints());
			assertEquals(List.of(), reference.hintsAsList());
			assertEquals(Set.of(), reference.hintsAsSet());
		}

		/**
		 * A pointer has the same missing-value convention as a primary key or a referenced body.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Leaves a record pointer empty when the reference was omitted")
		@UseDataSet(DATA_SET)
		void shouldLeaveRecordPointerEmptyWhenReferenceWasNotFetched(@Nonnull EvitaSessionContract session) {
			final ProductRecord product = fetch(session, ProductRecord.class, LINKED_PRODUCT);
			assertNull(product.brandPointer());
			assertNull(product.brandId());
			assertNull(product.brand());
		}

		/**
		 * The annotations may leave the name out when the component is called the same.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should take the name from the record component when the annotation has none")
		@UseDataSet(DATA_SET)
		void shouldTakeNameFromComponentWhenAnnotationHasNone(@Nonnull EvitaSessionContract session) {
			final NamelessProductRecord product = fetch(
				session, NamelessProductRecord.class, LINKED_PRODUCT, REFERENCES_ONLY
			);

			assertEquals(1, product.brand());
			assertEquals(10L, product.parameters().get(0).priority());
			assertArrayEquals(
				new int[]{LINKED_PRODUCT},
				fetch(session, NamelessBrandRecord.class, 1, referenceContentAll()).products()
			);
		}

	}

	@Nested
	@DisplayName("Parent entity")
	class ParentEntityTest {

		/**
		 * The parent may be read as the evitaDB entity itself, without any custom contract.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the parent as a sealed entity and tell when it was not fetched")
		@UseDataSet(DATA_SET)
		void shouldReturnParentAsSealedEntity(@Nonnull EvitaSessionContract session) {
			final CategoryContract child = fetch(
				session, CategoryContract.class, 2, hierarchyContent(entityFetchAll())
			);
			final CategoryContract root = fetch(session, CategoryContract.class, 1, hierarchyContent());
			final CategoryContract childAlone = fetch(session, CategoryContract.class, 2);

			assertEquals("root", child.getParent().getAttribute(CODE, String.class));
			assertEquals("root", child.getParentIfPresent().orElseThrow().getAttribute(CODE, String.class));
			assertNull(root.getParent());
			assertEquals(Optional.empty(), root.getParentIfPresent());
			assertThrows(ContextMissingException.class, childAlone::getParent);
			assertEquals(Optional.empty(), childAlone.getParentIfPresent());
		}

		/**
		 * Optional parent getters declaring the exception report the missing hierarchy.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Reports missing parent context for optional getters")
		@UseDataSet(DATA_SET)
		void shouldThrowWhenParentWasNotFetched(@Nonnull EvitaSessionContract session) {
			final CategoryContract child = fetch(session, CategoryContract.class, 2);
			assertAll(
				() -> assertThrows(ContextMissingException.class, child::getParentIdOrThrow),
				() -> assertThrows(ContextMissingException.class, child::getParentIfPresentOrThrow)
			);
		}

	}

	/**
	 * Enum stored in a string attribute of the reference.
	 */
	public enum State {

		/**
		 * The value was checked.
		 */
		APPROVED,
		/**
		 * The value waits to be checked.
		 */
		PROPOSED

	}

	/**
	 * Read contract of the product.
	 */
	@EntityRef(Entities.PRODUCT)
	public interface ProductContract extends Serializable {
		/**
		 * Reads the group assigned to a target link.
		 *
		 * @param id the target key
		 * @return the group or null when the link is ungrouped
		 */
		@ReferenceRef(PARAMETERS)
		@Nullable ParameterGroup getParameterGroup(int id) throws ContextMissingException;

		/**
		 * @return the supplier group body
		 * @throws ContextMissingException when the group was not fetched
		 */
		@ReferenceRef(SUPPLIER_ITEM)
		@Nullable ParameterGroup getSupplierGroup() throws ContextMissingException;

		/**
		 * @return the parameter bodies that were fetched
		 * @throws ContextMissingException when the reference was not fetched
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull List<Parameter> getParameterBodies() throws ContextMissingException;

		/**
		 * @return the referenced brand body
		 * @throws ContextMissingException when the body was not fetched
		 */
		@ReferenceRef(BRAND)
		@Nullable Brand getBrandOrThrow() throws ContextMissingException;


		/**
		 * Reads the brand.
		 *
		 * @return the brand, or an empty optional when there is none
		 */
		@ReferenceRef(BRAND)
		@Nonnull
		Optional<Brand> getBrandIfPresent();

		/**
		 * @return the brand body, or an empty optional if there is no brand
		 * @throws ContextMissingException when the reference or body was not fetched
		 */
		@ReferenceRef(BRAND)
		@Nonnull Optional<Brand> getBrandIfPresentOrThrow() throws ContextMissingException;

		/**
		 * Reads the primary key of the brand.
		 *
		 * @return the primary key of the brand, or an empty optional when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@ReferenceRef(BRAND)
		@Nonnull
		OptionalInt getBrandIdIfPresentOrThrow() throws ContextMissingException;

		/**
		 * Reads the pointer to the brand.
		 *
		 * @return the pointer to the brand, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@ReferenceRef(BRAND)
		@Nullable
		EntityReferenceContract getBrandReference() throws ContextMissingException;

		/**
		 * Reads the brand.
		 *
		 * @return the brand, or null when there is none
		 */
		@ReferenceRef(BRAND)
		@Nullable
		ReferenceContract getBrandReferenceContract();

		/**
		 * Reads the primary key of the brand.
		 *
		 * @return the primary key of the brand, or null when there is none
		 */
		@ReferenceRef(BRAND)
		@Nullable
		Integer getBrandId();

		/**
		 * Reads the primary key of the brand.
		 *
		 * @return the primary key of the brand, or an empty optional when there is none
		 */
		@ReferenceRef(BRAND)
		@Nonnull
		OptionalInt getBrandIdIfPresent();

		/**
		 * Reads the primary key of the brand.
		 *
		 * @return the primary key of the brand, or an empty optional when there is none
		 */
		@ReferenceRef(BRAND)
		@Nonnull
		OptionalLong getBrandIdAsLongIfPresent();

		/**
		 * Reads the primary key of the brand.
		 *
		 * @return the primary key of the brand, or null when there is none
		 */
		@ReferenceRef(BRAND)
		@Nullable
		Long getBrandIdAsLong();

		/**
		 * Reads the parameters.
		 *
		 * @return the parameters, or an empty list when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		List<ProductParameter> getParameters() throws ContextMissingException;

		/**
		 * Reads the parameters.
		 *
		 * @return the parameters, or an empty optional when there is none
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		Optional<ProductParameter[]> getParametersAsArrayIfPresent();

		/**
		 * Reads the primary keys of the parameters.
		 *
		 * @return the primary keys of the parameters, or an empty optional when there is none
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		Optional<int[]> getParameterIdsIfPresent();

		/**
		 * Reads the supplier item.
		 *
		 * @return the supplier item, or null when there is none
		 */
		@ReferenceRef(SUPPLIER_ITEM)
		@Nullable
		SupplierItem getSupplierItem();

		/**
		 * Reads the manufacturer.
		 *
		 * @return the manufacturer, or null when there is none
		 */
		@ReferenceRef(MANUFACTURER)
		@Nullable
		Manufacturer getManufacturer();

	}

	/**
	 * Read contract of the brand.
	 */
	@EntityRef(Entities.BRAND)
	public interface Brand extends Serializable {

		/**
		 * Reads the code.
		 *
		 * @return the code
		 */
		@AttributeRef(CODE)
		@Nonnull
		String getCode();

	}

	/**
	 * Read contract of the parameter.
	 */
	@EntityRef(Entities.PARAMETER)
	public interface Parameter extends Serializable {

		/**
		 * Reads the code.
		 *
		 * @return the code
		 */
		@AttributeRef(CODE)
		@Nonnull
		String getCode();

	}

	/**
	 * Read contract of the group of parameters.
	 */
	@EntityRef(Entities.PARAMETER_GROUP)
	public interface ParameterGroup extends Serializable {

		/**
		 * Reads the code.
		 *
		 * @return the code
		 */
		@AttributeRef(CODE)
		@Nonnull
		String getCode();

	}

	/**
	 * Read contract of the reference between a product and an item kept outside evitaDB.
	 */
	public interface SupplierItem extends Serializable {

		/**
		 * Reads the primary key of the referenced entity.
		 *
		 * @return the primary key of the referenced entity
		 */
		@ReferencedEntity
		int getItemId();

		/**
		 * Reads the group of the referenced entity.
		 *
		 * @return the group of the referenced entity, or null when there is none
		 */
		@ReferencedEntityGroup
		@Nullable
		ParameterGroup getGroup();

	}

	/**
	 * Read contract of the reference between a product and its manufacturer.
	 */
	public interface Manufacturer extends Serializable {

		/**
		 * Reads the referenced entity.
		 *
		 * @return the referenced entity, or null when there is none
		 */
		@ReferencedEntity
		@Nullable
		Brand getBrand();

		/**
		 * Reads the primary key of the group of the referenced entity.
		 *
		 * @return the primary key of the group of the referenced entity, or null when there is none
		 */
		@ReferencedEntityGroup
		@Nullable
		Integer getRegionId();

		/**
		 * Reads the group of the referenced entity.
		 *
		 * @return the group of the referenced entity, or null when there is none
		 */
		@ReferencedEntityGroup
		@Nullable
		Region getRegion();

	}

	/**
	 * Read contract of the region, which is kept outside evitaDB.
	 */
	@EntityRef(REGION)
	public interface Region extends Serializable {

		/**
		 * Reads the code.
		 *
		 * @return the code
		 */
		@AttributeRef(CODE)
		@Nonnull
		String getCode();

	}

	/**
	 * Read contract of the reference between a product and a parameter.
	 */
	public interface ProductParameter extends Serializable {
		/** @return the rank, if available */
		@AttributeRef("rank")
		@Nonnull Optional<Integer> getRank();

		/**
		 * @return the position, if available
		 * @throws ContextMissingException when the attribute was not fetched
		 */
		@AttributeRef(POSITION)
		@Nonnull OptionalInt getPositionIfPresentOrThrow() throws ContextMissingException;


		/**
		 * Reads the primary key of the referenced entity.
		 *
		 * @return the primary key of the referenced entity
		 */
		@ReferencedEntity
		int getPrimaryKey();

		/**
		 * Reads the pointer to the referenced entity.
		 *
		 * @return the pointer to the referenced entity
		 */
		@ReferencedEntity
		@Nonnull
		EntityReferenceContract getParameterClassifier();

		/**
		 * Reads the referenced entity.
		 *
		 * @return the referenced entity, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@ReferencedEntity
		@Nullable
		Parameter getParameter() throws ContextMissingException;

		/**
		 * Reads the primary key of the group of the referenced entity.
		 *
		 * @return the primary key of the group of the referenced entity, or null when there is none
		 */
		@ReferencedEntityGroup
		@Nullable
		Integer getGroupId();

		/**
		 * Reads the pointer to the group of the referenced entity.
		 *
		 * @return the pointer to the group of the referenced entity, or an empty optional when there is none
		 */
		@ReferencedEntityGroup
		@Nonnull
		Optional<EntityReferenceContract> getGroupClassifier();

		/**
		 * Reads the group of the referenced entity.
		 *
		 * @return the group of the referenced entity, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@ReferencedEntityGroup
		@Nullable
		ParameterGroup getGroup() throws ContextMissingException;

		/**
		 * Reads the group of the referenced entity.
		 *
		 * @return the group of the referenced entity, or an empty optional when there is none
		 */
		@ReferencedEntityGroup
		@Nonnull
		Optional<ParameterGroup> getGroupIfPresent();

		/**
		 * Reads the priority.
		 *
		 * @return the priority, or null when there is none
		 */
		@AttributeRef(PRIORITY)
		@Nullable
		Integer getPriorityAsInteger();

		/**
		 * Reads the priority.
		 *
		 * @return the priority, or an empty optional when there is none
		 */
		@AttributeRef(PRIORITY)
		@Nonnull
		Optional<Long> getPriorityIfPresent();

		/**
		 * Reads the position.
		 *
		 * @return the position, or an empty optional when there is none
		 */
		@AttributeRef(POSITION)
		@Nonnull
		OptionalInt getPositionIfPresent();

		/**
		 * Reads the state.
		 *
		 * @return the state, or null when there is none
		 */
		@AttributeRef(STATE)
		@Nullable
		State getState();

		/**
		 * Reads the state.
		 *
		 * @return the state, or an empty optional when there is none
		 */
		@AttributeRef(STATE)
		@Nonnull
		Optional<State> getStateIfPresent();

		/**
		 * Reads the aliases.
		 *
		 * @return the aliases, or null when there is none
		 */
		@AttributeRef(ALIASES)
		@Nullable
		String[] getAliases();

		/**
		 * Reads the aliases.
		 *
		 * @return the aliases, or an empty collection when there is none
		 */
		@AttributeRef(ALIASES)
		@Nonnull
		Collection<String> getAliasesAsCollection();

		/**
		 * Reads the aliases.
		 *
		 * @return the aliases, or an empty list when there is none
		 */
		@AttributeRef(ALIASES)
		@Nonnull
		List<String> getAliasesAsList();

		/**
		 * Reads the aliases.
		 *
		 * @return the aliases, or an empty set when there is none
		 */
		@AttributeRef(ALIASES)
		@Nonnull
		Set<String> getAliasesAsSet();

		/**
		 * Reads the aliases.
		 *
		 * @return the aliases, or an empty optional when there is none
		 */
		@AttributeRef(ALIASES)
		@Nonnull
		Optional<List<String>> getAliasesIfPresent();

		/**
		 * Reads the label.
		 *
		 * @return the label, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AttributeRef(LABEL)
		@Nullable
		String getLabelOrThrow() throws ContextMissingException;

		/**
		 * Reads the label.
		 *
		 * @param locale the locale of the translation
		 * @return the label, or an empty optional when there is none
		 */
		@AttributeRef(LABEL)
		@Nonnull
		Optional<String> getLabelIfPresent(@Nonnull Locale locale);

		/**
		 * Reads the hints.
		 *
		 * @return the hints, or null when there is none
		 */
		@AttributeRef(HINTS)
		@Nullable
		String[] getHints();

		/**
		 * Reads the hints.
		 *
		 * @param locale the locale of the translation
		 * @return the hints, or null when there is none
		 */
		@AttributeRef(HINTS)
		@Nullable
		String[] getHints(@Nonnull Locale locale);

		/**
		 * Reads the hints.
		 *
		 * @return the hints, or an empty list when there is none
		 */
		@AttributeRef(HINTS)
		@Nonnull
		List<String> getHintsAsList();

		/**
		 * Reads the hints.
		 *
		 * @param locale the locale of the translation
		 * @return the hints, or an empty list when there is none
		 */
		@AttributeRef(HINTS)
		@Nonnull
		List<String> getHintsAsList(@Nonnull Locale locale);

		/**
		 * Reads the hints.
		 *
		 * @return the hints, or an empty set when there is none
		 */
		@AttributeRef(HINTS)
		@Nonnull
		Set<String> getHintsAsSet();

		/**
		 * Reads the hints.
		 *
		 * @param locale the locale of the translation
		 * @return the hints, or an empty set when there is none
		 */
		@AttributeRef(HINTS)
		@Nonnull
		Set<String> getHintsAsSet(@Nonnull Locale locale);

		/**
		 * @param locale requested translation
		 * @return the distinct values if this translation is available
		 */
		@AttributeRef(HINTS)
		@Nonnull Optional<Set<String>> getHintsAsSetIfPresent(@Nonnull Locale locale);

	}

	/**
	 * Read contract of the category.
	 */
	@EntityRef(Entities.CATEGORY)
	public interface CategoryContract extends Serializable {
		/**
		 * @return the parent primary key, or an empty optional for the root
		 * @throws ContextMissingException when the parent was not fetched
		 */
		@ParentEntity
		@Nonnull OptionalInt getParentIdOrThrow() throws ContextMissingException;

		/**
		 * @return the parent body, or an empty optional for the root
		 * @throws ContextMissingException when the parent was not fetched
		 */
		@ParentEntity
		@Nonnull Optional<CategoryContract> getParentIfPresentOrThrow() throws ContextMissingException;


		/**
		 * Reads the parent entity.
		 *
		 * @return the parent entity, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@ParentEntity
		@Nullable
		SealedEntity getParent() throws ContextMissingException;

		/**
		 * Reads the parent entity.
		 *
		 * @return the parent entity, or an empty optional when there is none
		 */
		@ParentEntity
		@Nonnull
		Optional<SealedEntity> getParentIfPresent();

	}

	/**
	 * Immutable read contract of the product.
	 *
	 * @param brand          the referenced brand
	 * @param brandId        the primary key of the referenced brand
	 * @param brandReference the reference to the brand
	 * @param brandPointer   the pointer to the brand
	 * @param parameters     the references to the parameters
	 */
	@EntityRef(Entities.PRODUCT)
	public record ProductRecord(
		@ReferenceRef(BRAND) @Nullable CodeRecord brand,
		@ReferenceRef(BRAND) @Nullable Long brandId,
		@ReferenceRef(BRAND) @Nullable ReferenceContract brandReference,
		@ReferenceRef(BRAND) @Nullable EntityReference brandPointer,
		@ReferenceRef(PARAMETERS) @Nonnull List<ParameterRecord> parameters
	) implements Serializable {
	}

	/**
	 * Immutable read contract of the brand.
	 *
	 * @param id   the primary key of the brand
	 * @param code the code of the brand
	 */
	@EntityRef(Entities.BRAND)
	public record CodeRecord(
		@PrimaryKeyRef int id,
		@AttributeRef(CODE) @Nonnull String code
	) implements Serializable {
	}

	/**
	 * Immutable read contract of the group of parameters.
	 *
	 * @param id   the primary key of the group
	 * @param code the code of the group
	 */
	@EntityRef(Entities.PARAMETER_GROUP)
	public record GroupRecord(
		@PrimaryKeyRef int id,
		@AttributeRef(CODE) @Nonnull String code
	) implements Serializable {
	}

	/**
	 * Immutable read contract of the reference between a product and a parameter.
	 *
	 * @param id              the primary key of the parameter
	 * @param priority        single number
	 * @param state           enum stored as a string
	 * @param aliases         array attribute as an array
	 * @param aliasesAsList   array attribute in stored order
	 * @param aliasesAsSet    array attribute as a set
	 * @param label           localized string
	 * @param hints           localized array attribute as an array
	 * @param hintsAsList     localized array attribute as a list
	 * @param hintsAsSet      localized array attribute as a set
	 * @param groupId         the primary key of the group
	 * @param groupClassifier the pointer to the group
	 * @param group           the group itself
	 */
	public record ParameterRecord(
		@ReferencedEntity int id,
		@AttributeRef(PRIORITY) @Nullable Long priority,
		@AttributeRef(STATE) @Nullable State state,
		@AttributeRef(ALIASES) @Nullable String[] aliases,
		@AttributeRef(ALIASES) @Nonnull List<String> aliasesAsList,
		@AttributeRef(ALIASES) @Nonnull Set<String> aliasesAsSet,
		@AttributeRef(LABEL) @Nullable String label,
		@AttributeRef(HINTS) @Nullable String[] hints,
		@AttributeRef(HINTS) @Nonnull List<String> hintsAsList,
		@AttributeRef(HINTS) @Nonnull Set<String> hintsAsSet,
		@ReferencedEntityGroup @Nullable Integer groupId,
		@ReferencedEntityGroup @Nullable EntityReferenceContract groupClassifier,
		@ReferencedEntityGroup @Nullable GroupRecord group
	) implements Serializable {
	}

	/**
	 * Immutable read contract of the product with its manufacturer.
	 *
	 * @param manufacturer the reference to the manufacturer
	 */
	@EntityRef(Entities.PRODUCT)
	public record ManufacturedProductRecord(
		@ReferenceRef(MANUFACTURER) @Nullable ManufacturerRecord manufacturer
	) implements Serializable {
	}

	/**
	 * Immutable read contract of the reference between a product and its manufacturer.
	 *
	 * @param regionId the primary key of the region
	 * @param region   the region itself
	 */
	public record ManufacturerRecord(
		@ReferencedEntityGroup @Nullable Integer regionId,
		@ReferencedEntityGroup @Nullable RegionRecord region
	) implements Serializable {
	}

	/**
	 * Immutable read contract of the region, which is kept outside evitaDB.
	 *
	 * @param id the primary key of the region
	 */
	@EntityRef(REGION)
	public record RegionRecord(
		@PrimaryKeyRef int id
	) implements Serializable {
	}

	/**
	 * Immutable read contract whose annotations carry no names.
	 *
	 * @param brand      the primary key of the brand
	 * @param parameters the references to the parameters
	 */
	@EntityRef(Entities.PRODUCT)
	public record NamelessProductRecord(
		@Reference @Nullable Integer brand,
		@Reference @Nonnull List<NamelessParameterRecord> parameters
	) implements Serializable {
	}

	/**
	 * Immutable read contract of the other side of the reference whose annotation carries no name.
	 *
	 * @param products the primary keys of the products of the brand
	 */
	@EntityRef(Entities.BRAND)
	public record NamelessBrandRecord(
		@ReflectedReference(ofName = BRAND) @Nullable int[] products
	) implements Serializable {
	}

	/**
	 * Immutable read contract of a reference whose annotations carry no names.
	 *
	 * @param priority the priority of the parameter
	 */
	public record NamelessParameterRecord(
		@Attribute @Nullable Long priority
	) implements Serializable {
	}
}
