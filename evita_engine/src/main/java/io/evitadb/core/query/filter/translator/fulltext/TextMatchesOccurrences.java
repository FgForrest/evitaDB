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

import io.evitadb.core.query.algebra.Formula;
import io.evitadb.dataType.Scope;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Structurally immutable occurrence metadata and formula associations of one plan candidate.
 *
 * Planning confines each binder and visitor to its candidate's sequential translation. The published collections,
 * positions and routes can be read concurrently. The formulas are borrowed for the query plan's execution lifetime
 * and can retain mutable execution state. Initialization and evaluation remain with the existing sequential
 * planning and execution owner. Concurrent consumers need execution-local state or an immutable computed result.
 */
public final class TextMatchesOccurrences {

	/** Shared result of planning with collection disabled. */
	public static final TextMatchesOccurrences EMPTY = new TextMatchesOccurrences(List.of(), Map.of(), false);

	/** Occurrences of the main filter in id order. */
	private final List<TextMatchesOccurrence> occurrences;
	/** Immutable binding lists keyed by occurrence id; an occurrence with nothing bound has no key. */
	private final Map<Integer, List<Binding>> bindings;
	/** True when index selection proved the query empty; the enumeration is then published without bindings. */
	private final boolean emptyIndexSelection;

	/**
	 * Stores the enumeration and bindings detached from the visitor.
	 *
	 * @param occurrences occurrences in id order
	 * @param bindings lists of bindings keyed by occurrence id
	 * @param emptyIndexSelection whether index selection returned no candidates
	 */
	TextMatchesOccurrences(
		@Nonnull List<TextMatchesOccurrence> occurrences,
		@Nonnull Map<Integer, List<Binding>> bindings,
		boolean emptyIndexSelection
	) {
		this.occurrences = List.copyOf(occurrences);
		if (bindings.isEmpty()) {
			this.bindings = Map.of();
		} else {
			final Map<Integer, List<Binding>> detached = CollectionUtils.createHashMap(bindings.size());
			bindings.forEach((id, entries) -> detached.put(id, List.copyOf(entries)));
			this.bindings = Map.copyOf(detached);
		}
		this.emptyIndexSelection = emptyIndexSelection;
	}

	/**
	 * Publishes the enumeration after index selection proved the query empty.
	 *
	 * @param occurrences occurrences in id order
	 * @return enumeration without bindings, marked as coming from empty index selection
	 */
	@Nonnull
	public static TextMatchesOccurrences forEmptyIndexSelection(@Nonnull List<TextMatchesOccurrence> occurrences) {
		return new TextMatchesOccurrences(occurrences, Map.of(), true);
	}

	/**
	 * Returns the occurrences the query names.
	 *
	 * @return immutable list in id order
	 */
	@Nonnull
	public List<TextMatchesOccurrence> occurrences() {
		return this.occurrences;
	}

	/**
	 * Returns the prepared formulas or nested associations for one occurrence.
	 *
	 * @param id occurrence id within this query
	 * @return immutable list, empty if the occurrence was never translated
	 */
	@Nonnull
	public List<Binding> bindings(int id) {
		return this.bindings.getOrDefault(id, List.of());
	}

	/**
	 * Reports whether the plan short-circuited at index selection.
	 *
	 * @return true for an enabled enumeration published by an empty selection
	 */
	public boolean isEmptyIndexSelection() {
		return this.emptyIndexSelection;
	}

	/** Formula data captured for one occurrence and owner scope. */
	public sealed interface Binding permits ScopeBinding, NestedBinding {

		/**
		 * Returns the scope being processed in the owner filter.
		 *
		 * @return owner scope
		 */
		@Nonnull
		Scope scope();
	}

	/**
	 * Prepared membership formulas of one own-text or direct-reference occurrence in an owner scope.
	 * Preparation evidence is borrowed from the root's side table and is read-only.
	 *
	 * @param scope owner scope
	 * @param formulas formulas prepared for distinct processing inputs
	 * @param preparations evidence aligned with the formulas, empty when the demand did not require evidence
	 */
	public record ScopeBinding(
		@Nonnull Scope scope, @Nonnull List<Formula> formulas, @Nonnull List<FulltextPreparationEvidence> preparations
	) implements Binding {

		/**
		 * Freezes the formula and preparation lists of a scope.
		 *
		 * @param scope owner scope
		 * @param formulas formulas prepared for distinct processing inputs
		 * @param preparations evidence aligned with the formulas, or empty
		 */
		public ScopeBinding {
			Assert.isPremiseValid(
				preparations.isEmpty() || preparations.size() == formulas.size(),
				"Fulltext preparation evidence must align with the formulas of its scope."
			);
			formulas = List.copyOf(formulas);
			preparations = List.copyOf(preparations);
		}
	}

	/**
	 * Combined membership of the whole having expression. Optimization can prune a leaf, and equal leaves
	 * share this association. Its formula covers the effective target scope set as a whole.
	 *
	 * With implicit scopes and some target indexes present, each plan represents one indexed target scope. A scope
	 * without an index is schema-checked only and has no separate association. When no target index is available
	 * to start a plan, one explicit empty association covers the effective target scope set.
	 *
	 * @param scope owner scope
	 * @param targetEntityType referenced entity or group type
	 * @param targetScopes effective target scopes of the combined formula or the explicit empty association
	 * @param formula combined membership of the whole having expression
	 */
	public record NestedBinding(
		@Nonnull Scope scope,
		@Nonnull String targetEntityType,
		@Nonnull Set<Scope> targetScopes,
		@Nonnull Formula formula
	) implements Binding {

		/**
		 * Detaches the target scope set for publication.
		 *
		 * @param scope owner scope
		 * @param targetEntityType referenced entity or group type
		 * @param targetScopes effective target scopes of the combined membership
		 * @param formula combined membership of the whole having expression
		 */
		public NestedBinding {
			targetScopes = Set.copyOf(targetScopes);
		}
	}
}
