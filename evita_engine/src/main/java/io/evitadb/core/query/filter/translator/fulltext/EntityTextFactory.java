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
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.CutTerm;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.OmittedTargets;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.PlaceText;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.SourceWord;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextPlace;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSource;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SkipReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.VariantLane;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordVariant;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.core.query.QueryExecutionContext;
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
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.fulltext.FulltextFieldDefinition;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.SearchableTextExtractor;
import io.evitadb.index.fulltext.SearchableTextExtractor.ExtractionMode;
import io.evitadb.index.fulltext.analysis.CompiledFulltextAnalyzer;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.evitadb.api.query.QueryConstraints.associatedDataContent;
import static io.evitadb.api.query.QueryConstraints.attributeContent;
import static io.evitadb.api.query.QueryConstraints.entityFetch;
import static io.evitadb.api.query.QueryConstraints.referenceContent;
import static io.evitadb.api.query.QueryConstraints.referenceContentWithAttributes;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.MAX_TARGETS_PER_REFERENCE;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.MAX_TERMS_PER_PLACE;
import static io.evitadb.index.fulltext.SearchableTextExtractor.collectUnion;
import static io.evitadb.index.fulltext.SearchableTextExtractor.distinctValues;
import static io.evitadb.index.fulltext.SearchableTextExtractor.resolveTextExpression;

/**
 * Reads the executed searches' index evidence for a named key. If a word misses the key, fetches the owner when
 * indexed own text or composing references need reading and fetches a capped set of targets holding indexed text.
 */
public final class EntityTextFactory {

	/** Utility class with no instances. */
	private EntityTextFactory() {
	}

