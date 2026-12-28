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

package io.evitadb.core.collection;

import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.dataType.Scope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Verifies the execution order of reference replacements and the identity of unchanged batches.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Reference replacement execution order")
@Tag(ENGINE)
@Tag(REFERENCE)
class ReferenceReplacementOrderTest {
	private static final String PARAMETERS = "parameters";
	private static final String DUPLICATES = "duplicates";
	private static final String PARAMETER = "Parameter";
	private static final String GROUP = "ParameterGroup";
	private static final ReferenceKey OLD = new ReferenceKey(PARAMETERS, 1, 5);
	private static final ReferenceKey NEW = new ReferenceKey(PARAMETERS, 1, -1);
	private static final ReferenceKey UNKNOWN = new ReferenceKey(PARAMETERS, 1);
	private static final ReferenceKey OTHER = new ReferenceKey(PARAMETERS, 2, 6);
	private static final InsertReferenceMutation INSERT = new InsertReferenceMutation(NEW);
	private static final RemoveReferenceMutation REMOVE = new RemoveReferenceMutation(OLD);
	private static final SetEntityScopeMutation ARCHIVE = new SetEntityScopeMutation(Scope.ARCHIVED);
	/**
	 * Owner schema with one reference that forbids and one that allows multiple rows per target.
	 */
	private static final EntitySchemaContract SCHEMA = EntitySchema._internalBuild(
		1, "Product",
		null, null,
		null,
		false,
		false, Scope.NO_SCOPE,
		false, Scope.NO_SCOPE, 2,
		Collections.emptySet(),
		Collections.emptySet(),
		Collections.emptyMap(),
		Collections.emptyMap(),
		Map.of(
			PARAMETERS,
			ReferenceSchema._internalBuild(
				PARAMETERS, PARAMETER, false, Cardinality.ZERO_OR_MORE, GROUP, false, null, null,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			),
			DUPLICATES,
			ReferenceSchema._internalBuild(
				DUPLICATES, PARAMETER, false, Cardinality.ZERO_OR_MORE_WITH_DUPLICATES, null, false, null, null,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			)
		),
		EnumSet.allOf(EvolutionMode.class),
		Collections.emptyMap()
	);

