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
 * Query parameters of the endpoint accepting one chunk of an uploaded backup archive
 * (`POST /catalogs-async/restore-upload`). They travel in the query because the body of the request is the binary
 * chunk itself.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface RestoreCatalogUploadEndpointHeaderDescriptor {

	PropertyDescriptor CATALOG_NAME = PropertyDescriptor.builder()
		.name("catalogName")
		.description("""
			Name of the catalog the archive is restored into. Must not denote an existing catalog. Send the same name
			with every chunk.
			""")
		.type(nonNull(String.class))
		.build();
	PropertyDescriptor TOTAL_SIZE_IN_BYTES = PropertyDescriptor.builder()
		.name("totalSizeInBytes")
		.description("""
			Size of the whole archive (bytes). Send the same size with every chunk. The restore starts once the
			received bytes reach this size; more bytes than this discard the upload.
			""")
		.type(nonNull(Long.class))
		.build();
	PropertyDescriptor FILE_ID = PropertyDescriptor.builder()
		.name("fileId")
		.description("""
			Id of the upload returned for the first chunk. Omit it for the first chunk, send it with every following
			one.
			""")
		.type(nullable(UUID.class))
		.build();
	PropertyDescriptor OFFSET = PropertyDescriptor.builder()
		.name("offset")
		.description("""
			Position in the archive the chunk starts at (bytes, from 0). With it, repeating a chunk whose response was
			lost is safe: a chunk already received is acknowledged without being written again, and a chunk that does
			not continue the received bytes is refused with the number of bytes received so far. Without it, the
			chunk is appended to whatever was received.
			""")
		.type(nullable(Long.class))
		.build();
}
