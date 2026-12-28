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

package io.evitadb.core.query.sort.fulltext;

import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.order.AttributeNatural;
import io.evitadb.api.query.order.Segment;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.*;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreCombiner;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.*;
import io.evitadb.core.query.filter.FilterConstraintPath;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesIdRegistry;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesIdRegistry.FormulaBinding;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextScoreBreakdown;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.*;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.IntUnaryOperator;

import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.NONE_MATCHED;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.RANKED;

/** Builds ranking telemetry after all sorters of the executed plan have returned. */
public final class RankingExplanationFactory {

	/** Converts exact fixed-point strengths to points. */
	private static final BigDecimal STRENGTH_SCALE = BigDecimal.valueOf(FulltextScoringPolicy.STRENGTH_SCALE);

	/** Utility class with no instances. */
	private RankingExplanationFactory() {
	}

	/**
	 * Describes the orderings in the executed plan and the entities they placed on the returned page.
	 *
	 * @param plan ranking metadata of the executed plan
	 * @param collector invocations and placements captured during that execution
	 * @param page primary keys in the returned page order
	 * @param orderBy normalized ordering root, null when the query specifies no ordering
	 * @param ids shared text source, place and word ids of the executed plan
	 * @param responsePrimaryKey translates an internal sorting key to the entity's response primary key
	 * @param schema schema of the ordered entities, null for a catalog-wide query
	 * @return the ranking record for the executed sort step
	 */
	@Nonnull
	public static RankingExplanation create(
		@Nonnull RankingPlanData plan, @Nonnull RankingCollector collector, @Nonnull int[] page,
		@Nullable OrderConstraint orderBy, @Nonnull TextMatchesIdRegistry ids,
		@Nonnull IntUnaryOperator responsePrimaryKey, @Nullable EntitySchemaContract schema
	) {
		final OrderingInvocation[] invocations = new OrderingInvocation[plan.orderings().size()];
		for (final OrderingInvocation invocation : collector.getInvocations()) {
			invocations[invocation.ordering()] = invocation;
		}

		final ExplainedOrdering[] explanations = new ExplainedOrdering[invocations.length];
		final List<RankingOrdering> orderings = new ArrayList<>(invocations.length);
		for (final OrderingOccurrence ordering : plan.orderings()) {
			final int id = ordering.id();
			final OrderingInvocation invocation = invocations[id];
			final OrderingStatus status = collector.getStatus(id);
			final TextPolicy policy;
			if (ordering.accessors().length == 0) {
				// A source-free relevance order has no scoring step policy.
				policy = null;
			} else {
				final ExplainedOrdering explained = explainOrdering(
					ordering, invocation, plan.formulaSources().get(id)
				);
				explanations[id] = explained;
				policy = describePolicy(explained, ids);
			}
			Assert.isPremiseValid(orderBy != null, "A planned relevance ordering must have an ordering root.");
			orderings.add(new RankingOrdering(
				id, FilterConstraintPath.describe(orderBy, ordering.positions()), status, ordering.segment(),
				Arrays.stream(ordering.slotOccurrenceIds()).flatMapToInt(Arrays::stream)
					.distinct().sorted().boxed().toList(),
				List.of(new RankingStep(StepKind.TEXT,
					status == RANKED ? invocation.rankable() : null,
					status == RANKED || status == NONE_MATCHED ? invocation.matched() : null,
					policy))
			));
		}

		final List<RankingSegment> segments = new ArrayList<>(plan.segmentOccurrences().size());
		for (final SegmentOccurrence occurrence : plan.segmentOccurrences()) {
			final int ordinal = occurrence.ordinal();
			final Segment segment = occurrence.segment();
			final SegmentInvocation invocation = collector.getSegmentInvocation(ordinal);
			final OptionalInt limit = segment.getLimit();
			final List<Integer> segmentOrderings = orderings.stream()
				.filter(ordering -> Integer.valueOf(ordinal).equals(ordering.segment()))
				.map(RankingOrdering::ordering).toList();
			segments.add(new RankingSegment(
				ordinal, segment.getEntityHaving().map(Object::toString).orElse(null), segment.getOrderBy().toString(),
				limit.isPresent() ? limit.getAsInt() : null, invocation != null,
				invocation == null ? null : invocation.firstPosition(), invocation == null ? null : invocation.taken(),
				invocation == null ? null : invocation.complete(), segmentOrderings
			));
		}
		return new RankingExplanation(
			segments, orderings, describeEntities(collector, page, explanations, ids, responsePrimaryKey, schema)
		);
	}

