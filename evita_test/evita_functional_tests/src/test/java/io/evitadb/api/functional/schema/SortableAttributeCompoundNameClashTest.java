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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SessionTraits;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.exception.AttributeAlreadyPresentInEntitySchemaException;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaEditor.ReferenceSchemaBuilder;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.RemoveAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.UseGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaDeprecationNoticeMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaIndexedMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference
	.ModifyReflectedReferenceAttributeInheritanceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound
	.CreateSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound
	.ModifySortableAttributeCompoundSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound
	.RemoveSortableAttributeCompoundSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.analysis.AttributeNormalizationPolicy.ElementBinding;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexKey;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static io.evitadb.api.SessionTraits.SessionFlags.DRY_RUN;
import static io.evitadb.api.SessionTraits.SessionFlags.READ_WRITE;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.attributeNatural;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityLocaleEquals;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.orderBy;
import static io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior
	.INHERIT_ALL_EXCEPT;
import static io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior
	.INHERIT_ONLY_SPECIFIED;
import static io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement
	.attributeElement;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.store.catalog.OfflineCatalogImages.rewriteEntitySchema;
import static io.evitadb.store.catalog.OfflineCatalogImages.withOfflineCatalog;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the namespace shared by attributes and sortable attribute compounds through raw schema mutations.
 */
@DisplayName("Attribute and sortable compound name clashes")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(SCHEMA)
@Tag(ORDER)
class SortableAttributeCompoundNameClashTest implements EvitaTestSupport {
	/** Shared read-only catalog on which the tests try schema writes in dry-run transactions. */
	private static final String DATA_SET = "sortableCompoundNameClashes";
	/** Localized sortable attribute whose order differs from the non-localized compound's order. */
	private static final String LABEL = "label";
	/** First component of both the existing and the proposed compound. */
	private static final String RANK = "rank";
	/** Second component of both the existing and the proposed compound. */
	private static final String TIE_BREAKER = "tieBreaker";
	/** Name of the existing compound on the product and its plain reference. */
	private static final String COMPOUND = "rankOrder";
	/** Name of a compound declared on a reflected reference. */
	private static final String LOCAL_COMPOUND = "localOrder";
	/** Source reference that declares its own attributes and compound. */
	private static final String CATEGORIES = "categories";
	/** Source and consumer that are changed in a single entity schema update. */
	private static final String SELF_SOURCE = "relatedProducts";
	/** Reflection of the product collection's reference to itself. */
	private static final String SELF_REFLECTION = "relatedByProducts";
	/** Source of the reflection with a local compound named like an excluded attribute. */
	private static final String EXCLUDED_LABEL_CATEGORIES = "excludedLabelCategories";
	/** Reflection of the source reference with full inheritance enabled. */
	private static final String PRODUCTS = "products";
	/** New name for the reflection in a raw entity-schema mutation. */
	private static final String PRODUCTS_RENAMED = "productsRenamed";
	/** Name the reflection gets in the second rename of one raw entity-schema mutation. */
	private static final String PRODUCTS_RENAMED_AGAIN = "productsRenamedAgain";
	/** Explicitly edited reflection whose source is the immediate reflection of categories. */
	private static final String INDIRECT_CATEGORIES = "indirectCategories";
	/** Reflection of the source reference with the source label excluded. */
	private static final String PRODUCTS_WITHOUT_LABEL = "productsWithoutLabel";
	/** Attribute local to the first reflection. */
	private static final String REFLECTION_LABEL = "reflectionLabel";
	/** Global attribute already attached to the product. */
	private static final String GLOBAL_LABEL = "globalLabel";
	/** Same name as the destination compound in the test for an attached global rename. */
	private static final String GLOBAL_ORDER = "globalOrder";
	/** Existing compound whose name is also declared at catalog scope and can be attached. */
	private static final String UNATTACHED_GLOBAL_ORDER = "unattachedGlobalOrder";
	/** Existing compound whose name is still free in the catalog namespace. */
	private static final String NEW_GLOBAL_ORDER = "newGlobalOrder";
	/** Name introduced twice in one ordered entity schema mutation. */
	private static final String BATCH_NAME = "batchOrder";
	/** Source compound temporarily created before the legacy inherited rename. */
	private static final String SOURCE_ORDER = "sourceOrder";

	/** Defines the shared catalog and two products ordered by their localized labels. */
	@DataSet(DATA_SET)
	void setUp(@Nonnull Evita evita) {
		defineSchema(evita);
		insertProducts(evita);
	}

