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

import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetPass;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetUnit;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.CapOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.FirstCut;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.LiftingWork;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.OmittedTerms;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPlace;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPreparation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermExpansion;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermLift;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordInGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordVariant;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.filter.FilterConstraintPath;
import io.evitadb.core.query.filter.translator.fulltext.FulltextBudgetEvidence.StemRange;
import io.evitadb.core.query.filter.translator.fulltext.FulltextBudgetEvidence.View;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.BudgetRun;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionBatch;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionFieldView;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionPosition;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionRow;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.PreparationPlace;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.SearchExpansion;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Builds the public text matching record from the executed plan's published occurrences. */
public final class TextMatchingExplanationFactory {
	/** Puts retained inexact stems first, then favors more postings and breaks ties by term. */
	private static final Comparator<TermExpansion> INEXACT_LISTING_ORDER = Comparator
		.comparing((TermExpansion row) -> row.fate() != TermFate.KEPT)
		.thenComparing(Comparator.comparingLong(TermExpansion::documents).reversed())
		.thenComparing(TermExpansion::term);

	/** Utility class with no instances. */
	private TextMatchingExplanationFactory() {
	}

	/**
	 * Describes the executed plan's searches with the shared place and preparation lookup.
	 *
	 * @param ids registry built from the executed plan's occurrences
	 * @param filterBy normalized main filter that supplied the occurrence positions, null for a query without a filter
	 * @param locale locale of the main query, copied unchanged onto every search, or null when the query has none
	 * @param expandedTermsLimit maximum inexact rows listed per word and execution group
	 * @return text matching record describing each occurrence in its bound scopes
	 */
	@Nonnull
	public static TextMatchingExplanation create(
		@Nonnull TextMatchesIdRegistry ids,
		@Nullable FilterBy filterBy,
		@Nullable Locale locale,
		int expandedTermsLimit
	) {
		final TextMatchesOccurrences occurrences = ids.occurrences();
		final List<TextSearch> searches = new ArrayList<>(occurrences.occurrences().size());
		final boolean emptyIndexSelection = occurrences.isEmptyIndexSelection();
		for (final TextMatchesOccurrence occurrence : occurrences.occurrences()) {
			Assert.isPremiseValid(filterBy != null, "A text occurrence requires a main filter.");
			final String path = FilterConstraintPath.describe(filterBy, occurrence.positions());
			final Map<Scope, SearchOutcome> outcomes = ids.outcomesByScope(occurrence.id());
			if (emptyIndexSelection || outcomes.isEmpty()) {
				searches.add(search(
					occurrence, path, locale, null,
					emptyIndexSelection ? SearchOutcome.NO_DATA : SearchOutcome.NOT_TRANSLATED,
					null, ids, expandedTermsLimit
				));
			} else {
				for (final Map.Entry<Scope, SearchOutcome> entry : outcomes.entrySet()) {
					searches.add(search(occurrence, path, locale, entry.getKey(), entry.getValue(),
						ids.representative(occurrence.id(), entry.getKey()), ids, expandedTermsLimit));
				}
			}
		}
		return new TextMatchingExplanation(searches);
	}

	/**
	 * Builds one search of an occurrence.
	 *
	 * @param occurrence occurrence supplying the source id, text and negation
	 * @param path named path of the occurrence from the filter root
	 * @param locale locale of the main query, null when it has none
	 * @param scope owner scope of the preparation, null for the single search of an untranslated occurrence
	 * @param outcome state of the preparation in that scope
	 * @param evidence filled evidence of the selected preparation, null when unavailable
	 * @param ids registry that assigned place ids to the representative preparations of this source
	 * @param expandedTermsLimit maximum inexact rows listed per word and execution group
	 * @return search describing the occurrence in the scope
	 */
	@Nonnull
	private static TextSearch search(
		@Nonnull TextMatchesOccurrence occurrence,
		@Nonnull String path,
		@Nullable Locale locale,
		@Nullable Scope scope,
		@Nonnull SearchOutcome outcome,
		@Nullable FulltextPreparationEvidence evidence,
		@Nonnull TextMatchesIdRegistry ids,
		int expandedTermsLimit
	) {
		final List<SearchGroup> groups = evidence == null ? null : evidence.groups();
		final SearchPreparation preparation;
		if (groups == null) {
			preparation = null;
		} else {
			final List<SearchPlace> places = new ArrayList<>(evidence.places().size());
			for (final PreparationPlace place : evidence.places()) {
				final FulltextFieldKey field = place.place().key();
				places.add(new SearchPlace(ids.placeId(occurrence.id(), place.place()), place.group(), field.kind(),
					field.referenceName(), field.name(), place.skipped()));
			}
			preparation = describeExpansions(groups, places, evidence, ids, occurrence.id(), expandedTermsLimit);
		}
		return new TextSearch(
			occurrence.id(), path, occurrence.constraint().getText(), locale, scope, occurrence.negated(), outcome,
			evidence != null && outcome == SearchOutcome.MATCHES_NOTHING ? evidence.emptyReason() : null,
			preparation
		);
	}

