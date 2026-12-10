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
import io.evitadb.api.query.require.QueryTelemetryTextRanking;

import javax.annotation.Nonnull;

/**
 * Stores a `textRanking` constraint with an empty payload. The Kryo class marker identifies the request.
 */
public class QueryTelemetryTextRankingSerializer extends Serializer<QueryTelemetryTextRanking> {

	/**
	 * Writes the empty ranking request payload.
	 *
	 * @param kryo serializer registry
	 * @param output stream receiving the constraint
	 * @param object ranking option to serialize
	 */
	@Override
	public void write(@Nonnull Kryo kryo, @Nonnull Output output, @Nonnull QueryTelemetryTextRanking object) {
		// the class marker carries the request
	}

	/**
	 * Recreates the ranking request without consuming payload bytes.
	 *
	 * @param kryo serializer registry
	 * @param input stream positioned after the class marker
	 * @param type registered constraint type
	 * @return the ranking telemetry part
	 */
	@Nonnull
	@Override
	public QueryTelemetryTextRanking read(
		@Nonnull Kryo kryo,
		@Nonnull Input input,
		@Nonnull Class<? extends QueryTelemetryTextRanking> type
	) {
		return new QueryTelemetryTextRanking();
	}
}
