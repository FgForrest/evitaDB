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

package io.evitadb.core.cdc;

import io.evitadb.api.CatalogContract;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.ChangeDataCaptureOptions;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureCriteria;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCapture;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCaptureCriteria;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCaptureRequest;
import io.evitadb.api.requestResponse.cdc.SystemCaptureArea;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.metric.event.system.RingBufferStatisticsEvent;
import io.evitadb.dataType.ContainerType;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.ENGINE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that the change capture shared publishers keep in their ring buffers what their subscribers still need,
 * and that no fill moves a subscriber's place in that bookkeeping past captures it has not been given.
 *
 * Each shared publisher counts its subscribers per version and trims the ring buffer up to the lowest version any of
 * them still needs. Trimming too much sends a subscriber to the write-ahead log for captures the ring buffer could have
 * served - nothing is lost, the log holds them too, but every such fill reads the disk. Every test below runs a real
 * engine through the public registration API and tells the two sources apart either by the ring buffer statistics an
 * operator sees or by identity: the ring buffer hands every subscriber the very capture instance it holds, while a
 * read of the log builds new ones.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Change capture shared publishers trimming their ring buffers")
@Tag(ENGINE)
@Tag(CDC)
class ChangeCapturePublisherTrimmingTest implements EvitaTestSupport {
	/**
	 * Captures a catalog shared publisher keeps in memory - more than the catalog tests ever commit, so that nothing
	 * leaves its ring buffer by overflowing and only trimming can remove a capture.
	 */
	private static final int CATALOG_RECENT_EVENTS_CACHE_LIMIT = 64;
	/**
	 * Captures buffered per catalog subscriber - more than the catalog tests ever commit, so that a fill is never cut
	 * short by a full queue.
	 */
	private static final int CATALOG_SUBSCRIBER_BUFFER_SIZE = 64;
	/**
	 * Captures the system shared publisher keeps in memory - a few engine transactions, so that the ring buffer wraps
	 * around its array several times while the test runs.
	 */
	private static final int SYSTEM_RECENT_EVENTS_CACHE_LIMIT = 6;
	/**
	 * Captures buffered per system subscriber - one, so that every fill with more than one capture ahead of the
	 * subscriber is cut short by the full queue.
	 */
	private static final int SYSTEM_SUBSCRIBER_BUFFER_SIZE = 1;
	/**
	 * Engine transactions the system test commits, enough for the ring buffer to wrap around several times.
	 */
	private static final int ENGINE_TRANSACTION_COUNT = 12;
	/**
	 * Upper bound of every wait for a signal. A positive wait returns as soon as the signal arrives.
	 */
	private static final long AWAIT_TIMEOUT_SECONDS = 30L;

	/**
	 * Storage, work and export directories of the engine, unique to each test and removed after it.
	 */
	private TestPaths paths;
	/**
	 * The engine under test, booted by each test with the change capture buffers it needs and closed after it.
	 */
	private Evita evita;
	/**
	 * Name of the catalog the catalog tests write to - unique, because the flight recorder also captures the ring
	 * buffers of the engines other test classes run in this JVM at the same time, and their catalogs are named alike.
	 */
	private String catalogName;
	/**
	 * Number of flight recordings written so far, used to give each its own file.
	 */
	private int recordingCount;

	/**
	 * Creates a request for the entity-level product captures from the next version on.
	 *
	 * @return the request
	 */
	@Nonnull
	private static ChangeCatalogCaptureRequest productRequest() {
		return ChangeCatalogCaptureRequest.builder()
			.content(ChangeCaptureContent.BODY)
			.criteria(
				ChangeCatalogCaptureCriteria.builder()
					.dataArea(site -> site.entityType(Entities.PRODUCT).containerType(ContainerType.ENTITY))
					.build()
			)
			.build();
	}

