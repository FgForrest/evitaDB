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

package io.evitadb.api.functional.query;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.functional.query.VariantOriginFaultStep.Fault;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.require.Require;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExplainedEntity;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.OmittedTargets;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.PlaceText;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.SourceWord;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextPlace;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSource;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.*;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetUnit;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetPass;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.CapOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.LiftingWork;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.OmittedTerms;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPlace;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermExpansion;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermLift;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.VariantLane;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordInGroup;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordPart;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordVariant;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SideRows;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.StepToken;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TokenRow;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateFulltextLanguageSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.buffer.StorageAccessScope;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.QueryPlanningTestSupport;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.utils.visitor.FormulaPlanVisitor;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.data.DataItem;
import io.evitadb.dataType.data.DataItemArray;
import io.evitadb.dataType.data.DataItemMap;
import io.evitadb.dataType.data.DataItemValue;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.CollectionUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.DebugMode.PREFER_INDEX_SCAN;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.DebugMode.VERIFY_POSSIBLE_CACHING_TREES;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.MAX_TARGETS_PER_REFERENCE;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.MAX_TERMS_PER_PLACE;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SkipReason.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordOutcome.*;
import static io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents.REFERENCED_ENTITY;
import static io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.core.query.QueryPlanningTestSupport.*;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.NONE;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.EXPLAINED_ENTITIES;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.OCCURRENCE_FORMULAS;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.RANKING;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.TEXT_MATCHING;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises text matching records through planning, execution and response telemetry. */
@ExtendWith(EvitaParameterResolver.class)
@DisplayName("Text matching telemetry")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
class TextMatchingTelemetryFunctionalTest {
	private static final String CATALOG = "testCatalog";
	private static final String DATA = "textMatchingTelemetry";
	private static final String PREPARATION_DATA = "textMatchingPreparation";
	/** One analyzer over two fields, with well-defined exact, prefix and fuzzy stems. */
	private static final String EXPANSION_RECORD_DATA = "textMatchingExpansions";
	/**
	 * Matching fixtures whose query synonym runs on either side of the English stemmer, a German field whose synonyms
	 * reach surface forms, and a field whose diagnostic analysis a test can make fail or diverge.
	 */
	private static final String VARIANT_ORIGIN_DATA = "textMatchingVariantOrigin";
	/** An English field whose language splits words with a pass-through extension before a stemming analyzer. */
	private static final String SPLITTING_EXTENSION_DATA = "textMatchingSplittingExtension";
	/** Shared stems in both target scopes with overlapping and unreferenced targets. */
	private static final String COMPOSED_RECORD_DATA = "textMatchingComposition";
	/** Stored article values and composed category text for missing-word comparisons. */
	private static final String STORED_TEXT_DATA = "textMatchingStoredText";
	/** Self-references and targets with distinct comparison fields for stored-text queries. */
	private static final String STORED_NODE_DATA = "textMatchingStoredNodes";
	/** Collection whose composing reference can point to its own owner. */
	private static final String STORED_NODE = "Node";
	/** Index analyzer shared by the node fixture's searchable fields. */
	private static final String STORED_NODE_ANALYZER = "storedNode";
	private static final String ARTICLE = "Article";
	private static final String CATEGORY = "Category";
	private static final String CATEGORY_REF = "category";
	private static final TextMatchesOccurrenceDemand ACTIVE = TextMatchesOccurrenceDemand.of(TEXT_MATCHING);

	/** Creates the shared searchable dataset. */
	@DataSet(DATA)
	void createDataSet(@Nonnull Evita evita) {
		QueryPlanningTestSupport.createDataSet(evita, CATALOG);
	}

