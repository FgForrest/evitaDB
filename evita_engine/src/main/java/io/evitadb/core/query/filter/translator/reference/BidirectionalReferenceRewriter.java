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

package io.evitadb.core.query.filter.translator.reference;

import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.AttributeConstraint;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.filter.And;
import io.evitadb.api.query.filter.AttributeIn;
import io.evitadb.api.query.filter.EntityHaving;
import io.evitadb.api.query.filter.EntityPrimaryKeyInSet;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.Not;
import io.evitadb.api.query.filter.Or;
import io.evitadb.api.query.filter.ReferenceHaving;
import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.api.query.order.ReferenceOrderingSpecification;
import io.evitadb.api.query.order.ReferenceProperty;
import io.evitadb.api.query.order.TraverseByEntityProperty;
import io.evitadb.api.query.require.ReferenceContent;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.core.query.AttributeSchemaAccessor;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.deferred.DeferredFormula;
import io.evitadb.core.query.algebra.deferred.FormulaWrapper;
import io.evitadb.core.query.algebra.reference.ReferencedOwnerExistenceFormula;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceBinder;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FilterByVisitor.ProcessingScope;
import io.evitadb.core.query.filter.VirtualPartitionRows;
import io.evitadb.core.query.filter.translator.reference.HavingTranslatorHelper.GlobalIndexAndFormula;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.VirtualReferencePartition;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.roaringbitmap.RoaringBitmapWriter;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static io.evitadb.core.query.sort.reference.ReferenceOrderingHelper.resolveOrderingSpecification;
import static java.util.Optional.empty;
import static java.util.Optional.of;

