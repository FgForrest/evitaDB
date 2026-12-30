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
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.bitmap.TransactionalBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.test.TestTags.SERIALIZATION;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.utils.AssertionUtils.assertStateAfterCommit;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the flush-before-merge order of transactional index persistence.
 */
@Tag(STORAGE)
@Tag(SERIALIZATION)
@DisplayName("Transactional bitmap persistence")
class TransactionalIntegerBitmapSerializerTest {

	@Test
	@DisplayName("should serialize the optimized view and commit that same instance")
	void shouldSharePreparedBitmapWithCommit() {
		final TransactionalIntegerBitmapSerializer serializer = new TransactionalIntegerBitmapSerializer();
		final Kryo kryo = new Kryo();
		final AtomicReference<PersistentRoaringBitmap> flushed = new AtomicReference<>();
		assertStateAfterCommit(
			new TransactionalBitmap(1, 2, 3),
			original -> {
				original.add(4);
				final PersistentRoaringBitmap reader = original.getRoaringBitmap();
				try (final Output output = new Output(128)) {
					serializer.write(kryo, output, original);
					try (final Input input = new Input(output.toBytes())) {
						final TransactionalBitmap restored = serializer.read(kryo, input, TransactionalBitmap.class);
						assertTrue(restored.getRoaringBitmap().hasRunCompression());
						assertEquals(reader, restored.getRoaringBitmap());
					}
				}
				assertFalse(reader.hasRunCompression());
				flushed.set(original.getRoaringBitmap());
			},
			(original, committed) -> assertSame(flushed.get(), RoaringBitmapBackedBitmap.getRoaringBitmap(committed))
		);
	}

	@Test
	@DisplayName("should leave the live delegate alone outside a transaction")
	void shouldNeverOptimizeTheLiveDelegate() {
		final TransactionalBitmap bitmap = new TransactionalBitmap(1, 2, 3, 4);
		final PersistentRoaringBitmap delegate = bitmap.getRoaringBitmap();
		assertSame(delegate, bitmap.getRoaringBitmapForPersistence());
		assertFalse(delegate.hasRunCompression());
	}
}
