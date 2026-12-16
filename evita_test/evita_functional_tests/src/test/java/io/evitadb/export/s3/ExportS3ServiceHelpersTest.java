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

package io.evitadb.export.s3;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.core.executor.ImmediateScheduledThreadPoolExecutor;
import io.evitadb.core.executor.PlanRecordingExecutor;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.management.FileManagementService;
import io.evitadb.export.s3.configuration.S3ExportOptions;
import io.evitadb.spi.export.model.ExportFileHandle;
import io.evitadb.utils.CollectionUtils;
import okhttp3.Headers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.export.s3.ExportS3Service.hasInlineMetadata;
import static io.evitadb.export.s3.ExportS3Service.normalizeMetadataNames;
import static io.evitadb.export.s3.ExportS3Service.toUserMetadataMap;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.EXPORT;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Exercises S3 user metadata, periodic cache reconciliation and its interaction with local exports.
 */
@DisplayName("S3 export metadata and cache reconciliation")
@Tag(CONTRACT)
@Tag(EXPORT)
class ExportS3ServiceHelpersTest {

	/**
	 * A missing bucket is created using the resolved region, and the service then lists it using the same client.
	 *
	 * @param configuredRegion the region in the export options, or `null` to omit it
	 * @param signingRegion the expected region in the bucket creation request's credential scope
	 * @param workDirectory the temporary directory used by file management
	 * @throws IOException if the local S3 endpoint cannot be started or closed
	 */
	@ParameterizedTest(name = "configured region = {0}")
	@CsvSource({"us-east-1, us-east-1", ", us-east-1", "eu-west-1, eu-west-1"})
	@DisplayName("Should create a missing bucket with a location constraint only outside us-east-1")
	void shouldCreateMissingBucketInResolvedRegion(
		@Nullable String configuredRegion,
		@Nonnull String signingRegion,
		@TempDir @Nonnull Path workDirectory
	) throws IOException {
		final String bucket = "missing-bucket";
		final String bucketPath = "/" + bucket;
		final String locationRequest = "GET " + bucketPath + "?location=";
		final List<String> requests = new CopyOnWriteArrayList<>();
		final AtomicReference<String> putBody = new AtomicReference<>();
		final AtomicReference<String> putAuthorization = new AtomicReference<>();
		final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		try {
			server.createContext("/", exchange -> {
				try (exchange) {
					final String method = exchange.getRequestMethod();
					final String query = exchange.getRequestURI().getRawQuery();
					final String request = method + " " + exchange.getRequestURI();
					requests.add(request);
					if (request.equals("HEAD " + bucketPath)) {
						exchange.sendResponseHeaders(404, -1);
					} else if (request.equals("PUT " + bucketPath)) {
						putBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
						putAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
						exchange.sendResponseHeaders(200, -1);
					} else if (request.equals(locationRequest)) {
						if (putBody.get() == null) {
							sendXmlResponse(exchange, 404, """
								<Error>
								  <Code>NoSuchBucket</Code>
								  <Message>The specified bucket does not exist</Message>
								</Error>
								""");
						} else {
							sendXmlResponse(exchange, 200, "<LocationConstraint/>");
						}
					} else if (query != null && query.contains("list-type=2")) {
						sendXmlResponse(exchange, 200, listing(bucket, List.of()));
					} else {
						exchange.sendResponseHeaders(200, "HEAD".equals(method) ? -1 : 0);
					}
				}
			});
			server.start();
			final S3ExportOptions.Builder options = S3ExportOptions.builder()
				.endpoint("http://127.0.0.1:" + server.getAddress().getPort())
				.accessKey("example-access-key")
				.secretKey("example-secret-key")
				.bucket(bucket);
			if (configuredRegion != null) {
				options.region(configuredRegion);
			}
			try (
				final Scheduler scheduler = new Scheduler(new ImmediateScheduledThreadPoolExecutor());
				final FileManagementService fileManagementService = new FileManagementService(
					StorageOptions.builder().workDirectory(workDirectory).build()
				);
				final ExportS3Service service = new ExportS3Service(options.build(), scheduler, fileManagementService)
			) {
				service.awaitInitialization();

				final List<String> requestsBeforeListing = configuredRegion == null ?
					List.of(locationRequest, "PUT " + bucketPath, locationRequest) :
					List.of("HEAD " + bucketPath, "PUT " + bucketPath);
				final int listingIndex = requestsBeforeListing.size();
				assertEquals(listingIndex + 1, requests.size(), requests::toString);
				assertEquals(requestsBeforeListing, requests.subList(0, listingIndex));
				final String listingRequest = requests.get(listingIndex);
				assertTrue(
					listingRequest.startsWith("GET " + bucketPath + "?") && listingRequest.contains("list-type=2"),
					requests::toString
				);

				final String authorization = putAuthorization.get();
				assertNotNull(authorization);
				assertTrue(authorization.matches("AWS4-HMAC-SHA256 Credential=[^,]+/" + signingRegion
					+ "/s3/aws4_request,.*"), authorization);
				final String body = putBody.get();
				if ("us-east-1".equals(signingRegion)) {
					assertEquals("", body);
				} else {
					assertTrue(body.contains("<CreateBucketConfiguration"), body);
					assertTrue(body.contains("<LocationConstraint>" + signingRegion + "</LocationConstraint>"), body);
				}
			}
		} finally {
			server.stop(0);
		}
	}

	/**
	 * The initial cache keeps entries from pages fetched before a transport failure.
	 *
	 * @param workDirectory the temporary directory used by file management
	 * @throws IOException if the local S3 endpoint cannot be started
	 */
	@Test
	@DisplayName("Should keep listed files when the next page fails in transport")
	void shouldKeepListedFilesWhenNextPageFailsInTransport(@TempDir @Nonnull Path workDirectory) throws IOException {
		assertInitialCacheKeepsListedFiles(workDirectory, HttpExchange::close, "keeping listed files");
	}

	/**
	 * The initial cache keeps entries from pages fetched before an S3 error response.
	 *
	 * @param workDirectory the temporary directory used by file management
	 * @throws IOException if the local S3 endpoint cannot be started
	 */
	@Test
	@DisplayName("Should keep listed files when the next page returns AccessDenied")
	void shouldKeepListedFilesWhenNextPageReturnsAccessDenied(@TempDir @Nonnull Path workDirectory) throws IOException {
		final String accessDenied = """
			<Error>
			  <Code>AccessDenied</Code>
			  <Message>Access Denied</Message>
			  <Resource>/partial-listing-bucket</Resource>
			  <RequestId>access-denied</RequestId>
			</Error>
			""";
		assertInitialCacheKeepsListedFiles(
			workDirectory, exchange -> sendXmlResponse(exchange, 403, accessDenied),
			"Failed to load metadata for S3 object"
		);
	}

