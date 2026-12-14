/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.spi.store.catalog.persistence.storageParts.entity;

import io.evitadb.api.exception.IdentifierOverflowException;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceDecodeCoverage;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.Droppable;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract.GroupEntityReference;
import io.evitadb.api.requestResponse.data.ReferencesEditor.ReferencesBuilder;
import io.evitadb.api.requestResponse.data.mutation.reference.ComparableReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.Reference;
import io.evitadb.api.requestResponse.data.structure.ReferenceAttributes;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.RepresentativeAttributeDefinition;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart.MissingReferenceBehavior;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.EXPORT;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * Tests for ReferencesStoragePart focusing on sorted order of references and key operations.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@DisplayName("ReferencesStoragePart behavioral tests")
@Tag(ENGINE)
@Tag(EXPORT)
@Tag(REFERENCE)
class ReferencesStoragePartTest {
	public static final String EXAMPLE_ENTITY_TYPE = "someType";

	@Nonnull
	private static EntitySchemaContract mockEntitySchema() {
		final EntitySchemaContract schema = Mockito.mock(EntitySchemaContract.class);
		Mockito.when(schema.getReference(ArgumentMatchers.anyString())).thenReturn(Optional.empty());
		Mockito.when(schema.allows(ArgumentMatchers.any())).thenReturn(true);
		return schema;
	}

	@Nonnull
	private static Reference newRef(
		@Nonnull String refName,
		int pk,
		int internalPk,
		@Nullable GroupEntityReference group,
		boolean dropped
	) {
		final EntitySchemaContract schema = mockEntitySchema();
		return new Reference(
			schema,
			ReferencesBuilder.createImplicitSchema(
				mockEntitySchema(), refName, EXAMPLE_ENTITY_TYPE, Cardinality.ZERO_OR_MORE, group
			),
			1,
			new ReferenceKey(refName, pk, internalPk),
			group,
			dropped
		);
	}

	@Nonnull
	private static Reference newRef(@Nonnull ReferenceKey key) {
		final Reference ref = Mockito.mock(Reference.class);
		when(ref.getReferenceKey()).thenReturn(key);
		when(ref.exists()).thenReturn(true);
		return ref;
	}

	@Nonnull
	private static GroupEntityReference group(int pk) {
		return new GroupEntityReference("group", pk, 1, false);
	}

	@Test
	@DisplayName("should assign ids and maintain sorted order for new references with negative keys")
	void shouldAssignIdsAndMaintainSortedOrderWhenInsertingNewReferencesWithNegativeOrZeroKeys() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(1);

