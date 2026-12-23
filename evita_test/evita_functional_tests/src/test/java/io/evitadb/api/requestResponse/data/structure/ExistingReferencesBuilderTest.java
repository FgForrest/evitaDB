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

package io.evitadb.api.requestResponse.data.structure;

import io.evitadb.api.exception.InvalidDataTypeMutationException;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException;
import io.evitadb.api.exception.ReferenceCardinalityViolatedException;
import io.evitadb.api.exception.ReferenceNotKnownException;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceEditor.ReferenceBuilder;
import io.evitadb.api.requestResponse.data.ReferenceContract.GroupEntityReference;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.ApplyDeltaAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceContractSerializablePredicate;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.builder.InternalEntitySchemaBuilder;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.DataChunk;
import io.evitadb.utils.Functions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetch;
import static io.evitadb.api.query.QueryConstraints.referenceContentAllWithAttributes;
import static io.evitadb.api.query.QueryConstraints.require;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link ExistingReferencesBuilder} verifying
 * construction, querying, mutation, change set generation,
 * cardinality management and identity semantics when modifying
 * an existing set of references.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@DisplayName("ExistingReferencesBuilder")
@Tag(CONTRACT)
@Tag(QUERY)
@Tag(REFERENCE)
class ExistingReferencesBuilderTest extends AbstractBuilderTest {

	private static final String STORE = "store";
	private static final String BRAND = "brand";
	private static final String GROUP = "group";
	private static final String CATEGORY = "category";
	private static final String COUNTRY = "country";

