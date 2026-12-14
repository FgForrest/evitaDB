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
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaEditor.ReferenceSchemaBuilder;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.dataType.EvitaDataTypes.RESERVED_PRIMARY_KEY;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies that ordering by referenced primary key sorts every non-zero key and leaves owners without one at
 * the end on both sort routes. The two negative keys have single-owner virtual partitions, while the positive
 * key has a shared materialized partition. Each reference has the same non-zero rows but differs in which
 * owners reference the reserved key.
 */
@DisplayName("Ordering by the referenced primary key")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(ORDER)
@Tag(REFERENCE)
class ReferencedPrimaryKeyOrderingFunctionalTest {

	/** The dataset shared by all ordering cases. */
	private static final String DATASET = "referencedPrimaryKeyOrdering";
	/** The entity type being ordered. */
	private static final String OWNER = "owner";
	/** The referenced entity type. */
	private static final String TARGET = "target";
	/** Only owner 5 has a zero row, so the partition is virtual and the owner has no sortable row. */
	private static final String ZERO_ONLY = "zeroOnly";
	/** Only owner 6 has a zero row, so the partition is virtual and the owner also has a positive row. */
	private static final String ZERO_AND_POSITIVE = "zeroAndPositive";
	/** Owners 5 and 6 share the zero partition, so it is materialized. */
	private static final String SHARED_ZERO = "sharedZero";
	/** Debug modes that force the two sort routes. */
	private static final List<DebugMode> ROUTES = List.of(DebugMode.PREFER_INDEX_SCAN, DebugMode.PREFER_PREFETCHING);

	/**
	 * Combines each zero partition variant with both ordering directions and sort routes.
	 *
	 * @return the ordering cases
	 */
	@Nonnull
	static Stream<Arguments> referenceSortCases() {
		return Stream.of(ZERO_ONLY, ZERO_AND_POSITIVE, SHARED_ZERO)
			.flatMap(
				reference -> Arrays.stream(OrderDirection.values())
					.flatMap(direction -> ROUTES.stream().map(route -> Arguments.of(reference, direction, route)))
			);
	}

	/**
	 * Queries owner keys in result order with the requested sort route.
	 *
	 * @param session the read-only dataset session
	 * @param ordering the ordering being tested
	 * @param route the debug mode selecting the sort route
	 * @return owner primary keys in result order
	 */
	@Nonnull
	private static List<Integer> queryOwnerKeys(
		@Nonnull EvitaSessionContract session,
		@Nonnull OrderConstraint ordering,
		@Nonnull DebugMode route
	) {
		return session.query(
			query(
				collection(OWNER),
				filterBy(entityPrimaryKeyInSet(1, 2, 3, 4, 5, 6)),
				orderBy(ordering),
				require(debug(route))
			),
			EntityReference.class
		).getRecordData().stream().map(EntityReference::getPrimaryKey).toList();
	}

