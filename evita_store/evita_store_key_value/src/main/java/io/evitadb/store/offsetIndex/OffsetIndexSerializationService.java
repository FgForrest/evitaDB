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

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.KryoException;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.exception.ObsoleteStorageProtocolException;
import io.evitadb.store.checksum.Checksum;
import io.evitadb.store.checksum.ChecksumFactory;
import io.evitadb.store.compression.CompressionFactory;
import io.evitadb.store.kryo.ObservableInput;
import io.evitadb.store.kryo.ObservableOutput;
import io.evitadb.store.kryo.ObservableOutputBufferPool;
import io.evitadb.store.offsetIndex.OffsetIndex.FileOffsetIndexStatistics;
import io.evitadb.store.offsetIndex.exception.CorruptedRecordException;
import io.evitadb.store.offsetIndex.exception.IncompleteSerializationException;
import io.evitadb.store.offsetIndex.model.RecordKey;
import io.evitadb.store.offsetIndex.model.StorageRecord;
import io.evitadb.store.offsetIndex.model.VersionedValue;
import io.evitadb.store.shared.model.FileLocation;
import io.evitadb.stream.RandomAccessFileInputStream;
import io.evitadb.utils.Assert;
import io.evitadb.utils.BitUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

import static io.evitadb.exception.ObsoleteStorageProtocolException.CATALOG_REBUILD_ADVICE;
import static java.util.Optional.ofNullable;

