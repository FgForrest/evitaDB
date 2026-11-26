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

package io.evitadb.externalApi.graphql.api.system.model;

import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

import java.time.OffsetDateTime;
import java.util.UUID;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;

/**
 * Arguments of the management fields of the system API - backups, restores, server tasks and files of the export
 * storage.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface ManagementHeaderDescriptor {

	PropertyDescriptor CATALOG_NAME = PropertyDescriptor.builder()
		.name("catalogName")
		.description("""
			Name of the catalog to operate on.
			""")
		.type(nonNull(String.class))
		.build();
	PropertyDescriptor RESTORED_CATALOG_NAME = PropertyDescriptor.builder()
		.name("catalogName")
		.description("""
			Name of the catalog to restore into. Must not denote an existing catalog.
			""")
		.type(nonNull(String.class))
		.build();
	PropertyDescriptor PAST_MOMENT = PropertyDescriptor.builder()
		.name("pastMoment")
		.description("""
			Moment in the past to use instead of the current state. Requires time travel to be enabled. Mutually
			exclusive with `catalogVersion`.
			""")
		.type(nullable(OffsetDateTime.class))
		.build();
	PropertyDescriptor CATALOG_VERSION = PropertyDescriptor.builder()
		.name("catalogVersion")
		.description("""
			Version of the catalog to use instead of the current one. Requires time travel to be enabled. Mutually
			exclusive with `pastMoment`.
			""")
		.type(nullable(Long.class))
		.build();
	PropertyDescriptor INCLUDING_WAL = PropertyDescriptor.builder()
		.name("includingWal")
		.description("""
			Whether to include the write-ahead log in the archive. False by default.
			""")
		.type(nullable(Boolean.class))
		.build();
	PropertyDescriptor TARGET_CATALOG_NAME = PropertyDescriptor.builder()
		.name("targetCatalogName")
		.description("""
			Name the restored catalog is served under. Null (default) replaces the source catalog itself; another name
			creates or replaces the catalog of that name.
			""")
		.type(nullable(String.class))
		.build();
	PropertyDescriptor FILE_ID = PropertyDescriptor.builder()
		.name("fileId")
		.description("""
			Id of the file in the export storage.
			""")
		.type(nonNull(UUID.class))
		.build();
	PropertyDescriptor TASK_ID = PropertyDescriptor.builder()
		.name("taskId")
		.description("""
			Id of the task.
			""")
		.type(nonNull(UUID.class))
		.build();
	PropertyDescriptor PROGRESS_ID = PropertyDescriptor.builder()
		.name("progressId")
		.description("""
			Id of the engine operation, as returned in the handle of a `...WithProgress` mutation.
			""")
		.type(nonNull(UUID.class))
		.build();
	PropertyDescriptor PAGE_NUMBER = PropertyDescriptor.builder()
		.name("pageNumber")
		.description("""
			Number of the page to return, indexed from 1. Defaults to 1.
			""")
		.type(nullable(Integer.class))
		.build();
	PropertyDescriptor PAGE_SIZE = PropertyDescriptor.builder()
		.name("pageSize")
		.description("""
			Number of records per page. Defaults to 20.
			""")
		.type(nullable(Integer.class))
		.build();
	PropertyDescriptor TASK_TYPES = PropertyDescriptor.builder()
		.name("taskTypes")
		.description("""
			Returns only tasks of the given types, e.g. `BackupTask` or `RestoreTask`. A task composed of several steps
			matches the type of any of its steps. All types by default.
			""")
		.type(nullable(String[].class))
		.build();
	PropertyDescriptor STATES = PropertyDescriptor.builder()
		.name("states")
		.description("""
			Returns only tasks in the given states. All states by default.
			""")
		.type(nullable(TaskSimplifiedState[].class))
		.build();
	PropertyDescriptor ORIGINS = PropertyDescriptor.builder()
		.name("origins")
		.description("""
			Returns only files of the given origins, e.g. `BackupTask` or `FullBackupTask`. All files by default.
			""")
		.type(nullable(String[].class))
		.build();
}
