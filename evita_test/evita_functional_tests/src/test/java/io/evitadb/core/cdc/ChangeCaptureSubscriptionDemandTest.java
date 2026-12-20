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

import io.evitadb.api.requestResponse.cdc.ChangeCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCapture;
import io.evitadb.api.requestResponse.cdc.HostSystemEvent.CatalogRemovedFromLiveView;
import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.core.executor.ImmediateExecutorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.ENGINE;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that requests made during delivery reach the subscriber in capture order.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Demand of a change capture subscription")
@Tag(ENGINE)
@Tag(CDC)
class ChangeCaptureSubscriptionDemandTest {
	private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
	private final AtomicInteger fillAttempts = new AtomicInteger();
	private final AtomicReference<Throwable> failure = new AtomicReference<>();

	/**
	 * Stops the capture executor after each delivery scenario.
	 */
	@AfterEach
	void tearDown() {
		this.executor.shutdownNow();
	}

	/** Checks the ordering of subscriber callbacks under inline delivery. */
	@Nested
	@DisplayName("Subscriber callbacks")
	class Callbacks {
		/**
		 * Pauses a WAL read, signals termination, and then lets the read return a capture.
		 *
		 * @param complete whether to complete normally or request invalid demand to signal an error
		 * @throws InterruptedException if the test thread is interrupted while waiting for the WAL reader
		 */
		@ParameterizedTest(name = "normal completion: {0}")
		@ValueSource(booleans = {true, false})
		@DisplayName("Delivers no capture after the terminal callback")
		void shouldNotDeliverAfterTerminationWhileReadingWal(boolean complete) throws InterruptedException {
			final List<String> signals = new CopyOnWriteArrayList<>();
			final CountDownLatch reading = new CountDownLatch(1);
			final CountDownLatch resume = new CountDownLatch(1);
			final AtomicBoolean resumed = new AtomicBoolean();
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription =
				new DefaultChangeCaptureSubscription<>(
					UUID.randomUUID(), 2, new WalPointerWithContent(1, 0, ChangeCaptureContent.HEADER),
					new CaptureSubscriber<>() {
						@Override
						public void onNext(@Nonnull ChangeSystemCapture event) {
							signals.add("onNext");
						}

						@Override
						public void onError(@Nonnull Throwable error) {
							signals.add("onError");
						}

						@Override
						public void onComplete() {
							signals.add("onComplete");
						}
					},
					new ImmediateExecutorService(), (pointer, ignored, queue) -> {
						reading.countDown();
						try {
							resumed.set(resume.await(30, SECONDS));
						} catch (InterruptedException ex) {
							Thread.currentThread().interrupt();
							throw new AssertionError(ex);
						}
						queue.add(capture(0));
					}, ignored -> { }, ignored -> { }
				);
			subscription.activate();
			final Thread reader = Thread.ofVirtual().start(() -> subscription.request(1));
			try {
				assertTrue(reading.await(30, SECONDS), "The WAL read must start before termination");
				if (complete) {
					subscription.onComplete();
				} else {
					subscription.request(0);
				}
			} finally {
				resume.countDown();
				reader.join(30_000);
			}
			assertFalse(reader.isAlive(), "The WAL reader must finish");
			assertTrue(resumed.get(), "The WAL reader must have been released by the test");
			assertEquals(List.of(complete ? "onComplete" : "onError"), signals);
		}

		/** Requests invalid demand from within the first subscriber callback. */
		@Test
		@DisplayName("Reports invalid demand after onSubscribe returns")
		void shouldReportInvalidDemandAfterSubscribeReturns() {
			final List<String> signals = new ArrayList<>();
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription =
				new DefaultChangeCaptureSubscription<>(
					UUID.randomUUID(), 2, new WalPointerWithContent(1, 0, ChangeCaptureContent.HEADER),
					new CaptureSubscriber<>() {
						@Override
						public void onSubscribe(@Nonnull Subscription control) {
							control.request(0);
							signals.add("onSubscribe returning");
						}

						@Override
						public void onError(@Nonnull Throwable error) {
							signals.add("onError");
						}
					},
					new ImmediateExecutorService(), (pointer, ignored, queue) -> { }, ignored -> { }, ignored -> { }
				);
			subscription.activate();
			assertEquals(List.of("onSubscribe returning", "onError"), signals);
		}