		part.replaceOrAddReference(
			new ReferenceKey("A", 10, -5),
			existing -> newRef("A", 10, -5, null, false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);
		part.replaceOrAddReference(
			new ReferenceKey("A", 20, -22),
			existing -> newRef("A", 20, -22, null, false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);
		part.replaceOrAddReference(
			new ReferenceKey("B", 1, -1),
			existing -> newRef("B", 1, -1, null, false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);
		// replace an existing negative key with new content
		part.replaceOrAddReference(
			new ReferenceKey("A", 10, -5),
			existing -> newRef(
				"A", 10, -5,
				new GroupEntityReference("group", 1, 1, false),
				false
			),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);

		// order must be by referenceName then primary key
		final ReferenceContract[] arrBefore = part.getReferencesAsCollection().toArray(new ReferenceContract[0]);
		assertEquals("A", arrBefore[0].getReferenceName());
		assertEquals(10, arrBefore[0].getReferencedPrimaryKey());
		assertEquals("A", arrBefore[1].getReferenceName());
		assertEquals(20, arrBefore[1].getReferencedPrimaryKey());
		assertEquals("B", arrBefore[2].getReferenceName());

		// verify group was set in replacement
		final GroupEntityReference group = arrBefore[0].getGroup().orElse(null);
		assertNotNull(group);
		assertEquals(1, group.primaryKey());
		assertEquals("group", group.getType());

		// Assign ids
		part.assignMissingIdsAndSort();

		final ReferenceContract[] arr = part.getReferencesAsCollection().toArray(new ReferenceContract[0]);
		for (int i = 0; i < arr.length; i++) {
			final ReferenceContract ref = arr[i];
			assertTrue(ref.getReferenceKey().isKnownInternalPrimaryKey());
			if (i > 0) {
				assertTrue(
					ReferenceKey.FULL_COMPARATOR.compare(arr[i - 1].getReferenceKey(), ref.getReferenceKey()) < 0);
			}
		}
	}

	@Test
	@DisplayName("should re-sort when an assigned id overtakes an already numbered duplicate")
	void shouldReSortWhenAssignedIdOvertakesAlreadyNumberedDuplicate() {
		// `assignMissingIdsAndSort` only re-sorts when the assignment actually disturbed the ordering. This is
		// the shape where it genuinely does: a brand new reference sorts *before* its already numbered duplicates
		// (its internal primary key is still negative), but the id it receives is drawn from the counter and is
		// therefore *higher* than theirs - so the container comes out of the assignment loop unsorted.
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part =
			new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
				2, 10,
				new Reference[]{
					newRef("B", 1, 1, null, false),
					newRef("D", 1, 4, null, false),
					newRef("D", 1, 6, null, false),
					newRef("E", 1, 7, null, false)
				},
				128
			);

		// inserted at the head of the `D` cluster, because -3 precedes both 4 and 6
		part.replaceOrAddReference(
			new ReferenceKey("D", 1, -3),
			existing -> newRef("D", 1, -3, null, false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);

		final Map<ComparableReferenceKey, ReferenceKey> assignedKeys = part.assignMissingIdsAndSort();
		assertEquals(1, assignedKeys.size(), "Exactly one reference had a missing internal primary key");

		final ReferenceContract[] references = part.getReferencesAsCollection().toArray(new ReferenceContract[0]);
		assertEquals(5, references.length);
		// the whole container must be sorted again - the newly numbered reference now belongs behind its duplicates
		for (int i = 1; i < references.length; i++) {
			assertTrue(
				ReferenceKey.FULL_COMPARATOR.compare(
					references[i - 1].getReferenceKey(), references[i].getReferenceKey()
				) < 0,
				"References must stay sorted, but `" + references[i - 1].getReferenceKey() +
					"` is followed by `" + references[i].getReferenceKey() + "`"
			);
		}
		// the assigned id continues the container's own counter
		assertEquals(11, references[3].getReferenceKey().internalPrimaryKey());
		assertEquals("D", references[3].getReferenceName());
	}

	@Test
	@DisplayName("should keep order when appended references are numbered in place")
	void shouldKeepOrderWhenAppendedReferencesAreNumberedInPlace() {
		// the counterpart of the test above and the ordinary path: every inserted reference is numbered in array
		// order from a monotonically growing counter, so the container leaves the assignment loop already sorted
		// and the guarded `Arrays.sort` runs as a no-op. The guard itself (`lupkBefore != lastUsedPrimaryKey`) is
		// still true here - it only asks whether *any* id was assigned, not whether that assignment disturbed the
		// ordering. The shape that genuinely skips the sort is the insertion of a reference already carrying a
		// known positive internal key: it flips `unassignedPrimaryKeys` without triggering a single assignment,
		// and it is not what this test covers. The observable outcome must be identical either way.
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part =
			new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
				3, 10,
				new Reference[]{
					newRef("A", 1, 1, null, false),
					newRef("C", 1, 2, null, false)
				},
				128
			);

		part.replaceOrAddReference(
			new ReferenceKey("B", 5, -1),
			existing -> newRef("B", 5, -1, null, false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);
		part.replaceOrAddReference(
			new ReferenceKey("B", 2, -2),
			existing -> newRef("B", 2, -2, null, false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);

		assertEquals(2, part.assignMissingIdsAndSort().size());

		final ReferenceContract[] references = part.getReferencesAsCollection().toArray(new ReferenceContract[0]);
		assertEquals(4, references.length);
		for (int i = 1; i < references.length; i++) {
			assertTrue(
				ReferenceKey.FULL_COMPARATOR.compare(
					references[i - 1].getReferenceKey(), references[i].getReferenceKey()
				) < 0,
				"References must stay sorted, but `" + references[i - 1].getReferenceKey() +
					"` is followed by `" + references[i].getReferenceKey() + "`"
			);
			assertTrue(
				references[i].getReferenceKey().isKnownInternalPrimaryKey(),
				"Every reference must end up with a terminal internal primary key"
			);
		}
	}

	@Test
	@DisplayName("should replace existing reference when internal key known and keep order")
	void shouldReplaceExistingReferenceWhenInternalKeyKnownAndMaintainOrder() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			2, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				newRef("D", 1, 4, null, false),
				newRef("D", 2, 6, null, false),
				newRef("E", 1, 7, null, false)
			},
			128
		);
		part.replaceOrAddReference(
			new ReferenceKey("A", 10, -1),
			existing -> newRef("A", 10, -1, null, false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);
		part.replaceOrAddReference(
			new ReferenceKey("D", 10, -1),
			existing -> newRef("D", 10, -1, null, false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);
		// assign id to the existing record
		part.assignMissingIdsAndSort();

		// now we know the internal id - use it to replace the record
		final int r1AssignedId = part.findReferenceOrThrowException(new ReferenceKey("A", 10))
		                             .getReferenceKey()
		                             .internalPrimaryKey();
		final int r2AssignedId = part.findReferenceOrThrowException(new ReferenceKey("D", 10))
		                             .getReferenceKey()
		                             .internalPrimaryKey();

		// verify the last assigned primary key
		assertEquals(12, part.getLastUsedPrimaryKey());
		assertEquals(11, r1AssignedId);
		assertEquals(12, r2AssignedId);

		// replace the record with a known internal primary key
		assertEquals(
			r1AssignedId,
			part.replaceOrAddReference(
				    new ReferenceKey("A", 10, r1AssignedId),
				    existing -> newRef("A", 10, r1AssignedId, group(7), false),
				    () -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
			    )
			    .getReferenceKey()
			    .internalPrimaryKey()
		);
		assertEquals(
			r2AssignedId,
			part.replaceOrAddReference(
				    new ReferenceKey("D", 10, r2AssignedId),
				    existing -> newRef("D", 10, r2AssignedId, group(9), false),
				    () -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
			    )
			    .getReferenceKey()
			    .internalPrimaryKey()
		);

		// verify the order is still kept
		final ReferenceContract[] arr = part.getReferencesAsCollection().toArray(new ReferenceContract[0]);
		for (int i = 1; i < arr.length; i++) {
			assertTrue(
				ReferenceKey.FULL_COMPARATOR.compare(arr[i - 1].getReferenceKey(), arr[i].getReferenceKey()) < 0);
		}
	}

	@Test
	@DisplayName("should allow zero-key replacement when unique and throw when duplicates exist")
	void shouldReplaceWithZeroKeyWhenSingleBusinessKeyExistsAndThrowWhenDuplicateExists() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			2, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				newRef("D", 1, 4, null, false),
				newRef("D", 1, 6, null, false),
				newRef("E", 1, 7, null, false)
			},
			128
		);