	/**
	 * Describes each summary source without computing formulas. Missing words of a key in the query locale may
	 * compare indexed text from one owner fetch and from the first targets with indexed text per composing reference.
	 *
	 * @param occurrences text searches and bindings from the executed plan
	 * @param queryContext context of the executed query
	 * @param executionContext root execution context for direct entity reads
	 * @param primaryKey key to look up in the index
	 * @param scope scope in which the entity exists
	 * @param localeAvailable whether the key has values in the query locale, or the query has no locale
	 * @return text sources in occurrence id order
	 */
	@Nonnull
	public static List<TextSource> explain(
		@Nonnull TextMatchesOccurrences occurrences, @Nonnull QueryPlanningContext queryContext,
		@Nonnull QueryExecutionContext executionContext, int primaryKey, @Nonnull Scope scope, boolean localeAvailable
	) {
		final FilterBy filterBy = queryContext.getFilterBy();
		final List<TextSource> sources = new ArrayList<>(occurrences.occurrences().size());
		final Map<Integer, FulltextPreparationEvidence> comparisons =
			CollectionUtils.createLinkedHashMap(occurrences.occurrences().size());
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
				occurrence, path, occurrences.bindings(occurrence.id()), queryContext, primaryKey, scope, comparisons
			));
		}
		if (localeAvailable && !comparisons.isEmpty()) {
			new StoredTextComparison(queryContext, executionContext, primaryKey, scope)
				.compareStoredText(sources, comparisons);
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
	 * @param comparisons destination for preparations of sources with missing words
	 * @return the selected formula's status and evidence, or its status alone when no preparation evidence was
	 *         recorded
	 */
	@Nonnull
	private static TextSource explainTextOccurrence(
		@Nonnull TextMatchesOccurrence occurrence, @Nonnull String path, @Nonnull List<Binding> bindings,
		@Nonnull QueryPlanningContext queryContext, int primaryKey, @Nonnull Scope scope,
		@Nonnull Map<Integer, FulltextPreparationEvidence> comparisons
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
		if (status == TextSourceStatus.WORDS_MISSING) {
			comparisons.put(source, evidence);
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
				kind == null ? findCutTerms(expansion, primaryKey, word) : List.of(), List.of(), List.of()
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
				places.add(new TextPlace(key.kind(), key.referenceName(), key.name(), null));
			}
		}
		return List.copyOf(places);
	}

	/**
	 * One place resolved against the snapshot index of the collection that owns its text.
	 *
	 * @param evidence place and expansion group in the describing source
	 * @param schema schema declaring the field
	 * @param scope scope whose index was searched
	 * @param global global index that owns the locale's fulltext index
	 * @param index locale's fulltext index
	 * @param fieldId id of the generation recorded by the search
	 * @param analyzer compiled analyzer for a current generation, null for an outdated place
	 */
	private record IndexedComparisonField(
		@Nonnull PreparationPlace evidence, @Nonnull EntitySchemaContract schema, @Nonnull Scope scope,
		@Nonnull GlobalEntityIndex global, @Nonnull FulltextIndex index, int fieldId,
		@Nullable CompiledFulltextAnalyzer analyzer
	) {
		/**
		 * Returns the key of the field in the fulltext index of the collection that owns its text.
		 *
		 * @return the indexed field's key
		 */
		@Nonnull
		private FulltextFieldKey key() {
			return this.evidence.place().key();
		}

		/**
		 * Tells whether the field, in the generation the search recorded, holds indexed text for an entity.
		 *
		 * @param primaryKey primary key of the owner or target in the collection that owns the field
		 * @return true when the field holds indexed text for the entity
		 */
		private boolean holdsText(int primaryKey) {
			return this.index.hasIndexedValue(this.fieldId, primaryKey);
		}

		/**
		 * Returns the display identity without the entity contributing the text.
		 *
		 * @return own or composed field label components
		 */
		@Nonnull
		private TextPlace textLabel() {
			final FulltextFieldKey key = this.key();
			return new TextPlace(
				key.kind(), key.referenceName(), key.name(), this.evidence.place().composingReference()
			);
		}
	}

	/**
	 * A current place holding text for an owner or a selected target.
	 *
	 * @param field indexed place and expansion group
	 * @param target primary key of the contributing target, null for own text
	 */
	private record StoredComparisonPlace(@Nonnull IndexedComparisonField field, @Nullable Integer target) {
	}

	/**
	 * Accumulates comparison evidence in source order before any terms are ranked.
	 *
	 * @param places own places followed by selected composed places
	 * @param composed current and outdated places grouped by composing reference
	 * @param omitted counts of eligible targets beyond the cap, in reference order
	 * @param outdated places that hold text in a skipped generation
	 */
	private record StoredTextSourcePlan(
		@Nonnull List<StoredComparisonPlace> places, @Nonnull Map<String, List<IndexedComparisonField>> composed,
		@Nonnull List<OmittedTargets> omitted, @Nonnull Set<TextPlace> outdated
	) {
	}

	/** Plans the reads and holds the analyzed terms for one explained primary key. */
	private static final class StoredTextComparison {

		/** Snapshot used to resolve the places and their analyzer settings. */
		private final QueryPlanningContext queryContext;
		/** Root execution context, which reads the owner and selected targets. */
		private final QueryExecutionContext executionContext;
		/** Entity whose missing words are being described. */
		private final EntityReference owner;
		/** Scope in which the owner exists. */
		private final Scope ownerScope;
		/** Locale used by all compared places. */
		@Nullable private final Locale locale;
		/** Analyzed terms shared by sources and words, keyed by the entity and its field. */
		private final Map<EntityReference, Map<FulltextFieldKey, List<String>>> terms =
			CollectionUtils.createHashMap(8);

		/**
		 * Creates a memo for one named entity.
		 *
		 * @param queryContext context of the executed query
		 * @param executionContext root execution context for direct entity reads
		 * @param primaryKey explained primary key
		 * @param ownerScope scope in which the named entity exists
		 */
		private StoredTextComparison(
			@Nonnull QueryPlanningContext queryContext, @Nonnull QueryExecutionContext executionContext,
			int primaryKey, @Nonnull Scope ownerScope
		) {
			this.queryContext = queryContext;
			this.executionContext = executionContext;
			this.owner = new EntityReference(queryContext.getSchema().getName(), primaryKey);
			this.ownerScope = ownerScope;
			this.locale = queryContext.getLocale();
		}

		/**
		 * Unions owner requirements, selects targets across all missing-word sources, and adds ranked terms to each
		 * source after reading every selected entity once.
		 *
		 * @param sources ordered source records to enrich
		 * @param comparisons preparations of sources with a missing word
		 */
		private void compareStoredText(
			@Nonnull List<TextSource> sources, @Nonnull Map<Integer, FulltextPreparationEvidence> comparisons
		) {
			final Map<Integer, StoredTextSourcePlan> plans = CollectionUtils.createLinkedHashMap(comparisons.size());
			final Map<FulltextFieldKey, IndexedComparisonField> ownerFields = CollectionUtils.createLinkedHashMap(8);
			final Map<String, Set<IndexedComparisonField>> composedFields = CollectionUtils.createLinkedHashMap(4);
			for (final TextSource source : sources) {
				final FulltextPreparationEvidence evidence = comparisons.get(source.source());
				if (evidence != null) {
					plans.put(source.source(), this.planStoredText(source, evidence, ownerFields, composedFields));
				}
			}
			if (ownerFields.isEmpty() && composedFields.isEmpty()) {
				return;
			}
			IndexedComparisonField ownerWitness = ownerFields.isEmpty() ? null : ownerFields.values().iterator().next();
			for (final Map.Entry<String, Set<IndexedComparisonField>> entry : composedFields.entrySet()) {
				if (ownerWitness == null) {
					ownerWitness = entry.getValue().iterator().next();
				}
				this.includeSelfReferenceFields(entry.getKey(), entry.getValue(), ownerFields);
			}
			final SealedEntity entity = this.readComparedEntity(
				this.owner, this.ownerScope, Objects.requireNonNull(ownerWitness), ownerFields.keySet(),
				composedFields.keySet()
			);
			final Map<String, int[]> referencedKeys = CollectionUtils.createLinkedHashMap(composedFields.size());
			final Map<String, Set<Integer>> selected = CollectionUtils.createHashMap(composedFields.size());
			for (final Map.Entry<String, Set<IndexedComparisonField>> entry : composedFields.entrySet()) {
				final String reference = entry.getKey();
				final int[] keys = referencedKeysForComparison(entity.getReferences(reference));
				referencedKeys.put(reference, keys);
				selected.put(reference, selectComparedTargets(keys, entry.getValue()));
			}

			final Map<EntityReference, Map<FulltextFieldKey, IndexedComparisonField>> targetFields =
				CollectionUtils.createLinkedHashMap(selected.size() * MAX_TARGETS_PER_REFERENCE);
			for (final StoredTextSourcePlan plan : plans.values()) {
				for (final Map.Entry<String, List<IndexedComparisonField>> entry : plan.composed().entrySet()) {
					final String reference = entry.getKey();
					final int[] keys = referencedKeys.get(reference);
					final int omitted = this.compareReferenceTargets(
						plan, entry.getValue(), keys, selected.get(reference), targetFields
					);
					if (omitted > 0) {
						plan.omitted().add(new OmittedTargets(reference, omitted));
					}
				}
			}

			// A self-reference shares the owner's fetch and may contribute fields selected only through composition.
			final Map<FulltextFieldKey, IndexedComparisonField> ownRead = CollectionUtils.createLinkedHashMap(8);
			for (final StoredTextSourcePlan plan : plans.values()) {
				for (final StoredComparisonPlace place : plan.places()) {
					if (place.target() == null) {
						ownRead.putIfAbsent(place.field().key(), place.field());
					}
				}
			}
			final Map<FulltextFieldKey, IndexedComparisonField> self = targetFields.remove(this.owner);
			if (self != null) {
				ownRead.putAll(self);
			}
			this.readComparedTerms(this.owner, entity, ownRead);
			for (final Map.Entry<EntityReference, Map<FulltextFieldKey, IndexedComparisonField>> target :
				targetFields.entrySet()) {
				final Map<FulltextFieldKey, IndexedComparisonField> fields = target.getValue();
				final IndexedComparisonField witness = fields.values().iterator().next();
				final SealedEntity body = this.readComparedEntity(
					target.getKey(), witness.scope(), witness, fields.keySet(), Set.of()
				);
				this.readComparedTerms(target.getKey(), body, fields);
			}
			for (int i = 0; i < sources.size(); i++) {
				final TextSource source = sources.get(i);
				final StoredTextSourcePlan plan = plans.get(source.source());
				if (plan != null) {
					sources.set(i, this.compareStoredWords(source, comparisons.get(source.source()), plan));
				}
			}
		}

		/**
		 * Resolves the fields a source could compare and gathers the owner fetch requirements.
		 *
		 * @param source search details from index evidence
		 * @param evidence preparation in the owner's scope
		 * @param ownerFields union of current own fields holding text
		 * @param composedFields union of current and outdated fields per composing reference
		 * @return ordered places for this source, with composed targets still to be selected
		 */
		@Nonnull
		private StoredTextSourcePlan planStoredText(
			@Nonnull TextSource source, @Nonnull FulltextPreparationEvidence evidence,
			@Nonnull Map<FulltextFieldKey, IndexedComparisonField> ownerFields,
			@Nonnull Map<String, Set<IndexedComparisonField>> composedFields
		) {
			final List<StoredComparisonPlace> places = new ArrayList<>(evidence.places().size());
			final Set<FulltextFieldKey> own = CollectionUtils.createHashSet(evidence.places().size());
			final Map<String, List<IndexedComparisonField>> composed = CollectionUtils.createLinkedHashMap(4);
			final Set<TextPlace> outdated = CollectionUtils.createLinkedHashSet(evidence.places().size());
			outdated.addAll(source.outdatedPlaces());
			for (final PreparationPlace place : evidence.places()) {
				final String through = place.place().composingReference();
				final FulltextFieldKey key = place.place().key();
				if (through == null) {
					if (place.skipped() == null && own.add(key)) {
						final IndexedComparisonField field =
							this.comparisonField(place, this.owner.type(), this.ownerScope);
						if (field.holdsText(this.owner.primaryKey())) {
							ownerFields.putIfAbsent(key, field);
							places.add(new StoredComparisonPlace(field, null));
						}
					}
				} else if (place.skipped() == null || place.skipped() == SkipReason.OUTDATED) {
					final List<SearchGroup> groups = evidence.groups();
					final SearchGroup group = groups == null ? null : groups.get(place.group());
					if (group == null || !through.equals(group.through()) || group.targetScope() == null) {
						throw this.storedTextFailure(this.owner, this.ownerScope, place, "missing its target scope");
					}
					final String type = this.queryContext.getSchema()
						.getReferenceOrThrowException(through).getReferencedEntityType();
					final IndexedComparisonField field =
						this.comparisonField(place, type, group.targetScope());
					composed.computeIfAbsent(through, ignored -> new ArrayList<>(4)).add(field);
					composedFields.computeIfAbsent(through, ignored -> CollectionUtils.createLinkedHashSet(4))
						.add(field);
				}
			}
			return new StoredTextSourcePlan(places, composed, new ArrayList<>(composed.size()), outdated);
		}

		/**
		 * Resolves a field in the scope that the search consulted and checks any current generation.
		 *
		 * @param place recorded place to resolve
		 * @param type collection holding the place
		 * @param scope scope holding its field
		 * @return the indexed field and analyzer, or an index-only view for an outdated place
		 */
		@Nonnull
		private IndexedComparisonField comparisonField(
			@Nonnull PreparationPlace place, @Nonnull String type, @Nonnull Scope scope
		) {
			if (this.locale == null) {
				throw this.storedTextFailure(this.owner, scope, place, "missing the query locale");
			}
			final GlobalEntityIndex global = (place.place().composingReference() == null ?
				this.queryContext.getGlobalEntityIndexIfExists(scope) :
				this.queryContext.getGlobalEntityIndexIfExists(type, scope)).orElse(null);
			final FulltextIndex index = global == null ? null : global.getFulltextIndex(this.locale);
			final FulltextFieldKey key = place.place().key();
			final int id = index == null ? FulltextIndex.UNKNOWN_FIELD_ID : index.getFieldId(key);
			if (id == FulltextIndex.UNKNOWN_FIELD_ID) {
				throw this.storedTextFailure(this.owner, scope, place, "unknown field in " + type);
			}
			final EntitySchemaContract schema = this.queryContext.getSchema(type);
			final CompiledFulltextAnalyzer analyzer;
			if (place.skipped() == null) {
				final FulltextFieldDefinition definition = FulltextFieldDefinition.resolve(schema, key);
				analyzer = this.queryContext.getFulltextAnalyzerRegistry().getCompiledAnalyzer(
					this.queryContext.getCatalogSchema(), definition.analyzer(), this.locale
				);
				if (!index.isFieldCurrent(id, analyzer.fingerprint().index(), definition.lengthPivot())) {
					throw this.storedTextFailure(this.owner, scope, place, "current generation disagrees in " + type);
				}
			} else {
				analyzer = null;
			}
			return new IndexedComparisonField(place, schema, scope, global, index, id, analyzer);
		}

		/**
		 * Includes fields the owner's own body could contribute through an indexed self-reference.
		 * The owner's target keys are available only from this same fetch, so these fields are requested before
		 * applying the target cap. A field requested only for the self target goes unused when that target falls
		 * beyond the cap and no other comparison needs the field. Per owner fetch, if no entity attributes were
		 * otherwise requested, the extra projection can read up to two attribute parts (global and query locale);
		 * each added associated data name can read one part for each stored global or query-locale key. Reference
		 * attributes read no extra part, but they widen the decoded coverage of the one reference part the owner
		 * fetch reads anyway, so a cached copy decoded with narrower coverage may not serve it.
		 *
		 * @param reference name of the composing reference
		 * @param fields current and outdated fields of that reference's target
		 * @param ownerFields union of fields to request in the owner's fetch
		 */
		private void includeSelfReferenceFields(
			@Nonnull String reference, @Nonnull Collection<IndexedComparisonField> fields,
			@Nonnull Map<FulltextFieldKey, IndexedComparisonField> ownerFields
		) {
			final EntitySchemaContract schema = this.queryContext.getSchema();
			final ReferenceSchemaContract declaration = schema.getReferenceOrThrowException(reference);
			if (!this.owner.type().equals(declaration.getReferencedEntityType()) ||
				!this.hasIndexedSelfReference(schema, declaration)) {
				return;
			}
			for (final IndexedComparisonField field : fields) {
				if (field.analyzer() != null && field.scope() == this.ownerScope &&
					field.holdsText(this.owner.primaryKey())) {
					ownerFields.putIfAbsent(field.key(), field);
				}
			}
		}

		/**
		 * Checks the incoming partitions for an owner that references itself.
		 *
		 * @param schema owner schema
		 * @param reference declared composing reference back to the owner collection
		 * @return whether the owner's key is in any partition for itself as a target
		 */
		private boolean hasIndexedSelfReference(
			@Nonnull EntitySchemaContract schema, @Nonnull ReferenceSchemaContract reference
		) {
			final int ownerKey = this.owner.primaryKey();
			for (final ReferencePartition partition : this.queryContext.resolvePartitionsOfTargetForRead(
				schema, reference, this.ownerScope, ownerKey
			)) {
				if (partition.getAllPrimaryKeys().contains(ownerKey)) {
					return true;
				}
			}
			return false;
		}

		/**
		 * Extracts distinct existing target keys in signed ascending order.
		 *
		 * @param references fetched references of one composing name
		 * @return sorted primary keys, including zero and negative keys
		 */
		@Nonnull
		private static int[] referencedKeysForComparison(@Nonnull Collection<ReferenceContract> references) {
			final Set<Integer> distinct = CollectionUtils.createHashSet(references.size());
			final int[] keys = new int[references.size()];
			int count = 0;
			for (final ReferenceContract reference : references) {
				if (reference.exists() && distinct.add(reference.getReferencedPrimaryKey())) {
					keys[count++] = reference.getReferencedPrimaryKey();
				}
			}
			Arrays.sort(keys, 0, count);
			return Arrays.copyOf(keys, count);
		}

		/**
		 * Admits the first targets with current indexed text anywhere in the compared sources of one reference.
		 *
		 * @param keys signed ascending target primary keys
		 * @param fields union of compared fields for the reference
		 * @return admitted targets, up to the per-reference cap
		 */
		@Nonnull
		private static Set<Integer> selectComparedTargets(
			@Nonnull int[] keys, @Nonnull Collection<IndexedComparisonField> fields
		) {
			final Set<Integer> selected = CollectionUtils.createHashSet(MAX_TARGETS_PER_REFERENCE);
			for (final int key : keys) {
				for (final IndexedComparisonField field : fields) {
					if (field.analyzer() != null && field.holdsText(key)) {
						selected.add(key);
						break;
					}
				}
				if (selected.size() == MAX_TARGETS_PER_REFERENCE) {
					break;
				}
			}
			return selected;
		}

		/**
		 * Adds composed places and plans target content for one source. Outdated fields use only a presence check.
		 *
		 * @param plan ordered comparison output of this source
		 * @param fields this source's places for one composing reference
		 * @param keys all target primary keys of the reference in signed ascending order
		 * @param selected targets admitted for the reference across sources
		 * @param targetFields union of the fields to read per admitted entity
		 * @return number of additional targets that have current indexed text in this source
		 */
		private int compareReferenceTargets(
			@Nonnull StoredTextSourcePlan plan, @Nonnull List<IndexedComparisonField> fields, @Nonnull int[] keys,
			@Nonnull Set<Integer> selected,
			@Nonnull Map<EntityReference, Map<FulltextFieldKey, IndexedComparisonField>> targetFields
		) {
			final List<IndexedComparisonField> current = new ArrayList<>(fields.size());
			for (final IndexedComparisonField field : fields) {
				if (field.analyzer() != null) {
					current.add(field);
				} else {
					for (final int key : keys) {
						if (field.holdsText(key)) {
							plan.outdated().add(field.textLabel());
							break;
						}
					}
				}
			}
			int omitted = 0;
			if (!current.isEmpty()) {
				for (final int key : keys) {
					final boolean compare = selected.contains(key);
					for (final IndexedComparisonField field : current) {
						if (!field.holdsText(key)) {
							continue;
						}
						if (!compare) {
							omitted++;
							break;
						}
						plan.places().add(new StoredComparisonPlace(field, key));
						final EntityReference target = new EntityReference(field.schema().getName(), key);
						targetFields.computeIfAbsent(target, ignored -> CollectionUtils.createLinkedHashMap(4))
							.putIfAbsent(field.key(), field);
					}
				}
			}
			return omitted;
		}

		/**
		 * Fetches one entity with only the fields and references required by its comparisons.
		 *
		 * @param identity entity to read
		 * @param scope scope in which that entity was found
		 * @param witness place requiring the fetch, used in premise failures
		 * @param fields fields to read on the entity
		 * @param references composing references whose targets must be read from the owner
		 * @return fetched body and requested references
		 */
		@Nonnull
		private SealedEntity readComparedEntity(
			@Nonnull EntityReference identity, @Nonnull Scope scope, @Nonnull IndexedComparisonField witness,
			@Nonnull Set<FulltextFieldKey> fields, @Nonnull Set<String> references
		) {
			return this.executionContext.fetchEntity(
				identity.type(), identity.primaryKey(), comparedContent(fields, references)
			).orElseThrow(() -> this.storedTextFailure(
				identity, scope, witness.evidence(), "entity fetch returned empty"
			));
		}

		/**
		 * Builds the projection for a fetch, merging a reference's selected attributes and composing keys.
		 *
		 * @param fields indexed fields whose values the fetch must return
		 * @param references composing references whose keys the fetch must return
		 * @return fetch with no nested entity reads
		 */
		@Nonnull
		private static EntityFetch comparedContent(
			@Nonnull Set<FulltextFieldKey> fields, @Nonnull Set<String> references
		) {
			final List<String> attributes = new ArrayList<>(fields.size());
			final List<String> associatedData = new ArrayList<>(fields.size());
			final Map<String, List<String>> referenceAttributes =
				CollectionUtils.createLinkedHashMap(references.size());
			for (final String reference : references) {
				referenceAttributes.put(reference, new ArrayList<>(0));
			}
			for (final FulltextFieldKey field : fields) {
				switch (field.kind()) {
					case ATTRIBUTE -> attributes.add(field.name());
					case ASSOCIATED_DATA -> associatedData.add(field.name());
					case REFERENCE_ATTRIBUTE -> referenceAttributes
						.computeIfAbsent(field.referenceName(), ignored -> new ArrayList<>(2)).add(field.name());
				}
			}
			final List<EntityContentRequire> requirements = new ArrayList<>(referenceAttributes.size() + 2);
			if (!attributes.isEmpty()) {
				requirements.add(attributeContent(attributes.toArray(String[]::new)));
			}
			if (!associatedData.isEmpty()) {
				requirements.add(associatedDataContent(associatedData.toArray(String[]::new)));
			}
			for (final Map.Entry<String, List<String>> reference : referenceAttributes.entrySet()) {
				requirements.add(reference.getValue().isEmpty() ? referenceContent(reference.getKey()) :
					referenceContentWithAttributes(reference.getKey(), reference.getValue().toArray(String[]::new)));
			}
			return entityFetch(requirements.toArray(EntityContentRequire[]::new));
		}

		/**
		 * Analyzes each required field once and memoizes its distinct terms in token emission order.
		 *
		 * @param identity entity whose fields are being analyzed
		 * @param entity fetched projection of the entity
		 * @param fields distinct current indexed fields with text for the entity
		 */
		private void readComparedTerms(
			@Nonnull EntityReference identity, @Nonnull SealedEntity entity,
			@Nonnull Map<FulltextFieldKey, IndexedComparisonField> fields
		) {
			final Map<FulltextFieldKey, List<String>> byField = CollectionUtils.createHashMap(fields.size());
			for (final Map.Entry<FulltextFieldKey, IndexedComparisonField> entry : fields.entrySet()) {
				final FulltextFieldKey key = entry.getKey();
				final IndexedComparisonField field = entry.getValue();
				final Set<String> values = this.readComparedValues(entity, field, key);
				final Set<String> analyzed = CollectionUtils.createLinkedHashSet(8);
				final CompiledFulltextAnalyzer analyzer = Objects.requireNonNull(field.analyzer());
				for (final String value : values) {
					analyzer.indexSurface().analyze(
						value, (term, surface, start, end, increment) -> analyzed.add(term)
					);
				}
				if (analyzed.isEmpty()) {
					throw this.storedTextFailure(
						identity, field.scope(), field.evidence(), "indexed value has no terms"
					);
				}
				byField.put(key, List.copyOf(analyzed));
			}
			this.terms.put(identity, byField);
		}

		/**
		 * Extracts the values the index writer uses, including a field's recorded associated data expression.
		 *
		 * @param entity fetched body of the owner or target
		 * @param field current field whose generation holds text
		 * @param key schema name and kind of that field
		 * @return extracted values in first-occurrence order
		 */
		@Nonnull
		private Set<String> readComparedValues(
			@Nonnull SealedEntity entity, @Nonnull IndexedComparisonField field, @Nonnull FulltextFieldKey key
		) {
			final Locale queryLocale = Objects.requireNonNull(this.locale);
			switch (key.kind()) {
				case REFERENCE_ATTRIBUTE -> {
					return collectUnion(
						entity.getReferences(), key.referenceName(), new AttributeKey(key.name(), queryLocale),
						null, null
					);
				}
				case ATTRIBUTE -> {
					final Serializable value = entity.getAttribute(key.name(), queryLocale);
					if (value != null) {
						return distinctValues(value);
					}
				}
				case ASSOCIATED_DATA -> {
					final Serializable value = entity.getAssociatedData(key.name(), queryLocale);
					if (value != null) {
						return SearchableTextExtractor.extract(
							value, resolveTextExpression(field.global(), queryLocale, key,
								field.schema().getAssociatedDataOrThrowException(key.name())),
							field.schema().getName(), key.name(), ExtractionMode.LENIENT
						);
					}
				}
			}
			throw this.storedTextFailure(
				new EntityReference(entity.getType(), entity.getPrimaryKey()),
				field.scope(), field.evidence(), "fetched value is null"
			);
		}

		/**
		 * Ranks the memoized terms for each missing word and adds index-only evidence for outdated targets.
		 *
		 * @param source source with its original index evidence
		 * @param evidence preparation holding the analyzed variants
		 * @param plan places with stored text and capped target counts
		 * @return source with stored text under each missing word
		 */
		@Nonnull
		private TextSource compareStoredWords(
			@Nonnull TextSource source, @Nonnull FulltextPreparationEvidence evidence,
			@Nonnull StoredTextSourcePlan plan
		) {
			final List<SourceWord> words = new ArrayList<>(source.words().size());
			final Map<Integer, Map<Integer, Set<String>>> variantsByWord = plan.places().isEmpty() ? Map.of() :
				analyzedVariantsByWordAndGroup(
					Objects.requireNonNull(evidence.searchExpansion()), source.words().size()
				);
			for (final SourceWord word : source.words()) {
				if (word.matchedAs() != null) {
					words.add(word);
					continue;
				}
				final List<PlaceText> stored = new ArrayList<>(plan.places().size());
				final Map<Integer, Set<String>> variants = variantsByWord.getOrDefault(word.word(), Map.of());
				for (final StoredComparisonPlace place : plan.places()) {
					final IndexedComparisonField field = place.field();
					final EntityReference identity = place.target() == null ? this.owner :
						new EntityReference(field.schema().getName(), place.target());
					final List<String> analyzed = this.terms.get(identity).get(field.key());
					final List<String> ranked = rankStoredTerms(
						analyzed, variants.getOrDefault(field.evidence().group(), Set.of())
					);
					final int displayed = Math.min(ranked.size(), MAX_TERMS_PER_PLACE);
					stored.add(new PlaceText(
						field.textLabel(), place.target(), ranked.subList(0, displayed),
						ranked.size() - displayed
					));
				}
				words.add(new SourceWord(
					word.word(), word.text(), null, word.wouldHaveMatched(), stored, plan.omitted()
				));
			}
			return new TextSource(source.source(), source.path(), source.text(), source.status(), source.emptyReason(),
				words, List.copyOf(plan.outdated()));
		}

		/**
		 * Collects analyzed variants once for a source, combining all parts of each word within a group.
		 *
		 * @param expansion batches recorded in preparation
		 * @param wordCount number of words in the source record, used to size the map
		 * @return variants by word and group, excluding surface and fragment lanes
		 */
		@Nonnull
		private static Map<Integer, Map<Integer, Set<String>>> analyzedVariantsByWordAndGroup(
			@Nonnull SearchExpansion expansion, int wordCount
		) {
			final Map<Integer, Map<Integer, Set<String>>> byWord = CollectionUtils.createHashMap(wordCount);
			for (final Map.Entry<ExpansionPosition, ExpansionBatch> batch : expansion.expansionBatches().entrySet()) {
				final ExpansionPosition position = batch.getKey();
				for (final WordVariant variant : batch.getValue().variants()) {
					if (variant.lane() == VariantLane.ANALYZED) {
						byWord.computeIfAbsent(position.word(), ignored -> CollectionUtils.createHashMap(4))
							.computeIfAbsent(position.group(), ignored -> CollectionUtils.createHashSet(4))
							.add(variant.term());
					}
				}
			}
			return byWord;
		}

		/**
		 * Orders stored terms by descending best shared prefix. Stable sorting preserves token order for ties.
		 *
		 * @param terms distinct terms in token emission order
		 * @param variants analyzed query variants for this place's group
		 * @return ranked terms, or the original order when the group has no analyzed variant
		 */
		@Nonnull
		private static List<String> rankStoredTerms(@Nonnull List<String> terms, @Nonnull Set<String> variants) {
			if (variants.isEmpty()) {
				return terms;
			}
			final Map<String, Integer> scores = CollectionUtils.createHashMap(terms.size());
			for (final String term : terms) {
				int best = 0;
				for (final String variant : variants) {
					best = Math.max(best, storedPrefixLength(term, variant));
				}
				scores.put(term, best);
			}
			final List<String> ranked = new ArrayList<>(terms);
			ranked.sort(Comparator.comparingInt((String term) -> scores.get(term)).reversed());
			return ranked;
		}

		/**
		 * Counts leading UTF-16 code units shared by both terms.
		 *
		 * @param term stored index term
		 * @param variant analyzed query term
		 * @return number of consecutive equal chars from the start
		 */
		private static int storedPrefixLength(@Nonnull String term, @Nonnull String variant) {
			final int limit = Math.min(term.length(), variant.length());
			int length = 0;
			while (length < limit && term.charAt(length) == variant.charAt(length)) {
				length++;
			}
			return length;
		}

		/**
		 * Names the entity and place involved when the stored body and index evidence disagree.
		 *
		 * @param identity entity whose text was needed, or the owner while binding an index
		 * @param scope relevant index or entity scope
		 * @param place field the recorded search wanted to compare
		 * @param reason detail of the broken premise
		 * @return internal error suitable for propagation to the caller
		 */
		@Nonnull
		private GenericEvitaInternalError storedTextFailure(
			@Nonnull EntityReference identity, @Nonnull Scope scope, @Nonnull PreparationPlace place,
			@Nonnull String reason
		) {
			return new GenericEvitaInternalError(
				"Comparing stored text for " + this.owner.type() + " #" + this.owner.primaryKey() + " in " +
					this.ownerScope + ", reading " + identity.type() + " #" + identity.primaryKey() + " in " + scope +
					" at " + place.place() + ": " + reason + "."
			);
		}
	}
}
