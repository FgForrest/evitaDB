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
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedInstance;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.CreateWhenMissing;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.annotation.ReferencedEntity;
import io.evitadb.api.requestResponse.data.annotation.ReferencedEntityGroup;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PROXY;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies what is stored when the content of a reference - its group and its attributes - is written through
 * a custom editor contract of the reference. The same operation offered in several shapes (void, returning the editor
 * itself, returning the removed value) must leave the same reference behind.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Reference editor proxy writing group and attributes")
@ExtendWith(EvitaParameterResolver.class)
@Tag(CONTRACT)
@Tag(PROXY)
@Tag(REFERENCE)
@Tag(ATTRIBUTE)
class ReferenceContentEditorProxyingFunctionalTest {
	private static final String REFERENCE_CONTENT_EDITOR_DATA_SET = "referenceContentEditorDataSet";
	private static final String PRODUCT = "product";
	private static final String PARAMETER = "parameter";
	private static final String PARAMETER_GROUP = "parameterGroup";
	private static final String PARAMETERS = "parameters";
	private static final String CODE = "code";
	private static final String PRIORITY = "priority";
	private static final String NAME = "name";
	private static final String MARKETS = "markets";
	private static final String LOCALIZED_MARKETS = "localizedMarkets";

	/**
	 * Defines the schemas and stores the entities the products refer to. Every test creates its own product.
	 *
	 * @param evita the evitaDB instance
	 */
	@DataSet(value = REFERENCE_CONTENT_EDITOR_DATA_SET, destroyAfterClass = true, readOnly = false)
	void setUp(Evita evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				for (String entityType : List.of(PARAMETER, PARAMETER_GROUP)) {
					session.defineEntitySchema(entityType)
						.withoutGeneratedPrimaryKey()
						.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable)
						.updateVia(session);
					for (int i = 1; i <= 2; i++) {
						session.createNewEntity(entityType, i)
							.setAttribute(CODE, entityType + "-" + i)
							.upsertVia(session);
					}
				}
				session.defineEntitySchema(PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withLocale(Locale.ENGLISH, Locale.GERMAN)
					.withReferenceToEntity(
						PARAMETERS, PARAMETER, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs
							.withGroupTypeRelatedToEntity(PARAMETER_GROUP)
							.withAttribute(PRIORITY, Long.class, AttributeSchemaEditor::nullable)
							.withAttribute(NAME, String.class, thatIs -> thatIs.localized().nullable())
							.withAttribute(MARKETS, String[].class, AttributeSchemaEditor::nullable)
							.withAttribute(LOCALIZED_MARKETS, String[].class, thatIs -> thatIs.localized().nullable())
					)
					.updateVia(session);
			}
		);
	}

	@Nested
	@DisplayName("Reference group")
	class GroupTest {

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should remove the group when a null primary key is set")
		void shouldRemoveGroupWhenNullPrimaryKeyIsSet(Evita evita) {
			assertGroupRemoved(evita, 1, parameter -> parameter.setParameterGroup(null));
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should remove the group when a null entity reference is set")
		void shouldRemoveGroupWhenNullEntityReferenceIsSet(Evita evita) {
			assertGroupRemoved(evita, 3, parameter -> parameter.setParameterGroupEntityClassifier(null));
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should remove the group when a null entity is set")
		void shouldRemoveGroupWhenNullEntityIsSet(Evita evita) {
			assertGroupRemoved(evita, 5, parameter -> parameter.setParameterGroupEntity(null));
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should remove the group when the removal method is called")
		void shouldRemoveGroupWhenRemovalMethodIsCalled(Evita evita) {
			assertGroupRemoved(evita, 7, ProductParameterEditor::removeParameterGroup);
			assertGroupRemoved(
				evita, 9, parameter -> assertSame(parameter, parameter.removeParameterGroupAndReturnItself())
			);
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should tell what the removal method removed")
		void shouldTellWhatRemovalMethodRemoved(Evita evita) {
			final List<Object> primaryKeys = new ArrayList<>(2);
			assertGroupRemoved(
				evita, 71, parameter -> primaryKeys.add(parameter.removeParameterGroupAndReturnItsPrimaryKey())
			);
			final List<Object> longPrimaryKeys = new ArrayList<>(2);
			assertGroupRemoved(
				evita, 73, parameter -> longPrimaryKeys.add(parameter.removeParameterGroupAndReturnItsLongPrimaryKey())
			);
			final List<Object> removed = new ArrayList<>(2);
			assertGroupRemoved(
				evita, 75, parameter -> removed.add(parameter.removeParameterGroupAndTellWhetherItExisted())
			);
			final List<Object> removedPrimitive = new ArrayList<>(2);
			assertGroupRemoved(
				evita, 77,
				parameter -> removedPrimitive.add(parameter.removeParameterGroupAndTellWhetherItExistedAsPrimitive())
			);

			// the first call removes the group, the second one finds a reference without any
			assertEquals(Arrays.asList(1, null), primaryKeys);
			assertEquals(Arrays.asList(1L, null), longPrimaryKeys);
			assertEquals(List.of(true, false), removed);
			assertEquals(List.of(true, false), removedPrimitive);
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should replace the group by another one")
		void shouldReplaceGroup(Evita evita) {
			final ReferenceContract byPrimaryKey = editReference(
				evita, 11, (session, parameter) -> parameter.setParameterGroup(2)
			);
			final ReferenceContract byEntityReference = editReference(
				evita, 12,
				(session, parameter) ->
					parameter.setParameterGroupEntityClassifier(new EntityReference(PARAMETER_GROUP, 2))
			);
			final ReferenceContract byEntity = editReference(
				evita, 13,
				(session, parameter) -> parameter.setParameterGroupEntity(
					session.getEntity(ParameterGroup.class, 2, entityFetchAllContent()).orElseThrow()
				)
			);

			assertAll(
				() -> assertEquals(2, byPrimaryKey.getGroup().orElseThrow().getPrimaryKey()),
				() -> assertEquals(2, byEntityReference.getGroup().orElseThrow().getPrimaryKey()),
				() -> assertEquals(2, byEntity.getGroup().orElseThrow().getPrimaryKey())
			);
		}

		/**
		 * A group draft keeps the key captured by the reference.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("Keeps the key of a linked group draft")
		void shouldKeepKeyWhenDraftIsLinkedAsGroup(@Nonnull Evita evita) {
			final ReferenceContract reference = editReference(evita, 250, (session, parameter) -> {
				final ParameterGroupEditor group = session.createNewEntity(ParameterGroupEditor.class, 51);
				group.setId(52);
				parameter.setParameterGroupEntity(group);
				group.setId(52);
				final EvitaInvalidUsageException error =
					assertThrows(EvitaInvalidUsageException.class, () -> group.setId(53));
				assertTrue(error.getMessage().contains(PARAMETER_GROUP));
				assertTrue(error.getMessage().contains("52"));
				session.upsertEntity(group);
			});
			assertEquals(52, reference.getGroup().orElseThrow().getPrimaryKey());
		}

		/**
		 * Verifies that the removal drops the group and nothing else, and that it does nothing to a reference that
		 * has no group.
		 *
		 * @param evita     the evitaDB instance
		 * @param productId the primary key of the first of the two products the method creates
		 * @param removal   the removal made through the editor of the reference
		 */
		private void assertGroupRemoved(
			@Nonnull Evita evita,
			int productId,
			@Nonnull Consumer<ProductParameterEditor> removal
		) {
			final ReferenceContract withGroup = editReference(
				evita, productId, (session, parameter) -> removal.accept(parameter)
			);
			assertTrue(withGroup.getGroup().isEmpty());
			assertEquals(10L, withGroup.<Long>getAttribute(PRIORITY));

			final ReferenceContract withoutGroup = evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.createNewEntity(PRODUCT, productId + 1).setReference(PARAMETERS, 1).upsertVia(session);
					final ProductEditor editor = openProduct(session, productId + 1);
					editor.updateParameter(
						1,
						parameter -> {
							removal.accept(parameter);
							parameter.setPriority(14L);
						}
					);
					editor.upsertVia(session);
					return fetchReference(session, productId + 1);
				}
			);
			assertTrue(withoutGroup.getGroup().isEmpty());
			assertEquals(14L, withoutGroup.<Long>getAttribute(PRIORITY));
		}
		/** Verifies deep writes include the group link assigned by the group insert. */
		@Test
		@DisplayName("Links a created group during the owner's deep upsert")
		void shouldLinkCreatedGroupWhenOwnerIsUpsertedDeeply(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = createProductForGroup(session);
				product.updateParameter(1, parameter -> parameter.getOrCreateGroup().setCode("deeply stored"));
				final List<EntityReferenceContract> stored = product.upsertDeeplyVia(session);
				assertEquals(List.of(PARAMETER_GROUP, PRODUCT), stored.stream().map(it -> it.getType()).toList());
				assertEquals(stored.getFirst().getPrimaryKey(), fetchReference(session, 1).getGroup()
					.orElseThrow().getPrimaryKey());
				assertEquals(1, session.getEntityCollectionSize(PARAMETER_GROUP));
			});
		}

		/** Verifies upserting the group separately links it to the owner draft. */
		@Test
		@DisplayName("Links a group stored before the owner and keeps a single stored group")
		void shouldLinkGroupWhenCreatedGroupIsStoredFirst(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = createProductForGroup(session);
				product.updateParameter(1, parameter -> {
					final ParameterGroupEditor group = parameter.getOrCreateGroup();
					group.setCode("separately stored");
					session.upsertEntity(group);
				});
				product.upsertVia(session);
				final int key = fetchReference(session, 1).getGroup().orElseThrow().getPrimaryKey();
				product.upsertDeeplyVia(session);
				assertEquals(1, session.getEntityCollectionSize(PARAMETER_GROUP));
				assertEquals(1, session.getEntity(PARAMETER_GROUP, key, attributeContentAll()).orElseThrow().version());
			});
		}

		/** Verifies that two links create independent groups and retain their assigned proxies. */
		@Test
		@DisplayName("Creates separate groups for two links on the same reference")
		void shouldCreateSeparateGroupsWhenTwoLinksNeedGroups(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				createProductForGroup(session);
				session.createNewEntity(PARAMETER, 2).upsertVia(session);
				session.createNewEntity(PRODUCT, 2).setReference(PARAMETERS, 1)
					.setReference(PARAMETERS, 2).upsertVia(session);
				final ProductEditor product = openProduct(session, 2);
				final List<ParameterGroupEditor> groups = new ArrayList<>(2);
				for (int target : List.of(1, 2)) {
					product.updateParameter(target, link -> {
						final ParameterGroupEditor group = link.getOrCreateGroup();
						group.setCode("group " + target);
						groups.add(group);
					});
				}
				assertNotSame(groups.get(0), groups.get(1));
				product.upsertDeeplyVia(session);
				final List<ReferenceContract> links = session.getEntity(PRODUCT, 2, referenceContentAll())
					.orElseThrow().getReferences(PARAMETERS).stream().toList();
				assertEquals(2, session.getEntityCollectionSize(PARAMETER_GROUP));
				for (int target : List.of(1, 2)) {
					final int groupId = groups.get(target - 1).getId();
					assertEquals(groupId, links.get(target - 1).getGroup().orElseThrow().getPrimaryKey());
					assertEquals("group " + target, session.getEntity(PARAMETER_GROUP, groupId, attributeContentAll())
						.orElseThrow().getAttribute(CODE, String.class));
					product.updateParameter(target,
						link -> assertSame(groups.get(target - 1), link.getOrCreateGroup()));
				}
			});
		}

		/** Verifies that removing a link discards its pending group. */
		@Test
		@DisplayName("Discards a pending group when its link is removed")
		void shouldDiscardGroupDraftWhenItsLinkIsRemoved(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = createProductForGroup(session);
				product.updateParameter(1, parameter -> parameter.getOrCreateGroup().setCode("discarded"));
				product.removeParameter(1);
				product.upsertDeeplyVia(session);
				assertEquals(0, session.getEntityCollectionSize(PARAMETER_GROUP));
				assertTrue(session.getEntity(PRODUCT, 1, referenceContentAll()).orElseThrow()
					.getReferences(PARAMETERS).isEmpty());
			});
		}

		/**
		 * Discards a pending group when the caller clears its membership.
		 *
		 * @param evita the database
		 */
		@Test
		@DisplayName("Clears a pending group without storing it")
		void shouldDiscardGroupDraftWhenMembershipIsCleared(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = createProductForGroup(session);
				product.updateParameter(1, link -> {
					link.getOrCreateGroup().setCode("discarded");
					link.removeParameterGroup();
				});
				product.upsertDeeplyVia(session);
				assertEquals(0, session.getEntityCollectionSize(PARAMETER_GROUP));
				assertTrue(fetchReference(session, 1).getGroup().isEmpty());
			});
		}

		/**
		 * Prepares a new product editor with a reference that can receive a generated group.
		 *
		 * @param session the active write session
		 * @return the product editor with the parameter already linked
		 */
		@Nonnull
		private ProductEditor createProductForGroup(@Nonnull EvitaSessionContract session) {
			session.defineEntitySchema(PARAMETER).withoutGeneratedPrimaryKey().updateVia(session);
			session.createNewEntity(PARAMETER, 1).upsertVia(session);
			session.defineEntitySchema(PARAMETER_GROUP).withGeneratedPrimaryKey()
				.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable).updateVia(session);
			session.defineEntitySchema(PRODUCT).withoutGeneratedPrimaryKey()
				.withReferenceToEntity(PARAMETERS, PARAMETER, Cardinality.ZERO_OR_MORE,
					ref -> ref.withGroupTypeRelatedToEntity(PARAMETER_GROUP))
				.updateVia(session);
			session.createNewEntity(PRODUCT, 1).setReference(PARAMETERS, 1).upsertVia(session);
			return openProduct(session, 1);
		}

	}

	@Nested
	@DisplayName("Referenced entity")
	class ReferencedEntityTest {

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should store changes of the referenced entity along with the product")
		void shouldStoreChangesOfReferencedEntityAlongWithProduct(Evita evita) {
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					storeProduct(session, 21);
					final ProductEditor editor = openProduct(session, 21);
					editor.updateParameter(
						1,
						parameter -> {
							parameter.getParameterForUpdate().setCode("updated");
							parameter.setPriority(11L);
						}
					);
					editor.upsertDeeplyVia(session);

					assertAll(
						() -> assertEquals(
							"updated",
							session.getEntity(PARAMETER, 1, attributeContentAll()).orElseThrow().getAttribute(CODE)
						),
						() -> assertEquals(11L, fetchReference(session, 21).<Long>getAttribute(PRIORITY))
					);
				}
			);
		}
	}

	@Nested
	@DisplayName("Reference attributes")
	class AttributesTest {

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should store a collection as the array the schema declares")
		void shouldStoreCollectionAsDeclaredArray(Evita evita) {
			final ReferenceContract reference = editReference(
				evita, 31,
				(session, parameter) -> {
					parameter.setMarketsWithoutResult(new LinkedHashSet<>(List.of("cz", "sk")));
					assertSame(parameter, parameter.setLocalizedMarkets(List.of("uk", "us"), Locale.ENGLISH));
					parameter.setLocalizedMarketsWithoutResult(List.of("de", "at"), Locale.GERMAN);
				}
			);
			final ReferenceContract secondReference = editReference(
				evita, 32, (session, parameter) -> assertSame(parameter, parameter.setMarkets(List.of("cz", "sk")))
			);

			assertAll(
				() -> assertArrayEquals(new String[]{"cz", "sk"}, reference.getAttributeArray(MARKETS)),
				() -> assertArrayEquals(new String[]{"cz", "sk"}, secondReference.getAttributeArray(MARKETS)),
				() -> assertArrayEquals(
					new String[]{"uk", "us"}, reference.getAttributeArray(LOCALIZED_MARKETS, Locale.ENGLISH)
				),
				() -> assertArrayEquals(
					new String[]{"de", "at"}, reference.getAttributeArray(LOCALIZED_MARKETS, Locale.GERMAN)
				)
			);
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should remove the attribute when null or an empty collection is set")
		void shouldRemoveAttributeWhenNullOrEmptyCollectionIsSet(Evita evita) {
			final ReferenceContract setToNull = editReference(
				evita, 41,
				(session, parameter) -> {
					parameter.setPriority(null);
					parameter.setMarkets(null);
					parameter.setLocalizedMarkets(null, Locale.ENGLISH);
				}
			);
			final ReferenceContract setToEmptyCollection = editReference(
				evita, 42,
				(session, parameter) -> {
					parameter.setMarkets(List.of());
					parameter.setLocalizedMarkets(List.of(), Locale.ENGLISH);
				}
			);

			assertAll(
				() -> assertNull(setToNull.getAttribute(PRIORITY)),
				() -> assertNull(setToNull.getAttributeArray(MARKETS)),
				() -> assertOnlyGermanMarketsLeft(setToNull),
				() -> assertNull(setToEmptyCollection.getAttributeArray(MARKETS)),
				() -> assertOnlyGermanMarketsLeft(setToEmptyCollection)
			);
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should return the removed value, or null when there is nothing to remove")
		void shouldReturnRemovedValueOrNull(Evita evita) {
			final ReferenceContract reference = editReference(
				evita, 51,
				(session, parameter) -> {
					assertEquals(10L, parameter.removePriorityAndReturnIt());
					assertNull(parameter.removePriorityAndReturnIt());
					assertEquals("English", parameter.removeNameAndReturnIt(Locale.ENGLISH));
					assertNull(parameter.removeNameAndReturnIt(Locale.ENGLISH));
				}
			);

			assertAll(
				() -> assertNull(reference.getAttribute(PRIORITY)),
				() -> assertNull(reference.getAttribute(NAME, Locale.ENGLISH)),
				() -> assertEquals("Deutsch", reference.getAttribute(NAME, Locale.GERMAN))
			);
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should return the removed collection, or null when there is nothing to remove")
		void shouldReturnRemovedCollectionOrNull(Evita evita) {
			final ReferenceContract reference = editReference(
				evita, 52,
				(session, parameter) -> {
					assertEquals(List.of("original"), parameter.removeMarketsAndReturnThem());
					assertNull(parameter.removeMarketsAndReturnThem());
					assertEquals(List.of("uk"), parameter.removeLocalizedMarketsAndReturnThem(Locale.ENGLISH));
					assertNull(parameter.removeLocalizedMarketsAndReturnThem(Locale.ENGLISH));
				}
			);

			assertAll(
				() -> assertNull(reference.getAttributeArray(MARKETS)),
				() -> assertOnlyGermanMarketsLeft(reference)
			);
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should remove the attribute when the method returns nothing or the editor itself")
		void shouldRemoveAttributeWhenMethodReturnsNothingOrItself(Evita evita) {
			final ReferenceContract returningNothing = editReference(
				evita, 61,
				(session, parameter) -> {
					parameter.removePriority();
					parameter.removeName(Locale.ENGLISH);
				}
			);
			final ReferenceContract returningItself = editReference(
				evita, 62,
				(session, parameter) -> {
					assertSame(parameter, parameter.removePriorityAndReturnItself());
					assertSame(parameter, parameter.removeNameAndReturnItself(Locale.ENGLISH));
				}
			);

			for (ReferenceContract reference : List.of(returningNothing, returningItself)) {
				assertAll(
					() -> assertNull(reference.getAttribute(PRIORITY)),
					() -> assertNull(reference.getAttribute(NAME, Locale.ENGLISH)),
					() -> assertEquals("Deutsch", reference.getAttribute(NAME, Locale.GERMAN))
				);
			}
		}

		/**
		 * Verifies that only the English markets are gone.
		 *
		 * @param reference the stored reference
		 */
		private void assertOnlyGermanMarketsLeft(@Nonnull ReferenceContract reference) {
			assertNull(reference.getAttributeArray(LOCALIZED_MARKETS, Locale.ENGLISH));
			assertArrayEquals(new String[]{"de"}, reference.getAttributeArray(LOCALIZED_MARKETS, Locale.GERMAN));
		}
		/** Verifies removal of array attributes can return a set. */
		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("Returns removed localized and nonlocalized attribute values as sets")
		void shouldReturnSetsWhenRemovingArrayAttributes(Evita evita) {
			final ReferenceContract stored = editReference(
				evita, 401, (session, editor) -> {
					assertAll(
						() -> assertEquals(Set.of("original"), editor.removeMarketsAsSet()),
						() -> assertEquals(Set.of("uk"), editor.removeLocalizedMarketsAsSet(Locale.ENGLISH))
					);
				}
			);
			assertNull(stored.getAttributeArray(MARKETS));
			assertNull(stored.getAttributeArray(LOCALIZED_MARKETS, Locale.ENGLISH));
		}

	}

	@Nested
	@DisplayName("Standalone reference editor")
	class StandaloneEditorTest {

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should open the reference with the passed mutations and leave the sealed reference alone")
		void shouldOpenReferenceWithPassedMutations(Evita evita) {
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					for (int productId : new int[]{71, 72}) {
						storeProduct(session, productId);
						final ProductParameter sealedParameter = fetchProduct(session, productId).getParameter(1);
						final LocalMutation<?, ?> mutation = new ReferenceAttributeMutation(
							fetchReference(session, productId).getReferenceKey(),
							new UpsertAttributeMutation(PRIORITY, 12L)
						);

						final ProductParameterEditor editor = productId == 71 ?
							sealedParameter.withMutations(mutation) :
							sealedParameter.withMutations(List.of(mutation));
						assertEquals(12L, editor.getPriority());
						assertEquals(10L, sealedParameter.getPriority());

						editor.setParameterGroup(2);
						editor.upsertVia(session);

						final ReferenceContract reference = fetchReference(session, productId);
						assertEquals(12L, reference.<Long>getAttribute(PRIORITY));
						assertEquals(2, reference.getGroup().orElseThrow().getPrimaryKey());
					}
				}
			);
		}

		@Test
		@UseDataSet(REFERENCE_CONTENT_EDITOR_DATA_SET)
		@DisplayName("should describe the change by a mutation and by a new instance")
		void shouldDescribeChangeByMutationAndInstance(Evita evita) {
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					storeProduct(session, 81);
					final ProductParameterEditor editor = fetchProduct(session, 81).getParameter(1).openForWrite();
					assertTrue(editor.toMutation().isEmpty());

					editor.setPriority(13L);
					assertEquals(13L, editor.toInstance().getPriority());
					assertEquals(10L, fetchReference(session, 81).<Long>getAttribute(PRIORITY));

					session.upsertEntity(editor.toMutation().orElseThrow());
					assertEquals(13L, fetchReference(session, 81).<Long>getAttribute(PRIORITY));
				}
			);
		}
	}

	/**
	 * Stores a product, edits its reference to the parameter 1 and returns the stored reference.
	 *
	 * @param evita     the evitaDB instance
	 * @param productId the primary key of the product
	 * @param edit      the modification made through the editor of the reference
	 * @return the reference as stored in the database
	 */
	@Nonnull
	private static ReferenceContract editReference(
		@Nonnull Evita evita,
		int productId,
		@Nonnull BiConsumer<EvitaSessionContract, ProductParameterEditor> edit
	) {
		return evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				storeProduct(session, productId);
				final ProductEditor editor = openProduct(session, productId);
				editor.updateParameter(1, parameter -> edit.accept(session, parameter));
				editor.upsertVia(session);
				return fetchReference(session, productId);
			}
		);
	}

	/**
	 * Stores a product whose reference to the parameter 1 has a group and a value in every attribute.
	 *
	 * @param session   the session to write to
	 * @param productId the primary key of the product
	 */
	private static void storeProduct(@Nonnull EvitaSessionContract session, int productId) {
		session.createNewEntity(PRODUCT, productId)
			.setReference(
				PARAMETERS, 1,
				whichIs -> whichIs
					.setGroup(1)
					.setAttribute(PRIORITY, 10L)
					.setAttribute(NAME, Locale.ENGLISH, "English")
					.setAttribute(NAME, Locale.GERMAN, "Deutsch")
					.setAttribute(MARKETS, new String[]{"original"})
					.setAttribute(LOCALIZED_MARKETS, Locale.ENGLISH, new String[]{"uk"})
					.setAttribute(LOCALIZED_MARKETS, Locale.GERMAN, new String[]{"de"})
			)
			.upsertVia(session);
	}

	/**
	 * Fetches the stored product with the bodies of the referenced parameters and their groups.
	 *
	 * @param session   the session to read from
	 * @param productId the primary key of the product
	 * @return the stored product
	 */
	@Nonnull
	private static SealedProduct fetchProduct(@Nonnull EvitaSessionContract session, int productId) {
		return session.getEntity(
			SealedProduct.class, productId,
			referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()), dataInLocalesAll()
		).orElseThrow();
	}

	/**
	 * Opens the stored product for write.
	 *
	 * @param session   the session to read from
	 * @param productId the primary key of the product
	 * @return the editor of the product
	 */
	@Nonnull
	private static ProductEditor openProduct(@Nonnull EvitaSessionContract session, int productId) {
		return fetchProduct(session, productId).openForWrite();
	}

	/**
	 * Reads the stored reference to the parameter 1 without any proxy.
	 *
	 * @param session   the session to read from
	 * @param productId the primary key of the product
	 * @return the stored reference
	 */
	@Nonnull
	private static ReferenceContract fetchReference(@Nonnull EvitaSessionContract session, int productId) {
		return session.getEntity(PRODUCT, productId, entityFetchAllContent())
			.orElseThrow()
			.getReference(PARAMETERS, 1)
			.orElseThrow();
	}

	/**
	 * Parameter referenced by the product.
	 */
	@EntityRef(PARAMETER)
	public interface Parameter extends Serializable {

		/**
		 * Returns the code of the parameter.
		 *
		 * @return the code, or null when it is not set
		 */
		@AttributeRef(CODE)
		@Nullable
		String getCode();
	}

	/**
	 * Editor of the parameter.
	 */
	public interface ParameterEditor extends Parameter {

		/**
		 * Sets the code of the parameter.
		 *
		 * @param code the new code
		 */
		void setCode(@Nullable String code);
	}

	/**
	 * Group the references to parameters belong to.
	 */
	@EntityRef(PARAMETER_GROUP)
	public interface ParameterGroup extends Serializable {

		/**
		 * Returns the primary key of the group.
		 *
		 * @return the primary key
		 */
		@PrimaryKeyRef
		int getId();
	}

	/**
	 * Reference from the product to the parameter.
	 */
	public interface ProductParameter
		extends Serializable, SealedInstance<ProductParameter, ProductParameterEditor> {

		/**
		 * Returns the primary key of the referenced parameter.
		 *
		 * @return the primary key of the parameter
		 */
		@ReferencedEntity
		int getParameter();

		/**
		 * Returns the priority of the parameter in the product.
		 *
		 * @return the priority, or null when it is not set
		 */
		@AttributeRef(PRIORITY)
		@Nullable
		Long getPriority();

		/**
		 * Returns the primary key of the group.
		 *
		 * @return the primary key of the group, or null when there is none
		 */
		@ReferencedEntityGroup
		@Nullable
		Integer getParameterGroup();

		/**
		 * Returns the entity reference to the group.
		 *
		 * @return the entity reference to the group, or null when there is none
		 */
		@ReferencedEntityGroup
		@Nullable
		EntityReferenceContract getParameterGroupEntityClassifier();

		/**
		 * Returns the group entity.
		 *
		 * @return the group, or null when there is none
		 */
		@ReferencedEntityGroup
		@Nullable
		ParameterGroup getParameterGroupEntity();
	}

	/**
	 * Editor of the reference from the product to the parameter.
	 */
	public interface ProductParameterEditor extends ProductParameter, InstanceEditor<ProductParameter> {

		/**
		 * Returns the editor of the referenced parameter.
		 *
		 * @return the editor of the parameter
		 */
		@ReferencedEntity
		@Nonnull
		ParameterEditor getParameterForUpdate();

		/**
		 * Sets the group by its primary key, null removes the group.
		 *
		 * @param parameterGroup the primary key of the group
		 */
		void setParameterGroup(@Nullable Integer parameterGroup);

		/**
		 * Sets the group by an entity reference, null removes the group.
		 *
		 * @param entityClassifier the entity reference to the group
		 */
		void setParameterGroupEntityClassifier(@Nullable EntityReferenceContract entityClassifier);

		/**
		 * Sets the group by its custom contract, null removes the group.
		 *
		 * @param groupEntity the group to refer to
		 */
		void setParameterGroupEntity(@Nullable ParameterGroup groupEntity);

		/**
		 * Removes the group.
		 */
		@ReferencedEntityGroup
		@RemoveWhenExists
		void removeParameterGroup();

		/**
		 * Removes the group and returns the editor itself.
		 *
		 * @return the editor itself
		 */
		@ReferencedEntityGroup
		@RemoveWhenExists
		@Nonnull
		ProductParameterEditor removeParameterGroupAndReturnItself();

		/**
		 * Removes the group and returns its primary key.
		 *
		 * @return the primary key of the removed group, null when there was none
		 */
		@ReferencedEntityGroup
		@RemoveWhenExists
		@Nullable
		Integer removeParameterGroupAndReturnItsPrimaryKey();

		/**
		 * Removes the group and returns its primary key as a long number.
		 *
		 * @return the primary key of the removed group, null when there was none
		 */
		@ReferencedEntityGroup
		@RemoveWhenExists
		@Nullable
		Long removeParameterGroupAndReturnItsLongPrimaryKey();

		/**
		 * Removes the group and tells whether there was any.
		 *
		 * @return true when a group was removed
		 */
		@ReferencedEntityGroup
		@RemoveWhenExists
		@Nonnull
		Boolean removeParameterGroupAndTellWhetherItExisted();

		/**
		 * Removes the group and tells whether there was any, as a primitive value.
		 *
		 * @return true when a group was removed
		 */
		@ReferencedEntityGroup
		@RemoveWhenExists
		boolean removeParameterGroupAndTellWhetherItExistedAsPrimitive();

		/**
		 * Sets the priority, null removes it.
		 *
		 * @param priority the new priority
		 */
		void setPriority(@Nullable Long priority);

		/**
		 * Sets the markets, null and an empty collection remove them.
		 *
		 * @param markets the new markets
		 * @return the editor itself
		 */
		@AttributeRef(MARKETS)
		@Nonnull
		ProductParameterEditor setMarkets(@Nullable List<String> markets);

		/**
		 * Sets the markets and returns nothing.
		 *
		 * @param markets the new markets
		 */
		@AttributeRef(MARKETS)
		void setMarketsWithoutResult(@Nullable Set<String> markets);

		/**
		 * Sets the markets in the requested locale, null and an empty collection remove them.
		 *
		 * @param markets the new markets
		 * @param locale the locale of the value
		 * @return the editor itself
		 */
		@AttributeRef(LOCALIZED_MARKETS)
		@Nonnull
		ProductParameterEditor setLocalizedMarkets(@Nullable Collection<String> markets, @Nonnull Locale locale);

		/**
		 * Sets the markets in the requested locale and returns nothing.
		 *
		 * @param markets the new markets
		 * @param locale the locale of the value
		 */
		@AttributeRef(LOCALIZED_MARKETS)
		void setLocalizedMarketsWithoutResult(@Nullable Collection<String> markets, @Nonnull Locale locale);

		/**
		 * Removes the priority.
		 */
		@AttributeRef(PRIORITY)
		@RemoveWhenExists
		void removePriority();

		/**
		 * Removes the priority and returns the editor itself.
		 *
		 * @return the editor itself
		 */
		@AttributeRef(PRIORITY)
		@RemoveWhenExists
		@Nonnull
		ProductParameterEditor removePriorityAndReturnItself();

		/**
		 * Removes the priority and returns its value.
		 *
		 * @return the removed value, or null when there was none
		 */
		@AttributeRef(PRIORITY)
		@RemoveWhenExists
		@Nullable
		Long removePriorityAndReturnIt();

		/**
		 * Removes the name in the requested locale.
		 *
		 * @param locale the locale of the value
		 */
		@AttributeRef(NAME)
		@RemoveWhenExists
		void removeName(@Nonnull Locale locale);

		/**
		 * Removes the name in the requested locale and returns the editor itself.
		 *
		 * @param locale the locale of the value
		 * @return the editor itself
		 */
		@AttributeRef(NAME)
		@RemoveWhenExists
		@Nonnull
		ProductParameterEditor removeNameAndReturnItself(@Nonnull Locale locale);

		/**
		 * Removes the name in the requested locale and returns its value.
		 *
		 * @param locale the locale of the value
		 * @return the removed value, or null when there was none
		 */
		@AttributeRef(NAME)
		@RemoveWhenExists
		@Nullable
		String removeNameAndReturnIt(@Nonnull Locale locale);

		/**
		 * Removes the markets and returns them.
		 *
		 * @return the removed value, or null when there was none
		 */
		@AttributeRef(MARKETS)
		@RemoveWhenExists
		@Nullable
		Collection<String> removeMarketsAndReturnThem();

		/**
		 * Removes the markets in the requested locale and returns them.
		 *
		 * @param locale the locale of the value
		 * @return the removed value, or null when there was none
		 */
		@AttributeRef(LOCALIZED_MARKETS)
		@RemoveWhenExists
		@Nullable
		List<String> removeLocalizedMarketsAndReturnThem(@Nonnull Locale locale);
		/**
		 * Removes the markets attribute.
		 *
		 * @return the removed values, or null if absent
		 */
		@AttributeRef(MARKETS)
		@RemoveWhenExists
		@Nullable
		Set<String> removeMarketsAsSet();

		/**
		 * Removes the localized markets attribute.
		 *
		 * @param locale the locale to remove
		 * @return the removed values, or null if absent
		 */
		@AttributeRef(LOCALIZED_MARKETS)
		@RemoveWhenExists
		@Nullable
		Set<String> removeLocalizedMarketsAsSet(@Nonnull Locale locale);

		/**
		 * Returns the current group editor or creates one.
		 *
		 * @return the group editor
		 */
		@ReferencedEntityGroup
		@CreateWhenMissing
		@Nonnull
		ParameterGroupEditor getOrCreateGroup();

	}

	/**
	 * Read contract of the product.
	 */
	@EntityRef(PRODUCT)
	public interface Product extends EntityClassifier {

		/**
		 * Returns the reference to the parameter of the requested primary key.
		 *
		 * @param parameterId the primary key of the parameter
		 * @return the reference, or null when the product does not have it
		 */
		@ReferenceRef(PARAMETERS)
		@Nullable
		ProductParameter getParameter(int parameterId);
	}

	/**
	 * Stored product that can be opened for write.
	 */
	public interface SealedProduct extends Product, SealedInstance<Product, ProductEditor> {
	}

	/**
	 * Write contract of the product.
	 */
	public interface ProductEditor extends Product, InstanceEditor<Product> {

		/**
		 * Edits the reference to the parameter the product already has.
		 *
		 * @param parameterId the primary key of the parameter
		 * @param parameterEditor edits the reference
		 * @return the editor itself
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		ProductEditor updateParameter(int parameterId, @Nonnull Consumer<ProductParameterEditor> parameterEditor);
		/**
		 * Removes a parameter link.
		 *
		 * @param parameterId the key to remove
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParameter(int parameterId);

	}
	/** Group editor supporting changes before its primary key is assigned. */
	public interface ParameterGroupEditor extends ParameterGroup {
		/**
		 * Assigns the group draft's key before it is linked.
		 *
		 * @param id the key to store
		 */
		@PrimaryKeyRef
		void setId(int id);


		/**
		 * Sets the code of the group.
		 *
		 * @param code the new code
		 */
		@AttributeRef(CODE)
		void setCode(@Nonnull String code);
	}

}
