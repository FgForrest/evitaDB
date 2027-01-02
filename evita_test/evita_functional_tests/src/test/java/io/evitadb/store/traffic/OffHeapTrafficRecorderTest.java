/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2025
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


import com.google.common.collect.Lists;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TrafficRecordingOptions;
import io.evitadb.api.exception.IndexNotReady;
import io.evitadb.api.query.head.Label;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.associatedData.UpsertAssociatedDataMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.trafficRecording.*;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest.TrafficRecordingType;
import io.evitadb.core.executor.ImmediateScheduledThreadPoolExecutor;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.management.FileManagementService;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.spi.store.catalog.trafficRecorder.model.SessionLocation;
import io.evitadb.store.traffic.event.TrafficRecorderMissReason;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.TRAFFIC_ENGINE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * This test verifies {@link OffHeapTrafficRecorder} functionality.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@Tag(STORAGE)
@Tag(TRAFFIC_ENGINE)
public class OffHeapTrafficRecorderTest implements EvitaTestSupport {
	private final Path workDirectory = getPathInTargetDirectory(UUID.randomUUID() + "/work");
	private OffHeapTrafficRecorder trafficRecorder;
	private AtomicLong duration = new AtomicLong(0);
	private AtomicInteger counter = new AtomicInteger(0);

	@BeforeEach
	void setUp() {
		this.trafficRecorder = new OffHeapTrafficRecorder(2_048);
		this.workDirectory.toFile().mkdirs();
		final StorageOptions storageOptions = StorageOptions.builder()
			.outputBufferSize(2_048)
			.workDirectory(this.workDirectory)
			.build();
		final Scheduler scheduler = new Scheduler(new ImmediateScheduledThreadPoolExecutor());
		this.trafficRecorder.init(
			TEST_CATALOG,
			new FileManagementService(storageOptions),
			scheduler,
			storageOptions,
			TrafficRecordingOptions.builder()
				.enabled(true)
				.trafficSamplingPercentage(100)
				.trafficMemoryBufferSizeInBytes(32768L)
				.trafficDiskBufferSizeInBytes(65536L)
				.build(),
			0
		);
	}

	@AfterEach
	void tearDown() throws IOException {
		this.trafficRecorder.close();
		FileUtils.deleteDirectory(this.workDirectory);
	}

