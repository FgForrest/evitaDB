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

package io.evitadb.index.bPlusTree;

import io.evitadb.core.transaction.Transaction;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.dataType.ConsistencySensitiveDataStructure.ConsistencyState;
import io.evitadb.index.bPlusTree.TransactionalBucketBPlusTree.BPlusLeafTreeNode;
import io.evitadb.index.bPlusTree.TransactionalBucketBPlusTree.BucketCursor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalLong;
import java.util.Random;

import static io.evitadb.test.TestTags.DATA_TYPE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.TRANSACTION;
import static io.evitadb.utils.AssertionUtils.assertStateAfterCommit;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the additive value→single-`long` (UNIQUE) payload API of {@link TransactionalBucketBPlusTree} built via
 * {@link TransactionalBucketBPlusTree#withLongPayload}. Exercises insert / point-lookup / remove of `long` payloads
 * across the full 64-bit range (small, `> Integer.MAX_VALUE`, negative, packed bit-field, extreme), absent lookups,
 * leaf-split survival verified through an ordered {@link BucketCursor#longRecordId()} walk, the MVCC commit path, and
 * the mutual-exclusion guards that reject the `int` record-set API on a long tree (and vice versa).
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Transactional bucket B+ tree — long payload")
@Tag(INDEXING)
@Tag(DATA_TYPE)
@Tag(TRANSACTION)
class TransactionalBucketBPlusTreeLongPayloadTest {

	/**
	 * Builds an empty long-payload tree keyed by {@link Integer} in natural order with the given leaf / internal block
	 * size, selecting the primitive key column via {@link ValueColumnFactory#forKey}.
	 *
	 * @param blockSize the leaf and internal node block size (use a small value to force splits)
	 * @return a fresh empty long-payload tree
	 */
	@Nonnull
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static TransactionalBucketBPlusTree<Integer> newLongTree(int blockSize) {
		final ValueColumnFactory factory =
			ValueColumnFactory.forKey(Integer.class, Comparator.naturalOrder());
		//noinspection unchecked
		return TransactionalBucketBPlusTree.withLongPayload(
			blockSize, blockSize / 2,
			blockSize, blockSize / 2,
			Integer.class, null, factory
		);
	}

	/**
	 * Produces a deterministic `long` payload for the given key that spans the full 64-bit range as the key varies:
	 * small positive, `> Integer.MAX_VALUE`, negative, a packed bit-field, and an extreme near {@link Long#MIN_VALUE}.
	 *
	 * @param key the bucket key
	 * @return the payload to store for the key
	 */
	private static long payloadFor(int key) {
		return switch (Math.floorMod(key, 5)) {
			case 0 -> key;                                  // small positive (fits int)
			case 1 -> Integer.MAX_VALUE + (long) key + 1L;  // > Integer.MAX_VALUE
			case 2 -> -((long) key) - 1L;                   // negative (fits int)
			case 3 -> ((long) key << 40) | 0x0000_00AB_CDEFL; // packed bit-field, high bits set
			default -> Long.MIN_VALUE + key;                // extreme negative
		};
	}

	@Nested
	@DisplayName("non-transactional")
	class NonTransactional {

		@Test
		@DisplayName("round-trips every payload across the full 64-bit range")
		void shouldRoundTripFullRangePayloads() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(9);
			for (int key = 0; key < 200; key++) {
				tree.addLongRecord(key, payloadFor(key));
			}
			assertEquals(200, tree.size());
			assertEquals(200, tree.bucketCount());
			for (int key = 0; key < 200; key++) {
				final OptionalLong payload = tree.getLongRecordEqualTo(key);
				assertTrue(payload.isPresent(), "Payload for key " + key + " must be present!");
				assertEquals(payloadFor(key), payload.getAsLong(), "Payload mismatch for key " + key);
			}
		}

		@Test
		@DisplayName("stores the exact boundary values verbatim")
		void shouldStoreBoundaryValuesVerbatim() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(5);
			tree.addLongRecord(1, Long.MAX_VALUE);
			tree.addLongRecord(2, Long.MIN_VALUE);
			tree.addLongRecord(3, 0L);
			tree.addLongRecord(4, (long) Integer.MAX_VALUE + 1L);
			tree.addLongRecord(5, (long) Integer.MIN_VALUE - 1L);
			assertEquals(Long.MAX_VALUE, tree.getLongRecordEqualTo(1).getAsLong());
			assertEquals(Long.MIN_VALUE, tree.getLongRecordEqualTo(2).getAsLong());
			assertEquals(0L, tree.getLongRecordEqualTo(3).getAsLong());
			assertEquals((long) Integer.MAX_VALUE + 1L, tree.getLongRecordEqualTo(4).getAsLong());
			assertEquals((long) Integer.MIN_VALUE - 1L, tree.getLongRecordEqualTo(5).getAsLong());
		}

		@Test
		@DisplayName("returns empty for absent and null lookups")
		void shouldReturnEmptyForAbsent() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(5);
			tree.addLongRecord(10, 1_000L);
			tree.addLongRecord(20, 2_000L);
			assertEquals(OptionalLong.empty(), tree.getLongRecordEqualTo(15));
			assertEquals(OptionalLong.empty(), tree.getLongRecordEqualTo(-1));
			assertEquals(OptionalLong.empty(), tree.getLongRecordEqualTo(null));
			assertFalse(tree.getLongRecordEqualTo(15).isPresent());
		}

		@Test
		@DisplayName("removes a payload bucket and rebalances")
		void shouldRemovePayload() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(5);
			for (int key = 0; key < 50; key++) {
				tree.addLongRecord(key, payloadFor(key));
			}
			assertTrue(tree.removeLongRecord(25));
			assertEquals(49, tree.size());
			assertEquals(OptionalLong.empty(), tree.getLongRecordEqualTo(25));
			// removing an absent key is a no-op
			assertFalse(tree.removeLongRecord(25));
			assertFalse(tree.removeLongRecord(999));
			assertEquals(49, tree.size());
			// every surviving key still round-trips its payload
			for (int key = 0; key < 50; key++) {
				if (key == 25) {
					continue;
				}
				assertEquals(payloadFor(key), tree.getLongRecordEqualTo(key).getAsLong());
			}
		}

		@Test
		@DisplayName("rejects inserting an already-present key")
		void shouldRejectDuplicateKey() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(5);
			tree.addLongRecord(7, 700L);
			assertThrows(
				GenericEvitaInternalError.class,
				() -> tree.addLongRecord(7, 999L),
				"A unique long-payload tree must reject a present key!"
			);
		}

		@Test
		@DisplayName("survives leaf splits with every payload intact and in order via a cursor")
		void shouldSurviveSplitsAndWalkInOrder() {
			// minimal block size forces many splits across a deep tree
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(3);
			final int count = 500;
			// insert in shuffled order so the split / rebalance machinery is genuinely exercised
			final List<Integer> keys = new ArrayList<>(count);
			for (int key = 0; key < count; key++) {
				keys.add(key);
			}
			Collections.shuffle(keys, new Random(42));
			for (final int key : keys) {
				tree.addLongRecord(key, payloadFor(key));
			}
			assertEquals(count, tree.size());

			// forward cursor must enumerate buckets ascending by key, each carrying its exact payload
			final BucketCursor<Integer> cursor = tree.cursor();
			int expectedKey = 0;
			while (cursor.next()) {
				assertTrue(cursor.isSingle(), "A long-payload bucket is always single!");
				assertEquals(expectedKey, cursor.value(), "Cursor must walk keys ascending!");
				assertEquals(payloadFor(expectedKey), cursor.longRecordId(), "Payload mismatch at key " + expectedKey);
				expectedKey++;
			}
			assertEquals(count, expectedKey, "Cursor must visit every bucket!");

			// reverse cursor must enumerate the same payloads descending
			final BucketCursor<Integer> reverse = tree.reverseCursor();
			int expectedReverse = count - 1;
			while (reverse.next()) {
				assertEquals(expectedReverse, reverse.value());
				assertEquals(payloadFor(expectedReverse), reverse.longRecordId());
				expectedReverse--;
			}
			assertEquals(-1, expectedReverse, "Reverse cursor must visit every bucket!");
		}
	}

	@Nested
	@DisplayName("transactional")
	class Transactional {

		/** Replacing only the payload must isolate readers and preserve the original key set. */
		@Test
		@Tag(FULLTEXT)
		@DisplayName("Commits a scalar replacement without changing the prior snapshot or its neighbours")
		void shouldIsolateReplacementAcrossVersions() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(3);
			for (int key = 0; key < 16; key++) {
				tree.addLongRecord(key, payloadFor(key));
			}
			assertThrows(GenericEvitaInternalError.class, () -> tree.replaceLongRecord(16, 1));
			assertStateAfterCommit(
				tree,
				tested -> {
					tested.replaceLongRecord(8, Long.MAX_VALUE);
					assertEquals(Long.MAX_VALUE, tested.getLongRecordEqualTo(8).orElseThrow());
					tested.replaceLongRecord(8, Long.MIN_VALUE);
				},
				(original, committed) -> {
					assertEquals(16, committed.size());
					for (int key = 0; key < 16; key++) {
						assertEquals(payloadFor(key), original.getLongRecordEqualTo(key).orElseThrow());
						assertEquals(key == 8 ? Long.MIN_VALUE : payloadFor(key),
							committed.getLongRecordEqualTo(key).orElseThrow());
					}
				}
			);
		}

		@Test
		@DisplayName("removing the long record of an absent key in a transaction opens no write layer on its leaf")
		void shouldOpenNoWriteLayerWhenRemovingAbsentLongRecord() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(3);
			tree.addLongRecord(1, payloadFor(1));
			tree.addLongRecord(2, payloadFor(2));
			// both keys fit one leaf, so the root IS the leaf every removal below lands on
			final BPlusLeafTreeNode<Integer> leaf = (BPlusLeafTreeNode<Integer>) tree.getRoot();
			assertStateAfterCommit(
				tree,
				tested -> {
					assertFalse(tested.removeLongRecord(99));
					assertNull(
						Transaction.getTransactionalMemoryLayerIfExists(leaf),
						"an absent key must be settled on the current state: no layer opened, nothing copied"
					);
				},
				(original, committed) -> {
					assertEquals(2, committed.size());
					assertEquals(payloadFor(1), committed.getLongRecordEqualTo(1).getAsLong());
					assertEquals(payloadFor(2), committed.getLongRecordEqualTo(2).getAsLong());
				}
			);
		}

		@Test
		@DisplayName("removing the long record of a present key in a transaction writes through a layer on its leaf")
		void shouldWriteThroughLayerWhenRemovingPresentLongRecord() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(3);
			tree.addLongRecord(1, payloadFor(1));
			tree.addLongRecord(2, payloadFor(2));
			// both keys fit one leaf, so the root IS the leaf every removal below lands on
			final BPlusLeafTreeNode<Integer> leaf = (BPlusLeafTreeNode<Integer>) tree.getRoot();
			assertStateAfterCommit(
				tree,
				tested -> {
					assertTrue(tested.removeLongRecord(1));
					assertNotNull(
						Transaction.getTransactionalMemoryLayerIfExists(leaf),
						"a removal that changes the leaf must write into the transaction's layer, not the shared node"
					);
				},
				(original, committed) -> {
					assertEquals(payloadFor(1), original.getLongRecordEqualTo(1).getAsLong());
					assertEquals(1, committed.size());
					assertEquals(OptionalLong.empty(), committed.getLongRecordEqualTo(1));
					assertEquals(payloadFor(2), committed.getLongRecordEqualTo(2).getAsLong());
				}
			);
		}

		@Test
		@DisplayName("removing the long record of a key inserted earlier in the same transaction removes it")
		void shouldRemoveLongRecordInsertedEarlierInSameTransaction() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(9);
			tree.addLongRecord(2, payloadFor(2));
			tree.addLongRecord(4, payloadFor(4));
			tree.addLongRecord(6, payloadFor(6));
			assertStateAfterCommit(
				tree,
				tested -> {
					// key 5 lives only in the transaction's layer, never in the shared node
					tested.addLongRecord(5, payloadFor(5));
					assertTrue(tested.removeLongRecord(5));
					assertFalse(tested.removeLongRecord(5), "a key removed once is absent from the layer");
				},
				(original, committed) -> {
					assertEquals(3, committed.size());
					assertEquals(OptionalLong.empty(), committed.getLongRecordEqualTo(5));
					for (int key = 2; key <= 6; key += 2) {
						assertEquals(payloadFor(key), committed.getLongRecordEqualTo(key).getAsLong());
					}
				}
			);
		}

		@Test
		@DisplayName("commits inserted long payloads")
		void shouldCommitInsertedPayloads() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(3);
			assertStateAfterCommit(
				tree,
				tested -> {
					for (int key = 0; key < 100; key++) {
						tested.addLongRecord(key, payloadFor(key));
					}
				},
				(original, committed) -> {
					assertEquals(0, original.size());
					assertEquals(100, committed.size());
					for (int key = 0; key < 100; key++) {
						assertEquals(payloadFor(key), committed.getLongRecordEqualTo(key).getAsLong());
					}
					// the pre-commit snapshot stays empty (isolation)
					assertEquals(OptionalLong.empty(), original.getLongRecordEqualTo(50));
				}
			);
		}

		@Test
		@DisplayName("commits a mix of inserts and removals")
		void shouldCommitInsertsAndRemovals() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(3);
			// seed the committed baseline
			for (int key = 0; key < 60; key++) {
				tree.addLongRecord(key, payloadFor(key));
			}
			assertStateAfterCommit(
				tree,
				tested -> {
					// remove every even key, add a fresh band of high keys
					for (int key = 0; key < 60; key += 2) {
						assertTrue(tested.removeLongRecord(key));
					}
					for (int key = 100; key < 130; key++) {
						tested.addLongRecord(key, payloadFor(key));
					}
				},
				(original, committed) -> {
					assertEquals(60, original.size());
					// 60 - 30 removed + 30 added = 60
					assertEquals(60, committed.size());
					for (int key = 0; key < 60; key++) {
						if (key % 2 == 0) {
							assertEquals(OptionalLong.empty(), committed.getLongRecordEqualTo(key));
						} else {
							assertEquals(payloadFor(key), committed.getLongRecordEqualTo(key).getAsLong());
						}
					}
					for (int key = 100; key < 130; key++) {
						assertEquals(payloadFor(key), committed.getLongRecordEqualTo(key).getAsLong());
					}
					// the original snapshot is untouched
					assertEquals(payloadFor(0), original.getLongRecordEqualTo(0).getAsLong());
					assertEquals(OptionalLong.empty(), original.getLongRecordEqualTo(100));
				}
			);
		}
	}

	@Nested
	@DisplayName("bucket count MVCC")
	class BucketCountMvcc {

		@Test
		@DisplayName("an insert and a removal move only the transaction's own count")
		void shouldIsolateTheBucketCountAcrossTheLongPayloadApi() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(3);
			for (int key = 0; key < 10; key++) {
				tree.addLongRecord(key, payloadFor(key));
			}

			assertStateAfterCommit(
				tree,
				tested -> {
					// the count layer does not exist until the first bucket is born or dies
					assertNull(Transaction.getTransactionalMemoryLayerIfExists(tested));

					tested.addLongRecord(100, payloadFor(100));
					tested.addLongRecord(101, payloadFor(101));
					assertEquals(12, tested.size(), "the writer must see the buckets it created");

					// the long-payload removal is the decrement site this API reaches
					assertTrue(tested.removeLongRecord(0));
					assertTrue(tested.removeLongRecord(1));
					assertTrue(tested.removeLongRecord(2));
					assertEquals(9, tested.size(), "the writer must see the buckets it deleted");

					final BucketCountChanges layer = Transaction.getTransactionalMemoryLayerIfExists(tested);
					assertNotNull(layer, "mutating the bucket set must open the tree's own count layer");
					assertEquals(9, layer.getBucketCount());
				},
				// the harness verifies the whole transactional memory was swept, so a count layer left ALIVE would
				// fail the commit before these assertions are reached
				(original, committed) -> {
					assertEquals(10, original.size(), "the pre-merge tree keeps reporting the committed count");
					assertEquals(9, committed.size(), "the merged tree carries the in-transaction count");
					assertEquals(ConsistencyState.CONSISTENT, committed.getConsistencyReport().state());
				}
			);
		}
	}

	/** The allocation-free read and the validated removal that keep scalar trees honest about their payload. */
	@Nested
	@Tag(FULLTEXT)
	@DisplayName("defaulted read and validated removal")
	class DefaultedReadAndValidatedRemoval {

		@Test
		@DisplayName("reads the stored payload or the supplied default, and only on a long-payload tree")
		void shouldReadPayloadOrDefault() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(5);
			tree.addLongRecord(1, 111L);
			final TransactionalBucketBPlusTree<Integer> intTree = new TransactionalBucketBPlusTree<>(
				5, Integer.class, null
			);

			assertEquals(111L, tree.getLongRecordEqualTo(1, -1L));
			assertEquals(-1L, tree.getLongRecordEqualTo(2, -1L));
			assertEquals("Long-payload API is only available on a long-payload tree!",
				assertThrows(GenericEvitaInternalError.class, () -> intTree.getLongRecordEqualTo(1, 0L)).getMessage());
		}

		@Test
		@DisplayName("hands the removed key and payload to the validator once, and never for an absent key")
		void shouldValidatePayloadBeforeRemoval() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(5);
			tree.addLongRecord(1, 111L);
			tree.addLongRecord(2, 222L);
			final List<String> validated = new ArrayList<>();

			assertTrue(tree.removeLongRecord(1, (key, payload) -> validated.add(key + "=" + payload)));
			assertFalse(tree.removeLongRecord(3, (key, payload) -> validated.add(key + "=" + payload)));

			assertEquals(List.of("1=111"), validated);
			assertEquals(1, tree.size());
		}

		@Test
		@DisplayName("keeps the bucket when the validator refuses its payload")
		void shouldKeepBucketWhenValidatorRefusesPayload() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(5);
			tree.addLongRecord(1, 111L);
			final IllegalStateException refusal = new IllegalStateException("The payload is refused.");

			assertSame(refusal, assertThrows(IllegalStateException.class,
				() -> tree.removeLongRecord(1, (key, payload) -> {
					throw refusal;
				})));

			assertEquals(111L, tree.getLongRecordEqualTo(1, 0L));
			assertEquals(1, tree.size());
		}
	}

	@Nested
	@DisplayName("mode guards")
	class ModeGuards {

		@Test
		@DisplayName("rejects the int record-set API on a long-payload tree")
		void shouldRejectIntApiOnLongTree() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(5);
			tree.addLongRecord(1, 111L);
			assertThrows(GenericEvitaInternalError.class, () -> tree.addRecord(2, 200));
			assertThrows(GenericEvitaInternalError.class, () -> tree.addRecord(2, 200, 300));
			assertThrows(GenericEvitaInternalError.class, () -> tree.removeRecord(1, 111));
			assertThrows(GenericEvitaInternalError.class, () -> tree.getRecordsEqualTo(1));
		}

		@Test
		@DisplayName("rejects the long-payload API on an int record-set tree")
		void shouldRejectLongApiOnIntTree() {
			final TransactionalBucketBPlusTree<Integer> tree = new TransactionalBucketBPlusTree<>(
				5, Integer.class, null
			);
			tree.addRecord(1, 100);
			assertThrows(GenericEvitaInternalError.class, () -> tree.addLongRecord(2, 222L));
			assertThrows(GenericEvitaInternalError.class, () -> tree.replaceLongRecord(1, 222L));
			assertThrows(GenericEvitaInternalError.class, () -> tree.removeLongRecord(1));
			assertThrows(GenericEvitaInternalError.class, () -> tree.getLongRecordEqualTo(1));
		}
	}

	/**
	 * The eight-byte payload column's half of the content-sized storage design. It matters on its own because a
	 * long-payload tree is the global-unique value→entity spine, where a `long` slot costs twice what the default
	 * `int` one does — so a column that went on allocating its whole block would cost twice as much here too.
	 */
	@Nested
	@DisplayName("content-sized storage")
	class ContentSizedStorage {

		@Test
		@DisplayName("a leaf with short backing arrays still answers the logical capacity")
		void shouldAnswerTheLogicalCapacityWhenTheBackingArraysAreShort() {
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(255);
			for (int i = 0; i < 5; i++) {
				tree.addLongRecord(i, 1_000_000_000L + i);
			}

			final BPlusLeafTreeNode<Integer> leaf = tree.enumerateLeaves().getFirst();
			assertEquals(1, tree.enumerateLeaves().size(), "five values must never outgrow a 255-bucket leaf");
			assertEquals(5, leaf.getRecords().size(), "the payload column holds exactly the five live values");
			assertEquals(255, leaf.getRecords().capacity(), "the LOGICAL capacity is the block size, unchanged");
			assertFalse(leaf.isFull());
			for (int i = 0; i < 5; i++) {
				assertEquals(OptionalLong.of(1_000_000_000L + i), tree.getLongRecordEqualTo(i));
			}
		}

		@Test
		@DisplayName("splits, steals and merges across short columns keep every payload")
		void shouldKeepEveryPayloadWhenRebalancingAcrossShortColumns() {
			// a block of three drives a split every couple of inserts and a steal or merge on nearly every removal,
			// so donor and receiver reach each rebalance with backing arrays of different lengths
			final TransactionalBucketBPlusTree<Integer> tree = newLongTree(3);
			for (int i = 0; i < 24; i++) {
				tree.addLongRecord(i, Long.MIN_VALUE + i);
			}
			for (final BPlusLeafTreeNode<Integer> leaf : tree.enumerateLeaves()) {
				assertEquals(leaf.getPeek() + 1, leaf.getKeyColumn().size(), "a split must leave the columns aligned");
				assertEquals(leaf.getPeek() + 1, leaf.getRecords().size());
			}

			for (int i = 0; i < 24; i += 2) {
				assertTrue(tree.removeLongRecord(i));
			}
			assertEquals(
				ConsistencyState.CONSISTENT, tree.getConsistencyReport().state(),
				tree.getConsistencyReport().report()
			);
			for (final BPlusLeafTreeNode<Integer> leaf : tree.enumerateLeaves()) {
				assertEquals(
					leaf.getPeek() + 1, leaf.getKeyColumn().size(), "a rebalance must leave the columns aligned");
				assertEquals(leaf.getPeek() + 1, leaf.getRecords().size());
			}
			for (int i = 1; i < 24; i += 2) {
				assertEquals(
					OptionalLong.of(Long.MIN_VALUE + i), tree.getLongRecordEqualTo(i), "payload lost at value " + i);
			}
		}
	}
}
