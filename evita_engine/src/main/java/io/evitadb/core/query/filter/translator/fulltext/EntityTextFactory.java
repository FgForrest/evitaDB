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
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.CutTerm;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.SourceWord;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextPlace;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSource;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SkipReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.filter.FilterConstraintPath;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionBatch;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionFieldView;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionPosition;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionRow;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.PreparationPlace;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.SearchExpansion;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence.Role;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.Binding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Reads the index evidence of the executed text searches for one named entity. */
public final class EntityTextFactory {

	/** Utility class with no instances. */
	private EntityTextFactory() {
	}

	/**
	 * Describes each summary source in the query without computing formulas or fetching entities.
	 *
	 * @param occurrences text searches and bindings from the executed plan
	 * @param queryContext context of the executed query
	 * @param primaryKey key to look up in the index
	 * @param scope scope in which the entity exists
	 * @return text sources in occurrence id order
	 */
	@Nonnull
	public static List<TextSource> explain(
		@Nonnull TextMatchesOccurrences occurrences, @Nonnull QueryPlanningContext queryContext,
		int primaryKey, @Nonnull Scope scope
	) {
		final FilterBy filterBy = queryContext.getFilterBy();
		final List<TextSource> sources = new ArrayList<>(occurrences.occurrences().size());
		for (final TextMatchesOccurrence occurrence : occurrences.occurrences()) {
			if (occurrence.role() != Role.SUMMARY_SOURCE) {
				continue;
			}
			Assert.isPremiseValid(
				filterBy != null,
				() -> "Key #" + primaryKey + " text source " + occurrence.id() + " requires a main filter."
			);
			final String path = FilterConstraintPath.describe(filterBy, occurrence.positions());
			sources.add(explainTextOccurrence(
				occurrence, path, occurrences.bindings(occurrence.id()), queryContext, primaryKey, scope
			));
		}
		return List.copyOf(sources);
	}

	/**
	 * Describes the union of the occurrence's formulas in the key's scope by one of them: the first formula that
	 * matches the key, else the first nonempty one, else the first empty one. Text reached through a reference route,
	 * or with no binding in the key's scope, is not evaluated.
	 *
	 * @param occurrence text search to describe
	 * @param path rendered position of the search in the filter
	 * @param bindings executed bindings of the occurrence
	 * @param queryContext context of the executed query
	 * @param primaryKey key to look up in the index
	 * @param scope scope in which the entity exists
	 * @return the selected formula's status and evidence, or its status alone when no preparation evidence was
	 *         recorded
	 */
	@Nonnull
	private static TextSource explainTextOccurrence(
		@Nonnull TextMatchesOccurrence occurrence, @Nonnull String path, @Nonnull List<Binding> bindings,
		@Nonnull QueryPlanningContext queryContext, int primaryKey, @Nonnull Scope scope
	) {
		final int source = occurrence.id();
		final String text = occurrence.constraint().getText();
		TextSourceStatus status = TextSourceStatus.NOT_EVALUATED;
		FulltextPreparationEvidence evidence = FulltextPreparationEvidence.UNAVAILABLE;
		FulltextTermExactness[] classes = null;
		if (occurrence.route().isEmpty()) {
			for (final Binding binding : bindings) {
				if (binding.scope() != scope) {
					continue;
				}
				if (!(binding instanceof ScopeBinding scoped)) {
					throw new GenericEvitaInternalError(
						"Key #" + primaryKey + " own-text source " + source +
							" has a reference binding in scope " + scope + "."
					);
				}
				Assert.isPremiseValid(
					!scoped.formulas().isEmpty(),
					() -> "Key #" + primaryKey + " text source " + source + " has an empty binding in " + scope + "."
				);
				final List<FulltextPreparationEvidence> preparations = scoped.preparations();
				for (int i = 0; i < scoped.formulas().size(); i++) {
					final Formula formula = scoped.formulas().get(i);
					if (formula == EmptyFormula.INSTANCE) {
						if (status == TextSourceStatus.NOT_EVALUATED) {
							status = TextSourceStatus.MATCHES_NOTHING;
							evidence = preparationAt(preparations, i);
						}
						continue;
					}
					if (!(formula instanceof FulltextFormula fulltext)) {
						throw new GenericEvitaInternalError(
							"Key #" + primaryKey + " own-text source " + source +
								" has an unexpected formula in scope " + scope + ": " + formula.getClass().getName()
						);
					}
					final FulltextTermExactness[] hits = fulltext.getWordClasses(primaryKey);
					final boolean matched = Arrays.stream(hits).noneMatch(Objects::isNull);
					if (status != TextSourceStatus.MATCHED && (matched || classes == null)) {
						status = matched ? TextSourceStatus.MATCHED : TextSourceStatus.WORDS_MISSING;
						classes = hits;
						evidence = preparationAt(preparations, i);
					}
				}
			}
		}

		if (evidence == FulltextPreparationEvidence.UNAVAILABLE) {
			return new TextSource(source, path, text, status, null, List.of(), List.of());
		}
		return new TextSource(
			source, path, text, status, status == TextSourceStatus.MATCHES_NOTHING ? evidence.emptyReason() : null,
			classes == null ? List.of() : readSourceWords(evidence, classes, primaryKey, source),
			status == TextSourceStatus.MATCHED ? List.of() :
				findOutdatedTextPlaces(evidence, queryContext, primaryKey, source, scope)
		);
	}