	/**
	 * Adds expansion and budget data to the existing preparation detail.
	 * @param groups execution groups of the search
	 * @param places resolved place ids of the search
	 * @param evidence engine preparation detail including all expansion rows
	 * @param ids registry that assigned ids to this search's places
	 * @param source source id of this search
	 * @param limit maximum inexact rows listed per word and group
	 * @return preparation detail, with just its base facts when expansion capture was not requested
	 */
	@Nonnull
	private static SearchPreparation describeExpansions(
		@Nonnull List<SearchGroup> groups, @Nonnull List<SearchPlace> places,
		@Nonnull FulltextPreparationEvidence evidence, @Nonnull TextMatchesIdRegistry ids, int source, int limit
	) {
		final List<QueryWord> words = evidence.words();
		final SearchExpansion expansion = evidence.searchExpansion();
		Assert.isPremiseValid(expansion != null || !evidence.isExpansionRequested(),
			() -> "Text-matching source " + source +
				" completed preparation without its requested expansion evidence.");
		if (expansion != null) {
			final List<QueryWord> described = new ArrayList<>(words.size());
			for (final QueryWord word : words) {
				final List<WordInGroup> inGroups = new ArrayList<>(word.groups().size());
				for (final WordInGroup group : word.groups()) {
					inGroups.add(listExpansions(word.word(), group, expansion, ids, source, limit));
				}
				described.add(new QueryWord(word.word(), word.text(), word.startOffset(), word.endOffset(),
					word.unfinished(), word.parts(), inGroups));
			}
			final List<BudgetPass> passes = new ArrayList<>(expansion.budgetRuns().size());
			for (final BudgetRun run : expansion.budgetRuns()) {
				passes.add(describeBudget(run, words, source));
			}
			return new SearchPreparation(groups, places, described, passes);
		}
		return new SearchPreparation(groups, places, words, List.of());
	}

	/**
	 * Converts one word and group's expansions into a limited listing and positive omission counts.
	 * @param word original word id
	 * @param group group and part outcomes of the word
	 * @param expansion engine rows with the place of each field view, and cap counts
	 * @param ids registry that assigned this source's place ids
	 * @param source source id of the search
	 * @param limit maximum number of inexact rows in the listing
	 * @return group entry with exact rows, the listed inexact rows and the omission and cap counts
	 */
	@Nonnull
	private static WordInGroup listExpansions(
		int word, @Nonnull WordInGroup group, @Nonnull SearchExpansion expansion,
		@Nonnull TextMatchesIdRegistry ids, int source, int limit
	) {
		final List<WordVariant> variants = new ArrayList<>();
		final List<TermExpansion> listed = new ArrayList<>();
		final List<TermExpansion> inexact = new ArrayList<>();
		final List<CapOutcome> cap = new ArrayList<>();
		for (int part = 0; part < group.outcomes().size(); part++) {
			final ExpansionBatch batch =
				expansion.expansionBatches().get(new ExpansionPosition(word, group.group(), part));
			if (batch == null) {
				final WordOutcome outcome = group.outcomes().get(part);
				if (outcome != WordOutcome.CHAIN_EMPTY && outcome != WordOutcome.STOP_WORD) {
					throw new GenericEvitaInternalError(
						"No fulltext expansion batch for source " + source + ", word " + word + ", group " +
							group.group() + ", part " + part + " with outcome " + outcome + "."
					);
				}
				continue;
			}
			final int variantOffset = variants.size();
			variants.addAll(batch.variants());
			for (final ExpansionRow row : batch.rows()) {
				final List<Integer> rowPlaces = new ArrayList<>(row.views().size());
				long documents = 0;
				for (final ExpansionFieldView view : row.views()) {
					final Integer id = ids.placeId(source, view.place());
					Assert.isPremiseValid(id != null, "A fulltext expansion place has no source id.");
					rowPlaces.add(id);
					documents += view.input().postings().size();
				}
				final ExpandedTerm term = row.views().getFirst().input();
				final TermExpansion described = new TermExpansion(part, term.term(), term.exactness(), term.distance(),
					documents, rowPlaces, row.fate(), describeTermLift(row.views()),
					variantOffset + row.witnessIndex());
				(term.exactness() == FulltextTermExactness.EXACT ? listed : inexact).add(described);
			}
			for (final FulltextTermExactness leg : FulltextTermExactness.values()) {
				if (leg != FulltextTermExactness.EXACT && batch.counts().ran(leg)) {
					cap.add(new CapOutcome(part, leg, batch.counts().kept(leg), batch.counts().droppedStems(leg),
						FulltextTermExpansion.TERMS_PER_LEG));
				}
			}
		}
		inexact.sort(INEXACT_LISTING_ORDER);
		final int listedCount = Math.min(limit, inexact.size());
		listed.addAll(inexact.subList(0, listedCount));
		final Map<TermFate, Integer> counts = new EnumMap<>(TermFate.class);
		for (int i = listedCount; i < inexact.size(); i++) {
			counts.merge(inexact.get(i).fate(), 1, Integer::sum);
		}
		final List<OmittedTerms> omitted = new ArrayList<>(counts.size());
		for (final Map.Entry<TermFate, Integer> count : counts.entrySet()) {
			omitted.add(new OmittedTerms(count.getKey(), count.getValue()));
		}
		return new WordInGroup(group.group(), group.outcomes(), variants, listed, omitted, cap);
	}

