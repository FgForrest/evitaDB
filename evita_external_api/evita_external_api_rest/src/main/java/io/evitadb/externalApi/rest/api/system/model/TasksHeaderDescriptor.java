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

package io.evitadb.externalApi.rest.api.system.model;

import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

import java.util.UUID;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;

/**
 * Path and query parameters of the task endpoints of the system API.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface TasksHeaderDescriptor {

	PropertyDescriptor TASK_ID = PropertyDescriptor.builder()
		.name("taskId")
		.description("""
			Id of the task.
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
	PropertyDescriptor TASK_TYPE = PropertyDescriptor.builder()
		.name("taskType")
		.description("""
			Returns only tasks of the given type, e.g. `BackupTask` or `RestoreTask`. A task composed of several steps
			matches the type of any of its steps. Repeat the parameter to match several types. All types by default.
			""")
		.type(nullable(String[].class))
		.build();
	PropertyDescriptor STATE = PropertyDescriptor.builder()
		.name("state")
		.description("""
			Returns only tasks in the given state. Repeat the parameter to match several states. All states by default.
			""")
		.type(nullable(TaskSimplifiedState[].class))
		.build();
}
