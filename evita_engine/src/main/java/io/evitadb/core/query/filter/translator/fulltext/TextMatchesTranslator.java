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

import io.evitadb.api.exception.AttributeNotFoundException;
import io.evitadb.api.exception.AssociatedDataNotFoundException;
import io.evitadb.api.exception.ReferenceNotFoundException;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.filter.AttributeIn;
import io.evitadb.api.query.filter.AssociatedDataIn;
import io.evitadb.api.query.filter.ReferenceIn;
import io.evitadb.api.query.filter.EntityIn;
import io.evitadb.api.query.filter.Not;
import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SkipReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.VariantLane;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordInGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordPart;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordVariant;
import io.evitadb.api.requestResponse.schema.AssociatedDataSchemaContract;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSearchMode;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.StepToken;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.exception.AttributeNotSearchableException;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor.SourceIdentity;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.algebra.fulltext.ReferenceFulltextFormula;
import io.evitadb.core.query.algebra.fulltext.ReferenceFulltextScoreAccessor;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.common.translator.SelfTraversingTranslator;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FilterByVisitor.ProcessingScope;
import io.evitadb.core.query.filter.VirtualPartitionRows;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.BudgetRun;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionBatch;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionFieldView;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionPosition;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.ExpansionRow;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.PreparationPlace;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.SearchExpansion;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaError;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.Index;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.ReferencePartitions;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.fulltext.FulltextFieldDefinition;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.index.fulltext.analysis.AnalyzedTermConsumer;
import io.evitadb.index.fulltext.analysis.CompiledFulltextAnalyzer;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzer;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry;
import io.evitadb.index.fulltext.analysis.FulltextQueryVariant;
import io.evitadb.index.fulltext.analysis.FulltextQueryVariants;
import io.evitadb.index.usage.SchemaCapabilityKey;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.io.Serial;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import static io.evitadb.core.query.filter.translator.fulltext.FulltextTermExpansion.lookUpTerm;

