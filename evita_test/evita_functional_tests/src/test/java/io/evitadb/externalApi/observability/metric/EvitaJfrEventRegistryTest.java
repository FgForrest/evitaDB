/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.externalApi.observability.metric;

import io.evitadb.api.configuration.FulltextOptions;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.core.Evita;
import io.evitadb.core.metric.event.query.FinishedEvent;
import io.evitadb.core.metric.event.query.TextMatchClassifiedEvent;
import io.evitadb.core.metric.event.transaction.TransactionConflictEvent;
import io.evitadb.externalApi.observability.configuration.ObservabilityOptions;
import io.evitadb.test.EvitaTestSupport;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import io.prometheus.metrics.model.snapshots.CounterSnapshot;
import io.prometheus.metrics.model.snapshots.DataPointSnapshot;
import io.prometheus.metrics.model.snapshots.Labels;
import io.prometheus.metrics.model.snapshots.MetricSnapshot;
import jdk.jfr.FlightRecorder;
import jdk.jfr.FlightRecorderListener;
import jdk.jfr.Recording;
import jdk.jfr.RecordingState;
import jdk.jfr.consumer.RecordingStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import javax.annotation.Nonnull;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.OBSERVABILITY;
import static io.evitadb.test.TestTags.OBSERVABILITY_API;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link EvitaJfrEventRegistry} knows about the transaction conflict metric event so
 * that it can be resolved and recorded through the JFR pipeline. The registry is the single source
 * of truth used by the recording path to translate a fully-qualified event class name back into the
 * concrete {@link io.evitadb.core.metric.event.CustomMetricsExecutionEvent} implementation; a
 * newly introduced event that is not present here is silently invisible to JFR recording.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@DisplayName("EvitaJfrEventRegistry event registration")
@Tag(OBSERVABILITY_API)
@Tag(OBSERVABILITY)
@Tag(FULLTEXT)
@Isolated
class EvitaJfrEventRegistryTest implements EvitaTestSupport {
	/** Collection name unique to the exporter test's series. */
	private static final String METRIC_ITEM = "MetricItem";
	/** Exported name of the text-match classification counter. */
	private static final String CLASSIFIED_SERIES = "io_evitadb_query_text_match_classified";
	/** Common prefix of the exported finished-query series. */
	private static final String FINISHED_SERIES_PREFIX = "io_evitadb_query_finished";

	@Test
	@DisplayName("Registry resolves the transaction conflict event by its fully-qualified name for JFR recording")
	void shouldRegisterTransactionConflictEventForJfrRecording() {
		// the recording path looks the event up by its fully-qualified class name
		assertSame(
			TransactionConflictEvent.class,
			EvitaJfrEventRegistry.getEventClass(
				"io.evitadb.core.metric.event.transaction.TransactionConflictEvent"
			),
			"TransactionConflictEvent must be resolvable by its fully-qualified name so JFR recording " +
				"can reconstruct it"
		);

		// it must also be part of the flat set of all known custom metric events
		assertTrue(
			EvitaJfrEventRegistry.getEventClasses().contains(TransactionConflictEvent.class),
			"TransactionConflictEvent must be present among all registered custom metric event classes"
		);
	}

