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

package io.evitadb.core.transaction.conflict;

import io.evitadb.api.requestResponse.mutation.conflict.EntityConflictKey;
import io.evitadb.core.buffer.RingBuffer.OutsideScopeException;
import io.evitadb.core.transaction.conflict.ConflictRingBuffer.CatalogVersionIndex;
import io.evitadb.exception.GenericEvitaInternalError;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.OBSERVABILITY;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit tests pinning the catalog-version boundary contract of {@link ConflictRingBuffer}.
 *
 * `ConflictRingBuffer` specialises the generic {@link io.evitadb.core.buffer.RingBuffer RingBuffer}
 * for {@link VersionedConflictKey} elements keyed by a {@link CatalogVersionIndex}. Its distinguishing
 * behaviour is how a bare catalog version is translated into the underlying `(version, index)` boundary:
 * every conversion — `forEachSince`, `clearAllUntil`, `clearAllAfter` — anchors the version at index `0`,
 * which makes the scan/clear boundary **inclusive** of the version itself. This is deliberately different
 * from the change-data-capture sibling, whose watermark conversion is exclusive; these tests guard that
 * inclusive `(version, 0)` semantics against regression.
 *
 * The tests build a real buffer over real {@link VersionedConflictKey} instances wrapping real
 * {@link EntityConflictKey} keys — no mocks — and collect scan results through a list-appending consumer.
 * The occupancy the buffer reports to operators is read from the JFR statistics event it emits, which is the
 * source of the ring buffer gauges.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Conflict ring buffer catalog-version boundary contract")
@Tag(ENGINE)
@Tag(TRANSACTION)
class ConflictRingBufferTest {
	private static final String CATALOG_NAME = "conflictCatalog";
	private static final String ENTITY_TYPE = "Product";
	/**
	 * Catalog version of the oldest key the buffer starts covering; also the lowest watermark the tests
	 * may scan from without falling outside the buffer scope.
	 */
	private static final long START_VERSION = 10L;
	/**
	 * A visibility ceiling high enough that none of the offered keys are withheld by the effective-end
	 * watermark in the scan / clear tests (visibility is exercised separately).
	 */
	private static final long UNBOUNDED_LAST_VERSION = 1_000L;
	/**
	 * A ring buffer capacity that comfortably holds every key offered by the scan / clear tests, so no
	 * eviction perturbs the effective-start boundary in those scenarios.
	 */
	private static final int SPACIOUS_BUFFER_SIZE = 16;
	/**
	 * Name of the JFR event a ring buffer emits its traffic counters and occupancy gauges in.
	 */
	private static final String RING_BUFFER_STATISTICS_EVENT = "io.evitadb.system.RingBufferStatistics";

	/**
	 * Tests the capacity required to advance the oldest-element boundary on eviction.
	 */
	@Nested
	@DisplayName("Construction")
	class Construction {

		/**
		 * Verifies that a single-slot buffer fails the capacity premise.
		 */
		@Test
		@DisplayName("rejects a single-slot buffer")
		void shouldRejectSingleSlotBuffer() {
			final GenericEvitaInternalError exception = assertThrows(
				GenericEvitaInternalError.class,
				() -> new ConflictRingBuffer(CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 1)
			);
			assertEquals(
				"Ring buffer capacity must be at least 2 because eviction reads the next slot as the " +
					"new oldest element.",
				exception.getMessage()
			);
		}

		/**
		 * Verifies that the buffer accepts the minimum capacity.
		 */
		@Test
		@DisplayName("accepts a two-slot buffer")
		void shouldAcceptTwoSlotBuffer() {
			assertDoesNotThrow(
				() -> new ConflictRingBuffer(CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 2)
			);
		}
	}

	@Nested
	@DisplayName("Scanning since a watermark version")
	class ScanningSince {

		@Test
		@DisplayName("includes the watermark version itself and every later key in order")
		void shouldReturnKeysAtAndAfterWatermarkVersion() throws OutsideScopeException {
			// given a partially filled buffer with two keys at version 11
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			final VersionedConflictKey key10 = key(10L, 0, 100);
			final VersionedConflictKey firstKey11 = key(11L, 0, 101);
			final VersionedConflictKey secondKey11 = key(11L, 1, 102);
			final VersionedConflictKey key12 = key(12L, 0, 103);
			buffer.offer(key10);
			buffer.offer(firstKey11);
			buffer.offer(secondKey11);
			buffer.offer(key12);

			// when scanning since version 10 and since version 11
			// then each watermark version is inclusive, both keys of version 11 are reported, and order is kept
			assertEquals(List.of(key10, firstKey11, secondKey11, key12), collectSince(buffer, 10L));
			assertEquals(List.of(firstKey11, secondKey11, key12), collectSince(buffer, 11L));
		}