	/**
	 * Reads the preparation of a bound formula, treating a binding without recorded preparations as unavailable.
	 *
	 * @param preparations evidence aligned with the binding's formulas, or empty when none was recorded
	 * @param index position of the formula in the binding
	 * @return the formula's preparation, or {@link FulltextPreparationEvidence#UNAVAILABLE} when none was recorded
	 */
	@Nonnull
	private static FulltextPreparationEvidence preparationAt(
		@Nonnull List<FulltextPreparationEvidence> preparations, int index
	) {
		return preparations.isEmpty() ? FulltextPreparationEvidence.UNAVAILABLE : preparations.get(index);
	}

	/**
	 * Associates the formula's retained classes with the original words and looks up cut terms for missing words.
	 *
	 * @param evidence preparation that produced the describing formula
	 * @param classes matching classes in retained token order
	 * @param primaryKey key to look up in the cut postings
	 * @param source occurrence id used in premise failures
	 * @return retained words in original word order
	 */
	@Nonnull
	private static List<SourceWord> readSourceWords(
		@Nonnull FulltextPreparationEvidence evidence, @Nonnull FulltextTermExactness[] classes,
		int primaryKey, int source
	) {
		final List<Integer> positions = evidence.originalWordByCompactedIndex();
		Assert.isPremiseValid(
			positions.size() == classes.length,
			() -> "Key #" + primaryKey + " text source " + source + " has " + classes.length +
				" formula words but " + positions.size() + " recorded word positions."
		);
		final SearchExpansion expansion = evidence.searchExpansion();
		Assert.isPremiseValid(
			expansion != null,
			() -> "Key #" + primaryKey + " text source " + source + " is missing its expansion records."
		);
		final List<SourceWord> words = new ArrayList<>(classes.length);
		for (int i = 0; i < classes.length; i++) {
			final int word = positions.get(i);
			Assert.isPremiseValid(
				word >= 0 && word < evidence.words().size() && (i == 0 || word > positions.get(i - 1)),
				() -> "Key #" + primaryKey + " text source " + source + " has an invalid word position " + word + "."
			);
			final FulltextTermExactness kind = classes[i];
			words.add(new SourceWord(
				word, evidence.words().get(word).text(), kind,
				kind == null ? findCutTerms(expansion, primaryKey, word) : List.of()
			));
		}
		return words;
	}

