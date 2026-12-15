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

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Registration;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.esotericsoftware.kryo.serializers.DefaultSerializers.EnumSerializer;
import io.evitadb.api.query.filter.AttributeEquals;
import io.evitadb.api.requestResponse.trafficRecording.Label;
import io.evitadb.api.requestResponse.trafficRecording.QueryContainer;
import io.evitadb.api.requestResponse.trafficRecording.SessionStartContainer;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecording;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.store.checksum.Checksum;
import io.evitadb.store.entity.exception.StoredVersionNotSupportedException;
import io.evitadb.store.entity.serializer.SerialVersionBasedSerializer;
import io.evitadb.store.kryo.ObservableOutput;
import io.evitadb.store.offsetIndex.model.StorageRecord;
import io.evitadb.store.query.QuerySerializationKryoConfigurer;
import io.evitadb.store.query.serializer.filter.AttributeEqualsSerializer;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.store.traffic.serializer.SessionStartContainerSerializer;
import io.evitadb.store.wal.WalKryoConfigurer;
import io.evitadb.stream.RandomAccessFileInputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectStreamClass;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.attributeEquals;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.test.TestTags.SERIALIZATION;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.TRAFFIC_ENGINE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the version stamps and the format checks on exported traffic recordings.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Traffic recording format")
@Tag(STORAGE)
@Tag(SERIALIZATION)
@Tag(TRAFFIC_ENGINE)
class TrafficRecordingFormatTest {
	private static final long UNKNOWN_UID = 42L;
	private static final SessionStartContainer SESSION_START = new SessionStartContainer(
		new UUID(123456789L, 0), 0, 1L, OffsetDateTime.parse("2026-01-01T00:00:00Z")
	);

	/**
	 * Uses the same registrations and composition order as the recorder.
	 */
	@Nonnull
	private static Kryo createTrafficKryo() {
		return KryoFactory.createKryo(
			WalKryoConfigurer.INSTANCE.andThen(QuerySerializationKryoConfigurer.INSTANCE)
				.andThen(TrafficRecordingSerializationKryoConfigurer.INSTANCE)
		);
	}

	/**
	 * Checks each occupied ID, including any earlier registration of a type that also appears at a later ID.
	 */
	private static int assertVersionedRegistrations(@Nonnull Kryo kryo, int start, int end) {
		int count = 0;
		for (int id = start; id < end; id++) {
			final Registration registration = kryo.getClassResolver().getRegistration(id);
			if (registration != null) {
				count++;
				final Class<?> type = registration.getType();
				if (type.isEnum()) {
					assertInstanceOf(EnumSerializer.class, registration.getSerializer(), type.getName());
				} else {
					assertInstanceOf(
						SerialVersionBasedSerializer.class, registration.getSerializer(), type.getName()
					);
					final ObjectStreamClass descriptor = ObjectStreamClass.lookup(type);
					assertNotNull(descriptor, type.getName());
					assertNotEquals(0L, descriptor.getSerialVersionUID(), type.getName());
				}
			}
		}
		return count;
	}

	/**
	 * Checks a populated query range including its unstamped enum registrations.
	 */
	@Test
	@DisplayName("Versions every non-enum query registration")
	void shouldVersionQueryRegistrationsWhenComposedForTraffic() {
		final int count = assertVersionedRegistrations(createTrafficKryo(), 1000, 2000);
		assertTrue(count > 100, () -> "Expected more than 100 query registrations, found " + count);
	}

	/**
	 * Checks all eight recording container registrations.
	 */
	@Test
	@DisplayName("Versions every traffic container registration")
	void shouldVersionTrafficRegistrationsWhenComposedForTraffic() {
		assertEquals(8, assertVersionedRegistrations(createTrafficKryo(), 5000, 5100));
	}

	/**
	 * Pins the leading bytes of a constraint that typically appears inside a query.
	 */
	@Test
	@DisplayName("Writes the attributeEquals UID as a leading long")
	void shouldWriteLeadingUidWhenSerializingAttributeEquals() {
		final Kryo kryo = createTrafficKryo();
		try (final Output output = new Output(128)) {
			kryo.writeObject(output, attributeEquals("a", 1));
			try (final Input input = new Input(output.toBytes())) {
				assertEquals(ObjectStreamClass.lookup(AttributeEquals.class).getSerialVersionUID(), input.readLong());
			}
		}
	}