	/** Defines the base entity, reference, global, and reflected namespaces. */
	private static void defineSchema(@Nonnull Evita evita) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withAttribute(GLOBAL_LABEL, String.class, attribute -> attribute.nullable())
				.withAttribute(UNATTACHED_GLOBAL_ORDER, String.class, attribute -> attribute.nullable())
				.updateVia(session);
			session.defineEntitySchema(Entities.CATEGORY).updateVia(session);
			session.defineEntitySchema(Entities.PRODUCT)
				.withLocale(Locale.ENGLISH)
				.withAttribute(LABEL, String.class, attribute -> attribute.localized().sortable())
				.withAttribute(RANK, Integer.class, attribute -> attribute.nullable())
				.withAttribute(TIE_BREAKER, Integer.class, attribute -> attribute.nullable())
				.withGlobalAttribute(GLOBAL_LABEL)
				.withSortableAttributeCompound(COMPOUND, attributeElement(RANK), attributeElement(TIE_BREAKER))
				.withSortableAttributeCompound(GLOBAL_ORDER, attributeElement(RANK), attributeElement(TIE_BREAKER))
				.withSortableAttributeCompound(
					UNATTACHED_GLOBAL_ORDER, attributeElement(RANK), attributeElement(TIE_BREAKER)
				)
				.withSortableAttributeCompound(NEW_GLOBAL_ORDER, attributeElement(RANK), attributeElement(TIE_BREAKER))
				.withReferenceToEntity(
					CATEGORIES, Entities.CATEGORY, Cardinality.ZERO_OR_MORE,
					SortableAttributeCompoundNameClashTest::configureSource
				)
				.withReferenceToEntity(
					EXCLUDED_LABEL_CATEGORIES, Entities.CATEGORY, Cardinality.ZERO_OR_MORE,
					SortableAttributeCompoundNameClashTest::configureSource
				)
				.withReferenceToEntity(
					SELF_SOURCE, Entities.PRODUCT, Cardinality.ZERO_OR_MORE,
					SortableAttributeCompoundNameClashTest::configureSource
				)
				.updateVia(session);
			session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
				.withReflectedReferenceToEntity(
					SELF_REFLECTION, Entities.PRODUCT, SELF_SOURCE, reference -> reference.withAttributesInherited()
				)
				.updateVia(session);
			session.getEntitySchemaOrThrowException(Entities.CATEGORY).openForWrite()
				.withReflectedReferenceToEntity(
					PRODUCTS, Entities.PRODUCT, CATEGORIES, reference -> reference.withAttributesInherited()
						.withDescriptionInherited()
						.withAttribute(REFLECTION_LABEL, String.class, attribute -> attribute.nullable())
				)
				.withReflectedReferenceToEntity(
					PRODUCTS_WITHOUT_LABEL, Entities.PRODUCT, EXCLUDED_LABEL_CATEGORIES,
					reference -> reference.withAttributesInheritedExcept(LABEL)
				)
				.updateVia(session);
		});
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
				.withReflectedReferenceToEntity(
					SELF_REFLECTION, Entities.PRODUCT, SELF_SOURCE,
					reference -> reference.withSortableAttributeCompound(
						LOCAL_COMPOUND, attributeElement(RANK), attributeElement(TIE_BREAKER)
					)
				)
				.updateVia(session);
			session.getEntitySchemaOrThrowException(Entities.CATEGORY).openForWrite()
				.withReflectedReferenceToEntity(
					PRODUCTS, Entities.PRODUCT, CATEGORIES, reference -> reference.withSortableAttributeCompound(
						LOCAL_COMPOUND, attributeElement(RANK), attributeElement(TIE_BREAKER)
					)
				)
				.withReflectedReferenceToEntity(
					PRODUCTS_WITHOUT_LABEL, Entities.PRODUCT, EXCLUDED_LABEL_CATEGORIES, reference -> reference
						.withSortableAttributeCompound(LABEL, attributeElement(RANK), attributeElement(TIE_BREAKER))
				)
				.updateVia(session);
		});
	}

	/** Configures the common attributes and compound on each separately reflected source. */
	private static void configureSource(@Nonnull ReferenceSchemaBuilder reference) {
		reference.indexedForFiltering()
			.withAttribute(LABEL, String.class, attribute -> attribute.nullable())
			.withAttribute(RANK, Integer.class, attribute -> attribute.nullable())
			.withAttribute(TIE_BREAKER, Integer.class, attribute -> attribute.nullable())
			.withSortableAttributeCompound(COMPOUND, attributeElement(RANK), attributeElement(TIE_BREAKER));
	}

	/** Exercises clashes in the entity's attribute namespace. */
	@Nested
	@DisplayName("Entity attributes")
	class EntityAttributes {

		/** A same-name compound would reverse the order requested by the client. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a compound that would silently change attributeNatural ordering")
		void shouldRefuseCompoundWithExistingAttributeName(@Nonnull Evita evita) {
			assertProductClash(evita, createCompound(LABEL), compoundClash(LABEL, LABEL));
			assertEquals(List.of(1, 2), productsOrderedByLabel(evita));
		}

		/** The same namespace also applies to the forms that the builder exposes to clients. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a compound that shares an attribute's naming variant")
		void shouldRefuseCompoundWithExistingAttributeNameVariant(@Nonnull Evita evita) {
			assertProductClash(
				evita, createCompound("tie-breaker"), compoundClash("tie-breaker", TIE_BREAKER)
			);
		}

		/** Attribute creation cannot claim a compound's name. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses an attribute created under a compound's name")
		void shouldRefuseAttributeWithExistingCompoundName(@Nonnull Evita evita) {
			assertProductClash(evita, createAttribute(COMPOUND), attributeClash(COMPOUND));
		}

		/** Attribute rename cannot claim a compound's name. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses an attribute renamed to a compound's name")
		void shouldRefuseAttributeRenamedToCompoundName(@Nonnull Evita evita) {
			assertProductClash(evita, new ModifyAttributeSchemaNameMutation(LABEL, COMPOUND), attributeClash(COMPOUND));
		}

		/** Compound rename cannot claim an attribute's name. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a compound renamed to an attribute's name with the builder's wording")
		void shouldRefuseCompoundRenamedToAttributeName(@Nonnull Evita evita) {
			assertProductClash(evita, renameCompound(COMPOUND, LABEL), compoundClash(LABEL, LABEL));
		}

		/** Names introduced in one batch must be checked in mutation order. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Names the attribute created after its namesake compound as the new member")
		void shouldReportAttributeAddedSecondInBatch(@Nonnull Evita evita) {
			assertClash(
				evita, attributeClash(BATCH_NAME),
				new ModifyEntitySchemaMutation(
					Entities.PRODUCT, createCompound(BATCH_NAME), createAttribute(BATCH_NAME)
				)
			);
		}

		/** A later removal cannot make the earlier conflicting declaration valid. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses the conflicting step even when a later step would remove the attribute")
		void shouldRefuseClashBeforeLaterRemoval(@Nonnull Evita evita) {
			assertClash(
				evita, compoundClash(LABEL, LABEL),
				new ModifyEntitySchemaMutation(
					Entities.PRODUCT, createCompound(LABEL), new RemoveAttributeSchemaMutation(LABEL)
				)
			);
		}

		/** A used catalog attribute is part of the entity's namespace. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a compound with the name of a global attribute used by the entity")
		void shouldRefuseCompoundWithUsedGlobalAttributeName(@Nonnull Evita evita) {
			assertProductClash(
				evita, createCompound(GLOBAL_LABEL), compoundClash(GLOBAL_LABEL, GLOBAL_LABEL)
			);
		}

		/** Attaching an existing catalog attribute is another way to create an entity attribute. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses attaching a global attribute under a compound's name")
		void shouldRefuseGlobalAttributeWithExistingCompoundName(@Nonnull Evita evita) {
			assertProductClash(
				evita, new UseGlobalAttributeSchemaMutation(UNATTACHED_GLOBAL_ORDER),
				attributeClash(UNATTACHED_GLOBAL_ORDER)
			);
		}

		/** The ordered pass must see a global attribute assigned earlier in the catalog mutation list. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses creating and attaching a conflicting global attribute in the same catalog batch")
		void shouldRefuseCreatingAndAttachingGlobalAttributeInOneBatch(@Nonnull Evita evita) {
			assertClash(
				evita, attributeClash(NEW_GLOBAL_ORDER),
				new CreateGlobalAttributeSchemaMutation(
					NEW_GLOBAL_ORDER, null, null, AttributeUniquenessType.NOT_UNIQUE,
					GlobalAttributeUniquenessType.NOT_UNIQUE, false, false, false, true, false,
					String.class, null, 0
				),
				new ModifyEntitySchemaMutation(Entities.PRODUCT, new UseGlobalAttributeSchemaMutation(NEW_GLOBAL_ORDER))
			);
		}

		/** A rename of an attached catalog attribute reaches the same namespace through a cascade. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a global attribute rename that would clash in a consuming entity")
		void shouldRefuseUsedGlobalAttributeRenamedToCompoundName(@Nonnull Evita evita) {
			assertClash(
				evita, attributeClash(GLOBAL_ORDER), new ModifyAttributeSchemaNameMutation(GLOBAL_LABEL, GLOBAL_ORDER)
			);
		}
	}

	/** Exercises clashes scoped to plain and reflected references. */
	@Nested
	@DisplayName("Reference attributes")
	class ReferenceAttributes {

		/** The plain reference's attributes and compounds share one namespace. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a reference compound created under an attribute's name")
		void shouldRefuseReferenceCompoundWithExistingAttributeName(@Nonnull Evita evita) {
			assertProductClash(
				evita, new ModifyReferenceSortableAttributeCompoundSchemaMutation(CATEGORIES, createCompound(LABEL)),
				compoundClash(LABEL, LABEL)
			);
		}

		/** The plain reference also checks naming variants in its namespace. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a reference compound that shares an attribute's naming variant")
		void shouldRefuseReferenceCompoundWithExistingAttributeNameVariant(@Nonnull Evita evita) {
			assertProductClash(
				evita, new ModifyReferenceSortableAttributeCompoundSchemaMutation(
					CATEGORIES, createCompound("tie-breaker")
				),
				compoundClash("tie-breaker", TIE_BREAKER)
			);
		}

		/** A reference attribute shares the namespace of the reference's compounds. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a reference attribute created under a compound's name")
		void shouldRefuseReferenceAttributeWithExistingCompoundName(@Nonnull Evita evita) {
			assertProductClash(
				evita, new ModifyReferenceAttributeSchemaMutation(CATEGORIES, createAttribute(COMPOUND)),
				attributeClash(COMPOUND)
			);
		}

		/** An attribute rename stays within the reference's namespace. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a reference attribute renamed to a compound's name")
		void shouldRefuseReferenceAttributeRenamedToCompoundName(@Nonnull Evita evita) {
			assertProductClash(
				evita, new ModifyReferenceAttributeSchemaMutation(
					CATEGORIES, new ModifyAttributeSchemaNameMutation(LABEL, COMPOUND)
				),
				attributeClash(COMPOUND)
			);
		}

		/** A compound rename stays within the reference's namespace. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a reference compound renamed to an attribute's name with the builder's wording")
		void shouldRefuseReferenceCompoundRenamedToAttributeName(@Nonnull Evita evita) {
			assertProductClash(
				evita, renameReferenceCompound(CATEGORIES, COMPOUND, LABEL), compoundClash(LABEL, LABEL)
			);
		}

		/** A reflected compound rename checks the effective attributes. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a local compound renamed onto an inherited attribute")
		void shouldRefuseReflectedCompoundRenamedToInheritedAttributeName(@Nonnull Evita evita) {
			assertClash(
				evita, compoundClash(LABEL, LABEL),
				new ModifyEntitySchemaMutation(
					Entities.CATEGORY, renameReferenceCompound(PRODUCTS, LOCAL_COMPOUND, LABEL)
				)
			);
		}

		/** The source rename can clash only in the reflection. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses an inherited compound rename with the builder's wording")
		void shouldRefuseInheritedCompoundRenamedToLocalAttributeName(@Nonnull Evita evita) {
			assertProductClash(
				evita, renameReferenceCompound(CATEGORIES, COMPOUND, REFLECTION_LABEL),
				compoundClash(REFLECTION_LABEL, REFLECTION_LABEL)
			);
		}

		/** A local reflected attribute may not shadow an inherited compound. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a local reflected attribute created under an inherited compound's name")
		void shouldRefuseReflectedAttributeWithInheritedCompoundName(@Nonnull Evita evita) {
			assertClash(
				evita, attributeClash(COMPOUND),
				new ModifyEntitySchemaMutation(
					Entities.CATEGORY, new ModifyReferenceAttributeSchemaMutation(PRODUCTS, createAttribute(COMPOUND))
				)
			);
		}

		/** The finished reflection still inherits the compound after its own name changes. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a new clash when the reflection is renamed in the same update")
		void shouldRefuseClashOnRenamedReflection(@Nonnull Evita evita) {
			assertClash(
				evita, attributeClash(COMPOUND),
				new ModifyEntitySchemaMutation(
					Entities.CATEGORY,
					new ModifyReferenceAttributeSchemaMutation(PRODUCTS, createAttribute(COMPOUND)),
					new ModifyReferenceSchemaNameMutation(PRODUCTS, PRODUCTS_RENAMED)
				)
			);
		}

		/** A chain of renames still compares the finished reflection with the reference it started as. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a new clash when the reflection is renamed twice in the same update")
		void shouldRefuseClashOnReflectionRenamedTwice(@Nonnull Evita evita) {
			assertClash(
				evita, attributeClash(COMPOUND),
				new ModifyEntitySchemaMutation(
					Entities.CATEGORY,
					new ModifyReferenceAttributeSchemaMutation(PRODUCTS, createAttribute(COMPOUND)),
					new ModifyReferenceSchemaNameMutation(PRODUCTS, PRODUCTS_RENAMED),
					new ModifyReferenceSchemaNameMutation(PRODUCTS_RENAMED, PRODUCTS_RENAMED_AGAIN)
				)
			);
		}

		/**
		 * A reflection created under a name the same update renamed away has no previous state, so its inherited
		 * compound counts as new too and is reported first. Compared with the renamed reflection instead, the compound
		 * would count as existing and the attribute would be reported. The renamed reflection is removed before the
		 * new one is created, because an entity holds only one reflection of a source reference.
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Compares a reflection recreated under a renamed-away name with no previous reference")
		void shouldNotTreatRecreatedReferenceNameAsRenamedOrigin(@Nonnull Evita evita) {
			assertClash(
				evita, compoundClash(COMPOUND, COMPOUND),
				new ModifyEntitySchemaMutation(
					Entities.CATEGORY,
					new ModifyReferenceSchemaNameMutation(PRODUCTS, PRODUCTS_RENAMED),
					new RemoveReferenceSchemaMutation(PRODUCTS_RENAMED),
					new CreateReflectedReferenceSchemaMutation(
						PRODUCTS, null, null, null, Entities.PRODUCT, CATEGORIES, null, INHERIT_ALL_EXCEPT, null
					),
					new ModifyReferenceAttributeSchemaMutation(PRODUCTS, createAttribute(COMPOUND))
				)
			);
		}

		/** A local reflected compound may not shadow an inherited attribute. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a local reflected compound created under an inherited attribute's name")
		void shouldRefuseReflectedCompoundWithInheritedAttributeName(@Nonnull Evita evita) {
			assertClash(
				evita, compoundClash(LABEL, LABEL),
				new ModifyEntitySchemaMutation(
					Entities.CATEGORY,
					new ModifyReferenceSortableAttributeCompoundSchemaMutation(PRODUCTS, createCompound(LABEL))
				)
			);
		}

		/** Changing an original reference must preserve its consumers' namespaces. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a new inherited compound with the name of a local reflected attribute")
		void shouldRefuseInheritedCompoundWithLocalReflectedAttributeName(@Nonnull Evita evita) {
			assertProductClash(
				evita,
				new ModifyReferenceSortableAttributeCompoundSchemaMutation(
					CATEGORIES, createCompound(REFLECTION_LABEL)
				),
				compoundClash(REFLECTION_LABEL, REFLECTION_LABEL)
			);
		}

		/** Both steps use the source in the working schema when rebinding a self-reference. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Allows a local attribute after removing its inherited namesake compound")
		void shouldUseUpdatedSelfReferenceSourceInSameBatch(@Nonnull Evita evita) {
			final SessionTraits traits = new SessionTraits(TEST_CATALOG, READ_WRITE, DRY_RUN);
			try (final EvitaSessionContract session = evita.createSession(traits)) {
				session.updateCatalogSchema(new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					new ModifyReferenceSortableAttributeCompoundSchemaMutation(
						SELF_SOURCE, new RemoveSortableAttributeCompoundSchemaMutation(COMPOUND)
					),
					new ModifyReferenceAttributeSchemaMutation(SELF_REFLECTION, createAttribute(COMPOUND))
				));
				final ReferenceSchemaContract reflection = session.getEntitySchemaOrThrowException(Entities.PRODUCT)
					.getReferenceOrThrowException(SELF_REFLECTION);
				assertTrue(reflection.getAttribute(COMPOUND).isPresent());
				assertTrue(reflection.getSortableAttributeCompound(COMPOUND).isEmpty());
			}
		}

		/** A self-referencing source rebinds its reflection in the schema being updated, before it is exchanged. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a source attribute that a self-reflection would inherit under its local compound's name")
		void shouldRefuseInheritedAttributeWithLocalCompoundNameOnSelfReference(@Nonnull Evita evita) {
			assertProductClash(
				evita, new ModifyReferenceAttributeSchemaMutation(SELF_SOURCE, createAttribute(LOCAL_COMPOUND)),
				attributeClash(LOCAL_COMPOUND)
			);
		}

		/** A local declaration clashes even while its reflected source cannot be bound. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a local reflected clash while the source is temporarily unindexed")
		void shouldRefuseLocalClashWhileSourceIsUnindexed(@Nonnull Evita evita) {
			assertClash(
				evita, attributeClash(LOCAL_COMPOUND),
				new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					new SetReferenceSchemaIndexedMutation(SELF_SOURCE, false),
					new ModifyReferenceAttributeSchemaMutation(SELF_REFLECTION, createAttribute(LOCAL_COMPOUND)),
					new SetReferenceSchemaIndexedMutation(SELF_SOURCE, true)
				)
			);
		}

		/** An edited legacy reflection reads the immediate consumer that refresh has already exchanged. */
		@Test
		@DisplayName("Reads the refreshed source when an edited legacy reflection is rebound")
		void shouldReadExchangedSourceWhenRebindingEditedReflection() {
			final TestPaths paths = createTestPaths("EditedLegacyReflection");
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			try {
				try (final Evita evita = new Evita(configuration)) {
					defineSchema(evita);
					evita.updateCatalog(TEST_CATALOG, session -> {
						session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
							.withReferenceToEntity(
								INDIRECT_CATEGORIES, Entities.CATEGORY, Cardinality.ZERO_OR_MORE,
								reference -> reference.indexedForFiltering()
							)
							.updateVia(session);
						session.goLiveAndClose();
					});
				}
				// Replace the placeholder offline to publish a legacy chain that schema updates now refuse to create.
				rewriteEntitySchema(configuration, TEST_CATALOG, Entities.PRODUCT, schema ->
					schema.withReplacedReferenceSchema(new CreateReflectedReferenceSchemaMutation(
						INDIRECT_CATEGORIES, null, null, null, Entities.CATEGORY, PRODUCTS, null,
						INHERIT_ONLY_SPECIFIED, null
					).mutate(schema, null))
				);
				try (final Evita evita = new Evita(configuration)) {
					evita.waitUntilFullyInitialized();
					final SessionTraits traits = new SessionTraits(TEST_CATALOG, READ_WRITE, DRY_RUN);
					try (final EvitaSessionContract session = evita.createSession(traits)) {
						// Refresh visits categories before indirectCategories in the edited-name set.
						final String description = "Updated reference description";
						session.updateCatalogSchema(new ModifyEntitySchemaMutation(
							Entities.PRODUCT,
							new ModifyReferenceSchemaDescriptionMutation(CATEGORIES, description),
							new ModifyReferenceSchemaDeprecationNoticeMutation(
								INDIRECT_CATEGORIES, "Updated deprecation"
							)
						));
						final ReferenceSchemaContract immediate = session
							.getEntitySchemaOrThrowException(Entities.CATEGORY)
							.getReferenceOrThrowException(PRODUCTS);
						assertEquals(description, immediate.getDescription());
						final ReferenceSchemaContract explicitlyEdited = session
							.getEntitySchemaOrThrowException(Entities.PRODUCT)
							.getReferenceOrThrowException(INDIRECT_CATEGORIES);
						assertEquals("Updated deprecation", explicitlyEdited.getDeprecationNotice());
						assertEquals(description, explicitlyEdited.getDescription());
					}
				}
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * A compound added on a source and removed in the same update is absent when its immediate consumer is rebound.
		 *
		 * @param toggleIndexing whether the transient compound is created while the source is unindexed
		 * @param evita the shared fixture
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("Allows a temporary inherited clash removed before the immediate consumer is rebound")
		void shouldAllowTemporaryClashOnImmediateConsumer(boolean toggleIndexing, @Nonnull Evita evita) {
			final ModifyReferenceSortableAttributeCompoundSchemaMutation create =
				new ModifyReferenceSortableAttributeCompoundSchemaMutation(
					CATEGORIES, createCompound(REFLECTION_LABEL)
				);
			final ModifyReferenceSortableAttributeCompoundSchemaMutation remove =
				new ModifyReferenceSortableAttributeCompoundSchemaMutation(
					CATEGORIES, new RemoveSortableAttributeCompoundSchemaMutation(REFLECTION_LABEL)
				);
			final LocalEntitySchemaMutation[] mutations = toggleIndexing ?
				new LocalEntitySchemaMutation[] {
					new SetReferenceSchemaIndexedMutation(CATEGORIES, false), create,
					new SetReferenceSchemaIndexedMutation(CATEGORIES, true), remove
				} : new LocalEntitySchemaMutation[] {create, remove};
			final SessionTraits traits = new SessionTraits(TEST_CATALOG, READ_WRITE, DRY_RUN);
			try (final EvitaSessionContract session = evita.createSession(traits)) {
				session.updateCatalogSchema(new ModifyEntitySchemaMutation(Entities.PRODUCT, mutations));
				final ReferenceSchemaContract source = session.getEntitySchemaOrThrowException(Entities.PRODUCT)
					.getReferenceOrThrowException(CATEGORIES);
				final ReferenceSchemaContract consumer = session.getEntitySchemaOrThrowException(Entities.CATEGORY)
					.getReferenceOrThrowException(PRODUCTS);
				assertTrue(source.isIndexedInScope(Scope.DEFAULT_SCOPE));
				assertTrue(source.getSortableAttributeCompound(REFLECTION_LABEL).isEmpty());
				assertTrue(consumer.getAttribute(REFLECTION_LABEL).isPresent());
				assertTrue(consumer.getSortableAttributeCompound(REFLECTION_LABEL).isEmpty());
			}
		}

		/** Turning inheritance on after a local compound is declared introduces an attribute second. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses inheritance that adds an attribute with the name of a local compound")
		void shouldRefuseEnablingConflictingInheritance(@Nonnull Evita evita) {
			assertClash(
				evita, attributeClash(LABEL),
				new ModifyEntitySchemaMutation(
					Entities.CATEGORY, new ModifyReflectedReferenceAttributeInheritanceSchemaMutation(
						PRODUCTS_WITHOUT_LABEL, INHERIT_ALL_EXCEPT
					)
				)
			);
		}
	}

	/** Appends a legacy create or rename beyond the bootstrap and exercises replay and storage load. */
	@ParameterizedTest(name = "legacy compound rename = {0}")
	@ValueSource(booleans = {false, true})
	@Tag(WAL)
	@DisplayName("Replays a legacy clash at startup and loads it from storage on the next restart")
	void shouldReplayAndLoadLegacyNameClash(boolean rename) {
		final TestPaths paths = createTestPaths("SortableAttributeCompoundNameClashTest");
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final CatalogSchemaContract catalogSchema;
			try (Evita evita = new Evita(configuration)) {
				defineSchema(evita);
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(Entities.CATEGORY, 1).upsertVia(session);
				});
				catalogSchema = evita.queryCatalog(TEST_CATALOG, EvitaSessionContract::getCatalogSchema);
			}

			final long appendedVersion = rename ?
				appendLegacyChange(
					configuration, catalogSchema,
					new ModifyEntitySchemaMutation(
						Entities.PRODUCT, renameCompound(COMPOUND, LABEL),
						renameReferenceCompound(CATEGORIES, COMPOUND, LABEL),
						new ModifyReferenceSortableAttributeCompoundSchemaMutation(
							CATEGORIES, createCompound(SOURCE_ORDER)
						),
						renameReferenceCompound(CATEGORIES, SOURCE_ORDER, REFLECTION_LABEL)
					),
					new ModifyEntitySchemaMutation(
						Entities.CATEGORY, renameReferenceCompound(PRODUCTS, LOCAL_COMPOUND, RANK)
					)
				) :
				appendLegacyChange(
					configuration, catalogSchema,
					new ModifyEntitySchemaMutation(Entities.PRODUCT, createCompound(LABEL))
				);
			assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < appendedVersion);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				assertLegacySchema(evita, rename);
				insertProducts(evita);
				assertEquals(List.of(2, 1), productsOrderedByLabel(evita));
			}

			assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() >= appendedVersion);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(new ModifyEntitySchemaMutation(
						Entities.PRODUCT, new ModifyEntitySchemaDescriptionMutation("Existing catalog")
					));
				});
				assertLegacySchema(evita, rename);
				assertEquals(List.of(2, 1), productsOrderedByLabel(evita));
				if (rename) {
					assertCanRenameAndEditLegacyReflection(evita);
					assertCanEditLegacyReflectionAfterSeparateRename(
						evita, PRODUCTS_RENAMED, PRODUCTS,
						new ModifyEntitySchemaMutation(
							Entities.PRODUCT, new ModifyReferenceSchemaDescriptionMutation(CATEGORIES, "Edited source")
						)
					);
					assertCanEditLegacyReflectionAfterSeparateRename(
						evita, PRODUCTS, PRODUCTS_RENAMED,
						new ModifyEntitySchemaMutation(
							Entities.CATEGORY,
							new ModifyReferenceSchemaDescriptionMutation(PRODUCTS_RENAMED, "Edited reflection")
						)
					);
				}
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** An empty legacy compound can be removed and replaced while its same-named scalar tree holds keys. */
	@Test
	@Tag(WAL)
	@DisplayName("Drops the binding of an empty legacy compound and adopts its replacement")
	void shouldReplaceEmptyCompoundWhenSameNamedScalarIsPopulated() {
		final TestPaths paths = createTestPaths("ReplaceEmptyCompound");
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		final AttributeIndexKey identity = new AttributeIndexKey(null, LABEL, null);
		try {
			final CatalogSchemaContract catalogSchema;
			try (Evita evita = new Evita(configuration)) {
				defineSchema(evita);
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(Entities.CATEGORY, 1).upsertVia(session);
				});
				catalogSchema = evita.queryCatalog(TEST_CATALOG, EvitaSessionContract::getCatalogSchema);
			}
			appendLegacyChange(configuration, catalogSchema,
				new ModifyEntitySchemaMutation(Entities.PRODUCT, createCompound(LABEL)));
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.createNewEntity(Entities.PRODUCT, 1).setAttribute(LABEL, Locale.ENGLISH, "scalar")
						.upsertVia(session);
				});
				final EntityCollection products = productCollection(evita);
				final EntityIndex index = products.getGlobalIndexIfExists().orElseThrow();
				assertFalse(index.getSortIndex(new AttributeIndexKey(null, LABEL, Locale.ENGLISH)).isEmpty());
				assertTrue(index.getSortIndex(identity) == null || index.getSortIndex(identity).isEmpty());
				assertTrue(products.getNormalizationPolicy().compounds().containsKey(identity));
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(new ModifyEntitySchemaMutation(Entities.PRODUCT,
						new RemoveSortableAttributeCompoundSchemaMutation(LABEL)));
				});
				assertFalse(productCollection(evita).getNormalizationPolicy().compounds().containsKey(identity));
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(new ModifyEntitySchemaMutation(Entities.PRODUCT,
						new ModifyAttributeSchemaNameMutation(LABEL, "oldLabel")));
					session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
						.withSortableAttributeCompound(LABEL,
							attributeElement(TIE_BREAKER), attributeElement(RANK), attributeElement(GLOBAL_LABEL))
						.updateVia(session);
					session.createNewEntity(Entities.PRODUCT, 2).setAttribute("oldLabel", Locale.ENGLISH, "other")
						.setAttribute(RANK, 2).setAttribute(TIE_BREAKER, 1).upsertVia(session);
				});
				assertEquals(List.of(TIE_BREAKER, RANK, GLOBAL_LABEL),
					productCollection(evita).getNormalizationPolicy().compounds().get(identity)
						.stream().map(ElementBinding::attributeName).toList());
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				final EntityIndex index = productCollection(evita).getGlobalIndexIfExists().orElseThrow();
				assertFalse(index.getSortIndex(identity).isEmpty());
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Looks up the product collection on the current catalog snapshot. */
	@Nonnull
	private static EntityCollection productCollection(@Nonnull Evita evita) {
		return ((Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG))
			.getCollectionForEntityOrThrowException(Entities.PRODUCT);
	}

	/**
	 * Renames and edits a reflection that already had a local attribute clashing with an inherited compound.
	 *
	 * @param evita the reopened catalog with the historical clash
	 */
	private static void assertCanRenameAndEditLegacyReflection(@Nonnull Evita evita) {
		final String description = "Historical reflection";
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateCatalogSchema(new ModifyEntitySchemaMutation(
				Entities.CATEGORY,
				new ModifyReferenceSchemaNameMutation(PRODUCTS, PRODUCTS_RENAMED),
				new ModifyReferenceSchemaDescriptionMutation(PRODUCTS_RENAMED, description)
			));
		});
		evita.queryCatalog(TEST_CATALOG, session -> {
			final EntitySchemaContract category = session.getEntitySchemaOrThrowException(Entities.CATEGORY);
			assertTrue(category.getReference(PRODUCTS).isEmpty());
			final ReferenceSchemaContract reflection = category.getReferenceOrThrowException(PRODUCTS_RENAMED);
			assertEquals(description, reflection.getDescription());
			assertTrue(reflection.getAttribute(REFLECTION_LABEL).isPresent());
			assertTrue(reflection.getSortableAttributeCompound(REFLECTION_LABEL).isPresent());
		});
	}

	/**
	 * Commits a rename of the historical reflection on its own and then, in a separate transaction, an edit that
	 * rebinds the renamed reflection. The committed rename must keep the names the reflection inherits, and the edit
	 * must not report the historical clash as a new one.
	 *
	 * @param evita the reopened catalog with the historical clash
	 * @param currentName the reflection's name before the rename
	 * @param newName the reflection's name after the rename
	 * @param edit the edit of the reflection or of its source, committed after the rename
	 */
	private static void assertCanEditLegacyReflectionAfterSeparateRename(
		@Nonnull Evita evita,
		@Nonnull String currentName,
		@Nonnull String newName,
		@Nonnull ModifyEntitySchemaMutation edit
	) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateCatalogSchema(new ModifyEntitySchemaMutation(
				Entities.CATEGORY, new ModifyReferenceSchemaNameMutation(currentName, newName)
			));
		});
		assertLegacyReflectionKeepsClash(evita, newName);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateCatalogSchema(edit);
		});
		assertLegacyReflectionKeepsClash(evita, newName);
	}

	/**
	 * Asserts that the historical reflection still exposes its local attribute and the inherited compound of the same
	 * name.
	 *
	 * @param evita the reopened catalog with the historical clash
	 * @param name the reflection's current name
	 */
	private static void assertLegacyReflectionKeepsClash(@Nonnull Evita evita, @Nonnull String name) {
		evita.queryCatalog(TEST_CATALOG, session -> {
			final ReferenceSchemaContract reflection = session.getEntitySchemaOrThrowException(Entities.CATEGORY)
				.getReferenceOrThrowException(name);
			assertTrue(reflection.getAttribute(REFLECTION_LABEL).isPresent());
			assertTrue(reflection.getSortableAttributeCompound(REFLECTION_LABEL).isPresent());
		});
	}

	/** Appends a committed schema mutation using the stopped catalog's own isolated and shared WAL writers. */
	private static long appendLegacyChange(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull ModifyEntitySchemaMutation... mutations
	) {
		return withOfflineCatalog(configuration, TEST_CATALOG, service -> {
			final long version = service.getLastCatalogVersion();
			assertEquals(version, service.getLastCatalogVersionInMutationStream());
			final UUID transactionId = UUIDUtil.randomUUID();
			final IsolatedWalPersistenceService log = service.createIsolatedWalPersistenceService(
				transactionId, catalogSchema, entityType -> catalogSchema.getEntitySchema(entityType).orElse(null)
			);
			for (final ModifyEntitySchemaMutation mutation : mutations) {
				log.write(version, mutation);
			}
			service.appendWalAndDiscardDeferringSync(
				version,
				new TransactionMutation(
					transactionId, version + 1, log.getMutationCount(), log.getMutationSizeInBytes(),
					OffsetDateTime.now()
				),
				log.getWalReference()
			);
			service.syncWal();
			return version + 1;
		});
	}

	/** Asserts that storage or replay preserved both members of the legacy name clash. */
	private static void assertLegacySchema(@Nonnull Evita evita, boolean renamed) {
		evita.queryCatalog(TEST_CATALOG, session -> {
			final EntitySchemaContract product = session.getEntitySchemaOrThrowException(Entities.PRODUCT);
			assertTrue(product.getAttribute(LABEL).isPresent());
			assertTrue(product.getSortableAttributeCompound(LABEL).isPresent());
			if (renamed) {
				final ReferenceSchemaContract source = product.getReferenceOrThrowException(CATEGORIES);
				assertTrue(source.getAttribute(LABEL).isPresent());
				assertTrue(source.getSortableAttributeCompound(LABEL).isPresent());
				final ReferenceSchemaContract reflection = session.getEntitySchemaOrThrowException(Entities.CATEGORY)
					.getReferenceOrThrowException(PRODUCTS);
				assertTrue(reflection.getSortableAttributeCompound(RANK).isPresent());
				assertTrue(reflection.getAttribute(RANK).isPresent());
				assertTrue(reflection.getAttribute(REFLECTION_LABEL).isPresent());
				assertTrue(reflection.getSortableAttributeCompound(REFLECTION_LABEL).isPresent());
			}
		});
	}

	/** Creates a raw attribute mutation with no indexes. */
	@Nonnull
	private static CreateAttributeSchemaMutation createAttribute(@Nonnull String name) {
		return new CreateAttributeSchemaMutation(
			name, null, null, null, false, false, false, true, false, String.class, null, 0
		);
	}

	/** Creates a raw compound mutation whose order is independent of the label. */
	@Nonnull
	private static CreateSortableAttributeCompoundSchemaMutation createCompound(@Nonnull String name) {
		return new CreateSortableAttributeCompoundSchemaMutation(
			name, null, null, Scope.DEFAULT_SCOPES, attributeElement(RANK), attributeElement(TIE_BREAKER)
		);
	}

	/** Creates a raw compound rename. */
	@Nonnull
	private static ModifySortableAttributeCompoundSchemaNameMutation renameCompound(
		@Nonnull String name, @Nonnull String newName
	) {
		return new ModifySortableAttributeCompoundSchemaNameMutation(name, newName);
	}

	/** Creates a raw compound rename within a named reference. */
	@Nonnull
	private static ModifyReferenceSortableAttributeCompoundSchemaMutation renameReferenceCompound(
		@Nonnull String reference, @Nonnull String name, @Nonnull String newName
	) {
		return new ModifyReferenceSortableAttributeCompoundSchemaMutation(reference, renameCompound(name, newName));
	}

	/**
	 * Returns the builder's full message for a new compound that clashes with an attribute. Every attribute these
	 * tests clash with is named in camel case, so the variant the message names is the attribute's own name.
	 */
	@Nonnull
	static String compoundClash(@Nonnull String compound, @Nonnull String attribute) {
		return "Sortable attribute compound `" + compound + "` and existing attribute `" + attribute +
			"` produce the same name `" + attribute + "` in `CAMEL_CASE` convention`! " +
			"Please choose different attribute name.";
	}

	/** Returns the builder's full message for a new attribute with the same name as a compound. */
	@Nonnull
	private static String attributeClash(@Nonnull String name) {
		return "Attribute `" + name + "` and existing sortable attribute compound `" + name +
			"` produce the same name `" + name + "` in `CAMEL_CASE` convention! " +
			"Please choose different attribute name.";
	}

	/** Asserts a raw mutation to the product schema through the session's catalog schema entry point. */
	private static void assertProductClash(
		@Nonnull Evita evita, @Nonnull LocalEntitySchemaMutation mutation, @Nonnull String message
	) {
		assertClash(evita, message, new ModifyEntitySchemaMutation(Entities.PRODUCT, mutation));
	}

	/** Compares the exact error in a dry-run session, so the shared catalog stays unchanged either way. */
	private static void assertClash(
		@Nonnull Evita evita, @Nonnull String message, @Nonnull LocalCatalogSchemaMutation... mutations
	) {
		final SessionTraits traits = new SessionTraits(TEST_CATALOG, READ_WRITE, DRY_RUN);
		try (final EvitaSessionContract session = evita.createSession(traits)) {
			final AttributeAlreadyPresentInEntitySchemaException exception = assertThrows(
				AttributeAlreadyPresentInEntitySchemaException.class, () -> session.updateCatalogSchema(mutations)
			);
			assertEquals(message, exception.getPublicMessage());
		}
	}

	/** Inserts products whose labels and ranks give opposite orders. */
	private static void insertProducts(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.upsertEntity(session.createNewEntity(Entities.PRODUCT, 1)
				.setAttribute(LABEL, Locale.ENGLISH, "a").setAttribute(RANK, 2).setAttribute(TIE_BREAKER, 1));
			session.upsertEntity(session.createNewEntity(Entities.PRODUCT, 2)
				.setAttribute(LABEL, Locale.ENGLISH, "b").setAttribute(RANK, 1).setAttribute(TIE_BREAKER, 1));
		});
	}

	/** Returns primary keys in the natural order of the name shared by the attribute and legacy compound. */
	@Nonnull
	private static List<Integer> productsOrderedByLabel(@Nonnull Evita evita) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.queryListOfEntityReferences(
				query(
					collection(Entities.PRODUCT),
					filterBy(entityLocaleEquals(Locale.ENGLISH)),
					orderBy(attributeNatural(LABEL))
				)
			).stream().map(EntityReferenceContract::getPrimaryKey).toList();
		});
	}
}