		/**
		 * Triggers a second capture synchronously during the first onNext.
		 *
		 * @param immediate whether to publish a supplied capture immediately or notify the WAL delivery loop
		 */
		@ParameterizedTest(name = "immediate publication: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Waits for the running onNext callback before delivering another capture")
		void shouldSerializeNestedCaptureDelivery(boolean immediate) {
			final List<String> signals = new ArrayList<>();
			final AtomicBoolean available = new AtomicBoolean();
			final AtomicReference<DefaultChangeCaptureSubscription<ChangeSystemCapture>> control =
				new AtomicReference<>();
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription =
				new DefaultChangeCaptureSubscription<>(
					UUID.randomUUID(), 2, new WalPointerWithContent(1, 0, ChangeCaptureContent.HEADER),
					new CaptureSubscriber<>() {
						@Override
						public void onNext(@Nonnull ChangeSystemCapture event) {
							if (event.index() == 10) {
								signals.add("first entered");
								if (immediate) {
									control.get().deliverImmediate(capture(0));
								} else {
									available.set(true);
									control.get().notifySubscriber();
								}
								signals.add("first returning");
							} else {
								signals.add("second entered");
							}
						}
					},
					new ImmediateExecutorService(), (pointer, ignored, queue) -> {
						if (pointer.index() == 0 && available.getAndSet(false)) {
							queue.add(capture(0));
						}
					}, ignored -> { }, ignored -> { }
				);
			control.set(subscription);
			subscription.activate();
			subscription.request(2);
			subscription.deliverImmediate(capture(10));
			assertEquals(List.of("first entered", "first returning", "second entered"), signals);
		}

		/** Announces a capture from within a queue fill that has already found nothing. */
		@Test
		@DisplayName("Fills the queue again when a capture is announced during an empty fill")
		void shouldDeliverCaptureWhenAnnouncedDuringEmptyFill() {
			final AtomicBoolean available = new AtomicBoolean();
			final List<Integer> deliveries = new ArrayList<>();
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription =
				new DefaultChangeCaptureSubscription<>(
					UUID.randomUUID(), 2, new WalPointerWithContent(1, 0, ChangeCaptureContent.HEADER),
					new CaptureSubscriber<>() {
						@Override
						public void onNext(@Nonnull ChangeSystemCapture capture) {
							deliveries.add(capture.index());
						}
					},
					new ImmediateExecutorService(), (pointer, control, queue) -> {
						if (!available.getAndSet(true)) {
							control.notifySubscriber();
						} else if (pointer.index() == 0) {
							queue.add(capture(0));
						}
					}, ignored -> { }, ignored -> { }
				);
			subscription.activate();
			subscription.request(1);
			assertEquals(List.of(0), deliveries);
		}

