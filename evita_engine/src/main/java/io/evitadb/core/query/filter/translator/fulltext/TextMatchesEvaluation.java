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

import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence.Role;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.Binding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.concurrent.Immutable;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Text membership of the complete filtered result, keyed by the occurrence IDs of its positive sources.
 * The evaluation retains counts and statuses without retaining formulas, entity IDs or the execution context.
 */
@Immutable
public final class TextMatchesEvaluation {
	/** Status and match count by positive occurrence ID. */
	private final Map<Integer, SourceMatch> sources;
	/** Number of entities in the final filter result, before paging. */
	private final int resultSize;
	/** Number of distinct result entities matched by at least one evaluated source. */
	private final int matchedCount;

	/**
	 * Stores the result of evaluating the sources.
	 * @param sources immutable mapping of source IDs to their status and count
	 * @param resultSize size of the complete filtered result
	 * @param matchedCount number of distinct result entities matched by evaluated sources
	 */
	private TextMatchesEvaluation(@Nonnull Map<Integer, SourceMatch> sources, int resultSize, int matchedCount) {
		this.sources = sources;
		this.resultSize = resultSize;
		this.matchedCount = matchedCount;
	}

	/**
	 * Evaluates every positive own-text source against the complete filtered result. Sources reached through a
	 * reference route are recorded as not evaluated, see {@link #textMatch()}. A bound formula is never initialized
	 * or computed here: one the execution never computed is evaluated through a detached copy.
	 * @param occurrences source enumeration and bindings from the executed candidate
	 * @param result complete final filter result, before paging
	 * @param executionContext execution in which to initialize detached membership formulas
	 * @return counts and evaluation statuses of all positive sources
	 */
	@Nonnull
	public static TextMatchesEvaluation evaluate(
		@Nonnull TextMatchesOccurrences occurrences,
		@Nonnull Bitmap result,
		@Nonnull QueryExecutionContext executionContext
	) {
		final Map<Integer, SourceMatch> sources = CollectionUtils.createHashMap(occurrences.occurrences().size());
		final int resultSize = result.size();
		Assert.isPremiseValid(
			!occurrences.isEmptyIndexSelection() || resultSize == 0,
			() -> "Text-match evaluation received " + resultSize + " results after an empty index selection."
		);
		final PersistentRoaringBitmap matched = new PersistentRoaringBitmap();
		final PersistentRoaringBitmap resultBitmap = RoaringBitmapBackedBitmap.getRoaringBitmap(result);
		final Map<FulltextFormula, Bitmap> detachedResults = new IdentityHashMap<>();
		for (final TextMatchesOccurrence occurrence : occurrences.occurrences()) {
			if (occurrence.role() != Role.SUMMARY_SOURCE) {
				continue;
			}
			final SourceMatch source;
			if (!occurrence.route().isEmpty()) {
				// A referenced search uses target keys that cannot be compared directly to the owner's result.
				source = new SourceMatch(false, 0);
			} else if (resultSize == 0) {
				// With no result entities the intersection is provably empty, even without bindings.
				source = new SourceMatch(true, 0);
			} else {
				source = evaluateSource(
					occurrence.id(), occurrences.bindings(occurrence.id()),
					resultBitmap, matched, detachedResults, executionContext
				);
			}
			sources.put(occurrence.id(), source);
		}
		return new TextMatchesEvaluation(Map.copyOf(sources), resultSize, matched.getCardinality());
	}

