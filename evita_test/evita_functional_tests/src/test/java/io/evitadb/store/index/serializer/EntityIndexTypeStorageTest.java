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

package io.evitadb.store.index.serializer;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.spi.store.catalog.persistence.storageParts.compressor.ReadWriteKeyCompressor;
import io.evitadb.store.index.IndexStoragePartConfigurer;
import io.evitadb.store.shared.kryo.KryoFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.io.ByteArrayOutputStream;
import java.util.Collections;

import static io.evitadb.test.TestTags.SERIALIZATION;
import static io.evitadb.test.TestTags.STORAGE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies the enum-name encoding used to store entity index types.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Stored entity index type names")
@Tag(STORAGE)
@Tag(SERIALIZATION)
class EntityIndexTypeStorageTest {
	private Kryo kryo;

	@BeforeEach
	void setUp() {
		final ReadWriteKeyCompressor keyCompressor = new ReadWriteKeyCompressor(Collections.emptyMap());
		this.kryo = KryoFactory.createKryo(new IndexStoragePartConfigurer(keyCompressor));
	}

	@ParameterizedTest
	@EnumSource(EntityIndexType.class)
	@DisplayName("every declared type survives a round trip")
	void shouldRoundTripEveryDeclaredType(@Nonnull EntityIndexType type) {
		final ByteArrayOutputStream os = new ByteArrayOutputStream(64);
		try (final Output output = new Output(os, 64)) {
			this.kryo.writeObject(output, type);
		}

		try (final Input input = new Input(os.toByteArray())) {
			assertEquals(type, this.kryo.readObject(input, EntityIndexType.class));
		}
	}

	@Test
	@DisplayName("an undeclared name is refused")
	void shouldRejectAnUnknownTypeName() {
		final byte[] bogusBytes = encodeTypeName("REFERENCED_SOMETHING_ELSE");

		try (final Input input = new Input(bogusBytes)) {
			assertThrows(
				IllegalArgumentException.class, () -> this.kryo.readObject(input, EntityIndexType.class)
			);
		}
	}

	/**
	 * Writes the enum class registration followed by the constant name, as the production serializer does.
	 *
	 * @param typeName the constant name to write, declared or not
	 * @return the encoded bytes
	 */
	@Nonnull
	private byte[] encodeTypeName(@Nonnull String typeName) {
		final ByteArrayOutputStream os = new ByteArrayOutputStream(64);
		try (final Output output = new Output(os, 64)) {
			this.kryo.writeClass(output, EntityIndexType.class);
			output.writeString(typeName);
		}
		return os.toByteArray();
	}

}
