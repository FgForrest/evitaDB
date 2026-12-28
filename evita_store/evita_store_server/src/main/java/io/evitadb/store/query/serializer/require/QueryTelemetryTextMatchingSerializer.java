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

package io.evitadb.store.query.serializer.require;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.query.require.QueryTelemetryTextMatching;
import io.evitadb.api.query.require.QueryTelemetryTextMatchingRequireConstraint;

import javax.annotation.Nonnull;

/**
 * Stores a `textMatching` constraint as a count followed by its typed children.
 */
public class QueryTelemetryTextMatchingSerializer extends Serializer<QueryTelemetryTextMatching> {

	/**
	 * Writes the child count and each child in request order.
	 *
	 * @param kryo serializer registry used for the children
	 * @param output stream receiving the constraint
	 * @param object requested text-matching telemetry part
	 */
	@Override
	public void write(@Nonnull Kryo kryo, @Nonnull Output output, @Nonnull QueryTelemetryTextMatching object) {
		final QueryTelemetryTextMatchingRequireConstraint[] requirements = object.getRequirements();
		output.writeVarInt(requirements.length, true);
		for (QueryTelemetryTextMatchingRequireConstraint requirement : requirements) {
			kryo.writeClassAndObject(output, requirement);
		}
	}

	/**
	 * Reads and validates the stored requirements.
	 *
	 * @param kryo serializer registry used for the children
	 * @param input stream positioned at the child count
	 * @param type registered constraint type
	 * @return the text-matching telemetry part with its stored requirements
	 */
	@Nonnull
	@Override
	public QueryTelemetryTextMatching read(
		@Nonnull Kryo kryo,
		@Nonnull Input input,
		@Nonnull Class<? extends QueryTelemetryTextMatching> type
	) {
		final QueryTelemetryTextMatchingRequireConstraint[] children =
			new QueryTelemetryTextMatchingRequireConstraint[input.readVarInt(true)];
		for (int i = 0; i < children.length; i++) {
			children[i] = (QueryTelemetryTextMatchingRequireConstraint) kryo.readClassAndObject(input);
		}
		return new QueryTelemetryTextMatching(children);
	}
}
