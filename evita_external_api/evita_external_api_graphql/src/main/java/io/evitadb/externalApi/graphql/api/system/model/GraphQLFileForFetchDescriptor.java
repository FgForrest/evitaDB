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

import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.system.model.task.FileForFetchDescriptor;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;

/**
 * Extension of {@link FileForFetchDescriptor} for GraphQL specific fields.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface GraphQLFileForFetchDescriptor extends FileForFetchDescriptor {

	PropertyDescriptor DOWNLOAD_URL = PropertyDescriptor.builder()
		.name("downloadUrl")
		.description("""
			URL the contents of the file are downloaded from by a plain HTTP `GET` (not through GraphQL), as a path
			absolute to the server next to this GraphQL endpoint.
			""")
		.type(nonNull(String.class))
		.build();
}