	/**
	 * Replays each slot over the keys placed by this invocation. Empty input still exposes the policies of
	 * uninvoked orderings, without explaining scores for any candidate.
	 *
	 * @param ordering exact scoring inputs of the planned ordering
	 * @param invocation captured invocation, null when the sorter was not called
	 * @param formulaSources surviving formula identities and their participating sources in this ordering
	 * @return order-specific explanation and its source list per slot
	 */
	@Nonnull
	private static ExplainedOrdering explainOrdering(
		@Nonnull OrderingOccurrence ordering, @Nullable OrderingInvocation invocation,
		@Nonnull Map<FulltextFormula, Integer> formulaSources
	) {
		final FulltextScoringPolicy policy = ordering.policy();
		Assert.isPremiseValid(policy != null, "A relevance ordering with sources must have a scoring policy.");
		final int[] keys;
		if (invocation != null && invocation.status() == RANKED && invocation.written() > 0) {
			final int start = invocation.localSkipped();
			final int end = start + invocation.written();
			Assert.isPremiseValid(start >= 0 && end <= invocation.keys().length && end > start,
				"The written relevance slice must lie within its captured keys.");
			keys = Arrays.copyOfRange(invocation.keys(), start, end);
			Arrays.sort(keys);
		} else {
			keys = ArrayUtils.EMPTY_INT_ARRAY;
		}
		final CombinedScores scores = FulltextScoreCombiner.explain(
			keys, ordering.accessors(), policy, ordering.weights()
		);
		final List<List<Integer>> sourceIds = Arrays.stream(ordering.slotOccurrenceIds())
			.map(slot -> Arrays.stream(slot).boxed().toList()).toList();
		return new ExplainedOrdering(ordering, scores, sourceIds, formulaSources);
	}

	/**
	 * Describes the effective policy, listing each identifiable place once per source in discovery order.
	 *
	 * @param explained the ordering and its slot trees, possibly over an empty explained page
	 * @param ids shared place ids
	 * @return policy used by this ordering
	 */
	@Nonnull
	private static TextPolicy describePolicy(@Nonnull ExplainedOrdering explained, @Nonnull TextMatchesIdRegistry ids) {
		final Map<PolicyPlaceKey, PolicyPlace> places = CollectionUtils.createLinkedHashMap(explained.sources().size());
		for (final FulltextScoreExplanation slot : explained.scores().slots()) {
			appendPolicyPlaces(slot, explained, ids, places);
		}
		return new TextPolicy(
			decimalWeight(explained.ordering().policy().getOtherPlacesShare()),
			decimalWeight(FulltextScoringPolicy.REFERENCE_TARGET_FACTOR), List.copyOf(places.values())
		);
	}

	/**
	 * Walks formula copies in slot order and appends their places. Reference accessors report source totals only.
	 *
	 * @param node score explanation being visited
	 * @param explained ordering supplying the weights and scope restrictions
	 * @param ids registry of the main filter
	 * @param places policy entries keyed by source and place in first-discovery order
	 */
	private static void appendPolicyPlaces(
		@Nonnull FulltextScoreExplanation node,
		@Nonnull ExplainedOrdering explained,
		@Nonnull TextMatchesIdRegistry ids,
		@Nonnull Map<PolicyPlaceKey, PolicyPlace> places
	) {
		switch (node) {
			case FormulaScores formula -> appendFormulaPlaces(formula, explained, ids, places);
			case CollapsedScores copies -> {
				for (final FulltextScoreExplanation copy : copies.copies()) {
					appendPolicyPlaces(copy, explained, ids, places);
				}
			}
			// These sources have no attributed formula places in the main filter record.
			case SourceScores ignored -> { }
			case MaskedReferenceScores ignored -> { }
			case MappedReferenceScores ignored -> { }
			case CombinedScores ignored ->
				throw new GenericEvitaInternalError("Combined relevance scores cannot appear inside a score slot.");
		}
	}

