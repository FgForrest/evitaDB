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
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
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

	/** Defines hierarchy and reference schemas without owner rows. */
	@DataSet(value = EMPTY, destroyAfterClass = true)
	void setUpEmpty(@Nonnull Evita evita) {
		setUp(evita, false);
	}

	/** Adds a live owner to the hierarchy and reference fixture. */
	@DataSet(value = POPULATED, destroyAfterClass = true)
	void setUpPopulated(@Nonnull Evita evita) {
		setUp(evita, true);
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
		final Query control = nestedQuery(entityHaving(hierarchyWithinRoot("goodTree")));
		assertEquals(0, execute(empty, control).getTotalRecordCount());
		assertEquals(1, execute(populated, control).getTotalRecordCount());

		final Query query = nestedQuery(entityHaving(and(earlier, hierarchyWithinRoot("badTree"))));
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
		final Query query = nestedQuery(entityHaving(
			scope(Scope.ARCHIVED), inScope(Scope.ARCHIVED, hierarchyWithinRoot("goodTree"))
		));
		assertEquals(
			List.of(1), execute(populated, query).getRecordData().stream().map(SealedEntity::getPrimaryKey).toList()
		);
	}

	/**
	 * Builds an owner query whose left disjunct plans the target filter.
	 *
	 * @param nested filter of the referenced target
	 * @return the owner query
	 */
	@Nonnull
	private static Query nestedQuery(@Nonnull FilterConstraint nested) {
		return query(collection("Owner"), filterBy(
			or(referenceHaving("target", nested), entityPrimaryKeyInSet(1))
		), require(entityFetch()));
	}

	/**
	 * Defines the reference chain to the tree and inserts the shared target rows.
	 *
	 * @param evita database to populate
	 * @param withOwners whether to insert the live owner
	 */
	private static void setUp(@Nonnull Evita evita, boolean withOwners) {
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
			if (withOwners) {
				session.upsertEntity(session.createNewEntity("Owner", 1).setReference("target", 1));
			}
		});
	}
}
