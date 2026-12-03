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


package io.evitadb.externalApi.graphql.api.catalog.dataApi.model.extraResult;

import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ExtraResultsDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

/**
 * Defines arguments for the {@link ExtraResultsDescriptor#QUERY_TELEMETRY} field.
 *
 * The optional parts of the profile are child constraints of `queryTelemetry` in every API. GraphQL carries them in a
 * single argument whose type the constraint schema builder derives from the parts' constraint domain, so a new part
 * appears here without any change to the GraphQL builder or resolver - the same way `stopAt` is typed on the hierarchy
 * fields.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface QueryTelemetryHeaderDescriptor {

	PropertyDescriptor REQUIREMENTS = PropertyDescriptor.builder()
		.name("requirements")
		.description("""
			Additional parts of the profile to compute on top of the phase timings and root metrics, which are
			always returned. For example, `plan` additionally returns the formula plan the query engine built.
			Each part costs extra work, so only the parts requested here are computed.
			""")
		// type is expected to be the value of a `queryTelemetry` constraint
		.build();
}
