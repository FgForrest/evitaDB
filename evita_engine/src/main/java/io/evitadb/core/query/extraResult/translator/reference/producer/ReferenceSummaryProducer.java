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

package io.evitadb.core.query.extraResult.translator.reference.producer;

import com.carrotsearch.hppc.IntHashSet;
import com.carrotsearch.hppc.IntObjectHashMap;
import com.carrotsearch.hppc.IntObjectMap;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.filter.FacetHaving;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.FilterGroupBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.OrderGroupBy;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.query.require.EntityFetchRequire;
import io.evitadb.api.query.require.EntityGroupFetch;
import io.evitadb.api.query.require.FacetStatisticsDepth;
import io.evitadb.api.query.require.HistogramBehavior;
import io.evitadb.api.query.require.ReferenceSummary;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponseExtraResult;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.FacetStatistics;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.ReferenceGroupStatistics;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.RequestImpact;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.core.expression.trigger.HistogramValueDescriptor;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.OrFormula;
import io.evitadb.core.query.extraResult.ExtraResultProducer;
import io.evitadb.core.query.extraResult.translator.common.RangeCarrierGroup;
import io.evitadb.core.query.extraResult.translator.common.UserFilterRelaxer;
import io.evitadb.core.query.sort.NestedContextSorter;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.function.TriFunction;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.facet.FacetGroupIndex;
import io.evitadb.index.facet.FacetIdIndex;
import io.evitadb.index.facet.FacetIndex;
import io.evitadb.index.facet.FacetReferenceIndex;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.roaringbitmap.RoaringBitmapWriter;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import lombok.Data;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.Collectors;

import static io.evitadb.api.query.QueryConstraints.entityLocaleEquals;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.utils.CollectionUtils.createHashMap;
import static io.evitadb.utils.CollectionUtils.createLinkedHashMap;
import static java.util.Optional.ofNullable;

