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

package io.evitadb.core.metric.event.query;

import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.OBSERVABILITY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the classification event independently of the query plan. */
@DisplayName("Query text-match classification event")
@Tag(ENGINE)
@Tag(OBSERVABILITY)
@Tag(FULLTEXT)
@Isolated
class TextMatchClassifiedEventTest {
	/** Output directory of the event recording. */
	@TempDir Path recordingDirectory;

	/** The cached event type follows subscriptions and JFR stores the assigned label. */
	@Test
	@DisplayName("Detects a live subscription and records the assigned classification")
	void shouldDetectSubscriptionAndRecordAssignedClassification() throws IOException {
		assertFalse(TextMatchClassifiedEvent.isRecordingEnabled());
		final Path recordingFile = this.recordingDirectory.resolve("text-match.jfr");
		try (final Recording recording = new Recording()) {
			recording.enable(TextMatchClassifiedEvent.class);
			recording.start();
			assertTrue(TextMatchClassifiedEvent.isRecordingEnabled());

			new TextMatchClassifiedEvent("testCatalog", "UnclassifiedItem").commit();
			final TextMatchClassifiedEvent event = new TextMatchClassifiedEvent("testCatalog", "Item");
			event.classify("matched");
			event.commit();

			recording.stop();
			assertFalse(TextMatchClassifiedEvent.isRecordingEnabled());
			recording.dump(recordingFile);
		}
		final List<RecordedEvent> events = RecordingFile.readAllEvents(recordingFile).stream()
			.filter(it -> it.getEventType().getName().equals("io.evitadb.query.TextMatchClassified"))
			.toList();
		assertEquals(2, events.size());
		final RecordedEvent classified = events.stream()
			.filter(it -> "Item".equals(it.getString("entityType")))
			.findFirst().orElseThrow();
		assertEquals("testCatalog", classified.getString("catalogName"));
		assertEquals("matched", classified.getString("textMatch"));
		final RecordedEvent unclassified = events.stream()
			.filter(it -> "UnclassifiedItem".equals(it.getString("entityType")))
			.findFirst().orElseThrow();
		assertNull(unclassified.getString("textMatch"));
	}

	/** Flight Recorder support is fixed at JVM start, so only a child JVM can run without it. */
	@Test
	@DisplayName("Reports no subscription when the JVM has no Flight Recorder")
	void shouldReportNoSubscriptionWhenFlightRecorderIsUnavailable() throws IOException, InterruptedException {
		assertProbeSucceeds("-Djfr.unsupported.vm=true", "unsupported");
	}

	/** A JVM started with the recorder off still starts it on demand, and the probe must follow that recording. */
	@Test
	@DisplayName("Detects a subscription that starts the recorder after the probe was first used")
	void shouldDetectSubscriptionWhenRecorderStartsLater() throws IOException, InterruptedException {
		assertProbeSucceeds("-XX:-FlightRecorder", "subscribe");
	}

	/**
	 * Runs {@link SubscriptionProbe} in a child JVM without the test JVM's agents and expects exit code 0.
	 * @param jvmOption the option that sets up Flight Recorder in the child
	 * @param mode the probe mode passed as the only program argument
	 */
	private void assertProbeSucceeds(@Nonnull String jvmOption, @Nonnull String mode)
		throws IOException, InterruptedException {
		final Path output = this.recordingDirectory.resolve(mode + ".log");
		final Process process = new ProcessBuilder(
			Path.of(System.getProperty("java.home"), "bin", "java").toString(),
			jvmOption,
			"-cp", System.getProperty("java.class.path"),
			SubscriptionProbe.class.getName(),
			mode
		).redirectErrorStream(true).redirectOutput(output.toFile()).start();
		try {
			assertTrue(process.waitFor(60, TimeUnit.SECONDS), "The probe JVM did not exit in time.");
			assertEquals(0, process.exitValue(), () -> readOutput(output));
		} finally {
			process.destroyForcibly();
		}
	}

	/**
	 * Reads the child JVM's combined output for a failure message.
	 * @param output file the child JVM wrote to
	 * @return the output, or the reason it could not be read
	 */
	@Nonnull
	private static String readOutput(@Nonnull Path output) {
		try {
			return Files.readString(output);
		} catch (IOException ex) {
			return "Probe output unavailable: " + ex.getMessage();
		}
	}

	/** Entry point of the child JVM; its exit code carries the probe result. */
	static final class SubscriptionProbe {
		/**
		 * Exits with 0 when the probe behaves as expected and 2 otherwise; an exception exits with 1.
		 * In mode `unsupported` no subscription may be reported. In mode `subscribe` none may be reported before a
		 * recording of the event starts, and one must be reported while it runs.
		 * @param args the mode as the only element
		 */
		public static void main(String[] args) {
			final boolean before = TextMatchClassifiedEvent.isRecordingEnabled();
			boolean expected = !before;
			if ("subscribe".equals(args[0])) {
				try (final Recording recording = new Recording()) {
					recording.enable(TextMatchClassifiedEvent.class);
					recording.start();
					expected = expected && TextMatchClassifiedEvent.isRecordingEnabled();
				}
			}
			System.exit(expected ? 0 : 2);
		}
	}
}
