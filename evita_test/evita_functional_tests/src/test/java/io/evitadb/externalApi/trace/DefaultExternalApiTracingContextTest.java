/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025-2026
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

package io.evitadb.externalApi.trace;

import com.linecorp.armeria.client.ClientRequestContext;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.util.SafeCloseable;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.utils.ExternalApiTracingContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.OBSERVABILITY;

/**
 * Tests for {@link DefaultExternalApiTracingContext} verifying that the NOOP implementation directly invokes
 * the provided lambdas without tracing overhead.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@DisplayName("DefaultExternalApiTracingContext - NOOP passthrough")
@Tag(EXTERNAL_API)
@Tag(OBSERVABILITY)
class DefaultExternalApiTracingContextTest {

	@Test
	@DisplayName("returns Object.class as context type")
	void shouldReturnObjectClassAsContextType() {
		assertSame(Object.class, DefaultExternalApiTracingContext.INSTANCE.contextType());
	}

	@Test
	@DisplayName("returns itself for any header configuration")
	void shouldReturnItselfFromWithHeaders() {
		assertSame(
			DefaultExternalApiTracingContext.INSTANCE,
			DefaultExternalApiTracingContext.INSTANCE.withHeaders(new HeaderOptions())
		);
	}

	@Test
	@DisplayName("is what the provider returns for a context type no implementation handles")
	void shouldFallBackToDefaultContextForUnmatchedContextType() {
		assertSame(
			DefaultExternalApiTracingContext.INSTANCE,
			ExternalApiTracingContextProvider.getContext(String.class, new HeaderOptions())
		);
	}

	@Test
	@DisplayName("returns async lambda result directly")
	void shouldReturnAsyncLambdaResultDirectly() throws ExecutionException, InterruptedException {
		final DefaultExternalApiTracingContext ctx = DefaultExternalApiTracingContext.INSTANCE;
		final Object context = new Object();

		final CompletableFuture<String> result = ctx.executeWithinBlockAsync(
			"test", context, () -> CompletableFuture.completedFuture("result")
		);

		assertEquals("result", result.get());
	}

	@Test
	@DisplayName("runs runnable variant")
	void shouldRunRunnableVariant() {
		final DefaultExternalApiTracingContext ctx = DefaultExternalApiTracingContext.INSTANCE;
		final Object context = new Object();
		final AtomicBoolean called = new AtomicBoolean(false);

		ctx.executeWithinBlock("test", context, () -> called.set(true));

		assertTrue(called.get(), "Runnable should have been called");
	}

	@Test
	@DisplayName("returns supplier variant result")
	void shouldReturnSupplierVariant() {
		final DefaultExternalApiTracingContext ctx = DefaultExternalApiTracingContext.INSTANCE;
		final Object context = new Object();

		final String value = ctx.executeWithinBlock("test", context, () -> "value");

		assertEquals("value", value);
	}

	@Nested
	@DisplayName("convertClientId")
	class ConvertClientId {

		private final DefaultExternalApiTracingContext ctx = DefaultExternalApiTracingContext.INSTANCE;

		@Test
		@DisplayName("formats with valid client ID")
		void shouldFormatWithValidClientId() {
			assertEquals("GraphQL|my-client.1", this.ctx.convertClientId("GraphQL", "my-client.1"));
		}

		@Test
		@DisplayName("uses default when client ID is null")
		void shouldUseDefaultWhenClientIdIsNull() {
			assertEquals("REST|unknown", this.ctx.convertClientId("REST", null));
		}

		@Test
		@DisplayName("sanitizes special characters")
		void shouldSanitizeSpecialCharacters() {
			assertEquals("gRPC|client-name-1-2", this.ctx.convertClientId("gRPC", "client@name#1!2"));
		}

		@Test
		@DisplayName("sanitizes spaces")
		void shouldSanitizeSpaces() {
			assertEquals("REST|my-client", this.ctx.convertClientId("REST", "my client"));
		}

		@Test
		@DisplayName("handles empty client ID")
		void shouldHandleEmptyClientId() {
			assertEquals("REST|", this.ctx.convertClientId("REST", ""));
		}

		@Test
		@DisplayName("preserves allowed characters")
		void shouldPreserveAllowedCharacters() {
			assertEquals("REST|abc-XYZ_123.test", this.ctx.convertClientId("REST", "abc-XYZ_123.test"));
		}
	}

	@Nested
	@DisplayName("executeWithinBlockAsync default")
	class ExecuteWithinBlockAsyncDefault {

		@Test
		@DisplayName("propagates exceptional future")
		void shouldPropagateExceptionalFuture() {
			final DefaultExternalApiTracingContext ctx = DefaultExternalApiTracingContext.INSTANCE;
			final Object context = new Object();
			final RuntimeException cause = new RuntimeException("async fail");

			final CompletableFuture<String> failed = new CompletableFuture<>();
			failed.completeExceptionally(cause);

			final CompletableFuture<String> result = ctx.executeWithinBlockAsync(
				"test", context, () -> failed
			);

			assertTrue(result.isCompletedExceptionally(), "Result should be exceptionally completed");
			try {
				result.get();
			} catch (ExecutionException ex) {
				assertSame(cause, ex.getCause(), "Should propagate original cause");
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}
	}

	@Nested
	@DisplayName("currentRequestStart")
	class CurrentRequestStart {

		@Test
		@DisplayName("returns null when this thread is serving no request")
		void shouldReturnNullWhenNoRequestIsCurrent() {
			assertNull(ExternalApiTracingContext.currentRequestStart());
		}

		@Test
		@DisplayName("returns the start of the served request as epoch milliseconds")
		void shouldReturnTheStartOfTheServedRequest() {
			final ServiceRequestContext ctx = ServiceRequestContext.builder(
				HttpRequest.of(HttpMethod.GET, "/served")
			).build();

			try (SafeCloseable ignored = ctx.push()) {
				assertEquals(
					Long.toString(ctx.log().partial().requestStartTimeMillis()),
					ExternalApiTracingContext.currentRequestStart()
				);
			}
		}

		@Test
		@DisplayName("returns null under an outbound call with no served request behind it")
		void shouldReturnNullUnderARootlessOutboundCall() {
			final ClientRequestContext clientContext = ClientRequestContext.builder(
				HttpRequest.of(HttpMethod.GET, "/outbound")
			).build();
			assertNull(clientContext.root(), "the outbound call unexpectedly has a served request behind it");

			try (SafeCloseable ignored = clientContext.push()) {
				// it must not fall back to the current time: a thread that cannot see a served request is one the
				// request was handed to later, so "now" would under-report every duration derived from it
				assertNull(ExternalApiTracingContext.currentRequestStart());
			}
		}

		@Test
		@DisplayName("resolves an outbound call made inside a served request to that request")
		void shouldResolveANestedOutboundCallToTheServedRequest() {
			final ServiceRequestContext serviceContext = ServiceRequestContext.builder(
				HttpRequest.of(HttpMethod.GET, "/served")
			).build();

			try (SafeCloseable ignoredService = serviceContext.push()) {
				// Armeria resolves a client context's root at construction time, so a call made from inside a
				// served request keeps that request as its root - `ServiceRequestContext.currentOrNull()` does not
				// reject a client context, it resolves one to the request behind it
				final ClientRequestContext clientContext = ClientRequestContext.builder(
					HttpRequest.of(HttpMethod.GET, "/outbound")
				).build();
				assertSame(serviceContext, clientContext.root());

				try (SafeCloseable ignoredClient = clientContext.push()) {
					assertEquals(
						Long.toString(serviceContext.log().partial().requestStartTimeMillis()),
						ExternalApiTracingContext.currentRequestStart()
					);
				}
			}
		}
	}
}