/**
 * Prepares {@link TextMatches} once for union membership or reference-row dictionary membership, with the same
 * retained terms and ranking policy. The `relevanceText()` sorter reads the corresponding owner-space score source.
 *
 * ## Place selector contract
 *
 * A `textMatches` with selectors searches exactly as if only the selected places were searchable. The selected
 * places alone determine analyzer discovery, shared text splitting, mandatory-word retention, bounded term
 * expansion and posting-budget decisions. Excluded places cannot keep a stop word mandatory, force heterogeneous
 * splitting or occupy expansion slots. A selected query can therefore match entities absent from plain search;
 * its entities, scores and order must agree with the same query on a schema exposing only those selected places,
 * with their existing weights and composition declarations.
 *
 * ## From text to formula
 *
 * The text is analyzed into **words** grouped by corrected offset containment: the extra terms emitted at the same
 * span are alternatives of one word, and the spans contained in it are the parts of a split word - a typed code such
 * as `abc123` splits at its word-number boundary into `abc` and `123`. Each word looks its terms up in every searched
 * field of the {@link FulltextIndex} of the query's locale; every (field, term) with postings becomes one
 * {@link ExpandedTerm} of the word. Finished words add typo neighbours; the unclosed final word also adds prefix
 * completions and open-ended typo neighbours under the submitted policy. The typed word, normalized by the group's
 * query surface chain, is looked up the same ways in the index's surface-form lane, and each lane hit contributes
 * the stems indexed under that surface form. Exact terms are uncapped, while prefix completions and typo neighbours
 * are capped per word and group, stem and lane hits together - see `FulltextTermExpansion`.
 *
 * A split word stays one mandatory word, satisfied by its original or by any of its parts. Ranking counts the parts
 * a document covers, an original hit covering them all, in the matched-words lane - see {@link FulltextFormula}.
 *
 * ## Which analyzer reads the text
 *
 * The locale splits NFC text once, before any group analyzes words. When all processed groups have equal resolved
 * query text steps, those steps precede the shared split. Otherwise splitting uses the raw text: a boundary a group's
 * text step would remove remains a boundary for that group, which can cost recall. Fields sharing compiled analyzer
 * content form one group. Each group applies its words phase around a keyword tokenizer to each shared term,
 * preserving alignment - after the raw split preceded by its own query text phase, after the text-aware split
 * without it, so that no text step runs twice on one term. A field whose recorded index fingerprint
 * or pivot differs from its current schema contributes nothing until a write starts a fresh generation (#409).
 *
 * ## Where the fulltext lives
 *
 * The fulltext index lives in the {@link GlobalEntityIndex} of each scope only, never in a reduced index, so the
 * formula is computed once per scope and memoised on the root planning context
 * ({@link QueryPlanningContext#computeOnlyOnce}), keyed by the global index and the constraint - two different texts or
 * field sets never share an entry. Inside `referenceHaving` the key also names the reference, so a body's membership
 * formula never shares an entry with an equal top-level `textMatches` or with the body of another reference.
 * A reduced target index gets the scope's global formula AND-ed with its own primary
 * keys - the "Shape P" the substring accelerator established (see
 * `AbstractAttributeStringSearchTranslator#resolveFromIndex`). Several scopes yield one formula each, so a LIVE +
 * ARCHIVED query never pairs one scope's answer with the other's index. No prefetch alternative is offered: the
 * formula always computes from the index.
 *
 * A plain entity constraint also searches declared `COMPOSITION` references, one level deep. Each target place
 * is a separate owner place, weighted by its own weight times the reference weight. Referenced entities are items
 * of that place: their best impact per word is lifted to the owners before word intersection and place scoring.
 * Target analyzers join the shared split; targets in every processed scope map to owners in this formula's scope.
 * Selectors restrict own places and include composition only through `inReference(..., inEntity(...))`.
 * Composition writes no index and reads current schemas.
 * Without an eligible composed place, preparation reuses the scope index and one shared own-field weight array;
 * source maps, place remapping and lifting are allocated only for composition.
 *
 * Inside `referenceHaving`, only the reference's searchable attributes participate: all of them, or those selected
 * by `inAttribute` / `inAttributeAll()`, the only selectors accepted there. Every word must match the same
 * reference target and owner partition; different attributes or array elements of that row may supply the words.
 * Discovery returns matching partition keys, materialized leaves retain their producing-index tags, and virtual
 * leaves read installed row identities. Duplicate owner/target pairs share membership: words and sibling predicates
 * may combine across their rows, and negation can miss an owner. Top-level text keeps its pooled union semantics.
 * Both paths use this translator's shared preparation, including all expansion and posting-budget decisions.
 *
 * ## What fails at planning time
 *
 * The engine neither filters nor sorts over data it keeps no index for, so a query that cannot be answered from a
 * fulltext index fails rather than returning an empty result: no locale, `textMatches` anywhere under `userFilter`
 * (the query model rejects only a direct child), more words than the scorer can count, or - without selectors -
 * neither an own searchable place nor a composition declaration in a processed scope.
 *
 * Selectors fail on an unknown attribute, associated data item or reference, and on a named place that is not
 * searchable in every processed scope. A wildcard - `inAttributeAll()`, `inAssociatedDataAll()`, a childless
 * `inReference` or an empty `inEntity()` - may select nothing in some processed scopes, as plain search on the
 * restricted schema skips them, but fails when it selects nothing in all of them; the whole selection still fails
 * in a scope where it selects no place at all. `inEntity` fails unless the reference declares
 * `searchableThrough(COMPOSITION)` in every processed scope and has an eligible, existing target collection. Inside
 * `referenceHaving`, any selector other than `inAttribute` / `inAttributeAll()` fails, and so does a processed scope
 * in which no searchable reference attribute is selected.
 *
 * Every check runs before any index is consulted, so the query never fails or passes depending on the data. A
 * searchable field the index retired or never saw simply contributes nothing.
 *
 * A text whose analysis yields no token at all - stop words or punctuation only - matches nothing: the strict match
 * set of zero tokens is empty by the same rule that makes a token without terms match nothing, and an empty search box
 * is already handled by the factory, which drops the constraint. A stop word typed without diacritics, which the
 * search chain does not recognize but the index dropped, is not asked for at all, unless it is the unfinished final
 * word and completes to a longer dictionary term - see `prepareUnionFormula`.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public class TextMatchesTranslator implements FilteringConstraintTranslator<TextMatches>, SelfTraversingTranslator {

	/** Creates a stateless translator; expansion state belongs to each query. */
	public TextMatchesTranslator() { }

	@Nonnull
	@Override
	public Formula translate(@Nonnull TextMatches textMatches, @Nonnull FilterByVisitor filterByVisitor) {
		Assert.isTrue(
			filterByVisitor.isOutsideUserFilter(),
			() -> new EvitaInvalidUsageException(
				"Constraint `textMatches` is forbidden in `userFilter` at any depth - a fulltext search belongs to " +
					"the mandatory part of the filter, so that facets and histograms describe the search result!"
			)
		);
		Assert.isTrue(
			filterByVisitor.isEntityTypeKnown(),
			() -> new EvitaInvalidUsageException(
				"Constraint `textMatches` requires the queried entity collection to be specified!"
			)
		);
		final ProcessingScope<? extends Index<?>> processingScope = filterByVisitor.getProcessingScope();
		final ReferenceSchemaContract referenceSchema = processingScope.getReferenceSchema();
		final Locale locale = filterByVisitor.getLocale();
		Assert.isTrue(
			locale != null,
			() -> new EvitaInvalidUsageException(
				"Constraint `textMatches` requires the query locale - add `entityLocaleEquals` to the filter, " +
					"the fulltext index is kept per locale!"
			)
		);

		final EntitySchemaContract entitySchema = processingScope.getEntitySchemaOrThrowException();
		final Set<Scope> scopes = processingScope.getScopes();
		final Map<Scope, FulltextFieldDefinition[]> fieldsByScope = referenceSchema == null ?
			resolveFields(textMatches, entitySchema, scopes) :
			resolveReferenceFields(textMatches, entitySchema, referenceSchema, scopes);
		final FulltextScoringPolicy scoringPolicy = filterByVisitor.getQueryContext()
			.getFulltextSchemaScoringPolicy(entitySchema);
		final QueryPlanningContext queryContext = filterByVisitor.getQueryContext();
		final FulltextAnalyzerRegistry analyzerRegistry = queryContext.getFulltextAnalyzerRegistry();
		final String entityType = entitySchema.getName();
		final CatalogSchemaContract catalogSchema = queryContext.getCatalogSchema();
		final Map<Scope, List<SearchableSource>> sources = referenceSchema == null ?
			resolveSources(entitySchema, fieldsByScope, catalogSchema, textMatches) : null;
		if (textMatches.getChildrenCount() > 0) {
			for (final Map.Entry<Scope, FulltextFieldDefinition[]> entry : fieldsByScope.entrySet()) {
				Assert.isTrue(entry.getValue().length > 0 || sources != null && !sources.get(entry.getKey()).isEmpty(),
					() -> new EvitaInvalidUsageException("Selectors of `" + textMatches +
						"` select no searchable place in scope `" + entry.getKey() + "`!"));
			}
		}
		// Selection already identifies every requested field, even when check mode reads no index.
		if (queryContext.isRecordingRequestedCapabilities()) {
			for (final Map.Entry<Scope, FulltextFieldDefinition[]> entry : fieldsByScope.entrySet()) {
				recordSearchableRequests(queryContext, entitySchema, entry.getKey(), entry.getValue());
				if (sources != null) {
					for (final SearchableSource source : sources.get(entry.getKey())) {
						recordSearchableRequests(queryContext, source.schema(), source.scope(), source.fields());
					}
				}
			}
		}
		// All selector validation precedes shortcuts, including locales with no indexed data.
		if (!entitySchema.getLocales().contains(locale)) {
			bindEmpty(filterByVisitor, scopes, EmptyReason.LOCALE_NOT_IN_SCHEMA);
			return EmptyFormula.INSTANCE;
		}

		// All own and target analyzers compile before any index containing data is read, also for check-only plans.
		final Set<CompiledFulltextAnalyzer> analyzers = CollectionUtils.createLinkedHashSet(4);
		final Map<String, CompiledFulltextAnalyzer> resolved = CollectionUtils.createHashMap(4);
		final Map<Scope, Map<CompiledFulltextAnalyzer, List<FulltextFieldDefinition>>> fieldsByAnalyzer =
			new EnumMap<>(Scope.class);
		long processedScopes = 0L;
		for (final Map.Entry<Scope, FulltextFieldDefinition[]> entry : fieldsByScope.entrySet()) {
			processedScopes |= 1L << entry.getKey().ordinal();
			fieldsByAnalyzer.put(entry.getKey(), groupFields(
				entry.getValue(), analyzers, resolved, analyzerRegistry, catalogSchema, locale));
		}
		final Map<SearchableSource, Map<CompiledFulltextAnalyzer, List<FulltextFieldDefinition>>> composedFields =
			sources == null ? null : CollectionUtils.createLinkedHashMap(sources.size());
		if (sources != null) {
			for (final List<SearchableSource> scopedSources : sources.values()) {
				for (final SearchableSource source : scopedSources) {
					// resolving the target's policy validates its weights now, before any data index is read
					queryContext.getFulltextSchemaScoringPolicy(source.schema());
					composedFields.put(source, groupFields(
						source.fields(), analyzers, resolved, analyzerRegistry, catalogSchema, locale));
				}
			}
		}
		if (analyzers.isEmpty()) {
			bindEmpty(filterByVisitor, scopes, EmptyReason.NO_SEARCHABLE_PLACE);
			return EmptyFormula.INSTANCE;
		}
		final CompiledFulltextAnalyzer first = analyzers.iterator().next();
		boolean commonText = true;
		for (final CompiledFulltextAnalyzer analyzer : analyzers) {
			if (!first.queryText().equals(analyzer.queryText())) {
				commonText = false;
				break;
			}
		}
		final QueryToken[] searchTokens = analyze(commonText ? first.textSplitting() : first.splitting(),
			textMatches.getText());
		final boolean unfinished = searchTokens.length > 0 && isUnfinished(textMatches.getText()) &&
			searchTokens[searchTokens.length - 1].endOffset() ==
				Normalizer.normalize(textMatches.getText(), Normalizer.Form.NFC).length();
		final Map<CompiledFulltextAnalyzer, String[][]> fragments = CollectionUtils.createHashMap(analyzers.size());
		final Map<CompiledFulltextAnalyzer, String[][][]> surfaces = CollectionUtils.createHashMap(analyzers.size());
		final Map<CompiledFulltextAnalyzer, String[][][]> analyzed = CollectionUtils.createHashMap(analyzers.size());
		for (final Map.Entry<String, CompiledFulltextAnalyzer> entry : resolved.entrySet()) {
			final CompiledFulltextAnalyzer analyzer = entry.getValue();
			if (analyzed.containsKey(analyzer)) {
				continue;
			}
			analyzed.put(analyzer, analyzeGroups(analyzer, searchTokens, commonText));
			surfaces.put(analyzer, analyzeSurfaces(analyzer, searchTokens, commonText));
			final QueryToken last = searchTokens.length == 0 ? null : searchTokens[searchTokens.length - 1];
			final String[][] wordFragments = new String[last == null ? 1 : last.wordCount()][];
			for (int part = 0; part < wordFragments.length; part++) {
				// only the original and the last part take the unfinished-word policy, so only they need a fragment
				final boolean policyApplies = part == 0 || part == wordFragments.length - 1;
				final QueryToken word = last == null ? null : last.wordAt(part);
				wordFragments[part] = unfinished && policyApplies && word != null &&
					finalWordOffsetsMatch(analyzer, word, commonText)
					? FulltextQueryFragment.prepare(analyzer, word, commonText) : new String[0];
			}
			fragments.put(analyzer, wordFragments);
		}
		final Map<Scope, List<AnalyzedFieldGroup>> groupsByScope = new EnumMap<>(Scope.class);
		for (final Map.Entry<Scope, Map<CompiledFulltextAnalyzer, List<FulltextFieldDefinition>>> entry :
			fieldsByAnalyzer.entrySet()) {
			final List<AnalyzedFieldGroup> groups = new ArrayList<>(entry.getValue().size());
			for (final Map.Entry<CompiledFulltextAnalyzer, List<FulltextFieldDefinition>> group :
				entry.getValue().entrySet()) {
				groups.add(new AnalyzedFieldGroup(group.getKey(),
					group.getValue().toArray(FulltextFieldDefinition[]::new), analyzed.get(group.getKey()),
					surfaces.get(group.getKey()), fragments.get(group.getKey()), null));
			}
			if (sources != null) {
				for (final SearchableSource source : sources.get(entry.getKey())) {
					for (final Map.Entry<CompiledFulltextAnalyzer, List<FulltextFieldDefinition>> group :
						composedFields.get(source).entrySet()) {
						groups.add(new AnalyzedFieldGroup(group.getKey(),
							group.getValue().toArray(FulltextFieldDefinition[]::new), analyzed.get(group.getKey()),
							surfaces.get(group.getKey()), fragments.get(group.getKey()), source));
					}
				}
			}
			groupsByScope.put(entry.getKey(), groups);
		}
		if (filterByVisitor.isConstraintCheckOnly()) {
			return EmptyFormula.INSTANCE;
		}

		final FulltextTermExpansion expansion = new FulltextTermExpansion(queryContext.getFulltextTypoParameters());
		final Map<Scope, Formula> formulasByScope = new EnumMap<>(Scope.class);
		final boolean needsEvidence = queryContext.getRootTextMatchesOccurrenceDemand().needsPreparationEvidence();
		final TextMatchesOccurrenceBinder occurrenceBinder = filterByVisitor.getTextMatchesOccurrenceBinder();
		final Map<Scope, FulltextPreparationEvidence> evidenceByScope =
			needsEvidence && occurrenceBinder != null ? new EnumMap<>(Scope.class) : null;
		final boolean expansionTextSplit = commonText;
		for (final Map.Entry<Scope, FulltextFieldDefinition[]> entry : fieldsByScope.entrySet()) {
			final Scope scope = entry.getKey();
			final GlobalEntityIndex globalIndex = queryContext
				.getGlobalEntityIndexIfExists(entityType, scope)
				.orElse(null);
			final FulltextIndex fulltextIndex = globalIndex == null ? null : globalIndex.getFulltextIndex(locale);
			if (globalIndex == null || (fulltextIndex == null && sources == null) || searchTokens.length == 0) {
				formulasByScope.put(scope, EmptyFormula.INSTANCE);
				if (evidenceByScope != null) {
					final EmptyReason reason;
					if (globalIndex == null) {
						reason = EmptyReason.NO_ENTITIES_IN_SCOPE;
					} else if (fulltextIndex == null && sources == null) {
						reason = EmptyReason.NO_TEXT_IN_LOCALE;
					} else {
						reason = EmptyReason.NO_WORDS;
					}
					evidenceByScope.put(scope, FulltextPreparationEvidence.sharedEmpty(reason));
				}
			} else {
				final List<EntityIndex> indexes = List.of(globalIndex);
				final long[] keys = {
					scoringPolicy.computeHash(LongHashFunction.xx3()),
					sources == null ? fulltextIndex.getId() :
						sourceIdentity(
							groupsByScope.get(scope), queryContext, locale, fulltextIndex, scoringPolicy),
					// the reference and a kind marker keep a body's membership formula apart from the union
					// memoized for an equal top-level constraint, and from an equal body of another reference
					referenceSchema == null ? 0L : LongHashFunction.xx3().hashChars(referenceSchema.getName()),
					referenceSchema == null ? 0L : 1L,
					// analyzers of every processed scope decide the shared split, so an equal constraint planned
					// under `inScope` must not reuse the formula of a wider scope set, nor the other way round
					processedScopes
				};
				final FulltextPreparationEvidence evidence = needsEvidence ?
					queryContext.getFulltextPreparationEvidence(indexes, textMatches, keys) : null;
				final Supplier<Formula> supplier = evidence == null ? () -> {
					final Formula prepared = prepareUnionFormula(
						queryContext, entitySchema, scope, locale, fulltextIndex, groupsByScope.get(scope),
						searchTokens, unfinished, expansion,
						globalIndex.getRecordsWithLanguageFormula(locale).getEstimatedCardinality(),
						scoringPolicy, new SourceIdentity(textMatches, entityType, locale,
							referenceSchema == null ? null : referenceSchema.getName()), null, false
					);
					return referenceSchema != null && prepared instanceof FulltextFormula union ?
						createReferenceFormula(fulltextIndex, union, queryContext, entitySchema,
							referenceSchema, scope) : prepared;
				} : () -> {
					final Formula prepared = prepareUnionFormula(
						queryContext, entitySchema, scope, locale, fulltextIndex, groupsByScope.get(scope),
						searchTokens, unfinished, expansion,
						globalIndex.getRecordsWithLanguageFormula(locale).getEstimatedCardinality(),
						scoringPolicy, new SourceIdentity(textMatches, entityType, locale,
							referenceSchema == null ? null : referenceSchema.getName()), evidence, expansionTextSplit
					);
					return referenceSchema != null && prepared instanceof FulltextFormula union ?
						createReferenceFormula(fulltextIndex, union, queryContext, entitySchema,
							referenceSchema, scope) : prepared;
				};
				formulasByScope.put(scope, queryContext.computeOnlyOnce(indexes, textMatches, supplier, keys));
				if (evidenceByScope != null) {
					evidenceByScope.put(scope, evidence == null ? FulltextPreparationEvidence.UNAVAILABLE : evidence);
				}
			}
		}

		if (occurrenceBinder != null) {
			occurrenceBinder.bindFormulas(formulasByScope, evidenceByScope);
		}
		if (referenceSchema != null) {
			return resolveReferenceText(filterByVisitor, textMatches, formulasByScope,
				occurrenceBinder != null && occurrenceBinder.tracksRankingScorers());
		}
		return filterByVisitor.applyOnIndexes(
			entityIndex -> resolveFromIndex(entityIndex, formulasByScope)
		);
	}

	/**
	 * Records the fields selected by the schema, including those with no postings. The planning context applies
	 * tracking settings and deduplicates fields shared by candidates, constraints and composition sources.
	 *
	 * @param context planning context accumulating requests for the logical query
	 * @param owner collection schema declaring the fields
	 * @param scope scope whose fulltext index supplies the fields
	 * @param fields selected fields, which may be empty in this scope
	 */
	private static void recordSearchableRequests(
		@Nonnull QueryPlanningContext context, @Nonnull EntitySchemaContract owner, @Nonnull Scope scope,
		@Nonnull FulltextFieldDefinition[] fields
	) {
		for (final FulltextFieldDefinition field : fields) {
			final FulltextFieldKey key = field.key();
			context.recordRequestedCapability(
				owner, key.referenceName(), SchemaCapabilityKey.elementKindOf(key), key.name(), Capability.SEARCHABLE,
				scope
			);
		}
	}

	/**
	 * Publishes a valid empty preparation for each scope when occurrence collection is active.
	 *
	 * @param filterByVisitor visitor of the translating candidate, whose collector is absent when inactive
	 * @param scopes scopes the text constraint processes
	 * @param reason reason the preparation ended before consulting the memo
	 */
	private static void bindEmpty(
		@Nonnull FilterByVisitor filterByVisitor, @Nonnull Set<Scope> scopes, @Nonnull EmptyReason reason
	) {
		final TextMatchesOccurrenceBinder binder = filterByVisitor.getTextMatchesOccurrenceBinder();
		if (binder != null) {
			final Map<Scope, Formula> formulasByScope = new EnumMap<>(Scope.class);
			final Map<Scope, FulltextPreparationEvidence> evidenceByScope =
				filterByVisitor.getQueryContext().getRootTextMatchesOccurrenceDemand().needsPreparationEvidence() ?
					new EnumMap<>(Scope.class) : null;
			for (final Scope scope : scopes) {
				formulasByScope.put(scope, EmptyFormula.INSTANCE);
				if (evidenceByScope != null) {
					evidenceByScope.put(scope, FulltextPreparationEvidence.sharedEmpty(reason));
				}
			}
			binder.bindFormulas(formulasByScope, evidenceByScope);
		}
	}

	/**
	 * Resolves the exact place identities a `textMatches` searches, using only schemas and the same field resolution
	 * as the translation, before any data index is consulted.
	 *
	 * @param textMatches the constraint with its place selectors
	 * @param schema schema of the queried collection
	 * @param reference reference whose `referenceHaving` body holds the constraint, NULL for the queried entity
	 * @param scopes processed scopes in which the selectors are resolved
	 * @param catalog catalog schema resolving the target collections of composition
	 * @return own places with a NULL composing reference and, for the queried entity only, the target places composed
	 *         through each reference, keyed by that reference; a reference body yields only that reference's
	 *         attributes
	 */
	@Nonnull
	public static Set<Place> searchedPlaces(
		@Nonnull TextMatches textMatches, @Nonnull EntitySchemaContract schema,
		@Nullable ReferenceSchemaContract reference, @Nonnull Set<Scope> scopes,
		@Nonnull CatalogSchemaContract catalog
	) {
		final Set<Place> places = new HashSet<>();
		final Map<Scope, FulltextFieldDefinition[]> own = reference == null ?
			resolveFields(textMatches, schema, scopes) : resolveReferenceFields(textMatches, schema, reference, scopes);
		for (final FulltextFieldDefinition[] fields : own.values()) {
			for (final FulltextFieldDefinition field : fields) {
				places.add(new Place(null, field.key()));
			}
		}
		final Map<Scope, List<SearchableSource>> sources = reference == null ?
			resolveSources(schema, own, catalog, textMatches) : null;
		if (sources != null) {
			for (final List<SearchableSource> scoped : sources.values()) {
				for (final SearchableSource source : scoped) {
					for (final FulltextFieldDefinition field : source.fields()) {
						places.add(new Place(source.reference().getName(), field.key()));
					}
				}
			}
		}
		return places;
	}

	/**
	 * Groups schema fields by their compiled analyzer before any data index is read.
	 * @param fields searchable fields in one source and scope
	 * @param analyzers distinct compiled analyzers participating in the shared split
	 * @param resolved query-local handles retained across grouping and analysis
	 * @param registry catalog analyzer registry
	 * @param catalog catalog schema declaring named analyzers
	 * @param locale query locale
	 * @return fields grouped by shared analyzer identity
	 */
	@Nonnull
	private static Map<CompiledFulltextAnalyzer, List<FulltextFieldDefinition>> groupFields(
		@Nonnull FulltextFieldDefinition[] fields, @Nonnull Set<CompiledFulltextAnalyzer> analyzers,
		@Nonnull Map<String, CompiledFulltextAnalyzer> resolved, @Nonnull FulltextAnalyzerRegistry registry,
		@Nonnull CatalogSchemaContract catalog, @Nonnull Locale locale
	) {
		final Map<CompiledFulltextAnalyzer, List<FulltextFieldDefinition>> grouped =
			CollectionUtils.createLinkedHashMap(4);
		for (final FulltextFieldDefinition field : fields) {
			final CompiledFulltextAnalyzer analyzer = resolved.computeIfAbsent(field.analyzer(),
				name -> registry.getCompiledAnalyzer(catalog, name, locale));
			analyzers.add(analyzer);
			grouped.computeIfAbsent(analyzer, ignored -> new ArrayList<>(4)).add(field);
		}
		return grouped;
	}

	/**
	 * Distinguishes the target inputs of composed places in the root context's shared memo: schema defaults,
	 * target indexes, target scopes and the composing references with their schema weights. The processed scopes and
	 * selectors are separate parts of the memo key.
	 * @param groups searched own and composed groups
	 * @param context snapshot index and policy resolver
	 * @param locale query locale
	 * @param ownIndex already resolved owner index, null when the owner has only composed places
	 * @param scoringPolicy owner schema defaults; ordering weights never enter preparation or its identity
	 * @return query-local source identity
	 */
	private static long sourceIdentity(
		@Nonnull List<AnalyzedFieldGroup> groups, @Nonnull QueryPlanningContext context, @Nonnull Locale locale,
		@Nullable FulltextIndex ownIndex, @Nonnull FulltextScoringPolicy scoringPolicy
	) {
		final LongHashFunction hashFunction = LongHashFunction.xx3();
		long identity = hashFunction.hashLongs(new long[]{
			ownIndex == null ? 0 : ownIndex.getId(), scoringPolicy.computeHash(hashFunction)});
		for (final AnalyzedFieldGroup group : groups) {
			final SearchableSource source = group.source();
			if (source == null) {
				continue;
			}
			final GlobalEntityIndex global = context.getGlobalEntityIndexIfExists(source.schema().getName(),
				source.scope()).orElse(null);
			final FulltextIndex index = global == null ? null : global.getFulltextIndex(locale);
			identity = 31 * identity + (index == null ? 0 : index.getId());
			identity = 31 * identity + source.scope().ordinal();
			identity = 31 * identity + context.getFulltextSchemaScoringPolicy(source.schema())
				.computeHash(hashFunction);
			if (source.reference() != null) {
				identity = 31 * identity + LongHashFunction.xx3().hashChars(source.reference().getName());
				identity = 31 * identity + Float.floatToIntBits(
					scoringPolicy.referenceWeight(source.reference().getName()));
			}
		}
		return identity;
	}

	/**
	 * Declared modes count as searchable capability even if the target collection or its places do not exist yet.
	 * @param schema owner schema
	 * @param scope owner scope
	 * @return whether any reference declares composition in the scope
	 */
	private static boolean declaresComposition(@Nonnull EntitySchemaContract schema, @Nonnull Scope scope) {
		for (final ReferenceSchemaContract reference : schema.getReferences().values()) {
			if (reference.getSearchableThrough(scope) == ReferenceSearchMode.COMPOSITION) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Resolves schema-only sources before opening data indexes. Target declarations are deliberately not followed.
	 * Synthetic negative ids identify (reference, target place) across all target scopes;
	 * own field ids are nonnegative.
	 * @param schema owner schema
	 * @param ownFields selected own places in every owner scope
	 * @param catalog catalog schema supplying managed target schemas
	 * @param textMatches selectors restricting composition, or a plain search including every declared reference
	 * @return eligible composed sources per owner scope, or null when none has a searchable place
	 */
	@Nullable
	private static Map<Scope, List<SearchableSource>> resolveSources(
		@Nonnull EntitySchemaContract schema, @Nonnull Map<Scope, FulltextFieldDefinition[]> ownFields,
		@Nonnull CatalogSchemaContract catalog, @Nonnull TextMatches textMatches
	) {
		final FilterConstraint[] in = textMatches.getIn();
		Map<Scope, List<SearchableSource>> result = null;
		Map<String, Map<FulltextFieldKey, Integer>> places = null;
		int nextPlace = -1;
		for (final Map.Entry<Scope, FulltextFieldDefinition[]> own : ownFields.entrySet()) {
			for (final ReferenceSchemaContract reference : schema.getReferences().values()) {
				final List<EntityIn> targetSelectors = new ArrayList<>(2);
				for (final FilterConstraint selector : in) {
					if (selector instanceof ReferenceIn referenceIn &&
						referenceIn.getReferenceName().equals(reference.getName())) {
						for (final FilterConstraint child : referenceIn.getChildren()) {
							if (child instanceof EntityIn entityIn) {
								targetSelectors.add(entityIn);
							}
						}
					}
				}
				final boolean explicit = !targetSelectors.isEmpty();
				if (in.length > 0 && !explicit) {
					continue;
				}
				Assert.isTrue(!explicit ||
					reference.getSearchableThrough(own.getKey()) == ReferenceSearchMode.COMPOSITION,
					() -> new EvitaInvalidUsageException("Reference `" + reference.getName() +
						"` requires `searchableThrough(COMPOSITION)` for `inEntity` in scope `" + own.getKey() + "`!"));
				if (reference.getSearchableThrough(own.getKey()) != ReferenceSearchMode.COMPOSITION ||
					!reference.isReferencedEntityTypeManaged() ||
					reference instanceof ReflectedReferenceSchemaContract reflected &&
						!reflected.isReflectedReferenceAvailable() ||
					!reference.isIndexedInScope(own.getKey()) ||
					!reference.getIndexedComponents(own.getKey())
						.contains(ReferenceIndexedComponents.REFERENCED_ENTITY)) {
					Assert.isTrue(!explicit, () -> new EvitaInvalidUsageException(
						"Reference `" + reference.getName() + "` has no eligible composed target places for " +
							"`inEntity` in scope `" + own.getKey() + "`!"));
					continue;
				}
				final EntitySchemaContract target = catalog.getEntitySchema(reference.getReferencedEntityType())
					.orElse(null);
				// Warm-up sessions and ALIVE write transactions can query staged schemas before close validation.
				// Plain searches skip a missing target. Explicit `inEntity` selections reject it.
				Assert.isTrue(!explicit || target != null,
					() -> new EvitaInvalidUsageException("Reference `" + reference.getName() +
						"` selects no target collection for `inEntity`!"));
				if (target == null) {
					continue;
				}
				for (final EntityIn selector : targetSelectors) {
					if (selector.getChildrenCount() == 0) {
						boolean searchable = false;
						for (final Scope targetScope : ownFields.keySet()) {
							searchable |= collectSearchableFields(target, targetScope).length > 0;
						}
						Assert.isTrue(searchable, () -> new EvitaInvalidUsageException(
							"Reference `" + reference.getName() + "` selector `inEntity()` selects no searchable " +
								"target place in processed scopes `" + ownFields.keySet() + "`!"));
					}
					for (final FilterConstraint child : selector.getChildren()) {
						if (isWildcard(child)) {
							assertSelectsAnyPlace(target, null, child, child, ownFields.keySet());
						}
					}
				}
				for (final Scope targetScope : ownFields.keySet()) {
					final Map<FulltextFieldKey, FulltextFieldDefinition> selected =
						CollectionUtils.createLinkedHashMap(8);
					for (final EntityIn selector : targetSelectors) {
						final FulltextFieldDefinition[] targetFields = selector.getChildren().length == 0 ?
							collectSearchableFields(target, targetScope) :
							selectFields(target, null, selector.getChildren(), targetScope);
						for (final FulltextFieldDefinition field : targetFields) {
							selected.putIfAbsent(field.key(), field);
						}
					}
					final FulltextFieldDefinition[] fields = explicit ?
						canonicalFields(target, targetScope, selected) : collectSearchableFields(target, targetScope);
					// Like plain composition, a target scope where nothing is selected is skipped, not refused.
					if (fields.length == 0) {
						continue;
					}
					if (result == null) {
						result = new EnumMap<>(Scope.class);
						places = CollectionUtils.createHashMap(4);
						for (final Scope ownerScope : ownFields.keySet()) {
							result.put(ownerScope, new ArrayList<>(4));
						}
					}
					final Map<FulltextFieldKey, Integer> referencePlaces =
						places.computeIfAbsent(reference.getName(), ignored -> CollectionUtils.createHashMap(8));
					for (final FulltextFieldDefinition field : fields) {
						if (!referencePlaces.containsKey(field.key())) {
							referencePlaces.put(field.key(), nextPlace--);
						}
					}
					result.get(own.getKey()).add(
						new SearchableSource(target, targetScope, reference, fields, referencePlaces));
				}
			}
		}
		return result;
	}

	/**
	 * Unions all materialized and virtual owner partitions of a target in one owner scope.
	 * @param context snapshot index resolver
	 * @param schema owner schema
	 * @param reference eligible reference, including a reflected reference's own declaration
	 * @param scope owner scope
	 * @param target target primary key, with no sign restriction
	 * @param attempt optional evidence for owner postings read while uniting partitions
	 * @return owner primary keys, possibly empty
	 */
	@Nonnull
	static Bitmap ownersOf(
		@Nonnull QueryPlanningContext context, @Nonnull EntitySchemaContract schema,
		@Nonnull ReferenceSchemaContract reference, @Nonnull Scope scope, int target,
		@Nullable FulltextLiftAttempt attempt
	) {
		final ReferencePartition[] partitions = context.resolvePartitionsOfTargetForRead(
			schema, reference, scope, target);
		if (partitions.length == 0) {
			return EmptyBitmap.INSTANCE;
		}
		if (partitions.length == 1) {
			return partitions[0].getAllPrimaryKeys();
		}
		final BaseBitmap owners = new BaseBitmap();
		for (final ReferencePartition partition : partitions) {
			final Bitmap postings = partition.getAllPrimaryKeys();
			if (attempt == null) {
				owners.addAll(postings);
			} else {
				final int[] ownerIds = postings.getArray();
				owners.addAll(ownerIds);
				attempt.readOwnerPostings(ownerIds.length);
			}
		}
		return owners;
	}

	/**
	 * Applies the ordinary budget when no projection exists, and bounded lifting otherwise.
	 * @param words unlifted expansion batches
	 * @param documentCount owner documents, including owners whose only text comes through a reference
	 * @param preparations per-group projection, null when every group searches own fields
	 * @param partCounts number of ranges in every word
	 * @param evidence pass evidence, or null when the preparation is unrecorded
	 * @return retained owner-space expansion batches
	 */
	@Nonnull
	private static ExpandedTerm[][][] retain(
		@Nonnull ExpandedTerm[][][] words, int documentCount,
		@Nullable FulltextPostingsBudget.TermPreparation[] preparations, @Nonnull int[] partCounts,
		@Nullable FulltextBudgetEvidence evidence
	) {
		final long limit = FulltextPostingsBudget.limit(words.length, documentCount);
		if (preparations != null) {
			return FulltextPostingsBudget.retainLifted(words, limit, preparations, partCounts, evidence);
		}
		return FulltextPostingsBudget.retain(words, limit, evidence);
	}

	/**
	 * Schema-only origin of a searched group. No target schema traversal happens after this first level.
	 * @param schema collection whose own places are searched
	 * @param scope scope of its global fulltext index
	 * @param reference owner reference declaring composition
	 * @param fields searchable places in this target scope
	 * @param places synthetic ids shared across target scopes
	 */
	private record SearchableSource(
		@Nonnull EntitySchemaContract schema, @Nonnull Scope scope, @Nonnull ReferenceSchemaContract reference,
		@Nonnull FulltextFieldDefinition[] fields, @Nonnull Map<FulltextFieldKey, Integer> places
	) { }

	/**
	 * Builds the reference consumer of the union preparation using the collection's real partition split.
	 * @param index locale's current field generations
	 * @param union retained expansion and scoring preparation shared with top-level search
	 * @param context planning context of the owner collection
	 * @param entitySchema owner schema
	 * @param reference reference whose attributes were selected
	 * @param scope owner scope
	 * @return membership formula with symbolic per-word target maps
	 */
	@Nonnull
	private static ReferenceFulltextFormula createReferenceFormula(
		@Nonnull FulltextIndex index, @Nonnull FulltextFormula union, @Nonnull QueryPlanningContext context,
		@Nonnull EntitySchemaContract entitySchema, @Nonnull ReferenceSchemaContract reference, @Nonnull Scope scope
	) {
		final String entityType = entitySchema.getName();
		final IntFunction<ReferencePartition> partitionAccessor;
		if (entityType.equals(context.getEntityType())) {
			// the queried collection - its index snapshot
			partitionAccessor = context::resolvePartition;
		} else {
			// another collection planned with the queried one's context (a hierarchy parent filter, for example) - its
			// live indexes, because index primary keys are per collection and name another index in the queried one
			final EntityCollection collection = context.getEntityCollectionOrThrowException(
				entityType, "resolve reference text partitions");
			partitionAccessor = pk -> ReferencePartitions.requirePartition(
				collection.getIndexByPrimaryKeyIfExists(pk), entityType, pk);
		}
		return new ReferenceFulltextFormula(index, union, targets -> {
			final BaseBitmap candidates = new BaseBitmap();
			final ReferencedTypeEntityIndex typeIndex = context.getEntityIndex(entityType,
				new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, scope, reference.getName()),
				ReferencedTypeEntityIndex.class).orElse(null);
			if (typeIndex == null) {
				Assert.isPremiseValid(targets.length == 0 || !reference.isIndexedInScope(scope) ||
						!reference.getIndexedComponents(scope).contains(ReferenceIndexedComponents.REFERENCED_ENTITY),
					() -> "Reference " + entityType + "." + reference.getName() + " has " + targets.length +
						" matching fulltext targets but no discovery index in scope " + scope + ".");
			} else {
				for (final int target : targets) {
					candidates.addAll(typeIndex.getAllReferenceIndexes(target));
				}
			}
			return context.splitPartitionsForRead(entityType, reference.getName(), candidates, scope);
		}, partitionAccessor);
	}

	/**
	 * Projects one memoized scope formula into tagged body owners or discovery partition keys.
	 * Exact virtual evaluation reads installed row identities and never the flattened reference accessor.
	 * @param visitor visitor that owns this plan's score registrations
	 * @param origin structural identity of the direct text place
	 * @param formulas membership formulas per owner scope
	 * @param trackScorers whether to record scopes where a registration adds owners to its score mask
	 * @return tagged materialized leaves or partition-key leaves
	 */
	@Nonnull
	private static Formula resolveReferenceText(
		@Nonnull FilterByVisitor visitor, @Nonnull TextMatches origin, @Nonnull Map<Scope, Formula> formulas,
		boolean trackScorers
	) {
		final VirtualPartitionRows rows = visitor.getProcessingScope().getVirtualPartitionRows();
		final boolean positive = isUnderEvenNegation(visitor);
		// The same body polarity controls mask writes and attribution.
		final Map<Scope, ReferenceFulltextScoreAccessor> scores = trackScorers && positive ?
			new DirectScorerRegistrations() : new EnumMap<>(Scope.class);
		final Formula result = visitor.applyOnIndexes(entityIndex -> {
			final Scope scope = entityIndex.getIndexKey().scope();
			final Formula formula = formulas.get(scope);
			if (formula == null || formula == EmptyFormula.INSTANCE) {
				return EmptyFormula.INSTANCE;
			}
			if (!(formula instanceof ReferenceFulltextFormula membership)) {
				throw new GenericEvitaInternalError("Direct reference text in scope " + scope +
					" expected a ReferenceFulltextFormula, got " + formula.getClass().getName() + ".");
			}
			if (rows != null) {
				final ReferenceFulltextScoreAccessor accessor = scores.computeIfAbsent(scope,
					ignored -> new ReferenceFulltextScoreAccessor(membership));
				final Formula selected = rows.select(row -> {
					final int owner = rows.getOwnerPrimaryKey(row);
					final boolean matched = membership.matches(rows.getTargetPrimaryKey(row), owner);
					if (matched && positive) {
						accessor.include(owner);
					}
					return matched;
				});
				if (scores instanceof DirectScorerRegistrations tracked && selected != EmptyFormula.INSTANCE) {
					tracked.contributingScopes.add(scope);
				}
				return selected;
			}
			if (entityIndex instanceof ReferencedTypeEntityIndex) {
				return constant(membership.getMatchingPartitions());
			}
			Assert.isPremiseValid(entityIndex instanceof ReducedEntityIndex,
				"Direct reference text requires a reference partition!");
			final ReducedEntityIndex partition = (ReducedEntityIndex) entityIndex;
			final Bitmap matched = membership.resolve(partition.getReferenceKey().primaryKey(),
				partition.getAllPrimaryKeys());
			final ReferenceFulltextScoreAccessor accessor = scores.computeIfAbsent(scope,
				ignored -> new ReferenceFulltextScoreAccessor(membership));
			if (positive) {
				accessor.include(matched);
			}
			final Formula selected = constant(matched);
			if (scores instanceof DirectScorerRegistrations tracked && selected != EmptyFormula.INSTANCE) {
				tracked.contributingScopes.add(scope);
			}
			return selected;
		});
		for (final Map.Entry<Scope, ReferenceFulltextScoreAccessor> score : scores.entrySet()) {
			final Scope scope = score.getKey();
			visitor.registerOwnerFulltextScores(
				origin, scope, score.getValue(),
				scores instanceof DirectScorerRegistrations tracked && tracked.contributingScopes.contains(scope)
			);
		}
		return result;
	}

	/** Carries the mask contributions only when ranking tracks the existing scope registrations. */
	private static final class DirectScorerRegistrations extends EnumMap<Scope, ReferenceFulltextScoreAccessor> {
		@Serial private static final long serialVersionUID = 1L;
		/** Scopes in which this position added at least one owner to a score mask. */
		@Nonnull private final EnumSet<Scope> contributingScopes = EnumSet.noneOf(Scope.class);

		/** Starts collecting the scorer and mask contributions for one positive reference-body occurrence. */
		private DirectScorerRegistrations() {
			super(Scope.class);
		}
	}

	/**
	 * Tells whether the text counts as a positive occurrence, whose matches may score: an even number of `not`
	 * containers encloses it on the processing scope's constraint stack, which starts at the reference body.
	 * @param visitor visitor whose processing scope holds the enclosing constraints
	 * @return true under no or an even number of negations, false under an odd number
	 */
	private static boolean isUnderEvenNegation(@Nonnull FilterByVisitor visitor) {
		int negations = 0;
		for (final FilterConstraint parent : visitor.getProcessingScope().getProcessedConstraintParents()) {
			if (parent instanceof Not) {
				negations++;
			}
		}
		return negations % 2 == 0;
	}

	/**
	 * Wraps a materialized positive result, retaining the canonical empty leaf.
	 * @param bitmap owner or partition keys in the current processing space
	 * @return content-keyed constant or the empty formula
	 */
	@Nonnull
	private static Formula constant(@Nonnull Bitmap bitmap) {
		return bitmap.isEmpty() ? EmptyFormula.INSTANCE : new ConstantFormula(bitmap);
	}

	/**
	 * Resolves direct reference-body selectors before any index is consulted. Without selectors every reference
	 * attribute searchable in the scope is selected. Unlike the entity level, wildcards are not judged across scopes:
	 * each processed scope must select a searchable reference attribute, as the body has no sibling place.
	 *
	 * @param textMatches the reference-body search
	 * @param entitySchema owner schema supplying full place identities
	 * @param reference reference whose attributes are searched
	 * @param scopes processed scopes, in each of which every named attribute must be searchable
	 * @return selected reference fields per scope, never empty
	 * @throws AttributeNotFoundException when a selector names an attribute the reference does not declare
	 * @throws AttributeNotSearchableException when a named attribute is not searchable in a processed scope
	 * @throws EvitaInvalidUsageException when a selector other than `inAttribute` / `inAttributeAll()` is used, or
	 *                                    when a processed scope selects no searchable reference attribute
	 */
	@Nonnull
	private static Map<Scope, FulltextFieldDefinition[]> resolveReferenceFields(
		@Nonnull TextMatches textMatches, @Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract reference, @Nonnull Set<Scope> scopes
	) {
		final FilterConstraint[] selectors = textMatches.getIn();
		for (final FilterConstraint selector : selectors) {
			Assert.isTrue(selector instanceof AttributeIn, () -> new EvitaInvalidUsageException(
				"Selector `" + selector + "` is forbidden inside `referenceHaving` for reference `" +
					reference.getName() + "`; only `inAttribute` / `inAttributeAll` are allowed!"));
		}
		final Map<Scope, FulltextFieldDefinition[]> result = new EnumMap<>(Scope.class);
		for (final Scope scope : scopes) {
			final FilterConstraint[] in = selectors.length == 0 ?
				new FilterConstraint[]{AttributeIn.all()} : selectors;
			final FulltextFieldDefinition[] fields = selectFields(entitySchema, reference, in, scope);
			Assert.isTrue(fields.length > 0, () -> new EvitaInvalidUsageException(
				"Reference `" + reference.getName() + "` declares no searchable attribute in scope `" + scope + "`!"));
			result.put(scope, fields);
		}
		return result;
	}

	/**
	 * Checks the raw query's final code point for the separator that closes its last word.
	 * @param text raw query text before any profile's text filters
	 * @return true when the query ends in a letter, digit or combining mark
	 */
	private static boolean isUnfinished(@Nonnull String text) {
		if (text.isEmpty()) {
			return false;
		}
		final int last = text.codePointBefore(text.length());
		final int type = Character.getType(last);
		return Character.isLetterOrDigit(last) || type == Character.NON_SPACING_MARK ||
			type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
	}

	/**
	 * Checks a heterogeneous group's text phase before enabling offset-based final-word expansion.
	 * Common text splitting already passed the raw-end check. A raw split needs the same check per group,
	 * before word filters can erase a stop word. Non-correcting shortening readers therefore degrade equally.
	 * @param analyzer the group's compiled chains
	 * @param word final shared word before a heterogeneous text phase
	 * @param commonText whether shared splitting already applied the common text phase
	 * @return whether the final word's offsets still address the complete input word
	 */
	private static boolean finalWordOffsetsMatch(
		@Nonnull CompiledFulltextAnalyzer analyzer, @Nonnull QueryToken word, boolean commonText
	) {
		if (commonText || analyzer.queryText().isEmpty()) {
			return true;
		}
		final int[] endOffset = new int[1];
		for (final String term : word.terms()) {
			endOffset[0] = -1;
			analyzer.textSplitting().analyze(term, (value, surface, start, end, increment) ->
				endOffset[0] = Math.max(endOffset[0], end));
			if (endOffset[0] != Normalizer.normalize(term, Normalizer.Form.NFC).length()) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Resolves own places using schema identities, without inspecting index data. Without selectors every place
	 * searchable in the scope is selected. Whether each scope keeps a selected place once composition is added is
	 * checked by {@link #translate(TextMatches, FilterByVisitor)}.
	 *
	 * @param textMatches the search with optional entity-level selectors
	 * @param entitySchema schema of the queried collection
	 * @param scopes processed scopes: a named place must be searchable in each, a wildcard in at least one
	 * @return selected own places per scope, possibly empty; composition is resolved separately
	 * @throws AttributeNotFoundException when a selector names an attribute the collection or reference lacks
	 * @throws AssociatedDataNotFoundException when a selector names associated data the collection lacks
	 * @throws ReferenceNotFoundException when an `inReference` names a reference the collection lacks
	 * @throws AttributeNotSearchableException when a named attribute is not searchable in a processed scope
	 * @throws EvitaInvalidUsageException when named associated data is not searchable in a processed scope, when a
	 *                                    wildcard selects nothing in all of them, or when, without selectors, a
	 *                                    scope has neither a searchable place nor a composition declaration
	 */
	@Nonnull
	private static Map<Scope, FulltextFieldDefinition[]> resolveFields(
		@Nonnull TextMatches textMatches, @Nonnull EntitySchemaContract entitySchema, @Nonnull Set<Scope> scopes
	) {
		final FilterConstraint[] in = textMatches.getIn();
		final Map<Scope, FulltextFieldDefinition[]> result = new EnumMap<>(Scope.class);
		for (final Scope scope : scopes) {
			final FulltextFieldDefinition[] fields = in.length == 0 ?
				collectSearchableFields(entitySchema, scope) :
				selectFields(entitySchema, null, in, scope);
			Assert.isTrue(in.length > 0 || fields.length > 0 || declaresComposition(entitySchema, scope),
				() -> new EvitaInvalidUsageException(
					"Constraint `textMatches` cannot be used on the entity collection `" + entitySchema.getName() +
						"` in scope `" + scope + "` - the collection declares no attribute or associated data " +
						"searchable there and no reference composing the text of its referenced entities. Make " +
						"at least one localized String attribute or associated data `searchable` in the schema, " +
						"or declare a reference `searchableThrough(COMPOSITION)` in that scope!"
				));
			result.put(scope, fields);
		}
		// Wildcards may be empty in some scopes; each must select a place in at least one of them.
		for (final FilterConstraint selector : in) {
			if (selector instanceof ReferenceIn referenceIn) {
				final ReferenceSchemaContract reference = entitySchema.getReference(referenceIn.getReferenceName())
					.orElseThrow(() -> new ReferenceNotFoundException(referenceIn.getReferenceName(), entitySchema));
				if (referenceIn.getChildrenCount() == 0) {
					assertSelectsAnyPlace(entitySchema, reference, AttributeIn.all(), referenceIn, scopes);
				}
				for (final FilterConstraint child : referenceIn.getChildren()) {
					if (isWildcard(child)) {
						assertSelectsAnyPlace(entitySchema, reference, child, child, scopes);
					}
				}
			} else if (isWildcard(selector)) {
				assertSelectsAnyPlace(entitySchema, null, selector, selector, scopes);
			}
		}
		return result;
	}

	/**
	 * Tells wildcard selectors apart from named ones. A wildcard expands to whatever its level has searchable in each
	 * scope, so it is judged across all processed scopes, while a named place must be searchable in every one.
	 *
	 * @param selector selector of any level
	 * @return true for `inAttributeAll()` and `inAssociatedDataAll()`
	 */
	private static boolean isWildcard(@Nonnull FilterConstraint selector) {
		return selector instanceof AttributeIn attributeIn && attributeIn.isAllRequested() ||
			selector instanceof AssociatedDataIn dataIn && dataIn.isAllRequested();
	}

	/**
	 * Refuses a wildcard that selects no searchable place in any processed scope. A wildcard empty in only some scopes
	 * is accepted, as plain search on a schema exposing only the selected places would skip the place there; a scope
	 * whose whole selection is empty is refused by {@link #translate(TextMatches, FilterByVisitor)}.
	 *
	 * @param schema schema owning the places of the wildcard's level
	 * @param reference reference whose attributes the wildcard selects, or null for places of the collection
	 * @param wildcard wildcard resolved on its own in each processed scope
	 * @param stated the selector as the query states it, named in the refusal
	 * @param scopes processed scopes of the level
	 * @throws EvitaInvalidUsageException when the wildcard selects nothing in every processed scope
	 */
	private static void assertSelectsAnyPlace(
		@Nonnull EntitySchemaContract schema, @Nullable ReferenceSchemaContract reference,
		@Nonnull FilterConstraint wildcard, @Nonnull FilterConstraint stated, @Nonnull Set<Scope> scopes
	) {
		final FilterConstraint[] in = {wildcard};
		for (final Scope scope : scopes) {
			if (selectFields(schema, reference, in, scope).length > 0) {
				return;
			}
		}
		throw new EvitaInvalidUsageException("Selector `" + stated + "` selects no searchable " +
			(reference == null ? "place" : "attribute of reference `" + reference.getName() + "`") +
			" in collection `" + schema.getName() + "` in processed scopes `" + scopes + "`!");
	}

	/**
	 * Unions selected places by full key. A named place is validated in this scope even when a sibling already
	 * selected it. A wildcard selects whatever its level has searchable here, possibly nothing: callers judge its
	 * emptiness across all processed scopes. `inEntity` is consumed separately by source resolution and contributes
	 * no reference attributes.
	 *
	 * @param schema schema owning the indexed places
	 * @param reference reference attribute level, or null for collection places
	 * @param in selectors of this level
	 * @param scope processed scope
	 * @return selected fields in the same order as plain search
	 */
	@Nonnull
	private static FulltextFieldDefinition[] selectFields(
		@Nonnull EntitySchemaContract schema, @Nullable ReferenceSchemaContract reference,
		@Nonnull FilterConstraint[] in, @Nonnull Scope scope
	) {
		final Map<FulltextFieldKey, FulltextFieldDefinition> selected = CollectionUtils.createLinkedHashMap(8);
		for (final FilterConstraint selector : in) {
			if (selector instanceof AttributeIn attributeIn) {
				final Map<String, ? extends AttributeSchemaContract> attributes = reference == null ?
					schema.getAttributes() : FulltextFieldDefinition.availableReferenceAttributes(reference);
				final String[] names = attributeIn.isAllRequested() ? attributes.keySet().toArray(String[]::new) :
					attributeIn.getAttributeNames();
				for (final String name : names) {
					final AttributeSchemaContract attribute = attributes.get(name);
					if (attributeIn.isAllRequested() && (attribute == null || !attribute.isSearchableInScope(scope))) {
						continue;
					}
					Assert.isTrue(attribute != null, () -> reference == null ?
						new AttributeNotFoundException(name, schema) :
						new AttributeNotFoundException(name, reference, schema));
					Assert.isTrue(attribute.isSearchableInScope(scope), () -> reference == null ?
						new AttributeNotSearchableException(name, schema, scope) :
						new AttributeNotSearchableException(name, reference, schema, scope));
					final FulltextFieldKey key = reference == null ? FulltextFieldKey.attribute(name) :
						FulltextFieldKey.referenceAttribute(reference.getName(), name);
					selected.putIfAbsent(
						key, new FulltextFieldDefinition(key, attribute.getAnalyzer(), attribute.getLengthPivot()));
				}
			} else if (selector instanceof AssociatedDataIn dataIn) {
				final String[] names = dataIn.isAllRequested() ?
					schema.getAssociatedData().keySet().toArray(String[]::new) : dataIn.getAssociatedDataNames();
				for (final String name : names) {
					final AssociatedDataSchemaContract data = schema.getAssociatedData(name)
						.orElseThrow(() -> new AssociatedDataNotFoundException(name, schema));
					if (dataIn.isAllRequested() && !data.isSearchableInScope(scope)) {
						continue;
					}
					Assert.isTrue(data.isSearchableInScope(scope), () -> new EvitaInvalidUsageException(
						"Associated data `" + name + "` in collection `" + schema.getName() +
							"` is not searchable in scope `" + scope + "`!"));
					final FulltextFieldKey key = FulltextFieldKey.associatedData(name);
					selected.putIfAbsent(key, FulltextFieldDefinition.resolve(schema, key));
				}
			} else if (selector instanceof ReferenceIn referenceIn) {
				final ReferenceSchemaContract selectedReference = schema.getReference(referenceIn.getReferenceName())
					.orElseThrow(() -> new ReferenceNotFoundException(referenceIn.getReferenceName(), schema));
				final FilterConstraint[] children = referenceIn.getChildren().length == 0 ?
					new FilterConstraint[]{AttributeIn.all()} : referenceIn.getChildren();
				for (final FulltextFieldDefinition field : selectFields(schema, selectedReference, children, scope)) {
					selected.putIfAbsent(field.key(), field);
				}
			} else if (!(selector instanceof EntityIn)) {
				throw new EvitaInvalidUsageException("Unsupported place selector `" + selector + "`!");
			}
		}
		return canonicalFields(schema, scope, selected);
	}

	/**
	 * Retains selected full keys in plain-search order, keeping analysis groups and score accumulation unchanged.
	 *
	 * @param schema schema declaring all eligible own places
	 * @param scope processed scope
	 * @param selected validated places keyed by kind, reference and name
	 * @return the restriction of plain search to the selected places
	 */
	@Nonnull
	private static FulltextFieldDefinition[] canonicalFields(
		@Nonnull EntitySchemaContract schema, @Nonnull Scope scope,
		@Nonnull Map<FulltextFieldKey, FulltextFieldDefinition> selected
	) {
		final List<FulltextFieldDefinition> fields = new ArrayList<>(selected.size());
		for (final FulltextFieldDefinition field : collectSearchableFields(schema, scope)) {
			if (selected.containsKey(field.key())) {
				fields.add(field);
			}
		}
		return fields.toArray(FulltextFieldDefinition[]::new);
	}

	/**
	 * Collects every field of the collection that is searchable in the scope: its entity attributes, global ones
	 * included, the attributes of each of its references, and its associated data. A reflected reference whose
	 * original is not available yet contributes only its locally declared attributes, see
	 * {@link FulltextFieldDefinition#availableReferenceAttributes(ReferenceSchemaContract)}.
	 *
	 * @param entitySchema schema of the queried collection
	 * @param scope        the scope
	 * @return the searchable fields, empty when there is none
	 */
	@Nonnull
	private static FulltextFieldDefinition[] collectSearchableFields(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull Scope scope
	) {
		final List<FulltextFieldDefinition> fields = new ArrayList<>(8);
		for (final AttributeSchemaContract attributeSchema : entitySchema.getAttributes().values()) {
			if (attributeSchema.isSearchableInScope(scope)) {
				fields.add(FulltextFieldDefinition.resolve(entitySchema,
					FulltextFieldKey.attribute(attributeSchema.getName())));
			}
		}
		for (final ReferenceSchemaContract referenceSchema : entitySchema.getReferences().values()) {
			for (final AttributeSchemaContract attributeSchema :
				FulltextFieldDefinition.availableReferenceAttributes(referenceSchema).values()) {
				if (attributeSchema.isSearchableInScope(scope)) {
					fields.add(new FulltextFieldDefinition(
						FulltextFieldKey.referenceAttribute(referenceSchema.getName(), attributeSchema.getName()),
						attributeSchema.getAnalyzer(), attributeSchema.getLengthPivot()));
				}
			}
		}
		for (final AssociatedDataSchemaContract associatedDataSchema : entitySchema.getAssociatedData().values()) {
			if (associatedDataSchema.isSearchableInScope(scope)) {
				fields.add(FulltextFieldDefinition.resolve(entitySchema,
					FulltextFieldKey.associatedData(associatedDataSchema.getName())));
			}
		}
		return fields.toArray(FulltextFieldDefinition[]::new);
	}

	/**
	 * One analyzer's searched fields and alternatives aligned with the shared query words.
	 *
	 * @param source schema-only composed origin, null for own fields
	 * @param analyzer the shared compiled content identity
	 * @param fields the fields searched in this scope
	 * @param alternatives per word, index 0 the original and then each part, each with its analyzed alternatives;
	 *                     empty where the chain dropped it
	 * @param surfaces per word, aligned with `alternatives`, the typed terms normalized by the query surface chain for
	 *                 the surface-form lane; empty where that chain dropped them
	 * @param fragments the final word's unfinished fragments, index 0 the original and then each part, normalized
	 *                  around stop removal and stemming; empty wherever the unfinished-word policy does not apply,
	 *                  which includes every part but the last
	 */
	private record AnalyzedFieldGroup(
		@Nonnull CompiledFulltextAnalyzer analyzer, @Nonnull FulltextFieldDefinition[] fields,
		@Nonnull String[][][] alternatives, @Nonnull String[][][] surfaces, @Nonnull String[][] fragments,
		@Nullable SearchableSource source
	) { }

	/**
	 * Obtains exact query alternatives for a single analyzer using the planner's text-aware split and word chains.
	 * Each outer row is a mandatory query word; its inner rows contain the original's and its parts' alternatives.
	 * An empty term array marks a dropped word part, and a word all of whose parts are dropped is dropped. The outer
	 * array retains the pre-filter word count that {@link FulltextPhaseOneScorer#MAX_QUERY_TOKENS} limits.
	 *
	 * @param analyzer the catalog's compiled chains
	 * @param text the sample query text
	 * @param indexTerms exact terms of the sample corpus, used by folded stop-word recognition
	 * @return alternatives grouped exactly as in a homogeneous textMatches query
	 */
	@Nonnull
	public static String[][][] analyzeAlternatives(
		@Nonnull CompiledFulltextAnalyzer analyzer, @Nonnull String text, @Nonnull Set<String> indexTerms
	) {
		final TokenCollector collector = new TokenCollector();
		analyzer.textSplitting().analyze(text, collector);
		final QueryToken[] words = collector.getTokens();
		final String[][][] alternatives = analyzeGroups(analyzer, words, true);
		for (int i = 0; i < words.length; i++) {
			for (int part = 0; part < alternatives[i].length; part++) {
				final String[] terms = alternatives[i][part];
				if (isDropped(analyzer, words[i].wordAt(part).surfaceForm(), terms.length == 0,
					() -> Arrays.stream(terms).anyMatch(indexTerms::contains))) {
					alternatives[i][part] = new String[0];
				}
			}
		}
		return alternatives;
	}

	/**
	 * Groups a walkthrough sample as the planner groups a query, over a text-aware query splitting chain the caller
	 * compiled from the analyzer's query text and splitting steps. The splitting term supplies the surface when a
	 * provider reports offsets outside the NFC text. The offsets are still reported verbatim.
	 *
	 * @param splitting the compiled text-aware query splitting chain
	 * @param text the sample to split
	 * @return the original words and their split parts before any words operations
	 */
	@Nonnull
	public static QueryWords splitWordsForWalkthrough(@Nonnull FulltextAnalyzer splitting, @Nonnull String text) {
		final Map<QueryToken, List<StepToken>> occurrences = new IdentityHashMap<>();
		final WalkthroughTokenCollector collector = new WalkthroughTokenCollector(occurrences);
		final int length = Normalizer.normalize(text, Normalizer.Form.NFC).length();
		final int[] position = {-1};
		splitting.analyze(text, (term, surface, start, end, increment) -> {
			position[0] += increment;
			collector.accept(term, start >= 0 && start <= end && end <= length ? surface : () -> term,
				start, end, position[0]);
		});
		return new QueryWords(collector.getTokens(), occurrences);
	}

	/**
	 * Obtains each original search word with its surface, NFC offsets and exact alternatives, in text order.
	 *
	 * @param analyzer the production compiled chains for a single analyzer
	 * @param words the result of the production query split
	 * @param indexTerms exact terms of the sample corpus used by folded stop-word recognition
	 * @return the original words and their alternatives, including dropped words
	 */
	@Nonnull
	public static List<AnalyzedQueryWord> analyzeWords(
		@Nonnull CompiledFulltextAnalyzer analyzer, @Nonnull QueryWords words, @Nonnull Set<String> indexTerms
	) {
		final List<AnalyzedQueryWord> result = new ArrayList<>(words.tokens.length);
		for (final QueryToken word : words.tokens) {
			final List<List<String>> alternatives = new ArrayList<>(word.wordCount());
			for (int i = 0; i < word.wordCount(); i++) {
				final QueryToken part = word.wordAt(i);
				final Set<String> terms = analyzeWord(analyzer.textSplitWord(), part);
				alternatives.add(isDropped(analyzer, part.surfaceForm(), terms.isEmpty(),
					() -> terms.stream().anyMatch(indexTerms::contains)) ? List.of() : List.copyOf(terms));
			}
			final int startOffset = words.requireOccurrences(word).getFirst().startOffset();
			result.add(new AnalyzedQueryWord(word.surfaceForm(), startOffset, word.endOffset(), alternatives));
		}
		return List.copyOf(result);
	}

	/**
	 * One original word and the results of exact query analysis for it and its split parts.
	 *
	 * @param surface the original surface, or the splitting term if the offsets cannot address it
	 * @param startOffset inclusive start in the NFC query
	 * @param endOffset exclusive end in the NFC query
	 * @param alternatives distinct terms of the original word followed by groups for each split part
	 */
	public record AnalyzedQueryWord(
		@Nonnull String surface, int startOffset, int endOffset, @Nonnull List<List<String>> alternatives
	) {
		/**
		 * Freezes the original word's alternatives and those of each part.
		 *
		 * @param surface the original word's display surface
		 * @param startOffset inclusive start in the NFC query
		 * @param endOffset exclusive end in the NFC query
		 * @param alternatives distinct terms for the original word and each split part
		 */
		public AnalyzedQueryWord {
			alternatives = List.copyOf(alternatives.stream().map(List::copyOf).toList());
		}
	}

	/** The production query grouping retained for the walkthrough's word limit, rows and verdict. */
	public static final class QueryWords {
		/** Original words of the query split, each with its split parts, in text order. */
		@Nonnull private final QueryToken[] tokens;
		/** Split tokens each original word and part was collected from, keyed by the token instance. */
		@Nonnull private final Map<QueryToken, List<StepToken>> occurrences;

		/**
		 * Takes ownership of freshly collected query words.
		 *
		 * @param tokens original words with their parts
		 * @param occurrences split tokens associated with each original or part by identity
		 */
		private QueryWords(@Nonnull QueryToken[] tokens, @Nonnull Map<QueryToken, List<StepToken>> occurrences) {
			this.tokens = tokens;
			this.occurrences = occurrences;
		}

		/**
		 * Counts original words before any filtering in the words phase.
		 *
		 * @return number of original words
		 */
		public int size() {
			return this.tokens.length;
		}

		/**
		 * Applies the keyword chain once per distinct source term in each original word and part, then projects
		 * its alternatives onto every occurrence of that term.
		 *
		 * @param prefix the keyword-based query words prefix owned by the caller
		 * @return alternatives deduplicated and ordered by originating position
		 */
		@Nonnull
		public List<StepToken> analyzePrefix(@Nonnull FulltextAnalyzer prefix) {
			final Set<StepToken> result = CollectionUtils.createLinkedHashSet(this.tokens.length);
			for (final QueryToken word : this.tokens) {
				for (int i = 0; i < word.wordCount(); i++) {
					final QueryToken part = word.wordAt(i);
					final List<StepToken> sources = requireOccurrences(part);
					for (final String sourceTerm : part.terms()) {
						final Set<String> alternatives = CollectionUtils.createLinkedHashSet(4);
						analyzeTerm(prefix, sourceTerm, alternatives);
						for (final StepToken source : sources) {
							if (sourceTerm.equals(source.term())) {
								for (final String term : alternatives) {
									result.add(new StepToken(term, source.startOffset(), source.endOffset(),
										source.position(), source.wordPosition()));
								}
							}
						}
					}
				}
			}
			return result.stream().sorted(Comparator.comparingInt(StepToken::position)).toList();
		}

		/**
		 * Returns the split tokens that produced an analyzed word or part.
		 *
		 * @param token original word or part collected by the walkthrough splitter
		 * @return the split occurrences in emission order
		 */
		@Nonnull
		private List<StepToken> requireOccurrences(@Nonnull QueryToken token) {
			final List<StepToken> sources = this.occurrences.get(token);
			Assert.isPremiseValid(sources != null && !sources.isEmpty(),
				() -> "Analyzer trace recorded no split occurrences for the word ending at " + token.endOffset() + ".");
			return sources;
		}
	}

	/**
	 * Applies the exact query-word dropping rule before expansion or unfinished-word policy.
	 * @param analyzer compiled stop-word preparations
	 * @param surface original query-word surface
	 * @param noAlternatives whether the word chain emitted no terms
	 * @param knownToIndex lazy exact-term collision probe in the searched corpus
	 * @return whether the word chain dropped the word or it is an unrepresented folded stop word
	 */
	private static boolean isDropped(
		@Nonnull CompiledFulltextAnalyzer analyzer, @Nonnull String surface, boolean noAlternatives,
		@Nonnull BooleanSupplier knownToIndex
	) {
		return noAlternatives || analyzer.isFoldedStopWord(surface) && !knownToIndex.getAsBoolean();
	}

	/**
	 * Runs a group's word chain over every term of each shared word, separately for the original and each of its
	 * parts. Position increments emitted inside the word chain never create a new query word; every nonempty emitted
	 * term is an alternative of the original or part it was analyzed from.
	 * After the raw split the chain applies the group's query text phase to each word first; after the text-aware
	 * split the words have been through that phase already, and the chain without it keeps a text step that is not
	 * idempotent from changing them a second time.
	 *
	 * @param analyzer the group's compiled chains
	 * @param words the locale's shared words
	 * @param textSplit whether the words come from the text-aware split, which applied the common query text phase
	 * @return alternatives aligned with shared words, each containing the original then its offset-distinct parts
	 */
	@Nonnull
	private static String[][][] analyzeGroups(
		@Nonnull CompiledFulltextAnalyzer analyzer, @Nonnull QueryToken[] words, boolean textSplit
	) {
		final FulltextAnalyzer wordChain = textSplit ? analyzer.textSplitWord() : analyzer.word();
		final String[][][] alternatives = new String[words.length][][];
		for (int i = 0; i < words.length; i++) {
			alternatives[i] = new String[words[i].wordCount()][];
			for (int part = 0; part < alternatives[i].length; part++) {
				alternatives[i][part] = analyzeWord(wordChain, words[i].wordAt(part)).toArray(String[]::new);
			}
		}
		return alternatives;
	}

	/**
	 * Runs the keyword chain separately on every split term, retaining distinct nonempty alternatives.
	 *
	 * @param chain the production word chain or one of its prefixes
	 * @param word terms at one original-word or split-part span
	 * @return the distinct alternatives in emission order
	 */
	@Nonnull
	private static Set<String> analyzeWord(@Nonnull FulltextAnalyzer chain, @Nonnull QueryToken word) {
		final Set<String> terms = CollectionUtils.createLinkedHashSet(4);
		for (final String term : word.terms()) {
			analyzeTerm(chain, term, terms);
		}
		return terms;
	}

	/**
	 * Analyzes one split term through a keyword chain, adding its nonempty alternatives in emission order.
	 *
	 * @param chain the production word chain or one of its prefixes
	 * @param term the emitted splitting term
	 * @param terms destination for distinct alternatives
	 */
	private static void analyzeTerm(
		@Nonnull FulltextAnalyzer chain, @Nonnull String term, @Nonnull Set<String> terms
	) {
		chain.analyze(term, (value, surface, start, end, increment) -> {
			if (!value.isEmpty()) {
				terms.add(value);
			}
		});
	}

	/**
	 * Prepares lane lookup words from shared split terms. The text-aware variant keeps splitting transformations
	 * while applying the profile's query text phase exactly once.
	 * @param analyzer profile's cached query surface preparation
	 * @param words shared split words and their parts
	 * @param textSplit whether shared splitting already applied the query text phase
	 * @return normalized lane words aligned with the analyzed stem alternatives
	 */
	@Nonnull
	private static String[][][] analyzeSurfaces(
		@Nonnull CompiledFulltextAnalyzer analyzer, @Nonnull QueryToken[] words, boolean textSplit
	) {
		final FulltextAnalyzer chain = textSplit ? analyzer.textSplitSurface() : analyzer.surface();
		final String[][][] surfaces = new String[words.length][][];
		for (int i = 0; i < words.length; i++) {
			surfaces[i] = new String[words[i].wordCount()][];
			for (int part = 0; part < surfaces[i].length; part++) {
				final Set<String> terms = CollectionUtils.createLinkedHashSet(2);
				for (final String term : words[i].wordAt(part).terms()) {
					chain.analyze(term, (value, surface, start, end, increment) -> {
						if (!value.isEmpty()) {
							terms.add(value);
						}
					});
				}
				surfaces[i][part] = terms.toArray(String[]::new);
			}
		}
		return surfaces;
	}

	/**
	 * Analyzes text into mandatory query words, regrouping split originals and their parts by offset containment.
	 * Position increments do not define groups: a flattened word-number graph gives the second part increment one.
	 * The original or any part satisfies the word. Ranking counts covered parts, with an original hit covering all
	 * parts, so complete coverage precedes partial matches before the matched-word byte saturates. Ordinary words
	 * still count once.
	 *
	 * A term spanning exactly the current word's corrected offsets is an alternative of it. A term whose span lies
	 * strictly inside is a part, terms of one span sharing that part. A term starting before the word, ending after it
	 * or starting at its end begins the next word.
	 *
	 * The caller supplies text-aware splitting only when every group's resolved query text phase is equal.
	 * With heterogeneous phases it supplies raw splitting: a word boundary a group's text step removes is then
	 * not removed for that group. Either choice is independent of group iteration order. Length-changing text
	 * readers must correct offsets to the original NFC input. When final-word offsets do not reach that input
	 * end, the final word is treated as finished, disabling prefix and open-ended expansion.
	 *
	 * @param analyzer the shared splitting chain, optionally preceded by the common query text phase
	 * @param text     the text of the query
	 * @return the words in text order, each carrying its offset-distinct parts; empty when the analysis produced no
	 *         term
	 * @throws EvitaInvalidUsageException when the text has more words than the scorer can count
	 */
	@Nonnull
	static QueryToken[] analyze(@Nonnull FulltextAnalyzer analyzer, @Nonnull String text) {
		final TokenCollector collector = new TokenCollector();
		analyzer.analyze(text, collector);
		final QueryToken[] tokens = collector.getTokens();
		Assert.isTrue(
			tokens.length <= FulltextPhaseOneScorer.MAX_QUERY_TOKENS,
			() -> new EvitaInvalidUsageException(
				"The text of `textMatches` consists of " + tokens.length + " words, at most " +
					FulltextPhaseOneScorer.MAX_QUERY_TOKENS + " are supported!"
			)
		);
		return tokens;
	}

	/**
	 * Expands each group's alternatives only in its current field generations. A shared word leaves the query only
	 * when every group with a current field drops its original and all of its parts. Groups without current fields do
	 * not participate. A group drops a word its chain removed and a folded stop word with no exact collision in
	 * its selected current fields. Excluded and retired fields have no vote. A dropped unfinished final word still
	 * stays while its fragment completes to a longer dictionary term, so that a stop word on the way to a longer word
	 * can be finished; typo neighbours alone never keep it. A kept word with no expansion remains a word that matches
	 * nothing.
	 *
	 * The unfinished-word policy applies to the final word's original and its last part only. A split word lays its
	 * expansions out as the original's, then each part's, and its row of part ends marks where each range ends; the
	 * formula receives the rows only when some word is split. The original's range keeps no inexact term a part
	 * matched exactly in the same field, so a part reached by the original's typo leg is credited as that part only.
	 * Before flattening, the postings budget visits the collected group/part batches in their production order.
	 * A word emptied by that cut remains mandatory, making the query match nothing. The completion gate applies again
	 * after the cut: a batch whose last completion was cut leaves, and a final word left with no batch leaves the query
	 * as if it had been closed, with the remaining words priced again for their own count.
	 *
	 * @param context query context resolving snapshot indexes and owner partitions
	 * @param entitySchema owner collection schema
	 * @param scope owner scope
	 * @param locale query locale
	 * @param ownIndex already resolved owner index, null when the owner has no own indexed text
	 * @param groups the analyzed groups and their schema field identities
	 * @param tokens the shared words with their original surface forms and their split parts
	 * @param unfinished whether the raw text ends with an unclosed word
	 * @param expansion query-local walkers and submitted-search policy shared across scopes and groups
	 * @param documentCount cardinality of the scope global index's locale bitmap, known before query execution
	 * @param scoringPolicy schema place weights and coefficient
	 * @param sourceIdentity structural search origin, excluding the processed scopes used by preparation
	 * @param evidence empty evidence for this memo miss, filled before every return and carrying the reason when the
	 *                 result is empty, or null when preparation facts are not requested. The text-matching and
	 *                 explained-entities outputs also record expansion rows with each field view and budget pass
	 * @param expansionTextSplit whether the shared split applied query text analysis, used only when recording
	 * @return retained union preparation used directly at top level and as the reference matcher's scoring input,
	 *         or empty when no word survives preparation
	 */
	@Nonnull
	private static Formula prepareUnionFormula(
		@Nonnull QueryPlanningContext context, @Nonnull EntitySchemaContract entitySchema, @Nonnull Scope scope,
		@Nonnull Locale locale, @Nullable FulltextIndex ownIndex, @Nonnull List<AnalyzedFieldGroup> groups,
		@Nonnull QueryToken[] tokens, boolean unfinished, @Nonnull FulltextTermExpansion expansion, int documentCount,
		@Nonnull FulltextScoringPolicy scoringPolicy, @Nonnull SourceIdentity sourceIdentity,
		@Nullable FulltextPreparationEvidence evidence, boolean expansionTextSplit
	) {
		final boolean recordExpansionDetails;
		if (evidence == null) {
			recordExpansionDetails = false;
		} else {
			final TextMatchesOccurrenceDemand rootDemand = context.getRootTextMatchesOccurrenceDemand();
			recordExpansionDetails = rootDemand.contains(TextMatchesOccurrenceDemand.Output.TEXT_MATCHING) ||
				rootDemand.contains(TextMatchesOccurrenceDemand.Output.EXPLAINED_ENTITIES);
			if (recordExpansionDetails) {
				evidence.requestExpansion();
			}
		}
		final PreparationDetails detail = evidence == null ? null :
			new PreparationDetails(groups.size(), tokens, unfinished, recordExpansionDetails);
		final List<int[]> fieldIds = new ArrayList<>(groups.size());
		boolean composed = false;
		for (final AnalyzedFieldGroup group : groups) {
			composed |= group.source() != null;
		}
		final Map<Integer, Place> placeIdentities = new HashMap<>();
		final float[] ownWeights = new float[ownIndex == null ? 0 : ownIndex.getFieldCount()];
		final List<float[]> weights = composed ? new ArrayList<>(groups.size()) : null;
		final List<FulltextIndex> indexes = composed ? new ArrayList<>(groups.size()) : null;
		final FulltextPostingsBudget.TermPreparation[] preparations = composed ?
			new FulltextPostingsBudget.TermPreparation[groups.size()] : null;
		final Map<String, FulltextTermLifter> lifters = composed ? CollectionUtils.createHashMap(4) : null;
		for (int g = 0; g < groups.size(); g++) {
			final AnalyzedFieldGroup group = groups.get(g);
			final SearchableSource source = group.source();
			if (detail != null) {
				final Set<String> analyzers = CollectionUtils.createLinkedHashSet(group.fields().length);
				for (final FulltextFieldDefinition field : group.fields()) {
					analyzers.add(field.analyzer());
				}
				detail.groups.add(new SearchGroup(g, List.copyOf(analyzers),
					source == null ? null : source.reference().getName(), source == null ? null : source.scope()));
			}
			final FulltextIndex index;
			final float[] fieldWeights;
			final int[] places;
			final FulltextScoringPolicy policy;
			if (source == null) {
				index = ownIndex;
				fieldWeights = ownWeights;
				places = null;
				policy = scoringPolicy;
			} else {
				final GlobalEntityIndex global = context.getGlobalEntityIndexIfExists(
					source.schema().getName(), source.scope()).orElse(null);
				index = global == null ? null : global.getFulltextIndex(locale);
				fieldWeights = new float[index == null ? 0 : index.getFieldCount()];
				places = new int[fieldWeights.length];
				policy = context.getFulltextSchemaScoringPolicy(source.schema());
			}
			final int[] ids = new int[group.fields().length];
			int count = 0;
			for (final FulltextFieldDefinition field : group.fields()) {
				final int id = index == null ? FulltextIndex.UNKNOWN_FIELD_ID : index.getFieldId(field.key());
				final boolean current = id != FulltextIndex.UNKNOWN_FIELD_ID && index.isFieldCurrent(
					id, group.analyzer().fingerprint().index(), field.lengthPivot());
				if (detail != null) {
					final SkipReason skipped;
					if (current) {
						skipped = null;
					} else if (index == null) {
						skipped = SkipReason.NO_INDEX;
					} else if (id == FulltextIndex.UNKNOWN_FIELD_ID) {
						skipped = SkipReason.UNKNOWN_FIELD;
					} else {
						skipped = SkipReason.OUTDATED;
					}
					detail.places.add(new PreparationPlace(g,
						new Place(source == null ? null : source.reference().getName(), field.key()), skipped));
				}
				if (current) {
					ids[count++] = id;
					final double weight = (double) policy.weight(field.key()) *
						(source == null ? 1f : scoringPolicy.referenceWeight(source.reference().getName()));
					fieldWeights[id] = (float) Math.min(Float.MAX_VALUE, weight);
					// own terms keep their field id, lifted composed terms carry the source's place id; both map to
					// the owner-namespace place whose ordering weight the formula looks up at scoring time
					placeIdentities.put(source == null ? id : source.places().get(field.key()),
						new Place(source == null ? null : source.reference().getName(), field.key()));
					if (source != null) {
						places[id] = source.places().get(field.key());
					}
				}
			}
			fieldIds.add(Arrays.copyOf(ids, count));
			if (composed) {
				indexes.add(index);
				weights.add(fieldWeights);
			}
			if (source != null) {
				final FulltextTermLifter lifter = lifters.computeIfAbsent(source.reference().getName(),
					ignored -> new FulltextTermLifter((target, attempt) ->
						ownersOf(context, entitySchema, source.reference(), scope, target, attempt)));
				preparations[g] = (term, remaining, attempt) ->
					lifter.prepare(term, places[term.fieldId()], remaining, attempt);
			}
		}
		final List<ExpandedTerm[][]> expandedTokens = new ArrayList<>(tokens.length);
		final int[] partCounts = new int[tokens.length];
		// Batches of the final word admitted only for their completion, null when there are none.
		boolean[] completionOnly = null;
		boolean finalWordOrdinary = false;
		for (int i = 0; i < tokens.length; i++) {
			final int partCount = tokens[i].wordCount();
			if (detail != null) {
				detail.outcomes[i] = new WordOutcome[groups.size()][];
			}
			final List<List<ExpandedTerm>> batches = new ArrayList<>(groups.size() * partCount);
			for (int b = 0; b < groups.size() * partCount; b++) {
				batches.add(List.of());
			}
			boolean kept = false;
			for (int g = 0; g < groups.size(); g++) {
				final int[] selectedIds = fieldIds.get(g);
				if (selectedIds.length == 0) {
					continue;
				}
				final AnalyzedFieldGroup group = groups.get(g);
				final FulltextIndex groupIndex = composed ? indexes.get(g) : ownIndex;
				final float[] groupWeights = composed ? weights.get(g) : ownWeights;
				final WordOutcome[] outcomes = detail == null ? null : new WordOutcome[partCount];
				if (detail != null) {
					detail.outcomes[i][g] = outcomes;
				}
				for (int part = 0; part < partCount; part++) {
					final QueryToken word = tokens[i].wordAt(part);
					final String[] alternatives = group.alternatives()[i][part];
					final boolean lastUnfinished = unfinished && i == tokens.length - 1 &&
						(part == 0 || part == partCount - 1);
					final String[] fragments = lastUnfinished ? group.fragments()[part] : new String[0];
					final boolean hasFragment = expansion.expandsUnfinishedWord(fragments, lastUnfinished);
					// Stop recognition depends on exact corpus collisions, never on a fuzzy neighbour.
					final boolean dropped = isDropped(group.analyzer(), word.surfaceForm(), alternatives.length == 0,
						() -> isKnownToIndex(groupIndex, selectedIds, alternatives));
					if (outcomes != null && dropped) {
						outcomes[part] = alternatives.length == 0 ? WordOutcome.CHAIN_EMPTY : WordOutcome.STOP_WORD;
					}
					if (dropped && !hasFragment) {
						continue;
					}
					final FulltextExpansionEvidence expansionEvidence =
						recordExpansionDetails ? new FulltextExpansionEvidence() : null;
					final List<ExpandedTerm> expanded = expansion.expand(
						groupIndex, fieldIds.get(g), groupWeights, alternatives, group.surfaces()[i][part], fragments,
						lastUnfinished, expansionEvidence);
					if (expansionEvidence != null) {
						detail.recordExpansion(
							new PreparationDetails.UnbudgetedBatch(new ExpansionPosition(i, g, part),
								List.copyOf(expanded), expansionEvidence, alternatives,
								group.surfaces()[i][part], fragments),
							groupIndex, fieldIds.get(g), group, context, locale, expansionTextSplit
						);
					}
					if (dropped && !containsCompletion(expanded)) {
						continue;
					}
					batches.set(g * partCount + part, expanded);
					kept = true;
					if (outcomes != null) {
						outcomes[part] = dropped ? WordOutcome.KEPT_FOR_COMPLETION : WordOutcome.SEARCHED;
					}
					if (dropped) {
						// Only the final word takes the unfinished policy, so only its batches get here.
						if (completionOnly == null) {
							completionOnly = new boolean[batches.size()];
						}
						completionOnly[g * partCount + part] = true;
					} else if (i == tokens.length - 1) {
						finalWordOrdinary = true;
					}
				}
			}
			if (kept) {
				if (partCount > 1) {
					// A field belongs to one analyzer group, so exact part collisions stay within that group.
					for (int g = 0; g < groups.size(); g++) {
						dropTermsPartsMatchExactly(batches.subList(g * partCount, (g + 1) * partCount),
							recordExpansionDetails ? detail.exactPartDrops : null);
					}
				}
				final ExpandedTerm[][] collected = new ExpandedTerm[batches.size()][];
				for (int b = 0; b < batches.size(); b++) {
					collected[b] = batches.get(b).toArray(ExpandedTerm[]::new);
				}
				partCounts[expandedTokens.size()] = partCount;
				expandedTokens.add(collected);
				if (detail != null) {
					detail.originalWords.add(i);
				}
			}
		}
		if (expandedTokens.isEmpty()) {
			if (detail != null) {
				final EmptyReason reason = fieldIds.stream().anyMatch(ids -> ids.length > 0) ?
					EmptyReason.ALL_WORDS_DROPPED : EmptyReason.NO_CURRENT_PLACE;
				detail.fill(evidence, reason, null, placeIdentities);
			}
			return EmptyFormula.INSTANCE;
		}
		ExpandedTerm[][][] words = expandedTokens.toArray(ExpandedTerm[][][]::new);
		ExpandedTerm[][][] retained = retain(
			words, documentCount, preparations, partCounts, recordExpansionDetails ? detail.newBudgetRun() : null
		);
		if (completionOnly != null) {
			// The completion gate applies again to the batches whose last completion the cut removed.
			final int last = words.length - 1;
			final ExpandedTerm[][] finalWord = retained[last].clone();
			boolean admitted = finalWordOrdinary;
			for (int b = 0; b < completionOnly.length; b++) {
				if (completionOnly[b]) {
					if (containsCompletion(Arrays.asList(finalWord[b])) ||
						!containsCompletion(Arrays.asList(words[last][b]))) {
						admitted = true;
					} else {
						finalWord[b] = new ExpandedTerm[0];
						if (detail != null) {
							final int partCount = partCounts[last];
							detail.outcomes[tokens.length - 1][b / partCount][b % partCount] = WordOutcome.WITHDRAWN;
						}
					}
				}
			}
			if (!admitted) {
				if (detail != null) {
					detail.originalWords.removeLast();
					if (last == 0) {
						detail.fill(evidence, EmptyReason.FINAL_WORD_WITHDRAWN, null, placeIdentities);
					}
				}
				if (last == 0) {
					return EmptyFormula.INSTANCE;
				}
				// The word leaves as if it had been closed, so the remaining words are priced for their own count.
				words = Arrays.copyOf(words, last);
				retained = retain(
					words, documentCount, preparations, partCounts,
					recordExpansionDetails ? detail.newBudgetRun() : null
				);
			} else {
				retained[last] = finalWord;
			}
		}
		final Formula formula = FulltextPostingsBudget.toFormula(
			retained, Arrays.copyOf(partCounts, words.length), scoringPolicy, placeIdentities, sourceIdentity);
		if (detail != null) {
			detail.fill(evidence, null, retained, placeIdentities);
		}
		return formula;
	}

	/** Mutable preparation facts confined to the recorded memo supplier until it fills the shared evidence. */
	private static final class PreparationDetails {
		/** Execution groups in expansion order. */
		private final List<SearchGroup> groups;
		/** Places in group and field order. */
		private final List<PreparationPlace> places;
		/** Shared word split, including dropped words. */
		private final QueryToken[] tokens;
		/** Whether the final word takes the unfinished policy. */
		private final boolean unfinished;
		/** Outcomes by original word, group and part. Groups without current fields have no part array. */
		private final WordOutcome[][][] outcomes;
		/** The original word position for each compacted word still admitted. */
		private final List<Integer> originalWords;

		/** Whether text matching or explained entities requires expansion and budget evidence. */
		private final boolean recordExpansionDetails;
		/** Expansion batches and target place maps keyed by execution group, empty unless expansion is recorded. */
		@Nonnull private final Map<Integer, UnbudgetedGroup> expansionGroups;
		/** Views removed before retention by an exact hit in a part. */
		@Nonnull private final Set<ExpandedTerm> exactPartDrops;
		/** Every budget pass, with the original word ids at the time it ran. */
		@Nonnull private final List<BudgetRun> budgetRuns;

		/**
		 * Starts collecting evidence for a memo miss.
		 *
		 * @param groupCount number of execution groups
		 * @param tokens shared split in original word order
		 * @param unfinished whether the final word is unfinished
		 * @param recordExpansionDetails whether to collect expansion and budget evidence
		 */
		private PreparationDetails(
			int groupCount, @Nonnull QueryToken[] tokens, boolean unfinished, boolean recordExpansionDetails
		) {
			this.groups = new ArrayList<>(groupCount);
			this.places = new ArrayList<>(groupCount);
			this.tokens = tokens;
			this.unfinished = unfinished;
			this.outcomes = new WordOutcome[tokens.length][][];
			this.originalWords = new ArrayList<>(tokens.length);
			this.recordExpansionDetails = recordExpansionDetails;
			this.expansionGroups = recordExpansionDetails ? CollectionUtils.createHashMap(groupCount) : Map.of();
			this.exactPartDrops = recordExpansionDetails
				? Collections.newSetFromMap(new IdentityHashMap<>()) : Set.of();
			this.budgetRuns = recordExpansionDetails ? new ArrayList<>(2) : List.of();
		}

		/**
		 * Saves a batch and the analysis details shared by its group.
		 * @param batch field views and the inputs that reached them
		 * @param index index walked by the expansion
		 * @param fields current field ids of this group in the searched index
		 * @param group analyzer, fields and source of the expansion
		 * @param context planning context holding the analyzer registry and catalog schema
		 * @param locale query locale
		 * @param expansionTextSplit whether the shared split applied the query text phase
		 */
		private void recordExpansion(
			@Nonnull UnbudgetedBatch batch, @Nonnull FulltextIndex index, @Nonnull int[] fields,
			@Nonnull AnalyzedFieldGroup group, @Nonnull QueryPlanningContext context, @Nonnull Locale locale,
			boolean expansionTextSplit
		) {
			final int groupId = batch.position().group();
			UnbudgetedGroup recorded = this.expansionGroups.get(groupId);
			if (recorded == null) {
				final SearchableSource source = group.source();
				final Map<Integer, Integer> targetPlaces;
				if (source == null) {
					targetPlaces = null;
				} else {
					targetPlaces = CollectionUtils.createHashMap(fields.length);
					for (final int field : fields) {
						targetPlaces.put(field, source.places().get(index.getFieldKey(field)));
					}
				}
				final String analyzerName = group.fields()[0].analyzer();
				final CompiledFulltextAnalyzer analyzer = group.analyzer();
				recorded = new UnbudgetedGroup(targetPlaces, new ArrayList<>(this.tokens.length),
					analyzer, expansionTextSplit, () -> compileVariantOrigins(context, analyzer, analyzerName, locale));
				this.expansionGroups.put(groupId, recorded);
			}
			recorded.batches().add(batch);
		}

		/**
		 * Compiles the caller-owned diagnostic word chains for a requested record.
		 * @param context planning context holding the analyzer registry
		 * @param analyzer the prepared analyzer used by the group
		 * @param analyzerName analyzer name of the group's first field
		 * @param locale query locale
		 * @return the diagnostic holder
		 */
		@Nonnull
		private static FulltextQueryVariants compileVariantOrigins(
			@Nonnull QueryPlanningContext context, @Nonnull CompiledFulltextAnalyzer analyzer,
			@Nonnull String analyzerName, @Nonnull Locale locale
		) {
			try {
				return context.getFulltextAnalyzerRegistry().compileQueryVariants(analyzer);
			} catch (RuntimeException ex) {
				if (ex instanceof EvitaError) {
					throw ex;
				}
				throw new GenericEvitaInternalError(
					"Cannot compile fulltext variant origins for analyzer " + analyzerName + ", locale " + locale + ".",
					ex
				);
			}
		}

		/**
		 * Captures the current word map before the pass can be followed by a withdrawal.
		 * @return fresh evidence to pass to retention
		 */
		@Nonnull
		private FulltextBudgetEvidence newBudgetRun() {
			final FulltextBudgetEvidence evidence = new FulltextBudgetEvidence();
			this.budgetRuns.add(new BudgetRun(evidence, List.copyOf(this.originalWords)));
			return evidence;
		}

		/**
		 * Publishes immutable word and place facts when the formula has been prepared.
		 *
		 * @param evidence shared memo entry to fill
		 * @param reason reason for an empty formula, null when the preparation produced a formula
		 * @param retained final terms supplied to the formula, null when the formula is empty because no word was
		 *                 admitted or the budget withdrew the only admitted word
		 * @param placeIdentities logical place identities used by the formula
		 */
		private void fill(
			@Nonnull FulltextPreparationEvidence evidence, @Nullable EmptyReason reason,
			@Nullable ExpandedTerm[][][] retained, @Nonnull Map<Integer, Place> placeIdentities
		) {
			final List<QueryWord> words = new ArrayList<>(this.tokens.length);
			for (int i = 0; i < this.tokens.length; i++) {
				final QueryToken token = this.tokens[i];
				final List<WordPart> parts = new ArrayList<>(token.wordCount() - 1);
				for (int part = 1; part < token.wordCount(); part++) {
					final QueryToken piece = token.wordAt(part);
					parts.add(new WordPart(piece.surfaceForm(), wordStartOffset(piece), piece.endOffset()));
				}
				final WordOutcome[][] inGroups = this.outcomes[i];
				final List<WordInGroup> groupsOfWord = new ArrayList<>(inGroups.length);
				for (int g = 0; g < inGroups.length; g++) {
					if (inGroups[g] != null) {
						groupsOfWord.add(new WordInGroup(
							g, Arrays.asList(inGroups[g]), List.of(), List.of(), List.of()
						));
					}
				}
				words.add(new QueryWord(i, token.surfaceForm(), wordStartOffset(token), token.endOffset(),
					this.unfinished && i == this.tokens.length - 1, parts, groupsOfWord));
			}
			if (this.recordExpansionDetails) {
				evidence.fill(reason, this.groups, this.places, words, this.originalWords,
					assembleExpansion(retained, placeIdentities));
			} else {
				evidence.fill(reason, this.groups, this.places, words, this.originalWords);
			}
		}

		/**
		 * Joins each original field view to its most recent pass and final formula membership by identity.
		 * @param retained final terms supplied to the formula, null when the formula is empty because no word was
		 *                 admitted or the budget withdrew the only admitted word
		 * @param placeIdentities logical place identities used by the formula
		 * @return untruncated expansion data and passes in execution order
		 */
		@Nonnull
		private SearchExpansion assembleExpansion(
			@Nullable ExpandedTerm[][][] retained, @Nonnull Map<Integer, Place> placeIdentities
		) {
			final Set<ExpandedTerm> finalViews = Collections.newSetFromMap(new IdentityHashMap<>());
			if (retained != null) {
				for (final ExpandedTerm[][] word : retained) {
					for (final ExpandedTerm[] batch : word) {
						Collections.addAll(finalViews, batch);
					}
				}
			}
			final Map<ExpandedTerm, FulltextBudgetEvidence.View> latestPass = new IdentityHashMap<>();
			for (final BudgetRun run : this.budgetRuns) {
				for (final FulltextBudgetEvidence.View view : run.evidence().views()) {
					latestPass.put(view.input(), view);
				}
			}
			final Map<ExpansionPosition, ExpansionBatch> batches =
				CollectionUtils.createHashMap(this.expansionGroups.size() * this.tokens.length);
			final Map<CompiledFulltextAnalyzer, List<UnbudgetedGroup>> groupsByAnalyzer =
				CollectionUtils.createHashMap(this.expansionGroups.size());
			for (final UnbudgetedGroup group : this.expansionGroups.values()) {
				groupsByAnalyzer.computeIfAbsent(group.analyzer(), ignored -> new ArrayList<>(1)).add(group);
			}
			for (final List<UnbudgetedGroup> groupsUsingAnalyzer : groupsByAnalyzer.values()) {
				try (final FulltextQueryVariants holder = groupsUsingAnalyzer.getFirst().variantCompiler().get()) {
					for (final UnbudgetedGroup group : groupsUsingAnalyzer) {
						for (final UnbudgetedBatch batch : group.batches()) {
							final List<WordVariant> variants = describeBatchVariants(batch, group, holder);
							final ExpansionBatch described = assembleExpansionBatch(
								batch, group.targetPlaces(), placeIdentities, finalViews, latestPass, variants);
							Assert.isPremiseValid(batches.putIfAbsent(batch.position(), described) == null,
								() -> "Fulltext expansion recorded twice at word/group/part " + batch.position() + ".");
						}
					}
				}
			}
			return new SearchExpansion(Map.copyOf(batches), List.copyOf(this.budgetRuns));
		}

		/**
		 * Merges the field views of each stem, resolving their places and final fates.
		 * @param batch field views and leg evidence in expansion order
		 * @param targetPlaces target-field-to-place map of a composed group, null for own fields
		 * @param placeIdentities logical place identities used by the formula
		 * @param finalViews views actually supplied to the formula
		 * @param latestPass last retention decision by original input view identity
		 * @param variants inputs to the batch, in the order received by each lane
		 * @return the batch's merged rows, variants and cap evidence
		 */
		@Nonnull
		private ExpansionBatch assembleExpansionBatch(
			@Nonnull UnbudgetedBatch batch, @Nullable Map<Integer, Integer> targetPlaces,
			@Nonnull Map<Integer, Place> placeIdentities, @Nonnull Set<ExpandedTerm> finalViews,
			@Nonnull Map<ExpandedTerm, FulltextBudgetEvidence.View> latestPass, @Nonnull List<WordVariant> variants
		) {
			final ExpansionPosition position = batch.position();
			final WordOutcome outcome = this.outcomes[position.word()][position.group()][position.part()];
			final List<ExpandedTerm> views = batch.views();
			final boolean composed = targetPlaces != null;
			final List<ExpansionRow> rows = new ArrayList<>();
			for (int start = 0; start < views.size();) {
				final String stem = views.get(start).term();
				int end = start;
				TermFate fate = TermFate.EXACT_PART_DROP;
				final List<ExpansionFieldView> fieldViews = new ArrayList<>();
				while (end < views.size() && views.get(end).term().equals(stem)) {
					final ExpandedTerm term = views.get(end++);
					final FulltextBudgetEvidence.View decision = latestPass.get(term);
					final TermFate candidate = expansionFate(term, outcome, finalViews, decision, composed, position);
					if (candidate.ordinal() < fate.ordinal()) {
						fate = candidate;
					}
					final Integer placeId =
						composed ? targetPlaces.get(term.fieldId()) : Integer.valueOf(term.fieldId());
					final Place place = placeId == null ? null : placeIdentities.get(placeId);
					Assert.isPremiseValid(place != null, "A fulltext expansion view has no place.");
					fieldViews.add(new ExpansionFieldView(term, place, composed ? decision : null));
				}
				rows.add(new ExpansionRow(List.copyOf(fieldViews), fate,
					selectVariantWitness(batch, views.get(start), variants)));
				start = end;
			}
			return new ExpansionBatch(List.copyOf(rows), batch.evidence(), variants);
		}

		/**
		 * Labels the expansion's array entries without changing their positional relationship with reaches.
		 * @param batch the original arrays passed to expansion
		 * @param group analyzer and text split used for the expansion
		 * @param holder the analyzer's diagnostic chains
		 * @return immutable query variants in expansion lane and array order
		 */
		@Nonnull
		private List<WordVariant> describeBatchVariants(
			@Nonnull UnbudgetedBatch batch, @Nonnull UnbudgetedGroup group, @Nonnull FulltextQueryVariants holder
		) {
			final ExpansionPosition position = batch.position();
			final String[] terms = this.tokens[position.word()].wordAt(position.part()).terms();
			final List<WordVariant> variants = new ArrayList<>(
				batch.analyzedInputs().length + batch.surfaceInputs().length + batch.fragmentInputs().length);
			appendLaneVariants(variants, position.part(), VariantLane.ANALYZED, batch.analyzedInputs(),
				terms, group, holder);
			appendLaneVariants(variants, position.part(), VariantLane.SURFACE_FORM, batch.surfaceInputs(),
				terms, group, holder);
			appendLaneVariants(variants, position.part(), VariantLane.FRAGMENT, batch.fragmentInputs(),
				terms, group, holder);
			return List.copyOf(variants);
		}

		/**
		 * Joins diagnostic origins to the expansion inputs and checks that replay emitted the same terms.
		 * @param variants destination in expansion array order
		 * @param part position of the original word or part
		 * @param lane which expansion input array to describe
		 * @param inputs terms actually passed to the expansion
		 * @param terms source terms of the shared split
		 * @param group analyzer and text split used for the expansion
		 * @param holder caller-owned diagnostic chains
		 */
		private static void appendLaneVariants(
			@Nonnull List<WordVariant> variants, int part, @Nonnull VariantLane lane, @Nonnull String[] inputs,
			@Nonnull String[] terms, @Nonnull UnbudgetedGroup group, @Nonnull FulltextQueryVariants holder
		) {
			if (inputs.length == 0) {
				return;
			}
			final CompiledFulltextAnalyzer analyzer = group.analyzer();
			final boolean textSplit = group.textSplit();
			final List<FulltextQueryVariant> diagnosed;
			try {
				diagnosed = switch (lane) {
					case ANALYZED -> holder.ofWord(terms, textSplit);
					case SURFACE_FORM -> FulltextQueryVariants.ofUnstemmed(
						textSplit ? analyzer.textSplitSurface() : analyzer.surface(), terms);
					case FRAGMENT -> FulltextQueryVariants.ofUnstemmed(
						textSplit ? analyzer.textSplitFragment() : analyzer.fragment(), terms);
				};
			} catch (RuntimeException ex) {
				if (ex instanceof EvitaError) {
					throw ex;
				}
				throw new GenericEvitaInternalError(
					"Failed to read fulltext variant origins in " + lane + " for part " + part + ".", ex
				);
			}
			if (diagnosed == null) {
				// Extension spans have no replay. Keep the actual input positions used by the expansion witnesses.
				for (final String input : inputs) {
					variants.add(new WordVariant(part, lane, input, null, null, List.of()));
				}
				return;
			}

			Assert.isPremiseValid(diagnosed.size() == inputs.length,
				() -> "Fulltext variant replay in " + lane + " for part " + part + " produced " +
					diagnosed.size() + " terms, expected " + inputs.length + ".");
			final Map<String, FulltextQueryVariant> origins = CollectionUtils.createHashMap(inputs.length);
			for (final FulltextQueryVariant variant : diagnosed) {
				origins.put(variant.term(), variant);
			}
			for (final String input : inputs) {
				final FulltextQueryVariant origin = origins.get(input);
				Assert.isPremiseValid(origin != null,
					() -> "Fulltext variant replay in " + lane + " for part " + part + " omitted input " + input + ".");
				variants.add(new WordVariant(
					part, lane, input, origin.from(), origin.unchanged(), origin.synonymSpellings()
				));
			}
		}

		/**
		 * Picks the first ordinary, unknown or synonym reach, in that preference order. Only the winning class
		 * and distance qualify because a field heap may have evicted reaches at worse distances.
		 * @param batch expansion that collected the selected stem's reaches
		 * @param term one field view carrying the selected stem's winning class and distance
		 * @param variants inputs in lane and array order
		 * @return the witnessing variant's index in the batch
		 */
		private static int selectVariantWitness(
			@Nonnull UnbudgetedBatch batch, @Nonnull ExpandedTerm term, @Nonnull List<WordVariant> variants
		) {
			int witness = -1;
			int priority = 3;
			for (final FulltextTermReach reach : batch.evidence().reaches(term.term())) {
				if (reach.kind().exactness() != term.exactness() || reach.distance() != term.distance()) {
					continue;
				}
				final int laneOffset = switch (reach.kind().lane()) {
					case ANALYZED -> 0;
					case SURFACE_FORM -> batch.analyzedInputs().length;
					case FRAGMENT -> batch.analyzedInputs().length + batch.surfaceInputs().length;
				};
				final int input = laneOffset + reach.input();
				final WordVariant variant = variants.get(input);
				Assert.isPremiseValid(variant.lane() == reach.kind().lane(), "A fulltext reach has the wrong lane.");
				final FulltextVariantOrigin origin = variant.from();
				final int candidate;
				if (origin == null) {
					candidate = 1;
				} else {
					candidate = switch (origin) {
						case WORD, STEM -> 0;
						case SYNONYM -> 2;
					};
				}
				if (candidate < priority) {
					witness = input;
					priority = candidate;
				}
			}
			Assert.isPremiseValid(witness >= 0, "A fulltext expansion row has no reach at its winning distance.");
			return witness;
		}

		/**
		 * Resolves one view using the final result and the last pass that received that view.
		 * @param term original expanded field view
		 * @param outcome the batch's final preparation outcome
		 * @param finalViews views actually supplied to the formula
		 * @param decision latest budget decision for the view, null if removed before retention
		 * @param composed whether the final view uses lifted owner postings
		 * @param position original word, group and part of the expansion
		 * @return fate of the field view
		 */
		@Nonnull
		private TermFate expansionFate(
			@Nonnull ExpandedTerm term, @Nonnull WordOutcome outcome, @Nonnull Set<ExpandedTerm> finalViews,
			@Nullable FulltextBudgetEvidence.View decision, boolean composed, @Nonnull ExpansionPosition position
		) {
			final ExpandedTerm finalView;
			if (composed) {
				finalView = decision == null ? null : decision.prepared();
			} else {
				finalView = term;
			}
			if (finalViews.contains(finalView)) {
				return TermFate.KEPT;
			}
			if (outcome == WordOutcome.STOP_WORD || outcome == WordOutcome.CHAIN_EMPTY ||
				(outcome == WordOutcome.WITHDRAWN && decision != null)) {
				return TermFate.COMPLETION_WITHDRAWN;
			}
			Assert.isPremiseValid(term.exactness() != FulltextTermExactness.EXACT,
				"An exact term disappeared from an admitted fulltext batch.");
			if (decision == null) {
				Assert.isPremiseValid(this.exactPartDrops.contains(term),
					() -> "Fulltext expansion " + term.term() + ", field " + term.fieldId() + ", word/group/part " +
						position + " has no retention decision or recorded exact-part removal.");
				return TermFate.EXACT_PART_DROP;
			}
			Assert.isPremiseValid(decision.outputIndex() < 0, "A kept term is missing from the fulltext formula.");
			return TermFate.CUT_BY_BUDGET;
		}

		/**
		 * Batches and the shared place map created when a group first records an expansion.
		 * @param targetPlaces formula place id by current target field id, null for own fields
		 * @param batches expansions already recorded for the group
		 * @param analyzer cached production analyzer shared by groups with the same compiled analysis
		 * @param textSplit whether the shared split applied the query text phase
		 * @param variantCompiler compiles a diagnostic holder at assembly
		 */
		private record UnbudgetedGroup(
			@Nullable Map<Integer, Integer> targetPlaces, @Nonnull List<UnbudgetedBatch> batches,
			@Nonnull CompiledFulltextAnalyzer analyzer, boolean textSplit,
			@Nonnull Supplier<FulltextQueryVariants> variantCompiler
		) { }

		/**
		 * The expansion's original field views and evidence, independent of edits to the batch.
		 * @param position original word, group and part of the expansion
		 * @param views selected field views in stem order
		 * @param evidence counts and reaches from the expansion
		 * @param analyzedInputs original analyzed input array passed to expansion
		 * @param surfaceInputs original surface input array passed to expansion
		 * @param fragmentInputs original unfinished fragment array passed to expansion
		 */
		private record UnbudgetedBatch(
			@Nonnull ExpansionPosition position, @Nonnull List<ExpandedTerm> views,
			@Nonnull FulltextExpansionEvidence evidence, @Nonnull String[] analyzedInputs,
			@Nonnull String[] surfaceInputs, @Nonnull String[] fragmentInputs
		) { }

		/**
		 * Recovers the start of a query token from its NFC slice and the end of that slice.
		 *
		 * @param token word or part produced by the shared query split
		 * @return inclusive UTF-16 offset in the NFC query text
		 */
		private static int wordStartOffset(@Nonnull QueryToken token) {
			return token.endOffset() - token.surfaceForm().length();
		}
	}

	/**
	 * Removes from the original's expansions every inexact term that one of its parts matched exactly in the same
	 * field. The original's typo leg can reach a part's own term - `abcdefgh_x` reaches `abcdefgh` two deletions away -
	 * and a hit in the original's range covers every part, so a document holding that one part would tie with one
	 * holding the whole word. The term stays in the part's range with the same postings and impacts, so the word's
	 * match set, best distance, exactness and impact do not change; only the coverage credit does. The original's own
	 * exact terms stay even where a part's typo leg reaches them, because the original's range is scored first and
	 * its hit already covers every part.
	 *
	 * @param parts one analyzer group's expansions of the word per range, the original first and then each part; the
	 *              original's list is shortened in place only when a term is dropped, because an original the
	 *              group never expanded is an immutable empty placeholder
	 * @param drops recorded removals when expansion detail was requested
	 */
	private static void dropTermsPartsMatchExactly(
		@Nonnull List<List<ExpandedTerm>> parts, @Nullable Set<ExpandedTerm> drops
	) {
		final List<ExpandedTerm> original = parts.get(0);
		int retained = 0;
		for (int i = 0; i < original.size(); i++) {
			final ExpandedTerm term = original.get(i);
			if (term.exactness() == FulltextTermExactness.EXACT || !isMatchedExactlyByPart(term, parts)) {
				original.set(retained++, term);
			} else if (drops != null) {
				drops.add(term);
			}
		}
		if (retained < original.size()) {
			original.subList(retained, original.size()).clear();
		}
	}

	/**
	 * Checks whether some part of a split word matched the term exactly in the same field.
	 *
	 * @param term  an expansion of the original
	 * @param parts the word's expansions per range, the original first
	 * @return true when a part's range holds an exact expansion of the same field and term
	 */
	private static boolean isMatchedExactlyByPart(@Nonnull ExpandedTerm term, @Nonnull List<List<ExpandedTerm>> parts) {
		for (int part = 1; part < parts.size(); part++) {
			for (final ExpandedTerm candidate : parts.get(part)) {
				if (candidate.exactness() == FulltextTermExactness.EXACT && candidate.fieldId() == term.fieldId() &&
					candidate.term().equals(term.term())) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Checks whether a word's expansion completes its unfinished fragment. Typo neighbours alone never count, so a
	 * dropped word is not turned into a mandatory one by a fuzzy match.
	 *
	 * @param expanded the word's expansion within one group
	 * @return true when some term was reached as a prefix completion
	 */
	private static boolean containsCompletion(@Nonnull List<ExpandedTerm> expanded) {
		for (final ExpandedTerm term : expanded) {
			if (term.exactness() == FulltextTermExactness.PREFIX) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Tests exact alternatives only in the current fields selected for this analyzer group.
	 *
	 * @param fulltextIndex the group's index
	 * @param fieldIds selected field IDs validated against the current fingerprint and length pivot
	 * @param alternatives exact query terms before expansion
	 * @return true when a selected field contains an exact alternative
	 */
	private static boolean isKnownToIndex(
		@Nonnull FulltextIndex fulltextIndex, @Nonnull int[] fieldIds, @Nonnull String[] alternatives
	) {
		for (final int fieldId : fieldIds) {
			for (final String term : alternatives) {
				if (lookUpTerm(fulltextIndex, fieldId, term) != null) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Returns the formula of one target index: the scope's global formula for the global index, and the global formula
	 * AND-ed with the index's own primary keys for a reduced one. Both speak owner entity primary keys, so the
	 * intersection is exactly the part of the global answer that index holds.
	 *
	 * @param entityIndex     the target index
	 * @param formulasByScope the global formula of every processed scope
	 * @return the formula of the index
	 */
	@Nonnull
	private static Formula resolveFromIndex(
		@Nonnull EntityIndex entityIndex,
		@Nonnull Map<Scope, Formula> formulasByScope
	) {
		final Formula globalFormula = formulasByScope.get(entityIndex.getIndexKey().scope());
		if (globalFormula == null || globalFormula instanceof EmptyFormula) {
			return EmptyFormula.INSTANCE;
		}
		return entityIndex instanceof GlobalEntityIndex ?
			globalFormula :
			FormulaFactory.and(entityIndex.getAllPrimaryKeysFormula(), globalFormula);
	}

	/**
	 * One word of the query text as the analyzer produced it.
	 *
	 * @param surfaceForm the word as written, a slice of the NFC-normalized text - the form a stop-word test reads
	 * @param terms       the distinct terms the analyzer emitted at the word's span, its variant stems included
	 * @param endOffset corrected end in the NFC raw query, or -1 for a synthetic lookup-only token
	 * @param parts offset-distinct contained split parts, empty for an ordinary word
	 */
	record QueryToken(
		@Nonnull String surfaceForm, @Nonnull String[] terms, int endOffset, @Nonnull QueryToken[] parts
	) {
		/**
		 * Creates an unsplit word with corrected raw offsets.
		 * @param surfaceForm original surface for stop recognition
		 * @param terms distinct analyzed alternatives
		 * @param endOffset corrected raw end of this word
		 */
		QueryToken(@Nonnull String surfaceForm, @Nonnull String[] terms, int endOffset) {
			this(surfaceForm, terms, endOffset, new QueryToken[0]);
		}
		/**
		 * Creates a lookup-only word without raw query offsets.
		 * @param surfaceForm surface used for stop recognition
		 * @param terms analyzed alternatives to look up
		 */
		QueryToken(@Nonnull String surfaceForm, @Nonnull String[] terms) {
			this(surfaceForm, terms, -1);
		}

		/**
		 * Returns how many words the expansions of this word are grouped by: the original, then each of its parts.
		 *
		 * @return one for an ordinary word, one more than the number of parts for a split one
		 */
		int wordCount() {
			return this.parts.length + 1;
		}

		/**
		 * Returns the original or one of its parts, by the index {@link #wordCount()} counts with.
		 *
		 * @param part zero for the original, `i` for the `i`-th part
		 * @return this word for zero, otherwise the part
		 */
		@Nonnull
		QueryToken wordAt(int part) {
			return part == 0 ? this : this.parts[part - 1];
		}
	}

	/**
	 * Groups the terms an analyzer emits into tokens - see {@link #analyze(FulltextAnalyzer, String)}.
	 *
	 * `createPartCollector`, `recordOccurrence` and `recordGroup` are hooks for the walkthrough's subclass, which
	 * records where each group's terms came from. Here the first creates a plain part collector and the other two do
	 * nothing, so the planner's grouping is unaffected.
	 */
	private static class TokenCollector implements AnalyzedTermConsumer {
		/**
		 * The finished tokens.
		 */
		private final List<QueryToken> tokens = new ArrayList<>(8);
		/**
		 * The distinct terms of the token being collected.
		 */
		private final List<String> currentToken = new ArrayList<>(4);
		/**
		 * The surface form of the token being collected, null before its first term.
		 */
		@Nullable private String currentSurfaceForm;
		/** Corrected raw end of the current position, including its alternatives. */
		private int currentEndOffset = -1;
		/** Corrected raw start of the original word. */
		private int currentStartOffset = -1;
		/** Collectors for offset-distinct parts of the current original. */
		private final List<TokenCollector> parts = new ArrayList<>(2);

		/** Creates a collector for one original word stream or one of its contained parts. */
		private TokenCollector() { }

		@Override
		public void accept(
			@Nonnull String term,
			@Nonnull Supplier<String> surfaceForm,
			int startOffset,
			int endOffset,
			int positionIncrement
		) {
			// a span outside the current word begins the next one; a wider span at the same start never follows a
			// narrower one, because the word-number split emits each original before the parts nested in it
			if (this.currentSurfaceForm != null &&
				(startOffset < this.currentStartOffset || endOffset > this.currentEndOffset ||
					startOffset >= this.currentEndOffset)) {
				flush();
			}
			// a span strictly inside the current word is one of its parts, collected apart from its alternatives
			if (this.currentSurfaceForm != null &&
				(startOffset > this.currentStartOffset || endOffset < this.currentEndOffset)) {
				TokenCollector target = findPart(startOffset, endOffset);
				if (target == null) {
					target = createPartCollector();
					this.parts.add(target);
				}
				target.accept(term, surfaceForm, startOffset, endOffset, positionIncrement);
				return;
			}
			if (this.currentSurfaceForm == null) {
				this.currentSurfaceForm = surfaceForm.get();
				this.currentStartOffset = startOffset;
			}
			this.currentEndOffset = Math.max(this.currentEndOffset, endOffset);
			recordOccurrence(term, startOffset, endOffset, positionIncrement);
			// a variant stem may repeat the term before it - one lookup per distinct term is enough
			if (!this.currentToken.contains(term)) {
				this.currentToken.add(term);
			}
		}

		/**
		 * Creates a collector for a contained part of the current original word.
		 *
		 * @return the new part collector
		 */
		@Nonnull
		protected TokenCollector createPartCollector() {
			return new TokenCollector();
		}

		/**
		 * Receives a splitting occurrence for walkthrough recording.
		 *
		 * @param term emitted splitting term
		 * @param startOffset inclusive offset into the NFC input
		 * @param endOffset exclusive offset into the NFC input
		 * @param position the `positionIncrement` this collector received: an increment on the planner's path, the
		 *                 absolute splitting position on the walkthrough's, whose callback passes it in that argument
		 */
		protected void recordOccurrence(@Nonnull String term, int startOffset, int endOffset, int position) {
		}

		/**
		 * Receives the collected group for walkthrough recording.
		 *
		 * @param token the finished original word or part
		 */
		protected void recordGroup(@Nonnull QueryToken token) {
		}

		/**
		 * Finds the collector of the part of the current word spanning exactly the given offsets.
		 *
		 * @param startOffset corrected raw start of the part
		 * @param endOffset   corrected raw end of the part
		 * @return the part's collector, or null when no part of the current word has this span yet
		 */
		@Nullable
		private TokenCollector findPart(int startOffset, int endOffset) {
			for (final TokenCollector part : this.parts) {
				if (part.currentStartOffset == startOffset && part.currentEndOffset == endOffset) {
					return part;
				}
			}
			return null;
		}

		/**
		 * Returns the collected tokens, finishing the one being collected.
		 *
		 * @return the tokens in text order
		 */
		@Nonnull
		QueryToken[] getTokens() {
			flush();
			return this.tokens.toArray(QueryToken[]::new);
		}

		/**
		 * Finishes the token being collected, if any.
		 */
		private void flush() {
			if (!this.currentToken.isEmpty()) {
				final QueryToken[] splitParts = new QueryToken[this.parts.size()];
				for (int i = 0; i < splitParts.length; i++) {
					// a part collector holds exactly one word: it receives only terms of its own span
					splitParts[i] = this.parts.get(i).getTokens()[0];
				}
				final QueryToken token = new QueryToken(
					Objects.requireNonNull(this.currentSurfaceForm), this.currentToken.toArray(String[]::new),
					this.currentEndOffset, splitParts
				);
				this.tokens.add(token);
				recordGroup(token);
				this.currentToken.clear();
			}
			this.currentSurfaceForm = null;
			this.currentEndOffset = -1;
			this.currentStartOffset = -1;
			this.parts.clear();
		}

	}

	/**
	 * Records raw split occurrences for each planner group. The adapter supplies absolute positions in the
	 * callback's position field, which the planner collector itself does not use for grouping.
	 */
	private static final class WalkthroughTokenCollector extends TokenCollector {
		/** Map shared with every part collector, receiving the occurrences of each finished group. */
		@Nonnull private final Map<QueryToken, List<StepToken>> occurrences;
		/** Occurrences of the group being collected; null between groups. */
		@Nullable private List<StepToken> currentOccurrences;

		/**
		 * Creates a collector contributing to the walkthrough's shared group map.
		 *
		 * @param occurrences source occurrences keyed by each finished group
		 */
		private WalkthroughTokenCollector(@Nonnull Map<QueryToken, List<StepToken>> occurrences) {
			this.occurrences = occurrences;
		}

		@Nonnull
		@Override
		protected TokenCollector createPartCollector() {
			return new WalkthroughTokenCollector(this.occurrences);
		}

		@Override
		protected void recordOccurrence(@Nonnull String term, int startOffset, int endOffset, int position) {
			if (this.currentOccurrences == null) {
				this.currentOccurrences = new ArrayList<>(2);
			}
			this.currentOccurrences.add(new StepToken(term, startOffset, endOffset, position, position));
		}

		@Override
		protected void recordGroup(@Nonnull QueryToken token) {
			Assert.isPremiseValid(this.currentOccurrences != null && !this.currentOccurrences.isEmpty(),
				() -> "Analyzer trace finished a split group without tokens at offset " + token.endOffset() + ".");
			this.occurrences.put(token, this.currentOccurrences);
			this.currentOccurrences = null;
		}
	}

}
