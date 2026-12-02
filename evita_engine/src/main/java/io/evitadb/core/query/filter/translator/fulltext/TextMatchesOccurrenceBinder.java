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

package io.evitadb.core.query.filter.translator.fulltext;

import io.evitadb.api.query.ConstraintContainer;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.Binding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.NestedBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.dataType.Scope;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/** Associates prepared formulas with positions while one candidate's main filter is translated. */
public final class TextMatchesOccurrenceBinder {
	/** Shared frame of every visit outside the occurrence tree; it has no children, so nothing below it binds. */
	private static final CursorFrame OFF_TREE = new CursorFrame(null, new int[0]);

	/** Main filter whose own visit opens the occurrence tree; any other outermost visit is off-tree. */
	@Nullable private final FilterBy filterBy;
	/** Shared enumeration of the main filter in id order. */
	private final List<TextMatchesOccurrence> occurrences;
	/** One frame per active visit, innermost first. */
	private final Deque<CursorFrame> cursor = new ArrayDeque<>();
	/** Bindings collected so far, keyed by occurrence id. */
	private final Map<Integer, List<Binding>> bindings;
	/** Snapshot published by {@link #freeze()}; once set, every further binding fails. */
	@Nullable private TextMatchesOccurrences frozen;

	/**
	 * Starts tracking one candidate over the shared query enumeration.
	 *
	 * @param filterBy original main filter
	 * @param occurrences occurrences in id order
	 */
	public TextMatchesOccurrenceBinder(
		@Nullable FilterBy filterBy, @Nonnull List<TextMatchesOccurrence> occurrences
	) {
		this.filterBy = filterBy;
		this.occurrences = List.copyOf(occurrences);
		this.bindings = CollectionUtils.createHashMap(occurrences.size());
	}

	/**
	 * Enters an original child, a transparent wrapper of all original children, or an off-tree subtree.
	 *
	 * @param constraint constraint about to be translated
	 */
	public void enter(@Nonnull FilterConstraint constraint) {
		final CursorFrame parent = this.cursor.peek();
		if (TextMatchesOccurrence.excludesSubtree(constraint)) {
			this.cursor.push(OFF_TREE);
		} else if (parent == null) {
			this.cursor.push(constraint == this.filterBy ? new CursorFrame(constraint, new int[0]) : OFF_TREE);
		} else if (parent == OFF_TREE) {
			this.cursor.push(OFF_TREE);
		} else {
			final int slot = parent.consume(constraint);
			if (slot >= 0) {
				this.cursor.push(new CursorFrame(constraint, childPath(parent.path, slot)));
			} else if (constraint instanceof ConstraintContainer<?> wrapper && parent.wrapsChildren(wrapper)) {
				// Each evaluation of a synthetic wrapper starts another visit to the same original node.
				this.cursor.push(new CursorFrame(parent.node, parent.path));
			} else {
				this.cursor.push(OFF_TREE);
			}
		}
	}

	/** Leaves the position being translated. */
	public void leave() {
		this.cursor.pop();
	}

	/**
	 * Associates one prepared formula with the current text position in each supplied scope. Does nothing when the
	 * current position is off-tree or holds no enumerated occurrence, and fails with a premise error once
	 * {@link #freeze()} has published the snapshot. Preparation evidence is borrowed from the root's side table
	 * and is read-only.
	 *
	 * Whether evidence is supplied follows the root demand, which is fixed for the query, so a binder receives an
	 * evidence map on every call or on none. Evidence after a call without it fails the alignment premise of
	 * {@link ScopeBinding}, and a call without it after evidence drops the evidence bound earlier in that scope.
	 *
	 * @param formulasByScope prepared formulas, including explicit empty results
	 * @param evidenceByScope evidence of the supplied scopes, null when the demand does not require evidence
	 */
	public void bindFormulas(
		@Nonnull Map<Scope, Formula> formulasByScope,
		@Nullable Map<Scope, FulltextPreparationEvidence> evidenceByScope
	) {
		assertMutable();
		final CursorFrame current = this.cursor.peek();
		if (current != null && current != OFF_TREE) {
			for (final TextMatchesOccurrence occurrence : this.occurrences) {
				if (occurrence.isAt(current.path)) {
					final List<Binding> entries = bindingsOf(occurrence);
					formulasByScope.forEach((scope, formula) ->
						addFormula(entries, scope, formula, evidenceByScope == null ? null : evidenceByScope.get(scope))
					);
					return;
				}
			}
		}
	}

