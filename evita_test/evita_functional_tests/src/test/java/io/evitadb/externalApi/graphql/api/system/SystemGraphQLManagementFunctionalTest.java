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

package io.evitadb.externalApi.graphql.api.system;

import io.evitadb.api.CatalogState;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.ServerTask;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.core.Evita;
import io.evitadb.core.transaction.engine.EngineMutationProgressStatus;
import io.evitadb.export.file.configuration.FileSystemExportOptions;
import io.evitadb.externalApi.ExternalApiWebSocketFunctionTestsSupport;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.http.MimeTypes;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.tester.GraphQLTester;
import io.restassured.response.ExtractableResponse;
import io.restassured.response.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.TASK;
import static io.restassured.RestAssured.given;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests of the management fields of the GraphQL system API - backups, restores, server tasks and files of the export
 * storage - and of the plain HTTP routes next to it that transfer the binary data.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@DisplayName("GraphQL system API management fields")
@Tag(GRAPHQL)
@Tag(EXTERNAL_API)
@Tag(MANAGEMENT)
@Tag(TASK)
public class SystemGraphQLManagementFunctionalTest extends SystemGraphQLEndpointFunctionalTest
	implements ExternalApiWebSocketFunctionTestsSupport {

	private static final String GRAPHQL_MANAGEMENT = "GraphQLManagementForSystemApi";
	private static final String TASK_SELECTION =
		"{ taskId taskType simplifiedState progress publicExceptionMessage resultFile { fileId totalSizeInBytes " +
			"downloadUrl } }";

	@Override
	@DataSet(value = GRAPHQL_MANAGEMENT, openWebApi = GraphQLProvider.CODE, readOnly = false, destroyAfterClass = true)
	protected DataCarrier setUp(Evita evita) {
		return super.setUpData(evita, 20, false);
	}

	/**
	 * Waits until the task with the given id ends and returns its final status.
	 */
	@Nonnull
	private static TaskStatus<?, ?> awaitTask(@Nonnull Evita evita, @Nonnull String taskId) throws Exception {
		final UUID id = UUID.fromString(taskId);
		final ServerTask<?, ?> task = evita.management()
			.getWaitingTask(it -> it.getStatus().taskId().equals(id))
			.orElseThrow(() -> new AssertionError("Task `" + taskId + "` is not known to the server."));
		task.getFutureResult().handle((result, ex) -> null).get(30, TimeUnit.SECONDS);
		return task.getStatus();
	}

	/**
	 * Returns the absolute URL of the given path of the system API.
	 */
	@Nonnull
	private static String systemUrl(@Nonnull GraphQLTester tester, @Nonnull String path) {
		return tester.getBaseUrl() + "/" + SYSTEM_URL + path;
	}

	@Test
	@UseDataSet(GRAPHQL_MANAGEMENT)
	@DisplayName("should back up a catalog, read the task, download the archive and delete it")
	void shouldBackUpDownloadAndDelete(Evita evita, GraphQLTester tester) throws Exception {
		final String taskId = tester.test(SYSTEM_URL)
			.document(
				"mutation { backupCatalog(catalogName: \"%s\", includingWal: false) %s }", TEST_CATALOG, TASK_SELECTION
			)
			.executeAndExpectOkAndThen()
			.body("data.backupCatalog.taskType", equalTo("BackupTask"))
			.extract()
			.path("data.backupCatalog.taskId");
		assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, taskId).simplifiedState());

		final ExtractableResponse<Response> task = tester.test(SYSTEM_URL)
			.document("query { task(taskId: \"%s\") %s }", taskId, TASK_SELECTION)
			.executeAndExpectOkAndThen()
			.body("data.task.simplifiedState", equalTo("FINISHED"))
			.body("data.task.resultFile.downloadUrl", containsString("/system/files/"))
			.extract();
		final String fileId = task.path("data.task.resultFile.fileId");
		final String downloadUrl = task.path("data.task.resultFile.downloadUrl");

		final byte[] content = given()
			.relaxedHTTPSValidation()
			.when()
			.get(tester.getBaseUrl().replaceAll("^(https?://[^/]+).*$", "$1") + downloadUrl)
			.then()
			.statusCode(200)
			.header("Content-Disposition", containsString("attachment; filename=\""))
			.extract()
			.asByteArray();
		assertEquals(
			evita.management().getFileToFetch(UUID.fromString(fileId)).orElseThrow().totalSizeInBytes(),
			content.length
		);
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
			assertNotNull(zip.getNextEntry());
		}

		tester.test(SYSTEM_URL)
			.document(
				"query { files(origins: [\"BackupTask\"], pageNumber: 1, pageSize: 100) " +
					"{ pageNumber totalRecordCount data { fileId } } }"
			)
			.executeAndExpectOkAndThen()
			.body("data.files.pageNumber", equalTo(1))
			.body("data.files.data.fileId", hasItem(fileId));
		tester.test(SYSTEM_URL)
			.document("query { tasks(taskTypes: [\"BackupTask\"], states: [FINISHED]) { data { taskId } } }")
			.executeAndExpectOkAndThen()
			.body("data.tasks.data.taskId", hasItem(taskId));

		tester.test(SYSTEM_URL)
			.document("mutation { deleteFile(fileId: \"%s\") }", fileId)
			.executeAndExpectOkAndThen()
			.body("data.deleteFile", equalTo(true));
		tester.test(SYSTEM_URL)
			.document("query { file(fileId: \"%s\") { fileId } }", fileId)
			.executeAndExpectOkAndThen()
			.body("data.file", nullValue());
		given()
			.relaxedHTTPSValidation()
			.when()
			.get(systemUrl(tester, "/files/" + fileId + "/content"))
			.then()
			.statusCode(404);
	}

	@Test
	@UseDataSet(GRAPHQL_MANAGEMENT)
	@DisplayName("should refuse a backup of a read-only catalog with an error")
	void shouldRefuseBackupOfReadOnlyCatalog(Evita evita, GraphQLTester tester) {
		final String catalogName = "readOnlyForGqlBackup";
		evita.defineCatalog(catalogName);
		evita.makeCatalogAlive(catalogName);
		evita.makeCatalogImmutable(catalogName);
		try {
			tester.test(SYSTEM_URL)
				.document("mutation { backupCatalog(catalogName: \"%s\") { taskId } }", catalogName)
				.executeAndExpectErrorsAndThen();
		} finally {
			evita.makeCatalogMutable(catalogName);
			evita.deleteCatalogIfExists(catalogName);
		}
	}

	@Test
	@UseDataSet(GRAPHQL_MANAGEMENT)
	@DisplayName("should upload an archive through the plain HTTP route and restore an inactive catalog")
	void shouldUploadAndRestore(Evita evita, GraphQLTester tester) throws Exception {
		final String restoredCatalog = "gqlRestoredFromUpload";
		final FileForFetch backup = evita.management().backupCatalog(TEST_CATALOG, null, null, false).join();
		final byte[] archive = Files.readAllBytes(
			backup.path(((FileSystemExportOptions) evita.getConfiguration().export()).getDirectory())
		);
		final int chunkSize = Math.max(1024, archive.length / 2);
		String fileId = null;
		String taskId = null;
		for (int from = 0; from < archive.length; from += chunkSize) {
			final ExtractableResponse<Response> response = given()
				.relaxedHTTPSValidation()
				.contentType(MimeTypes.APPLICATION_OCTET_STREAM)
				.body(Arrays.copyOfRange(archive, from, Math.min(archive.length, from + chunkSize)))
				.when()
				.post(
					systemUrl(
						tester,
						"/catalogs-async/restore-upload?catalogName=" + restoredCatalog + "&totalSizeInBytes=" +
							archive.length + "&offset=" + from + (fileId == null ? "" : "&fileId=" + fileId)
					)
				)
				.then()
				.statusCode(200)
				.extract();
			fileId = response.path("fileId");
			taskId = response.path("task.taskId");
		}
		assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, taskId).simplifiedState());
		assertEquals(Optional.of(CatalogState.INACTIVE), evita.getCatalogState(restoredCatalog));
		evita.deleteCatalogIfExists(restoredCatalog);
	}

	@Test
	@UseDataSet(GRAPHQL_MANAGEMENT)
	@DisplayName("should restore from a server file and to a version, and cancel an unknown task")
	void shouldRestoreFromFileAndToVersion(Evita evita, GraphQLTester tester) throws Exception {
		final FileForFetch backup = evita.management().backupCatalog(TEST_CATALOG, null, null, false).join();
		final String restoreTaskId = tester.test(SYSTEM_URL)
			.document(
				"mutation { restoreCatalogFromFile(catalogName: \"gqlRestoredFromFile\", fileId: \"%s\") { taskId } }",
				backup.fileId()
			)
			.executeAndExpectOkAndThen()
			.extract()
			.path("data.restoreCatalogFromFile.taskId");
		assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, restoreTaskId).simplifiedState());
		assertTrue(evita.getCatalogNames().contains("gqlRestoredFromFile"));
		evita.deleteCatalogIfExists("gqlRestoredFromFile");

		final String versionTaskId = tester.test(SYSTEM_URL)
			.document(
				"mutation { restoreCatalogToVersion(catalogName: \"%s\", " +
					"targetCatalogName: \"gqlRestoredToVersion\") " +
					"{ taskId } }",
				TEST_CATALOG
			)
			.executeAndExpectOkAndThen()
			.extract()
			.path("data.restoreCatalogToVersion.taskId");
		assertEquals(TaskSimplifiedState.FINISHED, awaitTask(evita, versionTaskId).simplifiedState());
		assertTrue(evita.getCatalogNames().contains("gqlRestoredToVersion"));
		evita.deleteCatalogIfExists("gqlRestoredToVersion");

		tester.test(SYSTEM_URL)
			.document("mutation { cancelTask(taskId: \"%s\") }", UUID.randomUUID())
			.executeAndExpectOkAndThen()
			.body("data.cancelTask", equalTo(false));
		tester.test(SYSTEM_URL)
			.document("query { engineMutationProgress(progressId: \"%s\") { progressId } }", UUID.randomUUID())
			.executeAndExpectOkAndThen()
			.body("data.engineMutationProgress", nullValue());
	}

	@Test
	@UseDataSet(GRAPHQL_MANAGEMENT)
	@DisplayName("should poll the status of an engine operation")
	void shouldPollEngineMutationProgress(Evita evita, GraphQLTester tester) throws Exception {
		final String catalogName = "gqlProgressCatalog";
		evita.defineCatalog(catalogName);
		evita.makeCatalogAlive(catalogName);
		final String progressId = tester.test(SYSTEM_URL)
			.document("mutation { deactivateCatalogWithProgress(name: \"%s\") { progressId } }", catalogName)
			.executeAndExpectOkAndThen()
			.extract()
			.path("data.deactivateCatalogWithProgress.progressId");
		assertNotNull(progressId);
		awaitEngineOperation(evita, progressId);
		tester.test(SYSTEM_URL)
			.document(
				"query { engineMutationProgress(progressId: \"%s\") " +
					"{ progressId percentCompleted finished failed errorCode publicMessage } }",
				progressId
			)
			.executeAndExpectOkAndThen()
			.body("data.engineMutationProgress.progressId", equalTo(progressId))
			.body("data.engineMutationProgress.finished", equalTo(true))
			.body("data.engineMutationProgress.failed", equalTo(false));
		evita.deleteCatalogIfExists(catalogName);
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

	@Test
	@UseDataSet(GRAPHQL_MANAGEMENT)
	@DisplayName("should stream the status of a task through a subscription")
	void shouldStreamTaskStatus(Evita evita, GraphQLTester tester) throws Exception {
		final String taskId = tester.test(SYSTEM_URL)
			.document("mutation { fullBackupCatalog(catalogName: \"%s\") { taskId } }", TEST_CATALOG)
			.executeAndExpectOkAndThen()
			.extract()
			.path("data.fullBackupCatalog.taskId");
		awaitTask(evita, taskId);
		final String subscriptionId = createSubscriptionId();

		tester.testWebSocket(
			SYSTEM_URL,
			ctx -> {
				ctx.writer().write(createConnectionInitMessage());
				ctx.writer().write(
					"{\"id\":\"" + subscriptionId + "\",\"type\":\"subscribe\"," +
						"\"payload\":{\"query\":\"subscription { " +
						"onTaskStatusChange(taskId: \\\"" + taskId + "\\\") { taskId simplifiedState " +
						"resultFile { downloadUrl } } }\"}}"
				);
			},
			3, receivedEvents -> {
				assertConnectionAckEvent(receivedEvents.get(0));
				assertNextEvent(receivedEvents.get(1), subscriptionId)
					.node("payload.data.onTaskStatusChange.simplifiedState")
					.isEqualTo("FINISHED");
				assertNextEvent(receivedEvents.get(1), subscriptionId)
					.node("payload.data.onTaskStatusChange.resultFile.downloadUrl")
					.isString()
					.contains("/system/files/");
				assertThatJson(receivedEvents.get(2)).node("type").isEqualTo("complete");
			}
		);
	}
}
