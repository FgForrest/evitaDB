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

package io.evitadb.api.functional.fulltext;

import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.sort.ScopedSorter;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.Sorter.SortingContext;
import io.evitadb.core.query.sort.fulltext.RelevanceTextSorter;
import io.evitadb.core.query.sort.segment.sorter.SegmentSorter;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Observes the relevance sorters a planned query executes: it swaps each of them for a probe running the unmodified
 * production sorting and recording what the chain handed it, and reads or replaces the planner and sorter fields
 * such an observation needs. Shared by the ranking tests of this package.
 */
final class RankingProbe {
	/** The probe is used through its static entry points. */
	private RankingProbe() {
	}

	/**
	 * Replaces relevance sorters in an ordered chain, descending through wrappers.
	 *
	 * @param sorters the chain of sorters to instrument
	 * @param invocations destination for invocations in execution order
	 * @param recordEmptyInvocations whether to keep invocations with no window or no scoped input
	 * @return the chain with relevance sorters instrumented
	 */
	@Nonnull
	static List<Sorter> substitute(
		@Nonnull Collection<Sorter> sorters, @Nonnull List<SortInvocation> invocations, boolean recordEmptyInvocations
	) {
		return sorters.stream().map(sorter -> substitute(sorter, invocations, recordEmptyInvocations)).toList();
	}

	/**
	 * Retains the production segment and scope wrappers around the instrumented sorter.
	 *
	 * @param sorter the sorter to instrument
	 * @param invocations destination for invocations in execution order
	 * @param recordEmptyInvocations whether to keep invocations with no window or no scoped input
	 * @return the original sorter or its relevance probe
	 */
	@Nonnull
	private static Sorter substitute(
		@Nonnull Sorter sorter, @Nonnull List<SortInvocation> invocations, boolean recordEmptyInvocations
	) {
		if (sorter instanceof RelevanceTextSorter relevance) {
			return new RecordingRelevanceSorter(relevance, invocations, recordEmptyInvocations);
		}
		if (sorter instanceof SegmentSorter segment) {
			final List<Sorter> embedded = readField(SegmentSorter.class, segment, "embeddedSorters");
			writeField(SegmentSorter.class, segment, "embeddedSorters",
				substitute(embedded, invocations, recordEmptyInvocations));
		} else if (sorter instanceof ScopedSorter scoped) {
			final Sorter delegate = readField(ScopedSorter.class, scoped, "delegate");
			writeField(
				ScopedSorter.class, scoped, "delegate", substitute(delegate, invocations, recordEmptyInvocations)
			);
		}
		return sorter;
	}

