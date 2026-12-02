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

package io.evitadb.externalApi.api.catalog.dataApi.constraint;

import io.evitadb.api.query.descriptor.ConstraintDomain;

import javax.annotation.Nonnull;

/**
 * Specifies how to get data within the `queryTelemetry` requirement, whose children - the parts of the query
 * profile - live in the {@link ConstraintDomain#QUERY_TELEMETRY} domain. The parts read no entity data; the entity
 * type is carried only so that the locator fits the tree of locators the query is resolved with.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public record QueryTelemetryDataLocator(@Nonnull EntityTypePointer entityTypePointer) implements DataLocator {

	@Nonnull
	@Override
	public ConstraintDomain targetDomain() {
		return ConstraintDomain.QUERY_TELEMETRY;
	}
}