	/**
	 * Appends the identifiable places of one formula copy under its participating source. A copy outside the
	 * ordering's scopes and a formula of a segment predicate, which reports totals only, append nothing.
	 *
	 * @param formula formula copy whose places are described
	 * @param explained ordering supplying the weights and the surviving formula sources
	 * @param ids registry of the main filter, which names the place ids
	 * @param places policy entries keyed by source and place in first-discovery order
	 */
	private static void appendFormulaPlaces(
		@Nonnull FormulaScores formula, @Nonnull ExplainedOrdering explained, @Nonnull TextMatchesIdRegistry ids,
		@Nonnull Map<PolicyPlaceKey, PolicyPlace> places
	) {
		final Integer source = formulaSource(formula, explained, false);
		if (source == null || source >= ids.sourceCount()) {
			return;
		}
		for (final PlaceWeight weight : formula.source().describePlaces(explained.ordering().weights())) {
			final Place place = weight.place();
			// An anonymous formula place has no field label to report.
			if (place == null) {
				continue;
			}
			final PolicyPlaceKey placeKey = new PolicyPlaceKey(source, place);
			final FulltextFieldKey key = place.key();
			final PolicyPlace copy = new PolicyPlace(
				source, ids.placeId(source, place), place.composingReference(), key.kind(),
				key.referenceName(), key.name(), decimalWeight(weight.weight()), weight.origin()
			);
			places.merge(placeKey, copy, (first, later) -> mergePolicyPlace(first, later, weight.retained()));
		}
	}

	/**
	 * Keeps the first entry until a retained copy supplies its missing weight. Later resolved copies must agree.
	 *
	 * @param first first-discovered entry, including any weight already resolved by a copy
	 * @param copy policy of the next copy of the same source and place
	 * @param retained whether the next copy retained any terms at the place
	 * @return the first entry, with the missing weight filled by the retained copy when available
	 * @throws GenericEvitaInternalError when resolved copies disagree on the effective weight or its origin
	 */
	@Nonnull
	static PolicyPlace mergePolicyPlace(@Nonnull PolicyPlace first, @Nonnull PolicyPlace copy, boolean retained) {
		final BigDecimal firstWeight = first.weight();
		final BigDecimal copyWeight = copy.weight();
		if (firstWeight != null && copyWeight != null) {
			Assert.isPremiseValid(firstWeight.compareTo(copyWeight) == 0 && first.weightFrom() == copy.weightFrom(),
				() -> "Conflicting policy weights for source " + first.source() + ", place " + first.name() +
					" (id " + first.place() + "): " + firstWeight + " (" + first.weightFrom() + ") and " +
					copyWeight + " (" + copy.weightFrom() + ").");
		}
		return firstWeight == null && copyWeight != null && retained ? copy : first;
	}

	/**
	 * Reports each entity from the exact placement that wrote its key.
	 *
	 * @param collector capture of sorter invocations
	 * @param page page keys in returned order
	 * @param explanations scores by placing ordering id
	 * @param ids shared text ids
	 * @param responsePrimaryKey translates a placing key after all evidence for the key has been gathered
	 * @param schema ordered entity schema, null for a catalog-wide query
	 * @return page entities with their positions and available evidence
	 */
	@Nonnull
	private static List<RankingEntity> describeEntities(
		@Nonnull RankingCollector collector, @Nonnull int[] page, @Nonnull ExplainedOrdering[] explanations,
		@Nonnull TextMatchesIdRegistry ids, @Nonnull IntUnaryOperator responsePrimaryKey,
		@Nullable EntitySchemaContract schema
	) {
		final List<RankingEntity> entities = new ArrayList<>(page.length);
		for (final PagePlacement placement : collector.getPlacements()) {
			final SorterOrigin sorter = placement.sorter();
			final Integer orderingId = sorter.ordering();
			final AttributeNatural attribute = sorter.origin() instanceof AttributeNatural natural &&
				sorter.referenceName() == null ? natural : null;
			final Serializable[] values = attribute == null || schema == null ? null :
				sorter.findAttributeValues(Arrays.copyOfRange(page, placement.from(), placement.to()), schema);
			for (int i = placement.from(); i < placement.to(); i++) {
				final int offset = i - placement.from();
				final int rank = placement.firstRank() + offset;
				final TextRank text;
				if (orderingId == null) {
					// Only a relevance sorter supplies a text rank.
					text = null;
				} else {
					final ExplainedOrdering explained = explanations[orderingId];
					Assert.isPremiseValid(explained != null, "A relevance placement must have an explained ordering.");
					text = describeRank(explained, ids, page[i], rank);
				}
				// Price, reference, random and fallback orders supply neither evidence box.
				final AttributePosition attributePosition = attribute == null ? null :
					new AttributePosition(attribute.getAttributeName(), rank, values == null ? null : values[offset]);
				final int primaryKey = responsePrimaryKey.applyAsInt(page[i]);
				entities.add(new RankingEntity(primaryKey, placement.firstPosition() + offset, placement.segment(),
					orderingId, attributePosition, text));
			}
		}
		Assert.isPremiseValid(entities.size() == page.length, "Ranking placements must cover the returned page.");
		return entities;
	}