	/**
	 * @return submitted lists that must be used directly
	 */
	@Nonnull
	private static Stream<Arguments> unchanged() {
		return Stream.of(
			arguments("insert only", List.of(INSERT)),
			arguments("removal first", List.of(REMOVE, INSERT)),
			arguments("unrelated target", List.of(
				new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 2, -2)), REMOVE
			)),
			arguments("unknown insertion key", List.of(new InsertReferenceMutation(UNKNOWN), REMOVE)),
			arguments("unknown removal key", List.of(INSERT, new RemoveReferenceMutation(UNKNOWN))),
			arguments("temporary removal key", List.of(INSERT, new RemoveReferenceMutation(NEW))),
			arguments("ambiguous edit", List.of(INSERT, code(UNKNOWN, "C"), REMOVE)),
			arguments("same row inserted before removal", List.of(INSERT, new InsertReferenceMutation(OLD), REMOVE)),
			arguments("another target edited before old row",
				List.of(INSERT, code(OTHER, "Y"), code(OLD, "X"), REMOVE)),
			arguments("scope changed before old row edit", List.of(INSERT, ARCHIVE, code(OLD, "X"), REMOVE)),
			arguments("duplicates allowed", List.of(
				new InsertReferenceMutation(new ReferenceKey(DUPLICATES, 1, -1)),
				new RemoveReferenceMutation(new ReferenceKey(DUPLICATES, 1, 5))
			)),
			arguments("unknown reference", List.of(
				new InsertReferenceMutation(new ReferenceKey("missing", 1, -1)),
				new RemoveReferenceMutation(new ReferenceKey("missing", 1, 5))
			))
		);
	}

	/**
	 * @return submitted lists and their expected execution orders
	 */
	@Nonnull
	private static Stream<Arguments> reordered() {
		final ReferenceAttributeMutation newCode = code(NEW, "C");
		final ReferenceAttributeMutation oldCode = code(OLD, "X");
		final ReferenceAttributeMutation oldCodeAgain = code(OLD, "Y");
		final SetReferenceGroupMutation oldGroup = new SetReferenceGroupMutation(OLD, GROUP, 3);
		final InsertReferenceMutation otherInsert = new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 2, -2));
		final RemoveReferenceMutation otherRemove = new RemoveReferenceMutation(OTHER);
		final InsertReferenceMutation extraInsert = new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 1, 7));
		final RemoveReferenceMutation extraRemove = new RemoveReferenceMutation(extraInsert.getReferenceKey());
		return Stream.of(
			arguments("one replacement", List.of(INSERT, REMOVE), List.of(REMOVE, INSERT)),
			arguments("mixed edits", List.of(INSERT, oldCode, newCode, oldCodeAgain, REMOVE),
				List.of(oldCode, oldCodeAgain, REMOVE, INSERT, newCode)),
			arguments("old row group edit", List.of(INSERT, oldGroup, REMOVE), List.of(oldGroup, REMOVE, INSERT)),
			arguments("two targets", List.of(INSERT, otherInsert, otherRemove, REMOVE),
				List.of(REMOVE, INSERT, otherRemove, otherInsert)),
			arguments("first insertion for the same target", List.of(INSERT, extraInsert, REMOVE, extraRemove),
				List.of(REMOVE, INSERT, extraInsert, extraRemove)),
			arguments("another insert first", List.of(otherInsert, INSERT, REMOVE),
				List.of(otherInsert, REMOVE, INSERT)),
			arguments("scope change", List.of(INSERT, ARCHIVE, REMOVE), List.of(REMOVE, INSERT, ARCHIVE)),
			arguments("scope change after old row edit", List.of(INSERT, oldCode, ARCHIVE, REMOVE),
				List.of(oldCode, REMOVE, INSERT, ARCHIVE))
		);
	}

	/**
	 * Asserts list identity for each batch whose submitted order already applies.
	 *
	 * @param scenario label identifying the case
	 * @param submitted the client batch
	 */
	@DisplayName("Uses the original list when no removal can move")
	@ParameterizedTest(name = "{0}")
	@MethodSource("unchanged")
	void shouldReturnSameList(@Nonnull String scenario, @Nonnull List<LocalMutation<?, ?>> submitted) {
		assertSame(submitted, ReferenceReplacementOrder.order(SCHEMA, submitted));
		final List<LocalMutation<?, ?>> sequential = new LinkedList<>(submitted);
		assertSame(sequential, ReferenceReplacementOrder.order(SCHEMA, sequential));
	}

	/**
	 * Asserts exact mutation identity because reference-key equality can match different rows.
	 *
	 * @param scenario label identifying the case
	 * @param submitted the client batch
	 * @param expected the execution order
	 */
	@DisplayName("Moves only the old row removal and its eligible edits")
	@ParameterizedTest(name = "{0}")
	@MethodSource("reordered")
	void shouldOrderReplacement(
		@Nonnull String scenario,
		@Nonnull List<LocalMutation<?, ?>> submitted,
		@Nonnull List<LocalMutation<?, ?>> expected
	) {
		final List<List<LocalMutation<?, ?>>> lists = List.of(new ArrayList<>(submitted), new LinkedList<>(submitted));
		for (final List<LocalMutation<?, ?>> list : lists) {
			assertOrder(expected, ReferenceReplacementOrder.order(SCHEMA, list));
			assertOrder(submitted, list);
		}
	}

	/**
	 * @param expected expected mutation instances in their expected order
	 * @param actual mutation instances to compare
	 */
	private static void assertOrder(
		@Nonnull List<LocalMutation<?, ?>> expected,
		@Nonnull List<? extends LocalMutation<?, ?>> actual
	) {
		assertEquals(expected.size(), actual.size());
		final Iterator<? extends LocalMutation<?, ?>> iterator = actual.iterator();
		for (final LocalMutation<?, ?> mutation : expected) {
			assertSame(mutation, iterator.next());
		}
	}

	/**
	 * @param row the row to edit
	 * @param code the new value
	 * @return an attribute edit addressing the given row
	 */
	@Nonnull
	private static ReferenceAttributeMutation code(@Nonnull ReferenceKey row, @Nonnull String code) {
		return new ReferenceAttributeMutation(row, new UpsertAttributeMutation("code", code));
	}
}