	/**
	 * Frames one container as a single-session recording in the layout the recorder exports: a lead descriptor
	 * followed by one storage record.
	 *
	 * @param directory directory to create the recording file in
	 * @param kryo      Kryo instance that writes the container
	 * @param container the only record of the session
	 * @return path to the written recording file
	 */
	@Nonnull
	private static Path writeRecording(
		@Nonnull Path directory,
		@Nonnull Kryo kryo,
		@Nonnull TrafficRecording container
	) throws IOException {
		final Path file = directory.resolve("recording");
		try (final ByteArrayOutputStream records = new ByteArrayOutputStream();
		     final ObservableOutput<ByteArrayOutputStream> framed =
			     new ObservableOutput<>(records, new byte[4_096], Checksum.NO_OP, null)) {
			final StorageRecord<TrafficRecording> record = new StorageRecord<>(
				framed, 0L, false, output -> {
					kryo.writeClassAndObject(output, container);
					return container;
				}
			);
			framed.flush();
			final ByteBuffer session = ByteBuffer.allocate(
				DiskRingBuffer.LEAD_DESCRIPTOR_BYTE_SIZE + record.fileLocation().recordLength()
			);
			session.putLong(1L).putInt(1).putInt(record.fileLocation().recordLength());
			session.put(records.toByteArray());
			Files.write(file, session.array());
		}
		return file;
	}

	/**
	 * Creates the recorder's Kryo with one registration replaced by a fixture that keeps its ID, so every other
	 * version stamp in the written recording stays real.
	 *
	 * @param type              type whose registration is replaced
	 * @param payloadSerializer real serializer that writes the payload behind the fixture stamp
	 * @param stamp             version stamp written before the payload, or `null` to write no stamp
	 * @return Kryo instance for writing a recording the reader must refuse
	 */
	@Nonnull
	private static <T> Kryo createFixtureKryo(
		@Nonnull Class<T> type,
		@Nonnull Serializer<T> payloadSerializer,
		@Nullable Long stamp
	) {
		final Kryo kryo = createTrafficKryo();
		kryo.register(type, new StampFixtureSerializer<>(payloadSerializer, stamp), kryo.getRegistration(type).getId());
		return kryo;
	}

	/**
	 * Opens a recording the reader must refuse and checks that the refusal names both possible origins of the
	 * unsupported format without suggesting damaged data.
	 *
	 * @param file recording file to open
	 * @return the version failure the refusal was translated from
	 */
	@Nonnull
	private static StoredVersionNotSupportedException assertRecordingRefused(@Nonnull Path file) throws IOException {
		try (final RandomAccessFileInputStream input =
			     new RandomAccessFileInputStream(new RandomAccessFile(file.toFile(), "r"))) {
			final EvitaInvalidUsageException exception = assertThrowsExactly(
				EvitaInvalidUsageException.class, () -> new InputStreamTrafficRecordReader(input)
			);
			final StoredVersionNotSupportedException cause =
				assertInstanceOf(StoredVersionNotSupportedException.class, exception.getCause());

			final String message = exception.getPublicMessage();
			assertEquals(message, exception.getPrivateMessage());
			assertTrue(
				message.contains("evitaDB 2026.3 or older, which did not version the traffic recording format")
			);
			assertTrue(message.contains("a newer evitaDB version whose format this version does not know"));
			assertTrue(message.contains(cause.getSerializedClass().getName()));
			assertTrue(message.contains(Long.toString(cause.getEncounteredVersion())));
			assertFalse(message.toLowerCase(Locale.ROOT).contains("corrupt"));
			assertFalse(message.toLowerCase(Locale.ROOT).contains("damaged"));
			return cause;
		}
	}

	/**
	 * Exercises the reader with unsupported formats written through the real frame APIs.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Opening an unsupported recording")
	class UnsupportedRecording {
		@TempDir Path tempDir;

		/**
		 * Exercises the unstamped payload layout.
		 */
		@Test
		@DisplayName("Refuses a session start without a UID")
		void shouldRefuseRecordingWhenContainerIsUnstamped() throws IOException {
			final Kryo fixtureKryo = createFixtureKryo(
				SessionStartContainer.class, new SessionStartContainerSerializer(), null
			);
			final Path file = writeRecording(this.tempDir, fixtureKryo, SESSION_START);

			final StoredVersionNotSupportedException cause = assertRecordingRefused(file);

			assertEquals(SessionStartContainer.class, cause.getSerializedClass());
			assertNotEquals(
				ObjectStreamClass.lookup(SessionStartContainer.class).getSerialVersionUID(),
				cause.getEncounteredVersion()
			);
		}

