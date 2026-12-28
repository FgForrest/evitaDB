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
import io.evitadb.api.query.require.QueryTelemetryExpandedTerms;

import javax.annotation.Nonnull;

/**
 * Stores an `expandedTerms` constraint as a non-negative variable-length integer.
 */
public class QueryTelemetryExpandedTermsSerializer extends Serializer<QueryTelemetryExpandedTerms> {

	/**
	 * Writes the requested listing limit.
	 *
	 * @param kryo serializer registry
	 * @param output stream receiving the limit
	 * @param object listing option to serialize
	 */
	@Override
	public void write(@Nonnull Kryo kryo, @Nonnull Output output, @Nonnull QueryTelemetryExpandedTerms object) {
		output.writeVarInt(object.getLimit(), true);
	}

	/**
	 * Reads and validates the listing limit.
	 *
	 * @param kryo serializer registry
	 * @param input stream positioned at the limit
	 * @param type registered constraint type
	 * @return the option with the stored listing limit
	 */
	@Nonnull
	@Override
	public QueryTelemetryExpandedTerms read(
		@Nonnull Kryo kryo,
		@Nonnull Input input,
		@Nonnull Class<? extends QueryTelemetryExpandedTerms> type
	) {
		return new QueryTelemetryExpandedTerms(input.readVarInt(true));
	}
}