		/**
		 * Blocks delivery to check the winning end and release across callback, sweep and cancellation paths.
		 *
		 * @param failOnNext whether the running callback throws
		 * @param refuseRelease whether the capture executor rejects the release
		 * @throws Exception if a delivery thread fails or times out
		 */
		@ParameterizedTest(name = "onNext fails: {0}, release refused: {1}")
		@CsvSource({"false,false", "true,false", "false,true", "true,true"})
		@DisplayName("Releases only after the recorded completion, even when cancel and the sweep run first")
		void shouldKeepRecordedCompletionWhenOnNextIsRunning(boolean failOnNext, boolean refuseRelease)
			throws Exception {
			final List<String> signals = new CopyOnWriteArrayList<>();
			final CountDownLatch entered = new CountDownLatch(1);
			final CountDownLatch resume = new CountDownLatch(1);
			final CountDownLatch terminalEntered = new CountDownLatch(1);
			final CountDownLatch terminalResume = new CountDownLatch(1);
			final ExecutorService captureExecutor = refuseRelease ?
				Executors.newSingleThreadExecutor() : new ImmediateExecutorService();
			if (refuseRelease) {
				captureExecutor.shutdown();
			}
			final CaptureSubscriber<ChangeSystemCapture> subscriber = new CaptureSubscriber<>() {
				@Override
				public void onNext(@Nonnull ChangeSystemCapture event) {
					signals.add("next");
					entered.countDown();
					awaitCallback(resume);
					signals.add("next returning");
					if (failOnNext) {
						throw new IllegalStateException();
					}
				}

				@Override
				public void onError(@Nonnull Throwable error) {
					signals.add("error");
				}

				@Override
				public void onComplete() {
					signals.add("complete");
					terminalEntered.countDown();
					if (resume.getCount() == 0) {
						awaitCallback(terminalResume);
					}
					signals.add("complete returning");
				}

				@Override
				public void close() {
					signals.add("close");
				}
			};
			try (captureExecutor; final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
				final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription =
					new DefaultChangeCaptureSubscription<>(
						UUID.randomUUID(), 2, new WalPointerWithContent(1, 0, ChangeCaptureContent.HEADER),
						subscriber, captureExecutor, (pointer, ignored, queue) -> queue.add(capture(0)),
						ignored -> { }, ignored -> signals.add("unregister")
					);
				subscription.activate();
				final Future<?> delivery = threads.submit(() -> subscription.request(1));
				try {
					assertTrue(entered.await(30, SECONDS));
					final Future<?> end = threads.submit(subscription::onComplete);
					// Cancellation and the sweep must return while the onNext callback is still parked.
					final Future<List<String>> whileNext = threads.submit(() -> {
						// A sweep is allowed as soon as the winning end has been recorded.
						end.get(20, SECONDS);
						subscription.cancel();
						assertTrue(subscription.releaseIfTerminated());
						return List.copyOf(signals);
					});
					assertEquals(List.of("next"), whileNext.get(25, SECONDS));
					resume.countDown();
					assertTrue(terminalEntered.await(30, SECONDS));
					assertTrue(subscription.releaseIfTerminated());
					assertEquals(List.of("next", "next returning", "complete"), signals);
				} finally {
					resume.countDown();
					terminalResume.countDown();
				}
				delivery.get(30, SECONDS);
				if (refuseRelease) {
					assertEquals(List.of("next", "next returning", "complete", "complete returning"), signals);
				}
				assertTrue(subscription.releaseIfTerminated());
				assertTrue(subscription.releaseIfTerminated());
				assertEquals(
					List.of("next", "next returning", "complete", "complete returning", "unregister", "close"),
					signals
				);
			}
		}

		/** Queues live captures and raises a WAL wake-up inside a single subscriber callback. */
		@Test
		@DisplayName("Reserves demand for nested immediate captures in arrival order")
		void shouldReserveImmediateDemandWhenWalWakeUpIsAlsoNested() {
			final List<Integer> deliveries = new ArrayList<>();
			final AtomicBoolean available = new AtomicBoolean();
			final AtomicReference<DefaultChangeCaptureSubscription<ChangeSystemCapture>> control =
				new AtomicReference<>();
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription =
				new DefaultChangeCaptureSubscription<>(
					UUID.randomUUID(), 2, new WalPointerWithContent(1, 0, ChangeCaptureContent.HEADER),
					new CaptureSubscriber<>() {
						@Override
						public void onNext(@Nonnull ChangeSystemCapture capture) {
							deliveries.add(capture.index());
							if (capture.index() == 10) {
								control.get().deliverImmediate(capture(11));
								available.set(true);
								control.get().notifySubscriber();
								control.get().deliverImmediate(capture(12));
								control.get().deliverImmediate(capture(13));
								deliveries.add(-1);
							}
						}
					},
					new ImmediateExecutorService(), (pointer, ignored, queue) -> {
						if (available.getAndSet(false)) {
							queue.add(capture(0));
						}
					}, ignored -> { }, ignored -> { }
				);
			control.set(subscription);
			subscription.activate();
			subscription.request(3);
			subscription.deliverImmediate(capture(10));
			assertEquals(List.of(10, -1, 11, 12), deliveries);
			subscription.request(1);
			assertEquals(List.of(10, -1, 11, 12, 0), deliveries);
		}

