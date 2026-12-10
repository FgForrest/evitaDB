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
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.exception.AttributeAlreadyPresentInEntitySchemaException;
import io.evitadb.api.exception.AttributeNotFoundException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaProvider;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound
	.ModifySortableAttributeCompoundSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound
	.RemoveSortableAttributeCompoundSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.NamingConvention;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static io.evitadb.api.functional.schema.AttributeRenameTest.captureWarnings;
import static io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.activateWithConflictRetry;
import static io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier;
import static io.evitadb.api.functional.schema.SortableAttributeCompoundNameClashTest.compoundClash;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.attributeNatural;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.orderBy;
import static io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement
	.attributeElement;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link ModifySortableAttributeCompoundSchemaNameMutation} moves a sortable attribute compound to its
 * new name in an entity, a reference and a reflected reference. The tests cover naming conflicts, lookup by the
 * new name variants and the warning for collections that hold entities.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Isolated("Captures process-wide compound rename warnings")
@DisplayName("Renaming a sortable attribute compound")
@Tag(CONTRACT)
@Tag(SCHEMA)
@Tag(ATTRIBUTE)
class SortableAttributeCompoundRenameTest implements EvitaTestSupport {
	private static final String ATTRIBUTE_CODE = "code";
	private static final String ATTRIBUTE_ORDER = "order";
	private static final String ATTRIBUTE_PRIORITY = "priority";
	private static final String ATTRIBUTE_NOTE = "note";
	private static final String ATTRIBUTE_MEMO = "memo";
	private static final String ATTRIBUTE_RANK = "rank";
	private static final String COMPOUND_CODE_ORDER = "codeOrder";
	private static final String COMPOUND_DISPLAY_ORDER = "displayOrder";
	private static final String COMPOUND_PRIORITY_NOTE = "priorityNote";
	private static final String COMPOUND_NOTE_PRIORITY = "noteThenPriority";
	private static final String COMPOUND_MEMO_RANK = "memoRank";
	private static final String COMPOUND_RANK_MEMO = "rankThenMemo";
	private static final String NEW_NAME = "catalogPosition";
	private static final String REFERENCE_CATEGORIES = "categories";
	private static final String REFERENCE_PRODUCTS = "products";
	private TestPaths paths;
	private Evita evita;

	/** Creates the entity compound, reference compound and locally declared reflected compound. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("SortableAttributeCompoundRenameTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(Entities.CATEGORY)
					.withReflectedReferenceToEntity(
						REFERENCE_PRODUCTS, Entities.PRODUCT, REFERENCE_CATEGORIES,
						whichIs -> whichIs
							.withAttribute(ATTRIBUTE_MEMO, String.class, attribute -> attribute.nullable())
							.withAttribute(ATTRIBUTE_RANK, Integer.class, attribute -> attribute.nullable())
							.withSortableAttributeCompound(
								COMPOUND_MEMO_RANK, attributeElement(ATTRIBUTE_MEMO), attributeElement(ATTRIBUTE_RANK)
							)
					)
					.updateVia(session);
				session.defineEntitySchema(Entities.PRODUCT)
					.withAttribute(ATTRIBUTE_CODE, String.class, whichIs -> whichIs.nullable().sortable())
					.withAttribute(ATTRIBUTE_ORDER, Integer.class, whichIs -> whichIs.nullable().sortable())
					.withSortableAttributeCompound(
						COMPOUND_CODE_ORDER, attributeElement(ATTRIBUTE_CODE), attributeElement(ATTRIBUTE_ORDER)
					)
					.withReferenceToEntity(
						REFERENCE_CATEGORIES, Entities.CATEGORY, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs.indexedForFiltering()
							.withAttribute(ATTRIBUTE_PRIORITY, Integer.class, attribute -> attribute.nullable())
							.withAttribute(ATTRIBUTE_NOTE, String.class, attribute -> attribute.nullable())
							.withSortableAttributeCompound(
								COMPOUND_PRIORITY_NOTE,
								attributeElement(ATTRIBUTE_PRIORITY), attributeElement(ATTRIBUTE_NOTE)
							)
					)
					.updateVia(session);
			}
		);
	}

	/** Closes the catalog and frees its test storage. */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	@Nested
	@DisplayName("leaves no compound under the old name")
	class OldName {

		/**
		 * Renames the entity compound by a raw mutation.
		 *
		 * @throws AssertionError when the rename is not reflected in the observed result
		 */
		@DisplayName("in an entity, renamed by a schema mutation")
		@Test
		void shouldRemoveEntityCompoundUnderOldNameWhenRenamedByMutation() {
			updateProduct(new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, NEW_NAME));

			assertEquals(Set.of(NEW_NAME), compoundNamesOf(productSchema()));
		}

