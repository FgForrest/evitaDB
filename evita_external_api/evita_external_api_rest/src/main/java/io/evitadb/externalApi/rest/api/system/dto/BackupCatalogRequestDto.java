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

package io.evitadb.externalApi.rest.api.system.dto;

import javax.annotation.Nullable;

/**
 * Request body of the catalog backup endpoint, see
 * {@link io.evitadb.externalApi.rest.api.system.model.BackupCatalogRequestDescriptor}. The moment is kept as text and
 * parsed by the handler, so that a malformed value is reported with the name of the property.
 *
 * @param pastMoment     moment in the past to back up the catalog as of (ISO-8601)
 * @param catalogVersion version of the catalog to back up
 * @param includingWal   whether to include the write-ahead log
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public record BackupCatalogRequestDto(
	@Nullable String pastMoment,
	@Nullable Long catalogVersion,
	@Nullable Boolean includingWal
) {
}
