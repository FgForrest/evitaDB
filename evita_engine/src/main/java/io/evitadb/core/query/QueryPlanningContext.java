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

package io.evitadb.core.query;

import com.carrotsearch.hppc.IntObjectHashMap;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.EntityCollectionRequiredException;
import io.evitadb.api.exception.EntityNotManagedException;
import io.evitadb.api.exception.ReferenceNotFoundException;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.And;
import io.evitadb.api.query.filter.EntityPrimaryKeyBetween;
import io.evitadb.api.query.filter.EntityPrimaryKeyGreaterThan;
import io.evitadb.api.query.filter.EntityPrimaryKeyGreaterThanEquals;
import io.evitadb.api.query.filter.EntityPrimaryKeyInSet;
import io.evitadb.api.query.filter.EntityPrimaryKeyLessThan;
import io.evitadb.api.query.filter.EntityPrimaryKeyLessThanEquals;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.HierarchyFilterConstraint;
import io.evitadb.api.query.filter.HierarchyWithin;
import io.evitadb.api.query.filter.Not;
import io.evitadb.api.query.filter.Or;
import io.evitadb.api.query.order.RelevanceText;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.DefaultPrefetchRequirementCollector;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.query.require.EntityFetchRequire;
import io.evitadb.api.query.require.FacetGroupRelationLevel;
import io.evitadb.api.query.require.FacetGroupsConjunction;
import io.evitadb.api.query.require.FacetGroupsConstraint;
import io.evitadb.api.query.require.FacetGroupsDisjunction;
import io.evitadb.api.query.require.FacetGroupsExclusivity;
import io.evitadb.api.query.require.FacetGroupsNegation;
import io.evitadb.api.query.require.FacetRelationType;
import io.evitadb.api.query.require.FetchRequirementCollector;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.query.visitor.FinderVisitor;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.EvitaRequest.FacetFilterBy;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.AssociatedDataSchemaContract;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.ElementKind;
import io.evitadb.core.cache.CacheSupervisor;
import io.evitadb.core.cache.NoCacheSupervisor;
import io.evitadb.core.cache.FormulaCacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.metric.event.query.FinishedEvent;
import io.evitadb.core.metric.event.query.TextMatchClassifiedEvent;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.extraResult.CacheableEvitaResponseExtraResultComputer;
import io.evitadb.core.query.extraResult.EvitaResponseExtraResultComputer;
import io.evitadb.core.query.extraResult.translator.reference.producer.FilteringFormulaPredicate;
import io.evitadb.core.query.filter.SplitTargetPartitions;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.filter.translator.reference.HavingTranslatorHelper;
import io.evitadb.core.query.policy.BitmapFavouringNoCachePolicy;
import io.evitadb.core.query.policy.DefaultPolicy;
import io.evitadb.core.query.policy.PlanningPolicy;
import io.evitadb.core.query.policy.PlanningPolicy.PrefetchPolicy;
import io.evitadb.core.query.policy.PrefetchForcingPolicy;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrences;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.*;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.analysis.AttributeNormalizationResolver;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.facet.FacetIndex;
import io.evitadb.index.fulltext.FulltextFieldDefinition;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry;
import io.evitadb.index.fulltext.typo.FulltextTypoParameters;
import io.evitadb.index.hierarchy.predicate.HierarchyFilteringPredicate;
import io.evitadb.index.usage.SchemaCapabilityKey;
import io.evitadb.index.usage.SchemaCapabilityUsage;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.roaringbitmap.RoaringBitmapWriter;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;
import java.util.PrimitiveIterator.OfInt;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static java.util.Optional.ofNullable;

