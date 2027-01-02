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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.exception.AttributeNotFilterableException;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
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
import java.util.List;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents.REFERENCED_ENTITY;
import static io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FILTER;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that an explicit scope in `entityHaving` and `groupHaving` selects target entities independently of the
 * owner's scope: archived brands reference live tags in live tag groups, and a nested `scope(LIVE)` must find them
 * even when the tag or tag group collection holds no archived entity and so has no archived global index.
 *
 * Both fixtures share the schema and rows. The control adds an unrelated archived tag, so the archived global tag
 * index exists; the witness holds only live tags, so it does not. Tag groups are live in both.
 */
@DisplayName("Explicit target scope in entityHaving and groupHaving")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(FILTER)
@Tag(REFERENCE)
public class EntityHavingScopeFunctionalTest {

	private static final String WITH_ARCHIVED_TAG = "entityHavingScopeWithArchivedTag";
	private static final String WITHOUT_ARCHIVED_TAG = "entityHavingScopeWithoutArchivedTag";
	private static final String ENTITY_TAG = "checkTag";
	private static final String ENTITY_TAG_GROUP = "checkTagGroup";
	private static final String ENTITY_BRAND = "checkBrand";
	private static final String REF_TAGS = "tags";
	private static final String ATTRIBUTE_CODE = "code";
	private static final Query ARCHIVED_BRANDS_WITH_LIVE_TAG = query(
		collection(ENTITY_BRAND),
		filterBy(
			scope(ARCHIVED),
			referenceHaving(REF_TAGS, entityHaving(and(scope(LIVE), attributeEquals(ATTRIBUTE_CODE, "t1"))))
		)
	);

	/**
	 * Builds the control fixture with an unrelated archived tag.
	 *
	 * @param evita the instance the fixture is written to
	 */
	@DataSet(value = WITH_ARCHIVED_TAG, destroyAfterClass = true)
	void setUpWithArchivedTag(@Nonnull Evita evita) {
		setUpDataSet(evita, true);
	}

	/**
	 * Builds the witness fixture with only live tags.
	 *
	 * @param evita the instance the fixture is written to
	 */
	@DataSet(value = WITHOUT_ARCHIVED_TAG, destroyAfterClass = true)
	void setUpWithoutArchivedTag(@Nonnull Evita evita) {
		setUpDataSet(evita, false);
	}

