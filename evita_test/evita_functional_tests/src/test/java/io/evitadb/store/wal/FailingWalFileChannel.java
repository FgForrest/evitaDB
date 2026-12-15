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

package io.evitadb.store.wal;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.WritableByteChannel;

/**
 * Channel of a write-ahead log file that can be told to fail the way a device does: a write that stores only a part
 * of the data and then reports an error, as a full disk does, a force that fails, or a file that cannot be cut.
 *
 * The log keeps its active file in a holder visible to this package, so {@link #install(AbstractMutationLog)} can put
 * the channel in without any support in production code.
 * The test thread sets the volatile failure switches that the commit pipeline reads.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class FailingWalFileChannel extends FileChannel {
	private final FileChannel delegate;
	/**
	 * Number of bytes that can still be written before a write fails, or `-1` when writes do not fail.
	 */
	private volatile long writableBytes = -1L;
	private volatile boolean nextForceFails;
	private volatile boolean truncateFails;
	private volatile boolean truncateFailsWithRuntimeException;

	private FailingWalFileChannel(@Nonnull FileChannel delegate) {
		this.delegate = delegate;
	}

	/**
	 * Replaces the channel of the active file of the log. A rotation replaces it with an ordinary one again.
	 *
	 * @param log the open log
	 * @return the channel the log writes through from now on, which does not fail until it is told to
	 */
	@Nonnull
	public static FailingWalFileChannel install(@Nonnull AbstractMutationLog<?> log) {
		final CurrentMutationLogFile file = log.currentWalFile.get();
		final FailingWalFileChannel channel = new FailingWalFileChannel(file.getWalFileChannel());
		log.currentWalFile.set(
			new CurrentMutationLogFile(
				file.getWalFileIndex(), file.getFirstVersionOfCurrentWalFile(), file.getLastWrittenVersion(),
				file.getLastWrittenVersion() == -1L ? file.getLastWrittenVersionInLog() : -1L,
				file.getWalFilePath(), channel, file.getOutput(),
				file.getCurrentWalFileSize(), file.getCumulativeChecksum()
			)
		);
		return channel;
	}

	/**
	 * Lets the given number of bytes through and fails every write after them.
	 *
	 * @param writableBytes number of bytes that still fit on the disk
	 */
	public void failWritesAfter(long writableBytes) {
		this.writableBytes = writableBytes;
	}

	/**
	 * Lets all writes through again.
	 */
	public void allowWrites() {
		this.writableBytes = -1L;
	}

	/**
	 * Fails one force while allowing the force that restores the previous file length.
	 */
	public void failNextForce() {
		this.nextForceFails = true;
	}

	/**
	 * @param fails whether cutting the file fails
	 */
	public void setTruncateFails(boolean fails) {
		this.truncateFails = fails;
	}

	/**
	 * Makes truncation fail with an unchecked exception.
	 */
	public void failTruncationAtRuntime() {
		this.truncateFailsWithRuntimeException = true;
	}

	@Override
	public int write(ByteBuffer src) throws IOException {
		if (this.writableBytes < 0L || src.remaining() <= this.writableBytes) {
			final int written = this.delegate.write(src);
			if (this.writableBytes >= 0L) {
				this.writableBytes -= written;
			}
			return written;
		}
		final ByteBuffer part = src.slice(src.position(), (int) this.writableBytes);
		while (part.hasRemaining()) {
			this.delegate.write(part);
		}
		this.writableBytes = 0L;
		throw new IOException("No space left on device");
	}

	@Override
	public void force(boolean metaData) throws IOException {
		if (this.nextForceFails) {
			this.nextForceFails = false;
			throw new IOException("Input/output error");
		}
		this.delegate.force(metaData);
	}

	@Override
	public FileChannel truncate(long size) throws IOException {
		if (this.truncateFailsWithRuntimeException) {
			throw new UnsupportedOperationException("Truncation unavailable");
		}
		if (this.truncateFails) {
			throw new IOException("Input/output error");
		}
		this.delegate.truncate(size);
		return this;
	}

	@Override
	public long size() throws IOException {
		return this.delegate.size();
	}

	@Override
	public long position() throws IOException {
		return this.delegate.position();
	}

	@Override
	public FileChannel position(long newPosition) throws IOException {
		this.delegate.position(newPosition);
		return this;
	}

	@Override
	public long transferFrom(ReadableByteChannel src, long position, long count) {
		throw new UnsupportedOperationException();
	}

	@Override
	public long transferTo(long position, long count, WritableByteChannel target) {
		throw new UnsupportedOperationException();
	}

	@Override
	public int read(ByteBuffer dst) {
		throw new UnsupportedOperationException();
	}

	@Override
	public long read(ByteBuffer[] dsts, int offset, int length) {
		throw new UnsupportedOperationException();
	}

	@Override
	public int read(ByteBuffer dst, long position) {
		throw new UnsupportedOperationException();
	}

	@Override
	public long write(ByteBuffer[] srcs, int offset, int length) {
		throw new UnsupportedOperationException();
	}

	@Override
	public int write(ByteBuffer src, long position) {
		throw new UnsupportedOperationException();
	}

	@Override
	public MappedByteBuffer map(MapMode mode, long position, long size) {
		throw new UnsupportedOperationException();
	}

	@Override
	public FileLock lock(long position, long size, boolean shared) {
		throw new UnsupportedOperationException();
	}

	@Override
	public FileLock tryLock(long position, long size, boolean shared) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void implCloseChannel() throws IOException {
		this.delegate.close();
	}
}