/**
 * Query context aggregates references to all the instances that are required to process the {@link EvitaRequest}.
 * The object serves as single "go to" object while preparing or executing {@link QueryPlan}.
 *
 * The context covers the **planning** phase - index lookup, formula tree construction, cost estimation and
 * telemetry of all of that. The **execution** phase gets its own short-lived {@link QueryExecutionContext}
 * fabricated by {@link #createExecutionContext(boolean, byte[])}; one planning context may spawn several of
 * them (the plan is executed repeatedly when a debug mode verifies alternative plans against each other).
 *
 * Nested (sub-)queries receive their own child context linked through {@link #parentContext}. A child normally
 * inherits the parent's {@link PlanningPolicy} and delegates
 * {@link #computeOnlyOnce(List, FilterConstraint, Supplier, long...)} to the root context. Its translators cannot
 * opt into prefetch, and the forced route verification policy applies only to the sibling root.
 * A diagnostic tree inherits the calling policy and has its own planning memos.
 *
 * The instance is **not** thread safe and is bound to a single query evaluation - most of its state is lazily
 * initialized on first use and mutated in place.
 *
 * A query that index selection proves to match nothing is still translated once, in constraint check mode, over
 * empty stand-in indexes: it refuses and requests what it would over data, while reading no data, so that an
 * empty answer stays fast and allocates almost nothing whatever the size of the collections. See
 * {@link #runInConstraintCheckMode(Runnable)} for why the mode exists and what every translator owes it.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class QueryPlanningContext implements LocaleProvider, PrefetchStrategyResolver {
	/**
	 * Pre-computed {@link EntityIndexKey} of the global entity index for each {@link Scope}. The keys are immutable
	 * and looked up on every query, so they are shared instead of being allocated over and over again.
	 */
	private static final EnumMap<Scope, EntityIndexKey> GLOBAL_INDEX_KEY = new EnumMap<>(
		Map.of(
			Scope.LIVE, new EntityIndexKey(EntityIndexType.GLOBAL, Scope.LIVE),
			Scope.ARCHIVED, new EntityIndexKey(EntityIndexType.GLOBAL, Scope.ARCHIVED)
		)
	);
	/**
	 * The order in which the relations the query declares for a reference are tried when several of them match one
	 * facet group - see {@link #getFacetRelationType}. It is the order the reference summary has always tried them in,
	 * so a query declaring overlapping relations keeps the summary it had, and the query result follows it.
	 */
	private static final FacetRelationType[] DECLARED_RELATION_PRECEDENCE = {
		FacetRelationType.NEGATION, FacetRelationType.DISJUNCTION, FacetRelationType.EXCLUSIVITY,
		FacetRelationType.CONJUNCTION
	};

	/**
	 * Contains reference to the parent context of this one. The reference is not NULL only for sub-queries.
	 *
	 * A context with a parent inherits the parent's {@link #planningPolicy}, with a bitmap policy for children
	 * of the forced prefetch verification arm. A child has {@link #prefetchPossible} forced to false and forwards
	 * {@link #computeOnlyOnce(List, FilterConstraint, Supplier, long...)} up the chain so that the memoization
	 * of nested formulas is shared by the entire query.
	 *
	 * The root of a diagnostic planning tree is the exception: it is derived from the executed query's context,
	 * inherits its planning policy and never prefetches, yet keeps this reference NULL so that its memos stay its
	 * own (see {@link #diagnosticPlanning}).
	 */
	@Nullable private final QueryPlanningContext parentContext;
	/**
	 * Whether this nested ordering receives fetched reference targets, whose scopes may differ from the
	 * scopes searched by this context. Raised once by {@link #markFetchedReferenceOrdering()} and never reset;
	 * only the nested contexts that order a fetched reference's entities or groups carry it.
	 */
	@Getter private boolean fetchedReferenceOrdering;
	/**
	 * Whether this context belongs to the isolated filter planning tree for entity explanations. Such a context uses
	 * no formula cache, has no telemetry node, records no schema capability or index activity and skips the
	 * verification of alternative plans, so explaining a query leaves the executed query's state and usage statistics
	 * as they were.
	 */
	private final boolean diagnosticPlanning;
	/**
	 * Reference to the collector of requirements for entity prefetch phase.
	 *
	 * Translators register here the {@link EntityContentRequire} they will need on a prefetched entity body, so that
	 * a single prefetch can satisfy all of them at once instead of each translator fetching on its own.
	 *
	 * Replaced by a collector that is thrown away while constraints are translated only to be checked - see
	 * {@link #executeDiscardingRequirementsToPrefetch(Supplier)}.
	 */
	@Nonnull @Getter
	private FetchRequirementCollector fetchRequirementCollector = new DefaultPrefetchRequirementCollector();
	/**
	 * Contains reference to the policy that decides about entity prefetch - whether the planner may prefetch at all
	 * and what a prefetch is estimated to cost. It is picked once for the outer query (debug modes may force the
	 * variant that denies prefetch), or supplied by a verification override. Children inherit it unless their parent
	 * forces prefetch for verification, in which case they use the bitmap policy that denies optional prefetch.
	 */
	@Nonnull private final PlanningPolicy planningPolicy;
	/** Selects the bitmap policy for children of the forced prefetch verification root. */
	private final boolean useBitmapPolicyForChildren;
	/**
	 * Internal event to be fired when the query was finished. It is created only for the top level context created
	 * by the public "entry" constructor - nested contexts leave it NULL, because a sub-query is not a query from
	 * the metrics point of view and must not be reported as one.
	 */
	@Nullable @Getter private final FinishedEvent queryFinishedEvent;
	/**
	 * Shared execution state for plan verification and sampled cache recomputation;
	 * absent on ordinary bypassed roots.
	 */
	@Nullable private final VerificationState verificationState;
	/**
	 * Contains reference to the catalog that is targeted by {@link #evitaRequest}.
	 */
	@Nonnull private final Catalog catalog;
	/**
	 * Contains reference to the entity collection that is targeted by {@link #evitaRequest}.
	 */
	@Nullable private final EntityCollection entityCollection;
	/**
	 * Contains cached value from {@link EntityCollection#getInternalSchema()} name.
	 */
	@Getter
	@Nullable private final String entityType;
	/**
	 * Contains reference to the enveloping {@link EvitaSessionContract} within which the {@link #evitaRequest}
	 * is executed.
	 *
	 * The reference is NULL when the query is evaluated outside any session (WAL replay re-evaluating a facet
	 * expression, for example) or when the passed session is not the internal {@link EvitaSession} implementation.
	 * Everything that genuinely needs a session degrades gracefully in that case: {@link #analyse(Formula)} skips
	 * the cache and entity proxy creation throws.
	 */
	@Getter
	@Nullable private final EvitaSession evitaSession;
	/**
	 * Contains input in {@link EvitaRequest}.
	 */
	@Getter
	@Nonnull private final EvitaRequest evitaRequest;
	/**
	 * Contains {@link QueryTelemetry} information that measures the costs of each {@link #evitaRequest} processing
	 * phases.
	 *
	 * The planner seeds the stack with a {@link QueryTelemetry} root for a profiled query. Each telemetry operation
	 * checks whether the stack has a root and verification is inactive.
	 * The bottom of the stack is the root node and the head is the innermost step that is still open.
	 */
	@Nonnull private final Deque<QueryTelemetry> telemetryStack;
	/**
	 * Whether translation belongs to plan verification. New nested planning contexts inherit this decision.
	 * {@link #suppressVerificationTelemetry()} sets it for the duration of its scope and restores it on close, and
	 * every execution this context creates while it is set is a verification dry run.
	 */
	private boolean inVerification;
	/**
	 * Collection of search indexes prepared to handle queries, keyed by their {@link IndexKey}. This is the map
	 * the query planner consults when it translates a constraint into an index lookup.
	 */
	@Nonnull private final Map<IndexKey, Index<?>> indexes;
	/**
	 * The very same indexes as in {@link #indexes}, keyed by the index primary key (the id the index is stored
	 * under in the persistent data store) instead. This is the lookup direction needed when
	 * {@link ReferencedTypeEntityIndex} hands out the primary keys of all reduced indexes belonging to
	 * a particular referenced entity - see {@link #resolvePartition(int)}.
	 */
	@Nonnull private final Map<Integer, Index<?>> indexesByPk;
	/**
	 * Effective supervisor of this context: the engine's `FormulaCacheSupervisor` when this planning root passed the
	 * formula cache gate, otherwise `NoCacheSupervisor`. A nested context shares its parent's and a verification
	 * sibling never caches.
	 *
	 * @return the effective supervisor shared with nested contexts; ineligible roots and verification siblings bypass
	 *     caching
	 */
	@Getter
	@Nonnull private final CacheSupervisor cacheSupervisor;
	/**
	 * Allows translators to request optional prefetch when the planning policy also allows it.
	 * Nested contexts have this flag clear. Required prefetch is independent of it.
	 */
	private final boolean prefetchPossible;
	/**
	 * Set by the session-backed root-seeding constructor. The check in the full planner supplies the rest of the
	 * route verification boundary. Body fetching can use the same constructor but never calls the full planner.
	 */
	private final boolean topLevelQuery;
	/**
	 * False for the context of an internal evaluation a write makes - the condition of a conditional facet or histogram
	 * expression a mutation, or the replay of the write-ahead log, re-evaluates through the query engine (see the
	 * session-optional constructor) - and for every context derived from it. Such an evaluation is no query: nothing it
	 * names is asked for by anybody, so it records no schema capability at all - it neither mints the keys nor
	 * resolves the holders, and the plans of the nested queries it builds count nothing. The value is inherited by the
	 * derived contexts, so the decision is made once, where the evaluation starts, and no translator has to know.
	 *
	 * It is false in every context of a diagnostic planning tree as well: the tree plans the filter of an already
	 * executed query again only to explain it, so nothing it names is a new request.
	 * Also false for a key-free verification sibling and for every body-fetch root planned during verification.
	 */
	private final boolean recordingRequestedCapabilities;
	/**
	 * True for a key-free verification sibling, its descendants and the body-fetch roots it creates. These contexts
	 * never share formulas, collect telemetry, emit the finished event, record capabilities or index activity, or start
	 * another verification; their effective supervisor always bypasses caching.
	 *
	 * @return whether this context belongs to a key-free verification tree whose accounting and caching are disabled
	 */
	@Getter
	private final boolean verificationSibling;
	/**
	 * Internal execution context used for execution of formulas evaluated in planning phase.
	 *
	 * Planning is supposed to be cheap, but a few decisions have to compute a formula eagerly to be made at all -
	 * hierarchy and facet group resolution, and everything memoized by
	 * {@link #computeOnlyOnce(List, FilterConstraint, Supplier, long...)}. They all initialize their formulas with
	 * this one context, so the memoized results stay valid for the whole planning phase instead of being
	 * recomputed per candidate plan. It is created as an eager planning evaluation, so it never consults or fills the
	 * formula result cache.
	 *
	 * @return the shared execution context used for eager planning evaluations, with formula result caching disabled
	 */
	@Getter @Nonnull
	private final QueryExecutionContext internalExecutionContext;
	/**
	 * Contains sequence of already assigned virtual entity primary keys.
	 * If set to zero - no virtual entity primary key was assigned, if greater than zero it represents the last assigned
	 * virtual entity primary key.
	 *
	 * A non-zero value is therefore also the signal that primary keys flowing through the formula tree are masked
	 * and must be translated back before they leave the query - see {@link #isAtLeastOneMaskedPrimaryAssigned()}.
	 */
	private int entityReferencePkSequence;
	/**
	 * Contains index of virtual entity primary keys to {@link EntityReference} that was used to generate them.
	 *
	 * Lazily allocated together with {@link #entityReferencePkReverseIndex} on the first
	 * {@link #translateEntityReference(EntityReferenceContract...)} call and left NULL for the vast majority of
	 * queries that never mask anything - readers must tolerate the NULL.
	 */
	private IntObjectHashMap<EntityReferenceContract> entityReferencePkIndex;
	/**
	 * Contains index of {@link EntityReference} to their virtual primary keys. This index is exact opposite to
	 * {@link #entityReferencePkIndex} and shares its lazy initialization.
	 */
	private Map<EntityReferenceContract, Integer> entityReferencePkReverseIndex;
	/**
	 * Cached version of {@link EntitySchema} for {@link #entityType}. Resolved on the first {@link #getSchema()}
	 * call, because a context created for a catalog-wide query may never need it at all.
	 */
	private EntitySchema entitySchema;
	/**
	 * Contains the {@link HierarchyFilteringPredicate} of each translated occurrence of a hierarchy filter constraint,
	 * keeping information about which hierarchy nodes that constraint includes or excludes from traversal.
	 *
	 * It is resolved by the filtering phase and handed over to the requirement phase, so that hierarchy statistics
	 * observe exactly the same node visibility as the filter did. Keyed by the constraint for the same reason as
	 * {@link #rootHierarchyNodesFormula} - a query may carry several hierarchy filters and the statistics of one
	 * hierarchy must never observe the visibility another one declared - together with the processing scopes the
	 * occurrence was translated in, because one constraint (the same instance or an equal one) placed in
	 * `inScope(ARCHIVED, ...)` and elsewhere is resolved against different trees, and the statistics of a scope must
	 * observe what an occurrence covering that scope resolved. Insertion-ordered, so the first covering occurrence is
	 * found deterministically. Read through {@link #getHierarchyHavingPredicate(HierarchyFilterConstraint, Scope)}.
	 * Lazily allocated by
	 * {@link #setHierarchyHavingPredicate(HierarchyFilterConstraint, Set, HierarchyFilteringPredicate)}.
	 */
	@Nullable
	private Map<ScopedHierarchyFilter, HierarchyFilteringPredicate> hierarchyHavingPredicate;
	/**
	 * Contains the {@link Formula} that calculates the root hierarchy node ids of each translated occurrence of
	 * a hierarchy filter constraint, so that the requirement phase (hierarchy statistics) can reuse what the filtering
	 * phase already computed. Keyed by the constraint itself, because a single query may legitimately carry several of
	 * them - two subtrees joined by `or`, or two constraints aimed at different references - and the statistics of one
	 * hierarchy must never observe the roots of another; and by the processing scopes of the occurrence, for the reason
	 * given at {@link #hierarchyHavingPredicate}. Read through
	 * {@link #getRootHierarchyNodes(HierarchyFilterConstraint, Scope)}. Lazily allocated by
	 * {@link #setRootHierarchyNodesFormula(HierarchyFilterConstraint, Set, Formula)}.
	 */
	@Nullable
	private Map<ScopedHierarchyFilter, Formula> rootHierarchyNodesFormula;
	/**
	 * Complete node formulas resolved by the hierarchy translators, indexed by source collection, constraint identity
	 * and scope. Nested hierarchy predicates can translate filters of another collection in this same context.
	 * Unlike the root-node memo, these formulas include every hierarchy modifier. Traverse planning reads them
	 * after filter planning instead of resolving the hierarchy again or depending on index-selection candidates.
	 */
	@Nullable
	private Map<ResolvedHierarchyNodesKey, Formula> resolvedHierarchyNodes;

	/**
	 * The predicates testing the facet groups against the group filters of the facet relation constraints, keyed by
	 * the {@link FacetFilterBy} declaration the filter comes from - by its identity, not by equality. The request
	 * creates one declaration for each constraint, which belongs to one reference, one relation type and the level the
	 * constraint declares, so two references declaring equal filters over different group types never share
	 * a predicate. A negation declared at one level only is served for both levels as the very same declaration (see
	 * {@link EvitaRequest#getFacetGroupNegation}) and so is planned once, while a negation declared at each level
	 * keeps a predicate for each of its two filters.
	 *
	 * The predicates are expensive - each of them plans and evaluates the group filter - and are asked about many
	 * group ids in a row, hence the memoization. Lazily allocated by {@link #getFacetGroupPredicates()}.
	 */
	private Map<FacetFilterBy, FilteringFormulaPredicate> facetGroupPredicates;
	/**
	 * Memoizes the facet relations resolved by {@link #getFacetRelationType} and {@link #isFacetGroupRelationType},
	 * indexed by the reference name and then by the facet group - see {@link FacetGroupRelations} for why these two and
	 * the asked level and relation are the whole key. The reference summary asks about the relations of a group once
	 * for every facet of it, and each resolution otherwise walks the precedence of the declared relations through
	 * several look-ups of the request. Lazily allocated by {@link #getFacetGroupRelations}.
	 */
	@Nullable
	private Map<String, FacetGroupRelationsOfReference> facetGroupRelations;
	/**
	 * Internal cache that serves for caching the computed formulas of nested queries.
	 *
	 * Only the root context ever allocates it - nested contexts delegate to their parent - so a formula computed
	 * for one candidate plan is reused by all the others.
	 *
	 * @see #computeOnlyOnce(List, FilterConstraint, Supplier, long...) for more details
	 */
	private Map<InternalCacheKey, Formula> internalCache;
	/**
	 * Preparation evidence keyed like {@link #internalCache}. Only the root allocates it, on the first preparation
	 * whose demand needs evidence. Candidates and nested contexts share the same entries.
	 */
	@Nullable private Map<InternalCacheKey, FulltextPreparationEvidence> fulltextPreparationEvidence;
	/**
	 * Whether a constraint check is currently translating against schemas alone. Nested planning passes inherit
	 * this state from the root of their logical query. See {@link #runInConstraintCheckMode(Runnable)} for why the
	 * mode exists.
	 */
	private boolean constraintCheckOnly;
	/**
	 * Whether a check is reading the values needed for a schema refusal. The root keeps the planning memos
	 * suspended during this data read.
	 */
	private boolean resolvingConstraintRefusal;
	/**
	 * Successful nested checks and their capability requests, shared by all contexts of this logical query.
	 * Allocated only on the root context and only when a nested filter is checked.
	 */
	@Nullable private Map<NestedFilterCheckKey, List<SchemaCapabilityUsage>> nestedFilterChecks;
	/**
	 * The schema capabilities this query has asked for so far, as the **holders** counting them rather than the keys
	 * naming them - see {@link #registerRequestedCapability(SchemaCapabilityUsage)} for why, and
	 * {@link #drainRequestedCapabilities()} for what eventually happens to them.
	 *
	 * Left NULL until the first capability is registered, so a query that asks for none - by primary key, by facet, by
	 * hierarchy placement - allocates nothing at all. It is nulled again by the drain rather than cleared, which is
	 * what makes a second drain of the same context a no-op.
	 */
	@Nullable private List<SchemaCapabilityUsage> requestedCapabilities;
	/**
	 * The schema capabilities this **logical query** has counted so far, as the holders counting them - kept on the
	 * root context only, because every plan of the query counts against the same record: the query itself, the nested
	 * queries planned with it and those its fetch plans. See {@link #drainRequestedCapabilitiesToCount()}.
	 *
	 * Left NULL until the query first counts something; the first drain adopts the list it drained rather than copying
	 * it, so a query building one plan allocates nothing for it.
	 */
	@Nullable private List<SchemaCapabilityUsage> countedCapabilities;
	/**
	 * Memoized results of per-constraint planning decisions that are asked for twice in a single plan - once while
	 * index selection decides which indexes it must discover, and again while the filter translator builds the
	 * formula.
	 *
	 * @see #computeOncePerConstraint(Constraint, Set, Supplier) for the contract and why it is not shared with
	 * {@link #parentContext}
	 */
	private Map<ConstraintScopeCacheKey, Object> constraintScopeCache;
	/**
	 * Memoized planning structures keyed by value, for callers that rebuild their key on every request.
	 *
	 * @see #computeOncePerKey(Object, Supplier) for the contract
	 */
	private Map<Object, Object> valueKeyedCache;
	/**
	 * The memo of the by-key partition resolutions of this context - see
	 * {@link #resolvePartitionForReadIfExists(String, Scope, RepresentativeReferenceKey)}. Created on the first such
	 * resolution and never shared with another context, so it never outlives the index snapshots this context reads.
	 */
	@Nullable private PartitionKeyMemo partitionKeyMemo;
	/** Immutable schema defaults per processing entity type, including targets reached through composition. */
	@Nullable private Map<String, FulltextScoringPolicy> fulltextScoringPolicies;
	/** Independently validated immutable overrides, keyed by each relevance ordering's structural value. */
	@Nullable private Map<RelevanceText, Map<FulltextScoringPolicy.Place, Float>> fulltextWeights;

	/** Base occurrence demand supplied at construction, or null to derive it from the request. */
	@Nullable private final TextMatchesOccurrenceDemand explicitTextMatchesOccurrenceDemand;
	/** Resolved occurrence demand, including any classification formulas. Initialized on first read. */
	@Nullable private TextMatchesOccurrenceDemand textMatchesOccurrenceDemand;
	/** Classification event retained only when a subscriber activates occurrence collection for this query. */
	@Nullable private TextMatchClassifiedEvent textMatchClassifiedEvent;
	/** Lazily shared enumeration for the candidates of an opted-in root query. */
	@Nullable private List<TextMatchesOccurrence> textMatchesOccurrenceEnumeration;
	/** Query-level ordering positions and segment text ids, created only for eligible root candidates. */
	@Nullable private OrderingOccurrences orderingOccurrenceEnumeration;

	/**
	 * Creates the context of a **top level** query - the one that produces the response handed back to the client.
	 * This is the only constructor that fabricates the {@link FinishedEvent}, so exactly one metric event is
	 * emitted per client query regardless of how many nested queries it spawns.
	 *
	 * @param <S> the key type identifying indexes available to this context
	 * @param <T> the index type held in both lookup maps
	 * @param catalog          the catalog the query is executed against
	 * @param entityCollection collection targeted by the query, NULL for catalog-wide queries
	 * @param evitaSession     the enveloping session, must be an {@link EvitaSession} instance
	 * @param evitaRequest     the request describing the query
	 * @param telemetry        pre-created root telemetry node, NULL when the query did not request telemetry -
	 *                         passing NULL turns the whole telemetry collection into a no-op
	 * @param indexes          indexes available for the query, keyed by their {@link IndexKey}
	 * @param indexesByPk      the very same indexes keyed by their primary key
	 * @param cacheSupervisor  the engine's supervisor, from which this root resolves its formula cache gate
	 */
	public <S extends IndexKey, T extends Index<S>> QueryPlanningContext(
		@Nonnull Catalog catalog,
		@Nullable EntityCollection entityCollection,
		@Nonnull EvitaSessionContract evitaSession,
		@Nonnull EvitaRequest evitaRequest,
		@Nullable QueryTelemetry telemetry,
		@Nonnull Map<S, T> indexes,
		@Nonnull Map<Integer, T> indexesByPk,
		@Nonnull CacheSupervisor cacheSupervisor
	) {
		this(catalog, entityCollection, evitaSession, evitaRequest, telemetry, indexes, indexesByPk, cacheSupervisor,
			null);
	}

	/**
	 * Creates a top-level context with an explicit occurrence demand, or with the demand resolved on its first read.
	 *
	 * @param <S> key type of the available indexes
	 * @param <T> type of the available indexes
	 * @param catalog          the catalog the query is executed against
	 * @param entityCollection collection targeted by the query, NULL for catalog-wide queries
	 * @param evitaSession     the enveloping session, must be an {@link EvitaSession} instance
	 * @param evitaRequest     the request describing the query
	 * @param telemetry        pre-created root telemetry node, NULL when the query did not request telemetry -
	 *                         passing NULL turns the whole telemetry collection into a no-op
	 * @param indexes          indexes available for the query, keyed by their {@link IndexKey}
	 * @param indexesByPk      the very same indexes keyed by their primary key
	 * @param cacheSupervisor  supervisor deciding which formulas get their results memoized in the shared cache
	 * @param demand           base occurrence demand, null to derive it from the request
	 */
	public <S extends IndexKey, T extends Index<S>> QueryPlanningContext(
		@Nonnull Catalog catalog,
		@Nullable EntityCollection entityCollection,
		@Nonnull EvitaSessionContract evitaSession,
		@Nonnull EvitaRequest evitaRequest,
		@Nullable QueryTelemetry telemetry,
		@Nonnull Map<S, T> indexes,
		@Nonnull Map<Integer, T> indexesByPk,
		@Nonnull CacheSupervisor cacheSupervisor,
		@Nullable TextMatchesOccurrenceDemand demand
	) {
		this(
			null, catalog, entityCollection,
			evitaSession, evitaRequest,
			telemetry, indexes, indexesByPk,
			cacheSupervisor,
			new FinishedEvent(
				catalog.getName(),
				entityCollection == null ? null : entityCollection.getEntityType(),
				evitaRequest.getLabels()
			),
			true, false, null, null, true, demand, false
		);
		Assert.isPremiseValid(evitaSession instanceof EvitaSession, "The session must be an instance of EvitaSession!");
	}

	/**
	 * Creates the context of a **nested** query - a sub-query planned while the outer query is being planned
	 * (a filter targeting another collection, a hierarchy statistics base, ...). No {@link FinishedEvent} is
	 * created here. The child's translators cannot opt into prefetch. The child inherits the parent's policy
	 * except that the forced verification policy is confined to the sibling root.
	 *
	 * Passing NULL as `parentQueryContext` produces a top level context **without** the metric event, which is
	 * what internal, non-client-facing evaluations want.
	 *
	 * @param <S> the key type identifying indexes available to this context
	 * @param <T> the index type held in both lookup maps
	 * @param parentQueryContext context of the enclosing query, NULL for a standalone internal evaluation
	 * @param catalog            the catalog the query is executed against
	 * @param entityCollection   collection targeted by the query, NULL for catalog-wide queries
	 * @param evitaSession       the enveloping session, null when the parent runs without a session
	 * @param evitaRequest       the request describing the query
	 * @param telemetry          root telemetry node of this nested tree, NULL when telemetry is not collected
	 * @param indexes            indexes available for the query, keyed by their {@link IndexKey}
	 * @param indexesByPk        the very same indexes keyed by their primary key
	 * @param cacheSupervisor    the engine's supervisor; a nested context uses its parent's effective supervisor
	 *                           instead, a standalone one resolves its own formula cache gate from it
	 */
	public <S extends IndexKey, T extends Index<S>> QueryPlanningContext(
		@Nullable QueryPlanningContext parentQueryContext,
		@Nonnull Catalog catalog,
		@Nullable EntityCollection entityCollection,
		@Nullable EvitaSessionContract evitaSession,
		@Nonnull EvitaRequest evitaRequest,
		@Nullable QueryTelemetry telemetry,
		@Nonnull Map<S, T> indexes,
		@Nonnull Map<Integer, T> indexesByPk,
		@Nonnull CacheSupervisor cacheSupervisor
	) {
		this(
			parentQueryContext, catalog, entityCollection,
			evitaSession, evitaRequest, telemetry, indexes, indexesByPk,
			cacheSupervisor, null, true, false, null, null, false, TextMatchesOccurrenceDemand.NONE, false
		);
		// guard only when session is expected — nested contexts during session-less evaluation
		// (WAL replay) inherit the null session from the parent and should not assert
		if (parentQueryContext == null || parentQueryContext.evitaSession != null) {
			Assert.isPremiseValid(evitaSession instanceof EvitaSession, "The session must be an instance of EvitaSession!");
		}
	}

	/**
	 * Creates a session-optional context for internal index-only evaluation (e.g., facet expression re-evaluation
	 * during WAL replay where no session is available). The session is nullable — cache analysis gracefully degrades
	 * when absent. All other query planning features (indexes, schema, formula
	 * construction) work normally.
	 *
	 * No telemetry is collected by such a context - there is no client to report it to - and no {@link FinishedEvent}
	 * is emitted, because this evaluation is not a client query. For the same reason neither this context nor any
	 * context derived from it records a schema capability request - see {@link #recordingRequestedCapabilities}.
	 *
	 * The raw `Map` parameters are deliberate: the caller of this path holds the indexes in a differently
	 * parameterized map and the generic signature of the sibling constructors would force an unchecked cast on
	 * the call site instead of here.
	 *
	 * **Do not use for normal query processing** — use the public constructors that enforce a non-null session.
	 *
	 * @param catalog           the catalog instance
	 * @param entityCollection  the entity collection being queried (nullable for catalog-level queries)
	 * @param evitaSession      the session, or null when no session context is available (WAL replay)
	 * @param evitaRequest      the request describing the query
	 * @param indexes           the index map for formula resolution, keyed by {@link IndexKey}
	 * @param indexesByPk       the index map keyed by primary key
	 * @param cacheSupervisor   the cache supervisor (tolerates null session)
	 */
	@SuppressWarnings({"unchecked", "rawtypes"})
	public QueryPlanningContext(
		@Nonnull Catalog catalog,
		@Nullable EntityCollection entityCollection,
		@Nullable EvitaSessionContract evitaSession,
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull Map indexes,
		@Nonnull Map indexesByPk,
		@Nonnull CacheSupervisor cacheSupervisor
	) {
		this(
			null, catalog, entityCollection, evitaSession, evitaRequest, null, indexes, indexesByPk, cacheSupervisor,
			null, false, false, null, null, false, TextMatchesOccurrenceDemand.NONE, false
		);
	}

	/**
	 * The single constructor every public one funnels into - the only place where the context state is actually
	 * assembled. Two things happening here are relied upon everywhere else in this class:
	 *
	 * - **telemetry is opt-in.** The stack is seeded only when a root `telemetry` node is passed in; when it is
	 *   NULL the stack stays empty forever and every `pushStep`/`popStep` call degenerates into a no-op. Telemetry
	 *   thus imposes no cost on queries that did not ask for it.
	 * - **a session that is not an {@link EvitaSession} is downgraded to no session at all.** The public
	 *   constructors assert against that, but the assertion can only run *after* this constructor completed
	 *   (Java requires the `this(...)` call to come first), so this method must cope with the value on its own.
	 *
	 * @param <S> the key type identifying indexes available to this context
	 * @param <T> the index type held in both lookup maps
	 * @param parentQueryContext context of the enclosing query, NULL for a top level one
	 * @param catalog            the catalog the query is executed against
	 * @param entityCollection   collection targeted by the query, NULL for catalog-wide queries
	 * @param evitaSession       the enveloping session, NULL when the query runs outside any session
	 * @param evitaRequest       the request describing the query
	 * @param telemetry          root telemetry node, NULL disables telemetry collection entirely; ignored when
	 *                           the parent is verifying plans or this context belongs to a diagnostic tree
	 * @param indexes            indexes available for the query, keyed by their {@link IndexKey}
	 * @param indexesByPk        the very same indexes keyed by their primary key
	 * @param cacheSupervisor    the supervisor the engine offers; ignored by a nested context,
	 *                           which takes its parent's,
	 *                           and by diagnostic and verification roots. Other roots resolve their cache gate
	 *                           from a `FormulaCacheSupervisor`
	 * @param event              metric event to be completed when the query finishes, NULL for nested and
	 *                           internal evaluations that must not be reported as client queries
	 * @param recordingRequestedCapabilities false for the context of an internal evaluation a write makes, which
	 *                           records no schema capability request - ignored for a nested context, which inherits
	 *                           the value of its parent, see {@link #recordingRequestedCapabilities}
	 * @param verificationSibling true for a key-free verification root; nested contexts inherit their parent's value
	 * @param verificationState execution state shared with an independent fetch root, NULL for a new query
	 * @param policyOverride explicit prefetch policy for a verification root, NULL to use the request defaults
	 * @param topLevelQuery whether the session-backed root-seeding constructor created this context
	 * @param demand base occurrence demand, null to derive it from the request on first read
	 * @param diagnosticRoot whether this context starts a diagnostic planning tree
	 */
	private <S extends IndexKey, T extends Index<S>> QueryPlanningContext(
		@Nullable QueryPlanningContext parentQueryContext,
		@Nonnull Catalog catalog,
		@Nullable EntityCollection entityCollection,
		@Nullable EvitaSessionContract evitaSession,
		@Nonnull EvitaRequest evitaRequest,
		@Nullable QueryTelemetry telemetry,
		@Nonnull Map<S, T> indexes,
		@Nonnull Map<Integer, T> indexesByPk,
		@Nonnull CacheSupervisor cacheSupervisor,
		@Nullable FinishedEvent event,
		boolean recordingRequestedCapabilities,
		boolean verificationSibling,
		@Nullable VerificationState verificationState,
		@Nullable PlanningPolicy policyOverride,
		boolean topLevelQuery,
		@Nullable TextMatchesOccurrenceDemand demand,
		boolean diagnosticRoot
	) {
		this.parentContext = diagnosticRoot ? null : parentQueryContext;
		this.inVerification = parentQueryContext != null && parentQueryContext.inVerification;
		this.diagnosticPlanning =
			diagnosticRoot || (parentQueryContext != null && parentQueryContext.diagnosticPlanning);
		this.topLevelQuery = topLevelQuery;
		this.useBitmapPolicyForChildren = policyOverride == PrefetchForcingPolicy.INSTANCE;
		this.verificationSibling = parentQueryContext == null ?
			verificationSibling : parentQueryContext.verificationSibling;
		this.catalog = catalog;
		this.entityCollection = entityCollection;
		this.entityType = ofNullable(entityCollection)
			.map(EntityCollection::getSchema)
			.map(EntitySchemaContract::getName)
			.orElse(null);
		this.evitaSession = evitaSession instanceof EvitaSession es ? es : null;
		this.evitaRequest = evitaRequest;
		if (parentQueryContext == null) {
			if (policyOverride != null) {
				this.planningPolicy = policyOverride;
			} else {
				// These debug modes suppress optional prefetch so the query resolves indexes.
				this.planningPolicy = isDebugModeEnabled(DebugMode.VERIFY_POSSIBLE_CACHING_TREES) ||
					isDebugModeEnabled(DebugMode.PREFER_INDEX_SCAN) ?
					BitmapFavouringNoCachePolicy.INSTANCE : DefaultPolicy.INSTANCE;
			}
			this.prefetchPossible = true;
		} else {
			// Do not let the forcing cost create optional orders in children whose translators cannot prefetch.
			this.planningPolicy = parentQueryContext.useBitmapPolicyForChildren ?
				BitmapFavouringNoCachePolicy.INSTANCE : parentQueryContext.planningPolicy;
			this.prefetchPossible = false;
		}
		this.recordingRequestedCapabilities = !this.diagnosticPlanning && !this.verificationSibling &&
			(parentQueryContext == null ?
			recordingRequestedCapabilities : parentQueryContext.recordingRequestedCapabilities);
		if (this.diagnosticPlanning) {
			this.cacheSupervisor = NoCacheSupervisor.INSTANCE;
			this.verificationState = diagnosticRoot ?
				new VerificationState(null) : parentQueryContext.verificationState;
		} else if (cacheSupervisor instanceof FormulaCacheSupervisor cache) {
			this.cacheSupervisor = this.verificationSibling ? NoCacheSupervisor.INSTANCE :
				parentQueryContext != null ? parentQueryContext.cacheSupervisor :
				cache.resolveForRoot(this.evitaSession, evitaRequest.getEntityType());
			this.verificationState = parentQueryContext != null ? parentQueryContext.verificationState :
				verificationState != null ? verificationState :
				this.cacheSupervisor instanceof FormulaCacheSupervisor || this.verificationSibling ||
					isDebugModeEnabled(DebugMode.VERIFY_POSSIBLE_CACHING_TREES) ||
					isDebugModeEnabled(DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS) ? new VerificationState(null) : null;
		} else {
			this.cacheSupervisor = parentQueryContext != null ?
				parentQueryContext.cacheSupervisor : NoCacheSupervisor.INSTANCE;
			this.verificationState = parentQueryContext != null ? parentQueryContext.verificationState :
				verificationState != null ? verificationState :
				this.verificationSibling || isDebugModeEnabled(DebugMode.VERIFY_POSSIBLE_CACHING_TREES) ||
					isDebugModeEnabled(DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS) ? new VerificationState(null) : null;
		}
		this.telemetryStack = new ArrayDeque<>(16);
		// Runtime body fetching may plan more queries; dry-run planning must not attach to the real profile.
		if (telemetry != null && !this.verificationSibling && !this.inVerification && !this.diagnosticPlanning &&
			!isVerificationExecutionActive()) {
			this.telemetryStack.push(telemetry);
		}
		//noinspection unchecked
		this.indexes = (Map<IndexKey, Index<?>>) indexes;
		//noinspection unchecked
		this.indexesByPk = (Map<Integer, Index<?>>) indexesByPk;
		this.queryFinishedEvent = this.verificationSibling || this.diagnosticPlanning ? null : event;
		this.explicitTextMatchesOccurrenceDemand = demand;
		this.internalExecutionContext = createExecutionContext(false, null, true, null);
	}

	/**
	 * Creates a key-free baseline with the planning policy derived from the original request.
	 *
	 * @return the isolated baseline for formula-sharing verification
	 */
	@Nonnull
	public QueryPlanningContext createVerificationSibling() {
		return createVerificationSibling(null);
	}

	/**
	 * Creates an independent verification root over the same request and pinned indexes. The sibling and all
	 * its descendants bypass formula sharing and caching, including fetch roots offered a collection supervisor.
	 * They record no telemetry, capabilities, index activity or finished event and start no further verification.
	 * The prefetch comparison plans the sibling with the denied policy only when the forced sibling has a
	 * prefetch order.
	 *
	 * @param policyOverride policy selected before index selection and translation, NULL for the request's policy
	 * @return a fresh isolated sibling for a plan comparison
	 */
	@Nonnull
	@SuppressWarnings({"rawtypes", "unchecked"})
	QueryPlanningContext createVerificationSibling(@Nullable PlanningPolicy policyOverride) {
		return new QueryPlanningContext(
			null, this.catalog, this.entityCollection, this.evitaSession, this.evitaRequest, null,
			(Map) this.indexes, (Map) this.indexesByPk, NoCacheSupervisor.INSTANCE, null, false, true,
			null, policyOverride, false, TextMatchesOccurrenceDemand.NONE, false
		);
	}

	/**
	 * Creates an independent body-fetch root while retaining shared execution state and sibling isolation.
	 * The fetch request chooses its planning policy and its memos are independent. During verification the fetch
	 * records no telemetry, capabilities or finished event. A fetch belonging to a sibling bypasses the formula
	 * cache. Other fetch roots resolve their own cache gate.
	 *
	 * @param <S> the key type identifying indexes available to the fetch request
	 * @param <T> the index type held in both fetch lookup maps
	 * @param collection the collection whose bodies this independent root fetches
	 * @param request the fetch request that determines this root's policy, telemetry and capability accounting
	 * @param indexes the pinned indexes retained for the fetch, keyed by their index keys
	 * @param indexesByPk the same pinned indexes retained for lookup by primary key
	 * @param supervisor the collection's supervisor from which the fetch root resolves its own cache gate
	 * @return a fresh fetch root retaining this query's shared execution state and sibling isolation
	 */
	@Nonnull
	public <S extends IndexKey, T extends Index<S>> QueryPlanningContext createFetchContext(
		@Nonnull EntityCollection collection, @Nonnull EvitaRequest request,
		@Nonnull Map<S, T> indexes, @Nonnull Map<Integer, T> indexesByPk,
		@Nonnull CacheSupervisor supervisor
	) {
		final boolean verifying = this.verificationSibling || isVerificationExecutionActive();
		return new QueryPlanningContext(
			null, this.catalog, collection, this.evitaSession, request,
			!verifying && request.isQueryTelemetryRequested() ? QueryTelemetry.root(QueryPhase.OVERALL) : null,
			indexes, indexesByPk, arePlanningMemosSuspended() ? NoCacheSupervisor.INSTANCE : supervisor,
			verifying ? null : new FinishedEvent(
				this.catalog.getName(), collection.getEntityType(), request.getLabels()
			),
			!verifying, this.verificationSibling, this.verificationState, null, false, null, this.diagnosticPlanning
		);
	}

	/**
	 * Returns whether this context may deduplicate formulas by their computation keys.
	 *
	 * @return whether ordinary translation may deduplicate the formula graph
	 */
	public boolean isFormulaSharingEnabled() {
		return !this.verificationSibling && !arePlanningMemosSuspended();
	}

	/**
	 * Returns whether the debug flag requests alternative index verification during ordinary translation.
	 *
	 * @return whether this context may build alternative verification plans
	 */
	public boolean isAlternativeIndexVerificationRequired() {
		return !this.diagnosticPlanning && isDebugModeEnabled(DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS) &&
			!this.verificationSibling && !arePlanningMemosSuspended();
	}

	/**
	 * Checks whether to plan the forced sibling inside the full planner's alternative-index branch.
	 * The planner compares both siblings if the forced sibling has a prefetch order.
	 *
	 * @return whether the outer query can compare prefetch routes during ordinary translation
	 */
	boolean isPrefetchRouteVerificationRequired() {
		return !this.diagnosticPlanning && this.topLevelQuery && isDebugModeEnabled(DebugMode.PREFER_PREFETCHING) &&
			!this.verificationSibling && !isVerificationExecutionActive() && !arePlanningMemosSuspended();
	}

	/**
	 * Returns whether this context compares its response with a key-free baseline: a root context carrying the flag
	 * that is no verification sibling. Only {@link QueryPlanner#planQuery(QueryPlanningContext)} asks, so body-fetch
	 * roots, whose derived requests may carry the flag, never verify.
	 *
	 * @return whether the formula-sharing verification flag is set on this non-sibling root context
	 */
	public boolean isFormulaSharingVerificationRequired() {
		return isDebugModeEnabled(DebugMode.VERIFY_POSSIBLE_CACHING_TREES) &&
			this.parentContext == null && !this.diagnosticPlanning && !this.verificationSibling &&
			!arePlanningMemosSuspended();
	}

	/**
	 * Shortcut for {@link EvitaRequest#getScopes()}.
	 *
	 * @return set of scopes searched by the query
	 */
	@Nonnull
	public Set<Scope> getScopes() {
		return this.evitaRequest.getScopes();
	}

	/**
	 * Indicates that the query is planned in an enclosing query's context.
	 *
	 * @return true for a nested query
	 */
	public boolean isNestedQuery() {
		return this.parentContext != null;
	}

	/**
	 * Marks this nested plan as an ordering for a fetched reference's entities or groups. `ReferencedEntityFetcher`
	 * calls it before the nested plan is built, because the sorters read the mark while they are created.
	 */
	public void markFetchedReferenceOrdering() {
		this.fetchedReferenceOrdering = true;
	}

	/**
	 * Shortcut for {@link EvitaRequest#getRequestedScopes()}.
	 *
	 * @return scopes an `inScope` of the filter may name
	 */
	@Nonnull
	public Set<Scope> getRequestedScopes() {
		return this.evitaRequest.getRequestedScopes();
	}

	/**
	 * Delegates method to {@link FetchRequirementCollector#addRequirementsToPrefetch(EntityContentRequire...)}.
	 *
	 * @param require the requirement to prefetch
	 */
	public void addRequirementToPrefetch(@Nonnull EntityContentRequire... require) {
		this.fetchRequirementCollector.addRequirementsToPrefetch(require);
	}

	/**
	 * Executes the lambda with the requirements to prefetch it registers collected apart from those of the query and
	 * thrown away afterwards. A constraint translated only to be checked against the schemas contributes nothing to
	 * the plan - an ordering by a reference no entity holds a row of sorts nothing - so whatever its translators ask to
	 * prefetch must not widen the prefetch of the query, nor change the cost the prefetch is chosen by.
	 *
	 * @param lambda the translation whose requirements to prefetch are discarded
	 * @param <T>    the type of the result of the lambda
	 * @return the result of the lambda
	 */
	public <T> T executeDiscardingRequirementsToPrefetch(@Nonnull Supplier<T> lambda) {
		final FetchRequirementCollector queryRequirementCollector = this.fetchRequirementCollector;
		this.fetchRequirementCollector = new DefaultPrefetchRequirementCollector();
		try {
			return lambda.get();
		} finally {
			this.fetchRequirementCollector = queryRequirementCollector;
		}
	}

	/**
	 * Delegates method to {@link FetchRequirementCollector#getRequirementsToPrefetch()}.
	 *
	 * @return an array of {@link EntityContentRequire} representing the requirements to prefetch
	 */
	@Nonnull
	public EntityContentRequire[] getRequirementsToPrefetch() {
		return this.fetchRequirementCollector.getRequirementsToPrefetch();
	}

	/**
	 * Returns true if the input {@link #evitaRequest} contains specification of the entity collection.
	 *
	 * When it does not, the query may match entities of several collections whose primary keys overlap, and
	 * the whole primary key masking machinery around
	 * {@link #getOrRegisterEntityReferenceMaskId(EntityReferenceContract)} kicks in.
	 */
	public boolean isEntityTypeKnown() {
		return this.entityType != null;
	}

	/**
	 * Tells whether {@link #recordRequestedCapability} would record anything in this context. A caller that walks a
	 * list of elements only to record them asks first, so a query with usage statistics off, or an internal or
	 * diagnostic plan, does not pay for the walk. Check mode records like any other plan, so this does not depend on
	 * it.
	 *
	 * @return true when requests made in this context reach the usage registries
	 */
	public boolean isRecordingRequestedCapabilities() {
		return this.recordingRequestedCapabilities && this.catalog.isUsageStatisticsTracked();
	}

	/**
	 * Records that this query asked for one capability of one schema element - `filterable()` on `ean`, `sortable()` on
	 * a compound, and so on - at the moment a translator was handed the schema it needs to build its part of the plan.
	 *
	 * # Requested, not chosen
	 *
	 * The claim recorded here is *"the query named this element and needed this flag"*, which stays true no matter
	 * which candidate index set the planner ends up costing cheapest. That is deliberately a different question from
	 * the one {@link IndexActivity} answers, and {@link SchemaCapabilityUsage} states the difference
	 * in full.
	 *
	 * # Attribution follows the owner, not the context
	 *
	 * The holder is resolved in the registry of **the collection whose schema declares the element** - `owner` -
	 * whichever context records it. Most requests name an element of this context's own collection, but a constraint
	 * translated here may well name another collection's element: the parent filter of a `hierarchyWithin` of a
	 * reference, its `having` / `excluding` filters, the node filters of the hierarchy statistics of a reference, the
	 * group selector of a `histogramHaving` - all evaluated in the context of the queried entity against the schema of
	 * the entity they select. Such a request is counted on the registry of that entity, because that is the schema
	 * declaring the flag and the schema mutation that would drop it. Attributing it to this context's collection would
	 * protect the wrong flag while leaving the right one looking dead, and dropping it - as this method once did - would
	 * leave the right one looking dead all the same; the holder is what the accumulator keeps, so where it was resolved
	 * is the only thing the owner changes.
	 *
	 * A lookup that resolved against the catalog schema alone has its own method -
	 * {@link #recordRequestedGlobalCapability(String, Capability, Scope)}. An owner whose collection the catalog does
	 * not hold records nothing.
	 *
	 * @param owner         the entity schema declaring the element, as the caller resolved it - the request is counted
	 *                      on the registry of its collection
	 * @param containerName name of the reference declaring the element, or NULL when the entity declares it directly
	 * @param elementKind   kind of schema element that carries the flag
	 * @param elementName   name of the element, canonical as the schema spells it
	 * @param capability    the flag the query needed
	 * @param scope         the scope whose indexes maintain it
	 */
	public void recordRequestedCapability(
		@Nonnull EntitySchemaContract owner,
		@Nullable String containerName,
		@Nonnull ElementKind elementKind,
		@Nonnull String elementName,
		@Nonnull Capability capability,
		@Nonnull Scope scope
	) {
		// bail before the key is minted: the planner translates the filter once per candidate index set, so this runs
		// N times per logical query and each run would otherwise allocate a `SchemaCapabilityKey` and hash it into the
		// registry. That is the per-query cost `server.usageStatisticsTracking: false` exists to remove - and the cost
		// an internal evaluation of a write must not pay at all, since it is no query
		if (!isRecordingRequestedCapabilities()) {
			return;
		}
		final String ownerType = owner.getName();
		final EntityCollection collection = ownerType.equals(this.entityType) ?
			this.entityCollection :
			getEntityCollection(ownerType).orElse(null);
		if (collection == null) {
			return;
		}
		registerRequestedCapability(
			collection.getUsageRegistry().resolve(
				new SchemaCapabilityKey(elementKind, containerName, elementName, capability, scope)
			)
		);
	}

	/**
	 * Records that this query asked for one flag the **entity itself** declares - its `withHierarchy()` or its
	 * `withPrice()` - across every scope the lookup covered.
	 *
	 * A convenience over {@link #recordRequestedCapability}, and the reason it exists is that the sites calling it are
	 * scattered: hierarchy and price are verified in a dozen translators rather than behind one accessor the way
	 * attributes are. Keeping the element plumbing here rather than at each of them is what stops the twelfth site
	 * from spelling the key slightly differently to the first.
	 *
	 * Like every request-side path this only *accumulates*: the count is raised once per logical query when the
	 * winning plan is built, never once per candidate plan the planner weighed. See
	 * {@link #registerRequestedCapability}.
	 *
	 * @param owner      the entity schema the flag was verified against - the request is counted on the registry of
	 *                   its collection, whichever collection this context queries (a `hierarchyWithin` of a reference
	 *                   depends on the tree of the referenced entity)
	 * @param capability the flag the query needed - `HIERARCHY_INDEXED` or `PRICE_INDEXED`
	 * @param scopes     the scopes the query asked for
	 */
	public void recordRequestedEntityCapability(
		@Nonnull EntitySchemaContract owner,
		@Nonnull Capability capability,
		@Nonnull Set<Scope> scopes
	) {
		final String entityType = owner.getName();
		for (final Scope scope : scopes) {
			recordRequestedCapability(owner, null, ElementKind.ENTITY, entityType, capability, scope);
		}
	}

	/**
	 * Records that this query asked for one flag a **reference itself** declares - its `indexed()`, `faceted()` or
	 * `bucketed()` - across every scope the lookup covered.
	 *
	 * The reference is the element here, so it is named by `elementName` and the container stays null. That is the
	 * opposite arrangement from a request about an attribute *of* the reference, which names it as the container;
	 * see {@link SchemaCapabilityKey#reference}.
	 *
	 * @param owner         the entity schema declaring the reference - the request is counted on the registry of its
	 *                      collection, see {@link #recordRequestedCapability}
	 * @param referenceName name of the reference the query named
	 * @param capability    the flag the query needed - `INDEXED`, `FACETED` or `BUCKETED`
	 * @param scopes        the scopes the query asked for
	 */
	public void recordRequestedReferenceCapability(
		@Nonnull EntitySchemaContract owner,
		@Nonnull String referenceName,
		@Nonnull Capability capability,
		@Nonnull Set<Scope> scopes
	) {
		for (final Scope scope : scopes) {
			recordRequestedCapability(owner, null, ElementKind.REFERENCE, referenceName, capability, scope);
		}
	}

	/**
	 * Records that this query asked for one capability of an attribute the **catalog schema** declares - the
	 * counterpart of {@link #recordRequestedCapability} for the lookups that never reach an entity schema at all.
	 *
	 * A query naming no collection resolves its attributes against the catalog schema and is answered from the
	 * {@link io.evitadb.index.attribute.GlobalUniqueIndex} the catalog keeps, so the request cannot be attributed to
	 * any one collection: it is the catalog's schema that declares the flag and a catalog schema mutation that would
	 * drop it. The holder therefore comes from the catalog's own registry, and everything after that - the
	 * deduplication, the accumulator, the flush - is shared with the collection-level path, because where the holder
	 * was resolved is the only difference between the two.
	 *
	 * # Callers must pass only a capability the catalog itself maintains
	 *
	 * In practice `FILTERABLE` and `UNIQUE`, both of which the catalog's global unique index costs. Passing
	 * `SORTABLE` would mint a row whose update count can never leave zero - no write files `SORTABLE` into this
	 * registry, because a global attribute's sort index belongs to each collection declaring it - and a
	 * permanently-zero maintenance count reads as *"drop this flag"* about a flag that is actively maintained. The
	 * filter that enforces this lives at the sole caller,
	 * {@link AttributeSchemaAccessor#recordRequestedTraits}, which is where the
	 * `(trait, owner)` pair being translated makes the reason legible; a second caller has to honour the same rule.
	 *
	 * @param attributeName name of the global attribute, canonical as the catalog schema spells it
	 * @param capability    the flag the query needed - `FILTERABLE` or `UNIQUE`, never `SORTABLE`
	 * @param scope         the scope whose indexes maintain it
	 */
	public void recordRequestedGlobalCapability(
		@Nonnull String attributeName,
		@Nonnull Capability capability,
		@Nonnull Scope scope
	) {
		// same bail as the collection-level path, and for the same reasons
		if (!this.recordingRequestedCapabilities || !this.catalog.isUsageStatisticsTracked()) {
			return;
		}
		registerRequestedCapability(
			this.catalog.getUsageRegistry().resolve(
				new SchemaCapabilityKey(ElementKind.ATTRIBUTE, null, attributeName, capability, scope)
			)
		);
	}

	/**
	 * Adds one already-resolved holder to this query's accumulator, unless the same holder is in it already.
	 *
	 * **The holder is stored, never the key.** Everything after this point - the flush the winning plan performs - is
	 * then an iterate-and-increment with no hashing, no map lookup and no allocation, which is the whole reason the
	 * resolve happens once, here, at the moment the schema is looked up anyway.
	 *
	 * # Why the duplicate check is a linear scan
	 *
	 * The planner translates the filter **once per candidate index set**, so the same holder arrives here as many
	 * times as there are candidate plans - and the count has to come out as one per logical query regardless. Rejecting
	 * the duplicate on the way in rather than at the flush keeps the list bounded by the number of *distinct*
	 * capabilities the query names, which is single digits for anything a person writes: a scan over a handful of
	 * references beats both a hash set (which allocates a node per entry and hashes each arrival) and a deferred
	 * deduplication (which would let a repeatedly-translated filter grow the list without bound).
	 *
	 * @param holder the holder counting the capability that was just requested
	 */
	public void registerRequestedCapability(@Nonnull SchemaCapabilityUsage holder) {
		List<SchemaCapabilityUsage> accumulator = this.requestedCapabilities;
		if (accumulator == null) {
			// sized for a hand-written query - a filter and an ordering over a few attributes each
			accumulator = new ArrayList<>(8);
			this.requestedCapabilities = accumulator;
		} else {
			// identity, not equality: two holders are the same capability exactly when the registry handed back the
			// same instance, and SchemaCapabilityUsage has no value semantics to compare by
			for (SchemaCapabilityUsage schemaCapabilityUsage : accumulator) {
				if (schemaCapabilityUsage == holder) {
					return;
				}
			}
		}
		accumulator.add(holder);
	}

	/**
	 * Hands over everything this query has requested and leaves the context holding nothing.
	 *
	 * **The emptying is the deduplication of last resort.** A logical query may build its preferred plan more than
	 * once - alternative-index verification builds it again after executing every alternative - and a drain that left
	 * the list behind would count that query twice. Because the accumulator is handed over rather than copied, the
	 * second drain finds nothing and the second build counts nothing.
	 *
	 * This method only moves what was requested - into the context of an enclosing query, when the context is one of a
	 * nested filter that is only checked and never builds a plan. What a built plan counts goes through
	 * {@link #drainRequestedCapabilitiesToCount()}, which also leaves out what another plan of the same logical query
	 * counted already.
	 *
	 * A capability registered after a build has drained is counted by a later build only if this logical query
	 * has not counted it yet. The record of counted capabilities discards repeated requests without discarding
	 * newly requested capabilities.
	 *
	 * @return the distinct holders this query requested, in registration order; empty when it requested none
	 */
	@Nonnull
	public List<SchemaCapabilityUsage> drainRequestedCapabilities() {
		final List<SchemaCapabilityUsage> accumulated = this.requestedCapabilities;
		if (accumulated == null) {
			return List.of();
		}
		this.requestedCapabilities = null;
		return accumulated;
	}

	/**
	 * Hands over what this context requested that the **logical query** it belongs to has not counted yet, and records
	 * it as counted - the drain a built plan counts its requests by ({@link QueryPlanBuilder#build()},
	 * {@link QueryPlanBuilder#empty(QueryPlanningContext, TextMatchesOccurrences)}).
	 *
	 * A logical query builds several plans: its own, one for every nested query its filter plans over data, and those
	 * its fetch plans for the filters of the fetched references. Each of them asks the schema for what its constraints
	 * name, and two of them may well name the same capability - an entity filter of a reference and the filter of the
	 * summarized options of the same reference, two entity filters naming one attribute of the referenced entity, or
	 * an entity filter and the filter of the fetched references. Counting each plan on its own would count such a
	 * capability once per plan, but only where its target holds data: a filter whose target holds no entity of the
	 * scope builds no plan, it is only checked, and the check hands what it requested to the context of the enclosing
	 * query, which deduplicates it with everything else the query requested. The record kept on the root context makes
	 * every plan of the logical query count against the same set, so a capability is counted once per logical query -
	 * by whichever of its plans is built first - with and without data.
	 *
	 * A plan planned in a context derived from no other one - a separate root - is a logical query of its own and
	 * counts on its own.
	 *
	 * The list returned is the caller's to iterate right away, not to keep: the first drain of the logical query
	 * adopts the drained list as its record instead of copying it, and later drains add to it.
	 *
	 * @return the distinct holders to count, in registration order; empty when there is nothing the logical query has
	 *         not counted yet
	 */
	@Nonnull
	public List<SchemaCapabilityUsage> drainRequestedCapabilitiesToCount() {
		final List<SchemaCapabilityUsage> requested = drainRequestedCapabilities();
		if (requested.isEmpty()) {
			return requested;
		}
		QueryPlanningContext rootContext = this;
		while (rootContext.parentContext != null) {
			rootContext = rootContext.parentContext;
		}
		final List<SchemaCapabilityUsage> counted = rootContext.countedCapabilities;
		if (counted == null) {
			// the drained list is distinct already and nobody else holds it, so it becomes the record as it is
			rootContext.countedCapabilities = requested;
			return requested;
		}
		List<SchemaCapabilityUsage> toCount = null;
		for (final SchemaCapabilityUsage holder : requested) {
			// identity, for the same reason the accumulator compares by it - see `registerRequestedCapability`
			boolean alreadyCounted = false;
			for (final SchemaCapabilityUsage countedHolder : counted) {
				if (countedHolder == holder) {
					alreadyCounted = true;
					break;
				}
			}
			if (!alreadyCounted) {
				if (toCount == null) {
					toCount = new ArrayList<>(requested.size());
				}
				toCount.add(holder);
			}
		}
		if (toCount == null) {
			return List.of();
		}
		counted.addAll(toCount);
		return toCount;
	}

	/**
	 * Reports whether translators may choose optional prefetch. Nested contexts disable this choice, and a root
	 * still needs a policy that allows it. The prefetch visitor checks order eligibility separately and preserves
	 * required prefetch of direct entity references.
	 *
	 * @return whether translators can register optional body-side alternatives
	 */
	@Override
	public boolean isPrefetchPossible() {
		return this.prefetchPossible && this.planningPolicy.getPrefetchPolicy() == PrefetchPolicy.ALLOW;
	}

	/**
	 * Returns estimated prefetch cost for the passed entity count and requirements.
	 *
	 * @param prefetchEntityCount count of entities to prefetch
	 * @param requirements        requirements for the prefetch
	 * @return estimated prefetch cost
	 */
	public long estimatePrefetchCost(int prefetchEntityCount, @Nonnull EntityFetchRequire requirements) {
		return this.planningPolicy.estimatePrefetchCost(
			prefetchEntityCount, requirements, isDebugModeEnabled(DebugMode.PREFER_PREFETCHING)
		);
	}

	/**
	 * Checks if any of the keys in the indexes map are instances of EntityIndexKey.
	 *
	 * @return true if at least one key in the indexes map is an instance of EntityIndexKey;
	 * false otherwise.
	 */
	public boolean hasEntityGlobalIndex() {
		return this.indexes.keySet().stream().anyMatch(EntityIndexKey.class::isInstance);
	}

	/**
	 * Returns {@link EntityIndex} of external entity type by its key and entity type.
	 *
	 * Unlike {@link #getIndexIfExists(IndexKey, Class)}, which is limited to the indexes this query was set up
	 * with, this method resolves the owning collection by name and can therefore reach into a **different**
	 * collection than the query targets. A missing index is a legal outcome (nothing was indexed for that key
	 * yet) and yields an empty result; an index of unexpected type is a programming error and fails the premise
	 * check.
	 *
	 * @param entityType     entity type owning the requested index
	 * @param entityIndexKey key of the requested index
	 * @param indexType      expected index implementation, verified at runtime
	 * @return the index or empty result when the collection holds no index of that key
	 * @throws EntityCollectionRequiredException when there is no collection of the passed entity type
	 */
	@Nonnull
	public <T extends EntityIndex> Optional<T> getEntityIndex(@Nonnull String entityType, @Nonnull EntityIndexKey entityIndexKey, @Nonnull Class<T> indexType) {
		final EntityIndex entityIndex = getEntityCollectionOrThrowException(entityType, "access entity index")
			.getIndexByKeyIfExists(entityIndexKey);
		Assert.isPremiseValid(
			entityIndex == null || indexType.isInstance(entityIndex),
			() -> "Expected index of type " + indexType + " but got " + (entityIndex == null ? "NULL" : entityIndex.getClass()) + "!"
		);
		//noinspection unchecked
		return ofNullable((T) entityIndex);
	}

	/**
	 * Returns the {@link CatalogIndex} of the scope when the catalog holds one, without creating it. Unlike
	 * {@link #getIndexIfExists(IndexKey, Class)} with a {@link CatalogIndexKey}, which creates the archive catalog
	 * index on its first access, this lookup leaves the catalog untouched - a scope the catalog has no index of holds
	 * no value to look up, so a query asking about it must not change the catalog.
	 *
	 * @param scope the scope of the requested catalog index
	 * @return the catalog index or empty result when the catalog has not created one for the scope
	 */
	@Nonnull
	public Optional<CatalogIndex> getCatalogIndexIfExists(@Nonnull Scope scope) {
		return this.catalog.getCatalogIndexIfExits(scope);
	}

	/**
	 * Returns {@link EntityIndex} by its key, looked up among the indexes this query was set up with.
	 *
	 * A {@link CatalogIndexKey} is special-cased: catalog indexes are not part of the per-query index map (they
	 * are not owned by any collection), so they are fetched straight from the catalog by scope. Note that
	 * the `indexType` is **not** verified on that branch.
	 *
	 * @param indexKey  key of the requested index
	 * @param indexType expected index implementation, verified at runtime for non-catalog indexes
	 * @return the index or empty result when no index of that key is available to this query
	 */
	@Nonnull
	public <S extends IndexKey, T extends Index<S>> Optional<T> getIndexIfExists(@Nonnull S indexKey, @Nonnull Class<T> indexType) {
		if (indexKey instanceof CatalogIndexKey(Scope scope)) {
			//noinspection unchecked
			return ofNullable((T) this.catalog.getCatalogIndex(scope));
		} else {
			final Index<?> index = this.indexes.get(indexKey);
			Assert.isPremiseValid(
				index == null || indexType.isInstance(index),
				() -> "Expected index of type " + indexType + " but got " + (index == null ? "NULL" : index.getClass()) + "!"
			);
			//noinspection unchecked
			return ofNullable((T) index);
		}
	}

	/**
	 * Retrieves a stream of {@link ReducedGroupEntityIndex} instances corresponding to the group entity
	 * identified by `groupEntityId` within the given scope. This is the group-level counterpart of
	 * {@link #resolvePartitionsOfTarget(EntitySchemaContract, ReferenceSchemaContract, Scope, int)}.
	 *
	 * It differs from that sibling in one important aspect: **there is no cardinality branch here.** A single
	 * group is routinely shared by many references, so the group indexes are always looked up through
	 * the `REFERENCED_GROUP_ENTITY_TYPE` index, which resolves one group primary key to all reduced group
	 * indexes built for it - the direct `REFERENCED_GROUP_ENTITY` key would only ever find one of them.
	 *
	 * @param scope the scope within which the group entity indexes are retrieved
	 * @param groupEntityId the ID of the group entity
	 * @param entitySchema the schema of the entity used for configuration
	 * @param referenceSchema the schema of the reference defining the relationship to the group entity
	 * @param missingIndexSupplier a supplier function to provide a fallback index when a requested index is missing;
	 *                             it may return NULL, in which case an empty stream is produced
	 * @return a stream of {@link ReducedGroupEntityIndex} corresponding to the specified query criteria
	 */
	@Nonnull
	public Stream<ReducedGroupEntityIndex> getReducedGroupEntityIndexes(
		@Nonnull Scope scope,
		int groupEntityId,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull BiFunction<EntitySchemaContract, EntityIndexKey, ReducedGroupEntityIndex> missingIndexSupplier
	) {
		final String referenceName = referenceSchema.getName();
		// always use the type index path to locate all reduced group indexes for a given group PK
		final EntityIndexKey entityIndexKey = new EntityIndexKey(
			EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE, scope, referenceName
		);
		return getEntityIndex(entitySchema.getName(), entityIndexKey, ReferencedTypeEntityIndex.class)
			.map(referencedTypeEntityIndex -> {
				final int[] allReducedEntityIndexPks = referencedTypeEntityIndex.getAllReferenceIndexes(
					groupEntityId
				);
				return Arrays.stream(allReducedEntityIndexPks)
					.mapToObj(
						// the keys were handed out by the type index of `entitySchema`, so they are resolved there too
						pk -> requireReducedGroupEntityIndex(entitySchema.getName(), pk)
					);
			})
			.orElseGet(() -> {
				final ReducedGroupEntityIndex missingIndex =
					missingIndexSupplier.apply(entitySchema, entityIndexKey);
				return missingIndex == null ? Stream.empty() : Stream.of(missingIndex);
			});
	}

	/**
	 * Returns the reduced group entity index of the **queried** collection registered under the primary key. The key
	 * is expected to come from a type index that knows the index exists, so a miss or an index of another family is a
	 * programming error. The group family has no partition handle; this is its typed by-primary-key path.
	 *
	 * @param groupIndexPrimaryKey primary key of the group index in the queried collection
	 * @return the group index
	 * @throws GenericEvitaInternalError when the key names no reduced group entity index
	 */
	@Nonnull
	public ReducedGroupEntityIndex getReducedGroupEntityIndexByPrimaryKey(int groupIndexPrimaryKey) {
		return requireReducedGroupEntityIndex(this.entityType, groupIndexPrimaryKey);
	}

	/**
	 * Returns the reference partition of the **queried** collection registered under the primary key, leniently -
	 * see {@link ReferencePartitions}. For primary keys that come from an accelerator rather than from the index that
	 * owns them - typically {@link io.evitadb.index.membership.ReducedIndexMembership}, whose entries may name a
	 * partition that has since been dropped, or an index of the group family.
	 *
	 * @param partitionPrimaryKey primary key of the partition
	 * @return the partition or `null` when the key names nothing or an index that is not a reference partition
	 */
	@Nullable
	public ReferencePartition resolvePartitionIfExists(int partitionPrimaryKey) {
		return ReferencePartitions.asPartition(getIndexByPrimaryKeyOf(this.entityType, partitionPrimaryKey));
	}

	/**
	 * Returns the reference partition of the **queried** collection registered under the primary key, strictly - the
	 * key must have been handed out by an index of the queried collection that knows the partition exists.
	 *
	 * @param partitionPrimaryKey primary key of the partition
	 * @return the partition
	 * @throws GenericEvitaInternalError when the key names no reference partition
	 */
	@Nonnull
	public ReferencePartition resolvePartition(int partitionPrimaryKey) {
		return ReferencePartitions.requirePartition(
			getIndexByPrimaryKeyOf(this.entityType, partitionPrimaryKey),
			String.valueOf(this.entityType), partitionPrimaryKey
		);
	}

	/**
	 * Returns the reference partition of the **queried** collection holding the rows of the representative reference
	 * key in the scope, read from the queried collection's own index maps this context was created with.
	 *
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition
	 * @return the partition or `null` when the queried collection holds none
	 * @throws GenericEvitaInternalError when the key holds an index that is not a reference
	 *                                                         partition
	 */
	@Nullable
	public ReferencePartition resolvePartitionIfExists(
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey
	) {
		return ReferencePartitions.resolveIfExists(this.indexes::get, scope, representativeReferenceKey);
	}

	/**
	 * Returns every reference partition of the entity type holding rows of the reference that point to the target
	 * entity in the scope. When duplicates are allowed, one target may be covered by several partitions, so they are
	 * enumerated through the `REFERENCED_ENTITY_TYPE` index; otherwise there is at most one, addressed directly by
	 * the key built from the reference key. A missing type index or partition yields no element; a primary key the
	 * type index lists must resolve. The queried collection is read from the index maps this context was created
	 * with, any other collection from its live indexes (dirty buffer first).
	 *
	 * The primary keys the type index lists are resolved in the same collection. Index primary keys come from a
	 * per-collection sequence ({@link io.evitadb.core.sequence.SequenceType#INDEX} is requested per entity type), so
	 * the same number names a different index in every collection; resolving them against the queried collection
	 * instead returns whichever of its indexes happens to carry the same number, which is a wrong answer rather than
	 * a missing one.
	 *
	 * @param entitySchema     the entity type owning the reference
	 * @param referenceSchema  the reference
	 * @param scope            the scope of the partitions
	 * @param targetPrimaryKey the primary key of the referenced entity
	 * @return the partitions of the target, possibly empty
	 * @throws io.evitadb.core.exception.ReferenceComponentNotIndexedException when the reference is indexed in the
	 *         scope without the `REFERENCED_ENTITY` component - see
	 *         {@link HavingTranslatorHelper#assertEntityComponentIndexed}
	 * @throws GenericEvitaInternalError when a listed primary key names no partition
	 */
	@Nonnull
	public ReferencePartition[] resolvePartitionsOfTarget(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope,
		int targetPrimaryKey
	) {
		// a scope indexed without the entity component builds no partitions - an empty answer would be
		// indistinguishable from a target with no owners
		HavingTranslatorHelper.assertEntityComponentIndexed(entitySchema, referenceSchema, scope, getScopes());
		final String entityType = entitySchema.getName();
		return ReferencePartitions.resolveOfTargetOrThrow(
			getIndexByKeyReader(entityType), getIndexByPrimaryKeyReader(entityType),
			scope, referenceSchema.getName(), referenceSchema.getCardinality().allowsDuplicates(), targetPrimaryKey,
			entityType
		);
	}

	/**
	 * Returns the reference partition of the **queried** collection with the primary key, when it is a partition of the
	 * reference of the type index in the type index's scope, for a read - see the read resolution of
	 * {@link ReferencePartitions}. The type index must be the queried collection's own, as
	 * {@link #getIndexIfExists(IndexKey, Class)} returns it: a partition its registry holds a row for
	 * answers its {@link VirtualReferencePartition}, read out of the row with one registry lookup; any other one
	 * answers its reduced entity index.
	 *
	 * @param typeIndex           the referenced-type entity index of the reference in the scope, of the queried
	 *                            collection
	 * @param partitionPrimaryKey the primary key of the partition
	 * @return the partition, or `null` when the primary key names no partition of the reference in the scope
	 */
	@Nullable
	public ReferencePartition resolvePartitionForReadIfExists(
		@Nonnull ReferencedTypeEntityIndex typeIndex,
		int partitionPrimaryKey
	) {
		final EntityIndexKey typeIndexKey = typeIndex.getIndexKey();
		return ReferencePartitions.resolveForReadIfExists(
			this::resolvePartitionIfExists, typeIndex,
			typeIndexKey.scope(), typeIndex.getReferenceName(), partitionPrimaryKey
		);
	}

	/**
	 * Returns the reference partition of the named collection holding the rows of the representative reference key in
	 * the scope, for a read. A partition the registry holds a row for answers its
	 * {@link VirtualReferencePartition}; the lookup goes through the memo of this context (see
	 * {@link PartitionKeyMemo}), which builds the registered partitions of a target once per query, so a query
	 * resolving the keys of many owners sharing one target costs one pass over the target's partitions. Any other key
	 * answers its reduced entity index. The queried collection is read from the index maps this context was created
	 * with, any other collection from its live indexes (dirty buffer first).
	 *
	 * @param entityType                 the collection owning the partition
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition
	 * @return the partition or `null` when the collection holds none under the key
	 * @throws GenericEvitaInternalError when the key holds an index that is not a reference
	 *                                                         partition
	 */
	@Nullable
	public ReferencePartition resolvePartitionForReadIfExists(
		@Nonnull String entityType,
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey
	) {
		if (this.partitionKeyMemo == null) {
			this.partitionKeyMemo = new PartitionKeyMemo();
		}
		return this.partitionKeyMemo.resolveIfExists(
			getIndexByKeyReader(entityType),
			getVirtualTypeIndex(entityType, scope, representativeReferenceKey.referenceName()),
			scope, representativeReferenceKey
		);
	}

	/**
	 * Returns every reference partition of the entity type holding rows of the reference that point to the target
	 * entity in the scope, for a read - see
	 * {@link #resolvePartitionsOfTarget(EntitySchemaContract, ReferenceSchemaContract, Scope, int)}, which this
	 * answers identically when the collection holds no referenced-type entity index of the reference in the scope.
	 * Otherwise the partitions are enumerated through the type index whatever the cardinality of the reference, and
	 * every one the registry holds a row for answers its {@link VirtualReferencePartition}.
	 *
	 * @param entitySchema     the entity type owning the reference
	 * @param referenceSchema  the reference
	 * @param scope            the scope of the partitions
	 * @param targetPrimaryKey the primary key of the referenced entity
	 * @return the partitions of the target, possibly empty
	 * @throws io.evitadb.core.exception.ReferenceComponentNotIndexedException when the reference is indexed in the
	 *         scope without the `REFERENCED_ENTITY` component
	 * @throws GenericEvitaInternalError when a listed primary key names no partition
	 */
	@Nonnull
	public ReferencePartition[] resolvePartitionsOfTargetForRead(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope,
		int targetPrimaryKey
	) {
		HavingTranslatorHelper.assertEntityComponentIndexed(entitySchema, referenceSchema, scope, getScopes());
		final String entityType = entitySchema.getName();
		final String referenceName = referenceSchema.getName();
		return ReferencePartitions.resolveOfTargetForRead(
			getIndexByKeyReader(entityType), getIndexByPrimaryKeyReader(entityType),
			getVirtualTypeIndex(entityType, scope, referenceName),
			scope, referenceName, referenceSchema.getCardinality().allowsDuplicates(), targetPrimaryKey, entityType
		);
	}

	/**
	 * Returns every reference partition of the entity type holding rows of the reference that point to any of the
	 * target entities in any of the scopes, for a read, split by representation - the hierarchy routes ask the
	 * partitions of the nodes of a tree for their owners and nothing else.
	 *
	 * In a scope whose collection holds no referenced-type entity index of the reference the partitions are those
	 * {@link #resolvePartitionsOfTarget(EntitySchemaContract, ReferenceSchemaContract, Scope, int)} returns, target by
	 * target and scope by scope, all materialized. In a scope holding one, the partitions of all the targets are
	 * enumerated through the type index and split against its registry in one merge (see
	 * {@link ReferencePartitions#splitOfTargetsForRead}): only the materialized ones are resolved to their index
	 * objects, and registered single-owner partitions contribute their owner from the registry row. Each target's
	 * advertisements are iterated directly. An empty target set still looks up the type index of each scope.
	 *
	 * @param entitySchema      the entity type owning the reference
	 * @param referenceSchema   the reference
	 * @param scopes            the scopes of the partitions
	 * @param targetPrimaryKeys the primary keys of the referenced entities
	 * @return the partitions of the targets split by representation
	 * @throws io.evitadb.core.exception.ReferenceComponentNotIndexedException when there is a target and the reference
	 *         is indexed in one of the scopes without the `REFERENCED_ENTITY` component
	 * @throws GenericEvitaInternalError when a listed primary key names no partition
	 */
	@Nonnull
	public SplitTargetPartitions resolvePartitionsOfTargetsForRead(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Collection<Scope> scopes,
		@Nonnull Bitmap targetPrimaryKeys
	) {
		final String entityType = entitySchema.getName();
		final String referenceName = referenceSchema.getName();
		final boolean hasTargets = !targetPrimaryKeys.isEmpty();
		final List<ReducedEntityIndex> materializedIndexes =
			new ArrayList<>(targetPrimaryKeys.size() * scopes.size());
		ReferencedTypeEntityIndex[] virtualTypeIndexes = null;
		int scopeIndex = 0;
		for (final Scope scope : scopes) {
			final ReferencedTypeEntityIndex virtualTypeIndex = getVirtualTypeIndex(entityType, scope, referenceName);
			if (virtualTypeIndex != null && hasTargets) {
				if (virtualTypeIndexes == null) {
					virtualTypeIndexes = new ReferencedTypeEntityIndex[scopes.size()];
				}
				virtualTypeIndexes[scopeIndex] = virtualTypeIndex;
			}
			scopeIndex++;
		}
		// the lookups above run even without a target, so an index of a wrong kind under the type-index key is
		// refused either way; without a target there is nothing more to enumerate
		if (!hasTargets) {
			return new SplitTargetPartitions(materializedIndexes, EmptyBitmap.INSTANCE, 0);
		}
		// the scopes without a type index, read through the index objects alone, target by target and scope by scope -
		// the order the hierarchy routes have always listed the partitions in
		final OfInt targetIt = targetPrimaryKeys.iterator();
		while (targetIt.hasNext()) {
			final int targetPrimaryKey = targetIt.nextInt();
			scopeIndex = 0;
			for (final Scope scope : scopes) {
				if (virtualTypeIndexes == null || virtualTypeIndexes[scopeIndex] == null) {
					for (final ReferencePartition partition :
						resolvePartitionsOfTarget(entitySchema, referenceSchema, scope, targetPrimaryKey)) {
						// the partitions are evaluated through the query body channel
						materializedIndexes.add(ReferencePartitions.toReducedEntityIndex(partition));
					}
				}
				scopeIndex++;
			}
		}
		if (virtualTypeIndexes == null) {
			return new SplitTargetPartitions(materializedIndexes, EmptyBitmap.INSTANCE, 0);
		}
		// the scopes with a type index - one split over the partitions of all the targets per scope
		final IntFunction<Index<?>> indexByPrimaryKey = getIndexByPrimaryKeyReader(entityType);
		final IntFunction<ReferencePartition> partitionByPrimaryKey =
			partitionPrimaryKey -> ReferencePartitions.asPartition(indexByPrimaryKey.apply(partitionPrimaryKey));
		RoaringBitmapWriter<PersistentRoaringBitmap> ownerWriter = null;
		int virtualCount = 0;
		// the split of each scope with a type index and where its materialized partitions start - kept so that a
		// traversal of resolved hierarchy bounds and implicit pick-first chains can build virtual handles on demand
		final ReferencePartitionSplit[] scopeSplits = new ReferencePartitionSplit[scopes.size()];
		final int[] scopeMaterializedStarts = new int[scopes.size()];
		int scopeSplitCount = 0;
		scopeIndex = 0;
		for (final Scope scope : scopes) {
			final ReferencedTypeEntityIndex virtualTypeIndex = virtualTypeIndexes[scopeIndex++];
			if (virtualTypeIndex == null) {
				continue;
			}
			// a scope indexed without the entity component builds no partitions - an empty answer would be
			// indistinguishable from targets with no owners
			HavingTranslatorHelper.assertEntityComponentIndexed(entitySchema, referenceSchema, scope, getScopes());
			final ReferencePartitionSplit split = ReferencePartitions.splitOfTargetsForRead(
				virtualTypeIndex, scope, referenceName, targetPrimaryKeys
			);
			scopeSplits[scopeSplitCount] = split;
			scopeMaterializedStarts[scopeSplitCount++] = materializedIndexes.size();
			final OfInt materializedIt = split.getMaterializedPrimaryKeys().iterator();
			while (materializedIt.hasNext()) {
				materializedIndexes.add(
					ReferencePartitions.toReducedEntityIndex(
						// no type index - the registry has already answered that it holds no row for the key
						ReferencePartitions.resolveForRead(
							partitionByPrimaryKey, null, scope, referenceName, materializedIt.nextInt(), entityType
						)
					)
				);
			}
			final int scopeVirtualCount = split.getVirtualCount();
			if (scopeVirtualCount > 0) {
				// created by the first scope with a virtual partition, so a split without one allocates no writer
				if (ownerWriter == null) {
					ownerWriter = RoaringBitmapBackedBitmap.buildWriter();
				}
				for (int i = 0; i < scopeVirtualCount; i++) {
					ownerWriter.add(split.getVirtualOwnerPrimaryKey(i));
				}
				virtualCount += scopeVirtualCount;
			}
		}
		if (ownerWriter == null) {
			return new SplitTargetPartitions(materializedIndexes, EmptyBitmap.INSTANCE, 0);
		}
		return new SplitTargetPartitions(
			materializedIndexes, new BaseBitmap(ownerWriter.get()), virtualCount,
			scopeSplitCount == scopeSplits.length ? scopeSplits : Arrays.copyOf(scopeSplits, scopeSplitCount),
			scopeSplitCount == scopeMaterializedStarts.length ?
				scopeMaterializedStarts : Arrays.copyOf(scopeMaterializedStarts, scopeSplitCount)
		);
	}

	/**
	 * Splits candidate partition primary keys of a reference of the named collection by representation, for a read -
	 * see {@link ReferencePartitions#split(Bitmap, ReferencedTypeEntityIndex...)}. A scope whose collection holds no
	 * referenced-type entity index of the reference has no registry, so its candidates are all materialized.
	 *
	 * @param entityType    the collection owning the partitions
	 * @param referenceName the reference the partitions belong to
	 * @param candidates    the candidate partition primary keys
	 * @param scopes        the scopes the candidates come from
	 * @return the split
	 */
	@Nonnull
	public ReferencePartitionSplit splitPartitionsForRead(
		@Nonnull String entityType,
		@Nonnull String referenceName,
		@Nonnull Bitmap candidates,
		@Nonnull Scope... scopes
	) {
		ReferencedTypeEntityIndex[] typeIndexes = new ReferencedTypeEntityIndex[scopes.length];
		int count = 0;
		for (final Scope scope : scopes) {
			final ReferencedTypeEntityIndex typeIndex = getVirtualTypeIndex(entityType, scope, referenceName);
			if (typeIndex != null) {
				typeIndexes[count++] = typeIndex;
			}
		}
		if (count < typeIndexes.length) {
			typeIndexes = Arrays.copyOf(typeIndexes, count);
		}
		return ReferencePartitions.split(candidates, typeIndexes);
	}

	/**
	 * Returns the referenced-type entity index whose registry a read resolver reads for the reference of the named
	 * collection in the scope.
	 *
	 * @param entityType    the collection
	 * @param scope         the scope of the reference
	 * @param referenceName the reference
	 * @return the referenced-type entity index, or `null` when the collection holds none
	 */
	@Nullable
	private ReferencedTypeEntityIndex getVirtualTypeIndex(
		@Nonnull String entityType,
		@Nonnull Scope scope,
		@Nonnull String referenceName
	) {
		final EntityIndexKey typeIndexKey = new EntityIndexKey(
			EntityIndexType.REFERENCED_ENTITY_TYPE, scope, referenceName
		);
		final Index<?> typeIndex = getIndexByKeyReader(entityType).apply(typeIndexKey);
		if (typeIndex == null) {
			return null;
		}
		Assert.isPremiseValid(
			typeIndex instanceof ReferencedTypeEntityIndex,
			() -> "Expected " + ReferencedTypeEntityIndex.class.getSimpleName() + " under `" + typeIndexKey +
				"` but got " + typeIndex.getClass() + "!"
		);
		return (ReferencedTypeEntityIndex) typeIndex;
	}

	/**
	 * Returns the reduced group entity index of the named collection registered under the primary key, strictly.
	 *
	 * @param entityType           the collection the primary key belongs to, `null` for the queried one
	 * @param groupIndexPrimaryKey primary key of the group index
	 * @return the group index
	 * @throws GenericEvitaInternalError when the key names no reduced group entity index
	 */
	@Nonnull
	private ReducedGroupEntityIndex requireReducedGroupEntityIndex(
		@Nullable String entityType,
		int groupIndexPrimaryKey
	) {
		final Index<?> index = getIndexByPrimaryKeyOf(entityType, groupIndexPrimaryKey);
		Assert.isPremiseValid(
			index instanceof ReducedGroupEntityIndex,
			() -> "Expected index of type " + ReducedGroupEntityIndex.class + " with primary key " +
				groupIndexPrimaryKey + " in collection `" + entityType + "` but got " +
				(index == null ? "NULL" : index.getClass()) + "!"
		);
		return (ReducedGroupEntityIndex) index;
	}

	/**
	 * Returns the index of the named collection registered under the primary key: the index maps this context was
	 * created with for the queried collection, the collection's live indexes (dirty buffer first) for any other.
	 *
	 * @param entityType      the collection, `null` or equal to the queried entity type for the queried collection
	 * @param indexPrimaryKey primary key of the index
	 * @return the index or `null` when the primary key names nothing
	 */
	@Nullable
	private Index<?> getIndexByPrimaryKeyOf(@Nullable String entityType, int indexPrimaryKey) {
		return Objects.equals(this.entityType, entityType) ?
			this.indexesByPk.get(indexPrimaryKey) :
			getEntityCollectionOrThrowException(entityType, "access entity index")
				.getIndexByPrimaryKeyIfExists(indexPrimaryKey);
	}

	/**
	 * Returns the by-key index lookup of the named collection: the index maps this context was created with for the
	 * queried collection, the collection's live indexes (dirty buffer first) for any other.
	 *
	 * @param entityType the collection
	 * @return the lookup answering `null` when the key holds nothing
	 */
	@Nonnull
	private Function<EntityIndexKey, Index<?>> getIndexByKeyReader(@Nonnull String entityType) {
		if (Objects.equals(this.entityType, entityType)) {
			return this.indexes::get;
		}
		final EntityCollection collection = getEntityCollectionOrThrowException(entityType, "access entity index");
		return collection::getIndexByKeyIfExists;
	}

	/**
	 * Returns the by-primary-key index lookup of the named collection: the index maps this context was created with
	 * for the queried collection, the collection's live indexes (dirty buffer first) for any other.
	 *
	 * @param entityType the collection
	 * @return the lookup answering `null` when the primary key names nothing
	 */
	@Nonnull
	private IntFunction<Index<?>> getIndexByPrimaryKeyReader(@Nonnull String entityType) {
		if (Objects.equals(this.entityType, entityType)) {
			return this.indexesByPk::get;
		}
		final EntityCollection collection = getEntityCollectionOrThrowException(entityType, "access entity index");
		return collection::getIndexByPrimaryKeyIfExists;
	}

	/**
	 * Guards every telemetry step mutation, including runtime planning that holds the original context.
	 *
	 * @return whether telemetry has an open root and no verification execution is active
	 */
	private boolean isTelemetryRecording() {
		return !this.telemetryStack.isEmpty() && !this.inVerification && !isVerificationExecutionActive();
	}

	/**
	 * Returns whether a planning scope explicitly suppresses verification telemetry.
	 *
	 * @return true when new executions inherit the planning scope's dry-run mode
	 */
	boolean isVerificationTelemetrySuppressed() {
		return this.inVerification;
	}

	/**
	 * Suppresses telemetry while a captured operation plans or executes as part of verification.
	 * Nested scopes keep the suppression in place until the enclosing scope closes.
	 *
	 * @return the scope that restores live telemetry on close
	 */
	@Nonnull
	VerificationScope suppressVerificationTelemetry() {
		final boolean previous = this.inVerification;
		this.inVerification = true;
		return () -> this.inVerification = previous;
	}

	/**
	 * Restores the planning context's telemetry recording state after verification.
	 */
	@FunctionalInterface
	interface VerificationScope extends AutoCloseable {
		/** Restores the state at scope entry. */
		@Override
		void close();
	}

	/**
	 * Adds new step of query evaluation.
	 *
	 * The new step becomes a child of the currently open one and the new innermost step, so the sequence of
	 * `pushStep` / `popStep` calls made while planning builds the telemetry tree. **When telemetry was not
	 * requested or verification suppresses recording, this method and its paired {@link #popStep()} do nothing.**
	 * Callers are still expected to pop in a `finally` block: a step that is never popped is closed only by
	 * {@link #finalizeTelemetry()}, and its reported duration then stretches all the way to the end of the query.
	 *
	 * @param phase phase of the query evaluation the new step measures
	 */
	public void pushStep(@Nonnull QueryPhase phase) {
		if (isTelemetryRecording()) {
			this.telemetryStack.push(
				this.telemetryStack.getFirst().addStep(phase)
			);
		}
	}

	/**
	 * Adds new step of query evaluation, described by a message that tells the reader *which* concrete piece of
	 * work the step covers (which index, which nested filter, ...).
	 *
	 * The message is resolved only when telemetry is actually being collected. There is deliberately no overload
	 * taking a plain `String` - it would let the caller build the message before this guard is reached, which is
	 * exactly the cost telemetry must not impose on a query that did not ask for it.
	 *
	 * @param phase           phase of the query evaluation the new step measures
	 * @param messageSupplier description of the step, invoked only when telemetry is being collected
	 */
	public void pushStep(@Nonnull QueryPhase phase, @Nonnull Supplier<String> messageSupplier) {
		if (isTelemetryRecording()) {
			this.telemetryStack.push(
				this.telemetryStack.getFirst().addStep(phase, messageSupplier.get())
			);
		}
	}

	/**
	 * Returns the innermost step that is currently open, i.e. the node any measurement taken right now belongs to.
	 * Used by code that wants to annotate the running step with a value it just computed rather than open
	 * a step of its own.
	 *
	 * @return the open step, or NULL when telemetry is not being collected - callers must handle the NULL
	 *         instead of assuming telemetry is on
	 */
	@Nullable
	public QueryTelemetry getCurrentStep() {
		if (isTelemetryRecording()) {
			return this.telemetryStack.peek();
		}
		return null;
	}

	/**
	 * Returns true when telemetry is being collected **and** the query asked for the formula plan - the guard a
	 * caller must consult before walking a formula tree to describe it.
	 *
	 * Both halves are load-bearing. The recording guard excludes absent telemetry, verification siblings and active
	 * verification executions; execution callers additionally guard explicit dry runs through
	 * {@link QueryExecutionContext#isTelemetryPlanCollected()}. The request test is what keeps plain
	 * `queryTelemetry()` from paying for a structure it did not ask for.
	 *
	 * @return true when a plan recorded on the current step ends up in the response
	 */
	public boolean isTelemetryPlanCollected() {
		return isTelemetryRecording() && this.evitaRequest.isQueryTelemetryPlanRequested();
	}

	/**
	 * Finishes current query evaluation step, recording the time spent in it and making its parent the current
	 * step again. Does nothing when telemetry is not being collected, which is what allows call sites to pop
	 * unconditionally in a `finally` block.
	 */
	public void popStep() {
		if (isTelemetryRecording()) {
			this.telemetryStack.pop().finish();
		}
	}

	/**
	 * Finishes current query evaluation step, describing the outcome it arrived at. This is what distinguishes
	 * it from {@link #popStep()}: the description is only known *after* the work is done (the index that won,
	 * the estimated cost that decided it), so it cannot be supplied at push time.
	 *
	 * The message is resolved only when telemetry is actually being collected - see {@link #pushStep(QueryPhase,
	 * Supplier)} for why no plain `String` overload exists.
	 *
	 * @param messageSupplier description of the outcome, invoked only when telemetry is being collected
	 */
	public void popStep(@Nonnull Supplier<String> messageSupplier) {
		if (isTelemetryRecording()) {
			this.telemetryStack.pop().finish(messageSupplier.get());
		}
	}

	/**
	 * Returns {@link QueryTelemetry} root or throws an exception if no telemetry is initialized.
	 *
	 * The root is the *bottom* of the stack - the node seeded when this context was created. `push()` on
	 * an {@link ArrayDeque} is `addFirst()`, so the head of the deque is the innermost still-open step
	 * (that is what {@link #getCurrentStep()} returns); reading the head here would hand out whichever step
	 * happens to be open at the time of the call rather than the root of the tree.
	 *
	 * @return the root of the telemetry tree, with all steps collected so far hanging beneath it
	 * @throws GenericEvitaInternalError when telemetry is not being collected, or has already been drained by
	 *                                   {@link #finalizeTelemetry()}
	 */
	@Nonnull
	public QueryTelemetry getTelemetryRoot() {
		Assert.isPremiseValid(!this.telemetryStack.isEmpty(), "The telemetry is not initialized!");
		return this.telemetryStack.getLast();
	}

	/**
	 * Finalizes {@link QueryTelemetry} or throws an exception. This method can be called only once, because it
	 * empties the internal telemetry stack.
	 *
	 * Steps are still open at this point - extra results are fabricated from within the execution phase, so
	 * the phases enclosing that fabrication cannot have been popped yet. All of them are closed here, innermost
	 * first, which is why their measured durations include the extra result computation itself.
	 *
	 * Retrieve the tree with {@link #getTelemetryRoot()} **before** calling this method: afterwards the stack is
	 * empty and both methods fail their premise check.
	 *
	 * @throws GenericEvitaInternalError when telemetry is not being collected, or was already finalized
	 */
	public void finalizeTelemetry() {
		Assert.isPremiseValid(!this.telemetryStack.isEmpty(), "The telemetry has been already retrieved!");

		// there may be some steps still open at the time extra results is fabricated
		QueryTelemetry rootStep;
		do {
			rootStep = this.telemetryStack.pop();
			rootStep.finish();
		} while (!this.telemetryStack.isEmpty());
	}

	/** Signatures that stay on the planning context when another engine class delegates to it. */
	public interface OccurrencePlanningMethods {

		/**
		 * Returns the request's occurrence collection demand.
		 *
		 * @return resolved demand
		 */
		@Nonnull
		TextMatchesOccurrenceDemand getTextMatchesOccurrenceDemand();

		/**
		 * Returns the occurrence collection demand shared by memoized preparations.
		 *
		 * @return the root context's resolved demand
		 */
		@Nonnull
		TextMatchesOccurrenceDemand getRootTextMatchesOccurrenceDemand();

		/**
		 * Retrieves the evidence alongside a memoized fulltext preparation.
		 *
		 * @param entityIndexes indexes being evaluated
		 * @param constraint filter being evaluated
		 * @param additionalCacheKeys other formula memo discriminators
		 * @return existing or newly created evidence, null when unrequested or the formula was memoized without it
		 */
		@Nullable
		FulltextPreparationEvidence getFulltextPreparationEvidence(
			@Nonnull List<EntityIndex> entityIndexes, @Nonnull FilterConstraint constraint,
			@Nonnull long... additionalCacheKeys
		);

		/**
		 * Returns the main filter's occurrences in document order.
		 *
		 * @return immutable enumeration
		 */
		@Nonnull
		List<TextMatchesOccurrence> getTextMatchesOccurrenceEnumeration();

		/**
		 * Returns the root query's ordering positions when ranking was requested.
		 *
		 * @return the shared query enumeration
		 */
		@Nonnull
		OrderingOccurrences getOrderingOccurrenceEnumeration();
	}

	/**
	 * Returns the occurrence demand for this planning context.
	 *
	 * @return explicit or request-derived demand with formulas added when root text-match classification is enabled
	 *         and subscribed. Nested, internal and diagnostic contexts carry {@link TextMatchesOccurrenceDemand#NONE}.
	 */
	@Nonnull
	public TextMatchesOccurrenceDemand getTextMatchesOccurrenceDemand() {
		if (this.textMatchesOccurrenceDemand == null) {
			this.textMatchesOccurrenceDemand = resolveTextMatchesOccurrenceDemand();
		}
		return this.textMatchesOccurrenceDemand;
	}

	/**
	 * Lazily shares the normalized main filter's occurrence ids between plan candidates.
	 *
	 * @return occurrences in id order, or an empty list when collection is disabled
	 */
	@Nonnull
	public List<TextMatchesOccurrence> getTextMatchesOccurrenceEnumeration() {
		if (getTextMatchesOccurrenceDemand().isEmpty()) {
			return List.of();
		}
		if (this.textMatchesOccurrenceEnumeration == null) {
			this.textMatchesOccurrenceEnumeration = TextMatchesOccurrence.enumerate(getFilterBy());
		}
		return this.textMatchesOccurrenceEnumeration;
	}

	/**
	 * Lazily shares ordering positions and segment text ids between eligible root plan candidates.
	 *
	 * @return query positions in document order
	 */
	@Nonnull
	public OrderingOccurrences getOrderingOccurrenceEnumeration() {
		final TextMatchesOccurrenceDemand demand =
			this.parentContext == null ? getTextMatchesOccurrenceDemand() : TextMatchesOccurrenceDemand.NONE;
		Assert.isPremiseValid(
			demand != TextMatchesOccurrenceDemand.NONE && demand.capturesRanking(),
			"Only root planning with ranking capture enabled enumerates relevance orderings!"
		);
		if (this.orderingOccurrenceEnumeration == null) {
			this.orderingOccurrenceEnumeration = OrderingOccurrences.enumerateOrderings(
				getOrderBy(), getTextMatchesOccurrenceEnumeration().size()
			);
		}
		return this.orderingOccurrenceEnumeration;
	}

	/**
	 * Resolves the demand from requested telemetry parts and the optional text-match classification event.
	 * The event is created once for an opted-in root whose JFR subscriber is active during planning.
	 *
	 * @return combined demand, or the shared {@link TextMatchesOccurrenceDemand#NONE} when neither needs data
	 */
	@Nonnull
	private TextMatchesOccurrenceDemand resolveTextMatchesOccurrenceDemand() {
		final TextMatchesOccurrenceDemand demand;
		if (this.explicitTextMatchesOccurrenceDemand != null) {
			demand = this.explicitTextMatchesOccurrenceDemand;
		} else {
			final Integer expandedTermsLimit = this.evitaRequest.getQueryTelemetryExpandedTermsLimit();
			final boolean rankingRequested = this.evitaRequest.isQueryTelemetryRankingRequested();
			final int[] explainedPrimaryKeys = this.evitaRequest.getQueryTelemetryExplainedPrimaryKeys();
			final boolean explainRequested = !ArrayUtils.isEmpty(explainedPrimaryKeys);
			if (expandedTermsLimit == null && !rankingRequested && !explainRequested) {
				demand = TextMatchesOccurrenceDemand.NONE;
			} else {
				final EnumSet<Output> outputs = EnumSet.noneOf(Output.class);
				if (expandedTermsLimit != null) {
					outputs.add(Output.TEXT_MATCHING);
				}
				if (rankingRequested) {
					outputs.add(Output.RANKING);
				}
				if (explainRequested) {
					outputs.add(Output.EXPLAINED_ENTITIES);
				}
				final TextMatchesOccurrenceDemand selected =
					TextMatchesOccurrenceDemand.of(outputs.toArray(Output[]::new));
				final TextMatchesOccurrenceDemand limited =
					expandedTermsLimit == null ? selected : selected.withExpandedTermsLimit(expandedTermsLimit);
				demand = explainRequested ? limited.withExplainedPrimaryKeys(explainedPrimaryKeys) : limited;
			}
		}
		if (this.queryFinishedEvent != null && this.catalog.isTextMatchMetricEnabled() &&
			TextMatchClassifiedEvent.isRecordingEnabled()) {
			this.textMatchClassifiedEvent = new TextMatchClassifiedEvent(
				this.queryFinishedEvent.getCatalogName(), this.queryFinishedEvent.getEntityType()
			);
			return demand.withOccurrenceFormulas();
		}
		return demand;
	}

	/**
	 * Returns the event created when resolving classification demand for this root.
	 * @return classification event, or null when classification was inactive during planning
	 */
	@Nullable
	TextMatchClassifiedEvent getTextMatchClassifiedEvent() {
		return this.textMatchClassifiedEvent;
	}

	/**
	 * Shorthand for {@link EvitaRequest#getQuery()} and {@link Query#getFilterBy()}.
	 */
	@Nullable
	public FilterBy getFilterBy() {
		return this.evitaRequest.getQuery().getFilterBy();
	}

	/**
	 * Shorthand for {@link EvitaRequest#getQuery()} and {@link Query#getOrderBy()}.
	 */
	@Nullable
	public OrderConstraint getOrderBy() {
		return this.evitaRequest.getQuery().getOrderBy();
	}

	/**
	 * Shorthand for {@link EvitaRequest#getQuery()} and {@link Query#getRequire()}.
	 */
	@Nullable
	public RequireConstraint getRequire() {
		return this.evitaRequest.getQuery().getRequire();
	}

	/**
	 * Returns language specified in {@link EvitaRequest}. Language is valid for entire query.
	 */
	@Override
	@Nullable
	public Locale getLocale() {
		return this.evitaRequest.getLocale();
	}

	/**
	 * Returns query price mode specified in {@link EvitaRequest}. Query price mode is valid for entire query.
	 */
	@Nonnull
	public QueryPriceMode getQueryPriceMode() {
		return this.evitaRequest.getQueryPriceMode();
	}

	/**
	 * Returns schema of the catalog.
	 */
	@Nonnull
	public SealedCatalogSchema getCatalogSchema() {
		return this.catalog.getSchema();
	}

	/**
	 * Returns the catalog's installed analysis step providers for query fragment normalization.
	 * @return the catalog's analysis step registry
	 */
	@Nonnull
	public AnalysisStepRegistry getAnalysisStepRegistry() {
		return this.catalog.getAnalysisStepRegistry();
	}

	/** Validates each relevance ordering before index selection without changing search preparation. */
	void validateFulltextOrderings() {
		this.fulltextWeights = FulltextWeightResolver.validate(this);
	}

	/** Returns this collection's schema defaults; ordering weights travel only with scoring requests. */
	@Nonnull
	public FulltextScoringPolicy getFulltextScoringPolicy() {
		return getFulltextSchemaScoringPolicy(getSchema());
	}

	/**
	 * Returns the independently validated weights of one relevance ordering in its processing scopes.
	 *
	 * @param relevance the relevance ordering whose weights its sorter supplies to every scoring request
	 * @return immutable overrides keyed by place, empty when the ordering states no weight
	 * @throws io.evitadb.exception.GenericEvitaInternalError when the planner has not validated this ordering
	 */
	@Nonnull
	public Map<FulltextScoringPolicy.Place, Float> getFulltextWeights(
		@Nonnull RelevanceText relevance
	) {
		final Map<FulltextScoringPolicy.Place, Float> weights =
			this.fulltextWeights == null ? null : this.fulltextWeights.get(relevance);
		Assert.isPremiseValid(weights != null, "Relevance ordering weights must be validated before index selection!");
		return weights;
	}

	/**
	 * Returns the schema defaults of the given collection, built once per entity type and cached in this context.
	 * Query place weights never apply here, so composition reads target weights from here, also when a collection
	 * composes itself. Reference attributes come from
	 * {@link FulltextFieldDefinition#availableReferenceAttributes(ReferenceSchemaContract)}, the set field discovery
	 * searches, so an unbound reflected reference weighs only its locally declared attributes.
	 * @param schema schema whose search weights are read
	 * @return the schema defaults; their weights and coefficient are immutable, their caches belong to this query
	 */
	@Nonnull
	public FulltextScoringPolicy getFulltextSchemaScoringPolicy(@Nonnull EntitySchemaContract schema) {
		if (arePlanningMemosSuspended()) {
			return createFulltextScoringPolicy(schema);
		}
		if (this.fulltextScoringPolicies == null) {
			this.fulltextScoringPolicies = CollectionUtils.createHashMap(2);
		}
		return this.fulltextScoringPolicies.computeIfAbsent(
			schema.getName(), name -> createFulltextScoringPolicy(schema)
		);
	}

	/**
	 * Collects the schema defaults used to weight this entity type's text matches.
	 *
	 * @param schema the collection's resolved schema
	 * @return the policy for its own and composed text
	 */
	@Nonnull
	private static FulltextScoringPolicy createFulltextScoringPolicy(@Nonnull EntitySchemaContract schema) {
		final Map<FulltextFieldKey, Float> weights = CollectionUtils.createHashMap(16);
		final Map<String, Float> referenceWeights = CollectionUtils.createHashMap(schema.getReferences().size());
		for (final AttributeSchemaContract attribute : schema.getAttributes().values()) {
			if (attribute.isSearchableInAnyScope()) {
				weights.put(FulltextFieldKey.attribute(attribute.getName()), attribute.getSearchWeight().floatValue());
			}
		}
		for (final AssociatedDataSchemaContract data : schema.getAssociatedData().values()) {
			if (data.isSearchableInAnyScope()) {
				weights.put(FulltextFieldKey.associatedData(data.getName()), data.getSearchWeight().floatValue());
			}
		}
		for (final ReferenceSchemaContract reference : schema.getReferences().values()) {
			referenceWeights.put(reference.getName(), reference.getSearchableThroughWeight().floatValue());
			for (final AttributeSchemaContract attribute :
				FulltextFieldDefinition.availableReferenceAttributes(reference).values()) {
				if (attribute.isSearchableInAnyScope()) {
					weights.put(FulltextFieldKey.referenceAttribute(reference.getName(), attribute.getName()),
						attribute.getSearchWeight().floatValue());
				}
			}
		}
		return new FulltextScoringPolicy(weights, referenceWeights);
	}

	/**
	 * Returns the configured submitted-search policy of this query's engine.
	 * @return the immutable runtime fulltext policy
	 */
	@Nonnull
	public FulltextTypoParameters getFulltextTypoParameters() {
		return this.catalog.getFulltextTypoParameters();
	}

	/**
	 * Returns the analyzer registry of the catalog targeted by this query - the one the fulltext indexes of its
	 * collections were built with, through which the text of a fulltext query is analyzed.
	 *
	 * @return the catalog's analyzer registry
	 */
	@Nonnull
	public FulltextAnalyzerRegistry getFulltextAnalyzerRegistry() {
		return this.catalog.getFulltextAnalyzerRegistry();
	}

	/**
	 * Returns the entity-type name ↔ compact primary key resolver backed by the catalog targeted by this query.
	 * Used by the globally-unique attribute filter translators to decode the entity type stored inside the
	 * global unique index's packed tuples.
	 */
	@Nonnull
	public EntityTypeClassifierResolver getEntityTypeClassifierResolver() {
		return this.catalog;
	}

	/**
	 * Returns the effective attribute key-function resolver for this query's catalog snapshot.
	 * Callers bind it with the selected lookup role's fold locale before reading raw values.
	 *
	 * @return the attribute normalization resolver
	 */
	@Nonnull
	public AttributeNormalizationResolver getAttributeNormalizationResolver() {
		return this.entityCollection == null ? this.catalog.getAttributeNormalizationResolver() :
			this.entityCollection.getAttributeNormalizationResolver();
	}

	/**
	 * Returns the resolver of the collection owning the attribute, which differs from this query's own resolver when
	 * the attribute lives in a traversed or referenced entity type.
	 *
	 * @param ownerType the entity type owning the attribute, `null` to use {@link #getAttributeNormalizationResolver()}
	 * @param reason    what the resolver is needed for, reported when the owner's collection does not exist
	 * @return the attribute normalization resolver of the owner
	 */
	@Nonnull
	public AttributeNormalizationResolver getAttributeNormalizationResolver(
		@Nullable String ownerType, @Nonnull String reason
	) {
		return ownerType == null ? getAttributeNormalizationResolver() :
			getEntityCollectionOrThrowException(ownerType, reason).getAttributeNormalizationResolver();
	}

	/**
	 * Returns the internal schema of the collection this query targets, resolving and caching it on first use.
	 *
	 * @return internal schema of the target collection
	 * @throws EntityCollectionRequiredException when the query does not target a single known collection - check
	 *                                           {@link #isEntityTypeKnown()} first if that is a possibility
	 */
	@Nonnull
	public EntitySchema getSchema() {
		if (this.entitySchema == null) {
			this.entitySchema = getEntityCollectionOrThrowException(this.entityType, "access entity schema").getInternalSchema();
		}
		return this.entitySchema;
	}

	/**
	 * Returns entity schema by its type.
	 */
	@Nonnull
	public EntitySchemaContract getSchema(@Nonnull String entityType) {
		return getEntityCollectionOrThrowException(entityType, "access entity schema").getSchema();
	}

	/**
	 * Returns true if passed {@link DebugMode} is enabled in the query.
	 * Accessor method cache the found result so that consecutive calls of this method are pretty fast.
	 */
	public boolean isDebugModeEnabled(@Nonnull DebugMode debugMode) {
		return this.evitaRequest.isDebugModeEnabled(debugMode);
	}

	/**
	 * Returns global {@link GlobalEntityIndex} of the collection if the target entity collection is known.
	 */
	@Nonnull
	public Optional<GlobalEntityIndex> getGlobalEntityIndexIfExists(@Nonnull Scope scope) {
		return getIndexIfExists(GLOBAL_INDEX_KEY.get(scope), GlobalEntityIndex.class);
	}

	/**
	 * Returns global {@link GlobalEntityIndex} of the collection or throws an exception.
	 */
	@Nonnull
	public GlobalEntityIndex getGlobalEntityIndex(@Nonnull Scope scope) {
		return getIndexIfExists(GLOBAL_INDEX_KEY.get(scope), GlobalEntityIndex.class)
			.orElseThrow(() -> new GenericEvitaInternalError("Global index of entity unexpectedly not found!"));
	}

	/**
	 * Returns the global {@link GlobalEntityIndex} of **another** collection in the given scope - the sibling of
	 * {@link #getGlobalEntityIndexIfExists(Scope)} for entity types this query does not target itself.
	 *
	 * @param entityType entity type whose global index is requested
	 * @param scope      scope the index belongs to
	 * @return the global index or empty result when the collection has none in that scope
	 */
	@Nonnull
	public Optional<GlobalEntityIndex> getGlobalEntityIndexIfExists(@Nonnull String entityType, @Nonnull Scope scope) {
		return getEntityIndex(entityType, GLOBAL_INDEX_KEY.get(scope), GlobalEntityIndex.class);
	}

	/**
	 * Binds eligible canonical instances after formula deduplication and preserves the supplied graph.
	 * The effective supervisor is already resolved for this planning root;
	 * disabled and ineligible roots do no key work.
	 *
	 * Checks and schema-refusal resolution leave the graph untouched, as do sessionless and untyped queries.
	 *
	 * @param formula canonical formula graph to analyse
	 * @return the original formula graph
	 */
	@Nonnull
	public Formula analyse(@Nonnull Formula formula) {
		final String theEntityType = this.evitaRequest.getEntityType();
		if (this.evitaSession != null && theEntityType != null && !arePlanningMemosSuspended()) {
			return this.cacheSupervisor.analyse(this.evitaSession, theEntityType, formula);
		} else {
			return formula;
		}
	}

	/**
	 * Analyses a histogram computer under the actual calling execution context.
	 *
	 * @param <U> the value produced by the extra-result computation
	 * @param <T> the cacheable computer type accepted for analysis
	 * @param computer extra-result computation
	 * @param context execution context controlling planning, prefetch and sampling suspension
	 * @return the original computer or a wrapper preserving its result contract
	 */
	@Nonnull
	public <U, T extends CacheableEvitaResponseExtraResultComputer<U>> EvitaResponseExtraResultComputer<U> analyse(
		@Nonnull T computer, @Nonnull QueryExecutionContext context
	) {
		final String theEntityType = this.evitaRequest.getEntityType();
		if (this.evitaSession != null && theEntityType != null && !arePlanningMemosSuspended()) {
			return this.cacheSupervisor.analyse(this.evitaSession, theEntityType, computer, context);
		} else {
			return computer;
		}
	}

	/**
	 * Method returns appropriate {@link EntityCollection} for the {@link #evitaRequest} or empty value.
	 */
	@Nonnull
	public Optional<EntityCollection> getEntityCollection(@Nullable String entityType) {
		if (entityType == null) {
			return Optional.empty();
		} else if (Objects.equals(entityType, this.entityType) && this.entityCollection != null) {
			return Optional.of(this.entityCollection);
		} else {
			return Optional.ofNullable(
				(EntityCollection) this.catalog.getCollectionForEntity(entityType).orElse(null)
			);
		}
	}

	/**
	 * Method returns appropriate {@link EntityCollection} for the {@link #evitaRequest} or throws comprehensible
	 * exception. In order exception to be comprehensible you need to provide sensible `reason` for accessing
	 * the collection in the input parameter.
	 */
	@Nonnull
	public EntityCollection getEntityCollectionOrThrowException(@Nullable String entityType, @Nonnull String reason) {
		return getEntityCollection(entityType)
			.orElseThrow(() -> new EntityCollectionRequiredException(reason));
	}

	/**
	 * Method returns appropriate {@link EntityCollection} for the {@link #evitaRequest} or throws comprehensible
	 * exception. In order exception to be comprehensible you need to provide sensible `reason` for accessing
	 * the collection in the input parameter.
	 */
	@Nonnull
	public EntityCollection getEntityCollectionOrThrowException(@Nullable String entityType, @Nonnull Supplier<String> reasonSupplier) {
		return getEntityCollection(entityType)
			.orElseThrow(() -> new EntityCollectionRequiredException(reasonSupplier.get()));
	}

	/**
	 * Returns the context that plans `entityType` in `locale`: this context when no locale is supplied or this
	 * context already plans in it, otherwise a nested context whose request carries `locale` as an explicit
	 * override. The locale becomes context only - no predicate is added to the filter. A nested context collects
	 * the schema capabilities its planning requests on its own; the caller drains them into this context.
	 * A locale context carries no relevance ordering weights: they travel with the sorter's scoring requests, never
	 * with search preparation. Referenced-entity query contexts are created separately and keep their existing
	 * target defaults and fixed source factor.
	 *
	 * @param entityType the entity type for the nested context. A null type triggers
	 *                   {@link EntityCollectionRequiredException} when a nested context is needed.
	 * @param filterBy   the filter of the nested request, NULL when it has none
	 * @param locale     the locale to plan in, NULL to keep the locale of this context
	 * @param scopes     the scopes of the nested request
	 * @param reason     why the collection of `entityType` is needed, reported when it does not exist
	 * @return this context, or a nested context planning in `locale`
	 */
	@Nonnull
	public QueryPlanningContext getContextInLocale(
		@Nullable String entityType,
		@Nullable FilterBy filterBy,
		@Nullable Locale locale,
		@Nonnull Set<Scope> scopes,
		@Nonnull String reason
	) {
		if (locale == null || locale.equals(getLocale())) {
			return this;
		}
		final EntityCollection collection = getEntityCollectionOrThrowException(entityType, reason);
		return collection.createQueryContext(
			this,
			this.evitaRequest.deriveCopyWith(collection.getEntityType(), filterBy, null, locale, scopes),
			this.evitaSession
		);
	}

	/**
	 * Method creates new {@link EvitaRequest} for particular `entityType` that takes all passed `requiredConstraints`
	 * into the account. Fabricated request is expected to be used only for passing the scope to
	 * {@link EntityCollection#limitEntity(EntityContract, EvitaRequest, EvitaSessionContract)}  or
	 * {@link EntityCollection#enrichEntity(EntityContract, EvitaRequest, EvitaSessionContract)}  methods.
	 */
	@Nonnull
	public EvitaRequest fabricateFetchRequest(@Nullable String entityType, @Nonnull EntityFetchRequire requirements) {
		return this.evitaRequest.deriveCopyWith(entityType, requirements);
	}

	/**
	 * This method is used to avoid multiple creation of the exactly same outputs of the nested queries that involve
	 * creating separate optimized calculation formula tree. There are usually multiple formula calculation trees
	 * created when trying to find the most optimal one - only the least expensive is used at the end. Because
	 * the nested tree is evaluated separately we need to cache its result to avoid unnecessary multiple creations
	 * of the exactly same nested query formula tree.
	 *
	 * Formulas are expected to be invoked in planning phase and share the same {@link #internalExecutionContext}.
	 *
	 * The cache always lives on the **root** context - a nested context forwards the call to its parent - so
	 * a formula computed while planning one candidate index is reused by every other candidate and by every
	 * sub-query of the same client query. The caller's resolved locale is part of the key, so identical predicates
	 * evaluated in different inherited locales cannot share an answer.
	 *
	 * Constraint checks bypass the shared formula memo.
	 *
	 * @param entityIndexes       indexes the formula is going to be evaluated against; their ids form part of
	 *                            the cache key, because the very same constraint yields a different result on
	 *                            a different index set
	 * @param constraint          caching key for which the lambda should be invoked only once
	 * @param formulaSupplier     the lambda that creates the formula
	 * @param additionalCacheKeys extra discriminators for callers whose result depends on something beyond
	 *                            the index set and the constraint; they are negated before being merged with
	 *                            the index ids, so that they land in the negative half of the key space and
	 *                            do not collide with the (positive) index ids
	 * @return created formula, already initialized with {@link #internalExecutionContext}
	 */
	@Nonnull
	public Formula computeOnlyOnce(
		@Nonnull List<EntityIndex> entityIndexes,
		@Nonnull FilterConstraint constraint,
		@Nonnull Supplier<Formula> formulaSupplier,
		long... additionalCacheKeys
	) {
		return computeOnlyOnce(entityIndexes, constraint, formulaSupplier, getLocale(), additionalCacheKeys);
	}

	/**
	 * Forwards the caller's locale unchanged to the root cache. Identical filters evaluated against the same indexes
	 * may produce different answers when their enclosing entity levels supply different locales. Checks bypass the
	 * memo even when reading data for a schema refusal.
	 *
	 * @param entityIndexes the indexes being evaluated
	 * @param constraint the filter being evaluated
	 * @param formulaSupplier the formula computation
	 * @param locale the caller's resolved locale, NULL when absent
	 * @param additionalCacheKeys the caller's other discriminators
	 * @return the memoized or newly computed formula
	 */
	@Nonnull
	private Formula computeOnlyOnce(
		@Nonnull List<EntityIndex> entityIndexes,
		@Nonnull FilterConstraint constraint,
		@Nonnull Supplier<Formula> formulaSupplier,
		@Nullable Locale locale,
		@Nonnull long[] additionalCacheKeys
	) {
		if (this.parentContext == null) {
			if (this.constraintCheckOnly || this.resolvingConstraintRefusal) {
				final Formula formula = formulaSupplier.get();
				formula.initialize(this.internalExecutionContext);
				return formula;
			}
			if (this.internalCache == null) {
				this.internalCache = new HashMap<>();
			}
			final InternalCacheKey cacheKey = new InternalCacheKey(
				LongStream.concat(
					entityIndexes.stream().mapToLong(EntityIndex::getId),
					Arrays.stream(additionalCacheKeys).map(Math::negateExact)
				).toArray(),
				constraint,
				locale
			);
			final Formula cachedResult = this.internalCache.get(cacheKey);
			if (cachedResult == null) {
				final Formula computedResult = formulaSupplier.get();
				computedResult.initialize(this.internalExecutionContext);
				this.internalCache.put(cacheKey, computedResult);
				return computedResult;
			} else {
				return cachedResult;
			}
		} else {
			return this.parentContext.computeOnlyOnce(
				entityIndexes, constraint, formulaSupplier, locale, additionalCacheKeys
			);
		}
	}

	/**
	 * Returns the root context's demand, which governs evidence for every caller of the shared formula memo.
	 *
	 * @return the root context's resolved demand
	 */
	@Nonnull
	public TextMatchesOccurrenceDemand getRootTextMatchesOccurrenceDemand() {
		QueryPlanningContext rootContext = this;
		while (rootContext.parentContext != null) {
			rootContext = rootContext.parentContext;
		}
		return rootContext.getTextMatchesOccurrenceDemand();
	}

	/**
	 * Retrieves evidence for the same key as {@link #computeOnlyOnce(List, FilterConstraint, Supplier, long...)}.
	 * The caller that misses the formula memo fills the evidence.
	 *
	 * @param entityIndexes indexes being evaluated
	 * @param constraint filter being evaluated
	 * @param additionalCacheKeys other formula memo discriminators
	 * @return existing or newly created evidence, null when unrequested or the formula was memoized without it
	 */
	@Nullable
	public FulltextPreparationEvidence getFulltextPreparationEvidence(
		@Nonnull List<EntityIndex> entityIndexes, @Nonnull FilterConstraint constraint,
		@Nonnull long... additionalCacheKeys
	) {
		return getFulltextPreparationEvidence(entityIndexes, constraint, getLocale(), additionalCacheKeys);
	}

	/**
	 * Carries the caller's locale to the root, using the same key as the private `computeOnlyOnce` overload.
	 *
	 * @param entityIndexes indexes being evaluated
	 * @param constraint filter being evaluated
	 * @param locale caller's resolved locale, null when absent
	 * @param additionalCacheKeys other formula memo discriminators
	 * @return existing or newly created evidence, null when unrequested or the formula was memoized without it
	 */
	@Nullable
	private FulltextPreparationEvidence getFulltextPreparationEvidence(
		@Nonnull List<EntityIndex> entityIndexes, @Nonnull FilterConstraint constraint,
		@Nullable Locale locale, @Nonnull long[] additionalCacheKeys
	) {
		if (this.parentContext != null) {
			return this.parentContext.getFulltextPreparationEvidence(
				entityIndexes, constraint, locale, additionalCacheKeys
			);
		}
		if (!getTextMatchesOccurrenceDemand().needsPreparationEvidence()) {
			return null;
		}
		final InternalCacheKey cacheKey = new InternalCacheKey(
			LongStream.concat(
				entityIndexes.stream().mapToLong(EntityIndex::getId),
				Arrays.stream(additionalCacheKeys).map(Math::negateExact)
			).toArray(),
			constraint,
			locale
		);
		final FulltextPreparationEvidence existing =
			this.fulltextPreparationEvidence == null ? null : this.fulltextPreparationEvidence.get(cacheKey);
		if (existing != null || (this.internalCache != null && this.internalCache.containsKey(cacheKey))) {
			return existing;
		}
		if (this.fulltextPreparationEvidence == null) {
			this.fulltextPreparationEvidence = CollectionUtils.createHashMap(4);
		}
		final FulltextPreparationEvidence evidence = new FulltextPreparationEvidence();
		this.fulltextPreparationEvidence.put(cacheKey, evidence);
		return evidence;
	}

	/**
	 * Memoizes a planning decision that is derived twice for the same constraint within a single plan, so that the
	 * second derivation is a map lookup instead of a repeat of the work.
	 *
	 * The canonical case is {@link io.evitadb.core.query.filter.translator.reference.BidirectionalReferenceRewriter}:
	 * {@link io.evitadb.core.query.indexSelection.IndexSelectionVisitor} asks whether a constraint will be answered
	 * from the counterpart end - because if it will, the owner-side index set must not be discovered at all - and the
	 * reference translator then asks for the plan itself. Both derivations read the same schemas and the same
	 * index cardinalities and cannot disagree.
	 *
	 * **Why this is sound.** The supplier must be a pure function of this context's schemas and indexes, the
	 * constraint and the scopes. Planning runs against a committed catalog snapshot, so no index can change
	 * underneath it mid-plan and the second evaluation is guaranteed to equal the first. A supplier that reads
	 * anything else does not belong here.
	 *
	 * **Why `scopes` is part of the key.** The same constraint is planned more than once under *different*
	 * processing scopes, because index selection explores alternative {@link io.evitadb.core.query.indexSelection.TargetIndexes}
	 * and each alternative carries its own scope set. Keying on the constraint alone would hand back a decision
	 * taken for a different scope set - a wrong answer rather than a slow one, and one that would stay invisible on
	 * a single-scope schema where {@link Scope#DEFAULT_SCOPES} makes every alternative agree.
	 *
	 * **Why it is not delegated to {@link #parentContext}.** Unlike
	 * {@link #computeOnlyOnce(List, FilterConstraint, Supplier, long...)}, whose key carries the index identifiers
	 * and therefore identifies the context too, a decision memoized here is only valid against the schemas and
	 * indexes of the context that produced it. A nested query has its own, so it gets its own cache.
	 *
	 * The key compares the constraint by identity, not by the value equality constraints implement. That makes a
	 * miss certain when the same constraint is rebuilt rather than reused - and a miss costs exactly what the call
	 * cost before this method existed, never a wrong result. A caller that has to rebuild its key on every call
	 * needs {@link #computeOncePerKey(Object, Supplier)} instead.
	 *
	 * Constraint checks derive the decision without consulting or updating this memo, including on refusal.
	 *
	 * @param constraint the constraint the decision belongs to, compared by identity
	 * @param scopes     processing scopes the decision was taken under
	 * @param supplier   derives the decision; may return NULL, which is memoized as such
	 * @param <T>        type of the memoized decision
	 * @return the decision, freshly derived or memoized, NULL when the supplier yields NULL
	 */
	@Nullable
	public <T> T computeOncePerConstraint(
		@Nonnull Constraint<?> constraint,
		@Nonnull Set<Scope> scopes,
		@Nonnull Supplier<T> supplier
	) {
		if (arePlanningMemosSuspended()) {
			return supplier.get();
		}
		if (this.constraintScopeCache == null) {
			this.constraintScopeCache = new HashMap<>();
		}
		final ConstraintScopeCacheKey cacheKey = new ConstraintScopeCacheKey(constraint, scopes);
		final Object cached = this.constraintScopeCache.get(cacheKey);
		if (cached != null) {
			//noinspection unchecked
			return cached == NULL_DECISION ? null : (T) cached;
		}
		final T computed = supplier.get();
		this.constraintScopeCache.put(cacheKey, computed == null ? NULL_DECISION : computed);
		return computed;
	}

	/**
	 * Memoizes a planning structure under a key compared by value, so that the second request for it within this
	 * plan is a map lookup instead of a repeat of the work.
	 *
	 * Unlike {@link #computeOncePerConstraint(Constraint, Set, Supplier)}, the key is compared by value: it is meant
	 * for callers that cannot hold on to one key instance - the filtered `referenceContent` fetch re-translates its
	 * filter once per reduced index, rebuilding every constraint it derives - and whose key therefore has to
	 * identify the structure by what it is derived from. The same soundness rule applies: the supplier must be a
	 * pure function of this context's schemas and indexes and of what the key identifies.
	 *
	 * The key's type selects the type of the memoized value, which is what makes the cast below safe - a key type
	 * must therefore belong to a single caller. Like {@link #computeOncePerConstraint(Constraint, Set, Supplier)},
	 * the memo is not delegated to {@link #parentContext}: the structures are only valid against the schemas and
	 * indexes of the context that derived them.
	 *
	 * Constraint checks derive the structure without consulting or updating this memo, including on refusal.
	 *
	 * @param key      value-equal key identifying everything the structure is derived from
	 * @param supplier derives the structure on the first request
	 * @param <T>      type of the memoized structure
	 * @return the structure, freshly derived or memoized
	 */
	@Nonnull
	public <T> T computeOncePerKey(@Nonnull Object key, @Nonnull Supplier<T> supplier) {
		if (arePlanningMemosSuspended()) {
			return Objects.requireNonNull(supplier.get());
		}
		if (this.valueKeyedCache == null) {
			this.valueKeyedCache = new HashMap<>();
		}
		//noinspection unchecked
		final T cached = (T) this.valueKeyedCache.get(key);
		if (cached != null) {
			return cached;
		}
		// not `computeIfAbsent` - a supplier that memoizes a structure of its own would modify the map mid-call
		final T computed = Objects.requireNonNull(supplier.get());
		this.valueKeyedCache.put(key, computed);
		return computed;
	}

	/**
	 * Runs a schema-only translation with the query's planning memos suspended. Nested contexts of the same
	 * query inherit the mode, including those created during the check. The memos are keyed by indexes that hold
	 * data, while the check translates over empty stand-ins - a formula it memoized would answer a later data plan
	 * with nothing, and a formula it found would make it read data. The mode the call found is restored afterwards.
	 *
	 * **Why the check exists.** A query that index selection proves to match nothing is answered by an empty plan,
	 * but its constraints are still translated once more, so that it refuses exactly what the same query refuses
	 * where the entities exist and requests the same schema capabilities. Without the check a schema-invalid query
	 * would pass on an empty collection and fail once data arrives.
	 *
	 * **Why the mode exists.** Checks run often. The check of a query proven empty runs for every such query, and
	 * such queries are common in storefront traffic. Other parts of a query are checked in the mode as well. Their
	 * formula is thrown away, and they share this context with the plan that follows, which may run over data:
	 *
	 * - the nested filter of a reference in a scope that holds no type index of it,
	 * - the entity filter of a bidirectional reference whose counterpart rewrite found no candidate owner,
	 * - the row filter of fetched references,
	 * - the declared facet group filters of an owner with no entity in the searched scopes,
	 * - the index selection of a nested filter.
	 *
	 * Translated by the ordinary data paths, a check costs as much as planning over data. A nested filter reached
	 * through a reference is planned and computed over the populated target collection, partitions are resolved and
	 * superset bitmaps are unioned, so both time and allocation grow with the data. In this mode the cost depends on
	 * the schema only: an empty answer stays fast and allocates almost nothing on a collection of any size. The
	 * measurements are in `documentation/adr/2026-12-14-empty-query-check-reads-no-data.md`.
	 *
	 * **What a translator owes the mode.** While {@link #isConstraintCheckOnly()} is true, a translator:
	 *
	 * - raises the same schema refusals and registers the same requested capabilities as it does over data,
	 * - reads no index that holds data. The indexes of its processing scope are stand-ins already. A translator that
	 *   reaches beyond them must use an empty stand-in or skip the read: another collection, the partition registry,
	 *   a hierarchy tree, or a formula computed during planning,
	 * - still resolves the target collection, so that an unknown collection is refused alike,
	 * - leaves no state that a later plan over data reads. A check shares the context with the plan over data that may
	 *   follow, and such state would decide that plan wrongly. This method suspends the memos keyed by indexes: the
	 *   analysis of a formula for caching, {@link #computeOnlyOnce(List, FilterConstraint, Supplier, long...)},
	 *   {@link #computeOncePerConstraint} and {@link #computeOncePerKey}. Other state it does not suspend, so a check
	 *   must not write it: hierarchy roots recorded for the query, and the facet relations memoized by
	 *   {@link #getFacetRelationType} and `isFacetGroupRelationType`, which refuse to resolve a relation in this mode,
	 * - checks a nested entity or group filter through {@link #checkNestedFilterOnce}, the memo a check keeps on
	 *   purpose. It is keyed by the filter and its scopes rather than by indexes, so a filter repeated in the query
	 *   is checked once,
	 * - reads data only through {@link #resolveDataForConstraintRefusal(Supplier)}, after the check has decided to
	 *   refuse and the refusal has to name a value that only the data holds.
	 *
	 * A refusal that depends on stored data rather than on the schema is therefore not raised by the check.
	 *
	 * @param translation the discarded translation
	 */
	public void runInConstraintCheckMode(@Nonnull Runnable translation) {
		if (this.parentContext != null) {
			this.parentContext.runInConstraintCheckMode(translation);
		} else {
			final boolean wasChecking = this.constraintCheckOnly;
			this.constraintCheckOnly = true;
			try {
				translation.run();
			} finally {
				this.constraintCheckOnly = wasChecking;
			}
		}
	}

	/**
	 * Reports the mode inherited by visitors created within a schema-only translation.
	 *
	 * @return true while the query checks constraints for a discarded translation, false while such a check resolves
	 *         the data for its refusal - the planning memos stay suspended even then
	 */
	public boolean isConstraintCheckOnly() {
		return this.parentContext == null ?
			this.constraintCheckOnly : this.parentContext.isConstraintCheckOnly();
	}

	/**
	 * Resolves the values needed to report a refusal after a check detects a missing schema prerequisite.
	 * The resolution uses the ordinary data translators with the check's planning memos still suspended.
	 *
	 * @param resolution reads the data needed by the refusal
	 * @param <T> the type of the resolved values
	 * @return the values to include in the refusal
	 */
	@Nonnull
	public <T> T resolveDataForConstraintRefusal(@Nonnull Supplier<T> resolution) {
		if (this.parentContext != null) {
			return this.parentContext.resolveDataForConstraintRefusal(resolution);
		}
		final boolean wasChecking = this.constraintCheckOnly;
		final boolean wasResolvingRefusal = this.resolvingConstraintRefusal;
		this.constraintCheckOnly = false;
		this.resolvingConstraintRefusal = true;
		try {
			return resolution.get();
		} finally {
			this.constraintCheckOnly = wasChecking;
			this.resolvingConstraintRefusal = wasResolvingRefusal;
		}
	}

	/**
	 * Reports whether this logical query is checking constraints or resolving a refusal from such a check.
	 *
	 * @return true when the translation must bypass the planning memos
	 */
	private boolean arePlanningMemosSuspended() {
		return this.parentContext == null
			? this.constraintCheckOnly || this.resolvingConstraintRefusal
			: this.parentContext.arePlanningMemosSuspended();
	}

	/**
	 * Checks a nested filter once per logical query and registers its capability requests on this context.
	 * A repeated check can arrive through a different, independently drained context, so it reuses and hands
	 * over the original capability holders. A refusal propagates without leaving a memo entry.
	 *
	 * @param targetEntityType collection whose schema the filter uses
	 * @param filterBy nested filter being checked
	 * @param checkedScopes scopes searched by this pass
	 * @param requestedScopes scopes admitting `inScope` in the nested filter
	 * @param checkIndexSelection whether this pass includes the validation performed during index selection
	 * @param check translation over empty indexes that returns the capabilities it requested
	 */
	public void checkNestedFilterOnce(
		@Nonnull String targetEntityType,
		@Nonnull FilterBy filterBy,
		@Nonnull Set<Scope> checkedScopes,
		@Nonnull Set<Scope> requestedScopes,
		boolean checkIndexSelection,
		@Nonnull Supplier<List<SchemaCapabilityUsage>> check
	) {
		QueryPlanningContext rootContext = this;
		while (rootContext.parentContext != null) {
			rootContext = rootContext.parentContext;
		}
		if (rootContext.nestedFilterChecks == null) {
			rootContext.nestedFilterChecks = CollectionUtils.createHashMap(4);
		}
		final Locale locale = ofNullable(QueryUtils.resolveLocale(filterBy)).orElseGet(this::getLocale);
		final NestedFilterCheckKey key = new NestedFilterCheckKey(
			targetEntityType, filterBy, Set.copyOf(checkedScopes), Set.copyOf(requestedScopes), locale,
			checkIndexSelection
		);
		final Map<NestedFilterCheckKey, List<SchemaCapabilityUsage>> checks = rootContext.nestedFilterChecks;
		List<SchemaCapabilityUsage> capabilities = checks.get(key);
		if (capabilities == null) {
			// A check can recursively add successful child checks to the same map.
			capabilities = check.get();
			checks.put(key, capabilities);
		}
		for (final SchemaCapabilityUsage capability : capabilities) {
			registerRequestedCapability(capability);
		}
	}

	/**
	 * Returns bitmap with newly generated virtual primary keys using masking function
	 * {@link #getOrRegisterEntityReferenceMaskId(EntityReferenceContract)}.
	 *
	 * This is the single entry point into the masking machinery and the place that lazily allocates both
	 * reference indexes - which is why the masking function itself is not exposed.
	 *
	 * @param entityReferences references to be translated into (possibly virtual) primary keys
	 * @return bitmap of primary keys usable in the formula tree
	 * @see #getOrRegisterEntityReferenceMaskId(EntityReferenceContract) for more information
	 */
	@Nonnull
	public final Bitmap translateEntityReference(@Nonnull EntityReferenceContract... entityReferences) {
		if (this.entityReferencePkReverseIndex == null) {
			this.entityReferencePkReverseIndex = CollectionUtils.createHashMap(entityReferences.length);
			this.entityReferencePkIndex = new IntObjectHashMap<>(entityReferences.length);
		}
		return new BaseBitmap(
			Arrays.stream(entityReferences)
				.mapToInt(this::getOrRegisterEntityReferenceMaskId)
				.toArray()
		);
	}

	/**
	 * Method returns requested {@link EntityReference} by specifying its primary key (either virtual or real).
	 *
	 * This is the inverse of the masking done during filtering and the last step before primary keys leave
	 * the query. A key that was never masked (or a query that masked nothing at all) is paired with the target
	 * collection's entity type, which is the only sensible interpretation in that case.
	 *
	 * @param primaryKey virtual or real primary key
	 * @return entity reference the key stands for
	 */
	@Nonnull
	public EntityReference translateToEntityReference(int primaryKey) {
		if (this.entityReferencePkSequence > 0) {
			return ofNullable(this.entityReferencePkIndex.get(primaryKey))
				.map(EntityReference::new)
				.orElseGet(() -> new EntityReference(this.getSchema().getName(), primaryKey));
		} else {
			return new EntityReference(this.getSchema().getName(), primaryKey);
		}
	}

	/**
	 * Returns true if at least one primary key was masked by
	 * {@link #getOrRegisterEntityReferenceMaskId(EntityReferenceContract)}, i.e. whether the primary keys travelling
	 * through the formula tree are virtual and have to be translated back before they leave the query.
	 *
	 * @return true if at least one primary key was masked
	 */
	public boolean isAtLeastOneMaskedPrimaryAssigned() {
		return this.entityReferencePkSequence > 0;
	}

	/**
	 * Returns {@link EntityReferenceContract} for passed primary key if it was previously registered by
	 * {@link #getOrRegisterEntityReferenceMaskId(EntityReferenceContract)}.
	 *
	 * @param primaryKey primary key of the entity
	 * @return entity reference contract or empty if not found
	 */
	@Nonnull
	public Optional<EntityReferenceContract> getEntityReferenceIfExist(int primaryKey) {
		return ofNullable(this.entityReferencePkIndex)
			.map(it -> it.get(primaryKey));
	}

	/**
	 * Returns virtual id assigned by {@link #getOrRegisterEntityReferenceMaskId(EntityReferenceContract)} or real
	 * primary key from {@link EntityContract#getPrimaryKey()}.
	 *
	 * Used when a prefetched entity body has to be matched against the bitmaps the formula tree works with. While
	 * masking is active the entity **must** already be registered - an unknown entity means the formula tree and
	 * the prefetched set disagree, and it fails loudly rather than silently producing a wrong key.
	 *
	 * @param entity entity to be translated
	 * @return primary key under which the entity is known inside this query
	 */
	public int translateEntity(@Nonnull EntityContract entity) {
		final int primaryKey = Objects.requireNonNull(entity.getPrimaryKey());
		if (this.entityReferencePkSequence > 0) {
			return Objects.requireNonNull(
				this.entityReferencePkReverseIndex.get(
					new EntityReference(entity.getType(), primaryKey)
				)
			);
		} else {
			return primaryKey;
		}
	}

	/**
	 * Method returns requested entity primary key by specifying its primary key (either virtual or real).
	 *
	 * Unlike {@link #translateToEntityReference(int)} it drops the entity type, so it is only usable where
	 * the collection is already known from the context. An unrecognized key is passed through unchanged.
	 *
	 * @param primaryKey virtual or real primary key
	 * @return real primary key of the entity
	 */
	public int translateToEntityPrimaryKey(int primaryKey) {
		if (this.entityReferencePkSequence > 0) {
			final EntityReferenceContract referencedEntity = this.entityReferencePkIndex.get(primaryKey);
			return referencedEntity == null ? primaryKey : referencedEntity.getPrimaryKey();
		} else {
			return primaryKey;
		}
	}

	/**
	 * Publishes the hierarchy translator's memoized node formula for one scope. The formula is already initialized
	 * by the translator's cache, or is the empty formula when that scope has no tree.
	 *
	 * @param entitySchema the source collection whose reference or own hierarchy the occurrence addresses
	 * @param constraint the translated hierarchy occurrence
	 * @param scope the scope whose tree was resolved
	 * @param nodes the complete resolved node formula, including the constraint's modifiers
	 */
	public void setResolvedHierarchyNodes(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull HierarchyFilterConstraint constraint,
		@Nonnull Scope scope,
		@Nonnull Formula nodes
	) {
		if (this.resolvedHierarchyNodes == null) {
			this.resolvedHierarchyNodes = new HashMap<>();
		}
		this.resolvedHierarchyNodes.putIfAbsent(
			new ResolvedHierarchyNodesKey(
				entitySchema.getName(), new ConstraintScopeCacheKey(constraint, Set.of(scope))
			),
			nodes
		);
	}

	/**
	 * Returns the nodes already resolved for a hierarchy occurrence in one scope. A missing resolution is a planning
	 * error: filtering must resolve every conjunctive hierarchy occurrence before traversal partitions are selected.
	 *
	 * @param entitySchema the source collection of the ordered reference
	 * @param constraint the hierarchy occurrence bounding the traversal
	 * @param scope the scope of the bounded owner partitions
	 * @return the resolved nodes, possibly empty
	 */
	@Nonnull
	public Bitmap getResolvedHierarchyNodes(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull HierarchyFilterConstraint constraint,
		@Nonnull Scope scope
	) {
		final Formula nodes = this.resolvedHierarchyNodes == null ? null :
			this.resolvedHierarchyNodes.get(
				new ResolvedHierarchyNodesKey(
					entitySchema.getName(), new ConstraintScopeCacheKey(constraint, Set.of(scope))
				)
			);
		Assert.isPremiseValid(nodes != null, "Hierarchy nodes must be resolved before traverse planning!");
		return nodes.compute();
	}

	/**
	 * Sets resolved hierarchy root nodes formula of one occurrence of a hierarchy filter constraint, to be shared among
	 * the filter and the requirement phase.
	 *
	 * The first formula recorded for a constraint and a scope set wins: within one scope set a constraint is
	 * translated once per scope index and the translation deliberately lets the first applicable scope take precedence
	 * (LIVE before ARCHIVED), so the roots have to follow the same precedence rather than being overwritten by
	 * a later scope.
	 *
	 * @param hierarchyFilterConstraint the constraint whose roots were resolved
	 * @param scopes                    the processing scopes the occurrence was translated in
	 * @param rootHierarchyNodesFormula formula computing primary keys of the hierarchy roots
	 */
	public void setRootHierarchyNodesFormula(
		@Nonnull HierarchyFilterConstraint hierarchyFilterConstraint,
		@Nonnull Set<Scope> scopes,
		@Nonnull Formula rootHierarchyNodesFormula
	) {
		if (this.rootHierarchyNodesFormula == null) {
			this.rootHierarchyNodesFormula = CollectionUtils.createLinkedHashMap(4);
		}
		this.rootHierarchyNodesFormula.putIfAbsent(
			new ScopedHierarchyFilter(hierarchyFilterConstraint, scopes), rootHierarchyNodesFormula
		);
	}

	/**
	 * Sets resolved hierarchy having/exclusion predicate of one occurrence of a hierarchy filter constraint, to be
	 * shared among the filter and the requirement phase.
	 *
	 * The first predicate recorded for a constraint and a scope set wins, for the same reason as in
	 * {@link #setRootHierarchyNodesFormula(HierarchyFilterConstraint, Set, Formula)}.
	 *
	 * @param hierarchyFilterConstraint the constraint whose node visibility was resolved
	 * @param scopes                    the processing scopes the occurrence was translated in
	 * @param hierarchyHavingPredicate  predicate deciding which hierarchy nodes are traversable
	 */
	public void setHierarchyHavingPredicate(
		@Nonnull HierarchyFilterConstraint hierarchyFilterConstraint,
		@Nonnull Set<Scope> scopes,
		@Nonnull HierarchyFilteringPredicate hierarchyHavingPredicate
	) {
		if (this.hierarchyHavingPredicate == null) {
			this.hierarchyHavingPredicate = CollectionUtils.createLinkedHashMap(4);
		}
		this.hierarchyHavingPredicate.putIfAbsent(
			new ScopedHierarchyFilter(hierarchyFilterConstraint, scopes), hierarchyHavingPredicate
		);
	}

	/**
	 * Returns the node visibility predicate declared by the passed hierarchy filter constraint for the statistics of
	 * the passed scope.
	 *
	 * The caller passes the constraint the extra result decided to describe - resolved by
	 * {@link EvitaRequest#getHierarchyWithin(String)} - so the visibility always belongs to that very hierarchy.
	 * A NULL constraint, and a constraint that declares no `having` / `havingAnyChild` / `excluding` filter, both
	 * yield NULL, which the computers read as "every node is traversable".
	 *
	 * The predicate comes from an occurrence covering the scope - see
	 * {@link #findCoveringResolution(Map, HierarchyFilterConstraint, Scope)}. NULL is returned as well when no
	 * occurrence covers the scope: the constraint does not restrict that scope's entities at all.
	 *
	 * @param hierarchyFilterConstraint the constraint whose node visibility is asked for, may be NULL
	 * @param scope                     the scope the statistics are computed for
	 * @return the predicate declared by that constraint, or NULL when it declared none for the scope
	 */
	@Nullable
	public HierarchyFilteringPredicate getHierarchyHavingPredicate(
		@Nullable HierarchyFilterConstraint hierarchyFilterConstraint,
		@Nonnull Scope scope
	) {
		return this.hierarchyHavingPredicate == null || hierarchyFilterConstraint == null ?
			null : findCoveringResolution(this.hierarchyHavingPredicate, hierarchyFilterConstraint, scope);
	}

	/**
	 * Finds what an occurrence of the constraint covering `scope` resolved: the occurrence translated in exactly that
	 * scope (inside `inScope(scope, ...)`, or in a query over that scope only) is preferred, then the first recorded
	 * occurrence whose processing scopes contain it (a top-level constraint of a query over several scopes). An
	 * occurrence that does not cover the scope - one inside an `inScope` of another scope - never answers for it.
	 *
	 * @param resolutions               the resolutions recorded per occurrence, in the order they were recorded
	 * @param hierarchyFilterConstraint the constraint whose resolution is asked for
	 * @param scope                     the scope the statistics are computed for
	 * @param <T>                       the type of the resolution
	 * @return the resolution of a covering occurrence, or NULL when no occurrence covers the scope
	 */
	@Nullable
	private static <T> T findCoveringResolution(
		@Nonnull Map<ScopedHierarchyFilter, T> resolutions,
		@Nonnull HierarchyFilterConstraint hierarchyFilterConstraint,
		@Nonnull Scope scope
	) {
		final T exact = resolutions.get(new ScopedHierarchyFilter(hierarchyFilterConstraint, EnumSet.of(scope)));
		if (exact != null) {
			return exact;
		}
		for (final Map.Entry<ScopedHierarchyFilter, T> entry : resolutions.entrySet()) {
			final ScopedHierarchyFilter key = entry.getKey();
			if (key.scopes().contains(scope) && key.constraint().equals(hierarchyFilterConstraint)) {
				return entry.getValue();
			}
		}
		return null;
	}

	/**
	 * Returns true if passed `groupId` of `referenceName` facets are requested to be joined by conjunction (AND) on
	 * particular level.
	 *
	 * @param referenceSchema reference schema of the facet group
	 * @param groupId         group id to be tested
	 * @param level           level of the facet group relation (within group, between groups)
	 */
	public boolean isFacetGroupConjunction(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId,
		@Nonnull FacetGroupRelationLevel level
	) {
		return isFacetGroupRelationType(FacetRelationType.CONJUNCTION, referenceSchema, groupId, level);
	}

	/**
	 * Returns true if passed `groupId` of `referenceName` facets are requested to be joined by negation (AND NOT) on
	 * particular level.
	 *
	 * @param referenceSchema reference schema of the facet group
	 * @param groupId         group id to be tested
	 * @param level           level of the facet group relation (within group, between groups)
	 */
	public boolean isFacetGroupNegation(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId,
		@Nonnull FacetGroupRelationLevel level
	) {
		return isFacetGroupRelationType(FacetRelationType.NEGATION, referenceSchema, groupId, level);
	}

	/**
	 * Returns true if passed `groupId` of `referenceName` facets are requested to be joined by exclusivity on
	 * particular level.
	 *
	 * @param referenceSchema reference schema of the facet group
	 * @param groupId         group id to be tested
	 * @param level           level of the facet group relation (within group, between groups)
	 */
	public boolean isFacetGroupExclusivity(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId,
		@Nonnull FacetGroupRelationLevel level
	) {
		return isFacetGroupRelationType(FacetRelationType.EXCLUSIVITY, referenceSchema, groupId, level);
	}

	/**
	 * Checks the reference of every facet relation constraint the query declares and plans its group filter, so that
	 * a constraint which cannot take effect fails the query whatever else the query asks for. A filter is otherwise
	 * planned only when something asks about its relation - `facetHaving` asks about some relations of the references
	 * it selects, the reference summary about others of the references it summarizes, and exclusivity is asked about
	 * only while impacts are computed - so the same filter would fail one query and be silently ignored by another.
	 * A constraint naming a reference the entity schema does not have would be ignored by every query, because
	 * nothing in the query can ever ask about it, so it is refused as `referenceContent` and
	 * `referenceSummaryOfReference` naming such a reference are.
	 *
	 * A query with owner rows retains the predicates for later facet filtering. If the owner has no rows in the
	 * searched scopes, validate each declaration in check mode so its target indexes are left unread.
	 *
	 * @throws ReferenceNotFoundException when a constraint names a reference the entity schema does not have
	 * @throws io.evitadb.exception.EvitaInvalidUsageException when a group filter is declared for a reference without
	 *                                                          a group type
	 * @throws EntityNotManagedException when a group filter asks a group type not managed by evitaDB about anything
	 *                                   but the primary keys of the groups
	 */
	public void assertFacetGroupFiltersEvaluable() {
		if (!isEntityTypeKnown()) {
			// without a target collection there is no reference schema to check the constraints against
			return;
		}
		final EntitySchema schema = getSchema();
		final List<FacetGroupsConstraint> declarations =
			QueryUtils.findRequires(this.evitaRequest.getQuery(), FacetGroupsConstraint.class);
		if (declarations.isEmpty()) {
			return;
		}
		if (isConstraintCheckOnly() || getScopes().stream().noneMatch(
			scope -> getGlobalEntityIndexIfExists(scope).filter(index -> !index.getAllPrimaryKeys().isEmpty())
				.isPresent()
		)) {
			runInConstraintCheckMode(() -> verifyFacetGroupFilters(schema, declarations));
		} else {
			verifyFacetGroupFilters(schema, declarations);
		}
	}

	/**
	 * Translates every declared group filter, including declarations unused by the query's other constraints.
	 *
	 * @param schema schema of the owner
	 * @param declarations the facet relations to verify
	 */
	private void verifyFacetGroupFilters(
		@Nonnull EntitySchema schema, @Nonnull List<FacetGroupsConstraint> declarations
	) {
		for (final FacetGroupsConstraint constraint : declarations) {
			final String referenceName = constraint.getReferenceName();
			final ReferenceSchemaContract referenceSchema = schema.getReference(referenceName)
				.orElseThrow(() -> new ReferenceNotFoundException(referenceName, schema));
			if (constraint.getFacetGroups().isPresent()) {
				// asking about a facet without a group plans the filter without testing any group against it
				final FacetRelationType relationType = switch (constraint) {
					case FacetGroupsConjunction ignored -> FacetRelationType.CONJUNCTION;
					case FacetGroupsDisjunction ignored -> FacetRelationType.DISJUNCTION;
					case FacetGroupsNegation ignored -> FacetRelationType.NEGATION;
					case FacetGroupsExclusivity ignored -> FacetRelationType.EXCLUSIVITY;
					default -> throw new GenericEvitaInternalError("Unknown facet relation constraint: " + constraint);
				};
				isFacetGroupRelationDeclaredAt(
					relationType, referenceSchema, null, constraint.getFacetGroupRelationLevel()
				);
			}
		}
	}

	/**
	 * Refuses a request-wide default negation within the groups that cannot take effect. The query result and the
	 * reference summary negate a group only by its relation to the other groups, and a default negation within the
	 * groups is served there only while the default between them is a conjunction - by De Morgan's laws negating each
	 * facet of a group and combining them with AND is the same set as negating the group's disjunction - or
	 * a negation itself. With any other default between groups there is no relation that could negate a group, and
	 * the negation would be silently ignored by both the result and the summary.
	 *
	 * @throws io.evitadb.exception.EvitaInvalidUsageException when `facetCalculationRules` sets a negation within the
	 *                                                          groups and neither a conjunction nor a negation between
	 *                                                          them
	 */
	public void assertDefaultFacetRelationsEffective() {
		final FacetRelationType groupRelationType = this.evitaRequest.getDefaultGroupRelationType();
		Assert.isTrue(
			this.evitaRequest.getDefaultFacetRelationType() != FacetRelationType.NEGATION ||
				groupRelationType == FacetRelationType.CONJUNCTION || groupRelationType == FacetRelationType.NEGATION,
			() -> "The `facetCalculationRules(NEGATION, " + groupRelationType + ")` requirement cannot take effect: " +
				"a group of options is negated by its relation to the other groups, and a negation within the groups " +
				"applies there only while the groups are combined by `CONJUNCTION` or negated themselves - with `" +
				groupRelationType + "` between the groups no option would be negated. Use " +
				"`facetCalculationRules(NEGATION, CONJUNCTION)`, or set the negation between the groups instead."
		);
	}

	/**
	 * Returns the relation the facets of the passed group take at the passed level. This is the one resolution the
	 * query result and the reference summary share, so that the summary predicts the products the result returns:
	 *
	 * - a relation the query declares for the reference, and whose group filter matches the group (or which has no
	 *   filter at all), takes precedence over the request-wide default of `facetCalculationRules`
	 * - when several declared relations match the group, the first of {@link #DECLARED_RELATION_PRECEDENCE} wins
	 * - the default for the level decides only a group no declared relation matches - a default negation within the
	 *   groups included, which negates the groups it decides between groups too, see
	 *   {@link #getDefaultFacetRelationType}
	 *
	 * The relation is memoized in {@link #facetGroupRelations}, so it is never resolved in check mode - see
	 * {@link #assertFacetRelationResolvedOverData}.
	 *
	 * @param referenceSchema the schema of the reference to which the facet group belongs
	 * @param groupId         the identifier of the group; NULL for the facets without a group
	 * @param level           the level of the facet group relation (within group, between groups)
	 * @return the relation of the facets of the group at the level
	 * @throws GenericEvitaInternalError when the relation is not memoized yet and the context is in check mode
	 */
	@Nonnull
	public FacetRelationType getFacetRelationType(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId,
		@Nonnull FacetGroupRelationLevel level
	) {
		final FacetGroupRelations relations = getFacetGroupRelations(referenceSchema, groupId);
		final FacetRelationType memoized = relations.getRelationType(level);
		if (memoized != null) {
			return memoized;
		}
		assertFacetRelationResolvedOverData();
		final FacetRelationType declared = getDeclaredFacetRelationType(referenceSchema, groupId, level);
		final FacetRelationType resolved = declared == null ?
			getDefaultFacetRelationType(referenceSchema, groupId, level) : declared;
		relations.setRelationType(level, resolved);
		return resolved;
	}

	/**
	 * Determines whether the specified relation type applies to the facets of the passed group at the passed level.
	 * Shared implementation of the four `isFacetGroup*` methods, which differ only in the relation type they ask
	 * about. The relation applies when the query declares it for the group, or when it is the request-wide default for
	 * the level and the query declares no relation for the group at all - a declared relation always takes precedence
	 * over the default, see {@link #getFacetRelationType}.
	 *
	 * Unlike {@link #getFacetRelationType}, two declared relations may both apply - e.g. a conjunction declared within
	 * the group together with a negation, which is honoured at both levels: the facets of such a group are combined
	 * with AND and the group is negated.
	 *
	 * The answer is memoized in {@link #facetGroupRelations}, so it is never resolved in check mode - see
	 * {@link #assertFacetRelationResolvedOverData}.
	 *
	 * @param relationType    the type of the facet relation to be checked
	 * @param referenceSchema the schema of the reference to which the facet group belongs
	 * @param groupId         the identifier of the group being considered; can be null if no group is specified
	 * @param level           the level of facet group relation that should be considered in the evaluation
	 * @return `true` if the relation type applies to the facets of the group, `false` otherwise
	 * @throws GenericEvitaInternalError when the answer is not memoized yet and the context is in check mode
	 */
	private boolean isFacetGroupRelationType(
		@Nonnull FacetRelationType relationType,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId,
		@Nonnull FacetGroupRelationLevel level
	) {
		final FacetGroupRelations relations = getFacetGroupRelations(referenceSchema, groupId);
		final int relationBit = FacetGroupRelations.getRelationBit(relationType, level);
		if (relations.isApplicationResolved(relationBit)) {
			return relations.isApplying(relationBit);
		}
		assertFacetRelationResolvedOverData();
		final boolean applying = isFacetGroupRelationDeclared(relationType, referenceSchema, groupId, level) ||
			(getDefaultFacetRelationType(referenceSchema, groupId, level) == relationType &&
				getDeclaredFacetRelationType(referenceSchema, groupId, level) == null);
		relations.setApplication(relationBit, applying);
		return applying;
	}

	/**
	 * Refuses to resolve a facet relation in check mode. A check answers `false` for every group a declared group
	 * filter decides (see {@link #isFacetGroupRelationDeclaredAt}), and {@link #facetGroupRelations} is not suspended
	 * by a check, so the memoized answer would decide the relations of a later plan over data in this context.
	 * A relation memoized before the check is still served, because reading it writes nothing.
	 *
	 * @throws GenericEvitaInternalError when the context is in check mode
	 */
	private void assertFacetRelationResolvedOverData() {
		Assert.isPremiseValid(
			!isConstraintCheckOnly(),
			"Facet relations must not be resolved in constraint check mode, a later plan over data would reuse them!"
		);
	}

	/**
	 * Returns the memoized relations of the passed facet group of the passed reference, creating an empty record on
	 * the first ask - see {@link #facetGroupRelations}.
	 *
	 * @param referenceSchema the schema of the reference to which the facet group belongs
	 * @param groupId         the identifier of the group; NULL for the facets without a group
	 * @return the memoized relations of the group
	 */
	@Nonnull
	private FacetGroupRelations getFacetGroupRelations(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId
	) {
		if (this.facetGroupRelations == null) {
			this.facetGroupRelations = CollectionUtils.createHashMap(8);
		}
		return this.facetGroupRelations
			.computeIfAbsent(referenceSchema.getName(), referenceName -> new FacetGroupRelationsOfReference())
			.get(groupId);
	}

	/**
	 * Returns the first relation of {@link #DECLARED_RELATION_PRECEDENCE} the query declares for the passed group at
	 * the passed level, or NULL when it declares none of them.
	 *
	 * @param referenceSchema the schema of the reference to which the facet group belongs
	 * @param groupId         the identifier of the group; NULL for the facets without a group
	 * @param level           the level of the facet group relation
	 * @return the declared relation, or null when the default of the level decides
	 */
	@Nullable
	private FacetRelationType getDeclaredFacetRelationType(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId,
		@Nonnull FacetGroupRelationLevel level
	) {
		for (final FacetRelationType relationType : DECLARED_RELATION_PRECEDENCE) {
			if (isFacetGroupRelationDeclared(relationType, referenceSchema, groupId, level)) {
				return relationType;
			}
		}
		return null;
	}

	/**
	 * Returns the request-wide default relation the facets of the passed group take at the passed level - the one
	 * `facetCalculationRules` sets, or the system default when the query does not change it.
	 *
	 * A negation is the one relation whose level does not change the outcome while the other level stays at its
	 * system default: by De Morgan's laws, negating each facet of a group and combining them with AND is the same set
	 * as negating the group's disjunction. Both the query result and the reference summary negate a group only by its
	 * relation to the other groups, so a default negation within the groups, with the default between them left at
	 * the system conjunction, is served between groups as well - just as a declared negation is honoured at both
	 * levels (see {@link EvitaRequest#getFacetGroupNegation}). It negates only the groups it decides within: a group
	 * declaring its own relation within it takes the default between groups as it stands.
	 *
	 * @param referenceSchema the schema of the reference to which the facet group belongs
	 * @param groupId         the identifier of the group; NULL for the facets without a group
	 * @param level           the level of the facet group relation
	 * @return the default relation of the facets of the group at the level
	 */
	@Nonnull
	private FacetRelationType getDefaultFacetRelationType(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId,
		@Nonnull FacetGroupRelationLevel level
	) {
		if (level == FacetGroupRelationLevel.WITH_DIFFERENT_FACETS_IN_GROUP) {
			return this.evitaRequest.getDefaultFacetRelationType();
		}
		final FacetRelationType groupRelationType = this.evitaRequest.getDefaultGroupRelationType();
		return groupRelationType == FacetRelationType.CONJUNCTION &&
			this.evitaRequest.getDefaultFacetRelationType() == FacetRelationType.NEGATION &&
			getDeclaredFacetRelationType(
				referenceSchema, groupId, FacetGroupRelationLevel.WITH_DIFFERENT_FACETS_IN_GROUP
			) == null ?
			FacetRelationType.NEGATION : groupRelationType;
	}

	/**
	 * Returns true when the query declares the passed relation for the passed group at the passed level - see
	 * {@link #isFacetGroupRelationDeclaredAt} for how one declaration decides it.
	 *
	 * A negation is honoured at both levels whichever level declares it (see
	 * {@link EvitaRequest#getFacetGroupNegation}), so a group is negated at either level when it matches the negation
	 * served for either of them. Asking only the passed level is not enough: when each level declares a negation of
	 * its own, the request serves each level its own declaration, and a group matching only the declaration of the
	 * other level would not be negated at this one.
	 *
	 * @param relationType    the type of the facet relation to be checked
	 * @param referenceSchema the schema of the reference to which the facet group belongs
	 * @param groupId         the identifier of the group being considered; can be null if no group is specified
	 * @param level           the level of facet group relation that should be considered in the evaluation
	 * @return `true` if the query declares the relation for the group at the level
	 */
	private boolean isFacetGroupRelationDeclared(
		@Nonnull FacetRelationType relationType,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId,
		@Nonnull FacetGroupRelationLevel level
	) {
		if (relationType == FacetRelationType.NEGATION) {
			return isFacetGroupRelationDeclaredAt(
				FacetRelationType.NEGATION, referenceSchema, groupId,
				FacetGroupRelationLevel.WITH_DIFFERENT_FACETS_IN_GROUP
			) || isFacetGroupRelationDeclaredAt(
				FacetRelationType.NEGATION, referenceSchema, groupId, FacetGroupRelationLevel.WITH_DIFFERENT_GROUPS
			);
		}
		return isFacetGroupRelationDeclaredAt(relationType, referenceSchema, groupId, level);
	}

	/**
	 * Returns true when the relation settings the request serves for the passed level decide the passed group:
	 *
	 * - the query declares no such relation for the reference at the level - `false`
	 * - the relation is declared **without** a filter - it applies to every group, hence `true`
	 * - the relation is declared **with** a filter - the filter is planned into a predicate (memoized in
	 *   {@link #facetGroupPredicates}, since it is asked about many groups in a row) and the group is tested against
	 *   it; a facet with no group at all cannot match such a filter and gets `false`
	 *
	 * The filter is planned even when the asked facet has no group, so that a filter which cannot be evaluated fails
	 * every query declaring it - see {@link #createFacetGroupPredicate}. {@link #assertFacetGroupFiltersEvaluable}
	 * relies on that: it asks about a facet without a group at the level each constraint declares, to plan every
	 * declared filter up front.
	 *
	 * In check mode the declaration is translated without testing a group or memoizing a predicate, and the answer is
	 * `false` whatever the group. {@link #getFacetRelationType} and {@link #isFacetGroupRelationType} memoize what
	 * this method answers in {@link #facetGroupRelations}, which a check does not suspend, so both refuse to resolve
	 * a relation in check mode - the check's `false` would otherwise decide the relations of a later plan over data.
	 *
	 * @param relationType    the type of the facet relation to be checked
	 * @param referenceSchema the schema of the reference to which the facet group belongs
	 * @param groupId         the identifier of the group being considered; can be null if no group is specified
	 * @param level           the level whose relation settings are read
	 * @return `true` if the relation settings of the level decide the group
	 */
	private boolean isFacetGroupRelationDeclaredAt(
		@Nonnull FacetRelationType relationType,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nullable Integer groupId,
		@Nonnull FacetGroupRelationLevel level
	) {
		final String referenceName = referenceSchema.getName();
		// the settings are read for the level being asked about - a relation declared between groups must not
		// decide the relation between the facets inside one group, and vice versa (negation excepted, see
		// EvitaRequest#getFacetGroupNegation)
		final Optional<FacetFilterBy> facetSettings = switch (relationType) {
			case CONJUNCTION -> this.evitaRequest.getFacetGroupConjunction(referenceName, level);
			case DISJUNCTION -> this.evitaRequest.getFacetGroupDisjunction(referenceName, level);
			case NEGATION -> this.evitaRequest.getFacetGroupNegation(referenceName, level);
			case EXCLUSIVITY -> this.evitaRequest.getFacetGroupExclusivity(referenceName, level);
		};
		if (facetSettings.isEmpty()) {
			return false;
		}
		final FacetFilterBy facetFilterBy = facetSettings.get();
		final FilterBy filterBy = facetFilterBy.filterBy();
		if (filterBy == null) {
			return true;
		}
		// the filter is planned before the group is looked at: a filter that cannot be evaluated must fail the query
		// even when only facets without a group ask about it, just as it fails the reference summary, which asks
		// about every group of the reference
		if (isConstraintCheckOnly()) {
			createFacetGroupPredicate(relationType, referenceSchema, facetFilterBy, filterBy);
			return false;
		}
		final FilteringFormulaPredicate groupPredicate = getFacetGroupPredicates()
			.computeIfAbsent(
				facetFilterBy,
				declaration -> createFacetGroupPredicate(relationType, referenceSchema, declaration, filterBy)
			);
		// a facet without a group cannot match a group filter
		return groupId != null && groupPredicate.test(groupId);
	}

	/**
	 * Plans the group filter of a facet relation constraint into a predicate testing the primary keys of the facet
	 * groups. A filter that cannot be evaluated is refused with a client error, so that the query fails the same way
	 * whether the result, the reference summary, or both of them ask about it.
	 *
	 * @param relationType    the relation type the filter belongs to
	 * @param referenceSchema the schema of the reference whose groups are filtered
	 * @param facetFilterBy   the relation settings carrying the filter, used in the telemetry step description
	 * @param filterBy        the group filter of the settings
	 * @return the predicate testing group keys, NULL for an unmanaged group in check mode
	 * @throws io.evitadb.exception.EvitaInvalidUsageException when the reference has no group type at all
	 * @throws EntityNotManagedException when the group type is not managed by evitaDB and the filter asks about
	 *                                   anything but the primary keys of the groups
	 */
	@Nullable
	private FilteringFormulaPredicate createFacetGroupPredicate(
		@Nonnull FacetRelationType relationType,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull FacetFilterBy facetFilterBy,
		@Nonnull FilterBy filterBy
	) {
		final String referenceName = referenceSchema.getName();
		final String referencedGroupType = referenceSchema.getReferencedGroupType();
		Assert.isTrue(
			referencedGroupType != null,
			() -> "The `" + getRelationConstraintName(relationType) + "` constraint of reference `" + referenceName +
				"` declares a group filter, but the reference has no group type, so the filter cannot be evaluated!"
		);
		final Supplier<String> stepDescription = () -> "Facet group " + relationType.name().toLowerCase() +
			" of `" + referenceName + "` filter: " + facetFilterBy;
		if (referenceSchema.isReferencedGroupTypeManaged()) {
			// the filter is checked against the group schema in every requested scope, also in a scope the group type
			// holds no entity of - see FilterByVisitor#createFormulaForTheFilter
			return new FilteringFormulaPredicate(this, getScopes(), filterBy, referencedGroupType, stepDescription);
		} else {
			// the stub indexes of a group type evitaDB does not manage know the primary keys of the groups and nothing
			// else - planning any other constraint would fail on an error that does not name the actual cause
			if (FinderVisitor.findConstraint(filterBy, QueryPlanningContext::isNotAnsweredByGroupPrimaryKeys) != null) {
				throw new EntityNotManagedException(referencedGroupType);
			}
			if (isConstraintCheckOnly()) {
				// The allowed syntax above uses only primary keys. There is no group collection to check.
				return null;
			}
			return new FilteringFormulaPredicate(
				this,
				getThrowingGlobalIndexesForNonManagedEntityTypeGroup(referenceName, referencedGroupType),
				filterBy,
				null,
				stepDescription
			);
		}
	}

	/**
	 * Returns true when the passed constraint of a facet group filter cannot be answered from the primary keys of the
	 * groups alone - i.e. it is neither the filter root, a logical container, nor one of the primary key constraints.
	 * The primary key ranges (`entityPrimaryKeyBetween`, `entityPrimaryKeyGreaterThan` and the others) are translated
	 * against the superset of all primary keys, which the stub index of a group type evitaDB does not manage knows.
	 *
	 * @param constraint the constraint of the group filter
	 * @return true when the constraint needs more than the primary keys of the groups
	 */
	private static boolean isNotAnsweredByGroupPrimaryKeys(@Nonnull Constraint<?> constraint) {
		return !(constraint instanceof FilterBy || constraint instanceof And || constraint instanceof Or ||
			constraint instanceof Not || constraint instanceof EntityPrimaryKeyInSet ||
			constraint instanceof EntityPrimaryKeyBetween || constraint instanceof EntityPrimaryKeyGreaterThan ||
			constraint instanceof EntityPrimaryKeyGreaterThanEquals || constraint instanceof EntityPrimaryKeyLessThan ||
			constraint instanceof EntityPrimaryKeyLessThanEquals);
	}

	/**
	 * Returns the name of the require constraint that declares the passed facet relation type, so that an error
	 * message names the constraint the client actually wrote.
	 *
	 * @param relationType the relation type
	 * @return the name of the constraint declaring it
	 */
	@Nonnull
	private static String getRelationConstraintName(@Nonnull FacetRelationType relationType) {
		return switch (relationType) {
			case CONJUNCTION -> "facetGroupsConjunction";
			case DISJUNCTION -> "facetGroupsDisjunction";
			case NEGATION -> "facetGroupsNegation";
			case EXCLUSIVITY -> "facetGroupsExclusivity";
		};
	}

	/**
	 * Returns the hierarchy filter constraint as it applies to the hierarchy statistics of the passed scope: the
	 * constraint itself, or NULL when it is a `hierarchyWithin` no occurrence of which covers the scope - see
	 * {@link #findCoveringResolution(Map, HierarchyFilterConstraint, Scope)}. Such a constraint does not restrict that
	 * scope's entities at all, so the statistics of the scope are computed as if the query had no hierarchy filter.
	 *
	 * A `hierarchyWithinRoot` is returned as it is: it declares no roots of its own, so its statistics start at the
	 * index roots whether an occurrence covers the scope or not, and its node visibility is resolved per scope by
	 * {@link #getHierarchyHavingPredicate(HierarchyFilterConstraint, Scope)}.
	 *
	 * @param hierarchyFilterConstraint the constraint resolved by {@link EvitaRequest#getHierarchyWithin(String)},
	 *                                  may be NULL
	 * @param scope                     the scope the statistics are computed for
	 * @return the constraint restricting the scope, or NULL when there is none
	 */
	@Nullable
	public HierarchyFilterConstraint getHierarchyFilterForScope(
		@Nullable HierarchyFilterConstraint hierarchyFilterConstraint,
		@Nonnull Scope scope
	) {
		if (hierarchyFilterConstraint instanceof HierarchyWithin &&
			(this.rootHierarchyNodesFormula == null ||
				findCoveringResolution(this.rootHierarchyNodesFormula, hierarchyFilterConstraint, scope) == null)) {
			return null;
		}
		return hierarchyFilterConstraint;
	}

	/**
	 * Returns primary keys of all root hierarchy nodes that cover the hierarchy requested by the passed constraint.
	 *
	 * The caller passes the constraint the extra result decided to describe - resolved by
	 * {@link EvitaRequest#getHierarchyWithin(String)} and narrowed by
	 * {@link #getHierarchyFilterForScope(HierarchyFilterConstraint, Scope)} - so the roots always belong to that very
	 * hierarchy. A NULL constraint, and a constraint that declares no roots of its own (`hierarchyWithinRoot`), both
	 * yield an empty bitmap, which the producers read as "the index roots".
	 *
	 * The roots come from an occurrence covering the scope - see
	 * {@link #findCoveringResolution(Map, HierarchyFilterConstraint, Scope)}. For a `hierarchyWithin` an empty bitmap
	 * therefore means that the covering occurrence selected no node in the scope, so the statistics that describe the
	 * selected node - `children`, `parents` and `siblings` - are empty. The statistics that do not depend on it -
	 * `fromRoot` and `fromNode` - use the roots only to mark the requested nodes and are computed as usual. An empty
	 * bitmap is returned as well when no occurrence covers the scope, but the producers never ask about such
	 * a constraint: it does not restrict the scope, so `getHierarchyFilterForScope` hands them NULL in its place.
	 *
	 * @param hierarchyFilterConstraint the constraint whose roots are asked for, may be NULL
	 * @param scope                     the scope the statistics are computed for
	 * @return bitmap of root hierarchy nodes
	 */
	@Nonnull
	public Bitmap getRootHierarchyNodes(
		@Nullable HierarchyFilterConstraint hierarchyFilterConstraint,
		@Nonnull Scope scope
	) {
		if (this.rootHierarchyNodesFormula == null || hierarchyFilterConstraint == null) {
			return EmptyBitmap.INSTANCE;
		}
		final Formula formula = findCoveringResolution(this.rootHierarchyNodesFormula, hierarchyFilterConstraint, scope);
		return formula == null ? EmptyBitmap.INSTANCE : formula.compute();
	}

	/**
	 * Returns whether execution state must travel to an independent body-fetch root.
	 *
	 * @return whether shared cache or verification state is allocated for this query
	 */
	public boolean hasSharedExecutionState() {
		return this.verificationState != null;
	}

	/**
	 * Returns whether this planning root passed the formula cache gate.
	 *
	 * @return whether this context's effective supervisor is a formula cache supervisor
	 */
	public boolean isFormulaCacheEnabled() {
		return this.cacheSupervisor instanceof FormulaCacheSupervisor;
	}

	/**
	 * Reports whether verification, a constraint check or its refusal currently suspends cache access.
	 *
	 * @return whether cache access is suspended for this query
	 */
	boolean isFormulaCacheSuspended() {
		return arePlanningMemosSuspended() ||
			(this.verificationState != null && this.verificationState.formulaCacheSuspended);
	}

	/**
	 * Exchanges suspension for all execution contexts in this query and its independent fetch roots.
	 *
	 * @param suspended the cache suspension flag to install in this query's shared execution state
	 * @return the preceding flag, or `false` when no shared state exists and nothing is changed
	 */
	boolean exchangeFormulaCacheSuspension(boolean suspended) {
		if (this.verificationState == null) return false;
		final boolean previous = this.verificationState.formulaCacheSuspended;
		this.verificationState.formulaCacheSuspended = suspended;
		return previous;
	}

	/**
	 * Returns the shared execution state in constant time, including for contexts captured before execution.
	 *
	 * @return the state object shared by this query's execution contexts, or `null` when none is allocated
	 */
	@Nullable
	VerificationState getVerificationState() {
		return this.verificationState;
	}

	/**
	 * Returns whether a verification execution or prefetch verification planning is active in this query.
	 *
	 * @return whether the shared state carries frozen randomness for active verification
	 */
	public boolean isVerificationExecutionActive() {
		return this.verificationState != null && this.verificationState.frozenRandom != null;
	}

	/**
	 * Returns the active verification seed without traversing context ancestry.
	 *
	 * @return the shared serialized random state without copying, or `null` when verification is inactive
	 */
	@Nullable
	byte[] getVerificationRandom() {
		return this.verificationState == null ? null : this.verificationState.frozenRandom;
	}

	/**
	 * Installs verification randomness and returns the state to restore in a finally block.
	 *
	 * @param frozenRandom serialized random state retained without copying for verification, or `null` to mark it
	 *     inactive
	 * @return the preceding array without copying, or `null` when it was inactive or no shared state exists;
	 *     nothing is installed when no shared state exists
	 */
	@Nullable
	byte[] exchangeVerificationRandom(@Nullable byte[] frozenRandom) {
		if (this.verificationState == null) return null;
		final byte[] previous = this.verificationState.frozenRandom;
		this.verificationState.frozenRandom = frozenRandom;
		return previous;
	}

	/**
	 * Execution state shared in constant time by nested contexts and independent fetch roots: the frozen random of an
	 * active verification execution and the suspension of the formula result cache during a sampled recomputation.
	 * Allocated for verification or for a root that passed the formula cache gate; the owning query executes
	 * sequentially.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	static final class VerificationState {
		/** Non-null only while a verification execution is active. */
		@Nullable byte[] frozenRandom;
		/** Shared suspension seen by existing contexts and independent fetch roots. */
		boolean formulaCacheSuspended;

		/**
		 * Captures either an explicit execution seed or the inactive query state.
		 *
		 * @param frozenRandom serialized random state retained without copying, or `null` for inactive verification
		 */
		VerificationState(@Nullable byte[] frozenRandom) {
			this.frozenRandom = frozenRandom;
		}
	}

	/**
	 * Creates new {@link QueryExecutionContext} that can be used to execute the query plan.
	 *
	 * @return new query execution context
	 */
	@Nonnull
	public QueryExecutionContext createExecutionContext() {
		return this.createExecutionContext(false, null);
	}

	/**
	 * Creates a separate index-only planning tree for explaining named entities. It retains the executed request
	 * and planning policy, with its own planning memos and no telemetry node.
	 *
	 * @return child context for diagnostic filter translation and evaluation
	 */
	@Nonnull
	@SuppressWarnings({"rawtypes", "unchecked"})
	QueryPlanningContext createEntityDiagnosticContext() {
		// The stored maps have erased the index-key relationship. Forward the same pair supplied to this context.
		return new QueryPlanningContext(
			this, this.catalog, this.entityCollection, this.evitaSession, this.evitaRequest,
			null, (Map) this.indexes, (Map) this.indexesByPk, NoCacheSupervisor.INSTANCE,
			null, false, false, null, null, false, TextMatchesOccurrenceDemand.NONE, true
		);
	}

	/**
	 * Reports whether this context is part of entity explanation planning.
	 *
	 * @return true for the diagnostic root and every context derived from it
	 */
	boolean isDiagnosticPlanning() {
		return this.diagnosticPlanning;
	}

	/**
	 * Creates new {@link QueryExecutionContext} that can be used to execute the query plan.
	 * This overload allows to pass frozen random bytes that will be used for the query execution.
	 *
	 * Freezing the randomness is what makes the debug modes able to compare two plans for equality - a query
	 * ordering entities randomly would otherwise legitimately produce a different result on every run.
	 *
	 * When this context has no session, the created execution context is given an entity proxy factory that
	 * throws: a session-less evaluation may compute over indexes, but it can never materialize client-facing
	 * proxy instances.
	 *
	 * @param prefetchExecution flag that signalizes if the prefetching was executed and filtering should occur on
	 *                          prefetched entities
	 * @param frozenRandom      frozen random bytes to be used for the query execution
	 * @return new query execution context
	 */
	@Nonnull
	public QueryExecutionContext createExecutionContext(boolean prefetchExecution, @Nullable byte[] frozenRandom) {
		return createExecutionContext(prefetchExecution, frozenRandom, false, null);
	}

	/**
	 * Creates an execution for a nested fetch, inheriting verification from the caller.
	 *
	 * @param parent the execution that requested the fetch
	 * @return the nested execution context, owned by the caller
	 */
	@Nonnull
	public QueryExecutionContext createExecutionContext(@Nonnull QueryExecutionContext parent) {
		return createExecutionContext(false, null, false, parent);
	}

	/**
	 * Creates an execution context with an explicit eager-planning marker.
	 *
	 * @param prefetchExecution whether filtering uses prefetched entities rather than indexes
	 * @param frozenRandom serialized random state retained without copying for this execution, or `null` to use
	 *     the query's shared execution state
	 * @param planningEvaluation whether formulas are evaluated eagerly during planning, bypassing the cache
	 * @param parent execution that requested a nested fetch, or null for a standalone execution
	 * @return a fresh execution context bound to this planning context
	 */
	@Nonnull
	private QueryExecutionContext createExecutionContext(
		boolean prefetchExecution, @Nullable byte[] frozenRandom, boolean planningEvaluation,
		@Nullable QueryExecutionContext parent
	) {
		final BiFunction<Class<?>, SealedEntity, Object> converter =
			this.evitaSession != null ? this.evitaSession::createEntityProxy : (type, entity) -> {
				throw new GenericEvitaInternalError("Entity proxy creation is not available without a session.");
			};
		if (parent != null && parent.isDryRun()) {
			return new QueryExecutionContext(
				this, prefetchExecution, planningEvaluation, parent.getVerificationRandom(), converter, true
			);
		}
		return new QueryExecutionContext(this, prefetchExecution, planningEvaluation, frozenRandom, converter);
	}

	/**
	 * Method retrieves already assigned masking id for the {@link EntityReference} or creates brand new. This virtual
	 * id is necessary because our filtering logic works with {@link Bitmap} objects that contains plain integers. In
	 * situation when no target entity collection is specified and filters targeting global attributes retrieves
	 * entities from various collections - their ids may overlap, and we need to keep them separated during computation.
	 * That's why we use such virtual ids during entire filtering and sorting process.
	 *
	 * When the entity type **is** known there is nothing to disambiguate, so the real primary key is returned
	 * unchanged and {@link #entityReferencePkSequence} stays at zero - which is exactly how the rest of the class
	 * recognizes that no translation back is needed. That holds only for a reference to an entity of the queried
	 * collection: the key of any other entity would be read as a key of the queried collection, so the caller must
	 * drop such a reference first, and passing one is refused.
	 *
	 * **Reachable only through {@link #translateEntityReference(EntityReferenceContract...)}**, which is what
	 * allocates the two reference indexes; calling it on a context where that never happened would hit a NULL
	 * index. Keep it package private for that reason.
	 *
	 * @param entityReference reference to be masked
	 * @return virtual primary key representing the reference within this query, or the real primary key when
	 *         the query targets a single known collection
	 */
	int getOrRegisterEntityReferenceMaskId(@Nonnull EntityReferenceContract entityReference) {
		if (this.isEntityTypeKnown()) {
			// it the entity type is passed in the query, we don't need to mask anything - all entities will share
			// same primary key sequence
			Assert.isPremiseValid(
				Objects.equals(this.entityType, entityReference.getType()),
				() -> "Entity reference `" + entityReference + "` does not belong to the queried collection `" +
					this.entityType + "`!"
			);
			this.entityReferencePkIndex.put(entityReference.getPrimaryKey(), entityReference);
			return entityReference.getPrimaryKey();
		} else {
			// otherwise we need to produce temporary id, that will mask entities from multiple collections that
			// may share same ids but represent different entities
			return this.entityReferencePkReverseIndex.computeIfAbsent(
				entityReference,
				ref -> {
					final int newEntityReferenceId = ++this.entityReferencePkSequence;
					this.entityReferencePkIndex.put(newEntityReferenceId, entityReference);
					return newEntityReferenceId;
				}
			);
		}
	}

	/*
		PRIVATE METHODS
	 */

	/**
	 * Creates a list of global entity indexes for the given non-managed entity type. Global indexes contains only
	 * primary keys of groups retrieved from {@link FacetIndex} of the given reference.
	 *
	 * A non-managed group type has no collection and therefore no real index of its own, yet the facet group
	 * filter still has to be planned against *something*. The stubs returned here know the set of existing group
	 * ids and nothing else - anything beyond that throws `EntityNotManagedException`, which is the intended way to
	 * tell the client that such a filter cannot be satisfied for a non-managed group.
	 *
	 * @param referenceName       name of the reference to retrieve groups from
	 * @param referencedGroupType type of the referenced group
	 * @return list of fake global entity indexes, one per requested scope that actually facets this reference
	 */
	@Nonnull
	private List<GlobalEntityIndex> getThrowingGlobalIndexesForNonManagedEntityTypeGroup(
		@Nonnull String referenceName,
		@Nonnull String referencedGroupType
	) {
		return getScopes().stream()
			.map(scope -> {
				final Optional<GlobalEntityIndex> refGlobalIndex = getGlobalEntityIndexIfExists(scope);
				return refGlobalIndex
					.map(index -> index.getFacetingEntities().get(referenceName))
					.map(facetIndex -> GlobalEntityIndex.createThrowingStub(
							referencedGroupType,
							new EntityIndexKey(EntityIndexType.GLOBAL, scope),
							facetIndex.getGroupsAsMap().keySet()
						)
					)
					.orElse(null);
			})
			.filter(Objects::nonNull)
			.toList();
	}

	/**
	 * Lazy initialization of {@link #facetGroupPredicates}, an identity map - see the field for why.
	 *
	 * @return the predicates of the group filters, keyed by their declarations
	 */
	@Nonnull
	private Map<FacetFilterBy, FilteringFormulaPredicate> getFacetGroupPredicates() {
		if (this.facetGroupPredicates == null) {
			this.facetGroupPredicates = new IdentityHashMap<>(4);
		}
		return this.facetGroupPredicates;
	}

	/**
	 * Identifies a schema check independently of any formula or index-based planning memo.
	 *
	 * @param targetEntityType collection whose schema the filter uses
	 * @param filterBy nested filter being checked
	 * @param checkedScopes scopes searched by this pass
	 * @param requestedScopes scopes admitting `inScope` in the nested filter
	 * @param locale resolved filter locale, NULL when absent
	 * @param checkIndexSelection whether the memoized check includes validation during index selection
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private record NestedFilterCheckKey(
		@Nonnull String targetEntityType,
		@Nonnull FilterBy filterBy,
		@Nonnull Set<Scope> checkedScopes,
		@Nonnull Set<Scope> requestedScopes,
		@Nullable Locale locale,
		boolean checkIndexSelection
	) {
	}

	/**
	 * The memoized {@link FacetGroupRelations} of the facet groups of one reference - see {@link #facetGroupRelations}.
	 * The facets without a group have a slot of their own, so that no group id stands in for them.
	 */
	private static final class FacetGroupRelationsOfReference {
		/**
		 * The relations of the facet groups, indexed by the group id.
		 */
		private final IntObjectHashMap<FacetGroupRelations> groups = new IntObjectHashMap<>(16);
		/**
		 * The relations of the facets without a group, NULL until asked about.
		 */
		@Nullable private FacetGroupRelations withoutGroup;

		/**
		 * Returns the relations of the passed group, creating an empty record on the first ask.
		 *
		 * @param groupId the identifier of the group; NULL for the facets without a group
		 * @return the memoized relations of the group
		 */
		@Nonnull
		FacetGroupRelations get(@Nullable Integer groupId) {
			if (groupId == null) {
				if (this.withoutGroup == null) {
					this.withoutGroup = new FacetGroupRelations();
				}
				return this.withoutGroup;
			}
			FacetGroupRelations relations = this.groups.get(groupId);
			if (relations == null) {
				relations = new FacetGroupRelations();
				this.groups.put(groupId, relations);
			}
			return relations;
		}

	}

	/**
	 * The relations resolved for the facets of one facet group, each memoized once it has been resolved for the first
	 * time. The relations are a function of the group, the level and the relation asked about, given the reference name
	 * and the context, and of nothing else:
	 *
	 * - the declarations and the request-wide defaults come from {@link #evitaRequest}, which a context never replaces,
	 *   and are looked up by the reference name - the reference schema contributes nothing else, since the group filter
	 *   planned from it is memoized by its declaration in {@link #facetGroupPredicates}, which belongs to the reference
	 *   of that name
	 * - the group filter is planned over all the scopes of the context and tests the group id only, so the relation of
	 *   a group never differs from one scope to another
	 * - a context derived from this one memoizes its own relations, it does not share these
	 *
	 * A resolution that fails - a group filter that cannot be evaluated - memoizes nothing, so it fails again when asked
	 * again.
	 */
	private static final class FacetGroupRelations {
		/**
		 * The number of the relation types, the width of the block of bits of one level in the bit masks.
		 */
		private static final int RELATION_TYPE_COUNT = FacetRelationType.values().length;
		/**
		 * The relation resolved by {@link #getFacetRelationType} for the facets within the group, NULL until resolved.
		 */
		@Nullable private FacetRelationType withinGroup;
		/**
		 * The relation resolved by {@link #getFacetRelationType} between the group and the other groups, NULL until
		 * resolved.
		 */
		@Nullable private FacetRelationType betweenGroups;
		/**
		 * The bits of the relations {@link #isFacetGroupRelationType} has decided about, see {@link #getRelationBit}.
		 */
		private int resolvedApplications;
		/**
		 * The bits of the relations {@link #isFacetGroupRelationType} has decided to apply, see {@link #getRelationBit}.
		 */
		private int applyingRelations;

		/**
		 * Returns the bit standing for the passed relation at the passed level in {@link #resolvedApplications} and
		 * {@link #applyingRelations}.
		 *
		 * @param relationType the relation type
		 * @param level        the level of the facet group relation
		 * @return the bit
		 */
		static int getRelationBit(@Nonnull FacetRelationType relationType, @Nonnull FacetGroupRelationLevel level) {
			return 1 << (level.ordinal() * RELATION_TYPE_COUNT + relationType.ordinal());
		}

		/**
		 * Returns the memoized relation of the facets of the group at the passed level.
		 *
		 * @param level the level of the facet group relation
		 * @return the relation, or null when not resolved yet
		 */
		@Nullable
		FacetRelationType getRelationType(@Nonnull FacetGroupRelationLevel level) {
			return level == FacetGroupRelationLevel.WITH_DIFFERENT_FACETS_IN_GROUP ?
				this.withinGroup : this.betweenGroups;
		}

		/**
		 * Memoizes the relation of the facets of the group at the passed level.
		 *
		 * @param level        the level of the facet group relation
		 * @param relationType the resolved relation
		 */
		void setRelationType(@Nonnull FacetGroupRelationLevel level, @Nonnull FacetRelationType relationType) {
			if (level == FacetGroupRelationLevel.WITH_DIFFERENT_FACETS_IN_GROUP) {
				this.withinGroup = relationType;
			} else {
				this.betweenGroups = relationType;
			}
		}

		/**
		 * Returns true if it has been decided whether the relation of the passed bit applies to the group.
		 *
		 * @param relationBit the bit of the relation, see {@link #getRelationBit}
		 * @return true if the decision is memoized
		 */
		boolean isApplicationResolved(int relationBit) {
			return (this.resolvedApplications & relationBit) != 0;
		}

		/**
		 * Returns the memoized decision whether the relation of the passed bit applies to the group.
		 *
		 * @param relationBit the bit of the relation, see {@link #getRelationBit}
		 * @return true if the relation applies
		 */
		boolean isApplying(int relationBit) {
			return (this.applyingRelations & relationBit) != 0;
		}

		/**
		 * Memoizes the decision whether the relation of the passed bit applies to the group.
		 *
		 * @param relationBit the bit of the relation, see {@link #getRelationBit}
		 * @param applying    true if the relation applies
		 */
		void setApplication(int relationBit, boolean applying) {
			this.resolvedApplications |= relationBit;
			if (applying) {
				this.applyingRelations |= relationBit;
			}
		}

	}

	/**
	 * Stands in for a memoized NULL in {@link #constraintScopeCache}, so that "decided, and the answer is no plan"
	 * is distinguishable from "not decided yet" without a second map lookup.
	 */
	private static final Object NULL_DECISION = new Object();

	/**
	 * Identifies the source collection and hierarchy occurrence of a resolved node formula. The source collection
	 * matters when a nested hierarchy predicate translates a filter using this context with a foreign schema.
	 *
	 * @param entityType the source collection whose hierarchy or reference the occurrence addresses
	 * @param occurrence the constraint identity and its resolved scope
	 */
	private record ResolvedHierarchyNodesKey(
		@Nonnull String entityType,
		@Nonnull ConstraintScopeCacheKey occurrence
	) {
	}

	/**
	 * Key of {@link #constraintScopeCache} and {@link #resolvedHierarchyNodes}. The constraint is compared by
	 * identity, not by value, and the scope set
	 * is part of the key because the same constraint is planned under different scope sets when index selection
	 * explores alternatives.
	 *
	 * @param constraint the constraint the memoized decision belongs to
	 * @param scopes     processing scopes the decision was taken under
	 */
	private record ConstraintScopeCacheKey(
		@Nonnull Constraint<?> constraint,
		@Nonnull Set<Scope> scopes
	) {

		@Override
		public boolean equals(Object o) {
			if (this == o) return true;
			if (o == null || getClass() != o.getClass()) return false;
			final ConstraintScopeCacheKey that = (ConstraintScopeCacheKey) o;
			return this.constraint == that.constraint && this.scopes.equals(that.scopes);
		}

		@Override
		public int hashCode() {
			return 31 * System.identityHashCode(this.constraint) + this.scopes.hashCode();
		}

	}

	/**
	 * The internal caching key, including the caller's locale context.
	 *
	 * @param indexKeys  array of {@link EntityIndex#getId()} that were used for result calculation
	 * @param constraint the constraint that has been evaluated on those indexes
	 * @param locale the resolved locale the formula was evaluated in
	 */
	private record InternalCacheKey(
		@Nonnull long[] indexKeys,
		@Nonnull Constraint<?> constraint,
		@Nullable Locale locale
	) {

		/** Compares the evaluated indexes, filter and resolved locale context. */
		@Override
		public boolean equals(@Nullable Object o) {
			if (this == o) return true;
			if (o == null || getClass() != o.getClass()) return false;
			final InternalCacheKey that = (InternalCacheKey) o;
			return Arrays.equals(this.indexKeys, that.indexKeys) && Objects.equals(this.constraint, that.constraint) &&
				Objects.equals(this.locale, that.locale);
		}

		/** Hashes every discriminator of the evaluated formula. */
		@Override
		public int hashCode() {
			int result = 31 * this.constraint.hashCode() + Objects.hashCode(this.locale);
			result = 31 * result + Arrays.hashCode(this.indexKeys);
			return result;
		}

		/** Describes the indexes, filter and locale for cache diagnostics. */
		@Nonnull
		@Override
		public String toString() {
			return "InternalCacheKey{" +
				"indexKeys=" + Arrays.toString(this.indexKeys) +
				", constraint=" + this.constraint +
				", locale=" + this.locale +
				'}';
		}
	}

	/**
	 * Key of the hierarchy resolutions recorded per occurrence: a hierarchy filter constraint together with the
	 * processing scopes the occurrence was translated in.
	 *
	 * @param constraint the hierarchy filter constraint, compared by equality like the constraint-only key
	 * @param scopes     the processing scopes the constraint was translated in
	 */
	private record ScopedHierarchyFilter(
		@Nonnull HierarchyFilterConstraint constraint,
		@Nonnull Set<Scope> scopes
	) {
	}

}
