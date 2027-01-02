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

package io.evitadb.core.management;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.FileForFetchNotFoundException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.Task;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.core.Evita;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.TASK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the restore of a catalog from a backup archive already stored on the server: the copy out of the export
 * storage is the first step of the restore task, the local copy is unique per restore and never outlives the task,
 * and everything that can be refused is refused synchronously.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@DisplayName("Restoring a catalog from a server file")
@Tag(ENGINE)
@Tag(MANAGEMENT)
@Tag(TASK)
class RestoreCatalogFromServerFileTest implements EvitaTestSupport {
	private TestPaths paths;
	private Evita evita;
	private FileForFetch backup;

	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("RestoreCatalogFromServerFile");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema("product");
				for (int i = 1; i <= 10; i++) {
					session.upsertEntity(session.createNewEntity("product", i));
				}
			}
		);
		this.backup = this.evita.management()
			.backupCatalog(TEST_CATALOG, null, null, false)
			.join();
	}

	@AfterEach
	void tearDown() {
		if (this.evita != null && this.evita.isActive()) {
			this.evita.close();
		}
		cleanupTestPaths(this.paths);
	}

	/**
	 * Waits for the task to finish and returns its final status.
	 *
	 * @param task the task to wait for
	 * @return final status of the task
	 */
	@Nonnull
	private static TaskStatus<?, ?> await(@Nonnull Task<?, ?> task) throws Exception {
		task.getFutureResult().get(30, TimeUnit.SECONDS);
		return task.getStatus();
	}

	/**
	 * Asserts that the work directory holds no archive copy - the copy step and the restore step together must
	 * consume or delete every one they created.
	 */
	private void assertNoArchiveLeftInWorkDirectory() throws IOException {
		try (Stream<Path> files = Files.list(this.paths.work())) {
			final List<String> archives = files
				.map(it -> it.getFileName().toString())
				.filter(it -> it.endsWith(".zip"))
				.toList();
			assertTrue(archives.isEmpty(), "Unexpected archives left in the work directory: " + archives);
		}
	}

	@Nested
	@DisplayName("Successful restore")
	class SuccessfulRestore {

		@Test
		@DisplayName("should restore the catalog as inactive and leave no local copy behind")
		void shouldRestoreTheCatalogAsInactiveAndLeaveNoLocalCopyBehind() throws Exception {
			final Task<?, Void> task = RestoreCatalogFromServerFileTest.this.evita.management()
				.restoreCatalog("restoredCatalog", RestoreCatalogFromServerFileTest.this.backup.fileId());

			final TaskStatus<?, ?> status = await(task);

			assertEquals(TaskSimplifiedState.FINISHED, status.simplifiedState());
			assertEquals(100, status.progress());
			assertEquals(
				Optional.of(CatalogState.INACTIVE),
				RestoreCatalogFromServerFileTest.this.evita.getCatalogState("restoredCatalog")
			);
			assertNoArchiveLeftInWorkDirectory();

			RestoreCatalogFromServerFileTest.this.evita.activateCatalog("restoredCatalog");
			assertEquals(
				10,
				(int) RestoreCatalogFromServerFileTest.this.evita.queryCatalog(
					"restoredCatalog",
					(EvitaSessionContract session) -> session.getEntityCollectionSize("product")
				)
			);
			// the export file itself is not consumed by the restore
			assertTrue(
				RestoreCatalogFromServerFileTest.this.evita.management()
					.getFileToFetch(RestoreCatalogFromServerFileTest.this.backup.fileId())
					.isPresent()
			);
		}

		@Test
		@DisplayName("should keep the restore task type so that clients filtering by it still find the task")
		void shouldKeepTheRestoreTaskTypeSoThatClientsFilteringByItStillFindTheTask() throws Exception {
			final Task<?, Void> task = RestoreCatalogFromServerFileTest.this.evita.management()
				.restoreCatalog("restoredCatalog", RestoreCatalogFromServerFileTest.this.backup.fileId());
			await(task);

			assertTrue(task.getStatus().taskType().contains("ExportFileFetchTask"));
			assertTrue(task.getStatus().taskType().contains("RestoreTask"));
			final PaginatedList<TaskStatus<?, ?>> found = RestoreCatalogFromServerFileTest.this.evita.management()
				.listTaskStatuses(1, 20, new String[]{"RestoreTask"});
			assertTrue(
				found.getData().stream().anyMatch(it -> it.taskId().equals(task.getStatus().taskId())),
				"The restore task must be listed under the `RestoreTask` type."
			);
		}

		@Test
		@DisplayName("should restore one server file concurrently into several catalogs")
		void shouldRestoreOneServerFileConcurrentlyIntoSeveralCatalogs() throws Exception {
			final List<Task<?, Void>> tasks = new ArrayList<>(4);
			for (int i = 0; i < 4; i++) {
				tasks.add(
					RestoreCatalogFromServerFileTest.this.evita.management()
						.restoreCatalog("restoredCatalog" + i, RestoreCatalogFromServerFileTest.this.backup.fileId())
				);
			}

			for (Task<?, Void> task : tasks) {
				assertEquals(TaskSimplifiedState.FINISHED, await(task).simplifiedState());
			}
			for (int i = 0; i < 4; i++) {
				assertEquals(
					Optional.of(CatalogState.INACTIVE),
					RestoreCatalogFromServerFileTest.this.evita.getCatalogState("restoredCatalog" + i)
				);
			}
			assertNoArchiveLeftInWorkDirectory();
		}
	}

	@Nested
	@DisplayName("Synchronous refusal")
	class SynchronousRefusal {

		@Test
		@DisplayName("should refuse a name of an existing catalog before any task is created")
		void shouldRefuseANameOfAnExistingCatalog() {
			final int tasksBefore = countTasks();

			assertThrows(
				EvitaInvalidUsageException.class,
				() -> RestoreCatalogFromServerFileTest.this.evita.management()
					.restoreCatalog(TEST_CATALOG, RestoreCatalogFromServerFileTest.this.backup.fileId())
			);
			assertEquals(tasksBefore, countTasks());
		}

		@Test
		@DisplayName("should refuse a malformed catalog name")
		void shouldRefuseAMalformedCatalogName() {
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> RestoreCatalogFromServerFileTest.this.evita.management()
					.restoreCatalog("bad name!", RestoreCatalogFromServerFileTest.this.backup.fileId())
			);
		}

		@Test
		@DisplayName("should refuse an unknown file")
		void shouldRefuseAnUnknownFile() throws IOException {
			assertThrows(
				FileForFetchNotFoundException.class,
				() -> RestoreCatalogFromServerFileTest.this.evita.management()
					.restoreCatalog("restoredCatalog", UUIDUtil.randomUUID())
			);
			assertFalse(
				RestoreCatalogFromServerFileTest.this.evita.getCatalogNames().contains("restoredCatalog")
			);
			assertNoArchiveLeftInWorkDirectory();
		}

		/**
		 * Counts all tasks the scheduler currently knows.
		 *
		 * @return number of tasks
		 */
		private int countTasks() {
			return RestoreCatalogFromServerFileTest.this.evita.management()
				.listTaskStatuses(1, 1000, null)
				.getTotalRecordCount();
		}
	}

}