	/**
	 * Builds the shared catalog. Owner 2 has no references. Owner 4 has the minimum and largest keys so
	 * descending target selection can be tested independently of the direction used to order the owners.
	 * Owners 5 and 6 have legacy zero-target references installed through the catalog replay entry point.
	 *
	 * @param evita the engine hosting the dataset
	 * @param session the dataset setup session
	 */
	@DataSet(DATASET)
	void setUp(@Nonnull Evita evita, @Nonnull EvitaSessionContract session) {
		final Consumer<ReferenceSchemaBuilder> indexedForFiltering = ReferenceSchemaBuilder::indexedForFiltering;
		session.defineEntitySchema(TARGET).updateVia(session);
		session.defineEntitySchema(OWNER)
			.withReferenceToEntity(ZERO_ONLY, TARGET, Cardinality.ZERO_OR_MORE, indexedForFiltering)
			.withReferenceToEntity(ZERO_AND_POSITIVE, TARGET, Cardinality.ZERO_OR_MORE, indexedForFiltering)
			.withReferenceToEntity(SHARED_ZERO, TARGET, Cardinality.ZERO_OR_MORE, indexedForFiltering)
			.updateVia(session);

		for (int targetKey : new int[]{Integer.MIN_VALUE, -1, 10}) {
			session.createNewEntity(TARGET, targetKey).upsertVia(session);
		}
		session.createNewEntity(OWNER, 1)
			.setReference(ZERO_ONLY, -1)
			.setReference(ZERO_AND_POSITIVE, -1)
			.setReference(SHARED_ZERO, -1)
			.upsertVia(session);
		session.createNewEntity(OWNER, 2).upsertVia(session);
		session.createNewEntity(OWNER, 3)
			.setReference(ZERO_ONLY, 10)
			.setReference(ZERO_AND_POSITIVE, 10)
			.setReference(SHARED_ZERO, 10)
			.upsertVia(session);
		session.createNewEntity(OWNER, 4)
			.setReference(ZERO_ONLY, Integer.MIN_VALUE)
			.setReference(ZERO_ONLY, 10)
			.setReference(ZERO_AND_POSITIVE, Integer.MIN_VALUE)
			.setReference(ZERO_AND_POSITIVE, 10)
			.setReference(SHARED_ZERO, Integer.MIN_VALUE)
			.setReference(SHARED_ZERO, 10)
			.upsertVia(session);
		final EntityMutation zeroOnlyOwner = session.createNewEntity(OWNER, 5)
			.setReference(ZERO_ONLY, RESERVED_PRIMARY_KEY)
			.setReference(SHARED_ZERO, RESERVED_PRIMARY_KEY)
			.toMutation().orElseThrow();
		final EntityMutation mixedOwner = session.createNewEntity(OWNER, 6)
			.setReference(ZERO_ONLY, 10)
			.setReference(ZERO_AND_POSITIVE, RESERVED_PRIMARY_KEY)
			.setReference(ZERO_AND_POSITIVE, 10)
			.setReference(SHARED_ZERO, RESERVED_PRIMARY_KEY)
			.setReference(SHARED_ZERO, 10)
			.toMutation().orElseThrow();
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(session.getCatalogName());
		catalog.applyMutation(evita, zeroOnlyOwner);
		catalog.applyMutation(evita, mixedOwner);
	}

	/** Checks that pick-first selects the first non-zero target and puts the remaining owners last. */
	@DisplayName("should pick the first non-zero key and order missing references last")
	@UseDataSet(DATASET)
	@ParameterizedTest(name = "{0}, {1}, {2}")
	@MethodSource("referenceSortCases")
	void shouldOrderOwnersWhenPickFirstEncountersZero(
		@Nonnull String reference,
		@Nonnull OrderDirection direction,
		@Nonnull DebugMode route,
		@Nonnull EvitaSessionContract session
	) {
		final OrderConstraint ordering = referenceProperty(reference, entityPrimaryKeyNatural(direction));
		final List<Integer> expected = direction == OrderDirection.ASC ?
			List.of(4, 1, 3, 6, 2, 5) : List.of(6, 3, 1, 4, 2, 5);
		assertEquals(expected, queryOwnerKeys(session, ordering, route));
	}

	/** Checks that a zero traversal block claims no owner and that only the positive block claims the mixed owner. */
	@DisplayName("should skip the zero block in a flat traversal")
	@UseDataSet(DATASET)
	@ParameterizedTest(name = "{0}, {1}, {2}")
	@MethodSource("referenceSortCases")
	void shouldOrderOwnersWhenTraversalEncountersZero(
		@Nonnull String reference,
		@Nonnull OrderDirection direction,
		@Nonnull DebugMode route,
		@Nonnull EvitaSessionContract session
	) {
		final OrderConstraint ordering = referenceProperty(
			reference, traverseByEntityProperty(entityPrimaryKeyNatural(direction)), entityPrimaryKeyNatural(direction)
		);
		final List<Integer> expected = direction == OrderDirection.ASC ?
			List.of(4, 1, 3, 6, 2, 5) : List.of(6, 4, 3, 1, 2, 5);
		assertEquals(expected, queryOwnerKeys(session, ordering, route));
	}

	/** Checks that descending target order picks owner 4's positive target instead of its minimum integer key. */
	@DisplayName("should pick the larger target when descending target order includes the minimum integer")
	@UseDataSet(DATASET)
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void shouldPickTheLargerKeyWhenTargetsAreRankedDescending(
		@Nonnull DebugMode route,
		@Nonnull EvitaSessionContract session
	) {
		final OrderConstraint ordering = referenceProperty(
			SHARED_ZERO, pickFirstByEntityProperty(entityPrimaryKeyNatural(OrderDirection.DESC)),
			entityPrimaryKeyNatural(OrderDirection.ASC)
		);
		assertEquals(List.of(1, 3, 4, 6, 2, 5), queryOwnerKeys(session, ordering, route));
	}
}