	/**
	 * Decodes the two scoring dimensions and attributes each dimension to its winning source or copy.
	 *
	 * @param explained actual score slots of the placing ordering
	 * @param ids shared text ids
	 * @param key ranked primary key
	 * @param rank one-based rank within the sorter
	 * @return score and evidence for this placement
	 */
	@Nonnull
	private static TextRank describeRank(
		@Nonnull ExplainedOrdering explained, @Nonnull TextMatchesIdRegistry ids, int key, int rank
	) {
		final CombinedScores combined = explained.scores();
		final int index = Arrays.binarySearch(combined.keys(), key);
		Assert.isPremiseValid(index >= 0 && combined.composites()[index] != 0,
			"A relevance placement must have a nonzero explained score.");
		final long composite = combined.composites()[index];
		final int qualitySlot = combined.qualitySlot()[index];
		final FulltextScoreExplanation quality = winningCopy(combined.slots().get(qualitySlot), index, true);
		final FormulaScores formula = quality instanceof FormulaScores score ? score : null;
		final List<Integer> slotSources = explained.sources().get(qualitySlot);
		final Integer source = formulaSource(formula, explained, true);
		final FormulaBinding binding = preparation(formula, source, ids);
		final List<Integer> qualitySources = qualifySources(slotSources, source);
		final TextQuality qualityRecord = new TextQuality(
			FulltextScoringPolicy.decodeMatchedUnits(composite),
			binding == null ? null : formula.breakdown().unitsAsked(),
			FulltextScoringPolicy.decodeTypoPenalty(composite), FulltextScoringPolicy.decodeExactnessPenalty(composite),
			qualitySources,
			binding == null ? List.of() : describeWords(formula.breakdown().perKey()[index], binding, ids)
		);

		final int best = combined.bestStrength()[index];
		final List<SourceStrength> strengths = new ArrayList<>(combined.slots().size());
		for (int slot = 0; slot < combined.slots().size(); slot++) {
			strengths.add(describeSourceStrength(explained, ids, index, slot));
		}
		return new TextRank(rank, qualityRecord, new TextStrength(
			decimalStrength(FulltextScoringPolicy.strength(composite)), decimalStrength(best),
			decimalStrength(combined.strengthSum()[index] - best), strengths
		));
	}

	/**
	 * Reports a slot's credited strength and the evidence of its winning strength copy.
	 *
	 * @param explained scores and source ids of the placing ordering
	 * @param ids shared text ids
	 * @param index index of the key within the explanation
	 * @param slot index of the source within the ordering
	 * @return slot contribution and its place or reference evidence
	 */
	@Nonnull
	private static SourceStrength describeSourceStrength(
		@Nonnull ExplainedOrdering explained, @Nonnull TextMatchesIdRegistry ids, int index, int slot
	) {
		final CombinedScores combined = explained.scores();
		final FulltextScoreExplanation node = combined.slots().get(slot);
		final long composite = node.composites()[index];
		final FulltextScoreExplanation owner = winningCopy(node, index, false);
		final FormulaScores formula = composite != 0 && owner instanceof FormulaScores score ? score : null;
		final List<Integer> slotSources = explained.sources().get(slot);
		final Integer source = formulaSource(formula, explained, true);
		final FormulaBinding binding = preparation(formula, source, ids);
		final List<Integer> sources = qualifySources(slotSources, source);
		final List<PlaceStrength> places = binding == null ? List.of() :
			describePlaces(formula, binding, ids, index, source);
		final BigDecimal beforeReferenceFactor = owner instanceof MappedReferenceScores mapped ?
			decimalStrength(mapped.strengthBeforeFactor()[index]) : null;
		return new SourceStrength(sources, decimalStrength(FulltextScoringPolicy.strength(composite)),
			combined.strengthSlot()[index] == slot, beforeReferenceFactor,
			composite == 0 && wasMaskedOut(node, index), places);
	}

	/**
	 * Places the owner of the score first, preserving the remaining slot sources in their prior order.
	 *
	 * @param sources source ids in slot order
	 * @param source source of the winning formula, null for a non-formula source
	 * @return source ids with the formula's contributing source first, if applicable
	 */
	@Nonnull
	private static List<Integer> qualifySources(@Nonnull List<Integer> sources, @Nullable Integer source) {
		if (source == null || source.equals(sources.getFirst())) {
			return sources;
		}
		final List<Integer> qualified = new ArrayList<>(sources);
		qualified.remove(source);
		qualified.addFirst(source);
		return qualified;
	}