	/**
	 * Associates the combined membership of a having expression with its enumerated text descendants. Does nothing
	 * when the current position is off-tree or does not lead to the origin, and fails with a premise error once
	 * {@link #freeze()} has published the snapshot.
	 *
	 * @param origin original having container visited normally or bypassed by a rewrite
	 * @param association owner and target scopes and the combined membership formula
	 */
	public void bindNested(@Nonnull FilterConstraint origin, @Nonnull NestedBinding association) {
		assertMutable();
		final CursorFrame current = this.cursor.peek();
		if (current != null && current != OFF_TREE) {
			bindNested(current.node, current.path, origin, association);
		}
	}

	/**
	 * Publishes the bindings once the candidate has finished translating.
	 *
	 * @return the same immutable snapshot on every call
	 */
	@Nonnull
	public TextMatchesOccurrences freeze() {
		if (this.frozen == null) {
			this.frozen = new TextMatchesOccurrences(this.occurrences, this.bindings, false);
		}
		return this.frozen;
	}

	/** Checks that translation is still allowed to add bindings. */
	private void assertMutable() {
		Assert.isPremiseValid(this.frozen == null, "Text occurrence bindings have already been published.");
	}

	/**
	 * Returns the mutable bindings of one occurrence, registering an empty list on first use.
	 *
	 * @param occurrence occurrence whose bindings are accumulated
	 * @return bindings collected so far for the occurrence
	 */
	@Nonnull
	private List<Binding> bindingsOf(@Nonnull TextMatchesOccurrence occurrence) {
		return this.bindings.computeIfAbsent(occurrence.id(), ignored -> new ArrayList<>());
	}

	/**
	 * Finds the original having position and attaches the association to its enumerated descendants.
	 *
	 * @param node original constraint being searched
	 * @param path child slots from the filter root to the node
	 * @param origin original having container, tested by identity
	 * @param association the combined membership to attach
	 */
	private void bindNested(
		@Nonnull FilterConstraint node, @Nonnull int[] path,
		@Nonnull FilterConstraint origin, @Nonnull NestedBinding association
	) {
		if (node == origin) {
			for (final TextMatchesOccurrence occurrence : this.occurrences) {
				if (occurrence.isBelow(path)) {
					addNested(bindingsOf(occurrence), association);
				}
			}
		} else if (!TextMatchesOccurrence.excludesSubtree(node)) {
			final FilterConstraint[] children = childrenOf(node);
			for (int i = 0; i < children.length; i++) {
				bindNested(children[i], childPath(path, i), origin, association);
			}
		}
	}

	/**
	 * Keeps each distinct preparation in its scope, deduplicating by the identities of the formula and its evidence.
	 *
	 * @param entries accumulated bindings at this occurrence
	 * @param scope scope that produced the formula
	 * @param formula prepared membership formula
	 * @param evidence read-only evidence borrowed from the root's side table, null when not requested
	 */
	private static void addFormula(
		@Nonnull List<Binding> entries, @Nonnull Scope scope, @Nonnull Formula formula,
		@Nullable FulltextPreparationEvidence evidence
	) {
		int position = 0;
		List<Formula> previous = List.of();
		List<FulltextPreparationEvidence> previousPreparations = List.of();
		for (final Binding entry : entries) {
			if (entry instanceof ScopeBinding binding && binding.scope() == scope) {
				previous = binding.formulas();
				previousPreparations = binding.preparations();
				for (int i = 0; i < previous.size(); i++) {
					if (previous.get(i) == formula &&
						evidence == (previousPreparations.isEmpty() ? null : previousPreparations.get(i))) {
						return;
					}
				}
				break;
			}
			position++;
		}
		final List<Formula> formulas = new ArrayList<>(previous.size() + 1);
		formulas.addAll(previous);
		formulas.add(formula);
		final List<FulltextPreparationEvidence> preparations;
		if (evidence == null) {
			preparations = List.of();
		} else {
			preparations = new ArrayList<>(previousPreparations.size() + 1);
			preparations.addAll(previousPreparations);
			preparations.add(evidence);
		}
		final ScopeBinding binding = new ScopeBinding(scope, formulas, preparations);
		if (position == entries.size()) {
			entries.add(binding);
		} else {
			entries.set(position, binding);
		}
	}