		/** Requests invalid demand and throws before the subscription handshake can finish. */
		@Test
		@DisplayName("Suppresses the recorded terminal signal when onSubscribe throws")
		void shouldSuppressRecordedErrorWhenSubscribeThrows() {
			final List<String> signals = new ArrayList<>();
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription =
				new DefaultChangeCaptureSubscription<>(
					UUID.randomUUID(), 2, new WalPointerWithContent(1, 0, ChangeCaptureContent.HEADER),
					new CaptureSubscriber<>() {
						@Override
						public void onSubscribe(@Nonnull Subscription control) {
							control.request(0);
							throw new IllegalStateException();
						}

						@Override
						public void onError(@Nonnull Throwable error) {
							signals.add("error");
						}
					},
					new ImmediateExecutorService(), (pointer, ignored, queue) -> { },
					ignored -> { }, ignored -> signals.add("unregister")
				);
			assertThrows(IllegalStateException.class, subscription::activate);
			assertTrue(subscription.releaseIfTerminated());
			assertEquals(List.of("unregister"), signals);
		}
	}

	/**
	 * Exercises one-at-a-time demand during capture delivery.
	 */
	@Nested
	@DisplayName("One capture at a time")
	class OneCaptureAtATime {
		private final AtomicInteger received = new AtomicInteger();

		/**
		 * Drives a backlog large enough to expose recursive delivery and checks every capture's index.
		 */
		@Test
		@DisplayName("Delivers 100,000 ordered captures when onNext requests the next one")
		void shouldDeliverAllCapturesWhenSubscriberRequestsInsideOnNext() {
			final int count = 100_000;
			final AtomicReference<Subscription> subscription = new AtomicReference<>();
			createSubscription(
				() -> count,
				theSubscription -> {
					subscription.set(theSubscription);
					theSubscription.request(1);
				},
				capture -> {
					final int index = this.received.getAndIncrement();
					assertEquals(index, capture.index());
					if (index + 1 < count) {
						subscription.get().request(1);
					}
				}
			).activate();

			assertNull(ChangeCaptureSubscriptionDemandTest.this.failure.get());
			assertEquals(count, this.received.get());
		}

		/**
		 * Makes two threads alternate requests as soon as the previous capture arrives, racing the delivery
		 * thread's exit after it consumes the last outstanding demand.
		 * To check that the race still occurs, temporarily replace the loop in `serveSignals()` with a single
		 * `if` and rerun this test. Without the check after unlocking, delivery should stall.
		 *
		 * @throws InterruptedException if the test thread is interrupted while waiting for the requesters
		 */
		@Test
		@DisplayName("Delivers all captures when two threads alternate requests")
		void shouldDeliverAllCapturesWhenSubscriberRequestsFromAnotherThread() throws InterruptedException {
			final int count = 20_000;
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription =
				createSubscription(
					() -> count, ignored -> { },
					capture -> {
						assertEquals(this.received.get(), capture.index());
						this.received.incrementAndGet();
					}
				);
			subscription.activate();

			final CountDownLatch finished = new CountDownLatch(2);
			final Thread[] consumers = new Thread[2];
			for (int i = 0; i < consumers.length; i++) {
				final int offset = i;
				consumers[i] = Thread.ofPlatform().daemon().start(
					() -> {
						requestEveryOtherCapture(subscription, offset, count);
						finished.countDown();
					}
				);
			}
			try {
				assertTrue(
					finished.await(30, TimeUnit.SECONDS),
					() -> "Received " + this.received.get() + " of " + count + " captures before delivery stalled"
				);
			} finally {
				for (final Thread consumer : consumers) {
					consumer.interrupt();
				}
			}
			assertNull(ChangeCaptureSubscriptionDemandTest.this.failure.get());
			assertEquals(count, this.received.get());
		}