	/**
	 * Looks up a field of a known planner or sorter class.
	 *
	 * @param type the class declaring the field
	 * @param name the field name
	 * @return the accessible field
	 * @throws ReflectiveOperationException when the field is unavailable
	 */
	@Nonnull
	private static Field field(@Nonnull Class<?> type, @Nonnull String name) throws ReflectiveOperationException {
		final Field field = type.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	/**
	 * Reads fields using the declaring type so subclasses do not change lookup behavior.
	 *
	 * @param type the class declaring the field
	 * @param owner the field receiver
	 * @param name the field name
	 * @param <T> the expected field type
	 * @return the field value
	 */
	@Nullable
	@SuppressWarnings("unchecked")
	static <T> T readField(@Nonnull Class<?> type, @Nonnull Object owner, @Nonnull String name) {
		try {
			return (T) field(type, name).get(owner);
		} catch (ReflectiveOperationException ex) {
			throw new AssertionError(ex);
		}
	}

	/**
	 * Replaces a test plan's sorter chain or a wrapper's nested sorter.
	 *
	 * @param type the class declaring the field
	 * @param owner the field receiver
	 * @param name the field name
	 * @param value replacement for the existing value
	 */
	static void writeField(
		@Nonnull Class<?> type, @Nonnull Object owner, @Nonnull String name, @Nonnull Object value
	) {
		try {
			field(type, name).set(owner, value);
		} catch (ReflectiveOperationException ex) {
			throw new AssertionError(ex);
		}
	}

	/** Captures the keys and slice used by the unmodified relevance sorting implementation. */
	static final class RecordingRelevanceSorter extends RelevanceTextSorter {
		/** Actual slots of the executed ordering. */
		@Nonnull private final FulltextScoreAccessor[] accessors;
		/** Scope indexes used by the ordering, or null for an unrestricted invocation. */
		@Nullable private final EntityIndex[] scopeIndexes;
		/** Coefficient and schema defaults used by the ordering. */
		@Nonnull private final FulltextScoringPolicy policy;
		/** Actual override map of the ordering. */
		@Nonnull private final Map<Place, Float> weights;
		/** Invocations in the order they executed. */
		@Nonnull private final List<SortInvocation> invocations;
		/** Whether the probe retains invocations that return before scoring. */
		private final boolean recordEmptyInvocations;

		/**
		 * Copies the planned sorter's inputs and shares a record of invocation order.
		 *
		 * @param original the planned relevance sorter
		 * @param invocations destination for invocations in execution order
		 * @param recordEmptyInvocations whether to retain invocations that return before scoring
		 */
		private RecordingRelevanceSorter(
			@Nonnull RelevanceTextSorter original, @Nonnull List<SortInvocation> invocations,
			boolean recordEmptyInvocations
		) {
			this(readField(RelevanceTextSorter.class, original, "accessors"),
				readField(RelevanceTextSorter.class, original, "scopeIndexes"),
				readField(RelevanceTextSorter.class, original, "scoringPolicy"),
				readField(RelevanceTextSorter.class, original, "weights"),
				readField(RelevanceTextSorter.class, original, "orderingId"), invocations, recordEmptyInvocations);
		}

		/**
		 * Initializes both the normal sorter and its test probe with the ordering's configuration.
		 *
		 * @param accessors the planned scoring slots
		 * @param scopeIndexes indexes of the ranked scopes, or null for all scopes
		 * @param policy the planned scoring policy
		 * @param weights the ordering overrides
		 * @param orderingId planned query ordinal, or -1 when inactive
		 * @param invocations destination for invocations in execution order
		 * @param recordEmptyInvocations whether to retain invocations that return before scoring
		 */
		private RecordingRelevanceSorter(
			@Nonnull FulltextScoreAccessor[] accessors, @Nullable EntityIndex[] scopeIndexes,
			@Nonnull FulltextScoringPolicy policy, @Nonnull Map<Place, Float> weights, int orderingId,
			@Nonnull List<SortInvocation> invocations, boolean recordEmptyInvocations
		) {
			super(accessors, scopeIndexes, policy, weights, orderingId);
			this.accessors = accessors;
			this.scopeIndexes = scopeIndexes;
			this.policy = policy;
			this.weights = weights;
			this.invocations = invocations;
			this.recordEmptyInvocations = recordEmptyInvocations;
		}

		/**
		 * Captures input after any outer wrapper and applies the relevance sorter's own scope restriction.
		 *
		 * @param context the invocation context
		 * @param result the array receiving the ranked slice
		 * @param skippedRecordsConsumer callback for skipped keys, if present
		 * @return the context after ranking
		 */
		@Nonnull
		@Override
		public SortingContext sortAndSlice(
			@Nonnull SortingContext context, @Nonnull int[] result, @Nullable IntConsumer skippedRecordsConsumer
		) {
			final int[] input = Arrays.stream(context.nonSortedKeys().getArray()).filter(this::inScope).toArray();
			final SortingContext after = super.sortAndSlice(context, result, skippedRecordsConsumer);
			if (this.recordEmptyInvocations || (input.length > 0 && context.recomputedEndIndex() > 0)) {
				this.invocations.add(new SortInvocation(this, context, input, context.recomputedStartIndex(),
					context.recomputedEndIndex(), context.peak(),
					Arrays.copyOfRange(result, context.peak(), after.peak())));
			}
			return after;
		}

		/**
		 * Returns the planned scoring slots of the ordering.
		 *
		 * @return the slot array the production sorter scores with
		 */
		@Nonnull
		FulltextScoreAccessor[] accessors() {
			return this.accessors;
		}

		/**
		 * Returns the scoring policy of the ordering.
		 *
		 * @return the coefficient and schema defaults the production sorter uses
		 */
		@Nonnull
		FulltextScoringPolicy policy() {
			return this.policy;
		}

		/**
		 * Returns the weight overrides of the ordering.
		 *
		 * @return the override map the production sorter scores with
		 */
		@Nonnull
		Map<Place, Float> weights() {
			return this.weights;
		}

		/**
		 * Tests membership in the union of the planned ordering's scope indexes.
		 *
		 * @param key the candidate key
		 * @return whether this ordering admits the key
		 */
		private boolean inScope(int key) {
			return this.scopeIndexes == null ||
				Arrays.stream(this.scopeIndexes).anyMatch(index -> index.getAllPrimaryKeys().contains(key));
		}
	}

	/**
	 * Retains the independent oracle inputs and output slice of one relevance invocation.
	 *
	 * @param probe the executed sorter with the planned scoring inputs
	 * @param context state received from the chain
	 * @param input sorted keys after the scope restriction
	 * @param start start of the requested slice within the ranked keys
	 * @param end end of the requested slice within the ranked keys
	 * @param offset index where this invocation starts writing its slice
	 * @param written keys this invocation placed
	 */
	record SortInvocation(
		@Nonnull RecordingRelevanceSorter probe, @Nonnull SortingContext context, @Nonnull int[] input,
		int start, int end, int offset,
		@Nonnull int[] written
	) { }
}
