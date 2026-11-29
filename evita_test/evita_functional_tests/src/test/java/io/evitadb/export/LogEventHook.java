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

package io.evitadb.export;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.UnsynchronizedAppenderBase;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Appender that runs an action once, synchronously, at the first matching event a class logs, which lets a test
 * inject a concurrent operation at the exact statement that logs - for an export purge, between choosing a file and
 * deleting it.
 *
 * An event matches when it is logged on the thread that attached the hook, its formatted message starts with the
 * given prefix and contains the given fragment. The hook relies on the logger passing the event on at its configured
 * level, and Logback absorbs whatever an appender throws. A test must therefore call
 * {@link #assertActionCompleted(String)}: it fails when no event fired the hook - a renamed message, a raised level -
 * and it rethrows a failure of the action, which would otherwise end in Logback's status log while the test passed
 * without the injection. Close the hook before anything else logs the same message - an export service purges once
 * more on close.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class LogEventHook extends UnsynchronizedAppenderBase<ILoggingEvent> implements AutoCloseable {
	/**
	 * The logger the hook is attached to.
	 */
	private final Logger logger;
	/**
	 * The only thread whose events can fire the hook.
	 */
	private final Thread thread;
	/**
	 * The prefix a matching formatted message starts with.
	 */
	private final String messagePrefix;
	/**
	 * A fragment a matching formatted message contains, typically the identifier of a file.
	 */
	private final String messageFragment;
	/**
	 * The action run at the first matching event.
	 */
	private final Runnable action;
	/**
	 * Set once a matching event has fired the hook, before the action runs.
	 */
	private final AtomicBoolean fired = new AtomicBoolean();
	/**
	 * Set once the action has returned normally.
	 */
	private final AtomicBoolean completed = new AtomicBoolean();
	/**
	 * What the action threw, null while it has not failed.
	 */
	private final AtomicReference<Throwable> failure = new AtomicReference<>();

	/**
	 * Attaches a hook to the logger of the given class, armed for events logged on the calling thread.
	 *
	 * @param loggerOwner     the class whose logger is hooked
	 * @param messagePrefix   the prefix a matching formatted message starts with
	 * @param messageFragment a fragment a matching formatted message contains
	 * @param action          the action to run at the first matching event, on the logging thread
	 * @return the attached hook, to be closed by the caller
	 */
	@Nonnull
	public static LogEventHook attach(
		@Nonnull Class<?> loggerOwner,
		@Nonnull String messagePrefix,
		@Nonnull String messageFragment,
		@Nonnull Runnable action
	) {
		final org.slf4j.Logger logger = LoggerFactory.getLogger(loggerOwner);
		if (!(logger instanceof Logger logbackLogger)) {
			throw new IllegalStateException("A Logback backend is required to hook the log of " + loggerOwner + ".");
		}
		final LogEventHook hook = new LogEventHook(logbackLogger, messagePrefix, messageFragment, action);
		hook.start();
		logbackLogger.addAppender(hook);
		return hook;
	}

	/**
	 * Creates a hook bound to the calling thread; {@link #attach(Class, String, String, Runnable)} starts and
	 * attaches it.
	 *
	 * @param logger          the logger the hook is attached to
	 * @param messagePrefix   the prefix a matching formatted message starts with
	 * @param messageFragment a fragment a matching formatted message contains
	 * @param action          the action to run at the first matching event
	 */
	private LogEventHook(
		@Nonnull Logger logger,
		@Nonnull String messagePrefix,
		@Nonnull String messageFragment,
		@Nonnull Runnable action
	) {
		this.logger = logger;
		this.thread = Thread.currentThread();
		this.messagePrefix = messagePrefix;
		this.messageFragment = messageFragment;
		this.action = action;
	}

	/**
	 * Asserts that a matching event fired the hook and that the action then returned normally. A failure of the action
	 * is reported as the cause of the assertion error.
	 *
	 * @param description what the action does, used in the assertion messages
	 * @throws AssertionError when no matching event fired the hook, or when the action threw
	 */
	public void assertActionCompleted(@Nonnull String description) {
		assertTrue(this.fired.get(), "No matching event fired the hook, so this never ran: " + description);
		final Throwable actionFailure = this.failure.get();
		if (actionFailure != null) {
			fail("This failed inside the hook: " + description, actionFailure);
		}
		assertTrue(this.completed.get(), "This did not complete inside the hook: " + description);
	}

	/**
	 * Runs the action at the first matching event and records how it ended, because Logback would absorb anything
	 * thrown here.
	 *
	 * @param event the logged event, matched against the thread, the prefix and the fragment
	 */
	@Override
	protected void append(@Nonnull ILoggingEvent event) {
		if (Thread.currentThread() == this.thread && !this.fired.get()) {
			final String message = event.getFormattedMessage();
			if (message.startsWith(this.messagePrefix) && message.contains(this.messageFragment) &&
				this.fired.compareAndSet(false, true)) {
				try {
					this.action.run();
					this.completed.set(true);
				} catch (Throwable ex) {
					this.failure.set(ex);
				}
			}
		}
	}

	/**
	 * Detaches the hook from its logger and stops it.
	 */
	@Override
	public void close() {
		this.logger.detachAppender(this);
		stop();
	}
}
