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

package io.evitadb.api.query.require;

import io.evitadb.api.query.RequireConstraint;

/**
 * Marker interface for require constraints that can be placed inside a {@link QueryTelemetry} container, each of
 * them asking the query profile to carry one more part on top of the phase timings and the root metrics, which a
 * bare `queryTelemetry()` always delivers.
 *
 * Each part is a constraint of its own rather than a value of one enumerated level, so that a part can carry
 * parameters of its own and parts can be combined freely - `queryTelemetry` accepts any of them, in any order, each
 * at most once. A new part is one more implementation of this interface supported in the
 * {@link io.evitadb.api.query.descriptor.ConstraintDomain#QUERY_TELEMETRY} domain, wired in like any other
 * constraint: an entry in `ConstraintRegistry`, a factory in {@link io.evitadb.api.query.QueryConstraints}, a
 * grammar rule with its EvitaQL visitor method, and its own UID-stamped Kryo serializer registered
 * at the tail of `QuerySerializationKryoConfigurer`. The container, its serializer, the domain's data locator
 * and the REST constraint schema and resolver pick it up without being changed.
 *
 * Concrete implementations:
 * - {@link QueryTelemetryPlan} — adds the formula plan the query engine built
 * - {@link QueryTelemetryTextMatching} — adds the text-matching record
 * - {@link QueryTelemetryTextRanking} — adds the ranking record
 * - {@link QueryTelemetryExplainMissingPrimaryKeys} — adds the explained-entities record
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public interface QueryTelemetryRequireConstraint extends RequireConstraint {
}
