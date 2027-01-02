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

import io.evitadb.api.exception.AttributeNotFoundException;
import io.evitadb.api.exception.ReferenceNotFoundException;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.core.exception.ReferenceNotIndexedException;
import io.evitadb.dataType.Scope;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.stream.Stream;

import static io.evitadb.api.functional.reference.EmptyQueryTestSupport.assertSameRefusal;
import static io.evitadb.api.functional.reference.EmptyQueryTestSupport.execute;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.HIERARCHY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the order of refusals from nested index candidates and checks of scopes without a target index.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Selection of indexes for nested hierarchy filters")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(HIERARCHY)
class EmptyQueryNestedHierarchyFunctionalTest {
	private static final String EMPTY = "emptyOwnersWithHierarchyTargets";
	private static final String POPULATED = "populatedOwnersWithHierarchyTargets";
	private static final String WITH_ARCHIVED_ROWS = "ownersWithArchivedHierarchyTargets";

	/** Defines hierarchy and reference schemas without owner rows. */
	@DataSet(value = EMPTY, destroyAfterClass = true)
	void setUpEmpty(@Nonnull Evita evita) {
		setUp(evita, false, false);
	}

	/** Adds a linked live owner and an unlinked live product to the hierarchy and reference fixture. */
	@DataSet(value = POPULATED, destroyAfterClass = true)
	void setUpPopulated(@Nonnull Evita evita) {
		setUp(evita, true, false);
	}

	/** Adds archived rows and links the live owner and product to the archived target. */
	@DataSet(value = WITH_ARCHIVED_ROWS, destroyAfterClass = true)
	void setUpWithArchivedRows(@Nonnull Evita evita) {
		setUp(evita, true, true);
	}

	/**
	 * Supplies candidates whose schema prerequisites fail before the selection reaches the following hierarchy.
	 *
	 * @return the earlier filters and their expected refusal
	 */
	@Nonnull
	static Stream<Arguments> earlierCandidates() {
		final String missingAttribute = "Attribute with name `missing` is not present in schema of `Tree` entity.";
		return Stream.of(
			Arguments.of("Hierarchy parent filter",
				hierarchyWithin("goodTree", attributeEquals("missing", "x")),
				AttributeNotFoundException.class, missingAttribute),
			Arguments.of("Hierarchy node filter",
				hierarchyWithinRoot("goodTree", having(attributeEquals("missing", "x"))),
				AttributeNotFoundException.class, missingAttribute),
			Arguments.of("Reference candidate",
				referenceHaving("missingReference", entityPrimaryKeyInSet(1)),
				ReferenceNotFoundException.class,
				"Reference with name `missingReference` is not present in schema of `Target` entity.")
		);
	}

	/**
	 * A refusal in the first nested candidate takes priority over a later unindexed hierarchy reference.
	 *
	 * @param description label of the earlier candidate
	 * @param earlier earlier candidate that cannot be planned
	 * @param type exact type of its refusal
	 * @param message expected refusal message
	 * @param empty database without owner rows
	 * @param populated database with a matching owner
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("earlierCandidates")
	@DisplayName("Refuses the first invalid nested index candidate")
	void shouldRefuseEarlierNestedCandidate(
		@Nonnull String description,
		@Nonnull FilterConstraint earlier,
		@Nonnull Class<? extends RuntimeException> type,
		@Nonnull String message,
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final Query control = nestedQuery("Owner", entityHaving(hierarchyWithinRoot("goodTree")));
		assertEquals(0, execute(empty, control).getTotalRecordCount());
		assertEquals(1, execute(populated, control).getTotalRecordCount());

		final Query query = nestedQuery("Owner", entityHaving(and(earlier, hierarchyWithinRoot("badTree"))));
		assertEquals(message, assertSameRefusal(empty, populated, query, type, message));
	}

	/**
	 * The left disjunct checks an admitted archived scope without a target index. The right disjunct returns the owner.
	 *
	 * @param populated database with a live owner and no archived target
	 */
	@Test
	@DisplayName("Returns the live owner when a nested disjunct checks an empty archived scope")
	void shouldReturnOwnerWhenNestedDisjunctChecksAnEmptyScope(@Nonnull @UseDataSet(POPULATED) Evita populated) {
		final Query query = nestedQuery("Owner", entityHaving(
			scope(Scope.ARCHIVED), inScope(Scope.ARCHIVED, hierarchyWithinRoot("goodTree"))
		));
		assertEquals(
			List.of(1), execute(populated, query).getRecordData().stream().map(SealedEntity::getPrimaryKey).toList()
		);
	}

