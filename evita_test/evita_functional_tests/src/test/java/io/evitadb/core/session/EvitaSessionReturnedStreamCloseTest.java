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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.core.Evita;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SESSION;
import static io.evitadb.test.TestTags.STREAM;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Verifies session cleanup for streams returned by the mutation history API.
 */
@DisplayName("Closing sessions with returned streams")
@Tag(ENGINE)
@Tag(SESSION)
@Tag(STREAM)
class EvitaSessionReturnedStreamCloseTest implements EvitaTestSupport {
	private static final Duration REPEATED_CLOSE_TIMEOUT = Duration.ofSeconds(3);
	private TestPaths paths;
	private Evita evita;

	/**
	 * Starts a live catalog with one committed entity mutation in its history.
	 */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths(EvitaSessionReturnedStreamCloseTest.class.getSimpleName());
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey().updateVia(session);
			session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
		});
	}

	/**
	 * Closes the engine and removes its test storage.
	 */
	@AfterEach
	void tearDown() {
		try {
			if (this.evita != null) {
				this.evita.close();
			}
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/**
	 * The first stream close fails and the next stream and the session still close.
	 */
	@Test
	@DisplayName("should finish closing after the first stream close fails")
	void shouldFinishClosingWhenFirstStreamCloseFails() {
		final EvitaSessionContract session = this.evita.createReadOnlySession(TEST_CATALOG);
		final ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder().build();
		final IllegalStateException failure = new IllegalStateException("Stream close failed");
		final AtomicInteger closeAttempts = new AtomicInteger();
		final Runnable closeHandler = () -> {
			// The registry has no iteration order. Fail whichever stream the session closes first.
			if (closeAttempts.incrementAndGet() == 1) {
				throw failure;
			}
		};

		try (
			final Stream<ChangeCatalogCapture> forward =
				session.getMutationsHistoryForward(request).onClose(closeHandler);
			final Stream<ChangeCatalogCapture> reversed =
				session.getMutationsHistoryReversed(request).onClose(closeHandler)
		) {
			assertSame(failure, assertThrows(GenericEvitaInternalError.class, session::close).getCause());
			assertAll(
				() -> assertEquals(2, closeAttempts.get(), "The second stream must be closed"),
				() -> assertFalse(session.isActive(), "The session must be inactive"),
				() -> assertTimeoutPreemptively(REPEATED_CLOSE_TIMEOUT, session::close)
			);
		}
	}

	/**
	 * Later failures are suppressed on the original failure reported to the caller.
	 */
	@Test
	@DisplayName("should suppress a later stream close failure on the first failure")
	void shouldSuppressLaterStreamCloseFailureWhenBothFail() {
		final EvitaSessionContract session = this.evita.createReadOnlySession(TEST_CATALOG);
		final ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder().build();
		final IllegalStateException firstFailure = new IllegalStateException("First stream close failed");
		final AssertionError secondFailure = new AssertionError("Second stream close failed");
		final AtomicInteger closeAttempts = new AtomicInteger();
		final Runnable closeHandler = () -> {
			if (closeAttempts.incrementAndGet() == 1) {
				throw firstFailure;
			}
			throw secondFailure;
		};

		try (
			final Stream<ChangeCatalogCapture> forward =
				session.getMutationsHistoryForward(request).onClose(closeHandler);
			final Stream<ChangeCatalogCapture> reversed =
				session.getMutationsHistoryReversed(request).onClose(closeHandler)
		) {
			final Throwable failure = assertThrows(GenericEvitaInternalError.class, session::close).getCause();
			assertSame(firstFailure, failure);
			assertArrayEquals(new Throwable[]{secondFailure}, failure.getSuppressed());
			assertFalse(session.isActive());
		}
	}

	/**
	 * A normal close closes both streams once and allows a repeated close.
	 */
	@Test
	@DisplayName("should close both streams once when their close handlers succeed")
	void shouldCloseBothStreamsOnceWhenTheirCloseHandlersSucceed() {
		final EvitaSessionContract session = this.evita.createReadOnlySession(TEST_CATALOG);
		final ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder().build();
		final AtomicInteger closeAttempts = new AtomicInteger();

		try (
			final Stream<ChangeCatalogCapture> forward =
				session.getMutationsHistoryForward(request).onClose(closeAttempts::incrementAndGet);
			final Stream<ChangeCatalogCapture> reversed =
				session.getMutationsHistoryReversed(request).onClose(closeAttempts::incrementAndGet)
		) {
			session.close();
			assertEquals(2, closeAttempts.get());
			assertFalse(session.isActive());
			assertTimeoutPreemptively(REPEATED_CLOSE_TIMEOUT, session::close);
			assertEquals(2, closeAttempts.get());
		}
	}
}