	/**
	 * Finds distinct removed expansions that hold the entity in group, part and row order.
	 *
	 * @param expansion recorded expansion batches
	 * @param primaryKey key to look up in each removed row
	 * @param word original word id
	 * @return cut terms in first encounter order
	 */
	@Nonnull
	private static List<CutTerm> findCutTerms(@Nonnull SearchExpansion expansion, int primaryKey, int word) {
		final List<Map.Entry<ExpansionPosition, ExpansionBatch>> batches = expansion.expansionBatches().entrySet()
			.stream().filter(entry -> entry.getKey().word() == word)
			.sorted(Map.Entry.comparingByKey(
				Comparator.comparingInt(ExpansionPosition::group).thenComparingInt(ExpansionPosition::part)
			))
			.toList();
		final Set<CutTerm> terms = CollectionUtils.createLinkedHashSet(batches.size());
		for (final Map.Entry<ExpansionPosition, ExpansionBatch> batch : batches) {
			for (final ExpansionRow row : batch.getValue().rows()) {
				if (row.fate() == TermFate.KEPT) {
					continue;
				}
				for (final ExpansionFieldView view : row.views()) {
					if (holdsOwnerKey(view, primaryKey)) {
						final ExpandedTerm term = view.input();
						terms.add(new CutTerm(
							batch.getKey().part(), term.term(), term.exactness(), term.distance(), row.fate()
						));
						break;
					}
				}
			}
		}
		return List.copyOf(terms);
	}

	/**
	 * Looks up an owner key in the field view, using only lifted postings for composed text.
	 *
	 * @param view field view before and, when available, after lifting
	 * @param primaryKey owner key to look up
	 * @return whether the view holds the owner key
	 */
	private static boolean holdsOwnerKey(@Nonnull ExpansionFieldView view, int primaryKey) {
		if (view.place().composingReference() == null) {
			return view.input().postings().contains(primaryKey);
		}
		final FulltextBudgetEvidence.View decision = view.decision();
		final ExpandedTerm prepared = decision == null ? null : decision.prepared();
		return prepared != null && prepared.postings().contains(primaryKey);
	}

	/**
	 * Reads indexed-value presence for own places holding text from an outdated generation. Searches skip these places
	 * until they are rebuilt.
	 *
	 * @param evidence preparation with its skipped places
	 * @param queryContext context of the executed query
	 * @param primaryKey key whose indexed text is checked
	 * @param source occurrence id used in premise failures
	 * @param scope scope in which the entity exists
	 * @return distinct outdated own places that hold indexed values for the key
	 */
	@Nonnull
	private static List<TextPlace> findOutdatedTextPlaces(
		@Nonnull FulltextPreparationEvidence evidence, @Nonnull QueryPlanningContext queryContext,
		int primaryKey, int source, @Nonnull Scope scope
	) {
		final Set<TextPlace> places = CollectionUtils.createLinkedHashSet(evidence.places().size());
		for (final PreparationPlace place : evidence.places()) {
			if (place.skipped() != SkipReason.OUTDATED || place.place().composingReference() != null) {
				continue;
			}
			final Locale locale = queryContext.getLocale();
			final GlobalEntityIndex global = queryContext.getGlobalEntityIndexIfExists(scope).orElse(null);
			Assert.isPremiseValid(
				global != null && locale != null,
				() -> "Key #" + primaryKey + " text source " + source + " needs a scope index and locale in " + scope
			);
			final FulltextIndex index = global.getFulltextIndex(locale);
			Assert.isPremiseValid(
				index != null,
				() -> "Key #" + primaryKey + " text source " + source + " has no fulltext index in " + scope +
					" for " + locale + "."
			);
			final FulltextFieldKey key = place.place().key();
			final int fieldId = index.getFieldId(key);
			Assert.isPremiseValid(
				fieldId != FulltextIndex.UNKNOWN_FIELD_ID,
				() -> "Key #" + primaryKey + " text source " + source + " has an unknown outdated field " + key + "."
			);
			if (index.hasIndexedValue(fieldId, primaryKey)) {
				places.add(new TextPlace(key.kind(), key.referenceName(), key.name()));
			}
		}
		return List.copyOf(places);
	}
}
