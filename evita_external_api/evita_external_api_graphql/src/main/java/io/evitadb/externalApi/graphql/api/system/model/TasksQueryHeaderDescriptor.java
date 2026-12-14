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

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;

/**
 * Arguments of the `tasks` query.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface TasksQueryHeaderDescriptor extends PageHeaderDescriptor {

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
}
