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

package io.evitadb.externalApi.api.system.model.task;

import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.api.task.TaskStatus.TaskTrait;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nullableRef;

/**
 * Descriptor of {@link io.evitadb.api.task.TaskStatus} - the state of a task running on the server in the
 * background, such as a backup or a restore. The stack trace of a failure is deliberately never exposed, only its
 * public message.
 *
 * Note: this descriptor has static structure.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface TaskStatusDescriptor {

	PropertyDescriptor TASK_TYPE = PropertyDescriptor.builder()
		.name("taskType")
		.description("""
			Type of the task, e.g. `BackupTask`, `FullBackupTask` or `RestoreTask`. A task composed of several steps
			lists the types of its steps separated by a comma. Tasks can be filtered by the type of any of their steps.
			""")
		.type(nonNull(String.class))
		.build();
	PropertyDescriptor TASK_NAME = PropertyDescriptor.builder()
		.name("taskName")
		.description("""
			Human-readable name of the task.
			""")
		.type(nonNull(String.class))
		.build();
	PropertyDescriptor TASK_ID = PropertyDescriptor.builder()
		.name("taskId")
		.description("""
			Id of the task. Use it to read the status of the task, to observe its changes or to cancel the task.
			A finished task is kept by the server only for a limited time (5 minutes).
			""")
		.type(nonNull(UUID.class))
		.build();
	PropertyDescriptor CATALOG_NAME = PropertyDescriptor.builder()
		.name("catalogName")
		.description("""
			Name of the catalog the task works with. Null for a task that does not relate to a single catalog.
			""")
		.type(nullable(String.class))
		.build();
	PropertyDescriptor CREATED = PropertyDescriptor.builder()
		.name("created")
		.description("""
			Moment the task was created.
			""")
		.type(nonNull(OffsetDateTime.class))
		.build();
	PropertyDescriptor ISSUED = PropertyDescriptor.builder()
		.name("issued")
		.description("""
			Moment the task was queued for execution. Null while the task waits for a precondition (e.g. for the rest
			of an uploaded file).
			""")
		.type(nullable(OffsetDateTime.class))
		.build();
	PropertyDescriptor STARTED = PropertyDescriptor.builder()
		.name("started")
		.description("""
			Moment the task started to run. Null while it waits in the queue.
			""")
		.type(nullable(OffsetDateTime.class))
		.build();
	PropertyDescriptor FINISHED = PropertyDescriptor.builder()
		.name("finished")
		.description("""
			Moment the task finished successfully. Null while it runs and when it failed.
			""")
		.type(nullable(OffsetDateTime.class))
		.build();
	PropertyDescriptor SIMPLIFIED_STATE = PropertyDescriptor.builder()
		.name("simplifiedState")
		.description("""
			State of the task. `FINISHED` and `FAILED` are terminal - a cancelled task ends as `FAILED`.
			""")
		.type(nonNull(TaskSimplifiedState.class))
		.build();
	PropertyDescriptor PROGRESS = PropertyDescriptor.builder()
		.name("progress")
		.description("""
			Progress of the task, from 0 to 100 (percent).
			""")
		.type(nonNull(Integer.class))
		.build();
	PropertyDescriptor SETTINGS = PropertyDescriptor.builder()
		.name("settings")
		.description("""
			Human-readable description of the settings the task runs with. Null when the task has none.
			""")
		.type(nullable(String.class))
		.build();
	PropertyDescriptor RESULT_FILE = PropertyDescriptor.builder()
		.name("resultFile")
		.description("""
			File the task produced, e.g. the archive of a finished backup. Null while the task runs, when it failed
			and for a task whose result is not a file.
			""")
		.type(nullableRef(FileForFetchDescriptor.THIS))
		.build();
	PropertyDescriptor RESULT_TEXT = PropertyDescriptor.builder()
		.name("resultText")
		.description("""
			Textual representation of a result that is not a file. Null while the task runs, when it failed, when the
			task produced no result and when the result is a file (see `resultFile`).
			""")
		.type(nullable(String.class))
		.build();
	PropertyDescriptor PUBLIC_EXCEPTION_MESSAGE = PropertyDescriptor.builder()
		.name("publicExceptionMessage")
		.description("""
			Message describing why the task failed, e.g. that a backup exceeded the size limit of the export storage.
			Null unless the task failed.
			""")
		.type(nullable(String.class))
		.build();
	PropertyDescriptor TRAITS = PropertyDescriptor.builder()
		.name("traits")
		.description("""
			Traits of the task, e.g. whether it can be cancelled.
			""")
		.type(nonNull(TaskTrait[].class))
		.build();

	ObjectDescriptor THIS = ObjectDescriptor.builder()
		.name("TaskStatus")
		.description("""
			Status of a task running on the server in the background, such as a backup or a restore of a catalog.
			""")
		.staticProperties(List.of(
			TASK_TYPE, TASK_NAME, TASK_ID, CATALOG_NAME, CREATED, ISSUED, STARTED, FINISHED, SIMPLIFIED_STATE,
			PROGRESS, SETTINGS, RESULT_FILE, RESULT_TEXT, PUBLIC_EXCEPTION_MESSAGE, TRAITS
		))
		.build();
}
