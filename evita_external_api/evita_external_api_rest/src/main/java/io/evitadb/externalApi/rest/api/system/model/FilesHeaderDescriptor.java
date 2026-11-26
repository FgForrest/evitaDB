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

import io.evitadb.externalApi.api.model.PropertyDescriptor;

import java.util.UUID;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;

/**
 * Path and query parameters of the file endpoints of the system API.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface FilesHeaderDescriptor {

	PropertyDescriptor FILE_ID = PropertyDescriptor.builder()
		.name("fileId")
		.description("""
			Id of the file.
			""")
		.type(nonNull(UUID.class))
		.build();
	PropertyDescriptor ORIGIN = PropertyDescriptor.builder()
		.name("origin")
		.description("""
			Returns only files of the given origin, e.g. `BackupTask` or `FullBackupTask`. Repeat the parameter to match
			several origins. All files by default.
			""")
		.type(nullable(String[].class))
		.build();
}
