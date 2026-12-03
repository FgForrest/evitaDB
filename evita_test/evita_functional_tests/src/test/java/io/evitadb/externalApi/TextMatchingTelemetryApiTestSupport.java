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


package io.evitadb.externalApi;

import io.evitadb.api.query.Query;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Locale;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents.REFERENCED_ENTITY;
import static io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;

/** Shared catalog and queries for comparing text-matching telemetry across API transports. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class TextMatchingTelemetryApiTestSupport {
	/** Catalog containing the searchable owner and target collections. */
	public static final String CATALOG = "textMatchingTelemetry";
	/** Owner collection with both own text and a composed reference. */
	private static final String ARTICLE = "article";
	/** Target collection supplying composed text. */
	private static final String CATEGORY = "category";
	/** Composing reference on the owner collection. */
	private static final String CATEGORY_REFERENCE = "categories";
	/** Analyzer that adds synonyms before stemming them. */
	private static final String SYNONYMS_FIRST = "synonymsFirst";
	/** Common search with a synonym, a misspelling and an unfinished last word. */
	private static final FilterBy SEARCH_FILTER =
		filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("jackets cosst wome"));

	/** Requests the full record of the common search. */
	public static final Query RICH = query(collection(ARTICLE), SEARCH_FILTER, require(queryTelemetry(textMatching())));
	/** Limits the record of the common search to exact rows and omission counts. */
	public static final Query EXACT_ONLY = query(
		collection(ARTICLE), SEARCH_FILTER, require(queryTelemetry(textMatching(expandedTerms(0))))
	);
	/** Requests telemetry for the common search with no text-matching child requirement. */
	public static final Query NOT_ASKED = query(collection(ARTICLE), SEARCH_FILTER, require(queryTelemetry()));
	/** Requests the record for a filter that has no text search. */
	public static final Query NO_TEXT = query(
		collection(ARTICLE), filterBy(entityLocaleEquals(Locale.ENGLISH)), require(queryTelemetry(textMatching()))
	);
	/** Searches in a locale that the owner schema does not declare. */
	public static final Query EMPTY = query(
		collection(ARTICLE), filterBy(entityLocaleEquals(Locale.GERMAN), textMatches("amber ")),
		require(queryTelemetry(textMatching()))
	);

	/**
	 * Indexes the synonym stems, a fuzzy neighbor and a completion in both own and composed text sources.
	 *
	 * @param evita embedded engine serving the catalog to the APIs
	 */
	public static void createTextMatchingTelemetryCatalog(@Nonnull Evita evita) {
		evita.defineCatalog(CATALOG);
		evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextResource("coatSynonyms", synonymList(synonymGroup("jackets", "coats")))
				.withFulltextAnalyzer(SYNONYMS_FIRST, analyzer ->
					analyzer.words(lowercase(), synonyms(resource("coatSynonyms")), englishStemming()))
				.updateVia(session);
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class,
					attribute -> attribute.localized().searchable().analyzer(SYNONYMS_FIRST))
				.updateVia(session);
			session.defineEntitySchema(ARTICLE).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class,
					attribute -> attribute.localized().searchable().analyzer(SYNONYMS_FIRST))
				.withAttribute("subtitle", String.class,
					attribute -> attribute.localized().searchable().analyzer(SYNONYMS_FIRST))
				.withReferenceToEntity(CATEGORY_REFERENCE, CATEGORY, Cardinality.ZERO_OR_MORE,
					reference -> reference.indexedForFiltering().indexedWithComponents(REFERENCED_ENTITY)
						.searchableThrough(COMPOSITION))
				.updateVia(session);
			final List<String> indexedText = List.of("jacket women", "coat women", "cost women");
			for (int i = 0; i < indexedText.size(); i++) {
				final int primaryKey = i + 1;
				final String title = indexedText.get(i);
				session.upsertEntity(session.createNewEntity(CATEGORY, primaryKey)
					.setAttribute("name", Locale.ENGLISH, title));
				session.upsertEntity(session.createNewEntity(ARTICLE, primaryKey)
					.setAttribute("title", Locale.ENGLISH, title)
					.setAttribute("subtitle", Locale.ENGLISH, title)
					.setReference(CATEGORY_REFERENCE, primaryKey));
			}
			session.goLiveAndClose();
		});
	}
}
