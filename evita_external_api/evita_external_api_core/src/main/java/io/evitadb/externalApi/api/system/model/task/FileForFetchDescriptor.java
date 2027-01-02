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

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;

/**
 * Descriptor of {@link io.evitadb.api.file.FileForFetch} - a file stored in the export storage of the server (e.g.
 * a backup archive) that the client can download.
 *
 * Note: this descriptor has static structure.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface FileForFetchDescriptor {

	PropertyDescriptor FILE_ID = PropertyDescriptor.builder()
		.name("fileId")
		.description("""
			Id of the file. Use it to download the file, to delete it or to restore a catalog from it.
			""")
		.type(nonNull(UUID.class))
		.build();
	PropertyDescriptor NAME = PropertyDescriptor.builder()
		.name("name")
		.description("""
			Name of the file, e.g. `catalog_2026-11-26T10-15-00.zip`.
			""")
		.type(nonNull(String.class))
		.build();
	PropertyDescriptor DESCRIPTION = PropertyDescriptor.builder()
		.name("description")
		.description("""
			Optional description of the file. Null when the file has none.
			""")
		.type(nullable(String.class))
		.build();
	PropertyDescriptor CONTENT_TYPE = PropertyDescriptor.builder()
		.name("contentType")
		.description("""
			Media type of the file contents, e.g. `application/zip`.
			""")
		.type(nonNull(String.class))
		.build();
	PropertyDescriptor TOTAL_SIZE_IN_BYTES = PropertyDescriptor.builder()
		.name("totalSizeInBytes")
		.description("""
			Size of the file (bytes).
			""")
		.type(nonNull(Long.class))
		.build();
	PropertyDescriptor CREATED = PropertyDescriptor.builder()
		.name("created")
		.description("""
			Moment the file was created.
			""")
		.type(nonNull(OffsetDateTime.class))
		.build();
	PropertyDescriptor ORIGIN = PropertyDescriptor.builder()
		.name("origin")
		.description("""
			Identifiers of what produced the file - typically the type of the task that created it, such as
			`BackupTask` or `FullBackupTask`. Files can be filtered by them. Null when the file has no origin.
			""")
		.type(nullable(String[].class))
		.build();

	ObjectDescriptor THIS = ObjectDescriptor.builder()
		.name("FileForFetch")
		.description("""
			File stored in the export storage of the server, such as a backup archive. Files are kept only for
			a limited time and up to a limited total size of the export storage, so download what you need soon after
			it was created. The contents are downloaded separately from this metadata, as a binary stream.
			""")
		.staticProperties(List.of(FILE_ID, NAME, DESCRIPTION, CONTENT_TYPE, TOTAL_SIZE_IN_BYTES, CREATED, ORIGIN))
		.build();
}
