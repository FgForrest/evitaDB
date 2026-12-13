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

import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import java.util.Locale;

import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.MAX_TARGETS_PER_REFERENCE;
import static io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.dataType.Scope.ARCHIVED;

/** Shared catalog for comparing named-key diagnostics across API transports. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class EntityTelemetryApiTestSupport {
	/** Collection queried for named keys. */
	public static final String ENTITY = "explainedPage";
	/** Reference contributing composed text. */
	public static final String CATEGORY_REFERENCE = "category";
	private static final String CATEGORY = "diagnosticCategory";

	/**
	 * Creates a catalog with segmented relevance results, locale and scope differences, and evidence for missing words.
	 *
	 * @param evita embedded engine serving the catalog to the APIs
	 * @param catalog name of the catalog for this data set
	 */
	public static void createEntityCatalog(@Nonnull Evita evita, @Nonnull String catalog) {
		evita.defineCatalog(catalog);
		evita.updateCatalog(catalog, session -> {
			final Locale en = Locale.ENGLISH;
			session.getCatalogSchema().openForWrite()
				.withFulltextResource("completionStops", wordList("pásto"))
				.withFulltextAnalyzer("completionStop",
					analyzer -> analyzer.words(lowercase(), stopWords(resource("completionStops")), asciiFolding()))
				.withFulltextAnalyzer("diagnosticPlain", analyzer -> analyzer.words(lowercase(), asciiFolding()))
				.withFulltextAnalyzer("diagnosticLegacy", analyzer -> analyzer.words(lowercase(), asciiFolding()))
				.updateVia(session);
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey().withLocale(en)
				.withAttribute("name", String.class, attr -> attr.localized().searchable().analyzer("diagnosticPlain"))
				.updateVia(session);
			session.defineEntitySchema(ENTITY).withoutGeneratedPrimaryKey().withLocale(en, Locale.GERMAN)
				.withAttribute("title", String.class, attr -> attr.localized().searchable().analyzer("diagnosticPlain"))
				.withAttribute("legacy", String.class,
					attr -> attr.localized().nullable().searchable().analyzer("diagnosticLegacy"))
				.withAttribute("cutText", String.class,
					attr -> attr.localized().nullable().searchable().analyzer("completionStop"))
				.withReferenceToEntity(CATEGORY_REFERENCE, CATEGORY, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().searchableThrough(COMPOSITION))
				.updateVia(session);

			for (int key = 1; key <= 3; key++) {
				session.upsertEntity(session.createNewEntity(ENTITY, key)
					.setAttribute("title", en, "quartz ".repeat(4 - key) + "plain ".repeat(key - 1)));
			}
			final EntityBuilder fanOut = session.createNewEntity(ENTITY, 4)
				.setAttribute("title", en, "amber").setAttribute("legacy", en, "antique")
				.setAttribute("cutText", en, "pasta");
			final StringBuilder longText = new StringBuilder(160);
			for (char suffix = 'a'; suffix <= 'w'; suffix++) {
				longText.append("canopy").append(suffix).append(' ');
			}
			for (int key = 1; key <= MAX_TARGETS_PER_REFERENCE + 2; key++) {
				session.upsertEntity(session.createNewEntity(CATEGORY, key)
					.setAttribute("name", en, key == 1 ? longText.toString() : "canopy"));
				fanOut.setReference(CATEGORY_REFERENCE, key);
			}
			session.upsertEntity(fanOut);
			session.upsertEntity(session.createNewEntity(ENTITY, 5).setAttribute("title", Locale.GERMAN, "bernstein"));
			session.upsertEntity(session.createNewEntity(ENTITY, 6)
				.setScope(ARCHIVED).setAttribute("title", en, "quartz"));
			final int completionTarget = MAX_TARGETS_PER_REFERENCE + 3;
			session.upsertEntity(session.createNewEntity(CATEGORY, completionTarget)
				.setAttribute("name", en, "pastoral"));
			session.upsertEntity(session.createNewEntity(ENTITY, 7).setAttribute("title", en, "amber zircon")
				.setReference(CATEGORY_REFERENCE, completionTarget));
		});
		evita.updateCatalog(catalog, session -> {
			// Existing terms in the legacy field belong to the previous analyzer generation.
			session.getCatalogSchema().openForWrite()
				.withFulltextAnalyzer("diagnosticLegacy",
					analyzer -> analyzer.words(lowercase(), asciiFolding(), englishPossessive()))
				.updateVia(session);
			session.goLiveAndClose();
		});
	}
}