	/**
	 * Totals owner cardinalities and budget charges of the row's latest lifted pass decisions.
	 * @param views original field views and the decisions of their last passes
	 * @return lift details for a composed row, or null for an own row
	 */
	@Nullable
	private static TermLift describeTermLift(@Nonnull List<ExpansionFieldView> views) {
		if (views.getFirst().place().composingReference() == null) {
			return null;
		}
		long liftedOwners = 0;
		long liftCharge = 0;
		boolean complete = true;
		boolean charged = false;
		for (final ExpansionFieldView view : views) {
			final View decision = view.decision();
			final FulltextLiftAttempt attempt = decision == null ? null : decision.lift();
			if (attempt != null) {
				charged = true;
				liftCharge += attempt.chargedCost();
			}
			if (attempt != null && decision.prepared() != null) {
				liftedOwners += attempt.uniqueOwners();
			} else {
				complete = false;
			}
		}
		return new TermLift(complete ? liftedOwners : null, charged ? liftCharge : null);
	}

	/**
	 * Summarizes one pass and translates its first cut to original query coordinates.
	 * @param run pass evidence and the word map in use for that pass
	 * @param words words in original split order
	 * @param source source id of this search
	 * @return public summary with the cut location when the pass cut a stem
	 */
	@Nonnull
	private static BudgetPass describeBudget(@Nonnull BudgetRun run, @Nonnull List<QueryWord> words, int source) {
		final FulltextBudgetEvidence pass = run.evidence();
		final BudgetUnit unit = pass.unit();
		Assert.isPremiseValid(unit != null, "A fulltext budget pass has no unit.");
		final StemRange range = pass.firstCut();
		final boolean lifted = unit == BudgetUnit.TARGET_AND_OWNER_POSTINGS;
		final List<View> views = lifted || range != null ? pass.views() : List.of();
		final LiftingWork lifting = lifted ? describeLiftingWork(views) : null;
		if (range != null) {
			final List<Integer> positions = run.originalPositions();
			Assert.isPremiseValid(range.word() >= 0 && range.word() < positions.size(),
				() -> "Invalid fulltext expansion coordinates for source " + source +
					": budget word " + range.word() + ".");
			final int original = positions.get(range.word());
			Assert.isPremiseValid(original >= 0 && original < words.size(),
				() -> "Invalid fulltext expansion coordinates for source " + source +
					": original word " + original + ".");
			final int partCount = words.get(original).parts().size() + 1;
			for (final View view : views) {
				if (view.word() == range.word() && view.batch() == range.batch() && view.view() == range.fromView()) {
					final FirstCut cut = new FirstCut(original, range.batch() / partCount, range.batch() % partCount,
						view.input().term());
					return new BudgetPass(unit, pass.limit(), pass.reserved(), pass.stop(), cut, lifting);
				}
			}
			throw new GenericEvitaInternalError("The first cut fulltext stem has no view in the budget pass.");
		}
		return new BudgetPass(unit, pass.limit(), pass.reserved(), pass.stop(), null, lifting);
	}

	/**
	 * Totals the reads and memo hits performed during one pass in the lifted budget unit.
	 * @param views decisions in the pass, including refused attempts and views never handed to a lifter
	 * @return work counted only during lifting in this pass
	 */
	@Nonnull
	private static LiftingWork describeLiftingWork(@Nonnull List<View> views) {
		int attempts = 0;
		int reused = 0;
		long targetsRead = 0;
		long ownerLookups = 0;
		long ownerPostings = 0;
		for (final View view : views) {
			final FulltextLiftAttempt attempt = view.lift();
			if (attempt != null) {
				attempts++;
				if (attempt.memoHit()) {
					reused++;
				}
				targetsRead += attempt.targetsRead();
				ownerLookups += attempt.ownerLookups();
				ownerPostings += attempt.ownerPostings();
			}
		}
		return new LiftingWork(attempts, reused, targetsRead, ownerLookups, ownerPostings);
	}
}