	/**
	 * Unions the memberships bound to one own-text source, trims them to the final result and adds what remains to
	 * the entities matched by any source.
	 * @param occurrenceId id of the text occurrence in the executed query
	 * @param bindings formulas bound to the source in the processed owner scopes
	 * @param resultBitmap complete final filter result
	 * @param matched entities matched by the sources evaluated so far, extended in place
	 * @param detachedResults memberships computed for unmemoized formulas, shared by all sources of the query
	 * @param executionContext execution in which to initialize detached membership formulas
	 * @return status and match count of the source
	 */
	@Nonnull
	private static SourceMatch evaluateSource(
		int occurrenceId,
		@Nonnull List<Binding> bindings,
		@Nonnull PersistentRoaringBitmap resultBitmap,
		@Nonnull PersistentRoaringBitmap matched,
		@Nonnull Map<FulltextFormula, Bitmap> detachedResults,
		@Nonnull QueryExecutionContext executionContext
	) {
		final PersistentRoaringBitmap sourceMatches = new PersistentRoaringBitmap();
		boolean evaluated = false;
		for (final Binding binding : bindings) {
			if (!(binding instanceof ScopeBinding scopeBinding)) {
				throw new GenericEvitaInternalError(
					"Own-text occurrence " + occurrenceId + " has a reference binding in scope " + binding.scope() + "."
				);
			}
			Assert.isPremiseValid(!scopeBinding.formulas().isEmpty(),
				() -> "Own-text occurrence " + occurrenceId + " has an empty binding in scope " +
					binding.scope() + ".");
			for (final Formula formula : scopeBinding.formulas()) {
				evaluated = true;
				if (formula == EmptyFormula.INSTANCE) {
					// The planner proved that the source has no matches in this scope.
					continue;
				}
				if (!(formula instanceof FulltextFormula fulltext)) {
					throw new GenericEvitaInternalError(
						"Own-text occurrence " + occurrenceId + " has an unexpected formula in scope " +
							scopeBinding.scope() + ": " + formula.getClass().getName()
					);
				}
				final Bitmap membership = membershipOf(fulltext, detachedResults, executionContext);
				if (!membership.isEmpty()) {
					sourceMatches.or(RoaringBitmapBackedBitmap.getRoaringBitmap(membership));
				}
			}
		}
		// A source without a formula binding, for example one skipped in an unprocessed scope, stays unevaluated.
		// The intersection trims the membership to the entities that survived all other constraints.
		sourceMatches.and(resultBitmap);
		final SourceMatch source = new SourceMatch(evaluated, sourceMatches.getCardinality());
		if (source.count() > 0) {
			matched.or(sourceMatches);
		}
		return source;
	}

	/**
	 * Returns the membership the execution already computed for a bound formula, or computes a detached one once.
	 * @param formula an own-text formula bound to a source
	 * @param detachedResults memberships computed for unmemoized formulas, keyed by formula identity
	 * @param executionContext execution in which to initialize a detached membership formula
	 * @return membership of the formula
	 */
	@Nonnull
	private static Bitmap membershipOf(
		@Nonnull FulltextFormula formula,
		@Nonnull Map<FulltextFormula, Bitmap> detachedResults,
		@Nonnull QueryExecutionContext executionContext
	) {
		final Bitmap memoized = formula.getMemoizedResult();
		if (memoized != null) {
			return memoized;
		}
		return detachedResults.computeIfAbsent(formula, it -> computeMembership(it, executionContext));
	}

	/**
	 * Computes the bitmap of an uncomputed own-text preparation on execution-local state.
	 * @param formula the prepared scope formula
	 * @param executionContext execution in which to initialize the detached formula
	 * @return membership of the prepared scope formula
	 */
	@Nonnull
	private static Bitmap computeMembership(
		@Nonnull FulltextFormula formula, @Nonnull QueryExecutionContext executionContext
	) {
		// Membership uses only the prepared tokens and postings. The original preparation can be shared with a dry run.
		final FulltextFormula detached = new FulltextFormula(
			formula.getTokens(), null, executionContext.getQueryContext().getFulltextScoringPolicy(), Map.of(), null
		);
		detached.initialize(executionContext);
		return detached.compute();
	}

	/**
	 * Classifies the query by its positive sources and their overlap with the filtered result. The first rule that
	 * applies wins: no positive source gives `none`, an empty result `noMatch`, a result entity matched by an
	 * evaluated source `matched`; otherwise any unevaluated source gives `unknown`, and `noMatch` remains. The
	 * values are metric labels, and `documentation/user/en/operate/observe.md` defines them for operators.
	 * @return one of `none`, `noMatch`, `matched`, or `unknown`
	 */
	@Nonnull
	public String textMatch() {
		if (this.sources.isEmpty()) {
			return "none";
		}
		if (this.resultSize == 0) {
			return "noMatch";
		}
		if (this.matchedCount > 0) {
			return "matched";
		}
		for (final SourceMatch source : this.sources.values()) {
			if (!source.evaluated()) {
				return "unknown";
			}
		}
		return "noMatch";
	}

	/**
	 * Membership of one positive source in the complete filtered result.
	 * @param evaluated whether membership was determined
	 * @param count number of matching result entities when evaluated, zero otherwise
	 */
	private record SourceMatch(boolean evaluated, int count) {
	}
}
