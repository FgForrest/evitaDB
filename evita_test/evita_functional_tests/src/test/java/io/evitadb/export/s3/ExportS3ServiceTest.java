/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2025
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
import com.google.common.collect.Lists;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.core.executor.ImmediateScheduledThreadPoolExecutor;
import io.evitadb.core.executor.PlanRecordingExecutor;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.management.FileManagementService;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.export.LogEventHook;
import io.evitadb.export.s3.configuration.S3ExportOptions;
import io.evitadb.spi.export.model.ExportFileHandle;
import io.evitadb.utils.UUIDUtil;
import io.minio.CloseableIterator;
import io.minio.Result;
import io.minio.messages.NotificationRecords;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.EXPORT;

/**
 * This test verifies behavior of {@link ExportS3Service}.
 *
 * The S3-compatible server is supplied by the `adobe/s3mock` Docker image launched via
 * Testcontainers, which keeps the Spring Boot / Tomcat baggage that ships with the in-process
 * `s3mock-junit5` extension out of our test classpath. The test requires a working Docker
 * daemon on the host.
 *
 * @author Jan Novotny (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@DisplayName("S3 Export Service Test")
@Tag(CONTRACT)
@Tag(EXPORT)
@Testcontainers
class ExportS3ServiceTest {

	/**
	 * Containerized S3-compatible server. Pinned to a specific 4.x tag to keep test runs
	 * reproducible; the JVM-based 4.x line is the last to target Java 17 (5.x moves to Spring
	 * Boot 4 / Java 25).
	 */
	@Container
	static final GenericContainer<?> S3_MOCK = new GenericContainer<>(
		DockerImageName.parse("adobe/s3mock:4.12.4")
	)
		.withExposedPorts(9090)
		.withEnv("debug", "false")
		.waitingFor(Wait.forHttp("/").forPort(9090).forStatusCode(200));

	/**
	 * Name of the S3 bucket used for testing.
	 */
	private static final String BUCKET_NAME = "export-test-bucket";

	/**
	 * S3 client for direct bucket operations in tests.
	 */
	private S3Client s3Client;

	/**
	 * The export service under test.
	 */
	private ExportS3Service exportService;

	/**
	 * S3 export options configured to use the mock S3 server.
	 */
	private S3ExportOptions exportOptions;
	private Path workDirectory;
	private final List<Scheduler> schedulers = new ArrayList<>();

	/**
	 * Builds a {@link NotificationRecords} instance by deserializing a JSON string
	 * with the specified event type and object key.
	 *
	 * @param eventType the S3 event type string (e.g. "s3:ObjectCreated:Put")
	 * @param objectKey the S3 object key
	 * @return the deserialized notification records
	 * @throws Exception if JSON parsing fails
	 */
	@Nonnull
	private static NotificationRecords buildNotificationRecords(
		@Nonnull String eventType,
		@Nonnull String objectKey
	) throws Exception {
		final String json = "{\"Records\":[{\"eventName\":\"" + eventType
			+ "\",\"s3\":{\"object\":{\"key\":\"" + objectKey + "\"}}}]}";
		final ObjectMapper mapper = new ObjectMapper();
		return mapper.readValue(json, NotificationRecords.class);
	}

	/**
	 * Injects a fake notification iterator into the service's private
	 * `notificationIterator` field via reflection.
	 *
	 * @param service  the export service instance
	 * @param iterator the fake iterator to inject
	 * @throws Exception if reflection access fails
	 */
	private static void injectNotificationIterator(
		@Nonnull ExportS3Service service,
		@Nonnull CloseableIterator<Result<NotificationRecords>> iterator
	) throws Exception {
		final Field field = ExportS3Service.class.getDeclaredField("notificationIterator");
		field.setAccessible(true);
		field.set(service, iterator);
	}

	/**
	 * Invokes the private `refreshFiles()` method on the given service via reflection.
	 *
	 * @param service the export service instance
	 * @return the return value of refreshFiles() (the iterator, or null)
	 * @throws Exception if reflection invocation fails
	 */
	@Nullable
	private static Object invokeRefreshFiles(@Nonnull ExportS3Service service) throws Exception {
		final Method method = ExportS3Service.class.getDeclaredMethod("refreshFiles");
		method.setAccessible(true);
		return method.invoke(service);
	}

	/**
	 * Invokes the private static `normalizeMetadataNames` method via reflection.
	 *
	 * @param input the metadata map to normalize
	 * @return the normalized metadata map
	 * @throws Exception if reflection invocation fails
	 */
	@Nonnull
	@SuppressWarnings("unchecked")
	private static Map<String, String> invokeNormalizeMetadataNames(
		@Nonnull Map<String, String> input
	) throws Exception {
		final Method method = ExportS3Service.class.getDeclaredMethod("normalizeMetadataNames", Map.class);
		method.setAccessible(true);
		return (Map<String, String>) method.invoke(null, input);
	}

	/**
	 * Returns the HTTP endpoint of the running S3Mock container.
	 */
	@Nonnull
	private static String s3MockEndpoint() {
		return "http://" + S3_MOCK.getHost() + ":" + S3_MOCK.getMappedPort(9090);
	}

	/**
	 * Builds an AWS SDK v2 S3 client pointed at the running S3Mock container. Path-style
	 * access is required because S3Mock does not implement virtual-hosted-style request
	 * routing.
	 */
	@Nonnull
	private static S3Client createS3Client() {
		return S3Client.builder()
			.endpointOverride(URI.create(s3MockEndpoint()))
			.region(Region.US_EAST_1)
			.credentialsProvider(StaticCredentialsProvider.create(
				AwsBasicCredentials.create("accessKey", "secretKey")
			))
			.serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
			.build();
	}

	@BeforeEach
	void setUp() {
		// Create S3 client connected to the mock server (used only for cleanup in tearDown)
		this.s3Client = createS3Client();

		// Create S3ExportOptions pointing to mock server
		// The ExportS3Service will create the bucket if it doesn't exist
		this.exportOptions = S3ExportOptions.builder()
			.enabled(true)
			.endpoint(s3MockEndpoint())
			.bucket(BUCKET_NAME)
			.accessKey("accessKey")
			.secretKey("secretKey")
			.region("us-east-1")
			.sizeLimitBytes(1000)
			.historyExpirationSeconds(60)
			.build();

		// Create service instance - this will also create the bucket
		this.exportService = createExportService();
	}

	@AfterEach
	void tearDown() throws IOException {
		try {
			this.exportService.close();
		} finally {
			this.schedulers.forEach(Scheduler::shutdownNow);
		}
		// Delete all objects in bucket and then the bucket itself
		try {
			this.s3Client.listObjects(builder -> builder.bucket(BUCKET_NAME))
				.contents()
				.forEach(obj -> this.s3Client.deleteObject(builder -> builder.bucket(BUCKET_NAME).key(obj.key())));
			this.s3Client.deleteBucket(builder -> builder.bucket(BUCKET_NAME));
		} catch (Exception e) {
			// Ignore cleanup errors
		}
		this.s3Client.close();
	}

	/** Exercises user metadata containing a line break through the real S3 client. */
	@Test
	@DisplayName("Should upload a description containing a line break")
	void shouldUploadDescriptionContainingLineBreak() throws Exception {
		final ExportFileHandle handle = this.exportService.storeFile(
			"line-break.zip", "first\nsecond", "application/zip", "backup"
		);
		try (final OutputStream output = handle.outputStream()) {
			output.write(new byte[]{1, 2, 3});
		}
		final FileForFetch file = handle.fileForFetchFuture().get(30, TimeUnit.SECONDS);
		assertEquals("first second", file.description());
		assertEquals(1, this.exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
	}

	/** A progressing upload response can take longer than a single socket operation's timeout. */
	@Test
	@DisplayName("Should upload through a progressing connection beyond the request timeout")
	void shouldUploadBeyondRequestTimeoutWhileConnectionProgresses() throws Exception {
		this.exportService.close();
		try (final SlowResponseRelay relay = new SlowResponseRelay()) {
			this.exportOptions = S3ExportOptions.builder(this.exportOptions)
				.endpoint("http://localhost:" + relay.port())
				.requestTimeoutInMillis(3000)
				.sizeLimitBytes(2 * 1024 * 1024)
				.build();
			this.exportService = createExportService();
			this.exportService.awaitInitialization();
			final ExportFileHandle handle = this.exportService.storeFile(
				"slow.zip", "A progressing upload", "application/zip", "backup"
			);
			final byte[] payload = new byte[1024 * 1024];
			new Random(42).nextBytes(payload);
			handle.outputStream().write(payload);
			final long started = System.nanoTime();
			handle.close();
			final FileForFetch file = handle.fileForFetchFuture().get(30, TimeUnit.SECONDS);
			assertTrue(relay.pacedReads.get() * 100L >= 3000,
				"the PUT response must be long enough for its pacing to outlast the request timeout: " +
					relay.pacedReads.get() + " paced reads");
			assertTrue(System.nanoTime() - started >= TimeUnit.SECONDS.toNanos(3),
				"the upload must take longer than its three-second request timeout");
			assertEquals(payload.length, file.totalSizeInBytes());
			assertEquals(1, this.exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
			assertEquals(payload.length, this.s3Client.listObjects(builder -> builder.bucket(BUCKET_NAME))
				.contents().getFirst().size());
			assertNull(relay.failure.get(), "the relay must keep forwarding successfully");
		}
	}

	/**
	 * Relays one HTTP connection at a time to S3Mock, closing each upstream connection after its response.
	 * PUT response bytes arrive every 100 ms, exercising read progress without a whole-upload deadline.
	 * Pacing responses avoids turning request buffering in the local TCP stack into a read stall.
	 */
	private static final class SlowResponseRelay implements AutoCloseable {
		private final ServerSocket listener;
		private final Thread worker;
		private final AtomicReference<Exception> failure = new AtomicReference<>();
		/** PUT response reads so far, each delayed by 100 ms: a read may return fewer bytes than its chunk holds. */
		private final AtomicInteger pacedReads = new AtomicInteger();

		/** Starts the single daemon relay worker on an ephemeral local port. */
		private SlowResponseRelay() throws IOException {
			this.listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
			this.worker = Thread.ofPlatform().daemon(true).name("s3-response-relay").start(this::forward);
		}

		/** Returns the local port used by the service endpoint. */
		private int port() {
			return this.listener.getLocalPort();
		}

		/** Forwards complete requests, then streams their responses until the upstream closes. */
		private void forward() {
			try {
				while (!this.listener.isClosed()) {
					try (
						final Socket client = this.listener.accept();
						final Socket upstream = new Socket(S3_MOCK.getHost(), S3_MOCK.getMappedPort(9090))
					) {
						client.setSoTimeout(5000);
						upstream.setSoTimeout(5000);
						final InputStream request = new BufferedInputStream(client.getInputStream());
						final String headers = readHeaders(request);
						final String forwarded = headers.replaceAll("(?im)^Connection:[^\r\n]*\r\n", "");
						final OutputStream destination = upstream.getOutputStream();
						destination.write((forwarded.substring(0, forwarded.length() - 2)
							+ "Connection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
						int contentLength = 0;
						for (final String line : headers.split("\r\n")) {
							if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
								contentLength = Integer.parseInt(line.substring(15).trim());
							}
						}
						final byte[] body = request.readNBytes(contentLength);
						if (body.length != contentLength) {
							throw new EOFException("Incomplete relay request body");
						}
						destination.write(body);
						destination.flush();
						final InputStream response = upstream.getInputStream();
						final OutputStream source = client.getOutputStream();
						final boolean paced = headers.startsWith("PUT ");
						final byte[] chunk = new byte[paced ? 8 : 8192];
						int length;
						while ((length = response.read(chunk)) != -1) {
							if (paced) {
								// This models network latency, with progress far more often than the socket timeout.
								Thread.sleep(100);
								this.pacedReads.incrementAndGet();
							}
							source.write(chunk, 0, length);
							source.flush();
						}
					}
				}
			} catch (IOException | InterruptedException e) {
				if (!this.listener.isClosed()) {
					this.failure.set(e);
				}
			}
		}

		/** Reads exactly one HTTP header block without consuming any request-body bytes. */
		@Nonnull
		private static String readHeaders(@Nonnull InputStream input) throws IOException {
			final ByteArrayOutputStream bytes = new ByteArrayOutputStream(1024);
			int matched = 0;
			while (matched < 4) {
				final int value = input.read();
				if (value == -1) {
					throw new EOFException("Incomplete relay request headers");
				}
				bytes.write(value);
				matched = value == "\r\n\r\n".charAt(matched) ? matched + 1 : value == '\r' ? 1 : 0;
			}
			return bytes.toString(StandardCharsets.ISO_8859_1);
		}

		/** Stops accepting connections and joins the daemon after closing its active sockets. */
		@Override
		public void close() throws IOException, InterruptedException {
			this.listener.close();
			this.worker.interrupt();
			this.worker.join(10_000);
			assertFalse(this.worker.isAlive(), "the relay worker must stop");
		}
	}

	/**
	 * Discard closes local resources without initiating an S3 upload.
	 */
	@Nested
	@DisplayName("Discarding an S3 export")
	class Discard {
		@Test
		@DisplayName("should remove the temporary file and cancel the exposed future without uploading")
		void shouldDiscardOpenHandleWithoutUploading() throws IOException {
			final ExportFileHandle handle = exportService.storeFile("discard.zip", null, "application/zip", null);
			final Path temporaryFile = workDirectory.resolve(handle.fileId().toString());
			handle.outputStream().write(new byte[]{1, 2, 3});
			assertTrue(Files.exists(temporaryFile));

			assertTrue(handle.discard());
			assertTrue(handle.fileForFetchFuture().isCancelled(), "the exposed future must be cancelled");
			assertFalse(Files.exists(temporaryFile), "discard must remove the temporary file");
			assertEquals(0, exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
			assertTrue(exportService.getFile(handle.fileId()).isEmpty());
			assertFalse(handle.discard(), "a second discard must be a no-op");
			handle.close();
			assertFalse(Files.exists(temporaryFile));
			assertEquals(0, exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
			assertTrue(s3Client.listObjects(builder -> builder.bucket(BUCKET_NAME)).contents().isEmpty(),
				"neither discard nor later close may upload an object");
			assertThrows(IOException.class, () -> handle.outputStream().write(4));
			assertThrows(IOException.class, () -> handle.outputStream().write(new byte[]{4}));
			assertThrows(IOException.class, () -> handle.outputStream().write(new byte[]{4}, 0, 1));
		}

		@Test
		@DisplayName("should retain a closed export for fetching")
		void shouldRetainPublishedFileWhenDiscardingClosedHandle() throws Exception {
			final ExportFileHandle handle = exportService.storeFile("retain.zip", null, "application/zip", null);
			handle.outputStream().write(new byte[]{1, 2, 3});
			handle.close();
			handle.fileForFetchFuture().get(30, TimeUnit.SECONDS);

			assertFalse(handle.discard());
			assertFalse(handle.fileForFetchFuture().isCancelled());
			assertEquals(1, exportService.listFilesToFetch(1, 10, Set.of()).getTotalRecordCount());
			try (final InputStream input = exportService.fetchFile(handle.fileId())) {
				assertArrayEquals(new byte[]{1, 2, 3}, input.readAllBytes());
			}
			assertEquals(1, s3Client.listObjects(builder -> builder.bucket(BUCKET_NAME)).contents().size());
		}
	}

	@Test
	@DisplayName("Should store new file to S3 bucket")
	void shouldStoreNewFile() throws IOException {
		writeFile("testFile.txt", "A,B");

		// verify the file was written
		final PaginatedList<FileForFetch> files = this.exportService.listFilesToFetch(1, Integer.MAX_VALUE, Set.of());
		assertEquals(1, files.getTotalRecordCount());

		final FileForFetch fileForFetch = files.getData().getFirst();
		assertEquals("testFile.txt", fileForFetch.name());
		assertEquals("With description ...", fileForFetch.description());
		assertEquals("text/plain", fileForFetch.contentType());
		assertEquals(15, fileForFetch.totalSizeInBytes());
		assertArrayEquals(new String[]{"A", "B"}, fileForFetch.origin());
	}

	@Test
	@DisplayName("Should list and filter files by origin tags")
	void shouldListAndFilterFiles() throws IOException {
		final Random rnd = new Random();
		final List<String[]> tags = new ArrayList<>(32);
		for (int i = 0; i < 28; i++) {
			final String[] theTags = Stream.generate(() -> Character.toString((char) ('A' + rnd.nextInt(16))))
				.limit(5)
				.toArray(String[]::new);
			tags.add(theTags);
			writeFile(
				"testFile" + i + ".txt",
				String.join(",", theTags)
			);
		}

		final PaginatedList<FileForFetch> fileForFetches = this.exportService.listFilesToFetch(1, 5, Set.of());
		assertArrayEquals(
			new String[]{
				"testFile27.txt", "testFile26.txt", "testFile25.txt", "testFile24.txt", "testFile23.txt"
			},
			fileForFetches.getData().stream().map(FileForFetch::name).toArray(String[]::new)
		);
		assertEquals(28, fileForFetches.getTotalRecordCount());

		assertArrayEquals(
			new String[]{
				"testFile2.txt", "testFile1.txt", "testFile0.txt"
			},
			this.exportService.listFilesToFetch(6, 5, Set.of())
				.getData().stream().map(FileForFetch::name).toArray(String[]::new)
		);

		final List<String> filteredNames = new ArrayList<>(32);
		for (int i = 0; i < tags.size(); i++) {
			final String[] tag = tags.get(i);
			if (Arrays.asList(tag).contains("A")) {
				filteredNames.add("testFile" + i + ".txt");
			}
		}

		assertArrayEquals(
			Lists.reverse(filteredNames).stream().limit(10).toArray(String[]::new),
			this.exportService.listFilesToFetch(1, 10, Set.of("A"))
				.getData().stream().map(FileForFetch::name).toArray(String[]::new)
		);
	}

	@Test
	@DisplayName("Should delete file from S3 bucket")
	void shouldDeleteFile() throws IOException {
		for (int i = 0; i < 5; i++) {
			writeFile("testFile" + i + ".txt", null);
		}

		final PaginatedList<FileForFetch> filesBeforeDelete = this.exportService.listFilesToFetch(1, 20, Set.of());
		assertEquals(5, filesBeforeDelete.getTotalRecordCount());

		this.exportService.deleteFile(filesBeforeDelete.getData().get(0).fileId());
		this.exportService.deleteFile(filesBeforeDelete.getData().get(3).fileId());

		assertEquals(3, this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount());
	}

	@Test
	@DisplayName("Should not fail when deleting file already removed by third party")
	void shouldNotFailWhenDeletingAlreadyDeletedObject() throws IOException {
		final FileForFetch storedFile = writeFile("thirdParty.txt", null);

		// Compute S3 object key the same way as service does: <fileId><extension>
		final String name = storedFile.name();
		final int dotIdx = name.lastIndexOf('.');
		final String ext = dotIdx >= 0 ? name.substring(dotIdx) : "";
		final String objectKey = storedFile.fileId().toString() + ext;

		// Simulate third-party deletion directly on S3
		this.s3Client.deleteObject(b -> b.bucket(BUCKET_NAME).key(objectKey));

		// Our service deletion must not throw even if the object is already gone
		assertDoesNotThrow(() -> this.exportService.deleteFile(storedFile.fileId()));

		// The file must be removed from the local cache as well
		assertTrue(this.exportService.getFile(storedFile.fileId()).isEmpty());
	}

	@Test
	@DisplayName("Should fetch file content from S3 bucket")
	void shouldFetchFile() throws IOException {
		final FileForFetch storedFile = writeFile("testFile.txt", "A,B");

		try (final InputStream inputStream = this.exportService.fetchFile(storedFile.fileId())) {
			final String content = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
			assertEquals("testFileContent", content);
		}
	}

	@Test
	@DisplayName("Should purge files based on age threshold")
	void shouldPurgeFiles() throws IOException {
		// Initialize some test files
		for (int i = 0; i < 10; i++) {
			writeFile(UUIDUtil.randomUUID() + ".txt", null);
		}

		// Check files before purging
		final int totalFilesBeforePurge = this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount();
		assertEquals(10, totalFilesBeforePurge);

		// Purge the files older than 2 minutes ago (should keep all since they're fresh)
		this.exportService.purgeFiles(OffsetDateTime.now().minusMinutes(2));

		// Check files after purging - should still have files since threshold is in the past
		final int totalFilesAfterPurge = this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount();
		assertEquals(10, totalFilesAfterPurge);

		// Purge files created before now (should remove all)
		this.exportService.purgeFiles(OffsetDateTime.now().plusMinutes(1));

		// Check files after purging
		final int totalFilesAfterPurge2 = this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount();
		assertEquals(0, totalFilesAfterPurge2);
	}

	/**
	 * The purge is planned once, by the constructor, and each later run is planned by the run before it, so a run
	 * that throws stops the purge until the engine restarts. Another caller removing a listed file while the purge
	 * walks the expired files - a client delete, a removal notification - must not make the run throw, and the purge
	 * must not report that file as one it failed to delete: it is gone, which is what the purge wanted.
	 *
	 * @throws IOException when the files cannot be stored
	 */
	@Test
	@DisplayName("Should plan the next purge when another caller removes a file during the purge")
	void shouldPlanTheNextPurgeWhenAFileIsRemovedDuringThePurge() throws IOException {
		this.exportService.close();
		this.exportOptions = S3ExportOptions.builder(this.exportOptions).historyExpirationSeconds(0).build();
		// the recording executor also holds the refresh back, so the purge works on the list the test filled
		final PlanRecordingExecutor executor = new PlanRecordingExecutor();
		this.exportService = createExportService(executor);
		// the constructor plans the purge before the refresh
		final Runnable purge = executor.getFirstPlanned();
		final FileForFetch first = writeFile("first.txt", null);
		final FileForFetch second = writeFile("second.txt", null);
		writeFile("third.txt", null);

		// listed newest first, the purge walks from the oldest: it takes `first`, and `second` vanishes before the
		// purge comes to it
		final Logger serviceLogger = (Logger) LoggerFactory.getLogger(ExportS3Service.class);
		final ListAppender<ILoggingEvent> purgeLog = new ListAppender<>();
		purgeLog.start();
		serviceLogger.addAppender(purgeLog);
		try (
			final LogEventHook concurrentRemoval = LogEventHook.attach(
				ExportS3Service.class, "Purging file from S3, because it has been created before",
				first.fileId().toString(), () -> this.exportService.deleteFile(second.fileId())
			)
		) {
			PlanRecordingExecutor.runAsScheduled(purge);
			concurrentRemoval.assertActionCompleted("the concurrent removal of `second` inside the purge");
		} finally {
			// detached before the service's close purges once more
			serviceLogger.detachAppender(purgeLog);
			purgeLog.stop();
		}

		final List<String> reportedFailures = purgeLog.list.stream()
			.filter(event -> event.getLevel() == Level.ERROR)
			.map(ILoggingEvent::getFormattedMessage)
			.filter(message -> message.contains(second.fileId().toString()))
			.toList();
		assertEquals(
			List.of(), reportedFailures,
			"a file another caller removed first must not be reported as a file the purge failed to delete"
		);
		assertEquals(2, executor.countPlans(purge), "the purge must plan its next run");
		assertEquals(
			0, this.exportService.listFilesToFetch(1, 20, Set.of()).getTotalRecordCount(),
			"the purge must carry on and delete the remaining expired file"
		);
	}

	/**
	 * Concurrent removal of the file chosen by the size trim satisfies the quota without producing an error.
	 *
	 * @throws IOException when the files cannot be stored or the service cannot be closed
	 */
	@Test
	@DisplayName("Should plan the next purge without errors when a size trim file is removed concurrently")
	void shouldPlanNextPurgeWhenSizeTrimFileIsRemovedConcurrently() throws IOException {
		this.exportService.close();
		this.exportOptions = S3ExportOptions.builder(this.exportOptions)
			.historyExpirationSeconds(TimeUnit.DAYS.toSeconds(1))
			.build();
		final PlanRecordingExecutor executor = new PlanRecordingExecutor();
		this.exportService = createExportService(executor);
		final Runnable purge = executor.getFirstPlanned();
		final FileForFetch oldest = writeLargeFile("oldest.txt", 600);
		final FileForFetch newest = writeLargeFile("newest.txt", 600);

		final Logger serviceLogger = (Logger) LoggerFactory.getLogger(ExportS3Service.class);
		final ListAppender<ILoggingEvent> purgeLog = new ListAppender<>();
		purgeLog.start();
		serviceLogger.addAppender(purgeLog);
		try (
			final LogEventHook concurrentRemoval = LogEventHook.attach(
				ExportS3Service.class, "Purging the oldest file from S3, because the storage grew too big",
				oldest.fileId().toString(), () -> this.exportService.deleteFile(oldest.fileId())
			)
		) {
			PlanRecordingExecutor.runAsScheduled(purge);
			concurrentRemoval.assertActionCompleted("the concurrent removal inside the size trim");
		} finally {
			serviceLogger.detachAppender(purgeLog);
			purgeLog.stop();
		}

		assertAll(
			() -> assertEquals(
				List.of(), purgeLog.list.stream()
					.filter(event -> event.getLevel() == Level.ERROR)
					.map(ILoggingEvent::getFormattedMessage)
					.toList()
			),
			() -> assertEquals(2, executor.countPlans(purge), "the purge must plan its next run"),
			() -> assertTrue(this.exportService.getFile(newest.fileId()).isPresent(), "the quota is already met")
		);
	}

	/**
	 * A pass that fails as a whole - here because the expiration is too long for the cutoff to be a date - must
	 * neither stop the purge nor make closing the service fail before it closes the S3 client.
	 *
	 * @throws IOException when the service of the set-up cannot be closed
	 */
	@Test
	@DisplayName("Should plan the next purge and close cleanly when a whole purge pass fails")
	void shouldPlanTheNextPurgeWhenWholePassFails() throws IOException {
		this.exportService.close();
		// `now - historyExpirationSeconds` lies outside the supported range of dates, so every pass throws
		this.exportOptions = S3ExportOptions.builder(this.exportOptions)
			.historyExpirationSeconds(Long.MAX_VALUE)
			.build();
		final PlanRecordingExecutor executor = new PlanRecordingExecutor();
		this.exportService = createExportService(executor);
		final Runnable purge = executor.getFirstPlanned();

		PlanRecordingExecutor.runAsScheduled(purge);

		assertEquals(2, executor.countPlans(purge), "the purge must plan its next run");
		assertDoesNotThrow(this.exportService::close, "closing must not fail with the purge it runs");
	}

	@Test
	@DisplayName("Should throw exception when fetching non-existent file")
	void shouldThrowExceptionWhenFetchingNonExistentFile() {
		final UUID nonExistentId = UUIDUtil.randomUUID();
		assertThrows(
			FileForFetchNotFoundException.class,
			() -> this.exportService.fetchFile(nonExistentId)
		);
	}

	@Test
	@DisplayName("Should throw exception when deleting non-existent file")
	void shouldThrowExceptionWhenDeletingNonExistentFile() {
		final UUID nonExistentId = UUIDUtil.randomUUID();
		assertThrows(
			FileForFetchNotFoundException.class,
			() -> this.exportService.deleteFile(nonExistentId)
		);
	}

	@Test
	@DisplayName("Should return file by ID when it exists")
	void shouldReturnFileByIdWhenExists() throws IOException {
		final FileForFetch storedFile = writeFile("test.txt", null);

		final Optional<FileForFetch> result = this.exportService.getFile(storedFile.fileId());

		assertTrue(result.isPresent());
		assertEquals(storedFile.fileId(), result.get().fileId());
		assertEquals("test.txt", result.get().name());
	}

	@Test
	@DisplayName("Should return empty optional when file not found")
	void shouldReturnEmptyOptionalWhenFileNotFound() {
		final UUID nonExistentId = UUIDUtil.randomUUID();

		final Optional<FileForFetch> result = this.exportService.getFile(nonExistentId);

		assertTrue(result.isEmpty());
	}

	@Test
	@DisplayName("Should purge oldest files when storage limit is exceeded")
	void shouldPurgeOldestFilesWhenStorageLimitExceeded() throws IOException {
		// The service is configured with sizeLimitBytes=1000
		// Write files that exceed this limit
		for (int i = 0; i < 5; i++) {
			writeFile("file" + i + ".txt", null);
		}

		// Write large files to exceed the limit (each file is 15 bytes, need to go over 1000)
		writeLargeFile("bigFile1.txt", 500);
		writeLargeFile("bigFile2.txt", 600);

		// Total is now: 5*15 + 500 + 600 = 75 + 1100 = 1175 bytes (exceeds 1000 limit)

		// Trigger purge with past date (to skip age-based purge and only trigger size-based)
		this.exportService.purgeFiles(OffsetDateTime.now().minusYears(1));

		// Verify some files were removed to bring storage under limit
		final PaginatedList<FileForFetch> remaining = this.exportService.listFilesToFetch(1, 20, Set.of());

		// Should have fewer than 7 files and newest files should be kept
		assertTrue(remaining.getTotalRecordCount() < 7);
		// Verify newest large file is kept
		assertTrue(remaining.getData().stream()
			           .anyMatch(f -> f.name().equals("bigFile2.txt")));
	}

	@Test
	@DisplayName("Should handle empty file upload")
	void shouldHandleEmptyFileUpload() throws IOException, InterruptedException, ExecutionException, TimeoutException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"empty.txt", "Empty file", "text/plain", null);

		// Close without writing anything
		handle.close();

		final FileForFetch result = handle.fileForFetchFuture().get(30, TimeUnit.SECONDS);
		assertEquals(0, result.totalSizeInBytes());
		assertEquals("empty.txt", result.name());

		try (final InputStream is = this.exportService.fetchFile(result.fileId())) {
			assertEquals(0, is.readAllBytes().length);
		}
	}

	@Test
	@DisplayName("Should handle file with special characters in name")
	void shouldHandleFileWithSpecialCharactersInName() throws IOException {
		final FileForFetch storedFile = writeFile("test file (1).txt", null);

		final PaginatedList<FileForFetch> files = this.exportService.listFilesToFetch(1, 10, Set.of());

		assertEquals(1, files.getTotalRecordCount());
		// Name may be sanitized by FileUtils.convertToSupportedName()
		assertNotNull(files.getData().getFirst().name());
	}

	@Test
	@DisplayName("Should handle file with unicode content")
	void shouldHandleFileWithUnicodeContent() throws IOException, InterruptedException, ExecutionException, TimeoutException {
		final String unicodeContent = "Hello \u4e16\u754c \ud83d\ude00";

		final ExportFileHandle handle = this.exportService.storeFile(
			"unicode.txt", "Description with \u00e9\u00e8", "text/plain", null);

		try (final OutputStream os = handle.outputStream()) {
			os.write(unicodeContent.getBytes(StandardCharsets.UTF_8));
		}

		final FileForFetch result = handle.fileForFetchFuture().get(30, TimeUnit.SECONDS);

		try (final InputStream is = this.exportService.fetchFile(result.fileId())) {
			assertEquals(unicodeContent, new String(is.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	@Test
	@DisplayName("Should handle null description")
	void shouldHandleNullDescription() throws IOException, InterruptedException, ExecutionException, TimeoutException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"test.txt", null, "text/plain", "origin");

		try (final OutputStream os = handle.outputStream()) {
			os.write("content".getBytes(StandardCharsets.UTF_8));
		}

		final FileForFetch result = handle.fileForFetchFuture().get(30, TimeUnit.SECONDS);
		assertNull(result.description());
	}

	@Test
	@DisplayName("Should return empty list when page is beyond available data")
	void shouldReturnEmptyListWhenPageBeyondAvailableData() throws IOException {
		writeFile("test.txt", null);

		final PaginatedList<FileForFetch> result = this.exportService.listFilesToFetch(100, 10, Set.of());

		assertEquals(1, result.getTotalRecordCount());
		assertTrue(result.getData().isEmpty());
	}

	@Test
	@DisplayName("Should handle page size larger than total files")
	void shouldHandlePageSizeLargerThanTotalFiles() throws IOException {
		for (int i = 0; i < 3; i++) {
			writeFile("test" + i + ".txt", null);
		}

		final PaginatedList<FileForFetch> result = this.exportService.listFilesToFetch(1, 100, Set.of());

		assertEquals(3, result.getTotalRecordCount());
		assertEquals(3, result.getData().size());
	}

	@Test
	@DisplayName("Should load existing files from S3 on startup")
	void shouldLoadExistingFilesOnStartup() throws IOException {
		// Store files using current service
		writeFile("file1.txt", "A,B");
		writeFile("file2.txt", "C,D");

		this.exportService.close();

		// Create a new service instance
		final ExportS3Service newService = createExportService();
		newService.awaitInitialization();

		try {
			final PaginatedList<FileForFetch> files = newService.listFilesToFetch(1, 10, Set.of());
			assertEquals(2, files.getTotalRecordCount());
		} finally {
			newService.close();
		}
	}

	@Test
	@DisplayName("Should handle multiple close calls gracefully")
	void shouldHandleMultipleCloseCallsGracefully() throws IOException {
		writeFile("test.txt", null);

		// Multiple close calls should not throw
		assertDoesNotThrow(() -> {
			this.exportService.close();
			this.exportService.close();
		});
	}

	@Test
	@DisplayName("Should return empty list when no files match origin filter")
	void shouldReturnEmptyListWhenNoOriginTagsMatch() throws IOException {
		writeFile("test1.txt", "A,B");
		writeFile("test2.txt", "C,D");

		final PaginatedList<FileForFetch> result = this.exportService.listFilesToFetch(1, 10, Set.of("X", "Y", "Z"));

		assertEquals(0, result.getTotalRecordCount());
	}

	@Test
	@DisplayName("Should handle filtering when some files have null origin")
	void shouldHandleFileWithNullOrigin() throws IOException {
		writeFile("withOrigin.txt", "A");
		writeFile("noOrigin.txt", null);

		// Files with null origin should not match any filter
		final PaginatedList<FileForFetch> filteredResult = this.exportService.listFilesToFetch(1, 10, Set.of("A"));
		assertEquals(1, filteredResult.getTotalRecordCount());

		// But should appear when no filter is applied
		final PaginatedList<FileForFetch> unfilteredResult = this.exportService.listFilesToFetch(1, 10, Set.of());
		assertEquals(2, unfilteredResult.getTotalRecordCount());
	}

	@Test
	@DisplayName("Should handle idempotent output stream close")
	void shouldHandleIdempotentOutputStreamClose() throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			"test.txt", "desc", "text/plain", null);

		try (final OutputStream os = handle.outputStream()) {
			os.write("content".getBytes(StandardCharsets.UTF_8));
			os.close(); // First close
			os.close(); // Second close - should not throw or duplicate upload
		}

		handle.fileForFetchFuture().join();
		final PaginatedList<FileForFetch> files = this.exportService.listFilesToFetch(1, 10, Set.of());
		assertEquals(1, files.getTotalRecordCount());
	}

	@Test
	@DisplayName("Should remove file from cache when object-removed event is received")
	void shouldRemoveFileFromCacheWhenObjectRemovedEventReceived() throws Exception {
		final FileForFetch stored = writeFile("removable.txt", "A");
		final String objectKey = stored.fileId() + ".txt";

		final NotificationRecords records = buildNotificationRecords(
			"s3:ObjectRemoved:Delete", objectKey
		);
		injectNotificationIterator(
			this.exportService,
			new FakeNotificationIterator(List.of(new Result<>(records)).iterator())
		);
		invokeRefreshFiles(this.exportService);

		assertTrue(
			this.exportService.getFile(stored.fileId()).isEmpty(),
			"File should be removed from cache after OBJECT_REMOVED event"
		);
	}

	@Test
	@DisplayName("Should add file to cache when object-created event is received")
	void shouldAddFileToCacheWhenObjectCreatedEventReceived() throws Exception {
		final UUID fileId = UUIDUtil.randomUUID();
		final String objectKey = fileId + ".txt";
		final OffsetDateTime created = OffsetDateTime.now();

		uploadDirectlyToS3(
			objectKey, "external-content".getBytes(StandardCharsets.UTF_8), Map.of(
				"file-id", fileId.toString(),
				"name", "external.txt",
				"description", "Uploaded externally",
				"content-type", "text/plain",
				"created", created.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
				"origin", "EXT"
			)
		);

		final NotificationRecords records = buildNotificationRecords(
			"s3:ObjectCreated:CompleteMultipartUpload", objectKey
		);
		injectNotificationIterator(
			this.exportService,
			new FakeNotificationIterator(List.of(new Result<>(records)).iterator())
		);
		invokeRefreshFiles(this.exportService);

		final Optional<FileForFetch> fetched = this.exportService.getFile(fileId);
		assertTrue(fetched.isPresent(), "File should appear in cache after OBJECT_CREATED event");
		assertEquals("external.txt", fetched.get().name());
		assertEquals("Uploaded externally", fetched.get().description());
		assertArrayEquals(new String[]{"EXT"}, fetched.get().origin());
	}

	@Test
	@DisplayName("Should update existing cache entry when object-created event received for same file")
	void shouldUpdateExistingCacheEntryWhenObjectCreatedEventReceivedForSameFile() throws Exception {
		final FileForFetch stored = writeFile("original.txt", "A");
		final String objectKey = stored.fileId() + ".txt";

		// Re-upload with different name in metadata
		uploadDirectlyToS3(
			objectKey, "updated-content".getBytes(StandardCharsets.UTF_8), Map.of(
				"file-id", stored.fileId().toString(),
				"name", "updated.txt",
				"description", "Updated externally",
				"content-type", "text/plain",
				"created", stored.created().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
				"origin", "A"
			)
		);

		final NotificationRecords records = buildNotificationRecords(
			"s3:ObjectCreated:Put", objectKey
		);
		injectNotificationIterator(
			this.exportService,
			new FakeNotificationIterator(List.of(new Result<>(records)).iterator())
		);
		invokeRefreshFiles(this.exportService);

		final Optional<FileForFetch> fetched = this.exportService.getFile(stored.fileId());
		assertTrue(fetched.isPresent(), "File should still be in cache");
		assertEquals("updated.txt", fetched.get().name(), "Name should be updated");

		// Verify no duplicates
		final PaginatedList<FileForFetch> all = this.exportService.listFilesToFetch(1, 100, Set.of());
		final long count = all.getData().stream()
			.filter(f -> f.fileId().equals(stored.fileId()))
			.count();
		assertEquals(1, count, "There should be no duplicate entries");
	}

	@Test
	@DisplayName("Should place new file at beginning of cache on created event")
	void shouldPlaceNewFileAtBeginningOfCacheOnCreatedEvent() throws Exception {
		writeFile("first.txt", null);
		writeFile("second.txt", null);

		final UUID newFileId = UUIDUtil.randomUUID();
		final String objectKey = newFileId + ".txt";
		uploadDirectlyToS3(
			objectKey, "new-content".getBytes(StandardCharsets.UTF_8), Map.of(
				"file-id", newFileId.toString(),
				"name", "newest.txt",
				"description", "",
				"content-type", "text/plain",
				"created", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
				"origin", ""
			)
		);

		final NotificationRecords records = buildNotificationRecords(
			"s3:ObjectCreated:Put", objectKey
		);
		injectNotificationIterator(
			this.exportService,
			new FakeNotificationIterator(List.of(new Result<>(records)).iterator())
		);
		invokeRefreshFiles(this.exportService);

		final PaginatedList<FileForFetch> files = this.exportService.listFilesToFetch(1, 10, Set.of());
		assertEquals(
			"newest.txt", files.getData().getFirst().name(),
			"Newly created file should be at the beginning of the list"
		);
	}

	@Test
	@DisplayName("Should handle multiple events in single notification batch")
	void shouldHandleMultipleEventsInSingleNotificationBatch() throws Exception {
		final FileForFetch toRemove = writeFile("toRemove.txt", null);
		final String removeKey = toRemove.fileId() + ".txt";

		// Upload 2 objects directly
		final UUID id1 = UUIDUtil.randomUUID();
		final UUID id2 = UUIDUtil.randomUUID();
		uploadDirectlyToS3(
			id1 + ".txt", "c1".getBytes(StandardCharsets.UTF_8), Map.of(
				"file-id", id1.toString(),
				"name", "ext1.txt",
				"description", "",
				"content-type", "text/plain",
				"created", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
				"origin", ""
			)
		);
		uploadDirectlyToS3(
			id2 + ".txt", "c2".getBytes(StandardCharsets.UTF_8), Map.of(
				"file-id", id2.toString(),
				"name", "ext2.txt",
				"description", "",
				"content-type", "text/plain",
				"created", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
				"origin", ""
			)
		);

		// Build a notification with 3 events (2 created + 1 removed)
		final String json = "{\"Records\":["
			+ "{\"eventName\":\"s3:ObjectCreated:Put\",\"s3\":{\"object\":{\"key\":\"" + id1 + ".txt\"}}},"
			+ "{\"eventName\":\"s3:ObjectCreated:Put\",\"s3\":{\"object\":{\"key\":\"" + id2 + ".txt\"}}},"
			+ "{\"eventName\":\"s3:ObjectRemoved:Delete\",\"s3\":{\"object\":{\"key\":\"" + removeKey + "\"}}}"
			+ "]}";
		final ObjectMapper mapper = new ObjectMapper();
		final NotificationRecords records = mapper.readValue(json, NotificationRecords.class);

		injectNotificationIterator(
			this.exportService,
			new FakeNotificationIterator(List.of(new Result<>(records)).iterator())
		);
		invokeRefreshFiles(this.exportService);

		assertTrue(this.exportService.getFile(id1).isPresent(), "First created file should be in cache");
		assertTrue(this.exportService.getFile(id2).isPresent(), "Second created file should be in cache");
		assertTrue(
			this.exportService.getFile(toRemove.fileId()).isEmpty(),
			"Removed file should no longer be in cache"
		);
	}

	@Test
	@DisplayName("Should ignore created event when object has no metadata")
	void shouldIgnoreCreatedEventWhenObjectHasNoMetadata() throws Exception {
		final int countBefore = this.exportService.listFilesToFetch(1, 100, Set.of()).getTotalRecordCount();

		// Upload object without user metadata
		final String objectKey = UUIDUtil.randomUUID() + ".txt";
		this.s3Client.putObject(
			PutObjectRequest.builder()
				.bucket(BUCKET_NAME)
				.key(objectKey)
				.contentType("text/plain")
				.build(),
			RequestBody.fromBytes("no-meta".getBytes(StandardCharsets.UTF_8))
		);

		final NotificationRecords records = buildNotificationRecords(
			"s3:ObjectCreated:Put", objectKey
		);
		injectNotificationIterator(
			this.exportService,
			new FakeNotificationIterator(List.of(new Result<>(records)).iterator())
		);
		invokeRefreshFiles(this.exportService);

		final int countAfter = this.exportService.listFilesToFetch(1, 100, Set.of()).getTotalRecordCount();
		assertEquals(
			countBefore, countAfter,
			"Cache should remain unchanged when object has no required metadata"
		);
	}

	@Test
	@DisplayName("Should ignore removed event for invalid object key")
	void shouldIgnoreRemovedEventForInvalidObjectKey() throws Exception {
		final FileForFetch stored = writeFile("keeper.txt", null);

		final NotificationRecords records = buildNotificationRecords(
			"s3:ObjectRemoved:Delete", "not-a-uuid.txt"
		);
		injectNotificationIterator(
			this.exportService,
			new FakeNotificationIterator(List.of(new Result<>(records)).iterator())
		);
		invokeRefreshFiles(this.exportService);

		assertTrue(
			this.exportService.getFile(stored.fileId()).isPresent(),
			"Existing file should remain in cache when invalid object key is processed"
		);
	}

	@Test
	@DisplayName("Should ignore removed event for non-existent file ID")
	void shouldIgnoreRemovedEventForNonExistentFileId() throws Exception {
		final FileForFetch stored = writeFile("existing.txt", null);

		final UUID randomId = UUIDUtil.randomUUID();
		final NotificationRecords records = buildNotificationRecords(
			"s3:ObjectRemoved:Delete", randomId + ".txt"
		);
		injectNotificationIterator(
			this.exportService,
			new FakeNotificationIterator(List.of(new Result<>(records)).iterator())
		);
		invokeRefreshFiles(this.exportService);

		assertTrue(
			this.exportService.getFile(stored.fileId()).isPresent(),
			"Existing file should remain in cache when event refers to non-existent file"
		);
		assertEquals(1, this.exportService.listFilesToFetch(1, 100, Set.of()).getTotalRecordCount());
	}

	@Test
	@DisplayName("Should strip x-amz-meta- prefix when normalizing metadata names")
	void shouldStripAmzPrefixWhenNormalizingMetadataNames() throws Exception {
		final Map<String, String> input = new HashMap<>();
		input.put("x-amz-meta-file-id", "v1");
		input.put("x-amz-meta-name", "v2");

		final Map<String, String> result = invokeNormalizeMetadataNames(input);

		assertEquals("v1", result.get("file-id"));
		assertEquals("v2", result.get("name"));
		assertFalse(result.containsKey("x-amz-meta-file-id"));
		assertFalse(result.containsKey("x-amz-meta-name"));
	}

	@Test
	@DisplayName("Should return same map when metadata already normalized")
	void shouldReturnSameMapWhenMetadataAlreadyNormalized() throws Exception {
		final Map<String, String> input = new HashMap<>();
		input.put("file-id", "v1");
		input.put("name", "v2");

		final Map<String, String> result = invokeNormalizeMetadataNames(input);

		assertSame(input, result, "Should return exact same map instance when no normalization needed");
	}

	// --- Fallback behavior ---

	@Test
	@DisplayName("Should lowercase and strip prefix for mixed case metadata")
	void shouldLowercaseAndStripPrefixForMixedCaseMetadata() throws Exception {
		final Map<String, String> input = new HashMap<>();
		input.put("X-Amz-Meta-File-Id", "v1");
		input.put("X-Amz-Meta-Name", "v2");

		final Map<String, String> result = invokeNormalizeMetadataNames(input);

		assertEquals("v1", result.get("file-id"));
		assertEquals("v2", result.get("name"));
		assertFalse(result.containsKey("X-Amz-Meta-File-Id"));
		assertFalse(result.containsKey("X-Amz-Meta-Name"));
	}

	@Test
	@DisplayName("Should return null from refreshFiles when notifications unsupported")
	void shouldReturnNullFromRefreshFilesWhenNotificationsUnsupported() throws Exception {
		// Do not inject an iterator — the service will try to connect to S3Mock
		// which does not support listenBucketNotification, causing an exception
		final Object result = invokeRefreshFiles(this.exportService);
		assertNull(result, "refreshFiles should return null when notification listening is unsupported");
	}

	/**
	 * Creates the service under test on an executor that runs a task with no delay at once, on the calling thread.
	 *
	 * @return the created service
	 */
	@Nonnull
	private ExportS3Service createExportService() {
		final ImmediateScheduledThreadPoolExecutor executor = new ImmediateScheduledThreadPoolExecutor();
		executor.setThreadFactory(Thread.ofPlatform().daemon(true).factory());
		return createExportService(executor);
	}

	/**
	 * Creates the service under test on a scheduler backed by the given executor, which the test tear-down shuts
	 * down together with the scheduler.
	 *
	 * @param executor the executor the service plans its purge and refresh tasks on
	 * @return the created service
	 */
	@Nonnull
	private ExportS3Service createExportService(@Nonnull ScheduledThreadPoolExecutor executor) {
		this.workDirectory = Path.of(System.getProperty("java.io.tmpdir"), "evita/work", UUID.randomUUID().toString());
		final Scheduler scheduler = new Scheduler(executor);
		this.schedulers.add(scheduler);
		return new ExportS3Service(
			this.exportOptions,
			scheduler,
			new FileManagementService(
				StorageOptions.builder(StorageOptions.temporary())
					.workDirectory(this.workDirectory)
					.build()
			)
		);
	}

	/**
	 * Helper method to write a file to the export service.
	 *
	 * @param fileName   the name of the file to write
	 * @param withOrigin comma-separated origin tags, or null for no tags
	 * @return the created {@link FileForFetch} instance
	 * @throws IOException if file writing fails
	 */
	@Nonnull
	private FileForFetch writeFile(@Nonnull String fileName, @Nullable String withOrigin) throws IOException {
		final ExportFileHandle exportFileHandle = this.exportService.storeFile(
			fileName,
			"With description ...",
			"text/plain",
			withOrigin
		);
		try (final OutputStream outputStream = exportFileHandle.outputStream()) {
			outputStream.write("testFileContent".getBytes(StandardCharsets.UTF_8));
		}
		// Wait for the async upload to complete
		try {
			return exportFileHandle.fileForFetchFuture().get(30, TimeUnit.SECONDS);
		} catch (InterruptedException | ExecutionException | TimeoutException e) {
			throw new IOException("Failed to wait for file upload to complete", e);
		}
	}

	/**
	 * Helper method to write a large file with specified size to the export service.
	 *
	 * @param fileName    the name of the file to write
	 * @param sizeInBytes the size of the file content in bytes
	 * @return the created {@link FileForFetch} instance
	 * @throws IOException if file writing fails
	 */
	@Nonnull
	private FileForFetch writeLargeFile(@Nonnull String fileName, int sizeInBytes) throws IOException {
		final ExportFileHandle handle = this.exportService.storeFile(
			fileName, "Large file", "application/octet-stream", null);
		try (final OutputStream os = handle.outputStream()) {
			final byte[] data = new byte[sizeInBytes];
			Arrays.fill(data, (byte) 'X');
			os.write(data);
		}
		try {
			return handle.fileForFetchFuture().get(30, TimeUnit.SECONDS);
		} catch (InterruptedException | ExecutionException | TimeoutException e) {
			throw new IOException("Failed to wait for file upload", e);
		}
	}

	/**
	 * Uploads an object directly to S3 (bypassing the export service) with user metadata.
	 *
	 * @param objectKey the S3 object key
	 * @param content   the file content bytes
	 * @param metadata  the user metadata to attach
	 */
	private void uploadDirectlyToS3(
		@Nonnull String objectKey,
		@Nonnull byte[] content,
		@Nonnull Map<String, String> metadata
	) {
		this.s3Client.putObject(
			PutObjectRequest.builder()
				.bucket(BUCKET_NAME)
				.key(objectKey)
				.contentType("application/octet-stream")
				.metadata(metadata)
				.build(),
			RequestBody.fromBytes(content)
		);
	}

	/**
	 * A fake {@link CloseableIterator} that returns pre-built notification records
	 * for testing the `refreshFiles()` event processing loop.
	 */
	private record FakeNotificationIterator(@Nonnull Iterator<Result<NotificationRecords>> delegate)
		implements CloseableIterator<Result<NotificationRecords>> {

		@Override
		public boolean hasNext() {
			return this.delegate.hasNext();
		}

		@Override
		public Result<NotificationRecords> next() {
			return this.delegate.next();
		}

		@Override
		public void close() {
			// no-op
		}
	}

}