	/** The metric exporter's own recording is enough to activate planning and publish a classified query. */
	@Test
	@DisplayName("Registers the classification counter and preserves the finished metric labels")
	void shouldExportClassifiedQueriesFromTheMetricSubscriptionAlone() throws InterruptedException {
		assertSame(
			TextMatchClassifiedEvent.class,
			EvitaJfrEventRegistry.getEventClass(TextMatchClassifiedEvent.class.getName())
		);
		final TestPaths paths = createTestPaths("text-match-export");
		final String catalog = "textMatchExport";
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths)
			.fulltext(FulltextOptions.builder().textMatchMetric(true).build()).build())) {
			evita.defineCatalog(catalog);
			evita.updateCatalog(catalog, session -> {
				session.defineEntitySchema(METRIC_ITEM).withLocale(Locale.ENGLISH).withoutGeneratedPrimaryKey()
					.withAttribute("name", String.class, attr -> attr.localized().searchable()).updateVia(session);
				session.upsertEntity(session.createNewEntity(METRIC_ITEM, 1)
					.setAttribute("name", Locale.ENGLISH, "amber"));
			});
			assertFalse(TextMatchClassifiedEvent.isRecordingEnabled());
			final CountDownLatch streamStarted = new CountDownLatch(1);
			final FlightRecorderListener listener = new FlightRecorderListener() {
				/** Releases the test when the metric exporter's recording starts. */
				@Override
				public void recordingStateChanged(@Nonnull Recording recording) {
					if (recording.getState() == RecordingState.RUNNING) {
						streamStarted.countDown();
					}
				}
			};
			FlightRecorder.addListener(listener);
			try {
				new MetricHandler(new ObservabilityOptions(
					null, "localhost:5555", null, null, null, null, null,
					List.of(TextMatchClassifiedEvent.class.getName(), FinishedEvent.class.getName()),
					null, null, null, null
				)).registerHandlers(evita);
				assertTrue(streamStarted.await(30, SECONDS));
			} finally {
				FlightRecorder.removeListener(listener);
			}
			assertTrue(TextMatchClassifiedEvent.isRecordingEnabled());
			evita.queryCatalog(catalog, session -> {
				assertEquals(1, session.query(query(collection(METRIC_ITEM),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber "))),
					EntityReference.class).getTotalRecordCount());
			});
			final Set<String> finished = awaitFinishedSeries(catalog);
			assertEquals(Set.of(
				"io_evitadb_query_finished", "io_evitadb_query_finished_duration_milliseconds",
				"io_evitadb_query_finished_plan_duration_milliseconds",
				"io_evitadb_query_finished_execution_duration_milliseconds",
				"io_evitadb_query_finished_scanned_records", "io_evitadb_query_finished_returned_records",
				"io_evitadb_query_finished_found_records", "io_evitadb_query_finished_fetched_records",
				"io_evitadb_query_finished_fetched_size_bytes", "io_evitadb_query_finished_estimated_complexity",
				"io_evitadb_query_finished_real_complexity"
			), finished);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Waits for the asynchronous exporter to publish the classification and every finished-query series of the test
	 * collection, then checks their labels and values. The exporter updates the registry only when its recording
	 * flushes, so a second recording stream re-checks the registry after each of its own flushes and releases a latch
	 * once everything is present, the seam `MetricHandlerDurationTest` uses. The stream enables no event and starts
	 * after the query, so it cannot change what the query recorded.
	 *
	 * @param catalog name of the catalog the series must carry
	 * @return names of the finished-query series exported for the test collection
	 * @throws InterruptedException when the test thread is interrupted while waiting
	 */
	@Nonnull
	private static Set<String> awaitFinishedSeries(@Nonnull String catalog) throws InterruptedException {
		final CountDownLatch exported = new CountDownLatch(1);
		try (final RecordingStream stream = new RecordingStream()) {
			stream.onFlush(() -> {
				if (isEverySeriesExported()) {
					exported.countDown();
				}
			});
			stream.startAsync();
			assertTrue(exported.await(30, SECONDS), "The classification and all finished metrics must be exported.");
		}
		final Set<String> finished = new HashSet<>();
		boolean classified = false;
		for (final MetricSnapshot snapshot : PrometheusRegistry.defaultRegistry.scrape()) {
			final String name = snapshot.getMetadata().getName();
			for (final DataPointSnapshot point : snapshot.getDataPoints()) {
				final Labels labels = point.getLabels();
				if (!METRIC_ITEM.equals(labels.get("entityType"))) {
					continue;
				}
				assertEquals(catalog, labels.get("catalogName"));
				if (name.equals(CLASSIFIED_SERIES)) {
					assertInstanceOf(CounterSnapshot.class, snapshot);
					assertEquals(3, labels.size());
					assertEquals("matched", labels.get("textMatch"));
					assertEquals(1.0, ((CounterSnapshot.CounterDataPointSnapshot) point).getValue());
					classified = true;
				} else if (name.startsWith(FINISHED_SERIES_PREFIX)) {
					assertEquals(3, labels.size());
					assertEquals("no", labels.get("prefetched"));
					finished.add(name);
				}
			}
		}
		assertTrue(classified, "The classification must be exported.");
		return finished;
	}

	/**
	 * Checks, without asserting anything, whether the registry already holds the classification and all eleven
	 * finished-query series of the test collection. Runs on the recording stream's thread, where a failed assertion
	 * would never reach the test.
	 *
	 * @return true once the classification and all finished-query series of the test collection are exported
	 */
	private static boolean isEverySeriesExported() {
		final Set<String> finished = new HashSet<>();
		boolean classified = false;
		for (final MetricSnapshot snapshot : PrometheusRegistry.defaultRegistry.scrape()) {
			final String name = snapshot.getMetadata().getName();
			for (final DataPointSnapshot point : snapshot.getDataPoints()) {
				if (METRIC_ITEM.equals(point.getLabels().get("entityType"))) {
					if (name.equals(CLASSIFIED_SERIES)) {
						classified = true;
					} else if (name.startsWith(FINISHED_SERIES_PREFIX)) {
						finished.add(name);
					}
				}
			}
		}
		return classified && finished.size() == 11;
	}

}