		/**
		 * Renames the entity compound through the sealed schema editor.
		 *
		 * @throws AssertionError when the rename is not reflected in the observed result
		 */
		@DisplayName("in an entity, renamed through the entity schema builder")
		@Test
		void shouldRemoveEntityCompoundUnderOldNameWhenRenamedThroughSchemaBuilder() {
			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.getEntitySchemaOrThrowException(Entities.PRODUCT)
						.withMutations(
							new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, NEW_NAME)
						)
						.updateVia(session);
				}
			);

			assertEquals(Set.of(NEW_NAME), compoundNamesOf(productSchema()));
		}

		/**
		 * Verifies that a reference compound moves to its new name.
		 *
		 * @throws AssertionError when the rename is not reflected in the observed result
		 */
		@DisplayName("in a reference")
		@Test
		void shouldRemoveReferenceCompoundUnderOldNameWhenRenamed() {
			updateProduct(
				new ModifyReferenceSortableAttributeCompoundSchemaMutation(
					REFERENCE_CATEGORIES,
					new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_PRIORITY_NOTE, NEW_NAME)
				)
			);

			assertEquals(
				Set.of(NEW_NAME),
				compoundNamesOf(productSchema().getReferenceOrThrowException(REFERENCE_CATEGORIES))
			);
		}

		/**
		 * Verifies that a reflected reference moves a locally declared compound to its new name.
		 *
		 * @throws AssertionError when the rename is not reflected in the observed result
		 */
		@DisplayName("in a reflected reference that declares the compound")
		@Test
		void shouldRemoveReflectedReferenceCompoundUnderOldNameWhenRenamed() {
			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateEntitySchema(
						new ModifyEntitySchemaMutation(
							Entities.CATEGORY,
							new ModifyReferenceSortableAttributeCompoundSchemaMutation(
								REFERENCE_PRODUCTS,
								new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_MEMO_RANK, NEW_NAME)
							)
						)
					);
				}
			);

			final ReflectedReferenceSchema reference = (ReflectedReferenceSchema) schemaOf(Entities.CATEGORY)
				.getReferenceOrThrowException(REFERENCE_PRODUCTS);
			assertEquals(Set.of(NEW_NAME), new TreeSet<>(reference.getDeclaredSortableAttributeCompounds().keySet()));
		}

		/**
		 * Verifies that a live catalog keeps only the new compound name across a restart.
		 *
		 * @throws AssertionError when the rename is not reflected in the observed result
		 */
		@DisplayName("in a live catalog, and after a restart")
		@Test
		void shouldRemoveCompoundUnderOldNameInLiveCatalogAndAfterRestart() {
			final Set<String> beforeRestart = compoundNamesOf(renameProductCompoundInLiveCatalogAndRestart());
			final Set<String> afterRestart = compoundNamesOf(productSchema());

			assertAll(
				() -> assertEquals(Set.of(NEW_NAME), beforeRestart, "before the restart"),
				() -> assertEquals(Set.of(NEW_NAME), afterRestart, "after the restart")
			);
		}

		/**
		 * Queries the same collection using both names after a rename.
		 *
		 * @throws AssertionError when the rename is not reflected in the observed result
		 */
		@DisplayName("so that ordering by the old name is refused")
		@Tag(ORDER)
		@Test
		void shouldRefuseOrderingByOldNameWhenCompoundRenamed() {
			updateProduct(new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, NEW_NAME));
			final int productB = insertProduct("b", 1);
			final int productA = insertProduct("a", 2);

			assertEquals(List.of(productA, productB), productsOrderedBy(NEW_NAME));
			assertThrows(AttributeNotFoundException.class, () -> productsOrderedBy(COMPOUND_CODE_ORDER));
		}

		/**
		 * Verifies that a rename frees the old name within the same update, so another compound renamed onto it
		 * keeps its own elements there.
		 *
		 * @throws AssertionError when the second rename is refused or a compound ends up with the wrong elements
		 */
		@DisplayName("so that another compound can take the old name in the same update")
		@Test
		void shouldReuseFreedNameWhenAnotherCompoundIsRenamedOntoItInSameUpdate() {
			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.getEntitySchemaOrThrowException(Entities.PRODUCT)
						.openForWrite()
						.withSortableAttributeCompound(
							COMPOUND_DISPLAY_ORDER, attributeElement(ATTRIBUTE_ORDER), attributeElement(ATTRIBUTE_CODE)
						)
						.updateVia(session);
				}
			);

			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateEntitySchema(
						new ModifyEntitySchemaMutation(
							Entities.PRODUCT,
							new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, NEW_NAME),
							new ModifySortableAttributeCompoundSchemaNameMutation(
								COMPOUND_DISPLAY_ORDER, COMPOUND_CODE_ORDER
							)
						)
					);
				}
			);

			final EntitySchemaContract schema = productSchema();
			assertEquals(Set.of(COMPOUND_CODE_ORDER, NEW_NAME), compoundNamesOf(schema));
			assertEquals(
				List.of(attributeElement(ATTRIBUTE_ORDER), attributeElement(ATTRIBUTE_CODE)),
				schema.getSortableAttributeCompound(COMPOUND_CODE_ORDER).orElseThrow().getAttributeElements()
			);
			assertEquals(
				List.of(attributeElement(ATTRIBUTE_CODE), attributeElement(ATTRIBUTE_ORDER)),
				schema.getSortableAttributeCompound(NEW_NAME).orElseThrow().getAttributeElements()
			);
		}

	}

	@Nested
	@DisplayName("refuses names that conflict with another compound or an attribute")
	class NameConflicts {

		/**
		 * Verifies that an entity compound rename onto the raw name or a naming variant of another entity compound,
		 * or onto a naming variant of an entity attribute, is refused and leaves both compounds unchanged.
		 *
		 * @param newName the raw name or naming variant of a compound or attribute
		 * @param conflictingAttribute the existing attribute name when this is a cross-kind clash
		 * @throws AssertionError when the rename is accepted or the stored compounds change
		 */
		@DisplayName("in an entity")
		@ParameterizedTest
		@CsvSource({COMPOUND_DISPLAY_ORDER + ",", "DisplayOrder,", "Code,code"})
		void shouldRefuseRenameWhenNameCollidesInEntity(
			@Nonnull String newName, @Nullable String conflictingAttribute
		) {
			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.getEntitySchemaOrThrowException(Entities.PRODUCT)
						.openForWrite()
						.withSortableAttributeCompound(
							COMPOUND_DISPLAY_ORDER, attributeElement(ATTRIBUTE_ORDER), attributeElement(ATTRIBUTE_CODE)
						)
						.updateVia(session);
				}
			);

			assertRenameConflict(
				newName, conflictingAttribute,
				() -> updateProduct(
					new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, newName)
				)
			);

			final EntitySchemaContract schema = productSchema();
			assertEquals(Set.of(COMPOUND_CODE_ORDER, COMPOUND_DISPLAY_ORDER), compoundNamesOf(schema));
			assertEquals(
				List.of(attributeElement(ATTRIBUTE_ORDER), attributeElement(ATTRIBUTE_CODE)),
				schema.getSortableAttributeCompound(COMPOUND_DISPLAY_ORDER).orElseThrow().getAttributeElements()
			);
		}

		/**
		 * Verifies that a reference compound rename onto the raw name or a naming variant of another compound of the
		 * reference, or onto a naming variant of a reference attribute, is refused and leaves both compounds
		 * unchanged.
		 *
		 * @param newName the raw name or naming variant of a compound or attribute
		 * @param conflictingAttribute the existing attribute name when this is a cross-kind clash
		 * @throws AssertionError when the rename is accepted or the stored compounds change
		 */
		@DisplayName("in a reference")
		@ParameterizedTest
		@CsvSource({COMPOUND_NOTE_PRIORITY + ",", "NoteThenPriority,", "Priority,priority"})
		void shouldRefuseRenameWhenNameCollidesInReference(
			@Nonnull String newName, @Nullable String conflictingAttribute
		) {
			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.getEntitySchemaOrThrowException(Entities.PRODUCT)
						.openForWrite()
						.withReferenceToEntity(
							REFERENCE_CATEGORIES, Entities.CATEGORY, Cardinality.ZERO_OR_MORE,
							whichIs -> whichIs.withSortableAttributeCompound(
								COMPOUND_NOTE_PRIORITY,
								attributeElement(ATTRIBUTE_NOTE), attributeElement(ATTRIBUTE_PRIORITY)
							)
						)
						.updateVia(session);
				}
			);

			assertRenameConflict(
				newName, conflictingAttribute,
				() -> updateProduct(
					new ModifyReferenceSortableAttributeCompoundSchemaMutation(
						REFERENCE_CATEGORIES,
						new ModifySortableAttributeCompoundSchemaNameMutation(
							COMPOUND_PRIORITY_NOTE, newName
						)
					)
				)
			);

			final ReferenceSchemaContract reference = productSchema()
				.getReferenceOrThrowException(REFERENCE_CATEGORIES);
			assertEquals(Set.of(COMPOUND_PRIORITY_NOTE, COMPOUND_NOTE_PRIORITY), compoundNamesOf(reference));
			assertEquals(
				List.of(attributeElement(ATTRIBUTE_NOTE), attributeElement(ATTRIBUTE_PRIORITY)),
				reference.getSortableAttributeCompound(COMPOUND_NOTE_PRIORITY).orElseThrow().getAttributeElements()
			);
		}

		/**
		 * Verifies that renaming a compound the reflected reference declares is refused when the new name is the raw
		 * name or a naming variant of a compound or attribute the reflection declares, or a naming variant of one it
		 * inherits from the source reference, and that the declared compounds stay unchanged.
		 *
		 * @param newName the raw name or naming variant of a compound or attribute
		 * @param conflictingAttribute the existing attribute name when this is a cross-kind clash
		 * @throws AssertionError when the rename is accepted or the stored compounds change
		 */
		@DisplayName("in local and inherited names of a reflected reference")
		@ParameterizedTest
		@CsvSource({COMPOUND_RANK_MEMO + ",", "RankThenMemo,", "Memo,memo", "PriorityNote,", "Note,note"})
		void shouldRefuseRenameWhenNameCollidesInReflectedReference(
			@Nonnull String newName, @Nullable String conflictingAttribute
		) {
			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.getEntitySchemaOrThrowException(Entities.CATEGORY)
						.openForWrite()
						.withReflectedReferenceToEntity(
							REFERENCE_PRODUCTS, Entities.PRODUCT, REFERENCE_CATEGORIES,
							whichIs -> whichIs.withAttributesInherited().withSortableAttributeCompound(
								COMPOUND_RANK_MEMO, attributeElement(ATTRIBUTE_RANK), attributeElement(ATTRIBUTE_MEMO)
							)
						)
						.updateVia(session);
				}
			);

			assertRenameConflict(
				newName, conflictingAttribute,
				() -> SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.updateEntitySchema(
							new ModifyEntitySchemaMutation(
								Entities.CATEGORY,
								new ModifyReferenceSortableAttributeCompoundSchemaMutation(
									REFERENCE_PRODUCTS,
									new ModifySortableAttributeCompoundSchemaNameMutation(
										COMPOUND_MEMO_RANK, newName
									)
								)
							)
						);
					}
				)
			);

			final ReflectedReferenceSchema reference = (ReflectedReferenceSchema) schemaOf(Entities.CATEGORY)
				.getReferenceOrThrowException(REFERENCE_PRODUCTS);
			assertEquals(
				Set.of(COMPOUND_MEMO_RANK, COMPOUND_RANK_MEMO),
				new TreeSet<>(reference.getDeclaredSortableAttributeCompounds().keySet())
			);
			assertEquals(
				List.of(attributeElement(ATTRIBUTE_RANK), attributeElement(ATTRIBUTE_MEMO)),
				reference.getDeclaredSortableAttributeCompound(COMPOUND_RANK_MEMO).orElseThrow().getAttributeElements()
			);
		}

		/**
		 * Verifies that the compound's own old name is not a conflict, so a rename may move the compound onto a
		 * naming variant of the name it already has, in an entity and in a reference.
		 *
		 * @throws AssertionError when a rename is refused or the old name remains
		 */
		@DisplayName("but accepts a naming variant of the compound's own name")
		@Test
		void shouldAllowRenameWhenNewNameIsNamingVariantOfOwnName() {
			updateProduct(new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, "CodeOrder"));
			updateProduct(renameReferenceCompound(REFERENCE_CATEGORIES, COMPOUND_PRIORITY_NOTE, "PriorityNote"));

			final EntitySchemaContract schema = productSchema();
			assertEquals(Set.of("CodeOrder"), compoundNamesOf(schema));
			assertEquals(
				Set.of("PriorityNote"), compoundNamesOf(schema.getReferenceOrThrowException(REFERENCE_CATEGORIES))
			);
		}

		/**
		 * Asserts the established same-kind refusal or the builder's exact message for a cross-kind clash.
		 *
		 * @param newName the proposed compound name
		 * @param conflictingAttribute the attribute that already holds the name, if any
		 * @param rename the raw rename operation
		 */
		private void assertRenameConflict(
			@Nonnull String newName, @Nullable String conflictingAttribute, @Nonnull Executable rename
		) {
			if (conflictingAttribute == null) {
				final InvalidSchemaMutationException exception =
					assertThrows(InvalidSchemaMutationException.class, rename);
				assertTrue(exception.getMessage().contains("`" + newName + "`"), exception::getMessage);
			} else {
				final AttributeAlreadyPresentInEntitySchemaException exception = assertThrows(
					AttributeAlreadyPresentInEntitySchemaException.class, rename
				);
				assertEquals(
					compoundClash(newName, conflictingAttribute), exception.getPublicMessage()
				);
			}
		}

	}

	@Nested
	@DisplayName("gives the compound the name variants of its new name")
	class NameVariants {

		/**
		 * Checks entity compound variants across WAL replay.
		 *
		 * @throws AssertionError when the rename is not reflected in the observed result
		 */
		@DisplayName("in an entity, and keeps them after a restart")
		@Test
		void shouldGiveEntityCompoundNameVariantsOfNewNameWhenRenamed() {
			final EntitySchemaContract beforeRestart = renameProductCompoundInLiveCatalogAndRestart();
			final EntitySchemaContract afterRestart = productSchema();

			assertAll(
				() -> assertNameVariantsOfNewName(beforeRestart, "before the restart"),
				() -> assertNameVariantsOfNewName(afterRestart, "after the restart")
			);
		}

		/**
		 * Checks the variants of a renamed reference compound.
		 *
		 * @throws AssertionError when the rename is not reflected in the observed result
		 */
		@DisplayName("in a reference")
		@Test
		void shouldGiveReferenceCompoundNameVariantsOfNewNameWhenRenamed() {
			updateProduct(
				new ModifyReferenceSortableAttributeCompoundSchemaMutation(
					REFERENCE_CATEGORIES,
					new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_PRIORITY_NOTE, NEW_NAME)
				)
			);

			assertNameVariantsOfNewName(
				productSchema().getReferenceOrThrowException(REFERENCE_CATEGORIES), "in the reference"
			);
		}

		/**
		 * Checks the variants of a renamed compound that the reflected reference declares itself.
		 *
		 * @throws AssertionError when a variant is missing or resolves to a different compound
		 */
		@DisplayName("in a reflected reference that declares the compound")
		@Test
		void shouldGiveReflectedReferenceCompoundNameVariantsOfNewNameWhenRenamed() {
			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateEntitySchema(
						new ModifyEntitySchemaMutation(
							Entities.CATEGORY, renameReferenceCompound(REFERENCE_PRODUCTS, COMPOUND_MEMO_RANK, NEW_NAME)
						)
					);
				}
			);

			assertNameVariantsOfNewName(
				schemaOf(Entities.CATEGORY).getReferenceOrThrowException(REFERENCE_PRODUCTS),
				"in the reflected reference"
			);
		}

	}

	/** Exercises renames on both sides of reference inheritance. */
	@Nested
	@DisplayName("Across a reflected reference")
	class ReflectionRenames {

		/**
		 * Refuses both raw and variant collisions before exchanging the source or refreshing its reflection.
		 * If the same warm-up batch already exchanged the reflection, the refusal raises the barrier and
		 * activation reloads the published schemas from before the batch.
		 *
		 * @param newName the destination of the source rename
		 * @param catalogBatch whether to use the catalog-level mutation entry point
		 * @throws AssertionError when the source rename is accepted or an unexpected schema change occurs
		 */
		@ParameterizedTest
		@CsvSource({"LocalOrder, false", "localOrder, false", "LocalOrder, true", "localOrder, true"})
		@DisplayName("Refuses a source rename onto a name used by a reflection")
		void shouldRefuseSourceRenameWhenReflectionUsesDestination(
			@Nonnull String newName, boolean catalogBatch
		) {
			configureReflectionInheritance(true, catalogBatch ? "temporaryLocalOrder" : "localOrder");
			final EntitySchemaContract productBefore = productSchema();
			final EntitySchemaContract categoryBefore = schemaOf(Entities.CATEGORY);
			final ModifyEntitySchemaMutation rename = new ModifyEntitySchemaMutation(
				Entities.PRODUCT, renameReferenceCompound(REFERENCE_CATEGORIES, "sourceOrder", newName)
			);

			final Evita engine = SortableAttributeCompoundRenameTest.this.evita;
			if (catalogBatch) {
				final InvalidSchemaMutationException exception = assertRefusalRaisesTheBarrier(
					engine, TEST_CATALOG, InvalidSchemaMutationException.class,
					() -> engine.updateCatalog(TEST_CATALOG, session -> {
						session.updateCatalogSchema(
							new ModifyEntitySchemaMutation(
								Entities.CATEGORY,
								renameReferenceCompound(REFERENCE_PRODUCTS, "temporaryLocalOrder", "localOrder")
							),
							rename
						);
					})
				);
				assertTrue(exception.getMessage().contains(REFERENCE_PRODUCTS), exception::getMessage);
				activateWithConflictRetry(engine, TEST_CATALOG);
				assertEquals(productBefore, productSchema());
				final EntitySchemaContract categoryAfter = schemaOf(Entities.CATEGORY);
				assertEquals(categoryBefore, categoryAfter);
				assertEquals(
					categoryBefore.getReferenceOrThrowException(REFERENCE_PRODUCTS).getSortableAttributeCompounds(),
					categoryAfter.getReferenceOrThrowException(REFERENCE_PRODUCTS).getSortableAttributeCompounds()
				);
				return;
			}

			engine.updateCatalog(TEST_CATALOG, session -> {
				final InvalidSchemaMutationException exception = assertThrows(
					InvalidSchemaMutationException.class,
					() -> session.updateEntitySchema(rename)
				);
				assertTrue(exception.getMessage().contains(REFERENCE_PRODUCTS), exception::getMessage);
				assertEquals(productBefore, session.getEntitySchemaOrThrowException(Entities.PRODUCT));
				final SealedEntitySchema categoryAfter = session.getEntitySchemaOrThrowException(Entities.CATEGORY);
				final ReferenceSchemaContract reflectionBefore =
					categoryBefore.getReferenceOrThrowException(REFERENCE_PRODUCTS);
				final ReferenceSchemaContract reflectionAfter =
					categoryAfter.getReferenceOrThrowException(REFERENCE_PRODUCTS);
				assertEquals(categoryBefore, categoryAfter);
				assertEquals(
					reflectionBefore.getSortableAttributeCompounds(),
					reflectionAfter.getSortableAttributeCompounds()
				);
			});
		}

		/**
		 * Allows a rename whose destination is excluded from reflection inheritance.
		 *
		 * @throws AssertionError when the source rename or the reflection's local compound is missing
		 */
		@Test
		@DisplayName("Allows a source rename when the reflection excludes the compound")
		void shouldAllowSourceRenameWhenReflectionExcludesCompound() {
			configureReflectionInheritance(false, "localOrder");
			updateProduct(renameReferenceCompound(REFERENCE_CATEGORIES, "sourceOrder", "LocalOrder"));

			assertTrue(productSchema().getReferenceOrThrowException(REFERENCE_CATEGORIES)
				.getSortableAttributeCompound("LocalOrder").isPresent());
			final ReferenceSchemaContract reflection =
				schemaOf(Entities.CATEGORY).getReferenceOrThrowException(REFERENCE_PRODUCTS);
			assertFalse(reflection.getSortableAttributeCompound("LocalOrder").isPresent());
			assertTrue(reflection.getSortableAttributeCompound("localOrder").isPresent());
		}

		/**
		 * Allows a source rename onto the reflection's local name when the same update then removes the renamed
		 * compound: only a rename destination that survives the update can reach the reflection.
		 *
		 * @throws AssertionError when the update is refused or either schema ends up with the wrong compounds
		 */
		@Test
		@DisplayName("Allows a source rename onto a name used by a reflection when the same update removes it")
		void shouldAllowSourceRenameWhenSameUpdateRemovesRenamedCompound() {
			configureReflectionInheritance(true, "localOrder");

			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(
					new ModifyEntitySchemaMutation(
						Entities.PRODUCT,
						renameReferenceCompound(REFERENCE_CATEGORIES, "sourceOrder", "localOrder"),
						new ModifyReferenceSortableAttributeCompoundSchemaMutation(
							REFERENCE_CATEGORIES, new RemoveSortableAttributeCompoundSchemaMutation("localOrder")
						)
					)
				);
			});

			assertEquals(
				Set.of(COMPOUND_PRIORITY_NOTE),
				compoundNamesOf(productSchema().getReferenceOrThrowException(REFERENCE_CATEGORIES))
			);
			final ReferenceSchemaContract reflection =
				schemaOf(Entities.CATEGORY).getReferenceOrThrowException(REFERENCE_PRODUCTS);
			assertTrue(reflection.getSortableAttributeCompound("sourceOrder").isEmpty());
			assertEquals(
				List.of(attributeElement(ATTRIBUTE_MEMO), attributeElement(ATTRIBUTE_RANK)),
				reflection.getSortableAttributeCompound("localOrder").orElseThrow().getAttributeElements()
			);
		}

		/**
		 * Refuses a source rename onto a name the reflection declares when the catalog is live, so that the rename
		 * runs in a transaction. Both schemas stay as they were within the session, and the refusal rolls the
		 * transaction back when the session closes.
		 *
		 * @throws AssertionError when the source rename is accepted, the transaction commits or either schema changes
		 */
		@Test
		@DisplayName("Refuses a source rename onto a name used by a reflection in a live catalog")
		void shouldRefuseSourceRenameWhenReflectionUsesDestinationInLiveCatalog() {
			configureReflectionInheritance(true, "localOrder");
			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(
				TEST_CATALOG, EvitaSessionContract::goLiveAndClose
			);
			final EntitySchemaContract productBefore = productSchema();
			final EntitySchemaContract categoryBefore = schemaOf(Entities.CATEGORY);

			final RollbackException rollback = assertThrows(
				RollbackException.class,
				() -> SortableAttributeCompoundRenameTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
					final InvalidSchemaMutationException exception = assertThrows(
						InvalidSchemaMutationException.class,
						() -> session.updateEntitySchema(
							new ModifyEntitySchemaMutation(
								Entities.PRODUCT,
								renameReferenceCompound(REFERENCE_CATEGORIES, "sourceOrder", "localOrder")
							)
						)
					);
					assertTrue(exception.getMessage().contains(REFERENCE_PRODUCTS), exception::getMessage);
					assertEquals(productBefore, session.getEntitySchemaOrThrowException(Entities.PRODUCT));
					assertEquals(categoryBefore, session.getEntitySchemaOrThrowException(Entities.CATEGORY));
				})
			);

			assertInstanceOf(InvalidSchemaMutationException.class, rollback.getCause());
			assertEquals(productBefore, productSchema());
			assertEquals(categoryBefore, schemaOf(Entities.CATEGORY));
		}

		/**
		 * Adds the source and local compounds and configures inheritance of the source compound.
		 *
		 * @param inheritCompound whether the reflected reference inherits both the source and renamed compound
		 * @param localName the name of the compound declared on the reflection
		 */
		private void configureReflectionInheritance(boolean inheritCompound, @Nonnull String localName) {
			SortableAttributeCompoundRenameTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
					.withReferenceToEntity(REFERENCE_CATEGORIES, Entities.CATEGORY, Cardinality.ZERO_OR_MORE,
						reference -> reference.withSortableAttributeCompound(
							"sourceOrder", attributeElement(ATTRIBUTE_PRIORITY), attributeElement(ATTRIBUTE_NOTE)
						))
					.updateVia(session);
				session.getEntitySchemaOrThrowException(Entities.CATEGORY).openForWrite()
					.withReflectedReferenceToEntity(REFERENCE_PRODUCTS, Entities.PRODUCT, REFERENCE_CATEGORIES,
						reference -> {
							if (inheritCompound) {
								reference.withAttributesInherited();
							} else {
								reference.withAttributesInheritedExcept("sourceOrder", "LocalOrder");
							}
							reference.withSortableAttributeCompound(
								localName, attributeElement(ATTRIBUTE_MEMO), attributeElement(ATTRIBUTE_RANK)
							);
						})
					.updateVia(session);
			});
		}
	}

	/**
	 * Creates a mutation that renames a compound on a reference.
	 *
	 * @param reference the reference that declares the compound
	 * @param from the compound's current name
	 * @param to the compound's destination name
	 * @return the reference mutation
	 */
	@Nonnull
	private static ModifyReferenceSortableAttributeCompoundSchemaMutation renameReferenceCompound(
		@Nonnull String reference, @Nonnull String from, @Nonnull String to
	) {
		return new ModifyReferenceSortableAttributeCompoundSchemaMutation(
			reference, new ModifySortableAttributeCompoundSchemaNameMutation(from, to)
		);
	}

	/**
	 * Verifies that each rename over stored entities warns about the new sort index.
	 *
	 * @throws AssertionError when an entity or reference compound rename does not warn
	 */
	@Test
	@DisplayName("Warns when renamed compounds need a full reindex")
	void shouldWarnWhenRenamingCompoundsOverStoredEntities() {
		insertProduct("a", 1);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.upsertEntity(session.createNewEntity(Entities.CATEGORY));
		});

		final List<String> warnings = captureWarnings("Sortable attribute compound `", () -> {
			updateProduct(new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, NEW_NAME));
			updateProduct(new ModifyReferenceSortableAttributeCompoundSchemaMutation(
				REFERENCE_CATEGORIES,
				new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_PRIORITY_NOTE, NEW_NAME)
			));
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(
					Entities.CATEGORY,
					new ModifyReferenceSortableAttributeCompoundSchemaMutation(
						REFERENCE_PRODUCTS,
						new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_MEMO_RANK, NEW_NAME)
					)
				));
			});
		});

		assertEquals(List.of(
			"Sortable attribute compound `codeOrder` of entity `PRODUCT` was renamed to `catalogPosition`",
			"Sortable attribute compound `priorityNote` of reference `categories` of entity `PRODUCT` " +
				"was renamed to `catalogPosition`",
			"Sortable attribute compound `memoRank` of reference `products` of entity `CATEGORY` " +
				"was renamed to `catalogPosition`"
		), warnings);
	}

	/**
	 * Verifies that entity, reference and reflected reference compound renames over collections without entities do
	 * not log a warning.
	 *
	 * @throws AssertionError when a rename warning is logged
	 */
	@Test
	@DisplayName("Does not warn when the collections hold no entities")
	void shouldNotWarnWhenRenamingCompoundsOverCollectionWithoutEntities() {
		final List<String> warnings = captureWarnings("Sortable attribute compound `", () -> {
			updateProduct(new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, NEW_NAME));
			updateProduct(renameReferenceCompound(REFERENCE_CATEGORIES, COMPOUND_PRIORITY_NOTE, NEW_NAME));
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(
					Entities.CATEGORY, renameReferenceCompound(REFERENCE_PRODUCTS, COMPOUND_MEMO_RANK, NEW_NAME)
				));
			});
		});

		assertEquals(List.of(), warnings);
	}

	/**
	 * Verifies that a rename to the name the compound already has does not log a warning over a stored entity.
	 *
	 * @throws AssertionError when a rename warning is logged
	 */
	@Test
	@DisplayName("Does not warn about a rename to the name the compound already has")
	void shouldNotWarnWhenCompoundRenamedToItsOwnName() {
		insertProduct("a", 1);

		final List<String> warnings = captureWarnings(
			"Sortable attribute compound `",
			() -> updateProduct(
				new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, COMPOUND_CODE_ORDER)
			)
		);

		assertEquals(List.of(), warnings);
	}

	/**
	 * Asserts that the compound renamed to {@link #NEW_NAME} carries the name variants generated from that name, and
	 * that the owner finds it by each of them - the lookup the external APIs resolve the names of their order
	 * constraints with.
	 *
	 * @param owner the entity or reference schema owning the renamed compound
	 * @param when  the moment the schema was read, used in the failure messages
	 * @throws AssertionError when a variant is missing or resolves to a different compound
	 */
	private static void assertNameVariantsOfNewName(
		@Nonnull SortableAttributeCompoundSchemaProvider<?, ?> owner,
		@Nonnull String when
	) {
		final Map<NamingConvention, String> expectedVariants = NamingConvention.generate(NEW_NAME);
		final SortableAttributeCompoundSchemaContract compound = owner.getSortableAttributeCompound(NEW_NAME)
			.orElseThrow();
		assertEquals(expectedVariants, compound.getNameVariants(), "name variants " + when);
		for (final Map.Entry<NamingConvention, String> variant : expectedVariants.entrySet()) {
			assertEquals(
				NEW_NAME,
				owner.getSortableAttributeCompoundByName(variant.getValue(), variant.getKey())
					.map(SortableAttributeCompoundSchemaContract::getName)
					.orElse(null),
				"compound found by `" + variant.getValue() + "` in " + variant.getKey() + " " + when
			);
		}
	}

	/**
	 * Applies the mutation to the product entity schema.
	 *
	 * @param mutation the mutation to apply
	 * @throws InvalidSchemaMutationException when the schema rejects the mutation
	 */
	private void updateProduct(@Nonnull LocalEntitySchemaMutation mutation) {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.updateEntitySchema(new ModifyEntitySchemaMutation(Entities.PRODUCT, mutation));
			}
		);
	}

	/**
	 * Takes the catalog live, renames the product compound `codeOrder` to {@link #NEW_NAME} in a transaction whose
	 * changes are visible when it returns, and then restarts the engine on the same storage.
	 *
	 * @return the product schema as it stood before the restart
	 */
	@Nonnull
	private EntitySchemaContract renameProductCompoundInLiveCatalogAndRestart() {
		this.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.updateEntitySchema(
					new ModifyEntitySchemaMutation(
						Entities.PRODUCT,
						new ModifySortableAttributeCompoundSchemaNameMutation(COMPOUND_CODE_ORDER, NEW_NAME)
					)
				);
			},
			CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
		);
		final EntitySchemaContract beforeRestart = productSchema();

		// the restart replays the WAL, mutation by mutation
		this.evita.close();
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		return beforeRestart;
	}

	/**
	 * Stores a new product with the given values of the compound attributes.
	 *
	 * @param code  the value of the attribute `code`
	 * @param order the value of the attribute `order`
	 * @return the primary key of the stored product
	 */
	private int insertProduct(@Nonnull String code, int order) {
		return this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				return session.upsertEntity(
					session.createNewEntity(Entities.PRODUCT)
						.setAttribute(ATTRIBUTE_CODE, code)
						.setAttribute(ATTRIBUTE_ORDER, order)
				).getPrimaryKeyOrThrowException();
			}
		);
	}

	/**
	 * Returns the primary keys of all products in the natural order of the attribute or compound.
	 *
	 * @param attributeOrCompoundName the name of the attribute or sortable attribute compound to order by
	 * @return the primary keys in the requested order
	 */
	@Nonnull
	private List<Integer> productsOrderedBy(@Nonnull String attributeOrCompoundName) {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				final List<EntityReferenceContract> references = session.queryListOfEntityReferences(
					query(collection(Entities.PRODUCT), orderBy(attributeNatural(attributeOrCompoundName)))
				);
				final List<Integer> primaryKeys = new ArrayList<>(references.size());
				for (final EntityReferenceContract reference : references) {
					primaryKeys.add(reference.getPrimaryKey());
				}
				return primaryKeys;
			}
		);
	}

	/**
	 * Returns the product entity schema as the catalog holds it now.
	 *
	 * @return the product entity schema
	 */
	@Nonnull
	private EntitySchemaContract productSchema() {
		return schemaOf(Entities.PRODUCT);
	}

	/**
	 * Returns the entity schema of the entity type as the catalog holds it now.
	 *
	 * @param entityType the entity type
	 * @return the entity schema
	 */
	@Nonnull
	private EntitySchemaContract schemaOf(@Nonnull String entityType) {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.getEntitySchemaOrThrowException(entityType);
			}
		);
	}

	/**
	 * Returns the names of the sortable attribute compounds of the entity or reference schema.
	 *
	 * @param owner the entity or reference schema
	 * @return the names, sorted
	 */
	@Nonnull
	private static Set<String> compoundNamesOf(@Nonnull SortableAttributeCompoundSchemaProvider<?, ?> owner) {
		return new TreeSet<>(owner.getSortableAttributeCompounds().keySet());
	}

}
