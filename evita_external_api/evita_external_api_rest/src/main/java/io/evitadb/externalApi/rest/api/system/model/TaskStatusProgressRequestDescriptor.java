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

import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

import java.util.List;
import java.util.UUID;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;

/**
 * Descriptor of the subscription payload of the task status stream.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface TaskStatusProgressRequestDescriptor {

	PropertyDescriptor TASK_ID = PropertyDescriptor.builder()
		.name("taskId")
		.description("""
			Id of the task to observe, e.g. from the response of a backup or restore endpoint.
			""")
		.type(nonNull(UUID.class))
		.build();

	ObjectDescriptor THIS = ObjectDescriptor.builder()
		.name("TaskStatusProgressRequest")
		.description("""
			Subscription payload of the status stream of a task.
			""")
		.staticProperties(List.of(TASK_ID))
		.build();
}
