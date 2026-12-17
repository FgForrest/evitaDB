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
import io.evitadb.api.requestResponse.cdc.ChangeCapture;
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
import io.evitadb.core.executor.ImmediateExecutorService;
import io.evitadb.core.metric.event.system.RingBufferStatisticsEvent;
import io.evitadb.dataType.ContainerType;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntSupplier;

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
 * served - nothing is lost, the log holds them too, but every such fill reads the disk. Most tests below run a real
 * engine through the public registration API; the cleaner tests that need a capture offered before its version is
 * published drive a standalone observer instead. The tests tell the two sources apart either by the ring buffer
 * statistics an operator sees or by identity: the ring buffer hands every subscriber the very capture instance it
 * holds, while a read of the log builds new ones.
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
	 * Base name of the catalogs this test creates.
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

	/**
	 * Creates an empty transaction mutation of the passed version. Offered to a change observer of its own, it puts
	 * into the ring buffer a capture that stays unpublished until the observer is told its version is visible.
	 *
	 * @param version the version the transaction opens
	 * @return the transaction mutation
	 */
	@Nonnull
	private static TransactionMutation transactionAt(long version) {
		return new TransactionMutation(UUID.randomUUID(), version, 0, 0, OffsetDateTime.now());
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
		final long copied = ringBufferStatistic(
			firstPublisher.getSharedPublisher()::emitObservabilityEvents, "itemsCopied"
		);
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

	/** Checks that closing a facade during activation returns its version accounting. */
	@Nested
	@DisplayName("Closing during registration")
	class ClosingDuringRegistration {
		/**
		 * Parks a catalog subscription until closing it during onSubscribe, then observes ring-buffer trimming.
		 *
		 * @param concurrent whether close runs on a separate thread
		 * @throws Exception if a commit, wait or statistics read fails
		 */
		@ParameterizedTest(name = "close from another thread: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Returns the catalog version when closed during onSubscribe")
		void shouldReleaseCatalogSubscriptionWhenClosedInOnSubscribe(boolean concurrent) throws Exception {
			startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
			final AwaitableCaptureSubscriber<ChangeCatalogCapture> head = AwaitableCaptureSubscriber.unbounded();
			try (
				final ChangeCatalogCapturePublisher headPublisher = registerProducts();
				final ChangeCatalogCapturePublisher parkedPublisher = registerProducts()
			) {
				headPublisher.subscribe(head);
				final ChangeCatalogCaptureSharedPublisher shared = headPublisher.getSharedPublisher();
				final int initialCount = shared.getSubscribersCount();
				final DefaultChangeCaptureSubscription<?> parked = closeOnSubscribe(parkedPublisher, concurrent, () -> {
					final List<Long> versions = commitProducts(1, 5);
					assertTrue(head.awaitUntil(items -> versionsOf(items).equals(versions), 30, TimeUnit.SECONDS));
					assertTrue(ringBufferStatistic(shared::emitObservabilityEvents, "itemsPresent") > 0);
				}, () -> commitProduct(6));
				try {
					assertTrue(parked.isFinished());
					assertEquals(initialCount, shared.getSubscribersCount());
					changeObserver().cleanInactivePublishers();
					assertEquals(0, ringBufferStatistic(shared::emitObservabilityEvents, "itemsPresent"));
				} finally {
					parked.cancel();
				}
			}
		}

		/**
		 * Parks a system subscription until closing it during onSubscribe, then observes ring-buffer trimming.
		 *
		 * @param concurrent whether close runs on a separate thread
		 * @throws Exception if a commit, wait or statistics read fails
		 */
		@ParameterizedTest(name = "close from another thread: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Returns the engine version when closed during onSubscribe")
		void shouldReleaseSystemSubscriptionWhenClosedInOnSubscribe(boolean concurrent) throws Exception {
			startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
			final SystemChangeObserver observer = ChangeCapturePublisherTrimmingTest.this.evita.getChangeObserver();
			final ChangeSystemCaptureRequest request = new ChangeSystemCaptureRequest(
				ChangeCapturePublisherTrimmingTest.this.evita.getEngineState().version() + 1,
				0, null, ChangeCaptureContent.BODY
			);
			final AwaitableCaptureSubscriber<ChangeSystemCapture> head = AwaitableCaptureSubscriber.unbounded();
			try (
				final ChangeCapturePublisher<ChangeSystemCapture> headPublisher =
					ChangeCapturePublisherTrimmingTest.this.evita.registerSystemChangeCapture(request);
				final ChangeCapturePublisher<ChangeSystemCapture> parkedPublisher =
					ChangeCapturePublisherTrimmingTest.this.evita.registerSystemChangeCapture(request)
			) {
				headPublisher.subscribe(head);
				final int initialCount = observer.getSubscribersCount();
				final DefaultChangeCaptureSubscription<?> parked = closeOnSubscribe(parkedPublisher, concurrent, () -> {
					for (int i = 0; i < 5; i++) {
						final Evita engine = ChangeCapturePublisherTrimmingTest.this.evita;
						engine.defineCatalog(ChangeCapturePublisherTrimmingTest.this.catalogName + "_" + i);
						final long version = engine.getEngineState().version();
						assertTrue(head.awaitUntil(
							items -> endsWithWholeVersion(items, version), 30, TimeUnit.SECONDS
						));
					}
					assertTrue(ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsPresent") > 0);
				}, () -> ChangeCapturePublisherTrimmingTest.this.evita.defineCatalog(
					ChangeCapturePublisherTrimmingTest.this.catalogName + "_after_close"
				));
				try {
					assertTrue(parked.isFinished());
					assertEquals(initialCount, observer.getSubscribersCount());
					observer.cleanSubscribers();
					assertEquals(0, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsPresent"));
				} finally {
					parked.cancel();
				}
			}
		}

		/** A delayed factory result can replace the cached publisher while a newer one has a live registration. */
		@Test
		@DisplayName("Releases the catalog registration when a retired publisher replaces the cached publisher")
		void shouldReleaseCatalogRegistrationWhenRetiredPublisherReplacesCache() throws Exception {
			startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
			final CountDownLatch selected = new CountDownLatch(1);
			final CountDownLatch returnRetired = new CountDownLatch(1);
			final CountDownLatch cached = new CountDownLatch(1);
			final CountDownLatch retry = new CountDownLatch(1);
			final Catalog catalog = liveCatalog();
			try (final ImmediateExecutorService executor = new ImmediateExecutorService();
			     final ChangeCatalogCaptureSharedPublisher retired = new ChangeCatalogCaptureSharedPublisher(
				     catalog, executor, CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE,
				     ChangeCatalogCriteriaBundle.CATCH_ALL, capture -> {}, publisher -> {}
			     ) {
				     @Override
				     @Nonnull
				     Catalog getCatalog() {
					     cached.countDown();
					     awaitGate(retry);
					     return catalog;
				     }
			     }) {
				final AtomicBoolean first = new AtomicBoolean(true);
				final AtomicReference<ChangeCatalogCaptureSharedPublisher> lastSelected = new AtomicReference<>();
				try (final ChangeCatalogCapturePublisher facade = new ChangeCatalogCapturePublisher(criteria -> {
					if (first.getAndSet(false)) {
						selected.countDown();
						awaitGate(returnRetired);
						return retired;
					}
					final ChangeCatalogCaptureSharedPublisher shared = registerProducts().getSharedPublisher();
					lastSelected.set(shared);
					return shared;
				}, productRequest())) {
					final AwaitableCaptureSubscriber<ChangeCatalogCapture> delayed =
						new AwaitableCaptureSubscriber<>(0L);
					final FutureTask<Void> registration = new FutureTask<>(() -> facade.subscribe(delayed), null);
					Thread.ofVirtual().start(registration);
					final ChangeCatalogCaptureSharedPublisher renewed;
					try {
						awaitGate(selected);
						retired.checkSubscribersLeft();
						facade.subscribe(new AwaitableCaptureSubscriber<>(0L));
						renewed = facade.getSharedPublisher();
						assertEquals(1, renewed.getSubscribersCount());
						returnRetired.countDown();
						awaitGate(cached);
						facade.close();
					} finally {
						returnRetired.countDown();
						retry.countDown();
						registration.get(30, TimeUnit.SECONDS);
					}
					assertEquals(0, renewed.getSubscribersCount());
					assertTrue(renewed.isClosed());
					delayed.request(1);
					assertEquals(0, lastSelected.get().getSubscribersCount());
				}
			}
		}

		/**
		 * Confirms that closing a facade visits every registration even when subscriber cleanup throws.
		 *
		 * @param catalogCapture whether the subscriptions belong to a catalog
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Releases every facade registration when subscriber cleanup throws")
		void shouldReleaseEveryFacadeRegistrationWhenSubscriberCleanupThrows(boolean catalogCapture) {
			startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
			if (catalogCapture) {
				try (final ChangeCatalogCapturePublisher facade = registerProducts()) {
					final ChangeCatalogCaptureSharedPublisher shared = facade.getSharedPublisher();
					assertFacadeReleasesThrowingSubscribers(facade, shared::getSubscribersCount);
				}
			} else {
				final Evita engine = ChangeCapturePublisherTrimmingTest.this.evita;
				try (final ChangeCapturePublisher<ChangeSystemCapture> facade = engine.registerSystemChangeCapture(
					new ChangeSystemCaptureRequest(null, null, null, ChangeCaptureContent.HEADER)
				)) {
					assertFacadeReleasesThrowingSubscribers(facade, engine.getChangeObserver()::getSubscribersCount);
				}
			}
		}

		/**
		 * Refuses capture executor work and checks registration during a terminal callback and after delivery.
		 *
		 * @param close whether the observer shuts down while onSubscribe is still active
		 */
		@ParameterizedTest(name = "observer shuts down: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Keeps the registration through terminal delivery even if the sweep or shutdown runs")
		void shouldKeepRegistrationWhenErrorWaitsForOnSubscribe(boolean close) {
			startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
			try (final ExecutorService executor = Executors.newSingleThreadExecutor();
			     final SystemChangeObserver observer = newSystemObserver(executor);
			     final ChangeCapturePublisher<ChangeSystemCapture> publisher = observer.registerObserver(
				     new ChangeSystemCaptureRequest(null, null, null, ChangeCaptureContent.HEADER)
			     )) {
				executor.shutdown();
				final List<Integer> subscriberCounts = new ArrayList<>();
				publisher.subscribe(new Subscriber<>() {
					@Override
					public void onSubscribe(@Nonnull Subscription subscription) {
						subscription.request(0);
						observer.cleanSubscribers();
						subscriberCounts.add(observer.getSubscribersCount());
						if (close) {
							observer.close();
						}
					}

					@Override
					public void onNext(@Nonnull ChangeSystemCapture capture) {
						throw new AssertionError(capture);
					}

					@Override
					public void onError(@Nonnull Throwable failure) {
						subscriberCounts.add(observer.getSubscribersCount());
					}

					@Override
					public void onComplete() {
						throw new AssertionError();
					}
				});
				assertEquals(List.of(1, 1), subscriberCounts);
				if (!close) {
					observer.cleanSubscribers();
				}
				assertEquals(0, observer.getSubscribersCount());
			}
		}

		/** Mixes live subscriptions with failed ones whose subscribers throw when their release closes them. */
		@Test
		@DisplayName("Ends every registration at shutdown although some subscribers fail to close")
		void shouldEndAllRegistrationsWhenSubscribersFailToClose() {
			startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
			try (final ExecutorService executor = Executors.newSingleThreadExecutor();
			     final SystemChangeObserver observer = newSystemObserver(executor);
			     final ChangeCapturePublisher<ChangeSystemCapture> publisher = observer.registerObserver(
				     new ChangeSystemCaptureRequest(null, null, null, ChangeCaptureContent.HEADER)
			     )) {
				// The refused executor leaves the release of the failed subscriptions to the shutdown.
				executor.shutdown();
				final int count = 32;
				// The shutdown walks the registrations in no particular order, so both kinds have to alternate.
				for (int i = 0; i < count; i++) {
					publisher.subscribe(new FailingToCloseSubscriber<>(i % 2 == 0, i % 2 == 0));
				}
				assertEquals(count, observer.getSubscribersCount());
				observer.close();
				assertEquals(0, observer.getSubscribersCount());
			}
		}
	}

	/**
	 * Throws from {@link #close()}, which the release of its registration calls.
	 *
	 * @param invalidRequest whether to end the subscription with an invalid request
	 * @param failing whether cleanup throws
	 * @param <T> capture type accepted by the subscriber
	 */
	private record FailingToCloseSubscriber<T extends ChangeCapture>(boolean invalidRequest, boolean failing)
		implements Subscriber<T>, AutoCloseable {

		@Override
		public void onSubscribe(@Nonnull Subscription subscription) {
			if (this.invalidRequest) {
				subscription.request(0);
			}
		}

		@Override
		public void onNext(@Nonnull T capture) {
			throw new AssertionError(capture);
		}

		@Override
		public void onError(@Nonnull Throwable failure) {
		}

		@Override
		public void onComplete() {
		}

		@Override
		public void close() {
			if (this.failing) {
				throw new AssertionError("The subscriber failed to close.");
			}
		}
	}

	/**
	 * Waits for the other registration to reach its gate.
	 *
	 * @param gate registration gate to wait on
	 */
	private static void awaitGate(@Nonnull CountDownLatch gate) {
		try {
			assertTrue(gate.await(30, TimeUnit.SECONDS));
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}

	/**
	 * Registers two subscribers that fail during cleanup, so either cancellation order exercises both.
	 *
	 * @param facade facade under test
	 * @param subscriberCount current number of shared registrations
	 * @param <T> capture type accepted by the facade
	 */
	private static <T extends ChangeCapture> void assertFacadeReleasesThrowingSubscribers(
		@Nonnull ChangeCapturePublisher<T> facade,
		@Nonnull IntSupplier subscriberCount
	) {
		final int initialCount = subscriberCount.getAsInt();
		facade.subscribe(new FailingToCloseSubscriber<>(false, true));
		facade.subscribe(new FailingToCloseSubscriber<>(false, true));
		assertEquals(initialCount + 2, subscriberCount.getAsInt());
		facade.close();
		assertEquals(initialCount, subscriberCount.getAsInt());
	}

	/**
	 * Closes the facade while its subscription callback is active and calls close again after it returns.
	 *
	 * @param publisher facade under test
	 * @param concurrent whether close runs on a separate thread
	 * @param beforeClose operations that pin and observe captures before close
	 * @param afterClose operation that publishes a matching change after close
	 * @param <T> capture type accepted by the facade
	 * @return the subscription whose registration should have been removed
	 */
	@Nonnull
	private static <T extends ChangeCapture> DefaultChangeCaptureSubscription<?> closeOnSubscribe(
		@Nonnull ChangeCapturePublisher<T> publisher,
		boolean concurrent,
		@Nonnull Executable beforeClose,
		@Nonnull Executable afterClose
	) {
		final AtomicReference<Subscription> control = new AtomicReference<>();
		final List<T> captures = new ArrayList<>();
		publisher.subscribe(new Subscriber<>() {
			@Override
			public void onSubscribe(@Nonnull Subscription subscription) {
				control.set(subscription);
				try {
					beforeClose.execute();
					subscription.request(Long.MAX_VALUE);
					if (concurrent) {
						final FutureTask<Void> close = new FutureTask<>(publisher::close, null);
						Thread.ofVirtual().start(close);
						close.get(30, TimeUnit.SECONDS);
					} else {
						publisher.close();
					}
					afterClose.execute();
				} catch (Throwable ex) {
					throw new AssertionError(ex);
				}
			}

			@Override
			public void onNext(@Nonnull T capture) {
				captures.add(capture);
			}

			@Override
			public void onError(@Nonnull Throwable failure) {
				throw new AssertionError(failure);
			}

			@Override
			public void onComplete() {
				throw new AssertionError();
			}
		});
		publisher.close();
		assertEquals(0, captures.size(), "Captures delivered after facade closure");
		return assertInstanceOf(DefaultChangeCaptureSubscription.class, control.get());
	}

	/**
	 * Verifies that cleaning the catalog publisher releases the captures that only a departed subscriber needed.
	 *
	 * @throws Exception if committing, awaiting delivery, or reading ring buffer statistics fails
	 */
	@Test
	@DisplayName("should release unneeded catalog captures when the subscriber holding them back leaves")
	void shouldReleaseCapturesNoSubscriberNeedsWhenTheSubscriberHoldingThemBackLeaves() throws Exception {
		startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
		commitProduct(1);

		final AwaitableCaptureSubscriber<ChangeCatalogCapture> head = AwaitableCaptureSubscriber.unbounded();
		final AwaitableCaptureSubscriber<ChangeCatalogCapture> parked = new AwaitableCaptureSubscriber<>(1L);
		try (
			final ChangeCatalogCapturePublisher headPublisher = registerProducts();
			final ChangeCatalogCapturePublisher parkedPublisher = registerProducts()
		) {
			headPublisher.subscribe(head);
			parkedPublisher.subscribe(parked);
			final ChangeCatalogCaptureSharedPublisher sharedPublisher = headPublisher.getSharedPublisher();
			assertSame(sharedPublisher, parkedPublisher.getSharedPublisher());

			final List<Long> versions = commitProducts(2, 6);
			assertTrue(
				head.awaitUntil(items -> versionsOf(items).equals(versions), AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS),
				"The head subscriber did not receive all committed catalog versions."
			);
			assertTrue(
				parked.awaitUntil(items -> items.size() == 1, AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS),
				"The parked catalog subscriber did not receive its first capture."
			);
			assertTrue(ringBufferStatistic(sharedPublisher::emitObservabilityEvents, "itemsPresent") > 0);

			parkedPublisher.close();
			changeObserver().cleanInactivePublishers();
			assertEquals(
				0, ringBufferStatistic(sharedPublisher::emitObservabilityEvents, "itemsPresent"),
				"The catalog cleaner retained captures after the only subscriber that needed them left."
			);
		}
	}

	/**
	 * Verifies that cleaning the system publisher releases the captures that only a departed subscriber needed.
	 *
	 * @throws Exception if committing, awaiting delivery, or reading ring buffer statistics fails
	 */
	@Test
	@DisplayName("should release unneeded system captures when the subscriber holding them back leaves")
	void shouldReleaseSystemCapturesNoSubscriberNeedsWhenTheSubscriberHoldingThemBackLeaves() throws Exception {
		startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
		final SystemChangeObserver observer = this.evita.getChangeObserver();
		final ChangeSystemCaptureRequest request = new ChangeSystemCaptureRequest(
			this.evita.getEngineState().version() + 1, 0, null, ChangeCaptureContent.BODY
		);
		final AwaitableCaptureSubscriber<ChangeSystemCapture> head = AwaitableCaptureSubscriber.unbounded();
		final AwaitableCaptureSubscriber<ChangeSystemCapture> parked = new AwaitableCaptureSubscriber<>(1L);
		try (
			final ChangeCapturePublisher<ChangeSystemCapture> headPublisher =
				this.evita.registerSystemChangeCapture(request);
			final ChangeCapturePublisher<ChangeSystemCapture> parkedPublisher =
				this.evita.registerSystemChangeCapture(request)
		) {
			headPublisher.subscribe(head);
			parkedPublisher.subscribe(parked);
			for (int i = 0; i < 5; i++) {
				this.evita.defineCatalog(this.catalogName + "_" + i);
				final long version = this.evita.getEngineState().version();
				assertTrue(
					head.awaitUntil(
						items -> endsWithWholeVersion(items, version), AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS
					),
					"The head subscriber did not receive the whole engine version " + version + "."
				);
			}
			assertTrue(
				parked.awaitUntil(items -> items.size() == 1, AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS),
				"The parked system subscriber did not receive its first capture."
			);
			assertTrue(ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsPresent") > 0);

			parkedPublisher.close();
			observer.cleanSubscribers();
			assertEquals(
				0, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsPresent"),
				"The system cleaner retained captures after the only subscriber that needed them left."
			);
		}
	}

	/**
	 * Verifies that cleaning the system publisher after the last subscriber leaves releases only visible captures.
	 *
	 * @throws Exception if starting the engine or reading ring buffer statistics fails
	 */
	@Test
	@DisplayName("should release visible system captures when the last subscriber leaves")
	void shouldReleaseVisibleSystemCapturesWhenTheLastSubscriberLeaves() throws Exception {
		startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
		final long firstVersion = this.evita.getEngineState().version() + 1;
		final ChangeSystemCaptureRequest request = new ChangeSystemCaptureRequest(
			firstVersion, 0, null, ChangeCaptureContent.BODY
		);
		final AwaitableCaptureSubscriber<ChangeSystemCapture> head = AwaitableCaptureSubscriber.unbounded();
		try (
			final ImmediateExecutorService executor = new ImmediateExecutorService();
			final SystemChangeObserver observer = newSystemObserver(executor);
			final ChangeCapturePublisher<ChangeSystemCapture> headPublisher = observer.registerObserver(request);
			final ChangeCapturePublisher<ChangeSystemCapture> parkedPublisher = observer.registerObserver(request)
		) {
			headPublisher.subscribe(head);
			parkedPublisher.subscribe(new AwaitableCaptureSubscriber<>(0L));
			for (long version = firstVersion; version < firstVersion + 3; version++) {
				observer.processMutation(transactionAt(version));
				observer.notifyVersionPresentInLiveView(version);
			}
			assertEquals(
				List.of(firstVersion, firstVersion + 1, firstVersion + 2),
				head.getItems().stream().map(ChangeSystemCapture::version).toList()
			);
			observer.processMutation(transactionAt(firstVersion + 3));

			headPublisher.close();
			assertEquals(
				3, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsAvailable"),
				"The parked subscriber should keep all three visible captures."
			);
			parkedPublisher.close();
			observer.cleanSubscribers();
			assertEquals(
				0, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsAvailable"),
				"The system cleaner retained visible captures after the last subscriber left."
			);
			assertEquals(
				1, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsPresent"),
				"The system cleaner should keep the unpublished capture after the last subscriber leaves."
			);
		}
	}

	/**
	 * Verifies that a system subscription starting far ahead cannot cause an in-progress publication to be discarded.
	 *
	 * @throws Exception if reading ring buffer statistics fails
	 */
	@Test
	@DisplayName("should retain unpublished system captures when the only subscriber starts in the future")
	void shouldRetainUnpublishedSystemCapturesWhenTheOnlySubscriberStartsInTheFuture() throws Exception {
		startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
		final long visibleVersion = this.evita.getEngineState().version() + 1;
		try (
			final ImmediateExecutorService executor = new ImmediateExecutorService();
			final SystemChangeObserver observer = newSystemObserver(executor);
			final ChangeCapturePublisher<ChangeSystemCapture> future = observer.registerObserver(
				new ChangeSystemCaptureRequest(visibleVersion + 10, 0, null, ChangeCaptureContent.BODY)
			)
		) {
			future.subscribe(new AwaitableCaptureSubscriber<>(0L));
			observer.processMutation(transactionAt(visibleVersion));
			observer.notifyVersionPresentInLiveView(visibleVersion);
			observer.processMutation(transactionAt(visibleVersion + 1));

			observer.cleanSubscribers();
			assertEquals(
				1, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsPresent"),
				"The system cleaner should discard the visible capture and keep the unpublished one."
			);
			assertEquals(
				0, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsAvailable"),
				"The capture retained by the system cleaner should still be unpublished."
			);
		}
	}

	/**
	 * Verifies that a catalog subscription starting far ahead cannot cause an in-progress publication to be
	 * discarded. The observer is the test's own and only the test feeds it, so nothing but the cleaner run the test
	 * triggers trims its ring buffer.
	 *
	 * @throws Exception if reading ring buffer statistics fails
	 */
	@Test
	@DisplayName("should retain unpublished catalog captures when the only subscriber starts in the future")
	void shouldRetainUnpublishedCatalogCapturesWhenTheOnlySubscriberStartsInTheFuture() throws Exception {
		startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
		final long visibleVersion = liveCatalog().getVersion() + 1;
		try (
			final ImmediateExecutorService executor = new ImmediateExecutorService();
			final CatalogChangeObserver observer = new CatalogChangeObserver(
				ChangeDataCaptureOptions.builder().build(), executor, this.evita.getServiceExecutor(), liveCatalog()
			);
			// no criteria, so that the capture of the transaction mutation itself enters the ring buffer
			final ChangeCatalogCapturePublisher future = assertInstanceOf(
				ChangeCatalogCapturePublisher.class,
				observer.registerObserver(
					ChangeCatalogCaptureRequest.builder()
						.sinceVersion(visibleVersion + 10)
						.content(ChangeCaptureContent.BODY)
						.build()
				)
			)
		) {
			future.subscribe(new AwaitableCaptureSubscriber<>(0L));
			final ChangeCatalogCaptureSharedPublisher sharedPublisher = future.getSharedPublisher();
			observer.processMutation(transactionAt(visibleVersion));
			assertEquals(visibleVersion, commitProduct(1));
			observer.notifyCatalogPresentInLiveView(liveCatalog());
			observer.processMutation(transactionAt(visibleVersion + 1));
			assertEquals(
				2, ringBufferStatistic(sharedPublisher::emitObservabilityEvents, "itemsPresent"),
				"Both the visible and the unpublished capture should be in the ring buffer before the cleaner runs."
			);
			assertEquals(
				1, ringBufferStatistic(sharedPublisher::emitObservabilityEvents, "itemsAvailable"),
				"Only the capture of the announced version should be visible before the cleaner runs."
			);

			observer.cleanInactivePublishers();
			assertEquals(
				1, ringBufferStatistic(sharedPublisher::emitObservabilityEvents, "itemsPresent"),
				"The catalog cleaner should discard the visible capture and keep the unpublished one."
			);
			assertEquals(
				0, ringBufferStatistic(sharedPublisher::emitObservabilityEvents, "itemsAvailable"),
				"The capture retained by the catalog cleaner should still be unpublished."
			);
		}
	}

	/**
	 * Verifies that a system fill removing a zero count keeps captures whose version is still unpublished.
	 *
	 * @throws Exception if reading ring buffer statistics fails
	 */
	@Test
	@DisplayName("should retain unpublished system captures when a future subscriber's fill trims the ring buffer")
	void shouldRetainUnpublishedSystemCapturesWhenAFutureSubscriberFills() throws Exception {
		startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
		final long firstVersion = this.evita.getEngineState().version() + 1;
		final AwaitableCaptureSubscriber<ChangeSystemCapture> advancing = AwaitableCaptureSubscriber.unbounded();
		final AwaitableCaptureSubscriber<ChangeSystemCapture> future = new AwaitableCaptureSubscriber<>(0L);
		try (
			final ImmediateExecutorService executor = new ImmediateExecutorService();
			final SystemChangeObserver observer = newSystemObserver(executor);
			final ChangeCapturePublisher<ChangeSystemCapture> parkedPublisher = observer.registerObserver(
				new ChangeSystemCaptureRequest(firstVersion - 1, 0, null, ChangeCaptureContent.BODY)
			);
			final ChangeCapturePublisher<ChangeSystemCapture> advancingPublisher = observer.registerObserver(
				new ChangeSystemCaptureRequest(firstVersion, 0, null, ChangeCaptureContent.BODY)
			);
			final ChangeCapturePublisher<ChangeSystemCapture> futurePublisher = observer.registerObserver(
				new ChangeSystemCaptureRequest(firstVersion + 10, 0, null, ChangeCaptureContent.BODY)
			)
		) {
			parkedPublisher.subscribe(new AwaitableCaptureSubscriber<>(0L));
			advancingPublisher.subscribe(advancing);
			futurePublisher.subscribe(future);
			observer.processMutation(transactionAt(firstVersion));
			observer.notifyVersionPresentInLiveView(firstVersion);
			assertEquals(
				List.of(firstVersion), advancing.getItems().stream().map(ChangeSystemCapture::version).toList()
			);

			// The advancing subscriber leaves a zero at the visible version, behind the parked subscriber's count.
			// Closing in this order leaves that zero as the first entry and the future subscriber as the next.
			advancingPublisher.close();
			parkedPublisher.close();
			observer.processMutation(transactionAt(firstVersion + 1));
			observer.notifyVersionPresentInLiveView(firstVersion + 1);
			observer.processMutation(transactionAt(firstVersion + 2));
			assertEquals(2, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsPresent"));

			future.request(1L);
			assertNull(future.getError());
			assertEquals(
				1, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsPresent"),
				"The system fill should retain the unpublished capture when trimming up to a future version."
			);
			assertEquals(
				0, ringBufferStatistic(observer::emitChangeCaptureStatistics, "itemsAvailable"),
				"The capture retained after the system fill should still be unpublished."
			);
		}
	}

	/**
	 * Verifies that a catalog fill removing a zero count keeps captures whose version is still unpublished.
	 *
	 * @throws Exception if committing or reading ring buffer statistics fails
	 */
	@Test
	@DisplayName("should retain unpublished catalog captures when a future subscriber's fill trims the ring buffer")
	void shouldRetainUnpublishedCatalogCapturesWhenAFutureSubscriberFills() throws Exception {
		startEvita(CATALOG_RECENT_EVENTS_CACHE_LIMIT, CATALOG_SUBSCRIBER_BUFFER_SIZE);
		final long firstVersion = liveCatalog().getVersion() + 1;
		final AwaitableCaptureSubscriber<ChangeCatalogCapture> advancing = AwaitableCaptureSubscriber.unbounded();
		final AwaitableCaptureSubscriber<ChangeCatalogCapture> future = new AwaitableCaptureSubscriber<>(0L);
		try (
			final ImmediateExecutorService executor = new ImmediateExecutorService();
			final CatalogChangeObserver observer = new CatalogChangeObserver(
				ChangeDataCaptureOptions.builder().build(), executor, this.evita.getServiceExecutor(), liveCatalog()
			);
			final ChangeCapturePublisher<ChangeCatalogCapture> parkedPublisher = observer.registerObserver(
				ChangeCatalogCaptureRequest.builder().sinceVersion(firstVersion - 1).build()
			);
			final ChangeCapturePublisher<ChangeCatalogCapture> advancingPublisher = observer.registerObserver(
				ChangeCatalogCaptureRequest.builder().sinceVersion(firstVersion).build()
			);
			final ChangeCapturePublisher<ChangeCatalogCapture> futurePublisher = observer.registerObserver(
				ChangeCatalogCaptureRequest.builder().sinceVersion(firstVersion + 10).build()
			)
		) {
			parkedPublisher.subscribe(new AwaitableCaptureSubscriber<>(0L));
			advancingPublisher.subscribe(advancing);
			futurePublisher.subscribe(future);
			final ChangeCatalogCaptureSharedPublisher sharedPublisher =
				assertInstanceOf(ChangeCatalogCapturePublisher.class, futurePublisher).getSharedPublisher();
			observer.processMutation(transactionAt(firstVersion));
			assertEquals(firstVersion, commitProduct(1));
			observer.notifyCatalogPresentInLiveView(liveCatalog());
			assertEquals(List.of(firstVersion), versionsOf(advancing.getItems()));

			// The advancing subscriber leaves a zero at the visible version, behind the parked subscriber's count.
			// Closing in this order leaves that zero as the first entry and the future subscriber as the next.
			advancingPublisher.close();
			parkedPublisher.close();
			observer.processMutation(transactionAt(firstVersion + 1));
			assertEquals(firstVersion + 1, commitProduct(2));
			observer.notifyCatalogPresentInLiveView(liveCatalog());
			observer.processMutation(transactionAt(firstVersion + 2));
			assertEquals(2, ringBufferStatistic(sharedPublisher::emitObservabilityEvents, "itemsPresent"));

			future.request(1L);
			assertNull(future.getError());
			assertEquals(
				1, ringBufferStatistic(sharedPublisher::emitObservabilityEvents, "itemsPresent"),
				"The catalog fill should retain the unpublished capture when trimming up to a future version."
			);
			assertEquals(
				0, ringBufferStatistic(sharedPublisher::emitObservabilityEvents, "itemsAvailable"),
				"The capture retained after the catalog fill should still be unpublished."
			);
		}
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
	 * Creates a system change observer apart from the engine's own, with the default change capture options. The
	 * engine never feeds it, so a test can offer it mutations and announce their visibility itself.
	 *
	 * @param executor the capture executor for this observer
	 * @return the observer, closed by the caller
	 */
	@Nonnull
	private SystemChangeObserver newSystemObserver(@Nonnull ExecutorService executor) {
		return new SystemChangeObserver(
			this.evita, ChangeDataCaptureOptions.builder().build(), executor, this.evita.getServiceExecutor()
		);
	}

	/**
	 * Reads a CDC ring buffer statistic emitted on a dedicated thread. This excludes periodic statistics, including
	 * those JFR emits on the test thread at recording start and stop.
	 *
	 * @param emitStatistics action that emits the target buffer's statistics
	 * @param statistic      numeric field of the statistics event to read
	 * @return the reported value
	 * @throws IOException          if the recording cannot be written or read back
	 * @throws InterruptedException if waiting for the emission is interrupted
	 * @throws ExecutionException   if emitting the statistic fails
	 */
	private long ringBufferStatistic(@Nonnull Runnable emitStatistics, @Nonnull String statistic)
		throws IOException, InterruptedException, ExecutionException {
		final Path recordingFile = this.paths.work().resolve("ring-buffer-" + (++this.recordingCount) + ".jfr");
		final FutureTask<Void> emission = new FutureTask<>(emitStatistics, null);
		final long emitterThreadId;
		try (final Recording recording = new Recording()) {
			recording.enable(RingBufferStatisticsEvent.class).withoutStackTrace();
			recording.start();
			emitterThreadId = Thread.ofPlatform().start(emission).threadId();
			emission.get();
			recording.stop();
			recording.dump(recordingFile);
		}
		final List<Number> values = RecordingFile.readAllEvents(recordingFile).stream()
			.filter(event -> event.getEventType().getName().endsWith(".RingBufferStatistics"))
			.filter(event -> "ChangeCapture".equals(event.getString("ringBufferType")))
			.filter(event -> event.getThread().getJavaThreadId() == emitterThreadId)
			.<Number>map(event -> event.getValue(statistic))
			.toList();
		assertEquals(1, values.size(), "Expected one ring buffer statistic for " + statistic + ", got " + values + ".");
		return values.getFirst().longValue();
	}

}
