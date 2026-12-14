/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.store.entity.serializer;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.requestResponse.data.structure.Reference;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.spi.store.catalog.persistence.ReferenceDecodeCoverageContext;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart;

/**
 * This {@link Serializer} implementation reads/writes {@link ReferencesStoragePart} from/to binary format.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 * @deprecated Retain this reader while a supported catalog or retained version can contain records with this
 *             `serialVersionUID`, and remove it only after a migration rewrites those records.
 */
@Deprecated(since = "2025.7", forRemoval = true)
public class ReferencesStoragePartSerializer_2025_6 extends Serializer<ReferencesStoragePart> {

	@Override
	public void write(Kryo kryo, Output output, ReferencesStoragePart object) {
		throw new UnsupportedOperationException("This serializer is deprecated and should not be used.");
	}

	@Override
	public ReferencesStoragePart read(Kryo kryo, Input input, Class<? extends ReferencesStoragePart> type) {
		// this layout predates the internal primary key, so the key is derived from the reference's **position** in
		// the record - which any narrowing would renumber, and therefore must not be allowed to apply. The coverage
		// is unbound for the whole read, so every reference arrives materialized (no NULL to dereference below) and
		// the part this produces is complete, exactly as a caller that never asked for a narrowing expects. This
		// holds for the key axis as well as the name axis: a narrowed decode of this layout would have to be built
		// on something other than the position.
		return ReferenceDecodeCoverageContext.executeWithCoverage(
			null,
			() -> {
				final long totalBefore = input.total();
				final int entityPrimaryKey = input.readInt();

				final int referenceCount = input.readVarInt(true);
				final Reference[] references = new Reference[referenceCount];
				for (int i = 0; i < referenceCount; i++) {
					// assign missing primary keys
					final Reference reference = kryo.readObject(input, Reference.class);
					// we can't assign default internal primary keys to reflected references,
					// because they need to track internal primary keys or the origin reference
					references[i] = reference.getReferenceSchemaOrThrow() instanceof ReflectedReferenceSchemaContract ?
						reference :
						new Reference(i + 1, reference);
				}

				return new ReferencesStoragePart(
					entityPrimaryKey, referenceCount, references,
					Math.toIntExact(input.total() - totalBefore)
				);
			}
		);
	}

}
