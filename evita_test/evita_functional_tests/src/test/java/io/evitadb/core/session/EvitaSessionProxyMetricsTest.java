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
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.core.Evita;
import io.evitadb.core.metric.event.session.ClosedEvent;
import io.evitadb.core.session.EvitaSessionProxy.SessionMethodTraits;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.OBSERVABILITY;
import static io.evitadb.test.TestTags.SESSION;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that the session proxy recognizes queries, mutations and traced calls although the observability
 * annotations live on the {@link EvitaSession} implementation and not on the proxied interface.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Session proxy observability")
@Tag(ENGINE)
@Tag(SESSION)
@Tag(OBSERVABILITY)
class EvitaSessionProxyMetricsTest implements EvitaTestSupport {
	private static final String CATALOG = "catalog";
	private static final String PRODUCT = "product";

	/**
	 * Resolution of method traits from the proxied interface methods.
	 */
	@Nested
	@DisplayName("Method traits")
	class MethodTraits {

		/**
		 * Verifies that a query method of the interface is recognized as a query.
		 *
		 * @throws NoSuchMethodException never, the method exists on the interface
		 */
		@Test
		@DisplayName("Interface query method is recognized as a query")
		void shouldRecognizeQueryWhenAnnotationIsOnImplementationOnly() throws NoSuchMethodException {
			final Method method = EvitaSessionContract.class.getMethod("query", Query.class, Class.class);
			assertFalse(method.isAnnotationPresent(io.evitadb.api.observability.trace.RepresentsQuery.class));

			assertEquals(new SessionMethodTraits(true, false, false), EvitaSessionProxy.resolveMethodTraits(method));
		}

		/**
		 * Verifies that a mutation method of the interface is recognized as a mutation.
		 *
		 * @throws NoSuchMethodException never, the method exists on the interface
		 */
		@Test
		@DisplayName("Interface mutation method is recognized as a mutation")
		void shouldRecognizeMutationWhenAnnotationIsOnImplementationOnly() throws NoSuchMethodException {
			final Method method = EvitaSessionContract.class.getMethod("upsertEntity", EntityMutation.class);

			// tracing of the method is not the subject here - upsertEntity happens to be traced as well
			final SessionMethodTraits traits = EvitaSessionProxy.resolveMethodTraits(method);
			assertTrue(traits.mutation(), "upsertEntity must be recognized as a mutation");
			assertFalse(traits.query(), "upsertEntity must not be recognized as a query");
		}

		/**
		 * Verifies that a traced method of the interface is recognized as traced.
		 *
		 * @throws NoSuchMethodException never, the method exists on the interface
		 */
		@Test
		@DisplayName("Interface method traced in the implementation is recognized as traced")
		void shouldRecognizeTracedMethodWhenAnnotationIsOnImplementationOnly() throws NoSuchMethodException {
			final Method method = EvitaSessionContract.class.getMethod("defineEntitySchema", String.class);

			assertTrue(EvitaSessionProxy.resolveMethodTraits(method).traced());
		}

		/**
		 * Verifies that a plain accessor counts neither as a query nor as a mutation.
		 *
		 * @throws NoSuchMethodException never, the method exists on the interface
		 */
		@Test
		@DisplayName("Plain accessor is neither query nor mutation")
		void shouldRecognizeNothingWhenMethodIsNotAnnotated() throws NoSuchMethodException {
			final Method method = EvitaSessionContract.class.getMethod("getCatalogName");

			assertEquals(new SessionMethodTraits(false, false, false), EvitaSessionProxy.resolveMethodTraits(method));
		}

		/**
		 * Verifies that the traits of a method are resolved only once.
		 *
		 * @throws NoSuchMethodException never, the method exists on the interface
		 */
		@Test
		@DisplayName("Traits are cached per method")
		void shouldReturnSameTraitsWhenResolvedRepeatedly() throws NoSuchMethodException {
			final Method method = EvitaSessionContract.class.getMethod("query", Query.class, Class.class);

			assertSame(EvitaSessionProxy.resolveMethodTraits(method), EvitaSessionProxy.resolveMethodTraits(method));
		}
	}

	/**
	 * Verifies that the session closed event of a real proxied session counts the queries and mutations performed.
	 */
	@Test
	@DisplayName("Proxied session counts its queries and mutations")
	void shouldCountQueriesAndMutationsWhenCalledThroughProxy() {
		final TestPaths paths = createTestPaths("EvitaSessionProxyMetricsTest");
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			evita.defineCatalog(CATALOG);
			try (final EvitaSessionContract session = evita.createReadWriteSession(CATALOG)) {
				session.defineEntitySchema(PRODUCT).updateVia(session);
				final EntityBuilder builder = session.createNewEntity(PRODUCT, 1);
				session.upsertEntity(builder);

				final Query query = Query.query(collection(PRODUCT));
				final List<EntityReference> references = session.queryList(query, EntityReference.class);
				final EvitaResponse<EntityReference> response = session.query(query, EntityReference.class);

				assertEquals(1, references.size());
				assertEquals(1, response.getTotalRecordCount());

				final ClosedEvent closedEvent = assertInstanceOf(
					EvitaSessionProxy.class, Proxy.getInvocationHandler(session)
				).getSessionClosedEvent();
				assertEquals(2, closedEvent.getQueries(), "Queries counted by the session proxy");
				assertEquals(1, closedEvent.getMutations(), "Mutations counted by the session proxy");
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}
}
