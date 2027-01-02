/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2027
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

package io.evitadb.core;

import io.evitadb.core.ShutdownResult.Phase;
import io.evitadb.core.ShutdownResult.Status;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One monotonic budget shared by the initiating caller, deadline observer and executor drains.
 * Only the observer publishes to client code. A blocking completion listener cannot delay resource release
 * or prevent the synchronous caller from observing the deadline.
 */
@Slf4j
final class EngineShutdown {
	private final CompletableFuture<ShutdownResult> published = new CompletableFuture<>();
	private final AtomicReference<ShutdownResult> outcome = new AtomicReference<>();
	private final CountDownLatch finished = new CountDownLatch(1);
	private volatile Phase phase = Phase.STARTING;
	private volatile boolean closed;
	private long deadline;
	private long graceDeadline;

	/**
	 * Starts independent observation and cleanup after the engine has stopped admitting sessions.
	 *
	 * @param budget total time budget in nanoseconds
	 * @param cleanup teardown owned exclusively by the coordinator
	 */
	void start(long budget, @Nonnull Runnable cleanup) {
		this.deadline = System.nanoTime() + budget;
		this.graceDeadline = this.deadline - budget / 4;
		Thread.ofPlatform().daemon().name("evita-close-observer").start(() -> {
			try {
				Thread.ofPlatform().daemon().name("evita-close").start(() -> execute(cleanup));
			} catch (Throwable failure) {
				finish(new ShutdownResult(Status.FAILED, this.phase, failure));
			}
			final ShutdownResult result = awaitOutcome();
			this.published.complete(result);
			if (result.status() == Status.TIMED_OUT) {
				log.warn("Engine shutdown timed out during {}. Cleanup continues.", result.phase());
			}
		});
	}

	/** @param cleanup teardown owned exclusively by the coordinator */
	private void execute(@Nonnull Runnable cleanup) {
		try {
			cleanup.run();
			this.closed = true;
			finish(new ShutdownResult(Status.CLOSED, this.phase, null));
		} catch (Throwable failure) {
			finish(new ShutdownResult(Status.FAILED, this.phase, failure));
			log.error("Engine shutdown failed during {}", this.phase, failure);
		}
	}

	/** @return an independently cancellable view of the shared result */
	@Nonnull
	CompletionStage<ShutdownResult> result() {
		// Isolate each subscriber so a blocking synchronous callback cannot starve the other subscribers.
		return this.published.thenApplyAsync(
			result -> result,
			task -> Thread.ofPlatform().daemon().name("evita-close-result").start(task)
		).minimalCompletionStage();
	}

	/** @param phase operation about to begin */
	void enter(@Nonnull Phase phase) {
		this.phase = phase;
	}

	/** @return the first outcome, preserving the caller's interruption status */
	@Nonnull
	ShutdownResult awaitOutcome() {
		boolean interrupted = false;
		try {
			while (this.outcome.get() == null) {
				try {
					if (!this.finished.await(this.deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
						timeout();
					}
				} catch (InterruptedException ex) {
					interrupted = true;
				}
			}
			return this.outcome.get();
		} finally {
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	/**
	 * @param timeout independent caller wait budget
	 * @return whether cleanup succeeded, including after an earlier timeout
	 * @throws InterruptedException if the caller is interrupted
	 */
	boolean awaitClosed(@Nonnull Duration timeout) throws InterruptedException {
		if (timeout.isNegative()) {
			throw new IllegalArgumentException("The wait duration must be non-negative.");
		}
		return this.closed ||
			(this.finished.await(TimeUnit.NANOSECONDS.convert(timeout), TimeUnit.NANOSECONDS) && this.closed);
	}

	/**
	 * Escalates only after catalog and mutation drains. A worker ignoring interruption keeps storage locked.
	 *
	 * @param executor pool whose termination must precede storage release
	 */
	void stop(@Nonnull ExecutorService executor) {
		executor.shutdown();
		try {
			if (!executor.awaitTermination(this.graceDeadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
				for (Runnable dropped : executor.shutdownNow()) {
					if (dropped instanceof Future<?> pending) {
						pending.cancel(false);
					}
				}
				while (!executor.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)) {
					// The deadline observer remains independent of this eventual cleanup.
				}
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while waiting for engine workers.", ex);
		}
	}

	/** @param result actual teardown outcome */
	private void finish(@Nonnull ShutdownResult result) {
		if (this.deadline - System.nanoTime() <= 0) {
			timeout();
		}
		this.outcome.compareAndSet(null, result);
		this.finished.countDown();
	}

	/** Records a missed deadline once, regardless of which waiter noticed it first. */
	private void timeout() {
		this.outcome.compareAndSet(null, new ShutdownResult(Status.TIMED_OUT, this.phase, null));
	}
}
