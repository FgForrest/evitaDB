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
import io.evitadb.api.query.require.QueryTelemetryExplainMissingPrimaryKeys;

import javax.annotation.Nonnull;
import java.util.Arrays;

/**
 * Stores an `explainMissingPrimaryKeys` constraint, preserving the keys as written.
 */
public class QueryTelemetryExplainMissingPrimaryKeysSerializer
	extends Serializer<QueryTelemetryExplainMissingPrimaryKeys> {

	/**
	 * Writes the number of keys followed by the signed keys in argument order.
	 *
	 * @param kryo serializer registry
	 * @param output stream receiving the constraint
	 * @param object constraint to serialize
	 */
	@Override
	public void write(
		@Nonnull Kryo kryo, @Nonnull Output output, @Nonnull QueryTelemetryExplainMissingPrimaryKeys object
	) {
		final int[] primaryKeys = object.getPrimaryKeys();
		output.writeVarInt(primaryKeys.length, true);
		output.writeInts(primaryKeys, 0, primaryKeys.length);
	}

	/**
	 * Recreates the constraint from the keys in the stored order. It goes through the public constructor, so a
	 * stored payload is held to the same distinct-key limit as a constructed request.
	 *
	 * @param kryo serializer registry
	 * @param input stream positioned after the class marker
	 * @param type registered constraint type
	 * @return constraint with the stored keys
	 */
	@Nonnull
	@Override
	public QueryTelemetryExplainMissingPrimaryKeys read(
		@Nonnull Kryo kryo,
		@Nonnull Input input,
		@Nonnull Class<? extends QueryTelemetryExplainMissingPrimaryKeys> type
	) {
		final int count = input.readVarInt(true);
		final Integer[] primaryKeys = Arrays.stream(input.readInts(count)).boxed().toArray(Integer[]::new);
		return new QueryTelemetryExplainMissingPrimaryKeys(primaryKeys);
	}
}