	@Test
	void shouldRecordAndReadAllTypes() {
		warmUpEmptyIndex();

		final UUID sessionId = UUID.randomUUID();
		this.trafficRecorder.createSession(sessionId, 1, OffsetDateTime.now());
		this.trafficRecorder.recordQuery(
			sessionId,
			"Some query",
			query(
				collection(Entities.PRODUCT),
				filterBy(entityPrimaryKeyInSet(1, 2, 3)),
				orderBy(entityPrimaryKeyNatural(OrderDirection.DESC)),
				require(entityFetchAll())
			),
			new Label[]{
				label("a", "b"),
				label("c", "d")
			},
			OffsetDateTime.now(),
			15,
			456,
			12311,
			new int[]{1, 2, 3},
			null
		);
		this.trafficRecorder.recordFetch(
			sessionId,
			query(
				collection(Entities.PRODUCT),
				filterBy(entityPrimaryKeyInSet(1)),
				require(entityFetchAll())
			),
			OffsetDateTime.now(),
			15,
			456,
			1,
			null
		);
		this.trafficRecorder.recordEnrichment(
			sessionId,
			query(
				collection(Entities.PRODUCT),
				filterBy(entityPrimaryKeyInSet(1)),
				require(entityFetchAll())
			),
			OffsetDateTime.now(),
			15,
			456,
			1,
			null
		);
		this.trafficRecorder.recordMutation(
			sessionId,
			OffsetDateTime.now(),
			new EntityUpsertMutation(
				Entities.PRODUCT,
				2,
				EntityExistence.MUST_NOT_EXIST,
				new UpsertAttributeMutation("a", "b")
			),
			null
		);
		this.trafficRecorder.closeSession(sessionId, null);

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordingsReversed(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(80L)
					.build()
			)
		) {
			final List<TrafficRecording> theRecordings = recordings.toList();

			assertEquals(6, theRecordings.size());
			assertInstanceOf(SessionStartContainer.class, theRecordings.get(5));
			assertInstanceOf(QueryContainer.class, theRecordings.get(4));
			assertInstanceOf(EntityFetchContainer.class, theRecordings.get(3));
			assertInstanceOf(EntityEnrichmentContainer.class, theRecordings.get(2));
			assertInstanceOf(MutationContainer.class, theRecordings.get(1));
			assertInstanceOf(SessionCloseContainer.class, theRecordings.get(0));
		}

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordingsReversed(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(1L)
					.sinceRecordSessionOffset(3)
					.build()
			)
		) {
			final List<TrafficRecording> theRecordings = recordings.toList();

			assertEquals(4, theRecordings.size());
			assertInstanceOf(SessionStartContainer.class, theRecordings.get(3));
			assertInstanceOf(QueryContainer.class, theRecordings.get(2));
			assertInstanceOf(EntityFetchContainer.class, theRecordings.get(1));
			assertInstanceOf(EntityEnrichmentContainer.class, theRecordings.get(0));
		}
	}

	@Test
	void shouldCorrectlyPropagateLabelsAndInheritedValues() {
		warmUpEmptyIndex();

		final UUID firstSessionId = UUID.randomUUID();
		this.trafficRecorder.createSession(firstSessionId, 1, OffsetDateTime.now());

		final UUID firstSourceQueryId = UUIDUtil.randomUUID();
		this.trafficRecorder.setupSourceQuery(
			firstSessionId, firstSourceQueryId, OffsetDateTime.now(),
			"Whatever query", new Label[]{label(Label.LABEL_SOURCE_TYPE, GraphQLProvider.CODE)}, null
		);
		createLabeledQuery(
			firstSessionId,
			label(Label.LABEL_SOURCE_QUERY, firstSourceQueryId),
			label(Label.LABEL_SOURCE_TYPE, GraphQLProvider.CODE),
			label("a", "b"),
			label("c", "d")
		);
		createLabeledQuery(
			firstSessionId,
			label(Label.LABEL_SOURCE_QUERY, firstSourceQueryId),
			label(Label.LABEL_SOURCE_TYPE, GraphQLProvider.CODE),
			label("abc", "bee"),
			label("ced", "dff")
		);

		this.trafficRecorder.closeSourceQuery(firstSessionId, firstSourceQueryId, null);
		this.trafficRecorder.closeSession(firstSessionId, null);

		final UUID secondSessionId = UUID.randomUUID();
		this.trafficRecorder.createSession(secondSessionId, 1, OffsetDateTime.now());

		final UUID secondSourceQueryId = UUIDUtil.randomUUID();
		this.trafficRecorder.setupSourceQuery(
			secondSessionId, secondSourceQueryId, OffsetDateTime.now(),
			"Whatever different query", new Label[]{label(Label.LABEL_SOURCE_TYPE, GraphQLProvider.CODE)}, null
		);
		createLabeledQuery(
			secondSessionId,
			label(Label.LABEL_SOURCE_QUERY, secondSourceQueryId),
			label(Label.LABEL_SOURCE_TYPE, RestProvider.CODE),
			label("a", "bee"),
			label("c", "dfr")
		);
		createLabeledQuery(
			secondSessionId,
			label(Label.LABEL_SOURCE_QUERY, secondSourceQueryId),
			label(Label.LABEL_SOURCE_TYPE, RestProvider.CODE),
			label("abc", "bee"),
			label("ce", "whatever")
		);
		this.trafficRecorder.closeSourceQuery(secondSessionId, secondSourceQueryId, null);
		this.trafficRecorder.closeSession(secondSessionId, null);

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.labels(new io.evitadb.api.requestResponse.trafficRecording.Label(Label.LABEL_SOURCE_QUERY, firstSourceQueryId))
					.build()
			)
		) {
			final List<TrafficRecording> firstSourceQuerySubQueries = recordings.toList();

			assertEquals(3, firstSourceQuerySubQueries.size());
			assertEquals(2, firstSourceQuerySubQueries.get(0).recordSessionOffset());
			assertInstanceOf(QueryContainer.class, firstSourceQuerySubQueries.get(0));
			assertEquals(3, firstSourceQuerySubQueries.get(1).recordSessionOffset());
			assertInstanceOf(QueryContainer.class, firstSourceQuerySubQueries.get(1));
			assertEquals(4, firstSourceQuerySubQueries.get(2).recordSessionOffset());
			assertInstanceOf(SourceQueryStatisticsContainer.class, firstSourceQuerySubQueries.get(2));
		}

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.labels(new io.evitadb.api.requestResponse.trafficRecording.Label(Label.LABEL_SOURCE_QUERY, secondSourceQueryId))
					.build()
			)
		) {
			final List<TrafficRecording> secondSourceQuerySubQueries = recordings.toList();

			assertEquals(3, secondSourceQuerySubQueries.size());
			assertEquals(2, secondSourceQuerySubQueries.get(0).recordSessionOffset());
			assertInstanceOf(QueryContainer.class, secondSourceQuerySubQueries.get(0));
			assertEquals(3, secondSourceQuerySubQueries.get(1).recordSessionOffset());
			assertInstanceOf(QueryContainer.class, secondSourceQuerySubQueries.get(1));
			assertEquals(4, secondSourceQuerySubQueries.get(2).recordSessionOffset());
			assertInstanceOf(SourceQueryStatisticsContainer.class, secondSourceQuerySubQueries.get(2));
		}

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.labels(new io.evitadb.api.requestResponse.trafficRecording.Label("abc", "bee"))
					.build()
			)
		) {
			final List<TrafficRecording> beeSubQueries = recordings.toList();

			assertEquals(4, beeSubQueries.size());

			assertEquals(firstSessionId, beeSubQueries.getFirst().sessionId());
			assertEquals(3, beeSubQueries.get(0).recordSessionOffset());
			assertInstanceOf(QueryContainer.class, beeSubQueries.get(0));

			assertEquals(firstSessionId, beeSubQueries.get(1).sessionId());
			assertEquals(4, beeSubQueries.get(1).recordSessionOffset());
			assertInstanceOf(SourceQueryStatisticsContainer.class, beeSubQueries.get(1));

			assertEquals(secondSessionId, beeSubQueries.get(2).sessionId());
			assertEquals(3, beeSubQueries.get(2).recordSessionOffset());
			assertInstanceOf(QueryContainer.class, beeSubQueries.get(2));

			assertEquals(secondSessionId, beeSubQueries.get(3).sessionId());
			assertEquals(4, beeSubQueries.get(3).recordSessionOffset());
			assertInstanceOf(SourceQueryStatisticsContainer.class, beeSubQueries.get(3));
		}

		// now try to get records with record offset
		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(1L)
					.sinceRecordSessionOffset(2)
					.build()
			)
		) {
			final TrafficRecording firstRecordByOffset = recordings.findFirst().orElseThrow();
			assertEquals(1, firstRecordByOffset.sessionSequenceOrder());
			assertEquals(2, firstRecordByOffset.recordSessionOffset());

			final Collection<String> labelNamesByCardinality = this.trafficRecorder.getLabelsNamesOrderedByCardinality(null, 10);
			assertEquals(8, labelNamesByCardinality.size());
			assertArrayEquals(
				new String[]{
					Label.LABEL_SOURCE_TYPE, "a", "abc", "c", "entity-type", Label.LABEL_SOURCE_QUERY, "ce", "ced"
				},
				labelNamesByCardinality.toArray(String[]::new)
			);
			assertEquals(
				List.of(
					EvitaDataTypes.formatValue(GraphQLProvider.CODE), EvitaDataTypes.formatValue(RestProvider.CODE)
				),
				List.copyOf(this.trafficRecorder.getLabelValuesOrderedByCardinality(Label.LABEL_SOURCE_TYPE, null, 10))
			);

			final Collection<String> labelValuesByCardinality = this.trafficRecorder.getLabelValuesOrderedByCardinality(Label.LABEL_SOURCE_QUERY, null, 10);
			assertEquals(2, labelValuesByCardinality.size());

			final Collection<String> entityType = this.trafficRecorder.getLabelValuesOrderedByCardinality("entity-type", null, 10);
			assertEquals(1, entityType.size());
			assertEquals(EvitaDataTypes.formatValue(Entities.PRODUCT), entityType.iterator().next());

			final Collection<String> valueAByCardinality = this.trafficRecorder.getLabelValuesOrderedByCardinality("a", null, 10);
			assertEquals(2, valueAByCardinality.size());
			assertArrayEquals(
				new String[]{"'b'", "'bee'"},
				valueAByCardinality.toArray(String[]::new)
			);
		}

		// try to lookup multiple labels with same and different keys
		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.labels(
						new io.evitadb.api.requestResponse.trafficRecording.Label("a", "b"),
						new io.evitadb.api.requestResponse.trafficRecording.Label("a", "bee"),
						new io.evitadb.api.requestResponse.trafficRecording.Label("c", "d"),
						new io.evitadb.api.requestResponse.trafficRecording.Label("c", "dfr")
					)
					.build()
			)
		) {
			final List<TrafficRecording> recordingsByMultipleLabels = recordings.toList();

			assertEquals(4, recordingsByMultipleLabels.size());
			assertEquals(firstSessionId, recordingsByMultipleLabels.getFirst().sessionId());
			assertEquals(2, recordingsByMultipleLabels.get(0).recordSessionOffset());
			assertInstanceOf(QueryContainer.class, recordingsByMultipleLabels.get(0));

			assertEquals(firstSessionId, recordingsByMultipleLabels.get(1).sessionId());
			assertEquals(4, recordingsByMultipleLabels.get(1).recordSessionOffset());
			assertInstanceOf(SourceQueryStatisticsContainer.class, recordingsByMultipleLabels.get(1));

			assertEquals(secondSessionId, recordingsByMultipleLabels.get(2).sessionId());
			assertEquals(2, recordingsByMultipleLabels.get(2).recordSessionOffset());
			assertInstanceOf(QueryContainer.class, recordingsByMultipleLabels.get(2));

			assertEquals(secondSessionId, recordingsByMultipleLabels.get(3).sessionId());
			assertEquals(4, recordingsByMultipleLabels.get(3).recordSessionOffset());
			assertInstanceOf(SourceQueryStatisticsContainer.class, recordingsByMultipleLabels.get(3));
		}
	}

	@Test
	void shouldRecordLotOfDataInRingBufferWithWarmedUpIndex() {
		warmUpEmptyIndex();

		final UUID sessionId = writeBunchOfData(10, 10);

		// wait for the data to be written to the disk
		waitUntilDataBecomeAvailable(sessionId, 10_000);

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(0L)
					.sinceRecordSessionOffset(0)
					.build()
			)
		) {
			final List<TrafficRecording> allRecordings = recordings.toList();

			assertEquals(120, allRecordings.size());
		}
	}

	@Test
	void shouldGraduallyTraverseThroughDataInBothWays() {
		warmUpEmptyIndex();

		final UUID sessionId = writeBunchOfData(10, 10);

		// wait for the data to be written to the disk
		waitUntilDataBecomeAvailable(sessionId, 10_000);

		final List<TrafficRecording> forwardRecords = collectForwardRecords();

		assertEquals(120, forwardRecords.size());
		final Set<TrafficRecordId> ids = new HashSet<>(512);
		for (TrafficRecording forwardRecord : forwardRecords) {
			final TrafficRecordId trId = new TrafficRecordId(forwardRecord.sessionSequenceOrder(), forwardRecord.recordSessionOffset());
			assertFalse(ids.contains(trId));
			ids.add(trId);
		}

		final List<TrafficRecording> reverseRecords = collectReverseRecords();
		assertEquals(120, reverseRecords.size());

		// reversed reverse records should be the same as forward records
		assertEquals(forwardRecords, Lists.reverse(reverseRecords));
	}

	@Nonnull
	private List<TrafficRecording> collectForwardRecords() {
		final List<TrafficRecording> forwardRecords = new ArrayList<>(512);
		long lastSessionSequenceId = 0;
		int lastRecordSessionOffset = 0;
		boolean nextPage;
		do {
			try (
				final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
					TrafficRecordingCaptureRequest.builder()
						.content(TrafficRecordingContent.BODY)
						.sinceSessionSequenceId(lastSessionSequenceId)
						.sinceRecordSessionOffset(lastRecordSessionOffset)
						.build()
				)
			) {
				final List<TrafficRecording> allRecordings = recordings.limit(5).toList();
				for (int i = 0; i < 4 && i < allRecordings.size(); i++) {
					forwardRecords.add(allRecordings.get(i));
				}

				final int size = allRecordings.size();
				nextPage = size == 5;
				if (nextPage) {
					final TrafficRecording lastRecording = Objects.requireNonNull(allRecordings.get(size - 1));
					lastSessionSequenceId = Objects.requireNonNull(lastRecording.sessionSequenceOrder());
					lastRecordSessionOffset = lastRecording.recordSessionOffset();
				}
			}
		} while (nextPage);
		return forwardRecords;
	}

	@Nonnull
	private List<TrafficRecording> collectReverseRecords() {
		final List<TrafficRecording> reverseRecords = new ArrayList<>(512);
		long lastSessionSequenceId = Long.MAX_VALUE;
		int lastRecordSessionOffset = Integer.MAX_VALUE;
		boolean nextPage;
		do {
			try (
				final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordingsReversed(
					TrafficRecordingCaptureRequest.builder()
						.content(TrafficRecordingContent.BODY)
						.sinceSessionSequenceId(lastSessionSequenceId)
						.sinceRecordSessionOffset(lastRecordSessionOffset)
						.build()
				)
			) {
				final List<TrafficRecording> allRecordings = recordings.limit(5).toList();
				for (int i = 0; i < 4 && i < allRecordings.size(); i++) {
					reverseRecords.add(allRecordings.get(i));
				}

				final int size = allRecordings.size();
				nextPage = size == 5;
				if (nextPage) {
					final TrafficRecording lastRecording = Objects.requireNonNull(allRecordings.get(size - 1));
					lastSessionSequenceId = Objects.requireNonNull(lastRecording.sessionSequenceOrder());
					lastRecordSessionOffset = lastRecording.recordSessionOffset();
				}
			}
		} while (nextPage);
		return reverseRecords;
	}

	@Test
	void shouldRecordLotOfDataInRingBufferWithColdIndex() {
		final UUID sessionId = writeBunchOfData(10, 10);

		// wait for the data to be written to the disk
		waitUntilDataBecomeAvailable(sessionId, 10_000);

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(0L)
					.sinceRecordSessionOffset(0)
					.build()
			)
		) {
			final List<TrafficRecording> allRecordings = recordings.toList();

			assertEquals(120, allRecordings.size());
		}
	}

	@Test
	@DisplayName("Should not read back a session whose on-disk slot was evicted and reused by another session under rotation")
	void shouldSkipReadingSessionWhoseSlotWasReusedByAnotherSession() throws Exception {
		final UUID sessionId = writeBunchOfData(3, 5);
		waitUntilDataBecomeAvailable(sessionId, 10_000);

		// baseline: every recorded session is readable from disk
		final int recordCountBefore = readAllRecordCount();
		assertTrue(recordCountBefore > 0, "Sanity: the recorded sessions must be readable before corruption");

		// reach the underlying disk buffer file and the oldest session still physically present, then
		// corrupt its lead-descriptor sequence order - exactly what a completed eviction+reuse of that
		// physical slot by a newer session would leave behind (validity still passes, identity does not)
		final DiskRingBuffer diskBuffer = (DiskRingBuffer) readField(this.trafficRecorder, "diskBuffer");
		@SuppressWarnings("unchecked")
		final Deque<SessionLocation> sessionLocations =
			(Deque<SessionLocation>) readField(diskBuffer, "sessionLocations");
		final SessionLocation oldestSession = sessionLocations.peekFirst();
		assertNotNull(oldestSession, "There must be at least one session on disk to corrupt");
		final Path diskFile = (Path) readField(diskBuffer, "diskBufferFilePath");
		corruptOnDiskSequenceOrder(diskFile, oldestSession.location().startingPosition());

		// the corrupted (reused) session must no longer be read back verbatim, while the others still are
		final int recordCountAfter = readAllRecordCount();
		assertTrue(
			recordCountAfter < recordCountBefore,
			"The reused-slot session must be dropped from the read-back (before=" + recordCountBefore +
				", after=" + recordCountAfter + ")"
		);
		assertTrue(recordCountAfter > 0, "The remaining, intact sessions must still be readable");
	}

	/**
	 * Reads every recorded traffic record currently available and returns the total count.
	 */
	private int readAllRecordCount() {
		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(0L)
					.sinceRecordSessionOffset(0)
					.build()
			)
		) {
			return recordings.toList().size();
		}
	}

	/**
	 * Overwrites the first 8 bytes (the sequence order, big-endian) of the on-disk lead descriptor at
	 * {@code startingPosition} with a guaranteed-different value, simulating a completed eviction+reuse of
	 * that physical slot by a newer session.
	 */
	private static void corruptOnDiskSequenceOrder(@Nonnull Path diskFile, long startingPosition) throws IOException {
		try (final RandomAccessFile raf = new RandomAccessFile(diskFile.toFile(), "rw")) {
			raf.seek(startingPosition);
			final long currentSequenceOrder = raf.readLong();
			raf.seek(startingPosition);
			// bitwise complement is guaranteed to differ from the original sequence order
			raf.writeLong(~currentSequenceOrder);
		}
	}

	/**
	 * Reflectively reads a declared field (used to reach the internal disk buffer for corruption testing).
	 */
	private static Object readField(@Nonnull Object target, @Nonnull String fieldName) throws Exception {
		final Field field = target.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		return field.get(target);
	}

	/**
	 * Reflectively overwrites a declared field (used to inject a failing disk buffer spy into the recorder).
	 */
	private static void writeField(
		@Nonnull Object target, @Nonnull String fieldName, @Nonnull Object value) throws Exception {
		final Field field = target.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}

	/**
	 * Reflectively sums one of the recorder's per-reason counter maps ({@code missedRecordsByReason} /
	 * {@code droppedSessionsByReason}) across all reasons - the total equals the single aggregate counter
	 * these tests used before the miss/drop counters were split by reason.
	 */
	@SuppressWarnings("unchecked")
	private static long sumReasonCounters(@Nonnull Object recorder, @Nonnull String fieldName) throws Exception {
		final Map<?, AtomicLong> counters = (Map<?, AtomicLong>) readField(recorder, fieldName);
		long total = 0L;
		for (final AtomicLong counter : counters.values()) {
			total += counter.get();
		}
		return total;
	}

	/**
	 * Reflectively reads a single per-reason counter (one entry of {@code missedRecordsByReason} or
	 * {@code droppedSessionsByReason}), so a test can assert that a drop/miss was attributed to a specific
	 * {@link TrafficRecorderMissReason} rather than only checking the aggregate across all reasons (which
	 * cannot detect a misclassification into the wrong bucket).
	 */
	@SuppressWarnings("unchecked")
	private static long readReasonCounter(
		@Nonnull Object recorder, @Nonnull String fieldName, @Nonnull TrafficRecorderMissReason reason) throws Exception {
		final Map<TrafficRecorderMissReason, AtomicLong> counters =
			(Map<TrafficRecorderMissReason, AtomicLong>) readField(recorder, fieldName);
		return counters.get(reason).get();
	}

	/**
	 * Reflectively snapshots every per-reason counter of the given map field into an {@link EnumMap}, so a
	 * test can later assert the exact per-reason deltas a drain produced - in particular that the reasons it
	 * did not touch stayed at a zero delta.
	 */
	@Nonnull
	private static EnumMap<TrafficRecorderMissReason, Long> captureReasonBaseline(
		@Nonnull Object recorder, @Nonnull String fieldName) throws Exception {
		final EnumMap<TrafficRecorderMissReason, Long> baseline = new EnumMap<>(TrafficRecorderMissReason.class);
		for (final TrafficRecorderMissReason reason : TrafficRecorderMissReason.values()) {
			baseline.put(reason, readReasonCounter(recorder, fieldName, reason));
		}
		return baseline;
	}

	@Test
	void shouldRecordMoreDataThanBufferSizeForcingWrapAround() {
		final UUID sessionId = writeBunchOfData(10, 100);

		// wait for the data to be written to the disk
		waitUntilDataBecomeAvailable(sessionId, 10_000);

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(0L)
					.sinceRecordSessionOffset(0)
					.build()
			)
		) {
			final List<TrafficRecording> allRecordings = recordings.toList();

			assertTrue(allRecordings.size() > 120, "Actual size: " + allRecordings.size());
		}
	}

	/**
	 * A serialization frame must cross several smaller memory blocks without discarding the session or changing bytes.
	 */
	@Test
	@DisplayName("Should round-trip a record larger than several memory blocks")
	void shouldRoundTripRecordAcrossMultipleMemoryBlocks() throws IOException {
		final Path work = getPathInTargetDirectory(UUID.randomUUID() + "/work");
		final StorageOptions storageOptions = StorageOptions.builder()
			.outputBufferSize(8_192)
			.workDirectory(work)
			.build();
		work.toFile().mkdirs();
		try (final OffHeapTrafficRecorder recorder = new OffHeapTrafficRecorder(128)) {
			recorder.init(
				TEST_CATALOG,
				new FileManagementService(storageOptions),
				new Scheduler(new ImmediateScheduledThreadPoolExecutor()),
				storageOptions,
				TrafficRecordingOptions.builder()
					.enabled(true)
					.trafficSamplingPercentage(100)
					.trafficMemoryBufferSizeInBytes(32_768L)
					.trafficDiskBufferSizeInBytes(65_536L)
					.build(),
				Long.MAX_VALUE
			);
			final TrafficRecordingCaptureRequest captureRequest = TrafficRecordingCaptureRequest.builder()
				.content(TrafficRecordingContent.BODY)
				.sinceSessionSequenceId(0L)
				.sinceRecordSessionOffset(0)
				.build();
			assertThrows(
				IndexNotReady.class,
				() -> {
					try (final Stream<TrafficRecording> recordings = recorder.getRecordings(captureRequest)) {
						assertEquals(0L, recordings.count());
					}
				}
			);
			final StringBuilder payloadBuilder = new StringBuilder(6_000);
			for (int i = 0; i < 6_000; i++) {
				payloadBuilder.append((char) ('!' + (i * 31 + i / 89) % 90));
			}
			final String payload = payloadBuilder.toString();
			final UUID sessionId = UUIDUtil.randomUUID();
			recorder.createSession(sessionId, 1, OffsetDateTime.now());
			recorder.recordMutation(
				sessionId,
				OffsetDateTime.now(),
				new EntityUpsertMutation(
					Entities.PRODUCT, 1, EntityExistence.MUST_NOT_EXIST,
					new UpsertAssociatedDataMutation("payload", payload)
				),
				null
			);
			recorder.closeSession(sessionId, null);
			recorder.drainFinalizedSessionsToDisk();

			try (
				final Stream<TrafficRecording> recordings = recorder.getRecordings(captureRequest)
			) {
				final List<TrafficRecording> allRecordings = recordings.toList();
				assertEquals(3, allRecordings.size(), "The whole session must survive serialization and drain");
				final MutationContainer mutation = assertInstanceOf(MutationContainer.class, allRecordings.get(1));
				final EntityUpsertMutation upsert = assertInstanceOf(EntityUpsertMutation.class, mutation.mutation());
				final UpsertAssociatedDataMutation associatedData = assertInstanceOf(
					UpsertAssociatedDataMutation.class, upsert.getLocalMutations().getFirst()
				);
				assertEquals(payload, associatedData.getAssociatedDataValue());
			}
		} finally {
			FileUtils.deleteDirectory(work);
		}
	}

	@Test
	void shouldRecordAsLargeAsTheBufferItself() {
		final UUID sessionId = UUIDUtil.randomUUID();
		String[] veryLongString = new String[1024];
		for (int i = 0; i < 1024; i++) {
			StringBuilder singleString = new StringBuilder(512);
			for (int j = 32; j < 61; j++) {
				singleString.append(Character.valueOf((char)(32 + j % (126 - 32))));
			}
			veryLongString[i] = singleString.toString();
		}
		this.trafficRecorder.createSession(sessionId, 1, OffsetDateTime.now());
		this.trafficRecorder.recordMutation(
			sessionId,
			OffsetDateTime.now(),
			new EntityUpsertMutation(
				Entities.PRODUCT,
				1,
				EntityExistence.MUST_NOT_EXIST,
				new UpsertAssociatedDataMutation("a", veryLongString)
			),
			null
		);
		this.trafficRecorder.closeSession(sessionId, null);

		// wait for the data to be written to the disk
		waitUntilDataBecomeAvailable(sessionId, 10_000);

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(0L)
					.sinceRecordSessionOffset(0)
					.build()
			)
		) {
			final List<TrafficRecording> allRecordings = recordings.toList();

			assertEquals(3, allRecordings.size(), "Actual size: " + allRecordings.size());
			final MutationContainer mutation = (MutationContainer) allRecordings.get(1);
			final EntityUpsertMutation upsertMutation = (EntityUpsertMutation) mutation.mutation();
			final UpsertAssociatedDataMutation upsertAssociatedDataMutation = (UpsertAssociatedDataMutation) upsertMutation.getLocalMutations().getFirst();
			final String[] value = (String[]) upsertAssociatedDataMutation.getAssociatedDataValue();
			assertEquals(1024, value.length);
		}
	}

	@Test
	@DisplayName("Should drop an oversized finalized session on drain and return every memory block to the free pool")
	void shouldReturnMemoryBlocksWhenFinalizedSessionExceedsDiskBuffer() throws Exception {
		// dedicated recorder: memory buffer far larger than the disk buffer, so a session can be built up
		// in memory that can never fit into the disk ring buffer - appendSession then throws DATA_TOO_LARGE
		// during the drain. Long.MAX_VALUE flush interval disables the background drain so it can be
		// triggered (and its effect observed) deterministically.
		final Path work = getPathInTargetDirectory(UUID.randomUUID() + "/work");
		try (
			OffHeapTrafficRecorder recorder = newIsolatedRecorder(2_048, 65_536L, 2_048L, work)
		) {
			@SuppressWarnings("unchecked") final Collection<Integer> freeBlocks = (Collection<Integer>) readField(
				recorder, "freeBlocks");
			final int totalBlocks = freeBlocks.size();
			assertTrue(totalBlocks > 1, "Sanity: several memory blocks must be available");

			// build one session whose serialized form spans multiple memory blocks (> disk buffer size,
			// but comfortably < memory buffer size so it never trips the in-memory NO_SLOT_FREE path)
			final UUID sessionId = UUIDUtil.randomUUID();
			recorder.createSession(sessionId, 1, OffsetDateTime.now());
			final String[] largePayload = new String[256];
			for (int i = 0; i < largePayload.length; i++) {
				largePayload[i] = "traffic-recording-payload-chunk-" + i;
			}
			recorder.recordMutation(
				sessionId,
				OffsetDateTime.now(),
				new EntityUpsertMutation(
					Entities.PRODUCT, 1, EntityExistence.MUST_NOT_EXIST,
					new UpsertAssociatedDataMutation("payload", largePayload)
				),
				null
			);
			recorder.closeSession(sessionId, null);

			// the finalized session is queued and still holding its memory blocks (no auto-drain)
			assertTrue(freeBlocks.size() < totalBlocks, "The finalized session must still be holding memory blocks");
			final long droppedBefore = sumReasonCounters(recorder, "droppedSessionsByReason");
			final EnumMap<TrafficRecorderMissReason, Long> droppedBaseline = captureReasonBaseline(
				recorder, "droppedSessionsByReason");
			final EnumMap<TrafficRecorderMissReason, Long> missedBaseline = captureReasonBaseline(
				recorder, "missedRecordsByReason");

			// drain: the session is larger than the whole disk buffer, so it must be dropped - but every
			// one of its memory blocks must be returned to the free pool (no leak)
			recorder.drainFinalizedSessionsToDisk();

			assertEquals(
				totalBlocks, freeBlocks.size(),
				"All memory blocks of the dropped oversized session must be returned to the free pool"
			);
			assertEquals(
				droppedBefore + 1, sumReasonCounters(recorder, "droppedSessionsByReason"),
				"The oversized session must be counted as dropped");

			// the drop must be attributed to DISK_SHORTAGE specifically, not misclassified into another
			// bucket: exactly one dropped session and the whole session's record count missed under
			// DISK_SHORTAGE, with every other reason bucket left untouched
			for (final TrafficRecorderMissReason reason : TrafficRecorderMissReason.values()) {
				final long droppedDelta =
					readReasonCounter(recorder, "droppedSessionsByReason", reason) - droppedBaseline.get(reason);
				final long missedDelta =
					readReasonCounter(recorder, "missedRecordsByReason", reason) - missedBaseline.get(reason);
				if (reason == TrafficRecorderMissReason.DISK_SHORTAGE) {
					assertEquals(1L, droppedDelta, "the oversized session must be counted as dropped under DISK_SHORTAGE");
					assertTrue(
						missedDelta > 0L,
						"the dropped session's records must all be counted as missed under DISK_SHORTAGE");
				} else {
					assertEquals(0L, droppedDelta, "no session may be dropped under " + reason);
					assertEquals(0L, missedDelta, "no record may be missed under " + reason);
				}
			}

			// and no partial / torn session may have reached the disk buffer
			final DiskRingBuffer diskBuffer = (DiskRingBuffer) readField(recorder, "diskBuffer");
			@SuppressWarnings("unchecked") final Deque<SessionLocation> sessionLocations =
				(Deque<SessionLocation>) readField(diskBuffer, "sessionLocations");
			assertTrue(sessionLocations.isEmpty(), "No part of the oversized session may reach the disk buffer");
		} finally {
			FileUtils.deleteDirectory(work);
		}
	}

	@Test
	@DisplayName("Should drop a finalized session and return every memory block when a disk write fails mid-drain")
	void shouldReturnMemoryBlocksWhenDiskWriteFailsMidDrain() throws Exception {
		// dedicated recorder whose disk buffer is comfortably large enough to hold the session, so the drain
		// gets past appendSession and into the per-block append loop - where an injected disk I/O failure
		// (UnexpectedIOException) on the second block must not leak the session's remaining memory blocks.
		final Path work = getPathInTargetDirectory(UUID.randomUUID() + "/work");
		try (
			OffHeapTrafficRecorder recorder = newIsolatedRecorder(2_048, 32_768L, 65_536L, work)
		) {
			@SuppressWarnings("unchecked") final Collection<Integer> freeBlocks = (Collection<Integer>) readField(
				recorder, "freeBlocks");
			final int totalBlocks = freeBlocks.size();

			// build one session whose serialized form spans several memory blocks, so the drain calls
			// diskBuffer.append() more than once and the injected failure lands mid-session
			final UUID sessionId = UUIDUtil.randomUUID();
			recorder.createSession(sessionId, 1, OffsetDateTime.now());
			final String[] largePayload = new String[256];
			for (int i = 0; i < largePayload.length; i++) {
				largePayload[i] = "traffic-recording-payload-chunk-" + i;
			}
			recorder.recordMutation(
				sessionId,
				OffsetDateTime.now(),
				new EntityUpsertMutation(
					Entities.PRODUCT, 1, EntityExistence.MUST_NOT_EXIST,
					new UpsertAssociatedDataMutation("payload", largePayload)
				),
				null
			);
			recorder.closeSession(sessionId, null);

			// the finalized session is queued and still holding more than one memory block (no auto-drain)
			assertTrue(
				freeBlocks.size() < totalBlocks - 1, "Sanity: the finalized session must span more than one block");
			final long droppedBefore = sumReasonCounters(recorder, "droppedSessionsByReason");

			// swap in a disk buffer spy that fails the second per-block append with a disk I/O error, leaving
			// the remaining blocks unwritten - the exact path the plain MemoryNotAvailableException catch missed
			final DiskRingBuffer realDiskBuffer = (DiskRingBuffer) readField(recorder, "diskBuffer");
			final DiskRingBuffer spyDiskBuffer = Mockito.spy(realDiskBuffer);
			final AtomicInteger appendCalls = new AtomicInteger();
			// snapshot of the appended-byte counter taken at the instant of the failing append, so the test
			// can assert the failing block's bytes were never counted (only fully-written bytes count)
			final AtomicLong bytesAppendedBeforeFailingWrite = new AtomicLong(-1L);
			Mockito.doAnswer(invocation -> {
				if (appendCalls.incrementAndGet() == 2) {
					bytesAppendedBeforeFailingWrite.set(spyDiskBuffer.getBytesAppendedTotal());
					throw new UnexpectedIOException(
						"Injected disk write failure.", "Injected disk write failure.");
				}
				return invocation.callRealMethod();
			}).when(spyDiskBuffer).append(ArgumentMatchers.any());
			writeField(recorder, "diskBuffer", spyDiskBuffer);
			final EnumMap<TrafficRecorderMissReason, Long> droppedBaseline = captureReasonBaseline(
				recorder, "droppedSessionsByReason");
			final EnumMap<TrafficRecorderMissReason, Long> missedBaseline = captureReasonBaseline(
				recorder, "missedRecordsByReason");

			// drain: the second block write fails, so the session must be dropped - but every one of its
			// memory blocks (the one already written before the failure and all not-yet-written ones) must be
			// returned to the free pool, with no leak and no double-free
			recorder.drainFinalizedSessionsToDisk();

			assertTrue(appendCalls.get() >= 2, "The injected failure must have been reached on the second append");
			assertEquals(
				totalBlocks, freeBlocks.size(),
				"Every memory block of the failed session must be returned to the free pool (no leak, no double-free)"
			);
			assertEquals(
				droppedBefore + 1, sumReasonCounters(recorder, "droppedSessionsByReason"),
				"A session that fails to persist mid-drain must be counted as dropped exactly once"
			);

			// the failing append must throw before counting its bytes: the counter observed at the instant of
			// the failure must be unchanged after the aborted drain (the "count only fully-written bytes" contract)
			assertTrue(
				bytesAppendedBeforeFailingWrite.get() >= 0L,
				"The injected failure must have been reached, snapshotting the appended-byte counter"
			);
			assertEquals(
				bytesAppendedBeforeFailingWrite.get(), spyDiskBuffer.getBytesAppendedTotal(),
				"A mid-write failure must not advance the appended-byte counter beyond the last fully-written block"
			);

			// the drop must be attributed to IO_ERROR specifically, not misclassified into another bucket:
			// exactly one dropped session and the whole session's record count missed under IO_ERROR, with
			// every other reason bucket left untouched
			for (final TrafficRecorderMissReason reason : TrafficRecorderMissReason.values()) {
				final long droppedDelta =
					readReasonCounter(recorder, "droppedSessionsByReason", reason) - droppedBaseline.get(reason);
				final long missedDelta =
					readReasonCounter(recorder, "missedRecordsByReason", reason) - missedBaseline.get(reason);
				if (reason == TrafficRecorderMissReason.IO_ERROR) {
					assertEquals(1L, droppedDelta, "the mid-drain write failure must be counted as a drop under IO_ERROR");
					assertTrue(
						missedDelta > 0L,
						"the failed session's records must all be counted as missed under IO_ERROR");
				} else {
					assertEquals(0L, droppedDelta, "no session may be dropped under " + reason);
					assertEquals(0L, missedDelta, "no record may be missed under " + reason);
				}
			}
		} finally {
			FileUtils.deleteDirectory(work);
		}
	}

	@Test
	@DisplayName("Should return every memory block when a session is discarded because the in-memory buffer runs out")
	void shouldReturnMemoryBlocksWhenSessionDiscardedOnMemoryShortage() throws Exception {
		// dedicated recorder with a tiny memory buffer (2 blocks): a single large session exhausts it
		// mid-write, so prepareStorageBlock throws NO_SLOT_FREE and the session is discarded via
		// discardSession. This pins the (correct) behaviour that discardSession returns all acquired
		// blocks and never lets a partial session reach disk.
		final Path work = getPathInTargetDirectory(UUID.randomUUID() + "/work");
		try (
			OffHeapTrafficRecorder recorder = newIsolatedRecorder(2_048, 4_096L, 8_192L, work)
		) {
			@SuppressWarnings("unchecked") final Collection<Integer> freeBlocks = (Collection<Integer>) readField(
				recorder, "freeBlocks");
			final int totalBlocks = freeBlocks.size();
			final AtomicLong createdSessions = (AtomicLong) readField(recorder, "createdSessions");

			final UUID sessionId = UUIDUtil.randomUUID();
			recorder.createSession(sessionId, 1, OffsetDateTime.now());
			// a payload far larger than the 2-block (4 KiB) memory buffer forces NO_SLOT_FREE mid-write
			final String[] hugePayload = new String[512];
			for (int i = 0; i < hugePayload.length; i++) {
				hugePayload[i] = "traffic-recording-payload-chunk-" + i;
			}
			recorder.recordMutation(
				sessionId,
				OffsetDateTime.now(),
				new EntityUpsertMutation(
					Entities.PRODUCT, 1, EntityExistence.MUST_NOT_EXIST,
					new UpsertAssociatedDataMutation("payload", hugePayload)
				),
				null
			);

			// discardSession must have returned every acquired block to the free pool
			assertEquals(
				totalBlocks, freeBlocks.size(),
				"All memory blocks of the discarded session must be returned to the free pool"
			);
			// counters: the session was created (its start record fit) and then dropped on shortage - a
			// balanced create/drop pair, and its records are counted as missed
			assertEquals(1L, createdSessions.get(), "The session start record fit, so the session was created");
			assertEquals(
				1L, sumReasonCounters(recorder, "droppedSessionsByReason"),
				"The memory-shortage session must be counted as dropped exactly once");
			assertTrue(
				sumReasonCounters(recorder, "missedRecordsByReason") > 0,
				"The discarded session's records must be counted as missed");

			// nothing may have been drained to disk for a discarded (never finalized) session
			recorder.drainFinalizedSessionsToDisk();
			final DiskRingBuffer diskBuffer = (DiskRingBuffer) readField(recorder, "diskBuffer");
			@SuppressWarnings("unchecked") final Deque<SessionLocation> sessionLocations =
				(Deque<SessionLocation>) readField(diskBuffer, "sessionLocations");
			assertTrue(sessionLocations.isEmpty(), "A discarded session must never reach the disk buffer");
		} finally {
			FileUtils.deleteDirectory(work);
		}
	}

	@Test
	@DisplayName("Should attribute a discarded session's trailing records and close to the discard reason, not SAMPLING")
	void shouldAttributePostDiscardTrailingRecordsAndCloseToDiscardReason() throws Exception {
		// a session discarded mid-flight under memory shortage is removed from the tracked index; any records
		// that still arrive for it, and its eventual close, must be attributed to the real discard reason
		// (MEMORY_SHORTAGE) instead of the benign SAMPLING reason (regression guard for the post-discard leak).
		final Path work = getPathInTargetDirectory(UUID.randomUUID() + "/work");
		try (
			OffHeapTrafficRecorder recorder = newIsolatedRecorder(2_048, 4_096L, 8_192L, work)
		) {
			final UUID sessionId = UUIDUtil.randomUUID();
			recorder.createSession(sessionId, 1, OffsetDateTime.now());

			// force a MEMORY_SHORTAGE discard mid-session: a payload far larger than the 2-block buffer
			final String[] hugePayload = new String[512];
			for (int i = 0; i < hugePayload.length; i++) {
				hugePayload[i] = "traffic-recording-payload-chunk-" + i;
			}
			recorder.recordMutation(
				sessionId,
				OffsetDateTime.now(),
				new EntityUpsertMutation(
					Entities.PRODUCT, 1, EntityExistence.MUST_NOT_EXIST,
					new UpsertAssociatedDataMutation("payload", hugePayload)
				),
				null
			);
			assertEquals(
				1L, readReasonCounter(recorder, "droppedSessionsByReason", TrafficRecorderMissReason.MEMORY_SHORTAGE),
				"the mid-session shortage must drop the session under MEMORY_SHORTAGE");

			// baseline the miss counters AFTER the discard, so only the trailing activity is measured
			final EnumMap<TrafficRecorderMissReason, Long> missedBaseline =
				captureReasonBaseline(recorder, "missedRecordsByReason");

			// a record that still arrives for the already-discarded (removed) session
			recorder.recordMutation(
				sessionId,
				OffsetDateTime.now(),
				new EntityUpsertMutation(
					Entities.PRODUCT, 2, EntityExistence.MUST_NOT_EXIST,
					new UpsertAssociatedDataMutation("trailing", "value")
				),
				null
			);
			// and the eventual close of that discarded session
			recorder.closeSession(sessionId, null);

			final long memoryShortageDelta =
				readReasonCounter(recorder, "missedRecordsByReason", TrafficRecorderMissReason.MEMORY_SHORTAGE)
					- missedBaseline.get(TrafficRecorderMissReason.MEMORY_SHORTAGE);
			// the SAMPLING counter is also the sole miss term in computeCurrentSamplingRate()'s denominator,
			// so asserting it does not move for post-discard activity simultaneously proves that trailing
			// failure records can no longer inflate the computed sampling rate / over-admit under pressure
			final long samplingDelta =
				readReasonCounter(recorder, "missedRecordsByReason", TrafficRecorderMissReason.SAMPLING)
					- missedBaseline.get(TrafficRecorderMissReason.SAMPLING);

			assertEquals(
				2L, memoryShortageDelta,
				"the trailing record and the close of a memory-discarded session must both be booked under MEMORY_SHORTAGE");
			assertEquals(
				0L, samplingDelta,
				"post-discard trailing activity must not be misattributed to the benign SAMPLING reason");
		} finally {
			FileUtils.deleteDirectory(work);
		}
	}

	@Test
	@DisplayName("A sampling percentage of 0 records nothing - recording is disabled")
	void shouldRecordNothingWhenSamplingPercentageIsZero() throws Exception {
		// pins the intended semantics: 0% = record nothing (NOT "store everything" as an old javadoc claimed)
		final Path work = getPathInTargetDirectory(UUID.randomUUID() + "/work");
		try (
			OffHeapTrafficRecorder recorder = newIsolatedRecorder(2_048, 32_768L, 65_536L, 0, work)
		) {
			final AtomicLong createdSessions = (AtomicLong) readField(recorder, "createdSessions");

			final UUID sessionId = UUIDUtil.randomUUID();
			recorder.createSession(sessionId, 1, OffsetDateTime.now());
			recorder.closeSession(sessionId, null);

			assertEquals(0L, createdSessions.get(), "No session may be recorded when the sampling percentage is 0.");
			assertTrue(
				sumReasonCounters(recorder, "missedRecordsByReason") > 0,
				"Traffic must be counted as missed when the sampling percentage is 0.");

			// and nothing may reach disk
			recorder.drainFinalizedSessionsToDisk();
			final DiskRingBuffer diskBuffer = (DiskRingBuffer) readField(recorder, "diskBuffer");
			@SuppressWarnings("unchecked") final Deque<SessionLocation> sessionLocations =
				(Deque<SessionLocation>) readField(diskBuffer, "sessionLocations");
			assertTrue(
				sessionLocations.isEmpty(), "Nothing may reach the disk buffer when the sampling percentage is 0.");
		} finally {
			FileUtils.deleteDirectory(work);
		}
	}

	/**
	 * Builds a fully initialized, isolated {@link OffHeapTrafficRecorder} with the given block, memory and
	 * disk buffer sizes, a 100% sampling rate and a disabled background drain ({@code Long.MAX_VALUE} flush
	 * interval), writing into its own {@code work} directory. Callers own the returned recorder and must
	 * close it and delete {@code work} themselves.
	 */
	@Nonnull
	private static OffHeapTrafficRecorder newIsolatedRecorder(
		int blockSize, long memoryBytes, long diskBytes, @Nonnull Path work) {
		return newIsolatedRecorder(blockSize, memoryBytes, diskBytes, 100, work);
	}

	/**
	 * Same as {@link #newIsolatedRecorder(int, long, long, Path)} but with a configurable sampling percentage.
	 */
	@Nonnull
	private static OffHeapTrafficRecorder newIsolatedRecorder(
		int blockSize, long memoryBytes, long diskBytes, int samplingPercentage, @Nonnull Path work) {
		work.toFile().mkdirs();
		final OffHeapTrafficRecorder recorder = new OffHeapTrafficRecorder(blockSize);
		final StorageOptions storageOptions = StorageOptions.builder()
			.outputBufferSize(blockSize)
			.workDirectory(work)
			.build();
		recorder.init(
			TEST_CATALOG,
			new FileManagementService(storageOptions),
			new Scheduler(new ImmediateScheduledThreadPoolExecutor()),
			storageOptions,
			TrafficRecordingOptions.builder()
				.enabled(true)
				.trafficSamplingPercentage(samplingPercentage)
				.trafficMemoryBufferSizeInBytes(memoryBytes)
				.trafficDiskBufferSizeInBytes(diskBytes)
				.build(),
			Long.MAX_VALUE
		);
		return recorder;
	}

	@Disabled("This test fails to often in parallel suite. Needs to be executed manually as a standalone test.")
	@Test
	void shouldRecordDataInParallelAndQueryOnThem() throws InterruptedException {
		final CountDownLatch writeLatch = writeDataInParallel(5, 5, 200);
		final CountDownLatch readLatch = readDataInParallel(5, 5, 200);

		final long waitForDataStart = System.currentTimeMillis();
		waitUntilDataBecomeAvailable(25, 120_000);
		System.out.println("Data available in " + (System.currentTimeMillis() - waitForDataStart) + " ms.");

		final long waitForWriteThreadsStopStart = System.currentTimeMillis();
		assertTrue(writeLatch.await(1, TimeUnit.MINUTES), "Threads should have finished by now.");
		System.out.println("Waiting for write threads being finished in " + (System.currentTimeMillis() - waitForWriteThreadsStopStart) + " ms.");

		final long waitForReadThreadsStopStart = System.currentTimeMillis();
		assertTrue(readLatch.await(1, TimeUnit.MINUTES), "Threads should have finished by now.");
		System.out.println("Waiting for read threads being finished in " + (System.currentTimeMillis() - waitForReadThreadsStopStart) + " ms.");

		System.out.println("Average read duration: " + (this.duration.get() / this.counter.get()) + " ms.");

		try (
			final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(0L)
					.sinceRecordSessionOffset(0)
					.build()
			)
		) {
			final List<TrafficRecording> allRecordings = recordings.toList();

			assertTrue(allRecordings.size() > 120);
		}
	}

	private void warmUpEmptyIndex() {
		// initialize empty index
		assertThrows(
			IndexNotReady.class,
			() -> {
				//noinspection EmptyTryBlock
				try (
					final Stream<?> stream = this.trafficRecorder.getRecordings(
						TrafficRecordingCaptureRequest.builder()
							.content(TrafficRecordingContent.BODY)
							.sinceSessionSequenceId(0L)
							.sinceRecordSessionOffset(0)
							.build()
					)
				) {
					// deliberately no action, we're warming up
				}
			}
		);

		// check index is empty
		try (
			final Stream<TrafficRecording> stream = this.trafficRecorder.getRecordings(
				TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY)
					.sinceSessionSequenceId(0L)
					.sinceRecordSessionOffset(0)
					.build()
			)
		) {
			assertEquals(0L, stream.count());
		}
	}

	private void createLabeledQuery(@Nonnull UUID sessionId, @Nonnull Label... labels) {
		this.trafficRecorder.recordQuery(
			sessionId,
			"Some query",
			query(
				collection(Entities.PRODUCT),
				filterBy(entityPrimaryKeyInSet(1, 2, 3)),
				orderBy(entityPrimaryKeyNatural(OrderDirection.DESC)),
				require(entityFetchAll())
			),
			labels,
			OffsetDateTime.now(),
			15,
			456,
			12311,
			new int[]{1, 2, 3},
			null
		);
	}

	private void waitUntilDataBecomeAvailable(long sessionSequenceId, int waitMilliseconds) {
		final long start = System.currentTimeMillis();
		List<TrafficRecording> recordings = null;
		do {
			try (
				final Stream<TrafficRecording> stream = this.trafficRecorder.getRecordings(
					TrafficRecordingCaptureRequest.builder()
						.content(TrafficRecordingContent.BODY)
						.sinceSessionSequenceId(sessionSequenceId)
						.type(TrafficRecordingType.SESSION_CLOSE)
						.build()
				);
			) {
				recordings = stream.toList();
				break;
			} catch (IndexNotReady ignored) {
				// ignore and retry
			}
		} while (System.currentTimeMillis() - start < waitMilliseconds);

		if (recordings == null) {
			fail("Last recording was not written to the disk within the specified time limit.");
		}
	}

	private void waitUntilDataBecomeAvailable(UUID sessionId, int waitMilliseconds) {
		final long start = System.currentTimeMillis();
		List<TrafficRecording> recordings = null;
		do {
			try (
				final Stream<TrafficRecording> stream = this.trafficRecorder.getRecordings(
					TrafficRecordingCaptureRequest.builder()
						.content(TrafficRecordingContent.BODY)
						.sessionId(sessionId)
						.sinceSessionSequenceId(0L)
						.type(TrafficRecordingType.SESSION_CLOSE)
						.build()
				)
			) {
				recordings = stream.toList();
				if (!recordings.isEmpty()) {
					break;
				}
			} catch (IndexNotReady ignored) {
				// ignore and retry
			}
		} while (System.currentTimeMillis() - start < waitMilliseconds);

		if (recordings == null) {
			fail("Last recording was not written to the disk within the specified time limit.");
		}
	}

	@Nonnull
	private UUID writeBunchOfData(int sessionCount, int queryCountInSession) {
		UUID sessionId = null;
		for (int i = 0; i < sessionCount; i++) {
			sessionId = UUID.randomUUID();
			this.trafficRecorder.createSession(sessionId, 1, OffsetDateTime.now());
			for (int j = 0; j < queryCountInSession; j++) {
				this.trafficRecorder.recordQuery(
					sessionId,
					"Some query",
					query(
						collection(Entities.PRODUCT),
						filterBy(entityPrimaryKeyInSet(1, 2, 3)),
						orderBy(entityPrimaryKeyNatural(OrderDirection.DESC)),
						require(entityFetchAll())
					),
					new Label[]{
						label("a", "b"),
						label("c", "d")
					},
					OffsetDateTime.now(),
					15,
					456,
					12311,
					new int[]{1, 2, 3},
					null
				);
			}
			this.trafficRecorder.closeSession(sessionId, null);
			System.out.println("Session #" + (i + 1) + " " + sessionId + " closed.");
		}
		return Objects.requireNonNull(sessionId);
	}

	@Nonnull
	private CountDownLatch writeDataInParallel(int threadCount, int sessionsPerThread, int delayInMilliseconds) {
		final CountDownLatch latch = new CountDownLatch(threadCount);
		for (int thread = 0; thread < threadCount; thread++) {
			int finalThread = thread;
			final Thread theThread = new Thread(
				() -> {
					for (int sessionIndex = 0; sessionIndex < sessionsPerThread; sessionIndex++) {
						final UUID sessionId = UUID.randomUUID();
						this.trafficRecorder.createSession(sessionId, 1, OffsetDateTime.now());
						for (int queryIndex = 0; queryIndex < 5; queryIndex++) {
							this.trafficRecorder.recordQuery(
								sessionId,
								"Some query",
								query(
									collection(Entities.PRODUCT),
									filterBy(entityPrimaryKeyInSet(1, 2, 3)),
									orderBy(entityPrimaryKeyNatural(OrderDirection.DESC)),
									require(entityFetchAll())
								),
								new Label[]{
									label("a", "b"),
									label("c", "d")
								},
								OffsetDateTime.now(),
								15,
								456,
								12311,
								new int[]{1, 2, 3},
								null
							);
						}
						this.trafficRecorder.closeSession(sessionId, null);

						try {
							Thread.sleep(delayInMilliseconds);
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
						}
					}
					System.out.println("Thread #" + (finalThread + 1) + " finished.");
					latch.countDown();
				}
			);
			theThread.start();
		}
		return latch;
	}

	@Nonnull
	private CountDownLatch readDataInParallel(int threadCount, int sessionsPerThread, int delayInMilliseconds) {
		final CountDownLatch latch = new CountDownLatch(threadCount);
		for (int thread = 0; thread < threadCount; thread++) {
			int finalThread = thread;
			final Thread theThread = new Thread(
				() -> {
					long overallCount = 0;
					for (int sessionIndex = 0; sessionIndex < sessionsPerThread; sessionIndex++) {
						final long start = System.currentTimeMillis();
						try (
							final Stream<TrafficRecording> recordings = this.trafficRecorder.getRecordings(
								TrafficRecordingCaptureRequest.builder()
									.content(TrafficRecordingContent.BODY)
									.sinceSessionSequenceId(0L)
									.sinceRecordSessionOffset(0)
									.build()
							)
						) {
							overallCount += recordings
								.limit(50)
								.count();

							this.duration.addAndGet(System.currentTimeMillis() - start);
							this.counter.incrementAndGet();
						} catch (IndexNotReady ignored) {
							// ignore and retry
						}

						try {
							Thread.sleep(delayInMilliseconds);
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
						}
					}
					System.out.println("Thread #" + (finalThread + 1) + " finished (read " + overallCount + " records).");
					latch.countDown();
				}
			);
			theThread.start();
		}
		return latch;
	}

	private record TrafficRecordId(
		long sessionSequenceId,
		int recordSessionOffset
	) {
	}
}