/**
 * Re-expresses a `referenceHaving` against the **other end of a bidirectional (reflected) reference pair**.
 *
 * The owner-side evaluation materialises one {@link ReducedEntityIndex} per *referenced entity* that survives the
 * filter, so a constraint reaching a large collection fans out over that whole collection. The counterpart reference
 * partitions the very same rows the other way round - one reduced index per *owner* - so the identical question can be
 * answered by visiting one index per candidate owner instead. On the large e-commerce catalogue this replaces 44 390
 * index visits with 588.
 *
 * The rewrite is deliberately conservative: it recognises a narrow constraint shape and falls through to the standard
 * path (returning an empty {@link Optional}) for everything else. It is a planning-time decision only - the formula it
 * produces answers exactly the same question, and nothing downstream needs to know which end produced it.
 *
 * ## Equivalence for the supported shape
 *
 * For children consisting of at most one `entityHaving` plus pure reference-attribute constraints, the owner-side
 * result is `AND(branch1, branch2)` where `branch1 = { o : exists r in P, attrs(o, r) }` (the attribute constraints
 * OR-ed across the selected reduced indexes) and `branch2 = { o : exists r in P }` (the owner translation of the
 * nested query). `attrs(o, r)` implies `r` carries a matching row, so `branch1` is a subset of `branch2` and the
 * conjunction collapses to `branch1` - which is precisely what this rewrite computes from the other side.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class BidirectionalReferenceRewriter {
	/**
	 * How many times fewer indexes the counterpart end must visit before the rewrite is taken. The owner-side count is
	 * an upper bound (the nested query narrows it further), so a plain majority is not enough to be sure of a gain.
	 */
	private static final int MINIMAL_GAIN = 4;
	/**
	 * Absolute ceiling on the number of per-owner formulas built at planning time, regardless of the ratio.
	 */
	private static final int MAX_CANDIDATE_OWNERS = 10_000;
	/**
	 * Orders counterpart partitions read virtually by their scope and then by their primary key, so the rows of one
	 * referenced-type entity index form one ascending run.
	 */
	private static final Comparator<VirtualReferencePartition> BY_SCOPE_AND_PRIMARY_KEY = Comparator
		.comparing((VirtualReferencePartition it) -> it.getIndexKey().scope())
		.thenComparingInt(VirtualReferencePartition::primaryKey);

	private BidirectionalReferenceRewriter() {
		throw new UnsupportedOperationException("This class cannot be instantiated!");
	}

	/**
	 * Identifies the counterpart of the passed reference on the referenced entity's schema. Works in both directions of
	 * the pair: when the owner reference is the reflected one the counterpart is named outright, otherwise the
	 * referenced schema is scanned for a reflected reference pointing back at us.
	 *
	 * @param queryContext      context used to reach the referenced entity's schema
	 * @param ownerEntitySchema schema of the entity the query targets
	 * @param ownerReference    reference the `referenceHaving` filters on
	 * @return the counterpart reference schema, or empty when the reference is not bidirectional
	 */
	@Nonnull
	static Optional<ReferenceSchemaContract> findCounterpart(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EntitySchemaContract ownerEntitySchema,
		@Nonnull ReferenceSchemaContract ownerReference
	) {
		if (!ownerReference.isReferencedEntityTypeManaged()) {
			return empty();
		}
		final EntitySchemaContract targetEntitySchema;
		try {
			targetEntitySchema = queryContext.getSchema(ownerReference.getReferencedEntityType());
		} catch (RuntimeException ex) {
			// the referenced collection may not exist at all - there is simply nothing to rewrite to
			return empty();
		}
		if (ownerReference instanceof ReflectedReferenceSchemaContract reflectedOwnerReference) {
			// the reflected end names its original outright
			return reflectedOwnerReference.isReflectedReferenceAvailable() ?
				targetEntitySchema.getReference(reflectedOwnerReference.getReflectedReferenceName()) : empty();
		}
		// the original end has to be found by scanning the other side for a reflection pointing back at us
		for (final ReferenceSchemaContract candidate : targetEntitySchema.getReferences().values()) {
			if (candidate instanceof ReflectedReferenceSchemaContract reflectedCandidate &&
				reflectedCandidate.isReflectedReferenceAvailable() &&
				reflectedCandidate.getReflectedReferenceName().equals(ownerReference.getName()) &&
				reflectedCandidate.getReferencedEntityType().equals(ownerEntitySchema.getName())
			) {
				return of(candidate);
			}
		}
		return empty();
	}

	/**
	 * Attempts to answer the passed `referenceHaving` from the counterpart end of the reference pair.
	 *
	 * A visitor that only checks the filter is declined before any counterpart index is read, so the check takes the
	 * ordinary owner-side translation over empty indexes, which checks the whole body - nested references included -
	 * without collecting candidates from data. When the rewrite applies but no candidate owner lives in the scopes
	 * being processed, its `entityHaving` child is still checked against the target schema and the schema capabilities
	 * it requests are handed to the enclosing query, so a refused constraint does not pass for lack of owners.
	 *
	 * @param referenceHaving   the constraint to answer
	 * @param filterByVisitor   the visitor translating the constraint
	 * @param ownerEntitySchema schema of the entity the query targets
	 * @param ownerReference    reference the `referenceHaving` filters on
	 * @param processingScope   the processing scope of the constraint
	 * @return formula producing owner entity primary keys, or empty when the visitor only checks the filter or any
	 *         precondition fails and the standard owner-side evaluation must be used instead
	 */
	@Nonnull
	static Optional<Formula> tryRewrite(
		@Nonnull ReferenceHaving referenceHaving,
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EntitySchemaContract ownerEntitySchema,
		@Nonnull ReferenceSchemaContract ownerReference,
		@Nonnull ProcessingScope<?> processingScope
	) {
		if (filterByVisitor.isConstraintCheckOnly()) {
			return empty();
		}
		final RewritePlan plan = preparePlan(
			filterByVisitor.getQueryContext(), ownerEntitySchema, ownerReference, referenceHaving,
			processingScope.getScopes()
		);
		if (plan == null) {
			return empty();
		}
		checkAttributeConstraintsOnOwnerSide(
			filterByVisitor, ownerEntitySchema, ownerReference, processingScope, plan.split().attributeConstraints()
		);
		if (plan.candidateOwners().length == 0) {
			checkEntityHavingWithoutCandidateOwners(filterByVisitor, processingScope, plan, ownerReference);
			return of(EmptyFormula.INSTANCE);
		}

		final Set<Scope> scopes = processingScope.getScopes();
		final Formula referencedEntityFormula = createReferencedEntityFormula(
			filterByVisitor, filterByVisitor.getQueryContext(), plan.targetEntityType(),
			plan.split().origin(), plan.split().entityHavingChild(), scopes, plan.counterpartScopes(),
			ownerEntitySchema, ownerReference
		);
		if (referencedEntityFormula == EmptyFormula.INSTANCE) {
			return of(EmptyFormula.INSTANCE);
		}
		final Formula[] perOwnerFormulas = createPerOwnerFormulas(
			filterByVisitor, filterByVisitor.getQueryContext(), plan.targetEntitySchema(), plan.counterpart(),
			processingScope, plan.split().attributeConstraints(), plan.split().negatedAttribute(),
			plan.candidateOwners(), plan.counterpartScopes()
		);
		return of(
			new ReferencedOwnerExistenceFormula(
				plan.candidateOwners(),
				perOwnerFormulas,
				referencedEntityFormula)
		);
	}

	/**
	 * Checks the `entityHaving` child of a rewrite that found no candidate owner against the target schema. Without
	 * an owner no referenced-entity formula is planned, so the child would otherwise never meet the target schema and
	 * a constraint the schema refuses would pass silently. The check runs over empty indexes in the scopes being
	 * processed, or in those a nested `scope(...)` names, throws its formula away and hands the schema capabilities it
	 * requests to the query context of the enclosing filter.
	 *
	 * @param filterByVisitor the visitor translating the constraint
	 * @param processingScope the processing scope of the constraint
	 * @param plan            the rewrite plan that found no candidate owner
	 * @param ownerReference  reference the `referenceHaving` filters on
	 */
	private static void checkEntityHavingWithoutCandidateOwners(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull ProcessingScope<?> processingScope,
		@Nonnull RewritePlan plan,
		@Nonnull ReferenceSchemaContract ownerReference
	) {
		final FilterConstraint entityHavingChild = plan.split().entityHavingChild();
		if (entityHavingChild != null) {
			final FilterByVisitor checkVisitor = FilterByVisitor.createConstraintCheckVisitor(
				filterByVisitor.getQueryContext()
			);
			checkVisitor.getProcessingScope().doWithScope(
				processingScope.getScopes(),
				() -> HavingTranslatorHelper.planNestedQuery(
					plan.targetEntityType(), entityHavingChild, checkVisitor,
					() -> "check nested filter of reference `" + ownerReference.getName() + "`"
				)
			);
		}
	}

	/**
	 * Translates the reference-attribute constraints the rewrite takes over on the **owner** side, over no index, only
	 * for the schema capabilities they request there - and throws the formula away.
	 *
	 * The query names the attributes of the owner's reference, and the owner-side evaluation records them (and the
	 * reference's `indexed()` they depend on) with the query. The rewrite evaluates them against the counterpart's
	 * indexes instead, by an accessor that resolves them on the counterpart, and it is taken only when the counterpart
	 * holds enough data to be worth it - so without this translation the query would count the attributes where the
	 * owner side answers it, which includes every query over no data, and not where the rewrite does. Translating the
	 * constraints exactly as the owner side does, over no index, records exactly what it records; the inherited
	 * attributes the rewrite requires ({@link #attributesMirrored}) carry the same flags on both ends, so the
	 * translation refuses nothing the rewrite accepts.
	 *
	 * @param filterByVisitor      the visitor translating the constraint
	 * @param ownerEntitySchema    schema of the entity the query targets
	 * @param ownerReference       reference the `referenceHaving` filters on
	 * @param processingScope      the processing scope of the constraint
	 * @param attributeConstraints the reference-attribute constraints the rewrite evaluates, empty when there are none
	 */
	private static void checkAttributeConstraintsOnOwnerSide(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EntitySchemaContract ownerEntitySchema,
		@Nonnull ReferenceSchemaContract ownerReference,
		@Nonnull ProcessingScope<?> processingScope,
		@Nonnull List<FilterConstraint> attributeConstraints
	) {
		if (attributeConstraints.isEmpty()) {
			return;
		}
		final String referenceName = ownerReference.getName();
		filterByVisitor.executeInContextAndIsolatedFormulaStack(
			ReducedEntityIndex.class,
			Collections::emptyList,
			ReferenceContent.ALL_REFERENCES,
			ownerEntitySchema,
			ownerReference,
			processingScope.withReferenceSchemaAccessor(referenceName),
			(entityContract, attributeName, locale) -> entityContract.getReferences(referenceName)
				.stream()
				.map(it -> it.getAttributeValue(attributeName, locale)),
			() -> {
				for (final FilterConstraint attributeConstraint : attributeConstraints) {
					attributeConstraint.accept(filterByVisitor);
				}
				return filterByVisitor.getCollectedFormulasOnCurrentLevel();
			}
		);
	}

	/**
	 * Decides - using nothing but schemas and O(1) bitmap cardinalities - whether the constraint will be answered from
	 * the counterpart end. Index selection asks this *before* it discovers the owner-side reduced index set, because
	 * merely discovering that set is the cost this rewrite exists to avoid.
	 *
	 * @return TRUE when {@link #tryRewrite} is going to take over this constraint
	 */
	public static boolean isApplicable(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EntitySchemaContract ownerEntitySchema,
		@Nonnull ReferenceSchemaContract ownerReference,
		@Nonnull ReferenceHaving referenceHaving,
		@Nonnull Set<Scope> scopes
	) {
		return preparePlan(queryContext, ownerEntitySchema, ownerReference, referenceHaving, scopes) != null;
	}

	/**
	 * Resolves everything the rewrite needs that can be decided without building a single formula - the constraint
	 * split, the counterpart schema and the candidate owner keys - or NULL when any precondition fails.
	 *
	 * The plan is derived at most once per constraint and scope set. Both entry points need it - index selection
	 * asks {@link #isApplicable} so it can skip discovering the owner-side index set, and {@link #tryRewrite} then
	 * needs the plan itself - and they cannot disagree, because the derivation reads nothing but schemas and index
	 * cardinalities off a committed snapshot. Without the memoization the counterpart type index is fetched,
	 * unioned, intersected and materialised into an `int[]` of up to {@link #MAX_CANDIDATE_OWNERS} entries twice for
	 * every constraint the rewrite takes over.
	 */
	@Nullable
	private static RewritePlan preparePlan(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EntitySchemaContract ownerEntitySchema,
		@Nonnull ReferenceSchemaContract ownerReference,
		@Nonnull ReferenceHaving referenceHaving,
		@Nonnull Set<Scope> scopes
	) {
		return queryContext.computeOncePerConstraint(
			referenceHaving, scopes,
			() -> preparePlanInternal(queryContext, ownerEntitySchema, ownerReference, referenceHaving, scopes)
		);
	}

	/**
	 * Derives the plan. Called at most once per constraint and scope set - see {@link #preparePlan}.
	 *
	 * The result is shared between the applicability check and the rewrite, so nothing downstream may mutate it;
	 * {@link RewritePlan#candidateOwners()} in particular is read-only for every consumer.
	 */
	@Nullable
	private static RewritePlan preparePlanInternal(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EntitySchemaContract ownerEntitySchema,
		@Nonnull ReferenceSchemaContract ownerReference,
		@Nonnull ReferenceHaving referenceHaving,
		@Nonnull Set<Scope> scopes
	) {
		if (scopes.isEmpty()) {
			return null;
		}
		final SplitChildren split = splitChildren(referenceHaving);
		if (split == null) {
			return null;
		}
		// Traverse partitions depend only on the resolved hierarchy bound, which this reference-having rewrite
		// does not change. Only implicit pick-first chains still read the candidate set removed by the rewrite,
		// so the rewrite is skipped for non-traverse orderings of the same reference.
		if (orderedByTheSameReference(queryContext, ownerReference)) {
			return null;
		}

		final Optional<ReferenceSchemaContract> counterpartRef = findCounterpart(
			queryContext, ownerEntitySchema, ownerReference
		);
		if (counterpartRef.isEmpty()) {
			return null;
		}
		final ReferenceSchemaContract counterpart = counterpartRef.get();
		final String targetEntityType = ownerReference.getReferencedEntityType();
		final EntitySchemaContract targetEntitySchema = queryContext.getSchema(targetEntityType);
		// the owner side has to be usable too - partly for scope symmetry (a reflected row is dropped when either
		// side is not indexed in the target scope), partly so that a query asking for a scope the owner reference is
		// not indexed in still fails with the exception naming the *owner* reference
		// A relation may span two scopes - an archived owner referencing a live target, or the reverse - and the
		// counterpart records its half in the *target's* scope, not the owner's. Reading the counterpart only in the
		// owner's requested scopes therefore misses every cross-scope row. `ContainerizedLocalMutationExecutor`
		// maintains such a relation only when both reference schemas are indexed in every scope it spans, so the
		// scopes a counterpart row can possibly live in are exactly those where both ends are indexed.
		final Set<Scope> counterpartScopes = counterpartScopes(ownerReference, counterpart, scopes);
		// the counterpart is read in every scope its rows can live in, not only in the requested ones - so it must
		// maintain its reduced entity indexes in all of them. A widened scope indexed without REFERENCED_ENTITY (the
		// shape a catalog stored before `ReferenceSchema#validate` refused it can still carry) holds rows there with no
		// index announcing them, and reading around it would drop every owner reachable only through that scope. The
		// owner-side path holds all of an owner's rows in the owner's own scope and answers it exactly.
		if (!referenceUsableInScopes(ownerReference, scopes) || !referenceUsableInScopes(counterpart, counterpartScopes)) {
			return null;
		}
		if (!attributesMirrored(ownerReference, counterpart, split.attributeNames(), scopes)) {
			return null;
		}

		final CandidateOwners candidates = collectCandidateOwners(
			queryContext, ownerEntitySchema, targetEntityType, counterpart, counterpartScopes, scopes
		);
		if (candidates == null) {
			return null;
		}
		// Reference-attribute constraints are translated by the filter visitor, and the visitor narrows the indexes it
		// sees to `processingScope.getScopes()` (`FilterByVisitor#getEntityIndexStream`). A per-owner reduced index
		// living outside those scopes - which is exactly what `counterpartScopes` exists to reach - is therefore
		// filtered out before the attribute is evaluated, and the owner is dropped. The index-contents path has no such
		// filter, so a bare `referenceHaving` and a plain `entityHaving` are unaffected; only the attribute branch is.
		// Widening the visitor's scope set would change how every nested constraint resolves, so the rewrite instead
		// declines and lets the owner-side path answer it - but only when an out-of-scope index actually announced an
		// owner, because otherwise there is nothing for the filter to lose.
		if (!split.attributeConstraints().isEmpty() && candidates.crossScope()) {
			return null;
		}
		// the rewrite is a trade, not a free win. The candidate set is now known exactly, so the gate is applied to
		// the real union cardinality rather than to a per-scope sum - summing double-counts an owner announced in two
		// scopes and can decline a plan that is provably cheaper.
		if (!worthRewriting(
			queryContext, ownerEntitySchema, ownerReference,
			candidates.announced(), candidates.counterpartIndexes(), scopes
		)) {
			return null;
		}
		return new RewritePlan(
			counterpart, targetEntityType, targetEntitySchema, split, candidates.owners(), counterpartScopes
		);
	}

	/**
	 * Everything resolved before a single formula is built.
	 *
	 * @param counterpart        the reference on the other end of the pair
	 * @param targetEntityType   entity type the owner reference points at
	 * @param targetEntitySchema schema of that entity type
	 * @param split              the constraint children separated into nested query and reference attributes
	 * @param candidateOwners    ascending owner primary keys worth testing
	 * @param counterpartScopes  scopes a counterpart row can live in - a superset of the requested scopes whenever the
	 *                           pair is indexed in more than one, because a relation may span two of them
	 */
	private record RewritePlan(
		@Nonnull ReferenceSchemaContract counterpart,
		@Nonnull String targetEntityType,
		@Nonnull EntitySchemaContract targetEntitySchema,
		@Nonnull SplitChildren split,
		@Nonnull int[] candidateOwners,
		@Nonnull Set<Scope> counterpartScopes
	) {
	}

	/**
	 * Candidate owners, with the cardinality of the set the counterpart announced before it was narrowed to owners
	 * that actually exist in the requested scopes.
	 *
	 * @param announced         how many distinct owners the counterpart's type-level indexes named across all of its
	 *                          scopes
	 * @param counterpartIndexes how many reduced indexes those scopes hold in total - the number the rewrite actually
	 *                          visits. Without duplicates it equals {@link #announced}, because a pair maps to exactly
	 *                          one reduced index; with duplicates one owner maps to one index per representative-value
	 *                          partition, and the two diverge.
	 * @param owners            those of them that exist in the requested scopes, ascending
	 * @param crossScope        TRUE when an index outside the requested scopes announced at least one owner - i.e. when
	 *                          the relation really does span scopes and the extra scan was not merely defensive
	 */
	private record CandidateOwners(
		int announced,
		int counterpartIndexes,
		@Nonnull int[] owners,
		boolean crossScope
	) {
	}

	/**
	 * Resolves the scopes a counterpart row can live in: the requested scopes, plus every scope where **both** ends of
	 * the pair are indexed.
	 *
	 * The extra scopes are not an optimisation but a correctness requirement. The counterpart records its half of a
	 * relation in the scope of the entity that owns the row, so a cross-scope relation is announced by the counterpart
	 * in the *other* scope entirely. Restricting the scan to the owner's requested scopes silently drops every such
	 * owner - and `isRelationMaintained` keeps a cross-scope relation only when both ends are indexed in every scope it
	 * spans, which is precisely the set computed here.
	 *
	 * **The test is `isIndexedInScope` alone, deliberately**, and not the stricter
	 * {@link #referenceUsableInScopes} - this set must mirror `isRelationMaintained`, which is the rule that decides
	 * whether the rows exist at all, and that rule looks at nothing else. A widened scope in which the counterpart is
	 * indexed without {@link ReferenceIndexedComponents#REFERENCED_ENTITY} therefore stays in the set: its rows exist
	 * with no reduced entity index to find them by, and the caller declines the rewrite on it rather than read around
	 * it. Pinned by `BidirectionalReferenceRewriterTest.WidenedScopeWithoutCounterpartIndex`.
	 */
	@Nonnull
	private static Set<Scope> counterpartScopes(
		@Nonnull ReferenceSchemaContract ownerReference,
		@Nonnull ReferenceSchemaContract counterpart,
		@Nonnull Set<Scope> requestedScopes
	) {
		final EnumSet<Scope> result = EnumSet.noneOf(Scope.class);
		result.addAll(requestedScopes);
		for (final Scope scope : Scope.values()) {
			if (ownerReference.isIndexedInScope(scope) && counterpart.isIndexedInScope(scope)) {
				result.add(scope);
			}
		}
		return result;
	}

	/**
	 * Splits the children of the `referenceHaving` into the nested-query part and the reference-attribute part,
	 * rejecting anything the rewrite cannot faithfully reproduce.
	 *
	 * @return the split, or NULL when the shape is not supported
	 */
	@Nullable
	private static SplitChildren splitChildren(@Nonnull ReferenceHaving referenceHaving) {
		// the parser hands the children over wrapped in a single `and` container - the split has to see through it,
		// and flattening a conjunction is semantics preserving at any depth
		final List<FilterConstraint> children = new ArrayList<>(referenceHaving.getChildren().length);
		flattenConjunction(referenceHaving.getChildren(), children);
		FilterConstraint entityHavingChild = null;
		EntityHaving origin = null;
		final List<FilterConstraint> attributeConstraints = new ArrayList<>(children.size());
		final List<String> attributeNames = new ArrayList<>(children.size());
		boolean negatedAttribute = false;
		for (final FilterConstraint child : children) {
			if (child instanceof EntityHaving entityHaving) {
				// more than one `entityHaving` would have to be conjuncted - not supported
				if (entityHavingChild != null) {
					return null;
				}
				final FilterConstraint[] entityHavingChildren = entityHaving.getChildren();
				if (entityHavingChildren.length == 0) {
					return null;
				}
				origin = entityHaving;
				// the container's children are conjunctive - the nested query has to see them as one constraint
				entityHavingChild = entityHavingChildren.length == 1 ?
					entityHavingChildren[0] : new And(entityHavingChildren);
			} else if (collectAttributeNames(child, attributeNames)) {
				attributeConstraints.add(child);
			} else if (child instanceof Not not) {
				// A negated reference attribute is reproducible because the counterpart's reduced index for one owner
				// holds exactly that owner's rows: `∃r ¬A(r)` is `rowsOf(o) \ matching(A) ≠ ∅`, a complement taken
				// inside a set the rewrite already materialises. The POSITIVE form is collected here and
				// `createPerOwnerFormulas` complements the result - nothing about the translation changes.
				//
				// Only one negation, only at the top of the body, and only over a shape `collectAttributeNames`
				// already accepts. `not(not(...))`, `not(and(...))` and `not(entityHaving(...))` all fall through:
				// the first two are shapes the positive path does not accept either, and the third negates the
				// *nested query* rather than a row predicate, which is a different complement against a different
				// superset - see the ADR.
				final FilterConstraint[] notChildren = not.getChildren();
				if (negatedAttribute || notChildren.length != 1 ||
					!collectAttributeNames(notChildren[0], attributeNames)) {
					return null;
				}
				negatedAttribute = true;
				attributeConstraints.add(notChildren[0]);
			} else {
				// groupHaving, entityPrimaryKeyInSet, facet constraints, inScope containers, ... - fall through
				return null;
			}
		}
		// two attribute siblings are an implicit conjunction, and a conjunction is not reproducible - see above.
		// This also rules out a negation standing next to a positive attribute sibling, because the negation's inner
		// constraint was collected into the very same list.
		if (attributeConstraints.size() > 1) {
			return null;
		}
		return new SplitChildren(origin, entityHavingChild, attributeConstraints, attributeNames, negatedAttribute);
	}

	/**
	 * Tells whether a non-traverse ordering of the reference still requires the owner-side candidate set.
	 * Traverse orderings, including the default for hierarchical targets, use the resolved hierarchy bound and
	 * remain unchanged when the rewrite removes reference-having candidates. The guard is retained for other
	 * reference orderings because implicit pick-first chains still consume those candidates at planning time.
	 *
	 * @param queryContext the context supplying the order and target schema
	 * @param reference the reference the rewrite would answer from its counterpart
	 * @return `true` when the rewrite must be skipped to preserve the owner-side candidates
	 */
	private static boolean orderedByTheSameReference(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull ReferenceSchemaContract reference
	) {
		final OrderConstraint orderBy = queryContext.getOrderBy();
		if (orderBy == null) {
			return false;
		}
		final List<ReferenceProperty> referenceProperties = QueryUtils.findConstraints(
			orderBy, ReferenceProperty.class
		);
		for (final ReferenceProperty referenceProperty : referenceProperties) {
			if (reference.getName().equals(referenceProperty.getReferenceName())) {
				final ReferenceOrderingSpecification specification = resolveOrderingSpecification(
					referenceProperty, reference, queryContext
				);
				if (!(specification instanceof TraverseByEntityProperty)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Copies the passed constraints into the target list, replacing every `and` container with its own children. Only
	 * conjunctive containers are unwrapped, so the meaning of the constraint set is untouched.
	 */
	private static void flattenConjunction(
		@Nonnull FilterConstraint[] children,
		@Nonnull List<FilterConstraint> target
	) {
		for (final FilterConstraint child : children) {
			if (child instanceof And conjunction) {
				flattenConjunction(conjunction.getChildren(), target);
			} else {
				target.add(child);
			}
		}
	}

	/**
	 * Walks the constraint and collects the attribute names it touches, provided the whole subtree is a shape whose
	 * meaning is identical on both ends of the reference.
	 *
	 * Only a single attribute leaf or a pure disjunction of leaves qualifies, and deliberately so:
	 *
	 * Both exclusions are conservative rather than proven necessary. The reasons originally recorded here were
	 * **measured to be wrong** (2026-09-14) and are corrected below; whether either shape could now be reproduced
	 * faithfully is an open question deliberately left alone - see the ADR.
	 *
	 * - **`and` is excluded.** The original note claimed the owner-side path accepts an owner whose row to one
	 *   referenced entity satisfies `A` while a *different* row satisfies `B`. Measured: it does **not**. Two attribute
	 *   siblings must be satisfied by a *single* reference row - a query naming two values of the same reference
	 *   attribute returns the empty set, where the cross-row reading predicts a populated one
	 *   (`BidirectionalReferenceRewriteFunctionalTest#shouldMatchTwoAttributeSiblingsWithinOneRowRatherThanAcrossRows`).
	 * - **`not` is excluded.** The original note claimed `NotTranslator`'s `FutureNotFormula`, resolved against the
	 *   *owner* superset at the enclosing `filterBy`, reads as "no discovered row satisfies A". Measured: it does not
	 *   read as anything - **a nested `not` does not constrain the owner set at all.** Two queries settle it
	 *   (`BidirectionalReferenceRewriteFunctionalTest#shouldNotRewriteWhenNotIsNestedInsideReferenceHaving`): the
	 *   second negates a value every row of two owners carries, so under *either* the "no row" or the "some row"
	 *   reading those owners are excluded - and they come back present. An owner all of whose rows satisfy the negated
	 *   constraint cannot survive a filter that applied it.
	 *   Note this correction was itself corrected: a first measurement suggested the quantifier was merely inverted
	 *   ("some row does not satisfy A"), which the single available query could not distinguish from "not applied".
	 *   Treat the excluded-shape reasoning here as measured only where a named test is cited.
	 *
	 * @param constraint the reference-body subtree considered for rewriting
	 * @param attributeNames destination for names of predicates reproducible on the counterpart
	 * @return TRUE when the subtree is a reference-attribute constraint the rewrite reproduces exactly
	 */
	private static boolean collectAttributeNames(
		@Nonnull FilterConstraint constraint,
		@Nonnull List<String> attributeNames
	) {
		if (constraint instanceof TextMatches || constraint instanceof AttributeIn) {
			// Direct body text belongs to this reference's dictionary and score place, not the counterpart's.
			// Place selectors are consumed by that search; stray selectors must reach their placement guard.
			// Nested entityHaving is handled separately and keeps its existing fulltext translation.
			return false;
		}

		if (constraint instanceof AttributeConstraint<?> attributeConstraint) {
			Collections.addAll(attributeNames, attributeConstraint.getAttributeNames());
			return true;
		}
		if (constraint instanceof Or or) {
			final FilterConstraint[] children = or.getChildren();
			if (children.length == 0) {
				return false;
			}
			for (final FilterConstraint child : children) {
				if (!collectAttributeNames(child, attributeNames)) {
					return false;
				}
			}
			return true;
		}
		return false;
	}

	/**
	 * Verifies the reference is indexed in every passed scope **and** maintains the per-referenced-entity index
	 * family this rewrite walks there - the requested scopes for the owner end, every scope its rows can live in for
	 * the counterpart.
	 *
	 * The second condition is {@link ReferenceIndexedComponents#REFERENCED_ENTITY}, which is an axis orthogonal to
	 * {@code ReferenceIndexType}: a reference declared merely `indexedForFiltering` carries it just as one declared
	 * `indexedForFilteringAndPartitioning` does, and the reduced indexes exist at both levels. Do **not** tighten this
	 * to require partitioning - the production case this rewrite exists for runs on a `FOR_FILTERING`-only reference,
	 * and `BidirectionalReferenceRewriteFunctionalTest#shouldRewriteCorrectlyWhenBothEndsAreFilteringOnly` pins that.
	 */
	private static boolean referenceUsableInScopes(
		@Nonnull ReferenceSchemaContract reference,
		@Nonnull Set<Scope> scopes
	) {
		for (final Scope scope : scopes) {
			if (!reference.isIndexedInScope(scope)) {
				return false;
			}
			if (!reference.getIndexedComponents(scope).contains(ReferenceIndexedComponents.REFERENCED_ENTITY)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Verifies every attribute the constraints name carries the same values on both ends.
	 *
	 * Presence plus filterability on the counterpart is *not* enough: a reflected reference may inherit attributes
	 * from its original, but it may also declare its own, and a same-named independently declared attribute holds
	 * unrelated values. Only inheritance guarantees the two sides agree - and it is inheritance that also makes the
	 * decimal-places, localisation and uniqueness flags the translators read match.
	 */
	private static boolean attributesMirrored(
		@Nonnull ReferenceSchemaContract ownerReference,
		@Nonnull ReferenceSchemaContract counterpart,
		@Nonnull List<String> attributeNames,
		@Nonnull Set<Scope> scopes
	) {
		// exactly one end of a pair is the reflected one - that is the end whose inheritance decides
		final ReflectedReferenceSchemaContract reflected =
			ownerReference instanceof ReflectedReferenceSchemaContract reflectedOwner ?
				reflectedOwner :
				(counterpart instanceof ReflectedReferenceSchemaContract reflectedCounterpart ?
					reflectedCounterpart : null);
		if (reflected == null) {
			return false;
		}
		for (final String attributeName : attributeNames) {
			if (!isInherited(reflected, attributeName)) {
				return false;
			}
			final Optional<AttributeSchemaContract> attribute = counterpart.getAttribute(attributeName);
			if (attribute.isEmpty()) {
				return false;
			}
			final AttributeSchemaContract attributeSchema = attribute.get();
			for (final Scope scope : scopes) {
				if (!attributeSchema.isFilterableInScope(scope) && !attributeSchema.isUniqueInScope(scope)) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Tells whether the reflected end of the pair inherits the named attribute from its original.
	 */
	private static boolean isInherited(
		@Nonnull ReflectedReferenceSchemaContract reflected,
		@Nonnull String attributeName
	) {
		final String[] inheritanceFilter = reflected.getAttributeInheritanceFilter();
		boolean listed = false;
		for (final String inheritedAttributeName : inheritanceFilter) {
			if (inheritedAttributeName.equals(attributeName)) {
				listed = true;
				break;
			}
		}
		return switch (reflected.getAttributesInheritanceBehavior()) {
			case INHERIT_ALL_EXCEPT -> !listed;
			case INHERIT_ONLY_SPECIFIED -> listed;
		};
	}

	/**
	 * Collects the owner primary keys worth testing - everything the counterpart's type-level index knows about,
	 * narrowed to owners that actually exist in the requested scopes.
	 *
	 * The narrowing is not an optimisation but a correctness requirement: the counterpart's reduced indexes are keyed
	 * by owner primary key regardless of that owner's own scope, so without it the rewrite could emit an owner the
	 * owner-side evaluation would never produce.
	 *
	 * @return ascending owner primary keys, or NULL when a required index is missing and the rewrite must be abandoned
	 */
	@Nullable
	private static CandidateOwners collectCandidateOwners(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EntitySchemaContract ownerEntitySchema,
		@Nonnull String targetEntityType,
		@Nonnull ReferenceSchemaContract counterpart,
		@Nonnull Set<Scope> counterpartScopes,
		@Nonnull Set<Scope> scopes
	) {
		PersistentRoaringBitmap candidates = null;
		// the reduced indexes the rewrite will actually visit - one per (owner, representative-value partition),
		// which is one per owner only when the counterpart forbids duplicates
		PersistentRoaringBitmap counterpartIndexes = null;
		boolean crossScope = false;
		for (final Scope scope : counterpartScopes) {
			final Optional<ReferencedTypeEntityIndex> typeIndex = queryContext.getEntityIndex(
				targetEntityType,
				new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, scope, counterpart.getName()),
				ReferencedTypeEntityIndex.class
			);
			if (typeIndex.isEmpty()) {
				if (scopes.contains(scope)) {
					// the counterpart claims to be indexed in a scope the query actually asks for but has no index -
					// do not guess, fall through to the owner-side path
					return null;
				}
				// a scope the query did not ask for, scanned only because a relation *could* span into it. Skip it
				// rather than abandoning the rewrite: a scope in which the counterpart holds no rows legitimately has
				// no type index, and insisting on one here would decline every rewrite whose relation merely could
				// span scopes.
				//
				// "No index, therefore no rows" holds only because the caller has already demanded REFERENCED_ENTITY
				// of the counterpart in every scope of `counterpartScopes`: a scope indexed without it builds no type
				// index although its rows are present in the entity bodies, and skipping it here would under-report
				// every owner reachable only through it.
				continue;
			}
			// getAllPrimaryKeys() on a type-level index yields the *reduced index* primary keys - the owner entity
			// keys this rewrite is keyed by are the referenced ones
			final PersistentRoaringBitmap scopeCandidates = RoaringBitmapBackedBitmap.getRoaringBitmap(
				typeIndex.get().getAllReferencedPrimaryKeys()
			);
			// `getAllPrimaryKeys()` yields reduced-index instance keys, which are unique per index, so OR-ing them
			// across scopes counts each index exactly once
			final PersistentRoaringBitmap scopeIndexes = RoaringBitmapBackedBitmap.getRoaringBitmap(
				typeIndex.get().getAllPrimaryKeys()
			);
			counterpartIndexes = counterpartIndexes == null ?
				scopeIndexes : PersistentRoaringBitmap.or(counterpartIndexes, scopeIndexes);
			if (!scopes.contains(scope) && !scopeCandidates.isEmpty()) {
				crossScope = true;
			}
			candidates = candidates == null ?
				scopeCandidates : PersistentRoaringBitmap.or(candidates, scopeCandidates);
		}
		if (candidates == null || candidates.isEmpty()) {
			// nothing is announced at all - there is no cheaper end to answer from
			return null;
		}
		final int announced = candidates.getCardinality();
		// `counterpartIndexes` is populated in the same block that populates `candidates`, and the check above has
		// already returned when that block never ran - so a null here is a broken premise, not a missing count.
		// Defaulting it to 0 would silently make `isWorthRewriting` unconditionally true.
		Assert.isPremiseValid(counterpartIndexes != null, "Counterpart indexes must be resolved when candidates are!");
		final int counterpartIndexCount = counterpartIndexes.getCardinality();

		PersistentRoaringBitmap ownersInScope = null;
		for (final Scope scope : scopes) {
			final Optional<GlobalEntityIndex> globalIndex = queryContext.getGlobalEntityIndexIfExists(
				ownerEntitySchema.getName(), scope
			);
			if (globalIndex.isEmpty()) {
				continue;
			}
			final PersistentRoaringBitmap scopeOwners = RoaringBitmapBackedBitmap.getRoaringBitmap(
				globalIndex.get().getAllPrimaryKeys()
			);
			ownersInScope = ownersInScope == null ?
				scopeOwners : PersistentRoaringBitmap.or(ownersInScope, scopeOwners);
		}
		if (ownersInScope == null) {
			return new CandidateOwners(announced, counterpartIndexCount, new int[0], crossScope);
		}
		return new CandidateOwners(
			announced, counterpartIndexCount,
			PersistentRoaringBitmap.and(candidates, ownersInScope).toArray(), crossScope
		);
	}

	/**
	 * Decides whether answering the constraint from the counterpart end is actually cheaper.
	 *
	 * Both sides of the trade are O(1) bitmap cardinalities available before anything is computed, and **both count
	 * reduced-index instances** - the unit the work is actually done in. The owner side would visit at most one index
	 * per *referenced entity* the owner reference knows about; the counterpart side visits every index its type-level
	 * indexes hold for the candidate owners. The owner-side number is an upper bound - the nested query narrows it
	 * further - which is why a plain "fewer is better" comparison is not enough and a margin is required.
	 *
	 * Counting owners on the counterpart side instead would be wrong as soon as duplicates are allowed: one owner then
	 * maps to one index per representative-value partition, so a gate demanding a {@link #MINIMAL_GAIN}x win could
	 * accept a plan doing many times *more* work. Without duplicates the two counts coincide, so this is a
	 * generalisation rather than a change of behaviour.
	 *
	 * @param candidateOwnerCount   how many owners the per-owner loop would run for - bounds the loop, not the cost
	 * @param counterpartIndexCount how many counterpart reduced indexes that loop would resolve in total
	 * @return TRUE when the rewrite should be taken
	 */
	private static boolean worthRewriting(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EntitySchemaContract ownerEntitySchema,
		@Nonnull ReferenceSchemaContract ownerReference,
		int candidateOwnerCount,
		int counterpartIndexCount,
		@Nonnull Set<Scope> scopes
	) {
		if (candidateOwnerCount == 0 || candidateOwnerCount > MAX_CANDIDATE_OWNERS) {
			return false;
		}
		PersistentRoaringBitmap ownerSideBuckets = null;
		for (final Scope scope : scopes) {
			final Optional<ReferencedTypeEntityIndex> typeIndex = queryContext.getEntityIndex(
				ownerEntitySchema.getName(),
				new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, scope, ownerReference.getName()),
				ReferencedTypeEntityIndex.class
			);
			if (typeIndex.isEmpty()) {
				continue;
			}
			// here getAllPrimaryKeys() is exactly right - these *are* the reduced indexes the owner side would visit
			final PersistentRoaringBitmap scopeBuckets = RoaringBitmapBackedBitmap.getRoaringBitmap(
				typeIndex.get().getAllPrimaryKeys()
			);
			ownerSideBuckets = ownerSideBuckets == null ?
				scopeBuckets : PersistentRoaringBitmap.or(ownerSideBuckets, scopeBuckets);
		}
		if (ownerSideBuckets == null) {
			return false;
		}
		return (long) counterpartIndexCount * MINIMAL_GAIN <= ownerSideBuckets.getCardinality();
	}

	/**
	 * Creates the shared formula narrowing the referenced entities - the nested query planned for `entityHaving`, or
	 * the full in-scope set of the referenced collection when there is none.
	 * @param filterByVisitor owner filter translator receiving score registrations
	 * @param queryContext owner query context
	 * @param targetEntityType referenced entity collection
	 * @param origin original having container, or null for an unconstrained reference
	 * @param entityHavingChild nested filter, or null for an unconstrained reference
	 * @param scopes scopes processed by the owner query
	 * @param counterpartScopes scopes containing counterpart rows
	 * @param ownerEntitySchema owner collection schema
	 * @param ownerReference reference whose target scores are carried to owners
	 * @return target-key filter, including all target scopes when the reference has no nested filter
	 */
	@Nonnull
	private static Formula createReferencedEntityFormula(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull String targetEntityType,
		@Nullable EntityHaving origin,
		@Nullable FilterConstraint entityHavingChild,
		@Nonnull Set<Scope> scopes,
		@Nonnull Set<Scope> counterpartScopes,
		@Nonnull EntitySchemaContract ownerEntitySchema,
		@Nonnull ReferenceSchemaContract ownerReference
	) {
		if (entityHavingChild == null) {
			// A bare `referenceHaving` asks only whether the owner holds any row at all, and the owner-side path
			// imposes no scope restriction on the *target* when answering that - a row pointing at a target in another
			// scope still counts. So the narrowing set here has to span every scope a counterpart row can live in,
			// not merely the requested ones, or an owner whose only targets sit in the other scope is dropped.
			// (The `entityHaving` branch below is different: the owner-side path plans its nested query against the
			// requested scopes, so the rewrite must too.)
			final List<Formula> allInScope = new ArrayList<>(counterpartScopes.size());
			for (final Scope scope : counterpartScopes) {
				queryContext.getGlobalEntityIndexIfExists(targetEntityType, scope)
					.ifPresent(it -> allInScope.add(it.getAllPrimaryKeysFormula()));
			}
			return allInScope.isEmpty() ?
				EmptyFormula.INSTANCE : FormulaFactory.or(allInScope.toArray(Formula[]::new));
		}
		final String nestedQueryDescription = "counterpart rewrite of reference `" + ownerReference.getName() + "`";
		final TextMatchesOccurrenceBinder binder = filterByVisitor.getTextMatchesOccurrenceBinder();
		final List<GlobalIndexAndFormula> nestedResults = HavingTranslatorHelper.planNestedQuery(
			targetEntityType,
			entityHavingChild,
			filterByVisitor,
			() -> nestedQueryDescription,
			binder != null && binder.tracksRankingScorers()
		);
		final EntityHaving having = Objects.requireNonNull(origin);
		if (binder != null) {
			HavingTranslatorHelper.bindNestedTextOccurrences(binder, having, scopes, targetEntityType, nestedResults);
		}
		final Formula[] nestedFormulas = new Formula[nestedResults.size()];
		for (int i = 0; i < nestedResults.size(); i++) {
			nestedFormulas[i] = nestedResults.get(i).filter();
			// the nested plan stays hidden below, so its relevance reaches the owners through the visitor - exactly as
			// on the owner-side path the rewrite replaces
			HavingTranslatorHelper.registerReferencedFulltextScores(
				filterByVisitor, ownerEntitySchema, ownerReference, EntityIndexType.REFERENCED_ENTITY_TYPE,
				having, entityHavingChild, nestedResults.get(i)
			);
		}
		final Formula nestedFormula = FormulaFactory.or(nestedFormulas);
		if (nestedFormula instanceof EmptyFormula) {
			// keep the identity the caller short-circuits on - wrapping an empty plan would hide the fact that this
			// constraint can never match, and the wrapper is only needed to hide a *populated* nested tree
			return EmptyFormula.INSTANCE;
		}
		// The nested plan belongs to the *target* collection's namespace, and more than thirty places in the engine
		// walk a planned filter tree matching nodes by reference name, facet id or price accessor without any way to
		// tell whose namespace a node came from. Exposing it as a visible child therefore leaks target-side facets,
		// hierarchy constraints and price accessors into owner-side extra results. A terminal `DeferredFormula` keeps
		// this rewrite's nested plan out of those walks: its child array is empty and its
		// `getCloneWithInnerFormulas` throws.
		return new DeferredFormula(
			new FormulaWrapper(
				nestedFormula,
				() -> nestedQueryDescription
			)
		);
	}

	/**
	 * Builds one formula per candidate owner, producing the referenced entity primary keys that owner holds and that
	 * satisfy the reference-attribute constraints. When there are no attribute constraints the index contents are used
	 * verbatim and no constraint translation happens at all.
	 *
	 * When the body negated its attribute constraint, the positive form is translated exactly as it would be and the
	 * result is then subtracted from that owner's own rows. That is sound because the counterpart's reduced indexes
	 * for one owner hold **only** that owner's rows and exactly one row per referenced entity, so the difference is
	 * the set of referenced entities the owner reaches through a row that fails the constraint - the row-scoped
	 * reading, computed without leaving the owner. The superset is the same union the no-constraint branch uses.
	 *
	 * The counterpart partitions the registry of single-owner partitions holds a row for are read as
	 * {@link VirtualReferencePartition}s. Their single row names the referenced entity - its only owner - outright, and
	 * the attribute constraint is answered for the rows of **all** candidate owners at once, by one evaluation against
	 * the counterpart's referenced-type entity index per requested scope
	 * ({@link FilterByVisitor#getMatchingVirtualPartitions}), instead of once per owner. A row of a scope the query
	 * does not request is never matched, exactly as the visitor never reads the index of such a partition. The rows of
	 * an owner join its formula as a constant over the referenced entities they name, so the per-owner formula carries
	 * its content, never an identity of the registry.
	 *
	 * @param negatedAttribute TRUE to complement the translated constraint against the owner's own rows
	 * @return formulas positionally paired with `candidateOwners`
	 */
	@Nonnull
	private static Formula[] createPerOwnerFormulas(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EntitySchemaContract targetEntitySchema,
		@Nonnull ReferenceSchemaContract counterpart,
		@Nonnull ProcessingScope<?> processingScope,
		@Nonnull List<FilterConstraint> attributeConstraints,
		boolean negatedAttribute,
		@Nonnull int[] candidateOwners,
		@Nonnull Set<Scope> counterpartScopes
	) {
		final String counterpartName = counterpart.getName();
		final AttributeSchemaAccessor attributeSchemaAccessor = new AttributeSchemaAccessor(
			queryContext.getCatalogSchema(), targetEntitySchema
		).withReferenceSchemaAccessor(counterpartName);
		// the split accepts at most one attribute child, so it is handed to the visitor exactly as it was written
		final FilterConstraint attributeConstraint = attributeConstraints.isEmpty() ?
			null : attributeConstraints.getFirst();
		// a negation is only ever recorded together with the constraint it negated
		Assert.isPremiseValid(
			!negatedAttribute || attributeConstraint != null,
			"A negated reference attribute constraint must carry the constraint it negates!"
		);
		// the counterpart partitions of every owner are resolved first, so the rows read virtually can be answered for
		// all owners in one evaluation
		final List<List<ReducedEntityIndex>> materializedPerOwner = new ArrayList<>(candidateOwners.length);
		final List<List<VirtualReferencePartition>> virtualPerOwner = new ArrayList<>(candidateOwners.length);
		int virtualCount = 0;
		for (final int ownerPrimaryKey : candidateOwners) {
			List<ReducedEntityIndex> materialized = Collections.emptyList();
			List<VirtualReferencePartition> virtual = Collections.emptyList();
			// the counterpart's reduced index for an owner lives in the scope of the *target* rows it holds, which is
			// not necessarily one of the requested scopes - see `counterpartScopes`
			for (final Scope scope : counterpartScopes) {
				final ReferencePartition[] partitions = queryContext.resolvePartitionsOfTargetForRead(
					targetEntitySchema, counterpart, scope, ownerPrimaryKey
				);
				for (final ReferencePartition partition : partitions) {
					switch (partition) {
						// the owner's rows are evaluated through the query body channel
						case ReducedEntityIndex reducedEntityIndex -> {
							if (materialized.isEmpty()) {
								materialized = new ArrayList<>(counterpartScopes.size());
							}
							materialized.add(reducedEntityIndex);
						}
						case VirtualReferencePartition virtualPartition -> {
							if (virtual.isEmpty()) {
								virtual = new ArrayList<>(counterpartScopes.size());
							}
							virtual.add(virtualPartition);
						}
					}
				}
			}
			materializedPerOwner.add(materialized);
			virtualPerOwner.add(virtual);
			virtualCount += virtual.size();
		}
		final Bitmap matchingVirtualPartitions;
		if (virtualCount == 0) {
			matchingVirtualPartitions = null;
		} else {
			matchingVirtualPartitions = attributeConstraint == null ?
				null :
				getMatchingVirtualPartitions(
					filterByVisitor, targetEntitySchema, counterpart, processingScope, attributeConstraint,
					attributeSchemaAccessor, virtualPerOwner, virtualCount
				);
		}

		final Formula[] result = new Formula[candidateOwners.length];
		for (int i = 0; i < candidateOwners.length; i++) {
			final Formula materializedRows = createMaterializedRowsFormula(
				filterByVisitor, targetEntitySchema, counterpart, attributeConstraint, negatedAttribute,
				attributeSchemaAccessor, materializedPerOwner.get(i)
			);
			final Formula virtualRows = createVirtualRowsFormula(
				virtualPerOwner.get(i), attributeConstraint == null, negatedAttribute, matchingVirtualPartitions
			);
			if (virtualRows instanceof EmptyFormula) {
				result[i] = materializedRows;
			} else if (materializedRows instanceof EmptyFormula) {
				result[i] = virtualRows;
			} else {
				result[i] = FormulaFactory.or(materializedRows, virtualRows);
			}
		}
		return result;
	}

	/**
	 * Builds the formula of one owner over the counterpart partitions read through their reduced entity indexes - the
	 * referenced entities the owner reaches through a row satisfying the attribute constraint, or through any row when
	 * there is none.
	 *
	 * @param filterByVisitor         the visitor translating the constraint
	 * @param targetEntitySchema      the schema of the entity the owner reference points at
	 * @param counterpart             the reference on the other end of the pair
	 * @param attributeConstraint     the attribute constraint, `null` when there is none
	 * @param negatedAttribute        TRUE to complement the translated constraint against the owner's own rows
	 * @param attributeSchemaAccessor resolves the attributes of the counterpart
	 * @param ownerIndexes            the counterpart reduced indexes of the owner
	 * @return the formula, or {@link EmptyFormula#INSTANCE} when the owner has no such partition
	 */
	@Nonnull
	private static Formula createMaterializedRowsFormula(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EntitySchemaContract targetEntitySchema,
		@Nonnull ReferenceSchemaContract counterpart,
		@Nullable FilterConstraint attributeConstraint,
		boolean negatedAttribute,
		@Nonnull AttributeSchemaAccessor attributeSchemaAccessor,
		@Nonnull List<ReducedEntityIndex> ownerIndexes
	) {
		if (ownerIndexes.isEmpty()) {
			// the owner was announced by the type-level index but carries no reduced index - treat as no match
			return EmptyFormula.INSTANCE;
		}
		if (attributeConstraint == null) {
			return allRowsOf(ownerIndexes);
		}
		final String counterpartName = counterpart.getName();
		final Formula matchingRows = filterByVisitor.executeInContextAndIsolatedFormulaStack(
			ReducedEntityIndex.class,
			() -> ownerIndexes,
			ReferenceContent.ALL_REFERENCES,
			targetEntitySchema,
			counterpart,
			attributeSchemaAccessor,
			(entityContract, attributeName, locale) -> entityContract.getReferences(counterpartName)
				.stream()
				.map(it -> it.getAttributeValue(attributeName, locale)),
			() -> {
				attributeConstraint.accept(filterByVisitor);
				final Formula[] collectedFormulas = filterByVisitor.getCollectedFormulasOnCurrentLevel();
				return switch (collectedFormulas.length) {
					case 0 -> EmptyFormula.INSTANCE;
					case 1 -> collectedFormulas[0];
					default -> FormulaFactory.and(collectedFormulas);
				};
			},
			EntityPrimaryKeyInSet.class
		);
		return negatedAttribute ? FormulaFactory.not(matchingRows, allRowsOf(ownerIndexes)) : matchingRows;
	}

	/**
	 * Answers the attribute constraint for the counterpart rows read virtually of every candidate owner at once: one
	 * evaluation against the counterpart's referenced-type entity index per requested scope holding such rows. Rows of
	 * the scopes the query does not request are left out, so they never match - the visitor never reads the reduced
	 * entity index of such a partition either.
	 *
	 * @param filterByVisitor         the visitor translating the constraint
	 * @param targetEntitySchema      the schema of the entity the owner reference points at
	 * @param counterpart             the reference on the other end of the pair
	 * @param processingScope         the processing scope the `referenceHaving` is translated in
	 * @param attributeConstraint     the attribute constraint
	 * @param attributeSchemaAccessor resolves the attributes of the counterpart
	 * @param virtualPerOwner         the counterpart partitions read virtually, per owner
	 * @param virtualCount            how many there are in total
	 * @return the primary keys of the virtual partitions whose row satisfies the constraint
	 */
	@Nonnull
	private static Bitmap getMatchingVirtualPartitions(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EntitySchemaContract targetEntitySchema,
		@Nonnull ReferenceSchemaContract counterpart,
		@Nonnull ProcessingScope<?> processingScope,
		@Nonnull FilterConstraint attributeConstraint,
		@Nonnull AttributeSchemaAccessor attributeSchemaAccessor,
		@Nonnull List<List<VirtualReferencePartition>> virtualPerOwner,
		int virtualCount
	) {
		// group the rows by the type index holding them - one per scope - in ascending partition order
		final List<VirtualReferencePartition> allVirtual = new ArrayList<>(virtualCount);
		for (final List<VirtualReferencePartition> ownerVirtual : virtualPerOwner) {
			allVirtual.addAll(ownerVirtual);
		}
		allVirtual.sort(BY_SCOPE_AND_PRIMARY_KEY);
		final Set<Scope> requestedScopes = processingScope.getScopes();
		final FilterBy body = new FilterBy(attributeConstraint);
		PersistentRoaringBitmap result = null;
		int from = 0;
		while (from < allVirtual.size()) {
			final ReferencedTypeEntityIndex typeIndex = allVirtual.get(from).typeIndex();
			int to = from + 1;
			while (to < allVirtual.size() && allVirtual.get(to).typeIndex() == typeIndex) {
				to++;
			}
			if (requestedScopes.contains(typeIndex.getIndexKey().scope())) {
				final Bitmap matching = filterByVisitor.getMatchingVirtualPartitions(
					targetEntitySchema, counterpart, body,
					VirtualPartitionRows.of(
						typeIndex, allVirtual.subList(from, to).toArray(VirtualReferencePartition[]::new)
					),
					attributeSchemaAccessor
				);
				if (!matching.isEmpty()) {
					final PersistentRoaringBitmap matchingBitmap = RoaringBitmapBackedBitmap.getRoaringBitmap(matching);
					result = result == null ? matchingBitmap : PersistentRoaringBitmap.or(result, matchingBitmap);
				}
			}
			from = to;
		}
		return result == null ? EmptyBitmap.INSTANCE : new BaseBitmap(result);
	}

	/**
	 * Builds the formula of one owner over its counterpart partitions read virtually - a constant over the referenced
	 * entities whose single row is selected: every row without an attribute constraint, the rows satisfying it, or -
	 * when the body negated it - the rows that do not.
	 *
	 * @param ownerVirtual              the counterpart partitions of the owner read virtually
	 * @param everyRow                  TRUE when there is no attribute constraint
	 * @param negatedAttribute          TRUE when the body negated the attribute constraint
	 * @param matchingVirtualPartitions the primary keys of the virtual partitions satisfying the attribute constraint,
	 *                                  `null` when there is none
	 * @return the constant, or {@link EmptyFormula#INSTANCE} when no row is selected
	 */
	@Nonnull
	private static Formula createVirtualRowsFormula(
		@Nonnull List<VirtualReferencePartition> ownerVirtual,
		boolean everyRow,
		boolean negatedAttribute,
		@Nullable Bitmap matchingVirtualPartitions
	) {
		if (ownerVirtual.isEmpty()) {
			return EmptyFormula.INSTANCE;
		}
		final RoaringBitmapWriter<PersistentRoaringBitmap> writer = RoaringBitmapBackedBitmap.buildWriter();
		for (final VirtualReferencePartition partition : ownerVirtual) {
			final boolean selected = everyRow ||
				Objects.requireNonNull(matchingVirtualPartitions).contains(partition.primaryKey()) != negatedAttribute;
			if (selected) {
				// the only owner of the counterpart row is the entity the queried owner references
				writer.add(partition.ownerPrimaryKey());
			}
		}
		final PersistentRoaringBitmap referencedEntities = writer.get();
		return referencedEntities.isEmpty() ?
			EmptyFormula.INSTANCE : new ConstantFormula(new BaseBitmap(referencedEntities));
	}

	/**
	 * Unions the contents of one owner's counterpart reduced indexes - every referenced entity that owner reaches,
	 * with no constraint applied.
	 *
	 * This is both the no-constraint answer and the superset a negated constraint is complemented against. The two
	 * have to be the same set: a complement taken against anything wider would admit referenced entities the owner
	 * never referenced at all.
	 */
	@Nonnull
	private static Formula allRowsOf(@Nonnull List<ReducedEntityIndex> ownerIndexes) {
		final Formula[] plainFormulas = new Formula[ownerIndexes.size()];
		for (int j = 0; j < ownerIndexes.size(); j++) {
			plainFormulas[j] = ownerIndexes.get(j).getAllPrimaryKeysFormula();
		}
		return FormulaFactory.or(plainFormulas);
	}

	/**
	 * Result of {@link #splitChildren(ReferenceHaving)} - the `entityHaving` payload separated from the pure
	 * reference-attribute constraints, along with every attribute name those constraints touch.
	 *
	 * @param origin original entityHaving container, compared by structural equality across per-index translations
	 * @param entityHavingChild    the single child of the `entityHaving` container, or NULL when absent
	 * @param attributeConstraints the reference-attribute constraints, conjunctive between themselves. When
	 *                             {@link #negatedAttribute()} is set this holds the constraint as written *inside*
	 *                             the `not`, so it is translated positively and complemented afterwards
	 * @param attributeNames       every attribute name the constraints name, used for the precondition check
	 * @param negatedAttribute     TRUE when the body negated its reference-attribute constraint, so the per-owner
	 *                             result has to be subtracted from that owner's rows
	 */
	private record SplitChildren(
		@Nullable EntityHaving origin,
		@Nullable FilterConstraint entityHavingChild,
		@Nonnull List<FilterConstraint> attributeConstraints,
		@Nonnull List<String> attributeNames,
		boolean negatedAttribute
	) {
	}

}
