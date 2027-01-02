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

import java.time.OffsetDateTime;
import java.util.List;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;

/**
 * Descriptor of the request body of the catalog backup endpoint.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface BackupCatalogRequestDescriptor {

	PropertyDescriptor PAST_MOMENT = PropertyDescriptor.builder()
		.name("pastMoment")
		.description("""
			Moment in the past to back up the catalog as of. Requires time travel to be enabled. Null (default) backs
			up the current state. Mutually exclusive with `catalogVersion`.
			""")
		.type(nullable(OffsetDateTime.class))
		.build();
	PropertyDescriptor CATALOG_VERSION = PropertyDescriptor.builder()
		.name("catalogVersion")
		.description("""
			Version of the catalog to back up. Requires time travel to be enabled. Null (default) backs up the current
			version. Mutually exclusive with `pastMoment`.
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

	ObjectDescriptor THIS = ObjectDescriptor.builder()
		.name("BackupCatalogRequest")
		.description("""
			Parameters of a catalog backup.
			""")
		.staticProperties(List.of(PAST_MOMENT, CATALOG_VERSION, INCLUDING_WAL))
		.build();
}