		/**
		 * Checks exact scan results from both segments of a wrapped, partially filled buffer after its oldest key was
		 * trimmed.
		 *
		 * @throws OutsideScopeException if a watermark within the retained range is unexpectedly rejected
		 */
		@Test
		@DisplayName("scans in order from either segment of a partially filled wrapped buffer")
		void shouldScanPartiallyFilledWrappedBufferInOrder() throws OutsideScopeException {
			// given a five-slot buffer that wrapped: versions 15 and 16 overwrote versions 10 and 11
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 5
			);
			buffer.offer(key(10L, 0, 100));
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			final VersionedConflictKey key13 = key(13L, 0, 130);
			final VersionedConflictKey key14 = key(14L, 0, 140);
			final VersionedConflictKey key15 = key(15L, 0, 150);
			final VersionedConflictKey key16 = key(16L, 0, 160);
			buffer.offer(key13);
			buffer.offer(key14);
			buffer.offer(key15);
			buffer.offer(key16);

			// when trimming version 12, which leaves versions 13 and 14 at the end of the array and versions 15 and
			// 16 at its beginning
			buffer.clearAllUntil(13L);

			// then a scan from either segment reports every later key in order, and the trimmed version is out of scope
			assertEquals(List.of(key13, key14, key15, key16), collectSince(buffer, 13L));
			assertEquals(List.of(key14, key15, key16), collectSince(buffer, 14L));
			assertEquals(List.of(key15, key16), collectSince(buffer, 15L));
			assertThrows(OutsideScopeException.class, () -> collectSince(buffer, 12L));
		}
	}

	@Nested
	@DisplayName("Clearing keys relative to a version")
	class Clearing {

		@Test
		@DisplayName("clearAllAfter removes the version and every later key while keeping earlier ones")
		void shouldRemoveKeysAtAndAfterVersionOnClearAllAfter() throws OutsideScopeException {
			// given version 10, two keys under version 11, and version 12
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			final VersionedConflictKey key10 = key(10L, 0, 100);
			buffer.offer(key10);
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(11L, 1, 111));
			buffer.offer(key(12L, 0, 120));

			// when clearing everything at or after version 11
			buffer.clearAllAfter(11L);

			// then both index-0 and index-1 keys of version 11 and the version-12 key are gone,
			// while the version-10 key survives (inclusive at-or-after boundary, not exclusive +1)
			assertEquals(List.of(key10), collectSince(buffer, 10L));
		}

		@Test
		@DisplayName("clearAllAfter with a boundary in a gap between versions removes only the tail")
		void shouldRemoveOnlyEntriesAboveGapBoundaryOnClearAllAfter() throws OutsideScopeException {
			// given versions 10, 11 and 13 retained with version 12 absent — exactly the state left when a
			// rejected/rolled-back transaction's reserved version 12 falls between two committed versions
			// (identifyConflicts registers a reserved version's keys only after the conflict scan succeeds)
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			final VersionedConflictKey key10 = key(10L, 0, 100);
			final VersionedConflictKey key11 = key(11L, 0, 110);
			buffer.offer(key10);
			buffer.offer(key11);
			buffer.offer(key(13L, 0, 130));

			// when clearing everything at or after the absent boundary version 12
			buffer.clearAllAfter(12L);

			// then only version 13 is removed — the boundary resolves to its insertion point rather than a
			// binary-search miss, so versions 10 and 11 below it must survive intact (the old code treated
			// the miss as a raw negative index and wiped the entire retained buffer)
			assertEquals(List.of(key10, key11), collectSince(buffer, 10L));
		}

		@Test
		@DisplayName("clearAllUntil releases keys strictly below the version and advances the start boundary")
		void shouldReleaseKeysBelowVersionOnClearAllUntil() throws OutsideScopeException {
			// given one key per version 10, 11 and 12
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			buffer.offer(key(10L, 0, 100));
			final VersionedConflictKey key11 = key(11L, 0, 101);
			final VersionedConflictKey key12 = key(12L, 0, 102);
			buffer.offer(key11);
			buffer.offer(key12);

			// when clearing everything up to (but excluding) version 11
			buffer.clearAllUntil(11L);

			// then the effective start advances to version 11 (version 10 released) ...
			assertEquals(new CatalogVersionIndex(11L, 0), buffer.getEffectiveStart());
			// ... and versions 11 and 12 remain scannable
			assertEquals(List.of(key11, key12), collectSince(buffer, 11L));
		}

		/**
		 * Verifies that a trim to a version without keys keeps that version scannable.
		 */
		@Test
		@DisplayName("clearAllUntil to a version without keys keeps that version in scope when later keys remain")
		void shouldKeepReleasedVersionInScopeWhenClearAllUntilStopsAtLaterKey() {
			// given the keys of versions 11 and 13 - version 12 committed without registering any conflict key
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			buffer.offer(key(11L, 0, 110));
			final VersionedConflictKey key13 = key(13L, 0, 130);
			buffer.offer(key13);

			// when releasing every key below version 12
			buffer.clearAllUntil(12L);

			// then the buffer still answers for version 12 onwards: it held every key registered from version 11 on
			// and released only those below 12, so nothing of version 12 can be missing - a scan from there needs
			// no fallback to the write-ahead log
			assertEquals(new CatalogVersionIndex(12L, 0), buffer.getEffectiveStart());
			assertEquals(List.of(key13), assertDoesNotThrow(() -> collectSince(buffer, 12L)));
		}

		/**
		 * Verifies that a full clear leaves dropped keys outside the buffer's scope, even after a later offer.
		 */
		@Test
		@DisplayName("clearAll puts discarded versions outside the buffer's scope")
		void shouldKeepDroppedVersionsOutsideScopeAfterClearAll() {
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.clearAll();

			assertAll(
				() -> assertThrows(OutsideScopeException.class, () -> collectSince(buffer, 11L), "After clearing"),
				() -> assertThrows(OutsideScopeException.class, () -> collectSince(buffer, 12L), "At the last key"),
				() -> {
					buffer.offer(key(20L, 0, 200));
					assertThrows(
						OutsideScopeException.class, () -> collectSince(buffer, 11L), "After offering again"
					);
					assertThrows(
						OutsideScopeException.class, () -> collectSince(buffer, 12L),
						"At the last key after offering again"
					);
				}
			);
		}

		/**
		 * Verifies that rolling back the version a full clear discarded makes that version scannable again.
		 */
		@Test
		@DisplayName("clearAllAfter below the cutoff of clearAll lets the rolled back version be offered again")
		void shouldServeRetriedVersionWhenRollbackReachesClearAllCutoff() {
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.offer(key(12L, 1, 121));
			// the ring is emptied while version 12 is still being incorporated, then version 12 is rolled back
			buffer.clearAll();
			buffer.clearAllAfter(12L);

			// when version 12 is retried
			final VersionedConflictKey retried0 = key(12L, 0, 120);
			final VersionedConflictKey retried1 = key(12L, 1, 121);
			buffer.offer(retried0);
			buffer.offer(retried1);

			// then the retried version is served from the buffer, while the discarded version 11 still falls back
			assertEquals(new CatalogVersionIndex(12L, 0), buffer.getEffectiveStart());
			assertEquals(List.of(retried0, retried1), assertDoesNotThrow(() -> collectSince(buffer, 12L)));
			assertThrows(OutsideScopeException.class, () -> collectSince(buffer, 11L));
		}

		/**
		 * Verifies that a full clear with nothing left to discard keeps the start a trim set, inclusive.
		 */
		@Test
		@DisplayName("clearAll of a buffer a trim emptied keeps the trimmed version in scope")
		void shouldKeepTrimmedVersionInScopeWhenClearAllFindsBufferEmpty() {
			// given the keys of versions 11 and 12, both released below version 30 - the buffer is empty and covers
			// version 30 onwards
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.clearAllUntil(30L);

			// when clearing everything - nothing is left to discard
			buffer.clearAll();

			// then the start stays at version 30 and still covers it, so a key registered under it is served
			assertEquals(new CatalogVersionIndex(30L, 0), buffer.getEffectiveStart());
			final VersionedConflictKey key30 = key(30L, 0, 300);
			buffer.offer(key30);
			assertEquals(List.of(key30), assertDoesNotThrow(() -> collectSince(buffer, 30L)));
		}

		/**
		 * Verifies that a release past the start a full clear left covers the released version again.
		 */
		@Test
		@DisplayName("clearAllUntil above the cutoff of clearAll covers the released version again")
		void shouldServeReleasedVersionWhenClearAllUntilAdvancesPastClearAllCutoff() {
			// given a buffer cleared after versions 11 and 12, which then took the keys of versions 20 and 21
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.clearAll();
			final VersionedConflictKey key20 = key(20L, 0, 200);
			final VersionedConflictKey key21 = key(21L, 0, 210);
			buffer.offer(key20);
			buffer.offer(key21);

			// when releasing every key below version 15
			buffer.clearAllUntil(15L);

			// then version 15 is covered - the buffer holds every key registered after the discarded version 12 -
			// while version 12 stays outside the scope
			assertEquals(new CatalogVersionIndex(15L, 0), buffer.getEffectiveStart());
			assertEquals(List.of(key20, key21), assertDoesNotThrow(() -> collectSince(buffer, 15L)));
			assertThrows(OutsideScopeException.class, () -> collectSince(buffer, 12L));
		}

		/**
		 * Verifies that an eviction after a full clear covers the version of the oldest retained key.
		 */
		@Test
		@DisplayName("eviction after clearAll covers the version of the oldest retained key")
		void shouldServeOldestRetainedVersionWhenEvictionFollowsClearAll() {
			// given a two-slot buffer cleared after versions 11 and 12
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 2
			);
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.clearAll();

			// when versions 20 to 22 overflow it, evicting version 20
			buffer.offer(key(20L, 0, 200));
			final VersionedConflictKey key21 = key(21L, 0, 210);
			final VersionedConflictKey key22 = key(22L, 0, 220);
			buffer.offer(key21);
			buffer.offer(key22);

			// then the start is the oldest retained key, which the buffer still holds, so a scan from it is served
			assertEquals(new CatalogVersionIndex(21L, 0), buffer.getEffectiveStart());
			assertEquals(List.of(key21, key22), assertDoesNotThrow(() -> collectSince(buffer, 21L)));
		}

		/**
		 * Verifies that a rollback above the newest key a full clear discarded leaves that key outside the scope.
		 */
		@Test
		@DisplayName("clearAllAfter above the cutoff of clearAll keeps the discarded version outside the scope")
		void shouldKeepDiscardedVersionOutsideScopeWhenRollbackStaysAboveClearAllCutoff() {
			// given a buffer cleared after versions 11 and 12
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.clearAll();

			// when rolling back version 13 - nothing the clear discarded belongs to it
			buffer.clearAllAfter(13L);

			// then the start stays at the discarded version 12, which still has to be read from another source
			assertEquals(new CatalogVersionIndex(12L, 0), buffer.getEffectiveStart());
			assertThrows(OutsideScopeException.class, () -> collectSince(buffer, 12L));
		}

		/**
		 * Verifies that a full clear finds the newest key of a wrapped buffer whose whole head a rollback removed.
		 */
		@Test
		@DisplayName("clearAll after a rollback emptied the wrapped head puts the newest key outside the scope")
		void shouldPutNewestTailKeyOutsideScopeWhenClearAllFollowsRollbackOfWrappedHead() {
			// given a three-slot buffer that wrapped - version 14 overwrote version 11 at the start of the array - and
			// then rolled back version 14, the whole head, so versions 12 and 13 remain at the end of the array alone
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 3
			);
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.offer(key(13L, 0, 130));
			buffer.offer(key(14L, 0, 140));
			buffer.clearAllAfter(14L);

			// when clearing everything
			buffer.clearAll();

			// then the start is the newest discarded key - version 13 in the last slot of the array - which is outside
			// the scope, while the version after it is covered
			assertEquals(new CatalogVersionIndex(13L, 0), buffer.getEffectiveStart());
			assertThrows(OutsideScopeException.class, () -> collectSince(buffer, 13L));
			assertEquals(List.of(), assertDoesNotThrow(() -> collectSince(buffer, 14L)));
		}

		@Test
		@DisplayName("clearAllUntil with a lower version never moves the start boundary back over released keys")
		void shouldKeepStartBoundaryWhenEmptiedBufferIsClearedUntilLowerVersion() {
			// given the keys of versions 10 and 11, both released - the buffer is empty and covers version 12 onwards
			final ConflictRingBuffer buffer = newSpaciousBuffer();
			buffer.offer(key(10L, 0, 100));
			buffer.offer(key(11L, 0, 110));
			buffer.clearAllUntil(12L);
			assertEquals(new CatalogVersionIndex(12L, 0), buffer.getEffectiveStart());

			// when a later release reports a lower version - a reader the earlier release did not see
			buffer.clearAllUntil(10L);

			// then the buffer still refuses to answer for version 11, whose keys it no longer holds: covering it again
			// would report "no conflict" for a range it has nothing for, where the caller must fall back to the WAL
			assertEquals(new CatalogVersionIndex(12L, 0), buffer.getEffectiveStart());
			final OutsideScopeException exception = assertThrows(
				OutsideScopeException.class,
				() -> buffer.forEachSince(11L, ignored -> { })
			);
			assertEquals(new CatalogVersionIndex(12L, 0), exception.getEffectiveStart());
		}

		/**
		 * Verifies that a release below the start keeps the start also when retained keys sit below it.
		 */
		@Test
		@DisplayName("clearAllUntil with a lower version keeps the start boundary when retried keys sit below it")
		void shouldKeepStartBoundaryWhenClearAllUntilLowerVersionFindsKeysBelowIt() throws OutsideScopeException {
			// given a two-slot buffer whose eviction moved the start to the second key of version 15, and which then
			// rolled version 15 back and took its retried keys - the first of them below the start
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 2
			);
			buffer.offer(key(15L, 0, 150));
			buffer.offer(key(15L, 1, 151));
			buffer.offer(key(15L, 2, 152));
			buffer.clearAllAfter(15L);
			buffer.offer(key(15L, 0, 150));
			final VersionedConflictKey retried1 = key(15L, 1, 151);
			buffer.offer(retried1);
			assertEquals(new CatalogVersionIndex(15L, 1), buffer.getEffectiveStart());

			// when a later release reports a lower version
			buffer.clearAllUntil(14L);

			// then the start does not move back to the oldest retained key, and the key at the start is still served
			assertEquals(new CatalogVersionIndex(15L, 1), buffer.getEffectiveStart());
			final Queue<VersionedConflictKey> copied = new ArrayDeque<>();
			buffer.copyTo(new CatalogVersionIndex(15L, 1), copied);
			assertEquals(List.of(retried1), List.copyOf(copied));
		}

		@Test
		@DisplayName("clearAllUntil releasing the whole wrapped tail keeps the head keys at or above the version")
		void shouldKeepHeadKeysWhenClearAllUntilReleasesWholeWrappedTail() throws OutsideScopeException {
			// given a two-slot buffer that wrapped: version 13 overwrote version 11 at the start of the array, so the
			// tail segment (end of the array) holds version 12 and the head segment (start of the array) version 13
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 2
			);
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			final VersionedConflictKey key13 = key(13L, 0, 130);
			buffer.offer(key13);

			// when releasing every key below version 13 - the whole tail segment and nothing of the head
			buffer.clearAllUntil(13L);

			// then the buffer claims to cover version 13 onwards, so it must still hold version 13's key: a scan that
			// finds nothing inside the covered range is read as "no conflict" and never falls back to the WAL
			assertEquals(new CatalogVersionIndex(13L, 0), buffer.getEffectiveStart());
			assertEquals(List.of(key13), collectSince(buffer, 13L));
		}

		@Test
		@DisplayName("clearAllUntil above every key empties a wrapped buffer, which then takes new keys again")
		void shouldClearEverythingWhenClearAllUntilExceedsWrappedBufferKeys() throws OutsideScopeException {
			// given a two-slot buffer that wrapped all the way round: versions 13 and 14 overwrote versions 11 and 12,
			// so its keys start at the start of the array and end at the end of it
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 2
			);
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.offer(key(13L, 0, 130));
			buffer.offer(key(14L, 0, 140));

			// when releasing every key below version 15 - all of them
			buffer.clearAllUntil(15L);

			// then the buffer covers version 15 onwards and holds nothing - its end moved back to its start, so the
			// emptied slots are not read as keys - and a key registered afterwards is found again
			assertEquals(new CatalogVersionIndex(15L, 0), buffer.getEffectiveStart());
			assertEquals(List.of(), collectSince(buffer, 15L));
			final VersionedConflictKey key15 = key(15L, 0, 150);
			buffer.offer(key15);
			assertEquals(List.of(key15), collectSince(buffer, 15L));
		}

		@Test
		@DisplayName("clearAllAfter removing the whole wrapped head leaves none of the removed keys scannable")
		void shouldNotScanRemovedKeyWhenClearAllAfterRemovesWholeWrappedHead() throws OutsideScopeException {
			// given a two-slot buffer that wrapped: version 13 overwrote version 11 at the start of the array, so the
			// tail segment (end of the array) holds version 12 and the head segment (start of the array) version 13
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 2
			);
			buffer.offer(key(11L, 0, 110));
			final VersionedConflictKey key12 = key(12L, 0, 120);
			buffer.offer(key12);
			buffer.offer(key(13L, 0, 130));

			// when rolling back version 13 - the whole head segment and nothing of the tail
			buffer.clearAllAfter(13L);

			// then a scan starting in the tail reports version 12 alone: the removed key still sits in its slot, and
			// reporting it would make a rolled-back transaction's write look committed
			assertEquals(List.of(key12), collectSince(buffer, 12L));
		}
	}

	@Nested
	@DisplayName("Watermark falling outside the retained scope")
	class OutsideScope {

		@Test
		@DisplayName("throws OutsideScopeException carrying the retained oldest version after eviction")
		void shouldThrowOutsideScopeWhenWatermarkPredatesEvictedVersions() {
			// given a small buffer overflowed by versions 10 through 15, evicting the oldest
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 3
			);
			for (long version = 10L; version <= 15L; version++) {
				buffer.offer(key(version, 0, (int) (200 + version)));
			}

			// when scanning from a version that has already been evicted
			final OutsideScopeException exception = assertThrows(
				OutsideScopeException.class,
				() -> buffer.forEachSince(10L, ignored -> { })
			);

			// then the exception exposes the retained oldest version (13) as the effective start
			final CatalogVersionIndex effectiveStart = exception.getEffectiveStart();
			assertEquals(new CatalogVersionIndex(13L, 0), effectiveStart);
		}
	}

	@Nested
	@DisplayName("Visibility governed by the effective-last version")
	class Visibility {

		@Test
		@DisplayName("withholds keys above the effective-last version until it is advanced")
		void shouldAdvanceVisibilityWithEffectiveLastCatalogVersion() throws OutsideScopeException {
			// given a buffer whose visibility ceiling is version 11, holding versions 10 through 13
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, 11L, 4
			);
			final VersionedConflictKey key10 = key(10L, 0, 100);
			final VersionedConflictKey key11 = key(11L, 0, 101);
			final VersionedConflictKey key12 = key(12L, 0, 102);
			final VersionedConflictKey key13 = key(13L, 0, 103);
			buffer.offer(key10);
			buffer.offer(key11);
			buffer.offer(key12);
			buffer.offer(key13);

			// when scanning while the ceiling still sits at version 11
			// then only keys up to and including version 11 are visible
			assertEquals(List.of(key10, key11), collectSince(buffer, 10L));

			// when the effective-last version advances to 13
			buffer.setEffectiveLastCatalogVersion(13L);

			// then the previously withheld versions 12 and 13 become visible
			assertEquals(List.of(key10, key11, key12, key13), collectSince(buffer, 10L));
		}

		@Test
		@DisplayName("withholds keys above the effective-last version in both segments of a wrapped buffer")
		void shouldWithholdKeysOfBothSegmentsWhenCeilingFallsInWrappedTail() throws OutsideScopeException {
			// given a three-slot buffer with the visibility ceiling at version 12 that wrapped: version 14 overwrote
			// version 11 at the start of the array, so the tail segment (end of the array) holds versions 12 and 13
			// and the head segment (start of the array) version 14
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				CATALOG_NAME, START_VERSION, 12L, 3
			);
			buffer.offer(key(11L, 0, 110));
			final VersionedConflictKey key12 = key(12L, 0, 120);
			final VersionedConflictKey key13 = key(13L, 0, 130);
			final VersionedConflictKey key14 = key(14L, 0, 140);
			buffer.offer(key12);
			buffer.offer(key13);
			buffer.offer(key14);

			// when scanning while the ceiling sits inside the tail segment
			// then the scan stops at version 13 in the tail and reports nothing of the head
			assertEquals(List.of(key12), collectSince(buffer, 12L));

			// when the effective-last version advances to 14
			buffer.setEffectiveLastCatalogVersion(14L);

			// then the scan runs on from the tail into the head
			assertEquals(List.of(key12, key13, key14), collectSince(buffer, 12L));
		}
	}

	@Nested
	@DisplayName("Occupancy reported in the statistics event")
	@Tag(OBSERVABILITY)
	class OccupancyStatistics {
		/**
		 * Catalog name unique to this nested class: JFR recordings are JVM-wide, so the captured events are
		 * filtered by it to ignore statistics emitted by other buffers in the same JVM.
		 */
		private static final String STATISTICS_CATALOG_NAME =
			"conflictOccupancy_" + UUID.randomUUID().toString().replace("-", "");

		/**
		 * Checks availability immediately after an eviction for replacements on either side of the visibility limit.
		 * The replacement takes the evicted key's slot: in the first row it lies beyond the limit, so a count that read
		 * the key the slot held before would report two, and in the second row it is visible and must be counted.
		 *
		 * @param effectiveLastVersion the last visible catalog version when the replacement is offered
		 * @param expectedAvailable the number of retained keys visible after eviction
		 * @throws IOException if the statistics recording cannot be read
		 */
		@ParameterizedTest
		@CsvSource({"12, 1", "13, 2"})
		@DisplayName("reports the retained keys visible immediately after an eviction")
		void shouldReportAvailabilityImmediatelyAfterEviction(long effectiveLastVersion, int expectedAvailable)
			throws IOException {
			// given a full two-slot buffer holding versions 11 and 12
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				STATISTICS_CATALOG_NAME, START_VERSION, effectiveLastVersion, 2
			);
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));

			// when version 13 replaces version 11 and the buffer emits its statistics
			buffer.offer(key(13L, 0, 130));
			final List<RecordedEvent> events = recordStatistics(buffer::emitObservabilityEvents);

			// then versions 12 and 13 are present and those up to the effective-last version are available
			assertEquals(1, events.size());
			final RecordedEvent statistics = events.get(0);
			assertAll(
				() -> assertEquals(2, statistics.getInt("itemsPresent"), "items present"),
				() -> assertEquals(expectedAvailable, statistics.getInt("itemsAvailable"), "items available")
			);
		}

		/**
		 * Checks availability immediately after offers that evict nothing, for keys on either side of the visibility
		 * limit - no eviction, visibility change or trim follows to refresh the count.
		 *
		 * @param effectiveLastVersion the last visible catalog version when the keys are offered
		 * @param expectedAvailable the number of offered keys visible at that version
		 * @throws IOException if the statistics recording cannot be read
		 */
		@ParameterizedTest
		@CsvSource({"10, 0", "11, 1", "13, 2"})
		@DisplayName("reports the keys visible immediately after offers that evict nothing")
		void shouldReportAvailabilityImmediatelyAfterNonEvictingOffer(long effectiveLastVersion, int expectedAvailable)
			throws IOException {
			// given a three-slot buffer
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				STATISTICS_CATALOG_NAME, START_VERSION, effectiveLastVersion, 3
			);

			// when versions 11 and 12 are offered, leaving a slot free, and the buffer emits its statistics
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			final List<RecordedEvent> events = recordStatistics(buffer::emitObservabilityEvents);

			// then both keys are present and those up to the effective-last version are available
			assertEquals(1, events.size());
			final RecordedEvent statistics = events.get(0);
			assertAll(
				() -> assertEquals(2, statistics.getInt("itemsPresent"), "items present"),
				() -> assertEquals(expectedAvailable, statistics.getInt("itemsAvailable"), "items available")
			);
		}

		@Test
		@DisplayName("reports the capacity as present when the newest key of a wrapped buffer sits in the last slot")
		void shouldReportCapacityAsPresentWhenWrappedBufferEndsAtArrayEnd() throws IOException {
			// given a two-slot buffer that wrapped all the way round: versions 13 and 14 overwrote versions 11 and
			// 12, so its keys start at the start of the array and end at the end of it
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				STATISTICS_CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 2
			);
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.offer(key(13L, 0, 130));
			buffer.offer(key(14L, 0, 140));

			// when the buffer emits its statistics
			final List<RecordedEvent> events = recordStatistics(buffer::emitObservabilityEvents);

			// then the event - the source of the `items_present` and `items_available` gauges - reports the two keys
			// the buffer holds, never more than it can hold
			assertEquals(1, events.size());
			final RecordedEvent statistics = events.get(0);
			assertAll(
				() -> assertEquals(2, statistics.getInt("itemsPresent"), "items present"),
				() -> assertEquals(2, statistics.getInt("itemsAvailable"), "items available")
			);
		}

		@Test
		@DisplayName("reports the keys of both segments as present when a wrapped buffer's keys span the array end")
		void shouldReportBothSegmentsAsPresentWhenKeysOfWrappedBufferSpanArrayEnd() throws IOException {
			// given a three-slot buffer that wrapped: version 14 overwrote version 11 at the start of the array, and
			// releasing version 12 leaves version 13 at the end of the array and version 14 at its start
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				STATISTICS_CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 3
			);
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.offer(key(13L, 0, 130));
			buffer.offer(key(14L, 0, 140));
			buffer.clearAllUntil(13L);

			// when the buffer emits its statistics
			final List<RecordedEvent> events = recordStatistics(buffer::emitObservabilityEvents);

			// then the event counts the key in the last slot and the key in the first slot
			assertEquals(1, events.size());
			assertEquals(2, events.get(0).getInt("itemsPresent"));
		}

		@Test
		@DisplayName("reports nothing present when a rollback removes every key of a wrapped buffer")
		void shouldReportNothingPresentWhenRollbackRemovesEveryKeyOfWrappedBuffer() throws IOException {
			// given a three-slot buffer that wrapped - version 14 overwrote version 11, so it held versions 12 to 14 -
			// and then rolled back version 12 and everything after it, every key it held
			final ConflictRingBuffer buffer = new ConflictRingBuffer(
				STATISTICS_CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, 3
			);
			buffer.offer(key(11L, 0, 110));
			buffer.offer(key(12L, 0, 120));
			buffer.offer(key(13L, 0, 130));
			buffer.offer(key(14L, 0, 140));
			buffer.clearAllAfter(12L);

			// when the buffer emits its statistics
			final List<RecordedEvent> events = recordStatistics(buffer::emitObservabilityEvents);

			// then the event reports an empty buffer: a rollback clears no slot, so the slots still hold the removed
			// keys, and counting them would report rolled-back keys as present
			assertEquals(1, events.size());
			assertEquals(0, events.get(0).getInt("itemsPresent"));
		}

		/**
		 * Runs the actions inside a JFR recording of the ring buffer statistics event and returns the events this
		 * nested class's buffers emitted. The recording is dumped to a temporary file deleted before returning.
		 *
		 * @param actions the actions emitting the statistics
		 * @return the statistics events emitted for {@link #STATISTICS_CATALOG_NAME}, in emission order
		 * @throws IOException if the recording cannot be dumped or read back
		 */
		@Nonnull
		private static List<RecordedEvent> recordStatistics(@Nonnull Runnable actions) throws IOException {
			try (final Recording recording = new Recording()) {
				recording.enable(RING_BUFFER_STATISTICS_EVENT);
				recording.start();
				actions.run();
				recording.stop();
				final Path dump = Files.createTempFile("ring-buffer-statistics", ".jfr");
				try {
					recording.dump(dump);
					return RecordingFile.readAllEvents(dump)
						.stream()
						.filter(event -> RING_BUFFER_STATISTICS_EVENT.equals(event.getEventType().getName()))
						.filter(event -> STATISTICS_CATALOG_NAME.equals(event.getString("catalogName")))
						.toList();
				} finally {
					Files.deleteIfExists(dump);
				}
			}
		}
	}

	/**
	 * Builds a ring buffer large enough that none of the scan / clear scenarios trigger eviction.
	 *
	 * @return a fresh empty conflict ring buffer
	 */
	@Nonnull
	private static ConflictRingBuffer newSpaciousBuffer() {
		return new ConflictRingBuffer(
			CATALOG_NAME, START_VERSION, UNBOUNDED_LAST_VERSION, SPACIOUS_BUFFER_SIZE
		);
	}

	/**
	 * Creates a versioned conflict key targeting a single entity.
	 *
	 * @param version the commit catalog version the key is registered under
	 * @param index the zero-based ordinal within the transaction's conflict key set
	 * @param primaryKey the primary key of the affected entity
	 * @return a versioned conflict key wrapping an {@link EntityConflictKey}
	 */
	@Nonnull
	private static VersionedConflictKey key(long version, int index, int primaryKey) {
		return new VersionedConflictKey(version, index, new EntityConflictKey(ENTITY_TYPE, primaryKey));
	}

	/**
	 * Scans the buffer from the given catalog version and collects the visited keys in encounter order.
	 *
	 * @param buffer the buffer to scan
	 * @param catalogVersion the inclusive watermark version to scan since
	 * @return the visited keys in the order the buffer reported them
	 * @throws OutsideScopeException if the watermark predates the buffer's retained scope
	 */
	@Nonnull
	private static List<VersionedConflictKey> collectSince(
		@Nonnull ConflictRingBuffer buffer,
		long catalogVersion
	) throws OutsideScopeException {
		final List<VersionedConflictKey> collected = new ArrayList<>();
		buffer.forEachSince(catalogVersion, collected::add);
		return collected;
	}
}
