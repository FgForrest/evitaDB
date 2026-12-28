/*
 * (c) the authors Licensed under the Apache License, Version 2.0.
 */

package io.evitadb.roaringbitmap;

import io.evitadb.roaringbitmap.longlong.LongUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.Externalizable;
import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;
import java.io.Serial;
import java.io.Serializable;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import static io.evitadb.roaringbitmap.RoaringBitmapWriter.writer;
import static io.evitadb.roaringbitmap.Util.lowbitsAsInteger;

/**
 * A compressed, memory-frugal alternative to `java.util.BitSet` for sets of 32-bit integers. Values
 * are treated as **unsigned** and ordered per {@link Integer#compareUnsigned}
 * (`0, 1, ..., 2147483647, -2147483648, ..., -1`); up to 2^32 (4 294 967 296) distinct values fit.
 *
 * The value space is partitioned into 2^16 chunks of 65536 consecutive integers. Each non-empty
 * chunk is stored as a {@link Container} keyed by the value's high 16 bits, and the containers are
 * held in ascending key order inside {@link #highLowContainer}; the low 16 bits address a bit
 * within a container. Containers pick the densest of three encodings (array / bitmap / run), so
 * memory tracks the data shape rather than the value range.
 *
 * ```java
 * import io.evitadb.roaringbitmap.*;
 *
 * //...
 *
 * PersistentRoaringBitmap rr = PersistentRoaringBitmap.bitmapOf(1,2,3,1000);
 * PersistentRoaringBitmap rr2 = new PersistentRoaringBitmap();
 * for(int k = 4000; k<4255;++k) rr2.add(k);
 * PersistentRoaringBitmap rror = PersistentRoaringBitmap.or(rr, rr2);
 *
 * //...
 * DataOutputStream wheretoserialize = ...
 * rr.runOptimize(); // can help compression
 * rr.serialize(wheretoserialize);
 * ```
 *
 * **Copy-on-write / structure sharing (the reason this fork exists).** Unlike upstream
 * `RoaringBitmap`, the static binary operations
 * {@link #or(PersistentRoaringBitmap, PersistentRoaringBitmap) or},
 * {@link #xor(PersistentRoaringBitmap, PersistentRoaringBitmap) xor} and
 * {@link #andNot(PersistentRoaringBitmap, PersistentRoaringBitmap) andNot}, together with
 * {@link #clone()} and the in-place {@link #or(PersistentRoaringBitmap) or}/
 * {@link #xor(PersistentRoaringBitmap) xor}, do **not** deep-copy the containers they carry over
 * unchanged: the result *aliases* those `Container` instances with its inputs. Every borrowed slot
 * is flagged in the parallel {@link #shared} array, and the first in-place mutation of such a slot
 * clones it just-in-time (see `copyIfShared`) before writing, so no bitmap ever observes another's
 * data change underneath it. A borrowing operation leaves its operands logically unchanged but sets
 * {@link #lent}, conservatively protecting all their containers before their next mutation.
 * {@link #and(PersistentRoaringBitmap, PersistentRoaringBitmap) and} shares nothing — an
 * intersection only ever produces freshly computed containers. This trades one boolean flag per
 * chunk for avoiding a full container copy, sharply cutting allocation and GC pressure when
 * operands have little key overlap.
 *
 * `clone()` adds a second, array-level COW: the {@link #highLowContainer}'s `keys[]`/`values[]`
 * backing arrays are shared (not copied) between the source and the clone, each side's
 * `RoaringArray` marked `frozen` so that the first structural write (append/insert/remove/resize)
 * defrosts into a private copy (`RoaringArray.defrost()`, mirroring `copyIfShared` one level up).
 * In the transactional MVCC commit path — clone at commit, read-only for the rest of the version's
 * life — no structural write ever happens, so the clone never pays the O(containers) array copy.
 *
 * Thread-safety: non-owners only set {@link #lent}, an idempotent write that reallocates nothing;
 * concurrent operand use is allowed. Every operation that used a bitmap as an operand must
 * happen-before its next mutation, and results must be safely published between threads.
 * Array-level {@code frozen} marking in {@link #clone()} remains an idempotent single-field write.
 * Concurrent mutation is not supported.
 *
 * Credits: derived from the RoaringBitmap project
 * (https://github.com/RoaringBitmap/RoaringBitmap) by Daniel Lemire et al., Apache License 2.0.
 * Vendored into evitaDB and reshaped by FG Forrest, a.s.; the copy-on-write behavior was prototyped
 * upstream as `CopyOnWriteRoaringBitmapV2` and folded into this single class. Synced from upstream
 * v1.6.12 (fork commit `f27cd538`). See the module `LICENSE`, `AUTHORS` and `NOTICE` files.
 */
