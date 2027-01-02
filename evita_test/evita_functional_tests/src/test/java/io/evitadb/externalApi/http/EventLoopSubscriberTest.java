/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026-2025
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

package io.evitadb.externalApi.http;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import io.netty.channel.DefaultEventLoop;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.STREAM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the subscription signal dispatcher's handling of a stopped socket loop.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Tag(EXTERNAL_API)
@Tag(STREAM)
@DisplayName("Socket event loop subscriber")
class EventLoopSubscriberTest {

	/** Verifies cancellation when the loop can no longer process signals. */
	@Nested
	@Tag(EXTERNAL_API)
	@Tag(STREAM)
	@DisplayName("Loop shutdown")
	class Shutdown {

		/**
		 * Sends a signal after the loop has shut down and checks the publisher and the log.
		 *
		 * @param alreadySubscribed whether onSubscribe reached the loop before shutdown
		 * @throws Exception when the event loop does not stop in time
		 */
		@ParameterizedTest(name = "already subscribed={0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("A rejected signal cancels the subscription and logs at debug level")
		void shouldCancelSubscriptionWhenLoopRejectsSignal(boolean alreadySubscribed) throws Exception {
			final Logger logger = (Logger) LoggerFactory.getLogger(EventLoopSubscriber.class);
			final Level previousLevel = logger.getLevel();
			final ListAppender<ILoggingEvent> events = new ListAppender<>();
			final DefaultEventLoop loop = new DefaultEventLoop();
			final AtomicBoolean cancelled = new AtomicBoolean();
			final AtomicBoolean subscribed = new AtomicBoolean();
			final Subscription upstream = new Subscription() {
				/**
				 * The test sends its signal without requesting events from a source.
				 *
				 * @param n the number of events requested
				 */
				@Override
				public void request(long n) {
				}

				/** Records the cancellation issued by the dispatcher. */
				@Override
				public void cancel() {
					cancelled.set(true);
				}
			};
			final EventLoopSubscriber<Integer> dispatch = new EventLoopSubscriber<>(new Subscriber<>() {
				/**
				 * Records that the target accepted the subscription on the loop.
				 *
				 * @param subscription the accepted subscription
				 */
				@Override
				public void onSubscribe(@Nonnull Subscription subscription) {
					subscribed.set(true);
				}

				/**
				 * A rejected event cannot reach the target.
				 *
				 * @param value the unexpected event
				 */
				@Override
				public void onNext(@Nonnull Integer value) {
					throw new AssertionError("The stopped loop delivered an event");
				}

				/**
				 * Fails if the target receives an unexpected error.
				 *
				 * @param failure the unexpected error
				 */
				@Override
				public void onError(@Nonnull Throwable failure) {
					throw new AssertionError(failure);
				}

				/** No upstream completion is sent in this test. */
				@Override
				public void onComplete() {
					throw new AssertionError("Unexpected completion");
				}
			}, loop);
			logger.setLevel(Level.DEBUG);
			events.start();
			logger.addAppender(events);
			try {
				if (alreadySubscribed) {
					dispatch.onSubscribe(upstream);
				}
				loop.shutdownGracefully(0, 0, TimeUnit.SECONDS).get(30, TimeUnit.SECONDS);
				if (alreadySubscribed) {
					dispatch.onNext(1);
				} else {
					dispatch.onSubscribe(upstream);
				}
				assertEquals(alreadySubscribed, subscribed.get());
				assertTrue(cancelled.get());
				assertEquals(List.of(Level.DEBUG), events.list.stream()
					.filter(event -> event.getThrowableProxy() instanceof ThrowableProxy proxy &&
						proxy.getThrowable() instanceof RejectedExecutionException)
					.map(ILoggingEvent::getLevel)
					.toList());
			} finally {
				logger.detachAppender(events);
				logger.setLevel(previousLevel);
				events.stop();
				loop.shutdownGracefully(0, 0, TimeUnit.SECONDS).get(30, TimeUnit.SECONDS);
			}
		}
	}
}
