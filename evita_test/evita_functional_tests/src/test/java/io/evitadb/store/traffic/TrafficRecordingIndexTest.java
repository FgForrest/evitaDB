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
import io.evitadb.api.requestResponse.trafficRecording.SessionStartContainer;
import io.evitadb.api.requestResponse.trafficRecording.SourceQueryContainer;
import io.evitadb.api.requestResponse.trafficRecording.SourceQueryStatisticsContainer;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest.TrafficRecordingType;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.core.transaction.memory.TransactionalLayerMaintainer;
import io.evitadb.index.bPlusTree.TransactionalObjectBPlusTree;
import io.evitadb.spi.store.catalog.trafficRecorder.model.SessionFileLocation;
import io.evitadb.spi.store.catalog.trafficRecorder.model.SessionLocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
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

	@Nested
	@DisplayName("Session lookup filters")
	class SessionLookupFilters {

		/** A later lower bound searches by session end while reverse lookup still uses the session start. */
		@Test
		@DisplayName("should include sessions that overlap the time bound")
		void shouldIncludeSessionsWhenTheyOverlapTimeBound() {
			final TrafficRecordingIndex index = new TrafficRecordingIndex();
			final OffsetDateTime created = OffsetDateTime.parse("2026-03-01T10:00:00Z");
			final SessionLocation ended = new SessionLocation(1, 1, new SessionFileLocation(0, 100));
			final SessionLocation first = new SessionLocation(2, 1, new SessionFileLocation(100, 100));
			final SessionLocation second = new SessionLocation(3, 1, new SessionFileLocation(200, 100));
			index.setupSession(ended, UUID.randomUUID(), created, 1, 0, Set.of(), Set.of());
			index.setupSession(first, UUID.randomUUID(), created, 5, 0, Set.of(), Set.of());
			index.setupSession(second, UUID.randomUUID(), created.plusNanos(1_000_000), 4, 0, Set.of(), Set.of());
			final TrafficRecordingCaptureRequest request = TrafficRecordingCaptureRequest.builder()
				.since(created.plusNanos(5_000_000)).build();

			assertEquals(List.of(first, second), index.getSessionStream(request).toList());
			assertEquals(List.of(second, first, ended), index.getSessionReversedStream(request).toList());
			index.removeSession(2);
			assertEquals(List.of(second), index.getSessionStream(request).toList());
		}

		/** Label names are combined with AND, while values of a name are combined with OR. */
		@Test
		@DisplayName("should require a match for every requested label name")
		void shouldRequireMatchWhenSeveralLabelNamesAreRequested() {
			final TrafficRecordingIndex index = new TrafficRecordingIndex();
			final OffsetDateTime created = OffsetDateTime.now();
			final SessionLocation location = new SessionLocation(1, 1, new SessionFileLocation(0, 100));
			final Label known = new Label("region", "west");
			final Label unknownValue = new Label("region", "east");
			index.setupSession(location, UUID.randomUUID(), created, 0, 0, Set.of(), Set.of(known));
			assertBothDirections(index, List.of(location), TrafficRecordingCaptureRequest.builder()
				.labels(known, unknownValue).build());
			assertAll(
				() -> assertBothDirections(index, List.of(), TrafficRecordingCaptureRequest.builder()
					.labels(known, new Label("unknown", "west")).build()),
				() -> {
					index.removeSession(1);
					index.setupSession(location, UUID.randomUUID(), created, 0, 0, Set.of(), Set.of());
					assertBothDirections(index, List.of(), TrafficRecordingCaptureRequest.builder()
						.labels(known).build());
				}
			);
		}

		/** A rebuilt index learns labels from both source record types and removes them on eviction. */
		@Test
		@DisplayName("should find and forget source labels when the index is rebuilt from records")
		void shouldFindAndForgetSourceLabelsWhenIndexIsRebuilt() {
			final TrafficRecordingIndex index = new TrafficRecordingIndex();
			final OffsetDateTime created = OffsetDateTime.now();
			final UUID sessionId = UUID.randomUUID();
			final UUID sourceId = UUID.randomUUID();
			final SessionLocation location = new SessionLocation(1, 3, new SessionFileLocation(0, 100));
			final Label protocol = new Label("source-type", "GraphQL");
			final Label operation = new Label("operation", "search");
			index.setupSession(location);
			index.indexRecording(1, new SessionStartContainer(sessionId, 0, 0, created));
			index.indexRecording(1, new SourceQueryContainer(
				sessionId, 1, sourceId, created, "query", new Label[]{protocol}, null
			));
			index.indexRecording(1, new SourceQueryStatisticsContainer(
				sessionId, 2, sourceId, created, 1, 0, 0, 0, 0, new Label[]{operation}, null
			));
			assertAll(
				() -> assertEquals(Set.of("source-type", "operation"),
					Set.copyOf(index.getLabelsNamesOrderedByCardinality(null, 10))),
				() -> assertBothDirections(index, List.of(location), TrafficRecordingCaptureRequest.builder()
					.labels(protocol, operation).build())
			);
			index.removeSession(1);
			assertEquals(List.of(), index.getLabelsNamesOrderedByCardinality(null, 10));
		}

		/** An unknown record type cannot match a session in either direction. */
		@Test
		@DisplayName("should return no sessions when none contain a requested record type")
		void shouldReturnNoSessionsWhenRecordTypeIsAbsent() {
			final TrafficRecordingIndex index = new TrafficRecordingIndex();
			final SessionLocation location = new SessionLocation(1, 1, new SessionFileLocation(0, 100));
			index.setupSession(
				location, UUID.randomUUID(), OffsetDateTime.now(), 0, 0,
				Set.of(TrafficRecordingType.SESSION_START), Set.of()
			);
			assertBothDirections(index, List.of(), TrafficRecordingCaptureRequest.builder()
				.type(TrafficRecordingType.QUERY).build());
			assertBothDirections(index, List.of(location), TrafficRecordingCaptureRequest.builder()
				.type(TrafficRecordingType.QUERY, TrafficRecordingType.SESSION_START).build());
		}

		/** A session start must be searchable whether it was scanned from disk or supplied by the writer. */
		@Test
		@DisplayName("should retain the session-start type when rebuilding the index")
		void shouldRetainSessionStartTypeWhenIndexIsRebuilt() {
			final TrafficRecordingIndex index = new TrafficRecordingIndex();
			final OffsetDateTime created = OffsetDateTime.now();
			final UUID readId = UUID.randomUUID();
			final SessionLocation scanned = new SessionLocation(1, 1, new SessionFileLocation(0, 100));
			final SessionLocation appended = new SessionLocation(2, 1, new SessionFileLocation(100, 100));
			index.setupSession(scanned);
			index.indexRecording(1, new SessionStartContainer(readId, 0, 0, created));
			index.setupSession(
				appended, UUID.randomUUID(), created, 0, 0, Set.of(TrafficRecordingType.SESSION_START), Set.of()
			);
			assertBothDirections(index, List.of(scanned), TrafficRecordingCaptureRequest.builder()
				.sessionId(readId).type(TrafficRecordingType.SESSION_START).build());
		}

		/** Prefixes can be entered with or without the quote used for display. */
		@Test
		@DisplayName("should suggest a quoted text value when the prefix is entered without quotes")
		void shouldSuggestTextValueWhenPrefixHasNoOpeningQuote() {
			final TrafficRecordingIndex index = new TrafficRecordingIndex();
			final SessionLocation location = new SessionLocation(1, 1, new SessionFileLocation(0, 100));
			index.setupSession(
				location, UUID.randomUUID(), OffsetDateTime.now(), 0, 0,
				Set.of(), Set.of(new Label("region", "west"), new Label("region", "south"))
			);
			assertEquals(List.of("'west'"), index.getLabelValuesOrderedByCardinality("region", "we", 10));
			assertEquals(List.of("'west'"), index.getLabelValuesOrderedByCardinality("region", "'we", 10));
		}

		/**
		 * Checks both directions of an indexed lookup.
		 *
		 * @param index the populated session index
		 * @param expected the expected sessions, with at most one match
		 * @param request the lookup criteria
		 */
		private void assertBothDirections(
			@Nonnull TrafficRecordingIndex index,
			@Nonnull List<SessionLocation> expected,
			@Nonnull TrafficRecordingCaptureRequest request
		) {
			assertAll(
				() -> assertEquals(expected, index.getSessionStream(request).toList()),
				() -> assertEquals(expected, index.getSessionReversedStream(request).toList())
			);
		}
	}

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
