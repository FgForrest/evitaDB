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

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.query.require.HierarchyContent;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.SealedInstance;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.ParentEntity;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.and;
import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetch;
import static io.evitadb.api.query.QueryConstraints.entityFetchAll;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.api.query.QueryConstraints.entityLocaleEquals;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.hierarchyContent;
import static io.evitadb.api.query.QueryConstraints.level;
import static io.evitadb.api.query.QueryConstraints.referenceContent;
import static io.evitadb.api.query.QueryConstraints.require;
import static io.evitadb.api.query.QueryConstraints.stopAt;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.HIERARCHY;
import static io.evitadb.test.TestTags.PROXY;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies where the entity ends up in the hierarchy when its parent is written through a custom editor contract.
 * The parent may be given by a primary key, by an {@link EntityReferenceContract} or by a custom contract, and null
 * always turns the entity into a root one.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Entity editor proxy writing parent entity")
@ExtendWith(EvitaParameterResolver.class)
@Tag(CONTRACT)
@Tag(PROXY)
@Tag(HIERARCHY)
class ParentEditorProxyingFunctionalTest {
	private static final String PARENT_EDITOR_DATA_SET = "parentEditorDataSet";
	private static final String LIVE_PARENT_EDITOR_DATA_SET = "liveParentEditorDataSet";
	private static final String WARM_PARENT_EDITOR_DATA_SET = "warmParentEditorDataSet";
	private static final String CATEGORY = "category";
	private static final String CODE = "code";
	private static final String NAME = "name";
	private static final Locale CZECH = new Locale("cs");
	private static final String RELATED = "related";
	private static final int FIRST_ROOT = 1;
	private static final int SECOND_ROOT = 2;

