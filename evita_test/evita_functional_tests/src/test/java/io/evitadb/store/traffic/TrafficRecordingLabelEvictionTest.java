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

package io.evitadb.store.traffic;

import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.TrafficRecordingOptions;
import io.evitadb.api.exception.IndexNotReady;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecording;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.TRAFFIC_ENGINE;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that the label overview tracks the sessions retained by the traffic recorder.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Traffic recording label overview after eviction")
@Tag(STORAGE)
@Tag(TRAFFIC_ENGINE)
class TrafficRecordingLabelEvictionTest implements EvitaTestSupport {
	private static final String ENTITY_TYPE = "Product";
	/**
	 * Isolated engine directories.
	 */
	private TestPaths paths;
	/**
	 * Engine with a history that holds only a few dozens of sessions.
	 */
	private Evita evita;

	/** Starts the recorder with enough room for only a few sessions. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("trafficRecordingForgottenLabels");
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths)
				.server(
					ServerOptions.builder()
						.trafficRecording(
							TrafficRecordingOptions.builder()
								.enabled(true)
								.trafficDiskBufferSizeInBytes(16_384L)
								.build()
						)
						.build()
				)
				.build()
		);
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(ENTITY_TYPE).updateVia(session);
				session.goLiveAndClose();
			}
		);
		await().atMost(30, TimeUnit.SECONDS).ignoreExceptionsInstanceOf(IndexNotReady.class).until(() -> {
			countRecords(null);
			return true;
		});
	}

	/** Closes the recorder and removes its files. */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/** Only labels on retained sessions appear in the overview. */
	@Test
	@DisplayName("Should not offer labels of sessions that are no longer in the recording")
	void shouldNotOfferLabelWhenItsSessionWasForgotten() throws IOException {
		final UUID forgotten = recordQueryLabeled("forgotten");
		assertEquals(3, countRecords(forgotten));
		assertEquals(List.of("forgotten"), listLabelNames());

		for (int i = 0; i < 100; i++) {
			recordQueryLabeled("recent");
		}

		assertEquals(0, countRecords(forgotten));
		assertEquals(List.of("recent"), listLabelNames());
	}

	/**
	 * Records a query and moves the session into the disk buffer.
	 *
	 * @param label the query label name
	 * @return the id of the recorded session
	 * @throws IOException if the buffer cannot be exported
	 */
	@Nonnull
	private UUID recordQueryLabeled(@Nonnull String label) throws IOException {
		final UUID sessionId = this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				session.queryList(
					query(head(collection(ENTITY_TYPE), label(label, "x"))), EntityReference.class
				);
				return session.getId();
			}
		);
		((Catalog) this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow()).getTrafficRecordingEngine()
			.exportTrafficRecording((sequenceOrder, exportedSession) -> {
			}, (processed, total) -> {
			});
		return sessionId;
	}

	/**
	 * Counts records for one session or the whole buffer.
	 *
	 * @param sessionId the session id, if filtering by session
	 * @return the matching record count
	 */
	private int countRecords(@Nullable UUID sessionId) {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				final TrafficRecordingCaptureRequest.Builder request = TrafficRecordingCaptureRequest.builder();
				if (sessionId != null) {
					request.sessionId(sessionId);
				}
				try (
					final Stream<TrafficRecording> records = ((EvitaInternalSessionContract) session)
						.getRecordings(request.build())
				) {
					return records.toList().size();
				}
			}
		);
	}

	/**
	 * Reads the query label names from the overview.
	 *
	 * @return the names used by this test
	 */
	@Nonnull
	private List<String> listLabelNames() {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return List.copyOf(
					((EvitaInternalSessionContract) session).getLabelsNamesOrderedByCardinality(null, 100)
						.stream()
						.filter(it -> it.equals("forgotten") || it.equals("recent"))
						.toList()
				);
			}
		);
	}

}