	/**
	 * Builds both fixtures from the same schema and rows, optionally adding the unreferenced tag.
	 *
	 * @param evita           the instance the fixture is written to
	 * @param withArchivedTag whether an unreferenced archived tag creates the archived global tag index
	 */
	private static void setUpDataSet(@Nonnull Evita evita, boolean withArchivedTag) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(ENTITY_TAG)
				.withoutGeneratedPrimaryKey()
				.withHierarchyIndexedInScope(LIVE, ARCHIVED)
				.withAttribute(ATTRIBUTE_CODE, String.class, thatIs -> thatIs.filterableInScope(LIVE))
				.updateVia(session);
			session.createNewEntity(ENTITY_TAG, 1).setAttribute(ATTRIBUTE_CODE, "t1").upsertVia(session);
			session.createNewEntity(ENTITY_TAG, 2).setParent(1).setAttribute(ATTRIBUTE_CODE, "t2").upsertVia(session);
			session.defineEntitySchema(ENTITY_TAG_GROUP)
				.withoutGeneratedPrimaryKey()
				.withAttribute(ATTRIBUTE_CODE, String.class, thatIs -> thatIs.filterableInScope(LIVE))
				.updateVia(session);
			// group keys differ from tag keys, so a group misread as a tag matches nothing
			session.createNewEntity(ENTITY_TAG_GROUP, 11).setAttribute(ATTRIBUTE_CODE, "g1").upsertVia(session);
			session.createNewEntity(ENTITY_TAG_GROUP, 12).setAttribute(ATTRIBUTE_CODE, "g2").upsertVia(session);
			session.defineEntitySchema(ENTITY_BRAND)
				.withoutGeneratedPrimaryKey()
				.withReferenceToEntity(
					REF_TAGS, ENTITY_TAG, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs.withGroupTypeRelatedToEntity(ENTITY_TAG_GROUP)
						.indexedForFilteringAndPartitioningInScope(LIVE, ARCHIVED)
						.indexedWithComponentsInScope(LIVE, REFERENCED_ENTITY, REFERENCED_GROUP_ENTITY)
						.indexedWithComponentsInScope(ARCHIVED, REFERENCED_ENTITY, REFERENCED_GROUP_ENTITY)
				)
				.updateVia(session);
			upsertBrand(session, 1, 1, 11);
			upsertBrand(session, 2, 2, 12);
			upsertBrand(session, 3, 1, 11);
			upsertBrand(session, 4, 2, 12);
			assertTrue(session.archiveEntity(ENTITY_BRAND, 3));
			assertTrue(session.archiveEntity(ENTITY_BRAND, 4));
			if (withArchivedTag) {
				session.createNewEntity(ENTITY_TAG, 3).setAttribute(ATTRIBUTE_CODE, "unrelated").upsertVia(session);
				assertTrue(session.archiveEntity(ENTITY_TAG, 3));
			}
		});
	}

	/**
	 * Inserts a brand referencing one tag within one tag group.
	 *
	 * @param session the session writing the fixture
	 * @param brandPk the primary key of the brand
	 * @param tagPk   the primary key of the referenced tag
	 * @param groupPk the primary key of the tag group of the reference
	 */
	private static void upsertBrand(@Nonnull EvitaSessionContract session, int brandPk, int tagPk, int groupPk) {
		session.createNewEntity(ENTITY_BRAND, brandPk)
			.setReference(REF_TAGS, tagPk, whichIs -> whichIs.setGroup(groupPk))
			.upsertVia(session);
	}

	/**
	 * Returns the global index of an entity type in the archived scope, the owner's scope of the tested queries.
	 *
	 * @param evita      the instance holding the fixture
	 * @param entityType the referenced or group entity type
	 * @return the archived global index, or NULL when the entity type holds no archived entity
	 */
	@Nullable
	private static EntityIndex archivedGlobalIndex(@Nonnull Evita evita, @Nonnull String entityType) {
		return ((Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG))
			.getCollectionForEntityInternal(entityType)
			.orElseThrow()
			.getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL, ARCHIVED));
	}

	/**
	 * Checks the owners the query matches, in result order.
	 *
	 * @param evita               the instance holding the fixture
	 * @param query               the brand query to run
	 * @param expectedPrimaryKeys the brand primary keys expected in the result, in result order
	 */
	private static void assertMatchingBrands(
		@Nonnull Evita evita,
		@Nonnull Query query,
		@Nonnull List<Integer> expectedPrimaryKeys
	) {
		final EvitaResponse<EntityReference> response = evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(query, EntityReference.class);
		});
		assertEquals(
			expectedPrimaryKeys, response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList()
		);
	}

	/**
	 * Checks that searching tags by a live-only attribute is refused when the target scopes include the archived one.
	 *
	 * @param evita        the instance holding the fixture
	 * @param targetScopes the scopes the nested `scope(...)` of `entityHaving` names
	 */
	private static void assertTagCodeFilterRefused(@Nonnull Evita evita, @Nonnull Scope... targetScopes) {
		final Query query = query(
			collection(ENTITY_BRAND),
			filterBy(
				scope(ARCHIVED),
				referenceHaving(REF_TAGS, entityHaving(and(scope(targetScopes), attributeEquals(ATTRIBUTE_CODE, "t1"))))
			)
		);
		assertThrows(
			AttributeNotFilterableException.class,
			() -> evita.queryCatalog(TEST_CATALOG, session -> {
				session.query(query, EntityReference.class);
			})
		);
	}

	/** Exercises explicit target scopes with and without a global index for archived tags. */
	@DisplayName("Owner filtering by explicit target scopes")
	@Nested
	class ExplicitTargetScopes {

		/** The control has a global tag index in the archived scope. */
		@DisplayName("Returns the brand when the tag collection has an unrelated archived tag")
		@UseDataSet(WITH_ARCHIVED_TAG)
		@Test
		void shouldReturnArchivedBrandWhenArchivedTagIndexExists(@Nonnull Evita evita) {
			final EntityIndex index = archivedGlobalIndex(evita, ENTITY_TAG);
			assertNotNull(index);
			assertArrayEquals(new int[]{3}, index.getAllPrimaryKeys().getArray());
			assertMatchingBrands(evita, ARCHIVED_BRANDS_WITH_LIVE_TAG, List.of(3));
		}

		/** The witness has no global tag index in the archived scope. */
		@DisplayName("Returns the brand when the tag collection has only live tags")
		@UseDataSet(WITHOUT_ARCHIVED_TAG)
		@Test
		void shouldReturnArchivedBrandWhenArchivedTagIndexIsAbsent(@Nonnull Evita evita) {
			assertNull(archivedGlobalIndex(evita, ENTITY_TAG));
			assertMatchingBrands(evita, ARCHIVED_BRANDS_WITH_LIVE_TAG, List.of(3));
		}

		/** A matching live target selects its owners across both scopes. */
		@DisplayName("Returns live and archived brands referencing the matching live tag")
		@UseDataSet(WITHOUT_ARCHIVED_TAG)
		@Test
		void shouldReturnBrandsInBothScopesWhenArchivedTagIndexIsAbsent(@Nonnull Evita evita) {
			assertNull(archivedGlobalIndex(evita, ENTITY_TAG));
			assertMatchingBrands(
				evita,
				query(
					collection(ENTITY_BRAND),
					filterBy(
						scope(LIVE, ARCHIVED),
						referenceHaving(REF_TAGS, entityHaving(and(scope(LIVE), attributeEquals(ATTRIBUTE_CODE, "t1"))))
					)
				),
				List.of(1, 3)
			);
		}

		/** A negation keeps exactly the archived owners that reference no matching live target. */
		@DisplayName("Returns the archived brand not referencing the matching live tag under a negation")
		@UseDataSet(WITHOUT_ARCHIVED_TAG)
		@Test
		void shouldReturnArchivedBrandNotReferencingLiveTagWhenArchivedTagIndexIsAbsent(@Nonnull Evita evita) {
			assertNull(archivedGlobalIndex(evita, ENTITY_TAG));
			assertMatchingBrands(
				evita,
				query(
					collection(ENTITY_BRAND),
					filterBy(
						scope(ARCHIVED),
						not(referenceHaving(
							REF_TAGS, entityHaving(and(scope(LIVE), attributeEquals(ATTRIBUTE_CODE, "t1")))
						))
					)
				),
				List.of(4)
			);
		}

		/** An explicit multi-scope target filter can match through its one populated scope. */
		@DisplayName("Returns the archived brand when only one named target scope has an index")
		@UseDataSet(WITHOUT_ARCHIVED_TAG)
		@Test
		void shouldReturnArchivedBrandWhenOneNamedTargetScopeHasAnIndex(@Nonnull Evita evita) {
			assertNull(archivedGlobalIndex(evita, ENTITY_TAG));
			assertMatchingBrands(
				evita,
				query(
					collection(ENTITY_BRAND),
					filterBy(
						scope(ARCHIVED),
						referenceHaving(
							REF_TAGS,
							entityHaving(and(
								scope(LIVE, ARCHIVED), inScope(LIVE, attributeEquals(ATTRIBUTE_CODE, "t1"))
							))
						)
					)
				),
				List.of(3)
			);
		}

		/** A plan over an existing target index checks the attribute's schema. */
		@DisplayName("Refuses a live-only attribute in a populated archived target scope")
		@UseDataSet(WITH_ARCHIVED_TAG)
		@Test
		void shouldRefuseLiveOnlyAttributeWhenArchivedTagIndexExists(@Nonnull Evita evita) {
			assertNotNull(archivedGlobalIndex(evita, ENTITY_TAG));
			assertTagCodeFilterRefused(evita, ARCHIVED);
		}

		/** A schema check also runs when the explicit target scope has no index. */
		@DisplayName("Refuses a live-only attribute in an empty archived target scope")
		@UseDataSet(WITHOUT_ARCHIVED_TAG)
		@Test
		void shouldRefuseLiveOnlyAttributeWhenArchivedTagIndexIsAbsent(@Nonnull Evita evita) {
			assertNull(archivedGlobalIndex(evita, ENTITY_TAG));
			assertTagCodeFilterRefused(evita, ARCHIVED);
		}

		/** The plan over the populated live scope checks the attribute in the named archived scope too. */
		@DisplayName("Refuses a live-only attribute when only one named target scope has an index")
		@UseDataSet(WITHOUT_ARCHIVED_TAG)
		@Test
		void shouldRefuseLiveOnlyAttributeWhenOnlyOneNamedTargetScopeHasAnIndex(@Nonnull Evita evita) {
			assertNull(archivedGlobalIndex(evita, ENTITY_TAG));
			assertTagCodeFilterRefused(evita, LIVE, ARCHIVED);
		}
	}

	/** Exercises an explicit group scope when the group collection holds only live groups. */
	@DisplayName("Owner filtering by explicit group scopes")
	@Nested
	class ExplicitGroupScopes {

		/** The group collection has no global index in the archived scope. */
		@DisplayName("Returns the brand when the group collection has only live groups")
		@UseDataSet(WITHOUT_ARCHIVED_TAG)
		@Test
		void shouldReturnArchivedBrandWhenArchivedGroupIndexIsAbsent(@Nonnull Evita evita) {
			assertNull(archivedGlobalIndex(evita, ENTITY_TAG_GROUP));
			assertMatchingBrands(
				evita,
				query(
					collection(ENTITY_BRAND),
					filterBy(
						scope(ARCHIVED),
						referenceHaving(REF_TAGS, groupHaving(and(scope(LIVE), attributeEquals(ATTRIBUTE_CODE, "g1"))))
					)
				),
				List.of(3)
			);
		}
	}
}
