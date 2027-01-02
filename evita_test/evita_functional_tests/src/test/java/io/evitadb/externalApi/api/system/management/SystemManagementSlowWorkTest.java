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

package io.evitadb.externalApi.api.system.management;

import com.linecorp.armeria.client.ClientFactory;
import com.linecorp.armeria.client.WebClient;
import com.linecorp.armeria.common.HttpData;
import com.linecorp.armeria.common.HttpObject;
import com.linecorp.armeria.common.ResponseHeaders;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.ThreadPoolOptions;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.ExternalApiWebSocketFunctionTestsSupport;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.configuration.CertificateOptions;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.graphql.configuration.GraphQLOptions;
import io.evitadb.externalApi.http.ExternalApiServer;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.rest.configuration.RestOptions;
import io.evitadb.spi.export.model.ExportFileHandle;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.tester.GraphQLTester;
import io.evitadb.test.tester.RestTester;
import io.evitadb.utils.FileUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;

import javax.annotation.Nonnull;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.EXPORT;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.REST;
import static io.evitadb.test.TestTags.TASK;
import static io.restassured.RestAssured.given;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Verifies the management endpoints of the REST and GraphQL system APIs against work that outlasts the request
 * timeout. The server runs on real thread pools with a request timeout of {@value #REQUEST_TIMEOUT_MILLIS} ms and a
 * service pool of a single thread, so a test can hold the pool and keep every backup or restore waiting for as long
 * as it needs - deterministically, without a slow disk or a large catalog. An operation answering within the
 * timeout while its work cannot even start proves that the request never waits for the work.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@DisplayName("System API management endpoints with work outlasting the request timeout")
@Tag(EXTERNAL_API)
@Tag(REST)
@Tag(GRAPHQL)
@Tag(MANAGEMENT)
@Tag(TASK)
@Tag(EXPORT)
@TestInstance(Lifecycle.PER_CLASS)
class SystemManagementSlowWorkTest implements EvitaTestSupport, ExternalApiWebSocketFunctionTestsSupport {
	private static final String DATA_SET = "systemManagementSlowWork";
	private static final String CATALOG = "slowWorkCatalog";
	private static final String SYSTEM_URL = "system";
	/**
	 * Leaves headroom for request processing while the service thread is held.
	 */
	private static final int REQUEST_TIMEOUT_MILLIS = 5_000;
	/**
	 * Size of the file streamed to a slow client - far over what the flow-control windows of the client buffer.
	 */
	private static final int DOWNLOAD_SIZE = 6 * 1024 * 1024;
	/**
	 * Rate the slow client reads at (bytes per second) - the download takes about 10.7 seconds.
	 */
	private static final long SLOW_CLIENT_BYTES_PER_SECOND = 576L * 1024L;

	private TestPaths paths;
	private Evita evita;
	private ExternalApiServer server;
	private RestTester restTester;
	private GraphQLTester graphQLTester;
	private ClientFactory clientFactory;
	/**
	 * Base URL that requires HTTP/2 for streaming downloads with the configured flow-control windows.
	 */
	private String restDownloadBaseUrl;
	private FileForFetch backup;
	private byte[] backupArchive;

	@BeforeAll
	void setUp() throws Exception {
		this.paths = createTestPaths("SystemManagementSlowWork");
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths)
				.server(
					ServerOptions.builder()
						// a single service thread lets the test hold every backup and restore in the queue
						.serviceThreadPool(
							ThreadPoolOptions.serviceThreadPoolBuilder()
								.minThreadCount(1)
								.maxThreadCount(1)
								.queueSize(10_000)
								.build()
						)
						.closeSessionsAfterSecondsOfInactivity(-1)
						.build()
				)
				.build(),
			true, null, null,
			// real thread pools - the default of a test run is an immediate executor that would run the work inline
			false
		);
		this.evita.defineCatalog(CATALOG);
		this.evita.updateCatalog(
			CATALOG,
			session -> {
				session.defineEntitySchema("product");
				for (int i = 1; i <= 20; i++) {
					session.upsertEntity(session.createNewEntity("product", i));
				}
			}
		);
		this.evita.makeCatalogAlive(CATALOG);
		this.backup = this.evita.management().backupCatalog(CATALOG, null, null, false).get(30, TimeUnit.SECONDS);
		this.backupArchive = Files.readAllBytes(this.backup.path(this.paths.export()));

		final int[] ports = getPortManager().allocatePorts(DATA_SET, 2);
		this.server = new ExternalApiServer(
			this.evita,
			ApiOptions.builder()
				.requestTimeoutInMillis(REQUEST_TIMEOUT_MILLIS)
				.certificate(
					CertificateOptions.builder()
						.folderPath(this.paths.storage() + "-certificates")
						.build()
				)
				.enable(RestProvider.CODE, new RestOptions("localhost:" + ports[0]))
				.enable(GraphQLProvider.CODE, new GraphQLOptions("localhost:" + ports[1]))
				.build()
		);
		this.server.start();
		final String restHost = "localhost:" + ports[0];
		this.restTester = new RestTester("https://" + restHost + "/rest");
		this.restDownloadBaseUrl = "h2://" + restHost + "/rest";
		this.graphQLTester = new GraphQLTester("https://localhost:" + ports[1] + "/gql");
		// Warm the system GraphQL request path before testing operations with the service pool held.
		this.graphQLTester.test(SYSTEM_URL)
			.document("query { __typename }")
			.executeAndExpectOkAndThen();
		this.clientFactory = ClientFactory.builder()
			.tlsNoVerify()
			// small windows make the server wait for the slow client instead of handing it the whole file at once
			.http2InitialConnectionWindowSize(65_535)
			.http2InitialStreamWindowSize(65_535)
			.build();
	}

	@AfterAll
	void tearDown() {
		if (this.clientFactory != null) {
			this.clientFactory.close();
		}
		if (this.graphQLTester != null) {
			this.graphQLTester.close();
		}
		if (this.server != null) {
			this.server.close();
		}
		if (this.evita != null) {
			this.evita.close();
		}
		getPortManager().releasePorts(DATA_SET);
		cleanupTestPaths(this.paths);
		try {
			FileUtils.deleteDirectory(Path.of(this.paths.storage() + "-certificates"));
		} catch (RuntimeException e) {
			// a leftover folder of generated certificates harms nothing
		}
	}

	/**
	 * Occupies the only thread of the service pool until the returned latch is released, so that every task submitted
	 * meanwhile stays queued.
	 *
	 * @return latch releasing the service pool
	 * @throws InterruptedException when interrupted while waiting for the pool to be occupied
	 */
	@Nonnull
	private CountDownLatch holdServicePool() throws InterruptedException {
		final CountDownLatch occupied = new CountDownLatch(1);
		final CountDownLatch release = new CountDownLatch(1);
		this.evita.getServiceExecutor().execute(
			() -> {
				occupied.countDown();
				try {
					// Keep the worker occupied even if WebSocket subscription setup is delayed.
					release.await();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
		);
		try {
			assertTrue(occupied.await(30, TimeUnit.SECONDS), "The service pool was not occupied in time.");
			return release;
		} catch (InterruptedException | AssertionError e) {
			// A worker that starts after the wait fails must be able to exit.
			release.countDown();
			throw e;
		}
	}

	/**
	 * Returns the current status of the task.
	 *
	 * @param taskId id of the task
	 * @return the status
	 */
	@Nonnull
	private TaskStatus<?, ?> status(@Nonnull String taskId) {
		return this.evita.management()
			.getTaskStatus(UUID.fromString(taskId))
			.orElseThrow(() -> new AssertionError("Task `" + taskId + "` is not known to the server."));
	}

	/**
	 * Waits until every task ends and asserts that each one finished.
	 *
	 * @param taskIds ids of the tasks
	 */
	private void assertAllFinish(@Nonnull List<String> taskIds) throws Exception {
		for (String taskId : taskIds) {
			// the status is what clients observe - the future of a sequence completes a moment before its status ends
			await().atMost(60, TimeUnit.SECONDS).until(
				() -> status(taskId).simplifiedState() == TaskSimplifiedState.FINISHED ||
					status(taskId).simplifiedState() == TaskSimplifiedState.FAILED
			);
			final TaskStatus<?, ?> status = status(taskId);
			assertEquals(
				TaskSimplifiedState.FINISHED, status.simplifiedState(),
				"Task `" + status.taskType() + "` failed: " + status.publicExceptionMessage()
			);
		}
	}

	/**
	 * Asserts that no copy of a backup for a restore was left in the work directory.
	 */
	private void assertNoRestoreCopyLeft() throws IOException {
		try (Stream<Path> files = Files.list(this.paths.work())) {
			assertEquals(
				List.of(),
				files.map(it -> it.getFileName().toString()).filter(it -> it.startsWith("restore-copy-")).toList()
			);
		}
	}

	/**
	 * Stores a file of random content in the export storage.
	 *
	 * @param content content of the file
	 * @return the stored file
	 */
	@Nonnull
	private FileForFetch storeFile(@Nonnull byte[] content) throws Exception {
		final ExportFileHandle handle = this.evita.management().exportService().storeFile(
			"slow-download.bin", "File streamed to a slow client", "application/octet-stream", "test"
		);
		try {
			final OutputStream outputStream = handle.outputStream();
			outputStream.write(content);
		} finally {
			handle.close();
		}
		return handle.fileForFetchFuture().get(30, TimeUnit.SECONDS);
	}

	/**
	 * Starts a download of the file through the REST API.
	 *
	 * @param fileId     id of the file
	 * @param subscriber subscriber of the response
	 */
	private void download(@Nonnull UUID fileId, @Nonnull Subscriber<HttpObject> subscriber) {
		WebClient.builder(this.restDownloadBaseUrl)
			.factory(this.clientFactory)
			// neither the client timeout nor its length cap may be what ends the transfer
			.responseTimeoutMillis(0)
			.maxResponseLength(0)
			.build()
			.get("/" + SYSTEM_URL + "/files/" + fileId + "/content")
			.subscribe(subscriber);
	}

	/**
	 * Counts the descriptors of this process open on the file. The server runs in the same JVM, so a descriptor left
	 * open on a downloaded file is a stream the server did not close.
	 *
	 * @param file the file
	 * @return number of open descriptors
	 */
	private static long openDescriptors(@Nonnull Path file) throws IOException {
		final Path target = file.toRealPath();
		try (Stream<Path> descriptors = Files.list(Path.of("/proc/self/fd"))) {
			return descriptors
				.filter(
					it -> {
						try {
							return Files.readSymbolicLink(it).equals(target);
						} catch (IOException | UnsupportedOperationException e) {
							// the descriptor was closed meanwhile or is not a link
							return false;
						}
					}
				)
				.count();
		}
	}

	@Nested
	@DisplayName("Task-creating operations")
	class TaskCreatingOperations {

		@Test
		@DisplayName("should accept every REST operation within the timeout while its work cannot start")
		void shouldAcceptEveryRestOperationWhileTheWorkWaits() throws Exception {
			final RestTester tester = SystemManagementSlowWorkTest.this.restTester;
			final byte[] archive = SystemManagementSlowWorkTest.this.backupArchive;
			final List<String> taskIds = new ArrayList<>(5);
			final CountDownLatch release = holdServicePool();
			try {
				taskIds.add(
					tester.test(SYSTEM_URL)
						.urlPathSuffix("/catalogs-async/" + CATALOG + "/actions/backup")
						.httpMethod(RestTester.Request.METHOD_POST)
						.requestBody("{\"includingWal\": false}")
						.executeAndThen()
						.statusCode(202)
						.extract()
						.path("taskId")
				);
				taskIds.add(
					tester.test(SYSTEM_URL)
						.urlPathSuffix("/catalogs-async/" + CATALOG + "/actions/full-backup")
						.httpMethod(RestTester.Request.METHOD_POST)
						.requestBody("{}")
						.executeAndThen()
						.statusCode(202)
						.extract()
						.path("taskId")
				);
				taskIds.add(
					tester.test(SYSTEM_URL)
						.urlPathSuffix("/catalogs-async/" + CATALOG + "/actions/restore-to-version")
						.httpMethod(RestTester.Request.METHOD_POST)
						.requestBody("{\"targetCatalogName\": \"restSlowToVersion\"}")
						.executeAndThen()
						.statusCode(202)
						.extract()
						.path("taskId")
				);
				final String restoreFromFileTaskId = tester.test(SYSTEM_URL)
					.urlPathSuffix("/catalogs-async/restore")
					.httpMethod(RestTester.Request.METHOD_POST)
					.requestBody(
						"{\"fileId\": \"%s\", \"name\": \"restSlowFromFile\"}",
						SystemManagementSlowWorkTest.this.backup.fileId()
					)
					.executeAndThen()
					.statusCode(202)
					.extract()
					.path("taskId");
				taskIds.add(restoreFromFileTaskId);
				// the only chunk is the last one, which submits the restore
				taskIds.add(
					tester.test(SYSTEM_URL)
						.urlPathSuffix(
							"/catalogs-async/restore-upload?name=restSlowFromUpload&totalSizeInBytes=" +
								archive.length
						)
						.httpMethod(RestTester.Request.METHOD_POST)
						.contentTypeHeader("application/octet-stream")
						.binaryRequestBody(archive)
						.executeAndThen()
						.statusCode(200)
						.extract()
						.path("task.taskId")
				);

				for (String taskId : taskIds) {
					assertEquals(TaskSimplifiedState.QUEUED, status(taskId).simplifiedState());
				}
				// the copy of the backup is the first step of the restore, so it has not started either
				assertEquals(0, status(restoreFromFileTaskId).progress());
			} finally {
				release.countDown();
			}

			assertAllFinish(taskIds);
			assertNoRestoreCopyLeft();
			for (String catalog : List.of("restSlowToVersion", "restSlowFromFile", "restSlowFromUpload")) {
				SystemManagementSlowWorkTest.this.evita.deleteCatalogIfExists(catalog);
			}
		}

		@Test
		@DisplayName("should accept every GraphQL operation within the timeout while its work cannot start")
		void shouldAcceptEveryGraphQLOperationWhileTheWorkWaits() throws Exception {
			final GraphQLTester tester = SystemManagementSlowWorkTest.this.graphQLTester;
			final byte[] archive = SystemManagementSlowWorkTest.this.backupArchive;
			final List<String> taskIds = new ArrayList<>(5);
			final CountDownLatch release = holdServicePool();
			try {
				taskIds.add(
					tester.test(SYSTEM_URL)
						.document("mutation { backupCatalog(name: \"%s\") { taskId } }", CATALOG)
						.executeAndExpectOkAndThen()
						.extract()
						.path("data.backupCatalog.taskId")
				);
				taskIds.add(
					tester.test(SYSTEM_URL)
						.document("mutation { fullBackupCatalog(name: \"%s\") { taskId } }", CATALOG)
						.executeAndExpectOkAndThen()
						.extract()
						.path("data.fullBackupCatalog.taskId")
				);
				taskIds.add(
					tester.test(SYSTEM_URL)
						.document(
							"mutation { restoreCatalogToVersion(name: \"%s\", " +
								"targetCatalogName: \"gqlSlowToVersion\") { taskId } }",
							CATALOG
						)
						.executeAndExpectOkAndThen()
						.extract()
						.path("data.restoreCatalogToVersion.taskId")
				);
				final String restoreFromFileTaskId = tester.test(SYSTEM_URL)
					.document(
						"mutation { restoreCatalogFromFile(name: \"gqlSlowFromFile\", fileId: \"%s\") " +
							"{ taskId } }",
						SystemManagementSlowWorkTest.this.backup.fileId()
					)
					.executeAndExpectOkAndThen()
					.extract()
					.path("data.restoreCatalogFromFile.taskId");
				taskIds.add(restoreFromFileTaskId);
				taskIds.add(
					given()
						.relaxedHTTPSValidation()
						.contentType("application/octet-stream")
						.body(archive)
						.when()
						.post(
							tester.getBaseUrl() + "/" + SYSTEM_URL +
								"/catalogs-async/restore-upload?name=gqlSlowFromUpload&totalSizeInBytes=" +
								archive.length
						)
						.then()
						.statusCode(200)
						.extract()
						.path("task.taskId")
				);

				for (String taskId : taskIds) {
					assertEquals(TaskSimplifiedState.QUEUED, status(taskId).simplifiedState());
				}
				assertEquals(0, status(restoreFromFileTaskId).progress());
			} finally {
				release.countDown();
			}

			assertAllFinish(taskIds);
			assertNoRestoreCopyLeft();
			for (String catalog : List.of("gqlSlowToVersion", "gqlSlowFromFile", "gqlSlowFromUpload")) {
				SystemManagementSlowWorkTest.this.evita.deleteCatalogIfExists(catalog);
			}
		}

		@Test
		@DisplayName("should report a task cancelled while queued as failed with a public message only")
		void shouldReportCancelledTaskAsFailedWithPublicMessageOnly() throws Exception {
			final RestTester tester = SystemManagementSlowWorkTest.this.restTester;
			final String taskId;
			final CountDownLatch release = holdServicePool();
			try {
				taskId = tester.test(SYSTEM_URL)
					.urlPathSuffix("/catalogs-async/" + CATALOG + "/actions/backup")
					.httpMethod(RestTester.Request.METHOD_POST)
					.requestBody("{}")
					.executeAndThen()
					.statusCode(202)
					.extract()
					.path("taskId");
				tester.test(SYSTEM_URL)
					.urlPathSuffix("/tasks/" + taskId)
					.httpMethod(RestTester.Request.METHOD_DELETE)
					.executeAndThen()
					.statusCode(200)
					.body(equalTo("true"));
			} finally {
				release.countDown();
			}

			tester.test(SYSTEM_URL)
				.urlPathSuffix("/tasks/" + taskId)
				.httpMethod(RestTester.Request.METHOD_GET)
				.executeAndThen()
				.statusCode(200)
				.body("simplifiedState", equalTo("FAILED"))
				.body("publicExceptionMessage", notNullValue())
				.body("exceptionWithStackTrace", equalTo(null));
			SystemManagementSlowWorkTest.this.graphQLTester.test(SYSTEM_URL)
				.document(
					"query { task(taskId: \"%s\") { simplifiedState publicExceptionMessage } }", taskId
				)
				.executeAndExpectOkAndThen()
				.body("data.task.simplifiedState", equalTo("FAILED"))
				.body("data.task.publicExceptionMessage", notNullValue());
		}
	}

	@Nested
	@DisplayName("Task status push")
	class TaskStatusPush {

		@Test
		@DisplayName("should push the live status of a task over WebSocket from queued to finished")
		void shouldPushLiveStatusOverWebSocket() throws Exception {
			final RestTester tester = SystemManagementSlowWorkTest.this.restTester;
			final CountDownLatch release = holdServicePool();
			try {
				final String taskId = tester.test(SYSTEM_URL)
					.urlPathSuffix("/catalogs-async/" + CATALOG + "/actions/backup")
					.httpMethod(RestTester.Request.METHOD_POST)
					.requestBody("{}")
					.executeAndThen()
					.statusCode(202)
					.extract()
					.path("taskId");
				final String subscriptionId = createSubscriptionId();

				tester.testWebSocket(
					SYSTEM_URL,
					"/tasks/progress",
					ctx -> {
						ctx.writer().write(createConnectionInitMessage());
						ctx.writer().write(
							"{\"id\":\"" + subscriptionId + "\",\"type\":\"subscribe\",\"payload\":{\"taskId\":\"" +
								taskId + "\"}}"
						);
						// the acknowledgement and the status of the task still waiting in the queue
						ctx.awaitEvents(2);
						release.countDown();
						assertTrue(
							ctx.tryAwaitEvents(
								events -> events.getLast().contains("\"complete\""), Duration.ofSeconds(60)
							),
							"The subscription did not complete."
						);
					},
					4,
					receivedEvents -> {
						assertConnectionAckEvent(receivedEvents.get(0));
						assertNextEvent(receivedEvents.get(1), subscriptionId)
							.node("payload.data.simplifiedState")
							.isEqualTo("QUEUED");
						assertNextEvent(receivedEvents.get(receivedEvents.size() - 2), subscriptionId)
							.node("payload.data.simplifiedState")
							.isEqualTo("FINISHED");
						assertThatJson(receivedEvents.getLast()).node("type").isEqualTo("complete");
					}
				);
			} finally {
				release.countDown();
			}
		}
	}

	@Nested
	@DisplayName("File download")
	class FileDownload {

		@Test
		@DisplayName("should stream a file to a client reading far longer than the request timeout")
		void shouldStreamFileToSlowClient() throws Exception {
			final byte[] content = new byte[DOWNLOAD_SIZE];
			new Random(42).nextBytes(content);
			final FileForFetch file = storeFile(content);
			final ByteArrayOutputStream received = new ByteArrayOutputStream(DOWNLOAD_SIZE);
			final AtomicReference<ResponseHeaders> headers = new AtomicReference<>();
			final CompletableFuture<Long> finished = new CompletableFuture<>();
			final ScheduledExecutorService pacer = Executors.newSingleThreadScheduledExecutor();
			final AtomicReference<Subscription> subscriptionRef = new AtomicReference<>();
			final long elapsedMillis;
			try {
				download(
					file.fileId(),
					new Subscriber<>() {
						private Subscription subscription;
						/**
						 * Starts the download clock when the final response headers arrive.
						 */
						private long startNanos;

						@Override
						public void onSubscribe(Subscription subscription) {
							this.subscription = subscription;
							subscriptionRef.set(subscription);
							subscription.request(1);
						}

						@Override
						public void onNext(HttpObject item) {
							if (item instanceof ResponseHeaders responseHeaders) {
								if (responseHeaders.status().isInformational()) {
									this.subscription.request(1);
									return;
								}
								this.startNanos = System.nanoTime();
								headers.set(responseHeaders);
							} else if (item instanceof HttpData data) {
								received.writeBytes(data.array());
							}
							// read at the paced rate: the next item is requested when the bytes so far are due
							final long dueNanos =
								this.startNanos + received.size() * 1_000_000_000L / SLOW_CLIENT_BYTES_PER_SECOND;
							pacer.schedule(
								() -> this.subscription.request(1),
								Math.max(0L, dueNanos - System.nanoTime()), TimeUnit.NANOSECONDS
							);
						}

						@Override
						public void onError(Throwable throwable) {
							finished.completeExceptionally(throwable);
						}

						@Override
						public void onComplete() {
							finished.complete(System.nanoTime() - this.startNanos);
						}
					}
				);
				elapsedMillis = TimeUnit.NANOSECONDS.toMillis(finished.get(60, TimeUnit.SECONDS));
			} finally {
				// on a failure the transfer may still be running - it must not outlive the test
				final Subscription subscription = subscriptionRef.get();
				if (subscription != null && !finished.isDone()) {
					subscription.cancel();
				}
				pacer.shutdownNow();
			}

			assertEquals(200, headers.get().status().code());
			assertTrue(
				elapsedMillis > 2L * REQUEST_TIMEOUT_MILLIS,
				"The download must outlast the request timeout to prove anything, it took " + elapsedMillis + " ms."
			);
			assertArrayEquals(content, received.toByteArray());
			SystemManagementSlowWorkTest.this.evita.management().deleteFile(file.fileId());
		}

		@Test
		@DisplayName("should close the file when the client leaves in the middle of the download")
		void shouldCloseFileWhenClientLeaves() throws Exception {
			assumeTrue(Files.isDirectory(Path.of("/proc/self/fd")), "Open descriptors are observable only on Linux.");
			final byte[] content = new byte[DOWNLOAD_SIZE];
			new Random(7).nextBytes(content);
			final FileForFetch file = storeFile(content);
			final Path path = file.path(SystemManagementSlowWorkTest.this.paths.export());
			final AtomicReference<Subscription> subscriptionRef = new AtomicReference<>();
			final AtomicLong receivedBytes = new AtomicLong();
			final CountDownLatch someDataArrived = new CountDownLatch(1);

			download(
				file.fileId(),
				new Subscriber<>() {
					@Override
					public void onSubscribe(Subscription subscription) {
						subscriptionRef.set(subscription);
						// a handful of items, then the client stalls until it leaves
						subscription.request(4);
					}

					@Override
					public void onNext(HttpObject item) {
						if (item instanceof HttpData data) {
							receivedBytes.addAndGet(data.length());
							someDataArrived.countDown();
						}
					}

					@Override
					public void onError(Throwable throwable) {
						// the cancellation ends the response, nothing to record
					}

					@Override
					public void onComplete() {
						// the client never reads the whole file
					}
				}
			);
			assertTrue(someDataArrived.await(30, TimeUnit.SECONDS), "No data of the file arrived.");
			assertNotEquals(0L, openDescriptors(path), "The server must hold the file open while streaming it.");

			subscriptionRef.get().cancel();

			// the file is released asynchronously once the response ends, there is no signal to wait on
			await().atMost(30, TimeUnit.SECONDS).until(() -> openDescriptors(path) == 0L);
			assertTrue(receivedBytes.get() < DOWNLOAD_SIZE, "The client must leave before the end of the file.");
			SystemManagementSlowWorkTest.this.evita.management().deleteFile(file.fileId());
		}
	}

}