	/**
	 * Resolves the winning leaf independently for strength and quality.
	 *
	 * @param node current score explanation, possibly a collapse of copies
	 * @param index position of the explained key
	 * @param quality whether to follow the quality or strength winner
	 * @return winning leaf, or the first leaf for the type of an unscored slot
	 */
	@Nonnull
	private static FulltextScoreExplanation winningCopy(
		@Nonnull FulltextScoreExplanation node, int index, boolean quality
	) {
		if (node instanceof CollapsedScores collapsed) {
			final int copy = quality ? collapsed.qualityCopy()[index] : collapsed.strengthCopy()[index];
			Assert.isPremiseValid(copy >= 0 || node.composites()[index] == 0,
				"A scored collapse must name its winning copy.");
			return winningCopy(collapsed.copies().get(Math.max(copy, 0)), index, quality);
		}
		return node;
	}

	/**
	 * Finds a rejected reference contribution in an entirely unscored slot. An unscored collapse has no winning
	 * copy, so its mask evidence can come from any of its copies.
	 *
	 * @param node explanation of the unscored slot or copy
	 * @param index position of the explained key
	 * @return whether a reference union scored this key but was rejected by the row mask
	 */
	private static boolean wasMaskedOut(@Nonnull FulltextScoreExplanation node, int index) {
		if (node instanceof MaskedReferenceScores masked) {
			return masked.maskedOut()[index];
		}
		if (node instanceof CollapsedScores collapsed) {
			for (final FulltextScoreExplanation copy : collapsed.copies()) {
				if (wasMaskedOut(copy, index)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Reads the source of the exact scorer instance. A policy walk can see copies outside the ordering scopes.
	 *
	 * @param formula explained copy, null for a non-formula slot
	 * @param explained ordering supplying the surviving formula identities
	 * @param winner whether this copy actually supplied a score inside the ranked scopes
	 * @return participating source, or null for a scope-excluded copy or a non-formula slot
	 */
	@Nullable
	private static Integer formulaSource(
		@Nullable FormulaScores formula, @Nonnull ExplainedOrdering explained, boolean winner
	) {
		if (formula == null) {
			return null;
		}
		final Integer source = explained.formulaSources().get(formula.source());
		Assert.isPremiseValid(source != null || (!winner && explained.formulaSources().containsKey(formula.source())),
			"A relevance formula must have a surviving occurrence binding in its ordering.");
		return source;
	}

	/**
	 * Reads preparation details after source attribution. Equal occurrences sharing one formula also share its
	 * prepared word split. Segment predicates report totals and do not read a main-filter preparation.
	 *
	 * @param formula explained copy, present when a source id was resolved
	 * @param source selected source id, null for a non-formula slot
	 * @param ids registry containing main-filter preparations
	 * @return preparation for word ids, or null for source-level totals
	 */
	@Nullable
	private static FormulaBinding preparation(
		@Nullable FormulaScores formula, @Nullable Integer source, @Nonnull TextMatchesIdRegistry ids
	) {
		if (source == null || source >= ids.sourceCount()) {
			return null;
		}
		final FormulaBinding binding = ids.findBinding(formula.source());
		Assert.isPremiseValid(
			binding != null && binding.sources().contains(source) && binding.evidence() != null &&
				binding.evidence().isFilled(),
			"A surviving main-filter scorer must have filled preparation evidence."
		);
		return binding;
	}

	/**
	 * Reports every retained query word, including words without a hit on this entity.
	 *
	 * @param key formula scoring breakdown for one key
	 * @param binding preparation containing the original query split
	 * @param ids registry mapping formula tokens to original word ids
	 * @return word matches in formula token order
	 */
	@Nonnull
	private static List<WordMatch> describeWords(
		@Nonnull KeyBreakdown key, @Nonnull FormulaBinding binding, @Nonnull TextMatchesIdRegistry ids
	) {
		final List<WordMatch> result = new ArrayList<>(key.words().length);
		final List<QueryWord> words = binding.evidence().words();
		for (int token = 0; token < key.words().length; token++) {
			final int word = ids.wordId(binding, token);
			final WordBreakdown score = key.words()[token];
			result.add(new WordMatch(word, words.get(word).text(), score.matchClass(),
				score.matchClass() == null ? null : score.distance()));
		}
		return result;
	}

	/**
	 * Reports the credited places of the copy that supplied strength.
	 *
	 * @param formula formula evidence of the strength winner
	 * @param binding its preparation with the original query word ids
	 * @param ids shared place and word ids
	 * @param index position of the key in this explanation
	 * @param source participating source of the winning formula, whose text-matching record names the place ids
	 * @return places with either raw impact or credited strength in formula place order
	 */
	@Nonnull
	private static List<PlaceStrength> describePlaces(
		@Nonnull FormulaScores formula, @Nonnull FormulaBinding binding, @Nonnull TextMatchesIdRegistry ids,
		int index, int source
	) {
		final FulltextScoreBreakdown breakdown = formula.breakdown();
		final KeyBreakdown key = breakdown.perKey()[index];
		final Map<Integer, List<PlaceTerm>> terms = describeTerms(key, formula.source().getTokens(), binding, ids);
		final List<PlaceStrength> result = new ArrayList<>(terms.size());
		for (int i = 0; i < key.places().length; i++) {
			final PlaceBreakdown score = key.places()[i];
			if (score.units() > 0 || score.raw() > 0) {
				final Place place = formula.places()[i];
				final List<PlaceTerm> hits = terms.get(i);
				Assert.isPremiseValid(hits != null, "A contributing place must have at least one term hit.");
				result.add(new PlaceStrength(
					place == null ? null : ids.placeId(source, place), score.raw(),
					decimalWeight(breakdown.placeWeights()[i]), decimalStrength(score.units()),
					score.unitsBeforeCap() > score.units(), hits
				));
			}
		}
		return result;
	}

	/**
	 * Groups term hits by formula place in one pass over the word evidence, preserving word and expansion order.
	 *
	 * @param key formula scoring breakdown for one key
	 * @param tokens expanded terms indexed by formula token and expansion
	 * @param binding preparation mapping the tokens to original words
	 * @param ids shared word ids
	 * @return term hits keyed by position in the formula's place array
	 */
	@Nonnull
	private static Map<Integer, List<PlaceTerm>> describeTerms(
		@Nonnull KeyBreakdown key, @Nonnull ExpandedTerm[][] tokens, @Nonnull FormulaBinding binding,
		@Nonnull TextMatchesIdRegistry ids
	) {
		final Map<Integer, List<PlaceTerm>> result = CollectionUtils.createHashMap(key.places().length);
		for (int token = 0; token < key.words().length; token++) {
			final int word = ids.wordId(binding, token);
			for (final WordPlaceBreakdown hit : key.words()[token].places()) {
				final List<PlaceTerm> hits = result.computeIfAbsent(
					hit.place(), ignored -> new ArrayList<>(hit.hitExpansions().length)
				);
				for (int i = 0; i < hit.hitExpansions().length; i++) {
					final int expansion = hit.hitExpansions()[i];
					hits.add(new PlaceTerm(word, tokens[token][expansion].term(), hit.hitImpacts()[i],
						expansion == hit.winner()));
				}
			}
		}
		return result;
	}

	/**
	 * Converts an exact score from fixed-point units to points.
	 *
	 * @param units strength measured in the scorer's eighths of a point
	 * @return exact decimal strength
	 */
	@Nonnull
	private static BigDecimal decimalStrength(long units) {
		return BigDecimal.valueOf(units).divide(STRENGTH_SCALE);
	}

	/**
	 * Preserves the scorer's effective float in its shortest decimal representation.
	 *
	 * @param weight effective scoring weight, null when no weight was resolved
	 * @return decimal weight, or null when no weight was resolved
	 */
	@Nullable
	private static BigDecimal decimalWeight(@Nullable Float weight) {
		return weight == null ? null : new BigDecimal(Float.toString(weight));
	}

	/**
	 * Key of a policy entry shared across copies of one source.
	 *
	 * @param source text occurrence whose matching record names the place
	 * @param place searched field and its optional composing reference
	 */
	private record PolicyPlaceKey(int source, @Nonnull Place place) { }

	/**
	 * Explanation and slot sources of one executed plan ordering, reused across its policy and page entities.
	 *
	 * @param ordering actual scorer inputs and policy
	 * @param scores explained written keys and source trees
	 * @param sources ordered source ids for each score slot
	 * @param formulaSources surviving formula identities and their participating sources in this ordering
	 */
	private record ExplainedOrdering(
		@Nonnull OrderingOccurrence ordering, @Nonnull CombinedScores scores, @Nonnull List<List<Integer>> sources,
		@Nonnull Map<FulltextFormula, Integer> formulaSources
	) { }
}
