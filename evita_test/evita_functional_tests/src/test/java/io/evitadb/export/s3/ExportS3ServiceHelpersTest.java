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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.export.s3.ExportS3Service.classifyNotification;
import static io.evitadb.export.s3.ExportS3Service.normalizeMetadataNames;
import static io.evitadb.export.s3.ExportS3Service.toUserMetadataMap;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.EXPORT;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies S3 notification classification, user metadata handling, and initial export cache loading.
 */
@DisplayName("S3 export notifications, metadata, and initial cache loading")
@Tag(CONTRACT)
@Tag(EXPORT)
class ExportS3ServiceHelpersTest {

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
	 * Access events and missing names do not affect the cache.
	 *
	 * @param eventName an unrelated event name or `null`
	 */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = "s3:ObjectAccessed:Get")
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
	}
}
