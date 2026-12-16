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

import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCapture;
import io.evitadb.api.requestResponse.cdc.HostSystemEvent.CatalogRemovedFromLiveView;
import io.evitadb.api.requestResponse.cdc.Operation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.ENGINE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
		 * To check that the race still occurs, temporarily replace the loop in `serveDemand()` with a single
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

}
