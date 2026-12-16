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
import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.SealedInstance;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.ParentEntity;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.core.Evita;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.api.query.QueryConstraints.entityFetchAll;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.api.query.QueryConstraints.hierarchyContent;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.HIERARCHY;
import static io.evitadb.test.TestTags.PROXY;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
	private static final String CATEGORY = "category";
	private static final String CODE = "code";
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
					.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable)
					.updateVia(session);
				session.createNewEntity(CATEGORY, FIRST_ROOT).upsertVia(session);
				session.createNewEntity(CATEGORY, SECOND_ROOT).upsertVia(session);
			}
		);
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
				editor.withParent(42, parent -> parent.setCode("created"));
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
		 * Removes the parent and returns the editor itself.
		 *
		 * @return the editor itself
		 */
		@ParentEntity
		@RemoveWhenExists
		@Nonnull
		CategoryEditor removeParent();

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
	}

}
