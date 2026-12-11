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

package io.evitadb.core.query.algebra.prefetch;

import io.evitadb.api.query.require.EntityFetchRequire;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.ChildrenDependentFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation;
import io.evitadb.core.query.algebra.infra.SkipFormula;
import io.evitadb.core.query.algebra.price.FilteredOutPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords.SortingForm;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.ResolvedFilteredPriceRecords;
import io.evitadb.core.query.algebra.price.predicate.PriceAmountPredicate;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.core.query.filter.translator.price.alternative.SellingPriceAvailableBitmapFilter;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.utils.Assert;
import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Selection formula is an optimization opportunity that can compute its results in two different ways, and it chooses
 * the one promising better results.
 *
 * 1. standard way of computing results is via {@link #getDelegate()} formula - but it may require quite a lot of computations
 * 2. alternative way of computing results is via {@link #alternative} filter that can operate only when explicit IDs
 * are present in request in conjunction form (AND)
 *
 * For very small set of entities known upfront it's beneficial to fetch their bodies from the datastore and apply
 * filtering on real data instead of operating on large bitmaps present in index. This form of filtering is even better
 * in case the entity is also required in the response. This approach is targeted especially on methods that retrieve
 * the entity with its contents by primary key or unique attribute. In such case entity would be fetched from
 * the underlying data store anyway, so when we prefetch it - we may avoid expensive bitmap joins to check additional
 * constraints of the request.
 *
 * For price histograms, the wrapper uses a collecting prefetch filter when its context matches the delegate's
 * conjunction. Otherwise it forwards variant observations from the delegate's inner price accessors.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class SelectionFormula extends AbstractFormula
	implements ChildrenDependentFormula, FilteredPriceRecordAccessor, FilteredOutPriceRecordAccessor,
	FulltextScoreAccessor, RequirementsDefiner {
	/**
	 * Unique identifier of this formula used in {@link AbstractFormula#getClassId()} for hash computation.
	 */
	private static final long CLASS_ID = 3311110127363103780L;
	/**
	 * Contains the alternative computation based on entity contents filtering.
	 */
	private final EntityToBitmapFilter alternative;
	/**
	 * Memoized predicate stored upon first calculation to lower computational resources.
	 */
	@Nullable private PriceAmountPredicate memoizedPredicate;
	/**
	 * Memoized clone stored upon first calculation to lower computational resources.
	 */
	private Formula memoizedClone;
	/**
	 * Memoized SHALLOW probe over the delegate sub-tree for inner {@link FilteredPriceRecordAccessor}
	 * instances. The tree shape is fixed at construction so the result is stable for the lifetime of
	 * this formula and can be safely cached after the first walk.
	 */
	@Nullable private Collection<FilteredPriceRecordAccessor> memoizedInnerAccessors;
	/**
	 * Memoized histogram capability of the active prefetch filter or the delegate's inner accessors.
	 */
	@Nullable private Boolean memoizedExposesPerInnerRecordHistogramRecords;
	/**
	 * Memoized SHALLOW probe over the delegate sub-tree for inner {@link FulltextScoreAccessor} instances that
	 * provide scores. Stable for the lifetime of this formula for the same reason as {@link #memoizedInnerAccessors}.
	 */
	@Nullable private List<FulltextScoreAccessor> memoizedInnerScoreAccessors;
	/**
	 * Updated cardinality based on current execution context.
	 */
	@Nullable private Integer prefetchEstimatedCardinality;
	/**
	 * Updated cost based on current execution context.
	 */
	@Nullable private Long prefetchEstimatedCost;

	public SelectionFormula(@Nonnull Formula delegate, @Nonnull EntityToBitmapFilter alternative) {
		Assert.isTrue(!(delegate instanceof SkipFormula), "The delegate formula cannot be a skip formula!");
		this.alternative = alternative;
		this.initFields(delegate);
	}

	@Nullable
	@Override
	public EntityFetchRequire getEntityRequire() {
		return this.alternative.getEntityRequire();
	}

	/**
	 * Returns delegate formula that computes the result in a standard way.
	 */
	public Formula getDelegate() {
		return this.innerFormulas[0];
	}

	@Nonnull
	@Override
	public Formula getCloneWithInnerFormulas(@Nonnull Formula... innerFormulas) {
		Assert.isTrue(innerFormulas.length == 1, "Exactly one inner formula is expected!");
		return new SelectionFormula(innerFormulas[0], this.alternative);
	}

	@Override
	public void initialize(@Nonnull QueryExecutionContext executionContext) {
		super.initialize(executionContext);
		this.prefetchEstimatedCardinality = Optional.ofNullable(executionContext.getPrefetchedEntities())
			.map(List::size)
			.orElse(null);
		this.prefetchEstimatedCost = Optional.ofNullable(executionContext.getPrefetchedEntities())
			.map(it -> {
				if (this.alternative.getEntityRequire() == null) {
					return 0L;
				}
				return (1 + this.alternative.getEntityRequire().getRequirements().length) * 148L;
			})
			.orElse(null);
	}

	@Override
	public int getEstimatedCardinality() {
		return Optional.ofNullable(this.prefetchEstimatedCardinality)
			.orElseGet(() -> getDelegate().getEstimatedCardinality());
	}

	@Override
	public long getEstimatedCost() {
		return Optional.ofNullable(this.prefetchEstimatedCost)
			.orElseGet(() -> getDelegate().getEstimatedCost());
	}

	@Override
	public long getOperationCost() {
		return 1;
	}

	@Override
	public String toString() {
		return "APPLY PREDICATE ON PREFETCHED ENTITIES IF POSSIBLE";
	}

	@Nullable
	@Override
	public PriceAmountPredicate getRequestedPredicate() {
		if (this.memoizedPredicate == null) {
			Assert.isPremiseValid(this.executionContext != null, "The formula hasn't been initialized!");
			// if the entities were prefetched we passed the "is it worthwhile" check
			this.memoizedPredicate = Optional.ofNullable(this.executionContext.getPrefetchedEntities())
				// ask the alternative solution for filtered price records
				.map(it ->
					this.alternative instanceof FilteredOutPriceRecordAccessor ?
						((FilteredOutPriceRecordAccessor) this.alternative).getRequestedPredicate() :
						PriceAmountPredicate.ALL
				)
				// otherwise collect the filtered records from the delegate
				.orElseGet(() -> {
					// collect all FilteredPriceRecordAccessor that were involved in computing delegate result
					final Collection<FilteredOutPriceRecordAccessor> filteredOutPriceRecordAccessors = FormulaFinder.findAmongChildren(
						this, FilteredOutPriceRecordAccessor.class, LookUp.SHALLOW
					);
					// all accessors must have the same predicate
					PriceAmountPredicate predicate = null;
					for (FilteredOutPriceRecordAccessor filteredOutPriceRecordAccessor : filteredOutPriceRecordAccessors) {
						if (predicate == null) {
							predicate = filteredOutPriceRecordAccessor.getRequestedPredicate();
						} else {
							Assert.isPremiseValid(
								Objects.equals(predicate, filteredOutPriceRecordAccessor.getRequestedPredicate()),
								"All filtered out price record accessors must have the same predicate!"
							);
						}
					}
					return predicate;
				});
		}
		return this.memoizedPredicate;
	}

	@Nonnull
	@Override
	public Formula getCloneWithPricePredicateFilteredOutResults() {
		if (this.memoizedClone == null) {
			Assert.isPremiseValid(this.executionContext != null, "The formula hasn't been initialized!");
			// if the entities were prefetched we passed the "is it worthwhile" check
			this.memoizedClone = Optional.ofNullable(this.executionContext.getPrefetchedEntities())
				// ask the alternative solution for filtered price records
				.map(it ->
					this.alternative instanceof FilteredOutPriceRecordAccessor ?
						((FilteredOutPriceRecordAccessor) this.alternative).getCloneWithPricePredicateFilteredOutResults() :
						EmptyFormula.INSTANCE
				)
				// otherwise collect the filtered records from the delegate
				.orElseGet(() -> {
					// collect all FilteredPriceRecordAccessor that were involved in computing delegate result
					final Collection<FilteredOutPriceRecordAccessor> accessors = FormulaFinder.findAmongChildren(
						this, FilteredOutPriceRecordAccessor.class, LookUp.SHALLOW
					);
					final Formula[] filteredOutRecords = new Formula[accessors.size()];
					int index = 0;
					for (FilteredOutPriceRecordAccessor accessor : accessors) {
						filteredOutRecords[index++] = accessor.getCloneWithPricePredicateFilteredOutResults();
					}
					return FormulaFactory.or(filteredOutRecords);
				});
		}
		return this.memoizedClone;
	}

	@Nonnull
	@Override
	public FilteredPriceRecords getFilteredPriceRecords(@Nonnull QueryExecutionContext context) {
		// if the entities were prefetched we passed the "is it worthwhile" check
		return Optional.ofNullable(this.executionContext.getPrefetchedEntities())
			// ask the alternative solution for filtered price records
			.map(it -> {
					if (this.alternative instanceof FilteredPriceRecordAccessor fpra) {
						return fpra.getFilteredPriceRecords(context);
					} else {
						return new ResolvedFilteredPriceRecords();
					}
				}
			)
			// otherwise collect the filtered records from the delegate
			.orElseGet(() -> FilteredPriceRecords.createFromFormulas(this, this.compute(), this.executionContext));
	}

	/**
	 * Tells whether the prefetch alternative can supply selling price records for price sorting.
	 *
	 * @return whether the alternative supplies records for price sorting
	 */
	public boolean hasPrefetchedPriceRecordAccessor() {
		return this.alternative instanceof FilteredPriceRecordAccessor;
	}

	/**
	 * Returns the membership of the prefetch filter, for sorting a price branch under a disjunction or negation.
	 *
	 * @return query entity keys that satisfy the prefetch price filter
	 */
	@Nonnull
	public Bitmap getPrefetchedPriceFilterBitmap() {
		return this.alternative.filter(this.executionContext);
	}

	/**
	 * Exposes per-inner-record histogram observations supplied by the active price filter.
	 *
	 * @return whether the active price filter or delegate supplies per-inner-record observations
	 */
	@Override
	public boolean exposesPerInnerRecordHistogramRecords() {
		if (this.memoizedExposesPerInnerRecordHistogramRecords == null) {
			final SellingPriceAvailableBitmapFilter prefetchedFilter = getPrefetchedHistogramFilter();
			if (prefetchedFilter == null) {
				this.memoizedExposesPerInnerRecordHistogramRecords =
					FilteredPriceRecords.anyAccessorExposesPerInnerRecordHistogram(findInnerAccessors());
			} else {
				// A short-circuited Boolean branch may still have observations for the histogram.
				prefetchedFilter.filter(this.executionContext);
				this.memoizedExposesPerInnerRecordHistogramRecords =
					prefetchedFilter.exposesPerInnerRecordHistogramRecords();
			}
		}
		return this.memoizedExposesPerInnerRecordHistogramRecords;
	}

	/**
	 * Returns the prefetch histogram source when it represents the delegate's price context.
	 *
	 * @return the prefetched accessor, or `null` when the delegate supplies histogram observations
	 */
	@Nullable
	private SellingPriceAvailableBitmapFilter getPrefetchedHistogramFilter() {
		return this.executionContext != null && this.executionContext.getPrefetchedEntities() != null
			&& this.alternative instanceof SellingPriceAvailableBitmapFilter filter
			&& filter.collectsPerInnerRecordHistogramPrices() ? filter : null;
	}

	/**
	 * Collects the observations for each inner record from the active route. The histogram collector adds the
	 * regular selling records of entities without per-inner-record observations.
	 *
	 * @param context current execution context
	 * @return variant observations, or the ordinary price records when the delegate has no variant accessor
	 */
	@Nonnull
	@Override
	public FilteredPriceRecords getFilteredPriceRecordsForHistogram(@Nonnull QueryExecutionContext context) {
		final SellingPriceAvailableBitmapFilter prefetchedFilter = getPrefetchedHistogramFilter();
		if (prefetchedFilter != null) {
			return prefetchedFilter.getFilteredPriceRecordsForHistogram(context);
		}
		final List<FilteredPriceRecordAccessor> exposingAccessors =
			FilteredPriceRecords.collectPerInnerRecordHistogramAccessors(findInnerAccessors());
		if (exposingAccessors.isEmpty()) {
			return getFilteredPriceRecords(context);
		}
		if (exposingAccessors.size() == 1) {
			return exposingAccessors.getFirst().getFilteredPriceRecordsForHistogram(context);
		}
		final PriceRecordContract[] merged = FilteredPriceRecords.mergePerInnerRecordHistogramRecords(
			exposingAccessors, context
		);
		if (merged.length == 0) {
			return ResolvedFilteredPriceRecords.EMPTY;
		}
		return new ResolvedFilteredPriceRecords(merged, SortingForm.NOT_SORTED);
	}

	/**
	 * Shared SHALLOW probe over the delegate sub-tree used by both
	 * {@link #exposesPerInnerRecordHistogramRecords()} and
	 * {@link #getFilteredPriceRecordsForHistogram(QueryExecutionContext)} so the two methods cannot
	 * accidentally diverge on the accessor set they reason about.
	 *
	 * @return inner {@link FilteredPriceRecordAccessor} instances reachable from the delegate at SHALLOW depth
	 */
	@Nonnull
	private Collection<FilteredPriceRecordAccessor> findInnerAccessors() {
		if (this.memoizedInnerAccessors == null) {
			this.memoizedInnerAccessors = FormulaFinder.find(
				getDelegate(), FilteredPriceRecordAccessor.class, LookUp.SHALLOW
			);
		}
		return this.memoizedInnerAccessors;
	}

	@Override
	public boolean providesFulltextScores() {
		return !findInnerScoreAccessors().isEmpty();
	}

	/**
	 * Delegates to the fulltext formula inside {@link #getDelegate()} - on the prefetch path too. A fulltext score is
	 * keyed by primary key and read from the index, never from the entity body, so the delegate's terms rank the
	 * entities the {@link #alternative} filtered exactly as they rank the ones the delegate computed. The alternative
	 * is therefore never asked, unlike for price records, which do live in the entity body. The requesting ordering's
	 * weights travel to the delegate with every scoring call.
	 */
	@Nonnull
	@Override
	public FulltextPhaseOneScorer.Result getFulltextScores(
		@Nonnull int[] candidates,
		@Nonnull Map<Place, Float> weights
	) {
		final List<FulltextScoreAccessor> accessors = findInnerScoreAccessors();
		Assert.isPremiseValid(
			accessors.size() == 1,
			() -> "Selection formula wraps " + accessors.size() + " fulltext score accessors, exactly one expected!"
		);
		return accessors.get(0).getFulltextScores(candidates, weights);
	}

	@Nonnull
	@Override
	public FulltextScoreExplanation explainFulltextScores(
		@Nonnull int[] keys,
		@Nonnull Map<Place, Float> weights
	) {
		final List<FulltextScoreAccessor> accessors = findInnerScoreAccessors();
		Assert.isPremiseValid(
			accessors.size() == 1,
			() -> "Selection formula wraps " + accessors.size() + " fulltext score accessors, exactly one expected!"
		);
		return accessors.get(0).explainFulltextScores(keys, weights);
	}

	/** Forwards the structural origin of the same delegate that supplies the scoring vector. */
	@Nullable
	@Override
	public SourceIdentity getFulltextSourceIdentity() {
		final List<FulltextScoreAccessor> accessors = findInnerScoreAccessors();
		Assert.isPremiseValid(accessors.size() == 1, "A scoring selection needs exactly one text source!");
		return accessors.getFirst().getFulltextSourceIdentity();
	}

	/**
	 * Finds the {@link FulltextScoreAccessor}s with scores to give in the delegate sub-tree, once. The probe is SHALLOW,
	 * so a nested wrapper answers for what it wraps itself.
	 *
	 * @return the inner accessors that provide scores - empty when the delegate holds no fulltext formula
	 */
	@Nonnull
	private List<FulltextScoreAccessor> findInnerScoreAccessors() {
		if (this.memoizedInnerScoreAccessors == null) {
			final Collection<FulltextScoreAccessor> found = FormulaFinder.find(
				getDelegate(), FulltextScoreAccessor.class, LookUp.SHALLOW
			);
			final List<FulltextScoreAccessor> providing = new ArrayList<>(found.size());
			for (final FulltextScoreAccessor accessor : found) {
				if (accessor.providesFulltextScores()) {
					providing.add(accessor);
				}
			}
			this.memoizedInnerScoreAccessors = providing;
		}
		return this.memoizedInnerScoreAccessors;
	}

	@Override
	protected long includeAdditionalHash(@Nonnull LongHashFunction hashFunction) {
		return 0L;
	}

	@Override
	protected long getClassId() {
		return CLASS_ID;
	}

	/*
	 * We need to override this method so that sorting logic will communicate with our implementation and doesn't ask
	 * for filtered price records from this formula {@link #getDelegate()} children which would require computation executed
	 * by the {@link #getDelegate()} which we try to avoid by alternative solution.
	 */

	@Override
	protected long getCostInternal() {
		Assert.isPremiseValid(this.executionContext != null, "The formula hasn't been initialized!");
		return Optional.ofNullable(this.executionContext.getPrefetchedEntities())
			.map(it -> {
				if (this.alternative.getEntityRequire() == null) {
					return 0L;
				}

				return (1 + this.alternative.getEntityRequire().getRequirements().length) * 148L;
			})
			.orElseGet(() -> getDelegate().getCost());
	}

	@Override
	protected long getCostToPerformanceInternal() {
		Assert.isPremiseValid(this.executionContext != null, "The formula hasn't been initialized!");
		return Optional.ofNullable(this.executionContext.getPrefetchedEntities())
			.map(it -> getCost() / Math.max(1, compute().size()))
			.orElseGet(() -> getDelegate().getCostToPerformanceRatio());
	}

	@Nonnull
	@Override
	protected Bitmap computeInternal() {
		Assert.isPremiseValid(this.executionContext != null, "The formula hasn't been initialized!");
		// if the entities were prefetched we passed the "is it worthwhile" check
		if (this.executionContext.isPrefetchExecution()) {
			return this.alternative.filter(this.executionContext);
		} else {
			return getDelegate().compute();
		}
	}

}
