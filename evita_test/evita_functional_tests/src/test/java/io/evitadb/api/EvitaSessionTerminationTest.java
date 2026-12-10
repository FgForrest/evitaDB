/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.api;

import io.evitadb.api.exception.TransactionException;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCapture;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCaptureRequest;
import io.evitadb.api.requestResponse.cdc.HostSystemEvent;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaDescriptionMutation;
import io.evitadb.core.Evita;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.CollectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.atomic.AtomicInteger;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SESSION;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Verifies the termination effects of embedded sessions through their public lifecycle methods.
 */
@Tag(ENGINE)
@Tag(SESSION)
@DisplayName("Embedded session termination")
class EvitaSessionTerminationTest implements EvitaTestSupport {
	private final Map<UUID, Integer> terminationCounts = CollectionUtils.createConcurrentHashMap(2);
	private TestPaths paths;
	private Evita evita;
	private UUID failingSessionId;

	/**
	 * Creates a warming-up catalog with synchronous host-event delivery for counting schema notifications.
	 */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("EvitaSessionTerminationTest");
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths).build(),
			true,
			null,
			session -> {
				final UUID sessionId = session.getId();
				this.terminationCounts.merge(sessionId, 1, Integer::sum);
				if (sessionId.equals(this.failingSessionId)) {
					throw new IllegalStateException("Test termination callback failure");
				}
			},
			true
		);
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/**
	 * Releases the engine and its temporary data directories.
	 */
	@AfterEach
	void tearDown() {
		try {
			this.evita.close();
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/**
	 * Closing after a session-driven go-live must complete without repeating either termination effect.
	 */
	@Test
	@DisplayName("Runs the callback and sends the schema notification once when closed after go-live")
	void shouldRunTerminationEffectsOnceWhenClosedAfterGoLive() {
		final SchemaUpdateSubscriber schemaUpdates = new SchemaUpdateSubscriber();
		try (
			final ChangeCapturePublisher<ChangeSystemCapture> publisher = this.evita.registerSystemChangeCapture(
				ChangeSystemCaptureRequest.builder().hostArea().content(ChangeCaptureContent.BODY).build()
			)
		) {
			publisher.subscribe(schemaUpdates);
			final UUID sessionId;
			try (final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG)) {
				sessionId = session.getId();
				session.updateCatalogSchema(new ModifyCatalogSchemaDescriptionMutation("Updated during warm-up."));
				session.goLiveAndClose();
			}

			assertAll(
				() -> assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0), "termination callback count"),
				() -> assertEquals(1, schemaUpdates.count.get(), "catalog schema notification count")
			);
		}
	}

	/**
	 * Exercises both the warm-up flush and the transactional commit before repeating the close.
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Runs the callback once when a session closes normally")
	void shouldRunCallbackOnceWhenClosedNormally(@Nonnull CatalogState catalogState) {
		if (catalogState == CatalogState.ALIVE) {
			this.evita.makeCatalogAlive(TEST_CATALOG);
		}
		final UUID sessionId;
		try (final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG)) {
			assertEquals(catalogState, session.getCatalogState());
			sessionId = session.getId();
			session.updateCatalogSchema(new ModifyCatalogSchemaDescriptionMutation("Updated before close."));
			session.close();
			assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0));
		}
		assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0));
	}

	/**
	 * A caller-supplied callback can throw after registry removal in the go-live termination path.
	 */
	@Test
	@DisplayName("Keeps the session closed after a go-live termination callback throws")
	void shouldRunCallbackOnceWhenGoLiveTerminationThrows() {
		final UUID sessionId;
		try (final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG)) {
			sessionId = session.getId();
			this.failingSessionId = sessionId;
			final TransactionException failure = assertThrows(TransactionException.class, session::goLiveAndClose);
			assertInstanceOf(IllegalStateException.class, failure.getCause());
			assertFalse(session.isActive());
			assertTrue(this.evita.getSessionById(sessionId).isEmpty());
		}
		assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0));
		try (final EvitaSessionContract nextSession = this.evita.createReadWriteSession(TEST_CATALOG)) {
			assertEquals(CatalogState.WARMING_UP, nextSession.getCatalogState());
		}
	}

	/**
	 * Counts schema updates for the test catalog from the actual system change capture stream.
	 */
	private static final class SchemaUpdateSubscriber implements Subscriber<ChangeSystemCapture> {
		private final AtomicInteger count = new AtomicInteger();

		/** Requests the full host event stream. */
		@Override
		public void onSubscribe(@Nonnull Subscription subscription) {
			subscription.request(Long.MAX_VALUE);
		}

		/** Counts schema updates for the test catalog. */
		@Override
		public void onNext(@Nonnull ChangeSystemCapture capture) {
			if (capture.body() instanceof HostSystemEvent.CatalogSchemaUpdated update
				&& TEST_CATALOG.equals(update.catalogName())) {
				this.count.incrementAndGet();
			}
		}

		/** Fails the test if its capture publisher reports an error. */
		@Override
		public void onError(@Nonnull Throwable throwable) {
			fail(throwable);
		}

		/** Completes the subscription without additional work. */
		@Override
		public void onComplete() {
		}
	}
}
