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

import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

import java.util.List;
import java.util.UUID;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor.nonNullRef;

/**
 * Descriptor of the answer to one chunk of an uploaded backup archive - see
 * {@link io.evitadb.externalApi.api.system.management.RestoreUploadService}.
 *
 * Note: this descriptor has static structure.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface RestoreUploadResultDescriptor {

	PropertyDescriptor FILE_ID = PropertyDescriptor.builder()
		.name("fileId")
		.description("""
			Id of the upload. Send it with every following chunk.
			""")
		.type(nonNull(UUID.class))
		.build();
	PropertyDescriptor READ = PropertyDescriptor.builder()
		.name("read")
		.description("""
			Number of bytes of the archive the server has received so far (bytes). It is also the offset the next
			chunk has to start at.
			""")
		.type(nonNull(Long.class))
		.build();
	PropertyDescriptor TASK = PropertyDescriptor.builder()
		.name("task")
		.description("""
			Status of the restore task. It waits for the rest of the archive until the last chunk arrives, then it
			restores the catalog. The restored catalog is inactive and has to be activated.
			""")
		.type(nonNullRef(TaskStatusDescriptor.THIS))
		.build();

	ObjectDescriptor THIS = ObjectDescriptor.builder()
		.name("RestoreUploadResult")
		.description("""
			State of an upload of a backup archive after one of its chunks was accepted.
			""")
		.staticProperties(List.of(FILE_ID, READ, TASK))
		.build();
}
