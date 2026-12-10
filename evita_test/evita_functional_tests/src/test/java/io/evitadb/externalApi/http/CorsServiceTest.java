/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

import com.linecorp.armeria.common.AggregatedHttpResponse;
import com.linecorp.armeria.common.HttpHeaderNames;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.RequestHeaders;
import com.linecorp.armeria.common.RequestHeadersBuilder;
import com.linecorp.armeria.common.ResponseHeaders;
import com.linecorp.armeria.server.HttpService;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.externalApi.configuration.HeaderOptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies CORS preflight handling, including under a locale with different case mappings for ASCII letters.
 */
@DisplayName("CORS preflight contract tests")
@Tag(EXTERNAL_API)
@Tag(MANAGEMENT)
@Isolated("Changes the JVM default locale")
class CorsServiceTest {

	/**
	 * Sends preflights for the default client ID header and allowed methods with both cases of ASCII I.
	 */
	@DisplayName("Should accept the default client ID header and an allowed method under a Turkish default locale")
	@ParameterizedTest
	@CsvSource({
		"POST, POST, x-evitadb-clientid",
		"OPTIONS, options, X-EvitaDB-ClientID",
		"OPTIONS, OPTIONS, x-evitadb-clientid"
	})
	void shouldAcceptPreflightWhenDefaultLocaleIsTurkish(
		@Nonnull HttpMethod allowedMethod,
		@Nonnull String requestedMethod,
		@Nonnull String requestedHeader
	) throws Exception {
		final Locale originalLocale = Locale.getDefault();
		final Locale originalDisplayLocale = Locale.getDefault(Locale.Category.DISPLAY);
		final Locale originalFormatLocale = Locale.getDefault(Locale.Category.FORMAT);

		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));
			final CorsEndpoint endpoint = new CorsEndpoint(new HeaderOptions());
			endpoint.addMetadata(Set.of(allowedMethod), false, false);
			final HttpService service = endpoint.toHandler();
			final HttpRequest request = HttpRequest.of(
				RequestHeaders.builder(HttpMethod.OPTIONS, "/")
					.scheme("http")
					.authority("localhost")
					.add(HttpHeaderNames.ORIGIN, "http://localhost")
					.add(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, requestedMethod)
					.add(HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS, requestedHeader)
					.build()
			);

			final AggregatedHttpResponse response = service.serve(ServiceRequestContext.of(request), request)
				.aggregate().get(10, TimeUnit.SECONDS);
			final ResponseHeaders headers = response.headers();
			final List<String> allowedHeaders = headers.getAll(HttpHeaderNames.ACCESS_CONTROL_ALLOW_HEADERS).stream()
				.flatMap(value -> Arrays.stream(value.split(",", -1)))
				.map(String::trim)
				.sorted()
				.toList();

			assertEquals(HttpStatus.OK, response.status());
			assertEquals(List.of("*"), headers.getAll(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN));
			assertEquals(
				List.of(allowedMethod.name()),
				headers.getAll(HttpHeaderNames.ACCESS_CONTROL_ALLOW_METHODS)
			);
			assertEquals(
				List.of(
					"forwarded", "traceparent", "x-evitadb-clientid", "x-evitadb-label",
					"x-forwarded-for", "x-forwarded-uri", "x-real-ip"
				),
				allowedHeaders
			);
			assertEquals(List.of("300"), headers.getAll(HttpHeaderNames.ACCESS_CONTROL_MAX_AGE));
		} finally {
			Locale.setDefault(originalLocale);
			Locale.setDefault(Locale.Category.DISPLAY, originalDisplayLocale);
			Locale.setDefault(Locale.Category.FORMAT, originalFormatLocale);
		}
	}

	/**
	 * Verifies method validation and the method names advertised to browsers.
	 */
	@Nested
	@DisplayName("Preflight methods")
	class PreflightMethodsTest {

		/**
		 * Checks that each configured method is accepted and the response advertises all configured names.
		 */
		@DisplayName("Should advertise canonical method names when the requested method is allowed")
		@ParameterizedTest
		@ValueSource(strings = {"PUT", "DELETE", "PATCH", "put"})
		void shouldAdvertiseCanonicalMethodsWhenRequestedMethodIsAllowed(@Nonnull String requestedMethod)
			throws Exception {
			final AggregatedHttpResponse response = sendPreflight(requestedMethod);
			final Set<String> allowedMethods = response.headers().getAll(HttpHeaderNames.ACCESS_CONTROL_ALLOW_METHODS)
				.stream()
				.flatMap(value -> Arrays.stream(value.split(",", -1)))
				.map(String::trim)
				.collect(Collectors.toSet());

			assertEquals(HttpStatus.OK, response.status());
			assertEquals(Set.of("PUT", "DELETE", "PATCH"), allowedMethods);
		}

		/**
		 * Checks that a method outside the configured set is rejected even with an allowed request header.
		 */
		@Test
		@DisplayName("Should refuse a preflight when the requested method is disallowed")
		void shouldRefusePreflightWhenRequestedMethodIsDisallowed() throws Exception {
			assertEquals(HttpStatus.FORBIDDEN, sendPreflight("POST").status());
		}

		/**
		 * Sends a preflight for an endpoint configured for PUT, DELETE and PATCH.
		 */
		@Nonnull
		private AggregatedHttpResponse sendPreflight(@Nonnull String requestedMethod) throws Exception {
			final CorsEndpoint endpoint = new CorsEndpoint(new HeaderOptions());
			endpoint.addMetadata(Set.of(HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.PATCH), false, false);
			final HttpService service = endpoint.toHandler();
			final HttpRequest request = HttpRequest.of(
				RequestHeaders.builder(HttpMethod.OPTIONS, "/")
					.scheme("http")
					.authority("localhost")
					.add(HttpHeaderNames.ORIGIN, "http://localhost")
					.add(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, requestedMethod)
					.add(HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS, "x-evitadb-clientid")
					.build()
			);
			return service.serve(ServiceRequestContext.of(request), request).aggregate().get(10, TimeUnit.SECONDS);
		}
	}

	/**
	 * Verifies preflight validation with and without a request header list.
	 */
	@Nested
	@DisplayName("Preflight request headers")
	class PreflightRequestHeadersTest {

		/**
		 * Checks that an allowed method succeeds with a missing, blank, or allowed header list.
		 */
		@DisplayName("Should accept an allowed method when every requested header is allowed")
		@ParameterizedTest
		@NullAndEmptySource
		@ValueSource(strings = {" \t ", "x-evitadb-clientid", "x-evitadb-clientid , TraceParent"})
		void shouldAcceptPreflightWhenEveryRequestedHeaderIsAllowed(@Nullable String requestedHeaders)
			throws Exception {
			assertEquals(HttpStatus.OK, sendPreflight("DELETE", requestedHeaders).status());
		}

		/**
		 * Checks that method and header restrictions each reject a preflight independently, and that a field made
		 * only of delimiters is refused rather than read as requesting no headers.
		 */
		@DisplayName("Should refuse a preflight when the method or a requested header is disallowed")
		@ParameterizedTest
		@CsvSource({
			"DELETE, x-not-allowed",
			"DELETE, 'x-evitadb-clientid, x-not-allowed'",
			"DELETE, ','",
			"PATCH, x-evitadb-clientid",
			"PATCH,"
		})
		void shouldRefusePreflightWhenMethodOrHeaderIsDisallowed(
			@Nonnull String requestedMethod,
			@Nullable String requestedHeaders
		) throws Exception {
			assertEquals(HttpStatus.FORBIDDEN, sendPreflight(requestedMethod, requestedHeaders).status());
		}

		/**
		 * Checks that an empty first field does not bypass validation of a later field.
		 */
		@Test
		@DisplayName("Should refuse a disallowed header in a later field after an empty field")
		void shouldRefusePreflightWhenLaterFieldRequestsDisallowedHeader() throws Exception {
			assertEquals(HttpStatus.FORBIDDEN, sendPreflight("DELETE", "", "x-not-allowed").status());
		}

		/**
		 * Checks that allowed names can be supplied across multiple fields.
		 */
		@Test
		@DisplayName("Should accept repeated fields when every requested header is allowed")
		void shouldAcceptPreflightWhenRepeatedFieldsRequestAllowedHeaders() throws Exception {
			assertEquals(HttpStatus.OK, sendPreflight("DELETE", "x-evitadb-clientid", "traceparent").status());
		}

		/**
		 * Sends a preflight for an endpoint configured for DELETE and the default tracing headers.
		 * A null entry omits the request header field.
		 */
		@Nonnull
		private AggregatedHttpResponse sendPreflight(
			@Nonnull String requestedMethod,
			@Nullable String... requestedHeaderValues
		) throws Exception {
			final CorsEndpoint endpoint = new CorsEndpoint(new HeaderOptions());
			endpoint.addMetadata(Set.of(HttpMethod.DELETE), false, false);
			final HttpService service = endpoint.toHandler();
			final RequestHeadersBuilder requestHeaders = RequestHeaders.builder(HttpMethod.OPTIONS, "/")
				.scheme("http")
				.authority("localhost")
				.add(HttpHeaderNames.ORIGIN, "http://localhost")
				.add(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, requestedMethod);
			for (final String requestedHeaderValue : requestedHeaderValues) {
				if (requestedHeaderValue != null) {
					requestHeaders.add(HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS, requestedHeaderValue);
				}
			}
			final HttpRequest request = HttpRequest.of(requestHeaders.build());
			return service.serve(ServiceRequestContext.of(request), request).aggregate().get(10, TimeUnit.SECONDS);
		}
	}
}