/**
 * This service allows to (de)serialize {@link OffsetIndex} using {@link Kryo} from data file. Data file contains chain
 * of OffsetIndex fragments limited to {@link StorageOptions#outputBufferSize()} size. Each fragment except root one
 * points to previous fragment a OffsetIndex deserialization means all fragments needs to be read and deserialized.
 * OffsetIndex fragments contain:
 *
 * - insertedKeys + insertedLocations
 * - deletedLocations
 *
 * During deserialization deletedLocations take precedence over inserted locations and matching keys are skipped.
 *
 * Serialization allows serialization of entire {@link OffsetIndex} divided into requested parts due to size limitation
 * or allows serialization only of changes made to the {@link OffsetIndex} since it has been created (or deserialized).
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@ThreadSafe
public class OffsetIndexSerializationService {
	/**
	 * Size in bytes of the previous fragment pointer (a long position and an int length).
	 */
	private static final int FRAGMENT_POINTER_SIZE = Long.BYTES + Integer.BYTES;
	/**
	 * Size in bytes of a mem table fragment header: the previous fragment pointer (a long position and an int length)
	 * followed by the record count (int).
	 */
	public static final int MEM_TABLE_FRAGMENT_HEADER_SIZE = FRAGMENT_POINTER_SIZE + Integer.BYTES;
	/**
	 * Length of single mem table record is 21B: primaryKey (long), class (byte), startingPosition (long), length (int)
	 */
	public static final int MEM_TABLE_RECORD_SIZE = 8 + 8 + 1 + 4;
	/**
	 * Size of the transfer buffer the compaction copy streams frames through. 16 KiB amortizes stream calls while
	 * keeping transfer memory independent of any writer's frame size.
	 */
	private static final int COPY_CHUNK_SIZE = 16_384;

	/**
	 * Estimates the size of the offset index file record based on the number of records.
	 *
	 * @param recordCount      The number of records.
	 * @param outputBufferSize The output buffer size.
	 * @return The estimated size of the offset index file record.
	 */
	public static long countFileOffsetTableSize(
		int recordCount, int outputBufferSize
	) {
		final long estimatedSize = (long) recordCount * (MEM_TABLE_RECORD_SIZE);
		final int fragments = computeExpectedRecordCount(recordCount, outputBufferSize).fragments();
		return estimatedSize + ((long) StorageRecord.getOverheadSize() + MEM_TABLE_FRAGMENT_HEADER_SIZE) * (long) fragments;
	}

	/**
	 * Verifies the integrity of the offset index file by calculating CRC32 checksum on each record content (if enabled)
	 * and performing control byte checks.
	 *
	 * @param inputStream The input stream containing the offset index file.
	 * @param fileLength  The length of the offset index file.
	 * @param statistics  The statistics about the offset index file to be updated during verification.
	 * @param checksum    The checksum algorithm to use for verification.
	 * @return The statistics about the offset index file after verification.
	 */
	@SuppressWarnings("StringConcatenationMissingWhitespace")
	@Nonnull
	public static FileOffsetIndexStatistics verify(
		@Nonnull ObservableInput<?> inputStream,
		long fileLength,
		@Nonnull FileOffsetIndexStatistics statistics,
		@Nonnull Checksum checksum
	) {
		inputStream.resetToPosition(0);
		byte[] buffer = new byte[inputStream.getBuffer().length];
		int recCount = 0;
		long startPosition = 0;
		long prevGenerationId = 0;
		boolean firstGeneration = true;
		boolean generationCleared = true;
		int accumulatedRecordLength = 0;
		do {
			recCount++;
			final int finalRecCount = recCount;

			try {
				inputStream.resetToPosition(startPosition);
				inputStream.markStart();
				// computed record length without CRC32 checksum
				int recordLength = inputStream.readInt();
				final byte control = inputStream.readByte();
				final long catalogVersion = inputStream.readLong();
				inputStream.markPayloadStart(recordLength, control);
				final long finalStartPosition = startPosition;

				// verify that generation id is monotonically increasing
				if (!firstGeneration && !(catalogVersion >= prevGenerationId)) {
					throw new CorruptedRecordException(
						"Generation id record monotonic row is violated in record no. " + finalRecCount + " file position: [" + finalStartPosition + ", length " + recordLength + "B], previous transaction id is " + prevGenerationId + ", current is " + catalogVersion,
						prevGenerationId, catalogVersion
					);
				}
				// verify that generation id stays the same within generation block
				if (!generationCleared && catalogVersion != prevGenerationId) {
					throw new CorruptedRecordException(
						"Generation id was not cleared with a control bit record id in record no. " + finalRecCount + " file position: [" + finalStartPosition + ", length " + recordLength + "B], previous generation id is " + prevGenerationId + ", current is " + catalogVersion,
						prevGenerationId, catalogVersion
					);
				}

				checksum.reset();
				// first 4 bytes of length are not part of the CRC check
				int processedRecordLength = StorageRecord.CRC_NOT_COVERED_HEAD;
				inputStream.resetToPosition(startPosition + processedRecordLength);
				// we have to avoid reading last 8 bytes of CRC check value
				while (processedRecordLength < recordLength - ObservableOutput.TAIL_MANDATORY_SPACE) {
					final int read = inputStream.read(
						buffer, 0, Math.min(
							recordLength - processedRecordLength - ObservableOutput.TAIL_MANDATORY_SPACE, buffer.length)
					);
					ofNullable(checksum).ifPresent(it -> it.update(buffer, 0, read));
					processedRecordLength += read;
				}
				// verify CRC32-C checksum
				checksum.update(control);
				inputStream.resetToPosition(startPosition + recordLength - ObservableOutput.TAIL_MANDATORY_SPACE);
				final long storedChecksum = inputStream.readLong();
				processedRecordLength += ObservableOutput.TAIL_MANDATORY_SPACE;
				if (!checksum.equalsTo(storedChecksum)) {
					throw new CorruptedRecordException(
						"Invalid checksum for record no. " + finalRecCount + " file position: [" + finalStartPosition + ", length " + recordLength + "B]",
						checksum.getValue(), storedChecksum
					);
				}

				if (processedRecordLength != recordLength) {
					throw new CorruptedRecordException(
						"Record no. " + finalRecCount + " prematurely ended - file position: [" + finalStartPosition + ", length " + recordLength + "B]",
						processedRecordLength, recordLength
					);
				}

				startPosition += recordLength;
				prevGenerationId = catalogVersion;
				generationCleared = BitUtils.isBitSet(control, StorageRecord.GENERATION_CLOSING_BIT);
				if (generationCleared && catalogVersion > 0L) {
					firstGeneration = false;
				}
				accumulatedRecordLength += recordLength;
				if (!BitUtils.isBitSet(control, StorageRecord.CONTINUATION_BIT)) {
					statistics.registerRecord(accumulatedRecordLength);
					accumulatedRecordLength = 0;
				}
			} catch (KryoException ex) {
				throw new CorruptedRecordException(
					"Record no. " + finalRecCount + " cannot be read!", ex
				);
			}
		} while (fileLength > statistics.getTotalSize());

		return statistics;
	}

	/**
	 * Copies a snapshot of an offset index to an output stream. The output stream is not closed by this method.
	 * The caller remains responsible for closing both streams. The temporary serializer is always closed, ending
	 * its exclusively owned compressor and returning any borrowed frame buffers.
	 *
	 * The living data set to copy is resolved as-of `catalogVersion` through {@link OffsetIndex#getEntries(long)}
	 * (the per-version snapshot), so each copied entry already carries the location valid for that version — there
	 * is no per-key historical reconstruction.
	 *
	 * @param offsetIndex       the original offset index to copy from
	 * @param inputStream       the input stream over the source offset index file
	 * @param outputStream      the output stream the snapshot is written to
	 * @param catalogVersion    the version resolving which entries are copied, and the version stamped onto every
	 *                          copied record
	 * @param valuesToOverride  records to write verbatim instead of copying from the source, keyed by record key
	 * @param progressConsumer  optional callback notified with the running count of copied entries; may be
	 *                          {@code null}
	 * @param checksumFactory   factory for the checksum applied to the output stream
	 * @param compressionFactory factory for the optional compressor applied to the output stream
	 * @param outputBufferSize  buffer size for newly serialized records; copied frames retain their source length
	 * @return location of the last written offset-index fragment and the total number of bytes written
	 */
	@Nonnull
	public static FileLocationAndWrittenBytes copySnapshotTo(
		@Nonnull OffsetIndex offsetIndex,
		@Nonnull ObservableInput<RandomAccessFileInputStream> inputStream,
		@Nonnull OutputStream outputStream,
		long catalogVersion,
		@Nonnull Map<RecordKey, byte[]> valuesToOverride,
		@Nullable IntConsumer progressConsumer,
		@Nonnull ChecksumFactory checksumFactory,
		@Nonnull CompressionFactory compressionFactory,
		int outputBufferSize
	) {
		// The caller owns both streams; only this temporary serializer and its compressor are disposed here.
		try (final ObservableOutput<OutputStream> output = new ObservableOutput<>(
			new FilterOutputStream(outputStream) {
				/**
				 * Delegates bulk writes without FilterOutputStream's per-byte fallback.
				 *
				 * @param bytes source bytes
				 * @param offset first source byte
				 * @param length number of bytes to append
				 * @throws IOException if the caller's destination rejects the append
				 */
				@Override
				public void write(@Nonnull byte[] bytes, int offset, int length) throws IOException {
					this.out.write(bytes, offset, length);
				}

				/** Leaves the caller-owned stream open when the temporary serializer is closed. */
				@Override
				public void close() {
				}
			},
			outputBufferSize,
			0,
			checksumFactory.createChecksum(),
			compressionFactory.createCompressor().orElse(null),
			ObservableOutputBufferPool.INSTANCE
		)) {
			// the registry resolves the exact living data set as of catalogVersion, so each entry already carries the
			// location valid for that version - no per-key historical reconstruction is needed
			// the live set is iterated in ChampMap hash order, which bears no relation to the physical file layout;
			// copying in that order forces a random seek (and an input-buffer refill) for every record. Sorting the
			// entries by their source position turns the read side into a single forward scan, so the input read buffer
			// amortizes across many records and the OS can prefetch the source file sequentially - the dominant cost on
			// large collections.
			final Collection<Entry<RecordKey, FileLocation>> liveEntries = offsetIndex.getEntries(catalogVersion);
			final List<Entry<RecordKey, FileLocation>> entries = new ArrayList<>(liveEntries);
			entries.sort(Comparator.comparingLong(entry -> entry.getValue().startingPosition()));
			final Collection<VersionedValue> nonFlushedValues = new ArrayList<>(entries.size());
			final byte[] copyBuffer = new byte[COPY_CHUNK_SIZE];
			final Checksum copyChecksum = checksumFactory.createChecksum();
			// position in the source file where the input cursor currently sits (i.e. the byte right after the last
			// record copied so far); `-1` means the cursor position is unknown and a seek is mandatory. Because
			// `entries` is sorted by source position, the common case is that the next record begins exactly here -
			// then `seek` (which discards the whole read buffer and forces a fresh `outputBufferSize` refill for the
			// next few-hundred-byte header) can be skipped entirely and the input read buffer is reused across many
			// consecutive records. This turns the read side of a large compaction from one buffer-refill-per-record
			// into a single sequential scan.
			long nextContiguousSourcePosition = -1;
			int counter = 0;
			final Iterator<Entry<RecordKey, FileLocation>> it = entries.iterator();
			while (it.hasNext()) {
				final Entry<RecordKey, FileLocation> entry = it.next();
				final FileLocation fileLocation = entry.getValue();

				final byte[] overriddenValue = valuesToOverride.get(entry.getKey());
				final FileLocation copiedRecordLocation;
				if (overriddenValue == null) {
					// only pay for a seek when the record does not start exactly where the cursor
					// already is
					if (fileLocation.startingPosition() != nextContiguousSourcePosition) {
						inputStream.seekWithUnknownLength(fileLocation.startingPosition());
					}
					// the live FileLocation spans every continuation fragment, so its end is where the cursor lands
					// once the raw copy has consumed the whole record - record it for the next iteration's
					// contiguity check
					nextContiguousSourcePosition = fileLocation.endPosition();
					copiedRecordLocation = StorageRecord.copyRawRecord(
						inputStream, output, catalogVersion, copyBuffer, copyChecksum
					);
				} else {
					// write overridden value - this branch does not touch the source input stream, so the cursor
					// stays put and we can no longer assume the following record is contiguous with it; force a
					// seek next time
					nextContiguousSourcePosition = -1;
					copiedRecordLocation = new StorageRecord<>(
						output, catalogVersion, !it.hasNext(),
						theOutput -> {
							theOutput.write(overriddenValue);
							return overriddenValue;
						}
					).fileLocation();
				}

				counter++;
				if (progressConsumer != null) {
					progressConsumer.accept(counter);
				}

				// finally, register non-flushed value
				final RecordKey key = entry.getKey();
				nonFlushedValues.add(
					new VersionedValue(
						key.primaryKey(), key.recordType(), copiedRecordLocation
					)
				);
			}

			// now serialize the information about the values to the final record of the file and return its location
			return serialize(
				output,
				catalogVersion,
				nonFlushedValues,
				FileLocation.EMPTY,
				outputBufferSize
			);
		}
	}

	/**
	 * Serializes entire {@link OffsetIndex} to the file. Only active keys are stored to the data file.
	 */
	@Nonnull
	public static FileLocationAndWrittenBytes serialize(
		@Nonnull ObservableOutput<?> output,
		long catalogVersion,
		@Nonnull Collection<VersionedValue> nonFlushedEntries,
		@Nonnull FileLocation lastFileOffsetIndexLocation,
		int outputBufferSize
	) {
		final Iterator<VersionedValue> entries = nonFlushedEntries.iterator();

		// start with full buffer
		output.flush();
		// this holds file location pointer to the last stored OffsetIndex fragment and is used to allow single direction pointing
		final AtomicReference<FileLocation> lastStorageRecordLocation = new AtomicReference<>(
			lastFileOffsetIndexLocation);
		final ExpectedCounts fileOffsetIndexRecordCount = computeExpectedRecordCount(
			nonFlushedEntries.size(), outputBufferSize
		);

		if (fileOffsetIndexRecordCount.fragments() == 0 && lastFileOffsetIndexLocation == FileLocation.EMPTY) {
			// no previous offset index fragment and no new entries - serialize empty record at least
			lastStorageRecordLocation.set(
				new StorageRecord<>(
					output,
					catalogVersion,
					true,
					stream -> {
						// if no last record location is known - this is root mem table fragment
						stream.writeLong(-1L);
						stream.writeInt(-1);
						// write number of records in this fragment
						stream.writeInt(0);
						return null;
					}
				).fileLocation()
			);
		} else {
			for (int i = 0; i < fileOffsetIndexRecordCount.fragments; i++) {
				int fragmentNo = i;
				lastStorageRecordLocation.set(
					new StorageRecord<>(
						output,
						catalogVersion,
						i + 1 == fileOffsetIndexRecordCount.fragments(),
						stream -> {
							final FileLocation lsrl = lastStorageRecordLocation.get();
							if (lsrl == FileLocation.EMPTY) {
								// if no last record location is known - this is root mem table fragment
								stream.writeLong(-1);
								stream.writeInt(-1);
							} else {
								// if last record location is known - refer to it (chain the fragments)
								stream.writeLong(lsrl.startingPosition());
								stream.writeInt(lsrl.recordLength());
							}
							// write number of records in this fragment
							final int recordsToWrite = nonFlushedEntries.size() - fileOffsetIndexRecordCount.recordsInFragment() * fragmentNo;
							final int recordsInSegment = Math.min(
								fileOffsetIndexRecordCount.recordsInFragment(), recordsToWrite);
							stream.writeInt(recordsInSegment);
							// iterate over entries (iterator is global and continues where last fragment finished)
							// we need to stop at the point when we know we would not be able to store any more records
							int cnt = 0;
							while (entries.hasNext() && cnt++ < fileOffsetIndexRecordCount.recordsInFragment()) {
								final VersionedValue nonFlushedValue = entries.next();
								stream.writeLong(nonFlushedValue.primaryKey());
								stream.writeByte(nonFlushedValue.recordType());
								final FileLocation fileLocation = nonFlushedValue.fileLocation();
								stream.writeLong(fileLocation.startingPosition());
								stream.writeInt(fileLocation.recordLength());
							}
							return null;
						}
					).fileLocation()
				);
			}
		}

		Assert.isPremiseValid(
			!entries.hasNext(),
			() -> new IncompleteSerializationException(countEntries(entries))
		);

		// empty buffer
		output.flush();

		// return location of the last stored memory fragment file
		final FileLocation fileLocation = lastStorageRecordLocation.get();
		Assert.isPremiseValid(fileLocation != null, "No file location was stored!");
		return new FileLocationAndWrittenBytes(
			fileLocation,
			output.getWrittenBytesSinceReset()
		);
	}

	/**
	 * Deserializes {@link OffsetIndex} from the fragment identified by `location`.
	 */
	public static void deserialize(
		@Nonnull ObservableInput<?> input,
		@Nonnull FileLocation fileLocation,
		@Nonnull OffsetIndexBuilder offsetIndexBuilder
	) {
		// this set holds all record keys that were removed
		final Set<RecordKey> removedEntries = new HashSet<>(16_384);
		final Map<RecordKey, FileLocation> fragmentRecords = new HashMap<>(16_384);
		// this variable holds location of the previous mem table fragment
		final AtomicReference<FileLocation> fileOffsetIndexFragmentLocation = new AtomicReference<>(fileLocation);
		boolean head = true;
		Long generationId = null;
		do {
			final StorageRecord<Object> readRecord = StorageRecord.read(
				input,
				fileOffsetIndexFragmentLocation.get(),
				(stream, length, control) -> {
					final int effectiveLength = length - StorageRecord.OVERHEAD_SIZE;
					// a fragment without the record count is uncompressed and its payload is exactly the pointer plus
					// whole records; data this version reads never has that layout, so it is refused as unsupported
					if (!BitUtils.isBitSet(control, StorageRecord.COMPRESSION_BIT) &&
						(effectiveLength - FRAGMENT_POINTER_SIZE) % MEM_TABLE_RECORD_SIZE == 0) {
						throw new ObsoleteStorageProtocolException(
							"Offset index fragment uses an unsupported layout. " + CATALOG_REBUILD_ADVICE,
							CATALOG_REBUILD_ADVICE
						);
					}
					// read previous memory fragment locations
					final long previousFileOffsetIndexFragmentPosition = stream.readLong();
					final int previousFileOffsetIndexFragmentLength = stream.readInt();
					if (previousFileOffsetIndexFragmentPosition == -1) {
						// if previous fragment position is -1, it means this fragment is root one
						fileOffsetIndexFragmentLocation.set(FileLocation.EMPTY);
					} else {
						fileOffsetIndexFragmentLocation.set(
							new FileLocation(
								previousFileOffsetIndexFragmentPosition, previousFileOffsetIndexFragmentLength)
						);
					}

					final int recordsInFragment = stream.readInt();

					for (int i = 0; i < recordsInFragment; i++) {
						// read mem table records
						final long primaryKey = stream.readLong();
						final byte recordType = stream.readByte();
						final long startingPosition = stream.readLong();
						final int recordLength = stream.readInt();
						if (recordType < 0) {
							removedEntries.add(
								new RecordKey((byte) (recordType * -1), primaryKey)
							);
						} else {
							fragmentRecords.put(
								new RecordKey(recordType, primaryKey),
								new FileLocation(startingPosition, recordLength)
							);
						}
					}

					// finally, when entire fragment is read, we can propagate the data to builder
					for (Entry<RecordKey, FileLocation> entry : fragmentRecords.entrySet()) {
						final RecordKey recordKey = entry.getKey();
						final boolean wasRemoved = removedEntries.contains(recordKey);
						final boolean wasUpdated = offsetIndexBuilder.contains(recordKey);
						if (!wasRemoved && !wasUpdated) {
							offsetIndexBuilder.register(recordKey, entry.getValue());
						}
					}
					// and clear the map for next fragment
					fragmentRecords.clear();

					return null;
				}
			);

			if (head) {
				Assert.isTrue(
					readRecord.closesGeneration(),
					"Head OffsetIndex must have a generation finalization flag set, but it has not!"
				);
				head = false;
			} else {
				Assert.isTrue(
					readRecord.generationId() <= generationId,
					"Generation ids must compose a monotonic row - but they don't: `" + generationId + "` vs `" + readRecord.generationId() + "`!"
				);
			}
			generationId = readRecord.generationId();

			// repeat reading fragments until root fragment is found
		} while (fileOffsetIndexFragmentLocation.get() != FileLocation.EMPTY);
	}

	/**
	 * Computes number of records that are required to store OffsetIndex record pointers of specified count.
	 *
	 * @param recordCount      Number of records to store
	 * @param outputBufferSize Output buffer size
	 */
	@Nonnull
	static ExpectedCounts computeExpectedRecordCount(int recordCount, int outputBufferSize) {
		final int maxRecordCountPerStorageRecords = (outputBufferSize - StorageRecord.getOverheadSize() - MEM_TABLE_FRAGMENT_HEADER_SIZE) / MEM_TABLE_RECORD_SIZE;
		return new ExpectedCounts(
			maxRecordCountPerStorageRecords == 0 ?
				0 :
				(recordCount + maxRecordCountPerStorageRecords - 1) / maxRecordCountPerStorageRecords,
			maxRecordCountPerStorageRecords
		);
	}

	/**
	 * Count number of entries left in iterator.
	 */
	private static int countEntries(@Nonnull Iterator<VersionedValue> entries) {
		int cnt = 0;
		while (entries.hasNext()) {
			cnt++;
			entries.next();
		}
		return cnt;
	}

	/**
	 * Expected counts of records in the file.
	 *
	 * @param fragments         Number of fragments
	 * @param recordsInFragment Number of records in fragment
	 */
	record ExpectedCounts(
		int fragments,
		int recordsInFragment
	) {
	}

	/**
	 * File location and written bytes.
	 *
	 * @param fileLocation file location of the last memory fragment written
	 * @param writtenBytes number of total bytes written
	 */
	public record FileLocationAndWrittenBytes(
		@Nonnull FileLocation fileLocation,
		long writtenBytes
	) {
	}

}
