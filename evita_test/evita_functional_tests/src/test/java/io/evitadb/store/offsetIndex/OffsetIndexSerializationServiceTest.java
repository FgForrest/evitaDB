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

package io.evitadb.store.offsetIndex;

import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.exception.ObsoleteStorageProtocolException;
import io.evitadb.store.checksum.Checksum;
import io.evitadb.store.kryo.ObservableInput;
import io.evitadb.store.kryo.ObservableOutput;
import io.evitadb.store.offsetIndex.model.RecordKey;
import io.evitadb.store.offsetIndex.model.StorageRecord;
import io.evitadb.store.shared.model.FileLocation;
import io.evitadb.stream.RandomAccessFileInputStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

import static io.evitadb.exception.ObsoleteStorageProtocolException.CATALOG_REBUILD_ADVICE;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.STORAGE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * This test verifies {@link OffsetIndexSerializationService} contract.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Tag(STORAGE)
@Tag(MANAGEMENT)
class OffsetIndexSerializationServiceTest {

	/**
	 * Refuses a fragment without a record count and tells the operator how to rebuild the catalog.
	 *
	 * @param directory the temporary directory for the fragment file
	 */
	@Test
	void shouldRefuseFragmentWithoutRecordCount(@TempDir @Nonnull Path directory) throws IOException {
		final Path file = directory.resolve("offset-index.dat");
		final FileLocation fragment = writeFragment(file, false);
		try (final ObservableInput<?> input = openFragment(file)) {
			final ObsoleteStorageProtocolException refusal = assertThrows(
				ObsoleteStorageProtocolException.class,
				() -> OffsetIndexSerializationService.deserialize(input, fragment, new CollectingOffsetIndexBuilder())
			);
			assertTrue(refusal.getPrivateMessage().contains(CATALOG_REBUILD_ADVICE), refusal.getPrivateMessage());
			assertTrue(refusal.getPublicMessage().contains(CATALOG_REBUILD_ADVICE), refusal.getPublicMessage());
		}
	}

	/**
	 * Reads the same entry when the fragment includes its record count.
	 *
	 * @param directory the temporary directory for the fragment file
	 */
	@Test
	void shouldReadFragmentWithRecordCount(@TempDir @Nonnull Path directory) throws IOException {
		final Path file = directory.resolve("offset-index.dat");
		final FileLocation fragment = writeFragment(file, true);
		final CollectingOffsetIndexBuilder builder = new CollectingOffsetIndexBuilder();
		try (final ObservableInput<?> input = openFragment(file)) {
			OffsetIndexSerializationService.deserialize(input, fragment, builder);
		}
		assertEquals(new FileLocation(0L, 32), builder.getFileLocationFor(new RecordKey((byte) 1, 1L)).orElseThrow());
	}

	/**
	 * Writes a single uncompressed root fragment with one offset-index entry.
	 *
	 * @param file the file to write
	 * @param withRecordCount whether to write the record count before the entry
	 * @return the file location of the fragment
	 */
	@Nonnull
	private static FileLocation writeFragment(@Nonnull Path file, boolean withRecordCount) throws IOException {
		try (final ObservableOutput<OutputStream> output = new ObservableOutput<>(
			Files.newOutputStream(file), 128, 0L, Checksum.NO_OP, null
		)) {
			return new StorageRecord<>(output, 1L, true, stream -> {
				stream.writeLong(-1L);
				stream.writeInt(withRecordCount ? -1 : 0);
				if (withRecordCount) {
					stream.writeInt(1);
				}
				stream.writeLong(1L);
				stream.writeByte(1);
				stream.writeLong(0L);
				stream.writeInt(32);
				return null;
			}).fileLocation();
		}
	}

	/**
	 * Opens a fragment file for random-access reads by the offset-index reader.
	 *
	 * @param file the file containing the fragment
	 * @return the input that owns the open file
	 */
	@Nonnull
	private static ObservableInput<?> openFragment(@Nonnull Path file) throws IOException {
		return new ObservableInput<>(
			new RandomAccessFileInputStream(new RandomAccessFile(file.toFile(), "r"), true), Checksum.NO_OP, null
		);
	}

	@Test
	void shouldComputeExpectedRecordCountProperly() {
		final StorageOptions testOptions = new StorageOptions(
			Path.of(""), null, 1, 0, 59, 1,
			false, false, false, 1.0, 0L, false
		);
		assertEquals(new OffsetIndexSerializationService.ExpectedCounts(0, 1), OffsetIndexSerializationService.computeExpectedRecordCount(
			0, testOptions.outputBufferSize()));
		assertEquals(new OffsetIndexSerializationService.ExpectedCounts(1, 1), OffsetIndexSerializationService.computeExpectedRecordCount(
			1, testOptions.outputBufferSize()));
		assertEquals(new OffsetIndexSerializationService.ExpectedCounts(2, 1), OffsetIndexSerializationService.computeExpectedRecordCount(
			2, testOptions.outputBufferSize()));
	}
}