	/**
	 * Returns the distinct versions of the passed captures, in delivery order.
	 *
	 * @param captures the captures
	 * @return the versions the captures belong to
	 */
	@Nonnull
	private static List<Long> versionsOf(@Nonnull List<ChangeCatalogCapture> captures) {
		return captures.stream().map(ChangeCatalogCapture::version).distinct().toList();
	}

	/**
	 * Returns the position of each of the passed captures in the stream, as `version/index`, in delivery order.
	 *
	 * @param captures      the captures
	 * @param versionOf     extracts the version of a capture
	 * @param indexOf       extracts the index of a capture within its version
	 * @param <T>           type of the capture
	 * @return the positions of the captures
	 */
	@Nonnull
	private static <T> List<String> positionsOf(
		@Nonnull List<T> captures,
		@Nonnull Function<T, Long> versionOf,
		@Nonnull Function<T, Integer> indexOf
	) {
		return captures.stream().map(it -> versionOf.apply(it) + "/" + indexOf.apply(it)).toList();
	}

	/**
	 * Returns whether the passed captures end with the last capture of the passed engine version. A version opens with
	 * the capture of its transaction mutation at index 0, which announces how many mutation captures follow it, and
	 * a subscriber receives them in index order - so the version is whole once the capture at that index arrived.
	 *
	 * @param captures the captures received so far, in delivery order, with their bodies
	 * @param version  the engine version
	 * @return true when the last of the captures is the last capture of the version
	 */
	private static boolean endsWithWholeVersion(@Nonnull List<ChangeSystemCapture> captures, long version) {
		if (captures.isEmpty() || captures.getLast().version() != version) {
			return false;
		}
		for (final ChangeSystemCapture capture : captures) {
			if (capture.version() == version && capture.body() instanceof TransactionMutation transaction) {
				return captures.getLast().index() == transaction.getMutationCount();
			}
		}
		return false;
	}

	@BeforeEach
	void setUp() throws IOException {
		this.paths = createTestPaths(ChangeCapturePublisherTrimmingTest.class.getSimpleName());
		this.catalogName = TEST_CATALOG + "_" + UUID.randomUUID().toString().replace("-", "");
		Files.createDirectories(this.paths.storage());
		Files.createDirectories(this.paths.work());
	}

	@AfterEach
	void tearDown() {
		if (this.evita != null && this.evita.isActive()) {
			this.evita.close();
		}
		cleanupTestPaths(this.paths);
	}

	@Test
	@DisplayName("should serve subscribers at the head of the stream from the ring buffer")
	void shouldServeSubscribersAtTheHeadOfTheStreamFromTheRingBuffer() throws Exception {
		startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
		commitProduct(1);

		final AwaitableCaptureSubscriber<ChangeCatalogCapture> firstSubscriber = AwaitableCaptureSubscriber.unbounded();
		final ChangeCatalogCapturePublisher firstPublisher = registerProducts();
		firstPublisher.subscribe(firstSubscriber);
		final AwaitableCaptureSubscriber<ChangeCatalogCapture> secondSubscriber =
			AwaitableCaptureSubscriber.unbounded();
		registerProducts().subscribe(secondSubscriber);

		// one transaction at a time, each delivered to both subscribers before the next is committed - so every fill
		// of a version, and every trim it ends with, is over before the captures of the next version are offered
		for (int primaryKey = 2; primaryKey <= 6; primaryKey++) {
			final long version = commitProduct(primaryKey);
			assertTrue(
				firstSubscriber.awaitUntil(
					items -> versionsOf(items).contains(version), AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS
				),
				"The first subscriber did not receive version " + version + "."
			);
			assertTrue(
				secondSubscriber.awaitUntil(
					items -> versionsOf(items).contains(version), AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS
				),
				"The second subscriber did not receive version " + version + "."
			);
		}

		final List<ChangeCatalogCapture> firstCaptures = firstSubscriber.getItems();
		final List<ChangeCatalogCapture> secondCaptures = secondSubscriber.getItems();
		assertEquals(firstCaptures.size(), secondCaptures.size());
		final int delivered = firstCaptures.size() + secondCaptures.size();
		final long copied = itemsCopiedBy(firstPublisher.getSharedPublisher());
		assertEquals(
			delivered, copied,
			"Every capture the two subscribers received was in the ring buffer when they asked for it, so the ring " +
				"buffer should have copied all " + delivered + " of them - it copied " + copied + ", and the rest " +
				"were read from the write-ahead log."
		);
		for (int i = 0; i < firstCaptures.size(); i++) {
			assertSame(
				firstCaptures.get(i), secondCaptures.get(i),
				"Both subscribers were at the head of the stream when version " + firstCaptures.get(i).version() +
					" was committed, so its capture was in the ring buffer for both of them - yet at least one of " +
					"them read it from the write-ahead log. The ring buffer was trimmed past the version they were " +
					"waiting for before its captures were offered."
			);
		}
	}

