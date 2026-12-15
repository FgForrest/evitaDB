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

import io.evitadb.api.requestResponse.trafficRecording.Label;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.core.transaction.memory.TransactionalLayerMaintainer;
import io.evitadb.index.bPlusTree.TransactionalObjectBPlusTree;
import io.evitadb.spi.store.catalog.trafficRecorder.model.SessionFileLocation;
import io.evitadb.spi.store.catalog.trafficRecorder.model.SessionLocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.TRAFFIC_ENGINE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Checks the session filters exposed by the traffic recording index.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Tag(STORAGE)
@Tag(TRAFFIC_ENGINE)
@DisplayName("Traffic recording session index")
class TrafficRecordingIndexTest {

	/** Sessions with equal creation times remain searchable in both directions after one is evicted. */
	@Test
	@DisplayName("A time bound includes each session created at that instant")
	void shouldKeepBothSessionsWhenCreationTimesAreEqual() {
		final TrafficRecordingIndex index = new TrafficRecordingIndex();
		final OffsetDateTime created = OffsetDateTime.now();
		final SessionLocation first = new SessionLocation(1, 1, new SessionFileLocation(0, 100));
		final SessionLocation second = new SessionLocation(2, 1, new SessionFileLocation(100, 100));
		index.setupSession(first, UUID.randomUUID(), created, 0, 0, Set.of(), Set.of());
		index.setupSession(second, UUID.randomUUID(), created, 0, 0, Set.of(), Set.of());
		final TrafficRecordingCaptureRequest request = TrafficRecordingCaptureRequest.builder().since(created).build();

		assertEquals(List.of(first, second), index.getSessionStream(request).toList());
		assertEquals(List.of(second, first), index.getSessionReversedStream(request).toList());

		index.removeSession(1);
		assertEquals(List.of(second), index.getSessionStream(request).toList());
		assertEquals(List.of(second), index.getSessionReversedStream(request).toList());
	}

	/** The inclusive time bound matches a creation time with another offset at the same instant. */
	@Test
	@DisplayName("A time bound includes a session created at the same instant with a different offset")
	void shouldIncludeSessionWhenTimeBoundUsesDifferentOffset() {
		final TrafficRecordingIndex index = new TrafficRecordingIndex();
		final OffsetDateTime created = OffsetDateTime.parse("2026-01-15T10:00:00Z");
		final SessionLocation location = new SessionLocation(1, 1, new SessionFileLocation(0, 100));
		index.setupSession(location, UUID.randomUUID(), created, 0, 0, Set.of(), Set.of());
		final TrafficRecordingCaptureRequest request = TrafficRecordingCaptureRequest.builder()
			.since(created.withOffsetSameInstant(ZoneOffset.ofHours(1))).build();

		assertEquals(List.of(location), index.getSessionStream(request).toList());
	}

	/** Two equal duration or fetch size keys must both point to their own sessions. */
	@Test
	@DisplayName("Session metrics remain searchable when their values match")
	void shouldKeepBothSessionsWhenDurationAndFetchSizeAreEqual() {
		final TrafficRecordingIndex index = new TrafficRecordingIndex();
		final OffsetDateTime created = OffsetDateTime.now();
		final SessionLocation first = new SessionLocation(1, 1, new SessionFileLocation(0, 100));
		final SessionLocation second = new SessionLocation(2, 1, new SessionFileLocation(100, 100));
		index.setupSession(first, UUID.randomUUID(), created, 10, 50, Set.of(), Set.of());
		index.setupSession(second, UUID.randomUUID(), created, 10, 50, Set.of(), Set.of());
		final TrafficRecordingCaptureRequest byDuration = TrafficRecordingCaptureRequest.builder()
			.longerThan(Duration.ofMillis(10)).build();
		final TrafficRecordingCaptureRequest byFetchSize = TrafficRecordingCaptureRequest.builder()
			.fetchingMoreBytesThan(50).build();

		assertAll(
			() -> assertEquals(List.of(first, second), index.getSessionStream(byDuration).toList()),
			() -> assertEquals(List.of(second, first), index.getSessionReversedStream(byFetchSize).toList())
		);
		index.removeSession(1);
		assertAll(
			() -> assertEquals(List.of(second), index.getSessionReversedStream(byDuration).toList()),
			() -> assertEquals(List.of(second), index.getSessionStream(byFetchSize).toList())
		);
	}

	/** Dropping an index from its parent releases layers for its ordering and both label trees. */
	@Test
	@DisplayName("Discarding an index during a transaction releases all its layers")
	void shouldReleaseAllLayersWhenIndexIsDiscarded() {
		final TrafficRecordingIndex index = new TrafficRecordingIndex();
		final TransactionalObjectBPlusTree<Integer, TrafficRecordingIndex> indexes = new TransactionalObjectBPlusTree<>(
			Integer.class, TrafficRecordingIndex.class, TrafficRecordingIndex.class::cast
		);
		indexes.insert(1, index);
		final SessionLocation location = new SessionLocation(1, 1, new SessionFileLocation(0, 100));
		final Transaction transaction = new Transaction(indexes);
		final TransactionalLayerMaintainer layers;
		try (transaction) {
			layers = Transaction.executeInTransactionIfProvided(transaction, () -> {
				index.setupSession(
					location, UUID.randomUUID(), OffsetDateTime.now(), 0, 0, Set.of(), Set.of(new Label("page", 42))
				);
				indexes.delete(1);
				return Objects.requireNonNull(Transaction.getTransactionalLayerMaintainer());
			});
		}
		layers.verifyLayerWasFullySwept();
		final TransactionalObjectBPlusTree<Integer, TrafficRecordingIndex> committed = transaction.getCommitedState();
		assertNotNull(committed);
		assertEquals(0, committed.size());
	}
}