	/** Creates two owner scopes whose searchable postings each contain at most one entity per field and term. */
	@DataSet(PREPARATION_DATA)
	void createPreparationDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextLanguage("en", language -> language.wordNumberSplit())
				.withFulltextResource("accentedStops", wordList("když", "pásto"))
				.withFulltextAnalyzer("accentedStop", a -> a.words(lowercase(), stopWords(resource("accentedStops"))))
				.withFulltextAnalyzer("plain", a -> a.words(lowercase(), asciiFolding()))
				.withFulltextAnalyzer("joined", a -> a.text(removeCharacters("-")).words(lowercase()))
				.withFulltextAnalyzer("scopeWords", a -> a.words(lowercase()))
				.updateVia(session);
			session.defineEntitySchema("ReducedScopeItem").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class, a -> a.localized().nullable().searchableInScope(LIVE))
				.withAttribute("body", String.class, a -> a.localized().nullable().searchableInScope(ARCHIVED))
				.withReferenceTo("rankLabel", "ScopeLabel", Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(LIVE, ARCHIVED))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("ReducedScopeItem", 1)
				.setAttribute("title", Locale.ENGLISH, "quartz").setReference("rankLabel", 1));
			session.upsertEntity(session.createNewEntity("ReducedScopeItem", 2).setScope(ARCHIVED)
				.setAttribute("body", Locale.ENGLISH, "quartz"));
			session.upsertEntity(session.createNewEntity("ReducedScopeItem", 3)
				.setAttribute("title", Locale.ENGLISH, "plain").setReference("rankLabel", 1));
			for (int key = 4; key < 14; key++) {
				session.upsertEntity(session.createNewEntity("ReducedScopeItem", key)
					.setAttribute("title", Locale.ENGLISH, "plain").setReference("rankLabel", 2));
			}
			session.defineEntitySchema("ScopeItem").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class,
					a -> a.localized().nullable().searchableInScope(LIVE).analyzer("joined"))
				.withAttribute("body", String.class,
					a -> a.localized().nullable().searchableInScope(ARCHIVED).analyzer("scopeWords"))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("ScopeItem", -1)
				.setAttribute("title", Locale.ENGLISH, "USB-TYPEC"));
			session.upsertEntity(session.createNewEntity("ScopeItem", 2).setScope(ARCHIVED)
				.setAttribute("body", Locale.ENGLISH, "USB-TYPEC"));
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, a -> a.localized().searchableInScope(LIVE, ARCHIVED))
				.updateVia(session);
			session.defineEntitySchema(ARTICLE).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class,
					a -> a.localized().searchableInScope(LIVE, ARCHIVED).analyzer("accentedStop"))
				.withAttribute("body", String.class, a -> a.localized().searchableInScope(LIVE, ARCHIVED))
				.withAttribute("legacy", String.class,
					a -> a.localized().searchableInScope(LIVE, ARCHIVED).analyzer("plain"))
				.withAttribute("subtitle", String.class,
					a -> a.localized().nullable().searchableInScope(LIVE, ARCHIVED))
				.withAssociatedData("notes", String.class, a -> a.localized().searchableInScope(LIVE, ARCHIVED))
				.withReferenceToEntity(CATEGORY_REF, CATEGORY, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringInScope(LIVE, ARCHIVED)
						.indexedWithComponents(REFERENCED_ENTITY)
						.indexedWithComponentsInScope(ARCHIVED, REFERENCED_ENTITY)
						.searchableThroughInScope(COMPOSITION, BigDecimal.ONE, LIVE, ARCHIVED))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(CATEGORY, 1)
				.setAttribute("name", Locale.ENGLISH, "canopy"));
			session.upsertEntity(session.createNewEntity(ARTICLE, 1)
				.setAttribute("title", Locale.ENGLISH, "když abc123 kdyžkoli amber zircon pasta " +
					"zircona zirconb zirconc zircond zircone zirconf zircong zirconh zirconi zirconj zirconk zirconl")
				.setAttribute("body", Locale.ENGLISH, "sapphire zircon")
				.setAttribute("legacy", Locale.ENGLISH, "antique")
				.setAssociatedData("notes", Locale.ENGLISH, "parchment zircon")
				.setReference(CATEGORY_REF, 1));
			session.upsertEntity(session.createNewEntity(ARTICLE, 2).setScope(ARCHIVED)
				.setAttribute("title", Locale.ENGLISH, "glacier")
				.setAttribute("body", Locale.ENGLISH, "harbor")
				.setAttribute("legacy", Locale.ENGLISH, "relic")
				.setAssociatedData("notes", Locale.ENGLISH, "vellum"));
		});
		evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextAnalyzer("plain", a -> a.words(lowercase(), asciiFolding(), englishPossessive()))
				.updateVia(session);
		});
	}

	/**
	 * Stores own and composed text before changing one extraction expression and one field's analyzer.
	 *
	 * @param evita engine in which the test catalog is prepared
	 */
	@DataSet(STORED_TEXT_DATA)
	void createStoredTextDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextResource("storedSynonyms", synonymList(synonymGroup("zircon", "quartz")))
				.withFulltextAnalyzer("storedPlain", analyzer -> analyzer.words(lowercase(), asciiFolding()))
				.withFulltextAnalyzer("storedGems", analyzer ->
					analyzer.words(lowercase(), asciiFolding(), synonyms(resource("storedSynonyms"))))
				.withFulltextAnalyzer("storedAlias", analyzer -> analyzer.words(lowercase(), asciiFolding()))
				.updateVia(session);
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class,
					attr -> attr.localized().nullable().searchable().analyzer("storedPlain"))
				.withAttribute("alias", String.class,
					attr -> attr.localized().nullable().searchable().analyzer("storedAlias"))
				.updateVia(session);
			session.defineEntitySchema(ARTICLE).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH, Locale.GERMAN)
				.withAttribute("title", String.class, attr -> attr.localized().searchable().analyzer("storedGems"))
				.withAttribute("body", String.class,
					attr -> attr.localized().nullable().searchable().analyzer("storedPlain"))
				.withAssociatedData("content", ComplexDataObject.class, data -> data.localized().nullable()
					.searchable(ExpressionFactory.parse("$value.blocks.*[$.text]")).analyzer("storedPlain"))
				.withReferenceToEntity(CATEGORY_REF, CATEGORY, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().searchableThrough(COMPOSITION))
				.updateVia(session);

			session.upsertEntity(session.createNewEntity(CATEGORY, 1)
				.setAttribute("name", Locale.ENGLISH, "zinnia canopy")
				.setAttribute("alias", Locale.ENGLISH, "zircon"));
			session.upsertEntity(session.createNewEntity(CATEGORY, 100));
			for (int key = 101; key <= 100 + MAX_TARGETS_PER_REFERENCE + 2; key++) {
				session.upsertEntity(session.createNewEntity(CATEGORY, key)
					.setAttribute("name", Locale.ENGLISH, "canopy"));
			}
			session.upsertEntity(session.createNewEntity(ARTICLE, 1)
				.setAttribute("title", Locale.ENGLISH, "quartzite amber zebra")
				.setAttribute("body", Locale.ENGLISH, "amber lamp")
				.setAssociatedData("content", Locale.ENGLISH,
					storedArticleContent("headline", "ancient vellum", "ledger"))
				.setReference(CATEGORY_REF, 1));
			session.upsertEntity(session.createNewEntity(ARTICLE, 2)
				.setAttribute("title", Locale.ENGLISH, "amber zircon"));
			final EntityBuilder fanOut = session.createNewEntity(ARTICLE, 3)
				.setAttribute("title", Locale.ENGLISH, "amber");
			for (int key = 100; key <= 100 + MAX_TARGETS_PER_REFERENCE + 2; key++) {
				fanOut.setReference(CATEGORY_REF, key);
			}
			session.upsertEntity(fanOut);
			session.upsertEntity(session.createNewEntity(ARTICLE, 4)
				.setAttribute("title", Locale.ENGLISH, "amber")
				.setAttribute("body", Locale.ENGLISH, String.join(" ", storedTextBodyWords()) + " zirconite"));
			session.upsertEntity(session.createNewEntity(ARTICLE, 5)
				.setAttribute("title", Locale.GERMAN, "bernstein").setReference(CATEGORY_REF, 1));
		});
		evita.updateCatalog(CATALOG, session -> {
			session.getEntitySchemaOrThrowException(ARTICLE).openForWrite()
				.withAssociatedData("content", ComplexDataObject.class,
					data -> data.searchable(ExpressionFactory.parse("$value.title")))
				.updateVia(session);
			session.getCatalogSchema().openForWrite()
				.withFulltextAnalyzer("storedAlias", analyzer ->
					analyzer.words(lowercase(), asciiFolding(), englishPossessive()))
				.updateVia(session);
		});
	}

	/**
	 * Stores a self-link, a link retained after its target is deleted, and targets with disjoint fields.
	 *
	 * @param evita engine in which the test catalog is prepared
	 */
	@DataSet(value = STORED_NODE_DATA, readOnly = false, destroyAfterClass = true)
	void createStoredNodeDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			final Locale en = Locale.ENGLISH;
			session.getCatalogSchema().openForWrite()
				.withFulltextAnalyzer(STORED_NODE_ANALYZER, analyzer -> analyzer.words(lowercase(), asciiFolding()))
				.updateVia(session);
			session.defineEntitySchema(STORED_NODE).withoutGeneratedPrimaryKey().withLocale(en)
				.withAttribute("name", String.class,
					attr -> attr.localized().searchable().analyzer(STORED_NODE_ANALYZER))
				.withAttribute("hidden", String.class,
					attr -> attr.localized().nullable().searchable().analyzer(STORED_NODE_ANALYZER))
				.withAttribute("facetA", String.class,
					attr -> attr.localized().nullable().searchable().analyzer(STORED_NODE_ANALYZER))
				.withAttribute("facetB", String.class,
					attr -> attr.localized().nullable().searchable().analyzer(STORED_NODE_ANALYZER))
				.withAssociatedData("payload", String.class,
					data -> data.localized().nullable().searchable().analyzer(STORED_NODE_ANALYZER))
				.withReferenceToEntity("links", STORED_NODE, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().searchableThrough(COMPOSITION)
						.withAttribute("label", String.class,
							attr -> attr.localized().nullable().searchable().analyzer(STORED_NODE_ANALYZER)))
				.updateVia(session);

			session.upsertEntity(session.createNewEntity(STORED_NODE, 1)
				.setAttribute("name", en, "amber").setAttribute("hidden", en, "canopy")
				.setReference("links", 1, ref -> ref.setAttribute("label", en, "velvet zinnia")));
			session.upsertEntity(session.createNewEntity(STORED_NODE, 2).setAttribute("name", en, "amber zircon"));
			session.upsertEntity(session.createNewEntity(STORED_NODE, 4)
				.setAttribute("name", en, "flint").setAttribute("facetA", en, "saxony zigzag canopy")
				.setAssociatedData("payload", en, "jasmine opulent copper"));
			session.upsertEntity(session.createNewEntity(STORED_NODE, 5)
				.setAttribute("name", en, "amber").setReference("links", 4));
			session.upsertEntity(session.createNewEntity(STORED_NODE, 7)
				.setAttribute("name", en, "flint").setAttribute("facetA", en, "canopy"));
			session.upsertEntity(session.createNewEntity(STORED_NODE, 6)
				.setAttribute("name", en, "amber").setReference("links", 7));

			final EntityBuilder self = session.createNewEntity(STORED_NODE, 200).setAttribute("name", en, "amber")
				.setAssociatedData("payload", en, "walnut").setReference("links", 200);
			final EntityBuilder sharedCap = session.createNewEntity(STORED_NODE, 201)
				.setAttribute("name", en, "amber");
			for (int i = 0; i < MAX_TARGETS_PER_REFERENCE + 2; i++) {
				final int key = 101 + i;
				final EntityBuilder target = session.createNewEntity(STORED_NODE, key)
					.setAttribute("name", en, "flint");
				if (i < MAX_TARGETS_PER_REFERENCE) {
					target.setAttribute("facetA", en, "canopy").setAssociatedData("payload", en, "canopy");
					self.setReference("links", key);
				} else {
					target.setAttribute("facetB", en, "copper");
				}
				session.upsertEntity(target);
				sharedCap.setReference("links", key);
			}
			session.upsertEntity(self);
			session.upsertEntity(sharedCap);
		});
	}

	/**
	 * Builds an article whose headline and blocks can be selected independently by the schema expression.
	 *
	 * @param title headline of the article
	 * @param blocks texts of the article's blocks
	 * @return the stored article body
	 */
	@Nonnull
	private static ComplexDataObject storedArticleContent(@Nonnull String title, @Nonnull String... blocks) {
		final DataItem[] blockItems = new DataItem[blocks.length];
		for (int i = 0; i < blocks.length; i++) {
			final Map<String, DataItem> block = CollectionUtils.createLinkedHashMap(1);
			block.put("text", new DataItemValue(blocks[i]));
			blockItems[i] = new DataItemMap(block);
		}
		final Map<String, DataItem> root = CollectionUtils.createLinkedHashMap(2);
		root.put("title", new DataItemValue(title));
		root.put("blocks", new DataItemArray(blockItems));
		return new ComplexDataObject(new DataItemMap(root));
	}

	/**
	 * Generates the three-letter words before the closest term in the article used to test the term cap.
	 *
	 * @return generated words in the order they are stored
	 */
	@Nonnull
	private static List<String> storedTextBodyWords() {
		final List<String> words = new ArrayList<>(MAX_TERMS_PER_PLACE + 2);
		for (int i = 0; i < MAX_TERMS_PER_PLACE + 2; i++) {
			words.add(new String(new char[] {'a', (char) ('a' + i / 26), (char) ('a' + i % 26)}));
		}
		return words;
	}

	/** Indexes shared and field-specific neighbours, plus exact synonyms and a split word. */
	@DataSet(EXPANSION_RECORD_DATA)
	void createExpansionDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextLanguage("en", language -> language.wordNumberSplit())
				.withFulltextResource("gemSynonyms", synonymList(synonymGroup("zircon", "quartz", "garnet")))
				.withFulltextAnalyzer("gems", analyzer ->
					analyzer.words(lowercase(), synonyms(resource("gemSynonyms"))))
				.updateVia(session);
			session.defineEntitySchema(ARTICLE).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class, attr -> attr.localized().searchable().analyzer("gems"))
				.withAttribute("body", String.class, attr -> attr.localized().searchable().analyzer("gems"))
				.updateVia(session);
			final StringBuilder prefixes = new StringBuilder(1_100);
			for (int i = 0; i < 103; i++) {
				prefixes.append("zircon").append((char) ('a' + i / 26)).append((char) ('a' + i % 26)).append(' ');
			}
			final StringBuilder neighbours = new StringBuilder(1_900);
			for (char first = 'b'; first <= 'l'; first++) {
				for (char second = 'b'; second <= 'k'; second++) {
					neighbours.append("ab").append(first).append(second).append("aaaaaaaaaaaa ");
				}
			}
			session.upsertEntity(session.createNewEntity(ARTICLE, 1)
				.setAttribute("title", Locale.ENGLISH,
					"zircon quartz garnet abcdefgh abcdefgh_x " + prefixes + neighbours)
				.setAttribute("body", Locale.ENGLISH, "zircon " + prefixes + "zirconzz"));
		});
	}

	/** Indexes shared stems and a completion available only in the live target scope. */
	@DataSet(COMPOSED_RECORD_DATA)
	void createComposedRecordDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextResource("completionStops", wordList("pásto"))
				.withFulltextAnalyzer("completionStop",
					a -> a.words(lowercase(), stopWords(resource("completionStops"))))
				.updateVia(session);
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class,
					a -> a.localized().searchableInScope(LIVE, ARCHIVED).analyzer("completionStop"))
				.updateVia(session);
			session.defineEntitySchema(ARTICLE).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("label", String.class, attr -> attr.localized())
				.withReferenceToEntity(CATEGORY_REF, CATEGORY, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringInScope(LIVE, ARCHIVED)
						.indexedWithComponents(REFERENCED_ENTITY)
						.indexedWithComponentsInScope(ARCHIVED, REFERENCED_ENTITY)
						.searchableThroughInScope(COMPOSITION, BigDecimal.ONE, LIVE, ARCHIVED))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(CATEGORY, 1)
				.setAttribute("name", Locale.ENGLISH, "canopy pasta pastoral"));
			session.upsertEntity(session.createNewEntity(CATEGORY, 2)
				.setAttribute("name", Locale.ENGLISH, "canopy"));
			session.upsertEntity(session.createNewEntity(CATEGORY, 3).setScope(ARCHIVED)
				.setAttribute("name", Locale.ENGLISH, "canopy pasta"));
			session.upsertEntity(session.createNewEntity(CATEGORY, 4)
				.setAttribute("name", Locale.ENGLISH, "unreferenced"));
			session.upsertEntity(session.createNewEntity(ARTICLE, 1)
				.setAttribute("label", Locale.ENGLISH, "first")
				.setReference(CATEGORY_REF, 1).setReference(CATEGORY_REF, 2).setReference(CATEGORY_REF, 3));
			session.upsertEntity(session.createNewEntity(ARTICLE, 2)
				.setAttribute("label", Locale.ENGLISH, "second").setReference(CATEGORY_REF, 3));
		});
	}

	/** Exercises the searches that appear on the response root. */
	@Nested
	@DisplayName("Published searches")
	class PublishedSearches {
		/** Lists each prepared scope under the single source id. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Lists one search per scope in declaration order")
		void shouldListOneSearchPerScopeWhenQuerySearchesBothScopes(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatchingExplanation record = explanation(recorded(evita, session,
					search(scope(LIVE, ARCHIVED), textMatches("amber "))));
				assertEquals(List.of(
					new TextSearch(0, "filterBy › textMatches", "amber ", Locale.ENGLISH, LIVE, false,
						PREPARED, null, null),
					new TextSearch(0, "filterBy › textMatches", "amber ", Locale.ENGLISH, ARCHIVED, false,
						PREPARED, null, null)
				), frameSearches(record));
			});
		}

		/** The same branch instance occupies two separate paths. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Lists equal text at different paths as separate sources")
		void shouldListTwoSourcesWhenEqualTextStandsAtTwoPaths(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint branch = and(textMatches("amber "), entityPrimaryKeyInSet(1, 2));
				final TextMatchingExplanation record = explanation(
					recorded(evita, session, search(or(branch, branch)))
				);
				assertEquals(List.of(
					new TextSearch(0, "filterBy › or › and[0] › textMatches", "amber ", Locale.ENGLISH, LIVE, false,
						PREPARED, null, null),
					new TextSearch(1, "filterBy › or › and[1] › textMatches", "amber ", Locale.ENGLISH, LIVE, false,
						PREPARED, null, null)
				), frameSearches(record));
			});
		}

		/** An enabled output still publishes an empty record when there is no text. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Attaches an empty record for a query with no text")
		void shouldAttachEmptyRecordWhenQueryHasNoText(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(OWNER), require(queryTelemetry()));
				assertEquals(List.of(), frameSearches(explanation(recorded(evita, session, query))));
			});
		}

		/** Empty index selection publishes a source before any scope is translated. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports no data when index selection is empty")
		void shouldReportNoDataWhenIndexSelectionIsEmpty(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatchingExplanation record = explanation(recorded(evita, session,
					search(textMatches("amber "), referenceHaving(LABELS, entityPrimaryKeyInSet(999)))));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › textMatches", "amber ", Locale.ENGLISH, null, false, NO_DATA,
					null, null
				)), frameSearches(record));
			});
		}

		/** Discovery of a reference row leaves its skipped archived text unbound in the executed plan. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports unbound text when only fallback reference discovery visits it")
		void shouldReportNotTranslatedWhenOnlyFallbackDiscoveryVisitsText(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<?> response = recorded(evita, session, search(scope(LIVE, ARCHIVED), or(
					referenceHaving(LABELS, entityPrimaryKeyInSet(2), inScope(ARCHIVED, textMatches("amber "))),
					entityPrimaryKeyInSet(4)
				)));
				assertEquals(List.of(3, 4), keys(response));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › or › referenceHaving › inScope › textMatches", "amber ",
					Locale.ENGLISH, null, false, NOT_TRANSLATED,
					null, null
				)), frameSearches(explanation(response)));
			});
		}

		/** An unsupported locale and a stop-word-only query both bind the shared empty formula. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports empty preparations for an unsupported locale and for dropped words")
		void shouldReportMatchesNothingWhenPreparationIsEmpty(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query unsupported = query(collection(OWNER),
					filterBy(entityLocaleEquals(Locale.GERMAN), textMatches("amber ")), require(queryTelemetry()));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › textMatches", "amber ", Locale.GERMAN, LIVE, false, MATCHES_NOTHING,
					null, null
				)), frameSearches(explanation(recorded(evita, session, unsupported))));
				final Query dropped = search(textMatches("the and of "));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › textMatches", "the and of ", Locale.ENGLISH, LIVE, false, MATCHES_NOTHING,
					null, null
				)), frameSearches(explanation(recorded(evita, session, dropped))));
			});
		}

		/** Negation is reported without removing the text preparation. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Marks a text source under not as negated")
		void shouldMarkNegatedSourceWhenTextIsUnderNot(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatchingExplanation record = explanation(recorded(evita, session,
					search(not(textMatches("onyx ")))));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › not › textMatches", "onyx ", Locale.ENGLISH, LIVE, true, PREPARED,
					null, null
				)), frameSearches(record));
			});
		}

		/** The direct reference formula is a text preparation for its owner scope. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports a prepared search for direct reference text")
		void shouldReportPreparedWhenTextIsInReferenceBody(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(referenceHaving(LABELS, textMatches("onyx ")));
				assertEquals(List.of(new TextSearch(
					0, "filterBy › referenceHaving › textMatches", "onyx ", Locale.ENGLISH, LIVE, false, PREPARED,
					null, null
				)), frameSearches(explanation(recorded(evita, session, query))));
			});
		}

		/** Nested entity and group formulas describe the whole having expression. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports unavailable preparation details for nested reference text")
		void shouldReportDetailUnavailableWhenTextFiltersReferencedEntity(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(referenceHaving(LABELS,
					entityHaving(and(textMatches("amber "), textMatches("green "))),
					groupHaving(textMatches("silver "))));
				assertEquals(List.of(
					new TextSearch(0, "filterBy › referenceHaving › entityHaving › and › textMatches[0]", "amber ",
						Locale.ENGLISH, LIVE, false, DETAIL_UNAVAILABLE, null, null),
					new TextSearch(1, "filterBy › referenceHaving › entityHaving › and › textMatches[1]", "green ",
						Locale.ENGLISH, LIVE, false, DETAIL_UNAVAILABLE, null, null),
					new TextSearch(2, "filterBy › referenceHaving › groupHaving › textMatches", "silver ",
						Locale.ENGLISH, LIVE, false, DETAIL_UNAVAILABLE, null, null)
				), frameSearches(explanation(recorded(evita, session, query))));
			});
		}
	}

	/** Checks text search evidence when the query names the keys to explain. */
	@Nested
	@DisplayName("Text searches for explained keys")
	class ExplainedKeys {

		/**
		 * Verifies stale field presence for both a missing word and an empty search.
		 *
		 * @param evita engine with the stale field fixture
		 */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Names an outdated place when only an outdated field holds the word")
		void shouldNameTheOutdatedPlaceWhenOnlyAnOutdatedFieldHoldsTheWord(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query missing = articleSearch(textMatches("antique "));
				final EntityExplanation record = queryWithExplainedText(session, missing, 1, 2);
				final TextSearch oracle = explanation(recorded(evita, session, missing)).searches().getFirst();
				final List<PlaceText> stored = record.entities().getFirst().textSources().getFirst()
					.words().getFirst().storedText();
				assertEquals(expectedPreparationStoredText(evita, session, oracle, 1, 0), stored);
				assertTrue(stored.stream().noneMatch(place -> place.place().name().equals("legacy")));
				assertEquals("""
					#1 EXCLUDED_BY_FILTER · scope LIVE · filterBy › textMatches: textMatches('antique ')
					  textMatches('antique ') · source 0 · filterBy › textMatches · WORDS_MISSING
					    word 1 "antique": missing
					      body: sapphir, zircon
					      notes (associated data): parchment, zircon
					      title: abc123, abc, amber, 123, kdyžkoli, zircon, pasta, \
					zircona, zirconb, zirconc, zircond, zircone, zirconf, zircong, zirconh, zirconi, zirconj, \
					zirconk, zirconl
					      category #1 › name: canopi
					    OUTDATED place legacy: holds text, not searched
					#2 NOT_IN_SCOPE · scope ARCHIVED
					""", record.toString());
				final List<TextPlace> outdated = List.of(
					new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "legacy", null)
				);
				assertEquals(PREPARED, oracle.outcome());
				assertTrue(oracle.preparation().places().stream()
					.anyMatch(place -> place.name().equals("legacy") && place.skipped() == OUTDATED));

				final Query empty = articleSearch(textMatches("antique ", inAttribute("legacy")));
				final TextSearch emptyOracle = explanation(recorded(evita, session, empty)).searches().getFirst();
				assertEquals(MATCHES_NOTHING, emptyOracle.outcome());
				assertEquals(NO_CURRENT_PLACE, emptyOracle.emptyReason());
				assertEquals(List.of(new TextSource(
					0, "filterBy › textMatches", "antique ", TextSourceStatus.MATCHES_NOTHING,
					emptyOracle.emptyReason(), List.of(), outdated
				)), queryWithExplainedText(session, empty, 1, 2).entities().getFirst().textSources());

				final Query matched = articleSearch(textMatches("sapphire "));
				final EntityExplanation matchedRecord = queryWithExplainedText(session, matched, 1, 2);
				assertEquals(EntityExplanation.EntityState.ON_PAGE, matchedRecord.entities().getFirst().state());
				final TermExpansion sapphire = explanation(recorded(evita, session, matched)).searches().getFirst()
					.preparation().words().getFirst().groups().stream().flatMap(group -> group.expansions().stream())
					.filter(term -> term.term().equals("sapphir") && term.fate() == TermFate.KEPT)
					.findFirst().orElseThrow();
				assertEquals(FulltextTermExactness.EXACT, sapphire.kind());
				assertEquals(List.of(new TextSource(
					0, "filterBy › textMatches", "sapphire ", TextSourceStatus.MATCHED, null,
					List.of(new SourceWord(0, "sapphire", sapphire.kind(), List.of(), List.of(), List.of())), List.of()
				)), matchedRecord.entities().getFirst().textSources());
			});
		}

		/**
		 * Verifies each word's class against the retained term rows of the matching record.
		 *
		 * @param evita engine with the exact and prefix expansion fixture
		 */
		@Test
		@UseDataSet(EXPANSION_RECORD_DATA)
		@DisplayName("Gives each query word its own matching class")
		void shouldGiveEachWordItsOwnClassWhenWordsMatchDifferently(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = articleSearch(textMatches("quartz zircona"));
				final EntityExplanation record = queryWithExplainedText(session, shape, 1);
				assertEquals(EntityExplanation.EntityState.ON_PAGE, record.entities().getFirst().state());
				final List<QueryWord> words = explanation(recorded(evita, session, shape)).searches().getFirst()
					.preparation().words();
				final TermExpansion quartz = words.getFirst().groups().getFirst().expansions().stream()
					.filter(term -> term.term().equals("quartz") && term.fate() == TermFate.KEPT)
					.findFirst().orElseThrow();
				final List<TermExpansion> lastTerms = words.get(1).groups().getFirst().expansions().stream()
					.filter(term -> term.fate() == TermFate.KEPT).toList();
				assertTrue(lastTerms.stream().noneMatch(term -> term.kind() == FulltextTermExactness.EXACT));
				final TermExpansion completion = lastTerms.stream()
					.filter(term -> term.kind() == FulltextTermExactness.PREFIX).findFirst().orElseThrow();
				assertEquals(FulltextTermExactness.EXACT, quartz.kind());
				assertEquals(List.of(new TextSource(
					0, "filterBy › textMatches", "quartz zircona", TextSourceStatus.MATCHED, null, List.of(
						new SourceWord(0, "quartz", quartz.kind(), List.of(), List.of(), List.of()),
						new SourceWord(1, "zircona", completion.kind(), List.of(), List.of(), List.of())
					), List.of()
				)), record.entities().getFirst().textSources());
			});
		}

		/**
		 * Checks owner-key safety for direct and nested reference predicates, and skips negated searches.
		 *
		 * @param evita engine with the shared reference fixture
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Reports reference text as unevaluated and omits negated text")
		void shouldNotEvaluateReferenceTextAndSkipNegatedText(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query direct = search(referenceHaving(LABELS, textMatches("onyx ")));
				final Query nested = search(referenceHaving(LABELS,
					entityHaving(and(textMatches("amber "), textMatches("green "))),
					groupHaving(textMatches("silver "))));
				final Query negated = search(not(textMatches("onyx ")));
				for (final Query shape : List.of(direct, nested, negated)) {
					final int[] keys = session.query(
						query(shape.getCollection(), shape.getFilterBy()), EntityReference.class
					).getPrimaryKeys();
					assertTrue(keys.length > 0, shape::toString);
					final List<TextSource> sources = queryWithExplainedText(session, shape, keys[0])
						.entities().getFirst().textSources();
					if (shape == negated) {
						assertEquals(List.of(), sources);
					} else {
						final List<TextSearch> oracle = explanation(recorded(evita, session, shape)).searches();
						assertEquals(shape == direct ? 1 : 3, oracle.size());
						assertEquals(oracle.stream().map(source -> new TextSource(
							source.source(), source.path(), source.text(), TextSourceStatus.NOT_EVALUATED,
							null, List.of(), List.of()
						)).toList(), sources);
					}
				}
			});
		}

		/**
		 * Compares filter plans and results with and without the named-key demand across preparation shapes.
		 *
		 * @param evita engine with own, stale and composed places
		 */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Keeps results and formula plans when the query explains keys")
		void shouldKeepResultsAndPlansWhenKeysAreExplained(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint dropped = textMatches("když kdyz amber ", inAttribute("title"));
				final Query completion = articleSearch(textMatches("amber když", inAttribute("title")));
				final Query annotated = articleSearch(textMatches("amber "));
				final Query composed = articleSearch(scope(LIVE, ARCHIVED), textMatches("canopy "));
				final List<Query> shapes = List.of(
					articleSearch(dropped),
					articleSearch(textMatches("abc123 ", inAttribute("title"))),
					query(completion.getCollection(), completion.getFilterBy(), orderBy(relevanceText())),
					annotated,
					articleSearch(scope(LIVE, ARCHIVED), textMatches("sapphire ")),
					articleSearch(and(dropped, not(dropped))),
					composed
				);
				final TextMatchesOccurrenceDemand demand = TextMatchesOccurrenceDemand.of(EXPLAINED_ENTITIES)
					.withExplainedPrimaryKeys(1, 2);
				for (final Query shape : shapes) {
					final Query query = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
						require(queryTelemetry(plan())));
					final EvitaResponse<?> baseline = QueryPlanner.planQuery(context(evita, CATALOG, session, query,
						null)).execute();
					final EvitaResponse<?> response = QueryPlanner.planQuery(context(evita, CATALOG, session, query,
						demand)).execute();
					assertEquals(keys(baseline), keys(response), query::toString);
					assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount(), query::toString);
					final FormulaPlan ordinaryPlan = baseline.getExtraResult(QueryTelemetry.class).getPlan();
					final FormulaPlan explainedPlan = response.getExtraResult(QueryTelemetry.class).getPlan();
					if (shape == composed) {
						assertSameFormulaPlan(
							withoutComposedPlanHashes(ordinaryPlan), withoutComposedPlanHashes(explainedPlan), query
						);
					} else {
						assertSameFormulaPlan(ordinaryPlan, explainedPlan, query);
					}
					if (shape == annotated) {
						assertFalse(ordinaryPlan.toString().contains(" · sources 0"));
						assertFalse(ordinaryPlan.toString().contains(" = word 1"));
						assertTrue(explainedPlan.toString().contains(" · sources 0"));
						assertTrue(explainedPlan.toString().contains(" = word 1"));
					}
				}
			});
		}

		/**
		 * Discards hashes of a composed plan, since each lift makes a fresh impact view used in the hash.
		 *
		 * @param plan composed formula plan
		 * @return the same plan with identity-sensitive hashes cleared
		 */
		@Nonnull
		private FormulaPlan withoutComposedPlanHashes(@Nonnull FormulaPlan plan) {
			return new FormulaPlan(
				plan.id(), plan.refTo(), 0, plan.description(), plan.estimatedCost(), plan.actualCost(),
				plan.resultCount(), plan.children().stream().map(this::withoutComposedPlanHashes).toList()
			);
		}

		/**
		 * Verifies the published explanation and measured entity fetches when a query explains keys.
		 *
		 * @param evita engine with stored article bodies
		 */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Keeps nonzero IO statistics when the query explains keys")
		void shouldKeepIoStatisticsWhenKeysAreExplained(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final String missingText = "zircon antique ";
				final Query shape = articleSearch(or(textMatches("zircon "), textMatches(missingText)));
				final RequireConstraint fetch = entityFetch(attributeContentAll(), associatedDataContentAll());
				final EvitaResponse<SealedEntity> baseline = session.query(query(
					shape.getCollection(), shape.getFilterBy(), require(fetch, queryTelemetry())
				), SealedEntity.class);
				final EvitaResponse<SealedEntity> explained = session.query(query(
					shape.getCollection(), shape.getFilterBy(),
					require(fetch, queryTelemetry(explainMissingPrimaryKeys(1, 2)))
				), SealedEntity.class);
				assertTrue(baseline.getIoFetchCount() > 0);
				assertEquals(baseline.getIoFetchCount(), explained.getIoFetchCount());
				assertEquals(baseline.getIoFetchedSizeBytes(), explained.getIoFetchedSizeBytes());

				final Query matching = query(
					shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(textMatching()))
				);
				final TextMatchingExplanation matchingRecord = explanation(
					session.query(matching, EntityReference.class)
				);
				final TextSearch oracle = matchingRecord.searches().stream()
					.filter(search -> search.text().equals(missingText)).findFirst().orElseThrow();
				assertEquals(PREPARED, oracle.outcome());
				final QueryWord missing = oracle.preparation().words().get(1);
				assertEquals("antique", missing.text());
				assertTrue(missing.groups().stream().flatMap(group -> group.expansions().stream())
					.noneMatch(term -> term.fate() == TermFate.KEPT));
				final EntityExplanation record = explained.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				assertNotNull(record);
				final EntityExplanation.ExplainedEntity entity = record.entities().getFirst();
				assertEquals(1, entity.primaryKey());
				assertEquals(EntityExplanation.EntityState.ON_PAGE, entity.state());
				final TextSource source = entity.textSources().stream().filter(text -> text.source() == oracle.source())
					.findFirst().orElseThrow();
				assertEquals(TextSourceStatus.WORDS_MISSING, source.status());
				final SourceWord actual = source.words().get(1);
				assertEquals(missing.word(), actual.word());
				assertEquals(missing.text(), actual.text());
				assertNull(actual.matchedAs());
				assertEquals(List.of(), actual.wouldHaveMatched());
				assertFalse(actual.storedText().isEmpty());
			});
		}

		/**
		 * Verifies that each key is described by the formula of its own scope. Both scopes prepare a formula and each
		 * key holds one word in its own scope only, so a key described by the other scope's formula would miss both.
		 *
		 * @param evita engine with a live and an archived article searchable in both scopes
		 */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Describes each key by the search of its own scope")
		void shouldDescribeEachKeyByItsOwnScopeWhenSeveralScopesAreSearched(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = articleSearch(scope(LIVE, ARCHIVED), textMatches("glacier sapphire "));
				final List<TextSearch> oracle = explanation(recorded(evita, session, shape)).searches();
				assertEquals(List.of(LIVE, ARCHIVED), oracle.stream().map(TextSearch::scope).toList());
				assertEquals(List.of(PREPARED, PREPARED), oracle.stream().map(TextSearch::outcome).toList());
				final List<TextPlace> outdated = List.of(
					new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "legacy", null)
				);

				final List<EntityExplanation.ExplainedEntity> entities =
					queryWithExplainedText(session, shape, 1, 2).entities();
				final List<PlaceText> live = expectedPreparationStoredText(evita, session, oracle.get(0), 1, 0);
				final List<PlaceText> archived = expectedPreparationStoredText(evita, session, oracle.get(1), 2, 1);
				assertEquals(List.of(sourceHolding(oracle.get(0), 1, outdated, live)), entities.get(0).textSources());
				assertEquals(
					List.of(sourceHolding(oracle.get(1), 0, outdated, archived)), entities.get(1).textSources()
				);
			});
		}

		/**
		 * Builds the source of a key that holds a single word of the search exactly.
		 *
		 * @param search published search of the key's scope
		 * @param heldWord original id of the word the key holds
		 * @param outdated outdated places holding text for the key
		 * @param stored indexed terms for the missing word
		 * @return the expected source
		 */
		@Nonnull
		private TextSource sourceHolding(
			@Nonnull TextSearch search, int heldWord, @Nonnull List<TextPlace> outdated, @Nonnull List<PlaceText> stored
		) {
			final List<QueryWord> words = search.preparation().words();
			final List<SourceWord> expected = new ArrayList<>(words.size());
			for (final QueryWord word : words) {
				final FulltextTermExactness kind = word.word() == heldWord ? FulltextTermExactness.EXACT : null;
				expected.add(new SourceWord(
					word.word(), word.text(), kind, List.of(), kind == null ? stored : List.of(), List.of()
				));
			}
			return new TextSource(
				search.source(), search.path(), search.text(), TextSourceStatus.WORDS_MISSING, null, expected, outdated
			);
		}

		/**
		 * Reads the preparation fixture's real article and category, then checks each current place by walkthrough.
		 *
		 * @param evita engine serving the analyzer walkthrough
		 * @param session session holding the fixture entities
		 * @param search public text search evidence of the article's scope
		 * @param key primary key of the article
		 * @param word original id of the missing word
		 * @return the expected current places with terms in comparison order
		 */
		@Nonnull
		private List<PlaceText> expectedPreparationStoredText(
			@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull TextSearch search, int key, int word
		) {
			final SealedEntity article = session.getEntity(ARTICLE, key, new Scope[]{search.scope()},
				attributeContentAll(), associatedDataContentAll(), referenceContent(CATEGORY_REF),
				dataInLocales(Locale.ENGLISH)).orElseThrow();
			final List<PlaceText> expected = new ArrayList<>();
			for (final SearchPlace place : search.preparation().places()) {
				if (place.skipped() != null) {
					continue;
				}
				final SearchGroup group = search.preparation().groups().get(place.group());
				final String value;
				final Integer target;
				if (group.through() != null) {
					final Collection<ReferenceContract> references = article.getReferences(group.through());
					if (references.isEmpty()) {
						continue;
					}
					target = references.iterator().next().getReferencedPrimaryKey();
					final SealedEntity category = session.getEntity(CATEGORY, target, new Scope[]{group.targetScope()},
						attributeContentAll(), dataInLocales(Locale.ENGLISH)).orElseThrow();
					value = category.getAttribute(place.name(), Locale.ENGLISH);
				} else {
					target = null;
					value = place.kind() == FulltextFieldKind.ASSOCIATED_DATA ?
						article.getAssociatedData(place.name(), Locale.ENGLISH) :
						article.getAttribute(place.name(), Locale.ENGLISH);
				}
				if (value != null) {
					final List<String> terms = walkthroughRankedTerms(
						evita, search, word, place.name(), group.analyzers().getFirst(), value
					);
					expected.add(new PlaceText(
						new TextPlace(place.kind(), place.reference(), place.name(), group.through()), target, terms, 0
					));
				}
			}
			return expected;
		}

		/**
		 * Verifies that two negations cancel and that facet text adds no source, as in the published sources.
		 *
		 * @param evita engine with the shared reference fixture
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Lists doubly negated text as a source and omits facet text")
		void shouldListDoublyNegatedTextAndOmitFacetText(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(
					not(not(textMatches("onyx "))), facetHaving(LABELS, entityHaving(textMatches("amber ")))
				);
				final List<TextSearch> oracle = explanation(recorded(evita, session, shape)).searches();
				assertEquals(1, oracle.size());
				final TextSearch onyx = oracle.getFirst();
				assertFalse(onyx.negated());
				final QueryWord word = onyx.preparation().words().getFirst();
				final SourceWord matched = new SourceWord(
					word.word(), word.text(), FulltextTermExactness.EXACT, List.of(), List.of(), List.of()
				);

				final EntityExplanation.ExplainedEntity entity = queryWithExplainedText(session, shape, 1)
					.entities().getFirst();
				assertEquals(EntityExplanation.EntityState.ON_PAGE, entity.state());
				assertEquals(List.of(new TextSource(
					onyx.source(), onyx.path(), onyx.text(), TextSourceStatus.MATCHED, null, List.of(matched), List.of()
				)), entity.textSources());
			});
		}

		/**
		 * Verifies that a key in the result but outside the returned page carries its text sources.
		 *
		 * @param evita engine with three live owners holding the searched word
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Lists text sources for a key in the result outside the page")
		void shouldListSourcesWhenTheKeyIsInTheResultButOffThePage(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(textMatches("amber "));
				final TextSearch oracle = explanation(recorded(evita, session, shape)).searches().getFirst();
				final QueryWord word = oracle.preparation().words().getFirst();
				final SourceWord matched = new SourceWord(
					word.word(), word.text(), FulltextTermExactness.EXACT, List.of(), List.of(), List.of()
				);

				final EvitaResponse<EntityReference> response = session.query(query(
					shape.getCollection(), shape.getFilterBy(),
					require(page(1, 1), queryTelemetry(explainMissingPrimaryKeys(3)))
				), EntityReference.class);
				assertEquals(List.of(1), keys(response));
				final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				assertNotNull(record);
				final EntityExplanation.ExplainedEntity entity = record.entities().getFirst();
				assertEquals(EntityExplanation.EntityState.IN_RESULT_OFF_PAGE, entity.state());
				assertEquals(List.of(new TextSource(
					oracle.source(), oracle.path(), oracle.text(), TextSourceStatus.MATCHED, null, List.of(matched),
					List.of()
				)), entity.textSources());
			});
		}

		/**
		 * Executes the filter through the session API and reads the entity record.
		 *
		 * @param session session over the dataset
		 * @param shape query defining the text filter
		 * @param primaryKeys keys requested for explanation
		 * @return the published entity explanation
		 */
		@Nonnull
		private EntityExplanation queryWithExplainedText(
			@Nonnull EvitaSessionContract session, @Nonnull Query shape, @Nonnull int... primaryKeys
		) {
			final EvitaResponse<EntityReference> response = session.query(query(
				shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
				require(queryTelemetry(explainMissingPrimaryKeys(primaryKeys)))
			), EntityReference.class);
			final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
			assertNotNull(record);
			return record;
		}
	}

	/** Compares stored values and index-side walkthroughs for missing words in real queries. */
	@Nested
	@DisplayName("Stored text for missing words")
	@Tag(ENGINE)
	@Tag(QUERY)
	@Tag(FULLTEXT)
	class StoredText {

		/**
		 * Checks term sources, comparisons and skipped fields in the rendered record.
		 *
		 * @param evita engine holding the stored-text fixture
		 */
		@Test
		@UseDataSet(STORED_TEXT_DATA)
		@DisplayName("Lists stored text from each current place for a missing word")
		void shouldListStoredTextOfEachPlaceWhenAWordIsMissing(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterBy filter = filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber zircon "));
				final EvitaResponse<EntityReference> response = session.query(query(collection(ARTICLE), filter,
					require(queryTelemetry(explainMissingPrimaryKeys(1), textMatching()))), EntityReference.class);
				final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				final TextSource source = record.entities().getFirst().textSources().getFirst();
				final TextSearch matching = explanation(response).searches().getFirst();
				assertEquals(TextSourceStatus.WORDS_MISSING, source.status(),
					() -> record + "Preparation places " + matching.preparation().places());
				assertEquals(FulltextTermExactness.EXACT, source.words().getFirst().matchedAs());
				final SourceWord missing = source.words().get(1);
				assertEquals("zircon", missing.text());
				assertNull(missing.matchedAs());
				assertEquals(4, missing.storedText().size(), "searched places holding stored text");

				assertEquals(matching.source(), source.source());
				assertStoredTextOrder(evita, matching, missing, 0, "title", "storedGems",
					Set.of("zircon", "quartz"), "quartzite amber zebra");
				assertStoredTextOrder(evita, matching, missing, 1, "body", "storedPlain",
					Set.of("zircon"), "amber lamp");
				assertStoredTextOrder(evita, matching, missing, 2, "content", "storedPlain",
					Set.of("zircon"), "ancient vellum", "ledger");
				assertStoredTextOrder(evita, matching, missing, 3, "name", "storedPlain",
					Set.of("zircon"), "zinnia canopy");

				assertEquals("$value.title", session.getEntitySchemaOrThrowException(ARTICLE)
					.getAssociatedDataOrThrowException("content").getTextExpression().toExpressionString());
				assertTrue(matching.preparation().places().stream()
					.anyMatch(place -> place.name().equals("alias") && place.skipped() == OUTDATED));
				assertTrue(missing.storedText().stream().noneMatch(place -> place.place().name().equals("alias")));
				assertTrue(missing.storedText().stream().noneMatch(place -> place.terms().contains("headline")));
				assertEquals("""
					#1 EXCLUDED_BY_FILTER · scope LIVE · filterBy › textMatches: textMatches('amber zircon ')
					  textMatches('amber zircon ') · source 0 · filterBy › textMatches · WORDS_MISSING
					    word 1 "amber": EXACT
					    word 2 "zircon": missing
					      title: quartzite, zebra, amber
					      body: amber, lamp
					      content (associated data): ancient, vellum, ledger
					      category #1 › name: zinnia, canopy
					    OUTDATED place category › alias: holds text, not searched
					""", record.toString());
			});
		}

		/**
		 * Verifies that a target without indexed text does not take a place in the cap.
		 *
		 * @param evita engine holding the stored-text fixture
		 */
		@Test
		@UseDataSet(STORED_TEXT_DATA)
		@DisplayName("Compares the first targets with indexed text and counts the rest")
		void shouldCompareOnlyTheFirstTargetsWhenAReferenceHasMore(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> response = session.query(query(collection(ARTICLE),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber zircon ")),
					require(queryTelemetry(explainMissingPrimaryKeys(3)))), EntityReference.class);
				final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				final TextSource source = record.entities().getFirst().textSources().getFirst();
				assertEquals(TextSourceStatus.WORDS_MISSING, source.status());
				final SourceWord missing = source.words().get(1);
				assertEquals("zircon", missing.text());
				assertNull(missing.matchedAs());

				final List<String> terms = walkthroughIndexTerms(evita, "storedPlain", Locale.ENGLISH, "canopy");
				final TextPlace name = new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "name", CATEGORY_REF);
				final List<PlaceText> expected = new ArrayList<>(MAX_TARGETS_PER_REFERENCE);
				for (int target = 101; target <= 100 + MAX_TARGETS_PER_REFERENCE; target++) {
					expected.add(new PlaceText(name, target, terms, 0));
				}
				assertEquals(expected, missing.storedText().stream().filter(place -> place.target() != null).toList());
				assertEquals(List.of(new OmittedTargets(CATEGORY_REF, 2)), missing.omittedTargets());
				final String composedLines = expected.stream()
					.map(place -> "      category #" + place.target() + " › name: " + String.join(", ", terms))
					.collect(Collectors.joining("\n"));
				assertEquals("""
					#3 EXCLUDED_BY_FILTER · scope LIVE · filterBy › textMatches: textMatches('amber zircon ')
					  textMatches('amber zircon ') · source 0 · filterBy › textMatches · WORDS_MISSING
					    word 1 "amber": EXACT
					    word 2 "zircon": missing
					      title: amber
					%s
					      category: 2 more targets not compared
					""".formatted(composedLines), record.toString());
			});
		}

		/**
		 * Verifies that the late best term displaces an earlier term before the result is capped.
		 *
		 * @param evita engine holding the stored-text fixture
		 */
		@Test
		@UseDataSet(STORED_TEXT_DATA)
		@DisplayName("Keeps the closest terms and preserves text order for ties at the cap")
		void shouldKeepTheTermsClosestToTheWordWhenAPlaceHasMore(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> response = session.query(query(collection(ARTICLE),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber zircon ")),
					require(queryTelemetry(explainMissingPrimaryKeys(4), textMatching()))), EntityReference.class);
				final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				final TextSource source = record.entities().getFirst().textSources().getFirst();
				assertEquals(TextSourceStatus.WORDS_MISSING, source.status());
				final SourceWord missing = source.words().get(1);
				assertEquals("zircon", missing.text());
				assertNull(missing.matchedAs());
				final PlaceText body = missing.storedText().stream()
					.filter(place -> place.place().name().equals("body")).findFirst().orElseThrow();
				final List<String> generated = storedTextBodyWords();
				final List<String> expected = new ArrayList<>(MAX_TERMS_PER_PLACE);
				expected.add("zirconite");
				expected.addAll(generated.subList(0, MAX_TERMS_PER_PLACE - 1));
				assertEquals(expected, body.terms());
				assertEquals(3, body.omittedTerms());
				final List<String> ranked = walkthroughRankedTerms(evita, explanation(response).searches().getFirst(),
					missing.word(), "body", "storedPlain", String.join(" ", generated) + " zirconite");
				assertEquals(expected, ranked.subList(0, MAX_TERMS_PER_PLACE));
				assertEquals(ranked.size() - body.terms().size(), body.omittedTerms());
			});
		}

		/**
		 * Checks the diagnostic reads are real while the response reports the original page's IO.
		 *
		 * @param evita engine holding the stored-text fixture
		 */
		@Test
		@UseDataSet(STORED_TEXT_DATA)
		@DisplayName("Keeps the page's IO statistics when reading an excluded owner and its target")
		void shouldKeepIoStatisticsWhenStoredTextIsFetched(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterBy filter = filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber zircon "));
				final RequireConstraint fetch = entityFetch(attributeContentAll());
				final EvitaResponse<SealedEntity> baseline = session.query(query(collection(ARTICLE), filter,
					require(page(1, 1), fetch, queryTelemetry())), SealedEntity.class);
				final EvitaResponse<SealedEntity> explained = session.query(query(collection(ARTICLE), filter,
					require(page(1, 1), fetch, queryTelemetry(explainMissingPrimaryKeys(1)))), SealedEntity.class);
				assertArrayEquals(new int[]{2}, baseline.getPrimaryKeys());
				assertArrayEquals(baseline.getPrimaryKeys(), explained.getPrimaryKeys());
				assertTrue(baseline.getIoFetchCount() > 0);
				assertEquals(baseline.getIoFetchCount(), explained.getIoFetchCount());
				assertEquals(baseline.getIoFetchedSizeBytes(), explained.getIoFetchedSizeBytes());

				final List<PlaceText> stored = explained.getExtraResult(QueryTelemetry.class).getExplainedEntities()
					.entities().getFirst().textSources().getFirst().words().get(1).storedText();
				assertTrue(stored.stream().anyMatch(place -> place.target() == null));
				assertTrue(stored.stream().anyMatch(place -> place.target() != null && place.target() == 1));
				for (final String type : List.of(ARTICLE, CATEGORY)) {
					final EvitaResponse<SealedEntity> separately = session.query(query(collection(type),
						filterBy(entityLocaleEquals(Locale.ENGLISH), entityPrimaryKeyInSet(1)),
						require(fetch, queryTelemetry())), SealedEntity.class);
					assertArrayEquals(new int[]{1}, separately.getPrimaryKeys());
					assertTrue(separately.getIoFetchCount() > 0, type);
				}
			});
		}

		/**
		 * Checks that a live owner's composed text is read from a target that is searched in the archived target scope.
		 *
		 * @param evita engine holding the composition fixture
		 */
		@Test
		@UseDataSet(COMPOSED_RECORD_DATA)
		@DisplayName("Lists the stored text of a composing target in the archived target scope")
		void shouldListArchivedTargetTextWhenBothTargetScopesAreSearched(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				// `unreferenced` is indexed only for a category no article links to, so it holds no article at all
				final FilterBy filter = filterBy(
					entityLocaleEquals(Locale.ENGLISH), scope(LIVE, ARCHIVED), textMatches("canopy unreferenced ")
				);
				final EvitaResponse<EntityReference> response = session.query(query(collection(ARTICLE), filter,
					require(queryTelemetry(explainMissingPrimaryKeys(2), textMatching()))), EntityReference.class);
				final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				final ExplainedEntity article = record.entities().getFirst();
				assertEquals(LIVE, article.scope());
				final TextSource source = article.textSources().getFirst();
				assertEquals(TextSourceStatus.WORDS_MISSING, source.status(), record::toString);
				assertEquals(FulltextTermExactness.EXACT, source.words().getFirst().matchedAs());
				final SourceWord missing = source.words().get(1);
				assertEquals("unreferenced", missing.text());
				assertNull(missing.matchedAs());

				final List<String> terms =
					walkthroughIndexTerms(evita, "completionStop", Locale.ENGLISH, "canopy pasta");
				assertEquals(List.of(new PlaceText(
					new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "name", CATEGORY_REF), 3, terms, 0
				)), missing.storedText(), record::toString);
				assertTrue(missing.omittedTargets().isEmpty());
			});
		}

		/**
		 * A key accepted by the other branch has no English values for the explanation to read.
		 *
		 * @param evita engine holding the stored-text fixture
		 */
		@Test
		@UseDataSet(STORED_TEXT_DATA)
		@DisplayName("Leaves stored text empty when the named key has no values in the query locale")
		void shouldListNoStoredTextWhenTheKeyHasNoValuesInTheLocale(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterBy filter = filterBy(or(
					and(entityLocaleEquals(Locale.ENGLISH), textMatches("amber zircon ")), entityPrimaryKeyInSet(5)
				));
				final EvitaResponse<EntityReference> response = session.query(query(collection(ARTICLE), filter,
					require(queryTelemetry(explainMissingPrimaryKeys(5)))), EntityReference.class);
				final EntityExplanation record = response.getExtraResult(QueryTelemetry.class).getExplainedEntities();
				final TextSource source = record.entities().getFirst().textSources().getFirst();
				assertEquals(TextSourceStatus.WORDS_MISSING, source.status());
				assertEquals(List.of("amber", "zircon"), source.words().stream().map(SourceWord::text).toList());
				for (final SourceWord word : source.words()) {
					assertNull(word.matchedAs());
					assertTrue(word.storedText().isEmpty());
				}
				final EvitaResponse<EntityReference> english = session.query(query(collection(ARTICLE),
					filterBy(entityLocaleEquals(Locale.ENGLISH))), EntityReference.class);
				assertFalse(keys(english).contains(5));
			});
		}

		/**
		 * Verifies that an admitted self target can contribute a field selected only through composition.
		 *
		 * @param evita engine holding the node fixture
		 */
		@Test
		@UseDataSet(STORED_NODE_DATA)
		@DisplayName("Lists a field selected only through composition when the owner references itself")
		void shouldListComposedOnlyTermsWhenTheOwnerReferencesItself(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> response = compareStoredNode(session, 1, textMatches(
					"amber zircon ", inAttribute("name"), inReference("links", inEntity(inAttribute("hidden")))
				));
				final TextSource source = storedNodeExplanation(response).textSources().getFirst();
				final SourceWord missing = missingStoredNodeWord(source, 1, "zircon");
				final List<String> hidden = walkthroughIndexTerms(
					evita, STORED_NODE_ANALYZER, Locale.ENGLISH, "canopy"
				);
				final List<String> name = walkthroughIndexTerms(evita, STORED_NODE_ANALYZER, Locale.ENGLISH, "amber");
				assertEquals(List.of(
					new PlaceText(new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "name", null), null, name, 0),
					new PlaceText(new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "hidden", "links"), 1, hidden, 0)
				), missing.storedText());
				assertTrue(missing.omittedTargets().isEmpty());
			});
		}

		/**
		 * Checks that an indexed self target beyond the first admitted keys is counted and contributes no terms.
		 *
		 * @param evita engine holding the node fixture
		 */
		@Test
		@UseDataSet(STORED_NODE_DATA)
		@DisplayName("Counts the owner as an omitted target when its self-link falls beyond the cap")
		void shouldCountTheOwnerWhenItsSelfTargetFallsBeyondTheCap(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> response = compareStoredNode(session, 200, textMatches(
					"amber zircon ", inAttribute("name"), inReference("links", inEntity(inAssociatedData("payload")))
				));
				final ExplainedEntity owner = storedNodeExplanation(response);
				assertEquals(200, owner.primaryKey());
				final SourceWord missing = missingStoredNodeWord(owner.textSources().getFirst(), 1, "zircon");
				final TextPlace payload = new TextPlace(FulltextFieldKind.ASSOCIATED_DATA, null, "payload", "links");
				final List<String> terms = walkthroughIndexTerms(evita, STORED_NODE_ANALYZER, Locale.ENGLISH, "canopy");
				final List<PlaceText> expected = new ArrayList<>(MAX_TARGETS_PER_REFERENCE);
				for (int target = 101; target < 101 + MAX_TARGETS_PER_REFERENCE; target++) {
					expected.add(new PlaceText(payload, target, terms, 0));
				}
				assertEquals(expected, missing.storedText().stream().filter(place -> place.target() != null).toList());
				assertEquals(List.of(new OmittedTargets("links", 1)), missing.omittedTargets());
			});
		}

		/**
		 * Checks a searched reference attribute as an own place of the explained key.
		 *
		 * @param evita engine holding the node fixture
		 */
		@Test
		@UseDataSet(STORED_NODE_DATA)
		@DisplayName("Lists the stored terms of a searched reference attribute")
		void shouldListStoredReferenceTermsWhenAnAttributeIsSearched(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> response = compareStoredNode(session, 1,
					textMatches("zircon ", inReference("links", inAttribute("label"))));
				final TextSource source = storedNodeExplanation(response).textSources().getFirst();
				final SourceWord missing = missingStoredNodeWord(source, 0, "zircon");
				final List<String> terms = walkthroughRankedTerms(evita, explanation(response).searches().getFirst(),
					missing.word(), "label", STORED_NODE_ANALYZER, "velvet zinnia");
				assertEquals(List.of(new PlaceText(
					new TextPlace(FulltextFieldKind.REFERENCE_ATTRIBUTE, "links", "label", null), null, terms, 0
				)), missing.storedText());
			});
		}

		/**
		 * Checks the comparison against staged values and a staged deletion in the same write session.
		 *
		 * @param evita engine holding the node fixture
		 */
		@Test
		@UseDataSet(STORED_NODE_DATA)
		@DisplayName("Reads the staged owner text and skips a deleted target whose reference row remains")
		void shouldReadStagedTermsWhenATargetIsDeleted(@Nonnull Evita evita) {
			evita.updateCatalog(CATALOG, session -> {
				final FilterConstraint filter = textMatches("amber zircon ", inAttribute("name"),
					inReference("links", inEntity(inAttribute("facetA"))));
				final ExplainedEntity original = storedNodeExplanation(compareStoredNode(session, 6, filter));
				final SourceWord before = missingStoredNodeWord(original.textSources().getFirst(), 1, "zircon");
				assertTrue(before.storedText().stream().anyMatch(place -> Integer.valueOf(7).equals(place.target())));

				session.upsertEntity(session.getEntity(STORED_NODE, 6, attributeContent("name"), dataInLocalesAll())
					.orElseThrow().openForWrite().setAttribute("name", Locale.ENGLISH, "walnut amber"));
				session.deleteEntity(STORED_NODE, 7);
				assertTrue(session.isTransactionOpen());
				final EvitaResponse<EntityReference> response = compareStoredNode(session, 6, filter);
				final ExplainedEntity owner = storedNodeExplanation(response);
				final SourceWord missing = missingStoredNodeWord(owner.textSources().getFirst(), 1, "zircon");
				final List<String> terms = walkthroughRankedTerms(evita, explanation(response).searches().getFirst(),
					missing.word(), "name", STORED_NODE_ANALYZER, "walnut amber");
				assertEquals(List.of(new PlaceText(
					new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "name", null), null, terms, 0
				)), missing.storedText());
				assertTrue(missing.omittedTargets().isEmpty());
				assertTrue(session.getEntity(STORED_NODE, 6, referenceContent("links")).orElseThrow()
					.getReferences("links").stream()
					.anyMatch(ref -> ref.exists() && ref.getReferencedPrimaryKey() == 7));
			});
		}

		/**
		 * Checks that the cap is applied across sources and each source counts its own omitted targets.
		 *
		 * @param evita engine holding the node fixture
		 */
		@Test
		@UseDataSet(STORED_NODE_DATA)
		@DisplayName("Shares the target cap when two sources search disjoint fields of the same reference")
		void shouldShareTheTargetCapWhenSourcesCompareDisjointFields(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> response = compareStoredNode(session, 201, or(
					textMatches("amber zircon ", inAttribute("name"),
						inReference("links", inEntity(inAttribute("facetA")))),
					textMatches("amber sapphire ", inAttribute("name"),
						inReference("links", inEntity(inAttribute("facetB"))))
				));
				final List<TextSource> sources = storedNodeExplanation(response).textSources();
				assertEquals(2, sources.size());
				final SourceWord first = missingStoredNodeWord(sources.getFirst(), 1, "zircon");
				final SourceWord second = missingStoredNodeWord(sources.getLast(), 1, "sapphire");
				final List<String> terms = walkthroughIndexTerms(evita, STORED_NODE_ANALYZER, Locale.ENGLISH, "canopy");
				final TextPlace facet = new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "facetA", "links");
				final List<PlaceText> expected = new ArrayList<>(MAX_TARGETS_PER_REFERENCE);
				for (int target = 101; target < 101 + MAX_TARGETS_PER_REFERENCE; target++) {
					expected.add(new PlaceText(facet, target, terms, 0));
				}
				assertEquals(expected, first.storedText().stream().filter(place -> place.target() != null).toList());
				assertTrue(first.omittedTargets().isEmpty());
				assertTrue(second.storedText().stream().noneMatch(place -> place.target() != null));
				assertEquals(List.of(new OmittedTargets("links", 2)), second.omittedTargets());
			});
		}

		/**
		 * Compares post-snapshot storage reads for the same owner and target projection across different sources.
		 *
		 * @param evita engine holding the node fixture
		 */
		@Test
		@UseDataSet(STORED_NODE_DATA)
		@DisplayName("Keeps post-snapshot storage reads equal when several missing words and sources share a target")
		void shouldKeepLateStorageReadsWhenSourcesShareATarget(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<EntityReference> control;
				final int controlReads;
				try (final StorageAccessScope scope = StorageAccessScope.install()) {
					control = compareStoredNode(session, 5, textMatches("amber zircon ", inAttribute("name"),
						inReference("links", inEntity(inAttribute("facetA"), inAssociatedData("payload")))));
					controlReads = scope.getIoFetchCount() - control.getIoFetchCount();
				}
				final EvitaResponse<EntityReference> repeated;
				final int repeatedReads;
				try (final StorageAccessScope scope = StorageAccessScope.install()) {
					repeated = compareStoredNode(session, 5, or(
						textMatches("amber zircon sapphire ", inAttribute("name"),
							inReference("links", inEntity(inAttribute("facetA")))),
						textMatches("amber opal jasper ", inAttribute("name"),
							inReference("links", inEntity(inAssociatedData("payload"))))
					));
					repeatedReads = scope.getIoFetchCount() - repeated.getIoFetchCount();
				}

				final TextPlace facet = new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "facetA", "links");
				final TextPlace payload = new TextPlace(FulltextFieldKind.ASSOCIATED_DATA, null, "payload", "links");
				final List<TextPlace> composed = List.of(facet, payload);
				final List<String> values = List.of("saxony zigzag canopy", "jasmine opulent copper");
				final List<String> ownTerms = walkthroughIndexTerms(
					evita, STORED_NODE_ANALYZER, Locale.ENGLISH, "amber"
				);
				final PlaceText own = new PlaceText(
					new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "name", null), null, ownTerms, 0
				);
				final ExplainedEntity controlOwner = storedNodeExplanation(control);
				assertEquals(5, controlOwner.primaryKey());
				final List<TextSource> controlSources = controlOwner.textSources();
				assertEquals(1, controlSources.size());
				final SourceWord onlyMissing = missingStoredNodeWord(controlSources.getFirst(), 1, "zircon");
				assertEquals(2, controlSources.getFirst().words().size());
				assertEquals(FulltextTermExactness.EXACT, controlSources.getFirst().words().getFirst().matchedAs());
				final TextSearch controlMatching = explanation(control).searches().getFirst();
				assertEquals(List.of(own,
					new PlaceText(facet, 4, walkthroughRankedTerms(evita, controlMatching, onlyMissing.word(),
						facet.name(), STORED_NODE_ANALYZER, values.getFirst()), 0),
					new PlaceText(payload, 4, walkthroughRankedTerms(evita, controlMatching, onlyMissing.word(),
						payload.name(), STORED_NODE_ANALYZER, values.getLast()), 0)
				), onlyMissing.storedText());
				assertTrue(onlyMissing.omittedTargets().isEmpty());

				final ExplainedEntity repeatedOwner = storedNodeExplanation(repeated);
				assertEquals(controlOwner.primaryKey(), repeatedOwner.primaryKey());
				final List<TextSource> sources = repeatedOwner.textSources();
				final List<TextSearch> searches = explanation(repeated).searches();
				final List<List<String>> expectedWords = List.of(
					List.of("zircon", "sapphire"), List.of("opal", "jasper")
				);
				assertEquals(2, sources.size());
				for (int i = 0; i < sources.size(); i++) {
					final TextSource source = sources.get(i);
					final TextSearch matching = searches.get(i);
					final TextPlace place = composed.get(i);
					assertEquals(source.source(), matching.source());
					assertEquals(3, source.words().size());
					assertEquals(FulltextTermExactness.EXACT, source.words().getFirst().matchedAs());
					for (int word = 1; word < source.words().size(); word++) {
						final SourceWord missing =
							missingStoredNodeWord(source, word, expectedWords.get(i).get(word - 1));
						final List<String> terms = walkthroughRankedTerms(evita, matching, missing.word(),
							place.name(), STORED_NODE_ANALYZER, values.get(i));
						assertEquals(List.of(own, new PlaceText(place, 4, terms, 0)), missing.storedText());
						assertTrue(missing.omittedTargets().isEmpty());
					}
				}
				assertTrue(controlReads > 0, "the control must read storage after the response snapshot");
				assertEquals(controlReads, repeatedReads, "post-snapshot storage reads for the shared target");
			});
		}

		/**
		 * Runs a node query with both the stored comparison and its public analyzed-variant record.
		 *
		 * @param session session to query, including any staged changes
		 * @param key node primary key to explain
		 * @param filter text searches to compare
		 * @return query response with both records
		 */
		@Nonnull
		private EvitaResponse<EntityReference> compareStoredNode(
			@Nonnull EvitaSessionContract session, int key, @Nonnull FilterConstraint filter
		) {
			return session.query(query(collection(STORED_NODE), filterBy(entityLocaleEquals(Locale.ENGLISH), filter),
				require(queryTelemetry(explainMissingPrimaryKeys(key), textMatching()))), EntityReference.class);
		}

		/**
		 * Gets the sole explained key from a node comparison.
		 *
		 * @param response query response containing the explanation
		 * @return record for the explained key
		 */
		@Nonnull
		private ExplainedEntity storedNodeExplanation(@Nonnull EvitaResponse<EntityReference> response) {
			final List<ExplainedEntity> entities = response.getExtraResult(QueryTelemetry.class)
				.getExplainedEntities().entities();
			assertEquals(1, entities.size());
			return entities.getFirst();
		}

		/**
		 * Gets a word after confirming the source and word missed the explained key.
		 *
		 * @param source search source in the entity record
		 * @param position expected word position
		 * @param text expected missing word
		 * @return missing word with its compared places and omissions
		 */
		@Nonnull
		private SourceWord missingStoredNodeWord(@Nonnull TextSource source, int position, @Nonnull String text) {
			assertEquals(TextSourceStatus.WORDS_MISSING, source.status());
			final SourceWord word = source.words().get(position);
			assertEquals(text, word.text());
			assertNull(word.matchedAs());
			return word;
		}

		/**
		 * Checks the terms and stable ordering using the place's public analyzed variants and an index walkthrough.
		 *
		 * @param evita engine serving the analyzer walkthrough
		 * @param matching text matching record of the same search
		 * @param word missing word being compared
		 * @param position expected place position in the missing word's record
		 * @param name expected field name
		 * @param analyzer schema analyzer of the field
		 * @param variants expected analyzed variants of the word for this group
		 * @param values texts read by the indexer from the fixture
		 */
		private void assertStoredTextOrder(
			@Nonnull Evita evita, @Nonnull TextSearch matching, @Nonnull SourceWord word, int position,
			@Nonnull String name, @Nonnull String analyzer, @Nonnull Set<String> variants, @Nonnull String... values
		) {
			final PlaceText stored = word.storedText().get(position);
			assertEquals(name, stored.place().name());
			assertEquals(variants, recordedAnalyzedVariants(matching, word.word(), name));
			final List<String> expected = walkthroughRankedTerms(evita, matching, word.word(), name, analyzer, values);
			assertEquals(Set.copyOf(expected), Set.copyOf(stored.terms()));
			assertEquals(expected, stored.terms());
		}
	}

	/**
	 * Reads the public analyzed variants for a word in the group that searched the field.
	 *
	 * @param search text matching record of the same search
	 * @param word original word id
	 * @param name current field whose group to use
	 * @return analyzed variants, or an empty set when there was no variant for the group
	 */
	@Nonnull
	private static Set<String> recordedAnalyzedVariants(@Nonnull TextSearch search, int word, @Nonnull String name) {
		final SearchPlace searched = search.preparation().places().stream()
			.filter(place -> place.name().equals(name) && place.skipped() == null).findFirst().orElseThrow();
		return search.preparation().words().get(word).groups().stream()
			.filter(group -> group.group() == searched.group()).flatMap(group -> group.variants().stream())
			.filter(variant -> variant.lane() == VariantLane.ANALYZED).map(WordVariant::term)
			.collect(Collectors.toSet());
	}

	/**
	 * Ranks a walkthrough's emitted terms by how much of each term starts a recorded analyzed variant.
	 *
	 * @param evita engine serving the analyzer walkthrough
	 * @param search text matching record of the same search
	 * @param word original id of the missing word
	 * @param name current field whose group to use
	 * @param analyzer schema analyzer of the field
	 * @param values texts read by the indexer from the fixture
	 * @return all distinct index terms in comparison order
	 */
	@Nonnull
	private static List<String> walkthroughRankedTerms(
		@Nonnull Evita evita, @Nonnull TextSearch search, int word, @Nonnull String name,
		@Nonnull String analyzer, @Nonnull String... values
	) {
		final Set<String> variants = recordedAnalyzedVariants(search, word, name);
		final List<String> terms = walkthroughIndexTerms(evita, analyzer, Locale.ENGLISH, values);
		terms.sort(Comparator.comparingInt((String term) -> {
			for (int length = term.length(); length > 0; length--) {
				final String prefix = term.substring(0, length);
				if (variants.stream().anyMatch(variant -> variant.startsWith(prefix))) {
					return length;
				}
			}
			return 0;
		}).reversed());
		return terms;
	}

	/**
	 * Reads distinct terms in their emission order from the last active index-side token row of each value.
	 *
	 * @param evita engine serving the analyzer walkthrough
	 * @param analyzer analyzer declared by the field
	 * @param locale locale of the stored values
	 * @param values texts supplied to the index-side analyzer
	 * @return distinct index terms in encounter order
	 */
	@Nonnull
	private static List<String> walkthroughIndexTerms(
		@Nonnull Evita evita, @Nonnull String analyzer, @Nonnull Locale locale, @Nonnull String... values
	) {
		final Set<String> terms = CollectionUtils.createLinkedHashSet(values.length);
		for (final String value : values) {
			final SideRows side = evita.management().traceAnalyzer(CATALOG, analyzer, locale, value, null).indexSide();
			final TokenRow row = Stream.concat(side.wordsRows().reversed().stream(),
					side.splittingRows().reversed().stream())
				.filter(candidate -> !candidate.skipped()).findFirst().orElseThrow();
			for (final StepToken token : row.tokens()) {
				terms.add(token.term());
			}
		}
		return new ArrayList<>(terms);
	}

	/** Covers output selection, verification and execution parity. */
	@Nested
	@DisplayName("Executed plan publication")
	class ExecutedPlanPublication {
		/** Verification dry runs leave the live root unwritten until the winning plan executes. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Writes only the executed plan when alternative plans are verified")
		void shouldWriteOnlyExecutedPlanWhenAlternativesAreVerified(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint[] filters = {
					textMatches("amber "), referenceHaving(LINKED, entityPrimaryKeyInSet(1)),
					entityPrimaryKeyBetween(1, 2)
				};
				final Query expected = search(filters);
				final Query verified = query(collection(OWNER), expected.getFilterBy(), require(queryTelemetry(),
					debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)));
				final QueryPlanningContext context = context(evita, CATALOG, session, verified, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				assertNull(context.getTelemetryRoot().getTextMatching());
				assertEquals(frameSearches(explanation(recorded(evita, session, expected))),
					frameSearches(explanation(plan.execute())));
			});
		}

		/** Only the requested output authorizes publication of a record. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Leaves the record absent when its output is not requested")
		void shouldBuildNoRecordWhenQueryDoesNotAskForTextMatching(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final RequireConstraint[] modes = {null, queryTelemetry(), queryTelemetry(plan())};
				for (final RequireConstraint mode : modes) {
					final Query query = query(collection(OWNER),
						filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber ")),
						mode == null ? null : require(mode));
					final QueryPlanningContext context = context(evita, CATALOG, session, query, null);
					final QueryPlan plan = QueryPlanner.planQuery(context);
					assertSame(TextMatchesOccurrences.EMPTY, plan.getTextMatchesOccurrences());
					assertNull(field(context, "textMatchesOccurrenceEnumeration"));
					assertNull(field(context, "fulltextPreparationEvidence"));
					final QueryTelemetry telemetry = plan.execute().getExtraResult(QueryTelemetry.class);
					if (mode == null) {
						assertNull(telemetry);
					} else {
						assertNotNull(telemetry);
						assertNull(telemetry.getTextMatching());
					}
				}
				final Query query = search(textMatches("amber "));
				final QueryPlanningContext context = context(
					evita, CATALOG, session, query, TextMatchesOccurrenceDemand.of(OCCURRENCE_FORMULAS)
				);
				final QueryPlan occurrencePlan = QueryPlanner.planQuery(context);
				assertNull(field(context, "fulltextPreparationEvidence"));
				final TextMatchesOccurrences occurrences = occurrencePlan.getTextMatchesOccurrences();
				assertEquals(1, occurrences.occurrences().size());
				assertEquals(1, occurrences.bindings(0).size());
				assertTrue(occurrences.bindings(0).stream().map(ScopeBinding.class::cast)
					.allMatch(binding -> binding.preparations().isEmpty()));
				assertNull(occurrencePlan.execute().getExtraResult(QueryTelemetry.class).getTextMatching());
			});
		}

		/** An explicit demand without telemetry runs without a telemetry root. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Returns the same keys when demand is present without telemetry")
		void shouldDoNothingWhenTextMatchingIsAskedWithoutTelemetry(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(OWNER), search(textMatches("amber ")).getFilterBy());
				final EvitaResponse<?> baseline = QueryPlanner.planQuery(context(
					evita, CATALOG, session, query, null
				)).execute();
				final EvitaResponse<?> response = recorded(evita, session, query);
				assertNull(response.getExtraResult(QueryTelemetry.class));
				assertEquals(keys(baseline), keys(response));
			});
		}

		/** Exercises drops, splits, completion, stale places, composition and negation with and without evidence. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Preserves results and raw plan hashes for the detailed preparation shapes")
		void shouldReturnSamePlansWhenPreparationDetailsAreRecorded(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint dropped = textMatches("když kdyz amber ", inAttribute("title"));
				final Query completion = articleSearch(textMatches("amber když", inAttribute("title")));
				final List<Query> shapes = List.of(
					articleSearch(dropped),
					articleSearch(textMatches("abc123 ", inAttribute("title"))),
					query(completion.getCollection(), completion.getFilterBy(), orderBy(relevanceText())),
					articleSearch(textMatches("amber ")),
					articleSearch(scope(LIVE, ARCHIVED), textMatches("sapphire ")),
					articleSearch(and(dropped, not(dropped)))
				);
				for (final Query shape : shapes) {
					final Query query = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
						require(queryTelemetry(plan())));
					assertPreparationParity(evita, session, query, null, ACTIVE);
				}

				final Query query = query(collection(ARTICLE), articleSearch(dropped).getFilterBy(),
					require(queryTelemetry(plan())));
				assertPreparationParity(evita, session, query, TextMatchesOccurrenceDemand.of(OCCURRENCE_FORMULAS),
					TextMatchesOccurrenceDemand.of(OCCURRENCE_FORMULAS, TEXT_MATCHING));

				final Query composed = articleSearch(scope(LIVE, ARCHIVED), textMatches("canopy "));
				assertEquals(List.of(1), keys(assertComposedPreparationParity(evita, session, composed)));
			});
		}

	}

	/** Exercises text-matching telemetry requested through the public query API. */
	@Nested
	@DisplayName("Asked for in the query")
	class AskedForInTheQuery {

		/**
		 * Root planning reads the listing limit, an explicit zero included, and shares the empty demand for every
		 * non-requesting form.
		 *
		 * @param evita the Evita instance with the shared fulltext dataset
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Resolves occurrence demand only for a direct text-matching part")
		void shouldResolveTextMatchingDemandFromRequest(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query limited = query(collection(OWNER), require(queryTelemetry(textMatching(expandedTerms(5)))));
				final TextMatchesOccurrenceDemand demand = context(evita, CATALOG, session, limited, null)
					.getTextMatchesOccurrenceDemand();
				assertTrue(demand.contains(TEXT_MATCHING));
				assertEquals(5, demand.getExpandedTermsLimit());
				assertTrue(demand.needsPreparationEvidence());

				final Query defaults = query(collection(OWNER), require(queryTelemetry(textMatching())));
				final TextMatchesOccurrenceDemand defaultDemand = context(evita, CATALOG, session, defaults, null)
					.getTextMatchesOccurrenceDemand();
				assertTrue(defaultDemand.contains(TEXT_MATCHING));
				assertEquals(20, defaultDemand.getExpandedTermsLimit());
				assertTrue(defaultDemand.needsPreparationEvidence());

				final Query zero = query(collection(OWNER),
					require(queryTelemetry(plan(), textMatching(expandedTerms(0)))));
				final TextMatchesOccurrenceDemand zeroDemand = context(evita, CATALOG, session, zero, null)
					.getTextMatchesOccurrenceDemand();
				assertTrue(zeroDemand.contains(TEXT_MATCHING));
				assertEquals(0, zeroDemand.getExpandedTermsLimit());
				assertTrue(zeroDemand.needsPreparationEvidence());

				for (final Query query : List.of(
					query(collection(OWNER)),
					query(collection(OWNER), require(queryTelemetry())),
					query(collection(OWNER), require(queryTelemetry(plan()))),
					query(collection(OWNER), require(textMatching())),
					query(collection(OWNER), require(queryTelemetry(), textMatching()))
				)) {
					assertSame(NONE, context(evita, CATALOG, session, query, null).getTextMatchesOccurrenceDemand(),
						query::toString);
				}
			});
		}

		/**
		 * Resolves the occurrence demand from the two optional parts and keeps the ordinary demand shared.
		 *
		 * @param evita the Evita instance with the shared fulltext dataset
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Resolves ranking and text-matching demand independently of sibling order")
		void shouldResolveRankingDemandFromRequest(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query ranking = query(collection(OWNER), require(queryTelemetry(textRanking())));
				final TextMatchesOccurrenceDemand rankingOnly = context(evita, CATALOG, session, ranking, null)
					.getTextMatchesOccurrenceDemand();
				assertTrue(rankingOnly.contains(RANKING));
				assertFalse(rankingOnly.contains(TEXT_MATCHING));
				assertTrue(rankingOnly.needsPreparationEvidence());

				for (final Require requirements : List.of(
					require(queryTelemetry(textMatching(expandedTerms(5)), textRanking())),
					require(queryTelemetry(textRanking(), plan(), textMatching(expandedTerms(5))))
				)) {
					final Query query = query(collection(OWNER), requirements);
					final TextMatchesOccurrenceDemand both = context(evita, CATALOG, session, query, null)
						.getTextMatchesOccurrenceDemand();
					assertTrue(both.contains(RANKING), query::toString);
					assertTrue(both.contains(TEXT_MATCHING), query::toString);
					assertEquals(5, both.getExpandedTermsLimit(), query::toString);
					assertTrue(both.needsPreparationEvidence(), query::toString);
				}

				final Query matching = query(collection(OWNER), require(queryTelemetry(textMatching())));
				final TextMatchesOccurrenceDemand matchingOnly = context(evita, CATALOG, session, matching, null)
					.getTextMatchesOccurrenceDemand();
				assertTrue(matchingOnly.contains(TEXT_MATCHING));
				assertFalse(matchingOnly.contains(RANKING));
				assertEquals(20, matchingOnly.getExpandedTermsLimit());
				assertTrue(matchingOnly.needsPreparationEvidence());

				for (final Query query : List.of(
					query(collection(OWNER)),
					query(collection(OWNER), require(queryTelemetry())),
					query(collection(OWNER), require(queryTelemetry(plan()))),
					query(collection(OWNER), require(textRanking())),
					query(collection(OWNER), require(queryTelemetry(), textRanking()))
				)) {
					assertSame(NONE, context(evita, CATALOG, session, query, null).getTextMatchesOccurrenceDemand(),
						query::toString);
				}
			});
		}

		/**
		 * The public request produces the same complete record as explicit demand on both detail shapes.
		 *
		 * @param evita the Evita instance with the preparation detail dataset
		 */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Attaches the injected demand's record, including its preparation detail")
		void shouldAttachSameRecordWhenQueryAsksForTextMatching(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				for (final Query shape : List.of(
					articleSearch(scope(LIVE), textMatches("amber ")),
					articleSearch(textMatches("amber když", inAttribute("title")))
				)) {
					final TextMatchingExplanation injected = explanation(recorded(evita, session, shape));
					assertNotNull(injected.searches().getFirst().preparation(), shape::toString);
					final Query query = query(shape.getCollection(), shape.getFilterBy(),
						require(queryTelemetry(textMatching())));
					assertEquals(injected, explanation(session.query(query, EntityReference.class)), query::toString);
				}
			});
		}

		/**
		 * Plain telemetry, plan-only telemetry and a top-level part yield telemetry without the record.
		 *
		 * @param evita the Evita instance with the shared fulltext dataset
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Omits the record when the telemetry container does not ask for it")
		void shouldAttachNoRecordWhenTextMatchingIsNotAPartOfQueryTelemetry(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(textMatches("onyx "));
				for (final Require requirements : List.of(
					require(queryTelemetry()), require(queryTelemetry(plan())),
					require(queryTelemetry(), textMatching())
				)) {
					final Query query = query(shape.getCollection(), shape.getFilterBy(), requirements);
					final EvitaResponse<?> response = session.query(query, EntityReference.class);
					final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
					assertNotNull(telemetry, query::toString);
					assertNull(telemetry.getTextMatching(), query::toString);
				}
			});
		}

		/**
		 * A query without a collection refuses `textMatches` with the same usage error whether it asks for the record,
		 * for telemetry alone or for neither.
		 *
		 * @param evita the Evita instance with the shared fulltext dataset
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Refuses text without a collection with the same error when the record is requested")
		void shouldRaiseSameErrorWhenQueryWithoutCollectionAsksForTextMatching(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterBy filter = filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber "));
				final EvitaInvalidUsageException expected = assertThrows(EvitaInvalidUsageException.class,
					() -> session.query(query(filter), EntityReference.class));
				assertTrue(expected.getMessage().contains("`textMatches`"), expected::getMessage);
				for (final Require requirements : List.of(
					require(queryTelemetry()), require(queryTelemetry(textMatching())),
					require(queryTelemetry(textRanking())),
					require(queryTelemetry(textMatching(), textRanking()))
				)) {
					final Query query = query(filter, requirements);
					final EvitaInvalidUsageException actual = assertThrows(EvitaInvalidUsageException.class,
						() -> session.query(query, EntityReference.class), query::toString);
					assertEquals(expected.getClass(), actual.getClass(), query::toString);
					assertEquals(expected.getMessage(), actual.getMessage(), query::toString);
				}
			});
		}

		/**
		 * Compares public queries with the default and zero listing limits against a plan-only request.
		 *
		 * @param evita the Evita instance with single-record postings for the parity queries
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Preserves ordered keys, total count and the executed formula plan")
		void shouldReturnSameResultWhenTextMatchingIsRecorded(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				// Fulltext hashes include impact view identity. Single-record postings share their impact views
				// across plans, so these searches let the test compare raw hashes of prepared formulas.
				for (final Query shape : singleRecordPostingQueries()) {
					final Query baselineQuery = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
						require(queryTelemetry(plan())));
					final EvitaResponse<?> baseline = session.query(baselineQuery, EntityReference.class);
					for (final RequireConstraint telemetry : List.of(
						queryTelemetry(plan(), textMatching()),
						queryTelemetry(plan(), textMatching(expandedTerms(0)))
					)) {
						final Query query = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
							require(telemetry));
						final EvitaResponse<?> response = session.query(query, EntityReference.class);
						assertEquals(keys(baseline), keys(response), query::toString);
						assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount(), query::toString);
						assertSameFormulaPlan(baseline.getExtraResult(QueryTelemetry.class).getPlan(),
							response.getExtraResult(QueryTelemetry.class).getPlan(), query);
						assertFalse(explanation(response).searches().isEmpty(), query::toString);
					}
				}
			});
		}

		/**
		 * Compares executed plans, results and the text-matching record with and without ranking capture.
		 *
		 * @param evita the Evita instance with single-record postings for the parity queries
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Preserves results, plan hashes and the text-matching record when ranking is requested")
		void shouldReturnSameResultWhenTextRankingIsRecorded(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				// Single-record postings share impact views across plans, so their raw formula hashes compare.
				final Query mappedFilter = search(referenceHaving(LABELS, entityHaving(textMatches("copper "))));
				final Query mapped = query(mappedFilter.getCollection(), mappedFilter.getFilterBy(),
					orderBy(relevanceText()));
				final Query own = search(textMatches("onyx "));
				final Query segmented = query(own.getCollection(), own.getFilterBy(), orderBy(segments(
					segment(entityHaving(textMatches("onyx ")), orderBy(relevanceText()), limit(1)),
					segment(orderBy(relevanceText()))
				)));
				for (final Query shape : List.of(mapped, segmented)) {
					final Query requested = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
						require(queryTelemetry(textRanking())));
					final QueryPlan planned = QueryPlanner.planQuery(context(evita, CATALOG, session, requested, null));
					assertFalse(planned.getOrderingOccurrences().isEmpty(), requested::toString);
					assertTrue(planned.getOrderingOccurrences().stream().anyMatch(
						ordering -> Arrays.stream(ordering.slotOccurrenceIds()).anyMatch(slot -> slot.length > 0)
					), requested::toString);
				}

				final List<Query> shapes = new ArrayList<>(singleRecordPostingQueries());
				shapes.add(mapped);
				shapes.add(segmented);
				for (final Query shape : shapes) {
					final Query baselineQuery = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
						require(queryTelemetry(plan())));
					final EvitaResponse<?> baseline = session.query(baselineQuery, EntityReference.class);
					final Query matchingQuery = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
						require(queryTelemetry(plan(), textMatching())));
					final TextMatchingExplanation matching = explanation(
						session.query(matchingQuery, EntityReference.class)
					);
					for (final io.evitadb.api.query.require.QueryTelemetry request : List.of(
						queryTelemetry(plan(), textRanking()),
						queryTelemetry(plan(), textMatching(), textRanking())
					)) {
						final Query query = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
							require(request));
						final EvitaResponse<?> response = session.query(query, EntityReference.class);
						assertEquals(keys(baseline), keys(response), query::toString);
						assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount(), query::toString);
						final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
						assertNotNull(telemetry, query::toString);
						assertSameFormulaPlan(baseline.getExtraResult(QueryTelemetry.class).getPlan(),
							telemetry.getPlan(), query);
						assertEquals(request.getTextMatching() == null ? null : matching, telemetry.getTextMatching(),
							query::toString);
					}
				}
			});
		}

		/**
		 * Executes ranking requests on queries with nothing to rank and checks that telemetry is still returned.
		 *
		 * @param evita the Evita instance with the shared fulltext dataset
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Returns telemetry for ranking requests without a scored result")
		void shouldReturnSameResultWhenRankingHasNothingToCapture(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query empty = search(textMatches("amber "), referenceHaving(LABELS, entityPrimaryKeyInSet(999)));
				for (final Query shape : List.of(
					query(collection(OWNER)),
					search(textMatches("onyx ")),
					query(empty.getCollection(), empty.getFilterBy(), orderBy(relevanceText()))
				)) {
					final Query plainQuery = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
						require(queryTelemetry()));
					final Query rankingQuery = query(shape.getCollection(), shape.getFilterBy(), shape.getOrderBy(),
						require(queryTelemetry(textRanking())));
					final EvitaResponse<?> plain = session.query(plainQuery, EntityReference.class);
					final EvitaResponse<?> ranking = session.query(rankingQuery, EntityReference.class);
					assertEquals(keys(plain), keys(ranking), rankingQuery::toString);
					assertEquals(plain.getTotalRecordCount(), ranking.getTotalRecordCount(), rankingQuery::toString);
					final QueryTelemetry telemetry = ranking.getExtraResult(QueryTelemetry.class);
					assertNotNull(telemetry, rankingQuery::toString);
					assertNull(telemetry.getTextMatching(), rankingQuery::toString);
				}
			});
		}
	}

	/**
	 * Provides parity queries whose fulltext postings share their impact views across plans.
	 *
	 * @return the six filter and ordering shapes used for the raw formula hash comparisons
	 */
	@Nonnull
	private static List<Query> singleRecordPostingQueries() {
		final FilterConstraint text = textMatches("onyx ");
		final FilterConstraint targetText = textMatches("copper ");
		final FilterConstraint branch = and(text, entityPrimaryKeyInSet(1, 2));
		final Query scopedTarget = query(collection(TARGET),
			filterBy(entityLocaleEquals(Locale.ENGLISH), scope(LIVE, ARCHIVED), targetText));
		return List.of(
			scopedTarget,
			search(and(text, not(text))),
			search(referenceHaving(LABELS, text)),
			search(referenceHaving(LABELS, entityHaving(targetText))),
			query(scopedTarget.getCollection(), scopedTarget.getFilterBy(), orderBy(relevanceText())),
			search(or(branch, branch))
		);
	}

	/** Verifies the execution groups, fields and analysis of the published preparation. */
	@Nested
	@DisplayName("Preparation detail")
	class PreparationDetail {

		/** A stale analyzer group and an unknown field are visible without participating in preparation. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Reports the execution groups, places and reasons for skipping fields")
		void shouldListGroupsPlacesAndSkipReasonsWhenTextIsPrepared(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextSearch search = explanation(recorded(evita, session,
					articleSearch(scope(LIVE), textMatches("amber ")))).searches().getFirst();
				assertEquals(PREPARED, search.outcome());
				assertNull(search.emptyReason());
				assertEquals(List.of(
					new SearchGroup(0, List.of("plain"), null, null),
					new SearchGroup(1, List.of("text"), null, null),
					new SearchGroup(2, List.of("accentedStop"), null, null),
					new SearchGroup(3, List.of("text"), CATEGORY_REF, LIVE)
				), search.preparation().groups());
				assertEquals(List.of(
					new SearchPlace(0, 0, FulltextFieldKind.ATTRIBUTE, null, "legacy", OUTDATED),
					new SearchPlace(1, 1, FulltextFieldKind.ATTRIBUTE, null, "subtitle", UNKNOWN_FIELD),
					new SearchPlace(2, 1, FulltextFieldKind.ATTRIBUTE, null, "body", null),
					new SearchPlace(3, 1, FulltextFieldKind.ASSOCIATED_DATA, null, "notes", null),
					new SearchPlace(4, 2, FulltextFieldKind.ATTRIBUTE, null, "title", null),
					new SearchPlace(5, 3, FulltextFieldKind.ATTRIBUTE, null, "name", null)
				), search.preparation().places());
				assertEquals(List.of(
					new WordInGroup(1, List.of(SEARCHED), List.of(), List.of(), List.of(), List.of()),
					new WordInGroup(2, List.of(SEARCHED), List.of(), List.of(), List.of(), List.of()),
					new WordInGroup(3, List.of(SEARCHED), List.of(), List.of(), List.of(), List.of())
				), wordOutcomes(search.preparation().words().getFirst().groups()));
			});
		}

		/** The target scope distinguishes the group while the composing reference and key identify the place. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Shares one composed place id across target and owner scopes")
		void shouldGiveComposedPlaceOneIdWhenTwoTargetScopesAreSearched(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final List<TextSearch> searches = explanation(recorded(evita, session,
					articleSearch(scope(LIVE, ARCHIVED), textMatches("canopy ")))).searches();
				assertEquals(List.of(LIVE, ARCHIVED), searches.stream().map(TextSearch::scope).toList());
				for (final TextSearch search : searches) {
					assertEquals(0, search.source());
					assertEquals(List.of(
						new SearchGroup(3, List.of("text"), CATEGORY_REF, LIVE),
						new SearchGroup(4, List.of("text"), CATEGORY_REF, ARCHIVED)
					), search.preparation().groups().stream()
						.filter(group -> CATEGORY_REF.equals(group.through())).toList());
					assertEquals(List.of(
						new SearchPlace(5, 3, FulltextFieldKind.ATTRIBUTE, null, "name", null),
						new SearchPlace(5, 4, FulltextFieldKind.ATTRIBUTE, null, "name", NO_INDEX)
					), search.preparation().places().stream().filter(place -> place.name().equals("name")).toList());
				}
			});
		}

		/** The entered and folded spellings take distinct drop paths and retain their original ids. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Distinguishes analyzer-empty and folded stop words before a searched word")
		void shouldReportChainEmptyAndStopWordWhenWordsAreDropped(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextSearch search = explanation(recorded(evita, session,
					articleSearch(textMatches("když kdyz amber ", inAttribute("title"))))).searches().getFirst();
				assertEquals(List.of(
					new QueryWord(0, "když", 0, 4, false, List.of(),
						List.of(new WordInGroup(0, List.of(CHAIN_EMPTY), List.of(), List.of(), List.of(), List.of()))),
					new QueryWord(1, "kdyz", 5, 9, false, List.of(),
						List.of(new WordInGroup(0, List.of(STOP_WORD), List.of(), List.of(), List.of(), List.of()))),
					new QueryWord(2, "amber", 10, 15, false, List.of(),
						List.of(new WordInGroup(0, List.of(SEARCHED), List.of(), List.of(), List.of(), List.of())))
				), search.preparation().words().stream().map(word -> new QueryWord(
					word.word(), word.text(), word.startOffset(), word.endOffset(), word.unfinished(), word.parts(),
					wordOutcomes(word.groups())
				)).toList());
			});
		}

		/** The built-in English analyzer stops a word the accented-only stop list leaves searchable. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Reports each analyzer group's outcome for the same word")
		void shouldReportOutcomePerGroupWhenGroupsTreatWordDifferently(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextSearch search = explanation(recorded(evita, session,
					articleSearch(textMatches("the amber ")))).searches().getFirst();
				assertEquals(List.of(
					new WordInGroup(1, List.of(CHAIN_EMPTY), List.of(), List.of(), List.of(), List.of()),
					new WordInGroup(2, List.of(SEARCHED), List.of(), List.of(), List.of(), List.of()),
					new WordInGroup(3, List.of(CHAIN_EMPTY), List.of(), List.of(), List.of(), List.of())
				), wordOutcomes(search.preparation().words().getFirst().groups()));
			});
		}

		/** Original and part offsets address the NFC text, including after a decomposed leading word. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Preserves each split part and its NFC offsets")
		void shouldListPartsAndOffsetsWhenWordIsSplit(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				for (final String raw : List.of("x abc123 ", "cafe\u0301 abc123 ")) {
					final String nfc = Normalizer.normalize(raw, Normalizer.Form.NFC);
					final int start = nfc.indexOf("abc123");
					final TextSearch search = explanation(recorded(evita, session,
						articleSearch(textMatches(raw, inAttribute("title"))))).searches().getFirst();
					assertEquals(raw, search.text());
					final QueryWord word = search.preparation().words().get(1);
					assertEquals(new QueryWord(1, "abc123", start, start + 6, false, List.of(
						new WordPart("abc", start, start + 3),
						new WordPart("123", start + 3, start + 6)
					), List.of(new WordInGroup(
						0, List.of(SEARCHED, SEARCHED, SEARCHED), List.of(), List.of(), List.of(), List.of()
					))),
						new QueryWord(word.word(), word.text(), word.startOffset(), word.endOffset(),
							word.unfinished(), word.parts(), wordOutcomes(word.groups())));
					if (!raw.equals(nfc)) {
						assertNotEquals(raw.indexOf("abc123"), search.preparation().words().get(1).startOffset());
					}
				}
			});
		}

		/** A word still open at the end of the input is marked even when it has split parts. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Marks only the open final word and prints its ellipsis")
		void shouldMarkUnfinishedWordWhenTextIsOpen(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatchingExplanation record = explanation(recorded(evita, session,
					articleSearch(textMatches("amber abc123", inAttribute("title")))));
				assertEquals(List.of(false, true),
					record.searches().getFirst().preparation().words().stream().map(QueryWord::unfinished).toList());
				assertTrue(record.toString().contains("word 2 \"abc123…\" · parts \"abc\", \"123\""));
			});
		}

		/** A chain-empty fragment is admitted if the dictionary completes it to a longer term. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Keeps an unfinished stop word for its completion")
		void shouldKeepStopWordForCompletionWhenFragmentCompletes(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<?> response = recorded(evita, session,
					articleSearch(textMatches("amber když", inAttribute("title"))));
				assertEquals(List.of(1), keys(response));
				final QueryWord word = explanation(response).searches().getFirst().preparation().words().get(1);
				assertTrue(word.unfinished());
				assertEquals(List.of(KEPT_FOR_COMPLETION), word.groups().getFirst().outcomes());
			});
		}

		/** A search with no current place has no word outcomes in any group. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Reports no current place when the selector names only a stale field")
		void shouldReportNoCurrentPlaceWhenOnlyOutdatedPlaceIsSelected(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatchingExplanation record = explanation(recorded(evita, session,
					articleSearch(textMatches("antique ", inAttribute("legacy")))));
				final TextSearch search = record.searches().getFirst();
				assertEquals(MATCHES_NOTHING, search.outcome());
				assertEquals(NO_CURRENT_PLACE, search.emptyReason());
				assertEquals(List.of(), wordOutcomes(search.preparation().words().getFirst().groups()));
				assertTrue(record.toString().contains("word 1 \"antique\": not searched"));
			});
		}

		/** Equal occurrences at different filter paths describe the same preparation. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Reports equal details at distinct paths that share a preparation")
		void shouldShareOnePreparationWhenEqualTextStandsAtTwoPaths(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint text = textMatches("když amber ", inAttribute("title"));
				final List<TextSearch> searches = explanation(recorded(evita, session,
					articleSearch(and(text, not(text))))).searches();
				assertEquals(List.of(0, 1), searches.stream().map(TextSearch::source).toList());
				assertNotEquals(searches.getFirst().path(), searches.getLast().path());
				assertNotNull(searches.getFirst().preparation());
				assertEquals(searches.getFirst().preparation(), searches.getLast().preparation());
			});
		}

		/** Planning reaches each early exit and distinguishes it from a memoized preparation with dropped words. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Explains every empty preparation in the shared catalog")
		void shouldGiveEveryEmptySearchItsReason(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query unsupported = preparationSearch(OWNER, Locale.GERMAN, textMatches("amber "));
				final Query textless = preparationSearch(COMPOSITION_OWNER, Locale.ENGLISH, textMatches("amber "));
				final Query archived = preparationSearch(GROUP, Locale.ENGLISH,
					scope(LIVE, ARCHIVED), textMatches("silver "));
				final Query missingLocale = preparationSearch(OWNER, Locale.FRENCH,
					scope(LIVE, ARCHIVED), textMatches("amber "));
				final Map<Query, EmptyReason> exits = Map.of(
					unsupported, LOCALE_NOT_IN_SCHEMA,
					textless, NO_SEARCHABLE_PLACE,
					archived, NO_ENTITIES_IN_SCOPE,
					missingLocale, NO_TEXT_IN_LOCALE,
					search(textMatches("!!! ")), NO_WORDS,
					search(textMatches("the and of ")), ALL_WORDS_DROPPED
				);
				for (final Map.Entry<Query, EmptyReason> exit : exits.entrySet()) {
					final List<TextSearch> searches = explanation(recorded(evita, session, exit.getKey())).searches();
					final List<TextSearch> empty = searches.stream()
						.filter(search -> search.outcome() == MATCHES_NOTHING).toList();
					assertFalse(empty.isEmpty(), exit.getKey()::toString);
					for (final TextSearch search : empty) {
						assertEquals(exit.getValue(), search.emptyReason(), exit.getKey()::toString);
						if (exit.getValue() == ALL_WORDS_DROPPED) {
							assertEquals(List.of("the", "and", "of"),
								search.preparation().words().stream().map(QueryWord::text).toList());
							assertTrue(search.preparation().words().stream().allMatch(word ->
								word.groups().equals(List.of(new WordInGroup(
									0, List.of(CHAIN_EMPTY), List.of(), List.of(), List.of(), List.of()
								)))));
						} else {
							assertNull(search.preparation());
						}
					}
					if (exit.getKey() == archived) {
						assertEquals(List.of(PREPARED, MATCHES_NOTHING),
							searches.stream().map(TextSearch::outcome).toList());
						assertEquals(List.of(LIVE, ARCHIVED), searches.stream().map(TextSearch::scope).toList());
					}
				}
			});
		}

		/** Reference-row fields keep the reference and the field name as distinct identifiers. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Identifies a reference attribute in the body's execution group")
		void shouldListReferenceAttributePlaceWhenTextIsInReferenceBody(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(referenceHaving(LABELS, textMatches("onyx ")));
				final TextSearch search = explanation(recorded(evita, session, query)).searches().getFirst();
				assertEquals(List.of(new SearchGroup(0, List.of("text"), null, null)), search.preparation().groups());
				assertEquals(List.of(
					new SearchPlace(0, 0, FulltextFieldKind.REFERENCE_ATTRIBUTE, LABELS, "note", null)
				), search.preparation().places());
			});
		}

		/** Alternative translation visits do not change the winning plan's published word list. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Publishes one copy of each prepared word when alternatives are verified")
		void shouldShowSamePreparationWhenSeveralCandidatesTranslateText(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query ordinary = search(textMatches("amber onyx "),
					referenceHaving(LINKED, entityPrimaryKeyInSet(1)), entityPrimaryKeyBetween(1, 2));
				final Query verified = query(ordinary.getCollection(), ordinary.getFilterBy(), require(queryTelemetry(),
					debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)));
				final TextMatchingExplanation expected = explanation(recorded(evita, session, ordinary));
				final TextMatchingExplanation actual = explanation(recorded(evita, session, verified));
				assertEquals(expected, actual);
				assertEquals(1, actual.searches().size());
				assertEquals(List.of("amber", "onyx"),
					actual.searches().getFirst().preparation().words().stream().map(QueryWord::text).toList());
			});
		}
	}

	/**
	 * Indexes the same terms with the synonym step before and after English stemming, and again under an analyzer
	 * carrying {@link VariantOriginFaultStep}. A German-stemmed field whose stemmer protects a synonym serves the
	 * surface-lane cases.
	 * @param evita engine in which to create the catalog fixture
	 */
	@DataSet(VARIANT_ORIGIN_DATA)
	void createVariantOriginDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextLanguage("en", language -> language.wordNumberSplit())
				.withFulltextResource("coatSynonyms", synonymList(
					synonymGroup("jackets", "coats"), synonymGroup("cast", "coat")))
				.withFulltextResource("surfaceSynonyms", synonymList(
					synonymGroup("jäcken", "jack"), synonymGroup("mäntel", "jäcken")))
				.withFulltextResource("protectedSynonym", wordList("coats"))
				.withFulltextResource("protectedSurface", wordList("jäcken"))
				.withFulltextAnalyzer("synonymsFirst", a ->
					a.words(lowercase(), synonyms(resource("coatSynonyms")), englishStemming()))
				.withFulltextAnalyzer("stemmerFirst", a ->
					a.words(lowercase(), englishStemming(protectedWords(resource("protectedSynonym"))),
						synonyms(resource("coatSynonyms"))))
				.withFulltextAnalyzer("surfaceOrigins", a ->
					a.words(lowercase(), synonyms(resource("surfaceSynonyms")),
						germanStemming(protectedWords(resource("protectedSurface")))))
				.withFulltextAnalyzer("faultOrigins", a ->
					a.words(lowercase(), englishStemming(), wordsStep(VariantOriginFaultStep.NAME)))
				.updateVia(session);
			session.defineEntitySchema(ARTICLE).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("before", String.class, attr -> attr.localized().searchable().analyzer("synonymsFirst"))
				.withAttribute("after", String.class, attr -> attr.localized().searchable().analyzer("stemmerFirst"))
				.withAttribute("surface", String.class,
					attr -> attr.localized().searchable().analyzer("surfaceOrigins"))
				.withAttribute("fault", String.class, attr -> attr.localized().searchable().analyzer("faultOrigins"))
				.updateVia(session);
			final List<String> terms = List.of("jacket", "coat", "cost");
			for (int i = 0; i < terms.size(); i++) {
				final String term = terms.get(i);
				session.upsertEntity(session.createNewEntity(ARTICLE, i + 1)
					.setAttribute("before", Locale.ENGLISH, term).setAttribute("after", Locale.ENGLISH, term)
					.setAttribute("surface", Locale.ENGLISH, "jacken").setAttribute("fault", Locale.ENGLISH, term));
			}
			session.upsertEntity(session.createNewEntity(ARTICLE, 4)
				.setAttribute("before", Locale.ENGLISH, "women")
				.setAttribute("after", Locale.ENGLISH, "women")
				.setAttribute("surface", Locale.ENGLISH, "women")
				.setAttribute("fault", Locale.ENGLISH, "women"));
		});
	}

	/**
	 * The diagnostic chain stems the configured synonym along with the typed word.
	 * @param evita engine with the synonym fixture
	 */
	@Test
	@UseDataSet(VARIANT_ORIGIN_DATA)
	@DisplayName("Prints a stemmed synonym and the fuzzy term it reached")
	void shouldPrintVariantsWithSynonymsBeforeStemming(@Nonnull Evita evita) {
		final WordInGroup group = assertVariantGolden(evita, "before", """
			\s\s\s\svariants: jacket STEM, coat SYNONYM (coats), surface jackets WORD, surface coats SYNONYM
			\s\s\s\sEXACT jacket d=0 1 KEPT · before
			\s\s\s\sEXACT coat d=0 1 KEPT · before
			\s\s\s\sFUZZY cost ← coat d=1 1 KEPT · before""");
		assertEquals(List.of(
			new WordVariant(0, VariantLane.ANALYZED, "jacket", FulltextVariantOrigin.STEM, false, List.of()),
			new WordVariant(0, VariantLane.ANALYZED, "coat", FulltextVariantOrigin.SYNONYM, null, List.of("coats")),
			new WordVariant(0, VariantLane.SURFACE_FORM, "jackets", FulltextVariantOrigin.WORD, null, List.of()),
			new WordVariant(0, VariantLane.SURFACE_FORM, "coats", FulltextVariantOrigin.SYNONYM, null, List.of())
		), group.variants());
		assertEquals(List.of(0, 1, 1), group.expansions().stream().map(TermExpansion::variant).toList());
		assertVariantWitness(group, "cost", FulltextTermExactness.FUZZY, 1,
			new WordVariant(0, VariantLane.ANALYZED, "coat", FulltextVariantOrigin.SYNONYM, null, List.of("coats")));
	}

	/**
	 * A synonym introduced after the stemmer retains its configured spelling.
	 * @param evita engine with the synonym fixture
	 */
	@Test
	@UseDataSet(VARIANT_ORIGIN_DATA)
	@DisplayName("Prints the synonym spelling added after stemming")
	void shouldPrintVariantsWithSynonymsAfterStemming(@Nonnull Evita evita) {
		final WordInGroup group = assertVariantGolden(evita, "after", """
			\s\s\s\svariants: jacket STEM, coats SYNONYM (coats), surface jackets WORD
			\s\s\s\sEXACT jacket d=0 1 KEPT · after
			\s\s\s\sFUZZY coat ← coats d=1 1 KEPT · after""");
		final WordVariant synonym =
			new WordVariant(0, VariantLane.ANALYZED, "coats", FulltextVariantOrigin.SYNONYM, null, List.of("coats"));
		assertEquals(List.of(
			new WordVariant(0, VariantLane.ANALYZED, "jacket", FulltextVariantOrigin.STEM, false, List.of()),
			synonym,
			new WordVariant(0, VariantLane.SURFACE_FORM, "jackets", FulltextVariantOrigin.WORD, null, List.of())
		), group.variants());
		assertVariantWitness(group, "coat", FulltextTermExactness.FUZZY, 1, synonym);
	}

	/**
	 * Compares the variant and expansion lines from the real planned search.
	 * @param evita engine with the synonym fixture
	 * @param field field whose analyzer and term listing are checked
	 * @param expected expected variant and expansion lines
	 * @return the structured group from the same recorded query
	 */
	@Nonnull
	private static WordInGroup assertVariantGolden(
		@Nonnull Evita evita, @Nonnull String field, @Nonnull String expected
	) {
		return evita.queryCatalog(CATALOG, session -> {
			final Query query = articleSearch(textMatches("jackets ", inAttribute(field)));
			final EvitaResponse<?> response = recorded(evita, session, query);
			final String printed = explanation(response).toString();
			final int start = printed.indexOf("\n    ", printed.indexOf("group 0: SEARCHED"));
			final int end = printed.indexOf("\n    FUZZY cap", start);
			assertTrue(start >= 0 && end > start, printed);
			assertEquals(expected, printed.substring(start + 1, end), printed);
			return expansionGroup(response);
		});
	}

	/**
	 * The synonym is protected from stemming and its normalized surface finds the indexed stem `jack`.
	 * @param evita engine with the synonym fixture
	 */
	@Test
	@UseDataSet(VARIANT_ORIGIN_DATA)
	@DisplayName("Credits the synonym when only its surface reaches the stem")
	void shouldWitnessSynonymSurface(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = articleSearch(textMatches("mäntel ", inAttribute("surface")));
			final WordInGroup group = expansionGroup(recorded(evita, session, query));
			assertVariantWitness(group, "jack", FulltextTermExactness.EXACT, 0,
				new WordVariant(0, VariantLane.SURFACE_FORM, "jacken", FulltextVariantOrigin.SYNONYM, null, List.of()));
		});
	}

	/**
	 * The synonym also reaches `jack` exactly, but the typed surface takes precedence.
	 * @param evita engine with the synonym fixture
	 */
	@Test
	@UseDataSet(VARIANT_ORIGIN_DATA)
	@DisplayName("Credits an ordinary surface over an exact synonym reach")
	void shouldPreferOrdinarySurfaceOverSynonymStem(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = articleSearch(textMatches("jäcken ", inAttribute("surface")));
			final EvitaResponse<?> response = recorded(evita, session, query);
			final WordInGroup group = expansionGroup(response);
			assertTrue(group.variants().contains(
				new WordVariant(0, VariantLane.ANALYZED, "jack", FulltextVariantOrigin.SYNONYM, null, List.of("jack"))
			));
			assertVariantWitness(group, "jack", FulltextTermExactness.EXACT, 0,
				new WordVariant(0, VariantLane.SURFACE_FORM, "jacken", FulltextVariantOrigin.WORD, null, List.of()));
			assertTrue(explanation(response).toString().contains("EXACT jack ← surface jacken d=0"));
		});
	}

	/**
	 * Both analyzed inputs are one edit from `cost`.
	 * @param evita engine with the synonym fixture
	 */
	@Test
	@UseDataSet(VARIANT_ORIGIN_DATA)
	@DisplayName("Credits the ordinary analyzed variant at the shared fuzzy distance")
	void shouldPreferOrdinaryVariantAtEqualDistance(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = articleSearch(textMatches("cast ", inAttribute("before")));
			final WordInGroup group = expansionGroup(recorded(evita, session, query));
			assertTrue(group.variants().contains(
				new WordVariant(0, VariantLane.ANALYZED, "coat", FulltextVariantOrigin.SYNONYM, null, List.of("coat"))
			));
			assertVariantWitness(group, "cost", FulltextTermExactness.FUZZY, 1,
				new WordVariant(0, VariantLane.ANALYZED, "cast", FulltextVariantOrigin.STEM, true, List.of()));
		});
	}

	/**
	 * An equal prefix reach from the analyzed input precedes the raw fragment reach.
	 * @param evita engine with the synonym fixture
	 */
	@Test
	@UseDataSet(VARIANT_ORIGIN_DATA)
	@DisplayName("Lists the unstemmed fragment and breaks the completion tie in walk order")
	void shouldRecordFragmentWithAnalyzedPrefixWitness(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = articleSearch(textMatches("wome", inAttribute("before")));
			final EvitaResponse<?> response = recorded(evita, session, query);
			final WordInGroup group = expansionGroup(response);
			assertTrue(group.variants().contains(
				new WordVariant(0, VariantLane.FRAGMENT, "wome", FulltextVariantOrigin.WORD, null, List.of())
			));
			assertVariantWitness(group, "women", FulltextTermExactness.PREFIX, 0,
				new WordVariant(0, VariantLane.ANALYZED, "wome", FulltextVariantOrigin.STEM, true, List.of()));
			assertTrue(explanation(response).toString().contains("fragment wome WORD (not stemmed)"));
		});
	}

	/**
	 * Checks that diagnostic analysis leaves the production chains and the executed terms intact.
	 * @param evita engine with the synonym fixture
	 */
	@Test
	@UseDataSet(VARIANT_ORIGIN_DATA)
	@DisplayName("Preserves executed terms, hashes and results before and after recording")
	void shouldPreserveSynonymPreparationAroundRecording(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query shape = articleSearch(textMatches("jackets ", inAttribute("before")));
			final Query ordinary = query(shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan())));
			final Query requested = query(shape.getCollection(), shape.getFilterBy(),
				require(queryTelemetry(plan(), textMatching())));
			final EvitaResponse<?> before = QueryPlanner.planQuery(context(evita, CATALOG, session, ordinary, null))
				.execute();
			final EvitaResponse<?> traced = recorded(evita, session, requested);
			final EvitaResponse<?> after = QueryPlanner.planQuery(context(evita, CATALOG, session, ordinary, null))
				.execute();
			final FormulaPlan baseline = before.getExtraResult(QueryTelemetry.class).getPlan();
			for (final EvitaResponse<?> response : List.of(traced, after)) {
				assertEquals(keys(before), keys(response));
				assertEquals(before.getTotalRecordCount(), response.getTotalRecordCount());
				assertSameFormulaPlan(baseline, response.getExtraResult(QueryTelemetry.class).getPlan(), ordinary);
			}
			assertEquals(List.of("jacket", "coat", "cost"),
				expansionGroup(traced).expansions().stream().map(TermExpansion::term).toList());
		});
	}

	/** Every fault the step can arm stays unreached, because the record never replays a chain with an extension. */
	@ParameterizedTest
	@EnumSource(value = Fault.class, names = {"FAIL_TO_COMPILE", "ALTER_TERMS", "DROP_TERMS", "FAIL_DURING_REPLAY"})
	@UseDataSet(VARIANT_ORIGIN_DATA)
	@DisplayName("Uses the actual analyzed input when the configured extension prevents origin replay")
	void shouldKeepSearchResultsWithoutReplayingExtension(@Nonnull Fault fault, @Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = articleSearch(textMatches("jackets ", inAttribute("fault")));
			final EvitaResponse<?> baseline = recorded(evita, session, query);
			final WordInGroup group = expansionGroup(baseline);
			assertEquals(List.of(
				new WordVariant(0, VariantLane.ANALYZED, "jacket", null, null, List.of()),
				new WordVariant(0, VariantLane.SURFACE_FORM, "jackets", FulltextVariantOrigin.WORD, null, List.of())
			), group.variants());
			assertVariantWitness(group, "jacket", FulltextTermExactness.EXACT, 0, group.variants().getFirst());

			final EvitaResponse<?> traced = VariantOriginFaultStep.withFault(fault,
				() -> recorded(evita, session, query));

			assertEquals(0, VariantOriginFaultStep.armedCreations());
			assertEquals(keys(baseline), keys(traced));
			assertEquals(group.variants(), expansionGroup(traced).variants());
		});
	}

	/** Without this control, a fault the step stopped observing would leave the extension test vacuously green. */
	@Test
	@UseDataSet(VARIANT_ORIGIN_DATA)
	@DisplayName("Reaches an armed fault when the extension chain is compiled afresh")
	void shouldReachArmedFaultWhenExtensionChainIsCompiled(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			try (final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry())) {
				assertThrows(RuntimeException.class, () -> VariantOriginFaultStep.withFault(Fault.FAIL_TO_COMPILE,
					() -> registry.getCompiledAnalyzer(session.getCatalogSchema(), "faultOrigins", Locale.ENGLISH)));

				assertTrue(VariantOriginFaultStep.armedCreations() > 0);
			}
		});
	}

	/**
	 * Places {@link PassThroughSplittingStep} in the English splitting phase and indexes one stemmed title.
	 * @param evita engine in which to create the catalog fixture
	 */
	@DataSet(SPLITTING_EXTENSION_DATA)
	void createSplittingExtensionDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.updateCatalogSchema(new CreateFulltextLanguageSchemaMutation("en", new AnalysisStep[]{
				standardTokenizer(), AnalysisStep.of(PassThroughSplittingStep.NAME, Map.of())
			}));
			session.getCatalogSchema().openForWrite()
				.withFulltextAnalyzer("coatStems", a -> a.words(lowercase(), englishStemming()))
				.updateVia(session);
			session.defineEntitySchema(ARTICLE).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class, attr -> attr.localized().searchable().analyzer("coatStems"))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(ARTICLE, 1)
				.setAttribute("title", Locale.ENGLISH, "coats"));
		});
	}

	/** The replay starts after splitting, so an extension in the splitting phase leaves the word chain replayable. */
	@Test
	@UseDataSet(SPLITTING_EXTENSION_DATA)
	@DisplayName("Retains the stem origin and changed comparison after an extension splits the original input")
	void shouldKeepStemOriginWithSplittingExtension(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final EvitaResponse<?> response = recorded(evita, session,
				articleSearch(textMatches("coats ", inAttribute("title"))));
			assertEquals(List.of(1), keys(response));

			final WordInGroup group = expansionGroup(response);
			final WordVariant stem = new WordVariant(0, VariantLane.ANALYZED, "coat",
				FulltextVariantOrigin.STEM, false, List.of());
			assertEquals(stem, group.variants().getFirst());
			assertVariantWitness(group, "coat", FulltextTermExactness.EXACT, 0, stem);
		});
	}

	/**
	 * Asserts the winning row and resolves its witness through the same group's public list.
	 * @param group group that owns the expansion row and its variants
	 * @param term stem selected by an expansion leg
	 * @param kind expected matching class
	 * @param distance expected edit distance
	 * @param witness expected query variant at the row’s witness index
	 */
	private static void assertVariantWitness(
		@Nonnull WordInGroup group, @Nonnull String term, @Nonnull FulltextTermExactness kind, int distance,
		@Nonnull WordVariant witness
	) {
		final TermExpansion row = group.expansions().stream().filter(it -> it.term().equals(term))
			.findFirst().orElseThrow(() -> new AssertionError(group));
		assertEquals(kind, row.kind());
		assertEquals(distance, row.distance());
		assertEquals(witness, group.variants().get(row.variant()));
	}

	/** Checks listed expansions, their fates and the telemetry impact on execution. */
	@Nested
	@DisplayName("Expansion details")
	class ExpansionDetails {
		/** A single field offers 103 distinct completions, including the three its heap discards. */
		@Test
		@UseDataSet(EXPANSION_RECORD_DATA)
		@DisplayName("Counts rejected prefix stems in the only field")
		void shouldRecordDistinctPrefixCapDrops(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final WordInGroup group = expansionGroup(recorded(evita, session,
					articleSearch(textMatches("zircon", inAttribute("title")))));
				assertEquals(new CapOutcome(0, FulltextTermExactness.PREFIX, 100, 3, 100), group.cap().getFirst());
			});
		}

		/** The second field adds one distinct stem despite repeating every offer of the first field. */
		@Test
		@UseDataSet(EXPANSION_RECORD_DATA)
		@DisplayName("Counts overlapping field offers once and merges the field views")
		void shouldRecordDistinctPrefixCapDropsAcrossFields(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final WordInGroup group =
					expansionGroup(recorded(evita, session, articleSearch(textMatches("zircon"))));
				assertEquals(new CapOutcome(0, FulltextTermExactness.PREFIX, 100, 4, 100), group.cap().getFirst());
				final TermExpansion shared = group.expansions().stream()
					.filter(row -> row.term().equals("zirconaa")).findFirst().orElseThrow();
				assertEquals(2, shared.documents());
				assertEquals(Set.of(0, 1), Set.copyOf(shared.places()));
				assertEquals(TermFate.KEPT, shared.fate());
			});
		}

		/** Two substitutions provide 110 distinct typo stems in the same field. */
		@Test
		@UseDataSet(EXPANSION_RECORD_DATA)
		@DisplayName("Counts rejected fuzzy stems in the only field")
		void shouldRecordDistinctFuzzyCapDrops(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final WordInGroup group = expansionGroup(recorded(evita, session,
					articleSearch(textMatches("abaaaaaaaaaaaaaa ", inAttribute("title")))));
				assertEquals(List.of(new CapOutcome(0, FulltextTermExactness.FUZZY, 100, 10, 100)), group.cap());
			});
		}

		/** The original's typo neighbour remains in its exact part with its own separate row. */
		@Test
		@UseDataSet(EXPANSION_RECORD_DATA)
		@DisplayName("Reports the removal of an original's inexact view matched exactly by a part")
		void shouldDescribeExactPartDrop(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final WordInGroup group = expansionGroup(recorded(evita, session,
					articleSearch(textMatches("abcdefgh_x ", inAttribute("title")))));
				final List<TermExpansion> rows = group.expansions().stream()
					.filter(row -> row.term().equals("abcdefgh")).toList();
				assertEquals(2, rows.size());
				assertEquals(1, rows.getFirst().part());
				assertEquals(FulltextTermExactness.EXACT, rows.getFirst().kind());
				assertEquals(TermFate.KEPT, rows.getFirst().fate());
				assertEquals(new WordVariant(1, VariantLane.ANALYZED, "abcdefgh", FulltextVariantOrigin.WORD,
					null, List.of()), group.variants().get(rows.getFirst().variant()));
				assertEquals(0, rows.getLast().part());
				assertEquals(FulltextTermExactness.FUZZY, rows.getLast().kind());
				assertEquals(TermFate.EXACT_PART_DROP, rows.getLast().fate());
				assertEquals(0, group.variants().get(rows.getLast().variant()).part());
			});
		}

		/** The stop word's typo neighbour survives expansion but cannot admit the unfinished word. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Reports completion withdrawal before any retention pass")
		void shouldReportCompletionWithdrawalBeforeBudget(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextSearch search = explanation(recorded(evita, session,
					articleSearch(textMatches("pasto", inAttribute("title"))))).searches().getFirst();
				assertEquals(ALL_WORDS_DROPPED, search.emptyReason());
				assertEquals(List.of(), search.preparation().budget());
				final WordInGroup group = search.preparation().words().getFirst().groups().getFirst();
				assertEquals(List.of(new TermExpansion(0, "pasta", FulltextTermExactness.FUZZY, 1, 1, List.of(0),
					TermFate.COMPLETION_WITHDRAWN, null, 0)), group.expansions());
			});
		}

		/** Three exact synonyms survive above the public limit and the remaining rows are counted. */
		@Test
		@UseDataSet(EXPANSION_RECORD_DATA)
		@DisplayName("Lists all three exact stems above a limit of two")
		void shouldListExactRowsAboveExpansionLimit(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = articleSearch(textMatches("zircon", inAttribute("title")));
				final Query requested = query(shape.getCollection(), shape.getFilterBy(),
					require(queryTelemetry(textMatching(expandedTerms(2)))));
				final WordInGroup group = expansionGroup(session.query(requested, EntityReference.class));
				assertEquals(5, group.expansions().size());
				assertEquals(Set.of("zircon", "quartz", "garnet"), group.expansions().subList(0, 3).stream()
					.filter(row -> row.kind() == FulltextTermExactness.EXACT)
					.map(TermExpansion::term).collect(Collectors.toSet()));
				assertEquals(List.of(new OmittedTerms(TermFate.KEPT, 98)), group.omitted());
			});
		}

		/** Requesting a zero limit retains every exact row and reports the omitted inexact rows. */
		@Test
		@UseDataSet(EXPANSION_RECORD_DATA)
		@DisplayName("Lists exact stems only with a zero limit")
		void shouldListOnlyExactRowsWhenExpansionLimitIsZero(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = articleSearch(textMatches("zircon", inAttribute("title")));
				final Query requested = query(shape.getCollection(), shape.getFilterBy(),
					require(queryTelemetry(textMatching(expandedTerms(0)))));
				final WordInGroup group = expansionGroup(session.query(requested, EntityReference.class));
				assertEquals(3, group.expansions().size());
				assertTrue(group.expansions().stream().allMatch(row -> row.kind() == FulltextTermExactness.EXACT));
				assertEquals(List.of(new OmittedTerms(TermFate.KEPT, 100)), group.omitted());
			});
		}

		/** The listing limit and the request to record expansions leave membership and executed plan hashes alone. */
		@Test
		@UseDataSet(EXPANSION_RECORD_DATA)
		@DisplayName("Changes the listing without changing result keys, count or plan hash")
		void shouldChangeExpansionListingWithoutChangingResults(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = articleSearch(textMatches("zircon", inAttribute("title")));
				final Query ordinary =
					query(shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan())));
				final EvitaResponse<?> baseline = session.query(ordinary, EntityReference.class);
				for (final int limit : new int[]{1, 20}) {
					final Query requested = query(shape.getCollection(), shape.getFilterBy(),
						require(queryTelemetry(plan(), textMatching(expandedTerms(limit)))));
					final EvitaResponse<?> response = session.query(requested, EntityReference.class);
					assertEquals(3 + limit, expansionGroup(response).expansions().size());
					assertEquals(keys(baseline), keys(response));
					assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount());
					assertSameFormulaPlan(baseline.getExtraResult(QueryTelemetry.class).getPlan(),
						response.getExtraResult(QueryTelemetry.class).getPlan(), requested);
				}
			});
		}

		/** A composed group publishes its target expansion alongside the lifted budget pass. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Reports composed expansion rows, cap and budget")
		void shouldReportComposedExpansionAndBudget(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final EvitaResponse<?> response = recorded(evita, session, articleSearch(textMatches("canopy ")));
				final TextSearch search = explanation(response).searches().getFirst();
				final int groupId = search.preparation().groups().stream().filter(group -> group.through() != null)
					.findFirst().orElseThrow().group();
				final WordInGroup group = search.preparation().words().getFirst().groups().stream()
					.filter(entry -> entry.group() == groupId).findFirst().orElseThrow();
				assertEquals(List.of(SEARCHED), group.outcomes());
				assertTrue(group.omitted().isEmpty());
				final List<BudgetPass> passes = search.preparation().budget();
				assertEquals(1, passes.size());
				assertEquals(BudgetUnit.TARGET_AND_OWNER_POSTINGS, passes.getFirst().unit());
				assertEquals(2, passes.getFirst().reserved());
				assertEquals(new LiftingWork(1, 0, 1, 1, 2), passes.getFirst().lifting());
				assertEquals(List.of(new TermExpansion(
					0, "canopi", FulltextTermExactness.EXACT, 0, 1, List.of(5), TermFate.KEPT, new TermLift(1L, 2L), 0
				)), group.expansions());
				assertVariantWitness(group, "canopi", FulltextTermExactness.EXACT, 0,
					new WordVariant(0, VariantLane.ANALYZED, "canopi", FulltextVariantOrigin.STEM, false, List.of()));
				assertEquals(List.of(
					new WordVariant(0, VariantLane.ANALYZED, "canopi", FulltextVariantOrigin.STEM, false, List.of()),
					new WordVariant(0, VariantLane.SURFACE_FORM, "canopy", FulltextVariantOrigin.WORD, null, List.of())
				), group.variants());
				assertEquals(List.of(new CapOutcome(0, FulltextTermExactness.FUZZY, 0, 0, 100)), group.cap());
				assertEquals("""
					textMatches('canopy\s') · source 0 · en · LIVE · PREPARED
					path: filterBy › textMatches
					places: 6 in 4 groups
					group 0 · analyzer plain · 1 place
					  legacy: SKIPPED (OUTDATED)
					group 1 · analyzer text · 3 places
					  body, notes (associated data)
					  subtitle: SKIPPED (UNKNOWN_FIELD)
					group 2 · analyzer accentedStop · 1 place
					  title
					group 3 · analyzer text · through category · target LIVE · 1 place
					  name
					word 1 "canopy"
					  group 1: SEARCHED
					    variants: canopi STEM, surface canopy WORD
					    FUZZY cap 100 not reached
					  group 2: SEARCHED
					    variants: canopy WORD, surface canopy WORD
					    FUZZY cap 100 not reached
					  group 3: SEARCHED
					    variants: canopi STEM, surface canopy WORD
					    EXACT canopi d=0 1 KEPT · name · owners 1 · charge 2
					    FUZZY cap 100 not reached
					budget: TARGET_AND_OWNER_POSTINGS · limit 3585064 · reserved 2 · WITHIN_LIMIT\
					 · lifting 1 attempts, 0 reused, 1 targets read, 1 owner lookups, 2 owner postings read""",
					explanation(response).toString());
			});
		}

		/** Live and archived target postings produce independent rows for the same logical place. */
		@Test
		@UseDataSet(COMPOSED_RECORD_DATA)
		@DisplayName("Lists the same stem independently in both target scopes")
		void shouldListComposedRowsForBothTargetScopes(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = articleSearch(scope(LIVE, ARCHIVED), textMatches("canopy "));
				final EvitaResponse<?> response = assertComposedPreparationParity(evita, session, query);
				assertEquals(List.of(1, 2), keys(response));
				final TextSearch search = explanation(response).searches().getFirst();
				final List<SearchGroup> groups = search.preparation().groups();
				assertEquals(List.of(LIVE, ARCHIVED), groups.stream().map(SearchGroup::targetScope).toList());
				final List<WordInGroup> rows = search.preparation().words().getFirst().groups();
				assertEquals(List.of(new TermExpansion(
					0, "canopy", FulltextTermExactness.EXACT, 0, 2, List.of(0), TermFate.KEPT, new TermLift(1L, 4L), 0
				)), rows.getFirst().expansions());
				assertEquals(List.of(new TermExpansion(
					0, "canopy", FulltextTermExactness.EXACT, 0, 1, List.of(0), TermFate.KEPT, new TermLift(2L, 3L), 0
				)), rows.getLast().expansions());
				assertFalse(rows.getFirst().cap().isEmpty());
				assertFalse(rows.getLast().cap().isEmpty());

				final Query completion = articleSearch(scope(LIVE, ARCHIVED), textMatches("pasto"));
				final TextSearch completed = explanation(assertComposedPreparationParity(evita, session, completion))
					.searches().getFirst();
				final List<WordInGroup> groupsOfWord = completed.preparation().words().getFirst().groups();
				final TermExpansion live = groupsOfWord.getFirst().expansions().stream()
					.filter(row -> row.term().equals("pasta")).findFirst().orElseThrow();
				assertEquals(List.of(0), live.places());
				assertEquals(TermFate.KEPT, live.fate());
				final TermExpansion archived = groupsOfWord.getLast().expansions().stream()
					.filter(row -> row.term().equals("pasta")).findFirst().orElseThrow();
				assertEquals(List.of(0), archived.places());
				assertEquals(TermFate.COMPLETION_WITHDRAWN, archived.fate());
				assertEquals(new TermLift(null, null), archived.lift());

				final Query limited = query(completion.getCollection(), completion.getFilterBy(),
					require(queryTelemetry(textMatching(expandedTerms(1)))));
				final TextSearch listed = explanation(session.query(limited, EntityReference.class))
					.searches().getFirst();
				final List<WordInGroup> limitedGroups = listed.preparation().words().getFirst().groups();
				assertEquals(List.of(live), limitedGroups.getFirst().expansions());
				assertEquals(List.of(new OmittedTerms(TermFate.KEPT, 1)), limitedGroups.getFirst().omitted());
				assertEquals(groupsOfWord.getFirst().cap(), limitedGroups.getFirst().cap());
				assertEquals(List.of(archived), limitedGroups.getLast().expansions());
				assertTrue(limitedGroups.getLast().omitted().isEmpty());
			});
		}

		/** One owner links to both matching targets in the same scope. */
		@Test
		@UseDataSet(COMPOSED_RECORD_DATA)
		@DisplayName("Separates target postings, distinct owners and budget charge")
		void shouldKeepTargetFrequencyOwnerCountAndChargeSeparate(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = articleSearch(textMatches("canopy "));
				final EvitaResponse<?> response = assertComposedPreparationParity(evita, session, query);
				assertEquals(List.of(1), keys(response));
				final TermExpansion row = expansionGroup(response).expansions().getFirst();
				assertEquals(2, row.documents());
				assertEquals(new TermLift(1L, 4L), row.lift());
			});
		}

		/** A target posting can survive retention without matching any owner. */
		@Test
		@UseDataSet(COMPOSED_RECORD_DATA)
		@DisplayName("Reports a kept term with no owners")
		void shouldReportKeptComposedTermWithoutOwners(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = articleSearch(textMatches("unreferenced "));
				final EvitaResponse<?> response = assertComposedPreparationParity(evita, session, query);
				assertTrue(keys(response).isEmpty());
				final TermExpansion row = expansionGroup(response).expansions().getFirst();
				assertEquals(TermFate.KEPT, row.fate());
				assertEquals(new TermLift(0L, 1L), row.lift());
				assertTrue(explanation(response).toString()
					.contains("EXACT unreferenced d=0 1 KEPT · name · no owners · charge 1"));
			});
		}

		/** The response includes all expansion-specific text blocks. */
		@Test
		@UseDataSet(EXPANSION_RECORD_DATA)
		@DisplayName("Prints expansions, omitted counts, cap status and the budget")
		void shouldPrintExpansionAndBudgetDetails(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = articleSearch(textMatches("zircon", inAttribute("title")));
				final Query requested = query(shape.getCollection(), shape.getFilterBy(),
					require(queryTelemetry(textMatching(expandedTerms(1)))));
				final String actual = explanation(session.query(requested, EntityReference.class)).toString();
				assertEquals("""
					textMatches('zircon') · source 0 · en · LIVE · PREPARED
					path: filterBy › textMatches
					places: 1 place in 1 group
					group 0 · analyzer gems · 1 place
					  title
					word 1 "zircon…"
					  group 0: SEARCHED
					    variants: zircon WORD, quartz SYNONYM (quartz), garnet SYNONYM (garnet),\s\
					surface zircon WORD, surface quartz SYNONYM, surface garnet SYNONYM,\s\
					fragment zircon WORD (not stemmed)
					    EXACT zircon d=0 1 KEPT · title
					    EXACT quartz d=0 1 KEPT · title
					    EXACT garnet d=0 1 KEPT · title
					    PREFIX zirconaa ← zircon d=0 1 KEPT · title
					    not listed: 99 KEPT
					    PREFIX cap 100 reached (3 dropped)
					    FUZZY cap 100 not reached
					budget: POSTINGS · limit 3585064 · reserved 3 · WITHIN_LIMIT""", actual);
			});
		}
	}

	/** Reads the only word and group of a single-group telemetry query. */
	@Nonnull
	private static WordInGroup expansionGroup(@Nonnull EvitaResponse<?> response) {
		return explanation(response).searches().getFirst().preparation().words().getFirst().groups().getFirst();
	}

	/** Projects the group entries onto the word preparation outcomes used in the preparation checks. */
	@Nonnull
	private static List<WordInGroup> wordOutcomes(@Nonnull List<WordInGroup> groups) {
		return groups.stream()
			.map(group -> new WordInGroup(group.group(), group.outcomes(), List.of(), List.of(), List.of(), List.of()))
			.toList();
	}

	/** Pins the text written by the public records. */
	@Nested
	@DisplayName("Text rendering")
	class TextRendering {
		/** Prints two sources in scope order, including negation, and a separate empty record. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Prints the ordered search record and the empty record")
		void shouldPrintRecordAsGoldenText(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = search(scope(LIVE, ARCHIVED), textMatches("amber "), not(textMatches("green ")));
				assertEquals("""
					textMatches('amber\s') · source 0 · en · LIVE · PREPARED
					path: filterBy › textMatches
					places: 3 in 1 group
					group 0 · analyzer text · 3 places
					  name, singleLabels.note, labels.note
					word 1 "amber"
					  group 0: SEARCHED
					    variants: amber STEM unchanged, surface amber WORD
					    EXACT amber d=0 7 KEPT · name, singleLabels.note, labels.note
					    FUZZY cap 100 not reached
					budget: POSTINGS · limit 3585060 · reserved 7 · WITHIN_LIMIT
					textMatches('amber\s') · source 0 · en · ARCHIVED · PREPARED
					path: filterBy › textMatches
					places: 2 in 1 group
					group 0 · analyzer text · 2 places
					  name, labels.note
					word 1 "amber"
					  group 0: SEARCHED
					    variants: amber STEM unchanged, surface amber WORD
					    EXACT amber d=0 2 KEPT · name, labels.note
					    FUZZY cap 100 not reached
					budget: POSTINGS · limit 3585064 · reserved 2 · WITHIN_LIMIT
					textMatches('green\s') · source 1 · en · LIVE · negated · PREPARED
					path: filterBy › not › textMatches
					places: 3 in 1 group
					group 0 · analyzer text · 3 places
					  name, singleLabels.note, labels.note
					word 1 "green"
					  group 0: SEARCHED
					    variants: green STEM unchanged, surface green WORD
					    EXACT green d=0 6 KEPT · name, labels.note
					    FUZZY cap 100 not reached
					budget: POSTINGS · limit 3585060 · reserved 6 · WITHIN_LIMIT
					textMatches('green\s') · source 1 · en · ARCHIVED · negated · PREPARED
					path: filterBy › not › textMatches
					places: 2 in 1 group
					group 0 · analyzer text · 2 places
					  name, labels.note
					word 1 "green"
					  group 0: SEARCHED
					    variants: green STEM unchanged, surface green WORD
					    EXACT green d=0 2 KEPT · name, labels.note
					    FUZZY cap 100 not reached
					budget: POSTINGS · limit 3585064 · reserved 2 · WITHIN_LIMIT""",
					explanation(recorded(evita, session, query)).toString());
				assertEquals("no text searched", explanation(recorded(evita, session, search())).toString());
			});
		}

		/** The root printout includes the recorded metrics and executed plan with the text record. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Prints metrics, the executed formula plan and text matching")
		void shouldPrintMetricsPlanAndRecordWhenTelemetryIsPrinted(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(OWNER), search(textMatches("amber ")).getFilterBy(),
					require(queryTelemetry(plan())));
				final QueryTelemetry root = recorded(evita, session, query).getExtraResult(QueryTelemetry.class);
				final FormulaPlan plan = root.getPlan();
				assertNotNull(plan);
				final String profile = root.toString();
				assertTrue(profile.contains("\n   · metrics: ESTIMATED_CARDINALITY="), profile);
				assertTrue(profile.contains("\n   · plan:\n     #" + plan.id() + " " + plan.description() +
					" · estimated " + plan.estimatedCost()), profile);
				assertTrue(profile.contains("\n   · textMatching:\n     textMatches('amber ') · source 0 · en" +
					" · LIVE · PREPARED\n     path: filterBy › textMatches\n"), profile);
			});
		}
	}

	/** Checks that both records link to the same source-local text evidence. */
	@Nested
	@DisplayName("Ids shared with the ranking record")
	class SharedRankingIds {

		/** A dropped word and a composed place exercise ids that differ from scorer indexes. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Keeps the same ids with either record alone or both records")
		void shouldGiveSameIdsWhenRankingAndMatchingAreAskedAloneOrTogether(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterBy dropped = articleSearch(textMatches("když kdyz amber ", inAttribute("title")))
					.getFilterBy();
				final FilterBy composed = articleSearch(scope(LIVE, ARCHIVED), textMatches("amber canopy "))
					.getFilterBy();
				for (final FilterBy filter : List.of(dropped, composed)) {
					final EvitaResponse<EntityReference> matching = session.query(query(collection(ARTICLE), filter,
						orderBy(relevanceText()), require(queryTelemetry(textMatching()))), EntityReference.class);
					final EvitaResponse<EntityReference> ranking = session.query(query(collection(ARTICLE), filter,
						orderBy(relevanceText()), require(queryTelemetry(textRanking()))), EntityReference.class);
					final EvitaResponse<EntityReference> both = session.query(query(collection(ARTICLE), filter,
						orderBy(relevanceText()), require(queryTelemetry(textMatching(), textRanking()))),
						EntityReference.class);

					final TextMatchingExplanation matchingRecord = explanation(matching);
					final RankingExplanation rankingRecord = rankingOf(ranking);
					assertEquals(matchingRecord, explanation(both));
					assertEquals(rankingRecord, rankingOf(both));
					assertFalse(rankingRecord.entities().isEmpty());

					final List<PolicyPlace> policyPlaces = rankingRecord.orderings().getFirst().steps()
						.getFirst().policy().places();
					for (final PolicyPlace place : policyPlaces) {
						assertNotNull(place.place());
						assertTrue(matchingRecord.searches().stream()
							.filter(search -> search.source() == place.source())
							.anyMatch(search -> search.preparation().places().stream().anyMatch(candidate ->
								candidate.place() == place.place() && candidate.kind() == place.kind() &&
									java.util.Objects.equals(candidate.reference(), place.reference()) &&
									candidate.name().equals(place.name()) && java.util.Objects.equals(place.through(),
									search.preparation().groups().get(candidate.group()).through())
							)), place::toString);
					}
					for (final RankingEntity entity : rankingRecord.entities()) {
						final TextRank text = entity.text();
						assertNotNull(text);
						for (final WordMatch word : text.quality().words()) {
							assertTrue(matchingRecord.searches().stream()
								.filter(search -> search.source() == text.quality().sources().getFirst())
								.flatMap(search -> search.preparation().words().stream())
								.anyMatch(candidate -> candidate.word() == word.word() &&
									candidate.text().equals(word.text())), word::toString);
						}
						for (final SourceStrength source : text.strength().sources()) {
							assertStrengthIds(matchingRecord, source, policyPlaces);
						}
					}
					if (filter == dropped) {
						assertEquals(List.of(2), rankingRecord.entities().getFirst().text().quality().words()
							.stream().map(WordMatch::word).toList());
					} else {
						assertTrue(policyPlaces.stream()
							.anyMatch(place -> place.place() > 0 && place.name().equals("name") &&
								CATEGORY_REF.equals(place.through())));
					}
				}
			});
		}

		/** Separate scope preparations can split the same search differently and assign their own place ids. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Qualifies collapsed evidence by its winning scope's search")
		void shouldQualifyEvidenceWhenScopedCopiesUseDifferentAnalyzers(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint text = textMatches("USB-TYPEC ");
				final Query query = query(collection("ScopeItem"), filterBy(scope(LIVE, ARCHIVED),
					entityLocaleEquals(Locale.ENGLISH), or(inScope(LIVE, text), inScope(ARCHIVED, text))),
					orderBy(relevanceText()), require(queryTelemetry(textMatching(), textRanking())));
				final EvitaResponse<EntityReference> response = session.query(query, EntityReference.class);
				final TextMatchingExplanation matching = explanation(response);
				final RankingExplanation ranking = rankingOf(response);
				final RankingOrdering ordering = ranking.orderings().getFirst();
				assertEquals(List.of(0, 1), ordering.sources());
				final List<PolicyPlace> places = ordering.steps().getFirst().policy().places();
				assertAll(
					() -> assertEquals(List.of(0, 1), places.stream().map(PolicyPlace::source).toList()),
					() -> assertEquals(List.of(0, 0), places.stream().map(PolicyPlace::place).toList()),
					() -> assertEquals(List.of("title", "body"), places.stream().map(PolicyPlace::name).toList())
				);
				for (final RankingEntity entity : ranking.entities()) {
					final int source = entity.primaryKey() == -1 ? 0 : 1;
					final TextSearch search = matching.searches().stream().filter(it -> it.source() == source)
						.filter(it -> it.scope() == (source == 0 ? LIVE : ARCHIVED)).findFirst().orElseThrow();
					final TextRank rank = entity.text();
					final SourceStrength strength = rank.strength().sources().getFirst();
					assertEquals(List.of(source, 1 - source), rank.quality().sources());
					assertEquals(List.of(source, 1 - source), strength.sources());
					assertEquals(source == 0 ? List.of("USB-TYPEC") : List.of("USB", "TYPEC"),
						search.preparation().words().stream().map(QueryWord::text).toList());
					assertEquals(search.preparation().words().stream().map(QueryWord::word).toList(),
						rank.quality().words().stream().map(WordMatch::word).toList());
					assertEquals(search.preparation().words().stream().map(QueryWord::text).toList(),
						rank.quality().words().stream().map(WordMatch::text).toList());
					assertEquals(
						search.preparation().places().getFirst().place(), strength.places().getFirst().place()
					);
					assertStrengthIds(matching, strength, places);
				}
				assertEquals(
					List.of(-1, 2), ranking.entities().stream().map(RankingEntity::primaryKey).sorted().toList()
				);
			});
		}

		/** The archived predicate copy owns the score even when its slot also has a main-filter source. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Credits the predicate copy that supplies the archived result's score")
		void shouldCreditPredicateWhenItsCopyWinsTheCollapsedSlot(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint text = textMatches("USB-TYPEC ");
				final Query query = query(collection("ScopeItem"), filterBy(scope(LIVE, ARCHIVED),
					entityLocaleEquals(Locale.ENGLISH), or(inScope(LIVE, text),
						inScope(ARCHIVED, entityPrimaryKeyInSet(2)))),
					orderBy(segments(segment(entityHaving(inScope(ARCHIVED, text)), orderBy(relevanceText())))),
					require(queryTelemetry(textMatching(), textRanking())));
				final RankingExplanation ranking = rankingOf(session.query(query, EntityReference.class));
				assertEquals(List.of(0, 1), ranking.orderings().getFirst().sources());
				final TextRank archived = ranking.entities().stream().filter(entity -> entity.primaryKey() == 2)
					.findFirst().orElseThrow().text();
				final List<SourceStrength> strengths = archived.strength().sources();
				assertEquals(1, strengths.size());
				final SourceStrength strength = strengths.getFirst();
				assertAll(
					() -> assertEquals(List.of(1, 0), archived.quality().sources()),
					() -> assertEquals(List.of(1, 0), strength.sources()),
					() -> assertNull(archived.quality().wordsAsked()),
					() -> assertTrue(archived.quality().words().isEmpty()),
					() -> assertTrue(strength.places().isEmpty()),
					() -> assertTrue(strength.strength().signum() > 0)
				);
			});
		}

		/** A main-filter preparation dropped by the reduced plan cannot qualify a surviving predicate copy. */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Credits only surviving main-filter copies on a reduced index")
		void shouldKeepPredicatePlacesPrivateWhenOnlyItsSharedCopySurvives(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final FilterConstraint text = textMatches("quartz ");
				final Query query = query(collection("ReducedScopeItem"),
					filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), text,
						referenceHaving("rankLabel", entityPrimaryKeyInSet(1))),
					orderBy(segments(segment(entityHaving(text), orderBy(relevanceText())))),
					require(queryTelemetry(plan(), textMatching(), textRanking()), debug(PREFER_INDEX_SCAN)));
				final EvitaResponse<EntityReference> response = session.query(query, EntityReference.class);
				assertEquals(List.of(1), keys(response));
				final QueryTelemetry root = response.getExtraResult(QueryTelemetry.class);
				final List<String> selected = root.getSteps().stream()
					.filter(step -> step.getOperation() == QueryPhase.PLANNING)
					.flatMap(step -> step.getSteps().stream())
					.filter(step -> step.getOperation() == QueryPhase.PLANNING_FILTER)
					.flatMap(step -> Arrays.stream(step.getArguments())).toList();
				assertTrue(selected.stream().anyMatch(it ->
					it.startsWith("Selected index: Index type: REFERENCED_ENTITY composed of 1 indexes")),
					selected::toString);
				final RankingOrdering ordering = rankingOf(response).orderings().getFirst();
				assertEquals(List.of(0, 1), ordering.sources());
				assertEquals(List.of("title"), ordering.steps().getFirst().policy().places().stream()
					.map(PolicyPlace::name).toList());
			});
		}

		/** Reads the ranking record from the sole executed sort step. */
		@Nonnull
		private RankingExplanation rankingOf(@Nonnull EvitaResponse<?> response) {
			final QueryTelemetry root = response.getExtraResult(QueryTelemetry.class);
			return root.getSteps().stream().filter(step -> step.getOperation() == QueryPhase.EXECUTION)
				.flatMap(step -> step.getSteps().stream())
				.filter(step -> step.getOperation() == QueryPhase.EXECUTION_SORT_AND_SLICE)
				.map(QueryTelemetry::getRanking).findFirst().orElseThrow();
		}

		/** Resolves the place and each hit term against the matching record of the enclosing source. */
		private void assertStrengthIds(
			@Nonnull TextMatchingExplanation matching, @Nonnull SourceStrength source,
			@Nonnull List<PolicyPlace> policyPlaces
		) {
			final int id = source.sources().getFirst();
			for (final PlaceStrength place : source.places()) {
				assertNotNull(place.place());
				assertTrue(policyPlaces.stream()
					.anyMatch(policy -> policy.source() == id && policy.place().equals(place.place())),
					place::toString
				);
				for (final PlaceTerm term : place.terms()) {
					assertTrue(matching.searches().stream().filter(search -> search.source() == id)
						.flatMap(search -> search.preparation().words().stream())
						.filter(word -> word.word() == term.word())
						.flatMap(word -> word.groups().stream())
						.flatMap(group -> group.expansions().stream())
						.anyMatch(candidate -> candidate.term().equals(term.term()) &&
							candidate.places().contains(place.place())), term::toString);
				}
			}
		}
	}

	/** Exercises fulltext descriptions in executed and alternative formula plans. */
	@Nested
	@DisplayName("Fulltext formula plan card")
	class PlanCard {
		/**
		 * A plan-only request describes the prepared terms with their posting counts and field names.
		 *
		 * @param evita instance containing global and reference-row text indexes
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Describes retained terms in a plan-only request")
		void shouldDescribeRetainedTermsWhenOnlyPlanIsRequested(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(textMatches("amber ", inAttribute("name"), inReference(SINGLE_LABELS)));
				final Query query = query(shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan())));
				final EvitaResponse<?> response = session.query(query, EntityReference.class);
				final QueryTelemetry root = response.getExtraResult(QueryTelemetry.class);
				assertNotNull(root);
				assertNull(root.getTextMatching());
				assertEquals(
					List.of("FULLTEXT MATCH OF 1 TOKENS · token 1: amber EXACT name 3, " +
						"amber EXACT singleLabels.note 1"),
					findFulltextPlanNodes(root.getPlan()).stream().map(FormulaPlan::description).toList()
				);
				final Query row = search(referenceHaving(LABELS, textMatches("onyx ")));
				final Query rowQuery = query(row.getCollection(), row.getFilterBy(), require(queryTelemetry(plan())));
				final QueryTelemetry rowRoot = session.query(rowQuery, EntityReference.class)
					.getExtraResult(QueryTelemetry.class);
				assertNotNull(rowRoot);
				assertTrue(findFulltextPlanNodes(rowRoot.getPlan()).isEmpty());
			});
		}

		/**
		 * Separate paths for equal searches publish two source ids on the same prepared formula.
		 *
		 * @param evita instance containing the owner matched by both paths
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Links one shared fulltext node to both matching sources")
		void shouldLinkSharedPlanCardToEveryPublishedSource(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(or(
					and(entityPrimaryKeyInSet(1, 2), textMatches("onyx ", inAttribute("name"))),
					and(entityPrimaryKeyInSet(1, 3), textMatches("onyx ", inAttribute("name")))
				));
				final Query query = query(
					shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan(), textMatching()))
				);
				final EvitaResponse<?> response = session.query(query, EntityReference.class);
				final List<TextSearch> searches = explanation(response).searches();
				assertEquals(List.of(0, 1), searches.stream().map(TextSearch::source).toList());
				assertNotEquals(searches.getFirst().path(), searches.getLast().path());
				assertEquals(
					List.of("FULLTEXT MATCH OF 1 TOKENS · sources 0, 1 · token 1 = word 1: onyx EXACT name 1"),
					findFulltextPlanNodes(response.getExtraResult(QueryTelemetry.class).getPlan())
						.stream().map(FormulaPlan::description).toList()
				);
			});
		}

		/**
		 * Ranking capture needs preparation evidence too, so its plan links words without a text-matching record.
		 *
		 * @param evita instance containing the owner matched by the single-word search
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Links sources and words when only text ranking is requested")
		void shouldLinkSourcesAndWordsWhenOnlyTextRankingIsRequested(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(textMatches("onyx ", inAttribute("name")));
				final Query query = query(
					shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan(), textRanking()))
				);

				final QueryTelemetry root = session.query(query, EntityReference.class)
					.getExtraResult(QueryTelemetry.class);

				assertNotNull(root);
				assertNull(root.getTextMatching());
				assertEquals(
					List.of("FULLTEXT MATCH OF 1 TOKENS · sources 0 · token 1 = word 1: onyx EXACT name 1"),
					findFulltextPlanNodes(root.getPlan()).stream().map(FormulaPlan::description).toList()
				);
			});
		}

		/**
		 * Bindings published without preparation evidence still name their sources but cannot map tokens to words.
		 *
		 * @param evita instance containing the owner matched by the single-word search
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Omits word ids when the bindings carry no preparation evidence")
		void shouldOmitWordIdsWhenBindingsCarryNoEvidence(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(textMatches("onyx ", inAttribute("name")));
				final Query query = query(shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan())));

				final QueryTelemetry root = QueryPlanner.planQuery(context(
					evita, CATALOG, session, query, TextMatchesOccurrenceDemand.of(OCCURRENCE_FORMULAS)
				)).execute().getExtraResult(QueryTelemetry.class);

				assertNotNull(root);
				assertEquals(
					List.of("FULLTEXT MATCH OF 1 TOKENS · sources 0 · token 1: onyx EXACT name 1"),
					findFulltextPlanNodes(root.getPlan()).stream().map(FormulaPlan::description).toList()
				);
			});
		}

		/**
		 * Composed terms and associated data use the same field labels as the text-matching record.
		 *
		 * @param evita instance containing an article with notes and a searchable category
		 */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Names the composing reference and associated data")
		void shouldLabelComposedAndAssociatedDataPlacesInPlan(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = articleSearch(textMatches("canopy parchment "));
				final Query query = query(
					shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan(), textMatching()))
				);
				final EvitaResponse<?> response = session.query(query, EntityReference.class);
				assertEquals(List.of(1), keys(response));
				assertEquals(
					List.of("FULLTEXT MATCH OF 2 TOKENS · sources 0 · token 1 = word 1: canopi EXACT name " +
						"through category 1 · token 2 = word 2: parchment EXACT notes (associated data) 1"),
					findFulltextPlanNodes(response.getExtraResult(QueryTelemetry.class).getPlan())
						.stream().map(FormulaPlan::description).toList()
				);
			});
		}

		/**
		 * A dropped word shifts the word id, and all parts of a split word share a token.
		 *
		 * @param evita instance whose title analyzer drops the middle query word
		 */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Groups split terms and links them to the original word id")
		void shouldGroupSplitTermsAndLinkToOriginalWordInPlan(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = articleSearch(textMatches("amber když abc123 ", inAttribute("title")));
				final Query query = query(
					shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan(), textMatching()))
				);
				final EvitaResponse<?> response = session.query(query, EntityReference.class);
				assertEquals(List.of(1), keys(response));
				assertEquals(
					List.of("FULLTEXT MATCH OF 2 TOKENS · sources 0 · token 1 = word 1: amber EXACT title 1" +
						" · token 2 = word 3: abc123 EXACT title 1, abc EXACT title 1, 123 EXACT title 1"),
					findFulltextPlanNodes(response.getExtraResult(QueryTelemetry.class).getPlan())
						.stream().map(FormulaPlan::description).toList()
				);
			});
		}

		/**
		 * A fragment lists ten inexact terms even when the record requests zero expanded terms.
		 *
		 * @param evita instance containing the fragment's exact matches and twelve completions
		 */
		@Test
		@UseDataSet(PREPARATION_DATA)
		@DisplayName("Caps prefix completions and retains every exact expansion")
		void shouldLimitInexactTermsAndListEveryExactTermInPlan(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = articleSearch(textMatches("zircon"));
				final Query query = query(
					shape.getCollection(), shape.getFilterBy(),
					require(queryTelemetry(plan(), textMatching(expandedTerms(0))))
				);
				final EvitaResponse<?> response = session.query(query, EntityReference.class);
				final String description =
					findFulltextPlanNodes(response.getExtraResult(QueryTelemetry.class).getPlan())
						.getFirst().description();
				final int firstPrefix = description.indexOf("zircona PREFIX title 1");
				assertTrue(firstPrefix > 0, description);
				final String exact = description.substring(0, firstPrefix);
				assertTrue(exact.contains("zircon EXACT title 1"), description);
				assertTrue(exact.contains("zircon EXACT body 1"), description);
				assertTrue(exact.contains("zircon EXACT notes (associated data) 1"), description);
				assertEquals(
					"zircona PREFIX title 1, zirconb PREFIX title 1, zirconc PREFIX title 1, zircond PREFIX title 1, " +
						"zircone PREFIX title 1, zirconf PREFIX title 1, zircong PREFIX title 1, " +
						"zirconh PREFIX title 1, zirconi PREFIX title 1, zirconj PREFIX title 1, +2 more",
					description.substring(firstPrefix)
				);
			});
		}

		/**
		 * Pins the root's plan and text-matching blocks as printed together in the telemetry profile.
		 *
		 * @param evita instance containing the owner matched by the printed plan
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Prints the executed plan before the text-matching record")
		void shouldPrintExecutedFulltextPlanBeforeTextMatching(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(textMatches("onyx ", inAttribute("name")));
				final Query query = query(
					shape.getCollection(), shape.getFilterBy(),
					require(queryTelemetry(plan(), textMatching()), debug(PREFER_INDEX_SCAN))
				);
				final QueryTelemetry root = session.query(query, EntityReference.class)
					.getExtraResult(QueryTelemetry.class);
				final String profile = root.toString();
				final int planStart = profile.indexOf("   · plan:\n");
				final int childStart = profile.indexOf("\n     PLANNING:", planStart);
				assertTrue(planStart >= 0 && childStart > planStart, profile);
				// the AND and LOCALE costs come from cost models the fulltext card does not own, so only their
				// position in the line is pinned
				final String printed = profile.substring(planStart, childStart)
					.replaceAll("(#[01] [^\\n]*?· estimated )\\d+ · actual \\d+", "$1N · actual N");
				assertEquals("""
					\s\s\s· plan:
					\s\s\s\s\s#0 AND · estimated N · actual N · result 1
					\s\s\s\s\s  #1 LOCALE: 3 primary keys · estimated N · actual N · result 3
					\s\s\s\s\s  #2 FULLTEXT MATCH OF 1 TOKENS · sources 0 · token 1 = word 1: onyx EXACT name 1\s\
					· estimated 1 · actual 1 · result 1
					\s\s\s· textMatching:
					\s\s\s\s\stextMatches('onyx ') · source 0 · en · LIVE · PREPARED
					\s\s\s\s\spath: filterBy › textMatches
					\s\s\s\s\splaces: 1 place in 1 group
					\s\s\s\s\sgroup 0 · analyzer text · 1 place
					\s\s\s\s\s  name
					\s\s\s\s\sword 1 "onyx"
					\s\s\s\s\s  group 0: SEARCHED
					\s\s\s\s\s    variants: onyx STEM unchanged, surface onyx WORD
					\s\s\s\s\s    EXACT onyx d=0 1 KEPT · name
					\s\s\s\s\s    FUZZY cap 100 not reached
					\s\s\s\s\sbudget: POSTINGS · limit 3585060 · reserved 1 · WITHIN_LIMIT""", printed);
			});
		}

		/**
		 * Compares the optional plan against the executed formula tree of a query that omitted the plan part.
		 *
		 * @param evita instance containing the single-record posting shared by both queries
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Preserves keys, count and formula structure when collecting the plan")
		void shouldPreserveResultsAndStructureWhenCollectingFulltextPlan(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(textMatches("onyx ", inAttribute("name")));
				final Query without = query(
					shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(textMatching()))
				);
				final Query with = query(
					shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan(), textMatching()))
				);
				final QueryPlan baselinePlan = QueryPlanner.planQuery(context(evita, CATALOG, session, without, null));
				final EvitaResponse<?> baseline = baselinePlan.execute();
				final EvitaResponse<?> response = session.query(with, EntityReference.class);
				assertEquals(keys(baseline), keys(response));
				assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount());
				assertEquals(explanation(baseline), explanation(response));
				assertNull(baseline.getExtraResult(QueryTelemetry.class).getPlan());
				final Formula baselineFilter = field(baselinePlan, "filter");
				assertNotNull(baselineFilter);
				assertSameFormulaPlan(FormulaPlanVisitor.toPlan(baselineFilter),
					response.getExtraResult(QueryTelemetry.class).getPlan(), with);
			});
		}

		/**
		 * Candidate index plans render their terms before any execution bindings are published.
		 *
		 * @param evita instance containing the global and reduced indexes for the candidate plans
		 */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Omits sources from alternative index cards")
		void shouldOmitSourcesFromAlternativeFulltextPlanCards(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query shape = search(
					textMatches("amber ", inAttribute("name")), referenceHaving(LINKED, entityPrimaryKeyInSet(1)),
					entityPrimaryKeyBetween(1, 2)
				);
				final Query query = query(shape.getCollection(), shape.getFilterBy(),
					require(queryTelemetry(plan(), textMatching()), debug(VERIFY_ALTERNATIVE_INDEX_RESULTS)));
				final QueryTelemetry root = session.query(query, EntityReference.class)
					.getExtraResult(QueryTelemetry.class);
				final List<QueryTelemetry> alternatives = root.getSteps().stream()
					.filter(step -> step.getOperation() == QueryPhase.PLANNING)
					.flatMap(step -> step.getSteps().stream())
					.filter(step -> step.getOperation() == QueryPhase.PLANNING_FILTER)
					.flatMap(step -> step.getSteps().stream())
					.filter(step -> step.getOperation() == QueryPhase.PLANNING_FILTER_ALTERNATIVE)
					.toList();
				assertTrue(alternatives.size() >= 2, root::toString);
				for (final QueryTelemetry alternative : alternatives) {
					final List<FormulaPlan> fulltextNodes = findFulltextPlanNodes(alternative.getPlan());
					assertFalse(fulltextNodes.isEmpty(), alternative::toString);
					for (final FormulaPlan node : fulltextNodes) {
						assertTrue(node.description().contains("· token 1: amber EXACT name "), node::description);
						assertFalse(node.description().contains("sources"), node::description);
						assertNull(node.resultCount());
					}
				}
				final List<FormulaPlan> executedNodes = findFulltextPlanNodes(root.getPlan());
				assertFalse(executedNodes.isEmpty(), root::toString);
				assertTrue(executedNodes.getFirst().description().contains("· sources 0 ·"),
					executedNodes.getFirst()::description);
			});
		}
	}

	/**
	 * Finds every fully described fulltext node in a rendered formula tree.
	 *
	 * @param plan root of the plan under test, which must be present
	 * @return the fulltext nodes in traversal order
	 */
	@Nonnull
	private static List<FormulaPlan> findFulltextPlanNodes(@Nullable FormulaPlan plan) {
		assertNotNull(plan);
		final List<FormulaPlan> nodes = new ArrayList<>();
		collectFulltextPlanNodes(plan, nodes);
		return nodes;
	}

	/**
	 * Collects fulltext descriptions in traversal order, leaving shared back-references out of the list.
	 *
	 * @param plan current node from the plan under test
	 * @param nodes fulltext nodes encountered so far
	 */
	private static void collectFulltextPlanNodes(@Nonnull FormulaPlan plan, @Nonnull List<FormulaPlan> nodes) {
		final String description = plan.description();
		if (description != null && description.startsWith("FULLTEXT MATCH OF ")) {
			nodes.add(plan);
		}
		for (final FormulaPlan child : plan.children()) {
			collectFulltextPlanNodes(child, nodes);
		}
	}

	/** Projects the fields covered by the original publication assertions. */
	@Nonnull
	private static List<TextSearch> frameSearches(@Nonnull TextMatchingExplanation explanation) {
		return explanation.searches().stream().map(search -> new TextSearch(
			search.source(), search.path(), search.text(), search.locale(), search.scope(), search.negated(),
			search.outcome(), null, null
		)).toList();
	}

	/** Plans an English search against the preparation fixture with the requested owner scopes. */
	@Nonnull
	private static Query articleSearch(@Nonnull FilterConstraint... filters) {
		return preparationSearch(ARTICLE, Locale.ENGLISH, filters);
	}

	/** Builds a telemetry request for fulltext in the specified collection and locale. */
	@Nonnull
	private static Query preparationSearch(
		@Nonnull String entityType, @Nonnull Locale locale, @Nonnull FilterConstraint... filters
	) {
		final List<FilterConstraint> children = new ArrayList<>(filters.length + 1);
		children.add(entityLocaleEquals(locale));
		children.addAll(List.of(filters));
		return query(collection(entityType), filterBy(children.toArray(FilterConstraint[]::new)),
			require(queryTelemetry()));
	}

	/** Builds a search on the shared owner collection with an English query locale and telemetry. */
	@Nonnull
	private static Query search(@Nonnull FilterConstraint... filters) {
		final List<FilterConstraint> children = new ArrayList<>(filters.length + 1);
		children.add(entityLocaleEquals(Locale.ENGLISH));
		children.addAll(List.of(filters));
		return query(collection(OWNER), filterBy(children.toArray(FilterConstraint[]::new)), require(queryTelemetry()));
	}

	/** Plans and executes against a real root context with explicit text matching demand. */
	@Nonnull
	private static EvitaResponse<?> recorded(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query
	) {
		return QueryPlanner.planQuery(context(evita, CATALOG, session, query, ACTIVE)).execute();
	}

	/** Reads the record returned on the response telemetry root. */
	@Nonnull
	private static TextMatchingExplanation explanation(@Nonnull EvitaResponse<?> response) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		final TextMatchingExplanation record = telemetry.getTextMatching();
		assertNotNull(record);
		return record;
	}

	/** Reads the primary keys in response order. */
	@Nonnull
	private static List<Integer> keys(@Nonnull EvitaResponse<?> response) {
		return response.getRecordData().stream().map(EntityReference.class::cast)
			.map(EntityReference::getPrimaryKey).toList();
	}

	/** Compares executed responses and formula plans with evidence as the only difference. */
	private static void assertPreparationParity(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query,
		@Nullable TextMatchesOccurrenceDemand baselineDemand, @Nonnull TextMatchesOccurrenceDemand recordedDemand
	) {
		final EvitaResponse<?> baseline = QueryPlanner.planQuery(context(
			evita, CATALOG, session, query, baselineDemand
		)).execute();
		final EvitaResponse<?> response = QueryPlanner.planQuery(context(
			evita, CATALOG, session, query, recordedDemand
		)).execute();
		assertEquals(keys(baseline), keys(response), query::toString);
		assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount(), query::toString);
		assertSameFormulaPlan(baseline.getExtraResult(QueryTelemetry.class).getPlan(),
			response.getExtraResult(QueryTelemetry.class).getPlan(), query);
		assertFalse(explanation(response).searches().isEmpty(), query::toString);
	}

	/** Compares keys, counts and the executed plan around successful lifts with fresh impact view identities. */
	@Nonnull
	private static EvitaResponse<?> assertComposedPreparationParity(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query shape
	) {
		final Query ordinary = query(shape.getCollection(), shape.getFilterBy(), require(queryTelemetry(plan())));
		final Query requested = query(shape.getCollection(), shape.getFilterBy(),
			require(queryTelemetry(plan(), textMatching())));
		final EvitaResponse<?> baseline = QueryPlanner.planQuery(context(evita, CATALOG, session, ordinary, null))
			.execute();
		final EvitaResponse<?> response = recorded(evita, session, requested);
		assertEquals(keys(baseline), keys(response), shape::toString);
		assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount(), shape::toString);
		final String annotations = "hash=-?[0-9]+, | · sources [0-9]+(?:, [0-9]+)*| = word [0-9]+";
		assertEquals(
			baseline.getExtraResult(QueryTelemetry.class).getPlan().toString().replaceAll(annotations, ""),
			response.getExtraResult(QueryTelemetry.class).getPlan().toString().replaceAll(annotations, ""),
			shape::toString
		);
		return response;
	}

	/**
	 * Compares formula structure, term descriptions and observed result counts across requests for different telemetry.
	 * The fulltext source and word links depend on which outputs the request collects.
	 *
	 * @param expected node from the baseline plan, which must be present
	 * @param actual corresponding node from the plan under test, which must be present
	 * @param query query being executed, for identifying a mismatch
	 * @return whether the subtree contains an instance-local fulltext key or a reference to another plan node
	 */
	private static boolean assertSameFormulaPlan(
		@Nullable FormulaPlan expected, @Nullable FormulaPlan actual, @Nonnull Query query
	) {
		assertNotNull(expected);
		assertNotNull(actual);
		final String description = expected.description();
		final boolean fulltext = description != null && description.startsWith("FULLTEXT MATCH OF ");
		if (fulltext) {
			assertNotNull(actual.description());
			assertEquals(
				description.replaceAll(" · sources [0-9]+(?:, [0-9]+)*| = word [0-9]+", ""),
				actual.description().replaceAll(" · sources [0-9]+(?:, [0-9]+)*| = word [0-9]+", "")
			);
		} else {
			assertEquals(description, actual.description());
		}
		assertEquals(expected.id(), actual.id());
		assertEquals(expected.refTo(), actual.refTo());
		assertEquals(expected.resultCount(), actual.resultCount());
		assertEquals(expected.children().size(), actual.children().size());
		boolean instanceLocal = fulltext || expected.isReference();
		for (int i = 0; i < expected.children().size(); i++) {
			instanceLocal |= assertSameFormulaPlan(expected.children().get(i), actual.children().get(i), query);
		}
		if (!instanceLocal) {
			assertEquals(expected.hash(), actual.hash(), () -> query + " | " + description);
		}
		return instanceLocal;
	}
}