	/**
	 * Verifies that the parked subscriber can read from the ring after the lagging subscriber leaves.
	 *
	 * @throws Exception if the catalog setup, commits, or subscriber waits fail
	 */
	@Test
	@DisplayName("should keep serving a parked subscriber from the ring buffer when the subscriber behind it leaves")
	void shouldServeParkedSubscriberFromTheRingBufferWhenTheSubscriberBehindItLeaves() throws Exception {
		assertParkedSubscriberServedFromTheRingBuffer(false);
	}

	/**
	 * Verifies that the parked subscriber can read from the ring after another fill trims to its version.
	 *
	 * @throws Exception if the catalog setup, commits, or subscriber waits fail
	 */
	@Test
	@DisplayName("should keep serving a parked subscriber from the ring buffer when a fill trims up to its version")
	void shouldServeParkedSubscriberFromTheRingBufferWhenAnotherFillTrimsUpToItsVersion() throws Exception {
		assertParkedSubscriberServedFromTheRingBuffer(true);
	}

	/**
	 * Parks a subscriber between a lagging one and one at the head of the stream, lets the lagging one leave, and
	 * checks that the capture published while the parked subscriber was not asking is served to it from the ring
	 * buffer.
	 *
	 * The parked subscriber has examined every version up to the one before the owed capture, so the version it is
	 * counted at is the owed capture's - whose first capture is not at index 0, because the transaction mutation there
	 * does not match the criteria.
	 *
	 * @param wakeHeadSubscriber whether the observer's cleaner runs after the lagging subscriber left
	 * @throws Exception if the catalog setup, commits, or subscriber waits fail
	 */
	private void assertParkedSubscriberServedFromTheRingBuffer(boolean wakeHeadSubscriber) throws Exception {
		startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
		commitProduct(1);

		final AwaitableCaptureSubscriber<ChangeCatalogCapture> headSubscriber = AwaitableCaptureSubscriber.unbounded();
		final ChangeCatalogCapturePublisher headPublisher = registerProducts();
		headPublisher.subscribe(headSubscriber);
		// the lowest subscriber: it takes a single capture and stops asking
		final AwaitableCaptureSubscriber<ChangeCatalogCapture> laggingSubscriber = new AwaitableCaptureSubscriber<>(1L);
		final ChangeCatalogCapturePublisher laggingPublisher = registerProducts();
		laggingPublisher.subscribe(laggingSubscriber);
		final List<Long> earlyVersions = commitProducts(2, 3);
		assertTrue(
			headSubscriber.awaitUntil(
				items -> versionsOf(items).equals(earlyVersions), AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS
			),
			"The subscriber at the head of the stream did not receive " + earlyVersions + "."
		);
		assertTrue(
			laggingSubscriber.awaitUntil(items -> items.size() == 1, AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS),
			"The lagging subscriber did not receive the single capture it asked for."
		);

		// joins at the head, takes the next capture and stops asking - parked between the other two
		final AwaitableCaptureSubscriber<ChangeCatalogCapture> parkedSubscriber = new AwaitableCaptureSubscriber<>(1L);
		final ChangeCatalogCapturePublisher parkedPublisher = registerProducts();
		parkedPublisher.subscribe(parkedSubscriber);
		final long parkedVersion = commitProduct(4);
		assertTrue(
			parkedSubscriber.awaitUntil(
				items -> versionsOf(items).equals(List.of(parkedVersion)), AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS
			),
			"The parked subscriber did not receive the capture of version " + parkedVersion + "."
		);
		// published after the parked subscriber stopped asking - the ring buffer holds it until it asks again
		final long owedVersion = commitProduct(5);
		assertTrue(
			headSubscriber.awaitUntil(
				items -> versionsOf(items).contains(owedVersion), AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS
			),
			"The subscriber at the head of the stream did not receive version " + owedVersion + "."
		);

		laggingPublisher.close();
		if (wakeHeadSubscriber) {
			// the observer's periodic cleaner - in production it runs every minute - wakes the subscriber at the head,
			// and its fill, which finds nothing new, trims the ring buffer up to the oldest version still counted:
			// the parked subscriber's
			changeObserver().cleanInactivePublishers();
		}

		parkedSubscriber.request(1L);
		assertTrue(
			parkedSubscriber.awaitUntil(items -> items.size() == 2, AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS),
			"The parked subscriber did not receive the capture of version " + owedVersion + " it asked for."
		);
		assertNull(parkedSubscriber.getError());
		final ChangeCatalogCapture fromHead = headSubscriber.getItems().stream()
			.filter(it -> it.version() == owedVersion)
			.findFirst()
			.orElseThrow();
		final ChangeCatalogCapture fromParked = parkedSubscriber.getItems().getLast();
		assertEquals(owedVersion, fromParked.version());
		assertSame(
			fromHead, fromParked,
			"The capture of version " + owedVersion + " was still in the ring buffer when the parked subscriber " +
				"asked for it, but it was read from the write-ahead log - the ring buffer was trimmed past the " +
				"position the parked subscriber continues from."
		);
	}

