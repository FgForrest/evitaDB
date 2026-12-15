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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.core.executor.ImmediateScheduledThreadPoolExecutor;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.management.FileManagementService;
import io.evitadb.export.s3.ExportS3Service.NotificationKind;
import io.evitadb.export.s3.configuration.S3ExportOptions;
import io.evitadb.spi.export.model.ExportFileHandle;
import io.evitadb.utils.CollectionUtils;
import io.minio.messages.NotificationRecords;
import okhttp3.Headers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static io.evitadb.export.s3.ExportS3Service.classifyNotification;
import static io.evitadb.export.s3.ExportS3Service.normalizeMetadataNames;
import static io.evitadb.export.s3.ExportS3Service.toUserMetadataMap;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.EXPORT;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Verifies S3 notification classification, user metadata handling, and initial export cache loading.
 */
@DisplayName("S3 export notifications, metadata, and initial cache loading")
@Tag(CONTRACT)
@Tag(EXPORT)
class ExportS3ServiceHelpersTest {

	/**
	 * Queued line that ends the listen stream. It never carries a record, because the listener skips blank lines.
	 */
	private static final String END_OF_NOTIFICATIONS = "";

	/**
	 * Concrete creation events all trigger a cache refresh for the object.
	 *
	 * @param eventName the creation event name
	 */
	@ParameterizedTest
	@ValueSource(strings = {
		"s3:ObjectCreated:Put", "s3:ObjectCreated:CompleteMultipartUpload", "s3:ObjectCreated:Copy", "ObjectCreated:Put"
	})
	@DisplayName("Should create or update a cache entry for a concrete creation event")
	void shouldCreateOrUpdateWhenEventCreatesObject(@Nonnull String eventName) {
		assertEquals(NotificationKind.CREATE_OR_UPDATE, classifyNotification(eventName), eventName);
	}

	/**
	 * A deletion or delete marker triggers removal from the cache.
	 *
	 * @param eventName the removal event name
	 */
	@ParameterizedTest
	@ValueSource(strings = {"s3:ObjectRemoved:Delete", "s3:ObjectRemoved:DeleteMarkerCreated", "ObjectRemoved:Delete"})
	@DisplayName("Should remove a cache entry for a concrete removal event")
	void shouldRemoveWhenEventRemovesObject(@Nonnull String eventName) {
		assertEquals(NotificationKind.REMOVE, classifyNotification(eventName), eventName);
	}