		/**
		 * Requests one more capture from the last callback so that a single empty fill must serve that demand.
		 */
		@Test
		@DisplayName("Scans the exhausted log only once for demand raised in onNext")
		void shouldFillOnlyOnceWhenDemandRaisedInsideOnNextReachesTheEnd() {
			final AtomicReference<Subscription> subscription = new AtomicReference<>();
			createSubscription(
				() -> {
					assertTrue(
						ChangeCaptureSubscriptionDemandTest.this.fillAttempts.get() <= 2,
						"A served request caused another queue fill"
					);
					return 1;
				},
				theSubscription -> {
					subscription.set(theSubscription);
					theSubscription.request(1);
				},
				capture -> {
					this.received.incrementAndGet();
					subscription.get().request(1);
				}
			).activate();

			assertNull(ChangeCaptureSubscriptionDemandTest.this.failure.get());
			assertEquals(1, this.received.get());
			assertEquals(2, ChangeCaptureSubscriptionDemandTest.this.fillAttempts.get());
		}

		/**
		 * Raises demand from another thread during an empty scan and verifies that the next notification
		 * delivers exactly the two requested captures.
		 *
		 * @throws InterruptedException if interrupted while waiting for delivery to finish
		 */
		@Test
		@DisplayName("Scans the exhausted log once and preserves demand raised during the scan")
		void shouldFillOnlyOnceWhenDemandRaisedDuringTheFillReachesTheEnd() throws InterruptedException {
			final AtomicReference<Subscription> subscription = new AtomicReference<>();
			final AtomicInteger available = new AtomicInteger();
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> source = createSubscription(
				() -> {
					if (ChangeCaptureSubscriptionDemandTest.this.fillAttempts.get() == 1) {
						final Thread requester = Thread.ofPlatform().daemon()
							.start(() -> subscription.get().request(1));
						try {
							assertTrue(requester.join(Duration.ofSeconds(30)), "The request waits for the delivery");
						} catch (InterruptedException e) {
							throw new IllegalStateException(e);
						}
					}
					return available.get();
				},
				theSubscription -> {
					subscription.set(theSubscription);
					theSubscription.request(1);
				},
				capture -> assertEquals(this.received.getAndIncrement(), capture.index())
			);
			source.activate();

			assertNull(ChangeCaptureSubscriptionDemandTest.this.failure.get());
			assertEquals(0, this.received.get());
			assertEquals(1, ChangeCaptureSubscriptionDemandTest.this.fillAttempts.get());

			available.set(3);
			source.notifySubscriber();
			// A marker behind the delivery on the single worker also catches an unsolicited third capture.
			final CountDownLatch drained = new CountDownLatch(1);
			ChangeCaptureSubscriptionDemandTest.this.executor.execute(drained::countDown);
			assertTrue(drained.await(30, TimeUnit.SECONDS), "Capture delivery did not finish");
			assertNull(ChangeCaptureSubscriptionDemandTest.this.failure.get());
			assertEquals(2, this.received.get());
		}

		/**
		 * Requests alternating captures, using the received count as the handoff so the other thread may request
		 * while the delivery lock is still held. The waiting test interrupts both requesters on timeout.
		 *
		 * @param subscription the subscription serving both requesters
		 * @param offset       zero for the first requester, one for the second
		 * @param count        total number of captures requested by the two threads
		 */
		private void requestEveryOtherCapture(@Nonnull Subscription subscription, int offset, int count) {
			final Thread thread = Thread.currentThread();
			for (int turn = offset; turn < count; turn += 2) {
				while (this.received.get() < turn) {
					if (thread.isInterrupted()) {
						return;
					}
					Thread.onSpinWait();
				}
				subscription.request(1);
			}
		}

	}

	/**
	 * Exercises demand raised by an immediate host capture on either side of activation.
	 */
	@Nested
	@DisplayName("Immediate host captures")
	class ImmediateHostCaptures {

