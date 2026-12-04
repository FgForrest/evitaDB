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

package io.evitadb.core.session;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.InterruptedSessionCallException;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.observability.ObservabilityManager;
import io.evitadb.externalApi.observability.metric.MetricHandler;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.io.Serial;
import java.util.List;

import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SESSION;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises an actual woven interruption through the embedded session proxy.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Interrupted session calls")
@Tag(ENGINE)
@Tag(SESSION)
class SessionProxyInterruptionTest implements EvitaTestSupport {

	/**
	 * Verifies that the proxy logs the interrupt at DEBUG only and leaves error logging to the caller that knows why
	 * the query was interrupted.
	 */
	@Test
	@DisplayName("A woven interrupt is logged at DEBUG, never at ERROR")
	void shouldLogAtDebugOnlyWhenQueryIsInterrupted() {
		final Logger logger = (Logger) LoggerFactory.getLogger(EvitaSessionProxy.class);
		final Level previousLevel = logger.getLevel();
		final ListAppender<ILoggingEvent> appender = attachCurrentThreadAppender(logger);
		logger.setLevel(Level.DEBUG);
		try {
			final RuntimeException thrown = interruptSessionQuery();

			assertEquals(
				List.of(Level.DEBUG), appender.list.stream().map(ILoggingEvent::getLevel).toList(),
				"Session proxy log levels"
			);
			final ILoggingEvent event = appender.list.getFirst();
			assertTrue(
				event.getFormattedMessage().startsWith("Session call query was interrupted"),
				event.getFormattedMessage()
			);
			final ThrowableProxy logged = assertInstanceOf(ThrowableProxy.class, event.getThrowableProxy());
			assertSame(thrown.getCause(), logged.getThrowable());
		} finally {
			logger.setLevel(previousLevel);
			logger.detachAppender(appender);
			appender.stop();
		}
	}

	/**
	 * Verifies that monitoring skips the concrete exception emitted by the proxy, while a monitored control error
	 * passed the same way is counted - so the unchanged counter cannot come from an unreachable metric.
	 */
	@Test
	@DisplayName("A woven interrupt leaves the error counter unchanged")
	void shouldSkipErrorCounterWhenQueryIsInterrupted() {
		final RuntimeException thrown = interruptSessionQuery();
		final CountedControlError control = new CountedControlError();
		final String label = thrown.getClass().getSimpleName();
		final String controlLabel = control.getClass().getSimpleName();
		final double before = MetricHandler.EVITA_ERRORS_TOTAL.labelValues(label).get();
		final double controlBefore = MetricHandler.EVITA_ERRORS_TOTAL.labelValues(controlLabel).get();

		ObservabilityManager.evitaErrorEvent(thrown);
		ObservabilityManager.evitaErrorEvent(control);

		assertEquals(before, MetricHandler.EVITA_ERRORS_TOTAL.labelValues(label).get(), label + " was counted");
		assertEquals(
			controlBefore + 1, MetricHandler.EVITA_ERRORS_TOTAL.labelValues(controlLabel).get(),
			controlLabel + " was not counted"
		);
	}

	/**
	 * Verifies the types and checked cause available to existing embedded callers.
	 */
	@Test
	@DisplayName("The interrupted call preserves the internal error hierarchy and checked cause")
	void shouldPreserveInternalErrorTypeWhenQueryIsInterrupted() {
		final RuntimeException thrown = interruptSessionQuery();

		assertInstanceOf(EvitaInternalError.class, thrown);
		assertInstanceOf(GenericEvitaInternalError.class, thrown);
		assertInstanceOf(InterruptedException.class, thrown.getCause());
	}