		/**
		 * Exercises a version stamp that has no registered reader.
		 */
		@Test
		@DisplayName("Refuses a session start with an unknown UID")
		void shouldRefuseRecordingWhenContainerUidIsUnknown() throws IOException {
			final Kryo fixtureKryo = createFixtureKryo(
				SessionStartContainer.class, new SessionStartContainerSerializer(), UNKNOWN_UID
			);
			final Path file = writeRecording(this.tempDir, fixtureKryo, SESSION_START);

			final StoredVersionNotSupportedException cause = assertRecordingRefused(file);

			assertEquals(SessionStartContainer.class, cause.getSerializedClass());
			assertEquals(UNKNOWN_UID, cause.getEncounteredVersion());
		}

		/**
		 * Keeps the container and query stamps real, so only the constraint nested in the query is unsupported.
		 */
		@Test
		@DisplayName("Refuses a query whose nested constraint has an unknown UID")
		void shouldRefuseRecordingWhenNestedConstraintUidIsUnknown() throws IOException {
			final QueryContainer container = new QueryContainer(
				SESSION_START.sessionId(), 1, "query",
				query(collection("product"), filterBy(attributeEquals("code", "abc"))),
				Label.EMPTY_LABELS, SESSION_START.created(), 1, 0, 0, 0, new int[0], null
			);
			final Kryo fixtureKryo = createFixtureKryo(
				AttributeEquals.class, new AttributeEqualsSerializer<>(), UNKNOWN_UID
			);
			final Path file = writeRecording(this.tempDir, fixtureKryo, container);

			final StoredVersionNotSupportedException cause = assertRecordingRefused(file);

			assertEquals(AttributeEquals.class, cause.getSerializedClass());
			assertEquals(UNKNOWN_UID, cause.getEncounteredVersion());
		}
	}

	/**
	 * Exercises the reader with a recording stamped by the current format.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Opening a current recording")
	class CurrentRecording {
		@TempDir Path tempDir;

		/**
		 * Shows that the hand-built framing is readable, so the refusals fail on the stamp and not on the frame.
		 */
		@Test
		@DisplayName("Reads a session start stamped with the current UID")
		void shouldReadRecordingWhenContainerCarriesCurrentUid() throws IOException {
			final Path file = writeRecording(this.tempDir, createTrafficKryo(), SESSION_START);

			final List<TrafficRecording> recordings;
			try (final RandomAccessFileInputStream input =
				     new RandomAccessFileInputStream(new RandomAccessFile(file.toFile(), "r"));
			     final InputStreamTrafficRecordReader reader = new InputStreamTrafficRecordReader(input);
			     final Stream<TrafficRecording> stream =
				     reader.getRecordings(TrafficRecordingCaptureRequest.builder().build())) {
				recordings = stream.toList();
			}

			assertEquals(
				List.of(
					new SessionStartContainer(
						1L, SESSION_START.sessionId(), 0, 1, SESSION_START.catalogVersion(), SESSION_START.created()
					)
				),
				recordings
			);
		}
	}

	/**
	 * Writes a real payload behind an absent or deliberately unsupported version stamp.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private static class StampFixtureSerializer<T> extends Serializer<T> {
		private final Serializer<T> payloadSerializer;
		@Nullable private final Long stamp;

		/**
		 * Selects the real payload serializer and the stamp to write or omit in front of its output.
		 */
		private StampFixtureSerializer(@Nonnull Serializer<T> payloadSerializer, @Nullable Long stamp) {
			this.payloadSerializer = payloadSerializer;
			this.stamp = stamp;
		}

		/**
		 * Writes the fixture stamp when present and delegates the payload to the real serializer.
		 */
		@Override
		public void write(@Nonnull Kryo kryo, @Nonnull Output output, @Nonnull T object) {
			if (this.stamp != null) {
				output.writeLong(this.stamp);
			}
			this.payloadSerializer.write(kryo, output, object);
		}

		/**
		 * The fixture serializer is only used to write the test recording.
		 */
		@Nonnull
		@Override
		public T read(@Nonnull Kryo kryo, @Nonnull Input input, @Nonnull Class<? extends T> type) {
			throw new UnsupportedOperationException();
		}
	}
}