		/**
		 * Gives the host callback access to a newly available backlog and records when the callback exits.
		 *
		 * @param pending whether the host capture arrives before activation completes
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Drains requested log captures after the host callback without a notification")
		void shouldDeliverLogCapturesWhenHostCallbackRequestsMore(boolean pending) {
			final ChangeSystemCapture hostCapture = new ChangeSystemCapture(
				2L, 0, OffsetDateTime.now(), Operation.UPSERT, new CatalogRemovedFromLiveView("testCatalog", 2L)
			);
			final AtomicReference<Subscription> subscriberSubscription = new AtomicReference<>();
			final AtomicInteger available = new AtomicInteger();
			final List<String> callbacks = new ArrayList<>(4);
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription = createSubscription(
				available::get,
				theSubscription -> {
					subscriberSubscription.set(theSubscription);
					theSubscription.request(1);
				},
				capture -> {
					if (capture.version() == hostCapture.version()) {
						callbacks.add("host");
						available.set(2);
						subscriberSubscription.get().request(2);
						callbacks.add("host callback finished");
					} else {
						callbacks.add("log " + capture.index());
					}
				}
			);

			if (pending) {
				subscription.deliverImmediate(hostCapture);
			}
			subscription.activate();
			if (!pending) {
				subscription.deliverImmediate(hostCapture);
			}

			assertNull(ChangeCaptureSubscriptionDemandTest.this.failure.get());
			assertEquals(List.of("host", "host callback finished", "log 0", "log 1"), callbacks);
		}

	}

	/**
	 * Creates a subscription with a bounded queue and a filler that resumes at the requested index.
	 *
	 * @param available   number of captures currently available at the first WAL version
	 * @param onSubscribe callback that can raise initial demand
	 * @param onNext      callback that records a delivered capture and may raise more demand
	 * @return the subscription before activation
	 */
	@Nonnull
	private DefaultChangeCaptureSubscription<ChangeSystemCapture> createSubscription(
		@Nonnull IntSupplier available,
		@Nonnull Consumer<Subscription> onSubscribe,
		@Nonnull Consumer<ChangeSystemCapture> onNext
	) {
		final OffsetDateTime now = OffsetDateTime.now();
		return new DefaultChangeCaptureSubscription<>(
			UUID.randomUUID(), 64, new WalPointerWithContent(1L, 0, ChangeCaptureContent.HEADER),
			new Subscriber<ChangeSystemCapture>() {
				@Override
				public void onSubscribe(@Nonnull Subscription subscription) {
					onSubscribe.accept(subscription);
				}

				@Override
				public void onNext(@Nonnull ChangeSystemCapture item) {
					onNext.accept(item);
				}

				@Override
				public void onError(@Nonnull Throwable throwable) {
					ChangeCaptureSubscriptionDemandTest.this.failure.set(throwable);
				}

				@Override
				public void onComplete() {
				}
			},
			this.executor,
			(pointer, subscription, queue) -> {
				this.fillAttempts.incrementAndGet();
				final int count = available.getAsInt();
				int index = pointer.index();
				while (index < count && queue.offer(new ChangeSystemCapture(1L, index, now, Operation.UPSERT, null))) {
					index++;
				}
			},
			capture -> { },
			subscriptionId -> { }
		);
	}

	/**
	 * Waits for the test to resume a callback on a delivery thread.
	 *
	 * @param latch gate controlled by the test thread
	 */
	private static void awaitCallback(@Nonnull CountDownLatch latch) {
		try {
			assertTrue(latch.await(30, SECONDS));
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}

	/**
	 * Creates a synthetic capture for the inline delivery loop.
	 *
	 * @param index mutation index within the version
	 * @return capture with a header and no mutation body
	 */
	@Nonnull
	private static ChangeSystemCapture capture(int index) {
		return new ChangeSystemCapture(1L, index, OffsetDateTime.now(), Operation.UPSERT, null);
	}

	/**
	 * Supplies default callbacks for tests that observe only part of the subscription lifecycle.
	 *
	 * @param <T> capture type
	 */
	private static class CaptureSubscriber<T extends ChangeCapture> implements Subscriber<T>, AutoCloseable {
		@Override
		public void onSubscribe(@Nonnull Subscription control) {
		}

		@Override
		public void onNext(@Nonnull T event) {
		}

		@Override
		public void onError(@Nonnull Throwable error) {
			throw new AssertionError(error);
		}

		@Override
		public void onComplete() {
		}

		@Override
		public void close() {
		}
	}
}