	/**
	 * Access and restore events, empty names and missing names do not affect the cache.
	 *
	 * @param eventName an unrelated or empty event name, or `null`
	 */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"s3:ObjectAccessed:Get", "ObjectAccessed:Get", "s3:ObjectRestore:Post", "s3:", ""})
	@DisplayName("Should ignore unrelated or missing event names")
	void shouldIgnoreWhenEventNameIsUnrelatedOrMissing(@Nullable String eventName) {
		assertEquals(NotificationKind.IGNORE, classifyNotification(eventName));
	}

	/**
	 * Subscription wildcards are classified by their prefixes if passed to the classifier.
	 *
	 * @param eventName the wildcard event name
	 * @param expected the expected cache operation
	 */
	@ParameterizedTest
	@CsvSource({"s3:ObjectCreated:*, CREATE_OR_UPDATE", "s3:ObjectRemoved:*, REMOVE"})
	@DisplayName("Should classify subscription wildcards by their prefixes")
	void shouldClassifyByPrefixWhenNameIsSubscriptionWildcard(
		@Nonnull String eventName,
		@Nonnull NotificationKind expected
	) {
		assertEquals(expected, classifyNotification(eventName));
	}

	/**
	 * The notification fixture format exposes the event name and the raw object key in MinIO 9.
	 *
	 * @throws Exception if the notification cannot be deserialized
	 */
	@Test
	@DisplayName("Should read concrete event names and raw keys from notification JSON")
	void shouldReadConcreteEventNameAndRawKeyWhenDeserializingNotification() throws Exception {
		final NotificationRecords records = new ObjectMapper().readValue(
			"""
				{"Records":[
				  {"eventName":"s3:ObjectCreated:Put","s3":{"object":{"key":"file%2Bname+example.txt"}}},
				  {"eventName":"s3:ObjectRemoved:Delete","s3":{}}
				]}
				""",
			NotificationRecords.class
		);
		final NotificationRecords.Event creation = records.events().getFirst();
		assertEquals(NotificationKind.CREATE_OR_UPDATE, classifyNotification(creation.eventName()));
		assertEquals("file%2Bname+example.txt", creation.object().key());
		assertNull(records.events().getLast().object());
	}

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
				assertEquals(listingIndex + 2, requests.size(), requests::toString);
				assertEquals(requestsBeforeListing, requests.subList(0, listingIndex));
				final String listingRequest = requests.get(listingIndex);
				assertTrue(
					listingRequest.startsWith("GET " + bucketPath + "?") && listingRequest.contains("list-type=2"),
					requests::toString
				);
				assertTrue(requests.getLast().startsWith("GET " + bucketPath + "?")
					&& requests.getLast().contains("events="), requests::toString);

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
	 * Upload completion replaces the cache entry published by the creation notification.
	 *
	 * @param workDirectory the temporary directory used by file management
	 * @throws Exception if the fixture or export upload fails
	 */
	@Test
	@DisplayName("Should cache one export when its creation notification is handled before upload completion")
	void shouldCacheOneExportWhenCreationNotificationPrecedesUploadCompletion(
		@TempDir @Nonnull Path workDirectory
	) throws Exception {
		final String bucket = "notification-race-bucket";
		final String bucketPath = "/" + bucket;
		final AtomicReference<ExportS3Service> serviceRef = new AtomicReference<>();
		final CompletableFuture<UploadedExport> uploadedObject = new CompletableFuture<>();
		final CompletableFuture<Void> notificationCached = new CompletableFuture<>();
		final CountDownLatch closeNotifications = new CountDownLatch(1);
		final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		// The listen stream, PUT and notification HEAD must be served concurrently.
		final ExecutorService httpExecutor = Executors.newFixedThreadPool(3, Thread.ofPlatform().daemon().factory());
		try {
			server.setExecutor(httpExecutor);
			server.createContext(bucketPath, exchange -> {
				try (exchange) {
					final String query = exchange.getRequestURI().getRawQuery();
					final String path = exchange.getRequestURI().getPath();
					final String method = exchange.getRequestMethod();
					if (query != null && query.contains("events=")) {
						exchange.getResponseHeaders().set("Content-Type", "application/json");
						exchange.sendResponseHeaders(200, 0);
						final String key = uploadedObject.get(30, SECONDS).key();
						final String record = """
							{"Records":[{"eventName":"s3:ObjectCreated:Put","s3":{"object":{"key":"%s"}}}]}
							""".formatted(key);
						final OutputStream notifications = exchange.getResponseBody();
						notifications.write(record.getBytes(StandardCharsets.UTF_8));
						notifications.flush();
						closeNotifications.await();
					} else if (query != null && query.contains("list-type=2")) {
						sendXmlResponse(exchange, 200, """
							<ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
							  <Name>%s</Name>
							  <IsTruncated>false</IsTruncated>
							</ListBucketResult>
							""".formatted(bucket));
					} else if ("PUT".equals(method)) {
						final long size = exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
						final String key = path.substring(bucketPath.length() + 1);
						final UUID fileId = UUID.fromString(
							exchange.getRequestHeaders().getFirst("x-amz-meta-file-id")
						);
						final Map<String, List<String>> metadata = CollectionUtils.createHashMap(6);
						exchange.getRequestHeaders().forEach((name, values) -> {
							if (name.toLowerCase(Locale.ROOT).startsWith("x-amz-meta-")) {
								metadata.put(name, List.copyOf(values));
							}
						});
						uploadedObject.complete(new UploadedExport(key, size, metadata));
						// Withhold the PUT response until the notification has inserted this export.
						await("creation notification adds the export to the cache").atMost(30, SECONDS)
							.until(() -> serviceRef.get().getFile(fileId).isPresent());
						notificationCached.complete(null);
						exchange.getResponseHeaders().set("ETag", "\"test-etag\"");
						exchange.sendResponseHeaders(200, -1);
					} else if ("HEAD".equals(method)) {
						final UploadedExport uploaded = uploadedObject.getNow(null);
						if (bucketPath.equals(path)) {
							exchange.sendResponseHeaders(200, -1);
						} else if (uploaded != null && path.equals(bucketPath + "/" + uploaded.key())) {
							exchange.getResponseHeaders().putAll(uploaded.metadata());
							exchange.getResponseHeaders().set("Content-Length", Long.toString(uploaded.size()));
							exchange.getResponseHeaders().set("Last-Modified", "Thu, 01 Jan 2026 00:00:00 GMT");
							exchange.sendResponseHeaders(200, -1);
						} else {
							exchange.sendResponseHeaders(404, -1);
						}
					} else {
						exchange.sendResponseHeaders(405, -1);
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					notificationCached.completeExceptionally(e);
				} catch (Exception e) {
					notificationCached.completeExceptionally(e);
				}
			});
			server.start();
			final S3ExportOptions options = S3ExportOptions.builder()
				.endpoint("http://127.0.0.1:" + server.getAddress().getPort())
				.accessKey("example-access-key")
				.secretKey("example-secret-key")
				.bucket(bucket)
				.region("us-east-1")
				.requestTimeoutInMillis(SECONDS.toMillis(60))
				.build();
			try (
				final Scheduler scheduler = new Scheduler(
					new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().factory())
				);
				final FileManagementService fileManagementService = new FileManagementService(
					StorageOptions.builder().workDirectory(workDirectory).build()
				);
				final ExportS3Service service = new ExportS3Service(options, scheduler, fileManagementService)
			) {
				try {
					serviceRef.set(service);
					service.awaitInitialization();
					final ExportFileHandle handle = service.storeFile("export.txt", null, "text/plain", null);
					try (final OutputStream output = handle.outputStream()) {
						output.write("export content".getBytes(StandardCharsets.UTF_8));
					}
					notificationCached.get(60, SECONDS);
					final FileForFetch uploaded = handle.fileForFetchFuture().get(30, SECONDS);
					final long count = service.listFilesToFetch(1, 10, Set.of()).getData().stream()
						.filter(file -> file.fileId().equals(uploaded.fileId()))
						.count();
					assertEquals(1, count, "The uploaded export should appear exactly once in the cache");
				} finally {
					uploadedObject.cancel(false);
					closeNotifications.countDown();
				}
			}
		} finally {
			server.stop(0);
			httpExecutor.shutdownNow();
		}
	}

	/**
	 * Object key, size and user metadata recorded from the PUT and used by the listen and HEAD responses.
	 */
	private record UploadedExport(@Nonnull String key, long size, @Nonnull Map<String, List<String>> metadata) {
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
		final UUID fileId = UUID.fromString("5ab4f158-f2eb-46aa-90e8-50a6b48de300");
		final String firstPage = """
			<ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
			  <Name>partial-listing-bucket</Name>
			  <IsTruncated>true</IsTruncated>
			  <NextContinuationToken>next-page</NextContinuationToken>
			  <Contents>
			    <Key>first.txt</Key>
			    <LastModified>%2$s</LastModified>
			    <Size>42</Size>
			    <UserMetadata>
			      <file-id>%1$s</file-id>
			      <name>first.txt</name>
			      <created>%2$s</created>
			    </UserMetadata>
			  </Contents>
			</ListBucketResult>
			""".formatted(fileId, Instant.now());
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
			try (
				final Scheduler scheduler = new Scheduler(new ImmediateScheduledThreadPoolExecutor());
				final FileManagementService fileManagementService = new FileManagementService(
					StorageOptions.builder().workDirectory(workDirectory).build()
				);
				final ExportS3Service service = new ExportS3Service(options, scheduler, fileManagementService)
			) {
				service.awaitInitialization();

				assertEquals("first.txt", service.getFile(fileId).orElseThrow().name());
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
	 * Starts a local S3 endpoint that lists the given exports, answers object HEAD requests with their user metadata
	 * and streams the queued notification lines to the bucket listener. Then runs the scenario against a service
	 * connected to the endpoint, and shuts both down.
	 *
	 * @param workDirectory   the temporary directory used by file management
	 * @param listedExports   the exports in the initial listing
	 * @param headMetadata    returns the user metadata of the requested object, or `null` for a missing object
	 * @param scenario        the steps run once the service has loaded the listing
	 * @throws Exception if the endpoint, the service or the scenario fails
	 */
	private static void runListenerScenario(
		@Nonnull Path workDirectory,
		@Nonnull List<ListedExport> listedExports,
		@Nonnull Function<String, Map<String, String>> headMetadata,
		@Nonnull ListenerScenario scenario
	) throws Exception {
		runListenerScenario(
			workDirectory, listedExports, headMetadata,
			new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().factory()), () -> true, scenario
		);
	}

	/**
	 * Runs a listener scenario with control over task scheduling and whether the endpoint accepts a subscription.
	 *
	 * @param workDirectory   the temporary directory used by file management
	 * @param listedExports   the exports in the initial listing
	 * @param headMetadata    returns the user metadata of the requested object, or `null` for a missing object
	 * @param executor        the executor for the service's scheduled tasks
	 * @param acceptsListen   whether to stream notifications or respond with `NotImplemented`
	 * @param scenario        the steps run once the service has loaded the listing
	 * @throws Exception if the endpoint, the service or the scenario fails
	 */
	private static void runListenerScenario(
		@Nonnull Path workDirectory,
		@Nonnull List<ListedExport> listedExports,
		@Nonnull Function<String, Map<String, String>> headMetadata,
		@Nonnull ScheduledThreadPoolExecutor executor,
		@Nonnull BooleanSupplier acceptsListen,
		@Nonnull ListenerScenario scenario
	) throws Exception {
		final String bucket = "notification-listener-bucket";
		final String bucketPath = "/" + bucket;
		final BlockingQueue<String> notifications = new LinkedBlockingQueue<>();
		final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		// The listen stream stays open while the object HEAD requests are served.
		final ExecutorService httpExecutor = Executors.newFixedThreadPool(3, Thread.ofPlatform().daemon().factory());
		try {
			server.setExecutor(httpExecutor);
			server.createContext(bucketPath, exchange -> {
				try (exchange) {
					final String query = exchange.getRequestURI().getRawQuery();
					final String path = exchange.getRequestURI().getPath();
					if (query != null && query.contains("events=")) {
						if (!acceptsListen.getAsBoolean()) {
							sendXmlResponse(exchange, 501, """
								<Error><Code>NotImplemented</Code><Message>Notifications unavailable</Message></Error>
								""");
							return;
						}
						exchange.getResponseHeaders().set("Content-Type", "application/json");
						exchange.sendResponseHeaders(200, 0);
						final OutputStream stream = exchange.getResponseBody();
						while (true) {
							final String line = notifications.take();
							if (line.equals(END_OF_NOTIFICATIONS)) {
								break;
							}
							stream.write((line + "\n").getBytes(StandardCharsets.UTF_8));
							stream.flush();
						}
					} else if (query != null && query.contains("list-type=2")) {
						sendXmlResponse(exchange, 200, listing(bucket, listedExports));
					} else if (!"HEAD".equals(exchange.getRequestMethod())) {
						exchange.sendResponseHeaders(405, -1);
					} else if (bucketPath.equals(path)) {
						exchange.sendResponseHeaders(200, -1);
					} else {
						final String key = path.substring(bucketPath.length() + 1);
						final Map<String, String> metadata = headMetadata.apply(key);
						if (metadata == null) {
							exchange.sendResponseHeaders(404, -1);
						} else {
							sendObjectHead(exchange, metadata);
						}
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			});
			server.start();
			final S3ExportOptions options = S3ExportOptions.builder()
				.endpoint("http://127.0.0.1:" + server.getAddress().getPort())
				.accessKey("example-access-key")
				.secretKey("example-secret-key")
				.bucket(bucket)
				.region("us-east-1")
				.requestTimeoutInMillis(SECONDS.toMillis(60))
				.build();
			try (
				// The listener blocks its scheduler thread, so the constructor must not run it inline.
				final Scheduler scheduler = new Scheduler(executor);
				final FileManagementService fileManagementService = new FileManagementService(
					StorageOptions.builder().workDirectory(workDirectory).build()
				);
				final ExportS3Service service = new ExportS3Service(options, scheduler, fileManagementService)
			) {
				try {
					service.awaitInitialization();
					scenario.run(service, notifications);
				} finally {
					// Ends the listen stream so that the listener returns before the service closes.
					notifications.add(END_OF_NOTIFICATIONS);
				}
			}
		} finally {
			server.stop(0);
			httpExecutor.shutdownNow();
		}
	}

	/**
	 * Builds a single-page S3 listing of the exports with the user metadata the service writes on upload.
	 *
	 * @param bucket  the bucket name
	 * @param exports the listed exports
	 * @return the listing XML
	 */
	@Nonnull
	private static String listing(@Nonnull String bucket, @Nonnull List<ListedExport> exports) {
		final StringBuilder contents = new StringBuilder(320 * exports.size());
		for (final ListedExport export : exports) {
			contents.append("""
				  <Contents>
				    <Key>%1$s</Key>
				    <LastModified>%2$s</LastModified>
				    <Size>42</Size>
				    <UserMetadata>
				      <file-id>%3$s</file-id>
				      <name>%1$s</name>
				      <created>%4$s</created>
				    </UserMetadata>
				  </Contents>
				""".formatted(export.key(), export.created().toInstant(), export.fileId(), export.createdText()));
		}
		return """
			<ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
			  <Name>%s</Name>
			  <IsTruncated>false</IsTruncated>
			%s</ListBucketResult>
			""".formatted(bucket, contents);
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
	 * Builds one notification line for an object event, in the format the bucket listener streams.
	 *
	 * @param eventName the concrete S3 event name
	 * @param key       the object key
	 * @return the notification line without its line terminator
	 */
	@Nonnull
	private static String notification(@Nonnull String eventName, @Nonnull String key) {
		return notificationBatch(notificationRecord(eventName, key));
	}

	/**
	 * Builds a JSON record to include in a notification line.
	 *
	 * @param eventName the concrete S3 event name
	 * @param key       the object key
	 * @return the notification record JSON
	 */
	@Nonnull
	private static String notificationRecord(@Nonnull String eventName, @Nonnull String key) {
		return """
			{"eventName":"%s","s3":{"object":{"key":"%s"}}}""".formatted(eventName, key);
	}

	/**
	 * Packs S3 event records into one line of the bucket notification stream.
	 *
	 * @param records the event records, in stream order
	 * @return the notification line without its line terminator
	 */
	@Nonnull
	private static String notificationBatch(@Nonnull String... records) {
		return "{\"Records\":[%s]}".formatted(String.join(",", records));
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
	 * Export served by the listener endpoint, stored under its file ID with the `.txt` extension.
	 *
	 * @param fileId  the export identifier
	 * @param created the export creation time
	 */
	private record ListedExport(@Nonnull UUID fileId, @Nonnull OffsetDateTime created) {

		/**
		 * Returns the S3 object key of the export.
		 *
		 * @return the object key
		 */
		@Nonnull
		String key() {
			return this.fileId + ".txt";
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

		/**
		 * Builds the export metadata returned by an object HEAD request.
		 *
		 * @param name displayed name of the export
		 * @param additionalMetadata optional user metadata to include
		 * @return the user metadata with unprefixed field names
		 */
		@Nonnull
		Map<String, String> metadata(@Nonnull String name, @Nonnull Map<String, String> additionalMetadata) {
			final Map<String, String> metadata = CollectionUtils.createHashMap(3 + additionalMetadata.size());
			metadata.putAll(additionalMetadata);
			metadata.put("file-id", this.fileId.toString());
			metadata.put("name", name);
			metadata.put("created", createdText());
			return metadata;
		}
	}

	/**
	 * Steps run against a service whose bucket listener is connected to the local S3 endpoint.
	 */
	@FunctionalInterface
	private interface ListenerScenario {

		/**
		 * Runs the steps.
		 *
		 * @param service       the service, with the listing already loaded
		 * @param notifications the lines the endpoint streams to the listener, in order
		 * @throws Exception if a step fails
		 */
		void run(@Nonnull ExportS3Service service, @Nonnull BlockingQueue<String> notifications) throws Exception;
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
	}

	/**
	 * Covers how the notifications streamed to the bucket listener change the export cache.
	 */
	@Nested
	@DisplayName("S3 notification listener")
	class NotificationListenerTest {

		/**
		 * A completed multipart upload adds the export to the cache using the metadata returned by S3.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@Test
		@DisplayName("Should cache an export with its metadata when a multipart upload completes")
		void shouldCacheExportWhenMultipartUploadCompletes(@TempDir @Nonnull Path workDirectory) throws Exception {
			final ListedExport created = new ListedExport(UUID.randomUUID(), OffsetDateTime.now());
			final Map<String, Map<String, String>> objects = Map.of(
				created.key(), created.metadata("external.txt", Map.of(
					"description", "Uploaded externally", "content-type", "text/plain", "origin", "EXT"
				))
			);
			runListenerScenario(workDirectory, List.of(), objects::get, (service, notifications) -> {
				assertTrue(service.getFile(created.fileId()).isEmpty());

				notifications.add(notification("s3:ObjectCreated:CompleteMultipartUpload", created.key()));
				await("creation notification adds the export to the cache").atMost(30, SECONDS)
					.until(() -> service.getFile(created.fileId()).isPresent());

				final FileForFetch cached = service.getFile(created.fileId()).orElseThrow();
				assertEquals("external.txt", cached.name());
				assertEquals("Uploaded externally", cached.description());
				assertArrayEquals(new String[]{"EXT"}, cached.origin());
			});
		}

		/**
		 * An object creation notification replaces the cached name for an existing file ID without duplicating it.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@Test
		@DisplayName("Should replace the cached name when a notification refreshes the same export")
		void shouldUpdateCachedNameWhenNotificationRefreshesSameExport(
			@TempDir @Nonnull Path workDirectory
		) throws Exception {
			final ListedExport listed = new ListedExport(UUID.randomUUID(), OffsetDateTime.now().minusHours(1));
			final Map<String, Map<String, String>> objects = Map.of(
				listed.key(), listed.metadata("updated.txt", Map.of())
			);
			runListenerScenario(workDirectory, List.of(listed), objects::get, (service, notifications) -> {
				assertEquals(listed.key(), service.getFile(listed.fileId()).orElseThrow().name());

				notifications.add(notification("s3:ObjectCreated:Put", listed.key()));
				await("creation notification replaces the cached name").atMost(30, SECONDS).untilAsserted(
					() -> assertEquals("updated.txt", service.getFile(listed.fileId()).orElseThrow().name())
				);

				assertEquals(List.of(listed.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * The newest export appears first when a creation notification adds it to a populated cache.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@Test
		@DisplayName("Should place an export first when its creation notification arrives")
		void shouldPlaceNewExportFirstWhenCreationNotificationArrives(
			@TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport oldest = new ListedExport(UUID.randomUUID(), now.minusHours(2));
			final ListedExport older = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport newest = new ListedExport(UUID.randomUUID(), now);
			final Map<String, Map<String, String>> objects = Map.of(
				newest.key(), newest.metadata("newest.txt", Map.of())
			);
			runListenerScenario(workDirectory, List.of(oldest, older), objects::get, (service, notifications) -> {
				assertEquals(List.of(older.fileId(), oldest.fileId()), cachedFileIds(service));

				notifications.add(notification("s3:ObjectCreated:Put", newest.key()));
				await("creation notification adds the newest export").atMost(30, SECONDS)
					.until(() -> service.getFile(newest.fileId()).isPresent());

				assertEquals(List.of(newest.fileId(), older.fileId(), oldest.fileId()), cachedFileIds(service));
				assertEquals("newest.txt", service.listFilesToFetch(1, 10, Set.of()).getData().getFirst().name());
			});
		}

		/**
		 * A single notification with three records can add two exports and remove a third.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@Test
		@DisplayName("Should apply each cache change when one notification contains several events")
		void shouldApplyAllEventsWhenNotificationContainsMultipleRecords(
			@TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport removed = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport first = new ListedExport(UUID.randomUUID(), now.minusMinutes(1));
			final ListedExport second = new ListedExport(UUID.randomUUID(), now);
			final Map<String, Map<String, String>> objects = Map.of(
				first.key(), first.metadata("first.txt", Map.of()),
				second.key(), second.metadata("second.txt", Map.of())
			);
			runListenerScenario(workDirectory, List.of(removed), objects::get, (service, notifications) -> {
				assertEquals(List.of(removed.fileId()), cachedFileIds(service));

				notifications.add(notificationBatch(
					notificationRecord("s3:ObjectCreated:Put", first.key()),
					notificationRecord("s3:ObjectCreated:Put", second.key()),
					notificationRecord("s3:ObjectRemoved:Delete", removed.key())
				));
				final List<UUID> expectedFileIds = List.of(second.fileId(), first.fileId());
				final List<UUID> actualFileIds = await("listener applies all records in the notification")
					.atMost(30, SECONDS).until(() -> cachedFileIds(service), expectedFileIds::equals);
				assertEquals(expectedFileIds, actualFileIds);
			});
		}

		/**
		 * A successful HEAD with no export metadata cannot add an entry to the cache.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@Test
		@DisplayName("Should ignore a creation notification when the object has no export metadata")
		void shouldIgnoreCreatedEventWhenObjectHasNoMetadata(@TempDir @Nonnull Path workDirectory) throws Exception {
			final ListedExport keeper = new ListedExport(UUID.randomUUID(), OffsetDateTime.now().minusHours(1));
			final ListedExport noMetadata = new ListedExport(UUID.randomUUID(), OffsetDateTime.now());
			final Map<String, Map<String, String>> objects = Map.of(
				noMetadata.key(), Map.of(),
				keeper.key(), keeper.metadata("refreshed.txt", Map.of())
			);
			final AtomicBoolean metadataFreeHeadRequested = new AtomicBoolean();
			runListenerScenario(workDirectory, List.of(keeper), key -> {
				if (noMetadata.key().equals(key)) {
					metadataFreeHeadRequested.set(true);
				}
				return objects.get(key);
			}, (service, notifications) -> {
				final int countBefore = service.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount();
				assertEquals(1, countBefore);

				notifications.add(notification("s3:ObjectCreated:Put", noMetadata.key()));
				// The keeper's refresh confirms the listener has processed the preceding creation event.
				notifications.add(notification("s3:ObjectCreated:Put", keeper.key()));
				await("listener reaches the next creation event").atMost(30, SECONDS).untilAsserted(
					() -> assertEquals("refreshed.txt", service.getFile(keeper.fileId()).orElseThrow().name())
				);

				assertTrue(metadataFreeHeadRequested.get());
				assertTrue(service.getFile(noMetadata.fileId()).isEmpty());
				assertEquals(countBefore, service.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
			});
		}

		/**
		 * A malformed key or a valid key for an unknown file leaves both listed exports in the cache.
		 *
		 * @param key           the object key in the removal notification
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@ParameterizedTest
		@ValueSource(strings = {"not-a-uuid.txt", "a536ea48-84ef-43f0-a186-342ef56d05ea.txt"})
		@DisplayName("Should keep the cached export when a removal key is malformed or unknown")
		void shouldKeepCachedExportWhenRemovalKeyIsMalformedOrUnknown(
			@Nonnull String key, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport older = new ListedExport(
				UUID.fromString("6d3c8ae2-30f2-4c62-9fc9-a77f60ccb6df"), now.minusHours(2)
			);
			final ListedExport newer = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport marker = new ListedExport(UUID.randomUUID(), now);
			final Map<String, Map<String, String>> objects = Map.of(
				marker.key(), marker.metadata("marker.txt", Map.of())
			);
			runListenerScenario(workDirectory, List.of(older, newer), objects::get, (service, notifications) -> {
				assertEquals(List.of(newer.fileId(), older.fileId()), cachedFileIds(service));

				notifications.add(notification("s3:ObjectRemoved:Delete", key));
				// The marker's creation confirms the listener has processed the preceding removal event.
				notifications.add(notification("s3:ObjectCreated:Put", marker.key()));
				await("listener adds the marker export").atMost(30, SECONDS)
					.until(() -> service.getFile(marker.fileId()).isPresent());

				assertEquals(List.of(marker.fileId(), newer.fileId(), older.fileId()), cachedFileIds(service));
			});
		}

		/**
		 * A rejected subscription leaves the initial cache available and the next attempt can process events.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@Test
		@DisplayName("Should keep the cache available and retry when S3 rejects the subscription")
		void shouldRetrySubscriptionWhenS3RejectsNotifications(@TempDir @Nonnull Path workDirectory) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport listed = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport created = new ListedExport(UUID.randomUUID(), now);
			final Map<String, Map<String, String>> objects = Map.of(
				created.key(), created.metadata("created.txt", Map.of())
			);
			final AtomicBoolean subscriptionRejected = new AtomicBoolean();
			final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(
				1, Thread.ofPlatform().daemon().factory()
			) {
				/**
				 * Shortens the retry delay once S3 has rejected a subscription.
				 *
				 * @param command the scheduled task
				 * @param delay   the requested delay
				 * @param unit    the unit of the requested delay
				 * @return the future for the scheduled task
				 */
				@Nonnull
				@Override
				public ScheduledFuture<?> schedule(@Nonnull Runnable command, long delay, @Nonnull TimeUnit unit) {
					final long delayMillis = unit.toMillis(delay);
					return super.schedule(
						command, subscriptionRejected.get() ? Math.min(delayMillis, SECONDS.toMillis(1)) : delayMillis,
						MILLISECONDS
					);
				}
			};
			runListenerScenario(
				workDirectory, List.of(listed), objects::get, executor,
				() -> {
					// Keep rejecting requests until the first scheduled attempt finishes, including any SDK retries.
					if (executor.getCompletedTaskCount() > 0) {
						return true;
					}
					subscriptionRejected.set(true);
					return false;
				},
				(service, notifications) -> {
					await("the rejected refresh run finishes").atMost(30, SECONDS)
						.until(() -> executor.getCompletedTaskCount() > 0);
					assertTrue(subscriptionRejected.get());
					assertEquals(List.of(listed.fileId()), cachedFileIds(service));

					notifications.add(notification("s3:ObjectCreated:Put", created.key()));
					await("the subscription retry adds the new export").atMost(30, SECONDS)
						.until(() -> service.getFile(created.fileId()).isPresent());

					assertEquals(List.of(created.fileId(), listed.fileId()), cachedFileIds(service));
				}
			);
		}

		/**
		 * A refreshed export keeps its place in the newest-first cache order instead of moving to the first page.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@Test
		@DisplayName("Should keep the newest-first order when a notification refreshes an older export")
		void shouldKeepCacheOrderWhenNotificationRefreshesOlderExport(
			@TempDir @Nonnull Path workDirectory
		) throws Exception {
			final ListedExport older = new ListedExport(UUID.randomUUID(), OffsetDateTime.now().minusHours(2));
			final ListedExport newer = new ListedExport(UUID.randomUUID(), OffsetDateTime.now().minusHours(1));
			runListenerScenario(
				workDirectory, List.of(older, newer),
				key -> older.key().equals(key) ? older.metadata(older.key(), Map.of("description", "refreshed")) : null,
				(service, notifications) -> {
					assertEquals(List.of(newer.fileId(), older.fileId()), cachedFileIds(service));

					notifications.add(notification("s3:ObjectCreated:Copy", older.key()));
					await("notification refreshes the older export").atMost(30, SECONDS)
						.until(() -> service.getFile(older.fileId())
							.map(FileForFetch::description)
							.filter("refreshed"::equals)
							.isPresent());

					assertEquals(List.of(newer.fileId(), older.fileId()), cachedFileIds(service));
				}
			);
		}

		/**
		 * Lookups never miss a cached export while notifications refresh it again and again.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@Test
		@DisplayName("Should keep an export visible while notifications refresh it")
		void shouldKeepExportVisibleWhileNotificationsRefreshIt(@TempDir @Nonnull Path workDirectory) throws Exception {
			final int refreshCount = 500;
			final ListedExport listed = new ListedExport(UUID.randomUUID(), OffsetDateTime.now().minusHours(1));
			final AtomicInteger headsServed = new AtomicInteger();
			runListenerScenario(
				workDirectory, List.of(listed),
				key -> {
					assertEquals(listed.key(), key);
					final Map<String, String> additionalMetadata =
						headsServed.incrementAndGet() >= refreshCount ? Map.of("description", "final") : Map.of();
					return listed.metadata(listed.key(), additionalMetadata);
				},
				(service, notifications) -> {
					assertTrue(service.getFile(listed.fileId()).isPresent(), "The listing should cache the export");
					for (int i = 0; i < refreshCount; i++) {
						notifications.add(notification("s3:ObjectCreated:Put", listed.key()));
					}

					// Spins without pausing: every lookup is a chance to land between two writes of one refresh.
					final long deadline = System.nanoTime() + SECONDS.toNanos(30);
					int gaps = 0;
					while (true) {
						final Optional<FileForFetch> cached = service.getFile(listed.fileId());
						if (cached.isEmpty()) {
							gaps++;
						} else if ("final".equals(cached.get().description())) {
							break;
						}
						if (System.nanoTime() - deadline > 0) {
							fail("The last refresh did not reach the cache within 30 seconds");
						}
					}

					assertEquals(refreshCount, headsServed.get());
					assertEquals(0, gaps, "Lookups missed the cached export while notifications refreshed it");
				}
			);
		}

		/**
		 * A removal notification drops the cached export, and a record without an object key before it is skipped
		 * without stopping the listener.
		 *
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the local S3 endpoint or the service fails
		 */
		@Test
		@DisplayName("Should remove a cached export when its removal notification arrives")
		void shouldRemoveCachedExportWhenRemovalNotificationArrives(
			@TempDir @Nonnull Path workDirectory
		) throws Exception {
			final ListedExport listed = new ListedExport(UUID.randomUUID(), OffsetDateTime.now().minusHours(1));
			runListenerScenario(
				workDirectory, List.of(listed), export -> null,
				(service, notifications) -> {
					assertTrue(service.getFile(listed.fileId()).isPresent(), "The listing should cache the export");

					notifications.add("""
						{"Records":[{"eventName":"s3:ObjectRemoved:Delete","s3":{}}]}""");
					notifications.add(notification("s3:ObjectRemoved:Delete", listed.key()));

					await("removal notification drops the export").atMost(30, SECONDS)
						.until(() -> service.getFile(listed.fileId()).isEmpty());
				}
			);
		}
	}
}