	/**
	 * Adds a structural association unless the same preparation for the same scopes was already bound.
	 *
	 * @param entries accumulated bindings at this occurrence
	 * @param association combined membership of the having expression
	 */
	private static void addNested(@Nonnull List<Binding> entries, @Nonnull NestedBinding association) {
		for (final Binding entry : entries) {
			if (entry instanceof NestedBinding nested && nested.scope() == association.scope() &&
				nested.targetScopes().equals(association.targetScopes()) && nested.formula() == association.formula() &&
				nested.targetEntityType().equals(association.targetEntityType())) {
				return;
			}
		}
		entries.add(association);
	}

	/**
	 * Extends an original node's path by one child slot.
	 *
	 * @param path parent's position
	 * @param slot child's position in the parent
	 * @return path of the child
	 */
	@Nonnull
	private static int[] childPath(@Nonnull int[] path, int slot) {
		final int[] child = Arrays.copyOf(path, path.length + 1);
		child[path.length] = slot;
		return child;
	}

	/**
	 * Returns the original children eligible for matching.
	 *
	 * @param node original constraint, or null off-tree
	 * @return children in slot order, excluding text place selectors
	 */
	@Nonnull
	private static FilterConstraint[] childrenOf(@Nullable FilterConstraint node) {
		if (node instanceof ConstraintContainer<?> container && !(node instanceof TextMatches)) {
			return (FilterConstraint[]) container.getChildren();
		}
		return FilterConstraint.EMPTY_ARRAY;
	}

	/** One active visit to a logical query position, with independent child-slot consumption. */
	private static final class CursorFrame {
		/** Original node being visited, null off-tree. */
		@Nullable private final FilterConstraint node;
		/** Child slots from the filter root to the node. */
		private final int[] path;
		/** Original children eligible for matching; empty off-tree, for a leaf and for `textMatches`. */
		private final FilterConstraint[] children;
		/** Slots matched in the current pass; a repeated instance starts a new pass once all its slots are taken. */
		private final boolean[] consumed;

		/**
		 * Starts a visit to an original node or represents an off-tree position.
		 *
		 * @param node original node, null off-tree
		 * @param path child positions from the root
		 */
		private CursorFrame(@Nullable FilterConstraint node, @Nonnull int[] path) {
			this.node = node;
			this.path = path;
			this.children = childrenOf(node);
			this.consumed = new boolean[this.children.length];
		}

		/**
		 * Consumes the next slot for this instance, cycling after a complete pass over its slots.
		 *
		 * @param constraint constraint being visited
		 * @return original slot, or -1 if this instance is not a child
		 */
		private int consume(@Nonnull FilterConstraint constraint) {
			int first = -1;
			for (int i = 0; i < this.children.length; i++) {
				if (this.children[i] == constraint) {
					if (!this.consumed[i]) {
						this.consumed[i] = true;
						return i;
					}
					if (first == -1) {
						first = i;
					}
				}
			}
			if (first >= 0) {
				for (int i = first + 1; i < this.children.length; i++) {
					if (this.children[i] == constraint) {
						this.consumed[i] = false;
					}
				}
			}
			return first;
		}

		/**
		 * Recognizes a synthetic container that preserves all original child slots by identity.
		 *
		 * @param wrapper visited container with no original slot
		 * @return true when it wraps the original children in order
		 */
		private boolean wrapsChildren(@Nonnull ConstraintContainer<?> wrapper) {
			final Object[] wrapped = wrapper.getChildren();
			if (this.children.length == 0 || wrapped.length != this.children.length) {
				return false;
			}
			for (int i = 0; i < wrapped.length; i++) {
				if (wrapped[i] != this.children[i]) {
					return false;
				}
			}
			return true;
		}
	}
}