	/**
	 * Starts a local S3 endpoint that serves a truncated first page and fails subsequent pages.
	 *
	 * @param workDirectory the temporary directory used by file management
	 * @param nextPage the handler for the second page and any retries
	 * @param expectedWarning the expected text in the listing failure warning
	 * @throws IOException if the local S3 endpoint cannot be started
	 */
	private static void assertInitialCacheKeepsListedFiles(
		@Nonnull Path workDirectory,
		@Nonnull HttpHandler nextPage,
		@Nonnull String expectedWarning
	) throws IOException {
		final String bucket = "partial-listing-bucket";
		final ListedExport first = new ListedExport(UUID.randomUUID(), OffsetDateTime.now());
		final String firstPage = listing(bucket, List.of(first), true, true, "next-page");
		final AtomicInteger listingRequests = new AtomicInteger();
		final Logger logger = (Logger) LoggerFactory.getLogger(ExportS3Service.class);
		final ListAppender<ILoggingEvent> warnings = new ListAppender<>();
		warnings.list = new CopyOnWriteArrayList<>();
		final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		try {
			server.createContext("/", exchange -> {
				try (exchange) {
					final String query = exchange.getRequestURI().getRawQuery();
					if (query == null || !query.contains("list-type=2")) {
						exchange.sendResponseHeaders(200, "HEAD".equals(exchange.getRequestMethod()) ? -1 : 0);
					} else if (listingRequests.incrementAndGet() == 1) {
						sendXmlResponse(exchange, 200, firstPage);
					} else {
						nextPage.handle(exchange);
					}
				}
			});
			server.start();
			final S3ExportOptions options = S3ExportOptions.builder()
				.endpoint("http://127.0.0.1:" + server.getAddress().getPort())
				.accessKey("example-access-key")
				.secretKey("example-secret-key")
				.bucket("partial-listing-bucket")
				.region("us-east-1")
				.build();
			warnings.start();
			logger.addAppender(warnings);
			final PlanRecordingExecutor executor = new PlanRecordingExecutor();
			try (
				final Scheduler scheduler = new Scheduler(executor);
				final FileManagementService fileManagementService = new FileManagementService(
					StorageOptions.builder().workDirectory(workDirectory).build()
				);
				final ExportS3Service service = new ExportS3Service(options, scheduler, fileManagementService)
			) {
				PlanRecordingExecutor.runAsScheduled(executor.getPlanned(1));
				service.awaitInitialization();

				assertEquals(first.key(), service.getFile(first.fileId()).orElseThrow().name());
				assertTrue(listingRequests.get() >= 2, "Expected at least two listing requests");
				assertTrue(warnings.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
					&& event.getFormattedMessage().contains(expectedWarning)));
			}
		} finally {
			server.stop(0);
			logger.detachAppender(warnings);
			warnings.stop();
		}
	}

	/**
	 * Sends an S3 XML response to a listing request.
	 *
	 * @param exchange the current HTTP exchange
	 * @param status the HTTP status code
	 * @param xml the XML response body
	 * @throws IOException if writing the response fails
	 */
	private static void sendXmlResponse(@Nonnull HttpExchange exchange, int status, @Nonnull String xml)
		throws IOException {
		final byte[] body = xml.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/xml");
		exchange.sendResponseHeaders(status, body.length);
		exchange.getResponseBody().write(body);
	}

	/**
	 * Builds a complete MinIO-style listing with inline user metadata.
	 *
	 * @param bucket the bucket name
	 * @param exports the objects to include
	 * @return the listing XML
	 */
	@Nonnull
	private static String listing(@Nonnull String bucket, @Nonnull List<ListedExport> exports) {
		return listing(bucket, exports, true, false, null);
	}

	/**
	 * Builds an S3 listing page with an ETag per object and optional MinIO user metadata.
	 *
	 * @param bucket the bucket name
	 * @param exports the objects on this page
	 * @param inlineMetadata whether the page includes user metadata
	 * @param truncated whether another page is required
	 * @param nextToken the continuation token, or null to omit it
	 * @return the listing XML
	 */
	@Nonnull
	private static String listing(
		@Nonnull String bucket, @Nonnull List<ListedExport> exports, boolean inlineMetadata,
		boolean truncated, @Nullable String nextToken
	) {
		final StringBuilder contents = new StringBuilder(320 * exports.size());
		for (final ListedExport export : exports) {
			final String metadata = inlineMetadata ? """
				    <UserMetadata>
				      <file-id>%s</file-id>
				      <name>%s</name>
				      <created>%s</created>
				    </UserMetadata>
				""".formatted(export.fileId(), export.name(), export.createdText()) : "";
			contents.append("""
				  <Contents>
				    <Key>%s</Key>
				    <LastModified>%s</LastModified>
				    <ETag>"%s"</ETag>
				    <Size>42</Size>
				%s  </Contents>
				""".formatted(export.key(), export.created().toInstant(), export.etag(), metadata));
		}
		final String token = nextToken == null ? "" :
			"<NextContinuationToken>" + nextToken + "</NextContinuationToken>";
		return """
			<ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
			  <Name>%s</Name>
			  <IsTruncated>%s</IsTruncated>
			  %s
			%s</ListBucketResult>
			""".formatted(bucket, truncated, token, contents);
	}

	/**
	 * Answers an object HEAD request with the supplied user metadata.
	 *
	 * @param exchange the current HTTP exchange
	 * @param metadata the user metadata to include, empty for an object with no user metadata
	 * @throws IOException if writing the response fails
	 */
	private static void sendObjectHead(
		@Nonnull HttpExchange exchange,
		@Nonnull Map<String, String> metadata
	) throws IOException {
		metadata.forEach((name, value) -> exchange.getResponseHeaders().set("x-amz-meta-" + name, value));
		exchange.getResponseHeaders().set("Content-Length", "42");
		exchange.getResponseHeaders().set("Last-Modified", "Thu, 01 Jan 2026 00:00:00 GMT");
		exchange.sendResponseHeaders(200, -1);
	}

	/**
	 * Returns the identifiers of the cached exports in the order of the first listing page.
	 *
	 * @param service the service to read
	 * @return the export identifiers, in listing order
	 */
	@Nonnull
	private static List<UUID> cachedFileIds(@Nonnull ExportS3Service service) {
		return service.listFilesToFetch(1, 10, Set.of()).getData().stream()
			.map(FileForFetch::fileId)
			.toList();
	}

	/**
	 * One version of an object that the local endpoint can serve in a listing or HEAD response.
	 *
	 * @param fileId the export identifier in user metadata
	 * @param created the creation time in user metadata
	 * @param key the exact key stored in the bucket
	 * @param name the export name in user metadata
	 * @param etag the unquoted ETag for this observation
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private record ListedExport(
		@Nonnull UUID fileId, @Nonnull OffsetDateTime created, @Nonnull String key, @Nonnull String name,
		@Nonnull String etag
	) {
		/**
		 * Creates a canonical text export using its key as the display name.
		 *
		 * @param fileId the UUID shared by the key and metadata
		 * @param created the timestamp used to order the export
		 */
		ListedExport(@Nonnull UUID fileId, @Nonnull OffsetDateTime created) {
			this(fileId, created, fileId + ".txt", fileId + ".txt", fileId.toString());
		}

		/**
		 * Returns the creation time in the format the service writes to the user metadata.
		 *
		 * @return the ISO offset date-time
		 */
		@Nonnull
		String createdText() {
			return this.created.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
		}
	}

	/**
	 * Runs a scenario with a five-second S3 request and socket read timeout, ample for loopback requests the scenario
	 * does not hold.
	 *
	 * @param workDirectory the temporary directory used by file management
	 * @param inlineMetadata whether list pages include MinIO user metadata
	 * @param scenario the steps that drive the service and endpoint
	 * @throws Exception if the endpoint or scenario fails
	 */
	private static void runReconciliationScenario(
		@Nonnull Path workDirectory, boolean inlineMetadata, @Nonnull ReconciliationScenario scenario
	) throws Exception {
		runReconciliationScenario(workDirectory, inlineMetadata, SECONDS.toMillis(5), scenario);
	}

	/**
	 * Runs a scenario in which the test chooses when each periodic task runs.
	 *
	 * @param workDirectory the temporary directory used by file management
	 * @param inlineMetadata whether list pages include MinIO user metadata
	 * @param timeoutMillis the S3 request and socket read timeout
	 * @param scenario the steps that drive the service and endpoint
	 * @throws Exception if the endpoint or scenario fails
	 */
	private static void runReconciliationScenario(
		@Nonnull Path workDirectory, boolean inlineMetadata, long timeoutMillis,
		@Nonnull ReconciliationScenario scenario
	) throws Exception {
		try (
			final ReconciliationFixture s3 = new ReconciliationFixture(inlineMetadata);
			final Scheduler scheduler = new Scheduler(s3.plans);
			final FileManagementService fileManagementService = new FileManagementService(
				StorageOptions.builder().workDirectory(workDirectory).build()
			);
			final ExportS3Service service = s3.openService(scheduler, fileManagementService, timeoutMillis)
		) {
			s3.assertServiceTasksPlanned();
			scenario.run(service, s3);
		}
	}

	/**
	 * Uses a bounded wait to coordinate a request or cache mutation with the test thread.
	 *
	 * @param latch the signal that permits the scenario to proceed
	 */
	private static void awaitSignal(@Nonnull CountDownLatch latch) {
		try {
			assertTrue(latch.await(10, SECONDS), "Timed out waiting for the scenario to release a request");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			fail("Interrupted while waiting for the scenario", e);
		}
	}

	/**
	 * Steps for a manually scheduled reconciliation test.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@FunctionalInterface
	private interface ReconciliationScenario {

		/**
		 * Exercises the service through the fixture.
		 *
		 * @param service the service whose cache can be inspected
		 * @param s3 the HTTP endpoint and controls for running the planned tasks
		 * @throws Exception if a fixture operation fails
		 */
		void run(@Nonnull ExportS3Service service, @Nonnull ReconciliationFixture s3) throws Exception;
	}

	/**
	 * Local S3 endpoint with independently controllable LIST, HEAD, PUT and DELETE responses.
	 * GET serves the contents of the objects available to HEAD.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private static final class ReconciliationFixture implements AutoCloseable {
		/** Bucket served by the endpoint. */
		private static final String BUCKET = "reconciliation-bucket";
		/** Request path for bucket-level operations. */
		private static final String BUCKET_PATH = "/" + BUCKET;
		/** ETag sent with the fixture's successful PUT response. */
		private static final String PUT_ETAG = "uploaded";
		/** Reconciliation is the second task the constructor plans, after purge. */
		private static final int RECONCILIATION_PLAN = 1;
		/** Planned tasks are run explicitly by the scenario. */
		private final PlanRecordingExecutor plans = new PlanRecordingExecutor();
		/** Allows other requests to proceed while the test holds one response. */
		private final ExecutorService httpExecutor =
			Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory());
		/** Runs manually chosen tasks and client operations that the scenario needs to overlap. */
		private final ExecutorService clients = Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory());
		/** Whether the listing response includes the MinIO metadata extension. */
		private final boolean inlineMetadata;
		/** The server providing the S3 responses. */
		private final HttpServer server;
		/** Number of LIST requests observed, including continuation requests. */
		private final AtomicInteger listings = new AtomicInteger();
		/** Counts requests that carry an `events` query parameter across the service lifetime. */
		private final AtomicInteger listenRequests = new AtomicInteger();
		/** Objects visible to HEAD, independent of the listing for testing inconsistent observations. */
		private final Map<String, ListedExport> heads = new ConcurrentHashMap<>();
		/** Override status for HEAD requests that fail for reasons other than an absent object. */
		private final Map<String, Integer> headErrors = new ConcurrentHashMap<>();
		/** Number of object HEAD requests per key. */
		private final Map<String, Integer> headRequests = new ConcurrentHashMap<>();
		/** Number of object DELETE requests per key. */
		private final Map<String, Integer> deleteRequests = new ConcurrentHashMap<>();
		/** Current response to LIST and continuation requests. */
		private final AtomicReference<HttpHandler> listResponse = new AtomicReference<>();
		/** Current response to an object or bucket HEAD. */
		private final AtomicReference<HttpHandler> headResponse = new AtomicReference<>(this::handleHead);
		/** Current response to an object DELETE. */
		private final AtomicReference<HttpHandler> deleteResponse = new AtomicReference<>(exchange -> {
			this.heads.remove(key(exchange));
			exchange.sendResponseHeaders(204, -1);
		});
		/** Current response to an object PUT. */
		private final AtomicReference<HttpHandler> putResponse = new AtomicReference<>(
			ReconciliationFixture::acknowledgeUpload
		);

		/**
		 * Binds a server to loopback with an initially empty bucket.
		 *
		 * @param inlineMetadata whether list pages should contain user metadata
		 * @throws IOException if the local server cannot bind
		 */
		private ReconciliationFixture(boolean inlineMetadata) throws IOException {
			this.inlineMetadata = inlineMetadata;
			setBucket();
			this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
			this.server.setExecutor(this.httpExecutor);
			this.server.createContext("/", this::handle);
			this.server.start();
		}

		/**
		 * Connects the service to this endpoint while leaving the planned tasks under test control.
		 *
		 * @param scheduler the scheduler backed by this fixture's plan recorder
		 * @param fileManagement the staging directory manager for local uploads
		 * @param timeoutMillis the request timeout, including time the test may hold a response
		 * @return the service whose lifetime the caller manages
		 */
		@Nonnull
		private ExportS3Service openService(
			@Nonnull Scheduler scheduler, @Nonnull FileManagementService fileManagement, long timeoutMillis
		) {
			return new ExportS3Service(
				S3ExportOptions.builder()
					.endpoint("http://127.0.0.1:" + this.server.getAddress().getPort())
					.accessKey("example-access-key")
					.secretKey("example-secret-key")
					.bucket(BUCKET)
					.region("us-east-1")
					.requestTimeoutInMillis(timeoutMillis)
					.build(),
				scheduler, fileManagement
			);
		}

		/**
		 * Extracts the exact object key from an object request.
		 *
		 * @param exchange the request sent to an object path
		 * @return the decoded object key
		 */
		@Nonnull
		private static String key(@Nonnull HttpExchange exchange) {
			return exchange.getRequestURI().getPath().substring(BUCKET_PATH.length() + 1);
		}

		/**
		 * Consumes an upload and sends the configured ETag.
		 *
		 * @param exchange the PUT request to acknowledge
		 * @throws IOException if reading the upload or responding fails
		 */
		private static void acknowledgeUpload(@Nonnull HttpExchange exchange) throws IOException {
			exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
			exchange.getResponseHeaders().set("ETag", '"' + PUT_ETAG + '"');
			exchange.sendResponseHeaders(200, -1);
		}

		/**
		 * Replaces the bucket with objects visible in both LIST and HEAD.
		 *
		 * @param exports the objects in the replacement bucket view
		 */
		private void setBucket(@Nonnull ListedExport... exports) {
			this.heads.clear();
			for (final ListedExport export : exports) {
				this.heads.put(export.key(), export);
			}
			setListing(exports);
		}

		/**
		 * Changes the complete LIST response independently of the HEAD responses.
		 *
		 * @param exports the objects listed by the endpoint
		 */
		private void setListing(@Nonnull ListedExport... exports) {
			this.listResponse.set(exchange -> sendPage(exchange, List.of(exports), false, null));
		}

		/**
		 * Lists an object with an empty MinIO metadata element, leaving its HEAD metadata independently available.
		 *
		 * @param export the object shown in the listing
		 */
		private void setListingWithEmptyMetadata(@Nonnull ListedExport export) {
			this.listResponse.set(exchange -> sendXmlResponse(
				exchange, 200, listing(BUCKET, List.of(export), false, false, null)
					.replace("</Contents>", "<UserMetadata/></Contents>")
			));
		}

		/**
		 * Responds with a listing page in the configured shape.
		 *
		 * @param exchange the LIST request to answer
		 * @param exports the objects on this page
		 * @param truncated whether another page is required
		 * @param nextToken the continuation token, or null if omitted
		 * @throws IOException if writing the response fails
		 */
		private void sendPage(
			@Nonnull HttpExchange exchange, @Nonnull List<ListedExport> exports, boolean truncated,
			@Nullable String nextToken
		) throws IOException {
			sendXmlResponse(exchange, 200, listing(BUCKET, exports, this.inlineMetadata, truncated, nextToken));
		}

		/**
		 * Counts listen, LIST and DELETE requests, answers a listen request with 405, dispatches the rest, and closes
		 * the exchange.
		 *
		 * @param exchange the incoming S3 request
		 * @throws IOException if serving the response fails
		 */
		private void handle(@Nonnull HttpExchange exchange) throws IOException {
			try (exchange) {
				final String query = exchange.getRequestURI().getRawQuery();
				if (query != null && Arrays.stream(query.split("&"))
					.anyMatch(parameter -> parameter.equals("events") || parameter.startsWith("events="))) {
					this.listenRequests.incrementAndGet();
					exchange.sendResponseHeaders(405, -1);
				} else if (query != null && query.contains("list-type=2")) {
					this.listings.incrementAndGet();
					this.listResponse.get().handle(exchange);
				} else {
					switch (exchange.getRequestMethod()) {
						case "HEAD" -> this.headResponse.get().handle(exchange);
						case "GET" -> handleGet(exchange);
						case "DELETE" -> {
							this.deleteRequests.merge(key(exchange), 1, Integer::sum);
							this.deleteResponse.get().handle(exchange);
						}
						case "PUT" -> this.putResponse.get().handle(exchange);
						default -> exchange.sendResponseHeaders(405, -1);
					}
				}
			}
		}

		/**
		 * Serves the object's exact key as its content, even when two objects have the same metadata.
		 *
		 * @param exchange the GET request to answer
		 * @throws IOException if sending the response fails
		 */
		private void handleGet(@Nonnull HttpExchange exchange) throws IOException {
			final String key = key(exchange);
			if (!this.heads.containsKey(key)) {
				exchange.sendResponseHeaders(404, -1);
				return;
			}
			final byte[] content = key.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, content.length);
			exchange.getResponseBody().write(content);
		}

		/**
		 * Counts and answers HEAD requests using the current per-key object or status override.
		 *
		 * @param exchange the HEAD request to answer
		 * @throws IOException if responding fails
		 */
		private void handleHead(@Nonnull HttpExchange exchange) throws IOException {
			if (BUCKET_PATH.equals(exchange.getRequestURI().getPath())) {
				exchange.sendResponseHeaders(200, -1);
				return;
			}
			final String key = key(exchange);
			this.headRequests.merge(key, 1, Integer::sum);
			final Integer status = this.headErrors.get(key);
			final ListedExport export = this.heads.get(key);
			if (status != null || export == null) {
				exchange.sendResponseHeaders(status == null ? 404 : status, -1);
			} else {
				exchange.getResponseHeaders().set("ETag", '"' + export.etag() + '"');
				sendObjectHead(exchange, Map.of(
					"file-id", export.fileId().toString(),
					"name", export.name(),
					"created", export.createdText()
				));
			}
		}

		/**
		 * Returns how many object HEAD requests the endpoint has received for the key.
		 *
		 * @param key the exact object key
		 * @return the number of HEAD requests, zero when the key was never requested
		 */
		private int headCount(@Nonnull String key) {
			return this.headRequests.getOrDefault(key, 0);
		}

		/** Checks that startup queues one purge and one reconciliation while the executor holds both. */
		private void assertServiceTasksPlanned() {
			assertEquals(2, this.plans.getQueue().size(), "Startup should queue exactly two tasks");
			assertEquals(1, this.plans.countPlans(this.plans.getFirstPlanned()));
			assertEquals(1, this.plans.countPlans(reconciliationTask()));
		}

		/**
		 * Returns the task that runs one reconciliation round.
		 *
		 * @return the second task planned by the service constructor
		 */
		@Nonnull
		private Runnable reconciliationTask() {
			return this.plans.getPlanned(RECONCILIATION_PLAN);
		}

		/** Runs reconciliation on the calling thread and verifies the task schedules its successor. */
		private void reconcile() {
			final Runnable task = reconciliationTask();
			final int previousPlans = this.plans.countPlans(task);
			PlanRecordingExecutor.runAsScheduled(task);
			assertEquals(previousPlans + 1, this.plans.countPlans(task));
		}

		/** Stops all HTTP responses and any workers left by an interrupted scenario. */
		@Override
		public void close() {
			this.server.stop(0);
			this.httpExecutor.shutdownNow();
			this.clients.shutdownNow();
			this.plans.shutdownNow();
		}
	}

	/**
	 * Covers metadata from HEAD responses and object listings.
	 */
	@Nested
	@DisplayName("S3 user metadata")
	class UserMetadataTest {
		/**
		 * Only S3 user metadata becomes map entries, with repeated values resolved by the header lookup.
		 */
		@Test
		@DisplayName("Should extract prefixed HEAD metadata with lowercased names and the last header value")
		void shouldExtractUserMetadataWhenHeadersContainMixedCaseAndDuplicates() {
			final Headers headers = Headers.of(
				"X-Amz-Meta-File-Id", "y",
				"x-amz-meta-file-id", "x",
				"X-Amz-Meta-Content-Type", "text/plain",
				"Content-Type", "application/octet-stream",
				"Content-Length", "42"
			);
			assertEquals(Map.of("file-id", "x", "content-type", "text/plain"), toUserMetadataMap(headers));
		}

		/**
		 * Lowercase prefixed keys lose the S3 metadata prefix.
		 */
		@Test
		@DisplayName("Should strip the S3 prefix from lowercase keys")
		void shouldStripAmzPrefixWhenNormalizingMetadataNames() {
			assertEquals(
				Map.of("file-id", "v1", "name", "v2"),
				normalizeMetadataNames(Map.of("x-amz-meta-file-id", "v1", "x-amz-meta-name", "v2"))
			);
		}

		/**
		 * Mixed-case prefixed keys are lowercased and lose the S3 metadata prefix.
		 */
		@Test
		@DisplayName("Should lowercase and strip the S3 prefix from mixed-case prefixed keys")
		void shouldLowercaseAndStripPrefixForMixedCaseMetadata() {
			assertEquals(
				Map.of("file-id", "v1", "name", "v2"),
				normalizeMetadataNames(Map.of("X-Amz-Meta-File-Id", "v1", "X-Amz-Meta-Name", "v2"))
			);
		}

		/**
		 * Mixed-case keys keep their full name and prefixed keys lose the prefix.
		 */
		@Test
		@DisplayName("Should normalize mixed-case and prefixed keys while retaining lowercase entries")
		void shouldNormalizeKeysWhenCaseOrPrefixDiffers() {
			final Map<String, String> metadata = CollectionUtils.createLinkedHashMap(4);
			metadata.put("name", "example.txt");
			metadata.put("File-Id", "x");
			metadata.put("X-Amz-Meta-Content-Type", "text/plain");
			metadata.put("origin", "test");
			assertEquals(
				Map.of("name", "example.txt", "file-id", "x", "content-type", "text/plain", "origin", "test"),
				normalizeMetadataNames(metadata)
			);
		}

		/**
		 * Callers receive the original map when all keys are normalized.
		 */
		@Test
		@DisplayName("Should return the original map when all keys are already normalized")
		void shouldReturnSameMapWhenMetadataAlreadyNormalized() {
			final Map<String, String> metadata = Map.of("file-id", "v1", "name", "v2");
			assertSame(metadata, normalizeMetadataNames(metadata));
		}

		/**
		 * Already normalized keys that follow a first key needing normalization keep their entries.
		 */
		@Test
		@DisplayName("Should keep normalized keys that follow a first key needing normalization")
		void shouldKeepNormalizedKeysWhenFirstKeyNeedsNormalization() {
			final Map<String, String> metadata = CollectionUtils.createLinkedHashMap(3);
			metadata.put("X-Amz-Meta-File-Id", "x");
			metadata.put("name", "example.txt");
			metadata.put("origin", "test");
			assertEquals(
				Map.of("file-id", "x", "name", "example.txt", "origin", "test"),
				normalizeMetadataNames(metadata)
			);
		}

		/**
		 * Treats a literal empty map like missing metadata. The SDK maps empty XML metadata elements to null.
		 */
		@Test
		@DisplayName("Should consider inline metadata available only when the map contains entries")
		void shouldTreatEmptyInlineMetadataMapAsAbsent() {
			assertFalse(hasInlineMetadata(null));
			assertFalse(hasInlineMetadata(Map.of()));
			assertTrue(hasInlineMetadata(Map.of("name", "export.txt")));
		}
	}

	/**
	 * Exercises periodic reconciliation through the HTTP requests the service sends to S3.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("S3 bucket reconciliation")
	class ReconciliationTest {

		/**
		 * Applies a direct bucket addition and removal on the next reconciliation round.
		 *
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should reflect external additions and removals on the next round")
		void shouldReconcileWhenBucketChangesExternally(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport kept = new ListedExport(UUID.randomUUID(), now.minusHours(2));
			final ListedExport removed = new ListedExport(UUID.randomUUID(), now.minusHours(3));
			final ListedExport added = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.setBucket(kept, removed);
				s3.reconcile();
				service.awaitInitialization();

				s3.setBucket(added, kept);
				assertEquals(List.of(kept.fileId(), removed.fileId()), cachedFileIds(service));
				s3.reconcile();
				assertEquals(2, s3.listings.get());
				assertEquals(List.of(added.fileId(), kept.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * The first reconciliation round after both uploads complete evicts the deleted export, refreshes the
		 * overwritten export and discovers the added export.
		 *
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture, upload or reconciliation scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should evict or refresh an export this server uploaded when the bucket changes it")
		void shouldReconcileExternalChangesToCompletedUploads(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.reconcile();
				service.awaitInitialization();

				final byte[] payload = "Payload for a completed S3 export upload.\n".getBytes(StandardCharsets.UTF_8);
				final ExportFileHandle removedHandle = service.storeFile("removed.txt", null, "text/plain", null);
				try (removedHandle) {
					removedHandle.outputStream().write(payload);
				}
				final FileForFetch removedUpload = removedHandle.fileForFetchFuture().get(10, SECONDS);
				final ExportFileHandle overwrittenHandle = service.storeFile("original.txt", null, "text/plain", null);
				try (overwrittenHandle) {
					overwrittenHandle.outputStream().write(payload);
				}
				final FileForFetch overwrittenUpload = overwrittenHandle.fileForFetchFuture().get(10, SECONDS);
				final List<UUID> uploadedIds = cachedFileIds(service);
				assertEquals(Set.of(removedUpload.fileId(), overwrittenUpload.fileId()), Set.copyOf(uploadedIds));

				final ListedExport overwritten = new ListedExport(
					overwrittenUpload.fileId(), overwrittenUpload.created(), overwrittenUpload.fileId() + ".txt",
					"overwritten.txt", "overwritten"
				);
				final ListedExport added = new ListedExport(UUID.randomUUID(), overwritten.created().plusMinutes(1));
				s3.setBucket(overwritten, added);
				s3.reconcile();
				final List<UUID> reconciledIds = cachedFileIds(service);
				final int expectedHeadCount = inlineMetadata ? 0 : 1;
				assertAll(
					() -> assertTrue(
						service.getFile(removedUpload.fileId()).isEmpty(), "Deleted upload still resolves"
					),
					() -> assertFalse(reconciledIds.contains(removedUpload.fileId()), "Deleted upload is still listed"),
					() -> assertEquals(
						overwritten.name(), service.getFile(overwritten.fileId()).orElseThrow().name()
					),
					() -> assertEquals(added.name(), service.getFile(added.fileId()).orElseThrow().name()),
					() -> assertEquals(List.of(added.fileId(), overwritten.fileId()), reconciledIds),
					() -> assertEquals(expectedHeadCount, s3.headCount(overwritten.key()), "Overwritten key HEADs"),
					() -> assertEquals(expectedHeadCount, s3.headCount(added.key()), "Added key HEADs")
				);
			});
		}

		/**
		 * Observes all endpoint requests from construction through the final purge on close.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture, upload, deletion or shutdown fails
		 */
		@Test
		@DisplayName("Should never request a bucket event stream during the service lifetime")
		void shouldNeverRequestBucketEventStream(@TempDir @Nonnull Path workDirectory) throws Exception {
			final ListedExport expired = new ListedExport(UUID.randomUUID(), OffsetDateTime.now().minusDays(8));
			try (
				final ReconciliationFixture s3 = new ReconciliationFixture(true);
				final Scheduler scheduler = new Scheduler(s3.plans);
				final FileManagementService fileManagement = new FileManagementService(
					StorageOptions.builder().workDirectory(workDirectory).build()
				)
			) {
				try (final ExportS3Service service = s3.openService(scheduler, fileManagement, SECONDS.toMillis(5))) {
					s3.assertServiceTasksPlanned();
					s3.reconcile();
					service.awaitInitialization();

					final ExportFileHandle handle = service.storeFile("local.txt", null, "text/plain", null);
					handle.close();
					final FileForFetch uploaded = handle.fileForFetchFuture().get(10, SECONDS);
					final ListedExport local = new ListedExport(
						uploaded.fileId(), uploaded.created(), uploaded.fileId() + ".txt",
						uploaded.name(), ReconciliationFixture.PUT_ETAG
					);
					s3.setBucket(local);
					s3.reconcile();
					assertEquals(List.of(local.fileId()), cachedFileIds(service));

					service.deleteFile(local.fileId());
					assertTrue(service.getFile(local.fileId()).isEmpty());
					s3.setBucket(expired);
					s3.reconcile();
					assertEquals(List.of(expired.fileId()), cachedFileIds(service));
				}

				assertAll(
					() -> assertEquals(0, s3.listenRequests.get(), "No request may include the events query parameter"),
					() -> assertEquals(3, s3.listings.get()),
					() -> assertEquals(1, s3.deleteRequests.getOrDefault(expired.key(), 0), "Final purge must run")
				);
			}
		}

		/**
		 * Preserves an omitted export when pagination stops on a failed request or an invalid page.
		 *
		 * @param failure the response that prevents the page walk from completing
		 * @param inlineMetadata whether successful pages carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@CsvSource({
			"denied,true", "denied,false", "malformed,true", "missing-token,true", "repeated-token,true"
		})
		@DisplayName("Should add from good pages and defer removals when the listing is incomplete")
		void shouldDeferRemovalsWhenListingIsIncomplete(
			@Nonnull String failure, boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport removed = new ListedExport(UUID.randomUUID(), now.minusHours(2));
			final ListedExport found = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport added = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.setBucket(removed);
				s3.reconcile();
				s3.heads.remove(removed.key());
				s3.heads.put(found.key(), found);
				s3.listResponse.set(exchange -> {
					final String query = exchange.getRequestURI().getRawQuery();
					if (!query.contains("continuation-token=")) {
						s3.sendPage(exchange, List.of(found), true, "next");
					} else {
						switch (failure) {
							case "denied" -> sendXmlResponse(exchange, 403, "<Error><Code>AccessDenied</Code></Error>");
							case "malformed" -> sendXmlResponse(exchange, 200, "<ListBucketResult>");
							case "missing-token" -> s3.sendPage(exchange, List.of(), true, null);
							case "repeated-token" -> s3.sendPage(exchange, List.of(), true, "next");
							default -> throw new IllegalArgumentException(failure);
						}
					}
				});
				final int listingsBefore = s3.listings.get();
				s3.reconcile();
				// Every failure is in the response to the continuation request, so the walk must have reached it.
				assertEquals(2, s3.listings.get() - listingsBefore, "LIST requests of the incomplete round");
				assertEquals(List.of(found.fileId(), removed.fileId()), cachedFileIds(service));

				s3.setBucket(added, found);
				s3.reconcile();
				assertEquals(List.of(added.fileId(), found.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * Follows continuation tokens through consecutive empty truncated pages before confirming removals.
		 *
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should finish the listing when consecutive truncated pages are empty")
		void shouldContinueWhenTruncatedPagesAreEmpty(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport removed = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport added = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.setBucket(removed);
				s3.reconcile();
				s3.heads.remove(removed.key());
				s3.heads.put(added.key(), added);
				s3.listResponse.set(exchange -> {
					final String query = exchange.getRequestURI().getRawQuery();
					if (query.contains("continuation-token=third")) {
						s3.sendPage(exchange, List.of(added), false, null);
					} else {
						final String nextToken = query.contains("continuation-token=") ? "third" : "second";
						s3.sendPage(exchange, List.of(), true, nextToken);
					}
				});
				s3.reconcile();
				assertEquals(4, s3.listings.get());
				assertEquals(List.of(added.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * Retries a failed metadata read on the next round and preserves other successful observations.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@Test
		@DisplayName("Should retry metadata for a newly listed key after a transient HEAD failure")
		void shouldRetryNewKeyWhenMetadataReadFails(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport delayed = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport added = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, false, (service, s3) -> {
				s3.reconcile();
				s3.setBucket(delayed, added);
				s3.headErrors.put(delayed.key(), 403);
				s3.reconcile();
				assertEquals(List.of(added.fileId()), cachedFileIds(service));

				s3.headErrors.remove(delayed.key());
				s3.reconcile();
				assertEquals(List.of(added.fileId(), delayed.fileId()), cachedFileIds(service));
				assertEquals(2, s3.headCount(delayed.key()));
			});
		}

		/**
		 * Refreshes metadata for a changed ETag using HEAD while leaving the descriptor in its previous position.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@Test
		@DisplayName("Should refresh an overwritten object when its listed ETag changes")
		void shouldRefreshMetadataWhenEtagChanges(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport original = new ListedExport(UUID.randomUUID(), now.minusHours(2));
			final ListedExport newer = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport overwritten = new ListedExport(
				original.fileId(), now, original.key(), "overwritten.txt", "replacement"
			);
			runReconciliationScenario(workDirectory, false, (service, s3) -> {
				s3.setBucket(original, newer);
				s3.reconcile();
				s3.setBucket(overwritten, newer);
				s3.reconcile();
				assertEquals("overwritten.txt", service.getFile(original.fileId()).orElseThrow().name());
				assertEquals(now, service.getFile(original.fileId()).orElseThrow().created());
				assertEquals(List.of(newer.fileId(), original.fileId()), cachedFileIds(service));
				assertEquals(2, s3.headCount(original.key()));
			});
		}

		/**
		 * Verifies that an overwritten export is evicted after HEAD and becomes ineligible for fetch and purge.
		 *
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should evict an export when HEAD confirms its key was overwritten by a foreign object")
		void shouldEvictExportWhenKeyIsOverwritten(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport original = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport foreign = new ListedExport(
				UUID.randomUUID(), original.created(), original.key(), original.name(), "replacement"
			);
			final ListedExport marker = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.setBucket(original);
				s3.reconcile();
				assertEquals(List.of(original.fileId()), cachedFileIds(service));
				s3.headRequests.clear();

				s3.setBucket(foreign, marker);
				s3.reconcile();
				assertEquals(1, s3.headCount(original.key()));
				assertTrue(service.getFile(original.fileId()).isEmpty());
				assertThrows(FileForFetchNotFoundException.class, () -> service.fetchFile(original.fileId()));

				service.purgeFiles(now.minusMinutes(30));
				assertEquals(0, s3.deleteRequests.getOrDefault(original.key(), 0));
				assertEquals(List.of(marker.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * Retains a cached export after a failed confirming HEAD and retries even when the listed ETag stays the same.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@Test
		@DisplayName("Should keep a cached export until HEAD confirms invalid inline metadata")
		void shouldRetryConfirmationWhenHeadFails(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport original = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport foreign = new ListedExport(
				UUID.randomUUID(), original.created(), original.key(), original.name(), "replacement"
			);
			final ListedExport marker = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, true, (service, s3) -> {
				s3.setBucket(original);
				s3.reconcile();
				assertEquals(List.of(original.fileId()), cachedFileIds(service));

				s3.setBucket(foreign, marker);
				s3.headErrors.put(original.key(), 403);
				s3.reconcile();
				assertEquals(1, s3.headCount(original.key()));
				assertEquals(List.of(marker.fileId(), original.fileId()), cachedFileIds(service));

				s3.headErrors.remove(original.key());
				s3.reconcile();
				assertEquals(2, s3.headCount(original.key()));
				assertEquals(List.of(marker.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * A HEAD with valid metadata supersedes an invalid inline observation of the same key.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@Test
		@DisplayName("Should refresh the cached export when HEAD contradicts invalid inline metadata")
		void shouldRefreshExportWhenHeadDisagreesWithListing(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport original = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport listed = new ListedExport(
				original.fileId(), original.created(), original.key(), "wrong-extension.zip", "listed"
			);
			final ListedExport current = new ListedExport(
				original.fileId(), original.created(), original.key(), "current.txt", "current"
			);
			runReconciliationScenario(workDirectory, true, (service, s3) -> {
				s3.setBucket(original);
				s3.reconcile();
				s3.heads.put(current.key(), current);
				s3.setListing(listed);
				s3.reconcile();
				assertEquals(1, s3.headCount(original.key()));
				assertEquals(current.name(), service.getFile(original.fileId()).orElseThrow().name());
			});
		}

		/**
		 * A noncanonical sibling copying the cached export's metadata cannot evict the original key.
		 *
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should keep the cached export fetchable when a sibling key copies its metadata")
		void shouldKeepExportWhenSiblingKeyCopiesMetadata(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport original = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport sibling = new ListedExport(
				original.fileId(), original.created(), original.key() + ".bak", original.name(), "sibling"
			);
			final ListedExport marker = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.setBucket(original);
				s3.reconcile();
				assertEquals(List.of(original.fileId()), cachedFileIds(service));

				s3.setBucket(original, sibling, marker);
				s3.reconcile();
				try (final InputStream contents = service.fetchFile(original.fileId())) {
					assertArrayEquals(original.key().getBytes(StandardCharsets.UTF_8), contents.readAllBytes());
				}
				assertEquals(List.of(marker.fileId(), original.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * An empty metadata element in a listed object still allows discovery through HEAD.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@Test
		@DisplayName("Should read metadata through HEAD when the listing contains an empty metadata element")
		void shouldReadHeadWhenInlineMetadataElementIsEmpty(@TempDir @Nonnull Path workDirectory) throws Exception {
			final ListedExport export = new ListedExport(UUID.randomUUID(), OffsetDateTime.now());
			runReconciliationScenario(workDirectory, true, (service, s3) -> {
				s3.reconcile();
				s3.heads.put(export.key(), export);
				s3.setListingWithEmptyMetadata(export);
				s3.reconcile();
				assertEquals(1, s3.headCount(export.key()));
				assertEquals(List.of(export.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * Distinguishes external exports from objects whose successful HEAD responses lack export metadata.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the endpoint or reconciliation fails
		 */
		@Test
		@DisplayName("Should discover an export with user metadata and skip an object without it")
		void shouldDiscoverOnlyObjectsWithExportMetadata(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport foreign = new ListedExport(UUID.randomUUID(), now.minusMinutes(1));
			final ListedExport export = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, false, (service, s3) -> {
				s3.reconcile();
				s3.setListing(foreign, export);
				s3.headResponse.set(exchange -> {
					if (ReconciliationFixture.key(exchange).equals(foreign.key())) {
						sendObjectHead(exchange, Map.of());
					} else {
						sendObjectHead(exchange, Map.of(
							"file-id", export.fileId().toString(),
							"name", "external.txt",
							"created", export.createdText(),
							"description", "Uploaded externally",
							"content-type", "text/plain",
							"origin", "EXT"
						));
					}
				});
				s3.reconcile();
				assertEquals(List.of(export.fileId()), cachedFileIds(service));
				final FileForFetch cached = service.getFile(export.fileId()).orElseThrow();
				assertEquals("external.txt", cached.name());
				assertEquals("Uploaded externally", cached.description());
				assertEquals("text/plain", cached.contentType());
				assertArrayEquals(new String[]{"EXT"}, cached.origin());
			});
		}

		/**
		 * Consecutive rounds with denied metadata reads share one warning, and recovery resets the warning series.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@Test
		@DisplayName("Should warn once per series of rounds with failed metadata reads")
		void shouldWarnOncePerSeriesOfMetadataReadFailures(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport denied = new ListedExport(UUID.randomUUID(), now.minusHours(2));
			final ListedExport alsoDenied = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport marker = new ListedExport(UUID.randomUUID(), now);
			final ListedExport laterDenied = new ListedExport(UUID.randomUUID(), now.plusMinutes(1));
			final ListedExport laterMarker = new ListedExport(UUID.randomUUID(), now.plusMinutes(2));
			final Logger logger = (Logger) LoggerFactory.getLogger(ExportS3Service.class);
			final ListAppender<ILoggingEvent> warnings = new ListAppender<>();
			warnings.list = new CopyOnWriteArrayList<>();
			warnings.start();
			logger.addAppender(warnings);
			try {
				runReconciliationScenario(workDirectory, false, (service, s3) -> {
					s3.setBucket(denied, alsoDenied);
					s3.headErrors.put(denied.key(), 403);
					s3.headErrors.put(alsoDenied.key(), 403);
					s3.reconcile();
					assertEquals(List.of(metadataReadWarning(2, denied.key())), metadataReadWarnings(warnings));

					s3.setBucket(denied, alsoDenied, marker);
					s3.reconcile();
					assertEquals(List.of(metadataReadWarning(2, denied.key())), metadataReadWarnings(warnings));
					assertEquals(List.of(marker.fileId()), cachedFileIds(service));

					s3.headErrors.clear();
					s3.reconcile();
					assertEquals(List.of(metadataReadWarning(2, denied.key())), metadataReadWarnings(warnings));
					assertEquals(
						List.of(marker.fileId(), alsoDenied.fileId(), denied.fileId()), cachedFileIds(service)
					);

					s3.setBucket(denied, alsoDenied, marker, laterDenied, laterMarker);
					s3.headErrors.put(laterDenied.key(), 403);
					s3.reconcile();
					assertEquals(
						List.of(metadataReadWarning(2, denied.key()), metadataReadWarning(1, laterDenied.key())),
						metadataReadWarnings(warnings)
					);
					assertEquals(
						List.of(laterMarker.fileId(), marker.fileId(), alsoDenied.fileId(), denied.fileId()),
						cachedFileIds(service)
					);
				});
			} finally {
				logger.detachAppender(warnings);
				warnings.stop();
			}
		}

		/**
		 * Formats the expected warning summary for the fixture's bucket.
		 *
		 * @param count the number of failed reads the warning should report
		 * @param key the example key from the failed reads
		 * @return the expected warning text
		 */
		@Nonnull
		private static String metadataReadWarning(int count, @Nonnull String key) {
			return "S3 metadata read failures in bucket %s (count %d, example key %s)"
				.formatted(ReconciliationFixture.BUCKET, count, key);
		}

		/**
		 * Returns the metadata warnings in order, ignoring other warning series and per-object debug messages.
		 *
		 * @param warnings the appender capturing service logs
		 * @return the formatted metadata warnings
		 */
		@Nonnull
		private static List<String> metadataReadWarnings(@Nonnull ListAppender<ILoggingEvent> warnings) {
			return warnings.list.stream()
				.filter(event -> event.getLevel() == Level.WARN && event.getMessage().startsWith("S3 metadata read"))
				.map(ILoggingEvent::getFormattedMessage)
				.toList();
		}

		/**
		 * Reuses observations from listing HEADs and local PUTs, including successfully validated foreign keys.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@Test
		@DisplayName("Should skip HEAD for known ETags and reconsider a foreign object when its ETag changes")
		void shouldSkipHeadWhenEtagWasAlreadyObserved(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport existing = new ListedExport(UUID.randomUUID(), now.minusHours(2));
			final UUID foreignId = UUID.randomUUID();
			final ListedExport foreign = new ListedExport(foreignId, now.minusHours(3), foreignId + ".txt",
				"foreign.zip", "foreign");
			final ListedExport added = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			runReconciliationScenario(workDirectory, false, (service, s3) -> {
				s3.setBucket(existing, foreign);
				s3.reconcile();
				final ExportFileHandle handle = service.storeFile("local.txt", null, "text/plain", null);
				handle.close();
				final FileForFetch uploaded = handle.fileForFetchFuture().get(10, SECONDS);
				final ListedExport local = new ListedExport(
					uploaded.fileId(), uploaded.created(), uploaded.fileId() + ".txt", "local.txt",
					ReconciliationFixture.PUT_ETAG
				);
				s3.setBucket(existing, foreign, local, added);
				s3.reconcile();
				assertAll(
					() -> assertEquals(1, s3.headCount(existing.key())),
					() -> assertEquals(1, s3.headCount(foreign.key())),
					() -> assertEquals(0, s3.headCount(local.key())),
					() -> assertEquals(
						List.of(local.fileId(), added.fileId(), existing.fileId()), cachedFileIds(service)
					)
				);

				final ListedExport converted = new ListedExport(
					foreignId, foreign.created(), foreign.key(), "converted.txt", "converted"
				);
				s3.setBucket(existing, converted, local, added);
				s3.reconcile();
				assertEquals("converted.txt", service.getFile(foreignId).orElseThrow().name());
				assertEquals(2, s3.headCount(foreign.key()));
			});
		}

		/**
		 * Preserves an omitted object when HEAD succeeds or yields an ambiguous permission failure.
		 *
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should keep missing keys when HEAD cannot confirm absence")
		void shouldKeepMissingKeyWhenHeadDoesNotConfirmAbsence(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport denied = new ListedExport(UUID.randomUUID(), now.minusHours(2));
			final ListedExport found = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport added = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.setBucket(denied, found);
				s3.reconcile();
				s3.headRequests.clear();
				s3.headErrors.put(denied.key(), 403);
				s3.heads.put(added.key(), added);
				s3.setListing(added);
				s3.reconcile();
				assertAll(
					() -> assertEquals(1, s3.headCount(found.key())),
					() -> assertEquals(1, s3.headCount(denied.key())),
					() -> assertEquals(List.of(added.fileId(), found.fileId(), denied.fileId()), cachedFileIds(service))
				);
			});
		}

		/**
		 * A complete listing without a single object evicts every cached export once HEAD confirms its absence.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@Test
		@DisplayName("Should evict every cached export when a complete listing comes back empty")
		void shouldEvictAllExportsWhenCompleteListingIsEmpty(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport older = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport newer = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, true, (service, s3) -> {
				s3.setBucket(older, newer);
				s3.reconcile();
				assertEquals(List.of(newer.fileId(), older.fileId()), cachedFileIds(service));
				s3.headRequests.clear();

				s3.setBucket();
				s3.reconcile();
				assertAll(
					() -> assertEquals(1, s3.headCount(older.key())),
					() -> assertEquals(1, s3.headCount(newer.key())),
					() -> assertEquals(List.of(), cachedFileIds(service))
				);
			});
		}

		/**
		 * Holds an older LIST or HEAD while PUT publishes. A stale version and a stale omission must both lose.
		 *
		 * @param listed whether the held round sees an older version of the uploaded object or omits its key
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the endpoint, upload or round fails
		 */
		@ParameterizedTest
		@CsvSource({"true,true", "true,false", "false,true", "false,false"})
		@DisplayName("Should preserve an upload published after reconciliation started")
		void shouldKeepUploadWhenRoundStartedEarlier(
			boolean listed, boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport marker = new ListedExport(UUID.randomUUID(), now.minusMinutes(1));
			runReconciliationScenario(workDirectory, inlineMetadata, SECONDS.toMillis(15), (service, s3) -> {
				s3.reconcile();
				final ExportFileHandle handle = service.storeFile("local.txt", null, "text/plain", null);
				final ListedExport stale = new ListedExport(
					handle.fileId(), now.minusHours(1), handle.fileId() + ".txt", "stale.txt", "stale"
				);
				final CountDownLatch requestStarted = new CountDownLatch(1);
				final CountDownLatch releaseObservation = new CountDownLatch(1);
				s3.setBucket(listed ? new ListedExport[]{stale, marker} : new ListedExport[]{marker});
				if (listed && !inlineMetadata) {
					// Hold HEAD after the initial generation check to exercise the check at publication.
					s3.headResponse.set(exchange -> {
						if (exchange.getRequestURI().getPath().endsWith("/" + stale.key())) {
							requestStarted.countDown();
							awaitSignal(releaseObservation);
						}
						s3.handleHead(exchange);
					});
				} else {
					final HttpHandler response = s3.listResponse.get();
					s3.listResponse.set(exchange -> {
						requestStarted.countDown();
						awaitSignal(releaseObservation);
						response.handle(exchange);
					});
				}
				final Future<?> round = s3.clients.submit(s3::reconcile);
				try {
					awaitSignal(requestStarted);
					handle.close();
					final FileForFetch uploaded = handle.fileForFetchFuture().get(10, SECONDS);
					assertEquals(uploaded.name(), service.getFile(handle.fileId()).orElseThrow().name());
				} finally {
					releaseObservation.countDown();
				}
				round.get(10, SECONDS);
				assertEquals("local.txt", service.getFile(handle.fileId()).orElseThrow().name());
				assertEquals(List.of(handle.fileId(), marker.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * Lets a round cache a remotely visible PUT before the upload completes and publishes its own descriptor.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or upload fails
		 */
		@Test
		@DisplayName("Should keep one export when reconciliation sees the object before PUT completes")
		void shouldCacheOneExportWhenRoundPrecedesUploadCompletion(
			@TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			runReconciliationScenario(workDirectory, true, SECONDS.toMillis(15), (service, s3) -> {
				s3.reconcile();
				final ExportFileHandle handle = service.storeFile("local.txt", null, "text/plain", null);
				final ListedExport inFlight = new ListedExport(
					handle.fileId(), now, handle.fileId() + ".txt", "bucket.txt", ReconciliationFixture.PUT_ETAG
				);
				final CountDownLatch putReceived = new CountDownLatch(1);
				final CountDownLatch releasePut = new CountDownLatch(1);
				s3.putResponse.set(exchange -> {
					putReceived.countDown();
					awaitSignal(releasePut);
					ReconciliationFixture.acknowledgeUpload(exchange);
				});
				handle.outputStream().write(new byte[]{1, 2, 3});
				handle.close();
				try {
					awaitSignal(putReceived);
					s3.setBucket(inFlight);
					s3.reconcile();
					assertFalse(handle.fileForFetchFuture().isDone());
					assertEquals(inFlight.name(), service.getFile(handle.fileId()).orElseThrow().name());
				} finally {
					releasePut.countDown();
				}
				final FileForFetch uploaded = handle.fileForFetchFuture().get(10, SECONDS);
				assertEquals(List.of(uploaded.fileId()), cachedFileIds(service));
				assertEquals("local.txt", service.getFile(uploaded.fileId()).orElseThrow().name());
				assertEquals(3L, service.getFile(uploaded.fileId()).orElseThrow().totalSizeInBytes());
			});
		}

		/**
		 * Reads the cache while rounds replace the same descriptor, until a fresh name is visible.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or a round fails
		 */
		@Test
		@DisplayName("Should keep an export visible while reconciliation updates it")
		void shouldKeepExportVisibleWhileRoundsUpdateIt(@TempDir @Nonnull Path workDirectory) throws Exception {
			final ListedExport original = new ListedExport(UUID.randomUUID(), OffsetDateTime.now());
			final int lastVersion = 50;
			runReconciliationScenario(workDirectory, true, (service, s3) -> {
				s3.setBucket(original);
				s3.reconcile();
				assertEquals(List.of(original.fileId()), cachedFileIds(service));

				final CountDownLatch firstRead = new CountDownLatch(1);
				final Future<?> rounds = s3.clients.submit(() -> {
					for (int version = 1; version <= lastVersion; version++) {
						s3.setListing(new ListedExport(
							original.fileId(), original.created(), original.key(), "version-" + version + ".txt",
							"version-" + version
						));
						if (version == 1) {
							// The first round lists only after the first read, so reads run while rounds update.
							final HttpHandler listing = s3.listResponse.get();
							s3.listResponse.set(exchange -> {
								awaitSignal(firstRead);
								listing.handle(exchange);
							});
						}
						s3.reconcile();
					}
				});
				int reads = 0;
				final long deadline = System.nanoTime() + SECONDS.toNanos(15);
				while (!rounds.isDone() && System.nanoTime() - deadline < 0) {
					assertTrue(service.getFile(original.fileId()).isPresent(), "Updating an export must be atomic");
					reads++;
					firstRead.countDown();
				}
				rounds.get(10, SECONDS);
				assertTrue(reads > 0, "The export must be read while the rounds run");
				final FileForFetch current = service.getFile(original.fileId()).orElseThrow();
				assertEquals("version-" + lastVersion + ".txt", current.name());
				assertEquals(lastVersion + 1, s3.listings.get());
			});
		}

		/**
		 * Blocks DELETE across the entire round so only the tombstone can prevent resurrection.
		 *
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should keep an export deleted while the remote deletion is pending")
		void shouldKeepExportDeletedWhenRemoteDeleteIsPending(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport removed = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport added = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, inlineMetadata, SECONDS.toMillis(15), (service, s3) -> {
				s3.setBucket(removed);
				s3.reconcile();
				final CountDownLatch deleteRequested = new CountDownLatch(1);
				final CountDownLatch releaseDelete = new CountDownLatch(1);
				s3.deleteResponse.set(exchange -> {
					deleteRequested.countDown();
					awaitSignal(releaseDelete);
					exchange.sendResponseHeaders(204, -1);
				});
				final Future<?> deletion = s3.clients.submit(() -> service.deleteFile(removed.fileId()));
				try {
					awaitSignal(deleteRequested);
					s3.setBucket(removed, added);
					s3.clients.submit(s3::reconcile).get(5, SECONDS);
					assertEquals(List.of(added.fileId()), cachedFileIds(service));
				} finally {
					releaseDelete.countDown();
				}
				deletion.get(10, SECONDS);
			});
		}

		/**
		 * Lets a round discover a held PUT, deletes its export, then completes the PUT after tombstone retirement.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@Test
		@DisplayName("Should keep a deleted export absent when its earlier PUT completes late")
		void shouldKeepExportDeletedWhenUploadCompletesLate(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport marker = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, false, SECONDS.toMillis(15), (service, s3) -> {
				s3.reconcile();
				final ExportFileHandle handle = service.storeFile("local.txt", null, "text/plain", null);
				final ListedExport inFlight = new ListedExport(
					handle.fileId(), now.minusMinutes(1), handle.fileId() + ".txt", "local.txt",
					ReconciliationFixture.PUT_ETAG
				);
				final CountDownLatch putReceived = new CountDownLatch(1);
				final CountDownLatch releasePut = new CountDownLatch(1);
				s3.putResponse.set(exchange -> {
					putReceived.countDown();
					awaitSignal(releasePut);
					ReconciliationFixture.acknowledgeUpload(exchange);
				});
				handle.close();
				try {
					awaitSignal(putReceived);
					s3.setBucket(inFlight);
					s3.reconcile();
					assertEquals(List.of(inFlight.fileId()), cachedFileIds(service));

					service.deleteFile(inFlight.fileId());
					s3.setBucket(marker);
					s3.reconcile();
				} finally {
					releasePut.countDown();
				}
				assertEquals(inFlight.fileId(), handle.fileForFetchFuture().get(10, SECONDS).fileId());
				assertEquals(List.of(marker.fileId()), cachedFileIds(service));

				// Seeing this ID again in a later round also proves the tombstone was retired.
				s3.setBucket(marker, inFlight);
				s3.reconcile();
				assertEquals(List.of(marker.fileId(), inFlight.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * Holds the final purge of `close()` on its DELETE, which is sent only after the closing flag is set. Neither
		 * an upload started in that window nor one whose PUT completes in it may enter the cache, and the purge still
		 * runs.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture, an upload or the shutdown fails
		 */
		@Test
		@DisplayName("Should not cache an upload that completes or starts after closing began")
		void shouldNotPublishUploadsOnceClosing(@TempDir @Nonnull Path workDirectory) throws Exception {
			final ListedExport expired = new ListedExport(UUID.randomUUID(), OffsetDateTime.now().minusDays(8));
			try (
				final ReconciliationFixture s3 = new ReconciliationFixture(true);
				final Scheduler scheduler = new Scheduler(s3.plans);
				final FileManagementService fileManagement = new FileManagementService(
					StorageOptions.builder().workDirectory(workDirectory).build()
				)
			) {
				try (final ExportS3Service service = s3.openService(scheduler, fileManagement, SECONDS.toMillis(15))) {
					s3.assertServiceTasksPlanned();
					s3.setBucket(expired);
					s3.reconcile();
					assertEquals(List.of(expired.fileId()), cachedFileIds(service));

					final ExportFileHandle early = service.storeFile("early.txt", null, "text/plain", null);
					final String earlyKey = early.fileId() + ".txt";
					final CountDownLatch putReceived = new CountDownLatch(1);
					final CountDownLatch releasePut = new CountDownLatch(1);
					s3.putResponse.set(exchange -> {
						if (ReconciliationFixture.key(exchange).equals(earlyKey)) {
							putReceived.countDown();
							awaitSignal(releasePut);
						}
						ReconciliationFixture.acknowledgeUpload(exchange);
					});
					// Closing the handle registers the publication of the early upload before closing begins.
					early.close();
					final CountDownLatch releasePurge = new CountDownLatch(1);
					final Future<?> closed;
					try {
						awaitSignal(putReceived);
						closed = startClosingWithHeldPurge(service, s3, releasePurge);

						final ExportFileHandle late = service.storeFile("late.txt", null, "text/plain", null);
						late.close();
						late.fileForFetchFuture().get(10, SECONDS);
						releasePut.countDown();
						early.fileForFetchFuture().get(10, SECONDS);
						assertAll(
							() -> assertTrue(
								service.getFile(late.fileId()).isEmpty(), "An upload started while closing was cached"
							),
							() -> assertTrue(
								service.getFile(early.fileId()).isEmpty(), "An upload finished while closing was cached"
							),
							() -> assertEquals(List.of(), cachedFileIds(service))
						);
					} finally {
						releasePut.countDown();
						releasePurge.countDown();
					}
					closed.get(10, SECONDS);
				}
				assertEquals(1, s3.deleteRequests.getOrDefault(expired.key(), 0), "The final purge must still run");
			}
		}

		/**
		 * Holds the LIST of a round under way until `close()` has set its closing flag and holds its final purge on a
		 * DELETE. The round must not apply what that listing shows, and the purge still runs.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture, the round or the shutdown fails
		 */
		@Test
		@DisplayName("Should not apply a round's observations once closing began")
		void shouldNotApplyRoundObservationsOnceClosing(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport expired = new ListedExport(UUID.randomUUID(), now.minusDays(8));
			final ListedExport added = new ListedExport(UUID.randomUUID(), now);
			try (
				final ReconciliationFixture s3 = new ReconciliationFixture(true);
				final Scheduler scheduler = new Scheduler(s3.plans);
				final FileManagementService fileManagement = new FileManagementService(
					StorageOptions.builder().workDirectory(workDirectory).build()
				)
			) {
				try (final ExportS3Service service = s3.openService(scheduler, fileManagement, SECONDS.toMillis(15))) {
					s3.assertServiceTasksPlanned();
					s3.setBucket(expired);
					s3.reconcile();
					assertEquals(List.of(expired.fileId()), cachedFileIds(service));

					s3.setBucket(expired, added);
					final HttpHandler listing = s3.listResponse.get();
					final CountDownLatch listReceived = new CountDownLatch(1);
					final CountDownLatch releaseList = new CountDownLatch(1);
					final CountDownLatch listAnswered = new CountDownLatch(1);
					s3.listResponse.set(exchange -> {
						listReceived.countDown();
						awaitSignal(releaseList);
						listing.handle(exchange);
						listAnswered.countDown();
					});
					// A task closed during its run plans no successor, which the check in `reconcile()` would require.
					final Future<?> round = s3.clients.submit(
						() -> PlanRecordingExecutor.runAsScheduled(s3.reconciliationTask())
					);
					final CountDownLatch releasePurge = new CountDownLatch(1);
					final Future<?> closed;
					try {
						// A round that starts once closing began returns before it lists, so this one lists first.
						awaitSignal(listReceived);
						closed = startClosingWithHeldPurge(service, s3, releasePurge);
						releaseList.countDown();
						round.get(10, SECONDS);
						awaitSignal(listAnswered);
						assertEquals(List.of(), cachedFileIds(service), "The round cached an export while closing");
					} finally {
						releaseList.countDown();
						releasePurge.countDown();
					}
					closed.get(10, SECONDS);
				}
				assertAll(
					() -> assertEquals(2, s3.listings.get()),
					() -> assertEquals(
						1, s3.deleteRequests.getOrDefault(expired.key(), 0), "The final purge must still run"
					)
				);
			}
		}

		/**
		 * Starts closing the service on a client thread and returns once its final purge has sent a DELETE, which the
		 * endpoint holds until the test opens `releasePurge`. By then `close()` has set its closing flag, because it
		 * sets it before it closes the tasks and purges, and the S3 client stays open until the DELETE is answered.
		 * The scenario must have cached an export older than the purge threshold.
		 *
		 * @param service the service to close
		 * @param s3 the endpoint whose DELETE responses are held
		 * @param releasePurge opened by the test to answer the held DELETE and let `close()` finish
		 * @return the future of the running `close()`
		 */
		@Nonnull
		private static Future<?> startClosingWithHeldPurge(
			@Nonnull ExportS3Service service, @Nonnull ReconciliationFixture s3, @Nonnull CountDownLatch releasePurge
		) {
			final CountDownLatch purgeStarted = new CountDownLatch(1);
			s3.deleteResponse.set(exchange -> {
				purgeStarted.countDown();
				awaitSignal(releasePurge);
				exchange.sendResponseHeaders(204, -1);
			});
			final Future<?> closed = s3.clients.submit(() -> {
				service.close();
				return null;
			});
			awaitSignal(purgeStarted);
			return closed;
		}

		/**
		 * A failed remote delete leaves the export eligible for discovery on the next round.
		 *
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should discover an export again when its remote deletion failed")
		void shouldRediscoverExportWhenRemoteDeleteFails(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final ListedExport existing = new ListedExport(UUID.randomUUID(), OffsetDateTime.now());
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.setBucket(existing);
				s3.reconcile();
				s3.deleteResponse.set(exchange ->
					sendXmlResponse(exchange, 403, "<Error><Code>AccessDenied</Code></Error>")
				);
				service.deleteFile(existing.fileId());
				assertTrue(service.getFile(existing.fileId()).isEmpty());

				s3.reconcile();
				assertEquals(List.of(existing.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * Rejects a mismatched suffix, a foreign prefix and every UUID spelling other than the canonical lower-case
		 * form, and accepts a canonical key without an extension. A non-canonical spelling costs no HEAD, because the
		 * service only writes keys starting with `UUID#toString`.
		 *
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should cache only canonical export keys")
		void shouldSkipNonCanonicalKeysWhenMetadataLooksValid(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final UUID wrongId = UUID.randomUUID();
			final UUID bareId = UUID.randomUUID();
			final UUID upperId = UUID.randomUUID();
			final ListedExport wrongSuffix = new ListedExport(
				wrongId, now, wrongId + ".tar.txt", "canonical.txt", "wrong-suffix"
			);
			final ListedExport foreign = new ListedExport(
				UUID.randomUUID(), now, "foreign.txt", "export.txt", "foreign"
			);
			// `UUID#fromString` accepts this short dash-separated form as a UUID.
			final ListedExport dated = new ListedExport(
				UUID.randomUUID(), now, "2024-12-15-01-02.txt", "export.txt", "dated"
			);
			final ListedExport upper = new ListedExport(
				upperId, now, upperId.toString().toUpperCase(Locale.ROOT) + ".txt", "export.txt", "upper"
			);
			final ListedExport extensionless = new ListedExport(bareId, now, bareId.toString(), "export", "bare");
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.setBucket(wrongSuffix, foreign, dated, upper, extensionless);
				s3.reconcile();
				assertAll(
					() -> assertEquals(0, s3.headCount(foreign.key())),
					() -> assertEquals(0, s3.headCount(dated.key()), dated.key()),
					() -> assertEquals(0, s3.headCount(upper.key()), upper.key()),
					() -> assertEquals(inlineMetadata ? 0 : 1, s3.headCount(wrongSuffix.key())),
					() -> assertEquals(List.of(bareId), cachedFileIds(service))
				);
			});
		}

		/**
		 * Releases initialization after a total listing failure and accepts exports on the next round.
		 *
		 * @param inlineMetadata whether the recovery listing carries user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should recover when the first round fails completely")
		void shouldListExportsWhenFirstRoundFailed(
			boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final ListedExport added = new ListedExport(UUID.randomUUID(), OffsetDateTime.now());
			runReconciliationScenario(workDirectory, inlineMetadata, (service, s3) -> {
				s3.listResponse.set(exchange ->
					sendXmlResponse(exchange, 403, "<Error><Code>AccessDenied</Code></Error>")
				);
				s3.reconcile();
				service.awaitInitialization();
				assertTrue(cachedFileIds(service).isEmpty());

				s3.setBucket(added);
				s3.reconcile();
				assertEquals(2, s3.listings.get());
				assertEquals(List.of(added.fileId()), cachedFileIds(service));
			});
		}
	}
}