	/**
	 * Returns the change observer of the live catalog, which runs the periodic cleanup of its shared publishers.
	 *
	 * @return the change observer
	 */
	@Nonnull
	private CatalogChangeObserver changeObserver() {
		return assertInstanceOf(
			CatalogChangeObserver.class, liveCatalog().getTransactionManager().getChangeObserver()
		);
	}

	@Test
	@DisplayName("should serve an engine subscriber from the ring buffer when a full queue cuts its copies short")
	void shouldServeEngineSubscriberFromTheRingBufferWhenAFullQueueCutsItsCopiesShort() throws Exception {
		startEvita(SYSTEM_RECENT_EVENTS_CACHE_LIMIT, SYSTEM_SUBSCRIBER_BUFFER_SIZE);
		final long sinceVersion = this.evita.getEngineState().version() + 1;

		final AwaitableCaptureSubscriber<ChangeSystemCapture> headSubscriber = AwaitableCaptureSubscriber.unbounded();
		// asks for engine mutations explicitly, so its captures pass through the per-subscriber filter of the
		// shared publisher on their way to its queue
		final AwaitableCaptureSubscriber<ChangeSystemCapture> engineSubscriber = new AwaitableCaptureSubscriber<>(0L);
		try (
			final ChangeCapturePublisher<ChangeSystemCapture> headPublisher = this.evita.registerSystemChangeCapture(
				new ChangeSystemCaptureRequest(sinceVersion, 0, null, ChangeCaptureContent.BODY)
			);
			final ChangeCapturePublisher<ChangeSystemCapture> enginePublisher = this.evita.registerSystemChangeCapture(
				new ChangeSystemCaptureRequest(
					sinceVersion, 0,
					new ChangeSystemCaptureCriteria[]{new ChangeSystemCaptureCriteria(SystemCaptureArea.ENGINE)},
					ChangeCaptureContent.BODY
				)
			)
		) {
			headPublisher.subscribe(headSubscriber);
			enginePublisher.subscribe(engineSubscriber);

			long requested = 0L;
			for (int i = 0; i < ENGINE_TRANSACTION_COUNT; i++) {
				final int capturesBefore = headSubscriber.getItems().size();
				this.evita.defineCatalog(TEST_CATALOG + "_" + i);
				final long version = this.evita.getEngineState().version();
				// the single-capture queue hands the captures of a version over one fill at a time, possibly on
				// another thread, so the count below waits for the last of them - a count taken after the first
				// would set a demand the engine subscriber could more than satisfy
				assertTrue(
					headSubscriber.awaitUntil(
						items -> endsWithWholeVersion(items, version), AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS
					),
					"The subscriber at the head of the stream did not receive the whole engine version " + version +
						"."
				);
				final int capturesOfVersion = headSubscriber.getItems().size() - capturesBefore;
				assertTrue(
					capturesOfVersion <= 2,
					"Engine version " + version + " produced " + capturesOfVersion + " captures - the ring buffer is " +
						"sized for at most two per engine transaction, so the subscriber below would fall out of it."
				);
				// alternately one capture fewer and one more than the version brought, so the subscriber trails the
				// head by up to three captures and its single-capture queue cuts every fill short at a different
				// place of the wrapping ring buffer
				final long demand = i % 2 == 0 ? Math.max(1, capturesOfVersion - 1) : capturesOfVersion + 1;
				requested += demand;
				final int expectedCount = (int) Math.min(requested, headSubscriber.getItems().size());
				engineSubscriber.request(demand);
				assertTrue(
					engineSubscriber.awaitUntil(
						items -> items.size() == expectedCount, AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS
					),
					"The engine subscriber received " + engineSubscriber.getItems().size() + " captures instead of " +
						expectedCount + "."
				);
			}
			engineSubscriber.request(Long.MAX_VALUE);
			final int headCount = headSubscriber.getItems().size();
			assertTrue(
				engineSubscriber.awaitUntil(
					items -> items.size() == headCount, AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS
				),
				"The engine subscriber did not catch up with the subscriber at the head of the stream."
			);
		}

		assertNull(engineSubscriber.getError());
		final List<ChangeSystemCapture> headCaptures = headSubscriber.getItems();
		final List<ChangeSystemCapture> engineCaptures = engineSubscriber.getItems();
		assertEquals(
			positionsOf(headCaptures, ChangeSystemCapture::version, ChangeSystemCapture::index),
			positionsOf(engineCaptures, ChangeSystemCapture::version, ChangeSystemCapture::index),
			"A subscriber asking for every engine mutation must receive every one of them, once and in order."
		);
		for (int i = 0; i < headCaptures.size(); i++) {
			assertSame(
				headCaptures.get(i), engineCaptures.get(i),
				"The capture at " + engineCaptures.get(i).version() + "/" + engineCaptures.get(i).index() + " never " +
					"left the ring buffer, but the engine subscriber was served it from the write-ahead log - the " +
					"ring buffer was trimmed past a capture the subscriber had not received yet."
			);
		}
	}

