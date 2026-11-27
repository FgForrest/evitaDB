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

package io.evitadb.externalApi.rest.api.system;

import io.evitadb.api.CatalogState;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.ServerTask;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.core.Evita;
import io.evitadb.core.transaction.engine.EngineMutationProgressStatus;
import io.evitadb.export.file.configuration.FileSystemExportOptions;
import io.evitadb.externalApi.ExternalApiWebSocketFunctionTestsSupport;
import io.evitadb.externalApi.http.MimeTypes;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.rest.api.testSuite.RestEndpointFunctionalTest;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.tester.RestTester;
import io.evitadb.test.tester.RestTester.Request;
import io.restassured.response.ExtractableResponse;
import io.restassured.response.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.REST;
import static io.evitadb.test.TestTags.TASK;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests of the management endpoints of the REST system API: backups, restores, server tasks and files of the export
 * storage.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@DisplayName("REST system API management endpoints")
@Tag(REST)
@Tag(EXTERNAL_API)
@Tag(MANAGEMENT)
@Tag(TASK)
class SystemRestManagementFunctionalTest extends RestEndpointFunctionalTest
	implements ExternalApiWebSocketFunctionTestsSupport {

	private static final String SYSTEM_URL = "system";
	private static final String REST_MANAGEMENT = "RESTManagementForSystemApi";

	@Override
	@DataSet(value = REST_MANAGEMENT, openWebApi = RestProvider.CODE, readOnly = false, destroyAfterClass = true)
	protected DataCarrier setUp(Evita evita, EvitaServer evitaServer) {
		return super.setUpData(evita, evitaServer, 20, false);
	}

	/**
	 * Waits until the task with the given id ends and returns its final status.
	 */
	@Nonnull
	private static TaskStatus<?, ?> awaitTask(@Nonnull Evita evita, @Nonnull UUID taskId) throws Exception {
		final ServerTask<?, ?> task = evita.management()
			.getWaitingTask(it -> it.getStatus().taskId().equals(taskId))
			.orElseThrow(() -> new AssertionError("Task `" + taskId + "` is not known to the server."));
		task.getFutureResult().handle((result, ex) -> null).get(30, TimeUnit.SECONDS);
		return task.getStatus();
	}

	/**
	 * Waits until the engine operation with the given progress id ends.
	 */
	private static void awaitEngineOperation(@Nonnull Evita evita, @Nonnull String progressId) throws Exception {
		final CompletableFuture<Void> finished = new CompletableFuture<>();
		evita.subscribeToEngineMutationProgress(UUID.fromString(progressId)).subscribe(
			new Flow.Subscriber<>() {
				@Override
				public void onSubscribe(Flow.Subscription subscription) {
					subscription.request(Long.MAX_VALUE);
				}

				@Override
				public void onNext(EngineMutationProgressStatus item) {
					// only the end matters
				}

				@Override
				public void onError(Throwable throwable) {
					finished.complete(null);
				}

				@Override
				public void onComplete() {
					finished.complete(null);
				}
			}
		);
		finished.get(30, TimeUnit.SECONDS);
	}

	/**
	 * Starts a backup of the catalog through the REST API and returns the id of the backup task.
	 */
	@Nonnull
	private static UUID startBackup(@Nonnull RestTester tester, @Nonnull String catalogName) {
		final ExtractableResponse<Response> response = tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/" + catalogName + "/actions/backup")
			.httpMethod(Request.METHOD_POST)
			.requestBody("{\"includingWal\": false}")
			.executeAndThen()
			.statusCode(202)
			.header("Location", notNullValue())
			.body("taskType", equalTo("BackupTask"))
			.body("catalogName", equalTo(catalogName))
			.extract();
		final UUID taskId = UUID.fromString(response.path("taskId"));
		assertTrue(
			response.header("Location").endsWith("/system/tasks/" + taskId),
			"Unexpected Location: " + response.header("Location")
		);
		return taskId;
	}

	/**
	 * Reads the archive of a fresh backup of the catalog directly from the export storage.
	 */
	@Nonnull
	private static byte[] backupArchive(@Nonnull Evita evita, @Nonnull String catalogName) throws IOException {
		final FileForFetch backup = evita.management().backupCatalog(catalogName, null, null, false).join();
		return Files.readAllBytes(
			backup.path(((FileSystemExportOptions) evita.getConfiguration().export()).getDirectory())
		);
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should back up a catalog, poll the task, download the archive and delete it")
	void shouldBackUpPollDownloadAndDeleteArchive(Evita evita, RestTester tester) throws Exception {
		final UUID taskId = startBackup(tester, TEST_CATALOG);
		assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, taskId).simplifiedState());

		final ExtractableResponse<Response> task = tester.test(SYSTEM_URL)
			.urlPathSuffix("/tasks/" + taskId)
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body("simplifiedState", equalTo("FINISHED"))
			.body("progress", equalTo(100))
			.body("resultFile.fileId", notNullValue())
			.body("exceptionWithStackTrace", equalTo(null))
			.extract();
		final String fileId = task.path("resultFile.fileId");
		final long totalSize = Long.parseLong(task.path("resultFile.totalSizeInBytes"));

		tester.test(SYSTEM_URL)
			.urlPathSuffix("/files/" + fileId)
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body("fileId", equalTo(fileId))
			.body("contentType", equalTo("application/zip"));

		final ExtractableResponse<Response> download = tester.test(SYSTEM_URL)
			.urlPathSuffix("/files/" + fileId + "/content")
			.httpMethod(Request.METHOD_GET)
			.acceptHeader(MimeTypes.ALL)
			.executeAndThen()
			.statusCode(200)
			.header("Content-Disposition", containsString("attachment; filename=\""))
			.extract();
		final byte[] content = download.asByteArray();
		assertEquals(totalSize, content.length);
		assertEquals(String.valueOf(totalSize), download.header("Content-Length"));
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
			final ZipEntry firstEntry = zip.getNextEntry();
			assertNotNull(firstEntry, "The downloaded archive must be a valid ZIP file.");
		}

		tester.test(SYSTEM_URL)
			.urlPathSuffix("/files/" + fileId)
			.httpMethod(Request.METHOD_DELETE)
			.executeAndThen()
			.statusCode(204);
		tester.test(SYSTEM_URL)
			.urlPathSuffix("/files/" + fileId + "/content")
			.httpMethod(Request.METHOD_GET)
			.acceptHeader(MimeTypes.ALL)
			.executeAndThen()
			.statusCode(404);
		tester.test(SYSTEM_URL)
			.urlPathSuffix("/files/" + fileId)
			.httpMethod(Request.METHOD_DELETE)
			.executeAndThen()
			.statusCode(404);
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should start a full backup")
	void shouldStartFullBackup(Evita evita, RestTester tester) throws Exception {
		final String taskId = tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/" + TEST_CATALOG + "/actions/full-backup")
			.httpMethod(Request.METHOD_POST)
			.executeAndThen()
			.statusCode(202)
			.body("taskType", equalTo("FullBackupTask"))
			.extract()
			.path("taskId");
		assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, UUID.fromString(taskId)).simplifiedState());
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should answer 404 for a backup of an unknown catalog and unknown tasks and files")
	void shouldAnswerNotFoundForUnknownResources(RestTester tester) {
		tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/unknownCatalog/actions/backup")
			.httpMethod(Request.METHOD_POST)
			.requestBody("{}")
			.executeAndThen()
			.statusCode(404);
		for (String path : List.of("/tasks/" + UUID.randomUUID(), "/files/" + UUID.randomUUID(),
			"/files/" + UUID.randomUUID() + "/content", "/catalogs-async/progress/" + UUID.randomUUID())) {
			tester.test(SYSTEM_URL)
				.urlPathSuffix(path)
				.httpMethod(Request.METHOD_GET)
				.acceptHeader(MimeTypes.ALL)
				.executeAndThen()
				.statusCode(404);
		}
		tester.test(SYSTEM_URL)
			.urlPathSuffix("/tasks/" + UUID.randomUUID())
			.httpMethod(Request.METHOD_DELETE)
			.executeAndThen()
			.statusCode(404);
		tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/restore")
			.httpMethod(Request.METHOD_POST)
			.requestBody("{\"fileId\": \"%s\", \"catalogName\": \"restoredUnknown\"}", UUID.randomUUID())
			.executeAndThen()
			.statusCode(404);
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should refuse a backup of a read-only catalog and create no task")
	void shouldRefuseBackupOfReadOnlyCatalog(Evita evita, RestTester tester) {
		final String catalogName = "readOnlyForBackup";
		evita.defineCatalog(catalogName);
		evita.makeCatalogAlive(catalogName);
		evita.makeCatalogImmutable(catalogName);
		try {
			final int tasksBefore = evita.management().listTaskStatuses(1, 1000, null).getTotalRecordCount();
			tester.test(SYSTEM_URL)
				.urlPathSuffix("/catalogs-async/" + catalogName + "/actions/backup")
				.httpMethod(Request.METHOD_POST)
				.requestBody("{}")
				.executeAndThen()
				.statusCode(400);
			assertEquals(tasksBefore, evita.management().listTaskStatuses(1, 1000, null).getTotalRecordCount());
		} finally {
			evita.makeCatalogMutable(catalogName);
			evita.deleteCatalogIfExists(catalogName);
		}
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should upload an archive in chunks with offsets and restore an inactive catalog from it")
	void shouldUploadArchiveInChunksAndRestore(Evita evita, RestTester tester) throws Exception {
		final String restoredCatalog = "restoredFromUpload";
		final byte[] archive = backupArchive(evita, TEST_CATALOG);
		final int chunkSize = Math.max(1024, archive.length / 3);
		String fileId = null;
		String taskId = null;
		for (int from = 0; from < archive.length; from += chunkSize) {
			final byte[] chunk = Arrays.copyOfRange(archive, from, Math.min(archive.length, from + chunkSize));
			final ExtractableResponse<Response> response = tester.test(SYSTEM_URL)
				.urlPathSuffix(
					"/catalogs-async/restore-upload?catalogName=" + restoredCatalog +
						"&totalSizeInBytes=" + archive.length + "&offset=" + from +
						(fileId == null ? "" : "&fileId=" + fileId)
				)
				.httpMethod(Request.METHOD_POST)
				.contentTypeHeader(MimeTypes.APPLICATION_OCTET_STREAM)
				.binaryRequestBody(chunk)
				.executeAndThen()
				.statusCode(200)
				.body("read", equalTo(String.valueOf(Math.min(archive.length, from + chunkSize))))
				.extract();
			fileId = response.path("fileId");
			taskId = response.path("task.taskId");
		}
		assertNotNull(taskId);
		assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, UUID.fromString(taskId)).simplifiedState());
		assertEquals(Optional.of(CatalogState.INACTIVE), evita.getCatalogState(restoredCatalog));

		// the last chunk repeated after the restore reports the task without restoring again
		final int lastFrom = (archive.length - 1) / chunkSize * chunkSize;
		tester.test(SYSTEM_URL)
			.urlPathSuffix(
				"/catalogs-async/restore-upload?catalogName=" + restoredCatalog + "&totalSizeInBytes=" +
					archive.length + "&offset=" + lastFrom + "&fileId=" + fileId
			)
			.httpMethod(Request.METHOD_POST)
			.contentTypeHeader(MimeTypes.APPLICATION_OCTET_STREAM)
			.binaryRequestBody(Arrays.copyOfRange(archive, lastFrom, archive.length))
			.executeAndThen()
			.statusCode(200)
			.body("task.simplifiedState", equalTo("FINISHED"));

		evita.deleteCatalogIfExists(restoredCatalog);
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should refuse a chunk over the maximum request size with 413 naming the limit")
	void shouldRefuseOversizedChunk(RestTester tester) {
		tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/restore-upload?catalogName=tooLarge&totalSizeInBytes=10000000")
			.httpMethod(Request.METHOD_POST)
			.contentTypeHeader(MimeTypes.APPLICATION_OCTET_STREAM)
			.binaryRequestBody(new byte[3 * 1024 * 1024])
			.executeAndThen()
			.statusCode(413);
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should restore a catalog from a server file and poll its activation")
	void shouldRestoreFromServerFileAndPollActivation(Evita evita, RestTester tester) throws Exception {
		final String restoredCatalog = "restoredFromServerFile";
		final FileForFetch backup = evita.management().backupCatalog(TEST_CATALOG, null, null, false).join();
		final String taskId = tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/restore")
			.httpMethod(Request.METHOD_POST)
			.requestBody("{\"fileId\": \"%s\", \"catalogName\": \"%s\"}", backup.fileId(), restoredCatalog)
			.executeAndThen()
			.statusCode(202)
			.body("taskType", containsString("RestoreTask"))
			.extract()
			.path("taskId");
		assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, UUID.fromString(taskId)).simplifiedState());

		// a name of an existing catalog is refused right away
		tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/restore")
			.httpMethod(Request.METHOD_POST)
			.requestBody("{\"fileId\": \"%s\", \"catalogName\": \"%s\"}", backup.fileId(), restoredCatalog)
			.executeAndThen()
			.statusCode(400);

		// activation through the engine operation of #995, observed by polling its progress id
		final String progressId = tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/" + restoredCatalog)
			.httpMethod(Request.METHOD_PATCH)
			.requestBody("{\"state\": \"ALIVE\"}")
			.executeAndThen()
			.statusCode(202)
			.extract()
			.path("progressId");
		awaitEngineOperation(evita, progressId);
		final Map<String, Object> status = tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/progress/" + progressId)
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body("progressId", equalTo(progressId))
			.body("finished", equalTo(true))
			.body("failed", equalTo(false))
			.extract()
			.as(Map.class);
		assertTrue(status.containsKey("percentCompleted"));

		evita.deleteCatalogIfExists(restoredCatalog);
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should restore a catalog to its current version under another name")
	void shouldRestoreCatalogToVersion(Evita evita, RestTester tester) throws Exception {
		final String target = "restoredToVersion";
		final String taskId = tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/" + TEST_CATALOG + "/actions/restore-to-version")
			.httpMethod(Request.METHOD_POST)
			.requestBody("{\"targetCatalogName\": \"%s\"}", target)
			.executeAndThen()
			.statusCode(202)
			.extract()
			.path("taskId");
		assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, UUID.fromString(taskId)).simplifiedState());
		assertTrue(evita.getCatalogNames().contains(target));
		evita.deleteCatalogIfExists(target);

		tester.test(SYSTEM_URL)
			.urlPathSuffix("/catalogs-async/unknownCatalog/actions/restore-to-version")
			.httpMethod(Request.METHOD_POST)
			.requestBody("{}")
			.executeAndThen()
			.statusCode(404);
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should list tasks and files filtered and paginated")
	void shouldListTasksAndFiles(Evita evita, RestTester tester) throws Exception {
		final UUID taskId = startBackup(tester, TEST_CATALOG);
		awaitTask(evita, taskId);

		tester.test(SYSTEM_URL)
			.urlPathSuffix("/tasks?taskType=BackupTask&state=FINISHED&pageNumber=1&pageSize=50")
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body("pageNumber", equalTo(1))
			.body("pageSize", equalTo(50))
			.body("data.taskId", org.hamcrest.Matchers.hasItem(taskId.toString()))
			.body("data.taskType", org.hamcrest.Matchers.everyItem(equalTo("BackupTask")));
		tester.test(SYSTEM_URL)
			.urlPathSuffix("/files?origin=BackupTask&origin=BackupTask")
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(200)
			.body("totalRecordCount", org.hamcrest.Matchers.greaterThan(0));
		tester.test(SYSTEM_URL)
			.urlPathSuffix("/tasks?pageSize=0")
			.httpMethod(Request.METHOD_GET)
			.executeAndThen()
			.statusCode(400);
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should route catalogs named after literal path segments to the catalogs")
	void shouldRouteCatalogsNamedAfterLiteralPathSegments(Evita evita, RestTester tester) throws Exception {
		// each name is a literal segment of a route next to the catalog routes under `catalogs-async`
		for (String catalogName : List.of("restore", "restore-upload", "progress", "actions")) {
			evita.defineCatalog(catalogName);
			try {
				evita.makeCatalogAlive(catalogName);
				final UUID backupTaskId = startBackup(tester, catalogName);
				assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, backupTaskId).simplifiedState());

				final String progressId = tester.test(SYSTEM_URL)
					.urlPathSuffix("/catalogs-async/" + catalogName)
					.httpMethod(Request.METHOD_DELETE)
					.executeAndThen()
					.statusCode(202)
					.extract()
					.path("progressId");
				assertNotNull(progressId);
				awaitEngineOperation(evita, progressId);
				assertFalse(evita.getCatalogNames().contains(catalogName), catalogName);
			} finally {
				// a failure must not leave the catalog in the shared data set
				evita.deleteCatalogIfExists(catalogName);
			}
		}
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should back up a catalog that is warming up and restore it warming up")
	void shouldBackUpWarmingUpCatalogAndRestoreIt(Evita evita, RestTester tester) throws Exception {
		final String catalogName = "warmingUpForBackup";
		final String restoredCatalog = "restoredWarmingUp";
		evita.defineCatalog(catalogName);
		evita.updateCatalog(
			catalogName,
			session -> {
				session.defineEntitySchema("product");
				session.upsertEntity(session.createNewEntity("product", 1));
			}
		);
		assertEquals(Optional.of(CatalogState.WARMING_UP), evita.getCatalogState(catalogName));
		try {
			final TaskStatus<?, ?> backup = awaitTask(evita, startBackup(tester, catalogName));
			assertEquals(
				TaskSimplifiedState.FINISHED, backup.simplifiedState(),
				"The backup failed: " + backup.publicExceptionMessage()
			);
			final String restoreTaskId = tester.test(SYSTEM_URL)
				.urlPathSuffix("/catalogs-async/restore")
				.httpMethod(Request.METHOD_POST)
				.requestBody(
					"{\"fileId\": \"%s\", \"catalogName\": \"%s\"}",
					((FileForFetch) backup.result()).fileId(), restoredCatalog
				)
				.executeAndThen()
				.statusCode(202)
				.extract()
				.path("taskId");
			assertEquals(
				TaskSimplifiedState.FINISHED, awaitTask(evita, UUID.fromString(restoreTaskId)).simplifiedState()
			);

			evita.activateCatalog(restoredCatalog);
			assertEquals(Optional.of(CatalogState.WARMING_UP), evita.getCatalogState(restoredCatalog));
			assertEquals(
				1,
				evita.queryCatalog(restoredCatalog, session -> {
					return session.getEntityCollectionSize("product");
				}).intValue()
			);
		} finally {
			evita.deleteCatalogIfExists(restoredCatalog);
			evita.deleteCatalogIfExists(catalogName);
		}
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should stream the status of a task over WebSocket until it ends")
	void shouldStreamTaskStatus(Evita evita, RestTester tester) throws Exception {
		final UUID taskId = startBackup(tester, TEST_CATALOG);
		awaitTask(evita, taskId);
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
			},
			3, receivedEvents -> {
				assertConnectionAckEvent(receivedEvents.get(0));
				assertNextEvent(receivedEvents.get(1), subscriptionId)
					.node("payload.data.simplifiedState")
					.isEqualTo("FINISHED");
				assertThatJson(receivedEvents.get(2)).node("type").isEqualTo("complete");
			}
		);
	}

	@Test
	@UseDataSet(REST_MANAGEMENT)
	@DisplayName("should document the management endpoints in the OpenAPI specification")
	void shouldDocumentManagementEndpoints(RestTester tester) {
		final String specification = tester.test(SYSTEM_URL)
			.httpMethod(Request.METHOD_GET)
			.acceptHeader(MimeTypes.APPLICATION_JSON)
			.executeAndThen()
			.statusCode(200)
			.extract()
			.asString();
		assertTrue(specification.contains("/catalogs-async/restore-upload"));
		assertTrue(specification.contains("application/octet-stream"));
		assertTrue(specification.contains("\"Location\""));
		assertFalse(specification.contains("exceptionWithStackTrace"));
	}
}
