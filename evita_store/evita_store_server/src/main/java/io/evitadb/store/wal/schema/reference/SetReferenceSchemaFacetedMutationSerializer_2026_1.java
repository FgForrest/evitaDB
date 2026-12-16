/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.store.wal.schema.reference;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaFacetedMutation;
import io.evitadb.store.wal.schema.MutationSerializationFunctions;

/**
 * Backward-compatible serializer for {@link SetReferenceSchemaFacetedMutation}
 * written by 2026.1, before the `facetedPartiallyInScopes` field was added.
 *
 * @deprecated evitaDB 2025.7 to 2026.1 wrote this format, and the engine WAL keeps such records from 2025.7 on.
 *             Remove this reader when 2026.1 support ends and the engine WAL no longer has to read records
 *             written before 2026.2.
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@Deprecated(since = "2026.1", forRemoval = true)
public class SetReferenceSchemaFacetedMutationSerializer_2026_1 extends Serializer<SetReferenceSchemaFacetedMutation> implements MutationSerializationFunctions {

	@Override
	public void write(Kryo kryo, Output output, SetReferenceSchemaFacetedMutation mutation) {
		output.writeString(mutation.getName());

		if (mutation.getFacetedInScopes() == null) {
			output.writeBoolean(false);
		} else {
			output.writeBoolean(true);
			writeScopeArray(kryo, output, mutation.getFacetedInScopes());
		}
	}

	@Override
	public SetReferenceSchemaFacetedMutation read(Kryo kryo, Input input, Class<? extends SetReferenceSchemaFacetedMutation> type) {
		return new SetReferenceSchemaFacetedMutation(
			input.readString(),
			input.readBoolean() ? readScopeArray(kryo, input) : null
		);
	}

}