	/**
	 * Boots the engine with the passed change capture buffers and a catalog holding the product entity type, already
	 * alive.
	 *
	 * @param recentEventsCacheLimit captures each shared publisher keeps in memory
	 * @param subscriberBufferSize   captures buffered per subscriber
	 */
	private void startEvita(int recentEventsCacheLimit, int subscriberBufferSize) {
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths)
				.server(
					ServerOptions.builder()
						.changeDataCapture(
							ChangeDataCaptureOptions.builder()
								.recentEventsCacheLimit(recentEventsCacheLimit)
								.subscriberBufferSize(subscriberBufferSize)
								.build()
						)
						.build()
				)
				.build()
		);
		this.evita.waitUntilFullyInitialized();
		this.evita.defineCatalog(this.catalogName);
		this.evita.updateCatalog(
			this.catalogName,
			session -> {
				session.defineEntitySchema(Entities.PRODUCT)
					.withoutGeneratedPrimaryKey()
					.updateVia(session);
				session.goLiveAndClose();
			}
		);
	}

	/**
	 * Commits one transaction upserting a single product and waits until it is visible.
	 *
	 * @param primaryKey the primary key of the product
	 * @return the catalog version the transaction produced
	 */
	private long commitProduct(int primaryKey) {
		this.evita.updateCatalog(
			this.catalogName,
			session -> {
				session.upsertEntity(session.createNewEntity(Entities.PRODUCT, primaryKey));
			},
			CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
		);
		return liveCatalog().getVersion();
	}

	/**
	 * Commits one transaction per product with primary keys in the passed inclusive range.
	 *
	 * @param fromKey the first primary key
	 * @param toKey   the last primary key
	 * @return the catalog versions the transactions produced, in commit order
	 */
	@Nonnull
	private List<Long> commitProducts(int fromKey, int toKey) {
		final List<Long> versions = new ArrayList<>(toKey - fromKey + 1);
		for (int primaryKey = fromKey; primaryKey <= toKey; primaryKey++) {
			versions.add(commitProduct(primaryKey));
		}
		return versions;
	}

	/**
	 * Registers a publisher of the entity-level product captures from the next version on, in a session that is
	 * closed right away.
	 *
	 * @return the publisher to subscribe to
	 */
	@Nonnull
	private ChangeCatalogCapturePublisher registerProducts() {
		final ChangeCapturePublisher<ChangeCatalogCapture> publisher = this.evita.queryCatalog(
			this.catalogName,
			session -> {
				return session.registerChangeCatalogCapture(productRequest());
			}
		);
		return assertInstanceOf(ChangeCatalogCapturePublisher.class, publisher);
	}

	/**
	 * Returns the catalog instance currently in the live view.
	 *
	 * @return the live catalog
	 */
	@Nonnull
	private Catalog liveCatalog() {
		final CatalogContract catalog = this.evita.getCatalogInstance(this.catalogName).orElseThrow();
		return assertInstanceOf(Catalog.class, catalog);
	}

	/**
	 * Reads the number of captures the ring buffer of the passed publisher has copied to subscribers since it was
	 * created, as the ring buffer statistics event reports it to an operator.
	 *
	 * Starting and stopping a recording also runs the engines' periodic statistics hooks, which emit the same event for
	 * every ring buffer of every engine in this JVM - other test classes run at the same time. The events are
	 * therefore told apart by the catalog name, which is unique to this test, and every event of this ring buffer
	 * must report the same number, because nothing writes to the catalog while the recording runs.
	 *
	 * @param publisher the shared publisher whose ring buffer to inspect
	 * @return the number of captures the ring buffer has copied
	 * @throws IOException if the recording cannot be written or read back
	 */
	private long itemsCopiedBy(@Nonnull ChangeCatalogCaptureSharedPublisher publisher) throws IOException {
		final Path recordingFile = this.paths.work().resolve("ring-buffer-" + (++this.recordingCount) + ".jfr");
		try (final Recording recording = new Recording()) {
			recording.enable(RingBufferStatisticsEvent.class).withoutStackTrace();
			recording.start();
			publisher.emitObservabilityEvents();
			recording.stop();
			recording.dump(recordingFile);
		}
		final List<Long> itemsCopied = RecordingFile.readAllEvents(recordingFile).stream()
			.filter(event -> event.getEventType().getName().endsWith(".RingBufferStatistics"))
			.filter(event -> this.catalogName.equals(event.getString("catalogName")))
			.filter(event -> "ChangeCapture".equals(event.getString("ringBufferType")))
			.map(event -> event.getLong("itemsCopied"))
			.distinct()
			.toList();
		assertEquals(
			1, itemsCopied.size(),
			"Expected the ring buffer statistics of the test catalog's shared publisher to report one number, " +
				"but they reported " + itemsCopied + "."
		);
		return itemsCopied.getFirst();
	}

}
