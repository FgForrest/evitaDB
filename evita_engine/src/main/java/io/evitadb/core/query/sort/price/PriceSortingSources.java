/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.core.query.sort.price;

import com.carrotsearch.hppc.IntIntMap;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.AbstractCacheableFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.AndFormula;
import io.evitadb.core.query.algebra.base.OrFormula;
import io.evitadb.core.query.algebra.facet.UserFilterFormula;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords.PriceRecordLookup;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.PriceBetweenFormula;
import io.evitadb.core.query.algebra.price.priceIndex.PriceIndexContainerFormula;
import io.evitadb.core.query.algebra.price.termination.PriceFilteringEnvelopeContainer;
import io.evitadb.core.query.algebra.price.termination.PriceTerminationFormula;
import io.evitadb.core.query.algebra.price.translate.PriceIdToEntityIdTranslateFormula;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.evitadb.index.bitmap.RoaringBitmapBackedBitmap.getRoaringBitmap;

/**
 * Discovers shallow selling-price accessors and reference contexts in filter-tree order. Constrains the
 * accessors when their enclosing Boolean arms prove which keys they admitted.
 *
 * Arm admission applies only when every price context sits below an `or` reached through conjunctions, no
 * conjunction pairs a price context of its own with a deeper `or` holding price contexts, and the original filter
 * negates no price constraint, not even twice. Every other shape falls back to the flattened accessors, where the
 * first accessor with prices of an entity supplies them. The prefetch route requires multiple arms with
 * different price criteria and evidence that each live source can supply its records from completed filtering.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
public final class PriceSortingSources {
	/** A subtree contains a price context outside any of its own disjunctions. */
	private static final int DIRECT_PRICE = 1;
	/** A subtree contains a price context inside one of its own disjunctions. */
	private static final int BRANCHED_PRICE = 2;
	/** A subtree reaches a price source used for arm ordering. */
	private static final int SORTER_READ = 4;

	/** The flattened accessor order used when branch membership cannot determine price selection. */
	private final LinkedHashSet<FilteredPriceRecordAccessor> accessors = new LinkedHashSet<>();
	/** The first shallow reference context, kept separately for the single-context path. */
	@Nullable private PriceFilteringEnvelopeContainer firstEnvelope;
	/** The ordered reference contexts and their positions, allocated when a second context is encountered. */
	@Nullable private LinkedHashMap<PriceFilteringEnvelopeContainer, Integer> envelopePositions;
	/**
	 * Selling sources in traversal order with their admitting arms and corresponding reference positions. Null
	 * when the filter shape rules out arm admission: the constructor discards the list when the shape is
	 * unsupported or a price context lies outside every disjunction.
	 */
	@Nullable private List<Source> sources;
	/** Cacheable ancestors of sorter reads, in child-first order from discovery. */
	@Nullable private List<AbstractCacheableFormula> replayCandidates;
	/** Whether a price context falls outside the supported Boolean shape. */
	private boolean unsupportedShape;
	/** Whether the supported discovery walk found more than one priced path. */
	private boolean multiplePricedArms;
	/** Whether any context differs from the first by currency, ordered lists or validity. */
	private boolean differentContexts;
	/** Whether a price context lacks an explicit currency. */
	private boolean missingCurrency;

	/**
	 * Discovers both shallow collections and verifies the Boolean shape during the same walk.
	 *
	 * @param filter the filter formula used by the query plan
	 * @param negatedPriceConstraint whether the original filter placed a price constraint under explicit negation
	 */
	public PriceSortingSources(@Nonnull Formula filter, boolean negatedPriceConstraint) {
		final int placement = visit(filter, null, !negatedPriceConstraint);
		if (this.unsupportedShape || (placement & DIRECT_PRICE) != 0) {
			this.sources = null;
			this.replayCandidates = null;
		} else if (this.replayCandidates != null) {
			final Set<AbstractCacheableFormula> seen = Collections.newSetFromMap(new IdentityHashMap<>());
			this.replayCandidates.removeIf(candidate -> !seen.add(candidate));
		}
	}

	/**
	 * Tells whether the filter supplies no selling-price accessor, so price ordering has nothing to sort by.
	 *
	 * @return whether the filter supplies no selling-price accessor
	 */
	public boolean isEmpty() {
		return this.accessors.isEmpty();
	}

	/**
	 * Tests the filter shape and effective criteria before registering the prefetch dispatcher.
	 *
	 * @return whether the filter has supported priced arms with different, currency-specific contexts
	 */
	public boolean supportsPrefetchArmOrdering() {
		return this.sources != null && this.multiplePricedArms && this.differentContexts && !this.missingCurrency;
	}

	/**
	 * Exposes the shallow accessors for inspecting prefetch price-filter membership.
	 *
	 * @return the shallow accessors in filter-tree order
	 */
	@Nonnull
	Collection<FilteredPriceRecordAccessor> getAccessors() {
		return this.accessors;
	}

	/**
	 * Counts the distinct shallow reference contexts the discount translator builds reference formulas for.
	 *
	 * @return the number of distinct shallow reference contexts in filter order
	 */
	public int getEnvelopeCount() {
		if (this.envelopePositions != null) {
			return this.envelopePositions.size();
		}
		return this.firstEnvelope == null ? 0 : 1;
	}

	/**
	 * Returns the reference context used when the filter supplies only one.
	 *
	 * @return the first shallow reference context, or null when the filter supplies none
	 */
	@Nullable
	public PriceFilteringEnvelopeContainer getFirstEnvelope() {
		return this.firstEnvelope;
	}

	/**
	 * Returns every reference context in position order, so the n-th one is the context the sorter reports as
	 * position n for an entity.
	 *
	 * @return all shallow reference contexts in filter order, when at least two contexts were discovered
	 */
	@Nonnull
	public Collection<PriceFilteringEnvelopeContainer> getEnvelopes() {
		return this.envelopePositions == null ? List.of() : this.envelopePositions.keySet();
	}

	/**
	 * Tells whether {@link #forSorting(QueryExecutionContext, IntIntMap)} may return branch-scoped lookups, which
	 * are the only ones that report the reference context of each entity.
	 *
	 * @param context context of the sorting invocation, including the selected execution route
	 * @return whether arm admission applies to the filter and the invocation runs on the index route
	 */
	boolean hasIndividualSources(@Nonnull QueryExecutionContext context) {
		return this.sources != null && context.getPrefetchedEntities() == null;
	}

	/**
	 * Tells whether the accessors chosen for this sort invocation are branch-scoped lookups rather than the
	 * flattened ones.
	 *
	 * @param selected the accessors chosen for this sort invocation
	 * @return whether the collector used branch admission and recorded the winning reference context
	 */
	boolean usesIndividualSources(@Nonnull Collection<FilteredPriceRecordAccessor> selected) {
		return selected != this.accessors;
	}

	/**
	 * Supplies the flattened accessors or wraps them with branch results after replaying restored ancestors.
	 * A missing result for a live path requires flattened selection for the entire query.
	 *
	 * @param context context of the sorting invocation, including the selected execution route
	 * @param sourceByEntity optional destination for the successful reference context of each entity
	 * @return accessors in first-match order for the selected route and available filter results
	 */
	@Nonnull
	Collection<FilteredPriceRecordAccessor> forSorting(
		@Nonnull QueryExecutionContext context,
		@Nullable IntIntMap sourceByEntity
	) {
		if (this.sources == null || context.getPrefetchedEntities() != null) {
			return this.accessors;
		}
		replayRestoredAncestors(context);
		final List<FilteredPriceRecordAccessor> lookups = new ArrayList<>(this.sources.size());
		// consecutive sources below one arm share its path, so the enclosing arms are intersected once for all of them
		Branch lastBranch = null;
		Bitmap lastAdmitted = null;
		for (final Source source : this.sources) {
			if (source.branch() != lastBranch) {
				lastBranch = source.branch();
				lastAdmitted = lastBranch.admittedKeys(null, null);
			}
			final Bitmap admitted = lastAdmitted;
			if (admitted == null) {
				return this.accessors;
			}
			if (!admitted.isEmpty()) {
				if (!source.hasComputedPriceFilter()) {
					return this.accessors;
				}
				lookups.add(executionContext -> source.getPriceRecords(executionContext, admitted, sourceByEntity));
			}
		}
		return lookups;
	}

	/**
	 * Replays restored ancestors and proves admission before any price cursor is opened. Every retained source
	 * needs its enclosing arms' memoized results, including the non-price predicates, and ready selling records.
	 *
	 * @param context context of the sorting invocation with prefetched bodies
	 * @param invocationKeys candidates still available to this ordering
	 * @param sourceByEntity optional destination for the successful reference context of each entity
	 * @return branch-scoped accessors, or null if a live source cannot supply proven records
	 */
	@Nullable
	Collection<FilteredPriceRecordAccessor> forPrefetchedSorting(
		@Nonnull QueryExecutionContext context,
		@Nonnull PersistentRoaringBitmap invocationKeys,
		@Nullable IntIntMap sourceByEntity
	) {
		if (this.sources == null || context.getPrefetchedEntities() == null) {
			return null;
		}
		replayRestoredAncestors(context);
		final List<FilteredPriceRecordAccessor> lookups = new ArrayList<>(this.sources.size());
		final Map<Branch, Bitmap> admissionProofs = new IdentityHashMap<>();
		for (final Source source : this.sources) {
			final Bitmap admitted = source.branch().admittedKeys(invocationKeys, admissionProofs);
			if (admitted == null) {
				return null;
			}
			if (!admitted.isEmpty()) {
				if (!source.hasPrefetchedSortingRecords(context)) {
					return null;
				}
				// The collector opens this cursor only after every live source has been validated.
				lookups.add(executionContext -> source.getPriceRecords(executionContext, admitted, sourceByEntity));
			}
		}
		return lookups;
	}

	/**
	 * Runs restored ancestors before their descendants. A pass can expose another restored node through a
	 * shared subtree, so replay continues until no candidate has pending child evaluation.
	 *
	 * @param context context shared by filtering and the current sort
	 */
	private void replayRestoredAncestors(@Nonnull QueryExecutionContext context) {
		final List<AbstractCacheableFormula> candidates = this.replayCandidates;
		if (candidates == null || !context.isFormulaCacheUsable()) {
			return;
		}
		boolean replayed;
		do {
			replayed = false;
			for (int i = candidates.size() - 1; i >= 0; i--) {
				replayed |= candidates.get(i).replayCachedChildEvaluation();
			}
		} while (replayed);
	}

	/**
	 * Walks the Boolean filter, registering sources, reference contexts and replay candidates. Price envelopes
	 * terminate Boolean discovery because their children implement price-list priority and termination.
	 * Conjunctions detect a price context outside a deeper disjunction.
	 *
	 * @param formula current formula in the filter tree
	 * @param branch the enclosing disjunction arms, if any
	 * @param traceable whether the path consists of supported Boolean nodes
	 * @return {@link #DIRECT_PRICE} when the subtree holds a price context outside its own disjunctions and
	 *         {@link #BRANCHED_PRICE} when it holds one inside them, plus {@link #SORTER_READ} when it reaches
	 *         a source used for arm ordering
	 */
	private int visit(@Nonnull Formula formula, @Nullable Branch branch, boolean traceable) {
		if (formula instanceof PriceFilteringEnvelopeContainer envelope) {
			final boolean reachesSource = visitPriceAccessors(envelope, branch, traceable, addEnvelope(envelope));
			return reachesSource ? DIRECT_PRICE | SORTER_READ : DIRECT_PRICE;
		}
		if (formula instanceof FilteredPriceRecordAccessor accessor) {
			this.accessors.add(accessor);
			if (formula instanceof SelectionFormula selection) {
				final Formula delegate = selection.getDelegate();
				final Formula priceFilter =
					delegate instanceof PriceBetweenFormula ? delegate.getInnerFormulas()[0] : delegate;
				if (priceFilter instanceof PriceFilteringEnvelopeContainer envelope) {
					addSource(selection, branch, traceable, addEnvelope(envelope));
					return traceable && branch != null ? DIRECT_PRICE | SORTER_READ : DIRECT_PRICE;
				}
			}
			// Accessor discovery stops here. Envelope discovery must still match the shallow envelope traversal.
			// Any other accessor exposes prices whose reference context cannot be traced, so it is a price context;
			// a selection is one only when a price envelope or such an accessor hides below it.
			final boolean hasPriceContext = visitEnvelopes(formula) || !(formula instanceof SelectionFormula);
			this.unsupportedShape |= hasPriceContext;
			return hasPriceContext ? DIRECT_PRICE : 0;
		}
		final boolean disjunction = formula instanceof OrFormula;
		final boolean conjunction = formula instanceof AndFormula || formula instanceof UserFilterFormula;
		// In particular, a set difference cannot prove admission along either operand path.
		final boolean traceableChildren =
			traceable && (disjunction || conjunction || formula instanceof PriceBetweenFormula);
		int placement = 0;
		for (final Formula child : formula.getInnerFormulas()) {
			final Branch childBranch = disjunction ? new Branch(child, branch) : branch;
			placement |= visit(child, childBranch, traceableChildren);
		}
		if (conjunction && (placement & (DIRECT_PRICE | BRANCHED_PRICE)) == (DIRECT_PRICE | BRANCHED_PRICE)) {
			this.unsupportedShape = true;
		}
		if ((placement & SORTER_READ) != 0) {
			addReplayCandidate(formula);
		}
		return disjunction && placement != 0 ? BRANCHED_PRICE | (placement & SORTER_READ) : placement;
	}

	/**
	 * Registers the topmost selling accessors in shallow lookup order and collects their cacheable ancestors.
	 * Each accessor ends discovery because its own tuple supplies the selling records.
	 *
	 * @param formula current node within the price context
	 * @param branch filter arms enclosing the price context
	 * @param traceable whether the arms prove membership
	 * @param envelopeIndex position of the price context in the reference lookup
	 * @return whether the subtree reaches a price source used for arm ordering
	 */
	private boolean visitPriceAccessors(
		@Nonnull Formula formula, @Nullable Branch branch, boolean traceable, int envelopeIndex
	) {
		if (formula instanceof FilteredPriceRecordAccessor accessor) {
			this.accessors.add(accessor);
			addSource(formula, branch, traceable, envelopeIndex);
			return traceable && branch != null;
		}
		boolean found = false;
		for (final Formula child : formula.getInnerFormulas()) {
			found |= visitPriceAccessors(child, branch, traceable, envelopeIndex);
		}
		if (found) {
			addReplayCandidate(formula);
		}
		return found;
	}

	/**
	 * Records a cacheable ancestor after visiting its descendants.
	 *
	 * @param formula ancestor of a sorter memo read
	 */
	private void addReplayCandidate(@Nonnull Formula formula) {
		if (formula instanceof AbstractCacheableFormula cacheable) {
			if (this.replayCandidates == null) {
				this.replayCandidates = new ArrayList<>();
			}
			this.replayCandidates.add(cacheable);
		}
	}

	/**
	 * Collects shallow envelopes hidden by an accessor whose delegate has an unrecognized shape.
	 *
	 * @param formula the accessor or intermediate node to search below
	 * @return whether the subtree contains a price envelope or a bare price accessor
	 */
	private boolean visitEnvelopes(@Nonnull Formula formula) {
		boolean found = false;
		for (final Formula child : formula.getInnerFormulas()) {
			if (child instanceof PriceFilteringEnvelopeContainer envelope) {
				addEnvelope(envelope);
				found = true;
			} else {
				found |= visitEnvelopes(child) ||
					(child instanceof FilteredPriceRecordAccessor && !(child instanceof SelectionFormula));
			}
		}
		return found;
	}

	/**
	 * Registers a shallow envelope once, keeping the encounter order used by flattened reference lookup.
	 *
	 * @param envelope context found on the filter tree
	 * @return the position of that context in reference lookup order
	 */
	private int addEnvelope(@Nonnull PriceFilteringEnvelopeContainer envelope) {
		this.missingCurrency |= envelope.getCurrency() == null;
		if (this.firstEnvelope == null) {
			this.firstEnvelope = envelope;
			return 0;
		}
		if (this.firstEnvelope.equals(envelope)) {
			return 0;
		}
		if (!this.differentContexts) {
			this.differentContexts =
				!Objects.equals(this.firstEnvelope.getCurrency(), envelope.getCurrency()) ||
					!Objects.equals(this.firstEnvelope.getValidIn(), envelope.getValidIn()) ||
					!Arrays.equals(this.firstEnvelope.getPriceLists(), envelope.getPriceLists());
		}
		if (this.envelopePositions == null) {
			this.envelopePositions = new LinkedHashMap<>();
			this.envelopePositions.put(this.firstEnvelope, 0);
		}
		return this.envelopePositions.computeIfAbsent(envelope, ignored -> this.envelopePositions.size());
	}

	/**
	 * Associates a selling accessor with its price context if its path has a disjunction arm. An untraceable path or
	 * a missing arm marks the shape unsupported.
	 *
	 * @param accessor formula that exposes the selling records
	 * @param branch the enclosing arms, or null for a price context outside a disjunction
	 * @param traceable whether the path is supported for branch-aware sorting
	 * @param envelopeIndex position of the matching reference context
	 */
	private void addSource(@Nonnull Formula accessor, @Nullable Branch branch, boolean traceable, int envelopeIndex) {
		this.unsupportedShape |= !traceable || branch == null;
		if (branch != null) {
			if (this.sources == null) {
				this.sources = new ArrayList<>();
			} else if (this.sources.getFirst().branch() != branch) {
				this.multiplePricedArms = true;
			}
			this.sources.add(new Source(accessor, branch, envelopeIndex));
		}
	}

	/**
	 * A shallow selling accessor with the filter arms and reference context that apply to it.
	 *
	 * @param accessor formula that exposes selling records
	 * @param branch all enclosing disjunction arms
	 * @param envelopeIndex position of the corresponding reference context
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	private record Source(@Nonnull Formula accessor, @Nonnull Branch branch, int envelopeIndex) {
		/**
		 * Tells whether filtering already computed this source, so sorting can read it without computing anything.
		 *
		 * @return whether the accessor and any wrapped index delegate have results from filtering or the cache
		 */
		private boolean hasComputedPriceFilter() {
			return this.accessor.getMemoizedResult() != null &&
				(!(this.accessor instanceof SelectionFormula selection) ||
					selection.getDelegate().getMemoizedResult() != null);
		}

		/**
		 * Checks that opening a selling lookup can read published body or index records. Resolved index
		 * accessors publish records as part of computing their bitmap. A price-index container reads its
		 * existing per-key holder. Other supported index accessors expose the records on the live formula.
		 *
		 * @param context execution context indicating which branch of a selection ran
		 * @return whether the lookup can open without computing a delegate
		 */
		private boolean hasPrefetchedSortingRecords(@Nonnull QueryExecutionContext context) {
			if (this.accessor.getMemoizedResult() == null) {
				return false;
			}
			if (this.accessor instanceof SelectionFormula selection) {
				return context.isPrefetchExecution() && selection.hasPrefetchedPriceRecordAccessor();
			}
			return this.accessor instanceof PriceIndexContainerFormula ||
				this.accessor instanceof PriceIdToEntityIdTranslateFormula ||
				this.accessor instanceof PriceTerminationFormula;
		}

		/**
		 * Wraps the existing record lookup to restrict the keys it can serve and report the winning context.
		 *
		 * @param context query execution context
		 * @param admitted keys whose filter arms all matched
		 * @param sourceByEntity optional destination for the reference context of each entity
		 * @return selling records whose lookup enforces branch admission and reports provenance
		 */
		@Nonnull
		private FilteredPriceRecords getPriceRecords(
			@Nonnull QueryExecutionContext context, @Nonnull Bitmap admitted, @Nullable IntIntMap sourceByEntity
		) {
			final PriceRecordLookup lookup =
				((FilteredPriceRecordAccessor) this.accessor).getFilteredPriceRecords(context).getPriceRecordsLookup();
			return () -> (entityPk, lastExpectedEntity, consumer) -> {
				if (!admitted.contains(entityPk)) {
					return false;
				}
				final boolean found = lookup.forEachPriceOfEntity(entityPk, lastExpectedEntity, consumer);
				if (found && sourceByEntity != null) {
					sourceByEntity.put(entityPk, this.envelopeIndex);
				}
				return found;
			};
		}
	}

	/**
	 * A path through enclosing filter disjunctions, from the innermost arm to the outermost.
	 *
	 * @param formula root of the local disjunction arm
	 * @param parent enclosing arm, if any
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	private record Branch(@Nonnull Formula formula, @Nullable Branch parent) {
		/**
		 * Reads each enclosing arm before its descendants. An empty, disjoint or unknown result ends the walk.
		 *
		 * @param invocationKeys keys still eligible to sort, or null when only arm membership is needed
		 * @param admissionProofs memoized path proofs for this invocation, or null on the index route
		 * @return keys admitted by every arm, or null if a required result is unavailable
		 */
		@Nullable
		private Bitmap admittedKeys(
			@Nullable PersistentRoaringBitmap invocationKeys, @Nullable Map<Branch, Bitmap> admissionProofs
		) {
			final Bitmap proven = admissionProofs == null ? null : admissionProofs.get(this);
			if (proven != null) {
				return proven;
			}
			final Bitmap outer = this.parent == null ? null : this.parent.admittedKeys(invocationKeys, admissionProofs);
			if (this.parent != null && outer == null) {
				return null;
			}
			// A proven empty ancestor makes every descendant irrelevant, even if its filter never ran.
			final Bitmap local = outer != null && outer.isEmpty() ? outer : this.formula.getMemoizedResult();
			final Bitmap admitted = outer == null || local == null || local.isEmpty() ? local :
				new BaseBitmap(PersistentRoaringBitmap.and(getRoaringBitmap(outer), getRoaringBitmap(local)));
			final Bitmap relevant = invocationKeys != null && admitted != null && !admitted.isEmpty() &&
				!PersistentRoaringBitmap.intersects(getRoaringBitmap(admitted), invocationKeys) ?
				EmptyBitmap.INSTANCE : admitted;
			if (admissionProofs != null && relevant != null) {
				admissionProofs.put(this, relevant);
			}
			return relevant;
		}
	}
}
