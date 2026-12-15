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
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.core.executor.ImmediateScheduledThreadPoolExecutor;
import io.evitadb.core.executor.PlanRecordingExecutor;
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
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static io.evitadb.export.s3.ExportS3Service.classifyNotification;
import static io.evitadb.export.s3.ExportS3Service.hasInlineMetadata;
import static io.evitadb.export.s3.ExportS3Service.normalizeMetadataNames;
import static io.evitadb.export.s3.ExportS3Service.toUserMetadataMap;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.EXPORT;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
					new ScheduledThreadPoolExecutor(2, Thread.ofPlatform().daemon().factory())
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
				// The notification stream occupies one worker while reconciliation uses another.
				final Scheduler scheduler = new Scheduler(
					new ScheduledThreadPoolExecutor(2, Thread.ofPlatform().daemon().factory())
				);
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
	 * Runs a scenario with independent manual control over reconciliation and notification consumption.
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
			final ExportS3Service service = new ExportS3Service(
				S3ExportOptions.builder()
					.endpoint("http://127.0.0.1:" + s3.server.getAddress().getPort())
					.accessKey("example-access-key")
					.secretKey("example-secret-key")
					.bucket(ReconciliationFixture.BUCKET)
					.region("us-east-1")
					.requestTimeoutInMillis(timeoutMillis)
					.build(),
				scheduler, fileManagementService
			)
		) {
			s3.assertServiceTasksPlanned();
			scenario.run(service, s3);
		}
	}

	/**
	 * Refuses a listen request with the S3 error returned by an endpoint without notification support.
	 *
	 * @param exchange the listen request to answer
	 * @throws IOException if sending the response fails
	 */
	private static void rejectSubscription(@Nonnull HttpExchange exchange) throws IOException {
		sendXmlResponse(exchange, 501, """
			<Error><Code>NotImplemented</Code><Message>Notifications unavailable</Message></Error>
			""");
	}

	/**
	 * Sends a finite notification stream for deterministic completion of one listener run.
	 *
	 * @param exchange the listen request to answer
	 * @param line the notification line, or an empty string to end the stream without any events
	 * @throws IOException if sending the response fails
	 */
	private static void sendNotificationStream(@Nonnull HttpExchange exchange, @Nonnull String line)
		throws IOException {
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		if (line.isEmpty()) {
			exchange.sendResponseHeaders(200, -1);
		} else {
			final byte[] body = (line + "\n").getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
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
	 * Local S3 endpoint with independently controllable LIST, HEAD, PUT, DELETE and notification responses.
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
		/**
		 * Plan position of the reconciliation task. The service constructor plans the purge, the reconciliation and the
		 * notification listener, in this order, and runs none of them.
		 */
		private static final int RECONCILIATION_PLAN = 1;
		/** Plan position of the notification listener task, the last of the three the service constructor plans. */
		private static final int LISTENER_PLAN = 2;
		/** Planned tasks are run explicitly by the scenario. */
		private final PlanRecordingExecutor plans = new PlanRecordingExecutor();
		/** Allows concurrent responses to a held LIST or DELETE and a notification HEAD. */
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
		/** Current response to a listen request. */
		private final AtomicReference<HttpHandler> listenResponse =
			new AtomicReference<>(ExportS3ServiceHelpersTest::rejectSubscription);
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
			this.server.createContext(BUCKET_PATH, this::handle);
			this.server.start();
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
		 * Dispatches one request to its configured handler, tracks attempted deletions and closes the exchange.
		 *
		 * @param exchange the incoming S3 request
		 * @throws IOException if serving the response fails
		 */
		private void handle(@Nonnull HttpExchange exchange) throws IOException {
			try (exchange) {
				final String query = exchange.getRequestURI().getRawQuery();
				if (query != null && query.contains("events=")) {
					this.listenResponse.get().handle(exchange);
				} else if (query != null && query.contains("list-type=2")) {
					this.listings.incrementAndGet();
					this.listResponse.get().handle(exchange);
				} else {
					switch (exchange.getRequestMethod()) {
						case "HEAD" -> handleHead(exchange);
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
				sendObjectHead(exchange, export.metadata(export.name(), Map.of()));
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

		/**
		 * Fails the scenario unless the service constructor planned at least three tasks and none of them twice, so a
		 * missing or repeated plan fails here with a message. The order the task accessors rely on is documented at
		 * `RECONCILIATION_PLAN` and not verified, because the planned runnables carry no name.
		 */
		private void assertServiceTasksPlanned() {
			for (int position = 0; position <= LISTENER_PLAN; position++) {
				final Runnable task;
				try {
					task = this.plans.getPlanned(position);
				} catch (IndexOutOfBoundsException e) {
					fail("The service constructor should plan the purge, reconciliation and listener tasks", e);
					return;
				}
				assertEquals(
					1, this.plans.countPlans(task), "The service constructor should plan each of its tasks once"
				);
			}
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

		/**
		 * Returns the task that runs one notification listener attempt.
		 *
		 * @return the third task planned by the service constructor
		 */
		@Nonnull
		private Runnable listenerTask() {
			return this.plans.getPlanned(LISTENER_PLAN);
		}

		/** Runs reconciliation on the calling thread and verifies the task schedules its successor. */
		private void reconcile() {
			final Runnable task = reconciliationTask();
			final int previousPlans = this.plans.countPlans(task);
			PlanRecordingExecutor.runAsScheduled(task);
			assertEquals(previousPlans + 1, this.plans.countPlans(task));
		}

		/** Runs one listener attempt through the actual S3 notification stream. */
		private void listen() {
			PlanRecordingExecutor.runAsScheduled(listenerTask());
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
		 * Repairs the cache after a refused, closed or idle notification stream, without a notification.
		 *
		 * @param behavior how the endpoint handles the listen request
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@CsvSource({
			"refused,true", "ends,true", "silent,true", "refused,false", "ends,false", "silent,false"
		})
		@DisplayName("Should reconcile when notifications are refused, end or time out")
		void shouldReconcileWhenNotificationsStop(
			@Nonnull String behavior, boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport kept = new ListedExport(UUID.randomUUID(), now.minusHours(2));
			final ListedExport removed = new ListedExport(UUID.randomUUID(), now.minusHours(3));
			final ListedExport added = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			// Every request shares this timeout: long enough for a loopback LIST or HEAD on a loaded machine, short
			// enough for the silent stream to end through the read timeout well within the 10-second wait below.
			runReconciliationScenario(workDirectory, inlineMetadata, SECONDS.toMillis(3), (service, s3) -> {
				s3.setBucket(kept, removed);
				s3.reconcile();
				service.awaitInitialization();
				assertEquals(List.of(kept.fileId(), removed.fileId()), cachedFileIds(service));

				final CountDownLatch releaseStream = new CountDownLatch(1);
				final CountDownLatch listenRequested = new CountDownLatch(1);
				final HttpHandler response = switch (behavior) {
					case "refused" -> ExportS3ServiceHelpersTest::rejectSubscription;
					case "ends" -> exchange -> sendNotificationStream(exchange, "");
					case "silent" -> exchange -> {
						exchange.getResponseHeaders().set("Content-Type", "application/json");
						exchange.sendResponseHeaders(200, 0);
						exchange.getResponseBody().flush();
						awaitSignal(releaseStream);
					};
					default -> throw new IllegalArgumentException(behavior);
				};
				s3.listenResponse.set(exchange -> {
					listenRequested.countDown();
					response.handle(exchange);
				});
				try {
					final Future<?> listening = s3.clients.submit(s3::listen);
					awaitSignal(listenRequested);
					listening.get(10, SECONDS);
					s3.setBucket(added, kept);
					s3.reconcile();
					assertAll(
						() -> assertEquals(2, s3.listings.get()),
						() -> assertEquals(List.of(added.fileId(), kept.fileId()), cachedFileIds(service))
					);
				} finally {
					releaseStream.countDown();
				}
			});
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
		 * A creation notification evicts an export only when HEAD invalidates the descriptor at its exact key.
		 *
		 * @param exactKey whether the notification concerns the cached key instead of a sibling
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Should evict an export only for invalid creation metadata at its cached key")
		void shouldEvictExportOnlyWhenNotificationInvalidatesCachedKey(
			boolean exactKey, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport original = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport invalid = new ListedExport(
				exactKey ? UUID.randomUUID() : original.fileId(), original.created(),
				exactKey ? original.key() : original.key() + ".bak", original.name(), "invalid"
			);
			final ListedExport marker = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, true, (service, s3) -> {
				s3.setBucket(original);
				s3.reconcile();
				assertEquals(List.of(original.fileId()), cachedFileIds(service));

				s3.heads.put(invalid.key(), invalid);
				s3.heads.put(marker.key(), marker);
				s3.listenResponse.set(exchange -> sendNotificationStream(exchange, notificationBatch(
					notificationRecord("s3:ObjectCreated:Put", invalid.key()),
					notificationRecord("s3:ObjectCreated:Put", marker.key())
				)));
				s3.listen();
				assertEquals(1, s3.headCount(invalid.key()));
				assertEquals(
					exactKey ? List.of(marker.fileId()) : List.of(marker.fileId(), original.fileId()),
					cachedFileIds(service)
				);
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
		 * Holds a listing until a creation notification has refreshed or added the affected ID.
		 *
		 * @param listed whether the held listing includes a stale version of the notified object
		 * @param inlineMetadata whether the listings carry user metadata
		 * @param workDirectory the temporary directory used by file management
		 * @throws Exception if the fixture or scenario fails
		 */
		@ParameterizedTest
		@CsvSource({"true,true", "true,false", "false,true", "false,false"})
		@DisplayName("Should preserve a notification upsert newer than the round")
		void shouldKeepNotificationUpsertWhenListingStartedEarlier(
			boolean listed, boolean inlineMetadata, @TempDir @Nonnull Path workDirectory
		) throws Exception {
			final OffsetDateTime now = OffsetDateTime.now();
			final ListedExport original = new ListedExport(UUID.randomUUID(), now.minusHours(1));
			final ListedExport notified = new ListedExport(
				original.fileId(), original.created(), original.key(), "notified.txt", "notified"
			);
			final ListedExport stale = new ListedExport(
				original.fileId(), original.created(), original.key(), "stale.txt", "stale"
			);
			final ListedExport marker = new ListedExport(UUID.randomUUID(), now);
			runReconciliationScenario(workDirectory, inlineMetadata, SECONDS.toMillis(15), (service, s3) -> {
				if (listed) {
					s3.setBucket(original);
				}
				s3.reconcile();

				final CountDownLatch listingRequested = new CountDownLatch(1);
				final CountDownLatch releaseListing = new CountDownLatch(1);
				s3.listResponse.set(exchange -> {
					listingRequested.countDown();
					awaitSignal(releaseListing);
					s3.sendPage(exchange, listed ? List.of(stale, marker) : List.of(marker), false, null);
				});
				final Future<?> round = s3.clients.submit(s3::reconcile);
				try {
					awaitSignal(listingRequested);
					s3.heads.put(notified.key(), notified);
					s3.listenResponse.set(exchange ->
						sendNotificationStream(exchange, notification("s3:ObjectCreated:Put", notified.key()))
					);
					s3.listen();
					assertEquals("notified.txt", service.getFile(notified.fileId()).orElseThrow().name());
					if (listed) {
						s3.heads.put(stale.key(), stale);
					} else {
						s3.heads.remove(notified.key());
					}
					s3.heads.put(marker.key(), marker);
				} finally {
					releaseListing.countDown();
				}
				round.get(10, SECONDS);
				assertAll(
					() -> assertEquals("notified.txt", service.getFile(notified.fileId()).orElseThrow().name()),
					() -> assertEquals(List.of(marker.fileId(), notified.fileId()), cachedFileIds(service))
				);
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
		 * Completes a held PUT after a successful delete and a round that can retire the tombstone.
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
					s3.listenResponse.set(exchange ->
						sendNotificationStream(exchange, notification("s3:ObjectCreated:Put", inFlight.key()))
					);
					s3.listen();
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
			final UUID fileId = UUID.randomUUID();
			final ListedExport created = new ListedExport(fileId, now, fileId + ".txt", "created.txt", "created");
			runReconciliationScenario(workDirectory, true, SECONDS.toMillis(5), (service, s3) -> {
				s3.setBucket(listed);
				s3.reconcile();
				service.awaitInitialization();

				final AtomicInteger rejectedRequests = new AtomicInteger();
				s3.listenResponse.set(exchange -> {
					rejectedRequests.incrementAndGet();
					rejectSubscription(exchange);
				});
				s3.listen();
				assertTrue(rejectedRequests.get() > 0);
				assertEquals(2, s3.plans.countPlans(s3.listenerTask()));
				assertEquals(List.of(listed.fileId()), cachedFileIds(service));

				s3.listenResponse.set(exchange -> sendNotificationStream(
					exchange, notification("s3:ObjectCreated:Put", created.key())
				));
				s3.heads.put(created.key(), created);
				s3.listen();
				assertEquals(List.of(created.fileId(), listed.fileId()), cachedFileIds(service));
			});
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