public class PersistentRoaringBitmap
	implements Cloneable,
	Serializable,
	Iterable<Integer>,
	Externalizable,
	ImmutableBitmapDataProvider,
	BitmapDataProvider,
	AppendableStorage<Container> {

	@Serial private static final long serialVersionUID = 6L;
	/**
	 * Sorted map from a value's high 16 bits (the chunk key) to the {@link Container} holding that
	 * chunk's low-16-bit members — the backbone of the bitmap. Kept in ascending key order so every
	 * binary operation runs as a linear merge. Containers here may be aliased with other bitmaps under
	 * copy-on-write; see {@link #shared}.
	 */
	@Nonnull RoaringArray highLowContainer;
	/**
	 * Copy-on-write flags parallel to {@link #highLowContainer}. Length is at least its live size;
	 * every entry beyond that size is false. A live slot is effectively shared when
	 * {@code lent || shared[i]}, and must be cloned before an in-place write.
	 * Only the owner or a private result builder writes this array.
	 */
	@Nonnull boolean[] shared;
	/**
	 * All containers may be shared. Non-owners only set this plain field to true, idempotently;
	 * the owner materializes it through {@link #unlend()} before mutation. Every operand operation
	 * must happen-before the next mutation, making its write visible without {@code volatile}.
	 */
	boolean lent;

	/**
	 * Generate a copy of the provided bitmap, but with
	 * all its values incremented by offset.
	 * The parameter offset can be
	 * negative. Values that would fall outside
	 * of the valid 32-bit range are discarded
	 * so that the result can have lower cardinality.
	 *
	 * This method can be relatively expensive when
	 * offset is not divisible by 65536. Use sparingly.
	 *
	 * @param x      source bitmap
	 * @param offset increment
	 * @return a new bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap addOffset(@Nonnull final PersistentRoaringBitmap x, long offset) {
		// we need "offset" to be a long because we want to support values
		// between -0xFFFFFFFF up to +-0xFFFFFFFF
		long container_offset_long =
			offset < 0 ? (offset - (1 << 16) + 1) / (1 << 16) : offset / (1 << 16);
		if ((container_offset_long < -(1 << 16)) || (container_offset_long >= (1 << 16))) {
			return new PersistentRoaringBitmap(); // it is necessarily going to be empty
		}
		// next cast is necessarily safe, the result is between -0xFFFF and 0xFFFF
		int container_offset = (int) container_offset_long;
		// next case is safe
		int in_container_offset = (int) (offset - container_offset_long * (1L << 16));
		if (in_container_offset == 0) {
			PersistentRoaringBitmap answer = new PersistentRoaringBitmap();
			for (int pos = 0; pos < x.highLowContainer.size(); pos++) {
				int key = (x.highLowContainer.getKeyAtIndex(pos));
				key += container_offset;
				if (key < 0 || key > 0xFFFF) {
					continue;
				}
				answer.highLowContainer.append(
					(char) key, x.highLowContainer.getContainerAtIndex(pos).clone());
			}
			answer.sealOwned();
			return answer;
		} else {
			PersistentRoaringBitmap answer = new PersistentRoaringBitmap();
			for (int pos = 0; pos < x.highLowContainer.size(); pos++) {
				int key = (x.highLowContainer.getKeyAtIndex(pos));
				key += container_offset;
				if (key + 1 < 0 || key > 0xFFFF) {
					continue;
				}
				Container c = x.highLowContainer.getContainerAtIndex(pos);
				Container[] offsetted = Util.addOffset(c, (char) in_container_offset);
				boolean keyok = key >= 0;
				boolean keypok = key + 1 <= 0xFFFF;
				if (!offsetted[0].isEmpty() && keyok) {
					int current_size = answer.highLowContainer.size();
					int lastkey = 0;
					if (current_size > 0) {
						lastkey = (answer.highLowContainer.getKeyAtIndex(current_size - 1));
					}
					if ((current_size > 0) && (lastkey == key)) {
						Container prev = answer.highLowContainer.getContainerAtIndex(current_size - 1);
						Container orresult = prev.ior(offsetted[0]);
						answer.highLowContainer.setContainerAtIndex(current_size - 1, orresult);
					} else {
						answer.highLowContainer.append((char) key, offsetted[0]);
					}
				}
				if (!offsetted[1].isEmpty() && keypok) {
					answer.highLowContainer.append((char) (key + 1), offsetted[1]);
				}
			}
			answer.sealOwned();
			answer.repairAfterLazy();
			return answer;
		}
	}

	/**
	 * Generate a new bitmap with all integers in [rangeStart,rangeEnd) added.
	 *
	 * @param rb         initial bitmap (will not be modified)
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap add(
		@Nonnull final PersistentRoaringBitmap rb, final long rangeStart, final long rangeEnd) {
		rangeSanityCheck(rangeStart, rangeEnd);
		if (rangeStart >= rangeEnd) {
			return rb.clone(); // empty range
		}

		final int hbStart = (Util.highbits(rangeStart));
		final int lbStart = (Util.lowbits(rangeStart));
		final int hbLast = (Util.highbits(rangeEnd - 1));
		final int lbLast = (Util.lowbits(rangeEnd - 1));

		PersistentRoaringBitmap answer = new PersistentRoaringBitmap();
		answer.highLowContainer.appendCopiesUntil(rb.highLowContainer, (char) hbStart);

		if (hbStart == hbLast) {
			final int i = rb.highLowContainer.getIndex((char) hbStart);
			final Container c =
				i >= 0
					? rb.highLowContainer.getContainerAtIndex(i).add(lbStart, lbLast + 1)
					: Container.rangeOfOnes(lbStart, lbLast + 1);
			answer.highLowContainer.append((char) hbStart, c);
			answer.highLowContainer.appendCopiesAfter(rb.highLowContainer, (char) hbLast);
			answer.sealOwned();
			return answer;
		}
		int ifirst = rb.highLowContainer.getIndex((char) hbStart);
		int ilast = rb.highLowContainer.getIndex((char) hbLast);

		{
			final Container c =
				ifirst >= 0
					? rb.highLowContainer
					.getContainerAtIndex(ifirst)
					.add(lbStart, Util.maxLowBitAsInteger() + 1)
					: Container.rangeOfOnes(lbStart, Util.maxLowBitAsInteger() + 1);
			answer.highLowContainer.append((char) hbStart, c);
		}
		for (int hb = hbStart + 1; hb < hbLast; ++hb) {
			Container c = Container.rangeOfOnes(0, Util.maxLowBitAsInteger() + 1);
			answer.highLowContainer.append((char) hb, c);
		}
		{
			final Container c =
				ilast >= 0
					? rb.highLowContainer.getContainerAtIndex(ilast).add(0, lbLast + 1)
					: Container.rangeOfOnes(0, lbLast + 1);
			answer.highLowContainer.append((char) hbLast, c);
		}
		answer.highLowContainer.appendCopiesAfter(rb.highLowContainer, (char) hbLast);
		answer.sealOwned();
		return answer;
	}

	/**
	 *
	 * Generate a new bitmap with all integers in [rangeStart,rangeEnd) added.
	 *
	 * @param rb         initial bitmap (will not be modified)
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new bitmap
	 * @deprecated use the version where longs specify the range
	 */
	@Nonnull
	@Deprecated
	public static PersistentRoaringBitmap add(
		@Nonnull final PersistentRoaringBitmap rb, final int rangeStart, final int rangeEnd) {
		if (rangeStart >= 0) {
			return add(rb, rangeStart, (long) rangeEnd);
		}
		// rangeStart being -ve and rangeEnd being positive is not expected)
		// so assume both -ve
		return add(rb, rangeStart & 0xFFFFFFFFL, rangeEnd & 0xFFFFFFFFL);
	}

	/**
	 * Bitwise AND (intersection) operation. The provided bitmaps are *not* modified. This operation
	 * is thread-safe as long as the provided bitmaps remain unchanged.
	 *
	 * The result owns all of its containers and shares nothing with the inputs: an intersection only
	 * ever yields freshly computed containers.
	 *
	 * If you have more than 2 bitmaps, consider using the FastAggregation class.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return a new intersection bitmap with fully owned containers
	 * @see FastAggregation#and(PersistentRoaringBitmap...)
	 */
	@Nonnull
	public static PersistentRoaringBitmap and(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		// intersection produces only freshly-computed containers, so no structural sharing
		final RoaringArray answer = new RoaringArray();
		final int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();
		int pos1 = 0, pos2 = 0;

		while (pos1 < length1 && pos2 < length2) {
			final char s1 = x1.highLowContainer.getKeyAtIndex(pos1);
			final char s2 = x2.highLowContainer.getKeyAtIndex(pos2);
			if (s1 == s2) {
				final Container c1 = x1.highLowContainer.getContainerAtIndex(pos1);
				final Container c2 = x2.highLowContainer.getContainerAtIndex(pos2);
				final Container c = c1.and(c2);
				if (!c.isEmpty()) {
					answer.append(s1, c);
				}
				++pos1;
				++pos2;
			} else if (s1 < s2) {
				pos1 = x1.highLowContainer.advanceUntil(s2, pos1);
			} else {
				pos2 = x2.highLowContainer.advanceUntil(s1, pos2);
			}
		}
		return new PersistentRoaringBitmap(answer, new boolean[answer.size()]);
	}

	/**
	 * Cardinality of Bitwise AND (intersection) operation. The provided bitmaps are *not* modified.
	 * This operation is thread-safe as long as the provided bitmaps remain unchanged.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return as if you did and(x2,x2).getCardinality()
	 * @see FastAggregation#and(PersistentRoaringBitmap...)
	 */
	public static int andCardinality(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		int answer = 0;
		final int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();
		int pos1 = 0, pos2 = 0;

		while (pos1 < length1 && pos2 < length2) {
			final char s1 = x1.highLowContainer.getKeyAtIndex(pos1);
			final char s2 = x2.highLowContainer.getKeyAtIndex(pos2);
			if (s1 == s2) {
				final Container c1 = x1.highLowContainer.getContainerAtIndex(pos1);
				final Container c2 = x2.highLowContainer.getContainerAtIndex(pos2);
				answer += c1.andCardinality(c2);
				++pos1;
				++pos2;
			} else if (s1 < s2) {
				pos1 = x1.highLowContainer.advanceUntil(s2, pos1);
			} else {
				pos2 = x2.highLowContainer.advanceUntil(s1, pos2);
			}
		}
		return answer;
	}

	/**
	 * Bitwise ANDNOT (difference) operation. The provided bitmaps are *not* modified. This operation
	 * is thread-safe as long as the provided bitmaps remain unchanged.
	 *
	 * Containers of `x1` that have no counterpart in `x2` are carried into the result by structural
	 * sharing (copy-on-write): the result aliases them and sets `x1.lent`. Chunks
	 * present in both inputs are recomputed and owned. See the class-level copy-on-write note.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return result of the operation, sharing carried-over containers with `x1`
	 */
	@Nonnull
	public static PersistentRoaringBitmap andNot(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		final RoaringArray answer = new RoaringArray();
		int pos1 = 0, pos2 = 0;
		final int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();
		// only chunks of x1 can reach the result, so it never holds more than length1 entries; a
		// shared[] longer than the container array is legal, so this is sized once and never grown
		final boolean[] resultShared = new boolean[length1];
		// operand: conservative, idempotent marking - see markAllShared for why it is not per-slot
		markAllShared(x1);

		while (pos1 < length1 && pos2 < length2) {
			final char s1 = x1.highLowContainer.getKeyAtIndex(pos1);
			final char s2 = x2.highLowContainer.getKeyAtIndex(pos2);
			if (s1 == s2) {
				final Container c1 = x1.highLowContainer.getContainerAtIndex(pos1);
				final Container c2 = x2.highLowContainer.getContainerAtIndex(pos2);
				final Container c = c1.andNot(c2);
				if (!c.isEmpty()) {
					// recombined from both operands, so privately owned - deliberately left unflagged
					answer.append(s1, c);
				}
				++pos1;
				++pos2;
			} else if (s1 < s2) {
				final int nextPos1 = x1.highLowContainer.advanceUntil(s2, pos1);
				appendLentRange(answer, resultShared, x1.highLowContainer, pos1, nextPos1);
				pos1 = nextPos1;
			} else {
				pos2 = x2.highLowContainer.advanceUntil(s1, pos2);
			}
		}
		if (pos2 == length2) {
			appendLentRange(answer, resultShared, x1.highLowContainer, pos1, length1);
		}

		return new PersistentRoaringBitmap(answer, resultShared);
	}

	/**
	 * Generate a bitmap with the specified values set to true. The provided integers values don't
	 * have to be in sorted order, but it may be preferable to sort them from a performance point of
	 * view.
	 *
	 * @param dat set values
	 * @return a new bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap bitmapOf(@Nonnull final int... dat) {
		final PersistentRoaringBitmap ans = new PersistentRoaringBitmap();
		ans.add(dat);
		return ans;
	}

	/**
	 * Efficiently builds a PersistentRoaringBitmap from unordered data
	 *
	 * @param data unsorted data
	 * @return a new bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap bitmapOfUnordered(@Nonnull final int... data) {
		RoaringBitmapWriter<PersistentRoaringBitmap> writer =
			writer().constantMemory().doPartialRadixSort().get();
		writer.addMany(data);
		writer.flush();
		return writer.getUnderlying();
	}

	/**
	 * @see #add(long, long)
	 */
	@Nonnull
	public static PersistentRoaringBitmap bitmapOfRange(long min, long max) {
		rangeSanityCheck(min, max);
		if (min >= max) {
			return new PersistentRoaringBitmap();
		}
		final int hbStart = Util.highbits(min);
		final int lbStart = Util.lowbits(min);
		final int hbLast = Util.highbits(max - 1);
		final int lbLast = Util.lowbits(max - 1);

		RoaringArray array = new RoaringArray(hbLast - hbStart + 1);
		PersistentRoaringBitmap bitmap = new PersistentRoaringBitmap(array);

		int firstEnd = hbStart < hbLast ? 1 << 16 : lbLast + 1;
		Container firstContainer = Container.rangeOfOnes(lbStart, firstEnd);
		bitmap.append((char) hbStart, firstContainer);
		if (hbStart < hbLast) {
			int i = hbStart + 1;
			while (i < hbLast) {
				Container runContainer = Container.rangeOfOnes(0, 1 << 16);
				bitmap.append((char) i, runContainer);
				i++;
			}
			Container lastContainer = Container.rangeOfOnes(0, lbLast + 1);
			bitmap.append((char) hbLast, lastContainer);
		}
		return bitmap;
	}

	/**
	 * Complements the bits in the given range, from rangeStart (inclusive) rangeEnd (exclusive). The
	 * given bitmap is unchanged.
	 *
	 * @param bm         bitmap being negated
	 * @param rangeStart inclusive beginning of range, in [0, 0xffffffff]
	 * @param rangeEnd   exclusive ending of range, in [0, 0xffffffff + 1]
	 * @return a new Bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap flip(
		@Nonnull final PersistentRoaringBitmap bm, final long rangeStart, final long rangeEnd) {
		rangeSanityCheck(rangeStart, rangeEnd);
		if (rangeStart >= rangeEnd) {
			return bm.clone();
		}
		PersistentRoaringBitmap answer = new PersistentRoaringBitmap();
		final int hbStart = (Util.highbits(rangeStart));
		final int lbStart = (Util.lowbits(rangeStart));
		final int hbLast = (Util.highbits(rangeEnd - 1));
		final int lbLast = (Util.lowbits(rangeEnd - 1));

		// copy the containers before the active area
		answer.highLowContainer.appendCopiesUntil(bm.highLowContainer, (char) hbStart);

		for (int hb = hbStart; hb <= hbLast; ++hb) {
			final int containerStart = (hb == hbStart) ? lbStart : 0;
			final int containerLast = (hb == hbLast) ? lbLast : Util.maxLowBitAsInteger();

			final int i = bm.highLowContainer.getIndex((char) hb);
			final int j = answer.highLowContainer.getIndex((char) hb);
			assert j < 0;

			if (i >= 0) {
				Container c =
					bm.highLowContainer.getContainerAtIndex(i).not(containerStart, containerLast + 1);
				if (!c.isEmpty()) {
					answer.highLowContainer.insertNewKeyValueAt(-j - 1, (char) hb, c);
				}

			} else { // *think* the range of ones must never be
				// empty.
				answer.highLowContainer.insertNewKeyValueAt(
					-j - 1, (char) hb, Container.rangeOfOnes(containerStart, containerLast + 1));
			}
		}
		// copy the containers after the active area.
		answer.highLowContainer.appendCopiesAfter(bm.highLowContainer, (char) hbLast);
		answer.sealOwned();
		return answer;
	}

	/**
	 * Complements the bits in the given range, from rangeStart (inclusive) rangeEnd (exclusive). The
	 * given bitmap is unchanged.
	 *
	 * @param rb         bitmap being negated
	 * @param rangeStart inclusive beginning of range, in [0, 0xffffffff]
	 * @param rangeEnd   exclusive ending of range, in [0, 0xffffffff + 1]
	 * @return a new Bitmap
	 * @deprecated use the version where longs specify the range
	 */
	@Nonnull
	@Deprecated
	public static PersistentRoaringBitmap flip(
		@Nonnull final PersistentRoaringBitmap rb, final int rangeStart, final int rangeEnd) {
		if (rangeStart >= 0) {
			return flip(rb, rangeStart, (long) rangeEnd);
		}
		// rangeStart being -ve and rangeEnd being positive is not expected)
		// so assume both -ve
		return flip(rb, rangeStart & 0xFFFFFFFFL, rangeEnd & 0xFFFFFFFFL);
	}

	/**
	 * Checks whether the two bitmaps intersect. This can be much faster than calling "and" and
	 * checking the cardinality of the result.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return true if they intersect
	 */
	public static boolean intersects(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		final int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();
		int pos1 = 0, pos2 = 0;

		while (pos1 < length1 && pos2 < length2) {
			final char s1 = x1.highLowContainer.getKeyAtIndex(pos1);
			final char s2 = x2.highLowContainer.getKeyAtIndex(pos2);
			if (s1 == s2) {
				final Container c1 = x1.highLowContainer.getContainerAtIndex(pos1);
				final Container c2 = x2.highLowContainer.getContainerAtIndex(pos2);
				if (c1.intersects(c2)) {
					return true;
				}
				++pos1;
				++pos2;
			} else if (s1 < s2) {
				pos1 = x1.highLowContainer.advanceUntil(s2, pos1);
			} else {
				pos2 = x2.highLowContainer.advanceUntil(s1, pos2);
			}
		}
		return false;
	}

	/**
	 * Compute overall OR between bitmaps.
	 *
	 * (Effectively calls {@link FastAggregation#or})
	 *
	 * @param bitmaps input bitmaps
	 * @return aggregated bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap or(@Nonnull final Iterator<? extends PersistentRoaringBitmap> bitmaps) {
		return FastAggregation.or(bitmaps);
	}

	/**
	 * Compute overall OR between bitmaps.
	 *
	 * (Effectively calls {@link FastAggregation#or})
	 *
	 * @param bitmaps input bitmaps
	 * @return aggregated bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap or(@Nonnull final PersistentRoaringBitmap... bitmaps) {
		return FastAggregation.or(bitmaps);
	}

	/**
	 * Bitwise OR (union) operation. The provided bitmaps are *not* modified. This operation is
	 * thread-safe as long as the provided bitmaps remain unchanged.
	 *
	 * Chunks present in only one input are carried into the result by structural sharing
	 * (copy-on-write): the result aliases those containers and sets the source's `lent` flag. Chunks
	 * present in both inputs are merged into freshly owned containers. See the class-level
	 * copy-on-write note.
	 *
	 * If you have more than 2 bitmaps, consider using the FastAggregation class.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return result of the operation, sharing non-overlapping containers with the inputs
	 * @see FastAggregation#or(PersistentRoaringBitmap...)
	 * @see FastAggregation#horizontal_or(PersistentRoaringBitmap...)
	 */
	@Nonnull
	public static PersistentRoaringBitmap or(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		final RoaringArray answer = new RoaringArray();
		int pos1 = 0, pos2 = 0;
		final int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();
		// the union holds one entry per distinct chunk key, so never more than length1 + length2; a
		// shared[] longer than the container array is legal, so this is sized once and never grown
		final boolean[] resultShared = new boolean[length1 + length2];
		// operands: conservative, idempotent marking - see markAllShared for why it is not per-slot
		markAllShared(x1);
		markAllShared(x2);

		main:
		if (pos1 < length1 && pos2 < length2) {
			char s1 = x1.highLowContainer.getKeyAtIndex(pos1);
			char s2 = x2.highLowContainer.getKeyAtIndex(pos2);

			while (true) {
				if (s1 == s2) {
					// recombined from both operands, so privately owned - deliberately left unflagged
					answer.append(
						s1,
						x1.highLowContainer
							.getContainerAtIndex(pos1)
							.or(x2.highLowContainer.getContainerAtIndex(pos2))
					);
					pos1++;
					pos2++;
					if ((pos1 == length1) || (pos2 == length2)) {
						break main;
					}
					s1 = x1.highLowContainer.getKeyAtIndex(pos1);
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				} else if (s1 < s2) {
					answer.append(s1, x1.highLowContainer.getContainerAtIndex(pos1));
					flagLentLast(answer, resultShared);
					pos1++;
					if (pos1 == length1) {
						break main;
					}
					s1 = x1.highLowContainer.getKeyAtIndex(pos1);
				} else {
					answer.append(s2, x2.highLowContainer.getContainerAtIndex(pos2));
					flagLentLast(answer, resultShared);
					pos2++;
					if (pos2 == length2) {
						break main;
					}
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				}
			}
		}
		if (pos1 == length1) {
			appendLentRange(answer, resultShared, x2.highLowContainer, pos2, length2);
		} else if (pos2 == length2) {
			appendLentRange(answer, resultShared, x1.highLowContainer, pos1, length1);
		}

		return new PersistentRoaringBitmap(answer, resultShared);
	}

	/**
	 * Cardinality of the bitwise OR (union) operation. The provided bitmaps are *not* modified. This
	 * operation is thread-safe as long as the provided bitmaps remain unchanged.
	 *
	 * If you have more than 2 bitmaps, consider using the FastAggregation class.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return cardinality of the union
	 * @see FastAggregation#or(PersistentRoaringBitmap...)
	 * @see FastAggregation#horizontal_or(PersistentRoaringBitmap...)
	 */
	public static int orCardinality(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		// we use the fact that the cardinality of the bitmaps is known so that
		// the union is just the total cardinality minus the intersection
		return x1.getCardinality() + x2.getCardinality() - andCardinality(x1, x2);
	}

	/**
	 * Cardinality of the bitwise XOR (symmetric difference) operation.
	 * The provided bitmaps are *not* modified. This operation is thread-safe
	 * as long as the provided bitmaps remain unchanged.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return cardinality of the symmetric difference
	 */
	public static int xorCardinality(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		return x1.getCardinality() + x2.getCardinality() - 2 * andCardinality(x1, x2);
	}

	/**
	 * Cardinality of the bitwise ANDNOT (left difference) operation.
	 * The provided bitmaps are *not* modified. This operation is thread-safe
	 * as long as the provided bitmaps remain unchanged.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return cardinality of the left difference
	 */
	public static int andNotCardinality(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		final int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();

		if (length2 > 4 * length1) {
			// if x1 is much smaller than x2, this can be much faster
			return x1.getCardinality() - andCardinality(x1, x2);
		}

		long cardinality = 0L;
		int pos1 = 0, pos2 = 0;

		while (pos1 < length1 && pos2 < length2) {
			char s1 = x1.highLowContainer.getKeyAtIndex(pos1);
			char s2 = x2.highLowContainer.getKeyAtIndex(pos2);
			if (s1 == s2) {
				final Container c1 = x1.highLowContainer.getContainerAtIndex(pos1);
				final Container c2 = x2.highLowContainer.getContainerAtIndex(pos2);
				cardinality += c1.getCardinality() - c1.andCardinality(c2);
				++pos1;
				++pos2;
			} else if (s1 < s2) {
				while (s1 < s2 && pos1 < length1) {
					cardinality += x1.highLowContainer.getContainerAtIndex(pos1).getCardinality();
					++pos1;
					// If executed in the last digit, the array will be out of bounds
					if (pos1 == length1) {
						break;
					}
					s1 = x1.highLowContainer.getKeyAtIndex(pos1);
				}
			} else {
				pos2 = x2.highLowContainer.advanceUntil(s1, pos2);
			}
		}
		if (pos2 == length2) {
			while (pos1 < length1) {
				cardinality += x1.highLowContainer.getContainerAtIndex(pos1).getCardinality();
				++pos1;
			}
		}
		return (int) cardinality;
	}

	/**
	 * Generate a new bitmap with all integers in [rangeStart,rangeEnd) removed.
	 *
	 * @param rb         initial bitmap (will not be modified)
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap remove(
		@Nonnull final PersistentRoaringBitmap rb, final long rangeStart, final long rangeEnd) {
		rangeSanityCheck(rangeStart, rangeEnd);
		if (rangeStart >= rangeEnd) {
			return rb.clone(); // empty range
		}

		final int hbStart = (Util.highbits(rangeStart));
		final int lbStart = (Util.lowbits(rangeStart));
		final int hbLast = (Util.highbits(rangeEnd - 1));
		final int lbLast = (Util.lowbits(rangeEnd - 1));
		PersistentRoaringBitmap answer = new PersistentRoaringBitmap();
		answer.highLowContainer.appendCopiesUntil(rb.highLowContainer, (char) hbStart);

		if (hbStart == hbLast) {
			final int i = rb.highLowContainer.getIndex((char) hbStart);
			if (i >= 0) {
				final Container c = rb.highLowContainer.getContainerAtIndex(i).remove(lbStart, lbLast + 1);
				if (!c.isEmpty()) {
					answer.highLowContainer.append((char) hbStart, c);
				}
			}
			answer.highLowContainer.appendCopiesAfter(rb.highLowContainer, (char) hbLast);
			answer.sealOwned();
			return answer;
		}
		int ifirst = rb.highLowContainer.getIndex((char) hbStart);
		int ilast = rb.highLowContainer.getIndex((char) hbLast);
		if ((ifirst >= 0) && (lbStart != 0)) {
			final Container c =
				rb.highLowContainer
					.getContainerAtIndex(ifirst)
					.remove(lbStart, Util.maxLowBitAsInteger() + 1);
			if (!c.isEmpty()) {
				answer.highLowContainer.append((char) hbStart, c);
			}
		}
		if ((ilast >= 0) && (lbLast != Util.maxLowBitAsInteger())) {
			final Container c = rb.highLowContainer.getContainerAtIndex(ilast).remove(0, lbLast + 1);
			if (!c.isEmpty()) {
				answer.highLowContainer.append((char) hbLast, c);
			}
		}
		answer.highLowContainer.appendCopiesAfter(rb.highLowContainer, (char) hbLast);
		answer.sealOwned();
		return answer;
	}

	/**
	 * Generate a new bitmap with all integers in [rangeStart,rangeEnd) removed.
	 *
	 * @param rb         initial bitmap (will not be modified)
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new bitmap
	 * @deprecated use the version where longs specify the range
	 */
	@Nonnull
	@Deprecated
	public static PersistentRoaringBitmap remove(
		@Nonnull final PersistentRoaringBitmap rb, final int rangeStart, final int rangeEnd) {
		if (rangeStart >= 0) {
			return remove(rb, rangeStart, (long) rangeEnd);
		}
		// rangeStart being -ve and rangeEnd being positive is not expected)
		// so assume both -ve
		return remove(rb, rangeStart & 0xFFFFFFFFL, rangeEnd & 0xFFFFFFFFL);
	}

	/**
	 * Bitwise XOR (symmetric difference) operation. The provided bitmaps are *not* modified. This
	 * operation is thread-safe as long as the provided bitmaps remain unchanged.
	 *
	 * Chunks present in only one input are carried into the result by structural sharing
	 * (copy-on-write): the result aliases those containers and sets the source's `lent` flag. Chunks
	 * present in both inputs are recomputed and owned. See the class-level copy-on-write note.
	 *
	 * If you have more than 2 bitmaps, consider using the FastAggregation class.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return result of the operation, sharing non-overlapping containers with the inputs
	 * @see FastAggregation#xor(PersistentRoaringBitmap...)
	 * @see FastAggregation#horizontal_xor(PersistentRoaringBitmap...)
	 */
	@Nonnull
	public static PersistentRoaringBitmap xor(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		final RoaringArray answer = new RoaringArray();
		int pos1 = 0, pos2 = 0;
		final int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();
		// the result holds at most one entry per distinct chunk key across both operands; a shared[]
		// longer than the container array is legal, so this is sized once up front and never grown
		final boolean[] resultShared = new boolean[length1 + length2];
		// operands: conservative, idempotent marking - see markAllShared for why it is not per-slot
		markAllShared(x1);
		markAllShared(x2);

		main:
		if (pos1 < length1 && pos2 < length2) {
			char s1 = x1.highLowContainer.getKeyAtIndex(pos1);
			char s2 = x2.highLowContainer.getKeyAtIndex(pos2);

			while (true) {
				if (s1 == s2) {
					final Container c =
						x1.highLowContainer
							.getContainerAtIndex(pos1)
							.xor(x2.highLowContainer.getContainerAtIndex(pos2));
					if (!c.isEmpty()) {
						// recombined from both operands, so privately owned - deliberately left unflagged
						answer.append(s1, c);
					}
					pos1++;
					pos2++;
					if ((pos1 == length1) || (pos2 == length2)) {
						break main;
					}
					s1 = x1.highLowContainer.getKeyAtIndex(pos1);
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				} else if (s1 < s2) {
					answer.append(s1, x1.highLowContainer.getContainerAtIndex(pos1));
					flagLentLast(answer, resultShared);
					pos1++;
					if (pos1 == length1) {
						break main;
					}
					s1 = x1.highLowContainer.getKeyAtIndex(pos1);
				} else {
					answer.append(s2, x2.highLowContainer.getContainerAtIndex(pos2));
					flagLentLast(answer, resultShared);
					pos2++;
					if (pos2 == length2) {
						break main;
					}
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				}
			}
		}
		if (pos1 == length1) {
			appendLentRange(answer, resultShared, x2.highLowContainer, pos2, length2);
		} else if (pos2 == length2) {
			appendLentRange(answer, resultShared, x1.highLowContainer, pos1, length1);
		}

		return new PersistentRoaringBitmap(answer, resultShared);
	}

	/**
	 * Creates a PersistentRoaringBitmap from an existing bitmap, cloning every container
	 * to produce a fully independent copy (no sharing with the source).
	 *
	 * @param source the bitmap to copy from
	 * @return a new independent PersistentRoaringBitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap fromBitmap(@Nonnull final PersistentRoaringBitmap source) {
		final RoaringArray src = source.highLowContainer;
		final RoaringArray dst = new RoaringArray(src.size);
		for (int i = 0; i < src.size(); i++) {
			dst.append(src.getKeyAtIndex(i), src.getContainerAtIndex(i).clone());
		}
		return new PersistentRoaringBitmap(dst, new boolean[dst.size]);
	}

	/**
	 * Computes AND between input bitmaps in the given range, from rangeStart (inclusive) to rangeEnd
	 * (exclusive)
	 *
	 * @param bitmaps    input bitmaps, these are not modified
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new result bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap and(
		@Nonnull final Iterator<? extends PersistentRoaringBitmap> bitmaps, final long rangeStart,
		final long rangeEnd
	) {
		rangeSanityCheck(rangeStart, rangeEnd);

		Iterator<PersistentRoaringBitmap> bitmapsIterator;
		bitmapsIterator = selectRangeWithoutCopy(bitmaps, rangeStart, rangeEnd);
		return FastAggregation.and(bitmapsIterator);
	}

	/**
	 * Computes AND between input bitmaps in the given range, from rangeStart (inclusive) to rangeEnd
	 * (exclusive)
	 *
	 * @param bitmaps    input bitmaps, these are not modified
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new result bitmap
	 * @deprecated use the version where longs specify the range. Negative range end are illegal.
	 */
	@Nonnull
	@Deprecated
	public static PersistentRoaringBitmap and(
		@Nonnull final Iterator<? extends PersistentRoaringBitmap> bitmaps, final int rangeStart, final int rangeEnd) {
		return and(bitmaps, rangeStart, (long) rangeEnd);
	}

	/**
	 * Bitwise ANDNOT (difference) operation for the given range, rangeStart (inclusive) and rangeEnd
	 * (exclusive). The provided bitmaps are *not* modified. This operation is thread-safe as long as
	 * the provided bitmaps remain unchanged.
	 *
	 * @param x1         first bitmap
	 * @param x2         other bitmap
	 * @param rangeStart starting point of the range (inclusive)
	 * @param rangeEnd   end point of the range (exclusive)
	 * @return result of the operation
	 */
	@Nonnull
	public static PersistentRoaringBitmap andNot(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2, long rangeStart,
		long rangeEnd
	) {
		rangeSanityCheck(rangeStart, rangeEnd);

		PersistentRoaringBitmap rb1 = selectRangeWithoutCopy(x1, rangeStart, rangeEnd);
		PersistentRoaringBitmap rb2 = selectRangeWithoutCopy(x2, rangeStart, rangeEnd);
		return andNot(rb1, rb2);
	}

	/**
	 * Bitwise ANDNOT (difference) operation for the given range, rangeStart (inclusive) and rangeEnd
	 * (exclusive). The provided bitmaps are *not* modified. This operation is thread-safe as long as
	 * the provided bitmaps remain unchanged.
	 *
	 * @param x1         first bitmap
	 * @param x2         other bitmap
	 * @param rangeStart starting point of the range (inclusive)
	 * @param rangeEnd   end point of the range (exclusive)
	 * @return result of the operation
	 * @deprecated use the version where longs specify the range. Negative values for range
	 * endpoints are not allowed.
	 */
	@Nonnull
	@Deprecated
	public static PersistentRoaringBitmap andNot(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2, final int rangeStart,
		final int rangeEnd
	) {
		return andNot(x1, x2, rangeStart, (long) rangeEnd);
	}

	/**
	 * Bitwise ORNOT operation over the range `[0, rangeEnd)`, i.e. `x1 OR (NOT x2)` restricted to that
	 * range. The provided bitmaps are *not* modified. This operation is thread-safe as long as the
	 * provided bitmaps remain unchanged.
	 *
	 * The result owns all of its containers (the complement forces fresh containers; chunks of `x1`
	 * beyond `rangeEnd` are carried over as clones), so nothing is shared with the inputs.
	 *
	 * @param x1       first bitmap
	 * @param x2       other bitmap
	 * @param rangeEnd end point of the range (exclusive)
	 * @return a new bitmap with fully owned containers
	 */
	@Nonnull
	public static PersistentRoaringBitmap orNot(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2, long rangeEnd) {
		rangeSanityCheck(0, rangeEnd);
		if (rangeEnd == 0) {
			return fromBitmap(x1);
		}
		int maxKey = (int) ((rangeEnd - 1) >>> 16);
		int lastRun = (rangeEnd & 0xFFFF) == 0 ? 0x10000 : (int) (rangeEnd & 0xFFFF);
		int size = 0;
		int pos1 = 0, pos2 = 0;
		int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();
		int s1 = length1 > 0 ? x1.highLowContainer.getKeyAtIndex(pos1) : maxKey + 1;
		int s2 = length2 > 0 ? x2.highLowContainer.getKeyAtIndex(pos2) : maxKey + 1;
		int remainder = 0;
		for (int i = x1.highLowContainer.size - 1;
		     i >= 0 && x1.highLowContainer.keys[i] > maxKey;
		     --i) {
			++remainder;
		}
		int correction = 0;
		for (int i = 0; i < length2 && x2.highLowContainer.getKeyAtIndex(i) <= maxKey; ++i) {
			correction += x2.highLowContainer.getContainerAtIndex(i).isFull() ? 1 : 0;
		}
		// it's almost certain that the bitmap will grow, so make a conservative overestimate,
		// this avoids temporary allocation, and can trim afterwards
		int maxSize = Math.min(maxKey + 1 + remainder - correction + x1.highLowContainer.size, 0x10000);
		if (maxSize == 0) {
			return new PersistentRoaringBitmap();
		}
		char[] newKeys = new char[maxSize];
		Container[] newValues = new Container[maxSize];
		for (int key = 0; key <= maxKey && size < maxSize; ++key) {
			if (key == s1 && key == s2) { // actually need to do an or not
				newValues[size] =
					x1.highLowContainer
						.getContainerAtIndex(pos1)
						.orNot(
							x2.highLowContainer.getContainerAtIndex(pos2),
							key == maxKey ? lastRun : 0x10000
						);
				++pos1;
				++pos2;
				s1 = pos1 < length1 ? x1.highLowContainer.getKeyAtIndex(pos1) : maxKey + 1;
				s2 = pos2 < length2 ? x2.highLowContainer.getKeyAtIndex(pos2) : maxKey + 1;
			} else if (key == s1) { // or in a hole
				newValues[size] =
					key == maxKey
						// clone before the in-place ior: the result must own this container, and x1's
						// container may be shared copy-on-write with a co-owner. Mutating it directly
						// (as pristine upstream does) would corrupt the input bitmap and any co-owner.
						? x1.highLowContainer
						.getContainerAtIndex(pos1)
						.clone()
						.ior(Container.rangeOfOnes(0, lastRun))
						: RunContainer.full();
				++pos1;
				s1 = pos1 < length1 ? x1.highLowContainer.getKeyAtIndex(pos1) : maxKey + 1;
			} else if (key == s2) { // insert the complement
				newValues[size] =
					x2.highLowContainer.getContainerAtIndex(pos2).not(0, key == maxKey ? lastRun : 0x10000);
				if (key == maxKey && lastRun < 0x10000) {
					newValues[size] = newValues[size].iremove(lastRun, 0x10000);
				}
				++pos2;
				s2 = pos2 < length2 ? x2.highLowContainer.getKeyAtIndex(pos2) : maxKey + 1;
			} else { // key missing from both
				newValues[size] =
					key == maxKey ? Container.rangeOfOnes(0, lastRun) : RunContainer.full();
			}
			// might have appended an empty container (rare case)
			if (newValues[size].isEmpty()) {
				newValues[size] = null;
			} else {
				newKeys[size++] = (char) key;
			}
		}
		// copy over everything which will remain without being complemented
		if (remainder > 0) {
			System.arraycopy(
				x1.highLowContainer.keys, x1.highLowContainer.size - remainder, newKeys, size, remainder);
			System.arraycopy(
				x1.highLowContainer.values,
				x1.highLowContainer.size - remainder,
				newValues,
				size,
				remainder
			);
			for (int i = size; i < size + remainder; ++i) {
				newValues[i] = newValues[i].clone();
			}
		}
		PersistentRoaringBitmap result = new PersistentRoaringBitmap();
		result.highLowContainer.keys = newKeys;
		result.highLowContainer.values = newValues;
		result.highLowContainer.size = size + remainder;
		result.sealOwned();
		return result;
	}

	/**
	 * Computes OR between input bitmaps in the given range, from rangeStart (inclusive) to rangeEnd
	 * (exclusive)
	 *
	 * @param bitmaps    input bitmaps, these are not modified
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new result bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap or(
		@Nonnull final Iterator<? extends PersistentRoaringBitmap> bitmaps, final long rangeStart,
		final long rangeEnd
	) {
		rangeSanityCheck(rangeStart, rangeEnd);

		Iterator<PersistentRoaringBitmap> bitmapsIterator;
		bitmapsIterator = selectRangeWithoutCopy(bitmaps, rangeStart, rangeEnd);
		return or(bitmapsIterator);
	}

	/**
	 * Computes OR between input bitmaps in the given range, from rangeStart (inclusive) to rangeEnd
	 * (exclusive)
	 *
	 * @param bitmaps    input bitmaps, these are not modified
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new result bitmap
	 * @deprecated use the version where longs specify the range.
	 * Negative range points are forbidden.
	 */
	@Nonnull
	@Deprecated
	public static PersistentRoaringBitmap or(
		@Nonnull final Iterator<? extends PersistentRoaringBitmap> bitmaps, final int rangeStart, final int rangeEnd) {
		return or(bitmaps, rangeStart, (long) rangeEnd);
	}

	/**
	 * Assume that one wants to store "cardinality" integers in [0, universe_size), this function
	 * returns an upper bound on the serialized size in bytes.
	 *
	 * @param cardinality   maximal cardinality
	 * @param universe_size maximal value
	 * @return upper bound on the serialized size in bytes of the bitmap
	 */
	public static long maximumSerializedSize(long cardinality, long universe_size) {
		long contnbr = (universe_size + 65535) / 65536;
		if (contnbr > cardinality) {
			contnbr = cardinality;
			// we can't have more containers than we have values
		}
		final long headermax = Math.max(8, 4 + (contnbr + 7) / 8) + 8 * contnbr;
		final long valsarray = 2 * cardinality;
		final long valsbitmap = contnbr * 8192;
		final long valsbest = Math.min(valsarray, valsbitmap);
		return valsbest + headermax;
	}

	/**
	 * Computes XOR between input bitmaps in the given range, from rangeStart (inclusive) to rangeEnd
	 * (exclusive)
	 *
	 * @param bitmaps    input bitmaps, these are not modified
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new result bitmap
	 */
	@Nonnull
	public static PersistentRoaringBitmap xor(
		@Nonnull final Iterator<? extends PersistentRoaringBitmap> bitmaps, final long rangeStart,
		final long rangeEnd
	) {
		rangeSanityCheck(rangeStart, rangeEnd);
		Iterator<PersistentRoaringBitmap> bitmapsIterator;
		bitmapsIterator = selectRangeWithoutCopy(bitmaps, rangeStart, rangeEnd);
		return FastAggregation.xor(bitmapsIterator);
	}

	/**
	 * Computes XOR between input bitmaps in the given range, from rangeStart (inclusive) to rangeEnd
	 * (exclusive)
	 *
	 * @param bitmaps    input bitmaps, these are not modified
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @return new result bi
	 * @deprecated use the version where longs specify the range.
	 * Negative values not allowed for rangeStart and rangeEnd
	 */
	@Nonnull
	@Deprecated
	public static PersistentRoaringBitmap xor(
		@Nonnull final Iterator<? extends PersistentRoaringBitmap> bitmaps, final int rangeStart, final int rangeEnd) {
		return xor(bitmaps, rangeStart, (long) rangeEnd);
	}

	/**
	 * Lazy union used by {@link FastAggregation}: like
	 * {@link #or(PersistentRoaringBitmap, PersistentRoaringBitmap) or} but leaves overlapping
	 * containers in a denormalized "lazy" state (cardinalities not yet recomputed) so a long fold of
	 * bitmaps stays cheap. Non-overlapping chunks are deep-copied, so the result shares nothing with
	 * the inputs.
	 *
	 * The caller MUST run {@link #repairAfterLazy()} on the result before using it, and neither input
	 * may itself have been produced lazily.
	 *
	 * @param x1 first bitmap
	 * @param x2 other bitmap
	 * @return a lazily unioned bitmap awaiting {@link #repairAfterLazy()}
	 */
	@Nonnull
	protected static PersistentRoaringBitmap lazyor(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		final PersistentRoaringBitmap answer = new PersistentRoaringBitmap();
		int pos1 = 0, pos2 = 0;
		final int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();
		main:
		if (pos1 < length1 && pos2 < length2) {
			char s1 = x1.highLowContainer.getKeyAtIndex(pos1);
			char s2 = x2.highLowContainer.getKeyAtIndex(pos2);

			while (true) {
				if (s1 == s2) {
					answer.highLowContainer.append(
						s1,
						x1.highLowContainer
							.getContainerAtIndex(pos1)
							.lazyOR(x2.highLowContainer.getContainerAtIndex(pos2))
					);
					pos1++;
					pos2++;
					if ((pos1 == length1) || (pos2 == length2)) {
						break main;
					}
					s1 = x1.highLowContainer.getKeyAtIndex(pos1);
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				} else if (s1 < s2) {
					answer.highLowContainer.appendCopy(x1.highLowContainer, pos1);
					pos1++;
					if (pos1 == length1) {
						break main;
					}
					s1 = x1.highLowContainer.getKeyAtIndex(pos1);
				} else {
					answer.highLowContainer.appendCopy(x2.highLowContainer, pos2);
					pos2++;
					if (pos2 == length2) {
						break main;
					}
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				}
			}
		}
		if (pos1 == length1) {
			answer.highLowContainer.appendCopy(x2.highLowContainer, pos2, length2);
		} else if (pos2 == length2) {
			answer.highLowContainer.appendCopy(x1.highLowContainer, pos1, length1);
		}
		answer.sealOwned();
		return answer;
	}

	// -----------------------------------------------------------------------
	// Structural-sharing / copy-on-write infrastructure
	// -----------------------------------------------------------------------

	/**
	 * Lazy union of two already-lazy operands, used internally by {@link FastAggregation} while
	 * folding many bitmaps. Chunks unique to one side are adopted **by reference**, so both inputs are
	 * effectively consumed: they MUST NOT be reused, and the result MUST be passed through
	 * {@link #repairAfterLazy()} before use.
	 *
	 * Being consumed is not the same as owning everything, which is the subtlety this method has to
	 * respect. A lazy operand is itself built by {@link #lazyor(PersistentRoaringBitmap)} and friends,
	 * and those BORROW chunks from bitmaps that are not consumed at all — a third bitmap that is still
	 * very much alive. Such a chunk therefore carries its {@link #shared} flag across into the answer,
	 * and an accumulator carrying one is cloned before {@link Container#lazyIOR(Container)} writes
	 * through it. Only chunks the operands genuinely owned come out of here owned.
	 *
	 * @param x1 first (lazy) bitmap, consumed by this call
	 * @param x2 other (lazy) bitmap, consumed by this call
	 * @return a lazily unioned bitmap awaiting {@link #repairAfterLazy()}
	 */
	@Nonnull
	protected static PersistentRoaringBitmap lazyorfromlazyinputs(
		@Nonnull final PersistentRoaringBitmap x1, @Nonnull final PersistentRoaringBitmap x2) {
		x1.unlend();
		x2.unlend();
		final PersistentRoaringBitmap answer = new PersistentRoaringBitmap();
		int pos1 = 0, pos2 = 0;
		final int length1 = x1.highLowContainer.size(), length2 = x2.highLowContainer.size();
		// a consumed input may itself be holding chunks BORROWED from a third bitmap; those keep
		// their co-ownership as they pass through, so the answer never mutates a live container
		final boolean[] resultShared = new boolean[length1 + length2];
		answer.shared = resultShared;
		main:
		if (pos1 < length1 && pos2 < length2) {
			char s1 = x1.highLowContainer.getKeyAtIndex(pos1);
			char s2 = x2.highLowContainer.getKeyAtIndex(pos2);

			while (true) {
				if (s1 == s2) {
					Container c1 = x1.highLowContainer.getContainerAtIndex(pos1);
					Container c2 = x2.highLowContainer.getContainerAtIndex(pos2);
					boolean accumulatorShared = x1.isShared(pos1);
					if ((c2 instanceof BitmapContainer) && (!(c1 instanceof BitmapContainer))) {
						Container tmp = c1;
						c1 = c2;
						c2 = tmp;
						accumulatorShared = x2.isShared(pos2);
					}
					// lazyIOR writes through the accumulator, so a co-owned one is cloned first; the
					// merged chunk is then privately owned and its flag stays false
					answer.highLowContainer.append(
						s1, (accumulatorShared ? c1.clone() : c1).lazyIOR(c2));
					pos1++;
					pos2++;
					if ((pos1 == length1) || (pos2 == length2)) {
						break main;
					}
					s1 = x1.highLowContainer.getKeyAtIndex(pos1);
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				} else if (s1 < s2) {
					Container c1 = x1.highLowContainer.getContainerAtIndex(pos1);
					answer.highLowContainer.append(s1, c1);
					resultShared[answer.highLowContainer.size() - 1] = x1.isShared(pos1);
					pos1++;
					if (pos1 == length1) {
						break main;
					}
					s1 = x1.highLowContainer.getKeyAtIndex(pos1);
				} else {
					Container c2 = x2.highLowContainer.getContainerAtIndex(pos2);
					answer.highLowContainer.append(s2, c2);
					resultShared[answer.highLowContainer.size() - 1] = x2.isShared(pos2);
					pos2++;
					if (pos2 == length2) {
						break main;
					}
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				}
			}
		}
		if (pos1 == length1) {
			appendConsumedTail(answer, resultShared, x2, pos2, length2);
		} else if (pos2 == length2) {
			appendConsumedTail(answer, resultShared, x1, pos1, length1);
		}
		return answer;
	}

	private static void rangeSanityCheck(final long rangeStart, final long rangeEnd) {
		if (rangeStart < 0 || rangeStart > (1L << 32) - 1) {
			throw new IllegalArgumentException(
				"rangeStart=" + rangeStart + " should be in [0, 0xffffffff]");
		}
		if (rangeEnd > (1L << 32) || rangeEnd < 0) {
			throw new IllegalArgumentException(
				"rangeEnd=" + rangeEnd + " should be in [0, 0xffffffff + 1]");
		}
	}

	/**
	 * Sets only the operand's {@link #lent} field, idempotently protecting all its containers.
	 * Result flags remain precise; operand arrays are never written or reallocated by borrowers.
	 */
	private static void markAllShared(@Nonnull final PersistentRoaringBitmap bitmap) {
		bitmap.lent = true;
	}

	/**
	 * Appends the chunks `src` holds in `[from, to)` to `answer` by structural sharing and flags the
	 * result slots they land in as co-owned. An empty range is a no-op. The source side of the
	 * aliasing is covered by the caller's {@link #markAllShared}.
	 *
	 * @param answer       the result container array being built
	 * @param resultShared the result's copy-on-write flags, parallel to `answer`
	 * @param src          the container array lending the chunks
	 * @param from         first lent slot in `src` (inclusive)
	 * @param to           end slot in `src` (exclusive)
	 */
	private static void appendLentRange(
		@Nonnull final RoaringArray answer, @Nonnull final boolean[] resultShared,
		@Nonnull final RoaringArray src, final int from, final int to
	) {
		if (to <= from) {
			return;
		}
		final int at = answer.size();
		answer.append(src, from, to);
		Arrays.fill(resultShared, at, answer.size(), true);
	}

	/**
	 * Flags the chunk just appended to `answer` as co-owned with the operand it was lent from. Must be
	 * called immediately AFTER the append, from which it reads the destination slot.
	 *
	 * Kept apart from {@link #appendLentRange} because the single-chunk
	 * {@link RoaringArray#append(char, Container)} carries an ascending-key guard that the range
	 * overload does not, and the merge loops are worth keeping under it.
	 *
	 * @param answer       the result container array just appended to
	 * @param resultShared the result's copy-on-write flags, parallel to `answer`
	 */
	private static void flagLentLast(
		@Nonnull final RoaringArray answer, @Nonnull final boolean[] resultShared) {
		resultShared[answer.size() - 1] = true;
	}

	/**
	 * Appends the chunks `src` holds in `[from, to)` to a result being built out of **consumed**
	 * operands, carrying each slot's co-ownership flag across rather than asserting one. An empty
	 * range is a no-op.
	 *
	 * Distinct from {@link #appendLentRange} because the two answer different questions. That one
	 * lends from an operand the caller keeps, so every destination slot is co-owned by definition;
	 * this one drains an operand nobody will touch again, so a slot is co-owned only if the operand
	 * had itself borrowed it from a third bitmap. Asserting `true` here would cost a clone on the
	 * first write to chunks the answer owns outright, and writing `false` would hand the answer a
	 * container a live bitmap still holds.
	 *
	 * @param answer       the result being built
	 * @param resultShared the result's copy-on-write flags, parallel to its container array
	 * @param src          the consumed operand handing over the chunks
	 * @param from         first handed-over slot in `src` (inclusive)
	 * @param to           end slot in `src` (exclusive)
	 */
	private static void appendConsumedTail(
		@Nonnull final PersistentRoaringBitmap answer, @Nonnull final boolean[] resultShared,
		@Nonnull final PersistentRoaringBitmap src, final int from, final int to
	) {
		if (to <= from) {
			return;
		}
		final int at = answer.highLowContainer.size();
		answer.highLowContainer.append(src.highLowContainer, from, to);
		for (int i = from; i < to; i++) {
			resultShared[at + i - from] = src.isShared(i);
		}
	}

	/**
	 * Return new iterator with only values from rangeStart (inclusive) to rangeEnd (exclusive)
	 *
	 * @param bitmaps    bitmaps iterator
	 * @param rangeStart inclusive
	 * @param rangeEnd   exclusive
	 * @return new iterator of bitmaps
	 */
	@Nonnull
	private static Iterator<PersistentRoaringBitmap> selectRangeWithoutCopy(
		@Nonnull final Iterator<? extends PersistentRoaringBitmap> bitmaps, final long rangeStart,
		final long rangeEnd
	) {
		Iterator<PersistentRoaringBitmap> bitmapsIterator;
		bitmapsIterator =
			new Iterator<>() {
				@Override
				public boolean hasNext() {
					return bitmaps.hasNext();
				}

				@Nonnull
				@Override
				public PersistentRoaringBitmap next() {
					PersistentRoaringBitmap next = bitmaps.next();
					return selectRangeWithoutCopy(next, rangeStart, rangeEnd);
				}

				@Override
				public void remove() {
					throw new UnsupportedOperationException("Remove not supported");
				}
			};
		return bitmapsIterator;
	}

	/**
	 *
	 * Extracts the values in the specified range, rangeStart (inclusive) and rangeEnd (exclusive)
	 * while avoiding copies as much as possible.
	 *
	 * @param rb         input bitmap
	 * @param rangeStart inclusive
	 * @param rangeEnd   exclusive
	 * @return new bitmap
	 */
	@Nonnull
	private static PersistentRoaringBitmap selectRangeWithoutCopy(
		@Nonnull final PersistentRoaringBitmap rb, final long rangeStart, final long rangeEnd) {
		final int hbStart = (Util.highbits(rangeStart));
		final int lbStart = (Util.lowbits(rangeStart));
		final int hbLast = (Util.highbits(rangeEnd - 1));
		final int lbLast = (Util.lowbits(rangeEnd - 1));
		PersistentRoaringBitmap answer = new PersistentRoaringBitmap();

		assert (rangeStart >= 0 && rangeEnd >= 0);

		if (rangeEnd <= rangeStart) {
			return answer;
		}

		if (hbStart == hbLast) {
			final int i = rb.highLowContainer.getIndex((char) hbStart);
			if (i >= 0) {
				final Container c =
					rb.highLowContainer
						.getContainerAtIndex(i)
						.remove(0, lbStart)
						.iremove(lbLast + 1, Util.maxLowBitAsInteger() + 1);
				if (!c.isEmpty()) {
					answer.append((char) hbStart, c);
				}
			}
			return answer;
		}
		int ifirst = rb.highLowContainer.getIndex((char) hbStart);
		int ilast = rb.highLowContainer.getIndex((char) hbLast);
		if (ifirst >= 0) {
			final Container c = rb.highLowContainer.getContainerAtIndex(ifirst).remove(0, lbStart);
			if (!c.isEmpty()) {
				answer.append((char) hbStart, c);
			}
		}

		// revised to loop on ints
		for (int hb = hbStart + 1; hb <= hbLast - 1; ++hb) {
			final int i = rb.highLowContainer.getIndex((char) hb);
			final int j = answer.highLowContainer.getIndex((char) hb);
			assert j < 0;

			if (i >= 0) {
				final Container c = rb.highLowContainer.getContainerAtIndex(i);
				// A middle chunk is borrowed: flag the private answer's slot and lend the source.
				// Boundary chunks go through allocating remove()/iremove() and stay owned.
				final int insertAt = -j - 1;
				answer.highLowContainer.insertNewKeyValueAt(insertAt, (char) hb, c);
				answer.sharedInsertAt(insertAt, true);
				rb.lent = true;
			}
		}

		if (ilast >= 0) {
			final Container c =
				rb.highLowContainer
					.getContainerAtIndex(ilast)
					.remove(lbLast + 1, Util.maxLowBitAsInteger() + 1);
			if (!c.isEmpty()) {
				answer.append((char) hbLast, c);
			}
		}
		return answer;
	}

	/**
	 * Create an empty bitmap
	 */
	public PersistentRoaringBitmap() {
		this.highLowContainer = new RoaringArray();
		this.shared = new boolean[RoaringArray.INITIAL_CAPACITY];
	}

	/**
	 * Wrap an existing high low container. No containers are shared.
	 */
	PersistentRoaringBitmap(@Nonnull final RoaringArray highLowContainer) {
		this.highLowContainer = highLowContainer;
		this.shared = new boolean[highLowContainer.size()];
	}

	/**
	 * Package-private constructor: wraps an existing RoaringArray and shared flags.
	 * Used by static binary ops to construct results that share containers with the inputs.
	 * Flags must cover every live slot and have a false tail beyond the live size.
	 */
	PersistentRoaringBitmap(@Nonnull final RoaringArray highLowContainer, @Nonnull final boolean[] shared) {
		this.highLowContainer = highLowContainer;
		this.shared = shared;
	}

	/**
	 * Validate the content of the bitmap. Useful after deserialization.
	 *
	 * It checks that the bitmap is well formed: keys are sorted, and each container is consistent
	 * with its type. It does not check that each container uses the most compact encoding: call
	 * {@link #runOptimize()} for that.
	 *
	 * @return true if the content is valid.
	 */
	@Nonnull
	public Boolean validate() {
		return this.highLowContainer.validate();
	}

	/**
	 * Set all the specified values to true. This can be expected to be slightly
	 * faster than calling "add" repeatedly. The provided integers values don't
	 * have to be in sorted order, but it may be preferable to sort them from a performance point of
	 * view.
	 *
	 * @param dat set values
	 */
	public void add(@Nonnull final int... dat) {
		unlend();
		this.addN(dat, 0, dat.length);
	}

	/**
	 * Set the specified values to true, within given boundaries. This can be expected to be slightly
	 * faster than calling "add" repeatedly on the values dat[offset], dat[offset+1],...,
	 * dat[offset+n-1].
	 * The provided integers values don't have to be in sorted order, but it may be preferable
	 * to sort them from a performance point of view.
	 *
	 * @param dat    set values
	 * @param offset from which index the values should be set to true
	 * @param n      how many values should be set to true
	 */
	public void addN(@Nonnull final int[] dat, final int offset, final int n) {
		unlend();
		if ((n < 0) || (offset < 0)) {
			throw new IllegalArgumentException("Negative values do not make sense.");
		}
		if (n == 0) {
			return;
		}
		if (offset + n > dat.length) {
			throw new IllegalArgumentException("Data source is too small.");
		}
		Container currentcont;
		int j = 0;
		int val = dat[j + offset];
		char currenthb = Util.highbits(val);
		int currentcontainerindex = this.highLowContainer.getIndex(currenthb);
		if (currentcontainerindex >= 0) {
			copyIfShared(currentcontainerindex);
			currentcont = this.highLowContainer.getContainerAtIndex(currentcontainerindex);
			final Container newcont = currentcont.add(Util.lowbits(val));
			if (newcont != currentcont) {
				this.highLowContainer.setContainerAtIndex(currentcontainerindex, newcont);
				currentcont = newcont;
			}
		} else {
			currentcontainerindex = -currentcontainerindex - 1;
			final ArrayContainer newac = new ArrayContainer();
			currentcont = newac.add(Util.lowbits(val));
			this.highLowContainer.insertNewKeyValueAt(currentcontainerindex, currenthb, currentcont);
			sharedInsertAt(currentcontainerindex);
		}
		j++;
		for (; j < n; ++j) {
			val = dat[j + offset];
			final char newhb = Util.highbits(val);
			if (currenthb == newhb) {
				final Container newcont = currentcont.add(Util.lowbits(val));
				if (newcont != currentcont) {
					this.highLowContainer.setContainerAtIndex(currentcontainerindex, newcont);
					currentcont = newcont;
				}
			} else {
				currenthb = newhb;
				currentcontainerindex = this.highLowContainer.getIndex(currenthb);
				if (currentcontainerindex >= 0) {
					copyIfShared(currentcontainerindex);
					currentcont = this.highLowContainer.getContainerAtIndex(currentcontainerindex);
					final Container newcont = currentcont.add(Util.lowbits(val));
					if (newcont != currentcont) {
						this.highLowContainer.setContainerAtIndex(currentcontainerindex, newcont);
						currentcont = newcont;
					}
				} else {
					currentcontainerindex = -currentcontainerindex - 1;
					final ArrayContainer newac = new ArrayContainer();
					currentcont = newac.add(Util.lowbits(val));
					this.highLowContainer.insertNewKeyValueAt(currentcontainerindex, currenthb, currentcont);
					sharedInsertAt(currentcontainerindex);
				}
			}
		}
	}

	/**
	 * Add the value to the container (set the value to "true"), whether it already appears or not.
	 *
	 * Java lacks native unsigned integers but the x argument is considered to be unsigned.
	 * Within bitmaps, numbers are ordered according to{@link Integer#compareUnsigned}.
	 * We order the numbers like 0, 1, ..., 2147483647, -2147483648, -2147483647,..., -1.
	 *
	 * @param x integer value
	 */
	@Override
	public void add(final int x) {
		unlend();
		final char hb = Util.highbits(x);
		final int i = this.highLowContainer.getIndex(hb);
		if (i >= 0) {
			copyIfShared(i);
			this.highLowContainer.setContainerAtIndex(
				i, this.highLowContainer.getContainerAtIndex(i).add(Util.lowbits(x)));
		} else {
			final ArrayContainer newac = new ArrayContainer();
			this.highLowContainer.insertNewKeyValueAt(-i - 1, hb, newac.add(Util.lowbits(x)));
			sharedInsertAt(-i - 1);
		}
	}

	/**
	 * Add to the current bitmap all integers in [rangeStart,rangeEnd).
	 *
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 */
	public void add(final long rangeStart, final long rangeEnd) {
		unlend();
		rangeSanityCheck(rangeStart, rangeEnd);
		if (rangeStart >= rangeEnd) {
			return; // empty range
		}

		final int hbStart = (Util.highbits(rangeStart));
		final int lbStart = (Util.lowbits(rangeStart));
		final int hbLast = (Util.highbits(rangeEnd - 1));
		final int lbLast = (Util.lowbits(rangeEnd - 1));
		for (int hb = hbStart; hb <= hbLast; ++hb) {

			// first container may contain partial range
			final int containerStart = (hb == hbStart) ? lbStart : 0;
			// last container may contain partial range
			final int containerLast = (hb == hbLast) ? lbLast : Util.maxLowBitAsInteger();
			final int i = this.highLowContainer.getIndex((char) hb);

			if (i >= 0) {
				copyIfShared(i);
				final Container c =
					this.highLowContainer.getContainerAtIndex(i).iadd(containerStart, containerLast + 1);
				this.highLowContainer.setContainerAtIndex(i, c);
			} else {
				this.highLowContainer.insertNewKeyValueAt(
					-i - 1, (char) hb, Container.rangeOfOnes(containerStart, containerLast + 1));
				sharedInsertAt(-i - 1);
			}
		}
	}

	/**
	 * If present remove the specified integer (effectively, sets its bit value to false)
	 *
	 * @param x integer value representing the index in a bitmap
	 */
	@Override
	public void remove(final int x) {
		unlend();
		final char hb = Util.highbits(x);
		final int i = this.highLowContainer.getIndex(hb);
		if (i < 0) {
			return;
		}
		copyIfShared(i);
		this.highLowContainer.setContainerAtIndex(
			i, this.highLowContainer.getContainerAtIndex(i).remove(Util.lowbits(x)));
		if (this.highLowContainer.getContainerAtIndex(i).isEmpty()) {
			this.highLowContainer.removeAtIndex(i);
			sharedRemoveAt(i);
		}
	}

	/**
	 * Recover allocated but unused memory in owned containers and this bitmap's parallel arrays.
	 * Shared containers stay untouched because trimming replaces their backing arrays in place.
	 */
	@Override
	public void trim() {
		unlend();
		for (int i = 0; i < this.highLowContainer.size(); ++i) {
			if (!isShared(i)) {
				this.highLowContainer.getContainerAtIndex(i).trim();
			}
		}
		this.highLowContainer.trim();
		this.shared = Arrays.copyOf(this.shared, this.highLowContainer.size());
	}

	/**
	 * Add to the current bitmap all integers in [rangeStart,rangeEnd).
	 *
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @deprecated use the version where longs specify the range
	 */
	@Deprecated
	public void add(final int rangeStart, final int rangeEnd) {
		unlend();
		if (rangeStart >= 0) {
			add(rangeStart, (long) rangeEnd);
		}
		// rangeStart being -ve and rangeEnd being positive is not expected)
		// so assume both -ve
		add(rangeStart & 0xFFFFFFFFL, rangeEnd & 0xFFFFFFFFL);
	}

	/**
	 * Checks if the range intersects with the bitmap.
	 *
	 * @param minimum  the inclusive unsigned lower bound of the range
	 * @param supremum the exclusive unsigned upper bound of the range
	 * @return whether the bitmap intersects with the range
	 */
	public boolean intersects(long minimum, long supremum) {
		rangeSanityCheck(minimum, supremum);
		if (supremum <= minimum) {
			return false;
		}
		int minKey = (int) (minimum >>> 16);
		int supKey = (int) (supremum >>> 16);
		int length = this.highLowContainer.size;
		char[] keys = this.highLowContainer.keys;
		int limit = lowbitsAsInteger(supremum);
		int index = Util.unsignedBinarySearch(keys, 0, length, (char) minKey);
		int pos = index >= 0 ? index : -index - 1;
		int offset = index >= 0 ? lowbitsAsInteger(minimum) : 0;
		if (pos < length && supKey == (keys[pos])) {
			if (supKey > minKey) {
				offset = 0;
			}
			return this.highLowContainer.getContainerAtIndex(pos).intersects(offset, limit);
		}
		while (pos < length && supKey > (keys[pos])) {
			Container container = this.highLowContainer.getContainerAtIndex(pos);
			if (container.intersects(offset, 1 << 16)) {
				return true;
			}
			offset = 0;
			++pos;
		}
		return pos < length
			&& supKey == keys[pos]
			&& this.highLowContainer.getContainerAtIndex(pos).intersects(offset, limit);
	}

	/**
	 * In-place bitwise AND (intersection) operation. The current bitmap is modified.
	 *
	 * @param x2 other bitmap
	 */
	public void and(@Nonnull final PersistentRoaringBitmap x2) {
		unlend();
		if (x2 == this) {
			return;
		}
		int pos1 = 0, pos2 = 0, intersectionSize = 0;
		final int length1 = this.highLowContainer.size(), length2 = x2.highLowContainer.size();
		final boolean[] newShared = new boolean[length1];

		while (pos1 < length1 && pos2 < length2) {
			final char s1 = this.highLowContainer.getKeyAtIndex(pos1);
			final char s2 = x2.highLowContainer.getKeyAtIndex(pos2);
			if (s1 == s2) {
				copyIfShared(pos1);
				final Container c1 = this.highLowContainer.getContainerAtIndex(pos1);
				final Container c2 = x2.highLowContainer.getContainerAtIndex(pos2);
				final Container c = c1.iand(c2);
				if (!c.isEmpty()) {
					this.highLowContainer.replaceKeyAndContainerAtIndex(intersectionSize++, s1, c);
				}
				++pos1;
				++pos2;
			} else if (s1 < s2) {
				pos1 = this.highLowContainer.advanceUntil(s2, pos1);
			} else {
				pos2 = x2.highLowContainer.advanceUntil(s1, pos2);
			}
		}
		this.highLowContainer.resize(intersectionSize);
		this.shared = newShared;
	}

	/**
	 * In-place bitwise ANDNOT (difference) operation. The current bitmap is modified.
	 *
	 * @param x2 other bitmap
	 */
	public void andNot(@Nonnull final PersistentRoaringBitmap x2) {
		unlend();
		if (x2 == this) {
			clear();
			return;
		}
		int pos1 = 0, pos2 = 0, intersectionSize = 0;
		final int length1 = this.highLowContainer.size(), length2 = x2.highLowContainer.size();
		final boolean[] newShared = new boolean[length1];

		while (pos1 < length1 && pos2 < length2) {
			final char s1 = this.highLowContainer.getKeyAtIndex(pos1);
			final char s2 = x2.highLowContainer.getKeyAtIndex(pos2);
			if (s1 == s2) {
				copyIfShared(pos1);
				final Container c1 = this.highLowContainer.getContainerAtIndex(pos1);
				final Container c2 = x2.highLowContainer.getContainerAtIndex(pos2);
				final Container c = c1.iandNot(c2);
				if (!c.isEmpty()) {
					this.highLowContainer.replaceKeyAndContainerAtIndex(intersectionSize++, s1, c);
				}
				++pos1;
				++pos2;
			} else if (s1 < s2) {
				if (pos1 != intersectionSize) {
					final Container c1 = this.highLowContainer.getContainerAtIndex(pos1);
					this.highLowContainer.replaceKeyAndContainerAtIndex(intersectionSize, s1, c1);
				}
				newShared[intersectionSize] = this.shared[pos1];
				++intersectionSize;
				++pos1;
			} else {
				pos2 = x2.highLowContainer.advanceUntil(s1, pos2);
			}
		}
		if (pos1 < length1) {
			this.highLowContainer.copyRange(pos1, length1, intersectionSize);
			System.arraycopy(this.shared, pos1, newShared, intersectionSize, length1 - pos1);
			intersectionSize += length1 - pos1;
		}
		this.highLowContainer.resize(intersectionSize);
		this.shared = newShared;
	}

	/*
	 *     In testing, original int-range code failed an assertion with some negative ranges
	 *     so presumably nobody relies on negative ranges. rangeEnd=0 also failed.
	 */

	/**
	 * In-place bitwise ORNOT operation. The current bitmap is modified.
	 *
	 * @param other    the other bitmap
	 * @param rangeEnd end point of the range (exclusive).
	 */
	public void orNot(@Nonnull final PersistentRoaringBitmap other, long rangeEnd) {
		unlend();
		if (other == this) {
			throw new UnsupportedOperationException("orNot between a bitmap and itself?");
		}
		rangeSanityCheck(0, rangeEnd);
		if (rangeEnd == 0) {
			return;
		}
		final int maxKey = (int) ((rangeEnd - 1) >>> 16);
		final int lastRun = (rangeEnd & 0xFFFF) == 0 ? 0x10000 : (int) (rangeEnd & 0xFFFF);
		int size = 0;
		int pos1 = 0, pos2 = 0;
		final int length1 = this.highLowContainer.size(), length2 = other.highLowContainer.size();
		int s1 = length1 > 0 ? this.highLowContainer.getKeyAtIndex(pos1) : maxKey + 1;
		int s2 = length2 > 0 ? other.highLowContainer.getKeyAtIndex(pos2) : maxKey + 1;
		int remainder = 0;
		for (int i = this.highLowContainer.size - 1; i >= 0 && this.highLowContainer.keys[i] > maxKey; --i) {
			++remainder;
		}
		int correction = 0;
		for (int i = 0; i < length2 && other.highLowContainer.getKeyAtIndex(i) <= maxKey; ++i) {
			correction += other.highLowContainer.getContainerAtIndex(i).isFull() ? 1 : 0;
		}
		// it's almost certain that the bitmap will grow, so make a conservative overestimate,
		// this avoids temporary allocation, and can trim afterwards
		final int maxSize =
			Math.min(maxKey + 1 + remainder - correction + this.highLowContainer.size, 0x10000);
		if (maxSize == 0) {
			return;
		}
		final char[] newKeys = new char[maxSize];
		final Container[] newValues = new Container[maxSize];
		final boolean[] newShared = new boolean[maxSize];
		for (int key = 0; key <= maxKey && size < maxSize; ++key) {
			if (key == s1 && key == s2) { // actually need to do an or not
				copyIfShared(pos1);
				newValues[size] =
					this.highLowContainer
						.getContainerAtIndex(pos1)
						.iorNot(
							other.highLowContainer.getContainerAtIndex(pos2),
							key == maxKey ? lastRun : 0x10000
						);
				++pos1;
				++pos2;
				s1 = pos1 < length1 ? this.highLowContainer.getKeyAtIndex(pos1) : maxKey + 1;
				s2 = pos2 < length2 ? other.highLowContainer.getKeyAtIndex(pos2) : maxKey + 1;
			} else if (key == s1) { // or in a hole
				if (key == maxKey) {
					copyIfShared(pos1);
					newValues[size] =
						this.highLowContainer
							.getContainerAtIndex(pos1)
							.ior(Container.rangeOfOnes(0, lastRun));
				} else {
					newValues[size] = RunContainer.full();
				}
				++pos1;
				s1 = pos1 < length1 ? this.highLowContainer.getKeyAtIndex(pos1) : maxKey + 1;
			} else if (key == s2) { // insert the complement
				newValues[size] =
					other
						.highLowContainer
						.getContainerAtIndex(pos2)
						.not(0, key == maxKey ? lastRun : 0x10000);
				if (key == maxKey && lastRun < 0x10000) {
					newValues[size] = newValues[size].iremove(lastRun, 0x10000);
				}
				++pos2;
				s2 = pos2 < length2 ? other.highLowContainer.getKeyAtIndex(pos2) : maxKey + 1;
			} else { // key missing from both
				newValues[size] =
					key == maxKey ? Container.rangeOfOnes(0, lastRun) : RunContainer.full();
			}
			// might have appended an empty container (rare case)
			if (newValues[size].isEmpty()) {
				newValues[size] = null;
			} else {
				newKeys[size] = (char) key;
				++size;
			}
		}
		// copy over everything which will remain without being complemented
		if (remainder > 0) {
			final int srcOffset = this.highLowContainer.size - remainder;
			System.arraycopy(this.highLowContainer.keys, srcOffset, newKeys, size, remainder);
			System.arraycopy(this.highLowContainer.values, srcOffset, newValues, size, remainder);
			System.arraycopy(this.shared, srcOffset, newShared, size, remainder);
		}
		// install through adopt rather than assigning the fields directly: the three arrays above are
		// freshly allocated and privately owned, so the array-level frozen guard must be cleared with
		// them - leaving it set would cost a redundant defensive copy on the next structural write
		this.highLowContainer.adopt(newKeys, newValues, size + remainder);
		this.shared = newShared;
	}

	/**
	 * Add the value to the container (set the value to "true"), whether it already appears or not.
	 *
	 * @param x integer value
	 * @return true if the added int wasn't already contained in the bitmap. False otherwise.
	 */
	public boolean checkedAdd(final int x) {
		unlend();
		final char hb = Util.highbits(x);
		final int i = this.highLowContainer.getIndex(hb);
		if (i >= 0) {
			copyIfShared(i);
			final Container c = this.highLowContainer.getContainerAtIndex(i);
			if (c instanceof RunContainer) {
				if (!c.contains(Util.lowbits(x))) {
					this.highLowContainer.setContainerAtIndex(i, c.add(Util.lowbits(x)));
					return true;
				}
			} else {
				final int oldCard = c.getCardinality();
				final Container newCont = c.add(Util.lowbits(x));
				this.highLowContainer.setContainerAtIndex(i, newCont);
				if (newCont.getCardinality() > oldCard) {
					return true;
				}
			}
		} else {
			final ArrayContainer newac = new ArrayContainer();
			this.highLowContainer.insertNewKeyValueAt(-i - 1, hb, newac.add(Util.lowbits(x)));
			sharedInsertAt(-i - 1);
			return true;
		}
		return false;
	}

	/**
	 * If present remove the specified integer (effectively, sets its bit value to false)
	 *
	 * @param x integer value representing the index in a bitmap
	 * @return true if the unset bit was already in the bitmap
	 */
	public boolean checkedRemove(final int x) {
		unlend();
		final char hb = Util.highbits(x);
		final char lb = Util.lowbits(x);
		final int i = this.highLowContainer.getIndex(hb);
		if (i < 0) {
			return false;
		}
		copyIfShared(i);
		Container container = this.highLowContainer.getContainerAtIndex(i);
		final boolean containerNotEmpty;
		if (container instanceof RunContainer) {
			if (container.contains(lb)) {
				container = container.remove(lb);
				containerNotEmpty = !container.isEmpty();
			} else {
				return false;
			}
		} else {
			final int oldCard = container.getCardinality();
			container = container.remove(lb);
			final int newCard = container.getCardinality();
			if (newCard == oldCard) {
				return false;
			}
			containerNotEmpty = newCard > 0;
		}
		if (containerNotEmpty) {
			this.highLowContainer.setContainerAtIndex(i, container);
		} else {
			this.highLowContainer.removeAtIndex(i);
			sharedRemoveAt(i);
		}
		return true;
	}

	/**
	 * reset to an empty bitmap; result occupies as much space a newly created bitmap.
	 */
	public void clear() {
		unlend();
		this.highLowContainer = new RoaringArray(); // lose references
		this.shared = new boolean[RoaringArray.INITIAL_CAPACITY];
	}

	/**
	 * Checks whether the value is included, which is equivalent to checking if the corresponding bit
	 * is set (get in BitSet class).
	 *
	 * @param x integer value
	 * @return whether the integer value is included.
	 */
	@Override
	public boolean contains(final int x) {
		final RoaringArray hlc = this.highLowContainer;
		final int index = Util.searchForContains(hlc.keys, hlc.size, Util.highbits(x));
		if (index < 0) {
			return false;
		}
		return hlc.values[index].contains(Util.lowbits(x));
	}

	/**
	 * Cardinality as an `int`; truncates past `Integer.MAX_VALUE`, so use {@link #getLongCardinality()}
	 * for the full unsigned range.
	 */
	@Override
	public int getCardinality() {
		return (int) getLongCardinality();
	}

	/**
	 * Returns the number of distinct integers added to the bitmap (e.g., number of bits set).
	 *
	 * @return the cardinality
	 */
	@Override
	public long getLongCardinality() {
		long size = 0;
		for (int i = 0; i < this.highLowContainer.size(); i++) {
			size += this.highLowContainer.getContainerAtIndex(i).getCardinality();
		}
		return size;
	}

	/**
	 * Feeds every set value to the consumer in ascending unsigned order.
	 */
	@Override
	public void forEach(@Nonnull final IntConsumer ic) {
		for (int i = 0; i < this.highLowContainer.size(); i++) {
			this.highLowContainer.getContainerAtIndex(i).forEach(this.highLowContainer.keys[i], ic);
		}
	}

	/**
	 *
	 * For better performance, consider using the {@link #forEach forEach} method.
	 *
	 * @return a custom iterator over set bits, the bits are traversed in unsigned integer ascending
	 * sorted order
	 */
	@Nonnull
	@Override
	public PeekableIntIterator getIntIterator() {
		return new RoaringIntIterator();
	}

	/**
	 * @return a custom iterator over set bits, the bits are traversed in signed integer ascending
	 * sorted order
	 */
	@Nonnull
	@Override
	public PeekableIntIterator getSignedIntIterator() {
		return new RoaringSignedIntIterator();
	}

	/**
	 * @return a custom iterator over set bits, the bits are traversed in descending sorted order
	 */
	@Nonnull
	@Override
	public PeekableIntIterator getReverseIntIterator() {
		return new RoaringReverseIntIterator();
	}

	/**
	 * @return a batch iterator that bulk-copies runs of set bits into a caller-supplied buffer,
	 * cheaper than value-at-a-time iteration for large scans
	 */
	@Nonnull
	@Override
	public RoaringBatchIterator getBatchIterator() {
		return new RoaringBatchIterator(this.highLowContainer);
	}

	/**
	 * Returns an iterator over the set values in ascending unsigned order that also reports the rank of the value it
	 * stands on, so a caller skipping through the bitmap learns each value's position in it without a separate
	 * {@link #rankLong(int)} per value, which re-sums the cardinalities of every preceding container.
	 *
	 * Upstream offers this only on `FastRankRoaringBitmap`, which precomputes the cumulative cardinalities and is not
	 * vendored (`CLOSURE.md`); this iterator sums them as it passes each container instead, so every container's
	 * cardinality is read at most once per iterator.
	 *
	 * The bitmap must hold no lazy container - one left mid-way through a lazy union, whose cardinality is unknown
	 * (`-1`) until it is repaired: every rank after such a container would be off. A finished bitmap, such as a
	 * stored posting list, never holds one.
	 *
	 * @return a rank-aware iterator positioned at the smallest value
	 */
	@Nonnull
	public PeekableIntRankIterator getIntRankIterator() {
		return new RoaringIntRankIterator();
	}

	/**
	 * Estimate of the memory usage of this data structure. This can be expected to be within 1% of
	 * the true memory usage in common usage scenarios.
	 * If exact measures are needed, we recommend using dedicated libraries
	 * such as ehcache-sizeofengine.
	 *
	 * In adversarial cases, this estimate may be 10x the actual memory usage. For example, if
	 * you insert a single random value in a bitmap, then over a 100 bytes may be used by the JVM
	 * whereas this function may return an estimate of 32 bytes.
	 *
	 * The same will be true in the "sparse" scenario where you have a small set of
	 * random-looking integers spanning a wide range of values.
	 *
	 * These are considered adversarial cases because, as a general rule,
	 * if your data looks like a set
	 * of random integers, Roaring bitmaps are probably not the right data structure.
	 *
	 * Note that you can serialize your Roaring Bitmaps to disk and then construct
	 * ImmutableRoaringBitmap instances from a ByteBuffer. In such cases, the Java heap
	 * usage will be significantly less than
	 * what is reported.
	 *
	 * If your main goal is to compress arrays of integers, there are other libraries
	 * that are maybe more appropriate
	 * such as JavaFastPFOR.
	 *
	 * Note, however, that in general, random integers (as produced by random number
	 * generators or hash functions) are not compressible.
	 * Trying to compress random data is an adversarial use case.
	 *
	 * For array-compression alternatives see [JavaFastPFOR](https://github.com/lemire/JavaFastPFOR).
	 *
	 * @return estimated memory usage.
	 */
	@Override
	public int getSizeInBytes() {
		return (int) getLongSizeInBytes();
	}

	/**
	 * Estimate of the memory usage of this data structure. This can be expected to be within 1% of
	 * the true memory usage in common usage scenarios.
	 * If exact measures are needed, we recommend using dedicated libraries
	 * such as ehcache-sizeofengine.
	 *
	 * In adversarial cases, this estimate may be 10x the actual memory usage. For example, if
	 * you insert a single random value in a bitmap, then over a 100 bytes may be used by the JVM
	 * whereas this function may return an estimate of 32 bytes.
	 *
	 * The same will be true in the "sparse" scenario where you have a small set of
	 * random-looking integers spanning a wide range of values.
	 *
	 * These are considered adversarial cases because, as a general rule,
	 * if your data looks like a set
	 * of random integers, Roaring bitmaps are probably not the right data structure.
	 *
	 * Note that you can serialize your Roaring Bitmaps to disk and then construct
	 * ImmutableRoaringBitmap instances from a ByteBuffer. In such cases, the Java heap
	 * usage will be significantly less than
	 * what is reported.
	 *
	 * If your main goal is to compress arrays of integers, there are other libraries
	 * that are maybe more appropriate
	 * such as JavaFastPFOR.
	 *
	 * Note, however, that in general, random integers (as produced by random number
	 * generators or hash functions) are not compressible.
	 * Trying to compress random data is an adversarial use case.
	 *
	 * For array-compression alternatives see [JavaFastPFOR](https://github.com/lemire/JavaFastPFOR).
	 *
	 * @return estimated memory usage.
	 */
	@Override
	public long getLongSizeInBytes() {
		long size = 8;
		for (int i = 0; i < this.highLowContainer.size(); i++) {
			final Container c = this.highLowContainer.getContainerAtIndex(i);
			size += 2 + c.getSizeInBytes();
		}
		return size;
	}

	/**
	 * Computes the **actual heap footprint** of this bitmap: its own object, the {@link RoaringArray}
	 * backbone with its `keys` / `values` arrays, the parallel {@link #shared} flags, and every container
	 * with its backing array measured at that array's allocated length.
	 *
	 * Prefer this over {@link #getLongSizeInBytes()} whenever the answer is reported to anyone. That method
	 * is an *estimate of the payload*, derived from cardinality and carrying no headers of any kind; its own
	 * documentation warns it can be 10x out, and the true worst case is worse than that. Because no
	 * container ever trims its backing array on removal, a bitmap grown large and then emptied reports a
	 * payload figure two orders of magnitude below the heap it is actually holding. This method reads the
	 * allocated lengths instead, which nothing outside this package can see.
	 *
	 * **Containers aliased with another bitmap are counted in full.** The copy-on-write sharing described in
	 * this class's documentation is almost always sharing with a *superseded version* of the same logical
	 * bitmap — the commit path merges via {@link #or(PersistentRoaringBitmap, PersistentRoaringBitmap)} and
	 * {@link #andNot(PersistentRoaringBitmap, PersistentRoaringBitmap)}, so a committed bitmap aliases its
	 * predecessor for every chunk the transaction did not touch. That predecessor is collected shortly
	 * afterwards, leaving this bitmap the sole owner, so excluding aliased containers would report a figure
	 * that is true for milliseconds and badly under-reports the steady state. The {@link #shared} flags could
	 * not support the other choice in any case: a flag is raised on aliasing and lowered only when *this*
	 * bitmap clones the container for its own write, never when the co-owner dies.
	 *
	 * Runs in `O(containers)` — no iteration over the contained values.
	 *
	 * **The walk tolerates a backbone a concurrent in-place writer has torn.** A bitmap mutated outside a
	 * transaction — every bitmap of an index a warm-up load builds — is written with plain stores: a removal
	 * that empties a chunk nulls the vacated last slot before lowering `size`, and an insertion that fills the
	 * backbone reallocates `values` before raising it. The heap walk behind `EntityCollection#describeIndex`
	 * reads that bitmap from a management thread with no happens-before edge to the writer, so it can hold a
	 * `size` whose last slot reads `null`, or one past the `values` array it reads. The array is therefore read
	 * once, the count is bounded by its length and a `null` slot is stepped over; on a consistent bitmap every
	 * slot below `size` is populated and `size` never exceeds the array, so the figure is unchanged.
	 *
	 * @param layout the running VM's object layout; this module depends on nothing but `jsr305` and so
	 *               cannot detect it for itself
	 * @return the bitmap's heap footprint in bytes, including alignment padding
	 */
	public long getHeapSizeInBytes(@Nonnull final HeapLayout layout) {
		// this object: the highLowContainer and shared references, and the lent flag
		long size = layout.sizeOfObject(2L * layout.referenceSize() + 1L);
		// the RoaringArray: its keys/values references, the `size` counter and the `frozen` flag
		size += layout.sizeOfObject(2L * layout.referenceSize() + Integer.BYTES + 1L);
		// the backbone arrays at their allocated lengths - `keys` and `values` grow together, while
		// `shared` covers the live size but can have different capacity, so each length is read.
		// `values` is read ONCE, so the containers below come from the very array charged here
		final Container[] theValues = this.highLowContainer.values;
		size += layout.sizeOfArray(this.highLowContainer.keys.length, Character.BYTES);
		size += layout.sizeOfArray(theValues.length, layout.referenceSize());
		size += layout.sizeOfArray(this.shared.length, 1);
		// bounded by the array just read: a torn reader can see a count raised past it - see the javadoc
		final int containers = Math.min(this.highLowContainer.size(), theValues.length);
		for (int i = 0; i < containers; i++) {
			final Container container = theValues[i];
			// a slot the count admits but whose container a concurrent removal has already nulled
			if (container != null) {
				size += container.getHeapSizeInBytes(layout);
			}
		}
		return size;
	}

	/**
	 * Checks whether the bitmap is empty.
	 *
	 * @return true if this bitmap contains no set bit
	 */
	@Override
	public boolean isEmpty() {
		return this.highLowContainer.size() == 0;
	}

	/**
	 * Create a new Roaring bitmap containing at most maxcardinality integers.
	 *
	 * @param maxcardinality maximal cardinality
	 * @return a new bitmap with cardinality no more than maxcardinality
	 */
	@Nonnull
	@Override
	public PersistentRoaringBitmap limit(int maxcardinality) {
		PersistentRoaringBitmap answer = new PersistentRoaringBitmap();
		int currentcardinality = 0;
		for (int i = 0;
		     (currentcardinality < maxcardinality) && (i < this.highLowContainer.size());
		     i++) {
			Container c = this.highLowContainer.getContainerAtIndex(i);
			if ((long) c.getCardinality() + currentcardinality <= maxcardinality) {
				answer.highLowContainer.appendCopy(this.highLowContainer, i);
				currentcardinality += c.getCardinality();
			} else {
				int leftover = maxcardinality - currentcardinality;
				Container limited = c.limit(leftover);
				answer.highLowContainer.append(this.highLowContainer.getKeyAtIndex(i), limited);
				break;
			}
		}
		answer.sealOwned();
		return answer;
	}

	/**
	 * Rank as an `int`; see {@link #rankLong(int)} for the exact (unsigned) count.
	 */
	@Override
	public int rank(int x) {
		return (int) rankLong(x);
	}

	/**
	 * Rank returns the number of integers that are smaller or equal to x (Rank(infinity) would be
	 * GetCardinality()).  If you provide the smallest value as a parameter, this function will
	 * return 1. If provide a value smaller than the smallest value, it will return 0.
	 *
	 * See [Ranking in statistics](https://en.wikipedia.org/wiki/Ranking#Ranking_in_statistics)
	 * for the underlying definition.
	 *
	 * @param x upper limit
	 * @return the rank
	 */
	@Override
	public long rankLong(int x) {
		long size = 0;
		char xhigh = Util.highbits(x);

		for (int i = 0; i < this.highLowContainer.size(); i++) {
			char key = this.highLowContainer.getKeyAtIndex(i);
			if (key < xhigh) {
				size += this.highLowContainer.getContainerAtIndex(i).getCardinality();
			} else if (key == xhigh) {
				return size + this.highLowContainer.getContainerAtIndex(i).rank(Util.lowbits(x));
			} else {
				break;
			}
		}
		return size;
	}

	/**
	 * Counts set values in the unsigned range `[start, end)`.
	 *
	 * @param start inclusive lower bound (unsigned)
	 * @param end   exclusive upper bound (unsigned)
	 * @return number of set values in the range, or 0 when `end <= start`
	 */
	@Override
	public long rangeCardinality(long start, long end) {
		if (Long.compareUnsigned(start, end) >= 0) {
			return 0;
		}
		long size = 0;
		int startIndex = this.highLowContainer.getIndex(Util.highbits(start));
		if (startIndex < 0) {
			startIndex = -startIndex - 1;
		} else {
			int inContainerStart = (Util.lowbits(start));
			if (inContainerStart != 0) {
				size -=
					this.highLowContainer
						.getContainerAtIndex(startIndex)
						.rank((char) (inContainerStart - 1));
			}
		}
		char xhigh = Util.highbits(end - 1);
		for (int i = startIndex; i < this.highLowContainer.size(); i++) {
			char key = this.highLowContainer.getKeyAtIndex(i);
			if (key < xhigh) {
				size += this.highLowContainer.getContainerAtIndex(i).getCardinality();
			} else if (key == xhigh) {
				return size
					+ this.highLowContainer.getContainerAtIndex(i).rank(Util.lowbits((int) (end - 1)));
			} else {
				break;
			}
		}
		return size;
	}

	/**
	 * Return the jth value stored in this bitmap. The provided value
	 * needs to be smaller than the cardinality otherwise an
	 * IllegalArgumentException
	 * exception is thrown.  The smallest value is at index 0.
	 * Note that this function differs in convention from the rank function which
	 * returns 1 when ranking the smallest value.
	 *
	 * See [Selection algorithm](https://en.wikipedia.org/wiki/Selection_algorithm) for background.
	 *
	 * @param j index of the value
	 * @return the value
	 */
	@Override
	public int select(int j) {
		long leftover = Util.toUnsignedLong(j);
		for (int i = 0; i < this.highLowContainer.size(); i++) {
			Container c = this.highLowContainer.getContainerAtIndex(i);
			int thiscard = c.getCardinality();
			if (thiscard > leftover) {
				int keycontrib = this.highLowContainer.getKeyAtIndex(i) << 16;
				int lowcontrib = (c.select((int) leftover));
				return lowcontrib + keycontrib;
			}
			leftover -= thiscard;
		}
		throw new IllegalArgumentException(
			"You are trying to select the "
				+ j
				+ "th value when the cardinality is "
				+ this.getCardinality()
				+ ".");
	}

	/**
	 * {@inheritDoc}
	 *
	 * The sign is the high bit of the first and last container keys, so those keys decide `SORTED` without
	 * reading a container.
	 */
	@Nonnull
	@Override
	public IntStream stream() {
		int characteristics = Spliterator.ORDERED | Spliterator.DISTINCT | Spliterator.SIZED;
		if (highKeysShareSign()) {
			characteristics |= Spliterator.SORTED;
		}
		final Spliterator.OfInt spliterator =
			Spliterators.spliterator(
				new ImmutableBitmapDataProvider.RoaringOfInt(getIntIterator()), getLongCardinality(), characteristics);
		return StreamSupport.intStream(spliterator, false);
	}

	/**
	 * Tells whether unsigned ascending order is also signed ascending order: the bitmap is empty, or its
	 * first and last keys have the same high bit. Keys at or above `0x8000` hold negative ints.
	 */
	private boolean highKeysShareSign() {
		final int size = this.highLowContainer.size();
		if (size == 0) {
			return true;
		}
		final char firstKey = this.highLowContainer.getKeyAtIndex(0);
		final char lastKey = this.highLowContainer.getKeyAtIndex(size - 1);
		return (firstKey < 0x8000) == (lastKey < 0x8000);
	}

	/**
	 * @return the smallest value in unsigned order
	 * @throws java.util.NoSuchElementException if the bitmap is empty
	 */
	@Override
	public int first() {
		return this.highLowContainer.first();
	}

	/**
	 * @return the largest value in unsigned order
	 * @throws java.util.NoSuchElementException if the bitmap is empty
	 */
	@Override
	public int last() {
		return this.highLowContainer.last();
	}

	/**
	 * @return the smallest value in signed order (negative values, stored in the top chunks, sort
	 * first)
	 * @throws java.util.NoSuchElementException if the bitmap is empty
	 */
	@Override
	public int firstSigned() {
		return this.highLowContainer.firstSigned();
	}

	/**
	 * @return the largest value in signed order
	 * @throws java.util.NoSuchElementException if the bitmap is empty
	 */
	@Override
	public int lastSigned() {
		return this.highLowContainer.lastSigned();
	}

	/**
	 * @param fromValue inclusive lower bound (unsigned)
	 * @return the smallest present value at or above `fromValue` as an unsigned `long`, or `-1L` if
	 * none exists
	 */
	@Override
	public long nextValue(int fromValue) {
		char key = Util.highbits(fromValue);
		int containerIndex = this.highLowContainer.advanceUntil(key, -1);
		long nextSetBit = -1L;
		while (containerIndex < this.highLowContainer.size() && nextSetBit == -1L) {
			char containerKey = this.highLowContainer.getKeyAtIndex(containerIndex);
			Container container = this.highLowContainer.getContainerAtIndex(containerIndex);
			int bit =
				(containerKey - key > 0
					? container.first()
					: container.nextValue(Util.lowbits(fromValue)));
			nextSetBit = bit == -1 ? -1L : Util.toUnsignedLong((containerKey << 16) | bit);
			++containerIndex;
		}
		assert nextSetBit <= 0xFFFFFFFFL;
		assert nextSetBit == -1L || nextSetBit >= Util.toUnsignedLong(fromValue);
		return nextSetBit;
	}

	/**
	 * @param fromValue inclusive upper bound (unsigned)
	 * @return the largest present value at or below `fromValue` as an unsigned `long`, or `-1L` if
	 * none exists
	 */
	@Override
	public long previousValue(int fromValue) {
		if (isEmpty()) {
			return -1L;
		}
		char key = Util.highbits(fromValue);
		int containerIndex = this.highLowContainer.advanceUntil(key, -1);
		if (containerIndex == this.highLowContainer.size()) {
			return Util.toUnsignedLong(last());
		}
		if (this.highLowContainer.getKeyAtIndex(containerIndex) > key) {
			// target absent, key of first container after target too high
			--containerIndex;
		}
		long prevSetBit = -1L;
		while (containerIndex != -1 && prevSetBit == -1L) {
			char containerKey = this.highLowContainer.getKeyAtIndex(containerIndex);
			Container container = this.highLowContainer.getContainerAtIndex(containerIndex);
			int bit =
				(containerKey < key
					? container.last()
					: container.previousValue(Util.lowbits(fromValue)));
			prevSetBit = bit == -1 ? -1L : Util.toUnsignedLong((containerKey << 16) | bit);
			--containerIndex;
		}
		assert prevSetBit <= 0xFFFFFFFFL;
		assert prevSetBit <= Util.toUnsignedLong(fromValue);
		return prevSetBit;
	}

	/**
	 * @param fromValue inclusive lower bound (unsigned)
	 * @return the smallest unset value at or above `fromValue` as an unsigned `long`, or `-1L` if the
	 * whole range up to 2^32 is full
	 */
	@Override
	public long nextAbsentValue(int fromValue) {
		// computeNextAbsentValue returns the just-past-the-end sentinel 2^32 when everything is set
		long nextAbsentBit = computeNextAbsentValue(fromValue);
		if (nextAbsentBit == 0x100000000L) {
			return -1L;
		}
		return nextAbsentBit;
	}

	/**
	 * @param fromValue inclusive upper bound (unsigned)
	 * @return the largest unset value at or below `fromValue` as an unsigned `long`, or `-1L` if none
	 * exists
	 */
	@Override
	public long previousAbsentValue(int fromValue) {
		long prevAbsentBit = computePreviousAbsentValue(fromValue);
		assert prevAbsentBit <= 0xFFFFFFFFL;
		assert prevAbsentBit <= Util.toUnsignedLong(fromValue);
		assert prevAbsentBit == -1L || !contains((int) prevAbsentBit);
		return prevAbsentBit;
	}

	/**
	 * Serialize this bitmap.
	 *
	 * See format specification at https://github.com/RoaringBitmap/RoaringFormatSpec
	 *
	 * Consider calling {@link #runOptimize} before serialization to improve compression.
	 *
	 * The current bitmap is not modified.
	 *
	 * There is a distinct and dedicated method to serialize to a ByteBuffer.
	 *
	 * Note: Java's data structures are in big endian format. Roaring serializes to a little endian
	 * format, so the bytes are flipped by the library during serialization to ensure that what is
	 * stored is in little endian---despite Java's big endianness. You can defeat this process by
	 * reflipping the bytes again in a custom DataOutput which could lead to serialized Roaring
	 * objects with an incorrect byte order.
	 *
	 * @param out the DataOutput stream
	 * @throws IOException Signals that an I/O exception has occurred.
	 */
	@Override
	public void serialize(@Nonnull final DataOutput out) throws IOException {
		this.highLowContainer.serialize(out);
	}

	/**
	 * Serializes this bitmap into the buffer in the little-endian Roaring format (the `ByteBuffer`
	 * counterpart of {@link #serialize(DataOutput)}). The current bitmap is not modified.
	 *
	 * @param buffer the target byte buffer, which must have enough remaining capacity
	 */
	@Override
	public void serialize(@Nonnull final ByteBuffer buffer) {
		this.highLowContainer.serialize(buffer);
	}

	/**
	 * Report the number of bytes required to serialize this bitmap. This is the number of bytes
	 * written out when using the serialize method. When using the writeExternal method, the count
	 * will be higher due to the overhead of Java serialization.
	 *
	 * @return the size in bytes
	 */
	@Override
	public int serializedSizeInBytes() {
		return this.highLowContainer.serializedSizeInBytes();
	}

	/**
	 * Return the set values as an array, if the cardinality is smaller than 2147483648.
	 * The integer values are in sorted order.
	 *
	 * @return array representing the set values.
	 */
	@Nonnull
	@Override
	public int[] toArray() {
		final int[] array = new int[this.getCardinality()];
		decodeInto(array);
		return array;
	}

	/**
	 * Writes the set values into the prefix of `target` in sorted (unsigned) order - the order of {@link #toArray()} -
	 * and returns how many it wrote. It is {@link #toArray()} for a caller that decodes many bitmaps one after another
	 * into one reused array instead of allocating a fresh array per bitmap; {@link #toArray()} itself fills through it,
	 * so the two share one fill loop.
	 *
	 * @param target the array to write to, at least {@link #getCardinality()} long; the values occupy its prefix and
	 *               the rest is left as it was
	 * @return how many values were written - the cardinality of this bitmap
	 * @throws ArrayIndexOutOfBoundsException when `target` is shorter than the cardinality
	 */
	public int decodeInto(@Nonnull int[] target) {
		int pos = 0, pos2 = 0;
		while (pos < this.highLowContainer.size()) {
			final int hs = this.highLowContainer.getKeyAtIndex(pos) << 16;
			Container c = this.highLowContainer.getContainerAtIndex(pos++);
			c.fillLeastSignificant16bits(target, pos2, hs);
			pos2 += c.getCardinality();
		}
		return pos2;
	}

	/**
	 * Returns the set values as an `int[]` sorted in **signed** ascending order (`Integer.compare`),
	 * i.e. negative values first, then non-negative ones.
	 *
	 * Unlike {@link #toArray()} — which yields unsigned order and therefore places negative values
	 * (which carry the high bit) at the tail — this method emits the two key ranges in signed order
	 * in a single fill pass. Because the container array is already sorted in unsigned key order and
	 * every container with key `>= 0x8000` (a negative value) forms a contiguous tail, the split point
	 * is located with a single {@link RoaringArray#advanceUntil(char, int)} and each value is written
	 * exactly once. There is no rotation step and no second array allocation on top of the result
	 * array — the previous caller-side fixup (toArray + arraycopy rotation) is no longer needed.
	 *
	 * The common no-negative case (the norm for positive record ids) takes an O(1) fast path: since
	 * container keys are unsigned-sorted, the bitmap holds a negative value iff the last container's
	 * key is `>= 0x8000`, and when none exist unsigned order already equals signed order, so this
	 * method delegates directly to {@link #toArray()} without locating a split point.
	 *
	 * @return array representing the set values in signed ascending order.
	 */
	@Nonnull
	public int[] toSignedArray() {
		final int containerCount = this.highLowContainer.size();
		// fast path: no negative values exist (last container key < 0x8000) — unsigned order already
		// equals signed order, so reuse the single-pass toArray() fill without locating a split point
		if (containerCount == 0
			|| this.highLowContainer.getKeyAtIndex(containerCount - 1) < (char) (1 << 15)) {
			return this.toArray();
		}
		// negatives present: allocate once and fill containers in signed order (negatives first),
		// each value written exactly once — no rotation, no second array
		final int[] array = new int[this.getCardinality()];
		final int firstNegative = this.highLowContainer.advanceUntil((char) (1 << 15), -1);
		int pos = 0;
		// negative values first: containers [firstNegative, containerCount)
		for (int i = firstNegative; i < containerCount; i++) {
			final int hs = this.highLowContainer.getKeyAtIndex(i) << 16;
			final Container c = this.highLowContainer.getContainerAtIndex(i);
			c.fillLeastSignificant16bits(array, pos, hs);
			pos += c.getCardinality();
		}
		// then non-negative values: containers [0, firstNegative)
		for (int i = 0; i < firstNegative; i++) {
			final int hs = this.highLowContainer.getKeyAtIndex(i) << 16;
			final Container c = this.highLowContainer.getContainerAtIndex(i);
			c.fillLeastSignificant16bits(array, pos, hs);
			pos += c.getCardinality();
		}
		return array;
	}

	/**
	 * Returns the number of containers in the bitmap.
	 *
	 * @return the number of containers
	 */
	@Override
	public int getContainerCount() {
		return this.highLowContainer.size();
	}

	/**
	 * Checks if the bitmap contains the range.
	 *
	 * @param minimum  the inclusive lower bound of the range
	 * @param supremum the exclusive upper bound of the range
	 * @return whether the bitmap contains the range
	 */
	public boolean contains(long minimum, long supremum) {
		rangeSanityCheck(minimum, supremum);
		if (supremum <= minimum) {
			return false;
		}
		char firstKey = Util.highbits(minimum);
		// At 2^32 the exclusive upper key is 65536, one past the final chunk.
		int lastKey = (int) (supremum >>> 16);
		int span = lastKey - firstKey;
		int len = this.highLowContainer.size;
		if (len < span) {
			return false;
		}
		int begin = this.highLowContainer.getIndex(firstKey);
		int end = lastKey == 1 << 16 ? len : this.highLowContainer.getIndex((char) lastKey);
		end = end < 0 ? -end - 1 : end;
		if (begin < 0 || end - begin != span) {
			return false;
		}
		int min = (char) minimum;
		int sup = (char) supremum;
		if (firstKey == lastKey) {
			return this.highLowContainer
				.getContainerAtIndex(begin)
				.contains(min, (supremum & 0xFFFF) == 0 ? 0x10000 : sup);
		}
		if (!this.highLowContainer.getContainerAtIndex(begin).contains(min, 1 << 16)) {
			return false;
		}
		if (sup != 0 && (end == len || this.highLowContainer.getKeyAtIndex(end) != lastKey
			|| !this.highLowContainer.getContainerAtIndex(end).contains(0, sup))) {
			return false;
		}
		for (int i = begin + 1; i < end; ++i) {
			if (this.highLowContainer.getContainerAtIndex(i).getCardinality() != 1 << 16) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Deserialize (retrieve) this bitmap. See format specification at
	 * https://github.com/RoaringBitmap/RoaringFormatSpec
	 *
	 * The current bitmap is overwritten.
	 *
	 * When deserializing from untrusted source, we recommend calling 'validate()'
	 * after deserialization to ensure that the result is a valid bitmap. Furthermore,
	 * we recommend using hashing to ensure that the bitmap has not been tampered with.
	 *
	 * @param in     the DataInput stream
	 * @param buffer The buffer gets overwritten with data during deserialization. You can pass a NULL
	 *               reference as a buffer. A buffer containing at least 8192 bytes might be ideal for
	 *               performance. It is recommended to reuse the buffer between calls to deserialize (in a
	 *               single-threaded context) for best performance.
	 * @throws IOException Signals that an I/O exception has occurred.
	 */
	public void deserialize(@Nonnull final DataInput in, @Nullable final byte[] buffer) throws IOException {
		unlend();
		try {
			this.highLowContainer.deserialize(in, buffer);
		} catch (InvalidRoaringFormat cookie) {
			throw cookie.toIOException(); // we convert it to an IOException
		} finally {
			this.shared = new boolean[this.highLowContainer.size()];
		}
	}

	/**
	 * Deserialize (retrieve) this bitmap.
	 * See format specification at https://github.com/RoaringBitmap/RoaringFormatSpec
	 *
	 * The current bitmap is overwritten.
	 *
	 * @param in the DataInput stream
	 * @throws IOException Signals that an I/O exception has occurred.
	 */
	public void deserialize(@Nonnull final DataInput in) throws IOException {
		unlend();
		try {
			this.highLowContainer.deserialize(in);
		} catch (InvalidRoaringFormat cookie) {
			throw cookie.toIOException(); // we convert it to an IOException
		} finally {
			this.shared = new boolean[this.highLowContainer.size()];
		}
	}

	/**
	 * Deserialize (retrieve) this bitmap.
	 * See format specification at https://github.com/RoaringBitmap/RoaringFormatSpec
	 *
	 * The current bitmap is overwritten.
	 *
	 * It is not necessary that limit() on the input ByteBuffer indicates the end of the serialized
	 * data.
	 *
	 * After loading this PersistentRoaringBitmap, you can advance to the rest of the data (if there
	 * is more) by setting bbf.position(bbf.position() + bitmap.serializedSizeInBytes());
	 *
	 * Note that the input ByteBuffer is effectively copied (with the slice operation) so you should
	 * expect the provided ByteBuffer to remain unchanged.
	 *
	 * @param bbf the byte buffer (can be mapped, direct, array backed etc.
	 * @throws IOException Signals that an I/O exception has occurred.
	 */
	public void deserialize(@Nonnull final ByteBuffer bbf) throws IOException {
		unlend();
		try {
			this.highLowContainer.deserialize(bbf);
		} catch (InvalidRoaringFormat cookie) {
			throw cookie.toIOException(); // we convert it to an IOException
		} finally {
			this.shared = new boolean[this.highLowContainer.size()];
		}
	}

	/**
	 * Returns true if the other bitmap has no more than tolerance bits
	 * differing from this bitmap. The other may be transformed into a bitmap equal
	 * to this bitmap in no more than tolerance bit flips if this method returns true.
	 *
	 * @param other     the bitmap to compare to
	 * @param tolerance the maximum number of bits that may differ
	 * @return true if the number of differing bits is smaller than tolerance
	 */
	public boolean isHammingSimilar(@Nonnull final PersistentRoaringBitmap other, int tolerance) {
		final int size1 = this.highLowContainer.size();
		final int size2 = other.highLowContainer.size();
		int pos1 = 0;
		int pos2 = 0;
		int budget = tolerance;
		while (budget >= 0 && pos1 < size1 && pos2 < size2) {
			final char key1 = this.highLowContainer.getKeyAtIndex(pos1);
			final char key2 = other.highLowContainer.getKeyAtIndex(pos2);
			Container left = this.highLowContainer.getContainerAtIndex(pos1);
			Container right = other.highLowContainer.getContainerAtIndex(pos2);
			if (key1 == key2) {
				budget -= left.xorCardinality(right);
				++pos1;
				++pos2;
			} else if (key1 < key2) {
				budget -= left.getCardinality();
				++pos1;
			} else {
				budget -= right.getCardinality();
				++pos2;
			}
		}
		while (budget >= 0 && pos1 < size1) {
			Container container = this.highLowContainer.getContainerAtIndex(pos1++);
			budget -= container.getCardinality();
		}
		while (budget >= 0 && pos2 < size2) {
			Container container = other.highLowContainer.getContainerAtIndex(pos2++);
			budget -= container.getCardinality();
		}
		return budget >= 0;
	}

	/**
	 * Add the value if it is not already present, otherwise remove it.
	 *
	 * @param x integer value
	 */
	public void flip(final int x) {
		unlend();
		final char hb = Util.highbits(x);
		final int i = this.highLowContainer.getIndex(hb);
		if (i >= 0) {
			copyIfShared(i);
			final Container c = this.highLowContainer.getContainerAtIndex(i).flip(Util.lowbits(x));
			if (!c.isEmpty()) {
				this.highLowContainer.setContainerAtIndex(i, c);
			} else {
				this.highLowContainer.removeAtIndex(i);
				sharedRemoveAt(i);
			}
		} else {
			final ArrayContainer newac = new ArrayContainer();
			this.highLowContainer.insertNewKeyValueAt(-i - 1, hb, newac.add(Util.lowbits(x)));
			sharedInsertAt(-i - 1);
		}
	}

	/**
	 * Modifies the current bitmap by complementing the bits in the given range, from rangeStart
	 * (inclusive) rangeEnd (exclusive).
	 *
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 */
	public void flip(final long rangeStart, final long rangeEnd) {
		unlend();
		rangeSanityCheck(rangeStart, rangeEnd);
		if (rangeStart >= rangeEnd) {
			return; // empty range
		}

		final int hbStart = (Util.highbits(rangeStart));
		final int lbStart = (Util.lowbits(rangeStart));
		final int hbLast = (Util.highbits(rangeEnd - 1));
		final int lbLast = (Util.lowbits(rangeEnd - 1));

		// this can be accelerated considerably
		for (int hb = hbStart; hb <= hbLast; ++hb) {
			// first container may contain partial range
			final int containerStart = (hb == hbStart) ? lbStart : 0;
			// last container may contain partial range
			final int containerLast = (hb == hbLast) ? lbLast : Util.maxLowBitAsInteger();
			final int i = this.highLowContainer.getIndex((char) hb);

			if (i >= 0) {
				copyIfShared(i);
				final Container c =
					this.highLowContainer.getContainerAtIndex(i).inot(containerStart, containerLast + 1);
				if (!c.isEmpty()) {
					this.highLowContainer.setContainerAtIndex(i, c);
				} else {
					this.highLowContainer.removeAtIndex(i);
					sharedRemoveAt(i);
				}
			} else {
				this.highLowContainer.insertNewKeyValueAt(
					-i - 1, (char) hb, Container.rangeOfOnes(containerStart, containerLast + 1));
				sharedInsertAt(-i - 1);
			}
		}
	}

	/**
	 * Modifies the current bitmap by complementing the bits in the given range, from rangeStart
	 * (inclusive) rangeEnd (exclusive).
	 *
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @deprecated use the version where longs specify the range
	 */
	@Deprecated
	public void flip(final int rangeStart, final int rangeEnd) {
		unlend();
		if (rangeStart >= 0) {
			flip(rangeStart, (long) rangeEnd);
		} else {
			// rangeStart being -ve and rangeEnd being positive is not expected)
			// so assume both -ve
			flip(rangeStart & 0xFFFFFFFFL, rangeEnd & 0xFFFFFFFFL);
		}
	}

	/**
	 * Returns true if the bitmap's cardinality exceeds the threshold.
	 *
	 * @param threshold threshold
	 * @return true if the cardinality exceeds the threshold.
	 */
	public boolean cardinalityExceeds(long threshold) {
		long size = 0;
		for (int i = 0; i < this.highLowContainer.size(); i++) {
			size += this.highLowContainer.getContainerAtIndex(i).getCardinality();
			if (size > threshold) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Consume presence information for all values in the range [start, start + length).
	 *
	 * @param uStart Lower bound of values to consume.
	 * @param length Maximum number of values to consume.
	 * @param rrc    Code to be executed for each present or absent value.
	 */
	public void forAllInRange(int uStart, int length, @Nonnull final RelativeRangeConsumer rrc) {
		if (length < 0) {
			throw new IllegalArgumentException("length must be >= 0 but was " + length);
		} else if (length == 0) {
			// Nothing to do.
			return;
		}
		final char startHigh = Util.highbits(uStart);
		final long startL = Integer.toUnsignedLong(uStart);
		final long endInclusiveL = startL + (long) (length - 1);
		if (endInclusiveL > LongUtils.MAX_UNSIGNED_INT) {
			final long remainingLength = LongUtils.MAX_UNSIGNED_INT - startL + 1L;
			throw new IllegalArgumentException(
				"Cannot read past the end of the unsigned integer range. "
					+ remainingLength
					+ " values remaining; requested "
					+ length);
		}
		final int uEndInclusive = (int) endInclusiveL;
		final char endHigh = Util.highbits(uEndInclusive);
		int startIndex = this.highLowContainer.getContainerIndex(startHigh);
		startIndex = startIndex < 0 ? -startIndex - 1 : startIndex;

		int uFilledUntil = uStart;
		for (int containerIndex = startIndex;
		     containerIndex < this.highLowContainer.size();
		     containerIndex++) {
			if (Integer.compareUnsigned(uEndInclusive, uFilledUntil) < 0) {
				// We are done, no need to look at the next container.
				return;
			}
			final char containerKey = this.highLowContainer.getKeyAtIndex(containerIndex);
			final int uContainerStart = containerKey << 16;
			final int uContainerEndInclusive = uContainerStart + (BitmapContainer.MAX_CAPACITY - 1);
			if (endHigh < containerKey) {
				if (Integer.compareUnsigned(uFilledUntil, uContainerStart) < 0) {
					// Fill missing values until end.
					final int fillFromRelative = uFilledUntil - uStart;
					// This should always result in a non-negative number, since unsigned
					// `uFilledUntil >= uStart`.
					assert (fillFromRelative >= 0);
					rrc.acceptAllAbsent(fillFromRelative, length);
				}
				return;
			}
			// Fill missing values until start of container.
			if (Integer.compareUnsigned(uFilledUntil, uContainerStart) < 0) {
				final int fillFromRelative = uFilledUntil - uStart;
				final int fillToRelative = uContainerStart - uStart;
				// These should always result in a non-negative number, since unsigned
				// `uFilledUntil >= uStart`.
				assert (fillFromRelative >= 0);
				assert (fillToRelative >= 0);
				rrc.acceptAllAbsent(fillFromRelative, fillToRelative);
				uFilledUntil = uContainerStart;
			}
			// Inspect Container
			Container container = this.highLowContainer.getContainerAtIndex(containerIndex);
			final int containerRangeStartOffset = uFilledUntil - uStart;
			// These should always result in a non-negative number, since unsigned
			// `uFilledUntil >= uStart`.
			assert (containerRangeStartOffset >= 0);

			final boolean startInContainer = Integer.compareUnsigned(uContainerStart, uStart) < 0;
			final boolean endInContainer =
				Integer.compareUnsigned(uEndInclusive, uContainerEndInclusive) < 0;

			if (startInContainer && endInContainer) {
				// Only the range is entirely within this container.
				final char containerRangeStart = LongUtils.lowPart(uStart);
				final int uEndExclusive = uEndInclusive + 1;
				// This block should only be entered when this addition is legal.
				assert (Integer.compareUnsigned(uEndInclusive, uEndExclusive) < 0);
				final char containerRangeEnd = LongUtils.lowPart(uEndExclusive);
				container.forAllInRange(containerRangeStart, containerRangeEnd, rrc);
				return;
			} else if (startInContainer) { //  && !endInContainer
				// Range begins within the container.
				final char containerRangeStart = LongUtils.lowPart(uStart);
				container.forAllFrom(containerRangeStart, rrc);
				final int numValuesAdded = BitmapContainer.MAX_CAPACITY - (int) containerRangeStart;
				// Must be non-negative, since both are basically char-sized values.
				assert (numValuesAdded >= 0);
				final int uOldFilledUntil = uFilledUntil;
				uFilledUntil += numValuesAdded;
				if (Integer.compareUnsigned(uFilledUntil, uOldFilledUntil) < 0) {
					// Wrapped the fill counter, so we must have completed the filling.
					return;
				}
			} else if (endInContainer) { // && !startInContainer
				// Range ends within the container.
				final int uEndExclusive = uEndInclusive + 1;
				// This block should only be entered when this addition is legal.
				assert (Integer.compareUnsigned(uEndInclusive, uEndExclusive) < 0);
				final char containerRangeEnd = LongUtils.lowPart(uEndExclusive);
				container.forAllUntil(containerRangeStartOffset, containerRangeEnd, rrc);
				return;
			} else {
				// The entire container is within range.
				container.forAll(containerRangeStartOffset, rrc);
				final int uOldFilledUntil = uFilledUntil;
				uFilledUntil += BitmapContainer.MAX_CAPACITY;
				if (Integer.compareUnsigned(uFilledUntil, uOldFilledUntil) < 0) {
					// Wrapped the fill counter, so we must have completed the filling.
					return;
				}
			}
		}
		// No more containers, but there may be missing values in between.
		if (Integer.compareUnsigned(uFilledUntil, uEndInclusive) <= 0) {
			final int fillFromRelative = uFilledUntil - uStart;
			// These should always result in a non-negative number, since unsigned
			// `uFilledUntil >= uStart`.
			assert (fillFromRelative >= 0);
			rrc.acceptAllAbsent(fillFromRelative, length);
		}
	}

	/**
	 * Consume each value present in the range [start, start + length).
	 *
	 * @param start  Lower bound of values to consume.
	 * @param length Maximum number of values to consume.
	 * @param ic     Code to be executed for each present value.
	 */
	public void forEachInRange(int start, int length, @Nonnull final IntConsumer ic) {
		forAllInRange(start, length, new IntConsumerRelativeRangeAdapter(start, ic));
	}

	/**
	 * Return a low-level container pointer that can be used to access the underlying data structure.
	 *
	 * @return container pointer
	 */
	@Nonnull
	public ContainerPointer getContainerPointer() {
		return this.highLowContainer.getContainerPointer();
	}

	/**
	 * Compute the hash code of this bitmap.
	 *
	 * Equal bitmaps have the same hash code, whether or not their runs are compressed. The value may
	 * change from one release to the next.
	 *
	 * @return the hash code
	 */
	// highLowContainer is mutable by design (COW container array); hashing it here is intentional
	@SuppressWarnings("NonFinalFieldReferencedInHashCode")
	@Override
	public int hashCode() {
		return this.highLowContainer.hashCode();
	}

	/**
	 * Two bitmaps are equal iff they hold the same set of values, independent of container encoding
	 * (a run-compressed bitmap can equal a non-compressed one). Note that {@link #hashCode()} is
	 * deliberately *not* encoding-independent — see its contract caveat.
	 */
	// highLowContainer is mutable by design (COW container array); comparing it here is intentional
	@SuppressWarnings("NonFinalFieldReferenceInEquals")
	@Override
	public boolean equals(@Nullable final Object o) {
		if (o instanceof PersistentRoaringBitmap srb) {
			return srb.highLowContainer.equals(this.highLowContainer);
		}
		return false;
	}

	/**
	 * Shallow clone, COW at two levels. Containers are shared by reference: both sides mark
	 * everything as shared, so the first mutator on either side clones only the affected container
	 * (see {@link #shared}). The `keys[]`/`values[]` backing arrays of {@link #highLowContainer} are
	 * themselves shared too: both sides' `RoaringArray` are marked {@code frozen}, so the arrays are
	 * only copied on the first structural write (`RoaringArray.defrost()`). The clone takes O(containers)
	 * time to allocate and fill its flag array, without copying any container or the key/value arrays.
	 */
	// COW clone deliberately builds an independent copy with shared-flag bookkeeping, not super.clone()
	@SuppressWarnings("CloneDoesntCallSuperClone")
	@Nonnull
	@Override
	public PersistentRoaringBitmap clone() {
		final int size = this.highLowContainer.size();
		// Array-level COW: share keys[]/values[] instead of copying them; freeze both sides so the
		// first structural write (append/insert/remove/resize/...) defrosts into a private copy.
		this.highLowContainer.frozen = true;
		final RoaringArray clonedArray =
			new RoaringArray(this.highLowContainer.keys, this.highLowContainer.values, size);
		clonedArray.frozen = true;

		// Lend through one field; only the private clone's flags are filled.
		this.lent = true;
		final boolean[] cloneShared = new boolean[size];
		Arrays.fill(cloneShared, true);

		return new PersistentRoaringBitmap(clonedArray, cloneShared);
	}

	/**
	 * A string describing the bitmap.
	 *
	 * @return the string
	 */
	@Nonnull
	@Override
	public String toString() {
		final StringBuilder answer = new StringBuilder("{}".length() + "-123456789,".length() * 256);
		final IntIterator i = this.getIntIterator();
		answer.append('{');
		if (i.hasNext()) {
			answer.append(i.next() & 0xFFFFFFFFL);
		}
		while (i.hasNext()) {
			answer.append(',');
			// to avoid using too much memory, we limit the size
			if (answer.length() > 0x80000) {
				answer.append('.').append('.').append('.');
				break;
			}
			answer.append(i.next() & 0xFFFFFFFFL);
		}
		answer.append('}');
		return answer.toString();
	}

	/**
	 * Check whether this bitmap has had its runs compressed.
	 *
	 * @return whether this bitmap has run compression
	 */
	public boolean hasRunCompression() {
		for (int i = 0; i < this.highLowContainer.size(); i++) {
			Container c = this.highLowContainer.getContainerAtIndex(i);
			if (c instanceof RunContainer) {
				return true;
			}
		}
		return false;
	}

	/**
	 * iterate over the positions of the true values.
	 *
	 * @return the iterator
	 */
	@Nonnull
	@Override
	public Iterator<Integer> iterator() {
		return new Iterator<Integer>() {
			private int hs = 0;

			private CharIterator iter;

			private int pos = 0;

			private int x;

			@Override
			public boolean hasNext() {
				return this.pos < PersistentRoaringBitmap.this.highLowContainer.size();
			}

			@Nonnull
			@Override
			public Integer next() {
				this.x = this.iter.nextAsInt() | this.hs;
				if (!this.iter.hasNext()) {
					++this.pos;
					init();
				}
				return this.x;
			}

			@Override
			public void remove() {
				// todo: implement
				throw new UnsupportedOperationException();
			}

			@Nonnull
			private Iterator<Integer> init() {
				if (this.pos < PersistentRoaringBitmap.this.highLowContainer.size()) {
					this.iter = PersistentRoaringBitmap.this.highLowContainer.getContainerAtIndex(this.pos)
						.getCharIterator();
					this.hs = PersistentRoaringBitmap.this.highLowContainer.getKeyAtIndex(this.pos) << 16;
				}
				return this;
			}
		}.init();
	}

	/**
	 * In-place bitwise OR (union) operation. The current bitmap is modified.
	 *
	 * Chunks that exist only in `x2` are borrowed into this bitmap by structural sharing rather than
	 * copied; the receiver flags the borrowed slots and sets `x2.lent`, so a later mutation on either
	 * side clones the affected container on demand. No operand flag array is changed.
	 *
	 * @param x2 other bitmap
	 */
	public void or(@Nonnull final PersistentRoaringBitmap x2) {
		unlend();
		if (this == x2) {
			return;
		}
		int pos1 = 0, pos2 = 0;
		final int length1 = this.highLowContainer.size();
		final int length2 = x2.highLowContainer.size();
		main:
		if (pos1 < length1 && pos2 < length2) {
			char s1 = this.highLowContainer.getKeyAtIndex(pos1);
			char s2 = x2.highLowContainer.getKeyAtIndex(pos2);

			while (true) {
				if (s1 == s2) {
					copyIfShared(pos1);
					this.highLowContainer.setContainerAtIndex(
						pos1,
						this.highLowContainer
							.getContainerAtIndex(pos1)
							.ior(x2.highLowContainer.getContainerAtIndex(pos2))
					);
					pos1++;
					pos2++;
					if ((pos1 == length1) || (pos2 == length2)) {
						break main;
					}
					s1 = this.highLowContainer.getKeyAtIndex(pos1);
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				} else if (s1 < s2) {
					// gallop: a source arriving in ascending parts would otherwise scan every receiver key
					pos1 = this.highLowContainer.advanceUntil(s2, pos1);
					if (pos1 == length1) {
						break main;
					}
					s1 = this.highLowContainer.getKeyAtIndex(pos1);
				} else {
					// source-only chunk: bulk-merge the remaining suffix in one pass (inserting per
					// key here would be quadratic when the operands' keys are interleaved)
					mergeBulk(x2, pos1, pos1, pos2, MERGE_OR);
					return;
				}
			}
		}
		if (pos1 == length1) {
			appendTailWithSharing(x2, pos2, length2);
		}
	}

	/**
	 * Remove from the current bitmap all integers in [rangeStart,rangeEnd).
	 *
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 */
	public void remove(final long rangeStart, final long rangeEnd) {
		unlend();

		rangeSanityCheck(rangeStart, rangeEnd);

		if (rangeStart >= rangeEnd) {
			return; // empty range
		}

		final int hbStart = (Util.highbits(rangeStart));
		final int lbStart = (Util.lowbits(rangeStart));
		final int hbLast = (Util.highbits(rangeEnd - 1));
		final int lbLast = (Util.lowbits(rangeEnd - 1));
		if (hbStart == hbLast) {
			final int i = this.highLowContainer.getIndex((char) hbStart);
			if (i < 0) {
				return;
			}
			copyIfShared(i);
			final Container c = this.highLowContainer.getContainerAtIndex(i).iremove(lbStart, lbLast + 1);
			if (!c.isEmpty()) {
				this.highLowContainer.setContainerAtIndex(i, c);
			} else {
				this.highLowContainer.removeAtIndex(i);
				sharedRemoveAt(i);
			}
			return;
		}
		int ifirst = this.highLowContainer.getIndex((char) hbStart);
		int ilast = this.highLowContainer.getIndex((char) hbLast);
		if (ifirst >= 0) {
			if (lbStart != 0) {
				copyIfShared(ifirst);
				final Container c =
					this.highLowContainer
						.getContainerAtIndex(ifirst)
						.iremove(lbStart, Util.maxLowBitAsInteger() + 1);
				if (!c.isEmpty()) {
					this.highLowContainer.setContainerAtIndex(ifirst, c);
					ifirst++;
				}
			}
		} else {
			ifirst = -ifirst - 1;
		}
		if (ilast >= 0) {
			if (lbLast != Util.maxLowBitAsInteger()) {
				copyIfShared(ilast);
				final Container c = this.highLowContainer.getContainerAtIndex(ilast).iremove(0, lbLast + 1);
				if (!c.isEmpty()) {
					this.highLowContainer.setContainerAtIndex(ilast, c);
				} else {
					ilast++;
				}
			} else {
				ilast++;
			}
		} else {
			ilast = -ilast - 1;
		}
		this.highLowContainer.removeIndexRange(ifirst, ilast);
		sharedRemoveRange(ifirst, ilast);
	}

	/**
	 * Remove from the current bitmap all integers in [rangeStart,rangeEnd).
	 *
	 * @param rangeStart inclusive beginning of range
	 * @param rangeEnd   exclusive ending of range
	 * @deprecated use the version where longs specify the range
	 */
	@Deprecated
	public void remove(final int rangeStart, final int rangeEnd) {
		unlend();
		if (rangeStart >= 0) {
			remove(rangeStart, (long) rangeEnd);
		}
		// rangeStart being -ve and rangeEnd being positive is not expected)
		// so assume both -ve
		remove(rangeStart & 0xFFFFFFFFL, rangeEnd & 0xFFFFFFFFL);
	}

	/**
	 * Remove run-length encoding even when it is more space efficient
	 *
	 * @return whether a change was applied
	 */
	public boolean removeRunCompression() {
		unlend();
		boolean answer = false;
		for (int i = 0; i < this.highLowContainer.size(); i++) {
			Container c = this.highLowContainer.getContainerAtIndex(i);
			if (c instanceof RunContainer) {
				Container newc = ((RunContainer) c).toBitmapOrArrayContainer(c.getCardinality());
				this.highLowContainer.setContainerAtIndex(i, newc);
				// the re-encoded chunk was allocated for this bitmap alone, so whatever co-ownership
				// the slot recorded belonged to the container just dropped from it
				clearSharedAt(i);
				answer = true;
			}
		}
		return answer;
	}

	/**
	 * Use a run-length encoding where it is more space efficient, and an array or bitmap
	 * encoding where it is not.
	 *
	 * Mutating a bitmap that contains run containers (for example with `add`,
	 * `remove`, `flip`, range additions or removals, or `limit`) does not always
	 * convert a run container back to an array or bitmap container when the runs stop being the
	 * most compact encoding. Such a container can then use more memory and serialized space than
	 * needed: in the worst case, the runs of one 65536-value chunk can take about 128 KiB where a
	 * bitmap container takes 8 KiB. Calling this method again after such mutations converts these
	 * containers back to their most compact encoding and recovers that space. Consider calling it
	 * before serializing a bitmap that was mutated since its last call.
	 *
	 * @return true if the bitmap contains at least one run container after the call
	 */
	public boolean runOptimize() {
		unlend();
		boolean answer = false;
		for (int i = 0; i < this.highLowContainer.size(); i++) {
			final Container previous = this.highLowContainer.getContainerAtIndex(i);
			final Container c = previous.runOptimize();
			if (c instanceof RunContainer) {
				answer = true;
			}
			this.highLowContainer.setContainerAtIndex(i, c);
			if (c != previous) {
				// re-encoding allocated a container for this bitmap alone, so the slot's co-ownership
				// record belonged to the container just dropped from it
				clearSharedAt(i);
			}
		}
		return answer;
	}

	/**
	 * Checks whether the parameter is a subset of this PersistentRoaringBitmap or not
	 *
	 * @param subset the potential subset
	 * @return true if the parameter is a subset of this PersistentRoaringBitmap
	 */
	public boolean contains(@Nonnull final PersistentRoaringBitmap subset) {
		final int length1 = this.highLowContainer.size;
		final int length2 = subset.highLowContainer.size;
		int pos1 = 0, pos2 = 0;
		while (pos1 < length1 && pos2 < length2) {
			final char s1 = this.highLowContainer.getKeyAtIndex(pos1);
			final char s2 = subset.highLowContainer.getKeyAtIndex(pos2);
			if (s1 == s2) {
				Container c1 = this.highLowContainer.getContainerAtIndex(pos1);
				Container c2 = subset.highLowContainer.getContainerAtIndex(pos2);
				if (!c1.contains(c2)) {
					return false;
				}
				++pos1;
				++pos2;
			} else if (s1 - s2 > 0) {
				return false;
			} else {
				pos1 = subset.highLowContainer.advanceUntil(s2, pos1);
			}
		}
		return pos2 == length2;
	}

	/**
	 * Creates a copy of the bitmap, limited to the values in the specified range,
	 * rangeStart (inclusive) and rangeEnd (exclusive).
	 *
	 * @param rangeStart inclusive
	 * @param rangeEnd   exclusive
	 * @return new bitmap
	 */
	@Nonnull
	public PersistentRoaringBitmap selectRange(final long rangeStart, final long rangeEnd) {
		final int hbStart = (Util.highbits(rangeStart));
		final int lbStart = (Util.lowbits(rangeStart));
		final int hbLast = (Util.highbits(rangeEnd - 1));
		final int lbLast = (Util.lowbits(rangeEnd - 1));
		PersistentRoaringBitmap answer = new PersistentRoaringBitmap();

		assert (rangeStart >= 0 && rangeEnd >= 0);

		if (rangeEnd <= rangeStart) {
			return answer;
		}

		if (hbStart == hbLast) {
			final int i = this.highLowContainer.getIndex((char) hbStart);
			if (i >= 0) {
				final Container c =
					this.highLowContainer
						.getContainerAtIndex(i)
						.remove(0, lbStart)
						.iremove(lbLast + 1, Util.maxLowBitAsInteger() + 1);
				if (!c.isEmpty()) {
					answer.highLowContainer.append((char) hbStart, c);
				}
			}
			answer.sealOwned();
			return answer;
		}
		int ifirst = this.highLowContainer.getIndex((char) hbStart);
		int ilast = this.highLowContainer.getIndex((char) hbLast);
		if (ifirst >= 0) {
			final Container c = this.highLowContainer.getContainerAtIndex(ifirst).remove(0, lbStart);
			if (!c.isEmpty()) {
				answer.highLowContainer.append((char) hbStart, c.clone());
			}
		}

		// revised to loop on ints
		for (int hb = hbStart + 1; hb <= hbLast - 1; ++hb) {
			final int i = this.highLowContainer.getIndex((char) hb);
			final int j = answer.highLowContainer.getIndex((char) hb);
			assert j < 0;

			if (i >= 0) {
				final Container c = this.highLowContainer.getContainerAtIndex(i);
				answer.highLowContainer.insertNewKeyValueAt(-j - 1, (char) hb, c.clone());
			}
		}

		if (ilast >= 0) {
			final Container c =
				this.highLowContainer
					.getContainerAtIndex(ilast)
					.remove(lbLast + 1, Util.maxLowBitAsInteger() + 1);
			if (!c.isEmpty()) {
				answer.highLowContainer.append((char) hbLast, c);
			}
		}
		answer.sealOwned();
		return answer;
	}

	/**
	 * Appends the container by reference (no clone) and grows the parallel `shared[]` to match; the
	 * new slot is left owned (`shared == false`), so the caller must not retain and mutate the passed
	 * container independently.
	 */
	@Override
	public void append(char key, @Nonnull final Container container) {
		unlend();
		this.highLowContainer.append(key, container);
		ensureSharedCapacity(this.highLowContainer.size());
	}

	/**
	 * {@link Externalizable} hook that writes the bitmap in the Roaring wire format (adds Java
	 * serialization framing over {@link #serialize(DataOutput)}).
	 */
	@Override
	public void writeExternal(ObjectOutput out) throws IOException {
		this.highLowContainer.writeExternal(out);
	}

	/**
	 * {@link Externalizable} hook that overwrites this bitmap from the wire and resets `shared[]` to
	 * a fresh all-owned array (deserialized containers are never shared).
	 */
	@Override
	public void readExternal(ObjectInput in) throws IOException {
		unlend();
		try {
			this.highLowContainer.readExternal(in);
		} finally {
			this.shared = new boolean[this.highLowContainer.size()];
		}
	}

	/**
	 * In-place bitwise XOR (symmetric difference) operation. The current bitmap is modified.
	 *
	 * Chunks that exist only in `x2` are borrowed into this bitmap by structural sharing rather than
	 * copied; the receiver flags the borrowed slots and sets `x2.lent`, so a later mutation on either
	 * side clones the affected container on demand. No operand flag array is changed.
	 *
	 * @param x2 other bitmap
	 */
	public void xor(@Nonnull final PersistentRoaringBitmap x2) {
		unlend();
		if (x2 == this) {
			clear();
			return;
		}
		int pos1 = 0, pos2 = 0;
		final int length1 = this.highLowContainer.size();
		final int length2 = x2.highLowContainer.size();

		main:
		if (pos1 < length1 && pos2 < length2) {
			char s1 = this.highLowContainer.getKeyAtIndex(pos1);
			char s2 = x2.highLowContainer.getKeyAtIndex(pos2);

			while (true) {
				if (s1 == s2) {
					copyIfShared(pos1);
					final Container c =
						this.highLowContainer
							.getContainerAtIndex(pos1)
							.ixor(x2.highLowContainer.getContainerAtIndex(pos2));
					if (!c.isEmpty()) {
						this.highLowContainer.setContainerAtIndex(pos1, c);
						pos1++;
					} else {
						// cancelled pair: bulk-merge the remaining suffix, dropping this emptied container
						// (removing per key here would be quadratic when the operands' keys are interleaved)
						mergeBulk(x2, pos1, pos1 + 1, pos2 + 1, MERGE_XOR);
						return;
					}
					pos2++;
					if ((pos1 == length1) || (pos2 == length2)) {
						break main;
					}
					s1 = this.highLowContainer.getKeyAtIndex(pos1);
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				} else if (s1 < s2) {
					// gallop: a source arriving in ascending parts would otherwise scan every receiver key
					pos1 = this.highLowContainer.advanceUntil(s2, pos1);
					if (pos1 == length1) {
						break main;
					}
					s1 = this.highLowContainer.getKeyAtIndex(pos1);
				} else {
					// source-only chunk: bulk-merge the remaining suffix in one pass (inserting per
					// key here would be quadratic when the operands' keys are interleaved)
					mergeBulk(x2, pos1, pos1, pos2, MERGE_XOR);
					return;
				}
			}
		}
		if (pos1 == length1) {
			appendTailWithSharing(x2, pos2, length2);
		}
	}

	/**
	 * In-place lazy union used by {@link FastAggregation}: like {@link #or(PersistentRoaringBitmap)
	 * or} but leaves overlapping containers denormalized (cardinalities not yet recomputed) so a long
	 * fold stays cheap. Chunks unique to `x2` are borrowed by structural sharing (copy-on-write).
	 *
	 * Run {@link #repairAfterLazy()} before using this bitmap, and do not pass an `x2` that was itself
	 * computed lazily.
	 *
	 * @param x2 other bitmap
	 */
	protected void lazyor(@Nonnull final PersistentRoaringBitmap x2) {
		unlend();
		if (this == x2) {
			return;
		}
		int pos1 = 0, pos2 = 0;
		final int length1 = this.highLowContainer.size();
		final int length2 = x2.highLowContainer.size();
		main:
		if (pos1 < length1 && pos2 < length2) {
			char s1 = this.highLowContainer.getKeyAtIndex(pos1);
			char s2 = x2.highLowContainer.getKeyAtIndex(pos2);

			while (true) {
				if (s1 == s2) {
					copyIfShared(pos1);
					this.highLowContainer.setContainerAtIndex(
						pos1,
						this.highLowContainer
							.getContainerAtIndex(pos1)
							.lazyIOR(x2.highLowContainer.getContainerAtIndex(pos2))
					);
					pos1++;
					pos2++;
					if ((pos1 == length1) || (pos2 == length2)) {
						break main;
					}
					s1 = this.highLowContainer.getKeyAtIndex(pos1);
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				} else if (s1 < s2) {
					// gallop: a source arriving in ascending parts would otherwise scan every receiver key
					pos1 = this.highLowContainer.advanceUntil(s2, pos1);
					if (pos1 == length1) {
						break main;
					}
					s1 = this.highLowContainer.getKeyAtIndex(pos1);
				} else {
					// source-only chunk: bulk-merge the remaining suffix in one pass (inserting per
					// key here would be quadratic when the operands' keys are interleaved)
					mergeBulk(x2, pos1, pos1, pos2, MERGE_LAZY_OR_KEEP_TYPE);
					return;
				}
			}
		}
		if (pos1 == length1) {
			appendTailWithSharing(x2, pos2, length2);
		}
	}

	/**
	 * Largest combined cardinality for which {@link #lazyUnionInto} keeps a lazy union of two sparse
	 * chunks sparse instead of promoting the accumulator to an 8 KiB {@link BitmapContainer}.
	 *
	 * CRoaring has carried the same branch since its beginning — `array_container_lazy_inplace_union`
	 * stays an array while `card(a) + card(b) <= ARRAY_LAZY_LOWERBOUND`, which is `1024` there — and the
	 * Java port carries it too, in {@link ArrayContainer#lazyor(ArrayContainer)} with the same `1024`; what
	 * kept it out of reach was this class's multi-way union, which promoted the accumulator to a
	 * {@link BitmapContainer} *before* merging and so never asked the container. **The bound here is
	 * deliberately lower** than the container's, because the two ports pay different prices for it: CRoaring's
	 * in-place union writes into a reallocated buffer, while {@link ArrayContainer#ior(ArrayContainer)} copies
	 * the accumulator's values (a `System.arraycopy` of the whole accumulator, or a fresh array when the
	 * capacity has to grow) on **every** fold. That copy makes an array-shaped fold quadratic in the
	 * number of inputs, and the bound is what caps the quadratic term.
	 *
	 * What it is weighed against is the bitmap path's **fixed** cost per key, which a small chunk pays in
	 * full: allocating and zeroing the 8 KiB word array, scattering the values into it, a 1024-word
	 * population count in `repairAfterLazy`, and a second 1024-word scan to extract the values back into
	 * the array container the result usually is anyway. Below the bound the array fold is cheaper than
	 * that fixed cost; above it the scatter amortises it and the promotion pays for itself.
	 *
	 * Held as a constant rather than inlined so that a benchmark can sweep it. The sweep, on 300 real
	 * multi-way unions replayed from a production e-commerce catalog and weighted by how often each input
	 * count occurs there, put 64 and 256 level on total union time (both about 1.25× over the forced
	 * promotion); 64 was chosen because it also wins the 17–64-input stratum (1.15× against 1.0×) and,
	 * on synthetic shapes, never drops below 0.75× of today, where 256 has 0.2–0.6× pockets on 16–64
	 * inputs of 4–16 values. The decision record carries the tables.
	 */
	static final int LAZY_ARRAY_UNION_BOUND = 64;

	/**
	 * In-place lazy union like {@link #lazyor(PersistentRoaringBitmap)}, except each overlapping
	 * container of this bitmap is promoted to a {@link BitmapContainer} — a denser accumulator that pays
	 * off when unioning many bitmaps. Chunks unique to `x2` are borrowed by structural sharing
	 * (copy-on-write).
	 *
	 * Small overlaps stay sparse instead: see {@link #lazyUnionInto} and
	 * {@link #LAZY_ARRAY_UNION_BOUND}.
	 *
	 * Run {@link #repairAfterLazy()} before using this bitmap, and do not pass an `x2` that was itself
	 * computed lazily.
	 *
	 * @param x2 other bitmap
	 */
	protected void naivelazyor(@Nonnull final PersistentRoaringBitmap x2) {
		unlend();
		naivelazyor(x2, true);
	}

	/**
	 * {@link #naivelazyor(PersistentRoaringBitmap)} with the sparse-accumulator policy under caller
	 * control.
	 *
	 * A fold whose input count is known and large passes `false`: every array-shaped fold copies the
	 * accumulator, so a union of thousands of one-value chunks would pay close to
	 * {@link #LAZY_ARRAY_UNION_BOUND} such copies per key before the bound promoted it anyway. A fold
	 * whose width is unknown (an iterator) passes `true` and lets the bound alone cap the cost.
	 *
	 * @param x2                other bitmap
	 * @param arrayUnionAllowed `false` to promote every overlapping chunk to a {@link BitmapContainer}
	 *                          immediately, as this method did before the sparse policy existed
	 */
	protected void naivelazyor(@Nonnull final PersistentRoaringBitmap x2, final boolean arrayUnionAllowed) {
		unlend();
		if (this == x2) {
			return;
		}
		int pos1 = 0, pos2 = 0;
		final int length1 = this.highLowContainer.size();
		final int length2 = x2.highLowContainer.size();
		main:
		if (pos1 < length1 && pos2 < length2) {
			char s1 = this.highLowContainer.getKeyAtIndex(pos1);
			char s2 = x2.highLowContainer.getKeyAtIndex(pos2);

			while (true) {
				if (s1 == s2) {
					// after copyIfShared the accumulator is owned outright, so `lazyUnionInto` is free to
					// merge into it in place
					copyIfShared(pos1);
					this.highLowContainer.setContainerAtIndex(
						pos1,
						lazyUnionInto(
							this.highLowContainer.getContainerAtIndex(pos1),
							false,
							x2.highLowContainer.getContainerAtIndex(pos2),
							arrayUnionAllowed
						)
					);
					pos1++;
					pos2++;
					if ((pos1 == length1) || (pos2 == length2)) {
						break main;
					}
					s1 = this.highLowContainer.getKeyAtIndex(pos1);
					s2 = x2.highLowContainer.getKeyAtIndex(pos2);
				} else if (s1 < s2) {
					// gallop: a source arriving in ascending parts would otherwise scan every receiver key
					pos1 = this.highLowContainer.advanceUntil(s2, pos1);
					if (pos1 == length1) {
						break main;
					}
					s1 = this.highLowContainer.getKeyAtIndex(pos1);
				} else {
					// source-only chunk: bulk-merge the remaining suffix in one pass (inserting per
					// key here would be quadratic when the operands' keys are interleaved)
					mergeBulk(x2, pos1, pos1, pos2, arrayUnionAllowed ? MERGE_LAZY_OR : MERGE_LAZY_OR_PROMOTE);
					return;
				}
			}
		}
		if (pos1 == length1) {
			appendTailWithSharing(x2, pos2, length2);
		}
	}

	/**
	 * Folds one chunk of a lazy union into the accumulator's chunk, choosing between the sparse and the
	 * dense accumulator shape.
	 *
	 * **The sparse case.** When both chunks are {@link ArrayContainer}s whose combined cardinality is at
	 * most {@link #LAZY_ARRAY_UNION_BOUND}, the two sorted value lists are merged and the result stays an
	 * {@link ArrayContainer} with a **known** cardinality — nothing is left lazy, so
	 * {@link ArrayContainer#repairAfterLazy()} has nothing to do and the union of a handful of small
	 * chunks never touches an 8 KiB word array at all. This is the branch CRoaring has and the Java port
	 * did not; see {@link #LAZY_ARRAY_UNION_BOUND} for the bound and why it is lower here.
	 *
	 * **The dense case**, i.e. everything else: the accumulator is promoted to a {@link BitmapContainer}
	 * and the incoming chunk is OR-ed into it lazily, leaving the cardinality as `-1` for
	 * {@link #repairAfterLazy()} to recompute. Once an accumulator has become a bitmap it can never match
	 * the sparse case again, so a fold promotes at most once per key.
	 *
	 * **Ownership.** Both shapes mutate the accumulator in place, so a co-owned one has to be cloned
	 * first — `accumulatorShared` says whether it is. In the dense case the clone is needed only for a
	 * {@link BitmapContainer}, since `toBitmapContainer()` returns `this` for that encoding alone and an
	 * array or run chunk allocates its bitmap anyway; cloning those first would allocate twice. The
	 * incoming chunk is only ever read.
	 *
	 * @param accumulator       the receiving bitmap's chunk for this key
	 * @param accumulatorShared `true` when `accumulator` is co-owned and must not be mutated in place
	 * @param incoming          the source bitmap's chunk for the same key; never mutated
	 * @param arrayUnionAllowed `false` to force the dense case, whatever the two cardinalities are
	 * @return the chunk to store under this key, which may be `accumulator` itself
	 */
	@Nonnull
	private static Container lazyUnionInto(
		@Nonnull final Container accumulator,
		final boolean accumulatorShared,
		@Nonnull final Container incoming,
		final boolean arrayUnionAllowed
	) {
		if (arrayUnionAllowed
			&& accumulator instanceof final ArrayContainer sparseAccumulator
			&& incoming instanceof final ArrayContainer sparseIncoming
			&& sparseAccumulator.getCardinality() + sparseIncoming.getCardinality() <= LAZY_ARRAY_UNION_BOUND) {
			// `ior` merges into the accumulator's own backing array and returns an ArrayContainer with a
			// known cardinality while the bound stays at or below ArrayContainer.DEFAULT_MAX_SIZE; past
			// that it promotes and repairs on its own, which is correct but no longer the point
			return (accumulatorShared ? sparseAccumulator.clone() : sparseAccumulator).ior(sparseIncoming);
		}
		// toBitmapContainer() hands back `this` only for a BitmapContainer, since no other shape can
		// return itself as one; array and run chunks already produce a freshly allocated bitmap for
		// lazyIOR to consume, so cloning those first would allocate twice
		final Container target = accumulatorShared && accumulator instanceof BitmapContainer
			? accumulator.clone()
			: accumulator;
		return target.toBitmapContainer().lazyIOR(incoming);
	}

	/**
	 * Normalizes every container after a lazy union, recomputing the cardinalities left stale by
	 * {@link #lazyor(PersistentRoaringBitmap)} / {@link #naivelazyor(PersistentRoaringBitmap)} and
	 * downgrading each container to its most compact encoding. Copy-on-write is honored: a shared
	 * container is cloned before it is repaired in place.
	 */
	protected void repairAfterLazy() {
		unlend();
		for (int k = 0; k < this.highLowContainer.size(); ++k) {
			copyIfShared(k);
			final Container c = this.highLowContainer.getContainerAtIndex(k);
			this.highLowContainer.setContainerAtIndex(k, c.repairAfterLazy());
		}
	}

	/**
	 * Returns the container at the given index. Package-private for testing structural sharing.
	 */
	@Nonnull
	Container getContainerAtIndex(int i) {
		return this.highLowContainer.getContainerAtIndex(i);
	}

	/**
	 * Returns the key at the given index. Package-private for testing.
	 */
	char getKeyAtIndex(int i) {
		return this.highLowContainer.getKeyAtIndex(i);
	}

	/**
	 * Returns the effective copy-on-write flag of a live slot.
	 */
	boolean isShared(int i) {
		return this.lent || this.shared[i];
	}

	/**
	 * Materializes pending lending before any owner mutation, leaving the spare flag tail false.
	 */
	private void unlend() {
		if (this.lent) {
			Arrays.fill(this.shared, 0, this.highLowContainer.size(), true);
			this.lent = false;
		}
	}

	/**
	 * Finishes a private all-owned builder by sizing its initially false flag array.
	 */
	void sealOwned() {
		ensureSharedCapacity(this.highLowContainer.size());
	}

	/**
	 * Grows `shared[]` to at least `minCapacity`. New slots default to false.
	 */
	private void ensureSharedCapacity(int minCapacity) {
		if (this.shared.length < minCapacity) {
			this.shared = Arrays.copyOf(this.shared, Math.max(minCapacity, this.shared.length << 1));
		}
	}

	/**
	 * If the container at index i is shared, clones it and marks it unshared.
	 * This is the COW guard -- must be called BEFORE any in-place mutation.
	 */
	private void copyIfShared(int i) {
		if (isShared(i)) {
			this.highLowContainer.setContainerAtIndex(
				i,
				this.highLowContainer.getContainerAtIndex(i).clone()
			);
			this.shared[i] = false;
		}
	}

	/**
	 * Drops the copy-on-write flag of slot `i`, i.e. records that this bitmap is now the sole owner of
	 * whatever container the slot holds. The owner has already materialized pending lending.
	 */
	private void clearSharedAt(final int i) {
		this.shared[i] = false;
	}

	/**
	 * After `highLowContainer.insertNewKeyValueAt(i, ...)` shifted arrays right,
	 * shifts the `shared[]` array right too. The newly inserted slot is marked unshared.
	 */
	private void sharedInsertAt(int i) {
		sharedInsertAt(i, false);
	}

	/**
	 * Shifts `shared[]` right to mirror an insertion at index `i`, marking the new slot `isShared`.
	 */
	private void sharedInsertAt(int i, boolean isShared) {
		final int size = this.highLowContainer.size(); // already incremented
		ensureSharedCapacity(size);
		System.arraycopy(this.shared, i, this.shared, i + 1, size - i - 1);
		this.shared[i] = isShared;
	}

	/**
	 * After `highLowContainer.removeAtIndex(i)` shifted arrays left,
	 * shifts the `shared[]` array left too.
	 */
	private void sharedRemoveAt(int i) {
		final int size = this.highLowContainer.size(); // already decremented
		System.arraycopy(this.shared, i + 1, this.shared, i, size - i);
		this.shared[size] = false;
	}

	/**
	 * After `highLowContainer.removeIndexRange(begin, end)` shifted arrays left,
	 * shifts the `shared[]` array left too.
	 */
	private void sharedRemoveRange(int begin, int end) {
		if (end <= begin) {
			return;
		}
		final int newSize = this.highLowContainer.size(); // already decremented
		System.arraycopy(this.shared, end, this.shared, begin, newSize - begin);
		Arrays.fill(this.shared, newSize, newSize + (end - begin), false);
	}

	/**
	 * Appends all remaining containers from x2 (from pos2 to length2) to this bitmap using
	 * structural sharing. Called after the main merge loop when this bitmap's keys are exhausted.
	 *
	 * @param x2      the source bitmap
	 * @param pos2    starting index in x2
	 * @param length2 ending index (exclusive) in x2
	 */
	private void appendTailWithSharing(@Nonnull final PersistentRoaringBitmap x2, int pos2, int length2) {
		if (pos2 >= length2) {
			return;
		}
		final int startSize = this.highLowContainer.size();
		this.highLowContainer.append(x2.highLowContainer, pos2, length2);
		final int newSize = this.highLowContainer.size();
		ensureSharedCapacity(newSize);
		Arrays.fill(this.shared, startSize, newSize, true);
		x2.lent = true;
	}

	/** Op selector for {@link #mergeBulk}: in-place union (or). */
	private static final int MERGE_OR = 0;
	/** Op selector for {@link #mergeBulk}: in-place symmetric difference (xor). */
	private static final int MERGE_XOR = 1;
	/**
	 * Op selector for {@link #mergeBulk}: in-place lazy union, leaving a small overlap of two sparse
	 * chunks sparse (see {@link #lazyUnionInto}).
	 */
	private static final int MERGE_LAZY_OR = 2;
	/**
	 * Op selector for {@link #mergeBulk}: in-place lazy union that promotes every overlap to a bitmap
	 * container, whatever the two cardinalities are. The wide-fold spelling of {@link #MERGE_LAZY_OR}.
	 */
	private static final int MERGE_LAZY_OR_PROMOTE = 3;
	/**
	 * Op selector for {@link #mergeBulk}: in-place lazy union that keeps the receiver container's own
	 * encoding, as {@link #lazyor} does.
	 */
	private static final int MERGE_LAZY_OR_KEEP_TYPE = 4;

	/**
	 * Finishes an in-place union / xor / lazy-union (selected by `op`) once the receiver's structure
	 * must change, merging the two operands' remaining suffixes into fresh backing arrays in a single
	 * pass. This replaces the per-key {@link RoaringArray#insertNewKeyValueAt} /
	 * {@link RoaringArray#removeAtIndex} shift, which is quadratic when the operands' keys are
	 * interleaved (the O(N^2) case fixed upstream in RoaringBitmap PR #840).
	 *
	 * The receiver's `[0, dst)` prefix is already final and is copied over verbatim (keys, container
	 * references and their {@link #shared} flags). `left` / `right` are the receiver / source scan
	 * positions of the first not-yet-merged entry. For a union `dst == left`; xor may pass
	 * `dst < left` at the entry point to drop the container it just emptied.
	 *
	 * Copy-on-write is preserved rather than upstream's clone-everything approach: a source-only chunk
	 * is borrowed by structural sharing, flagging the receiver slot and setting {@code x2.lent};
	 * a receiver-only chunk keeps its existing ownership flag; an overlapping chunk whose receiver
	 * container is shared is cloned before the in-place op, so its result is always owned. `x2` is not mutated apart from its {@link #lent} field.
	 *
	 * @param x2    the source bitmap being merged into this one
	 * @param dst   number of already-final leading entries copied over verbatim
	 * @param left  first not-yet-merged entry index in this receiver
	 * @param right first not-yet-merged entry index in `x2`
	 * @param op    one of {@link #MERGE_OR}, {@link #MERGE_XOR}, {@link #MERGE_LAZY_OR},
	 *              {@link #MERGE_LAZY_OR_PROMOTE}, {@link #MERGE_LAZY_OR_KEEP_TYPE}
	 */
	private void mergeBulk(
		@Nonnull final PersistentRoaringBitmap x2, final int dst, final int left, final int right,
		final int op
	) {
		final RoaringArray a1 = this.highLowContainer;
		final RoaringArray a2 = x2.highLowContainer;
		final int length1 = a1.size;
		final int length2 = a2.size;
		final char[] keys1 = a1.keys;
		final Container[] values1 = a1.values;
		final char[] keys2 = a2.keys;
		final Container[] values2 = a2.values;

		// exact result size for union / lazy-union, tight upper bound for xor (emptied overlaps drop)
		int distinct = 0;
		int l = left;
		int r = right;
		while (l < length1 && r < length2) {
			final char k1 = keys1[l];
			final char k2 = keys2[r];
			if (k1 < k2) {
				l++;
			} else if (k1 > k2) {
				r++;
			} else {
				l++;
				r++;
			}
			distinct++;
		}
		distinct += (length1 - l) + (length2 - r);
		final int total = dst + distinct;

		final char[] newKeys = new char[total];
		final Container[] newValues = new Container[total];
		final boolean[] newShared = new boolean[total];
		System.arraycopy(keys1, 0, newKeys, 0, dst);
		System.arraycopy(values1, 0, newValues, 0, dst);
		// Entry unlending has materialized the receiver's effective flags.
		System.arraycopy(this.shared, 0, newShared, 0, dst);

		int pos = dst;
		int i = left;
		int j = right;
		while (i < length1 && j < length2) {
			final char k1 = keys1[i];
			final char k2 = keys2[j];
			if (k1 < k2) {
				// receiver-only chunk: keep as-is, preserving its ownership flag
				newKeys[pos] = k1;
				newValues[pos] = values1[i];
				newShared[pos] = isShared(i);
				pos++;
				i++;
			} else if (k1 > k2) {
				// source-only chunk: flag the receiver slot and lend the source
				newKeys[pos] = k2;
				newValues[pos] = values2[j];
				newShared[pos] = true;
				x2.lent = true;
				pos++;
				j++;
			} else {
				// overlapping chunk: the receiver's container is mutated in place, so a co-owned one
				// has to be cloned first
				final Container base = values1[i];
				final boolean sharedBase = isShared(i);
				final Container c;
				if (op == MERGE_XOR) {
					c = (sharedBase ? base.clone() : base).ixor(values2[j]);
				} else if (op == MERGE_LAZY_OR || op == MERGE_LAZY_OR_PROMOTE) {
					// the same policy `naivelazyor` applies to the keys it walks itself - this is the
					// suffix of the very same fold, and a chunk must not be promoted here just because the
					// receiver ran out of keys first
					c = lazyUnionInto(base, sharedBase, values2[j], op == MERGE_LAZY_OR);
				} else if (op == MERGE_LAZY_OR_KEEP_TYPE) {
					c = (sharedBase ? base.clone() : base).lazyIOR(values2[j]);
				} else {
					c = (sharedBase ? base.clone() : base).ior(values2[j]);
				}
				if (op != MERGE_XOR || !c.isEmpty()) {
					newKeys[pos] = k1;
					newValues[pos] = c;
					newShared[pos] = false;
					pos++;
				}
				i++;
				j++;
			}
		}
		while (i < length1) {
			newKeys[pos] = keys1[i];
			newValues[pos] = values1[i];
			newShared[pos] = isShared(i);
			pos++;
			i++;
		}
		while (j < length2) {
			newKeys[pos] = keys2[j];
			newValues[pos] = values2[j];
			newShared[pos] = true;
			x2.lent = true;
			pos++;
			j++;
		}

		a1.adopt(newKeys, newValues, pos);
		this.shared = newShared;
	}

	/**
	 * Scans forward for the first unset value at or above `fromValue` (unsigned). Returns the
	 * past-the-end sentinel `2^32` (`0x100000000L`) when every value up to the maximum is set; the
	 * public {@link #nextAbsentValue(int)} translates that sentinel to `-1L`.
	 */
	private long computeNextAbsentValue(int fromValue) {
		char key = Util.highbits(fromValue);
		int containerIndex = this.highLowContainer.advanceUntil(key, -1);

		int size = this.highLowContainer.size();
		if (containerIndex == size) {
			return Util.toUnsignedLong(fromValue);
		}
		char containerKey = this.highLowContainer.getKeyAtIndex(containerIndex);
		if (containerKey != key) {
			return Util.toUnsignedLong(fromValue);
		}
		Container container = this.highLowContainer.getContainerAtIndex(containerIndex);
		int bit = container.nextAbsentValue(Util.lowbits(fromValue));
		while (true) {
			if (bit != 1 << 16) {
				return Util.toUnsignedLong((containerKey << 16) | bit);
			}
			assert container.last() == (1 << 16) - 1;
			if (containerIndex == size - 1) {
				return Util.toUnsignedLong(this.highLowContainer.last()) + 1;
			}

			containerIndex += 1;
			char nextContainerKey = this.highLowContainer.getKeyAtIndex(containerIndex);
			if (containerKey + 1 < nextContainerKey) {
				return Util.toUnsignedLong((containerKey + 1) << 16);
			}
			containerKey = nextContainerKey;
			container = this.highLowContainer.getContainerAtIndex(containerIndex);
			bit = container.nextAbsentValue((char) 0);
		}
	}

	/**
	 * Scans backward for the largest unset value at or below `fromValue` (unsigned), returning `-1L`
	 * when every value down to `0` is set.
	 */
	private long computePreviousAbsentValue(int fromValue) {
		char key = Util.highbits(fromValue);
		int containerIndex = this.highLowContainer.advanceUntil(key, -1);

		if (containerIndex == this.highLowContainer.size()) {
			return Util.toUnsignedLong(fromValue);
		}
		char containerKey = this.highLowContainer.getKeyAtIndex(containerIndex);
		if (containerKey != key) {
			return Util.toUnsignedLong(fromValue);
		}
		Container container = this.highLowContainer.getContainerAtIndex(containerIndex);
		int bit = container.previousAbsentValue(Util.lowbits(fromValue));

		while (true) {
			if (bit != -1) {
				return Util.toUnsignedLong((containerKey << 16) | bit);
			}
			assert container.first() == 0;
			if (containerIndex == 0) {
				return Util.toUnsignedLong(this.highLowContainer.first()) - 1;
			}

			containerIndex -= 1;
			char nextContainerKey = this.highLowContainer.getKeyAtIndex(containerIndex);
			if (nextContainerKey < containerKey - 1) {
				return Util.toUnsignedLong((containerKey << 16)) - 1;
			}
			containerKey = nextContainerKey;
			container = this.highLowContainer.getContainerAtIndex(containerIndex);
			bit = container.previousAbsentValue((char) ((1 << 16) - 1));
		}
	}

	/**
	 * Forward {@link PeekableIntIterator} over set values in ascending unsigned order. Container
	 * traversal begins at {@link #findStartingContainerIndex()} and wraps around, letting subclasses
	 * reorder the walk (e.g. signed order) without duplicating the iteration logic.
	 */
	private class RoaringIntIterator implements PeekableIntIterator {
		private final char startingContainerIndex;
		private int hs = 0;

		private PeekableCharIterator iter;

		private int pos = 0;

		public RoaringIntIterator() {
			this.startingContainerIndex = findStartingContainerIndex();
			nextContainer();
		}

		@Nonnull
		@Override
		public PeekableIntIterator clone() {
			try {
				RoaringIntIterator x = (RoaringIntIterator) super.clone();
				if (this.iter != null) {
					x.iter = this.iter.clone();
				}
				return x;
			} catch (CloneNotSupportedException e) {
				throw new IllegalStateException(e); // unreachable, this iterator implements Cloneable
			}
		}

		@Override
		public boolean hasNext() {
			return this.pos < PersistentRoaringBitmap.this.highLowContainer.size();
		}

		@Override
		public int next() {
			final int x = this.iter.nextAsInt() | this.hs;
			if (!this.iter.hasNext()) {
				++this.pos;
				nextContainer();
			}
			return x;
		}

		@Override
		public void advanceIfNeeded(int minval) {
			while (hasNext() && shouldAdvanceContainer(this.hs, minval)) {
				++this.pos;
				nextContainer();
			}
			if (hasNext() && ((this.hs >>> 16) == (minval >>> 16))) {
				this.iter.advanceIfNeeded(Util.lowbits(minval));
				if (!this.iter.hasNext()) {
					++this.pos;
					nextContainer();
				}
			}
		}

		@Override
		public int peekNext() {
			return (this.iter.peekNext()) | this.hs;
		}

		char findStartingContainerIndex() {
			return 0;
		}

		boolean shouldAdvanceContainer(final int hs, final int minval) {
			return (hs >>> 16) < (minval >>> 16);
		}

		private void nextContainer() {
			final int containerSize = PersistentRoaringBitmap.this.highLowContainer.size();
			if (this.pos < containerSize) {
				final int index = (this.pos + this.startingContainerIndex) % containerSize;
				this.iter = PersistentRoaringBitmap.this.highLowContainer.getContainerAtIndex(index).getCharIterator();
				this.hs = PersistentRoaringBitmap.this.highLowContainer.getKeyAtIndex(index) << 16;
			}
		}
	}

	/**
	 * Forward {@link PeekableIntRankIterator} over set values in ascending unsigned order. Each container is walked by
	 * its own {@link PeekableCharRankIterator}, which knows the rank inside the container; the values of the containers
	 * already left behind are summed into {@link #cumulatedCardinality} as the iterator leaves each of them.
	 */
	private final class RoaringIntRankIterator implements PeekableIntRankIterator {
		/**
		 * High 16 bits of the current container, pre-shifted into the top half.
		 */
		private int hs = 0;
		/**
		 * Cursor over the current container; stale once {@link #pos} passes the last container.
		 */
		private PeekableCharRankIterator iter;
		/**
		 * Index of the current container.
		 */
		private int pos = 0;
		/**
		 * Number of values held by the containers before the current one.
		 */
		private int cumulatedCardinality = 0;

		/**
		 * Creates an iterator positioned at the smallest value.
		 */
		RoaringIntRankIterator() {
			nextContainer();
		}

		@Nonnull
		@Override
		public PeekableIntRankIterator clone() {
			try {
				final RoaringIntRankIterator x = (RoaringIntRankIterator) super.clone();
				if (this.iter != null) {
					x.iter = this.iter.clone();
				}
				return x;
			} catch (CloneNotSupportedException e) {
				throw new IllegalStateException(e); // unreachable, this iterator implements Cloneable
			}
		}

		@Override
		public int peekNextRank() {
			return this.cumulatedCardinality + this.iter.peekNextRank();
		}

		@Override
		public boolean hasNext() {
			return this.pos < PersistentRoaringBitmap.this.highLowContainer.size();
		}

		@Override
		public int next() {
			final int x = this.iter.nextAsInt() | this.hs;
			if (!this.iter.hasNext()) {
				leaveContainer();
			}
			return x;
		}

		@Override
		public void advanceIfNeeded(int minval) {
			if (hasNext() && (this.hs >>> 16) < (minval >>> 16)) {
				// the containers wholly below minval only add their cardinality; a cursor is bound for the
				// container the iterator lands on alone, not for each one it passes
				final RoaringArray containers = PersistentRoaringBitmap.this.highLowContainer;
				final int targetKey = minval >>> 16;
				do {
					this.cumulatedCardinality += containers.getContainerAtIndex(this.pos).getCardinality();
					++this.pos;
				} while (this.pos < containers.size() && containers.getKeyAtIndex(this.pos) < targetKey);
				nextContainer();
			}
			if (hasNext() && (this.hs >>> 16) == (minval >>> 16)) {
				this.iter.advanceIfNeeded(Util.lowbits(minval));
				if (!this.iter.hasNext()) {
					leaveContainer();
				}
			}
		}

		@Override
		public int peekNext() {
			return (this.iter.peekNext()) | this.hs;
		}

		/**
		 * Adds the current container's values to the cumulated cardinality and moves to the next container.
		 */
		private void leaveContainer() {
			this.cumulatedCardinality +=
				PersistentRoaringBitmap.this.highLowContainer.getContainerAtIndex(this.pos).getCardinality();
			++this.pos;
			nextContainer();
		}

		/**
		 * Binds {@link #iter} and {@link #hs} to the container at {@link #pos}, if there is one.
		 */
		private void nextContainer() {
			if (this.pos < PersistentRoaringBitmap.this.highLowContainer.size()) {
				this.iter = PersistentRoaringBitmap.this.highLowContainer.getContainerAtIndex(this.pos)
					.getCharRankIterator();
				this.hs = PersistentRoaringBitmap.this.highLowContainer.getKeyAtIndex(this.pos) << 16;
			}
		}
	}

	/**
	 * {@link RoaringIntIterator} variant that yields values in signed ascending order by starting the
	 * wrapping walk at the first chunk holding negative values.
	 */
	private final class RoaringSignedIntIterator extends RoaringIntIterator {

		@Override
		char findStartingContainerIndex() {
			// skip to starting at negative signed integers
			char index = (char) PersistentRoaringBitmap.this.highLowContainer.advanceUntil((char) (1 << 15), -1);
			if (index == PersistentRoaringBitmap.this.highLowContainer.size()) {
				index = 0;
			}
			return index;
		}

		@Override
		boolean shouldAdvanceContainer(final int hs, final int minval) {
			return (hs >> 16) < (minval >> 16);
		}
	}

	/**
	 * {@link PeekableIntIterator} over set values in descending unsigned order.
	 */
	private final class RoaringReverseIntIterator implements PeekableIntIterator {

		int hs = 0;

		PeekableCharIterator iter;

		int pos = PersistentRoaringBitmap.this.highLowContainer.size() - 1;

		private RoaringReverseIntIterator() {
			nextContainer();
		}

		@Nonnull
		@Override
		public PeekableIntIterator clone() {
			try {
				RoaringReverseIntIterator clone = (RoaringReverseIntIterator) super.clone();
				if (this.iter != null) {
					clone.iter = this.iter.clone();
				}
				return clone;
			} catch (CloneNotSupportedException e) {
				throw new IllegalStateException(e); // unreachable, this iterator implements Cloneable
			}
		}

		@Override
		public boolean hasNext() {
			return this.pos >= 0;
		}

		@Override
		public int next() {
			final int x = this.iter.nextAsInt() | this.hs;
			if (!this.iter.hasNext()) {
				--this.pos;
				nextContainer();
			}
			return x;
		}

		/**
		 * Descends until the next value is at most `maxval`: first past whole chunks whose key already
		 * exceeds the bound, then within the chunk that shares the bound's key. A chunk that turns out
		 * to hold nothing low enough is abandoned for the next one down, whose key is strictly smaller
		 * and therefore wholly below the bound.
		 */
		@Override
		public void advanceIfNeeded(final int maxval) {
			while (hasNext() && ((this.hs >>> 16) > (maxval >>> 16))) {
				--this.pos;
				nextContainer();
			}
			if (hasNext() && ((this.hs >>> 16) == (maxval >>> 16))) {
				this.iter.advanceIfNeeded(Util.lowbits(maxval));
				if (!this.iter.hasNext()) {
					--this.pos;
					nextContainer();
				}
			}
		}

		@Override
		public int peekNext() {
			return (this.iter.peekNext()) | this.hs;
		}

		private void nextContainer() {
			if (this.pos >= 0) {
				this.iter =
					PersistentRoaringBitmap.this.highLowContainer.getContainerAtIndex(this.pos)
						.getReverseCharIterator();
				this.hs = PersistentRoaringBitmap.this.highLowContainer.getKeyAtIndex(this.pos) << 16;
			}
		}
	}
}
