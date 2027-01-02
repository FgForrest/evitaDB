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
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;

/**
 * Orders the local mutations of an entity upsert so that the removal of an old reference row executes before the
 * insert of the row replacing it. For references that forbid duplicates, the indexes track one row per owner and
 * target, so removing one of two overlapping rows can remove the survivor's membership.
 *
 * A removal moves only when it removes a stored row (a positive internal key) of a reference that forbids
 * duplicates. It moves to just before the first insert of the same target that carries a non-zero key, past
 * whatever lies in between. An edit of the old row moves with the removal only when everything it passes is a
 * mutation of the same reference and target; otherwise the whole replacement keeps the submitted order. A
 * replacement also keeps its order when the upsert inserts the removed row's own key, or when a mutation of the
 * target with an ambiguous (zero) key lies between the insert and the removal. Only upserts are ordered, and the
 * submitted mutation list is never modified.
 *
 * The ordering does not cover every write. Three rows of one grouped target alive in one write can still leave a
 * facet without an owner, and so can a replacement that keeps its submitted order. A write kept in order by an
 * ambiguous key can still be refused.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
final class ReferenceReplacementOrder {
	/**
	 * Marks a mutation that keeps its submitted position.
	 */
	private static final int NO_MOVE = -1;

	/**
	 * Orders the local mutations for execution. The candidates for a move are removals of a stored row (a positive
	 * internal key) of a reference that forbids duplicates, preceded by an insert. The submitted list is never
	 * modified, because the WAL records the submitted mutation.
	 *
	 * @param schema the entity schema used to determine which references permit duplicates
	 * @param submitted the client or server upsert's original local mutations
	 * @return a new list in execution order, or the submitted list itself when no removal can move
	 */
	@Nonnull
	static List<? extends LocalMutation<?, ?>> order(
		@Nonnull EntitySchemaContract schema,
		@Nonnull List<? extends LocalMutation<?, ?>> submitted
	) {
		final boolean indexed = submitted instanceof RandomAccess;
		final Iterator<? extends LocalMutation<?, ?>> iterator = indexed ? null : submitted.iterator();
		final int size = submitted.size();
		boolean seenInsert = false;
		int[] moveBefore = null;
		for (int i = 0; i < size; i++) {
			final LocalMutation<?, ?> mutation = indexed ? submitted.get(i) : iterator.next();
			if (mutation instanceof InsertReferenceMutation) {
				seenInsert = true;
			} else if (seenInsert && mutation instanceof RemoveReferenceMutation remove) {
				final ReferenceKey removed = remove.getReferenceKey();
				// a negative key names a row this upsert inserted and a zero key names the target rather than one
				// row, so only the removal of a stored row can be the old half of a replacement
				if (!removed.isKnownInternalPrimaryKey() || !forbidsDuplicates(schema, removed)) {
					continue;
				}

				final int insertion = findInsertion(submitted, i, removed);
				if (insertion >= 0) {
					if (moveBefore == null) {
						moveBefore = new int[size];
						Arrays.fill(moveBefore, NO_MOVE);
					}
					moveBefore[i] = insertion;
					markEditsOfRemovedRow(submitted, insertion, i, removed, moveBefore);
				}
			}
		}
		return moveBefore == null ? submitted : applyMoves(submitted, moveBefore);
	}

	/**
	 * Checks whether the reference of a removed row keeps a single index entry per owner and target.
	 *
	 * @param schema the entity schema that defines the reference
	 * @param removed key of the row being removed
	 * @return true when the schema defines the reference and its cardinality forbids duplicates
	 */
	private static boolean forbidsDuplicates(@Nonnull EntitySchemaContract schema, @Nonnull ReferenceKey removed) {
		final ReferenceSchemaContract referenceSchema = schema.getReferences().get(removed.referenceName());
		return referenceSchema != null && !referenceSchema.getCardinality().allowsDuplicates();
	}

	/**
	 * Moves the edits of the removed row that lie between the insert and the removal together with the removal. They
	 * must still reach the old row before it is removed, so they precede the removal ahead of the insert, in their
	 * submitted order. Inserts never move, so edits of any other row, the replacement row included, stay where they
	 * were submitted, behind the insert they follow.
	 *
	 * @param submitted the complete mutation list
	 * @param insertion index of the insert the removal moves before
	 * @param removal index of the removal in the submitted list
	 * @param removed exact key of the row being removed
	 * @param moveBefore destination of each moved mutation, updated in place
	 */
	private static void markEditsOfRemovedRow(
		@Nonnull List<? extends LocalMutation<?, ?>> submitted,
		int insertion,
		int removal,
		@Nonnull ReferenceKey removed,
		@Nonnull int[] moveBefore
	) {
		final boolean indexed = submitted instanceof RandomAccess;
		final Iterator<? extends LocalMutation<?, ?>> edits = indexed ? null : submitted.listIterator(insertion + 1);
		for (int i = insertion + 1; i < removal; i++) {
			final LocalMutation<?, ?> edit = indexed ? submitted.get(i) : edits.next();
			if (isEditOfRemovedRow(edit, removed)) {
				moveBefore[i] = insertion;
			}
		}
	}

	/**
	 * Checks whether a mutation changes the removed row itself rather than another row of its target.
	 *
	 * @param mutation the mutation between the insert and the removal
	 * @param removed exact key of the row being removed
	 * @return true for a mutation other than a removal that addresses the same reference, target and internal key
	 */
	private static boolean isEditOfRemovedRow(@Nonnull LocalMutation<?, ?> mutation, @Nonnull ReferenceKey removed) {
		return mutation instanceof ReferenceMutation<?> reference &&
			!(mutation instanceof RemoveReferenceMutation) &&
			removed.equalsInGeneral(reference.getReferenceKey()) &&
			removed.internalPrimaryKey() == reference.getReferenceKey().internalPrimaryKey();
	}

	/**
	 * Finds the insert the removal moves before: the first insert of the removed row's target that carries a non-zero
	 * key and precedes the removal, provided the old row's edits can move with the removal.
	 *
	 * @param submitted the complete mutation list, including any inserts after the removal
	 * @param removal index of the removal in the submitted list
	 * @param removed exact key of the row being removed
	 * @return index of that insert, or -1 when no such insert precedes the removal or the replacement must keep its
	 *         submitted order
	 */
	private static int findInsertion(
		@Nonnull List<? extends LocalMutation<?, ?>> submitted, int removal, @Nonnull ReferenceKey removed
	) {
		final boolean indexed = submitted instanceof RandomAccess;
		final Iterator<? extends LocalMutation<?, ?>> iterator = indexed ? null : submitted.iterator();
		final int size = submitted.size();
		int insertion = -1;
		boolean crossesOtherMutation = false;
		for (int i = 0; i < size; i++) {
			final LocalMutation<?, ?> mutation = indexed ? submitted.get(i) : iterator.next();
			if (mutation instanceof ReferenceMutation<?> reference &&
				removed.equalsInGeneral(reference.getReferenceKey())) {
				final int key = reference.getReferenceKey().internalPrimaryKey();
				// the upsert also inserts the removed row's own key, so this is no plain replacement
				if (mutation instanceof InsertReferenceMutation && key == removed.internalPrimaryKey()) {
					return -1;
				}
				if (i < removal) {
					// A zero key names the target, not a row, and resolves against whichever rows of the target
					// exist when it executes. A zero-key insert is therefore never chosen, and between the chosen
					// insert and the removal, where two rows exist, moving the removal would change what a zero key
					// resolves to. An old row edit after a mutation outside the target must not pass that mutation:
					// it may depend on a unique value the mutation released or on the scope it set. Left behind a
					// moved removal, it would address a removed row, so the whole replacement keeps its order.
					if (insertion < 0 && mutation instanceof InsertReferenceMutation && key != 0) {
						insertion = i;
					} else if (insertion >= 0 && (key == 0 ||
						(crossesOtherMutation && key == removed.internalPrimaryKey() &&
							!(mutation instanceof RemoveReferenceMutation)))) {
						return -1;
					}
				}
			} else if (insertion >= 0 && i < removal) {
				crossesOtherMutation = true;
			}
		}
		return insertion;
	}

	/**
	 * Emits the moves in submitted order at each destination, then the mutation already at that position.
	 *
	 * @param submitted the original list
	 * @param moveBefore index of the mutation each moved mutation executes before, or `NO_MOVE` to keep a mutation
	 *                   in place
	 * @return a new list in execution order
	 */
	@Nonnull
	private static List<LocalMutation<?, ?>> applyMoves(
		@Nonnull List<? extends LocalMutation<?, ?>> submitted, @Nonnull int[] moveBefore
	) {
		final Map<Integer, List<LocalMutation<?, ?>>> moves = new HashMap<>();
		int index = 0;
		for (final LocalMutation<?, ?> mutation : submitted) {
			final int destination = moveBefore[index++];
			if (destination != NO_MOVE) {
				moves.computeIfAbsent(destination, ignored -> new ArrayList<>()).add(mutation);
			}
		}

		final List<LocalMutation<?, ?>> ordered = new ArrayList<>(moveBefore.length);
		index = 0;
		for (final LocalMutation<?, ?> mutation : submitted) {
			final List<LocalMutation<?, ?>> before = moves.get(index);
			if (before != null) {
				ordered.addAll(before);
			}
			if (moveBefore[index++] == NO_MOVE) {
				ordered.add(mutation);
			}
		}
		return ordered;
	}

	/**
	 * Utility class.
	 */
	private ReferenceReplacementOrder() {
	}
}