	/**
	 * Builds an entity schema with store (ZERO_OR_MORE), brand
	 * (ZERO_OR_MORE_WITH_DUPLICATES with "country" attribute),
	 * and category (ZERO_OR_MORE with group type "group").
	 */
	@Nonnull
	private static EntitySchemaContract
	createSchemaWithReferences() {
		return new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA, PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				STORE, STORE, Cardinality.ZERO_OR_MORE,
				r -> {}
			)
			.withReferenceToEntity(
				BRAND, BRAND, Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				r -> r.withAttribute(
					COUNTRY, String.class,
					AttributeSchemaEditor::representative
				)
			)
			.withReferenceToEntity(
				CATEGORY, CATEGORY, Cardinality.ZERO_OR_MORE,
				r -> r.withGroupType(GROUP)
			)
			.toInstance();
	}

	/**
	 * Builds an entity schema with store reference having
	 * ZERO_OR_ONE cardinality and all evolution modes enabled.
	 */
	@Nonnull
	private static EntitySchemaContract
	createSchemaWithSingleRef() {
		return new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA, PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				STORE, STORE, Cardinality.ZERO_OR_ONE,
				r -> {}
			)
			.toInstance();
	}

	/**
	 * Builds an entity schema with ZERO_OR_ONE cardinality on
	 * store reference and strict schema verification (no
	 * cardinality evolution).
	 */
	@Nonnull
	private static EntitySchemaContract
	createSchemaWithStrictCardinality() {
		return new InternalEntitySchemaBuilder(
			CATALOG_SCHEMA, PRODUCT_SCHEMA
		)
			.withReferenceToEntity(
				STORE, STORE, Cardinality.ZERO_OR_ONE,
				r -> {}
			)
			.verifySchemaStrictly()
			.toInstance();
	}

	/**
	 * Creates initial {@link References} via
	 * {@link InitialReferencesBuilder} populated with:
	 * - store/1, store/2
	 * - brand/1 x2 with different country values
	 * - category/1 with group (group, 100)
	 */
	@Nonnull
	private static References createBaseReferences(
		@Nonnull EntitySchemaContract schema
	) {
		final InitialReferencesBuilder builder = new InitialReferencesBuilder(schema);
		builder.setReference(STORE, 1);
		builder.setReference(STORE, 2);
		builder.setOrUpdateReference(
			BRAND, 1, Functions.alwaysFalse(),
			ref -> ref.setAttribute(COUNTRY, "CZ")
		);
		builder.setOrUpdateReference(
			BRAND, 1, Functions.alwaysFalse(),
			ref -> ref.setAttribute(COUNTRY, "DE")
		);
		builder.setReference(
			CATEGORY, 1,
			ref -> ref.setGroup(GROUP, 100)
		);
		return builder.build();
	}

	/**
	 * Creates an {@link ExistingReferencesBuilder} wrapping
	 * pre-built base references with the DEFAULT_INSTANCE
	 * predicate and a no-op rich reference fetcher.
	 */
	@Nonnull
	private static ExistingReferencesBuilder createBuilder(
		@Nonnull EntitySchemaContract schema,
		@Nonnull References baseReferences
	) {
		return new ExistingReferencesBuilder(
			schema,
			baseReferences,
			ReferenceContractSerializablePredicate
				.DEFAULT_INSTANCE,
			key -> Optional.empty()
		);
	}

	/**
	 * Convenience method that creates the schema, base
	 * references and builder in one call.
	 */
	@Nonnull
	private static ExistingReferencesBuilder
	createDefaultBuilder() {
		final EntitySchemaContract schema = createSchemaWithReferences();
		final References base = createBaseReferences(schema);
		return createBuilder(schema, base);
	}

	@Nested
	@DisplayName("Construction and initialization")
	class ConstructionTest {

		@Test
		@DisplayName("should create builder wrapping base refs")
		void shouldCreateBuilderWrappingBaseReferences() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			assertNotNull(builder);
			assertFalse(builder.getReferences().isEmpty());
		}

		@Test
		@DisplayName(
			"should report correct reference count"
		)
		void shouldReportCorrectReferenceCount() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			// store/1, store/2, brand/1 x2, category/1
			assertEquals(
				5, builder.getReferences().size()
			);
		}

		@Test
		@DisplayName(
			"should report references available"
		)
		void shouldReportReferencesAvailable() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			assertTrue(builder.referencesAvailable());
			assertTrue(builder.referencesAvailable(STORE));
			assertTrue(builder.referencesAvailable(BRAND));
		}

		@Test
		@DisplayName(
			"should return correct reference names"
		)
		void shouldReturnCorrectReferenceNames() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final Set<String> names = builder.getReferenceNames();
			assertTrue(names.contains(STORE));
			assertTrue(names.contains(BRAND));
			assertTrue(names.contains(CATEGORY));
			assertEquals(3, names.size());
		}
	}

	@Nested
	@DisplayName("Querying references")
	class QueryingReferencesTest {

		@Test
		@DisplayName("should return all references")
		void shouldReturnAllReferences() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final Collection<ReferenceContract> all = builder.getReferences();
			assertEquals(5, all.size());
		}

		@Test
		@DisplayName(
			"should return 2 store references by name"
		)
		void shouldReturnStoreReferencesByName() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final Collection<ReferenceContract> stores = builder.getReferences(STORE);
			assertEquals(2, stores.size());
		}

		@Test
		@DisplayName(
			"should return reference by name and id"
		)
		void shouldReturnReferenceByNameAndId() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final Optional<ReferenceContract> ref = builder.getReference(STORE, 1);
			assertTrue(ref.isPresent());
			assertEquals(1, ref.get().getReferencedPrimaryKey());
		}

		@Test
		@DisplayName(
			"should return reference by ReferenceKey"
		)
		void shouldReturnReferenceByReferenceKey() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final ReferenceContract storeRef = builder.getReferences(STORE).iterator().next();
			final ReferenceKey key = storeRef.getReferenceKey();

			final Optional<ReferenceContract> ref = builder.getReference(key);
			assertTrue(ref.isPresent());
			assertEquals(STORE, ref.get().getReferenceName());
		}

		@Test
		@DisplayName(
			"should throw when getting duplicate-allowing "
				+ "reference via getReference(name, id)"
		)
		void shouldThrowOnDuplicateReferenceAccess() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			assertThrows(
				ReferenceAllowsDuplicatesException.class,
				() -> builder.getReference(BRAND, 1)
			);
		}

		@Test
		@DisplayName(
			"should return 2 duplicates via "
				+ "getReferences(key)"
		)
		void shouldReturnAllDuplicateReferences() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final ReferenceKey key = new ReferenceKey(BRAND, 1);
			final List<ReferenceContract> refs = builder.getReferences(key);
			assertEquals(2, refs.size());
		}

		@Test
		@DisplayName(
			"should return correct reference chunk"
		)
		void shouldReturnReferenceChunk() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final DataChunk<ReferenceContract> chunk = builder.getReferenceChunk(STORE);
			assertNotNull(chunk);
			assertEquals(2, chunk.getTotalRecordCount());
		}

		@Test
		@DisplayName(
			"should return empty when ref id not found"
		)
		void shouldReturnEmptyForNonExistentReference() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final Optional<ReferenceContract> ref = builder.getReference(STORE, 999);
			assertTrue(ref.isEmpty());
		}
	}

	@Nested
	@DisplayName("Setting references")
	class SettingReferencesTest {

		@Test
		@DisplayName("should add new store reference")
		void shouldAddNewStoreReference() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			builder.setReference(STORE, 3);

			final Collection<ReferenceContract> stores = builder.getReferences(STORE);
			assertEquals(3, stores.size());
		}

		@Test
		@DisplayName(
			"should set reference with consumer"
		)
		void shouldSetReferenceWithConsumer() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			builder.setReference(
				STORE, 3,
				ref -> ref.setAttribute("priority", 5)
			);

			assertEquals( 3, builder.getReferences(STORE).size());
		}

		@Test
		@DisplayName(
			"should set reference with entity type "
				+ "and cardinality"
		)
		void shouldSetReferenceWithEntityTypeAndCardinality() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			builder.setReference(
				CATEGORY, CATEGORY,
				Cardinality.ZERO_OR_MORE, 2
			);

			assertEquals(2, builder.getReferences(CATEGORY).size());
		}

		@Test
		@DisplayName("should overwrite existing store reference")
		void shouldOverwriteExistingStoreReference() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			// overwrite store/1 with consumer
			builder.setReference(
				STORE, 1,
				ref -> ref.setAttribute("priority", 42)
			);

			// count should remain the same
			assertEquals( 2, builder.getReferences(STORE).size());
		}

		@Test
		@DisplayName("should throw for unknown reference type on strict schema")
		void shouldThrowForUnknownReferenceOnStrictSchema() {
			final EntitySchemaContract schema = createSchemaWithStrictCardinality();
			final InitialReferencesBuilder init = new InitialReferencesBuilder(schema);
			init.setReference(STORE, 1);
			final References base = init.build();

			final ExistingReferencesBuilder builder = createBuilder(schema, base);

			assertThrows(
				ReferenceNotKnownException.class,
				() -> builder.setReference("unknown", 1)
			);
		}

		@Test
		@DisplayName("should throw ReferenceAllowsDuplicates for brand via setReference")
		void shouldThrowForDuplicateAllowingRef() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			assertThrows(
				ReferenceAllowsDuplicatesException.class,
				() -> builder.setReference(BRAND, 1)
			);
		}
	}

	@Nested
	@DisplayName("Updating references")
	class UpdatingReferencesTest {

		/** Creates an editor over a stored row with an ordinary attribute, a localized attribute and a group. */
		@Nonnull
		private ExistingReferencesBuilder createEditorWithStoredValues() {
			final EntitySchemaContract schema = new InternalEntitySchemaBuilder(CATALOG_SCHEMA, PRODUCT_SCHEMA)
				.withLocale(Locale.ENGLISH)
				.withReferenceTo(STORE, STORE, Cardinality.ZERO_OR_MORE, ref -> ref
					.withGroupType(GROUP)
					.withAttribute("priority", Integer.class)
					.withAttribute("label", String.class, attr -> attr.localized()))
				.toInstance();
			final InitialReferencesBuilder base = new InitialReferencesBuilder(schema);
			base.setReference(STORE, 1, ref ->
				ref.setAttribute("priority", 0).setAttribute("label", Locale.ENGLISH, "original").setGroup(10));
			return createBuilder(schema, base.build());
		}

		/** Verifies that a second update can restore the stored value. */
		@Test
		@DisplayName("Restores the stored attribute value after an earlier update")
		void shouldRestoreStoredValueWhenUpdatedTwice() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 1));
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 0));

			assertEquals(0, builder.getReference(STORE, 1).orElseThrow().getAttribute("priority", Integer.class));
			assertEquals(0, builder.buildChangeSet().count());
		}

		/** Verifies that an inserted row is visible to an update in the same edit. */
		@Test
		@DisplayName("Updates a row added during the current edit")
		void shouldUpdateRowWhenAddedInSameEdit() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.setReference(STORE, 2, ref -> ref.setAttribute("priority", 1));
			builder.updateReference(STORE, 2, ref -> ref.setAttribute("priority", 2));

			assertEquals(2, builder.getReference(STORE, 2).orElseThrow().getAttribute("priority", Integer.class));
		}

		/** Verifies that update-only ignores a row removed by an earlier call. */
		@Test
		@DisplayName("Keeps a removed row absent when asked to update it")
		void shouldIgnoreUpdateWhenRowWasRemoved() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.removeReference(STORE, 1);
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 1));

			assertTrue(builder.getReferences(STORE, 1).isEmpty());
		}

		/** Verifies that a removed row and its replacement do not count as two live rows. */
		@Test
		@DisplayName("Updates the sole replacement after a remove and insert")
		void shouldUpdateReplacementWhenStoredRowWasRemoved() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();
			builder.removeReference(STORE, 1);
			builder.setOrUpdateReference(STORE, 1, Functions.alwaysTrue(), ref -> ref.setAttribute("priority", 1));
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 2));

			final List<ReferenceContract> references = builder.getReferences(STORE, 1);
			assertEquals(1, references.size());
			assertEquals(2, references.get(0).getAttribute("priority", Integer.class));
		}

		/** Verifies that restoring a value through a filtered update clears its pending mutation. */
		@Test
		@DisplayName("Clears the pending attribute change when a filtered update restores the value")
		void shouldClearPendingChangeWhenFilteredUpdateRestoresStoredValue() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReferences(Functions.alwaysTrue(), ref -> ref.setAttribute("priority", 1));
			builder.updateReferences(
				ref -> Integer.valueOf(1).equals(ref.getAttribute("priority", Integer.class)),
				ref -> ref.setAttribute("priority", 0)
			);

			assertPriority(0, builder);
			assertEquals(0, builder.buildChangeSet().count());
		}

		/** Verifies that assigning the original group cancels the previous group assignment. */
		@Test
		@DisplayName("Restores the stored group after an earlier group update")
		void shouldRestoreStoredGroupWhenUpdatedTwice() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReference(STORE, 1, ref -> ref.setGroup(20));
			builder.updateReference(STORE, 1, ref -> ref.setGroup(10));

			assertEquals(10, builder.getReference(STORE, 1).orElseThrow().getGroup().orElseThrow().getPrimaryKey());
			assertEquals(0, builder.buildChangeSet().count());
		}

		/**
		 * Removes a stored group that was reassigned earlier in the edit.
		 *
		 * @param filtered whether to use the bulk editor
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Removes the stored group after a pending reassignment")
		void shouldRemoveStoredGroupAfterReassignment(boolean filtered) {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReference(STORE, 1, ref -> ref.setGroup(20));
			if (filtered) {
				builder.updateReferences(Functions.alwaysTrue(), ReferenceBuilder::removeGroup);
			} else {
				builder.setOrUpdateReference(STORE, 1, Functions.alwaysTrue(), ReferenceBuilder::removeGroup);
			}

			assertTrue(builder.getReference(STORE, 1).orElseThrow().getGroup().isEmpty());
		}

		/** Takes back a group assigned earlier in the edit to a row that is stored without one. */
		@Test
		@DisplayName("Keeps a row without a group when a pending assignment is removed")
		void shouldLeaveNoChangeWhenGroupAssignedInSameEditIsRemoved() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReference(STORE, 1, ReferenceBuilder::removeGroup);
			final ExistingReferencesBuilder groupless = createBuilder(builder.getSchema(), builder.build());
			groupless.updateReferences(Functions.alwaysTrue(), ref -> ref.setGroup(20));
			groupless.updateReferences(Functions.alwaysTrue(), ReferenceBuilder::removeGroup);

			assertTrue(groupless.getReference(STORE, 1).orElseThrow().getGroup().isEmpty());
			assertEquals(0, groupless.buildChangeSet().count());
		}

		/**
		 * Applies a delta to the pending value on a stored row.
		 *
		 * @param filtered whether to use the bulk editor
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Applies a delta to a pending reference attribute")
		void shouldApplyDeltaToPendingAttribute(boolean filtered) {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			final ApplyDeltaAttributeMutation<Integer> delta = new ApplyDeltaAttributeMutation<>("priority", 2);
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 10));
			final Consumer<ReferenceBuilder> applyDelta = ref -> ref.mutateAttribute(delta);
			if (filtered) {
				builder.updateReferences(Functions.alwaysTrue(), applyDelta);
			} else {
				builder.setOrUpdateReference(STORE, 1, Functions.alwaysTrue(), applyDelta);
			}

			assertEquals(12, builder.getReference(STORE, 1).orElseThrow().getAttribute("priority", Integer.class));
			final ReferenceAttributeMutation change = builder.buildChangeSet()
				.filter(ReferenceAttributeMutation.class::isInstance)
				.map(ReferenceAttributeMutation.class::cast)
				.findFirst()
				.orElseThrow();
			assertEquals(12, assertInstanceOf(UpsertAttributeMutation.class, change.getAttributeMutation())
				.getAttributeValue());
		}

		/** A later update can load the pending group removal and edit an unrelated attribute. */
		@Test
		@DisplayName("Retains a group removal when a later update sets an attribute")
		void shouldKeepGroupRemovalWhenLaterUpdateSetsAttribute() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReference(STORE, 1, ReferenceBuilder::removeGroup);
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 20));

			final ReferenceContract reference = builder.getReference(STORE, 1).orElseThrow();
			assertTrue(reference.getGroup().isEmpty());
			assertEquals(20, reference.getAttribute("priority", Integer.class));
		}

		/** Two editors of one row hand over their changes in turns, and the later write of each value wins. */
		@Test
		@DisplayName("Keeps the value written last when two editors of one row hand over in turns")
		void shouldKeepValueWrittenLastWhenTwoEditorsHandOverInTurns() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			final ReferenceContract stored = builder.getReference(STORE, 1).orElseThrow();
			final ExistingReferenceBuilder first = new ExistingReferenceBuilder(
				stored, builder.getSchema(), new HashMap<>()
			);
			final ExistingReferenceBuilder second = new ExistingReferenceBuilder(
				stored, builder.getSchema(), new HashMap<>()
			);
			first.setAttribute("priority", 20);
			builder.addOrReplaceReferenceMutations(first, false);
			second.setAttribute("priority", 30);
			builder.addOrReplaceReferenceMutations(second, false);
			first.setGroup(20);
			builder.addOrReplaceReferenceMutations(first, false);
			builder.addOrReplaceReferenceMutations(first, false);
			assertPriority(30, builder);
			assertEquals(20, builder.getReference(STORE, 1).orElseThrow().getGroup().orElseThrow().getPrimaryKey());

			first.setAttribute("priority", 40);
			builder.addOrReplaceReferenceMutations(first, false);
			assertPriority(40, builder);

			// an equal value of the other editor is not the contribution of the first one
			first.setAttribute("priority", 0);
			second.setAttribute("priority", 40);
			builder.addOrReplaceReferenceMutations(second, false);
			builder.addOrReplaceReferenceMutations(first, false);
			assertPriority(40, builder);
		}

		/** Restoring a value from a distinct copy of the stored row needs no pending mutation. */
		@Test
		@DisplayName("Withdraws a change when a different instance has the same stored value")
		void shouldWithdrawChangeWhenStoredReferenceIsADifferentInstance() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			final ReferenceContract copy = createEditorWithStoredValues().getReference(STORE, 1).orElseThrow();
			assertNotSame(builder.getReference(STORE, 1).orElseThrow(), copy);
			final ExistingReferenceBuilder editor = new ExistingReferenceBuilder(
				copy, builder.getSchema(), new HashMap<>()
			);
			editor.setAttribute("priority", 20);
			builder.addOrReplaceReferenceMutations(editor, false);
			assertPriority(20, builder);

			editor.setAttribute("priority", 0);
			builder.addOrReplaceReferenceMutations(editor, false);
			assertPriority(0, builder);
			assertEquals(0, builder.buildChangeSet().count());
		}

		/** An editor opened before the row was removed must not bring the row back. */
		@Test
		@DisplayName("Keeps a removed row absent when an older editor hands over its changes again")
		void shouldKeepRowRemovedWhenOlderEditorHandsOverAgain() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			final ExistingReferenceBuilder editor = new ExistingReferenceBuilder(
				builder.getReference(STORE, 1).orElseThrow(), builder.getSchema(), new HashMap<>()
			);
			editor.setAttribute("priority", 20);
			builder.addOrReplaceReferenceMutations(editor, false);
			builder.removeReference(STORE, 1);
			builder.addOrReplaceReferenceMutations(editor, false);

			assertTrue(builder.getReferences(STORE, 1).isEmpty());
		}

		/**
		 * Verifies that the methods for a single row refuse a target with several rows before changing anything.
		 *
		 * @param addedRows the number of rows added next to the stored one
		 */
		@ParameterizedTest
		@ValueSource(ints = {1, 2})
		@DisplayName("Refuses to replace or update one row when the target has several")
		void shouldRefuseSingleRowEditWhenTargetHasSeveralRows(int addedRows) {
			final EntitySchemaContract schema = new InternalEntitySchemaBuilder(CATALOG_SCHEMA, PRODUCT_SCHEMA)
				.withReferenceTo(STORE, STORE, Cardinality.ZERO_OR_MORE, ref -> ref.withAttribute(
					"priority", Integer.class, AttributeSchemaEditor::representative
				))
				.toInstance();
			final InitialReferencesBuilder base = new InitialReferencesBuilder(schema);
			base.setReference(STORE, 1, ref -> ref.setAttribute("priority", 0));
			final ExistingReferencesBuilder builder = createBuilder(schema, base.build());
			for (int i = 1; i <= addedRows; i++) {
				final int priority = i;
				builder.setOrUpdateReference(
					STORE, 1, Functions.alwaysFalse(), ref -> ref.setAttribute("priority", priority)
				);
			}
			assertThrows(
				ReferenceAllowsDuplicatesException.class,
				() -> builder.setReference(STORE, 1, ref -> ref.setAttribute("priority", 40))
			);
			assertThrows(
				ReferenceAllowsDuplicatesException.class,
				() -> builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 40))
			);
			assertEquals(addedRows + 1, builder.getReferences(STORE, 1).size());
		}

		/** Two deltas of one attribute stay relative when a bulk update changes something else. */
		@Test
		@DisplayName("Keeps pending deltas when a filtered update changes another attribute")
		void shouldKeepPendingDeltasWhenFilteredUpdateChangesAnotherAttribute() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			final ReferenceKey key = builder.getReference(STORE, 1).orElseThrow().getReferenceKey();
			builder.mutateReference(new ReferenceAttributeMutation(
				key, new ApplyDeltaAttributeMutation<>("priority", 5)
			));
			builder.mutateReference(new ReferenceAttributeMutation(
				key, new ApplyDeltaAttributeMutation<>("priority", 2)
			));
			builder.updateReferences(
				Functions.alwaysTrue(), ref -> ref.setAttribute("label", Locale.ENGLISH, "edited")
			);

			assertPriority(7, builder);
			assertEquals(
				2,
				builder.buildChangeSet()
					.filter(it -> it instanceof ReferenceAttributeMutation ram &&
						ram.getAttributeMutation() instanceof ApplyDeltaAttributeMutation<?>)
					.count()
			);
		}

		/** An editor opened on a pending value writes that value back after it was replaced by its own change. */
		@Test
		@DisplayName("Keeps a pending value that an editor changes and sets back")
		void shouldKeepPendingValueWhenEditorSetsItBack() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			final ExistingReferenceBuilder first = new ExistingReferenceBuilder(
				builder.getReference(STORE, 1).orElseThrow(), builder.getSchema(), new HashMap<>()
			);
			first.setAttribute("priority", 20).setAttribute("label", Locale.ENGLISH, "edited");
			builder.addOrReplaceReferenceMutations(first, false);
			final ExistingReferenceBuilder second = new ExistingReferenceBuilder(
				builder.getReference(STORE, 1).orElseThrow(), builder.getSchema(), new HashMap<>()
			);
			second.setAttribute("priority", 30);
			builder.addOrReplaceReferenceMutations(second, false);
			second.setAttribute("priority", 20);
			builder.addOrReplaceReferenceMutations(second, false);
			builder.addOrReplaceReferenceMutations(first, false);

			assertPriority(20, builder);
			assertEquals(
				"edited", builder.getReference(STORE, 1).orElseThrow().getAttribute("label", Locale.ENGLISH)
			);
		}

		/** The consumer of a bulk update changes the same row through the builder itself. */
		@Test
		@DisplayName("Keeps the change made inside the consumer of a filtered update")
		void shouldKeepChangeMadeInsideConsumerOfFilteredUpdate() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 1));
			builder.updateReferences(Functions.alwaysTrue(), ref -> {
				builder.updateReference(STORE, 1, nested -> nested.setAttribute("priority", 2));
				ref.setAttribute("label", Locale.ENGLISH, "edited");
			});

			assertPriority(2, builder);
		}

		/** A refused edit must leave a pending mutation without an internal id as it was. */
		@Test
		@DisplayName("Keeps a pending mutation without an internal id when the next edit fails")
		void shouldKeepMutationWithoutInternalIdWhenNextEditFails() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.mutateReference(new ReferenceAttributeMutation(
				new ReferenceKey(STORE, 1), new UpsertAttributeMutation("priority", 3)
			));
			assertThrows(
				InvalidDataTypeMutationException.class,
				() -> builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", "wrong"))
			);

			assertEquals(1, builder.buildChangeSet().count());
		}

		/**
		 * The order of an edit and of a mutation that names only the target is not known, so an update is refused.
		 * Replacing the row needs neither of them.
		 */
		@Test
		@DisplayName("Refuses to update but replaces a row with pending mutations of both kinds")
		void shouldReplaceRowWithPendingMutationsOfBothKinds() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("label", Locale.ENGLISH, "edited"));
			builder.mutateReference(new ReferenceAttributeMutation(
				new ReferenceKey(STORE, 1), new UpsertAttributeMutation("priority", 3)
			));
			assertThrows(
				ReferenceAllowsDuplicatesException.class,
				() -> builder.updateReference(STORE, 1, ref -> ref.setGroup(20))
			);
			builder.setReference(STORE, 1, ref -> ref.setAttribute("priority", 7));

			assertPriority(7, builder);
			assertNull(builder.getReference(STORE, 1).orElseThrow().getAttribute("label", Locale.ENGLISH));
			assertTrue(builder.buildChangeSet().noneMatch(RemoveReferenceMutation.class::isInstance));
		}

		/** A delta that names only the target must be applied once, however many edits follow. */
		@Test
		@DisplayName("Applies a delta without an internal id once")
		void shouldApplyDeltaWithoutInternalIdOnce() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.mutateReference(new ReferenceAttributeMutation(
				new ReferenceKey(STORE, 1), new ApplyDeltaAttributeMutation<>("priority", 2)
			));
			builder.updateReference(STORE, 1, ref -> ref.setGroup(20));
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("label", Locale.ENGLISH, "edited"));

			assertPriority(2, builder);
			assertEquals(
				1,
				builder.buildChangeSet()
					.filter(it -> it instanceof ReferenceAttributeMutation ram &&
						"priority".equals(ram.getAttributeMutation().getAttributeKey().attributeName()))
					.count()
			);
		}

		/**
		 * Applies a delta to a value of a row that is not stored yet.
		 *
		 * @param filtered whether to use the bulk editor
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Applies a delta to an attribute of a row added in the same edit")
		void shouldApplyDeltaToAddedRow(boolean filtered) {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.setReference(STORE, 2, ref -> ref.setAttribute("priority", 10));
			final Consumer<ReferenceBuilder> applyDelta = ref ->
				ref.mutateAttribute(new ApplyDeltaAttributeMutation<>("priority", 2));
			if (filtered) {
				builder.updateReferences(ref -> ref.getReferencedPrimaryKey() == 2, applyDelta);
			} else {
				builder.updateReference(STORE, 2, applyDelta);
			}

			assertEquals(12, builder.getReference(STORE, 2).orElseThrow().getAttribute("priority", Integer.class));
			assertEquals(2, builder.buildChangeSet().count());
		}

		/** Updates a row that raw mutations have removed and inserted again under its stored key. */
		@Test
		@DisplayName("Updates a stored row that was removed and inserted again")
		void shouldUpdateRowRemovedAndInsertedAgain() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			final ReferenceKey key = builder.getReference(STORE, 1).orElseThrow().getReferenceKey();
			builder.mutateReference(new RemoveReferenceMutation(key));
			builder.mutateReference(new InsertReferenceMutation(key));
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 5));

			assertPriority(5, builder);
			assertEquals(3, builder.buildChangeSet().count());
		}

		/**
		 * Checks the priority of the first store.
		 *
		 * @param expected the expected value
		 * @param builder the builder to read
		 */
		private static void assertPriority(int expected, @Nonnull ExistingReferencesBuilder builder) {
			assertEquals(
				expected, builder.getReference(STORE, 1).orElseThrow().getAttribute("priority", Integer.class)
			);
		}

		/** Verifies that an attribute removed locally can be restored to its stored value. */
		@Test
		@DisplayName("Restores an attribute removed earlier in the edit")
		void shouldRestoreStoredValueWhenAttributeWasRemoved() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReference(STORE, 1, ref -> ref.removeAttribute("priority"));
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("priority", 0));

			assertEquals(0, builder.getReference(STORE, 1).orElseThrow().getAttribute("priority", Integer.class));
		}

		/** Verifies that a localized attribute is restored using its complete key. */
		@Test
		@DisplayName("Restores the stored localized value after an earlier update")
		void shouldRestoreStoredLocalizedValueWhenUpdatedTwice() {
			final ExistingReferencesBuilder builder = createEditorWithStoredValues();
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("label", Locale.ENGLISH, "edited"));
			builder.updateReference(STORE, 1, ref -> ref.setAttribute("label", Locale.ENGLISH, "original"));

			assertEquals(
				"original", builder.getReference(STORE, 1).orElseThrow().getAttribute("label", Locale.ENGLISH)
			);
		}

		@Test
		@DisplayName("should update existing reference attributes")
		void shouldUpdateExistingReferenceAttributes() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			builder.updateReference(
				STORE, 1,
				ref -> ref.setAttribute("priority", 99)
			);

			// reference should still exist
			final Optional<ReferenceContract> ref = builder.getReference(STORE, 1);
			assertTrue(ref.isPresent());
		}

		@Test
		@DisplayName("should be no-op when updating non-existent reference")
		void shouldBeNoOpForNonExistentReference() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			// store/999 does not exist - should be no-op
			builder.updateReference(
				STORE, 999,
				ref -> ref.setAttribute("priority", 5)
			);

			// count should remain the same
			assertEquals(2, builder.getReferences(STORE).size());
		}

		@Test
		@DisplayName(
			"should update references matching predicate"
		)
		void shouldUpdateReferencesMatchingPredicate() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.updateReferences(
				ref -> ref.getReferenceName().equals(STORE)
					&& ref.getReferencedPrimaryKey() == 1,
				ref -> ref.setAttribute("priority", 5)
			);

			// still 2 store refs
			assertEquals(
				2, builder.getReferences(STORE).size()
			);
		}

		@Test
		@DisplayName(
			"should create new via setOrUpdateReference "
				+ "when filter never matches"
		)
		void shouldCreateNewViaSetOrUpdate() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.setOrUpdateReference(
				STORE, 3, Functions.alwaysFalse(),
				ref -> ref.setAttribute("priority", 10)
			);

			assertEquals(
				3, builder.getReferences(STORE).size()
			);
		}

		@Test
		@DisplayName(
			"should update existing via "
				+ "setOrUpdateReference when filter matches"
		)
		void shouldUpdateExistingViaSetOrUpdate() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.setOrUpdateReference(
				STORE, 1, Functions.alwaysTrue(),
				ref -> ref.setAttribute("priority", 20)
			);

			// still 2 refs, not 3
			assertEquals(
				2, builder.getReferences(STORE).size()
			);
		}

		@Test
		@DisplayName(
			"should reject an indistinguishable duplicate "
				+ "when an existing one was updated first"
		)
		void shouldRejectIndistinguishableDuplicateAfterUpdate() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			// updating an existing base duplicate registers
			// it into the reference bundle ...
			builder.setOrUpdateReference(
				BRAND, 1,
				ref -> "CZ".equals(
					ref.getAttribute(COUNTRY, String.class)
				),
				ref -> ref.setAttribute(COUNTRY, "CZ-EAST")
			);
			// ... and adding another one converts the whole
			// business key into a duplicated group
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "AT")
			);

			// the untouched DE duplicate must still occupy
			// its representative attribute slot, otherwise an
			// indistinguishable twin of it sneaks in
			assertThrows(
				InvalidMutationException.class,
				() -> builder.setOrUpdateReference(
					BRAND, 1, Functions.alwaysFalse(),
					ref -> ref.setAttribute(COUNTRY, "DE")
				)
			);
		}
	}

	@Nested
	@DisplayName("Removing references")
	class RemovingReferencesTest {

		/**
		 * Bulk removal must visit each row of a target even when their keys compare equal.
		 *
		 * @param stored whether the first of the two rows is in the base
		 * @param byName whether to remove by name or by predicate
		 */
		@ParameterizedTest
		@CsvSource({"false, true", "false, false", "true, true", "true, false"})
		@DisplayName("Removes both matching duplicates and allows the same values to be added again")
		void shouldRemoveBothDuplicatesWhenBothRowsMatch(boolean stored, boolean byName) {
			final ExistingReferencesBuilder builder = createBuilderWithDuplicatePair(stored);

			if (byName) {
				builder.removeReferences(BRAND);
			} else {
				builder.removeReferences(ref -> ref.getReferencedPrimaryKey() == 1);
			}

			assertTrue(builder.getReferences(BRAND, 1).isEmpty());
			final List<? extends ReferenceMutation<?>> changes = builder.buildChangeSet().toList();
			assertEquals(stored ? 1 : 0, changes.size());
			if (stored) {
				final RemoveReferenceMutation removal = assertInstanceOf(RemoveReferenceMutation.class, changes.get(0));
				assertEquals(1, removal.getReferenceKey().internalPrimaryKey());
			}

			builder.setOrUpdateReference(BRAND, 1, Functions.alwaysFalse(), ref -> ref.setAttribute(COUNTRY, "CZ"));
			builder.setOrUpdateReference(BRAND, 1, Functions.alwaysFalse(), ref -> ref.setAttribute(COUNTRY, "DE"));
			assertEquals(
				Set.of("CZ", "DE"),
				builder.getReferences(BRAND, 1).stream()
					.map(ref -> ref.getAttribute(COUNTRY)).collect(Collectors.toSet())
			);
		}

		/**
		 * A predicate can remove either row without removing its sibling that points to the same target.
		 *
		 * @param stored whether the first of the two rows is in the base
		 * @param removedCountry representative value selected by the predicate
		 * @param survivingCountry representative value of the row that stays
		 */
		@ParameterizedTest
		@CsvSource({"false, CZ, DE", "true, CZ, DE", "true, DE, CZ"})
		@DisplayName("Removes only the duplicate selected by the predicate")
		void shouldKeepSiblingWhenPredicateSelectsOneDuplicate(
			boolean stored, @Nonnull String removedCountry, @Nonnull String survivingCountry
		) {
			final ExistingReferencesBuilder builder = createBuilderWithDuplicatePair(stored);

			builder.removeReferences(ref -> removedCountry.equals(ref.getAttribute(COUNTRY)));

			final List<ReferenceContract> remaining = builder.getReferences(BRAND, 1);
			assertEquals(1, remaining.size());
			assertEquals(survivingCountry, remaining.getFirst().getAttribute(COUNTRY));
			final List<? extends ReferenceMutation<?>> changes = builder.buildChangeSet().toList();
			final boolean removedStoredRow = stored && "CZ".equals(removedCountry);
			final boolean keptPendingRow = !stored || removedStoredRow;
			assertEquals((removedStoredRow ? 1 : 0) + (keptPendingRow ? 2 : 0), changes.size());
			assertEquals(
				removedStoredRow ? 1 : 0, changes.stream().filter(RemoveReferenceMutation.class::isInstance).count()
			);
			assertEquals(
				keptPendingRow ? 1 : 0, changes.stream().filter(InsertReferenceMutation.class::isInstance).count()
			);

			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(), ref -> ref.setAttribute(COUNTRY, removedCountry)
			);
			assertEquals(
				Set.of("CZ", "DE"),
				builder.getReferences(BRAND, 1).stream()
					.map(ref -> ref.getAttribute(COUNTRY)).collect(Collectors.toSet())
			);
		}

		/**
		 * Creates two references to the same brand with distinct representative values.
		 *
		 * @param stored whether to put the first row in the base under a persistent key
		 * @return the builder with both rows visible
		 */
		@Nonnull
		private ExistingReferencesBuilder createBuilderWithDuplicatePair(boolean stored) {
			final EntitySchemaContract schema = createSchemaWithReferences();
			final InitialReferencesBuilder initial = new InitialReferencesBuilder(schema);
			final References base;
			if (stored) {
				initial.setOrUpdateReference(BRAND, 1, Functions.alwaysFalse(), ref -> ref.setAttribute(COUNTRY, "CZ"));
				final Reference reference = (Reference) initial.getReferences(BRAND, 1).getFirst();
				base = new InitialReferencesBuilder(schema, List.of(new Reference(1, reference))).build();
			} else {
				base = initial.build();
			}
			final EvitaRequest request = new EvitaRequest(
				query(collection(schema.getName()), require(entityFetch(referenceContentAllWithAttributes()))),
				OffsetDateTime.now(), SealedEntity.class, null
			);
			final ExistingReferencesBuilder builder = new ExistingReferencesBuilder(
				schema, base, new ReferenceContractSerializablePredicate(request), key -> Optional.empty()
			);
			if (!stored) {
				builder.setOrUpdateReference(BRAND, 1, Functions.alwaysFalse(), ref -> ref.setAttribute(COUNTRY, "CZ"));
			}
			builder.setOrUpdateReference(BRAND, 1, Functions.alwaysFalse(), ref -> ref.setAttribute(COUNTRY, "DE"));
			return builder;
		}

		/**
		 * Removes a raw insert after editing a base row has initialized the reference bundle.
		 *
		 * @param strict whether schema evolution is disabled
		 * @param removeAll whether to remove the entire reference name
		 */
		@ParameterizedTest
		@CsvSource({"false, false", "true, false", "false, true", "true, true"})
		@DisplayName("Removes a raw insert after editing another row")
		void shouldRemoveRawInsertWhenAnotherRowWasEdited(boolean strict, boolean removeAll) {
			final InternalEntitySchemaBuilder schemaBuilder = new InternalEntitySchemaBuilder(
				CATALOG_SCHEMA, PRODUCT_SCHEMA
			);
			schemaBuilder.withReferenceToEntity(
				STORE, STORE, Cardinality.ZERO_OR_MORE, ref -> ref.withAttribute(COUNTRY, String.class)
			);
			if (strict) {
				schemaBuilder.verifySchemaStrictly();
			}
			final EntitySchemaContract schema = schemaBuilder.toInstance();
			final InitialReferencesBuilder initial = new InitialReferencesBuilder(schema);
			initial.setReference(STORE, 1, ref -> ref.setAttribute(COUNTRY, "CZ"));
			final ExistingReferencesBuilder builder = createBuilder(schema, initial.build());
			builder.mutateReference(new InsertReferenceMutation(new ReferenceKey(STORE, 3, -10)));

			if (removeAll) {
				builder.setReference(STORE, 1, ref -> ref.setAttribute(COUNTRY, "SK"));
				builder.removeReferences(STORE);
				assertTrue(builder.getReferences(STORE).isEmpty());
			} else {
				builder.updateReference(STORE, 1, ref -> ref.setAttribute(COUNTRY, "SK"));
				builder.removeReference(STORE, 3);
				assertEquals(1, builder.getReferences(STORE).size());
				assertEquals("SK", builder.getReference(STORE, 1).orElseThrow().getAttribute(COUNTRY));
			}
			assertTrue(builder.buildChangeSet().noneMatch(InsertReferenceMutation.class::isInstance));
		}

		/**
		 * Removes a row under the representative value registered before a raw attribute change.
		 *
		 * @param strict whether schema evolution is disabled
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Removes a raw-rekeyed duplicate after editing its sibling")
		void shouldRemoveDuplicateWhenRawMutationChangedRepresentativeValue(boolean strict) {
			final InternalEntitySchemaBuilder schemaBuilder = new InternalEntitySchemaBuilder(
				CATALOG_SCHEMA, createSchemaWithReferences()
			);
			if (strict) {
				schemaBuilder.verifySchemaStrictly();
			}
			final EntitySchemaContract schema = schemaBuilder.toInstance();
			final ExistingReferencesBuilder builder = createBuilder(schema, createBaseReferences(schema));
			final ReferenceKey removedKey = builder.getReferences(BRAND, 1).stream()
				.filter(ref -> "CZ".equals(ref.getAttribute(COUNTRY))).findFirst().orElseThrow().getReferenceKey();

			builder.mutateReference(new ReferenceAttributeMutation(
				removedKey, new UpsertAttributeMutation(COUNTRY, "SK")
			));
			builder.updateReferences(
				ref -> BRAND.equals(ref.getReferenceName()) && "DE".equals(ref.getAttribute(COUNTRY)),
				ref -> ref.setAttribute(COUNTRY, "AT")
			);
			builder.removeReference(removedKey);

			final List<ReferenceContract> remaining = builder.getReferences(BRAND, 1);
			assertEquals(1, remaining.size());
			assertEquals("AT", remaining.getFirst().getAttribute(COUNTRY));
			assertTrue(builder.buildChangeSet().anyMatch(RemoveReferenceMutation.class::isInstance));
		}

		@Test
		@DisplayName(
			"should remove reference by name and id"
		)
		void shouldRemoveReferenceByNameAndId() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.removeReference(STORE, 1);

			assertEquals(
				1, builder.getReferences(STORE).size()
			);
			assertTrue(
				builder.getReference(STORE, 1).isEmpty()
			);
		}

		@Test
		@DisplayName(
			"should remove reference by ReferenceKey"
		)
		void shouldRemoveReferenceByKey() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			final ReferenceContract storeRef =
				builder.getReference(STORE, 1)
					.orElseThrow();
			final ReferenceKey key =
				storeRef.getReferenceKey();

			builder.removeReference(key);

			assertTrue(
				builder.getReference(STORE, 1).isEmpty()
			);
		}

		@Test
		@DisplayName(
			"should remove all references by name"
		)
		void shouldRemoveAllReferencesByName() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.removeReferences(STORE);

			assertTrue(
				builder.getReferences(STORE).isEmpty()
			);
		}

		@Test
		@DisplayName(
			"should remove references by predicate"
		)
		void shouldRemoveReferencesByPredicate() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.removeReferences(
				ref -> ref.getReferenceName().equals(STORE)
					&& ref.getReferencedPrimaryKey() == 2
			);

			assertEquals(
				1, builder.getReferences(STORE).size()
			);
			assertTrue(
				builder.getReference(STORE, 2).isEmpty()
			);
		}

		@Test
		@DisplayName(
			"should throw when removing duplicate-allowing "
				+ "ref by name and id"
		)
		void shouldThrowOnRemovingDuplicateByNameAndId() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			assertThrows(
				ReferenceAllowsDuplicatesException.class,
				() -> builder.removeReference(BRAND, 1)
			);
		}

		@Test
		@DisplayName(
			"should remove all duplicates via "
				+ "removeReferences(name, id)"
		)
		void shouldRemoveAllDuplicatesViaRemoveReferences() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.removeReferences(BRAND, 1);

			assertTrue(
				builder.getReferences(BRAND).isEmpty()
			);
		}

		@Test
		@DisplayName(
			"should remove references by name "
				+ "and predicate"
		)
		void shouldRemoveReferencesByNameAndPredicate() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.removeReferences(
				STORE,
				ref -> ref.getReferencedPrimaryKey() == 1
			);

			assertEquals(
				1, builder.getReferences(STORE).size()
			);
			assertTrue(
				builder.getReference(STORE, 1).isEmpty()
			);
		}

		@Test
		@DisplayName(
			"should throw when removing non-existent ref"
		)
		void shouldThrowWhenRemovingNonExistentReference() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			assertThrows(
				InvalidMutationException.class,
				() -> builder.removeReference(STORE, 999)
			);
		}
	}

	/**
	 * Refused removals preserve pending reference edits.
	 */
	@Nested
	@DisplayName("Refused removals")
	class RefusedRemovalTest {

		/**
		 * The schema can refuse an incomplete key even when there is only one pending row.
		 *
		 * @param target the referenced primary key, with or without matching rows in the base
		 */
		@ParameterizedTest
		@ValueSource(ints = {1, 2})
		@DisplayName("Keeps a pending reference and its attributes after refusal by cardinality")
		void shouldKeepPendingReferenceWhenSchemaRefusesRemoval(int target) {
			final ExistingReferencesBuilder builder = createDefaultBuilder();
			builder.setOrUpdateReference(
				BRAND, target, Functions.alwaysFalse(), ref -> ref.setAttribute(COUNTRY, "AT")
			);
			final int expectedCount = target == 1 ? 3 : 1;

			assertThrows(ReferenceAllowsDuplicatesException.class, () -> builder.removeReference(BRAND, target));

			final List<ReferenceContract> references = builder.getReferences(BRAND, target);
			assertEquals(expectedCount, references.size());
			assertTrue(references.stream().anyMatch(ref -> "AT".equals(ref.getAttribute(COUNTRY, String.class))));
		}

		/**
		 * Two pending row queues make an incomplete key ambiguous even with a non-duplicating schema.
		 */
		@Test
		@DisplayName("Keeps both rows after refusal by pending row count")
		void shouldKeepBothPendingRowsWhenIncompleteKeyIsAmbiguous() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();
			final ReferenceKey first = new ReferenceKey(STORE, 3, -1);
			final ReferenceKey second = new ReferenceKey(STORE, 3, -2);
			builder.mutateReference(new InsertReferenceMutation(first));
			builder.mutateReference(new InsertReferenceMutation(second));

			assertThrows(ReferenceAllowsDuplicatesException.class, () -> builder.removeReference(STORE, 3));

			assertEquals(2, builder.getReferences(STORE, 3).size());
		}

		/**
		 * Bulk removal must validate the incomplete key before it removes the complete one.
		 *
		 * @param named whether to select the rows by name or by a predicate
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Keeps all selected rows when bulk removal encounters an incomplete key")
		void shouldKeepAllRowsWhenBulkRemovalIsRefused(boolean named) {
			final EntitySchemaContract schema = createSchemaWithReferences();
			final References base = new InitialReferencesBuilder(schema).build();
			final ExistingReferencesBuilder builder = createBuilder(schema, base);
			final ReferenceKey complete = new ReferenceKey(STORE, 5, -1);
			final ReferenceKey incomplete = new ReferenceKey(STORE, 4);
			builder.mutateReference(new InsertReferenceMutation(complete));
			builder.mutateReference(new InsertReferenceMutation(incomplete));
			builder.mutateReference(new InsertReferenceMutation(new ReferenceKey(STORE, 4, -3)));

			assertThrows(ReferenceAllowsDuplicatesException.class, () -> {
				if (named) {
					builder.removeReferences(STORE);
				} else {
					builder.removeReferences(ref -> STORE.equals(ref.getReferenceName()));
				}
			});

			assertEquals(Set.of(-1), builder.getRawReferenceMutations().get(complete).keySet());
			assertEquals(Set.of(complete, incomplete), builder.getRawReferenceMutations().keySet());
			assertEquals(3, builder.getReferences(STORE).size());
		}
	}

	/**
	 * Effective mutations for rows added and removed within the same edit.
	 */
	@Nested
	@DisplayName("Pending reference lifetimes")
	class PendingReferenceLifetimeTest {

		/**
		 * Removal cancels the draft insert and any edits made to it.
		 *
		 * @param edited whether to attach an attribute before removing the draft
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Drops the draft row and its edits while retaining the raw queue")
		void shouldDropDraftMutationsWhenRowIsRemoved(boolean edited) {
			final ExistingReferencesBuilder builder = createDefaultBuilder();
			final ReferenceKey key = new ReferenceKey(BRAND, 2, -1);
			builder.mutateReference(new InsertReferenceMutation(key));
			if (edited) {
				builder.mutateReference(
					new ReferenceAttributeMutation(key, new UpsertAttributeMutation(COUNTRY, "AT"))
				);
			}
			builder.mutateReference(new RemoveReferenceMutation(key));

			assertEquals(0, builder.buildChangeSet().count());
			assertEquals(edited ? 3 : 2, builder.getRawReferenceMutations().get(key).get(-1).size());
		}

		/**
		 * Reusing a temporary key starts a fresh row and discards edits from its previous lifetime.
		 */
		@Test
		@DisplayName("Emits one insert when a removed draft is inserted again")
		void shouldEmitOnlyNewInsertWhenDraftKeyIsReused() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();
			final ReferenceKey key = new ReferenceKey(BRAND, 2, -1);
			builder.mutateReference(new InsertReferenceMutation(key));
			builder.mutateReference(new ReferenceAttributeMutation(key, new UpsertAttributeMutation(COUNTRY, "AT")));
			builder.mutateReference(new RemoveReferenceMutation(key));
			builder.mutateReference(new InsertReferenceMutation(key));

			final List<? extends ReferenceMutation<?>> changes = builder.buildChangeSet().toList();
			assertEquals(1, changes.size());
			assertInstanceOf(InsertReferenceMutation.class, changes.get(0));
		}

		/**
		 * A row in the base still emits its raw removal and reinsertion.
		 */
		@Test
		@DisplayName("Retains removal and reinsertion of a base row")
		void shouldKeepBothMutationsWhenBaseRowIsReinserted() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();
			final ReferenceKey key = builder.getReference(STORE, 1).orElseThrow().getReferenceKey();
			final RemoveReferenceMutation removal = new RemoveReferenceMutation(key);
			builder.mutateReference(removal);
			builder.mutateReference(new InsertReferenceMutation(key));

			final List<? extends ReferenceMutation<?>> changes = builder.buildChangeSet().toList();
			assertEquals(2, changes.size());
			assertSame(removal, changes.get(0));
			assertInstanceOf(InsertReferenceMutation.class, changes.get(1));
		}

		/**
		 * A removed draft consumes no capacity on a bounded reference.
		 */
		@Test
		@DisplayName("Counts only the surviving insert on a bounded reference")
		void shouldAllowSurvivingInsertWhenCanceledDraftWouldExceedLimit() {
			final EntitySchemaContract schema = createSchemaWithStrictCardinality();
			final References base = new InitialReferencesBuilder(schema).build();
			final ExistingReferencesBuilder builder = createBuilder(schema, base);
			final ReferenceKey canceled = new ReferenceKey(STORE, 1, -1);
			final ReferenceKey surviving = new ReferenceKey(STORE, 2, -2);
			builder.mutateReference(new InsertReferenceMutation(canceled));
			builder.mutateReference(new RemoveReferenceMutation(canceled));
			builder.mutateReference(new InsertReferenceMutation(surviving));

			final List<? extends ReferenceMutation<?>> changes = builder.buildChangeSet().toList();
			assertEquals(1, changes.size());
			final InsertReferenceMutation insert = assertInstanceOf(InsertReferenceMutation.class, changes.get(0));
			assertEquals(surviving, insert.getReferenceKey());
			assertEquals(Cardinality.ZERO_OR_ONE, insert.getReferenceCardinality());
		}

		/**
		 * A draft with the same representative value as a surviving row cannot make that row a duplicate.
		 */
		@Test
		@DisplayName("Ignores a removed draft when validating representative values")
		void shouldKeepSurvivorWhenCanceledDraftSharesRepresentativeValue() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();
			final ReferenceKey canceled = new ReferenceKey(BRAND, 2, -1);
			final ReferenceKey surviving = new ReferenceKey(BRAND, 2, -2);
			builder.mutateReference(new InsertReferenceMutation(canceled));
			builder.mutateReference(
				new ReferenceAttributeMutation(canceled, new UpsertAttributeMutation(COUNTRY, "AT"))
			);
			builder.mutateReference(new RemoveReferenceMutation(canceled));
			builder.mutateReference(new InsertReferenceMutation(surviving));
			final ReferenceAttributeMutation survivingAttribute =
				new ReferenceAttributeMutation(surviving, new UpsertAttributeMutation(COUNTRY, "AT"));
			builder.mutateReference(survivingAttribute);

			final List<? extends ReferenceMutation<?>> changes = builder.buildChangeSet().toList();
			assertEquals(2, changes.size());
			assertEquals(surviving.internalPrimaryKey(), changes.get(0).getReferenceKey().internalPrimaryKey());
			assertInstanceOf(InsertReferenceMutation.class, changes.get(0));
			assertSame(survivingAttribute, changes.get(1));
		}
	}

	@Nested
	@DisplayName("Mutations")
	class MutationsTest {

		@Test
		@DisplayName("should apply InsertReferenceMutation")
		void shouldApplyInsertReferenceMutation() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final ReferenceKey key = new ReferenceKey(STORE, 3, -10);
			final InsertReferenceMutation mutation =
				new InsertReferenceMutation(key, Cardinality.ZERO_OR_MORE, STORE);

			builder.mutateReference(mutation);

			assertEquals(3, builder.getReferences(STORE).size());
		}

		@Test
		@DisplayName("should apply SetReferenceGroupMutation")
		void shouldApplySetReferenceGroupMutation() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final ReferenceContract catRef = builder.getReference(CATEGORY, 1).orElseThrow();
			final SetReferenceGroupMutation mutation =
				new SetReferenceGroupMutation(catRef.getReferenceKey(), GROUP, 200);

			builder.mutateReference(mutation);

			final ReferenceContract updated = builder.getReference(CATEGORY, 1).orElseThrow();
			assertTrue(updated.getGroup().isPresent());
			final GroupEntityReference group = updated.getGroup().get();
			assertEquals(200, group.getPrimaryKey());
		}

		@Test
		@DisplayName("should apply RemoveReferenceGroupMutation")
		void shouldApplyRemoveReferenceGroupMutation() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final ReferenceContract catRef = builder.getReference(CATEGORY, 1).orElseThrow();

			builder.mutateReference(
				new RemoveReferenceGroupMutation(catRef.getReferenceKey())
			);

			final ReferenceContract updated = builder.getReference(CATEGORY, 1).orElseThrow();
			assertTrue(updated.getGroup().isEmpty());
		}

		@Test
		@DisplayName("should apply RemoveReferenceMutation")
		void shouldApplyRemoveReferenceMutation() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final ReferenceContract storeRef = builder.getReference(STORE, 1).orElseThrow();

			builder.mutateReference(
				new RemoveReferenceMutation(storeRef.getReferenceKey())
			);

			assertTrue(builder.getReference(STORE, 1).isEmpty());
		}

		@Test
		@DisplayName("should apply ReferenceAttributeMutation")
		void shouldApplyReferenceAttributeMutation() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final ReferenceContract brandRef = builder.getReferences(BRAND).iterator().next();
			final ReferenceKey refKey = brandRef.getReferenceKey();

			final ReferenceAttributeMutation mutation =
				new ReferenceAttributeMutation(
					refKey,
					new UpsertAttributeMutation(COUNTRY, "SK")
				);

			builder.mutateReference(mutation);

			final ReferenceContract updated = builder.getReference(refKey).orElseThrow();
			assertEquals("SK", updated.getAttribute(COUNTRY));
		}
	}

	@Nested
	@DisplayName("Change set and build")
	class ChangeSetAndBuildTest {

		@Test
		@DisplayName("should return empty change set when no mutations")
		void shouldReturnEmptyChangeSetWhenNoMutations() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final List<? extends ReferenceMutation<?>> mutations = builder.buildChangeSet().toList();

			assertTrue(mutations.isEmpty());
		}

		@Test
		@DisplayName("should report no changes via isThereAnyChangeInMutations")
		void shouldReportNoChanges() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			assertFalse(builder.isThereAnyChangeInMutations());
		}

		@Test
		@DisplayName("should produce change set for added refs")
		void shouldProduceChangeSetForAddedRefs() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			builder.setReference(STORE, 3);

			final List<? extends ReferenceMutation<?>>
				mutations = builder.buildChangeSet()
				.toList();

			assertFalse(mutations.isEmpty());
			assertTrue(mutations.stream().anyMatch(InsertReferenceMutation.class::isInstance));
		}

		@Test
		@DisplayName("should produce change set for removed refs")
		void shouldProduceChangeSetForRemovedRefs() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			builder.removeReference(STORE, 1);

			final List<? extends ReferenceMutation<?>> mutations = builder.buildChangeSet().toList();

			assertFalse(mutations.isEmpty());
			assertTrue(mutations.stream().anyMatch(RemoveReferenceMutation.class::isInstance));
		}

		@Test
		@DisplayName("should return same instance when no changes exist")
		void shouldReturnSameInstanceWhenNoChanges() {
			final EntitySchemaContract schema = createSchemaWithReferences();
			final References base = createBaseReferences(schema);
			final ExistingReferencesBuilder builder = createBuilder(schema, base);

			final References built = builder.build();

			assertSame(base, built);
		}

		/** A pending brand row follows the category and store rows until the builder groups it with its siblings. */
		@Test
		@DisplayName("should index all rows for a target when another reference separates its duplicates")
		void shouldIndexAllRowsWhenDuplicateFollowsOtherReferences() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(), ref -> ref.setAttribute(COUNTRY, "AT")
			);

			final References built = builder.build();
			final List<ReferenceContract> duplicates = built.getReferences(BRAND, 1);
			assertEquals(3, duplicates.size());
			assertEquals(
				Set.of("CZ", "DE", "AT"),
				duplicates.stream().map(it -> it.getAttribute(COUNTRY, String.class)).collect(Collectors.toSet())
			);
			for (final ReferenceContract row : duplicates) {
				assertSame(row, built.getReference(row.getReferenceKey()).orElseThrow());
			}
		}

		@Test
		@DisplayName("should return new instance when changes exist")
		void shouldReturnNewInstanceWhenChangesExist() {
			final EntitySchemaContract schema = createSchemaWithReferences();
			final References base = createBaseReferences(schema);
			final ExistingReferencesBuilder builder = createBuilder(schema, base);

			builder.setReference(STORE, 3);

			final References built = builder.build();

			assertNotSame(base, built);
		}
	}

	@Nested
	@DisplayName("Identity semantics")
	class IdentityTest {

		@Test
		@DisplayName("should return same References instance when no mutations applied")
		void shouldReturnSameWhenNoMutations() {
			final EntitySchemaContract schema = createSchemaWithReferences();
			final References base = createBaseReferences(schema);
			final ExistingReferencesBuilder builder = createBuilder(schema, base);

			assertSame(base, builder.build());
		}

		@Test
		@DisplayName("should skip no-op mutations when setting identical values")
		void shouldSkipNoOpMutations() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			// overwrite store/1 with identical content
			builder.setReference(STORE, 1);

			// the change set should be non-empty because
			// the builder produces InsertReferenceMutation,
			// but the build result should still differ from
			// base because the internal tracking records it
			assertTrue(builder.isThereAnyChangeInMutations());
		}
	}

	@Nested
	@DisplayName("Cardinality management")
	class CardinalityManagementTest {

		/**
		 * Exercises the early cardinality check for a large set of distinct targets.
		 */
		@Test
		@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
		@DisplayName("should add 50,000 references when a strict schema allows many distinct targets")
		void shouldAddManyReferencesWhenSchemaIsStrict() {
			final EntitySchemaContract schema = new InternalEntitySchemaBuilder(CATALOG_SCHEMA, PRODUCT_SCHEMA)
				.withReferenceToEntity(STORE, STORE, Cardinality.ZERO_OR_MORE, r -> {})
				.verifySchemaStrictly()
				.toInstance();
			final InitialReferencesBuilder initial = new InitialReferencesBuilder(schema);
			initial.setReference(STORE, 1);
			final ExistingReferencesBuilder builder = createBuilder(schema, initial.build());

			for (int target = 2; target <= 50_001; target++) {
				builder.setReference(STORE, target);
			}

			assertEquals(50_000, builder.buildChangeSet().count());
		}

		@Test
		@DisplayName("should widen only names whose final rows exceed the limit in a mixed batch")
		void shouldCountEachNameIndependentlyWhenReplacingAndAddingRows() {
			final EntitySchemaContract schema = new InternalEntitySchemaBuilder(CATALOG_SCHEMA, PRODUCT_SCHEMA)
				.withReferenceToEntity(STORE, STORE, Cardinality.ZERO_OR_ONE)
				.withReferenceToEntity(CATEGORY, CATEGORY, Cardinality.ZERO_OR_ONE)
				.withReferenceToEntity(BRAND, BRAND, Cardinality.ZERO_OR_ONE)
				.toInstance();
			final InitialReferencesBuilder initial = new InitialReferencesBuilder(schema);
			initial.setReference(STORE, 1);
			initial.setReference(CATEGORY, 1);
			final ExistingReferencesBuilder builder = createBuilder(schema, initial.build());

			builder.setReference(STORE, 2);
			builder.setReference(CATEGORY, 2);
			builder.setReference(BRAND, 2);
			builder.mutateReference(new RemoveReferenceMutation(CATEGORY, 1));

			final Map<String, Cardinality> cardinalities = builder.buildChangeSet()
				.filter(InsertReferenceMutation.class::isInstance)
				.map(InsertReferenceMutation.class::cast)
				.collect(Collectors.toMap(
					insert -> insert.getReferenceKey().referenceName(), InsertReferenceMutation::getReferenceCardinality
				));
			assertEquals(
				Map.of(
					STORE, Cardinality.ZERO_OR_MORE, CATEGORY, Cardinality.ZERO_OR_ONE, BRAND, Cardinality.ZERO_OR_ONE
				),
				cardinalities
			);
		}

		@Test
		@DisplayName("should auto-promote cardinality when evolution allowed")
		void shouldAutoPromoteCardinality() {
			final EntitySchemaContract schema = createSchemaWithSingleRef();
			final InitialReferencesBuilder init = new InitialReferencesBuilder(schema);
			init.setReference(STORE, 1);
			final References base = init.build();

			final ExistingReferencesBuilder builder = createBuilder(schema, base);

			// second reference triggers promotion
			builder.setReference(STORE, 2);

			assertEquals(2, builder.getReferences(STORE).size());
		}

		@Test
		@DisplayName("should throw when cardinality violated with strict schema")
		void shouldThrowWhenCardinalityViolated() {
			final EntitySchemaContract schema = createSchemaWithStrictCardinality();
			final InitialReferencesBuilder init = new InitialReferencesBuilder(schema);
			init.setReference(STORE, 1);
			final References base = init.build();

			final ExistingReferencesBuilder builder = createBuilder(schema, base);

			assertThrows(
				ReferenceCardinalityViolatedException.class,
				() -> builder.setReference(STORE, 2)
			);
		}

		@Test
		@DisplayName("should generate decreasing negative internal ids")
		void shouldGenerateDecreasingNegativeInternalIds() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final int first = builder.getNextReferenceInternalId();
			final int second = builder.getNextReferenceInternalId();
			final int third = builder.getNextReferenceInternalId();

			assertTrue(first < 0);
			assertTrue(second < first);
			assertTrue(third < second);
		}

		@Test
		@DisplayName("should create reference via createReference")
		void shouldCreateReferenceViaCreateReference() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final ReferenceKey key = builder.createReference(STORE, 5);

			assertNotNull(key);
			assertEquals(STORE, key.referenceName());
			assertEquals(5, key.primaryKey());
			assertTrue(key.internalPrimaryKey() < 0);

			assertEquals(3, builder.getReferences(STORE).size());
		}
	}

	@Nested
	@DisplayName("Remove and re-add")
	class RemoveAndReAddTest {

		@Test
		@DisplayName("should allow removing and re-adding same ref")
		void shouldRemoveAndReAddSameReference() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.removeReference(STORE, 1);
			assertTrue(builder.getReference(STORE, 1).isEmpty());

			// re-add the same reference
			builder.setReference(STORE, 1);

			final Optional<ReferenceContract> ref = builder.getReference(STORE, 1);
			assertTrue(ref.isPresent());
			assertEquals(1, ref.get().getReferencedPrimaryKey());
		}

		@Test
		@DisplayName("should properly merge on re-add with attrs")
		void shouldProperlyMergeOnReAddWithAttributes() {
			final ExistingReferencesBuilder builder =
				createDefaultBuilder();

			builder.removeReference(STORE, 1);

			builder.setReference(
				STORE, 1,
				ref -> ref.setAttribute("priority", 42)
			);

			final Optional<ReferenceContract> ref =
				builder.getReference(STORE, 1);
			assertTrue(ref.isPresent());
		}

		@Test
		@DisplayName("should produce empty change set after remove and re-add of identical ref")
		void shouldProduceEmptyChangeSetAfterRemoveReAdd() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			builder.removeReference(STORE, 1);
			builder.setReference(STORE, 1);

			final List<? extends ReferenceMutation<?>> mutations = builder.buildChangeSet().toList();

			// removing and re-adding the same reference
			// with identical content cancels out
			assertTrue(mutations.isEmpty());
		}
	}

	@Nested
	@DisplayName(
		"RESET-mode merge produces correct queue under "
			+ "multi-setReference within a single builder"
	)
	class ResetModeMergeSemanticsTest {

		private static final String COUNTRY_OFFICE = "countryOffice";
		private static final String PRIORITY = "priority";

		/**
		 * Schema with one ZERO_OR_ONE store reference carrying
		 * declared `countryOffice` (String) and `priority`
		 * (Integer) attributes. Tests exercise the merge path
		 * that runs when RESET-mode setReference fires twice
		 * against the same reference within one builder.
		 */
		@Nonnull
		private static EntitySchemaContract createSchemaForResetMergeTests() {
			return new InternalEntitySchemaBuilder(
				CATALOG_SCHEMA, PRODUCT_SCHEMA
			)
				.withReferenceToEntity(
					STORE, STORE, Cardinality.ZERO_OR_ONE,
					r -> r
						.withAttribute(COUNTRY_OFFICE, String.class)
						.withAttribute(PRIORITY, Integer.class)
				)
				.toInstance();
		}

		/**
		 * Base References with STORE/1 holding only
		 * `countryOffice=CZ`. `priority` is intentionally
		 * absent so the missed-remove scenario has a clean
		 * baseline.
		 */
		@Nonnull
		private static References createBaseForResetMergeTests(@Nonnull EntitySchemaContract schema) {
			final InitialReferencesBuilder builder =
				new InitialReferencesBuilder(schema);
			builder.setReference(
				STORE, 1,
				ref -> ref.setAttribute(COUNTRY_OFFICE, "CZ")
			);
			return builder.build();
		}

		/**
		 * Reads the raw mutation queue stored on the builder
		 * for the given reference, bypassing the version-based
		 * filtering in {@link ExistingReferencesBuilder#buildChangeSet()}
		 * (which drops idempotent no-op mutations and therefore
		 * masks merge-level correctness defects).
		 *
		 * Working-layer indexes / histograms are updated from
		 * this raw queue eagerly during the session, *before*
		 * the version filter ever runs; that is the layer where
		 * the histogram drift bug at seed `-1128235571`
		 * surfaces.
		 */
		@Nonnull
		private static List<ReferenceMutation<?>> readRawQueue(
			@Nonnull ExistingReferencesBuilder builder,
			@Nonnull String referenceName,
			int referencedPrimaryKey
		) {
			final Map<Integer, List<ReferenceMutation<?>>> byInternalId = builder
				.getRawReferenceMutations()
				.getOrDefault(new ReferenceKey(referenceName, referencedPrimaryKey), Map.of());
			// single ZERO_OR_ONE reference - one entry
			return byInternalId.isEmpty() ? List.of() : byInternalId.values().iterator().next();
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName(
			"should keep Upsert in raw queue after intra-session "
				+ "removal followed by re-add to base value"
		)
		void shouldPreserveAttributeReAddAfterIntraSessionRemoval() {
			final EntitySchemaContract schema = createSchemaForResetMergeTests();
			final References base = createBaseForResetMergeTests(schema);
			final ExistingReferencesBuilder builder = createBuilder(schema, base);

			// Call 1 (RESET): configurator omits countryOffice
			// → merge emits Remove(countryOffice). Working-layer
			// indexes see the remove and drop bucket entries.
			builder.setReference(STORE, 1, ref -> {});

			// Call 2 (RESET): configurator re-sets the original
			// base value. The re-add MUST appear in the raw
			// queue — comparing the new value against the frozen
			// `refInBase` snapshot would mark it as "same as
			// before" and drop it, leaving working-layer indexes
			// stuck on the prior remove.
			builder.setReference(
				STORE, 1,
				ref -> ref.setAttribute(
					COUNTRY_OFFICE, "CZ"
				)
			);

			final List<ReferenceMutation<?>> queue =
				readRawQueue(builder, STORE, 1);

			final boolean hasCountryUpsert = queue.stream()
				.anyMatch(m ->
					m instanceof ReferenceAttributeMutation ram
						&& ram.getAttributeMutation()
						instanceof UpsertAttributeMutation up
						&& up.getAttributeKey()
						.attributeName()
						.equals(COUNTRY_OFFICE)
				);
			assertTrue(
				hasCountryUpsert,
				"Upsert(countryOffice,CZ) must survive the "
					+ "intra-session round-trip in the raw "
					+ "queue — the engine's working-layer "
					+ "indexes read mutations eagerly before "
					+ "the version-based filter at "
					+ "buildChangeSet() runs."
			);
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName(
			"should emit Remove for attribute added by prior "
				+ "RESET when subsequent RESET configurator omits it"
		)
		void shouldEmitRemovalForAttributeOmittedAfterPriorReset() {
			final EntitySchemaContract schema =
				createSchemaForResetMergeTests();
			final References base =
				createBaseForResetMergeTests(schema);
			final ExistingReferencesBuilder builder =
				createBuilder(schema, base);

			// Call 1 (RESET): adds priority=7 (not in base).
			// Working-layer indexes register priority=7 for
			// STORE/1 eagerly.
			builder.setReference(STORE, 1, ref -> {
				ref.setAttribute(COUNTRY_OFFICE, "CZ");
				ref.setAttribute(PRIORITY, 7);
			});

			// Call 2 (RESET): omits priority. RESET semantics
			// dictate that the reference's complete attribute
			// set is now just countryOffice; priority must
			// disappear. Without an explicit Remove(priority)
			// in the raw queue, working-layer indexes that
			// processed Upsert(priority,7) in call 1 leak past
			// call 2.
			builder.setReference(
				STORE, 1,
				ref -> ref.setAttribute(
					COUNTRY_OFFICE, "CZ"
				)
			);

			final List<ReferenceMutation<?>> queue =
				readRawQueue(builder, STORE, 1);

			final boolean hasPriorityUpsert = queue.stream()
				.anyMatch(m ->
					m instanceof ReferenceAttributeMutation ram
						&& ram.getAttributeMutation()
						instanceof UpsertAttributeMutation up
						&& up.getAttributeKey()
						.attributeName()
						.equals(PRIORITY)
				);
			assertFalse(
				hasPriorityUpsert,
				"Upsert(priority,7) from call 1 must NOT "
					+ "survive call 2's queue replacement."
			);

			final boolean hasPriorityRemove = queue.stream()
				.anyMatch(m ->
					m instanceof ReferenceAttributeMutation ram
						&& ram.getAttributeMutation()
						instanceof RemoveAttributeMutation
						&& ram.getAttributeMutation()
						.getAttributeKey()
						.attributeName()
						.equals(PRIORITY)
				);
			assertTrue(
				hasPriorityRemove,
				"Raw queue must contain Remove(priority) — "
					+ "without it, working-layer indexes that "
					+ "registered priority=7 in call 1 leak."
			);
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName(
			"should drop redundant upsert from merged queue "
				+ "when value already matches effective state"
		)
		void shouldDropRedundantUpsertWhenValueMatchesBase() {
			final EntitySchemaContract schema =
				createSchemaForResetMergeTests();
			final References base =
				createBaseForResetMergeTests(schema);
			final ExistingReferencesBuilder builder =
				createBuilder(schema, base);

			// Single RESET re-asserting the base value. The
			// projection-based filter must recognise this as
			// a no-op and drop the upsert from the queue —
			// otherwise working-layer indexes do redundant
			// histogram re-evaluation work on every such call.
			builder.setReference(
				STORE, 1,
				ref -> ref.setAttribute(
					COUNTRY_OFFICE, "CZ"
				)
			);

			final List<ReferenceMutation<?>> queue =
				readRawQueue(builder, STORE, 1);

			final boolean hasCountryUpsert = queue.stream()
				.anyMatch(m ->
					m instanceof ReferenceAttributeMutation ram
						&& ram.getAttributeMutation()
						instanceof UpsertAttributeMutation up
						&& up.getAttributeKey()
						.attributeName()
						.equals(COUNTRY_OFFICE)
				);
			assertFalse(
				hasCountryUpsert,
				"Setting an attribute to its existing base "
					+ "value must not enqueue a redundant "
					+ "Upsert — the projection-based filter "
					+ "must drop it."
			);
		}
	}

	@Nested
	@DisplayName(
		"Removal once the reference bundle is initialized"
	)
	class RemovalWithInitializedBundleTest {

		@Test
		@DisplayName("should remove base reference by (name, id) after another reference of the same name was set")
		void shouldRemoveBaseReferenceAfterAnotherOneWasSet() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			// this initializes the store reference bundle
			builder.setReference(STORE, 3);

			// the (name, id) key carries no internal primary
			// key - the bundle update must resolve it from the
			// reference found in the base entity
			builder.removeReference(STORE, 1);

			assertTrue(builder.getReference(STORE, 1).isEmpty());
			assertEquals(
				Set.of(2, 3),
				builder.getReferences(STORE)
					.stream()
					.map(ReferenceContract::getReferencedPrimaryKey)
					.collect(Collectors.toSet())
			);
		}

		@Test
		@DisplayName("should remove all duplicates by (name, id) after another reference of the same name was set")
		void shouldRemoveAllDuplicatesAfterAnotherOneWasSet() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			// this initializes the brand reference bundle with
			// both brand/1 duplicates present in the base
			builder.setOrUpdateReference(
				BRAND, 2, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "SK")
			);

			builder.removeReferences(BRAND, 1);

			assertEquals(1, builder.getReferences(BRAND).size());
			assertEquals(
				Set.of(2),
				builder.getReferences(BRAND)
					.stream()
					.map(ReferenceContract::getReferencedPrimaryKey)
					.collect(Collectors.toSet())
			);

			// every removed duplicate must be gone from the
			// bundle as-well - otherwise its representative
			// attributes still occupy the (brand, 1, country)
			// slot and re-adding them is rejected as
			// indistinguishable
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "CZ")
			);
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "DE")
			);

			assertEquals(3, builder.getReferences(BRAND).size());
			assertEquals(
				Set.of("CZ", "DE"),
				builder.getReferences(BRAND)
					.stream()
					.filter(it -> it.getReferencedPrimaryKey() == 1)
					.map(it -> it.getAttribute(COUNTRY, String.class))
					.collect(Collectors.toSet())
			);
		}

		@Test
		@DisplayName(
			"should remove both the pending and the base "
				+ "duplicates by (name, id)"
		)
		void shouldRemovePendingAndBaseDuplicatesTogether() {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			// a third brand/1 duplicate that lives only in this
			// builder - it holds an internal primary key of its
			// own, unrelated to the two base duplicates
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "AT")
			);

			builder.removeReferences(BRAND, 1);

			assertTrue(builder.getReferences(BRAND).isEmpty());

			// all three - the two base ones and the pending one
			// - must be gone from the bundle
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "CZ")
			);
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "DE")
			);
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "AT")
			);

			assertEquals(
				Set.of("CZ", "DE", "AT"),
				builder.getReferences(BRAND)
					.stream()
					.map(it -> it.getAttribute(COUNTRY, String.class))
					.collect(Collectors.toSet())
			);
		}

		@Test
		@DisplayName("should remove several pending duplicates sharing a single (name, id) at once")
		void shouldRemoveMultiplePendingDuplicatesTogether() {
			assertMultiplePendingDuplicatesRemoved(false);
		}

		@Test
		@DisplayName("should remove several pending duplicates when the base one was updated first")
		void shouldRemoveMultiplePendingDuplicatesUpdatedFirst() {
			assertMultiplePendingDuplicatesRemoved(true);
		}

		/**
		 * Removes both pending duplicate queues of a single business key at once and verifies the emitted
		 * mutations and the reference bundle state.
		 *
		 * @param updateBaseFirst whether the base duplicate is updated before the builder only duplicate is created -
		 *                        the two orderings initialize the reference bundle at different moments
		 */
		private static void assertMultiplePendingDuplicatesRemoved(boolean updateBaseFirst) {
			final ExistingReferencesBuilder builder = createDefaultBuilder();

			final Set<Integer> baseInternalIds =
				builder.getReferences(BRAND)
					.stream()
					.map(it -> it.getReferenceKey().internalPrimaryKey())
					.collect(Collectors.toSet());
			assertEquals(2, baseInternalIds.size());

			// one pending mutation updates the base CZ
			// duplicate in place, another creates a duplicate
			// that lives solely in this builder
			final Runnable updateBase = () ->
				builder.setOrUpdateReference(
					BRAND, 1,
					ref -> "CZ".equals(ref.getAttribute(COUNTRY, String.class)),
					ref -> ref.setAttribute(COUNTRY, "CZ-EAST")
				);
			final Runnable createNew = () ->
				builder.setOrUpdateReference(
					BRAND, 1, Functions.alwaysFalse(),
					ref -> ref.setAttribute(COUNTRY, "AT")
				);
			if (updateBaseFirst) {
				updateBase.run();
				createNew.run();
			} else {
				createNew.run();
				updateBase.run();
			}

			// two pending mutation queues for the very same
			// business key must not block the removal - the
			// contract promises to remove them all
			builder.removeReferences(BRAND, 1);

			assertTrue(builder.getReferences(BRAND).isEmpty());

			// only the two base duplicates deserve a remove
			// mutation - the builder-only one never existed
			// outside of this builder, so emitting a remove
			// for it would fail on the server
			final List<? extends ReferenceMutation<?>> changeSet = builder.buildChangeSet()
				.filter(it -> BRAND.equals(it.getReferenceKey().referenceName()))
				.toList();
			assertEquals(
				baseInternalIds,
				changeSet.stream()
					.map(it -> it.getReferenceKey().internalPrimaryKey())
					.collect(Collectors.toSet())
			);
			assertEquals(baseInternalIds.size(), changeSet.size());
			for (ReferenceMutation<?> mutation : changeSet) {
				assertInstanceOf(RemoveReferenceMutation.class, mutation);
			}

			// all three - both base duplicates and the
			// pending one - must be gone from the bundle
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "CZ-EAST")
			);
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "DE")
			);
			builder.setOrUpdateReference(
				BRAND, 1, Functions.alwaysFalse(),
				ref -> ref.setAttribute(COUNTRY, "AT")
			);

			assertEquals(
				Set.of("CZ-EAST", "DE", "AT"),
				builder.getReferences(BRAND)
					.stream()
					.map(it -> it.getAttribute(COUNTRY, String.class))
					.collect(Collectors.toSet())
			);
		}
	}

	@Nested
	@DisplayName("Values equal by their encoded bounds")
	class EncodedEqualValuesTest {

		/**
		 * Setting an existing reference again describes its complete new state, and an attribute upsert equal to the
		 * effective value is dropped as redundant. `[1.0,2.0]` and `[10,20]` compare equal by their encoded bounds,
		 * yet a reader gets other bounds back - the upsert of one over the other is not redundant.
		 */
		@Test
		@DisplayName("should not drop a reference attribute range encoded to the same longs when the reference is set")
		void shouldNotDropReferenceAttributeRangeEncodedToSameLongsWhenReferenceIsSet() {
			final EntitySchemaContract schema = new InternalEntitySchemaBuilder(CATALOG_SCHEMA, PRODUCT_SCHEMA)
				.withReferenceToEntity(
					BRAND, BRAND, Cardinality.ZERO_OR_MORE,
					r -> r.withAttribute("decimalRange", BigDecimalNumberRange.class)
				)
				.toInstance();
			final InitialReferencesBuilder initial = new InitialReferencesBuilder(schema);
			initial.setReference(
				BRAND, 1,
				ref -> ref.setAttribute(
					"decimalRange", BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"))
				)
			);
			final ExistingReferencesBuilder builder = new ExistingReferencesBuilder(
				schema, initial.build(), ReferenceContractSerializablePredicate.DEFAULT_INSTANCE, key -> Optional.empty()
			);

			builder.setReference(
				BRAND, 1,
				ref -> ref.setAttribute(
					"decimalRange", BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
				)
			);

			final List<String> upsertedValues = builder.buildChangeSet()
				.filter(ReferenceAttributeMutation.class::isInstance)
				.map(it -> ((ReferenceAttributeMutation) it).getAttributeMutation())
				.filter(UpsertAttributeMutation.class::isInstance)
				.map(it -> String.valueOf(((UpsertAttributeMutation) it).getAttributeValue()))
				.toList();
			assertEquals(List.of("[10,20]"), upsertedValues);
			final ReferenceContract reference = builder.getReference(BRAND, 1).orElseThrow();
			assertEquals("[10,20]", String.valueOf((Object) reference.getAttribute("decimalRange")));
		}

		/**
		 * A second setting of the same reference in one session compares its attribute upserts with the value the
		 * first setting left in the queue - the effective value the working layer already holds. `[1.0,2.0]` after
		 * `[10,20]` is a change although the two compare equal by their encoded bounds, so its upsert must reach the
		 * queue.
		 */
		@Test
		@DisplayName("should queue a range encoded to the same longs as the one set earlier in the session")
		void shouldQueueRangeEncodedToSameLongsAsOneSetEarlierInSession() {
			final ExistingReferencesBuilder builder = createBuilderWithDecimalRange(
				BigDecimalNumberRange.between(new BigDecimal("3"), new BigDecimal("4"))
			);

			builder.setReference(
				BRAND, 1,
				ref -> ref.setAttribute(
					"decimalRange", BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
				)
			);
			builder.setReference(
				BRAND, 1,
				ref -> ref.setAttribute(
					"decimalRange", BigDecimalNumberRange.between(new BigDecimal("1.0"), new BigDecimal("2.0"))
				)
			);

			assertEquals(List.of("[1.0,2.0]"), queuedDecimalRanges(builder));
			final ReferenceContract reference = builder.getReference(BRAND, 1).orElseThrow();
			assertEquals("[1.0,2.0]", String.valueOf((Object) reference.getAttribute("decimalRange")));
		}

		/**
		 * The second setting of the reference replaces what the first one queued. The same range has to stay queued,
		 * otherwise the stored one would win.
		 */
		@Test
		@DisplayName("should keep a range that is set again to the value queued earlier in the session")
		void shouldKeepRangeThatIsSetAgainToValueQueuedEarlierInSession() {
			final ExistingReferencesBuilder builder = createBuilderWithDecimalRange(
				BigDecimalNumberRange.between(new BigDecimal("3"), new BigDecimal("4"))
			);

			builder.setReference(
				BRAND, 1,
				ref -> ref.setAttribute(
					"decimalRange", BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
				)
			);
			builder.setReference(
				BRAND, 1,
				ref -> ref.setAttribute(
					"decimalRange", BigDecimalNumberRange.between(new BigDecimal("10"), new BigDecimal("20"))
				)
			);

			assertEquals(List.of("[10,20]"), queuedDecimalRanges(builder));
			final ReferenceContract reference = builder.getReference(BRAND, 1).orElseThrow();
			assertEquals("[10,20]", String.valueOf((Object) reference.getAttribute("decimalRange")));
		}

		/**
		 * Creates a builder over a base entity holding reference {@link #BRAND} 1 whose attribute `decimalRange` holds
		 * the passed range.
		 *
		 * @param storedRange the range stored in the base entity
		 * @return the builder of the existing references
		 */
		@Nonnull
		private static ExistingReferencesBuilder createBuilderWithDecimalRange(
			@Nonnull BigDecimalNumberRange storedRange
		) {
			final EntitySchemaContract schema = new InternalEntitySchemaBuilder(CATALOG_SCHEMA, PRODUCT_SCHEMA)
				.withReferenceToEntity(
					BRAND, BRAND, Cardinality.ZERO_OR_MORE,
					r -> r.withAttribute("decimalRange", BigDecimalNumberRange.class)
				)
				.toInstance();
			final InitialReferencesBuilder initial = new InitialReferencesBuilder(schema);
			initial.setReference(BRAND, 1, ref -> ref.setAttribute("decimalRange", storedRange));
			return createBuilder(schema, initial.build());
		}

		/**
		 * Returns the values of the `decimalRange` upserts queued for reference {@link #BRAND} 1, read from the raw
		 * queue the working layer reads eagerly rather than from the change set.
		 *
		 * @param builder the builder whose queue is read
		 * @return the upserted ranges in the order of the queue
		 */
		@Nonnull
		private static List<String> queuedDecimalRanges(@Nonnull ExistingReferencesBuilder builder) {
			final List<String> upsertedValues = new ArrayList<>(4);
			final Map<Integer, List<ReferenceMutation<?>>> queues = builder.getRawReferenceMutations()
				.getOrDefault(new ReferenceKey(BRAND, 1), Map.of());
			for (final List<ReferenceMutation<?>> queue : queues.values()) {
				for (final ReferenceMutation<?> mutation : queue) {
					if (mutation instanceof ReferenceAttributeMutation ram &&
						ram.getAttributeMutation() instanceof UpsertAttributeMutation upsert) {
						upsertedValues.add(String.valueOf(upsert.getAttributeValue()));
					}
				}
			}
			return upsertedValues;
		}
	}
}