	/**
	 * Defines the schema and stores two root categories. Every test creates its own child category.
	 *
	 * @param evita the evitaDB instance
	 */
	@DataSet(value = PARENT_EDITOR_DATA_SET, destroyAfterClass = true, readOnly = false)
	void setUp(Evita evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(CATEGORY)
					.withoutGeneratedPrimaryKey()
					.withHierarchy()
					.withReferenceToEntity(RELATED, CATEGORY, Cardinality.ZERO_OR_ONE)
					.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable)
					.withLocale(CZECH, Locale.ENGLISH)
					.withAttribute(NAME, String.class, whichIs -> whichIs.localized().nullable())
					.updateVia(session);
				session.createNewEntity(CATEGORY, FIRST_ROOT).upsertVia(session);
				session.createNewEntity(CATEGORY, SECOND_ROOT).upsertVia(session);
			}
		);
	}

	/**
	 * Creates the same catalog in the transactional state.
	 *
	 * @param evita the evitaDB instance to fill
	 */
	@DataSet(value = LIVE_PARENT_EDITOR_DATA_SET, readOnly = false, expectedCatalogState = CatalogState.ALIVE)
	void setUpLive(@Nonnull Evita evita) {
		setUp(evita);
		evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
	}

	/**
	 * Creates the same catalog and leaves it in warm-up.
	 *
	 * @param evita the evitaDB instance to fill
	 */
	@DataSet(value = WARM_PARENT_EDITOR_DATA_SET, readOnly = false, expectedCatalogState = CatalogState.WARMING_UP)
	void setUpWarm(@Nonnull Evita evita) {
		setUp(evita);
	}

	/** Verifies reuse of an editor across transaction outcomes. */
	@Nested
	@DisplayName("Reusing hierarchy editors")
	class EditorTransactionTest {

		/**
		 * Verifies that a committed editor accepts further changes.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(LIVE_PARENT_EDITOR_DATA_SET)
		@DisplayName("Reuses the same editor twice in one transaction and again after commit")
		void shouldReuseEditorBeforeAndAfterCommit(@Nonnull Evita evita) {
			final CategoryEditor editor = evita.updateCatalog(TEST_CATALOG, session -> {
				final CategoryEditor draft = session.createNewEntity(CategoryEditor.class, 88);
				draft.setCode("first");
				draft.upsertVia(session);
				draft.setCode("second");
				draft.upsertVia(session);
				return draft;
			});
			evita.updateCatalog(TEST_CATALOG, session -> {
				editor.setCode("third");
				editor.upsertVia(session);
			});
			assertEquals("third", evita.queryCatalog(TEST_CATALOG, session -> {
				return session.getEntity(CategoryEditor.class, 88, attributeContentAll()).orElseThrow().getCode();
			}));
		}

		/**
		 * Verifies that a failed update in warm-up, where writes are not rolled back, keeps the editor usable.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(WARM_PARENT_EDITOR_DATA_SET)
		@DisplayName("Reuses the editor after a warm-up updater throws")
		void shouldReuseEditorWhenWarmUpUpdaterThrows(@Nonnull Evita evita) {
			final AtomicReference<CategoryEditor> saved = new AtomicReference<>();
			assertThrows(IllegalStateException.class, () -> evita.updateCatalog(
				TEST_CATALOG, (Consumer<EvitaSessionContract>) session -> {
					final CategoryEditor draft = session.createNewEntity(CategoryEditor.class, 89);
					draft.upsertVia(session);
					saved.set(draft);
					throw new IllegalStateException();
				}
			));
			evita.updateCatalog(TEST_CATALOG, session -> {
				saved.get().setCode("reused");
				saved.get().upsertVia(session);
			});
			assertEquals("reused", evita.queryCatalog(TEST_CATALOG, session -> {
				return session.getEntity(CategoryEditor.class, 89, attributeContentAll()).orElseThrow().getCode();
			}));
		}
	}

	/** Exercises editing the current parent through the child. */
	@Nested
	@DisplayName("Editing the current parent")
	class ExistingParentTest {

		/** Verifies the parent consumer edits the stored parent. */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Stores changes to the current parent in a deep upsert")
		void shouldStoreParentChangesWhenEditingThroughChild(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(CATEGORY, 61).upsertVia(session);
				session.createNewEntity(CATEGORY, 62).setParent(61).upsertVia(session);
				final CategoryEditor child = session.getEntity(
					SealedCategory.class, 62, hierarchyContent(entityFetchAll())
				).orElseThrow().openForWrite();
				child.withParent(61, parent -> parent.setCode("updated"));
				child.upsertDeeplyVia(session);
				assertEquals(61, fetchParentId(session, 62));
				assertEquals(
					"updated", session.getEntity(CATEGORY, 61, attributeContentAll()).orElseThrow().getAttribute(CODE)
				);
			});
		}

		/**
		 * Verifies successive edits of the same stored parent through one child editor.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Stores two successive changes to the current parent through one child editor")
		void shouldEditCurrentParentAgainAfterDeepUpsert(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(CATEGORY, 64).upsertVia(session);
				session.createNewEntity(CATEGORY, 65).setParent(64).upsertVia(session);
				final CategoryEditor child = session.getEntity(
					SealedCategory.class, 65, hierarchyContent(entityFetchAll())
				).orElseThrow().openForWrite();
				for (String code : List.of("first", "second")) {
					child.withParent(64, parent -> parent.setCode(code));
					child.upsertDeeplyVia(session);
					assertEquals(code,
						session.getEntity(CATEGORY, 64, attributeContentAll()).orElseThrow().getAttribute(CODE));
				}
			});
		}

		/**
		 * Verifies that writing an attribute requires no hierarchy content.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Stores a child update with hierarchy unavailable to the editor")
		void shouldStoreChildWhenHierarchyWasNotFetched(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(CATEGORY, 66).setParent(FIRST_ROOT).upsertVia(session);
				final CategoryEditor child = session.getEntity(
					SealedCategory.class, 66, attributeContentAll()
				).orElseThrow().openForWrite();
				child.setCode("updated");
				child.upsertVia(session);
				assertEquals("updated", child.getCode());
				assertNull(child.getParentId());
				assertThrows(ContextMissingException.class, ((SealedEntityProxy) child).entity()::getParentEntity);
				assertEquals(FIRST_ROOT, fetchParentId(session, 66));
			});
		}

		/**
		 * Verifies that deep upsert reports a back edge between two editors.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Rejects a deep upsert of mutually parenting editors")
		void shouldRejectCyclicParentEditorsWhenUpsertingDeeply(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final CategoryEditor first = session.createNewEntity(CategoryEditor.class, 67);
				final CategoryEditor second = session.createNewEntity(CategoryEditor.class, 68);
				first.setParentEntity(second);
				second.setParentEntity(first);
				final EvitaInvalidUsageException failure = assertThrows(
					EvitaInvalidUsageException.class, () -> first.upsertDeeplyVia(session)
				);
				assertTrue(failure.getMessage().contains("category[67]"));
				assertTrue(failure.getMessage().contains("category[68]"));
				assertTrue(session.getEntity(CATEGORY, 67).isEmpty());
				assertTrue(session.getEntity(CATEGORY, 68).isEmpty());
			});
		}

		/**
		 * Verifies that two distinct links to one editor do not form a cycle.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Accepts a shared descendant reached through hierarchy and a reference")
		void shouldStoreSharedDescendantWhenUpsertingDeeply(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final CategoryEditor child = session.createNewEntity(CategoryEditor.class, 69);
				final CategoryEditor parent = session.createNewEntity(CategoryEditor.class, 70);
				child.setParentEntity(parent);
				child.setRelated(parent);
				child.upsertDeeplyVia(session);
				assertEquals(70, fetchParentId(session, 69));
				assertEquals(70, session.getEntity(CATEGORY, 69, referenceContent(RELATED)).orElseThrow()
					.getReferences(RELATED).iterator().next().getReferencedPrimaryKey());
			});
		}

		/**
		 * Ensures the editor drops the old fetched parent after reparenting or removing the parent.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Reads the new placement after changing and removing a fetched parent")
		void shouldRefreshPlacementWhenChangingAndRemovingParent(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(CATEGORY, 71).setParent(FIRST_ROOT).upsertVia(session);
				final CategoryEditor child = session.getEntity(
					SealedCategory.class, 71, hierarchyContent(entityFetchAll())
				).orElseThrow().openForWrite();

				child.setParentId(SECOND_ROOT).upsertVia(session);
				assertEquals(SECOND_ROOT, child.getParentId());
				child.removeParent().upsertVia(session);
				assertNull(child.getParentId());
				assertNull(fetchParentId(session, 71));
			});
		}

		/**
		 * Verifies that storing a new placement makes it available to the same editor without a fetch.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Removes a parent set after fetching the child without hierarchy")
		void shouldRemoveParentAfterStoringUnfetchedPlacement(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(CATEGORY, 72).upsertVia(session);
				final CategoryEditor child = session.getEntity(
					SealedCategory.class, 72, attributeContentAll()
				).orElseThrow().openForWrite();

				child.setParentId(FIRST_ROOT).upsertVia(session);
				final Integer parentId = child.getParentId();
				child.removeParent().upsertVia(session);
				assertEquals(FIRST_ROOT, parentId);
				assertNull(fetchParentId(session, 72));
				assertNull(child.getParentId());
			});
		}

		/**
		 * Verifies that a parent without data in the language of the query does not appear after a save, and that a new
		 * parent does.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Keeps the placement under a parent that the query left out")
		void shouldKeepPlacementWhenParentWasLeftOut(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(CATEGORY, 73).setAttribute(NAME, CZECH, "rodic").upsertVia(session);
				session.createNewEntity(CATEGORY, 74).setAttribute(NAME, Locale.ENGLISH, "child").setParent(73)
					.upsertVia(session);
				final CategoryEditor child = session.queryOne(
					query(
						collection(CATEGORY),
						filterBy(and(entityPrimaryKeyInSet(74), entityLocaleEquals(Locale.ENGLISH))),
						require(entityFetch(
							attributeContentAll(), hierarchyContent(entityFetch(attributeContentAll()))
						))
					),
					SealedCategory.class
				).orElseThrow().openForWrite();
				assertNull(child.getParentId());

				for (final String code : List.of("first", "second")) {
					child.setCode(code);
					child.upsertVia(session);
					assertNull(child.getParentId());
					assertFalse(child.removeParentWhenPresent());
				}
				assertNull(child.toInstance().getParentId());
				assertEquals(73, fetchParentId(session, 74));

				child.setParentId(SECOND_ROOT).upsertVia(session);
				assertEquals(SECOND_ROOT, child.getParentId());
				assertTrue(child.removeParentWhenPresent());
			});
		}

		/**
		 * Verifies the same for a parent beyond the limit of the query and for a deleted parent.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Reports no parent after a save when the fetch stopped below it or when it was deleted")
		void shouldReportNoParentWhenFetchedChainEndedBelowIt(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(CATEGORY, 75).setParent(FIRST_ROOT).upsertVia(session);
				session.createNewEntity(CATEGORY, 76).upsertVia(session);
				session.createNewEntity(CATEGORY, 77).setParent(76).upsertVia(session);
				session.deleteEntity(CATEGORY, 76);

				assertNoParentAfterSave(session, 75, hierarchyContent(stopAt(level(3)), entityFetchAll()));
				assertNoParentAfterSave(session, 77, hierarchyContent(entityFetchAll()));
			});
		}

		/**
		 * Stores an unrelated change and checks what the editor reports before and after it.
		 *
		 * @param session the session to write to
		 * @param categoryId the primary key of the category
		 * @param hierarchyContent the requirement that leaves the parent out
		 */
		private static void assertNoParentAfterSave(
			@Nonnull EvitaSessionContract session, int categoryId, @Nonnull HierarchyContent hierarchyContent
		) {
			final CategoryEditor child = session.getEntity(
				SealedCategory.class, categoryId, attributeContentAll(), hierarchyContent
			).orElseThrow().openForWrite();
			assertNull(child.getParentId());
			child.setCode("updated");
			child.upsertVia(session);
			assertNull(child.getParentId());
		}

		/** Verifies a parent identifier alone cannot supply an editor for a stored parent. */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Requires the body of the current parent")
		void shouldRequireParentBodyWhenEditingCurrentParent(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(CATEGORY, 63).setParent(FIRST_ROOT).upsertVia(session);
				final CategoryEditor child = session.getEntity(
					SealedCategory.class, 63, hierarchyContent()
				).orElseThrow().openForWrite();
				assertThrows(ContextMissingException.class, () -> child.withParent(FIRST_ROOT, parent -> {}));
			});
		}
		/** Verifies a parent created through the category can be stored separately. */
		@Test
		@DisplayName("Links a created parent that was stored before the child")
		void shouldLinkParentWhenCreatedParentIsStoredFirst(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("generatedCategory").withHierarchy().withGeneratedPrimaryKey()
					.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable).updateVia(session);
				final GeneratedCategory child = session.createNewEntity(GeneratedCategory.class);
				child.setCode("child");
				final AtomicReference<GeneratedCategory> created = new AtomicReference<>();
				child.withParent(parent -> {
					parent.setCode("parent");
					created.set(parent);
				});
				final int parentId = session.upsertEntityDeeply(created.get()).getFirst()
					.getPrimaryKeyOrThrowException();
				final int childId = session.upsertEntity(child).getPrimaryKeyOrThrowException();
				assertEquals(parentId, session.getEntity("generatedCategory", childId, hierarchyContent()).orElseThrow()
					.getParentEntity().orElseThrow().getPrimaryKey());
				session.upsertEntityDeeply(child);
				assertEquals(1, session.getEntity("generatedCategory", parentId, attributeContentAll()).orElseThrow()
					.version());
			});
		}

		/**
		 * Clearing hierarchy placement discards a generated parent.
		 *
		 * @param evita the database
		 */
		@Test
		@DisplayName("Discards a generated parent when the child becomes a root")
		void shouldDiscardDraftWhenParentIsCleared(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("generatedCategory").withHierarchy().withGeneratedPrimaryKey()
					.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable).updateVia(session);
				final GeneratedCategory child = session.createNewEntity(GeneratedCategory.class);
				child.setCode("child");
				child.withParent(parent -> parent.setCode("discarded"));
				child.setParentId(null);
				final int id = session.upsertEntityDeeply(child).getLast().getPrimaryKeyOrThrowException();
				assertEquals(1, session.getEntityCollectionSize("generatedCategory"));
				assertTrue(session.getEntity("generatedCategory", id, hierarchyContent()).orElseThrow()
					.getParentEntity().isEmpty());
			});
		}

		/**
		 * A parent draft keeps the key captured by its child.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(PARENT_EDITOR_DATA_SET)
		@DisplayName("Keeps the key of a linked parent draft")
		void shouldKeepKeyWhenDraftIsLinkedAsParent(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final CategoryEditor parent = session.createNewEntity(CategoryEditor.class, 251);
				parent.setId(252);
				final CategoryEditor child = session.createNewEntity(CategoryEditor.class, 250);
				child.setParentEntity(parent);
				parent.setId(252);
				final EvitaInvalidUsageException error =
					assertThrows(EvitaInvalidUsageException.class, () -> parent.setId(253));
				assertTrue(error.getMessage().contains(CATEGORY));
				assertTrue(error.getMessage().contains("252"));
				child.upsertDeeplyVia(session);
				assertEquals(252, fetchParentId(session, 250));
			});
		}

	}

	@Test
	@UseDataSet(PARENT_EDITOR_DATA_SET)
	@DisplayName("should turn the category into a root one when null is set")
	void shouldTurnCategoryIntoRootWhenNullIsSet(Evita evita) {
		final List<Consumer<CategoryEditor>> removals = List.of(
			editor -> assertSame(editor, editor.setParentId(null)),
			editor -> editor.setParentIdWithoutResult(null),
			editor -> editor.setParentEntity(null),
			editor -> assertSame(editor, editor.setParentEntityReference(null)),
			editor -> editor.setParentEntityClassifier(null),
			editor -> assertSame(editor, editor.removeParent())
		);
		for (int i = 0; i < removals.size(); i++) {
			final Consumer<CategoryEditor> removal = removals.get(i);
			assertNull(
				editChildOfFirstRoot(evita, 11 + i, (session, editor) -> removal.accept(editor)),
				"The parent was not removed by the removal " + i + "."
			);
		}
	}

	@Test
	@UseDataSet(PARENT_EDITOR_DATA_SET)
	@DisplayName("should move the category under another parent")
	void shouldMoveCategoryUnderAnotherParent(Evita evita) {
		final EntityReference secondRoot = new EntityReference(CATEGORY, SECOND_ROOT);
		final Integer byPrimaryKey = editChildOfFirstRoot(
			evita, 21, (session, editor) -> editor.setParentIdWithoutResult(SECOND_ROOT)
		);
		final Integer byEntity = editChildOfFirstRoot(
			evita, 22,
			(session, editor) -> editor.setParentEntity(
				session.getEntity(Category.class, SECOND_ROOT, entityFetchAllContent()).orElseThrow()
			)
		);
		final Integer byEntityClassifier = editChildOfFirstRoot(
			evita, 23, (session, editor) -> editor.setParentEntityClassifier(secondRoot)
		);

		assertAll(
			() -> assertEquals(SECOND_ROOT, byPrimaryKey),
			() -> assertEquals(SECOND_ROOT, byEntity),
			() -> assertEquals(SECOND_ROOT, byEntityClassifier)
		);
	}

	@Test
	@UseDataSet(PARENT_EDITOR_DATA_SET)
	@DisplayName("should refuse a parent of another entity type and keep the former one")
	void shouldRefuseParentOfAnotherEntityType(Evita evita) {
		final EntityReference brand = new EntityReference("brand", SECOND_ROOT);
		final Integer parent = editChildOfFirstRoot(
			evita, 31,
			(session, editor) -> {
				assertThrows(EntityClassInvalidException.class, () -> editor.setParentEntityClassifier(brand));
				assertThrows(EntityClassInvalidException.class, () -> editor.setParentEntityReference(brand));
			}
		);

		assertEquals(FIRST_ROOT, parent);
	}

	@Test
	@UseDataSet(PARENT_EDITOR_DATA_SET)
	@DisplayName("should create the missing parent set up in the consumer")
	void shouldCreateMissingParent(Evita evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.createNewEntity(CATEGORY, 41).setParent(FIRST_ROOT).upsertVia(session);
				final CategoryEditor editor = openCategory(session, 41);
				editor.withParent(42, parent -> {
					parent.setId(42);
					assertThrows(EvitaInvalidUsageException.class, () -> parent.setId(43));
					parent.setCode("created");
				});
				editor.upsertDeeplyVia(session);

				assertAll(
					() -> assertEquals(42, fetchParentId(session, 41)),
					() -> assertNull(fetchParentId(session, 42)),
					() -> assertEquals(
						"created",
						session.getEntity(CATEGORY, 42, attributeContentAll()).orElseThrow().getAttribute(CODE)
					)
				);
			}
		);
	}

	/**
	 * A keyed draft that the child replaces is no longer scheduled for insertion.
	 *
	 * @param evita the database
	 */
	@Test
	@UseDataSet(PARENT_EDITOR_DATA_SET)
	@DisplayName("Drops a keyed parent draft when the child selects another parent")
	void shouldDiscardKeyedDraftWhenParentChanges(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			final CategoryEditor child = session.createNewEntity(CategoryEditor.class, 301);
			child.withParent(302, parent -> parent.setCode("discarded"));
			child.setParentId(FIRST_ROOT);
			child.upsertDeeplyVia(session);
			assertEquals(FIRST_ROOT, fetchParentId(session, 301));
			assertTrue(session.getEntity(CATEGORY, 302).isEmpty());
		});
	}

	/**
	 * Another child may still use the same parent editor after the first child changes placement.
	 *
	 * @param evita the database
	 */
	@Test
	@UseDataSet(PARENT_EDITOR_DATA_SET)
	@DisplayName("Retains a superseded parent draft used by another child")
	void shouldKeepKeyedDraftWhenAnotherChildUsesIt(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			final CategoryEditor first = session.createNewEntity(CategoryEditor.class, 305);
			final CategoryEditor second = session.createNewEntity(CategoryEditor.class, 306);
			first.withParent(307, second::setParentEntity);
			first.setParentId(FIRST_ROOT);
			first.upsertDeeplyVia(session);
			assertTrue(session.getEntity(CATEGORY, 307).isEmpty());
			second.upsertDeeplyVia(session);
			assertEquals(307, fetchParentId(session, 306));
			assertEquals(FIRST_ROOT, fetchParentId(session, 305));
		});
	}

	/**
	 * A parent draft that starts without a key supersedes the earlier keyed draft.
	 *
	 * @param evita the database
	 */
	@Test
	@UseDataSet(PARENT_EDITOR_DATA_SET)
	@DisplayName("Drops a keyed parent draft when the child creates another parent")
	void shouldDiscardKeyedDraftWhenAnotherParentStartsWithoutKey(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			final CategoryEditor child = session.createNewEntity(CategoryEditor.class, 309);
			child.withParent(310, parent -> parent.setCode("discarded"));
			child.withParent(parent -> {
				parent.setId(311);
				parent.setCode("selected");
			});
			child.upsertDeeplyVia(session);
			assertEquals(311, fetchParentId(session, 309));
			assertTrue(session.getEntity(CATEGORY, 310).isEmpty());
		});
	}

	/**
	 * Uses the lowest integer as an explicit parent key.
	 *
	 * @param evita the database
	 */
	@Test
	@UseDataSet(PARENT_EDITOR_DATA_SET)
	@DisplayName("Stores a keyed parent at the lowest integer key")
	void shouldStoreParentWhenKeyIsLowestInteger(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			final CategoryEditor child = session.createNewEntity(CategoryEditor.class, 303);
			child.withParent(Integer.MIN_VALUE, parent -> parent.setCode("parent"));
			child.upsertDeeplyVia(session);
			assertEquals(Integer.MIN_VALUE, fetchParentId(session, 303));
			assertEquals("parent", session.getEntity(CATEGORY, Integer.MIN_VALUE, attributeContentAll())
				.orElseThrow().getAttribute(CODE));
		});
	}

	@Test
	@UseDataSet(PARENT_EDITOR_DATA_SET)
	@DisplayName("should refuse to return the removed parent when its body was not fetched")
	void shouldRefuseToReturnRemovedParentWhenItsBodyWasNotFetched(Evita evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.createNewEntity(CATEGORY, 51).setParent(FIRST_ROOT).upsertVia(session);
				final CategoryEditor editor = session.getEntity(SealedCategory.class, 51, hierarchyContent())
					.orElseThrow()
					.openForWrite();
				assertThrows(ContextMissingException.class, editor::removeParentAndReturnIt);
			}
		);
	}

	/**
	 * Stores a category under the first root, edits it and returns its stored parent.
	 *
	 * @param evita      the evitaDB instance
	 * @param categoryId the primary key of the category
	 * @param edit       the modification made through the editor
	 * @return the primary key of the stored parent, or null when the category is a root one
	 */
	@Nullable
	private static Integer editChildOfFirstRoot(
		@Nonnull Evita evita,
		int categoryId,
		@Nonnull BiConsumer<EvitaSessionContract, CategoryEditor> edit
	) {
		return evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.createNewEntity(CATEGORY, categoryId).setParent(FIRST_ROOT).upsertVia(session);
				final CategoryEditor editor = openCategory(session, categoryId);
				edit.accept(session, editor);
				editor.upsertVia(session);
				return fetchParentId(session, categoryId);
			}
		);
	}

	/**
	 * Opens the stored category for write.
	 *
	 * @param session    the session to read from
	 * @param categoryId the primary key of the category
	 * @return the editor of the category
	 */
	@Nonnull
	private static CategoryEditor openCategory(@Nonnull EvitaSessionContract session, int categoryId) {
		return session.getEntity(SealedCategory.class, categoryId, entityFetchAllContent())
			.orElseThrow()
			.openForWrite();
	}

	/**
	 * Reads the stored parent without any proxy.
	 *
	 * @param session    the session to read from
	 * @param categoryId the primary key of the category
	 * @return the primary key of the stored parent, or null when the category is a root one
	 */
	@Nullable
	private static Integer fetchParentId(@Nonnull EvitaSessionContract session, int categoryId) {
		return session.getEntity(CATEGORY, categoryId, hierarchyContent())
			.orElseThrow()
			.getParentEntity()
			.map(EntityClassifier::getPrimaryKey)
			.orElse(null);
	}

	/**
	 * Read contract of the category.
	 */
	@EntityRef(CATEGORY)
	public interface Category extends EntityClassifier {

		/**
		 * Returns the primary key of the parent.
		 *
		 * @return the primary key of the parent, or null for a root category
		 */
		@ParentEntity
		@Nullable
		Integer getParentId();

		/**
		 * Returns the code of the category.
		 *
		 * @return the code, or null when it is not set
		 */
		@AttributeRef(CODE)
		@Nullable
		String getCode();
	}

	/**
	 * Stored category that can be opened for write.
	 */
	public interface SealedCategory extends Category, SealedInstance<Category, CategoryEditor> {
	}

	/**
	 * Write contract of the category.
	 */
	public interface CategoryEditor extends Category, InstanceEditor<Category> {
		/**
		 * Assigns the category draft's key before it is linked.
		 *
		 * @param id the key to store
		 */
		@PrimaryKeyRef
		void setId(int id);


		/**
		 * Sets the code of the category.
		 *
		 * @param code the new code
		 */
		void setCode(@Nullable String code);

		/**
		 * Sets the parent by its primary key, null removes the parent.
		 *
		 * @param parentId the primary key of the parent
		 * @return the editor itself
		 */
		@Nonnull
		CategoryEditor setParentId(@Nullable Integer parentId);

		/**
		 * Sets the parent by its primary key and returns nothing.
		 *
		 * @param parentId the primary key of the parent
		 */
		@ParentEntity
		void setParentIdWithoutResult(@Nullable Integer parentId);

		/**
		 * Sets the parent by its custom contract, null removes the parent.
		 *
		 * @param parentEntity the parent
		 */
		@ParentEntity
		void setParentEntity(@Nullable Category parentEntity);

		/**
		 * Links another category through a regular reference.
		 *
		 * @param category the target editor
		 */
		@ReferenceRef(RELATED)
		void setRelated(@Nonnull Category category);

		/**
		 * Sets the parent by an entity reference, null removes the parent.
		 *
		 * @param parentEntityReference the entity reference to the parent
		 * @return the editor itself
		 */
		@ParentEntity
		@Nonnull
		CategoryEditor setParentEntityReference(@Nullable EntityReferenceContract parentEntityReference);

		/**
		 * Sets the parent by an entity classifier, null removes the parent.
		 *
		 * @param parentEntityClassifier the classifier of the parent
		 */
		@ParentEntity
		void setParentEntityClassifier(@Nullable EntityClassifier parentEntityClassifier);

		/**
		 * Sets the parent by its primary key and sets up its data.
		 *
		 * @param parentPrimaryKey the primary key of the parent
		 * @param setupLogic sets up the parent
		 */
		@ParentEntity
		void withParent(int parentPrimaryKey, @Nonnull Consumer<CategoryEditor> setupLogic);

		/**
		 * Creates a parent whose key is set in the initializer.
		 *
		 * @param setupLogic sets the key and data of the parent
		 */
		@ParentEntity
		void withParent(@Nonnull Consumer<CategoryEditor> setupLogic);

		/**
		 * Removes the parent and returns the editor itself.
		 *
		 * @return the editor itself
		 */
		@ParentEntity
		@RemoveWhenExists
		@Nonnull
		CategoryEditor removeParent();

		/**
		 * Removes the parent when the editor knows one.
		 *
		 * @return true when a parent was removed
		 */
		@ParentEntity
		@RemoveWhenExists
		boolean removeParentWhenPresent();

		/**
		 * Removes the parent and returns it.
		 *
		 * @return the removed value, or null when there was none
		 */
		@ParentEntity
		@RemoveWhenExists
		@Nullable
		Category removeParentAndReturnIt();
	}
	/** Generated-key category contract that can create its own parent. */
	@EntityRef("generatedCategory")
	public interface GeneratedCategory extends Serializable {

		/**
		 * Changes the category code.
		 *
		 * @param code the new code
		 */
		@AttributeRef(CODE)
		void setCode(@Nonnull String code);

		/**
		 * Creates a new parent and passes it to the caller.
		 *
		 * @param setup prepares the new parent
		 */
		@ParentEntity
		void withParent(@Nonnull Consumer<GeneratedCategory> setup);

		/**
		 * Sets the parent key, or clears it to make this category a root.
		 *
		 * @param parentId the parent key, or null
		 */
		@ParentEntity
		void setParentId(@Nullable Integer parentId);
	}

}
