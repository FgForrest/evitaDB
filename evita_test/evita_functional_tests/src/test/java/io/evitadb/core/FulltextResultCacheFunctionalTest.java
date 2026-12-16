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

package io.evitadb.core;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.CacheOptions;
import io.evitadb.api.configuration.FulltextOptions;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.cache.FormulaCacheSupervisor.Statistics;
import io.evitadb.core.metric.event.query.TextMatchClassifiedEvent;
import io.evitadb.test.EvitaTestSupport;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.DebugMode.PREFER_INDEX_SCAN;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.DebugMode.VERIFY_POSSIBLE_CACHING_TREES;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState.ON_PAGE;
import static io.evitadb.test.TestTags.CACHE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the public fulltext query results and telemetry across result-cache hits and committed writes. */
@DisplayName("Fulltext result and telemetry across result-cache hits and a committed write")
@Tag(ENGINE)
@Tag(CACHE)
@Tag(FULLTEXT)
@Isolated
class FulltextResultCacheFunctionalTest implements EvitaTestSupport {
	private static final String CATALOG = "fulltextResultCache";
	private static final String TYPE = "Product";
	private static final Locale LANGUAGE = Locale.ENGLISH;

	/** Exercises a cold read, cache hit and changed result for each text route and verification setting. */
	@ParameterizedTest(name = "reference row: {0}, verify plans: {1}")
	@CsvSource({"false,false", "true,false", "false,true", "true,true"})
	@DisplayName("Keeps order, scores and records on a warm read and follows a write")
	void shouldKeepFulltextOutputsWithTheCacheEnabled(
		boolean reference, boolean verify, @TempDir @Nonnull Path recordingDirectory
	) throws IOException {
		final TestPaths paths = createTestPaths("FulltextResultCacheFunctional");
		final Path recordingFile = recordingDirectory.resolve("classifications.jfr");
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths)
			.cache(CacheOptions.builder().enabled(true).cacheSizeInBytes(100_000_000L)
				.minimalComplexityThreshold(0).verifyOneHitIn(0)
				.dropEntriesAfterSecondsOfInactivity(0).build())
			.fulltext(FulltextOptions.builder().textMatchMetric(true).build()).build())) {
			evita.defineCatalog(CATALOG);
			evita.updateCatalog(CATALOG, session -> {
				session.defineEntitySchema(TYPE).withoutGeneratedPrimaryKey().withLocale(LANGUAGE)
					.withAttribute("name", String.class, attr -> attr.localized().searchable())
					.withAttribute("size", Integer.class, attr -> attr.filterable())
					.withReferenceTo("labels", "Label", Cardinality.ZERO_OR_MORE,
						ref -> ref.indexedForFiltering()
							.withAttribute("label", String.class, attr -> attr.localized().searchable())
							.withAttribute("eligible", Boolean.class, attr -> attr.filterable()))
					.updateVia(session);
				write(session, 1, "amber");
				write(session, 2, "amber green");
				write(session, 4, "copper");
				session.goLiveAndClose();
			});
			assertTrue(evita.isQueryCacheEnabled());
			final FilterConstraint text = reference
				? referenceHaving("labels", attributeEquals("eligible", true),
					textMatches("amber ", inAttribute("label")))
				: textMatches("amber ", inAttribute("name"));
			final Query diagnostic = query(collection(TYPE),
				filterBy(entityLocaleEquals(LANGUAGE), entityPrimaryKeyBetween(1, 25),
					attributeBetween("size", 10, 50), text),
				orderBy(relevanceText()),
				require(queryTelemetry(textMatching(), textRanking(), explainMissingPrimaryKeys(3, 99)),
					verify ? debug(PREFER_INDEX_SCAN, VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)
						: debug(PREFER_INDEX_SCAN)));
			final Query ordinary = query(collection(TYPE), diagnostic.getFilterBy(), diagnostic.getOrderBy(),
				require(debug(PREFER_INDEX_SCAN)));

			final Snapshot first;
			final Snapshot second;
			final Snapshot changed;
			final Statistics before = evita.getFormulaCacheStatistics();
			final Statistics afterFirst;
			final Statistics afterSecond;
			try (final Recording recording = new Recording()) {
				recording.enable(TextMatchClassifiedEvent.class);
				recording.start();
				first = execute(evita, diagnostic);
				afterFirst = evita.getFormulaCacheStatistics();
				second = execute(evita, diagnostic);
				afterSecond = evita.getFormulaCacheStatistics();
				evita.updateCatalog(CATALOG, session -> {
					write(session, 3, "amber amber");
				});
				changed = execute(evita, diagnostic);
				recording.stop();
				recording.dump(recordingFile);
			}
			// The metric classifies own-text overlap only. A nonempty reference-only match is "unknown".
			final String classification = reference ? "unknown" : "matched";
			final List<RecordedEvent> events = RecordingFile.readAllEvents(recordingFile).stream()
				.filter(event -> event.getEventType().getName().equals("io.evitadb.query.TextMatchClassified"))
				.filter(event -> CATALOG.equals(event.getString("catalogName"))).toList();
			final Map<Integer, BigDecimal> scores = changed.ranking().entities().stream().collect(Collectors.toMap(
				RankingExplanation.RankingEntity::primaryKey, entity -> entity.text().strength().total()
			));
			assertAll(
				() -> assertEquals(List.of(1, 2), first.ids(), "page order before the write"),
				() -> assertEquals(first.ids(), second.ids()),
				() -> assertEquals(first.ranking().entities(), second.ranking().entities(), "scores and ranking"),
				() -> assertEquals(first.ranking(), second.ranking()),
				() -> assertEquals(first.matching(), second.matching()),
				() -> assertEquals(first.explained(), second.explained()),
				() -> assertEquals(List.of(3, 1, 2), changed.ids(), "page order after the write"),
				() -> assertTrue(scores.get(3).compareTo(scores.get(1)) > 0, "key 3 scores above key 1"),
				() -> assertTrue(scores.get(3).compareTo(scores.get(2)) > 0, "key 3 scores above key 2"),
				() -> assertEquals(ON_PAGE, changed.explained().entities().getFirst().state()),
				() -> assertNotEquals(ON_PAGE, first.explained().entities().getFirst().state()),
				() -> assertNotEquals(first.matching(), changed.matching()),
				() -> assertNotEquals(first.ranking(), changed.ranking()),
				() -> assertEquals(changed.ids(), evita.queryCatalog(CATALOG, session -> {
					return ids(session.query(ordinary, EntityReference.class));
				})),
				() -> assertEquals(List.of(classification, classification, classification),
					events.stream().map(event -> event.getString("textMatch")).toList()),
				() -> assertTrue(afterFirst.admissions() > before.admissions(), "eligible sibling cached"),
				() -> assertTrue(afterSecond.hits() > afterFirst.hits(), "repeat exercised a real cache hit"),
				() -> assertTrue(afterSecond.verifiedHits() == 0, "hit served without recomputation"),
				() -> assertEquals(0, evita.getFormulaCacheStatistics().mismatches())
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Writes one entity and its eligible reference row, plus an ineligible matching row for entity 4. */
	private static void write(@Nonnull EvitaSessionContract session, int id, @Nonnull String label) {
		final EntityBuilder entity = session.createNewEntity(TYPE, id)
			.setAttribute("name", LANGUAGE, label)
			.setAttribute("size", id * 10)
			.setReference("labels", id,
				ref -> ref.setAttribute("label", LANGUAGE, label).setAttribute("eligible", true));
		if (id == 4) {
			entity.setReference("labels", 104,
				ref -> ref.setAttribute("label", LANGUAGE, "amber").setAttribute("eligible", false));
		}
		session.upsertEntity(entity);
	}

	/** Reads the query through a public session and captures its page and all three telemetry outputs. */
	@Nonnull
	private static Snapshot execute(@Nonnull Evita evita, @Nonnull Query query) {
		final EvitaResponse<EntityReference> response = evita.queryCatalog(CATALOG,
			session -> {
				return session.query(query, EntityReference.class);
			});
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		final List<TextMatchingExplanation> matching = new ArrayList<>();
		final List<RankingExplanation> ranking = new ArrayList<>();
		collect(telemetry, matching, ranking);
		assertEquals(1, matching.size());
		assertFalse(matching.getFirst().searches().isEmpty(), "text occurrence demand");
		assertEquals(1, ranking.size());
		final List<Integer> ids = ids(response);
		assertEquals(ids, ranking.getFirst().entities().stream().map(RankingExplanation.RankingEntity::primaryKey)
			.toList());
		assertTrue(ranking.getFirst().entities().stream().allMatch(it -> it.text() != null),
			"all results received a relevance score");
		assertNotNull(telemetry.getExplainedEntities());
		assertEquals(2, telemetry.getExplainedEntities().entities().size());
		return new Snapshot(ids, matching.getFirst(), ranking.getFirst(), telemetry.getExplainedEntities());
	}

	/** Extracts the ordered primary keys from a result page. */
	@Nonnull
	private static List<Integer> ids(@Nonnull EvitaResponse<EntityReference> response) {
		return response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList();
	}

	/** Finds text matching and ranking records anywhere in the query telemetry tree. */
	private static void collect(
		@Nonnull QueryTelemetry step,
		@Nonnull List<TextMatchingExplanation> matching,
		@Nonnull List<RankingExplanation> ranking
	) {
		if (step.getTextMatching() != null) {
			matching.add(step.getTextMatching());
		}
		if (step.getRanking() != null) {
			ranking.add(step.getRanking());
		}
		for (final QueryTelemetry child : step.getSteps()) {
			collect(child, matching, ranking);
		}
	}

	/**
	 * Captures the result page and its telemetry.
	 *
	 * @param ids primary keys in the result order
	 * @param matching executed text matching evidence
	 * @param ranking relevance scores and ordering evidence
	 * @param explained states of the requested primary keys
	 */
	private record Snapshot(
		@Nonnull List<Integer> ids,
		@Nonnull TextMatchingExplanation matching,
		@Nonnull RankingExplanation ranking,
		@Nonnull EntityExplanation explained
	) {
	}
}
