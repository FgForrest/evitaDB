/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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

package io.evitadb.store.query.serializer.require;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.query.require.QueryTelemetry;
import io.evitadb.api.query.require.QueryTelemetryRequireConstraint;
import lombok.RequiredArgsConstructor;

/**
 * This {@link Serializer} implementation reads/writes {@link QueryTelemetry} from/to binary format.
 *
 * The payload is the number of the additional parts of the profile the constraint asks for, followed by the parts
 * themselves, each with its class marker - the parts are of different kinds, and a part added later is written
 * through its own registration without this serializer changing. A bare `queryTelemetry()` writes a zero count.
 *
 * The registration stamps the payload with the constraint's `serialVersionUID`. A payload change bumps the UID
 * and registers a backward-compatible reader for the previous payload.
 *
 * The traffic reader requires versioned recordings. Unversioned recordings, including those with a bare
 * `queryTelemetry()` from 2026.2, are unsupported.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@RequiredArgsConstructor
public class QueryTelemetrySerializer extends Serializer<QueryTelemetry> {

	@Override
	public void write(Kryo kryo, Output output, QueryTelemetry object) {
		final QueryTelemetryRequireConstraint[] requirements = object.getRequirements();
		output.writeVarInt(requirements.length, true);
		for (QueryTelemetryRequireConstraint requirement : requirements) {
			kryo.writeClassAndObject(output, requirement);
		}
	}

	@Override
	public QueryTelemetry read(Kryo kryo, Input input, Class<? extends QueryTelemetry> type) {
		final QueryTelemetryRequireConstraint[] children = new QueryTelemetryRequireConstraint[input.readVarInt(true)];
		for (int i = 0; i < children.length; i++) {
			children[i] = (QueryTelemetryRequireConstraint) kryo.readClassAndObject(input);
		}
		return new QueryTelemetry(children);
	}

}