/**
 * Performs the heavy computation for the reference-summary (and legacy facet-summary) extra result. Instances are
 * created during the planning phase by {@link io.evitadb.core.query.extraResult.translator.reference.ReferenceSummaryTranslator}
 * and {@link io.evitadb.core.query.extraResult.translator.reference.ReferenceSummaryOfReferenceTranslator}; the
 * actual work is deferred to {@link #fabricate(io.evitadb.core.query.QueryExecutionContext)}.
 *
 * **Facet statistics pipeline** (first phase of fabrication):
 *
 * - Gathers all {@link FacetReferenceIndex} entries from the query's target indexes.
 * - Merges per-index data via {@link OrFormula} to produce a complete group-facet → entity PK mapping.
 * - Intersects each facet's entity PK set with {@link #filterFormula} to count only entities in the current
 *   result, and with {@link #filterFormulaWithoutUserFilter} to compute impact projections.
 *
 * **Histogram injection** (second phase — only when histogram requests are registered):
 *
 * - After the facet statistics map is assembled, {@link ReferenceHistogramAccumulator#injectHistograms} rebuilds
 *   each reference's group-statistics collection to attach computed histogram DTOs.
 * - For grouped references, one histogram is computed per group, read from the group's
 *   {@link io.evitadb.index.GroupHistogramEntityIndex}; for non-grouped references, one histogram is computed from the
 *   {@link io.evitadb.index.ReferencedTypeEntityIndex}.
 * - Groups that have histogram data but no facets receive a synthetic {@link io.evitadb.api.requestResponse.extraResult.ReferenceSummary.ReferenceGroupStatistics}
 *   entry so they appear in the response.
 *
 * **Adapter pattern** — the concrete extra-result DTO ({@link ReferenceSummary} vs. the deprecated
 * {@link io.evitadb.api.requestResponse.extraResult.FacetSummary}) is determined by {@link #resultAdapter},
 * which is injected at construction time by the translator. A mixed request (both deprecated and canonical
 * constraints in the same query) creates two independent producer instances, one per adapter.
 *
 * When requested, {@link RequestImpact} is computed for each facet that is not already requested and estimates
 * the potential change in the returned entity count should that facet be added to the filter.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class ReferenceSummaryProducer implements ExtraResultProducer {
	private static final String ERROR_SANITY_CHECK = "Sanity check!";

	/**
	 * Default implementation of the {@link EntityClassifier} fetcher method that simply converts the data into
	 * plain {@link EntityReference} type containing only the data in the input of the function.
	 */
	private static final TriFunction<QueryExecutionContext, String, int[], EntityClassifier[]> ENTITY_REFERENCE_CONVERTER =
		(context, entityType, facetIds) -> {
			final EntityClassifier[] result = new EntityClassifier[facetIds.length];
			for (int i = 0; i < facetIds.length; i++) {
				result[i] = new EntityReference(entityType, facetIds[i]);
			}
			return result;
		};

	/**
	 * Filter formula produces all entity ids that are going to be returned by current query (including user-defined
	 * filter).
	 */
	private final Formula filterFormula;
	/**
	 * Filter formula produces all entity ids that are going to be returned by current query (excluding user-defined
	 * filter).
	 */
	private final Formula filterFormulaWithoutUserFilter;
	/**
	 * Contains references to all {@link FacetIndex#getFacetingEntities()} that were involved in query resolution.
	 */
	private final List<Map<String, FacetReferenceIndex>> facetIndexes;
	/**
	 * Contains index of all requested {@link FacetHaving()} facets in the input query grouped by their
	 * {@link FacetHaving#getReferenceName()}.
	 */
	private final Map<String, Bitmap> requestedFacets;
	/**
	 * Contains the reference summary configuration set specifically for facets of certain reference.
	 * The {@link ReferenceSchema#getName()} is used as a key of this map.
	 */
	@Nonnull
	private final Map<String, ReferenceSummaryRequest> referenceSummaryRequests = createLinkedHashMap(16);
	/**
	 * Per-reference list of histogram requests registered by the {@code histogramStatistics} constraint translator.
	 * The outer key is the reference name; the inner list preserves registration order so multiple requests
	 * for the same reference (distinct histogram names) are evaluated deterministically. Duplicates for the
	 * same histogram name on the same reference are rejected at translator time.
	 */
	@Nonnull
	private final Map<String, List<RegisteredHistogram>> histogramRequests = createLinkedHashMap(8);
	/**
	 * Contains default settings for reference summary construction and entity fetching.
	 */
	@Nullable
	private DefaultReferenceSummaryRequest defaultRequest;
	/**
	 * The raw settings the all-references summary constraint declared, kept so that a second constraint of the
	 * same kind can be compared against it rather than silently replacing it. See
	 * {@link #assertDefaultSummaryNotRedeclared(SummaryDeclaration)}.
	 */
	@Nullable
	private SummaryDeclaration defaultDeclaration;
	/**
	 * The raw settings each reference-specific summary constraint declared, keyed by reference name, for the same
	 * reason as {@link #defaultDeclaration}. See
	 * {@link #assertReferenceSummaryNotRedeclared(String, SummaryDeclaration)}.
	 */
	@Nonnull
	private final Map<String, SummaryDeclaration> referenceDeclarations = createHashMap(8);
	/**
	 * Adapter that wraps the intermediate statistics map into the concrete extra-result DTO.
	 * Picked by the translator — {@link FacetSummaryAdapter} for the deprecated
	 * {@link io.evitadb.api.query.require.FacetSummary} /
	 * {@link io.evitadb.api.query.require.FacetSummaryOfReference} constraints, or
	 * {@link ReferenceSummaryAdapter} for the canonical
	 * {@link io.evitadb.api.query.require.ReferenceSummary} /
	 * {@link io.evitadb.api.query.require.ReferenceSummaryOfReference} constraints. When a
	 * request mixes both constraint forms, two {@link ReferenceSummaryProducer} instances
	 * are registered on the planner — one per adapter class — so both DTOs appear in the
	 * response under their own {@code .class} keys.
	 */
	@Nonnull
	private final ReferenceSummaryResultAdapter<? extends ReferenceGroupStatistics> resultAdapter;

	/**
	 * Returns a function that allows to fetch {@link EntityClassifier} for passed `entityType` and multiple `facetIds`
	 * that represents primary keys of the group entity. The form and richness of the returned {@link EntityClassifier}
	 * is controlled by the passed `entityFetch` argument. The filter predicate supplies this target level's own
	 * locale; without an own opinion the bodies inherit the enclosing execution context's locale.
	 */
	@Nonnull
	private static <T extends EntityFetchRequire>
		TriFunction<QueryExecutionContext, String, int[], EntityClassifier[]> createFetcherFunction(
		@Nonnull QueryExecutionContext executionContext,
		@Nullable T entityFetch,
		@Nullable IntPredicate predicate
	) {
		if (entityFetch == null) {
			return ENTITY_REFERENCE_CONVERTER;
		} else {
			final T enrichedEntityFetch = executionContext.enrichEntityFetch(entityFetch);
			final Locale ownLocale = predicate instanceof FilteringFormulaPredicate filter ?
				QueryUtils.resolveLocale(filter.getFilterBy()) : null;
			return (context, entityType, facetIds) -> {
				if (ownLocale == null) {
					return context.fetchEntities(entityType, facetIds, enrichedEntityFetch)
						.toArray(EntityClassifier[]::new);
				}
				final QueryPlanningContext parentContext = context.getQueryContext();
				final EvitaRequest bodyRequest = parentContext.getEvitaRequest().deriveCopyWith(
					entityType, filterBy(entityLocaleEquals(ownLocale)), null, enrichedEntityFetch
				);
				return parentContext.getEntityCollectionOrThrowException(entityType, "fetch summary bodies")
					.fetchEntities(facetIds, bodyRequest, parentContext.getEvitaSession())
					.toArray(EntityClassifier[]::new);
			};
		}
	}

	public ReferenceSummaryProducer(
		@Nonnull Formula filterFormula,
		@Nonnull Formula filterFormulaWithoutUserFilter,
		@Nonnull List<Map<String, FacetReferenceIndex>> facetIndexes,
		@Nonnull Map<String, Bitmap> requestedFacets,
		@Nonnull ReferenceSummaryResultAdapter<? extends ReferenceGroupStatistics> resultAdapter
	) {
		this.filterFormula = filterFormula;
		this.filterFormulaWithoutUserFilter = filterFormulaWithoutUserFilter;
		this.facetIndexes = facetIndexes;
		this.requestedFacets = requestedFacets;
		this.resultAdapter = resultAdapter;
	}

	/**
	 * Returns the adapter wired into this producer. Used by translators when looking for an
	 * existing producer to reuse — a deprecated translator only reuses a producer whose
	 * adapter is {@link FacetSummaryAdapter}, and vice versa for the canonical translator.
	 */
	@Nonnull
	public ReferenceSummaryResultAdapter<? extends ReferenceGroupStatistics> getResultAdapter() {
		return this.resultAdapter;
	}

	/**
	 * Refuses a second, disagreeing declaration of the all-references summary. Both spellings of the constraint -
	 * `referenceSummary` and the deprecated `facetSummary` - route here, but each spelling owns its own producer
	 * instance, so a disagreement can only come from two constraints of the very same kind. An identical repeat is
	 * folded away; anything else would decide the answer by the order the constraints happen to be written in.
	 *
	 * @param declaration the settings the constraint being translated declares
	 * @throws EvitaInvalidUsageException when a different set of settings was already declared
	 */
	public void assertDefaultSummaryNotRedeclared(@Nonnull SummaryDeclaration declaration) {
		if (this.defaultDeclaration != null && !this.defaultDeclaration.equals(declaration)) {
			final String reason = "Summary of all references is requested twice with different settings - " +
				"the two constraints disagree on " + this.defaultDeclaration.describeDifference(declaration) +
				", and a single result can carry only one of them";
			throw new EvitaInvalidUsageException(reason + ".", reason + ".");
		}
		this.defaultDeclaration = declaration;
	}

	/**
	 * Refuses a second, disagreeing declaration of the summary of one named reference. See
	 * {@link #assertDefaultSummaryNotRedeclared(SummaryDeclaration)} - the rule and the reasoning are the same,
	 * applied per reference name.
	 *
	 * @param referenceName the reference the summary is declared for
	 * @param declaration   the settings the constraint being translated declares
	 * @throws EvitaInvalidUsageException when a different set of settings was already declared for that reference
	 */
	public void assertReferenceSummaryNotRedeclared(
		@Nonnull String referenceName,
		@Nonnull SummaryDeclaration declaration
	) {
		final SummaryDeclaration alreadyDeclared = this.referenceDeclarations.get(referenceName);
		if (alreadyDeclared != null && !alreadyDeclared.equals(declaration)) {
			final String reason = "Summary of reference `" + referenceName + "` is requested twice with different " +
				"settings - the two constraints disagree on " + alreadyDeclared.describeDifference(declaration) +
				", and a single result can carry only one of them";
			throw new EvitaInvalidUsageException(reason + ".", reason + ".");
		}
		this.referenceDeclarations.put(referenceName, declaration);
	}

	/**
	 * Registers the settings of the all-references summary constraint - the entity richness of both the facets and
	 * their groups, the predicates and sorters that shape them, and the statistics depth. They apply to every
	 * reference that no reference-specific constraint claimed through
	 * {@link #requireReferenceReferenceSummary(ReferenceSchemaContract, FacetStatisticsDepth, IntPredicate,
	 * IntPredicate, NestedContextSorter, NestedContextSorter, EntityFetch, EntityGroupFetch)}; a reference that did
	 * get its own constraint takes **all** of its settings from that one and inherits nothing from here.
	 *
	 * The predicates and sorters arrive as functions of the reference schema, because one declaration has to serve
	 * every reference the summary ends up covering, and each of them resolves its own instance.
	 *
	 * @param facetStatisticsDepth      depth of the statistics computed for each facet
	 * @param facetPredicate            resolves the predicate narrowing the facets of a reference, null when none
	 * @param groupPredicate            resolves the predicate narrowing the facet groups of a reference, null when none
	 * @param facetSorter               resolves the sorter ordering the facets of a reference, null when none
	 * @param groupSorter               resolves the sorter ordering the facet groups of a reference, null when none
	 * @param facetEntityRequirement    body to fetch for each facet entity, null when only the primary key is wanted
	 * @param groupEntityRequirement    body to fetch for each group entity, null when only the primary key is wanted
	 */
	public void requireDefaultReferenceSummary(
		@Nonnull FacetStatisticsDepth facetStatisticsDepth,
		@Nullable Function<ReferenceSchemaContract, IntPredicate> facetPredicate,
		@Nullable Function<ReferenceSchemaContract, IntPredicate> groupPredicate,
		@Nullable Function<ReferenceSchemaContract, NestedContextSorter> facetSorter,
		@Nullable Function<ReferenceSchemaContract, NestedContextSorter> groupSorter,
		@Nullable EntityFetch facetEntityRequirement,
		@Nullable EntityGroupFetch groupEntityRequirement
	) {
		this.defaultRequest = new DefaultReferenceSummaryRequest(
			facetPredicate, groupPredicate,
			facetSorter, groupSorter,
			facetEntityRequirement,
			groupEntityRequirement,
			facetStatisticsDepth
		);
	}

	/**
	 * Registers the settings of a reference-specific summary constraint for the passed `referenceSchema`. They
	 * **completely replace** the default settings registered by
	 * {@link #requireDefaultReferenceSummary(FacetStatisticsDepth, Function, Function, Function, Function,
	 * EntityFetch, EntityGroupFetch)} for that one reference - nothing is inherited from them, so the constraint
	 * has to define all of its own requirements. See {@link #resolveReferenceRequest} for the rule.
	 */
	public void requireReferenceReferenceSummary(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull FacetStatisticsDepth facetStatisticsDepth,
		@Nullable IntPredicate facetPredicate,
		@Nullable IntPredicate groupPredicate,
		@Nullable NestedContextSorter facetSorter,
		@Nullable NestedContextSorter groupSorter,
		@Nullable EntityFetch facetEntityRequirement,
		@Nullable EntityGroupFetch groupEntityRequirement
	) {
		this.referenceSummaryRequests.put(
			referenceSchema.getName(),
			new ReferenceSummaryRequest(
				this.referenceSummaryRequests.size() + 1,
				referenceSchema,
				facetPredicate, groupPredicate,
				facetSorter, groupSorter,
				facetEntityRequirement,
				groupEntityRequirement,
				facetStatisticsDepth
			)
		);
	}

	/**
	 * Registers a histogram request for the given reference. Multiple requests for the same reference are
	 * allowed (one per histogram index name); a second registration for the *same* `(referenceName, histogramName)`
	 * pair whose scope set or configuration diverges from the existing one throws, an identical one is ignored.
	 * Triggered by
	 * {@link io.evitadb.core.query.extraResult.translator.reference.ReferenceHistogramStatisticsTranslator}.
	 *
	 * The declaring summary supplies scoped controls during registration. A reference-specific registration governs
	 * the histogram when both forms request it. A generic registration takes any specific override at fabrication.
	 *
	 * @param request the fully-resolved histogram request to register
	 * @param referenceSpecific whether this request comes from a reference-specific summary
	 * @throws EvitaInvalidUsageException when the histogram is already registered with a different scope set, bucket
	 *                                    count, behavior or entity fetch
	 */
	public void addHistogramRequest(@Nonnull HistogramRequest request, boolean referenceSpecific) {
		final String referenceName = request.referenceSchema().getName();
		final List<RegisteredHistogram> existing = this.histogramRequests.computeIfAbsent(
			referenceName, k -> new ArrayList<>(4)
		);
		for (int i = 0; i < existing.size(); i++) {
			final RegisteredHistogram registration = existing.get(i);
			final HistogramRequest already = registration.request();
			if (already.histogramName().equals(request.histogramName())) {
				if (!already.scopes().equals(request.scopes())) {
					throw new EvitaInvalidUsageException(
						"Histogram `" + request.histogramName() + "` on reference `" + referenceName +
							"` was requested for different scope sets " + already.scopes() +
							" and " + request.scopes() + "."
					);
				}
				if (already.bucketCount() != request.bucketCount()
					|| already.behavior() != request.behavior()
					|| !Objects.equals(already.entityFetch(), request.entityFetch())) {
					throw new EvitaInvalidUsageException(
						"Histogram `" + request.histogramName() + "` on reference `" + referenceName +
							"` is requested with conflicting parameters (bucket count, behavior or entity fetch)."
					);
				}
				if (referenceSpecific && !registration.referenceSpecific()) {
					existing.set(i, registerHistogramControls(request, true));
				}
				return;
			}
		}
		existing.add(registerHistogramControls(request, referenceSpecific));
	}

	/**
	 * Captures the specific controls or the declaring generic summary for fabrication.
	 *
	 * @param request the histogram to associate with its summary
	 * @param referenceSpecific whether the declaring summary names one reference
	 * @return the histogram and its resolved controls
	 */
	@Nonnull
	private RegisteredHistogram registerHistogramControls(
		@Nonnull HistogramRequest request, boolean referenceSpecific
	) {
		if (!referenceSpecific) {
			return new RegisteredHistogram(request, null, null, null, Objects.requireNonNull(this.defaultRequest));
		}
		final ReferenceSummaryRequest summary = Objects.requireNonNull(
			this.referenceSummaryRequests.get(request.referenceSchema().getName())
		);
		return createHistogramRegistration(
			request, summary.facetSorter(), summary.groupPredicate(), summary.groupEntityRequirement()
		);
	}

	/**
	 * Builds a histogram registration with the controls of one summary.
	 *
	 * @param request the histogram parameters and processing scopes
	 * @param facetSorter the summary's ordering of tied boundary candidates
	 * @param groupPredicate the summary's predicate for groups
	 * @param groupFetch the summary's group content requirements
	 * @return the histogram with its governing controls
	 */
	@Nonnull
	private static RegisteredHistogram createHistogramRegistration(
		@Nonnull HistogramRequest request,
		@Nullable NestedContextSorter facetSorter,
		@Nullable IntPredicate groupPredicate,
		@Nullable EntityGroupFetch groupFetch
	) {
		return new RegisteredHistogram(
			request, facetSorter, groupPredicate,
			groupFetch == null ? null : new HistogramGroupFetcher(groupFetch, groupPredicate), null
		);
	}

	/**
	 * Entry point for the fabrication phase. Delegates to {@link #doFabricate} which binds the wildcard
	 * in {@link #resultAdapter} to a fresh type variable so the intermediate map stays statically typed.
	 */
	@Nonnull
	@Override
	public EvitaResponseExtraResult fabricate(@Nonnull QueryExecutionContext context) {
		// delegate to a generic helper so the wildcard captured from this.resultAdapter is
		// bound to a fresh type variable T — this way the intermediate
		// Map<String, Collection<T>> lines up with ReferenceSummaryResultAdapter#createResult
		// without any unchecked cast
		return doFabricate(context, this.resultAdapter);
	}

	/**
	 * Creates the resolver of the groups each facet of the reference summary is referenced under. The groups in each
	 * scope come from the global index of the scope - the plan over the global indexes takes them from there, and the
	 * plan over reduced indexes completes the groups the reduced indexes do not know from there too - and a scope
	 * without any reference to the facet makes it a facet without a group there. The entities referencing the facet
	 * under each group come from the indexes the reference summary is computed from, the same indexes the query
	 * searches.
	 *
	 * @param context the query execution context
	 * @return the resolver
	 */
	@Nonnull
	private FacetGroupOccurrences.Resolver createFacetGroupOccurrencesResolver(@Nonnull QueryExecutionContext context) {
		final Set<Scope> scopes = context.getQueryContext().getScopes();
		final Map<Scope, Map<String, FacetReferenceIndex>> globalFacetIndexes = new EnumMap<>(Scope.class);
		for (final Scope scope : scopes) {
			context.getQueryContext().getGlobalEntityIndexIfExists(scope)
				.ifPresent(it -> globalFacetIndexes.put(scope, it.getFacetingEntities()));
		}
		return createFacetGroupOccurrencesResolver(scopes, globalFacetIndexes, this.facetIndexes);
	}

	/**
	 * Creates the resolver of the groups each facet of the reference summary is referenced under - see
	 * {@link #createFacetGroupOccurrencesResolver(QueryExecutionContext)}. A facet referenced under several groups is
	 * listed in each of them, and all of its entries predict the same selection, so the occurrences are resolved once
	 * for the facet and shared by all of its entries - the entities under the group of the entry resolving them come
	 * from the same searched indexes as those of the other groups.
	 *
	 * @param scopes             the scopes of the query
	 * @param globalFacetIndexes the facet indexes of the global index of each scope, indexed by the reference name; a
	 *                           scope without a global index is missing
	 * @param facetIndexes       the facet indexes the reference summary is computed from, the same indexes the query
	 *                           searches
	 * @return the resolver
	 */
	@Nonnull
	static FacetGroupOccurrences.Resolver createFacetGroupOccurrencesResolver(
		@Nonnull Set<Scope> scopes,
		@Nonnull Map<Scope, Map<String, FacetReferenceIndex>> globalFacetIndexes,
		@Nonnull List<Map<String, FacetReferenceIndex>> facetIndexes
	) {
		final Map<String, IntObjectMap<FacetGroupOccurrences>> resolvedOccurrences = createHashMap(8);
		return (referenceSchema, facetId, facetGroupId, facetEntityIds) -> {
			final IntObjectMap<FacetGroupOccurrences> resolvedOccurrencesOfReference =
				resolvedOccurrences.computeIfAbsent(referenceSchema.getName(), it -> new IntObjectHashMap<>(64));
			FacetGroupOccurrences occurrences = resolvedOccurrencesOfReference.get(facetId);
			if (occurrences == null) {
				occurrences = resolveFacetGroupOccurrences(
					scopes, globalFacetIndexes, facetIndexes, referenceSchema.getName(), facetId, facetGroupId,
					facetEntityIds
				);
				resolvedOccurrencesOfReference.put(facetId, occurrences);
			}
			return occurrences;
		};
	}

	/**
	 * Resolves the groups the facet is referenced under in each scope of the query and the entities referencing it
	 * under each of them - see {@link #createFacetGroupOccurrencesResolver(QueryExecutionContext)}.
	 *
	 * @param scopes             the scopes of the query
	 * @param globalFacetIndexes the facet indexes of the global index of each scope, indexed by the reference name
	 * @param facetIndexes       the facet indexes the reference summary is computed from
	 * @param referenceName      the name of the faceted reference
	 * @param facetId            the facet
	 * @param facetGroupId       the group of the entry resolving the occurrences, NULL for the facets without a group
	 * @param facetEntityIds     the entities referencing the facet under that group
	 * @return the occurrences of the facet
	 */
	@Nonnull
	private static FacetGroupOccurrences resolveFacetGroupOccurrences(
		@Nonnull Set<Scope> scopes,
		@Nonnull Map<Scope, Map<String, FacetReferenceIndex>> globalFacetIndexes,
		@Nonnull List<Map<String, FacetReferenceIndex>> facetIndexes,
		@Nonnull String referenceName,
		int facetId,
		@Nullable Integer facetGroupId,
		@Nonnull Bitmap facetEntityIds
	) {
		Map<Scope, List<Integer>> groupsByScope = null;
		for (final Scope scope : scopes) {
			final Map<String, FacetReferenceIndex> globalFacetIndex = globalFacetIndexes.get(scope);
			final FacetReferenceIndex facetReferenceIndex = globalFacetIndex == null ?
				null : globalFacetIndex.get(referenceName);
			if (groupsByScope == null && facetReferenceIndex != null &&
				facetReferenceIndex.isReferencedOnlyUnder(facetId, facetGroupId)) {
				// the scope gives the facet the group of the entry, the same as all the scopes before it
				continue;
			}
			final List<Integer> groups = facetReferenceIndex == null ?
				List.of() : facetReferenceIndex.getGroupsOfFacet(facetId);
			if (groupsByScope == null) {
				groupsByScope = new EnumMap<>(Scope.class);
				for (final Scope previousScope : scopes) {
					if (previousScope == scope) {
						break;
					}
					groupsByScope.put(previousScope, Collections.singletonList(facetGroupId));
				}
			}
			groupsByScope.put(scope, groups);
		}
		if (groupsByScope == null) {
			return FacetGroupOccurrences.singleGroup(facetGroupId, facetEntityIds);
		}
		final List<Integer> groupsInQuery = new ArrayList<>(4);
		final Map<Integer, Bitmap> entityIdsByGroup = createHashMap(8);
		entityIdsByGroup.put(facetGroupId, facetEntityIds);
		for (final List<Integer> groups : groupsByScope.values()) {
			for (final Integer groupId : groups) {
				if (!groupsInQuery.contains(groupId)) {
					groupsInQuery.add(groupId);
					if (!entityIdsByGroup.containsKey(groupId)) {
						entityIdsByGroup.put(groupId, getFacetEntityIds(facetIndexes, referenceName, groupId, facetId));
					}
				}
			}
		}
		return new FacetGroupOccurrences(groupsByScope, groupsInQuery, entityIdsByGroup);
	}

	/**
	 * Returns the entities referencing the facet under the group in the indexes the reference summary is computed
	 * from.
	 *
	 * @param facetIndexes  the facet indexes the reference summary is computed from
	 * @param referenceName the name of the faceted reference
	 * @param groupId       the group, NULL for the references without a group
	 * @param facetId       the facet
	 * @return the entities referencing the facet under the group, empty when no searched index holds such a reference
	 */
	@Nonnull
	private static Bitmap getFacetEntityIds(
		@Nonnull List<Map<String, FacetReferenceIndex>> facetIndexes,
		@Nonnull String referenceName,
		@Nullable Integer groupId,
		int facetId
	) {
		final List<Bitmap> entityIds = new ArrayList<>(4);
		for (final Map<String, FacetReferenceIndex> facetIndex : facetIndexes) {
			final FacetReferenceIndex facetReferenceIndex = facetIndex.get(referenceName);
			final FacetGroupIndex groupIndex = facetReferenceIndex == null ?
				null : facetReferenceIndex.getFacetsInGroup(groupId);
			final FacetIdIndex facetIdIndex = groupIndex == null ? null : groupIndex.getFacetIdIndex(facetId);
			if (facetIdIndex != null) {
				entityIds.add(facetIdIndex.getRecords());
			}
		}
		if (entityIds.isEmpty()) {
			return EmptyBitmap.INSTANCE;
		} else if (entityIds.size() == 1) {
			return entityIds.getFirst();
		} else {
			return new BaseBitmap(
				PersistentRoaringBitmap.or(
					entityIds.stream()
						.map(RoaringBitmapBackedBitmap::getRoaringBitmap)
						.toArray(PersistentRoaringBitmap[]::new)
				)
			);
		}
	}

	/**
	 * Type-capture helper for {@link #fabricate}. Executes the two-phase fabrication:
	 *
	 * **Phase 1 — facet statistics**: streams all {@link FacetReferenceIndex} entries through
	 * {@link FacetGroupStatisticsCollector}, which computes per-facet entity counts and impact projections
	 * and assembles the `Map<String, Collection<T>>` keyed by reference name.
	 *
	 * **Phase 2 — histogram injection**: when {@link #histogramRequests} is non-empty, delegates to
	 * {@link ReferenceHistogramAccumulator#injectHistograms} to attach computed
	 * {@link io.evitadb.api.requestResponse.extraResult.HistogramContract}
	 * DTOs to each matching group-statistics entry. Groups that have histogram data but no facets receive a
	 * synthetic entry.
	 *
	 * The type variable {@code T} binds the wildcard captured from the {@link #resultAdapter} field so that the
	 * intermediate map and the adapter's {@link ReferenceSummaryResultAdapter#createResult} signature align
	 * without an unchecked cast.
	 *
	 * @param context the executing query
	 * @param resultAdapter the adapter that builds the extra result
	 * @param <T> concrete group statistics returned by the adapter
	 * @return the reference summary with facets and histograms
	 */
	@Nonnull
	private <T extends ReferenceGroupStatistics> EvitaResponseExtraResult doFabricate(
		@Nonnull QueryExecutionContext context,
		@Nonnull ReferenceSummaryResultAdapter<T> resultAdapter
	) {
		// create facet calculators - in reaction to the requested depth level
		final MemoizingFacetCalculator universalCalculator = new MemoizingFacetCalculator(
			context, this.filterFormula, this.filterFormulaWithoutUserFilter
		);
		final FacetGroupOccurrences.Resolver facetGroupOccurrencesResolver =
			createFacetGroupOccurrencesResolver(context);
		final AtomicInteger counter = new AtomicInteger();
		final FacetGroupStatisticsCollector<T> collector = new FacetGroupStatisticsCollector<>(
			resultAdapter,
			context,
			// translates Facet#type to EntitySchema#reference#groupType
			referenceName -> context.getSchema().getReferenceOrThrowException(referenceName),
			referenceSchema -> resolveReferenceRequest(referenceSchema, counter),
			this.requestedFacets,
			universalCalculator,
			universalCalculator,
			facetGroupOccurrencesResolver
		);
		// drive the collector imperatively: partition FacetReferenceIndex entries by reference name
		// into per-reference GroupAccumulator maps (matches Collectors.groupingBy semantics — each bucket
		// gets its own fresh supplier state), then run the collector's finisher on each bucket. Avoids
		// the Stream+Collectors.groupingBy+Collectors.mapping pipeline's lambda captures, spliterator
		// state, and collector container allocations on the hot fabrication path.
		final BiConsumer<LinkedHashMap<Integer, GroupAccumulator>, FacetReferenceIndex> accumulator =
			collector.accumulator();
		final Map<String, LinkedHashMap<Integer, GroupAccumulator>> accByReference = createHashMap(
			this.referenceSummaryRequests.isEmpty() ? 8 : this.referenceSummaryRequests.size()
		);
		for (final Map<String, FacetReferenceIndex> facetIndex : this.facetIndexes) {
			for (final FacetReferenceIndex ix : facetIndex.values()) {
				final String referenceName = ix.getReferenceName();
				if (this.defaultRequest == null && !this.referenceSummaryRequests.containsKey(referenceName)) {
					continue;
				}
				accumulator.accept(
					accByReference.computeIfAbsent(referenceName, k -> new LinkedHashMap<>()),
					ix
				);
			}
		}
		Map<String, Collection<T>> statisticsByReferenceName;
		if (accByReference.isEmpty()) {
			statisticsByReferenceName = new HashMap<>();
		} else {
			final Function<LinkedHashMap<Integer, GroupAccumulator>, Collection<T>> finisher = collector.finisher();
			statisticsByReferenceName = createHashMap(accByReference.size());
			for (final Entry<String, LinkedHashMap<Integer, GroupAccumulator>> entry : accByReference.entrySet()) {
				statisticsByReferenceName.put(entry.getKey(), finisher.apply(entry.getValue()));
			}
		}
		if (!this.histogramRequests.isEmpty()) {
			// drop facet-emitted groups for references where the caller asked for histograms but
			// not facet statistics (depth=NONE). Without this, the all-references referenceSummary
			// would surface every faceted group (e.g. CHECKBOX-only Parameter values) with an empty
			// histogramStatistics map. The histogram pipeline will then synthesize histogram-only
			// groups for the references that actually carry histogram data.
			for (final Entry<String, ReferenceSummaryRequest> entry : this.referenceSummaryRequests.entrySet()) {
				if (entry.getValue().facetStatisticsDepth() == FacetStatisticsDepth.NONE
					&& this.histogramRequests.containsKey(entry.getKey())) {
					statisticsByReferenceName.remove(entry.getKey());
				}
			}
			// peel attribute-range carriers so a slider does not contract its own `[min, max]` span;
			// facet and price carriers stay so the histogram still reflects those picks. An EMPTY Optional
			// means every carrier was peeled and nothing mandatory remains - only that maps to null, the
			// catalog-wide superset. A relaxed tree that is itself empty means the opposite, a filter that
			// matches nothing, and is passed through so the accumulator reports no histogram at all rather
			// than the whole catalog's.
			final Formula histogramBaseline = UserFilterRelaxer.relax(
				this.filterFormula, RangeCarrierGroup.ATTRIBUTE_HISTOGRAM
			).orElse(null);
			statisticsByReferenceName = ReferenceHistogramAccumulator.injectHistograms(
				statisticsByReferenceName, resolveHistogramControls(), histogramBaseline, context, resultAdapter
			);
		}
		return resultAdapter.createResult(statisticsByReferenceName);
	}

	/**
	 * Resolves the facet sorter, group predicate and group fetch of every histogram registered by the generic
	 * summary, applying the very rule {@link #resolveReferenceRequest} applies on the facet path: a
	 * reference-specific summary constraint governs the reference it names **entirely**, and the generic constraint
	 * governs every reference that has no specific one. Nothing is inherited across that boundary, so the
	 * histogram-only groups synthesized at {@link FacetStatisticsDepth#NONE} and the facet-emitted groups of the same
	 * reference at {@link FacetStatisticsDepth#COUNTS} always describe the same entities.
	 *
	 * A histogram declared by a reference-specific summary keeps the controls captured at its registration, built in
	 * the processing scopes of its declaring summary, so a sibling summary of the same reference in another
	 * require-level `inScope` cannot replace them.
	 *
	 * @return the histogram registrations of every reference, each with the controls that govern it
	 */
	@Nonnull
	private Map<String, List<RegisteredHistogram>> resolveHistogramControls() {
		Map<String, List<RegisteredHistogram>> resolved = null;
		for (final Entry<String, List<RegisteredHistogram>> entry : this.histogramRequests.entrySet()) {
			final ReferenceSummaryRequest specific = this.referenceSummaryRequests.get(entry.getKey());
			final List<RegisteredHistogram> registrations = entry.getValue();
			List<RegisteredHistogram> overrides = null;
			for (int i = 0; i < registrations.size(); i++) {
				final RegisteredHistogram registration = registrations.get(i);
				final DefaultReferenceSummaryRequest generic = registration.genericSummary();
				if (generic == null) {
					continue;
				}
				if (overrides == null) {
					overrides = new ArrayList<>(registrations);
				}
				final HistogramRequest request = registration.request();
				final ReferenceSchemaContract referenceSchema = request.referenceSchema();
				overrides.set(i, specific == null ?
					createHistogramRegistration(
						request, applyToSchema(generic.facetSorter(), referenceSchema),
						applyToSchema(generic.groupPredicate(), referenceSchema), generic.groupEntityRequirement()
					) :
					createHistogramRegistration(
						request, specific.facetSorter(), specific.groupPredicate(), specific.groupEntityRequirement()
					)
				);
			}
			if (overrides != null) {
				if (resolved == null) {
					resolved = new LinkedHashMap<>(this.histogramRequests);
				}
				resolved.put(entry.getKey(), overrides);
			}
		}
		return resolved == null ? this.histogramRequests : resolved;
	}

	/**
	 * Resolves the {@link ReferenceSummaryRequest} governing the passed reference schema.
	 *
	 * A reference-specific summary constraint - `referenceSummaryOfReference` / `facetSummaryOfReference` - governs
	 * the reference it names **entirely**: it must define all of its own requirements and inherits nothing from
	 * a generic `referenceSummary` / `facetSummary` written beside it, which is what the class javadoc of
	 * {@link ReferenceSummary} and {@link io.evitadb.api.query.require.FacetSummary} has always promised. The generic
	 * constraint keeps governing every reference that has no specific constraint of its own, and
	 * {@link #buildFromDefault(ReferenceSchemaContract, AtomicInteger)} derives its per-schema request for them.
	 *
	 * @param referenceSchema schema of the reference the summary is being computed for
	 * @param counter         running order counter for the requests derived from the generic constraint
	 * @return the governing request; never NULL, because the caller only reaches this method for references either
	 *         constraint covers
	 */
	@Nonnull
	private ReferenceSummaryRequest resolveReferenceRequest(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AtomicInteger counter
	) {
		final ReferenceSummaryRequest specific = this.referenceSummaryRequests.get(
			referenceSchema.getName()
		);
		return specific == null ? buildFromDefault(referenceSchema, counter) : specific;
	}

	/**
	 * Builds a {@link ReferenceSummaryRequest} for a reference that has no explicit per-reference entry,
	 * deriving predicates/sorters from {@link #defaultRequest} via its per-schema functions. Reachable only
	 * when {@link #defaultRequest} is non-null — the upstream filter guarantees that invariant.
	 */
	@Nonnull
	private ReferenceSummaryRequest buildFromDefault(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AtomicInteger counter
	) {
		final DefaultReferenceSummaryRequest fallback = Objects.requireNonNull(this.defaultRequest);
		return new ReferenceSummaryRequest(
			this.referenceSummaryRequests.size() + counter.incrementAndGet(),
			referenceSchema,
			applyToSchema(fallback.facetPredicate(), referenceSchema),
			applyToSchema(fallback.groupPredicate(), referenceSchema),
			applyToSchema(fallback.facetSorter(), referenceSchema),
			applyToSchema(fallback.groupSorter(), referenceSchema),
			fallback.facetEntityRequirement(),
			fallback.groupEntityRequirement(),
			fallback.facetStatisticsDepth()
		);
	}

	/**
	 * Applies a nullable per-schema resolver to the given schema, returning `null` when the resolver is
	 * absent. Lets {@link #buildFromDefault(ReferenceSchemaContract, AtomicInteger)} express the predicate and
	 * sorter derivation from the generic constraint uniformly.
	 */
	@Nullable
	private static <R> R applyToSchema(
		@Nullable Function<ReferenceSchemaContract, R> resolver,
		@Nonnull ReferenceSchemaContract schema
	) {
		return resolver == null ? null : resolver.apply(schema);
	}

	@Nonnull
	@Override
	public String getDescription() {
		if (this.referenceSummaryRequests.size() == 1) {
			return "facet summary for `" + this.referenceSummaryRequests.keySet().iterator().next() + "` references";
		} else {
			return "facet summary for " + this.referenceSummaryRequests.keySet().stream()
				.map(it -> '`' + it + '`')
				.collect(Collectors.joining(" ,")) + " references";
		}
	}

	/**
	 * Collector translates data from {@link FacetReferenceIndex} to {@link ReferenceGroupStatistics}.
	 *
	 * @param <T> the concrete {@link ReferenceGroupStatistics} subtype produced by
	 *            {@link ReferenceSummaryResultAdapter#createGroupStatistics} — keeps the
	 *            collector's output type aligned with the adapter's so the enclosing
	 *            {@code fabricate} method never needs an unchecked cast
	 */
	@RequiredArgsConstructor
	private static class FacetGroupStatisticsCollector<T extends ReferenceGroupStatistics>
		implements Collector<FacetReferenceIndex, LinkedHashMap<Integer, GroupAccumulator>, Collection<T>> {
		/**
		 * The adapter used to create the appropriate {@link ReferenceGroupStatistics} subtype.
		 */
		private final ReferenceSummaryResultAdapter<T> resultAdapter;
		/**
		 * The query execution context to provide access to the schema and other necessary data.
		 */
		private final QueryExecutionContext context;
		/**
		 * Translates {@link FacetHaving#getReferenceName()} to {@link EntitySchema#getReference(String)}.
		 */
		private final Function<String, ReferenceSchemaContract> referenceSchemaLocator;
		/**
		 * Function allowing to locate the appropriate {@link ReferenceSummaryRequest} for facets of particular
		 * {@link ReferenceSchema#getName()}.
		 */
		private final Function<ReferenceSchemaContract, ReferenceSummaryRequest> referenceRequestLocator;
		/**
		 * Contains for each {@link FacetHaving#getType()} set of requested facets.
		 */
		private final Map<String, Bitmap> requestedFacets;
		/**
		 * Facet calculator computes the entity count that relate to each facet.
		 */
		private final FacetCalculator countCalculator;
		/**
		 * Impact calculator computes the potential entity count returned should the facet be selected as well.
		 */
		private final ImpactCalculator impactCalculator;
		/**
		 * Resolves the groups each facet is referenced under.
		 */
		private final FacetGroupOccurrences.Resolver facetGroupOccurrencesResolver;

		/**
		 * Method returns an index of fetched {@link EntityClassifier facet groups} indexed by their primary key
		 * for passed {@link GroupAccumulator} entry.
		 */
		@Nonnull
		private static Map<Integer, EntityClassifier> fetchGroups(
			@Nonnull QueryExecutionContext context,
			@Nonnull Entry<String, List<GroupAccumulator>> entry
		) {
			final List<GroupAccumulator> accs = entry.getValue();
			// Collectors.groupingBy never emits an empty bucket, so accs.get(0) matches the original findFirst() semantics
			final GroupAccumulator groupAcc = accs.getFirst();
			// single pass: size the buffer optimistically and trim only if nulls were skipped
			final int[] buffer = new int[accs.size()];
			int count = 0;
			for (GroupAccumulator acc : accs) {
				final Integer groupId = acc.getGroupId();
				if (groupId != null) {
					buffer[count++] = groupId;
				}
			}
			if (count == 0) {
				return Collections.emptyMap();
			}
			final int[] groupIds = count == buffer.length ? buffer : Arrays.copyOf(buffer, count);
			final EntityClassifier[] fetched = groupAcc.getReferenceSummaryRequest()
				.getGroupEntityFetcher(context, groupAcc.getReferenceSchema())
				.apply(groupIds);
			final Map<Integer, EntityClassifier> result = createLinkedHashMap(fetched.length);
			for (final EntityClassifier classifier : fetched) {
				result.put(classifier.getPrimaryKey(), classifier);
			}
			return result;
		}

		/**
		 * Method returns an index of fetched {@link EntityClassifier facets} indexed by their primary key
		 * for passed {@link GroupAccumulator} entry.
		 */
		@Nonnull
		private static Map<Integer, EntityClassifier> fetchFacetEntities(
			@Nonnull QueryExecutionContext context,
			@Nonnull Entry<String, List<GroupAccumulator>> entry
		) {
			final List<GroupAccumulator> accs = entry.getValue();
			// Collectors.groupingBy never emits an empty bucket, so accs.get(0) matches the original findFirst() semantics
			final GroupAccumulator groupAcc = accs.getFirst();
			// collect distinct facet ids as primitives to avoid the Stream#distinct auto-boxing pipeline
			final IntHashSet distinctFacetIds = new IntHashSet(32);
			for (GroupAccumulator acc : accs) {
				for (final FacetAccumulator facetAcc : acc.getFacetStatistics().values()) {
					distinctFacetIds.add(facetAcc.getFacetId());
				}
			}
			if (distinctFacetIds.isEmpty()) {
				return Collections.emptyMap();
			}
			final int[] facetIds = distinctFacetIds.toArray();
			final EntityClassifier[] fetched = groupAcc.getReferenceSummaryRequest()
				.getFacetEntityFetcher(context, groupAcc.getReferenceSchema())
				.apply(facetIds);
			final Map<Integer, EntityClassifier> result = createLinkedHashMap(fetched.length);
			for (final EntityClassifier classifier : fetched) {
				result.put(classifier.getPrimaryKey(), classifier);
			}
			return result;
		}

		/**
		 * Returns group entity object from the `groupEntitiesIndex` in case the referenced group is managed.
		 */
		@Nullable
		private static EntityClassifier getGroupEntity(
			@Nonnull GroupAccumulator groupAcc,
			@Nonnull ReferenceSchemaContract referenceSchema,
			@Nonnull Map<Integer, EntityClassifier> groupEntitiesIndex
		) {
			if (groupAcc.getGroupId() == null) {
				return null;
			} else if (referenceSchema.isReferencedGroupTypeManaged()) {
				return ofNullable(groupEntitiesIndex.get(groupAcc.getGroupId()))
					.orElseGet(() -> new EntityReference(
						Objects.requireNonNull(referenceSchema.getReferencedGroupType()),
						groupAcc.getGroupId()
					));
			} else {
				return new EntityReference(Objects.requireNonNull(referenceSchema.getReferencedGroupType()), groupAcc.getGroupId());
			}
		}

		/**
		 * Method collects all group ids in the {@link Bitmap} containers and returns them indexed by
		 * {@link ReferenceSchemaContract#getName()}.
		 */
		@Nonnull
		private static Map<String, Bitmap> getGroupIdsByReferenceName(@Nonnull Map<Integer, GroupAccumulator> entityAcc) {
			// in practice all accumulators within a single per-reference bucket share the same reference
			// schema, so the map usually holds a single entry — still keyed by reference name for callers
			// that rely on the grouped shape
			Map<String, RoaringBitmapWriter<PersistentRoaringBitmap>> writers = null;
			for (final GroupAccumulator acc : entityAcc.values()) {
				final Integer groupId = acc.getGroupId();
				if (groupId == null) {
					continue;
				}
				if (writers == null) {
					writers = createHashMap(1);
				}
				writers
					.computeIfAbsent(acc.getReferenceSchema().getName(), k -> RoaringBitmapBackedBitmap.buildWriter())
					.add(groupId);
			}
			if (writers == null) {
				return Map.of();
			}
			final Map<String, Bitmap> result = createHashMap(writers.size());
			for (final Entry<String, RoaringBitmapWriter<PersistentRoaringBitmap>> entry : writers.entrySet()) {
				result.put(entry.getKey(), new BaseBitmap(entry.getValue().get()));
			}
			return result;
		}

		/**
		 * Method fetches facet entity bodies if requested (otherwise simple {@link EntityReference} is used) and
		 * indexes them by their {@link EntityClassifier#getPrimaryKey()} in the maps that are then returned in
		 * index where the key is  {@link ReferenceSchemaContract#getName()}.
		 */
		@Nonnull
		private static Map<String, Map<Integer, EntityClassifier>> getFacetEntitiesIndexedByReferenceName(
			@Nonnull QueryExecutionContext context,
			@Nonnull Collection<GroupAccumulator> entityAcc
		) {
			// group accumulators by reference name in a single pass, then fetch once per group
			final Map<String, List<GroupAccumulator>> accByReference = createHashMap(entityAcc.size());
			for (final GroupAccumulator acc : entityAcc) {
				accByReference.computeIfAbsent(acc.getReferenceSchema().getName(), k -> new ArrayList<>()).add(acc);
			}
			if (accByReference.isEmpty()) {
				return Map.of();
			}
			final Map<String, Map<Integer, EntityClassifier>> result = createHashMap(accByReference.size());
			for (final Entry<String, List<GroupAccumulator>> entry : accByReference.entrySet()) {
				result.put(entry.getKey(), fetchFacetEntities(context, entry));
			}
			return result;
		}

		/**
		 * Method fetches facet group entity bodies if requested (otherwise simple {@link EntityReference} is used) and
		 * indexes them by their {@link EntityClassifier#getPrimaryKey()} in the maps that are then returned in
		 * index where the key is  {@link ReferenceSchemaContract#getName()}.
		 */
		@Nonnull
		private static Map<String, Map<Integer, EntityClassifier>> getGroupEntitiesIndexedByReferenceName(
			@Nonnull QueryExecutionContext context,
			@Nonnull Collection<GroupAccumulator> accumulators
		) {
			// group accumulators with a non-null group id by reference name in a single pass, then fetch once per group
			final Map<String, List<GroupAccumulator>> accByReference = createHashMap(accumulators.size());
			for (final GroupAccumulator acc : accumulators) {
				if (acc.getGroupId() == null) {
					continue;
				}
				accByReference.computeIfAbsent(acc.getReferenceSchema().getName(), k -> new ArrayList<>()).add(acc);
			}
			if (accByReference.isEmpty()) {
				return Map.of();
			}
			final Map<String, Map<Integer, EntityClassifier>> result = createHashMap(accByReference.size());
			for (final Entry<String, List<GroupAccumulator>> entry : accByReference.entrySet()) {
				result.put(entry.getKey(), fetchGroups(context, entry));
			}
			return result;
		}

		/**
		 * This method takes a map of facet statistics and a nested context sorter, and returns an array of sorted
		 * facet primary keys.
		 *
		 * @param theFacetStatistics map of facet statistics, where the key is the facet primary key and the value
		 *                           is the facet accumulator
		 * @param sorter             nested context sorter used for sorting the facets
		 * @param context            the execution fabricating the summary
		 * @return array of sorted facet primary keys
		 */
		@Nonnull
		private static int[] getSortedFacets(
			@Nonnull Map<Integer, FacetAccumulator> theFacetStatistics,
			@Nonnull NestedContextSorter sorter,
			@Nonnull QueryExecutionContext context
		) {
			final RoaringBitmapWriter<PersistentRoaringBitmap> writer = RoaringBitmapBackedBitmap.buildWriter();
			// iterate the accumulators directly to read the facet id as primitive int — avoids boxing each Integer key
			for (final FacetAccumulator facetAcc : theFacetStatistics.values()) {
				writer.add(facetAcc.getFacetId());
			}
			return sorter.sortAndSlice(new BaseBitmap(writer.get()), context);
		}

		/**
		 * Compares two {@link GroupAccumulator} objects based on their facet group summaries.
		 * The comparison logic is as follows:
		 * 1. If the reference schema of o1 and o2 are different, compare based on the order of their facet summary requests.
		 * 2. If the facet summary request of o1 has a group sorter defined, the facet group summaries are sorted using
		 * the sorter. The sorted group summaries are then used to determine the order of o1 and o2 based on their
		 * group ids.
		 * 3. If the facet summary request of o2 has a group sorter defined, the facet group summaries are sorted using
		 * the sorter. The sorted group summaries are then used to determine the order of o1 and o2 based on their
		 * group ids.
		 * 4. If neither o1 or o2 have a group sorter defined and o1's group id is null, o1 is considered greater
		 * than o2.
		 * 5. If neither o1 or o2 have a group sorter defined and o2's group id is null, o1 is considered less than o2.
		 * 6. If neither o1 or o2 have a group sorter defined and both o1 and o2 have group ids, compare based on
		 * their group ids.
		 *
		 * @param groupIdIndex   the index of facet groups by reference name
		 * @param sortedGroupIds the sorted group ids by reference name
		 * @param o1             the first GroupAccumulator object to compare
		 * @param o2             the second GroupAccumulator object to compare
		 * @param groupOrder     nested ordering bound to the execution fabricating the summary
		 * @return a negative integer, zero, or a positive integer as o1 is less than, equal to, or greater than o2
		 */
		private static int compareFacetGroupSummaries(
			@Nonnull Map<String, Bitmap> groupIdIndex,
			@Nonnull Map<String, int[]> sortedGroupIds,
			@Nonnull GroupAccumulator o1,
			@Nonnull GroupAccumulator o2,
			@Nonnull BiFunction<NestedContextSorter, Bitmap, int[]> groupOrder
		) {
			if (o1.getReferenceSchema() != o2.getReferenceSchema()) {
				return Integer.compare(o1.getReferenceSummaryRequest().order(), o2.getReferenceSummaryRequest().order());
			} else if (o1.getReferenceSummaryRequest().groupSorter() != null) {
				final NestedContextSorter sorter = o1.getReferenceSummaryRequest().groupSorter();
				final String referenceName = o1.getReferenceSummaryRequest().referenceSchema().getName();
				int[] sortedEntities = sortedGroupIds.get(referenceName);
				if (sortedEntities == null) {
					sortedEntities = groupOrder.apply(sorter, groupIdIndex.get(referenceName));
					sortedGroupIds.put(referenceName, sortedEntities);
				}
				return Integer.compare(
					ArrayUtils.indexOf(Objects.requireNonNull(o1.getGroupId()), sortedEntities),
					ArrayUtils.indexOf(Objects.requireNonNull(o2.getGroupId()), sortedEntities)
				);
			} else {
				if (o1.getGroupId() == null) {
					return 1;
				} else if (o2.getGroupId() == null) {
					return -1;
				} else {
					return Integer.compare(o1.getGroupId(), o2.getGroupId());
				}
			}
		}

		/**
		 * Returns TRUE if facet with `facetId` of specified `referenceName` was requested by the user.
		 */
		public boolean isRequested(@Nonnull String referenceName, int facetId) {
			final Bitmap bitmap = this.requestedFacets.get(referenceName);
			return bitmap != null && bitmap.contains(facetId);
		}

		@Override
		public Supplier<LinkedHashMap<Integer, GroupAccumulator>> supplier() {
			return LinkedHashMap::new;
		}

		@Override
		public BiConsumer<LinkedHashMap<Integer, GroupAccumulator>, FacetReferenceIndex> accumulator() {
			return (acc, facetEntityTypeIndex) -> {
				final String referenceName = facetEntityTypeIndex.getReferenceName();
				final ReferenceSchemaContract referenceSchema = this.referenceSchemaLocator.apply(referenceName);
				final ReferenceSummaryRequest referenceSummaryRequest = this.referenceRequestLocator.apply(referenceSchema);
				final IntPredicate groupPredicate = referenceSummaryRequest.groupPredicate();
				final IntPredicate facetPredicate = referenceSummaryRequest.facetPredicate();
				final IntPredicate isRequestedResolver = facetId -> isRequested(referenceName, facetId);

				// only a stream-based accessor is exposed on FacetReferenceIndex; iterate it imperatively to avoid the
				// nested Optional/Stream filter allocations present in the previous implementation
				facetEntityTypeIndex.getFacetGroupIndexesAsStream().forEach(groupIx -> {
					if (groupPredicate != null) {
						final Integer groupId = groupIx.getGroupId();
						// preserve the original `ofNullable(groupId).map(predicate::test).orElse(false)` semantics:
						// a group without a group id is skipped when a predicate is supplied
						if (groupId == null || !groupPredicate.test(groupId)) {
							return;
						}
					}
					final GroupAccumulator groupAcc = acc.computeIfAbsent(
						groupIx.getGroupId(),
						gId -> new GroupAccumulator(
							referenceSchema,
							referenceSummaryRequest,
							gId,
							this.countCalculator,
							this.impactCalculator,
							this.facetGroupOccurrencesResolver
						)
					);
					for (final FacetIdIndex facetIx : groupIx.getFacetIdIndexes().values()) {
						if (facetPredicate != null && !facetPredicate.test(facetIx.getFacetId())) {
							continue;
						}
						groupAcc.addStatistics(facetIx, isRequestedResolver);
					}
				});
			};
		}

		@Override
		public BinaryOperator<LinkedHashMap<Integer, GroupAccumulator>> combiner() {
			return (left, right) -> {
				// combine two HashMap<Integer, GroupAccumulator> together, right one is fully merged into left
				right.forEach((key, value) -> left.merge(key, value, GroupAccumulator::combine));
				return left;
			};
		}

		@Override
		public Function<LinkedHashMap<Integer, GroupAccumulator>, Collection<T>> finisher() {
			return entityAcc -> {
				final Map<String, Map<Integer, EntityClassifier>> groupEntities =
					getGroupEntitiesIndexedByReferenceName(this.context, entityAcc.values());
				final Map<String, Map<Integer, EntityClassifier>> facetEntities =
					getFacetEntitiesIndexedByReferenceName(this.context, entityAcc.values());
				final Map<String, Bitmap> groupIdIndex = getGroupIdsByReferenceName(entityAcc);
				final Map<String, int[]> sortedGroupIds = createHashMap(groupIdIndex.size());
				final QueryExecutionContext execution = this.context;
				final BiFunction<NestedContextSorter, Bitmap, int[]> groupOrder = execution.isDryRun() ?
					(sorter, groups) -> sorter.sortAndSlice(groups, execution) : NestedContextSorter::sortAndSlice;

				final GroupAccumulator[] sortedGroups = entityAcc.values().toArray(new GroupAccumulator[0]);
				Arrays.sort(
					sortedGroups,
					(o1, o2) -> compareFacetGroupSummaries(groupIdIndex, sortedGroupIds, o1, o2, groupOrder)
				);

				final List<T> result = new ArrayList<>(sortedGroups.length);
				for (final GroupAccumulator groupAcc : sortedGroups) {
					final Map<Integer, FacetAccumulator> theFacetStatistics = groupAcc.getFacetStatistics();
					if (theFacetStatistics.isEmpty()) {
						continue;
					}
					final ReferenceSchemaContract referenceSchema = groupAcc.getReferenceSchema();

					// flatten per-facet entity id bitmaps into a sized array — replaces the allocation-heavy
					// flatMap+toArray pipeline used previously
					int totalBitmapCount = 0;
					for (final FacetAccumulator fa : theFacetStatistics.values()) {
						totalBitmapCount += fa.getFacetEntityIds().size();
					}
					final Bitmap[] allFacetEntityIds = new Bitmap[totalBitmapCount];
					int bitmapIdx = 0;
					for (final FacetAccumulator fa : theFacetStatistics.values()) {
						for (final Bitmap bitmap : fa.getFacetEntityIds()) {
							allFacetEntityIds[bitmapIdx++] = bitmap;
						}
					}

					final Formula entityMatchingAnyOfGroupFacetFormula = this.countCalculator.createGroupCountFormula(
						referenceSchema, groupAcc.getGroupId(), allFacetEntityIds
					);
					final int entityMatchingAnyOfGroupFacet = entityMatchingAnyOfGroupFacetFormula.compute().size();
					if (entityMatchingAnyOfGroupFacet == 0) {
						continue;
					}

					final Map<Integer, EntityClassifier> facetEntitiesIndex =
						Objects.requireNonNull(facetEntities.get(referenceSchema.getName()));
					final NestedContextSorter facetSorter = groupAcc.getReferenceSummaryRequest().facetSorter();

					// materialize the facet iteration order without wrapping each facet in an Optional; when a sorter
					// supplies an id missing from the map we preserve the prior `filter(Objects::nonNull)` behaviour
					// by leaving a null slot in the array and skipping it below
					final FacetAccumulator[] orderedFacets;
					if (facetSorter != null) {
						final int[] sortedIds = getSortedFacets(theFacetStatistics, facetSorter, this.context);
						orderedFacets = new FacetAccumulator[sortedIds.length];
						for (int i = 0; i < sortedIds.length; i++) {
							orderedFacets[i] = theFacetStatistics.get(sortedIds[i]);
						}
					} else {
						orderedFacets = theFacetStatistics.values().toArray(new FacetAccumulator[0]);
						Arrays.sort(orderedFacets, Comparator.comparingInt(FacetAccumulator::getFacetId));
					}

					final LinkedHashMap<Integer, FacetStatistics> facetStatistics = createLinkedHashMap(orderedFacets.length);
					for (final FacetAccumulator fa : orderedFacets) {
						if (fa == null) {
							continue;
						}
						if (!fa.hasAnyResults()) {
							continue;
						}
						final EntityClassifier ec = facetEntitiesIndex.get(fa.getFacetId());
						if (ec == null) {
							continue;
						}
						final FacetStatistics stats = fa.toFacetStatistics(ec);
						if (facetStatistics.put(stats.getFacetEntity().getPrimaryKey(), stats) != null) {
							throw new IllegalStateException("Unexpectedly found two facets in stream!");
						}
					}

					final Map<Integer, EntityClassifier> groupEntitiesIndex = groupEntities.get(referenceSchema.getName());
					final EntityClassifier groupEntity = getGroupEntity(groupAcc, referenceSchema, groupEntitiesIndex);
					final T groupStats = this.resultAdapter.createGroupStatistics(
						referenceSchema,
						groupEntity,
						entityMatchingAnyOfGroupFacet,
						facetStatistics,
						Map.of()
					);
					if (!groupStats.getFacetStatistics().isEmpty() || !groupStats.getHistogramStatistics().isEmpty()) {
						result.add(groupStats);
					}
				}
				return result;
			};
		}

		@Override
		public Set<Characteristics> characteristics() {
			return Set.of(Characteristics.UNORDERED);
		}
	}

	/**
	 * This mutable accumulator contains statistics for all facets of same `entityType` and `groupId`.
	 */
	@Data
	private static class GroupAccumulator {
		/**
		 * Contains {@link ReferenceSchema} related to {@link FacetHaving#getReferenceName()}.
		 */
		@Nonnull private final ReferenceSchemaContract referenceSchema;
		/**
		 * Contains configuration of the facet summary requirement that controls output of this accumulator.
		 */
		@Nonnull private final ReferenceSummaryRequest referenceSummaryRequest;
		/**
		 * Contains group id of the facets in this accumulator.
		 */
		@Nullable private final Integer groupId;
		/**
		 * Facet calculator computes the entity count that relate to each facet.
		 */
		private final FacetCalculator countCalculator;
		/**
		 * Impact calculator computes the potential entity count returned should the facet be selected as well.
		 */
		private final ImpactCalculator impactCalculator;
		/**
		 * Resolves the groups each facet is referenced under.
		 */
		private final FacetGroupOccurrences.Resolver facetGroupOccurrencesResolver;
		/**
		 * Contains statistic accumulator for each of the facet.
		 */
		private final Map<Integer, FacetAccumulator> facetStatistics = createLinkedHashMap(32);

		public GroupAccumulator(
			@Nonnull ReferenceSchemaContract referenceSchema,
			@Nonnull ReferenceSummaryRequest referenceSummaryRequest,
			@Nullable Integer groupId,
			@Nonnull FacetCalculator countCalculator,
			@Nonnull ImpactCalculator impactCalculator,
			@Nonnull FacetGroupOccurrences.Resolver facetGroupOccurrencesResolver
		) {
			this.referenceSchema = referenceSchema;
			this.referenceSummaryRequest = referenceSummaryRequest;
			this.groupId = groupId;
			this.countCalculator = countCalculator;
			this.facetGroupOccurrencesResolver = facetGroupOccurrencesResolver;
			// gate on the depth that WANTS the impact, not on the one that does not: testing for COUNTS sent
			// NONE - documented as the cheapest depth - down the same branch as IMPACT, the most expensive one
			this.impactCalculator = referenceSummaryRequest.facetStatisticsDepth() == FacetStatisticsDepth.IMPACT ?
				impactCalculator : ImpactCalculator.NO_IMPACT;
		}

		/**
		 * Registers new {@link FacetAccumulator} statistics in the local state.
		 */
		public void addStatistics(
			@Nonnull FacetIdIndex facetIx,
			@Nonnull IntPredicate requestedResolver
		) {
			this.facetStatistics.compute(
				facetIx.getFacetId(),
				(fId, facetAccumulator) -> {
					final FacetAccumulator newAccumulator = new FacetAccumulator(
						this.referenceSchema,
						fId,
						this.groupId,
						requestedResolver.test(fId),
						facetIx.getRecords(),
						this.countCalculator,
						this.impactCalculator,
						this.facetGroupOccurrencesResolver
					);
					if (facetAccumulator == null) {
						return newAccumulator;
					} else {
						return facetAccumulator.combine(newAccumulator);
					}
				}
			);
		}

		/**
		 * Combines two GroupAccumulator together. It adds everything from the `otherAccumulator` to self
		 * instance and returns self.
		 */
		public GroupAccumulator combine(GroupAccumulator otherAccumulator) {
			Assert.isPremiseValid(this.referenceSchema.equals(otherAccumulator.referenceSchema), ERROR_SANITY_CHECK);
			Assert.isPremiseValid(Objects.equals(this.groupId, otherAccumulator.groupId), ERROR_SANITY_CHECK);
			otherAccumulator.getFacetStatistics()
				.forEach((key, value) -> this.facetStatistics.merge(key, value, FacetAccumulator::combine));
			return this;
		}

	}

	/**
	 * This mutable accumulator contains statistics for single facet.
	 */
	@Data
	private static class FacetAccumulator {
		private static final Formula[] EMPTY_INT_FORMULA = Formula.EMPTY_FORMULA_ARRAY;
		private static final Bitmap[] EMPTY_BITMAP = new Bitmap[0];
		/**
		 * Contains {@link ReferenceSchema}.
		 */
		private final ReferenceSchemaContract referenceSchema;
		/**
		 * Contains facet group id - primary key of {@link ReferenceSchema#getReferencedGroupType()} entity.
		 */
		private final Integer facetGroupId;
		/**
		 * Contains facetId - primary key of {@link ReferenceSchema#getReferencedEntityType()} entity.
		 */
		@Getter private final int facetId;
		/**
		 * Contains TRUE if this particular facet was requested by in the input query.
		 */
		private final boolean requested;
		/**
		 * Facet calculator computes the entity count that relate to each facet.
		 */
		private final FacetCalculator countCalculator;
		/**
		 * Impact calculator computes the potential entity count returned should the facet be selected as well.
		 */
		private final ImpactCalculator impactCalculator;
		/**
		 * Resolves the groups the facet is referenced under.
		 */
		private final FacetGroupOccurrences.Resolver facetGroupOccurrencesResolver;
		/**
		 * The groups the facet is referenced under, resolved once all the indexes have been accumulated.
		 */
		@Nullable private FacetGroupOccurrences facetGroupOccurrences;
		/**
		 * Contains finished result formula so that {@link #getCount()} can be called multiple times without performance
		 * penalty.
		 */
		private Formula resultFormula;
		/**
		 * The count of the entry, -1 until computed - the count formula is shared by the facets of the same relations
		 * and its facet is replaced by every facet computed after this one, so the count is kept rather than
		 * recomputed.
		 */
		private int count = -1;
		/**
		 * Contains bitmaps of all entity primary keys that posses this facet. All bitmaps need to be combined with OR
		 * relation in order to get full entity primary key list.
		 */
		private List<Bitmap> facetEntityIds = new ArrayList<>(4);
		/**
		 * Cached snapshot of {@link #facetEntityIds} converted to an array. Invalidated whenever {@link #facetEntityIds}
		 * is mutated — currently only in {@link #combine(FacetAccumulator)}.
		 */
		@Nullable private Bitmap[] facetEntityIdsArray;

		public FacetAccumulator(
			@Nonnull ReferenceSchemaContract referenceSchema,
			int facetId,
			@Nullable Integer facetGroupId,
			boolean requested,
			@Nonnull Bitmap facetEntityIds,
			@Nonnull FacetCalculator countCalculator,
			@Nonnull ImpactCalculator impactCalculator,
			@Nonnull FacetGroupOccurrences.Resolver facetGroupOccurrencesResolver
		) {
			this.referenceSchema = referenceSchema;
			this.facetId = facetId;
			this.facetGroupId = facetGroupId;
			this.requested = requested;
			this.countCalculator = countCalculator;
			this.impactCalculator = impactCalculator;
			this.facetGroupOccurrencesResolver = facetGroupOccurrencesResolver;
			this.facetEntityIds.add(facetEntityIds);
		}

		/**
		 * Produces final result of this accumulator.
		 */
		public FacetStatistics toFacetStatistics(@Nonnull EntityClassifier facetEntity) {
			return new FacetStatistics(facetEntity, this.requested, getCount(), getImpact());
		}

		/**
		 * Returns the impact of adding the facet to the selection, which selects it in every group it is referenced
		 * under - every entry of the facet predicts the same selection, so the first one computes the impact for all.
		 *
		 * @return the impact, NULL when it is not requested
		 */
		@Nullable
		private RequestImpact getImpact() {
			if (this.impactCalculator == ImpactCalculator.NO_IMPACT) {
				// only the impact needs the groups the facet is referenced under, so they are not resolved at all
				return null;
			}
			final FacetGroupOccurrences occurrences = getFacetGroupOccurrences();
			return occurrences.computeImpactIfAbsent(
				() -> this.impactCalculator.calculateImpact(
					this.referenceSchema, this.facetId, this.facetGroupId, this.requested,
					getEntityIdsArray(), occurrences
				)
			);
		}

		/**
		 * Returns a lazily memoized array view of {@link #facetEntityIds}. The array is cached to avoid repeated
		 * allocation on hot paths ({@link #getCount()} and {@link #toFacetStatistics}) and is only invalidated when
		 * the backing list is mutated.
		 */
		@Nonnull
		private Bitmap[] getEntityIdsArray() {
			Bitmap[] array = this.facetEntityIdsArray;
			if (array == null) {
				array = this.facetEntityIds.toArray(EMPTY_BITMAP);
				this.facetEntityIdsArray = array;
			}
			return array;
		}

		/**
		 * Returns the groups the facet is referenced under, resolved lazily - only after all the indexes have been
		 * accumulated, because the entities referencing the facet under its own group come from all of them.
		 */
		@Nonnull
		private FacetGroupOccurrences getFacetGroupOccurrences() {
			FacetGroupOccurrences occurrences = this.facetGroupOccurrences;
			if (occurrences == null) {
				final Bitmap[] entityIds = getEntityIdsArray();
				occurrences = this.facetGroupOccurrencesResolver.resolve(
					this.referenceSchema, this.facetId, this.facetGroupId,
					entityIds.length == 1 ?
						entityIds[0] :
						new BaseBitmap(
							PersistentRoaringBitmap.or(
								Arrays.stream(entityIds)
									.map(RoaringBitmapBackedBitmap::getRoaringBitmap)
									.toArray(PersistentRoaringBitmap[]::new)
							)
						)
				);
				this.facetGroupOccurrences = occurrences;
			}
			return occurrences;
		}

		/**
		 * Combines two FacetAccumulator together. It adds everything from the `otherAccumulator` to self
		 * instance and returns self.
		 */
		public FacetAccumulator combine(FacetAccumulator otherAccumulator) {
			Assert.isPremiseValid(this.facetId == otherAccumulator.facetId, ERROR_SANITY_CHECK);
			Assert.isPremiseValid(this.requested == otherAccumulator.requested, ERROR_SANITY_CHECK);
			this.facetEntityIds.addAll(otherAccumulator.getFacetEntityIds());
			this.facetEntityIdsArray = null;
			this.facetGroupOccurrences = null;
			this.count = -1;
			return this;
		}

		/**
		 * Returns true if there is at least one entity in the query result that has this facet under the group of this
		 * entry.
		 */
		public boolean hasAnyResults() {
			return getCount() > 0;
		}

		/**
		 * Returns count of all entities in the query response that has this facet under the group of this entry - the
		 * entries of a facet referenced under several groups each count the entities referencing it under their own
		 * group.
		 */
		public int getCount() {
			if (this.count < 0) {
				this.count = computeCount();
			}
			return this.count;
		}

		/**
		 * Computes count of all entities in the query response that has this facet under the group of this entry.
		 */
		private int computeCount() {
			if (this.resultFormula == null) {
				// we need to combine all collected facet formulas and then AND them with base formula to get rid
				// of entity primary keys that haven't passed the filter logic
				this.resultFormula = this.countCalculator.createCountFormula(
					this.referenceSchema, this.facetId, this.facetGroupId, getEntityIdsArray()
				);
			}
			// this is the most expensive call in this very class
			return this.resultFormula.compute().size();
		}
	}

	/**
	 * Record captures the facet summary requirements.
	 */
	@RequiredArgsConstructor
	private static class ReferenceSummaryRequest {
		private final int order;
		private final @Nonnull ReferenceSchemaContract referenceSchema;
		private final @Nullable IntPredicate facetPredicate;
		private final @Nullable IntPredicate groupPredicate;
		private final @Nullable NestedContextSorter facetSorter;
		private final @Nullable NestedContextSorter groupSorter;
		private final @Nullable EntityFetch facetEntityRequirement;
		private final @Nullable EntityGroupFetch groupEntityRequirement;
		private final @Nonnull FacetStatisticsDepth facetStatisticsDepth;
		private Function<int[], EntityClassifier[]> entityFetcherFunction;
		private Function<int[], EntityClassifier[]> entityGroupFetcherFunction;

		public int order() {
			return this.order;
		}

		@Nonnull
		public ReferenceSchemaContract referenceSchema() {
			return this.referenceSchema;
		}

		@Nullable
		public IntPredicate facetPredicate() {
			return this.facetPredicate;
		}

		@Nullable
		public IntPredicate groupPredicate() {
			return this.groupPredicate;
		}

		@Nullable
		public NestedContextSorter facetSorter() {
			return this.facetSorter;
		}

		@Nullable
		public NestedContextSorter groupSorter() {
			return this.groupSorter;
		}

		@Nullable
		public EntityFetch facetEntityRequirement() {
			return this.facetEntityRequirement;
		}

		@Nullable
		public EntityGroupFetch groupEntityRequirement() {
			return this.groupEntityRequirement;
		}

		@Nonnull
		public FacetStatisticsDepth facetStatisticsDepth() {
			return this.facetStatisticsDepth;
		}

		/**
		 * Returns a function that fetches an array of {@link EntityClassifier} instances based on the provided facet IDs.
		 * The function is initialized depending on whether the referenced entity type in the schema is managed.
		 *
		 * @param context the {@link QueryExecutionContext} containing the execution context for queries
		 * @param referenceSchema the {@link ReferenceSchemaContract} defining the schema for the referenced entity
		 * @return a {@link Function} that maps an array of facet IDs to an array of {@link EntityClassifier}
		 */
		@Nonnull
		public Function<int[], EntityClassifier[]> getFacetEntityFetcher(
			@Nonnull QueryExecutionContext context,
			@Nonnull ReferenceSchemaContract referenceSchema
		) {
			if (this.entityFetcherFunction == null) {
				this.entityFetcherFunction = referenceSchema.isReferencedEntityTypeManaged() ?
					facetIds -> createFetcherFunction(context, this.facetEntityRequirement, this.facetPredicate)
						.apply(context, referenceSchema.getReferencedEntityType(), facetIds) :
					facetIds -> ENTITY_REFERENCE_CONVERTER
						.apply(context, referenceSchema.getReferencedEntityType(), facetIds);
			}
			return this.entityFetcherFunction;
		}

		/**
		 * Returns a function that can fetch a group of {@link EntityClassifier} instances based on the provided group IDs.
		 * The function is initialized based on whether the referenced group type in the provided schema is managed.
		 *
		 * @param context the {@link QueryExecutionContext} containing the execution context for queries.
		 * @param referenceSchema the {@link ReferenceSchemaContract} that defines the schema for the referenced group.
		 * @return a {@link Function} that maps an array of group IDs to an array of {@link EntityClassifier}.
		 */
		@Nonnull
		public Function<int[], EntityClassifier[]> getGroupEntityFetcher(
			@Nonnull QueryExecutionContext context,
			@Nonnull ReferenceSchemaContract referenceSchema
		) {
			if (this.entityGroupFetcherFunction == null) {
				this.entityGroupFetcherFunction = referenceSchema.isReferencedGroupTypeManaged() ?
					groupIds -> createFetcherFunction(context, this.groupEntityRequirement, this.groupPredicate)
						.apply(context, Objects.requireNonNull(referenceSchema.getReferencedGroupType()), groupIds) :
					groupIds -> ENTITY_REFERENCE_CONVERTER
						.apply(context, Objects.requireNonNull(referenceSchema.getReferencedGroupType()), groupIds);
			}
			return this.entityGroupFetcherFunction;
		}

	}

	/**
	 * Record captures the facet summary requirements.
	 *
	 * @param facetStatisticsDepth Contains {@link io.evitadb.api.query.require.ReferenceSummary#getStatisticsDepth()}
	 *                             information.
	 */
	private record DefaultReferenceSummaryRequest(
		@Nullable Function<ReferenceSchemaContract, IntPredicate> facetPredicate,
		@Nullable Function<ReferenceSchemaContract, IntPredicate> groupPredicate,
		@Nullable Function<ReferenceSchemaContract, NestedContextSorter> facetSorter,
		@Nullable Function<ReferenceSchemaContract, NestedContextSorter> groupSorter,
		@Nullable EntityFetch facetEntityRequirement,
		@Nullable EntityGroupFetch groupEntityRequirement,
		@Nonnull FacetStatisticsDepth facetStatisticsDepth
	) {

	}

	/**
	 * Histogram with specific controls or a generic summary whose controls resolve at fabrication.
	 *
	 * @param request the histogram parameters and processing scopes
	 * @param facetSorter the sort order for tied boundary candidates, or null for PK order
	 * @param groupPredicate limits the groups considered by this histogram, or null for all groups
	 * @param groupFetcher fetches groups created by this histogram, or null for bare group references
	 * @param genericSummary the declaring generic summary, or null when controls are resolved
	 */
	record RegisteredHistogram(
		@Nonnull HistogramRequest request,
		@Nullable NestedContextSorter facetSorter,
		@Nullable IntPredicate groupPredicate,
		@Nullable HistogramGroupFetcher groupFetcher,
		@Nullable DefaultReferenceSummaryRequest genericSummary
	) {
		/**
		 * Identifies registrations with the controls captured from a specific summary.
		 *
		 * @return whether this registration has no generic summary to resolve
		 */
		boolean referenceSpecific() {
			return this.genericSummary == null;
		}
	}

	/**
	 * Group content and locale information captured from a summary that requests histogram group entities.
	 *
	 * @param requirement the group entity requirements
	 * @param predicate the summary's group predicate, which can specify the group's locale
	 */
	record HistogramGroupFetcher(@Nonnull EntityGroupFetch requirement, @Nullable IntPredicate predicate) {
		/**
		 * Fetches the requested group bodies using the same enrichment as facet group content.
		 *
		 * @param context the executing query
		 * @param referenceSchema the reference whose group entities to load
		 * @param groupIds the groups that need bodies
		 * @return the loaded group entities
		 */
		@Nonnull
		EntityClassifier[] fetch(
			@Nonnull QueryExecutionContext context,
			@Nonnull ReferenceSchemaContract referenceSchema,
			@Nonnull int[] groupIds
		) {
			return createFetcherFunction(context, this.requirement, this.predicate)
				.apply(context, Objects.requireNonNull(referenceSchema.getReferencedGroupType()), groupIds);
		}
	}

	/**
	 * Immutable descriptor of a single `histogramStatistics` request registered against a reference by the
	 * translator. Holds everything the computer needs to derive bucket data at fabrication time without
	 * having to re-inspect the request tree.
	 *
	 * @param referenceSchema  the reference on which this histogram is defined
	 * @param histogramName    the histogram index name (must exist on the reference schema in every active scope)
	 * @param bucketCount      number of buckets requested by the client
	 * @param behavior         histogram-behavior flag controlling bucket layout and empty-bucket suppression
	 * @param locale           locale used to pick the correct {@code FilterIndex} when the source attribute is
	 *                         localized; `null` otherwise
	 * @param scopes           processing scopes in which to compute the histogram - every searched scope, or the
	 *                         scope of an enclosing require-level `inScope`; two requests for one histogram must
	 *                         carry equal sets
	 * @param valueDescriptor  resolved metadata about the source attribute (entity vs reference, type, default)
	 * @param entityFetch              optional `EntityFetch` controlling boundary entity richness; `null` → plain
	 *                                 {@code EntityReference} classifier
	 * @param requestedRangesByGroupPk optional `[lo, hi]` ranges extracted from `userFilter → histogramHaving(...)`
	 *                                 siblings, keyed by resolved group PK. The sentinel key
	 *                                 {@link #NON_GROUPED_SENTINEL} is reserved for a `histogramHaving` without a
	 *                                 `groupSelector`. An empty map means no range restriction was requested.
	 */
	public record HistogramRequest(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String histogramName,
		int bucketCount,
		@Nonnull HistogramBehavior behavior,
		@Nullable Locale locale,
		@Nonnull Set<Scope> scopes,
		@Nonnull HistogramValueDescriptor valueDescriptor,
		@Nullable EntityFetch entityFetch,
		@Nonnull Map<Integer, RequestedBucketRange> requestedRangesByGroupPk
	) {
		/**
		 * Sentinel group PK used as the map key for a `histogramHaving` that omits its `groupSelector`. Derived from
		 * {@link EvitaDataTypes#RESERVED_PRIMARY_KEY} — the primary key evitaDB never assigns to a real entity —
		 * which is what makes it usable as a sentinel here. Client-supplied group entity PKs carrying the reserved
		 * value collide with this slot and are rejected by `ReferenceHistogramAccumulator` with a hard throw.
		 */
		public static final int NON_GROUPED_SENTINEL = EvitaDataTypes.RESERVED_PRIMARY_KEY;
	}

	/**
	 * Inclusive numeric range `[from, to]` extracted from a
	 * {@code userFilter → histogramHaving(refName, histName, from, to, groupSelector?)} constraint.
	 * Used by the computer to flag per-bucket {@code requested} at bucket-value granularity.
	 *
	 * @param from lower bound (inclusive); `null` means "no lower bound"
	 * @param to   upper bound (inclusive); `null` means "no upper bound"
	 */
	public record RequestedBucketRange(
		@Nullable BigDecimal from,
		@Nullable BigDecimal to
	) {
	}

	/**
	 * The settings a single summary constraint declares, in the shape they were written in. It exists purely so
	 * that two constraints aimed at one target can be compared: the built request carries predicates and sorters,
	 * which are lambdas and never equal even when two constraints are identical.
	 *
	 * @param statisticsDepth            requested depth of the computed statistics
	 * @param referenceEntityRequirement body of the referenced entity, `null` when only references are returned
	 * @param groupEntityRequirement     body of the group entity, `null` when only group references are returned
	 * @param filterBy                   filter narrowing the individual references, `null` when none was declared
	 * @param filterGroupBy              filter narrowing the reference groups, `null` when none was declared
	 * @param orderBy                    order of the individual references, `null` when none was declared
	 * @param orderGroupBy               order of the reference groups, `null` when none was declared
	 */
	public record SummaryDeclaration(
		@Nonnull FacetStatisticsDepth statisticsDepth,
		@Nullable EntityFetch referenceEntityRequirement,
		@Nullable EntityGroupFetch groupEntityRequirement,
		@Nullable FilterBy filterBy,
		@Nullable FilterGroupBy filterGroupBy,
		@Nullable OrderBy orderBy,
		@Nullable OrderGroupBy orderGroupBy
	) {

		/**
		 * Names the parts on which this declaration and the passed one disagree, so that the refusal can say what
		 * the client has to reconcile instead of merely that something differs.
		 *
		 * @param another the competing declaration
		 * @return a human readable enumeration of the differing parts
		 */
		@Nonnull
		public String describeDifference(@Nonnull SummaryDeclaration another) {
			final StringBuilder result = new StringBuilder(128);
			appendDifference(result, "statistics depth", this.statisticsDepth, another.statisticsDepth);
			appendDifference(result, "entity body", this.referenceEntityRequirement, another.referenceEntityRequirement);
			appendDifference(result, "group entity body", this.groupEntityRequirement, another.groupEntityRequirement);
			appendDifference(result, "filterBy", this.filterBy, another.filterBy);
			appendDifference(result, "filterGroupBy", this.filterGroupBy, another.filterGroupBy);
			appendDifference(result, "orderBy", this.orderBy, another.orderBy);
			appendDifference(result, "orderGroupBy", this.orderGroupBy, another.orderGroupBy);
			return result.toString();
		}

		/**
		 * Appends `<name> (<first> and <second>)` to the builder when the two values differ.
		 */
		private static void appendDifference(
			@Nonnull StringBuilder result,
			@Nonnull String name,
			@Nullable Object first,
			@Nullable Object second
		) {
			if (!Objects.equals(first, second)) {
				if (!result.isEmpty()) {
					result.append(", ");
				}
				result.append(name).append(" (").append(first).append(" and ").append(second).append(')');
			}
		}

	}

}
