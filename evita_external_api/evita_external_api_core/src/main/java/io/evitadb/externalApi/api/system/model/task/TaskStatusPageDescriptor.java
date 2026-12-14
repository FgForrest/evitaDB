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

import io.evitadb.externalApi.api.catalog.dataApi.model.PaginatedListDescriptor;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nonNullListRef;

/**
 * Descriptor of a page of task statuses. Has the same shape as every other paginated list of the APIs (see
 * {@link PaginatedListDescriptor}), so the client reads the pagination the same way as for entities.
 *
 * Note: this descriptor has static structure.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface TaskStatusPageDescriptor extends PaginatedListDescriptor {

	PropertyDescriptor DATA = PropertyDescriptor.builder()
		.name("data")
		.description("""
			Task statuses on the page, the most recently created first.
			""")
		.type(nonNullListRef(TaskStatusDescriptor.THIS))
		.build();

	ObjectDescriptor THIS = ObjectDescriptor.from(PaginatedListDescriptor.THIS_INTERFACE)
		.name("TaskStatusPage")
		.description("""
			Page of statuses of tasks known to the server.
			""")
		.staticProperty(DATA)
		.build();
}