		// this is OK - a single business key exists
		part.replaceOrAddReference(
			new ReferenceKey("B", 1, 0),
			existing -> newRef("B", 1, existing.getReferenceKey().internalPrimaryKey(), group(7), false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);

		// sanity check - internal key must remain the same
		assertThrows(
			GenericEvitaInternalError.class,
			() -> part.replaceOrAddReference(
				new ReferenceKey("B", 1, 0),
				existing -> newRef("B", 1, 7777, group(7), false),
				() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
			)
		);

		assertEquals(
			7,
			part.findReferenceOrThrowException(new ReferenceKey("B", 1, 0))
			    .getGroup()
			    .orElseThrow()
			    .primaryKey()
		);

		// this fails - multiple business keys exist
		assertThrows(
			GenericEvitaInternalError.class,
			() -> part.replaceOrAddReference(
				new ReferenceKey("D", 1, 0),
				existing -> newRef("D", 1, existing.getReferenceKey().internalPrimaryKey(), group(7), false),
				() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
			)
		);

		// this is OK - adding new reference D but with a different primary key
		part.replaceOrAddReference(
			new ReferenceKey("D", 4, 0),
			existing -> newRef("D", 4, -10, group(7), false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);

		// this is OK - replacing the first reference
		part.replaceOrAddReference(
			new ReferenceKey("B", 1, 0),
			existing -> newRef("B", 1, existing.getReferenceKey().internalPrimaryKey(), group(7), false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);

		// this is OK - replacing the last reference
		part.replaceOrAddReference(
			new ReferenceKey("E", 1, 0),
			existing -> newRef("E", 1, existing.getReferenceKey().internalPrimaryKey(), group(7), false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);

		// this is OK - adding new reference with zero key
		part.replaceOrAddReference(
			new ReferenceKey("A", 1, 0),
			existing -> newRef("A", 1, -15, group(7), false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);
	}

	@Test
	@DisplayName("should support contains for known and unknown keys")
	void shouldContainsWorkForKnownAndUnknownKeys() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			2, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				newRef("D", 1, 4, null, false),
				newRef("D", 1, 6, null, false),
				newRef("E", 1, 7, null, false)
			},
			128
		);

		assertTrue(part.contains(new ReferenceKey("B", 1, 1)));
		assertTrue(part.contains(new ReferenceKey("D", 1, 4)));
		assertTrue(part.contains(new ReferenceKey("D", 1, 6)));
		assertTrue(part.contains(new ReferenceKey("E", 1, 7)));
		assertTrue(part.contains(new ReferenceKey("B", 1, 0)));
		assertTrue(part.contains(new ReferenceKey("E", 1, 0)));

		assertFalse(part.contains(new ReferenceKey("A", 1, 0)));
		assertFalse(part.contains(new ReferenceKey("B", 2, 0)));
		assertFalse(part.contains(new ReferenceKey("B", 1, 456)));

		// we throw generic exception, because this situation should not happen on such deep level
		assertThrows(
			GenericEvitaInternalError.class,
			() -> part.contains(new ReferenceKey("D", 1, 0))
		);
	}

	@Test
	@DisplayName("should support find for known and unknown keys")
	void shouldFindReferenceWorkForKnownAndUnknownKeys() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			2, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				newRef("D", 1, 4, null, false),
				newRef("D", 1, 6, null, false),
				newRef("E", 1, 7, null, false)
			},
			128
		);

		assertEquals(
			1, part.findReferenceOrThrowException(new ReferenceKey("B", 1, 1))
			       .getReferenceKey()
			       .internalPrimaryKey()
		);
		assertEquals(
			4, part.findReferenceOrThrowException(new ReferenceKey("D", 1, 4))
			       .getReferenceKey()
			       .internalPrimaryKey()
		);
		assertEquals(
			6, part.findReferenceOrThrowException(new ReferenceKey("D", 1, 6))
			       .getReferenceKey()
			       .internalPrimaryKey()
		);
		assertEquals(
			7, part.findReferenceOrThrowException(new ReferenceKey("E", 1, 7))
			       .getReferenceKey()
			       .internalPrimaryKey()
		);

		assertEquals(
			1, part.findReferenceOrThrowException(new ReferenceKey("B", 1, 0))
			       .getReferenceKey()
			       .internalPrimaryKey()
		);
		assertThrows(
			GenericEvitaInternalError.class, () -> part.findReferenceOrThrowException(new ReferenceKey("D", 1, 0)));
		assertEquals(
			7, part.findReferenceOrThrowException(new ReferenceKey("E", 1, 0))
			       .getReferenceKey()
			       .internalPrimaryKey()
		);

		assertThrows(
			GenericEvitaInternalError.class, () -> part.findReferenceOrThrowException(new ReferenceKey("A", 1, 0)));
		assertThrows(
			GenericEvitaInternalError.class, () -> part.findReferenceOrThrowException(new ReferenceKey("B", 2, 0)));
		assertThrows(
			GenericEvitaInternalError.class, () -> part.findReferenceOrThrowException(new ReferenceKey("B", 1, 456)));
	}

	@Test
	@DisplayName("should return referenced ids and ignore dropped")
	void shouldReturnReferencedIdsAndIgnoreDropped() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			6, 0, new Reference[]{
			newRef("A", 1, 10, group(2), false),
			newRef("A", 1, 11, group(1), true), // dropped, ignored
			newRef("A", 2, 12, group(1), false),
			newRef("B", 1, 13, group(2), false),
			newRef("B", 1, 14, group(3), false),
			newRef("C", 1, 14, group(4), true) // dropped, ignored
		}, -1
		);

		assertArrayEquals(new int[]{1, 2}, part.getReferencedIds("A"));
		assertArrayEquals(new int[]{1, 1}, part.getReferencedIds("B"));
		assertArrayEquals(new int[]{}, part.getReferencedIds("C"));
		assertArrayEquals(new int[]{}, part.getReferencedIds("D"));
		assertArrayEquals(new int[]{}, part.getReferencedIds("1"));
	}

	@Test
	@DisplayName("should report locale presence across references and handle empty container")
	void shouldReportLocalePresenceFromReferenceAttributesAndHandleEmptyContainer() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart empty = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(7);
		assertFalse(empty.isLocalePresent(Locale.ENGLISH));

		final Reference rEn = new Reference(
			ReferencesBuilder.createImplicitSchema(
				mockEntitySchema(), "A", EXAMPLE_ENTITY_TYPE, Cardinality.ZERO_OR_MORE, null
			),
			1,
			new ReferenceKey("A", 1, 1),
			null,
			new ReferenceAttributes(
				mockEntitySchema(),
				Mockito.mock(ReferenceSchemaContract.class),
				List.of(
					new AttributeValue(
						1,
						new AttributeKey("code", Locale.ENGLISH),
						"some value"
					),
					new AttributeValue(
						1,
						new AttributeKey("code", Locale.GERMAN),
						"some value"
					)
				),
				Map.of(
					"code", Mockito.mock(AttributeSchemaContract.class)
				)
			),
			false
		);

		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(8, 1, new Reference[]{rEn}, -1);
		assertTrue(part.isLocalePresent(Locale.ENGLISH));
		assertTrue(part.isLocalePresent(Locale.GERMAN));
		assertFalse(part.isLocalePresent(Locale.FRENCH));
	}

	@Test
	@DisplayName("should throw on assignMissingIds when array is not sorted by business key")
	void shouldThrowWhenAssigningIdsOnUnsortedArray() {
		final Reference b = newRef("B", 1, -1, null, false);
		final Reference a = newRef("A", 1, -2, null, false);
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(9, 0, new Reference[]{b, a}, -1);
		part.replaceOrAddReference(
			new ReferenceKey("D", 1, -2),
			existing -> newRef("D", 1, -2, null, false),
			() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
		);
		assertThrows(RuntimeException.class, part::assignMissingIdsAndSort);
	}

	@Test
	@DisplayName("should be empty and return no ids when all references are dropped")
	void shouldBeEmptyAndReturnNoIdsWhenAllReferencesAreDropped() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			10, 0, new Reference[]{
			newRef("A", 1, 100, group(1), true),
			newRef("A", 2, 101, group(2), true),
			newRef("B", 3, 102, group(3), true)
		}, -1
		);

		// isEmpty must report true when only dropped references are present
		assertTrue(part.isEmpty());

		// getReferencedIds must ignore dropped references and return an empty array for every name
		assertArrayEquals(new int[0], part.getReferencedIds("A"));
		assertArrayEquals(new int[0], part.getReferencedIds("B"));
	}

	@Test
	@DisplayName("shouldThrowExceptionWhenReferenceNotFound")
	void shouldThrowExceptionWhenReferenceNotFound() {
		final Reference[] refs = new Reference[]{
			newRef(new ReferenceKey("brand", 1, 5)),
			newRef(new ReferenceKey("brand", 2, 6))
		};
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(123, 6, refs, -1);

		final ReferenceKey missing = new ReferenceKey("category", 1);

		final RuntimeException ex = assertThrows(
			GenericEvitaInternalError.class,
			() -> part.findReferencesOrThrowException(missing)
		);
		assertTrue(ex.getMessage().contains("was not found"));
	}

	@Test
	@DisplayName("shouldReturnSingleReferenceWhenExactlyOneMatch")
	void shouldReturnSingleReferenceWhenExactlyOneMatch() {
		final ReferenceKey keyA = new ReferenceKey("brand", 1, 5);
		final ReferenceKey keyB = new ReferenceKey("brand", 1, 6);
		final ReferenceKey keyC = new ReferenceKey("brand", 2, 8);
		final Reference refA = newRef(keyA);
		final Reference refB = newRef(keyB);
		final Reference refC = newRef(keyC);
		final Reference[] refs = new Reference[]{refA, refB, refC};
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(123, 8, refs, -1);

		final List<ReferenceContract> result = part.findReferencesOrThrowException(new ReferenceKey("brand", 2));

		assertEquals(1, result.size());
		assertSame(refC, result.getFirst());
	}

	@Test
	@DisplayName("shouldReturnAllReferencesWhenMultipleMatchesExist")
	void shouldReturnAllReferencesWhenMultipleMatchesExist() {
		// Prepare duplicated generic key (same referenceName + primaryKey, different internal PKs)
		final ReferenceKey key1 = new ReferenceKey("brand", 1, 5);
		final ReferenceKey key2 = new ReferenceKey("brand", 1, 6);
		final ReferenceKey key3 = new ReferenceKey("brand", 2, 8);
		final Reference ref1 = newRef(key1);
		final Reference ref2 = newRef(key2);
		final Reference ref3 = newRef(key3);
		// Array must be sorted by FULL comparator: brand:1/5, brand:1/6, brand:2/8
		final Reference[] refs = new Reference[]{ref1, ref2, ref3};
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(123, 8, refs, -1);

		// Search with generic key (internal PK unknown) should return both brand:1 references
		final List<ReferenceContract> result = part.findReferencesOrThrowException(new ReferenceKey("brand", 1));

		assertEquals(2, result.size());
		assertSame(ref1, result.get(0));
		assertSame(ref2, result.get(1));
	}

	@Test
	@DisplayName("shouldFindReferenceByRepresentativeAttributesWhenMultipleShareSameBusinessKey")
	void shouldFindReferenceByRepresentativeAttributesWhenMultipleShareSameBusinessKey() {
		final Reference r1 = newRef(new ReferenceKey("brand", 1, 5));
		final Reference r2 = newRef(new ReferenceKey("brand", 1, 6));
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(321, 6, new Reference[]{r1, r2}, -1);

		final ReferenceSchema schema = Mockito.mock(ReferenceSchema.class);
		final RepresentativeAttributeDefinition rad = Mockito.mock(RepresentativeAttributeDefinition.class);
		when(schema.getRepresentativeAttributeDefinition()).thenReturn(rad);

		when(rad.getRepresentativeValues(r1)).thenReturn(new Serializable[]{"alpha"});
		when(rad.getRepresentativeValues(r2)).thenReturn(new Serializable[]{"beta"});

		// should pick the second reference when matching its representative values
		final ReferenceContract found2 = part.findReferenceOrThrowException(
			schema,
			new ReferenceKey("brand", 1),
			new Serializable[]{"beta"}
		);
		assertSame(r2, found2);

		// should pick the first reference when matching its representative values
		final ReferenceContract found1 = part.findReferenceOrThrowException(
			schema,
			new ReferenceKey("brand", 1),
			new Serializable[]{"alpha"}
		);
		assertSame(r1, found1);
	}

	@Test
	@DisplayName("shouldThrowExceptionWhenNoReferenceMatchesRepresentativeAttributes")
	void shouldThrowExceptionWhenNoReferenceMatchesRepresentativeAttributes() {
		final Reference r1 = newRef(new ReferenceKey("brand", 1, 5));
		final Reference r2 = newRef(new ReferenceKey("brand", 1, 6));
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(654, 6, new Reference[]{r1, r2}, -1);

		final ReferenceSchema schema = Mockito.mock(ReferenceSchema.class);
		final RepresentativeAttributeDefinition rad = Mockito.mock(RepresentativeAttributeDefinition.class);
		when(schema.getRepresentativeAttributeDefinition()).thenReturn(rad);

		when(rad.getRepresentativeValues(r1)).thenReturn(new Serializable[]{"alpha"});
		when(rad.getRepresentativeValues(r2)).thenReturn(new Serializable[]{"beta"});

		assertThrows(
			GenericEvitaInternalError.class,
			() -> part.findReferenceOrThrowException(
				schema,
				new ReferenceKey("brand", 1),
				new Serializable[]{"gamma"}
			)
		);
	}

	@Test
	@DisplayName("shouldReplaceReferenceWhenRepresentativeAttributesMatch")
	void shouldReplaceReferenceWhenRepresentativeAttributesMatch() {
		final Reference r1 = newRef(new ReferenceKey("brand", 1, 5));
		final Reference r2 = newRef(new ReferenceKey("brand", 1, 6));
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(777, 6, new Reference[]{r1, r2}, -1);

		final ReferenceSchema schema = Mockito.mock(ReferenceSchema.class);
		final RepresentativeAttributeDefinition rad = Mockito.mock(RepresentativeAttributeDefinition.class);
		when(schema.getRepresentativeAttributeDefinition()).thenReturn(rad);

		when(rad.getRepresentativeValues(r1)).thenReturn(new Serializable[]{"alpha"});
		when(rad.getRepresentativeValues(r2)).thenReturn(new Serializable[]{"beta"});

		final Reference replacement = Mockito.mock(Reference.class);
		when(replacement.getReferenceKey()).thenReturn(new ReferenceKey("brand", 1, 6));
		when(replacement.exists()).thenReturn(true);

		part.replaceReferences(
			schema,
			new ReferenceKey("brand", 1),
			representativeValues -> java.util.Arrays.equals(representativeValues, new Serializable[]{"beta"}) ? 0 : -1,
			(index, ref) -> replacement
		);

		final ReferenceContract[] arr = part.getReferencesAsCollection().toArray(new ReferenceContract[0]);
		assertSame(r1, arr[0]);
		assertSame(replacement, arr[1]);
	}

	@Test
	@DisplayName("shouldNotChangeReferencesWhenNoRepresentativeAttributesMatch")
	void shouldNotChangeReferencesWhenNoRepresentativeAttributesMatch() {
		final Reference r1 = newRef(new ReferenceKey("brand", 1, 5));
		final Reference r2 = newRef(new ReferenceKey("brand", 1, 6));
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(888, 6, new Reference[]{r1, r2}, -1);

		final ReferenceSchema schema = Mockito.mock(ReferenceSchema.class);
		final RepresentativeAttributeDefinition rad = Mockito.mock(RepresentativeAttributeDefinition.class);
		when(schema.getRepresentativeAttributeDefinition()).thenReturn(rad);

		when(rad.getRepresentativeValues(r1)).thenReturn(new Serializable[]{"alpha"});
		when(rad.getRepresentativeValues(r2)).thenReturn(new Serializable[]{"beta"});

		part.replaceReferences(
			schema,
			new ReferenceKey("brand", 1),
			representativeValues -> java.util.Arrays.equals(representativeValues, new Serializable[]{"gamma"}) ? 0 : -1,
			(index, ref) -> {
				fail("Modifier should not be invoked when no reference matches representative attributes");
				return ref;
			}
		);

		final ReferenceContract[] arr = part.getReferencesAsCollection().toArray(new ReferenceContract[0]);
		assertSame(r1, arr[0]);
		assertSame(r2, arr[1]);
	}

	@Test
	@DisplayName("shouldReplaceMultipleReferencesInSingleCall")
	void shouldReplaceMultipleReferencesInSingleCall() {
		final Reference r1 = newRef(new ReferenceKey("brand", 1, 5));
		final Reference r2 = newRef(new ReferenceKey("brand", 1, 6));
		final Reference r3 = newRef(new ReferenceKey("brand", 1, 7));
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(999, 7, new Reference[]{r1, r2, r3}, -1);

		final ReferenceSchema schema = Mockito.mock(ReferenceSchema.class);
		final RepresentativeAttributeDefinition rad = Mockito.mock(RepresentativeAttributeDefinition.class);
		when(schema.getRepresentativeAttributeDefinition()).thenReturn(rad);

		when(rad.getRepresentativeValues(r1)).thenReturn(new Serializable[]{"alpha"});
		when(rad.getRepresentativeValues(r2)).thenReturn(new Serializable[]{"beta"});
		when(rad.getRepresentativeValues(r3)).thenReturn(new Serializable[]{"gamma"});

		final Reference replacement1 = Mockito.mock(Reference.class);
		when(replacement1.getReferenceKey()).thenReturn(new ReferenceKey("brand", 1, 5));
		when(replacement1.exists()).thenReturn(true);
		final Reference replacement2 = Mockito.mock(Reference.class);
		when(replacement2.getReferenceKey()).thenReturn(new ReferenceKey("brand", 1, 6));
		when(replacement2.exists()).thenReturn(true);

		part.replaceReferences(
			schema,
			new ReferenceKey("brand", 1),
			representativeValues -> {
				if (java.util.Arrays.equals(representativeValues, new Serializable[]{"alpha"})) return 0;
				if (java.util.Arrays.equals(representativeValues, new Serializable[]{"beta"})) return 1;
				return -1;
			},
			(index, ref) -> index == 0 ? replacement1 : replacement2
		);

		final ReferenceContract[] arr = part.getReferencesAsCollection().toArray(new ReferenceContract[0]);
		assertSame(replacement1, arr[0]);
		assertSame(replacement2, arr[1]);
		assertSame(r3, arr[2]);
	}

	@Test
	@DisplayName("shouldReturnOnlyDroppedReferencesWhenMultipleReferencesShareGenericKey")
	void shouldReturnOnlyDroppedReferencesWhenMultipleReferencesShareGenericKey() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			101, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				// three references sharing the same generic key (D,1) with mixed dropped flags
				newRef("D", 1, 4, null, true),
				newRef("D", 1, 5, null, false),
				newRef("D", 1, 6, null, true),
				newRef("E", 1, 7, null, false)
			},
			-1
		);

		final List<ReferenceContract> dropped = part.findAllReferences(
			new ReferenceKey("D", 1), Droppable::dropped
		);
		assertEquals(2, dropped.size());
		assertEquals(4, dropped.get(0).getReferenceKey().internalPrimaryKey());
		assertEquals(6, dropped.get(1).getReferenceKey().internalPrimaryKey());
	}

	@Test
	@DisplayName("shouldReturnSingleDroppedReferenceWhenExactlyOneExists")
	void shouldReturnSingleDroppedReferenceWhenExactlyOneExists() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			202, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				newRef("C", 2, 2, null, false),
				newRef("E", 1, 7, null, false),
				newRef("F", 9, 11, null, true)
			},
			-1
		);

		final List<ReferenceContract> dropped = part.findAllReferences(
			new ReferenceKey("F", 9), Droppable::dropped
		);
		assertEquals(1, dropped.size());
		assertEquals(11, dropped.getFirst().getReferenceKey().internalPrimaryKey());
	}

	@Test
	@DisplayName("shouldReturnEmptyListWhenNoDroppedReferencesExistForGenericKey")
	void shouldReturnEmptyListWhenNoDroppedReferencesExistForGenericKey() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			303, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				newRef("D", 1, 4, null, false),
				newRef("D", 1, 6, null, false),
				newRef("E", 1, 7, null, false)
			},
			-1
		);

		final List<ReferenceContract> dropped = part.findAllReferences(
			new ReferenceKey("D", 1), Droppable::dropped
		);
		assertTrue(dropped.isEmpty());
	}

	@Test
	@DisplayName("shouldReturnEmptyListWhenGenericReferenceKeyNotFound")
	void shouldReturnEmptyListWhenGenericReferenceKeyNotFound() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			404, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				newRef("D", 1, 4, null, false),
				newRef("E", 1, 7, null, true)
			},
			-1
		);

		final List<ReferenceContract> dropped = part.findAllReferences(
			new ReferenceKey("X", 99), Droppable::dropped
		);
		assertTrue(dropped.isEmpty());
	}

	@Test
	@DisplayName("shouldThrowExceptionWhenNonGenericKeyProvidedToFindDroppedReferences")
	void shouldThrowExceptionWhenNonGenericKeyProvidedToFindDroppedReferences() {
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			505, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				newRef("D", 1, 4, null, true)
			},
			-1
		);

		assertThrows(
			GenericEvitaInternalError.class,
			() -> part.findAllReferences(
				new ReferenceKey("D", 1, 4), Droppable::dropped
			)
		);
	}

	@Test
	@DisplayName("should regenerate internal primary keys when GENERATE_NEW_INTERNAL_KEY is used")
	void shouldRegenerateInternalPrimaryKeysWhenGenerateNewInternalKeyBehaviorIsUsed() {
		// Create storage part with existing references
		final io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart part = new io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart(
			606, 10,
			new Reference[]{
				newRef("B", 1, 1, null, false),
				newRef("D", 1, 4, null, false),
				newRef("E", 1, 7, null, false)
			},
			-1
		);

		// Add new references with known internal primary keys but using GENERATE_NEW_INTERNAL_KEY behavior
		// These references should get new internal primary keys even though they have known ones
		part.replaceOrAddReference(
			new ReferenceKey("A", 10, 100),
			existing -> newRef("A", 10, 100, null, false),
			() -> MissingReferenceBehavior.GENERATE_NEW_INTERNAL_KEY
		);
		part.replaceOrAddReference(
			new ReferenceKey("C", 5, 200),
			existing -> newRef("C", 5, 200, null, false),
			() -> MissingReferenceBehavior.GENERATE_NEW_INTERNAL_KEY
		);

		// Verify that before assignment, the references have their original internal keys
		assertEquals(
			100,
			part.findReferenceOrThrowException(new ReferenceKey("A", 10))
			    .getReferenceKey()
			    .internalPrimaryKey()
		);
		assertEquals(
			200,
			part.findReferenceOrThrowException(new ReferenceKey("C", 5))
			    .getReferenceKey()
			    .internalPrimaryKey()
		);

		// Assign missing IDs - this should regenerate internal keys for references marked for reassignment
		part.assignMissingIdsAndSort();

		// Verify that new internal primary keys were generated (should be 11 and 12, continuing from lastUsedPrimaryKey=10)
		final int newKeyA = part.findReferenceOrThrowException(new ReferenceKey("A", 10))
		                        .getReferenceKey()
		                        .internalPrimaryKey();
		final int newKeyC = part.findReferenceOrThrowException(new ReferenceKey("C", 5))
		                        .getReferenceKey()
		                        .internalPrimaryKey();

		// The new keys should be generated sequentially starting from 11
		assertEquals(11, newKeyA);
		assertEquals(12, newKeyC);

		// Verify lastUsedPrimaryKey was updated
		assertEquals(12, part.getLastUsedPrimaryKey());

		// Verify that the original references kept their internal keys
		assertEquals(1, part.findReferenceOrThrowException(new ReferenceKey("B", 1)).getReferenceKey().internalPrimaryKey());
		assertEquals(4, part.findReferenceOrThrowException(new ReferenceKey("D", 1)).getReferenceKey().internalPrimaryKey());
		assertEquals(7, part.findReferenceOrThrowException(new ReferenceKey("E", 1)).getReferenceKey().internalPrimaryKey());

		// Verify that all references are still properly sorted
		final ReferenceContract[] arr = part.getReferencesAsCollection().toArray(new ReferenceContract[0]);
		for (int i = 1; i < arr.length; i++) {
			assertTrue(
				ReferenceKey.FULL_COMPARATOR.compare(arr[i - 1].getReferenceKey(), arr[i].getReferenceKey()) < 0);
		}
	}

	@Nested
	@DisplayName("Replacement of a reference attribute")
	class ReferenceAttributeReplacementTest {

		/**
		 * Creates reference `A` to entity 1 holding the passed range in its attribute `range`.
		 *
		 * @param range the value of the attribute
		 * @return new reference
		 */
		@Nonnull
		private static Reference referenceWithRange(@Nonnull BigDecimalNumberRange range) {
			return new Reference(
				ReferencesBuilder.createImplicitSchema(
					mockEntitySchema(), "A", EXAMPLE_ENTITY_TYPE, Cardinality.ZERO_OR_MORE, null
				),
				1,
				new ReferenceKey("A", 1, 1),
				null,
				new ReferenceAttributes(
					mockEntitySchema(),
					Mockito.mock(ReferenceSchemaContract.class),
					List.of(new AttributeValue(1, new AttributeKey("range"), range)),
					Map.of("range", Mockito.mock(AttributeSchemaContract.class))
				),
				false
			);
		}

		/**
		 * `[1.0,2.0]` and `[10,20]` compare equal by their encoded bounds, yet a reader gets other bounds back. The
		 * part must take the new reference and become dirty, and stay clean when the very same range arrives again.
		 */
		@Test
		@DisplayName("should mark dirty when a range attribute differs only in bounds encoded to the same longs")
		void shouldMarkDirtyWhenRangeAttributeDiffersOnlyInBoundsEncodedToSameLongs() {
			final BigDecimalNumberRange oneToTwo =
				BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"));
			final ReferencesStoragePart changed =
				new ReferencesStoragePart(8, 1, new Reference[]{referenceWithRange(oneToTwo)}, -1);

			changed.replaceOrAddReference(
				new ReferenceKey("A", 1, 1),
				existing -> referenceWithRange(
					BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
				),
				() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
			);

			assertTrue(changed.isDirty());
			assertEquals(
				"[10,20]",
				String.valueOf(
					(Object) changed.findReferenceOrThrowException(new ReferenceKey("A", 1)).getAttribute("range")
				)
			);

			final ReferencesStoragePart unchanged =
				new ReferencesStoragePart(8, 1, new Reference[]{referenceWithRange(oneToTwo)}, -1);
			unchanged.replaceOrAddReference(
				new ReferenceKey("A", 1, 1),
				existing -> referenceWithRange(
					BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"))
				),
				() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
			);
			assertFalse(unchanged.isDirty());
		}
	}

	@Nested
	@DisplayName("Narrowed view refusals")
	class NarrowedViewTest {
		private static final String DECODED = "brand";
		private static final String UNDECODED = "category";

		/**
		 * Builds a part carrying only the references of the `brand` name, the shape a read narrowed by name
		 * produces. The size is the one the **whole** record occupied, which is what the narrowing promises to
		 * keep reporting.
		 */
		@Nonnull
		private static ReferencesStoragePart narrowedPart() {
			return new ReferencesStoragePart(
				1, 2,
				new Reference[]{
					newRef(DECODED, 100, 1, group(900), false),
					newRef(DECODED, 101, 2, group(901), false)
				},
				512,
				ReferenceDecodeCoverage.ofNames(Set.of(DECODED))
			);
		}

		/**
		 * The same references, but carrying the entity's complete reference set - the counterfactual every refusal
		 * below is measured against.
		 */
		@Nonnull
		private static ReferencesStoragePart completePart() {
			return new ReferencesStoragePart(
				1, 2,
				new Reference[]{
					newRef(DECODED, 100, 1, group(900), false),
					newRef(DECODED, 101, 2, group(901), false)
				},
				512
			);
		}

		@Test
		@DisplayName("reports itself incomplete and names what it carries")
		void shouldReportItselfIncomplete() {
			final ReferencesStoragePart narrowed = narrowedPart();
			assertFalse(narrowed.isComplete());
			assertEquals(Set.of(DECODED), narrowed.getDecodeCoverage().getNamesDecodedWhole());

			final ReferencesStoragePart complete = completePart();
			assertTrue(complete.isComplete());
			assertNull(complete.getDecodeCoverage());
		}

		@Test
		@DisplayName("answers normally about a reference name it did decode")
		void shouldAnswerAboutDecodedReferenceName() {
			// a guard that rejects too much turns the optimisation into an outage - everything the narrowing kept
			// must stay as answerable as it was before
			final ReferencesStoragePart narrowed = narrowedPart();

			assertArrayEquals(new int[]{100, 101}, narrowed.getReferencedIds(DECODED));
			assertTrue(narrowed.contains(new ReferenceKey(DECODED, 100, 1)));
			assertTrue(narrowed.findReference(new ReferenceKey(DECODED, 100, 1)).isPresent());
		}

		@Test
		@DisplayName("refuses questions that span every reference name")
		void shouldRefuseWholePartQuestions() {
			// both of these are called exclusively from the write path, so a failure here is the alarm that says
			// a narrowed part escaped the read path
			final ReferencesStoragePart narrowed = narrowedPart();

			assertThrows(GenericEvitaInternalError.class, narrowed::isEmpty);
			assertThrows(GenericEvitaInternalError.class, () -> narrowed.isLocalePresent(Locale.ENGLISH));
			assertThrows(GenericEvitaInternalError.class, narrowed::assignMissingIdsAndSort);
		}

		@Test
		@DisplayName("refuses to be modified")
		void shouldRefuseModification() {
			final ReferencesStoragePart narrowed = narrowedPart();

			assertThrows(
				GenericEvitaInternalError.class,
				() -> narrowed.replaceOrAddReference(
					new ReferenceKey(DECODED, 100, 1),
					UnaryOperator.identity(),
					() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
				)
			);
		}

		@Test
		@DisplayName("refuses questions about a reference name it did not decode")
		void shouldRefuseQuestionsAboutUndecodedReferenceName() {
			final ReferencesStoragePart narrowed = narrowedPart();

			assertThrows(GenericEvitaInternalError.class, () -> narrowed.getReferencedIds(UNDECODED));
			assertThrows(
				GenericEvitaInternalError.class,
				() -> narrowed.contains(new ReferenceKey(UNDECODED, 100, 1))
			);
			assertThrows(
				GenericEvitaInternalError.class,
				() -> narrowed.findReference(new ReferenceKey(UNDECODED, 100, 1))
			);
			assertThrows(
				GenericEvitaInternalError.class,
				() -> narrowed.findReferencesOrThrowException(new ReferenceKey(UNDECODED, 100))
			);
			assertThrows(
				GenericEvitaInternalError.class,
				() -> narrowed.findAllReferences(new ReferenceKey(UNDECODED, 100), Droppable::exists)
			);
		}

		@Test
		@DisplayName("hands over what it carries through the unguarded accessors")
		void shouldExposeNarrowedReferencesThroughUnguardedAccessors() {
			// entity composition reads the array itself and must keep working - a well meant guard here would break
			// every narrowed read
			final ReferencesStoragePart narrowed = narrowedPart();

			assertEquals(2, narrowed.getReferences().length);
			final Collection<ReferenceContract> asCollection = narrowed.getReferencesAsCollection();
			assertEquals(2, asCollection.size());
			assertEquals(512, narrowed.sizeInBytes().orElse(-1));
		}
	}

	@Nested
	@DisplayName("Start of the references to one target")
	class ReferenceGroupStartTest {

		/**
		 * Finds the first index of the run for a name and target, or the insertion point when the run is absent,
		 * in a sorted part with several internal keys per target, gaps between targets and names, and a row at the
		 * largest possible target.
		 *
		 * @param referenceName the searched reference name
		 * @param targetPrimaryKey the searched target
		 * @param expectedStart the expected start or insertion point
		 * @param description what the case exercises
		 */
		@ParameterizedTest(name = "{3}")
		@DisplayName("finds the first row of a target or the point where it would be inserted")
		@CsvSource({
			"A, 1, 0, the first run of the array",
			"A, 2, 1, the first of several internal keys of one target",
			"A, 3, 4, the last target of a name",
			"A, 0, 0, an absent target before the first one",
			"A, 4, 5, an absent target after the last one of its name",
			"B, 2, 5, the same target under another name",
			"0, 2, 0, an absent name before all names",
			"AA, 2, 5, an absent name between two names",
			"C, 2, 6, an absent target before the largest one",
			"C, 2147483647, 6, the largest possible target",
			"D, 1, 7, an absent name after all names"
		})
		void shouldFindStartOfReferencesToOneTarget(
			@Nonnull String referenceName, int targetPrimaryKey, int expectedStart, @Nonnull String description
		) {
			final ReferencesStoragePart part = new ReferencesStoragePart(
				1, 7,
				new Reference[]{
					InternalPrimaryKeyExhaustionTest.realRef("A", 1, 1),
					InternalPrimaryKeyExhaustionTest.realRef("A", 2, 2),
					InternalPrimaryKeyExhaustionTest.realRef("A", 2, 3),
					InternalPrimaryKeyExhaustionTest.realRef("A", 2, 4),
					InternalPrimaryKeyExhaustionTest.realRef("A", 3, 5),
					InternalPrimaryKeyExhaustionTest.realRef("B", 2, 6),
					InternalPrimaryKeyExhaustionTest.realRef("C", Integer.MAX_VALUE, 7)
				},
				-1
			);

			assertEquals(expectedStart, part.findReferenceGroupStart(referenceName, targetPrimaryKey));
		}

		@Test
		@DisplayName("an empty part starts every run at zero")
		void shouldStartAtZeroInEmptyPart() {
			final ReferencesStoragePart part = new ReferencesStoragePart(1, 0, new Reference[0], -1);

			assertEquals(0, part.findReferenceGroupStart("A", 1));
		}
	}

	@Nested
	@DisplayName("Internal primary key exhaustion")
	class InternalPrimaryKeyExhaustionTest {
		private static final int LAST_KEY = Integer.MAX_VALUE;

		/**
		 * Includes the maximum target and internal key in the range for its reference name, whether the row is
		 * followed by another name, ends the array, or follows a lower name.
		 */
		@Test
		@DisplayName("a reference name includes the row at the largest possible key")
		void shouldIncludeMaximumReferenceKeyInNameRange() {
			final Reference largest = realRef("A", LAST_KEY, LAST_KEY);

			assertArrayEquals(new int[]{LAST_KEY}, referencedIdsOfA(largest, realRef("B", 1, 1)));
			assertArrayEquals(new int[]{LAST_KEY}, referencedIdsOfA(largest));
			assertArrayEquals(new int[]{LAST_KEY}, referencedIdsOfA(realRef("0", LAST_KEY, LAST_KEY - 1), largest));
		}

		/**
		 * Returns the targets of reference name `A` in a part holding the passed sorted references.
		 *
		 * @param references the references in their sorted order
		 * @return the referenced primary keys of name `A`
		 */
		@Nonnull
		private static int[] referencedIdsOfA(@Nonnull Reference... references) {
			return new ReferencesStoragePart(1, LAST_KEY, references, -1).getReferencedIds("A");
		}

		/**
		 * Builds a reference from real schema objects - the entity schema the engine builds for a collection that
		 * declares nothing, and the implicit reference schema the builders derive from it.
		 *
		 * @param referenceName the reference name
		 * @param primaryKey    the referenced entity primary key
		 * @param internalPk    the internal primary key, negative for a reference that has none yet
		 * @return the reference
		 */
		@Nonnull
		private static Reference realRef(@Nonnull String referenceName, int primaryKey, int internalPk) {
			final EntitySchema schema = EntitySchema._internalBuild(EXAMPLE_ENTITY_TYPE);
			return new Reference(
				schema,
				ReferencesBuilder.createImplicitSchema(
					schema, referenceName, EXAMPLE_ENTITY_TYPE, Cardinality.ZERO_OR_MORE, null
				),
				1,
				new ReferenceKey(referenceName, primaryKey, internalPk),
				null,
				false
			);
		}

		/**
		 * Adds a reference that has no internal primary key yet.
		 *
		 * @param part          the storage part
		 * @param referenceName the reference name
		 * @param internalPk    the negative placeholder key
		 */
		private static void addNew(@Nonnull ReferencesStoragePart part, @Nonnull String referenceName, int internalPk) {
			part.replaceOrAddReference(
				new ReferenceKey(referenceName, 1, internalPk),
				existing -> realRef(referenceName, 1, internalPk),
				() -> MissingReferenceBehavior.ACCEPT_INTERNAL_KEY
			);
		}

		/**
		 * Returns the internal primary keys of the part's references in their order.
		 *
		 * @param part the storage part
		 * @return the internal primary keys
		 */
		@Nonnull
		private static int[] internalPrimaryKeysOf(@Nonnull ReferencesStoragePart part) {
			return part.getReferencesAsCollection()
				.stream()
				.mapToInt(it -> it.getReferenceKey().internalPrimaryKey())
				.toArray();
		}

		/**
		 * Asserts the assignment is refused with an identifier overflow that tells the client what helps.
		 *
		 * @param part the storage part
		 */
		private static void assertRefused(@Nonnull ReferencesStoragePart part) {
			final IdentifierOverflowException exception = assertThrows(
				IdentifierOverflowException.class, part::assignMissingIdsAndSort
			);
			assertTrue(
				exception.getPrivateMessage().contains("entity with primary key 7") &&
					exception.getPrivateMessage().contains(String.valueOf(LAST_KEY)),
				"The private message must name the entity and the position: " + exception.getPrivateMessage()
			);
			final String publicMessage = exception.getPublicMessage();
			assertTrue(
				publicMessage.contains("internal primary keys of the references of the entity with primary key 7") &&
					publicMessage.contains("a restart does not help") &&
					publicMessage.contains("remove the entity and insert it again"),
				"The public message must name the id space and the remedy: " + publicMessage
			);
		}

		@Test
		@DisplayName("hands out the last key, then refuses a new reference without renumbering anything")
		void shouldHandOutTheLastKeyAndRefuseTheNext() {
			// restored just below the limit through the constructor the deserializer uses
			final ReferencesStoragePart part = new ReferencesStoragePart(
				7, LAST_KEY - 2, new Reference[]{realRef("A", 1, LAST_KEY - 2)}, 128
			);
			addNew(part, "B", -1);
			addNew(part, "C", -2);
			assertEquals(2, part.assignMissingIdsAndSort().size());
			assertArrayEquals(new int[]{LAST_KEY - 2, LAST_KEY - 1, LAST_KEY}, internalPrimaryKeysOf(part));
			assertEquals(LAST_KEY, part.getLastUsedPrimaryKey());

			addNew(part, "D", -3);
			assertRefused(part);

			// nothing was renumbered, the new reference still waits for its key, and it stays refused
			assertArrayEquals(new int[]{LAST_KEY - 2, LAST_KEY - 1, LAST_KEY, -3}, internalPrimaryKeysOf(part));
			assertEquals(LAST_KEY, part.getLastUsedPrimaryKey());
			assertRefused(part);
		}

		@Test
		@DisplayName("refuses before the first key when fewer keys are left than references need")
		void shouldRefuseBeforeTheFirstKeyWhenTooFewAreLeft() {
			final ReferencesStoragePart part = new ReferencesStoragePart(
				7, LAST_KEY - 1, new Reference[]{realRef("A", 1, LAST_KEY - 1)}, 128
			);
			addNew(part, "B", -1);
			addNew(part, "C", -2);

			// one key is left for two references - neither of them may get it
			assertRefused(part);
			assertArrayEquals(new int[]{LAST_KEY - 1, -1, -2}, internalPrimaryKeysOf(part));
			assertEquals(LAST_KEY - 1, part.getLastUsedPrimaryKey());
		}
	}

}