	/**
	 * Verifies that an interrupt already translated by a nested session call passes through the enclosing session
	 * call without being reported again as an internal error.
	 */
	@Test
	@DisplayName("A nested interrupted call produces no ERROR log in the enclosing session call")
	void shouldSkipOuterProxyErrorLogWhenNestedCallIsInterrupted() {
		final Logger logger = (Logger) LoggerFactory.getLogger(EvitaSessionProxy.class);
		final ListAppender<ILoggingEvent> appender = attachCurrentThreadAppender(logger);
		final boolean wasInterrupted = Thread.interrupted();
		try {
			final TestPaths paths = createTestPaths("SessionProxyInterruptionTest-nested");
			try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
				// a catalog in warm-up admits a single session, so the nested session reads another catalog
				evita.defineCatalog("catalog");
				evita.defineCatalog("enclosingCatalog");
				final Query query = Query.query(collection("products"));
				try (final EvitaSessionContract nested = evita.createReadOnlySession("catalog")) {
					assertThrows(
						InterruptedSessionCallException.class,
						() -> evita.updateCatalog("enclosingCatalog", session -> {
							Thread.currentThread().interrupt();
							try {
								return nested.query(query, EntityReference.class);
							} finally {
								Thread.interrupted();
							}
						})
					);
				}
			} finally {
				cleanupTestPaths(paths);
			}

			final List<String> errors = appender.list.stream()
				.filter(event -> event.getLevel() == Level.ERROR)
				.map(ILoggingEvent::getFormattedMessage)
				.toList();
			assertEquals(List.of(), errors, "The enclosing session call logged the nested interrupt at ERROR");
		} finally {
			logger.detachAppender(appender);
			appender.stop();
			if (wasInterrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	/**
	 * Attaches an appender that keeps only the events logged on the calling thread. The proxy logger is shared by
	 * every test class running concurrently in the same JVM, so their events must not reach the assertions.
	 *
	 * @param logger the logger to capture
	 * @return the started appender; the caller detaches it from the logger and stops it
	 */
	@Nonnull
	private static ListAppender<ILoggingEvent> attachCurrentThreadAppender(@Nonnull Logger logger) {
		final Thread capturedThread = Thread.currentThread();
		final ListAppender<ILoggingEvent> appender = new ListAppender<>() {
			/**
			 * Captures message and thread details while the log event is still on the emitting thread, and drops
			 * events of other threads.
			 *
			 * @param event the event emitted by the session proxy
			 */
			@Override
			protected void append(@Nonnull ILoggingEvent event) {
				if (Thread.currentThread() == capturedThread) {
					event.prepareForDeferredProcessing();
					super.append(event);
				}
			}
		};
		appender.start();
		logger.addAppender(appender);
		return appender;
	}

	/**
	 * A monitored internal error whose metric label no other test uses, so that only this class moves its counter
	 * while test classes run concurrently.
	 */
	private static final class CountedControlError extends GenericEvitaInternalError {
		@Serial private static final long serialVersionUID = 1L;

		/**
		 * Creates the control error with a fixed public message.
		 */
		private CountedControlError() {
			super("Monitored control error.");
		}
	}

	/**
	 * Interrupts a normal query and clears the test interrupt before closing the session and engine.
	 *
	 * @return the failure produced by the proxied query
	 */
	@Nonnull
	private RuntimeException interruptSessionQuery() {
		final boolean wasInterrupted = Thread.interrupted();
		try {
			final TestPaths paths = createTestPaths("SessionProxyInterruptionTest");
			try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
				evita.defineCatalog("catalog");
				final Query query = Query.query(collection("products"));
				try (final EvitaSessionContract session = evita.createReadOnlySession("catalog")) {
					Thread.currentThread().interrupt();
					try {
						final RuntimeException thrown =
							assertThrows(RuntimeException.class, () -> session.query(query, EntityReference.class));
						assertTrue(Thread.currentThread().isInterrupted(), "The query cleared the interrupt flag");
						return thrown;
					} finally {
						Thread.interrupted();
					}
				}
			} finally {
				cleanupTestPaths(paths);
			}
		} finally {
			if (wasInterrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}
}
