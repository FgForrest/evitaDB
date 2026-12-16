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

package io.evitadb.store.wal.schema.attribute;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeFilterAccelerators;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedGlobalAttributeUniquenessType;
import io.evitadb.dataType.Scope;
import io.evitadb.store.wal.schema.MutationSerializationFunctions;

import java.io.Serializable;


/**
 * Reads the evitaDB 2026.3 payload, which ends after the filter-accelerator settings.
 * Searchability and normalization take their defaults when loading that payload.
 *
 * @deprecated Retained for reading storage written by evitaDB 2026.3.
 */
@Deprecated(since = "2027.1", forRemoval = true)
public class CreateGlobalAttributeSchemaMutationSerializer_2026_3
	extends Serializer<CreateGlobalAttributeSchemaMutation> implements MutationSerializationFunctions {

	@Override
	public void write(Kryo kryo, Output output, CreateGlobalAttributeSchemaMutation value) {
		throw new UnsupportedOperationException("The 2026.3 serializer is read-only.");
	}

	@Override
	public CreateGlobalAttributeSchemaMutation read(
		Kryo kryo, Input input, Class<? extends CreateGlobalAttributeSchemaMutation> type
	) {
		final String name = input.readString();
		final String description = input.readString();
		final String deprecationNotice = input.readString();

		//noinspection unchecked
		final Class<? extends Serializable> theType = kryo.readClass(input).getType();

		final ScopedAttributeUniquenessType[] uniqueInScopes =
			CreateAttributeSchemaMutationSerializer.readScopedUniquenessTypesMap(kryo, input);
		final ScopedGlobalAttributeUniquenessType[] uniqueGloballyInScopes =
			CreateGlobalAttributeSchemaMutationSerializer.readScopedGlobalUniquenessTypesMap(kryo, input);
		final Scope[] filterableInScopes = readScopeArray(kryo, input);
		final Scope[] sortableInScopes = readScopeArray(kryo, input);

		final boolean localized = input.readBoolean();
		final boolean nullable = input.readBoolean();
		final boolean representative = input.readBoolean();
		final Serializable defaultValue = kryo.readObjectOrNull(input, theType);
		final int indexedDecimalPlaces = input.readVarInt(true);
		final ConflictResolutionOverride conflictResolutionOverride =
			kryo.readObject(input, ConflictResolutionOverride.class);
		final ScopedAttributeFilterAccelerators[] acceleratorsInScopes =
			readScopedAcceleratorsArray(kryo, input);
		return new CreateGlobalAttributeSchemaMutation(
			name,
			description,
			deprecationNotice,
			uniqueInScopes, uniqueGloballyInScopes,
			filterableInScopes,
			acceleratorsInScopes,
			null,
			sortableInScopes,
			localized,
			nullable,
			representative,
			theType,
			defaultValue,
			indexedDecimalPlaces,
			conflictResolutionOverride,
			null
		);
	}
}