	/**
	 * Rejects the hierarchy filter even when the primary-key disjunct can return a live entity. The product has
	 * no target references in the empty fixture, and the owner has a target reference but no archived target rows.
	 *
	 * @param ownerType collection containing the entity selected by the primary-key disjunct
	 * @param withoutArchivedRows database containing only live rows
	 * @param withArchivedRows database with archived targets and references
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"Product", "Owner"})
	@DisplayName("Refuses an unindexed hierarchy in a nested scope with and without rows")
	void shouldRefuseUnindexedHierarchyInScopeWithAndWithoutData(
		@Nonnull String ownerType,
		@Nonnull @UseDataSet(POPULATED) Evita withoutArchivedRows,
		@Nonnull @UseDataSet(WITH_ARCHIVED_ROWS) Evita withArchivedRows
	) {
		final Query control = nestedQuery(ownerType, entityHaving(
			scope(Scope.ARCHIVED), inScope(Scope.ARCHIVED, hierarchyWithinRoot("goodTree"))
		));
		assertEquals(
			List.of(1),
			execute(withoutArchivedRows, control).getRecordData().stream().map(SealedEntity::getPrimaryKey).toList()
		);

		final Query query = nestedQuery(ownerType, entityHaving(
			scope(Scope.ARCHIVED), inScope(Scope.ARCHIVED, hierarchyWithinRoot("badTree"))
		));
		final String message = "Reference with name `badTree` in entity `Target` is not indexed in scope `ARCHIVED` " +
			"and cannot be filtered by. Filtering by without index would be slow.";
		assertEquals(message, assertSameRefusal(
			withoutArchivedRows, withArchivedRows, query, ReferenceNotIndexedException.class, message
		));
	}

	/**
	 * Builds a query whose left disjunct plans the target filter and whose right disjunct selects primary key 1.
	 *
	 * @param ownerType collection containing the referencing entities
	 * @param nested filter of the referenced target
	 * @return the query over the referencing collection
	 */
	@Nonnull
	private static Query nestedQuery(@Nonnull String ownerType, @Nonnull FilterConstraint nested) {
		return query(collection(ownerType), filterBy(
			or(referenceHaving("target", nested), entityPrimaryKeyInSet(1))
		), require(entityFetch()));
	}

	/**
	 * Defines the reference chain to the tree and inserts the shared target rows.
	 *
	 * @param evita database to populate
	 * @param withOwners whether to insert the live owner and product
	 * @param withArchivedRows whether to populate the archived scope
	 */
	private static void setUp(@Nonnull Evita evita, boolean withOwners, boolean withArchivedRows) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema("Tree").withoutGeneratedPrimaryKey()
				.withHierarchyIndexedInScope(Scope.values()).updateVia(session);
			session.upsertEntity(session.createNewEntity("Tree", 1));
			session.defineEntitySchema("Target").withoutGeneratedPrimaryKey()
				.withReferenceToEntity("goodTree", "Tree", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values()))
				.withReferenceToEntity("badTree", "Tree", Cardinality.ZERO_OR_ONE)
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("Target", 1)
				.setReference("goodTree", 1).setReference("badTree", 1));
			session.defineEntitySchema("Owner").withoutGeneratedPrimaryKey()
				.withReferenceToEntity("target", "Target", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning())
				.updateVia(session);
			session.defineEntitySchema("Product").withoutGeneratedPrimaryKey()
				.withReferenceToEntity("target", "Target", Cardinality.ZERO_OR_ONE, ref -> ref.indexedForFiltering())
				.updateVia(session);
			if (withArchivedRows) {
				session.upsertEntity(session.createNewEntity("Tree", 2));
				session.upsertEntity(session.createNewEntity("Target", 2)
					.setReference("goodTree", 2).setReference("badTree", 2));
				assertTrue(session.archiveEntity("Target", 2));
				assertTrue(session.archiveEntity("Tree", 2));
				session.upsertEntity(session.createNewEntity("Owner", 2).setReference("target", 2));
				session.upsertEntity(session.createNewEntity("Product", 2).setReference("target", 2));
				assertTrue(session.archiveEntity("Owner", 2));
				assertTrue(session.archiveEntity("Product", 2));
			}
			if (withOwners) {
				final int targetKey = withArchivedRows ? 2 : 1;
				session.upsertEntity(session.createNewEntity("Owner", 1).setReference("target", targetKey));
				final EntityBuilder product = session.createNewEntity("Product", 1);
				if (withArchivedRows) {
					product.setReference("target", targetKey);
				}
				session.upsertEntity(product);
			}
		});
	}
}
